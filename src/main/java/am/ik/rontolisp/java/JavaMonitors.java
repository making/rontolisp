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
 */
public final class JavaMonitors {

	private static final String ENTER = runtime("monitor-enter").name();

	private static final String HELD = runtime("monitor-held").name();

	private static final String OWNED = runtime("monitor-owned").name();

	/**
	 * What runs a thread to its end above another, where each runs so
	 * ({@code --optimize=closed}).
	 */
	private static final String RUN_ABOVE = runtime("thread-run-above").name();

	/**
	 * What calls {@link #RUN_ABOVE} with no thread below it: the end of {@code main}, a
	 * request whose handler returned, the host's event that has the threads go on.
	 */
	private static final Set<String> UNDER_NONE = Set.of(runtime("thread-finish").name(),
			runtime("http-request").name(), runtime("thread-pump").name());

	/** The wait of a thread for a notify or a time. */
	private static final String AWAIT = "Thread.await(Object,long)";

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
		Predicate<LispVal> asking = asking(forms);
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
	 * Whether what runs in a form may ask who holds a monitor: by the functions it names,
	 * and where it calls a function it does not name by every function that is a value.
	 */
	private static Predicate<LispVal> asking(List<LispVal> forms) {
		Map<String, List<String>> callers = new HashMap<>();
		Set<String> values = new HashSet<>();
		for (LispVal form : forms) {
			Set<String> called = new HashSet<>();
			called(form, called, values, false);
			if (is(form, "DEFUN") && elements(form).get(1) instanceof LispSymbol name) {
				called.forEach(callee -> callers.computeIfAbsent(callee, key -> new ArrayList<>()).add(name.name()));
			}
		}
		Set<String> asking = new HashSet<>();
		Deque<String> found = new ArrayDeque<>(List.of(HELD));
		while (!found.isEmpty()) {
			String function = found.remove();
			if (asking.add(function)) {
				found.addAll(callers.getOrDefault(function, List.of()));
				if (values.contains(function)) {
					found.add(FUNCALL);
				}
			}
		}
		return form -> {
			Set<String> called = new HashSet<>();
			called(form, called, new HashSet<>(), false);
			return called.stream().anyMatch(asking::contains);
		};
	}

	/**
	 * Finds what a form calls.
	 * @param form the form
	 * @param named told the functions it calls or makes a value of, those its lambdas do
	 * too, and {@code FUNCALL} for one it does not name
	 * @param values told those called where a function that is a value runs
	 * @param value whether the form is of such a function
	 */
	private static void called(LispVal form, Set<String> named, Set<String> values, boolean value) {
		if (!(form instanceof LispCons) || is(form, "QUOTE")) {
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
	 * @return the program
	 */
	static List<LispVal> opened(List<LispVal> forms, JavaResumable.Facts facts, Predicate<LispVal> free) {
		return replaced(forms, form -> {
			LispVal[] region = JavaResumable.region(form);
			return region != null && free.test(region[0]) ? progn(JavaResumable.opened(region, facts)) : null;
		});
	}

	/**
	 * The program of a module whose start-up ran where it is compiled
	 * ({@code eval/StartupImage}), each of whose threads runs to its end where another
	 * waits. What the start-up left reaches far less than the program did, and where none
	 * of it runs a thread above another -- nothing sleeps, waits for a notify or for
	 * another request -- no thread is ever below another inside a region: no monitor is
	 * entered. The wait of {@code ReentrantLock.lock()} counts as none, as a thread
	 * holding the lock could only be below: it ends the program.
	 * @param program the program the image left
	 * @return the program, as it came where a thread may wait or where a question of who
	 * holds a monitor is one no region around it answers
	 */
	public static List<LispVal> unwaiting(List<LispVal> program) {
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
		for (int i = 0; i < reached.size(); i++) {
			LispVal form = reached.get(i);
			String within = is(form, "DEFUN") && elements(form).get(1) instanceof LispSymbol name ? name.name() : "";
			Set<String> named = new HashSet<>();
			named(form, named);
			if (JavaResumable.REENTRANT_LOCK.equals(within)) {
				named.remove(AWAIT);
			}
			if (UNDER_NONE.contains(within)) {
				named.remove(RUN_ABOVE);
			}
			for (String name : named) {
				LispVal function = functions.remove(name);
				if (function != null) {
					if (name.equals(RUN_ABOVE)) {
						return program;
					}
					reached.add(function);
				}
			}
		}
		JavaMonitors monitors = new JavaMonitors(new JavaResumable.Facts());
		if (!monitors.asked(reached)) {
			return program;
		}
		return replaced(program, form -> {
			if (is(form, HELD)) {
				return JavaForms.T;
			}
			if (is(form, OWNED)) {
				return JavaForms.NIL;
			}
			LispVal[] region = JavaResumable.region(form);
			if (region == null) {
				return null;
			}
			LispVal lock = elements(region[0]).get(1);
			return is(lock, "QUOTE") || lock.equals(JavaForms.THIS) ? region[1]
					: progn(List.of(list(JavaForms.cl("or"), lock, list(runtime("npe"))), region[1]));
		});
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

	/** The forms with each form the function answers another for replaced by that. */
	private static List<LispVal> replaced(List<LispVal> forms,
			java.util.function.Function<LispVal, @Nullable LispVal> replacing) {
		return forms.stream().map(form -> replaced(form, replacing)).toList();
	}

	private static LispVal replaced(LispVal form, java.util.function.Function<LispVal, @Nullable LispVal> replacing) {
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
