package reviews;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import com.intellij.diff.util.Side;
import reviews.model.Json;
import static reviews.SwingFixture.*;

final class DiscussionJumpChecks {
    static void run() throws Exception {
        whenDiscussionContainsRemoteMarkup_sanitizesEmojiAndReactionCounts();
        whenHoveringOwnReaction_showsEscapedNamesAndRemoveAction();
        whenHoveringPickerAfterReaction_clearsTooltipWithoutRequests();
        whenOpeningReactionPicker_targetsReplyWithoutLoadingChanges();
        whenClickingJumpTwice_requestsChangesOnce();
        whenJumpNeedsChanges_skipsCommitFetch();
        whenJumpCompletes_opensRootOnCorrectSideWithoutChangingTab();
        whenJumpUsesPreviousPath_resolvesOnlyLiveSourceAnchors();
        whenRepeatingLoadedJump_reusesCurrentChanges();
        whenReadingInlineDiscussion_showsEmojiAndOnlyAuthorActions();
        whenHoveringAnotherUsersReaction_offersAddAction();
        whenClickingInlineReaction_togglesWithoutOpeningPicker();
        whenActivatingInlineAction_routesToCorrectComment();
        whenReviewReopens_ignoresLinksFromPreviousInlineReader();
        whenLoadingJumpFails_allowsRetry();
        whenLeavingDiscussionBeforeResponse_cancelsDeferredJump();
    }

    private static void whenDiscussionContainsRemoteMarkup_sanitizesEmojiAndReactionCounts() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();

            // Act
            var review = client.overview(p, 2);

