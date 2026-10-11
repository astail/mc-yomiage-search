package io.github.astail.yomiagesearch;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * {@code /yomiagesearch}（別名 {@code /ys}）の実処理とタブ補完。
 *
 * <ul>
 *   <li>{@code /ys} … 音声検索ページへのリンク（自分専用のトークン付き）をチャットに出す。</li>
 *   <li>{@code /ys <言葉>} … 音声の代わりに文字で同じ検索をする（OS の音声入力でチャットに入れる場合にも使える）。</li>
 *   <li>{@code /ys reload} … 設定を再読み込み（権限 {@code yomiagesearch.manage}、コンソール可）。</li>
 * </ul>
 */
public final class YomiageSearchCommand implements CommandExecutor, TabCompleter {

    private final YomiageSearchPlugin plugin;

    public YomiageSearchCommand(YomiageSearchPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("yomiagesearch.manage")) {
                sender.sendMessage(YomiageSearchPlugin.error("この操作（reload）はサーバー管理者のみ実行できます。"));
                return true;
            }
            plugin.reloadAll();
            sender.sendMessage(Component.text("設定を再読み込みしました。", NamedTextColor.GREEN));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(YomiageSearchPlugin.error("このコマンドはプレイヤーから実行してください。"));
            return true;
        }

        if (args.length > 0) {
            plugin.search(player.getUniqueId(), List.of(String.join(" ", args)));
            return true;
        }

        String link = plugin.issueLink(player);
        if (link == null) {
            player.sendMessage(YomiageSearchPlugin.error("音声検索ページのサーバーが起動していません（サーバーログを確認してください）。"));
            return true;
        }
        player.sendMessage(Component.text("[🎤 音声検索を開く]", NamedTextColor.AQUA, TextDecoration.BOLD)
                .clickEvent(ClickEvent.openUrl(link))
                .hoverEvent(HoverEvent.showText(Component.text("クリックするとブラウザで音声検索ページが開きます"))));
        player.sendMessage(YomiageSearchPlugin.info("ブラウザでマイクのボタンを押して話すと、ゲーム内に検索結果が開きます。"
                + "（このリンクはあなた専用です。人に渡さないでください）"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission("yomiagesearch.manage") && "reload".startsWith(args[0].toLowerCase())) {
            return List.of("reload");
        }
        return List.of();
    }
}
