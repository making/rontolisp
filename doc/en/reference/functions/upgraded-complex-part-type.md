# upgraded-complex-part-type

`(upgraded-complex-part-type type &optional environment)`

Returns the upgraded part type for a complex type specifier: a subtype of `real` answers itself, anything else signals an error. The optional `environment` is evaluated and ignored. Works on all four backends.

```lisp
(upgraded-complex-part-type 'integer) ; => INTEGER
```

```lisp
(upgraded-complex-part-type '(integer 0 10)) ; => (INTEGER 0 10)
```
