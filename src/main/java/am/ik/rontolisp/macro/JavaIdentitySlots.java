package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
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

	/** The last number given, which the module counts itself here. */
	private static final String COUNT = "RONTOLISP::%JAVA-IDENTITY-COUNT";

	/**
	 * The number in the object's slot. An {@code int[]} and every other packed array has
	 * none: its number is beside it in a list, the table's global, walked as the one
	 * bucket a table has every such array in is.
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
			else if (!defines(form, LispNames.DEFVAR, COUNT)) {
				others.add(form);
			}
		}
		if (table < 0 || LispMacroExpander.programHashesByIdentity(others)) {
			return program;
		}
		others.add(table, IN_THE_SLOT);
		return others;
	}

	private static boolean defines(LispVal form, String definer, String name) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol operator
				&& definer.equals(operator.name()) && cons.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol defined && name.equals(defined.name());
	}

}
