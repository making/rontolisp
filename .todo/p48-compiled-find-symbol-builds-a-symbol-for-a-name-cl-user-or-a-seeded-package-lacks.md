# Compiled `find-symbol` builds a symbol for a name `cl-user` or a seeded package lacks

Difficulty: High

A package the program defines answers nil for a name it lacks on the compile paths
(`.kb/packages.md`, "A package known whole"). `cl-user`, `cl` under a computed name and the
seeded packages still build a symbol.

## Measured (2026-12-25; the interpreter and SBCL 2.2.9 answer `(NIL NIL)` to each)

| form | JVM, Preview 1, component |
| --- | --- |
| `(find-symbol "aBmAchb1c" "COMMON-LISP-USER")` (ANSI `find-symbol.5`) | `(\|aBmAchb1c\| :INTERNAL)` |
| `(find-symbol (name-of "NO-SUCH" "-NAME"))` | `(NO-SUCH-NAME :INTERNAL)` |
| `(find-symbol (name-of "NO-SUCH" "-NAME") :cl-user)`, the designator literal or in a variable | `(NO-SUCH-NAME :INTERNAL)` |
| `(find-symbol (name-of "NO-SUCH" "-NAME") "CL")` | `(NO-SUCH-NAME :EXTERNAL)` |

`name-of` is `(concatenate 'string a b)`. The literal one-argument form folds to nil already.

## What `cl-user` needs that a program package did not

- Its one-argument `intern` records nothing: a program's bare `(intern x)` and the `cl-user`
  arm of `CurrentPackageIntern`'s rewrite are the backend primitive. A table needs them routed
  to `%baked-note`, the implementation's own `(intern "PKG::NAME")` calls left out.
- Every spliced library's names are its members, so it is never known whole
  (`PackageRegistry.isBuiltinPackageName`). Its row would hold what the compilers' resolver
  mints there: measure the row first (hello-clack's whole marker lists 214 `cl-user` names the
  macro-time reader read).
- The literal fold of `(find-symbol "X")` does not see an `intern` made when the program runs.
- `cl` under a computed name: `internSpellingBuild` interns any name. Where the table of the
  standard names travels, the answer is `(if (%standard-name-p n) (intern n) nil)`.
- A seeded package under a computed designator (`uiop`, ...): its row is not served (its
  re-exports would ride in every program that computes a designator). In a program that
  carries the accessible columns (`WholeRows.COLUMNS`) the column answers at no cost in data.

## Acceptance

- The four forms answer `(NIL NIL)` on the four backends, in a ci-spec case; ANSI `packages`
  `find-symbol.5` passes on wasm and the JVM.
- hello-clack, hello-tiny-routes and hello-ningle (`--no-wasi --optimize=size`) are no
  larger, raw and `gzip -9`; a program without such a lookup keeps its bytes.
