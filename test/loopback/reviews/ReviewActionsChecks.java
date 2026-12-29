package reviews;

import java.io.IOException;
import java.util.*;
import reviews.model.Json;
import static reviews.ReviewSamples.*;

final class ReviewActionsChecks {
    static void run() throws Exception {
        whenReviewIsStale_rejectsVote();
        whenReviewIsStale_sendsNoVote();
        whenAccountChanges_rejectsComment();
        whenAccountChanges_sendsNoComment();
        whenRequestingChanges_updatesReviewerBySlug();
        whenPostingTaskOnRemovedLine_anchorsOriginalFile();
        whenReplyingWithEmoji_preservesTextAndParent();
        whenResolvingThread_usesItsVersionAndId();
        whenReactionContainsPlus_encodesPathSegment();
    }

    private static void whenReviewIsStale_rejectsVote() throws Exception {
        for (String changed : List.of(REQUEST.replace("head", "new"), REQUEST.replace("target", "next"),
                REQUEST.replace("OPEN", "MERGED"), REQUEST.replace("alice", "other"), REQUEST.replace("UNAPPROVED", "APPROVED"))) {
            try (var site = new Loopback()) {
                // Arrange
                var api = site.api;
                var p = site.assigned();
                site.current = changed;

                // Act
                var failure = Checks.rejection(IOException.class, () -> api.vote(p, "APPROVED"));

                // Assert
                assert failure.getMessage().contains("changed") : changed;
            }
        }
    }

    private static void whenReviewIsStale_sendsNoVote() throws Exception {
        for (String changed : List.of(REQUEST.replace("head", "new"), REQUEST.replace("target", "next"),
                REQUEST.replace("OPEN", "MERGED"), REQUEST.replace("alice", "other"), REQUEST.replace("UNAPPROVED", "APPROVED"))) {
            try (var site = new Loopback()) {
                // Arrange
                var api = site.api;
                var p = site.assigned();
                site.current = changed;

                // Act
                try { api.vote(p, "APPROVED"); } catch (IOException rejected) { }

                // Assert
                assert site.writes.isEmpty() : changed;
            }
        }
    }

    private static void whenAccountChanges_rejectsComment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            site.who = "someone";

            // Act
            var failure = Checks.rejection(IOException.class, () -> api.comment(p, "message", false, null, null, 0, ""));

            // Assert
            assert failure.getMessage().contains("Account changed");
        }
    }

    private static void whenAccountChanges_sendsNoComment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            site.who = "someone";

            // Act
            try { api.comment(p, "message", false, null, null, 0, ""); } catch (IOException rejected) { }

            // Assert
            assert site.writes.isEmpty();
        }
    }

    private static void whenRequestingChanges_updatesReviewerBySlug() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();

            // Act
            api.vote(p, "NEEDS_WORK");

            // Assert
            assert site.calls.getLast().endsWith("/participants/alice-slug");
            assert Json.str(Json.object(site.writes.getFirst(), "user"), "name").equals("alice");
            assert site.writes.getFirst().get("status").getAsString().equals("NEEDS_WORK");
            assert !site.writes.getFirst().get("approved").getAsBoolean();
        }
    }

    private static void whenPostingTaskOnRemovedLine_anchorsOriginalFile() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var move = d.files().getFirst();

            // Act
            api.comment(p, "Fix", true, null, move, 7, "REMOVED");

            // Assert
            var anchor = site.writes.getLast().getAsJsonObject("anchor");
            assert anchor.get("fileType").getAsString().equals("FROM") && anchor.get("line").getAsInt() == 7;
            assert anchor.get("srcPath").getAsString().equals("old.md") && site.writes.getLast().has("severity");
        }
    }

    private static void whenReplyingWithEmoji_preservesTextAndParent() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);

            // Act
            api.comment(p, "reply 👍🏽 🚀", false, d.threads().getFirst(), null, 0, "");

            // Assert
            assert Json.str(site.writes.getLast(), "text").equals("reply 👍🏽 🚀");
            assert site.writes.getLast().getAsJsonObject("parent").get("id").getAsInt() == 17;
        }
    }

    private static void whenResolvingThread_usesItsVersionAndId() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);

            // Act
            api.resolve(p, d.threads().getFirst());

            // Assert
            assert site.writes.getLast().get("version").getAsInt() == 3 && site.calls.getLast().endsWith("/comments/17");
        }
    }

    private static void whenReactionContainsPlus_encodesPathSegment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);

            // Act
            api.react(p, d.threads().getFirst(), "+1", false);

            // Assert
            assert site.calls.getLast().endsWith("/comments/17/reactions/%2B1");
        }
    }
}
