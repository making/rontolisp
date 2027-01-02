;; What a compiled eval answers for a built-in macro: the table the compile-time
;; expander has no run-time half of (.kb/eval-runtime.md). EvalMacroRows splices the
;; part of it a program's forms can reach and generates the dispatch.
;;
;; A defun named %eval-row-NAME expands the form (NAME . args) into forms _eval knows,
;; and one named %eval-place-NAME expands an assignment of the place (NAME . args). _eval
;; evaluates what they answer in the environment the form stood in, so an expansion
;; reaches its own temporaries as lexical variables and the program's forms as
;; closures. The temporaries are fixed names: an inner expansion's binding shadows an
;; outer one only inside the inner form, and no form of the program names them.
;;
;; A quoted symbol naming a row brings that row along. The data of a definition named
;; %eval-soft-* does not: it names a row only when the form it is looking at spells what
;; that row serves, which the program's forms have then spelled too. That is what keeps
;; a dolist with no return out of the wasm EH mode a block's catch needs.

(defvar %eval-specials% nil)

;; ---- helpers ----

;; Whether a list among FORMS, at any depth, is headed by one of NAMES: what EvalReferences
;; counts as spelling an operator, so a row this answers for is there.
(defun %eval-call-in (forms names)
  (and (consp forms)
       (or (%eval-call-p (car forms) names) (%eval-call-in (cdr forms) names))))

(defun %eval-call-p (form names)
  (and (consp form)
       (or (and (member (car form) names) t) (%eval-call-in form names))))

;; FORM inside the block a do, a dolist or a local function establishes, when BODY
;; can leave it.
(defun %eval-soft-block (name form body)
  (if (%eval-call-in body '(return return-from)) (list 'block name form) form))

;; The forms of an iteration's body, a tagbody when a go can reach its tags.
(defun %eval-soft-body (body)
  (if (%eval-call-in body '(go)) (list (cons 'tagbody body)) body))

;; (name init) of a binding, every shape a lambda-less binding list allows.
(defun %eval-binding (binding)
  (if (consp binding)
      (list (car binding) (if (consp (cdr binding)) (cadr binding) nil))
      (list binding nil)))

