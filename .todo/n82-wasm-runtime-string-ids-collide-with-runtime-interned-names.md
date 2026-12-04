# wasm-GC runtime string ids collide with runtime-interned names

Difficulty: Medium

A string's id is what `eq` compares (`.kb/wasm-gc-strings.md`, "Representation"). A runtime string
or uninterned symbol takes its id from the counter at `STRING_ID_CTR_ADDR`, seeded at `heapBase` on
the premise that every intern offset lies below it. `_intern` copies a name it meets first to the
pool at `HEAP_PTR`, which starts at `heapBase` too, so the two ranges overlap.

Measured 2026-12-04 (P1 and component, not the interpreter or the JVM):

```lisp
(let ((u (make-symbol "CI-U")) (z (intern "CI-ZOT")))
  (print (list (eq u z) u z)))   ; (T #:CI-U CI-ZOT)
```

`_sym_name`'s cache matches a symbol by id and bytes for this reason.

## Plan

- Give the two kinds disjoint ranges, e.g. counter ids from the top of the u32 range downward, or
  the pool below a fixed ceiling, and pin the probe above on all four backends (ci-spec).
- Every module's seed changes, so measure the size and re-check what reads an id as an offset
  (`linear[id + i]` holds only for interned names).
