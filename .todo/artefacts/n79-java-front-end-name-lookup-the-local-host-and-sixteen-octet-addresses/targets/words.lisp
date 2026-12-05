;; Written here: the words a --native executable's resolver (musl's getaddrinfo, through
;; the runner) answers a connect to a name with, for names that reach no other host.
(dolist (host '("no-such-host.invalid" "[::1]" "a b" ""))
  (format t "~S: ~A~%" host
          (handler-case (let ((s (rontolisp:tcp-connect host 1))) (if s "connected" "nil"))
            (error (c) (format nil "~A" c)))))
