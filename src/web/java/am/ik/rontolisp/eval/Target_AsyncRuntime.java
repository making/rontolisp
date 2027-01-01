package am.ik.rontolisp.eval;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import am.ik.rontolisp.LispFuture;
import am.ik.rontolisp.LispThread;
import am.ik.rontolisp.LispVal;
import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link AsyncRuntime}. GraalVM Web Image has no thread
 * support (no JSPI either), so an {@code rontolisp:async-defun} body cannot progress in
 * parallel with its caller in the browser playground: the body runs synchronously to
 * completion and an already-settled future is returned. Awaiting still behaves
 * identically; only overlap between async bodies is absent (documented playground
 * limitation). {@code rontolisp:fetch} keeps its own overlap through the worker/SAB
 * broker ({@code Target_HttpSupport}), independent of this substitution.
 */
@TargetClass(AsyncRuntime.class)
final class Target_AsyncRuntime {


	@Substitute
	static LispFuture run(Function<LispFuture, LispVal> body, Consumer<Thread> starting) {
		java.util.concurrent.CompletableFuture<LispVal> result = new java.util.concurrent.CompletableFuture<>();
		LispFuture future = LispFuture.of(result);
		// Run to its end before returning: the future is known settled.
		future.markKnownSettled();
		try {
			result.complete(body.apply(future));
		}
		catch (RuntimeException ex) {
			if (LispEvaluator.isControlTransfer(ex)) {
				throw ex;
			}
			result.completeExceptionally(ex);
		}
		return future;
	}

	@Substitute
	static void releaseHandoffIfPending() {
	}

	@Substitute
	static LispThread spawnThread(Supplier<LispVal> body, LispVal name, Consumer<Thread> starting, long stackBytes) {
		// no threads in the browser worker: the body runs synchronously to completion
		// and an already-settled handle is returned (the async-run precedent above).
		// No thread starts, so STARTING is told none.
		java.util.concurrent.CompletableFuture<LispVal> result = new java.util.concurrent.CompletableFuture<>();
		try {
			result.complete(body.get());
		}
		catch (RuntimeException ex) {
			result.completeExceptionally(ex);
		}
		return new LispThread(Thread.currentThread(), result, name);
	}

	@Substitute
	static LispThread spawnVirtualThread(Supplier<LispVal> body, LispVal name, Consumer<Thread> starting) {
		return spawnThread(body, name, starting, 0L);
	}

	@Substitute
	static <T> T join(java.util.concurrent.CompletableFuture<T> future) {
		// One thread: a future not settled now never will be, but a fetch's, which
		// waits for the browser's reply inside its own join (BrowserFuture).
		if (!future.isDone() && !(future instanceof BrowserFuture)) {
			throw new LispEvalException("this wait would never end -- the browser playground runs one thread, "
					+ "so nothing runs while it waits and nothing can settle what it waits for");
		}
		return future.join();
	}

	@Substitute
	static LispFuture timer(long millis) {
		// no timer thread in the browser worker: the delay degenerates to zero
		return LispFuture.settled(am.ik.rontolisp.LispNil.INSTANCE);
	}

}
