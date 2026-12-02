;;; tak -- the Takeuchi function, with a special variable counting the calls.
;;;
;;; Deep non-tail recursion with three arguments, plus a dynamically scoped
;;; counter that every call updates: the call path and the special-variable
;;; path at once. Returns the call count.
(declaim (optimize (speed 3) (safety 0) (debug 0)))

(defvar *calls* 0)
(declaim (type fixnum *calls*))

(defun tak (x y z)
  (declare (type fixnum x y z))
  (incf *calls*)
  (if (not (< y x))
      z
      (tak (tak (1- x) y z) (tak (1- y) z x) (tak (1- z) x y))))

(defun bench ()
  (setq *calls* 0)
  (tak 27 18 9)
  *calls*)

;; Same footer as every benchmark: run BENCH once, print the answer and the
;; milliseconds it took on one line the harness parses.
(let* ((start (get-internal-real-time))
       (answer (bench))
       (elapsed (- (get-internal-real-time) start)))
  (format t "result=~a ms=~a~%" answer
          (round (* 1000 elapsed) internal-time-units-per-second)))
