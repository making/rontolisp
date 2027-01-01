package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;

/**
 * Where a wasm module keeps the numbers its Java objects are known by -- what
 * {@code Object.hashCode()}, {@code Object.toString()} and
 * {@code System.identityHashCode} answer. {@code java.lisp} keeps them in an {@code eq}
 * table, the one table of most programs, which then hold the run time of tables for it
 * alone. A wasm object can carry its number itself ({@code %identity-slot}), and does
 * where nothing else of the program hashes by identity: a table places an object by the
 * number in the same slot, drawn from a sequence of its own
 * ({@code .kb/java-frontend.md}, "An object's identity number on wasm").
 *
 * <p>
 * The numbers are the table's, in the order the objects are asked for theirs: they are
 * printed and place the keys of a {@code HashMap}, so they are one sequence on every
 * backend.
 */
public final class JavaIdentitySlots {

	private static final String NUMBER = "RONTOLISP::%JAVA-IDENTITY-NUMBER";

	/** The table's global, which holds those beside their objects here. */
	private static final String NUMBERS = "RONTOLISP::%JAVA-IDENTITIES";

	/** The last number given, which the module counts itself here. */
	private static final String COUNT = "RONTOLISP::%JAVA-IDENTITY-COUNT";

	/**
	 * What {@code System.identityHashCode} and an {@code IdentityHashMap} call: a program
	 * that does may ask for the number of a string or a box, which has no slot. A table
	 * finds the number of one of many.
	 */
	private static final String OF_ANY_VALUE = "RONTOLISP::%JAVA-IDENTITY-HASH-CODE";

	/**
	 * The number in the object's slot. An {@code int[]} and every other packed array has
	 * none: its number is beside it in a list, walked as the one bucket a table has every
	 * such array in is.
	 */
	private static final LispVal IN_THE_SLOT = LispReader.readAllFromString("""
			(defun rontolisp::%java-identity-number (object)
			  (let ((number (%identity-slot object)))
			    (if (eq number -1)
			        (let ((known rontolisp::%java-identities))
			          (while (and known (not (eq (car (car known)) object)))
			            (setq known (cdr known)))
			          (if known
			              (cdr (car known))
			              (progn
			                (setq number (%identity-slot nil))
			                (setq rontolisp::%java-identities
			                      (cons (cons object number)
			                            rontolisp::%java-identities))
			                number)))
			        number)))
			""").get(0);

	private JavaIdentitySlots() {
	}

	/**
	 * Keeps the numbers of the program's Java objects in the objects, where the table
	 * that holds them is all the program would hash by identity for.
	 * @param program the top-level forms a wasm-GC backend is given, their names resolved
	 * @return the program
	 */
	public static List<LispVal> process(List<LispVal> program) {
		int table = -1;
		List<LispVal> others = new ArrayList<>();
		for (LispVal form : program) {
			if (defines(form, LispNames.DEFUN, NUMBER)) {
				table = others.size();
			}
			else if (!defines(form, LispNames.DEFVAR, COUNT, new LispInteger(0))) {
				others.add(form);
			}
		}
		if (table < 0 || LispMacroExpander.programHashesByIdentity(others)) {
			return program;
		}
		for (LispVal form : others) {
			// the numbers a start-up gave are in the table it left
			if (names(form, Set.of(COUNT, OF_ANY_VALUE))
					|| names(form, Set.of(NUMBERS)) && !defines(form, LispNames.DEFVAR, NUMBERS, LispNil.INSTANCE)) {
				return program;
			}
		}
		others.add(table, IN_THE_SLOT);
		return others;
	}

	/** Whether a form defines a name, with the value where one is given. */
	private static boolean defines(LispVal form, String definer, String name, LispVal... value) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol operator)
				|| !definer.equals(operator.name()) || !(cons.cdr() instanceof LispCons rest)
				|| !(rest.car() instanceof LispSymbol defined) || !name.equals(defined.name())) {
			return false;
		}
		return value.length == 0 || rest.cdr() instanceof LispCons given && value[0].equals(given.car());
	}

	private static boolean names(LispVal form, Set<String> names) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (names(cons.car(), names)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && names.contains(symbol.name());
	}

}
