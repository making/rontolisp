package am.ik.rontolisp.eval;

import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispVal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Measurement only: checks at every call of a function named as a Java method's signature
 * that each argument is null or of the type the name declares -- a String a string, a class
 * an instance its predicate passes, an interface what its test passes. Writes what is not to
 * the file -Dcheck.parameters names, once per function, parameter and class of the value.
 */
final class ParameterCheck {

	static final String FILE = System.getProperty("check.parameters");

	private static final Object NONE = new Object();

	private static final Object STRING = new Object();

	// by program: a name is another function in another one
	private static final java.util.Map<Environment, ConcurrentHashMap<String, Object[]>> TYPES = java.util.Collections
		.synchronizedMap(new java.util.WeakHashMap<>());

	private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

	private static final Set<String> UNTESTED = ConcurrentHashMap.newKeySet();

	private static final LongAdder STRINGS = new LongAdder(), TESTED = new LongAdder(), SKIPPED = new LongAdder();

	private static final ThreadLocal<Boolean> BUSY = new ThreadLocal<>();

	static {
		if (FILE != null) {
			Runtime.getRuntime().addShutdownHook(new Thread(() -> write("checked " + STRINGS + " strings, " + TESTED
					+ " instances; not tested " + SKIPPED + " of types " + UNTESTED)));
		}
	}

	private ParameterCheck() {
	}

	private static synchronized void write(String line) {
		try {
			java.nio.file.Files.writeString(java.nio.file.Path.of(FILE), line + "\n",
					java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
		}
		catch (java.io.IOException ex) {
			throw new java.io.UncheckedIOException(ex);
		}
	}

	static void check(LispEvaluator evaluator, Environment global, LispLambda lambda, List<LispVal> args) {
		String name = lambda.name();
		if (name == null || name.indexOf('(') < 0 || BUSY.get() != null) {
			return;
		}
		Object[] types = TYPES.computeIfAbsent(global, key -> new ConcurrentHashMap<>())
			.computeIfAbsent(name, key -> types(evaluator, global, lambda));
		for (int i = 0; i < types.length && i < args.size(); i++) {
			Object type = types[i];
			if (type == NONE) {
				continue;
			}
			LispVal value = args.get(i);
			if (value instanceof LispNil) {
				continue;
			}
			boolean passes;
			if (type == STRING) {
				STRINGS.increment();
				passes = value instanceof LispString;
			}
			else if (type instanceof Set<?> tags) {
				TESTED.increment();
				passes = value instanceof LispInstance instance && tags.contains(instance.layout().tag());
			}
			else if (type instanceof LispVal test) {
				TESTED.increment();
				BUSY.set(true);
				try {
					passes = !(evaluator.apply(test, new ArrayList<>(List.of(value)), global) instanceof LispNil);
				}
				finally {
					BUSY.remove();
				}
			}
			else {
				SKIPPED.increment();
				UNTESTED.add((String) type);
				continue;
			}
			if (!passes) {
				String of = value instanceof LispInstance instance ? instance.layout().tag()
						: value.getClass().getSimpleName();
				if (SEEN.add(name + " " + i + " " + of)) {
					write("NOT OF ITS TYPE " + name + " parameter " + i + " given " + of);
				}
			}
		}
	}

	private static Object[] types(LispEvaluator evaluator, Environment global, LispLambda lambda) {
		String name = lambda.name();
		int open = name.indexOf('(');
		int close = name.lastIndexOf(')');
		if (close < open || !(close == name.length() - 1 || name.endsWith(")%v"))) {
			return new Object[0];
		}
		String list = name.substring(open + 1, close);
		String[] types = list.isEmpty() ? new String[0] : list.split(",");
		int required = lambda.params().size();
		int shift = required - types.length;
		if (shift != 0 && !(shift == 1
				&& (lambda.params().get(0).name().equals("this") || name.endsWith(")%v")))) {
			return new Object[0];
		}
		Object[] made = new Object[required];
		java.util.Arrays.fill(made, NONE);
		for (int i = 0; i < types.length; i++) {
			made[i + shift] = type(evaluator, global, types[i]);
		}
		return made;
	}

	private static final Set<String> PLAIN = Set.of("Object", "int", "long", "boolean", "byte", "short", "char",
			"float", "double");

	private static Object type(LispEvaluator evaluator, Environment global, String type) {
		if (type.endsWith("[]") || PLAIN.contains(type)) {
			return NONE;
		}
		if (type.equals("String")) {
			return STRING;
		}
		// a class: the tags of its structure and of those that include it; an exception is
		// told no type
		Set<String> thrown = Set.copyOf(evaluator.tagsForCheck("java.lang.Throwable"));
		for (String candidate = type.indexOf('.') < 0 ? "java.lang." + type : type;;) {
			List<String> tags = evaluator.tagsForCheck(candidate);
			if (!tags.isEmpty()) {
				return candidate.equals("java.lang.Number") || thrown.contains("%struct-" + candidate) ? NONE
						: Set.copyOf(tags);
			}
			int dot = candidate.lastIndexOf('.');
			if (dot < 0) {
				break;
			}
			candidate = candidate.substring(0, dot) + "$" + candidate.substring(dot + 1);
		}
		List<String> plain = evaluator.tagsForCheck(type);
		if (!plain.isEmpty()) {
			return Set.copyOf(plain);
		}
		LispVal test = global.lookupFunctionOrNull(type + "%is");
		return test != null ? test : type;
	}

}
