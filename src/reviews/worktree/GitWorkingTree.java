package reviews.worktree;

import com.intellij.dvcs.branch.DvcsCompareSettings;
import com.intellij.dvcs.ui.CompareBranchesDiffPanel;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.vcs.*;
import com.intellij.openapi.vcs.changes.*;
import com.intellij.openapi.vcs.changes.ui.AsyncChangesBrowserBase;
import com.intellij.openapi.vcs.impl.ChangesBrowserToolWindow;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.newvfs.NewVirtualFile;
import com.intellij.openapi.vfs.newvfs.RefreshQueue;
import com.intellij.vcsUtil.VcsUtil;
import git4idea.*;
import git4idea.branch.*;
import git4idea.commands.*;
import git4idea.config.GitConfigUtil;
import git4idea.history.GitHistoryUtils;
import git4idea.repo.*;
import git4idea.util.GitLocalCommitCompareInfo;
import java.awt.BorderLayout;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javax.swing.*;
import reviews.worktree.Comparison.*;

// Shows what the checked-out branch changed since branch.<name>.parent from the Git config, in Rider's own diff panel.
final class GitWorkingTree implements WorkingTreePanel.Source {
    private static final Logger LOG = Logger.getInstance(GitWorkingTree.class);
    private final Project project;
    // Depends only on commits, so edits reuse it. Only one load runs at a time.
    private volatile Merge merge;
    // The working tree and the shared Git directory, which is elsewhere for a linked worktree.
    private volatile List<VirtualFile> roots = List.of();

    private record Merge(GitRepository repository, String head, String local, String remote, String ref,
                         String base, List<String> conflicts) {
        boolean covers(GitRepository repository, String head, String local, String remote) {
            return this.repository == repository && head.equals(this.head) && local.equals(this.local) &&
                Objects.equals(remote, this.remote);
        }
    }

    GitWorkingTree(Project project) { this.project = project; }

    @Override public void load(Consumer<Comparison> done) {
        background(this::compare, done, error -> {
            LOG.warn("Could not compare the working tree with its parent branch", error);
            done.accept(new Failure("Could not compare with the parent branch: " + error.getMessage()));
        });
    }

    @Override public void sync() {
        // Rider's file watcher marks changed folders in memory. Without a mark this does no I/O.
        var changed = roots.stream().filter(it -> it instanceof NewVirtualFile file && file.isDirty()).toList();
        if (!changed.isEmpty()) RefreshQueue.getInstance().refresh(true, true, null, changed);
    }

    private Comparison compare() throws VcsException {
        var repository = repository();
        if (repository == null) return new Notice("This project has no Git repository.", false);
        var git = LocalFileSystem.getInstance().findFileByIoFile(
            repository.getRepositoryFiles().getRefsHeadsFile().getParentFile().getParentFile());
        roots = git == null ? List.of(repository.getRoot()) : List.of(repository.getRoot(), git);
        String branch = repository.getCurrentBranchName(), head = repository.getCurrentRevision();
        if (branch == null || head == null) return new Notice("Check out a branch to compare it with its parent.", false);
        String name = GitConfigUtil.getValue(project, repository.getRoot(), key(branch));
        if (name == null || name.isBlank()) return new Notice(branch + " has no parent branch.", true);
        var branches = repository.getBranches();
        var parent = ParentBranch.find(branches, name);
        if (parent == null) return new Notice("Parent branch " + name + " no longer exists.", true);
        var remote = ParentBranch.remote(branches, parent);
        var current = merge(repository, head, parent.getName(), branches.getHash(parent).asString(),
            remote == null ? null : remote.getName(), remote == null ? null : branches.getHash(remote).asString());
        var changes = new ArrayList<>(GitBranchWorker.loadTotalDiff(repository, current.base()));
        addUnsaved(repository, current.base(), changes);
        return new Diff(repository, branch, name, current.ref(), current.base(), changes, current.conflicts());
    }

    private GitRepository repository() { return GitBranchUtil.guessWidgetRepository(project, (VirtualFile) null); }

    private static String key(String branch) { return "branch." + branch + ".parent"; }

    // The server merges into the pushed parent. A local copy of it is often behind.
    private Merge merge(GitRepository repository, String head, String parent, String local, String remoteName, String remote)
            throws VcsException {
        var known = merge;
        if (known != null && known.covers(repository, head, local, remote)) return known;
        String ref = parent, commit = local;
        if (remote != null && (remote.equals(local) || local.equals(mergeBase(repository, local, remote)))) {
            ref = remoteName;
            commit = remote;
        }
        String base = mergeBase(repository, head, commit);
        if (base == null) throw new VcsException("The branch shares no commits with " + ref);
        known = new Merge(repository, head, local, remote, ref, base, conflicts(repository, head, commit));
        merge = known;
        return known;
    }

    private String mergeBase(GitRepository repository, String first, String second) throws VcsException {
        var base = GitHistoryUtils.getMergeBase(project, repository.getRoot(), first, second);
        return base == null ? null : base.getRev();
    }

