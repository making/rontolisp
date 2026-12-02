;;; collatz -- the longest Collatz chain below a limit.
;;;
;;; Tight fixnum loop with LOGAND/ASH/EVENP and a data-dependent branch; the
;;; opposite of fib's call-heavy shape. Returns the starting number that wins.
(declaim (optimize (speed 3) (safety 0) (debug 0)))

(defun chain-length (start)
  (declare (type fixnum start))
  (let ((n start) (steps 1))
    (declare (type fixnum n steps))
    (loop until (= n 1)
          do (setq n (if (evenp n) (ash n -1) (1+ (* 3 n))))
             (incf steps))
    steps))

(defun bench ()
  (let ((best 0) (best-start 1))
    (declare (type fixnum best best-start))
    (loop for i of-type fixnum from 1 below 200000
          do (let ((len (chain-length i)))
               (declare (type fixnum len))
               (when (> len best) (setq best len best-start i))))
    best-start))

;; Same footer as every benchmark: run BENCH once, print the answer and the
;; milliseconds it took on one line the harness parses.
(let* ((start (get-internal-real-time))
       (answer (bench))
       (elapsed (- (get-internal-real-time) start)))
  (format t "result=~a ms=~a~%" answer
          (round (* 1000 elapsed) internal-time-units-per-second)))
