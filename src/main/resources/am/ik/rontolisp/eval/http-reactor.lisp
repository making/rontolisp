;;;; http-reactor.lisp -- the ONE host-driven-reactor transport, shared by both
;;;; Clack handler backends: the reactor leg of clack-handler-rontolisp
;;;; (#+rontolisp-reactor, i.e. --no-wasi / --no-gc) and the explicit
;;;; clack-handler-reactor backend delegate here, so the two cannot drift and a
;;;; program that mixes them still stores ONE application.
;;;;
;;;; A reactor owns no socket: the host has already parsed the request and
;;;; calls a function -- the synthesized handle-request wasm-export on the WASM
;;;; backends (eval/HttpReactorInliner), %http-reactor-dispatch directly on the
;;;; interpreter and the JVM. There is no re-implementation of the server model
;;;; here: %http-reactor-handle builds the raw tuple and rides the same
;;;; backend-free rontolisp::%http-make-env / %http-normalize-response entry
;;;; points every other transport meets in (http-server.lisp), so it inherits
;;;; the percent-decoding, the "?" split, the header lowercasing and
;;;; comma-joining, the Host split, the content-length parsing and the
;;;; :raw-body shape, and CANNOT drift from what a served request sees. What is
;;;; left is the JSON envelope, and that is all this file is.
;;;;
;;;; The transport takes a request HEAD and a BODY SOURCE, and the head is the
;;;; JSON envelope. The body source is an abstract Lisp value -- one of
;;;;
;;;;   nil       no body,
;;;;   a string  already buffered (what the envelope's own "body" key carries,
;;;;             and what a host that prefers today's shape hands over),
;;;;   a THUNK   arity 0, answering the next chunk -- a string or an
;;;;             (unsigned-byte 8) vector -- with nil or an empty chunk for end
;;;;             of stream, possibly as a FUTURE, so a suspending host import
;;;;             is a legal pull source.
;;;;
;;;; -- so ONE transport serves every backend: on the interpreter and the JVM
;;;; the host passes a closure or a string directly, and on the WASM backends
;;;; the synthesized export builds the thunk over a byte-shaped host import
;;;; (%http-reactor-buffer / -chunk below are that thunk's two halves: one
;;;; reused receive buffer, and the read(2) count -> chunk step). The body key
;;;; below is exactly the string case of that source, which is why the
;;;; envelope keeps working unchanged.
;;;;
;;;; The envelope, both directions (the host speaks JSON because the other side
;;;; of a reactor boundary is normally JavaScript):
;;;;
;;;;   in   {"call-id": 7,               ; optional, PER-CALL IDENTITY: a host
;;;;                                     ;   that overlaps calls (--reentrant
;;;;                                     ;   streaming) sends one, and the
;;;;                                     ;   out-of-band body thunks it passed
;;;;                                     ;   then take it as a leading argument
;;;;                                     ;   -- see %http-reactor-bind-source.
;;;;         "method": "GET",            ; defaults to "GET"
;;;;         "target": "/path?a=1",      ; RAW -- path and query still joined and
;;;;                                     ;   still encoded. %http-make-env owns
;;;;                                     ;   that split; a pre-split path would
;;;;                                     ;   leave :query-string nil.
;;;;         "headers": {"host": "..."}, ; content-length MUST be here for a body:
;;;;                                     ;   lack/request parses nothing without
;;;;                                     ;   it, and a chunked request carries
;;;;                                     ;   none, so the host sets it from the
;;;;                                     ;   bytes it actually read.
;;;;         "body": "...",              ; already read; "" or absent for none.
;;;;                                     ;   The in-band body SOURCE: a host that
;;;;                                     ;   passes one out of band (the second
;;;;                                     ;   dispatch argument) wins over it.
;;;;         "scheme": "https",          ; optional, defaults to "http"
;;;;         "remote-addr": "203.0.113.7",  ; optional, Clack's :remote-addr
;;;;         "remote-port": 51234,       ; optional, Clack's :remote-port
;;;;         "protocol": "HTTP/1.1",     ; optional, defaults to "HTTP/1.1"
;;;;         "local-addr": "127.0.0.1",  ; optional: the address and port the
;;;;         "local-port": 5000}         ;   request came in on, the fallback of
;;;;                                     ;   :server-name / :server-port when no
;;;;                                     ;   Host header names them
;;;;
;;;;   out  {"status": 200,
;;;;         "headers": [["content-type", "application/json"]],  ; an ARRAY of
;;;;                                     ;   pairs, not an object: a name may
;;;;                                     ;   repeat, and an application that sets
;;;;                                     ;   two cookies answers two Set-Cookie
;;;;                                     ;   headers. The host feeds it to the
;;;;                                     ;   Headers constructor as is.
;;;;         "body": "...",              ; ABSENT when the caller passed a body
;;;;                                     ;   SINK -- see below.
;;;;         "error": "..."}             ; only on the 500 of an application that
;;;;                                     ;   failed: its report, for the host's
;;;;                                     ;   log and never for the client.
;;;;
;;;; The response body leaves the head the same way the request's did: beside
;;;; the head the transport takes an optional BODY SINK, a function of one
;;;; argument taking the next chunk (possibly answering a FUTURE, so a
;;;; suspending host writer is legal). Given one, every chunk goes to it and the
;;;; "body" key is DROPPED from the head -- so a host can tell "the body crossed
;;;; out of band" from "the body is the empty string", a STREAM body is
;;;; forwarded chunk at a time instead of being collected into one string first,
;;;; and a large response never has to exist in memory twice. Given none, the
;;;; body rides the head exactly as before (a stream is drained into it), which
;;;; is what keeps every host written against the shape above working.
;;;;
;;;; The chunks cross BEFORE the head, because the head is the return value --
;;;; so the head's own "body" key, when there is one, WINS over anything already
;;;; written. That is not a curiosity: it is how a handler error mid-body is
;;;; recoverable, since the 500 below carries its body in band and the host
;;;; must discard the chunks it already took rather than prepending them to it.
;;;;
;;;; A host that owns no socket (a Worker) leaves the peer and local keys out:
;;;; :remote-port is then nil, and :server-name / :server-port come from the
;;;; Host header. The runner of a --native executable owns one and fills them
;;;; (http-serve.lisp's native leg).
;;;;
;;;; %http-reactor-handle CATCHES: on a reactor an uncaught Lisp error is a trap
;;;; that takes the whole instance down, and the host would have to throw the
;;;; instance away. It answers the socket transports' plain 500 instead, the
;;;; condition's report beside it under "error" -- the host's to log, never a
;;;; client's to see. Consequence: a program that loads this library compiles in EH mode
;;;; on the WASM backends. The runner of a --native executable, which sends the
;;;; head to a client as it is, calls %http-reactor-answer and answers a failure
;;;; as the socket transports do (http-serve.lisp).
;;;;
;;;; Unlike http-server.lisp this library is NOT self-contained: it names
;;;; rontolisp:json-parse / json-stringify / plist-hash-table (the JsonLibrary
;;;; splice picks the call sites up downstream) and http-server.lisp's
;;;; %http-make-env / %http-normalize-response / %http-body-stream (the
;;;; HttpServerLibrary splice runs after this one).

(defvar rontolisp::%http-reactor-app nil)

;; The registered :raw-body mode: T for the buffered Gray stream a CLACK
;; application needs (what both handler backends' run asks for), nil for
;; rontolisp's own asynchronous stream, which is the default of the
;; rontolisp:http-handler directive and therefore of a reactor built from one.
;; A reactor serves through ONE application slot, so one flag describes it --
;; the same "one program, one mode" rule the socket transports get from the
;; directive at compile time.
(defvar rontolisp::%http-reactor-buffered nil)

(defun rontolisp::%http-reactor-register (app &optional raw-body)
  ;; The one application store, shared by both handler backends' run. A
  ;; function rather than a bare setq at the call sites so the interpreter's
  ;; lazy library load triggers on the FIRST touch, whichever entry point that
  ;; is. RAW-BODY is the mode -- :buffered or (the default) :stream.
  (setq rontolisp::%http-reactor-app app)
  (setq rontolisp::%http-reactor-buffered (eq raw-body :buffered))
  nil)

(defun rontolisp::%http-reactor-header-alist (table)
  ;; The headers JSON object -> the ((name . value) ...) alist the raw tuple
  ;; wants. nil (no headers) passes straight through.
  (if (null table)
      nil
      (let ((out nil))
        (maphash (lambda (name value) (setq out (cons (cons name value) out)))
                 table)
        (nreverse out))))

(defun rontolisp::%http-reactor-header-pairs (alist)
  ;; The response header alist -> a JSON array of [name, value]. See the
  ;; envelope note above for why this is not an object. A VECTOR, not a list:
  ;; a response without headers (tiny-routes' (ok "...") builds one) must
  ;; reach the host as [], and json-stringify renders an empty LIST as false,
  ;; which the Headers constructor on the other side rejects.
  (let ((out nil))
    (dolist (pair alist) (setq out (cons (list (car pair) (cdr pair)) out)))
    (coerce (nreverse out) 'vector)))

(defun rontolisp::%http-reactor-force (value)
  ;; A future -> what it holds, anything else unchanged. A suspending host
  ;; import and an async-lambda both answer a settled future, and a future
  ;; wrapping nil is not nil -- without the resolve a source could never report
  ;; end of stream. The same rule %stream-new applies at the read, applied here
  ;; because this transport is synchronous code where await is not legal.
  (if (rontolisp:futurep value) (rontolisp::%future-force value) value))

(defun rontolisp::%http-reactor-source (source)
  ;; Any value -> the abstract body source this file's header describes: nil, a
  ;; string, or a 0-arity thunk. Anything else is NO BODY, and the case that
  ;; makes this a normalizer rather than a nicety is `"body": null` -- JSON's own
  ;; spelling of "there is none", which json-parse answers as the symbol NULL.
  ;; Non-nil and not a string, it used to reach the pull arm below and be
  ;; funcalled, so a host writing the natural thing took the instance down. One
  ;; guard here covers every entry: the envelope's request body, the in-band
  ;; fallback, and a --host-fetch reply.
  (if (or (null source) (stringp source) (functionp source)) source nil))

(defun rontolisp::%http-reactor-pull (thunk)
  ;; One chunk from a pull source, RESOLVED.
  (rontolisp::%http-reactor-force (funcall thunk)))

(defun rontolisp::%http-reactor-pushback (chunk source)
  ;; SOURCE with CHUNK put back in front of it. What the look-ahead below needs:
  ;; deciding whether a pull source has a body at all costs one pull, and that
  ;; chunk is the application's.
  (let ((held chunk))
    (lambda ()
      (if held
          (let ((c held))
            (setq held nil)
            c)
          (rontolisp::%http-reactor-pull source)))))

;; The ONE receive buffer a host reader fills. Allocated on first use and reused
;; for every chunk of every request: reuse is the whole memory argument for
;; chunking a body -- a buffer per chunk grows the host's memory by the whole
;; body, one buffer grows it by nothing. Sound under one-call-at-a-time serving
;; (a module that can suspend refuses the overlap that would share it), AND
;; under --reentrant overlap: %http-reactor-chunk copies the octets out
;; immediately after the read returns, before anything can suspend, and only a
;; suspension lets another call run and refill the buffer.
(defvar rontolisp::%http-reactor-chunk-buffer nil)

(defun rontolisp::%http-reactor-buffer (size)
  ;; The receive buffer, at least SIZE octets. Grown rather than replaced per
  ;; call, so a second caller asking for more does not leave the first reading
  ;; into a buffer that is too small.
  (let ((buf rontolisp::%http-reactor-chunk-buffer))
    (if (and buf (>= (length buf) size))
        buf
        (setq rontolisp::%http-reactor-chunk-buffer
              (make-array size :element-type '(unsigned-byte 8))))))

(defun rontolisp::%http-reactor-chunk (buffer n)
  ;; What a HOST READER wrote into BUFFER -> the chunk a pull source answers.
  ;; N is how many octets it wrote -- possibly a future, since a suspending
  ;; import answers one -- and 0 (or nil) is end of stream. This is the read(2)
  ;; shape the byte-shaped boundaries take: the caller owns the buffer, so the
  ;; octets are COPIED out here, before the next read overwrites them.
  (let ((count (rontolisp::%http-reactor-force n)))
    (if (or (null count) (<= count 0))
        nil
        (subseq buffer 0 (min count (length buffer))))))

(defun rontolisp::%http-reactor-decode-chunk (v carry)
  ;; One OCTET chunk plus the bytes the previous chunk left open -> (text .
  ;; carry). The split is the whole point: a UTF-8 sequence that straddles a
  ;; chunk boundary must not decode as two malformed characters, and the host
  ;; that cut the body into chunks knows nothing about code points -- it read
  ;; whatever the socket gave it.
  (let ((n (length v)) (i 0) (head ""))
    (when carry
      ;; Finish the open sequence from the front of this chunk. If the chunk is
      ;; shorter than what is still missing, the carry simply grows.
      (let ((need
             (- (rontolisp::%http-utf8-length (car carry)) (length carry))))
        (while (and (> need 0) (< i n))
          (setq carry (append carry (list (aref v i))))
          (setq i (+ i 1))
          (setq need (- need 1)))
        (when (= need 0)
          (setq head (rontolisp::%http-utf8-decode carry))
          (setq carry nil))))
    (let ((end (rontolisp::%http-utf8-complete-end v i n)))
      (let ((text
             (concatenate 'string head
                          (rontolisp::%http-utf8-decode-octets v i end)))
            (tail nil)
            (k end))
        (while (< k n)
          (setq tail (cons (aref v k) tail))
          (setq k (+ k 1)))
        (cons text (if carry carry (nreverse tail)))))))

(defun rontolisp::%http-reactor-text-source (source)
  ;; The body source -> a THUNK answering the next chunk of TEXT, nil at end of
  ;; stream. This is where the source's two chunk spellings become one: a chunk
  ;; is a string (already text -- the in-band envelope body, and what a host
  ;; that hands over decoded text pulls) or an (unsigned-byte 8) VECTOR, which
  ;; is what a byte-shaped host boundary reads into a reusable buffer. Both
  ;; drains below read through this, so neither has to know which arrived.
  ;;
  ;; Never answers "" before the end: an empty answer IS end of stream to both
  ;; consumers, and a chunk whose every byte was carried over decodes to
  ;; nothing. Which is why an EMPTY already-buffered source starts SENT: "" is
  ;; the buffered spelling of "no body", so it must be end of stream at the
  ;; first read, exactly as a reader answering 0 is -- otherwise the two
  ;; boundaries hand a chunk-counting consumer different chunk counts for the
  ;; same 204.
  (if (stringp source)
      (let ((sent (= (length source) 0)))
        (lambda ()
          (if sent
              nil
              (progn
                (setq sent t)
                source))))
      (let ((carry nil) (done nil))
        (lambda ()
          (let ((text nil))
            (while (and (not done) (null text))
              (let ((chunk (rontolisp::%http-reactor-pull source)))
                (cond ((or (null chunk) (= (length chunk) 0))
                       (setq done t)
                       (when carry
                         ;; A body that ends mid-sequence is malformed; the
                         ;; decoder's lenient rule answers the bytes as
                         ;; characters rather than losing them.
                         (setq text (rontolisp::%http-utf8-decode carry))
                         (setq carry nil)))
                      ((stringp chunk) (setq text chunk))
                      (t (let ((res
                                (rontolisp::%http-reactor-decode-chunk chunk
                                                                       carry)))
                           (setq carry (cdr res))
                           (when (> (length (car res)) 0)
                             (setq text (car res))))))))
            text)))))

(defun rontolisp::%http-reactor-body-text (source)
  ;; The body source drained to ONE string, for a caller that wants TEXT and
  ;; nothing else -- a hand-written reactor whose endpoints echo the body
  ;; (examples/cloudflare-workers/httpbin). The transport's own :buffered mode
  ;; does NOT come through here: it wants octets, and %http-reactor-body-octets
  ;; below is that drain.
  (if (stringp source)
      source
      (let ((next (rontolisp::%http-reactor-text-source source)))
        (with-output-to-string (out)
          (let ((chunk (funcall next)))
            (while chunk
              (write-string chunk out)
              (setq chunk (funcall next))))))))

(defun rontolisp::%http-reactor-body-octets (source)
  ;; The body source drained to ONE (unsigned-byte 8) vector -- what :buffered
  ;; costs, and the shape the bivalent Gray stream actually wants. A chunk that
  ;; arrived as OCTETS crosses untouched: this is the mirror of
  ;; %http-reactor-text-source, and the reason the buffered mode does not go
  ;; through that one. Decoding a chunk to text so %http-body-stream can UTF-8
  ;; encode it again would cost a second pass over the whole body AND corrupt a
  ;; binary one, since the decoder is lenient by design.
  ;;
  ;; The chunks are collected and blitted once rather than concatenated as they
  ;; arrive: a body pulled in n chunks must cost one copy, not n.
  (if (stringp source)
      (rontolisp::%http-utf8-encode source)
      (let ((chunks nil) (total 0) (done nil))
        (while (not done)
          (let ((chunk (rontolisp::%http-reactor-pull source)))
            (if (or (null chunk) (= (length chunk) 0))
                (setq done t)
                (let ((v
                       (if (stringp chunk)
                           (rontolisp::%http-utf8-encode chunk)
                           chunk)))
                  (setq chunks (cons v chunks))
                  (setq total (+ total (length v)))))))
        (let ((out (make-array total :element-type '(unsigned-byte 8))) (k 0))
          (dolist (v (nreverse chunks))
            (let ((i 0) (n (length v)))
              (while (< i n)
                (setf (aref out k) (aref v i))
                (setq i (+ i 1))
                (setq k (+ k 1)))))
          out))))

(defun rontolisp::%http-reactor-octet-source (source)
  ;; The body source -> a THUNK answering the next chunk as OCTETS, an
  ;; (unsigned-byte 8) vector, nil at end of stream. The byte-shaped mirror of
  ;; %http-reactor-text-source, and the one a body STREAM is built over: a
  ;; chunk that arrived as octets crosses untouched, a string chunk (the
  ;; in-band envelope body, a host that hands over decoded text) is UTF-8
  ;; encoded once. Nothing decodes here, and that is the point -- a stream
  ;; whose chunks are the wire's octets relays a binary body byte-exact, and
  ;; rontolisp:read-all decodes the whole body once at the drain, so a chunk
  ;; boundary inside a code point costs no carry at all.
  ;;
  ;; Never answers an empty chunk before the end, and an EMPTY already-buffered
  ;; source starts SENT, for the reason the text source gives: "" is the
  ;; buffered spelling of "no body" and must be end of stream at the first
  ;; read, exactly as a reader answering 0 is.
  (if (stringp source)
      (let ((sent (= (length source) 0)))
        (lambda ()
          (if sent
              nil
              (progn
                (setq sent t)
                (rontolisp::%http-utf8-encode source)))))
      (let ((done nil))
        (lambda ()
          (if done
              nil
              (let ((chunk (rontolisp::%http-reactor-pull source)))
                (cond ((or (null chunk) (= (length chunk) 0))
                       (setq done t)
                       nil)
                      ((stringp chunk) (rontolisp::%http-utf8-encode chunk))
                      (t chunk))))))))

(defun rontolisp::%http-reactor-body-stream (source)
  ;; The rontolisp-native :raw-body, and a --host-fetch reply's :body: ONE
  ;; first-class pull stream of OCTET chunks whatever the source was, so
  ;; (rontolisp:await (rontolisp:read-all (getf env :raw-body))) -- the
  ;; portable spelling every other backend already serves -- is what a handler
  ;; writes on a reactor too, and (list status headers (getf res :body)) relays
  ;; a fetched body byte-exact. An already-buffered string becomes the stream
  ;; that answers its octets once and then EOF; a chunked source IS the read
  ;; side, one host pull per stream read.
  ;;
  ;; NIL (and anything that is not a source at all) is the EMPTY stream rather
  ;; than an error: a caller holding the envelope's own "body" key holds
  ;; whatever the host put there, and "no body" is the commonest thing it is.
  (rontolisp::%stream-new (rontolisp::%http-reactor-octet-source
                           (or (rontolisp::%http-reactor-source source) ""))
                          (lambda () nil)))

(defun rontolisp::%http-reactor-raw-body (source buffered)
  ;; The body source -> the :raw-body value the registered mode asks for. nil
  ;; (and an EMPTY source of either spelling) is nil here in BOTH modes:
  ;; upstream guards :raw-body with (when raw-body ...), and a bodiless GET must
  ;; not pay for a stream it would only find empty. An empty body the head
  ;; frames is %http-reactor-request-body's to turn into a stream.
  ;;
  ;; Which costs a pull source ONE look-ahead, because "is there a body" is a
  ;; question only the host can answer once the body stopped riding the
  ;; envelope: a reader answers 0 for a GET, and that IS the answer. The chunk
  ;; the look-ahead took is pushed back, so nothing is lost when there is one.
  ;;
  ;; The first arm normalizes rather than testing null, so a "body" key the host
  ;; filled with something that is neither text nor a thunk -- JSON null, the
  ;; ordinary spelling -- is no body instead of a funcall on it.
  (cond ((null (rontolisp::%http-reactor-source source)) nil)
        ((stringp source)
         (if (= (length source) 0)
             nil
             (if buffered
                 (rontolisp::%http-body-stream source)
                 (rontolisp::%http-reactor-body-stream source))))
        (t (let ((head (rontolisp::%http-reactor-pull source)))
             (if (or (null head) (= (length head) 0))
                 nil
                 (let ((rest (rontolisp::%http-reactor-pushback head source)))
                   (if buffered
                       (rontolisp::%http-body-stream
                        (rontolisp::%http-reactor-body-octets rest))
                       (rontolisp::%http-reactor-body-stream rest))))))))

(defun rontolisp::%http-reactor-request-body (source in-band buffered headers)
  ;; SOURCE is the body the host passed out of band, IN-BAND the envelope's own
  ;; "body" key. The source wins -- and an empty one falls back to the key,
  ;; which is what lets a host hand over a reader that answers "no body" for a
  ;; GET without also having to stop filling the envelope. Both are the same
  ;; abstract source, so this is one function twice, not a second policy.
  ;; Neither having content, a head that frames a body (HEADERS, the request's
  ;; alist) still gets an empty stream: a middleware reads :raw-body whenever
  ;; :content-length is set (http-server.lisp's %http-declared-body).
  (let ((body
         (or (rontolisp::%http-reactor-raw-body source buffered)
             (rontolisp::%http-reactor-raw-body in-band buffered))))
    (cond (body body)
          ((rontolisp::%http-declares-body-p headers)
           (if buffered
               (rontolisp::%http-body-stream "")
               (rontolisp::%http-reactor-body-stream "")))
          (t nil))))

(defun rontolisp::%http-reactor-request-tuple (req body buffered)
  ;; The positional raw tuple %http-make-env consumes:
  ;;   (method request-uri header-alist body server-protocol url-scheme
  ;;    local-name local-port remote-addr remote-port script-name)
  ;; The Host header supplies :server-name / :server-port, so the local
  ;; address and port (or the two placeholders standing in for them when the
  ;; host has no socket to read them from) never win when the request names
  ;; one. BODY is the
  ;; out-of-band body source; the envelope's own "body" key is the fallback,
  ;; which is what keeps a host that has not moved yet working unchanged.
  ;; "script-name" is the envelope's optional mount point (a host that mounts
  ;; a Worker under a path has the same problem the Servlet war has), a RAW
  ;; prefix of "target"; absent means root-mounted.
  (let ((headers
         (rontolisp::%http-reactor-header-alist (gethash "headers" req))))
    (list (or (gethash "method" req) "GET") (or (gethash "target" req) "/")
          headers
          (rontolisp::%http-reactor-request-body body (gethash "body" req)
                                                 buffered headers)
          (or (gethash "protocol" req) "HTTP/1.1") (gethash "scheme" req)
          (or (gethash "local-addr" req) "localhost")
          (or (gethash "local-port" req) 80) (gethash "remote-addr" req)
          (gethash "remote-port" req) (or (gethash "script-name" req) ""))))

(defun rontolisp::%http-reactor-write (sink chunk)
  ;; One response chunk out, RESOLVED. A host writer that suspends answers a
  ;; future, and it has to have TAKEN the chunk before the next one is produced:
  ;; the chunks cross in order, and on a byte-shaped boundary they cross through
  ;; one buffer. An empty chunk is not written at all -- a sink is fed only what
  ;; the body actually has, the same rule the pull adapter follows in the other
  ;; direction.
  (when (> (length chunk) 0)
    (rontolisp::%http-reactor-force (funcall sink chunk)))
  nil)

(defun rontolisp::%http-reactor-octets (chunk)
  ;; One response chunk -> the OCTETS a byte-shaped sink writes. Text is UTF-8
  ;; encoded; an (unsigned-byte 8) chunk is already the octets the application
  ;; meant and must NOT be encoded again -- which is why the shared normalizer
  ;; stopped flattening that body into characters (http-server.lisp's
  ;; %http-body-string): once flattened, a byte and a character the application
  ;; chose are the same value, and every UTF-8 write doubles the high ones.
  ;;
  ;; Named here, beside %http-reactor-buffer / -chunk, for the same reason: a
  ;; hand-written reactor gets the whole boundary by naming it.
  (if (stringp chunk) (rontolisp::%http-utf8-encode chunk) chunk))

(defun rontolisp::%http-reactor-stream-chunk (s)
  ;; One chunk from a rontolisp stream body, RESOLVED -- stream-read answers a
  ;; future, and this transport is synchronous code where await is not legal.
  (rontolisp::%http-reactor-force (rontolisp:stream-read s)))

(defun rontolisp::%http-reactor-body-envelope-text (body)
  ;; The normalized body -> the TEXT the head's "body" key carries when there
  ;; is no sink. A string is already it; OCTETS -- an (unsigned-byte 8) body,
  ;; or the octet chunks every body stream answers, joined -- are rendered as
  ;; the text their UTF-8 bytes spell, leniently (a byte that leads no
  ;; sequence stands for its own character), because a JSON string is text and
  ;; that is the only rendering under which the commonest octet body -- a
  ;; Clack application's flex:string-to-octets of a page -- crosses the
  ;; envelope as the page it was. (Flattening one character per octet, the
  ;; rendering this arm used to apply, doubled every octet >= #x80 once the
  ;; host UTF-8 encoded the string.) A BINARY body cannot be carried by a JSON
  ;; string under any rendering: a host that wants one registers
  ;; env.writeResponseBody -- taking bytes out of band is what the sink is FOR.
  (if (stringp body) body (rontolisp::%octets-to-string body)))

(defun rontolisp::%http-reactor-body-out (body sink)
  ;; The normalized response body -> what the head's "body" key carries, having
  ;; handed everything else to the SINK.
  ;;
  ;; With a sink the body LEAVES the head: each chunk is written out of band and
  ;; the key is dropped, so a STREAM body (a proxied fetch response) is
  ;; forwarded chunk at a time rather than being collected first. Without one
  ;; the body rides the head as before, and a stream is DRAINED into it -- which
  ;; is the only thing a host that speaks the old shape can be given, and is
  ;; what this transport used to be missing entirely (a stream reached
  ;; json-stringify).
  ;;
  ;; An (unsigned-byte 8) body, and the OCTET chunks a body stream answers,
  ;; reach the SINK as the octets they are -- the whole reason the normalizer
  ;; stopped flattening them, and what makes a relayed fetch reply byte-exact
  ;; on the streaming boundary. The head cannot carry octets (a JSON string is
  ;; text, and the finding-4 rule that sent the request body out of band
  ;; applies in reverse), so without a sink they are rendered as text through
  ;; %http-reactor-body-envelope-text: right for the text-in-octets bodies,
  ;; lossy for binary, and deliberately so -- see there.
  (cond ((rontolisp:streamp body)
         (if sink
             (let ((chunk (rontolisp::%http-reactor-stream-chunk body)))
               (while chunk
                 (rontolisp::%http-reactor-write sink chunk)
                 (setq chunk (rontolisp::%http-reactor-stream-chunk body)))
               nil)
             (rontolisp::%http-reactor-body-envelope-text
              (rontolisp::%http-reactor-body-drain body))))
        (sink
         (rontolisp::%http-reactor-write sink body)
         nil)
        (t (rontolisp::%http-reactor-body-envelope-text body))))

(defun rontolisp::%http-reactor-body-drain (body)
  ;; A stream body drained SYNCHRONOUSLY into one value -- one octet vector
  ;; when its chunks are octets (every HTTP body stream's shape), one string
  ;; when they are strings (a guest make-stream) -- the same contract as
  ;; http-server.lisp's async %http-drain, spelled over the resolved reads this
  ;; transport takes because await is not legal in its synchronous frame.
  (let ((chunks nil)
        (octets nil)
        (text nil)
        (total 0)
        (chunk (rontolisp::%http-reactor-stream-chunk body)))
    (while chunk
      (if (stringp chunk) (setq text t) (setq octets t))
      (setq total (+ total (length chunk)))
      (setq chunks (cons chunk chunks))
      (setq chunk (rontolisp::%http-reactor-stream-chunk body)))
    (setq chunks (nreverse chunks))
    (cond
     ((and octets text)
      (error
       "http-handler: a stream response body mixes string and octet chunks"))
     (octets (rontolisp::%http-octets-join chunks total))
     (t
      (with-output-to-string (out) (dolist (c chunks) (write-string c out)))))))

(defun rontolisp::%http-reactor-envelope
    (status headers body sink &optional report)
  ;; The response HEAD. With a SINK the "body" key is ABSENT rather than empty:
  ;; the body crossed out of band, and a host has to be able to tell the two
  ;; apart. Without one the key is the whole body, as it always was. REPORT,
  ;; a failed application's, rides under "error": the host's, not the client's.
  (let ((head
         (list :status status
               :headers (rontolisp::%http-reactor-header-pairs headers))))
    (rontolisp::%json-stringify-head
     (rontolisp:plist-hash-table
      (append (if sink head (append head (list :body body)))
              (if report (list :error report)))))))

(defun rontolisp::%http-reactor-bind-source (id thunk)
  ;; The envelope's "call-id" key is the host's declaration of PER-CALL
  ;; IDENTITY: with one present, the out-of-band body thunks the host passed
  ;; take the id as their leading argument, because overlapped calls share the
  ;; host's body imports and each pull/push has to name the call it belongs to
  ;; (the --reentrant streaming boundary). Closing over the id HERE -- the one
  ;; place the envelope is parsed -- keeps every consumer downstream on the
  ;; id-less 0-arity pull source, so nothing else in this file changes shape.
  ;; Without the key (every other host) the thunk crosses untouched.
  (if (and id (functionp thunk)) (lambda () (funcall thunk id)) thunk))

(defun rontolisp::%http-reactor-bind-sink (id sink)
  ;; The sink half of the same rule: (funcall sink chunk) downstream becomes
  ;; (funcall sink id chunk) at the host boundary.
  (if (and id sink) (lambda (chunk) (funcall sink id chunk)) sink))

(defun rontolisp::%http-reactor-answer (app request-json body buffered sink)
  "%http-reactor-handle without its catch: what APP signals reaches the caller."
  ;; The application's answer may be a FUTURE (an async-defun handler, e.g. one
  ;; awaiting rontolisp:fetch): resolve it at this boundary, the same courtesy
  ;; %http-serve-request extends on the socket transports -- but through the
  ;; %future-force FUNCTION, because this transport is synchronous code where
  ;; the await special form is not legal. On a reactor the future is settled at
  ;; creation, so the force never blocks.
  (let* ((req (rontolisp:json-parse request-json))
         (id (gethash "call-id" req))
         (in (rontolisp::%http-reactor-bind-source id body))
         (out (rontolisp::%http-reactor-bind-sink id sink))
         (env
          (rontolisp::%http-make-env
           (rontolisp::%http-reactor-request-tuple req in buffered)))
         (answer (funcall app env))
         (triple
          (rontolisp::%http-normalize-response
           (if (rontolisp:futurep answer)
               (rontolisp::%future-force answer)
               answer))))
    (rontolisp::%http-reactor-head triple out)))

(defun rontolisp::%http-reactor-head (triple sink)
  "The response head of the normalized (status headers body) TRIPLE, its body handed to
SINK where there is one."
  (rontolisp::%http-reactor-envelope (car triple) (car (cdr triple))
   (rontolisp::%http-reactor-body-out (car (cdr (cdr triple))) sink) sink))

(defun rontolisp::%http-reactor-handle
    (app request-json &optional body buffered sink)
  "Run the Clack application APP against the JSON request head REQUEST-JSON and
the body source BODY and answer the JSON response head. BUFFERED selects the
:raw-body shape; SINK, when given, takes the response body out of band. See the
envelope in this file's header."
  (handler-case (rontolisp::%http-reactor-answer app request-json body buffered
                                                 sink)
    (error (e)
      ;; The socket transports' 500, in band whether or not there is a sink: an
      ;; error is the LAST word, and a head that carries a "body" key wins over
      ;; whatever crossed before it, so a handler that failed mid-body still
      ;; answers one clean document. The report goes to the host beside it.
      (let ((failed (rontolisp::%http-failure-response)))
        (rontolisp::%http-reactor-envelope (car failed) (car (cdr failed))
                                           (car (cdr (cdr failed))) nil
                                           (format nil "~a" e))))))

(defun rontolisp::%http-reactor-dispatch (request-json &optional body sink)
  "Run the application the handler backend stored against the JSON request head
REQUEST-JSON and the optional body source BODY and answer the JSON response
head. The host's entry point: on the WASM backends the synthesized wasm-export
calls this, on every other backend the host calls it directly. BODY is nil, a
string or a pull thunk and SINK is nil or a one-argument chunk writer (see this
file's header); a host that leaves them out keeps the envelope's own \"body\"
key in both directions."
  (rontolisp::%http-reactor-handle rontolisp::%http-reactor-app request-json
                                   body rontolisp::%http-reactor-buffered sink))
