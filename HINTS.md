# Hints

Open one at a time, and go back to the code after each. The later ones give away more of the design.
None of them contains the solution.

## Before you write code

<details>
<summary>Questions worth asking the interviewer</summary>

The README answers these, but in an interview you would have to raise them yourself:

- May `get` block the calling thread?
- What should a second caller get while the first load is still running?
- Does the TTL start when the load starts or when it finishes?
- Are errors cached?
- Is there a limit on the number of entries?

</details>

## Rule 1: never wait

<details>
<summary>Hint 1</summary>

Look for every call that can park a thread: `get()`, `join()`, a lock held while loading. What could
you do with the loader's future other than wait for it?

</details>

<details>
<summary>Hint 2</summary>

`CompletableFuture` lets you register work to run *when* it completes. Which of its methods give you
both the value and the error?

</details>

## Rules 2 and 3: one load per key

<details>
<summary>Hint 1</summary>

If the map holds only finished values, a second caller cannot tell that a load is running. What else
could the map hold?

</details>

<details>
<summary>Hint 2</summary>

`ConcurrentHashMap` makes each call atomic, but not two calls in a row. Between your `get` and your
`put`, how many other threads can also find nothing there?

</details>

<details>
<summary>Hint 3</summary>

Read the Javadoc of `putIfAbsent`, `computeIfAbsent`, `compute` and `replace`. For each one, ask how
a caller learns whether it is the one that must start the load.

</details>

## Rule 4: expiry

<details>
<summary>Hint 1</summary>

An entry is in one of three states: loading, fresh or expired. Which of them have a load-finished
time?

</details>

<details>
<summary>Hint 2</summary>

"Remove the expired entry, then load" is two steps. Suppose you decide an entry has expired, and
another thread replaces it before you act. What do you remove?

</details>

<details>
<summary>Hint 3</summary>

The replacement should happen only if the map still holds the entry you looked at. The map has
operations that do the check and the change together.

</details>

<details>
<summary>Hint 4</summary>

If one thread writes the load-finished time and another reads it, what guarantees that the reader
sees it? And which must happen first: recording the time, or completing the future callers hold?

</details>

## Rule 5: failures

<details>
<summary>Hint 1</summary>

If the map holds futures, a failed one stays there until something takes it out. When should that
happen, compared with the moment callers see the error?

</details>

<details>
<summary>Hint 2</summary>

A loader may return a future that has already failed. Then your completion callback runs
immediately, on the same thread. Is the entry in the map by then?

</details>

## Stretch goals

<details>
<summary>A. Caller isolation</summary>

If every caller gets the same future object, any of them can complete it. Look at which
`CompletableFuture` methods give each caller a future of its own.

</details>

<details>
<summary>B. Misbehaving loaders</summary>

`ConcurrentHashMap` may hold a lock while it runs the function you pass to `compute` or
`computeIfAbsent`, and that function must not update the map. Can you put something in the map first
and call the loader afterwards?

</details>

<details>
<summary>C. Eviction</summary>

Start with the simplest version that passes. Then work out what it costs on every `get`, and what
you would do with a million entries.

</details>

<details>
<summary>D. Clock overflow</summary>

The Javadoc of `System.nanoTime()` shows the right way to compare two readings.

</details>

## Once it passes

<details>
<summary>Follow-up questions to practise out loud</summary>

- Which thread runs your completion callbacks, and what happens if one of them is slow?
- What if a load never finishes? Where would a timeout go?
- How would you refresh a popular key before it expires, so that nobody waits?
- How would you limit the cache to a maximum number of entries?
- When would you use Caffeine's `AsyncLoadingCache` instead?

</details>
