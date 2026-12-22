package am.ik.rontolisp.maven;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

/**
 * A {@code wasm} execution's compile started before its turn, on a thread of its own,
 * while the execution right before it in the build compiles: a component and a Cloudflare
 * Worker of one project then take the time of the longer compile where they took the sum,
 * and the memory of both.
 * <p>
 * Maven runs a project's executions one after the other, so the earlier execution starts
 * the compile ({@link #start}) and the later one takes it where Maven reaches it
 * ({@link #take}): it waits for it ({@link #await}) and says, as its own, what the
 * compile said meanwhile ({@link #log}) and what came of it. The output is what the
 * execution compiles at its turn, byte for byte: a compile shares nothing with another
 * but the files both read.
 * <p>
 * A compile is one execution's in one build. One whose build ended before its execution
 * was reached -- the build failed, in a JVM that outlives it -- is still taken by the
 * next execution of the same key, which waits for it and compiles as if none was started
 * ({@link #of} tells): no two compiles write one output at once.
 */
final class CompileAhead {

	/** The compiles started and not taken yet, by execution. */
	private static final Map<String, CompileAhead> STARTED = new ConcurrentHashMap<>();

	private final WeakReference<Object> build;

	private final String identity;

	private final WasmProgram program;

	private final BufferedLog log;

	private final Thread thread;

	private volatile boolean compiled;

	private volatile @Nullable Throwable failure;

	private CompileAhead(String name, Object build, String identity, WasmProgram program, BufferedLog log,
			Runnable after) {
		this.build = new WeakReference<>(build);
		this.identity = identity;
		this.program = program;
		this.log = log;
		this.thread = new Thread(() -> {
			try {
				this.compiled = program.compile();
			}
			catch (Throwable ex) {
				this.failure = ex;
			}
			finally {
				after.run();
			}
		}, name);
		// a build that ends before the execution is reached does not wait for it
		this.thread.setDaemon(true);
		this.thread.setContextClassLoader(Thread.currentThread().getContextClassLoader());
	}

	/**
	 * Starts an execution's compile on a thread of its own, unless one of the same
	 * execution is still there.
	 * @param name the thread's name
	 * @param key the execution, the same for {@link #take}: its project and its id
	 * @param build what is one object for a build and another for the next
	 * @param identity what the execution compiles and how, as text
	 * @param program the compile
	 * @param log what preparing the compile said, and where the compile says the rest
	 * @param after run on the compile's thread when it has ended
	 * @return whether it started
	 */
	static boolean start(String name, String key, Object build, String identity, WasmProgram program, BufferedLog log,
			Runnable after) {
		CompileAhead ahead = new CompileAhead(name, build, identity, program, log, after);
		if (STARTED.putIfAbsent(key, ahead) != null) {
			return false;
		}
		ahead.thread.start();
		return true;
	}

	/**
	 * The compile started for an execution, which is then no longer there to take.
	 * @param key the execution
	 * @return the compile, or {@code null} where none was started
	 */
	static @Nullable CompileAhead take(String key) {
		return STARTED.remove(key);
	}

	/**
	 * Whether this is the compile of an execution as a build has it.
	 * @param build the build
	 * @param identity what the execution compiles and how
	 * @return whether the compile was started in that build for the same output, sources
	 * and flags
	 */
	boolean of(Object build, String identity) {
		return this.build.get() == build && this.identity.equals(identity);
	}

	/**
	 * Waits for the compile to end.
	 * @return whether it compiled ({@code false}: the output was up to date)
	 * @throws IOException what the compile threw, or that the wait was interrupted
	 * @throws RuntimeException what the compile threw
	 */
	boolean await() throws IOException {
		ended();
		Throwable thrown = this.failure;
		if (thrown instanceof IOException io) {
			throw io;
		}
		if (thrown instanceof RuntimeException runtime) {
			throw runtime;
		}
		if (thrown instanceof Error error) {
			throw error;
		}
		return this.compiled;
	}

	/**
	 * Waits for the compile to end, whatever came of it.
	 * @throws InterruptedIOException if the wait was interrupted
	 */
	void ended() throws InterruptedIOException {
		try {
			this.thread.join();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException("interrupted while " + this.thread.getName() + " compiles");
		}
	}

	/**
	 * @return the compile, for what it left beside its output
	 */
	WasmProgram program() {
		return this.program;
	}

	/**
	 * @return what preparing the compile and the compile said
	 */
	BufferedLog log() {
		return this.log;
	}

}
