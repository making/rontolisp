package am.ik.rontolisp.compiler;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.BakedSymbolAccess;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * Marks the {@code find-symbol} / {@code intern} calls the program's {@code %symbol-cell}
 * answers: the computed package designator of each goes under {@code %cell-package},
 * which is the designator wherever it is compiled. The multiple-value lowerings take no
 * compile context; by the mark they bind the cell once and read the symbol and the status
 * out of it, where an unmarked call is a lookup for each.
 *
 * <p>
 * The operator stays, so what reads the calls by their name reads them as before. Runs on
 * the forms whose tails are about to be settled: the program ahead of
 * {@link LispMacroExpander#injectMvSpillGlobal}, the built-in wrappers ahead of
 * {@link LispMacroExpander#settleWrapperLambdas}.
 */
public final class SymbolCellLookups {

	private SymbolCellLookups() {
	}

	/**
	 * Marks the calls of a list of forms.
	 * @param forms the resolved forms
	 * @param access the registry's accessibility answers, after
	 * {@link LispMacroExpander#injectBakedAccess}
	 * @return the forms, or {@code forms} itself where no {@code %symbol-cell} is the
	 * whole answer of a call
	 */
	public static List<LispVal> mark(List<LispVal> forms, BakedSymbolAccess access) {
		if (!access.answersCells()) {
			return forms;
		}
		Marks marks = new Marks(access);
		return SymbolCensus.of(forms)
			.rewrite(forms, form -> CallSiteWalk.walk(form, marks), LispNames.FIND_SYMBOL, LispNames.INTERN);
	}

	private record Marks(BakedSymbolAccess access) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (!LispNames.FIND_SYMBOL.equals(head.name()) && !LispNames.INTERN.equals(head.name())) {
				return null;
			}
			List<LispVal> parts = form.toList();
			LispVal marked = parts.size() != 3 ? null
					: LispMacroExpander.cellPackage(head.name(), CallSiteWalk.walk(parts.get(2), this), this.access);
			if (marked == null) {
				return null;
			}
			parts.set(1, CallSiteWalk.walk(parts.get(1), this));
			parts.set(2, marked);
			return rebuilt(form, LispCons.rebuiltList(form, parts));
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

	}

}
