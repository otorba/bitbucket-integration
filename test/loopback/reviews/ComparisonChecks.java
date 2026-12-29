package reviews;

import java.io.IOException;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.model.Details;
import reviews.model.Json;
import static reviews.ReviewSamples.*;

final class ComparisonChecks {
    // Each queue count and each opened comparison gets its own client and revision cache.
    static void run() throws Exception {
        whenCountingFiles_readsOnlyComparisonPages();
        whenOpeningRange_returnsFilesSinceReview();
        whenReadingRangeFile_usesReviewedAndCurrentVersions();
        whenCommentingOnRange_matchesOnlyThatComparison();
        whenRangeSpansPages_preservesFileOrderAndProgress();
        whenBaseDiffers_rejectsQueueCount();
        whenBaseDiffers_rejectsRange();
        whenHeadIsReviewed_returnsNoFiles();
        whenFirstReview_rejectsComparison();
        whenTargetIsMerged_showsOnlyNewReviewChanges();
        whenCurrentFilesAreLoaded_fetchesOnlyReviewedSide();
        whenRevertSpansPages_includesRevertedFile();
        whenPageIsMalformed_rejectsCount();
        whenOnlyTargetChanged_returnsNoFiles();
        whenLastReviewChanges_rejectsObsoleteComparison();
        whenConflictIsResolved_includesResolutionAndReverts();
        whenFileMoves_tracksRenameAndModeChange();
        whenReadingRenamedFile_loadsBothPaths();
        whenCommentingOnRename_preservesBothPaths();
    }

