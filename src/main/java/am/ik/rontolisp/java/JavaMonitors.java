package am.ik.rontolisp.java;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

import static am.ik.rontolisp.java.JavaForms.list;
import static am.ik.rontolisp.java.JavaForms.progn;
import static am.ik.rontolisp.java.JavaForms.runtime;
import static am.ik.rontolisp.java.JavaResumable.assigns;
import static am.ik.rontolisp.java.JavaResumable.elements;
import static am.ik.rontolisp.java.JavaResumable.functionNamed;
import static am.ik.rontolisp.java.JavaResumable.head;
import static am.ik.rontolisp.java.JavaResumable.is;
import static am.ik.rontolisp.java.JavaResumable.lambdaOf;
import static am.ik.rontolisp.java.JavaResumable.names;
import static am.ik.rontolisp.java.JavaResumable.same;
import static am.ik.rontolisp.java.JavaResumable.unwrap;

/**
 * The monitors a program enters where the target has one stack ({@code
 * .kb/java-frontend.md}, "Threads"). Its threads take turns where one waits, so a monitor
 * is found held only by a thread waiting inside a region of it: every other entry finds
 * nobody and stops nobody, and what is left of such a region is its body.
 *
 * <p>
 * One thing else tells an entered monitor from one that is not: {@code wait},
 * {@code notify}, {@code notifyAll} and {@code Thread.holdsLock} ask whether the thread
 * holds an object's. Where every such question of the program is asked inside a region of
 * the object it asks for -- in the function asking, or in each function that hands it the
 * object -- the answer is known where the program is lowered, and no region is entered
 * for it. Where one is not, the question is answered where the program runs, and of the
 * regions whose body may reach a question those are entered that it may find: the ones it
 * would have been answered by, and the ones of a lock that may be the object.
 *
 * <p>
 * A region that may find another thread's hold but is never found held itself -- no
 * thread waits inside it and nothing asks there -- passes its monitor: it waits until no
 * other thread holds it, and what is left is its body.
 */
public final class JavaMonitors {

	private static final String ENTER = runtime("monitor-enter").name();

	/** The wait for whoever holds a monitor, the monitor not entered. */
	private static final String PASS = runtime("monitor-pass").name();

	private static final String HELD = runtime("monitor-held").name();

	private static final String OWNED = runtime("monitor-owned").name();

	/**
	 * What runs a thread to its end above another, where each runs so
	 * ({@code --optimize=closed}).
	 */
	private static final String RUN_ABOVE = runtime("thread-run-above").name();

	/**
	 * The calls that run no thread above one inside a region: those of {@link #RUN_ABOVE}
	 * with no thread below -- the end of {@code main}, a request whose handler returned,
	 * the host's event that has the threads go on -- and the wait of
	 * {@code ReentrantLock.lock()} for a thread holding the lock, which could only be
	 * below: it ends the program.
	 */
	private static final Map<String, Set<String>> UNDER_NONE = Map.of(runtime("thread-finish").name(),
			Set.of(RUN_ABOVE), runtime("http-request").name(), Set.of(RUN_ABOVE), runtime("thread-pump").name(),
			Set.of(RUN_ABOVE), JavaResumable.REENTRANT_LOCK, Set.of("Thread.await(Object,long)"));

	/**
	 * What ends the program where it cannot go on: an entry of a monitor another thread
	 * holds.
	 */
	private static final String REFUSED = runtime("refused").name();

	private static final String FUNCALL = "FUNCALL";

	/**
	 * A function being walked.
	 *
	 * @param name its name, {@code null} for a lambda, whose callers are not known
	 * @param parameters its parameters
	 * @param body its body
	 */
	private record Walked(@Nullable String name, List<String> parameters, List<LispVal> body) {
	}

	private static final BitSet NONE = new BitSet();

	private final JavaResumable.Facts facts;

	/**
	 * The functions asking for the monitor of a parameter outside every region of it, by
	 * name, to those parameters.
	 */
	private final Map<String, BitSet> asking = new HashMap<>();

