package reviews.worktree;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.function.Consumer;
import javax.swing.*;
import reviews.worktree.Comparison.*;
import static reviews.ui.Controls.*;

// Keeps the comparison with the parent branch current while the tool window is visible. All state belongs to the Swing thread.
final class WorkingTreePanel extends JPanel implements Disposable {
    private static final int DELAY = 300, SYNC = 2_000, LISTED_CONFLICTS = 10;

    // Git and Rider's change tree. Results return on the Swing thread.
    interface Source {
        void load(Consumer<Comparison> done);
        // Looks for files changed outside Rider, which otherwise go unnoticed until its window is activated.
        void sync();
        void chooseParent(JComponent owner, Runnable done);
        Tree tree(Diff diff);
    }

    interface Tree extends Disposable {
        JComponent component();
        void show(Diff diff);
    }

    private final Source source;
    final JLabel status = label("Comparing with the parent branch…");
    final JLabel conflicts = label("Conflicts");
    final JButton choose = new JButton();
    final Timer delay = new Timer(DELAY, e -> load());
    final Timer sync;
    private Tree tree;
    private Diff shown;
    private long started;
    private boolean loading, changed, disposed;

    WorkingTreePanel(Source source) {
        super(new BorderLayout());
        this.source = source;
        delay.setRepeats(false);
        sync = new Timer(SYNC, e -> source.sync());
        conflicts.setIcon(AllIcons.General.Warning);
        conflicts.setForeground(AMBER);
        conflicts.setVisible(false);
        choose.setVisible(false);
        choose.addActionListener(e -> source.chooseParent(choose, this::refresh));
        add(row(status, conflicts, choose), BorderLayout.NORTH);
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) sync.start();
            else sync.stop();
            refresh();
        });
    }

    // Files or branches changed. A burst of edits shares one comparison, and a hidden window waits until it is shown.
    void changed() {
        changed = true;
        if (!disposed && !loading) delay.start();
    }

    private void refresh() {
        changed = true;
        load();
    }

    private void load() {
        delay.stop();
        if (disposed || loading || !isShowing()) return;
        changed = false;
        loading = true;
        started = System.nanoTime();
        source.load(this::loaded);
    }

    private void loaded(Comparison next) {
        if (disposed) return;
        loading = false;
        // Wait at least as long as Git took, so constant edits in a large repository leave it idle half of the time.
        delay.setInitialDelay((int) Math.max(DELAY, (System.nanoTime() - started) / 1_000_000));
        switch (next) {
            case Diff diff -> show(diff);
            case Failure failure -> status.setText(failure.text());
            case Notice notice -> {
                clear();
                status.setText(notice.text());
                choose.setText("Select parent branch…");
                choose.setVisible(notice.choose());
            }
        }
        if (changed) changed();
    }

    private void show(Diff diff) {
        if (shown != null && !shown.sameBranches(diff)) clear();
        status.setText("Parent " + diff.parent());
        choose.setText("Change parent…");
        choose.setVisible(true);
        int count = diff.conflicts().size();
        conflicts.setVisible(count != 0);
        // Rider renders tooltips as HTML, and file names come from other people's branches.
        conflicts.setToolTipText(count == 0 ? null : "<html>" + StringUtil.escapeXmlEntities(
            "Merging " + diff.mergeRef() + " needs manual resolution in " + count + (count == 1 ? " file: " : " files: ") +
            String.join(", ", diff.conflicts().subList(0, Math.min(count, LISTED_CONFLICTS))) +
            (count > LISTED_CONFLICTS ? "…" : "")) + "</html>");
        if (shown == null || !shown.sameFiles(diff)) {
            if (tree == null) {
                tree = source.tree(diff);
                add(tree.component());
            }
            tree.show(diff);
        }
        shown = diff;
        revalidate();
        repaint();
    }

    private void clear() {
        conflicts.setVisible(false);
        shown = null;
        if (tree == null) return;
        remove(tree.component());
        Disposer.dispose(tree);
        tree = null;
        revalidate();
        repaint();
    }

    @Override public void dispose() {
        disposed = true;
        delay.stop();
        sync.stop();
        clear();
    }
}
