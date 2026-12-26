package am.ik.wasm;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How deep a pass may recurse into a body does not depend on which range the body is in,
 * nor on the thread that called the pass.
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

	private static int depth(int levels) {
		return levels == 0 ? 0 : 1 + depth(levels - 1);
	}

}
