# string of a symbol is a fresh string on the compile paths

Difficulty: Medium

`(string s)` of a symbol answers the symbol's name on the interpreter and SBCL -- the same object
`symbol-name` answers -- and a fresh string on the JVM, P1 and the component. `symbol-name` is one
object per name on all four (`.kb/hash-tables.md`, "Strings under eq/eql"), so these diverge:

```lisp
(defvar *s* 'car)
(print (list (eq (string *s*) (symbol-name *s*)) (eq (string *s*) (string *s*))))
```

The interpreter and SBCL print `(T T)`; the three compile paths `(NIL NIL)`. A table with no `:test`
keyed by `(string sym)` misses on them.

## Why it was not done with symbol-name

Every string-designator position (`string=`, `string-equal`, the `string<` family, the trims, the case
conversions) routes through `(string x)` (`LispMacroExpander.normalizeStringDesignatorArg`), so
canonicalizing `string`'s symbol arm on wasm-GC gives nearly every module `_intern` and the row table,
for positions that only read characters.

## Plan

- Measure first: how many modules of `examples/` and the ci-spec program reach a computed `string`
  outside a designator position.
- Give the designator positions their own internal coercion (the fresh string they have now), so
  `string` itself can answer the canonical name like `symbol-name` (`_sym_name` on wasm-GC,
  `String.intern` on the JVM) at the user's sites alone.
- Pin with the ci-spec case `string-identity-edges-string-and-macro-built-constants`.
