package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

import static am.ik.rontolisp.java.JavaForms.call;
import static am.ik.rontolisp.java.JavaForms.runtimeCall;
import static am.ik.rontolisp.java.JavaResumable.elements;

/**
 * Where a call refuses a {@code null} receiver: behind the arguments (JLS 15.12.4.4),
 * which a program sees where evaluating one calls, assigns or raises another exception.
 * Where none does, the test at the receiver is the same and shorter: the value is at hand
 * there.
 *
 * <p>
 * The lowering asks {@link #lastSeen} at each call and tells the ones it tests behind an
 * argument to {@link #refuses}. {@link #settle}, over the program lowered, moves the test
 * back in front where the functions the arguments call turn out to do nothing a program
 * sees, and into the method where several calls of it are left.
 */
final class JavaReceivers {

	/**
	 * The operators that only compute: their operands are forms, and what they raise over
	 * a {@code null} is the exception of the receiver.
	 */
	private static final Set<String> COMPUTING = Set.of("PROGN", "PROG1", "IF", "OR", "AND", "NOT", "NULL", "WHEN",
			"UNLESS", "EQ", "EQL", "EQUAL", "+", "-", "*", "1+", "1-", "<", "<=", ">", ">=", "=", "/=", "ZEROP",
			"PLUSP", "MINUSP", "ABS", "MIN", "MAX", "LOGAND", "LOGIOR", "LOGXOR", "LOGNOT", "ASH", "%MASK-SIGNED-FIELD",
			"FLOAT", "INTEGERP", "FLOATP", "CHARACTERP", "STRINGP", "SIMPLE-STRING-P", "VECTORP", "CONSP", "FUNCTIONP",
			"SYMBOLP", "ARRAY-HAS-FILL-POINTER-P", "LENGTH", "CAR", "CDR", "CODE-CHAR", "CHAR-CODE", "CONS", "LIST",
			"VECTOR", "MAKE-ARRAY", "%OBJ-TAG", "%STRING-CONCAT", "%DECIMAL-PIECE", "%DOUBLE-TEXT", "%SINGLE-TEXT");

	private static final String RUNTIME_PREFIX = "RONTOLISP::%JAVA-";

	/** The run time's own functions that only compute, by the name after the prefix. */
	private static final Set<String> RUNTIME = Set.of("NPE", "NULL-UNBOX", "NO-RECEIVER", "UNBOX-BOOLEAN", "LONG-P",
			"BYTE-P", "SHORT-P", "FLOAT-P", "BOOLEAN-P", "SB-P", "CHAR-STRING", "SB-STRING", "CLASS-NAME", "NO-CLASS",
			"CLASS-OF-TAG", "HOLD-CLASS-OF-TAG", "ARRAY-CLASS", "ARRAY-CLASS-NAME", "ARRAY-LIKE", "ARRAY-WIDENED",
			"STRING-EQUALS", "STRING-COMPARE", "CONTAINS", "INDEX-OF-TEXT", "INDEX-OF-CHAR", "LAST-INDEX-OF",
			"LAST-INDEX-OF-CHAR", "STARTS-WITH", "ENDS-WITH", "TRIM", "DOUBLE-TO-INT", "DOUBLE-TO-LONG");

	/**
	 * What a program sees nothing of though it is kept: a class's object, made at its
	 * first use, and where the next record of a logger is told to come from.
	 */
	private static final Set<String> KEPT = Set.of("%class-object", "%class-object-of", "%lambda-class-of",
			"Object%class-of", "java.util.logging.Logger.calledFrom(String,String)");

	/**
	 * A call testing its receiver behind an argument.
	 *
	 * @param form the call, as it stands in the program
	 * @param early the call testing its receiver in front of them all
	 * @param arguments the arguments
	 * @param leaves whether an exception leaves the variables of the body with it
	 */
	private record Refusal(LispCons form, LispCons early, List<LispVal> arguments, boolean leaves) {
	}

	private final List<Refusal> refusals = new ArrayList<>();

	/** The bodies of the program's functions, while {@link #settle} runs. */
	private final Map<String, LispVal> bodies = new HashMap<>();

	/** Whether calling a function is seen, while {@link #settle} runs. */
	private final Map<String, Boolean> seen = new HashMap<>();

