package reviews;

import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class AuthorActionsChecks {
    static void run() throws Exception {
        reviewerOnlyActions();
        replyReactions();
        staleAuthor();
        reply();
    }

    private static void reviewerOnlyActions() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            try { client.vote(p, "APPROVED"); throw new AssertionError("Self vote"); }
            catch (IOException expected) {}
            try { client.resolve(p, parent); throw new AssertionError("Author resolved a thread"); }
            catch (IOException expected) {}
            try { client.comment(p, "general", false, null, null, 0, ""); throw new AssertionError("Non-reply"); }
            catch (IOException expected) {}
        }
    }

    private static void replyReactions() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
            client.react(p, reply, "thumbsup", false);
            String reaction = "/rest/comment-likes/latest/projects/DEMO/repos/repo/pull-requests/42/comments/18/reactions/thumbsup";
            assert site.calls.getLast().equals("PUT " + reaction) : "Missing reaction on reply: " + site.calls.getLast();
            assert client.cached(p) == null;
            client.react(p, reply, "thumbsup", true);
            assert site.calls.getLast().equals("DELETE " + reaction) && site.writes.size() == 2;
        }
    }

    private static void staleAuthor() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
            for (var stale : List.of(REQUEST, MINE.replace("head", "new"), MINE.replace("target", "new"),
                    MINE.replace("OPEN", "MERGED"), MINE.replace("ALICE", "other"))) {
                site.current = stale;
                try { client.authorTab(review.data(), 3); throw new AssertionError("Loaded stale commits"); }
                catch (Bitbucket.ReviewChanged expected) {}
                try { client.comment(p, "reply", false, parent, null, 0, ""); throw new AssertionError("Stale reply"); }
                catch (Bitbucket.ReviewChanged expected) {}
                try { client.react(p, reply, "thumbsup", true); throw new AssertionError("Stale reaction"); }
                catch (Bitbucket.ReviewChanged expected) {}
            }
            site.current = MINE;
            site.who = "bob";
            try { client.react(p, parent, "heart", false); throw new AssertionError("Wrong account reaction"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            try { client.comment(p, "reply", false, parent, null, 0, ""); throw new AssertionError("Wrong account"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            site.who = "alice";
            assert site.writes.isEmpty();
        }
    }

    private static void reply() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            client.comment(p, "reply", false, parent, null, 0, "");
            assert site.calls.getLast().endsWith("/pull-requests/42/comments") && site.writes.size() == 1;
            assert site.writes.getFirst().getAsJsonObject("parent").get("id").getAsInt() == 17;
            assert client.cached(p) == null;
        }
    }
}
