package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * Which variables a form assigns, read off the form as a backend receives it: the one
 * enumeration of the operators that write a place and of the places each names. A backend
 * keeps facts that hold of a variable only while nothing assigns it -- one snapshot of a
 * raw local shared by every read of a fused site, the pin a binding's initializer gave
 * it, an array unpacked once -- and a scan that knew {@code setq} and {@code setf} alone
 * left such a fact standing across an {@code incf}, a {@code rotatef} or a
 * {@code shiftf}: {@code (+ i (incf i) i)} read the first {@code i} three times.
 */
public final class AssignedVariables {

	private AssignedVariables() {
	}

	/**
	 * Operators that can write a variable place. The AST reaching a backend has every
	 * user macro already expanded ({@code UserMacroExpander}), so this list is closed:
	 * anything else that assigns does it by expanding into one of these.
	 */
	public static final Set<String> MODIFY_OPERATORS = Set.of(LispNames.SETQ, LispNames.PSETQ, LispNames.SETF,
			LispNames.PSETF, LispNames.MULTIPLE_VALUE_SETQ, LispNames.INCF, LispNames.DECF, LispNames.PUSH,
			LispNames.PUSHNEW, LispNames.POP, LispNames.ROTATEF, LispNames.SHIFTF, LispNames.REMF, LispNames.DEFVAR,
			LispNames.DEFPARAMETER, LispNames.DEFCONSTANT);

	/**
	 * The operators whose places a {@code store-value} restart stores into. They
	 * establish it in a program of restarts alone (the expander's restart mode), and
	 * assign nothing in any other.
	 */
	private static final Set<String> CORRECTING_OPERATORS = Set.of(LispNames.CHECK_TYPE, LispNames.CCASE,
			LispNames.CTYPECASE, LispNames.ASSERT);

	/**
	 * Whether a {@code store-value} restart of the operator stores into a place.
	 * @param op the form's operator
	 * @return whether it is {@code check-type}, {@code ccase}, {@code ctypecase} or
	 * {@code assert}
	 */
	public static boolean corrects(String op) {
		return CORRECTING_OPERATORS.contains(op);
	}

	/**
	 * Whether a form of the operator can write a variable place.
	 * @param op the form's operator
	 * @param restarts whether the program is one of restarts
	 * @return whether {@link #places} has the places it writes
	 */
	public static boolean writes(String op, boolean restarts) {
		return MODIFY_OPERATORS.contains(op) || restarts && corrects(op);
	}

	/**
	 * The place arguments of a form that writes one, by operator.
	 * @param op the form's operator, one {@link #writes} answers
	 * @param parts the form's elements, the operator first
	 * @return the places, in order
	 */
	public static List<LispVal> places(String op, List<LispVal> parts) {
		List<LispVal> out = new ArrayList<>();
		switch (op) {
			// (setq place value ...) and its parallel/generalized siblings.
			case LispNames.SETQ, LispNames.PSETQ, LispNames.SETF, LispNames.PSETF -> {
				for (int i = 1; i + 1 < parts.size(); i += 2) {
					out.add(parts.get(i));
				}
			}
			// (multiple-value-setq (place...) form)
			case LispNames.MULTIPLE_VALUE_SETQ -> {
				if (parts.size() > 1 && parts.get(1) instanceof LispCons names) {
					out.addAll(names.toList());
				}
			}
			// (push item place) / (pushnew item place key...)
			case LispNames.PUSH, LispNames.PUSHNEW -> {
				if (parts.size() > 2) {
					out.add(parts.get(2));
				}
			}
			// (rotatef place...) -- every argument is a place.
			case LispNames.ROTATEF -> out.addAll(parts.subList(1, parts.size()));
			// (shiftf place... newvalue) -- all but the last.
			case LispNames.SHIFTF -> {
				if (parts.size() > 2) {
					out.addAll(parts.subList(1, parts.size() - 1));
				}
			}
			// (assert test (place...) ...)
			case LispNames.ASSERT -> {
				if (parts.size() > 2 && parts.get(2) instanceof LispCons corrected) {
					out.addAll(corrected.toList());
				}
			}
			// (incf place [delta]) / (decf ...) / (pop place) / (remf place indicator)
			// / (check-type place type) / (ccase place clause...) / (ctypecase ...) /
			// (defvar name [value]) and its siblings: the first argument.
			default -> {
				if (parts.size() > 1) {
					out.add(parts.get(1));
				}
			}
		}
		return out;
	}

	/**
	 * Whether any form in the list assigns the variable {@code name} itself
	 * ({@link #collect}). A store through a place that names it --
	 * {@code (setf (aref name i) v)} -- writes what the variable holds and is not one.
	 * @param forms the forms the name is bound over
	 * @param name the variable
	 * @param restarts whether the program is one of restarts ({@link #writes})
	 * @return whether a form assigns it
	 */
	public static boolean assigns(List<LispVal> forms, String name, boolean restarts) {
		Set<String> assigned = new HashSet<>();
		for (LispVal form : forms) {
			collect(form, restarts, assigned);
		}
		return assigned.contains(name);
	}

	/**
	 * Adds every name a form of the tree assigns as a variable: a bare symbol among the
	 * places of a form that writes them ({@link #writes} -- a {@code setq} or
	 * {@code setf} of it, an {@code incf}, a {@code push} or {@code pop}, a
	 * {@code rotatef}, a {@code shiftf}, a {@code multiple-value-setq}), and one a place
	 * stores back through ({@code (values a b)}, {@code (the type a)},
	 * {@code (getf a key)}, {@code (ldb spec a)}, a marked operand's:
	 * {@link StoredPlaces}). Blind to scope and to quoting, which can only find more.
	 * @param form the form
	 * @param restarts whether the program is one of restarts ({@link #writes})
	 * @param out the names, added to
	 */
	public static void collect(LispVal form, boolean restarts, Set<String> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head && cons.isProperList() && writes(head.name(), restarts)) {
			for (LispVal place : places(head.name(), cons.toList())) {
				collectPlace(place, out);
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			collect(cell.car(), restarts, out);
			cur = cell.cdr();
		}
	}

	/**
	 * Adds the variables a store into the place assigns: the place itself when it is one,
	 * and those the places that store back through a subplace name.
	 * @param place the place
	 * @param out the names, added to
	 */
	public static void collectPlace(LispVal place, Set<String> out) {
		if (place instanceof LispSymbol sym) {
			out.add(sym.name());
			return;
		}
		if (!(place instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return;
		}
		List<LispVal> parts = cons.toList();
		switch (head.name()) {
			case LispNames.VALUES -> parts.subList(1, parts.size()).forEach(sub -> collectPlace(sub, out));
			case LispNames.THE, LispNames.LDB, LispNames.MASK_FIELD -> {
				if (parts.size() == 3) {
					collectPlace(parts.get(2), out);
				}
			}
			case LispNames.GETF -> {
				if (parts.size() >= 3) {
					collectPlace(parts.get(1), out);
				}
			}
			// The operand of a correctable operator that says what is stored.
			case LispNames.PLACE_INTERNAL -> collectPlace(StoredPlaces.place(place), out);
			default -> {
			}
		}
	}

}
