;;;; Runs the ci-spec.yaml cases under SBCL for CiSpecE2eTest's SBCL cross-check.
;;;;
;;;;   sbcl --script ci-spec-sbcl.lisp CASES-FILE [program arguments...]
;;;;
;;;; CASES-FILE holds one list of (INDEX . SOURCE) conses, in corpus order. Every case runs
;;;; in this one process, in order, as the interpreter leg runs them. Each case's output
;;;; is preceded by a line of a #\Soh character and its index, and ends on a line
;;;; boundary. A condition that reaches the debugger prints one line starting with a #\Stx
;;;; character and ends the top-level form it came from, not the run.

(require :sb-posix)
(require :asdf)

;; What rontolisp documents and SBCL does not do by default: `print' is `prin1' then a
;; newline (doc/en/reference/functions/print.md), the printer never breaks a line, the
;; reader's default float format is double-float (one float format), and float
;; arithmetic answers IEEE infinities and NaNs instead of trapping.
(sb-ext:without-package-locks
  (defun print (object &optional stream)
    (let ((s (cond ((null stream) *standard-output*) ((eq stream t) *terminal-io*) (t stream))))
      (prin1 object s)
      (terpri s)
      object)))
(setf *print-right-margin* most-positive-fixnum
      *read-default-float-format* 'double-float)
(sb-int:set-floating-point-modes :traps '())

(defvar *ci-cases*
  (with-open-file (in (second sb-ext:*posix-argv*) :external-format :utf-8)
    (read in)))

(defvar *ci-eof* (make-symbol "EOF"))

(defun ci-stream (fd)
  (sb-sys:make-fd-stream (sb-posix:dup fd) :output t :external-format :utf-8 :buffering :full))

(defun ci-report (control &rest arguments)
  (let ((s (if (open-stream-p *standard-output*) *standard-output* *error-output*)))
    (fresh-line s)
    (format s "~C~?~%" (code-char 2) control arguments)))

(defun ci-run (source)
  ;; Each case writes to standard streams of its own over duplicates of the descriptors,
  ;; so a case that closes one closes only its own, as a standard stream survives a close
  ;; in rontolisp; `t' as an output designator reaches the same output.
  (let* ((out (ci-stream 1))
         (err (ci-stream 2))
         (*standard-output* out)
         (*error-output* err)
         (*terminal-io* (make-two-way-stream *standard-input* out)))
    (with-input-from-string (in source)
      (loop
        (let ((form (handler-case (read in nil *ci-eof*)
                      (error (e)
                        (ci-report "READ-ERROR ~A" (type-of e))
                        (return)))))
          (when (eq form *ci-eof*)
            (return))
          ;; Only what reaches the debugger ends the form: a handler the case binds, and
          ;; a `signal' nobody handles, behave as they would at the top level.
          (catch 'ci-form
            (let ((sb-ext:*invoke-debugger-hook*
                    (lambda (condition hook)
                      (declare (ignore hook))
                      (ci-report "ERROR ~A: ~A" (type-of condition)
                                 (handler-case (substitute #\Space #\Newline (princ-to-string condition))
                                   (error () "?")))
                      (throw 'ci-form nil))))
              (sb-ext:with-timeout 30
                (eval form)))))))
    (dolist (s (list out err))
      (ignore-errors (fresh-line s))
      (ignore-errors (finish-output s))
      (ignore-errors (close s)))))

(dolist (c *ci-cases*)
  (format t "~C~D~%" (code-char 1) (car c))
  (finish-output)
  (ci-run (cdr c)))
(finish-output)
