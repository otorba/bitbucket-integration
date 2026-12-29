package reviews.drafts;

import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.util.List;

public final class DraftPanel extends JPanel {
    public final JButton add = new JButton("New comment…"), edit = new JButton("Edit…"), discard = new JButton("Discard…");
    public final JButton submit = new JButton("Submit review…");
    public final JBList<Drafts.Entry> list = new JBList<>();
    public final JTextArea preview = new JTextArea();
    private Drafts store;

    public DraftPanel() {
        super(new BorderLayout());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getEmptyText().setText("Choose Save draft in any comment form");
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        list.setCellRenderer((source, entry, index, selected, focused) -> {
            String title = (store.warning(entry).isEmpty() ? "" : "⚠  ") + (entry.task() ? "Task  ·  " : "") + entry.target();
            return renderer.getListCellRendererComponent(source, title, index, selected, focused);
        });
        preview.setEditable(false);
        preview.setLineWrap(true);
        preview.setWrapStyleWord(true);
        preview.setMargin(JBUI.insets(8));
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JBScrollPane(list), new JBScrollPane(preview));
        split.setResizeWeight(0.38);
        split.getLeftComponent().setPreferredSize(JBUI.size(210, 100));
        split.getRightComponent().setPreferredSize(JBUI.size(340, 100));
        add(split);
        var bar = new JPanel(new FlowLayout(FlowLayout.LEADING));
        bar.add(add);
        bar.add(edit);
        bar.add(discard);
        bar.add(submit);
        add(bar, BorderLayout.SOUTH);
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) selection();
        });
        selection();
    }

    public void display(Drafts store, List<Drafts.Entry> entries) {
        this.store = store;
        submit.setEnabled(!entries.isEmpty() && entries.stream().allMatch(entry -> store.warning(entry).isEmpty()));
        int previous = list.getSelectedIndex();
        list.setValueIsAdjusting(true);
        try {
            list.setListData(entries.toArray(Drafts.Entry[]::new));
            if (!entries.isEmpty()) list.setSelectedIndex(Math.clamp(previous, 0, entries.size() - 1));
        } finally {
            list.setValueIsAdjusting(false);
        }
    }

    private void selection() {
        var entry = list.getSelectedValue();
        String warning = entry == null ? "" : store.warning(entry);
        preview.setText(entry == null ? "" : warning.isEmpty() ? entry.text() : warning + "\n\n" + entry.text());
        preview.setCaretPosition(0);
        edit.setEnabled(entry != null);
        discard.setEnabled(entry != null);
    }
}
