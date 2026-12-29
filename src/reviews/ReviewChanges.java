package reviews;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import static reviews.BitbucketHttp.*;
import static reviews.Pull.*;

// Keep queue counts and opened comparisons on the same revision and merge rules.
final class ReviewChanges {
    private final BitbucketHttp http;

    ReviewChanges(BitbucketHttp http) {
        this.http = http;
    }

    // Keep small comparisons for the Changes tab. Bound speculative work for large queue rows.
    private static final int QUEUE_FILE_LIMIT = 2048;

    record Range(int count, List<Change> files) {}

    record Change(String type, String path, String oldPath, String since, String until, String contentId, boolean executable) {
        private static Change read(JsonObject item, String since, String until, boolean compareContent) {
            String path = str(object(item, "path"), "toString");
            String old = item.has("srcPath") ? str(object(item, "srcPath"), "toString") : "";
            return new Change(str(item, "type"), path, old.isEmpty() ? path : old, since, until,
                compareContent ? str(item, "contentId") : "", compareContent && "true".equals(str(item, "executable")));
        }

        // A copy introduces a new file without removing its source.
        private String origin() { return type.equals("MOVE") ? oldPath : path; }

        private boolean sameFile(Change before) {
            if (type.equals("DELETE") || before.type.equals("DELETE")) return type.equals(before.type);
            return path.equals(before.path) && !contentId.isEmpty() && contentId.equals(before.contentId)
                && executable == before.executable;
        }
    }

    Range compareReviews(Pull p, String base, List<Change> current, boolean queue, IntConsumer progress)
        throws IOException, InterruptedException {
        // Both immutable revisions are in the source repo, including the effective base of a fork PR.
        // Comparing the reviewed tip against that base excludes files inherited from the target.
        String url = API + repository(p, true) + "/compare/changes?from=" + encode(p.lastReviewed)
            + "&to=" + encode(base);
        var previous = new LinkedHashMap<String, Change>();
        var moves = new HashMap<String, String>();
        var additions = new HashMap<String, String>();
        http.pages(url, 500, page -> {
            for (var item : array(page, "values")) {
                var old = Change.read(item.getAsJsonObject(), "", p.lastReviewed, true);
                previous.put(old.path, old);
                if (old.type.equals("MOVE")) moves.put(old.oldPath, old.path);
                if (old.type.equals("ADD") && !old.contentId.isEmpty())
                    additions.merge(old.contentId, old.path, (a, b) -> "");
            }
            progress.accept(previous.size());
        });

        // An added file renamed after review appears as two ADDs against the target.
        // Match only unique, identical blobs whose original path is no longer in the PR.
        var destinations = new HashMap<String, String>();
        if (!additions.isEmpty()) {
            for (var file : current) {
                var old = previous.get(file.path);
                if (old != null) additions.remove(old.contentId, old.path);
                if (file.type.equals("ADD") && additions.containsKey(file.contentId))
                    destinations.merge(file.contentId, file.path, (a, b) -> "");
            }
        }

        var files = queue && current.size() + previous.size() > QUEUE_FILE_LIMIT ? null : new ArrayList<Change>();
        int count = 0;
        for (var file : current) {
            var old = previous.remove(file.path);
            if (old == null) {
                String origin = file.origin();
                String key = moves.getOrDefault(origin, origin);
                if (file.path.equals(destinations.get(file.contentId)))
                    key = additions.getOrDefault(file.contentId, key);
                old = previous.remove(key);
            }
            if (old != null && file.sameFile(old)) continue;
            count++;
            if (files == null) continue;
            String type = file.type;
            String before = file.oldPath;
            String after = file.path;
            if (old != null) {
                before = old.path;
                if (old.type.equals("DELETE")) type = "ADD";
                else if (type.equals("DELETE")) after = before;
                else type = before.equals(after) ? "MODIFY" : "MOVE";
            }
            files.add(new Change(type, after, before, p.lastReviewed, p.head, "", false));
        }
        if (files == null) return new Range(count + previous.size(), null);
        // A reverted change disappears from the current PR but still needs to be reviewed.
        for (var old : previous.values()) {
            String type = switch (old.type) {
                case "ADD", "COPY" -> "DELETE";
                case "DELETE" -> "ADD";
                default -> old.type;
            };
            files.add(new Change(type, old.origin(), old.path, p.lastReviewed, p.head, "", false));
        }
        return new Range(files.size(), files);
    }

    String fullChanges(Pull p, List<Change> files, boolean compareContent) throws IOException, InterruptedException {
        return changePages(p, "", values -> {
            for (var item : values) files.add(Change.read(item.getAsJsonObject(), "", p.head, compareContent));
        });
    }

    Range rangeFiles(Pull p, boolean queue, IntConsumer progress) throws IOException, InterruptedException {
        var files = new ArrayList<Change>();
        int[] count = {0};
        changePages(p, p.lastReviewed, values -> {
            if (!queue || count[0] + values.size() <= QUEUE_FILE_LIMIT) {
                for (var item : values) files.add(Change.read(item.getAsJsonObject(), p.lastReviewed, p.head, false));
            }
            count[0] += values.size();
            progress.accept(count[0]);
        });
        return new Range(count[0], files.size() == count[0] ? files : null);
    }

    private String changePages(Pull p, String since, Consumer<JsonArray> consume) throws IOException, InterruptedException {
        String url = API + link(p);
        String[] base = new String[1];
        String range = since.isEmpty() ? "" : "?changeScope=RANGE&sinceId=" + encode(since) + "&untilId=" + encode(p.head);
        http.pages(url + "/changes" + range, 500, page -> {
            String from = str(page, "fromHash"), to = str(page, "toHash");
            if (from.isEmpty() || !p.head.equals(to) || !since.isEmpty() && !from.equals(since)
                || base[0] != null && !from.equals(base[0]))
                throw new IllegalStateException("Changes no longer match the selected revision. Refresh.");
            base[0] = from;
            consume.accept(array(page, "values"));
        });
        return base[0];
    }
}
