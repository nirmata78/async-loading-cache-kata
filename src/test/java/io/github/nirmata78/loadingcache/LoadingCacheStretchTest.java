package io.github.nirmata78.loadingcache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nirmata78.loadingcache.support.ControllableLoader;
import io.github.nirmata78.loadingcache.support.FakeClock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;

/** Follow-up questions. Start here once every test in {@link LoadingCacheTest} passes. */
@Tag("stretch")
@Timeout(value = 5, unit = TimeUnit.SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
class LoadingCacheStretchTest {

    private static final Duration TTL = Duration.ofSeconds(3);

    private final FakeClock clock = new FakeClock();
    private final ControllableLoader<String, String> loader = new ControllableLoader<>();
    private final LoadingCache<String, String> cache = new LoadingCache<>(loader, TTL, clock);

    @Nested
    @DisplayName("Stretch A: one caller cannot affect another")
    class CallerIsolation {

        @Test
        void cancellingOneCallersFutureLeavesTheOthersAlone() {
            var impatient = cache.get("key");
            var patient = cache.get("key");

            impatient.cancel(true);
            loader.succeed("key", "value");

            assertThat(impatient).isCancelled();
            assertThat(patient).isCompletedWithValue("value");
            assertThat(cache.get("key")).isCompletedWithValue("value");
            assertThat(loader.requestedKeys()).containsExactly("key");
        }

        @Test
        void aCallerCannotPutItsOwnValueIntoTheCache() {
            var rogue = cache.get("key");
            var honest = cache.get("key");

            rogue.complete("poison");
            loader.succeed("key", "value");

            assertThat(honest).isCompletedWithValue("value");
            assertThat(cache.get("key")).isCompletedWithValue("value");
        }
    }

    @Nested
    @DisplayName("Stretch B: a misbehaving loader looks like a failed load")
    class LoaderEdgeCases {

        @Test
        void aLoaderThatThrowsProducesAFailedFutureAndCanBeRetried() {
            var bug = new IllegalStateException("thrown before returning a future");
            var calls = new AtomicInteger();
            var fragile = new LoadingCache<String, String>(key -> {
                if (calls.incrementAndGet() == 1) {
                    throw bug;
                }
                return CompletableFuture.completedFuture("recovered");
            }, TTL, clock);

            var failed = fragile.get("key");

            assertThatThrownBy(failed::join).isInstanceOf(CompletionException.class).hasCause(bug);
            assertThat(fragile.get("key")).isCompletedWithValue("recovered");
        }

        @Test
        void aLoaderThatReturnsNullProducesAFailedFutureAndCanBeRetried() {
            var calls = new AtomicInteger();
            var fragile = new LoadingCache<String, String>(
                    key -> calls.incrementAndGet() == 1
                            ? null
                            : CompletableFuture.completedFuture("recovered"),
                    TTL, clock);

            var failed = fragile.get("key");

            assertThatThrownBy(failed::join)
                    .isInstanceOf(CompletionException.class)
                    .hasCauseInstanceOf(NullPointerException.class);
            assertThat(fragile.get("key")).isCompletedWithValue("recovered");
        }

        /** "Aa" and "BB" have the same hashCode, so a hash map puts them in the same bin. */
        @Test
        void aLoaderMayAskTheCacheForAnotherKey() {
            assertThat("Aa".hashCode()).isEqualTo("BB".hashCode());
            var self = new AtomicReference<LoadingCache<String, String>>();
            self.set(new LoadingCache<>(
                    key -> key.equals("Aa")
                            ? self.get().get("BB").thenApply(value -> "Aa built from " + value)
                            : CompletableFuture.completedFuture(key),
                    TTL, clock));

            assertThat(self.get().get("Aa").join()).isEqualTo("Aa built from BB");
        }
    }

    @Nested
    @DisplayName("Stretch C: expired entries do not pile up")
    class Eviction {

        @Test
        void aCallForAnyKeyDropsEntriesThatHaveExpired() {
            for (int i = 0; i < 100; i++) {
                cache.get("old-" + i);
                loader.succeed("old-" + i, "value");
            }
            assertThat(cache.size()).isEqualTo(100);

            clock.advance(TTL);
            cache.get("new");

            assertThat(cache.size()).isEqualTo(1);
        }

        @Test
        void aLoadInProgressIsNeverDropped() {
            var slow = cache.get("slow");

            clock.advance(TTL.multipliedBy(10));
            cache.get("other");
            cache.get("slow");

            assertThat(loader.requestedKeys()).containsExactly("slow", "other");
            loader.succeed("slow", "value");
            assertThat(slow).isCompletedWithValue("value");
        }
    }

    @Nested
    @DisplayName("Stretch D: System.nanoTime() may overflow")
    class ClockOverflow {

        @Test
        void expiryStillWorksWhenTheClockWrapsPastLongMaxValue() {
            var wrappingClock = new FakeClock(Long.MAX_VALUE - 1);
            var wrapping = new LoadingCache<>(loader, TTL, wrappingClock);
            wrapping.get("key");
            loader.succeed("key", "value");

            wrappingClock.advance(TTL.minusNanos(1));
            assertThat(wrapping.get("key")).isCompletedWithValue("value");

            wrappingClock.advance(Duration.ofNanos(1));
            assertThat(wrapping.get("key")).isNotDone();
        }
    }
}
