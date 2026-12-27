package am.ik.rontolisp.compiler;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.WrittenReports;
import org.jspecify.annotations.Nullable;

/**
 * Leaves in every {@code check-type} and {@code assert} of a program the text its report
 * calls the place or the test by ({@link WrittenReports}): on the program a backend
 * resolved, whose passes rewrite both from here on.
 */
public final class ReportTexts {

	private ReportTexts() {
	}

	/**
	 * Leaves the texts in a program's forms.
	 * @param program the resolved top-level forms
	 * @return the forms, the program itself when none is of the two operators
	 */
	public static List<LispVal> process(List<LispVal> program) {
		Recorder recorder = new Recorder();
		return SymbolCensus.of(program)
			.rewrite(program, form -> CallSiteWalk.walk(form, recorder), LispNames.CHECK_TYPE, LispNames.ASSERT);
	}

	private static final class Recorder implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			LispVal recorded = WrittenReports.recording(form);
			return recorded == form ? null : CallSiteWalk.walk(recorded, this);
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

	}

}
