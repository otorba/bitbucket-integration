package reviews.worktree;

import com.intellij.vcs.log.impl.HashImpl;
import com.intellij.vcs.log.Hash;
import git4idea.*;
import git4idea.branch.GitBranchesCollection;
import git4idea.repo.GitRemote;
import java.util.*;

public final class ParentBranchChecks {
    private static final Hash COMMIT = HashImpl.build("a".repeat(40));
    private static final GitRemote ORIGIN = new GitRemote("origin", List.of(), List.of(), List.of(), List.of());

    public static void run() {
        whenConfigNamesParent_findsLocalBranchBeforeServerCopy();
        whenParentIsLocal_findsItsServerCopy();
        whenSelectingParent_listsLocalBranchesFirstWithoutCurrent();
    }

    private static GitBranchesCollection branches(List<String> local, List<String> pushed) {
        var locals = new LinkedHashMap<GitLocalBranch, Hash>();
        for (String name : local) locals.put(new GitLocalBranch(name), COMMIT);
        var remotes = new LinkedHashMap<GitRemoteBranch, Hash>();
        for (String name : pushed) remotes.put(new GitStandardRemoteBranch(ORIGIN, name), COMMIT);
        return new GitBranchesCollection(locals, remotes, List.of());
    }

    private static void whenConfigNamesParent_findsLocalBranchBeforeServerCopy() {
        record Row(String configured, String expected) {}
        for (var row : List.of(new Row("main", "main"), new Row("origin/main", "origin/main"),
            new Row("release/1.0", "origin/release/1.0"), new Row("release/0.9", null))) {
            // Arrange
            var branches = branches(List.of("feature", "main"), List.of("main", "release/1.0"));

            // Act
            var parent = ParentBranch.find(branches, row.configured());

            // Assert
            assert Objects.equals(parent == null ? null : parent.getName(), row.expected()) : row + " found " + parent;
        }
    }

    private static void whenParentIsLocal_findsItsServerCopy() {
        record Row(String parent, String expected) {}
        for (var row : List.of(new Row("main", "origin/main"), new Row("feature", null), new Row("origin/main", null))) {
            // Arrange
            var branches = branches(List.of("feature", "main"), List.of("main"));
            var parent = branches.findBranchByName(row.parent());

            // Act
            var remote = ParentBranch.remote(branches, parent);

            // Assert
            assert Objects.equals(remote == null ? null : remote.getName(), row.expected()) : row + " found " + remote;
        }
    }

    private static void whenSelectingParent_listsLocalBranchesFirstWithoutCurrent() {
        // Arrange
        var branches = branches(List.of("release/1.0", "feature", "main"), List.of("main", "feature"));

        // Act
        var names = ParentBranch.candidates(branches, "feature");

        // Assert
        assert names.equals(List.of("main", "release/1.0", "origin/feature", "origin/main")) : names;
    }
}
