# make-symbol

`(make-symbol string)`

Returns a fresh uninterned symbol named `#:<string>` — the same `#:` convention [`gensym`](gensym.md) uses. rontolisp has no intern table (symbols compare by name), so "uninterned" is represented by the `#:` name prefix: the result is never `eq` to a plain symbol with the same spelling, but two `make-symbol` calls with the same string DO yield `eq` symbols (a deviation from Common Lisp, where every `make-symbol` result is a distinct object). For guaranteed-unique temporaries use `gensym`, which appends a counter.

A value that is no string signals a `type-error` naming the operator (`MAKE-SYMBOL: The value 5 is not of type STRING`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(make-symbol "temp") ; => #:|temp|
```

```lisp
(eq (make-symbol "foo") 'foo) ; => NIL
```

```lisp
(symbolp (make-symbol "temp")) ; => T
```
