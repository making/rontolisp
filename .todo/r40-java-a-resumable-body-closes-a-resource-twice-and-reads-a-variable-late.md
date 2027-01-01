# Java on wasm: a resumable body closes a resource twice and reads a variable late

Difficulty: High

On both wasm backends a program that starts threads gives two silent wrong answers, in the
functions a thread can be suspended in (`.kb/java-frontend.md`, "Resumable bodies"). The
interpreter and the JVM output answer as a JDK does. Found 2027-01-01 on commit d67debb50f,
where one `Gatherers.mapConcurrent` in java-spec's shared program made the whole of it a
program that starts threads and two of its 86 cases answered differently.

1. **An exit through the resources of a `try` closes them again where a `close()` throws.**
   ```java
   try (var a = new R("a", true); var b = new R("b", false)) { nap(); return "body"; }
   ```
   with `nap()` a `Thread.sleep(1)` and `R.close()` of `a` throwing: a JDK closes `b`, then
   `a`, and throws `close a` with nothing suppressed; wasm closes `b`, `a`, `b`, `a` and the
   exception has itself among its suppressed ones. Without the `return` (the body falls off
   its end, or throws) the answers agree.
2. **A variable read ahead of an operand that suspends is read after it** (JLS 15.7.1, 15.12.4).
   ```java
   int i = 1; return i + (i = late(6)) * 10 + i;          // JDK 67, wasm 72
   shared = new Node(7); return shared.link(new Node(late(5)));   // JDK 75, wasm 5
   ```
   with `late` a method that sleeps, sets `shared = new Node(0)` and returns its argument.
   Where no operand suspends the value is the one of before. In the shared program the call
   of a null `shared` whose argument sets it ends with no `NullPointerException`.

## Plan

1. Extend the threads' case of `src/test/resources/java-spec.yaml` with the lines above (failing
   first on the two wasm legs).
2. Hold an operand read before a suspension in a temporary where something between may assign
   it: a local assigned in the call's arguments, any field. Keep the temporaries out of a
   function where nothing does, so a Worker does not grow; measure the Java Worker modules
   (raw and gzip -9) before and after.
3. Leave the region of the resources' handler before the closes of an exit run, as a function
   that is not resumable does (`.kb/error-handling.md`, "A named `return-from` takes a
   trampoline too, on wasm").
4. Then run java-spec's shared program once with a line that starts a thread in it
   (`Stream.of("a").gather(Gatherers.mapConcurrent(1, x -> x))`): its 86 cases under the
   resumable lowering are the widest check there is of it. It is a module of 5.5 MB instead
   of 2.6 MB, so it is a check to run by hand, not a leg to keep.
