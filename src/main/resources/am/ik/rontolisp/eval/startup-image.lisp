;;;; startup-image.lisp -- the heap a Java program's start-up left where the program was
;;;; compiled, made again as the module starts (eval/StartupImage, --optimize=closed on a
;;;; --no-wasi module).
;;;;
;;;; BYTES spells numbers seven bits a byte, the low ones first, a byte of 128 or more
;;;; followed by another. A value is a number whose two low bits say what it is: 0 an
;;;; object that is no string, by how far its index is from the one named before
;;;; (zigzag), 1 an integer (zigzag), 2 the atom of that index, 3 nil, t or a standard
;;;; stream, past them one of the hot objects by its place among them, past those a
;;;; string by how far its index is from the string named before (zigzag). The bytes
;;;; begin with the indices of the hot objects, the ones the values name most. The
;;;; objects begin with LITERALS, the program's literal strings; the rest are made in
;;;; their order -- every one empty, first the literal strings of texts no code spells,
;;;; each the next characters of %STARTUP-TEXT by its length, then the strings a run
;;;; made, each of strings before it (a copy, two joined, characters of the one text the
;;;; image holds of its own, which is a literal), the closures last, from the makers given
;;;; what they capture -- then filled in that order: an instance's cells up to its last
;;;; that is not nil, by their count, and so a vector of kind 15's elements; the hash
;;;; tables' entries last of all. The globals' values follow, one %startup-value each,
;;;; and %startup-end lets the decoder's state go.
;;;;
;;;; Spliced after the program's own macros were expanded: what it uses is core forms and
;;;; the built-in macros every backend lowers itself.
;;;;
;;;; The shape of the functions is for the engine that runs them once: V8 charges a
;;;; function's size against a budget at each return and each turn of a loop, and past
;;;; it compiles the function again, optimized, on another thread -- work no later call
;;;; uses. So each pass over the objects is a function of its own, and the kinds a heap
;;;; holds few of are made apart from the ones it is mostly made of
;;;; (.kb/startup-image.md, "The first request").
;;;;
;;;; This file is the decoder's definition, and what the interpreter runs. The wasm
;;;; backend gives %STARTUP-NEXT, -VALUE, -MAKE-ALL, -FILL-ALL, -FILL-TABLES and -NEW
;;;; bodies of its own that do what these do, and reads the bytes where they lie in
;;;; its data (codegen/wasm/WasmStartupDecoder): a change of the bytes, of a kind or
;;;; of what one of those functions calls is a change there too.
;;;;
;;;; A string a run made is made immutable -- %SUBSTRING, %STRING-CONCAT --, as the
;;;; Java library hands every string to its program: a COPY-SEQ or a SUBSEQ answers a
;;;; character vector on the compile backends, which every later comparison, hash and
;;;; concatenation walks.
;;;;
;;;; A module holds the decoder of its own image: of each CASE over KIND, TEST, WIDTH,
;;;; ADJUSTABLE, FILLED or CODE, StartupImage leaves out the clauses of the numbers the
;;;; image has none of, and with them what only they would have the module carry -- an
;;;; equalp table's hashing, a float vector's printing. Every such clause names its
;;;; numbers; none is an otherwise. A CASE over FAR, CLASSED or NUMBERED is no case where
;;;; the module runs: it is the forms of its clause the image's writer chose -- of FAR 1
;;;; where the values name strings and hot objects past the constants, which is the smaller
;;;; module only where that saves more than this part of the decoder costs, of CLASSED 1
;;;; where the image holds an array that was given its class, of NUMBERED 1 where the
;;;; start-up gave objects their identity numbers -- or none.

(defvar rontolisp::%startup-bytes nil)

(defvar rontolisp::%startup-at 0)

(defvar rontolisp::%startup-objects nil)

(defvar rontolisp::%startup-atoms nil)

(defvar rontolisp::%startup-last 0)

(case far (1 (defvar rontolisp::%startup-last-string 0)))

;; The indices of the objects a value names by their places among them.
(case far (1 (defvar rontolisp::%startup-hot nil)))

;; The texts of the literal strings no code spells, one after the other, and where the
;; next of them starts.
(defvar rontolisp::%startup-text nil)

(defvar rontolisp::%startup-cut 0)

(defun rontolisp::%startup-next ()
  (let ((bytes rontolisp::%startup-bytes) (at rontolisp::%startup-at))
    (declare (type (signed-byte 32) at))
    (let ((byte (aref bytes at)))
      (declare (type (signed-byte 32) byte))
      (setq at (+ at 1))
      (if (< byte 128)
          (progn
            (setq rontolisp::%startup-at at)
            byte)
          (let ((n (- byte 128)) (shift 7))
            (declare (type (signed-byte 32) shift))
            (setq byte 128)
            (while (> byte 127)
              (setq byte (aref bytes at))
              (setq at (+ at 1))
              (setq n (+ n (ash (logand byte 127) shift)))
              (setq shift (+ shift 7)))
            (setq rontolisp::%startup-at at)
            n)))))

