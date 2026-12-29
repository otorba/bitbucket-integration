package reviews;

import java.io.IOException;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import reviews.bitbucket.Bitbucket;
import reviews.discussion.Discussion;
import reviews.model.Details;
import static reviews.ReviewSamples.*;

final class FileContentChecks {
    static void run() throws Exception {
        whenReadingChangedFile_returnsBothSidesForItsChangeType();
        whenOpeningDiffTwiceAfterPreview_downloadsEachRevisionOnce();
        whenOpeningCountedComparisonTwice_reusesRange();
        whenSwitchingToRange_downloadsOnlyReviewedBase();
        whenReopeningReview_restoresCachedRange();
        whenReturningFromRange_restoresFullDiffSelection();
        whenCountingLargeComparison_retainsOnlyCount();
        whenOpeningLargeComparison_cachesFilesOnDemand();
        whenFileFitsLimit_decodesEntireBody();
        whenFileCannotBeDisplayed_explainsSizeOrBinaryLimit();
        whenUtf8IsTruncated_rejectsMalformedText();
        whenValidTextFollowsBadResponse_retriesAndDecodesUnicode();
        whenPageContainsPadding_preservesFileList();
        whenPageExceedsLimit_rejectsDetails();
        whenPreviewingMovedAddedAndDeletedFiles_downloadsOnlyDisplayedSides();
    }

    private static void whenReadingChangedFile_returnsBothSidesForItsChangeType() throws Exception {
        record Case(int index, String before, String after) {}
        for (var row : List.of(new Case(0, "before", "after"), new Case(1, "", "# Plan"), new Case(2, "before", ""))) {
            try (var site = new Loopback()) {
                // Arrange
                var api = site.api;
                var p = site.assigned();
                var d = api.details(p);
                var file = d.files().get(row.index);

                // Act
                var content = api.file(d, file);

                // Assert
                assert content.equals(new Bitbucket.FilePair(row.before, row.after)) : row;
            }
        }
    }

    private static void whenOpeningDiffTwiceAfterPreview_downloadsEachRevisionOnce() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            var move = d.files().getFirst();
            int start = site.calls.size();
            var preview = client.preview(d, move);
            var first = client.file(d, move);

            // Act
            var again = client.file(d, move);

