package reviews;

import com.google.gson.*;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import static reviews.Pull.*;

final class EmojiPicker extends JOptionPane {
    private static final Pattern SHORTCUT = Pattern.compile("[a-zA-Z0-9_+-]{1,40}");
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
        GLYPHS.put("sparkles", "✨");
        GLYPHS.put("ok_hand", "👌");
        GLYPHS.put("wave", "👋");
        GLYPHS.put("laughing", "😆");
        GLYPHS.put("confused", "😕");
        GLYPHS.put("sob", "😭");
    }

    static boolean validShortcut(String name) {
        return GLYPHS.containsKey(name) || SHORTCUT.matcher(name).matches();
    }

    static String glyph(String name) {
        return switch (name) {
            case "+1" -> "👍";
            case "-1" -> "👎";
            default -> {
                var glyph = GLYPHS.get(name);
                yield glyph == null ? ":" + name + ":" : glyph;
            }
        };
    }

    final JPanel grid = new JPanel(new GridLayout(0, 6, 4, 4));
    String code;
    boolean remove;

    static void forEachReaction(JsonObject comment, BiConsumer<String, JsonObject> accept) {
        if (!(comment.get("properties") instanceof JsonObject props) ||
            !(props.get("reactions") instanceof JsonArray reactions)) return;
        for (var item : reactions) {
            var reaction = item.getAsJsonObject();
            var users = array(reaction, "users");
            if (!users.isEmpty()) accept.accept(str(object(reaction, "emoticon"), "shortcut"), reaction);
        }
    }

    EmojiPicker() {
        this(null, null);
    }

    EmojiPicker(JsonObject comment, String me) {
        setMessageType(PLAIN_MESSAGE);
        setOptions(new Object[]{"Cancel"});
        var existing = new LinkedHashMap<String, JsonArray>();
        if (comment != null) forEachReaction(comment, (code, group) -> existing.put(code, array(group, "users")));
        GLYPHS.forEach((name, symbol) -> addChoice(name, symbol, existing.remove(name), me));
        existing.forEach((name, users) -> {
            if (validShortcut(name)) addChoice(name, glyph(name), users, me);
        });
        setMessage(comment == null ? grid : new Object[]{"Select a reaction to add it. Select yours again to remove it.", grid});
    }

    static int myIndex(JsonArray users, String me) {
        for (int i = 0; i < users.size(); i++)
            if (isUser(users.get(i).getAsJsonObject(), me)) return i;
        return -1;
    }

    static String tooltip(JsonArray users, String me, String action) {
        var text = new StringBuilder("<html>");
        boolean mine = false;
        for (var entry : users) {
            var user = entry.getAsJsonObject();
            String name = str(user, "displayName");
            if (name.isBlank()) name = str(user, "name");
            if (name.isBlank()) name = str(user, "slug");
            text.append(org.jsoup.nodes.Entities.escape(name));
            if (isUser(user, me)) {
                text.append(" (you)");
                mine = true;
            }
            text.append("<br>");
        }
        if (action == null) action = mine ? "Click to remove your reaction" : "Click to add your reaction";
        return text.append(action).append("</html>").toString();
    }

    private void addChoice(String name, String symbol, JsonArray users, String me) {
        boolean mine = users != null && myIndex(users, me) >= 0;
        var button = users == null ? new JToggleButton(symbol) : new JToggleButton(symbol + " " + users.size(), mine) {
            private String tip;
            @Override public String getToolTipText(java.awt.event.MouseEvent e) {
                if (tip == null) tip = tooltip(users, me, getToolTipText());
                return tip;
            }
        };
        button.setPreferredSize(JBUI.size(72, 46));
        button.setFont(button.getFont().deriveFont(symbol.startsWith(":") ? 13f : 22f));
        button.setToolTipText((mine ? "Remove " : me != null ? "Add " : "Insert ") + ":" + name + ":");
        button.getAccessibleContext().setAccessibleName(name);
        button.addActionListener(e -> {
            code = name;
            remove = mine;
            setValue(name);
        });
        grid.add(button);
    }

    void choose(Component owner, String title) {
        var dialog = createDialog(owner, title);
        try { dialog.setVisible(true); }
        finally { dialog.dispose(); }
    }

    void insertInto(JTextArea editor) {
        if (code != null) editor.replaceSelection(glyph(code));
        editor.requestFocusInWindow();
    }
}
