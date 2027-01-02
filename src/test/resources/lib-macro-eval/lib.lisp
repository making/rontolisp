(in-package :lib-macro-eval)

(defmacro with-tag (tag &body body)
  `(list :tagged ',tag (progn ,@body)))

(defun render (tag value)
  (eval (list* 'with-tag tag 'nil (list value))))

(defun make-renderer (tag value)
  `(lambda () (with-tag ,tag ,value)))

(defun render-compiled (tag value)
  (eval `(with-tag ,tag (funcall (compile nil ',(make-renderer tag value))))))

(defun expander-answers ()
  (list (multiple-value-list (macroexpand-1 (list 'with-tag :x 1)))
        (multiple-value-list (macroexpand-1 (list 'when 'a 'b)))))

(defmacro define-extension (name)
  (let ((fn (intern (symbol-name name) (find-package "LIB-MACRO-EVAL.EXTENSIONS"))))
    `(progn
       (defun ,fn (x) (* x 2))
       (export ',fn (find-package "LIB-MACRO-EVAL.EXTENSIONS")))))

(define-extension :double)

(defun call-extension (name x)
  (let ((fn (find-symbol (symbol-name name) (find-package "LIB-MACRO-EVAL.EXTENSIONS"))))
    (if fn (funcall (symbol-function fn) x) :none)))
