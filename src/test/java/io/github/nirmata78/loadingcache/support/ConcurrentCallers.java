package io.github.nirmata78.loadingcache.support;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/** Runs the same action from many virtual threads that are all released at the same moment. */
public final class ConcurrentCallers {

    private ConcurrentCallers() {}

    /**
     * Calls {@code action} once per caller, passing the caller's index, and returns the results in
     * index order once every caller has returned.
     */
    public static <T> List<T> callTogether(int callers, IntFunction<T> action) {
        var startLine = new CyclicBarrier(callers);
        var results = IntStream.range(0, callers)
                .mapToObj(caller -> CompletableFuture.supplyAsync(() -> {
                    awaitAll(startLine);
                    return action.apply(caller);
                }, Thread::startVirtualThread))
                .toList();
        return results.stream().map(CompletableFuture::join).toList();
    }

    private static void awaitAll(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException("A caller never reached the start line", e);
        }
    }
}
