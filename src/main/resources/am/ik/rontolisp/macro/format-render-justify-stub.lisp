;;; The stand-in for the renderer's justification arm
;;; (format-render-justify.lisp) in a compiled program none of whose control
;;; strings spells a justification: a control that arrives at run time with one
;;; renders its clauses one after another, unpadded.
(defun %fmt-justify (ctrl end all out segs i after params colon at pos close)
  (declare (ignore end params colon at pos close))
  (let ((acc out) (cur i) (rest segs))
    (while rest
      (let ((r
             (%fmt-run ctrl (nth 0 (car rest)) (nth 1 (car rest)) all cur acc)))
        (setq acc (nth 0 r))
        (setq cur (nth 1 r))
        (setq rest (cdr rest))))
    (list acc after cur nil)))
