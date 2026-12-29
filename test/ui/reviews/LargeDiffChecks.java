package reviews;

import com.google.gson.*;
import java.util.*;
import static reviews.SwingFixture.*;

final class LargeDiffChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        var range = largeComparison(d);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenDisplayingLargeDiff_collapsesFoldersAndSelectsFirstFile(range);
            whenWalkingEntireTree_followsFolderOrderAndWraps(range);
            whenSelectingLastFile_revealsCollapsedTarget(range);
            whenFirstFileIsReviewed_wrapsToNextFileInFolder(range);
            whenOpeningOverview_defersOtherTabs(range);
            whenOpeningCommits_rendersLazyMessages(range);
            whenOpeningDiffOutsideChanges_restoresReviewProgress(range);
            whenRepeatedlyJumpingToLastFile_usesIndexedLookup(range);
            whenNavigatingUnresolvedThreads_usesTreeOrderWithoutRescanning(range);
            whenJumpingDuringRefresh_keepsTargetVisible(range);
            whenClearingSelection_releasesLargeModels(range);
            whenNewReviewOpensOnChanges_defersOverview(range, d);
            whenReturningToOverview_rendersNewReview(range, d);
        });
    }

    private static Bitbucket.Details largeComparison(Bitbucket.Details d) {
        var files = new ArrayList<ReviewChanges.Change>();
        for (int i = 0; i < 9000; i++) {
            String path = "folder-" + (i % 300) + "/file-" + i + ".java";
            files.add(new ReviewChanges.Change("MODIFY", path, path, d.from(), d.to(), "", false));
        }
        return new Bitbucket.Details(d.pull(), d.from(), d.to(), files, d.threads(), d.commits(), d.build(), d.linearSinceReview());
    }

    private static void whenDisplayingLargeDiff_collapsesFoldersAndSelectsFirstFile(Bitbucket.Details range) {
        // Arrange
        var tree = new AssignedReview().panel.files;
        var files = range.files();
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();

        // Act
        tree.display(range, null);
        long shown = System.nanoTime();
        long allocated = bean.getCurrentThreadAllocatedBytes() - bytes;

        // Assert
        var current = tree.selectedFile();
        assert current == files.getFirst();
        assert tree.getRowCount() <= 330 : "Expanded the entire comparison: " + tree.getRowCount() + " rows";
        System.out.printf(Locale.ROOT, "9,000 files, %d rows, display %.1f ms, %.1f MiB allocated%n",
            tree.getRowCount(), (shown - start) / 1e6, allocated / 1048576.0);
    }

    private static void whenWalkingEntireTree_followsFolderOrderAndWraps(Bitbucket.Details range) {
        // Arrange
        var tree = new AssignedReview().panel.files;
        var files = range.files();
        tree.display(range, null);
        var current = tree.selectedFile();
        var visited = new ReviewChanges.Change[files.size()];
        long start = System.nanoTime();

        // Act
        for (int index = 0; index < visited.length; index++) {
            visited[index] = current;
            current = tree.nextAfter(current);
        }
        long end = System.nanoTime();

        // Assert
        int index = 0;
        for (int folder = 0; folder < 300; folder++) {
            for (int i = folder; i < files.size(); i += 300)
                assert visited[index++] == files.get(i) : "Lost tree order at " + i;
        }
        assert current == files.getFirst();
        System.out.printf(Locale.ROOT, "9,000 files, navigation %.1f ms%n", (end - start) / 1e6);
    }

    private static void whenSelectingLastFile_revealsCollapsedTarget(Bitbucket.Details range) {
        // Arrange
        var tree = new AssignedReview().panel.files;
        var files = range.files();
        tree.display(range, null);

        // Act
        tree.select(files.getLast());

        // Assert
        assert tree.getMinSelectionRow() >= 0 && tree.selectedFile() == files.getLast();
    }

    private static void whenFirstFileIsReviewed_wrapsToNextFileInFolder(Bitbucket.Details range) {
        // Arrange
        var tree = new AssignedReview().panel.files;
        var files = range.files();
        tree.display(range, null);
        tree.select(files.getLast());
        tree.setReviewed(files.getFirst(), true);

        // Act
        var next = tree.nextAfter(files.getLast());

        // Assert
        assert next == files.get(300);
    }

    private static final class CountedFiles extends AbstractList<ReviewChanges.Change> {
        final List<ReviewChanges.Change> files;
        CountedFiles(List<ReviewChanges.Change> files) { this.files = files; }
        int reads;
        public int size() { return files.size(); }
        public ReviewChanges.Change get(int i) { reads++; return files.get(i); }
    }

    private static final class Overview {
        final ReviewPanel panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        final CountedFiles counted;
        final Bitbucket.Details large;
        final Presentation.Discussion messages;
        final List<String> saved;

        Overview(Bitbucket.Details d) {
            panel.display(List.of(d.pull()));
            panel.queue.setSelectedIndex(0);
            var threads = Collections.nCopies(80, d.threads().getFirst());
            counted = new CountedFiles(d.files());
            large = new Bitbucket.Details(d.pull(), d.from(), d.to(), counted, threads,
                Collections.nCopies(1000, "abcd   Author\nMessage"), d.build(), d.linearSinceReview());
            messages = new Presentation.Discussion(threads);
            saved = List.of(d.from() + ".." + d.to(), d.files().getFirst().path());
        }

        void display() {
            panel.details(large, large, "<html><body>Overview</body></html>", messages, saved);
        }

        void openCommits() {
            display();
            panel.tabs.setSelectedIndex(3);
        }
    }

    private static void whenOpeningOverview_defersOtherTabs(Bitbucket.Details range) {
        // Arrange
        var overview = new Overview(range);
        var panel = overview.panel;
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();

        // Act
        overview.display();

        // Assert
        System.out.printf(Locale.ROOT, "Overview with 9,000 files, 80 threads, 1,000 commits: %.1f ms, %.3f MiB allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        assert panel.description.getText().contains("Overview");
        assert panel.tabs.indexOfTab("Changes (9000)") == 1 && panel.tabs.indexOfTab("Discussion (80)") == 2;
        assert panel.tabs.indexOfTab("Commits (1000)") == 3;
        assert panel.files.getRowCount() == 0 : "Overview created " + panel.files.getRowCount() + " hidden file rows";
        assert panel.commits.getDocument().getLength() == 0 && !panel.discussion.conversation.getText().contains("Yes");
    }

    private static void whenOpeningCommits_rendersLazyMessages(Bitbucket.Details range) {
        // Arrange
        var overview = new Overview(range);
        var panel = overview.panel;
        overview.display();

        // Act
        panel.tabs.setSelectedIndex(3);

        // Assert
        assert panel.commits.getText().contains("Message");
    }

    private static void whenOpeningDiffOutsideChanges_restoresReviewProgress(Bitbucket.Details range) {
        // Arrange
        var overview = new Overview(range);
        var panel = overview.panel;
        overview.openCommits();

        // Act
        panel.ensureFiles(); // Open a diff from outside the Changes tab.

        // Assert
        assert panel.files.reviewed(range.files().getFirst());
    }

    private static void whenRepeatedlyJumpingToLastFile_usesIndexedLookup(Bitbucket.Details range) {
        // Arrange
        var overview = new Overview(range);
        var panel = overview.panel;
        overview.openCommits();
        var files = range.files();
        panel.ensureFiles(); // Open a diff from outside the Changes tab.
        var anchor = Pull.object(Bitbucket.commentBody("Check", false, null, files.getLast(), 1, "ADDED"), "anchor");
        var initial = panel.fileForAnchor(anchor);
        var counted = overview.counted;
        counted.reads = 0;
        int matches = 0;
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();

        // Act
        for (int i = 0; i < 100; i++) {
            if (panel.fileForAnchor(anchor) == files.getLast()) matches++;
        }

        // Assert
        assert initial == files.getLast() && matches == 100 : matches;
        System.out.printf(Locale.ROOT, "100 jumps to the last of 9,000 files: %.3f ms, %,d bytes allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, bean.getCurrentThreadAllocatedBytes() - bytes);
        assert counted.reads == 0 : "Repeated jumps scanned " + counted.reads + " file entries";
    }

    private static void whenNavigatingUnresolvedThreads_usesTreeOrderWithoutRescanning(Bitbucket.Details range) {
        // Arrange
        var overview = new Overview(range);
        var panel = overview.panel;
        overview.openCommits();
        var files = range.files();
        panel.ensureFiles(); // Open a diff from outside the Changes tab.
        var counted = overview.counted;
        counted.reads = 0;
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
        int[] visited = new int[100];
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();

        // Act
        for (int i = 0; i < 100; i++) {
            nav.next.doClick(0);
            int id = Pull.number(target[0], "id");
            visited[i] = id;
            nav.opened(files.get(id), target[0]);
        }

        // Assert
        System.out.printf(Locale.ROOT, "100 unresolved jumps across 9,000 files and 500 threads: %.2f ms, %,d bytes allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, bean.getCurrentThreadAllocatedBytes() - bytes);
        assert panel.files.reviewed(files.getFirst()) : "Navigation lost saved progress";
        assert counted.reads == 0 && anchors.reads == anchors.size() : "Rescanned files or threads";
        for (int i = 0; i < visited.length; i++)
            assert visited[i] == i / 2 + (i % 2) * 300 : "Lost tree order at " + i;
    }

    private static ReviewPanel jumpFromDiscussion(Bitbucket.Details range) {
        var overview = new Overview(range);
        var panel = overview.panel;
        overview.openCommits();
        var files = range.files();
        panel.ensureFiles(); // Open a diff from outside the Changes tab.
        var anchor = Pull.object(Bitbucket.commentBody("Check", false, null, files.getLast(), 1, "ADDED"), "anchor");
        panel.setSize(1386, 340);
        panel.tabs.setSelectedIndex(2);
        layout(panel);
        anchor.addProperty("path", files.get(5000).path());
        panel.status.setText("");
        panel.files.select(panel.fileForAnchor(anchor));
        layout(panel);
        panel.status.setText("Refreshing…");
        return panel;
    }

    private static ReviewPanel changesTab(Bitbucket.Details range) {
        var panel = jumpFromDiscussion(range);
        panel.tabs.setSelectedIndex(1);
        layout(panel);
        return panel;
    }

    private static void whenJumpingDuringRefresh_keepsTargetVisible(Bitbucket.Details range) {
        // Arrange
        var files = range.files();
        var panel = jumpFromDiscussion(range);

        // Act
        panel.tabs.setSelectedIndex(1);
        layout(panel);

        // Assert
        assert panel.files.selectedFile() == files.get(5000);
        var viewport = (javax.swing.JViewport) panel.files.getParent();
        var bounds = panel.files.getPathBounds(panel.files.getSelectionPath());
        assert viewport.getViewRect().height > 0;
        var visible = viewport.getViewRect();
        assert visible.y <= bounds.y && visible.getMaxY() >= bounds.getMaxY() : "Jump target " + bounds + " clipped by " + visible;
    }

    private static void whenClearingSelection_releasesLargeModels(Bitbucket.Details range) {
        // Arrange
        var panel = changesTab(range);

        // Act
        panel.queue.clearSelection();

        // Assert
        assert panel.files.getRowCount() == 0 && panel.commits.getDocument().getLength() == 0;
    }

    private static void whenNewReviewOpensOnChanges_defersOverview(Bitbucket.Details range, Bitbucket.Details d) {
        // Arrange
        var panel = changesTab(range);
        panel.queue.clearSelection();
        panel.queue.setSelectedIndex(0);

        // Act
        panel.details(d, d, "<html><body>Next</body></html>", new Presentation.Discussion(d.threads()), null);

        // Assert
        assert !panel.description.getText().contains("Next") && panel.files.selectedFile() == d.files().getFirst();
    }

    private static void whenReturningToOverview_rendersNewReview(Bitbucket.Details range, Bitbucket.Details d) {
        // Arrange
        var panel = changesTab(range);
        panel.queue.clearSelection();
        panel.queue.setSelectedIndex(0);
        panel.details(d, d, "<html><body>Next</body></html>", new Presentation.Discussion(d.threads()), null);

        // Act
        panel.tabs.setSelectedIndex(0);

        // Assert
        assert panel.description.getText().contains("Next");
    }
}