            // Assert
            String message = review.discussion().messages[0];
            assert message.contains("👍 2") && message.contains("❤️ 1") && message.contains("🤖")
                && !message.contains("<img") && !message.contains("invalid.example") : message;
            assert !message.contains("toggle/3") && !message.contains("ALICE");
        }
    }

    private static void whenHoveringOwnReaction_showsEscapedNamesAndRemoveAction() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                int before = site.calls.size();

                // Act
                var tip = hover(panel.discussion.conversation, "toggle/0");

                // Assert
                assert tip != null && tip.contains("Bob &lt;img src=x&gt;") && tip.contains("ALICE (you)")
                    && tip.contains("Click to remove") : tip;
                assert site.calls.size() == before && review.actions.isEmpty() && review.requests.isEmpty();
            });
        }
    }

    private static void whenHoveringPickerAfterReaction_clearsTooltipWithoutRequests() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                int before = site.calls.size();
                hover(panel.discussion.conversation, "toggle/0");

                // Act
                var tip = hover(panel.discussion.conversation, "react/0/0");

                // Assert
                assert tip == null;
                assert site.calls.size() == before && review.actions.isEmpty() && review.requests.isEmpty();
            });
        }
    }

    private static void whenOpeningReactionPicker_targetsReplyWithoutLoadingChanges() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                var parent = review.data.threads().getFirst();
                var child = parent.getAsJsonArray("comments").get(0).getAsJsonObject();

                // Act
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "react/0/0"));

                // Assert
                assert review.actions.equals(List.of("react")) && review.requests.isEmpty();
                assert review.targets.getFirst() == child;
            });
        }
    }

    private static void whenClickingJumpTwice_requestsChangesOnce() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                var jump = link(panel.discussion.conversation, "diff/0");
                panel.discussion.conversation.fireHyperlinkUpdate(jump);

                // Act
                panel.discussion.conversation.fireHyperlinkUpdate(jump);

                // Assert
                assert review.requests.equals(List.of(1)) && review.actions.isEmpty() : "Repeated click restarted the load";
            });
        }
    }

    private static void whenJumpNeedsChanges_skipsCommitFetch() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> review.follow("diff/0"));
            int start = site.calls.size();

            // Act
            var changes = review.requestedTab();

            // Assert
            assert site.calls.size() == start + 2 && site.calls.getLast().contains("/changes?") && changes.commits() == null;
        }
    }

    private static void whenJumpCompletes_opensRootOnCorrectSideWithoutChangingTab() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> review.follow("diff/0"));
            var changes = review.requestedTab();
            var parent = review.data.threads().getFirst();

            // Act
            review.deliver(changes);

            // Assert
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                assert review.actions.equals(List.of("diff")) && panel.tabs.getSelectedIndex() == 2;
                assert review.targets.getFirst() == parent;
                var anchor = Json.object(parent, "anchor");
                var target = panel.fileForAnchor(anchor);
                assert target == changes.files().get(1) && Json.number(anchor, "line") == 2;
                assert target.side(anchor) == Side.RIGHT;
                assert panel.tabs.indexOfTab("Changes (3)") == 1;
            });
        }
    }

    private static AuthoredReview jumped(Loopback site) throws Exception {
        var review = new AuthoredReview(site);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var reader = review.panel.discussion.conversation;
            var jump = link(reader, "diff/0");
            reader.fireHyperlinkUpdate(jump);
            reader.fireHyperlinkUpdate(jump);
        });
        review.deliver(review.requestedTab());
        return review;
    }

    private static void whenJumpUsesPreviousPath_resolvesOnlyLiveSourceAnchors() throws Exception {
        for (boolean orphaned : new boolean[]{false, true}) {
            try (var site = new Loopback()) {
                // Arrange
                var review = jumped(site);
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = review.panel;
                    var old = JsonParser.parseString("""
                        {"path":"old.md","fileType":"FROM","line":1}
                        """).getAsJsonObject();
                    if (orphaned) old.addProperty("orphaned", true);

                    // Act
                    var target = panel.fileForAnchor(old);

                    // Assert
                    assert target == (orphaned ? null : review.data.files().getFirst()) : old;
                });
            }
        }
    }

    private static void whenRepeatingLoadedJump_reusesCurrentChanges() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = jumped(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;

                // Act
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));

                // Assert
                assert review.actions.equals(List.of("diff", "diff")) && review.requests.isEmpty();
                assert review.targets.getLast() == review.data.threads().getFirst();
            });
        }
    }

    private static void whenReadingInlineDiscussion_showsEmojiAndOnlyAuthorActions() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = jumped(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;

                // Act
                var reader = review.inline();

                // Assert
                assert !reader.getText().contains("Show in diff") && !reader.getText().contains("Resolve");
                assert !reader.getText().contains(":sparkles:") && review.overview.discussion().messages[0].contains("✨")
                    : "Inline comment displayed literal :sparkles: instead of ✨";
            });
        }
    }

    private static void whenHoveringAnotherUsersReaction_offersAddAction() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = jumped(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                var reader = review.inline();

                // Act
                var tip = hover(reader, "toggle/1");

                // Assert
                assert tip != null && tip.contains("bob") && tip.contains("Click to add") : tip;
            });
        }
    }

    private static void whenClickingInlineReaction_togglesWithoutOpeningPicker() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = jumped(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                var reader = review.inline();

                // Act
                reader.fireHyperlinkUpdate(link(reader, "toggle/1"));

                // Assert
                assert review.toggles.size() == 1 && review.actions.equals(List.of("diff", "diff"));
            });
        }
    }

    private static void whenActivatingInlineAction_routesToCorrectComment() throws Exception {
        record Case(String href, String action, boolean child) {}
        for (var row : List.of(new Case("react/0/0", "react", true), new Case("reply/0", "reply", false))) {
            try (var site = new Loopback()) {
                // Arrange
                var review = jumped(site);
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = review.panel;
                    panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                    var reader = review.inline();
                    var parent = review.data.threads().getFirst();
                    var child = parent.getAsJsonArray("comments").get(0).getAsJsonObject();

                    // Act
                    reader.fireHyperlinkUpdate(link(reader, row.href));

                    // Assert
                    assert review.actions.equals(List.of("diff", "diff", row.action)) : row;
                    assert review.targets.getLast() == (row.child ? child : parent) : row;
                });
            }
        }
    }

    private static void reopen(AuthoredReview review) {
        var panel = review.panel;
        var original = review.overview;
        panel.queue.list.clearSelection();
        panel.openAuthor(review.pull.key);
        panel.details(original.data(), original.data(), original.html(), original.discussion(), null);
    }

    private static void whenReviewReopens_ignoresLinksFromPreviousInlineReader() throws Exception {
        for (String href : List.of("reply/0", "react/0/0", "toggle/0")) {
            try (var site = new Loopback()) {
                // Arrange
                var review = jumped(site);
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = review.panel;
                    panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                    var reader = review.inline();
                    reader.fireHyperlinkUpdate(link(reader, "toggle/1"));
                    reader.fireHyperlinkUpdate(link(reader, "reply/0"));
                    reopen(review);

                    // Act
                    reader.fireHyperlinkUpdate(link(reader, href));

                    // Assert
                    assert review.toggles.size() == 1 : href;
                    assert review.actions.equals(List.of("diff", "diff", "reply")) : href;
                });
            }
        }
    }

    private static void whenLoadingJumpFails_allowsRetry() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = jumped(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                var reader = review.inline();
                reader.fireHyperlinkUpdate(link(reader, "reply/0"));
                reopen(review);
                var jump = link(panel.discussion.conversation, "diff/0");
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                panel.showError(new IOException("Temporary failure"));

                // Act
                panel.discussion.conversation.fireHyperlinkUpdate(jump);

                // Assert
                assert review.requests.equals(List.of(1, 1)) : "Failed jump blocked retry";
            });
        }
    }

    private static void whenLeavingDiscussionBeforeResponse_cancelsDeferredJump() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = jumped(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                panel.discussion.conversation.fireHyperlinkUpdate(link(panel.discussion.conversation, "diff/0"));
                var reader = review.inline();
                reader.fireHyperlinkUpdate(link(reader, "reply/0"));
                reopen(review);
                var jump = link(panel.discussion.conversation, "diff/0");
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                panel.showError(new IOException("Temporary failure"));
                panel.discussion.conversation.fireHyperlinkUpdate(jump);
                panel.tabs.setSelectedIndex(0);

                // Act
                panel.authorTab(review.data);

                // Assert
                assert review.actions.equals(List.of("diff", "diff", "reply")) : review.actions;
            });
        }
    }
}
