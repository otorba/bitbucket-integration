package reviews;

import java.util.*;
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
        var model = review.panel.queue.getModel();

        // Assert
        assert model.getSize() == 2 && model.getElementAt(0) == review.pinned;
    }

    private static void whenSearchingByRepositoryAndNumber_filtersQueue() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;

        // Act
        panel.search.setText("repo#42");

        // Assert
        assert panel.queue.getModel().getSize() == 1;
        assert panel.queue.getModel().getElementAt(0) == review.p;
    }

    private static void whenSelectedReviewIsLoading_disablesApproval() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        panel.search.setText("repo#42");

        // Act
        panel.queue.setSelectedIndex(0);

        // Assert
        assert !panel.approve.isEnabled();
    }

    private static void whenFilteringDrafts_showsOnlyDraftReviews() {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        panel.search.setText("repo#42");
        panel.queue.setSelectedIndex(0);
        panel.search.setText("");

        // Act
        panel.filter.setSelectedItem("Drafts");

        // Assert
        assert panel.queue.getModel().getSize() == 1 && panel.queue.getModel().getElementAt(0) == review.draft;
    }

    private static void whenReviewOpens_showsIdentityApprovalAndActions(Bitbucket.Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;

        // Act
        review.open(d);

        // Assert
        assert panel.title.getText().equals("Review plan") : panel.title.getText();
        assert panel.count.getText().equals("1 of 3 assigned") : panel.count.getText();
        assert panel.number.getText().equals("#42") && panel.people.getComponentCount() == 2;
        assert panel.reviewers.getText().startsWith("1/2 approved");
        assert ((javax.swing.JLabel) panel.people.getComponent(1)).getText().contains("Approved");
        assert panel.actions.getComponent(0) == panel.comment && panel.actions.getComponent(1) == panel.needs
            && panel.actions.getComponent(2) == panel.approve && panel.actions.getComponent(4) == panel.mark;
        assert panel.actions.getComponent(6) == panel.copy && panel.actions.getComponent(7) == panel.open;
    }

    private static void whenOpeningChanges_selectsFirstFileAndEnablesPreview(Bitbucket.Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);

        // Act
        panel.tabs.setSelectedIndex(1);

        // Assert
        assert panel.files.selectedFile().equals(d.files().getFirst());
        assert panel.approve.isEnabled() && panel.preview.isEnabled();
    }

    private static void whenOpeningDiscussionAfterChanges_showsLocationAndReply(Bitbucket.Details d) {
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

    private static void whenDockedHorizontally_keepsSearchAndTabsUsable(Bitbucket.Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.setSize(1386, 340);

        // Act
        layout(panel);

        // Assert
        assert panel.search.getWidth() > 90 : panel.search.getSize();
        assert panel.tabs.getWidth() > 800 && panel.tabs.getHeight() >= 230 : panel.tabs.getSize();
    }

    private static void whenResizingToVerticalDock_keepsTabsUsable(Bitbucket.Details d) {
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

    private static void whenReorderingQueue_preservesLoadedSelection(Bitbucket.Details d) {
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
        panel.order.setSelectedIndex(1);

        // Assert
        assert panel.selected == d && panel.review.isEnabled();
    }

    private static void whenSelectingFolder_disablesFileActions(Bitbucket.Details d) {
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

    private static void whenSelectingFileAfterFolder_resolvesPath(Bitbucket.Details d) {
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

    private static void whenPressingEnter_opensSelectedFile(Bitbucket.Details d) {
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
        var queue = panel.queue;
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

    private static void whenDisconnecting_releasesQueuePrototype() {
        // Arrange
        var p = samplePull(REQUEST);
        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        var queue = panel.queue;
        queue.setSize(420, 270);
        panel.display(Collections.nCopies(500, p));

        // Act
        panel.display(List.of());

        // Assert
        assert queue.getPrototypeCellValue() == null : "Disconnected queue retained a PR";
    }
}
