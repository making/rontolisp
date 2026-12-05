;; A list of 20,000 integers printed by a program that can build a condition.
(define-condition oops (error) ((x :initarg :x :reader oops-x))
  (:report (lambda (c s) (format s "oops ~a" (oops-x c)))))
(defun make-big (n) (let ((r nil)) (dotimes (i n) (push i r)) r))
(let ((big (make-big 20000)))
  (handler-case (error 'oops :x 1) (oops (c) (princ c) (terpri)))
  (let ((s (princ-to-string big)))
    (print (length s))))
(terpri)
