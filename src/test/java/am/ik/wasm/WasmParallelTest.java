package am.ik.wasm;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How deep a pass may recurse into a body does not depend on which range the body is in,
 * nor on the thread that called the pass; and a long body does not keep the ones behind
 * it waiting.
 */
class WasmParallelTest {

	@Test
	void everyRangeHasTheStackOfTheCompile() throws Exception {
		int[] deep = new int[2];
		AtomicReference<Throwable> thrown = new AtomicReference<>();
		Thread caller = new Thread(null, () -> WasmParallel.forEach(2, 2, i -> deep[i] = depth(20_000)), "small",
				256 << 10);
		caller.setUncaughtExceptionHandler((thread, ex) -> thrown.set(ex));

		caller.start();
		caller.join();

		assertThat(thrown.get()).isNull();
		assertThat(deep).containsExactly(20_000, 20_000);
	}

	@Test
	void aThreadThatIsDoneTakesTheItemsBehindALongOne() {
		CountDownLatch others = new CountDownLatch(990);
		boolean[] waited = new boolean[1];

		// The first item ends behind the others, all but the few its thread took with it.
		WasmParallel.forEach(1000, 2, i -> {
			if (i == 0) {
				waited[0] = done(others);
			}
			else {
				others.countDown();
			}
		});

		assertThat(waited[0]).isTrue();
	}

	private static boolean done(CountDownLatch latch) {
		try {
			return latch.await(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static int depth(int levels) {
		return levels == 0 ? 0 : 1 + depth(levels - 1);
	}

}
