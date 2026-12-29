# A compiled run-time read keeps the spelling of a built-in package's nickname and of its internal names

Difficulty: Medium

```lisp
(defun rd (x) (read-from-string x))
(print (list (eq (rd "rl:version") 'rontolisp:version) (eq (rd "rontolisp::version") 'rontolisp:version)
             (eq (rd "asdf::author") 'asdf::author) (eq (rd "uiop/os::getenv") 'uiop:getenv)))
```

2026-12-29:

| | answer |
|---|---|
| interpreter | `(T T T T)` |
| JVM, WASM Preview 1 | `(NIL NIL T NIL)` |
| component, and all three with a `defpackage` of the program's own in front | `(T T NIL T)` |

- A program with no `%read-home` reads a token as the symbol it spells, so a nickname (`rl:`, `la:`, `flex:`) and
  the other number of colons make another symbol. Only what a package passes on from another is answered
  (`BakedSymbolAccess.reExports`, `.kb/read-load-streams.md`, "A symbol token reads in the current package").
- `%read-home` interns through `%baked-access`, whose build for a seeded package is the external spelling
  (`PackageResolver`'s `permissiveAnswer`): `asdf::author` becomes `ASDF:AUTHOR`.

## Plan

1. The readers' table (`emitReExported`, 6 bytes a symbol the module spells) could take the own names too, by every
   nickname. Measure first: nearly every program that reads names `rontolisp:`, and pays some 240 bytes for the
   search. P1 raw of hello-ningle, httpbin and a small reader. The number of colons alone may be cheaper as
   `_intern_sym` tries it.
2. Under `%read-home`: a held internal name of a seeded package answers itself.
3. Extend the ci-spec case `a-run-time-read-in-a-cl-user-that-uses-a-package`.
