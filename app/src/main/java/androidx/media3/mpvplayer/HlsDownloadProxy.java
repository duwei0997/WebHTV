package androidx.media3.mpvplayer;

import androidx.annotation.Nullable;
import androidx.media3.exoplayer.hls.playlist.HlsAdsParser;

import com.github.catvod.net.OkHttp;
import com.github.catvod.crawler.SpiderDebug;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import fi.iki.elonen.NanoHTTPD.Response.Status;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.ResponseBody;

/**
 * 给外部下载器使用的短生命周期 HLS 能力地址。
 *
 * <p>每次 {@link #prepare(String, Map, Callback)} 都会先探测 VOD 清单，只有确认存在
 * {@code EXT-X-ENDLIST} 的 HLS 媒体清单才创建会话。会话 URL 只包含不可猜测的令牌，
 * 1DM+ 后续请求通过同一个会话令牌访问主清单、子清单、KEY、MAP 和分片；令牌不是一个
 * 永久开放的普通 127.0.0.1 地址，空闲/绝对超时后会被清理。
 *
 * <p>过滤发生在媒体清单转发前，使用播放链路同一份 {@link HlsAdsParser}。所有 URI 属性
 * 和相对 URI 都经 {@link HlsPlaylistRewriter} 重写，因此 AES-128 KEY、初始化片段、
 * Cookie、Referer、User-Agent 和分片请求仍然走原始上游。
 */
public final class HlsDownloadProxy extends NanoHTTPD {

    private static final String TAG = "hls-download-proxy";
    private static final String PATH = "/download-hls/";
    private static final String MIME_M3U8 = "application/vnd.apple.mpegurl; charset=utf-8";
    private static final String MIME_PLAINTEXT = "text/plain; charset=utf-8";
    private static final long IDLE_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(20);
    private static final long MAX_SESSION_MS = TimeUnit.HOURS.toMillis(6);
    private static final long CLEANUP_PERIOD_MS = TimeUnit.MINUTES.toMillis(2);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HlsDownloadProxy INSTANCE = new HlsDownloadProxy();

    private final OkHttpClient client;
    private final ScheduledExecutorService executor;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicLong nextItem = new AtomicLong();
    private volatile boolean started;

