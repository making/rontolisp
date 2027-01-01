;; The LoadContextE2eTest fixture: a component that records the load context
;; it was loaded under, and loads a companion of its own, and a second :serial
;; component read with the feature the first one pushed.
;;
;; And what a .asd leaves the sources: a package with a variable, a computed one
;; and a function in it, a package it makes under a condition, and a feature on
;; either side of the system.
(defpackage #:lc-demo-system (:use #:cl #:asdf) (:nicknames #:lc-demo-sys) (:export #:*mode*))
(in-package #:lc-demo-system)
(defvar *mode* :of-the-asd)
(defparameter *version* (format nil "~A.~A" 1 2))
(export '*version*)
(defun twice (x) (* 2 x))
(unless (find-package '#:lc-demo-made)
  (make-package '#:lc-demo-made :use '(:cl)))

(pushnew :lc-demo-above *features*)
(defsystem "lc-demo"
  :pathname "src"
  :serial t
  :depends-on ("lc-demo-dep" "lc-demo-dep/late")
  :components ((:file "one") (:file "two")))
(pushnew :lc-demo-below *features*)
