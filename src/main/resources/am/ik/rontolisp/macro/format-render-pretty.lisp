;;; The renderer's pretty-printing arms: ~<...~:> is a logical block, ~_ a
;;; conditional newline, ~I an indentation, ~T in a block a tab (CLHS 22.3.5,
;;; 22.3.6.1), written as the pretty printer's markers and laid out by its
;;; %pp-layout (eval/pretty-printer.lisp) where the text is written. A program
;;; carries these only beside the pretty printer; any other gets
;;; format-render-pretty-stub.lisp.
;;;
;;; %pp-pretty is true while the text being rendered goes to a pretty stream or
;;; into a logical block: there a directive writes its marker, elsewhere it does
;;; what it does on a stream that is no pretty stream.

;;; The rendered text, its logical blocks laid out from column 0.
(defun %fmt-render (ctrl args)
  (let ((%pp-pretty nil)) (%fmt-finish (%fmt-render-raw ctrl args "") nil)))

;;; The text to write to DESTINATION, a format destination: laid out from the
;;; destination's column, or left to the layout of the logical block in progress
;;; when the destination is a pretty stream.
(defun %fmt-render-to (ctrl args destination)
  (let ((stream (if (eq destination t) *standard-output* destination)))
    (if (%pp-stream-p stream)
        (let ((%pp-pretty t)) (%fmt-render-raw ctrl args ""))
        (let ((%pp-pretty nil))
          (%fmt-finish (%fmt-render-raw ctrl args "") stream)))))

;;; TEXT laid out from STREAM's column (0 for nil) when it holds a marker. The
;;; column is asked only then: a string stream's costs a copy of its text.
(defun %fmt-finish (text stream)
  (if (%pp-marked-p text)
      (%pp-layout text (if stream (%pp-column stream) 0))
      text))

;;; The function formatter makes: renders CTRL over ARGS to STREAM and answers the
;;; arguments it did not consume.
(defun %fmt-apply (stream ctrl args)
  (let* ((target (%pp-target stream))
         (pretty (%pp-stream-p target))
         (r
          (let ((%pp-pretty pretty))
            (%fmt-run ctrl 0 (length ctrl) (%fmt-args args) 0 ""))))
    (write-string (if pretty (nth 0 r) (%fmt-finish (nth 0 r) target)) stream)
    (nthcdr (nth 1 r) args)))

;;; OUT with a marker of kind K appended: its kind character, then the numbers
;;; it carries.
(defun %fmt-pp-mark (out k kind numbers)
  (let ((s (make-string-output-stream)))
    (write-string out s)
    (%pp-emit s k kind numbers)
    (%string-stream-piece s)))

(defun %fmt-pp-tab (out kind params)
  (%fmt-pp-mark out 5 kind (list (%fmt-int params 0 1) (%fmt-int params 1 1))))

