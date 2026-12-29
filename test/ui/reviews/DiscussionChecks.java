package reviews;

import java.util.*;
import static reviews.SwingFixture.*;

final class DiscussionChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> threadActions(d));
    }

    private static void threadActions(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        var store = new Drafts(new com.intellij.ide.util.AppPropertyService(), "server/alice/", review.p);
        store.add(Bitbucket.commentBody("Updated", false, null, null, 0, ""));
        panel.showDrafts(store);
        var inline = (javax.swing.JScrollPane) panel.discussion.inlineThread(d, 0);
        var reader = (javax.swing.JEditorPane) inline.getViewport().getView();
        assert reader.getText().contains("Yes") && !reader.getText().contains("Show in diff");
        var replyEvent = link(reader, "reply/0");
        reader.fireHyperlinkUpdate(link(reader, "react/0"));
        assert review.clicks.removeFirst().equals("react17");
        reader.fireHyperlinkUpdate(replyEvent);
        assert review.clicks.removeFirst().equals("reply17");
        panel.tabs.setSelectedIndex(2);
        var event = link(panel.discussion.conversation, "diff/0");
        panel.discussion.conversation.fireHyperlinkUpdate(event);
        assert review.clicks.equals(List.of("diff17")) : review.clicks;
        var closed = d.threads().getFirst();
        closed.addProperty("threadResolved", true);
        panel.details(d, d, Presentation.markdown(d.pull().description), new Presentation.Discussion(d.threads()), null);
        panel.discussion.conversation.fireHyperlinkUpdate(event);
        assert review.clicks.size() == 1;
        panel.discussion.resolved.doClick();
        assert panel.discussion.conversation.getText().contains("Yes") && !panel.discussion.conversation.getText().contains("resolve/");
        panel.discussion.resolved.doClick();
        assert panel.discussion.conversation.getText().contains("All threads resolved") && !panel.discussion.conversation.getText().contains("href=");
        panel.search.setText("");
        review.loads.clear();
        panel.queue.setValueIsAdjusting(true);
        panel.queue.setSelectedValue(review.pinned, false);
        assert panel.selected == null && !panel.approve.isEnabled() && !panel.preview.isEnabled()
            : "Stale controls for " + panel.number.getText() + " after selecting #" + review.pinned.id;
        assert panel.number.getText().equals("#75");
        assert panel.drafts.preview.getText().isEmpty() && !panel.drafts.edit.isEnabled();
        reader.fireHyperlinkUpdate(replyEvent);
        assert review.clicks.size() == 1;
        panel.queue.setValueIsAdjusting(false);
        assert review.loads.equals(List.of(review.pinned));
        panel.search.setText("non-matching");
        assert panel.selected == null && !panel.comment.isEnabled() && !panel.approve.isEnabled();
    }
}
