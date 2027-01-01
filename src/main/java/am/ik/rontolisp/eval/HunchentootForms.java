package am.ik.rontolisp.eval;

import org.jspecify.annotations.Nullable;

/**
 * The derived form of hunchentoot (tier 4, {@code .kb/asdf.md}): its {@code set-timeouts}
 * for rontolisp. Every connection an acceptor takes goes through that function, a run of
 * {@code #+impl} arms closed by a {@code #-(or ...)} arm that signals "not implemented"
 * -- the arm rontolisp reads. It becomes the read deadline of
 * {@code usocket:socket-option}, whose end is the {@code usocket:timeout-error} the
 * server takes for the end of an idle connection. A write has no deadline on any backend,
 * so the write timeout sets nothing.
 */
final class HunchentootForms {

	/** The system the rewrite applies to. */
	static final String SYSTEM = "hunchentoot";

	private static final String COMPONENT = "set-timeouts.lisp";

	private static final String MARKER = "(not-implemented 'set-timeouts)";

	private static final String REPLACEMENT = """
			(when read-timeout
			    (setf (usocket:socket-option usocket :receive-timeout) read-timeout))""";

	private HunchentootForms() {
	}

	/**
	 * Rewrites {@code set-timeouts.lisp}; any other component is left alone.
	 * @param componentFile the component's path relative to the system
	 * @param source its text
	 * @return the rewritten text, or {@code null} when the component is not this one
	 */
	static @Nullable String rewrite(String componentFile, String source) {
		if (!COMPONENT.equals(componentFile)) {
			return null;
		}
		int first = source.indexOf(MARKER);
		if (first < 0 || source.indexOf(MARKER, first + 1) >= 0) {
			throw new IllegalStateException(
					"hunchentoot " + componentFile + ": expected exactly one occurrence of the marker <<<" + MARKER
							+ ">>> (found " + (first < 0 ? 0 : 2) + "). The upstream release moved it; update "
							+ HunchentootForms.class.getSimpleName() + " -- see .kb/asdf.md.");
		}
		return source.substring(0, first) + REPLACEMENT + source.substring(first + MARKER.length());
	}

}
