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
	void theThreadsRunFromTheThresholdOn() throws Exception {
		java.util.Set<String> small = java.util.concurrent.ConcurrentHashMap.newKeySet();
		java.util.Set<String> large = java.util.concurrent.ConcurrentHashMap.newKeySet();
		ParallelScans.Task[] simple = new ParallelScans.Task[24];
		for (int i = 0; i < simple.length; i++) {
			simple[i] = () -> Thread.currentThread().getName();
		}
		Object[] one = ParallelScans.run(ParallelScans.PARALLEL_FORMS - 1, simple);
		for (Object name : one) {
			small.add((String) name);
		}
		// a scan does not finish before a second thread took one: the main thread alone
		// would drain trivial scans before any worker starts
		int processors = Runtime.getRuntime().availableProcessors();
		java.util.concurrent.CountDownLatch two = new java.util.concurrent.CountDownLatch(2);
		ParallelScans.Task[] waiting = new ParallelScans.Task[24];
		for (int i = 0; i < waiting.length; i++) {
			waiting[i] = () -> {
				if (processors > 1) {
					two.countDown();
					two.await(5, java.util.concurrent.TimeUnit.SECONDS);
				}
				return Thread.currentThread().getName();
			};
		}
		Object[] many = ParallelScans.run(ParallelScans.PARALLEL_FORMS, waiting);
		for (Object name : many) {
			large.add((String) name);
		}
		assertThat(small).containsExactly(Thread.currentThread().getName());
		if (processors > 1) {
			assertThat(large.size()).isGreaterThan(1);
		}
		// questions asked ahead of where they are read: none below the threshold, each
		// once from it on, one that reads another's answer too
		AtomicInteger asked = new AtomicInteger();
		ParallelScans.Asked<Integer> first = new ParallelScans.Asked<>(asked::incrementAndGet);
		ParallelScans.Asked<Integer> second = new ParallelScans.Asked<>(() -> first.get() + asked.incrementAndGet());
		ParallelScans.ahead(ParallelScans.PARALLEL_FORMS - 1, java.util.List.of(first, second));
		assertThat(asked).hasValue(0);
		ParallelScans.ahead(ParallelScans.PARALLEL_FORMS, java.util.List.of(first, second));
		assertThat(asked).hasValue(processors > 1 ? 2 : 0);
		assertThat(second.get()).isEqualTo(3);
		assertThat(first.get()).isEqualTo(1);
		assertThat(asked).hasValue(2);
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
		// questions asked together: the first in order that says yes or fails decides,
		// as asking one after another does
		ParallelScans.Question no = () -> false;
		ParallelScans.Question yes = () -> true;
		ParallelScans.Question fails = () -> {
			throw new IllegalStateException("asked");
		};
		for (int size : new int[] { 1, 100000 }) {
			assertThat(ParallelScans.anyYes(size, no, no, no)).isFalse();
			assertThat(ParallelScans.anyYes(size, no, yes, fails, no)).isTrue();
			assertThat(catchThrowable(() -> ParallelScans.anyYes(size, no, fails, yes)))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("asked");
		}
		// a fact any one form shows, asked of runs of the forms: the first run in order
		// that says yes or fails decides, as asking the whole list does
		for (int size : new int[] { 10, 100000 }) {
			java.util.List<Integer> forms = java.util.stream.IntStream.range(0, size).boxed().toList();
			assertThat(ParallelScans.any(forms, run -> run.contains(size - 1))).isTrue();
			assertThat(ParallelScans.any(forms, run -> run.contains(-1))).isFalse();
			assertThat(ParallelScans.any(forms, run -> {
				for (int form : run) {
					if (form == size - 1) {
						throw new IllegalStateException("late");
					}
					if (form == 0) {
						return true;
					}
				}
				return false;
			})).isTrue();
			Throwable failed = catchThrowable(() -> ParallelScans.any(forms, run -> {
				for (int form : run) {
					if (form == 0) {
						throw new IllegalStateException("early");
					}
					if (form == size - 1) {
						return true;
					}
				}
				return false;
			}));
			assertThat(failed).isInstanceOf(IllegalStateException.class).hasMessage("early");
		}
		// a question that fails ahead of where it is read fails there
		ParallelScans.Asked<Integer> refused = new ParallelScans.Asked<>(() -> {
			throw new IllegalStateException("read");
		});
		ParallelScans.ahead(100000, java.util.List.of(refused));
		assertThat(catchThrowable(refused::get)).isInstanceOf(IllegalStateException.class).hasMessage("read");
	}

}
