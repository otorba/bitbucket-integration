package reviews;

import com.google.gson.JsonObject;
import java.util.concurrent.Callable;
import javax.swing.*;
import reviews.discussion.Emoji;
import reviews.discussion.EmojiPicker;
import reviews.discussion.Reaction;
import reviews.drafts.CommentForm;
import reviews.drafts.Drafts;
import reviews.model.Change;
import reviews.model.Pull;
import static reviews.bitbucket.Bitbucket.commentBody;
import static reviews.model.Json.str;
import static reviews.ui.Controls.label;

// Votes, comments, reactions and drafts for the open review. Runs on the Swing thread.
final class ReviewActions {
    private final ReviewSession session;
    private final OpenReview open;
    private final ReviewPanel ui;

    ReviewActions(ReviewSession session) {
        this.session = session;
        open = session.open;
        ui = open.ui;
        ui.header.approve.addActionListener(e -> vote(ui.header.approve.getText(), ui.selected.pull().approved ? "UNAPPROVED" : "APPROVED"));
        ui.header.needs.addActionListener(e -> vote(ui.header.needs.getText(),
            "NEEDS_WORK".equals(ui.selected.pull().status) ? "UNAPPROVED" : "NEEDS_WORK"));
        ui.drafts.submit.addActionListener(e -> submitReview());
        ui.drafts.add.addActionListener(e -> ui.header.comment.doClick());
        ui.drafts.edit.addActionListener(e -> compose(null, null, 0, "", ui.drafts.list.getSelectedValue()));
        ui.drafts.discard.addActionListener(e -> {
            if (session.busy) return;
            int index = ui.drafts.list.getSelectedIndex();
            var store = open.drafts;
            if (JOptionPane.showConfirmDialog(ui, label("Discard local draft for " + ui.drafts.list.getSelectedValue().target() + "?"),
                    "Discard draft", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION && store == open.drafts)
                changeDrafts(() -> store.remove(index));
        });
        ui.header.comment.addActionListener(e -> compose(null, null, 0, ""));
        ui.inline.addActionListener(e -> compose(null, ui.files.selectedFile(), 0, ""));
    }

    void toggleReaction(Reaction reaction) {
        if (session.busy) return;
        var discussion = ui.discussion.model;
        var pull = ui.selected.pull();
        var client = session.api;
        session.beginRequest();
        ui.status.setText("Updating reaction…");
        session.background(() -> client.toggle(pull, reaction), mine -> {
            session.busy = false;
            if (discussion != ui.discussion.model) return;
            ui.discussion.reacted(reaction, mine);
            ui.status.setText(session.notice);
        }, error -> {
            session.busy = false;
            if (discussion != ui.discussion.model) return;
            ui.showError(error);
            session.refresh(ui.status.getText());
        });
    }

    void onThread(String action, JsonObject thread) {
        if ("reply".equals(action)) compose(thread, null, 0, "");
        else if ("react".equals(action)) {
            var current = ui.selected;
            var p = current.pull();
            var picker = new EmojiPicker(thread, p.me);
            picker.choose(open.owner(), "Reactions to comment #" + str(thread, "id"));
            if (picker.code == null || current != ui.selected) return;
            String code = picker.code;
            boolean remove = picker.remove;
            String operation = (remove ? "Remove " : "Add ") + Emoji.glyph(code)
                + (remove ? " from" : " to") + " comment #" + str(thread, "id");
            if (confirm(operation, p) && current == ui.selected)
                submit(() -> { session.api.react(p, thread, code, remove); return null; });
        } else if ("resolve".equals(action)) {
            var p = ui.selected.pull();
            if (confirm("Resolve thread #" + str(thread, "id"), p))
                submit(() -> { session.api.resolve(p, thread); return null; });
        }
    }

    private void vote(String action, String status) {
        var p = ui.selected.pull();
        if (confirm(action, p)) submit(() -> { session.api.vote(p, status); return null; });
    }

    private boolean confirm(String operation, Pull p) {
        if (session.busy) { ui.status.setText("Wait for the current request to finish."); return false; }
        return JOptionPane.showConfirmDialog(open.owner(), new Object[]{label(p.key + "   " + p.title),
            label(p.source + " → " + p.target), label(p.head), label(operation + " as " + p.me + "?")},
            "Confirm Bitbucket action", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private void changeDrafts(Runnable edit) {
        try {
            edit.run();
            ui.showDrafts(open.drafts);
            if (open.diff != null) open.diff.updateProgress();
        } catch (IllegalStateException ex) {
            JOptionPane.showMessageDialog(open.owner(), label(ex.getMessage()), "Drafts", JOptionPane.WARNING_MESSAGE);
        }
    }

    void compose(JsonObject parent, Change file, int line, String type) {
        compose(parent, file, line, type, null);
    }

    private void compose(JsonObject parent, Change file, int line, String type, Drafts.Entry existing) {
        if (session.busy) { ui.status.setText("Wait for the current request to finish."); return; }
        var p = ui.selected.pull();
        int index = existing == null ? -1 : ui.drafts.list.getSelectedIndex(), previous = open.selection;
        var form = CommentForm.ask(open.owner(), p, session.host, parent, file, line, type, existing,
            existing == null ? "" : open.drafts.warning(existing));
        if (form == null) return;
        if (previous != open.selection || session.busy) { ui.status.setText("Review changed. Comment was not posted."); return; }
        if (existing != null) changeDrafts(() -> open.drafts.edit(index, form.text(), form.task()));
        else if (form.post()) submit(() -> {
            session.api.comment(p, form.text(), form.task(), parent, file, form.line(), form.type());
            return null;
        });
        else changeDrafts(() -> open.drafts.add(commentBody(form.text(), form.task(), parent, file, form.line(), form.type())));
    }

    private void submitReview() {
        if (session.busy) return;
        var store = open.drafts;
        var p = ui.selected.pull();
        int count = store.size();
        var preview = new JTextArea(store.preview(), 14, 62);
        preview.setLineWrap(true);
        preview.setWrapStyleWord(true);
        preview.setEditable(false);
        preview.setCaretPosition(0);
        var form = new Object[]{label(p.key + "   " + p.title), label(p.source + " → " + p.target), label(p.head),
            new JScrollPane(preview), label("Posting as " + p.me + " on " + session.host),
            "Comments post one at a time. Submission stops on the first failure. Your vote stays unchanged."};
        var choices = new Object[]{"Post " + count + (count == 1 ? " comment" : " comments"), "Cancel"};
        if (JOptionPane.showOptionDialog(open.owner(), form, "Submit review", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, choices, choices[1]) != 0 || session.busy || open.drafts != store) return;
        session.beginRequest();
        ui.drafts.submit.setEnabled(false);
        ui.status.setText("Submitting comments…");
        session.background(() -> { store.submit(session.api); return null; }, ignored -> {
            session.busy = false;
            if (open.drafts == store) ui.showDrafts(store);
            session.refresh();
        }, error -> {
            session.busy = false;
            if (open.drafts == store) ui.showDrafts(store);
            ui.showError(error);
            session.refresh("Submission stopped. " + store.size() + " drafts retained. " + ui.status.getText());
        });
    }

    private void submit(Callable<Void> operation) {
        if (session.busy) return;
        session.beginRequest();
        ui.status.setText("Sending review to Bitbucket…");
        session.background(operation, ignored -> { session.busy = false; session.refresh(); }, error -> {
            session.failed(error);
            session.refresh(ui.status.getText());
        });
    }
}
