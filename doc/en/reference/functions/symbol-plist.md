# symbol-plist

`(symbol-plist symbol)`

Returns the symbol's whole property list — the indicator/value pairs [`get`](get.md) indexes into — or `nil` when it has none. Symbols have no identity cells to hang plists on (they compare by name), so the list comes out of the same program-global name-keyed store `get` writes to. `(setf (symbol-plist symbol) list)` replaces the whole list; `symbol-plist` then answers that list itself.

A value that is no symbol signals a `type-error` naming the operator (`SYMBOL-PLIST: The value 5 is not of type SYMBOL`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(symbol-plist 'no-props) ; => NIL
```

```lisp
(setf (get 'my-sym 'color) :red)
(symbol-plist 'my-sym) ; => (COLOR :RED)
```
