package reviews;

import com.google.gson.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

final class Pull {
    private static final Pattern ISSUE = Pattern.compile("\\b[A-Z][A-Z0-9]+-\\d+\\b");
    private final JsonObject data;
    final String lastReviewed;
    final String me, project, repo, source, target, head, base, title, author, description, issue, key;
    final LocalDate due;
    final boolean draft, approved, newCommits, lastCandidate;
    final int id, approvals, reviewers, tasks;
    final JsonObject mine;
    String priority = "", qa = "", build = "", version;
    int priorityRank = Integer.MAX_VALUE;
    boolean pinned, reviewed;
    // Owned by the Swing thread. Null means the count has not been loaded yet.
    Integer filesSinceReview;
    static final int COUNT_UNAVAILABLE = -1;

    Pull(JsonObject data, String me) {
        this.data = data;
        this.me = me;
        id = data.get("id").getAsInt();
        var from = object(data, "fromRef");
        var to = object(data, "toRef");
        var repository = object(to, "repository");
        project = str(object(repository, "project"), "key");
        repo = str(repository, "slug");
        source = str(from, "displayId");
        target = str(to, "displayId");
        version = target;
        head = str(from, "latestCommit");
        base = str(to, "latestCommit");
        key = project + "/" + repo + "#" + id;
        title = str(data, "title");
        author = user(object(data, "author"));
        description = str(data, "description");
        due = Deadline.parse(description);
        draft = data.has("draft") && data.get("draft").getAsBoolean();
        var match = ISSUE.matcher(source);
        issue = match.find() ? match.group() : "";
        var props = object(data, "properties");
        tasks = number(props, "openTaskCount");
        var people = participants();
        reviewers = people.size();
        JsonObject self = null;
        int yes = 0;
        for (var entry : people) {
            var reviewer = entry.getAsJsonObject();
            var u = object(reviewer, "user");
            if (me.equalsIgnoreCase(str(u, "name")) || me.equalsIgnoreCase(str(u, "slug"))) self = reviewer;
            if (approved(reviewer)) yes++;
        }
        approvals = yes;
        mine = self;
        approved = self != null && approved(self);
        lastReviewed = self == null ? "" : str(self, "lastReviewedCommit");
        newCommits = !lastReviewed.isBlank() && !head.equals(lastReviewed);
        if (!newCommits && !lastReviewed.isBlank()) filesSinceReview = 0;
        lastCandidate = !draft && !approved && reviewers > 1 && yes == reviewers - 1 &&
            !"CONFLICTED".equals(str(object(props, "mergeResult"), "outcome"));
    }

    JsonObject repository(String ref) { return object(object(data, ref), "repository"); }

    boolean assigned() {
        return mine != null && "OPEN".equals(str(data, "state"));
    }

    String version() { return version; }

    boolean sameComparison(Pull other) {
        return key.equals(other.key) && me.equals(other.me) && head.equals(other.head)
            && base.equals(other.base) && lastReviewed.equals(other.lastReviewed);
    }

    String snapshot() {
        var props = object(data, "properties");
        return head + "/" + number(props, "commentCount") + "/" + (tasks + number(props, "resolvedTaskCount"));
    }

    JsonArray participants() { return array(data, "reviewers"); }

    boolean pending() { return !approved && !reviewed && !draft; }

    long age() {
        return Duration.between(Instant.ofEpochMilli(data.get("createdDate").getAsLong()), Instant.now()).toDays();
    }

    int priorityRank() { return priorityRank; }

    static Comparator<Pull> order(boolean priority) {
        Comparator<Pull> group = Comparator.comparingInt(p -> p.pinned ? -1 : p.approved ? 3 : p.reviewed ? 2 : p.draft ? 1 : 0);
        Comparator<Pull> date = Comparator.comparing(p -> p.due, Comparator.nullsLast(Comparator.naturalOrder()));
        return priority ? group.thenComparingInt(Pull::priorityRank).thenComparing(date)
                        : group.thenComparing(date).thenComparingInt(Pull::priorityRank);
    }

    static boolean approved(JsonObject r) {
        return "APPROVED".equals(str(r, "status")) || "true".equals(str(r, "approved"));
    }

    static String user(JsonObject participant) {
        return str(object(participant, "user"), "displayName");
    }

    static JsonObject object(JsonObject o, String name) {
        return o.has(name) && o.get(name).isJsonObject() ? o.getAsJsonObject(name) : new JsonObject();
    }

    static JsonArray array(JsonObject o, String name) {
        return o.has(name) && o.get(name).isJsonArray() ? o.getAsJsonArray(name) : new JsonArray();
    }

    static String str(JsonObject o, String name) {
        return o.has(name) && o.get(name).isJsonPrimitive() ? o.get(name).getAsString() : "";
    }

    static int number(JsonObject o, String name) {
        return o.has(name) ? o.get(name).getAsInt() : 0;
    }
}
