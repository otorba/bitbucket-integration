package reviews;

import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.queue.QueueRow;
import static reviews.ReviewSamples.*;

final class AuthoredActivityChecks {
    private static final String MINE_44 = MINE.replace("42,", "44,");
    private static final String REPLY = """
        {"isLastPage":true,"values":[{"action":"COMMENTED","commentAction":"ADDED",
        "comment":{"createdDate":1000,"author":{"name":"bob"},"comments":[
        {"createdDate":%d,"author":{"name":"Alice"}}]}}]}
        """;

    static void run() throws Exception {
        whenStartingAuthorPoll_ignoresHistoricalCommentsAcrossRepositories();
        whenDashboardIsQuiet_reusesRowsAndOnlyReadsAuthorPages();
        whenOnlyHeadChanges_updatesRowWithoutBadge();
        whenAuthorRepliesAndAnotherReviewCloses_skipsBadge();
        whenAnotherUserRepliesToMyComment_reportsOnlyThatReview();
        whenReplyWasAlreadyReported_reusesRowsWithoutNotification();
        whenTaskCountChanges_showsUpdatedCounts();
        whenReviewIsMerged_removesAuthoredRow();
    }

    private static void twoRepositories(Loopback site) {
        site.authored = MINE_44 + "," + MINE_44.replace("\"repo\"", "\"second\"");
    }

    private static Bitbucket.AuthorCheck ownReply(Loopback site, Bitbucket.AuthorCheck quiet) throws Exception {
        site.authored = MINE_44.replace("commentCount\":2", "commentCount\":3");
        site.activities = REPLY.formatted(quiet.started() + 1);
        return site.api.authored(quiet);
    }

    private static Bitbucket.AuthorCheck anotherReply(Loopback site) throws Exception {
        twoRepositories(site);
        var own = ownReply(site, site.api.authored(null));
        site.authored = site.authored.replace("commentCount\":3", "commentCount\":4");
        site.activities = REPLY.formatted(own.started() + 1).replace("Alice", "bob");
        return site.api.authored(own);
    }

    private static void whenStartingAuthorPoll_ignoresHistoricalCommentsAcrossRepositories() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            twoRepositories(site);

            // Act
            var first = client.authored(null);

            // Assert
            assert first.incoming().isEmpty() : "Historical comments triggered a badge";
            assert first.rows().size() == 2 && first.rows().containsKey("DEMO/repo#44")
                : "Expected both authored PRs and no reviewer assignments: " + first.rows();
        }
    }

    private static void whenDashboardIsQuiet_reusesRowsAndOnlyReadsAuthorPages() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            twoRepositories(site);
            var first = client.authored(null);
            // Warm record equality and HTTP handling before measuring recurring allocations.
            var warm = client.authored(first);
            int start = site.calls.size();
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long allocated = bean.getCurrentThreadAllocatedBytes();
            var quiet = first;

            // Act
            for (int i = 0; i < 10; i++) quiet = client.authored(quiet);
            long bytes = bean.getCurrentThreadAllocatedBytes() - allocated;

            // Assert
            assert warm.rows() == first.rows();
            System.out.printf(Locale.ROOT, "Quiet author check: %d reads, %.1f KiB allocated on client thread per check%n",
                (site.calls.size() - start) / 10, bytes / 10240.0);
            assert quiet.rows() == first.rows() && quiet.incoming().isEmpty() && site.calls.size() == start + 20;
            assert site.calls.subList(start, site.calls.size()).stream().allMatch(c -> c.startsWith("GET ") && c.contains("role=AUTHOR"));
        }
    }

    private static void whenOnlyHeadChanges_updatesRowWithoutBadge() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            twoRepositories(site);
            var quiet = client.authored(null);
            site.authored = site.authored.replace("head", "new-tip");

            // Act
            var pushed = client.authored(quiet);

            // Assert
            assert pushed.incoming().isEmpty() && pushed.rows().get("DEMO/repo#44").head.equals("new-tip");
        }
    }

    private static void whenAuthorRepliesAndAnotherReviewCloses_skipsBadge() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            twoRepositories(site);
            var quiet = client.authored(null);

            // Act
            var own = ownReply(site, quiet);

            // Assert
            assert own.incoming().isEmpty() && own.rows().size() == 1 : "Own reply or closed PR triggered badge";
        }
    }

    private static void whenAnotherUserRepliesToMyComment_reportsOnlyThatReview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            twoRepositories(site);
            var quiet = client.authored(null);
            String path = "/projects/DEMO/repos/repo/pull-requests/44";
            var own = ownReply(site, quiet);
            site.authored = site.authored.replace("commentCount\":3", "commentCount\":4");
            site.activities = REPLY.formatted(own.started() + 1).replace("Alice", "bob");
            int start = site.calls.size();

            // Act
            var changed = client.authored(own);

            // Assert
            assert changed.incoming().equals(Map.of("DEMO/repo#44", "DEMO/repo#44  Review plan")) : "Missed a reply on my PR";
            assert site.calls.size() == start + 3 && site.calls.getLast().contains(path + "/activities?");
        }
    }

    private static void whenReplyWasAlreadyReported_reusesRowsWithoutNotification() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var changed = anotherReply(site);

            // Act
            var repeat = client.authored(changed);

            // Assert
            assert repeat.incoming().isEmpty() : "Repeated the same comment";
            assert repeat.rows() == changed.rows() : "Quiet poll replaced the dashboard";
            var row = repeat.rows().get("DEMO/repo#44");
            assert row.authored && row.description.isEmpty() && row.participants.isEmpty() && !row.pending();
            assert QueueRow.flags(row).contains("4 comments   ·   1 open task") : QueueRow.flags(row);
        }
    }

    private static void whenTaskCountChanges_showsUpdatedCounts() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var repeat = anotherReply(site);
            var row = repeat.rows().get("DEMO/repo#44");
            site.authored = MINE_44.replace("commentCount\":2", "commentCount\":0").replace("openTaskCount\":1", "openTaskCount\":2");

            // Act
            var tasks = client.authored(repeat).rows().get(row.key);

            // Assert
            assert QueueRow.flags(tasks).equals("0 comments   ·   2 open tasks") : QueueRow.flags(tasks);
            assert QueueRow.flags(row).contains("4 comments   ·   1 open task") : QueueRow.flags(row);
        }
    }

    private static void whenReviewIsMerged_removesAuthoredRow() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var changed = anotherReply(site);
            site.authored = MINE_44.replace("OPEN", "MERGED");

            // Act
            var update = site.api.authored(changed);

            // Assert
            assert update.rows().isEmpty();
        }
    }
}
