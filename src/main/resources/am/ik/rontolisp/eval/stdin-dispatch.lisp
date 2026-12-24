;;;; stdin-dispatch.lisp -- the %io-*/%*-future dispatch defuns for a --component
;;;; program that reads stdin WITHOUT touching sockets. When sockets.lisp is
;;;; spliced, ITS dispatchers own these names (falling through to the same
;;;; %stdin-*-or-raw-f helpers), and this file is not spliced.
;;;;
;;;; A top-level rontolisp::%io-read-line defun is the gate the WASM compiler's
;;;; socket/stdin I/O rewrite keys on: sync-context reads are redirected onto the
;;;; %io-* defuns (which force the async internals through the blocking scheduler
;;;; drive), async-context reads are promoted onto (rontolisp:await
;;;; (%...-future ...)) so a pending stdin read suspends the task. The write and
;;;; close entries are raw passthroughs here -- no socket can exist -- but they
;;;; must be defined because the rewrite redirects those built-ins whenever it
;;;; runs at all.

(rontolisp:async-defun rontolisp::%read-line-future (&optional s)
  (rontolisp:await (rontolisp::%stdin-read-line-or-raw-f s)))

(rontolisp:async-defun rontolisp::%read-char-future (&optional s)
  (rontolisp:await (rontolisp::%stdin-read-char-or-raw-f s)))

(rontolisp:async-defun rontolisp::%read-byte-future (&optional s)
  (rontolisp:await (rontolisp::%stdin-read-byte-or-raw-f s)))

;;; The stream DESIGNATOR is resolved HERE, before the nil test -- a synonym
;;; stream included. See the same comment in sockets.lisp.
(defun rontolisp::%io-read-line (&optional s)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-line-raw designator)
        (rontolisp::%future-force (rontolisp::%read-line-future in)))))

(defun rontolisp::%io-read-char (&optional s)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-char-raw designator)
        (rontolisp::%future-force (rontolisp::%read-char-future in)))))

(defun rontolisp::%io-read-byte (&optional s)
  (if (null s)
      (rontolisp::%future-force (rontolisp::%read-byte-future s))
      (rontolisp::%read-byte-raw s)))

(defun rontolisp::%io-write-line (s &optional stream)
  (rontolisp::%write-line-raw s stream))

(defun rontolisp::%io-write-string (s &optional stream)
  (rontolisp::%write-string-raw s stream))

(defun rontolisp::%io-write-byte (b stream)
  (rontolisp::%write-byte-raw b stream))

(defun rontolisp::%io-fresh-line (&optional stream)
  (rontolisp::%fresh-line-raw stream))

(defun rontolisp::%io-close (stream) (rontolisp::%close-raw stream))

(defun rontolisp::%io-force-output (&optional stream)
  (rontolisp::%force-output-raw stream))

(defun rontolisp::%io-finish-output (&optional stream)
  (rontolisp::%force-output-raw stream))

;;; open-stream-p and listen are redirected by the same rewrite, so they need
;;; definitions here too or the call compiles to a call-time error and TRAPS --
;;; which is what (open-stream-p *error-output*) used to do in a socket-free
;;; component. No socket can exist in this splice, so both fall through to the
;;; native built-in under its raw alias, exactly what sockets.lisp's dispatcher
;;; gives a non-socket: open-stream-p reads the stream value's closed mark, and
;;; listen answers a string input stream from its record while anything else
;;; reaches the call-time unsupported stub -- the same "no non-blocking probe"
;;; trap the wasm backend always gave.
(defun rontolisp::%io-open-stream-p (s) (rontolisp::%open-stream-p-raw s))

(defun rontolisp::%io-listen (&optional s) (rontolisp::%listen-raw s))

;;; The bounded sequence ops and the eof-tolerant reads the rewrite also
;;; redirects: raw passthroughs here (no socket can exist). The %...-future twins
;;; are plain defuns -- rontolisp:await passes a settled plain value through -- so
;;; a top-level (read-byte f nil -1) keeps the native built-in's exact semantics.
;;;
;;; This name set must stay IDENTICAL to sockets.lisp's, every argument shape
;;; included: the rewrite picks its target by call shape and does not know which of
;;; the two files got spliced, so a shape defined in only one of them compiles to
;;; "the function RONTOLISP::%IO-... is undefined" (or an arity error) in the other
;;; splice. Pinned by StdinLibraryTest.

