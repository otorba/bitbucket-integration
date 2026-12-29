package reviews;

import java.util.*;
import reviews.queue.QueueCounts;
import reviews.queue.QueueRow;
import static reviews.ReviewSamples.*;
import static reviews.SwingFixture.*;

final class VisibleCountsChecks {
    static void run() throws Exception {
        whenFilteredQueueBecomesVisible_countsWithoutOpeningReview();
    }

    private static void whenFilteredQueueBecomesVisible_countsWithoutOpeningReview() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            var changed = samplePull(REQUEST.replace("UNAPPROVED", "APPROVED"));
            var done = new java.util.concurrent.CountDownLatch(1);
            var cleanup = new java.util.concurrent.atomic.AtomicReference<Runnable>();
            int start = site.calls.size();
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                try {
                    var owner = new ReviewPanel[1];

                    // Act
                    javax.swing.SwingUtilities.invokeAndWait(() -> {
                        var panel = owner[0] = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                        var loader = new QueueCounts(panel.queue.list, (pull, callback) -> pool.submit(() -> {
                            int count = api.countSinceReview(pull);
                            javax.swing.SwingUtilities.invokeLater(() -> {
                                callback.accept(count);
                                done.countDown();
                            });
                            return null;
                        }));
                        // Mount the production queue alone. Rider's diff tree needs a running IDE application.
                        var list = new javax.swing.JPanel(new java.awt.BorderLayout());
                        list.add(javax.swing.SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, panel.queue.list));
                        list.setSize(440, 265);
                        list.addNotify();
                        cleanup.set(() -> { loader.dispose(); list.removeNotify(); });
                        panel.display(List.of(changed));
                        panel.queue.filter.setSelectedItem("New commits");
                        layout(list);
                    });
                    boolean completed = done.await(5, java.util.concurrent.TimeUnit.SECONDS);

                    // Assert
                    javax.swing.SwingUtilities.invokeAndWait(() -> {
                        var panel = owner[0];
                        assert panel.queue.list.isShowing() && panel.queue.list.getFirstVisibleIndex() == 0;
                        assert panel.queue.list.getSelectedIndex() == -1;
                    });
                    assert completed : "Visible queue never loaded a count";
                    assert QueueRow.flags(changed).startsWith("1 file since review");
                    assert site.calls.size() - start == 2 : "Expected just commit and range metadata";
                } finally {
                    if (cleanup.get() != null) javax.swing.SwingUtilities.invokeAndWait(cleanup.get());
                }
            }
        }
    }
}
