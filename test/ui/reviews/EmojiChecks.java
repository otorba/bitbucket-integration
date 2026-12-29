package reviews;

import java.util.*;

final class EmojiChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            insertEmoji();
            reactionPicker(d);
        });
    }

    private static void insertEmoji() {
        var editor = new javax.swing.JTextArea("Looks good here!");
        editor.select(11, 15);
        var picker = new EmojiPicker();
        picker.insertInto(editor);
        assert editor.getText().equals("Looks good here!") : "Cancel changed the text";
        for (var item : picker.grid.getComponents()) {
            if (item instanceof javax.swing.AbstractButton b && b.getText().equals("👍")) b.doClick(0);
        }
        picker.insertInto(editor);
        assert editor.getText().equals("Looks good 👍!") : "Emoji insertion failed: " + editor.getText();
        assert editor.getCaretPosition() == 13;
    }

    private static void reactionPicker(Bitbucket.Details d) {
        var p = d.pull();
        var child = d.threads().getFirst().getAsJsonArray("comments").get(0).getAsJsonObject();
        for (String code : List.of("thumbsup", "heart")) {
            var reactions = new EmojiPicker(child, p.me);
            assert reactions.code == null;
            for (var item : reactions.grid.getComponents()) {
                if (item instanceof javax.swing.AbstractButton b && code.equals(b.getAccessibleContext().getAccessibleName())) {
                    assert b.isSelected() == code.equals("thumbsup") : "Own reaction not highlighted";
                    String tip = b.getToolTipText(null);
                    assert b.isSelected() ? tip.contains("ALICE (you)") && tip.contains("Remove :thumbsup:")
                        : tip.contains("bob") && tip.contains("Add :heart:") : tip;
                    b.doClick(0);
                }
            }
            assert code.equals(reactions.code) && reactions.remove == code.equals("thumbsup");
        }
    }
}
