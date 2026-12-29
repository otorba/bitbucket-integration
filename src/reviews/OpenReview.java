package reviews;

import com.google.gson.JsonObject;
import com.intellij.ide.util.PropertiesComponent;
import javax.swing.*;
import java.awt.*;
import java.util.concurrent.Future;
import reviews.discussion.Markdown;
import reviews.drafts.Drafts;
import reviews.model.Change;
import reviews.model.Details;
import reviews.model.Pull;
import reviews.ui.Controls;
import static reviews.bitbucket.Bitbucket.*;
import static reviews.model.Json.object;

// The selected review. Loads its details, comparison and files, and owns its diff window and drafts.
final class OpenReview {
    private final ReviewSession session;
    private final PropertiesComponent prefs = PropertiesComponent.getInstance();
    final ReviewPanel ui = new ReviewPanel(this::select, this::threadAction, this::changeComparison);
    int selection, fileRequest;
    ReviewDialog diff;
    Drafts drafts;
    // Details, range and file loads replace one another. Writes and queue counts run independently.
    private Future<?> loading;

    OpenReview(ReviewSession session) {
        this.session = session;
        ui.addPropertyChangeListener("loadTab", event -> loadAuthorTab((int) event.getNewValue()));
        ui.preview.addActionListener(e -> view(ui.files.selectedFile(), true, null));
        ui.files.addPropertyChangeListener("fileReviewed", e -> {
            var d = ui.selected;
            ui.files.save(prefs, progressKey(d.pull(), d != ui.full), d);
        });
        ui.diff.addActionListener(e -> view(ui.files.selectedFile(), false, null));
    }

    // Parent for dialogs. The diff window is in front while it is open.
    Component owner() { return diff == null ? ui : diff.getContentPane(); }

    boolean idle() { return diff == null && (loading == null || loading.isDone()); }

    void closeDiff() {
        if (diff != null) diff.doCancelAction();
    }

    private String progressKey(Pull p, boolean range) {
        return session.scope + (range ? "rangeFiles." : "files.") + p.key;
    }

    private void cancelLoad() {
        if (loading != null) loading.cancel(true);
        loading = null;
    }

    private void changeComparison() {
        closeDiff();
        int ticket = ++selection;
        var full = ui.full;
        cancelLoad();
        if (!ui.since.isSelected()) {
            ui.comparison(full, prefs.getList(progressKey(full.pull(), false)));
            ui.status.setText(session.notice);
            return;
        }
        var client = session.api;
        var cached = client.cachedRange(full);
        if (cached != null) {
            ui.comparison(cached, prefs.getList(progressKey(full.pull(), true)));
            ui.status.setText(session.notice);
            return;
        }
        loading = session.background(() -> client.sinceReview(full, count -> session.onUi(() -> {
            if (ticket == selection) ui.loadingChanges(count);
        })), result -> {
            if (ticket != selection) return;
            fileRequest++;
            ui.comparison(result, prefs.getList(progressKey(full.pull(), true)));
            ui.status.setText(session.notice);
        }, error -> {
            if (ticket != selection) return;
            ui.comparison(full, prefs.getList(progressKey(full.pull(), false)));
            ui.showError(error);
        });
    }

    private void threadAction(String action, JsonObject thread) {
        if (!"diff".equals(action)) {
            session.actions.onThread(action, thread);
            return;
        }
        if (ui.since.isSelected() && ui.selected == ui.full) return;
        var file = ui.fileForAnchor(object(thread, "anchor"));
        if (file == null) ui.status.setText("This thread refers to a file outside the current changes.");
        else view(file, false, thread);
    }

