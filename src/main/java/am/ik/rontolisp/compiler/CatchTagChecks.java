package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import org.jspecify.annotations.Nullable;

/**
 * The compile paths' check that a {@code throw} has a {@code catch} to go to (CLHS
 * {@code throw}): the tag is evaluated, then the result form, and with no catch of the
 * tag in the dynamic extent a {@code control-error} is signalled THERE, before anything
 * unwinds, so a handler sees it -- {@code THROW: no enclosing catch for tag NOPE}, the
 * interpreter's report ({@code LispEvaluator.evalThrow}). Before, the throw's exception
 * passed every handler and ended the program (a trap on wasm-GC).
 *
 * <p>
 * Each {@code catch} binds the special {@code %catch-tags} to its tag pushed on the
 * enclosing ones, so the backends' own dynamic binding restores it on every exit; each
 * {@code throw} asks {@code %check-catch-tag} first. Where tasks interleave on one thread
 * (wasm-GC's {@code --component} async mode, which binds no special around an
 * {@code await}) a catch pushes a cell of its own instead and takes that cell out under
 * an {@code unwind-protect}, so one task's exit never pops another's tag. A program that
 * spells no {@code throw} is left as it is, its catches included: nothing could ask. A
 * {@code catch} or {@code throw} a built-in lowering builds after this pass (a
 * {@code restart-case}'s, over a tag no program can name) is neither registered nor
 * checked, so it pairs with itself as before.
 */
public final class CatchTagChecks {

	private CatchTagChecks() {
	}

	/**
	 * The special holding the tags of the catches in the dynamic extent, innermost first.
	 */
	public static final String CATCH_TAGS = "%CATCH-TAGS";

	/** The function signalling the control-error a tag no catch holds earns. */
	static final String CHECK_CATCH_TAG = "%CHECK-CATCH-TAG";

	/** The function taking a catch's own cell out of the list, wherever it is. */
	static final String UNCATCH_TAG = "%UNCATCH-TAG";

	/** The report's text before the printed tag. */
	public static final String UNMATCHED_THROW_PREFIX = LispNames.THROW + ": no enclosing catch for tag ";

	private static final String TEMP_PREFIX = "__ctt";

	/**
	 * Adds the checks to a program.
	 * @param program the resolved top-level forms
	 * @param interleavedTasks whether tasks interleave on one thread and no special may
	 * be bound around a suspension: each catch pushes and takes out a cell of its own
	 * @return the forms with every {@code throw} checked and every {@code catch}
	 * registered, behind the definitions; the program itself when it spells no
	 * {@code throw}
	 */
	public static List<LispVal> process(List<LispVal> program, boolean interleavedTasks) {
		if (program.stream().noneMatch(CatchTagChecks::spellsThrow)) {
			return program;
		}
		Rewriter rewriter = new Rewriter(interleavedTasks);
		List<LispVal> out = new ArrayList<>(program.size() + 3);
		out.add(list(sym(LispNames.DEFVAR), sym(CATCH_TAGS), LispNil.INSTANCE));
		out.add(checkDefinition());
		if (interleavedTasks) {
			out.add(uncatchDefinition());
		}
		for (LispVal form : program) {
			out.add(CallSiteWalk.walk(form, rewriter));
		}
		return out;
	}

