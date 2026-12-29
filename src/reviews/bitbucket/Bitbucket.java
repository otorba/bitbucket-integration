package reviews.bitbucket;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import reviews.discussion.Discussion;
import reviews.discussion.Markdown;
import reviews.discussion.Reaction;
import reviews.model.Change;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.bitbucket.BitbucketHttp.*;
import static reviews.bitbucket.ReviewChanges.*;
import static reviews.model.Json.*;
import static reviews.model.Pull.*;

public final class Bitbucket implements AutoCloseable {
    private static final String DASHBOARD = API + "/dashboard/pull-requests?state=OPEN&role=";
    private final BitbucketHttp http;
    private final ReviewChanges changes;
    private final ReadCache<String, String> bodies = new ReadCache<>(512, 32L << 20,
        (url, text) -> 192L + 2L * (url.length() + text.length()));
    private final ReadCache<Revision, Range> ranges = new ReadCache<>(128, 8L << 20,
        (key, value) -> value.files() == null ? 512 : fileBytes(value.files()));
    private String account;
    private final ReadCache<Revision, Overview> reviews = new ReadCache<>(10, 16L << 20, (key, value) -> value.bytes());
    private final ExecutorService reads = Executors.newFixedThreadPool(3, Thread.ofVirtual().factory());
    private ServerSettings settings;

    public Bitbucket(String host, String token) {
        http = new BitbucketHttp(host, token);
        changes = new ReviewChanges(http);
    }

    public static String server(String input) {
        URI uri = URI.create(input.strip());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null ||
            uri.getRawQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("Enter an HTTPS server URL without credentials or query parameters.");
        return uri.toString().replaceAll("/+$", "");
    }

    @Override public void close() {
        clearCaches();
        for (var queued : reads.shutdownNow()) ((Future<?>) queued).cancel(true);
        http.close();
    }

    public void clearCaches() {
        bodies.clear();
        reviews.clear();
        ranges.clear();
    }

    private void write(Pull p, String method, String path, JsonObject body) throws IOException, InterruptedException {
        try {
            http.write(method, path, body);
        } finally {
            // Even a lost response may have changed the remote review.
            reviews.invalidate(p.revision);
            ranges.invalidate(p.revision);
        }
    }

    public record Inbox(String user, List<Pull> pulls, boolean jiraFailed) {}

    public record AuthorCheck(String user, long started, Map<String, Pull> rows, Map<String, String> incoming) {}

    public AuthorCheck authored(AuthorCheck previous) throws IOException, InterruptedException {
        if (account == null) account = http.who();
        long started = System.currentTimeMillis();
        var rows = new LinkedHashMap<String, Pull>();
        var incoming = new LinkedHashMap<String, String>();
        int[] unchanged = {0};
        http.pages(DASHBOARD + "AUTHOR", 100, page -> {
            for (var item : array(page, "values")) {
                var p = new Pull(item.getAsJsonObject(), account);
                if (!p.authored) continue;
                var old = previous == null ? null : previous.rows.get(p.key);
                if (old != null && p.sameActivity(old) && p.title.equals(old.title) && p.target.equals(old.target)) {
                    rows.put(p.key, old);
                    unchanged[0]++;
                } else {
                    rows.put(p.key, p);
                    if (previous != null && p.comments > (old == null ? 0 : old.comments))
                        incoming.put(p.key, p.key + "  " + p.title);
                }
            }
        });
        if (previous != null && unchanged[0] == rows.size() && previous.rows.size() == rows.size())
            return new AuthorCheck(account, started, previous.rows, Map.of());
        for (var it = incoming.keySet().iterator(); it.hasNext();) {
            String key = it.next();
            var old = previous.rows.get(key);
            var p = rows.get(key);
            if (!newFeedback(link(p), previous.started, p.comments - (old == null ? 0 : old.comments))) it.remove();
        }
        return new AuthorCheck(account, started, rows, incoming);
    }

    private boolean newFeedback(String path, long since, int added) throws IOException, InterruptedException {
        // Replies can be nested under an older root. Stop on the first external comment
        // or once all additions have been accounted for by the author's own comments.
        int[] remaining = {added};
        http.pagesWhile(API + path + "/activities", 25, page -> {
            for (var item : array(page, "values")) {
                var a = item.getAsJsonObject();
                if (!addedComment(a)) continue;
                if (feedback(object(a, "comment"), since, remaining)) {
                    remaining[0] = -1;
                    return false;
                }
                if (remaining[0] == 0) return false;
            }
            return true;
        });
        return remaining[0] < 0;
    }

