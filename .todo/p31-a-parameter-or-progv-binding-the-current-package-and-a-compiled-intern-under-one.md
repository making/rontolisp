# The current package where a parameter or `progv` binds it, and a compiled `intern` under a bound one

Difficulty: Medium

Five forms under which the current package is not SBCL's. Measured 2026-12-24 on `d187fb7a9` (SBCL 2.2.9), `*app*` a
package using `cl`, `foo` a `cl-user` symbol:

| form | SBCL | interpreter | JVM, P1, component |
| --- | --- | --- | --- |
| `((lambda (x *package*) (prin1 x)) 'foo *app*)` | `COMMON-LISP-USER::FOO` | `FOO` | as SBCL |
| `(progv '(*package*) (list *app*) (prin1 'foo))` | `COMMON-LISP-USER::FOO` | `FOO` | as SBCL |
| `(let ((*package* *app*)) (symbol-package (intern "NEW")))` | `*app*` | as SBCL | `cl-user` |
| `(let ((*package* *app*)) (symbol-package (gentemp)))` (ANSI `gentemp.1`/`.2`) | `*app*` | as SBCL | `cl-user` |
| `(in-package :keyword)` | enters it | `No such package: KEYWORD` | the same |

Right on all four: `let`, `prog`, `do`, `dolist`, `multiple-value-bind`, `destructuring-bind`, a `&key`
parameter, and `read-from-string` under a bound package.

## Where

- Interpreter: the variable IS the resolver's current package (`LispEvaluator.currentPackageValue`), and
  only `let` swaps it (`rebindCurrentPackage`, `CompiledForms.SpecialLet`). A parameter list and `progv`
  bind a dynamic value nothing reads.
- `intern`: `compiler/CurrentPackageIntern` rewrites a one-argument call only in a program with an
  `in-package` of something other than `cl-user` (`.kb/symbol-runtime-api.md`, "1-arg `intern`"). A value
  given to `*package*` anywhere is as good a reason; `CurrentPackageScan` tells one from a reference, on
  the resolved program.
- `gentemp`: the prelude's body makes that call, and is spliced after the pass.
- `in-package`: `KEYWORD` is in no registry (`PackageRegistry`), so the resolver refuses it. A form after it
  reads its names as keywords.

## Plan

1. The parameter and `progv` on the interpreter, by the swap `let` makes. Rows beside ci-spec
   `a-bare-symbol-prints-qualified-where-the-package-reads-another`.
2. The `intern` gate. A program that binds `*package*` around no `intern` must not change a byte.
3. `(in-package :keyword)`: decide by who writes it; nothing met so far does.
