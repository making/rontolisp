(defpackage :lib-macro-eval
  (:use :cl)
  (:export #:with-tag #:render #:render-compiled #:extensions #:call-extension #:expander-answers))

(defpackage :lib-macro-eval.extensions
  (:use :cl)
  (:export #:double))
