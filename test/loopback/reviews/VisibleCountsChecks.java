package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;
import static reviews.SwingFixture.*;

final class VisibleCountsChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var changed = samplePull(REQUEST.replace("UNAPPROVED", "APPROVED"));
            var done = new java.util.concurrent.CountDownLatch(1);
            var cleanup = new java.util.concurrent.atomic.AtomicReference<Runnable>();
            int start = site.calls.size();
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                try {
                    javax.swing.SwingUtilities.invokeAndWait(() -> {
                        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                        var loader = new QueueCounts(panel.queue, (pull, callback) -> pool.submit(() -> {
                            int count = api.countSinceReview(pull);
                            javax.swing.SwingUtilities.invokeLater(() -> {
                                callback.accept(count);
                                done.countDown();
                            });
                            return null;
                        }));
                        // Mount the production queue alone. Rider's diff tree needs a running IDE application.
                        var list = new javax.swing.JPanel(new java.awt.BorderLayout());
                        list.add(javax.swing.SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, panel.queue));
                        list.setSize(440, 265);
                        list.addNotify();
                        cleanup.set(() -> { loader.dispose(); list.removeNotify(); });
                        panel.display(List.of(changed));
                        panel.filter.setSelectedItem("New commits");
                        layout(list);
                        assert panel.queue.isShowing() && panel.queue.getFirstVisibleIndex() == 0;
                        assert panel.queue.getSelectedIndex() == -1;
                    });
                    assert done.await(5, java.util.concurrent.TimeUnit.SECONDS) : "Visible queue never loaded a count";
                    assert Presentation.flags(changed).startsWith("1 file since review");
                    assert site.calls.size() - start == 2 : "Expected just commit and range metadata";
                } finally {
                    if (cleanup.get() != null) javax.swing.SwingUtilities.invokeAndWait(cleanup.get());
                }
            }
        }
    }
}
