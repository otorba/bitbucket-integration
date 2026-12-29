package reviews.discussion;

import com.google.gson.*;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.util.LinkedHashMap;
import static reviews.model.Json.*;

public final class EmojiPicker extends JOptionPane {
    public final JPanel grid = new JPanel(new GridLayout(0, 6, 4, 4));
    public String code;
    public boolean remove;

    public EmojiPicker() {
        this(null, null);
    }

    public EmojiPicker(JsonObject comment, String me) {
        setMessageType(PLAIN_MESSAGE);
        setOptions(new Object[]{"Cancel"});
        var existing = new LinkedHashMap<String, JsonArray>();
        if (comment != null) Reaction.forEach(comment, (code, group) -> existing.put(code, array(group, "users")));
        Emoji.forEach((name, symbol) -> addChoice(name, symbol, existing.remove(name), me));
        existing.forEach((name, users) -> {
            if (Emoji.validShortcut(name)) addChoice(name, Emoji.glyph(name), users, me);
        });
        setMessage(comment == null ? grid : new Object[]{"Select a reaction to add it. Select yours again to remove it.", grid});
    }

    private void addChoice(String name, String symbol, JsonArray users, String me) {
        boolean mine = users != null && Reaction.indexOf(users, me) >= 0;
        var button = users == null ? new JToggleButton(symbol) : new JToggleButton(symbol + " " + users.size(), mine) {
            private String tip;
            @Override public String getToolTipText(java.awt.event.MouseEvent e) {
                if (tip == null) tip = Reaction.tooltip(users, me, getToolTipText());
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

    public void choose(Component owner, String title) {
        var dialog = createDialog(owner, title);
        try { dialog.setVisible(true); }
        finally { dialog.dispose(); }
    }

    public void insertInto(JTextArea editor) {
        if (code != null) editor.replaceSelection(Emoji.glyph(code));
        editor.requestFocusInWindow();
    }
}
