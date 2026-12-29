package reviews;

import java.util.concurrent.*;

final class RetentionChecks {
    static void run() throws Exception {
        var cache = new ReadCache<String, String>(2, 6, (key, value) -> value.length());
        cache.get("a", () -> "aaa");
        cache.get("b", () -> "bb");
        assert cache.peek("a").equals("aaa");
        cache.get("c", () -> "c");
        assert cache.peek("b") == null && cache.peek("a") != null : "Entry cap ignored recent use";
        cache.get("d", () -> "dddddd");
        assert cache.peek("a") == null && cache.peek("c") == null : "Weight limit exceeded";
        assert cache.get("huge", () -> "toolarge").equals("toolarge");
        assert cache.peek("huge") == null && cache.peek("d") != null;
        cache.limits(2, 0);
        assert cache.peek("d") == null;
        cache.limits(2, 6);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(() -> cache.get("a", () -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return "old";
            }));
            assert started.await(5, TimeUnit.SECONDS);
            cache.clear();
            cache.get("a", () -> "new");
            release.countDown();
            assert late.get().equals("old") && cache.peek("a").equals("new") : "Invalidated load replaced a new value";
            cache.replace("a", late.get(), "late");
            assert cache.peek("a").equals("new") : "Late tab replaced newer contents";
            cache.replace("a", cache.peek("a"), "toolarge");
            assert cache.peek("a") == null : "Tab data exceeded the payload budget";
        }
    }
}
