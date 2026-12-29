package reviews;

import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.drafts.Drafts;
import reviews.model.Change;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;

final class DraftsChecks {
    static void run() throws Exception {
        var details = Loopback.details();
        whenCountingRepeatedly_returnsAllSavedDrafts();
        whenPreviewingBatch_includesFirstAndLastComments();
        whenReopeningReview_preservesTaskAnchorAndEmojiReply(details);
        whenAccountOrReviewDiffers_hidesDrafts(details);
        whenEditingTask_preservesTargetAndUpdatesText(details);
        whenRemovingReply_keepsOnlyEditedTask(details);
        whenWindowHasOlderDrafts_rejectsRemoval(details);
        whenPreviewingRemovedLine_showsComparisonRange();
        whenRemovingLastDraft_clearsSavedQueue();
    }

    private static Drafts hundredDrafts() {
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = samplePull(REQUEST);
        var batch = new Drafts(storage, "batch/", p);
        for (int i = 0; i < 100; i++)
            batch.add(Bitbucket.commentBody("Draft " + i + " " + "x".repeat(500), false, null, null, 0, ""));
        return batch;
    }

    private static void whenCountingRepeatedly_returnsAllSavedDrafts() throws Exception {
        // Arrange
        var batch = hundredDrafts();
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long startBytes = bean.getCurrentThreadAllocatedBytes();
        int total = 0;

        // Act
        for (int i = 0; i < 1000; i++) total += batch.size();
        long countBytes = bean.getCurrentThreadAllocatedBytes() - startBytes;

        // Assert
        assert total == 100000;
        System.out.printf(Locale.ROOT, "100 drafts: %,d bytes for 1,000 counts%n", countBytes);
    }

    private static void whenPreviewingBatch_includesFirstAndLastComments() throws Exception {
        // Arrange
        var batch = hundredDrafts();
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long startBytes = bean.getCurrentThreadAllocatedBytes();

        // Act
        String bulkPreview = batch.preview();

        // Assert
        assert bulkPreview.startsWith("General comment\nDraft 0 ") && bulkPreview.contains("\n\nGeneral comment\nDraft 99 ");
        System.out.printf(Locale.ROOT, "100 drafts: %,d bytes for batch preview%n",
            bean.getCurrentThreadAllocatedBytes() - startBytes);
    }

    private static Drafts saveDrafts(com.intellij.ide.util.AppPropertyService storage, Details d) {
        var p = d.pull();
        var drafts = new Drafts(storage, "server/alice/", p);
        drafts.add(Bitbucket.commentBody("Draft one", true, null, d.files().getFirst(), 7, "REMOVED"));
        drafts.add(Bitbucket.commentBody("Reply 👍🏽 🚀", false, d.threads().getFirst(), null, 0, ""));
        return drafts;
    }

    private static void whenReopeningReview_preservesTaskAnchorAndEmojiReply(Details d) throws Exception {
        // Arrange
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = d.pull();
        saveDrafts(storage, d);

        // Act
        var reopened = new Drafts(storage, "server/alice/", p);

        // Assert
        assert reopened.entries().size() == 2 : "Expected two drafts after reopening, got " + reopened.entries().size();
        var firstDraft = reopened.entries().getFirst();
        assert firstDraft.target().contains("doc/new #1.md:7") && firstDraft.task();
        assert reopened.entries().getLast().target().contains("#17");
        assert reopened.entries().getLast().text().equals("Reply 👍🏽 🚀") && reopened.preview().contains("👍🏽 🚀");
    }

    private static void whenAccountOrReviewDiffers_hidesDrafts(Details d) throws Exception {
        record Case(String scope, Pull pull) {}
        var other = samplePull(REQUEST.replace("42,", "75,"));
        for (var row : List.of(new Case("server/bob/", d.pull()), new Case("server/alice/", other))) {
            // Arrange
            var storage = new com.intellij.ide.util.AppPropertyService();
            saveDrafts(storage, d);

            // Act
            var reopened = new Drafts(storage, row.scope, row.pull);

            // Assert
            assert reopened.entries().isEmpty() : row;
        }
    }

    private static void whenEditingTask_preservesTargetAndUpdatesText(Details d) throws Exception {
        // Arrange
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = d.pull();
        saveDrafts(storage, d);
        var reopened = new Drafts(storage, "server/alice/", p);
        var firstDraft = reopened.entries().getFirst();

        // Act
        reopened.edit(0, "Updated", false);

        // Assert
        var edited = reopened.entries().getFirst();
        assert edited.text().equals("Updated") && !edited.task() && edited.target().equals(firstDraft.target());
    }

    private static void whenRemovingReply_keepsOnlyEditedTask(Details d) throws Exception {
        // Arrange
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = d.pull();
        saveDrafts(storage, d);
        var reopened = new Drafts(storage, "server/alice/", p);
        reopened.edit(0, "Updated", false);
        var edited = reopened.entries().getFirst();

        // Act
        reopened.remove(1);

        // Assert
        assert new Drafts(storage, "server/alice/", p).entries().equals(List.of(edited));
    }

    private static void whenWindowHasOlderDrafts_rejectsRemoval(Details d) throws Exception {
        // Arrange
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = d.pull();
        var drafts = saveDrafts(storage, d);
        var reopened = new Drafts(storage, "server/alice/", p);
        reopened.edit(0, "Updated", false);
        reopened.remove(1);

        // Act
        var failure = Checks.rejection(IllegalStateException.class, () -> drafts.remove(0));

        // Assert
        assert failure.getMessage().contains("changed");
    }

    private static Drafts rangeComment(com.intellij.ide.util.AppPropertyService storage, Pull p) {
        var incremental = new Change("MOVE", "doc/new #1.md", "old.md", "old", "head", "", false);
        var rangeBody = Bitbucket.commentBody("range", false, null, incremental, 2, "REMOVED");
        var rangeDrafts = new Drafts(storage, "other/alice/", p);
        rangeDrafts.add(rangeBody);
        return rangeDrafts;
    }

    private static void whenPreviewingRemovedLine_showsComparisonRange() throws Exception {
        // Arrange
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = samplePull(REQUEST);
        var rangeDrafts = rangeComment(storage, p);

        // Act
        var preview = rangeDrafts.preview();

        // Assert
        assert preview.contains("old → head") : "Missing comparison on removed-line comment: " + preview;
    }

    private static void whenRemovingLastDraft_clearsSavedQueue() throws Exception {
        // Arrange
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = samplePull(REQUEST);
        var rangeDrafts = rangeComment(storage, p);

        // Act
        rangeDrafts.remove(0);

        // Assert
        assert new Drafts(storage, "other/alice/", p).entries().isEmpty();
    }
}
