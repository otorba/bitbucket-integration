package reviews;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import com.intellij.diff.util.Side;
import static reviews.SwingFixture.*;

final class DiscussionJumpChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var child = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
            String message = review.discussion().messages[0];
            assert message.contains("👍 2") && message.contains("❤️ 1") && message.contains("🤖")
                && !message.contains("<img") && !message.contains("invalid.example") : message;
            var requests = new ArrayList<Integer>();
            var actions = new ArrayList<String>();
            var owner = new ReviewPanel[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {
                    assert thread == (action.equals("react") ? child : parent);
                    actions.add(action);
                }, () -> {});
                panel.authored(Map.of(p.key, p), false);
                panel.openAuthor(p.key);
                panel.addPropertyChangeListener("loadTab", e -> requests.add((Integer) e.getNewValue()));
                panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
                assert requests.isEmpty() && panel.full.files() == null;
                int before = site.calls.size();
                var tip = hover(panel.discussion.conversation, "toggle/0");
                assert tip != null && tip.contains("Bob &lt;img src=x&gt;") && tip.contains("ALICE (you)")
                    && tip.contains("Click to remove") : tip;
                assert hover(panel.discussion.conversation, "react/0/0") == null;
                assert !message.contains("toggle/3") && !message.contains("ALICE");
                assert site.calls.size() == before && actions.isEmpty() && requests.isEmpty();
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "react/0/0"));
                assert actions.equals(List.of("react")) && requests.isEmpty();
                actions.clear();
                var jump = link(panel.discussion.conversation, "diff/0");
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                assert requests.equals(List.of(1)) && actions.isEmpty() : "Repeated click restarted the load";
            });
            int start = site.calls.size();
            var changes = client.authorTab(review.data(), requests.removeFirst());
            assert site.calls.size() == start + 2 && site.calls.getLast().contains("/changes?") && changes.commits() == null;
            var panel = owner[0];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.authorTab(changes);
                assert actions.equals(List.of("diff")) && panel.tabs.getSelectedIndex() == 2;
                var anchor = Pull.object(parent, "anchor");
                var target = panel.fileForAnchor(anchor);
                assert target == changes.files().get(1) && Pull.number(anchor, "line") == 2;
                assert ReviewDiff.side(target, anchor) == com.intellij.diff.util.Side.RIGHT;
                var old = JsonParser.parseString("""
                    {"path":"old.md","fileType":"FROM","line":1}
                    """).getAsJsonObject();
                assert panel.fileForAnchor(old) == changes.files().getFirst();
                old.addProperty("orphaned", true);
                assert panel.fileForAnchor(old) == null;
                assert panel.tabs.indexOfTab("Changes (3)") == 1;
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                assert actions.equals(List.of("diff", "diff")) && requests.isEmpty();
                var inline = (javax.swing.JScrollPane) panel.discussion.inlineThread(changes, 0);
                var reader = (javax.swing.JEditorPane) inline.getViewport().getView();
                var tip = hover(reader, "toggle/1");
                assert tip != null && tip.contains("bob") && tip.contains("Click to add") : tip;
                var toggles = new ArrayList<Object>();
                panel.addPropertyChangeListener("toggleReaction", e -> toggles.add(e.getNewValue()));
                reader.fireHyperlinkUpdate(link(reader, "toggle/1"));
                assert toggles.size() == 1 && actions.size() == 2 : "One click should toggle without a picker";
                assert !reader.getText().contains("Show in diff") && !reader.getText().contains("Resolve");
                assert !reader.getText().contains(":sparkles:") && review.discussion().messages[0].contains("✨")
                    : "Inline comment displayed literal :sparkles: instead of ✨";
                reader.fireHyperlinkUpdate(link(reader, "react/0/0"));
                assert actions.removeLast().equals("react");
                reader.fireHyperlinkUpdate(link(reader, "reply/0"));
                assert actions.equals(List.of("diff", "diff", "reply"));
                panel.queue.clearSelection();
                panel.openAuthor(p.key);
                panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
                reader.fireHyperlinkUpdate(link(reader, "reply/0"));
                reader.fireHyperlinkUpdate(link(reader, "react/0/0"));
                reader.fireHyperlinkUpdate(link(reader, "toggle/0"));
                assert toggles.size() == 1 : "Stale diff toggled a reaction";
                var jump = link(panel.discussion.conversation, "diff/0");
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                panel.showError(new IOException("Temporary failure"));
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                assert requests.equals(List.of(1, 1)) : "Failed jump blocked retry";
                panel.tabs.setSelectedIndex(0);
                panel.authorTab(changes);
                assert actions.size() == 3 : "Stale reply or abandoned jump reached another view";
            });
        }
    }
}
