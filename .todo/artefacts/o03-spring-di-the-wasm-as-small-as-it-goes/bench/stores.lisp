(defun put (a i v) (setf (aref a i) v))
(defun put2 (a i v)
  (setf (aref a i) v)
  nil)
(defun puti (a i v) (setf (aref a i) (+ v 1)))
(defun show (label thunk)
  (format t "~a ~s~%" label
          (handler-case (funcall thunk)
            (error (e)
              (list (type-of e) (ignore-errors (princ-to-string e)))))))
(defparameter *arrays*
  (list (cons :simple (lambda () (make-array 3 :initial-element 0)))
   (cons :double (lambda ()
                   (make-array 3
                               :element-type 'double-float
                               :initial-element 0d0)))
   (cons :single (lambda ()
                   (make-array 3
                               :element-type 'single-float
                               :initial-element 0f0)))
   (cons :u8 (lambda ()
               (make-array 3
                           :element-type '(unsigned-byte 8)
                           :initial-element 0)))
   (cons :u16 (lambda ()
                (make-array 3
                            :element-type '(unsigned-byte 16)
                            :initial-element 0)))
   (cons :u32 (lambda ()
                (make-array 3
                            :element-type '(unsigned-byte 32)
                            :initial-element 0)))
   (cons :string (lambda () (make-string 3 :initial-element #\a)))
   (cons :fill (lambda () (make-array 3 :fill-pointer 2 :initial-element 0)))
   (cons
    :adjustable (lambda () (make-array 3 :adjustable t :initial-element 0)))
   (cons :view (lambda ()
                 (make-array 3
                             :displaced-to (make-array 5 :initial-element 0)
                             :displaced-index-offset 1)))
   (cons :view-double (lambda ()
                        (make-array 3
                                    :displaced-to
                                    (make-array 5
                                                :element-type 'double-float
                                                :initial-element 0d0)
                                    :displaced-index-offset 1)))
   (cons :matrix (lambda () (make-array '(2 2) :initial-element 0)))
   (cons :matrix-double (lambda ()
                          (make-array '(2 2)
                                      :element-type 'double-float
                                      :initial-element 0d0)))
   (cons :list (lambda () (list 1 2 3))) (cons :nil (lambda () nil))
   (cons :number (lambda () 5))))
(dolist (entry *arrays*)
  (dolist (i (list 0 2 3 -1 5000000000 1.5 nil))
    (dolist (v (list 7 300 70000 5000000000 -1 1.5d0 2.5f0 1/3 #\b 'x nil "s"))
      (when (or (integerp v) (not (member (car entry) '(:u8 :u16 :u32))))
        (let ((a (funcall (cdr entry))))
          (show (list (car entry) i v :put)
                (lambda () (let ((r (put a i v))) (list r a))))
          (show (list (car entry) i v :put2)
                (lambda ()
                  (put2 a i v)
                  a))
          (show (list (car entry) i v :puti)
                (lambda () (let ((r (puti a i v))) (list r a)))))))))
