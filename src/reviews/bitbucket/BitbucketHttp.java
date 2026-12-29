package reviews.bitbucket;

import com.google.gson.*;
import com.intellij.util.io.LimitedInputStream;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Predicate;
import static java.nio.charset.StandardCharsets.UTF_8;
import reviews.model.Pull;
import static reviews.model.Json.*;

// The only code that sends HTTP requests. Stream and bound responses before returning them.
public final class BitbucketHttp implements AutoCloseable {
    static final String API = "/rest/api/1.0";
    private static final String IDENTITY = API + "/projects?limit=1";
    private static final int MAX_FILE = 4 << 20, MAX_PAGE = 16 << 20;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String token;
    final String host;

    BitbucketHttp(String host, String token) {
        this.host = host;
        this.token = token;
    }

    @Override public void close() {
        http.shutdownNow();
    }

    static String encode(String part) {
        if (part.equals(".") || part.equals("..")) throw new IllegalArgumentException("Unexpected path segment");
        return URLEncoder.encode(part, UTF_8).replace("+", "%20");
    }

    private HttpResponse<InputStream> request(String method, String path, JsonObject body, boolean file)
        throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(URI.create(host + path)).timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer " + token)
            .header("Accept", file ? "*/*" : "application/json");
        if (body != null) builder.header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        else if (!method.equals("GET")) builder.method(method, HttpRequest.BodyPublishers.noBody());
        var res = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        int code = res.statusCode();
        if (code >= 200 && code < 300) return res;
        res.body().close();
        throw new IOException("Bitbucket HTTP " + code +
            (code == 401 || code == 403 ? " — check token and permissions" : " on " + method + " " + path.split("\\?")[0]));
    }

    void write(String method, String path, JsonObject body) throws IOException, InterruptedException {
        request(method, path, body, false).body().close();
    }

    JsonElement get(String path) throws IOException, InterruptedException {
        var res = request("GET", path, null, false);
        try (var stream = res.body()) {
            if (res.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_PAGE)
                throw new IOException("API page exceeds 16 MiB.");
            var input = new LimitedInputStream(stream, MAX_PAGE + 1);
            // Parse directly from the bounded stream without keeping a second, decoded copy of the page.
            var result = JsonParser.parseReader(new InputStreamReader(input, UTF_8.newDecoder()));
            if (input.getBytesRead() > MAX_PAGE) throw new IOException("API page exceeds 16 MiB.");
            return result;
        } catch (JsonParseException e) {
            if (e.getCause() instanceof IOException io && e instanceof JsonIOException) throw io;
            throw new IOException("Invalid Bitbucket response. Check server URL and authentication.");
        }
    }

    String who() throws IOException, InterruptedException {
        // The browser whoami servlet may require a session even for a valid REST token.
        var res = request("GET", IDENTITY, null, false);
        res.body().close();
        String user = res.headers().firstValue("X-AUSERNAME").orElse("").strip();
        if (user.isBlank() || user.equalsIgnoreCase("anonymous"))
            throw new IOException("Bitbucket sign-in required. REST returned no authenticated user. Check the server and token.");
        return user;
    }

    void pages(String path, int limit, Consumer<JsonObject> accept) throws IOException, InterruptedException {
        pagesWhile(path, limit, page -> {
            accept.accept(page);
            return true;
        });
    }

    void pagesWhile(String path, int limit, Predicate<JsonObject> more) throws IOException, InterruptedException {
        String query = path + (path.contains("?") ? "&" : "?") + "limit=" + limit + "&start=";
        int start = 0;
        while (true) {
            var page = get(query + start).getAsJsonObject();
            var values = page.get("values");
            if (values == null || !values.isJsonArray()) throw new IOException("Invalid Bitbucket page");
            if (!more.test(page)) return;
            if (page.has("isLastPage") && page.get("isLastPage").getAsBoolean()) return;
            int next = number(page, "nextPageStart");
            if (next <= start) throw new IOException("Incomplete Bitbucket page. Open in browser.");
            start = next;
        }
    }

    static String repository(Pull p, boolean source) {
        return "/projects/" + encode(source ? p.sourceProject : p.project) + "/repos/" + encode(source ? p.sourceRepo : p.repo);
    }

    public static String link(Pull p) {
        return repository(p, false) + "/pull-requests/" + p.id;
    }

    String readFile(String url) throws IOException, InterruptedException {
        var res = request("GET", url, null, true);
        try (var stream = res.body()) {
            long length = res.headers().firstValueAsLong("Content-Length").orElse(8192);
            if (length > MAX_FILE) throw new IOException("File exceeds 4 MiB. Open in Bitbucket.");
            var input = new LimitedInputStream(stream, MAX_FILE + 1);
            var reader = new InputStreamReader(input, UTF_8.newDecoder());
            var text = new StringBuilder((int) length);
            var buffer = new char[(int) Math.clamp(length, 1, 8192)];
            for (int n; (n = reader.read(buffer)) != -1;) {
                if (input.getBytesRead() > MAX_FILE) throw new IOException("File exceeds 4 MiB. Open in Bitbucket.");
                for (int i = 0; i < n; i++) if (buffer[i] == 0) throw new IOException("Binary file. Open in Bitbucket.");
                text.append(buffer, 0, n);
            }
            return text.toString();
        }
    }
}
