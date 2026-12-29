package reviews;

final class DraftPanelChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> draftControls(d));
    }

    private static void draftControls(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        var storage = new com.intellij.ide.util.AppPropertyService();
        var reopened = new Drafts(storage, "server/alice/", review.p);
        reopened.add(Bitbucket.commentBody("Updated", false, null, d.files().getFirst(), 7, "REMOVED"));
        assert panel.tabs.indexOfTab("My drafts (0)") >= 0
            : "No local draft queue on a loaded review, tabs: " + panel.tabs.getTabCount();
        int[] inserts = {0};
        panel.drafts.preview.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { inserts[0]++; }
            public void removeUpdate(javax.swing.event.DocumentEvent e) {}
            public void changedUpdate(javax.swing.event.DocumentEvent e) {}
        });
        panel.showDrafts(reopened);
        assert inserts[0] == 1 : "Rendered a single draft " + inserts[0] + " times";
        panel.showDrafts(reopened);
        assert inserts[0] == 2 && panel.drafts.list.getSelectedIndex() == 0;
        assert panel.tabs.indexOfTab("My drafts (1)") >= 0;
        assert panel.drafts.preview.getText().contains("Updated") && panel.drafts.edit.isEnabled();
        assert panel.drafts.discard.isEnabled();
        assert panel.drafts.submit.getText().equals("Submit review…") && panel.drafts.submit.isEnabled()
            : "No batch review action for saved comments";
    }
}
