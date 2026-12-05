# string

`(string x)`

Coerces a *string designator* to a string. A string is returned unchanged, a symbol yields its [`symbol-name`](symbol-name.md) (a keyword's leading `:` and a gensym's `#:` are package markers and are stripped), and a character yields a one-character string. `t` and `nil` coerce like symbols (`"T"` / `"NIL"`). Symbols read upcased like Common Lisp, so `(string 'foo)` is `"FOO"` and `(string 'car)` is `"CAR"`. A symbol's string is the very object `symbol-name` answers, one per name, so a table with no `:test` keyed by it finds its entries; a character's is a fresh string.

A non-designator argument signals a `type-error` naming the operator whose designator position it reached, its expected type `(OR STRING SYMBOL CHARACTER)`: `(string 5)` reports `STRING: The value 5 is not of type (OR STRING SYMBOL CHARACTER)`, `(string-upcase 5)` and `(string< "a" 5)` name `STRING-UPCASE` and `STRING<`. On the wasm-GC backends a program with no catching form signals a `simple-error` there instead. `string` is the single coercion every string-designator position routes through -- the [`string-trim`](string-trim.md) family's trimmed value, the case operators, [`string=`](string-eq.md) and the ordering predicates -- so anything it accepted silently would become a wrong answer there instead of a type error.

```lisp
(string 'foo) ; => "FOO"
```

```lisp
(eq (string 'car) (symbol-name 'car)) ; => T
```

```lisp
(string #\a) ; => "a"
```

```lisp
(string "already") ; => "already"
```
