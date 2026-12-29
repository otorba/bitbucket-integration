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
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        for (int i = 0; i < 10; i++) {
            panel.queue.setSelectedIndex(1);
            panel.tabs.setSelectedIndex(3);
            panel.discussion.resolved.setSelected(false);
            panel.queue.setSelectedIndex(0);
            if (i == 0) System.out.printf(Locale.ROOT, "First warm pair %.1f ms%n", (System.nanoTime() - start) / 1e6);
            assert panel.tabs.getSelectedIndex() == 1 : "Returning to Changes opened tab " + panel.tabs.getSelectedIndex();
            assert file.equals(panel.files.selectedFile()) && panel.files.isCollapsed(0) : "Lost file selection or expansion";
            assert panel.discussion.resolved.isSelected();
        }
        System.out.printf(Locale.ROOT, "20 warm switches averaged %.2f ms and %.3f MiB allocated per switch on EDT%n",
            (System.nanoTime() - start) / 20e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 20.0 / 1048576);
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
