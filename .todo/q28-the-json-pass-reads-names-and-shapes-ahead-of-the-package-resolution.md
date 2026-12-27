# The JSON pass misreads `json-parse` where the package or the shape says otherwise

Difficulty: Medium

Probed 2026-12-27; the interpreter is right in each, the JVM, Preview 1 and the component are not:

| program | compiled |
| --- | --- |
| `(use-package :rontolisp) (print (json-parse "[1]"))` | `The function RONTOLISP:JSON-PARSE is undefined` |
| `(defpackage :p (:use :cl :rontolisp)) (in-package :p) (print (json-parse "[1]"))` | the same |
| `(let ((rontolisp:json-parse x)) rontolisp:json-parse)` | `The variable RONTOLISP:JSON-PARSE is unbound` |
| `(let ((boundp 'never-defined)) boundp)` | does not compile: `NIL names a constant, and cannot be bound` |
| `(assert (null (rontolisp:json-parse "1")))` | `The assertion (NULL (RONTOLISP::%JSON-PARSE ...)) failed.` |

A variable named `make-pathname` or `unread-char` is right. Seen beside them, in another walk (find
it): `(handler-case (error "x") (error (assert) assert))` does not compile, `assert expects a test
form`.

## Where

`eval/JsonLibrary`'s walker and `CompileTimeBoundp` run before `PackageResolver.resolveProgram`.
`JsonLibrary.matches` takes a bare name for the library's only under `(in-package rontolisp)`, and
both walks take every list for a call.

## Plan

1. Decide the names as the resolver does (what the current package uses), or rewrite the calls once
   the program is resolved. Probe the other frontend passes that match a library's names themselves
   with a `:use`d name, and list what fails.
2. Walk by shape (`compiler/CallSiteWalk`), which keeps an `assert`'s and a `check-type`'s text too
   (`macro/WrittenReports`, `.kb/declarations-type-checks.md`): 28 of the 60 reports of the ci-spec
   corpus that are not the interpreter's are JSON calls, 14 a folded `make-pathname`.
3. A program with none of these stays byte-identical; hello-clack and hello-ningle raw and gzip -9.
