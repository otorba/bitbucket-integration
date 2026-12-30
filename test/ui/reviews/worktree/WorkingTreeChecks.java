package reviews.worktree;

import com.intellij.openapi.vcs.FileStatus;
import com.intellij.openapi.vcs.LocalFilePath;
import com.intellij.openapi.vcs.changes.*;
import java.util.*;
import java.util.function.Consumer;
import javax.swing.*;
import reviews.worktree.Comparison.*;

public final class WorkingTreeChecks {
    public static void run() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            whenThereIsNothingToCompare_explainsWhyAndOffersParentIfItHelps();
            whenParentIsSelected_showsItsFiles();
            whenManyFilesChange_runsOneComparison();
            whenFilesChangeDuringComparison_comparesAgainAfterwards();
            whenFilesChangeInHiddenTab_waitsUntilItIsShown();
            whenComparisonIsUnchanged_leavesTreeAlone();
            whenComparisonChanges_updatesTree();
            whenAnotherBranchIsCheckedOut_replacesTree();
            whenParentIsRemoved_releasesTree();
            whenMergeNeedsResolution_warnsAndNamesFiles();
            whenConflictsAreResolved_hidesWarning();
            whenGitFails_keepsLastFiles();
            whenTabClosesDuringComparison_ignoresLateResult();
        });
    }

    // Git runs outside the process and Rider's change tree needs a running IDE. The tab and its timer are real.
    private static final class Git implements WorkingTreeTab.Source {
        final ArrayDeque<Consumer<Comparison>> running = new ArrayDeque<>();
        final List<Files> trees = new ArrayList<>();
        final WorkingTreeTab tab = new WorkingTreeTab(this);
        int comparisons;

        @Override public void load(Consumer<Comparison> done) {
            comparisons++;
            running.add(done);
        }
        @Override public void chooseParent(JComponent owner, Runnable done) { done.run(); }
        @Override public WorkingTreeTab.Tree tree(Diff diff) {
            trees.add(new Files());
            return trees.getLast();
        }

        void answer(Comparison result) { running.remove().accept(result); }
        void open(Comparison result) {
            tab.addNotify();
            answer(result);
        }
        // Elapses the wait after an edit if the tab scheduled one.
        void elapse() {
            if (tab.delay.isRunning()) for (var listener : tab.delay.getActionListeners()) listener.actionPerformed(null);
        }
    }

    private static final class Files implements WorkingTreeTab.Tree {
        final JLabel view = new JLabel();
        final List<List<String>> updates = new ArrayList<>();
        boolean disposed;

        @Override public JComponent component() { return view; }
        @Override public void show(Diff diff) {
            updates.add(diff.changes().stream()
                .map(it -> it.getFileStatus().getId() + " " + ChangesUtil.getFilePath(it).getPath()).toList());
        }
        @Override public void dispose() { disposed = true; }
    }

    private static Change change(String path, FileStatus status) {
        var file = new LocalFilePath("/repo/" + path, false);
        return new Change(new SimpleContentRevision("old", file, "1"), new SimpleContentRevision("new", file, "2"), status);
    }

    private static Diff diff(String branch, String tip, List<String> conflicts, Change... changes) {
        return new Diff(null, branch, "main", tip, List.of(changes), "origin/main", conflicts);
    }

    private static Diff edited(String path) { return diff("feature", "1", List.of(), change(path, FileStatus.MODIFIED)); }

    private static void whenThereIsNothingToCompare_explainsWhyAndOffersParentIfItHelps() {
        for (boolean choose : new boolean[]{true, false}) {
            // Arrange
            var git = new Git();

            // Act
            git.open(new Notice("feature has no parent branch.", choose));

            // Assert
            assert git.tab.status.getText().equals("feature has no parent branch.") : git.tab.status.getText();
            assert git.tab.choose.isVisible() == choose && (!choose || git.tab.choose.getText().equals("Select parent branch…"));
        }
    }

    private static void whenParentIsSelected_showsItsFiles() {
        // Arrange
        var git = new Git();
        git.open(new Notice("feature has no parent branch.", true));

        // Act
        git.tab.choose.doClick(0);
        git.answer(edited("a.txt"));

        // Assert
        assert git.trees.getLast().updates.equals(List.of(List.of("MODIFIED /repo/a.txt"))) : git.trees.getLast().updates;
        assert git.trees.getLast().view.getParent() == git.tab && git.tab.status.getText().equals("Parent main");
    }

    private static void whenManyFilesChange_runsOneComparison() {
        // Arrange
        var git = new Git();
        git.open(edited("a.txt"));

        // Act
        for (int i = 0; i < 50; i++) git.tab.changed();
        int during = git.comparisons;
        git.elapse();

        // Assert
        assert during == 1 && git.comparisons == 2 : "One on opening and one after the burst, got " + during + " then " + git.comparisons;
    }

    private static void whenFilesChangeDuringComparison_comparesAgainAfterwards() {
        // Arrange
        var git = new Git();
        git.tab.addNotify();

        // Act
        git.tab.changed();
        git.elapse();
        int during = git.comparisons;
        git.answer(edited("a.txt"));
        git.elapse();

        // Assert
        assert during == 1 && git.comparisons == 2 : during + " then " + git.comparisons;
    }

    private static void whenFilesChangeInHiddenTab_waitsUntilItIsShown() {
        // Arrange
        var git = new Git();
        git.open(edited("a.txt"));
        git.tab.removeNotify();

        // Act
        git.tab.changed();
        git.elapse();
        int hidden = git.comparisons;
        git.tab.addNotify();

        // Assert
        assert hidden == 1 && git.comparisons == 2 : hidden + " then " + git.comparisons;
    }

    private static void whenComparisonIsUnchanged_leavesTreeAlone() {
        // Arrange
        var git = new Git();
        git.open(edited("a.txt"));

        // Act
        git.tab.changed();
        git.elapse();
        git.answer(edited("a.txt"));

        // Assert
        assert git.trees.size() == 1 && git.trees.getFirst().updates.size() == 1 : "Rebuilt a tree that did not change";
    }

    private static void whenComparisonChanges_updatesTree() {
        record Row(String reason, Diff next, List<String> files) {}
        for (var row : List.of(
            new Row("another file", diff("feature", "1", List.of(), change("a.txt", FileStatus.MODIFIED), change("b.txt", FileStatus.MODIFIED)),
                List.of("MODIFIED /repo/a.txt", "MODIFIED /repo/b.txt")),
            new Row("same file deleted", diff("feature", "1", List.of(), change("a.txt", FileStatus.DELETED)), List.of("DELETED /repo/a.txt")),
            new Row("parent moved", diff("feature", "2", List.of(), change("a.txt", FileStatus.MODIFIED)), List.of("MODIFIED /repo/a.txt")))) {
            // Arrange
            var git = new Git();
            git.open(edited("a.txt"));

            // Act
            git.tab.changed();
            git.elapse();
            git.answer(row.next());

            // Assert
            var updates = git.trees.getFirst().updates;
            assert git.trees.size() == 1 && updates.size() == 2 && updates.getLast().equals(row.files()) : row.reason() + " " + updates;
        }
    }

    private static void whenAnotherBranchIsCheckedOut_replacesTree() {
        // Arrange
        var git = new Git();
        git.open(edited("a.txt"));

        // Act
        git.tab.changed();
        git.elapse();
        git.answer(diff("hotfix", "1", List.of(), change("a.txt", FileStatus.MODIFIED)));

        // Assert
        assert git.trees.size() == 2 && git.trees.getFirst().disposed && git.trees.getFirst().view.getParent() == null;
        assert git.trees.getLast().view.getParent() == git.tab && git.trees.getLast().updates.size() == 1;
    }

    private static void whenParentIsRemoved_releasesTree() {
        // Arrange
        var git = new Git();
        git.open(diff("feature", "1", List.of("a.txt"), change("a.txt", FileStatus.MODIFIED)));

        // Act
        git.tab.changed();
        git.elapse();
        git.answer(new Notice("Parent branch main no longer exists.", true));

        // Assert
        assert git.trees.getFirst().disposed && git.trees.getFirst().view.getParent() == null && !git.tab.conflicts.isVisible();
    }

    private static void whenMergeNeedsResolution_warnsAndNamesFiles() {
        record Row(List<String> files, String tooltip) {}
        var many = java.util.stream.IntStream.rangeClosed(1, 12).mapToObj(Integer::toString).toList();
        for (var row : List.of(
            new Row(List.of("a.txt"), "<html>Merging origin/main needs manual resolution in 1 file: a.txt</html>"),
            new Row(List.of("<img src=x>&.txt"), "<html>Merging origin/main needs manual resolution in 1 file: &lt;img src=x&gt;&amp;.txt</html>"),
            new Row(many, "<html>Merging origin/main needs manual resolution in 12 files: 1, 2, 3, 4, 5, 6, 7, 8, 9, 10…</html>"))) {
            // Arrange
            var git = new Git();

            // Act
            git.open(diff("feature", "1", row.files(), change("a.txt", FileStatus.MODIFIED)));

            // Assert
            assert git.tab.conflicts.isVisible() && git.tab.conflicts.getText().equals("Conflicts");
            assert git.tab.conflicts.getToolTipText().equals(row.tooltip()) : git.tab.conflicts.getToolTipText();
        }
    }

    private static void whenConflictsAreResolved_hidesWarning() {
        // Arrange
        var git = new Git();
        git.open(diff("feature", "1", List.of("a.txt"), change("a.txt", FileStatus.MODIFIED)));

        // Act
        git.tab.changed();
        git.elapse();
        git.answer(edited("a.txt"));

        // Assert
        assert !git.tab.conflicts.isVisible();
    }

    private static void whenGitFails_keepsLastFiles() {
        // Arrange
        var git = new Git();
        git.open(edited("a.txt"));

        // Act
        git.tab.changed();
        git.elapse();
        git.answer(new Failure("Could not compare with the parent branch: locked"));

        // Assert
        assert git.tab.status.getText().equals("Could not compare with the parent branch: locked");
        assert !git.trees.getFirst().disposed && git.trees.getFirst().view.getParent() == git.tab;
    }

    private static void whenTabClosesDuringComparison_ignoresLateResult() {
        // Arrange
        var git = new Git();
        git.tab.addNotify();
        git.tab.dispose();

        // Act
        git.answer(edited("a.txt"));

        // Assert
        assert git.trees.isEmpty() && git.comparisons == 1;
    }
}
