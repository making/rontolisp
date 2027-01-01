;;; The text of the radix directives ~X, ~O, ~B and ~nR. Both format paths call
;;; it, so this file is injected beside the renderer AND into a program whose
;;; literal controls spell one of them (FormatRenderer.radixDefuns). Only
;;; built-ins are called, as in format-float.lisp.

;;; A rational in the radix, uppercase digits (48 = #\0, 55 = #\A - 10) after a
;;; minus sign; a ratio is its numerator, a slash and its denominator. Anything
;;; else prints as if by ~A (CLHS 22.3.2).
(defun %fmt-radix-text (n base)
  (declare (optimize (speed 1)))
  (cond ((integerp n)
         (let ((m (abs n)) (s ""))
           (while (> m 0)
             (let ((d (mod m base)))
               (setq s
                     (%string-concat
                      (%string (code-char (if (< d 10) (+ 48 d) (+ 55 d)))) s)))
             (setq m (truncate (/ m base))))
           (if (= n 0) "0" (if (< n 0) (%string-concat "-" s) s))))
        ((rationalp n)
         (%string-concat (%fmt-radix-text (numerator n) base)
          (%string-concat "/" (%fmt-radix-text (denominator n) base))))
        (t (%princ-piece n))))
