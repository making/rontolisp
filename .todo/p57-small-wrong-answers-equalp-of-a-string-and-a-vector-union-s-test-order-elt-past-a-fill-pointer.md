# Small wrong answers: `equalp` of a string and a vector, `union`'s test order, `elt` past a fill pointer

Difficulty: Low (each row on its own; measure the size of the first three, they are in many programs)

Single rows of the ANSI suite (`ca06bd9`, 2026-12-25), each probed against SBCL 2.2.9. The same on the
interpreter, the JVM and wasm unless said. The first group answers something wrong for a valid program.

| form | here | SBCL | rows |
|---|---|---|---|
| `(equalp "ab" (vector #\a #\b))` | `NIL` | `T` | `find-list.25`, `find-vector.25` |
| `(union a b :test f)` calls `f` with `b`'s element first | arguments swapped | `a`'s first (`intersection`, `set-difference` have it right) | `union.28`-`.31`, `nunion.28`-`.31` |
| `(setf (get s k default) v)` | `program-error` | stores | `get.6`, `get.order.4` |
| `(bit a 0 0)`, `(sbit a)`: an array of rank != 1 | `program-error` | the bit | `bit.4`-`.6`, `sbit.4`-`.6` |
| `(mapcan (constantly 1) '(a))`, the last list an atom; `mapcon` | `type-error` | `1` | `mapcan.11`, `mapcon.4` |
| `(let ((x 0)) (incf x (setf x 1)))`: the place is read before the delta runs; `remf` likewise | `1` | `2` | `incf.order.4`, `decf.order.4`, `remf.order.3` |
| `(let ((*gensym-counter* 5)) (gensym) *gensym-counter*)`: the variable is there and neither read nor counted (documented) | `5` | `6` | `gensym.3`/`.4`/`.9`-`.11` |
| `char-lessp` and the like on 23 characters whose upper case folds elsewhere (code 181) | | | `char-lessp.3`, `char-greaterp.3`, `char-not-lessp.3`, `char-not-greaterp.3` |

Compiled `eval` only: `(eval '(setf (getf (car (progn (incf n) p)) 'k (incf d)) (f)))` runs the place twice
and the default form not at all, where SBCL, the interpreter and the same form compiled run each once.

`equalp`: `LispPreludeLibrary`'s `EQUALP` compares strings only with strings, and `%arrayp` is false for
one. The key fold of an `equalp` table leaves arrays alone on purpose (`.kb/hash-tables.md`). `union`:
`LispMacroExpander.expandUnion` walks `b` and asks `member` over the result; only a `:test` that is not
symmetric sees it, so a known symmetric one (`#'eq` to `#'equalp`, `#'string=`, `#'=`) keeps its code.

An argument that is not checked: an erroneous program goes on with a value.

| form | here | SBCL | rows |
|---|---|---|---|
| `(elt v 4)` of a vector whose fill pointer is 3 | the element behind it | signals | `elt-fill-pointer.3`/`.4`/`.6`/`.8` |
| `(find 'e '(a b c . d))`, `position`, `find-if`, `position-if` | `NIL` | signals (`count`, `reduce` too) | `find.error.4` and 5 more |
| `(butlast 'a)`, `(nbutlast 'a)`, `(ldiff 10 'a)`, `(pairlis 'a '(1))`, `(copy-alist '((a . b) . c))` | an answer | signals | about 20 `*.error.*` of `cons` |
| `(evenp 1.2)`, `(oddp 1.5)` | `NIL`, `T` | signals | `evenp.error.3`, `oddp.error.3` |
| `(isqrt 1.5)`, `(last l -1)` | **interpreter signals, wasm answers `1`, `NIL`** | signals | `isqrt.error.5`, `last.error.3`/`.4` |

These cost bytes at every call or in a shared body; take the ones a shared body serves. A length in a
result type (`(map '(vector * 2) ...)`, about 20 rows of `sequences`) is `.todo/p54`'s, a repeated keyword
argument (`replace.keywords.7`, `fill.order.4`, `make-list.order.2`, `make-string.order.2`/`.3`)
`.todo/p46`'s.
