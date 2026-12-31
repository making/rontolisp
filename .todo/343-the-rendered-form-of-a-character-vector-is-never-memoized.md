# The rendered form of a character vector is never memoized

Difficulty: High

Rewritten 2026-12-31 around what is left. On both wasm-GC backends a producer's result and a
simple vector behind its first whole reading are strings in STRING FORM, so a whole-string
consumer renders nothing; at the speed levels a character is stored and read where it stands, by
`char` and by `aref`, a sequence operator lists a vector by one function of the runtime, and a
`position` or `find` of a character in a string compares the string's bytes; at every level a
comparison with literals of the immediate kinds, one or a `member`'s list of them, makes no object and
walks no list. The mechanisms, their traps, numbers and
pinning tests: `.kb/string-write-runtime.md` ("String form (wasm-GC)", "A simple
vector is rendered once", "In place"), `.kb/string-index-cost.md` ("In place"),
`.kb/seq-conversion-runtime.md` ("The list of a vector on wasm, at the speed levels"),
`.kb/position-runtime.md` ("A character in a string, at the wasm speed levels"),
`.kb/eq-numbers.md` ("A set of characters").

What is left, in the order it pays; the wasm items first, JVM speed has the lower priority.
Timings without a date are of 2026-12-31: 3,000 calls over 1,000 elements at the default level,
wasmtime, the least of five.

## 1. `count`, `every`, `some`, `reduce` with a keyword and `remove` still make the list

One `TYPE_CONS`, and over a string one `TYPE_CHAR`, an element before the first test. Measured 2026-12-31
(`.kb/seq-conversion-runtime.md`, "Not making the list, measured and not taken"), which overturns the premise that
making the list is what such a call costs: an index walk is SLOWER wherever it goes to the end. What is left, neither of
which may make a program larger at any level:

- **A `count` of a character in a string** kept by `_str_position` in place of an index: 110 -> 13 ms. It costs 289 to
  303 B at the default level in a program that counts a character in what may be a string and has no
  `position` over one, 74 in one that has; nothing at the size levels, which never ask. It needs those bytes from
  elsewhere, or a gate that says the count is worth them.
- **An early exit** (`some` true of the first character: 70 ms, of which the test is nothing): the list made a
  piece at a time, by a mode of `_vec_to_list` that lists the elements from an index on, some 16 of them, and a loop at the
  site over the pieces. Not measured. A function that writes the sequence during the walk then sees another
  answer than on the interpreter and the JVM, which list it whole (SBCL walks in place).

At the size level, what a program of one such operator still has over the default level is the element access:
`(every #'evenp list)` 1,845 B against 1,661, `(count #\a "banana")` 2,560 against 2,128, `(every #'characterp s)` 4,251 against
4,029. A runtime function of the shared calls (`_seq_len`, `_arr_get`, `_str_char_at`) in place of the loop takes 120
to 630 B off (some 500 of them the generic subtraction's, which are gone since) and adds 61 to httpbin's Worker, 83 to a
jzon parse and stringify. The gate that tells the two apart is the one `am.ik.wasm.WasmIndexSteps` has: the whole
module, asked whether `_idx_ref` is reached from anywhere but the lister.

## 2. Comparisons that still make or call for an object (wasm)

What each costs: `.kb/eq-numbers.md` ("A set of characters", its table). In the order to take them:

- `position` / `find` with a test spelled. `:test #'eq` or `#'eql` is the scan with none on every backend, and
  keeps the site out of `%position-runtime`: 411 to 483 B a site at the default level where a call is 4. Over a
  string so is `#'char=`, 35 ns a character where the scan with no test has 5; the item must be a character
  before the string is asked, for its type-error. A `:key` stays a walk.
- `position` / `find` of a character in what `_str_position` does not decide: 19 ns an element of a written
  `make-string` or of a buffer with a fill pointer, a list's 17, and 80 of a view. An arm for the storage of
  the first two is some 100 B.
- A chain or an `or` of `char=` reads the code once a comparison.
- `(if (eql c #\a) t nil)` beside other pure tests is a branch where an `i32.or` would do.

`eql` of two characters neither of which is a literal is 7 ns and stays: no program measured has a site it
matters to.

## 3. An access through a view (wasm)

It goes by `_arr_get`, and pays the tests of the reads in place that fail: `(aref v i)` over a view of a
string 43 ns and of a vector 56 (35 and 40 before `_vec_ref`), over a string in string form 24;
`(char v i)` 408 ms for 6,000,000 against 337 and `(setf (char v i) c)` 760 against 672 before the arms
in place (2026-12-26). At `--optimize=size` none of the arms is emitted: a store is 80-100 ns, a read
47-52 (2026-12-26).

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

## 6. The JVM converts every producer's result, renders it per consumer and lists it by a loop

`_toMutStr` / `_subseqCv` build a character vector per call and `_strv` renders it per consumer.
Measured 2026-12-24 (JDK 25): `(string= a b)` over two 8,192-character buffers 113 us against
0.2 us for two `String`s (wasm behind the rendered-once change: 32 us; over 64 characters
the JVM 1.5 us, wasm 0.43 us); `bench-report/heldout/words.lisp` 1,202 ms with 3,749,495
renders, 89% of them of a vector unchanged since its last render. The twin
of the wasm representation is a header-7 view of the `String` as what `_toMutStr` answers,
`_strv` answering the target of a whole view (and leaving a simple vector such a view behind a
render), `_rmSet` taking the storage in place, and the same `array-displacement` rule for a view
of a literal. Every consumer of the header length as a tag moves with it
(`.kb/adjustable-arrays.md`, "JVM"). `%seq-to-list` is a defun over `aref` there.
