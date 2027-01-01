package am.ik.rontolisp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * {@code usocket:socket-server} ({@code .kb/tcp-sockets.md}, "socket-server") on every
 * backend with sockets. What a server does is upstream usocket's on SBCL 2.2.9, where
 * {@link #THREADS_PROGRAM} prints {@link #THREADS_EXPECTED} too.
 * <ul>
 * <li>{@link #program}: servers in the program's own thread, whose client is the test
 * ({@link #start}): what a handler reads of its peer, the connections it leaves, and the
 * three ways out of the loop, each of which closes the listener -- its port binds
 * again.</li>
 * <li>{@link #THREADS_PROGRAM}: servers in threads of their own, with their clients in
 * the program (the interpreter and the JVM).</li>
 * </ul>
 */
public final class UsocketServerFixture {

	private static final int TIMEOUT_MS = 60_000;

	private final List<Integer> ports;

	private final CompletableFuture<String> transcript;

	private UsocketServerFixture(List<Integer> ports) {
		this.ports = ports;
		this.transcript = CompletableFuture.supplyAsync(this::talk, task -> Thread.ofVirtual().start(task));
	}

	/**
	 * Starts the client of {@link #program}, which waits for the program to listen.
	 * @return the fixture
	 */
	public static UsocketServerFixture start() {
		return new UsocketServerFixture(ThreadLocalRandom.current()
			.ints(20_000, 32_000)
			.distinct()
			.filter(UsocketServerFixture::isFree)
			.limit(3)
			.boxed()
			.toList());
	}

	// A server in the calling thread tells nobody the port a 0 picked, so the test gives
	// it one: below every host's ephemeral range, where no other test listens.
	private static boolean isFree(int port) {
		try (ServerSocket probe = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
			return probe.isBound();
		}
		catch (IOException ex) {
			return false;
		}
	}

	/**
	 * Three servers one after another, each on a port of its own -- a client would reach
	 * the listener that is about to close -- ended by a throw, a handler's error and a
	 * closed listener, and what their handler read.
	 * @return the program
	 */
	public String program() {
		return """
				(defvar *seen* nil)
				(defun answer (stream greeting &rest more)
				  (let ((line (read-line stream nil :eof)))
				    (push line *seen*)
				    (unless (eq line :eof)
				      (write-line (format nil "~A ~A ~S ~S ~D" greeting line more usocket:*remote-host*
				                          usocket:*remote-port*)
				                  stream))
				    (cond ((equal line "close") (close stream))
				          ((equal line "throw") (throw 'done :thrown))
				          ((equal line "error") (error "the handler failed"))
				          ((equal line "listener") (usocket:socket-close usocket::*server*)))))
				(defun serve (port)
				  (let ((end (handler-case
				                 (catch 'done
				                   (usocket:socket-server "127.0.0.1" port #'answer '("hello" 1 :two)))
				               (usocket:socket-error () :socket-error)
				               (error (c) (princ-to-string c)))))
				    (usocket:socket-close (usocket:socket-listen "127.0.0.1" port :reuse-address t))
				    end))
				(print (mapcar #'serve '(PORTS)))
				(print (reverse *seen*))
				(print (boundp 'usocket:*remote-host*))
				(defun refusal (&rest options)
				  (handler-case (apply #'usocket:socket-server "127.0.0.1" 0 #'answer nil options)
				    (error (c) (princ-to-string c))))
				(print (refusal :protocol :datagram))
				#+rontolisp-wasm (print (refusal :in-new-thread t))
				#+rontolisp-wasm (print (refusal :multi-threading t))
				""".replace("PORTS", this.ports.stream().map(Object::toString).collect(Collectors.joining(" ")));
	}

	/** What {@link #program} prints on the interpreter and the JVM. */
	public static final String EXPECTED = String.join("\n", "(:THROWN \"the handler failed\" :SOCKET-ERROR)",
			"(\"one\" \"half\" :EOF \"close\" \"throw\" \"error\" \"listener\")", "NIL",
			"\"usocket:socket-server: :protocol :DATAGRAM is not supported, only :stream (TCP)\"");

	/** What {@link #program} prints on a wasm target, which runs one thread. */
	public static final String WASM_EXPECTED = String.join("\n", EXPECTED,
			"\"usocket:socket-server: :in-new-thread is not supported: a wasm module runs one thread\"",
			"\"usocket:socket-server: :multi-threading is not supported: a wasm module runs one thread\"");

	/** What the client of {@link #program} read: {@link #transcript}. */
	public static final String EXPECTED_TRANSCRIPT = String.join("\n",
			"one -> [hello one (1 :TWO) #(127 0 0 1) the client's port]",
			"half -> [hello half (1 :TWO) #(127 0 0 1) the client's port]", "nothing -> []",
			"close -> [hello close (1 :TWO) #(127 0 0 1) the client's port]",
			"throw -> [hello throw (1 :TWO) #(127 0 0 1) the client's port]",
			"error -> [hello error (1 :TWO) #(127 0 0 1) the client's port]",
			"listener -> [hello listener (1 :TWO) #(127 0 0 1) the client's port]");

	/**
	 * What the server answered each connection up to the close, once it has served them
	 * all.
	 * @return a line for each connection
	 */
	public String transcript() {
		try {
			return this.transcript.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
		}
		catch (Exception ex) {
			throw new IllegalStateException("the client did not end", ex);
		}
	}

	private String talk() {
		List<String> lines = new ArrayList<>();
		List<List<String>> servers = List.of(List.of("one\n", "half", "", "close\n", "throw\n"), List.of("error\n"),
				List.of("listener\n"));
		for (int i = 0; i < servers.size(); i++) {
			for (String sent : servers.get(i)) {
				lines.add((sent.isEmpty() ? "nothing" : sent.trim()) + " -> " + exchange(this.ports.get(i), sent));
			}
		}
		return String.join("\n", lines);
	}

	// Sends the octets and then the end of the output, and reads up to the server's
	// close.
	private static List<String> exchange(int port, String sent) {
		try (Socket socket = connect(port)) {
			socket.setSoTimeout(TIMEOUT_MS);
			socket.getOutputStream().write(sent.getBytes(StandardCharsets.UTF_8));
			socket.shutdownOutput();
			String peer = Integer.toString(socket.getLocalPort());
			return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).lines()
				.map(line -> line.endsWith(" " + peer)
						? line.substring(0, line.length() - peer.length()) + "the client's port" : line)
				.toList();
		}
		catch (IOException ex) {
			throw new CompletionException(ex);
		}
	}

	// The program is compiled and started meanwhile, and a server ends before the next
	// one listens.
	private static Socket connect(int port) throws IOException {
		long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
		while (true) {
			Socket socket = new Socket();
			try {
				socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), TIMEOUT_MS);
				return socket;
			}
			catch (ConnectException ex) {
				socket.close();
				if (System.nanoTime() > deadline) {
					throw ex;
				}
				java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
			}
		}
	}

	/**
	 * Servers in threads of their own. A handler's error ends the server that serves in
	 * one thread, and only its connection with {@code :multi-threading}, where one
	 * handler waits for another here; {@code destroy-thread} ends the thread that waits
	 * for a connection and the one whose handler waits for its peer, {@code socket-close}
	 * the one that waits for a connection (upstream's serves one more first). Nobody
	 * joins a {@code :multi-threading} handler's thread, so its error is reported
	 * (upstream's enters the debugger).
	 */
	public static final String THREADS_PROGRAM = """
			(asdf:load-system "usocket-server")
			(defmacro with-server ((thread port &rest arguments) &body body)
			  `(multiple-value-bind (,thread listener) (usocket:socket-server "127.0.0.1" 0 ,@arguments)
			     (unwind-protect (let ((,port (usocket:get-local-port listener))) ,@body)
			       (usocket:socket-close listener))))
			(defun ask (port line)
			  (usocket:with-client-socket (socket stream "127.0.0.1" port)
			    (when line (write-line line stream))
			    (force-output stream)
			    (read-line stream nil :eof)))
			(defun ended (thread)
			  (handler-case (bt2:join-thread thread)
			    (bt2:abnormal-exit (c)
			      (if (equal (princ-to-string (bt2:abnormal-exit-condition c)) "the handler failed") :failed :stopped))))
			(defvar *turn* (bt2:make-semaphore))
			#-sbcl (setq *error-output* (make-string-output-stream))
			(defun answer (stream)
			  (let ((line (read-line stream)))
			    (cond ((equal line "error") (error "the handler failed"))
			          ((equal line "wait") (bt2:wait-on-semaphore *turn*))
			          ((equal line "go") (bt2:signal-semaphore *turn*)))
			    (write-line (format nil "~A ~S ~A" line (coerce usocket:*remote-host* 'list)
			                        (bt2:thread-name (bt2:current-thread)))
			                stream)))
			(with-server (thread port #'answer nil :in-new-thread t)
			  (print (list (bt2:thread-name thread) (not (null (member thread (bt2:all-threads))))
			               (boundp 'usocket:*remote-host*)))
			  (print (list (ask port "one") (ask port "two") (ask port "error") (ended thread))))
			(with-server (thread port 'answer nil :in-new-thread t :multi-threading t :name "many")
			  (let ((waits (bt2:make-thread (lambda () (ask port "wait")))))
			    (print (list (bt2:thread-name thread) (ask port "error") (ask port "go") (bt2:join-thread waits))))
			  (bt2:destroy-thread thread)
			  (print (ended thread)))
			(defun waits (stream)
			  (bt2:signal-semaphore *turn*)
			  (read-line stream))
			(with-server (thread port #'waits nil :in-new-thread t)
			  (usocket:with-client-socket (socket stream "127.0.0.1" port)
			    (bt2:wait-on-semaphore *turn*)
			    (bt2:destroy-thread thread)
			    (print (list (read-line stream nil :eof) (ended thread)))))
			(with-server (thread port 'usocket:default-tcp-handler nil :in-new-thread t)
			  (print (ask port nil)))
			(with-server (thread port #'usocket:echo-tcp-handler nil :in-new-thread t :multi-threading t)
			  (print (ask port "echo"))
			  (usocket:socket-close listener)
			  #+sbcl (ask port "one more")
			  (print (ended thread)))
			#-sbcl (print (get-output-stream-string *error-output*))
			""";

	/** What {@link #THREADS_PROGRAM} prints. */
	public static final String THREADS_EXPECTED = String.join("\n", "(\"USOCKET Server\" T NIL)",
			"(\"one (127 0 0 1) USOCKET Server\" \"two (127 0 0 1) USOCKET Server\" :EOF :FAILED)",
			"(\"many\" :EOF \"go (127 0 0 1) USOCKET Client\" \"wait (127 0 0 1) USOCKET Client\")", ":STOPPED",
			"(:EOF :STOPPED)", "\"Hello world!\"", "\"echo\"", ":STOPPED",
			"\"usocket:socket-server: a handler failed: the handler failed\n\"");

}
