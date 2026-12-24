# The rendered form of a character vector is never memoized

Difficulty: High

Rewritten 2026-12-24, a second time that day, around what is left. On both wasm-GC backends a
producer's result (`subseq`, `concatenate`, the case family, `format nil` ..) and a simple
vector with storage of its own behind its first whole reading (`make-string`, `make-array
:element-type 'character`, what a `coerce` built) are strings in STRING FORM: a whole-string
consumer reads the string, and the store that makes the vector again gives the cell its
storage and meta fields. The mechanism, its traps, the numbers and the pinning tests:
`.kb/string-write-runtime.md`, "String form (wasm-GC)" and "A simple vector is rendered once".

What is left, in the order it pays.

## 1. The JVM converts every producer's result and renders it per consumer

`_toMutStr` / `_subseqCv` build a character vector per call and `_strv` renders it per consumer.
Measured 2026-12-24 (JDK 25): `(string= a b)` over two 8,192-character buffers 113 us against
0.2 us for two `String`s (wasm behind the rendered-once change: 32 us; over 64 characters
the JVM 1.5 us, wasm 0.43 us); `bench-report/heldout/words.lisp` 1,202 ms with 3,749,495
renders, 89% of them of a vector unchanged since its last render. JVM speed is the lower priority; the twin
of the wasm representation is a header-7 view of the `String` as what `_toMutStr` answers,
`_strv` answering the target of a whole view (and leaving a simple vector such a view behind a
render), `_rmSet` taking the storage in place, and the same `array-displacement` rule for a view
of a literal. Every consumer of the header length as a tag moves with it
(`.kb/adjustable-arrays.md`, "JVM").

## 2. A character store and a character read cost a call each (wasm)

Measured 2026-12-24 (wasmtime 51, x86-64 at load 60, a 2,000-character buffer):
`(setf (char s i) c)` and `(setf (aref s i) c)` 130-170 ns a store -- the site's `stringp`
(`_charvec_p`), `%schar-set-runtime`'s four checks, `%arrayp`, `%row-major-aset`'s rank and
bound, `_arr_set` -- and `(char s i)` 60-85 ns a read (`_str_char_ref`: `_charvec_p`, `_idx_in`,
`_arr_get`) where `(aref s i)` of the same vector is 14. jzon's `parse` makes every key and
value by such stores and reads: 1,019 M fuel for 3,000 parses of a 330-character document
behind the rendered-once change (1,191 M before it). The site's shape is fixed by size
(`.kb/string-write-runtime.md`, the invariant at its head): the room is inside
`%schar-set-runtime` and `_str_char_ref`, one test of the cell's storage field ahead of the
general path.

## 3. A store behind a whole reading makes every character again (wasm)

`_arr_set` makes one `TYPE_CHAR` per character of the string, through `_str_char_at`, a call
each: 18-22 ns a character where the render is 13. A writer alternating one store with one whole
reading pays +60 % (64 characters 2.3 -> 3.7 us a round, 8,192 characters 228 -> 379 us). A loop
over the bytes of a string counted at its bytes (every character one byte) would take the two
calls out, some 45 B. Not an answer: keeping the old storage beside the string -- the inline
store arms (`emitSimpleVectorAccess`) write the storage where the cell names it, and the string
would go stale.

## 4. A fill-pointer or adjustable buffer, and a view, still render per consumer (wasm)

They cannot take the string form: the slots past a fill pointer are readable, the flag slot of
a string in string form marks a view's target, and a view has no data slot of its own. No
program measured so far renders one of these often (jzon copies its accumulator into a
`make-array` before it hands it out); count the renders of a program that does before choosing
between a lane in `string=` / `_equal` / `_hash` that reads the elements where they are and
leaving them.

## 5. The `seqAsListForm` callers still coerce the whole sequence to a list per call

`count`, `reduce`, the `:key` mapcar, `every` / `some`, `remove` / `substitute` -- the defect
`buildPositionScan` shed (`.kb/seq-coerce-runtime.md`). Independent of representation.

## 6. Bytes the string form costs a small module

A module that stored no string in a cons cdr had the string arms of `_arr_get` / `_arr_set` /
`_charvec_p` folded away; the string form's data slot is such a cdr.
`bench-report/heldout/words.lisp` 15,299 -> 15,485 B when the form was made, 16,332 -> 16,209 B
with the walk of `_arr_get` / `_arr_set` reading each data slot once (2026-12-24).

## 7. An index into a long multi-byte string in string form costs its distance from the cursor

As into any immutable string; as a character vector it was one element read, and a
`make-string` buffer is in that form between a whole reading and the next store. The stride
index `.kb/string-index-cost.md` names is the fix if a program shows it.
