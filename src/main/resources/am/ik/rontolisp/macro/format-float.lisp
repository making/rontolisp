;;; The float directives built on the SHORTEST digits: ~F and ~E without a digit
;;; count (CLHS 22.3.3.1, 22.3.3.2) and ~G (CLHS 22.3.3.3). Both format paths
;;; call these: the literal expansion emits a call and the runtime renderer's
;;; arms call them too, so this file is injected beside the renderer AND into a
;;; program whose literal controls spell one of them
;;; (FormatRenderer.floatDefuns).
;;;
;;; The digits are the free-format printer's, which picks the same shortest
;;; round-trip digits on every backend (.kb/format.md, "The float printer"), so
;;; nothing is computed per backend; a rounding of them asks the exact value
;;; only at a tie. Only built-ins are called: the renderer's own helpers are not
;;; in a program that has only a literal site. The declarations keep the index
;;; arithmetic off the integer tower on wasm-GC (a third of the code size).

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

;;; NaN and the infinities have no digits: they print as the printer prints them.
;;; Without the declaration a program spelling only ~F carries generic subtraction.
(defun %fmt-float-finite-p (a)
  (declare (type double-float a))
  (= (- a a) 0.0))

;;; ------------------------------------------- ~E without a digit count, and ~G

;;; The sign of a float as text; -0.0's is in its printed text only.
(defun %fmt-float-sign (v at)
  (if (if (= v 0.0) (char= (char (%princ-piece v) 0) #\-) (< v 0.0))
      "-"
      (if at "+" "")))

;;; A real x decoded for ~E and ~G: the printer's text of an infinity or a NaN,
;;; else (dg n a sign), a = |x| as a float = 0.dg x 10^n; zero is dg "" and n 1.
(defun %fmt-float-decode (x at)
  (let ((v (float x 1.0)))
    (if (not (%fmt-float-finite-p v))
        (%princ-piece v)
        (let* ((a (if (< v 0.0) (- 0.0 v) v))
               (dn (if (= a 0.0) (cons "" 1) (%fmt-float-digits a))))
          (list (car dn) (cdr dn) a (%fmt-float-sign v at))))))

;;; ~G's d (CLHS 22.3.3.3): the parameter, else (max q (min n 7)) for the q
;;; shortest digits (zero has one).
(defun %fmt-general-d (dg n d)
  (if (integerp d) d (max (max (length dg) 1) (min n 7))))

;;; dg padded with zeros to keep digits: %fmt-float-round where nothing rounds.
(defun %fmt-float-pad-digits (dg keep)
  (%string-concat dg (%fmt-float-zeros (- keep (length dg)))))

;;; The first keep digits of a = 0.dg x 10^n, rounded as %fmt-fixed-digits
;;; rounds them: one digit more when the rounding carries, "" when keep < 0 (the
;;; value rounds to zero).
(defun %fmt-float-round (dg n a keep)
  (cond ((>= keep (length dg)) (%fmt-float-pad-digits dg keep))
        ((< keep 0) "")
        ((%fmt-fixed-round-up-p dg keep n a)
         (%fmt-float-increment (subseq dg 0 keep)))
        (t (subseq dg 0 keep))))

;;; Digits r with the last f of them after the point, as (integer-part .
;;; fraction): the fraction exactly f digits, the integer part "" when r has no
;;; more than f.
(defun %fmt-float-cut (r f)
  (let* ((s (%string-concat (%fmt-float-zeros (- f (length r))) r))
         (cut (- (length s) f)))
    (cons (subseq s 0 cut) (subseq s cut))))

;;; sign, integer part, point, fraction as given; an empty integer part takes a
;;; "0" only where w (nil: unbounded) still holds it (CLHS 22.3.3.1).
(defun %fmt-float-join (sign ip fr w)
  (let ((ip0
         (if (and (= (length ip) 0)
                  (or (null w) (< (+ (length sign) (length fr) 1) w)))
             "0"
             ip)))
    (%string-concat (%string-concat sign ip0) (%string-concat "." fr))))

;;; A float's text in its field: w copies of the overflow character where it does
;;; not fit or over says so, else padded on the left.
(defun %fmt-float-fit (s over w ovf pad)
  (let ((o (%fmt-float-char-text ovf nil)))
    (if (and o w (or over (> (length s) w)))
        (%fmt-float-repeat o w)
        (%fmt-float-pad s w pad t))))

;;; ~G's ~ww,dd,,overflowchar,padcharF and ee spaces, of the digits r rounded at
;;; dd fraction digits; an overflow is max(ww, 0) + ee overflow characters
;;; (SBCL).
(defun %fmt-general-fixed (r dd sign ww ee ovf pad)
  (let* ((q (%fmt-float-cut r dd))
         (s (%fmt-float-join sign (car q) (cdr q) ww))
         (o (%fmt-float-char-text ovf nil)))
    (if (and o ww (> (length s) ww))
        (%fmt-float-repeat o (+ (max ww 0) ee))
        (%string-concat (%fmt-float-pad s ww pad t)
                        (%fmt-float-repeat " " ee)))))

;;; ~E's exponent suffix for a = 0.dg x 10^n with k digits before the point.
(defun %fmt-exp-tail (dg n e k marker)
  (%fmt-float-exp-suffix (if (= (length dg) 0) (- 1 k) (- n k))
                         (if (integerp e) e 0) marker))

;;; How many digits ~E prints after the point (CLHS 22.3.3.2): k digits precede
;;; it, or -k zeros follow it, and one significant digit at least is printed. d a
;;; number: d (d - k + 1 for k > 0). d nil: as many as mw -- the width less the
;;; exponent, nil for none -- holds, no more than the digits need; every digit
;;; when mw leaves one column or none past the sign (SBCL).
(defun %fmt-exp-places (dg sign mw d k)
  (let ((fmin (if (> k 0) 0 (- 1 k))))
    (if d
        (max fmin (if (> k 0) (+ (- d k) 1) d))
        (let ((fall (max fmin (- (length dg) k))))
          (if (or (null mw) (<= (- mw (length sign)) 1))
              fall
              (min fall (max fmin (- mw (length sign) (max k 0) 1))))))))

;;; ~E's text of the digits r with f after the point: d a number keeps their
;;; trailing zeros, d nil drops them and gives the fraction a "0" and then the
;;; integer part a "0" only where mw holds them.
(defun %fmt-exp-finish (r f sign mw d suffix)
  (let* ((p (%fmt-float-cut r f))
         (m
          (if d
              (%fmt-float-join sign (car p) (cdr p) mw)
              (%fmt-fixed-finish sign (car p) (%fmt-float-trim-zeros (cdr p))
                                 (if mw mw 4096)))))
    (%string-concat m suffix)))

;;; ~E's text of a = 0.dg x 10^n in w, rounded (CLHS 22.3.3.2), and whether its
;;; exponent took more than e digits, as (text . exponent-overflow). A rounding
;;; that carries starts over one power of ten up.
(defun %fmt-exp-text (dg n a sign w d e k marker)
  (let* ((suffix (%fmt-exp-tail dg n e k marker))
         (mw (if w (- w (length suffix)) nil))
         (f (%fmt-exp-places dg sign mw d k))
         (keep (+ (if (= (length dg) 0) 0 k) f))
         (r (%fmt-float-round dg n a keep)))
    (if (> (length r) keep)
        (%fmt-exp-text "1" (+ n 1) a sign w d e k marker)
        (cons (%fmt-exp-finish r f sign mw d suffix)
              (and (integerp e) (> (- (length suffix) 2) e))))))

;;; ~w,d,e,k,overflowchar,padchar,exponentcharE with d absent -- the literal
;;; expansion inlines ~E with d -- and, general true, ~G (CLHS 22.3.3.3): n with
;;; 10^(n-1) <= |x| < 10^n, d from %fmt-general-d, dd = d - n, ee = e + 2 (4
;;; without e). 0 <= dd <= d prints ~ww,dd,,overflowchar,padcharF (ww = w - ee)
;;; and ee spaces, else ~w,d,e,k,overflowchar,padchar,exponentcharE; k reaches
;;; only the E. A rational is coerced to a float, a non-real prints as
;;; %fmt-nonreal-field does.
(defun %fmt-exp-field (x w d e k ovf pad marker at general)
  (let ((p (%fmt-float-char-text pad " ")) (ww (if (integerp w) w nil)))
    (if (not (realp x))
        (%fmt-nonreal-field x ww p)
        (let ((dc (%fmt-float-decode x at)))
          (if (stringp dc)
              dc
              (let* ((dg (car dc))
                     (n (nth 1 dc))
                     (a (nth 2 dc))
                     (d1
                      (if general
                          (%fmt-general-d dg n d)
                          (if (integerp d) d nil)))
                     (dd (if general (- d1 n) -1))
                     (ee (if (integerp e) (+ e 2) 4)))
                (if (and (>= dd 0) (<= dd d1))
                    (let ((n0 (if (= (length dg) 0) 0 n)))
                      (%fmt-general-fixed (%fmt-float-round dg n0 a (+ n0 dd))
                                          dd (nth 3 dc) (if ww (- ww ee) nil) ee
                                          ovf p))
                    (let ((te
                           (%fmt-exp-text dg n a (nth 3 dc) ww d1 e
                                          (if (integerp k) k 1)
                                          (if (characterp marker) marker #\e))))
                      (%fmt-float-fit (car te) (cdr te) ww ovf p)))))))))

;;; The digits r with f after the point and the exponent suffix, where nothing
;;; bounds the width: an empty integer part and an empty fraction each print as
;;; "0". The free entries' %fmt-exp-finish, without its width rules.
(defun %fmt-exp-free-text (r f sign suffix)
  (let ((p (%fmt-float-cut r f)))
    (%string-concat
     (%fmt-float-join sign (car p) (if (= (length (cdr p)) 0) "0" (cdr p)) nil)
     suffix)))

;;; ~E with no w, and no d or one every digit of a double fits in (at least 17
;;; significant digits, k <= d): the literal expansion's call there, what
;;; %fmt-exp-field prints. Every digit is printed (zero as 0.0 without d), so
;;; nothing rounds and a program spelling only this directive carries no rounding.
(defun %fmt-exp-free (x d e k marker at)
  (if (not (realp x))
      (%princ-piece x)
      (let ((dc (%fmt-float-decode x at)))
        (if (stringp dc)
            dc
            (let* ((dg (car dc))
                   (k1 (if (integerp k) k 1))
                   (f
                    (if (and (null d) (= (length dg) 0))
                        0
                        (%fmt-exp-places dg (nth 3 dc) nil d k1))))
              (%fmt-exp-free-text
               (%fmt-float-pad-digits dg (+ (if (= (length dg) 0) 0 k1) f)) f
               (nth 3 dc)
               (%fmt-exp-tail dg (nth 1 dc) e k1
                              (if (characterp marker) marker #\e))))))))

;;; ~G with neither w, d nor k: the literal expansion's call there, what
;;; %fmt-exp-field prints. d is at least q, so nothing rounds.
(defun %fmt-general-free (x e marker at)
  (if (not (realp x))
      (%princ-piece x)
      (let ((dc (%fmt-float-decode x at)))
        (if (stringp dc)
            dc
            (let* ((dg (car dc))
                   (n (nth 1 dc))
                   (d (%fmt-general-d dg n nil))
                   (dd (- d n)))
              (if (and (>= dd 0) (<= dd d))
                  (let* ((n0 (if (= (length dg) 0) 0 n))
                         (q
                          (%fmt-float-cut (%fmt-float-pad-digits dg (+ n0 dd))
                                          dd)))
                    (%string-concat
                     (%fmt-float-join (nth 3 dc) (car q) (cdr q) nil)
                     (%fmt-float-repeat " " (if (integerp e) (+ e 2) 4))))
                  (%fmt-exp-free-text (%fmt-float-pad-digits dg (+ 1 d)) d
                                      (nth 3 dc)
                                      (%fmt-exp-tail dg n e 1
                                                     (if (characterp marker)
                                                         marker
                                                         #\e)))))))))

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
