(defun pick (x)
  (let ((v (%mask-signed-field 32 x)))
    (+ v (case v (0 10) (1 11) (2 12) (3 13) (5 15) (6 16) (t -1))
       (case v (-2147483648 1) (-70000 2) (70000 3) (2147483647 4) (t 0)))))
(defun spans (s v)
  (let ((n 0))
    (dotimes (i (length s)) (setq n (+ n i)))
    (list (= (length s) 0) (- (length s) 1) (< (length v) (length s)) n
          (let ((m 0))
            (loop for j from 0 below (length v) do (setq m (+ m (aref v j))))
            m))))
(print
 (mapcar #'pick
         (list 0 1 4 6 7 -1 70000 -70000 2147483647 -2147483648 4294967296
               4294967301)))
(print
 (list (spans "" (vector)) (spans "abcd" (vector 1 2 3))
       (spans (list 1 2) (vector 5))))
