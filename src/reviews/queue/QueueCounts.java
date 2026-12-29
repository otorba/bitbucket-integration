package reviews.queue;

import javax.swing.*;
import java.awt.event.HierarchyEvent;
import java.util.concurrent.Future;
import java.util.function.BiFunction;
import java.util.function.IntConsumer;
import reviews.model.Pull;

// All state belongs to the Swing thread. The session runs one count at a time in its background pool.
public final class QueueCounts {
    private final JList<Pull> queue;
    private final BiFunction<Pull, IntConsumer, Future<?>> load;
    private final Timer delay;
    private Future<?> request;
    private int cursor, last, pendingRow, generation;
    private boolean disposed;

    public QueueCounts(JList<Pull> queue, BiFunction<Pull, IntConsumer, Future<?>> load) {
        this.queue = queue;
        this.load = load;
        delay = new Timer(150, e -> visibleRows(queue.getFirstVisibleIndex(), queue.getLastVisibleIndex()));
        delay.setRepeats(false);
        ((JViewport) queue.getParent()).addChangeListener(e -> schedule());
        queue.addPropertyChangeListener("model", e -> {
            cancel();
            schedule();
        });
        queue.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) schedule();
        });
        schedule();
    }

    private void schedule() {
        if (disposed) return;
        if (queue.isShowing()) delay.restart();
        else {
            delay.stop();
            cancel();
        }
    }

    public void visibleRows(int first, int last) {
        if (disposed) return;
        this.cursor = first;
        this.last = last;
        if (request != null) {
            if (pendingRow >= first && pendingRow <= last) return;
            cancel();
        }
        next();
    }

    private void next() {
        while (cursor >= 0 && cursor <= last) {
            int row = cursor++;
            var pull = queue.getModel().getElementAt(row);
            if (!pull.newCommits || pull.filesSinceReview != null) continue;
            pendingRow = row;
            int ticket = ++generation;
            request = load.apply(pull, count -> {
                if (ticket != generation) return;
                request = null;
                // Opening the comparison may already have supplied an authoritative count.
                if (pull.filesSinceReview == null) pull.filesSinceReview = count;
                queue.repaint(queue.getCellBounds(row, row));
                if (!delay.isRunning()) next();
            });
            return;
        }
    }

    private void cancel() {
        if (request == null) return;
        generation++;
        request.cancel(true);
        request = null;
    }

    public void dispose() {
        disposed = true;
        delay.stop();
        cancel();
    }
}
