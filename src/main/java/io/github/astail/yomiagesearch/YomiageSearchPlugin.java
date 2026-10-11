package io.github.astail.yomiagesearch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

/**
 * YomiageSearch 本体。
 *
 * <p>クリエイティブ画面の検索欄はクライアント内だけで動き、サーバーからは触れない。そこで
 * {@code /ys} でブラウザの音声検索ページへのリンクを渡し、ブラウザ（Web Speech API）で認識したテキストを
 * 組み込み HTTP サーバーで受け取って、検索結果をゲーム内のチェスト GUI で開く。クライアントはバニラのまま。</p>
 */
public final class YomiageSearchPlugin extends JavaPlugin implements Listener {

    private String bind;
    private int port;
    private String publicUrl;
    private String language;
    private boolean requireCreative;
    private Duration tokenTtl;

    private VoiceWebServer webServer;
    /** Material → 表示用の名前（設定言語。未取得なら英語の整形名）。 */
    private volatile Map<Material, String> displayNames = Map.of();
    private volatile ItemMatcher matcher = new ItemMatcher(Map.of());

    @Override
    public void onEnable() {
        loadSettings();
        if (!register()) {
            return;
        }
        rebuildIndex(Map.of(), text -> text);
        loadLanguageAsync();
        startWebServer();
    }

