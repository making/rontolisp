;;; The pretty printer's layout (CLHS 22.2.1): what a logical block, its
;;; conditional newlines, indentations and tabs print as, decided from the margins.
;;;
;;; A logical block opened on a stream that is no pretty stream writes into a
;;; fresh string output stream, the pretty stream, which every operator inside the
;;; block writes into too; %pp-streams holds the pretty streams of the blocks in
;;; progress. The operators write markers among the text: Unicode noncharacters
;;; U+FDD0..U+FDDF, which are never assigned to a character.
;;;   M0 prefix M15        a logical block starts, with a plain prefix
;;;   M1 prefix M15        a logical block starts, with a per-line prefix
;;;   M2 suffix M15        the logical block ends
;;;   M3 kind              a conditional newline: l linear, f fill, m miser,
;;;                        M mandatory
;;;   M4 kind N            an indentation: b block, c current
;;;   M5 kind C I          a tab: l line, s section, L line-relative,
;;;                        S section-relative; C colnum, I colinc
;;;   M6 &                 a fresh line: an unconditional newline unless the line
;;;                        is empty (format's ~&)
;;; A number N, C or I is one character of the private use area (%pp-number). A
;;; #\Newline in the text is an unconditional newline. When the outermost block
;;; ends, %pp-layout decides where its lines break and writes the text to the
;;; stream the block was opened on. Where a choice is not the standard's, the
;;; answer is SBCL's, measured (.kb/pretty-printer.md).

(defun %pp-mark (k) (code-char (+ 64976 k)))

(defun %pp-mark-code (c)
  (let ((k (- (char-code c) 64976))) (if (and (>= k 0) (< k 16)) k nil)))

;;; A count of columns as one character, U+EC00 standing for 0: within the
;;; private use area for any count in [-3000, 3000], where a larger one is held.
(defun %pp-number (n) (code-char (+ 60416 (max -3000 (min 3000 n)))))

(defun %pp-number-of (c) (- (char-code c) 60416))

;;; Whether text holds a marker.
(defun %pp-marked-p (text)
  (let ((i 0) (n (length text)) (found nil))
    (declare (type (integer 0 1000000000) i n))
    (while (and (< i n) (not found))
      (if (%pp-mark-code (char text i)) (setq found t))
      (setq i (+ i 1)))
    found))

;;; The stream an output stream designator names.
(defun %pp-target (designator)
  (cond ((null designator) *standard-output*)
        ((eq designator t) *terminal-io*)
        (t designator)))

(defun %pp-stream-p (stream)
  (if (and stream %pp-streams (member stream %pp-streams)) t nil))

;;; The column a stream is at: a string output stream's from its text, any other
;;; stream's 0, as CLHS 22.2.1.5 takes the left margin when the column cannot be
;;; determined.
(defun %pp-column (stream)
  (if (and stream (not (eq stream t)) (typep stream 'string-stream))
      (let* ((text (%string-stream-piece stream)) (i (length text)))
        (declare (type (integer 0 1000000000) i))
        (write-string text stream)
        (while (and (> i 0) (char/= (char text (- i 1)) #\Newline))
          (setq i (- i 1)))
        (- (length text) i))
      0))

;;; A logical block starts on the stream the designator names: the stream itself
;;; when it is a pretty stream, else a fresh one. Answers the pretty stream.
(defun %pp-start (designator prefix per-line-p)
  (let* ((target (%pp-target designator))
         (stream (if (%pp-stream-p target) target (make-string-output-stream))))
    (write-char (%pp-mark (if per-line-p 1 0)) stream)
    (write-string prefix stream)
    (write-char (%pp-mark 15) stream)
    stream))

;;; The logical block on STREAM ends. The outermost one writes its laid out text
;;; to the stream it was opened on.
(defun %pp-end (designator stream suffix)
  (let ((target (%pp-target designator)))
    (write-char (%pp-mark 2) stream)
    (write-string suffix stream)
    (write-char (%pp-mark 15) stream)
    (unless (eq stream target)
      (write-string
       (%pp-layout (%string-stream-piece stream) (%pp-column target)) target))
    nil))

;;; Writes a marker of kind K onto a pretty stream: its kind character, then the
;;; numbers it carries.
(defun %pp-emit (stream k kind numbers)
  (write-char (%pp-mark k) stream)
  (write-char kind stream)
  (dolist (n numbers) (write-char (%pp-number n) stream))
  nil)

;;; ---------------------------------------------------------------- the tokens

;;; The index of the terminator at or after i.
(defun %pp-field-end (text i n)
  (declare (type (integer 0 1000000000) i n))
  (let ((end (%pp-mark 15)))
    (while (and (< i n) (char/= (char text i) end)) (setq i (+ i 1)))
    i))

;;; The kind a marker's kind character names: its index in KINDS.
(defun %pp-kind (c kinds)
  (let ((k 0))
    (declare (type (integer 0 1000000000) k))
    (while (and (< k (length kinds)) (char/= (char kinds k) c))
      (setq k (+ k 1)))
    (if (< k (length kinds)) k 0)))

;;; The tokens of text[start, n), a vector of lists:
;;;   (0 text)                 text without a newline or a marker
;;;   (1 kind)                 a newline: 0 linear, 1 fill, 2 miser, 3 mandatory,
;;;                            4 unconditional
;;;   (2 prefix per-line-p)    a block starts
;;;   (3 suffix)               a block ends
;;;   (4 kind n)               an indentation: 0 block, 1 current
;;;   (5 kind colnum colinc)   a tab: 0 line, 1 section, 2 line-relative,
;;;                            3 section-relative
;;;   (6)                      a fresh line
(defun %pp-tokens (text start n)
  (declare (type (integer 0 1000000000) start n))
  (let ((acc nil) (count 0) (i start) (from start))
    (declare (type (integer 0 1000000000) count i from))
    (while (< i n)
      (let* ((c (char text i))
             (k (if (char= c #\Newline) -1 (%pp-mark-code c))))
        (if (null k)
            (setq i (+ i 1))
            (progn
              (when (< from i)
                (setq acc (cons (list 0 (subseq text from i)) acc))
                (setq count (+ count 1)))
              (cond ((< k 0)
                     (setq acc (cons (list 1 4) acc))
                     (setq i (+ i 1)))
                    ((< k 3)
                     (let ((e (%pp-field-end text (+ i 1) n)))
                       (setq acc
                             (cons (if (= k 2)
                                       (list 3 (subseq text (+ i 1) e))
                                       (list 2 (subseq text (+ i 1) e) (= k 1)))
                                   acc))
                       (setq i (+ e 1))))
                    ((= k 3)
                     (setq acc
                      (cons (list 1 (%pp-kind (char text (+ i 1)) "lfmM")) acc))
                     (setq i (+ i 2)))
                    ((= k 4)
                     (setq acc
                           (cons (list 4 (%pp-kind (char text (+ i 1)) "bc")
                                       (%pp-number-of (char text (+ i 2))))
                                 acc))
                     (setq i (+ i 3)))
                    ((= k 5)
                     (setq acc
                           (cons (list 5 (%pp-kind (char text (+ i 1)) "lsLS")
                                       (%pp-number-of (char text (+ i 2)))
                                       (%pp-number-of (char text (+ i 3))))
                                 acc))
                     (setq i (+ i 4)))
                    ((= k 6)
                     (setq acc (cons (list 6) acc))
                     (setq i (+ i 2)))
                    (t
                     (setq acc (cons (list 0 "") acc))
                     (setq i (+ i 1))))
              (setq count (+ count 1))
              (setq from i)))))
    (when (< from n)
      (setq acc (cons (list 0 (subseq text from n)) acc))
      (setq count (+ count 1)))
    (let ((toks (make-array count)))
      (while acc
        (setq count (- count 1))
        (setf (aref toks count) (car acc))
        (setq acc (cdr acc)))
      toks)))

;;; ---------------------------------------------------------------- the layout

;;; The column a tab token moves column COL to, SEC being where its section starts
;;; (CLHS 22.3.6.1: ~T, ~@T, ~:T, ~:@T).
(defun %pp-tab-to (tok col sec)
  (declare (type (integer -1000000000 1000000000) col sec))
  (let* ((kind (cadr tok))
         (colnum (caddr tok))
         (colinc (cadddr tok))
         (base (if (or (= kind 1) (= kind 3)) sec 0))
         (c (- col base)))
    (declare (type (integer 0 3) kind) (type (integer -3000 3000) colnum colinc)
             (type (integer -1000000000 1000000000) base c))
    (+ base
       (if (>= kind 2)
           (let ((p (+ c colnum)))
             (if (and (> colinc 0) (/= (mod p colinc) 0))
                 (+ p (- colinc (mod p colinc)))
                 p))
           (cond ((< c colnum) colnum)
                 ((< colinc 1) c)
                 (t (+ c (- colinc (mod (- c colnum) colinc)))))))))

;;; For each token, the end of the section that starts there -- for a newline the
;;; section after it, for a block start the block's own -- which is the first later
;;; newline at the same or a lesser depth; and the running count of the newlines
;;; that always break.
(defun %pp-sections (toks)
  (let* ((n (length toks))
         (ends (make-array n :initial-element n))
         (forced (make-array (+ n 1) :initial-element 0))
         (depth 0)
         (open nil)
         (i 0))
    (declare (type (integer 0 1000000000) n depth i))
    (while (< i n)
      (let* ((tok (aref toks i)) (type (car tok)))
        (setf (aref forced (+ i 1))
              (+ (aref forced i) (if (and (= type 1) (>= (cadr tok) 3)) 1 0)))
        (cond ((= type 1)
               (let ((keep nil))
                 (dolist (o open)
                   (if (<= depth (cdr o))
                       (setf (aref ends (car o)) i)
                       (setq keep (cons o keep))))
                 (setq open (cons (cons i depth) (nreverse keep)))))
              ((= type 2)
               (setq open (cons (cons i depth) open))
               (setq depth (+ depth 1)))
              ((= type 3) (setq depth (- depth 1)))))
      (setq i (+ i 1)))
    (cons ends forced)))

;;; The column tokens [a, b) end at printed on one line from column COL, or one
;;; past MARGIN as soon as they cannot. A tab's blanks count only once something
;;; printable follows them: blanks a break would drop take no room.
(defun %pp-flat (toks a b col sec margin)
  (declare (type (integer 0 1000000000) a b)
           (type (integer -1000000000 1000000000) col sec margin))
  (let ((i a) (secs (list sec)) (at col))
    (declare (type (integer 0 1000000000) i)
             (type (integer -1000000000 1000000000) at))
    (while (and (< i b) (<= col margin))
      (let* ((tok (aref toks i)) (type (car tok)))
        (cond ((= type 5) (setq at (%pp-tab-to tok at (car secs))))
              ((= type 1) (setf (car secs) at))
              ((or (= type 0) (= type 2) (= type 3))
               (if (> (length (cadr tok)) 0)
                   (setq col (+ at (length (cadr tok))) at col))
               (if (= type 2) (setq secs (cons at secs)))
               (if (and (= type 3) (cdr secs)) (setq secs (cdr secs))))))
      (setq i (+ i 1)))
    col))

(defun %pp-pad (line col to)
  (declare (type (integer -1000000000 1000000000) col to))
  (while (< col to)
    (write-char #\Space line)
    (setq col (+ col 1)))
  col)

;;; TEXT without its trailing blanks.
(defun %pp-trim (text)
  (let ((i (length text)))
    (declare (type (integer 0 1000000000) i))
    (while (and (> i 0) (char= (char text (- i 1)) #\Space)) (setq i (- i 1)))
    (subseq text 0 i)))

;;; The suffix of each block start token, for *print-lines*.
(defun %pp-suffixes (toks)
  (let ((stack nil)
        (n (length toks))
        (i 0)
        (res (make-array (length toks) :initial-element "")))
    (declare (type (integer 0 1000000000) n i))
    (while (< i n)
      (let ((tok (aref toks i)))
        (cond ((= (car tok) 2) (setq stack (cons i stack)))
              ((and (= (car tok) 3) stack)
               (setf (aref res (car stack)) (cadr tok))
               (setq stack (cdr stack)))))
      (setq i (+ i 1)))
    res))

;;; Lays the tokens out from column C0 onto OUT. A block frame is
;;;   #(start-col first-col indent per-line-prefix miser-p suffix broken-p
;;;     breaks-at-last-newline section-col)
;;; where BROKEN-P says the block's section cannot be printed on one line.
(defun %pp-layout-tokens (toks out c0 margin miser lines)
  (declare (type (integer -1000000000 1000000000) c0 margin))
  (let* ((sections (%pp-sections toks))
         (ends (car sections))
         (forced (cdr sections))
         (sufs (%pp-suffixes toks))
         (n (length toks))
         (line (make-string-output-stream))
         (col c0)
         (nlines 1)
         (brk 0)
         (frames nil)
         (i 0)
         (done nil))
    (declare (type (integer 0 1000000000) n nlines brk i)
             (type (integer -1000000000 1000000000) col))
    (while (and (< i n) (not done))
      (let* ((tok
              (let ((k (aref toks i)))
                (if (and (= (car k) 6) (> col 0)) '(1 4) k)))
             (type (car tok))
             (f (car frames)))
        (cond ((= type 0)
               (write-string (cadr tok) line)
               (setq col (+ col (length (cadr tok)))))
              ((= type 6))
              ((= type 2)
               (let ((start col)
                     (broken
                      (or (> (aref forced (aref ends i)) (aref forced (+ i 1)))
                          (> (%pp-flat toks i (aref ends i) col
                                       (if f (aref f 8) col) margin) margin))))
                 (write-string (cadr tok) line)
                 (setq col (+ col (length (cadr tok))))
                 (setq frames
                       (cons (vector start col col
                                     (if (caddr tok) (cadr tok) nil)
                                     (and miser (<= (- margin col) miser) t)
                                     (aref sufs i) broken brk col) frames))))
              ((= type 3)
               (write-string (cadr tok) line)
               (setq col (+ col (length (cadr tok))))
               (setq frames (cdr frames)))
              ((= type 4)
               (if (and f (not (aref f 4)))
                   (setf (aref f 2)
                         (+ (caddr tok) (if (= (cadr tok) 0) (aref f 1) col)))))
              ((= type 5)
               (setq col
                (%pp-pad line col (%pp-tab-to tok col (if f (aref f 8) 0)))))
              (t (let* ((kind (cadr tok))
                        (breakp
                         (cond ((= kind 4) t)
                               ((null f) nil)
                               ((= kind 3) t)
                               ((= kind 0) (aref f 6))
                               ((= kind 2) (and (aref f 4) (aref f 6)))
                               (t (or (> (aref forced (aref ends i))
                                         (aref forced (+ i 1)))
                                      (> (%pp-flat toks (+ i 1) (aref ends i)
                                                   col col margin) margin)
                                      (> brk (aref f 7))
                                      (and (aref f 4) (aref f 6)))))))
                   (cond ((not breakp) (if f (setf (aref f 8) col)))
                         ((and f lines (>= nlines lines))
                          (let ((text (%string-stream-piece line)))
                            (write-string (if (= kind 4) text (%pp-trim text))
                                          out)
                            (write-string " .." out)
                            (dolist (g frames) (write-string (aref g 5) out))
                            (setq done t)))
                         (t
                          (let ((text (%string-stream-piece line)))
                            (write-string (if (= kind 4) text (%pp-trim text))
                                          out)
                            (write-char #\Newline out))
                          (setq nlines (+ nlines 1))
                          (setq brk (+ brk 1))
                          (setq col 0)
                          (dolist (g (reverse frames))
                            (when (aref g 3)
                              (setq col (%pp-pad line col (aref g 0)))
                              (write-string (aref g 3) line)
                              (setq col (+ col (length (aref g 3))))))
                          (when (and f (/= kind 4))
                            (setq col
                                  (%pp-pad line col
                                   (if (aref f 4) (aref f 1) (aref f 2))))
                            (setf (aref f 7) brk))
                          (if f (setf (aref f 8) col))))))))
      (setq i (+ i 1)))
    (unless done (write-string (%string-stream-piece line) out))
    col))

;;; TEXT with every outermost block laid out from column C0 under the printer's
;;; margins. A marker outside any block has no effect; a tab outside one moves
;;; the column as format's ~T does.
(defun %pp-layout (text c0)
  (let ((out (make-string-output-stream)))
    (%pp-layout-tokens (%pp-tokens text 0 (length text)) out c0
                       (min (or *print-right-margin* 80) 1000000000)
                       *print-miser-width* *print-lines*)
    (get-output-stream-string out)))
