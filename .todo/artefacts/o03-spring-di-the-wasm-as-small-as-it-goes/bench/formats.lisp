;; What the renderer of a computed control costs by directive, and each one's text.
(defvar *controls*
  (list "~a and ~s, ~d" "~5,2f|~8,3,1f|~,4f" "~{~a~^, ~}"
        "~:[no~;yes~] ~@[~a~] ~[zero~;one~:;many~]" "~(~a~) ~:(~a~) ~@(~a~)"
        "~10a|~10@a|~5,'0d|~:d" "~r ~:r ~@r" "~e ~g ~$" "~x ~o ~b ~36r"
        "line~%~10tcol ~20tcol~&end" "~? ~*~a ~:*~a"))
(defvar *arguments*
  (list (list "one" "two" 3) (list 3.14159d0 2.5d0 1.5d0)
        (list (list 1 2 3 4 5 6 7 8 9 10)) (list t 5 1)
        (list "Hello World" "hello world" "HELLO world")
        (list "abc" "def" 42 1234567) (list 1234 21 1999)
        (list 12345.678d0 0.001234d0 99.5d0) (list 255 255 255 255) (list)
        (list "~a" (list 1) 2 3)))
(defun run (c a n)
  (let ((len 0))
    (dotimes (i n) (setq len (+ len (length (apply #'format nil c a)))))
    len))
(defun timed (name thunk)
  (let ((least 1d9) (answer nil))
    (dotimes (k 16)
      (let ((start (get-internal-run-time)))
        (setq answer (funcall thunk))
        (setq least (min least (- (get-internal-run-time) start)))))
    (format t "~a ~a ~,4f~%" name answer
            (/ least (float internal-time-units-per-second 1d0)))))
(loop for c in *controls*
      for a in *arguments*
      for k from 0
      do
        (timed (format nil "control ~a" k)
               (let ((c c) (a a)) (lambda () (run c a 1500)))))
(loop for c in *controls*
      for a in *arguments*
      do (print (apply #'format nil c a)))
(terpri)
