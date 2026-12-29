package reviews;

import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class SelectionRefreshChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;

            var queue = client.inbox().pulls();
            var loads = new ArrayList<Pull>();
            var refreshes = new java.util.concurrent.atomic.AtomicInteger();
            var owner = new ReviewPanel[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = owner[0] = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.setSelectedIndex(0);
            });
            var panel = owner[0];
            var old = loads.getLast();
            site.current = REQUEST.replace("target", "updated-target");
            int start = site.calls.size();
            try { client.overview(old, 1); throw new AssertionError("Displayed the obsolete target"); }
            catch (IOException mismatch) {
                javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
            }
            assert refreshes.get() == 1 : "Target moved but the queue requested " + refreshes + " refreshes";
            assert site.calls.size() == start + 1 && client.cached(old) == null;
            site.dashboard = site.current;
            var latest = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(latest, true));
            var selected = loads.getLast();
            assert old.key.equals(selected.key) && selected.base.equals("updated-target");
            var result = client.overview(selected, 1);
            assert result.data().pull().sameComparison(selected) && client.cached(selected) == result;
            // The server can advance again while the refreshed row is opening.
            var rows = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.display(rows);
                panel.details(result.data(), result.data(), result.html(), result.discussion(), null);
            });
            site.current = REQUEST.replace("target", "second-update");
            for (int attempt = 0; attempt < 2; attempt++) {
                try { client.overview(loads.getLast(), 1); throw new AssertionError("Used stale details"); }
                catch (IOException mismatch) {
                    javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
                }
                assert refreshes.get() == 2 : "Repeated mismatch started a refresh loop";
                assert panel.full == null && !panel.approve.isEnabled();
                if (attempt == 0) {
                    var stale = client.inbox().pulls();
                    javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(stale, true));
                }
            }
            assert panel.status.getText().contains("changed");
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.display(rows);
                panel.loadFailed(new IOException("Connection lost"), refreshes::incrementAndGet);
                assert panel.status.getText().equals("Connection lost") && refreshes.get() == 2;
            });
            site.current = site.dashboard = REQUEST.replace("OPEN", "MERGED");
            try { client.overview(loads.getLast(), 1); throw new AssertionError("Opened a merged PR"); }
            catch (IOException mismatch) {
                javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
            }
            assert refreshes.get() == 3;
            var remaining = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(remaining, true));
            assert loads.getLast() == null && panel.pulls().isEmpty();
            assert site.calls.subList(start, site.calls.size()).stream().allMatch(call -> call.startsWith("GET "));
        }
    }
}
