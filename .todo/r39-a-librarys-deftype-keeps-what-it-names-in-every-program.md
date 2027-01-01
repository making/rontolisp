# r39. A library's deftype keeps what it names in every program

Difficulty: Medium

`LibraryDefunPruner` keeps every `deftype` as a root (`.kb/library-defun-pruning.md`, "What stays a
root"), named by the program or not, and with it the function its `satisfies` calls and all that
reaches. `bordeaux-threads.lisp` pays most: `bt2:native-lock` -> `bt2:native-lock-p` ->
`bt2::signal-not-supported`, whose condition is a `simple-error`, and the report of one brings the
`format` directive interpreter into a module that catches a condition.

Measured 2027-01-01 on 82a46cdfcc (bytes raw / `gzip -9`):

| program | as it is | the refusal reported by `write-string` |
|---|---|---|
| a usocket accept loop, after loading `usocket` | 74,882 / 31,260 component | |
| the same, after loading `bordeaux-threads` too | 139,926 / 55,830 component | 74,945 / 31,301 |
| `(print (handler-case (error "no") (error (c) (princ-to-string c))))` after `bordeaux-threads` | 87,933 / 35,756 Preview 1 | 14,442 / 6,609 |
| `hello-clack`'s Worker module | 136,445 / 77,210 | 136,491 / 77,272 (the slot behind a reader) |

The `.class` of the loop goes from 48,496 to 139,900 with the system. An accept loop that copies the
four definitions in by hand is as large (139,914); without the `deftype` it is 74,882.

The last column is a condition of its own instead of the `simple-error`, tried and not kept: a program
that carries the interpreter anyway grows by the class. Plan: a `deftype` a library defines is a
definition like its `define-condition`, kept by a kept form that names it (`typep`, `check-type`,
`coerce`, a declaration, a slot's type, another `deftype`) and by the computed-name carve-out. Every
program without a library `deftype` stays byte-identical; the size report's rows and the library E2Es
that load one (`bordeaux-threads`, `cl-ppcre`, `alexandria`, `ironclad`) are the check.
