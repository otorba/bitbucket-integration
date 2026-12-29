package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;

final class DraftsChecks {
    static void run() throws Exception {
        draftCountAndPreview();
        reopenEditedDrafts();
        rangePreview();
    }

    private static void draftCountAndPreview() throws Exception {
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = samplePull(REQUEST);
        var batch = new Drafts(storage, "batch/", p);
        for (int i = 0; i < 100; i++)
            batch.add(Bitbucket.commentBody("Draft " + i + " " + "x".repeat(500), false, null, null, 0, ""));
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long startBytes = bean.getCurrentThreadAllocatedBytes();
        int total = 0;
        for (int i = 0; i < 1000; i++) total += batch.size();
        assert total == 100000;
        long countBytes = bean.getCurrentThreadAllocatedBytes() - startBytes;
        String bulkPreview = batch.preview();
        System.out.printf(Locale.ROOT, "100 drafts: %,d bytes for 1,000 counts, %,d bytes for batch preview%n",
            countBytes, bean.getCurrentThreadAllocatedBytes() - startBytes - countBytes);
        assert bulkPreview.startsWith("General comment\nDraft 0 ") && bulkPreview.contains("\n\nGeneral comment\nDraft 99 ");
    }

    private static void reopenEditedDrafts() throws Exception {
        var storage = new com.intellij.ide.util.AppPropertyService();
        var d = Loopback.details();
        var p = d.pull();
        var drafts = new Drafts(storage, "server/alice/", p);
        drafts.add(Bitbucket.commentBody("Draft one", true, null, d.files().getFirst(), 7, "REMOVED"));
        drafts.add(Bitbucket.commentBody("Reply 👍🏽 🚀", false, d.threads().getFirst(), null, 0, ""));
        var reopened = new Drafts(storage, "server/alice/", p);
        assert reopened.entries().size() == 2 : "Expected two drafts after reopening, got " + reopened.entries().size();
        assert new Drafts(storage, "server/bob/", p).entries().isEmpty();
        var other = samplePull(REQUEST.replace("42,", "75,"));
        assert new Drafts(storage, "server/alice/", other).entries().isEmpty();
        var firstDraft = reopened.entries().getFirst();
        assert firstDraft.target().contains("doc/new #1.md:7") && firstDraft.task();
        assert reopened.entries().getLast().target().contains("#17");
        assert reopened.entries().getLast().text().equals("Reply 👍🏽 🚀") && reopened.preview().contains("👍🏽 🚀");
        reopened.edit(0, "Updated", false);
        var edited = reopened.entries().getFirst();
        assert edited.text().equals("Updated") && !edited.task() && edited.target().equals(firstDraft.target());
        reopened.remove(1);
        assert new Drafts(storage, "server/alice/", p).entries().equals(List.of(edited));
        try { drafts.remove(0); throw new AssertionError("Overwrote newer drafts"); }
        catch (IllegalStateException expected) { assert expected.getMessage().contains("changed"); }
    }

    private static void rangePreview() throws Exception {
        var storage = new com.intellij.ide.util.AppPropertyService();
        var p = samplePull(REQUEST);
        var incremental = new ReviewChanges.Change("MOVE", "doc/new #1.md", "old.md", "old", "head", "", false);
        var rangeBody = Bitbucket.commentBody("range", false, null, incremental, 2, "REMOVED");
        var rangeDrafts = new Drafts(storage, "other/alice/", p);
        rangeDrafts.add(rangeBody);
        assert rangeDrafts.preview().contains("old → head") : "Missing comparison on removed-line comment: " + rangeDrafts.preview();
        rangeDrafts.remove(0);
        assert new Drafts(storage, "other/alice/", p).entries().isEmpty();
    }
}
