package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.StoredPlaces;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * Tells the passes that ask what a form names which places an {@code assert} of a program
 * in restart mode stores into ({@link StoredPlaces}). Its {@code store-value} restart
 * stores into every place listed, while outside the mode the form reads its test alone,
 * and a pass that does not know the mode takes it for that: a closure around the form
 * missed a variable that the list of places alone names, and the store went elsewhere. A
 * place of the test's own variables needs no telling.
 */
public final class AssertPlaces {

	private AssertPlaces() {
	}

	/**
	 * Marks the places of a program's {@code assert} forms that name a variable the rest
	 * of the form does not.
	 * @param program the resolved top-level forms of a program in restart mode
	 * @return the forms, the program itself when there is no such place
	 */
	public static List<LispVal> process(List<LispVal> program) {
		return SymbolCensus.of(program)
			.rewrite(program, form -> CallSiteWalk.walk(form, new Marks()), LispNames.ASSERT);
	}

	private record Marks() implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			List<LispVal> parts = form.toList();
			if (!LispNames.ASSERT.equals(head.name()) || parts.size() < 3 || !(parts.get(2) instanceof LispCons places)
					|| !places.isProperList()) {
				return null;
			}
			Set<String> read = new HashSet<>();
			variables(parts.get(1), read);
			parts.subList(3, parts.size()).forEach(part -> variables(part, read));
			List<LispVal> marked = new ArrayList<>();
			for (LispVal place : places.toList()) {
				Set<String> stored = new HashSet<>();
				variables(place, stored);
				marked.add(read.containsAll(stored) ? CallSiteWalk.walk(place, this) : StoredPlaces.stored(place));
			}
			List<LispVal> walked = new ArrayList<>();
			for (int i = 0; i < parts.size(); i++) {
				walked.add(i == 0 ? head : i == 2 ? rebuilt(places, LispCons.rebuiltList(places, marked))
						: CallSiteWalk.walk(parts.get(i), this));
			}
			return rebuilt(form, LispCons.rebuiltList(form, walked));
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

		/** The symbols of a form but for the operators of its calls. */
		private static void variables(LispVal form, Set<String> names) {
			if (form instanceof LispSymbol symbol) {
				names.add(symbol.name());
			}
			if (!(form instanceof LispCons cons)) {
				return;
			}
			if (cons.car() instanceof LispCons) {
				variables(cons.car(), names);
			}
			LispVal rest = cons.cdr();
			while (rest instanceof LispCons cell) {
				variables(cell.car(), names);
				rest = cell.cdr();
			}
		}

	}

}
