# symbol-name pays a hash lookup per call on the compile paths

Difficulty: Medium

`symbol-name` answers one object per name on all four backends (`.kb/hash-tables.md`, "Strings under
eq/eql"). The compile paths get it by canonicalizing the framed spelling on EVERY call: the JVM
`String.intern`s the string it built, wasm-GC's `_sym_name` renders the name, copies it to linear
memory and looks it up in `_intern`'s table.

Measured 2026-12-04 (7,000,000 calls of `(symbol-name s)` over seven symbols, best of five alternating
runs, ms): JVM 576 -> 1,387, P1 951 -> 1,618 -- about 110 ns a call on each.

## Plan

- Cache the name per symbol, so a call after the first is a lookup keyed by the symbol, with no
  rendering:
  - JVM: a map from the symbol (a bare `String`, hashed already) to its interned framed name, in the
    generated class (the pattern `JvmDynVarRuntimeBuilder`'s static tables use), only in a class with a
    computed `symbol-name` site.
  - wasm-GC: a direct-mapped table keyed by the symbol's id (the intern offset, or the counter of an
    uninterned symbol) holding the name's id and byte length; a hit is `_str_build(id, len)`, since
    the canonical bytes stay at that offset. Carve it off the heap at the first call, as `_intern`
    grows its table, so a module's addresses do not move.
- Re-measure with the program above; a module with no computed `symbol-name` keeps its bytes.
