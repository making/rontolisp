;; A push of its own, for the sources loaded after this one.
(eval-when (:compile-toplevel :load-toplevel :execute)
  (pushnew :lc-demo-tool *features*))