    @Override
    public void onDisable() {
        if (webServer != null) {
            webServer.stop();
        }
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof SearchGui) {
                player.closeInventory();
            }
        }
    }

    private boolean register() {
        PluginCommand command = getCommand("yomiagesearch");
        if (command == null) {
            getLogger().severe("plugin.yml に yomiagesearch コマンドが定義されていません。プラグインを無効化します。");
            getServer().getPluginManager().disablePlugin(this);
            return false;
        }
        YomiageSearchCommand handler = new YomiageSearchCommand(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);
        getServer().getPluginManager().registerEvents(this, this);
        return true;
    }

    private void loadSettings() {
        saveDefaultConfig();
        reloadConfig();
        FileConfiguration config = getConfig();
        bind = config.getString("http.bind", "0.0.0.0");
        port = config.getInt("http.port", 8765);
        publicUrl = stripTrailingSlash(config.getString("public-url", "http://localhost:" + port));
        language = config.getString("language", "ja_jp").toLowerCase(Locale.ROOT);
        requireCreative = config.getBoolean("require-creative", true);
        tokenTtl = Duration.ofMinutes(Math.max(1, config.getInt("token-ttl-minutes", 60)));
    }

    private void startWebServer() {
        byte[] page;
        try (InputStream in = getResource("web/index.html")) {
            if (in == null) {
                throw new IOException("web/index.html が jar にありません");
            }
            // 音声認識の言語（ja_jp → ja-JP）をページに埋め込む。
            String[] parts = language.split("_");
            String speechLang = parts.length == 2 ? parts[0] + "-" + parts[1].toUpperCase(Locale.ROOT) : language;
            page = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("{{SPEECH_LANG}}", speechLang)
                    .getBytes(StandardCharsets.UTF_8);
        } catch (IOException e) {
            getLogger().severe("音声検索ページを読み込めませんでした: " + e.getMessage());
            return;
        }
        webServer = new VoiceWebServer(page, tokenTtl, this::searchFromWeb);
        try {
            webServer.start(bind, port);
            getLogger().info("音声検索ページを " + bind + ":" + port + " で公開しました（リンク: " + publicUrl + "/）。");
        } catch (IOException e) {
            getLogger().severe("HTTP サーバーを " + bind + ":" + port + " で起動できませんでした: " + e.getMessage());
            webServer = null;
        }
    }

    // ───────────────────────── アイテム名の索引 ─────────────────────────

    /** 言語ファイルを非同期で読み込み（初回はダウンロード）、終わったら索引を作り直す。 */
    private void loadLanguageAsync() {
        if (language.equals("en_us")) {
            return; // 英語名は整形キーで足りる
        }
        String version = getServer().getMinecraftVersion();
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                Map<String, String> lang = new LangDownloader().load(getDataFolder().toPath(), version, language);
                rebuildIndex(lang, language.equals("ja_jp") ? createKanaReader() : text -> text);
                getLogger().info("アイテム名（" + language + " / " + version + "）を読み込みました: " + displayNames.size() + " 件");
            } catch (IOException | RuntimeException e) {
                getLogger().warning("言語ファイル " + language + " を取得できませんでした（英語名のみで検索します）: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** 読み変換器を作る。Kuromoji が読み込めない環境では読みなし（表記のみで検索）にする。 */
    private UnaryOperator<String> createKanaReader() {
        try {
            return new KanaReader();
        } catch (LinkageError | RuntimeException e) {
            getLogger().warning("読み（かな）変換を使えません（表記のみで検索します）: " + e);
            return text -> text;
        }
    }

    /**
     * 全アイテムの検索索引を作る。名前は 設定言語の名前（あれば）＋ 英語の整形名。
     * 日本語のときは読み（かな）でも引けるようにする（漢字名をひらがなで聞き取った場合のため）。
     */
    private void rebuildIndex(Map<String, String> lang, UnaryOperator<String> reading) {
        Map<Material, String> names = new LinkedHashMap<>();
        Map<String, List<String>> namesByKey = new HashMap<>();
        for (Material material : Material.values()) {
            if (material.isLegacy() || !material.isItem() || material.isAir()) {
                continue;
            }
            String english = ItemMatcher.humanize(material.name());
            String localized = lang.get(material.getItemTranslationKey());
            names.put(material, localized != null ? localized : english);
            namesByKey.put(material.name(), localized != null ? List.of(localized, english) : List.of(english));
        }
        matcher = new ItemMatcher(namesByKey, reading);
        displayNames = names;
    }

    // ───────────────────────── 検索 ─────────────────────────

    /** HTTP スレッドから呼ばれる。メインスレッドで検索・GUI 表示を行い、結果を待って返す。 */
    private JsonObject searchFromWeb(UUID playerId, List<String> queries) {
        try {
            return getServer().getScheduler().callSyncMethod(this, () -> search(playerId, queries)).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            getLogger().warning("検索処理に失敗しました: " + e);
            return VoiceWebServer.error("サーバーで検索処理に失敗しました。");
        }
    }

    /** 検索してプレイヤーに結果 GUI を開く（メインスレッド専用）。ブラウザへの応答 JSON を返す。 */
    JsonObject search(UUID playerId, List<String> queries) {
        Player player = getServer().getPlayer(playerId);
        if (player == null) {
            return VoiceWebServer.error("ゲームにログインしていません。");
        }
        if (requireCreative && player.getGameMode() != GameMode.CREATIVE) {
            player.sendMessage(error("音声検索はクリエイティブモードのときだけ使えます。"));
            return VoiceWebServer.error("クリエイティブモードのときだけ使えます。");
        }

        List<Material> results = new ArrayList<>();
        for (String key : matcher.search(queries, SearchGui.SIZE)) {
            results.add(Material.valueOf(key));
        }
        String heard = queries.getFirst();
        JsonObject response = new JsonObject();
        response.addProperty("ok", true);
        response.addProperty("count", results.size());
        JsonArray top = new JsonArray();
        results.stream().limit(5).forEach(m -> top.add(displayNames.getOrDefault(m, m.name())));
        response.add("top", top);

        if (results.isEmpty()) {
            player.sendMessage(error("「" + heard + "」に一致するアイテムはありませんでした。"));
            response.addProperty("message", "「" + heard + "」に一致するアイテムはありませんでした。");
            return response;
        }
        SearchGui.open(player, heard, results);
        response.addProperty("message", results.size() + " 件見つかりました。ゲーム画面で選んでください。");
        return response;
    }

    // ───────────────────────── イベント ─────────────────────────

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof SearchGui gui)) {
            return;
        }
        event.setCancelled(true); // GUI のアイテム自体は動かさず、複製を渡す
        if (event.getWhoClicked() instanceof Player player
                && event.getClickedInventory() != null && event.getClickedInventory().getHolder() == gui) {
            gui.handleClick(player, event.getSlot(), event.getClick(), requireCreative);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof SearchGui) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (webServer != null) {
            webServer.revoke(event.getPlayer().getUniqueId());
        }
    }

    // ───────────────────────── 公開ヘルパー ─────────────────────────

    /** config を読み直し、HTTP サーバーと名前の索引を作り直す。 */
    void reloadAll() {
        if (webServer != null) {
            webServer.stop();
            webServer = null;
        }
        loadSettings();
        rebuildIndex(Map.of(), text -> text);
        loadLanguageAsync();
        startWebServer();
    }

    /** プレイヤー用の音声検索ページ URL（トークン付き）。HTTP サーバーが動いていなければ null。 */
    String issueLink(Player player) {
        return webServer == null ? null : publicUrl + "/?t=" + webServer.issueToken(player.getUniqueId());
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    static Component error(String message) {
        return Component.text(message, NamedTextColor.RED);
    }

    static Component info(String message) {
        return Component.text(message, NamedTextColor.GRAY);
    }
}