;;; ~&, ~T, ~_ and ~I. In a logical block (or on a pretty stream) they are the
;;; pretty printer's: ~_ pprint-newline (~_ linear, ~:_ fill, ~@_ miser, ~:@_
;;; mandatory), ~I pprint-indent (~nI block, ~n:I current), ~T pprint-tab (~:T
;;; section, ~@T line-relative), each with no effect while *print-pretty* is nil;
;;; a ~& there asks the column the layout leaves, and so does a ~T or ~& after a
;;; laid out block. Elsewhere ~_, ~I and ~:T do nothing and ~T and ~& measure the
;;; text rendered so far.
(defun %fmt-pretty-directive (out params colon at d)
  (cond
   ((char= d #\_)
    (if (and %pp-pretty *print-pretty*)
        (%fmt-pp-mark out 3
                      (cond ((and colon at) #\M) (colon #\f) (at #\m) (t #\l))
                      nil)
        out))
   ((char= d #\i)
    (if (and %pp-pretty *print-pretty*)
        (%fmt-pp-mark out 4 (if colon #\c #\b) (list (%fmt-int params 0 0)))
        out))
   ((char= d #\&)
    (let ((n (%fmt-int params 0 1)))
      (if (and (> n 0) (or %pp-pretty (%pp-marked-p out)))
          (%fmt-cat (%fmt-pp-mark out 6 #\& nil)
                    (%fmt-float-repeat (string #\Newline) (- n 1)))
          (%fmt-fresh out n))))
   (colon (if (and %pp-pretty *print-pretty*)
              (%fmt-pp-tab out (if at #\S #\s) params)
              out))
   (%pp-pretty (if *print-pretty* (%fmt-pp-tab out (if at #\L #\l) params) out))
   ((%pp-marked-p out) (%fmt-pp-tab out (if at #\L #\l) params))
   (t (%fmt-tab out (%fmt-int params 0 1) (%fmt-int params 1 1) at))))

;;; ~<...~:>: pprint-logical-block over the argument (CLHS 22.3.5.2). A non-list
;;; argument prints as write prints it, without the prefix and the suffix. At
;;; most three segments, the prefix and the suffix constant strings.
(defun %fmt-logical-block (ctrl all out segs i after colon at per-line fill)
  (if (or (> (length segs) 3)
          (and (cdr segs) (%fmt-spells-directive-p ctrl (car segs)))
          (and (cddr segs) (%fmt-spells-directive-p ctrl (nth 2 segs))))
      (error
       "format: a logical block's prefix and suffix are constant strings, and it has at most three segments"))
  (let* ((n (length segs))
         (body (if (> n 1) (nth 1 segs) (nth 0 segs)))
         (pre (if (> n 1) (nth 0 segs) nil))
         (suf (if (> n 2) (nth 2 segs) nil))
         (arg (if at nil (%fmt-arg all i #\<))))
    (if (and (not at) (not (listp arg)))
        (list (%fmt-cat out
               (if *print-escape* (%prin1-piece arg) (%princ-piece arg))) after
              (+ i 1) nil)
        (let* ((items (if at all (%fmt-args arg)))
               (start (if at i 0))
               (r
                (let ((%pp-pretty t))
                  (if fill
                      (let ((filled
                             (%fmt-fill-body ctrl (nth 0 body) (nth 1 body))))
                        (%fmt-run filled 0 (length filled) items start ""))
                      (%fmt-run ctrl (nth 0 body) (nth 1 body) items start
                                ""))))
               (prefix
                (if pre
                    (nth 0
                         (%fmt-run ctrl (nth 0 pre) (nth 1 pre) items start ""))
                    (if colon "(" "")))
               (suffix
                (if suf
                    (nth 0
                         (%fmt-run ctrl (nth 0 suf) (nth 1 suf) items start ""))
                    (if colon ")" ""))))
          (list (concatenate 'string out (string (%pp-mark (if per-line 1 0)))
                             prefix (string (%pp-mark 15)) (nth 0 r)
                             (string (%pp-mark 2)) suffix
                             (string (%pp-mark 15))) after
                (if at (nth 1 r) (+ i 1)) nil)))))

;;; The body of a ~<...~:@> block with a ~:_ after each group of blanks in its
;;; text, a nested directive's text included but for a case conversion's, and
;;; not after the blanks a ~<newline> skips (CLHS 22.3.5.2; SBCL's reading).
(defun %fmt-fill-body (ctrl start end)
  (let ((out (make-string-output-stream)) (p start))
    (while (< p end)
      (let ((c (char ctrl p)))
        (cond ((char= c #\~)
               (let* ((tk (%fmt-token ctrl (+ p 1) end nil 0))
                      (d (nth 4 tk))
                      (q
                       (cond ((char= d #\()
                              (%fmt-after ctrl
                                          (%fmt-match ctrl (nth 0 tk) end #\))
                                          end))
                             ((char= d #\/)
                              (+ (%fmt-slash-end ctrl (nth 0 tk) end) 1))
                             (t (nth 0 tk)))))
                 (write-string (subseq ctrl p (min q end)) out)
                 (setq p (min q end))
                 (when (and (char= d #\Newline) (not (nth 2 tk)))
                   (while (and (< p end) (char= (char ctrl p) #\Space))
                     (write-char #\Space out)
                     (setq p (+ p 1))))))
              ((char= c #\Space)
               (while (and (< p end) (char= (char ctrl p) #\Space))
                 (write-char #\Space out)
                 (setq p (+ p 1)))
               (write-string "~:_" out))
              (t
               (write-char c out)
               (setq p (+ p 1))))))
    (%string-stream-piece out)))

(defun %fmt-spells-directive-p (ctrl seg)
  (let ((p (nth 0 seg)) (end (nth 1 seg)) (found nil))
    (while (and (< p end) (not found))
      (if (char= (char ctrl p) #\~) (setq found t) (setq p (+ p 1))))
    found))
