package reviews;

import java.util.*;
import reviews.discussion.EmojiPicker;
import reviews.model.Details;

final class EmojiChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenPickerIsCancelled_keepsSelectedText();
            whenInsertingEmoji_replacesSelectionAndMovesCaret();
            whenPickerOpens_marksOwnReactionAndDescribesAction(d);
            whenSelectingReaction_togglesOnlyOwnVote(d);
        });
    }

    private static void whenPickerIsCancelled_keepsSelectedText() {
        // Arrange
        var editor = new javax.swing.JTextArea("Looks good here!");
        editor.select(11, 15);
        var picker = new EmojiPicker();

        // Act
        picker.insertInto(editor);

        // Assert
        assert editor.getText().equals("Looks good here!") : "Cancel changed the text";
    }

    private static void whenInsertingEmoji_replacesSelectionAndMovesCaret() {
        // Arrange
        var editor = new javax.swing.JTextArea("Looks good here!");
        editor.select(11, 15);
        var picker = new EmojiPicker();
        for (var item : picker.grid.getComponents()) {
            if (item instanceof javax.swing.AbstractButton b && b.getText().equals("👍")) b.doClick(0);
        }

        // Act
        picker.insertInto(editor);

        // Assert
        assert editor.getText().equals("Looks good 👍!") : "Emoji insertion failed: " + editor.getText();
        assert editor.getCaretPosition() == 13;
    }

    private static javax.swing.AbstractButton button(EmojiPicker picker, String code) {
        for (var item : picker.grid.getComponents()) {
            if (item instanceof javax.swing.AbstractButton b && code.equals(b.getAccessibleContext().getAccessibleName()))
                return b;
        }
        throw new AssertionError("Missing reaction " + code);
    }

    private static void whenPickerOpens_marksOwnReactionAndDescribesAction(Details d) {
        for (String code : List.of("thumbsup", "heart")) {
            // Arrange
            var p = d.pull();
            var child = d.threads().getFirst().getAsJsonArray("comments").get(0).getAsJsonObject();

            // Act
            var reactions = new EmojiPicker(child, p.me);

            // Assert
            assert reactions.code == null;
            var b = button(reactions, code);
            assert b.isSelected() == code.equals("thumbsup") : "Own reaction not highlighted";
            String tip = b.getToolTipText(null);
            assert b.isSelected() ? tip.contains("ALICE (you)") && tip.contains("Remove :thumbsup:")
                : tip.contains("bob") && tip.contains("Add :heart:") : tip;
        }
    }

    private static void whenSelectingReaction_togglesOnlyOwnVote(Details d) {
        for (String code : List.of("thumbsup", "heart")) {
            // Arrange
            var p = d.pull();
            var child = d.threads().getFirst().getAsJsonArray("comments").get(0).getAsJsonObject();
            var reactions = new EmojiPicker(child, p.me);
            var b = button(reactions, code);

            // Act
            b.doClick(0);

            // Assert
            assert code.equals(reactions.code) && reactions.remove == code.equals("thumbsup") : code;
        }
    }
}
