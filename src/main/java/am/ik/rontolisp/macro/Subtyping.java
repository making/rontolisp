package am.ik.rontolisp.macro;

import java.util.List;
import java.util.function.Function;

/**
 * What {@code subtypep} can say of two types, which its two values spell: {@code nil t},
 * {@code nil nil} and {@code t t}. In that order, so that {@link #and} is the lesser and
 * {@link #or} the greater of two.
 */
enum Subtyping {

	/** Some value of the first type is none of the second. */
	NO,

	/** The rules tell neither. */
	UNKNOWN,

	/** Every value of the first type is one of the second. */
	YES;

	static Subtyping of(boolean contained) {
		return contained ? YES : NO;
	}

	Subtyping and(Subtyping other) {
		return compareTo(other) < 0 ? this : other;
	}

	Subtyping or(Subtyping other) {
		return compareTo(other) < 0 ? other : this;
	}

	/** The answer for the complement of the type a value is asked of. */
	Subtyping complement() {
		return switch (this) {
			case NO -> YES;
			case UNKNOWN -> UNKNOWN;
			case YES -> NO;
		};
	}

	/**
	 * The answer where each part has to hold, the parts of an {@code (or ...)} under a
	 * type or a type under those of an {@code (and ...)}: as exact as its parts.
	 */
	static <P> Subtyping ofEvery(List<P> parts, Function<P, Subtyping> part) {
		Subtyping every = YES;
		for (P each : parts) {
			every = every.and(part.apply(each));
			if (every == NO) {
				break;
			}
		}
		return every;
	}

	/**
	 * The answer where one part that holds is enough, the other two connectives: the
	 * parts may hold between them what none does, so no part says no.
	 */
	static <P> Subtyping ofAny(List<P> parts, Function<P, Subtyping> part) {
		return parts.stream().anyMatch(each -> part.apply(each) == YES) ? YES : UNKNOWN;
	}

}
