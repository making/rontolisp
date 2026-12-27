# The `unread-char` pass takes every list headed by a read operator's name for a call

Difficulty: Medium

Probed 2026-12-27 in a program that names `unread-char`; the interpreter is right in each, the JVM,
Preview 1 and the component are not:

| program | compiled |
| --- | --- |
| `(defpackage :p (:use :cl) (:shadow #:read-line)) (in-package :p) (defun read-line (x) (list :own x)) (print (read-line 3))` | `READ-LINE: The value 3 is not of type STREAM` |
| `(dolist (read-line (list 1 2)) (print read-line))` | does not compile: `Cannot compile symbol reference: READ-LINE` |
| `(case 'listen ((listen) 2) (t 3))`, `(case 'listen (listen 2) (t 3))` | 3 |
| `(multiple-value-bind (listen) (values 4) listen)` | does not compile: `MULTIPLE-VALUE-BIND variable must be a symbol: NIL` |
| `(handler-case (error "x") (error (listen) listen))` | does not compile: `Cannot compile symbol reference: LISTEN` |
| `(assert (null (file-position s)))` | reports `(RONTOLISP::%UNREAD-FILE-POSITION S)` |

## Where

`eval/UnreadCharLibrary.rewrite` is a walk of its own: it knows `let`, `flet`, `lambda` and the definers,
and `unqualifiedName()` takes `P::READ-LINE` for `read-line`.

## Plan

1. A `CallSiteWalk.Rewriter` in its place (`JsonLibrary.Calls` and `CompileTimeBoundp.Probes` are the
   models), the operator told by its whole name (`.kb/packages.md`, "The names the passes match"). The
   indexed `with-input-from-string`, `IgnoredArgument.drop` and the library's own defuns stay as they are.
2. Rows in the ci-spec case `a-library-spliced-by-name-however-a-package-reaches-it` or in one that names
   `unread-char`; the `lite-builtins-residue` report of `.kb/declarations-type-checks.md`'s count goes.
3. A program with none of these stays byte-identical; hello-clack and hello-ningle raw and gzip -9.
