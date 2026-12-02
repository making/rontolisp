;;; The float directives that print the SHORTEST digits: ~E with neither a width
;;; nor a digit count (CLHS 22.3.3.2's free-format output) and ~G (CLHS
;;; 22.3.3.3). Both format paths call these: the literal expansion emits a call
;;; and the runtime renderer's ~E / ~G arms call them too, so this file is
;;; injected beside the renderer AND into a program whose literal controls spell
;;; one of the two (FormatRenderer.floatDefuns).
;;;
;;; The digits are the free-format printer's, which picks the same shortest
;;; round-trip digits on every backend (.kb/format.md, "The float printer"), so
;;; no digit is computed here and nothing rounds. Only built-ins are called: the
;;; renderer's own helpers are not in a program that has only a literal site.
;;; The declarations keep the index arithmetic off the integer tower on wasm-GC
;;; (a third of the code size).

;;; (digits . n) of a finite positive float a: digits without leading or trailing
;;; zeros, a = 0.digits x 10^n. The printed text is d.ddd or d.ddde[-]x, always
;;; with a point.
(defun %fmt-float-digits (a)
  (let* ((s (%princ-piece a))
         (len (length s))
         (e 0)
         (dot 0)
         (x 0))
    (declare (type (integer 0 4096) len e dot) (type (integer -4096 4096) x))
    (while (and (< e len) (not (char= (char s e) #\e)))
      (if (char= (char s e) #\.) (setq dot e))
      (setq e (+ e 1)))
    (let ((i (+ e 1)) (sign 1))
      (declare (type (integer 0 4096) i) (type (integer -1 1) sign))
      (while (< i len)
        (if (char= (char s i) #\-)
            (setq sign -1)
            (setq x (+ (* x 10) (- (char-code (char s i)) 48))))
        (setq i (+ i 1)))
      (setq x (* sign x)))
    (let* ((raw (%string-concat (subseq s 0 dot) (subseq s (+ dot 1) e)))
           (lead 0)
           (end (length raw)))
      (declare (type (integer 0 4096) lead end))
      (while (and (< lead (- end 1)) (char= (char raw lead) #\0))
        (setq lead (+ lead 1)))
      (while (and (> end (+ lead 1)) (char= (char raw (- end 1)) #\0))
        (setq end (- end 1)))
      (cons (subseq raw lead end) (+ (- dot lead) x)))))

(defun %fmt-float-zeros (n)
  (let ((out "") (k 0))
    (declare (type (integer 0 1000000) k))
    (while (< k n)
      (setq out (%string-concat out "0"))
      (setq k (+ k 1)))
    out))

;;; e[sign]exponent, the magnitude zero-padded to expdigits digits.
(defun %fmt-float-exp-suffix (e expdigits marker)
  (let ((eabs (%princ-piece (if (< e 0) (- 0 e) e))))
    (%string-concat (%string-concat (string marker) (if (< e 0) "-" "+"))
                    (%string-concat (%fmt-float-zeros (- expdigits (length eabs))) eabs))))

;;; The digits with ip of them before the point -- ip <= 0 puts -ip zeros after
;;; it -- as (integer-part . fraction).
(defun %fmt-float-split (dg ip)
  (let ((q (length dg)))
    (declare (type (integer 0 4096) q))
    (if (> ip 0)
        (if (>= q ip)
            (cons (subseq dg 0 ip) (subseq dg ip))
            (cons (%string-concat dg (%fmt-float-zeros (- ip q))) ""))
        (cons "0" (%string-concat (%fmt-float-zeros (- 0 ip)) dg)))))

;;; [sign]int.frac followed by suffix: the fraction padded with zeros to places
;;; digits when places is a number (never fewer than it has), else at least one.
(defun %fmt-float-text (dg ip places neg at suffix)
  (let* ((p (%fmt-float-split dg ip))
         (fr (cdr p))
         (fr2 (if places
                  (%string-concat fr (%fmt-float-zeros (- places (length fr))))
                  (if (= (length fr) 0) "0" fr))))
    (%string-concat (%string-concat (if neg "-" (if at "+" "")) (car p))
                    (%string-concat "." (%string-concat fr2 suffix)))))

;;; NaN and the infinities have no digits: they print as the printer prints them.
(defun %fmt-float-finite-p (a) (= (- a a) 0.0))

;;; ~E with neither w nor d: the shortest digits, k of them before the point
;;; (k <= 0: -k zeros after it), the exponent zero-padded to expdigits.
(defun %fmt-exp-free (x at expdigits marker k)
  (if (not (numberp x))
      (%princ-piece x)
      (let* ((v (* x 1.0)) (neg (< v 0.0)) (a (if neg (- 0.0 v) v)))
        (cond ((= a 0.0)
               (%fmt-float-text "0" 1 nil nil at
                                (%fmt-float-exp-suffix (- 1 k) expdigits marker)))
              ((not (%fmt-float-finite-p a)) (%princ-piece v))
              (t
               (let ((dn (%fmt-float-digits a)))
                 (%fmt-float-text (car dn) k nil neg at
                                  (%fmt-float-exp-suffix (- (cdr dn) k) expdigits
                                                         marker))))))))

;;; ~G without parameters (CLHS 22.3.3.3): n is the exponent with
;;; 10^(n-1) <= |x| < 10^n, q the digit count, d = (max q (min n 7)) and
;;; dd = d - n. 0 <= dd <= d prints as ~,ddF followed by ~4@T's four spaces,
;;; anything else as ~,dE. Zero takes n = 1, so it is "0." and the four spaces.
(defun %fmt-general (x at)
  (if (not (numberp x))
      (%princ-piece x)
      (let* ((v (* x 1.0)) (neg (< v 0.0)) (a (if neg (- 0.0 v) v)))
        (if (not (%fmt-float-finite-p a))
            (%princ-piece v)
            (let* ((dn (if (= a 0.0) (cons "0" 1) (%fmt-float-digits a)))
                   (dg (car dn))
                   (n (cdr dn))
                   (d (max (length dg) (min n 7)))
                   (dd (- d n)))
              (if (and (>= dd 0) (<= dd d))
                  (%fmt-float-text dg n dd neg at "    ")
                  (%fmt-float-text dg 1 d neg at
                                   (%fmt-float-exp-suffix (- n 1) 0 #\e))))))))
