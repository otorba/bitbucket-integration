package reviews;

import com.intellij.ide.util.AppPropertyService;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import reviews.bitbucket.Bitbucket;
import reviews.drafts.Drafts;
import reviews.model.Details;

final class DraftPanelChecks {
    static void run() throws Exception {
        var details = Loopback.details();
        SwingUtilities.invokeAndWait(() -> {
            whenReviewOpens_showsEmptyDraftQueue(details);
            whenDraftsRefresh_rendersPreviewOncePerUpdate(details);
            whenDraftsReopen_selectsDraftAndEnablesActions(details);
        });
    }

    private static Drafts savedDraft(Details details) {
        var storage = new AppPropertyService();
        var drafts = new Drafts(storage, "server/alice/", details.pull());
        drafts.add(Bitbucket.commentBody("Updated", false, null, details.files().getFirst(), 7, "REMOVED"));
        return new Drafts(storage, "server/alice/", details.pull());
    }

    private static void whenReviewOpens_showsEmptyDraftQueue(Details details) {
        // Arrange
        var review = new AssignedReview();

        // Act
        review.open(details);

        // Assert
        assert review.panel.tabs.indexOfTab("My drafts (0)") >= 0;
    }

    private static void whenDraftsRefresh_rendersPreviewOncePerUpdate(Details details) {
        for (int updates : new int[]{1, 2}) {
            // Arrange
            var review = new AssignedReview();
            review.open(details);
            var drafts = savedDraft(details);
            int[] inserts = {0};
            review.panel.drafts.preview.getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) { inserts[0]++; }
                public void removeUpdate(DocumentEvent e) {}
                public void changedUpdate(DocumentEvent e) {}
            });

            // Act
            for (int i = 0; i < updates; i++) review.panel.showDrafts(drafts);

            // Assert
            assert inserts[0] == updates : updates + " updates rendered " + inserts[0] + " previews";
        }
    }

    private static void whenDraftsReopen_selectsDraftAndEnablesActions(Details details) {
        // Arrange
        var review = new AssignedReview();
        review.open(details);
        var panel = review.panel;
        var drafts = savedDraft(details);
        panel.showDrafts(drafts);

        // Act
        panel.showDrafts(drafts);

        // Assert
        assert panel.drafts.list.getSelectedIndex() == 0;
        assert panel.tabs.indexOfTab("My drafts (1)") >= 0;
        assert panel.drafts.preview.getText().contains("Updated");
        assert panel.drafts.edit.isEnabled() && panel.drafts.discard.isEnabled();
        assert panel.drafts.submit.getText().equals("Submit review…") && panel.drafts.submit.isEnabled();
    }
}
