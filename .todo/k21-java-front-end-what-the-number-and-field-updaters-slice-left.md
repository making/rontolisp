# k21. Java front end: what the Number and field updaters slice (k08) left

Difficulty: High

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** No JDK jar, source, Javadoc text or test is copied or translated; a behaviour is
matched by running a program under a JDK.

Done (2026-11-30, `.kb/java-frontend.md`: "The decisions", "Name.this", "java.util.concurrent";
probes in `.todo/artefacts/k21-*`): `PriorityBlockingQueue`, `DelayQueue`, a `Timer`'s schedules
of a `Date` (and a fixed delay's `scheduledExecutionTime()` of a late run); `StringBuilder` and
`StringBuffer` as `Comparable`; the intrinsic classes `final`; `Outer.super.x`,
`super.getClass()`, `I.super::m` / `Outer.super::m`, the instance `Outer.super` names; a field
updater through a static import and of a field the caller may not reach (a JDK's exceptions at
the call, the protected field's instance check). What is left:

- **A field updater of a name that is no constant, or of a class that is no literal**
  (`updaters/Names.java`): a JDK runs `newUpdater(type, name)` handed through a program's own
  factory. Lead: a function generated at the end over the class objects the program makes and
  their declared fields, choosing by the class object and the name, each arm what the constant
  path decides (`fieldUpdater`), the access answered for the class making the call. A swap of
  an `Integer` field by two boxes of 1000 succeeds (a box is its value, `deviations.md`).
- **A field of `Object` through `N.super`** (`super/refused/R12.java`): javac's `cannot find
  symbol`, here `Object.x is not supported` (any field asked of an intrinsic class that has
  none is refused so). Lead: a field no JDK class of the name has (`jdk-members.txt`) is
  javac's `cannot find symbol`; one the JDK has and the subset lacks stays refused by name.
- **What a pool is not** (`deviations.md`, "Threads"): a scheduled pool's `getQueue()` is
  empty; a task the program puts into `getQueue()` waits for the next `execute`; a
  `ForkJoinPool`'s parallelism is a number it answers (2, the common pool 1) and no work
  is stolen (`CountedCompleter.helpComplete` does nothing); a `ForkJoinTask`'s exception
  is thrown again as it is where a JDK, when another thread ran the task, throws a new
  one of its class holding it (reflection); `CompletableFuture.defaultExecutor()` answers
  the pool the stages run on, not the object `ForkJoinPool.commonPool()` answers; a
  `LongAccumulator` holds one value where a JDK holds one a thread. A `StampedLock`
  prefers no thread: readers arriving for ever keep a writer out.
- **A chain of more than eight keys in a table of 64 or more** is not walked as a JDK walks
  it, in a `ConcurrentHashMap` as in a `HashMap` (the `HashMap` half was decided: not
  derived, `.kb/java-frontend.md`, "The library"). Measured: the tenth key goes to the
  head; what a removal leaves depends on the tree.
- **`volatile` is one lock for every field of the program**: 24 ns a read and write on the
  JVM against javac's 6, and every such access of every thread in turn; a field updater's
  swap is one such access. A volatile place in the JVM backend (a `VarHandle`, or a
  `volatile` static field for a global) is what removes it; the interpreter and wasm need
  nothing. `Thread` reads a volatile field a start and writes one twice a wait and a sleep.
- **A monitor's cost**: `.kb/java-frontend.md`, "Threads" (90 ns an entry and its exit on
  wasm, 2026-11-30); the table drops monitors past 4,096, and a weak
  identity table in the backends retires the bound and the identity hash's retention
  together. Every member of the concurrent classes is a monitor entered: a
  `ConcurrentHashMap.get` pays one, an atomic's `get()` too.
- **`System.exit` on a started thread, on the interpreter**, ends the program where the
  thread the program started on next parks, or at its end -- not at the call. The compiled
  backends end at the call.
- **Not there**: `ThreadGroup` (a `ThreadFactory` written as many libraries write one asks
  `Thread.currentThread().getThreadGroup()` and hands it to `new Thread(group, r, name, 0)`);
  a JDK's thread numbers; the uncaught-exception handlers for the thread of `main` (the entry
  reports it in Lisp, `%java-thread-main`; a JDK 25 source launcher prints its trace AND asks
  the default handler).
- **A `Vector` is an `ArrayList` to `instanceof`, a `StringBuffer` a `StringBuilder`**
  (`deviations.md`): a class of its own for each retires it, and with it a raw `compareTo`
  of a `StringBuffer` with a `StringBuilder` (a JDK's `ClassCastException`). A lead for
  `Vector`: an `AbstractList` holding an `ArrayList` it hands every member to under its
  monitor (its members are `super.m()` calls today, so the change is the receiver).
- **A thread's uncaught report** has its causes since j88 and no location line; `main`'s
  has the pipeline's location line under it since j82, and holds no condition, which a
  thread's still does: measured at 3.5 to 6% of a program that starts threads and kept
  (`.kb/java-frontend.md`, "Threads").