    private boolean feedback(JsonObject comment, long since, int[] remaining) {
        if (comment.get("createdDate") instanceof JsonPrimitive date && date.getAsLong() >= since) {
            if (!isUser(object(comment, "author"), account)) return true;
            if (--remaining[0] == 0) return false;
        }
        if (comment.get("comments") instanceof JsonArray replies) {
            for (var reply : replies) {
                if (feedback(reply.getAsJsonObject(), since, remaining)) return true;
                if (remaining[0] == 0) break;
            }
        }
        return false;
    }

    public Inbox inbox() throws IOException, InterruptedException {
        return inbox(null);
    }

    public Inbox inbox(List<Pull> previous) throws IOException, InterruptedException {
        boolean full = previous == null;
        if (full) {
            var profile = ServerSettings.load(http.host);
            String me = http.who();
            if (!me.equals(account)) {
                clearCaches();
                account = me;
            }
            settings = profile;
            bodies.limits(512, profile.fileCacheBytes);
            reviews.limits(profile.cachedReviews, profile.reviewCacheBytes);
            ranges.limits(128, profile.comparisonCacheBytes);
        }
        String me = account;
        var prior = full ? Map.<String, Pull>of() : HashMap.<String, Pull>newHashMap(previous.size());
        if (!full) for (var p : previous) prior.put(p.key, p);
        var pulls = new ArrayList<Pull>();
        int[] unchanged = {0};
        var keys = new LinkedHashSet<String>();
        http.pages(DASHBOARD + "REVIEWER", 100, page -> {
            for (var item : array(page, "values")) {
                var p = new Pull(item.getAsJsonObject(), me);
                if (!p.assigned()) continue;
                var old = prior.get(p.key);
                if (old != null && p.sameActivity(old)) {
                    pulls.add(old);
                    unchanged[0]++;
                    continue;
                }
                pulls.add(p);
                if (p.sameIssue(old)) {
                    p.version = old.version;
                    p.priority = old.priority;
                    p.priorityRank = old.priorityRank;
                    p.qa = old.qa;
                } else if (settings.jira && !p.issue.isEmpty()) keys.add(p.issue);
            }
        });
        if (!full) {
            if (unchanged[0] == pulls.size() && previous.size() == pulls.size()) return null;
            // Do not publish a changed assignment list for an unverified identity.
            if (!me.equals(http.who())) return inbox();
        }
        var issues = new HashMap<String, JsonObject>();
        boolean failed = false;
        var list = new ArrayList<>(keys);
        for (int i = 0; i < list.size(); i += 40) {
            String query = String.join("&issueKey=", list.subList(i, Math.min(i + 40, list.size())));
            try {
                var result = http.get("/rest/jira-integration/1.0/issues?fields=" + settings.fields + "&issueKey=" + query);
                if (!result.isJsonArray()) { failed = true; break; }
                for (var entry : result.getAsJsonArray()) {
                    var issue = entry.getAsJsonObject();
                    issues.put(str(issue, "key"), object(issue, "fields"));
                }
            } catch (IOException e) {
                failed = true;
                break;
            }
        }
        // The build endpoint is keyed by commit alone. A later refresh must see changes to running builds.
        var builds = new HashMap<String, String>();
        for (var p : pulls) {
            var old = prior.get(p.key);
            if (p == old) continue;
            if (!p.sameIssue(old))
                settings.apply(p, issues.get(p.issue));
            if (!p.lastCandidate) continue;
            if (old != null && old.lastCandidate && old.head.equals(p.head)) {
                p.build = old.build;
                continue;
            }
            String status = builds.get(p.head);
            if (status == null) {
                status = build(p);
                builds.put(p.head, status);
            }
            p.build = status;
        }
        return new Inbox(me, pulls, failed);
    }

    private String build(Pull p) throws InterruptedException {
        try {
            var stats = http.get("/rest/build-status/1.0/commits/stats/" + encode(p.head)).getAsJsonObject();
            if (number(stats, "failed") > 0) return "Build failed";
            if (number(stats, "inProgress") > 0) return "Building";
            if (number(stats, "successful") > 0) return "Build passed";
            return "No builds";
        } catch (IOException e) {
            return "Build unknown";
        }
    }

    public static final class ReviewChanged extends IOException {
        ReviewChanged() { super("PR or reviewer changed. Refresh and review the current revision."); }
    }

