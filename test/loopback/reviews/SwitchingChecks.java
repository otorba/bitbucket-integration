package reviews;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;

final class SwitchingChecks {
    static void run() throws Exception {
        whenOpeningSameReviewConcurrently_sharesOnePreparedOverview();
        whenReturningToFirstReview_reusesPreparedOverview();
        whenRevisionReviewerOrStatusDiffers_skipsCachedReview();
        whenQueueRefreshes_keepsSnapshotButRequestsRevalidation();
        whenRevalidationFindsSameRevision_reusesFilesAndCommits();
        whenCommentDeliveryFails_reportsServerStatus();
        whenCommentDeliveryIsUncertain_invalidatesOnlyAffectedDiscussion();
        whenCommentSucceedsAfterReload_invalidatesReopenedDiscussion();
        whenSwitchingBetweenWarmReviews_restoresViewWithoutRequests();
        whenRefreshingQueueAfterSwitch_keepsFileSelectionAndExpansion();
        whenBuildChanges_updatesStatusWithoutRebuildingTree();
    }

    private static List<Pull> queue(Loopback site) throws Exception {
        site.dashboard = REQUEST + "," + REQUEST.replace("42,", "43,");
        return site.api.inbox().pulls();
    }

    private static List<Pull> warmBoth(Loopback site) throws Exception {
        var pulls = queue(site);
        site.api.overview(pulls.getFirst(), 0);
        site.api.overview(pulls.getLast(), 1);
        return pulls;
    }

    private static ReviewPanel changes(Bitbucket client, List<Pull> pulls) {
        var owner = new ReviewPanel[1];
        var panel = owner[0] = new ReviewPanel(p -> {
            if (p == null) return;
            var review = client.cached(p);
            owner[0].details(review.data(), owner[0].initial(client, review.data()), review.html(), review.discussion(), null);
        }, (action, thread) -> {}, () -> {});
        panel.display(pulls);
        panel.queue.list.setSelectedIndex(0);
        panel.tabs.setSelectedIndex(1);
        var file = panel.full.files().get(1);
        panel.files.select(file);
        panel.files.collapseRow(0);
        panel.discussion.resolved.setSelected(true);
        return panel;
    }

    private static void roundTrip(ReviewPanel panel) {
        panel.queue.list.setSelectedIndex(1);
        panel.tabs.setSelectedIndex(3);
        panel.discussion.resolved.setSelected(false);
        panel.queue.list.setSelectedIndex(0);
    }

    private static void whenOpeningSameReviewConcurrently_sharesOnePreparedOverview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = queue(site);
            int start = site.calls.size();
            Bitbucket.Overview first;
            Bitbucket.Overview concurrent;