;; What a value's number below five names: nil, t or a standard stream.
(defun rontolisp::%startup-constant (k)
  (case k
    (0 nil)
    (1 t)
    (2 *standard-output*)
    (3 *error-output*)
    (t *standard-input*)))

(defun rontolisp::%startup-value ()
  (let* ((n (rontolisp::%startup-next)) (k (ash n -2)))
    (case (logand n 3)
      (0
       (setq rontolisp::%startup-last
             (+ rontolisp::%startup-last
                (if (= (logand k 1) 0) (ash k -1) (- -1 (ash k -1)))))
       (svref rontolisp::%startup-objects rontolisp::%startup-last))
      (1 (if (= (logand k 1) 0) (ash k -1) (- -1 (ash k -1))))
      (2 (svref rontolisp::%startup-atoms k))
      (t (case far
           (0 (rontolisp::%startup-constant k))
           (1 (if (< k 5)
                  (rontolisp::%startup-constant k)
                  (rontolisp::%startup-far (- k 5)))))))))

;; One of the hot objects by its place among them, or past them a string by how far it
;; is from the string named before (zigzag).
(case far
  (1 (defun rontolisp::%startup-far (k)
       (let ((hot rontolisp::%startup-hot))
         (if (< k (length hot))
             (svref rontolisp::%startup-objects (svref hot k))
             (let ((d (- k (length hot))))
               (setq rontolisp::%startup-last-string
                     (+ rontolisp::%startup-last-string
                        (if (= (logand d 1) 0) (ash d -1) (- -1 (ash d -1)))))
               (svref rontolisp::%startup-objects
                      rontolisp::%startup-last-string)))))))

(defvar rontolisp::%startup-last-maker 0)

;; The maker of a closure, by how far it is from the one named before (zigzag).
(defun rontolisp::%startup-maker (makers)
  (let ((k (rontolisp::%startup-next)))
    (setq rontolisp::%startup-last-maker
          (+ rontolisp::%startup-last-maker
             (if (= (logand k 1) 0) (ash k -1) (- -1 (ash k -1)))))
    (svref (svref makers (ash rontolisp::%startup-last-maker -8))
           (logand rontolisp::%startup-last-maker 255))))

