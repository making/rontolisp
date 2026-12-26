package am.ik.rontolisp.eval;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ServedOctetBodyFixture;
import am.ik.rontolisp.runtime.RontoHttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import am.ik.rontolisp.reader.LispReader;
import am.ik.rontolisp.testsupport.OwnHandlerStacksPrograms;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@code rontolisp:http-handler} on the interpreter backend: the embedded HTTP
 * server seam ({@link RontoHttpServer#start}) and the end-to-end directive round trip.
 */
class HttpHandlerTest {

	@AfterEach
	void shutDownServers() {
		RontoHttpServer.stopAllForTesting();
	}

	// A free TCP port (bound then released; a tiny race, acceptable for tests).
	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	private static HttpResponse<String> get(int port, String path) throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private static HttpResponse<String> post(int port, String path, String body) throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private static HttpResponse<byte[]> getBytes(int port, String path) throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
		return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
	}

	// The relay every backend's round-trip test serves: /relay answers a fetched reply's
	// :body STREAM as its own response body -- the proxy shape, nothing reads the
	// stream -- and /text drains the same upstream's reply through read-all. The
	// upstream port rides the query string. What has to hold: the relay answers the
	// upstream's exact octets (a body stream is a BYTE stream, so nothing decodes on
	// the way through), and read-all still answers the decoded text.
	static final String RELAY_PROGRAM = """
			(rontolisp:async-defun handle (env)
			  (let* ((upstream (concatenate 'string "http://127.0.0.1:" (getf env :query-string)))
			         (path (getf env :path-info)))
			    (if (string= path "/text")
			        (let ((res (rontolisp:await (rontolisp:fetch (concatenate 'string upstream "/text")))))
			          (list 200 (list :content-type "text/plain")
			                (list (rontolisp:await (rontolisp:read-all (getf res :body))))))
			        (let ((res (rontolisp:await (rontolisp:fetch (concatenate 'string upstream "/jpeg")))))
			          (list (getf res :status)
			                (list :content-type
			                      (cdr (assoc "content-type" (getf res :headers) :test #'string-equal)))
			                (getf res :body))))))
			""";

	// The octets a relay has to answer unchanged: a JPEG's lead bytes, a stray
	// continuation byte and a valid two-byte sequence, so a transport that decodes and
	// re-encodes answers something else for every one of them.
	static final int[] RELAY_OCTETS = { 0xff, 0xd8, 0xff, 0x00, 0x41, 0xfe, 0x80, 0xc3, 0xbf };

	// The upstream the relay tests fetch from: /jpeg answers RELAY_OCTETS, /text a
	// non-ASCII string. Started on an ephemeral port; the caller stops it with the rest.
	static int startRelayUpstream() {
		byte[] jpeg = new byte[RELAY_OCTETS.length];
		for (int i = 0; i < jpeg.length; i++) {
			jpeg[i] = (byte) RELAY_OCTETS[i];
		}
		HttpServer upstream = RontoHttpServer.start(0,
				request -> request.target().startsWith("/jpeg")
						? new RontoHttpServer.Response(200,
								List.of(new RontoHttpServer.Header("content-type", "image/jpeg")), jpeg)
						: RontoHttpServer.Response.of(200,
								List.of(new RontoHttpServer.Header("content-type", "text/plain")), "こんにちは"));
		return upstream.getAddress().getPort();
	}

	@Test
	void directiveRelaysAFetchedBodyByteExactlyAndReadAllStillDecodesIt() throws Exception {
		// The byte-exactness gate: a fetched reply's :body relayed as the response body
		// crosses byte-exact (it used to be decoded chunk by chunk and re-encoded, so a
		// JPEG's ff d8 ff came out c3 bf d8), while read-all on the same kind of reply
		// still answers the decoded text.
		int upstream = startRelayUpstream();
		int port = freePort();
		serveInBackground(RELAY_PROGRAM + "(rontolisp:http-handler 'handle %d)\n".formatted(port), port);
		HttpResponse<byte[]> relayed = getBytes(port, "/relay?" + upstream);
		assertThat(relayed.statusCode()).isEqualTo(200);
		assertThat(relayed.headers().firstValue("content-type")).hasValue("image/jpeg");
		assertThat(relayed.body()).containsExactly(RELAY_OCTETS);
		assertThat(get(port, "/text?" + upstream).body()).isEqualTo("こんにちは");
	}

	@Test
	void startServesHandlerResponse() throws Exception {
		HttpServer server = RontoHttpServer.start(0,
				request -> RontoHttpServer.Response.of(201,
						List.of(new RontoHttpServer.Header("content-type", "text/plain")),
						"hello " + request.method() + " " + request.target()));
		int port = server.getAddress().getPort();
		HttpResponse<String> response = get(port, "/greet");
		assertThat(response.statusCode()).isEqualTo(201);
		assertThat(response.body()).isEqualTo("hello GET /greet");
		assertThat(response.headers().firstValue("content-type")).hasValue("text/plain");
	}

	@Test
	void stoppableSeamServesJoinsAndStops() throws Exception {
		// The %http-server-* seam behind the clack-handler-rontolisp shim: start on an
		// ephemeral port with a bind address, read the port back, serve, stop -- and
		// the stop releases a blocked joiner.
		long handle = RontoHttpServer.startServer(0, "127.0.0.1",
				request -> RontoHttpServer.Response.of(200, List.of(), "stoppable " + request.target()));
		int port = (int) RontoHttpServer.serverPort(handle);
		assertThat(port).isPositive();
		assertThat(get(port, "/x").body()).isEqualTo("stoppable /x");
		Thread joiner = Thread.ofVirtual().start(() -> RontoHttpServer.joinServer(handle));
		RontoHttpServer.stopServer(handle);
		joiner.join(Duration.ofSeconds(5));
		assertThat(joiner.isAlive()).isFalse();
		assertThat(RontoHttpServer.serverPort(handle)).isEqualTo(-1);
		// Idempotent: a second stop (the unwind cleanup after an explicit clack:stop)
		// is a no-op.
		RontoHttpServer.stopServer(handle);
		assertThatThrownBy(() -> get(port, "/x")).isInstanceOf(IOException.class);
		// A stop called by a handler is the stop of a server with a request in hand:
		// that request is answered first, and a joiner goes on once the server has
		// stopped.
		long[] own = new long[1];
		own[0] = RontoHttpServer.startServer(0, "127.0.0.1", request -> {
			RontoHttpServer.stopServer(own[0]);
			return RontoHttpServer.Response.of(200, List.of(), "stopped by its handler");
		});
		int ownPort = (int) RontoHttpServer.serverPort(own[0]);
		// It waits no longer for a request once its client closed the connection before
		// it was whole, where a JDK's own stop waits its whole delay, the grace here.
		try (Socket ignored = halfARequest(ownPort)) {
			assertThat(get(ownPort, "/").body()).isEqualTo("stopped by its handler");
		}
		long joining = System.nanoTime();
		RontoHttpServer.joinServer(own[0]);
		assertThat(Duration.ofNanos(System.nanoTime() - joining)).isLessThan(Duration.ofSeconds(5));
		assertThatThrownBy(() -> get(ownPort, "/x")).isInstanceOf(IOException.class);
		// A draining stop from another thread, the Java subset's HttpServer.stop once no
		// request is in its hand: a response the application gave and the transport has
		// not written yet (here the handler is still on its way back) goes out first.
		CountDownLatch answered = new CountDownLatch(1);
		long draining = RontoHttpServer.startServer(0, "127.0.0.1", request -> {
			answered.countDown();
			try {
				Thread.sleep(300);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			return RontoHttpServer.Response.of(200, List.of(), "answered before the stop");
		});
		int drainingPort = (int) RontoHttpServer.serverPort(draining);
		CompletableFuture<HttpResponse<String>> asked = CompletableFuture.supplyAsync(() -> {
			try {
				return get(drainingPort, "/");
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		});
		assertThat(answered.await(10, TimeUnit.SECONDS)).isTrue();
		RontoHttpServer.stopServer(draining, true);
		assertThat(asked.get(10, TimeUnit.SECONDS).body()).isEqualTo("answered before the stop");
		assertThat(RontoHttpServer.serverPort(draining)).isEqualTo(-1);
		// A taken exchange whose body in chunks a handler on another thread cuts short
		// (the Java subset's handler on a thread of its executor, throwing after the
		// head): the dispatching thread waits for that handler and closes the connection
		// with no last chunk, and a draining stop waits neither for that exchange nor for
		// half a request, where a JDK's own stop waits its whole delay for either.
		long cutting = RontoHttpServer.startServer(0, "127.0.0.1", request -> {
			RontoHttpServer.Reply reply = RontoHttpServer.take();
			RontoHttpServer.hold(reply, true);
			Thread.ofVirtual().start(() -> {
				RontoHttpServer.head(reply, 200, List.of(), true);
				RontoHttpServer.write(reply, "sent".getBytes(java.nio.charset.StandardCharsets.UTF_8));
				RontoHttpServer.finish(reply, true);
				RontoHttpServer.hold(reply, false);
			});
			return RontoHttpServer.Response.of(200, List.of(), "not written");
		});
		int cuttingPort = (int) RontoHttpServer.serverPort(cutting);
		try (Socket ignored = halfARequest(cuttingPort)) {
			assertThatThrownBy(() -> get(cuttingPort, "/")).isInstanceOf(IOException.class);
			long stopping = System.nanoTime();
			RontoHttpServer.stopServer(cutting, true);
			assertThat(Duration.ofNanos(System.nanoTime() - stopping)).isLessThan(Duration.ofSeconds(5));
		}
	}

	// A connection whose client has sent the first letter of a request and no more.
	private static Socket halfARequest(int port) throws IOException {
		Socket socket = new Socket("127.0.0.1", port);
		socket.getOutputStream().write('G');
		return socket;
	}

	@Test
	void aGracefulShutdownStopsAcceptingAtOnceAndLetsAnInFlightRequestFinish() throws Exception {
		// What a terminating process does to a served program: the listener closes on
		// the spot, so nothing new is accepted, while the request the handler is already
		// inside runs to completion and its client reads a whole response. Before this
		// the signal halted the JVM where it stood and that response died as a
		// connection reset.
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		HttpServer server = RontoHttpServer.start(0, request -> {
			if (request.target().equals("/cut")) {
				RontoHttpServer.Reply reply = RontoHttpServer.take();
				RontoHttpServer.head(reply, 200, List.of(), true);
				RontoHttpServer.finish(reply, true);
				return RontoHttpServer.Response.of(200, List.of(), "not written");
			}
			entered.countDown();
			try {
				release.await(10, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			return RontoHttpServer.Response.of(200, List.of(new RontoHttpServer.Header("content-type", "text/plain")),
					"drained");
		});
		int port = server.getAddress().getPort();
		// A JDK's own stop waits its whole delay, the grace here, after a request whose
		// body was cut short and one whose client closed its connection before it was
		// whole; the shutdown does not.
		assertThatThrownBy(() -> get(port, "/cut")).isInstanceOf(IOException.class);
		Socket half = halfARequest(port);
		HttpClient client = HttpClient.newHttpClient();
		CompletableFuture<HttpResponse<String>> inFlight = client.sendAsync(
				HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/slow")).GET().build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<Void> shutdown = CompletableFuture.runAsync(() -> RontoHttpServer.shutdownGracefully(30));
		// Asserted WHILE the handler is still inside the request: a shutdown that only
		// closed the listener after the drain would keep accepting here.
		assertThat(refusesConnectionsWithin(port, Duration.ofSeconds(5))).isTrue();
		release.countDown();
		HttpResponse<String> response = inFlight.get(10, TimeUnit.SECONDS);
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).isEqualTo("drained");
		half.close();
		shutdown.get(10, TimeUnit.SECONDS);
	}

	// Polls until the port refuses a connection, answering false if it still accepts
	// after the given wait.
	private static boolean refusesConnectionsWithin(int port, Duration wait) throws Exception {
		long deadline = System.nanoTime() + wait.toNanos();
		while (System.nanoTime() < deadline) {
			try (Socket ignored = new Socket("127.0.0.1", port)) {
				Thread.sleep(20);
			}
			catch (IOException refused) {
				return true;
			}
		}
		return false;
	}

	@Test
	void joinServerReturnsWhenTheJoinerIsInterrupted() throws Exception {
		// clack's :use-thread t stop path destroy-threads the acceptor: the interrupt
		// must land in the join and return normally so the Lisp unwind-protect stops
		// the server in an orderly unwind.
		long handle = RontoHttpServer.startServer(0, "127.0.0.1",
				request -> RontoHttpServer.Response.of(200, List.of(), "ok"));
		Thread joiner = Thread.ofVirtual().start(() -> RontoHttpServer.joinServer(handle));
		Thread.sleep(50);
		joiner.interrupt();
		joiner.join(Duration.ofSeconds(5));
		assertThat(joiner.isAlive()).isFalse();
		RontoHttpServer.stopServer(handle);
	}

	@Test
	void startServerUnwrapsAQuoteWrappedAddress() throws Exception {
		// The JVM backend passes its runtime string rep (quote-wrapped) as-is.
		long handle = RontoHttpServer.startServer(0, "\"127.0.0.1\"",
				request -> RontoHttpServer.Response.of(200, List.of(), "wrapped"));
		int port = (int) RontoHttpServer.serverPort(handle);
		assertThat(get(port, "/").body()).isEqualTo("wrapped");
		RontoHttpServer.stopServer(handle);
	}

	@Test
	void interpreterSeamFunctionsRoundTrip() throws Exception {
		// The rontolisp::%http-server-* functions on the interpreter: start with a
		// function value, read the ephemeral port back, serve, stop.
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true));
		for (var expr : LispReader.readAllFromString("""
				(defun seam-handler (env)
				  (list 200 nil (list (getf env :path-info))))
				(defvar *server* (rontolisp::%http-server-start #'seam-handler 0 "127.0.0.1"))
				(print (rontolisp::%http-server-port *server*))
				""")) {
			evaluator.eval(expr);
		}
		int port = Integer.parseInt(out.toString().trim());
		assertThat(get(port, "/from-lisp").body()).isEqualTo("/from-lisp");
		for (var expr : LispReader.readAllFromString("""
				(rontolisp::%http-server-stop *server*)
				(rontolisp::%http-server-join *server*)
				""")) {
			evaluator.eval(expr);
		}
		assertThatThrownBy(() -> get(port, "/from-lisp")).isInstanceOf(IOException.class);
	}

	// Runs a rontolisp program on a background thread (http-handler blocks) and waits
	// until
	// the port is accepting connections.
	private static void serveInBackground(String program, int port) throws Exception {
		Thread thread = new Thread(() -> {
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
			for (var expr : LispReader.readAllFromString(program)) {
				evaluator.eval(expr);
			}
		});
		thread.setDaemon(true);
		thread.start();
		waitForPort(port);
	}

	// The same, reading the program from a NAMED file so its forms carry locations (the
	// Lisp location lines of a failure report).
	private static void serveFileInBackground(Path source, int port) throws Exception {
		Thread thread = new Thread(() -> {
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
			try {
				for (var expr : LispReader.readAllFromString(Files.readString(source),
						am.ik.rontolisp.reader.Features.INTERPRETER, source.toString())) {
					evaluator.eval(expr);
				}
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		});
		thread.setDaemon(true);
		thread.start();
		waitForPort(port);
	}

	private static void waitForPort(int port) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (System.nanoTime() < deadline) {
			try (var socket = new java.net.Socket("127.0.0.1", port)) {
				return;
			}
			catch (IOException ex) {
				Thread.sleep(20);
			}
		}
		throw new IllegalStateException("port " + port + " never opened");
	}

	@Test
	void requestKeepsTheTargetVerbatimAndTheBodyAsBytes() {
		// The transport hands the shared library the raw facts only: the target stays
		// unsplit and still percent-encoded (the Clack environment build owns the ?
		// split and the decoding), and the body crosses as bytes.
		RontoHttpServer.Request request = RontoHttpServer.Request.of("GET", "/a%20b?a=1&b=?x", List.of(), "ボディ");
		assertThat(request.target()).isEqualTo("/a%20b?a=1&b=?x");
		assertThat(request.bodyString()).isEqualTo("ボディ");
		assertThat(request.body()).isEqualTo("ボディ".getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	@Test
	void aMountedRequestSplitsScriptNameAndPathInfo() {
		// The interpreter's native environment construction makes the same split the
		// other two make (.kb/http-server.md, "Invariant"): the raw mount prefix
		// comes off the target BEFORE percent-decoding, :script-name is its decode,
		// :request-uri stays the full raw target, and a non-prefix scriptName degrades
		// to the root-mounted split rather than signalling.
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
		LispVal env = evaluator.buildClackEnv(mounted("/my%20app/caf%C3%A9?q=1", "/my%20app"), LispNil.INSTANCE);
		assertThat(plistGet(env, ":SCRIPT-NAME")).isEqualTo("\"/my app\"");
		assertThat(plistGet(env, ":PATH-INFO")).isEqualTo("\"/café\"");
		assertThat(plistGet(env, ":REQUEST-URI")).isEqualTo("\"/my%20app/caf%C3%A9?q=1\"");

		LispVal root = evaluator.buildClackEnv(mounted("/myapp", "/myapp"), LispNil.INSTANCE);
		assertThat(plistGet(root, ":SCRIPT-NAME")).isEqualTo("\"/myapp\"");
		assertThat(plistGet(root, ":PATH-INFO")).isEqualTo("\"\"");

		LispVal degraded = evaluator.buildClackEnv(mounted("/hello", "/other"), LispNil.INSTANCE);
		assertThat(plistGet(degraded, ":SCRIPT-NAME")).isEqualTo("\"\"");
		assertThat(plistGet(degraded, ":PATH-INFO")).isEqualTo("\"/hello\"");
	}

	private static RontoHttpServer.Request mounted(String target, String scriptName) {
		return new RontoHttpServer.Request("GET", target, List.of(), new byte[0], "HTTP/1.1", "http", "", 0, "", 0,
				scriptName);
	}

	// Walks the environment plist for one key's printed value.
	private static String plistGet(LispVal plist, String key) {
		for (LispVal cursor = plist; cursor instanceof LispCons cons
				&& cons.cdr() instanceof LispCons rest; cursor = rest.cdr()) {
			if (cons.car() instanceof LispSymbol symbol && key.equals(symbol.name())) {
				return rest.car().print();
			}
		}
		throw new IllegalStateException("no " + key + " in the environment plist");
	}

	@Test
	void aRequestsHandlersAreItsOwn() throws Exception {
		int port = freePort();
		serveInBackground(OwnHandlerStacksPrograms.SERVED + "(rontolisp:http-handler 'handle %d)\n".formatted(port),
				port);
		CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> {
			try {
				return get(port, "/first");
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		});
		assertThat(get(port, "/second").body()).isEqualTo(OwnHandlerStacksPrograms.SERVED_OUTPUT);
		assertThat(first.get().body()).isEqualTo("first");
	}

	@Test
	void directiveServesClackEnvironment(@TempDir Path tempDir) throws Exception {
		int port = freePort();
		Path source = tempDir.resolve("serve.lisp");
		Files.writeString(source, """
				(defun explode (env)
				  (error "secret detail"))
				(defun handle (env)
				  (if (equal (getf env :path-info) "/boom")
				      (explode env)
				      (list 200
				            '(:content-type "text/plain")
				            (list "path=" (getf env :path-info)))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port));
		serveFileInBackground(source, port);
		HttpResponse<String> response = get(port, "/hello");
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).isEqualTo("path=/hello");
		assertThat(response.headers().firstValue("content-type")).hasValue("text/plain");
		// A handler that dies answers 500 and reports its cause, its stack trace and
		// the Lisp location on standard error, never to the client.
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		PrintStream previous = System.err;
		System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
		HttpResponse<String> failed;
		try {
			failed = get(port, "/boom");
		}
		finally {
			System.setErr(previous);
		}
		assertThat(failed.statusCode()).isEqualTo(500);
		assertThat(failed.headers().firstValue("content-type")).hasValue("text/plain");
		assertThat(failed.body()).isEqualTo("Internal Server Error");
		String report = err.toString(StandardCharsets.UTF_8);
		assertThat(report).contains("HTTP-HANDLER: handler failed: ")
			.contains("secret detail")
			.contains("\tat ")
			.contains(" at serve.lisp:2 in EXPLODE");
	}

	@Test
	void directiveReportsTheRealPeerAndTheHostAsServerName() throws Exception {
		// The transport's twin of the JVM half's unknown-peer case
		// (HttpHandlerJvmTest): a REAL request always has a peer, so what must never
		// happen here is the "" the record carries for "unknown" leaking through as a
		// string.
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (list 200 '(:content-type "text/plain")
				        (list (getf env :remote-addr) " " (getf env :server-name))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		assertThat(get(port, "/").body()).isEqualTo("127.0.0.1 127.0.0.1");
	}

	@Test
	void directiveDecodesPathInfoAndKeepsRequestUriRaw() throws Exception {
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (list 200 '(:content-type "text/plain")
				        (list (getf env :path-info) " uri=" (getf env :request-uri))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		assertThat(get(port, "/a%20b").body()).isEqualTo("/a b uri=/a%20b");
	}

	@Test
	void directiveServesBufferedRawBody() throws Exception {
		// :raw-body :buffered -- the Java-backed bivalent octet stream: read-line and
		// read-byte share one cursor, and file-position is a real byte index.
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (let* ((s (getf env :raw-body))
				         (line (read-line s nil nil))
				         (b (read-byte s nil nil))
				         (pos (file-position s)))
				    (file-position s 0)
				    (list 200 nil
				          (list (format nil "~a/~a/~a/~a" line b pos (read-char s nil nil))))))
				(rontolisp:http-handler 'handle %d :raw-body :buffered)
				""".formatted(port), port);
		assertThat(post(port, "/", "first\nsecond").body()).isEqualTo("first/115/7/f");
	}

	@Test
	void aBufferedRawBodyIsNilExactlyForARequestWithoutABody() throws Exception {
		// A GET states no Content-Length and has no body; an empty POST states
		// Content-Length: 0, and a middleware that reads :raw-body because
		// :content-length is set (tiny-routes' wrap-request-body) must find a stream.
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (let ((s (getf env :raw-body)))
				    (list 200 nil
				          (list (format nil "~a/~a" (getf env :content-length)
				                        (if s (read-line s nil :eof) "none"))))))
				(rontolisp:http-handler 'handle %d :raw-body :buffered)
				""".formatted(port), port);
		assertThat(get(port, "/").body()).isEqualTo("NIL/none");
		assertThat(post(port, "/", "").body()).isEqualTo("0/EOF");
	}

	@Test
	void directiveSupportsTheDelayedResponse() throws Exception {
		int port = freePort();
		serveInBackground(DELAYED_PROGRAM + "(rontolisp:http-handler 'handle %d)\n".formatted(port), port);
		assertTheDelayedResponses(port);
	}

	// Clack's delayed form, which every socket backend's round-trip test serves: the
	// handler answers a function that later calls the responder -- with the whole
	// response, or with the head alone, when it answers the streaming writer, whose own
	// answer /written awaits: a future or not, it is there once the chunk may be followed
	// by the next. /stream writes "first|", then waits, 3 s at most, for the client to
	// ask
	// /seen, which it can only once it has read that chunk; /cut signals once its head
	// and
	// a chunk are out. The /waiting ones answer a future that settles later: the response
	// is what the function has answered by then, its failure what it signalled.
	static final String DELAYED_PROGRAM = """
			(defvar *seen* nil)
			(defun handle (env)
			  (let ((path (getf env :path-info)))
			    (cond ((equal path "/seen") (setq *seen* t) (list 200 nil (list "noted")))
			          ((equal path "/written")
			           (rontolisp:async-lambda (responder)
			             (let ((writer (funcall responder (list 201 (list :x-written "yes")))))
			               (rontolisp:await (funcall writer "wri"))
			               (rontolisp:await (funcall writer "-tten-" :start 1 :end 5))
			               (funcall writer "!" :close t)
			               (funcall writer "late"))))
			          ((equal path "/waiting")
			           (rontolisp:async-lambda (responder)
			             (rontolisp:await (rontolisp:wait-for 20))
			             (let ((writer (funcall responder (list 202 nil))))
			               (dotimes (i 3)
			                 (rontolisp:await (funcall writer (format nil "~a;" i)))
			                 (rontolisp:await (rontolisp:wait-for 20)))
			               (funcall writer "end"))))
			          ((equal path "/waiting-cut")
			           (rontolisp:async-lambda (responder)
			             (funcall (funcall responder (list 200 nil)) "sent")
			             (rontolisp:await (rontolisp:wait-for 20))
			             (error "after the head and a wait")))
			          ((equal path "/waiting-boom")
			           (rontolisp:async-lambda (responder)
			             (rontolisp:await (rontolisp:wait-for 20))
			             (error "before the head")))
			          (t (lambda (responder)
			               (cond ((equal path "/stream")
			                      (let ((writer (funcall responder (list 200 nil))))
			                        (funcall writer "first|")
			                        (dotimes (i 300) (unless *seen* (sleep 0.01)))
			                        (funcall writer (if *seen* "seen" "unseen"))))
			                     ((equal path "/cut")
			                      (funcall (funcall responder (list 200 nil)) "sent")
			                      (error "after the head"))
			                     (t (funcall responder (list 200 nil (list "delayed"))))))))))
			""";

	// What DELAYED_PROGRAM answers on a transport that sends a chunk as it is written:
	// a response handed whole goes out framed by its length, a written one in chunks,
	// each on its way when the writer returns, and one whose function signals after
	// its head is cut short, never read as a whole body, and reported.
	static void assertTheDelayedResponses(int port) throws Exception {
		HttpResponse<String> whole = get(port, "/");
		assertThat(whole.body()).isEqualTo("delayed");
		assertThat(whole.headers().firstValue("content-length")).hasValue("7");
		HttpResponse<String> written = get(port, "/written");
		assertThat(written.statusCode()).isEqualTo(201);
		assertThat(written.headers().firstValue("x-written")).hasValue("yes");
		assertThat(written.headers().firstValue("content-length")).isEmpty();
		assertThat(written.body()).isEqualTo("written!");
		HttpResponse<java.io.InputStream> streamed = HttpClient.newHttpClient()
			.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/stream")).GET().build(),
					HttpResponse.BodyHandlers.ofInputStream());
		try (java.io.InputStream in = streamed.body()) {
			assertThat(new String(in.readNBytes(6), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("first|");
			assertThat(get(port, "/seen").body()).isEqualTo("noted");
			assertThat(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("seen");
		}
		HttpResponse<String> waiting = get(port, "/waiting");
		assertThat(waiting.statusCode()).isEqualTo(202);
		assertThat(waiting.body()).isEqualTo("0;1;2;end");
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		PrintStream previous = System.err;
		System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
		try {
			for (String cut : List.of("/cut", "/waiting-cut")) {
				assertThatThrownBy(() -> get(port, cut)).as(cut).isInstanceOf(IOException.class);
			}
			assertThat(get(port, "/waiting-boom").statusCode()).isEqualTo(500);
		}
		finally {
			System.setErr(previous);
		}
		assertThat(err.toString(StandardCharsets.UTF_8)
			.lines()
			.filter(line -> line.startsWith("HTTP-HANDLER: handler failed: ")))
			.satisfiesExactly(line -> assertThat(line).endsWith("after the head"),
					line -> assertThat(line).endsWith("after the head and a wait"),
					line -> assertThat(line).endsWith("before the head"));
	}

	@Test
	void directiveRefusesABareStringBody() throws Exception {
		// Upstream-faithful, and load-bearing here: a rontolisp pathname IS its
		// namestring, so accepting a string would make lack's :static middleware serve
		// a file's PATH as its contents with a 200.
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (list 200 nil "bare"))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		assertThat(get(port, "/").statusCode()).isEqualTo(500);
	}

	@Test
	void directiveSplitsPathInfoAndQueryString() throws Exception {
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (list 200 nil
				        (list "path=" (getf env :path-info)
				              " query=" (if (getf env :query-string) (getf env :query-string) "none"))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		assertThat(get(port, "/hello?a=1&b=two").body()).isEqualTo("path=/hello query=a=1&b=two");
		assertThat(get(port, "/hello").body()).isEqualTo("path=/hello query=none");
	}

	@Test
	void directiveEchoesMethodAndBody() throws Exception {
		// the default :raw-body is an asynchronous stream, so a handler that reads it
		// is an async-defun draining it with read-all; the server awaits the handler's
		// future; :request-method is an interned keyword, (eq m :POST)-able
		int port = freePort();
		serveInBackground("""
				(rontolisp:async-defun handle (env)
				  (let ((body (rontolisp:await (rontolisp:read-all (getf env :raw-body)))))
				    (list 200 nil
				          (list (if (eq (getf env :request-method) :POST) "POST" "?") ":" body))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		HttpResponse<String> response = post(port, "/", "payload");
		assertThat(response.body()).isEqualTo("POST:payload");
	}

	@Test
	void directiveServesAnOctetBodyByteExactly() throws Exception {
		int port = freePort();
		serveInBackground(
				ServedOctetBodyFixture.STREAMS_PROGRAM + "(rontolisp:http-handler 'serve-streams %d)\n".formatted(port),
				port);
		ServedOctetBodyFixture.assertStreamsServed(port);
	}

	@Test
	void directiveServesTheTwoElementBodylessResponse() throws Exception {
		// lack's finalize-response answers (status headers) for a bodyless response --
		// the shape it takes when make-response was given no body argument at all.
		int port = freePort();
		serveInBackground("""
				(defun handle (env) (list 204 nil))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		HttpResponse<String> response = get(port, "/");
		assertThat(response.statusCode()).isEqualTo(204);
		assertThat(response.body()).isEmpty();
	}

	@Test
	void directiveServesABodyListHoldingNil() throws Exception {
		// A controller that returns nil: lack's finalize-response answers a body LIST
		// whose one element is NIL, which is every ningle 404. Upstream renders a NIL
		// chunk as nothing, so it contributes the empty string here too.
		int port = freePort();
		serveInBackground("""
				(defun handle (env)
				  (if (string= (getf env :path-info) "/mixed")
				      (list 200 nil (list "a" nil "b"))
				      (list 404 nil (list nil))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(port), port);
		HttpResponse<String> missing = get(port, "/");
		assertThat(missing.statusCode()).isEqualTo(404);
		assertThat(missing.body()).isEmpty();
		assertThat(get(port, "/mixed").body()).isEqualTo("ab");
	}

	// The wasi:keyvalue store, cut to what a page-hit counter binds. The component built
	// from the same source imports this interface from its host; here the provider below
	// answers it.
	private static final String KEYVALUE_WIT = """
			package wasi:keyvalue@0.2.0-draft;

			interface store {
			  variant error {
			    no-such-store,
			    other(string)
			  }

			  open: func(identifier: string) -> result<bucket, error>;

			  resource bucket {
			    get: func(key: string) -> result<option<list<u8>>, error>;
			    set: func(key: string, value: list<u8>) -> result<_, error>;
			  }
			}
			""";

	@Test
	void aServedHandlerCountsHitsInAWitImportedStore(@TempDir Path tempDir) throws Exception {
		// The pairing rontolisp:http-handler and rontolisp:wit-import make possible: a
		// handler whose state lives OUTSIDE it, in whatever implements the interface. The
		// store outlives the request here (one process, one provider), so the counter
		// accumulates -- the property a process-local hash table cannot give a served
		// component, whose instance a wasi:http host recreates per request.
		Path wit = tempDir.resolve("kv.wit");
		Files.writeString(wit, KEYVALUE_WIT);
		int port = freePort();
		serveInBackground("""
				(rontolisp:wit-import "%s" :interface "wasi:keyvalue/store@0.2.0-draft" :package kv)

				(defvar *pages* (make-hash-table :test #'equal))
				(defun page-store (member &rest args)
				  (cond ((string= member "open") 1)
				        ((string= member "bucket-get") (gethash (nth 1 args) *pages*))
				        ((string= member "bucket-set")
				         (setf (gethash (nth 1 args) *pages*) (nth 2 args))
				         nil)
				        (t (error 'rontolisp:wit-error :payload :other :message member))))
				(rontolisp:wit-provide "wasi:keyvalue/store@0.2.0-draft" #'page-store)

				(defun handle (env)
				  (let* ((page (getf env :path-info))
				         (bucket (kv:open ""))
				         (seen (kv:bucket-get bucket page)))
				    (kv:bucket-set bucket page
				                   (princ-to-string (+ 1 (if seen (parse-integer seen) 0))))
				    (list 200 nil
				          (list page " " (kv:bucket-get bucket page)))))
				(rontolisp:http-handler 'handle %d)
				""".formatted(wit.toString().replace("\\", "\\\\"), port), port);
		assertThat(get(port, "/index").body()).isEqualTo("/index 1");
		assertThat(get(port, "/index").body()).isEqualTo("/index 2");
		assertThat(get(port, "/pricing").body()).isEqualTo("/pricing 1");
		assertThat(get(port, "/index").body()).isEqualTo("/index 3");
	}

	private static LispEvaluator evaluator() {
		return new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
	}

	@Test
	void concurrentRequestsGetTheirOwnSocketHandle() throws Exception {
		// One virtual thread per request means the global stream table is allocated from
		// concurrently: a non-atomic handle counter (and an unsynchronized map) hands two
		// requests the same handle, so one socket is dropped and the two conversations
		// cross -- the shape that lost PostgreSQL connections inside auth.
		try (ServerSocket echo = StreamHandleConcurrencySupport.startEchoServer()) {
			int port = freePort();
			serveInBackground(StreamHandleConcurrencySupport.echoingHandlerProgram(echo.getLocalPort(), port), port);
			StreamHandleConcurrencySupport
				.assertHandlesAreUnshared(StreamHandleConcurrencySupport.probeConcurrently(port));
		}
	}

	@Test
	void directiveRejectsWrongArgCount() {
		assertThatThrownBy(() -> {
			LispEvaluator evaluator = evaluator();
			for (var expr : LispReader.readAllFromString("(defun h (r) nil) (rontolisp:http-handler 'h 1 2 3 4)")) {
				evaluator.eval(expr);
			}
		}).isInstanceOf(LispEvalException.class).hasMessageContaining("expects 1 to 4 arguments");
	}

	@Test
	void directiveRejectsNonIntegerPort() {
		assertThatThrownBy(() -> {
			LispEvaluator evaluator = evaluator();
			for (var expr : LispReader.readAllFromString("(defun h (r) nil) (rontolisp:http-handler 'h \"x\")")) {
				evaluator.eval(expr);
			}
		}).isInstanceOf(LispEvalException.class).hasMessageContaining("expects an integer port");
	}

}
