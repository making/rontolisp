;; What the library's own functions cost whose numbers were declared: a line each.
(defvar *v* (coerce (loop for i below 400 collect (mod (* i 7) 50)) 'vector))
(defvar *w* (copy-seq *v*))
(defvar *l* (coerce *v* 'list))
(defvar *k* (copy-list *l*))
(defvar *s* "name=J%C3%BCrgen+M%C3%BCller&q=a%20b%26c&list=1,2,3&flag&empty=")
(defvar *t* "Jürgen Müller & sons: 100% / \"ok\" 日本語")
(defvar *o* (coerce (rontolisp:string-to-octets *t*) 'vector))
(defvar *types*
  (list '(integer 0 100) '(or null string) '(and number (not float))
        '(vector t 400) '(cons t t) '(member 1 2 3)))
(defun timed (name n thunk)
  (let ((least 1d9) (answer nil))
    (dotimes (k 12)
      (let ((start (get-internal-run-time)))
        (dotimes (i n) (setq answer (funcall thunk)))
        (setq least (min least (- (get-internal-run-time) start)))))
    (format t "~a ~s ~,6f~%" name answer
            (/ least (float internal-time-units-per-second 1d0)))))
(timed "equalp vectors" 400 (lambda () (equalp *v* *w*)))
(timed "equalp lists" 1600 (lambda () (equalp *l* *k*)))
(timed "equalp numbers" 800000 (lambda () (equalp 7 7)))
(timed "search lists" 1000 (lambda () (search '(49 6 14) *l*)))
(timed "search vectors" 400 (lambda () (search #(49 6 15) *v*)))
(timed "search key" 600 (lambda () (search '(50 7 16) *l* :key #'1+)))
(timed "search strings" 80000 (lambda () (search "sons" *t*)))
(timed "typep compound" 20000
       (lambda () (loop for y in *types* count (typep 7 y))))
(timed "octets to string" 8000
       (lambda () (length (rontolisp:octets-to-string *o*))))
(timed "url-decode" 1600 (lambda () (length (rontolisp:url-decode *s*))))
(timed "url-encode" 600 (lambda () (length (rontolisp:url-encode *t*))))
(timed "query-params" 1000 (lambda () (length (rontolisp:query-params *s*))))
(timed "parse-integer short" 30000 (lambda () (parse-integer "42")))
(timed "parse-integer seven" 20000 (lambda () (parse-integer "1234567")))
(timed "parse-integer spaces" 10000 (lambda () (parse-integer "    -42     ")))
(timed "parse-integer region" 15000
       (lambda () (parse-integer "abc1234567def" :start 3 :end 10)))
(timed "parse-integer radix" 20000
       (lambda () (parse-integer "7fffffff" :radix 16)))
(timed "parse-integer junk" 20000
       (lambda () (parse-integer "12345xyz" :junk-allowed t)))
(timed "subseq vector" 20000 (lambda () (length (subseq *v* 10 60))))
(timed "subseq octets" 80000 (lambda () (length (subseq *o* 10 20))))
(timed "replace vector" 20000
       (lambda () (length (replace *w* *v* :start1 0 :end2 100))))
(timed "replace list" 1000 (lambda () (length (replace *w* *l* :end2 100))))
(timed "fill vector" 4000 (lambda () (length (fill (make-array 50) 3))))
(print
 (list (rontolisp:octets-to-string *o*) (rontolisp:url-decode *s*)
       (rontolisp:url-encode *t*) (rontolisp:query-params *s*)))
(terpri)
