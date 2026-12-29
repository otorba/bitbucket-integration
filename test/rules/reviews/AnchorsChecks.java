package reviews;

import java.util.*;
import java.util.function.BiConsumer;
import com.intellij.diff.util.Side;
import reviews.diff.ReviewDiff;
import reviews.discussion.Discussion;
import reviews.model.Change;

final class AnchorsChecks {
    private static final Change RENAME = new Change(
        "MOVE", "new.txt", "old.txt", "", "head", "", false);

    static void run() throws Exception {
        whenMappingSourceLines_composesOnlyValidOneBasedAnchors();
        whenMatchingPreviousPath_requiresLiveSourceAnchor();
        whenRenderingAuthorThread_offersJumpOnlyForCurrentFile();
        whenOpeningRenamedFile_readsOnlyMatchingThreads();
    }

    private static void whenMappingSourceLines_composesOnlyValidOneBasedAnchors() throws Exception {
        record Case(int left, int right, List<String> expected) {}
        for (var row : List.of(
                new Case(2, 8, List.of("CONTEXT:9")),
                new Case(-1, 0, List.of("ADDED:1")),
                new Case(9, -1, List.of("REMOVED:10")),
                new Case(-1, -1, List.of()))) {
            // Arrange
            var anchors = new ArrayList<String>();
            BiConsumer<Integer, String> compose = (line, kind) -> anchors.add(kind + ":" + line);

            // Act
            boolean valid = ReviewDiff.sourceLine(row.left, row.right, compose);

            // Assert
            assert valid == !row.expected.isEmpty() : row;
            assert anchors.equals(row.expected) : row + " got " + anchors;
        }
    }

    private static void whenMatchingPreviousPath_requiresLiveSourceAnchor() throws Exception {
        record Case(boolean source, boolean orphaned, boolean expected) {}
        for (var row : List.of(new Case(false, false, false), new Case(true, false, true), new Case(true, true, false))) {
            // Arrange
            var anchor = new com.google.gson.JsonObject();
            anchor.addProperty("path", "old.txt");
            if (row.source) anchor.addProperty("fileType", "FROM");
            if (row.orphaned) anchor.addProperty("orphaned", true);

            // Act
            boolean matches = RENAME.matches(anchor);

            // Assert
            assert matches == row.expected : row;
            if (matches) assert RENAME.side(anchor) == Side.LEFT : row;
        }
    }

    private static void whenRenderingAuthorThread_offersJumpOnlyForCurrentFile() throws Exception {
        record Case(boolean orphaned, boolean range, boolean general, boolean jump) {}
        for (var row : List.of(new Case(true, false, false, false), new Case(false, false, false, true),
                new Case(false, true, false, false), new Case(false, true, true, false))) {
            // Arrange
            var comment = new com.google.gson.JsonObject();
            var anchor = new com.google.gson.JsonObject();
            comment.add("anchor", anchor);
            String message = "Note";
            anchor.addProperty("path", "old.txt");
            anchor.addProperty("fileType", "FROM");
            if (row.orphaned) anchor.addProperty("orphaned", true);
            if (row.range) anchor.addProperty("diffType", "RANGE");
            if (row.general) comment.remove("anchor");

            // Act
            var html = Discussion.threadHtml(comment, 0, message, false, true);

            // Assert
            assert html.contains("Show in diff") == row.jump : row;
        }
    }

    private static final class Threads extends ArrayList<com.google.gson.JsonObject> {
        int reads;
        @Override public com.google.gson.JsonObject get(int i) { reads++; return super.get(i); }
    }

    private static Threads indexedThreads() {
        var threads = new Threads();
        for (int i = 0; i < 500; i++) {
            var thread = new com.google.gson.JsonObject();
            thread.addProperty("text", "Please check this change");
            var at = new com.google.gson.JsonObject();
            at.addProperty("path", switch (i) {
                case 0, 1 -> "new.txt";
                case 2, 3 -> "old.txt";
                default -> "file" + i;
            });
            if (i == 1) thread.addProperty("threadResolved", true);
            if (i == 2) at.addProperty("fileType", "FROM");
            thread.add("anchor", at);
            threads.add(thread);
        }
        return threads;
    }

    private static void whenOpeningRenamedFile_readsOnlyMatchingThreads() throws Exception {
        record Case(boolean showResolved, List<Integer> expected) {}
        for (var row : List.of(new Case(false, List.of(0, 2)), new Case(true, List.of(0, 1, 2)))) {
            // Arrange
            var threads = indexedThreads();
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long bytes = bean.getCurrentThreadAllocatedBytes();
            var discussion = new Discussion(threads);
            threads.reads = 0;
            var found = new ArrayList<Integer>();

            // Act
            discussion.forFile(RENAME, row.showResolved, (at, index) -> found.add(index));

            // Assert
            assert found.equals(row.expected) : row + " got " + found;
            assert discussion.closed == 1;
            assert threads.reads <= 4 : "Diff scanned " + threads.reads + " threads for four candidate anchors";
            System.out.printf(java.util.Locale.ROOT, "500 plain comments: %.2f MiB allocated, %d threads read for one diff%n",
                (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0, threads.reads);
        }
    }
}