    private Pull check(Pull p) throws IOException, InterruptedException {
        var current = new Pull(http.get(API + link(p)).getAsJsonObject(), p.me, true);
        if (!(p.authored ? current.authored : current.assigned() && p.assigned()) ||
            !p.key.equals(current.key) || !p.head.equals(current.head) || !p.base.equals(current.base) ||
            p.draft != current.draft || !p.status.equals(current.status))
            throw new ReviewChanged();
        return current;
    }

    public record FilePair(String before, String after) {}

    public record Overview(Details data, String html, Discussion discussion, long loaded) {
        public long bytes() {
            Pull p = data.pull();
            long bytes = 2048L + 2L * (html.length() + p.description.length()) + 48L * discussion.reactions.size();
            if (data.files() != null) bytes += fileBytes(data.files());
            for (var person : p.participants) bytes += jsonBytes(person);
            if (data.commits() != null) for (var commit : data.commits()) bytes += 64L + 2L * commit.length();
            for (int i = 0; i < data.threads().size(); i++)
                bytes += 256L + jsonBytes(data.threads().get(i)) + 2L * discussion.messages[i].length();
            return bytes;
        }

        // Include nested replies and participant metadata without serializing them again.
        private static long jsonBytes(JsonElement element) {
            if (element instanceof JsonPrimitive value) return 80L + 2L * value.getAsString().length();
            long bytes = 128;
            if (element instanceof JsonObject object) {
                for (var field : object.entrySet())
                    bytes += 128L + 2L * field.getKey().length() + jsonBytes(field.getValue());
            } else if (element instanceof JsonArray array) {
                for (var item : array) bytes += 8 + jsonBytes(item);
            }
            return bytes;
        }
    }

    private static long fileBytes(List<Change> files) {
        long bytes = 512;
        for (var f : files) bytes += 256L + 2L * (f.path().length() + f.oldPath().length() + f.contentId().length());
        return bytes;
    }

    public Overview cached(Pull p) {
        var old = reviews.peek(p.revision);
        if (old == null) return null;
        var prior = old.data.pull();
        return p.draft == prior.draft && p.status.equals(prior.status) && p.sameComparison(prior) ? old : null;
    }

    public boolean fresh(Overview value, Pull p) {
        return value.loaded - p.observed >= 0 && System.nanoTime() - value.loaded < TimeUnit.SECONDS.toNanos(30);
    }

    public Overview overview(Pull p, int tab) throws IOException, InterruptedException {
        var previous = reviews.peek(p.revision);
        if (previous != null && previous == cached(p) && fresh(previous, p)) return previous;
        return reviews.get(p.revision, previous, () -> {
            long started = System.nanoTime();
            var d = details(p, previous == null ? null : previous.data, tab);
            String source = d.pull().description;
            String html = previous != null && previous.data.pull().description.equals(source) ? previous.html
                : Markdown.markdown(source.isEmpty() ? "No description" : source);
            return new Overview(d, html, new Discussion(d.threads()), started);
        });
    }

    public Details details(Pull p) throws IOException, InterruptedException {
        return details(p, null, 0);
    }

    public Details authorTab(Details d, int tab) throws IOException, InterruptedException {
        var p = check(d.pull());
        var files = d.files();
        var messages = d.commits();
        String from = d.from();
        if (tab == 1) {
            files = new ArrayList<>();
            from = changes.fullChanges(p, files, false);
        } else {
            messages = new ArrayList<>();
            commits(p, messages);
        }
        var result = new Details(d.pull(), from, d.to(), files, d.threads(), messages, d.build(), false);
        var old = reviews.peek(p.revision);
        if (old != null && old.data == d)
            reviews.replace(p.revision, old, new Overview(result, old.html, old.discussion, old.loaded));
        return result;
    }

