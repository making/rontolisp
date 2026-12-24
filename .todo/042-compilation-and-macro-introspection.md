# Introspection: `trace`, `time`, `disassemble` and the other names without a definition

Difficulty: Medium

Of the 978 names of `cl`, 21 have no definition (2026-12-25, `fboundp`/`macro-function`/`boundp` of
every external symbol against SBCL 2.2.9's): `break`, `*break-on-signals*`,
`invoke-restart-interactively`, `with-condition-restarts` (`.todo/039`), `call-method`,
`function-keywords`, `no-applicable-method`, `no-next-method`,
`update-instance-for-different-class` (`.kb/clos.md`), the macro function of `loop-finish`, the variable
`-`, and this item's: `trace`, `untrace`, `step`, `disassemble`, `inspect`, `dribble`, `ed`, `room`,
`file-author`, `yes-or-no-p`. `compile`, `macroexpand`, `macro-function`, `compiler-macro-function`,
`load-time-value`, `lisp-implementation-*` and the rest are there.

In the order of use; the counts are the failing rows of the ANSI suite (`ca06bd9`), the same on all
backends:

| name | rows | what it takes |
|---|---:|---|
| `trace` / `untrace` | 15 | a macro storing a wrapper with `(setf (fdefinition 'f) ...)` for each literal name, and a table `untrace` and the bare forms read. `(trace (setf f))` reads as a one-argument `setf` today, which refuses the build on the compile paths (`trace.5`/`.6`/`.8`) |
| `time` | 8 | it writes to standard output (documented), `; Elapsed real time: 3 ms`, where CLHS has `*trace-output*` |
| `file-author` | 11 | nil is a conforming answer; a string needs the owner's name of the JDK and nothing on WASI |
| `yes-or-no-p` | 0 | `y-or-n-p` beside it is a line reader already |
| `disassemble` | 14 | the text of an `--dump-ir` form at most; the compile paths have no code to show at run time |
| `room` | 5 | a line on the heap |
| `apropos-list` with a package | 4 | `apropos-list.4`-`.7`: the second argument given as a package or its name |
| `user-homedir-pathname` on wasm | 3 | nil without a `HOME`; a `wasmtime` run passes none |
| `proclaim` of a malformed declaration | 9 | `proclaim.error.3`-`.11`: nothing is checked |
| `inspect`, `dribble`, `ed`, `step` | 4 | an interactive listener's |

`machine-instance` is nil on every backend; the host's name would also answer `uiop:hostname`
(`.kb/uiop.md`).

**`documentation` reads nil** for every definition, also right after `(defun f () "doc" ...)`: a docstring
is not kept (`doc/en/reference/macros/documentation.md`). Keeping them costs a program its texts, so a
reader of `documentation` in the program would have to be the gate.

**A random-state holds no generator** (`.kb/random.md`): `(make-random-state s)` copies nothing, so two
copies do not repeat each other's draws, and `random` drops its state argument.

Decided, not here: `compile-file` and `compile-file-pathname` (24 rows, "no file compiler: a program is
compiled whole"), and with them `load.18`, `eval-when.1`.
