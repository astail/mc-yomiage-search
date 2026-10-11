package io.github.astail.yomiagesearch;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * クライアント用の言語ファイル（例 {@code ja_jp.json}）を Mojang の公式配布元から取得してキャッシュする。
 *
 * <p>サーバー jar には英語以外の言語ファイルが入っていないため、日本語名で検索するにはクライアントと同じ
 * asset を取ってくる必要がある。取得経路はランチャーと同じ
 * version_manifest → バージョン JSON → asset index → {@code resources.download.minecraft.net}。
 * 一度取得したら {@code plugins/YomiageSearch/lang/<version>/<lang>.json} に保存し、以後はそれを読む。
 * jar に同梱しない（Mojang の asset を再配布しない）ための方式。</p>
 */
final class LangDownloader {

    private static final String MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String RESOURCES_URL = "https://resources.download.minecraft.net/";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * 翻訳キー → 文字列 のマップを返す（キャッシュがあればそれを、無ければダウンロードして保存）。
     * ブロッキング I/O なのでメインスレッドから呼ばないこと。
     */
    Map<String, String> load(Path dataFolder, String version, String lang) throws IOException, InterruptedException {
        Path cache = dataFolder.resolve("lang").resolve(version).resolve(lang + ".json");
        String json;
        if (Files.isRegularFile(cache)) {
            json = Files.readString(cache, StandardCharsets.UTF_8);
        } else {
            json = download(version, lang);
            Files.createDirectories(cache.getParent());
            Files.writeString(cache, json, StandardCharsets.UTF_8);
        }
        Map<String, String> result = new HashMap<>();
        JsonParser.parseString(json).getAsJsonObject()
                .entrySet().forEach(e -> result.put(e.getKey(), e.getValue().getAsString()));
        return result;
    }

    private String download(String version, String lang) throws IOException, InterruptedException {
        JsonObject manifest = getJson(MANIFEST_URL);
        String versionUrl = null;
        for (var v : manifest.getAsJsonArray("versions")) {
            JsonObject o = v.getAsJsonObject();
            if (o.get("id").getAsString().equals(version)) {
                versionUrl = o.get("url").getAsString();
                break;
            }
        }
        if (versionUrl == null) {
            throw new IOException("version_manifest にバージョン " + version + " が見つかりません");
        }
        String assetIndexUrl = getJson(versionUrl).getAsJsonObject("assetIndex").get("url").getAsString();
        JsonObject object = getJson(assetIndexUrl).getAsJsonObject("objects")
                .getAsJsonObject("minecraft/lang/" + lang + ".json");
        if (object == null) {
            throw new IOException("asset index に言語 " + lang + " がありません");
        }
        String hash = object.get("hash").getAsString();
        return getString(RESOURCES_URL + hash.substring(0, 2) + "/" + hash);
    }

    private JsonObject getJson(String url) throws IOException, InterruptedException {
        return JsonParser.parseString(getString(url)).getAsJsonObject();
    }

    private String getString(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + ": " + url);
        }
        return response.body();
    }
}
