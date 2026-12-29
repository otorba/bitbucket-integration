package reviews;

import java.io.IOException;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import static reviews.ReviewSamples.*;

final class AuthorActionsChecks {
    static void run() throws Exception {
        whenAuthorVotes_requiresAssignment();
        whenAuthorResolvesThread_requiresAssignment();
        whenAuthorPostsGeneralComment_requiresReplyTarget();
        whenAddingReaction_targetsReply();
        whenRemovingReaction_deletesOnlySelectedReplyReaction();
        whenReactingToReply_invalidatesDiscussion();
        whenAuthoredReviewChanges_rejectsStaleActions();
        whenAuthoredReviewChanges_sendsNoWrites();
        whenAccountChanges_rejectsWrites();
        whenAccountChanges_sendsNoWrites();
        whenAuthorReplies_postsToParentComment();
        whenAuthorReplies_invalidatesDiscussion();
    }

    private static void whenAuthorVotes_requiresAssignment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();

            // Act
            var failure = Checks.rejection(IOException.class, () -> client.vote(p, "APPROVED"));

            // Assert
            assert failure.getMessage().contains("Voting requires a reviewer assignment");
        }
    }

    private static void whenAuthorResolvesThread_requiresAssignment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();

            // Act
            var failure = Checks.rejection(IOException.class, () -> client.resolve(p, parent));

            // Assert
            assert failure.getMessage().contains("Resolving a thread requires a reviewer assignment");
        }
    }

    private static void whenAuthorPostsGeneralComment_requiresReplyTarget() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();

            // Act
            var failure = Checks.rejection(IOException.class, () -> client.comment(p, "general", false, null, null, 0, ""));

            // Assert
            assert failure.getMessage().contains("Choose a discussion to reply to");
        }
    }

    private static void whenAddingReaction_targetsReply() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
            String reaction = "/rest/comment-likes/latest/projects/DEMO/repos/repo/pull-requests/42/comments/18/reactions/thumbsup";

            // Act
            client.react(p, reply, "thumbsup", false);

            // Assert
            assert site.calls.getLast().equals("PUT " + reaction) : "Missing reaction on reply: " + site.calls.getLast();
        }
    }

    private static void whenRemovingReaction_deletesOnlySelectedReplyReaction() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
            client.react(p, reply, "thumbsup", false);
            String reaction = "/rest/comment-likes/latest/projects/DEMO/repos/repo/pull-requests/42/comments/18/reactions/thumbsup";

            // Act
            client.react(p, reply, "thumbsup", true);

            // Assert
            assert site.calls.getLast().equals("DELETE " + reaction) && site.writes.size() == 2;
        }
    }

    private static void whenReactingToReply_invalidatesDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();

            // Act
            client.react(p, reply, "thumbsup", false);

            // Assert
            assert client.cached(p) == null;
        }
    }

    private static List<String> staleReviews() {
        return List.of(REQUEST, MINE.replace("head", "new"), MINE.replace("target", "new"),
            MINE.replace("OPEN", "MERGED"), MINE.replace("ALICE", "other"));
    }

    private record Attempt(String name, Checks.Action action) {}

    private static List<Attempt> staleActions(Loopback site) throws Exception {
        var p = site.myPull();
        var data = site.api.overview(p, 2).data();
        var parent = data.threads().getFirst();
        var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
        return List.of(
            new Attempt("load commits", () -> site.api.authorTab(data, 3)),
            new Attempt("reply", () -> site.api.comment(p, "reply", false, parent, null, 0, "")),
            new Attempt("remove reaction", () -> site.api.react(p, reply, "thumbsup", true)));
    }

    private static List<Attempt> accountActions(Loopback site) throws Exception {
        var p = site.myPull();
        var parent = site.api.overview(p, 2).data().threads().getFirst();
        return List.of(
            new Attempt("add reaction", () -> site.api.react(p, parent, "heart", false)),
            new Attempt("reply", () -> site.api.comment(p, "reply", false, parent, null, 0, "")));
    }

    private static void whenAuthoredReviewChanges_rejectsStaleActions() throws Exception {
        for (var stale : staleReviews()) {
            try (var site = new Loopback()) {
                for (var attempt : staleActions(site)) {
                    // Arrange
                    site.current = stale;

                    // Act
                    var failure = Checks.rejection(Bitbucket.ReviewChanged.class, attempt.action);

                    // Assert
                    assert failure.getMessage().contains("changed") : attempt.name + " on " + stale;
                }
            }
        }
    }

    private static void whenAuthoredReviewChanges_sendsNoWrites() throws Exception {
        for (var stale : staleReviews()) {
            try (var site = new Loopback()) {
                for (var attempt : staleActions(site)) {
                    // Arrange
                    site.current = stale;

                    // Act
                    try { attempt.action.run(); } catch (Bitbucket.ReviewChanged rejected) { }

                    // Assert
                    assert site.writes.isEmpty() : attempt.name + " on " + stale;
                }
            }
        }
    }

    private static void whenAccountChanges_rejectsWrites() throws Exception {
        try (var site = new Loopback()) {
            for (var attempt : accountActions(site)) {
                // Arrange
                site.who = "bob";

                // Act
                var failure = Checks.rejection(IOException.class, attempt.action);

                // Assert
                assert failure.getMessage().contains("Account changed") : attempt.name;
            }
        }
    }

    private static void whenAccountChanges_sendsNoWrites() throws Exception {
        try (var site = new Loopback()) {
            for (var attempt : accountActions(site)) {
                // Arrange
                site.who = "bob";

                // Act
                try { attempt.action.run(); } catch (IOException rejected) { }

                // Assert
                assert site.writes.isEmpty() : attempt.name;
            }
        }
    }

    private static void whenAuthorReplies_postsToParentComment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();

            // Act
            client.comment(p, "reply", false, parent, null, 0, "");

            // Assert
            assert site.calls.getLast().endsWith("/pull-requests/42/comments") && site.writes.size() == 1;
            assert site.writes.getFirst().getAsJsonObject("parent").get("id").getAsInt() == 17;
        }
    }

    private static void whenAuthorReplies_invalidatesDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();

            // Act
            client.comment(p, "reply", false, parent, null, 0, "");

            // Assert
            assert client.cached(p) == null;
        }
    }
}