	/** Whether a walk of the forms added to {@link #asking}. */
	private boolean changed;

	/** The entries, to the bodies they are entered for. */
	private final Map<LispVal, LispVal> entries = new IdentityHashMap<>();

	/** The entries that answer a question. */
	private final Set<LispVal> answering = Collections.newSetFromMap(new IdentityHashMap<>());

	/** What is known of each object asked for where no region answers. */
	private final List<JavaResumable.@Nullable Lock> unanswered = new ArrayList<>();

	private Walked current = new Walked(null, List.of(), List.of());

	/** The regions around the form walked, the innermost first. */
	private Deque<LispVal[]> around = new ArrayDeque<>();

	private JavaMonitors(JavaResumable.Facts facts) {
		this.facts = facts;
	}

	/**
	 * Answers what a program asks of who holds a monitor, where a region around every
	 * question does; else tells the facts which entries the questions may find.
	 * @param forms the lowered program
	 * @param facts what the lowering knows of its forms
	 * @return the program
	 */
	static List<LispVal> answered(List<LispVal> forms, JavaResumable.Facts facts) {
		JavaMonitors monitors = new JavaMonitors(facts);
		if (monitors.asked(forms)) {
			return replaced(forms, form -> is(form, HELD) ? JavaForms.T : null);
		}
		Calls calls = new Calls(form -> false, Map.of());
		forms.forEach(calls::add);
		Predicate<LispVal> asking = calls.reaching(Set.of(HELD));
		monitors.entries.forEach((entry, body) -> {
			JavaResumable.Lock lock = facts.locks.get(entry);
			if (monitors.answering.contains(entry)
					|| monitors.unanswered.stream().anyMatch(asked -> JavaResumable.Lock.mayBe(asked, lock))
							&& asking.test(body)) {
				facts.asked.add(entry);
			}
		});
		return forms;
	}

	/**
	 * What the functions of a program call, by the names they spell: a function spelled
	 * anywhere but as an operator, or called in a lambda, is a value, and a call of a
	 * function not named may be one of every value.
	 */
	private static final class Calls {

		/** What defines a function, its name first. */
		private static final Set<String> DEFINERS = Set.of("DEFUN", JavaResumable.ASYNC_DEFUN, "DEFMETHOD",
				"DEFGENERIC");

		/** The functions, to those calling them; {@code FUNCALL} for one not named. */
		private final Map<String, List<String>> callers = new HashMap<>();

		private final Set<String> values = new HashSet<>();

		/** Whether a built-in in a form calls a function the form does not spell. */
		private final Predicate<LispVal> computed;

		/** The calls of a function that count as none, by its name. */
		private final Map<String, Set<String>> uncounted;

		Calls(Predicate<LispVal> computed, Map<String, Set<String>> uncounted) {
			this.computed = computed;
			this.uncounted = uncounted;
		}

		/**
		 * Takes in a form of the program.
		 * @param form the form
		 * @return what it calls or makes a value of
		 */
		Set<String> add(LispVal form) {
			String function = defined(form);
			Set<String> named = new HashSet<>();
			List<LispVal> parts = function != null ? elements(form) : List.of(form);
			for (LispVal part : parts.subList(function != null ? 2 : 0, parts.size())) {
				named.addAll(called(part, this.values));
			}
			if (function != null) {
				named.removeAll(this.uncounted.getOrDefault(function, Set.of()));
				named.forEach(callee -> this.callers.computeIfAbsent(callee, key -> new ArrayList<>()).add(function));
			}
			return named;
		}

		/** The function a top-level form defines, by the name a call of it spells. */
		private static @Nullable String defined(LispVal form) {
			if (!DEFINERS.contains(String.valueOf(head(form)))) {
				return null;
			}
			LispVal name = elements(form).get(1);
			return name instanceof LispSymbol symbol ? symbol.name()
					: elements(name).get(1) instanceof LispSymbol place ? place.name() : null;
		}

