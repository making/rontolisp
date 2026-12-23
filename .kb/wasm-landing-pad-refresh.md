# A wasm landing pad reads its locals as the throw left them

**Invariant**: on the wasm-GC backend a `try_table` landing pad reads the function's wasm locals
directly, and each holds what was set last before the throw. Nothing is pushed in front of a
region or written back in its pad, a variable the protected body assigns lives in a cell only if a
closure captures it, and an async resume's `$rt` is a local like any other. Regions:
`WasmUnwindProtectCompiler` (a special `let`'s restores too), `WasmHandlerCaseCompiler.compile` and
`compileGuard` (`%hb-guard`), `WasmNlxCompiler.emitCatch` (`catch`, `%nlx-catch`),
`WasmAsyncRunCompiler` (Preview 1's failed-future capture).

It rests on the engine: a reference a local holds across a throwing call is a root of a collection
inside that call, and the pad reads the moved object. A wasmtime below 48.0.4 / 49.0.2 hands the
pad the reference from before the call ("The engine defect" below); the documented floor of 50+
([running-backends.md](running-backends.md), "The documented floor") is there for that. Until
2026-12-23 each pad refreshed the live locals itself ("Cost").

Pins: `WasmLispCompilerIntegrationTest.landingPadsReadFreshReferencesAfterACollectionDuringTheUnwind`
(Preview 1 and component) and ci-spec `landing-pads-read-fresh-references-after-a-collection` (all
four backends); a region across a suspension,
`componentBodyGoesOnPastARegionThatCaughtAfterASuspension` and the fetch corpus's
`a-failed-reply-signals-again-at-the-next-await`.

- The first two check the engine as much as the compiler: their modules (default,
  `--optimize=size`, component) print `"stale" "stale"` and trap `cast failure` on 49.0.0 and
  49.0.1, and print four `"fresh"` on 50.0.0 and 51.0.0 (2026-12-23).
- **Trap: a pass can blind them.** The defect needs a call ahead of the loop, a two-way merge in
  the loop, and a call behind the merge. The passes drop a call of a function that only returns
  its argument when nothing reads the value; with such an `lp-nop` both had come to pass on
  49.0.0 with nothing refreshed. It stores its argument for that reason. A new pass that drops
  calls: run the case once on a 49.0.0 and see it fail.

## What the wasm passes owe a pad

- Every flow over locals or a global has an edge from each `call`, `call_ref` and `throw` in a
  `try_table` body to every enclosing catch target
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)). The refresh, a write of
  every live local in the pad, had hidden one that was missing: `WasmLocalCoalesce` went on past a
  `call_ref`, so a local set behind it in the same block shared its slot with one the pad reads
  (fixed 2026-12-23; `WasmLocalCoalesceTest`).
- `WasmInliner` moves a body that holds a `try_table`. What it leaves is a `return_call` whose
  handler the move would change (same file, "The single-call-site move").
- A `--report-locations` pad notes the position locals before its own code moves them
  ([error-handling.md](error-handling.md), "Location lines on wasm-GC").

## The engine defect

GHSA-hw8m-q44c-ggrf, "Rooting for GC values live across `try_call` may be missing, causing GC heap
corruption" (2026-10-02; wasmtime #14478). Affected: 47.0.0 to 48.0.3, 49.0.0, 49.0.1. 47.x has no
patched release.

Cranelift resolves a local read in a landing pad through the catch block's predecessors, one per
call in the `try_table` body. Calls ahead of a loop with a two-way merge in it and calls behind that
merge give different answers, so the catch block takes the value as a parameter and each
`try_call` passes it as an argument: evaluated before the call, in a slot no stack map lists. A
copying collection inside the call moves the object, and the pad reads the old reference.

What it looks like: a `cast failure`, or a wrong answer, that comes and goes with the program's size,
since the pre-grown heap decides whether a collection falls inside the call; gone under
`-C collector=drc`, which moves nothing; still there at `-O opt-level=0`.
[wasm-gc-heap-pregrow.md](wasm-gc-heap-pregrow.md)'s band of bad sizes was the same defect.

The wat that tells whether a host has it (traps on 48.0.3, 49.0.0 and 49.0.1; runs on 48.0.5, 49.0.2 and
every 50.x and 51.x measured; without the call ahead of the loop it runs everywhere):

