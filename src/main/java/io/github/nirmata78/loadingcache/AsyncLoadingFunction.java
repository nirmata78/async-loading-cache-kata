package io.github.nirmata78.loadingcache;

import java.util.concurrent.CompletableFuture;

/** Loads the value for a key asynchronously, for example from a remote service. */
@FunctionalInterface
public interface AsyncLoadingFunction<K, V> {

    CompletableFuture<V> load(K key);
}
