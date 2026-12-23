# Async loading cache kata

A concurrency exercise in Java 25: build a cache that loads missing values asynchronously, expires
them after a time-to-live, and never runs two loads for the same key at once.

The `main` branch holds the problem: a skeleton and a failing test suite. Solve it on a branch.

## The task

Implement `get` in
[`LoadingCache`](src/main/java/io/github/nirmata78/loadingcache/LoadingCache.java):

```java
public CompletableFuture<V> get(K key)
```

The cache is created with a loader and a time-to-live (TTL). The loader stands for something slow,
such as a remote service, and returns a future:

```java
CompletableFuture<V> load(K key);
```

Many threads call `get` at the same time, often for the same key.

### Rules

1. **`get` never waits for a load.** It returns a future straight away, even if the value is not
   there yet.
2. **A loaded value is reused.** While it is fresh, `get` returns an already completed future and
   does not call the loader.
3. **At most one load per key at a time.** Callers that arrive during a load share its result. Loads
   for different keys run independently.
4. **A value expires one TTL after its load finished.** At exactly one TTL it is expired, and the
   next `get` loads it again. A load in progress never expires, however long it takes.
5. **A failed load is reported, not cached.** Every caller waiting for that load sees the error. The
   next `get` tries again.

You may use anything in the JDK, but no caching library. You may add classes and private members.
Do not change the tests or the signatures they use.

### Example

With a TTL of 3 seconds and a load that takes 1 second:

| Time | Call | What happens |
|---|---|---|
| 0.0 s | `get("a")` | Starts load 1 and returns a pending future |
| 0.5 s | `get("a")` | Joins load 1 and returns a pending future |
| 1.0 s | | Load 1 finishes and both futures complete |
| 3.9 s | `get("a")` | Returns the cached value, already completed |
| 4.0 s | `get("a")` | The value has expired, so load 2 starts |

## Getting started

You need JDK 25. The Gradle wrapper downloads Gradle itself.

```bash
git switch -c solution
./gradlew test --tests '*NonBlocking*'
```

Every test fails at first. Make the groups in
[`LoadingCacheTest`](src/test/java/io/github/nirmata78/loadingcache/LoadingCacheTest.java) pass one
at a time, from top to bottom:

| Step | Rule | Run only this group |
|---|---|---|
| 1 | Never waits | `./gradlew test --tests '*NonBlocking*'` |
| 2 | Reuses values | `./gradlew test --tests '*Caching*'` |
| 3 | One load per key | `./gradlew test --tests '*SingleLoad*'` |
| 4 | Expiry | `./gradlew test --tests '*Expiry*'` |
| 5 | Failures | `./gradlew test --tests '*Failures*'` |

`./gradlew test` runs the whole core exercise. In an interview, that is about 45 to 60 minutes of
work.

If you get stuck, [HINTS.md](HINTS.md) has hints that start small and get more specific.

## Stretch goals

These are typical follow-up questions. Their tests are in
[`LoadingCacheStretchTest`](src/test/java/io/github/nirmata78/loadingcache/LoadingCacheStretchTest.java)
and run with `./gradlew stretchTest`.

- **A. Caller isolation.** A caller that cancels or completes its own future does not affect other
  callers or the cache.
- **B. Misbehaving loaders.** A loader that throws, or returns `null` instead of a future, counts as
  a failed load. A loader may also call the cache for a different key.
- **C. Eviction.** Entries nobody asks for again must not stay forever. Each `get`, for any key,
  drops the entries that have expired. The tests check this through `size()`.
- **D. Clock overflow.** `System.nanoTime()` may wrap around, and expiry must still work.

`./gradlew check` runs the core and stretch tests together.

## How the tests control time and concurrency

No test uses `Thread.sleep()`. The helpers are in
[`support`](src/test/java/io/github/nirmata78/loadingcache/support):

| Helper | Replaces | How it works |
|---|---|---|
| `ControllableLoader` | A loader that sleeps to look slow | Returns a pending future that the test completes by hand |
| `FakeClock` | Sleeping until the TTL has passed | Moves only when the test advances it |
| `ConcurrentCallers` | Calling `get` several times from one thread | Releases many virtual threads from a barrier at the same moment |

Two race tests hold one thread on a latch to keep a narrow race open. That wait is capped at 250 ms
and can only give a wrong cache more time to fail, so it does not make a correct one flaky.

A test that times out after 5 seconds usually means `get` waited for a load.

## Continuous integration

Pushes to `main` only compile the code, because its tests fail by design. Pull requests run the core
and stretch tests. Keep your solution on its branch and leave `main` unsolved.
