;;; The radix digit loop of ~x/~o/~b/~r: digits 0-9 then uppercase A-Z
;;; (48 = #\0, 55 = #\A - 10). The literal expansion calls it (twice for a
;;; ratio's numerator and denominator) and the runtime renderer's %fmt-radix
;;; does too; injected only into a program that spells a radix directive or
;;; reaches the renderer (.kb/format.md).
(defun %fmt-radix-digits (m base)
  (let ((s ""))
    (while (> m 0)
      (let ((d (mod m base)))
        (setq s
              (%string-concat
               (%string (code-char (if (< d 10) (+ 48 d) (+ 55 d)))) s)))
      (setq m (truncate (/ m base))))
    (if (string= s "") "0" s)))