```wat
(module
  (type $cell (struct (field (mut i32))))
  (tag $t)
  (global $g (mut (ref null $cell)) (ref.null $cell))
  (func $test (param eqref) (result i32) (i32.const 0))
  (func $churn_then_throw (param $n i32)
    (local $i i32)
    (loop $l
      (drop (struct.new $cell (i32.const 0)))
      (local.set $i (i32.add (local.get $i) (i32.const 1)))
      (br_if $l (i32.lt_u (local.get $i) (local.get $n))))
    (throw $t))
  (func (export "_start")
    (local $c (ref null $cell)) (local $cur eqref) (local $k i32) (local $e exnref)
    (local.set $c (struct.new $cell (i32.const 42)))
    (global.set $g (local.get $c))
    (local.set $cur (struct.new $cell (i32.const 7)))
    (block $h (result exnref)
      (try_table (catch_all_ref $h)
        (drop (call $test (ref.null eq)))                 ;; a call BEFORE the loop
        (loop $l                                          ;; a loop with a two-way merge
          (drop (call $test
                  (if (result eqref) (ref.test (ref $cell) (local.get $cur))
                    (then (local.get $cur))
                    (else (ref.null eq)))))
          (local.set $k (i32.add (local.get $k) (i32.const 1)))
          (br_if $l (i32.lt_u (local.get $k) (i32.const 3))))
        (call $churn_then_throw (i32.const 20000000)))    ;; collections, then the throw
      (unreachable))
    (local.set $e)
    (if (i32.eqz (ref.eq (local.get $c) (global.get $g))) (then (unreachable)))))
```

In `wasmtime compile --emit-clif DIR` the defect is an argument on the exceptional edge,
`default: block11(exn0, v149)`; the fixed engine gives each edge a block that loads the value from
its stack slot after the call (`default: block28(exn0)`, `block28: v152 = load ...`).
`wasmtime objdump --stack-maps --exception-tables --addrmap` on a `.cwasm` is the machine-code view.

What worked below the floor, should one ever be needed again: the live locals pushed on the operand
stack in front of the landing block and set again as the pad's first act (an operand is reloaded where
it is used, in the pad), and a cell for each variable the body assigns. A second root store beside
the locals and the body outlined into a closure were the alternatives, worse on interleaved tasks
and on `return-from` / `go` / `await`.

## Cost

What the refresh and the boxes cost, the same tree with and without (2026-12-23, raw bytes / `gzip -9`):

| Module | with | without |
| --- | ---: | ---: |
| hello-servlet's Worker | 199,908 / 88,104 | 199,253 / 87,773 |
| hello-mvcfn's, webmvc-fn-lite | 230,350 / 104,530 | 229,673 / 104,189 |
| hello-mvcfn-spring's | 743,387 / 415,923 | 740,321 / 413,264 |
| mvcfn-spring's | 1,558,213 / 783,162 | 1,546,013 / 778,305 |
| rest-controller's | 1,764,683 / 890,130 | 1,749,963 / 883,360 |
| spring-boot-webmvc's | 3,897,466 / 2,020,170 | 3,863,948 / 2,006,276 |
| spring-boot-rest-client's | 3,987,340 / 2,056,656 | 3,953,267 / 2,043,291 |
| rest-controller, served component | 1,839,318 / 920,912 | 1,824,348 / 915,399 |
| spring-boot-webmvc, served component | 4,024,415 / 2,057,879 | 3,991,284 / 2,044,523 |
| hello-ningle's Worker | 1,627,091 / 568,316 | 1,622,489 / 566,589 |
| ci-spec corpus in one program, Preview 1 | 12,525,173 / 2,022,330 | 12,470,205 / 2,019,558 |
| the same, component | 12,592,183 / 2,049,184 | 12,541,380 / 2,044,429 |
| the same, `--optimize=size` | 5,288,690 / 1,442,815 | 5,242,464 / 1,439,606 |

Of 92 programs of the size report, the Java examples and the Workers 69 shrink, 23 are identical and
none grows; one gains 431 B gzipped (dog-fetcher, 1,455 B smaller raw). `wasmtime compile` of
hello-ningle's Worker (51.0.0, no cache, one thread) takes 13.1 to 14.0 s of CPU either way: the
refresh had been narrowed to the live locals. Before that (2026-09-24) every pad wrote back every
declared local, 1,599 of them at 120 pads in fast-http's `parse-request`, and that one function was
most of the compile. Our own compile of spring-boot-webmvc's Worker takes 1,241.4 and 1,223.4 s of
user CPU instead of 1,272.3 and 1,236.5 (two pairs, each side by side, load 65 to 144).

## The rethrow

`unwind-protect` catches `$lisp-cond`, plus `$block-exit` in a program that lowers a cross-lambda
exit, and rethrows the eqref payload on its tag. `catch_all_ref` / `throw_ref` was not taken: an
exnref fits no eqref local or cell, and the module throws no other tag.
