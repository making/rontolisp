;;;; stdin.lisp -- component stdin reads over wit-imported wasi:cli/stdin@0.3.0.
;;;;
;;;; This is the --component stdin machinery (spliced by eval/StdinLibrary): alone
;;;; with the stdin-dispatch.lisp dispatchers when an async program reads stdin,
;;;; or alongside sockets.lisp, whose %io-*/%*-future dispatchers fall through to
;;;; the %stdin-*-or-raw-f helpers below. The interpreter and the JVM keep their
;;;; native stdin; Preview 1 keeps the blocking fd_read; a NON-async component
;;;; program keeps the preview1 adapter's stdin branch untouched (it gains nothing
;;;; from the migration, and its bytes stay stable).
;;;;
;;;; Mechanics -- the preview1 adapter's stdin cache, in Lisp: ONE readable stream
;;;; from read-via-stream, cached in a defvar (the returned result future is
;;;; dropped immediately; EOF is signalled by the stream status, not the future),
;;;; plus a chunk buffer + cursor + eof mark. Reads buffer one host chunk at a
;;;; time, like sockets.lisp (the same documented divergence from the
;;;; byte-at-a-time interpreter/JVM reads). The %stdin-*-f internals are
;;;; async-defuns so an async body's promoted read suspends the task instead of
;;;; blocking the instance; the sync surface forces them at the dispatch level.

;; The WIT interface is lowered by StdinLibrary (which calls
;; WitImportDirective.lower itself), so this directive never reaches
;; WitImportInliner -- but it is written here, in stdin.lisp's own source, so the
;; file reads as the program it is. The component binds the interface against the
;; fixed import block's own stdin instance (WasmComponentBuilder lowers it FROM
;; the block; a second import of the same interface would be invalid).
(rontolisp:wit-import "stdin.wit"
                      :interface "wasi:cli/stdin@0.3.0"
                      :package %stdin)

