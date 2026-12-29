package reviews;

final class ReviewProgressChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenNavigatingUnreviewedFiles_wrapsAtEnd(d);
            whenMarkingFileReviewed_skipsItDuringNavigation(d);
            whenOpeningNextUnreviewed_keepsCurrentFileUnchecked(d);
            whenOnlyCurrentFileRemains_disablesNext(d);
            whenAllFilesAreReviewed_hasNoNextFile(d);
            whenRestoringProgress_replacesUnsavedChecks(d);
            whenClearingLastCheckbox_persistsEmptyProgress(d);
            whenComparisonBaseChanges_ignoresOldProgress(d);
        });
    }

    private static final class Progress {
        final AssignedReview review = new AssignedReview();
        final ChangedFiles tree = review.panel.files;
        final ReviewChanges.Change first, second, last;
        final com.intellij.ide.util.AppPropertyService prefs = new com.intellij.ide.util.AppPropertyService();
        final Bitbucket.Details details;

        Progress(Bitbucket.Details details) {
            this.details = details;
            review.changes(details);
            first = details.files().getFirst();
            second = details.files().get(1);
            last = details.files().getLast();
        }

        java.util.List<String> saveSecondThenCheckAll() {
            tree.setReviewed(second, true);
            tree.save(prefs, "files", details);
            var saved = prefs.getList("files");
            tree.next.doClick(0);
            tree.setReviewed(first, true);
            tree.setReviewed(last, true);
            return saved;
        }
    }

    private static void whenNavigatingUnreviewedFiles_wrapsAtEnd(Bitbucket.Details d) {
        for (boolean atEnd : new boolean[]{false, true}) {
            // Arrange
            var p = new Progress(d);

            // Act
            var next = p.tree.nextAfter(atEnd ? p.last : p.first);

            // Assert
            assert next == (atEnd ? p.first : p.second) : atEnd;
        }
    }

    private static void whenMarkingFileReviewed_skipsItDuringNavigation(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);

        // Act
        p.tree.setReviewed(p.second, true);

        // Assert
        assert p.tree.reviewed(p.second) && p.tree.nextAfter(p.first) == p.last;
    }

    private static void whenOpeningNextUnreviewed_keepsCurrentFileUnchecked(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);
        p.tree.setReviewed(p.second, true);

        // Act
        p.tree.next.doClick(0);

        // Assert
        assert p.review.clicks.equals(java.util.List.of(p.last.path())) && !p.tree.reviewed(p.first);
    }

    private static void whenOnlyCurrentFileRemains_disablesNext(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);
        p.tree.setReviewed(p.second, true);
        p.tree.next.doClick(0);

        // Act
        p.tree.setReviewed(p.first, true);

        // Assert
        assert p.tree.nextAfter(p.last) == null && !p.tree.next.isEnabled();
    }

    private static void whenAllFilesAreReviewed_hasNoNextFile(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);
        p.tree.setReviewed(p.second, true);
        p.tree.next.doClick(0);
        p.tree.setReviewed(p.first, true);

        // Act
        p.tree.setReviewed(p.last, true);

        // Assert
        assert p.tree.nextAfter(null) == null;
    }

    private static void whenRestoringProgress_replacesUnsavedChecks(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);
        var saved = p.saveSecondThenCheckAll();

        // Act
        p.tree.display(d, saved);

        // Assert
        assert p.tree.reviewed(p.second) && !p.tree.reviewed(p.first) && !p.tree.reviewed(p.last);
    }

    private static void whenClearingLastCheckbox_persistsEmptyProgress(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);
        var saved = p.saveSecondThenCheckAll();
        p.tree.display(d, saved);
        p.tree.setReviewed(p.second, false);

        // Act
        p.tree.save(p.prefs, "files", d);

        // Assert
        p.tree.display(d, p.prefs.getList("files"));
        assert !p.tree.reviewed(p.second) : "Last cleared file returned on reload: " + p.tree.progress();
    }

    private static void whenComparisonBaseChanges_ignoresOldProgress(Bitbucket.Details d) {
        // Arrange
        var p = new Progress(d);
        var saved = p.saveSecondThenCheckAll();
        var changed = new Bitbucket.Details(p.review.p, "other-base", d.to(), d.files(), d.threads(), d.commits(), d.build(), d.linearSinceReview());

        // Act
        p.tree.display(changed, saved);

        // Assert
        assert !p.tree.reviewed(p.second) && p.tree.nextAfter(p.first) == p.second;
    }
}
