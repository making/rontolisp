;; Stores into arrays nothing declares: what a loop's store costs by representation.
(defun fill-int (v n)
  (dotimes (r 20000) (dotimes (i n) (setf (aref v i) (+ i r))))
  (aref v 1))
(defun fill-hash (v n)
  (let ((h 5381))
    (dotimes (r 20000)
      (dotimes (i n)
        (setq h (logand (+ (* h 33) i) 4294967295))
        (setf (aref v i) h)))
    (aref v 1)))
(defun fill-float (v n)
  (dotimes (r 20000) (dotimes (i n) (setf (aref v i) (* i 0.5d0))))
  (aref v 1))
(defun fill-any (v n x)
  (dotimes (r 20000) (dotimes (i n) (setf (aref v i) x)))
  (aref v 1))
(defun timed (name thunk)
  (let ((start (get-internal-run-time)))
    (let ((answer (funcall thunk)))
      (format t "~a ~a ~,3f~%" name answer
              (/ (- (get-internal-run-time) start)
                 (float internal-time-units-per-second 1d0))))))
(defun run ()
  (let ((n 1000))
    (timed "int into simple" (lambda () (fill-int (make-array n) n)))
    (timed "int into u32"
     (lambda () (fill-int (make-array n :element-type '(unsigned-byte 32)) n)))
    (timed "int into u8"
     (lambda () (fill-int (make-array n :element-type '(unsigned-byte 8)) n)))
    (timed "hash into simple" (lambda () (fill-hash (make-array n) n)))
    (timed "hash into u32"
     (lambda () (fill-hash (make-array n :element-type '(unsigned-byte 32)) n)))
    (timed "float into simple" (lambda () (fill-float (make-array n) n)))
    (timed "float into double"
           (lambda ()
             (fill-float
              (make-array n :element-type 'double-float :initial-element 0d0)
              n)))
    (timed "float into single"
           (lambda ()
             (fill-float
              (make-array n :element-type 'single-float :initial-element 0f0)
              n)))
    (timed "x into simple" (lambda () (fill-any (make-array n) n 'x)))
    (timed "7 into u8"
     (lambda () (fill-any (make-array n :element-type '(unsigned-byte 8)) n 7)))
    (timed "7 into u16"
           (lambda ()
             (fill-any (make-array n :element-type '(unsigned-byte 16)) n 7)))
    (timed "7 into u32"
           (lambda ()
             (fill-any (make-array n :element-type '(unsigned-byte 32)) n 7)))
    (timed "big into u32"
           (lambda ()
             (fill-any (make-array n :element-type '(unsigned-byte 32)) n
                       4000000000)))
    (timed "1 into double"
           (lambda ()
             (fill-any
              (make-array n :element-type 'double-float :initial-element 0d0) n
              1)))
    (timed "1d0 into double"
           (lambda ()
             (fill-any
              (make-array n :element-type 'double-float :initial-element 0d0) n
              1d0)))
    (timed "char into string" (lambda () (fill-any (make-string n) n #\b)))
    (timed "x into adjustable"
     (lambda () (fill-any (make-array n :adjustable t :fill-pointer n) n 'x)))))
(run)
