package reviews;

import java.util.*;
import static reviews.SwingFixture.*;

final class ReactionsChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var owner = new ReviewPanel[1];
            var readers = new ArrayList<javax.swing.JEditorPane>();
            var toggles = new ArrayList<Presentation.Reaction>();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {
                    throw new AssertionError("Unexpected " + action);
                }, () -> {});
                panel.authored(Map.of(p.key, p), false);
                panel.openAuthor(p.key);
                panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
                panel.addPropertyChangeListener("toggleReaction", e -> toggles.add((Presentation.Reaction) e.getNewValue()));
                readers.add(panel.discussion.conversation);
                var inline = (javax.swing.JScrollPane) panel.discussion.inlineThread(review.data(), 0);
                readers.add((javax.swing.JEditorPane) inline.getViewport().getView());
            });
            int before = site.calls.size();
            for (int step = 0; step < 3; step++) {
                var source = readers.get(step % 2);
                String href = step == 2 ? "toggle/2" : "toggle/0";
                javax.swing.SwingUtilities.invokeAndWait(() -> source.fireHyperlinkUpdate(link(source, href)));
                assert toggles.size() == 1;
                var reaction = toggles.removeFirst();
                int mine = reaction.toggle(client, p);
                assert site.calls.size() == before + 3 && site.writes.size() == step + 1;
                before = site.calls.size();
                assert site.calls.getLast().startsWith(step == 1 ? "PUT " : "DELETE ") && site.calls.getLast().endsWith(
                    "/comments/18/reactions/" + (step == 2 ? "rocket" : "thumbsup")) : site.calls.getLast();
                String label = step == 0 ? "👍 1" : "👍 2";
                boolean last = step == 2;
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    owner[0].discussion.reacted(reaction, mine);
                    var message = review.discussion().messages[0];
                    assert message.contains(label) && message.contains("toggle/2") != last : message;
                    for (var reader : readers) {
                        var doc = reader.getDocument();
                        try {
                            String text = doc.getText(0, doc.getLength());
                            assert text.contains(label) && text.contains("🚀") != last : text;
                        } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
                        hover(reader, "react/0/0");
                        var tip = hover(reader, "toggle/0");
                        assert tip != null && tip.contains("(you)") == label.endsWith("2") : tip;
                    }
                });
            }
            assert client.cached(p) == null && site.calls.size() == before;
        }
    }
}
