;;; words -- split a generated text into words and tally them in an alist.
;;;
;;; Strings, SUBSEQ, POSITION, STRING= and ASSOC on a short list, over a text
;;; built with CONCATENATE. Character and list work rather than numbers.
(declaim (optimize (speed 1) (safety 1) (debug 0)))

(defparameter *vocab* '("alpha" "beta" "gamma" "delta" "epsilon" "zeta" "eta" "theta"))

(defun make-text (n)
  (let ((parts '()))
    (dotimes (i n)
      (push (nth (mod (* i 7) (length *vocab*)) *vocab*) parts))
    (let ((text ""))
      (dolist (p parts text)
        (setq text (concatenate 'string text p " "))
        (when (> (length text) 4000) (return text))))))

(defun tally (text)
  (let ((table '()) (start 0))
    (loop
      (let ((end (position #\Space text :start start)))
        (unless end (return))
        (let* ((w (subseq text start end))
               (cell (assoc w table :test #'string=)))
          (if cell (incf (cdr cell)) (push (cons w 1) table)))
        (setq start (1+ end))))
    table))

(defun bench ()
  (let ((total 0) (text (make-text 1000)))
    (dotimes (i 600)
      (dolist (cell (tally text))
        (setq total (+ total (cdr cell) (length (car cell))))))
    total))

;; Same footer as every benchmark: run BENCH once, print the answer and the
;; milliseconds it took on one line the harness parses.
(let* ((start (get-internal-real-time))
       (answer (bench))
       (elapsed (- (get-internal-real-time) start)))
  (format t "result=~a ms=~a~%" answer
          (round (* 1000 elapsed) internal-time-units-per-second)))
