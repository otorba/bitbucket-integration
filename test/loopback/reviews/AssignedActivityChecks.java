package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;

final class AssignedActivityChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;

            String second = REQUEST.replace("42,", "43,");
            site.dashboard = REQUEST + "," + second;
            var queue = client.inbox().pulls();
            var first = queue.getFirst();
            var other = queue.getLast();
            var cached = client.overview(first, 1);
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long allocated = bean.getCurrentThreadAllocatedBytes();
            int start = site.calls.size();
            var update = client.inbox(queue);
            System.out.printf(Locale.ROOT, "Quiet two-page check: %d reads, %.1f KiB allocated on client thread%n",
                site.calls.size() - start, (bean.getCurrentThreadAllocatedBytes() - allocated) / 1024.0);
            assert site.calls.size() == start + 2 : "Quiet check fetched extra data: " + site.calls.subList(start, site.calls.size());
            assert update == null && client.fresh(cached, first) : "Quiet check reset the review";
            site.dashboard = second + "," + REQUEST;
            assert client.inbox(queue) == null : "Row ordering is not new activity";
            site.current = REQUEST.replace("commentCount\":2", "commentCount\":3");
            site.dashboard = site.current + "," + second;
            start = site.calls.size();
            var changed = client.inbox(queue).pulls();
            assert changed.getLast() == other : "Replaced an unrelated review";
            assert changed.getFirst().priority.equals(first.priority) && changed.getFirst().build.equals(first.build);
            assert site.calls.size() - start <= 3 : "Comment check reloaded builds or Jira";
            start = site.calls.size();
            var updated = client.overview(changed.getFirst(), 2);
            assert updated != cached && updated.data().files() == cached.data().files();
            assert site.calls.size() - start == 3 : "New comments must bypass the TTL and reuse commits and files";
            assert client.inbox(changed) == null;
            site.dashboard = site.current.replace("head", "new-tip") + "," + second;
            var pushed = client.inbox(changed).pulls();
            assert pushed.getFirst().head.equals("new-tip") && client.cached(pushed.getFirst()) == null;
            assert pushed.getLast() == other;
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.setSelectedValue(other, false);
                loads.clear();
                panel.display(changed);
                assert loads.isEmpty() : "New comment on another PR restarted the selected review";
                assert Presentation.flags(changed.getFirst()).contains("New comments") : "No new comment indicator";
                panel.display(pushed);
                var flags = Presentation.flags(pushed.getFirst());
                assert flags.contains("New comments") && flags.contains("New commits") : flags;
                panel.queue.setSelectedValue(changed.getLast(), false);
                panel.display(changed);
                panel.queue.setSelectedValue(changed.getFirst(), false);
                panel.details(updated.data(), updated.data(), updated.html(), updated.discussion(), null);
                panel.tabs.setSelectedIndex(2);
                assert !Presentation.flags(changed.getFirst()).contains("New comments");
            });
            site.dashboard = second;
            assert client.inbox(pushed).pulls().equals(List.of(other));
        }
    }
}
