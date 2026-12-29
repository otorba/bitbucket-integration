package reviews;

import com.intellij.ide.util.AppPropertyService;
import java.io.IOException;
import java.util.List;
import reviews.bitbucket.Bitbucket;
import reviews.drafts.Drafts;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;

final class BatchSubmissionChecks {
    private static final String SCOPE = "server/alice/";

    static void run() throws Exception {
        whenPreviewing_listsAllTargets();
        whenPreparingPreview_keepsDraftsLocal();
        whenSubmitting_postsInDraftOrder();
        whenSubmissionSucceeds_clearsSavedDrafts();
        whenAccountChanges_rejectsSubmission();
        whenAccountChanges_keepsAllDraftsLocal();
        whenSecondPostFails_reportsServerError();
        whenSecondPostFails_skipsThirdPost();
        whenSecondPostFails_retainsOnlyUnconfirmedDrafts();
        whenDeliveryIsUncertain_disablesSubmit();
        whenAnotherWindowSubmitted_rejectsStaleDrafts();
        whenDeliveryIsUncertain_blocksRetry();
        whenRevisionChanges_blocksRetry();
        whenRetryIsBlocked_sendsNoMoreComments();
        whenUncertainDraftIsDiscarded_submitsOnlyUnsentComment();
    }

    private static Drafts prepareReview(Details d, AppPropertyService storage) {
        var pull = d.pull();
        var drafts = new Drafts(storage, SCOPE, pull);
        drafts.add(Bitbucket.commentBody("Draft one", true, null, d.files().getFirst(), 7, "REMOVED"));
        drafts.edit(0, "Updated", false);
        drafts.add(Bitbucket.commentBody("Reply", false, d.threads().getFirst(), null, 0, ""));
        drafts.add(Bitbucket.commentBody("General", true, null, null, 0, ""));
        return new Drafts(storage, SCOPE, pull);
    }

    private static void whenPreviewing_listsAllTargets() throws Exception {
        // Arrange
        var drafts = prepareReview(Loopback.details(), new AppPropertyService());

        // Act
        String preview = drafts.preview();

        // Assert
        assert preview.contains("Updated") && preview.contains("Reply to #17") && preview.contains("General");
    }

    private static void whenPreparingPreview_keepsDraftsLocal() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var details = site.api.details(site.assigned());
            int before = site.calls.size();

            // Act
            var drafts = prepareReview(details, new AppPropertyService());
            drafts.preview();

