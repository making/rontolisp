# A slot's name needing bars prints bare as its key

Difficulty: Low

SBCL 2.2.9 against the four backends, which agree (2026-12-25), for `(defstruct ks |k l| (|a:b| 2))`:

| `(make-ks :\|k l\| 1)` | the four backends | SBCL |
| --- | --- | --- |
| `prin1`, `princ` | `#S(KS :k l 1 :a:b 2)` | `#S(KS :\|k l\| 1 :\|a:b\| 2)` |
| the same, `*print-case*` `:downcase` | `#S(ks :k l 1 :a:b 2)` | `#S(ks :\|k l\| 1 :\|a:b\| 2)` |

A key is the keyword as `prin1` writes it, under `princ` too. Printed bare, the structure is refused where it is
read back (`odd number of slot name/value items`). SBCL's spelling reads but for `:|a:b|`, which
`StructLiteralFolder.slotIndexOf` does not find (`KS has no slot named :a:b`, measured on the interpreter; SBCL
takes it). A class's instance goes the same way (`#<KC :k l 1>`; SBCL writes no slots there).

The three printers write `:` and the layout's slot name as a text: `LispInstance.renderUnlabelled` and the
instance branches of `_print_val` / `_instToString`; `%pc-instance` (`LispPreludeLibrary`) and `%pos-instance`
(`LispMacroExpander.printObjectInstanceDefun`) from the strings `%obj-print-frame` answers. The type's name
beside it is a symbol handed to the symbol printer (`.kb/clos.md`, "The type's symbol").

Plan: measure two ways, a program with no such slot keeping its bytes in both. (a) `%obj-print-frame` answers the
keys as keywords and the two walks print each as they print any symbol, which also drops the frame's string
building on wasm; (b) the raw printers write a key's spelling baked by the compiler (`LispSymbol.print` of the
keyword) where a layout has a slot that needs bars, and nothing changes otherwise. The wasm layout record's
slot names are read by `_slot_index` too, which compares them with a symbol's name: they stay bare there.

Exit: the table reads as SBCL's on all four backends and what it prints reads back (extend the ci-spec case
`a-type-name-prints-as-its-symbol-in-a-program-with-no-printer-control` and its neighbour with the controls).
