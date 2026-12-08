;;;; startup-image.lisp -- the heap a Java program's start-up left where the program was
;;;; compiled, made again as the module starts (eval/StartupImage, --optimize=closed on a
;;;; --no-wasi module).
;;;;
;;;; TEXT spells numbers in digits from #\0: five bits each, the low ones first, a digit of
;;;; 32 or more followed by another. A value is a number whose two low bits say what it
;;;; is: 0 the object of that index, 1 an integer (zigzag), 2 the atom of that index, 3
;;;; nil, t or a standard stream. The objects are made in their order -- every one empty,
;;;; the closures last, from the makers given what they capture -- then filled in that
;;;; order, the hash tables' entries last of all; the globals' values follow.
;;;;
;;;; Spliced after the program's own macros were expanded: what it uses is core forms and
;;;; the built-in macros every backend lowers itself.

(defun rontolisp::%startup-next (text cursor)
  (let ((at (svref cursor 0)) (n 0) (shift 1) (more t))
    (while more
      (let ((digit (- (char-code (char text at)) 48)))
        (setq at (+ at 1))
        (cond ((< digit 32)
               (setq n (+ n (* digit shift)))
               (setq more nil))
         (t
          (setq n (+ n (* (- digit 32) shift)))
          (setq shift (* shift 32))))))
    (setf (svref cursor 0) at)
    n))

(defun rontolisp::%startup-value (text cursor objects atoms)
  (let* ((n (rontolisp::%startup-next text cursor)) (k (ash n -2)))
    (case (logand n 3)
      (0 (svref objects k))
      (1 (if (= (logand k 1) 0) (ash k -1) (- -1 (ash k -1))))
      (2 (svref atoms k))
      (t (case k
           (0 nil)
           (1 t)
           (2 *standard-output*)
           (3 *error-output*)
           (t *standard-input*))))))

(defun rontolisp::%startup-maker (makers m)
  (svref (svref makers (ash m -8)) (logand m 255)))

;; A vector of an element type a Java array has (ArrayElementTypes' codes): bit, single
;; or double float.
(defun rontolisp::%startup-typed (code n)
  (case code
    (8 (make-array n :element-type 'bit))
    (5 (make-array n :element-type 'single-float))
    (t (make-array n :element-type 'double-float))))

(defun rontolisp::%startup-make (kind text cursor objects atoms makers strings)
  (case kind
    (0 (cons nil nil))
    (1 (make-array (rontolisp::%startup-next text cursor) :initial-element nil))
    (2
     (let ((start (rontolisp::%startup-next text cursor)))
       (subseq strings start (+ start (rontolisp::%startup-next text cursor)))))
    (3 (funcall
        (rontolisp::%startup-maker makers
                                   (rontolisp::%startup-next text cursor))))
    (4 (case (rontolisp::%startup-next text cursor)
         (0 (make-hash-table :test 'eq))
         (1 (make-hash-table :test 'eql))
         (2 (make-hash-table :test 'equal))
         (t (make-hash-table :test 'equalp))))
    (5 (let ((maker
              (rontolisp::%startup-maker makers
               (rontolisp::%startup-next text cursor)))
             (n (rontolisp::%startup-next text cursor)))
         (if (= n 0)
             maker
             (let ((captured (make-array (- n 1) :initial-element nil)))
               (dotimes (j (- n 1))
                 (setf (svref captured j)
                       (rontolisp::%startup-value text cursor objects atoms)))
               (funcall maker captured)))))
    (6 (let* ((width (rontolisp::%startup-next text cursor))
              (n (rontolisp::%startup-next text cursor)))
         (case width
           (0 (make-array n :element-type '(unsigned-byte 8)))
           (1 (make-array n :element-type '(unsigned-byte 16)))
           (t (make-array n :element-type '(unsigned-byte 32))))))
    (7 (let* ((size (rontolisp::%startup-next text cursor))
              (fill (rontolisp::%startup-next text cursor)))
         (if (= (rontolisp::%startup-next text cursor) 1)
             (make-array size
                         :initial-element nil
                         :adjustable t
                         :fill-pointer fill)
             (make-array size :initial-element nil :fill-pointer fill))))
    (8 (let* ((size (rontolisp::%startup-next text cursor))
              (fill (rontolisp::%startup-next text cursor))
              (start (rontolisp::%startup-next text cursor))
              (made
               (make-array size
                           :element-type 'character
                           :adjustable t
                           :fill-pointer fill)))
         (dotimes (j size) (setf (aref made j) (char strings (+ start j))))
         made))
    (9 (make-array (rontolisp::%startup-next text cursor)
                   :element-type 'double-float))
    (t (rontolisp::%startup-typed (rontolisp::%startup-next text cursor)
                                  (rontolisp::%startup-next text cursor)))))

(defun rontolisp::%startup-fill (kind object text cursor objects atoms)
  (cond ((= kind 0)
         (rplaca object (rontolisp::%startup-value text cursor objects atoms))
         (rplacd object (rontolisp::%startup-value text cursor objects atoms)))
        ((= kind 3)
         (dotimes (j (rontolisp::%startup-next text cursor))
           (%obj-set object j
                     (rontolisp::%startup-value text cursor objects atoms))))
        ((= kind 6)
         (dotimes (j (length object))
           (setf (aref object j) (rontolisp::%startup-next text cursor))))
        ((or (= kind 1) (= kind 7) (= kind 9) (= kind 10))
         (dotimes (j (array-total-size object))
           (setf (aref object j)
                 (rontolisp::%startup-value text cursor objects atoms)))))
  nil)

(defun rontolisp::%startup-image (text atoms makers strings count globals)
  (let ((cursor (vector 0))
        (objects (make-array count :initial-element nil))
        (kinds (make-array count :initial-element 0))
        (vals (make-array globals :initial-element nil)))
    (dotimes (i count)
      (let ((kind (rontolisp::%startup-next text cursor)))
        (setf (svref kinds i) kind)
        (setf (svref objects i)
              (rontolisp::%startup-make kind text cursor objects atoms makers
                                        strings))))
    (dotimes (i count)
      (rontolisp::%startup-fill (svref kinds i) (svref objects i) text cursor
                                objects atoms))
    (dotimes (i count)
      (when (= (svref kinds i) 4)
        (let ((table (svref objects i)))
          (dotimes (j (rontolisp::%startup-next text cursor))
            (let ((key (rontolisp::%startup-value text cursor objects atoms)))
              (setf (gethash key table)
                    (rontolisp::%startup-value text cursor objects atoms)))))))
    (dotimes (i globals)
      (setf (svref vals i)
            (rontolisp::%startup-value text cursor objects atoms)))
    vals))
