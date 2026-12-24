package am.ik.rontolisp.eval;

import java.util.function.Predicate;

/** What {@code TolerantRun} takes from the evaluator's package. */
public final class DriverAccess {

	private DriverAccess() {
	}

	public static Predicate<String> tOrNil(LispEvaluator evaluator) {
		return evaluator.packageResolver()::readsClTOrNil;
	}

}
