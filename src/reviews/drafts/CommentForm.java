package reviews.drafts;

import com.google.gson.JsonObject;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.ArrayList;
import javax.swing.*;
import reviews.discussion.EmojiPicker;
import reviews.model.Change;
import reviews.model.Pull;
import static reviews.model.Json.str;
import static reviews.model.Pull.range;
import static reviews.ui.Controls.label;

// What the user typed for a new comment, a reply or an existing draft.
public record CommentForm(String text, boolean task, int line, String type, boolean post) {
    // Returns null if the user cancels or leaves the text blank. Pass a draft to edit it.
    public static CommentForm ask(Component owner, Pull p, String host, JsonObject parent, Change file, int line, String type,
                                  Drafts.Entry existing, String warning) {
        var text = new JTextArea(8, 58);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        var task = new JCheckBox("Blocking task");
        task.setVisible(!p.authored);
        if (existing != null) {
            text.setText(existing.text());
            task.setSelected(existing.task());
        }
        var number = new JSpinner(new SpinnerNumberModel(line, 0, Integer.MAX_VALUE, 1));
        var side = new JComboBox<>(new String[]{"ADDED", "CONTEXT", "REMOVED"});
        side.setSelectedItem(type.isBlank() && file != null ? switch (file.type()) {
            case "DELETE" -> "REMOVED";
            case "ADD" -> "ADDED";
            default -> "CONTEXT";
        } : type);
        var form = new ArrayList<Object>();
        form.add(label(p.key + "   " + p.title));
        if (existing != null) {
            form.add(label(existing.target()));
            if (!warning.isEmpty()) form.add(label(warning));
        }
        if (parent != null) form.add(label("Reply to thread #" + str(parent, "id")));
        if (file != null) {
            form.add(label(file.path() + (file.since().isEmpty() ? "" : "   ·   " + range(file.since(), file.until()))));
            form.add("Line number (0 for a file comment)");
            form.add(number);
            form.add(side);
        }
        form.add(new JScrollPane(text));
        var emoji = new JButton("Emoji…");
        emoji.addActionListener(e -> {
            var picker = new EmojiPicker();
            picker.choose(text, "Insert emoji");
            picker.insertInto(text);
        });
        var tools = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        tools.add(emoji);
        tools.add(task);
        form.add(tools);
        if (existing == null) form.add(label("Drafts stay in Rider. Only Post now sends to " + host + " as " + p.me + "."));
        Object[] choices = existing == null ? new Object[]{"Save draft", "Cancel", "Post now"}
            : new Object[]{"Save changes", "Cancel"};
        int choice = JOptionPane.showOptionDialog(owner, form.toArray(), p.authored ? "Reply to discussion" : "Review comment", JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
        if (choice < 0 || choice == 1 || text.getText().isBlank()) return null;
        return new CommentForm(text.getText().strip(), task.isSelected(), (int) number.getValue(),
            String.valueOf(side.getSelectedItem()), choice == 2);
    }
}
