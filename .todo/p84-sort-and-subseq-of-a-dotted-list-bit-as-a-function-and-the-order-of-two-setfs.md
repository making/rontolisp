# Small wrong answers: `subseq` of a dotted list, `#'bit` of any rank

Difficulty: Low (each row on its own)

Probed against SBCL 2.2.9 on 2026-12-25 on all four backends.

| form | here | SBCL |
|---|---|---|
| `(funcall #'bit a 0 1)`, `(apply #'bit a '(0 1))`, `#'sbit`, `#'(setf bit)`: `a` of rank != 1 (the direct call takes any rank) | `program-error` | the bit |
| `(eval '(bit a 0 1))` in a compiled program | `program-error` (the interpreter answers) | the bit |
| `(subseq (list* 1 2 'e) 0)`, `copy-seq`, `(reduce f l :start 1)` | `(1 2)`; the JVM a type-error of no datum | type-error, datum `E`, expected type `LIST` |
| `(concatenate 'list (list* 1 2 'e) '(3))` in the interpreter | `(1 2 3)` | the same (the compiled backends signal it) |

## Plan

1. **`subseq`, `copy-seq`, `reduce`**: drafted, neither compiled nor run, in
   `.todo/artefacts/p84-sort-and-subseq-of-a-dotted-list-bit-as-a-function-and-the-order-of-two-setfs/subseq-of-a-dotted-list.patch`
   (`git apply --3way`). The walk to the end stops at nil, and a node that is no cons goes to the refusal, which counts
   the list with the function behind `length` (`_seq_len`, the JVM's length helper, `listLength`), and that one signals
   for the tail. The counting loops of wasm's `_subseq` and `_ck_bounds` go, so a module should shrink: measure.
   - To decide: the report is then `length`'s, `LENGTH: The value E is not of type SEQUENCE`, where SBCL's type is
     `LIST`. `length`, `reverse`, `fill`, `search` and `replace` of a dotted list say `SEQUENCE` here already.
   - To write: the ci-spec rows (`ci-rao` in
     `list-sequence-and-integer-operators-refuse-an-argument-outside-their-type`), the interpreter's `concatenate`
     (`appendSequenceElements`), `.kb/sequence-bounding-keywords.md` ("`subseq` still ends at the atom") and
     `.kb/subseq-runtime.md`.
   - `(reduce f l :end n)` inside the list stays a value: a tail the walk never reaches is not looked for (the same
     section of `.kb/sequence-bounding-keywords.md`).
2. **`#'bit`** of any rank would put the `aref` of a computed rank into every module that holds the value
   (`.kb/array-literals.md`): measure it. Its rows go to the ci-spec case `bit-vectors-and-bit-ops`.

Sizes: hello-clack, hello-ningle, httpbin and spring-di at `--optimize=size` must not grow.
