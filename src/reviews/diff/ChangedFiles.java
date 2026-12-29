package reviews.diff;

import com.google.gson.JsonObject;
import com.intellij.icons.AllIcons;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.ui.*;
import javax.swing.*;
import javax.swing.tree.*;
import java.awt.event.*;
import java.util.*;
import reviews.model.Change;
import reviews.model.Details;
import reviews.model.Json;
import reviews.ui.Controls;

public final class ChangedFiles extends CheckboxTreeBase {
    public final JButton next = new JButton("Next unreviewed");
    private static final int EXPAND_ALL_LIMIT = 500;
    private static final class Folder extends CheckedTreeNode {
        final int index;
        Folder(String name, int index) {
            super(name);
            this.index = index;
            setEnabled(false);
        }
    }

    public record Position(int selected, BitSet expanded) {}

    public Position position() {
        var expanded = new BitSet();
        var paths = getExpandedDescendants(new TreePath(getModel().getRoot()));
        if (paths != null) while (paths.hasMoreElements()) {
            if (paths.nextElement().getLastPathComponent() instanceof Folder folder) expanded.set(folder.index);
        }
        return new Position(getLastSelectedPathComponent() instanceof FileNode node ? node.position : -1, expanded);
    }

    private static final class FileNode extends CheckedTreeNode {
        int position;
        FileNode(Change file) { super(file); }
        Change file() { return (Change) getUserObject(); }
    }

    private Map<String, FileNode> nodes = Map.of();
    private Map<String, Change> renamed;
    private FileNode[] order = new FileNode[0];
    private final BitSet reviewed = new BitSet();
    private boolean revealAfterLayout;

