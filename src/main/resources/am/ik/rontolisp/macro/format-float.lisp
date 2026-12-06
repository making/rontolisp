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
  (let* ((s (%princ-piece a)) (len (length s)) (e 0) (dot 0) (x 0))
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

(defun %fmt-float-zeros (n) (%fmt-float-repeat "0" n))

(defun %fmt-float-repeat (s n)
  (let ((out "") (k 0))
    (declare (type (integer 0 1000000) k))
    (while (< k n)
      (setq out (%string-concat out s))
      (setq k (+ k 1)))
    out))

;;; e[sign]exponent, the magnitude zero-padded to expdigits digits.
(defun %fmt-float-exp-suffix (e expdigits marker)
  (let ((eabs (%princ-piece (if (< e 0) (- 0 e) e))))
    (%string-concat (%string-concat (%string marker) (if (< e 0) "-" "+"))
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
         (fr2
          (if places
              (%string-concat fr (%fmt-float-zeros (- places (length fr))))
              (if (= (length fr) 0) "0" fr))))
    (%string-concat (%string-concat (if neg "-" (if at "+" "")) (car p))
                    (%string-concat "." (%string-concat fr2 suffix)))))

;;; NaN and the infinities have no digits: they print as the printer prints them.
(defun %fmt-float-finite-p (a) (= (- a a) 0.0))

;;; ~E with neither w nor d: the shortest digits, k of them before the point
;;; (k <= 0: -k zeros after it), the exponent zero-padded to expdigits.
(defun %fmt-exp-free (x at expdigits marker k)
  (if (not (realp x))
      (%princ-piece x)
      (let* ((v (* x 1.0)) (neg (< v 0.0)) (a (if neg (- 0.0 v) v)))
        (cond ((= a 0.0)
               (%fmt-float-text "0" 1 nil nil at
                (%fmt-float-exp-suffix (- 1 k) expdigits marker)))
              ((not (%fmt-float-finite-p a)) (%princ-piece v))
              (t
               (let ((dn (%fmt-float-digits a)))
                 (%fmt-float-text (car dn) k nil neg at
                  (%fmt-float-exp-suffix (- (cdr dn) k) expdigits marker))))))))

;;; ~G without parameters (CLHS 22.3.3.3): n is the exponent with
;;; 10^(n-1) <= |x| < 10^n, q the digit count, d = (max q (min n 7)) and
;;; dd = d - n. 0 <= dd <= d prints as ~,ddF followed by ~4@T's four spaces,
;;; anything else as ~,dE. Zero takes n = 1, so it is "0." and the four spaces.
(defun %fmt-general (x at)
  (if (not (realp x))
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
;;; ------------------------------------------------- ~F without a digit count

;;; A pad or overflow character parameter as text: a character, a string, or
;;; default when absent.
(defun %fmt-float-char-text (c default)
  (cond ((characterp c) (%string c))
        ((and (stringp c) (> (length c) 0)) c)
        (t default)))

(defun %fmt-float-pad (s w pad left)
  (if (and (integerp w) (< (length s) w))
      (let ((fill (%fmt-float-repeat pad (- w (length s)))))
        (if left (%string-concat fill s) (%string-concat s fill)))
      s))

;;; The field of an argument that is no real number, as SBCL 2.2.9 prints it under
;;; ~F, ~E and ~G: its princ text padded on the RIGHT with padchar to w, a complex
;;; padded on the LEFT with spaces. pad nil (~$) pads both kinds on the left with
;;; spaces. The overflow character is never used.
(defun %fmt-nonreal-field (x w pad)
  (let ((s (%princ-piece x)))
    (if (and pad (not (complexp x)))
        (%fmt-float-pad s w pad nil)
        (%fmt-float-pad s w " " t))))

;;; ~w,,k,overflowchar,padcharF: no digit count (CLHS 22.3.3.1). A rational is
;;; coerced to a float, a non-real prints as %fmt-nonreal-field does. w nil is
;;; free-format fixed notation, the shortest digits however large or small the
;;; magnitude; a w fits as many fraction digits as w holds.
(defun %fmt-fixed-field (x w k ovf pad at)
  (let ((p (%fmt-float-char-text pad " ")) (ww (if (integerp w) w nil)))
    (if (not (realp x))
        (%fmt-nonreal-field x ww p)
        (let ((s (%fmt-fixed-text (float x 1.0) ww (if (integerp k) k 0) at))
              (o (%fmt-float-char-text ovf nil)))
          (if (and o ww (> (length s) ww))
              (%fmt-float-repeat o ww)
              (%fmt-float-pad s ww p t))))))

;;; The sign of -0.0 is in its printed text only: (< -0.0 0.0) is false.
(defun %fmt-fixed-text (v w k at)
  (let* ((neg (if (= v 0.0) (char= (char (%princ-piece v) 0) #\-) (< v 0.0)))
         (a (if (< v 0.0) (- 0.0 v) v))
         (sign (if neg "-" (if at "+" ""))))
    (cond ((not (%fmt-float-finite-p a)) (%princ-piece v))
          ((= a 0.0) (%fmt-fixed-digits "" 0 0 a sign w))
          (t (let ((dn (%fmt-float-digits a)))
               (%fmt-fixed-digits (car dn) (cdr dn) k a sign w))))))

;;; a = 0.dg x 10^n, printed scaled by 10^k. Free format places every digit. A
;;; width leaves f fraction digits after the sign and the integer digits; when the
;;; digits need more, they are rounded at f, the exact value deciding (a tie rounds
;;; away from zero), and trailing fraction zeros dropped. A width of one past the
;;; sign holds nothing, so it takes every digit (SBCL).
(defun %fmt-fixed-digits (dg n k a sign w)
  (let* ((m (+ n k)) (p (%fmt-float-split dg m)))
    (if (null w)
        (%string-concat (%string-concat sign (car p))
         (%string-concat "." (if (= (length (cdr p)) 0) "0" (cdr p))))
        (let ((avail (- w (length sign))) (fd (- (length dg) m)))
          (let ((f (max 0 (- avail (max m 0) 1))))
            (if (or (<= avail 1) (<= fd f))
                (%fmt-fixed-finish sign (if (> m 0) (car p) "") (cdr p) w)
                (let* ((keep (+ m f))
                       (kept (if (> keep 0) (subseq dg 0 keep) ""))
                       (r
                        (if (and (>= keep 0)
                                 (%fmt-fixed-round-up-p dg keep n a))
                            (%fmt-float-increment kept)
                            kept))
                       (s
                        (%string-concat (%fmt-float-zeros (- f (length r))) r))
                       (cut (- (length s) f)))
                  (%fmt-fixed-finish sign (subseq s 0 cut)
                                     (%fmt-float-trim-zeros (subseq s cut))
                                     w))))))))

;;; Whether dg rounded to its first keep digits goes up. Only a dropped tail of
;;; exactly "5" leaves the shortest digits short of the answer: they are then
;;; the tie point itself, and the exact value of a says on which side it lies.
(defun %fmt-fixed-round-up-p (dg keep n a)
  (let ((t0 (- (char-code (char dg keep)) 48)))
    (cond ((> t0 5) t)
          ((< t0 5) nil)
          ((> (length dg) (+ keep 1)) t)
          (t (let ((mant 0) (i 0))
               (while (< i (length dg))
                 (setq mant (+ (* mant 10) (- (char-code (char dg i)) 48)))
                 (setq i (+ i 1)))
               (not (< (rational a) (* mant (expt 10 (- n (length dg)))))))))))

;;; A digit string plus one in its last place; "" is zero.
(defun %fmt-float-increment (s)
  (let ((j (- (length s) 1)))
    (while (and (>= j 0) (char= (char s j) #\9)) (setq j (- j 1)))
    (if (< j 0)
        (%string-concat "1" (%fmt-float-zeros (length s)))
        (%string-concat (%string-concat (subseq s 0 j)
                         (%string (code-char (+ 1 (char-code (char s j))))))
                        (%fmt-float-zeros (- (length s) j 1))))))

(defun %fmt-float-trim-zeros (s)
  (let ((e (length s)))
    (while (and (> e 0) (char= (char s (- e 1)) #\0)) (setq e (- e 1)))
    (subseq s 0 e)))

;;; sign, integer digits, point, fraction digits, where either part may be empty: a
;;; value with neither prints its fraction as "0"; otherwise an empty fraction
;;; takes a "0" and then an empty integer part a "0" only where w still holds it.
(defun %fmt-fixed-finish (sign ip fr w)
  (let* ((fr1 (if (and (= (length ip) 0) (= (length fr) 0)) "0" fr))
         (len (+ (length sign) (length ip) 1 (length fr1)))
         (fr2 (if (and (= (length fr1) 0) (<= (+ len 1) w)) "0" fr1))
         (len2 (+ (length sign) (length ip) 1 (length fr2)))
         (ip2 (if (and (= (length ip) 0) (<= (+ len2 1) w)) "0" ip)))
    (%string-concat (%string-concat sign ip2) (%string-concat "." fr2))))
