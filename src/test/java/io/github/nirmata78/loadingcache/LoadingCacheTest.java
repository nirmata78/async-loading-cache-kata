package io.github.nirmata78.loadingcache;

import static io.github.nirmata78.loadingcache.support.ConcurrentCallers.callTogether;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nirmata78.loadingcache.support.ControllableLoader;
import io.github.nirmata78.loadingcache.support.FakeClock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;

/**
 * The core exercise. Work from top to bottom: each group adds one rule from README.md.
 *
 * <p>A test that times out usually means {@code get} waited for a load that the test had not
 * finished yet.
 */
@Timeout(value = 5, unit = TimeUnit.SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
class LoadingCacheTest {

    private static final Duration TTL = Duration.ofSeconds(3);
    private static final Duration ONE_NANO = Duration.ofNanos(1);
    private static final int CALLERS = 64;

    private final FakeClock clock = new FakeClock();
    private final ControllableLoader<String, String> loader = new ControllableLoader<>();
    private final LoadingCache<String, String> cache = new LoadingCache<>(loader, TTL, clock);

    @Nested
    @DisplayName("Rule 1: get() never waits for a load")
    class NonBlocking {

        @Test
        void returnsAPendingFutureWhileTheLoadIsRunning() {
            var future = cache.get("key");

            assertThat(loader.requestedKeys()).containsExactly("key");
            assertThat(future).isNotDone();
        }

        @Test
        void completesTheReturnedFutureWhenTheLoadFinishes() {
            var future = cache.get("key");

            loader.succeed("key", "value");

            assertThat(future).isCompletedWithValue("value");
        }

        @Test
        void aSlowKeyDoesNotHoldUpAnotherKey() {
            var slow = cache.get("slow");
            var fast = cache.get("fast");

            loader.succeed("fast", "fast value");

            assertThat(fast).isCompletedWithValue("fast value");
            assertThat(slow).isNotDone();
        }
    }

    @Nested
    @DisplayName("Rule 2: a loaded value is reused")
    class Caching {

        @Test
        void servesALoadedValueWithoutLoadingAgain() {
            cache.get("key");
            loader.succeed("key", "value");

            var hit = cache.get("key");

            assertThat(hit).isCompletedWithValue("value");
            assertThat(loader.requestedKeys()).containsExactly("key");
        }

        @Test
        void loadsEachKeySeparately() {
            var a = cache.get("a");
            var b = cache.get("b");
            loader.succeed("a", "value a");
            loader.succeed("b", "value b");

            assertThat(a).isCompletedWithValue("value a");
            assertThat(b).isCompletedWithValue("value b");
            assertThat(loader.requestedKeys()).containsExactly("a", "b");
        }
    }

    @Nested
    @DisplayName("Rule 3: at most one load per key at a time")
    class SingleLoad {

        @Test
        void aSecondCallerJoinsTheLoadInProgress() {
            var first = cache.get("key");
            var second = cache.get("key");

            assertThat(loader.requestedKeys()).containsExactly("key");

            loader.succeed("key", "value");
            assertThat(first).isCompletedWithValue("value");
            assertThat(second).isCompletedWithValue("value");
        }

        @Test
        void manyThreadsAskingForOneKeyShareOneLoad() {
            var futures = callTogether(CALLERS, caller -> cache.get("hot"));

            assertThat(loader.requestedKeys()).containsExactly("hot");
            assertThat(futures).allSatisfy(future -> assertThat(future).isNotDone());

            loader.succeed("hot", "value");
            assertThat(futures).allSatisfy(
                    future -> assertThat(future).isCompletedWithValue("value"));
        }

        /**
         * Holds the first load() call open so that any caller able to start a duplicate load has
         * time to do it. The latch opens as soon as a duplicate appears, so the 250 ms are spent
         * only when the cache is correct, and a slow machine cannot make a correct cache fail.
         */
        @Test
        void noDuplicateLoadStartsWhileTheLoaderIsStillBeingCalled() {
            var loads = new AtomicInteger();
            var duplicateStarted = new CountDownLatch(1);
            var racyCache = new LoadingCache<String, String>(key -> {
                if (loads.incrementAndGet() == 1) {
                    awaitUpTo250Millis(duplicateStarted);
                } else {
                    duplicateStarted.countDown();
                }
                return CompletableFuture.completedFuture("value");
            }, TTL, clock);

            var futures = callTogether(CALLERS, caller -> racyCache.get("hot"));

            assertThat(joinAll(futures)).containsOnly("value");
            assertThat(loads).hasValue(1);
        }

        @Test
        void mixedTrafficLoadsEachKeyOnce() {
            var keys = IntStream.range(0, 8).mapToObj(i -> "key-" + i).toList();

            var futures = callTogether(CALLERS, caller -> cache.get(keys.get(caller % 8)));

            assertThat(loader.requestedKeys()).containsExactlyInAnyOrderElementsOf(keys);

            keys.forEach(key -> loader.succeed(key, "value of " + key));
            for (int caller = 0; caller < CALLERS; caller++) {
                assertThat(futures.get(caller))
                        .isCompletedWithValue("value of " + keys.get(caller % 8));
            }
        }
    }

    @Nested
    @DisplayName("Rule 4: a value expires one TTL after its load finished")
    class Expiry {

        @Test
        void isStillFreshJustBeforeTheTtl() {
            cache.get("key");
            loader.succeed("key", "value");

            clock.advance(TTL.minus(ONE_NANO));

            assertThat(cache.get("key")).isCompletedWithValue("value");
            assertThat(loader.requestedKeys()).hasSize(1);
        }

        @Test
        void isReloadedOnceTheTtlHasPassed() {
            cache.get("key");
            loader.succeed("key", "old");

            clock.advance(TTL);
            var reloaded = cache.get("key");

            assertThat(loader.requestedKeys()).containsExactly("key", "key");
            assertThat(reloaded).isNotDone();

            loader.succeed("key", "new");
            assertThat(reloaded).isCompletedWithValue("new");
            assertThat(cache.get("key")).isCompletedWithValue("new");
        }

        @Test
        void aLoadInProgressNeverExpires() {
            var first = cache.get("key");

            clock.advance(TTL.multipliedBy(10));
            var second = cache.get("key");

            assertThat(loader.requestedKeys()).containsExactly("key");

            loader.succeed("key", "value");
            assertThat(first).isCompletedWithValue("value");
            assertThat(second).isCompletedWithValue("value");
        }

        @Test
        void theTtlCountsFromTheEndOfTheLoadNotTheStart() {
            cache.get("key");
            clock.advance(TTL.multipliedBy(10));
            loader.succeed("key", "value");

            clock.advance(TTL.minus(ONE_NANO));
            assertThat(cache.get("key")).isCompletedWithValue("value");

            clock.advance(ONE_NANO);
            assertThat(cache.get("key")).isNotDone();
            assertThat(loader.requestedKeys()).hasSize(2);
        }

        /**
         * Replays one unlucky schedule: the late caller reads the clock, then stalls while the quick
         * caller reloads the value. When the late caller wakes up, what it saw is out of date. The
         * stall is bounded, so a cache that makes the quick caller wait its turn passes too.
         */
        @Test
        void aCallerThatStallsAfterReadingTheClockDoesNotReloadAFreshValue() {
            var stallNextRead = new AtomicBoolean();
            var lateCallerStalled = new CountDownLatch(1);
            var quickCallerDone = new CountDownLatch(1);
            LongSupplier stallingClock = () -> {
                long now = clock.getAsLong();
                if (stallNextRead.compareAndSet(true, false)) {
                    lateCallerStalled.countDown();
                    awaitUpTo250Millis(quickCallerDone);
                }
                return now;
            };
            var loads = new AtomicInteger();
            var stalled = new LoadingCache<String, Integer>(
                    key -> CompletableFuture.completedFuture(loads.incrementAndGet()),
                    TTL, stallingClock);
            stalled.get("key").join();
            clock.advance(TTL);

            stallNextRead.set(true);
            var late = CompletableFuture.supplyAsync(
                    () -> stalled.get("key").join(), Thread::startVirtualThread);
            awaitUpTo250Millis(lateCallerStalled);
            var quick = stalled.get("key").join();
            quickCallerDone.countDown();

            assertThat(quick).isEqualTo(2);
            assertThat(late.join()).isEqualTo(2);
            assertThat(loads).hasValue(2);
        }

        /** Many threads find the same expired value together. Repeated because the race is narrow. */
        @Test
        void manyThreadsFindingAnExpiredValueShareOneReload() {
            var loads = new AtomicInteger();
            var stampeded = new LoadingCache<String, Integer>(
                    key -> CompletableFuture.completedFuture(loads.incrementAndGet()), TTL, clock);

            for (int round = 1; round <= 500; round++) {
                var futures = callTogether(CALLERS, caller -> stampeded.get("hot"));

                assertThat(joinAll(futures)).as("values in round %d", round).containsOnly(round);
                assertThat(loads).as("loads after round %d", round).hasValue(round);
                clock.advance(TTL);
            }
        }
    }

    @Nested
    @DisplayName("Rule 5: a failed load is reported, not cached")
    class Failures {

        private final RuntimeException outage = new RuntimeException("backend is down");

        @Test
        void everyWaitingCallerSeesTheFailure() {
            var first = cache.get("key");
            var second = cache.get("key");

            loader.fail("key", outage);

            assertThat(List.of(first, second)).allSatisfy(future ->
                    assertThatThrownBy(future::join)
                            .isInstanceOf(CompletionException.class)
                            .hasCause(outage));
        }

        @Test
        void theNextCallAfterAFailureLoadsAgain() {
            cache.get("key");
            loader.fail("key", outage);

            var retry = cache.get("key");
            assertThat(loader.requestedKeys()).containsExactly("key", "key");

            loader.succeed("key", "recovered");
            assertThat(retry).isCompletedWithValue("recovered");
            assertThat(cache.get("key")).isCompletedWithValue("recovered");
        }

        @Test
        void aFailureDoesNotAffectOtherKeys() {
            cache.get("good");
            loader.succeed("good", "value");
            cache.get("bad");
            loader.fail("bad", outage);

            assertThat(cache.get("good")).isCompletedWithValue("value");
            assertThat(loader.requestedKeys()).containsExactly("good", "bad");
        }
    }

    private static <T> List<T> joinAll(List<CompletableFuture<T>> futures) {
        return futures.stream().map(CompletableFuture::join).toList();
    }

    private static void awaitUpTo250Millis(CountDownLatch latch) {
        try {
            latch.await(250, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
