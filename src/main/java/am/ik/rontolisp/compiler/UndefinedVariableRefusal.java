package am.ik.rontolisp.compiler;

import org.jspecify.annotations.Nullable;

/**
 * A backend's refusal of a variable read it cannot resolve -- no lexical binding, no
 * capture, no global. Its message is the refusal's; the type lets the backend's attempt
 * loop compile the program again with every name it reads that nothing defines as a
 * global holding the UNBOUND marker ({@link ReadBeforeStore#collectUndefined}), so the
 * read signals {@code unbound-variable} when it runs. A program no backend refuses never
 * reaches that walk.
 */
public final class UndefinedVariableRefusal extends UnsupportedOperationException {

	private static final long serialVersionUID = 1L;

	/**
	 * Creates the refusal.
	 * @param message the refusal's text
	 */
	public UndefinedVariableRefusal(String message) {
		super(message);
	}

	/**
	 * Whether {@code failure}, or an exception it was caused by, is such a refusal.
	 * @param failure the failure a compile attempt ended with
	 * @return {@code true} when a variable read was refused
	 */
	public static boolean isCause(@Nullable Throwable failure) {
		for (Throwable t = failure; t != null; t = t.getCause()) {
			if (t instanceof UndefinedVariableRefusal) {
				return true;
			}
			if (t.getCause() == t) {
				break;
			}
		}
		return false;
	}

}