;;; --- the cached stdin stream + chunk buffer (the adapter's cache, in Lisp) ---

(defvar rontolisp::*stdin-stream* nil)
(defvar rontolisp::*stdin-buf* nil)
(defvar rontolisp::*stdin-cursor* 0)
(defvar rontolisp::*stdin-eof* nil)

(defun rontolisp::%stdin-ensure ()
  (if rontolisp::*stdin-stream*
      rontolisp::*stdin-stream*
      (let ((pair (%stdin:read-via-stream)))
        (%stdin:stdin-future-drop-readable (car (cdr pair)))
        (setq rontolisp::*stdin-stream* (car pair))
        rontolisp::*stdin-stream*)))

(rontolisp:async-defun rontolisp::%stdin-fill ()
  ;; Refill the chunk buffer from the stdin stream; nil (and the eof mark) at EOF.
  ;; A chunk is a packed (unsigned-byte 8) vector -- the stream<u8> read lifts
  ;; the octets as they are -- so the cursor below walks BYTES, and a character
  ;; is assembled from them (a multi-byte sequence a chunk boundary splits still
  ;; decodes whole, the refill happening between its bytes).
  (let ((chunk
         (rontolisp:await
          (%stdin:stdin-stream-read (rontolisp::%stdin-ensure)))))
    (if (and chunk (> (length chunk) 0))
        (progn
          (setq rontolisp::*stdin-buf* chunk)
          (setq rontolisp::*stdin-cursor* 0)
          t)
        (progn
          (setq rontolisp::*stdin-eof* t)
          nil))))

(defun rontolisp::%stdin-buf-ready ()
  (if rontolisp::*stdin-buf*
      (< rontolisp::*stdin-cursor* (length rontolisp::*stdin-buf*))
      nil))

(defun rontolisp::%stdin-pop-byte ()
  (let ((b (aref rontolisp::*stdin-buf* rontolisp::*stdin-cursor*)))
    (setq rontolisp::*stdin-cursor* (+ rontolisp::*stdin-cursor* 1))
    b))

(rontolisp:async-defun rontolisp::%stdin-read-byte-f ()
  (if (rontolisp::%stdin-buf-ready)
      (rontolisp::%stdin-pop-byte)
      (if rontolisp::*stdin-eof*
          nil
          (if (rontolisp:await (rontolisp::%stdin-fill))
              (rontolisp::%stdin-pop-byte)
              nil))))

(rontolisp:async-defun rontolisp::%stdin-read-char-f ()
  ;; One character decoded octet by octet, the way sockets.lisp's
  ;; %sock-read-char-f does it: an octet that cannot continue the lead's sequence
  ;; is put back (the cursor steps back over it), to start the next character,
  ;; and what was taken is one U+FFFD.
  (let ((b0 (rontolisp:await (rontolisp::%stdin-read-byte-f))))
    (cond ((null b0) nil)
          ((< b0 128) (code-char b0))
          ((or (< b0 194) (> b0 244)) (code-char 65533))
          (t (let ((n (if (< b0 224) 1 (if (< b0 240) 2 3)))
                   (cp (- b0 (if (< b0 224) 192 (if (< b0 240) 224 240))))
                   (lo (if (= b0 224) 160 (if (= b0 240) 144 128)))
                   (hi (if (= b0 244) 143 191)))
               (while (> n 0)
                 (let ((b (rontolisp:await (rontolisp::%stdin-read-byte-f))))
                   (if (and b (>= b lo) (<= b hi))
                       (progn
                         (setq cp (+ (* cp 64) (- b 128)))
                         (setq n (- n 1))
                         (setq lo 128)
                         (setq hi 191))
                       (progn
                         (if b
                             (setq rontolisp::*stdin-cursor*
                                   (- rontolisp::*stdin-cursor* 1)))
                         (setq n -1)))))
               (code-char
                (if (and (= n 0) (or (< cp 55296) (> cp 57343))) cp 65533)))))))

(rontolisp:async-defun rontolisp::%stdin-read-line-f ()
  ;; The line and read-line's missing-newline-p: t when the end of input, not a
  ;; newline, ended it -- and beside the nil at end of input.
  (let ((acc "") (got nil) (done nil) (newline nil))
    (while (not done)
      (let ((c (rontolisp:await (rontolisp::%stdin-read-char-f))))
        (if (null c)
            (setq done t)
            (progn
              (setq got t)
              (if (= (char-code c) 10)
                  (progn
                    (setq newline t)
                    (setq done t))
                  (setq acc (concatenate 'string acc (%princ-piece c))))))))
    (if got
        (let* ((len (length acc))
               (line
                (if (and (> len 0) (= (char-code (char acc (- len 1))) 13))
                    (subseq acc 0 (- len 1))
                    acc)))
          (%quiet-values line (not newline)))
        (%quiet-values nil t))))

;;; --- the stdin-or-raw helpers: the seam sockets.lisp's and stdin-dispatch.lisp's
;;; dispatchers share. A nil stream designator is stdin; anything else is a native
;;; handle (file / string stream) served by the %...-raw built-ins. stdin-stub.lisp
;;; defines the same three names as raw passthroughs for serve mode, where the
;;; service world has no stdin. ---

;;; A non-handle designator (nil, or the t the unbound *standard-input* holds)
;;; is the host stdin stream; a handle -- a WASI fd or a string stream's record --
;;; goes to the native built-in. A synonym stream resolves to what it names
;;; first (%stream-target), or it would read as a non-handle.
(rontolisp:async-defun rontolisp::%stdin-read-line-or-raw-f (s)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-line-raw designator)
        (rontolisp:await (rontolisp::%stdin-read-line-f)))))

(rontolisp:async-defun rontolisp::%stdin-read-char-or-raw-f (s)
  ;; The native read-char's 0/1-arg form signals at EOF (eof-error-p defaults
  ;; to t), so the stdin path must too -- and with the SAME condition CLASS the
  ;; native lowering uses (LispMacroExpander.endOfFileSignal), not merely a
  ;; look-alike message: a (handler-case (read-char) (end-of-file () ...)) has to
  ;; catch it here exactly as it does on the interpreter and the JVM. The socket
  ;; arm of %read-char-future signals the same class for the same reason.
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-char-raw designator)
        (let ((c (rontolisp:await (rontolisp::%stdin-read-char-f))))
          (if c c (error 'end-of-file))))))

;;; The eof-argument twins. The stdin arm answers off the SAME chunk buffer the plain
;;; reads above drain -- the native %read-*-raw would read host fd 0 and never see
;;; what the buffer already holds -- and applies the eof arguments on top of the
;;; nil-at-EOF those reads give. read-line keeps its missing-newline-p second value,
;;; and answers t beside the eof-value, as the native read does. A handle designator
;;; keeps the native built-in with the eof arguments passed through.
(rontolisp:async-defun rontolisp::%stdin-read-line-eof-or-raw-f
    (s eof-error-p eof-value)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-line-raw designator eof-error-p eof-value)
        (let* ((vals
                (%quiet-multiple-value-list
                 (rontolisp:await (rontolisp::%stdin-read-line-f))))
               (l (car vals)))
          (if l
              (%quiet-values l (car (cdr vals)))
              (%quiet-values (if eof-error-p (error 'end-of-file) eof-value)
                             t))))))

(rontolisp:async-defun rontolisp::%stdin-read-char-eof-or-raw-f
    (s eof-error-p eof-value)
  (let* ((designator (or s *standard-input*)) (in (%stream-target designator)))
    (if (rontolisp::%stream-handle-p in)
        (rontolisp::%read-char-raw designator eof-error-p eof-value)
        (let ((c (rontolisp:await (rontolisp::%stdin-read-char-f))))
          (if c c (if eof-error-p (error 'end-of-file) eof-value))))))

(rontolisp:async-defun rontolisp::%stdin-read-byte-or-raw-f (s)
  ;; A raw PASSTHROUGH, unlike its two siblings above: the native read-byte now
  ;; takes the standard-stream designator itself, so a nil / t stream reaches the
  ;; preview1 adapter's own stdin -- byte-exact and identical to what the other
  ;; three backends read -- instead of the error this used to signal. It is NOT
  ;; routed through the stdin.lisp chunk buffer because that buffer is a STRING
  ;; whose cursor walks decoded characters; binary octets must not be
  ;; UTF-8-decoded on the way through. The consequence is the documented mixing
  ;; limit, unchanged: an async program that reads stdin both as bytes and as
  ;; lines/characters holds two host stdin streams and their interleaving is
  ;; implementation-specific.
  (rontolisp::%read-byte-raw s))

;;; peek-char on standard input: the character %stdin-read-char-f would read,
;;; its octets left at the cursor for every read after it. The look is
;;; %sock-peek-octets, the dispatch file's decoder; when the chunk ends before an
;;; octet the read would look at, it is refilled, the unread octets kept in front
;;; of the fresh chunk, until it holds them all. Only that wait is an async body.
;;; WasmSocketsRewrite drops these defuns from a program that never peeks.

;; A character, t when the chunk must hold more first, nil at the end of input.
(defun rontolisp::%stdin-peek-decode ()
  (let ((buf rontolisp::*stdin-buf*) (more (not rontolisp::*stdin-eof*)))
    (if buf
        (rontolisp::%sock-peek-octets buf rontolisp::*stdin-cursor* (length buf)
                                      more)
        more)))

;; Puts the octets BUF held from CURSOR, which a refill dropped, in front of the
;; chunk it brought (whose cursor the fill left at 0). One declared loop, not
;; replace: replace cost a component reading stdin alone 4.6 KB, the loop 1.3.
(defun rontolisp::%stdin-keep (buf cursor)
  (if (and buf (< cursor (length buf)))
      (let ((old buf) (chunk rontolisp::*stdin-buf*) (at cursor))
        (declare (type (simple-array (unsigned-byte 8) (*)) old chunk)
                 (fixnum at))
        (let* ((kept (- (length old) at))
               (n (+ kept (length chunk)))
               (joined (make-array n :element-type '(unsigned-byte 8)))
               (i 0))
          (declare (fixnum kept n i)
                   (type (simple-array (unsigned-byte 8) (*)) joined))
          (while (< i n)
            (setf (aref joined i)
                  (if (< i kept) (aref old (+ at i)) (aref chunk (- i kept))))
            (setq i (+ i 1)))
          (setq rontolisp::*stdin-buf* joined)))))

(rontolisp:async-defun rontolisp::%stdin-peek-wait-f (eof-error-p eof-value)
  (let ((c t))
    (while (eq c t)
      (let ((buf rontolisp::*stdin-buf*) (cursor rontolisp::*stdin-cursor*))
        (if (rontolisp:await (rontolisp::%stdin-fill))
            (rontolisp::%stdin-keep buf cursor)))
      (setq c (rontolisp::%stdin-peek-decode)))
    (if c c (if eof-error-p (error 'end-of-file) eof-value))))

;; The dispatchers' non-socket peek, every argument filled in by the rewrite: a
;; handle is the native built-in, given the designator as the caller wrote it.
;; A future only when the peek must wait, forced here when FORCE (the sync
;; %io-peek-char); await passes a plain value through.
(defun rontolisp::%stdin-peek-char-or-raw (s eof-error-p eof-value force)
  (if (rontolisp::%stream-handle-p (%stream-target (or s *standard-input*)))
      (rontolisp::%peek-char-raw s eof-error-p eof-value)
      (let ((c (rontolisp::%stdin-peek-decode)))
        (if (eq c t)
            (if force
                (rontolisp::%future-force
                 (rontolisp::%stdin-peek-wait-f eof-error-p eof-value))
                (rontolisp::%stdin-peek-wait-f eof-error-p eof-value))
            (if c c (if eof-error-p (error 'end-of-file) eof-value))))))
