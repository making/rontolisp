package am.ik.rontolisp.runtime;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Whether a listener has a connection to accept, as the interpreter and the JVM backend
 * ask it ({@code rontolisp::%tcp-pending}, which {@code usocket:wait-for-input} polls). A
 * {@link ServerSocket} answers that only by accepting, so the question is an accept of a
 * millisecond, and the connection it takes is the next accept's: every accept, close and
 * time limit of a listener that may be asked goes through here.
 *
 * <p>
 * The class imports nothing of rontolisp, so it travels beside a compiled program that
 * asks ({@code .kb/jvm-export.md}, "What travels").
 */
public final class RontoListeners {

	/** What is known of each listener, which is its own key: it has an identity. */
	private static final Map<ServerSocket, RontoListeners> LISTENERS = new ConcurrentHashMap<>();

	/** The connection a question took and no accept has yet: at most one. */
	private final ArrayDeque<Socket> taken = new ArrayDeque<>(1);

	/** The threads waiting in an accept. */
	private int accepting;

	private RontoListeners() {
	}

	private static RontoListeners of(ServerSocket listener) {
		return LISTENERS.computeIfAbsent(listener, key -> new RontoListeners());
	}

	/**
	 * Whether an accept would answer at once: a connection has come, or the accept would
	 * fail. Not while another thread waits in an accept, whose the next connection is,
	 * and not of a closed listener.
	 * @param listener the listener
	 * @return whether an accept would not wait
	 */
	public static boolean pending(ServerSocket listener) {
		RontoListeners state = of(listener);
		if (!Thread.currentThread().isVirtual()) {
			return state.ask(listener);
		}
		// A virtual thread interrupted in an accept closes its listener (ServerSocket),
		// which a question must not: another thread asks, and the interrupt ends only the
		// wait for its answer.
		FutureTask<Boolean> asking = new FutureTask<>(() -> state.ask(listener));
		Thread.ofVirtual().start(asking);
		try {
			return asking.get();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
		catch (ExecutionException ex) {
			throw new IllegalStateException(ex.getCause());
		}
	}

	/**
	 * {@link #pending(ServerSocket)} of a stream handle, as the JVM backend asks it.
	 * @param handle the handle, or any other value
	 * @param streams the program's stream table, {@code null} before its first stream
	 * @return 1 or 0, or {@code null} for what is no open listener
	 */
	@SuppressWarnings("NullAway")
	public static Object pending(Object handle, Object[] streams) {
		if (handle instanceof Long index && streams != null && index >= 0 && index < streams.length
				&& streams[index.intValue()] instanceof ServerSocket listener) {
			return pending(listener) ? 1L : 0L;
		}
		return null;
	}

	private synchronized boolean ask(ServerSocket listener) {
		if (this.accepting > 0) {
			return false;
		}
		if (!this.taken.isEmpty()) {
			return true;
		}
		try {
			int limit = listener.getSoTimeout();
			listener.setSoTimeout(1);
			try {
				this.taken.add(listener.accept());
			}
			finally {
				listener.setSoTimeout(limit);
			}
			return true;
		}
		catch (SocketTimeoutException ex) {
			return false;
		}
		catch (IOException ex) {
			return !forgetClosed(listener);
		}
	}

	/**
	 * Whether a question took a connection that no accept has yet.
	 * @param listener the listener
	 * @return whether the next accept takes it
	 */
	public static boolean holds(ServerSocket listener) {
		RontoListeners state = LISTENERS.get(listener);
		if (state == null) {
			return false;
		}
		synchronized (state) {
			return !state.taken.isEmpty();
		}
	}

	/**
	 * {@code listener.accept()}, the connection a question took first.
	 * @param listener the listener
	 * @return the connection
	 * @throws IOException if the accept fails, passes its limit or the listener is closed
	 */
	public static Socket accept(ServerSocket listener) throws IOException {
		RontoListeners state = of(listener);
		synchronized (state) {
			Socket connection = state.taken.poll();
			if (connection != null) {
				return connection;
			}
			state.accepting++;
		}
		try {
			return listener.accept();
		}
		finally {
			synchronized (state) {
				state.accepting--;
			}
			forgetClosed(listener);
		}
	}

	/**
	 * {@code listener.setSoTimeout(millis)}, not lost under a question's own limit.
	 * @param listener the listener
	 * @param millis the accept's time limit in milliseconds, 0 for none
	 * @throws SocketException if the listener is closed
	 */
	public static void setTimeout(ServerSocket listener, int millis) throws SocketException {
		RontoListeners state = of(listener);
		synchronized (state) {
			listener.setSoTimeout(millis);
		}
	}

	/**
	 * {@code listener.close()}, the connection a question took ended as one still in the
	 * host's queue is: its peer finds it reset.
	 * @param listener the listener
	 * @throws IOException if the close fails
	 */
	public static void close(ServerSocket listener) throws IOException {
		listener.close();
		forgetClosed(listener);
	}

	// Whichever thread finds the listener closed first ends what a question took; one
	// that asks or accepts after that finds it closed as well.
	private static boolean forgetClosed(ServerSocket listener) {
		if (!listener.isClosed()) {
			return false;
		}
		RontoListeners state = LISTENERS.remove(listener);
		if (state != null) {
			synchronized (state) {
				Socket connection = state.taken.poll();
				if (connection != null) {
					try {
						connection.setSoLinger(true, 0);
						connection.close();
					}
					catch (IOException ex) {
						// the connection is gone already
					}
				}
			}
		}
		return true;
	}

}
