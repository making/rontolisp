package am.ik.rontolisp.compiler;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.macro.InternalCallShapes;

/**
 * A direct call of an internal operator ({@link ImplementationNames}) with no call shape
 * ({@link InternalCallShapes}) and fewer arguments than its lowering reads: a form only
 * the compilers know ({@code %nlx-throw}), which the interpreter has no function for, so
 * there is no count of its to report at run time. The lowering indexes past the form;
 * this turns that {@link IndexOutOfBoundsException} into a refusal that names the
 * operator and the count, at the call's position, the same on every compiled backend.
 */
public final class InternalOperatorCalls {

	private static final Pattern PAST_THE_END = Pattern.compile("Index (\\d+) out of bounds for length (\\d+)");

	private InternalOperatorCalls() {
	}

	/**
	 * The exception to rethrow for a failure while lowering {@code call}.
	 * @param call the form being lowered
	 * @param failure what the lowering threw
	 * @return a refusal when {@code failure} is {@code call}'s own lowering reading past
	 * its last argument, else {@code failure}
	 */
	public static RuntimeException refusal(LispCons call, RuntimeException failure) {
		if (!(failure instanceof IndexOutOfBoundsException) || !(call.car() instanceof LispSymbol head)
				|| !ImplementationNames.contains(head.name())) {
			return failure;
		}
		Matcher past = PAST_THE_END.matcher(String.valueOf(failure.getMessage()));
		int size = call.toList().size();
		if (!past.matches() || Integer.parseInt(past.group(1)) < size || Integer.parseInt(past.group(2)) != size) {
			return failure;
		}
		int count = size - 1;
		UnsupportedOperationException refusal = new UnsupportedOperationException(
				head.name() + " expects more arguments, got " + count);
		refusal.initCause(failure);
		return refusal;
	}

}
