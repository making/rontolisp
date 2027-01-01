;; The component after one.lisp, read with the feature one.lisp pushed.
(defun two-read () #+lc-demo-one :one-seen #-lc-demo-one :one-unseen)

;; What the .asd files left: their features where this file is read, where a macro
;; of it expands and where it runs, and the packages lc-demo.asd made.
(defmacro asd-features ()
  `',(loop for f in '(:lc-demo-above :lc-demo-below :lc-demo-dep)
           collect (and (member f *features*) t)))
(defparameter *two-read*
  (list #+lc-demo-above :above #+lc-demo-below :below #+lc-demo-dep :dep))
(defparameter *two-expanded* (asd-features))

(defpackage #:lc-demo-two
  (:use #:cl #:lc-demo-system)
  (:import-from #:lc-demo-sys #:*version*)
  (:export #:asd-definitions))
(in-package #:lc-demo-two)
(defun asd-definitions ()
  (list *mode* *version* (lc-demo-system::twice 21) 'lc-demo-made::thing
        (package-name (symbol-package '*mode*))))
