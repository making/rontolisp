# A package without `cl` reads `quote` as `cl`'s symbol

Difficulty: Medium

`(defpackage :p (:use)) (in-package :p)`, then, 2026-12-28:

| form | SBCL 2.2.9 | interpreter | JVM, P1, component |
|---|---|---|---|
| `(cl:let ((p::quote 6)) quote)` | `6` | `The variable QUOTE is unbound` | does not compile: `Cannot compile symbol reference: QUOTE` |
| `(cl:let ((quote 6)) p::quote)` | `6` | `The variable P::QUOTE is unbound` | the same, at run time |
| `(cl:defun quote (a b) (cl:list :mine a b)) (cl:print (quote 1 2))` | `(:MINE 1 2)` | `1` | `1` |
| `(cl:list (cl:eq 'quote 'p::quote) (cl:eq 'quote 'cl:quote))` | `(T NIL)` | `(NIL T)` | `(NIL T)` |
| `(cl:print '(quote x))` | `(QUOTE X)` | `'X` | `'X` |

The token is `cl`'s in every package (`PackageRegistry.readsClInEveryPackage`) because the passes ahead of the
resolver write the operator bare wherever they run; `p::quote` is the package's own
(`.kb/packages.md`, "`quote` is the one name that stays `cl`'s").

A second difference in such a package: a macro that expands to `(in-package :cl-user)` leaves it, but
`ImplementationNameRead`, which reads the program ahead of the macros, does not. The `defmacro` behind the call is
`The function P::DEFMACRO is undefined` on the compile paths; SBCL and the interpreter run it.

## Plan

1. Only `(quote x)` in a form position stays the operator. Any other token `quote`, in a datum too, is the package's
   own (`PackageResolver.resolveUnqualified`).
2. The macro pass spells `cl`'s `quote` `cl:quote` everywhere but there (`emittedSpelling`).
3. `cl`'s `quote` prints `COMMON-LISP:QUOTE` under such a package: `printsBare` and the rule of `symbolPrintTable`,
   with the printers the backends emit from it.
4. The read ahead stops at a call it cannot tell from such a macro's, or reads on after the macro pass.
5. Pin the table by extending ci-spec's cases of a package without `cl`, on all four; `PackageResolverTest` holds the
   old answer (`(cl:let ((quote 1)) quote)`). hello-clack, hello-ningle, httpbin and spring-di keep their bytes.