    private void select(Pull p) {
        drafts = null;
        int ticket = ++selection;
        closeDiff();
        cancelLoad();
        if (p == null) {
            ui.status.setText(session.notice);
            return;
        }
        var client = session.api;
        var cached = client.cached(p);
        boolean fresh = cached != null && client.fresh(cached, p);
        if (cached != null && (!p.authored || fresh)) {
            display(cached);
            if (fresh) return;
        }
        ui.status.setText((cached == null ? "Loading " : "Refreshing ") + p.key + "…");
        int tab = ui.tabs.getSelectedIndex(), request = fileRequest;
        boolean navigating = cached == null && EventQueue.getCurrentEvent() instanceof java.awt.event.KeyEvent;
        loading = session.background(() -> {
            if (navigating) Thread.sleep(80);
            return client.overview(p, tab);
        }, result -> {
            if (selection == ticket && request == fileRequest) display(result);
        }, error -> {
            if (selection != ticket || request != fileRequest) return;
            ui.loadFailed(error, session.busy ? null : () -> session.refresh("", ticket));
        });
    }

    private void loadAuthorTab(int tab) {
        closeDiff();
        cancelLoad();
        var client = session.api;
        var current = ui.full;
        int request = ++fileRequest, ticket = selection;
        ui.status.setText(tab == 1 ? "Loading changes…" : "Loading commits…");
        loading = session.background(() -> client.authorTab(current, tab), result -> {
            if (ticket != selection || request != fileRequest) return;
            ui.status.setText(session.notice);
            ui.authorTab(result);
        }, error -> {
            if (ticket != selection || request != fileRequest) return;
            if (error instanceof ReviewChanged) ui.loadFailed(error, session.busy ? null : () -> session.refresh("", ticket));
            else ui.showError(error);
        });
    }

    private void display(Overview result) {
        var p = result.data().pull();
        drafts = new Drafts(prefs, session.scope, p);
        var initial = ui.initial(session.api, result.data());
        ui.status.setText(session.notice);
        ui.details(result.data(), initial, result.html(), result.discussion(),
            prefs.getList(progressKey(p, initial != result.data())));
        ui.showDrafts(drafts);
        session.readAuthor();
    }

    void view(Change file, boolean preview, JsonObject thread) {
        int ticket = selection, requestId = ++fileRequest;
        var details = ui.selected;
        var client = session.api;
        record Content(FilePair pair, String html) {}
        cancelLoad();
        if (diff != null && thread != null && diff.file == file) {
            diff.jump(thread);
            diff.getWindow().toFront();
            ui.status.setText(session.notice);
            return;
        }
        ui.status.setText("Loading " + file.path() + "…");
        if (diff != null) diff.loading(preview);
        loading = session.background(() -> preview ? new Content(null, Markdown.markdown(client.preview(details, file)))
                : new Content(client.file(details, file), ""), result -> {
            if (ticket != selection || requestId != fileRequest) return;
            ui.status.setText(session.notice);
            if (preview) {
                var pane = Controls.reader();
                pane.setText(result.html);
                pane.setCaretPosition(0);
                var scroll = new JScrollPane(pane);
                scroll.setPreferredSize(new Dimension(820, 560));
                Object[] choices = details.pull().authored ? new Object[]{"Close", "Open diff"}
                    : new Object[]{"Close", "Comment…", "Open diff"};
                int choice = JOptionPane.showOptionDialog(ui, scroll, file.path(), JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
                if (ticket != selection || requestId != fileRequest) return;
                if (choice == choices.length - 1) view(file, false, null);
                else if (choice == 1) session.actions.compose(null, file, 0, "");
            } else {
                if (diff == null) {
                    diff = new ReviewDialog(session, details);
                    diff.display(file, result.pair, thread);
                    diff.show();
                } else {
                    diff.display(file, result.pair, thread);
                    diff.getWindow().toFront();
                }
            }
        }, error -> {
            if (ticket == selection && requestId == fileRequest) {
                ui.showError(error);
                if (diff != null) diff.loadFailed(ui.status.getText());
            }
        });
    }

    void diffClosed(Details details) {
        diff = null;
        cancelLoad();
        fileRequest++;
        if (details == ui.selected && !session.busy) ui.status.setText(session.notice);
    }

    void commentAt(ReviewDialog source, Change change, int line, String kind) {
        if (diff == source && source.details == ui.selected && source.file == change)
            session.actions.compose(null, change, line, kind);
    }
}
