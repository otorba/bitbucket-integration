package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;

final class AuthoredActivityChecks {
    static void run() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;

            var mine = MINE.replace("42,", "44,");
            String path = "/projects/DEMO/repos/repo/pull-requests/44";
            site.authored = mine + "," + mine.replace("\"repo\"", "\"second\"");
            var first = client.authored(null);
            assert first.incoming().isEmpty() : "Historical comments triggered a badge";
            assert first.rows().size() == 2 && first.rows().containsKey("DEMO/repo#44")
                : "Expected both authored PRs and no reviewer assignments: " + first.rows();
            // Warm record equality and HTTP handling before measuring recurring allocations.
            assert client.authored(first).rows() == first.rows();
            int start = site.calls.size();
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long allocated = bean.getCurrentThreadAllocatedBytes();
            var quiet = first;
            for (int i = 0; i < 10; i++) quiet = client.authored(quiet);
            long bytes = bean.getCurrentThreadAllocatedBytes() - allocated;
            System.out.printf(Locale.ROOT, "Quiet author check: %d reads, %.1f KiB allocated on client thread per check%n",
                (site.calls.size() - start) / 10, bytes / 10240.0);
            assert quiet.rows() == first.rows() && quiet.incoming().isEmpty() && site.calls.size() == start + 20;
            assert site.calls.subList(start, site.calls.size()).stream().allMatch(c -> c.startsWith("GET ") && c.contains("role=AUTHOR"));
            site.authored = site.authored.replace("head", "new-tip");
            var pushed = client.authored(quiet);
            assert pushed.incoming().isEmpty() && pushed.rows().get("DEMO/repo#44").head.equals("new-tip");
            site.authored = mine.replace("commentCount\":2", "commentCount\":3");
            String reply = """
                {"isLastPage":true,"values":[{"action":"COMMENTED","commentAction":"ADDED",
                "comment":{"createdDate":1000,"author":{"name":"bob"},"comments":[
                {"createdDate":%d,"author":{"name":"Alice"}}]}}]}
                """;
            site.activities = reply.formatted(quiet.started() + 1);
            var own = client.authored(quiet);
            assert own.incoming().isEmpty() && own.rows().size() == 1 : "Own reply or closed PR triggered badge";
            site.authored = site.authored.replace("commentCount\":3", "commentCount\":4");
            site.activities = reply.formatted(own.started() + 1).replace("Alice", "bob");
            start = site.calls.size();
            var changed = client.authored(own);
            assert changed.incoming().equals(Map.of("DEMO/repo#44", "DEMO/repo#44  Review plan")) : "Missed a reply on my PR";
            assert site.calls.size() == start + 3 && site.calls.getLast().contains(path + "/activities?");
            var repeat = client.authored(changed);
            assert repeat.incoming().isEmpty() : "Repeated the same comment";
            assert repeat.rows() == changed.rows() : "Quiet poll replaced the dashboard";
            var row = repeat.rows().get("DEMO/repo#44");
            assert row.authored && row.description.isEmpty() && row.participants.isEmpty() && !row.pending();
            site.authored = mine.replace("commentCount\":2", "commentCount\":0").replace("openTaskCount\":1", "openTaskCount\":2");
            var tasks = client.authored(repeat).rows().get(row.key);
            assert Presentation.flags(tasks).equals("0 comments   ·   2 open tasks") : Presentation.flags(tasks);
            assert Presentation.flags(row).contains("4 comments   ·   1 open task") : Presentation.flags(row);
            site.authored = mine.replace("OPEN", "MERGED");
            assert client.authored(changed).rows().isEmpty();
        }
    }
}
