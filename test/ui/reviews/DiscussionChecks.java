package reviews;

import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.discussion.Discussion;
import reviews.discussion.Markdown;
import reviews.drafts.Drafts;
import reviews.model.Details;
import static reviews.SwingFixture.*;

final class DiscussionChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenReadingInline_showsReplyWithoutDiffLink(d);
            whenActivatingInlineLink_targetsRootComment(d);
            whenFollowingDiffLink_opensComment(d);
            whenThreadWasResolved_ignoresOldDiffLink(d);
            whenShowingResolvedThreads_hidesResolveAction(d);
            whenHidingResolvedThreads_showsEmptyConversation(d);
            whenSelectionIsAdjusting_clearsPreviousActionsAndDrafts(d);
            whenSelectionChanges_ignoresOldInlineReply(d);
            whenSelectionSettles_loadsNewReviewOnce(d);
            whenFilterRemovesSelection_disablesReviewActions(d);
        });
    }

    private static AssignedReview opened(Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        var store = new Drafts(new com.intellij.ide.util.AppPropertyService(), "server/alice/", review.p);
        store.add(Bitbucket.commentBody("Updated", false, null, null, 0, ""));
        panel.showDrafts(store);
        return review;
    }

    private static javax.swing.JEditorPane reader(ReviewPanel panel, Details d) {
        var inline = (javax.swing.JScrollPane) panel.discussion.inlineThread(d, 0);
        return (javax.swing.JEditorPane) inline.getViewport().getView();
    }

    private static void resolve(ReviewPanel panel, Details original) {
        var closed = original.threads().getFirst().deepCopy();
        closed.addProperty("threadResolved", true);
        var d = new Details(original.pull(), original.from(), original.to(), original.files(),
            List.of(closed), original.commits(), original.build(), original.linearSinceReview());
        panel.details(d, d, Markdown.markdown(d.pull().description), new Discussion(d.threads()), null);
    }

    private static void whenReadingInline_showsReplyWithoutDiffLink(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;

        // Act
        var reader = reader(panel, d);

        // Assert
        assert reader.getText().contains("Yes") && !reader.getText().contains("Show in diff");
    }

    private static void whenActivatingInlineLink_targetsRootComment(Details d) {
        record Case(String href, String action) {}
        for (var row : List.of(new Case("react/0", "react17"), new Case("reply/0", "reply17"))) {
            // Arrange
            var review = opened(d);
            var panel = review.panel;
            var reader = reader(panel, d);
            var event = link(reader, row.href);

            // Act
            reader.fireHyperlinkUpdate(event);

            // Assert
            assert review.clicks.equals(List.of(row.action)) : row;
        }
    }

    private static void whenFollowingDiffLink_opensComment(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        var event = link(panel.discussion.conversation, "diff/0");

        // Act
        panel.discussion.conversation.fireHyperlinkUpdate(event);

        // Assert
        assert review.clicks.equals(List.of("diff17")) : review.clicks;
    }

    private static void whenThreadWasResolved_ignoresOldDiffLink(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        var event = link(panel.discussion.conversation, "diff/0");
        panel.discussion.conversation.fireHyperlinkUpdate(event);
        resolve(panel, d);

        // Act
        panel.discussion.conversation.fireHyperlinkUpdate(event);

        // Assert
        assert review.clicks.equals(List.of("diff17"));
    }

    private static void whenShowingResolvedThreads_hidesResolveAction(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        resolve(panel, d);

        // Act
        panel.discussion.resolved.doClick(0);

        // Assert
        assert panel.discussion.conversation.getText().contains("Yes") && !panel.discussion.conversation.getText().contains("resolve/");
    }

    private static void whenHidingResolvedThreads_showsEmptyConversation(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        resolve(panel, d);
        panel.discussion.resolved.doClick(0);

        // Act
        panel.discussion.resolved.doClick(0);

        // Assert
        assert panel.discussion.conversation.getText().contains("All threads resolved") && !panel.discussion.conversation.getText().contains("href=");
    }

    private static void whenSelectionIsAdjusting_clearsPreviousActionsAndDrafts(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        resolve(panel, d);
        panel.discussion.resolved.doClick(0);
        panel.discussion.resolved.doClick(0);
        panel.queue.search.setText("");
        review.loads.clear();
        panel.queue.list.setValueIsAdjusting(true);

        // Act
        panel.queue.list.setSelectedValue(review.pinned, false);

        // Assert
        assert panel.selected == null && !panel.header.approve.isEnabled() && !panel.preview.isEnabled()
            : "Stale controls for " + panel.header.number.getText() + " after selecting #" + review.pinned.id;
        assert panel.header.number.getText().equals("#75");
        assert panel.drafts.preview.getText().isEmpty() && !panel.drafts.edit.isEnabled();
    }

    private static void whenSelectionChanges_ignoresOldInlineReply(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        var reader = reader(panel, d);
        var replyEvent = link(reader, "reply/0");
        panel.tabs.setSelectedIndex(2);
        var event = link(panel.discussion.conversation, "diff/0");
        panel.discussion.conversation.fireHyperlinkUpdate(event);
        resolve(panel, d);
        panel.queue.search.setText("");
        review.loads.clear();
        panel.queue.list.setValueIsAdjusting(true);
        panel.queue.list.setSelectedValue(review.pinned, false);

        // Act
        reader.fireHyperlinkUpdate(replyEvent);

        // Assert
        assert review.clicks.equals(List.of("diff17"));
    }

    private static void whenSelectionSettles_loadsNewReviewOnce(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        resolve(panel, d);
        panel.discussion.resolved.doClick(0);
        panel.discussion.resolved.doClick(0);
        panel.queue.search.setText("");
        review.loads.clear();
        panel.queue.list.setValueIsAdjusting(true);
        panel.queue.list.setSelectedValue(review.pinned, false);

        // Act
        panel.queue.list.setValueIsAdjusting(false);

        // Assert
        assert review.loads.equals(List.of(review.pinned));
    }

    private static void whenFilterRemovesSelection_disablesReviewActions(Details d) {
        // Arrange
        var review = opened(d);
        var panel = review.panel;
        panel.tabs.setSelectedIndex(2);
        resolve(panel, d);
        panel.discussion.resolved.doClick(0);
        panel.discussion.resolved.doClick(0);
        panel.queue.search.setText("");
        review.loads.clear();
        panel.queue.list.setValueIsAdjusting(true);
        panel.queue.list.setSelectedValue(review.pinned, false);
        panel.queue.list.setValueIsAdjusting(false);

        // Act
        panel.queue.search.setText("non-matching");

        // Assert
        assert panel.selected == null && !panel.header.comment.isEnabled() && !panel.header.approve.isEnabled();
    }
}
