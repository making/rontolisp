# A computed designator naming `cl`, `cl-user` or `keyword` by another name builds `NAME:SYMBOL`

Difficulty: Low

## Measured (2026-12-25; the shape of ANSI `find-symbol.order.1`)

```lisp
(let ((i 0) x y)
  (values (find-symbol (progn (setf x (incf i)) (string '#:car))
                       (progn (setf y (incf i)) "COMMON-LISP"))
          i x y))
```

answers `COMMON-LISP:CAR 2 1 2` on the JVM, Preview 1 and the component, `CAR 2 1 2` on the
interpreter and SBCL 2.2.9. `LispMacroExpander.computedQualifiedSpelling` compares
`(string designator)` with `"KEYWORD"`, `"CL"` and `"CL-USER"`, so a nickname
(`"COMMON-LISP"`, `"COMMON-LISP-USER"`), a lower-case string or a local nickname falls to
`PKG:NAME`. An `intern` takes the same path.

## Plan

Compare the package `find-package` found (`(eq k :cl)` ...), which every shape of
`computedGuardedSpelling` can bind. Every program with a computed-designator lookup changes
its bytes: measure hello-clack, hello-tiny-routes and hello-ningle (three `string=` over
`%string` become three `eq`).

## Acceptance

- The form above answers `CAR 2 1 2` on the four backends, a line of ci-spec
  `find-symbol-of-a-computed-standard-name`; ANSI `find-symbol.order.1` passes on wasm and
  the JVM.
- The three Workers are no larger.
