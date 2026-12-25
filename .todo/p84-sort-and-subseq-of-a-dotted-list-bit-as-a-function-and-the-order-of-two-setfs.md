# Small wrong answers: `sort` and `subseq` of a dotted list, `#'bit`, a modify macro's order, the compiled `eval`'s `setf`

Difficulty: Low (each row on its own)

Probed against SBCL 2.2.9 on 2026-12-25 on all four backends. The first group answers something wrong for a valid
program.

| form | here | SBCL |
|---|---|---|
| `(define-modify-macro myinc (&optional (d 1)) +)`, `(let ((x (list 1 2)) (n 0)) (myinc (car (progn (incf n) x)) 5) n)`: the place's subforms run twice | `2` | `1` |
| `(let ((x 0)) (myinc x (setf x 1)))`: the place is read before the argument runs (`incf` has it right) | `1` | `2` |
| `(funcall #'bit a 0 1)`, `#'sbit`, `#'(setf bit)`: `a` of rank != 1 (the direct call takes any rank) | `program-error` | the bit |
| `(eval '(bit a 0 1))` in a compiled program | `program-error` (the interpreter answers) | the bit |
| `(eval '(setf (car (f)) (g)))` in a compiled program, any place (`aref`, `gethash`, `get`) | runs `g` first | `f` first, as the interpreter and the form compiled |

An argument that is not checked: an erroneous program goes on with a value, or signals another condition.

| form | here | SBCL |
|---|---|---|
| `(sort (list* 3 1 2 'e) #'<)`, `stable-sort` | `(1 2 3)` | type-error, datum `E` |
| `(subseq (list* 1 2 'e) 0)`, `copy-seq`, `(reduce f l :start 1)` | `(1 2)`; the JVM a type-error of no datum | the same |
| `(last l 1.0)`, `(butlast l 1.0)` | compiled `(3)`, `(1 2)`; the interpreter signals | type-error, datum `1.0` |
| `(nbutlast l 1.0)` | `(1 2)` everywhere | the same |
| `(isqrt -1)` | an `error` on the interpreter, an `arithmetic-error` on the JVM, a type-error on wasm | type-error, datum `-1` |

## Plan

1. **Written, to be tested and committed**: the modify macro, `sort`, `stable-sort`, `last`, `butlast`, `nbutlast`,
   with their docs, knowledge base and ci-spec rows, in
   `.todo/artefacts/p84-sort-and-subseq-of-a-dotted-list-bit-as-a-function-and-the-order-of-two-setfs/first-rows.patch`
   (`git apply --3way`). Its two ci-spec cases, and 27 more calls of modify macros (standard, `defsetf`,
   `define-setf-expander`, macro, symbol-macro, struct and slot places, compiled and in `eval`), equal SBCL on all four
   backends (2026-12-25). Not run: the test classes, the two corpus tests, the native image, the sizes (`last` and
   `butlast` with a computed count gain an `integerp` at each site).
   - A modify macro's call expands to `(%modify place 'function argument...)`, `incf` with the function named.
     `UserMacroExpander` lowers it where the macro expands (`LispMacroExpander.expandModify`), so no backend meets
     it; the interpreter dispatches it as `incf`; the compiled `eval` has a row, `%eval-row-%modify`.
   - `%sort-runtime`'s walks and `expandStableSort`'s end clause ask `null` instead of `atom`; the walk to the middle
     is in front of the first relinked cell.
2. **`subseq`, `copy-seq`, `reduce`**: the hand-written `_subseq` (wasm `emitSubseqList`) and `JvmSubseqCompiler` need
   a type-error exit.
3. **`#'bit`** of any rank would put the `aref` of a computed rank into every module that holds the value
   (`.kb/array-literals.md`): measure it.
4. **The compiled `eval`'s `setf`**: the value behind the place's subforms.
5. **`isqrt`**: one type-error on the three.

The walks of the other sequence functions end at nil for no byte (`.kb/sequence-bounding-keywords.md`, "A scan over a
list ends at nil, not at an atom"). The rows extend the ci-spec cases
`list-sequence-and-integer-operators-refuse-an-argument-outside-their-type`, `bit-vectors-and-bit-ops` and
`argument-evaluation-order-left-to-right`. Sizes: hello-clack, hello-ningle, httpbin and spring-di at
`--optimize=size` must not grow.
