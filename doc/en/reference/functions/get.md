# get

`(get symbol indicator &optional default)`

Reads the symbol's property list entry for `indicator`, or `default` when absent; `(setf (get symbol indicator [default]) value)` writes it, a `default` being evaluated and ignored. Symbols have no identity cells to hang plists on (they compare by name), so the store is one program-global name-keyed table.

A value that is no symbol signals a `type-error` naming the operator (`GET: The value 5 is not of type SYMBOL`), through `(setf (get ...))` too. On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(setf (get 'my-sym 'color) :red)
(get 'my-sym 'color) ; => :RED
```

```lisp
(get 'my-sym 'absent :fallback) ; => :FALLBACK
```