;; A vector of an element type a Java array has (ArrayElementTypes' codes): bit, single
;; or double float.
(defun rontolisp::%startup-typed (code n)
  (case code
    (8 (make-array n :element-type 'bit))
    (5 (make-array n :element-type 'single-float))
    (6 (make-array n :element-type 'double-float))))

(defun rontolisp::%startup-make-rare (kind makers)
  (case kind
    (4 (let ((test (rontolisp::%startup-next)))
         (case test
           (0 (make-hash-table :test 'eq))
           (1 (make-hash-table :test 'eql))
           (2 (make-hash-table :test 'equal))
           (3 (make-hash-table :test 'equalp)))))
    (5 (let ((maker (rontolisp::%startup-maker makers))
             (n (rontolisp::%startup-next)))
         (if (= n 0)
             maker
             (let ((captured (make-array (- n 1) :initial-element nil)))
               (dotimes (j (- n 1))
                 (setf (svref captured j) (rontolisp::%startup-value)))
               (funcall maker captured)))))
    (6 (let* ((width (rontolisp::%startup-next)) (n (rontolisp::%startup-next)))
         (case width
           (0 (make-array n :element-type '(unsigned-byte 8)))
           (1 (make-array n :element-type '(unsigned-byte 16)))
           (2 (make-array n :element-type '(unsigned-byte 32))))))
    (7 (let* ((size (rontolisp::%startup-next))
              (fill (rontolisp::%startup-next))
              (adjustable (rontolisp::%startup-next)))
         (case adjustable
           (1 (make-array size
                          :initial-element nil
                          :adjustable t
                          :fill-pointer fill))
           (0 (make-array size :initial-element nil :fill-pointer fill)))))
    (8 (let* ((size (rontolisp::%startup-next))
              (fill (rontolisp::%startup-next))
              (growable (rontolisp::%startup-next))
              (content (rontolisp::%startup-value))
              (filled (if (= fill 0) 0 (+ growable 1)))
              (made
               (case filled
                 (0 (make-array size :element-type 'character :adjustable t))
                 (2 (make-array size
                                :element-type 'character
                                :adjustable t
                                :fill-pointer (- fill 1)))
                 (1 (make-array size
                                :element-type 'character
                                :fill-pointer (- fill 1))))))
         (dotimes (j size) (setf (aref made j) (char content j)))
         made))
    (9 (make-array (rontolisp::%startup-next) :element-type 'double-float))
    (10 (rontolisp::%startup-typed (rontolisp::%startup-next)
                                   (rontolisp::%startup-next)))))

(defun rontolisp::%startup-make (kind makers)
  (case kind
    (0 (cons nil nil))
    (1 (make-array (rontolisp::%startup-next) :initial-element nil))
    (15 (make-array (rontolisp::%startup-next) :initial-element nil))
    (3 (rontolisp::%startup-new (rontolisp::%startup-next)))
    (11 (let ((text (rontolisp::%startup-value)))
          (%substring text 0 (length text))))
    (12 (let ((head (rontolisp::%startup-value)))
          (%string-concat head (rontolisp::%startup-value))))
    (13 (let* ((text (rontolisp::%startup-value))
               (start (rontolisp::%startup-next)))
          (%substring text start (+ start (rontolisp::%startup-next)))))
    (14 (let ((start rontolisp::%startup-cut))
          (setq rontolisp::%startup-cut (+ start (rontolisp::%startup-next)))
          (%substring rontolisp::%startup-text start rontolisp::%startup-cut)))
    ((4 5 6 7 8 9 10) (rontolisp::%startup-make-rare kind makers))))

;; The elements of a vector of the kinds a heap holds few of: one with a fill pointer,
;; one of floats or of bits. Nothing for any other kind.
(defun rontolisp::%startup-fill (kind object)
  (case kind
    ((7 9 10)
     (dotimes (j (array-total-size object))
       (setf (aref object j) (rontolisp::%startup-value)))))
  nil)

(defun rontolisp::%startup-make-all (objects kinds first count makers)
  (dotimes (j (- count first))
    (let ((kind (rontolisp::%startup-next)))
      (setf (svref kinds (+ first j)) kind)
      (setf (svref objects (+ first j))
            (rontolisp::%startup-make kind makers)))))

(defun rontolisp::%startup-fill-all (objects kinds first count)
  (dotimes (j (- count first))
    (let ((kind (svref kinds (+ first j))) (object (svref objects (+ first j))))
      (case kind
        (0
         (rplaca object (rontolisp::%startup-value))
         (rplacd object (rontolisp::%startup-value)))
        (3 (dotimes (i (rontolisp::%startup-next))
             (%obj-set object i (rontolisp::%startup-value))))
        (1 (dotimes (i (length object))
             (setf (svref object i) (rontolisp::%startup-value))))
        (15 (dotimes (i (rontolisp::%startup-next))
              (setf (svref object i) (rontolisp::%startup-value))))
        (6 (dotimes (i (length object))
             (setf (aref object i) (rontolisp::%startup-next))))
        ((7 9 10) (rontolisp::%startup-fill kind object))))))

(defun rontolisp::%startup-fill-tables (objects kinds first count)
  (dotimes (j (- count first))
    (let ((kind (svref kinds (+ first j))))
      (case kind
        (4 (let ((table (svref objects (+ first j))))
             (dotimes (k (rontolisp::%startup-next))
               (let ((key (rontolisp::%startup-value)))
                 (setf (gethash key table) (rontolisp::%startup-value))))))))))

(defun rontolisp::%startup-image (bytes atoms literals makers count)
  (let ((objects (make-array count :initial-element nil))
        (kinds (make-array count :initial-element 2))
        (first (length literals)))
    (setq rontolisp::%startup-bytes bytes)
    (setq rontolisp::%startup-at 0)
    (setq rontolisp::%startup-last 0)
    (setq rontolisp::%startup-last-maker 0)
    (setq rontolisp::%startup-objects objects)
    (setq rontolisp::%startup-atoms atoms)
    (case far
      (1
       (setq rontolisp::%startup-last-string 0)
       (let ((hot (make-array (rontolisp::%startup-next) :initial-element 0)))
         (dotimes (i (length hot))
           (setf (svref hot i) (rontolisp::%startup-next)))
         (setq rontolisp::%startup-hot hot))))
    (dotimes (i first) (setf (svref objects i) (svref literals i)))
    (rontolisp::%startup-make-all objects kinds first count makers)
    (rontolisp::%startup-fill-all objects kinds first count)
    (rontolisp::%startup-fill-tables objects kinds first count)
    nil))

;; The classes of the Java arrays their vectors do not tell: GIVEN is each such array of
;; the heap, then its class.
(case classed
  (1 (defun rontolisp::%startup-classes (given)
       (let ((i 0) (n (length given)))
         (declare (type (signed-byte 32) i n))
         (while (< i n)
           (%array-java-class (svref given i) (svref given (+ i 1)))
           (setq i (+ i 2)))))))

;; The numbers the Java objects of the heap were given, which the order they are asked in
;; tells: GIVEN is each object in that order, and a number is of so many others.
(case numbered
  (1 (defun rontolisp::%startup-numbers (given)
       (let ((i 0) (n (length given)))
         (declare (type (signed-byte 32) i n))
         (while (< i n)
           (let ((object (svref given i)))
             (if (integerp object)
                 (dotimes (j object)
                   (rontolisp::%java-identity-number
                    (make-array 1 :initial-element nil)))
                 (rontolisp::%java-identity-number object)))
           (setq i (+ i 1)))))))

(defun rontolisp::%startup-end ()
  (setq rontolisp::%startup-bytes nil)
  (setq rontolisp::%startup-text nil)
  (setq rontolisp::%startup-objects nil)
  (setq rontolisp::%startup-atoms nil)
  (case far (1 (setq rontolisp::%startup-hot nil)))
  nil)

;; Where the fold found that no run takes an arm: a run that does is none the build saw.
(defun rontolisp::%startup-unreached ()
  (error
   "the program took a branch its start-up image found no run takes (--optimize=closed)"))
