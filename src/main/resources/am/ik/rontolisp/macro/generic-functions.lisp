;; The generic-function protocol (AMOP 5.3-5.5): generic function and method
;; METAOBJECTS for a program that asks for them -- ensure-generic-function,
;; add-method / remove-method / find-method, closer-mop's ensure-method and the
;; readers. A generic function metaobject is a FUNCALLABLE instance of
;; standard-generic-function (or of the class its defgeneric names), a method one
;; of standard-method (or of the generic's method class); slots are read by name.
;;
;; The generics a program DEFINES keep their compiled dispatchers: a method added
;; or taken out at RUN time is in its generic's row of the run-time method table,
;; which every dispatcher consults first (LispMacroExpander.withDynamicDispatchArm):
;; with a row, the dispatcher computes every method's entry -- applicability and
;; precedence keys --, leaves out what the row says is out (%gf-applicable) and runs
;; the standard method combination over the rest (%dynamic-dispatch,
;; dynamic-classes.lisp). A generic made only at run time dispatches over its row
;; alone. A defmethod on a generic whose defgeneric names a generic-function class
;; reaches add-method with a metaobject of the method it defined
;; (%gf-static-method-added), so a user add-method method sees it (contextl clears
;; its layer caches from one).
;;
;; Injected only into programs naming the protocol (LispMacroExpander gate); the
;; interpreter evaluates the forms at the first use. Canonical shape, like
;; mop-protocol.lisp; the one prelude defun used is print-unreadable-object's type
;; name, which the protocol's gate selects (the prelude splice ran before the
;; prepend).

;; Generic function key -> metaobject. The key is the symbol naming the
;; generic's function: a (setf x) name's %setf- writer symbol.
(defvar %gf-metaobjects% nil)

;; Generic function key -> what changed at run time, in order: METHOD for one added,
;; (METHOD) where the compiled method of its qualifiers and specializers is out of the
;; generic, and (METHOD . t) for one added where there may be such a compiled method.
(defvar %gf-runtime-method-table% nil)

;; What the run-time dispatch answered (%gf-effective-method): a tree whose cells are
;; (key . cells), the generic function's key under the root and each required argument's
;; %gf-argument-key under the one before it, and of the last (key . function). A change of
;; what a dispatch depends on leaves the tree behind (%gf-forget), so a call that read
;; something before the change stores what it computed from it where no later call looks.
(defvar %gf-effective-methods% nil)

;; A new object for every test that tells two arguments of one %gf-argument-key apart: what
;; was computed meanwhile is not remembered.
(defvar %gf-by-value% nil)

;; Generic function key -> (class method-class lambda-list name) of a defgeneric
;; that named its metaobject classes.
(defvar %gf-declarations% nil)

;; eql-specializer metaobjects by object (closer-mop:intern-eql-specializer).
(defvar %gf-eql-specializers% nil)

;; A compiled method's function -> the metaobject compute-applicable-methods answers
;; for it.
(defvar %gf-static-method-objects% nil)

(defun %gf-required-args (lambda-list)
  ;; The parameters ahead of the first lambda-list keyword.
  (let ((out nil) (done nil))
    (dolist (parameter lambda-list)
      (if (or done (member parameter lambda-list-keywords))
          (setq done t)
          (setq out (cons parameter out))))
    (reverse out)))

