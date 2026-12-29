package reviews;

import com.google.gson.*;
import java.util.*;
import static reviews.SwingFixture.*;

final class LargeDiffChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var review = new AssignedReview();
            review.changes(d);
            largeComparison(review.panel.files, d);
        });
    }

    private static void largeComparison(ChangedFiles tree, Bitbucket.Details d) {
        var files = new ArrayList<ReviewChanges.Change>();
        for (int i = 0; i < 9000; i++) {
            String path = "folder-" + (i % 300) + "/file-" + i + ".java";
            files.add(new ReviewChanges.Change("MODIFY", path, path, d.from(), d.to(), "", false));
        }
        var range = new Bitbucket.Details(d.pull(), d.from(), d.to(), files, d.threads(), d.commits(), d.build(), d.linearSinceReview());
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        tree.display(range, null);
        long shown = System.nanoTime();
        long allocated = bean.getCurrentThreadAllocatedBytes() - bytes;
        var current = tree.selectedFile();
        assert current == files.getFirst();
        for (int folder = 0; folder < 300; folder++) {
            for (int i = folder; i < files.size(); i += 300) {
                assert current == files.get(i) : "Lost tree order at " + i;
                current = tree.nextAfter(current);
            }
        }
        long end = System.nanoTime();
        System.out.printf(Locale.ROOT, "9,000 files, %d rows, display %.1f ms, %.1f MiB allocated, navigation %.1f ms%n",
            tree.getRowCount(), (shown - start) / 1e6, allocated / 1048576.0, (end - shown) / 1e6);
        assert current == files.getFirst();
        assert tree.getRowCount() <= 330 : "Expanded the entire comparison: " + tree.getRowCount() + " rows";
        tree.select(files.getLast());
        assert tree.getMinSelectionRow() >= 0 && tree.selectedFile() == files.getLast();
        tree.setReviewed(files.getFirst(), true);
        assert tree.nextAfter(files.getLast()) == files.get(300);

        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        panel.display(List.of(d.pull()));
        panel.queue.setSelectedIndex(0);
        var threads = Collections.nCopies(80, d.threads().getFirst());
        class CountedFiles extends AbstractList<ReviewChanges.Change> {
            int reads;
            public int size() { return files.size(); }
            public ReviewChanges.Change get(int i) { reads++; return files.get(i); }
        }
        var counted = new CountedFiles();
        var large = new Bitbucket.Details(d.pull(), d.from(), d.to(), counted, threads,
            Collections.nCopies(1000, "abcd   Author\nMessage"), d.build(), d.linearSinceReview());
        var messages = new Presentation.Discussion(threads);
        bytes = bean.getCurrentThreadAllocatedBytes();
        start = System.nanoTime();
        panel.details(large, large, "<html><body>Overview</body></html>", messages,
            List.of(d.from() + ".." + d.to(), files.getFirst().path()));
        System.out.printf(Locale.ROOT, "Overview with 9,000 files, 80 threads, 1,000 commits: %.1f ms, %.3f MiB allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        assert panel.description.getText().contains("Overview");
        assert panel.tabs.indexOfTab("Changes (9000)") == 1 && panel.tabs.indexOfTab("Discussion (80)") == 2;
        assert panel.tabs.indexOfTab("Commits (1000)") == 3;
        assert panel.files.getRowCount() == 0 : "Overview created " + panel.files.getRowCount() + " hidden file rows";
        assert panel.commits.getDocument().getLength() == 0 && !panel.discussion.conversation.getText().contains("Yes");
        panel.tabs.setSelectedIndex(3);
        assert panel.commits.getText().contains("Message");
        panel.ensureFiles(); // Open a diff from outside the Changes tab.
        var anchor = Pull.object(Bitbucket.commentBody("Check", false, null, files.getLast(), 1, "ADDED"), "anchor");
        assert panel.fileForAnchor(anchor) == files.getLast();
        counted.reads = 0;
        bytes = bean.getCurrentThreadAllocatedBytes();
        start = System.nanoTime();
        for (int i = 0; i < 100; i++) assert panel.fileForAnchor(anchor) == files.getLast();
        System.out.printf(Locale.ROOT, "100 jumps to the last of 9,000 files: %.3f ms, %,d bytes allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, bean.getCurrentThreadAllocatedBytes() - bytes);
        assert counted.reads == 0 : "Repeated jumps scanned " + counted.reads + " file entries";
        class Anchors extends AbstractList<JsonObject> {
            int reads;
            public int size() { return 500; }
            public JsonObject get(int i) {
                reads++;
                var thread = Bitbucket.commentBody("Check", false, null, files.get(i), 1, "ADDED");
                thread.addProperty("id", i);
                return thread;
            }
        }
        var anchors = new Anchors();
        var target = new JsonObject[1];
        var nav = new CommentNavigation(panel.files, anchors, (file, thread) -> target[0] = thread);
        nav.opened(files.getFirst(), null);
        bytes = bean.getCurrentThreadAllocatedBytes();
        start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            nav.next.doClick(0);
            int id = Pull.number(target[0], "id");
            assert id == i / 2 + (i % 2) * 300 : "Lost tree order at " + i;
            nav.opened(files.get(id), target[0]);
        }
        System.out.printf(Locale.ROOT, "100 unresolved jumps across 9,000 files and 500 threads: %.2f ms, %,d bytes allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, bean.getCurrentThreadAllocatedBytes() - bytes);
        assert counted.reads == 0 && anchors.reads == anchors.size() : "Rescanned files or threads";
        assert panel.files.reviewed(files.getFirst());
        panel.setSize(1386, 340);
        panel.tabs.setSelectedIndex(2);
        layout(panel);
        anchor.addProperty("path", files.get(5000).path());
        panel.status.setText("");
        panel.files.select(panel.fileForAnchor(anchor));
        layout(panel);
        panel.status.setText("Refreshing…");
        panel.tabs.setSelectedIndex(1);
        layout(panel);
        assert panel.files.selectedFile() == files.get(5000);
        var viewport = (javax.swing.JViewport) panel.files.getParent();
        var bounds = panel.files.getPathBounds(panel.files.getSelectionPath());
        assert viewport.getViewRect().height > 0;
        var visible = viewport.getViewRect();
        assert visible.y <= bounds.y && visible.getMaxY() >= bounds.getMaxY() : "Jump target " + bounds + " clipped by " + visible;
        panel.queue.clearSelection();
        assert panel.files.getRowCount() == 0 && panel.commits.getDocument().getLength() == 0;
        panel.queue.setSelectedIndex(0);
        panel.details(d, d, "<html><body>Next</body></html>", new Presentation.Discussion(d.threads()), null);
        assert !panel.description.getText().contains("Next") && panel.files.selectedFile() == d.files().getFirst();
        panel.tabs.setSelectedIndex(0);
        assert panel.description.getText().contains("Next");
    }
}
