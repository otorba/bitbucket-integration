package reviews.worktree;

import git4idea.GitBranch;
import git4idea.GitRemoteBranch;
import git4idea.branch.GitBranchesCollection;
import java.util.*;
import java.util.stream.Stream;

// Finds the branch that branch.<name>.parent refers to.
final class ParentBranch {
    // The config can name a branch that was never checked out here, such as release/1.0 for origin/release/1.0.
    static GitBranch find(GitBranchesCollection branches, String name) {
        var branch = branches.findBranchByName(name);
        return branch != null ? branch : pushed(branches, name);
    }

    // The server copy of a local parent, if any.
    static GitRemoteBranch remote(GitBranchesCollection branches, GitBranch parent) {
        return parent.isRemote() ? null : pushed(branches, parent.getName());
    }

    private static GitRemoteBranch pushed(GitBranchesCollection branches, String name) {
        for (var branch : branches.getRemoteBranches()) {
            if (branch.getNameForRemoteOperations().equals(name)) return branch;
        }
        return null;
    }

    // Local branches first, without the one being compared.
    static List<String> candidates(GitBranchesCollection branches, String current) {
        return Stream.concat(
            branches.getLocalBranches().stream().map(GitBranch::getName).filter(name -> !name.equals(current)).sorted(),
            branches.getRemoteBranches().stream().map(GitBranch::getName).sorted()).toList();
    }
}
