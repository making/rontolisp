;;; The stand-in for the renderer's pretty-printing arms
;;; (format-render-pretty.lisp) in a compiled program that carries no pretty
;;; printer: no control string the compile sees spells ~_, ~I, ~:T or ~<...~:>,
;;; and nothing names a pretty-printing operator. A control that arrives at run
;;; time with one of them renders as on a stream that is no pretty stream: the
;;; logical block is its prefix, body and suffix on one line, ~:@_ a newline,
;;; and ~_, ~I and ~:T nothing.

(defun %fmt-render (ctrl args) (%fmt-render-raw ctrl args ""))

(defun %fmt-render-to (ctrl args destination)
  (declare (ignore destination))
  (%fmt-render-raw ctrl args ""))

;;; The function formatter makes: renders CTRL over ARGS to STREAM and answers the
;;; arguments it did not consume.
(defun %fmt-apply (stream ctrl args)
  (let ((r (%fmt-run ctrl 0 (length ctrl) (%fmt-args args) 0 "")))
    (write-string (nth 0 r) stream)
    (nthcdr (nth 1 r) args)))

(defun %fmt-pretty-directive (out params colon at d)
  (cond ((char= d #\&) (%fmt-fresh out (%fmt-int params 0 1)))
        ((char= d #\t)
         (if colon
             out
             (%fmt-tab out (%fmt-int params 0 1) (%fmt-int params 1 1) at)))
        ((and (char= d #\_) colon at *print-pretty*)
         (%fmt-cat out (string #\Newline)))
        (t out)))

(defun %fmt-logical-block (ctrl all out segs i after colon at per-line fill)
  (declare (ignore per-line fill))
  (let* ((n (length segs))
         (body (if (> n 1) (nth 1 segs) (nth 0 segs)))
         (pre (if (> n 1) (nth 0 segs) nil))
         (suf (if (> n 2) (nth 2 segs) nil))
         ;; Without @ the block's arguments are the elements of ONE argument.
         (items (if at all (%fmt-args (%fmt-arg all i #\<))))
         (start (if at i 0))
         ;; A ~:< block's prefix and suffix default to "(" and ")".
         (opened
          (cond
           (pre (nth 0 (%fmt-run ctrl (nth 0 pre) (nth 1 pre) items start out)))
           (colon (%fmt-cat out "("))
           (t out)))
         (r (%fmt-run ctrl (nth 0 body) (nth 1 body) items start opened))
         (text (nth 0 r)))
    (list (cond (suf (nth 0
                      (%fmt-run ctrl (nth 0 suf) (nth 1 suf) items start text)))
                (colon (%fmt-cat text ")"))
                (t text)) after (if at (nth 1 r) (+ i 1)) nil)))
