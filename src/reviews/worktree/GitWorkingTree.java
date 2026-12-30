package reviews.worktree;

import com.intellij.dvcs.repo.VcsRepositoryManager;
import com.intellij.dvcs.ui.CompareBranchesDiffPanel;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.vcs.*;
import com.intellij.openapi.vcs.changes.*;
import com.intellij.openapi.vcs.changes.ui.AsyncChangesBrowserBase;
import com.intellij.openapi.vcs.impl.ChangesBrowserToolWindow;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.content.ContentFactory;
import com.intellij.vcsUtil.VcsUtil;
import git4idea.*;
import git4idea.branch.*;
import git4idea.commands.*;
import git4idea.config.GitConfigUtil;
import git4idea.config.GitVcsSettings;
import git4idea.history.GitHistoryUtils;
import git4idea.repo.*;
import git4idea.util.GitLocalCommitCompareInfo;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javax.swing.*;
import reviews.worktree.Comparison.*;

// Compares the checked-out branch with branch.<name>.parent from the Git config and shows it in Rider's own diff panel.
public final class GitWorkingTree implements WorkingTreeTab.Source {
    private static final Logger LOG = Logger.getInstance(GitWorkingTree.class);
    private final Project project;
    // Depends only on commits, so edits reuse it. Only one load runs at a time.
    private volatile Merge merge;

    private record Merge(GitRepository repository, String head, String local, String remote, String ref, List<String> conflicts) {
        boolean covers(GitRepository repository, String head, String local, String remote) {
            return this.repository == repository && head.equals(this.head) && local.equals(this.local) &&
                Objects.equals(remote, this.remote);
        }
    }

    private GitWorkingTree(Project project) { this.project = project; }

    public static void addTo(Project project, ToolWindow window) {
        var tab = new WorkingTreeTab(new GitWorkingTree(project));
        var content = ContentFactory.getInstance().createContent(tab, "Working Tree", false);
        content.setCloseable(false);
        content.setDisposer(tab);
        Runnable changed = () -> ApplicationManager.getApplication().invokeLater(tab::changed);
        var events = project.getMessageBus().connect(tab);
        events.subscribe(ChangeListListener.TOPIC, new ChangeListListener() {
            @Override public void changeListUpdateDone() { changed.run(); }
        });
        events.subscribe(GitRepository.GIT_REPO_CHANGE, (GitRepositoryChangeListener) repository -> changed.run());
        events.subscribe(VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED, changed::run);
        window.getContentManager().addContent(content);
    }

    @Override public void load(Consumer<Comparison> done) {
        background(this::compare, done, error -> {
            LOG.warn("Could not compare the working tree with its parent branch", error);
            done.accept(new Failure("Could not compare with the parent branch: " + error.getMessage()));
        });
    }

    private Comparison compare() throws VcsException {
        var repository = repository();
        if (repository == null) return new Notice("This project has no Git repository.", false);
        String branch = repository.getCurrentBranchName(), head = repository.getCurrentRevision();
        if (branch == null || head == null) return new Notice("Check out a branch to compare it with its parent.", false);
        String name = GitConfigUtil.getValue(project, repository.getRoot(), key(branch));
        if (name == null || name.isBlank()) return new Notice(branch + " has no parent branch.", true);
        var branches = repository.getBranches();
        var parent = ParentBranch.find(branches, name);
        if (parent == null) return new Notice("Parent branch " + name + " no longer exists.", true);
        String tip = branches.getHash(parent).asString();
        var remote = ParentBranch.remote(branches, parent);
        var current = merge(repository, head, parent.getName(), tip, remote == null ? null : remote.getName(),
            remote == null ? null : branches.getHash(remote).asString());
        var changes = new ArrayList<>(GitBranchWorker.loadTotalDiff(repository, tip));
        addUnsaved(repository, tip, changes);
        return new Diff(repository, branch, parent.getName(), tip, changes, current.ref(), current.conflicts());
    }

    private GitRepository repository() { return GitBranchUtil.guessWidgetRepository(project, (VirtualFile) null); }

    private static String key(String branch) { return "branch." + branch + ".parent"; }

    // The server merges into the pushed parent. A local copy of it is often behind.
    private Merge merge(GitRepository repository, String head, String parent, String local, String remoteName, String remote)
            throws VcsException {
        var known = merge;
        if (known != null && known.covers(repository, head, local, remote)) return known;
        String ref = parent, commit = local;
        if (remote != null && !remote.equals(local)) {
            var base = GitHistoryUtils.getMergeBase(project, repository.getRoot(), local, remote);
            if (base != null && base.getRev().equals(local)) {
                ref = remoteName;
                commit = remote;
            }
        }
        known = new Merge(repository, head, local, remote, ref, conflicts(repository, head, commit));
        merge = known;
        return known;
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

    // Git reads the disk. A tracked file missing from its diff matches the parent there, so unsaved text is a modification.
    private void addUnsaved(GitRepository repository, String tip, List<Change> changes) {
        var documents = FileDocumentManager.getInstance();
        var unsaved = documents.getUnsavedDocuments();
        if (unsaved.length == 0) return;
        var listed = new HashSet<>(ChangesUtil.getPaths(changes));
        var revision = new GitRevisionNumber(tip);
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

    @Override public WorkingTreeTab.Tree tree(Diff diff) { return new BranchTree(diff); }

    private final class BranchTree implements WorkingTreeTab.Tree {
        private final CompareBranchesDiffPanel panel;

        BranchTree(Diff diff) {
            panel = new CompareBranchesDiffPanel(project, GitVcsSettings.getInstance(project), diff.parent(), diff.branch());
            var browser = panel.getChangesBrowser();
            browser.hideViewerBorder();
            // A refresh keeps the scroll position instead of jumping back to the selected file.
            browser.getViewer().setScrollToSelection(false);
            browser.setShowDiffActionPreview(ChangesBrowserToolWindow.createDiffPreview(project, browser, this));
            panel.setEmptyText("No differences");
        }

        @Override public JComponent component() { return panel; }

        @Override public void show(Diff diff) {
            var info = new GitLocalCommitCompareInfo(project, diff.parent());
            info.putTotalDiff(diff.repository(), diff.changes());
            panel.setCompareInfo(info);
        }

        @Override public void dispose() { ((AsyncChangesBrowserBase) panel.getChangesBrowser()).shutdown(); }
    }
}
