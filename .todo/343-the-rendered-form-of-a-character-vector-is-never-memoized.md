# The rendered form of a character vector is never memoized

Difficulty: High

Rewritten 2026-12-26 around what is left. On both wasm-GC backends a producer's result and a
simple vector behind its first whole reading are strings in STRING FORM, so a whole-string
consumer renders nothing; at the speed levels a character is stored and read where it stands, and
the store that makes the vector again reads the string's bytes. The mechanism, its traps, the
numbers and the pinning tests: `.kb/string-write-runtime.md`, "String form (wasm-GC)", "A simple
vector is rendered once" and "In place", and `.kb/string-index-cost.md`, "In place".

Not verified for the arms in place (2026-12-26): `CiSpecE2eTest` against the native image was cut off
at 40 minutes, under the load of another full run, before it compared anything. Its eight shared legs
had run to the end with 11,028 lines each; the standalone cases had not.

What is left, in the order it pays; the wasm items first, JVM speed has the lower priority.

## 1. The `seqAsListForm` callers still coerce the whole sequence to a list per call

`count`, `reduce`, the `:key` mapcar, `every` / `some`, `remove` / `substitute` -- the defect
`buildPositionScan` shed (`.kb/seq-coerce-runtime.md`). Independent of representation, on every
compile path.

## 2. A character read out of a string is a new `TYPE_CHAR`, and `eql` calls to compare two (wasm)

In jzon's `parse` (3,000 x a 330-character document, 2026-12-25, wasmtime's guest profiler) `_eql_tail`
is 12 % of the time, from `case` and `eql` over characters. Interned boxes for the ASCII codes
would let `ref.eq` decide the equal ones; not measured: the table's bytes, and the box's
allocation against the table's load at each read.

## 3. `aref` / `elt` of a string in string form, and any access through a view (wasm)

Measured 2026-12-26 (6,000,000 accesses, load 22): `(aref s i)` of a string in string form 278 ms,
where `(char s i)` is 116 -- it goes by `_idx_ref` and `_arr_get`, which decodes and boxes. A view pays
12-15 ns an access more than before the arms in place, for the tests that fail: `(char v i)` 337 -> 408,
`(setf (char v i) c)` 672 -> 760. At `--optimize=size` none of the arms is emitted, a store is 80-100 ns
and a read 47-52.

## 4. A fill-pointer or adjustable buffer, and a view, still render per consumer (wasm)

They cannot take the string form: the slots past a fill pointer are readable, the flag slot of
a string in string form marks a view's target, and a view has no data slot of its own. No
program measured so far renders one of these often: `_charvec_to_str` is 4.9 % of jzon's `parse`,
its callees included (2026-12-25). Count the renders of a program that does before choosing between a
lane in `string=` / `_equal` / `_hash` that reads the elements where they are and leaving them.

## 5. An index into a long multi-byte string in string form costs its distance from the cursor (wasm)

As into any immutable string; as a character vector it was one element read, and a
`make-string` buffer is in that form between a whole reading and the next store. The stride
index `.kb/string-index-cost.md` names is the fix if a program shows it.

## 6. The JVM converts every producer's result and renders it per consumer

`_toMutStr` / `_subseqCv` build a character vector per call and `_strv` renders it per consumer.
Measured 2026-12-24 (JDK 25): `(string= a b)` over two 8,192-character buffers 113 us against
0.2 us for two `String`s (wasm behind the rendered-once change: 32 us; over 64 characters
the JVM 1.5 us, wasm 0.43 us); `bench-report/heldout/words.lisp` 1,202 ms with 3,749,495
renders, 89% of them of a vector unchanged since its last render. The twin
of the wasm representation is a header-7 view of the `String` as what `_toMutStr` answers,
`_strv` answering the target of a whole view (and leaving a simple vector such a view behind a
render), `_rmSet` taking the storage in place, and the same `array-displacement` rule for a view
of a literal. Every consumer of the header length as a tag moves with it
(`.kb/adjustable-arrays.md`, "JVM").
