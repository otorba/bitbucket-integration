package reviews;

import com.intellij.ide.util.AppPropertyService;
import java.io.IOException;
import java.util.List;
import static reviews.ReviewSamples.*;

final class BatchSubmissionChecks {
    private static final String SCOPE = "server/alice/";

    static void run() throws Exception {
        previewListsAllTargets();
        previewStaysLocal();
        postsInOrder();
        successfulSubmissionClearsStorage();
        wrongAccountIsRejected();
        wrongAccountKeepsEveryDraft();
        submissionReportsServerFailure();
        failureStopsBeforeThirdWrite();
        reopeningKeepsUnconfirmedDrafts();
        deliveryWarningDisablesSubmit();
        staleWindowCannotSubmit();
        uncertainDeliveryBlocksRetry();
        changedRevisionBlocksRetry();
        blockedRetriesSendNothing();
        discardUncertainThenResume();
    }

    private static Drafts prepareReview(Bitbucket.Details d, AppPropertyService storage) {
        var pull = d.pull();
        var drafts = new Drafts(storage, SCOPE, pull);
        drafts.add(Bitbucket.commentBody("Draft one", true, null, d.files().getFirst(), 7, "REMOVED"));
        drafts.edit(0, "Updated", false);
        drafts.add(Bitbucket.commentBody("Reply", false, d.threads().getFirst(), null, 0, ""));
        drafts.add(Bitbucket.commentBody("General", true, null, null, 0, ""));
        return new Drafts(storage, SCOPE, pull);
    }

    private static void previewListsAllTargets() throws Exception {
        var drafts = prepareReview(Loopback.details(), new AppPropertyService());
        String preview = drafts.preview();
        assert preview.contains("Updated") && preview.contains("Reply to #17") && preview.contains("General");
    }

    private static void previewStaysLocal() throws Exception {
        try (var site = new Loopback()) {
            var details = site.api.details(site.assigned());
            int before = site.calls.size();
            var drafts = prepareReview(details, new AppPropertyService());
            drafts.preview();
            assert site.calls.size() == before && site.writes.isEmpty() : "Draft operations contacted Bitbucket";
        }
    }

    private static void postsInOrder() throws Exception {
        try (var site = new Loopback()) {
            var drafts = prepareReview(site.api.details(site.assigned()), new AppPropertyService());
            var edited = drafts.entries().getFirst();
            drafts.submit(site.api);
            assert site.writes.size() == 3 && site.writes.get(0).equals(edited.body());
            assert site.writes.get(1).getAsJsonObject("parent").get("id").getAsInt() == 17;
            assert site.writes.get(2).get("severity").getAsString().equals("BLOCKER");
        }
    }

    private static void successfulSubmissionClearsStorage() throws Exception {
        try (var site = new Loopback()) {
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var drafts = prepareReview(site.api.details(pull), storage);
            drafts.submit(site.api);
            assert drafts.entries().isEmpty() && new Drafts(storage, SCOPE, pull).entries().isEmpty();
        }
    }

    private static Drafts threeComments(AppPropertyService storage, Pull pull) {
        var drafts = new Drafts(storage, SCOPE, pull);
        for (String message : List.of("sent", "unknown", "not attempted"))
            drafts.add(Bitbucket.commentBody(message, false, null, null, 0, ""));
        return drafts;
    }