	/**
	 * The last of a call's arguments whose evaluation a program can see.
	 * @param leaves whether what the call throws leaves the body it stands in, so that
	 * nothing reads a variable assigned after it
	 * @return its index, or {@code -1} where there is none
	 */
	int lastSeen(List<LispVal> arguments, boolean leaves) {
		for (int i = arguments.size() - 1; i >= 0; i--) {
			if (isSeen(arguments.get(i), leaves)) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * The operators that evaluate their first operand whatever it is, the rest or not.
	 */
	private static final Set<String> CHOOSING = Set.of("IF", "WHEN", "UNLESS", "OR", "AND");

	/**
	 * Whether a form evaluates a test, and does nothing with the variable tested ahead of
	 * it but keep it for a function that takes both: an operator may read one operand
	 * before it evaluates the next.
	 */
	static boolean isKeptUntil(LispVal form, LispSymbol variable, LispVal test) {
		if (form == test) {
			return true;
		}
		List<LispVal> parts = elements(form);
		String operator = parts.get(0) instanceof LispSymbol symbol ? symbol.name() : "";
		boolean taking = operator.startsWith(RUNTIME_PREFIX) || operator.indexOf('(') >= 0 || operator.equals("EQUAL");
		if (operator.startsWith("LET")) {
			List<LispVal> steps = new ArrayList<>();
			elements(parts.get(1)).forEach(binding -> steps.add(elements(binding).get(1)));
			steps.addAll(parts.subList(2, parts.size()));
			parts = steps;
		}
		else if (taking || COMPUTING.contains(operator) || operator.equals("THE")) {
			parts = parts.subList(1, CHOOSING.contains(operator) ? 2 : parts.size());
		}
		else {
			return false;
		}
		for (LispVal part : parts) {
			if (mentions(part, test)) {
				return isKeptUntil(part, variable, test);
			}
			if (variable.equals(part) ? !taking : mentions(part, variable)) {
				return false;
			}
		}
		return false;
	}

	private static boolean mentions(LispVal form, LispVal part) {
		if (form == part || (part instanceof LispSymbol && part.equals(form))) {
			return true;
		}
		return elements(form).stream().anyMatch(each -> mentions(each, part));
	}

	/** Notes a call testing its receiver behind an argument ({@link Refusal}). */
	void refuses(LispVal form, LispVal early, List<LispVal> arguments, boolean leaves) {
		if (form instanceof LispCons late && early instanceof LispCons call) {
			this.refusals.add(new Refusal(late, call, List.copyOf(arguments), leaves));
		}
	}

	/**
	 * Tests the receivers in front of the arguments that call only functions of the
	 * program that compute -- a getter, a dispatcher of getters --, and those of a method
	 * several calls are left of in the method, first of all it does.
	 * @param forms the program, rewritten in place
	 * @param shared whether a method may test the receiver for its calls
	 * @return each form that took another's place, by the one it was
	 */
	Map<LispVal, LispVal> settle(List<LispVal> forms, boolean shared) {
		Map<LispVal, LispVal> settled = new IdentityHashMap<>();
		if (this.refusals.isEmpty()) {
			return settled;
		}
		// the program's functions, each from its parameters on
		Map<String, LispCons> functions = new HashMap<>();
		for (LispVal form : forms) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol operator
					&& operator.name().equals("DEFUN") && cons.cdr() instanceof LispCons named
					&& named.car() instanceof LispSymbol name && named.cdr() instanceof LispCons parameters) {
				functions.put(name.name(), parameters);
				this.bodies.put(name.name(), parameters.cdr());
			}
		}
		Map<LispCons, List<Refusal>> left = new IdentityHashMap<>();
		for (Refusal refusal : this.refusals) {
			if (lastSeen(refusal.arguments(), refusal.leaves()) < 0) {
				settled.put(refusal.early(), become(refusal.form(), refusal.early()));
			}
			else if (shared && refusal.early().car() instanceof LispSymbol method && handsOver(refusal)) {
				LispCons function = functions.get(method.name());
				if (function != null) {
					left.computeIfAbsent(function, calls -> new ArrayList<>()).add(refusal);
				}
			}
		}
		left.forEach((function, calls) -> {
			if (calls.size() > 1) {
				for (Refusal refusal : calls) {
					LispCons receiver = (LispCons) refusal.early().cdr();
					receiver.setCar(elements(receiver.car()).get(1));
					settled.put(refusal.early(), become(refusal.form(), refusal.early()));
				}
				LispVal receiver = ((LispCons) function.car()).car();
				LispCons last = function;
				while (last.cdr() instanceof LispCons next && next.car() instanceof LispCons declared
						&& declared.car() instanceof LispSymbol operator && operator.name().equals("DECLARE")) {
					last = next;
				}
				last.setCdr(new LispCons(call("or", receiver, runtimeCall("npe")), last.cdr()));
			}
		});
		this.bodies.clear();
		this.seen.clear();
		return settled;
	}

