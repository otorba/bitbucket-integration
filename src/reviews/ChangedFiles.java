package reviews;

import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.*;
import java.util.HashMap;
import java.util.List;
import static reviews.Bitbucket.Change;

final class ChangedFiles extends JTree {
    ChangedFiles(JButton diff, JButton preview, JButton inline) {
        setRootVisible(false);
        setShowsRootHandles(true);
        setRowHeight(0);
        setToggleClickCount(2);
        setCellRenderer(new FileRenderer());
        getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        addTreeSelectionListener(e -> {
            var file = selectedFile();
            diff.setEnabled(file != null);
            inline.setEnabled(file != null);
            preview.setEnabled(file != null && file.path().matches("(?i).*\\.(md|markdown)$"));
        });
        addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) &&
                    getPathForLocation(e.getX(), e.getY()) != null) diff.doClick();
            }
        });
        getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "open");
        getActionMap().put("open", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                var path = getSelectionPath();
                if (selectedFile() != null) diff.doClick();
                else if (isExpanded(path)) collapsePath(path);
                else if (path != null) expandPath(path);
            }
        });
    }

    Change selectedFile() {
        var node = (DefaultMutableTreeNode) getLastSelectedPathComponent();
        return node != null && node.getUserObject() instanceof Change file ? file : null;
    }

    void display(List<Change> files) {
        var root = new DefaultMutableTreeNode();
        var folders = new HashMap<String, DefaultMutableTreeNode>();
        for (var file : files) {
            int slash = file.path().lastIndexOf('/');
            var parent = slash < 0 ? root : folders.computeIfAbsent(file.path().substring(0, slash), path -> {
                var folder = new DefaultMutableTreeNode(path);
                root.add(folder);
                return folder;
            });
            parent.add(new DefaultMutableTreeNode(file, false));
        }
        setModel(new DefaultTreeModel(root));
        for (int i = 0; i < getRowCount(); i++) expandRow(i);
        if (!files.isEmpty()) setSelectionPath(new TreePath(root.getFirstLeaf().getPath()));
    }

    private static final class FileRenderer extends DefaultTreeCellRenderer {
        FileRenderer() {
            putClientProperty("html.disable", true);
            setBorder(JBUI.Borders.empty(3, 0));
        }

        @Override public Component getTreeCellRendererComponent(JTree tree, Object node, boolean selected,
                boolean expanded, boolean leaf, int row, boolean focus) {
            var value = ((DefaultMutableTreeNode) node).getUserObject();
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus);
            setBackgroundNonSelectionColor(tree.getBackground());
            if (value instanceof Change file) {
                String name = file.path().substring(file.path().lastIndexOf('/') + 1);
                String from = file.oldPath().equals(file.path()) ? "" : "   ← " + file.oldPath();
                setText(name + from + "     " + file.type());
                if (!selected) setForeground(switch (file.type()) {
                    case "ADD" -> ReviewPanel.GREEN;
                    case "DELETE" -> ReviewPanel.RED;
                    default -> JBColor.namedColor("Link.activeForeground", new JBColor(0x2359A1, 0x7FB4FF));
                });
            }
            return this;
        }
    }
}