(defun %gf-row (key table) (assoc key table :test #'equal))

(defun %gf-key (name)
  (if (consp name) (%setf-function-symbol (car (cdr name))) name))

(defun %gf-runtime-methods (key)
  ;; What every dispatcher asks first, the generic's row (key element...): nil keeps
  ;; the compiled dispatch.
  (if %gf-runtime-method-table% (%gf-row key %gf-runtime-method-table%) nil))

(defun %gf-metaobject (name) (cdr (%gf-row (%gf-key name) %gf-metaobjects%)))

(defun %gf-installed-p (name)
  ;; Whether the name's function is its metaobject: a definition of the generic
  ;; leaves it there, and the metaobject's %STATIC is the compiled dispatcher.
  (let ((gf (%gf-metaobject name)) (key (%gf-key name)))
    (if (and gf (fboundp key)) (eq (fdefinition key) gf) nil)))

(defun %gf-declare (name class method-class lambda-list)
  ;; A defgeneric naming its generic-function class (or method class): the
  ;; metaobject made for it is an instance of that class.
  (setq %gf-declarations%
        (cons (cons (%gf-key name) (list class method-class lambda-list name))
              %gf-declarations%))
  name)

(defun %gf-class-designator (designator)
  (if (symbolp designator) (find-class designator) designator))

(defun %gf-invoke (gf key args)
  ;; The function of the metaobject of a generic made at run time, over its run-time
  ;; methods alone.
  (let* ((method (car (cdr (%gf-runtime-methods key))))
         (found
          (if method
              ;; A method has a specializer per required parameter.
              (%gf-remembered key args
               (nthcdr (length (slot-value method 'specializers)) args))
              nil))
         (function
          (if (consp found)
              (%gf-effective-method found key args nil
                                    (%gf-precedence-indexes gf))
              found)))
    (if function
        (apply (the rontolisp::%function function) args)
        (%gf-no-applicable-method (slot-value gf 'name) args))))

(defun %gf-no-applicable-method (name args)
  (error "There is no applicable method for the generic function ~S when called with arguments ~S."
         name args))

(defun %gf-make (name class method-class lambda-list argument-precedence-order)
  (let* ((key (%gf-key name))
         (static (if (fboundp key) (fdefinition key) nil))
         (initargs
          (append (list ':name name ':lambda-list lambda-list)
                  (if method-class
                      (list ':method-class (%gf-class-designator method-class))
                      nil)
                  (if argument-precedence-order
                      (list ':argument-precedence-order
                            argument-precedence-order)
                      nil)))
         (gf (apply #'make-instance (%gf-class-designator class) initargs)))
    (if (slot-value gf 'method-class)
        nil
        (setf (slot-value gf 'method-class) (find-class 'standard-method)))
    (setf (slot-value gf '%static) static)
    ;; The funcallable instance's function (LispLayout.FUNCALLABLE_CELL). The compiled
    ;; dispatcher of a generic the program defines consults the run-time methods itself.
    (%obj-set gf -2 (or static (lambda (&rest args) (%gf-invoke gf key args))))
    (setq %gf-metaobjects% (cons (cons key gf) %gf-metaobjects%))
    (setf (fdefinition key) gf)
    gf))

(defun %gf-ensure (name)
  ;; The metaobject of a generic, made on first request: of the class its
  ;; defgeneric declared, else standard-generic-function.
  (let ((gf (%gf-metaobject name)))
    (if gf
        gf
        (let ((declared
               (cdr (assoc (%gf-key name) %gf-declarations% :test #'equal))))
          (if declared
              (%gf-make (car (cdr (cdr (cdr declared)))) (car declared)
                        (car (cdr declared)) (car (cdr (cdr declared))) nil)
              (%gf-make name 'standard-generic-function nil nil nil))))))

(defun ensure-generic-function (name &rest initargs &key
                                     (generic-function-class nil class-p)
                                     lambda-list method-class
                                     argument-precedence-order
                                     &allow-other-keys)
  (let ((gf (%gf-metaobject name)))
    (if gf
        gf
        (if class-p
            (%gf-make name generic-function-class method-class lambda-list
                      argument-precedence-order)
            (let ((declared
                   (cdr
                    (assoc (%gf-key name) %gf-declarations% :test #'equal))))
              (if declared
                  (%gf-ensure name)
                  (%gf-make name 'standard-generic-function method-class
                            lambda-list argument-precedence-order)))))))

;; The readers.
(defun closer-mop:generic-function-name (gf) (slot-value gf 'name))

(defun closer-mop:generic-function-methods (gf) (slot-value gf 'methods))

(defun closer-mop:generic-function-method-class (gf)
  (slot-value gf 'method-class))

(defun closer-mop:generic-function-argument-precedence-order (gf)
  (let ((order (slot-value gf 'argument-precedence-order)))
    (if order order (%gf-required-args (slot-value gf 'lambda-list)))))

(defun closer-mop:generic-function-method-combination (gf)
  (slot-value gf 'method-combination))

(defun closer-mop:generic-function-declarations (gf)
  (slot-value gf 'declarations))

(defun method-qualifiers (method) (slot-value method 'qualifiers))

(defun closer-mop:method-specializers (method)
  (slot-value method 'specializers))

(defun closer-mop:method-lambda-list (method) (slot-value method 'lambda-list))

(defun closer-mop:method-function (method) (slot-value method 'function))

(defun closer-mop:method-generic-function (method)
  ;; A method add-method has not seen has its generic's name only.
  (let ((gf (slot-value method 'generic-function))
        (name (slot-value method '%static-key)))
    (if (or gf (null name)) gf (%gf-ensure name))))

(defun closer-mop:intern-eql-specializer (object)
  (let ((hit (assoc object %gf-eql-specializers% :test #'eql)))
    (if hit
        (cdr hit)
        (let ((specializer
               (make-instance 'closer-mop:eql-specializer :object object)))
          (setq %gf-eql-specializers%
                (cons (cons object specializer) %gf-eql-specializers%))
          specializer))))

(defun closer-mop:eql-specializer-object (specializer)
  (slot-value specializer 'object))

;; Calling a method: a method metaobject's function takes the argument list and
;; the next methods (AMOP); a plain function in that list is a next method of
;; the compiled chain, called on the arguments.
(defun %gf-call-method (method args next-methods)
  (if (functionp method)
      (apply (the rontolisp::%function method) args)
      (funcall (the rontolisp::%function (slot-value method 'function)) args
               next-methods)))

(defun %gf-next-method (next)
  ;; The rest of the effective method as a method metaobject, the next methods'
  ;; element type a method function may take apart (method-function).
  (make-instance 'standard-method
                 :function (lambda (args next-methods)
                             (apply (the rontolisp::%function next) args))))

(defun %gf-call-next (next-methods args cnm-args)
  (if next-methods
      (%gf-call-method (car next-methods) (if cnm-args cnm-args args)
                       (cdr next-methods))
      (error "There is no next method.")))

(defun %gf-method-function (lambda-expression)
  ;; The method function of a lambda expression (closer-mop's make-method-lambda
  ;; shape): call-next-method and next-method-p are bound over the next methods
  ;; where the lambda expression names them. Its own variables are gensyms and
  ;; %gf-call-next goes in as a function object: the definition spells no symbol
  ;; of this runtime, whose names the compile paths would read in the program's
  ;; package where they precompile it (CompiledTemplates).
  (let ((args (gensym "ARGS"))
        (next (gensym "NEXT"))
        (cnm-args (gensym "CNM-ARGS")))
    (compile nil
             (list 'lambda (list args next)
                   (if (%gf-names-next-method-p lambda-expression)
                       (list 'flet
                        (list (list 'call-next-method (list '&rest cnm-args)
                                    (list 'funcall #'%gf-call-next next args
                                          cnm-args))
                              (list 'next-method-p nil (list 'if next t nil)))
                        (list 'apply (list 'function lambda-expression) args))
                       (list 'apply (list 'function lambda-expression)
                             args))))))

(defun %gf-names-next-method-p (form)
  (if (consp form)
      (if (%gf-names-next-method-p (car form))
          t
          (%gf-names-next-method-p (cdr form)))
      (if (member form '(call-next-method next-method-p)) t nil)))

(defun %gf-static-method-function (function)
  ;; The method function of a method a defmethod defined: its compiled body
  ;; takes its next method first.
  (lambda (args next-methods)
    (apply (the rontolisp::%function function)
           (if next-methods
               (lambda (&rest next-args)
                 (%gf-call-method (car next-methods) next-args
                                  (cdr next-methods)))
               nil) args)))

;; Precedence keys of a run-time method's specializers, on the scale of
;; LispMacroExpander.dynamicMethodEntry: 0 for an eql specializer, 10000 plus the
;; class's position in the argument's class precedence list, the built-in rank
;; times 1000 for a built-in class, 1000000 for t; nil when it does not apply.
(defun %gf-specializer-key (specializer arg)
  (if (typep specializer 'closer-mop:eql-specializer)
      (let ((object (slot-value specializer 'object)))
        (setq %gf-by-value% (list nil))
        (if (if (symbolp object) (equal arg object) (eql arg object)) 0 nil))
      (%class-key arg specializer)))

;; Built-in class name -> its static rank (LispMacroExpander.specializerRank),
;; set by the generic-function protocol, whose run-time methods may name one.
(defvar %class-key-ranks% nil)

(defun %instance-cpl (x)
  ;; The class precedence list of an instance's class, computed over the class
  ;; metaobjects; nil for a value that is no instance.
  (if (%obj-is x '|%class-%DYNAMIC-OBJECT%|)
      (%obj-ref x 1)
      (if (%obj-p x)
          (let ((class (class-of x)))
            (if (%obj-p class) (%dynamic-cpl class) nil))
          nil)))

(defun %class-key (instance class)
  ;; The precedence key of a class specializer for any argument, on the scale of
  ;; %dynamic-class-key: 10000 plus the class's position in the argument's class
  ;; precedence list, the static rank times 1000 for a built-in class the
  ;; argument is of (t: 1000000), nil when the class does not apply.
  (let* ((name (slot-value class 'name))
         (position
          (if (member name '(t standard-object structure-object))
              nil
              (let ((cpl (%instance-cpl instance)))
                (if cpl (position class cpl :test #'eq) nil)))))
    (cond (position (+ 10000 position))
          ((eq name t) 1000000)
          (t
           ;; A vector is an array to %class-designator, a fixnum an integer.
           (if (typep class 'built-in-class)
               (setq %gf-by-value% (list nil))
               nil)
           (if (typep instance class)
               (let ((rank (%gf-row name %class-key-ranks%)))
                 (* 1000 (if rank (cdr rank) 220)))
               nil)))))

(defun %gf-precedence-indexes (gf)
  ;; The required parameters' indexes in the generic's argument precedence order,
  ;; nil for the leftmost-first order.
  (let ((order (slot-value gf 'argument-precedence-order))
        (required (%gf-required-args (slot-value gf 'lambda-list))))
    (if (and order (= (length order) (length required)))
        (mapcar (lambda (parameter) (position parameter required)) order)
        nil)))

(defun %gf-runtime-entry (method args order)
  (let ((keys nil) (applicable t) (rest args))
    (dolist (specializer (slot-value method 'specializers))
      (if applicable
          (let ((key (%gf-specializer-key specializer (car rest))))
            (if key (setq keys (cons key keys)) (setq applicable nil))
            (setq rest (cdr rest)))
          nil))
    (if applicable
        (cons (car (slot-value method 'qualifiers))
              (cons (let ((function (slot-value method 'function)))
                      (lambda (next &rest call-args)
                        (funcall (the rontolisp::%function function) call-args
                                 (if next (list (%gf-next-method next)) nil))))
                    (let ((keys (reverse keys)))
                      ;; The order %dynamic-dispatch compares the keys in.
                      (if order
                          (mapcar (lambda (index) (nth index keys)) order)
                          keys))))
        nil)))

(defun %gf-entries (entries row args order)
  ;; (out entry...) of a call: the compiled methods' ENTRIES, nil per inapplicable
  ;; one, but for those ROW says are out, then those of its run-time methods, and
  ;; whether one was out. ORDER is the generic's argument precedence order as indexes
  ;; (nil: leftmost first). Over one call, methods of equal keys have the same
  ;; specializers.
  (let ((added nil) (out nil))
    (dolist (element (cdr row))
      (let ((entry
             (%gf-runtime-entry (if (consp element) (car element) element) args
                                order)))
        (if (and entry (consp element))
            (dolist (compiled entries)
              (if (and (eq (car compiled) (car entry))
                       (equal (cdr (cdr compiled)) (cdr (cdr entry))))
                  (progn
                    (setq entries (remove compiled entries :test #'eq))
                    (setq out t))
                  nil))
            nil)
        (if (and entry (or (not (consp element)) (cdr element)))
            (setq added (cons entry added))
            nil)))
    (cons out (append entries (reverse added)))))

(defun %gf-applicable (entries row args order)
  ;; The applicable entries of a call (%dynamic-applicable) under the standard method
  ;; combination, nil where the compiled dispatch answers.
  (let ((found (%gf-entries entries row args order)))
    (or (%dynamic-applicable (cdr found))
        ;; The compiled dispatch would still call what is out.
        (if (car found)
            (progn
              (setq %gf-by-value% (list nil))
              (list
               (list nil
                     (lambda (next &rest call-args)
                       (%gf-no-applicable-method (car row) call-args)))))
            nil))))

(defun %gf-argument-key (argument)
  ;; What the class specializers ask of an argument: the precedence list of a run-time
  ;; class's instance, as it was allocated with it, else the designator of its class.
  (if (%obj-is argument '|%class-%DYNAMIC-OBJECT%|)
      (%obj-ref argument 1)
      (%class-designator argument)))

(defun %gf-forget ()
  ;; After every change of what a dispatch depends on: the run-time methods, the methods a
  ;; program defines while it runs, a class's precedence list.
  (setq %gf-effective-methods% (list nil)))

#+rontolisp-reinitializes-instances
(defmethod reinitialize-instance :after
    ((gf standard-generic-function) &rest initargs)
  ;; A generic made at run time has its argument precedence order from here.
  (%gf-forget))

(defun %gf-remembered (key args rest)
  ;; The function %gf-effective-method answered for a call of the generic KEY whose
  ;; required arguments, those ahead of REST, are like those of ARGS, or the cell for it
  ;; where there is none. Another thread may store beside this one: a cell is lost at
  ;; most.
  (let ((cell (or %gf-effective-methods% (%gf-forget))))
    (loop
      (let ((next (%gf-row key (cdr cell))))
        (if next
            nil
            (progn
              (setq next (list key))
              (setf (cdr cell) (cons next (cdr cell)))))
        (setq cell next))
      (if (eq args rest) (return (or (cdr cell) cell)) nil)
      (setq key (%gf-argument-key (car args)))
      (setq args (cdr args)))))

(defun %gf-effective-method (cell key args entries order)
  ;; The function a call of the generic KEY applies to ARGS, over the compiled methods'
  ;; ENTRIES and the run-time methods, nil where the compiled dispatch answers. CELL is
  ;; what %gf-remembered answered ahead of ENTRIES, nil for a generic whose compiled
  ;; methods ask more of an argument than its %gf-argument-key.
  (let* ((by-value %gf-by-value%)
         (applicable
          (%gf-applicable entries (%gf-runtime-methods key) args order))
         (function (%dynamic-effective-method applicable nil)))
    (if (and cell (eq by-value %gf-by-value%)) (setf (cdr cell) function) nil)
    function))

(defun %gf-combine (name function methods args)
  ;; The operator of a short-form method combination over the METHODS' values:
  ;; FUNCTION takes them all, while and, or and progn (NAME, no FUNCTION) take one
  ;; after the other and answer all the values of the last.
  (cond (function (apply (the rontolisp::%function function)
                         (mapcar (lambda (method)
                                   (apply (the rontolisp::%function method) nil
                                          args)) methods)))
        ((cdr methods)
         (let ((value
                (apply (the rontolisp::%function (car methods)) nil args)))
           (if (if value (eq name 'or) (eq name 'and))
               value
               (%gf-combine name nil (cdr methods) args))))
        (t (apply (the rontolisp::%function (car methods)) nil args))))

(defun %gf-short-form-dispatch
    (entries row args order key name function most-specific-last)
  ;; A call of the generic KEY, whose method combination is the short form NAME: the
  ;; operator over every applicable method NAME qualifies, inside the :around methods.
  (let ((sorted (%dynamic-sorted (cdr (%gf-entries entries row args order))))
        (methods nil))
    (loop while (and sorted (not (eq (car (car sorted)) :around)))
          do
            (let ((entry (car sorted)))
              (if (eq (car entry) name)
                  (setq methods (cons (car (cdr entry)) methods))
                  (error "~S: a method of the ~S method combination has the qualifier ~S or :AROUND, not ~S."
                         key name name (car entry)))
              (setq sorted (cdr sorted))))
    (cond (methods
           ;; Most specific first so far.
           (if most-specific-last (setq methods (reverse methods)) nil)
           (apply (the rontolisp::%function
                       (%dynamic-effective-method sorted
                                                  (lambda (&rest call-args)
                                                    (%gf-combine name function
                                                                 methods
                                                                 call-args))))
                  args))
          (sorted (error "No applicable primary method: ~S" key))
          (t (%gf-no-applicable-method key args)))))

(defun %gf-same-specializers-p (a b)
  (let ((same (= (length a) (length b))))
    (loop while (and same a)
          do (if (eq (car a) (car b)) nil (setq same nil)) (setq a (cdr a))
            (setq b (cdr b)))
    same))

(defun %gf-find-method (methods qualifiers specializers)
  (let ((hit nil))
    (dolist (method methods)
      (if (and (null hit) (equal (slot-value method 'qualifiers) qualifiers)
               (%gf-same-specializers-p (slot-value method 'specializers)
                                        specializers))
          (setq hit method)
          nil))
    hit))

(defun %gf-check-combination (row args order combination)
  ;; What the dispatcher of a generic asks of a call whose COMBINATION
  ;; define-method-combination defined: it was applied where the dispatcher was
  ;; generated, whose answer stands while the ROW has no method for the arguments.
  (dolist (element (cdr row))
    (if (%gf-runtime-entry (if (consp element) (car element) element) args
                           order)
        (error "~S: the method combination ~S, which define-method-combination defined, cannot combine a method added or removed at run time."
               (car row) combination)
        nil)))

(defun %gf-table-set (key elements)
  ;; A new row: a dispatcher may be reading the old one.
  (setq %gf-runtime-method-table%
        (append (if elements (list (cons key elements)) nil)
                (remove (%gf-runtime-methods key) %gf-runtime-method-table%
                        :test #'eq)))
  (%gf-forget))

(defun %gf-row-without (key qualifiers specializers)
  ;; The elements of the row but for what it says of the qualifiers and specializers.
  (remove-if (lambda (element)
               (%gf-find-method
                (list (if (consp element) (car element) element)) qualifiers
                specializers)) (cdr (%gf-runtime-methods key))))

(defun %gf-method-defined (name qualifiers specializers)
  ;; A defmethod ran where a method may have been added or removed at run time: the
  ;; compiled method of its qualifiers and specializers is the generic's again.
  (let* ((key (%gf-key name))
         (gf (%gf-metaobject name))
         (old
          (if gf
              (%gf-find-method (slot-value gf 'methods) qualifiers specializers)
              nil)))
    (if old
        (progn
          (setf (slot-value gf 'methods)
                (remove old (slot-value gf 'methods) :test #'eq))
          (setf (slot-value old 'generic-function) nil))
        nil)
    (%gf-table-set key (%gf-row-without key qualifiers specializers))
    ;; A definition that runs again can have the function it had, and is another
    ;; method.
    (setq %gf-static-method-objects%
          (remove-if (lambda (pair)
                       (and (member
                             (%gf-key (slot-value (cdr pair) '%static-key))
                             (list nil key)
                             :test #'equal)
                            (%gf-find-method (list (cdr pair)) qualifiers
                                             specializers)))
                     %gf-static-method-objects%))))

(defun %gf-static-table (gf generic)
  ;; What only a dispatcher knows of the function GF, whose metaobject GENERIC is, if
  ;; it has one: (name precedence-order method...), nil for no dispatcher and in a
  ;; compiled program that names no operator asking for methods.
  (or (%gf-static-methods
       (if generic
           (or (slot-value generic '%static) (slot-value generic 'name))
           gf))
      ;; The generic's name may now designate its metaobject, which is not
      ;; the dispatcher %static holds.
      (if generic (%gf-static-methods gf) nil)))

(defun %gf-methods (generic static)
  ;; The methods in a generic: those add-method saw, then those only the dispatcher
  ;; knows (STATIC, its %gf-static-table), but for the ones out.
  (let ((methods (cdr (cdr static))) (out nil))
    (if generic
        (let ((key (%gf-key (slot-value generic 'name))))
          (dolist (element (cdr (%gf-runtime-methods key)))
            (if (consp element) (setq out (cons (car element) out)) nil))
          (if static
              nil
              ;; Of the methods the program has no table of, those a defmethod
              ;; answered.
              (dolist (pair %gf-static-method-objects%)
                (if (equal (%gf-key (slot-value (cdr pair) '%static-key)) key)
                    (setq methods (cons (cdr pair) methods))
                    nil))))
        nil)
    (append (if generic (slot-value generic 'methods) nil)
            (remove-if (lambda (method)
                         (or (null method)
                             (%gf-find-method out
                              (slot-value method 'qualifiers)
                              (slot-value method 'specializers)))) methods))))

;; Congruent lambda lists (CLHS 7.6.4). A defmethod's is checked where it is compiled:
;; the check is there for a program that names add-method or ensure-method
;; (GenericFunctions.forms).
#+rontolisp-adds-methods
(defun %gf-section (keyword lambda-list)
  (%gf-required-args (cdr (member keyword lambda-list))))

#+rontolisp-adds-methods
(defun %gf-takes-more-p (lambda-list)
  (if (or (member '&rest lambda-list) (member '&key lambda-list)) t nil))

#+rontolisp-adds-methods
(defun %gf-keyword-names (lambda-list)
  (mapcar (lambda (parameter)
            (let ((name (if (consp parameter) (car parameter) parameter)))
              (symbol-name (if (consp name) (car name) name))))
          (%gf-section '&key lambda-list)))

#+rontolisp-adds-methods
(defun %gf-takes-keywords-p (lambda-list names)
  ;; By name, by &allow-other-keys, or by &rest and no &key.
  (or (not (member '&key lambda-list)) (member '&allow-other-keys lambda-list)
      (let ((own (%gf-keyword-names lambda-list)))
        (null
         (remove-if (lambda (name) (member name own :test #'equal)) names)))))

#+rontolisp-adds-methods
(defun %gf-check-congruent (gf method methods declared)
  ;; The lambda list is the last defgeneric's (DECLARED is the generic's row of
  ;; %gf-declarations%), else the metaobject's. A generic nobody gave one has that of
  ;; its methods, whose keywords are not its own.
  (let* ((given
          (or (%gf-static-lambda-list (%gf-key (slot-value gf 'name)))
              (car (cdr (cdr (cdr declared)))) (slot-value gf 'lambda-list)))
         (generic
          (or given (if methods (slot-value (car methods) 'lambda-list) nil)))
         (own (slot-value method 'lambda-list)))
    (if (or (null generic) (null own)
            (and (= (length (%gf-required-args own))
                    (length (%gf-required-args generic)))
                 (= (length (%gf-section '&optional own))
                    (length (%gf-section '&optional generic)))
                 (eq (%gf-takes-more-p own) (%gf-takes-more-p generic))
                 (%gf-takes-keywords-p own (%gf-keyword-names given))))
        nil
        (%program-error
         (format nil
                 "~S cannot be added to ~S: the lambda list ~S is not congruent with ~S."
                 method gf own generic)))))

(defgeneric add-method (generic-function method))

(defmethod add-method ((gf standard-generic-function) (method standard-method))
  ;; AMOP: a method with the same qualifiers and specializers is removed first. The
  ;; method joins the generic's row, unless a defmethod has just defined it
  ;; (%gf-static-method-added): the compiled dispatcher has that one, whatever the row
  ;; said of the one before it.
  (let* ((key (%gf-key (slot-value gf 'name)))
         (static (%gf-static-table gf gf))
         (methods (%gf-methods gf static))
         (qualifiers (slot-value method 'qualifiers))
         (specializers (slot-value method 'specializers))
         (old (%gf-find-method methods qualifiers specializers))
         (owner (closer-mop:method-generic-function method))
         (declared (assoc key %gf-declarations% :test #'equal)))
    (cond ((eq old method) gf)
          ((and owner (not (eq owner gf))
                (member method
                        (%gf-methods owner (%gf-static-table owner owner))
                        :test #'eq))
           (error "~S is a method of ~S: it cannot be added to ~S." method owner
                  gf))
          (t
           #+rontolisp-adds-methods
           (%gf-check-congruent gf method methods declared)
           (if (and old declared
                    (equal (%gf-key (slot-value method '%static-key)) key))
               ;; What was OLD in the dispatcher is METHOD now.
               (setf (slot-value old '%static-key) nil)
               nil)
           (if old (remove-method gf old) nil)
           (setf (slot-value method 'generic-function) gf)
           (setf (slot-value gf 'methods)
                 (cons method (slot-value gf 'methods)))
           (cond ((and declared
                       (equal (%gf-key (slot-value method '%static-key)) key))
                  (%gf-table-set key
                                 (%gf-row-without key qualifiers specializers)))
                 ((or static declared (null (slot-value gf '%static)))
                  (setf (slot-value method '%static-key) nil)
                  (%gf-table-set key
                   (append (cdr (%gf-runtime-methods key)) (list method))))
                 (t
                  ;; The program has no table of the compiled methods: there may be
                  ;; one of these qualifiers and specializers.
                  (setf (slot-value method '%static-key) nil)
                  (%gf-table-set key
                                 (append
                                  (%gf-row-without key qualifiers specializers)
                                  (list (cons method t))))))
           gf))))

(defgeneric remove-method (generic-function method))

(defmethod remove-method
    ((gf standard-generic-function) (method standard-method))
  ;; CLHS: no effect unless the method is the generic's. One a defmethod defined stays
  ;; in the compiled dispatcher, and the row says it is out; from then on it is like
  ;; one made at run time.
  (if (member method (%gf-methods gf (%gf-static-table gf gf)) :test #'eq)
      (let* ((key (%gf-key (slot-value gf 'name)))
             (row (cdr (%gf-runtime-methods key))))
        (setf (slot-value gf 'methods)
              (remove method (slot-value gf 'methods) :test #'eq))
        (%gf-table-set key
                       (if (member method row :test #'eq)
                           (remove method row :test #'eq)
                           (append (remove-if (lambda (element)
                                                (and (consp element)
                                                     (eq (car element) method)))
                                              row) (list (list method)))))
        (setf (slot-value method '%static-key) nil)
        (setf (slot-value method 'generic-function) nil))
      nil)
  gf)

(defun %gf-specializer-designator (specializer)
  ;; find-method's specializer designators: a class, a class name, (eql object).
  (cond ((symbolp specializer) (find-class specializer))
        ((consp specializer)
         (closer-mop:intern-eql-specializer (car (cdr specializer))))
        (t specializer)))

(defun %gf-designated (gf)
  ;; A generic's compiled function stands for its metaobject, nil while it has none:
  ;; then no method was added to it at run time.
  (if (%obj-p gf)
      gf
      (let ((hit nil))
        (dolist (pair %gf-metaobjects%)
          (if (and (null hit) (eq (slot-value (cdr pair) '%static) gf))
              (setq hit (cdr pair))
              nil))
        hit)))

(defun %gf-of-function (gf method)
  ;; %gf-designated, the metaobject made where nothing asked for it yet: the table of
  ;; the compiled methods or a METHOD of the generic has its name, and a program
  ;; without that table the names of the generics it takes the function of.
  (or (%gf-designated gf)
      (let ((name
             (or (car (%gf-static-table gf nil))
                 (slot-value method '%static-key))))
        (dolist (candidate (%gf-generic-names))
          (let ((key (%gf-key candidate)))
            (if (and (fboundp key) (eq (fdefinition key) gf))
                (setq name candidate)
                nil)))
        (if name
            (let ((generic (%gf-ensure name)))
              (if (eq (slot-value generic '%static) gf) generic nil))
            nil))))

(defmethod add-method ((gf function) (method standard-method))
  (let ((generic (%gf-of-function gf method)))
    (if generic
        (add-method generic method)
        (error "~S is no generic function add-method knows: ensure-generic-function answers one."
               gf)))
  gf)

(defmethod remove-method ((gf function) (method standard-method))
  (let ((generic (%gf-of-function gf method)))
    (if generic (remove-method generic method) nil))
  gf)

(defun find-method (gf qualifiers specializers &optional (errorp t))
  (let* ((generic (%gf-designated gf))
         (methods (%gf-methods generic (%gf-static-table gf generic)))
         (specializers (mapcar #'%gf-specializer-designator specializers))
         (method (%gf-find-method methods qualifiers specializers)))
    (cond (method method)
          ;; CLHS: one specializer per required argument, whatever errorp says.
          ((and methods
                (/= (length specializers)
                    (length (slot-value (car methods) 'specializers))))
           (error "The generic function ~S does not take ~D required arguments, the number of specializers ~S."
                  gf (length specializers) specializers))
          (errorp
           (error
            "There is no method on ~S with qualifiers ~S and specializers ~S."
            gf qualifiers specializers))
          (t nil))))

(defgeneric compute-applicable-methods (generic-function arguments))

(defmethod compute-applicable-methods (gf arguments)
  ;; Most specific first; between equals the newest first, as a generic's metaobject
  ;; lists its methods. The metaobject has what add-method saw, %gf-static-table
  ;; what only a dispatcher knows (LispMacroExpander.staticMethodsForm). No
  ;; dispatcher calls this: a method on it changes what a caller of it sees.
  (let* ((generic (%gf-designated gf))
         (static (%gf-static-table gf generic))
         (order
          (if (car (cdr static))
              (car (cdr static))
              (if generic (%gf-precedence-indexes generic) nil)))
         (sorted
          (%dynamic-sorted
           (mapcar (lambda (method)
                     (let ((entry (%gf-runtime-entry method arguments order)))
                       ;; The method is for its qualifier, which orders nothing here.
                       (if entry (cons method (cdr entry)) nil)))
                   (%gf-methods generic static)))))
    (reverse (mapcar #'car sorted))))

(defun closer-mop:ensure-method (gf lambda-expression &key method-class
                                    (qualifiers nil)
                                    (lambda-list nil lambda-list-p)
                                    (specializers nil specializers-p))
  ;; closer-mop: a method made from a lambda expression and added to the
  ;; generic function.
  (let* ((lambda-list
          (if lambda-list-p lambda-list (car (cdr lambda-expression))))
         (specializers
          (if specializers-p
              specializers
              (mapcar (lambda (parameter) (find-class t))
                      (%gf-required-args lambda-list))))
         (method
          (make-instance (%gf-class-designator
                          (if method-class
                              method-class
                              (slot-value gf 'method-class)))
                         :qualifiers qualifiers
                         :lambda-list lambda-list
                         :specializers specializers
                         :function (%gf-method-function lambda-expression))))
    (add-method gf method)
    method))

(defun %gf-static-metaobject
    (class name qualifiers specializers function lambda-list)
  (let ((method
         (make-instance class
                        :qualifiers qualifiers
                        :specializers specializers
                        :lambda-list lambda-list
                        :function (%gf-static-method-function function))))
    (setf (slot-value method '%static-key) name)
    method))

(defun %gf-static-method-added
    (name qualifiers specializers function lambda-list)
  ;; A defmethod defined this method on a generic whose defgeneric named a
  ;; generic-function class: its metaobject reaches add-method.
  (let* ((gf (%gf-ensure name))
         (method
          (%gf-static-metaobject
           (%gf-class-designator (slot-value gf 'method-class)) name qualifiers
           specializers function lambda-list)))
    (add-method gf method)
    method))

(defun %gf-static-method (name qualifiers specializers function lambda-list)
  ;; A method of a generic naming no metaobject class has its metaobject only when
  ;; asked for, one per method; a redefined method has a new function, so a new one.
  (let ((hit (assoc function %gf-static-method-objects% :test #'eq)))
    (if hit
        (cdr hit)
        (let ((method
               (%gf-static-metaobject (find-class 'standard-method) name
                                      qualifiers specializers function
                                      lambda-list)))
          (setq %gf-static-method-objects%
                (cons (cons function method) %gf-static-method-objects%))
          method))))

(defmethod print-object ((gf standard-generic-function) stream)
  (print-unreadable-object (gf stream :type t :identity t)
    (prin1 (slot-value gf 'name) stream)))

(defmethod print-object ((method standard-method) stream)
  (print-unreadable-object (method stream :type t :identity t)
    (prin1 (slot-value method 'qualifiers) stream)))
