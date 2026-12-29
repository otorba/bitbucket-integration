package reviews;

import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class ComparisonChecks {
    // Each queue count and each opened comparison gets its own client and revision cache.
    static void run() throws Exception {
        queueCounts();
        changesSinceReview();
        largeRange();
        mismatchedBase();
        reviewedHead();
        noPreviousReview();
        excludesTargetChanges();
        readsOnlyReviewedSide();
        pagedRevert();
        malformedPage();
        targetOnlyMerge();
        staleReview();
        revertsAndConflictResolution();
        renamedAdditionAndModeChange();
    }

    private static void queueCounts() throws Exception {
        record Case(String name, java.util.function.Consumer<Loopback> arrange, int files, int reads) {}
        for (var row : List.of(
                new Case("linear", site -> {}, 1, 2),
                new Case("large", site -> site.rangeSize = 1201, 1201, 4),
                new Case("target merged", ComparisonChecks::mergedTarget, 1, 3),
                new Case("paged revert", ComparisonChecks::revertedFile, 1, 4),
                new Case("target only", ComparisonChecks::targetOnly, 0, 3),
                new Case("conflict", ComparisonChecks::conflict, 5, 3),
                new Case("rename", ComparisonChecks::rename, 2, 3))) {
            try (var site = new Loopback()) {
                row.arrange.accept(site);
                var pull = site.assigned();
                int start = site.calls.size();
                int count = site.api.countSinceReview(pull);
                var reads = site.calls.subList(start, site.calls.size());
                assert count == row.files : row.name + " expected " + row.files + " files, got " + count;
                assert reads.size() == row.reads && reads.stream().allMatch(call -> call.startsWith("GET ") &&
                    (call.contains("/commits?") || call.contains("/changes?"))) : row.name + " loaded " + reads;
            }
        }
    }

    private static void changesSinceReview() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var counts = new ArrayList<Integer>();
            var since = api.sinceReview(d, counts::add);
            assert counts.equals(List.of(1)) : "No file counts while loading the range: " + counts;
            assert since.from().equals("old") && since.files().size() == 1
                : "Expected a range from old with one file, got " + since.from() + " with " + since.files().size();
            var incremental = since.files().getFirst();
            assert api.file(since, incremental).equals(new Bitbucket.FilePair("last reviewed", "after"));
            var rangeBody = Bitbucket.commentBody("range", false, null, incremental, 2, "REMOVED");
            var rangeAnchor = Pull.object(rangeBody, "anchor");
            assert Pull.str(rangeAnchor, "diffType").equals("RANGE");
            assert Pull.str(rangeAnchor, "fromHash").equals("old") && Pull.str(rangeAnchor, "toHash").equals("head");
            assert ReviewDiff.matches(incremental, rangeAnchor) && !ReviewDiff.matches(d.files().getFirst(), rangeAnchor);
            assert !ReviewDiff.matches(incremental, Pull.object(Bitbucket.commentBody("previous", false, null,
                d.files().getFirst(), 2, "REMOVED"), "anchor"));
        }
    }

    private static void largeRange() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            site.rangeSize = 1201;
            var counts = new ArrayList<Integer>();
            var largeRange = api.sinceReview(d, counts::add);
            assert counts.equals(List.of(450, 900, 1201)) : "Excess range requests for 1201 files: " + counts;
            assert largeRange.files().size() == site.rangeSize;
            for (int i = 0; i < site.rangeSize; i++) assert largeRange.files().get(i).path().equals("file-" + i);
        }
    }

    private static void mismatchedBase() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            site.rangeBase = "wrong";
            try { api.countSinceReview(p); throw new AssertionError("Counted a mismatched range"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
            try { api.sinceReview(d, ignored -> {}); throw new AssertionError("Server ignored range base"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
        }
    }

    private static void reviewedHead() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"head\"");
            var caughtUp = api.details(p);
            assert api.sinceReview(caughtUp, ignored -> {}).files().isEmpty();
        }
    }

    private static void noPreviousReview() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            site.current = REQUEST.replace(",\"lastReviewedCommit\":\"old\"", "");
            var firstReview = api.details(p);
            try { api.sinceReview(firstReview, ignored -> {}); throw new AssertionError("Invented previous review"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("previous"); }
        }
    }

        private static final String UNCHANGED = """
            {"type":"MODIFY","path":{"toString":"logic.cs"},"contentId":"logic"},
            {"type":"MODIFY","path":{"toString":"feature.cs"},"contentId":"feature"},
            {"type":"ADD","path":{"toString":"test.cs"},"contentId":"tests"},
            {"type":"DELETE","path":{"toString":"obsolete.cs"}}
            """;

    private static void targetOnly(Loopback site) {
        site.reviewedPage = """
            {"isLastPage":true,"values":[%s]}
            """.formatted(UNCHANGED);
        site.fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[%s]}
            """.formatted(UNCHANGED);
    }

    private static void mergedTarget(Loopback site) {
        targetOnly(site);
        site.fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[%s,
                {"type":"MODIFY","path":{"toString":"popup.cs"},"contentId":"popup"}]}
            """.formatted(UNCHANGED);
    }

    private static void revertedFile(Loopback site) {
        targetOnly(site);
        site.nextReviewedPage = site.reviewedPage;
        site.reviewedPage = """
            {"isLastPage":false,"nextPageStart":73,"values":[
                {"type":"MODIFY","path":{"toString":"reverted.cs"},"contentId":"first"}]}
            """;
    }

    private static void conflict(Loopback site) {
        site.reviewedPage = """
            {"isLastPage":true,"values":[
                {"type":"ADD","path":{"toString":"temp"},"contentId":"temp"},
                {"type":"DELETE","path":{"toString":"restore"}},
                {"type":"MODIFY","path":{"toString":"undo"},"contentId":"edit"},
                {"type":"MOVE","srcPath":{"toString":"start"},"path":{"toString":"middle"},"contentId":"same"},
                {"type":"MODIFY","path":{"toString":"conflict"},"contentId":"before"}]}
            """;
        site.fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[
                {"type":"MOVE","srcPath":{"toString":"start"},"path":{"toString":"end"},"contentId":"same"},
                {"type":"MODIFY","path":{"toString":"conflict"},"contentId":"resolution"}]}
            """;
    }

    private static void rename(Loopback site) {
        site.reviewedPage = """
            {"isLastPage":true,"values":[
                {"type":"ADD","path":{"toString":"old.md"},"contentId":"renamed"},
                {"type":"MOVE","srcPath":{"toString":"a"},"path":{"toString":"b"},"contentId":"b"},
                {"type":"MODIFY","path":{"toString":"script"},"contentId":"script","executable":false}]}
            """;
        site.fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[
                {"type":"ADD","path":{"toString":"doc/new #1.md"},"contentId":"renamed"},
                {"type":"MODIFY","path":{"toString":"b"},"contentId":"b"},
                {"type":"MODIFY","path":{"toString":"script"},"contentId":"script","executable":true}]}
            """;
    }

    private static void excludesTargetChanges() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            mergedTarget(site);
            var p = site.assigned();
            var full = api.details(p);
            assert full.files().size() == 5;
            var result = api.sinceReview(full, ignored -> {});
            assert result.files().size() == 1 && result.files().getFirst().path().equals("popup.cs")
                : "Included target branch files: " + result.files();
            assert result.from().equals("old") && result.to().equals("head");
        }
    }

    private static void readsOnlyReviewedSide() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            mergedTarget(site);
            var p = site.assigned();
            var full = api.details(p);
            int before = site.calls.size();
            api.sinceReview(full, ignored -> {});
            assert site.calls.size() == before + 2 && site.calls.getLast().contains("/DEV/repos/fork/compare/changes?from=old&to=mergebase&")
                : "Expected a PR check and a reviewed file list, got " + site.calls.subList(before, site.calls.size());
        }
    }

    private static void pagedRevert() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            revertedFile(site);
            var p = site.assigned();
            var pages = new ArrayList<Integer>();
            var reverted = api.sinceReview(api.details(p), pages::add);
            assert pages.equals(List.of(1, 5)) && reverted.files().size() == 1
                && reverted.files().getFirst().path().equals("reverted.cs") : "Incomplete review comparison";
        }
    }

    private static void malformedPage() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            targetOnly(site);
            var p = site.assigned();
            site.reviewedPage = "{\"isLastPage\":true,\"values\":null}";
            try {
                int incorrect = api.countSinceReview(p);
                throw new AssertionError("Invalid reviewed file list produced a count of " + incorrect);
            } catch (IOException expected) { assert expected.getMessage().contains("page"); }
        }
    }

    private static void targetOnlyMerge() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            targetOnly(site);
            var p = site.assigned();
            assert api.sinceReview(api.details(p), ignored -> {}).files().isEmpty() : "Target-only merge";
        }
    }

    private static void staleReview() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            mergedTarget(site);
            var p = site.assigned();
            var full = api.details(p);
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"newer\"");
            try { api.sinceReview(full, ignored -> {}); throw new AssertionError("Used an obsolete review"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("last review changed"); }
        }
    }

    private static void revertsAndConflictResolution() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            conflict(site);
            var p = site.assigned();
            var revised = api.sinceReview(api.details(p), ignored -> {});
            assert revised.files().stream().map(f -> f.type() + " " + f.oldPath() + " " + f.path()).toList()
                .equals(List.of("MOVE middle end", "MODIFY conflict conflict", "DELETE temp temp",
                    "ADD restore restore", "MODIFY undo undo")) : revised.files();
        }
    }

    private static void renamedAdditionAndModeChange() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            rename(site);
            var p = site.assigned();
            var renamed = api.sinceReview(api.details(p), ignored -> {});
            assert renamed.files().size() == 2 && renamed.files().getFirst().type().equals("MOVE")
                && renamed.files().getLast().path().equals("script") : "Incorrect rename or mode change: " + renamed.files();
            var moved = renamed.files().getFirst();
            assert moved.oldPath().equals("old.md") && moved.path().equals("doc/new #1.md");
            assert api.file(renamed, moved).equals(new Bitbucket.FilePair("after", "after"));
            var anchor = Pull.object(Bitbucket.commentBody("range", false, null, moved, 1, "REMOVED"), "anchor");
            assert Pull.str(anchor, "srcPath").equals("old.md") && Pull.str(anchor, "path").equals(moved.path());
            assert Pull.str(anchor, "fromHash").equals("old") && Pull.str(anchor, "toHash").equals("head");
        }
    }
}
