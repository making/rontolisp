# Introspection: `trace`, `time`, `disassemble` and the other names without a definition

Difficulty: Medium

Measured 2027-01-01 after the first round (ANSIC `ca06bd9`, interpreter):

| item | state |
|---|---|
| `trace` / `untrace` (15 rows) | done: macros over the prelude `%trace-*` table, namespace redirection; `trace.1`-`.13` and `.15` pass; **left**: `trace.14` (a traced generic redefined by a later `defmethod` loses the wrapper on the interpreter -- rewrap in `LispEvaluator.defineDispatcher`, and in the compiled `_eval` generic install) |
| `time` (8 rows) | done: report on `*trace-output*`; `*trace-output*` declared when `time` is named; ANSI time.1-.8 pass |
| `file-author` (11 rows) | done: nil, wild pathspec `file-error`; `files` 87/87 |
| `yes-or-no-p` (0 rows) | done: line reader beside `y-or-n-p` |
| `disassemble` (14 rows) | done: designator check, placeholder line, nil; disassemble.1-.11 and `.error.1`-.3 pass |
| `room` (5 rows) | done: one line on `*standard-output*`, nil |
| `proclaim` (9 error rows) | done: proper-list check (`proclaim.error.3`-`.11`); **left**: `proclaim.1` (a computed `(special #:G)` must reach the eval'd form on the interpreter and in `_eval`) |
| `apropos-list` `.4`-`.7` (4 rows) | **left**: one-argument `apropos-list` must include keyword symbols; `KEYWORD` holds no member table (`.kb/packages.md`) |
| `user-homedir-pathname` on wasm (3 rows) | **left** |
| `inspect`, `dribble`, `ed`, `step` | out of scope (interactive); `step` is also the last name `macro-function.1`-`.3` list |
| `documentation` (docstrings) | done 2027-01-01: `DocumentationPass` collects the program's docstrings into `%docstrings%` when it names `documentation` (or builds that name), interpreter records them at eval; `eval`, `funcall`, computed names work; ANSI documentation rows unchanged (two still blocked by `break`/`function-keywords`), `documentation.md` and ci-spec updated. Residual: function objects as `name` and doc-types other than the symbol answer nil |
| random-state (`.todo` item (3)) | **left**: `(make-random-state s)` copies nothing and `random` drops its state argument; needs a generator state per random-state on all four backends, including the wasm layout (`.kb/random.md`) |

Done in the first rounds: `environment` 158 -> 199/210, `eval-and-compile` 298 -> 307/318,
`files` 63 -> 87/87 on the interpreter (2027-01-01, after documentation as well).

Decided, not here: `compile-file` and `compile-file-pathname` (24 rows, "no file compiler: a program is
compiled whole"), `break` and `*break-on-signals*` (out of scope).