;; The assignments of a do's step forms: in parallel, or in order for do*.
(defun %eval-do-steps (vars sequential)
  (let ((stepped (remove-if-not (lambda (v) (and (consp v) (cddr v))) vars)))
    (cond ((null stepped) nil)
          ((or sequential (null (cdr stepped)))
           (mapcar (lambda (v) (list 'setq (car v) (caddr v))) stepped))
          (t (list
              (list 'let
                    (list
                     (list '%eval-steps
                      (cons 'list (mapcar (lambda (v) (caddr v)) stepped))))
                    (cons 'setq
                          (%eval-nth-assignments
                           (mapcar (lambda (v) (car v)) stepped) 0))))))))

;; (a (nth 0 %eval-steps) b (nth 1 %eval-steps) ...) of the setq above.
(defun %eval-nth-assignments (names k)
  (if names
      (cons (car names)
            (cons (list 'nth k '%eval-steps)
                  (%eval-nth-assignments (cdr names) (+ k 1))))
      nil))

(defun %eval-iteration (args let-operator sequential)
  (let ((vars (car args)) (end (cadr args)) (body (cddr args)))
    (%eval-soft-block nil
                      `(,let-operator ,(mapcar #'%eval-binding vars)
                        (while (not ,(car end))
                          ,@(%eval-soft-body body)
                          ,@(%eval-do-steps vars sequential)) ,@(cdr end))
                      body)))

;; A place's argument forms evaluated once, into one list a place reads back with nth:
;; a list of the (nth k %eval-place) forms standing for each argument. The plist of a
;; getf is a place itself, so its own arguments stand there.
(defun %eval-once-place (place k)
  (cond ((not (consp place)) place)
        ((eq (car place) 'getf)
         (list* (car place) (%eval-once-place (cadr place) k)
                (%eval-once-arguments (cddr place)
                 (+ k (length (%eval-arguments-of (cadr place)))))))
        (t (cons (car place) (%eval-once-arguments (cdr place) k)))))

(defun %eval-once-arguments (forms k)
  (if forms
      (cons (list 'nth k '%eval-place)
            (%eval-once-arguments (cdr forms) (+ k 1)))
      nil))

(defun %eval-arguments-of (place)
  (cond ((not (consp place)) nil)
        ((eq (car place) 'getf)
         (append (%eval-arguments-of (cadr place)) (cddr place)))
        (t (cdr place))))

;; What stands in for those two where a form stores in a byte of a place, which is one of
;; the arguments of the ldb, or in an (apply #'aref ...), whose function names the place
;; (EvalMacroRows.NESTED_STAND_INS).
(defun %eval-nested-once-place (place k)
  (cond ((not (consp place)) place)
        ((eq (car place) 'getf)
         (list* (car place) (%eval-once-place (cadr place) k)
                (%eval-once-arguments (cddr place)
                 (+ k (length (%eval-arguments-of (cadr place)))))))
        ((member (car place) '(ldb mask-field))
         (list (car place) (list 'nth k '%eval-place)
               (%eval-once-place (caddr place) (+ k 1))))
        ((eq (car place) 'apply)
         (list* 'apply (cadr place) (%eval-once-arguments (cddr place) k)))
        (t (cons (car place) (%eval-once-arguments (cdr place) k)))))

(defun %eval-nested-arguments-of (place)
  (cond ((not (consp place)) nil)
        ((eq (car place) 'getf)
         (append (%eval-arguments-of (cadr place)) (cddr place)))
        ((member (car place) '(ldb mask-field))
         (cons (cadr place) (%eval-arguments-of (caddr place))))
        ((eq (car place) 'apply) (cddr place))
        (t (cdr place))))

;; The arguments of FORM, whose operator takes MIN to MAX of them, any number past MIN
;; where MAX is nil: a program-error for another count (MacroCallShapes).
(defun %eval-counted (form min max)
  (let ((got (length (cdr form))))
    (cond ((< got min)
           (%eval-miscounted form (if (eql min max) "" "at least ") min got))
          ((and max (> got max))
           (%eval-miscounted form (if (eql min max) "" "at most ") max got))
          (t (cdr form)))))

(defun %eval-miscounted (form bound limit got)
  (%program-error
   (format nil "~A expects ~A~A argument~A, got ~A" (symbol-name (car form))
           bound limit (if (eql limit 1) "" "s") got)))

;; The same of an operator taking them in pairs.
(defun %eval-paired (form)
  (let ((got (length (cdr form))))
    (if (oddp got)
        (%program-error
         (format nil "~A expects an even number of arguments, got ~A"
                 (symbol-name (car form)) got))
        (cdr form))))

;; The arguments of FORM, where they FIT: what the predicate over the pieces of its
;; operator (MacroCallShapes.Pieces) answered.
(defun %eval-shaped (form fit) (if fit (cdr form) (%eval-misshapen (car form))))

(defun %eval-misshapen (op)
  (%program-error
   (format nil "~A: malformed binding or clause" (symbol-name op))))

;; The atom that ends LIST.
(defun %eval-tail (list) (if (consp list) (%eval-tail (cdr list)) list))

;; A clause, a binding with a value or a definition is a list, and no dotted one.
(defun %eval-clause-p (piece) (and (consp piece) (not (%eval-tail piece))))

(defun %eval-definition-p (piece)
  (and (%eval-clause-p piece) (consp (cdr piece))))

;; A definition whose name is a symbol.
(defun %eval-naming-p (piece)
  (and (%eval-definition-p piece) (%eval-symbol-p (car piece))))

;; A call of this is an eighth of the test inline.
(defun %eval-symbol-p (form) (symbolp form))

(defun %eval-spec-p (args)
  (and (%eval-clause-p (car args)) (%eval-variable-name-p (car args))))

(defun %eval-iteration-p (args)
  (and (%eval-definition-p (car args)) (%eval-variable-name-p (car args))))

(defun %eval-input-string-p (args)
  (and (%eval-iteration-p args)
       (%eval-options-p (car args) '(:index :start :end))))

(defun %eval-output-string-p (args)
  (and (%eval-spec-p args) (%eval-options-p (car args) '(:element-type))))

(defun %eval-printed-object-p (args)
  (and (%eval-definition-p (car args))
       (%eval-options-p (car args) '(:type :identity))))

;; Whether what follows two elements of SPEC is pairs of one of KEYS and a form.
(defun %eval-options-p (spec keys)
  (let ((options (cddr spec)))
    (or (null options)
        (and (%eval-definition-p options) (find (car options) keys)
             (%eval-options-p options keys)))))

(defun %eval-situations-p (args) (not (%eval-tail (car args))))

(defun %eval-variables-p (args)
  (%eval-every-piece-p #'%eval-variable-p (car args)))

(defun %eval-bindings-p (args)
  (%eval-every-piece-p (lambda (piece)
                         (%eval-variable-p
                          (if (%eval-clause-p piece) (car piece) piece)))
                       (car args)))

(defun %eval-stepped-bindings-p (args)
  (and (not (%eval-tail (cadr args))) (%eval-bindings-p args)))

(defun %eval-definitions-p (args)
  (%eval-every-piece-p #'%eval-definition-p (car args)))

(defun %eval-expansions-p (args)
  (%eval-every-piece-p #'%eval-expansion-p (car args)))

;; A definition with nothing behind what its name names.
(defun %eval-expansion-p (piece)
  (and (%eval-definition-p piece) (not (%eval-definition-p (cdr piece)))))

(defun %eval-slots-p (args) (%eval-entries-p #'%eval-slot-p args))

(defun %eval-accessors-p (args) (%eval-entries-p #'%eval-accessor-p args))

;; The entries of a with-slots or a with-accessors, whose variables are judged behind them.
(defun %eval-entries-p (test args)
  (%eval-whole-p (car args))
  (%eval-every-piece-p test (car args))
  (%eval-bindings-p args))

(defun %eval-slot-p (entry)
  (or (%eval-symbol-p entry)
      (and (%eval-accessor-p entry)
           (or (%eval-every-piece-p #'%eval-symbol-p entry)
               (%eval-ill-formed "slot entry" entry)))))

(defun %eval-accessor-p (entry)
  (or (%eval-expansion-p entry) (%eval-ill-formed "slot entry" entry)))

;; T for a list, the type-error of what ends any other.
(defun %eval-whole-p (list) (null (car (%eval-tail list))))

(defun %eval-corrected-places-p (args) (%eval-whole-p (cadr args)))

(defun %eval-control-p (args)
  (if (stringp (car args)) t (%operand-type-error (car args) nil 'string)))

(defun %eval-namings-p (args) (%eval-every-piece-p #'%eval-naming-p (car args)))

(defun %eval-named-spec-p (args) (%eval-naming-p (car args)))

;; The lambda lists are those of lambda expressions, which _eval judges.
(defun %eval-functions-p (args)
  (%eval-every-piece-p (lambda (piece)
                         (and (%eval-definition-p piece)
                          (%eval-symbol-p (%eval-function-name (car piece)))))
                       (car args)))

(defun %eval-macros-p (args) (%eval-lambda-namings-p (car args) t))

(defun %eval-keyed-clauses-p (args)
  (%eval-every-piece-p #'%eval-clause-p (cdr args)))

(defun %eval-handlers-p (args)
  (%eval-every-piece-p #'%eval-handler-p (cdr args)))

;; A handler takes the condition alone.
(defun %eval-handler-p (clause)
  (and (%eval-definition-p clause)
       (if (%eval-definition-p (cadr clause)) (%eval-no-error-p clause) t)))

(defun %eval-restarts-p (args) (%eval-lambda-namings-p (cdr args) nil))

(defun %eval-lambda-namings-p (pieces macro)
  (%eval-every-piece-p (lambda (piece)
                         (and (%eval-naming-p piece)
                              (%eval-lambda-list (cadr piece) macro))) pieces))

(defun %eval-name-p (args) (%eval-symbol-p (car args)))

(defun %eval-variable-name-p (args) (%eval-variable-p (car args)))

(defun %eval-defined-variable-p (args)
  (if (%eval-variable-p (car args)) t (%eval-misnamed (car args))))

(defun %eval-defined-symbol-p (args)
  (if (%eval-definable-p (car args)) t (%eval-misnamed (car args))))

;; A symbol, but for the constants nil and t.
(defun %eval-definable-p (form)
  (and (not (eq form t)) form (%eval-symbol-p form)))

(defun %eval-defined-macro-p (args)
  (and (%eval-defined-symbol-p args) (%eval-lambda-list (cadr args) t)))

(defun %eval-defined-compiler-macro-p (args)
  (%eval-defined-macro-p (cons (%eval-function-name (car args)) (cdr args))))

(defun %eval-defined-store-p (args)
  (%eval-defined-symbol-p args)
  (let ((update (cadr args)) (stores (cddr args)))
    (cond ((and update (%eval-symbol-p update)) t)
          ((and stores (listp (car stores)) (listp update))
           (%eval-lambda-list update t)
           (%eval-lambda-list (car stores) nil))
          (t (%eval-ill-formed "defsetf" args)))))

(defun %eval-pattern-p (args) (%eval-lambda-list (car args) t))

;; The symbol of a (setf SYMBOL), any other name itself.
(defun %eval-function-name (name)
  (if (and (consp name) (eq (car name) 'setf))
      (let ((place (cdr name)))
        (if (and (consp place) (null (cdr place)) (%eval-symbol-p (car place)))
            (car place)
            name))
      name))

;; The name of a global definition is a simple-error's.
(defun %eval-misnamed (name) (%eval-ill-formed "name" name))

(defun %eval-ill-formed (kind piece) (error "Malformed ~A: ~S" kind piece))

;; The symbol _eval binds a defun of NAME to.
(defun %eval-defined-name (name)
  (let ((symbol (%eval-function-name name)))
    (cond ((not (%eval-definable-p symbol)) (%eval-misnamed name))
          ((consp name) (%setf-function-symbol symbol))
          (t name))))

;; What _eval's lambda closes over, where DEFINITION starts with a lambda list.
(defun %eval-judged-lambda (definition)
  (%eval-lambda-list (car definition) nil)
  definition)

;; Whether LIST is a lambda list, a macro's where MACRO: a program-error for no.
(defun %eval-lambda-list (list macro)
  (if (and (listp list) (%eval-lambda-list-p list macro nil))
      t
      (%program-error (format nil "Malformed lambda list: ~S" list))))

;; Variables, with lists among them past a keyword whose parameters can have a DEFAULT. A
;; macro's holds lambda lists for parameters too, and can end in a variable.
(defun %eval-lambda-list-p (list macro default)
  (if (consp list)
      (let ((parameter (car list)))
        (if (or (%eval-variable-p parameter) (and default (consp parameter))
                (and macro (listp parameter)
                     (%eval-lambda-list-p parameter t nil)))
            (%eval-lambda-list-p (cdr list) macro
                                 (or default (eq parameter '&optional)
                                     (eq parameter '&key) (eq parameter '&aux)))
            nil))
      (or (null list) (and macro (%eval-variable-p list)))))

(defun %eval-assignments-p (args) (%eval-every-other-p #'%eval-variable-p args))

;; The pairs of a setq or a setf, which _eval judges before it stores one.
(defun %eval-pairs-p (form)
  (%eval-every-other-p
   (if (eq (car form) 'setq) #'%eval-variable-p #'%eval-storable-p)
   (%eval-paired form)))

(defun %eval-every-other-p (test args)
  (if (consp args)
      (if (funcall test (car args)) (%eval-every-other-p test (cddr args)) nil)
      t))

(defun %eval-first-place-p (args) (%eval-storable-p (car args)))

(defun %eval-second-place-p (args) (%eval-storable-p (cadr args)))

(defun %eval-places-p (args)
  (or (null args)
      (and (%eval-storable-p (car args)) (%eval-places-p (cdr args)))))

(defun %eval-shifted-places-p (args) (%eval-places-p (butlast args)))

;; The report of a place that is none is not the one of a binding.
(defun %eval-storable-p (form)
  (or (%eval-variable-p (if (consp form) (car form) form))
      (%eval-malformed nil)))

(defun %eval-every-piece-p (test pieces)
  (if (consp pieces)
      (if (funcall test (car pieces))
          (%eval-every-piece-p test (cdr pieces))
          nil)
      (null pieces)))

(defun %eval-variable-p (form)
  (and (not (keywordp form)) (%eval-definable-p form)))

;; What _eval answers for a form its own arms do not take the count or the shape of, and
;; _store for a place that is none. A literal %program-error is a compile-time warning, so
;; the report is a variable.
(defun %eval-malformed (form)
  (let ((op (if (consp form) (car form) nil))
        (report "setf expects a symbol or accessor form as place"))
    (cond ((or (null op) (not (%eval-symbol-p op))) (%program-error report))
          ((eq op 'function) (%eval-counted form 1 1))
          (t (%eval-counted form (if (member op '(if defun)) 2 1) nil)))
    (%eval-misshapen op)))

;; What _eval answers for a dotted FORM no macro takes (EvalMacroRows.dotted).
(defun %eval-improper (form)
  (error 'type-error
         :datum (%eval-tail form)
         :expected-type 'list
         :format-control (%text-control
                          (format nil "Improper list in call position: ~S"
                                  form))))

;; The arguments of FORM, a call of a macro of the program that takes the tail of a dotted
;; one past AHEAD of them, or no tail where that is nil.
(defun %eval-spread (form ahead)
  (if (and (%eval-tail form)
           (not (and ahead (%eval-reaches-p (cdr form) ahead))))
      (%program-error (format nil "Improper list in call position: ~S" form))
      (cdr form)))

(defun %eval-reaches-p (args k)
  (or (eql k 0) (and (consp args) (%eval-reaches-p (cdr args) (- k 1)))))

;; (let ((%eval-place (list args...))) FORM) over PLACES read back through %eval-once-place,
;; FORM built by BUILD from those places.
(defun %eval-with-places (places build)
  (let ((arguments nil) (rewritten nil) (k 0))
    (dolist (place places)
      (setq rewritten (cons (%eval-once-place place k) rewritten))
      (let ((own (%eval-arguments-of place)))
        (setq arguments (append arguments own))
        (setq k (+ k (length own)))))
    (let ((form (funcall build (reverse rewritten))))
      (if arguments
          (list 'let (list (list '%eval-place (cons 'list arguments))) form)
          form))))

;; ONE place BUILD reads and stores in: ACCESS is the form reading it and STORING a
;; function (VALUE-FORM) answering the form that stores VALUE-FORM in it, evaluated once.
;; What stands in for it where a setf expander can define the place is
;; %eval-written-update-place. (A parameter named read brings the reader.)
(defun %eval-update-place (place build env)
  (%eval-with-places (list place)
                     (lambda (places)
                       (funcall build (car places)
                        (lambda (value) `(setf ,(car places) ,value))))))

;; The same over PLACES, each read once, in order: READS is the list of the read forms and
;; STORING a function (K VALUE-FORM) answering the form storing VALUE-FORM in the KTH place.
;; Build's form stands after every place's argument forms were evaluated.
(defun %eval-update-places (places build env)
  (%eval-with-places places
                     (lambda (places)
                       (funcall build places
                        (lambda (k value) `(setf ,(nth k places) ,value))))))

;; What the PAIRS of a setf run as where evaluating a value ahead of the arguments of its
;; place can show (CLHS 5.1.1.1 has the arguments first): the arguments bound around each.
;; Nil where it cannot (EvalMacroRows.storesOutOfOrder).
(defun %eval-ordered-pairs (pairs)
  (if (%eval-reordered-p pairs) (cons 'progn (%eval-ordered-stores pairs)) nil))

;; A symbol macro's expansion, the place _eval and _store assign: a lexical binding's
;; marker first, else the global table where no lexical binding of the name stands.
(defun %eval-symbol-macro-place (place env)
  (if (%eval-symbol-p place)
      (let ((binding (assoc place env)))
        (if binding
            (let ((value (cdr binding)))
              (if (and (consp value) (eq (car value) '%eval-symbol-macro))
                  (%eval-symbol-macro-place (cdr value) env)
                  place))
            (let ((entry (assoc place %eval-symbol-macros%)))
              (if entry (%eval-symbol-macro-place (cdr entry) env) place))))
      place))

;; The PAIRS of a setf or setq over the places their symbol macros expand to.
(defun %eval-symbol-macro-pairs (pairs env)
  (if pairs
      (cons (%eval-symbol-macro-place (car pairs) env)
            (cons (cadr pairs) (%eval-symbol-macro-pairs (cddr pairs) env)))
      nil))

(defun %eval-ordered-pairs-env (pairs env)
  (%eval-ordered-pairs (%eval-symbol-macro-pairs pairs env)))

(defun %eval-reordered-p (pairs)
  (cond ((null pairs) nil)
        ((%eval-order-shows-p (%eval-arguments-of (car pairs)) (cadr pairs)) t)
        (t (%eval-reordered-p (cddr pairs)))))

;; One of the two runs code, and the other runs some or reads a variable.
(defun %eval-order-shows-p (arguments value)
  (and arguments
       (or (if (%eval-runs-p value)
               (or (%eval-runs-p (car arguments))
                   (%eval-variable-p (car arguments)))
               (and (%eval-variable-p value) (%eval-runs-p (car arguments))))
           (%eval-order-shows-p (cdr arguments) value))))

;; An argument read back through %eval-once-place has run.
(defun %eval-runs-p (form)
  (and (consp form) (not (member (car form) '(quote function)))
       (not (and (eq (car form) 'nth) (eq (caddr form) '%eval-place)))))

(defun %eval-ordered-stores (pairs)
  (if pairs
      (let ((value (cadr pairs)))
        (cons (%eval-with-places (list (car pairs))
               (lambda (places) (list 'setf (car places) value)))
              (%eval-ordered-stores (cddr pairs))))
      nil))

(defun %eval-step-place (args operator env)
  (%eval-update-place (car args)
                      (lambda (access storing)
                        `(let ((%eval-item ,(if (cdr args) (cadr args) 1)))
                           ,(funcall storing `(,operator ,access %eval-item))))
                      env))

;; ---- binding and sequencing ----

(defun %eval-row-let* (args env)
  (let ((bindings (car args)))
    (if (and bindings (cdr bindings))
        `(let (,(car bindings)) (let* ,(cdr bindings) ,@(cdr args)))
        (cons 'let args))))

(defun %eval-row-prog1 (args env)
  `(let ((%eval-first ,(car args)))
     ,@(cdr args)
     %eval-first))

(defun %eval-row-prog2 (args env)
  `(progn
     ,(car args)
     (prog1 ,@(cdr args))))

;; _eval's lambda has no lambda-list keywords: the function a formatter makes is built by a
;; compiled helper.
(defun %eval-row-formatter (args env) `(%eval-formatter ,(car args)))

(defun %eval-formatter (control)
  (lambda (stream &rest arguments) (%fmt-apply stream control arguments)))

(defun %eval-row-the (args env) (cadr args))

(defun %eval-row-locally (args env) (cons 'progn args))

(defun %eval-row-declare (args env) nil)

(defun %eval-row-load-time-value (args env)
  `(let ((%eval-first ,(car args))) %eval-first))

(defun %eval-row-with-compilation-unit (args env) (cons 'progn (cdr args)))

(defun %eval-row-eval-when (args env)
  (if (%eval-execute-situation-p (car args)) (cons 'progn (cdr args)) nil))

;; The name, not the symbol, of the old situation: a quoted eval would read as a use of
;; eval to everything that asks whether a program runs forms.
(defun %eval-execute-situation-p (situations)
  (and situations
       (or (eq (car situations) :execute)
           (string= (symbol-name (car situations)) "EVAL")
           (%eval-execute-situation-p (cdr situations)))))

(defun %eval-row-progv (args env)
  `(%eval-progv ,(car args) ,(cadr args) (lambda () ,@(cddr args))))

(defun %eval-progv (names vals thunk) (progv names vals (funcall thunk)))

;; ---- iteration ----

(defun %eval-row-do (args env) (%eval-iteration args 'let nil))

(defun %eval-row-do* (args env) (%eval-iteration args 'let* t))

(defun %eval-row-dolist (args env)
  (let ((var (car (car args))) (body (cdr args)))
    (%eval-soft-block nil
                      `(let ((%eval-cursor ,(cadr (car args))))
                         (while (consp %eval-cursor)
                           (let ((,var (car %eval-cursor)))
                             ,@(%eval-soft-body body))
                           (setq %eval-cursor (cdr %eval-cursor)))
                         (let ((,var nil)) ,(caddr (car args)))) body)))

(defun %eval-row-dotimes (args env)
  (let ((var (car (car args))) (body (cdr args)))
    (%eval-soft-block nil
                      `(let ((,var 0) (%eval-limit ,(cadr (car args))))
                         (while (< ,var %eval-limit)
                           ,@(%eval-soft-body body)
                           (setq ,var (+ ,var 1)))
                         ,(caddr (car args))) body)))

(defun %eval-row-loop (args env)
  (if (%eval-simple-loop-p args)
      `(block nil (while t ,@args))
      (%eval-loop-expansion args)))

(defun %eval-simple-loop-p (forms)
  (or (null forms) (and (consp (car forms)) (%eval-simple-loop-p (cdr forms)))))

;; ---- loop's keyword clauses ----

;; LispMacroExpander.LoopExpander over the forms _eval runs, keeping its ordering
;; (.kb/loop-iteration-heads.md): one while, its test ANDing each clause's head in source
;; order. A state is an alist of what the clauses contribute. The hidden variables of one
;; loop are places of the one list it binds, (nth k %eval-loop): a nested loop's list
;; shadows it only inside that loop's form, and no name is made per clause.

(defun %eval-loop-get (state key) (cdr (assoc key state)))

(defun %eval-loop-put (state key value)
  (rplacd (assoc key state) value)
  value)

(defun %eval-loop-add (state key form)
  (%eval-loop-put state key (append (%eval-loop-get state key) (list form))))

(defun %eval-loop-add-all (state key forms)
  (%eval-loop-put state key (append (%eval-loop-get state key) forms)))

(defun %eval-loop-state (tokens)
  (list (cons :tokens tokens) (cons :count 0) (cons :bindings nil)
        (cons :initially nil) (cons :body nil) (cons :steps nil)
        (cons :heads nil) (cons :finally nil) (cons :first nil)
        (cons :named nil) (cons :driver-ends nil) (cons :group-drivers nil)
        (cons :equals-groups nil) (cons :accumulator nil)
        (cons :accumulator-init nil) (cons :accumulator-reverse nil)
        (cons :termination nil) (cons :into nil) (cons :its nil)
        (cons :vars nil) (cons :forward (%eval-loop-list-forward-p tokens))
        (cons :finish nil)))

;; A loop that builds or writes a dotted list -- an improper cons literal anywhere,
;; or an append/nconc value built by cons/list* -- grows every implicit list
;; accumulator in order through nconc, as SBCL does, so a dotted value's tail
;; survives; any other keeps the reverse accumulator.
(defun %eval-loop-list-forward-p (tokens)
  (and tokens
       (or (%eval-loop-dotted-literal-p (car tokens))
           (and (%eval-loop-word-in (%eval-loop-keyword (car tokens))
                                    '("APPEND" "APPENDING" "NCONC" "NCONCING"))
                (consp (cdr tokens))
                (%eval-loop-dotted-construction-p (cadr tokens)))
           (%eval-loop-list-forward-p (cdr tokens)))))

(defun %eval-loop-dotted-literal-p (form)
  (and (consp form)
       (or (and (not (null (cdr form))) (not (consp (cdr form))))
           (%eval-loop-dotted-literal-p (car form))
           (%eval-loop-dotted-literal-p (cdr form)))))

(defun %eval-loop-dotted-construction-p (form)
  (and (consp form)
       (or (%eval-loop-dotted-literal-p form)
           (and (symbolp (car form))
                (%eval-loop-word-in
                 (string-upcase (%eval-loop-plain-name (car form)))
                 '("CONS" "LIST*")))
           (%eval-loop-dotted-construction-p (cdr form)))))

(defun %eval-loop-piece ()
  (list (cons :binds nil) (cons :steps nil) (cons :syncs nil)
        (cons :post-steps nil) (cons :prefix nil) (cons :ends nil)))

(defun %eval-loop-temp (state)
  (let ((k (%eval-loop-get state :count)))
    (%eval-loop-put state :count (+ k 1))
    (list 'nth k '%eval-loop)))

(defun %eval-loop-temp-p (form)
  (and (consp form) (eq (car form) 'nth) (eq (caddr form) '%eval-loop)))

(defun %eval-loop-variable-p (form)
  (or (symbolp form) (%eval-loop-temp-p form)))

;; ---- tokens ----

;; A keyword by its name, in whatever package the loop was read: for, :for and #:for.
(defun %eval-loop-keyword (token)
  (and token (symbolp token)
       (car
        (member (symbol-name token)
                '("FOR" "AS" "FROM" "UPFROM" "DOWNFROM" "TO" "UPTO" "BELOW"
                  "DOWNTO" "ABOVE" "BY" "IN" "ON" "=" "THEN" "ACROSS" "REPEAT"
                  "WHILE" "UNTIL" "DO" "DOING" "COLLECT" "COLLECTING" "APPEND"
                  "APPENDING" "NCONC" "NCONCING" "SUM" "SUMMING" "COUNT"
                  "COUNTING" "MAXIMIZE" "MAXIMIZING" "MINIMIZE" "MINIMIZING"
                  "WHEN" "IF" "UNLESS" "ELSE" "END" "FINALLY" "INITIALLY"
                  "RETURN" "WITH" "AND" "INTO" "THEREIS" "ALWAYS" "NEVER"
                  "OF-TYPE" "NAMED" "BEING")
                :test #'string=))))

(defun %eval-loop-word-in (word names)
  (and word (member word names :test #'string=) t))

(defun %eval-loop-plain-name (token)
  (if (symbolp token) (symbol-name token) nil))

(defun %eval-loop-peek (state)
  (let ((tokens (%eval-loop-get state :tokens)))
    (if tokens (%eval-loop-keyword (car tokens)) nil)))

(defun %eval-loop-peek-is (state names)
  (%eval-loop-word-in (%eval-loop-peek state) names))

(defun %eval-loop-skip (state)
  (%eval-loop-put state :tokens (cdr (%eval-loop-get state :tokens))))

(defun %eval-loop-next (state)
  (let ((tokens (%eval-loop-get state :tokens)))
    (if (null tokens)
        (%program-error (format nil "loop: unexpected end of clauses")))
    (%eval-loop-skip state)
    (car tokens)))

;; The forms up to the next clause keyword.
(defun %eval-loop-forms (state)
  (let ((forms nil))
    (while (and (%eval-loop-get state :tokens) (null (%eval-loop-peek state)))
      (setq forms (cons (%eval-loop-next state) forms)))
    (if forms (reverse forms) (list nil))))

;; A type specifier carries nothing here: of-type TYPE, or a bare t, nil or one of
;; the standard type symbols SBCL's loop takes as a simple type (CLHS lists fixnum
;; and float; petalisp's test suite writes for u short-float = ...).
(defun %eval-loop-skip-type (state)
  (let ((tokens (%eval-loop-get state :tokens)))
    (cond ((null tokens) nil)
          ((%eval-loop-peek-is state '("OF-TYPE"))
           (%eval-loop-skip state)
           (%eval-loop-next state))
          ((or (null (car tokens)) (eq (car tokens) t))
           (%eval-loop-skip state)
           (car tokens))
          ((and (null (%eval-loop-peek state))
                (%eval-loop-word-in (%eval-loop-plain-name (car tokens))
                                    '("ARRAY" "ATOM" "BIGNUM" "BIT" "BIT-VECTOR"
                                      "CHARACTER" "COMPILED-FUNCTION" "COMPLEX"
                                      "CONS" "DOUBLE-FLOAT" "FIXNUM" "FLOAT"
                                      "FUNCTION" "HASH-TABLE" "INTEGER"
                                      "KEYWORD" "LIST" "LONG-FLOAT" "NULL"
                                      "NUMBER" "PACKAGE" "PATHNAME"
                                      "RANDOM-STATE" "RATIO" "RATIONAL"
                                      "READTABLE" "SEQUENCE" "SHORT-FLOAT"
                                      "SIMPLE-ARRAY" "SIMPLE-BIT-VECTOR"
                                      "SIMPLE-STRING" "SIMPLE-VECTOR"
                                      "SINGLE-FLOAT" "STANDARD-CHAR" "STREAM"
                                      "STRING" "BASE-CHAR" "SYMBOL" "VECTOR")))
           (%eval-loop-skip state)
           (car tokens)))))

;; The zero value a type spec picks for a loop variable initialized with no form
;; (CLHS 6.1.2.1.8 and 6.1.3), or nil when it picks nil, as SBCL 2.2.9 answers.
(defun %eval-loop-scalar-zero (type)
  (let ((name
         (cond ((symbolp type) (%eval-loop-plain-name type))
               ((consp type) (%eval-loop-plain-name (car type)))
               (t nil))))
    (if name
        (cond
         ((member name
           '("FLOAT" "SINGLE-FLOAT" "DOUBLE-FLOAT" "SHORT-FLOAT" "LONG-FLOAT")
           :test #'string=)
          0.0)
         ((member name
                  '("FIXNUM" "BIGNUM" "INTEGER" "RATIONAL" "RATIO" "NUMBER"
                    "REAL" "BIT" "COMPLEX" "MOD" "SIGNED-BYTE" "UNSIGNED-BYTE")
                  :test #'string=)
          0)
         ((member name '("STRING" "SIMPLE-STRING") :test #'string=) "")
         ((member name '("VECTOR" "SIMPLE-VECTOR") :test #'string=) #())
         ((member name '("BIT-VECTOR" "SIMPLE-BIT-VECTOR") :test #'string=) #*)
         ((member name '("CHARACTER" "BASE-CHAR" "STANDARD-CHAR")
                  :test #'string=)
          #\x)
         (t nil))
        nil)))

;; Binds PATTERN's variables to the zero of a destructuring type spec: a list pairs
;; with the pattern's structure, anything else broadcasts to every leaf.
(defun %eval-loop-bind-pattern-zero (state pattern type)
  (cond ((null pattern) nil)
        ((%eval-loop-variable-p pattern)
         (%eval-loop-bind state pattern (%eval-loop-scalar-zero type)))
        ((consp pattern)
         (if (consp type)
             (progn
               (%eval-loop-bind-pattern-zero state (car pattern) (car type))
               (%eval-loop-bind-pattern-zero state (cdr pattern) (cdr type)))
             (progn
               (%eval-loop-bind-pattern-zero state (car pattern) type)
               (%eval-loop-bind-pattern-zero state (cdr pattern) type))))
        (t (%program-error
            (format nil "loop: invalid destructuring pattern: ~S" pattern)))))

;; ---- forms the expansion is made of ----

(defun %eval-loop-set (variable value) (list 'setf variable value))

(defun %eval-loop-or (tests) (if (cdr tests) (cons 'or tests) (car tests)))

(defun %eval-loop-progn-t (forms) (cons 'progn (append forms (list t))))

(defun %eval-loop-exit (state value)
  (let ((named (%eval-loop-get state :named)))
    (if named (list 'return-from (car named) value) (list 'return value))))

(defun %eval-loop-bind (state variable init)
  (%eval-loop-claim-variable state variable)
  (%eval-loop-add state :bindings (list variable init)))

;; A variable bound twice by the loop is a program-error at expansion (CLHS 6.1.1), as
;; LoopExpander reports it: the state remembers every user-visible name, and a hidden
;; temp (nth k %eval-loop) is not one.
(defun %eval-loop-claim-variable (state variable)
  (if (not (%eval-loop-temp-p variable))
      (let ((bound (%eval-loop-get state :vars)))
        (if (member variable bound)
            (%program-error
             (format nil "loop: duplicate variable ~A" variable)))
        (%eval-loop-put state :vars (cons variable bound)))))

;; What a binding of the expansion's let* is: a hidden variable is assigned in its place.
(defun %eval-loop-let-binding (binding)
  (if (%eval-loop-temp-p (car binding))
      (list '%eval-ignored (%eval-loop-set (car binding) (cadr binding)))
      binding))

;; ---- the clauses ----

(defun %eval-loop-parse (state)
  (while (%eval-loop-get state :tokens)
    (let ((word (%eval-loop-peek state)))
      (if (null word)
          (%program-error
           (format nil "loop: expected a clause keyword, got: ~S"
                   (car (%eval-loop-get state :tokens)))))
      (%eval-loop-skip state)
      (%eval-loop-clause state word))))

(defun %eval-loop-accumulation-p (word)
  (%eval-loop-word-in word
                      '("COLLECT" "COLLECTING" "APPEND" "APPENDING" "NCONC"
                        "NCONCING" "SUM" "SUMMING" "COUNT" "COUNTING" "MAXIMIZE"
                        "MAXIMIZING" "MINIMIZE" "MINIMIZING")))

(defun %eval-loop-clause (state word)
  (cond ((%eval-loop-word-in word '("FOR" "AS")) (%eval-loop-for state))
        ((string= word "WITH") (%eval-loop-with state))
        ((string= word "REPEAT") (%eval-loop-repeat state))
        ((string= word "WHILE")
         (%eval-loop-termination-test state (%eval-loop-next state) nil))
        ((string= word "UNTIL")
         (%eval-loop-termination-test state (%eval-loop-next state) t))
        ((string= word "THEREIS") (%eval-loop-thereis state))
        ((string= word "ALWAYS") (%eval-loop-always state nil))
        ((string= word "NEVER") (%eval-loop-always state t))
        ((string= word "INITIALLY")
         (%eval-loop-add-all state :initially (%eval-loop-forms state)))
        ((string= word "FINALLY")
         (%eval-loop-add-all state :finally (%eval-loop-forms state)))
        ((%eval-loop-word-in word '("DO" "DOING"))
         (%eval-loop-add-all state :body (%eval-loop-forms state)))
        ((string= word "RETURN")
         (%eval-loop-add state
                         :body (%eval-loop-exit state (%eval-loop-next state))))
        ((%eval-loop-word-in word '("WHEN" "IF"))
         (%eval-loop-add state :body (%eval-loop-conditional state nil)))
        ((string= word "UNLESS")
         (%eval-loop-add state :body (%eval-loop-conditional state t)))
        ((%eval-loop-accumulation-p word)
         (%eval-loop-add state :body (%eval-loop-accumulation state word nil)))
        ((string= word "NAMED")
         (%eval-loop-put state :named (list (%eval-loop-next state))))
        (t (error "loop: unsupported clause: ~A" word))))

(defun %eval-loop-for (state)
  (let ((group nil) (more t))
    (while more
      (setq group (append group (list (%eval-loop-for-piece state))))
      (if (%eval-loop-peek-is state '("AND"))
          (progn
            (%eval-loop-skip state)
            (if (%eval-loop-peek-is state '("FOR" "AS"))
                (%eval-loop-skip state)))
          (setq more nil)))
    (%eval-loop-flush-group state group)))

(defun %eval-loop-for-piece (state)
  (let ((variable (%eval-loop-next state)) (piece (%eval-loop-piece)))
    (if (null variable) (setq variable (%eval-loop-temp state)))
    (if (not (or (symbolp variable) (consp variable)))
        (%program-error
         (format nil
          "loop: for expects a variable or destructuring pattern, got: ~S"
          variable)))
    (%eval-loop-skip-type state)
    (let ((sub (%eval-loop-peek state)))
      (if (null sub)
          (%program-error
           (format nil "loop: incomplete for clause for ~S" variable)))
      (cond
       ((%eval-loop-word-in sub '("IN" "ON"))
        (%eval-loop-for-list state piece variable sub))
       ((string= sub "=") (%eval-loop-for-equals state piece variable))
       ((%eval-loop-word-in sub
                            '("FROM" "UPFROM" "DOWNFROM" "TO" "UPTO" "BELOW"
                              "DOWNTO" "ABOVE" "BY"))
        (%eval-loop-for-numeric state piece
         (%eval-loop-require-variable variable "numeric stepping")))
       ((string= sub "ACROSS") (%eval-loop-for-across state piece variable))
       ((string= sub "BEING") (%eval-loop-for-being state piece variable))
       (t (error "loop: unsupported for clause: ~A" sub))))
    piece))

(defun %eval-loop-require-variable (variable what)
  (if (%eval-loop-variable-p variable)
      variable
      (%program-error
       (format nil "loop: ~A does not support destructuring: ~S" what
               variable))))

;; Joins the and-separated clauses of one for: a lone clause binds and steps in order; a
;; group evaluates every init before binding a variable of its own and steps against the
;; previous iteration's values.
(defun %eval-loop-flush-group (state group)
  (let ((parallel (and (cdr group) t))
        (deferred nil)
        (group-steps nil)
        (group-ends nil)
        (group-prefix nil)
        (drivers nil)
        (head-forms nil))
    (dolist (piece group)
      (dolist (binding (%eval-loop-get piece :binds))
        (if (and parallel (caddr binding))
            (if (null (cadr binding))
                (setq deferred (append deferred (list binding)))
                (let ((temp (%eval-loop-temp state)))
                  (%eval-loop-bind state temp (cadr binding))
                  (setq deferred
                        (append deferred (list (list (car binding) temp t))))))
            (%eval-loop-bind state (car binding) (cadr binding))))
      (setq group-ends (append group-ends (%eval-loop-get piece :ends)))
      (setq group-steps (append group-steps (%eval-loop-get piece :steps)))
      (setq group-prefix (append group-prefix (%eval-loop-get piece :prefix))))
    (dolist (binding deferred)
      (%eval-loop-bind state (car binding) (cadr binding)))
    (if (and parallel group-prefix)
        (progn
          (dolist (record group-prefix)
            (%eval-loop-replace-binding state (car record) (cadr record))
            (setq group-steps
                  (append group-steps
                   (list (list (car record) (%eval-loop-record-step record))))))
          (setq group-prefix nil)))
    (dolist (piece group)
      (if (null (%eval-loop-get piece :prefix))
          (dolist (binding (%eval-loop-get piece :binds))
            (if (caddr binding) (setq drivers (cons (car binding) drivers))))))
    (%eval-loop-add state :group-drivers drivers)
    (if (and (not parallel) group-prefix (null group-ends))
        (%eval-loop-add state
                        :equals-groups (list
                                        (length (%eval-loop-get state :heads))
                                        (length (%eval-loop-get state :steps))
                                        group-prefix
                                        (%eval-loop-get state :driver-ends)
                                        (- (length
                                            (%eval-loop-get state
                                                            :group-drivers))
                                           1))))
    (dolist (piece group)
      (setq head-forms (append head-forms (%eval-loop-get piece :syncs))))
    (setq head-forms
          (append head-forms (%eval-loop-prefix-forms state group-prefix)))
    (%eval-loop-add state
                    :heads (cond ((null group-ends)
                                  (if head-forms
                                      (%eval-loop-progn-t head-forms)
                                      t))
                                 ((null head-forms)
                                  (list 'not (%eval-loop-or group-ends)))
                                 (t
                                  (list 'if
                                        (list 'not (%eval-loop-or group-ends))
                                        (%eval-loop-progn-t head-forms) nil))))
    (if parallel
        (progn
          (%eval-loop-add-all state
                              :steps (%eval-loop-parallel-steps group-steps))
          (dolist (piece group)
            (%eval-loop-add-all state
                                :steps (%eval-loop-get piece :post-steps))))
        (dolist (piece group)
          (dolist (step (%eval-loop-get piece :steps))
            (%eval-loop-add state
                            :steps (%eval-loop-set (car step) (cadr step))))
          (%eval-loop-add-all state :steps (%eval-loop-get piece :post-steps))))
    (dolist (piece group)
      (%eval-loop-add-all state :driver-ends (%eval-loop-get piece :ends)))))

(defun %eval-loop-parallel-steps (steps)
  (cond ((null steps) nil)
        ((null (cdr steps))
         (list (%eval-loop-set (car (car steps)) (cadr (car steps)))))
        (t (list
            (list 'let
                  (list
                   (list '%eval-steps
                    (cons 'list (mapcar (lambda (step) (cadr step)) steps))))
                  (cons 'setf
                        (%eval-nth-assignments
                         (mapcar (lambda (step) (car step)) steps) 0)))))))

(defun %eval-loop-replace-binding (state variable init)
  (let ((binding (assoc variable (%eval-loop-get state :bindings))))
    (if binding
        (rplaca (cdr binding) init)
        (%eval-loop-bind state variable init))))

;; A record of for VAR = INIT [then STEP] is (var init then), then a list of its form.
(defun %eval-loop-record-step (record)
  (if (caddr record) (car (caddr record)) (cadr record)))

(defun %eval-loop-first-flag (state)
  (or (%eval-loop-get state :first)
      (%eval-loop-put state :first (%eval-loop-temp state))))

(defun %eval-loop-prefix-forms (state records)
  (mapcar (lambda (record)
            (%eval-loop-set (car record)
                            (if (caddr record)
                                (list 'if (%eval-loop-first-flag state)
                                      (cadr record) (car (caddr record)))
                                (cadr record)))) records))

;; A literal stays in place; anything else evaluates once, as the clause is read.
(defun %eval-loop-once (state piece form)
  (if (numberp form)
      form
      (let ((temp (%eval-loop-temp state)))
        (%eval-loop-add piece :binds (list temp form nil))
        temp)))

(defun %eval-loop-for-numeric (state piece variable)
  (let ((from-seen nil)
        (limit-word nil)
        (limit nil)
        (by-seen nil)
        (by 1)
        (down nil)
        (more t))
    (while more
      (let ((word (%eval-loop-peek state)))
        (cond ((%eval-loop-word-in word '("FROM" "UPFROM" "DOWNFROM"))
               (if from-seen
                   (%program-error (format nil "loop: duplicate from clause")))
               (setq from-seen t)
               (if (string= word "DOWNFROM") (setq down t))
               (%eval-loop-skip state)
               (%eval-loop-add piece
                :binds (list variable (%eval-loop-next state) t)))
              ((%eval-loop-word-in word '("TO" "UPTO" "BELOW" "DOWNTO" "ABOVE"))
               (if limit-word
                   (%program-error (format nil "loop: duplicate limit clause")))
               (setq limit-word word)
               (%eval-loop-skip state)
               (setq limit
                     (%eval-loop-once state piece (%eval-loop-next state)))
               (if (%eval-loop-word-in word '("DOWNTO" "ABOVE")) (setq down t)))
              ((%eval-loop-word-in word '("BY"))
               (if by-seen
                   (%program-error (format nil "loop: duplicate by clause")))
               (setq by-seen t)
               (%eval-loop-skip state)
               (setq by (%eval-loop-once state piece (%eval-loop-next state))))
              (t (setq more nil)))))
    (if (not from-seen)
        (%eval-loop-put piece
         :binds (cons (list variable 0 t) (%eval-loop-get piece :binds))))
    (%eval-loop-add piece
                    :steps (list variable (list (if down '- '+) variable by)))
    (if limit-word
        (let ((exclusive (%eval-loop-word-in limit-word '("BELOW" "ABOVE"))))
          (%eval-loop-add piece
                          :ends (list (if down
                                          (if exclusive '<= '<)
                                          (if exclusive '>= '>)) variable
                                      limit))))))

(defun %eval-loop-step-form (cursor by)
  (if by (list 'funcall by cursor) (list 'cdr cursor)))

;; 'name as a step function is #'name, the local one included.
(defun %eval-loop-function-form (form)
  (if (and (consp form) (eq (car form) 'quote) (symbolp (cadr form)))
      (list 'function (cadr form))
      form))

(defun %eval-loop-check-list (list) (%check-list list 'endp))

(defun %eval-loop-for-list (state piece pattern sub)
  (%eval-loop-skip state)
  (let ((list-form (%eval-loop-next state)) (by nil) (by-form nil))
    (if (%eval-loop-peek-is state '("BY"))
        (progn
          (%eval-loop-skip state)
          (setq by-form (%eval-loop-function-form (%eval-loop-next state)))
          (setq by (if (symbolp by-form) by-form (%eval-loop-temp state)))))
    (if (string= sub "ON")
        (if (%eval-loop-variable-p pattern)
            (progn
              (%eval-loop-add piece :binds (list pattern list-form t))
              (%eval-loop-add piece :ends (list 'not (list 'consp pattern)))
              (%eval-loop-add piece
               :steps (list pattern (%eval-loop-step-form pattern by))))
            (let ((tail (%eval-loop-temp state)))
              (%eval-loop-add piece :binds (list tail list-form nil))
              (%eval-loop-add piece :ends (list 'not (list 'consp tail)))
              (%eval-loop-destructure-into piece pattern tail)
              (%eval-loop-add piece
               :steps (list tail (%eval-loop-step-form tail by)))))
        (let ((cursor (%eval-loop-temp state)))
          (%eval-loop-add piece
           :binds (list cursor (list '%eval-loop-check-list list-form) nil))
          (%eval-loop-add piece
           :ends (list 'if (list 'consp cursor) nil (list 'endp cursor)))
          (%eval-loop-destructure-into piece pattern (list 'car cursor))
          (%eval-loop-add piece
           :steps (list cursor (%eval-loop-step-form cursor by)))))
    (if (and by (not (symbolp by-form)))
        (%eval-loop-add piece :binds (list by by-form nil)))))

(defun %eval-loop-destructure-pairs (pattern source)
  (cond ((null pattern) nil)
        ((%eval-loop-variable-p pattern) (list (list pattern source)))
        ((consp pattern)
         (append (%eval-loop-destructure-pairs (car pattern) (list 'car source))
          (%eval-loop-destructure-pairs (cdr pattern) (list 'cdr source))))
        (t (%program-error
            (format nil "loop: invalid destructuring pattern: ~S" pattern)))))

(defun %eval-loop-destructure-into (piece pattern source)
  (dolist (pair (%eval-loop-destructure-pairs pattern source))
    (%eval-loop-add piece :binds (list (car pair) (cadr pair) t))
    (%eval-loop-add piece :syncs (%eval-loop-set (car pair) (cadr pair)))))

(defun %eval-loop-for-across (state piece pattern)
  (%eval-loop-skip state)
  (let* ((form (%eval-loop-next state))
         (sequence (%eval-loop-temp state))
         (index (%eval-loop-temp state))
         (element
          (list 'if (list '< index (list 'length sequence))
                (list 'elt sequence index) nil)))
    (%eval-loop-add piece :binds (list sequence form nil))
    (%eval-loop-add piece :binds (list index 0 nil))
    (%eval-loop-add piece :ends (list '>= index (list 'length sequence)))
    (%eval-loop-add piece :steps (list index (list '+ index 1)))
    (%eval-loop-destructure-into piece pattern element)))

(defun %eval-loop-for-being (state piece pattern)
  (%eval-loop-skip state)
  (if (%eval-loop-word-in
       (%eval-loop-plain-name (car (%eval-loop-get state :tokens)))
       '("THE" "EACH"))
      (%eval-loop-skip state))
  (let* ((kind (%eval-loop-plain-name (%eval-loop-next state)))
         (source
          (if (%eval-loop-word-in
               (%eval-loop-plain-name (car (%eval-loop-get state :tokens)))
               '("OF" "IN"))
              (progn
                (%eval-loop-skip state)
                (%eval-loop-next state)))))
    (cond ((%eval-loop-word-in kind '("HASH-KEY" "HASH-KEYS"))
           (%eval-loop-for-being-hash state piece pattern t source))
          ((%eval-loop-word-in kind '("HASH-VALUE" "HASH-VALUES"))
           (%eval-loop-for-being-hash state piece pattern nil source))
          ((%eval-loop-word-in kind
                               '("SYMBOL" "SYMBOLS" "EXTERNAL-SYMBOL"
                                 "EXTERNAL-SYMBOLS" "PRESENT-SYMBOL"
                                 "PRESENT-SYMBOLS"))
           (let ((variable
                  (%eval-loop-require-variable pattern
                   "being the symbols of a package")))
             (%eval-loop-walk-into piece variable
                                   (list 'car
                                         (%eval-loop-walk-cursor state piece
                                          (%eval-soft-loop-symbols kind
                                                                   source))))))
          (t (error "loop: unsupported being clause: ~A" kind)))))

;; What a package walk snapshots, of the current package when it names none. The walks come
;; along only for a program spelling the word (EvalMacroRows.loopWordWalk), since they reach
;; the whole package table.
(defun %eval-soft-loop-symbols (kind package)
  (list (cond ((%eval-loop-word-in kind '("EXTERNAL-SYMBOL" "EXTERNAL-SYMBOLS"))
               '%eval-external-symbols-of)
              ((%eval-loop-word-in kind '("PRESENT-SYMBOL" "PRESENT-SYMBOLS"))
               '%eval-present-symbols-of)
              (t '%eval-symbols-of)) package))

(defun %eval-loop-for-being-hash (state piece pattern keys table)
  (if (null table)
      (%program-error (format nil "loop: a being clause expects of or in")))
  (let ((cursor
         (%eval-loop-walk-cursor state piece (%eval-loop-hash-pairs table))))
    (%eval-loop-walk-into piece pattern (%eval-loop-hash-part cursor keys))
    (if (%eval-loop-word-in
         (%eval-loop-plain-name (car (%eval-loop-get state :tokens)))
         '("USING"))
        (let ((spec
               (progn
                 (%eval-loop-skip state)
                 (%eval-loop-next state))))
          (if (cadr spec)
              (%eval-loop-walk-into piece (cadr spec)
                                    (%eval-loop-hash-part cursor
                                     (%eval-loop-word-in
                                      (%eval-loop-plain-name (car spec))
                                      '("HASH-KEY" "HASH-KEYS")))))))))

(defun %eval-loop-hash-part (cursor key)
  (list (if key 'car 'cdr) (list 'car cursor)))

(defun %eval-loop-hash-pairs (table)
  `(let ((%eval-entries nil))
     (maphash (lambda (%eval-key %eval-value)
                (setq %eval-entries
                      (cons (cons %eval-key %eval-value) %eval-entries)))
              ,table)
     (nreverse %eval-entries)))

;; A walk over a snapshot.
(defun %eval-loop-walk-cursor (state piece universe)
  (let ((cursor (%eval-loop-temp state)))
    (%eval-loop-add piece :binds (list cursor universe nil))
    (%eval-loop-add piece :ends (list 'not (list 'consp cursor)))
    (%eval-loop-add piece :steps (list cursor (list 'cdr cursor)))
    cursor))

;; What the walk reads: a variable is left what the exhausted cursor holds, nil, and a
;; pattern's variables the last entry's parts.
(defun %eval-loop-walk-into (piece pattern source)
  (if (%eval-loop-variable-p pattern)
      (progn
        (%eval-loop-add piece :binds (list pattern source t))
        (%eval-loop-add piece :post-steps (%eval-loop-set pattern source)))
      (%eval-loop-destructure-into piece pattern source)))

(defun %eval-loop-for-equals (state piece pattern)
  (%eval-loop-skip state)
  (let* ((init (%eval-loop-next state))
         (then
          (if (%eval-loop-peek-is state '("THEN"))
              (progn
                (%eval-loop-skip state)
                (list (%eval-loop-next state)))
              nil)))
    (if (%eval-loop-variable-p pattern)
        (progn
          (%eval-loop-add piece :binds (list pattern nil t))
          (%eval-loop-add piece :prefix (list pattern init then)))
        (let ((whole (%eval-loop-temp state)))
          (%eval-loop-add piece :binds (list whole nil nil))
          (%eval-loop-add piece :prefix (list whole init then))
          (dolist (pair (%eval-loop-destructure-pairs pattern whole))
            (%eval-loop-add piece :binds (list (car pair) nil t))
            (%eval-loop-add piece
                            :prefix (list (car pair) (cadr pair) nil)))))))

(defun %eval-loop-with (state)
  (let ((group nil) (more t))
    (while more
      (let ((variable (%eval-loop-next state)) (type nil) (value nil))
        (if (null variable) (setq variable (%eval-loop-temp state)))
        (if (not (or (symbolp variable) (consp variable)))
            (%program-error
             (format nil "loop: with expects a variable, got: ~S" variable)))
        (setq type (%eval-loop-skip-type state))
        (if (%eval-loop-peek-is state '("="))
            (progn
              (%eval-loop-skip state)
              (setq value (%eval-loop-next state))))
        (setq group (append group (list (list variable type value))))
        (if (%eval-loop-peek-is state '("AND"))
            (%eval-loop-skip state)
            (setq more nil))))
    (if (cdr group)
        (let ((deferred nil))
          (dolist (entry group)
            (if (null (caddr entry))
                (setq deferred (append deferred (list entry)))
                (let ((temp (%eval-loop-temp state)))
                  (%eval-loop-bind state temp (caddr entry))
                  (setq deferred
                        (append deferred
                                (list (list (car entry) (cadr entry) temp)))))))
          (dolist (entry deferred)
            (%eval-loop-bind-pattern state (car entry) (caddr entry)
                                     (cadr entry))))
        (%eval-loop-bind-pattern state (car (car group)) (caddr (car group))
                                 (cadr (car group))))))

(defun %eval-loop-bind-pattern (state pattern init type)
  (cond
   ((%eval-loop-variable-p pattern)
    (%eval-loop-bind state pattern
                     (if (null init) (%eval-loop-scalar-zero type) init)))
   ((and (null init) type) (%eval-loop-bind-pattern-zero state pattern type))
   (t (let ((source init))
        (if (not (or (symbolp init) (%eval-loop-temp-p init)))
            (progn
              (setq source (%eval-loop-temp state))
              (%eval-loop-bind state source init)))
        (dolist (pair (%eval-loop-destructure-pairs pattern source))
          (%eval-loop-bind state (car pair) (cadr pair)))))))

;; Before any body clause the test is a head at its own position; after one it runs where
;; it stands and leaves through the epilogue.
(defun %eval-loop-termination-test (state test until)
  (if (%eval-loop-get state :body)
      (%eval-loop-add state
                      :body (if until
                                (list 'if test '%eval-loop-epilogue nil)
                                (list 'if test nil '%eval-loop-epilogue)))
      (%eval-loop-add state :heads (if until (list 'not test) test))))

(defun %eval-loop-set-termination (state value)
  (if (%eval-loop-get state :accumulator)
      (%program-error
       (format nil
               "loop: cannot combine always/never/thereis with accumulation (use into)")))
  (%eval-loop-put state
                  :termination (if (or value
                                       (eq (%eval-loop-get state :termination)
                                           :true))
                                   :true :false)))

(defun %eval-loop-always (state never)
  (%eval-loop-set-termination state t)
  (let ((form (%eval-loop-next state)) (exit (%eval-loop-exit state nil)))
    (%eval-loop-add state
     :body (if never (list 'if form exit nil) (list 'if form nil exit)))))

(defun %eval-loop-thereis (state)
  (%eval-loop-set-termination state nil)
  (let ((value (%eval-loop-temp state)))
    (%eval-loop-add state
                    :body (list 'progn
                                (%eval-loop-set value (%eval-loop-next state))
                                (list 'if value (%eval-loop-exit state value)
                                      nil)))))

(defun %eval-loop-repeat (state)
  (let* ((form (%eval-loop-next state))
         (counter (%eval-loop-temp state))
         (test (list '<= counter 0)))
    (%eval-loop-bind state counter form)
    (%eval-loop-add state :heads (list 'not test))
    (%eval-loop-add state :steps (%eval-loop-set counter (list '- counter 1)))
    (%eval-loop-add state :driver-ends test)))

;; A clause naming the anaphoric it reads the test's value from a place of its own. The
;; entry on :its is (place . named-p), innermost first.
(defun %eval-loop-conditional (state negate)
  (let* ((test (%eval-loop-next state))
         (it (list (%eval-loop-temp state)))
         (then nil)
         (else nil))
    (%eval-loop-put state :its (cons it (%eval-loop-get state :its)))
    (setq then (%eval-loop-branch state t))
    (%eval-loop-put state :its (cdr (%eval-loop-get state :its)))
    (if (%eval-loop-peek-is state '("ELSE"))
        (progn
          (%eval-loop-skip state)
          (setq else (%eval-loop-branch state nil))))
    (if (%eval-loop-peek-is state '("END")) (%eval-loop-skip state))
    (if (cdr it)
        (list 'progn (%eval-loop-set (car it) test)
              (list 'if (if negate (list 'not (car it)) (car it)) then else))
        (list 'if (if negate (list 'not test) test) then else))))

;; The form of a return or accumulation clause: it is the nearest conditional's test only
;; when it IS that form and is the conditional's first clause (CLHS 6.1.6); anywhere else
;; -- an `and`-joined later clause or an else branch included -- it is an ordinary variable.
(defun %eval-loop-clause-form (state allow-it)
  (let ((form (%eval-loop-next state))
        (it (and allow-it (car (%eval-loop-get state :its)))))
    (if (and it form (symbolp form) (not (keywordp form))
             (string= (symbol-name form) "IT"))
        (progn
          (rplacd it t)
          (car it))
        form)))

(defun %eval-loop-branch (state allow-it)
  (let ((forms (list (%eval-loop-selectable state allow-it))))
    (while (%eval-loop-peek-is state '("AND"))
      (%eval-loop-skip state)
      (setq forms (append forms (list (%eval-loop-selectable state nil)))))
    (if (cdr forms) (cons 'progn forms) (car forms))))

(defun %eval-loop-selectable (state allow-it)
  (let ((word (%eval-loop-peek state)))
    (if (null word)
        (%program-error
         (format nil "loop: expected a clause after when or unless, got: ~S"
                 (car (%eval-loop-get state :tokens)))))
    (%eval-loop-skip state)
    (cond
     ((%eval-loop-word-in word '("DO" "DOING"))
      (cons 'progn (%eval-loop-forms state)))
     ((string= word "RETURN")
      (%eval-loop-exit state (%eval-loop-clause-form state allow-it)))
     ((%eval-loop-word-in word '("WHEN" "IF"))
      (%eval-loop-conditional state nil))
     ((string= word "UNLESS") (%eval-loop-conditional state t))
     ((%eval-loop-accumulation-p word)
      (%eval-loop-accumulation state word allow-it))
     (t (error "loop: clause not selectable by when or unless: ~A" word)))))

(defun %eval-loop-kind (word)
  (cond ((%eval-loop-word-in word '("COLLECT" "COLLECTING")) :collect)
        ((%eval-loop-word-in word '("APPEND" "APPENDING")) :append)
        ((%eval-loop-word-in word '("NCONC" "NCONCING")) :nconc)
        ((%eval-loop-word-in word '("SUM" "SUMMING")) :sum)
        ((%eval-loop-word-in word '("COUNT" "COUNTING")) :count)
        ((%eval-loop-word-in word '("MAXIMIZE" "MAXIMIZING")) :maximize)
        (t :minimize)))

(defun %eval-loop-accumulation (state word allow-it)
  (let* ((kind (%eval-loop-kind word))
         (value (%eval-loop-clause-form state allow-it))
         (type (%eval-loop-skip-type state))
         (reverse (and (member kind '(:collect :append :nconc)) t))
         (into (%eval-loop-peek-is state '("INTO")))
         (target nil)
         (tail nil)
         (trailing nil)
         (init nil))
    (if into
        (progn
          (%eval-loop-skip state)
          (setq target (%eval-loop-next state))
          (if (not (symbolp target))
              (%program-error
               (format nil "loop: into expects a variable, got: ~S" target)))))
    (setq trailing (%eval-loop-skip-type state))
    (if (and (null type) trailing) (setq type trailing))
    (setq init
          (if (member kind '(:sum :count))
              (let ((zero (and type (%eval-loop-scalar-zero type))))
                (if zero zero 0))
              nil))
    (if into
        (setq tail (%eval-loop-into-tail state target init reverse))
        (progn
          (setq target (%eval-loop-implicit state init reverse))
          (if (and reverse (%eval-loop-get state :forward))
              (setq tail :forward))))
    (if (eq tail :forward)
        (%eval-loop-accumulate-forward kind target value)
        (%eval-loop-accumulate kind target tail value))))

;; An into variable is visible mid-loop, so a list accumulating into one grows in order
;; through a tail cursor. Its entry in :into is (variable reverse tail).
(defun %eval-loop-into-tail (state variable init reverse)
  (let ((entry (assoc variable (%eval-loop-get state :into))))
    (cond ((null entry)
           (let ((tail (if reverse (%eval-loop-temp state) nil)))
             (%eval-loop-add state :into (list variable reverse tail))
             (%eval-loop-bind state variable init)
             tail))
          ((eq (cadr entry) reverse) (caddr entry))
          (t (%program-error
              (format nil "loop: incompatible accumulation kinds into ~A"
                      variable))))))

(defun %eval-loop-implicit (state init reverse)
  (if (%eval-loop-get state :termination)
      (%program-error
       (format nil
               "loop: cannot combine always/never/thereis with accumulation (use into)")))
  (let ((accumulator (%eval-loop-get state :accumulator)))
    (cond ((null accumulator)
           (setq accumulator (%eval-loop-temp state))
           (%eval-loop-put state :accumulator accumulator)
           (%eval-loop-put state :accumulator-init init)
           (%eval-loop-put state :accumulator-reverse reverse)
           (%eval-loop-bind state accumulator init)
           accumulator)
          ((and (eq (%eval-loop-get state :accumulator-reverse) reverse)
                (eql (%eval-loop-get state :accumulator-init) init))
           accumulator)
          (t (%program-error
              (format nil
                      "loop: cannot mix accumulation kinds without into (use distinct into variables)"))))))

;; The implicit list accumulator of a loop naming append/nconc: grows in source
;; order through nconc, mirroring SBCL for dotted lists and mixed collection clauses.
(defun %eval-loop-accumulate-forward (kind target value)
  (cond ((eq kind :collect)
         (%eval-loop-set target (list 'nconc target (list 'cons value nil))))
        ((eq kind :append)
         (%eval-loop-set target (list 'nconc target (list 'copy-list value))))
        ((eq kind :nconc) (%eval-loop-set target (list 'nconc target value)))
        (t (%eval-loop-accumulate kind target nil value))))

(defun %eval-loop-accumulate (kind target tail value)
  (cond ((eq kind :collect)
         (if tail
             (%eval-loop-attach target tail (list 'cons value nil))
             (%eval-loop-set target (list 'cons value target))))
        ((eq kind :append)
         (if tail
             (%eval-loop-attach target tail (list 'copy-list value))
             (%eval-loop-set target (list 'revappend value target))))
        ((eq kind :nconc)
         (if tail
             (%eval-loop-attach target tail value)
             (%eval-loop-set target (list 'nreconc value target))))
        ((eq kind :sum) (%eval-loop-set target (list '+ target value)))
        ((eq kind :count)
         (list 'if value (%eval-loop-set target (list '+ target 1)) nil))
        (t (%eval-loop-set target
                           (list 'if target
                                 (list (if (eq kind :maximize) 'max 'min) target
                                       value) value)))))

(defun %eval-loop-attach (target tail elements)
  `(let ((%eval-elements ,elements))
     (if ,target (rplacd ,tail %eval-elements) (setf ,target %eval-elements))
     (if %eval-elements (setf ,tail (last %eval-elements)) nil)))

(defun %eval-loop-result (state)
  (let ((accumulator (%eval-loop-get state :accumulator)))
    (cond ((null accumulator) (eq (%eval-loop-get state :termination) :true))
          ((and (%eval-loop-get state :accumulator-reverse)
                (not (%eval-loop-get state :forward)))
           (list 'nreverse accumulator))
          (t accumulator))))

;; ---- what needs the whole clause list ----

;; A sequential for = whose form names a later clause's driver has to see that driver's
;; previous element, as clauses step in source order: it computes into a place at its own
;; position among the steps, and the head reads the place.
(defun %eval-loop-retarget (state)
  (dolist (group (reverse (%eval-loop-get state :equals-groups)))
    (let ((later (%eval-loop-later-drivers state (nth 4 group)))
          (records (nth 2 group)))
      (if (and later (%eval-loop-some-record-names records later))
          (let ((temps nil) (sets nil) (via nil))
            (dolist (record records)
              (let ((temp (%eval-loop-temp state)))
                (setq sets
                      (append sets
                              (list
                               (%eval-loop-set temp
                                               (%eval-loop-substitute-symbols
                                                (%eval-loop-record-step record)
                                                temps)))))
                (setq via
                      (append via
                       (list (list (car record) (cadr record) (list temp)))))
                (setq temps (cons (cons (car record) temp) temps))))
            (let ((step (if (cdr sets) (cons 'progn sets) (car sets))))
              (%eval-loop-put state
                              :steps (%eval-loop-insert
                                      (%eval-loop-get state :steps)
                                      (nth 1 group)
                                      (if (nth 3 group)
                                          (list 'if
                                                (list 'not
                                                 (%eval-loop-or (nth 3 group)))
                                                step nil)
                                          step)))
              (rplaca (nthcdr (nth 0 group) (%eval-loop-get state :heads))
               (%eval-loop-progn-t (%eval-loop-prefix-forms state via)))))))))

(defun %eval-loop-later-drivers (state index)
  (let ((later nil))
    (dolist (drivers (nthcdr (+ index 1) (%eval-loop-get state :group-drivers)))
      (setq later (append drivers later)))
    later))

(defun %eval-loop-some-record-names (records names)
  (and records
       (or (%eval-loop-references (%eval-loop-record-step (car records)) names)
           (%eval-loop-some-record-names (cdr records) names))))

(defun %eval-loop-references (form names)
  (cond ((symbolp form) (and form (member form names) t))
        ((not (consp form)) nil)
        ((eq (car form) 'quote) nil)
        (t (or (%eval-loop-references (car form) names)
               (%eval-loop-references (cdr form) names)))))

(defun %eval-loop-substitute-symbols (form replacements)
  (cond ((and form (symbolp form))
         (let ((replacement (assoc form replacements)))
           (if replacement (cdr replacement) form)))
        ((not (consp form)) form)
        ((eq (car form) 'quote) form)
        (t (cons (%eval-loop-substitute-symbols (car form) replacements)
                 (%eval-loop-substitute-symbols (cdr form) replacements)))))

(defun %eval-loop-insert (forms position form)
  (if (= position 0)
      (cons form forms)
      (cons (car forms) (%eval-loop-insert (cdr forms) (- position 1) form))))

;; TREE with what REPLACE answers for a node, itself when nothing changed. A list headed by
;; one of HEADS is left alone. Soft: the names of its callers' lists are data.
(defun %eval-soft-loop-substitute (tree heads replace)
  (let ((replaced (funcall replace tree)))
    (cond (replaced replaced)
          ((not (consp tree)) tree)
          ((member (car tree) heads) tree)
          (t (let ((head (%eval-soft-loop-substitute (car tree) heads replace))
                   (tail (%eval-soft-loop-substitute (cdr tree) heads replace)))
               (if (and (eq head (car tree)) (eq tail (cdr tree)))
                   tree
                   (cons head tail)))))))

;; The epilogue's exit for its marker, and for (loop-finish) a return-from of the block
;; %eval-loop-finish holding the iteration: a nil block around the call (a dolist's, a
;; (block nil ...)) does not capture it, and it leaves the loop from a lambda. A nested loop
;; has its own (loop-finish).
(defun %eval-soft-loop-substitute-exits (state forms exit)
  (let ((replace
         (lambda (node)
           (cond ((eq node '%eval-loop-epilogue) exit)
                 ((and (consp node) (symbolp (car node)) (car node)
                       (string= (symbol-name (car node)) "LOOP-FINISH"))
                  (%eval-loop-put state :finish t)
                  '(return-from %eval-loop-finish nil))
                 (t nil)))))
    (mapcar
     (lambda (form) (%eval-soft-loop-substitute form '(quote loop) replace))
     forms)))

(defun %eval-loop-expansion (tokens)
  (let ((state (%eval-loop-state tokens)))
    (%eval-loop-parse state)
    (%eval-loop-retarget state)
    (let* ((result (%eval-loop-result state))
           (exit
            (cons 'progn
                  (append (%eval-loop-get state :finally)
                          (list (%eval-loop-exit state result)))))
           (heads
            (%eval-soft-loop-substitute-exits state
                                              (%eval-loop-get state :heads)
                                              exit))
           (first (%eval-loop-get state :first))
           (initially
            (%eval-soft-loop-substitute-exits state
                                              (%eval-loop-get state :initially)
                                              exit))
           (body
            (%eval-soft-loop-substitute-exits state (%eval-loop-get state :body)
                                              exit))
           (steps
            (%eval-soft-loop-substitute-exits state
                                              (%eval-loop-get state :steps)
                                              exit))
           (bindings (%eval-loop-get state :bindings))
           (test
            (cond ((null heads) t)
                  ((cdr heads) (cons 'and heads))
                  (t (car heads))))
           (run
            (append (list 'while test) body steps
                    (if first (list (%eval-loop-set first nil)) nil)))
           (iteration
            (append initially
             (list (if (or body steps first) run (append run (list nil))))))
           (form
            `(let* ((%eval-loop (make-list ,(%eval-loop-get state :count)))
                    ,@(mapcar
                       #'%eval-loop-let-binding
                       (if first (cons (list first t) bindings) bindings)))
               ,@(if (%eval-loop-get state :finish)
                     (list (cons 'block (cons '%eval-loop-finish iteration)))
                     iteration)
               ,@(%eval-loop-get state :finally)
               ,result))
           (named (%eval-loop-get state :named)))
      (list 'block (if named (car named) nil) form))))

;; ---- conditionals ----

(defun %eval-row-case (args env) (%eval-case args nil nil))

(defun %eval-row-ecase (args env) (%eval-case args t nil))

(defun %eval-row-ccase (args env) (%eval-case args t nil))

(defun %eval-row-typecase (args env) (%eval-case args nil t))

(defun %eval-row-etypecase (args env) (%eval-case args t t))

(defun %eval-row-ctypecase (args env) (%eval-case args t t))

;; EXHAUSTIVE for one that signals for a value no clause matches.
(defun %eval-case (args exhaustive types)
  `(let ((%eval-key ,(car args)))
     (cond
      ,@(mapcar
         (lambda (clause) (%eval-case-clause clause exhaustive types))
         (cdr args))
      ,@(if
         exhaustive
         `((t ,(%eval-no-clause-signal (cdr args) types)))
         nil))))

(defun %eval-case-clause (clause exhaustive types)
  (cons (%eval-case-test (car clause) exhaustive types)
        (if (cdr clause) (cdr clause) (list nil))))

(defun %eval-case-test (keys exhaustive types)
  (cond ((and (not exhaustive) (or (eq keys t) (eq keys 'otherwise))) t)
   (types `(typep %eval-key ',keys))
   ((listp keys) (cons 'or (mapcar (lambda (key) `(eql %eval-key ',key)) keys)))
   (t `(eql %eval-key ',keys))))

(defun %eval-no-clause-signal (clauses types)
  `(%eval-no-clause %eval-key
    ',(cons (if types 'or 'member) (%eval-case-keys clauses types))))

(defun %eval-case-keys (clauses types)
  (if clauses
      (let ((keys (car (car clauses))))
        (append (if (or types (not (listp keys))) (list keys) keys)
                (%eval-case-keys (cdr clauses) types)))
      nil))

(defun %eval-no-clause (value type)
  (error 'type-error
         :datum value
         :expected-type type
         :format-control (%text-control
                          (format nil "~A: no clause matches ~S"
                                  (if (eq (car type) 'or) "ETYPECASE" "ECASE")
                                  value))))

(defun %eval-row-assert (args env)
  `(if ,(car args) nil ,(%eval-assert-signal args)))

(defun %eval-assert-signal (args)
  (if (caddr args)
      `(%eval-assert-failed ,@(cddr args))
      `(%eval-assert-failed "The assertion ~S failed." ',(car args))))

(defun %eval-assert-failed (datum &rest arguments)
  (apply #'error datum arguments))

(defun %eval-row-check-type (args env)
  `(let ((%eval-key ,(car args)))
     (if (typep %eval-key ',(cadr args)) nil ,(%eval-check-type-signal args))))

(defun %eval-check-type-signal (args)
  `(%eval-check-type-failed %eval-key ',(cadr args) ',(car args) ,(caddr args)))

(defun %eval-check-type-failed (value type place description)
  (error 'simple-type-error
         :datum value
         :expected-type type
         :format-control "The value of ~A is ~S, which is not ~A."
         :format-arguments (list place value
                            (or description (format nil "of type ~A" type)))))

;; A definition named %eval-correctable-NAME is the row of NAME in a program that uses the
;; restart system (.kb/error-handling.md, "The correctable operators in restart mode"):
;; the signal stands inside a store-value restart, whose value goes into the place before
;; the test runs again. A place no setf stores keeps the row above.

(defun %eval-correctable-ccase (args env)
  (if (%eval-stores-p (car args))
      (%eval-correct-case args nil)
      (%eval-row-ccase args env)))

(defun %eval-correctable-ctypecase (args env)
  (if (%eval-stores-p (car args))
      (%eval-correct-case args t)
      (%eval-row-ctypecase args env)))

(defun %eval-correctable-check-type (args env)
  (if (%eval-stores-p (car args))
      (%eval-correct (car args) `(typep %eval-key ',(cadr args))
                     (%eval-check-type-signal args) nil)
      (%eval-row-check-type args env)))

;; Its continue restart runs the test again with the places as they are.
(defun %eval-correctable-assert (args env)
  (let ((signal `(lambda () ,(%eval-assert-signal args))))
    `(while (not ,(car args))
       ,(if (cadr args)
            `(let ((%eval-items (%eval-asserted-values ,signal)))
               (if %eval-items
                   (progn
                     ,@(mapcar (lambda (place) `(setf ,place (car %eval-items)))
                               (cadr args)))))
            `(%eval-assert-again ,signal)))))

;; A list of the value for the places, nil for none.
(defun %eval-asserted-values (signal)
  (restart-case (%eval-assert-again signal) (store-value (value) (list value))))

(defun %eval-assert-again (signal)
  (restart-case (funcall signal) (continue () :report "Retry assertion." nil)))

(defun %eval-stores-p (place)
  (if (consp place)
      (not (member (car place) '(quote function)))
      (%eval-variable-p place)))

;; FORM once PLACE holds a value TEST accepts, each SIGNAL answering the next.
(defun %eval-correct (place test signal form)
  `(let ((%eval-key ,place))
     (while (not ,test)
       (setq %eval-key (%eval-store-value (lambda () ,signal)))
       (setf ,place %eval-key)
       (setq %eval-key ,place))
     ,form))

(defun %eval-store-value (signal)
  (restart-case (funcall signal) (store-value (value) value)))

(defun %eval-correct-case (args types)
  (let ((clauses (cdr args)))
    (%eval-correct (car args)
                   (cons 'or
                         (mapcar (lambda (clause)
                                   (%eval-case-test (car clause) t types))
                                 clauses))
                   (%eval-no-clause-signal clauses types)
                   (cons 'cond
                         (mapcar
                          (lambda (clause) (%eval-case-clause clause t types))
                          clauses)))))

;; ---- assignment ----

(defun %eval-row-incf (args env) (%eval-step-place args '+ env))

(defun %eval-row-decf (args env) (%eval-step-place args '- env))

;; (%modify place 'function argument...): what a define-modify-macro macro expands to.
(defun %eval-row-%modify (args env)
  (%eval-update-place (car args)
                      (lambda (access storing)
                        (let ((function (cadr (cadr args)))
                              (arguments (cddr args)))
                          `(let ((%eval-items (list ,@arguments)))
                             ,(funcall storing
                                       `(,function ,access
                                         ,@(%eval-nth-items arguments 0))))))
                      env))

(defun %eval-nth-items (forms k)
  (if forms
      (cons (list 'nth k '%eval-items) (%eval-nth-items (cdr forms) (+ k 1)))
      nil))

;; The item is evaluated in front of the place's arguments (CLHS 5.1.1.1), so its
;; binding stands around theirs.
(defun %eval-row-push (args env)
  `(let ((%eval-item ,(car args)))
     ,(%eval-update-place (cadr args)
       (lambda (access storing) (funcall storing `(cons %eval-item ,access)))
       env)))

(defun %eval-row-pop (args env)
  (%eval-update-place (car args)
                      (lambda (access storing)
                        `(let ((%eval-popped ,access))
                           (let ((%eval-first (car %eval-popped)))
                             ,(funcall storing `(cdr %eval-popped))
                             %eval-first))) env))

(defun %eval-row-pushnew (args env)
  `(let ((%eval-item ,(car args)))
     ,(%eval-update-place (cadr args)
                          (lambda (access storing)
                            (funcall storing
                             `(adjoin %eval-item ,access ,@(cddr args)))) env)))

(defun %eval-row-remf (args env)
  (%eval-update-place (car args)
                      (lambda (access storing)
                        `(let ((%eval-item ,(cadr args)))
                           (let ((%eval-removed
                                  (%eval-plist-without ,access %eval-item)))
                             ,(funcall storing `(cdr %eval-removed))
                             (car %eval-removed)))) env))

;; (found . plist) of PLIST without INDICATOR's first entry.
(defun %eval-plist-without (plist indicator)
  (cond ((null plist) (cons nil nil))
        ((eq (car plist) indicator) (cons t (cddr plist)))
        (t (let ((rest (%eval-plist-without (cddr plist) indicator)))
             (cons (car rest)
                   (cons (car plist) (cons (cadr plist) (cdr rest))))))))

;; (setf a v b w) of the values (%eval-values) holds, read back by position.
(defun %eval-parallel-places (places k)
  (if places
      (cons (list 'setf (car places) (list 'nth k '%eval-values))
            (%eval-parallel-places (cdr places) (+ k 1)))
      nil))

(defun %eval-every-other (list)
  (if list (cons (car list) (%eval-every-other (cddr list))) nil))

(defun %eval-row-psetq (args env)
  `(let ((%eval-values (list ,@(%eval-every-other (cdr args)))))
     ,@(%eval-parallel-places (%eval-every-other args) 0)
     nil))

;; Each value stands behind the arguments of its place, in the order they are written.
(defun %eval-row-psetf (args env)
  (let ((arguments nil) (stores nil) (k 0))
    (while args
      (let ((own (%eval-arguments-of (car args))))
        (setq arguments (append arguments own (list (cadr args))))
        (setq stores
              (cons (list 'setf (%eval-once-place (car args) k)
                          (list 'nth (+ k (length own)) '%eval-place)) stores))
        (setq k (+ k (length own) 1))
        (setq args (cddr args))))
    `(let ((%eval-place (list ,@arguments)))
       ,@(reverse stores)
       nil)))

;; (funcall STORING k (nth (k + START) %eval-values)) for the first COUNT places.
(defun %eval-indexed-stores (count start storing)
  (let ((stores nil) (k 0))
    (while (< k count)
      (setq stores
       (cons (funcall storing k (list 'nth (+ k start) '%eval-values)) stores))
      (setq k (+ k 1)))
    (reverse stores)))

(defun %eval-row-rotatef (args env)
  (%eval-update-places args
                       (lambda (reads storing)
                         (if reads
                             `(let ((%eval-values (list ,@reads)))
                                ,@(%eval-indexed-stores (- (length reads) 1) 1
                                                        storing)
                                ,(funcall storing (- (length reads) 1)
                                          '(nth 0 %eval-values))
                                nil)
                             nil)) env))

(defun %eval-row-shiftf (args env)
  (%eval-update-places (butlast args)
                       (lambda (reads storing)
                         `(let ((%eval-values
                                 (list ,@reads ,(car (last args)))))
                            ,@(%eval-indexed-stores (length reads) 1 storing)
                            (car %eval-values))) env))

;; ---- definitions ----

(defun %eval-row-defvar (args env)
  `(%eval-define ',(car args) ,(if (cdr args) `(lambda () ,(cadr args)) nil) nil
                 t))

(defun %eval-row-defparameter (args env)
  `(%eval-define ',(car args) (lambda () ,(cadr args)) t t))

(defun %eval-row-defconstant (args env)
  `(%eval-define ',(car args) (lambda () ,(cadr args)) nil nil))

;; A proclamation run at run time: a special one makes its names special for every
;; binding _eval makes after it (CLHS declaim, 3.3.4); no other one changes what
;; _eval does.
(defun %eval-row-declaim (args env) `(%eval-proclaim-specials ',args))

(defun %eval-proclaim-specials (specifiers)
  (dolist (specifier specifiers)
    (if (and (consp specifier) (eq (car specifier) 'special))
        (dolist (name (cdr specifier)) (%eval-define name nil nil t))))
  nil)

;; A package made at run time, and one made current: %defpackage-run and
;; %in-package-run (LispPreludeLibrary) on the run-time package table. Each row judges
;; its own arguments, in a program that judges no other form's too.
(defun %eval-row-defpackage (args env) `(%defpackage-run ',args))

(defun %eval-row-in-package (args env)
  (if (eql (length args) 1)
      `(%in-package-run ',(car args))
      (%eval-miscounted '(in-package) "" 1 (length args))))

(defun %eval-define (name thunk always special)
  (if (and special (not (member name %eval-specials%)))
      (setq %eval-specials% (cons name %eval-specials%)))
  (if (and thunk (or always (not (boundp name)))) (set name (funcall thunk)))
  name)

(defun %eval-special-p (name declared)
  (or (member name declared) (member name %eval-specials%)
      (%eval-compiled-special-p name)))

;; The names the declarations at the head of BODY make special.
(defun %eval-declared-specials (body)
  (let ((names nil))
    (dolist (specifier (%eval-soft-declarations body))
      (if (and (consp specifier) (eq (car specifier) 'special))
          (setq names (append (cdr specifier) names))))
    names))

;; Those declarations' specifiers. A row wraps the body of its form in one of these
;; forms, which hold a declaration in no form of a program.
(defun %eval-soft-declarations (body)
  (let ((form (if (consp body) (car body) nil)))
    (cond ((stringp form) (%eval-soft-declarations (cdr body)))
          ((atom form) nil)
          ((eq (car form) 'declare)
           (append (cdr form) (%eval-soft-declarations (cdr body))))
          ((member (car form)
                   '(progn
                      while
                      tagbody
                      block
                      prog1
                      unwind-protect))
           (append (%eval-soft-declarations (cdr form))
                   (%eval-soft-declarations (cddr form))))
          (t nil))))

;; What _eval's let evaluates instead when a name it binds is special or its body
;; declares one so: the variable is bound by name, as progv does, and every other name
;; lexically. Nil for any other let. A special name's lexical binding is the mark
;; :%eval-special, which ends _eval's search for the variable: an outer lexical binding
;; of the name is not seen. The inits run first, in order, in the environment the let
;; stands in. The declarations are done with, so the thunk's body hides them.
(defun %eval-special-let (args)
  (let ((declared (%eval-declared-specials (cdr args)))
        (names nil)
        (vals nil)
        (lexical nil)
        (inits nil)
        (k 0))
    ;; A binding list that is none is the let arm's to report.
    (do ((forms (car args) (cdr forms)))
        ((not (consp forms)))
      (let* ((binding (%eval-binding (car forms)))
             (name (car binding))
             (value (list 'nth k '%eval-inits)))
        (setq inits (cons (cadr binding) inits))
        (cond ((eq (cadr binding) :%eval-special)
               (setq declared (remove name declared)))
              ((%eval-special-p name declared)
               (setq names (cons name names))
               (setq vals (cons value vals)))
              (t (setq lexical (cons (list name value) lexical))))
        (setq k (+ k 1))))
    (if (or names declared)
        `(let ((%eval-inits (list ,@(reverse inits))))
           (let ,(append
                  (mapcar
                   (lambda (name) (list name :%eval-special))
                   (append names declared))
                  lexical)
             (%eval-progv ',names (list ,@vals)
                          (lambda () (cond (t ,@(cdr args)))))))
        nil)))

;; What _eval's lambda closes over: DEFINITION, a let around its body binding each
;; special parameter again where it has one or the body declares a name special.
(defun %eval-special-lambda (definition)
  (let* ((body (cdr definition))
         (declared (%eval-declared-specials body))
         (bindings nil))
    (dolist (name (car definition))
      (if (%eval-special-p name declared)
          (setq bindings (cons (list name name) bindings))))
    (if (or bindings declared)
        `(,(car definition) (let ,bindings ,@body))
        definition)))

;; The rows that stand in for those of the same names where a name can be special
;; (EvalMacroRows). A let* binds one name after another, so the declaration of each goes
;; along with it.
(defun %eval-scoped-let* (args env)
  (let ((bindings (car args)) (body (cdr args)))
    (if (cdr bindings)
        (let ((name (car (%eval-binding (car bindings)))))
          `(let (,(car bindings))
             ,@(if (member name (%eval-declared-specials body))
                   `((declare (special ,name)))
                   nil)
             (let* ,(cdr bindings) ,@body)))
        (cons 'let args))))

(defun %eval-scoped-locally (args env) (cons 'let (cons nil args)))

;; A name that is a constant or special variable, or that the body declares special, has
;; no symbol macro: a program-error (CLHS symbol-macrolet).
(defun %eval-scoped-symbol-macrolet (args env)
  (let ((declared (%eval-declared-specials (cdr args))))
    (dolist (binding (car args))
      (let ((name (car binding)))
        (if (or (not (%eval-variable-p name)) (%eval-special-p name declared))
            (%program-error
             (format nil "No symbol macro can be the special or constant ~S"
                     name)))))
    (%eval-row-symbol-macrolet args env)))

;; The variable of a dolist's result form is bound as that of its body.
(defun %eval-scoped-dolist (args env)
  (let ((spec (car args)))
    (%eval-row-dolist (cons (list (car spec) (cadr spec)
                                  `(progn
                                     (declare
                                      ,@(%eval-soft-declarations (cdr args)))
                                     ,(caddr spec))) (cdr args)) env)))

;; ---- multiple values ----

(defun %eval-values-of (thunk) (multiple-value-list (funcall thunk)))

(defun %eval-values-form (form) `(%eval-values-of (lambda () ,form)))

(defun %eval-nth-bindings (names k)
  (if names
      (cons (list (car names) (list 'nth k '%eval-values))
            (%eval-nth-bindings (cdr names) (+ k 1)))
      nil))

(defun %eval-row-multiple-value-list (args env) (%eval-values-form (car args)))

(defun %eval-row-multiple-value-bind (args env)
  `(let ((%eval-values ,(%eval-values-form (cadr args))))
     (let ,(%eval-nth-bindings (car args) 0) ,@(cddr args))))

(defun %eval-row-multiple-value-setq (args env)
  (%eval-where :assigns-places (if (car args)
                                   `(values
                                     (setf (values ,@(car args)) ,(cadr args)))
                                   `(values ,(cadr args)))
               `(let ((%eval-values ,(%eval-values-form (cadr args))))
                  ,@(%eval-parallel-places (car args) 0)
                  (car %eval-values))))

(defun %eval-row-multiple-value-call (args env)
  `(apply ,(car args) (append ,@(mapcar #'%eval-values-form (cdr args)))))

;; The row that stands in for it where a form can be the call macroexpand-1 makes of a
;; multiple-value-bind (EvalMacroRows): _eval's lambda would bind its lambda-list
;; keywords as variables.
(defun %eval-expanded-multiple-value-call (args env)
  (let* ((callee (car args))
         (definition (if (consp callee) (cadr callee)))
         (names (if (consp definition) (cadr definition))))
    (if (and (consp names) (eq (car (last names)) '%ignored-values))
        `(multiple-value-bind ,(ldiff (cdr names) (member '&rest names))
             ,(cadr args)
           ,@(cddr definition))
        (%eval-row-multiple-value-call args env))))

(defun %eval-row-multiple-value-prog1 (args env)
  `(let ((%eval-values ,(%eval-values-form (car args))))
     ,@(cdr args)
     (values-list %eval-values)))

(defun %eval-row-nth-value (args env)
  `(nth ,(car args) ,(%eval-values-form (cadr args))))

;; ---- destructuring-bind ----

(defun %eval-row-destructuring-bind (args env)
  `(let* ((%eval-cursors (list ,(cadr args)))
          ,@(%eval-destructure-list (car args)))
     ,@(cddr args)))

;; The let* bindings of a destructuring lambda list. %eval-cursors is a stack of the
;; lists being walked, its head the current one: each binding rebinds it to advance.
(defun %eval-destructure-list (lambda-list)
  (if (and (consp lambda-list) (eq (car lambda-list) '&whole))
      (append
       (%eval-destructure-parameter (cadr lambda-list) '(car %eval-cursors))
       (%eval-destructure-list (cddr lambda-list)))
      (%eval-destructure lambda-list
                         :required (%eval-required-count lambda-list)
                         (%eval-positional-count lambda-list) 0)))

;; A parameter bound to VALUE. A nested list pushes it and pops it when its own parameters
;; are done.
(defun %eval-destructure-parameter (parameter value)
  (if (listp parameter)
      (append `((%eval-cursors (cons ,value %eval-cursors)))
              (%eval-destructure-list parameter)
              '((%eval-cursors (cdr %eval-cursors))))
      `((,parameter ,value))))

;; The parameters before the first lambda-list keyword.
(defun %eval-required-count (lambda-list)
  (if (and (consp lambda-list)
           (not
            (member (car lambda-list)
                    '(&optional &rest &body &key &aux &allow-other-keys))))
      (+ 1 (%eval-required-count (cdr lambda-list)))
      0))

;; The required and optional parameters.
(defun %eval-positional-count (lambda-list)
  (if (and (consp lambda-list)
           (not
            (member (car lambda-list)
                    '(&rest &body &key &aux &allow-other-keys))))
      (+ (if (eq (car lambda-list) '&optional) 0 1)
         (%eval-positional-count (cdr lambda-list)))
      0))

;; The rest of a lambda list from a parameter on. MIN and MAX are its counts and K the
;; parameters walked so far, what a wrong count reports.
(defun %eval-destructure (rest mode min max k)
  (cond ((null rest)
         (if (or (eq mode :required) (eq mode :optional))
             `((%eval-ignored (%eval-no-more (car %eval-cursors) ,max ,k)))
             nil))
        ((symbolp rest) `((,rest (car %eval-cursors))))
        ((eq (car rest) '&optional)
         (%eval-destructure (cdr rest) :optional min max k))
        ((or (eq (car rest) '&rest) (eq (car rest) '&body))
         (append (%eval-destructure-parameter (cadr rest) '(car %eval-cursors))
                 (%eval-destructure (cddr rest) :rested min max k)))
        ((or (eq (car rest) '&key) (eq (car rest) '&allow-other-keys))
         (%eval-destructure (cdr rest) :key min max k))
        ((eq (car rest) '&aux) (mapcar #'%eval-binding (cdr rest)))
        ((eq mode :required)
         (append (%eval-destructure-parameter (car rest)
                  `(%eval-required (car %eval-cursors) ,min ,k))
                 (list (%eval-advance))
                 (%eval-destructure (cdr rest) mode min max (+ k 1))))
        ((eq mode :optional)
         (append (%eval-destructure-optional (car rest))
                 (%eval-destructure (cdr rest) mode min max (+ k 1))))
        ((eq mode :key)
         (cons (%eval-destructure-key (car rest))
               (%eval-destructure (cdr rest) mode min max k)))
        (t (%eval-destructure (cdr rest) mode min max k))))

(defun %eval-advance ()
  '(%eval-cursors (cons (cdr (car %eval-cursors)) (cdr %eval-cursors))))

(defun %eval-destructure-optional (parameter)
  (let ((name (if (consp parameter) (car parameter) parameter))
        (default (if (consp parameter) (cadr parameter) nil))
        (supplied (if (consp parameter) (caddr parameter) nil)))
    (append (if supplied `((,supplied (if (car %eval-cursors) t nil))) nil)
            (if name
                (%eval-destructure-parameter name
                 `(if (car %eval-cursors) (car (car %eval-cursors)) ,default))
                nil) (list (%eval-advance)))))

(defun %eval-destructure-key (parameter)
  (let* ((spec (if (consp parameter) (car parameter) parameter))
         (name (if (consp spec) (cadr spec) spec))
         (key (if (consp spec) (car spec) spec))
         (default (if (consp parameter) (cadr parameter) nil)))
    `(,name
      (%eval-key-value (car %eval-cursors) ,(symbol-name key)
                       (lambda () ,default)))))

(defun %eval-key-value (plist name default)
  (let ((tail plist))
    (while (and tail
                (not
                 (and (symbolp (car tail))
                      (string= (symbol-name (car tail)) name))))
      (setq tail (cddr tail)))
    (if tail (cadr tail) (funcall default))))

;; What is left where a parameter is due: nothing is a wrong count, and anything but a
;; list is car's type-error, as the compiled destructuring signals it.
(defun %eval-required (cursor min k)
  (if cursor (car cursor) (%eval-wrong-count "least" min k)))

;; What is left past the last parameter counts by its conses: a value that is no list
;; where the lambda list has an empty one is none.
(defun %eval-no-more (cursor max k)
  (if cursor
      (%eval-wrong-count "most" max (+ k (if (listp cursor) (length cursor) 0)))
      nil))

(defun %eval-wrong-count (bound limit got)
  (%program-error
   (format nil "Function expects at ~A ~A argument~A, got ~A" bound limit
           (if (= limit 1) "" "s") got)))

;; ---- local functions ----

;; The local functions a form sees, the alist _eval's operator lookup reads.
(defun %eval-functions-of (env)
  (let ((binding (assoc '%eval-functions env))) (if binding (cdr binding) nil)))

(defun %eval-local-function (definition)
  `(lambda ,(cadr definition)
     ,(%eval-soft-block (car definition) (cons 'progn (cddr definition))
                        (cddr definition))))

;; The lambda expression of a defun whose body can leave its block.
(defun %eval-defun-lambda (definition)
  (let ((name (car definition)))
    (%eval-local-function
     (cons (if (consp name) (cadr name) name) (cdr definition)))))

;; The key a local function or macro has in its alist. _eval's lookup compares symbols,
;; and nil, which names one as any symbol does, is none to it. A (setf NAME) function is
;; keyed by %setf-NAME, the symbol an eval'd defun binds it to, which a store and
;; #'(setf NAME) ask by name.
(defun %eval-local-key (name)
  (cond ((null name) '%eval-nil)
        ((consp name) (%setf-function-symbol (%eval-local-key (cadr name))))
        (t name)))

;; A local function hides a local macro of its name; _eval asks for the macro first.
(defun %eval-unshadowed-macros (definitions env)
  (let ((binding (assoc '%eval-macros env)))
    (if binding
        `((%eval-macros
           ',(remove-if (lambda (entry)
                          (member (car entry)
                                  (mapcar (lambda (definition)
                                            (%eval-local-key (car definition)))
                                          definitions))) (cdr binding))))
        nil)))

(defun %eval-row-flet (args env)
  `(let ((%eval-functions
          (append (list
                   ,@(mapcar (lambda (definition)
                               `(cons ',(%eval-local-key (car definition))
                                      ,(%eval-local-function definition)))
                             (car args))) ',(%eval-functions-of env)))
         ,@(%eval-unshadowed-macros (car args) env))
     ,@(cdr args)))

(defun %eval-row-labels (args env)
  `(let ((%eval-functions
          (append ',(mapcar (lambda (definition)
                              (cons (%eval-local-key (car definition)) nil))
                            (car args)) ',(%eval-functions-of env)))
         ,@(%eval-unshadowed-macros (car args) env))
     (%eval-bind-functions %eval-functions
                           (list ,@(mapcar #'%eval-local-function (car args))))
     ,@(cdr args)))

;; Each cell of the alist's head takes its function: the closures, built under the alist
;; itself, see one another through it.
(defun %eval-bind-functions (cells functions)
  (if functions
      (progn
        (rplacd (car cells) (car functions))
        (%eval-bind-functions (cdr cells) (cdr functions)))
      nil))

;; ---- macros bound by a form ----

;; The alist _eval's operator path reads before the local functions: (name . expander), an
;; expander taking the whole form. Its body runs where the macrolet stands.
(defun %eval-row-macrolet (args env)
  `(let ((%eval-macros
          (append (list
                   ,@(mapcar (lambda (definition)
                               `(cons ',(%eval-local-key (car definition))
                                      ,(%eval-macro-function definition)))
                             (car args))) ',(cdr (assoc '%eval-macros env)))))
     ,@(cdr args)))

(defun %eval-macro-function (definition)
  (let* ((lambda-list (cadr definition))
         (whole (eq (car lambda-list) '&whole))
         (parameters (if whole (cddr lambda-list) lambda-list))
         (body (cddr definition)))
    `(lambda (%eval-macro-form)
       (let* ((%eval-cursors nil)
              ,@(if
                 whole
                 (%eval-destructure-parameter (cadr lambda-list)
                                              '%eval-macro-form)
                 nil)
              ,@(%eval-macro-environment parameters))
         (destructuring-bind ,(%eval-macro-parameters parameters)
             (cdr %eval-macro-form)
           ,(%eval-soft-block (car definition) (cons 'progn body) body))))))

;; &environment is an empty environment: what a form reads of one, it reads from env.
(defun %eval-macro-environment (parameters)
  (cond ((atom parameters) nil)
   ((eq (car parameters) '&environment) (list (list (cadr parameters) nil)))
   (t (%eval-macro-environment (cdr parameters)))))

(defun %eval-macro-parameters (parameters)
  (cond ((atom parameters) parameters)
        ((eq (car parameters) '&environment) (cddr parameters))
        (t (cons (car parameters) (%eval-macro-parameters (cdr parameters))))))

;; ---- macros defined at run time ----

;; What FORM expands to through a macro function written when the program ran, FORM itself
;; where OP names none: _eval asks before it looks for a global function.
(defun %eval-run-time-macro (op form env)
  (let ((written (cdr (assoc op %macro-function-writes%))))
    (if written (funcall written form env) form)))

(defun %eval-row-defmacro (args env)
  `(%eval-define-macro ',(car args)
                       ,(%eval-global-macro-function (car args) (cdr args))))

(defun %eval-define-macro (name function)
  (if (eq (symbol-package name) (find-package "COMMON-LISP"))
      (error "DEFMACRO cannot redefine the standard operator ~A" name))
  (%set-macro-function name function)
  name)

;; A macrolet's expander under the two parameters of a macro function (CLHS 3.1.2.1.2.2),
;; an &environment the second one.
(defun %eval-global-macro-function (name definition)
  (let* ((lambda-list (car definition))
         (environment (%eval-macro-environment lambda-list)))
    `(lambda (%eval-macro-form %eval-macro-env)
       (let ,(if environment `((,(car (car environment)) %eval-macro-env)) nil)
         ,(caddr
           (%eval-macro-function
            (cons name
             (cons (%eval-macro-parameters lambda-list) (cdr definition)))))))))

(defun %eval-row-define-modify-macro (args env)
  `(defmacro ,(car args) (%eval-modified ,@(cadr args))
     ,(%eval-modify-call (caddr args) (cadr args))))

;; The form building (%modify place 'FUNCTION argument...): every parameter by position,
;; the ones a &rest takes behind them.
(defun %eval-modify-call (function lambda-list)
  (let ((names nil) (rested nil))
    (dolist (parameter lambda-list)
      (cond ((or (eq parameter '&rest) (eq parameter '&body)) (setq rested t))
            ((not (eq parameter '&optional))
             (setq names
              (cons (if (consp parameter) (car parameter) parameter) names)))))
    (if rested
        `(list* '%modify %eval-modified '',function ,@(reverse names))
        `(list '%modify %eval-modified '',function ,@(reverse names)))))

(defun %eval-row-define-compiler-macro (args env)
  (let ((name (car args)))
    `(%eval-define-compiler-macro ',name
                                  ,(%eval-global-macro-function
                                    (if (consp name) (cadr name) name)
                                    (cdr args)))))

(defun %eval-define-compiler-macro (name function)
  (%set-compiler-macro-function name function)
  name)

;; ---- places that are macro calls ----

;; The form storing VALUE in PLACE where a macro heads it, nil where none does: its
;; expansion is the place (CLHS 5.1.2.7). The consp makes the eq one of two conses.
(defun %eval-macro-place (place value env)
  (let ((expansion (%eval-expand-once place env)))
    (if (and (consp expansion) (eq expansion place))
        nil
        `(setf ,expansion ',value))))

;; What one macroexpansion makes of FORM where it stands, FORM itself for no macro: a
;; macro the environment binds, a function it binds shadowing a global one.
(defun %eval-expand-once (form env)
  (if (and (consp form) (symbolp (car form)))
      (let ((local
             (assoc (%eval-local-key (car form))
                    (cdr (assoc '%eval-macros env)))))
        (cond (local (funcall (cdr local) form))
         ((assoc (%eval-local-key (car form)) (%eval-functions-of env)) form)
         (t (%eval-global-expansion (car form) form env))))
      form))

(defun %eval-expand-places (forms env)
  (mapcar (lambda (form) (%eval-expand-place form env)) forms))

(defun %eval-expand-pairs (pairs env)
  (if pairs
      (list* (%eval-expand-place (car pairs) env) (cadr pairs)
             (%eval-expand-pairs (cddr pairs) env))
      nil))

(defun %eval-expand-place (form env)
  (let ((expansion (%eval-expand-once form env)))
    (if (or (atom expansion) (eq expansion form))
        expansion
        (%eval-expand-place expansion env))))

;; The places of an updating operator with each symbol macro expanded to its
;; expansion, and a macro place a symbol macro expands to expanded in turn.
(defun %eval-expand-place-sm (form env)
  (let ((expanded (%eval-symbol-macro-place form env)))
    (if (consp expanded)
        (let ((macro (%eval-expand-place expanded env)))
          (if (eq macro expanded) expanded (%eval-expand-place-sm macro env)))
        expanded)))

(defun %eval-expand-places-sm (forms env)
  (mapcar (lambda (form) (%eval-expand-place-sm form env)) forms))

;; ---- setf expanders defined at run time ----

;; (name . function) of each, the function taking a place and an environment and
;; answering its five values (CLHS 5.1.2.9: temporaries, value forms, store variables,
;; store form, access form), as define-setf-expander's body does.
(defvar %eval-setf-expanders% nil)

(defun %eval-define-setf-expander (name function)
  (setq %eval-setf-expanders% (cons (cons name function) %eval-setf-expanders%))
  name)

(defun %eval-row-defsetf (args env)
  `(%eval-define-setf-expander ',(car args)
                               ,(if (listp (cadr args))
                                    `(%eval-long-expander ',(car args)
                                      ',(caddr args)
                                      (lambda (%eval-temporaries %eval-stores)
                                        (let ,(%eval-macro-environment
                                               (cadr args))
                                          (destructuring-bind ,(%eval-macro-parameters
                                                                (cadr args))
                                              %eval-temporaries
                                            (destructuring-bind ,(caddr args)
                                                %eval-stores
                                              ,(%eval-soft-block (car args)
                                                (cons 'progn (cdddr args))
                                                (cdddr args)))))))
                                    `(%eval-short-expander ',(car args)
                                                           ',(cadr args)))))

(defun %eval-row-define-setf-expander (args env)
  `(%eval-define-setf-expander ',(car args)
    ,(%eval-global-macro-function (car args) (cdr args))))

(defun %eval-short-expander (access update)
  (lambda (place env)
    (let ((temporaries (mapcar #'%eval-temporary (cdr place))) (store (gensym)))
      (values temporaries (cdr place) (list store)
              `(,update ,@temporaries ,store) `(,access ,@temporaries)))))

(defun %eval-long-expander (access names body)
  (lambda (place env)
    (let ((temporaries (mapcar #'%eval-temporary (cdr place)))
          (stores (mapcar #'%eval-temporary names)))
      (values temporaries (cdr place) stores (funcall body temporaries stores)
              `(,access ,@temporaries)))))

;; A keyword among the arguments stands for itself: a &key parameter is found by it.
(defun %eval-temporary (form) (if (keywordp form) form (gensym)))

(defun %eval-temporary-bindings (temporaries forms)
  (cond ((null temporaries) nil)
        ((keywordp (car temporaries))
         (%eval-temporary-bindings (cdr temporaries) (cdr forms)))
        (t (cons (list (car temporaries) (car forms))
                 (%eval-temporary-bindings (cdr temporaries) (cdr forms))))))

;; A function or a macro ENV binds shadows the global accessor's.
(defun %eval-setf-expander (place env)
  (and (consp place)
   (null (assoc (%eval-local-key (car place)) (%eval-functions-of env)))
   (null (assoc (%eval-local-key (car place)) (cdr (assoc '%eval-macros env))))
   (cdr (assoc (car place) %eval-setf-expanders%))))

;; ---- a place through a setf expander or another place ----

;; (%eval-where FLAG THEN ELSE) is THEN in a program whose forms need what FLAG names, and
;; ELSE in any other (EvalMacroRows.Table).

;; The place FORM stands for (CLHS 5.1.2.7): what a symbol macro or a macro call is, and so
;; each place a store into it goes back through. What a setf expander defines is a place as
;; it stands, a macro of the name or not.
(defun %eval-expand-place-through (form env)
  (let ((place
         (%eval-where :symbol-macros (%eval-symbol-macro-place form env) form)))
    (if (or (atom place)
            (%eval-where :expanders (%eval-setf-expander place env) nil))
        place
        (let ((expansion (%eval-expand-once place env)))
          (if (and (consp expansion) (eq expansion place))
              (%eval-soft-expand-inner place env)
              (%eval-expand-place-through expansion env))))))

(defun %eval-expand-places-through (forms env)
  (mapcar (lambda (form) (%eval-expand-place-through form env)) forms))

;; The PAIRS of a setf with their places expanded, PAIRS where that changes none.
(defun %eval-expand-pairs-through (pairs env)
  (if pairs
      (%eval-recons pairs (%eval-expand-place-through (car pairs) env)
                    (%eval-recons (cdr pairs) (cadr pairs)
                     (%eval-expand-pairs-through (cddr pairs) env)))
      nil))

(defun %eval-recons (cell head tail)
  (if (and (eq head (car cell)) (eq tail (cdr cell))) cell (cons head tail)))

;; The places a store into PLACE goes back through.
(defun %eval-soft-inner-places (place)
  (let ((op (car place)))
    (cond ((eq op 'getf) (list (cadr place)))
          ((member op '(ldb mask-field)) (list (caddr place)))
          ((eq op 'values) (cdr place))
          (t nil))))

(defun %eval-soft-expand-inner (place env)
  (if (%eval-soft-inner-places place)
      (%eval-expand-inner place (if (member (car place) '(ldb mask-field)) 2 1)
                          (if (eq (car place) 'values) -1 1) env)
      place))

;; LIST with the LEFT elements behind the first K expanded, each of them for a negative
;; LEFT, LIST where that changes none.
(defun %eval-expand-inner (list k left env)
  (cond ((> k 0)
         (%eval-recons list (car list)
                       (%eval-expand-inner (cdr list) (- k 1) left env)))
        ((or (null list) (eql left 0)) list)
        (t (%eval-recons list (%eval-expand-place-through (car list) env)
                         (%eval-expand-inner (cdr list) 0 (- left 1) env)))))

;; What a setf of PAIRS evaluates where _store does not store them as they stand, nil where
;; it does.
(defun %eval-stores-through (pairs env)
  (let ((places
         (%eval-where :expands (%eval-expand-pairs-through pairs env) pairs)))
    (or (%eval-where :expanders (if (%eval-written-places-p places env)
                                    (cons 'progn
                                          (%eval-written-stores places env))
                                    nil) nil)
        (%eval-where :values (%eval-values-stores places) nil)
        (%eval-ordered-pairs places)
        (if (eq places pairs) nil (cons 'setf places)))))

(defun %eval-written-places-p (pairs env)
  (and pairs
       (or (%eval-written-place-p (car pairs) env)
           (%eval-written-places-p (cddr pairs) env))))

;; Whether an expander defines PLACE or one it goes back through.
(defun %eval-written-place-p (place env)
  (and (consp place)
       (or (%eval-setf-expander place env)
           (some (lambda (inner) (%eval-written-place-p inner env))
                 (%eval-soft-inner-places place)))))

(defun %eval-written-stores (pairs env)
  (if pairs
      (cons (%eval-written-update-place (car pairs)
             (lambda (access storing) (funcall storing (cadr pairs))) env)
            (%eval-written-stores (cddr pairs) env))
      nil))

;; The five values of PLACE (CLHS 5.1.2): those its expander answers, those of a place that
;; goes back through another around the other's, or a temporary an argument.
(defun %eval-place-values (place env)
  (let ((expander (%eval-setf-expander place env)) (store (gensym)))
    (cond
     ((atom place) (values nil nil (list store) (list 'setq place store) place))
     (expander (funcall expander place env))
     ((%eval-where :getf (eq (car place) 'getf) nil)
      (let ((keys (mapcar #'%eval-temporary (cddr place))))
        (multiple-value-bind (temporaries forms stores inner access)
            (%eval-place-values (cadr place) env)
          (values (append temporaries keys) (append forms (cddr place))
                  (list store)
                  (%eval-store-inner stores inner
                   (list '%eval-plist-with access (car keys) store) store)
                  `(getf ,access ,@keys)))))
     ((%eval-where :bytes (member (car place) '(ldb mask-field)) nil)
      (let ((spec (gensym)))
        (multiple-value-bind (temporaries forms stores inner access)
            (%eval-place-values (caddr place) env)
          (values (cons spec temporaries) (cons (cadr place) forms) (list store)
                  (%eval-store-inner stores inner
                                     (list (if (eq (car place) 'ldb)
                                               'dpb
                                               'deposit-field) store spec
                                           access) store)
                  (list (car place) spec access)))))
     ((%eval-where :values (eq (car place) 'values) nil)
      (%eval-each-place-values (cdr place) env))
     (t (%eval-argument-values place store)))))

;; The store form of a place inside another, whose own is INNER: VALUE goes into the first
;; of the STORES of the inner one.
(defun %eval-store-inner (stores inner value store)
  `(let ((,(car stores) ,value))
     ,inner
     ,store))

(defun %eval-argument-values (place store)
  (let* ((forms
          (%eval-where
           :apply (if (eq (car place) 'apply) (cddr place) (cdr place))
           (cdr place)))
         (temporaries (mapcar #'%eval-temporary forms))
         (access (append (ldiff place forms) temporaries)))
    (values temporaries forms (list store) (list 'setf access store) access)))

;; The values of a (values PLACE...): one store variable a place, any other of its own nil.
(defun %eval-each-place-values (places env)
  (if places
      (multiple-value-bind (temporaries forms stores store access)
          (%eval-place-values (car places) env)
        (multiple-value-bind (temporaries-behind forms-behind stores-behind
                                                 store-behind access-behind)
            (%eval-each-place-values (cdr places) env)
          (values (append temporaries (cdr stores) temporaries-behind)
                  (append forms (mapcar (lambda (store) nil) (cdr stores))
                          forms-behind) (cons (car stores) stores-behind)
                  `(values ,store ,@(cdr store-behind))
                  `(values ,access ,@(cdr access-behind)))))
      (values nil nil nil (list 'values) (list 'values))))

;; What get-setf-expansion answers a form's expander (LispPreludeLibrary).
(defun %eval-setf-expansion (place env)
  (%eval-place-values
   (%eval-where :expands (%eval-expand-place-through place env) place) env))

(defun %eval-written-update-place (place build env)
  (multiple-value-bind (temporaries forms stores store access)
      (%eval-place-values place env)
    `(let* ,(%eval-temporary-bindings temporaries forms)
       ,(funcall build access
         (lambda (value) `(multiple-value-bind ,stores ,value ,store))))))

(defun %eval-written-update-places (places build env)
  (let ((bindings nil) (reads nil) (writes nil))
    (dolist (place places)
      (multiple-value-bind (temporaries forms stores store access)
          (%eval-place-values place env)
        (setq bindings
              (append bindings (%eval-temporary-bindings temporaries forms)))
        (setq reads (cons access reads))
        (setq writes (cons (list stores store) writes))))
    (setq writes (reverse writes))
    `(let* ,bindings
       ,(funcall build (reverse reads)
                 (lambda (k value)
                   (let ((storing (nth k writes)))
                     `(multiple-value-bind ,(car storing) ,value
                        ,(cadr storing))))))))

(defun %eval-written-psetf (args env)
  `(progn
     ,(%eval-written-parallel args env nil)
     nil))

;; Each value stands behind the arguments of its place, the STORES behind every value.
(defun %eval-written-parallel (pairs env stores)
  (if pairs
      (multiple-value-bind (temporaries forms names store)
          (%eval-place-values (car pairs) env)
        `(let* ,(%eval-temporary-bindings temporaries forms)
           (multiple-value-bind ,names ,(cadr pairs)
             ,(%eval-written-parallel (cddr pairs) env (cons store stores)))))
      (cons 'progn (reverse stores))))

;; A symbol macro is an ordinary binding whose value carries the mark: a let of its name
;; shadows it as any variable, and _eval and _store act on the expansion where they find
;; one.
(defun %eval-row-symbol-macrolet (args env)
  `(let ,(mapcar
          (lambda
           (binding)
           (list (car binding)
                 (list 'quote (cons '%eval-symbol-macro (cadr binding)))))
          (car args))
     ,@(cdr args)))

;; The alist of the global symbol macros, read through the mirror where no variable answers a
;; name: _eval and _store run for a global's first mirrored store, before this defvar.
(defvar %eval-symbol-macros% nil)

(defun %eval-row-define-symbol-macro (args env)
  `(%eval-define-symbol-macro ',(car args) ',(cadr args)))

(defun %eval-define-symbol-macro (name expansion)
  (let ((entry (assoc name %eval-symbol-macros%)))
    (if entry
        (rplacd entry expansion)
        (setq %eval-symbol-macros%
              (cons (cons name expansion) %eval-symbol-macros%)))
    name))

;; The instance a with-slots or with-accessors names, evaluated once. Its variables' forms
;; hold the value, not a variable: another such form inside the body rebinds any name.
(defun %eval-instance-form (args)
  `(let ((%eval-instance ,(cadr args)))
     (%eval-instance-macros ,(car args) ,@(cddr args))))

(defun %eval-row-%eval-instance-macros (args env)
  (let ((instance (list 'quote (cdr (assoc '%eval-instance env)))))
    `(symbol-macrolet ,(mapcar
                        (lambda
                         (binding)
                         (list (car binding)
                               (%eval-instance-read binding instance)))
                        (car args))
       ,@(cdr args))))

;; A binding is (variable slot) or (variable accessor); a slot's list says slot-value.
(defun %eval-instance-read (binding instance)
  (if (cddr binding)
      (list 'slot-value instance (list 'quote (cadr binding)))
      (list (cadr binding) instance)))

;; Naming the place row brings it along, for an assignment of a slot's variable.
(defun %eval-row-with-slots (args env)
  (%eval-instance-form
   (cons (mapcar (lambda (slot)
                   (if (consp slot)
                       (list (car slot) (cadr slot) '%eval-place-slot-value)
                       (list slot slot '%eval-place-slot-value))) (car args))
         (cdr args))))

(defun %eval-row-with-accessors (args env) (%eval-instance-form args))

;; ---- non-local exits ----

;; The enclosing exit point of KIND serving NAME, innermost first: a binding of
;; %eval-exit holds (block (NAME)) or (tagbody TAGS), fresh per evaluation, and its
;; identity is the catch tag.
(defun %eval-find-exit (kind name env)
  (let ((tail env) (found nil))
    (while (and tail (not found))
      (let ((binding (car tail)))
        (if (and (eq (car binding) '%eval-exit) (eq (cadr binding) kind)
                 (member name (caddr binding)))
            (setq found (cdr binding))))
      (setq tail (cdr tail)))
    found))

(defun %eval-row-block (args env)
  `(let ((%eval-exit (list 'block '(,(car args)))))
     (%eval-catch %eval-exit (lambda () ,@(cdr args)))))

(defun %eval-row-return-from (args env)
  (let ((exit (%eval-find-exit 'block (car args) env)))
    (if exit
        (%eval-throw-form (list 'quote exit) (cadr args))
        (error "RETURN-FROM: no enclosing block named ~A" (car args)))))

(defun %eval-row-return (args env) `(return-from nil ,(car args)))

(defun %eval-row-catch (args env)
  `(%eval-catch ,(car args) (lambda () ,@(cdr args))))

(defun %eval-row-throw (args env) (%eval-throw-form (car args) (cadr args)))

;; The tag first; the value's values travel as a list, a call's argument being one value.
(defun %eval-throw-form (tag value)
  `(%eval-throw-values ,tag (multiple-value-list ,value)))

(defun %eval-catch (tag thunk) (catch tag (funcall thunk)))

(defun %eval-throw-values (tag vals) (throw tag (values-list vals)))

(defun %eval-throw (tag value) (throw tag value))

(defun %eval-row-unwind-protect (args env)
  `(%eval-unwind-protect (lambda () ,(car args)) (lambda () ,@(cdr args))))

(defun %eval-unwind-protect (protected cleanup)
  (unwind-protect (funcall protected) (funcall cleanup)))

;; The statements between two tags run as one closure: a go throws its tag to the
;; tagbody's own loop, which resumes at the segment that tag opens.
(defun %eval-row-tagbody (args env)
  `(let ((%eval-exit (list 'tagbody ',(%eval-tags args))))
     (%eval-run-tagbody %eval-exit
                        (list
                         ,@(mapcar (lambda (segment)
                                     `(cons ',(car segment)
                                            (lambda () ,@(cdr segment))))
                                   (%eval-segments args))))))

(defun %eval-tags (statements) (remove-if #'consp statements))

;; ((tag-or-nil statement...) ...), the statements before the first tag first.
(defun %eval-segments (statements)
  (let ((segments nil) (current (list nil)))
    (dolist (statement statements)
      (if (consp statement)
          (setq current (append current (list statement)))
          (progn
            (setq segments (cons current segments))
            (setq current (list statement)))))
    (reverse (cons current segments))))

(defun %eval-run-tagbody (exit segments)
  (let ((cursor segments))
    (while cursor
      (let ((target
             (catch exit
               (funcall (cdr (car cursor)))
               '%eval-fell-through)))
        (setq cursor
              (if (eq target '%eval-fell-through)
                  (cdr cursor)
                  (%eval-segment-of target segments)))))
    nil))

(defun %eval-segment-of (tag segments)
  (if (eql (car (car segments)) tag)
      segments
      (%eval-segment-of tag (cdr segments))))

(defun %eval-row-go (args env)
  (let ((exit (%eval-find-exit 'tagbody (car args) env)))
    (if exit
        `(%eval-throw ',exit ',(car args))
        (error "GO: no enclosing tagbody holds the tag ~A" (car args)))))

(defun %eval-row-prog (args env)
  `(block nil (let ,(car args) (tagbody ,@(cdr args)))))

(defun %eval-row-prog* (args env)
  `(block nil (let* ,(car args) (tagbody ,@(cdr args)))))

;; ---- conditions ----

(defun %eval-row-handler-case (args env)
  (let ((clauses (remove-if #'%eval-no-error-p (cdr args)))
        (no-error (assoc :no-error (cdr args))))
    `(%eval-handler-case (lambda () ,(car args))
                         (list ,@(mapcar #'%eval-handler-clause clauses))
                         ,(if no-error (cons 'lambda (cdr no-error)) nil))))

(defun %eval-no-error-p (clause) (eq (car clause) :no-error))

(defun %eval-handler-clause (clause)
  `(cons ',(car clause)
         (lambda ,(or (cadr clause) '(%eval-condition)) ,@(cddr clause))))

(defun %eval-handler-case (protected clauses no-error)
  (let* ((tag (list nil))
         (hit nil)
         (answers
          (catch tag
            (handler-bind ((condition
                            (lambda (c)
                              (let ((clause (%eval-clause-of c clauses)))
                                (if clause
                                    (progn
                                      (setq hit (cons clause c))
                                      (throw tag nil)))))))
              (multiple-value-list (funcall protected))))))
    (cond (hit (funcall (cdr (car hit)) (cdr hit)))
          (no-error (apply no-error answers))
          (t (values-list answers)))))

(defun %eval-clause-of (condition clauses)
  (cond ((null clauses) nil)
        ((typep condition (car (car clauses))) (car clauses))
        (t (%eval-clause-of condition (cdr clauses)))))

(defun %eval-row-ignore-errors (args env)
  `(handler-case (progn ,@args)
     (error (%eval-condition) (values nil %eval-condition))))

(defun %eval-row-handler-bind (args env)
  `(%eval-handler-bind (list
                        ,@(mapcar (lambda (binding)
                                    `(cons ',(car binding) ,(cadr binding)))
                                  (car args))) (lambda () ,@(cdr args))))

(defun %eval-handler-bind (handlers protected)
  (handler-bind ((condition
                  (lambda (c)
                    (dolist (handler handlers)
                      (if (typep c (car handler)) (funcall (cdr handler) c))))))
    (funcall protected)))

;; ---- restarts ----

;; One cluster of records for the extent of THUNK. A record is what the compile-time
;; expansion pushes, its name computed. The empty restart-bind saves and restores the stack
;; on every exit, and is what brings the restart runtime.
(defun %eval-with-restarts (records thunk)
  (restart-bind ()
    (setq %restart-clusters% (cons records %restart-clusters%))
    (funcall thunk)))

(defun %eval-row-restart-case (args env)
  (if (cdr args)
      `(%eval-restart-case (lambda () ,(%eval-signalled-form (car args)))
                           (list ,@(mapcar #'%eval-restart-clause (cdr args))))
      (car args)))

;; The form of a restart-case, a signal leaving the restarts for its condition.
(defun %eval-signalled-form (form)
  (if (and (consp form) (member (car form) '(error signal warn cerror)))
      `(progn
         (%eval-leave-restarts)
         ,form)
      form))

(defun %eval-leave-restarts ()
  (push (cons %handler-clusters% (car %restart-clusters%))
        %signalled-restarts%))

;; (name function report interactive test), the function over the invocation's arguments.
(defun %eval-restart-clause (clause)
  (let ((rest (cddr clause)) (report nil) (interactive nil) (test nil))
    (while (and (cdr rest) (member (car rest) '(:report :interactive :test)))
      (let ((value (%eval-restart-option (cadr rest))))
        (cond ((eq (car rest) :report) (setq report value))
              ((eq (car rest) :interactive) (setq interactive value))
              (t (setq test value))))
      (setq rest (cddr rest)))
    `(list ',(car clause)
           (lambda (%eval-restart-arguments)
             (let ,(%eval-restart-parameters (cadr clause) 0 nil) ,@rest))
           ,report ,interactive ,test)))

(defun %eval-restart-option (value)
  (if (%eval-variable-p value) (list 'function value) value))

;; Bound by position as the compile-time expansion does: an &optional parameter takes nil
;; when absent, and a &rest one the tail.
(defun %eval-restart-parameters (parameters k rest)
  (cond ((null parameters) nil)
        ((eq (car parameters) '&optional)
         (%eval-restart-parameters (cdr parameters) k rest))
        ((eq (car parameters) '&rest)
         (%eval-restart-parameters (cdr parameters) k t))
        (t (cons (list (if (consp (car parameters))
                           (car (car parameters))
                           (car parameters))
                       (list (if rest 'nthcdr 'nth) k '%eval-restart-arguments))
                 (%eval-restart-parameters (cdr parameters) (if rest k (+ k 1))
                                           rest)))))

(defun %eval-restart-records (clauses tag k)
  (if clauses
      (let ((clause (car clauses)))
        (cons (list '%restart (car clause)
                    (lambda (arguments) (throw tag (cons k arguments)))
                    (nth 2 clause) (nth 3 clause) (nth 4 clause))
              (%eval-restart-records (cdr clauses) tag (+ k 1))))
      nil))

;; A clause body runs after the throw has unwound to this frame, with the stack restored.
(defun %eval-restart-case (protected clauses)
  (let* ((tag (list '%restart))
         (result
          (catch tag
            (cons -1
                  (%eval-with-restarts (%eval-restart-records clauses tag 0)
                   (lambda () (multiple-value-list (funcall protected))))))))
    (if (eql (car result) -1)
        (values-list (cdr result))
        (funcall (cadr (nth (car result) clauses)) (cdr result)))))

(defun %eval-row-restart-bind (args env)
  `(%eval-with-restarts (list ,@(mapcar #'%eval-restart-binding (car args)))
                        (lambda () ,@(cdr args))))

(defun %eval-restart-binding (binding)
  `(list '%restart ',(car binding) (%eval-restart-invoker ,(cadr binding))
         ,(getf (cddr binding) :report-function)
         ,(getf (cddr binding) :interactive-function)
         ,(getf (cddr binding) :test-function)))

(defun %eval-restart-invoker (function)
  (lambda (arguments) (apply function arguments)))

(defun %eval-row-with-condition-restarts (args env)
  `(%eval-with-condition-restarts ,(car args) ,(cadr args)
                                  (lambda () ,@(cddr args))))

(defun %eval-with-condition-restarts (condition restarts thunk)
  (with-condition-restarts condition restarts (funcall thunk)))

(defun %eval-row-with-simple-restart (args env)
  (let* ((spec (car args)) (control (cadr spec)))
    `(restart-case (progn ,@(cdr args))
       (,(car spec) ()
         :report ,(if (or (cddr spec) (not (stringp control)))
                      `(lambda (%eval-stream)
                         (format %eval-stream ,control ,@(cddr spec)))
                      control)
         (values nil t)))))

;; ---- what macroexpand-1 answers for a form a compiler finds by its name ----

;; The form each stands for, as LispMacroExpander.foldNativeExpansion has it. Only the
;; data of a program that expands a literal one spells them.
(defun %eval-row-%handler-case (args env)
  `(handler-case ,(car args) ,@(%eval-walked-clauses (cdr args))))

(defun %eval-row-%restart-case (args env)
  `(restart-case ,(car args) ,@(%eval-walked-clauses (cdr args))))

(defun %eval-row-%handler-bind (args env)
  `(handler-bind ,(%eval-walked-names args) ,(car (last args))))

(defun %eval-row-%restart-bind (args env)
  `(restart-bind ,(%eval-walked-names args) ,(car (last args))))

(defun %eval-row-%setf (args env)
  (let ((parts (reverse args)))
    `(setf (,(cadr (car args)) ,@(cdr (reverse (cdr parts)))) ,(car parts))))

(defun %eval-row-%defun (args env)
  `(defun ,(cadr (car args)) ,@(cdr (cadr (cadr args)))))

(defun %eval-row-%definition (args env) (cadr (car args)))

(defun %eval-row-%check-type (args env)
  `(check-type ,(car args) ,(cadr (cadr args)) ,@(cdddr args)))

(defun %eval-row-%assert (args env)
  `(assert ,(car args) ,(cdr (cadr args)) ,@(cddr args)))

(defun %eval-row-%ccase (args env)
  `(ccase ,(car args) ,@(%eval-walked-keys (cdr args))))

(defun %eval-row-%ctypecase (args env)
  `(ctypecase ,(car args) ,@(%eval-walked-keys (cdr args))))

(defun %eval-walked-keys (args)
  (mapcar (lambda (clause) (cons (car clause) (cddr clause)))
          (%eval-walked-clauses args)))

;; (name form option...) of each 'name form option... of ARGS, an option a keyword and
;; its form.
(defun %eval-walked-names (args)
  (if (cdr args)
      (let ((rest (cddr args)))
        (while (and (cdr rest) (keywordp (car rest))) (setq rest (cddr rest)))
        (cons (cons (cadr (car args)) (ldiff (cdr args) rest))
              (%eval-walked-names rest)))
      nil))

;; (name lambda-list option... body...) of each, whose form is a function form.
(defun %eval-walked-clauses (args)
  (mapcar (lambda (named)
            (let ((function (cdr (cadr (cadr named)))))
              (list* (car named) (car function)
                     (append (cddr named) (cdr function)))))
          (%eval-walked-names args)))

;; ---- what the other answers of macroexpand-1 call ----

;; The implementation's operators the expansions call. A compiler writes the code of one
;; where the call stands, so a function here holds such a call, or a standard function
;; does the same.
(defun %eval-row-%check-list (args env)
  (list
   (if (eq (cadr (cadr args)) 'endp) '%eval-loop-check-list '%eval-check-list)
   (car args)))

(defun %eval-check-list (list) (%check-list list 'pushnew))

(defun %eval-row-%remf-tail (args env) (cons '%eval-remf-tail args))

(defun %eval-remf-tail (plist indicator) (%remf-tail plist indicator))

(defun %eval-row-%make-string-output-stream (args env)
  '(make-string-output-stream))

(defun %eval-row-%string-stream-contents (args env)
  (cons 'get-output-stream-string args))

(defun %eval-row-%make-string-input-stream (args env)
  (cons 'make-string-input-stream args))

;; The one object an expansion makes is the readtable of with-standard-io-syntax.
(defun %eval-row-%obj-new (args env) '(copy-readtable nil))

;; What make-load-form-saving-slots answers is one too. No tag answers its layout at run
;; time: such an object is a copy of one of its tag the operator was handed.
(defvar %eval-saved-layouts% nil)

(defun %eval-saved-layout (object)
  (let ((tag (%obj-tag object)))
    (if (assoc tag %eval-saved-layouts%)
        nil
        (setq %eval-saved-layouts%
              (cons (cons tag object) %eval-saved-layouts%)))))

(defun %eval-saved-%obj-new (args env)
  (list '%eval-saved-object (car args) (cons 'list (cdr args))))

(defun %eval-saved-object (tag values)
  (let ((object (copy-structure (cdr (assoc tag %eval-saved-layouts%)))) (i 0))
    (dolist (value values object)
      (%obj-set object i value)
      (setq i (+ i 1)))))

(defun %eval-saved-or-made-%obj-new (args env)
  (if (eq (cadr (car args)) '%readtable)
      (%eval-row-%obj-new args env)
      (%eval-saved-%obj-new args env)))

;; The message of a wrong count is a call with the counts, any other a string.
(defun %eval-row-%program-error (args env)
  (let ((message (car args)))
    (cond ((not (consp message)) (list '%eval-signal-program-error message))
          ((eq (car message) '%arity-surplus-message)
           (cons '%eval-surplus (cdr message)))
          (t (list* '%eval-wrong-count "least" (cdr message))))))

(defun %eval-surplus (limit counted rest)
  (while (consp rest)
    (setq counted (+ counted 1))
    (setq rest (cdr rest)))
  (%eval-wrong-count "most" limit counted))

(defun %eval-signal-program-error (message) (%program-error message))

;; The report of a check-type.
(defun %eval-row-%pc-without-readably (args env)
  `(%eval-without-readably (lambda () ,(car args))))

(defun %eval-without-readably (thunk) (%pc-without-readably (funcall thunk)))

(defun %eval-row-%string-concat (args env) (cons '%eval-string-concat args))

(defun %eval-string-concat (text more) (%string-concat text more))

(defun %eval-row-%prin1-piece (args env) (cons 'prin1-to-string args))

(defun %eval-row-%princ-piece (args env) (cons 'princ-to-string args))

(defun %eval-row-%text-control (args env) (cons '%eval-text-control args))

(defun %eval-text-control (text) (%text-control text))

;; ---- streams ----

(defun %eval-row-with-open-file (args env)
  (let ((var (car (car args))))
    `(let ((,var (open ,@(cdr (car args)))))
       (unwind-protect (progn ,@(cdr args)) (if ,var (close ,var))))))

(defun %eval-row-with-open-stream (args env)
  (let ((var (car (car args))))
    `(let ((,var ,(cadr (car args))))
       (unwind-protect (progn ,@(cdr args)) (close ,var)))))

(defun %eval-row-with-output-to-string (args env)
  (let ((var (car (car args))) (target (cadr (car args))))
    (if target
        `(let ((,var (make-string-output-stream)))
           (prog1 (progn ,@(cdr args))
             (%eval-extend-string ,target (get-output-stream-string ,var))))
        `(let ((,var (make-string-output-stream)))
           ,@(cdr args)
           (get-output-stream-string ,var)))))

(defun %eval-extend-string (target contents)
  (dotimes (i (length contents)) (vector-push-extend (char contents i) target)))

(defun %eval-row-with-input-from-string (args env)
  (let* ((spec (car args))
         (var (car spec))
         (string (cadr spec))
         (keywords (cddr spec))
         (index (getf keywords :index))
         (start (getf keywords :start))
         (end (getf keywords :end))
         (body (cdr args)))
    (if index
        `(let ((__wifs_string ,string))
           (let ((__wifs_start ,(or start 0)))
             (let ((__wifs_end ,end))
               (let ((,var
                      (make-string-input-stream
                       (subseq __wifs_string __wifs_start __wifs_end))))
                 (%eval-wifs-indexed (lambda () (progn ,@body))
                                     (lambda ()
                                       (setf ,index
                                             (+ __wifs_start
                                                (%eval-wifs-index ,var))))
                                     ,var)))))
        `(let ((,var
                (make-string-input-stream
                 ,(if (or start end)
                      `(subseq ,string ,(or start 0) ,end)
                      string))))
           (unwind-protect (progn ,@body) (close ,var))))))

(defun %eval-row-with-standard-io-syntax (args env)
  `(%eval-with-standard-io-syntax (lambda () ,@args)))

(defun %eval-with-standard-io-syntax (thunk)
  (with-standard-io-syntax (funcall thunk)))

(defun %eval-row-time (args env)
  `(let ((%eval-start (get-internal-real-time)))
     (multiple-value-prog1 ,(car args) (%eval-report-time %eval-start))))

(defun %eval-row-step (args env) (car args))

(defun %eval-report-time (start)
  (princ "; Elapsed real time: " *trace-output*)
  (princ (- (get-internal-real-time) start) *trace-output*)
  (princ " ms" *trace-output*)
  (terpri *trace-output*))

(defun %eval-row-with-hash-table-iterator (args env)
  `(let ((%eval-entries (%eval-hash-entries ,(cadr (car args)))))
     (flet ((,(car (car args)) ()
              (if %eval-entries
                  (let ((%eval-entry (car %eval-entries)))
                    (setq %eval-entries (cdr %eval-entries))
                    (values t (car %eval-entry) (cdr %eval-entry)))
                  nil)))
       ,@(cdr args))))

(defun %eval-hash-entries (table)
  (let ((entries nil))
    (maphash (lambda (key value) (setq entries (cons (cons key value) entries)))
             table)
    entries))

;; The symbols of a package, walked as a list so a form's return and its result take the
;; dolist path.
(defun %eval-row-do-symbols (args env)
  `(dolist (,(car (car args)) (%eval-symbols-of ,(cadr (car args)))
            ,(caddr (car args)))
     ,@(cdr args)))

(defun %eval-symbols-of (package)
  (let ((symbols nil))
    (do-symbols (symbol (or package *package*))
      (setq symbols (cons symbol symbols)))
    symbols))

(defun %eval-row-do-external-symbols (args env)
  `(dolist (,(car (car args)) (%eval-external-symbols-of ,(cadr (car args)))
            ,(caddr (car args)))
     ,@(cdr args)))

(defun %eval-external-symbols-of (package)
  (let ((symbols nil))
    (do-external-symbols (symbol (or package *package*))
      (setq symbols (cons symbol symbols)))
    symbols))

(defun %eval-row-do-all-symbols (args env)
  `(dolist (,(car (car args)) (%eval-all-symbols) ,(cadr (car args)))
     ,@(cdr args)))

(defun %eval-all-symbols ()
  (let ((symbols nil))
    (do-all-symbols (symbol) (setq symbols (cons symbol symbols)))
    symbols))

;; The name a local function, as the compile-time expansion binds it.
(defun %eval-row-with-package-iterator (args env)
  (let ((spec (car args)))
    `(let ((%eval-entries (%eval-package-entries ,(cadr spec) ',(cddr spec))))
       (flet ((,(car spec) ()
                (if %eval-entries
                    (let ((%eval-entry (car %eval-entries)))
                      (setq %eval-entries (cdr %eval-entries))
                      (values t (car %eval-entry) (cadr %eval-entry)
                              (caddr %eval-entry)))
                    nil)))
         ,@(cdr args)))))

(defun %eval-present-symbols-of (package)
  (mapcar (function car)
   (%package-iterator-entries (or package *package*) '(:internal :external))))

;; (symbol status package) of what a package list holds of the symbol types.
;; A run-time check: its messages are built when it runs, so no compile path reads a literal
;; one as an expansion-time rejection of the program.
(defun %eval-package-entries (packages types)
  (when (null types)
    (%program-error
     (format nil "~A expects at least one symbol type" 'with-package-iterator)))
  (dolist (type types)
    (unless (member type '(:internal :external :inherited))
      (%program-error
       (format nil "WITH-PACKAGE-ITERATOR: unknown symbol type ~S" type))))
  (%package-iterator-entries packages types))

(defun %eval-row-print-unreadable-object (args env)
  (let ((options (cddr (car args))))
    `(%eval-print-unreadable ,(car (car args)) ,(cadr (car args))
                             ,(getf options :type) ,(getf options :identity)
                             ,(if (cdr args) `(lambda () ,@(cdr args)) nil))))

(defun %eval-print-unreadable (object stream type identity thunk)
  (print-unreadable-object (object stream)
    (when type
      (write-string (%printed-type-name object) stream)
      (when thunk (write-string " " stream)))
    (when thunk (funcall thunk))))

;; ---- places _store has no arm for ----

;; The VALUE a place takes, its DEFAULT forms evaluated ahead of it for their effect.
(defun %eval-past-default (default value)
  (if default
      `(progn
         ,@default
         ',value)
      `',value))

(defun %eval-place-gethash (args value)
  `(%eval-store-gethash ,(car args) ,(cadr args)
                        ,(%eval-past-default (cddr args) value)))

(defun %eval-store-gethash (key table value) (setf (gethash key table) value))

(defun %eval-place-aref (args value) `(%eval-store-aref ',value ,@args))

(defun %eval-store-aref (value array &rest subscripts)
  (if (cdr subscripts)
      (setf (aref array (car subscripts) (cadr subscripts)) value)
      (setf (aref array (car subscripts)) value)))

;; What stands in for it where a form can store in an array of any other rank
;; (EvalMacroRows.RANK_STAND_INS).
(defun %eval-store-any-aref (value array &rest subscripts)
  (setf (apply #'aref array subscripts) value))

(defun %eval-place-svref (args value) `(%eval-store-aref ',value ,@args))

(defun %eval-place-row-major-aref (args value)
  `(%eval-store-row-major-aref ,(car args) ,(cadr args) ',value))

(defun %eval-store-row-major-aref (array index value)
  (setf (row-major-aref array index) value))

(defun %eval-place-elt (args value)
  `(%eval-store-elt ,(car args) ,(cadr args) ',value))

(defun %eval-store-elt (sequence index value) (setf (elt sequence index) value))

(defun %eval-place-char (args value)
  `(%eval-store-char ,(car args) ,(cadr args) ',value))

(defun %eval-place-schar (args value)
  `(%eval-store-char ,(car args) ,(cadr args) ',value))

(defun %eval-store-char (string index value) (setf (char string index) value))

(defun %eval-place-getf (args value)
  (%eval-with-places (list (cons 'getf args))
                     (lambda (places)
                       (let ((args (cdr (car places))))
                         `(progn
                            (setf ,(car args)
                                  (%eval-plist-with ,(car args) ,(cadr args)
                                                    ',value))
                            ',value)))))

(defun %eval-plist-with (plist indicator value)
  (setf (getf plist indicator) value)
  plist)

(defun %eval-place-get (args value)
  `(%eval-store-get ,(car args) ,(cadr args)
                    ,(%eval-past-default (cddr args) value)))

(defun %eval-store-get (symbol indicator value)
  (setf (get symbol indicator) value))

(defun %eval-place-rest (args value) `(setf (cdr ,(car args)) ',value))

;; Selected where _store must emit its own arms for a cons place.
(defun %eval-store-arms-position () nil)

(defun %eval-store-arms-composition () nil)

(defun %eval-place-symbol-value (args value)
  `(%eval-store-symbol-value ,(car args) ',value))

(defun %eval-store-symbol-value (symbol value) (set symbol value))

(defun %eval-place-symbol-function (args value)
  `(%eval-store-symbol-function ,(car args) ',value))

(defun %eval-place-fdefinition (args value)
  `(%eval-store-symbol-function ,(car args) ',value))

(defun %eval-store-symbol-function (name value)
  (setf (symbol-function name) value))

(defun %eval-place-macro-function (args value)
  `(%eval-store-macro-function ,(car args) ',value ,@(cdr args)))

(defun %eval-store-macro-function (name value &optional environment)
  (%set-macro-function name value))

(defun %eval-place-slot-value (args value)
  `(%eval-store-slot-value ,(car args) ,(cadr args) ',value))

(defun %eval-store-slot-value (instance name value)
  (setf (slot-value instance name) value))

;; ---- places whose row comes only where a form stores in one ----

(defun %eval-place-subseq (args value) `(%eval-store-subseq ',value ,@args))

(defun %eval-store-subseq (value sequence start &optional end)
  (setf (subseq sequence start end) value))

;; An array accessor's element, or what the function's own (setf name) function stores.
(defun %eval-place-apply (args value)
  (let ((name (cadr (car args))))
    `(apply ',(if (member name '(aref svref bit sbit))
                  #'%eval-store-aref
                  (%eval-setf-name name)) ',value ,@(cdr args))))

(defun %eval-place-fill-pointer (args value)
  `(%eval-store-fill-pointer ,(car args) ',value))

(defun %eval-store-fill-pointer (vector value)
  (setf (fill-pointer vector) value))

(defun %eval-place-find-class (args value)
  `(%eval-store-find-class ',value ,@args))

(defun %eval-store-find-class (value name &optional errorp environment)
  (setf (find-class name) value))

(defun %eval-place-compiler-macro-function (args value)
  `(%eval-store-compiler-macro-function ',value ,@args))

(defun %eval-store-compiler-macro-function (value name &optional environment)
  (%set-compiler-macro-function name value))

(defun %eval-place-class-name (args value)
  `(%eval-store-class-name ,(car args) ',value))

(defun %eval-store-class-name (class value) (setf (class-name class) value))

(defun %eval-place-documentation (args value)
  `(%eval-store-documentation ,@args ',value))

(defun %eval-store-documentation (object type value)
  (setf (documentation object type) value))

(defun %eval-place-ldb (args value) (%eval-store-byte 'dpb args value))

(defun %eval-place-mask-field (args value)
  (%eval-store-byte 'deposit-field args value))

(defun %eval-store-byte (operator args value)
  (%eval-with-places (list (cons 'ldb args))
                     (lambda (places)
                       (let ((place (caddr (car places))))
                         `(progn
                            (setf ,place
                             (,operator ',value ,(cadr (car places)) ,place))
                            ',value)))))

;; What the PAIRS of a setf run as where a (values place...) is one of them, nil where none
;; is: _store takes one value.
(defun %eval-values-stores (pairs)
  (if (%eval-values-place-p pairs)
      (cons 'progn (%eval-each-values-store pairs))
      nil))

(defun %eval-values-place-p (pairs)
  (and pairs
       (or (and (consp (car pairs)) (eq (car (car pairs)) 'values))
           (%eval-values-place-p (cddr pairs)))))

(defun %eval-each-values-store (pairs)
  (if pairs
      (cons (if (%eval-values-place-p (list (car pairs)))
                (%eval-with-places (cdr (car pairs))
                                   (lambda (places)
                                     `(let ((%eval-values
                                             ,(%eval-values-form (cadr pairs))))
                                        ,@(%eval-parallel-places places 0)
                                        (values
                                         ,@(%eval-nth-values places 0)))))
                (list 'setf (car pairs) (cadr pairs)))
            (%eval-each-values-store (cddr pairs)))
      nil))

(defun %eval-nth-values (places k)
  (if places
      (cons (list 'nth k '%eval-values) (%eval-nth-values (cdr places) (+ k 1)))
      nil))

;; ---- (setf name) functions ----

;; The symbol a call of the (setf OP) function names it by, where a form can define one.
;; A program none can has the finder LispMacroExpander.evalSetfRuntime makes, over the
;; functions it defines.
(defun %eval-setf-name (op)
  (if (and op (fboundp (%setf-function-symbol op)))
      (%setf-function-symbol op)
      (%eval-no-setf op)))

(defun %eval-no-setf (op) (%undefined-setf-function op))

;; What a (function NAME) evaluates for a NAME that is no symbol: a symbol, which _eval asks
;; for where it found no function of the name, stands for itself. A literal %program-error is
;; a compile-time warning, so the report is a variable.
(defun %eval-function-named (name)
  (let ((report "function expects a function name or lambda expression"))
    (cond ((null name) (symbol-function name))
          ((%eval-symbol-p name) name)
          ((atom name) (%program-error report))
          ((eq (car name) 'lambda) name)
          ((and (eq (car name) 'setf) (consp (cdr name)) (null (cddr name))
                (%eval-symbol-p (cadr name)))
           (list 'function (%eval-setf-name (cadr name))))
          (t (%program-error report)))))

;; The (setf NAME) function a form's environment binds, under the key %setf-NAME its
;; local definition has; nil where none is.
(defun %eval-local-setf (op env)
  (cdr
   (assoc (%setf-function-symbol (%eval-local-key op))
          (%eval-functions-of env))))

;; What stores VALUE in the place (OP . ARGS) where ENV binds a local (setf OP)
;; function: the call of it, value first. Where none is bound, what %eval-setf-form
;; answers.
(defun %eval-local-setf-form (op args value env)
  (let ((fn (%eval-local-setf op env)))
    (if fn
        (cons 'funcall (cons (list 'quote fn) (cons (list 'quote value) args)))
        (%eval-setf-form op args value))))

;; What (function NAME) evaluates for a NAME that is no symbol, in the environment the
;; form stands in: a local (setf NAME) function first, then what %eval-function-named
;; answers.
(defun %eval-function-named-in (name env)
  (let ((local
         (if (and (consp name) (eq (car name) 'setf) (consp (cdr name))
                  (null (cddr name)) (%eval-symbol-p (cadr name)))
             (%eval-local-setf (cadr name) env))))
    (if local (list 'quote local) (%eval-function-named name))))

;; ---- the expansions macroexpand-1 answers for the core macros _eval has arms for ----
;; The rows a program calling macroexpand at run time needs for the standard macros
;; whose evaluation is one of _eval's own arms (when, unless, cond, and, or, lambda,
;; setf): their expansions are the interpreter's. The MX prefix keeps them out of
;; ROW_OPERATORS (EvalMacroRows.macroexpandOperators): a program that only evaluates
;; forms never carries them.

(defun %eval-mx-row-when (args env)
  `(if ,(car args) ,(%eval-mx-body (cdr args)) nil))

(defun %eval-mx-row-unless (args env)
  `(if ,(car args) nil ,(%eval-mx-body (cdr args))))

(defun %eval-mx-body (forms)
  (if forms
      (if (cdr forms) `(progn ,@forms) (car forms))
      '(progn)))

(defun %eval-mx-row-cond (args env)
  (%eval-mx-cond-clauses args))

(defun %eval-mx-cond-clauses (clauses)
  (if (null clauses)
      nil
      (let* ((clause (car clauses))
             (test (car clause))
             (body (cdr clause))
             (rest (%eval-mx-cond-clauses (cdr clauses))))
        (cond ((eq test t)
               (if body (%eval-mx-body body) t))
              ((null body)
               `(let ((|__cond| ,test)) (if |__cond| |__cond| ,rest)))
              (t `(if ,test ,(%eval-mx-body body) ,rest))))))

(defun %eval-mx-row-and (args env)
  (cond ((null args) t)
        ((null (cdr args)) (car args))
        (t `(if ,(car args) ,(%eval-mx-row-and (cdr args) env) nil))))

(defun %eval-mx-row-or (args env)
  (cond ((null args) nil)
        ((null (cdr args)) (car args))
        (t `(let ((|__cond| ,(car args)))
              (if |__cond| |__cond| ,(%eval-mx-row-or (cdr args) env))))))

(defun %eval-mx-row-lambda (args env)
  `(function (lambda ,@args)))

(defun %eval-mx-row-setf (args env)
  (let ((pairs (%eval-mx-setf-pairs args)))
    (if (null pairs)
        `(setf ,@args)
        (if (null (cdr pairs))
            (%eval-mx-setf-pair (car pairs))
            `(progn ,@(mapcar #'%eval-mx-setf-pair pairs))))))

(defun %eval-mx-setf-pairs (args)
  (if (or (null args) (null (cdr args)))
      nil
      (cons (list (car args) (cadr args)) (%eval-mx-setf-pairs (cddr args)))))

(defun %eval-mx-setf-pair (pair)
  (let ((place (car pair))
        (value (cadr pair)))
    (cond ((symbolp place) `(setq ,place ,value))
          ((and (consp place) (symbolp (car place)))
           (if (member (car place) '(car cdr))
               (%eval-mx-setf-cons-place (car place) (cdr place) value)
               `(%setf ',(car place) ,@(cdr place) ,value)))
          (t `(setf ,place ,value)))))

;; The interpreter's single-step expansion of a car/cdr place: a target bound once, the
;; value bound once, and the store.
(defun %eval-mx-setf-cons-place (accessor place-args value)
  (let ((target (car place-args)))
    `(let ((|__setf_tgt| ,target))
       (let ((|__setf| ,value))
         (progn (,(if (eq accessor 'car) 'rplaca 'rplacd) |__setf_tgt| |__setf|) |__setf|)))))
