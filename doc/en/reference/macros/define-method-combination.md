# define-method-combination

`(define-method-combination name [:operator op] [:identity-with-one-argument b] [:documentation d])`

`(define-method-combination name lambda-list (group...) [(:arguments . lambda-list)] [(:generic-function var)] declaration... [documentation] form...)`

Defines a method combination, which a [`defgeneric`](../special-forms/defgeneric.md) selects with `(:method-combination name argument...)`. Under one, any atoms in a [`defmethod`](../special-forms/defmethod.md) ahead of its lambda list are the method's qualifiers. Define the combination ahead of the generic.

The long form's forms compute the effective method form. They run with `lambda-list` bound to the unevaluated arguments of `:method-combination`, and with each group's variable bound to the applicable methods of that group, most specific first. A group is `(variable selector... [:order form] [:required form] [:description string])`: a method joins the first group it matches, a selector being a list of qualifiers to match (`*` for anything, as an element or as the tail), `*`, or the name of a predicate taking the qualifiers. `:order` evaluates to `:most-specific-first` or `:most-specific-last`, and a true `:required` signals where the generic is called with no method in the group. So do another `:order` and, but in a `*` group standing alone, two methods of one group with the same specializers. In the answer, `(call-method m (next...))` calls method `m` with its next methods, an element of which may be `(make-method form)`. `(:arguments . lambda-list)` binds each variable to a form evaluating to an argument of the generic: its required, `&optional` and `&key` parameters are matched to the generic's section by section, one without an argument taking its default, and a `&rest` variable stands for the rest list.

```lisp
(define-method-combination collecting (&optional (order :most-specific-first))
  ((around (:around))
   (primary (collecting) :order order :required t))
  (let ((form `(list ,@(mapcar (lambda (m) `(call-method ,m)) primary))))
    (if around
        `(call-method ,(first around) (,@(rest around) (make-method ,form)))
        form)))
(defgeneric parts (x) (:method-combination collecting :most-specific-last))
(defmethod parts collecting ((x number)) :number)
(defmethod parts collecting ((x integer)) :integer)
(defmethod parts :around ((x integer)) (list :around (call-next-method)))
(parts 1) ; => (:AROUND (:NUMBER :INTEGER))
```

The short form is the same over `(call-method m)` of every method whose qualifier is `name`, passed to the operator `op` (`name` by default). With a true `:identity-with-one-argument` a single method is called alone.

```lisp
(define-method-combination total :operator + :identity-with-one-argument t)
(defgeneric weight (x) (:method-combination total))
(defmethod weight total ((x number)) 1)
(defmethod weight total ((x integer)) 10)
(list (weight 5) (weight 1.5)) ; => (11 1)
```

The forms run as a generic's dispatcher is generated, once per argument shape it tells apart: while the program compiles on the compiled backends, so a function they call has to be defined at that point. A definition below the top level counts for the whole program there, and its forms see the variables of a `let` around it that are bound to a constant. A method object there answers `method-qualifiers` and nothing else. After an [`add-method`](../functions/add-method.md) or `remove-method` at run time, a call of such a generic the added or removed method applies to signals an error.