            // Assert
            assert site.calls.size() == before && site.writes.isEmpty() : "Draft operations contacted Bitbucket";
        }
    }

    private static void whenSubmitting_postsInDraftOrder() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var drafts = prepareReview(site.api.details(site.assigned()), new AppPropertyService());
            var edited = drafts.entries().getFirst();

            // Act
            drafts.submit(site.api);

            // Assert
            assert site.writes.size() == 3 && site.writes.get(0).equals(edited.body());
            assert site.writes.get(1).getAsJsonObject("parent").get("id").getAsInt() == 17;
            assert site.writes.get(2).get("severity").getAsString().equals("BLOCKER");
        }
    }

    private static void whenSubmissionSucceeds_clearsSavedDrafts() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var drafts = prepareReview(site.api.details(pull), storage);

            // Act
            drafts.submit(site.api);

            // Assert
            assert drafts.entries().isEmpty() && new Drafts(storage, SCOPE, pull).entries().isEmpty();
        }
    }

    private static Drafts threeComments(AppPropertyService storage, Pull pull) {
        var drafts = new Drafts(storage, SCOPE, pull);
        for (String message : List.of("sent", "unknown", "not attempted"))
            drafts.add(Bitbucket.commentBody(message, false, null, null, 0, ""));
        return drafts;
    }

    private static void whenAccountChanges_rejectsSubmission() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var drafts = threeComments(new AppPropertyService(), site.assigned());
            site.who = "someone";

            // Act
            var failure = Checks.rejection(IOException.class, () -> drafts.submit(site.api));

            // Assert
            assert failure.getMessage().contains("Account changed");
        }
    }

    private static void whenAccountChanges_keepsAllDraftsLocal() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var drafts = threeComments(storage, pull);
            site.who = "someone";

            // Act
            try { drafts.submit(site.api); } catch (IOException rejected) { }

            // Assert
            assert site.writes.isEmpty();
            assert new Drafts(storage, SCOPE, pull).entries().stream().map(entry -> entry.text()).toList()
                .equals(List.of("sent", "unknown", "not attempted"));
        }
    }

    private static void whenSecondPostFails_reportsServerError() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var drafts = threeComments(new AppPropertyService(), site.assigned());
            site.failAt = 2;

            // Act
            var failure = Checks.rejection(IOException.class, () -> drafts.submit(site.api));

            // Assert
            assert failure.getMessage().contains("503");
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

    private static void whenSecondPostFails_skipsThirdPost() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var drafts = threeComments(new AppPropertyService(), site.assigned());
            site.failAt = 2;

            // Act
            try { drafts.submit(site.api); } catch (IOException rejected) { }

            // Assert
            assert site.writes.size() == 2;
        }
    }

    private static void whenSecondPostFails_retainsOnlyUnconfirmedDrafts() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var storage = new AppPropertyService();
            var pull = site.assigned();
            threeComments(storage, pull);

            // Act
            var remaining = interruptSecondWrite(site, storage, pull);

            // Assert
            assert remaining.entries().stream().map(entry -> entry.text()).toList().equals(List.of("unknown", "not attempted"))
                : "Expected only failed and unsent drafts, got " + remaining.entries().size();
        }
    }

    private static void whenDeliveryIsUncertain_disablesSubmit() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var remaining = reopenInterruptedBatch(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});

                // Act
                panel.showDrafts(remaining);

                // Assert
                assert !panel.drafts.submit.isEnabled() : "Ambiguous delivery still offers batch submission";
                assert panel.drafts.preview.getText().contains("Check delivery");
            });
        }
    }

    private static void whenAnotherWindowSubmitted_rejectsStaleDrafts() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var storage = new AppPropertyService();
            var pull = site.assigned();
            var staleWindow = threeComments(storage, pull);
            interruptSecondWrite(site, storage, pull);

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> staleWindow.submit(site.api));

            // Assert
            assert failure.getMessage().contains("changed");
        }
    }

    private static void whenDeliveryIsUncertain_blocksRetry() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var remaining = reopenInterruptedBatch(site);

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> remaining.submit(site.api));

            // Assert
            assert failure.getMessage().contains("delivery");
        }
    }

    private static void whenRevisionChanges_blocksRetry() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var storage = new AppPropertyService();
            var pull = site.assigned();
            threeComments(storage, pull);
            interruptSecondWrite(site, storage, pull).remove(0);
            site.current = REQUEST.replace("head", "new");
            var revised = samplePull(site.current);

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> new Drafts(storage, SCOPE, revised).submit(site.api));

            // Assert
            assert failure.getMessage().contains("revision");
        }
    }

    private static void whenRetryIsBlocked_sendsNoMoreComments() throws Exception {
        record Attempt(String reason, Retry open) {}
        for (var attempt : List.of(
                new Attempt("stale window", (site, storage, stale, remaining) -> stale),
                new Attempt("uncertain delivery", (site, storage, stale, remaining) -> remaining),
                new Attempt("changed revision", (site, storage, stale, remaining) -> {
                    remaining.remove(0);
                    site.current = REQUEST.replace("head", "new");
                    return new Drafts(storage, SCOPE, samplePull(site.current));
                }))) {
            try (var site = new Loopback()) {
                // Arrange
                var storage = new AppPropertyService();
                var pull = site.assigned();
                var stale = threeComments(storage, pull);
                var remaining = interruptSecondWrite(site, storage, pull);
                var retry = attempt.open.select(site, storage, stale, remaining);
                int before = site.writes.size();

                // Act
                try { retry.submit(site.api); } catch (IllegalStateException rejected) { }

                // Assert
                assert site.writes.size() == before : attempt.reason;
            }
        }
    }

    private interface Retry {
        Drafts select(Loopback site, AppPropertyService storage, Drafts stale, Drafts remaining) throws Exception;
    }

    private static void whenUncertainDraftIsDiscarded_submitsOnlyUnsentComment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var remaining = reopenInterruptedBatch(site);
            remaining.remove(0);

            // Act
            remaining.submit(site.api);

            // Assert
            assert site.writes.size() == 3 && site.writes.getLast().get("text").getAsString().equals("not attempted");
        }
    }
}
