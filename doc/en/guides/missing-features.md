# Unsupported Common Lisp Features

rontolisp's Common Lisp front end is a deliberately small subset of Common Lisp that
runs identically on every backend (interpreter, JVM, WASM). To keep the language compilable to plain
bytecode without a runtime metaobject protocol, many features of full Common Lisp
are intentionally left out.

This page lists **only what is missing or partial**. For what *is* available, see
the [Language Reference](../reference/special-forms.md).

| Feature | Status |
| --- | --- |
| restarts | available; no debugger integration (`break`; `*debugger-hook*` only through `invoke-debugger`) and no condition-restart association |
| `&environment` | accepted in a `defmacro` lambda list, holding the symbol macros in scope at the call for `macroexpand` to read. `macrolet` macros are found without it, also through a nil environment, and a `with-slots`/`with-accessors` name is not in it. `&whole` works, in `defmacro` and `destructuring-bind` alike |
| `loop` (extended) | partial (see below) |
| CLOS | partial (static subset + a definition-time MOP subset) |
| `defstruct` `:include` | single inheritance only; slot-overrides `(:include parent (slot default) ...)` work |
| `declare` / `declaim` / `proclaim` / `the` | never change a result; on WASM an array `type` declaration directs the element-accessor emission (smaller, faster modules) and a function head's `(optimize (speed 0))` on the wasm-GC backends declines the two speed-for-size trades, everywhere else parsed no-ops |
| `typep` / `subtypep` / `coerce` | literal (quoted) type specifiers only; `coerce` targets `'list` / `'vector` / `'string` (or a float type) |
| `concatenate` | builds the `'list` / `'vector` / `'string` sequence families |
| `make-package` / `rename-package` / `delete-package` / `unintern` / `shadow` (runtime) | `make-package`, `rename-package`, `delete-package`, `packagep`, `package-nicknames`, `find-all-symbols`, `do-all-symbols` and `apropos`/`apropos-list` are available (two tiers below); `shadow` / `shadowing-import` / `unintern` change a package's member table, which on the compiled backends only the packages the program creates have |
| `eval-when` | no phase distinction at top level, where any situation runs the body; elsewhere only `:execute` does, as in CL |
| `#:name` | reads as a plain symbol, without gensym-style freshness |
| `*modules*` | `nil` on the compile path, where `provide` is consumed at compile time; the interpreter's lists the provided modules |
| complex numbers | available on every backend but `--no-gc` ([Numeric tower](#numeric-tower)) |
| `catch` / `throw` / `unwind-protect` / conditions under `--no-gc` | compile error (available on every other backend) |

## Multiple values

[`values`](../reference/functions/values.md) and its consumers are available,
including the values of user functions. The remaining deviations from Common
Lisp:

- a producer that calls `values` in a **non-tail** position and then returns
  normally may leave stale extra values behind, so keep `values` in result
  position (a consumer clears the values it received, so only a `values` call
  that nothing consumes can leave leftovers);
- `funcall #'values` (the first-class value) yields the primary value only in
  compiled programs;
- `multiple-value-call` with a built-in `#'name` keeps the wrapper's fixed
  arity — pass a user function or `lambda` for other argument counts;
- other built-ins with secondary values in CL (the `truncate` family's
  remainder on a ratio, ...) remain single-value —
  [`decode-universal-time`](../reference/functions/decode-universal-time.md) and
  [`get-decoded-time`](../reference/functions/get-decoded-time.md) do answer
  all nine values,
  [`find-symbol`](../reference/functions/find-symbol.md) and
  [`intern`](../reference/functions/intern.md) do answer the accessibility
  status,
  [`macroexpand-1`](../reference/functions/macroexpand-1.md) /
  [`macroexpand`](../reference/functions/macroexpand.md) do answer
  `expanded-p`,
  [`subtypep`](../reference/functions/subtypep.md) does answer `valid-p`, and
  [`read-from-string`](../reference/functions/read-from-string.md) does answer
  the stop index, and [`read-line`](../reference/functions/read-line.md) does
  answer `missing-newline-p`.

## Non-local exit

[`catch`](../reference/special-forms/catch.md) /
[`throw`](../reference/special-forms/throw.md),
[`block`](../reference/macros/block.md) /
[`return-from`](../reference/macros/return-from.md) and
[`tagbody`](../reference/special-forms/tagbody.md) /
[`go`](../reference/special-forms/go.md) are available, with one gap on the
**compiled** backends (the interpreter is unaffected):

- `go` must target a tag of a `tagbody` that lexically encloses it; the
  interpreter additionally supports dynamic `go` across function-call
  boundaries, i.e. a tag established by the *caller*. A tag reached from inside
  a nested `lambda` -- the shape a
  [`handler-bind`](../reference/macros/handler-bind.md) handler that resumes the
  protected loop with a `go` produces, and what quri's `:lenient`
  percent-decoding does -- is lowered like a cross-`lambda` `return-from`: a
  non-local exit that re-enters the `tagbody` at the tag and carries on.

A `return-from` crossing a `lambda` or an `flet`/`labels` function behaves as
in Common Lisp. A cross-`lambda` `return-from` or `go`, `catch`/`throw`, `unwind-protect`, and
condition catching all compile in exception-handling mode; under `--no-gc`
`catch`/`throw`, `unwind-protect` and the condition forms are a compile error.

## Restarts

The condition system is complete through the restart layer:
[`handler-bind`](../reference/macros/handler-bind.md) handlers run at the signal
point before unwinding, [`restart-case`](../reference/macros/restart-case.md) /
[`restart-bind`](../reference/macros/restart-bind.md) /
[`with-simple-restart`](../reference/macros/with-simple-restart.md) establish
restarts, and [`find-restart`](../reference/functions/find-restart.md) /
[`invoke-restart`](../reference/functions/invoke-restart.md) /
[`compute-restarts`](../reference/functions/compute-restarts.md) /
[`muffle-warning`](../reference/functions/muffle-warning.md) /
[`abort`](../reference/functions/abort.md) /
[`continue`](../reference/functions/continue.md) drive them;
[`cerror`](../reference/macros/cerror.md) is continuable. What is missing is the
**interactive debugger** of a program: `break` does not exist, `*debugger-hook*` is
called only by [`invoke-debugger`](../reference/functions/invoke-debugger.md)
(only [`rontolisp --swank`](../getting-started/swank.md) has a debugger, SLIME's,
which renders a restart's `:report` and runs its `:interactive` function), and
restarts are not associated with conditions (the optional condition argument of
`find-restart`/`compute-restarts` is ignored).
[`check-type`](../reference/macros/check-type.md) /
[`assert`](../reference/macros/assert.md) /
[`ccase`](../reference/macros/ccase.md) /
[`ctypecase`](../reference/macros/ctypecase.md) offer a `store-value` restart
only in a program that uses the restart system (the supplied value is stored
into the place and the test repeated); a program without one keeps the lite
expansion that signals without a restart. Under `--no-gc` the restart forms
degrade to the primary form (that backend has no condition objects at all); on
the wasm-GC backends only **signaled** conditions are catchable — a runtime trap
still aborts.

## The `loop` macro

A bounded subset of the extended [`loop`](../reference/macros/loop.md) is
available -- that page lists the supported clauses, which include destructuring
patterns, parallel `and`, `being` over hash tables and packages, the anaphoric
`it`, `named`, `loop-finish` and `thereis`/`always`/`never`. What is limited:
a destructuring pattern does not recognize lambda-list keywords (`&optional` and
friends bind as ordinary variables instead of signalling); `thereis`/`always`/`never` cannot be combined with
accumulation into the default result (use `into`); and accumulation clauses
without `into` must all be of the same kind.

## Structures and objects

[`defstruct`](../reference/special-forms/defstruct.md) supports `:include`
inheritance in its single-inheritance form only. Slot-overrides work:
`(:include parent (slot new-default) ...)` re-defaults an inherited slot in the
child's layout while it keeps its inherited index, so the parent's accessors
still read it. An instance prints in the standard `#S(...)` syntax, and
a `#S(...)` literal reads back into an instance -- in source and through the
runtime `read` / `read-from-string` on every backend (a compiled program's
reader has frontend parity; `#.`, `#n=`/`#n#` and the one-argument
`read-from-string`'s `#+`/`#-` signal there outside the programs
[Compiled read/load Limitations](read-load-limitations.md) names).
A structure that carries a `(:print-object fn)` / `(:print-function fn)` option
prints through that function instead; both options are supported.

CLOS is a **static subset**
([`defclass`](../reference/special-forms/defclass.md),
[`defgeneric`](../reference/special-forms/defgeneric.md) /
[`defmethod`](../reference/special-forms/defmethod.md) dispatching on the first
argument, [`make-instance`](../reference/macros/make-instance.md) and
[`slot-value`](../reference/macros/slot-value.md) with literal quoted names).
A slot written with no `:initform` starts UNBOUND, as in CL:
[`slot-boundp`](../reference/macros/slot-boundp.md) reports it,
[`slot-makunbound`](../reference/macros/slot-makunbound.md) restores it, and a
read signals `unbound-slot`.
[`change-class`](../reference/macros/change-class.md) changes an instance's class
in place (the target may be a runtime symbol or a class metaobject), and
`initialize-instance` / `reinitialize-instance` / `shared-initialize` are
callable, and function values, with no user method — the system defaults fill
the supplied initargs, as in CL, and a non-instance argument signals
no-applicable-method. A **definition-time MOP
subset** is in:
[`find-class`](../reference/functions/find-class.md) and
[`class-of`](../reference/functions/class-of.md) answer real `standard-class`
and `built-in-class` metaobjects, [`allocate-instance`](../reference/functions/allocate-instance.md)
works, and a `(:metaclass M)` class option runs the class-definition protocol at
definition time (see [`defclass`](../reference/special-forms/defclass.md)) — this
is what loads postmodern's DAO layer verbatim. Multiple inheritance works
(class precedence list, slot merge across superclasses). Out of scope: runtime
class construction
(`ensure-class` from computed data, class redefinition,
`update-instance-for-different-class`) — the class set of a compiled program is
fixed at compile time. Methods made at run time join generic functions through
[`add-method`](../reference/functions/add-method.md).

## User-defined packages

[`defpackage`](../reference/special-forms/defpackage.md) is a read/compile-time
directive supporting `:use`, `:export`, `:nicknames`, `:import-from`,
`:shadowing-import-from`, `:shadow`, `:intern` and `:local-nicknames` (`:documentation`/`:size` are
accepted and ignored); a `defpackage` that is *not* top-level registers its
package when the form around it runs, and an `eval`'d one too. A compiled program
defines a literal one when it compiles, so the forms after it may spell its
symbols.
`use-package`, [`unuse-package`](../reference/functions/unuse-package.md),
[`export`](../reference/functions/export.md),
`unexport` and [`import`](../reference/functions/import.md) exist as the same
kind of read/compile-time directive `in-package` is: a literal top-level call
takes effect for the forms that follow it, on every backend, and a
runtime-computed call works on the interpreter only -- except one that runs
while the program compiles (a compile-time `eval-when`, a system the program
loads), whose effect a compiled program reads the forms after it with
([packages](../reference/packages.md)). Packages created at run
time form the second tier: [`make-package`](../reference/functions/make-package.md)
creates an empty package (upcased name, `:use` entries that must already exist),
[`rename-package`](../reference/functions/rename-package.md) renames one
(replacing its nicknames),
[`delete-package`](../reference/functions/delete-package.md) drops one, and the
failures signal a catchable `package-error` carrying the offending designator
for [`package-error-package`](../reference/functions/package-error-package.md).
Read/compile-time packages (the built-ins, and the `defpackage` products of a
*compiled* program) are immutable at run time -- renaming one signals, and so
does deleting a built-in -- because the compiled backends resolved against them.
A compiled program may delete a package it defines: lookups stop finding it, and
a `defpackage` of its name run later brings the definition back. On the
interpreter a `defpackage` product joins the runtime tier, so it may be renamed
and deleted like any other. The queries cover both tiers:
[`packagep`](../reference/functions/packagep.md),
[`package-nicknames`](../reference/functions/package-nicknames.md),
[`find-all-symbols`](../reference/functions/find-all-symbols.md),
[`do-all-symbols`](../reference/macros/do-all-symbols.md) and
[`apropos`](../reference/functions/apropos.md) /
[`apropos-list`](../reference/functions/apropos-list.md), with the compiled
backends answering from a table baked in at compile time plus the packages the
program itself creates.
[`shadow`](../reference/functions/shadow.md),
[`shadowing-import`](../reference/functions/shadowing-import.md) and
[`unintern`](../reference/functions/unintern.md) change a package's member table;
on the compiled backends a read/compile-time package is frozen, so they answer
`t` (`unintern` `nil`) and change nothing there.
The queries are real: [`find-package`](../reference/functions/find-package.md),
[`package-name`](../reference/functions/package-name.md),
[`list-all-packages`](../reference/functions/list-all-packages.md),
[`package-use-list`](../reference/functions/package-use-list.md),
[`package-used-by-list`](../reference/functions/package-used-by-list.md) and
[`package-shadowing-symbols`](../reference/functions/package-shadowing-symbols.md),
with the compiled backends answering from a table baked in at compile time plus
the packages the program itself creates.
When several used packages export the same name, the first package in `:use`
order wins instead of signaling a conflict.

## Dynamic (special) variables

Dynamic binding through `let`/`let*`, [`progv`](../reference/special-forms/progv.md)
and parameters named like a special is supported on every backend, and every
exit restores the previous binding: normal return, an error caught by a handler
outside the binding, `catch`/`throw`, `return`/`return-from` (including out of a
`lambda`, `flet` or `labels` function), `go`, and a
[`handler-bind`](../reference/macros/handler-bind.md) handler that leaves by a
`go` or `return-from`. The `--no-gc` backend rejects a top-level `defvar`.

## Numeric tower

rontolisp supports integers (including arbitrary-precision bignums), ratios
(`1/3`), double floats and complex numbers (`#C(1 2)`, with rational or float
parts). A negative square root answers the complex root:

```lisp
(sqrt -1) ; => #C(0.0 1.0)
```

The `--no-gc` backend has no complex representation: a complex literal or
constructor is a compile error there.

## Other omissions

- lambda lists: a function is limited to 10 physical parameters on the
  funcall/apply path.
- user macros are unknown to the runtime `eval` of compiled programs, and a
  `lambda` built at runtime by that `eval` does not parse lambda-list keywords
  (see [Compiled eval Limitations](eval-limitations.md)).
- the PRETTY PRINTER lays out what the pretty-printing operators print: a logical
  block (`pprint-logical-block`, `format`'s `~<...~:>`, `pprint-fill` /
  `pprint-linear` / `pprint-tabular`) breaks its lines at `*print-right-margin*`.
  The ordinary printing operators lay nothing out: `print`, `prin1`, `princ`,
  `pprint`, `write` and `~a` / `~s` write a list on one line however long it is,
  and they do not consult `*print-pprint-dispatch*` (an entry fires where the
  program calls the entry function itself). A block opened on a stream other than
  a string output stream starts at column 0, whatever the stream's column.
  `*print-circle*`, a nil `*print-array*`, and `*print-level*` against a logical
  block have no effect; every other `*print-*` variable is honored.
  `*print-case*` converts the case of the symbols the printer spells but leaves a
  symbol nested in a structure, a CLOS instance, a hash table or an array of rank
  other than one at its stored spelling ([Reader Case](reader-case.md)).
- In a `.asd` file, a `#.` inside a `defsystem` is evaluated only where its
  value decides what gets loaded; in ignored metadata (`:long-description`,
  `:version`, ...) it is dropped unevaluated, and a top-level one (an ASDF
  version guard) is skipped.
- built-in macro names (`cond`, `case`, `when`, `setf`, `push`, ...) cannot be
  redefined.

This list is not exhaustive; rontolisp implements a focused core rather than the
full standard.
