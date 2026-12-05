(dolist (s *texts*)
  (format t "~S ~S~%" s (handler-case (usocket:get-host-by-name s) (usocket:ns-error () :none) (error (c) (list :other (type-of c))))))
(dolist (v *vecs*) (format t "~A~%" (usocket:host-to-hostname v)))
