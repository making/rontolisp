;; The usocket package's server, upstream's system usocket-server: socket-server over
;; usocket.lisp's socket-listen and socket-accept, the variables a handler finds its
;; peer in, and upstream's two example handlers. Apart from usocket.lisp because a
;; server may start threads, which no other usocket program carries: spliced only into
;; a program that names one of these, and read with the target's features and, for what
;; that program names, the three UsocketLibrary describes. What it does is upstream
;; usocket's on SBCL, measured (.kb/tcp-sockets.md, "socket-server"), but for what the
;; target cannot do:
;;
;; - TCP only: :protocol :datagram (UDP) signals. :timeout and :max-buffer-size are a
;;   datagram server's, which a stream server ignores upstream too.
;; - A wasm module runs one thread: a server serves in the calling one there, and
;;   :in-new-thread and :multi-threading signal before anything listens.

(defvar usocket:*remote-host*)

(defvar usocket:*remote-port*)

;; The listener of the server the calling thread runs: what names the port of a server
;; on port 0, and what a handler closes to end its server.
(defvar usocket::*server*)

(defun usocket:socket-server (host port function &optional arguments &key
                                   in-new-thread (protocol :stream) timeout
                                   max-buffer-size element-type
                                   (reuse-address t) multi-threading name)
  (declare (ignore timeout max-buffer-size))
  (unless (eq protocol :stream)
    (error
     "usocket:socket-server: :protocol ~S is not supported, only :stream (TCP)"
     protocol))
  #+rontolisp-wasm
  (when (or in-new-thread multi-threading)
    (error
     "usocket:socket-server: ~A is not supported: a wasm module runs one thread"
     (if in-new-thread ":in-new-thread" ":multi-threading")))
  (let ((listener
         (usocket:socket-listen (usocket:host-to-hostname host) port
                                :reuse-address reuse-address
                                :element-type element-type)))
    #-rontolisp-wasm
    (when in-new-thread
      (return-from usocket:socket-server
                   (values (usocket::%usock-thread (or name "USOCKET Server")
                                                   #'usocket::%usock-serve
                                                   listener function arguments
                                                   multi-threading) listener)))
    (setq usocket::*server* listener)
    (usocket::%usock-serve listener function arguments multi-threading)))

(defun usocket::%usock-serve (listener function arguments multi-threading)
  ;; Takes LISTENER's connections one after another until an accept fails -- the
  ;; listener was closed, the thread destroyed -- or a handler leaves by an error or a
  ;; throw, which goes on to the caller. The listener is closed whichever it is.
  (unwind-protect (loop
                    (let ((socket (usocket:socket-accept listener)))
                      #-rontolisp-wasm
                      (if multi-threading
                          (usocket::%usock-thread "USOCKET Client"
                           #'usocket::%usock-handle-reporting socket function
                           arguments)
                          (usocket::%usock-handle socket function arguments))
                      #+rontolisp-wasm
                      (usocket::%usock-handle socket function arguments)))
    (usocket:socket-close listener)))

(defun usocket::%usock-handle (socket function arguments)
  ;; Runs the handler over one connection, closed however the handler leaves.
  (unwind-protect (let (#+rontolisp-remote-host
                        (usocket:*remote-host*
                         (usocket::%usock-octets
                          (usocket:get-peer-address socket)))
                        #+rontolisp-remote-port
                        (usocket:*remote-port* (usocket:get-peer-port socket)))
                    (apply function (usocket:socket-stream socket) arguments))
    (usocket:socket-close socket)))

(defun usocket::%usock-octets (text)
  ;; An address as the tcp accessors write it -- a dotted quad, or eight groups in
  ;; hexadecimal, none left out, perhaps % and a scope behind them -- as upstream's
  ;; vector of four or sixteen octets.
  (let* ((wide (find #\: text))
         (octets (make-array (if wide 16 4) :element-type '(unsigned-byte 8)))
         (at 0)
         (number 0))
    (dotimes (i (+ (length text) 1) octets)
      (let ((digit
             (if (< i (length text))
                 (digit-char-p (char text i) (if wide 16 10))
                 nil)))
        (cond (digit (setq number (+ (* number (if wide 16 10)) digit)))
              ((< at (length octets))
               (when wide
                 (setf (aref octets at) (ash number -8))
                 (setq at (+ at 1)))
               (setf (aref octets at) (logand number 255))
               (setq at (+ at 1))
               (setq number 0)))))))

;;; --- the threads ---

#-rontolisp-wasm
(defun usocket::%usock-thread (name function &rest arguments)
  ;; A thread applying FUNCTION: bordeaux-threads' where the program carries the shim,
  ;; so that bt:all-threads lists it and bt2:*default-special-bindings* holds in it.
  #+rontolisp-bordeaux-threads
  (bt2:make-thread (lambda () (apply function arguments)) :name name)
  #-rontolisp-bordeaux-threads
  (rontolisp:make-thread (lambda () (apply function arguments)) nil name))

#-rontolisp-wasm
(defun usocket::%usock-handle-reporting (socket function arguments)
  ;; %usock-handle in a thread nobody holds to learn what ended it.
  (handler-bind ((serious-condition
                  (lambda (condition)
                    (format *error-output*
                            "~&usocket:socket-server: a handler failed: ~A~%"
                            condition))))
    (usocket::%usock-handle socket function arguments)))

;;; --- upstream's example handlers ---

(defun usocket:default-tcp-handler (stream) (write-line "Hello world!" stream))

(defun usocket:echo-tcp-handler (stream)
  ;; Line by line until the peer ends its output (upstream's polls listen for ever).
  ;; The read that waits for the next line sends the one written.
  (do ((line (read-line stream nil) (read-line stream nil)))
      ((null line))
    (write-line line stream)))
