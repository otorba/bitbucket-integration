package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;

final class QueueCountsChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var since = api.sinceReview(d, ignored -> {});
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"head\"");
            var caughtUp = api.details(p);
            site.current = REQUEST.replace(",\"lastReviewedCommit\":\"old\"", "");
            var firstReview = api.details(p);
            javax.swing.SwingUtilities.invokeAndWait(() -> rangeSelection(d, since, firstReview, caughtUp));
        }
    }

    private static void rangeSelection(Bitbucket.Details d, Bitbucket.Details since, Bitbucket.Details firstReview, Bitbucket.Details caughtUp) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        var incremental = since.files().getFirst();
        panel.tabs.setSelectedIndex(1);
        assert panel.since.isEnabled() && !panel.since.isSelected();
        panel.since.doClick();
        panel.tabs.setSelectedIndex(0);
        panel.tabs.setSelectedIndex(1);
        assert panel.since.isEnabled() && panel.comparisonHint.getText().contains("cancel") && !panel.diff.isEnabled()
            : "Cannot cancel comparison while loading: " + panel.comparisonHint.getText();
        panel.loadingChanges(100);
        assert panel.comparisonHint.getText().contains("100 files");
        panel.since.doClick();
        assert !panel.since.isSelected() && review.comparisons.get() == 2;
        panel.comparison(d, null);
        assert panel.diff.isEnabled();
        panel.since.doClick();
        assert review.comparisons.get() == 3;
        panel.comparison(since, null);
        assert panel.since.isSelected() && panel.selected == since;
        var card = (javax.swing.JComponent) panel.queue.getCellRenderer()
            .getListCellRendererComponent(panel.queue, review.p, 0, false, false);
        assert card.getToolTipText().contains("1 file since review") : "Queue lost the comparison count: " + card.getToolTipText();
        assert Presentation.flags(review.p).startsWith("1 file since review");
        assert !Presentation.flags(firstReview.pull()).contains("since review");
        assert Presentation.flags(caughtUp.pull()).startsWith("0 files since review");
        assert Presentation.flags(review.pinned).startsWith("Counting files");
        assert panel.files.selectedFile().equals(incremental) && !panel.files.next.isEnabled();
        assert panel.comparisonHint.getText().contains("old");
        panel.comparison(d, null);
        assert !panel.since.isSelected() && panel.selected == d && panel.files.next.isEnabled();
        panel.details(firstReview, firstReview, "", new Presentation.Discussion(firstReview.threads()), null);
        assert !panel.since.isEnabled() && panel.comparisonHint.getText().contains("No previous");
        panel.details(caughtUp, caughtUp, "", new Presentation.Discussion(caughtUp.threads()), null);
        assert !panel.since.isEnabled() && panel.comparisonHint.getText().contains("No changes");
        panel.search.setText("");
        var approved = samplePull(REQUEST.replace("UNAPPROVED", "APPROVED"));
        panel.display(List.of(approved, review.pinned));
        panel.filter.setSelectedItem("New commits");
        assert panel.queue.getModel().getSize() == 2 && panel.queue.getModel().getElementAt(1) == approved;
        assert Presentation.flags(approved).startsWith("1 file since review") : "Refresh discarded a matching count";
        queueCounts(panel, approved, firstReview.pull(), caughtUp.pull(), review.pinned, review.draft);
    }

    private static void queueCounts(ReviewPanel panel, Pull cached, Pull first, Pull caughtUp, Pull pinned, Pull draft) {
        var requests = new ArrayList<Pull>();
        var callbacks = new ArrayList<java.util.function.IntConsumer>();
        var tasks = new ArrayList<java.util.concurrent.FutureTask<Void>>();
        var loader = new QueueCounts(panel.queue, (pull, done) -> {
            requests.add(pull);
            callbacks.add(done);
            var task = new java.util.concurrent.FutureTask<Void>(() -> null);
            tasks.add(task);
            return task;
        });
        panel.queue.setListData(new Pull[]{first, caughtUp, cached, pinned, draft});
        loader.visibleRows(0, 3);
        loader.visibleRows(2, 3);
        assert requests.equals(List.of(pinned)) : "Expected a single visible, uncached PR, got " + requests.size();
        callbacks.getFirst().accept(0);
        assert Presentation.flags(pinned).startsWith("0 files since review");
        assert requests.size() == 1 : "Fetched an offscreen PR";
        loader.visibleRows(3, 4);
        assert requests.equals(List.of(pinned, draft));
        loader.visibleRows(-1, -1);
        assert tasks.getLast().isCancelled() : "Hidden queue kept the count request running";
        loader.visibleRows(3, 4);
        callbacks.get(1).accept(9);
        assert draft.filesSinceReview == null : "Late result replaced a new count";
        callbacks.getLast().accept(Pull.COUNT_UNAVAILABLE);
        assert Presentation.flags(draft).startsWith("Count unavailable");
        loader.visibleRows(0, 4);
        assert requests.size() == 3 : "Continuously retried failed counts";
        var next = samplePull(REQUEST.replace("head", "new"));
        panel.display(List.of(next));
        loader.visibleRows(0, 0);
        assert requests.getLast() == next : "Reused a stale count for a new revision";
        callbacks.getLast().accept(7);
        assert Presentation.flags(next).startsWith("7 files since review");
        var revised = samplePull(REQUEST.replace("head", "new").replace("old", "newer"));
        panel.display(List.of(revised));
        loader.visibleRows(0, 0);
        assert requests.getLast() == revised : "Reused the count after the user reviewed again";
        loader.dispose();
        assert tasks.getLast().isCancelled();
        callbacks.getLast().accept(4);
        assert revised.filesSinceReview == null;
    }
}
