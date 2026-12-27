package am.ik.rontolisp.eval;

import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.StoredPlaces;
import org.jspecify.annotations.Nullable;

/**
 * The stores a walk ({@link UserMacroExpander}) leaves beside the places of
 * {@code check-type}, {@code assert}, {@code ccase} and {@code ctypecase}
 * ({@link StoredPlaces}): whether it leaves them, and how many it left. A compile knows
 * only when its walk is over whether the program is in restart mode, since a macro may
 * expand into the restart system, and takes the stores out again where it is not. A
 * program that names no operator of the system is walked as if it had no such place.
 */
final class PlaceStores {

	/** Those of the forms an evaluator runs itself, which knows the mode by then. */
	static final PlaceStores INTERPRETED = new PlaceStores(null);

	private final @Nullable List<LispVal> program;

	private @Nullable Boolean restartsNamed;

	private int count;

	/**
	 * The stores of a compile's walk.
	 * @param program the program as read, or null for forms no compile takes
	 */
	PlaceStores(@Nullable List<LispVal> program) {
		this.program = program;
	}

	/**
	 * Whether the walk leaves the store of a place that needs one.
	 * @return whether it does
	 */
	boolean wanted() {
		if (this.program == null) {
			return true;
		}
		if (this.restartsNamed == null) {
			this.restartsNamed = LispMacroExpander.namesRestartSystem(this.program);
		}
		return this.restartsNamed;
	}

	/** Notes that the walk left a store. */
	void left() {
		if (this.program != null) {
			this.count++;
		}
	}

	/**
	 * How many stores the compile's walk left so far.
	 * @return the count
	 */
	int count() {
		return this.count;
	}

}
