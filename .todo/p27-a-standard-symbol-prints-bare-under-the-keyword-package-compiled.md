# p27. A standard symbol prints bare under the `KEYWORD` package on the compile paths

Difficulty: Medium

`prin1` / `~s` with `*package*` bound to a package the compile's registry does not hold spells a
`cl-user` symbol's qualifier and leaves a standard symbol bare. The interpreter prints SBCL's text;
the JVM and both wasm backends do not. Binding `*package*` to `KEYWORD` is the idiom that prints
every symbol in full (cffi's grovel, clsql's `print-readable-symbol` and esrap's `results.lisp` do it).

```lisp
(let ((*package* (find-package :keyword))) (prin1 '(car foo :kw nil)))
; SBCL, interpreter: (COMMON-LISP:CAR COMMON-LISP-USER::FOO :KW COMMON-LISP:NIL)
; JVM, P1, component: (CAR COMMON-LISP-USER::FOO :KW NIL)
```

Measured 2026-12-24 on `73356ac3b` (SBCL 2.2.9): the same for `T`, `LIST`, `QUOTE`, `LAMBDA`,
`&OPTIONAL`, a slot's symbol, what `type-of` answers, a name `read-from-string` or `intern` makes, and
under `(make-package "P" :use nil)`. Right on all four: a keyword, an uninterned symbol, a spelled
`cl-user` symbol, a structure's type name, and a `make-package` package using `cl`.

## Where

- `PackageResolver.symbolPrintTable` walks `registry.designatorTable()`, which holds neither `KEYWORD`
  nor a run-time package, so `SymbolPrintTable.noClPackages` misses both and
  `LispMacroExpander.expandSymbolPrintPrefix` answers no prefix.
- `LispMacroExpander.injectPrintStandardNames` splices the standard names only for a package the
  program defines or enters at top level.
- The interpreter's answer is `PackageResolver.bareSymbolPrefix`.

## Plan

1. Rows first: `a-bare-symbol-prints-qualified-where-the-package-reads-another` (ci-spec, SBCL-checked).
2. `KEYWORD` in the table only where the program binds or assigns `*package*` to something other than
   the literal value of a registered package; `(intern x :keyword)` alone must change no byte. For the
   standard names the program spells in quoted data, `NIL` and `T`, a `bareExcluded` row answers without
   the name table.
3. The name table nearly doubles a small program: a one-line print is 19,862 B raw / 7,790 gzip -9 (P1)
   and a 54,352 B class under a package using `cl`, 37,817 / 16,331 and 65,960 with the table. So decide
   on numbers whether a name no form spells (a run-time read, a computed `intern`) gets it, or stays
   bare as a computed `cl-user` name does (`.kb/pretty-printer.md`, "What a compile path still prints
   bare").
4. A run-time package using no `cl`: its use list is in the run-time package table; ask it, or say in
   that `.kb` paragraph that it prints bare.

Beside it: `(in-package :keyword)` is `No such package: KEYWORD` on all four, where SBCL enters it.
