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

    // STEP 1a: the entry must be able to say "still loading" (no finish time yet) and, later,
    // "finished at T". A record cannot change after it is built, so make this a small class with a
    // volatile field that is filled in when the load ends.
    private class CacheEntry<E> {

        private final CompletableFuture<E> value;
        private volatile Long finishedAt;  // null means still running

        public CacheEntry(CompletableFuture<E> value, Long createdAt) {
            this.value = value;
        }

        void markFinished(long now) {
            this.finishedAt = now;
        }

        boolean isOlderThan(long age, long now) {
            // a running download is never old
            return finishedAt != null && (now - finishedAt) >= age;
        }
    };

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
     */
    public CompletableFuture<V> get(K key) {

        // empty promise, nothing loading yet
        final CacheEntry<V> mine = new CacheEntry<>(new CompletableFuture<V>(), now());
        final CacheEntry<V> winner = cache.compute(key, (k, oldValue) -> {

                // keep oldValue if it is still loading, OR finished less than one TTL ago.
                if (oldValue != null && !oldValue.isOlderThan(ttlNanos, now())) {
                    return oldValue;
                }
                else {
                    return mine;
                }
            });

        // only one thread per reservation gets here
        if (winner == mine) {
            loader.load(key).whenComplete((v, throwable) -> {
                mine.markFinished(now());
                if (throwable == null) {
                    mine.value.complete(v);
                }
                else {
                    cache.remove(key, mine);
                    mine.value.completeExceptionally(throwable);
                }
            });
        }

        return winner.value;
    }

    /** Number of entries currently held, including loads in progress. Only the stretch tests use it. */
    int size() {
        return cache.size();
    }

    private Long now() {
        return this.nanoClock.getAsLong();
    }
}
