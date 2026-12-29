package reviews;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import reviews.bitbucket.Bitbucket;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;

// One synthetic server and real client per scenario. Close both even if an assertion fails.
final class Loopback implements AutoCloseable {
    private final HttpServer server;
    final String host;
    final Bitbucket api;
    private Path config;
    volatile byte[] raw;
    volatile int failAt;
    volatile int rangeSize;
    volatile String fullPage = CHANGE;
    volatile String reviewedPage, nextReviewedPage;
    volatile String rangeBase = "old";
    volatile String dashboard = REQUEST;
    volatile String authored = "", activities = THREAD;
    volatile String current = REQUEST, who = "alice", jira = """
        [{"key":"DEMO-123","fields":{"issuetype":{"name":"Story"},"priority":{"name":"Critical"},"status":{"name":"In progress"}}}]
        """;
    final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    final List<JsonObject> writes = Collections.synchronizedList(new ArrayList<>());

    Loopback() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::serve);
        host = "http://127.0.0.1:" + server.getAddress().getPort();
        api = new Bitbucket(host, "example");
        server.start();
    }

    void profile(String json) throws IOException {
        if (config == null) {
            var dir = Files.createDirectories(Path.of(System.getProperty("user.home"), ".config", "bitbucket-reviews"));
            config = Files.createFile(dir.resolve("servers.json"));
        }
        Files.writeString(config, json);
    }

    static Details details() throws Exception {
        try (var site = new Loopback()) {
            return site.api.details(site.assigned());
        }
    }

    Pull assigned() throws Exception {
        return api.inbox().pulls().getFirst();
    }

    Pull myPull() throws Exception {
        current = authored = MINE;
        return api.authored(null).rows().get("DEMO/repo#42");
    }

    @Override public void close() throws IOException {
        try {
            api.close();
        } finally {
            server.stop(0);
            if (config != null) Files.delete(config);
        }
    }

    private void serve(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().toASCIIString();
        String method = exchange.getRequestMethod();
        calls.add(method + " " + path);
        String response;
        int status = 200;
        if (!"Bearer example".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            status = 401;
            response = "";
        } else if (!method.equals("GET")) {
            byte[] body = exchange.getRequestBody().readAllBytes();
            if (path.contains("/reactions/")) {
                if (body.length != 0) status = 400;
                writes.add(new JsonObject());
            } else writes.add(JsonParser.parseString(new String(body, UTF_8)).getAsJsonObject());
            if (writes.size() == failAt) status = 503;
            response = "{}";
        } else if (path.endsWith("/whoami")) response = "<html>Sign in</html>";
        else if (path.equals("/rest/api/1.0/projects?limit=1")) {
            if (who != null) exchange.getResponseHeaders().set("X-AUSERNAME", who);
            response = "{\"values\":[]}";
        }
        else if (path.contains("role=AUTHOR") && path.endsWith("start=0"))
            response = "{\"values\":[" + REQUEST + "],\"isLastPage\":false,\"nextPageStart\":73}";
        else if (path.contains("role=AUTHOR") && path.endsWith("start=73"))
            response = "{\"values\":[" + authored + "],\"isLastPage\":true}";
        else if (path.contains("/dashboard/") && path.endsWith("start=0"))
            response = "{\"values\":[" + dashboard + "],\"isLastPage\":false,\"nextPageStart\":73}";
        else if (path.contains("/dashboard/") && path.endsWith("start=73"))
            response = "{\"values\":[" + REQUEST.replace("\"alice\"", "\"other\"") + "],\"isLastPage\":true}";
        else if (path.contains("jira-integration")) response = jira;
        else if (path.contains("/stats/")) response = "{\"successful\":1,\"failed\":0,\"inProgress\":0}";
        else if (path.endsWith("/pull-requests/42")) response = current;
        else if (path.endsWith("/pull-requests/43")) response = REQUEST.replace("42,", "43,");
        else if (path.contains("/activities?")) response = activities;
        else if (path.contains("/commits?")) response = reviewedPage == null ? """
            {"values":[{"id":"head","displayId":"abc123","message":"Update plan","parents":[{"id":"old"}]}],"isLastPage":true}
            """ : """
            {"values":[{"id":"head","parents":[{"id":"feature"},{"id":"mergebase"}]},
              {"id":"feature","parents":[{"id":"old"}]},{"id":"old","parents":[{"id":"prior-base"}]}],"isLastPage":true}
            """;
        else if (path.contains("/DEV/repos/fork/compare/changes?from=old&to=mergebase&"))
            response = path.endsWith("&start=73") ? nextReviewedPage : reviewedPage;
        else if (path.contains("/changes?") && path.contains("changeScope=RANGE") &&
                 path.contains("sinceId=old") && path.contains("untilId=head")) response = rangePage(path);
        else if (path.contains("/changes?")) response = fullPage;
        else if (path.endsWith("/DEV/repos/fork/raw/old.md?at=old"))
            response = reviewedPage == null ? "last reviewed" : "after";
        else if (path.endsWith("/DEMO/repos/repo/raw/old.md?at=mergebase")) response = "before";
        else if (path.endsWith("/DEV/repos/fork/raw/doc/new%20%231.md?at=head")) response = "after";
        else if (path.endsWith("/DEV/repos/fork/raw/plan.md?at=head")) response = "# Plan";
        else { status = 404; response = ""; }
        byte[] bytes = raw != null && path.contains("/raw/") ? raw : response.getBytes(UTF_8);
        exchange.sendResponseHeaders(status, bytes == raw && bytes.length > (4 << 20) ? 0 : bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }

    private String rangePage(String path) throws IOException {
        if (reviewedPage != null) return """
            {"fromHash":"old","toHash":"head","isLastPage":true,"values":[
                {"type":"MODIFY","path":{"toString":"popup.cs"}},
                {"type":"MODIFY","path":{"toString":"unrelated.wwu"}}]}
            """;
        if (rangeSize == 0) return """
                {"fromHash":"%s","toHash":"head","isLastPage":true,"values":[
                {"type":"MOVE","path":{"toString":"doc/new #1.md"},"srcPath":{"toString":"old.md"}}]}
                """.formatted(rangeBase);
        var query = java.util.regex.Pattern.compile("limit=(\\d+)&start=(\\d+)").matcher(path);
        if (!query.find()) throw new IOException("Missing pagination");
        int start = Integer.parseInt(query.group(2));
        int end = Math.min(rangeSize, start + Math.min(450, Integer.parseInt(query.group(1))));
        var values = new JsonArray();
        for (int i = start; i < end; i++) {
            var item = new JsonObject();
            item.addProperty("type", "ADD");
            var file = new JsonObject();
            file.addProperty("toString", "file-" + i);
            item.add("path", file);
            values.add(item);
        }
        return """
            {"fromHash":"old","toHash":"head","isLastPage":%s,"nextPageStart":%d,"values":%s}
            """.formatted(end == rangeSize, end, values);
    }
}
