# A `format` temporary read into a package makes it not known whole

Difficulty: Low

A compiled `find-symbol` answers nil for a name a program package lacks only where the compile knows
the package whole (`.kb/packages.md`, "A package known whole"). Temporaries a rewrite writes into user
code before the compilers' resolver end that, and the lookup builds a symbol again.

## Status (2026-12-27)

Fixed in commit `66088dc653` on branch `todo/q00` (merged `origin/integration` into it); **not pushed**:
hello-ningle grew 40 raw / 111 `gzip -9 -n` bytes (q00 rule: an increase means no push).

## Measured (2026-12-27)

- Not the `format` lowering at the resolver's own time: `GrayStreamsLibrary.process` runs before it and
  rewrites `(format t ...)` (when `*standard-output*` is bound) and `(format STREAM ...)` into
  `let` forms built with `expandFormat` and `StreamOperandChecks.formatThroughDestination`. Their
  temporaries were `__` names (`__gray_fmt_*`, `__format_arg*`, `__format_stream`, `__format_dest`,
  `__format_control`, `__format_destination`, `__format_held_control`), minted into the user package by
  `PackageResolver.noteUnlistedRead`. In the `packages` chapter, `broadcast-stream-streams` in the quoted
  `*cl-function-symbols*` list pulls the prelude's Gray class and turns the rewrite on, so `%ansi-run-test`'s
  `(format t "ERROR ~a ~a~%" name (cadr r))` in `REGRESSION-TEST` and `check-type-predicate`'s `format`
  in `CL-TEST` gave `__format_arg0`. A plain `format` without the Gray rewrite does not.
- Same class of temporary: `OperandArgumentChecks`'s `__oac*`, injected before the resolver by
  `UnreadCharLibrary`'s `checkedInputString`.
- Fix: all of these are `%` names (`%gray_fmt_*`, `%format_*`, `%format_destination`,
  `%format_held_control`, `%oac*`), which `noteUnlistedRead` does not count.
- `StandardNameLookupFixture` gained a `stn-g` shape (`defclass stn-g-out` on
  `rontolisp:fundamental-character-output-stream`, `(format s "~a/~a" x y)`, computed lookup of an
  absent name in `:stn-g`): it printed the built symbol before the fix, `(NIL NIL)` after, on the
  interpreter, JVM, Preview 1 wasm and the component.
- ANSI `packages`, JVM and wasm: 463 of 499 pass, `find-symbol.1` passes on both (2026-12-27);
  `find-symbol.4` still fails.
- Sizes (2026-12-27, same worktree CLI, raw / `gzip -9 -n`): hello-clack 340,860 / 175,399 and
  httpbin-clack 73,539 / 38,318 and spring-di `--optimize=size` 1,034,688 / 625,669 are the same bytes;
  hello-ningle 711,167 / 347,991 -> 711,207 / 348,102: package `MAP-SET` had `__format_destination`
  as an unlisted read and was not known whole, so its row now becomes a whole row (+42 B data).
  A program without a lookup asking (a `format` defun, no `find-symbol`) is byte-identical.

## Remaining

- Decide the hello-ningle +40 B (+111 gz): shrink whole rows (the whole row of a package whose only
  served site is a literal one), or accept and push `todo/q00` to `origin/integration`.
- Other pre-resolver `__` names not renamed: `ClojureLowering`'s `__clojure_*` (Clojure namespace
  packages; check whether they can mark one not known whole).

## Acceptance

- ANSI `find-symbol.1` passes on wasm and the JVM; the shape is a line of `StandardNameLookupFixture`.
  (done)
- A program without a lookup that asks keeps its bytes, or the renamed variable costs none. (done)
