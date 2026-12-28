package reviews;

import com.google.gson.JsonObject;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.util.List;
import java.util.Locale;
import java.util.function.*;
import static reviews.Bitbucket.*;
import static reviews.Pull.*;
import static reviews.Presentation.*;

final class ReviewPanel extends JPanel {
    final JButton connect = button("Account…"), refresh = button("Refresh"), pin = button("Pin"),
        mark = button("Mark reviewed"), open = button("Browser"), copy = button("Copy link"),
        approve = button("Approve"), needs = button("Needs work"), comment = button("Comment…"),
        diff = button("Open diff"), preview = button("Preview Markdown"), inline = button("File / line comment…"),
        reply = button("Reply…"), resolve = button("Resolve"), jump = button("Show diff");
    final JTextField search = new JTextField(15);
    final JComboBox<String> filter = new JComboBox<>(new String[]{"Awaiting me", "All assigned", "Drafts", "Reviewed", "Approved"});
    final JComboBox<String> versions = new JComboBox<>(new String[]{"All versions"});
    final JComboBox<String> order = new JComboBox<>(new String[]{"Deadline", "Priority"});
    final JCheckBox resolved = new JCheckBox("Show resolved");
    final JCheckBox alerts = new JCheckBox("Alerts");
    final JList<Pull> queue = new JList<>();
    final JList<Change> files = new JList<>();
    final JList<JsonObject> threads = new JList<>();
    final JLabel status = label("Connect a Bitbucket account to see assigned reviews.");
    final JLabel count = label(""), title = label("Select a pull request"), summary = label("");
    final JEditorPane description = new JEditorPane("text/html", "");
    final JTextArea conversation = text(), commits = text();
    final JTabbedPane tabs = new JTabbedPane();
    private List<Pull> pulls = List.of();
    private boolean adjusting;
    private final Consumer<Pull> select;
    Details selected;

