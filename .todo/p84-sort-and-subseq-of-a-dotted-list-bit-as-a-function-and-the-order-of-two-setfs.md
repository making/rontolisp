# Small wrong answers: `sort` and `subseq` of a dotted list, `#'bit`, a modify macro's order, the compiled `eval`'s `setf`

Difficulty: Low (each row on its own)

Probed against SBCL 2.2.9 on 2026-12-25 on all four backends. The first group answers something wrong for a valid
program.

| form | here | SBCL |
|---|---|---|
| `(funcall #'bit a 0 1)`, `#'sbit`, `#'(setf bit)`: `a` of rank != 1 (the direct call takes any rank) | `program-error` | the bit |
| `(eval '(bit a 0 1))` in a compiled program | `program-error` (the interpreter answers) | the bit |
| `(define-modify-macro myinc (&optional (d 1)) +)`, `(let ((x 0)) (myinc x (setf x 1)))`: the place is read before the argument runs (`incf` has it right) | `1` | `2` |
| `(eval '(setf (car (f)) (g)))` in a compiled program, any place | runs `g` first | `f` first, as the interpreter and the form compiled |

An argument that is not checked: an erroneous program goes on with a value, or signals another condition.

| form | here | SBCL |
|---|---|---|
| `(sort (list* 3 1 2 'e) #'<)`, `stable-sort` | `(1 2 3)` | type-error, datum `E` |
| `(subseq (list* 1 2 'e) 0)`, `copy-seq`, `(reduce f l :start 1)` | `(1 2)`; the JVM a type-error of no datum | the same |
| `(last l 1.0)`, `(butlast l 1.0)` | compiled `(3)`, `(1 2)`; the interpreter signals | type-error, datum `1.0` |
| `(isqrt -1)` | an `error` on the interpreter, an `arithmetic-error` on the JVM, a type-error on wasm | type-error, datum `-1` |

The walks of the other sequence functions end at nil for no byte (`.kb/sequence-bounding-keywords.md`, "A scan over a
list ends at nil, not at an atom"): try that for `sort`'s and `subseq`'s first. `#'bit` of any rank would put the
`aref` of a computed rank into every module that holds the value (`.kb/array-literals.md`): measure it. The rows
extend the ci-spec cases `list-sequence-and-integer-operators-refuse-an-argument-outside-their-type`,
`bit-vectors-and-bit-ops` and `argument-evaluation-order-left-to-right`.
