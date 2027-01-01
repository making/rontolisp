# defgeneric

`(defgeneric name (param...) option...)`

Defines a generic function and returns it: its metaobject in a program that uses [`add-method`](../functions/add-method.md) and its siblings, elsewhere the function `#'name` answers. Methods are added with [`defmethod`](defmethod.md) — specializers may appear on **any** required parameter, and a call runs the most specific matching method (parameters ranked leftmost-first); calling the generic with no matching method signals an error. A `defgeneric` is optional — the first `defmethod` implicitly creates the generic — but declares the lambda list every method must be congruent with ([defmethod](defmethod.md#lambda-list-congruence)). A `defgeneric` that an existing method is not congruent with signals a `program-error` and leaves the generic as it was; evaluating a `defgeneric` again removes the methods its earlier `(:method ...)` clauses defined. On the compilation paths `defgeneric` is supported below the top level too -- in a `let`/`let*` body, whose bindings its `(:method ...)` clauses may close over, under a conditional, in a loop, in a function body -- and a second `defgeneric` of one name may change the number of required parameters only where no form before it can call the first definition; the build is refused otherwise. The generic function is an ordinary function, so `#'name` and `funcall` work. A call runs the generic function as it is after its arguments have been evaluated, so a class or method the arguments define joins that call. `name` may also be a setf function name `(setf reader)` (see [defmethod](defmethod.md)).

The lambda list may continue past the required parameters with `&optional`/`&rest`/`&key` (the dispatcher forwards the tail to the selected method), and inline `(:method [qualifier] (param...) body...)` clauses define methods in the `defgeneric` itself. `(:documentation "...")` is recorded and ignored, and so is `(declare ...)`. `(:argument-precedence-order param...)` names the order the required parameters' specializers are compared in, most significant first, in place of leftmost-first: with `(:argument-precedence-order y x)`, of two applicable methods the one with the more specific `y` specializer runs first. `(:generic-function-class C)` and `(:method-class C)` name the metaobject classes of the generic function and its methods (see [`add-method`](../functions/add-method.md)).

`(:method-combination NAME [:most-specific-first | :most-specific-last])` selects one of the CLHS **short-form** combinations — `progn`, `and`, `or`, `+`, `list`, `nconc`, `append`, `max`, `min`. The effective method is then that operator applied to EVERY applicable method whose qualifier is the combination name, most specific first (`:most-specific-last` reverses the order); `:around` methods wrap the combined form as usual. A method whose qualifier the combination does not recognize — a primary without the combination name, or a `:before`/`:after` — is added where it is defined and signals an error when a call's applicable methods include it; a call with no applicable primary method signals an error before any `:around` method runs (CLHS 7.6.4–7.6.6). A primary method carries the combination name as its qualifier: `(defmethod encode-slots progn ((o point)) ...)`.

```lisp
(defclass shape () ())
(defclass square (shape) ())
(defgeneric describe-parts (x) (:method-combination list))
(defmethod describe-parts list ((x shape)) 'shape)
(defmethod describe-parts list ((x square)) 'square)
(describe-parts (make-instance 'square)) ; => (SQUARE SHAPE)
```

A combination [`define-method-combination`](../macros/define-method-combination.md) defined is selected the same way, with its arguments, and `standard` names the default one. Any other option is a `program-error` where the definition runs, and so are an option but `:method` and `declare` written twice, an `:argument-precedence-order` that does not name each required parameter once, and a combination that does not exist. The name of a standard macro or special operator (`when`, `if`) is no generic function's: a `defgeneric` or `defmethod` of it is a `program-error` too.

```lisp
(defgeneric area (shape)
  (:documentation "The area of a shape."))
(defmethod area (shape) 0)
(defmethod area ((shape (eql :unit-square))) 1)
(list (area :unit-square) (area :dot) (funcall #'area :unit-square)) ; => (1 0 1)
```

Calling a generic that has no applicable method signals an error (`No applicable method: G on INTEGER`), so it is shown here statically rather than as a runnable example:

```console
(defgeneric g (x))
(g 1)
```
