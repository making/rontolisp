package am.ik.rontolisp;

import org.jspecify.annotations.Nullable;

/**
 * Thrown when package resolution fails, for example referencing an unknown package or
 * using a {@code cl} symbol unqualified in a package that does not use {@code cl}.
 */
public class LispPackageException extends RuntimeException {

	private final transient @Nullable LispVal noDesignator;

	private final transient @Nullable LispVal dottedTail;

	private final boolean programFailure;

	/**
	 * Creates a new exception with the given message.
	 * @param message the detail message
	 */
	public LispPackageException(String message) {
		super(message);
		this.noDesignator = null;
		this.dottedTail = null;
		this.programFailure = false;
	}

	/**
	 * A value that is no string designator where a form names a package or a symbol.
	 * @param message the detail message
	 * @param noDesignator the value
	 */
	LispPackageException(String message, LispVal noDesignator) {
		super(message);
		this.noDesignator = noDesignator;
		this.dottedTail = null;
		this.programFailure = false;
	}

	private LispPackageException(String message, @Nullable LispVal noDesignator, @Nullable LispVal dottedTail,
			boolean programFailure) {
		super(message);
		this.noDesignator = noDesignator;
		this.dottedTail = dottedTail;
		this.programFailure = programFailure;
	}

	/**
	 * A malformed form whose wrong number of arguments (or dotted tail) is a
	 * {@code program-error} where the form runs.
	 * @param message the detail message
	 * @return the exception
	 */
	static LispPackageException programError(String message) {
		return new LispPackageException(message, null, null, true);
	}

	/**
	 * A list expected where a form takes one (a {@code defpackage} clause or its option
	 * list) that a dotted tail ended: a {@code type-error} of {@code LIST} carrying that
	 * tail where the form runs.
	 * @param message the detail message
	 * @param tail the value that ends the list
	 * @return the exception
	 */
	static LispPackageException notAList(String message, LispVal tail) {
		return new LispPackageException(message, null, tail, false);
	}

	/**
	 * The value that is no string designator, when that is the failure: a
	 * {@code type-error} where the form runs.
	 * @return the value, or null
	 */
	public @Nullable LispVal noDesignator() {
		return this.noDesignator;
	}

	/**
	 * The value that ends a dotted list where a proper list is expected: a
	 * {@code type-error} of {@code LIST} where the form runs.
	 * @return the value, or null
	 */
	public @Nullable LispVal dottedTail() {
		return this.dottedTail;
	}

	/**
	 * Whether this is a malformed form, a {@code program-error} where it runs.
	 * @return whether it is a program error
	 */
	public boolean programFailure() {
		return this.programFailure;
	}

}
