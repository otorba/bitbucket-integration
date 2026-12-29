package reviews;

import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.model.Pull;
import reviews.queue.QueueRow;
import static reviews.ReviewSamples.*;

final class AssignedActivityChecks {
    static void run() throws Exception {
        whenDashboardIsQuiet_reusesCachedReviewWithOnlyDashboardReads();
        whenQueueOrderChanges_reportsNoActivity();
        whenCommentCountChanges_reusesOtherRowsAndMetadata();
        whenNewCommentsArrive_reloadsDiscussionImmediately();
        whenCommentCountIsUnchanged_doesNotRepeatUpdate();
        whenNewCommitArrives_invalidatesOnlyChangedReview();
        whenAnotherReviewGetsComments_keepsSelectionAndFlagsRow();
        whenNewCommitFollowsUnreadComment_showsBothIndicators();
        whenDiscussionOpens_clearsNewCommentIndicator();
        whenPullLeavesDashboard_removesOnlyThatReview();
    }

    private static final class Activity {
        final List<Pull> queue, changed;
        final Pull first, other;
        final Bitbucket.Overview cached;

        Activity(Loopback site) throws Exception {
            var client = site.api;
            String second = REQUEST.replace("42,", "43,");
            site.dashboard = REQUEST + "," + second;
            queue = client.inbox().pulls();
            first = queue.getFirst();
            other = queue.getLast();
            cached = client.overview(first, 1);
            site.current = REQUEST.replace("commentCount\":2", "commentCount\":3");
            site.dashboard = site.current + "," + second;
            changed = client.inbox(queue).pulls();
        }

        List<Pull> push(Loopback site) throws Exception {
            String second = REQUEST.replace("42,", "43,");
            site.dashboard = site.current.replace("head", "new-tip") + "," + second;
            return site.api.inbox(changed).pulls();
        }
    }

    private static void whenDashboardIsQuiet_reusesCachedReviewWithOnlyDashboardReads() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            String second = REQUEST.replace("42,", "43,");
            site.dashboard = REQUEST + "," + second;
            var queue = client.inbox().pulls();
            var first = queue.getFirst();
            var cached = client.overview(first, 1);
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long allocated = bean.getCurrentThreadAllocatedBytes();
            int start = site.calls.size();

            // Act
            var update = client.inbox(queue);

            // Assert
            System.out.printf(Locale.ROOT, "Quiet two-page check: %d reads, %.1f KiB allocated on client thread%n",
                site.calls.size() - start, (bean.getCurrentThreadAllocatedBytes() - allocated) / 1024.0);
            assert site.calls.size() == start + 2 : "Quiet check fetched extra data: " + site.calls.subList(start, site.calls.size());
            assert update == null && client.fresh(cached, first) : "Quiet check reset the review";
        }
    }

    private static void whenQueueOrderChanges_reportsNoActivity() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            String second = REQUEST.replace("42,", "43,");
            site.dashboard = REQUEST + "," + second;
            var queue = client.inbox().pulls();
            site.dashboard = second + "," + REQUEST;

            // Act
            var update = client.inbox(queue);

            // Assert
            assert update == null : "Row ordering is not new activity";
        }
    }

    private static void whenCommentCountChanges_reusesOtherRowsAndMetadata() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            String second = REQUEST.replace("42,", "43,");
            site.dashboard = REQUEST + "," + second;
            var queue = client.inbox().pulls();
            var first = queue.getFirst();
            var other = queue.getLast();
            client.overview(first, 1);
            site.current = REQUEST.replace("commentCount\":2", "commentCount\":3");
            site.dashboard = site.current + "," + second;
            int start = site.calls.size();

            // Act
            var changed = client.inbox(queue).pulls();

            // Assert
            assert changed.getLast() == other : "Replaced an unrelated review";
            assert changed.getFirst().priority.equals(first.priority) && changed.getFirst().build.equals(first.build);
            assert site.calls.size() - start <= 3 : "Comment check reloaded builds or Jira";
        }
    }

    private static void whenNewCommentsArrive_reloadsDiscussionImmediately() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);
            var cached = activity.cached;
            int start = site.calls.size();

            // Act
            var updated = site.api.overview(activity.changed.getFirst(), 2);

            // Assert
            assert updated != cached && updated.data().files() == cached.data().files();
            assert site.calls.size() - start == 3 : "New comments must bypass the TTL and reuse commits and files";
        }
    }

    private static void whenCommentCountIsUnchanged_doesNotRepeatUpdate() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);

            // Act
            var update = site.api.inbox(activity.changed);

            // Assert
            assert update == null;
        }
    }

    private static void whenNewCommitArrives_invalidatesOnlyChangedReview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);
            var client = site.api;
            var other = activity.other;

            // Act
            var pushed = activity.push(site);

            // Assert
            assert pushed.getFirst().head.equals("new-tip") && client.cached(pushed.getFirst()) == null;
            assert pushed.getLast() == other;
        }
    }

    private static void whenAnotherReviewGetsComments_keepsSelectionAndFlagsRow() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);
            var queue = activity.queue;
            var changed = activity.changed;
            var other = activity.other;
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.list.setSelectedValue(other, false);
                loads.clear();

                // Act
                panel.display(changed);

                // Assert
                assert loads.isEmpty() : "New comment on another PR restarted the selected review";
                assert QueueRow.flags(changed.getFirst()).contains("New comments") : "No new comment indicator";
            });
        }
    }

    private static void whenNewCommitFollowsUnreadComment_showsBothIndicators() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);
            var queue = activity.queue;
            var changed = activity.changed;
            var other = activity.other;
            var pushed = activity.push(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.list.setSelectedValue(other, false);
                loads.clear();
                panel.display(changed);

                // Act
                panel.display(pushed);

                // Assert
                var flags = QueueRow.flags(pushed.getFirst());
                assert flags.contains("New comments") && flags.contains("New commits") : flags;
            });
        }
    }

    private static void whenDiscussionOpens_clearsNewCommentIndicator() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);
            var queue = activity.queue;
            var changed = activity.changed;
            var other = activity.other;
            var updated = site.api.overview(changed.getFirst(), 2);
            var pushed = activity.push(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.list.setSelectedValue(other, false);
                loads.clear();
                panel.display(changed);
                panel.display(pushed);
                panel.queue.list.setSelectedValue(changed.getLast(), false);
                panel.display(changed);
                panel.queue.list.setSelectedValue(changed.getFirst(), false);
                panel.details(updated.data(), updated.data(), updated.html(), updated.discussion(), null);

                // Act
                panel.tabs.setSelectedIndex(2);

                // Assert
                assert !QueueRow.flags(changed.getFirst()).contains("New comments");
            });
        }
    }

    private static void whenPullLeavesDashboard_removesOnlyThatReview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var activity = new Activity(site);
            var pushed = activity.push(site);
            site.dashboard = REQUEST.replace("42,", "43,");

            // Act
            var remaining = site.api.inbox(pushed).pulls();

            // Assert
            assert remaining.equals(List.of(activity.other));
        }
    }
}
