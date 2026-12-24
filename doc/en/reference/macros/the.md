# the

`(the type form)`

Evaluates `form` and returns its value unchanged. The type is not checked, and the interpreter ignores it, so annotated library sources load unchanged. The compilers read two kinds of type as a declaration, as `declare` describes: a range of integers within 64 bits -- `(the (signed-byte 32) form)` -- lets the WASM and JVM backends take the value as a raw machine integer, and on the WASM backend the name of a structure around the argument of one of its slot readers -- `(point-x (the point p))`, the structure the reader's own or one that includes it -- reads the slot with no test of what the reader is handed, which makes the compiled module smaller and faster (except under `--optimize=size`, which keeps the reader's call). A value that is not of the type is undefined behavior in Common Lisp: such a slot read traps on WASM, where an undeclared one signals a `type-error`. Use `check-type` for an actual runtime type assertion.

```lisp
(the integer (+ 1 2)) ; => 3
```
