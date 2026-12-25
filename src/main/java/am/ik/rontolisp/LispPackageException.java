package am.ik.rontolisp;

import org.jspecify.annotations.Nullable;

/**
 * Thrown when package resolution fails, for example referencing an unknown package or
 * using a {@code cl} symbol unqualified in a package that does not use {@code cl}.
 */
public class LispPackageException extends RuntimeException {

	private final transient @Nullable LispVal noDesignator;

	/**
	 * Creates a new exception with the given message.
	 * @param message the detail message
	 */
	public LispPackageException(String message) {
		super(message);
		this.noDesignator = null;
	}

	/**
	 * A value that is no string designator where a form names a package or a symbol.
	 * @param message the detail message
	 * @param noDesignator the value
	 */
	LispPackageException(String message, LispVal noDesignator) {
		super(message);
		this.noDesignator = noDesignator;
	}

	/**
	 * The value that is no string designator, when that is the failure: a
	 * {@code type-error} where the form runs.
	 * @return the value, or null
	 */
	public @Nullable LispVal noDesignator() {
		return this.noDesignator;
	}

}
