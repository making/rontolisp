# Small wrong answers: `#'bit` of any rank (the dotted-list rows are done)

Difficulty: Low

Probed against SBCL 2.2.9 on 2026-12-25 on all four backends.

Each row on its own:

| form | here | SBCL |
|---|---|---|
| `(funcall #'bit a 0 1)`, `(apply #'bit a '(0 1))`, `#'sbit`, `#'(setf bit)`: `a` of rank != 1 (the direct call takes any rank) | `program-error` | the bit |
| `(eval '(bit a 0 1))` in a compiled program | `program-error` (the interpreter answers) | the bit |

Done 2026-12-27 (all four backends): a dotted list's tail under `subseq`, `copy-seq`,
`(reduce f l :start 1)` and the interpreter's `(concatenate 'list (list* 1 2 'e) '(3))` is a
`type-error` with the tail as datum (`(reduce f l :end n)` inside the list stays a value). The
report is `length`'s -- `LENGTH: The value E is not of type SEQUENCE`, expected type `SEQUENCE`
where SBCL says `LIST` -- as `length` and the other sequence operators already answer on a
dotted list; pinned by ci-spec `ci-rao` in
`list-sequence-and-integer-operators-refuse-an-argument-outside-their-type`.

## Plan

1. **`#'bit` of any rank**: measured 2026-12-27. A prelude pair
   `(defun bit (bit-array &rest subscripts) (apply #'aref bit-array subscripts))` (and the
   same for `sbit` and both setters) makes every row above work on all four backends, and
   grows hello-clack / hello-ningle / spring-di at `--optimize=size` by 603 / 734 / 594 B raw
   (359 / 275 / 24 gz) over the base (the dotted-list change itself shrinks them by 13 / 43 / 32 B raw):
   the prelude defun is spliced whenever a program mentions `bit` anywhere, quoted `'bit`
   data included, and `#'aref` pulls the AREF (173 B) and ARRAY-ROW-MAJOR-INDEX (155 B)
   wrappers (`.kb/array-literals.md`). Not taken.
2. Look for a shape that serves `#'bit`, `#'(setf bit)`, `#'sbit` and the compiled eval's
   `(bit a 0 1)` without growing a program that only mentions `'bit` in data -- e.g. rewrite
   `(function bit)`/`(function (setf bit))` only where they are written to a variadic lambda
   over `#'aref`, and give the eval path its own row -- then measure the four size programs
   again (`hello-clack`, `hello-ningle`, `httpbin`, `spring-di`) and add the rows to ci-spec
   `bit-vectors-and-bit-ops`.