	private static boolean spellsThrow(LispVal form) {
		if (form instanceof LispSymbol symbol) {
			return LispNames.THROW.equals(symbol.name());
		}
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (spellsThrow(cons.car())) {
				return true;
			}
			rest = cons.cdr();
		}
		return false;
	}

	/**
	 * <pre>
	 * (defun %check-catch-tag (tag)
	 *   (let ((c %catch-tags))
	 *     (while (if c (not (eql (car c) tag)) nil) (setq c (cdr c)))
	 *     (if c nil (%control-error (%string-concat "THROW: no enclosing catch for tag "
	 *                                               (%prin1-to-string tag))))))
	 * </pre> {@code eql}: no backend's catch takes a tag {@code eql} refuses.
	 */
	private static LispVal checkDefinition() {
		LispSymbol tag = sym("%CCT-TAG");
		LispSymbol c = sym("%CCT-C");
		LispVal miss = list(sym(LispNames.CONTROL_ERROR_INTERNAL), list(sym(LispNames.STRING_CONCAT),
				new LispString(UNMATCHED_THROW_PREFIX), list(sym(LispNames.PRIN1_TO_STRING_RAW), tag)));
		LispVal walk = list(sym(LispNames.WHILE), list(ReaderSymbols.IF, c,
				list(sym(LispNames.NOT), list(sym(LispNames.EQL), list(sym(LispNames.CAR), c), tag)), LispNil.INSTANCE),
				list(sym(LispNames.SETQ), c, list(sym(LispNames.CDR), c)));
		LispVal body = list(ReaderSymbols.LET, list(list(c, sym(CATCH_TAGS))), walk,
				list(ReaderSymbols.IF, c, LispNil.INSTANCE, miss));
		return list(sym(LispNames.DEFUN), sym(CHECK_CATCH_TAG), list(tag), body);
	}

	/**
	 * <pre>
	 * (defun %uncatch-tag (cell)
	 *   (if (eq %catch-tags cell)
	 *       (setq %catch-tags (cdr cell))
	 *       (let ((p %catch-tags))
	 *         (while (if p (not (eq (cdr p) cell)) nil) (setq p (cdr p)))
	 *         (if p (rplacd p (cdr cell)) nil))))
	 * </pre>
	 */
	private static LispVal uncatchDefinition() {
		LispSymbol cell = sym("%UCT-CELL");
		LispSymbol p = sym("%UCT-P");
		LispVal walk = list(sym(LispNames.WHILE),
				list(ReaderSymbols.IF, p,
						list(sym(LispNames.NOT), list(sym(LispNames.EQ_GENERAL), list(sym(LispNames.CDR), p), cell)),
						LispNil.INSTANCE),
				list(sym(LispNames.SETQ), p, list(sym(LispNames.CDR), p)));
		LispVal splice = list(ReaderSymbols.LET, list(list(p, sym(CATCH_TAGS))), walk, list(ReaderSymbols.IF, p,
				list(sym(LispNames.RPLACD), p, list(sym(LispNames.CDR), cell)), LispNil.INSTANCE));
		LispVal body = list(ReaderSymbols.IF, list(sym(LispNames.EQ_GENERAL), sym(CATCH_TAGS), cell),
				list(sym(LispNames.SETQ), sym(CATCH_TAGS), list(sym(LispNames.CDR), cell)), splice);
		return list(sym(LispNames.DEFUN), sym(UNCATCH_TAG), list(cell), body);
	}

	private static final class Rewriter implements CallSiteWalk.Rewriter {

		private final boolean interleavedTasks;

		private int temps;

		Rewriter(boolean interleavedTasks) {
			this.interleavedTasks = interleavedTasks;
		}

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			boolean isCatch = LispNames.CATCH.equals(head.name());
			if (!isCatch && !LispNames.THROW.equals(head.name()) || !form.isProperList()) {
				return null;
			}
			List<LispVal> parts = new ArrayList<>(
					((LispCons) LispCons.rebuilt(form, head, CallSiteWalk.arguments(form.cdr(), this))).toList());
			if (parts.size() < 2 || !isCatch && parts.size() > 3) {
				return null;
			}
			LispVal tagForm = parts.get(1);
			boolean constant = ArgumentOrder.isOrderIndependent(tagForm);
			LispSymbol temp = constant ? null : sym(TEMP_PREFIX + this.temps++);
			LispVal tag = temp != null ? temp : tagForm;
			parts.set(1, tag);
			LispVal rewritten;
			List<LispVal> bindings = new ArrayList<>();
			if (temp != null) {
				bindings.add(list(temp, tagForm));
			}
			if (isCatch && this.interleavedTasks) {
				// (let* ((g tag) (cell (cons g %catch-tags))) (setq %catch-tags cell)
				// (unwind-protect (catch g body...) (%uncatch-tag cell)))
				LispSymbol cell = sym(TEMP_PREFIX + this.temps++);
				bindings.add(list(cell, list(sym(LispNames.CONS), tag, sym(CATCH_TAGS))));
				rewritten = list(sym(LispNames.PROGN), list(sym(LispNames.SETQ), sym(CATCH_TAGS), cell),
						list(sym(LispNames.UNWIND_PROTECT), LispCons.rebuiltList(form, parts),
								list(sym(UNCATCH_TAG), cell)));
			}
			else if (isCatch) {
				// (let* ((g tag) (%catch-tags (cons g %catch-tags))) (catch g body...))
				bindings.add(list(sym(CATCH_TAGS), list(sym(LispNames.CONS), tag, sym(CATCH_TAGS))));
				rewritten = LispCons.rebuiltList(form, parts);
			}
			else {
				// The result form runs before the check: (throw g (multiple-value-prog1
				// result (%check-catch-tag g))); a constant or a variable after it.
				LispVal result = parts.size() == 3 ? parts.get(2) : LispNil.INSTANCE;
				LispVal check = SourceProvenance.inherit(form, list(sym(CHECK_CATCH_TAG), tag));
				if (result instanceof LispSymbol || ArgumentOrder.isOrderIndependent(result)) {
					parts.set(1, tag);
					rewritten = SourceProvenance.inherit(form,
							list(sym(LispNames.PROGN), check, LispCons.rebuiltList(form, parts)));
				}
				else {
					parts.set(2, list(sym(LispNames.MULTIPLE_VALUE_PROG1), result, check));
					rewritten = LispCons.rebuiltList(form, parts);
				}
			}
			if (bindings.isEmpty()) {
				return rewritten;
			}
			return SourceProvenance.inherit(form, list(ReaderSymbols.LET_STAR, listOf(bindings), rewritten));
		}

	}

	private static LispSymbol sym(String name) {
		return new LispSymbol(name);
	}

	private static LispVal list(LispVal... elements) {
		return listOf(List.of(elements));
	}

	private static LispVal listOf(List<LispVal> elements) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			tail = new LispCons(elements.get(i), tail);
		}
		return tail;
	}

}
