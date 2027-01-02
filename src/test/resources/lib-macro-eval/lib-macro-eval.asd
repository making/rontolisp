(asdf:defsystem "lib-macro-eval"
  :description "A library whose own function evaluates a call of its own macro."
  :version "0.1.0"
  :components ((:file "package")
               (:file "lib" :depends-on ("package"))))
