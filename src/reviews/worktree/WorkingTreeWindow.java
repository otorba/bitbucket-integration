package reviews.worktree;

import com.intellij.dvcs.repo.VcsRepositoryManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.*;
import com.intellij.openapi.vcs.changes.ChangeListListener;
import com.intellij.openapi.wm.*;
import com.intellij.ui.content.ContentFactory;
import git4idea.repo.*;
import org.jetbrains.annotations.NotNull;

// A tool window of its own. Rider creates the content when it is first opened.
public final class WorkingTreeWindow implements ToolWindowFactory, DumbAware {
    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow window) {
        var panel = new WorkingTreePanel(new GitWorkingTree(project));
        var content = ContentFactory.getInstance().createContent(panel, "", false);
        content.setDisposer(panel);
        Runnable changed = () -> ApplicationManager.getApplication().invokeLater(panel::changed);
        var events = project.getMessageBus().connect(panel);
        events.subscribe(ChangeListListener.TOPIC, new ChangeListListener() {
            @Override public void changeListUpdateDone() { changed.run(); }
        });
        events.subscribe(GitRepository.GIT_REPO_CHANGE, (GitRepositoryChangeListener) repository -> changed.run());
        events.subscribe(VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED, changed::run);
        window.getContentManager().addContent(content);
    }
}
