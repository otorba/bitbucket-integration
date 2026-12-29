package reviews.queue;

import com.intellij.ui.components.*;
import java.util.*;
import java.util.List;
import java.util.function.*;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import reviews.model.Pull;
import static reviews.ui.Controls.*;

// The Assigned and My PRs tabs. Both share one list and keep their own search and version filter.
public final class QueuePanel extends JBTabbedPane {
    public final JBTextField search = new JBTextField();
    public final JComboBox<String> filter = new JComboBox<>(new String[]{"Awaiting me", "All assigned", "Drafts", "Reviewed", "Approved", "New commits"});
    public final JComboBox<String> versions = new JComboBox<>(new String[]{"All versions"});
    public final JComboBox<String> order = new JComboBox<>(new String[]{"By deadline", "By priority"});
    public final JBList<Pull> list = new JBList<>() {
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
    };
    public final JLabel count = label("");
    private List<Pull> pulls = List.of();
    private Map<String, Pull> authored = Map.of();
    private String otherSearch = "";
    private Object otherVersion = "All versions";
    private boolean adjusting, retrying;
    private Pull active;
    private final Consumer<Pull> select, updated;

    // A selection reports the new row or null. An update reports the row that stays selected after rendering.
    public QueuePanel(Consumer<Pull> select, Consumer<Pull> updated) {
        this.select = select;
        this.updated = updated;
        search.getEmptyText().setText("Search PRs");
        search.getAccessibleContext().setAccessibleName("Search PRs");
        versions.setPrototypeDisplayValue("All versions");
        versions.setRenderer(new DefaultListCellRenderer() {
            { putClientProperty("html.disable", true); }
        });
        var left = new JPanel(new BorderLayout());
        left.add(line(filter, search, versions), BorderLayout.NORTH);
        left.add(scroll(list));
        left.add(line(null, count, order), BorderLayout.SOUTH);
        count.setForeground(MUTED);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getEmptyText().setText("No matching reviews");
        list.setCellRenderer(new QueueRow());
        // Rider would draw a truncated row over the files on its right and take their clicks. The tooltip has the full title.
        list.setExpandableItemsEnabled(false);
        list.addListSelectionListener(e -> {
            // Rider can keep a single selection adjusting across focus changes.
            if (!adjusting && active != list.getSelectedValue()) changeSelection();
        });
        var assignedTab = new JPanel(new BorderLayout());
        assignedTab.add(left);
        addTab("Assigned", assignedTab);
        addTab("My PRs", new JPanel(new BorderLayout()));
        addChangeListener(e -> {
            // Share the list and its visibility/count listeners. Only filters are per tab.
            ((JPanel) getSelectedComponent()).add(left);
            adjusting = true;
            String query = search.getText();
            search.setText(otherSearch);
            otherSearch = query;
            Object version = versions.getSelectedItem();
            boolean mine = mine();
            filter.setVisible(!mine);
            order.setVisible(!mine);
            refreshRows(false, otherVersion);
            otherVersion = version;
            firePropertyChange("myPRs", !mine, mine);
        });
        for (var combo : List.of(filter, versions, order)) combo.addActionListener(e -> { if (!adjusting) render(false); });
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) { if (!adjusting) render(false); }
            public void insertUpdate(DocumentEvent e) { if (!adjusting) render(false); }
            public void removeUpdate(DocumentEvent e) { if (!adjusting) render(false); }
        });
    }

    public List<Pull> pulls() { return pulls; }

    public boolean mine() { return getSelectedIndex() == 1; }

    public Pull active() { return active; }

    // True while reopening a review whose first load found it had changed.
    public boolean retrying() { return retrying; }

    public boolean isEmpty() { return pulls.isEmpty() && authored.isEmpty(); }

    public void authored(Map<String, Pull> rows, boolean retry) {
        if (authored == rows && !retry) {
            if (mine()) list.repaint();
            return;
        }
        authored = rows;
        if (mine()) refreshRows(retry, versions.getSelectedItem());
    }

    public boolean openAuthor(String key) {
        setSelectedIndex(1);
        if (!search.getText().isEmpty()) search.setText("");
        if (versions.getSelectedIndex() > 0) versions.setSelectedIndex(0);
        var row = authored.get(key);
        if (row != null) list.setSelectedValue(row, true);
        return row != null;
    }

    public void display(List<Pull> pulls, boolean retry, BiConsumer<Pull, Pull> prepare) {
        var previous = HashMap.<String, Pull>newHashMap(this.pulls.size());
        for (var old : this.pulls) previous.put(old.key, old);
        for (var p : pulls) {
            var old = previous.get(p.key);
            if (old == p) continue;
            if (old != null && !old.me.equals(p.me)) old = null;
            if (old != null) {
                if (old.newCommits && old.filesSinceReview != null && old.filesSinceReview >= 0 && p.sameComparison(old))
                    p.filesSinceReview = old.filesSinceReview;
                p.unreadComments = old.unreadComments || p.comments > old.comments;
                p.unreadCommits = old.unreadCommits || !p.head.equals(old.head);
            }
            prepare.accept(p, old);
        }
        this.pulls = pulls;
        if (!mine()) refreshRows(retry, versions.getSelectedItem());
    }

    private void refreshRows(boolean retry, Object old) {
        adjusting = true;
        versions.removeAllItems();
        versions.addItem("All versions");
        (mine() ? authored.values() : pulls).stream().map(Pull::version).distinct().sorted().forEach(versions::addItem);
        versions.setSelectedItem(old);
        // An incremental check keeps the same Pull instance for every unchanged row.
        render(active == null);
        // render reselects by PR key. Its asynchronous load may recover only once.
        retrying = retry;
    }

    public void render(boolean reload) {
        adjusting = true;
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        boolean mine = mine();
        int group = mine ? -1 : filter.getSelectedIndex();
        Object version = versions.getSelectedIndex() <= 0 ? null : versions.getSelectedItem();
        var rows = mine ? authored.values() : pulls;
        var visible = rows.stream().filter(p -> switch (group) {
            case 0 -> p.pinned || p.pending();
            case 2 -> p.draft;
            case 3 -> p.reviewed;
            case 4 -> p.approved;
            case 5 -> p.newCommits;
            default -> true;
        }).filter(p -> version == null || p.version().equals(version))
          .filter(p -> query.isEmpty() || (p.key + " " + p.title + " " + p.source + " " + p.target + " " + p.author)
              .toLowerCase(Locale.ROOT).contains(query))
          .sorted(mine ? Comparator.comparing(p -> !p.unreadComments) : Pull.order(order.getSelectedIndex() == 1))
          .toArray(Pull[]::new);
        // Every card has three single-line rows. Let Swing measure one at the current UI scale.
        list.setPrototypeCellValue(visible.length == 0 ? null : visible[0]);
        list.setListData(visible);
        count.setText(visible.length + " of " + rows.size() + (mine ? " authored" : " assigned"));
        if (active != null) {
            for (int i = 0; i < visible.length; i++) {
                if (active.key.equals(visible[i].key)) {
                    list.setSelectedIndex(i);
                    list.ensureIndexIsVisible(i);
                    break;
                }
            }
        }
        adjusting = false;
        if (reload || active != list.getSelectedValue()) changeSelection();
        else if (active != null) updated.accept(active);
    }

    private void changeSelection() {
        retrying = false;
        active = list.getSelectedValue();
        select.accept(active);
    }
}
