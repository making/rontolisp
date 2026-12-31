# The rendered form of a character vector is never memoized

Difficulty: High

Rewritten 2026-12-31 around what is left. On both wasm-GC backends a producer's result and a
simple vector behind its first whole reading are strings in STRING FORM, so a whole-string
consumer renders nothing; at the speed levels a character is stored and read where it stands, by
`char` and by `aref`, a sequence operator lists a vector by one function of the runtime, and a
`position` or `find` of a character in a string compares the string's bytes; at every level a
comparison with literal characters makes no object. The mechanisms, their traps, numbers and
pinning tests: `.kb/string-write-runtime.md` ("String form (wasm-GC)", "A simple
vector is rendered once", "In place"), `.kb/string-index-cost.md` ("In place"),
`.kb/seq-conversion-runtime.md` ("The list of a vector on wasm, at the speed levels"),
`.kb/position-runtime.md` ("A character in a string, at the wasm speed levels"),
`.kb/eq-numbers.md` ("A set of characters").

What is left, in the order it pays; the wasm items first, JVM speed has the lower priority.
Timings without a date are of 2026-12-31: 3,000 calls over 1,000 elements at the default level,
wasmtime, the least of five.

## 1. `count`, `every`, `some`, `reduce` with a keyword and `remove` still make the list

One `TYPE_CONS`, and over a string one `TYPE_CHAR`, an element before the first test: `some` true of
the first character is 49 ms where the test itself is nothing, `count` over a string 74 against a
list's 13. An index walk as `position` has costs a dual scan at each site (0.9 KB there, one function a
program since), and changes what a function that writes the sequence during the walk sees: today a
snapshot on all four backends, where SBCL walks in place. `count` of a character over a string is the
walk `_str_position` makes, 14 ms for these 3,000,000 elements, with a count kept in place of an index: a
mode of that function to try first, asked as `positionScan` asks it. No program may grow at the size
levels.

At the size levels the list is still made by a loop over `aref`. A runtime function of the shared
calls instead (`_seq_len`, `_arr_get`, `_str_char_at`) takes 120 to 630 B off a program that has no
other element access (`(every #'characterp s)` 4,821 -> 4,213, `(reverse s)` 6,620 -> 5,991) and adds
61 to httpbin's Worker, 83 to a jzon parse and stringify. What is missing is a gate that tells the two
apart: the lowerings spell `aref` too (`position`, `map`, `elt`), so the source does not say.

## 2. Comparisons that still make or call for an object (wasm)

What each costs: `.kb/eq-numbers.md` ("A set of characters", its table). In the order to take them:

- **A `member` asked for its truth over a literal list that is neither all characters nor all symbols, and
  an `eql` with nil: fewer bytes at every level, so do it first.** `WasmConditionCompiler.tryCompileMember`
  leaves a list with an integer or nil in it, or characters beside symbols, to the walk: 25 ns and 203 to 234 B
  a site at the default level, 43 to 69 at size, where the `or` of its `eql`s is 2 ns, 53 B and 22.
  `(eql x 'nil)`, what every `(case x ((nil) ..))` expands to, is the generic comparison where `null` is a
  `ref.is_null`. A prototype split the list by kind -- `null` for nil, the character set, the id test, an `eql`
  for each integer of the i31 range, over the item in a variable -- and left a list with an element of another
  kind, or an async body, to the walk. Raw / `gzip -9` (2026-12-31): a jzon parse and stringify 242,963 /
  93,470 -> 241,972 / 93,154, at size 129,969 / 72,240 -> 129,854 / 72,180; at size hello-ningle 461,876 /
  236,975 -> 461,752 / 236,903, hello-clack 138,025 / 78,073 -> 137,976 / 78,053, httpbin the same bytes. Its answers
  were SBCL's over 19 values. Missing: the pins (`WasmLispCompilerTest#aNameDispatchArmIsAnOffsetCompare`),
  the other backends' run, the rest of `size-report`.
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
