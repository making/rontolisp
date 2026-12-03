# symbol-name

`(symbol-name symbol)`

Returns the symbol's name as a string. The reader upcases unescaped symbols like Common Lisp (see the [reader case guide](../../guides/reader-case.md)), so a symbol reports its upcased name — `(symbol-name 'foo)` is `"FOO"` and `(symbol-name 'car)` is `"CAR"`, the Common Lisp answer. A keyword's leading `:`, a [`gensym`](gensym.md)/[`make-symbol`](make-symbol.md) result's `#:` prefix and a package qualifier are all where the symbol lives rather than part of its name, and are stripped — the same text [`princ`](princ.md) prints (`prin1` keeps them). `nil` and `t` are the symbols `NIL` and `T`, so they name themselves upcased like any other symbol.

The name is one object per name on every backend, the same object an equal string literal is, so a table with no `:test` (an `eql` one) keyed by symbol names finds them again. It is a constant: do not modify it.

A value that is no symbol signals a `type-error` naming the operator (`SYMBOL-NAME: The value 5 is not of type SYMBOL`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

The reader supports the Common Lisp escape syntaxes for symbol names: a backslash makes the next character part of the name verbatim, and a `|...|` multiple escape makes everything between the pipes part of the name — whitespace and terminating characters included — so `'|when used|` is one symbol named `"when used"` and `'|Foo|` keeps its mixed case. An escaped colon is part of the name, not a package marker: `'|a:b|` is one symbol named `"a:b"` in the current package, which `prin1` prints back as `|a:b|`.

```lisp
(symbol-name 'foo) ; => "FOO"
```

```lisp
(symbol-name :bar) ; => "BAR"
```

```lisp
(symbol-name 'car) ; => "CAR"
```

```lisp
(intern (symbol-name 'round-trip)) ; => ROUND-TRIP
```

```lisp
(eq (symbol-name 'car) (symbol-name (intern "CAR"))) ; => T
```

```lisp
(symbol-name '|when used|) ; => "when used"
```

```lisp
(symbol-name '|a:b|) ; => "a:b"
```
