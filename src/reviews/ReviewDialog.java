package reviews;

import com.google.gson.JsonObject;
import com.intellij.diff.*;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.util.*;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import java.util.function.Predicate;
import javax.swing.*;
import java.awt.*;
import reviews.bitbucket.Bitbucket.FilePair;
import reviews.diff.CommentNavigation;
import reviews.diff.ReviewDiff;
import reviews.model.Change;
import reviews.model.Details;
import static reviews.model.Json.object;
import static reviews.ui.Controls.label;

final class ReviewDialog extends DialogWrapper {
    private final ReviewSession session;
    private final ReviewPanel ui;
    final Details details;
    private final DiffRequestPanel panel;
    private final JCheckBox checked = new JCheckBox("Reviewed locally");
    private final JCheckBox resolved = new JCheckBox("Show resolved");
    private final JButton showDrafts = new JButton();
    private final JButton next = new JButton("Next unreviewed");
    private final JLabel progress = label("");
    Change file;
    private FilePair pair;
    private final CommentNavigation comments;
    private JsonObject currentThread;
    private Predicate<JsonObject> scrollToAnchor;
    private final java.beans.PropertyChangeListener listener = e -> updateProgress();

    ReviewDialog(ReviewSession session, Details details) {
        super(session.project, false, IdeModalityType.MODELESS);
        this.session = session;
        ui = session.ui;
        this.details = details;
        panel = DiffManager.getInstance().createRequestPanel(session.project, getDisposable(), getWindow());
        ui.ensureFiles();
        comments = new CommentNavigation(ui.files, details.threads(), (target, thread) -> session.open.view(target, false, thread));
        resolved.setSelected(ui.discussion.resolved.isSelected());
        resolved.addActionListener(e -> display(file, pair, currentThread));
        showDrafts.addActionListener(e -> {
            doCancelAction();
            ui.tabs.setSelectedComponent(ui.drafts);
            session.window.activate(null);
        });
        checked.addActionListener(e -> ui.files.setReviewed(file, checked.isSelected()));
        next.addActionListener(e -> {
            var target = ui.files.nextAfter(file);
            if (target != null) session.open.view(target, false, null);
        });
        ui.files.addPropertyChangeListener("fileReviewed", listener);
        init();
    }

    @Override protected JComponent createCenterPanel() {
        var body = new JPanel(new BorderLayout());
        var bar = Box.createHorizontalBox();
        bar.setBorder(JBUI.Borders.empty(4, 8));
        bar.add(checked);
        bar.add(Box.createHorizontalStrut(JBUI.scale(12)));
        bar.add(resolved);
        bar.add(showDrafts);
        bar.add(Box.createHorizontalGlue());
        bar.add(comments);
        bar.add(Box.createHorizontalGlue());
        bar.add(progress);
        bar.add(Box.createHorizontalStrut(JBUI.scale(12)));
        bar.add(next);
        body.add(bar, BorderLayout.NORTH);
        body.add(panel.getComponent());
        comments.bindShortcuts(body, next);
        body.setPreferredSize(JBUI.size(1150, 730));
        return body;
    }

    @Override protected String getDimensionServiceKey() { return ReviewsWindow.PREFIX + "diff"; }
    @Override protected Action[] createActions() { return new Action[0]; }

    @Override protected void dispose() {
        ui.files.removePropertyChangeListener("fileReviewed", listener);
        session.open.diffClosed(details);
        super.dispose();
    }

    void loading(boolean preview) {
        if (preview) comments.cancelled();
        else progress.setText("Loading…");
    }

    void loadFailed(String message) {
        comments.cancelled();
        progress.setText(message);
    }

    void updateProgress() {
        showDrafts.setText("My drafts (" + session.open.drafts.size() + ")");
        checked.setSelected(ui.files.reviewed(file));
        next.setEnabled(ui.files.hasNext(file));
        progress.setText(ui.files.progress());
    }

    void jump(JsonObject thread) {
        if (!scrollToAnchor.test(object(thread, "anchor"))) {
            display(file, pair, thread);
            return;
        }
        currentThread = thread;
        comments.opened(file, thread);
        progress.setText(ui.files.progress());
    }

    void display(Change change, FilePair contents, JsonObject thread) {
        file = change;
        pair = contents;
        currentThread = thread;
        comments.opened(file, thread);
        ui.files.select(file);
        updateProgress();
        var factory = DiffContentFactory.getInstance();
        var type = FileTypeManager.getInstance().getFileTypeByFileName(file.path());
        var before = factory.create(session.project, contents.before(), type);
        var after = factory.create(session.project, contents.after(), type);
        String title = details.pull().key + (file.since().isEmpty() ? "" : "   ·   Since my last review") + "   " + file.path();
        setTitle(title);
        var request = new SimpleDiffRequest(title, before, after,
            file.oldPath() + "   " + details.from(), file.path() + "   " + details.to());
        if (thread != null) {
            var anchor = object(thread, "anchor");
            request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE,
                Pair.create(file.side(anchor), ReviewDiff.editorLine(anchor)));
        }
        scrollToAnchor = ReviewDiff.attach(request, file, ui.discussion.model, resolved.isSelected(),
            i -> ui.discussion.inlineThread(details, i), details.pull().authored ? null :
                (at, kind) -> session.open.commentAt(this, change, at, kind));
        panel.setRequest(request);
    }
}
