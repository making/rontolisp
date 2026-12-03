# code-char

`(code-char code)`

Returns the character whose code point is the integer `code` (for example `66` yields `#\B`). It is the inverse of `char-code`.

A code that is no integer in `[0, char-code-limit)` -- a negative or too large integer, a non-integer -- signals a `type-error` naming the operator (`CODE-CHAR: The value -1 is not of type (MOD 1114112)`), its expected type the list `(MOD 1114112)`, as SBCL. On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(code-char 66) ; => #\B
```
