package am.ik.rontolisp;

/**
 * {@code make-package} over a name or nickname that a package has already: an error its
 * caller can go on past (CLHS: "a correctable error is signaled"), which the other
 * failures of {@link RuntimePackageException} are not.
 */
public class PackageNameTakenException extends RuntimePackageException {

	/**
	 * Creates a new exception with the given message and the taken name.
	 * @param message the detail message
	 * @param designator the name or nickname as given
	 */
	public PackageNameTakenException(String message, String designator) {
		super(message, designator);
	}

}
