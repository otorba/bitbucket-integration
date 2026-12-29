package reviews;

final class ReviewProgressChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> reviewedFiles(d));
    }

    private static void reviewedFiles(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.changes(d);
        var tree = panel.files;
        var first = d.files().getFirst();
        var second = d.files().get(1);
        var last = d.files().getLast();
        assert tree.nextAfter(first) == second && tree.nextAfter(last) == first;
        tree.setReviewed(second, true);
        assert tree.reviewed(second) && tree.nextAfter(first) == last;
        var prefs = new com.intellij.ide.util.AppPropertyService();
        tree.save(prefs, "files", d);
        var saved = prefs.getList("files");
        tree.next.doClick();
        assert review.clicks.removeFirst().equals(last.path()) && !tree.reviewed(first);
        tree.setReviewed(first, true);
        assert tree.nextAfter(last) == null && !tree.next.isEnabled();
        tree.setReviewed(last, true);
        assert tree.nextAfter(null) == null;
        tree.display(d, saved);
        assert tree.reviewed(second) && !tree.reviewed(first) && !tree.reviewed(last);
        tree.setReviewed(second, false);
        tree.save(prefs, "files", d);
        tree.display(d, prefs.getList("files"));
        assert !tree.reviewed(second) : "Last cleared file returned on reload: " + tree.progress();
        var changed = new Bitbucket.Details(review.p, "other-base", d.to(), d.files(), d.threads(), d.commits(), d.build(), d.linearSinceReview());
        tree.display(changed, saved);
        assert !tree.reviewed(second) && tree.nextAfter(first) == second;
    }
}
