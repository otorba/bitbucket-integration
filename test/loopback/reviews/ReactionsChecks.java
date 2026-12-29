package reviews;

import java.util.*;
import reviews.discussion.Reaction;
import static reviews.SwingFixture.*;

final class ReactionsChecks {
    private record Step(boolean inline, String href, String method, String emoji, String label, boolean rocket) {}

    private static final List<Step> STEPS = List.of(
        new Step(false, "toggle/0", "DELETE", "thumbsup", "👍 1", true),
        new Step(true, "toggle/0", "PUT", "thumbsup", "👍 2", true),
        new Step(false, "toggle/2", "DELETE", "rocket", "👍 2", false));

    static void run() throws Exception {
        whenClickingExistingReaction_requestsOneToggleAndNoPicker();
        whenTogglingReplyReaction_writesOnceAfterRevalidation();
        whenApplyingReaction_updatesBothReadersAndHoverLocally();
    }

    private static final class Conversation {
        final AuthoredReview review;
        final List<javax.swing.JEditorPane> readers = new ArrayList<>();

        Conversation(Loopback site, int previousSteps) throws Exception {
            review = new AuthoredReview(site);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                readers.add(review.panel.discussion.conversation);
                readers.add(review.inline());
            });
            for (int index = 0; index < previousSteps; index++) {
                var reaction = click(STEPS.get(index));
                apply(reaction, review.client.toggle(review.pull, reaction));
            }
        }

        void activate(Step step) throws Exception {
            var reader = step.inline ? readers.getLast() : readers.getFirst();
            javax.swing.SwingUtilities.invokeAndWait(() -> reader.fireHyperlinkUpdate(link(reader, step.href)));
        }

        Reaction click(Step step) throws Exception {
            activate(step);
            return review.toggles.removeFirst();
        }

        void apply(Reaction reaction, int mine) throws Exception {
            javax.swing.SwingUtilities.invokeAndWait(() -> review.panel.discussion.reacted(reaction, mine));
        }
    }

    private static void whenClickingExistingReaction_requestsOneToggleAndNoPicker() throws Exception {
        for (int index = 0; index < STEPS.size(); index++) {
            try (var site = new Loopback()) {
                // Arrange
                var step = STEPS.get(index);
                var conversation = new Conversation(site, index);
                var review = conversation.review;
                int before = site.calls.size();

                // Act
                conversation.activate(step);

                // Assert
                assert review.toggles.size() == 1 && review.actions.isEmpty() : step;
                assert site.calls.size() == before : step;
            }
        }
    }

    private static void whenTogglingReplyReaction_writesOnceAfterRevalidation() throws Exception {
        for (int index = 0; index < STEPS.size(); index++) {
            try (var site = new Loopback()) {
                // Arrange
                var step = STEPS.get(index);
                var conversation = new Conversation(site, index);
                var review = conversation.review;
                var reaction = conversation.click(step);
                int before = site.calls.size();

                // Act
                review.client.toggle(review.pull, reaction);

                // Assert
                assert site.calls.size() == before + 3 && site.writes.size() == index + 1 : step;
                var request = site.calls.getLast();
                assert request.startsWith(step.method + " ") && request.endsWith("/comments/18/reactions/" + step.emoji) : request;
            }
        }
    }

    private static void whenApplyingReaction_updatesBothReadersAndHoverLocally() throws Exception {
        for (int index = 0; index < STEPS.size(); index++) {
            try (var site = new Loopback()) {
                // Arrange
                var step = STEPS.get(index);
                var conversation = new Conversation(site, index);
                var review = conversation.review;
                var reaction = conversation.click(step);
                int mine = review.client.toggle(review.pull, reaction);
                int before = site.calls.size();

                // Act
                conversation.apply(reaction, mine);

                // Assert
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var message = review.overview.discussion().messages[0];
                    assert message.contains(step.label) && message.contains("toggle/2") == step.rocket : message;
                    for (var reader : conversation.readers) {
                        var doc = reader.getDocument();
                        try {
                            String text = doc.getText(0, doc.getLength());
                            assert text.contains(step.label) && text.contains("🚀") == step.rocket : text;
                        } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
                        hover(reader, "react/0/0");
                        var tip = hover(reader, "toggle/0");
                        assert tip != null && tip.contains("(you)") == step.label.endsWith("2") : tip;
                    }
                });
                assert review.actions.isEmpty() && review.toggles.isEmpty() : step;
                assert review.client.cached(review.pull) == null && site.calls.size() == before : step;
            }
        }
    }
}
