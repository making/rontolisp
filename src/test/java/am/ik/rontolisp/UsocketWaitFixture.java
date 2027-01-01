package am.ik.rontolisp;

/**
 * What {@code listen}, {@code usocket:wait-for-input} and the {@code :receive-timeout}
 * read deadline answer over a loopback connection ({@code .kb/tcp-sockets.md}, "Read
 * deadlines"), on every backend with sockets: the interpreter, the JVM, the WASM
 * component and a {@code --native} executable. On a quiet socket {@code listen} answers
 * nil and {@code wait-for-input} WAITS its timeout, answering no socket and no time left;
 * the read past the deadline signals the interpreter's text, and
 * {@code usocket:timeout-error} inside {@code with-mapped-conditions}, which declines
 * every other condition; once the peer writes, {@code wait-for-input} answers the socket
 * with time to spare and {@code listen} t, nil again once the line is read and at the
 * peer's close. A listener's deadline is its accept's: an accept past it signals the
 * interpreter's text too.
 *
 * <p>
 * A listener is ready once a connection can be accepted, however often it is asked, and
 * each accept gives the next one, in the order they came; a listener's close ends the one
 * nobody accepted. A closed socket or listener has nothing to wait for: a wait with no
 * timeout signals, as {@code listen} of it does.
 */
public final class UsocketWaitFixture {

	private UsocketWaitFixture() {
	}

	/** The loopback exchange. */
	public static final String PROGRAM = """
			(let* ((listener (usocket:socket-listen "127.0.0.1" 0))
			       (port (usocket:get-local-port listener))
			       (client (usocket:socket-connect "127.0.0.1" port)))
			  (setf (usocket:socket-option client :receive-timeout) 0.2)
			  (print (usocket:socket-option client :receive-timeout))
			  (let ((server (usocket:socket-accept listener))
			        (start (get-internal-real-time)))
			    (multiple-value-bind (ready remaining)
			        (usocket:wait-for-input (list client) :timeout 0.3 :ready-only t)
			      (print (list (listen client) ready remaining
			                   (>= (- (get-internal-real-time) start)
			                       (* 0.25 internal-time-units-per-second)))))
			    (print (handler-case (read-line client) (error (e) (princ-to-string e))))
			    (print (handler-case (usocket:with-mapped-conditions (client) (read-char client))
			             (usocket:timeout-error (e) (list :timeout (princ-to-string e)))))
			    (print (handler-case (usocket:with-mapped-conditions () (error "other"))
			             (usocket:socket-condition () :mapped)
			             (error (e) (princ-to-string e))))
			    (setf (usocket:socket-option client :receive-timeout) nil)
			    (print (list (usocket:socket-option client :receive-timeout)
			                 (handler-case (setf (usocket:socket-option client :tcp-nodelay) t)
			                   (error () :unsupported))))
			    (write-line "ping" server)
			    (multiple-value-bind (ready remaining)
			        (usocket:wait-for-input (list client) :timeout 5 :ready-only t)
			      (print (list (eql (car ready) client) (if remaining t nil) (listen client))))
			    (print (eql (usocket:wait-for-input client) client))
			    (print (list (read-line client) (listen client)))
			    (usocket:socket-close server)
			    (print (list (listen client) (read-line client nil :eof))))
			  (rontolisp:tcp-set-timeout listener 50)
			  (print (multiple-value-list
			          (usocket:wait-for-input (list client listener) :timeout 0.1 :ready-only t)))
			  (print (handler-case (rontolisp:tcp-accept listener) (error (e) (princ-to-string e))))
			  (let ((peers (loop for line in '("first" "second" "third")
			                     for peer = (usocket:socket-connect "127.0.0.1" port)
			                     do (write-line line peer)
			                     collect peer)))
			    (multiple-value-bind (ready remaining)
			        (usocket:wait-for-input (list client listener) :timeout 5 :ready-only t)
			      (print (list (length ready) (eql (car ready) listener) (if remaining t nil))))
			    (dotimes (i 2)
			      (print (list (eql (usocket:wait-for-input listener) listener)
			                   (read-line (usocket:socket-accept listener)))))
			    (print (eql (usocket:wait-for-input listener) listener))
			    (usocket:socket-close client)
			    (usocket:socket-close listener)
			    (rontolisp:tcp-set-timeout (third peers) 5000)
			    (print (handler-case (read-line (third peers) nil :ended)
			             (error (e) (if (search "timed out" (princ-to-string e)) :open :ended)))))
			  (dolist (closed (list client listener))
			    (print (handler-case (usocket:wait-for-input closed)
			             (stream-error (e) (princ-to-string e))))))
			""";

	/** What {@link #PROGRAM} prints. */
	public static final String EXPECTED = String.join("\n", "0.2", "(NIL NIL NIL T)", "\"read-line: Read timed out\"",
			"(:TIMEOUT \"read-char: Read timed out\")", "\"other\"", "(NIL :UNSUPPORTED)", "(T T T)", "T",
			"(\"ping\" NIL)", "(NIL :EOF)", "(NIL NIL)", "\"tcp-accept: Accept timed out\"", "(1 T T)", "(T \"first\")",
			"(T \"second\")", "T", ":ENDED", "\"#<STREAM> is closed\"", "\"#<STREAM> is closed\"");

	/**
	 * Waits on a listener several threads use (the interpreter and the JVM): while one of
	 * them waits in an accept the next connection is its, and the listener is ready for
	 * no other; one destroyed in its wait leaves the listener open. Upstream usocket on
	 * SBCL 2.2.9 prints {@link #THREADS_EXPECTED} too.
	 */
	public static final String THREADS_PROGRAM = """
			(asdf:load-system "usocket")
			(asdf:load-system "bordeaux-threads")
			(let* ((listener (usocket:socket-listen "127.0.0.1" 0))
			       (port (usocket:get-local-port listener)))
			  (flet ((accepted ()
			           (read-line (usocket:socket-stream (usocket:socket-accept listener))))
			         (say (line)
			           (let* ((peer (usocket:socket-connect "127.0.0.1" port))
			                  (stream (usocket:socket-stream peer)))
			             (write-line line stream)
			             (force-output stream)
			             (usocket:socket-close peer))))
			    (let ((accept (bt2:make-thread #'accepted)))
			      (print (usocket:wait-for-input listener :timeout 0.1 :ready-only t))
			      (say "the accept's")
			      (print (bt2:join-thread accept)))
			    (dotimes (i 20)
			      (let ((wait (bt2:make-thread (lambda () (usocket:wait-for-input listener)))))
			        (sleep 0.01)
			        (bt2:destroy-thread wait)
			        (handler-case (bt2:join-thread wait)
			          (bt2:abnormal-exit () nil))))
			    (say "the next")
			    (print (eql (usocket:wait-for-input listener) listener))
			    (print (accepted)))
			  (usocket:socket-close listener))
			""";

	/** What {@link #THREADS_PROGRAM} prints. */
	public static final String THREADS_EXPECTED = String.join("\n", "NIL", "\"the accept's\"", "T", "\"the next\"");

}