    ReviewPanel(Consumer<Pull> select) {
        super(new BorderLayout(8, 6));
        this.select = select;
        setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        add(row(refresh, filter, label("Find"), search, versions, label("Sort"), order, count, alerts, connect), BorderLayout.NORTH);
        add(status, BorderLayout.SOUTH);
        var left = new JPanel(new BorderLayout());
        left.add(scroll(queue));
        left.add(row(pin, mark, copy, open), BorderLayout.SOUTH);
        var right = new JPanel(new BorderLayout());
        var header = new JPanel(new GridLayout(2, 1));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        header.add(title);
        header.add(summary);
        right.add(header, BorderLayout.NORTH);
        description.setEditable(false);
        description.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        tabs.addTab("Overview", scroll(description));
        tabs.addTab("Changes", withBar(scroll(files), diff, preview, inline));
        tabs.addTab("Discussion", withBar(split(scroll(threads), scroll(conversation), 0.41), resolved, reply, resolve, jump));
        tabs.addTab("Commits", scroll(commits));
        right.add(tabs);
        right.add(row(comment, needs, approve), BorderLayout.SOUTH);
        add(split(left, right, 0.38));
        queue.setCellRenderer(new Card());
        files.setCellRenderer(renderer(Change::toString));
        threads.setCellRenderer(renderer(t -> (settled(t) ? "Resolved · " : "") +
            str(object(t, "author"), "displayName") + "   " + Presentation.location(t) + "   " + str(t, "text").replace('\n', ' ')));
        queue.addListSelectionListener(e -> {
            if (!adjusting && !e.getValueIsAdjusting()) changeSelection();
        });
        threads.addListSelectionListener(e -> {
            var t = threads.getSelectedValue();
            conversation.setText(t == null ? "" : discussion(t));
            conversation.setCaretPosition(0);
            reply.setEnabled(t != null);
            resolve.setEnabled(t != null && !settled(t));
            jump.setEnabled(t != null && !Presentation.location(t).isBlank());
        });
        files.addListSelectionListener(e -> {
            var file = files.getSelectedValue();
            diff.setEnabled(file != null);
            inline.setEnabled(file != null);
            preview.setEnabled(file != null && file.path().matches("(?i).*\\.(md|markdown)$"));
        });
        files.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) diff.doClick();
            }
        });
        files.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "diff");
        files.getActionMap().put("diff", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { diff.doClick(); }
        });
        resolved.addActionListener(e -> showThreads());
        for (var combo : List.of(filter, versions, order)) combo.addActionListener(e -> { if (!adjusting) render(false); });
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) { render(false); }
            public void insertUpdate(DocumentEvent e) { render(false); }
            public void removeUpdate(DocumentEvent e) { render(false); }
        });
        clear();
    }

    void display(List<Pull> pulls) {
        this.pulls = pulls;
        adjusting = true;
        Object old = versions.getSelectedItem();
        versions.removeAllItems();
        versions.addItem("All versions");
        pulls.stream().map(Pull::version).distinct().sorted().forEach(versions::addItem);
        versions.setSelectedItem(old);
        render(true);
    }

    void render(boolean reload) {
        adjusting = true;
        var active = queue.getSelectedValue();
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        var visible = pulls.stream().filter(p -> switch (filter.getSelectedIndex()) {
            case 0 -> p.pinned || !p.approved && !p.draft && !p.reviewed;
            case 2 -> p.draft;
            case 3 -> p.reviewed;
            case 4 -> p.approved;
            default -> true;
        }).filter(p -> versions.getSelectedIndex() <= 0 || p.version().equals(versions.getSelectedItem()))
          .filter(p -> query.isEmpty() || (p.key + " " + p.title + " " + p.source + " " + p.target + " " + p.author)
              .toLowerCase(Locale.ROOT).contains(query))
          .sorted(Pull.order(order.getSelectedIndex() == 1)).toArray(Pull[]::new);
        queue.setListData(visible);
        int index = -1, due = 0;
        for (int i = 0; i < visible.length; i++) {
            if (active != null && active.key.equals(visible[i].key)) index = i;
            if (urgent(visible[i])) due++;
        }
        count.setText(visible.length + " of " + pulls.size() + "   •   " + due + " due");
        if (index >= 0) queue.setSelectedIndex(index);
        adjusting = false;
        if (reload || active != queue.getSelectedValue()) changeSelection();
    }

    private void changeSelection() {
        clear();
        var p = queue.getSelectedValue();
        if (p != null) {
            title.setText(p.key + "    " + p.title);
            summary.setText(p.source + " → " + p.target);
            pin.setText(p.pinned ? "Unpin" : "Pin");
            mark.setText(p.reviewed ? "Return to queue" : "Mark reviewed");
            for (var b : List.of(pin, open, copy)) b.setEnabled(true);
        }
        select.accept(p);
    }

    private void clear() {
        selected = null;
        title.setText("Select a pull request");
        summary.setText("");
        description.setText("");
        commits.setText("");
        files.setListData(new Change[0]);
        threads.setListData(new JsonObject[0]);
        conversation.setText("");
        tabs.setTitleAt(1, "Changes");
        tabs.setTitleAt(2, "Discussion");
        for (var b : List.of(pin, mark, copy, open, approve, needs, comment, diff, preview, inline, reply, resolve, jump))
            b.setEnabled(false);
    }

    void details(Details d, String html) {
        selected = d;
        var p = d.pull();
        summary.setText(p.source + " → " + p.target + "   •   " + d.build() + "   •   " + p.approvals + "/" +
            p.reviewers + " approvals   •   " + queue.getSelectedValue().tasks + " open tasks");
        description.setText(html);
        description.setCaretPosition(0);
        commits.setText(d.commits());
        commits.setCaretPosition(0);
        files.setListData(d.files().toArray(Change[]::new));
        if (!d.files().isEmpty()) files.setSelectedIndex(0);
        tabs.setTitleAt(1, "Changes (" + d.files().size() + ")");
        showThreads();
        approve.setText(p.approved ? "Unapprove" : "Approve");
        needs.setText("NEEDS_WORK".equals(str(p.mine, "status")) ? "Clear needs work" : "Needs work");
        approve.setEnabled(!p.draft);
        needs.setEnabled(!p.draft);
        comment.setEnabled(true);
        mark.setEnabled(true);
    }

    private void showThreads() {
        if (selected == null) return;
        var all = selected.threads();
        var shown = all.stream().filter(t -> resolved.isSelected() || !settled(t)).toArray(JsonObject[]::new);
        threads.setListData(shown);
        if (shown.length > 0) threads.setSelectedIndex(0);
        tabs.setTitleAt(2, "Discussion (" + shown.length + "/" + all.size() + ")");
    }

    private static <T> ListCellRenderer<T> renderer(Function<T, String> display) {
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        return (list, value, index, selected, focused) ->
            renderer.getListCellRendererComponent(list, display.apply(value), index, selected, focused);
    }

    private static final class Card extends JPanel implements ListCellRenderer<Pull> {
        final JLabel first = label(""), second = label(""), third = label("");
        Card() {
            super(new GridLayout(3, 1, 0, 2));
            setBorder(BorderFactory.createEmptyBorder(6, 9, 6, 9));
            first.setFont(first.getFont().deriveFont(Font.BOLD));
            add(first); add(second); add(third);
        }
        public Component getListCellRendererComponent(JList<? extends Pull> list, Pull p, int index, boolean selected, boolean focus) {
            setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            var color = selected ? list.getSelectionForeground() : list.getForeground();
            first.setForeground(color);
            second.setForeground(color);
            third.setForeground(!selected && (urgent(p) || p.priorityRank() < 2) ? new Color(217, 79, 67) : color);
            first.setText("#" + p.id + "   " + p.title);
            second.setText(p.author + "   ·   " + p.repo + " → " + p.target + "   ·   " + p.age() + "d old");
            third.setText(due(p) + "    " + flags(p));
            return this;
        }
    }

    static JLabel label(String value) {
        var label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(value);
        return label;
    }

    private static JButton button(String name) { return new JButton(name); }

    static JTextArea text() {
        var t = new JTextArea();
        t.setEditable(false);
        t.setLineWrap(true);
        t.setWrapStyleWord(true);
        t.setMargin(new Insets(8, 8, 8, 8));
        return t;
    }

    private static JPanel withBar(Component center, Component... actions) {
        var panel = new JPanel(new BorderLayout());
        panel.add(center);
        panel.add(row(actions), BorderLayout.SOUTH);
        return panel;
    }

    private static JPanel row(Component... items) {
        var row = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 2));
        for (var item : items) row.add(item);
        return row;
    }

    private static JSplitPane split(Component a, Component b, double ratio) {
        var pane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, a, b);
        pane.setResizeWeight(ratio);
        pane.setDividerLocation(ratio);
        pane.setBorder(null);
        return pane;
    }

    private static JScrollPane scroll(JList<?> list) {
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        return scroll((Component) list);
    }

    private static JScrollPane scroll(Component component) {
        var pane = new JScrollPane(component);
        pane.setPreferredSize(new Dimension(260, 200));
        return pane;
    }
}
