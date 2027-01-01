package am.ik.rontolisp.eval;

import java.io.Closeable;
import java.net.ServerSocket;
import java.net.Socket;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import org.jspecify.annotations.Nullable;

/**
 * Web Image substitution for {@link SocketSupport}. The browser playground compiles the
 * interpreter to WebAssembly with GraalVM Web Image, where {@code java.net.Socket} cannot
 * be compiled (the browser sandbox provides no host TCP sockets). Every operation signals
 * an error; unlike {@code rontolisp:fetch} (which the browser can route through its own
 * {@code fetch}), raw TCP has no browser equivalent. It is compiled only under the
 * {@code web} Maven profile (it lives in {@code src/web/java}); the JVM and regular
 * native-image builds use the real {@link SocketSupport}.
 */
@TargetClass(SocketSupport.class)
final class Target_SocketSupport {

	// No fields here: every member of a @TargetClass substitution must carry
	// @Delete/@Alias/@Inject, so the shared message is inlined at each use.

	@Substitute
	static void interrupt(Thread thread) {
		thread.interrupt();
	}

	@Substitute
	static Socket connect(String host, int port) {
		throw new LispEvalException("tcp-connect: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static Socket open(@Nullable String host, int port) {
		throw new LispEvalException("%tcp-socket: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void connect(Socket socket, String host, int port, int millis) {
		throw new LispEvalException("tcp-connect: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void shutdown(Socket socket, boolean output) {
		throw new LispEvalException("%tcp-shutdown: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void option(Socket socket, int option, int value) {
		throw new LispEvalException("%tcp-option: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static Object lookup(String name) {
		return "no name is looked up in the browser playground";
	}

	@Substitute
	static @Nullable String nameOf(byte[] octets) {
		return null;
	}

	@Substitute
	static Object local() {
		return "the browser playground has no host name";
	}

	@Substitute
	static Socket connectTls(String host, int port, boolean insecure) {
		throw new LispEvalException("tls-connect: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static Socket upgradeTls(Socket socket, String host, boolean insecure) {
		throw new LispEvalException("tls-upgrade: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static ServerSocket listen(int port, String host) {
		throw new LispEvalException("tcp-listen: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static ServerSocket listenTls(String keyStorePath, String password, int port, String host) {
		throw new LispEvalException("tls-listen: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static ServerSocket listenTlsPem(String certPath, String keyPath, int port, String host) {
		throw new LispEvalException("tls-listen-pem: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static ServerSocket listenTlsP12(String base64KeyStore, String password, int port, String host) {
		throw new LispEvalException("tls-listen-pem: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static Socket accept(ServerSocket listener) {
		throw new LispEvalException("tcp-accept: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static boolean pending(ServerSocket listener) {
		return false;
	}

	@Substitute
	static void setTimeout(Socket socket, int milliseconds) {
		throw new LispEvalException("tcp-set-timeout: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void setTimeout(ServerSocket listener, int milliseconds) {
		throw new LispEvalException("tcp-set-timeout: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static long localPort(Closeable entry) {
		return -1;
	}

	@Substitute
	static @Nullable String localAddress(Closeable entry) {
		return null;
	}

	@Substitute
	static @Nullable String peerAddress(Closeable entry) {
		return null;
	}

	@Substitute
	static long peerPort(Closeable entry) {
		return -1;
	}

	@Substitute
	static String readLine(Socket socket) {
		throw new LispEvalException("read-line: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void writeLine(Socket socket, String line) {
		throw new LispEvalException("write-line: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void writeString(Socket socket, String text) {
		throw new LispEvalException("write-string: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static int readChar(Socket socket) {
		throw new LispEvalException("read-char: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static int readByte(Socket socket) {
		throw new LispEvalException("read-byte: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static int readSome(Socket socket, byte[] octets, int start, int end, boolean wait) {
		throw new LispEvalException("read-sequence: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static int readFully(Socket socket, byte[] octets, int start, int end) {
		throw new LispEvalException("read-sequence: TCP sockets are not supported in the browser playground");
	}

	@Substitute
	static void writeByte(Socket socket, int value) {
		throw new LispEvalException("write-byte: TCP sockets are not supported in the browser playground");
	}

}
