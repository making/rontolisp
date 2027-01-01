;;; The renderer's justification arm, ~mincol,colinc,minpad,padchar<...~>
;;; (CLHS 22.3.6.2). A compiled program carries it where a control string the
;;; compile sees spells a justification; any other gets
;;; format-render-justify-stub.lisp.

;;; The clauses processed to their end -- a ~^ ends the processing -- justified
;;; in a field. With ~:; after the first clause, that clause's text goes in front
;;; of the rest only when the rest does not fit on the line: within the
;;; separator's second parameter, 72 by default, keeping its first parameter's
;;; count of columns spare. A justification holds no ~W, ~_, ~I, ~:T or logical
;;; block, nor does any control whose justification spells ~:;.
(defun %fmt-justify (ctrl end all out segs i after params colon at pos close)
  (let ((overflow (and (cdr segs) (nth 2 (nth 1 segs)))))
    (if (%fmt-pretty-in-p ctrl (if overflow 0 pos)
                          (if overflow (length ctrl) close))
        (error
         "format: a justification takes no logical block and no W, underscore, I or colon T directive"))
    (let ((texts nil) (cur i) (rest segs) (stop nil))
      (while (and rest (not stop))
        (let ((r
               (%fmt-run ctrl (nth 0 (car rest)) (nth 1 (car rest)) all cur
                         "")))
          (setq cur (nth 1 r))
          (if (nth 2 r) (setq stop t) (setq texts (cons (nth 0 r) texts)))
          (setq rest (cdr rest))))
      (setq texts (reverse texts))
      (let ((text
             (%fmt-justified (if (and overflow texts) (cdr texts) texts)
                             (%fmt-int params 0 0) (%fmt-int params 1 1)
                             (%fmt-int params 2 0) (%fmt-pad-char params 3 " ")
                             colon at)))
        (if (and overflow texts)
            (let ((sep
                   (nth 1
                        (%fmt-token ctrl (+ (nth 1 (car segs)) 1) end nil 0))))
              (list (%fmt-cat out
                              (if (> (+ (%fmt-column out) (length text)
                                        (%fmt-int sep 0 0)) (%fmt-int sep 1 72))
                                  (%fmt-cat (car texts) text)
                                  text)) after cur nil))
            (list (%fmt-cat out text) after cur nil))))))

;;; The segments in a field at least MINCOL wide, else MINCOL plus the fewest
;;; COLINCs that hold them with MINPAD pad characters in each gap. The gaps are
;;; those between the segments, one before the first with :, one after the last
;;; with @; a lone segment without either is right-justified, with no MINPAD in
;;; front. Padding that does not divide evenly goes to the last gaps, as SBCL
;;; puts it.
(defun %fmt-justified (texts mincol colinc minpad pad colon at)
  (let* ((n (length texts))
         (lone (and (= n 1) (not colon) (not at)))
         (before (or colon lone))
         (gaps (+ (if (> n 1) (- n 1) 0) (if before 1 0) (if at 1 0)))
         (inc (if (< colinc 1) 1 colinc))
         (len 0))
    (dolist (s texts) (setq len (+ len (length s))))
    (let* ((need (+ len (* (if lone 0 gaps) minpad)))
           (width
            (if (<= need mincol)
                mincol
                (+ mincol (* inc (floor (+ (- need mincol) (- inc 1)) inc)))))
           (base (if (> gaps 0) (floor (- width len) gaps) 0))
           ;; the gaps from this one on take one pad character more
           (wide (if (> gaps 0) (- gaps (- (- width len) (* base gaps))) 0))
           (acc "")
           (k 0)
           (first t))
      (when before
        (setq acc (%fmt-float-repeat pad (+ base (if (>= k wide) 1 0))))
        (setq k 1))
      (dolist (s texts)
        (if first
            (setq first nil)
            (progn
              (setq acc
                    (%fmt-cat acc
                     (%fmt-float-repeat pad (+ base (if (>= k wide) 1 0)))))
              (setq k (+ k 1))))
        (setq acc (%fmt-cat acc s)))
      (if at
          (setq acc
                (%fmt-cat acc
                 (%fmt-float-repeat pad (+ base (if (>= k wide) 1 0))))))
      acc)))

;;; Whether ctrl[pos, end) spells ~W, ~_, ~I, ~:T or a logical block.
(defun %fmt-pretty-in-p (ctrl pos end)
  (let ((p pos) (found nil))
    (while (and (< p end) (not found))
      (if (char= (char ctrl p) #\~)
          (let* ((tk (%fmt-token ctrl (+ p 1) end nil 0))
                 (d (char-downcase (nth 4 tk))))
            (cond
             ((or (char= d #\w) (char= d #\_) (char= d #\i)
                  (and (nth 2 tk) (char= d #\t)))
              (setq found t))
             ((char= d #\<)
              (let ((close
                     (nth 1 (%fmt-clauses-until ctrl (nth 0 tk) end #\>))))
                (if (and (< close end)
                         (nth 2 (%fmt-token ctrl (+ close 1) end nil 0)))
                    (setq found t)
                    (setq p (+ p 1)))))
             ((char= d #\/) (setq p (+ (%fmt-slash-end ctrl (nth 0 tk) end) 1)))
             (t (setq p (nth 0 tk)))))
          (setq p (+ p 1))))
    found))
