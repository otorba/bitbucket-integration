package reviews;

import java.util.*;
import java.util.function.BiConsumer;
import com.intellij.diff.util.Side;

final class AnchorsChecks {
    static void run() throws Exception {
        sourceLines();
        renamedFile();
        indexedDiscussions();
    }

    private static void sourceLines() throws Exception {
        var anchors = new ArrayList<String>();
        BiConsumer<Integer, String> compose = (line, kind) -> anchors.add(kind + ":" + line);
        assert ReviewDiff.sourceLine(2, 8, compose);
        assert ReviewDiff.sourceLine(-1, 0, compose);
        assert ReviewDiff.sourceLine(9, -1, compose);
        assert !ReviewDiff.sourceLine(-1, -1, compose);
        assert anchors.equals(java.util.List.of("CONTEXT:9", "ADDED:1", "REMOVED:10"));
    }

    private static void renamedFile() throws Exception {
        var rename = new ReviewChanges.Change("MOVE", "new.txt", "old.txt", "", "head", "", false);
        var comment = new com.google.gson.JsonObject();
        var anchor = new com.google.gson.JsonObject();
        comment.add("anchor", anchor);
        String message = "Note";
        anchor.addProperty("path", "old.txt");
        assert !ReviewDiff.matches(rename, anchor);
        anchor.addProperty("fileType", "FROM");
        assert ReviewDiff.matches(rename, anchor) && ReviewDiff.side(rename, anchor) == Side.LEFT;
        anchor.addProperty("orphaned", true);
        assert !ReviewDiff.matches(rename, anchor);
        assert !Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        anchor.remove("orphaned");
        assert Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        anchor.addProperty("diffType", "RANGE");
        assert !Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        comment.remove("anchor");
        assert !Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
    }

    private static void indexedDiscussions() throws Exception {
        var rename = new ReviewChanges.Change("MOVE", "new.txt", "old.txt", "", "head", "", false);
        class Threads extends ArrayList<com.google.gson.JsonObject> {
            int reads;
            @Override public com.google.gson.JsonObject get(int i) { reads++; return super.get(i); }
        }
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
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        var discussion = new Presentation.Discussion(threads);
        threads.reads = 0;
        var found = new ArrayList<Integer>();
        discussion.forFile(rename, false, (at, index) -> found.add(index));
        assert found.equals(java.util.List.of(0, 2)) : found;
        System.out.printf(java.util.Locale.ROOT, "500 plain comments: %.2f MiB allocated, %d threads read for one diff%n",
            (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0, threads.reads);
        assert threads.reads <= 4 : "Diff scanned " + threads.reads + " threads for four candidate anchors";
        found.clear();
        discussion.forFile(rename, true, (at, index) -> found.add(index));
        assert found.equals(java.util.List.of(0, 1, 2)) && discussion.closed == 1;
    }
}
