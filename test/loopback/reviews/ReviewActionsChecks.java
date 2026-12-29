package reviews;

import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class ReviewActionsChecks {
    static void run() throws Exception {
        staleVote();
        wrongAccount();
        needsWork();
        removedLineTask();
        reply();
        resolveThread();
        encodedReaction();
    }

    private static void staleVote() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            for (String changed : List.of(REQUEST.replace("head", "new"), REQUEST.replace("target", "next"),
                    REQUEST.replace("OPEN", "MERGED"), REQUEST.replace("alice", "other"), REQUEST.replace("UNAPPROVED", "APPROVED"))) {
                site.current = changed;
                try { api.vote(p, "APPROVED"); throw new AssertionError("Stale vote"); }
                catch (IOException expected) { assert expected.getMessage().contains("changed"); }
            }
            assert site.writes.isEmpty();
        }
    }

    private static void wrongAccount() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            site.who = "someone";
            try { api.comment(p, "message", false, null, null, 0, ""); throw new AssertionError(); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            site.who = "alice";
            assert site.writes.isEmpty();
        }
    }

    private static void needsWork() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            api.vote(p, "NEEDS_WORK");
            assert site.calls.getLast().endsWith("/participants/alice-slug");
            assert Pull.str(Pull.object(site.writes.getFirst(), "user"), "name").equals("alice");
            assert site.writes.getFirst().get("status").getAsString().equals("NEEDS_WORK");
            assert !site.writes.getFirst().get("approved").getAsBoolean();
        }
    }

    private static void removedLineTask() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var move = d.files().getFirst();
            api.comment(p, "Fix", true, null, move, 7, "REMOVED");
            var anchor = site.writes.getLast().getAsJsonObject("anchor");
            assert anchor.get("fileType").getAsString().equals("FROM") && anchor.get("line").getAsInt() == 7;
            assert anchor.get("srcPath").getAsString().equals("old.md") && site.writes.getLast().has("severity");
        }
    }

    private static void reply() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            api.comment(p, "reply 👍🏽 🚀", false, d.threads().getFirst(), null, 0, "");
            assert Pull.str(site.writes.getLast(), "text").equals("reply 👍🏽 🚀");
            assert site.writes.getLast().getAsJsonObject("parent").get("id").getAsInt() == 17;
        }
    }

    private static void resolveThread() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            api.resolve(p, d.threads().getFirst());
            assert site.writes.getLast().get("version").getAsInt() == 3 && site.calls.getLast().endsWith("/comments/17");
        }
    }

    private static void encodedReaction() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            api.react(p, d.threads().getFirst(), "+1", false);
            assert site.calls.getLast().endsWith("/comments/17/reactions/%2B1");
        }
    }
}
