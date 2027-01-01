;; What lc-demo depends on: a system whose .asd computes the push of a feature, and one
;; whose definition needs another, which loads ahead of every source of the plan.
(when (find-package '#:asdf)
  (setf *features* (cons :lc-demo-dep *features*)))
(defsystem "lc-demo-dep" :pathname "src" :components ((:file "dep")))
(defsystem "lc-demo-dep/late" :defsystem-depends-on ("lc-demo-tool"))
