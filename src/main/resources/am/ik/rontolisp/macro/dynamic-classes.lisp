;; Classes made at RUN time: a class metaobject a program instantiates from a
;; metaclass after the static class tables were built -- contextl's layer
;; contexts, (make-instance 'standard-layer-class :direct-superclasses (list a
;; b)). Such a class has no tag, layout or ancestor set of its own, so its
;; instances (allocate-instance, class-prototype) are %DYNAMIC-OBJECT%s
;; carrying the class metaobject and its class precedence list, and what a
;; static %obj-is tag list cannot answer consults that list: the dispatcher arm
;; generateDispatcher adds to every generic with a class specializer
;; (%dynamic-class-key, %dynamic-applicable, %dynamic-dispatch), class-of and
;; subtypep. The instance has no slots of its own.
;;
;; Injected only into programs carrying a :metaclass defclass and an
;; allocate-instance reference (LispMacroExpander gate); the interpreter
;; evaluates the forms when it first meets a class made at run time. Canonical
;; shape, like mop-protocol.lisp; metaobject slots are read by name.

;; Class metaobject -> its precedence list, most recent first.
(defvar %dynamic-cpls% nil)

(defun %dynamic-class-p (x)
  ;; A class metaobject find-class does not answer for its own name.
  (if (%obj-p x)
      (if (typep x 'class)
          (not (eq x (find-class (slot-value x 'name) nil)))
          nil)
      nil))

#-rontolisp-mop-protocol
(defun %dynamic-cpl-tie (built candidates)
  ;; Of several candidates, the one with a direct subclass rightmost in the
  ;; list built so far (BUILT holds it most recent first) -- CLHS 4.3.5.
  (let ((pick nil))
    (dolist (c built)
      (if pick
          nil
          (dolist (s (slot-value c 'direct-superclasses))
            (if (and (null pick) (member s candidates :test #'eq))
                (setq pick s)
                nil))))
    (if pick pick (car candidates))))

#-rontolisp-mop-protocol
(defun %dynamic-compute-cpl (class)
  ;; CLHS 4.3.5: the topological sort of the class and its superclasses under
  ;; every class's local precedence order.
  (let ((classes nil) (pending (list class)) (pairs nil) (built nil))
    (loop while pending
          do
            (let ((c (car pending)))
              (setq pending (cdr pending))
              (if (member c classes :test #'eq)
                  nil
                  (let ((prev c))
                    (setq classes (cons c classes))
                    (dolist (s (slot-value c 'direct-superclasses))
                      (setq pairs (cons (cons prev s) pairs))
                      (setq prev s)
                      (setq pending (append pending (list s))))))))
    (setq classes (reverse classes))
    (loop while classes
          do
            (let ((candidates
                   (remove-if (lambda (c) (find c pairs :key #'cdr :test #'eq))
                              classes)))
              (if (null candidates)
                  (error "No consistent class precedence list for ~S" class)
                  nil)
              (let ((next
                     (if (cdr candidates)
                         (%dynamic-cpl-tie built candidates)
                         (car candidates))))
                (setq built (cons next built))
                (setq classes (remove next classes :test #'eq))
                (setq pairs (remove-if (lambda (p) (eq (car p) next)) pairs)))))
    (reverse built)))

(defun %dynamic-cpl (class)
  (let ((hit (assoc class %dynamic-cpls% :test #'eq)))
    (if hit
        (cdr hit)
        (let ((cpl
               #+rontolisp-mop-protocol (%mop-class-precedence-list class)
               #-rontolisp-mop-protocol (%dynamic-compute-cpl class)))
          (setq %dynamic-cpls% (cons (cons class cpl) %dynamic-cpls%))
          cpl))))

(defun %dynamic-allocate (class)
  (%obj-new '|%class-%DYNAMIC-OBJECT%| class (%dynamic-cpl class)))

(defun %dynamic-subtypep (sub super)
  ;; subtypep where a class made at run time is involved: SUB is a subtype of
  ;; SUPER when SUPER is in SUB's precedence list; t and standard-object cover
  ;; every such class.
  (let ((sub (if (symbolp sub) (find-class sub) sub))
        (super (if (symbolp super) (find-class super) super)))
    (if (%dynamic-class-p sub)
        (if (member super (%dynamic-cpl sub) :test #'eq)
            t
            (if (member (slot-value super 'name) '(t standard-object)) t nil))
        (eq sub super))))

(defun %dynamic-typep (instance spec)
  ;; typep of a dynamic INSTANCE against a type name or class metaobject: whether
  ;; the class is in its precedence list; t, atom and standard-object hold for
  ;; every one, and no other type a class does not name does.
  (let ((class (if (symbolp spec) (find-class spec nil) spec)))
    (cond ((or (eq spec t) (eq spec 'atom)) t)
          ((null class) nil)
          ((member class (%obj-ref instance 1) :test #'eq) t)
          ((member (slot-value class 'name) '(t standard-object)) t)
          (t nil))))

(defun %dynamic-class-key (instance class)
  ;; The precedence key of a class specializer for a dynamic instance: 10000
  ;; plus the class's position in the instance's precedence list (below every
  ;; type specializer's key), nil when the class is not in it.
  (let ((position (position class (%obj-ref instance 1) :test #'eq)))
    (if position (+ 10000 position) nil)))

(defun %dynamic-applicable (entries)
  ;; ENTRIES holds one (qualifier function key...) per applicable method, nil
  ;; per inapplicable one: what %dynamic-dispatch takes, nil unless a primary
  ;; method applies -- the static dispatch then answers, as for a call no class
  ;; made at run time reaches.
  (let ((sorted (%dynamic-sorted entries)))
    (dolist (entry sorted nil) (if (car entry) nil (return sorted)))))

(defun %dynamic-sorted (entries)
  ;; The applicable of the ENTRIES, a method behind those it is called around:
  ;; the primary methods, the :before and :after methods, the :around methods,
  ;; each from the least specific on, and of equals the last one first.
  (let ((sorted nil))
    (dolist (entry entries)
      (if entry (setq sorted (%dynamic-insert entry sorted)) nil))
    sorted))

(defun %dynamic-insert (entry sorted)
  (if (and sorted
           (%dynamic-more-specific-p (%dynamic-keys entry)
                                     (%dynamic-keys (car sorted))))
      (cons (car sorted) (%dynamic-insert entry (cdr sorted)))
      (cons entry sorted)))

(defun %dynamic-keys (entry)
  (cons (cond ((eq (car entry) :around) 0)
              ((member (car entry) '(:before :after)) 1)
              (t 2)) (cdr (cdr entry))))

(defun %dynamic-more-specific-p (a b)
  ;; Leftmost argument first; a smaller key is more specific.
  (cond ((null a) nil)
        ((eql (car a) (car b)) (%dynamic-more-specific-p (cdr a) (cdr b)))
        (t (< (car a) (car b)))))

(defun %dynamic-effective-method (sorted function)
  ;; The function of the standard method combination: each of the SORTED methods
  ;; around the one before it, the first around FUNCTION. A primary or :around
  ;; method receives what it is around as its next method.
  (dolist (entry sorted)
    (setq function
          (let ((qualifier (car entry))
                (method (car (cdr entry)))
                (next function))
            (cond ((eq qualifier :before)
                   (lambda (&rest args)
                     (apply (the rontolisp::%function method) nil args)
                     (apply (the rontolisp::%function next) args)))
                  ((eq qualifier :after)
                   (lambda (&rest args)
                     (multiple-value-prog1 (apply
                                            (the rontolisp::%function next)
                                            args)
                       (apply (the rontolisp::%function method) nil args))))
                  (t (lambda (&rest args)
                       (apply (the rontolisp::%function method) next args)))))))
  function)

(defun %dynamic-dispatch (sorted args)
  (apply (the rontolisp::%function (%dynamic-effective-method sorted nil))
         args))