    private List<String> conflicts(GitRepository repository, String head, String commit) {
        var git = new GitLineHandler(project, repository.getRoot(), GitCommand.MERGE_TREE);
        git.setSilent(true);
        git.addParameters("--write-tree", "--name-only", "--no-messages", "-z", head, commit);
        var result = Git.getInstance().runCommand(git);
        if (result.success()) return List.of();
        if (result.getExitCode() != 1) {
            // Git before 2.38 and unrelated histories. The file comparison still works.
            LOG.warn("Could not check for merge conflicts: " + result.getErrorOutputAsJoinedString());
            return List.of();
        }
        // The first entry is the merged tree, then come the conflicting files.
        var entries = result.getOutputAsJoinedString().split("\0");
        return List.of(entries).subList(1, entries.length);
    }

    // Git reads the disk. A tracked file missing from its diff matches the base there, so unsaved text is a modification.
    private void addUnsaved(GitRepository repository, String base, List<Change> changes) {
        var documents = FileDocumentManager.getInstance();
        var unsaved = documents.getUnsavedDocuments();
        if (unsaved.length == 0) return;
        var listed = new HashSet<>(ChangesUtil.getPaths(changes));
        var revision = new GitRevisionNumber(base);
        ApplicationManager.getApplication().runReadAction(() -> {
            for (var document : unsaved) {
                var file = documents.getFile(document);
                if (file == null || ChangeListManager.getInstance(project).getChange(file) == null ||
                    GitRepositoryManager.getInstance(project).getRepositoryForFileQuick(file) != repository) continue;
                var path = VcsUtil.getFilePath(file);
                if (listed.add(path)) changes.add(new Change(CurrentContentRevision.create(path),
                    GitContentRevision.createRevision(path, revision, project), FileStatus.MODIFIED));
            }
        });
    }

    @Override public void chooseParent(JComponent owner, Runnable done) {
        record Choice(GitRepository repository, String branch, List<String> names) {}
        Consumer<Exception> failed = error -> {
            LOG.warn("Could not select a parent branch", error);
            done.run();
        };
        background(() -> {
            var repository = repository();
            String branch = Objects.requireNonNull(repository.getCurrentBranchName(), "No branch is checked out");
            return new Choice(repository, branch, ParentBranch.candidates(repository.getBranches(), branch));
        }, choice -> {
            if (owner.isShowing()) JBPopupFactory.getInstance().createPopupChooserBuilder(choice.names())
                .setTitle("Parent of " + choice.branch())
                .setNamerForFiltering(name -> name)
                .setVisibleRowCount(15)
                .setItemChosenCallback(name -> background(() -> {
                    GitConfigUtil.setValue(project, choice.repository().getRoot(), key(choice.branch()), name);
                    return null;
                }, ignored -> done.run(), failed))
                .createPopup().showUnderneathOf(owner);
        }, failed);
    }

    private <T> void background(Callable<T> work, Consumer<T> done, Consumer<Exception> fail) {
        var application = ApplicationManager.getApplication();
        application.executeOnPooledThread(() -> {
            try {
                T result = work.call();
                application.invokeLater(() -> done.accept(result), project.getDisposed());
            } catch (Exception error) {
                application.invokeLater(() -> fail.accept(error), project.getDisposed());
            }
        });
    }

    @Override public WorkingTreePanel.Tree tree(Diff diff, Runnable parentChosen) {
        return new BranchTree(diff, parentChosen);
    }

    // Rider's swap setting would reverse the diffs, and the header names one direction only.
    private static final DvcsCompareSettings PARENT_FIRST = new DvcsCompareSettings() {
        @Override public boolean shouldSwapSidesInCompareBranches() { return false; }
        @Override public void setSwapSidesInCompareBranches(boolean swap) {}
    };

    private final class BranchTree implements WorkingTreePanel.Tree {
        private final CompareBranchesDiffPanel panel;

        BranchTree(Diff diff, Runnable parentChosen) {
            panel = new CompareBranchesDiffPanel(project, PARENT_FIRST, diff.ref(), diff.branch());
            // The window's header already names both branches.
            ((BorderLayout) panel.getLayout()).getLayoutComponent(BorderLayout.NORTH).setVisible(false);
            var browser = panel.getChangesBrowser();
            browser.hideViewerBorder();
            // A refresh keeps the scroll position instead of jumping back to the selected file.
            browser.getViewer().setScrollToSelection(false);
            browser.setShowDiffActionPreview(ChangesBrowserToolWindow.createDiffPreview(project, browser, this));
            // The toolbar owns the popup because a narrow window moves the button into a menu that closes on click.
            browser.addToolbarAction(DumbAwareAction.create("Change Parent Branch…", AllIcons.Vcs.Branch,
                e -> chooseParent(browser.getToolbar().getComponent(), parentChosen)));
            panel.setEmptyText("No differences");
        }

        @Override public JComponent component() { return panel; }

        @Override public void show(Diff diff) {
            // "Get from Branch" restores the content shown in the diff, not the parent's latest.
            var info = new GitLocalCommitCompareInfo(project, diff.base());
            info.putTotalDiff(diff.repository(), diff.changes());
            panel.setCompareInfo(info);
        }

        @Override public void dispose() { ((AsyncChangesBrowserBase) panel.getChangesBrowser()).shutdown(); }
    }
}
