package reviews.bitbucket;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.ToLongBiFunction;

// Strict LRU with both an entry cap and a payload budget. Never hold the lock during a load or wait.
final class ReadCache<K, V> {
    private record Entry<V>(V value, long bytes) {}
    private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>(16, .75f, true);
    private final Map<K, FutureTask<V>> pending = new HashMap<>();
    private final ToLongBiFunction<K,V> weight;
    private int capacity;
    private long budget, used;

    ReadCache(int capacity, long budget, ToLongBiFunction<K,V> weight) {
        this.weight = weight;
        limits(capacity, budget);
    }

    synchronized void limits(int capacity, long budget) {
        this.capacity = capacity;
        this.budget = budget;
        trim();
    }

    private void trim() {
        while (entries.size() > capacity || used > budget)
            used -= entries.pollFirstEntry().getValue().bytes;
    }

    synchronized void clear() {
        entries.clear();
        // Detach ongoing loads. Existing callers can finish but cannot repopulate this generation.
        pending.clear();
        used = 0;
    }

    synchronized void invalidate(K key) {
        pending.remove(key);
        var old = entries.remove(key);
        if (old != null) used -= old.bytes;
    }

    synchronized V peek(K key) {
        var entry = entries.get(key);
        return entry == null ? null : entry.value;
    }

    // A tab may finish after eviction, invalidation, or a more recent refresh.
    void replace(K key, V expected, V value) {
        long bytes = weight.applyAsLong(key, value);
        synchronized (this) {
            if (peek(key) == expected) store(key, value, bytes);
        }
    }

    private void store(K key, V value, long bytes) {
        var old = entries.remove(key);
        if (old != null) used -= old.bytes;
        if (capacity > 0 && bytes <= budget) {
            entries.put(key, new Entry<>(value, bytes));
            used += bytes;
            trim();
        }
    }

    V get(K key, Callable<V> load) throws IOException, InterruptedException {
        return get(key, null, load);
    }

    // Replace a stale value only if another loader hasn't already refreshed it.
    V get(K key, V stale, Callable<V> load) throws IOException, InterruptedException {
        while (true) {
            FutureTask<V> task;
            boolean owner;
            synchronized (this) {
                V current = peek(key);
                if (current != null && current != stale) return current;
                task = pending.get(key);
                owner = task == null;
                if (owner) {
                    task = new FutureTask<>(load);
                    pending.put(key, task);
                }
            }
            try {
                if (owner) task.run();
                V result = task.get();
                if (owner) {
                    long bytes = weight.applyAsLong(key, result);
                    synchronized (this) {
                        if (pending.remove(key, task)) store(key, result, bytes);
                    }
                }
                return result;
            } catch (ExecutionException e) {
                var cause = e.getCause();
                if (cause instanceof InterruptedException || cause instanceof CancellationException) {
                    if (owner) throw new InterruptedException();
                    synchronized (this) { pending.remove(key, task); }
                    continue;
                }
                synchronized (this) {
                    if (pending.get(key) == task) invalidate(key);
                }
                if (cause instanceof IOException io) throw io;
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new IOException(cause);
            } finally {
                if (owner) synchronized (this) { pending.remove(key, task); }
            }
        }
    }
}