(defun rontolisp::%io-read-byte-eof (s eof-error-p &optional eof-value)
  (rontolisp::%read-byte-raw s eof-error-p eof-value))

(defun rontolisp::%read-byte-eof-future (s eof-error-p &optional eof-value)
  (rontolisp::%read-byte-raw s eof-error-p eof-value))

(defun rontolisp::%io-read-char-eof (s eof-error-p &optional eof-value)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-char-raw designator eof-error-p eof-value)
        (rontolisp::%future-force
         (rontolisp::%read-char-eof-future in eof-error-p eof-value)))))

(rontolisp:async-defun rontolisp::%read-char-eof-future
    (s eof-error-p &optional eof-value)
  (rontolisp:await
   (rontolisp::%stdin-read-char-eof-or-raw-f s eof-error-p eof-value)))

(defun rontolisp::%io-read-line-eof (s eof-error-p &optional eof-value)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-line-raw designator eof-error-p eof-value)
        (rontolisp::%future-force
         (rontolisp::%read-line-eof-future in eof-error-p eof-value)))))

(rontolisp:async-defun rontolisp::%read-line-eof-future
    (s eof-error-p &optional eof-value)
  (rontolisp:await
   (rontolisp::%stdin-read-line-eof-or-raw-f s eof-error-p eof-value)))

;; The character a read would take from CHUNK's octets at AT, which stay there:
;; t when END comes before an octet that read looks at and MORE may come, MORE
;; at the end of the chunk. sockets.lisp's and runner-sockets.lisp's, the one
;; decoder stdin.lisp's peek looks with (StdinLibraryTest pins the three equal).
(defun rontolisp::%sock-peek-octets (chunk at end more)
  (declare (type (simple-array (unsigned-byte 8) (*)) chunk) (fixnum at end))
  (if (< at end)
      (let ((b0 (aref chunk at)))
        (declare (fixnum b0))
        (if (or (< b0 194) (> b0 244))
            (code-char (if (< b0 128) b0 65533))
            (let ((n (if (< b0 224) 1 (if (< b0 240) 2 3)))
                  (cp (- b0 (if (< b0 224) 192 (if (< b0 240) 224 240))))
                  (lo (if (= b0 224) 160 (if (= b0 240) 144 128)))
                  (hi (if (= b0 244) 143 191)))
              (declare (fixnum n cp lo hi))
              (setq at (+ at 1))
              (while (> n 0)
                (if (< at end)
                    (let ((b (aref chunk at)))
                      (declare (fixnum b))
                      (if (and (>= b lo) (<= b hi))
                          (progn
                            (setq cp (+ (* cp 64) (- b 128)))
                            (setq n (- n 1))
                            (setq at (+ at 1))
                            (setq lo 128)
                            (setq hi 191))
                          (setq n -1)))
                    (setq n (if more -2 -1))))
              (if (= n -2)
                  t
                  (code-char
                   (if (and (= n 0) (or (< cp 55296) (> cp 57343)))
                       cp
                       65533))))))
      more))

(defun rontolisp::%io-peek-char (s eof-error-p &optional eof-value)
  (rontolisp::%stdin-peek-char-or-raw s eof-error-p eof-value t))

(defun rontolisp::%peek-char-future (s eof-error-p &optional eof-value)
  (rontolisp::%stdin-peek-char-or-raw s eof-error-p eof-value nil))

;; :end stays nil for the native built-in: it takes nil as "the whole buffer",
;; and a rank-2 packed float array has no length (.kb/binary-sequence-io.md).
(defun rontolisp::%io-read-sequence (seq s &optional start end)
  (rontolisp::%read-sequence-raw seq s :start (if start start 0) :end end))

(defun rontolisp::%read-sequence-future (seq s &optional start end)
  (rontolisp::%read-sequence-raw seq s :start (if start start 0) :end end))

(defun rontolisp::%io-write-sequence (seq s &optional start end)
  (rontolisp::%write-sequence-raw seq s :start (if start start 0) :end end))