		/** Whether what runs in a form may reach one of some functions. */
		Predicate<LispVal> reaching(Set<String> functions) {
			Set<String> reaching = new HashSet<>();
			Deque<String> found = new ArrayDeque<>(functions);
			while (!found.isEmpty()) {
				String function = found.remove();
				if (reaching.add(function)) {
					found.addAll(this.callers.getOrDefault(function, List.of()));
					if (this.values.contains(function)) {
						found.add(FUNCALL);
					}
				}
			}
			return form -> called(form, new HashSet<>()).stream().anyMatch(reaching::contains);
		}

		private Set<String> called(LispVal form, Set<String> values) {
			Set<String> named = new HashSet<>();
			called(form, named, values, false);
			if (this.computed.test(form)) {
				named.add(FUNCALL);
			}
			return named;
		}

		/**
		 * Finds what a form calls.
		 * @param form the form
		 * @param named told the functions it calls or makes a value of, those its lambdas
		 * do too, and {@code FUNCALL} for one it does not name
		 * @param values told those called where a function that is a value runs
		 * @param value whether the form is of such a function
		 */
		private static void called(LispVal form, Set<String> named, Set<String> values, boolean value) {
			if (!(form instanceof LispCons) || is(form, "QUOTE")) {
				named(form, named);
				named(form, values);
				return;
			}
			List<LispVal> parts = elements(form);
			String operator = functionNamed(form);
			boolean handed = value || operator != null;
			int first = parts.size();
			if (operator == null) {
				operator = head(form);
				first = operator == null ? 0 : 1;
				if (FUNCALL.equals(operator) && parts.size() > 1 && functionNamed(parts.get(1)) != null) {
					operator = functionNamed(parts.get(1));
					first = 2;
				}
			}
			if (operator != null) {
				named.add(operator);
				if (handed) {
					values.add(operator);
				}
			}
			boolean inside = value || "LAMBDA".equals(operator);
			parts.subList(first, parts.size()).forEach(part -> called(part, named, values, inside));
		}

		/** The names a form spells, those it quotes too. */
		private static void named(LispVal form, Set<String> names) {
			LispVal rest = form;
			while (rest instanceof LispCons cons) {
				named(cons.car(), names);
				rest = cons.cdr();
			}
			if (rest instanceof LispSymbol symbol) {
				names.add(symbol.name());
			}
		}

	}

	/**
	 * Has every region entered, as one of a module whose host may call it anywhere a call
	 * waits in the host ({@code --reentrant}).
	 * @param forms the lowered program
	 * @param facts what the lowering knows of its forms
	 */
	static void entered(List<LispVal> forms, JavaResumable.Facts facts) {
		JavaMonitors monitors = new JavaMonitors(facts);
		forms.forEach(monitors::walk);
		facts.asked.addAll(monitors.entries.keySet());
	}

	/** Finds what the forms ask: whether a region around every question answers it. */
	private boolean asked(List<LispVal> forms) {
		do {
			this.changed = false;
			this.answering.clear();
			this.unanswered.clear();
			forms.forEach(this::walk);
		}
		while (this.changed);
		return this.unanswered.isEmpty();
	}

	/**
	 * The program with the regions whose monitor is not entered left as their bodies.
	 * @param forms the lowered program
	 * @param facts what the lowering knows of its forms
	 * @param free whether an entry finds nobody and nothing asks for it
	 * @param passed whether an entry may find another thread's hold, and nothing its own
	 * @return the program
	 */
	static List<LispVal> opened(List<LispVal> forms, JavaResumable.Facts facts, Predicate<LispVal> free,
			Predicate<LispVal> passed) {
		return replaced(forms, form -> {
			LispVal[] region = JavaResumable.region(form);
			if (region == null) {
				return null;
			}
			if (free.test(region[0])) {
				return progn(JavaResumable.opened(region, facts));
			}
			return passed.test(region[0]) ? passing(region) : null;
		});
	}

