package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;

final class QueueCountsChecks {
    static void run() throws Exception {
        Bitbucket.Details d, since, firstReview, caughtUp;
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            d = api.details(p);
            since = api.sinceReview(d, ignored -> {});
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"head\"");
            caughtUp = api.details(p);
            site.current = REQUEST.replace(",\"lastReviewedCommit\":\"old\"", "");
            firstReview = api.details(p);
        }
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenOpeningChanges_offersComparison(d);
            whenReturningDuringLoad_keepsCancelAvailable(d);
            whenComparisonReportsProgress_updatesHint(d);
            whenCancellingComparison_requestsFullDiff(d);
            whenFullDiffReturns_reenablesDiff(d);
            whenRetryingAfterCancellation_requestsRangeAgain(d);
            whenRangeLoads_selectsOnlyChangedFile(d, since);
            whenRangeLoads_updatesQueueCountAndTooltip(d, since);
            whenReturningToFullDiff_restoresNavigation(d, since);
            whenReviewBaselineIsMissingOrCurrent_explainsDisabledComparison(d, since, firstReview, caughtUp);
            whenFilteringNewCommitsAfterRefresh_preservesMatchingCount(d, since);
            whenVisibleRowsOverlap_requestsOnlyUncachedVisiblePull(d, since, firstReview, caughtUp);
            whenVisibleCountCompletes_skipsOffscreenRows(d, since, firstReview, caughtUp);
            whenDraftScrollsIntoView_requestsItsCount(d, since, firstReview, caughtUp);
            whenQueueHides_cancelsPendingCount(d, since, firstReview, caughtUp);
            whenOldRequestFinishes_ignoresObsoleteCount(d, since, firstReview, caughtUp);
            whenCountFails_showsUnavailable(d, since, firstReview, caughtUp);
            whenUnavailableCountStaysVisible_avoidsRetryLoop(d, since, firstReview, caughtUp);
            whenSourceHeadChanges_requestsFreshCount(d, since, firstReview, caughtUp);
            whenNewHeadCountArrives_showsNewValue(d, since, firstReview, caughtUp);
            whenLastReviewChanges_requestsFreshCount(d, since, firstReview, caughtUp);
            whenQueueIsDisposed_cancelsPendingRequest(d, since, firstReview, caughtUp);
            whenRequestFinishesAfterDisposal_ignoresCount(d, since, firstReview, caughtUp);
        });
    }

    private static AssignedReview loading(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.since.doClick(0);
        panel.tabs.setSelectedIndex(0);
        return review;
    }

    private static AssignedReview cancelled(Bitbucket.Details d) {
        var review = loading(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(1);
        panel.loadingChanges(100);
        panel.since.doClick(0);
        return review;
    }

    private static void whenOpeningChanges_offersComparison(Bitbucket.Details d) {
        // Arrange
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);

        // Act
        panel.tabs.setSelectedIndex(1);

        // Assert
        assert panel.since.isEnabled() && !panel.since.isSelected();
    }

    private static void whenReturningDuringLoad_keepsCancelAvailable(Bitbucket.Details d) {
        // Arrange
        var panel = loading(d).panel;

        // Act
        panel.tabs.setSelectedIndex(1);

        // Assert
        assert panel.since.isEnabled() && panel.comparisonHint.getText().contains("cancel") && !panel.diff.isEnabled()
            : "Cannot cancel comparison while loading: " + panel.comparisonHint.getText();
    }

    private static void whenComparisonReportsProgress_updatesHint(Bitbucket.Details d) {
        // Arrange
        var panel = loading(d).panel;
        panel.tabs.setSelectedIndex(1);

        // Act
        panel.loadingChanges(100);

        // Assert
        assert panel.comparisonHint.getText().contains("100 files");
    }

    private static void whenCancellingComparison_requestsFullDiff(Bitbucket.Details d) {
        // Arrange
        var review = loading(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(1);
        panel.loadingChanges(100);

        // Act
        panel.since.doClick(0);

        // Assert
        assert !panel.since.isSelected() && review.comparisons.get() == 2;
    }

    private static void whenFullDiffReturns_reenablesDiff(Bitbucket.Details d) {
        // Arrange
        var panel = cancelled(d).panel;

        // Act
        panel.comparison(d, null);

        // Assert
        assert panel.diff.isEnabled();
    }

    private static void whenRetryingAfterCancellation_requestsRangeAgain(Bitbucket.Details d) {
        // Arrange
        var review = cancelled(d);
        var panel = review.panel;
        panel.comparison(d, null);

        // Act
        panel.since.doClick(0);

        // Assert
        assert review.comparisons.get() == 3;
    }

    private static void whenRangeLoads_selectsOnlyChangedFile(Bitbucket.Details d, Bitbucket.Details since) {
        // Arrange
        var review = cancelled(d);
        var panel = review.panel;
        panel.comparison(d, null);
        panel.since.doClick(0);
        var incremental = since.files().getFirst();

        // Act
        panel.comparison(since, null);

        // Assert
        assert panel.since.isSelected() && panel.selected == since;
        assert panel.files.selectedFile().equals(incremental) && !panel.files.next.isEnabled();
        assert panel.comparisonHint.getText().contains("old");
    }

    private static void whenRangeLoads_updatesQueueCountAndTooltip(Bitbucket.Details d, Bitbucket.Details since) {
        // Arrange
        var review = cancelled(d);
        var panel = review.panel;
        panel.comparison(d, null);
        panel.since.doClick(0);

        // Act
        panel.comparison(since, null);

        // Assert
        var card = (javax.swing.JComponent) panel.queue.getCellRenderer()
            .getListCellRendererComponent(panel.queue, review.p, 0, false, false);
        assert card.getToolTipText().contains("1 file since review") : "Queue lost the comparison count: " + card.getToolTipText();
        assert Presentation.flags(review.p).startsWith("1 file since review");
        assert Presentation.flags(review.pinned).startsWith("Counting files");
    }

    private static void whenReturningToFullDiff_restoresNavigation(Bitbucket.Details d, Bitbucket.Details since) {
        // Arrange
        var review = cancelled(d);
        var panel = review.panel;
        panel.comparison(d, null);
        panel.since.doClick(0);
        panel.comparison(since, null);

        // Act
        panel.comparison(d, null);

        // Assert
        assert !panel.since.isSelected() && panel.selected == d && panel.files.next.isEnabled();
    }

    private static void whenReviewBaselineIsMissingOrCurrent_explainsDisabledComparison(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details firstReview, Bitbucket.Details caughtUp) {
        record Case(Bitbucket.Details details, String hint, boolean reviewed) {}
        for (var row : List.of(new Case(firstReview, "No previous", false), new Case(caughtUp, "No changes", true))) {
            // Arrange
            var review = cancelled(d);
            var panel = review.panel;
            panel.comparison(d, null);
            panel.since.doClick(0);
            panel.comparison(since, null);
            panel.comparison(d, null);

            // Act
            panel.details(row.details, row.details, "", new Presentation.Discussion(row.details.threads()), null);

            // Assert
            assert !panel.since.isEnabled() && panel.comparisonHint.getText().contains(row.hint) : row.hint;
            var flags = Presentation.flags(row.details.pull());
            assert row.reviewed ? flags.startsWith("0 files since review") : !flags.contains("since review") : flags;
        }
    }

    private static AssignedReview refreshed(Bitbucket.Details d, Bitbucket.Details since, Pull approved) {
        var review = cancelled(d);
        var panel = review.panel;
        panel.comparison(d, null);
        panel.since.doClick(0);
        panel.comparison(since, null);
        panel.comparison(d, null);
        panel.search.setText("");
        panel.display(List.of(approved, review.pinned));
        return review;
    }

    private static void whenFilteringNewCommitsAfterRefresh_preservesMatchingCount(Bitbucket.Details d, Bitbucket.Details since) {
        // Arrange
        var approved = samplePull(REQUEST.replace("UNAPPROVED", "APPROVED"));
        var panel = refreshed(d, since, approved).panel;

        // Act
        panel.filter.setSelectedItem("New commits");

        // Assert
        assert panel.queue.getModel().getSize() == 2 && panel.queue.getModel().getElementAt(1) == approved;
        assert Presentation.flags(approved).startsWith("1 file since review") : "Refresh discarded a matching count";
    }

    private static final class Counts {
        final ReviewPanel panel;
        final Pull pinned, draft;
        final List<Pull> requests = new ArrayList<>();
        final List<java.util.function.IntConsumer> callbacks = new ArrayList<>();
        final List<java.util.concurrent.FutureTask<Void>> tasks = new ArrayList<>();
        final QueueCounts loader;

        Counts(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
            var approved = samplePull(REQUEST.replace("UNAPPROVED", "APPROVED"));
            var review = refreshed(d, since, approved);
            panel = review.panel;
            pinned = review.pinned;
            draft = review.draft;
            panel.filter.setSelectedItem("New commits");
            loader = new QueueCounts(panel.queue, (pull, done) -> {
                requests.add(pull);
                callbacks.add(done);
                var task = new java.util.concurrent.FutureTask<Void>(() -> null);
                tasks.add(task);
                return task;
            });
            panel.queue.setListData(new Pull[]{first.pull(), caughtUp.pull(), approved, pinned, draft});
        }

        void countPinned() {
            loader.visibleRows(0, 3);
            loader.visibleRows(2, 3);
            callbacks.getFirst().accept(0);
        }

        void showDraftAgain() {
            countPinned();
            loader.visibleRows(3, 4);
            loader.visibleRows(-1, -1);
            loader.visibleRows(3, 4);
        }

        void failDraftCount() {
            showDraftAgain();
            callbacks.get(1).accept(9);
            callbacks.getLast().accept(Pull.COUNT_UNAVAILABLE);
        }

        Pull countNewHead() {
            failDraftCount();
            loader.visibleRows(0, 4);
            var next = samplePull(REQUEST.replace("head", "new"));
            panel.display(List.of(next));
            loader.visibleRows(0, 0);
            return next;
        }

        Pull reviewAgain() {
            countNewHead();
            callbacks.getLast().accept(7);
            var revised = samplePull(REQUEST.replace("head", "new").replace("old", "newer"));
            panel.display(List.of(revised));
            loader.visibleRows(0, 0);
            return revised;
        }
    }

    private static void whenVisibleRowsOverlap_requestsOnlyUncachedVisiblePull(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.loader.visibleRows(0, 3);

        // Act
        counts.loader.visibleRows(2, 3);

        // Assert
        assert counts.requests.equals(List.of(counts.pinned)) : "Expected a single visible, uncached PR, got " + counts.requests.size();
    }

    private static void whenVisibleCountCompletes_skipsOffscreenRows(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.loader.visibleRows(0, 3);
        counts.loader.visibleRows(2, 3);

        // Act
        counts.callbacks.getFirst().accept(0);

        // Assert
        assert Presentation.flags(counts.pinned).startsWith("0 files since review");
        assert counts.requests.size() == 1 : "Fetched an offscreen PR";
    }

    private static void whenDraftScrollsIntoView_requestsItsCount(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.countPinned();

        // Act
        counts.loader.visibleRows(3, 4);

        // Assert
        assert counts.requests.equals(List.of(counts.pinned, counts.draft));
    }

    private static void whenQueueHides_cancelsPendingCount(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.countPinned();
        counts.loader.visibleRows(3, 4);

        // Act
        counts.loader.visibleRows(-1, -1);

        // Assert
        assert counts.tasks.getLast().isCancelled() : "Hidden queue kept the count request running";
    }

    private static void whenOldRequestFinishes_ignoresObsoleteCount(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.showDraftAgain();

        // Act
        counts.callbacks.get(1).accept(9);

        // Assert
        assert counts.draft.filesSinceReview == null : "Late result replaced a new count";
    }

    private static void whenCountFails_showsUnavailable(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.showDraftAgain();
        counts.callbacks.get(1).accept(9);

        // Act
        counts.callbacks.getLast().accept(Pull.COUNT_UNAVAILABLE);

        // Assert
        assert Presentation.flags(counts.draft).startsWith("Count unavailable");
    }

    private static void whenUnavailableCountStaysVisible_avoidsRetryLoop(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.failDraftCount();

        // Act
        counts.loader.visibleRows(0, 4);

        // Assert
        assert counts.requests.size() == 3 : "Continuously retried failed counts";
    }

    private static void whenSourceHeadChanges_requestsFreshCount(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.failDraftCount();
        counts.loader.visibleRows(0, 4);
        var next = samplePull(REQUEST.replace("head", "new"));
        counts.panel.display(List.of(next));

        // Act
        counts.loader.visibleRows(0, 0);

        // Assert
        assert counts.requests.getLast() == next : "Reused a stale count for a new revision";
    }

    private static void whenNewHeadCountArrives_showsNewValue(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        var next = counts.countNewHead();

        // Act
        counts.callbacks.getLast().accept(7);

        // Assert
        assert Presentation.flags(next).startsWith("7 files since review");
    }

    private static void whenLastReviewChanges_requestsFreshCount(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.countNewHead();
        counts.callbacks.getLast().accept(7);
        var revised = samplePull(REQUEST.replace("head", "new").replace("old", "newer"));
        counts.panel.display(List.of(revised));

        // Act
        counts.loader.visibleRows(0, 0);

        // Assert
        assert counts.requests.getLast() == revised : "Reused the count after the user reviewed again";
    }

    private static void whenQueueIsDisposed_cancelsPendingRequest(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        counts.reviewAgain();

        // Act
        counts.loader.dispose();

        // Assert
        assert counts.tasks.getLast().isCancelled();
    }

    private static void whenRequestFinishesAfterDisposal_ignoresCount(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details first, Bitbucket.Details caughtUp) {
        // Arrange
        var counts = new Counts(d, since, first, caughtUp);
        var revised = counts.reviewAgain();
        counts.loader.dispose();

        // Act
        counts.callbacks.getLast().accept(4);

        // Assert
        assert revised.filesSinceReview == null;
    }
}
