package reviews;

import com.google.gson.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

final class Pull {
    private static final Pattern ISSUE = Pattern.compile("\\b[A-Z][A-Z0-9]+-\\d+\\b");
    private final long created, updated;
    final long observed = System.nanoTime();
    final int comments;
    private final int totalTasks;
    private final boolean assigned;
    record Revision(String me, String key, String sourceProject, String sourceRepo, String head, String base, String reviewed, boolean authored) {}
    final Revision revision;
    final String lastReviewed, status, reviewerName, reviewerSlug, sourceProject, sourceRepo;
    final String me, project, repo, source, target, head, base, title, author, description, issue, key;
    final LocalDate due;
    final boolean authored, draft, approved, newCommits, lastCandidate;
    final int id, approvals, reviewers, tasks;
    final List<JsonElement> participants;
    String priority = "", qa = "", build = "", version;
    int priorityRank = Integer.MAX_VALUE;
    boolean pinned, reviewed, unreadComments, unreadCommits;
    // Owned by the Swing thread. Null means the count has not been loaded yet.
    Integer filesSinceReview;
    static final int COUNT_UNAVAILABLE = -1;

    Pull(JsonObject data, String me) {
        this(data, me, false);
    }

    Pull(JsonObject data, String me, boolean details) {
        this.me = me;
        id = data.get("id").getAsInt();
        created = data.get("createdDate").getAsLong();
        updated = data.get("updatedDate") instanceof JsonPrimitive date ? date.getAsLong() : 0;
        var from = object(data, "fromRef");
        var origin = object(from, "repository");
        sourceProject = str(object(origin, "project"), "key");
        sourceRepo = str(origin, "slug");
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
        var creator = object(data, "author");
        author = user(creator);
        boolean open = "OPEN".equals(str(data, "state"));
        authored = open && isUser(object(creator, "user"), me);
        // Only assigned reviews use deadlines and Jira. Keep full text and reviewers off the dashboard.
        String text = str(data, "description");
        due = details || authored ? null : Deadline.parse(text);
        description = details ? text : "";
        draft = data.has("draft") && data.get("draft").getAsBoolean();
        if (authored) issue = "";
        else {
            var match = ISSUE.matcher(source);
            issue = match.find() ? match.group() : "";
        }
        var props = object(data, "properties");
        tasks = number(props, "openTaskCount");
        comments = number(props, "commentCount");
        totalTasks = tasks + number(props, "resolvedTaskCount");
        var people = array(data, "reviewers");
        participants = details ? people.asList() : List.of();
        reviewers = people.size();
        JsonObject self = null;
        int yes = 0;
        for (var entry : people) {
            var reviewer = entry.getAsJsonObject();
            if (!authored && isUser(object(reviewer, "user"), me)) self = reviewer;
            if (approved(reviewer)) yes++;
        }
        approvals = yes;
        assigned = self != null && open;
        status = self == null ? "" : str(self, "status");
        var user = self == null ? null : object(self, "user");
        reviewerName = user == null ? "" : str(user, "name");
        reviewerSlug = user == null ? "" : str(user, "slug");
        approved = self != null && approved(self);
        lastReviewed = self == null ? "" : str(self, "lastReviewedCommit");
        revision = new Revision(me, key, sourceProject, sourceRepo, head, base, lastReviewed, authored);
        newCommits = !lastReviewed.isBlank() && !head.equals(lastReviewed);
        if (!newCommits && !lastReviewed.isBlank()) filesSinceReview = 0;
        lastCandidate = assigned && !draft && !approved && reviewers > 1 && yes == reviewers - 1 &&
            !"CONFLICTED".equals(str(object(props, "mergeResult"), "outcome"));
    }

    boolean assigned() { return assigned; }

    static boolean isUser(JsonObject user, String me) {
        return me.equalsIgnoreCase(str(user, "name")) || me.equalsIgnoreCase(str(user, "slug"));
    }

    String version() { return version; }

    boolean sameComparison(Pull other) {
        return revision.equals(other.revision);
    }

    boolean sameIssue(Pull other) {
        return other != null && issue.equals(other.issue) && target.equals(other.target);
    }

    boolean sameActivity(Pull other) {
        return sameComparison(other) && updated == other.updated && comments == other.comments &&
            tasks == other.tasks && totalTasks == other.totalTasks && draft == other.draft &&
            status.equals(other.status) && approvals == other.approvals && reviewers == other.reviewers &&
            lastCandidate == other.lastCandidate;
    }

    String snapshot() { return head + "/" + comments + "/" + totalTasks; }

    boolean pending() { return assigned && !approved && !reviewed && !draft; }

    long age() {
        return Duration.between(Instant.ofEpochMilli(created), Instant.now()).toDays();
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
        return o.get(name) instanceof JsonObject value ? value : new JsonObject();
    }

    static JsonArray array(JsonObject o, String name) {
        return o.get(name) instanceof JsonArray value ? value : new JsonArray();
    }

    static String str(JsonObject o, String name) {
        return o.get(name) instanceof JsonPrimitive value ? value.getAsString() : "";
    }

    static int number(JsonObject o, String name) {
        var value = o.get(name);
        return value == null ? 0 : value.getAsInt();
    }
}