	/** A region that passes its monitor. */
	private static LispVal passing(LispVal[] region) {
		return progn(List.of(list(new LispSymbol(PASS), elements(region[0]).get(1)), region[1]));
	}

	/**
	 * The program of a module whose start-up ran where it is compiled
	 * ({@code eval/StartupImage}), each of whose threads runs to its end where another
	 * waits. What the start-up left reaches far less than the program did, so what a
	 * region reaches is asked again, by the names its body spells. One that runs no
	 * thread above its own and asks nothing passes its monitor. Where nothing left runs a
	 * thread above another -- nothing sleeps, waits for a notify or for another request
	 * -- no thread is ever below another inside a region, and none is passed either.
	 * @param program the program the image left
	 * @param computed whether a form has a built-in call a function it does not spell
	 * @param library what answers the definition of a function of the run time's
	 * @return the program
	 */
	public static List<LispVal> unwaiting(List<LispVal> program, Predicate<LispVal> computed,
			Function<String, LispVal> library) {
		Map<String, LispVal> functions = new HashMap<>();
		List<LispVal> reached = new ArrayList<>();
		for (LispVal form : program) {
			if (is(form, "DEFUN") && elements(form).get(1) instanceof LispSymbol name) {
				functions.put(name.name(), form);
			}
			else {
				reached.add(form);
			}
		}
		if (!functions.containsKey(ENTER)) {
			return program;
		}
		// what says why the program ends has no region behind it
		functions.remove(REFUSED);
		boolean passes = functions.containsKey(PASS);
		boolean runsAbove = functions.containsKey(RUN_ABOVE);
		Calls calls = new Calls(computed, UNDER_NONE);
		for (int i = 0; i < reached.size(); i++) {
			for (String name : calls.add(reached.get(i))) {
				LispVal function = functions.remove(name);
				if (function != null) {
					reached.add(function);
				}
			}
		}
		boolean waits = runsAbove && !functions.containsKey(RUN_ABOVE);
		boolean answered = new JavaMonitors(new JavaResumable.Facts()).asked(reached);
		Set<String> finding = new HashSet<>();
		if (waits) {
			finding.add(RUN_ABOVE);
		}
		if (!answered) {
			finding.add(HELD);
		}
		Predicate<LispVal> entered = calls.reaching(finding);
		boolean[] passed = new boolean[1];
		List<LispVal> left = replaced(program, form -> {
			if (answered && is(form, HELD)) {
				return JavaForms.T;
			}
			if (finding.isEmpty() && is(form, OWNED)) {
				return JavaForms.NIL;
			}
			if (!waits && is(form, PASS)) {
				return progn(thrownFor(elements(form).get(1)));
			}
			LispVal[] region = JavaResumable.region(form);
			if (region == null || entered.test(region[1])) {
				return null;
			}
			if (waits) {
				passed[0] = true;
				return passing(region);
			}
			List<LispVal> body = new ArrayList<>(thrownFor(elements(region[0]).get(1)));
			body.add(region[1]);
			return progn(body);
		});
		if (!passed[0] || passes) {
			return left;
		}
		List<LispVal> defining = new ArrayList<>(left);
		defining.add(library.apply(PASS));
		return defining;
	}

	/** What is left of an entry of a lock: the exception a null is, where it may be. */
	private static List<LispVal> thrownFor(LispVal lock) {
		return is(lock, "QUOTE") || lock.equals(JavaForms.THIS) ? List.of()
				: List.of(list(JavaForms.cl("or"), lock, list(runtime("npe"))));
	}

	/** The forms with each form the function answers another for replaced by that. */
	private static List<LispVal> replaced(List<LispVal> forms, Function<LispVal, @Nullable LispVal> replacing) {
		return forms.stream().map(form -> replaced(form, replacing)).toList();
	}