    private static void wrongAccountIsRejected() throws Exception {
        try (var site = new Loopback()) {
            var drafts = threeComments(new AppPropertyService(), site.assigned());
            site.who = "someone";
            try { drafts.submit(site.api); throw new AssertionError("Wrong account"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
        }
    }

    private static void wrongAccountKeepsEveryDraft() throws Exception {
        try (var site = new Loopback()) {
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var drafts = threeComments(storage, pull);
            site.who = "someone";
            try { drafts.submit(site.api); } catch (IOException rejected) { }
            assert site.writes.isEmpty() && new Drafts(storage, SCOPE, pull).entries().size() == 3;
        }
    }

    private static void submissionReportsServerFailure() throws Exception {
        try (var site = new Loopback()) {
            var drafts = threeComments(new AppPropertyService(), site.assigned());
            site.failAt = 2;
            try { drafts.submit(site.api); throw new AssertionError("Expected HTTP failure"); }
            catch (IOException expected) { assert expected.getMessage().contains("503"); }
        }
    }

    // Only the first comment has a confirmed response. Observe recovery through a new window.
    private static Drafts interruptSecondWrite(Loopback site, AppPropertyService storage, Pull pull) throws Exception {
        var drafts = new Drafts(storage, SCOPE, pull);
        site.failAt = 2;
        try { drafts.submit(site.api); } catch (IOException rejected) { }
        return new Drafts(storage, SCOPE, pull);
    }

    private static Drafts reopenInterruptedBatch(Loopback site) throws Exception {
        var storage = new AppPropertyService();
        var pull = site.assigned();
        threeComments(storage, pull);
        return interruptSecondWrite(site, storage, pull);
    }

    private static void failureStopsBeforeThirdWrite() throws Exception {
        try (var site = new Loopback()) {
            reopenInterruptedBatch(site);
            assert site.writes.size() == 2;
        }
    }

    private static void reopeningKeepsUnconfirmedDrafts() throws Exception {
        try (var site = new Loopback()) {
            var remaining = reopenInterruptedBatch(site);
            assert remaining.entries().size() == 2 && remaining.entries().getFirst().text().equals("unknown")
                : "Expected only failed and unsent drafts, got " + remaining.entries().size();
        }
    }

    private static void deliveryWarningDisablesSubmit() throws Exception {
        try (var site = new Loopback()) {
            var remaining = reopenInterruptedBatch(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                panel.showDrafts(remaining);
                assert !panel.drafts.submit.isEnabled() : "Ambiguous delivery still offers batch submission";
                assert panel.drafts.preview.getText().contains("Check delivery");
            });
        }
    }

    private static void staleWindowCannotSubmit() throws Exception {
        try (var site = new Loopback()) {
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var staleWindow = threeComments(storage, pull);
            interruptSecondWrite(site, storage, pull);
            try { staleWindow.submit(site.api); throw new AssertionError("Submitted stale window"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("changed"); }
        }
    }

    private static void uncertainDeliveryBlocksRetry() throws Exception {
        try (var site = new Loopback()) {
            var remaining = reopenInterruptedBatch(site);
            try { remaining.submit(site.api); throw new AssertionError("Retried uncertain comment"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("delivery"); }
        }
    }

    private static void changedRevisionBlocksRetry() throws Exception {
        try (var site = new Loopback()) {
            var storage = new AppPropertyService();
            var pull = site.assigned();
            threeComments(storage, pull);
            interruptSecondWrite(site, storage, pull).remove(0);
            site.current = REQUEST.replace("head", "new");
            var revised = samplePull(site.current);
            try { new Drafts(storage, SCOPE, revised).submit(site.api); throw new AssertionError("Stale revision"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
        }
    }

    private static void blockedRetriesSendNothing() throws Exception {
        try (var site = new Loopback()) {
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var stale = threeComments(storage, pull);
            var remaining = interruptSecondWrite(site, storage, pull);
            int before = site.writes.size();
            try { stale.submit(site.api); } catch (IllegalStateException rejected) { }
            try { remaining.submit(site.api); } catch (IllegalStateException rejected) { }
            remaining.remove(0);
            site.current = REQUEST.replace("head", "new");
            var revised = new Drafts(storage, SCOPE, samplePull(site.current));
            try { revised.submit(site.api); } catch (IllegalStateException rejected) { }
            assert site.writes.size() == before;
        }
    }

    private static void discardUncertainThenResume() throws Exception {
        try (var site = new Loopback()) {
            var remaining = reopenInterruptedBatch(site);
            remaining.remove(0);
            remaining.submit(site.api);
            assert site.writes.size() == 3 && site.writes.getLast().get("text").getAsString().equals("not attempted");
        }
    }
}
