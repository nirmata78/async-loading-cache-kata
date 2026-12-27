package io.github.nirmata78.loadingcache;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * An asynchronous, self-populating cache with a time-to-live.
 *
 * <p>This is the class you implement. The rules are in README.md.
 */
public class LoadingCache<K, V> {

    private static class CacheEntry<E> {

        private final CompletableFuture<E> value;
        private volatile Long finishedAt;  // null means still running

        CacheEntry(CompletableFuture<E> value) {
            this.value = value;
        }

        void markFinished(long now) {
            this.finishedAt = now;
        }

        boolean isOlderThan(long age, long now) {
            // a running load is never old
            return finishedAt != null && (now - finishedAt) >= age;
        }
    }

    private final AsyncLoadingFunction<K, V> loader;
    private final long ttlNanos;
    private final LongSupplier nanoClock;
    private final Map<K, CacheEntry<V>> cache;

    public LoadingCache(AsyncLoadingFunction<K, V> loader, Duration ttl) {
        this(loader, ttl, System::nanoTime);
    }

    /**
     * @param nanoClock a time source with the semantics of {@link System#nanoTime()}. Read the time
     *                  only from here: the tests use it to move time forward without waiting.
     */
    LoadingCache(AsyncLoadingFunction<K, V> loader, Duration ttl, LongSupplier nanoClock) {
        this.loader = Objects.requireNonNull(loader, "loader");
        this.ttlNanos = ttl.toNanos();
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        cache = new ConcurrentHashMap<>();
    }

    /**
     * Returns a future for the value of {@code key}, starting a load only if there is no fresh value
     * and no load already in progress. Never waits for a load to finish.
     *
     * <p>The loader runs on the calling thread, so it must return its future quickly. If the load
     * fails, every caller waiting for it sees the error and the next call loads again.
     *
     * <p>Each caller gets its own future, and cancelling it does not stop the load. Callbacks added
     * with non-async methods such as {@code thenApply} may run one after another on the thread that
     * finishes the load, so use the {@code Async} variants for anything slow or blocking.
     */
    public CompletableFuture<V> get(K key) {

        // drop all expired entries, including those nobody asks for again
        final long sweepTime = now();
        cache.values().removeIf(entry -> entry.isOlderThan(ttlNanos, sweepTime));

        // a hit only needs a read, and ConcurrentHashMap.get takes no lock
        final CacheEntry<V> current = cache.get(key);
        if (current != null && !current.isOlderThan(ttlNanos, now())) {
            return current.value.copy();
        }

        // empty promise, nothing loading yet
        final CacheEntry<V> mine = new CacheEntry<>(new CompletableFuture<V>());
        final CacheEntry<V> winner = cache.compute(key, (k, oldValue) -> {

            // keep oldValue if it is still loading, OR finished less than one TTL ago
            if (oldValue != null && !oldValue.isOlderThan(ttlNanos, now())) {
                return oldValue;
            } else {
                return mine;
            }
        });

        // only one thread per reservation gets here
        if (winner == mine) {
            CompletableFuture<V> source;
            try {
                source = Objects.requireNonNull(loader.load(key), "loader returned null");
            }
            catch (Exception e) {   // catching Throwable is usually frowned upon
                source = CompletableFuture.failedFuture(e);
            }

            source.whenComplete((v, throwable) -> {
                mine.markFinished(now());
                if (throwable == null) {
                    mine.value.complete(v);
                } else {
                    cache.remove(key, mine);
                    mine.value.completeExceptionally(throwable);
                }
            });
        }

        // a copy, so a caller can't cancel or complete the shared future
        return winner.value.copy();
    }

    /**
     * Number of entries currently held, including loads in progress. Only the stretch tests use it.
     */
    int size() {
        return cache.size();
    }

    private long now() {
        return this.nanoClock.getAsLong();
    }
}