            // Assert
            assert preview.equals("after");
            assert first.equals(new Bitbucket.FilePair("before", "after")) && again.equals(first);
            assert site.calls.size() - start == 2 : "Preview and two diffs downloaded " + (site.calls.size() - start) + " file bodies";
        }
    }

    private static void whenOpeningCountedComparisonTwice_reusesRange() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            int start = site.calls.size();
            int count = client.countSinceReview(d.pull());
            var range = client.sinceReview(d, ignored -> {});

            // Act
            var again = client.sinceReview(d, ignored -> {});

            // Assert
            assert count == 1 && again.files().equals(range.files());
            assert site.calls.size() - start == 2 : "Queue count and two comparisons took " + (site.calls.size() - start) + " reads";
        }
    }

    private static void whenSwitchingToRange_downloadsOnlyReviewedBase() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            var move = d.files().getFirst();
            client.preview(d, move);
            client.file(d, move);
            client.countSinceReview(d.pull());
            var range = client.sinceReview(d, ignored -> {});
            int start = site.calls.size();

            // Act
            var content = client.file(range, range.files().getFirst());

            // Assert
            assert content.equals(new Bitbucket.FilePair("last reviewed", "after"));
            assert site.calls.size() == start + 1 : "Expected only the other base";
        }
    }

    private static ReviewPanel leaveRange(Details d, Details range, Discussion discussion) {
        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        panel.display(List.of(d.pull()));
        panel.queue.list.setSelectedIndex(0);
        panel.tabs.setSelectedIndex(1);
        panel.details(d, d, "", discussion, null);
        panel.files.select(d.files().getLast());
        panel.since.doClick(0);
        panel.comparison(range, null);
        panel.queue.list.clearSelection();
        panel.queue.list.setSelectedIndex(0);
        return panel;
    }

    private static void whenReopeningReview_restoresCachedRange() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            var range = client.sinceReview(d, ignored -> {});
            var discussion = new Discussion(d.threads());
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = leaveRange(d, range, discussion);

                // Act
                panel.details(d, panel.initial(client, d), "", discussion, null);

                // Assert
                assert panel.since.isSelected() && panel.selected.files() == range.files();
            });
        }
    }

    private static void whenReturningFromRange_restoresFullDiffSelection() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            var range = client.sinceReview(d, ignored -> {});
            var discussion = new Discussion(d.threads());
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = leaveRange(d, range, discussion);
                panel.details(d, panel.initial(client, d), "", discussion, null);
                panel.since.doClick(0);

                // Act
                panel.comparison(d, null);

                // Assert
                assert panel.files.selectedFile() == d.files().getLast();
            });
        }
    }

    private static void whenCountingLargeComparison_retainsOnlyCount() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            client.sinceReview(d, ignored -> {});
            client.clearCaches();
            site.rangeSize = 2500;

            // Act
            var count = client.countSinceReview(d.pull());

            // Assert
            assert count == site.rangeSize && client.cachedRange(d) == null;
        }
    }

    private static void whenOpeningLargeComparison_cachesFilesOnDemand() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var d = client.details(site.assigned());
            client.sinceReview(d, ignored -> {});
            client.clearCaches();
            site.rangeSize = 2500;
            client.countSinceReview(d.pull());

            // Act
            var large = client.sinceReview(d, ignored -> {});

            // Assert
            assert large.files().size() == site.rangeSize && client.cachedRange(d).files() == large.files();
        }
    }

    private static void whenFileFitsLimit_decodesEntireBody() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            var added = d.files().get(1);
            site.raw = "a".repeat(4 << 20).getBytes(UTF_8);
            long bytes = bean.getCurrentThreadAllocatedBytes();

            // Act
            var content = api.file(d, added);
            long fileBytes = bean.getCurrentThreadAllocatedBytes() - bytes;

            // Assert
            assert content.after().length() == site.raw.length;
            System.out.printf(Locale.ROOT, "Client thread allocated %.1f MiB for 4 MiB text%n", fileBytes / 1048576.0);
        }
    }

    private static void whenFileCannotBeDisplayed_explainsSizeOrBinaryLimit() throws Exception {
        byte[] oversized = new byte[(4 << 20) + 1];
        Arrays.fill(oversized, (byte) 'a');
        record Case(byte[] bytes, String reason) {}
        for (var row : List.of(new Case(oversized, "4 MiB"), new Case(new byte[]{65, 0, 66}, "Binary"))) {
            try (var site = new Loopback()) {
                // Arrange
                var api = site.api;
                var p = site.assigned();
                var d = api.details(p);
                var added = d.files().get(1);
                site.raw = row.bytes;

                // Act
                var failure = Checks.rejection(IOException.class, () -> api.file(d, added));

                // Assert
                assert failure.getMessage().contains(row.reason) : failure;
            }
        }
    }

    private static void whenUtf8IsTruncated_rejectsMalformedText() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var added = d.files().get(1);
            site.raw = new byte[]{(byte) 0xc3};

            // Act
            var failure = Checks.rejection(java.nio.charset.CharacterCodingException.class, () -> api.file(d, added));

            // Assert
            assert failure instanceof java.nio.charset.MalformedInputException : failure;
        }
    }

    private static void whenValidTextFollowsBadResponse_retriesAndDecodesUnicode() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var added = d.files().get(1);
            site.raw = new byte[]{(byte) 0xc3};
            Checks.rejection(java.nio.charset.CharacterCodingException.class, () -> api.file(d, added));
            site.raw = "€ and 𐐷".getBytes(UTF_8);

            // Act
            var content = api.file(d, added);

            // Assert
            assert content.after().equals("€ and 𐐷");
        }
    }

    private static void whenPageContainsPadding_preservesFileList() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            api.clearCaches();
            site.fullPage = CHANGE + " ".repeat(1 << 20);
            long bytes = bean.getCurrentThreadAllocatedBytes();

            // Act
            var details = api.details(d.pull());

            // Assert
            assert details.files().equals(d.files());
            System.out.printf(Locale.ROOT, "Client thread allocated %.1f MiB for details with 1 MiB padding%n",
                (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        }
    }

    private static void whenPageExceedsLimit_rejectsDetails() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            site.fullPage = CHANGE + " ".repeat(16 << 20);

            // Act
            var failure = Checks.rejection(IOException.class, () -> api.details(d.pull()));

            // Assert
            assert failure.getMessage().contains("16 MiB") : failure;
        }
    }

    private static void whenPreviewingMovedAddedAndDeletedFiles_downloadsOnlyDisplayedSides() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var added = d.files().get(1);
            int start = site.calls.size();

            // Act
            var previews = List.of(api.preview(d, d.files().getFirst()), api.preview(d, added),
                api.preview(d, d.files().getLast()));

            // Assert
            assert previews.equals(List.of("after", "# Plan", "before")) : previews;
            long downloads = site.calls.subList(start, site.calls.size()).stream().filter(c -> c.contains("/raw/")).count();
            assert downloads == 3 : "Three previews requested " + downloads + " file bodies";
        }
    }
}
