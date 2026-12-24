# values

`(values form...)`

Returns multiple values. In an ordinary (single-value) context every argument is evaluated and the first is the result, like `prog1`; `(values)` reads as nil. The extra values are received by the consumers [`multiple-value-bind`](../macros/multiple-value-bind.md), [`multiple-value-list`](../macros/multiple-value-list.md), [`multiple-value-call`](../macros/multiple-value-call.md) and [`nth-value`](../macros/nth-value.md), from a `values` that is the consumer's form or stands in result position of a function it calls. A `values` anywhere else -- an argument, a binding, a form before the last -- gives its primary value and leaves nothing behind: a function whose result is an ordinary form supplies a single value (extra variables read nil). The function object `#'values` returns every argument too.

```lisp
(multiple-value-list (values 1 2 3)) ; => (1 2 3)
```

```lisp
(values 1 2 3) ; => 1
```

```lisp
(multiple-value-list (progn (values 1 2) 42)) ; => (42)
```
