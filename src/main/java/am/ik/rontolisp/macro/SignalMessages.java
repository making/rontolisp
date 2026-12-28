package am.ik.rontolisp.macro;

/**
 * Who, besides program code holding a condition value, reads what a signal carries -- the
 * fact {@link LispMacroExpander#expandTopLevelDefinitions} sizes the condition-report
 * runtime by. A text nobody reads is not built: no site carries one and the program has
 * no {@code %signal-text} ({@link #readsErrorText()}, {@link #readsSignalText()}).
 */
public enum SignalMessages {

	/**
	 * Every signal's message is rendered: the interpreter and the JVM, whose exception
	 * answers it to whoever asks. The report renderer is in whenever a condition can be
	 * BUILT, and every printing operator routes a condition through it.
	 */
	RENDERED(true, true),

	/**
	 * As {@link #RENDERED}, but only an error's text is read: a wasm-GC module in
	 * exception-handling mode, whose entry landing pad reports what nothing caught. A
	 * {@code signal} is thrown only at a {@code handler-case} that takes it.
	 */
	ERRORS_RENDERED(true, false),

	/**
	 * As {@link #RENDERED}, but no text is read: a wasm-GC module in exception-handling
	 * mode whose standard error is a sink ({@code --no-wasi}). Its handlers hold
	 * conditions, and an uncaught one is a bare trap.
	 */
	HANDLED(false, false),

	/**
	 * No signal's message is ever read: a wasm-GC module outside exception-handling mode,
	 * where an uncaught condition is a bare trap, or one whose standard error is a sink
	 * ({@code --no-wasi}) and whose handlers hold no condition. The renderer's one
	 * consumer is a printing operator handed a condition value, so it is in only when
	 * program code can HOLD one.
	 */
	LAZY(false, false),

	/**
	 * The one reader outside program code is the entry function's uncaught report: a
	 * wasm-GC module with no catching form that {@code --report-locations} gave the
	 * report anyway. The renderer is in whenever a condition can be built -- the report
	 * renders every one that escapes -- but a printing operator routes through it only
	 * when program code can hold one, and the simple-condition report keeps no arm for a
	 * function control no site can supply.
	 */
	ENTRY_REPORT(true, false);

	private final boolean readsErrorText;

	private final boolean readsSignalText;

	SignalMessages(boolean readsErrorText, boolean readsSignalText) {
		this.readsErrorText = readsErrorText;
		this.readsSignalText = readsSignalText;
	}

	/**
	 * Whether something reads the text of an {@code error} nothing caught.
	 * @return whether an error's site carries what its instance does not say
	 */
	public boolean readsErrorText() {
		return this.readsErrorText;
	}

	/**
	 * As {@link #readsErrorText()}, of a {@code signal}.
	 * @return whether a {@code signal}'s site carries what its instance does not say
	 */
	public boolean readsSignalText() {
		return this.readsSignalText;
	}

}
