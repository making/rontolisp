# The rendered form of a character vector is never memoized

Difficulty: High

Rewritten 2026-12-24 around what was measured that day. The premise -- "a mutable string
re-renders at every whole-string consumer" -- held, but the strings that paid were ones nothing
had written: the results of `subseq`, `concatenate`, the case family, `format nil`. On both
wasm-GC backends such a result is now a string in STRING FORM (the cell holds the immutable
string until the first store), so it renders nothing and its producer converts nothing. The
mechanism, its traps, the numbers and the pinning tests: `.kb/string-write-runtime.md`, "String
form (wasm-GC)". `(char s i)` costing its index (the old `.todo/185`) is gone on both compiled
backends: one scan of 1,000 and of 1,000,000 characters costs the same per character.

What is left, in the order it pays.

## 1. A character vector with storage of its own still renders per consumer (wasm and JVM)

`make-string`, `make-array :element-type 'character`, a fill-pointer buffer, and a producer's
result once it has been written. This is the item's original question, with a smaller
population.

- Measured: jzon `parse` builds its keys and values with `make-array` + a fill loop and looks
  each up in its pool with `string=`: 61,800 renders per 300 parses of a 330-character document
  (206 a parse) after the string form, ~18% of the parse at ~140 ns a render. `(string= a b)`
  over two 8,192-character `make-string` buffers: 160 us on wasm against 24 us for immutable
  strings.
- Plan (wasm): `_charvec_to_str`, having rendered a SIMPLE vector (no fill pointer, no flag,
  storage of its own) whose rendered character count is `dims[0]`, leaves it in string form --
  data slot the rendered string, `(flag . offset)` a fresh `(nil . 0)`, the cell's typed fields
  nulled by `_vec_sync`. No cache to invalidate: `_arr_set` already makes a character vector of
  a string in string form at the next store, and a path that reached the buckets without it
  traps on its cast instead of answering stale text.
- Check before landing: nothing holds a vector's storage array in a local across a call that can
  render it (`Ctx.Scratch.STORAGE`, the fused aref arms); the count test keeps a vector holding a
  surrogate pair a Java module joins out; the cost for a writer alternating one store with one
  whole-string read (an O(n) conversion per store on top of the O(n) render per read).
- A fill-pointer or adjustable buffer cannot take that form (its slots past the fill pointer are
  readable): it keeps rendering, or `string=` / `_equal` / `_hash` compare and hash its elements
  where they are -- no allocation and an early exit, at the price of a lane each.

## 2. The JVM converts every producer's result and renders it per consumer

`_toMutStr` / `_subseqCv` build a character vector per call and `_strv` renders it per consumer.
Measured 2026-12-24 (JDK 25): `(string= a b)` over two 8,192-character buffers 113 us against
0.2 us for two `String`s; `bench-report/heldout/words.lisp` 1,202 ms with 3,749,495 renders, 89%
of them of a vector unchanged since its last render. JVM speed is the lower priority; the twin
of the wasm change is a header-7 view of the `String` as what `_toMutStr` answers, `_strv`
answering the target of a whole view, `_rmSet` taking the storage in place, and the same
`array-displacement` rule for a view of a literal.

## 3. A written producer's result never gets its cell's typed fields

`_arr_set` has the header, not the cell, so `_vec_sync` is not called when a string in string
form becomes a vector: its `aref` / `%aset` / `length` take the size-level access for good.
Measure a fill loop over `(copy-seq s)` against one over `(make-string n)` first; the fix is a
store that has the cell (`%schar-set-runtime`'s, `replace`'s), not a change to `_arr_set`.

## 4. The `seqAsListForm` callers still coerce the whole sequence to a list per call

`count`, `reduce`, the `:key` mapcar, `every` / `some`, `remove` / `substitute` -- the defect
`buildPositionScan` shed (`.kb/seq-coerce-runtime.md`). Independent of representation.

## 5. Bytes the string form costs a small module

A module that stored no string in a cons cdr had the string arms of `_arr_get` / `_arr_set` /
`_charvec_p` folded away; the string form's data slot is such a cdr.
`bench-report/heldout/words.lisp`: 15,299 -> 15,485 B. The Workers and Java modules measured
did not move or shrank.

## 6. An index into a long multi-byte result costs its distance from the cursor

As into any immutable string; as a character vector it was one element read. The stride index
`.kb/string-index-cost.md` names is the fix if a program shows it.
