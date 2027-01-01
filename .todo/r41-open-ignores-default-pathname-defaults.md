# `open` and the operators beside it ignore `*default-pathname-defaults*`

Difficulty: Medium

With `*default-pathname-defaults*` bound to the absolute directory `sub/` of the working directory, measured
2027-01-01 (`open`, `file-write-date`, `delete-file`, `probe-file` on the interpreter, the JVM, Preview 1 and
component alike; the rest on the first two):

| form | here | SBCL 2.2.9 |
| --- | --- | --- |
| `(open "o.txt")`, for input or output, `file-write-date`, `delete-file`, `rename-file`, `uiop:read-file-line` | `./o.txt` | `sub/o.txt` |
| `(ensure-directories-exist "made/x.txt")` | makes `./made/` | makes `sub/made/` |
| `(probe-file "o.txt")` | `sub/o.txt` | `sub/o.txt` |

So `open` does not open the file `probe-file` found, and `uiop:with-enough-pathname`, which hands its body a relative
name under that binding, reads another file without a signal. CLHS 19.2.3: a file operator merges the designator it is
given. `uiop:launch-program` merges the names it is given itself.

## Plan
1. Probe the rest first: `load` (which also resolves against the loading file), `with-open-file` with `:io`,
   `directory`, the other front ends' file functions -- those have no such variable and must not change.
2. Merge where a path operand is unwrapped (`LispMacroExpander.coercePathArg` on the compile paths, the interpreter's
   own), only in a program that names the variable or a uiop macro binding it: any other keeps its bytes.
   `%absolute-path` is what `probe-file` merges with (`.kb/pathnames.md`).

## Gate
The table answers SBCL's on all four; every size-report row byte-identical.
