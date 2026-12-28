package am.ik.rontolisp.macro;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * What {@link LispMacroExpander#flattenTopLevel(List, SplicedForms)} took off the forms
 * it spliced, by the identity of each: that an {@code eval-when} around the form
 * evaluates it at COMPILE time (CLHS 3.2.3.1: under {@code :compile-toplevel}, or under
 * {@code :execute} inside compile-time-too processing), and the declarations of the
 * {@code locally} forms around it that name a function {@code notinline}; and, by its
 * index, the members each form of the program was spliced into. The splice keeps a
 * compile-time form in the program either way; the macro-time pass also runs it, which is
 * what lets a readtable an {@code eval-when} installs reach the read of the forms after
 * it ({@code .kb/readtables.md}).
 */
public final class SplicedForms {

	private final Set<LispVal> compileTime = Collections.newSetFromMap(new IdentityHashMap<>());

	private final Map<LispVal, List<LispVal>> notinline = new IdentityHashMap<>();

	/**
	 * Per form of the program, the end of its members in the flattened one; {@code null}
	 * when nothing was spliced.
	 */
	private @Nullable List<Integer> ends;

	/**
	 * Notes a form as the splice adds it to the program.
	 * @param form the form
	 * @param evaluated whether an {@code eval-when} evaluates it at compile time
	 * @param declarations the {@code declare} forms around it naming a function
	 * {@code notinline}
	 */
	void add(LispVal form, boolean evaluated, List<LispVal> declarations) {
		if (evaluated) {
			this.compileTime.add(form);
		}
		if (!declarations.isEmpty() && form instanceof LispCons) {
			this.notinline.put(form, declarations);
		}
	}

	/**
	 * Notes where the members of each form of the program end in the flattened one.
	 * @param ends the ends, one for each form of the program
	 */
	void endingAt(List<Integer> ends) {
		this.ends = ends;
	}

	/**
	 * The forms of the flattened program a form of the program was spliced into.
	 * @param flattened the flattened program
	 * @param index the index of the form in the program
	 * @return the forms, the form alone where there was nothing to splice
	 */
	public List<LispVal> membersOf(List<LispVal> flattened, int index) {
		List<Integer> ends = this.ends;
		return ends == null ? flattened.subList(index, index + 1)
				: flattened.subList(index == 0 ? 0 : ends.get(index - 1), ends.get(index));
	}

	/**
	 * Whether an {@code eval-when} evaluates a form at compile time.
	 * @param form a form of the flattened program
	 * @return whether it does
	 */
	public boolean evaluatedAtCompileTime(LispVal form) {
		return this.compileTime.contains(form);
	}

	/**
	 * Whether an {@code eval-when} evaluates any of the forms at compile time.
	 * @return whether one does
	 */
	public boolean anyEvaluatedAtCompileTime() {
		return !this.compileTime.isEmpty();
	}

	/**
	 * The declarations that hold in a form for the {@code locally} forms it was spliced
	 * out of, those that name a function {@code notinline} alone.
	 * @param form a form of the flattened program
	 * @return the {@code declare} forms as written, the outermost first; empty for most
	 */
	public List<LispVal> notinlineDeclarations(LispVal form) {
		return this.notinline.getOrDefault(form, List.of());
	}

}
