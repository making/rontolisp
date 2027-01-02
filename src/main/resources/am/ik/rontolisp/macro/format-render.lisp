;;; The runtime `format` renderer: the ONE implementation of the directive set
;;; that runs when the control string is not a compile-time literal.
;;;
;;; `(format destination "literal" args...)` is lowered by LispMacroExpander's
;;; static expansion (string pieces, no renderer); every other shape -- a
;;; computed control string, `#'format` taken as a value, `~?`, a condition's
;;; format-control slot, and any literal control the static expansion declines
;;; -- funnels into `%fmt-render` here, so the supported directive set is the
;;; same everywhere instead of a "simple directives only" fallback.
;;;
;;; Written as many small defuns on purpose: one emitted WASM function body must
;;; not grow without bound (.kb/wasm-function-body-size.md).
;;;
;;; The argument cursor is an (all . index) pair rather than a shrinking list, so
;;; `~*` can move backwards and `~n@*` can jump absolutely -- and `all` is itself
;;; what %fmt-args builds, read only through %fmt-arg / %fmt-count (see "the
;;; argument set" below). Renderers return a state LIST rather than multiple
;;; values: multiple values do not cross a function boundary on every backend
;;; (.kb/multiple-values.md).

;;; ---------------------------------------------------------------- primitives

(defun %fmt-cat (a b) (concatenate 'string a b))

(defun %fmt-digitp (c) (and (char>= c #\0) (char<= c #\9)))

;;; Decimal digits behind an optional sign.
(defun %fmt-parse-int (s)
  (let* ((c (char s 0)) (i (if (%fmt-digitp c) 0 1)) (n (length s)) (acc 0))
    (while (< i n)
      (setq acc (+ (* acc 10) (- (char-code (char s i)) 48)))
      (setq i (+ i 1)))
    (if (char= c #\-) (- 0 acc) acc)))

(defun %fmt-pow10 (n)
  (let ((r 1) (k 0))
    (while (< k n)
      (setq r (* r 10))
      (setq k (+ k 1)))
    r))

;;; ---------------------------------------------------------- the argument set
;;; `all` is not the argument LIST: it is
;;; (list <the list as given> <a vector of it, or nil> <how many arguments>), built
;;; once per rendering level by %fmt-args, and every read goes through %fmt-arg /
;;; %fmt-count.
;;;
;;; Why a vector and not a cursor. The argument pointer moves in four directions
;;; -- ~* forward, ~:* backward, ~n@* absolutely, and ~? / ~{ recurse with their
;;; own pointer -- so the access pattern is RANDOM and a monotone cons cursor
;;; cannot serve it. One O(n) pass up front buys O(1) reads for the whole level
;;; instead. Without it `(nth i all)` per directive and `(length items)` twice per
;;; ~{ pass made every iteration over a long list quadratic in its length.
;;;
;;; Only a PROPER list is materialized; a dotted list, a short list and a
;;; non-list are read by walking the list as given. A short list is left alone
;;; because the vector costs more than the walk it saves; the two paths answer
;;; identically, so the threshold is a cost choice only.
;;;
;;; A read past either end of the list signals, as CLHS 22.3 requires and the
;;; literal expansion does: `d` names the directive that wanted the argument.
;;; An atom that ends the list, the whole argument or a dotted tail, counts as one
;;; argument more, whose read is the type error of its car: a body that reads
;;; nothing never inspects it, so ~v{ ~} over a dummy argument is a repeat. A pass
;;; that consumes nothing ends the iteration only when no count bounds it (SBCL
;;; would not end).

(defun %fmt-args (x)
  (let ((c x) (n 0))
    (while (consp c)
      (setq n (+ n 1))
      (setq c (cdr c)))
    (list x (if (or c (< n 8)) nil (coerce x 'vector)) (if c (+ n 1) n))))

(defun %fmt-arg (all i d)
  (declare (optimize (speed 1)))
  (let ((v (nth 1 all)))
    (cond ((or (< i 0) (>= i (nth 2 all))) (%fmt-no-arg d))
          (v (aref v i))
          (t (nth i (nth 0 all))))))

(defun %fmt-no-arg (d)
  (error "format: not enough arguments for directive ~~~a" d))

(defun %fmt-count (all) (nth 2 all))

;;; ------------------------------------------------------- joining the output
;;; The iteration directives used to grow one accumulator with (%fmt-cat acc
;;; piece) per pass, which rebuilds the whole text every pass and is quadratic in
;;; the OUTPUT even once the argument reads are O(1). Collecting the pieces and
;;; halving the list until one string is left copies O(n log n) characters
;;; instead, with no mutable buffer -- the renderer has none on any backend.
;;; `pieces` arrives in REVERSE order, the order the loops push it in.

(defun %fmt-join (pieces)
  (let ((ps (nreverse pieces)))
    (while (consp (cdr ps)) (setq ps (%fmt-join-pass ps)))
    (if (consp ps) (car ps) "")))

(defun %fmt-join-pass (ps)
  (let ((acc nil) (c ps))
    (while (consp c)
      (if (consp (cdr c))
          (progn
            (setq acc (cons (%fmt-cat (car c) (car (cdr c))) acc))
            (setq c (cdr (cdr c))))
          (progn
            (setq acc (cons (car c) acc))
            (setq c (cdr c)))))
    (nreverse acc)))

;;; ------------------------------------------------------------ prefix params
;;; A parameter is an integer, a character ('c or a runtime v), or nil for an
;;; omitted slot -- the same three shapes the static parser records.

(defun %fmt-nth (params k) (nth k params))

(defun %fmt-int (params k default)
  (let ((p (%fmt-nth params k)))
    (cond ((characterp p) (char-code p)) ((integerp p) p) (t default))))

(defun %fmt-pad-char (params k default)
  (let ((p (%fmt-nth params k)))
    (cond ((null p) default)
          ((characterp p) (%string p))
          ((stringp p) p)
          (t (%princ-piece p)))))

(defun %fmt-number-start-p (c) (or (%fmt-digitp c) (char= c #\-) (char= c #\+)))

(defun %fmt-param-start-p (c)
  (or (%fmt-number-start-p c) (char= c #\') (char= c #\v) (char= c #\V)
      (char= c #\#) (char= c #\,)))

;;; (list params pos i)
(defun %fmt-params (ctrl pos end all i)
  (declare (optimize (speed 1)))
  (if (or (>= pos end) (not (%fmt-param-start-p (char ctrl pos))))
      (list nil pos i)
      (%fmt-params-loop ctrl pos end all i nil)))

(defun %fmt-params-loop (ctrl pos end all i params)
  (let ((p pos) (idx i) (acc params) (more t))
    (while more
      (let ((st (%fmt-param ctrl p end all idx)))
        (setq acc (append acc (list (nth 0 st))))
        (setq p (nth 1 st))
        (setq idx (nth 2 st))
        (if (and (< p end) (char= (char ctrl p) #\,))
            (setq p (+ p 1))
            (setq more nil))))
    (list acc p idx)))

;;; (list value pos i)
(defun %fmt-param (ctrl pos end all i)
  (let ((c (if (< pos end) (char ctrl pos) #\,)))
    (cond ((char= c #\')
           (list (if (< (+ pos 1) end) (char ctrl (+ pos 1)) #\Space) (+ pos 2)
                 i))
          ((or (char= c #\v) (char= c #\V))
           (list (if all (%fmt-arg all i #\v) nil) (+ pos 1) (+ i 1)))
          ((char= c #\#) (list (if all (- (%fmt-count all) i) nil) (+ pos 1) i))
          ((%fmt-number-start-p c)
           (let ((start pos) (p (+ pos 1)))
             (while (and (< p end) (%fmt-digitp (char ctrl p)))
               (setq p (+ p 1)))
             (list (%fmt-parse-int (subseq ctrl start p)) p i)))
          (t (list nil pos i)))))

;;; --------------------------------------------------------------- the tokens
;;; (list pos params colon at directive-char i) for the directive whose ~ is at
;;; (- pos 1). A control string ending in ~ yields a literal tilde rather than an
;;; error: a malformed control renders as text (.kb/format.md). %fmt-shape passes
;;; a nil `all`, so a `v` parameter reads nothing while a scanner walks.

(defun %fmt-token (ctrl pos end all i)
  (declare (optimize (speed 1)))
  (let* ((st (%fmt-params ctrl pos end all i))
         (p (nth 1 st))
         (colon nil)
         (at nil))
    (while (and (< p end)
                (or (char= (char ctrl p) #\:) (char= (char ctrl p) #\@)))
      (if (char= (char ctrl p) #\:) (setq colon t) (setq at t))
      (setq p (+ p 1)))
    (if (>= p end)
        (list p (nth 0 st) colon at #\~ (nth 2 st))
        (list (+ p 1) (nth 0 st) colon at (char ctrl p) (nth 2 st)))))

;;; (list pos directive-char colon) -- the token shape only, consuming no
;;; arguments. Used by the scanners that locate a composite directive's end.
(defun %fmt-shape (ctrl pos end)
  (let ((tk (%fmt-token ctrl pos end nil 0)))
    (if (char= (nth 4 tk) #\/)
        (list (+ (%fmt-slash-end ctrl (nth 0 tk) end) 1) (nth 4 tk) (nth 2 tk))
        (list (nth 0 tk) (nth 4 tk) (nth 2 tk)))))

;;; The closing directive an opening one expects, or nil when the directive opens
;;; nothing. A closer of a DIFFERENT kind is ordinary text to the scanners below,
;;; so a stray ~] inside a ~{ ... ~} body cannot end the iteration.
(defun %fmt-closer-of (c)
  (cond ((char= c #\() #\))
        ((char= c #\[) #\])
        ((char= c #\{) #\})
        ((char= c #\<) #\>)
        (t nil)))

;;; The index of the / that closes a ~/name/ directive whose name starts at pos,
;;; or end when it is unterminated. The name is arbitrary text, so every scanner
;;; has to step OVER it -- a ~ or a closing directive inside a function name is
;;; not a directive.
(defun %fmt-slash-end (ctrl pos end)
  (let ((p pos) (res -1))
    (while (and (< p end) (< res 0))
      (if (char= (char ctrl p) #\/) (setq res p) (setq p (+ p 1))))
    (if (< res 0) end res)))

;;; The index of the ~ that begins the matching close directive of the composite
;;; whose body starts at pos, or end when it is unterminated. A nested composite
;;; is skipped whole, so nesting needs no depth counter.
(defun %fmt-match (ctrl pos end close)
  (let ((p pos) (res -1))
    (while (and (< p end) (< res 0))
      (if (char= (char ctrl p) #\~)
          (let* ((sh (%fmt-shape ctrl (+ p 1) end))
                 (np (nth 0 sh))
                 (d (nth 1 sh))
                 (inner (%fmt-closer-of d)))
            (cond ((char= d close) (setq res p))
             ((null inner) (setq p np))
             (t (setq p (%fmt-after ctrl (%fmt-match ctrl np end inner) end)))))
          (setq p (+ p 1))))
    (if (< res 0) end res)))

;;; The position just past the closing directive that starts at pos.
(defun %fmt-after (ctrl pos end)
  (if (>= pos end) end (nth 0 (%fmt-shape ctrl (+ pos 1) end))))

;;; (list clauses close-pos); a clause is (start end default-p), default-p being
;;; the : of the ~:; separator that introduced it. Used for ~[ ... ~] and, with
;;; closer #\>, for the ~< ... ~> section list.
(defun %fmt-clauses (ctrl pos end) (%fmt-clauses-until ctrl pos end #\]))

(defun %fmt-clauses-until (ctrl pos end closer)
  (let ((segs nil) (start pos) (p pos) (defnext nil) (close end) (done nil))
    (while (and (< p end) (not done))
      (if (char= (char ctrl p) #\~)
          (let* ((sh (%fmt-shape ctrl (+ p 1) end))
                 (np (nth 0 sh))
                 (d (nth 1 sh))
                 (inner (%fmt-closer-of d)))
            (cond
             ((char= d closer)
              (setq segs (append segs (list (list start p defnext))))
              (setq close p)
              (setq done t))
             ((char= d #\;)
              (setq segs (append segs (list (list start p defnext))))
              (setq defnext (nth 2 sh))
              (setq start np)
              (setq p np))
             ((null inner) (setq p np))
             (t (setq p (%fmt-after ctrl (%fmt-match ctrl np end inner) end)))))
          (setq p (+ p 1))))
    (if (not done) (setq segs (append segs (list (list start end defnext)))))
    (list segs close)))

;;; ------------------------------------------------------------- field output

;;; CL field padding: minpad copies of the pad string first, then whole colinc
;;; chunks until the field is at least mincol wide. With the defaults (colinc 1,
;;; minpad 0) this is the static expansion's pad loop.
(defun %fmt-pad (s mincol colinc minpad pad left)
  (let ((r s) (k 0) (inc (if (< colinc 1) 1 colinc)))
    (while (< k minpad)
      (setq r (if left (%fmt-cat pad r) (%fmt-cat r pad)))
      (setq k (+ k 1)))
    (while (< (length r) mincol)
      (let ((chunk (%fmt-float-repeat pad inc)))
        (setq r (if left (%fmt-cat chunk r) (%fmt-cat r chunk)))))
    r))

(defun %fmt-group (digits ch interval)
  (let ((rem digits) (out "") (iv (if (< interval 1) 3 interval)))
    (while (> (length rem) iv)
      (setq out (%fmt-cat (%fmt-cat ch (subseq rem (- (length rem) iv))) out))
      (setq rem (subseq rem 0 (- (length rem) iv))))
    (%fmt-cat rem out)))

;;; ~E with d, for up to 16 significant digits: the magnitude is normalized into
;;; [1, 10) by a divide/multiply loop that tracks the decimal exponent, then rounded
;;; through integer scaling so the digits are identical on every backend. The scale
;;; factor k (CLHS 22.3.3.2): k > 0 puts k digits before the point, k <= 0 puts -k
;;; zeros after it; the exponent starts at 1 - k so the loop leaves the scaled one.
(defun %fmt-exp (v digits at expdigits marker k)
  (let ((neg (< v 0.0)) (a (abs v)))
    (%fmt-cat (if neg "-" (if at "+" ""))
              (if (= a 0.0)
                  (%fmt-cat (%fmt-cat "0." (%fmt-float-repeat "0" (- digits k)))
                            (%fmt-float-exp-suffix (- 1 k) expdigits marker))
                  (%fmt-exp-value a digits expdigits marker k)))))

;;; The significant digits ~E renders; an out-of-range k still renders at least
;;; one digit and no negative digit count.
(defun %fmt-exp-digits (places k)
  (if (> k 0)
      (if (> k (+ places 1)) k (+ places 1))
      (if (< (+ places k) 1) 1 (+ places k))))

(defun %fmt-exp-value (a digits expdigits marker k)
  (let ((m a) (ee (- 1 k)))
    (while (>= m 10.0)
      (setq m (/ m 10.0))
      (setq ee (+ ee 1)))
    (while (< m 1.0)
      (setq m (* m 10.0))
      (setq ee (- ee 1)))
    (let* ((pd (%fmt-pow10 (- digits 1)))
           (sc (round (* m (* pd 1.0))))
           (ovf (>= sc (* pd 10)))
           (s (%princ-piece (if ovf pd sc)))
           (ip (if (> k 0) (subseq s 0 k) "0"))
           (fr
            (if (> k 0)
                (subseq s k)
                (%fmt-cat (%fmt-float-repeat "0" (- 0 k)) s))))
      (%fmt-cat (%fmt-cat (%fmt-cat ip ".") fr)
       (%fmt-float-exp-suffix (if ovf (+ ee 1) ee) expdigits marker)))))

;;; ~@(: downcase, then upcase the first alphabetic character.
(defun %fmt-cap-first (str)
  (let* ((s (string-downcase str)) (n (length s)) (i 0))
    (while (and (< i n) (not (alpha-char-p (char s i)))) (setq i (+ i 1)))
    (if (< i n)
        (%fmt-cat (subseq s 0 i)
         (%fmt-cat (string-upcase (subseq s i (+ i 1))) (subseq s (+ i 1))))
        s)))

;;; The column the accumulated output ends at (for ~& and ~T). A renderer builds
;;; a string, so the column is the text since the last newline -- an empty
;;; accumulator counts as the start of a line.
(defun %fmt-column (out)
  (declare (optimize (speed 1)))
  (let ((i (length out)))
    (declare (type (signed-byte 31) i))
    (while (and (> i 0) (not (char= (char out (- i 1)) #\Newline)))
      (setq i (- i 1)))
    (- (length out) i)))

(defun %fmt-fresh-count-p (control i nonzero)
  (if (>= i (length control))
      nil
      (let ((c (char control i)))
        (cond ((char= c #\&) nonzero)
              ((char= c #\0) (%fmt-fresh-count-p control (+ i 1) nonzero))
              ((and (char>= c #\1) (char<= c #\9))
               (%fmt-fresh-count-p control (+ i 1) t))
              (t nil)))))

(defun %fmt-starts-fresh-p (control)
  (and (stringp control) (> (length control) 1) (char= (char control 0) #\~)
       (or (char= (char control 1) #\&) (%fmt-fresh-count-p control 1 nil))))

(defun %fmt-fresh (out n)
  (let ((first (if (= (%fmt-column out) 0) "" (string #\Newline))))
    (%fmt-cat out
              (%fmt-cat first (%fmt-float-repeat (string #\Newline) (- n 1))))))

;;; A colinc of zero moves no further: ~T past colnum stays put, ~@T writes colrel
;;; spaces (CLHS 22.3.6.1).
(defun %fmt-tab (out colnum colinc relative)
  (let* ((col (%fmt-column out))
         (target
          (cond (relative (let ((base (+ col colnum)))
                            (if (or (< colinc 1) (= (mod base colinc) 0))
                                base
                                (* (+ (truncate (/ base colinc)) 1) colinc))))
                ((< col colnum) colnum)
                ((< colinc 1) col)
                (t (+ colnum
                      (* colinc (+ (truncate (/ (- col colnum) colinc)) 1)))))))
    (%fmt-cat out (%fmt-float-repeat " " (- target col)))))

;;; ------------------------------------------------------------- the renderer

;;; Control string x argument list -> string. The entry points, %fmt-render,
;;; %fmt-render-to and %fmt-apply, are in format-render-pretty.lisp or its stub:
;;; a logical block's text is laid out where it is written.
(defun %fmt-render-raw (ctrl args out)
  (if (or (stringp ctrl) (functionp ctrl))
      (nth 0 (%fmt-run ctrl 0 nil (%fmt-args args) 0 out))
      (%fmt-cat out (%princ-piece ctrl))))

;;; Renders ctrl[start, end), to its end for a nil end, with the argument cursor
;;; at i, behind the text out, whose last line ~& and ~T measure. A function
;;; control (a formatter's, CLHS 22.2.1.3) writes the text to the stream it is
;;; handed and answers the arguments it left.
;;; Returns (list out i escaped).
(defun %fmt-run (ctrl start end all i out)
  (declare (optimize (speed 1)))
  (if (functionp ctrl)
      (let* ((s (make-string-output-stream))
             (left
              (apply (the rontolisp::%function ctrl) s (nthcdr i (nth 0 all)))))
        (list (%fmt-cat out (get-output-stream-string s))
              (- (%fmt-count all) (if (listp left) (length left) 0)) nil))
      (let ((n (if end end (length ctrl))) (st (list out start i nil)))
        (while (and (< (nth 1 st) n) (null (nth 3 st)))
          (setq st (%fmt-step ctrl n all st)))
        (list (nth 0 st) (nth 2 st) (nth 3 st)))))

;;; One literal character or one directive. State is (out pos i escaped).
(defun %fmt-step (ctrl end all st)
  (declare (optimize (speed 1)))
  (let ((out (nth 0 st)) (pos (nth 1 st)) (i (nth 2 st)))
    (if (char= (char ctrl pos) #\~)
        (%fmt-directive ctrl end all out (+ pos 1) i)
        (list (%fmt-cat out (%string (char ctrl pos))) (+ pos 1) i nil))))

(defun %fmt-directive (ctrl end all out pos i)
  (declare (optimize (speed 1)))
  (let* ((tk (%fmt-token ctrl pos end all i))
         (np (nth 0 tk))
         (params (nth 1 tk))
         (colon (nth 2 tk))
         (at (nth 3 tk))
         (raw (nth 4 tk))
         (d (char-downcase raw))
         (idx (nth 5 tk)))
    (cond ((%fmt-value-directive-p d)
           (%fmt-value ctrl end all out np idx params colon at d))
          ((char= d #\() (%fmt-case ctrl end all out np idx colon at))
          ((char= d #\[)
           (%fmt-cond-directive ctrl end all out np idx params colon at))
          ((char= d #\{) (%fmt-iterate ctrl end all out np idx params colon at))
          ((char= d #\<) (%fmt-block ctrl end all out np idx params colon at))
          ((char= d #\/)
           (%fmt-user-function ctrl end all out np idx colon at params))
          (t (%fmt-control ctrl end all out np idx params colon at d raw)))))

(defun %fmt-value-directive-p (d) (%fmt-one-of-p d "aswdxobrcfeg$p?"))

(defun %fmt-one-of-p (d directives)
  (declare (optimize (speed 1)))
  (let ((i 0) (n (length directives)))
    (declare (type (signed-byte 31) i n))
    (while (and (< i n) (not (char= d (char directives i)))) (setq i (+ i 1)))
    (< i n)))

;;; Directives that consume no argument (and the ones that only move the cursor).
(defun %fmt-control (ctrl end all out pos i params colon at d raw)
  (cond ((char= d #\Newline)
         (list (if at (%fmt-cat out (string #\Newline)) out)
               (%fmt-skip-indent ctrl end pos colon) i nil))
        ((char= d #\*) (list out pos (%fmt-jump all i params colon at) nil))
        ((char= d #\^) (list out pos i (%fmt-escape all i params colon)))
        (t (let ((repeated
                  (cond ((char= d #\~) d)
                        ((char= d #\%) #\Newline)
                        ((char= d #\|) #\Page)
                        (t nil))))
             (list
                   ;; ~&, ~T, the conditional newline ~_ and the indentation ~I: what
                   ;; the layout of a logical block decides (format-render-pretty.lisp).
                   (if (%fmt-one-of-p d "&t_i")
                       (%fmt-pretty-directive out params colon at d)
                       (%fmt-cat out
                                 (if repeated
                                     (%fmt-float-repeat (%string repeated)
                                                        (%fmt-int params 0 1))
                                     (%fmt-cat "~" (%string raw))))) pos i
                   nil)))))

;;; ------------------------------------------------------------ logical block

;;; ~<...~> is JUSTIFICATION and ~<...~:> a LOGICAL BLOCK; the closing directive
;;; decides which.
;;;   - justification: every ~; section is a segment consuming arguments in turn;
;;;   - logical block: with 2+ sections the first is the prefix (a ~@; separator
;;;     makes it a per-line prefix) and, with 3, the last is the suffix. Both are
;;;     literal text and consume no argument; a ~:< block's default prefix and
;;;     suffix are "(" and ")". ~:@> puts a fill newline after each group of
;;;     blanks in the body (CLHS 22.3.5.2).
;;; A logical block without @ takes ONE argument -- a LIST -- and renders its
;;; body against that list as the whole argument list; with @ the body continues
;;; on the enclosing arguments. esrap's context report is the plain form:
;;; (format s "~2@T~<~@;~A~:>" (list line)) prints the line, not the list. The
;;; block itself is format-render-pretty.lisp's.
(defun %fmt-block (ctrl end all out pos i params colon at)
  (let* ((cl (%fmt-clauses-until ctrl pos end #\>))
         (segs (nth 0 cl))
         (close (nth 1 cl))
         (after (%fmt-after ctrl close end))
         (closer (%fmt-token ctrl (+ close 1) end nil 0)))
    (if (nth 2 closer)
        (%fmt-logical-block ctrl all out segs i after colon at
                            (and (cdr segs)
                                 (nth 3
                                      (%fmt-token ctrl (+ (nth 1 (car segs)) 1)
                                                  end nil 0))) (nth 3 closer))
        (%fmt-justify ctrl end all out segs i after params colon at pos
                      close))))

;;; Justification is format-render-justify.lisp's, or its stub's.

;;; The ~/name/ arm -- %fmt-user-function -- is NOT here: it is the one part of
;;; the renderer that resolves a function out of a name built at run time, so it
;;; is injected separately (format-render-slash.lisp, or its stub) by
;;; macro/FormatRenderer. The scanners above still recognize the directive; only
;;; the call is elsewhere.

;;; ~<newline>: the newline is swallowed; the default also swallows the leading
;;; whitespace of the next line, ~@ keeps the newline, ~: keeps the whitespace.
(defun %fmt-skip-indent (ctrl end pos colon)
  (let ((p pos))
    (if (not colon)
        (while (and (< p end)
                (or (char= (char ctrl p) #\Space) (char= (char ctrl p) #\Tab)))
          (setq p (+ p 1))))
    p))

;;; A target outside [0, count] signals, as the literal expansion's does.
(defun %fmt-jump (all i params colon at)
  (let* ((n (%fmt-int params 0 (if at 0 1)))
         (k (cond (at n) (colon (- i n)) (t (+ i n)))))
    (if (or (< k 0) (> k (%fmt-count all)))
        (error "format: ~~* moves outside the argument list")
        k)))

;;; ~^ fires when the current argument list is exhausted, ~n^ when n is zero,
;;; ~n,m^ when n and m are equal and ~n,m,k^ when they do not decrease; a nil
;;; parameter is one not given. ~:^ ends the iteration its ~:{ pass is in, not
;;; the pass, and without a parameter fires in the last pass (CLHS 22.3.9.2).
(defun %fmt-escape (all i params colon)
  (let ((a (%fmt-nth params 0))
        (b (%fmt-nth params 1))
        (c (%fmt-nth params 2))
        (following (if colon (nth 3 all) nil)))
    (if (cond (c (<= a b c))
              (b (eql a b))
              (a (eql a 0))
              (following (<= following 0))
              (t (>= i (%fmt-count all))))
        (if colon ':all t)
        nil)))

;;; ---------------------------------------------------------- value directives

(defun %fmt-value (ctrl end all out pos i params colon at d)
  (declare (optimize (speed 1)))
  (cond ((char= d #\?) (%fmt-recursive ctrl end all out pos i at))
        ((char= d #\p) (%fmt-plural out pos all i colon at))
        (t
         (list (%fmt-cat out (%fmt-field (%fmt-arg all i d) params colon at d))
               pos (+ i 1) nil))))

;;; ~? / ~@?: the next argument is a control string. Plain ~? takes its arguments
;;; from the following argument (a list); ~@? takes them from the remaining
;;; arguments of the current level and consumes what it uses.
(defun %fmt-recursive (ctrl end all out pos i at)
  (let ((inner (%fmt-arg all i #\?)))
    (if at
        (let ((r (%fmt-run inner 0 nil all (+ i 1) out)))
          (list (nth 0 r) pos (nth 1 r) nil))
        (list (%fmt-render-raw inner (%fmt-arg all (+ i 1) #\?) out) pos (+ i 2)
              nil))))

;;; ~P: ~:P re-uses the preceding argument instead of consuming a new one.
(defun %fmt-plural (out pos all i colon at)
  (let* ((k (if colon (- i 1) i))
         (v (%fmt-arg all k #\p))
         (one (eql v 1))
         (s (if at (if one "y" "ies") (if one "" "s"))))
    (list (%fmt-cat out s) pos (if colon i (+ i 1)) nil)))

;;; One padded field. The directive-specific rendering happens in %fmt-body; the
;;; width/pad parameters live at different indices per directive.
(defun %fmt-field (v params colon at d)
  (cond
   ((or (char= d #\a) (char= d #\s)) (%fmt-field-aesthetic v params colon at d))
   ;; ~W is `write` of the argument: prin1 while *print-escape* or
   ;; *print-readably* is on, princ otherwise. It takes no prefix parameters;
   ;; ~:W and ~@W bind nothing (.kb/format.md).
   ((char= d #\w)
    (if (or *print-escape* *print-readably*) (%prin1-piece v) (%princ-piece v)))
   ((char= d #\c) (%fmt-char-directive v colon at))
   ((char= d #\f) (%fmt-field-fixed v params at))
   ((char= d #\e) (%fmt-field-exp v params at))
   ((char= d #\g) (%fmt-field-float v params at t))
   ((char= d #\$) (%fmt-field-money v params at))
   ((char= d #\r)
    (if (null (%fmt-nth params 0))
        (%fmt-spelled v colon at)
        (%fmt-field-integer v (cdr params) colon at (%fmt-int params 0 10))))
   (t (%fmt-field-integer v params colon at
       (cond ((char= d #\d) 10) ((char= d #\x) 16) ((char= d #\o) 8) (t 2))))))

;;; ~mincol,colinc,minpad,padchar A / S -- padded on the right (left with @).
(defun %fmt-field-aesthetic (v params colon at d)
  (let* ((base0 (if (char= d #\s) (%prin1-piece v) (%princ-piece v)))
         (base (if (and colon (null v)) "()" base0)))
    (%fmt-pad base (%fmt-int params 0 0) (%fmt-int params 1 1)
              (%fmt-int params 2 0) (%fmt-pad-char params 3 " ") at)))

;;; ~mincol,padchar,commachar,comma-interval D, X, O and B, and R behind its
;;; radix: an integer's digits, grouped for :, after its sign (a plus for @),
;;; padded on the left. Any other argument prints as if by ~A -- a ratio in the
;;; radix -- with none of that (SBCL 2.2.9). Without a radix parameter (none
;;; given, or `v` reading NIL) ~R spells the number: English cardinal, ~:R
;;; ordinal, ~@R Roman, ~:@R old Roman; every other parameter is ignored, as SBCL
;;; does.
(defun %fmt-field-integer (v params colon at base)
  (let ((s (if (= base 10) (%decimal-piece v) (%fmt-radix-text v base))))
    (if (not (integerp v))
        s
        (let* ((neg (< v 0)) (dig (if neg (subseq s 1) s)))
          (%fmt-float-pad (%fmt-cat (if neg "-" (if at "+" ""))
                                    (if colon
                                        (%fmt-group dig
                                                    (%fmt-pad-char params 2 ",")
                                                    (%fmt-int params 3 3))
                                        dig)) (%fmt-nth params 0)
                          (%fmt-pad-char params 1 " ") t)))))

;;; A non-integer argument prints as if by ~A, like every other numeric directive
;;; here (the renderer never rejects an argument's type); only the range limits
;;; of the spellings signal, with SBCL's text.
(defun %fmt-spelled (n colon at)
  (cond ((not (integerp n)) (%princ-piece n))
        (at (%fmt-roman n colon))
        (t (%fmt-english n colon))))

;;; Roman numerals: 1..3999 (subtractive), 1..4999 with ~:@R (additive).
(defun %fmt-roman (n old)
  (if old
      (if (or (< n 1) (> n 4999))
          (error "Number too large to print in old Roman numerals: ~:D" n)
          (%fmt-roman-digits n
           '(1000 "M" 500 "D" 100 "C" 50 "L" 10 "X" 5 "V" 1 "I")))
      (if (or (< n 1) (> n 3999))
          (error "Number too large to print in Roman numerals: ~:D" n)
          (%fmt-roman-digits n
                             '(1000 "M" 900 "CM" 500 "D" 400 "CD" 100 "C" 90
                               "XC" 50 "L" 40 "XL" 10 "X" 9 "IX" 5 "V" 4 "IV" 1
                               "I")))))

;;; Greedy over TBL, value/numeral pairs largest first.
(defun %fmt-roman-digits (n tbl)
  (declare (optimize (speed 1)))
  (let ((out "") (rest n) (p tbl))
    (declare (type (signed-byte 31) rest))
    (while p
      (while (>= rest (car p))
        (setq out (%fmt-cat out (car (cdr p))))
        (setq rest (- rest (car p))))
      (setq p (cdr (cdr p))))
    out))

;;; English cardinal / ordinal for |n| < 10^66 (a vigintillion is the largest
;;; scale word). The magnitude is cut into groups of three digits, least
;;; significant first, so a bignum costs one division per group. The ordinal's
;;; error names the magnitude with its last two digits dropped: SBCL spells all
;;; but the last word as a cardinal, and reports that number.
(defun %fmt-english (n ordinal)
  (let* ((neg (< n 0)) (m (if neg (- 0 n) n)) (groups nil) (count 0))
    (while (and (> m 0) (< count 22))
      (setq groups (cons (mod m 1000) groups))
      (setq m (truncate (/ m 1000)))
      (setq count (+ count 1)))
    (if (> m 0)
        (error "Number too large to print in English: ~:D"
               (if ordinal (- (abs n) (mod (abs n) 100)) n))
        (let* ((words (if (null groups) "zero" (%fmt-groups groups count)))
               (text (if ordinal (%fmt-ordinal-text words) words)))
          (if neg (%fmt-cat "negative " text) text)))))

;;; GROUPS most significant first, COUNT of them: "<group> <scale>" for each
;;; non-zero group, joined by spaces.
(defun %fmt-groups (groups count)
  (let ((out "") (k count) (p groups))
    (while p
      (setq k (- k 1))
      (if (> (car p) 0)
          (setq out
                (%fmt-cat (if (string= out "") out (%fmt-cat out " "))
                          (%fmt-group-words (car p) k))))
      (setq p (cdr p)))
    out))

(defun %fmt-group-words (g k)
  (if (= k 0)
      (%fmt-below-1000 g)
      (%fmt-cat (%fmt-cat (%fmt-below-1000 g) " ")
                (nth k
                     '("" "thousand" "million" "billion" "trillion"
                       "quadrillion" "quintillion" "sextillion" "septillion"
                       "octillion" "nonillion" "decillion" "undecillion"
                       "duodecillion" "tredecillion" "quattuordecillion"
                       "quindecillion" "sexdecillion" "septendecillion"
                       "octodecillion" "novemdecillion" "vigintillion")))))

;;; 1..999.
(defun %fmt-below-1000 (g)
  (declare (optimize (speed 1)) (type (signed-byte 31) g))
  (let ((h (truncate (/ g 100))) (r (mod g 100)))
    (declare (type (signed-byte 31) h r))
    (cond ((= h 0) (%fmt-below-100 r))
     ((= r 0) (%fmt-cat (%fmt-ones h) " hundred"))
     (t (%fmt-cat (%fmt-cat (%fmt-ones h) " hundred ") (%fmt-below-100 r))))))

;;; 1..99.
(defun %fmt-below-100 (r)
  (declare (optimize (speed 1)) (type (signed-byte 31) r))
  (if (< r 20)
      (%fmt-ones r)
      (let ((tens
             (nth (truncate (/ r 10))
                  '(nil nil "twenty" "thirty" "forty" "fifty" "sixty" "seventy"
                        "eighty" "ninety")))
            (u (mod r 10)))
        (if (= u 0) tens (%fmt-cat (%fmt-cat tens "-") (%fmt-ones u))))))

(defun %fmt-ones (k)
  (nth k
       '("zero" "one" "two" "three" "four" "five" "six" "seven" "eight" "nine"
         "ten" "eleven" "twelve" "thirteen" "fourteen" "fifteen" "sixteen"
         "seventeen" "eighteen" "nineteen")))

;;; The cardinal text with its LAST word (after the last space or hyphen) made
;;; ordinal.
(defun %fmt-ordinal-text (words)
  (let ((i (length words)))
    (while (and (> i 0) (not (char= (char words (- i 1)) #\Space))
                (not (char= (char words (- i 1)) #\-)))
      (setq i (- i 1)))
    (%fmt-cat (subseq words 0 i) (%fmt-ordinal-word (subseq words i)))))

(defun %fmt-ordinal-word (w)
  (cond ((string= w "one") "first")
        ((string= w "two") "second")
        ((string= w "three") "third")
        ((string= w "five") "fifth")
        ((string= w "eight") "eighth")
        ((string= w "nine") "ninth")
        ((string= w "twelve") "twelfth")
        ((char= (char w (- (length w) 1)) #\y)
         (%fmt-cat (subseq w 0 (- (length w) 1)) "ieth"))
        (t (%fmt-cat w "th"))))

;;; ~w,d,k,overflowchar,padchar F: the %fixed-decimal primitive, which is also what
;;; the literal expansion calls -- one renderer, so the two paths cannot disagree
;;; about a digit. It prints a zero before the point only where w leaves a column
;;; for it (SBCL 2.2.9). Without d, and for a non-real, %fmt-fixed-field
;;; (format-float.lisp).
(defun %fmt-field-fixed (v params at)
  (let ((w (%fmt-int params 0 nil))
        (d (%fmt-int params 1 nil))
        (k (%fmt-int params 2 0))
        (ovf (%fmt-nth params 3)))
    (if (and d (realp v))
        (let* ((x (if (= k 0) v (* v (expt 10.0 k))))
               (s (%fixed-decimal x d 0 at)))
          (%fmt-float-fit
           (if (or (null w) (< (length s) w)) (%fixed-decimal x d 1 at) s) nil w
           ovf (%fmt-pad-char params 4 " ")))
        (%fmt-fixed-field v w k ovf (%fmt-nth params 4) at))))

;;; ~w,d,e,k,overflowchar,padchar,exponentchar E. Without d, for a non-real or an
;;; infinity and from the 17 significant digits of a double on, where nothing rounds,
;;; %fmt-exp-field (format-float.lisp), which the literal expansion calls too, as
;;; ~G does.
(defun %fmt-field-exp (v params at)
  (let ((d (%fmt-int params 1 nil)) (k (%fmt-int params 3 1)))
    (if (and d (realp v) (< (%fmt-exp-digits d k) 17)
             (%fmt-float-finite-p (* v 1.0)))
        (%fmt-float-fit (%fmt-exp (* v 1.0) (%fmt-exp-digits d k) at
                                  (%fmt-int params 2 0)
                                  (%fmt-pad-char params 6 "e") k) nil
                        (%fmt-int params 0 nil) (%fmt-nth params 4)
                        (%fmt-pad-char params 5 " "))
        (%fmt-field-float v params at nil))))

(defun %fmt-field-float (v params at general)
  (%fmt-exp-field v (%fmt-nth params 0) (%fmt-nth params 1) (%fmt-nth params 2)
                  (%fmt-nth params 3) (%fmt-nth params 4) (%fmt-nth params 5)
                  (%fmt-nth params 6) at general))

;;; ~d,n,w,padchar $. A non-real pads on the left with spaces whatever padchar
;;; says (SBCL 2.2.9).
(defun %fmt-field-money (v params at)
  (if (realp v)
      (%fmt-float-pad
       (%fixed-decimal v (%fmt-int params 0 2) (%fmt-int params 1 1) at)
       (%fmt-nth params 2) (%fmt-pad-char params 3 " ") t)
      (%fmt-nonreal-field v (%fmt-nth params 2) nil)))

;;; ~C: the glyph, ~@C the #\ reader syntax, ~:C the character name for
;;; non-graphic characters.
(defun %fmt-char-directive (v colon at)
  (cond (at (%prin1-piece v))
   (colon (let ((s (%prin1-piece v))) (if (> (length s) 2) (subseq s 2) s)))
   (t (%princ-piece v))))

;;; ------------------------------------------------------------- composites

;;; ~(...~): case conversion of the processed body.
(defun %fmt-case (ctrl end all out pos i colon at)
  (let* ((close (%fmt-match ctrl pos end #\)))
         (r (%fmt-run ctrl pos close all i out))
         (body (subseq (nth 0 r) (length out)))
         (conv
          (cond ((and colon at) (string-upcase body))
                (colon (string-capitalize body))
                (at (%fmt-cap-first body))
                (t (string-downcase body)))))
    (list (%fmt-cat out conv) (%fmt-after ctrl close end) (nth 1 r) (nth 2 r))))

;;; ~[...~]: ~@[ processes its clause only for a true argument (which it leaves
;;; for the clause to consume), ~:[ selects false/true, otherwise the argument
;;; (or the ~n[ / ~#[ parameter) selects a clause by index.
(defun %fmt-cond-directive (ctrl end all out pos i params colon at)
  (let* ((cl (%fmt-clauses ctrl pos end))
         (segs (nth 0 cl))
         (after (%fmt-after ctrl (nth 1 cl) end)))
    (cond (at (%fmt-cond-at ctrl all out after segs i))
          (colon (%fmt-cond-colon ctrl all out after segs i))
          (t (%fmt-cond-index ctrl all out after segs i params)))))

(defun %fmt-cond-at (ctrl all out after segs i)
  (if (null (%fmt-arg all i #\[))
      (list out after (+ i 1) nil)
      (%fmt-clause ctrl all out after (nth 0 segs) i)))

(defun %fmt-cond-colon (ctrl all out after segs i)
  (%fmt-clause ctrl all out after (nth (if (%fmt-arg all i #\[) 1 0) segs)
               (+ i 1)))

(defun %fmt-cond-index (ctrl all out after segs i params)
  (let* ((given (%fmt-nth params 0))
         (sel (if (null given) (%fmt-arg all i #\[) given))
         (ni (if (null given) (+ i 1) i)))
    (%fmt-clause ctrl all out after (%fmt-select segs sel) ni)))

(defun %fmt-select (segs k)
  (if (and (integerp k) (>= k 0) (< k (length segs)))
      (nth k segs)
      (%fmt-default segs)))

(defun %fmt-default (segs)
  (let ((rest segs) (found nil))
    (while (consp rest)
      (if (nth 2 (car rest)) (setq found (car rest)))
      (setq rest (cdr rest)))
    found))

(defun %fmt-clause (ctrl all out after seg i)
  (if (null seg)
      (list out after i nil)
      (let ((r (%fmt-run ctrl (nth 0 seg) (nth 1 seg) all i out)))
        (list (nth 0 r) after (nth 1 r) (nth 2 r)))))

;;; ~{...~}: the four iteration shapes. An empty body takes the control from the
;;; next argument, ~n{ caps the passes, and ~:} runs the body at least once. A ~^
;;; inside the body ends the iteration without propagating -- a ~:{ / ~:@{ pass
;;; only, the next sublist starting at once; a ~:^ ends those too (CLHS 22.3.9.2).
(defun %fmt-iterate (ctrl end all out pos i params colon at)
  (let* ((close (%fmt-match ctrl pos end #\}))
         (sh (%fmt-shape ctrl (+ close 1) end))
         (after (nth 0 sh))
         (empty (= pos close))
         (body (if empty (%fmt-arg all i #\{) ctrl))
         (bend (if empty nil close))
         (bi (if empty (+ i 1) i))
         (items (if at all (%fmt-args (%fmt-arg all bi #\{))))
         (r
          (%fmt-passes body (if empty 0 pos) bend items (if at bi 0) out
                       (%fmt-int params 0 -1) (nth 2 sh) colon)))
    (list (nth 0 r) after (if at (nth 1 r) (+ bi 1)) nil)))

;;; The passes over the items from cur on, each item a sublist or all of them one
;;; argument list; a negative maxn does not cap them. Returns (list out cur).
;;; The pieces are COLLECTED and joined once (%fmt-join): growing one accumulator
;;; with %fmt-cat per pass rebuilds the whole text every pass, which is quadratic
;;; in the output on its own. The pass count is bounded by %fmt-count, an O(1)
;;; read of the level's argument set rather than a list walk per test.
(defun %fmt-passes (ctrl start end items cur out maxn force sublists)
  (let ((pieces (list out))
        (lead (%fmt-lead out))
        (n (%fmt-count items))
        (passes 0)
        (go t))
    (while go
      (if (or (and (>= cur n) (not (and force (= passes 0)))) (= passes maxn))
          (setq go nil)
          (let* ((r
                  (%fmt-run ctrl start end
                            (if sublists (%fmt-sublist items cur n) items)
                            (if sublists 0 cur) lead))
                 (text (nth 0 r))
                 (next (if sublists (+ cur 1) (nth 1 r))))
            (setq pieces (cons (subseq text (length lead)) pieces))
            (setq lead (%fmt-lead text))
            (setq passes (+ passes 1))
            (if (or (if sublists (eq (nth 2 r) ':all) (nth 2 r))
                    (and (< maxn 0) (<= next cur)) (>= next n))
                (setq go nil))
            (setq cur next))))
    (list (%fmt-join pieces) cur)))

;;; The end of out's last line, what a pass's text goes behind: no more of it than
;;; 99 characters, or each pass over one long line would copy all of it.
(defun %fmt-lead (out)
  (let ((col (%fmt-column out)))
    (subseq out (- (length out) (if (> col 99) 99 col)))))

;;; A ~:{ / ~:@{ pass's argument set, with the number of the sublists after it
;;; (what ~:^ asks) behind it; the forced pass of ~:} over none runs against
;;; an empty one, so its first read is the one that signals, as SBCL's does.
(defun %fmt-sublist (all cur n)
  (append (%fmt-args (if (< cur n) (%fmt-arg all cur #\{) nil))
          (list (- n cur 1))))
