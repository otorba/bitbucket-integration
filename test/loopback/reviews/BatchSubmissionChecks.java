package reviews;

import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class BatchSubmissionChecks {
    static void run() throws Exception {
        submitInOrder();
        wrongAccount();
        uncertainDelivery();
    }

    private static void submitInOrder() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var storage = new com.intellij.ide.util.AppPropertyService();
            var p = site.assigned();
            var reopened = new Drafts(storage, "server/alice/", p);
            var d = api.details(p);
            int beforeDraft = site.calls.size();
            reopened.add(Bitbucket.commentBody("Draft one", true, null, d.files().getFirst(), 7, "REMOVED"));
            reopened.edit(0, "Updated", false);
            var edited = reopened.entries().getFirst();
            reopened.add(Bitbucket.commentBody("Reply", false, d.threads().getFirst(), null, 0, ""));
            reopened.add(Bitbucket.commentBody("General", true, null, null, 0, ""));
            String preview = reopened.preview();
            assert preview.contains("Updated") && preview.contains("Reply to #17") && preview.contains("General");
            assert site.calls.size() == beforeDraft : "Draft operations contacted Bitbucket";
            assert site.writes.isEmpty();
            reopened.submit(api);
            assert site.writes.size() == 3 && site.writes.get(0).equals(edited.body());
            assert site.writes.get(1).getAsJsonObject("parent").get("id").getAsInt() == 17;
            assert site.writes.get(2).get("severity").getAsString().equals("BLOCKER");
            assert reopened.entries().isEmpty() && new Drafts(storage, "server/alice/", p).entries().isEmpty();
        }
    }

    private static void wrongAccount() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var storage = new com.intellij.ide.util.AppPropertyService();
            var p = site.assigned();
            var reopened = new Drafts(storage, "server/alice/", p);
            for (String message : List.of("sent", "unknown", "not attempted"))
                reopened.add(Bitbucket.commentBody(message, false, null, null, 0, ""));
            site.who = "someone";
            try { reopened.submit(api); throw new AssertionError("Wrong account"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            site.who = "alice";
            assert site.writes.isEmpty() && reopened.entries().size() == 3;
        }
    }

    private static void uncertainDelivery() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var storage = new com.intellij.ide.util.AppPropertyService();
            var p = site.assigned();
            var reopened = new Drafts(storage, "server/alice/", p);
            for (String message : List.of("sent", "unknown", "not attempted"))
                reopened.add(Bitbucket.commentBody(message, false, null, null, 0, ""));
            var staleWindow = new Drafts(storage, "server/alice/", p);
            site.failAt = 2;
            try { reopened.submit(api); throw new AssertionError("Expected HTTP failure"); }
            catch (IOException expected) { assert expected.getMessage().contains("503"); }
            assert site.writes.size() == 2;
            var remaining = new Drafts(storage, "server/alice/", p);
            assert remaining.entries().size() == 2 && remaining.entries().getFirst().text().equals("unknown")
                : "Expected only failed and unsent drafts, got " + remaining.entries().size();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                panel.showDrafts(remaining);
                assert !panel.drafts.submit.isEnabled() : "Ambiguous delivery still offers batch submission";
                assert panel.drafts.preview.getText().contains("Check delivery");
            });
            try { staleWindow.submit(api); throw new AssertionError("Submitted stale window"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("changed"); }
            try { remaining.submit(api); throw new AssertionError("Retried uncertain comment"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("delivery"); }
            assert site.writes.size() == 2;
            remaining.remove(0);
            var revised = samplePull(REQUEST.replace("head", "new"));
            site.current = REQUEST.replace("head", "new");
            try { new Drafts(storage, "server/alice/", revised).submit(api); throw new AssertionError("Stale revision"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
            assert site.writes.size() == 2;
            site.current = REQUEST;
            remaining.submit(api);
            assert site.writes.size() == 3 && site.writes.getLast().get("text").getAsString().equals("not attempted");
        }
    }
}
