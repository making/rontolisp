;; The usocket package's name service: get-host-by-name and the ns- conditions,
;; over the host's resolver (rontolisp::%host-lookup). Apart from usocket.lisp
;; because a program that asks the resolver carries it on every target (the JDK's
;; class beside a JVM class, a component's wasi:sockets/ip-name-lookup, the
;; runner's lookup), so it is spliced only into a program that names one of these
;; (UsocketLibrary); the interpreter loads it with usocket.lisp. Every answer is
;; upstream usocket's on SBCL, measured (.kb/tcp-sockets.md, "The usocket shim").

(define-condition usocket:ns-condition (condition)
  ((host-or-ip :initarg :host-or-ip :initform nil :reader usocket:host-or-ip)))

(define-condition usocket:ns-error (usocket:ns-condition error) ())

(define-condition usocket:ns-host-not-found-error (usocket:ns-error)
  ((why :initarg :why :initform "" :reader usocket::%usock-why))
  (:report
   (lambda (c s)
     ;; strings alone: a report is reached wherever its class is, and princ would
     ;; carry the printer into every program naming the name service.
     (write-string (%string-concat (%string-concat
                                    "get-host-by-name: no address for "
                                    (if (stringp (usocket:host-or-ip c))
                                        (usocket:host-or-ip c)
                                        "NIL"))
                                   (if (> (length (usocket::%usock-why c)) 0)
                                       (%string-concat ": "
                                                       (usocket::%usock-why c))
                                       "")) s))))

(defun usocket:get-host-by-name (name)
  ;; NAME's first address, those of four octets first: an address in numbers and
  ;; localhost, any case, read here and never asked of the resolver -- a component
  ;; without lookup permission is refused every text, a literal's too -- and a text
  ;; with a colon, or a last label that is a number, that is no address refused
  ;; before it: no name has either (RFC 3696 section 2: a top-level domain is not
  ;; all-numeric), and resolvers read such texts as addresses each its own way (a
  ;; JDK 08.1.1.1 as 8.1.1.1, wasmtime 0x as 0.0.0.0).
  (if (stringp name)
      (let ((octets
             (cond ((string-equal name "localhost") (list 127 0 0 1))
                   ((find #\: name) (usocket::%usock-ipv6 name))
                   (t (usocket::%usock-ipv4 name)))))
        (cond (octets (usocket::%usock-vector octets))
              ((or (find #\: name) (usocket::%usock-numeric-p name))
               (usocket::%usock-not-found name ""))
              (t (let ((found (rontolisp::%host-lookup name)))
                   (if (consp found)
                       (car found)
                       (usocket::%usock-not-found name found))))))
      (if name
          (error 'type-error :datum name :expected-type 'string)
          (usocket::%usock-not-found name ""))))

(defun usocket::%usock-not-found (name why)
  (error 'usocket:ns-host-not-found-error :host-or-ip name :why why))

(defun usocket::%usock-vector (octets)
  ;; A list of octets as an (unsigned-byte 8) vector, the resolver's shape.
  (let ((vector (make-array (length octets) :element-type '(unsigned-byte 8)))
        (i 0))
    (dolist (octet octets vector)
      (setf (aref vector i) octet)
      (setq i (+ i 1)))))

(defun usocket::%usock-numeric-p (text)
  ;; Whether TEXT's last label, a final dot aside, is none, digits, or 0x and
  ;; hexadecimal digits or none.
  (let* ((end
          (if (and (> (length text) 0)
                   (char= (char text (- (length text) 1)) #\.))
              (- (length text) 1)
              (length text)))
         (dot (position #\. text :end end :from-end t))
         (label (subseq text (if dot (+ dot 1) 0) end)))
    (or (= (length label) 0) (usocket::%usock-number label 10 nil)
        (and (> (length label) 1) (char= (char label 0) #\0)
             (char-equal (char label 1) #\x)
             (or (= (length label) 2)
                 (usocket::%usock-number (subseq label 2) 16 nil))))))

(defun usocket::%usock-number (text radix count)
  ;; TEXT as ASCII digits in RADIX: its COUNT octets, high first, or nil for no
  ;; digits, another character or a number COUNT octets do not hold -- in octets,
  ;; so a wasm fixnum never overflows. A nil COUNT asks only whether TEXT is digits.
  (declare (optimize (speed 0)))
  (let ((octets (make-list (or count 0) :initial-element 0))
        (ok (> (length text) 0)))
    (dotimes (i (length text))
      (let* ((c (char text i))
             (carry (if (< (char-code c) 128) (digit-char-p c radix) nil)))
        (if carry
            (do ((cell octets (cdr cell)))
                ((null cell))
              (let ((n (+ (* (car cell) radix) carry)))
                (rplaca cell (logand n 255))
                (setq carry (ash n -8))))
            (setq ok nil))
        (if (and count carry (> carry 0)) (setq ok nil))))
    (if ok (if count (nreverse octets) t) nil)))

(defun usocket::%usock-split (text char)
  ;; TEXT's fields between CHARs, empty ones included.
  (let ((fields nil) (start 0))
    (do ((at (position char text) (position char text :start start)))
        ((null at) (nreverse (cons (subseq text start) fields)))
      (setq fields (cons (subseq text start at) fields))
      (setq start (+ at 1)))))

(defun usocket::%usock-ipv4 (text)
  ;; POSIX inet_addr's forms -- a, a.b, a.b.c, a.b.c.d, each part decimal, octal
  ;; after a 0 or hexadecimal after 0x, the last filling the octets left -- as four
  ;; octets, or nil.
  (declare (optimize (speed 0)))
  (let ((parts (usocket::%usock-split text #\.)) (octets nil))
    (if (<= (length parts) 4)
        (do ((rest parts (cdr rest)))
            ((or (null rest) (eq octets :bad)) (if (eq octets :bad) nil octets))
          (let* ((part (car rest))
                 (count (if (cdr rest) 1 (- 5 (length parts))))
                 (number
                  (cond ((and (> (length part) 1) (char= (char part 0) #\0)
                              (char-equal (char part 1) #\x))
                         (usocket::%usock-number (subseq part 2) 16 count))
                        ((and (> (length part) 0) (char= (char part 0) #\0))
                         (usocket::%usock-number part 8 count))
                        (t (usocket::%usock-number part 10 count)))))
            (setq octets (if number (append octets number) :bad))))
        nil)))

(defun usocket::%usock-ipv6 (text)
  ;; RFC 4291 section 2.2's forms, then perhaps % and a scope in digits that fits
  ;; 32 bits, which the octets do not hold, as sixteen octets, or nil.
  (declare (optimize (speed 0)))
  (let* ((cut (or (position #\% text) (length text)))
         (address (subseq text 0 cut))
         (gap
          (do ((i 0 (+ i 1)))
              ((or (>= (+ i 1) (length address))
                   (and (char= (char address i) #\:)
                        (char= (char address (+ i 1)) #\:)))
               (if (< (+ i 1) (length address)) i nil))))
         (head
          (usocket::%usock-groups (if gap (subseq address 0 gap) address)
                                  (not gap)))
         (tail
          (if gap (usocket::%usock-groups (subseq address (+ gap 2)) t) nil)))
    (if (and
         (or (= cut (length text))
             (usocket::%usock-number (subseq text (+ cut 1)) 10 4)) (listp head)
         (listp tail)
         (if gap (<= (+ (length head) (length tail)) 14) (= (length head) 16)))
        (append head
         (make-list (- 16 (length head) (length tail)) :initial-element 0) tail)
        nil)))

(defun usocket::%usock-groups (text quad)
  ;; The octets of TEXT's groups between colons, one to four hexadecimal digits
  ;; each -- the last perhaps a dotted quad in decimal where QUAD -- or :bad.
  (declare (optimize (speed 0)))
  (let ((octets nil))
    (if (> (length text) 0)
        (do ((fields (usocket::%usock-split text #\:) (cdr fields)))
            ((or (null fields) (eq octets :bad)))
          (let* ((field (car fields))
                 (more
                  (if (and quad (null (cdr fields)) (find #\. field))
                      (usocket::%usock-quad field)
                      (if (<= (length field) 4)
                          (usocket::%usock-number field 16 2)
                          nil))))
            (setq octets (if more (append octets more) :bad)))))
    octets))

(defun usocket::%usock-quad (text)
  ;; A dotted quad in decimal, no part led by a 0 but 0 itself, as four octets, or
  ;; nil.
  (declare (optimize (speed 0)))
  (let ((parts (usocket::%usock-split text #\.)) (octets nil))
    (if (= (length parts) 4)
        (dolist (part parts octets)
          (let ((number
                 (if (and (<= (length part) 3)
                          (or (= (length part) 1) (char/= (char part 0) #\0)))
                     (usocket::%usock-number part 10 1)
                     nil)))
            (setq octets
             (if (and number (listp octets)) (append octets number) :bad))))
        nil)
    (if (listp octets) octets nil)))