	private static LispVal replaced(LispVal form, Function<LispVal, @Nullable LispVal> replacing) {
		if (!(form instanceof LispCons) || is(form, "QUOTE")) {
			return form;
		}
		LispVal instead = replacing.apply(form);
		if (instead != null) {
			return replaced(instead, replacing);
		}
		boolean same = true;
		List<LispVal> parts = elements(form);
		List<LispVal> rewritten = new ArrayList<>(parts.size());
		for (LispVal part : parts) {
			LispVal lowered = replaced(part, replacing);
			same &= lowered == part;
			rewritten.add(lowered);
		}
		return same ? form : list(rewritten);
	}

	private void walk(LispVal form) {
		if (!(form instanceof LispCons) || is(form, "QUOTE")) {
			return;
		}
		List<LispVal> parts = elements(form);
		String operator = head(form);
		if (is(form, "DEFUN") && parts.get(1) instanceof LispSymbol name) {
			walk(new Walked(name.name(), names(parts.get(2)), parts.subList(3, parts.size())));
			return;
		}
		if (operator != null && operator.equals("LAMBDA")) {
			walk(new Walked(null, names(parts.get(1)), parts.subList(2, parts.size())));
			return;
		}
		LispVal[] region = JavaResumable.region(form);
		if (region != null) {
			this.entries.put(region[0], region[1]);
			walk(elements(region[0]).get(1));
			this.around.push(region);
			walk(region[1]);
			this.around.pop();
			return;
		}
		String named = functionNamed(form);
		if (named != null) {
			if (this.asking.containsKey(named)) {
				// a function of the run time's to call, which hands it what it has
				this.unanswered.add(null);
			}
			return;
		}
		int first = 1;
		if (operator != null && operator.equals("FUNCALL") && parts.size() > 1 && lambdaOf(parts.get(1)) == null) {
			String called = functionNamed(parts.get(1));
			if (called != null) {
				operator = called;
				first = 2;
			}
		}
		if (operator != null) {
			if (operator.equals(HELD)) {
				asks(form, parts.get(1));
			}
			BitSet asked = this.asking.getOrDefault(operator, NONE);
			for (int i = asked.nextSetBit(0); i >= 0; i = asked.nextSetBit(i + 1)) {
				asks(form, parts.get(first + i));
			}
		}
		parts.subList(operator == null ? 0 : first, parts.size()).forEach(this::walk);
	}

	private void walk(Walked function) {
		Walked saved = this.current;
		Deque<LispVal[]> outside = this.around;
		this.current = function;
		this.around = new ArrayDeque<>();
		function.body().forEach(this::walk);
		this.current = saved;
		this.around = outside;
	}

	/**
	 * A question of who holds an object's monitor: answered by a region around it of that
	 * very object; handed to the callers where the object is a parameter; else
	 * unanswered.
	 */
	private void asks(LispVal call, LispVal object) {
		LispVal asked = unwrap(object);
		for (LispVal[] region : this.around) {
			LispVal lock = unwrap(elements(region[0]).get(1));
			if (same(lock, asked) && isFixed(region, lock)) {
				this.answering.add(region[0]);
				return;
			}
		}
		if (this.current.name() != null && asked instanceof LispSymbol symbol) {
			int parameter = this.current.parameters().indexOf(symbol.name());
			if (parameter >= 0 && this.current.body().stream().noneMatch(form -> assigns(form, symbol.name()))) {
				BitSet parameters = this.asking.computeIfAbsent(this.current.name(), key -> new BitSet());
				this.changed |= !parameters.get(parameter);
				parameters.set(parameter);
				return;
			}
		}
		this.unanswered.add(this.facts.owned.get(call));
	}

	/** Whether a region's lock reads as one object wherever the region reads it. */
	private boolean isFixed(LispVal[] region, LispVal lock) {
		if (is(lock, "QUOTE")) {
			return true;
		}
		if (lock instanceof LispSymbol symbol && symbol.name().indexOf('.') < 0) {
			return !assigns(region[1], symbol.name());
		}
		JavaResumable.Lock known = this.facts.locks.get(region[0]);
		return known != null && known.fixed();
	}

}