    private HlsDownloadProxy() {
        super("127.0.0.1", 0);
        client = OkHttp.player().newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
        executor = Executors.newScheduledThreadPool(2, new DaemonThreadFactory());
        executor.scheduleWithFixedDelay(this::cleanupExpired, CLEANUP_PERIOD_MS,
                CLEANUP_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    public static HlsDownloadProxy get() {
        return INSTANCE;
    }

    /**
     * 在后台探测并创建过滤会话。失败时回调 {@code onFallback}，由调用方把原始地址交给
     * 1DM+，保证普通直链、直播清单和探测失败不被本地代理截断。
     */
    public void prepare(String url, @Nullable Map<String, String> headers, Callback callback) {
        if (callback == null || url == null || url.trim().isEmpty()) {
            if (callback != null) callback.onFallback();
            return;
        }
        executor.execute(() -> {
            try {
                Probe probe = probe(url.trim(), sanitize(headers));
                if (!probe.vod) {
                    callback.onFallback();
                    return;
                }
                String token = newToken();
                Session session = new Session(token, probe.url, sanitize(headers), System.currentTimeMillis());
                sessions.put(token, session);
                ensureStarted();
                String proxyUrl = baseUrl() + PATH + token + "/index.m3u8";
                SpiderDebug.log(TAG, "session created tokenBytes=%d source=%s proxy=%s",
                        token.length(), shortUrl(probe.url), proxyUrl);
                callback.onReady(proxyUrl);
            } catch (Throwable error) {
                SpiderDebug.log(TAG, "prepare fallback errorType=%s", error.getClass().getSimpleName());
                callback.onFallback();
            }
        });
    }

    /** 主动取消一个下载会话；1DM+ 无回调时仍由超时清理兜底。 */
    public void release(String proxyUrl) {
        String token = tokenFrom(proxyUrl);
        if (token != null) sessions.remove(token);
    }

    @Override
    public Response serve(IHTTPSession request) {
        try {
            String path = request.getUri();
            if (path == null || !path.startsWith(PATH)) return error(Status.NOT_FOUND, "not found");
            String rest = path.substring(PATH.length());
            int slash = rest.indexOf('/');
            if (slash <= 0) return error(Status.NOT_FOUND, "missing token");
            String token = rest.substring(0, slash);
            Session session = sessions.get(token);
            if (session == null || !session.isAlive(System.currentTimeMillis())) {
                if (session != null) sessions.remove(token, session);
                return error(Status.NOT_FOUND, "expired token");
            }
            session.touch();
            String resource = rest.substring(slash + 1);
            if ("index.m3u8".equals(resource)) return servePlaylist(session, session.sourceUrl);
            if (resource.startsWith("item")) {
                String id = request.getParms().get("id");
                Item item = id == null ? null : session.items.get(id);
                if (item == null) return error(Status.NOT_FOUND, "expired item");
                return item.playlist ? servePlaylist(session, item.url) : serveItem(session, request, item.url);
            }
            return error(Status.NOT_FOUND, "not found");
        } catch (Throwable error) {
            SpiderDebug.log(TAG, "serve failed errorType=%s", error.getClass().getSimpleName());
            return error(Status.INTERNAL_ERROR, "proxy failure");
        }
    }

    private void ensureStarted() throws IOException {
        if (started) return;
        synchronized (this) {
            if (started) return;
            start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
            started = true;
        }
    }

    private Response servePlaylist(Session session, String url) throws IOException {
        try (okhttp3.Response upstream = fetch(session, url, null)) {
            ResponseBody body = upstream.body();
            if (!upstream.isSuccessful() || body == null) {
                return error(toStatus(upstream.code()), "playlist http " + upstream.code());
            }
            String finalUrl = upstream.request().url().toString();
            String text = body.string();
            if (!looksLikePlaylist(text)) return error(Status.BAD_REQUEST, "invalid playlist");
            String filtered = filterVodPlaylist(text);
            String rewritten = rewritePlaylist(session, finalUrl, filtered);
            byte[] data = rewritten.getBytes(StandardCharsets.UTF_8);
            return noCache(newFixedLengthResponse(Status.OK, MIME_M3U8,
                    new java.io.ByteArrayInputStream(data), data.length));
        }
    }

    private Response serveItem(Session session, IHTTPSession request, String url) throws IOException {
        String range = request.getHeaders().get("range");
        okhttp3.Response upstream = fetch(session, url, range);
        ResponseBody body = upstream.body();
        if (!upstream.isSuccessful() || body == null) {
            int code = upstream.code();
            upstream.close();
            return error(body == null ? Status.INTERNAL_ERROR : toStatus(code),
                    body == null ? "empty item body" : "item http " + code);
        }
        InputStream stream = new CloseResponseInputStream(body.byteStream(), upstream);
        MediaType type = body.contentType();
        String mime = type == null ? "application/octet-stream" : type.toString();
        long length = body.contentLength();
        Status status = upstream.code() == 206 ? Status.PARTIAL_CONTENT : Status.OK;
        Response result = length >= 0
                ? newFixedLengthResponse(status, mime, stream, length)
                : newChunkedResponse(status, mime, stream);
        String contentRange = upstream.header("Content-Range");
        if (contentRange != null) result.addHeader("Content-Range", contentRange);
        result.addHeader("Accept-Ranges", "bytes");
        return result;
    }

    private String rewritePlaylist(Session session, String playlistUrl, String text) {
        HlsPlaylistRewriter.Result result = HlsPlaylistRewriter.rewrite(text, null,
                (uri, cacheable, context) -> {
                    String target = resolve(playlistUrl, uri);
                    boolean playlist = context.role() == HlsPlaylistRewriter.UriRole.VARIANT_PLAYLIST
                            || looksLikePlaylistUrl(target);
                    String id = Long.toString(nextItem.incrementAndGet());
                    session.items.put(id, new Item(target, playlist));
                    String local = baseUrl() + PATH + session.token + "/item?id=" + id;
                    return new HlsPlaylistRewriter.MappedUri(target, local);
                });
        return result.text();
    }

    private Probe probe(String source, Map<String, String> headers) throws IOException {
        try (okhttp3.Response root = fetch(headers, source, null)) {
            ResponseBody body = root.body();
            if (!root.isSuccessful() || body == null) throw new IOException("probe http " + root.code());
            String text = body.string();
            if (!looksLikePlaylist(text)) throw new IOException("not hls");
            String finalUrl = root.request().url().toString();
            if (isVodMediaPlaylist(text)) return new Probe(true, finalUrl);
            String variant = firstVariant(finalUrl, text);
            if (variant == null) return new Probe(false, finalUrl);
            try (okhttp3.Response nested = fetch(headers, variant, null)) {
                ResponseBody nestedBody = nested.body();
                if (!nested.isSuccessful() || nestedBody == null) return new Probe(false, finalUrl);
                String nestedText = nestedBody.string();
                return new Probe(isVodMediaPlaylist(nestedText), finalUrl);
            }
        }
    }

    private okhttp3.Response fetch(Session session, String url, @Nullable String range) throws IOException {
        return fetch(session.headers, url, range);
    }

    private okhttp3.Response fetch(Map<String, String> headers, String url, @Nullable String range) throws IOException {
        Request.Builder builder = new Request.Builder().url(url);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (!entry.getKey().isEmpty() && !entry.getValue().isEmpty()) builder.header(entry.getKey(), entry.getValue());
        }
        if (range != null && !range.isEmpty()) builder.header("Range", range);
        return client.newCall(builder.build()).execute();
    }

    private String filterVodPlaylist(String text) {
        if (!isVodMediaPlaylist(text)) return text;
        try {
            String filtered = HlsAdsParser.process(text);
            return filtered == null || filtered.isEmpty() ? text : filtered;
        } catch (Throwable error) {
            SpiderDebug.log(TAG, "ad filter fallback errorType=%s", error.getClass().getSimpleName());
            return text;
        }
    }

    private static boolean looksLikePlaylist(String text) {
        return text != null && text.trim().startsWith("#EXTM3U");
    }

    private static boolean isVodMediaPlaylist(String text) {
        return looksLikePlaylist(text) && text.contains("#EXTINF") && text.contains("#EXT-X-ENDLIST");
    }

    @Nullable
    private static String firstVariant(String baseUrl, String text) {
        String[] lines = text.split("\\r?\\n");
        boolean pending = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                pending = true;
            } else if (pending && !line.isEmpty() && !line.startsWith("#")) {
                return resolve(baseUrl, line);
            }
        }
        return null;
    }

    private void cleanupExpired() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Session> entry : sessions.entrySet()) {
            if (!entry.getValue().isAlive(now)) sessions.remove(entry.getKey(), entry.getValue());
        }
    }

    private static Map<String, String> sanitize(@Nullable Map<String, String> headers) {
        Map<String, String> result = new HashMap<>();
        if (headers == null) return result;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || value == null || key.isEmpty() || value.isEmpty()) continue;
            if ("host".equalsIgnoreCase(key) || "content-length".equalsIgnoreCase(key)
                    || "range".equalsIgnoreCase(key)) continue;
            String normalized = "ua".equalsIgnoreCase(key) ? "User-Agent" : key;
            result.put(normalized, value);
        }
        return result;
    }

    private static String resolve(String base, String relative) {
        try {
            return URI.create(base).resolve(relative).toString();
        } catch (RuntimeException error) {
            return relative;
        }
    }

    private static boolean looksLikePlaylistUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        String path = query >= 0 ? lower.substring(0, query) : lower;
        return path.endsWith(".m3u8") || path.endsWith(".m3u");
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + getListeningPort();
    }

    @Nullable
    private static String tokenFrom(String url) {
        if (url == null || !url.startsWith("http://127.0.0.1:")) return null;
        int marker = url.indexOf(PATH);
        if (marker < 0) return null;
        String rest = url.substring(marker + PATH.length());
        int slash = rest.indexOf('/');
        return slash > 0 ? rest.substring(0, slash) : null;
    }

    private static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String shortUrl(String url) {
        if (url == null) return "";
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
    }

    private static Response.IStatus toStatus(int code) {
        Status status = Status.lookup(code);
        return status == null ? Status.INTERNAL_ERROR : status;
    }

    private static Response noCache(Response response) {
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("Pragma", "no-cache");
        return response;
    }

    private static Response error(Response.IStatus status, String text) {
        return noCache(newFixedLengthResponse(status, MIME_PLAINTEXT, text == null ? "" : text));
    }

    public interface Callback {
        void onReady(String proxyUrl);
        void onFallback();
    }

    private static final class Probe {
        private final boolean vod;
        private final String url;

        private Probe(boolean vod, String url) {
            this.vod = vod;
            this.url = url;
        }
    }

    private static final class Item {
        private final String url;
        private final boolean playlist;

        private Item(String url, boolean playlist) {
            this.url = url;
            this.playlist = playlist;
        }
    }

    private static final class Session {
        private final String token;
        private final String sourceUrl;
        private final Map<String, String> headers;
        private final long createdAt;
        private final Map<String, Item> items = new ConcurrentHashMap<>();
        private volatile long lastAccess;

        private Session(String token, String sourceUrl, Map<String, String> headers, long now) {
            this.token = token;
            this.sourceUrl = sourceUrl;
            this.headers = headers;
            this.createdAt = now;
            this.lastAccess = now;
        }

        private void touch() {
            lastAccess = System.currentTimeMillis();
        }

        private boolean isAlive(long now) {
            return now - createdAt < MAX_SESSION_MS && now - lastAccess < IDLE_TIMEOUT_MS;
        }
    }

    private static final class CloseResponseInputStream extends FilterInputStream {
        private final okhttp3.Response response;

        private CloseResponseInputStream(InputStream input, okhttp3.Response response) {
            super(input);
            this.response = response;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                response.close();
            }
        }
    }

    private static final class DaemonThreadFactory implements ThreadFactory {
        private final AtomicLong id = new AtomicLong();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "webhtv-hls-download-" + id.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