    private Details details(Pull p, Details previous, int tab) throws IOException, InterruptedException {
        var current = check(p);
        boolean reuse = previous != null && current.sameComparison(previous.pull());
        if (current.authored)
            return new Details(current, reuse ? previous.from() : "", current.head, reuse ? previous.files() : null,
                threads(current), reuse ? previous.commits() : null, "", false);
        var commits = reuse ? previous.commits() : new ArrayList<String>();
        var files = reuse ? previous.files() : new ArrayList<Change>();
        var fileLoad = new FutureTask<>(() -> changes.fullChanges(current, files, current.newCommits));
        var history = new FutureTask<>(() -> commits(current, commits));
        var discussion = new FutureTask<>(() -> threads(current));
        var status = new FutureTask<>(() -> build(current));
        try {
            // Put work for the visible tab first on the bounded read pool.
            if (tab == 2) reads.execute(discussion);
            if (!reuse) {
                reads.execute(tab == 3 ? history : fileLoad);
                reads.execute(tab == 3 ? fileLoad : history);
            }
            if (tab != 2) reads.execute(discussion);
            reads.execute(status);
            String from = reuse ? previous.from() : fileLoad.get();
            boolean linear = reuse ? previous.linearSinceReview() : history.get();
            return new Details(current, from, current.head, files, discussion.get(), commits, status.get(), linear);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) throw io;
            if (e.getCause() instanceof InterruptedException interrupted) throw interrupted;
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IOException(e.getCause());
        } finally {
            fileLoad.cancel(true);
            history.cancel(true);
            discussion.cancel(true);
            status.cancel(true);
        }
    }

    private static boolean addedComment(JsonObject activity) {
        return "COMMENTED".equals(str(activity, "action")) && "ADDED".equals(str(activity, "commentAction"));
    }

    private List<JsonObject> threads(Pull p) throws IOException, InterruptedException {
        String url = API + link(p);
        var threads = new LinkedHashMap<Long, JsonObject>();
        http.pages(url + "/activities", 100, page -> {
            for (var item : array(page, "values")) {
                var a = item.getAsJsonObject();
                if (!addedComment(a)) continue;
                var comment = object(a, "comment");
                if (a.has("commentAnchor")) comment.add("anchor", a.get("commentAnchor"));
                threads.putIfAbsent(comment.get("id").getAsLong(), comment);
            }
        });
        return new ArrayList<>(threads.values());
    }

    // With no messages requested, stop as soon as the first-parent chain reaches a review or a merge.
    private boolean commits(Pull p, List<String> messages) throws IOException, InterruptedException {
        String[] ancestor = {p.head};
        http.pagesWhile(API + link(p) + "/commits", 100, page -> {
            for (var item : array(page, "values")) {
                var c = item.getAsJsonObject();
                if (p.newCommits && !p.lastReviewed.equals(ancestor[0]) && ancestor[0].equals(str(c, "id"))) {
                    var parents = array(c, "parents");
                    ancestor[0] = parents.size() == 1 ? str(parents.get(0).getAsJsonObject(), "id") : "";
                    if (messages == null && (ancestor[0].isEmpty() || p.lastReviewed.equals(ancestor[0]))) return false;
                }
                if (messages != null)
                    messages.add(str(c, "displayId") + "   " + str(object(c, "author"), "name") + "\n" + str(c, "message"));
            }
            return true;
        });
        return !p.lastReviewed.isEmpty() && p.lastReviewed.equals(ancestor[0]);
    }

    public int countSinceReview(Pull p) throws IOException, InterruptedException {
        return ranges.get(p.revision, () -> {
            var review = cached(p);
            if (review != null ? review.data.linearSinceReview() : commits(p, null))
                return changes.rangeFiles(p, true, ignored -> {});
            var current = review != null ? review.data.files() : new ArrayList<Change>();
            String base = review != null ? review.data.from() : changes.fullChanges(p, current, true);
            return changes.compareReviews(p, base, current, true, ignored -> {});
        }).count();
    }

    public Details cachedRange(Details full) {
        var range = ranges.peek(full.pull().revision);
        return range == null || range.files() == null ? null : comparison(full, range);
    }

    private Details comparison(Details full, Range range) {
        var p = full.pull();
        return new Details(p, p.lastReviewed, p.head, range.files(), full.threads(), full.commits(), full.build(),
            full.linearSinceReview());
    }

    public Details sinceReview(Details full, IntConsumer progress) throws IOException, InterruptedException {
        Range range = null;
        do {
            // A concurrent queue load may return just the count for a large PR.
            range = ranges.get(full.pull().revision, range, () -> {
                var current = check(full.pull());
                if (current.lastReviewed.isBlank()) throw new IllegalStateException("No previous Bitbucket review recorded.");
                if (!current.lastReviewed.equals(full.pull().lastReviewed))
                    throw new IllegalStateException("Your last review changed. Refresh first.");
                if (!current.newCommits) return new Range(0, List.of());
                if (full.linearSinceReview()) return changes.rangeFiles(current, false, progress);
                return changes.compareReviews(current, full.from(), full.files(), false, progress);
            });
        } while (range.files() == null);
        return comparison(full, range);
    }

    public FilePair file(Details d, Change change) throws IOException, InterruptedException {
        return new FilePair(change.type().equals("ADD") ? "" : raw(d, change, true),
            change.type().equals("DELETE") ? "" : raw(d, change, false));
    }

    public String preview(Details d, Change change) throws IOException, InterruptedException {
        return raw(d, change, change.type().equals("DELETE"));
    }

    private String raw(Details d, Change change, boolean before) throws IOException, InterruptedException {
        boolean source = !before || !change.since().isEmpty();
        String path = before ? change.oldPath() : change.path();
        String name = Arrays.stream(path.split("/")).map(BitbucketHttp::encode).collect(Collectors.joining("/"));
        String url = API + repository(d.pull(), source) + "/raw/" + name + "?at=" + encode(before ? d.from() : d.to());
        return bodies.get(url, () -> http.readFile(url));
    }

    private void validateWrite(Pull p) throws IOException, InterruptedException {
        if (!p.me.equals(http.who())) throw new IOException("Account changed. Refresh first.");
        check(p);
    }

    public void vote(Pull p, String status) throws IOException, InterruptedException {
        if (!p.assigned()) throw new IOException("Voting requires a reviewer assignment.");
        if (p.draft) throw new IOException("Cannot vote on a draft");
        var body = new JsonObject();
        var identity = new JsonObject();
        identity.addProperty("name", p.reviewerName);
        body.add("user", identity);
        body.addProperty("approved", status.equals("APPROVED"));
        body.addProperty("status", status);
        body.addProperty("lastReviewedCommit", p.head);
        validateWrite(p);
        write(p, "PUT", API + link(p) + "/participants/" + encode(p.reviewerSlug), body);
    }

    public void comment(Pull p, String text, boolean task, JsonObject parent, Change file, int line, String type)
        throws IOException, InterruptedException {
        comment(p, commentBody(text, task, parent, file, line, type), () -> {});
    }

    public void comment(Pull p, JsonObject body, Runnable posting) throws IOException, InterruptedException {
        if (p.authored && !body.has("parent")) throw new IOException("Choose a discussion to reply to.");
        validateWrite(p);
        posting.run();
        write(p, "POST", API + link(p) + "/comments", body);
    }

    public static void message(JsonObject body, String text, boolean task) {
        body.addProperty("text", text.strip());
        if (task) body.addProperty("severity", "BLOCKER");
        else body.remove("severity");
    }

    public static JsonObject commentBody(String text, boolean task, JsonObject parent, Change file, int line, String type) {
        var body = new JsonObject();
        message(body, text, task);
        if (parent != null) {
            var reply = new JsonObject();
            reply.add("id", parent.get("id"));
            body.add("parent", reply);
        } else if (file != null) {
            var anchor = new JsonObject();
            anchor.addProperty("path", file.path());
            anchor.addProperty("srcPath", file.oldPath());
            if (file.since().isEmpty()) anchor.addProperty("diffType", "EFFECTIVE");
            else {
                anchor.addProperty("diffType", "RANGE");
                anchor.addProperty("fromHash", file.since());
                anchor.addProperty("toHash", file.until());
            }
            anchor.addProperty("fileType", "REMOVED".equals(type) ? "FROM" : "TO");
            if (line > 0) {
                anchor.addProperty("line", line);
                anchor.addProperty("lineType", type);
            }
            body.add("anchor", anchor);
        }
        return body;
    }

    public void react(Pull p, JsonObject comment, String code, boolean remove) throws IOException, InterruptedException {
        validateWrite(p);
        write(p, remove ? "DELETE" : "PUT", "/rest/comment-likes/latest" + link(p) + "/comments/"
            + comment.get("id").getAsLong() + "/reactions/" + encode(code), null);
    }

    // Returns the index of the removed reaction, or a negative value after adding one.
    public int toggle(Pull p, Reaction reaction) throws IOException, InterruptedException {
        int mine = Reaction.indexOf(reaction.users(), p.me);
        react(p, reaction.comment(), reaction.code(), mine >= 0);
        return mine;
    }

    public void resolve(Pull p, JsonObject thread) throws IOException, InterruptedException {
        if (!p.assigned()) throw new IOException("Resolving a thread requires a reviewer assignment.");
        var body = new JsonObject();
        body.add("id", thread.get("id"));
        body.add("version", thread.get("version"));
        body.addProperty("state", "RESOLVED");
        body.addProperty("threadResolved", true);
        validateWrite(p);
        write(p, "PUT", API + link(p) + "/comments/" + thread.get("id").getAsLong(), body);
    }
}
