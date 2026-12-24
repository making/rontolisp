package am.ik.rontolisp.compiler;

import am.ik.rontolisp.LispLayout;
import org.jspecify.annotations.Nullable;

/**
 * A backend's refusal to build an instance its gates do not provide for. They are decided
 * by scans of the program ({@code LispMacroExpander.mayCreateInstances}; on wasm the
 * choice of the layouts to bake too) before a body is compiled, and a lowering that runs
 * while the bodies are can bring in a construction no scanned form spells. The type lets
 * the backend's attempt loop compile the program again with the gates open for
 * {@link #tagOf the instance}, so an under-prediction costs a second compile and nothing
 * else. A program no backend refuses never reaches that.
 */
public final class InstanceGateRefusal extends UnsupportedOperationException {

	private static final long serialVersionUID = 1L;

	private final String tag;

	private InstanceGateRefusal(String tag, String message) {
		super(message);
		this.tag = tag;
	}

	/**
	 * The refusal of a construction. Only a class's or a structure's is one the loop
	 * answers: the readers of the fixed layouts, a stream's above all, have gates of
	 * their own that a second compile would leave shut.
	 * @param tag the instance tag
	 * @param message the refusal's text
	 * @return the exception to throw
	 */
	public static UnsupportedOperationException of(String tag, String message) {
		return tag.startsWith(LispLayout.CLASS_TAG_PREFIX) || tag.startsWith(LispLayout.STRUCT_TAG_PREFIX)
				? new InstanceGateRefusal(tag, message) : new UnsupportedOperationException(message);
	}

	/**
	 * The tag whose construction ended a compile attempt.
	 * @param failure the failure the attempt ended with
	 * @return the tag, or {@code null} when neither {@code failure} nor an exception it
	 * was caused by is such a refusal
	 */
	public static @Nullable String tagOf(@Nullable Throwable failure) {
		for (Throwable t = failure; t != null; t = t.getCause()) {
			if (t instanceof InstanceGateRefusal refusal) {
				return refusal.tag;
			}
		}
		return null;
	}

}
