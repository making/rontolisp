;;;; sockets.lisp -- rontolisp:tcp-* over wit-imported wasi:sockets@0.3.0.
;;;;
;;;; This is the --component implementation (spliced by eval/SocketsLibrary when a
;;;; --component program references a rontolisp:tcp-* built-in or the usocket
;;;; package). The interpreter and the JVM keep their java.net.Socket
;;;; implementations; Preview 1 keeps the compile error (no host sockets).
;;;;
;;;; The whole of it is ordinary Lisp over the WIT bindings -- no core codegen and
;;;; no hand-written adapter (this file replaced adapter-sockets.wat). Mechanics:
;;;;   - `connect` is an `async func`, so its binding returns a FIRST-CLASS FUTURE;
;;;;     the synchronous tcp-connect surface forces it with rontolisp::%future-force
;;;;     (the blocking scheduler drive), and async bodies get the await-shaped
;;;;     promotion instead (the compile-time rewrite in the WASM compiler).
;;;;   - `listen` returns a stream<tcp-socket>; accept = one element read of that
;;;;     stream through the accept-stream alias built-in (a 4-byte handle element,
;;;;     the one non-u8 stream lift).
;;;;   - a connected socket's READ half is plumbed eagerly like the old adapter:
;;;;     receive() yields the recv stream (its future dropped immediately -- EOF
;;;;     is the stream status). The WRITE half is deferred to the first write
;;;;     (%sock-ensure-tx): a fresh stream.new pair's read end goes to send()
;;;;     (called at most once) and the write end stays for the write built-ins.
;;;;     The deferral is what lets tls.lisp's tls-upgrade route send() through
;;;;     the wasi:tls transform instead.
;;;;   - the socket HANDLE is an integer >= 200 in the file-stream handle space;
;;;;     the entry lives in the Lisp-side *sock-table*. The stream built-ins
;;;;     (read-line/read-byte/read-char/write-line/write-byte/close, plus
;;;;     read-sequence/write-sequence and the eof-tolerant 2-3-arg read-byte)
;;;;     reach it through the %io-* dispatch defuns the compiler rewrite
;;;;     targets; reads buffer one host chunk per socket (a documented
;;;;     divergence from the byte-at-a-time interpreter/JVM reads), and the
;;;;     chunk bookkeeping walks the chunk's BYTES -- the wire truth, a packed
;;;;     (unsigned-byte 8) vector -- with aref, never UTF-8-decoded characters
;;;;     (%str-byte-length still guards the WRITE side, where a payload is a
;;;;     string whose bytes are the wire's).
;;;;   - a READ DEADLINE (tcp-set-timeout) has no host knob -- wasi:sockets@0.3.0
;;;;     has no receive timeout -- so a read the host cannot answer at once races a
;;;;     wait-for timer (%future-race), and the loser is WITHDRAWN
;;;;     (stream.cancel-read). Nothing is ever left in flight on a recv stream:
;;;;     the same withdrawal is what makes listen a real probe (start a read,
;;;;     take it back when the host has nothing) and what lets close drop a stream
;;;;     another task is still reading. The race is read only for a program that
;;;;     can set a deadline (#+rontolisp-tcp-deadline, SocketsLibrary.DEADLINE):
;;;;     no other program's read or accept carries it or the clock it waits on.
;;;;   - a connected socket BUFFERS its writes and sends them when the program
;;;;     waits on any socket (a read that must ask the host, listen, accept,
;;;;     connect), at force-output / finish-output, close, a full buffer and the
;;;;     program's end ("the output buffer", below): one message written in pieces
;;;;     leaves as one host write instead of one segment per piece.

;; The WIT interfaces are lowered by SocketsLibrary (which calls
;; WitImportDirective.lower itself), so these directives never reach
;; WitImportInliner -- but they are written here, in sockets.lisp's own source, so
;; the file reads as the program it is.
(rontolisp:wit-import "sockets.wit"
                      :interface "wasi:sockets/types@0.3.0"
                      :package %sock)

(rontolisp:wit-import "sockets.wit"
                      :interface "wasi:sockets/ip-name-lookup@0.3.0"
                      :package %sock-dns)

;;; --- the socket table: fd -> (socket kind recv tx buf cursor eof mid-line
;;; deadline out out-fill [pace]) ---
;;; kind 1 = connected, 2 = listener, 3 = not connected yet (%tcp-socket's, which
;;; %tcp-connect-socket connects in place); recv = the recv byte stream (or, for a
;;; listener, the accept stream; for a socket whose connect is under way, the
;;; future a close settles); tx = the write end of the send pair (for a socket
;;; whose connect is under way, the connect's future); mid-line = whether the
;;; characters written so far left the line open; deadline = the read deadline in
;;; milliseconds, or nil; out = the output buffer of a connected socket (nil for a
;;; listener), out-fill = its byte count, pace (#+rontolisp-tls, "the output buffer"
;;; below) = nil, or for a TLS entry :idle and, while a piece of its output waits to
;;; go out, :sending. A closed entry's socket is nil. In a program that asks a
;;; listener for its connections (#+rontolisp-tcp-pending, %tcp-pending), a listener's
;;; buf = the socket the asking took and its tx = whether an accept waits.

(defvar rontolisp::*sock-table* (make-hash-table :test 'equal))
(defvar rontolisp::*sock-next-fd* 200)

;; The entries holding buffered output, flushed together whenever the program
;; waits on a socket.
(defvar rontolisp::*sock-dirty* nil)

;; Why the last connect, listen or accept answered nil: the host's error-code
;; (:connection-refused, :address-in-use, :name-unresolvable ...), which the Java
;; subset's sockets put in a JDK's words; nil before any failed.
(defvar rontolisp::*sock-last-error* nil)

;; The tcp-* surface's nil for a failure, the host's reason kept.
(defun rontolisp::%sock-failed (c)
  (setq rontolisp::*sock-last-error* (rontolisp:wit-error-payload c))
  nil)

;; The raw handle a stream designator names: an OPEN stream is a VALUE carrying its
;; handle in slot 0, and a synonym stream forwards to whatever its variable holds
;; now. This is the prelude's %stream-target written out of the %obj-* primitives,
;; deliberately: sockets.lisp is spliced by pipelines that do not all run the
;; prelude selection, and every socket operation goes through %sock-entry.
(defun rontolisp::%sock-handle (s)
  (if (%obj-is s '%SYNONYM-STREAM)
      (rontolisp::%sock-handle
       (funcall (the rontolisp::%function (%obj-ref s 1))))
      (if (%obj-is s '%STREAM) (%obj-ref s 0) s)))

;; The stream VALUE %sock-entry resolved last and its entry: a program reading a
;; socket a byte at a time names the same stream on every call, and the table's
;; lookup cost it a third of each byte. Only an open stream value is remembered (a
;; synonym stream answers what its variable holds now), and every remhash of the
;; table forgets it.
(defvar rontolisp::*sock-last-stream* nil)
(defvar rontolisp::*sock-last-entry* nil)

;; The table key is the RAW handle, so the designator is resolved first.
(defun rontolisp::%sock-entry (fd)
  (if (and fd (eq fd rontolisp::*sock-last-stream*))
      rontolisp::*sock-last-entry*
      (let* ((h (rontolisp::%sock-handle fd))
             (e (if (integerp h) (gethash h rontolisp::*sock-table*) nil)))
        (when (and e (%obj-is fd '%STREAM))
          (setq rontolisp::*sock-last-stream* fd)
          (setq rontolisp::*sock-last-entry* e))
        e)))

(defun rontolisp::%sock-handle-p (fd) (if (rontolisp::%sock-entry fd) t nil))

(defun rontolisp::%sock-of-kind (fd kind)
  ;; FD's entry where it is open and of KIND, else nil.
  (let ((e (rontolisp::%sock-entry fd)))
    (if (and e (= (rontolisp::%sock-e-kind e) kind)) e nil)))

(defun rontolisp::%sock-e-sock (e) (car e))
(defun rontolisp::%sock-e-kind (e) (car (cdr e)))
(defun rontolisp::%sock-e-recv (e) (car (cdr (cdr e))))
(defun rontolisp::%sock-e-tx (e) (car (cdr (cdr (cdr e)))))
(defun rontolisp::%sock-e-buf (e) (car (cdr (cdr (cdr (cdr e))))))
(defun rontolisp::%sock-e-cursor (e) (car (cdr (cdr (cdr (cdr (cdr e)))))))
(defun rontolisp::%sock-e-eof (e) (car (cdr (cdr (cdr (cdr (cdr (cdr e))))))))
(defun rontolisp::%sock-e-mid-line (e)
  (car (cdr (cdr (cdr (cdr (cdr (cdr (cdr e)))))))))

(defun rontolisp::%sock-e-deadline (e)
  (car (cdr (cdr (cdr (cdr (cdr (cdr (cdr (cdr e))))))))))

(defun rontolisp::%sock-set-mid-line (e mid-line)
  (rplaca (cdr (cdr (cdr (cdr (cdr (cdr (cdr e))))))) mid-line))

(defun rontolisp::%sock-set-deadline (e ms)
  (rplaca (cdr (cdr (cdr (cdr (cdr (cdr (cdr (cdr e)))))))) ms))

(defun rontolisp::%sock-set-buf (e chunk cursor)
  (rplaca (cdr (cdr (cdr (cdr e)))) chunk)
  (rplaca (cdr (cdr (cdr (cdr (cdr e))))) cursor))

(defun rontolisp::%sock-set-eof (e)
  (rplaca (cdr (cdr (cdr (cdr (cdr (cdr e)))))) t))

(defun rontolisp::%sock-set-tx (e tx) (rplaca (cdr (cdr (cdr e))) tx))

(defun rontolisp::%sock-e-out (e) (car (nthcdr 9 e)))
(defun rontolisp::%sock-e-out-fill (e) (car (nthcdr 10 e)))
(defun rontolisp::%sock-set-out-fill (e n) (rplaca (nthcdr 10 e) n))
#+rontolisp-tls (defun rontolisp::%sock-e-pace (e) (car (nthcdr 11 e)))
#+rontolisp-tls
(defun rontolisp::%sock-set-pace (e pace) (rplaca (nthcdr 11 e) pace))

(defun rontolisp::%sock-set-streams (e recv tx)
  ;; tls.lisp's tls-upgrade swaps the entry onto the cleartext stream ends IN
  ;; PLACE -- same fd before and after the upgrade (the component divergence
  ;; from the interpreter/JVM's new-handle convention, .kb/tcp-sockets.md), so
  ;; every stream built-in keeps dispatching on it unchanged.
  (rplaca (cdr (cdr e)) recv)
  (rontolisp::%sock-set-tx e tx))

;; Answers the stream VALUE over the freshly-minted handle: a socket is a stream
;; like any other here, so streamp / (typep s 'stream) answer for it exactly as
;; they do on the interpreter and the JVM. The TABLE is still keyed by the raw
;; handle -- %sock-entry resolves a designator down to it.
(defun rontolisp::%sock-register (sock kind recv tx)
  (let ((fd rontolisp::*sock-next-fd*))
    (setq rontolisp::*sock-next-fd* (+ fd 1))
    (setf (gethash fd rontolisp::*sock-table*)
          (list sock kind recv tx nil 0 nil nil nil
                (if (= kind 1)
                    (make-array 8192 :element-type '(unsigned-byte 8))
                    nil) 0 #+rontolisp-tls nil))
    (%obj-new '%STREAM fd (if (= kind 2) :socket-server :socket))))

;;; --- addresses: IPv4 literals parsed here, every other name looked up ---

(defun rontolisp::%sock-parse-ipv4 (host)
  ;; "a.b.c.d" -> (a b c d), or nil when the string is not a dotted quad. A plain
  ;; char-code walk (the url.lisp idiom): octet accumulator + dot counter, bad
  ;; characters and out-of-range octets bail to nil.
  (let ((len (length host)) (i 0) (n 0) (digits 0) (octets nil) (bad nil))
    (if (= len 0)
        nil
        (progn
          (while (< i len)
            (let ((c (char-code (char host i))))
              (if (= c 46)
                  (if (or (= digits 0) (> n 255))
                      (progn
                        (setq bad t)
                        (setq i len))
                      (progn
                        (setq octets (cons n octets))
                        (setq n 0)
                        (setq digits 0)))
                  (let ((d (- c 48)))
                    (if (or (< d 0) (> d 9) (> digits 2))
                        (progn
                          (setq bad t)
                          (setq i len))
                        (progn
                          (setq n (+ (* n 10) d))
                          (setq digits (+ digits 1))))))
              (setq i (+ i 1))))
          (if (or bad (= digits 0) (> n 255))
              nil
              (let ((quad (reverse (cons n octets))))
                (if (= (length quad) 4) quad nil)))))))

(defun rontolisp::%sock-parse-ipv6 (host)
  ;; "h:h:h:h:h:h:h:h" in hexadecimal, a :: standing for one or more groups of
  ;; zeros, then perhaps a % and the scope in decimal -> (groups scope); nil for any
  ;; other text. A plain char-code walk, as %sock-parse-ipv4's: cut is where the
  ;; scope starts, head and tail the groups before and after the ::, last first,
  ;; gap where the :: ends.
  (let ((len (length host))
        (cut 0)
        (i 0)
        (head nil)
        (tail nil)
        (gap nil)
        (n -1)
        (count 0)
        (scope 0)
        (bad nil))
    (while (and (< cut len) (/= (char-code (char host cut)) 37))
      (setq cut (+ cut 1)))
    (while (and (< i cut) (not bad))
      (let* ((c (char-code (char host i))) (d (digit-char-p (char host i) 16)))
        (cond (d
               (setq n (+ (* (if (< n 0) 0 n) 16) d))
               (if (> n 65535) (setq bad t)))
              ((and (= c 58) (>= n 0))
               (if gap (setq tail (cons n tail)) (setq head (cons n head)))
               (setq count (+ count 1))
               (setq n -1))
              ((and (= c 58) (not gap) (= i 0) (< 1 cut)
                    (= (char-code (char host 1)) 58))
               (setq gap 1)
               (setq i 1))
              ((and (= c 58) (not gap) (> i 0)
                    (= (char-code (char host (- i 1))) 58))
               (setq gap i))
              (t (setq bad t))))
      (setq i (+ i 1)))
    (if (>= n 0)
        (progn
          (if gap (setq tail (cons n tail)) (setq head (cons n head)))
          (setq count (+ count 1)))
        (if (not (and gap (= gap (- cut 1)))) (setq bad t)))
    (if (< cut len)
        (progn
          (setq i (+ cut 1))
          (if (= i len) (setq bad t))
          (while (and (< i len) (not bad))
            (let ((e (digit-char-p (char host i))))
              (if e (setq scope (+ (* scope 10) e)) (setq bad t)))
            (setq i (+ i 1)))))
    (if (or bad (if gap (> count 7) (/= count 8)))
        nil
        (let ((groups (nreverse tail)) (zeros (- 8 count)))
          (while (> zeros 0)
            (setq groups (cons 0 groups))
            (setq zeros (- zeros 1)))
          (while head
            (setq groups (cons (car head) groups))
            (setq head (cdr head)))
          (list groups scope)))))

(rontolisp:async-defun rontolisp::%sock-addr-f (host port)
  ;; The ip-socket-address of HOST:PORT for tcp-socket-connect / -bind. An address
  ;; in numbers, and localhost, is parsed here and needs no lookup permission; any
  ;; other name goes to wasi:sockets/ip-name-lookup (wasmtime's
  ;; -S allow-ip-name-lookup=y), and the first IPv4 address in the resolver's
  ;; preference order is the one taken, else its first -- the address the JDK's
  ;; InetAddress picks on the interpreter and the JVM, IPv4 first. A socket is made
  ;; of its address's family (tcp-socket-create of the variant's tag).
  (let ((quad
         (rontolisp::%sock-parse-ipv4
          (if (string= host "localhost") "127.0.0.1" host)))
        (six (rontolisp::%sock-parse-ipv6 host)))
    (cond (quad (cons :ipv4 (list :port port :address quad)))
          (six (cons :ipv6 (list :port port
                                 :flow-info 0
                                 :address (car six)
                                 :scope-id (car (cdr six)))))
          (t (let* ((addrs (rontolisp:await (%sock-dns:resolve-addresses host)))
                    (four addrs))
               ;; An ip-address lifts as (:IPV4 a b c d) / (:IPV6 h ...); this
               ;; file's :ipv4 reads :IPV4 under the reader's upcase premise.
               (while (and four (not (eq (car (car four)) :ipv4)))
                 (setq four (cdr four)))
               (if four
                   (cons :ipv4 (list :port port :address (cdr (car four))))
                   (cons :ipv6 (list :port port
                                     :flow-info 0
                                     :address (cdr (car addrs))
                                     :scope-id 0))))))))

;;; --- the host's resolver (LispNames.HOST_LOOKUP_INTERNAL, HOST_NAME_OF_INTERNAL,
;;; HOST_LOCAL_INTERNAL) over wasi:sockets/ip-name-lookup, which wasmtime answers
;;; under -S allow-ip-name-lookup=y. It has no reverse lookup, and a component is
;;; told no name of its host. A program that looks names up and opens no socket is
;;; spliced these three alone, with the ip-name-lookup directive
;;; (eval/SocketsLibrary), so each stands on its own. ---

(defun rontolisp::%host-lookup (name)
  ;; The addresses NAME has, octet vectors, those of four octets first, each family
  ;; in the resolver's order; or the words glibc gives the getaddrinfo error each
  ;; error code stands for, which a JDK on Linux reports (an invalid-argument is a
  ;; name glibc does not know).
  (handler-case (let ((fours nil) (sixteens nil))
                  (dolist (address
                           (rontolisp::%future-force
                            (%sock-dns:resolve-addresses name)))
                    (let* ((parts (cdr address))
                           (wide (if (eq (car address) :ipv4) 1 2))
                           (octets
                            (make-array (* (length parts) wide)
                                        :element-type '(unsigned-byte 8)))
                           (i 0))
                      (dolist (part parts)
                        (when (= wide 2)
                          (setf (aref octets i) (ash part -8))
                          (setq i (+ i 1)))
                        (setf (aref octets i) (logand part 255))
                        (setq i (+ i 1)))
                      (if (= wide 1)
                          (setq fours (cons octets fours))
                          (setq sixteens (cons octets sixteens)))))
                  (nconc (nreverse fours) (nreverse sixteens)))
    (rontolisp:wit-error (c)
      (let ((code (rontolisp:wit-error-payload c)))
        (cond ((or (eq code :name-unresolvable) (eq code :invalid-argument))
               "Name or service not known")
              ((eq code :temporary-resolver-failure)
               "Temporary failure in name resolution")
              ((eq code :permanent-resolver-failure)
               "Non-recoverable failure in name resolution")
              ((eq code :access-denied) "Permission denied")
              (t (princ-to-string code)))))))

(defun rontolisp::%host-name-of (octets) nil)

(defun rontolisp::%host-local () "a component is told no name of its host")

;;; --- plumbing (the old adapter's $plumb): the recv stream eagerly, the send
;;; half DEFERRED to the first write ---

(defun rontolisp::%sock-plumb (sock kind)
  ;; receive() is taken eagerly (its future dropped immediately -- EOF is the
  ;; stream status). The send half is deferred to %sock-ensure-tx at the first
  ;; write: tcp-socket.send may be called at most once, and deferring it is
  ;; what leaves room for tls.lisp's tls-upgrade to interpose the wasi:tls
  ;; transform between the cleartext writes and the wire. The peer sees no
  ;; difference -- nothing went out before the first write either way.
  (let* ((rpair (%sock:tcp-socket-receive sock)) (recv (car rpair)))
    (%sock:sock-future-drop-readable (car (cdr rpair)))
    (rontolisp::%sock-register sock kind recv nil)))

(defun rontolisp::%sock-ensure-tx (e)
  ;; First write: make the write pair and hand its read end to the (at most
  ;; once) tcp-socket.send. No await sits between the test and the store, so
  ;; the deferral is atomic under the single-threaded scheduler -- two tasks
  ;; sharing one socket cannot both call send.
  (let ((tx (rontolisp::%sock-e-tx e)))
    (if tx
        tx
        (let ((spair (%sock:sock-stream-new)))
          (%sock:sock-future-drop-readable
           (%sock:tcp-socket-send (rontolisp::%sock-e-sock e) (car spair)))
          (rontolisp::%sock-set-tx e (cdr spair))
          (cdr spair)))))

;;; --- the tcp-* surface (sync wrappers force; async bodies are rewritten onto
;;; the %...-future internals by the compiler's promotion pass) ---

(rontolisp:async-defun rontolisp::%tcp-connect-f (host port)
  ;; Failure (unreachable host, refused connection, a name that does not
  ;; resolve) yields nil, the WASM error convention -- matching fetch. The nil
  ;; convention lives HERE so the sync surface (a %future-force of this) and an
  ;; async body's promoted (await (%tcp-connect-f ...)) behave identically.
  #+rontolisp-tls (rontolisp:await (rontolisp::%sock-flush-all-f))
  #-rontolisp-tls (rontolisp::%sock-flush-all)
  (handler-case (let* ((addr
                        (rontolisp:await (rontolisp::%sock-addr-f host port)))
                       (sock (%sock:tcp-socket-create (car addr))))
                  (rontolisp:await (%sock:tcp-socket-connect sock addr))
                  (rontolisp::%sock-plumb sock 1))
    (rontolisp:wit-error (c) (rontolisp::%sock-failed c))))

(defun rontolisp:tcp-connect (host port)
  (rontolisp::%future-force (rontolisp::%tcp-connect-f host port)))

(defun rontolisp:tcp-listen (port &optional host)
  (handler-case (let* ((addr
                        (rontolisp::%future-force
                         (rontolisp::%sock-addr-f (if host host "0.0.0.0")
                                                  port)))
                       (sock (%sock:tcp-socket-create (car addr))))
                  (%sock:tcp-socket-bind sock addr)
                  (rontolisp::%sock-register sock 2
                                             (%sock:tcp-socket-listen sock)
                                             nil))
    (rontolisp:wit-error (c) (rontolisp::%sock-failed c))))

(rontolisp:async-defun rontolisp::%tcp-accept-f (listener)
  ;; A host error yields nil, like the old adapter's errno convention. Under the
  ;; listener's accept deadline (tcp-set-timeout) an accept the host could not
  ;; answer at once races a timer, as a read does (%sock-fill): the loser
  ;; withdrawn, a connection that came meanwhile still taken, and an empty
  ;; withdrawal signals `tcp-accept: Accept timed out` -- as a close of the listener
  ;; meanwhile, which withdraws the accept too, signals its own text. The race is
  ;; read only where the program can set a deadline (#+rontolisp-tcp-deadline).
  #+rontolisp-tls (rontolisp:await (rontolisp::%sock-flush-all-f))
  #-rontolisp-tls (rontolisp::%sock-flush-all)
  (handler-case (let* ((e
                        (or (rontolisp::%sock-of-kind listener 2)
                            (error "TCP-ACCEPT expects a listener handle")))
                       (stream (rontolisp::%sock-e-recv e))
                       (rd
                        (or #+rontolisp-tcp-pending (rontolisp::%sock-e-buf e)
                            (%sock:accept-stream-read stream)))
                       #+rontolisp-tcp-deadline
                       (ms (rontolisp::%sock-e-deadline e))
                       #+rontolisp-tcp-deadline (status nil))
                  #+rontolisp-tcp-pending (rontolisp::%sock-set-buf e nil 0)
                  #+rontolisp-tcp-pending (rontolisp::%sock-set-tx e t)
                  #+rontolisp-tcp-deadline
                  (when (and ms (not (rontolisp::%future-settled-p rd)))
                    (when (eql (rontolisp:await
                                (rontolisp::%future-race
                                 (list rd (rontolisp:wait-for ms)))) 1)
                      (setq status (%sock:accept-stream-cancel-read stream))))
                  (let ((sock (rontolisp:await rd)))
                    #+rontolisp-tcp-pending (rontolisp::%sock-set-tx e nil)
                    (cond (sock (rontolisp::%sock-plumb sock 1))
                          #+rontolisp-tcp-deadline
                          ((eql status 2)
                           (error "tcp-accept: Accept timed out"))
                          ((rontolisp::%sock-e-sock e) nil)
                          (t (error "tcp-accept: Socket closed")))))
    (rontolisp:wit-error (c) (rontolisp::%sock-failed c))))

(defun rontolisp:tcp-accept (listener)
  (rontolisp::%future-force (rontolisp::%tcp-accept-f listener)))

;; Whether an accept of LISTENER would answer at once, 1 or 0, and nil for what is no
;; open listener (LispNames.TCP_PENDING_INTERNAL): the accept stream asked as
;; %sock-probe-f asks a connection's, a read started and, where the host has nothing
;; yet, withdrawn. A socket that comes is the next accept's. While an accept of another
;; task waits the stream has its one read, and the next connection is that accept's.
#+rontolisp-tcp-pending
(defun rontolisp::%tcp-pending (listener)
  (rontolisp::%sock-flush-all)
  (let ((e (rontolisp::%sock-of-kind listener 2)))
    (cond ((null e) nil)
          ((rontolisp::%sock-e-tx e) 0)
          ((rontolisp::%sock-e-buf e) 1)
          (t (let* ((stream (rontolisp::%sock-e-recv e))
                    (sock (%sock:accept-stream-read stream)))
               (when (rontolisp:futurep sock)
                 (%sock:accept-stream-cancel-read stream)
                 (setq sock (rontolisp::%future-force sock)))
               (rontolisp::%sock-set-buf e sock 0)
               (if sock 1 0))))))

;;; --- a socket made before its connect (LispNames.TCP_SOCKET_INTERNAL,
;;; TCP_CONNECT_SOCKET_INTERNAL): bound first or not, connected in place within a
;;; time limit, and closed under a connect another task waits in. The host lends
;;; the socket to its connect until the connect ends, so one that a close or the
;;; limit ended the wait for is dropped at the connect's end
;;; (%sock-drop-after). ---

(defun rontolisp::%tcp-socket (host port)
  ;; A socket not connected yet, bound to HOST:PORT for an integer PORT (every
  ;; interface for a nil HOST), else not bound -- and not made, :unmade, until its
  ;; connect makes it of the family of the address it connects to; nil for a
  ;; failure, its reason kept. A socket whose bind failed is dropped.
  (handler-case (if port
                    (let* ((addr
                            (rontolisp::%future-force
                             (rontolisp::%sock-addr-f (if host host "0.0.0.0")
                                                      port)))
                           (sock (%sock:tcp-socket-create (car addr)))
                           (failed nil))
                      (handler-case (%sock:tcp-socket-bind sock addr)
                        (rontolisp:wit-error (c) (setq failed c)))
                      (if failed
                          (progn
                            (%sock:tcp-socket-drop sock)
                            (rontolisp::%sock-failed failed))
                          (rontolisp::%sock-register sock 3 nil nil)))
                    (rontolisp::%sock-register :unmade 3 nil nil))
    (rontolisp:wit-error (c) (rontolisp::%sock-failed c))))

(defun rontolisp::%sock-drop-after (sock connecting)
  ;; SOCK dropped once CONNECTING, the connect it is lent to, has ended.
  (funcall
   (rontolisp:async-lambda ()
     (handler-case (rontolisp:await connecting) (condition () nil))
     (%sock:tcp-socket-drop sock))))

(defun rontolisp::%sock-connected-in-place (e)
  ;; Entry E of a socket whose connect succeeded becomes a connected socket's:
  ;; the recv stream taken (%sock-plumb's), the output buffer made.
  (let ((rpair (%sock:tcp-socket-receive (rontolisp::%sock-e-sock e))))
    (%sock:sock-future-drop-readable (car (cdr rpair)))
    (rplaca (cdr e) 1)
    (rontolisp::%sock-set-streams e (car rpair) nil)
    (rplaca (nthcdr 9 e) (make-array 8192 :element-type '(unsigned-byte 8)))))

(rontolisp:async-defun rontolisp::%tcp-connect-socket-f (fd host port millis)
  ;; FD, a socket %tcp-socket made, connected to HOST:PORT within MILLIS (nil: as
  ;; long as the host's connect waits); nil for a failure, its reason kept --
  ;; :connect-timed-out for the limit, :closed for a close meanwhile. The connect
  ;; races the limit's timer and the future a close settles; the timer only in a
  ;; program that can set a deadline (#+rontolisp-tcp-deadline).
  #+rontolisp-tls (rontolisp:await (rontolisp::%sock-flush-all-f))
  #-rontolisp-tls (rontolisp::%sock-flush-all)
  (handler-case (let ((addr
                       (rontolisp:await (rontolisp::%sock-addr-f host port)))
                      (e (rontolisp::%sock-entry fd)))
                  (if (not
                       (and e (= (rontolisp::%sock-e-kind e) 3)
                            (rontolisp::%sock-e-sock e)
                            (null (rontolisp::%sock-e-tx e))))
                      (progn
                        (setq rontolisp::*sock-last-error*
                              (if e :invalid-state :closed))
                        nil)
                      (let* ((sock
                              (if (eq (rontolisp::%sock-e-sock e) :unmade)
                                  (car
                                   (rplaca e
                                    (%sock:tcp-socket-create (car addr))))
                                  (rontolisp::%sock-e-sock e)))
                             (connecting (%sock:tcp-socket-connect sock addr))
                             (closing (rontolisp::%future-new))
                             (winner 0))
                        (rontolisp::%sock-set-streams e closing connecting)
                        (unless (rontolisp::%future-settled-p connecting)
                          (setq winner
                                (rontolisp:await
                                 (rontolisp::%future-race
                                  #+rontolisp-tcp-deadline
                                  (if millis
                                      (list connecting closing
                                            (rontolisp:wait-for millis))
                                      (list connecting closing))
                                  #-rontolisp-tcp-deadline
                                  (list connecting closing)))))
                        (rontolisp::%sock-set-streams e nil nil)
                        (if (eql winner 0)
                            (progn
                              (rontolisp:await connecting)
                              (if (eq (rontolisp::%sock-entry fd) e)
                                  (progn
                                    (rontolisp::%sock-connected-in-place e)
                                    fd)
                                  ;; closed as the connect ended: the close
                                  ;; left the socket to it
                                  (progn
                                    (%sock:tcp-socket-drop sock)
                                    (setq rontolisp::*sock-last-error* :closed)
                                    nil)))
                            (progn
                              (rplaca e nil)
                              (rontolisp::%sock-drop-after sock connecting)
                              (setq rontolisp::*sock-last-error*
                               (if (eql winner 1) :closed :connect-timed-out))
                              nil)))))
    (rontolisp:wit-error (c) (rontolisp::%sock-failed c))))

(defun rontolisp::%tcp-connect-socket (fd host port millis)
  (rontolisp::%future-force
   (rontolisp::%tcp-connect-socket-f fd host port millis)))

;; Half of the connected socket FD ended (LispNames.TCP_SHUTDOWN_INTERNAL): with
;; OUTPUT its output -- what is buffered sent, then the write end of its send
;; stream dropped, which sends the FIN (tcp-socket.send's shutdown(SHUT_WR)) --
;; else its input: a read under way withdrawn, which answers the end, the receive
;; stream dropped (its shutdown(SHUT_RD)) and the end marked. Answers nil.
(defun rontolisp::%tcp-shutdown (fd output)
  (let ((e
         (or (rontolisp::%sock-of-kind fd 1)
             (error "%TCP-SHUTDOWN expects a connected socket handle"))))
    (if output
        (progn
          (rontolisp::%sock-flush e)
          (%sock:sock-stream-drop-writable (rontolisp::%sock-ensure-tx e))
          (rontolisp::%sock-set-tx e nil))
        (let ((recv (rontolisp::%sock-e-recv e)))
          (when recv
            (rontolisp::%sock-set-eof e)
            (rplaca (cdr (cdr e)) nil)
            (%sock:sock-stream-cancel-read recv)
            (%sock:sock-stream-drop-readable recv))))
    nil))

;; OPTION of the connected socket FD given to the host (LispNames.TCP_OPTION_INTERNAL):
;; wasi:sockets has keep-alive (1) and no knob for TCP_NODELAY, SO_LINGER, SO_OOBINLINE
;; or IP_TOS, which answer nil and change nothing; urgent data (5) it cannot send.
(defun rontolisp::%tcp-option (fd option value)
  (let ((e
         (or (rontolisp::%sock-of-kind fd 1)
             (error "%TCP-OPTION expects a connected socket handle"))))
    (cond ((eql option 1)
           (handler-case (%sock:tcp-socket-set-keep-alive-enabled
                          (rontolisp::%sock-e-sock e) (/= value 0))
             (rontolisp:wit-error ()
               (error "%tcp-option: the host refused keep-alive"))))
          ((eql option 5)
           (error "%tcp-option: a component's socket sends no urgent data")))
    nil))

(defun rontolisp::%sock-local-address (e)
  (if (eq (rontolisp::%sock-e-sock e) :unmade)
      nil
      (handler-case (%sock:tcp-socket-get-local-address
                     (rontolisp::%sock-e-sock e))
        (rontolisp:wit-error () nil))))

(defun rontolisp::%sock-remote-address (e)
  (handler-case (%sock:tcp-socket-get-remote-address
                 (rontolisp::%sock-e-sock e))
    (rontolisp:wit-error () nil)))

(defun rontolisp::%sock-format-quad (quad)
  (concatenate 'string (rontolisp::%sock-octet-string (car quad)) "."
               (rontolisp::%sock-octet-string (car (cdr quad))) "."
               (rontolisp::%sock-octet-string (car (cdr (cdr quad)))) "."
               (rontolisp::%sock-octet-string (car (cdr (cdr (cdr quad)))))))

(defun rontolisp::%sock-octet-string (n)
  (let ((s ""))
    (if (= n 0)
        "0"
        (progn
          (while (> n 0)
            (setq s
                  (concatenate 'string
                               (%princ-piece (code-char (+ 48 (mod n 10)))) s))
            (setq n (floor n 10)))
          s))))

(defun rontolisp::%sock-hex-string (n)
  (let ((s ""))
    (if (= n 0)
        "0"
        (progn
          (while (> n 0)
            (setq s
                  (concatenate 'string
                   (%princ-piece (char "0123456789abcdef" (mod n 16))) s))
            (setq n (floor n 16)))
          s))))

(defun rontolisp::%sock-addr-string (addr)
  ;; (:ipv4 . (:port N :address (a b c d))) -> "a.b.c.d", (:ipv6 . (... :address
  ;; (h ...) ...)) -> the eight groups in hexadecimal, none left out, as a JDK writes
  ;; them. The lifted variant tag reads UPCASED (:IPV4), and this file's own :ipv4
  ;; reads :IPV4 too under the reader's upcase premise, so one upcased arm suffices.
  (cond ((and (consp addr) (eq (car addr) :ipv4))
         (rontolisp::%sock-format-quad (getf (cdr addr) :ADDRESS)))
        ((and (consp addr) (eq (car addr) :ipv6))
         (let ((text nil))
           (dolist (group (getf (cdr addr) :ADDRESS))
             (setq text
                   (if text
                       (concatenate 'string text ":"
                                    (rontolisp::%sock-hex-string group))
                       (rontolisp::%sock-hex-string group))))
           text))
        (t nil)))

(defun rontolisp::%sock-addr-port (addr)
  (if (consp addr) (getf (cdr addr) :PORT) nil))

(defun rontolisp:tcp-local-port (fd)
  (rontolisp::%sock-addr-port
   (rontolisp::%sock-local-address
    (or (rontolisp::%sock-entry fd)
        (error "TCP-LOCAL-PORT expects a socket or listener handle")))))

(defun rontolisp:tcp-local-address (fd)
  (rontolisp::%sock-addr-string
   (rontolisp::%sock-local-address
    (or (rontolisp::%sock-entry fd)
        (error "TCP-LOCAL-ADDRESS expects a socket or listener handle")))))

(defun rontolisp:tcp-peer-address (fd)
  (rontolisp::%sock-addr-string
   (rontolisp::%sock-remote-address
    (or (rontolisp::%sock-of-kind fd 1)
        (error "TCP-PEER-ADDRESS expects a connected socket handle")))))

(defun rontolisp:tcp-peer-port (fd)
  (rontolisp::%sock-addr-port
   (rontolisp::%sock-remote-address
    (or (rontolisp::%sock-of-kind fd 1)
        (error "TCP-PEER-PORT expects a connected socket handle")))))

(defun rontolisp:tcp-set-timeout (fd ms)
  ;; The socket's READ deadline: a read waiting longer than MS milliseconds for
  ;; its next chunk signals `OP: Read timed out`, the SO_TIMEOUT text of the
  ;; interpreter and the JVM, and leaves the socket usable; a listener's ACCEPT
  ;; deadline the same way (`tcp-accept: Accept timed out`). nil clears it, and so
  ;; does 0 (SO_TIMEOUT's "none"). It lives in the entry -- wasi:sockets@0.3.0 has
  ;; no receive timeout -- and %sock-fill and %tcp-accept-f enforce it by racing
  ;; the read against a wait-for timer; tls.lisp's handshake honours it the same
  ;; way. A socket not connected yet keeps it for its connection.
  (let ((e
         (or (rontolisp::%sock-entry fd)
             (error "TCP-SET-TIMEOUT expects a socket or listener handle"))))
    (unless (or (null ms) (and (integerp ms) (>= ms 0)))
      (error
       "tcp-set-timeout: the deadline must be nil or a non-negative integer"))
    (rontolisp::%sock-set-deadline e
     (if (and ms (> ms 0)) (min ms 2147483647) nil))
    ms))

;;; --- the future race: the deadline substrate. A read and a TLS handshake are
;;; futures, and so is a wait-for timer; a deadline is the race of the two. ---

(defun rontolisp::%future-race (futures)
  ;; A future settling to the INDEX of the first of FUTURES to settle, fulfilled
  ;; or rejected. A value that is no future, or a future settled already, settles
  ;; it at once, the first such in list order winning. The index and not the
  ;; value, because a winner may answer nil (a timer always does, a read at its
  ;; end too) and its error is its own: the caller awaits the winner for either.
  ;; The losers run on -- the race only stops listening to them -- so a loser
  ;; holding a host operation is the caller's to withdraw. One arm per future, an
  ;; async-lambda awaiting it: the scheduler's own waiter machinery wakes the
  ;; race, task ownership included.
  (let ((race (rontolisp::%future-new)) (i 0))
    (while futures
      (rontolisp::%future-race-arm race (car futures) i)
      (setq futures (cdr futures))
      (setq i (+ i 1)))
    race))

(defun rontolisp::%future-race-arm (race f i)
  (funcall
   (rontolisp:async-lambda ()
     (handler-case (rontolisp:await f) (condition () nil))
     (rontolisp::%future-settle race i))))

;;; --- buffered reads (chunked; the %...-future internals are async-defuns so an
;;; async body's promoted read suspends instead of blocking the task). A chunk
;;; is a packed (unsigned-byte 8) vector holding exactly the bytes the host
;;; delivered, and the cursor walks those bytes with aref -- never characters:
;;; a decoded chunk would collapse binary bytes that happen to form a valid
;;; multi-byte sequence (a PostgreSQL BackendKeyData secret, say) into one char
;;; and shift everything after them. OP names the public operator a timed-out
;;; read is reported under. ---

(rontolisp:async-defun rontolisp::%sock-fill (e op)
  ;; Refill the chunk buffer from the recv stream; nil (and the eof mark) at FIN.
  ;; A chunk is a packed (unsigned-byte 8) vector -- the stream<u8> read lifts
  ;; the octets as they are -- so the buffer cursor below walks it with aref.
  ;; Under a read deadline, a read the host could not answer at once races a
  ;; timer. When the timer wins the read is withdrawn; a chunk that landed
  ;; meanwhile is still taken, and an empty withdrawal (status 2, cancelled) is
  ;; the timeout. Nothing stays in flight, so the next read starts afresh, as
  ;; after SO_TIMEOUT. A close by another task withdraws the read too, and is no end
  ;; of the input: it signals, as on every other backend. Every socket's buffered
  ;; output goes first: this peer, or one this program also talks to, may be waiting
  ;; for it -- and the wait of a TLS entry's lets such a close in before the read.
  ;; The race is read only where the program can set a deadline
  ;; (#+rontolisp-tcp-deadline).
  #+rontolisp-tls (rontolisp:await (rontolisp::%sock-flush-all-f))
  #-rontolisp-tls (rontolisp::%sock-flush-all)
  (let* ((recv (rontolisp::%sock-e-recv e))
         (rd
          (and #+rontolisp-tls (rontolisp::%sock-e-sock e)
               (%sock:sock-stream-read recv)))
         #+rontolisp-tcp-deadline (ms (rontolisp::%sock-e-deadline e))
         #+rontolisp-tcp-deadline (status nil))
    #+rontolisp-tcp-deadline
    (when (and ms (not (rontolisp::%future-settled-p rd)))
      (let ((winner
             (rontolisp:await
              (rontolisp::%future-race (list rd (rontolisp:wait-for ms))))))
        (when (eql winner 1)
          (setq status (%sock:sock-stream-cancel-read recv)))))
    (let ((chunk (rontolisp:await rd)))
      (if (and chunk (> (length chunk) 0))
          (progn
            (rontolisp::%sock-set-buf e chunk 0)
            t)
          #+rontolisp-tcp-deadline
          (if (and (rontolisp::%sock-e-sock e) (not (eql status 2)))
              (progn
                (rontolisp::%sock-set-eof e)
                nil)
              (error
               (concatenate 'string op
                (if (eql status 2) ": Read timed out" ": Socket closed"))))
          #-rontolisp-tcp-deadline
          (if (rontolisp::%sock-e-sock e)
              (progn
                (rontolisp::%sock-set-eof e)
                nil)
              (error (concatenate 'string op ": Socket closed")))))))

(defun rontolisp::%sock-buf-ready (e)
  (let ((buf (rontolisp::%sock-e-buf e)))
    (and buf (< (rontolisp::%sock-e-cursor e) (length buf)))))

(defun rontolisp::%sock-pop-byte (e)
  (let* ((buf (rontolisp::%sock-e-buf e))
         (cursor (rontolisp::%sock-e-cursor e))
         (b (aref buf cursor)))
    (rontolisp::%sock-set-buf e buf (+ cursor 1))
    b))

;; The byte at the chunk's cursor, taken, or nil when the chunk holds none: a
;; read the chunk answers, in one walk of the entry.
(defun rontolisp::%sock-take-byte (e)
  (let* ((at (cdr (cdr (cdr (cdr e))))) (buf (car at)))
    (if buf
        (let ((chunk buf) (cursor (car (cdr at))))
          (declare (type (simple-array (unsigned-byte 8) (*)) chunk)
                   (fixnum cursor))
          (if (< cursor (length chunk))
              (progn
                (rplaca (cdr at) (+ cursor 1))
                (aref chunk cursor))
              nil))
        nil)))

(rontolisp:async-defun rontolisp::%sock-read-byte-f (e op)
  (let ((b (rontolisp::%sock-take-byte e)))
    (if b
        b
        (if (rontolisp::%sock-e-eof e)
            nil
            (if (rontolisp:await (rontolisp::%sock-fill e op))
                (rontolisp::%sock-pop-byte e)
                nil)))))

(rontolisp:async-defun rontolisp::%sock-read-char-f (e op)
  ;; One character decoded octet by octet (a refill may come between two): the
  ;; lead's row of the Unicode standard's table of well-formed UTF-8 says how
  ;; many octets follow and the range of each. An octet that cannot continue the
  ;; sequence is put back -- the cursor steps back over it, and it is always the
  ;; current chunk's, a refill leaving it at index 0 -- to start the next
  ;; character, and what was taken is one U+FFFD, as is a sequence the end of
  ;; input cuts short and an octet that starts none: read-line's decoding
  ;; (%str-decode-raw), a character at a time. An encoded surrogate (ED A0..BF ..)
  ;; is taken whole and is one U+FFFD, as there.
  (let ((b0 (rontolisp:await (rontolisp::%sock-read-byte-f e op))))
    (cond ((null b0) nil)
          ((< b0 128) (code-char b0))
          ((or (< b0 194) (> b0 244)) (code-char 65533))
          (t
           (let ((n (if (< b0 224) 1 (if (< b0 240) 2 3)))
                 (cp (- b0 (if (< b0 224) 192 (if (< b0 240) 224 240))))
                 (lo (if (= b0 224) 160 (if (= b0 240) 144 128)))
                 (hi (if (= b0 244) 143 191)))
             (while (> n 0)
               (let ((b (rontolisp:await (rontolisp::%sock-read-byte-f e op))))
                 (if (and b (>= b lo) (<= b hi))
                     (progn
                       (setq cp (+ (* cp 64) (- b 128)))
                       (setq n (- n 1))
                       (setq lo 128)
                       (setq hi 191))
                     (progn
                       (if b
                           (rontolisp::%sock-set-buf e
                            (rontolisp::%sock-e-buf e)
                            (- (rontolisp::%sock-e-cursor e) 1)))
                       (setq n -1)))))
             (code-char
              (if (and (= n 0) (or (< cp 55296) (> cp 57343))) cp 65533)))))))

(defun rontolisp::%sock-find-newline (chunk from limit)
  ;; The index of the first \n in chunk[from,limit), or nil.
  (declare (type (simple-array (unsigned-byte 8) (*)) chunk)
           (fixnum from limit))
  (let ((i from) (at nil))
    (declare (fixnum i))
    (while (and (< i limit) (null at))
      (if (= (aref chunk i) 10) (setq at i) (setq i (+ i 1))))
    at))

(defun rontolisp::%sock-join-runs (runs)
  ;; The strings of RUNS (in order) as one, by pairwise passes: a line that
  ;; spans many chunks costs O(total * log runs), where appending each to the
  ;; one before it copies the line so far every time.
  (cond ((null runs) "")
        ((null (cdr runs)) (car runs))
        (t (let ((out nil) (todo runs))
             (while todo
               (if (null (cdr todo))
                   (progn
                     (setq out (cons (car todo) out))
                     (setq todo nil))
                   (progn
                     (setq out
                      (cons (%string-concat (car todo) (car (cdr todo))) out))
                     (setq todo (cdr (cdr todo))))))
             (rontolisp::%sock-join-runs (nreverse out))))))

(rontolisp:async-defun rontolisp::%sock-read-line-f (e op)
  ;; Bytes up to \n (one trailing \r stripped, dropped at EOF too), assembled
  ;; into a string whose bytes ARE the wire bytes -- so a UTF-8 line decodes
  ;; exactly like the interpreter's byte-collecting readLine, chunk boundaries
  ;; included. The line is taken a RUN at a time: what the chunk holds up to the
  ;; next \n (or its end) becomes one string of raw octets, and the runs are
  ;; joined once at the end, then decoded (%str-decode-raw): a sequence split
  ;; across chunks decodes whole, a malformed one is U+FFFD. The pending-cr flag
  ;; holds a trailing \r back until the next run shows it is not the one before
  ;; the terminating \n. The second value is read-line's
  ;; missing-newline-p: t when the peer's close, not a \n, ended the line.
  (let ((runs nil) (got nil) (done nil) (cr nil) (newline nil))
    (while (not done)
      (if (rontolisp::%sock-buf-ready e)
          (let* ((chunk (rontolisp::%sock-e-buf e))
                 (from (rontolisp::%sock-e-cursor e))
                 (limit (length chunk))
                 (nl (rontolisp::%sock-find-newline chunk from limit))
                 (stop (if nl nl limit)))
            (declare (type (simple-array (unsigned-byte 8) (*)) chunk)
                     (fixnum from limit stop))
            (setq got t)
            (rontolisp::%sock-set-buf e chunk (if nl (+ stop 1) limit))
            (if nl
                (progn
                  (setq newline t)
                  (setq done t)))
            (if (> stop from)
                (progn
                  (if cr (setq runs (cons (rontolisp::%str-from-byte 13) runs)))
                  (setq cr nil)
                  (if (= (aref chunk (- stop 1)) 13)
                      (progn
                        (setq cr t)
                        (setq stop (- stop 1))))
                  (if (> stop from)
                      (setq runs
                            (cons (rontolisp::%str-from-octets chunk from stop)
                                  runs))))))
          (if (or (rontolisp::%sock-e-eof e)
                  (not (rontolisp:await (rontolisp::%sock-fill e op))))
              (setq done t))))
    (if got
        (%quiet-values (rontolisp::%str-decode-raw
                        (rontolisp::%sock-join-runs (nreverse runs)))
                       (not newline))
        (%quiet-values nil t))))

;;; --- the %io-* dispatch defuns (the compiler rewrite's targets; the %...-raw
;;; names compile to the NATIVE built-ins, so there is no rewrite recursion).
;;; A non-socket handle falls through to the %stdin-*-or-raw-f helpers -- the
;;; real stdin.lisp machinery, or its serve-mode raw-passthrough stub; both are
;;; spliced by StdinLibrary whenever this file is. ---

(rontolisp:async-defun rontolisp::%read-line-future (&optional s)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (rontolisp:await (rontolisp::%sock-read-line-f e "read-line"))
        (rontolisp:await (rontolisp::%stdin-read-line-or-raw-f s)))))

(rontolisp:async-defun rontolisp::%read-char-future (&optional s)
  ;; The BARE (read-char s) carries CL's default eof-error-p t, so the socket arm
  ;; turns the read's nil-at-EOF into the same end-of-file signal the interpreter,
  ;; the JVM and this backend's own non-socket designators give -- read-line is the
  ;; one that answers nil at peer close, and only because rontolisp's read-line
  ;; defaults eof-error-p to nil. The nil convention stays BELOW this entry
  ;; (%sock-read-char-f keeps it) because %read-char-eof-future needs the raw nil to
  ;; apply the caller's own eof arguments. The stdin arm already signals.
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let ((c
               (rontolisp:await (rontolisp::%sock-read-char-f e "read-char"))))
          (if c c (error 'end-of-file)))
        (rontolisp:await (rontolisp::%stdin-read-char-or-raw-f s)))))

(rontolisp:async-defun rontolisp::%read-byte-future (&optional s)
  ;; Same eof contract as %read-char-future above, for the same reason: a bare
  ;; (read-byte s) carries eof-error-p t, and %read-byte-eof-future is where the
  ;; caller's own eof arguments are applied to the raw nil.
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let ((b
               (rontolisp:await (rontolisp::%sock-read-byte-f e "read-byte"))))
          (if b b (error 'end-of-file)))
        (rontolisp:await (rontolisp::%stdin-read-byte-or-raw-f s)))))

;;; The stream DESIGNATOR is resolved HERE, before the nil test: an omitted
;;; argument and an explicit nil both mean the current *standard-input*, so a
;;; (with-input-from-string (*standard-input* ...) ...) around a read reaches
;;; the string stream instead of the host stdin cache. A program that never
;;; binds the variable compiles the bare read to the constant t, so the
;;; not-a-handle test below picks the same stdin path it always did.
;;;
;;; %sock-handle is part of the SAME resolution: a synonym stream and an open
;;; stream are both values, not handles, so without it the not-a-handle test would
;;; send a read through one to the host stdin cache. This rewrite replaces the read
;;; built-ins, so the compiler's own designator seam never sees these call sites.
(defun rontolisp::%io-read-line (&optional s)
  (let* ((designator (or s *standard-input*))
         (in (rontolisp::%sock-handle designator)))
    (if (or (rontolisp::%sock-entry in) (not (rontolisp::%stream-handle-p in)))
        (rontolisp::%future-force (rontolisp::%read-line-future in))
        (rontolisp::%read-line-raw designator))))

(defun rontolisp::%io-read-char (&optional s)
  (let* ((designator (or s *standard-input*))
         (in (rontolisp::%sock-handle designator)))
    (if (or (rontolisp::%sock-entry in) (not (rontolisp::%stream-handle-p in)))
        (rontolisp::%future-force (rontolisp::%read-char-future in))
        (rontolisp::%read-char-raw designator))))

;; A byte the chunk holds is taken here, with no future: a byte a call is what a
;; program decoding the wire calls (cl-postgres reads every text value so), and
;; two resumable calls a byte cost it most of its read (.kb/tcp-sockets.md,
;; "A byte at a time").
(defun rontolisp::%io-read-byte (&optional s)
  (let ((e (rontolisp::%sock-entry s)))
    (let ((b (if e (rontolisp::%sock-take-byte e) nil)))
      (if b
          b
          (if (or e (null s))
              (rontolisp::%future-force (rontolisp::%read-byte-future s))
              (rontolisp::%read-byte-raw s))))))

;;; --- the eof-tolerant reads and the bounded sequence ops (what cl-postgres'
;;; read-bytes / write-bytes / read-simple-str need on a socket handle, and what
;;; the Gray-streams dispatch helpers' fall-through arms spell -- ALWAYS with the
;;; eof / :start / :end arguments filled in, which is why every one of these
;;; shapes has to have a dispatch target). A non-socket designator falls through
;;; to the native built-in / its expansion under the %...-raw alias,
;;; byte-identical semantics to the unrewritten form. ---

(defun rontolisp::%sock-take-chunk (e seq start end)
  ;; Copies what the chunk holds into seq[start,end), as far as it goes: the
  ;; index past the last element stored. The chunk must hold a byte. replace
  ;; moves two octet vectors in one array.copy (.kb/sequence-op-runtimes.md).
  (let* ((buf (rontolisp::%sock-e-buf e))
         (cursor (rontolisp::%sock-e-cursor e))
         (n (min (- end start) (- (length buf) cursor))))
    (replace seq buf :start1 start :end1 (+ start n) :start2 cursor)
    (rontolisp::%sock-set-buf e buf (+ cursor n))
    (+ start n)))

(rontolisp:async-defun rontolisp::%sock-read-seq-f (e seq start end)
  ;; Fill seq[start,end) with wire bytes, a chunk at a time; returns the index of
  ;; the first element NOT updated (CL read-sequence's value), so a short read at
  ;; EOF stays visible.
  (let ((i start) (stop nil))
    (while (and (< i end) (not stop))
      (if (rontolisp::%sock-buf-ready e)
          (setq i (rontolisp::%sock-take-chunk e seq i end))
          (if (or (rontolisp::%sock-e-eof e)
                  (not
                   (rontolisp:await (rontolisp::%sock-fill e "read-sequence"))))
              (setq stop t))))
    i))

;; What has come of the connected socket FD into the octet vector OCTETS from
;; START below END (LispNames.TCP_READ_SOME_INTERNAL): with WAIT the first chunk
;; is waited for, then the chunks the host hands over at once are taken, as
;; listen's probe asks for them. The index past the last octet stored; START at
;; the end, or with no WAIT when nothing has come.
(defun rontolisp::%tcp-read-some (fd octets start end wait)
  (let ((e
         (or (rontolisp::%sock-of-kind fd 1)
             (error "%TCP-READ-SOME expects a connected socket handle")))
        (at start)
        (going t))
    (if (and wait (< at end) (not (rontolisp::%sock-buf-ready e))
             (not (rontolisp::%sock-e-eof e)))
        (rontolisp::%future-force (rontolisp::%sock-fill e "read-sequence")))
    (while (and going (< at end))
      (if (rontolisp::%sock-buf-ready e)
          (setq at (rontolisp::%sock-take-chunk e octets at end))
          (progn
            (rontolisp::%sock-flush-all)
            (setq going
                  (rontolisp::%future-force (rontolisp::%sock-probe-f e))))))
    at))

(defun rontolisp::%sock-seq-payload (seq start end)
  ;; One write payload from seq[start,end). A STRING sequence goes out as its own
  ;; characters (what the native write-sequence expansion does for a string), any
  ;; other vector one raw wire byte per element (socket write-sequence elements are
  ;; bytes, like the interpreter's socket branch), copied into an octet vector the
  ;; stream write stages as it is.
  (if (stringp seq)
      (subseq seq start end)
      (let ((v (make-array (- end start) :element-type '(unsigned-byte 8)))
            (i start))
        (while (< i end)
          (setf (aref v (- i start)) (aref seq i))
          (setq i (+ i 1)))
        v)))

(rontolisp:async-defun rontolisp::%read-byte-eof-future
    (s eof-error-p &optional eof-value)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let ((b
               (rontolisp:await (rontolisp::%sock-read-byte-f e "read-byte"))))
          (if b b (if eof-error-p (error 'end-of-file) eof-value)))
        (rontolisp::%read-byte-raw s eof-error-p eof-value))))

(defun rontolisp::%io-read-byte-eof (s eof-error-p &optional eof-value)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let ((b (rontolisp::%sock-take-byte e)))
          (if b
              b
              (rontolisp::%future-force
               (rontolisp::%read-byte-eof-future s eof-error-p eof-value))))
        (rontolisp::%read-byte-raw s eof-error-p eof-value))))

;; The character %sock-read-char-f would read from CHUNK's octets at AT, which
;; stay there: t when END comes before an octet that read looks at and MORE may
;; come, MORE at the end of the chunk. The decoding is that read's, a look at
;; each octet before it is taken.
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

;; The peek at the cursor: a character, t when the chunk must hold more first,
;; nil at the end of input.
(defun rontolisp::%sock-peek-decode (e)
  (let ((buf (rontolisp::%sock-e-buf e))
        (more (not (rontolisp::%sock-e-eof e))))
    (if buf
        (rontolisp::%sock-peek-octets buf (rontolisp::%sock-e-cursor e)
                                      (length buf) more)
        more)))

;; Puts the octets BUF held from CURSOR, which a refill dropped, in front of the
;; chunk it brought.
(defun rontolisp::%sock-keep (e buf cursor)
  (if (and buf (< cursor (length buf)))
      (let* ((chunk (rontolisp::%sock-e-buf e))
             (kept (- (length buf) cursor))
             (joined
              (make-array (+ kept (length chunk))
                          :element-type '(unsigned-byte 8))))
        (replace joined buf :start2 cursor)
        (replace joined chunk :start1 kept)
        (rontolisp::%sock-set-buf e joined 0))))

;;; peek-char's look at the next character, every argument filled in by the
;;; rewrite: a socket's octets stay at the cursor, so every read after the peek
;;; takes them, a byte read included; anything else is stdin.lisp's peek
;;; (standard input) or the native built-in (a handle). When the chunk ends
;;; before an octet the read would look at, it is refilled, keeping what it
;;; holds, until it holds them all -- exactly the octets the read would wait for.
;;; Only that wait is an async body: its state machine is what one costs the
;;; component.
(rontolisp:async-defun rontolisp::%sock-peek-wait-f (e eof-error-p eof-value)
  (let ((c t))
    (while (eq c t)
      (let ((buf (rontolisp::%sock-e-buf e))
            (cursor (rontolisp::%sock-e-cursor e)))
        (if (rontolisp:await (rontolisp::%sock-fill e "peek-char"))
            (rontolisp::%sock-keep e buf cursor)))
      (setq c (rontolisp::%sock-peek-decode e)))
    (if c c (if eof-error-p (error 'end-of-file) eof-value))))

;; A future only when the peek must wait; await passes a plain value through.
(defun rontolisp::%peek-char-future (s eof-error-p &optional eof-value)
  (let ((e (rontolisp::%sock-entry (or s *standard-input*))))
    (if e
        (let ((c (rontolisp::%sock-peek-decode e)))
          (if (eq c t)
              (rontolisp::%sock-peek-wait-f e eof-error-p eof-value)
              (if c c (if eof-error-p (error 'end-of-file) eof-value))))
        (rontolisp::%stdin-peek-char-or-raw s eof-error-p eof-value nil))))

(defun rontolisp::%io-peek-char (s eof-error-p &optional eof-value)
  (let ((e (rontolisp::%sock-entry (or s *standard-input*))))
    (if e
        (let ((c (rontolisp::%sock-peek-decode e)))
          (if (eq c t)
              (rontolisp::%future-force
               (rontolisp::%sock-peek-wait-f e eof-error-p eof-value))
              (if c c (if eof-error-p (error 'end-of-file) eof-value))))
        (rontolisp::%stdin-peek-char-or-raw s eof-error-p eof-value t))))

;;; read-char / read-line with the eof parameters, the %io-read-byte-eof shape: the
;;; socket reads answer nil at EOF, so the eof contract is one test on top of them.
;;; The signalled condition is the SAME end-of-file class the native lowering uses
;;; (LispMacroExpander.endOfFileSignal), so handler-case behaves identically whether
;;; or not the designator turned out to be a socket.
(rontolisp:async-defun rontolisp::%read-char-eof-future
    (s eof-error-p &optional eof-value)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let ((c
               (rontolisp:await (rontolisp::%sock-read-char-f e "read-char"))))
          (if c c (if eof-error-p (error 'end-of-file) eof-value)))
        (rontolisp:await
         (rontolisp::%stdin-read-char-eof-or-raw-f s eof-error-p eof-value)))))

(defun rontolisp::%io-read-char-eof (s eof-error-p &optional eof-value)
  (let* ((designator (or s *standard-input*))
         (in (rontolisp::%sock-handle designator)))
    (if (or (rontolisp::%sock-entry in) (not (rontolisp::%stream-handle-p in)))
        (rontolisp::%future-force
         (rontolisp::%read-char-eof-future in eof-error-p eof-value))
        (rontolisp::%read-char-raw designator eof-error-p eof-value))))

(rontolisp:async-defun rontolisp::%read-line-eof-future
    (s eof-error-p &optional eof-value)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let* ((vals
                (%quiet-multiple-value-list
                 (rontolisp:await
                  (rontolisp::%sock-read-line-f e "read-line"))))
               (l (car vals)))
          (if l
              (%quiet-values l (car (cdr vals)))
              (%quiet-values (if eof-error-p (error 'end-of-file) eof-value)
                             t)))
        (rontolisp:await
         (rontolisp::%stdin-read-line-eof-or-raw-f s eof-error-p eof-value)))))

(defun rontolisp::%io-read-line-eof (s eof-error-p &optional eof-value)
  (let* ((designator (or s *standard-input*))
         (in (rontolisp::%sock-handle designator)))
    (if (or (rontolisp::%sock-entry in) (not (rontolisp::%stream-handle-p in)))
        (rontolisp::%future-force
         (rontolisp::%read-line-eof-future in eof-error-p eof-value))
        (rontolisp::%read-line-raw designator eof-error-p eof-value))))

;;; The sequence ops carry :start / :end all the way down: the bounds are NOT a
;;; caller convenience here, they are the shape the Gray-streams fall-through arm
;;; emits, and an unbounded-only dispatch left that arm on the native built-in.
;;; Only the SOCKET arm resolves a nil :end to (length seq) -- a socket buffer is
;;; a rank-1 vector; the native arm takes nil as "the whole buffer" itself, which
;;; is what lets a rank-2 packed float array be read in bulk
;;; (.kb/binary-sequence-io.md).
(rontolisp:async-defun rontolisp::%read-sequence-future (seq s start end)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (rontolisp:await
         (rontolisp::%sock-read-seq-f e seq start (if end end (length seq))))
        (rontolisp::%read-sequence-raw seq s :start start :end end))))

(defun rontolisp::%io-read-sequence (seq s start end)
  (if (rontolisp::%sock-entry s)
      (rontolisp::%future-force
       (rontolisp::%read-sequence-future seq s start end))
      (rontolisp::%read-sequence-raw seq s :start start :end end)))

(defun rontolisp::%io-write-sequence (seq s start end)
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (let ((payload
               (rontolisp::%sock-seq-payload seq start
                                             (if end end (length seq)))))
          (rontolisp::%sock-write-string e payload)
          (if (stringp seq) (rontolisp::%sock-track-line e payload))
          seq)
        (rontolisp::%write-sequence-raw seq s :start start :end end))))

;;; --- writes (the synchronous stream.write built-in blocks until the host has
;;; taken every byte, which it does as its send buffer has room; FIN = dropping the
;;; write end at close) ---

(defun rontolisp::%sock-payload-length (s)
  ;; A payload's byte count: a string's, not its char count (a %str-from-byte
  ;; payload whose byte is a UTF-8 continuation value has char count 0 but must
  ;; still go out), or an octet vector's length.
  (if (stringp s) (rontolisp::%str-byte-length s) (length s)))

;;; --- the output buffer. wasi:sockets has no TCP_NODELAY and the host's socket
;;; keeps Nagle on, so each write going out on its own made a message written in
;;; pieces (cl-postgres writes a field at a time) wait for the peer's delayed ACK
;;; of the piece before: 40 ms per piece against PostgreSQL on Linux. So a
;;; connected socket collects its writes here and sends them at a flush: whenever
;;; the program waits on ANY socket (a read or listen that has to ask the host,
;;; accept, connect -- a single-threaded program may write on one socket and then
;;; wait on its peer's end), force-output / finish-output, close, a full buffer,
;;; and the program's end (SocketsLibrary appends the call). A write of a buffer
;;; or more goes out as it is, after what is buffered.
;;;
;;; A TLS entry (tls.lisp) is PACED: each piece waits 1 ms first. wasmtime's
;;; wasi:tls (49) hands each cleartext write to rustls and reports it written once
;;; rustls has ACCEPTED it; the records rustls could not pass on yet -- the host
;;; pipe behind it was full, or the task had used up its I/O budget for this turn
;;; -- wait for the next cleartext write, since nothing on the host flushes them.
;;; Unbuffered, a write followed by a read lost its tail: about 128 small writes
;;; in a row, or one write past the pipe's 16 KiB. A piece of at most one buffer
;;; makes a record that fits the pipe, and the wait lets the host drain the pipe
;;; and starts a fresh budget, so rustls can pass the whole record on.
;;; (.kb/tcp-sockets.md, "WASM TLS".)
;;;
;;; That wait is the one point of a flush that lets another task in -- a write holds
;;; the instance until the host has taken it -- so only a program that speaks TLS is
;;; read with #+rontolisp-tls (eval/SocketsLibrary), and in any other a flush is a
;;; plain call. ---

(defun rontolisp::%sock-send (e payload n)
  ;; PAYLOAD's N bytes to the host; whether the peer had gone instead, which is the
  ;; one time a stream write takes fewer (a later one of the stream takes none) --
  ;; or the socket, closed by another task while a piece waited. %sock-ensure-tx
  ;; makes the write pair (and calls the at-most-once tcp-socket.send) on the first
  ;; write that goes out -- the deferral tls-upgrade rests on.
  (or #+rontolisp-tls (null (rontolisp::%sock-e-sock e))
      (< (%sock:sock-stream-write (rontolisp::%sock-ensure-tx e) payload) n)))

(defun rontolisp::%sock-gone ()
  ;; What a write or a flush of a socket whose peer has gone signals, as on every
  ;; other backend.
  (error "Broken pipe"))

(defun rontolisp::%sock-write-string (e s)
  ;; S is a string or an octet vector (%sock-seq-payload); the stream write takes
  ;; either as its bytes. A listener has no buffer and writes through, as every
  ;; socket did before the buffer.
  (let ((n (rontolisp::%sock-payload-length s))
        (out (rontolisp::%sock-e-out e)))
    (when (> n 0)
      (if (null out)
          (rontolisp::%sock-send e s n)
          (if (or #+rontolisp-tls (rontolisp::%sock-e-pace e)
                  (< n (length out)))
              (rontolisp::%sock-buffer-bytes e s)
              (progn
                (rontolisp::%sock-flush e)
                (if (rontolisp::%sock-send e s n) (rontolisp::%sock-gone)))))))
  s)

(defun rontolisp::%sock-buffer-bytes (e payload)
  ;; The payload's bytes onto the buffer, flushing whenever it is full. A string
  ;; is first rendered by %string-concat: a character vector (a make-string or
  ;; subseq result) would be rendered again by every %str-byte-ref. An entry
  ;; whose buffer was empty joins *sock-dirty*.
  (let* ((str (stringp payload))
         (s (if str (%string-concat payload "") payload))
         (n (rontolisp::%sock-payload-length s))
         (i 0))
    (when (and (> n 0) (= (rontolisp::%sock-e-out-fill e) 0)
               (not (member e rontolisp::*sock-dirty*)))
      (setq rontolisp::*sock-dirty* (cons e rontolisp::*sock-dirty*)))
    (while (< i n)
      (let* ((out (rontolisp::%sock-e-out e))
             (fill (rontolisp::%sock-e-out-fill e))
             (stop (min n (+ i (- (length out) fill)))))
        (if (= i stop)
            (rontolisp::%sock-flush e)
            (progn
              (while (< i stop)
                (setf (aref out fill)
                      (if str (rontolisp::%str-byte-ref s i) (aref s i)))
                (setq fill (+ fill 1))
                (setq i (+ i 1)))
              (rontolisp::%sock-set-out-fill e fill)))))))

(defun rontolisp::%sock-send-buffered (e)
  ;; The buffered bytes to the host in one piece; whether the peer has gone: the
  ;; buffer then stays filled, so the socket's own next flush says so again, whoever's
  ;; flush this was.
  (let ((out (rontolisp::%sock-e-out e)) (fill (rontolisp::%sock-e-out-fill e)))
    (when (> fill 0)
      (let ((piece (make-array fill :element-type '(unsigned-byte 8))) (i 0))
        (while (< i fill)
          (setf (aref piece i) (aref out i))
          (setq i (+ i 1)))
        (or (rontolisp::%sock-send e piece fill)
            (progn
              (rontolisp::%sock-set-out-fill e 0)
              nil))))))

#+rontolisp-tls
(rontolisp:async-defun rontolisp::%sock-flush-f (e)
  ;; %sock-send-buffered, a TLS entry's piece after its wait: what another task
  ;; writes meanwhile goes with it or behind it. While one task waits to send, any
  ;; other flusher waits its turn, which keeps the pieces apart and a close behind
  ;; what was written before it.
  (let ((gone nil))
    (while (and (not gone)
                (or (eq (rontolisp::%sock-e-pace e) :sending)
                    (> (rontolisp::%sock-e-out-fill e) 0)))
      (if (eq (rontolisp::%sock-e-pace e) :sending)
          (rontolisp:await (rontolisp:wait-for 1))
          (progn
            (when (rontolisp::%sock-e-pace e)
              (rontolisp::%sock-set-pace e :sending)
              (rontolisp:await (rontolisp:wait-for 1))
              (rontolisp::%sock-set-pace e :idle))
            (setq gone (rontolisp::%sock-send-buffered e)))))
    gone))

(defun rontolisp::%sock-flush-quietly (e)
  ;; Whether the peer has gone, without a signal: a close goes on, and the program's
  ;; wait on another socket is not this one's to end.
  #+rontolisp-tls (rontolisp::%future-force (rontolisp::%sock-flush-f e))
  #-rontolisp-tls (rontolisp::%sock-send-buffered e))

(defun rontolisp::%sock-flush (e)
  (if (rontolisp::%sock-flush-quietly e) (rontolisp::%sock-gone)))

#+rontolisp-tls
(rontolisp:async-defun rontolisp::%sock-flush-all-f ()
  ;; %sock-flush-all in an async body.
  (while rontolisp::*sock-dirty*
    (let ((e (car rontolisp::*sock-dirty*)))
      (setq rontolisp::*sock-dirty* (cdr rontolisp::*sock-dirty*))
      (rontolisp:await (rontolisp::%sock-flush-f e))))
  nil)

(defun rontolisp::%sock-flush-all ()
  ;; Every socket's buffered output, before the program waits on a socket.
  #+rontolisp-tls
  (if rontolisp::*sock-dirty*
      (rontolisp::%future-force (rontolisp::%sock-flush-all-f))
      nil)
  #-rontolisp-tls
  (while rontolisp::*sock-dirty*
    (let ((e (car rontolisp::*sock-dirty*)))
      (setq rontolisp::*sock-dirty* (cdr rontolisp::*sock-dirty*))
      (rontolisp::%sock-send-buffered e))))

;; What characters leave of the line (.kb/standard-output-redirect.md, "A stream's
;; line start"). An octet moves nothing, so %io-write-byte has no call of it.
(defun rontolisp::%sock-track-line (e s)
  (let ((n (rontolisp::%str-byte-length s)))
    (if (> n 0)
        (rontolisp::%sock-set-mid-line e
         (not (= (rontolisp::%str-byte-ref s (- n 1)) 10))))))

(defun rontolisp::%io-write-line (s &optional stream)
  (let ((e (rontolisp::%sock-entry stream)))
    (if e
        (progn
          ;; %string-concat: s can hold raw wire bytes (a binary line read back
          ;; off a socket), which the wrapped concatenate's character conversion
          ;; would trap on or re-encode
          (rontolisp::%sock-write-string e
           (%string-concat s (%princ-piece #\Newline)))
          (rontolisp::%sock-set-mid-line e nil)
          s)
        (rontolisp::%write-line-raw s stream))))

(defun rontolisp::%io-write-string (s &optional stream)
  (let ((e (rontolisp::%sock-entry stream)))
    (if e
        (progn
          (rontolisp::%sock-write-string e s)
          (rontolisp::%sock-track-line e s)
          s)
        (rontolisp::%write-string-raw s stream))))

(defun rontolisp::%io-fresh-line (&optional stream)
  (let ((e (rontolisp::%sock-entry stream)))
    (if e
        (if (rontolisp::%sock-e-mid-line e)
            (progn
              (rontolisp::%sock-write-string e (%princ-piece #\Newline))
              (rontolisp::%sock-set-mid-line e nil)
              t)
            nil)
        (rontolisp::%fresh-line-raw stream))))

(defun rontolisp::%io-write-byte (b stream)
  ;; %str-from-byte, never code-char: the write path copies the string's raw
  ;; bytes onto the wire, and a code point >= 128 is a TWO-byte UTF-8 sequence.
  (let ((e (rontolisp::%sock-entry stream)))
    (if e
        (progn
          (rontolisp::%sock-write-string e (rontolisp::%str-from-byte b))
          b)
        (rontolisp::%write-byte-raw b stream))))

(rontolisp:async-defun rontolisp::%sock-probe-f (e)
  ;; Whether a read would answer at once, consuming nothing: bytes left in the
  ;; chunk, or a chunk the host hands over now. The probe starts a read and, when
  ;; the host has nothing yet, withdraws it at once -- the question the
  ;; interpreter's available() asks the kernel -- so nothing stays in flight. A
  ;; chunk that comes is the next read's; the peer's close marks the eof (nil).
  (if (rontolisp::%sock-buf-ready e)
      t
      (if (rontolisp::%sock-e-eof e)
          nil
          (let* ((recv (rontolisp::%sock-e-recv e))
                 (rd (%sock:sock-stream-read recv))
                 (status
                  (if (rontolisp::%future-settled-p rd)
                      nil
                      (%sock:sock-stream-cancel-read recv)))
                 (chunk (rontolisp:await rd)))
            (if (and chunk (> (length chunk) 0))
                (progn
                  (rontolisp::%sock-set-buf e chunk 0)
                  t)
                (progn
                  (unless (eql status 2) (rontolisp::%sock-set-eof e))
                  nil))))))

(defun rontolisp::%io-listen (&optional s)
  ;; A connected socket answers what the host could hand over now
  ;; (%sock-probe-f), exactly as the interpreter's and the JVM's kernel probe
  ;; does; a listener answers nil. A non-socket designator falls through to the
  ;; native listen under its %listen-raw alias -- the same shape %io-read-char's
  ;; raw twin uses: a string input stream answers from its record, and the alias
  ;; keeps the compile-time socket rewrite of the public name from recursing.
  ;; Every socket's buffered output goes first: the input asked about may wait on
  ;; it.
  (let ((e (rontolisp::%sock-entry s)))
    (if e
        (if (= (rontolisp::%sock-e-kind e) 1)
            (progn
              (rontolisp::%sock-flush-all)
              (rontolisp::%future-force (rontolisp::%sock-probe-f e)))
            nil)
        (rontolisp::%listen-raw s))))

;;; force-output and finish-output send a socket's buffered output and answer
;;; nil; on anything else they are the native built-in, which has nothing to
;;; flush on WASM (every other write goes out as it is made).
(defun rontolisp::%io-force-output (&optional stream)
  (let ((e (rontolisp::%sock-entry stream)))
    (if e (rontolisp::%sock-flush e) (rontolisp::%force-output-raw stream))))

(defun rontolisp::%io-finish-output (&optional stream)
  (let ((e (rontolisp::%sock-entry stream)))
    (if e (rontolisp::%sock-flush e) (rontolisp::%force-output-raw stream))))

;; %io-close marks the stream value of a socket it closes, as the native close marks
;; every other stream's.
(defun rontolisp::%io-open-stream-p (s) (rontolisp::%open-stream-p-raw s))

(defun rontolisp::%io-close (stream)
  ;; The stream value is marked closed (LispLayout.STREAM_CLOSED_CELL), which is what
  ;; every stream operator's check refuses, and the entry taken out of the table, at its
  ;; end and without its socket, BEFORE anything is released: a read or an accept
  ;; another task still has in flight is withdrawn below (a drop of a busy stream
  ;; traps), which wakes that task at once with nothing, and it signals the close
  ;; where its entry has no socket. The withdrawal answers nil, touching nothing, when
  ;; none is in flight. The buffered output goes out first; a TLS entry's waits, and
  ;; another task may have closed the socket meanwhile. %close-raw leaves a marked
  ;; value alone, and must: the adapter would look for a socket's handle past the end
  ;; of its descriptor table. A synonym stream's close closes no socket.
  (let ((e
         (if (%obj-is stream '%SYNONYM-STREAM)
             nil
             (rontolisp::%sock-entry stream))))
    (if e (rontolisp::%sock-flush-quietly e))
    (when (and e
           (remhash (rontolisp::%sock-handle stream) rontolisp::*sock-table*))
      (let ((sock (rontolisp::%sock-e-sock e))
            (kind (rontolisp::%sock-e-kind e))
            (recv (rontolisp::%sock-e-recv e))
            (tx (rontolisp::%sock-e-tx e)))
        (%obj-set stream 2 t)
        (setq rontolisp::*sock-last-stream* nil)
        (setq rontolisp::*sock-last-entry* nil)
        (rplaca e nil)
        (rontolisp::%sock-set-eof e)
        ;; what a peer that has gone left unsent goes with the socket: the entry may
        ;; be among *sock-dirty*, whose next flush would write to its dropped stream
        (rontolisp::%sock-set-out-fill e 0)
        (cond ((= kind 2)
               #+rontolisp-tcp-pending
               (let ((taken (rontolisp::%sock-e-buf e)))
                 (when taken (%sock:tcp-socket-drop taken)))
               (%sock:accept-stream-cancel-read recv)
               (%sock:accept-stream-drop-readable recv)
               (%sock:tcp-socket-drop sock))
              ((= kind 3)
               ;; not connected: a connect under way is told, and drops the socket
               ;; once the host's connect has ended; a socket a connect left to drop
               ;; has none here
               (cond (recv (rontolisp::%future-settle recv nil))
                     ((and sock (not (eq sock :unmade)))
                      (%sock:tcp-socket-drop sock))))
              (t
               ;; A never-written socket has no tx (the send half is deferred to the
               ;; first write); the socket drop below closes it and sends the FIN.
               (when tx (%sock:sock-stream-drop-writable tx))
               ;; an input %tcp-shutdown ended has no receive stream left
               (when recv
                 (%sock:sock-stream-cancel-read recv)
                 (%sock:sock-stream-drop-readable recv))
               (%sock:tcp-socket-drop sock)))))
    (rontolisp::%close-raw stream)))
