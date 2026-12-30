package am.ik.rontolisp.compiler;

import java.util.Arrays;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

/**
 * What the CLI's {@code --optimize} is asked to optimize FOR — the single vocabulary both
 * backends read, so a level means the same thing wherever it is honoured (and is a
 * documented no-op where it has nothing to trade).
 *
 * <p>
 * <strong>{@link #DEFAULT} is what an absent flag means, and the bare {@code --optimize}
 * is {@link #DEFAULT} and always will be.</strong> Optimizing is the shape worth
 * shipping, so it is what you get without asking; declining it is {@code --optimize=off}.
 *
 * <p>
 * The flag carries a value ({@code --optimize=size}, {@code --optimize=off}) rather than
 * growing a second flag next to it, because two flags whose names differ by one word do
 * not say how they relate: a reader hitting {@code --optimize-size} or
 * {@code --no-optimize} in a build script cannot tell whether it replaces
 * {@code --optimize}, adds to it, or contradicts it. A value cannot be read that way, and
 * it leaves every existing invocation — in the docs, the CI jobs, the examples — meaning
 * exactly what it meant.
 *
 * <p>
 * <strong>Levels differ in what they are willing to PAY, not in how hard they
 * try.</strong>
 *
 * <ul>
 * <li>{@link #DEFAULT} takes every win that costs nothing: dead-code elimination
 * ({@code .kb/optimize-dead-code-elimination.md}) drops what the program cannot reach,
 * and an unreachable function is not a trade-off with anything.</li>
 * <li>{@link #SIZE} additionally gives up speed for size, so it must be asked for: on the
 * wasm-GC backends it turns off the two emissions that deliberately spend bytes on speed
 * — integer expression-tree fusion ({@code .kb/wasm-int-fusion.md}), which emits every
 * fused tree twice, and unboxed dual-representation locals
 * ({@code .kb/wasm-unboxed-locals.md}).</li>
 * <li>{@link #CLOSED} additionally pays with what the program may do: its passes assume
 * what a served program is, so a program the assumption does not hold for fails by name
 * where it runs, never answering differently. Today the assumption is one thread
 * ({@link #assumesOneThread()}).</li>
 * </ul>
 *
 * A level that is a synonym of another teaches a reader that levels are decoration, so
 * every level answers some question differently from every other.
 *
 * @see #parse(String)
 */
public enum OptimizeLevel {

	/**
	 * {@code --optimize=off}: nothing is dropped and the backends emit what they emit.
	 * This is not "level 0 of an optimizer" — it is the shape the compiler emitted before
	 * the flag was on by default, and every module compiled at {@code off} stays
	 * byte-identical to what the flagless build used to produce.
	 */
	NONE("off"),

	/**
	 * The level an absent flag selects, also spelled by the bare {@code --optimize} and
	 * by {@code --optimize=default} for a build script that wants it written down:
	 * dead-code elimination on both backends and nothing traded away for it.
	 */
	DEFAULT("default"),

	/**
	 * {@code --optimize=size}: {@link #DEFAULT} plus the speed-for-size trades. Only the
	 * WASM backends have any — the wasm-GC ones (Preview 1 and {@code --component}) and
	 * the float printer both WASM backends share, which {@code --no-gc} lowers too. The
	 * JVM backend emits the same bytes as {@link #DEFAULT}, which the docs state rather
	 * than leaving a reader to measure.
	 */
	SIZE("size"),

	/**
	 * {@code --optimize=closed}: {@link #SIZE} plus the assumptions of a closed program,
	 * which a program that does not hold to them pays for with a failure by name where it
	 * runs: one thread ({@link #assumesOneThread()}). Only a Java program on a wasm-GC
	 * module that is a Preview 1 command, a {@code --no-wasi} reactor or a component has
	 * anything to assume; everywhere else the output is {@link #SIZE}'s, but that a
	 * served component packs its data and sizes its first heap by its code.
	 */
	CLOSED("closed");

	private final String spelling;

	OptimizeLevel(String spelling) {
		this.spelling = spelling;
	}

	/**
	 * The {@code --optimize=} value that selects this level. Every level has one:
	 * declining the optimizer is {@code --optimize=off}, not the absence of the flag.
	 * @return the level's spelling
	 */
	public String spelling() {
		return this.spelling;
	}

	/**
	 * Whether the finished artifact is run through its backend's dead-code eliminator
	 * (the WASM tree shaker / the JVM class shaker).
	 * @return {@code true} for every level except {@link #NONE}
	 */
	public boolean eliminatesDeadCode() {
		return this != NONE;
	}

	/**
	 * Whether an emitter that can spend bytes to gain speed should decline to. Asked at
	 * the emission decision points themselves, so a backend with no such trade simply
	 * never asks and its output is unchanged.
	 * @return {@code true} for {@link #SIZE} and {@link #CLOSED}
	 */
	public boolean prefersSizeOverSpeed() {
		return this == SIZE || this == CLOSED;
	}

	/**
	 * Whether the program may be taken to run on one thread: a thread it starts runs to
	 * its end where the thread running waits or ends, so no function is lowered to be
	 * suspended and resumed, and a thread that would wait for one below it ends the
	 * program by name ({@code .kb/java-frontend.md}, "One thread").
	 * @return {@code true} only for {@link #CLOSED}
	 */
	public boolean assumesOneThread() {
		return this == CLOSED;
	}

	/**
	 * Resolves a {@code --optimize} option value to a level: {@code null} (the flag is
	 * absent) is {@link #DEFAULT}, and so is the empty string (the bare flag, which
	 * cannot take a following-argument value without swallowing the next option). The
	 * optimizer is declined by asking for it — {@code --optimize=off}.
	 * @param value the option value as the CLI parsed it
	 * @return the level
	 * @throws IllegalArgumentException if the value names no level
	 */
	public static OptimizeLevel parse(@Nullable String value) {
		if (value == null || value.isEmpty()) {
			return DEFAULT;
		}
		for (OptimizeLevel level : values()) {
			if (value.equals(level.spelling)) {
				return level;
			}
		}
		throw new IllegalArgumentException("unknown --optimize level '" + value + "' (accepted: " + spellings() + ")");
	}

	/**
	 * The accepted {@code --optimize=} values, comma-separated, for a help text or an
	 * error message.
	 * @return the spelling of every level
	 */
	public static String spellings() {
		return Arrays.stream(values()).map(OptimizeLevel::spelling).collect(Collectors.joining(", "));
	}

}
