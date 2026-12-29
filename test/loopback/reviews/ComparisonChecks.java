package reviews;

import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class ComparisonChecks {
    static void run() throws Exception {
        changesSinceReview();
        largeRange();
        mismatchedBase();
        reviewHistory();
        mergedTarget();
    }

    private static void changesSinceReview() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile("""
                {"%s":{"comparisonCacheMiB":0}}
                """.formatted(site.host));
            var p = site.assigned();
            var d = api.details(p);
            checkCount(site, p, 1, 2);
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
            site.profile("""
                {"%s":{"comparisonCacheMiB":0}}
                """.formatted(site.host));
            var p = site.assigned();
            var d = api.details(p);
            site.rangeSize = 1201;
            checkCount(site, p, site.rangeSize, 4);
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

    private static void reviewHistory() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"head\"");
            var caughtUp = api.details(p);
            assert api.sinceReview(caughtUp, ignored -> {}).files().isEmpty();
            site.current = REQUEST.replace(",\"lastReviewedCommit\":\"old\"", "");
            var firstReview = api.details(p);
            try { api.sinceReview(firstReview, ignored -> {}); throw new AssertionError("Invented previous review"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("previous"); }
        }
    }

    private static void mergedTarget() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile("""
                {"%s":{"comparisonCacheMiB":0}}
                """.formatted(site.host));
            var p = site.assigned();
            String unchanged = """
                {"type":"MODIFY","path":{"toString":"logic.cs"},"contentId":"logic"},
                {"type":"MODIFY","path":{"toString":"feature.cs"},"contentId":"feature"},
                {"type":"ADD","path":{"toString":"test.cs"},"contentId":"tests"},
                {"type":"DELETE","path":{"toString":"obsolete.cs"}}
                """;
            site.reviewedPage = """
                {"isLastPage":true,"values":[%s]}
                """.formatted(unchanged);
            site.fullPage = """
                {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[%s,
                    {"type":"MODIFY","path":{"toString":"popup.cs"},"contentId":"popup"}]}
                """.formatted(unchanged);
            checkCount(site, p, 1, 3);
            var full = api.details(p);
            assert full.files().size() == 5;
            int before = site.calls.size();
            var result = api.sinceReview(full, ignored -> {});
            assert result.files().size() == 1 && result.files().getFirst().path().equals("popup.cs")
                : "Included target branch files: " + result.files();
            assert result.from().equals("old") && result.to().equals("head");
            assert site.calls.size() == before + 2 && site.calls.getLast().contains("/DEV/repos/fork/compare/changes?from=old&to=mergebase&")
                : "Expected a PR check and a reviewed file list, got " + site.calls.subList(before, site.calls.size());
            site.fullPage = """
                {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[%s]}
                """.formatted(unchanged);
            site.nextReviewedPage = site.reviewedPage;
            site.reviewedPage = """
                {"isLastPage":false,"nextPageStart":73,"values":[
                    {"type":"MODIFY","path":{"toString":"reverted.cs"},"contentId":"first"}]}
                """;
            var pages = new ArrayList<Integer>();
            checkCount(site, p, 1, 4);
            var reverted = api.sinceReview(api.details(p), pages::add);
            assert pages.equals(List.of(1, 5)) && reverted.files().size() == 1
                && reverted.files().getFirst().path().equals("reverted.cs") : "Incomplete review comparison";
            site.reviewedPage = "{\"isLastPage\":true,\"values\":null}";
            try {
                int incorrect = api.countSinceReview(p);
                throw new AssertionError("Invalid reviewed file list produced a count of " + incorrect);
            } catch (IOException expected) { assert expected.getMessage().contains("page"); }
            site.reviewedPage = site.nextReviewedPage;
            site.nextReviewedPage = null;
            checkCount(site, p, 0, 3);
            assert api.sinceReview(api.details(p), ignored -> {}).files().isEmpty() : "Target-only merge";
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"newer\"");
            try { api.sinceReview(full, ignored -> {}); throw new AssertionError("Used an obsolete review"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("last review changed"); }
            site.current = REQUEST;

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
            checkCount(site, p, 5, 3);
            var revised = api.sinceReview(api.details(p), ignored -> {});
            assert revised.files().stream().map(f -> f.type() + " " + f.oldPath() + " " + f.path()).toList()
                .equals(List.of("MOVE middle end", "MODIFY conflict conflict", "DELETE temp temp",
                    "ADD restore restore", "MODIFY undo undo")) : revised.files();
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
            checkCount(site, p, 2, 3);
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

    private static void checkCount(Loopback site, Pull p, int expected, int requests) throws Exception {
        int start = site.calls.size();
        int count = site.api.countSinceReview(p);
        var reads = site.calls.subList(start, site.calls.size());
        assert count == expected : "Expected " + expected + " files in queue, got " + count;
        assert reads.size() == requests && reads.stream().allMatch(call -> call.startsWith("GET ") &&
            (call.contains("/commits?") || call.contains("/changes?"))) : "Queue count loaded extra data: " + reads;
    }
}
