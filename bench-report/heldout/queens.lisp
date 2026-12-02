;;; queens -- N-queens by backtracking over a column/diagonal occupancy vectors.
;;;
;;; Counts every placement of 11 queens on an 11x11 board. Recursion plus
;;; SVREF/SETF on small simple-vectors; no allocation after setup.
(declaim (optimize (speed 3) (safety 0) (debug 0)))

(defun solve (row n cols d1 d2)
  (declare (type fixnum row n) (type simple-vector cols d1 d2))
  (if (= row n)
      1
      (let ((count 0))
        (declare (type fixnum count))
        (dotimes (c n count)
          (let ((a (+ row c)) (b (+ (- row c) n)))
            (declare (type fixnum a b))
            (when (and (null (svref cols c)) (null (svref d1 a)) (null (svref d2 b)))
              (setf (svref cols c) t (svref d1 a) t (svref d2 b) t)
              (setq count (+ count (the fixnum (solve (1+ row) n cols d1 d2))))
              (setf (svref cols c) nil (svref d1 a) nil (svref d2 b) nil)))))))

(defun bench ()
  (let ((n 11))
    (solve 0 n (make-array n :initial-element nil)
           (make-array (* 2 n) :initial-element nil)
           (make-array (* 2 n) :initial-element nil))))

;; Same footer as every benchmark: run BENCH once, print the answer and the
;; milliseconds it took on one line the harness parses.
(let* ((start (get-internal-real-time))
       (answer (bench))
       (elapsed (- (get-internal-real-time) start)))
  (format t "result=~a ms=~a~%" answer
          (round (* 1000 elapsed) internal-time-units-per-second)))
