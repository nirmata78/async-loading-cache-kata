package io.github.nirmata78.loadingcache;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/**
 * An asynchronous, self-populating cache with a time-to-live.
 *
 * <p>This is the class you implement. The rules are in README.md.
 */
public class LoadingCache<K, V> {

    private final AsyncLoadingFunction<K, V> loader;
    private final long ttlNanos;
    private final LongSupplier nanoClock;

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
    }

    /**
     * Returns a future for the value of {@code key}, starting a load only if there is no fresh value
     * and no load already in progress. Never waits for a load to finish.
     */
    public CompletableFuture<V> get(K key) {
        throw new UnsupportedOperationException("TODO: implement me");
    }

    /** Number of entries currently held, including loads in progress. Only the stretch tests use it. */
    int size() {
        throw new UnsupportedOperationException("TODO (stretch): implement me");
    }
}
