package reviews;

import javax.swing.*;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;

final class EmojiPicker extends JOptionPane {
    private static final Map<String, String> GLYPHS = new LinkedHashMap<>();
    static {
        GLYPHS.put("thumbsup", "👍");
        GLYPHS.put("thumbsdown", "👎");
        GLYPHS.put("heart", "❤️");
        GLYPHS.put("tada", "🎉");
        GLYPHS.put("rocket", "🚀");
        GLYPHS.put("eyes", "👀");
        GLYPHS.put("smile", "😄");
        GLYPHS.put("joy", "😂");
        GLYPHS.put("wink", "😉");
        GLYPHS.put("thinking", "🤔");
        GLYPHS.put("sweat_smile", "😅");
        GLYPHS.put("sunglasses", "😎");
        GLYPHS.put("clap", "👏");
        GLYPHS.put("pray", "🙏");
        GLYPHS.put("muscle", "💪");
        GLYPHS.put("fire", "🔥");
        GLYPHS.put("100", "💯");
        GLYPHS.put("star", "⭐");
        GLYPHS.put("white_check_mark", "✅");
        GLYPHS.put("x", "❌");
        GLYPHS.put("warning", "⚠️");
        GLYPHS.put("bug", "🐛");
        GLYPHS.put("bulb", "💡");
        GLYPHS.put("robot", "🤖");
    }

    static String glyph(String name) {
        return switch (name) {
            case "+1" -> "👍";
            case "-1" -> "👎";
            default -> GLYPHS.getOrDefault(name, ":" + name + ":");
        };
    }

    final JPanel grid = new JPanel(new GridLayout(0, 6, 4, 4));

    EmojiPicker() {
        setMessageType(PLAIN_MESSAGE);
        setOptions(new Object[]{"Cancel"});
        GLYPHS.forEach((code, symbol) -> {
            var button = new JButton(symbol);
            button.setFont(button.getFont().deriveFont(22f));
            button.setToolTipText(":" + code + ":");
            button.getAccessibleContext().setAccessibleName(code);
            button.addActionListener(e -> setValue(code));
            grid.add(button);
        });
        setMessage(grid);
    }

    void choose(Component owner, String title) {
        var dialog = createDialog(owner, title);
        try { dialog.setVisible(true); }
        finally { dialog.dispose(); }
    }

    void insertInto(JTextArea editor) {
        if (getValue() instanceof String code && GLYPHS.containsKey(code)) editor.replaceSelection(glyph(code));
        editor.requestFocusInWindow();
    }
}
