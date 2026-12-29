package reviews;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import static reviews.ReviewSamples.*;

final class SwitchingChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;

            site.dashboard = REQUEST + "," + REQUEST.replace("42,", "43,");
            var pulls = client.inbox().pulls();
            int start = site.calls.size();
            Bitbucket.Overview first;
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var other = pool.submit(() -> client.overview(pulls.getFirst(), 2));
                first = client.overview(pulls.getFirst(), 0);
                assert first == other.get() : "Concurrent opens loaded separate reviews";
            }
            client.overview(pulls.getLast(), 1);
            var again = client.overview(pulls.getFirst(), 2);
            int reads = site.calls.size() - start;
            System.out.println("A → B → A detail requests: " + reads);
            assert reads == 10 : "Returning to the first review made " + (reads - 10) + " extra requests";
            javax.swing.SwingUtilities.invokeAndWait(() -> switchReviews(client, pulls));
            assert site.calls.size() - start == reads;
            assert again == first : "Repeated Markdown and discussion preparation";
            assert client.cached(pulls.getFirst()) == first && client.fresh(first, pulls.getFirst());
            for (var edit : List.of(REQUEST.replace("head", "new"), REQUEST.replace("target", "other"),
                    REQUEST.replace("old", "newReview"), REQUEST.replace("UNAPPROVED", "APPROVED"),
                    REQUEST.replace("fork", "otherFork"))) {
                assert client.cached(samplePull(edit)) == null;
            }
            assert client.cached(new Pull(JsonParser.parseString(REQUEST).getAsJsonObject(), "bob")) == null;
            var refreshed = client.inbox().pulls().getFirst();
            assert client.cached(refreshed) == first && !client.fresh(first, refreshed);
            start = site.calls.size();
            var update = client.overview(refreshed, 0);
            assert site.calls.size() - start == 3 : "Refresh should only check the PR, discussion and build";
            assert first.data().files() == update.data().files() && first.data().commits() == update.data().commits();
            site.failAt = 1;
            try { client.comment(refreshed, "loopback", false, null, null, 0, ""); throw new AssertionError(); }
            catch (IOException expected) { assert expected.getMessage().contains("503"); }
            assert client.cached(refreshed) == null : "Uncertain post left stale discussion";
            assert client.cached(pulls.getLast()) != null : "A write evicted an unrelated PR";
            client.overview(refreshed, 0);
            client.comment(refreshed, "loopback", false, null, null, 0, "");
            assert client.cached(refreshed) == null : "Posted comment left stale discussion";
        }
    }

    private static void switchReviews(Bitbucket client, List<Pull> pulls) {
        var owner = new ReviewPanel[1];
        var panel = owner[0] = new ReviewPanel(p -> {
            if (p == null) return;
            var review = client.cached(p);
            owner[0].details(review.data(), owner[0].initial(client, review.data()), review.html(), review.discussion(), null);
        }, (action, thread) -> {}, () -> {});
        panel.display(pulls);
        panel.queue.setSelectedIndex(0);
        panel.tabs.setSelectedIndex(1);
        var file = panel.full.files().get(1);
        panel.files.select(file);
        panel.files.collapseRow(0);
        panel.discussion.resolved.setSelected(true);
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long elapsed = 0, slowest = 0, firstPair = 0;
        long bytes = bean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 10; i++) {
            long start = System.nanoTime();
            panel.queue.setSelectedIndex(1);
            long outbound = System.nanoTime() - start;
            panel.tabs.setSelectedIndex(3);
            panel.discussion.resolved.setSelected(false);
            start = System.nanoTime();
            panel.queue.setSelectedIndex(0);
            long inbound = System.nanoTime() - start;
            elapsed += outbound + inbound;
            slowest = Math.max(slowest, Math.max(outbound, inbound));
            if (i == 0) firstPair = elapsed;
            assert panel.tabs.getSelectedIndex() == 1 : "Returning to Changes opened tab " + panel.tabs.getSelectedIndex();
            assert file.equals(panel.files.selectedFile()) && panel.files.isCollapsed(0) : "Lost file selection or expansion";
            assert panel.discussion.resolved.isSelected();
        }
        long allocated = bean.getCurrentThreadAllocatedBytes() - bytes;
        System.out.printf(Locale.ROOT, "20 warm selections on EDT: first pair %.2f ms, mean %.2f ms, slowest %.2f ms, " +
            "%.3f MiB allocated per switch including tab changes%n",
            firstPair / 1e6, elapsed / 20e6, slowest / 1e6, allocated / 20.0 / 1048576);
        panel.display(pulls);
        assert file.equals(panel.files.selectedFile()) && panel.files.isCollapsed(0);
        var model = panel.files.getModel();
        var current = panel.full;
        var updated = new Bitbucket.Details(current.pull(), current.from(), current.to(), current.files(),
            current.threads(), current.commits(), "Build failed", current.linearSinceReview());
        panel.details(updated, updated, "", panel.discussion.model, null);
        assert panel.files.getModel() == model : "Revalidation rebuilt an unchanged file tree";
        assert panel.selected.build().equals("Build failed");
    }
}
