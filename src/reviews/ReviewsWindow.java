package reviews;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.project.*;
import com.intellij.openapi.wm.*;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;
import javax.swing.*;
import java.awt.*;
import reviews.queue.AuthorBadge;

public final class ReviewsWindow implements ToolWindowFactory, DumbAware {
    static final String PREFIX = "dev.otorba.bitbucket.reviews.";
    static final String BADGE = PREFIX + "authorBadge";
    static final AuthorBadge badge = new AuthorBadge();

    @Override public void init(@NotNull ToolWindow window) {
        badge.attach(window);
        updateBadge(false);
    }

    static void updateBadge(boolean reconnect) {
        var prefs = PropertiesComponent.getInstance();
        badge.watch(prefs.getBoolean(BADGE, true) ? prefs.getValue(PREFIX + "host", "") : "", reconnect);
    }

    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow window) {
        var session = new ReviewSession(project, window);
        var comments = new JButton();
        badge.bind(window, comments, session::openAuthor, session::visibleAuthorUpdate);
        session.ui.add(comments, BorderLayout.NORTH);
        var content = ContentFactory.getInstance().createContent(session.ui, "", false);
        content.setDisposer(session);
        window.getContentManager().addContent(content);
        session.start();
    }
}
