package am.ik.rontolisp;

import java.util.Arrays;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * The default renderers' shared cycle guard: the values the CURRENT thread is rendering,
 * outermost first, plus the depth cap that bounds the render stack. An instance, a cons
 * chain or a general array opens one frame when its rendering begins; a value already on
 * the path -- or the frame that would open past {@link #MAX_RENDER_DEPTH} -- prints as
 * {@code "#"}, CL's {@code *print-level*} cutoff marker, instead of recursing without
 * end. The check is IDENTITY along the current path, not equality and not "rendered
 * before": the same value reachable twice on a finite path still renders twice.
 * <p>
 * One mechanism, three arms: {@link LispInstance#render}, {@link LispCons}'s renderer and
 * the array renderers ({@link LispArray}, the packed vectors) all share this path, so a
 * cycle threading through any mix of them is caught by whichever arm re-enters. The JVM
 * backend's emitted twin is the {@code _renderPath}/{@code _renderDepth} static pair, the
 * WASM backends' the two printer module globals -- the same cap, the same marker, so the
 * four renderings stay byte-identical.
 */
public final class RenderCycleGuard {

	/**
	 * The render-frame depth the default renderers will open before writing {@code #}
	 * instead -- the guard's capacity, and the bound on the render stack for a deep
	 * FINITE nest too.
	 */
	public static final int MAX_RENDER_DEPTH = 256;

	/** The values the CURRENT thread is rendering, outermost first. */
	private static final ThreadLocal<RenderPath> RENDER_PATH = ThreadLocal.withInitial(RenderPath::new);

	private static final class RenderPath {

		private @Nullable Object[] path = new @Nullable Object[MAX_RENDER_DEPTH];

		private int depth;

		/**
		 * The depth no frame opens past: {@link #MAX_RENDER_DEPTH} outside
		 * {@link RenderCycleGuard#readBack(Supplier)}.
		 */
		private int cap = MAX_RENDER_DEPTH;

		/** Whether {@link RenderCycleGuard#readBack(Supplier)} is rendering. */
		private boolean readBack;

		/** The labels of the form {@link RenderCycleGuard#readBack} renders, if any. */
		private @Nullable ReadBackLabels labels;

		/**
		 * Whether a list a token {@code quote} or {@code function} heads prints whole.
		 */
		private boolean tokensWhole;

	}

	private RenderCycleGuard() {
	}

	/**
	 * Opens a render frame for {@code value}. Answers false -- and opens nothing -- when
	 * the value is already on the current rendering path or the depth cap is reached; the
	 * caller then prints {@code "#"} and must NOT call {@link #exit()}.
	 * @param value the instance, cons or array whose rendering begins
	 * @return whether the frame was opened
	 */
	public static boolean enter(Object value) {
		RenderPath rp = RENDER_PATH.get();
		for (int i = 0; i < rp.depth; i++) {
			if (rp.path[i] == value) {
				return false;
			}
		}
		if (rp.depth == rp.cap) {
			return false;
		}
		if (rp.depth == rp.path.length) {
			rp.path = Arrays.copyOf(rp.path, rp.depth * 2);
		}
		rp.path[rp.depth++] = value;
		return true;
	}

	/** Closes the frame the matching successful {@link #enter(Object)} opened. */
	public static void exit() {
		RenderPath rp = RENDER_PATH.get();
		rp.path[--rp.depth] = null;
	}

	/**
	 * Renders on the current thread a text the reader must read back -- the IR
	 * {@code --dump-ir} prints, never a program's output, which the four backends render
	 * alike. There is no depth cap: a finite nest of any depth prints whole, where a nest
	 * cut at the cap is no Lisp; a value already on the path still prints as {@code "#"}.
	 * And a code point the UTF-8 output cannot carry, a lone surrogate, is spelled so it
	 * reads back ({@link #readingBack()}), where the encoder would write {@code ?}.
	 * @param <T> what the rendering answers
	 * @param render the rendering
	 * @return what it answered
	 */
	public static <T> T readBack(Supplier<T> render) {
		return readBack(render, null, true);
	}

	/**
	 * {@link #readBack(Supplier)} of one form with the labels of its shared nodes: a node
	 * the form's literal data reaches more than once prints {@code #n=} the first time
	 * and {@code #n#} from then on, so the reader gives back one object and a circle
	 * closes ({@link ReadBackLabels}).
	 * @param <T> what the rendering answers
	 * @param render the rendering
	 * @param labels the form's labels, or {@code null} to print every node where it is
	 * reached
	 * @param tokensAreCls whether a token {@code quote} or {@code function} is
	 * {@code cl}'s where the text is read. The abbreviation of a list of two one heads
	 * reads back as {@code cl}'s ({@link ReaderSymbols}), so where the token is another
	 * symbol only a list the reader itself wrote so is abbreviated
	 * @return what it answered
	 */
	public static <T> T readBack(Supplier<T> render, @Nullable ReadBackLabels labels, boolean tokensAreCls) {
		RenderPath rp = RENDER_PATH.get();
		int cap = rp.cap;
		boolean readBack = rp.readBack;
		ReadBackLabels outer = rp.labels;
		boolean tokensWhole = rp.tokensWhole;
		rp.cap = Integer.MAX_VALUE;
		rp.readBack = true;
		rp.labels = labels;
		rp.tokensWhole = !tokensAreCls;
		try {
			return render.get();
		}
		finally {
			rp.cap = cap;
			rp.readBack = readBack;
			rp.labels = outer;
			rp.tokensWhole = tokensWhole;
		}
	}

	/**
	 * Whether a list of two the symbol heads may print as the reader's abbreviation.
	 * @param head a {@code quote} or a {@code function}
	 * @return whether the abbreviation reads back as the symbol
	 */
	static boolean abbreviates(LispSymbol head) {
		return !RENDER_PATH.get().tokensWhole || ReaderSymbols.contains(head);
	}

	/**
	 * The labels of the form the current thread renders to be read back.
	 * @return the labels, or {@code null} outside
	 * {@link #readBack(Supplier, ReadBackLabels, boolean)}
	 */
	static @Nullable ReadBackLabels labels() {
		return RENDER_PATH.get().labels;
	}

	/**
	 * Whether the current thread renders inside {@link #readBack}.
	 * @return whether a lone surrogate is to be spelled so it reads back
	 */
	public static boolean readingBack() {
		return RENDER_PATH.get().readBack;
	}

}
