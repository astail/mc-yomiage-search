package io.github.astail.yomiagesearch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.function.BiFunction;

/**
 * 音声検索ページを配信し、ブラウザで認識したテキストを受け取る組み込み HTTP サーバー（JDK 標準の HttpServer）。
 *
 * <ul>
 *   <li>{@code GET /} … 音声検索ページ（{@code web/index.html}）。</li>
 *   <li>{@code POST /api/search} … {@code {"token": "...", "queries": ["候補1", "候補2", ...]}} を受け取り、
 *       トークンに紐づくプレイヤーで検索を実行して結果を JSON で返す。</li>
 * </ul>
 *
 * <p>プレイヤーの特定は {@code /ys} で発行するランダムなトークン（URL の {@code ?t=}）で行う。
 * トークンはプレイヤーごとに 1 つ（再発行で古いものは無効）、有効期限つき。</p>
 */
final class VoiceWebServer {

    /** リクエスト本文の上限（認識テキスト数件分には十分）。 */
    private static final int MAX_BODY_BYTES = 8 * 1024;
    /** 1 候補の最大文字数・候補数の上限。 */
    private static final int MAX_QUERY_LENGTH = 100;
    private static final int MAX_QUERIES = 5;

    private record Session(UUID playerId, long expiresAtMillis) {
    }

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final byte[] page;
    private final Duration tokenTtl;
    /** (プレイヤー, 認識候補) → 応答 JSON。HTTP スレッドから呼ばれる（中でメインスレッドに渡すのは呼び出し側の責任）。 */
    private final BiFunction<UUID, List<String>, JsonObject> searchHandler;

    private HttpServer server;
    private ExecutorService executor;

    VoiceWebServer(byte[] page, Duration tokenTtl, BiFunction<UUID, List<String>, JsonObject> searchHandler) {
        this.page = page;
        this.tokenTtl = tokenTtl;
        this.searchHandler = searchHandler;
    }

    void start(String bind, int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        executor = Executors.newFixedThreadPool(2);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    /** プレイヤー用のトークンを発行する（そのプレイヤーの既存トークンは無効化）。 */
    String issueToken(UUID playerId) {
        sessions.values().removeIf(s -> s.playerId().equals(playerId) || s.expiresAtMillis() < System.currentTimeMillis());
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, new Session(playerId, System.currentTimeMillis() + tokenTtl.toMillis()));
        return token;
    }

    /** プレイヤーのトークンを破棄する（ログアウト時）。 */
    void revoke(UUID playerId) {
        sessions.values().removeIf(s -> s.playerId().equals(playerId));
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/") && method.equals("GET")) {
                send(exchange, 200, "text/html; charset=utf-8", page);
            } else if (path.equals("/api/search") && method.equals("POST")) {
                handleSearch(exchange);
            } else {
                sendJson(exchange, 404, error("見つかりません。"));
            }
        }
    }

    private void handleSearch(HttpExchange exchange) throws IOException {
        JsonObject body;
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                sendJson(exchange, 413, error("リクエストが大きすぎます。"));
                return;
            }
            body = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            sendJson(exchange, 400, error("リクエストの形式が不正です。"));
            return;
        }

        Session session = body.has("token") ? sessions.get(body.get("token").getAsString()) : null;
        if (session == null || session.expiresAtMillis() < System.currentTimeMillis()) {
            sendJson(exchange, 401, error("リンクの有効期限が切れています。ゲーム内で /ys を実行してリンクを開き直してください。"));
            return;
        }

        List<String> queries = new ArrayList<>();
        JsonArray array = body.has("queries") && body.get("queries").isJsonArray() ? body.getAsJsonArray("queries") : new JsonArray();
        for (JsonElement e : array) {
            if (queries.size() >= MAX_QUERIES) {
                break;
            }
            String q = e.isJsonPrimitive() ? e.getAsString().strip() : "";
            if (!q.isEmpty()) {
                queries.add(q.length() > MAX_QUERY_LENGTH ? q.substring(0, MAX_QUERY_LENGTH) : q);
            }
        }
        if (queries.isEmpty()) {
            sendJson(exchange, 400, error("検索する言葉が空です。"));
            return;
        }

        JsonObject result = searchHandler.apply(session.playerId(), queries);
        sendJson(exchange, 200, Objects.requireNonNullElseGet(result, () -> error("検索に失敗しました。")));
    }

    static JsonObject error(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("message", message);
        return o;
    }

    private static void sendJson(HttpExchange exchange, int status, JsonObject json) throws IOException {
        send(exchange, status, "application/json; charset=utf-8", json.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }
}
