package reviews.bitbucket;

import java.util.concurrent.*;

public final class RetentionChecks {
    public static void run() throws Exception {
        whenEntryLimitIsReached_evictsLeastRecentlyUsed();
        whenPayloadFillsBudget_evictsAllOlderEntries();
        whenPayloadIsOversized_returnsWithoutEvictingOtherEntries();
        whenBudgetIsDisabled_releasesExistingEntries();
        whenClearedDuringLoad_lateResultOnlyReachesOriginalCaller();
        whenTabFinishesAfterRefresh_keepsNewerValue();
        whenTabExceedsBudget_dropsCachedValue();
    }

    private static ReadCache<String, String> cache() {
        return new ReadCache<>(2, 6, (key, value) -> value.length());
    }

    private static void whenEntryLimitIsReached_evictsLeastRecentlyUsed() throws Exception {
        // Arrange
        var cache = cache();
        cache.get("a", () -> "aaa");
        cache.get("b", () -> "bb");
        var recent = cache.peek("a");

        // Act
        cache.get("c", () -> "c");

        // Assert
        assert recent.equals("aaa");
        assert cache.peek("b") == null && cache.peek("a").equals("aaa") && cache.peek("c").equals("c");
    }

    private static void whenPayloadFillsBudget_evictsAllOlderEntries() throws Exception {
        // Arrange
        var cache = cache();
        cache.get("a", () -> "aaa");
        cache.get("c", () -> "c");

        // Act
        cache.get("d", () -> "dddddd");

        // Assert
        assert cache.peek("a") == null && cache.peek("c") == null;
        assert cache.peek("d").equals("dddddd");
    }

    private static void whenPayloadIsOversized_returnsWithoutEvictingOtherEntries() throws Exception {
        // Arrange
        var cache = cache();
        cache.get("d", () -> "dddddd");

        // Act
        var result = cache.get("huge", () -> "toolarge");

        // Assert
        assert result.equals("toolarge");
        assert cache.peek("huge") == null && cache.peek("d").equals("dddddd");
    }

    private static void whenBudgetIsDisabled_releasesExistingEntries() throws Exception {
        // Arrange
        var cache = cache();
        cache.get("d", () -> "dddddd");

        // Act
        cache.limits(2, 0);

        // Assert
        assert cache.peek("d") == null;
    }

    private static void whenClearedDuringLoad_lateResultOnlyReachesOriginalCaller() throws Exception {
        // Arrange
        var cache = cache();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(() -> cache.get("a", () -> {
                started.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new TimeoutException("Load was never released");
                return "old";
            }));
            if (!started.await(5, TimeUnit.SECONDS)) throw new TimeoutException("Load never started");
            cache.clear();
            cache.get("a", () -> "new");

            // Act
            release.countDown();
            var result = late.get();

            // Assert
            assert result.equals("old") && cache.peek("a").equals("new");
        }
    }

    private static void whenTabFinishesAfterRefresh_keepsNewerValue() throws Exception {
        // Arrange
        var cache = cache();
        var old = cache.get("a", () -> "old");
        cache.clear();
        cache.get("a", () -> "new");

        // Act
        cache.replace("a", old, "late");

        // Assert
        assert cache.peek("a").equals("new");
    }

    private static void whenTabExceedsBudget_dropsCachedValue() throws Exception {
        // Arrange
        var cache = cache();
        var current = cache.get("a", () -> "new");

        // Act
        cache.replace("a", current, "toolarge");

        // Assert
        assert cache.peek("a") == null;
    }
}
