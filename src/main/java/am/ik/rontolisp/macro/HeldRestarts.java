package am.ik.rontolisp.macro;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * Whether a program hands a restart to anything but the functions of the restart system.
 * {@code find-restart} and {@code compute-restarts} alone answer one, and most programs
 * only test the answer and invoke it: {@code (let ((r (find-restart 'retry))) (when r
 * (invoke-restart r)))}. Nothing prints a restart there or asks for its type, so its
 * record need not tell.
 *
 * <p>
 * The places a restart is known to stay in are counted, and the program lets none out
 * where they are all the places the two names stand in: an operator this does not know, a
 * quoted or computed name, an assignment or a second binding of the variable leaves the
 * counts apart. A special variable is read by any function the form calls.
 */
final class HeldRestarts {

	/** What makes the variables it names special. */
	private static final Set<String> SPECIAL_MAKERS = Set.of(LispNames.DEFVAR, LispNames.DEFPARAMETER,
			LispNames.DEFCONSTANT, LispNames.SPECIAL);

	private final SymbolCensus program;

	private HeldRestarts(SymbolCensus program) {
		this.program = program;
	}

	/**
	 * Whether the program may hand a restart to code that is not the restart system's.
	 * @param program the program's census
	 * @return whether it may
	 */
	static boolean escape(SymbolCensus program) {
		HeldRestarts held = new HeldRestarts(program);
		return program.formsHolding(0, LispNames.FIND_RESTART, LispNames.COMPUTE_RESTARTS)
			.stream()
			.anyMatch(form -> standing(form, null) != held.kept(form, true, null));
	}

	/**
	 * Every place the variable stands in, or, for null, the names of the two functions.
	 */
	private static int standing(LispVal form, @Nullable String variable) {
		int found = 0;
		LispVal rest = form;
		for (; rest instanceof LispCons cons; rest = cons.cdr()) {
			found += standing(cons.car(), variable);
		}
		return found + (rest instanceof LispSymbol symbol
				&& (variable == null ? answersRestart(symbol) : variable.equals(symbol.name())) ? 1 : 0);
	}

	private static boolean answersRestart(LispSymbol symbol) {
		return LispNames.FIND_RESTART.equals(symbol.unqualifiedName())
				|| LispNames.COMPUTE_RESTARTS.equals(symbol.unqualifiedName());
	}

	/**
	 * The places of {@link #standing} whose restart goes nowhere.
	 * @param stays whether the form's own value goes nowhere
	 */
	private int kept(LispVal form, boolean stays, @Nullable String variable) {
		if (form instanceof LispSymbol symbol) {
			return stays && symbol.name().equals(variable) ? 1 : 0;
		}
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return 0;
		}
		List<LispVal> parts = cons.toList();
		if (!(cons.car() instanceof LispSymbol head)) {
			return each(parts, 0, false, variable);
		}
		int count = parts.size();
		return switch (head.name()) {
			case LispNames.QUOTE, LispNames.DECLARE -> 0;
			case LispNames.FIND_RESTART, LispNames.COMPUTE_RESTARTS ->
				(stays && variable == null ? 1 : 0) + each(parts, 1, false, variable);
			case LispNames.INVOKE_RESTART, LispNames.INVOKE_RESTART_INTERACTIVELY, LispNames.RESTART_NAME,
					LispNames.NOT, LispNames.NULL, LispNames.LENGTH ->
				count < 2 ? 0 : kept(parts.get(1), true, variable) + each(parts, 2, false, variable);
			case LispNames.IF -> count < 2 ? 0 : kept(parts.get(1), true, variable) + each(parts, 2, stays, variable);
			case LispNames.WHEN, LispNames.UNLESS ->
				count < 3 ? 0 : kept(parts.get(1), true, variable) + body(parts, 2, stays, variable);
			case LispNames.OR, LispNames.CAR, LispNames.FIRST -> each(parts, 1, stays, variable);
			case LispNames.PROGN, LispNames.AND -> body(parts, 1, stays, variable);
			case LispNames.LAMBDA -> body(parts, 2, false, variable);
			case LispNames.DEFUN -> body(parts, 3, false, variable);
			case LispNames.LET, LispNames.LET_STAR -> bound(parts, stays, variable);
			case LispNames.DOLIST -> count > 2 && parts.get(1) instanceof LispCons spec && spec.isProperList()
					&& spec.toList().size() == 2 && spec.car() instanceof LispSymbol element
							? kept(spec.toList().get(1), staysIn(parts, element), variable)
									+ each(parts, 2, true, variable)
							: 0;
			default -> each(parts, 1, false, variable);
		};
	}

	private int each(List<LispVal> parts, int from, boolean stay, @Nullable String variable) {
		return parts.subList(Math.min(from, parts.size()), parts.size())
			.stream()
			.mapToInt(part -> kept(part, stay, variable))
			.sum();
	}

	/** The forms of a body: the last one's value is the body's. */
	private int body(List<LispVal> parts, int from, boolean stays, @Nullable String variable) {
		int last = parts.size() - 1;
		return last < from ? 0
				: each(parts.subList(0, last), from, true, variable) + kept(parts.get(last), stays, variable);
	}

	/**
	 * A {@code let} or {@code let*}. A variable of the second is asked for in the
	 * bindings behind it too, which {@link #standing} finds and this does not keep.
	 */
	private int bound(List<LispVal> parts, boolean stays, @Nullable String variable) {
		if (parts.size() < 3) {
			return 0;
		}
		int found = body(parts, 2, stays, variable);
		if (parts.get(1) instanceof LispCons bindings && bindings.isProperList()) {
			for (LispVal binding : bindings.toList()) {
				if (binding instanceof LispCons pair && pair.isProperList() && pair.toList().size() == 2
						&& pair.car() instanceof LispSymbol name) {
					found += kept(pair.toList().get(1), staysIn(parts, name), variable);
				}
			}
		}
		return found;
	}

	/**
	 * Whether what the variable a form's second part binds holds goes nowhere: it stands
	 * once there, and everywhere behind it where a restart is kept.
	 */
	private boolean staysIn(List<LispVal> parts, LispSymbol variable) {
		int uses = 0;
		for (LispVal form : parts.subList(2, parts.size())) {
			uses += standing(form, variable.name());
		}
		return standing(parts.get(1), variable.name()) == 1 && uses == body(parts, 2, false, variable.name())
				&& !this.program.anyHolding(form -> makesSpecial(form, variable.name()), variable.unqualifiedName());
	}

	/** Whether a declaration or a definition within the form names the variable. */
	private static boolean makesSpecial(LispVal form, String variable) {
		for (LispVal rest = form; rest instanceof LispCons cons; rest = cons.cdr()) {
			if (makesSpecial(cons.car(), variable) || cons.car() instanceof LispSymbol head
					&& SPECIAL_MAKERS.contains(head.unqualifiedName()) && standing(cons.cdr(), variable) > 0) {
				return true;
			}
		}
		return false;
	}

}
