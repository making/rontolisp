package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Runs a group of independent read-only scans on several threads.
 * <p>
 * Every scan is given by its ordinal and writes only its own result slot; the caller
 * takes the results in ordinal order, and the earliest ordinal's failure is rethrown, so
 * the answer is what one thread gives whatever threads and order ran the scans. Where
 * threads cannot be made (a Web Image without them), the calling thread runs the rest
 * itself with the same answer.
 */
public final class ParallelScans {

	/** The most threads a group uses. */
	private static final int MAX_THREADS = 8;

	/**
	 * The threads' stacks: the compile's own depth ceiling (`.kb/interpreter-stack.md`).
	 */
	private static final long STACK_BYTES = 16L << 20;

	private ParallelScans() {
	}

	/**
	 * One scan of the group.
	 */
	@FunctionalInterface
	public interface Task {

		/**
		 * @return the scan's answer
		 */
		Object run() throws Exception;

	}

	/** Programs below this many top-level forms run the scans on one thread. */
	public static final int PARALLEL_FORMS = 512;

	/**
	 * Runs the scans, each on whatever thread takes its ordinal.
	 * @param size the program's size in top-level forms: below {@link #PARALLEL_FORMS}
	 * the threads do not pay and the calling thread runs all
	 * @param tasks the scans, in their order
	 * @return each scan's answer, in ordinal order
	 */
	public static Object[] run(int size, Task... tasks) {
		Object[] results = new Object[tasks.length];
		if (tasks.length == 0) {
			return results;
		}
		int threads = Math.min(tasks.length, Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors()));
		if (threads <= 1 || size < PARALLEL_FORMS) {
			for (int i = 0; i < tasks.length; i++) {
				try {
					results[i] = tasks[i].run();
				}
				catch (Throwable ex) {
					throw rethrow(ex);
				}
			}
			return results;
		}
		Throwable[] thrown = new Throwable[tasks.length];
		AtomicInteger next = new AtomicInteger();
		Thread[] workers = new Thread[threads - 1];
		int started = 0;
		try {
			for (int k = 0; k < workers.length; k++) {
				workers[k] = new Thread(null, () -> drain(tasks, results, thrown, next), "rontolisp-scan-" + k,
						STACK_BYTES);
				workers[k].start();
				started++;
			}
		}
		catch (Throwable ex) {
			// no threads here: the rest runs on this thread, the started ones finish
			// theirs
		}
		drain(tasks, results, thrown, next);
		boolean interrupted = false;
		for (int k = 0; k < started; k++) {
			while (true) {
				try {
					workers[k].join();
					break;
				}
				catch (InterruptedException ex) {
					interrupted = true;
				}
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
		// The earliest ordinal's failure first, as one thread would have thrown it.
		for (Throwable ex : thrown) {
			if (ex instanceof Error error) {
				throw error;
			}
			if (ex instanceof RuntimeException runtime) {
				throw runtime;
			}
			if (ex != null) {
				throw new IllegalStateException(ex);
			}
		}
		return results;
	}

	/** The runs of forms a thread of {@link #any} takes, so that long forms spread. */
	private static final int RUNS_A_THREAD = 4;

	/** A question that failed, kept in its place among the answers. */
	private record Failed(Throwable thrown) {
	}

	/** The answer of a question not asked: one in front of it said yes. */
	private static final Object NOT_ASKED = new Object();

	/**
	 * A question a scan answers.
	 */
	@FunctionalInterface
	public interface Question {

		/**
		 * @return the scan's answer
		 */
		boolean ask() throws Exception;

	}

	/**
	 * Whether one of the questions is answered yes, as asking them one after another
	 * until one says yes answers: the first in their order that says yes, or fails,
	 * decides. Where the threads pay they are asked together, each on whatever thread
	 * takes it, and one behind a yes may not be asked at all; so each reads the program
	 * alone and writes nothing another reads.
	 * @param size the program's size in top-level forms: below {@link #PARALLEL_FORMS}
	 * the calling thread asks them in their order
	 * @param questions the questions, in their order
	 * @return whether one says yes
	 */
	public static boolean anyYes(int size, Question... questions) {
		int threads = Math.min(questions.length, Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors()));
		if (threads <= 1 || size < PARALLEL_FORMS) {
			for (Question question : questions) {
				try {
					if (question.ask()) {
						return true;
					}
				}
				catch (Throwable ex) {
					throw rethrow(ex);
				}
			}
			return false;
		}
		// the first question that said yes so far: one behind it decides nothing
		AtomicInteger yes = new AtomicInteger(Integer.MAX_VALUE);
		Task[] tasks = new Task[questions.length];
		for (int k = 0; k < questions.length; k++) {
			int ordinal = k;
			tasks[k] = () -> {
				if (yes.get() < ordinal) {
					return NOT_ASKED;
				}
				try {
					boolean answer = questions[ordinal].ask();
					if (answer) {
						yes.accumulateAndGet(ordinal, Math::min);
					}
					return answer;
				}
				catch (Throwable ex) {
					return new Failed(ex);
				}
			};
		}
		for (Object answer : run(size, tasks)) {
			if (answer instanceof Failed failed) {
				throw rethrow(failed.thrown());
			}
			if (Boolean.TRUE.equals(answer)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether some form of a list shows a fact any one form shows by itself, as asking
	 * the whole list answers: the fact is asked of runs of the forms, the first run on
	 * the calling thread -- a fact shown is mostly shown early -- and the rest as
	 * {@link #anyYes} asks questions. A list below {@link #PARALLEL_FORMS} forms is asked
	 * whole.
	 * @param forms the forms
	 * @param fact whether some form of a list shows it: true of a list exactly where it
	 * is true of one of its forms alone, and reading nothing it or another thread writes
	 * @param <T> the forms' type
	 * @return whether some form shows it
	 */
	public static <T> boolean any(List<T> forms, Predicate<List<T>> fact) {
		int size = forms.size();
		int threads = Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors());
		if (threads <= 1 || size < PARALLEL_FORMS) {
			return fact.test(forms);
		}
		int runs = threads * RUNS_A_THREAD;
		if (fact.test(forms.subList(0, size / runs))) {
			return true;
		}
		Question[] questions = new Question[runs - 1];
		for (int k = 1; k < runs; k++) {
			List<T> run = forms.subList((int) ((long) k * size / runs), (int) ((long) (k + 1) * size / runs));
			questions[k - 1] = () -> fact.test(run);
		}
		return anyYes(size, questions);
	}

	private static void drain(Task[] tasks, Object[] results, Throwable[] thrown, AtomicInteger next) {
		while (true) {
			int i = next.getAndIncrement();
			if (i >= tasks.length) {
				return;
			}
			try {
				results[i] = tasks[i].run();
			}
			catch (Throwable ex) {
				thrown[i] = ex;
			}
		}
	}

	private static RuntimeException rethrow(Throwable ex) {
		if (ex instanceof Error error) {
			throw error;
		}
		if (ex instanceof RuntimeException runtime) {
			return runtime;
		}
		return new IllegalStateException(ex);
	}

}
