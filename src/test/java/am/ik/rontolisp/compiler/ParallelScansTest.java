package am.ik.rontolisp.compiler;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class ParallelScansTest {

	@Test
	void theAnswersAreInOrdinalOrderWhateverSize() {
		for (int size : new int[] { 1, ParallelScans.PARALLEL_FORMS - 1, ParallelScans.PARALLEL_FORMS, 100000 }) {
			ParallelScans.Task[] tasks = new ParallelScans.Task[12];
			for (int i = 0; i < tasks.length; i++) {
				int n = i;
				tasks[i] = () -> "answer-" + n;
			}
			Object[] results = ParallelScans.run(size, tasks);
			for (int i = 0; i < tasks.length; i++) {
				assertThat(results[i]).isEqualTo("answer-" + i);
			}
		}
	}

	@Test
	void theThreadsRunFromTheThresholdOn() {
		java.util.Set<String> small = java.util.concurrent.ConcurrentHashMap.newKeySet();
		java.util.Set<String> large = java.util.concurrent.ConcurrentHashMap.newKeySet();
		ParallelScans.Task[] tasks = new ParallelScans.Task[24];
		for (int i = 0; i < tasks.length; i++) {
			tasks[i] = () -> Thread.currentThread().getName();
		}
		Object[] one = ParallelScans.run(ParallelScans.PARALLEL_FORMS - 1, tasks);
		for (Object name : one) {
			small.add((String) name);
		}
		Object[] many = ParallelScans.run(ParallelScans.PARALLEL_FORMS, tasks);
		for (Object name : many) {
			large.add((String) name);
		}
		assertThat(small).containsExactly(Thread.currentThread().getName());
		if (Runtime.getRuntime().availableProcessors() > 1) {
			assertThat(large.size()).isGreaterThan(1);
		}
	}

	@Test
	void theEarliestOrdinalsFailureIsThrown() {
		ParallelScans.Task ok = () -> "ok";
		ParallelScans.Task early = () -> {
			throw new IllegalStateException("early");
		};
		ParallelScans.Task late = () -> {
			throw new IllegalArgumentException("late");
		};
		for (int size : new int[] { 1, 100000 }) {
			Throwable thrown = catchThrowable(() -> ParallelScans.run(size, ok, early, late, ok, late));
			assertThat(thrown).isInstanceOf(IllegalStateException.class).hasMessage("early");
			Throwable error = catchThrowable(() -> {
				ParallelScans.Task fails = () -> {
					throw new AssertionError("error");
				};
				ParallelScans.run(size, ok, fails, early);
			});
			assertThat(error).isInstanceOf(AssertionError.class).hasMessage("error");
		}
	}

}
