# q18. A region nobody waits in passes its monitor instead of entering it

Difficulty: Medium

On one stack a monitor is entered where a suspended thread may hold it
(`.kb/java-frontend.md`, "The monitors a wasm module enters"). Such a region whose own body
reaches no wait, no loop's turn and no question of who holds a monitor is never suspended in:
nothing can find ITS hold. It needs only the test at its start -- nobody else holds the monitor,
else wait for it (`--optimize=closed`: end the program by name) -- and then its body: no `let`, no
`unwind-protect`, no exit. Sound whatever the locks are, so it asks nothing more of the analysis:
a lock typed `Object` (Spring's `AbstractFlashMapManager`, `SessionScope`) keeps every
`StringBuffer`'s region today.

Measured by a probe (2026-12-26, dab5f9671, raw / gzip -9):

- `spring-boot-webmvc`'s Worker (`--optimize=closed`, its start-up image), step 3 alone: 293 of its
  718 regions reach neither by names, 127 of them a `StringBuffer`'s. 2,819,652 / 1,789,251 B;
  2,812,839 / 1,787,668 with a call of one argument where each entered (-6,813 / -1,583);
  2,812,232 / 1,787,514 with nothing there. At the lowering 747 of its 767 regions are entered, 369
  held across a wait, 449 kept for a question.
- `spring-di` at the size level: nothing. It starts no thread, and what it enters is kept for a
  question alone.
- Not measured: a program whose threads are resumable (the default and size levels), where an exit
  is a cleanup of a resume body.

Plan:

1. `%java-monitor-pass` in `java.lisp` beside `%java-monitor-enter`: resumable, a thread that had to
   wait goes on without the hold and lets the next one waiting to enter go on too, as an exit does.
2. `JavaResumable`: an entry in `blocking` and in none of `held`, `turningIn` and `Facts.asked`
   is passed (`free` and `opened` are where a region is left out today). The entry stays a
   suspension where threads are resumable.
3. `JavaMonitors.unwaiting`, where a request may wait: the same of what the image left, by names
   (`%java-thread-run-above`, `%java-monitor-held`), instead of all or none.
4. Pins: `JavaLoweringTest#aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes` (a passed region beside
   the entered and the free ones), a thread waiting to pass and the one waiting behind it in
   `java-spec.yaml`'s `threads-wait-for-one-another-again-and-again` on both wasm targets.
