package io.github.nirmata78.loadingcache.support;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** A stand-in for {@link System#nanoTime()} that moves only when the test advances it. */
public final class FakeClock implements LongSupplier {

    private final AtomicLong nanos;

    public FakeClock() {
        this(0);
    }

    public FakeClock(long startNanos) {
        this.nanos = new AtomicLong(startNanos);
    }

    public void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }

    @Override
    public long getAsLong() {
        return nanos.get();
    }
}