	/**
	 * Whether a call hands a function the receiver tested and the arguments as they are:
	 * what is done to one first -- a format's text made -- a null receiver is refused
	 * ahead of.
	 */
	private static boolean handsOver(Refusal refusal) {
		List<LispVal> operands = elements(refusal.early().cdr());
		List<LispVal> arguments = refusal.arguments();
		return operands.size() == arguments.size() + 1 && isTest(operands.get(0))
				&& IntStream.range(0, arguments.size()).allMatch(i -> operands.get(i + 1) == arguments.get(i));
	}

	/** Whether a form is {@code (or receiver (%java-npe))}. */
	private static boolean isTest(LispVal form) {
		List<LispVal> parts = elements(form);
		return parts.size() == 3 && parts.get(0) instanceof LispSymbol operator && operator.name().equals("OR")
				&& elements(parts.get(2)).equals(List.of(((LispCons) runtimeCall("npe")).car()));
	}

	private static LispCons become(LispCons form, LispCons other) {
		form.setCar(other.car());
		form.setCdr(other.cdr());
		return form;
	}

	/**
	 * Whether a program sees a form evaluated.
	 * @param inside whether nothing reads the variables of the body it stands in after it
	 */
	private boolean isSeen(LispVal form, boolean inside) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (!(cons.car() instanceof LispSymbol operator)) {
			return true;
		}
		LispVal operands = cons.cdr();
		return switch (operator.name()) {
			case "QUOTE", "FUNCTION", "LAMBDA", "DECLARE" -> false;
			case "THE", "BLOCK", "RETURN-FROM" -> areSeen(((LispCons) operands).cdr(), inside);
			case "LET", "LET*" ->
				areSeen(((LispCons) operands).cdr(), inside) || elements(((LispCons) operands).car()).stream()
					.anyMatch(binding -> binding instanceof LispCons pair && areSeen(pair.cdr(), inside));
			case "COND" -> elements(operands).stream().anyMatch(clause -> areSeen(clause, inside));
			// a zero divisor's is another exception
			case "REM", "TRUNCATE", "MOD", "FLOOR" ->
				!(elements(operands).get(1) instanceof LispInteger divisor && divisor.value() != 0)
						|| areSeen(operands, inside);
			case "SETQ" -> !inside || !JavaNames.isLocal(((LispSymbol) ((LispCons) operands).car()).name())
					|| areSeen(((LispCons) operands).cdr(), true);
			default -> (!computes(operator.name()) && isCallSeen(operator.name())) || areSeen(operands, inside);
		};
	}

	private boolean areSeen(LispVal forms, boolean inside) {
		for (LispVal rest = forms; rest instanceof LispCons cons; rest = cons.cdr()) {
			if (isSeen(cons.car(), inside)) {
				return true;
			}
		}
		return false;
	}

	private static boolean computes(String operator) {
		return COMPUTING.contains(operator) || JavaNames.isRead(operator) || KEPT.contains(operator)
		// a class of the JDK's own is initialized where no program sees it
				|| (operator.startsWith("java.") && operator.endsWith(".<clinit>"))
				|| (operator.startsWith(RUNTIME_PREFIX)
						&& RUNTIME.contains(operator.substring(RUNTIME_PREFIX.length())));
	}

	/**
	 * Whether calling a function is seen: as far as the lowering knows, any is. One that
	 * calls itself may answer nothing.
	 */
	private boolean isCallSeen(String function) {
		if (this.bodies.isEmpty()) {
			return true;
		}
		Boolean known = this.seen.get(function);
		if (known == null) {
			LispVal body = this.bodies.get(function);
			this.seen.put(function, true);
			known = body == null || areSeen(body, true);
			this.seen.put(function, known);
		}
		return known;
	}

}