            // Act
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var other = pool.submit(() -> client.overview(pulls.getFirst(), 2));
                first = client.overview(pulls.getFirst(), 0);
                concurrent = other.get();
            }

            // Assert
            assert site.calls.size() - start == 5 : "Concurrent opens duplicated reads";
            assert first == concurrent : "Concurrent opens loaded separate reviews";
        }
    }

    private static void whenReturningToFirstReview_reusesPreparedOverview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = queue(site);
            int start = site.calls.size();
            var first = client.overview(pulls.getFirst(), 0);
            client.overview(pulls.getLast(), 1);

            // Act
            var again = client.overview(pulls.getFirst(), 2);

            // Assert
            int reads = site.calls.size() - start;
            System.out.println("A → B → A detail requests: " + reads);
            assert reads == 10 : "Returning to the first review made " + (reads - 10) + " extra requests";
            assert again == first : "Repeated Markdown and discussion preparation";
            assert client.cached(pulls.getFirst()) == first && client.fresh(first, pulls.getFirst());
        }
    }

    private static void whenRevisionReviewerOrStatusDiffers_skipsCachedReview() throws Exception {
        for (var row : List.of(samplePull(REQUEST.replace("head", "new")),
                samplePull(REQUEST.replace("target", "other")), samplePull(REQUEST.replace("old", "newReview")),
                samplePull(REQUEST.replace("UNAPPROVED", "APPROVED")), samplePull(REQUEST.replace("fork", "otherFork")),
                new Pull(JsonParser.parseString(REQUEST).getAsJsonObject(), "bob"))) {
            try (var site = new Loopback()) {
                // Arrange
                var client = site.api;
                var pulls = queue(site);
                client.overview(pulls.getFirst(), 0);

                // Act
                var cached = client.cached(row);

                // Assert
                assert cached == null : row.revision;
            }
        }
    }

    private static void whenQueueRefreshes_keepsSnapshotButRequestsRevalidation() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = warmBoth(site);
            var first = client.cached(pulls.getFirst());

            // Act
            var refreshed = client.inbox().pulls().getFirst();

            // Assert
            assert client.cached(refreshed) == first && !client.fresh(first, refreshed);
        }
    }

    private static void whenRevalidationFindsSameRevision_reusesFilesAndCommits() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = warmBoth(site);
            var first = client.cached(pulls.getFirst());
            var refreshed = client.inbox().pulls().getFirst();
            int start = site.calls.size();

            // Act
            var update = client.overview(refreshed, 0);

            // Assert
            assert site.calls.size() - start == 3 : "Refresh should only check the PR, discussion and build";
            assert first.data().files() == update.data().files() && first.data().commits() == update.data().commits();
        }
    }

    private static void whenCommentDeliveryFails_reportsServerStatus() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            warmBoth(site);
            var refreshed = client.inbox().pulls().getFirst();
            client.overview(refreshed, 0);
            site.failAt = 1;

            // Act
            var failure = Checks.rejection(IOException.class,
                () -> client.comment(refreshed, "loopback", false, null, null, 0, ""));

            // Assert
            assert failure.getMessage().contains("503");
        }
    }

    private static void whenCommentDeliveryIsUncertain_invalidatesOnlyAffectedDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = warmBoth(site);
            var refreshed = client.inbox().pulls().getFirst();
            client.overview(refreshed, 0);
            site.failAt = 1;

            // Act
            try { client.comment(refreshed, "loopback", false, null, null, 0, ""); } catch (IOException rejected) { }

            // Assert
            assert client.cached(refreshed) == null : "Uncertain post left stale discussion";
            assert client.cached(pulls.getLast()) != null : "A write evicted an unrelated PR";
        }
    }

    private static void whenCommentSucceedsAfterReload_invalidatesReopenedDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            warmBoth(site);
            var refreshed = client.inbox().pulls().getFirst();
            client.overview(refreshed, 0);
            site.failAt = 1;
            try { client.comment(refreshed, "loopback", false, null, null, 0, ""); } catch (IOException rejected) { }
            client.overview(refreshed, 0);

            // Act
            client.comment(refreshed, "loopback", false, null, null, 0, "");

            // Assert
            assert client.cached(refreshed) == null : "Posted comment left stale discussion";
        }
    }

    private static void whenSwitchingBetweenWarmReviews_restoresViewWithoutRequests() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = warmBoth(site);
            int before = site.calls.size();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = changes(client, pulls);
                var file = panel.full.files().get(1);
                int firstLostTab = -1, firstLostFile = -1, firstLostFilter = -1;
                var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
                long elapsed = 0, slowest = 0, firstPair = 0;
                long bytes = bean.getCurrentThreadAllocatedBytes();

                // Act
                for (int i = 0; i < 10; i++) {
                    long start = System.nanoTime();
                    panel.queue.list.setSelectedIndex(1);
                    long outbound = System.nanoTime() - start;
                    panel.tabs.setSelectedIndex(3);
                    panel.discussion.resolved.setSelected(false);
                    start = System.nanoTime();
                    panel.queue.list.setSelectedIndex(0);
                    long inbound = System.nanoTime() - start;
                    elapsed += outbound + inbound;
                    slowest = Math.max(slowest, Math.max(outbound, inbound));
                    if (i == 0) firstPair = elapsed;
                    if (firstLostTab < 0 && panel.tabs.getSelectedIndex() != 1) firstLostTab = i;
                    if (firstLostFile < 0 && (!file.equals(panel.files.selectedFile()) || !panel.files.isCollapsed(0))) firstLostFile = i;
                    if (firstLostFilter < 0 && !panel.discussion.resolved.isSelected()) firstLostFilter = i;
                }
                long allocated = bean.getCurrentThreadAllocatedBytes() - bytes;

                // Assert
                assert firstLostTab == -1 : "Lost Changes tab on round trip " + firstLostTab;
                assert firstLostFile == -1 : "Lost file selection or expansion on round trip " + firstLostFile;
                assert firstLostFilter == -1 : "Lost resolved filter on round trip " + firstLostFilter;
                assert site.calls.size() == before;
                System.out.printf(Locale.ROOT, "20 warm selections on EDT: first pair %.2f ms, mean %.2f ms, slowest %.2f ms, " +
                    "%.3f MiB allocated per switch including tab changes%n",
                    firstPair / 1e6, elapsed / 20e6, slowest / 1e6, allocated / 20.0 / 1048576);
            });
        }
    }

    private static void whenRefreshingQueueAfterSwitch_keepsFileSelectionAndExpansion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = warmBoth(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = changes(client, pulls);
                var file = panel.full.files().get(1);
                roundTrip(panel);

                // Act
                panel.display(pulls);

                // Assert
                assert file.equals(panel.files.selectedFile()) && panel.files.isCollapsed(0);
            });
        }
    }

    private static void whenBuildChanges_updatesStatusWithoutRebuildingTree() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var pulls = warmBoth(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = changes(client, pulls);
                roundTrip(panel);
                panel.display(pulls);
                var model = panel.files.getModel();
                var current = panel.full;
                var updated = new Details(current.pull(), current.from(), current.to(), current.files(),
                    current.threads(), current.commits(), "Build failed", current.linearSinceReview());

                // Act
                panel.details(updated, updated, "", panel.discussion.model, null);

                // Assert
                assert panel.files.getModel() == model : "Revalidation rebuilt an unchanged file tree";
                assert panel.selected.build().equals("Build failed");
            });
        }
    }
}
