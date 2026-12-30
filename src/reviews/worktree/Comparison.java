package reviews.worktree;

import com.intellij.dvcs.repo.Repository;
import com.intellij.openapi.vcs.changes.Change;
import java.util.Iterator;
import java.util.List;

// One answer to "how does the working tree differ from the parent branch".
sealed interface Comparison {
    // There is nothing to compare with. The user can fix it by selecting a parent when choose is set.
    record Notice(String text, boolean choose) implements Comparison {}

    // Git failed. The previous result is still the best one available.
    record Failure(String text) implements Comparison {}

    // Tip is the parent's commit. Conflicts are the files that need a manual merge with mergeRef, which can be ahead of parent.
    record Diff(Repository repository, String branch, String parent, String tip, List<Change> changes,
                String mergeRef, List<String> conflicts) implements Comparison {
        boolean sameBranches(Diff other) {
            return repository == other.repository && branch.equals(other.branch) && parent.equals(other.parent);
        }

        // Change compares paths only, so an edited file that becomes a deletion needs the status as well.
        boolean sameFiles(Diff other) {
            if (!tip.equals(other.tip) || !changes.equals(other.changes)) return false;
            Iterator<Change> others = other.changes.iterator();
            for (var change : changes) {
                if (!change.getFileStatus().equals(others.next().getFileStatus())) return false;
            }
            return true;
        }
    }
}
