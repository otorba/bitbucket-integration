package reviews;

import java.io.IOException;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;

final class SelectionRefreshChecks {
    static void run() throws Exception {
        whenTargetMoves_requestsOneRefreshWithoutCachingStaleDetails();
        whenQueueCatchesUp_reselectsSamePullAtNewTarget();
        whenReopeningLatestRevision_cachesUpdatedComparison();
        whenTargetMovesAgain_retriesAtMostOnce();
        whenConnectionFails_reportsErrorWithoutRefreshing();
        whenSelectedPullMerges_requestsRefresh();
        whenMergedPullLeavesQueue_clearsSelectionUsingOnlyReads();
    }

    private static final class Selection {
        final List<Pull> loads = new ArrayList<>();
        final java.util.concurrent.atomic.AtomicInteger refreshes = new java.util.concurrent.atomic.AtomicInteger();
        final ReviewPanel panel;
        final Pull old;
        final Bitbucket client;
        final Loopback site;

        Selection(Loopback site) throws Exception {
            this.site = site;
            client = site.api;
            var queue = client.inbox().pulls();
            var owner = new ReviewPanel[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = owner[0] = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.list.setSelectedIndex(0);
            });
            panel = owner[0];
            old = loads.getLast();
            site.current = REQUEST.replace("target", "updated-target");
        }

        void openStaleRow() throws Exception {
            var mismatch = Checks.rejection(IOException.class, () -> client.overview(loads.getLast(), 1));
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
        }

        void refresh() throws Exception {
            var latest = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(latest, true));
        }

        void followTarget() throws Exception {
            openStaleRow();
            site.dashboard = site.current;
            refresh();
        }

        List<Pull> moveTargetAgain() throws Exception {
            followTarget();
            var selected = loads.getLast();
            var result = client.overview(selected, 1);
            // The server can advance again while the refreshed row is opening.
            var rows = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.display(rows);
                panel.details(result.data(), result.data(), result.html(), result.discussion(), null);
            });
            site.current = REQUEST.replace("target", "second-update");
            return rows;
        }

        void retryStaleRow() throws Exception {
            openStaleRow();
            refresh();
        }
    }

    private static void whenTargetMoves_requestsOneRefreshWithoutCachingStaleDetails() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var selection = new Selection(site);
            int start = site.calls.size();

            // Act
            selection.openStaleRow();

            // Assert
            assert selection.refreshes.get() == 1;
            assert site.calls.size() == start + 1 && site.api.cached(selection.old) == null;
        }
    }

    private static void whenQueueCatchesUp_reselectsSamePullAtNewTarget() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var selection = new Selection(site);
            selection.openStaleRow();
            site.dashboard = site.current;

            // Act
            selection.refresh();

            // Assert
            var selected = selection.loads.getLast();
            assert selection.old.key.equals(selected.key) && selected.base.equals("updated-target");
        }
    }

    private static void whenReopeningLatestRevision_cachesUpdatedComparison() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var selection = new Selection(site);
            selection.followTarget();
            var selected = selection.loads.getLast();
            var client = site.api;

            // Act
            var result = client.overview(selected, 1);

            // Assert
            assert result.data().pull().sameComparison(selected) && client.cached(selected) == result;
        }
    }

    private static void whenTargetMovesAgain_retriesAtMostOnce() throws Exception {
        for (boolean retry : new boolean[]{false, true}) {
            try (var site = new Loopback()) {
                // Arrange
                var selection = new Selection(site);
                selection.moveTargetAgain();
                if (retry) selection.retryStaleRow();

                // Act
                selection.openStaleRow();

                // Assert
                assert selection.refreshes.get() == 2 : "Repeated mismatch started a refresh loop";
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = selection.panel;
                    assert panel.full == null && !panel.header.approve.isEnabled();
                    if (retry) assert panel.status.getText().contains("changed");
                });
            }
        }
    }

    private static void whenConnectionFails_reportsErrorWithoutRefreshing() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var selection = new Selection(site);
            var rows = selection.moveTargetAgain();
            selection.retryStaleRow();
            selection.openStaleRow();
            var panel = selection.panel;
            var refreshes = selection.refreshes;
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(rows));

            // Act
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(new IOException("Connection lost"), refreshes::incrementAndGet));

            // Assert
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                assert panel.status.getText().equals("Connection lost") && refreshes.get() == 2;
            });
        }
    }

    private static Selection mergedAfterRecovery(Loopback site) throws Exception {
        var selection = new Selection(site);
        var rows = selection.moveTargetAgain();
        selection.retryStaleRow();
        selection.openStaleRow();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            selection.panel.display(rows);
            selection.panel.loadFailed(new IOException("Connection lost"), selection.refreshes::incrementAndGet);
        });
        site.current = site.dashboard = REQUEST.replace("OPEN", "MERGED");
        return selection;
    }

    private static void whenSelectedPullMerges_requestsRefresh() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var selection = mergedAfterRecovery(site);

            // Act
            selection.openStaleRow();

            // Assert
            assert selection.refreshes.get() == 3;
        }
    }

    private static void whenMergedPullLeavesQueue_clearsSelectionUsingOnlyReads() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            int start = site.calls.size();
            var selection = mergedAfterRecovery(site);
            selection.openStaleRow();

            // Act
            selection.refresh();

            // Assert
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                assert selection.loads.getLast() == null && selection.panel.queue.pulls().isEmpty();
            });
            assert site.calls.subList(start, site.calls.size()).stream().allMatch(call -> call.startsWith("GET "));
        }
    }
}