    private static void whenCountingFiles_readsOnlyComparisonPages() throws Exception {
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
                // Arrange
                row.arrange.accept(site);
                var pull = site.assigned();
                int start = site.calls.size();

                // Act
                int count = site.api.countSinceReview(pull);

                // Assert
                var reads = site.calls.subList(start, site.calls.size());
                assert count == row.files : row.name + " expected " + row.files + " files, got " + count;
                assert reads.size() == row.reads && reads.stream().allMatch(call -> call.startsWith("GET ") &&
                    (call.contains("/commits?") || call.contains("/changes?"))) : row.name + " loaded " + reads;
            }
        }
    }

    private static void whenOpeningRange_returnsFilesSinceReview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var counts = new ArrayList<Integer>();

            // Act
            var since = api.sinceReview(d, counts::add);

            // Assert
            assert counts.equals(List.of(1)) : "No file counts while loading the range: " + counts;
            assert since.from().equals("old") && since.files().size() == 1
                : "Expected a range from old with one file, got " + since.from() + " with " + since.files().size();
        }
    }

    private static void whenReadingRangeFile_usesReviewedAndCurrentVersions() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var full = site.api.details(site.assigned());
            var since = site.api.sinceReview(full, ignored -> {});

            // Act
            var content = site.api.file(since, since.files().getFirst());

            // Assert
            assert content.equals(new Bitbucket.FilePair("last reviewed", "after"));
        }
    }

    private static void whenCommentingOnRange_matchesOnlyThatComparison() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var d = site.api.details(site.assigned());
            var since = site.api.sinceReview(d, ignored -> {});
            var incremental = since.files().getFirst();
            var previous = Json.object(Bitbucket.commentBody("previous", false, null, d.files().getFirst(), 2, "REMOVED"), "anchor");

            // Act
            var rangeBody = Bitbucket.commentBody("range", false, null, incremental, 2, "REMOVED");
            var rangeAnchor = Json.object(rangeBody, "anchor");

            // Assert
            assert Json.str(rangeAnchor, "diffType").equals("RANGE");
            assert Json.str(rangeAnchor, "fromHash").equals("old") && Json.str(rangeAnchor, "toHash").equals("head");
            assert incremental.matches(rangeAnchor) && !d.files().getFirst().matches(rangeAnchor);
            assert !incremental.matches(previous);
        }
    }

    private static void whenRangeSpansPages_preservesFileOrderAndProgress() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            site.rangeSize = 1201;
            var counts = new ArrayList<Integer>();

            // Act
            var largeRange = api.sinceReview(d, counts::add);

            // Assert
            assert counts.equals(List.of(450, 900, 1201)) : "Excess range requests for 1201 files: " + counts;
            assert largeRange.files().size() == site.rangeSize;
            for (int i = 0; i < site.rangeSize; i++) assert largeRange.files().get(i).path().equals("file-" + i);
        }
    }

    private static void whenBaseDiffers_rejectsQueueCount() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var p = site.assigned();
            site.rangeBase = "wrong";

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> site.api.countSinceReview(p));

            // Assert
            assert failure.getMessage().contains("revision");
        }
    }

    private static void whenBaseDiffers_rejectsRange() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            site.rangeBase = "wrong";

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> api.sinceReview(d, ignored -> {}));

            // Assert
            assert failure.getMessage().contains("revision");
        }
    }

    private static void whenHeadIsReviewed_returnsNoFiles() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"head\"");
            var caughtUp = api.details(p);

            // Act
            var result = api.sinceReview(caughtUp, ignored -> {});

            // Assert
            assert result.files().isEmpty();
        }
    }

    private static void whenFirstReview_rejectsComparison() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            site.current = REQUEST.replace(",\"lastReviewedCommit\":\"old\"", "");
            var firstReview = api.details(p);

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> api.sinceReview(firstReview, ignored -> {}));

            // Assert
            assert failure.getMessage().contains("previous");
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

    private static void whenTargetIsMerged_showsOnlyNewReviewChanges() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            mergedTarget(site);
            var p = site.assigned();
            var full = api.details(p);

            // Act
            var result = api.sinceReview(full, ignored -> {});

            // Assert
            assert full.files().size() == 5;
            assert result.files().size() == 1 && result.files().getFirst().path().equals("popup.cs")
                : "Included target branch files: " + result.files();
            assert result.from().equals("old") && result.to().equals("head");
        }
    }

    private static void whenCurrentFilesAreLoaded_fetchesOnlyReviewedSide() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            mergedTarget(site);
            var p = site.assigned();
            var full = api.details(p);
            int before = site.calls.size();

            // Act
            api.sinceReview(full, ignored -> {});

            // Assert
            assert site.calls.size() == before + 2 && site.calls.getLast().contains("/DEV/repos/fork/compare/changes?from=old&to=mergebase&")
                : "Expected a PR check and a reviewed file list, got " + site.calls.subList(before, site.calls.size());
        }
    }

    private static void whenRevertSpansPages_includesRevertedFile() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            revertedFile(site);
            var p = site.assigned();
            var pages = new ArrayList<Integer>();
            var full = api.details(p);

            // Act
            var reverted = api.sinceReview(full, pages::add);

            // Assert
            assert pages.equals(List.of(1, 5)) && reverted.files().size() == 1
                && reverted.files().getFirst().path().equals("reverted.cs") : "Incomplete review comparison";
        }
    }

    private static void whenPageIsMalformed_rejectsCount() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            targetOnly(site);
            var p = site.assigned();
            site.reviewedPage = "{\"isLastPage\":true,\"values\":null}";

            // Act
            var failure = Checks.rejection(IOException.class, () -> api.countSinceReview(p));

            // Assert
            assert failure.getMessage().contains("page");
        }
    }

    private static void whenOnlyTargetChanged_returnsNoFiles() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            targetOnly(site);
            var p = site.assigned();
            var full = api.details(p);

            // Act
            var result = api.sinceReview(full, ignored -> {});

            // Assert
            assert result.files().isEmpty() : "Target-only merge";
        }
    }

    private static void whenLastReviewChanges_rejectsObsoleteComparison() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            mergedTarget(site);
            var p = site.assigned();
            var full = api.details(p);
            site.current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"newer\"");

            // Act
            var failure = Checks.rejection(IllegalStateException.class, () -> api.sinceReview(full, ignored -> {}));

            // Assert
            assert failure.getMessage().contains("last review changed");
        }
    }

    private static void whenConflictIsResolved_includesResolutionAndReverts() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            conflict(site);
            var p = site.assigned();
            var full = api.details(p);

            // Act
            var revised = api.sinceReview(full, ignored -> {});

            // Assert
            assert revised.files().stream().map(f -> f.type() + " " + f.oldPath() + " " + f.path()).toList()
                .equals(List.of("MOVE middle end", "MODIFY conflict conflict", "DELETE temp temp",
                    "ADD restore restore", "MODIFY undo undo")) : revised.files();
        }
    }

    private static void whenFileMoves_tracksRenameAndModeChange() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            rename(site);
            var p = site.assigned();
            var full = api.details(p);

            // Act
            var renamed = api.sinceReview(full, ignored -> {});

            // Assert
            assert renamed.files().size() == 2 && renamed.files().getFirst().type().equals("MOVE")
                && renamed.files().getLast().path().equals("script") : "Incorrect rename or mode change: " + renamed.files();
            var moved = renamed.files().getFirst();
            assert moved.oldPath().equals("old.md") && moved.path().equals("doc/new #1.md");
        }
    }

    private static Details renamedRange(Loopback site) throws Exception {
        rename(site);
        return site.api.sinceReview(site.api.details(site.assigned()), ignored -> {});
    }

    private static void whenReadingRenamedFile_loadsBothPaths() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var renamed = renamedRange(site);

            // Act
            var content = site.api.file(renamed, renamed.files().getFirst());

            // Assert
            assert content.equals(new Bitbucket.FilePair("after", "after"));
        }
    }

    private static void whenCommentingOnRename_preservesBothPaths() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var moved = renamedRange(site).files().getFirst();

            // Act
            var anchor = Json.object(Bitbucket.commentBody("range", false, null, moved, 1, "REMOVED"), "anchor");

            // Assert
            assert Json.str(anchor, "srcPath").equals("old.md") && Json.str(anchor, "path").equals(moved.path());
            assert Json.str(anchor, "fromHash").equals("old") && Json.str(anchor, "toHash").equals("head");
        }
    }
}
