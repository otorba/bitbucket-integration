package reviews.discussion;

import com.google.gson.JsonObject;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.html.HTMLDocument;
import java.awt.*;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.*;
import reviews.model.Details;
import reviews.ui.Controls;
import static reviews.discussion.Discussion.*;

// One discussion model backs the tab and the current diff's inline readers.
public final class DiscussionView {
    public final JEditorPane conversation = Controls.reader();
    public final JCheckBox resolved = new JCheckBox("Show resolved");
    private final Map<Integer, WeakReference<JEditorPane>> inlineReaders = new HashMap<>();
    private final Supplier<Details> selection;
    private final BiConsumer<String, JsonObject> onThread;
    private final Consumer<Reaction> toggle;
    public Discussion model;
    public boolean pending;

    public DiscussionView(Supplier<Details> selection, BiConsumer<String, JsonObject> onThread, Consumer<Reaction> toggle) {
        this.selection = selection;
        this.onThread = onThread;
        this.toggle = toggle;
        bindThreadLinks(conversation, null);
    }

    public void display(Discussion next) {
        if (model != next) inlineReaders.clear();
        model = next;
        pending = next != null;
        conversation.setToolTipText(null);
        if (pending) resolved.setText("Show resolved (" + next.closed + ")");
        else if (conversation.getDocument().getLength() > 0)
            conversation.setDocument(conversation.getEditorKit().createDefaultDocument());
    }

    public int visibleCount() {
        return model.messages.length - (resolved.isSelected() ? 0 : model.closed);
    }

    public void showThreads(Details selected) {
        var body = new StringJoiner("<hr>", "<html><body>", "</body></html>");
        pending = false;
        for (int i = 0; i < model.messages.length; i++) {
            if (!resolved.isSelected() && settled(selected.threads().get(i))) continue;
            body.add(threadHtml(selected.threads().get(i), i, model.messages[i], false, selected.pull().authored));
        }
        if (visibleCount() == 0) body.add(model.messages.length == 0 ? "No discussion yet" : "All threads resolved");
        conversation.setToolTipText(null);
        conversation.setDocument(conversation.getEditorKit().createDefaultDocument());
        conversation.setText(body.toString());
        conversation.setCaretPosition(0);
    }

    private void bindThreadLinks(JEditorPane pane, Details owner) {
        pane.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
                pane.setToolTipText(null);
                return;
            }
            var selected = selection.get();
            if (selected == null ||
                (owner != null && owner != selected) || e.getSourceElement().getDocument() != pane.getDocument()) return;
            if (e.getDescription().startsWith("toggle/")) {
                var reaction = model.reactions.get(Integer.parseInt(e.getDescription(), 7, e.getDescription().length(), 10));
                if (reaction.users().isEmpty()) return;
                if (e.getEventType() == HyperlinkEvent.EventType.ENTERED)
                    pane.setToolTipText(Reaction.tooltip(reaction.users(), selected.pull().me, null));
                else toggle.accept(reaction);
                return;
            }
            if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) return;
            String[] link = e.getDescription().split("/");
            var thread = selected.threads().get(Integer.parseInt(link[1]));
            for (int i = 2; i < link.length; i++)
                thread = thread.getAsJsonArray("comments").get(Integer.parseInt(link[i])).getAsJsonObject();
            onThread.accept(link[0], thread);
        });
    }

    public void reacted(Reaction reaction, int mine) {
        var old = reaction.html();
        reaction.apply(selection.get().pull().me, mine);
        int root = reaction.root();
        model.messages[root] = model.messages[root].replace(old, reaction.html());
        if (!pending) updateReaction(conversation, reaction);
        var ref = inlineReaders.get(root);
        var reader = ref == null ? null : ref.get();
        if (reader != null) updateReaction(reader, reaction);
    }

    private static void updateReaction(JEditorPane pane, Reaction reaction) {
        var doc = (HTMLDocument) pane.getDocument();
        var link = doc.getElement("reaction-" + reaction.index());
        if (link == null) return; // Resolved threads may be hidden.
        pane.setToolTipText(null);
        try {
            int start = link.getStartOffset();
            doc.replace(start, link.getEndOffset() - start, reaction.label(), link.getAttributes());
        } catch (javax.swing.text.BadLocationException e) { throw new IllegalStateException(e); }
    }

    public JComponent inlineThread(Details d, int index) {
        var pane = Controls.reader();
        pane.setText("<html><body>" + threadHtml(d.threads().get(index), index, model.messages[index], true, d.pull().authored) + "</body></html>");
        pane.setCaretPosition(0);
        bindThreadLinks(pane, d);
        inlineReaders.put(index, new WeakReference<>(pane));
        var scroll = new JBScrollPane(pane);
        scroll.setBorder(BorderFactory.createCompoundBorder(JBUI.Borders.empty(4, 8),
            BorderFactory.createMatteBorder(0, JBUI.scale(3), 0, 0, Controls.ACCENT)));
        pane.setSize(JBUI.scale(480), Short.MAX_VALUE);
        scroll.setPreferredSize(new Dimension(JBUI.scale(500), Math.min(JBUI.scale(200), pane.getPreferredSize().height + JBUI.scale(14))));
        return scroll;
    }
}
