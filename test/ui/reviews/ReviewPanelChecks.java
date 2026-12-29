package reviews;

import java.util.*;
import reviews.discussion.Discussion;
import reviews.model.Details;
import static reviews.ReviewSamples.*;
import static reviews.SwingFixture.*;

final class ReviewPanelChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenStatusIsCleared_hidesBanner();
            whenQueueOpens_showsPinnedFirstAndHidesDrafts();
            whenSearchingByRepositoryAndNumber_filtersQueue();
            whenSelectedReviewIsLoading_disablesApproval();
            whenFilteringDrafts_showsOnlyDraftReviews();
            whenReviewOpens_showsIdentityApprovalAndActions(d);
            whenOpeningChanges_selectsFirstFileAndEnablesPreview(d);
            whenOpeningDiscussionAfterChanges_showsLocationAndReply(d);
            whenDockedHorizontally_keepsSearchAndTabsUsable(d);
            whenResizingToVerticalDock_keepsTabsUsable(d);
            whenReorderingQueue_preservesLoadedSelection(d);
            whenSelectingFolder_disablesFileActions(d);
            whenSelectingFileAfterFolder_resolvesPath(d);
            whenPressingEnter_opensSelectedFile(d);
            whenDisplayingLargeQueue_boundsRendererWork();
            whenDisconnecting_releasesQueuePrototype();
            whenTitleIsTruncated_keepsQueueRowOffTheFileList();
        });
        whenSelectionChangesBeforeScrollRestoration_keepsNewReviewAtTop(d);
    }

    private static void whenSelectionChangesBeforeScrollRestoration_keepsNewReviewAtTop(Details d) throws Exception {
        // Arrange
        var other = samplePull(REQUEST.replace("42,", "75,"));
        var commits = Collections.nCopies(100, "abcd   Author\nUpdate plan");
        var first = new Details(d.pull(), d.from(), d.to(), d.files(), d.threads(), commits, d.build(), true);
        var second = new Details(other, d.from(), d.to(), d.files(), d.threads(), commits, d.build(), true);
        var discussion = new Discussion(d.threads());
        var owner = new ReviewPanel[1];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0] = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
            panel.display(List.of(first.pull(), other));
            panel.queue.list.setSelectedValue(first.pull(), false);
            panel.setSize(1386, 340);
            panel.tabs.setSelectedIndex(3);
            panel.details(first, first, "", discussion, null);
            layout(panel);
        });

        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0];
            var viewport = (javax.swing.JViewport) panel.commits.getParent();
            viewport.setViewPosition(new java.awt.Point(0, 180));
            panel.queue.list.clearSelection();
            panel.queue.list.setSelectedValue(first.pull(), false);

            // Act
            panel.details(first, first, "", discussion, null);
            // Switch before Swing handles the first review's queued scroll restoration.
            panel.queue.list.setSelectedValue(other, false);
            panel.tabs.setSelectedIndex(3);
            panel.details(second, second, "", discussion, null);
            layout(panel);
            viewport.setViewPosition(new java.awt.Point(0, 0));
        });

        // Assert
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0];
            assert panel.selected == second && panel.tabs.getSelectedIndex() == 3;
            assert panel.commits.getVisibleRect().y == 0
                : "Old review moved the new commit list to " + panel.commits.getVisibleRect().y;
        });
    }

    private static void whenStatusIsCleared_hidesBanner() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;

        // Act
        panel.status.setText("");

        // Assert
        assert !panel.status.isVisible();
    }

    private static void whenQueueOpens_showsPinnedFirstAndHidesDrafts() {
        // Arrange
        var review = new AssignedReview();

        // Act
        var model = review.panel.queue.list.getModel();

        // Assert
        assert model.getSize() == 2 && model.getElementAt(0) == review.pinned;
    }

    private static void whenSearchingByRepositoryAndNumber_filtersQueue() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;

        // Act
        panel.queue.search.setText("repo#42");

        // Assert
        assert panel.queue.list.getModel().getSize() == 1;
        assert panel.queue.list.getModel().getElementAt(0) == review.p;
    }

    private static void whenSelectedReviewIsLoading_disablesApproval() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        panel.queue.search.setText("repo#42");

        // Act
        panel.queue.list.setSelectedIndex(0);

        // Assert
        assert !panel.header.approve.isEnabled();
    }

    private static void whenFilteringDrafts_showsOnlyDraftReviews() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        panel.queue.search.setText("repo#42");
        panel.queue.list.setSelectedIndex(0);
        panel.queue.search.setText("");

        // Act
        panel.queue.filter.setSelectedItem("Drafts");

        // Assert
        assert panel.queue.list.getModel().getSize() == 1 && panel.queue.list.getModel().getElementAt(0) == review.draft;
    }

    private static void whenReviewOpens_showsIdentityApprovalAndActions(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;

        // Act
        review.open(d);

        // Assert
        assert panel.header.title.getText().equals("Review plan") : panel.header.title.getText();
        assert panel.queue.count.getText().equals("1 of 3 assigned") : panel.queue.count.getText();
        assert panel.header.number.getText().equals("#42") && panel.header.people.getComponentCount() == 2;
        assert panel.header.reviewers.getText().startsWith("1/2 approved");
        assert ((javax.swing.JLabel) panel.header.people.getComponent(1)).getText().contains("Approved");
        assert panel.header.actions.getComponent(0) == panel.header.comment && panel.header.actions.getComponent(1) == panel.header.needs
            && panel.header.actions.getComponent(2) == panel.header.approve && panel.header.actions.getComponent(4) == panel.header.mark;
        assert panel.header.actions.getComponent(6) == panel.header.copy && panel.header.actions.getComponent(7) == panel.header.open;
    }

    private static void whenOpeningChanges_selectsFirstFileAndEnablesPreview(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);

        // Act
        panel.tabs.setSelectedIndex(1);

        // Assert
        assert panel.files.selectedFile().equals(d.files().getFirst());
        assert panel.header.approve.isEnabled() && panel.preview.isEnabled();
    }

    private static void whenOpeningDiscussionAfterChanges_showsLocationAndReply(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);

        // Act
        panel.tabs.setSelectedIndex(2);

        // Assert
        assert panel.discussion.conversation.getText().contains("plan.md:2") && panel.discussion.conversation.getText().contains("Yes");
    }

    private static void whenDockedHorizontally_keepsSearchAndTabsUsable(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.setSize(1386, 340);

        // Act
        layout(panel);

        // Assert
        assert panel.queue.search.getWidth() > 90 : panel.queue.search.getSize();
        assert panel.tabs.getWidth() > 800 && panel.tabs.getHeight() >= 230 : panel.tabs.getSize();
    }

    private static void whenResizingToVerticalDock_keepsTabsUsable(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.setSize(1386, 340);
        layout(panel);
        panel.setSize(470, 740);

        // Act
        layout(panel);

        // Assert
        assert panel.tabs.getWidth() >= 430 && panel.tabs.getHeight() > 320 : panel.tabs.getSize();
    }

    private static void whenReorderingQueue_preservesLoadedSelection(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.setSize(1386, 340);
        layout(panel);
        panel.setSize(470, 740);
        layout(panel);

        // Act
        panel.queue.order.setSelectedIndex(1);

        // Assert
        assert panel.selected == d && panel.header.review.isEnabled();
    }

    private static void whenSelectingFolder_disablesFileActions(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);

        // Act
        panel.files.setSelectionRow(0);

        // Assert
        assert !panel.diff.isEnabled() && !panel.preview.isEnabled();
    }

    private static void whenSelectingFileAfterFolder_resolvesPath(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.files.setSelectionRow(0);

        // Act
        panel.files.setSelectionRow(2);

        // Assert
        assert panel.files.selectedFile().path().equals("plan.md");
    }

    private static void whenPressingEnter_opensSelectedFile(Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.files.setSelectionRow(0);
        panel.files.setSelectionRow(2);
        panel.diff.addActionListener(e -> review.clicks.add(panel.files.selectedFile().path()));

        // Act
        panel.files.getActionMap().get("open").actionPerformed(null);

        // Assert
        assert review.clicks.removeFirst().equals("plan.md");
    }

    private static void whenDisplayingLargeQueue_boundsRendererWork() {
        // Arrange
        var p = samplePull(REQUEST);
        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        var queue = panel.queue.list;
        queue.setSize(420, 270);
        var renderer = queue.getCellRenderer();
        int[] measured = {0};
        queue.setCellRenderer((list, value, index, selected, focused) -> {
            measured[0]++;
            return renderer.getListCellRendererComponent(list, value, index, selected, focused);
        });
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();

        // Act
        panel.display(Collections.nCopies(500, p));
        var last = queue.getCellBounds(499, 499);

        // Assert
        System.out.printf(Locale.ROOT, "Queue of 500, layout renderer calls: %d, %.1f ms, %.3f MiB allocated on EDT%n",
            measured[0], (System.nanoTime() - start) / 1e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        assert last.height > 0 && last.width == queue.getWidth() && last.y == 499 * last.height : last;
        assert measured[0] <= 2 : "Measured " + measured[0] + " cards for a fixed-height queue";
    }

    // Rider draws an expanded row over the neighboring files and sends clicks there back to the queue.
    private static void whenTitleIsTruncated_keepsQueueRowOffTheFileList() {
        // Arrange
        java.util.function.Consumer<reviews.model.Pull> ignore = p -> {};

        // Act
        var queue = SwingFixture.withRowExpansion(() -> new reviews.queue.QueuePanel(ignore, ignore));
        var expansion = queue.list.getExpandableItemsHandler();

        // Assert
        assert expansion instanceof SwingFixture.RowExpansion : "Rider's row expansion is not installed";
        assert !expansion.isEnabled() : "A truncated PR title covers the file list";
    }

    private static void whenDisconnecting_releasesQueuePrototype() {
        // Arrange
        var p = samplePull(REQUEST);
        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        var queue = panel.queue.list;
        queue.setSize(420, 270);
        panel.display(Collections.nCopies(500, p));

        // Act
        panel.display(List.of());

        // Assert
        assert queue.getPrototypeCellValue() == null : "Disconnected queue retained a PR";
    }
}
