package am.ik.rontolisp;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a served response body, and a chunk given to Clack's streaming writer, come to on
 * every transport ({@code .kb/http-server.md}, "Response contract"): octets are sent as
 * they are, whatever vector holds them -- the packed one, one with a fill pointer, an
 * adjustable, a displaced one, each a general array --, and as they were when they were
 * handed over, a buffer the handler fills anew between two chunks; a value of any other
 * type is refused, in the same words. A client reads the raw octets: text would pass on
 * the double encoding of every one from 0x80 up.
 */
public final class ServedOctetBodyFixture {

	/**
	 * The program but for its {@code http-handler} directive, whose handler is
	 * {@code serve-octets}, which answers nil for a path that is none of {@link #PATHS}.
	 * {@code /written} writes its chunks as octets alone and {@code /refused} as strings,
	 * since a transport that keeps them refuses a mix.
	 */
	public static final String PROGRAM = """
			(defun octet-body (kind)
			  (let ((octets (make-array 3 :element-type '(unsigned-byte 8) :initial-contents '(255 254 65))))
			    (cond ((string= kind "/packed") octets)
			          ((string= kind "/pushed")
			           (let ((v (make-array 1 :element-type '(unsigned-byte 8) :fill-pointer 0 :adjustable t)))
			             (dotimes (i 3) (vector-push-extend (aref octets i) v))
			             v))
			          ((string= kind "/adjustable")
			           (make-array 3 :element-type '(unsigned-byte 8) :adjustable t :initial-contents octets))
			          ((string= kind "/displaced")
			           (make-array 2 :element-type '(unsigned-byte 8) :displaced-to octets :displaced-index-offset 1))
			          ((string= kind "/general") (vector 255 254 65))
			          ((string= kind "/wide")
			           (make-array 3 :element-type '(unsigned-byte 16) :initial-contents octets))
			          ((string= kind "/strings") (list "a" "b"))
			          ((string= kind "/number") 42)
			          ((string= kind "/text")
			           (make-array 2 :element-type 'character :fill-pointer 2 :initial-contents "ab"))
			          (t nil))))
			(defun serve-octets (env)
			  (let ((path (getf env :path-info)))
			    (cond ((string= path "/written")
			           (lambda (responder)
			             (let ((writer (funcall responder (list 200 nil)))
			                   (buffer (make-array 2 :element-type '(unsigned-byte 8))))
			               (dolist (kind '("/packed" "/pushed" "/adjustable" "/displaced"))
			                 (funcall writer (octet-body kind)))
			               (dolist (octet '(1 2))
			                 (fill buffer octet)
			                 (funcall writer buffer)))))
			          ((string= path "/refused")
			           (lambda (responder)
			             (let ((writer (funcall responder (list 200 nil)))
			                   (buffer (make-string 2 :initial-element #\\-)))
			               (dolist (letter '(#\\a #\\b))
			                 (fill buffer letter)
			                 (funcall writer buffer))
			               (dolist (kind '("/general" "/wide" "/strings" "/number"))
			                 (handler-case (funcall writer (octet-body kind))
			                   (error (e) (funcall writer (format nil "~%~a ~a" kind e))))))))
			          (t (let ((body (octet-body path)))
			               (if body (list 200 nil body) nil))))))
			""";

	/**
	 * {@link #PROGRAM} for the interpreter and the JVM, where a program can make a stream
	 * and answer it as the body -- a compile error on WASM --: its handler is
	 * {@code serve-streams}.
	 */
	public static final String STREAMS_PROGRAM = PROGRAM + """
			(defun serve-streams (env)
			  (let ((kinds (cdr (assoc (getf env :path-info)
			                           '(("/streamed" "/packed" "/pushed" "/displaced") ("/streamed-text" "/text")
			                             ("/streamed-mix" "/packed" "/text") ("/streamed-general" "/packed" "/general"))
			                           :test #'equal))))
			    (if (null kinds)
			        (serve-octets env)
			        (let ((body (rontolisp:make-stream)))
			          (dolist (kind kinds) (rontolisp:stream-write body (octet-body kind)))
			          (rontolisp:stream-close body)
			          (list 200 nil body)))))
			""";

	/** The paths a client asks. */
	public static final List<String> PATHS = List.of("/packed", "/pushed", "/adjustable", "/displaced", "/general",
			"/wide", "/number", "/written", "/refused");

	/** What it is answered: a line for each path, the status and the body in hex. */
	public static final String ANSWERS = """
			/packed 200 fffe41
			/pushed 200 fffe41
			/adjustable 200 fffe41
			/displaced 200 fe41
			/general 500 %1$s
			/wide 500 %1$s
			/number 500 %1$s
			/written 200 fffe41fffe41fffe41fe4101010202
			/refused 200 %2$s""".formatted(hex("Internal Server Error"), hex("""
			aabb
			/general http-handler: unsupported response body type
			/wide http-handler: unsupported response body type
			/strings http-handler: unsupported response body type
			/number http-handler: unsupported response body type"""));

	private static final List<String> STREAMS_PATHS = List.of("/streamed", "/streamed-text", "/streamed-mix",
			"/streamed-general");

	private static final String STREAMS_ANSWERS = """
			/streamed 200 fffe41fffe41fe41
			/streamed-text 200 %2$s
			/streamed-mix 500 %1$s
			/streamed-general 500 %1$s""".formatted(hex("Internal Server Error"), hex("ab"));

	private ServedOctetBodyFixture() {
	}

	/**
	 * Asks every path of {@link #PROGRAM} served on a port of this machine.
	 * @param port the port
	 */
	public static void assertServed(int port) throws Exception {
		assertAnswers(ask(port, PATHS));
	}

	/**
	 * Asks every path of {@link #STREAMS_PROGRAM} served on a port of this machine.
	 * @param port the port
	 */
	public static void assertStreamsServed(int port) throws Exception {
		assertServed(port);
		assertThat(readable(ask(port, STREAMS_PATHS))).isEqualTo(readable(STREAMS_ANSWERS));
	}

	private static String ask(int port, List<String> paths) throws Exception {
		List<String> answers = new ArrayList<>();
		try (HttpClient client = HttpClient.newHttpClient()) {
			for (String path : paths) {
				HttpResponse<byte[]> response = client.send(
						HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
						HttpResponse.BodyHandlers.ofByteArray());
				answers.add(path + " " + response.statusCode() + " " + HexFormat.of().formatHex(response.body()));
			}
		}
		return String.join("\n", answers);
	}

	/**
	 * Asserts what a client was answered.
	 * @param answers a line for each path, as {@link #ANSWERS} has them
	 */
	public static void assertAnswers(String answers) {
		assertThat(readable(answers)).isEqualTo(readable(ANSWERS));
	}

	private static String hex(String text) {
		return HexFormat.of().formatHex(text.getBytes(StandardCharsets.UTF_8));
	}

	// The bodies that are text as the text, for a failure's message.
	private static String readable(String answers) {
		return answers.lines().map(line -> {
			String[] parts = line.split(" ", 3);
			if (parts.length < 3 || !parts[2].matches("([0-9a-f]{2})+")) {
				return line;
			}
			byte[] octets = HexFormat.of().parseHex(parts[2]);
			for (byte octet : octets) {
				if (octet != '\n' && (octet < ' ' || octet == 127)) {
					return line;
				}
			}
			return parts[0] + " " + parts[1] + " " + new String(octets, StandardCharsets.US_ASCII);
		}).collect(Collectors.joining("\n"));
	}

}
