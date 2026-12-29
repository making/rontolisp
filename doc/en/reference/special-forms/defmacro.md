# defmacro

`(defmacro name lambda-list body...)`

Defines a user macro named `name` and returns the name symbol. A macro call receives its argument forms **unevaluated**: the `body` runs at expansion time with the parameters bound to the raw forms, and the form it returns (the expansion) is evaluated in place of the call. The lambda list is a macro lambda list, destructured over the argument forms like [`destructuring-bind`](../macros/destructuring-bind.md): `&whole`, `&optional` (with defaults), `&rest`/`&body` or a dotted tail, `&key`, and `&aux` are supported, and patterns nest where that page lists; `&environment` is accepted: its parameter holds the symbol macros in scope at the call, for [`macroexpand`](../functions/macroexpand.md) to read, and is nil in a program without any. `constantp`/`get-setf-expansion` take it and ignore it. With such an extended lambda list, a surplus or missing argument form signals a `program-error` at expansion time; a plain lambda list (required parameters plus one trailing `&rest`/`&body`) keeps the strict argument-count check. A standard operator (`when`, `setf`, ...) cannot be redefined, and a macro has no function value (`#'name` is an error).

Macro bodies usually build the expansion with the backquote template syntax, which is also available anywhere else in a program:

- `` `form `` quotes `form` except where a comma unquotes it
- `,expr` inserts the value of `expr`
- `,@expr` splices the value of `expr` (a list) into the surrounding list
- `',@expr` (a splice directly after `'` or `#'`) builds a `(quote ...)`/`(function ...)` list from the spliced elements; with the customary one-element splice the result reads back as `'x`/`#'x`
- `,.expr` splices like `,@expr` (CL permits it to destroy the spliced list; here it never does)

Nested backquote (a backquote template inside another) is supported and fully expanded at read time, so classic macro-writing macros such as `once-only` work. Use [`gensym`](../functions/gensym.md) to generate capture-safe temporaries in macro bodies, and [`macroexpand-1`](../functions/macroexpand-1.md)/[`macroexpand`](../functions/macroexpand.md) to inspect an expansion.

The interpreter expands macro calls at evaluation time (so `defmacro` also works in the REPL and via `load`/`eval`). On the compilation path the CLI fully expands every macro call **before** the JVM/WASM compilers run and removes the definitions, so compiled output contains only ordinary forms; consequently a macro must be defined before its first use. A `defmacro` below the top level -- in a function body or a `let` -- is registered there too, when the program is compiled rather than when the form runs, and the form answers the name; its expander sees the local functions, the local macros and the symbol macros around it, and a surrounding `let` variable only when the binding's init is a constant the body never assigns. The forms a compiled program evaluates at run time are another matter: a `defmacro` run by then -- one below the top level whose macro they can name, or one handed to `eval` -- expands the calls in the forms evaluated after it, closing over the variables around it ([Compiled eval Limitations](../../guides/eval-limitations.md)).

```lisp
(defmacro my-unless (test &body body)
  `(if ,test nil (progn ,@body)))
(my-unless (> 1 3) 'a 'b) ; => B
```

```lisp
(defmacro swap! (a b)
  `(let ((__tmp ,a))
     (setq ,a ,b)
     (setq ,b __tmp)))
(setq x 1)
(setq y 2)
(swap! x y)
(list x y) ; => (2 1)
```

```lisp
(defmacro with-point ((x y) form &key (scale 1))
  `(destructuring-bind (,x ,y) ,form
     (list (* ,x ,scale) (* ,y ,scale))))
(with-point (px py) '(3 4) :scale 10) ; => (30 40)
```

```lisp
(flet ((doubled (form) `(* 2 ,form)))
  (defmacro twice (x) (doubled x)))
(twice 21) ; => 42
```