    public ChangedFiles(JButton diff, JButton preview, JButton inline) {
        super(new FileRenderer(), new CheckedTreeNode(), new CheckPolicy(false, false, false, false));
        setRootVisible(false);
        setShowsRootHandles(true);
        setRowHeight(0);
        getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        addTreeSelectionListener(e -> {
            var file = selectedFile();
            diff.setEnabled(file != null);
            inline.setEnabled(file != null);
            preview.setEnabled(file != null && file.path().matches("(?i).*\\.(md|markdown)$"));
            updateNext();
        });
        addCheckboxTreeListener(new CheckboxTreeListener() {
            @Override public void nodeStateChanged(CheckedTreeNode node) {
                if (node instanceof FileNode leaf) {
                    reviewed.set(leaf.position, leaf.isChecked());
                    updateNext();
                    firePropertyChange("fileReviewed", null, leaf.file());
                }
            }

            @Override public void mouseDoubleClicked(CheckedTreeNode node) {
                if (node.getUserObject() instanceof Change) diff.doClick();
            }
        });
        next.addActionListener(e -> {
            var file = nextAfter(selectedFile());
            if (file != null) {
                select(file);
                diff.doClick();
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

    private void updateNext() {
        next.setEnabled(hasNext(selectedFile()));
        next.setToolTipText(progress());
    }

    public String progress() { return reviewed.cardinality() + " of " + nodes.size() + " files reviewed locally"; }

    public Change selectedFile() {
        var node = (CheckedTreeNode) getLastSelectedPathComponent();
        return node != null && node.getUserObject() instanceof Change file ? file : null;
    }

    public Change fileForAnchor(JsonObject anchor) {
        String path = Json.str(anchor, "path");
        if (renamed != null) {
            var old = renamed.get(path);
            if (old != null && old.matches(anchor)) return old;
        }
        var node = nodes.get(path);
        return node != null && node.file().matches(anchor) ? node.file() : null;
    }

    public void select(Change file) {
        var path = new TreePath(nodes.get(file.path()).getPath());
        setSelectionPath(path);
        if (isShowing()) scrollPathToVisible(path);
        else {
            // A jump from Discussion can expand a folder before the viewport knows its new height.
            revealAfterLayout = true;
            revalidate();
        }
    }

    @Override public void doLayout() {
        super.doLayout();
        if (revealAfterLayout && getHeight() > 0) {
            revealAfterLayout = false;
            var bounds = getPathBounds(getSelectionPath());
            if (bounds != null) {
                // Leave context above and below when the status bar or tab toolbar changes height.
                int height = getParent().getHeight();
                bounds.grow(0, Math.max(0, (height - bounds.height) / 2));
                scrollRectToVisible(bounds);
            }
        }
    }

    public boolean reviewed(Change file) { return nodes.get(file.path()).isChecked(); }

    public void setReviewed(Change file, boolean value) { setNodeState(nodes.get(file.path()), value); }

    public boolean hasNext(Change current) {
        return nextAfter(current) != null;
    }

    public int position(Change file) { return nodes.get(file.path()).position; }

    public Change nextAfter(Change current) {
        int position = current == null ? -1 : position(current);
        int next = reviewed.nextClearBit(position + 1);
        if (next >= order.length) next = reviewed.nextClearBit(0);
        return next < order.length && next != position ? order[next].file() : null;
    }

    private static String revision(Details d) { return d.from() + ".." + d.to(); }

    public void save(PropertiesComponent prefs, String key, Details d) {
        if (reviewed.isEmpty()) {
            prefs.setList(key, null);
            return;
        }
        var values = new ArrayList<String>(reviewed.cardinality() + 1);
        values.add(revision(d));
        for (int i = reviewed.nextSetBit(0); i >= 0; i = reviewed.nextSetBit(i + 1))
            values.add(order[i].file().path());
        prefs.setList(key, values);
    }

    public void display(Details d, List<String> saved) {
        display(d, saved, null);
    }

    public void display(Details d, List<String> saved, Position position) {
        int size = d == null ? 0 : d.files().size();
        nodes = HashMap.newHashMap(size);
        renamed = null;
        order = new FileNode[size];
        reviewed.clear();
        var root = new CheckedTreeNode();
        var folders = new HashMap<String, CheckedTreeNode>();
        if (d != null) {
            var paths = saved != null && !saved.isEmpty() && revision(d).equals(saved.getFirst())
                ? new HashSet<>(saved.subList(1, saved.size())) : Set.<String>of();
            for (var file : d.files()) {
                int slash = file.path().lastIndexOf('/');
                var parent = slash < 0 ? root : folders.computeIfAbsent(file.path().substring(0, slash), path -> {
                    var folder = new Folder(path, root.getChildCount());
                    root.add(folder);
                    return folder;
                });
                var node = new FileNode(file);
                node.setChecked(paths.contains(file.path()));
                nodes.put(file.path(), node);
                if (!file.oldPath().equals(file.path())) {
                    if (renamed == null) renamed = new HashMap<>();
                    renamed.putIfAbsent(file.oldPath(), file);
                }
                parent.add(node);
            }
        }
        // A folder can recur on later API pages. Index leaves in tree order, including collapsed folders.
        int index = 0;
        for (var children = root.depthFirstEnumeration(); children.hasMoreElements();) {
            if (children.nextElement() instanceof FileNode node) {
                node.position = index;
                if (node.isChecked()) reviewed.set(index);
                order[index++] = node;
            }
        }
        setModel(new DefaultTreeModel(root));
        if (position != null) {
            var bits = position.expanded;
            for (int i = bits.nextSetBit(0); i >= 0 && i < root.getChildCount(); i = bits.nextSetBit(i + 1))
                expandPath(new TreePath(((CheckedTreeNode) root.getChildAt(i)).getPath()));
        } else if (size <= EXPAND_ALL_LIMIT) {
            for (var folder : folders.values()) expandPath(new TreePath(folder.getPath()));
        }
        if (size > 0 && (position == null || position.selected >= 0))
            select(order[position != null && position.selected < size ? position.selected : 0].file());
        revealAfterLayout = false;
        updateNext();
    }

    private static final class FileRenderer extends CheckboxTreeCellRendererBase {
        @Override public void customizeRenderer(JTree tree, Object node, boolean selected,
                boolean expanded, boolean leaf, int row, boolean focus) {
            var value = ((CheckedTreeNode) node).getUserObject();
            var text = getTextRenderer();
            getThreeStateCheckBox().setVisible(value instanceof Change);
            if (value instanceof Change file) {
                var color = switch (file.type()) {
                    case "ADD" -> Controls.GREEN;
                    case "DELETE" -> Controls.RED;
                    default -> JBColor.namedColor("Link.activeForeground", new JBColor(0x2359A1, 0x7FB4FF));
                };
                text.append(file.path().substring(file.path().lastIndexOf('/') + 1),
                    new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, color));
                if (!file.oldPath().equals(file.path())) text.append("   ← " + file.oldPath(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                text.append("    " + file.type(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            } else if (value instanceof String path) {
                text.setIcon(AllIcons.Nodes.Folder);
                text.append(path);
            }
        }
    }
}
