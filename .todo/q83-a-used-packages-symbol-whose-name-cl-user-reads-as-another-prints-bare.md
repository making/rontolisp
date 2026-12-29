# A used package's symbol whose name cl-user reads as another prints bare where no form spells it

Difficulty: Low

```lisp
(defpackage :lib (:use :cl) (:export #:foo #:bar))
(shadow 'foo)
(use-package :lib)
(print (read-from-string "(foo lib:foo bar)"))
```

2026-12-29: the interpreter and SBCL 2.2.9 print `(FOO LIB:FOO BAR)`, the JVM and both WASM outputs `(FOO FOO BAR)`,
two symbols alike. The same for `(intern "FOO" :lib)`, for a computed name, after a `shadowing-import` of another
package's `foo`, and beside a printer control (`*print-case*`). Right where a form spells `lib:foo`.

`PackageResolver.widenedClUser` takes, where the program can print a name no form spells, what `cl-user` reads each
exported name of the packages it uses as: here its own `FOO`. The used package's symbol is no candidate, so nothing
puts it in `excluded`, and the rule (used, and external) has it bare.

## Plan

1. Extend the standalone ci-spec case `a-cl-user-that-uses-a-package-prints-its-symbols-bare`.
2. Take the symbol each exported name is in the used package too: another package's where that re-exports it. A
   prototype that took `LIB:NAME` as spelled listed such a one for nothing (18 bytes raw).
3. Only a program whose output is wrong grows: the one above 45,247 / 23,319 -> 45,294 / 23,346 (P1 raw / `gzip -9`,
   prototype). The Workers were byte-identical with it.
