(load "setup.lisp")
(setf sb-ext:*invoke-debugger-hook*
      (lambda (c h) (declare (ignore h))
        (format *error-output* "  [unhandled in ~S: ~A]~%" (bt2:thread-name (bt2:current-thread)) c) (finish-output *error-output*)
        (sb-thread:abort-thread)))
(load "../fx/threads.lisp")
(terpri)
(sb-ext:exit :code 0 :abort nil)
