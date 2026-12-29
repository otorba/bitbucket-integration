package reviews;

import java.io.IOException;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static reviews.ReviewSamples.*;

final class FileContentChecks {
    static void run() throws Exception {
        fileSides();
        reuseFiles();
        responseSizes();
    }

    private static void fileSides() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var move = d.files().getFirst();
            assert api.file(d, move).equals(new Bitbucket.FilePair("before", "after"));
            assert api.file(d, d.files().get(1)).equals(new Bitbucket.FilePair("", "# Plan"));
            assert api.file(d, d.files().get(2)).equals(new Bitbucket.FilePair("before", ""));
        }
    }

    private static void reuseFiles() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var d = client.details(site.assigned());
            var move = d.files().getFirst();
            int start = site.calls.size();
            assert client.preview(d, move).equals("after");
            assert client.file(d, move).equals(new Bitbucket.FilePair("before", "after"));
            assert client.file(d, move).equals(new Bitbucket.FilePair("before", "after"));
            assert site.calls.size() - start == 2 : "Preview and two diffs downloaded " + (site.calls.size() - start) + " file bodies";
            start = site.calls.size();
            assert client.countSinceReview(d.pull()) == 1;
            var range = client.sinceReview(d, ignored -> {});
            assert client.sinceReview(d, ignored -> {}).files().equals(range.files());
            assert site.calls.size() - start == 2 : "Queue count and two comparisons took " + (site.calls.size() - start) + " reads";
            start = site.calls.size();
            assert client.file(range, range.files().getFirst()).equals(new Bitbucket.FilePair("last reviewed", "after"));
            assert site.calls.size() == start + 1 : "Expected only the other base";
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                panel.display(List.of(d.pull()));
                panel.queue.setSelectedIndex(0);
                panel.tabs.setSelectedIndex(1);
                var discussion = new Presentation.Discussion(d.threads());
                panel.details(d, d, "", discussion, null);
                panel.files.select(d.files().getLast());
                panel.since.doClick(0);
                panel.comparison(range, null);
                panel.queue.clearSelection();
                panel.queue.setSelectedIndex(0);
                panel.details(d, panel.initial(client, d), "", discussion, null);
                assert panel.since.isSelected() && panel.selected.files() == range.files();
                panel.since.doClick(0);
                panel.comparison(d, null);
                assert panel.files.selectedFile() == d.files().getLast();
            });
            client.clearCaches();
            site.rangeSize = 2500;
            assert client.countSinceReview(d.pull()) == site.rangeSize && client.cachedRange(d) == null;
            var large = client.sinceReview(d, ignored -> {});
            assert large.files().size() == site.rangeSize && client.cachedRange(d).files() == large.files();
        }
    }

    private static void responseSizes() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var p = site.assigned();
            var d = api.details(p);
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            var added = d.files().get(1);
            site.raw = "a".repeat(4 << 20).getBytes(UTF_8);
            long bytes = bean.getCurrentThreadAllocatedBytes();
            assert api.file(d, added).after().length() == site.raw.length;
            long fileBytes = bean.getCurrentThreadAllocatedBytes() - bytes;
            // This fixture deliberately changes bytes at the same immutable URL.
            api.clearCaches();
            site.raw = Arrays.copyOf(site.raw, site.raw.length + 1);
            try { api.file(d, added); throw new AssertionError("Oversized file accepted"); }
            catch (IOException expected) { assert expected.getMessage().contains("4 MiB") : expected; }
            site.raw = new byte[]{65, 0, 66};
            try { api.file(d, added); throw new AssertionError("Binary accepted"); }
            catch (IOException expected) { assert expected.getMessage().contains("Binary"); }
            site.raw = new byte[]{(byte) 0xc3};
            try { api.file(d, added); throw new AssertionError("Truncated UTF-8 accepted"); }
            catch (java.nio.charset.CharacterCodingException expected) { }
            site.raw = "€ and 𐐷".getBytes(UTF_8);
            assert api.file(d, added).after().equals("€ and 𐐷");
            site.raw = null;
            api.clearCaches();
            site.fullPage = CHANGE + " ".repeat(1 << 20);
            bytes = bean.getCurrentThreadAllocatedBytes();
            assert api.details(d.pull()).files().equals(d.files());
            System.out.printf(Locale.ROOT, "Client thread allocated %.1f MiB for 4 MiB text, %.1f MiB for details with 1 MiB padding%n",
                fileBytes / 1048576.0, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
            site.fullPage = CHANGE + " ".repeat(16 << 20);
            try { api.details(d.pull()); throw new AssertionError("Oversized page accepted"); }
            catch (IOException expected) { assert expected.getMessage().contains("16 MiB") : expected; }
            site.fullPage = CHANGE;
            int start = site.calls.size();
            assert api.preview(d, d.files().getFirst()).equals("after");
            assert api.preview(d, added).equals("# Plan");
            assert api.preview(d, d.files().getLast()).equals("before");
            // An unrelated build request from the rejected oversized page can still reach the server.
            long downloads = site.calls.subList(start, site.calls.size()).stream().filter(c -> c.contains("/raw/")).count();
            assert downloads == 3 : "Three previews requested " + downloads + " file bodies";
        }
    }
}
