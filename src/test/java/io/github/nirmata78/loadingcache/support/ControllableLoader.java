package io.github.nirmata78.loadingcache.support;

import io.github.nirmata78.loadingcache.AsyncLoadingFunction;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A loader whose loads finish only when the test says so.
 *
 * <p>Every call to {@link #load} is recorded and returns a pending future. The test completes that
 * future by hand, so "the load is still running" is a state it controls, not a sleep it hopes is
 * long enough.
 */
public final class ControllableLoader<K, V> implements AsyncLoadingFunction<K, V> {

    private record Load<K, V>(K key, CompletableFuture<V> future) {}

    private final List<Load<K, V>> loads = new CopyOnWriteArrayList<>();

    @Override
    public CompletableFuture<V> load(K key) {
        var future = new CompletableFuture<V>();
        loads.add(new Load<>(key, future));
        return future;
    }

    /** Keys passed to the loader so far, in call order. */
    public List<K> requestedKeys() {
        return loads.stream().map(Load::key).toList();
    }

    /** Finishes the most recent load of {@code key} successfully. */
    public void succeed(K key, V value) {
        latestLoadOf(key).complete(value);
    }

    /** Finishes the most recent load of {@code key} with an error. */
    public void fail(K key, Throwable error) {
        latestLoadOf(key).completeExceptionally(error);
    }

    private CompletableFuture<V> latestLoadOf(K key) {
        return loads.stream()
                .filter(load -> load.key().equals(key))
                .reduce((earlier, later) -> later)
                .orElseThrow(() -> new AssertionError("The loader was never called for key " + key))
                .future();
    }
}
