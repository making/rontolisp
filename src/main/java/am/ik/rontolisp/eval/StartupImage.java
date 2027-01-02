package am.ik.rontolisp.eval;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import am.ik.rontolisp.ClConstants;
import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispComplex;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispRatio;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispDoubleFloatArray;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispIntVector;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSingleFloatArray;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.CompileProgress;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.compiler.FunctionDesignators;
import am.ik.rontolisp.compiler.ReadBeforeStore;
import am.ik.rontolisp.java.JavaMonitors;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.NameCounter;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * A lowered Java program's start-up -- its top-level forms, its static initialization and
 * {@code main} -- run where the program is compiled, and the program handed on as the
 * definitions plus the heap that start-up left: what a {@code --no-wasi} module at
 * {@code --optimize=closed}, or a component, starts from instead of running it again
 * ({@code .kb/startup-image.md}).
 *
 * <p>
 * The start-up runs in the interpreter over the program's own forms, read and lowered for
 * the module, with the module's answers where the two differ: a lock is nothing on one
 * thread, and its clock reads the build's time ({@code SOURCE_DATE_EPOCH} or the
 * machine's) at one reading. How much of its host the run may take is {@link Level}:
 * under {@link Level#AUTO}, the rule, a question of the environment, the arguments, the
 * files or the zone stops there as entropy does, and a start-up that reads the clock runs
 * twice at two readings, the image kept where the heaps are equal ({@link ClockCheck}); a
 * clock-dependent image is declined naming where, or kept with a warning under
 * {@link Level#ALL}. {@link Level#CONFIG} and {@link Level#ALL} answer the environment,
 * the arguments, the files and the zone as a host granting nothing does (the build's),
 * and what the start-up made of those answers stays in the module whatever the host it
 * runs under grants. What else a module reads of its host as it starts -- entropy, input,
 * a host call -- has no answer here: the run stops, and the program is handed on as it
 * came (the reason in {@link Outcome#declined}). So does a heap holding a value this
 * class cannot make again. What the start-up wrote is written again as the module starts,
 * in order.
 *
 * <p>
 * The heap becomes {@code startup-image.lisp}'s decoder over a vector of bytes, a vector
 * of atoms, the program's literals of the heap's strings and the makers of its closures;
 * a string the start-up made is a copy of the string of its text, two strings joined or
 * characters of the one text the image holds of its own, and an instance is made by the
 * tag {@code %startup-new} names it by. Each global the program defines is set from it. A
 * closure is made by its own {@code lambda} form given what it captured: a form the
 * start-up's top-level forms held moves into the maker, one a definition holds becomes a
 * function both the definition and the maker call.
 *
 * <p>
 * Whether the module is the smaller for it is not answered here: the heap is bytes of the
 * module too, and what the backend makes of either program is the backend's to say. The
 * compiler compiles both and keeps the smaller module ({@link #sized(Level)},
 * {@code cli/WasmSourceCompiler}).
 */
public final class StartupImage {

	/**
	 * How much a Java program's start-up may take from its host where it runs at compile
	 * time ({@code -Drontolisp.startup-image}, {@link #parse}).
	 */
	public enum Level {

		/**
		 * The rule: a component's environment, arguments, files and zone end the run; a
		 * {@code --no-wasi} module's are its own, none, as under {@link #CONFIG}. The
		 * clock is kept where a second run at another reading shows the image does not
		 * depend on it but through values the module writes again from its own clock as
		 * it starts ({@link ClockCheck}).
		 */
		AUTO,

		/**
		 * The environment, the arguments, the files and the zone are the build's (a host
		 * granting nothing); the clock as in {@link #AUTO}, a clock-dependent image
		 * declined with a warning naming where.
		 */
		CONFIG,

		/**
		 * As {@link #CONFIG}, and a clock-dependent image is kept, with a warning naming
		 * where, whatever its module's size.
		 */
		ALL,

		/** No start-up runs where the program is compiled. */
		OFF;

		/**
		 * Parses a level: {@code auto}, {@code config}, {@code all}, {@code off}, and the
		 * former switch's {@code true} for {@code all} and {@code false} for {@code off}.
		 * @param value the text
		 * @return the level
		 * @throws IllegalArgumentException where the text names none
		 */
		public static Level parse(String value) {
			return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
				case "auto" -> AUTO;
				case "config" -> CONFIG;
				case "all", "true" -> ALL;
				case "off", "false" -> OFF;
				default -> throw new IllegalArgumentException(
						"startup image level: expected auto, config, all or off (or true / false): " + value);
			};
		}

		/**
		 * Whether the level asks for the start-up to run where the program is compiled,
		 * where {@link #AUTO} is the rule nobody asked for: a start-up left to its module
		 * is then said, whatever left it there ({@link StartupImage#leftToTheModule}).
		 * @return whether it is {@link #CONFIG} or {@link #ALL}
		 */
		public boolean asksForIt() {
			return this == CONFIG || this == ALL;
		}

	}

	/** The property naming the level ({@code -Drontolisp.startup-image}). */
	public static final String LEVEL_PROPERTY = "rontolisp.startup-image";

	/**
	 * The level {@code -Drontolisp.startup-image} names, {@link Level#AUTO} where it is
	 * unset.
	 * @return the level
	 */
	public static Level level() {
		String value = System.getProperty(LEVEL_PROPERTY);
		return value == null || value.isBlank() ? Level.AUTO : Level.parse(value);
	}

	/**
	 * Says, as the build's warning, that a start-up runs where the module starts and not
	 * where the program is compiled.
	 * @param component whether the module is a component
	 * @param reason what left it there
	 */
	public static void leftToTheModule(boolean component, String reason) {
		CompileWarnings.note("warning: the start-up runs where the " + (component ? "component" : "module")
				+ " starts, not where it is compiled: " + reason);
	}

	/**
	 * Whether the image folds what its heap decides
	 * ({@code -Drontolisp.startup-image.fold}, on with the image): an arm no run takes, a
	 * function no kept code names, a global no kept code reads ({@link StartupFold}).
	 */
	private static final boolean FOLD = !"false".equals(System.getProperty("rontolisp.startup-image.fold"));

	/**
	 * Whether the module of a start-up run here is kept only where it is the smaller one
	 * ({@code .kb/startup-image.md}): under {@link Level#AUTO} and {@link Level#CONFIG},
	 * while the image is folded; {@link Level#ALL} keeps it whatever its size.
	 * @param level the level
	 * @return whether the two modules are compiled and the smaller kept
	 */
	public static boolean sized(Level level) {
		return FOLD && (level == Level.AUTO || level == Level.CONFIG);
	}

	/**
	 * Whether the fold evaluates here a call of constants of the run time's readers of
	 * the lowering's tables and of the built-ins reading a text
	 * ({@code -Drontolisp.startup-image.fold.constants}, on with the fold): its answer
	 * the walk's ({@code StartupFold.constantCall}).
	 */
	private static final boolean CONSTANTS = !"false"
		.equals(System.getProperty("rontolisp.startup-image.fold.constants"));

	/** Makes each trap of the fold an error naming what the fold decided there. */
	private static final boolean TRACE = Boolean.getBoolean("rontolisp.startup-image.fold.trace");

	/** Prints why a start-up was not frozen and what was, on standard error. */
	private static final boolean DEBUG = Boolean.getBoolean("rontolisp.startup-image.debug");

	/**
	 * How many function calls and loop steps a start-up may take where it is compiled
	 * ({@code -Drontolisp.startup-image.run.budget-steps}): one that has not ended by
	 * then is left to run where the module starts. A count rather than a time, so that a
	 * loaded machine compiles what a quiet one does; about a minute's run on a JVM
	 * ({@code .kb/startup-image.md}, "The run").
	 */
	private static final long RUN_BUDGET_STEPS = Long.getLong("rontolisp.startup-image.run.budget-steps", 60_000_000L);

	private static final String RONTOLISP = "RONTOLISP::";

	private static final String CLOSURE_PREFIX = RONTOLISP + "%STARTUP-CLOSURE-";

	/** The global of the table {@code String.intern()} answers from (java.lisp). */
	private static final String INTERNED = RONTOLISP + "%JAVA-INTERNED";

	/**
	 * The global of the table {@code System.identityHashCode} answers from (java.lisp).
	 */
	private static final String IDENTITIES = RONTOLISP + "%JAVA-IDENTITIES";

	/** The global of the last number {@link #IDENTITY_NUMBER} gave (java.lisp). */
	private static final String IDENTITY_COUNT = RONTOLISP + "%JAVA-IDENTITY-COUNT";

	/** What answers an object's number of {@link #IDENTITIES}, or gives it the next. */
	private static final String IDENTITY_NUMBER = RONTOLISP + "%JAVA-IDENTITY-NUMBER";

	/**
	 * The flush of buffered socket output {@code SocketsLibrary} appends at a served
	 * component's end: the one form after the entry that is no definition.
	 */
	private static final String END_FLUSH = RONTOLISP + "%SOCK-FLUSH-ALL";

	/** The function {@code sockets.lisp} registers every socket with. */
	private static final String SOCK_REGISTER = RONTOLISP + "%SOCK-REGISTER";

	// The kinds of object the decoder makes (startup-image.lisp, %startup-make).
	private static final int CONS = 0;

	private static final int VECTOR = 1;

	/**
	 * A string the program's literal of its text is: the next of the literals' vector.
	 */
	private static final int LITERAL = 2;

	private static final int INSTANCE = 3;

	private static final int HASH_TABLE = 4;

	private static final int CLOSURE = 5;

	private static final int PACKED = 6;

	private static final int FILL_VECTOR = 7;

	private static final int FILL_STRING = 8;

	private static final int DOUBLES = 9;

	private static final int TYPED = 10;

	/** A string a run made: a copy of a literal of its text. */
	private static final int COPY = 11;

	/** A string a run made: the concatenation of two literals' texts. */
	private static final int CONCAT = 12;

	/** A string a run made: characters of the text the image holds of its own. */
	private static final int SLICE = 13;

	/**
	 * A string the program's literal of its text is, where no code of the module spells
	 * the text: the characters of the pieces' text after the piece made before, by its
	 * length -- a number of the bytes where a literal of the vector is some ten bytes of
	 * code that build it.
	 */
	private static final int PIECE = 14;

	/**
	 * A simple vector ending in two nils or more, made as {@link #VECTOR} and filled with
	 * its elements up to the last that is not nil, by their count: a Java map's table is
	 * mostly empty buckets.
	 */
	private static final int SHORT_VECTOR = 15;

	/** The longest head several computed strings are looked up as beginning with. */
	private static final int PIECE_HEAD_LIMIT = 96;

	/** The longest tail a computed string is looked up as ending with. */
	private static final int PIECE_TAIL_LIMIT = 96;

	/** What two parts cost a computed string over one, in characters. */
	private static final int CUT_COST = 6;

	// A value's two low bits (startup-image.lisp, %startup-value).
	private static final int TAG_OBJECT = 0;

	private static final int TAG_INTEGER = 1;

	private static final int TAG_ATOM = 2;

	private static final int TAG_CONSTANT = 3;

	// The constants a TAG_CONSTANT value names.
	private static final int CONSTANT_NIL = 0;

	private static final int CONSTANT_T = 1;

	private static final int CONSTANT_STANDARD_OUTPUT = 2;

	private static final int CONSTANT_ERROR_OUTPUT = 3;

	private static final int CONSTANT_STANDARD_INPUT = 4;

	/**
	 * The first TAG_CONSTANT number past the constants: one of the hot objects by its
	 * place among them, then a string by how far it is from the string named before
	 * (zigzag), past the hot ones.
	 */
	private static final int FAR = 5;

	/**
	 * The counts of hot objects tried, the smallest bytes kept: a string's number is past
	 * them, and one byte holds a TAG_CONSTANT number below 32, so each hot object leaves
	 * the strings one distance fewer that one byte names (spring-boot-webmvc's image is
	 * smallest at 16).
	 */
	private static final int[] HOT_COUNTS = { 0, 4, 8, 12, 16 };

	/**
	 * What the decoder's part reading values far costs a module, in bytes of wasm: the
	 * function, the test before it, the hot objects' indices read and two globals
	 * (measured on spring-boot-webmvc's Worker, 2026-12-16: 461 B).
	 */
	private static final int FAR_DECODER = 480;

	/**
	 * What the decoder's clauses of a {@link #SHORT_VECTOR} cost a module, in bytes of
	 * wasm (measured on spring-boot-webmvc's Worker, 2026-12-16: 450 B, its loop reading
	 * values the inlined value reader).
	 */
	private static final int SHORT_VECTOR_DECODER = 480;

	// The makers of one VECTOR form: the decoder reads (svref (svref makers (ash m -8))
	// (logand m 255)).
	private static final int MAKER_CHUNK = 256;

	/**
	 * How many tags one function making instances tells apart. A function's size is what
	 * an engine charges each call of it against the budget after which it compiles the
	 * function again, optimized (V8, measured): one function of every tag was compiled so
	 * within its first calls, for a tenth of a second.
	 */
	private static final int NEW_CHUNK = 32;

	private static final long INLINE_INTEGER_LIMIT = 1L << 40;

	private static final Set<String> DEFINITIONS = Set.of(LispNames.DEFUN, "ASYNC-DEFUN", LispNames.DEFMACRO,
			LispNames.DEFSTRUCT, LispNames.DEFCLASS, LispNames.DEFGENERIC, LispNames.DEFMETHOD, LispNames.DEFCONSTANT,
			LispNames.DECLAIM, LispNames.DEFTYPE, LispNames.STRUCT_DEFINITION, LispNames.WASM_EXPORT, "WASM-IMPORT",
			LispNames.COMPONENT_IMPORT, "DEFINE-CONDITION", "DEFPACKAGE", "IN-PACKAGE", "PROCLAIM");

	private static final Set<String> GLOBAL_DEFINERS = Set.of(LispNames.DEFVAR, LispNames.DEFPARAMETER);

	private static final Set<String> EFFECTS = Set.of(LispNames.SETQ, LispNames.LET, "LET*");

	private static final Set<String> NIL_BLOCKS = Set.of("DOLIST", "DOTIMES", "DO", "DO*", "LOOP", "PROG", "PROG*",
			"DO-SYMBOLS", "DO-EXTERNAL-SYMBOLS", "DO-ALL-SYMBOLS");

	private StartupImage() {
	}

	/**
	 * What came of a program: the forms the backend compiles, why the start-up still runs
	 * where the program starts when it does, and what the build warns of at every level.
	 *
	 * @param program the program
	 * @param declined why its start-up was not run here, or {@code null} when it was
	 * @param warning what the build warns of whoever asked: {@code declined} itself where
	 * the clock or a defect of the image declined it, what an image kept depends on of
	 * the clock, or {@code null}
	 */
	public record Outcome(List<LispVal> program, @Nullable String declined, @Nullable String warning) {

		/**
		 * An outcome without a warning.
		 * @param program the program
		 * @param declined why its start-up was not run here, or {@code null}
		 */
		public Outcome(List<LispVal> program, @Nullable String declined) {
			this(program, declined, null);
		}

	}

	/**
	 * Runs a lowered Java program's start-up and hands on the program starting from the
	 * heap it left, or the program as it came.
	 * @param program the expanded, spliced and pruned top-level forms of a program a
	 * {@code --no-wasi} module at {@code --optimize=closed} runs
	 * @param features the target's reader features
	 * @return the outcome
	 */
	public static Outcome apply(List<LispVal> program, Features features) {
		return apply(program, features, RUN_BUDGET_STEPS, null, Level.AUTO, 0);
	}

	/**
	 * Runs a lowered Java program's start-up, as {@link #apply(List, Features)}, at a
	 * level and with the clock of a build the caller names.
	 * @param program the expanded, spliced and pruned top-level forms of a program a
	 * {@code --no-wasi} module at {@code --optimize=closed} runs
	 * @param features the target's reader features
	 * @param level how much of its host the start-up may take
	 * @param sourceDateEpoch the build's clock as {@code SOURCE_DATE_EPOCH} writes it, a
	 * count of seconds since the epoch ({@link #buildClockMillis}), or {@code null} for
	 * the variable of the environment, and the machine's clock where it is not set
	 * @return the outcome
	 */
	public static Outcome apply(List<LispVal> program, Features features, Level level,
			@Nullable String sourceDateEpoch) {
		return apply(program, features, level, sourceDateEpoch, 0);
	}

	/**
	 * Runs a lowered Java program's start-up, as
	 * {@link #apply(List, Features, Level, String)}, the clock check's second run on a
	 * thread of its own beside the first from where the first reads its clock: the
	 * outcome is the same, sooner.
	 * @param program the program
	 * @param features the target's reader features
	 * @param level how much of its host the start-up may take
	 * @param sourceDateEpoch the build's clock, or {@code null}
	 * @param secondRunStackBytes the stack of the second run's thread, the calling
	 * thread's own size, so that it runs as deep there as it would here; 0 for the second
	 * run after the first, on the calling thread
	 * @return the outcome
	 */
	public static Outcome apply(List<LispVal> program, Features features, Level level, @Nullable String sourceDateEpoch,
			long secondRunStackBytes) {
		return apply(program, features, RUN_BUDGET_STEPS,
				sourceDateEpoch != null ? sourceDateEpoch : System.getenv("SOURCE_DATE_EPOCH"), level,
				secondRunStackBytes);
	}

	/**
	 * Runs a program's start-up within a budget.
	 * @param program the program
	 * @param features the target's reader features
	 * @param budgetSteps how many function calls and loop steps the run may take
	 * @return the outcome
	 */
	static Outcome apply(List<LispVal> program, Features features, long budgetSteps) {
		return apply(program, features, budgetSteps, null, Level.AUTO, 0);
	}

	private static Outcome apply(List<LispVal> program, Features features, long budgetSteps,
			@Nullable String sourceDateEpoch, Level level, long secondRunStackBytes) {
		Outcome outcome = attempt(program, features, budgetSteps, sourceDateEpoch, level, secondRunStackBytes);
		if (outcome.declined() != null) {
			said(() -> "declined: " + outcome.declined());
		}
		return outcome;
	}

	/**
	 * Says a line of what came of a start-up to whoever asks for the details of the
	 * compile ({@link CompileProgress#detail}), and on standard error under
	 * {@code -Drontolisp.startup-image.debug=true}.
	 * @param line makes the line, where it is said
	 */
	public static void said(Supplier<String> line) {
		CompileProgress.detail(line);
		if (DEBUG) {
			System.err.println("startup-image: " + line.get());
		}
	}

	private static Outcome attempt(List<LispVal> program, Features features, long budgetSteps,
			@Nullable String sourceDateEpoch, Level level, long secondRunStackBytes) {
		int entry = -1;
		for (int i = program.size() - 1; i >= 0; i--) {
			if (isJavaEntry(program.get(i))) {
				entry = i;
				break;
			}
		}
		if (entry < 0) {
			return new Outcome(program, "no Java entry form");
		}
		for (int i = entry + 1; i < program.size(); i++) {
			LispVal form = program.get(i);
			if (features.contains(Features.COMPONENT) && i == program.size() - 1 && isEndFlush(form)) {
				// the flush SocketsLibrary appends at a served component's end: nothing
				// is buffered where the start-up made no socket, and one that makes one
				// ends the run (Run.registering)
				continue;
			}
			if (!isDefinition(form)) {
				return new Outcome(program, "a form after the entry is no definition: " + head(form));
			}
		}
		for (int i = 0; i < entry; i++) {
			LispVal form = program.get(i);
			if (isDefinition(form) || isGlobalDefiner(form)) {
				continue;
			}
			// What the start-up's top-level forms do is what the image holds, so they
			// are left out of the program: only the kinds that set globals and nothing
			// else, an assignment and a let over assignments.
			if (!EFFECTS.contains(String.valueOf(member(form)))) {
				return new Outcome(program, "a top-level form of the kind " + head(form));
			}
			if (containsDefinition(form)) {
				return new Outcome(program, "a top-level form defines inside it: " + head(form));
			}
		}
		CompileProgress.stage("running the program's start-up");
		Run run = new Run(features, sourceDateEpoch, level);
		SecondRun second = secondRunStackBytes > 0
				? new SecondRun(run, program, entry, budgetSteps, secondRunStackBytes) : null;
		if (second != null) {
			second.start();
		}
		long started = System.nanoTime();
		String stopped = run.evaluate(program, entry, budgetSteps);
		if (stopped != null || !run.clockRead) {
			// declined, or no clock read: no second run is wanted, and the one started
			// ends by itself
			if (second != null) {
				second.abandon();
			}
		}
		if (stopped != null) {
			return new Outcome(program, stopped);
		}
		long ran = (System.nanoTime() - started) / 1_000_000;
		// what the fold reads of the program alone, made beside the clock check and the
		// image's own indexing
		PreparedAhead prepared = FOLD && secondRunStackBytes > 0 ? PreparedAhead.start(program, secondRunStackBytes)
				: null;
		String clockWarning = null;
		List<Restamp> restamps = List.of();
		List<Remake> remakes = List.of();
		if (run.clockRead) {
			CompileProgress.stage("running the start-up at another time, to see what depends on the clock");
			Clocked clocked = clockDependence(run, second, program, entry, budgetSteps);
			String depends = clocked.differences().isEmpty() ? null : String.join("; ", clocked.differences());
			said(() -> depends != null ? "the start-up read the clock; " + depends : clocked.restamps().isEmpty()
					? "the start-up read the clock; the image does not depend on it"
					: "the start-up read the clock; the image depends on it only through " + clocked.restamps().size()
							+ " values written again where an instance starts: "
							+ String.join("; ", clocked.restamps().stream().map(Restamp::said).toList())
							+ (clocked.remakes().isEmpty() ? "" : ", and " + clocked.remakes().size()
									+ " objects made again of them: "
									+ String.join("; ", clocked.remakes().stream().map(Remake::said).toList())));
			if (depends != null) {
				String reason = "the start-up depends on the clock: " + depends;
				if (level != Level.ALL) {
					return new Outcome(program, reason, reason);
				}
				clockWarning = reason;
			}
			else {
				restamps = clocked.restamps();
				remakes = clocked.remakes();
			}
		}
		CompileProgress.stage("writing the objects the start-up left into the program");
		try {
			Image image = new Image(run, program, entry, restamps, remakes);
			image.preparedAhead = prepared;
			List<LispVal> rewritten = JavaMonitors.unwaiting(image.rewrite(),
					FunctionDesignators::callsComputedDesignator, name -> JavaLibrary.definition(name, features));
			said(() -> "the start-up ran " + ran + " ms; " + image.summary());
			return new Outcome(rewritten, null, clockWarning);
		}
		catch (Declined declined) {
			return new Outcome(program, declined.getMessage());
		}
		catch (RuntimeException | StackOverflowError ex) {
			// A defect of the image's own, and said so: the program is whole as it came.
			String reason = "the heap it left could not be written (" + ex + ")";
			return new Outcome(program, reason, reason);
		}
	}

	/**
	 * The program resolved for the fold ({@link StartupFold.Prepared}) on a thread of its
	 * own, from where the start-up has run: it reads the program alone and nothing the
	 * calling thread keeps for itself (source positions, name counts), so it is made
	 * beside the clock check and the image's indexing and waited for where the fold
	 * starts. Where no thread can be made, or the resolution fails, the fold makes it
	 * itself, and fails as it did.
	 */
	private static final class PreparedAhead implements Runnable {

		private final List<LispVal> program;

		private final Thread thread;

		private volatile StartupFold.@Nullable Prepared prepared;

		private PreparedAhead(List<LispVal> program, long stackBytes) {
			this.program = program;
			this.thread = new Thread(null, this, "rontolisp-startup-fold-prepared", stackBytes);
			// a start-up declined later does not wait for it
			this.thread.setDaemon(true);
		}

		static @Nullable PreparedAhead start(List<LispVal> program, long stackBytes) {
			try {
				PreparedAhead ahead = new PreparedAhead(program, stackBytes);
				ahead.thread.start();
				return ahead;
			}
			catch (Throwable ex) {
				// no thread to be had: the fold makes it
				return null;
			}
		}

		@Override
		public void run() {
			try {
				this.prepared = new StartupFold.Prepared(this.program);
			}
			catch (Throwable ex) {
				// left to the fold, which fails as it did
			}
		}

		/** Waits for the thread: what it made, or {@code null}. */
		StartupFold.@Nullable Prepared await() {
			boolean interrupted = false;
			while (true) {
				try {
					this.thread.join();
					break;
				}
				catch (InterruptedException ex) {
					interrupted = true;
				}
			}
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
			return this.prepared;
		}

	}

	/**
	 * What a second run of the same program at another reading of the clock left, against
	 * the first, without the recorded output (what the start-up wrote is not part of the
	 * heap).
	 *
	 * @param differences the first objects that differ but by a value written again where
	 * an instance starts, by class and field path; none where the image does not depend
	 * on the clock but through those
	 * @param restamps the values the module writes again from its own clock as it starts
	 * @param remakes the objects the module makes again of those values, after them
	 */
	private record Clocked(List<String> differences, List<Restamp> restamps, List<Remake> remakes) {
	}

	/**
	 * Whether the heap a start-up left depends on the clock: a second run of the same
	 * program at another reading of the clock, compared with the first.
	 * @return what the two runs left apart
	 */
	private static Clocked clockDependence(Run run, @Nullable SecondRun second, List<LispVal> program, int entry,
			long budgetSteps) {
		Run later;
		String stopped;
		long ran;
		if (second != null && second.started()) {
			second.await();
			later = second.later();
			stopped = second.stopped;
			ran = second.ranMillis;
		}
		else {
			later = run.atAnotherClock();
			long started = System.nanoTime();
			stopped = later.evaluate(program, entry, budgetSteps);
			ran = (System.nanoTime() - started) / 1_000_000;
		}
		said(() -> "the second run of the start-up ran " + ran + " ms");
		if (stopped != null) {
			return new Clocked(List.of("a second run at another reading of the clock stopped: " + stopped), List.of(),
					List.of());
		}
		return ClockCheck.differences(run, later, program, entry);
	}

	/**
	 * The clock check's second run on a thread of its own, beside the first: started with
	 * it, before a second run is known to be wanted, so that the two end together, and
	 * waited for where the first has ended having read its clock. It is the run the
	 * calling thread would make after the first: on a stack of the same size, numbering
	 * the names its expansions generate on a count of its own, which the calling thread
	 * takes over where it waits ({@link NameCounter.Fork#countHere}), so that what is
	 * compiled after the two runs is numbered as after one run following the other. Where
	 * the first run is declined, or ends having read no clock, the second is left to end
	 * by itself, told to stop at its next top-level form or reading of its clock, and
	 * nothing of it is counted.
	 */
	private static final class SecondRun {

		private final Run first;

		private final List<LispVal> program;

		private final int entry;

		private final long budgetSteps;

		private final long stackBytes;

		private @Nullable Thread thread;

		private NameCounter.@Nullable Fork names;

		private volatile @Nullable Run later;

		private volatile @Nullable String stopped;

		private volatile @Nullable Throwable thrown;

		private volatile long ranMillis;

		private volatile boolean abandoned;

		SecondRun(Run first, List<LispVal> program, int entry, long budgetSteps, long stackBytes) {
			this.first = first;
			this.program = program;
			this.entry = entry;
			this.budgetSteps = budgetSteps;
			this.stackBytes = stackBytes;
		}

		/** Starts the run: called on the first run's thread, before the first run. */
		void start() {
			long forking = System.nanoTime();
			SourceProvenance.Fork positions = SourceProvenance.fork();
			CompileWarnings.Fork warnings = CompileWarnings.fork();
			NameCounter.Fork names = LispMacroExpander.forkNameCounters();
			this.names = names;
			said(() -> "the second run of the start-up starts beside the first ("
					+ (System.nanoTime() - forking) / 1_000_000 + " ms to hand it the source positions)");
			try {
				Thread thread = new Thread(null, () -> positions.run(() -> warnings.run(() -> names.run(() -> {
					long started = System.nanoTime();
					try {
						Run later = this.first.atAnotherClock();
						this.later = later;
						later.abandoned = this.abandoned;
						this.stopped = later.evaluate(this.program, this.entry, this.budgetSteps);
					}
					catch (Throwable ex) {
						this.thrown = ex;
					}
					this.ranMillis = (System.nanoTime() - started) / 1_000_000;
					return null;
				}))), "rontolisp-startup-second-run", this.stackBytes);
				// a first run declined later does not wait for it
				thread.setDaemon(true);
				thread.start();
				this.thread = thread;
			}
			catch (Throwable ex) {
				// no thread to be had: the second run follows the first on its thread
			}
		}

		boolean started() {
			return this.thread != null;
		}

		/**
		 * Waits for the run, and counts the names it numbered on the calling thread. What
		 * it threw that an evaluation does not catch is thrown here.
		 */
		void await() {
			Thread thread = Objects.requireNonNull(this.thread);
			boolean interrupted = false;
			while (true) {
				try {
					thread.join();
					break;
				}
				catch (InterruptedException ex) {
					interrupted = true;
				}
			}
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
			Objects.requireNonNull(this.names).countHere();
			Throwable thrown = this.thrown;
			if (thrown instanceof RuntimeException runtime) {
				throw runtime;
			}
			if (thrown instanceof Error error) {
				throw error;
			}
		}

		Run later() {
			return Objects.requireNonNull(this.later);
		}

		/**
		 * Tells a run in flight to stop: the first was declined, and nothing reads it.
		 */
		void abandon() {
			this.abandoned = true;
			Run later = this.later;
			if (later != null) {
				later.abandoned = true;
			}
		}

	}

	/**
	 * The monotonic reading of the clock check's second run on a component: past what 32
	 * bits count of seconds, and apart, in each unit the clock is kept in, from any
	 * difference of two epoch readings (at most some 70 years where a build's clock is
	 * past 1970), so that no value is the reading of both clocks.
	 */
	private static final long OTHER_MONO_NANOS = 3_217_123_456_789_012_345L;

	/**
	 * The units of a reading a value of the heap may be kept in, in nanoseconds:
	 * nanoseconds, milliseconds, seconds.
	 */
	private static final long[] CLOCK_UNITS = { 1L, 1_000_000L, 1_000_000_000L };

	/**
	 * Another reading of the epoch clock than the one given, differing from it in every
	 * calendar field -- year, month, day, weekday, hour, minute, second, millisecond --
	 * as UTC tells them, and in its microseconds and nanoseconds, more than a year later
	 * and past what 32 bits count of seconds (2038-01-19), so that a value that is the
	 * reading in a unit is told by how far apart the two runs leave it, and one kept in
	 * 32 bits wraps. Its milliseconds, microseconds and nanoseconds are the first's plus
	 * 567, 345 and 123, each modulo 1000, so that the nanoseconds of its second at one
	 * precision are not those at another, nor what a value of a few of their digits makes
	 * -- and, from a first reading of whole seconds, not the milliseconds' nanoseconds of
	 * {@link #OTHER_MONO_NANOS}'s second (789), which a component's monotonic clock reads
	 * beside it: one value of both clocks is neither's.
	 * @param unixNanos the reading, epoch nanoseconds
	 * @return the other reading, epoch nanoseconds
	 */
	static long otherClockNanos(long unixNanos) {
		java.time.ZonedDateTime first = java.time.Instant.ofEpochMilli(Math.floorDiv(unixNanos, 1_000_000L))
			.atZone(java.time.ZoneOffset.UTC);
		int year = Math.max(first.getYear() + 2, 2039);
		int month = first.getMonthValue() % 12 + 1;
		int day = otherDay(year, month, first.getDayOfWeek(), first.getDayOfMonth());
		long below = Math.floorMod(unixNanos, 1_000_000L);
		int millis = (first.getNano() / 1_000_000 + 567) % 1000;
		long micros = (below / 1000 + 345) % 1000;
		long nanos = (below % 1000 + 123) % 1000;
		java.time.ZonedDateTime other = java.time.ZonedDateTime.of(year, month, day, (first.getHour() + 1) % 24,
				(first.getMinute() + 1) % 60, (first.getSecond() + 1) % 60, millis * 1_000_000,
				java.time.ZoneOffset.UTC);
		return other.toInstant().toEpochMilli() * 1_000_000L + micros * 1000 + nanos;
	}

	/** The nanoseconds of a second. */
	private static final long SECOND = 1_000_000_000L;

	/**
	 * The precisions the nanoseconds of a reading's second may be kept at, in
	 * nanoseconds: the reading's own, its microseconds', its milliseconds' -- what
	 * {@code Instant.now()}, an instant truncated to microseconds and
	 * {@code Instant.ofEpochMilli} keep.
	 */
	private static final long[] SECOND_PRECISIONS = { 1L, 1_000L, 1_000_000L };

	/**
	 * The nanoseconds of the second a reading is in, at a precision.
	 * @param reading the reading, nanoseconds
	 * @param precision one of {@link #SECOND_PRECISIONS}
	 * @return the nanoseconds, from 0 to 999,999,999
	 */
	static long ofSecond(long reading, long precision) {
		return Math.floorMod(Math.floorDiv(reading, precision), SECOND / precision) * precision;
	}

	private static int otherDay(int year, int month, java.time.DayOfWeek weekday, int day) {
		int length = java.time.YearMonth.of(year, month).lengthOfMonth();
		for (int candidate = 1; candidate <= length; candidate++) {
			if (candidate != day && java.time.LocalDate.of(year, month, candidate).getDayOfWeek() != weekday) {
				return candidate;
			}
		}
		return day == 1 ? 2 : 1;
	}

	/**
	 * Where a value of the heap is held: a slot of an instance, the car of a cons, or a
	 * global.
	 *
	 * @param holder the instance or the cons, or {@code null} for a global
	 * @param cell the slot's index, or {@link #CAR}
	 * @param global the global's name as the program spells it, or {@code null}
	 */
	record Place(@Nullable LispVal holder, int cell, @Nullable String global) {

		/** The cell of a cons's car. */
		static final int CAR = 0;

	}

	/**
	 * A value of the heap the start-up left that is its clock's reading in a unit plus a
	 * constant -- told by the two runs of the clock check leaving it apart by exactly the
	 * two readings' difference in that unit, or in 32 bits by that difference's -- or the
	 * nanoseconds of the reading's second at a precision, what each run read
	 * ({@link #ofSecond}: an {@code Instant}'s beside its seconds), which the module
	 * writes again where it starts, from its own reading: what the start-up leaves where
	 * an instance starts.
	 *
	 * @param place where the value is
	 * @param monotonic whether the reading is the monotonic clock's (a component's
	 * {@code %nano-time}), else the epoch's
	 * @param unit the nanoseconds of the unit: 1, 1,000,000 or 1,000,000,000; of the
	 * precision where {@code second}
	 * @param offset the value less the reading in the unit, at the first run; 0 where
	 * {@code second}
	 * @param int32 whether the value is kept in 32 bits (a Java {@code int}), so written
	 * as one: the reading plus the offset in 32 bits, as the program's own cast is
	 * @param second whether the value is the nanoseconds of the reading's second at the
	 * precision {@code unit}, not the reading in that unit
	 * @param path the place said, for what the build says
	 * @param derivation the integer operations both runs made the value of their reading
	 * by ({@link ClockDerivation}), where it is no reading in a unit: the module computes
	 * them of its own (the unit 1, no offset); else {@code null}
	 */
	record Restamp(Place place, boolean monotonic, long unit, long offset, boolean int32, boolean second, String path,
			ClockDerivation.@Nullable Node derivation) {

		String said() {
			if (this.derivation != null) {
				return this.path + " (" + (this.monotonic ? "monotonic " : "") + this.derivation.said() + ")";
			}
			String unitSaid = this.unit == 1L ? "ns"
					: this.unit == 1_000L ? "us" : this.unit == 1_000_000L ? "ms" : "s";
			return this.path + " (" + (this.monotonic ? "monotonic " : "")
					+ (this.second ? "nanoseconds of the second in " : "") + unitSaid
					+ (this.offset != 0 ? (this.offset > 0 ? " + " : " - ") + Math.abs(this.offset) : "")
					+ (this.int32 ? ", 32 bits" : "") + ")";
		}

		/** The form of the reading this value is made of. */
		Form form() {
			return new Form(this.second, this.unit);
		}

		/** Whether another run of the check found the same value at the same place. */
		boolean sameAs(Restamp other) {
			return this.place.holder() == other.place.holder() && this.place.cell() == other.place.cell()
					&& Objects.equals(this.place.global(), other.place.global()) && this.monotonic == other.monotonic
					&& this.unit == other.unit && this.offset == other.offset && this.int32 == other.int32
					&& this.second == other.second && (this.derivation == null ? other.derivation == null
							: other.derivation != null && this.derivation.same(other.derivation));
		}

	}

	/**
	 * An object of the heap the start-up left that the library computed of a reading of
	 * the clock held in one of its cells -- a calendar, whose fields are its instant's
	 * ({@link StartupBuiltins#CALENDAR}): the two runs of the clock check leave it apart
	 * beyond that cell, and the second run's object given the first's reading by the
	 * library's function is the first's, nothing else of the heap changed. The module
	 * calls that function with the object and what the cell holds, after it has written
	 * the cell again from its own clock.
	 *
	 * @param object the object
	 * @param cell the cell of the reading, a re-stamp
	 * @param function the library's function, as the program names it
	 * @param path the place said, for what the build says
	 */
	record Remake(LispInstance object, int cell, String function, String path) {

		String said() {
			return this.path + " (" + this.function + ")";
		}

	}

	/**
	 * A form of a reading in nanoseconds: the reading in a unit, or the nanoseconds of
	 * its second at a precision ({@link #ofSecond}).
	 *
	 * @param second whether the nanoseconds of the second
	 * @param unit the unit, or the precision, in nanoseconds
	 */
	record Form(boolean second, long unit) {

		/** The form of a reading, the reading a form of nanoseconds. */
		LispVal of(LispVal reading) {
			LispVal inUnit = this.unit == 1 ? reading
					: list(new LispSymbol(LispNames.FLOOR), reading, new LispInteger(this.unit));
			if (!this.second) {
				return inUnit;
			}
			LispVal ofSecond = list(new LispSymbol(LispNames.MOD), inUnit, new LispInteger(SECOND / this.unit));
			return this.unit == 1 ? ofSecond
					: list(new LispSymbol(LispNames.MUL), ofSecond, new LispInteger(this.unit));
		}

	}

	/**
	 * Compares the heap one run of a start-up left with the heap a second run leaves: the
	 * program's globals and what they reach, the recorded output left out. A value two
	 * readings of the clock leave apart by exactly the readings' difference in a unit is
	 * a re-stamp ({@link Restamp}): where an instance's slot, a cons's car or a global
	 * holds it, the module writes it again as it starts. So is an integer both runs made
	 * of their reading by the same integer operations, which the module computes of its
	 * own ({@link ClockDerivation}). A calendar of the library whose instant is such a
	 * value, apart otherwise, is made again of it where the second run's, given the
	 * first's instant by the library's own function, is the first's ({@link Remake}). Any
	 * other difference is named, the first objects that differ by the global they are
	 * reached by and the classes and fields of the path to them
	 * ({@code .kb/startup-image.md}).
	 */
	private static final class ClockCheck {

		private static final int MAX_DIFFERENCES = 3;

		/** The longest path said whole, in characters: the middle is left out past it. */
		private static final int PATH_SHOWN = 240;

		/**
		 * How many calls and loop steps the library's function may take making one object
		 * of the second run again.
		 */
		private static final long REMAKE_STEPS = 100_000L;

		/**
		 * The differences found, but those inside a calendar while it is compared: its
		 * own list then.
		 */
		private List<String> differences = new ArrayList<>();

		private final List<Restamp> restamps = new ArrayList<>();

		/**
		 * The calendars whose instant is a re-stamp and that the runs leave apart
		 * otherwise, each with what differs in it.
		 */
		private final List<Calendar> calendars = new ArrayList<>();

		/**
		 * How many calendars the walk is inside: it goes through one whole, however many
		 * differences it holds.
		 */
		private int inCalendar;

		/**
		 * A calendar of the two runs.
		 *
		 * @param first the first run's
		 * @param second the second run's
		 * @param cell the cell of its instant
		 * @param path the place said
		 * @param differences what the two hold apart beside the instant
		 */
		private record Calendar(LispInstance first, LispInstance second, int cell, String path,
				List<String> differences) {
		}

		/** What made the integers of each run that are made of its readings. */
		private final ClockDerivation firstDerivation;

		private final ClockDerivation secondDerivation;

		private final ArrayDeque<String> steps = new ArrayDeque<>();

		private final IdentityHashMap<LispVal, LispVal> paired = new IdentityHashMap<>();

		private final IdentityHashMap<LispVal, LispVal> reverse = new IdentityHashMap<>();

		/** The two runs' readings, epoch then monotonic: what a re-stamp is told by. */
		private final long[] firstReadings;

		private final long[] secondReadings;

		private ClockCheck(Run first, Run second) {
			// a --no-wasi module's two clocks are one cell its host sets: its monotonic
			// reading is its epoch one
			boolean twoClocks = first.features.contains(Features.COMPONENT);
			this.firstReadings = twoClocks ? new long[] { first.unixNanos, first.monoNanos }
					: new long[] { first.unixNanos };
			this.secondReadings = twoClocks ? new long[] { second.unixNanos, second.monoNanos }
					: new long[] { second.unixNanos };
			this.firstDerivation = first.derivation;
			this.secondDerivation = second.derivation;
		}

		static Clocked differences(Run first, Run second, List<LispVal> program, int entry) {
			ClockCheck check = new ClockCheck(first, second);
			List<String> globals = new ArrayList<>();
			for (int i = 0; i < entry; i++) {
				LispVal form = program.get(i);
				if (isGlobalDefiner(form)) {
					globals.add(((LispSymbol) ((LispCons) ((LispCons) form).cdr()).car()).name());
				}
			}
			check.walk(first, second, globals);
			// the calendars, where nothing else keeps the image out -- and under the
			// debug option whatever does, to say what would be made again
			List<Remake> remakes = !check.calendars.isEmpty() && (check.differences.isEmpty() || DEBUG)
					? check.remade(first, second, globals) : null;
			List<String> differences = new ArrayList<>(check.differences);
			if (remakes == null) {
				for (Calendar calendar : check.calendars) {
					differences.addAll(calendar.differences());
				}
			}
			// under the debug option the walk goes on to the end, and says every
			// difference and every value it would write again
			for (String difference : differences) {
				said(() -> "the clock check: " + difference);
			}
			if (!differences.isEmpty()) {
				for (Restamp restamp : check.restamps) {
					said(() -> "the clock check: a re-stamp: " + restamp.said());
				}
				if (remakes != null) {
					for (Remake remake : remakes) {
						said(() -> "the clock check: made again: " + remake.said());
					}
				}
			}
			return new Clocked(List.copyOf(differences.subList(0, Math.min(MAX_DIFFERENCES, differences.size()))),
					differences.isEmpty() ? List.copyOf(check.restamps) : List.of(),
					differences.isEmpty() && remakes != null ? remakes : List.of());
		}

		/** Compares what the program's globals hold in the two runs. */
		private void walk(Run first, Run second, List<String> globals) {
			// the run time's own tables (the identity hashes, the monitors) hold every
			// object the start-up touched: the program's globals name a difference more
			// directly, and those are walked last
			for (int pass = 0; pass < 2 && !full(); pass++) {
				for (String name : globals) {
					if (bookkeeping(name) != (pass == 1)) {
						continue;
					}
					root(first, second, name);
					if (full()) {
						break;
					}
				}
			}
		}

		/**
		 * Whether the calendars are their instants' and nothing more: each of the second
		 * run's given the first run's instant by the library's own function -- what the
		 * module does with its own, where it starts --, the two heaps are compared again,
		 * and hold apart only what they held apart before, but nothing of a calendar. The
		 * second run's heap is no image's, so it is the one changed.
		 * @return the calendars the module makes again, or {@code null} where one is more
		 * than its instant's
		 */
		private @Nullable List<Remake> remade(Run first, Run second, List<String> globals) {
			List<Remake> remakes = new ArrayList<>();
			for (Calendar calendar : this.calendars) {
				LispVal instant = calendar.first().slot(calendar.cell());
				if (instant == null || second.evaluates(StartupBuiltins.CALENDAR_INSTANT,
						List.of(calendar.second(), instant), REMAKE_STEPS) == null) {
					said(() -> "the clock check: " + StartupBuiltins.CALENDAR_INSTANT + " did not end for "
							+ calendar.path());
					return null;
				}
				remakes.add(new Remake(calendar.first(), calendar.cell(), StartupBuiltins.CALENDAR_INSTANT,
						calendar.path()));
			}
			ClockCheck again = new ClockCheck(first, second);
			again.walk(first, second, globals);
			List<Restamp> kept = new ArrayList<>();
			for (Restamp restamp : this.restamps) {
				if (!instantOfACalendar(restamp)) {
					kept.add(restamp);
				}
			}
			boolean same = again.differences.equals(this.differences) && again.calendars.isEmpty()
					&& again.restamps.size() == kept.size();
			for (int i = 0; same && i < kept.size(); i++) {
				same = kept.get(i).sameAs(again.restamps.get(i));
			}
			if (!same) {
				said(() -> "the clock check: the calendars given the first run's instants are not the first run's: "
						+ again.differences + again.calendars.stream().map(Calendar::differences).toList());
				return null;
			}
			return remakes;
		}

		private boolean instantOfACalendar(Restamp restamp) {
			for (Calendar calendar : this.calendars) {
				if (restamp.place().holder() == calendar.first() && restamp.place().cell() == calendar.cell()) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Whether a global is one of the run time's own tables of what the program
		 * touched.
		 */
		private static boolean bookkeeping(String name) {
			return name.equals(IDENTITIES) || name.startsWith(RONTOLISP + "%JAVA-");
		}

		private void root(Run first, Run second, String name) {
			this.steps.addLast(name);
			compare(first.valueOf(new LispSymbol(name)), second.valueOf(new LispSymbol(name)),
					new Place(null, 0, name));
			this.steps.removeLast();
		}

		private boolean full() {
			return !DEBUG && this.inCalendar == 0 && this.differences.size() >= MAX_DIFFERENCES;
		}

		/**
		 * Whether the values two runs left at a place are the clock's reading in a unit
		 * plus one constant: apart by exactly the two readings' difference in that unit,
		 * or, both of 32 bits, by it in 32 bits -- or the nanoseconds of each run's
		 * reading's second at a precision, with no constant (one would carry into the
		 * seconds beside them) -- of one clock and one form alone, and, where a run made
		 * its value of its reading by integer operations the check knows
		 * ({@link ClockDerivation}), what those operations, the same in both runs, make
		 * at other readings too: two readings fit a form by chance where a constant added
		 * carries at one reading and not at another. Kept as a re-stamp where so.
		 */
		private boolean restamp(@Nullable Place place, LispInteger one, LispInteger other) {
			if (place == null) {
				return false;
			}
			long first = one.value();
			long second = other.value();
			Restamp found = null;
			for (int clock = 0; clock < this.firstReadings.length; clock++) {
				for (long unit : CLOCK_UNITS) {
					long was = Math.floorDiv(this.firstReadings[clock], unit);
					long apart = Math.floorDiv(this.secondReadings[clock], unit) - was;
					boolean exact;
					long offset;
					try {
						exact = Math.subtractExact(second, first) == apart;
						offset = Math.subtractExact(first, was);
					}
					catch (ArithmeticException ex) {
						continue;
					}
					boolean wrapped = !exact && first == (int) first && second == (int) second
							&& ((second - first - apart) & 0xFFFF_FFFFL) == 0;
					if (!exact && !wrapped) {
						continue;
					}
					if (found != null) {
						// the reading of two clocks or in two forms: neither told
						return false;
					}
					found = new Restamp(place, clock == 1, unit, offset, wrapped, false, path(), null);
				}
				for (long precision : SECOND_PRECISIONS) {
					if (first != ofSecond(this.firstReadings[clock], precision)
							|| second != ofSecond(this.secondReadings[clock], precision)) {
						continue;
					}
					if (found != null) {
						return false;
					}
					found = new Restamp(place, clock == 1, precision, 0, false, true, path(), null);
				}
			}
			if (found == null) {
				return false;
			}
			ClockDerivation.Node made = this.firstDerivation.of(one);
			ClockDerivation.Node again = this.secondDerivation.of(other);
			if ((made != null || again != null)
					&& (made == null || again == null || !made.same(again) || !fits(found, made))) {
				// the operations that made the values say otherwise: no reading in a unit
				return false;
			}
			this.restamps.add(found);
			return true;
		}

		/**
		 * How far from the first run's reading a form two values fit is asked again of
		 * the operations that made them, in nanoseconds: a step of each unit and beside
		 * it, a minute, an hour, a day, a year, and past what 32 bits count of
		 * milliseconds and of seconds.
		 */
		private static final long[] FIT_STEPS = { 1L, 999L, 1_000L, 999_999L, 1_000_000L, 1_000_003L, 999_999_999L,
				1_000_000_000L, 1_000_000_007L, 60_000_000_011L, 3_600_000_000_013L, 86_400_000_000_017L,
				31_556_952_000_000_019L, 4_294_967_296_000_005L, 4_294_967_296_000_000_007L };

		/**
		 * Whether a form two values fit is what the operations that made them make, at
		 * readings other than the two runs'.
		 */
		private boolean fits(Restamp fit, ClockDerivation.Node made) {
			Boolean clock = made.clock();
			if (clock == null || (clock && this.firstReadings.length > 1) != fit.monotonic()) {
				return false;
			}
			long reading = this.firstReadings[fit.monotonic() ? 1 : 0];
			for (long step : FIT_STEPS) {
				long value;
				long at;
				try {
					at = Math.addExact(reading, step);
					value = fit.second() ? ofSecond(at, fit.unit())
							: Math.addExact(Math.floorDiv(at, fit.unit()), fit.offset());
				}
				catch (ArithmeticException ex) {
					// past what 64 bits count: no reading
					continue;
				}
				if (!made.value(at).equals(java.math.BigInteger.valueOf(fit.int32() ? (int) value : value))) {
					return false;
				}
			}
			return true;
		}

		/**
		 * Whether the integers two runs left at a place are made of each run's reading by
		 * the same integer operations, which nothing compared
		 * ({@link ClockDerivation#agreed}). Kept as a re-stamp where so.
		 */
		private boolean derived(@Nullable Place place, LispInteger first, LispInteger second) {
			if (place == null) {
				return false;
			}
			ClockDerivation.Node made = ClockDerivation.agreed(this.firstDerivation.of(first),
					this.secondDerivation.of(second), first.value(), second.value(), this.firstReadings,
					this.secondReadings);
			if (made == null) {
				return false;
			}
			boolean monotonic = Boolean.TRUE.equals(made.clock()) && this.firstReadings.length > 1;
			this.restamps.add(new Restamp(place, monotonic, 1L, 0, false, false, path(), made));
			return true;
		}

		/**
		 * Pairs two objects, each with just the other: answers true where the pair was
		 * met before, null where the pairing disagrees with one made before (said so),
		 * false where the pair is new.
		 */
		private @Nullable Boolean pair(LispVal a, LispVal b) {
			LispVal seen = this.paired.get(a);
			if (seen != null) {
				if (seen != b) {
					differ(a, b);
					return null;
				}
				return Boolean.TRUE;
			}
			LispVal back = this.reverse.get(b);
			if (back != null) {
				differ(a, b);
				return null;
			}
			this.paired.put(a, b);
			this.reverse.put(b, a);
			return Boolean.FALSE;
		}

		private void differ(@Nullable LispVal a, @Nullable LispVal b) {
			if (!full()) {
				this.differences.add(path() + " (" + describe(a) + " vs " + describe(b) + ")");
			}
		}

		/**
		 * The path from the global to the value: its steps, consecutive repeats counted,
		 * the middle left out where it is longer than {@link #PATH_SHOWN}.
		 */
		private String path() {
			StringBuilder joined = new StringBuilder();
			String previous = null;
			int repeats = 0;
			for (String step : this.steps) {
				if (previous != null && previous.equals(step)) {
					repeats++;
					continue;
				}
				appendStep(joined, previous, repeats);
				previous = step;
				repeats = 0;
			}
			appendStep(joined, previous, repeats);
			String path = joined.toString();
			if (path.length() <= PATH_SHOWN) {
				return path;
			}
			int half = (PATH_SHOWN - 5) / 2;
			return path.substring(0, half) + " ... " + path.substring(path.length() - half);
		}

		private static void appendStep(StringBuilder joined, @Nullable String step, int repeats) {
			if (step == null) {
				return;
			}
			if (joined.length() > 0) {
				joined.append(" -> ");
			}
			joined.append(step);
			if (repeats > 0) {
				joined.append(" (x").append(repeats + 1).append(')');
			}
		}

		/**
		 * Compares two values, the place they are held at known where a re-stamp may
		 * write it again.
		 */
		private void compare(@Nullable LispVal a, @Nullable LispVal b, @Nullable Place place) {
			if (full()) {
				return;
			}
			if (a == b) {
				return;
			}
			if (a == null || b == null || a.getClass() != b.getClass()) {
				differ(a, b);
				return;
			}
			switch (a) {
				case LispNil nil -> {
				}
				case LispTrue t -> {
				}
				case LispInteger integer -> {
					long other = ((LispInteger) b).value();
					if (integer.value() != other && !restamp(place, integer, (LispInteger) b)
							&& !derived(place, integer, (LispInteger) b)) {
						differ(a, b);
					}
				}
				case LispBigInteger integer -> {
					if (!integer.value().equals(((LispBigInteger) b).value())) {
						differ(a, b);
					}
				}
				case LispChar character -> {
					if (character.codePoint() != ((LispChar) b).codePoint()) {
						differ(a, b);
					}
				}
				case LispDouble number -> {
					if (Double.doubleToRawLongBits(number.value()) != Double
						.doubleToRawLongBits(((LispDouble) b).value())) {
						differ(a, b);
					}
				}
				case LispRatio ratio -> {
					if (!ratio.equals(b)) {
						differ(a, b);
					}
				}
				case LispComplex complex -> {
					LispComplex other = (LispComplex) b;
					step("real", complex.real(), other.real(), null);
					step("imag", complex.imag(), other.imag(), null);
				}
				case LispSymbol symbol -> {
					if (!symbol.name().equals(((LispSymbol) b).name())) {
						differ(a, b);
					}
				}
				case LispString string -> {
					LispString other = (LispString) b;
					if (!string.value().equals(other.value()) || string.sourceLiteral() != other.sourceLiteral()
							|| string.fillPointer() != other.fillPointer()
							|| string.adjustable() != other.adjustable()) {
						differ(a, b);
					}
				}
				case LispCons cons -> {
					Boolean known = pair(cons, b);
					if (known == null || known) {
						return;
					}
					compareList(cons, (LispCons) b);
				}
				case LispArray array -> {
					Boolean known = pair(array, b);
					if (known == null || known) {
						return;
					}
					compareArray(array, (LispArray) b);
				}
				case LispIntVector vector -> {
					Boolean known = pair(vector, b);
					if (known == null || known) {
						return;
					}
					LispIntVector other = (LispIntVector) b;
					if (vector.width() != other.width() || vector.length() != other.length()) {
						differ(a, b);
						return;
					}
					for (int i = 0; i < vector.length(); i++) {
						if (vector.elementAt(i) != other.elementAt(i)) {
							this.steps.addLast("[" + i + "]");
							differ(a, b);
							this.steps.removeLast();
							return;
						}
					}
				}
				case LispDoubleFloatArray doubles -> {
					if (!java.util.Arrays.equals(doubles.dims(), ((LispDoubleFloatArray) b).dims())
							|| !java.util.Arrays.equals(doubles.data(), ((LispDoubleFloatArray) b).data())) {
						differ(a, b);
					}
				}
				case LispSingleFloatArray singles -> {
					if (!java.util.Arrays.equals(singles.dims(), ((LispSingleFloatArray) b).dims())
							|| !java.util.Arrays.equals(singles.data(), ((LispSingleFloatArray) b).data())) {
						differ(a, b);
					}
				}
				case LispInstance instance -> {
					Boolean known = pair(instance, b);
					if (known == null || known) {
						return;
					}
					compareInstance(instance, (LispInstance) b);
				}
				case LispHashTable table -> {
					Boolean known = pair(table, b);
					if (known == null || known) {
						return;
					}
					compareTable(table, (LispHashTable) b);
				}
				case LispLambda closure -> {
					Boolean known = pair(closure, b);
					if (known == null || known) {
						return;
					}
					compareClosure(closure, (LispLambda) b);
				}
				case LispFunction function -> {
					Boolean known = pair(function, b);
					if (known == null || known) {
						return;
					}
					if (!function.name().equals(((LispFunction) b).name())) {
						differ(a, b);
					}
				}
				default -> {
					// a value the image would decline for its class whatever the clock
					// said
				}
			}
		}

		/**
		 * Compares two values under a step of the path, held at a place a re-stamp may
		 * write again, or at none.
		 */
		private void step(String segment, @Nullable LispVal a, @Nullable LispVal b, @Nullable Place place) {
			this.steps.addLast(segment);
			compare(a, b, place);
			this.steps.removeLast();
		}

		private void compareList(LispCons cons, LispCons other) {
			LispCons left = cons;
			LispCons right = other;
			int i = 0;
			while (!full()) {
				step("[" + i + "]", left.car(), right.car(), new Place(left, Place.CAR, null));
				if (full()) {
					return;
				}
				LispVal leftRest = left.cdr();
				LispVal rightRest = right.cdr();
				if (leftRest == rightRest) {
					return;
				}
				if (leftRest instanceof LispCons nextLeft && rightRest instanceof LispCons nextRight) {
					Boolean known = pair(nextLeft, nextRight);
					if (known == null || known) {
						return;
					}
					left = nextLeft;
					right = nextRight;
					i++;
				}
				else {
					step("[" + (i + 1) + "]", leftRest, rightRest, null);
					return;
				}
			}
		}

		private void compareArray(LispArray array, LispArray other) {
			if (!java.util.Arrays.equals(array.dimensions(), other.dimensions())
					|| array.fillPointer() != other.fillPointer() || array.adjustable() != other.adjustable()
					|| array.elementTypeCode() != other.elementTypeCode()
					|| (array.displacedTo() == null) != (other.displacedTo() == null)) {
				differ(array, other);
				return;
			}
			if (array.displacedTo() != null) {
				step("displaced", array.displacedTo(), other.displacedTo(), null);
				if (array.displacedOffset() != other.displacedOffset()) {
					differ(array, other);
				}
				return;
			}
			LispVal[] left = array.data();
			LispVal[] right = other.data();
			if (left.length != right.length || (array.javaClass() == null) != (other.javaClass() == null)) {
				differ(array, other);
				return;
			}
			if (array.javaClass() != null && other.javaClass() != null) {
				step("class", array.javaClass(), other.javaClass(), null);
			}
			for (int i = 0; i < left.length && !full(); i++) {
				step("[" + i + "]", left[i] == null ? LispNil.INSTANCE : left[i],
						right[i] == null ? LispNil.INSTANCE : right[i], null);
			}
		}

		private void compareInstance(LispInstance instance, LispInstance other) {
			if (!instance.layout().tag().equals(other.layout().tag())) {
				differ(instance, other);
				return;
			}
			int count = instance.slotCount();
			if (count != other.slotCount()) {
				differ(instance, other);
				return;
			}
			if (StartupBuiltins.CALENDAR.equals(instance.layout().tag())) {
				compareCalendar(instance, other);
				return;
			}
			compareSlots(instance, other);
		}

		/**
		 * Compares two calendars, whole: one the runs leave apart beyond its instant, a
		 * re-stamp, is kept apart from the differences with what differs in it, to be
		 * made again of the instant or not ({@link #remade}).
		 */
		private void compareCalendar(LispInstance instance, LispInstance other) {
			List<String> outer = this.differences;
			List<String> inner = new ArrayList<>();
			int stamped = this.restamps.size();
			this.differences = inner;
			this.inCalendar++;
			try {
				compareSlots(instance, other);
			}
			finally {
				this.inCalendar--;
				this.differences = outer;
			}
			int cell = instance.layout().slotIndex(StartupBuiltins.CALENDAR_TIME);
			boolean instant = false;
			for (int i = stamped; i < this.restamps.size(); i++) {
				Place place = this.restamps.get(i).place();
				instant |= place.holder() == instance && place.cell() == cell;
			}
			if (instant && !inner.isEmpty()) {
				this.calendars.add(new Calendar(instance, other, cell, path(), inner));
			}
			else {
				outer.addAll(inner);
			}
		}

		private void compareSlots(LispInstance instance, LispInstance other) {
			int count = instance.slotCount();
			List<String> names = instance.layout().slotNames();
			String className = simpleName(instance.layout().printName());
			for (int i = 0; i < count && !full(); i++) {
				String slot = i < names.size() ? names.get(i) : "#" + i;
				LispVal left = instance.slot(i);
				LispVal right = other.slot(i);
				step(className + "." + slot, left == null ? LispNil.INSTANCE : left,
						right == null ? LispNil.INSTANCE : right, new Place(instance, i, null));
			}
			if (!full() && (instance.funcallableFunction() != null || other.funcallableFunction() != null)) {
				step("function", instance.funcallableFunction(), other.funcallableFunction(), null);
			}
		}

		private void compareTable(LispHashTable table, LispHashTable other) {
			if (table.testCode() != other.testCode()) {
				differ(table, other);
				return;
			}
			List<LispHashTable.Entry> left = table.entries();
			List<LispHashTable.Entry> right = other.entries();
			if (left.size() != right.size()) {
				differ(table, other);
				return;
			}
			for (int i = 0; i < left.size() && !full(); i++) {
				LispHashTable.Entry entry = left.get(i);
				LispHashTable.Entry mate = right.get(i);
				String key = "[" + keyLabel(entry.key()) + "]";
				step(key, entry.key(), mate.key(), null);
				if (!full()) {
					step(key, entry.value(), mate.value(), null);
				}
			}
		}

		private void compareClosure(LispLambda closure, LispLambda other) {
			if (!java.util.Objects.equals(closure.name(), other.name())
					|| closure.params().size() != other.params().size()
					|| !java.util.Objects.equals(closure.rest(), other.rest())
					|| closure.body().size() != other.body().size()) {
				differ(closure, other);
				return;
			}
			for (int i = 0; i < closure.params().size(); i++) {
				if (!closure.params().get(i).name().equals(other.params().get(i).name())) {
					differ(closure, other);
					return;
				}
			}
			for (int i = 0; i < closure.body().size() && !full(); i++) {
				step("body[" + i + "]", closure.body().get(i), other.body().get(i), null);
			}
			if (full()) {
				return;
			}
			if (!(closure.closure() instanceof Environment scope) || !(other.closure() instanceof Environment mate)) {
				if (closure.closure() != other.closure()) {
					differ(closure, other);
				}
				return;
			}
			if (scope.parentScope() == null || mate.parentScope() == null) {
				// the global environment, which a function object's lambda closes over (a
				// defun's object, the last continuation of a compiled regex): the walk's
				// own roots are its globals, each at its place, so it does not walk them
				// here under this closure's path and at no place
				if ((scope.parentScope() == null) != (mate.parentScope() == null)) {
					differ(closure, other);
				}
				return;
			}
			List<String> names = new ArrayList<>(scope.boundNames());
			List<String> mates = new ArrayList<>(mate.boundNames());
			names.sort(null);
			mates.sort(null);
			if (!names.equals(mates)) {
				differ(closure, other);
				return;
			}
			for (String name : names) {
				if (full()) {
					return;
				}
				step(name, scope.lookupOrNull(name), mate.lookupOrNull(name), null);
			}
		}

		/** A class's name as a path says it: the part after the last package dot. */
		private static String simpleName(String name) {
			int dot = name.lastIndexOf('.');
			return dot >= 0 ? name.substring(dot + 1) : name;
		}

		/**
		 * What names a hash table's key in a path: scalars only, never a whole structure.
		 */
		private static String keyLabel(LispVal key) {
			return switch (key) {
				case LispString string -> "\"" + abbreviated(string.value()) + "\"";
				case LispSymbol symbol -> symbol.name();
				case LispInteger integer -> Long.toString(integer.value());
				case LispChar character -> "char " + character.codePoint();
				case LispNil nil -> "nil";
				case LispTrue t -> "t";
				case LispInstance instance -> simpleName(instance.layout().printName());
				default -> key.getClass().getSimpleName();
			};
		}

		/**
		 * What a value is, for a difference: its class and a scalar's value, never a
		 * structure's printed form (a heap's graph is large and shared).
		 */
		private static String describe(@Nullable LispVal value) {
			if (value == null) {
				return "unbound";
			}
			return switch (value) {
				case LispNil nil -> "nil";
				case LispTrue t -> "t";
				case LispInteger integer -> integer.getClass().getSimpleName() + " " + integer.value();
				case LispBigInteger integer -> integer.getClass().getSimpleName() + " " + integer.value();
				case LispChar character -> "character " + character.codePoint();
				case LispDouble number -> "double " + number.value();
				case LispSymbol symbol -> "symbol " + symbol.name();
				case LispString string ->
					string.getClass().getSimpleName() + " \"" + abbreviated(string.value()) + "\"";
				case LispInstance instance ->
					instance.getClass().getSimpleName() + " of " + instance.layout().printName();
				case LispCons cons -> "cons";
				case LispArray array -> "array of " + array.data().length;
				case LispHashTable table -> "hash table (" + table.entries().size() + " entries)";
				case LispLambda closure -> "closure" + (closure.name() != null ? " " + closure.name() : "");
				case LispFunction function -> "function " + function.name();
				default -> value.getClass().getSimpleName();
			};
		}

	}

	// --- the forms ---------------------------------------------------------------------

	/**
	 * Whether a form is the entry of a lowered Java program that starts threads or
	 * serves: {@code %java-thread-main}, or {@code %java-thread-ending} where the program
	 * registered something for its end -- which the run time calls there unless the
	 * program serves, so the hooks of a server run where it is compiled no more than they
	 * do in its module.
	 */
	private static boolean isJavaEntry(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& ((RONTOLISP + "%JAVA-THREAD-MAIN").equals(head.name())
						|| (RONTOLISP + "%JAVA-THREAD-ENDING").equals(head.name()));
	}

	private static String head(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head ? head.name()
				: form.getClass().getSimpleName();
	}

	/** The operator's name past any package qualifier. */
	private static @Nullable String member(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		PackageRegistry.QualifiedName qn = head.qualifiedName();
		return qn != null ? qn.member() : head.name();
	}

	private static boolean isDefinition(LispVal form) {
		String member = member(form);
		return member != null && DEFINITIONS.contains(member);
	}

	private static boolean isEndFlush(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && END_FLUSH.equals(head.name())
				&& cons.cdr() instanceof LispNil;
	}

	private static boolean isGlobalDefiner(LispVal form) {
		String member = member(form);
		return member != null && GLOBAL_DEFINERS.contains(member) && form instanceof LispCons cons
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol;
	}

	private static boolean containsDefinition(LispVal form) {
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(form);
		IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
		while (!work.isEmpty()) {
			LispVal next = work.pop();
			if (!(next instanceof LispCons cons) || seen.put(cons, Boolean.TRUE) != null) {
				continue;
			}
			if (next != form && (isDefinition(next) || isGlobalDefiner(next)) && !isQuote(next)) {
				return true;
			}
			if (isQuote(next)) {
				continue;
			}
			work.push(cons.car());
			work.push(cons.cdr());
		}
		return false;
	}

	private static boolean isQuote(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && LispNames.isQuote(head);
	}

	// --- the run -----------------------------------------------------------------------

	/** Where a program's run stopped: a read of the host, which has no answer here. */
	private static final class Barrier extends Error {

		Barrier(String reason) {
			super(reason, null, false, false);
		}

	}

	/** A heap this class cannot make again. */
	private static final class Declined extends RuntimeException {

		Declined(String reason) {
			super(reason, null, false, false);
		}

	}

	/** What the start-up wrote, in order, to which stream. */
	private record Written(boolean error, byte[] bytes) {
	}

	/** A top-level form as the program holds it, and as the interpreter resolved it. */
	private record Pair(LispVal source, LispVal resolved) {
	}

	/**
	 * The clock of the build, in epoch milliseconds: the time {@code SOURCE_DATE_EPOCH}
	 * names, the convention of reproducible builds (a count of seconds since the epoch,
	 * {@code https://reproducible-builds.org/specs/source-date-epoch/}), where it is set,
	 * else the machine's.
	 * @param epoch the variable's value, or {@code null} where it is not set
	 * @param machine the machine's clock
	 * @return the milliseconds
	 * @throws IllegalArgumentException where the value is no count of seconds, which the
	 * convention asks a build to fail on
	 */
	static long buildClockMillis(@Nullable String epoch, long machine) {
		if (epoch == null || epoch.isEmpty()) {
			return machine;
		}
		boolean digits = epoch.length() <= 15;
		for (int i = 0; digits && i < epoch.length(); i++) {
			digits = epoch.charAt(i) >= '0' && epoch.charAt(i) <= '9';
		}
		if (!digits) {
			throw new IllegalArgumentException("SOURCE_DATE_EPOCH is no count of seconds since the epoch: " + epoch);
		}
		return Long.parseLong(epoch) * 1000L;
	}

	/** The interpreter running the start-up, with the module's answers. */
	static final class Run {

		final List<Written> written = new ArrayList<>();

		final LispEvaluator evaluator;

		final Environment global;

		final Level level;

		final Features features;

		@Nullable String barrier;

		/**
		 * Whether the start-up read the clock ({@code %nano-time} or
		 * {@code %unix-nano-time}).
		 */
		boolean clockRead;

		/**
		 * Whether nothing reads this run any more ({@link SecondRun#abandon}): it ends at
		 * its next top-level form or reading of the clock.
		 */
		volatile boolean abandoned;

		/** The epoch nanoseconds the clock answers: one reading for the whole run. */
		final long unixNanos;

		/** The monotonic nanoseconds the clock answers. */
		final long monoNanos;

		/**
		 * What made each integer the run made of a reading of its clock by integer
		 * operations alone.
		 */
		final ClockDerivation derivation = new ClockDerivation();

		/** The values of the interpreter's own globals before the program ran. */
		final Map<String, LispVal> before = new HashMap<>();

		/** The arrays given a class ({@code %array-java-class}), in order. */
		final List<LispArray> classed = new ArrayList<>();

		/** The functions defined before the program ran, and those its forms define. */
		private final Set<String> functions = new HashSet<>();

		/** Each form as the program holds it and as the interpreter ran it, by index. */
		final Map<Integer, Pair> resolved = new HashMap<>();

		/**
		 * The functions asking the host that the run answers itself where the program has
		 * a definition of its own, over an import: that definition is not evaluated.
		 */
		private final Set<String> answered = new HashSet<>();

		Run(Features features) {
			this(features, System.getenv("SOURCE_DATE_EPOCH"), Level.AUTO);
		}

		Run(Features features, @Nullable String sourceDateEpoch, Level level) {
			this(features, level,
					buildClockMillis(sourceDateEpoch != null ? sourceDateEpoch : System.getenv("SOURCE_DATE_EPOCH"),
							System.currentTimeMillis()) * 1_000_000L,
					null);
		}

		private Run(Features features, Level level, long unixNanos, @Nullable Long monoNanos) {
			this.features = features;
			this.level = level;
			this.unixNanos = unixNanos;
			boolean component = features.contains(Features.COMPONENT);
			// A component's %nano-time counts from a moment of its host's own choosing
			// (wasi:clocks' monotonic clock: a u64 from an unspecified start), so the
			// reading a start-up keeps is the earliest there is: a later one is later on
			// every host.
			this.monoNanos = monoNanos != null ? monoNanos : (component ? 1 : unixNanos);
			this.evaluator = new LispEvaluator(new PrintStream(recording(false), true, StandardCharsets.UTF_8),
					InputStream.nullInputStream());
			this.global = this.evaluator.globalEnvironment();
			// The run calls the interpreter's built-ins known to answer here what the
			// module answers (StartupBuiltins); any other ends it, before it reads a
			// clock, entropy or a file of the machine compiling the program.
			for (String name : this.global.functionNames()) {
				if (!(this.global.lookupFunctionOrNull(name) instanceof LispFunction builtin)) {
					continue;
				}
				if (!StartupBuiltins.same(name)) {
					stop(name, "a built-in not known to answer the same where the program is compiled");
				}
				else if (StartupBuiltins.deriving(name)) {
					// an integer made of a reading of the clock by this operation is one
					// the module makes again of its own reading (ClockDerivation)
					this.global.defineFunction(name,
							new LispFunction(name,
									args -> this.derivation.derived(name, args, builtin.body().apply(args)),
									builtin.passesValues()));
				}
				else if (StartupBuiltins.comparing(name)) {
					this.global.defineFunction(name,
							new LispFunction(name, args -> this.derivation.compared(args, builtin.body().apply(args)),
									builtin.passesValues()));
				}
			}
			if (this.global.lookupFunctionOrNull(LispNames.ARRAY_JAVA_CLASS) instanceof LispFunction builtin) {
				this.global.defineFunction(LispNames.ARRAY_JAVA_CLASS,
						new LispFunction(LispNames.ARRAY_JAVA_CLASS, args -> {
							if (args.size() == 2 && args.get(0) instanceof LispArray array
									&& array.javaClass() == null) {
								this.classed.add(array);
							}
							return builtin.body().apply(args);
						}, builtin.passesValues()));
			}
			this.global.recordProcessError(new PrintStream(recording(true), true, StandardCharsets.UTF_8));
			this.global.define(LispNames.FEATURES_VAR, Environment.featureKeywordList(features.names()));
			for (String name : ClConstants.NAMES) {
				LispVal number = StartupBuiltins.constant(name);
				if (number != null) {
					this.global.define(name, number);
				}
			}
			// One thread: a lock is nothing, as both wasm backends compile it.
			for (String member : List.of(LispNames.MUTEX_ACQUIRE, LispNames.MUTEX_RELEASE)) {
				String name = PackageRegistry.qualify(LispNames.RONTOLISP_PKG, member);
				this.global.defineFunction(name, new LispFunction(name, args -> args.get(0)));
			}
			if (component) {
				// a wait on the stack, for a time or for what the host brings: no time
				// passes and no host answers where the program is compiled
				stop(LispNames.WAIT_SET_SWAP_INTERNAL, "which waits for its host");
			}
			if (level == Level.AUTO && component) {
				// Strict: a component's environment, arguments, files and zone are its
				// host's, another where each instance starts or runs: the run ends where
				// the start-up asks for one. (Its variables and arguments are an import's
				// too: hosted.)
				for (String name : List.of(LispNames.HOST_GETENV, LispNames.HOST_ENVIRON, LispNames.HOST_ARGV,
						LispNames.HOST_GETCWD, LispNames.FILE_STAT_INTERNAL, LispNames.READ_LINK_INTERNAL)) {
					stop(name, "which the host answers");
				}
			}
			else {
				// A --no-wasi module has no environment and no arguments at any level:
				// environ_sizes_get and args_sizes_get are its own stubs, which report
				// none, whatever its host. Nor has a component under a host that grants
				// none.
				answer(LispNames.HOST_GETENV, LispNil.INSTANCE);
				answer(LispNames.HOST_ENVIRON, LispNil.INSTANCE);
				answer(LispNames.HOST_ARGV, LispNil.INSTANCE);
				if (component) {
					this.answered.addAll(List.of(LispNames.HOST_GETENV, LispNames.HOST_ENVIRON, LispNames.HOST_ARGV));
					opensNothing();
				}
				// Nor a file system: no working directory, and nothing is there where a
				// path is asked for, whatever the machine compiling has there -- the
				// module's own bodies (WasmLispCompiler: nil, and the fixnum of nothing
				// there).
				answer(LispNames.HOST_GETCWD, LispNil.INSTANCE);
				answer(LispNames.FILE_STAT_INTERNAL, new LispInteger(1));
				// and no link: the module's %read-link is nil (java.time asks
				// /etc/localtime for the host's zone).
				answer(LispNames.READ_LINK_INTERNAL, LispNil.INSTANCE);
			}
			// Its clock is the epoch nanoseconds its host set before the start-up, which
			// moves only when the host moves it: here the build machine's, at one reading
			// for the whole run, and a later reading where the module runs is later --
			// or the time SOURCE_DATE_EPOCH names, which makes two builds one module. A
			// second run at another reading shows whether the image depends on it.
			clock(LispNames.NANO_TIME, true, this.monoNanos);
			clock(LispNames.UNIX_NANO_TIME, false, this.unixNanos);
			remember();
		}

		/** What ends a run nothing reads any more ({@link #abandoned}). */
		private Barrier abandonedBarrier() {
			String reason = "the run was abandoned";
			if (this.barrier == null) {
				this.barrier = reason;
			}
			return new Barrier(reason);
		}

		/**
		 * A run of the same program at another reading of the clock, differing in every
		 * calendar field and in the monotonic clock (the clock check).
		 * @return the second run
		 */
		Run atAnotherClock() {
			long other = otherClockNanos(this.unixNanos);
			boolean component = this.features.contains(Features.COMPONENT);
			long monotonic = this.monoNanos == OTHER_MONO_NANOS ? OTHER_MONO_NANOS + 1 : OTHER_MONO_NANOS;
			return new Run(this.features, this.level, other, component ? monotonic : null);
		}

		/**
		 * Makes the clock's function answer one reading for the whole run, each time an
		 * integer of its own that is known as the reading ({@link #derivation}), and
		 * marks that the start-up read it ({@link #clockRead}).
		 */
		private void clock(String name, boolean monotonic, long nanos) {
			if (this.global.lookupFunctionOrNull(name) != null) {
				this.global.defineFunction(name, new LispFunction(name, args -> {
					this.clockRead = true;
					if (this.abandoned) {
						throw abandonedBarrier();
					}
					return this.derivation.reading(monotonic, nanos);
				}));
			}
		}

		/** Keeps what the interpreter holds of its own, before the program runs. */
		private void remember() {
			for (String name : this.global.boundNames()) {
				LispVal value = this.global.lookupOrNull(name);
				if (value != null) {
					this.before.put(name, value);
				}
			}
			this.functions.addAll(this.global.functionNames());
		}

		private OutputStream recording(boolean error) {
			return new OutputStream() {
				@Override
				public void write(int b) {
					write(new byte[] { (byte) b }, 0, 1);
				}

				@Override
				public void write(byte[] bytes, int off, int len) {
					if (len == 0) {
						return;
					}
					Written last = Run.this.written.isEmpty() ? null
							: Run.this.written.get(Run.this.written.size() - 1);
					if (last != null && last.error() == error) {
						byte[] joined = java.util.Arrays.copyOf(last.bytes(), last.bytes().length + len);
						System.arraycopy(bytes, off, joined, last.bytes().length, len);
						Run.this.written.set(Run.this.written.size() - 1, new Written(error, joined));
					}
					else {
						Run.this.written.add(new Written(error, java.util.Arrays.copyOfRange(bytes, off, off + len)));
					}
				}
			};
		}

		private void answer(String name, LispVal value) {
			if (this.global.lookupFunctionOrNull(name) != null) {
				this.global.defineFunction(name, new LispFunction(name, args -> value));
			}
		}

		/**
		 * A file opened where a host grants no directory: nil where the program asks for
		 * nil of a file that is not there -- {@code localtime.lisp} reading the host's
		 * zone --, and the end of the run as before where it does not.
		 */
		private void opensNothing() {
			LispVal stopping = this.global.lookupFunctionOrNull("OPEN");
			if (stopping == null) {
				return;
			}
			this.global.defineFunction("OPEN", new LispFunction("OPEN", args -> {
				for (int i = 1; i + 1 < args.size(); i += 2) {
					if (args.get(i) instanceof LispSymbol key && ":IF-DOES-NOT-EXIST".equals(key.name())) {
						if (args.get(i + 1) instanceof LispNil) {
							return LispNil.INSTANCE;
						}
						break;
					}
				}
				return this.evaluator.applyGlobal(stopping, args);
			}));
		}

		/**
		 * Makes a call of a function end the run, whatever the program does with the
		 * failure.
		 */
		private void stop(String name, String why) {
			this.global.defineFunction(name, new LispFunction(name, args -> {
				String reason = "the start-up calls " + name + ", " + why;
				if (this.barrier == null) {
					this.barrier = reason;
				}
				throw new Barrier(reason);
			}));
		}

		/**
		 * Leaves to the module's host the functions an import directive binds, where the
		 * directive stands or will: a function of {@code rontolisp:wasm-import}, and what
		 * a string of a component import's members names unless a function is there (a
		 * member's own name is among the strings).
		 */
		private void hosted(LispVal form) {
			Set<String> names = new LinkedHashSet<>();
			ReadBeforeStore.hostFunctions(form, names);
			boolean members = LispNames.COMPONENT_IMPORT.equals(member(form));
			for (String name : names) {
				if (!members || this.global.lookupFunctionOrNull(name) == null) {
					stop(name, "which the module's host answers");
				}
			}
		}

		/**
		 * Ends the run where it registers a socket: the connection belongs to the
		 * instance that makes it, not to an image.
		 */
		private void registering(String defined) {
			if (SOCK_REGISTER.equals(defined)) {
				stop(SOCK_REGISTER, "which makes a socket: a connection is its instance's and no image's");
			}
		}

		/**
		 * Keeps a start-up from the seed {@code new Random()} takes of the clock, once
		 * the program has defined that constructor: making one ends the run, but of a
		 * class that keeps nothing of the seed.
		 */
		private void unseeded(String defined) {
			if (!StartupBuiltins.UNSEEDED.equals(defined)) {
				return;
			}
			LispVal constructor = this.global.lookupFunctionOrNull(defined);
			if (constructor == null) {
				return;
			}
			this.global.defineFunction(defined, new LispFunction(defined, args -> {
				if (args.size() == 1 && args.get(0) instanceof LispInstance made
						&& StartupBuiltins.seedless(made.layout().tag())) {
					return this.evaluator.applyGlobal(constructor, args);
				}
				String reason = "the start-up makes a Random of no seed, whose seed is another where each instance "
						+ "starts";
				if (this.barrier == null) {
					this.barrier = reason;
				}
				throw new Barrier(reason);
			}));
		}

		/**
		 * A name code holds of what the interpreter has of its own and the module has
		 * otherwise, or null: a global variable not among those a program may name, an
		 * operator the interpreter runs against its host.
		 */
		private @Nullable String foreign(LispVal code) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(code);
			IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
			while (!work.isEmpty()) {
				LispVal next = work.pop();
				if (next instanceof LispSymbol symbol) {
					String name = symbol.name();
					if (StartupBuiltins.ofTheInterpreter(name)
							|| this.before.containsKey(name) && !StartupBuiltins.named(name)) {
						return name;
					}
				}
				else if (next instanceof LispCons cons && seen.put(cons, Boolean.TRUE) == null) {
					work.push(cons.cdr());
					work.push(cons.car());
				}
			}
			return null;
		}

		/**
		 * What the run evaluated beside the program's own forms and may not have: a
		 * function the interpreter's library defined for it (one the module has built in)
		 * that names a global of the interpreter's own.
		 */
		private @Nullable String foreignLibrary() {
			for (String name : this.global.functionNames()) {
				if (!this.functions.contains(name)
						&& this.global.lookupFunctionOrNull(name) instanceof LispLambda defined) {
					for (LispVal form : defined.body()) {
						String named = foreign(form);
						if (named != null) {
							return "the start-up calls " + name + ", which reads " + named + " of the interpreter";
						}
					}
				}
			}
			return null;
		}

		/**
		 * Evaluates the forms up to and with the entry, in no more calls and loop steps
		 * than a budget: past it the evaluation stops at its next one.
		 * @return why the run stopped, or {@code null}
		 */
		@Nullable String evaluate(List<LispVal> program, int entry, long budgetSteps) {
			this.evaluator.limitSteps(budgetSteps);
			try {
				String stopped = evaluate(program, entry);
				return this.evaluator.stepsSpent() ? "the start-up had not ended within " + budgetSteps
						+ " calls and loop steps where it is compiled" : stopped;
			}
			finally {
				this.evaluator.limitSteps(0);
			}
		}

		/**
		 * Evaluates the forms up to and with the entry.
		 * @return why the run stopped, or {@code null}
		 */
		@Nullable String evaluate(List<LispVal> program, int entry) {
			Set<String> defined = new HashSet<>();
			for (LispVal form : program) {
				String named = foreign(form);
				if (named != null) {
					return "the program names " + named + ", the interpreter's own where it is compiled";
				}
				hosted(form);
				if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name) {
					defined.add(name.name());
				}
			}
			this.functions.addAll(defined);
			for (int i = 0; i <= entry; i++) {
				if (this.abandoned) {
					return abandonedBarrier().getMessage();
				}
				LispVal form = program.get(i);
				if (LispNames.COMPONENT_IMPORT.equals(member(form))) {
					// the interface is the host's: nothing of it is made here
					continue;
				}
				if (LispNames.DEFUN.equals(member(form)) && form instanceof LispCons definition
						&& definition.cdr() instanceof LispCons named && named.car() instanceof LispSymbol name
						&& this.answered.contains(name.name())) {
					// the program's way to ask its host, which the run answers
					continue;
				}
				List<LispVal> lowered = LispMacroExpander.lowerLoadContextMarkers(List.of(form));
				if (lowered.size() != 1 || lowered.get(0) != form) {
					return "a load context's marker at the top level";
				}
				LispVal payload = LispMacroExpander.structDefinitionPayload(form);
				LispVal source = payload != null ? payload : form;
				LispVal evaluated = PackageResolver.qualifyClInternalDefinitions(source);
				int at = i;
				try {
					this.evaluator.evalTopLevel(evaluated,
							resolved -> this.resolved.put(at, new Pair(source, resolved)));
				}
				catch (Barrier barrier) {
					return barrier.getMessage();
				}
				catch (RuntimeException | StackOverflowError ex) {
					String stopped = this.barrier;
					return stopped != null ? stopped : "the start-up signalled: "
							+ String.valueOf(ex.getMessage()).lines().findFirst().orElse("");
				}
				if (this.barrier != null) {
					return this.barrier;
				}
				// the directive defined a function that signals: the host's all the same
				hosted(form);
				if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name) {
					unseeded(name.name());
					registering(name.name());
				}
			}
			return foreignLibrary();
		}

		/**
		 * What the run wrote, in order, a line of standard error marked as such.
		 * @return the text
		 */
		String written() {
			StringBuilder text = new StringBuilder();
			for (Written chunk : this.written) {
				String part = new String(chunk.bytes(), StandardCharsets.UTF_8);
				text.append(chunk.error() ? part.replaceAll("(?m)^(?=.)", "[error] ") : part);
			}
			return text.toString();
		}

		/**
		 * Evaluates a form after the start-up, for what the image asks of the program.
		 * @return whether it ended: not where it signalled, or called what ends a
		 * start-up
		 */
		boolean asks(LispVal form) {
			String stopped = this.barrier;
			try {
				this.evaluator.eval(form);
			}
			catch (Barrier | RuntimeException | StackOverflowError ex) {
				this.barrier = stopped;
				return false;
			}
			if (!Objects.equals(this.barrier, stopped)) {
				this.barrier = stopped;
				return false;
			}
			return true;
		}

		/**
		 * Calls a function after the start-up, for the fold
		 * ({@link StartupFold.Evaluator}): one that reads nothing a run changes and
		 * writes nothing it is handed, in no more calls and loop steps than a budget.
		 * @param function the function's name as the fold resolves it
		 * @param arguments the arguments
		 * @param budgetSteps the calls and loop steps it may take
		 * @return its value, or null where it signalled, called what ends a start-up or
		 * took more steps than the budget
		 */
		@Nullable LispVal evaluates(String function, List<LispVal> arguments, long budgetSteps) {
			LispVal defined = this.global.lookupFunctionOrNull(function);
			if (defined == null
					&& this.evaluator.resolvePackages(new LispSymbol(function)) instanceof LispSymbol resolved
					&& !resolved.name().equals(function)) {
				defined = this.global.lookupFunctionOrNull(resolved.name());
			}
			if (defined == null) {
				return null;
			}
			String stopped = this.barrier;
			this.evaluator.limitSteps(budgetSteps);
			try {
				LispVal value = this.evaluator.applyGlobal(defined, arguments);
				return this.evaluator.stepsSpent() || !Objects.equals(this.barrier, stopped) ? null : value;
			}
			catch (Barrier | RuntimeException | StackOverflowError ex) {
				return null;
			}
			finally {
				this.evaluator.limitSteps(0);
				this.barrier = stopped;
			}
		}

		/**
		 * The program asked questions after the start-up, for a walk of the fold
		 * ({@link StartupFold#finely}, {@link StartupFold#telling}): while one is asked,
		 * a table a global holds is a copy of it, an initializer of a class the start-up
		 * left uninitialized ends the question and the class objects' vector holds the
		 * objects the walk knows; once it is answered every global, that vector and what
		 * a class object keeps of a question hold what the start-up left again. So what a
		 * question writes -- the run time's records of the arrays and the identity hashes
		 * it makes, the methods a class object listed -- is none of the heap the image
		 * holds, nor of what the other walk's questions find: two walks side by side ask
		 * in whatever order their threads run.
		 */
		final class Questions implements StartupFold.Evaluator, AutoCloseable {

			private final long budgetSteps;

			/** The program's globals with a value, and what the start-up left in each. */
			private final List<String> names = new ArrayList<>();

			private final List<LispVal> left = new ArrayList<>();

			/** Those of them holding a table, by their place among the names. */
			private final List<Integer> tables = new ArrayList<>();

			/**
			 * What each table's global holds while a question is asked: a copy, made at
			 * the first question and again after one that was not answered.
			 */
			private final List<LispVal> lent = new ArrayList<>();

			private boolean lentFresh;

			/** The initializers, and what stands for each while a question is asked. */
			private final Map<String, LispVal> initializers = new LinkedHashMap<>();

			private final Map<String, LispVal> stubs = new LinkedHashMap<>();

			/**
			 * The class objects' vector, what it holds for the walk asking and what the
			 * start-up left in it; null where it holds the walk's as it stands.
			 */
			private final @Nullable LispArray objects;

			private final LispVal @Nullable [] asked;

			private final LispVal @Nullable [] kept;

			/**
			 * The class objects the walk knows: what each keeps of a question is emptied.
			 */
			private final List<LispInstance> classes = new ArrayList<>();

			/** The heap's arrays: a class a question gives one is none of it. */
			private final Set<LispVal> arrays = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

			/** How many arrays had been given a class before a question. */
			private int classed;

			/**
			 * @param globals the program's globals
			 * @param functions the names of the program's functions
			 * @param budgetSteps the calls and loop steps one question may take
			 * @param objects the class objects' vector where the walk knows other objects
			 * than it holds, or null
			 * @param asked what that vector holds for the walk, or null
			 * @param heap the objects of the heap the walk knows
			 */
			Questions(Collection<LispSymbol> globals, Collection<String> functions, long budgetSteps,
					@Nullable LispArray objects, LispVal @Nullable [] asked, List<LispVal> heap) {
				this.budgetSteps = budgetSteps;
				this.objects = asked == null ? null : objects;
				this.asked = asked;
				synchronized (Run.this.evaluator) {
					this.kept = this.objects == null ? null : this.objects.data().clone();
					for (LispSymbol symbol : globals) {
						String name = named(symbol);
						LispVal value = name == null ? null : Run.this.global.lookupOrNull(name);
						if (name != null && value != null) {
							if (value instanceof LispHashTable) {
								this.tables.add(this.names.size());
							}
							this.names.add(name);
							this.left.add(value);
						}
					}
					for (String name : functions) {
						LispVal initializer = name.endsWith(INITIALIZER) ? Run.this.global.lookupFunctionOrNull(name)
								: null;
						if (initializer != null) {
							this.initializers.put(name, initializer);
							this.stubs.put(name, new LispFunction(name, args -> {
								if (initialized(name)) {
									return LispNil.INSTANCE;
								}
								throw new Barrier("a question of the fold initializes a class: " + name);
							}));
						}
					}
				}
				if (!globals.isEmpty()) {
					for (LispVal object : heap) {
						if (object instanceof LispInstance instance
								&& StartupFold.CLASS_STRUCTURE.equals(instance.layout().tag())) {
							this.classes.add(instance);
						}
						else if (object instanceof LispArray array) {
							this.arrays.add(array);
						}
					}
				}
			}

			/**
			 * Gives each global that holds a table a copy of what the start-up left
			 * there, the initializers their stand-ins and the class objects' vector the
			 * objects the walk knows.
			 */
			private void lend() {
				this.classed = Run.this.classed.size();
				if (!this.lentFresh) {
					this.lent.clear();
					for (int at : this.tables) {
						LispHashTable table = (LispHashTable) this.left.get(at);
						LispHashTable copy = new LispHashTable(table.testCode());
						for (LispHashTable.Entry entry : table.entries()) {
							copy.put(entry.key(), entry.value());
						}
						this.lent.add(copy);
					}
					this.lentFresh = true;
				}
				for (int i = 0; i < this.tables.size(); i++) {
					Run.this.global.set(this.names.get(this.tables.get(i)), this.lent.get(i));
				}
				this.stubs.forEach(Run.this.global::defineFunction);
				if (this.objects != null && this.asked != null) {
					System.arraycopy(this.asked, 0, this.objects.data(), 0, this.asked.length);
				}
			}

			/**
			 * Leaves everything a question was lent, or wrote, as the start-up left it.
			 * @return whether the question left the globals as it found them, but for a
			 * table the run time makes at its first use
			 */
			private boolean takeBack() {
				boolean same = true;
				int table = 0;
				for (int i = 0; i < this.names.size(); i++) {
					LispVal was = this.left.get(i);
					boolean lentOne = table < this.tables.size() && this.tables.get(table) == i;
					LispVal held = lentOne ? this.lent.get(table++) : was;
					LispVal is = Run.this.global.lookupOrNull(this.names.get(i));
					if (is != held) {
						// a table the run time makes at its first use says nothing of the
						// answer, nor does the vector of the class objects the members'
						// texts name by number; a count it kept, an identity hash's, may
						// be in it
						same &= held instanceof LispNil
								&& (is instanceof LispHashTable || JDK_TYPES_MADE.equals(this.names.get(i)));
					}
					if (is != was) {
						Run.this.global.set(this.names.get(i), was);
					}
				}
				this.initializers.forEach(Run.this.global::defineFunction);
				if (this.objects != null && this.kept != null) {
					System.arraycopy(this.kept, 0, this.objects.data(), 0, this.kept.length);
				}
				List<LispArray> given = Run.this.classed.subList(this.classed, Run.this.classed.size());
				for (LispArray array : given) {
					if (this.arrays.contains(array)) {
						array.setJavaClass(null);
					}
				}
				given.clear();
				for (LispInstance type : this.classes) {
					for (String cache : StartupFold.CLASS_CACHES) {
						int slot = type.layout().slotIndex(cache);
						if (slot >= 0 && !(type.slot(slot) instanceof LispNil)) {
							type.setSlot(slot, LispNil.INSTANCE);
						}
					}
				}
				if (!same) {
					this.lentFresh = false;
				}
				return same;
			}

			@Override
			public @Nullable LispVal call(String function, List<LispVal> arguments) {
				synchronized (Run.this.evaluator) {
					return evaluates(function, arguments, this.budgetSteps);
				}
			}

			@Override
			public @Nullable LispVal ask(String function, List<LispVal> arguments) {
				return asks(function, arguments, this.budgetSteps);
			}

			@Override
			public @Nullable LispVal tell(String function, List<LispVal> arguments) {
				return asks(function, arguments, TABLE_STEPS);
			}

			private @Nullable LispVal asks(String function, List<LispVal> arguments, long steps) {
				synchronized (Run.this.evaluator) {
					List<Written> written = new ArrayList<>(Run.this.written);
					LispVal answer = null;
					boolean same = false;
					lend();
					try {
						answer = evaluates(function, arguments, steps);
					}
					finally {
						Run.this.written.clear();
						Run.this.written.addAll(written);
						same = takeBack();
					}
					return same ? answer : null;
				}
			}

			@Override
			public void close() {
				// each question left the run as the start-up left it
			}

		}

		/**
		 * The global holding the class objects the texts of the JDK's members name by
		 * number, a vector made at its first use ({@code JavaLowering.JDK_TYPES_MADE}):
		 * of the class objects alone, whenever it is made.
		 */
		private static final String JDK_TYPES_MADE = "%jdk-types%made";

		/**
		 * How many calls and loop steps a table of a class's members may take
		 * ({@code StartupFold.MEMBER_TABLES}): it splits its class's line.
		 */
		private static final long TABLE_STEPS = 2_000_000L;

		/** What the function running a class's static initialization is named by. */
		private static final String INITIALIZER = ".<clinit>";

		/** What the variable telling that it ran is named by, after the function's. */
		private static final String INITIALIZED = "%done";

		/**
		 * What that variable holds then in a program of threads, where others hold true.
		 */
		private static final String ENDED = ":ENDED";

		/**
		 * Whether a function runs the static initialization of a class the start-up left
		 * initialized without a failure: called again it answers nil and does nothing.
		 * @param function the function's name
		 */
		private boolean initialized(String function) {
			LispVal state = function.endsWith(INITIALIZER) ? this.global.lookupOrNull(function + INITIALIZED) : null;
			return state instanceof LispTrue || state instanceof LispSymbol symbol && symbol.name().equals(ENDED);
		}

		/** The name a global of the program is bound by, or null where it is not. */
		private @Nullable String named(LispSymbol symbol) {
			if (this.global.lookupOrNull(symbol.name()) != null) {
				return symbol.name();
			}
			return this.evaluator.resolvePackages(symbol) instanceof LispSymbol resolved
					&& this.global.lookupOrNull(resolved.name()) != null ? resolved.name() : null;
		}

		/** Sets a global the run defined, where it is bound. */
		void setGlobal(LispSymbol symbol, LispVal value) {
			String name = named(symbol);
			if (name != null) {
				this.global.set(name, value);
			}
		}

		/** The value a global has, by its symbol as the program spells it, or null. */
		@Nullable LispVal valueOf(LispSymbol symbol) {
			LispVal value = this.global.lookupOrNull(symbol.name());
			if (value == null && this.evaluator.resolvePackages(symbol) instanceof LispSymbol resolved
					&& !resolved.name().equals(symbol.name())) {
				value = this.global.lookupOrNull(resolved.name());
			}
			return value;
		}

	}

	// --- the image ---------------------------------------------------------------------

	/** One heap object's record. */
	private record Made(LispVal object, int kind) {
	}

	/** A closure's maker and what it captured. */
	private record Captured(LispLambda closure, int maker, List<LispVal> values, boolean direct) {
	}

	/** The heap the start-up left, and the program that starts from it. */
	static final class Image {

		private final Run run;

		private final List<LispVal> program;

		/**
		 * The program resolved, and its forms beside the forms resolved: every walk's.
		 */
		private StartupFold.@Nullable Prepared prepared;

		/** The same, under way on a thread of its own; or {@code null}. */
		private @Nullable PreparedAhead preparedAhead;

		private final int entry;

		/** The globals the program defines, in the order of their definitions. */
		private final LinkedHashMap<String, LispSymbol> globals = new LinkedHashMap<>();

		private final Set<String> globalNames = new HashSet<>();

		private final Set<String> functionNames = new HashSet<>();

		private final Map<String, LispSymbol> functionSymbols = new HashMap<>();

		/** Every lambda form of the program, by the body its closures hold. */
		private final IdentityHashMap<List<LispVal>, LispCons> lambdaForms = new IdentityHashMap<>();

		/** The top-level form each lambda form lies in. */
		private final IdentityHashMap<LispCons, Integer> lambdaHomes = new IdentityHashMap<>();

		/**
		 * The program's cons of each cons the interpreter ran, where the resolution made
		 * another of it.
		 */
		private final IdentityHashMap<LispCons, LispCons> sources = new IdentityHashMap<>();

		/** The form a lambda form is evaluated as: itself or its (function ...). */
		private final IdentityHashMap<LispCons, LispCons> lambdaSites = new IdentityHashMap<>();

		private final List<Made> objects = new ArrayList<>();

		private final IdentityHashMap<LispVal, Integer> index = new IdentityHashMap<>();

		private final List<LispVal> atoms = new ArrayList<>();

		private final Map<String, Integer> atomIndex = new HashMap<>();

		/** The forms the makers vector holds, by index. */
		private final List<LispVal> makers = new ArrayList<>();

		private final Map<String, Integer> layoutMakers = new HashMap<>();

		/** The tags of the instances, by the number %startup-new makes each by. */
		private final List<String> layoutTags = new ArrayList<>();

		/** The maker a closure named last. */
		private int lastMaker;

		private final IdentityHashMap<LispCons, Integer> closureMakers = new IdentityHashMap<>();

		private final IdentityHashMap<LispCons, Integer> closureCounts = new IdentityHashMap<>();

		private final IdentityHashMap<LispVal, Integer> functionMakers = new IdentityHashMap<>();

		/** The lambda forms definitions hold, each replaced by a call of its maker. */
		private final IdentityHashMap<LispCons, LispVal> replacements = new IdentityHashMap<>();

		private final List<LispVal> closureDefuns = new ArrayList<>();

		private final IdentityHashMap<LispLambda, Captured> captures = new IdentityHashMap<>();

		/**
		 * The strings the objects begin with, each the program's literal of its text: a
		 * literal the heap holds, or a piece a computed string is made of.
		 */
		private final List<LispString> literals = new ArrayList<>();

		/** The literal string of each text, one object for every literal of that text. */
		private final Map<String, LispVal> literalByText = new HashMap<>();

		/** A literal string the heap holds by its text's one object. */
		private final IdentityHashMap<LispVal, LispVal> aliases = new IdentityHashMap<>();

		/**
		 * The strings a computed string is made of -- one for a copy, two for a
		 * concatenation, the text it is characters of -- and a fill string's content.
		 */
		private final IdentityHashMap<LispVal, LispVal[]> pieces = new IdentityHashMap<>();

		/**
		 * Where the characters of a string that is a part of a text start, and how many.
		 */
		private final IdentityHashMap<LispVal, int[]> slices = new IdentityHashMap<>();

		/** How many characters the image holds of its own. */
		private int ownText;

		/**
		 * The texts of the {@link #PIECE} strings, one after the other, or null for none.
		 */
		private @Nullable String pieceText;

		/**
		 * The table {@code String.intern()} answers from ({@code %java-interned}), whose
		 * entries {@link #reach} leaves to {@link #keepPooled}, or null.
		 */
		private @Nullable LispHashTable pool;

		/** The entries of {@link #pool} the image holds. */
		private List<LispHashTable.Entry> pooled = List.of();

		/** How many of the literal strings are {@link #PIECE}s. */
		private int pieceCount;

		private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		/**
		 * The numbers the bytes hold of each thing the decoder tells apart by a
		 * {@code case}, by the variable it tells them by ({@code startup-image.lisp}):
		 * the kinds of object, a hash table's tests, a packed vector's widths, whether a
		 * vector with a fill pointer is adjustable, how a string that is no simple one is
		 * filled, a typed vector's element types.
		 */
		private final Map<String, Set<Integer>> held = new HashMap<>();

		/** The index of the object a value named last, of those no string. */
		private int lastObject;

		/** The index of the string a value named last. */
		private int lastString;

		/**
		 * Whether the values name the strings and the hot objects past the constants
		 * ({@link #FAR}), the decoder's {@code (case far ..)} chosen so.
		 */
		private boolean far;

		/** Whether a simple vector ending in nils is a {@link #SHORT_VECTOR}. */
		private boolean shortVectors;

		/**
		 * The objects named by their places among the hot ones ({@link #FAR}), by their
		 * indices: the ones most often named, written once at the head of the bytes.
		 */
		private Map<Integer, Integer> hot = Map.of();

		/**
		 * How many times the values name each object, counted where the bytes are written
		 * the first time, or null where they are not counted.
		 */
		private int @Nullable [] named;

		/**
		 * Of each {@code if} the fold decided, its arm no run takes: 1 the consequent, 2
		 * the alternative, {@link StartupFold#BOTH_ARMS} both, its test never returning.
		 */
		private final IdentityHashMap<LispCons, Integer> deadArms = new IdentityHashMap<>();

		/**
		 * The calls of a function no run makes, each with how many of its arguments a run
		 * may evaluate: the call is those, then the trap.
		 */
		private final IdentityHashMap<LispCons, Integer> deadCalls = new IdentityHashMap<>();

		/**
		 * The structures no instance of which, nor of one including them, the heap holds
		 * or a run makes ({@link StartupFold#unmadeStructures}).
		 */
		private Set<String> unmade = Set.of();

		private final IdentityHashMap<LispCons, LispVal> tailCauses = new IdentityHashMap<>();

		/** The rests of bodies no run reaches: what follows a form that never returns. */
		private final Set<LispCons> deadTails = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

		/** The definitions of the functions no kept code names. */
		private final Set<LispVal> deadDefuns = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

		/** The globals kept code reads, or {@code null} for every one. */
		private @Nullable Set<String> keptGlobals;

		/** The names kept code spells, or {@code null} where no fold was run. */
		private @Nullable Set<String> keptNames;

		/** The class the start-up gave an array, by the array. */
		private final IdentityHashMap<LispVal, LispVal> arrayClasses = new IdentityHashMap<>();

		/**
		 * What the decoder's {@code case} over each of these names is, decided here: the
		 * forms of its clause 1 or 0 ({@link #held}).
		 */
		private final Map<String, Boolean> decided = new HashMap<>();

		private @Nullable String foldSummary;

		/**
		 * The values the module writes again from its own clock as it starts
		 * ({@link Restamp}).
		 */
		private final List<Restamp> restamps;

		/**
		 * The cells of the heap's objects a re-stamp writes, by object: an instance's
		 * slots, a cons's car ({@link Place#CAR}). What the fold reads there is a number
		 * it does not know.
		 */
		private final IdentityHashMap<LispVal, BitSet> restampedCells = new IdentityHashMap<>();

		/** The globals a re-stamp writes, by their names as the program spells them. */
		private final Set<String> restampedGlobals = new HashSet<>();

		/** How many values the module writes again from its clock as it starts. */
		private int restampsWritten;

		/**
		 * The objects the module makes again of a value it wrote from its clock, after
		 * those values ({@link Remake}).
		 */
		private final List<Remake> remakes;

		/** How many objects the module makes again as it starts. */
		private int remakesCalled;

		Image(Run run, List<LispVal> program, int entry, List<Restamp> restamps, List<Remake> remakes) {
			this.run = run;
			this.program = program;
			this.entry = entry;
			this.restamps = restamps;
			this.remakes = remakes;
			for (LispArray array : run.classed) {
				LispVal given = array.javaClass();
				if (given != null) {
					this.arrayClasses.put(array, given);
				}
			}
			for (Restamp restamp : restamps) {
				Place place = restamp.place();
				if (place.holder() != null) {
					this.restampedCells.computeIfAbsent(place.holder(), key -> new BitSet()).set(place.cell());
				}
				else {
					this.restampedGlobals.add(Objects.requireNonNull(place.global()));
				}
			}
			for (int i = 0; i < program.size(); i++) {
				LispVal form = program.get(i);
				if (isGlobalDefiner(form) && i < entry) {
					LispSymbol name = (LispSymbol) ((LispCons) ((LispCons) form).cdr()).car();
					this.globals.putIfAbsent(name.name(), name);
					this.globalNames.add(name.name());
				}
				String member = member(form);
				if (LispNames.DEFCONSTANT.equals(member) && ((LispCons) form).cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name) {
					this.globalNames.add(name.name());
				}
				LispVal definition = LispMacroExpander.structDefinitionPayload(form);
				if (definition == null) {
					definition = form;
				}
				if ((LispNames.DEFUN.equals(member(definition)) || "ASYNC-DEFUN".equals(member(definition))
						|| LispNames.DEFMACRO.equals(member(definition)))
						&& ((LispCons) definition).cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name) {
					this.functionNames.add(name.name());
					this.functionSymbols.putIfAbsent(name.name(), name);
				}
				indexLambdas(form, i);
				Pair pair = run.resolved.get(i);
				if (pair != null) {
					correspond(pair.source(), pair.resolved());
				}
			}
			for (Map.Entry<LispCons, LispCons> source : this.sources.entrySet()) {
				if (!LispNames.LAMBDA.equals(member(source.getKey()))) {
					continue;
				}
				if (this.lambdaHomes.containsKey(source.getValue())) {
					this.ranLambdas.add(new LispCons[] { source.getKey(), source.getValue() });
				}
				LispEvaluator.LambdaSite site = this.run.evaluator.lambdaSite(source.getKey());
				if (site != null && this.lambdaHomes.containsKey(source.getValue())) {
					this.lambdaForms.putIfAbsent(site.shape().body(), source.getValue());
				}
			}
		}

		/**
		 * Pairs each cons of a form as the interpreter resolved it with the program's,
		 * the two walked together while their shapes agree. One the resolution handed
		 * back as it was read is the program's own, and so is everything in it: nearly
		 * every form.
		 */
		private void correspond(LispVal source, LispVal resolved) {
			ArrayDeque<LispVal[]> work = new ArrayDeque<>();
			work.push(new LispVal[] { source, resolved });
			while (!work.isEmpty()) {
				LispVal[] pair = work.pop();
				if (pair[0] == pair[1] || !(pair[0] instanceof LispCons original) || !(pair[1] instanceof LispCons made)
						|| this.sources.containsKey(made)) {
					continue;
				}
				this.sources.put(made, original);
				work.push(new LispVal[] { original.cdr(), made.cdr() });
				work.push(new LispVal[] { original.car(), made.car() });
			}
		}

		/**
		 * The program's form of a closure, for a walk of the fold: also of one a question
		 * of the walk made ({@link Run.Questions}), whose form the interpreter may have
		 * run first there -- the forms it ran are then asked again.
		 */
		private @Nullable LispCons lambdaFormOf(LispLambda closure) {
			synchronized (this.lambdaForms) {
				LispCons form = this.lambdaForms.get(closure.body());
				if (form != null || this.formless.containsKey(closure.body())) {
					return form;
				}
				synchronized (this.run.evaluator) {
					for (LispCons cons : this.lambdaHomes.keySet()) {
						LispEvaluator.LambdaSite site = this.run.evaluator.lambdaSite(cons);
						if (site != null) {
							this.lambdaForms.putIfAbsent(site.shape().body(), cons);
						}
					}
					for (LispCons[] ran : this.ranLambdas) {
						LispEvaluator.LambdaSite site = this.run.evaluator.lambdaSite(ran[0]);
						if (site != null) {
							this.lambdaForms.putIfAbsent(site.shape().body(), ran[1]);
						}
					}
				}
				form = this.lambdaForms.get(closure.body());
				if (form == null) {
					this.formless.put(closure.body(), Boolean.TRUE);
				}
				return form;
			}
		}

		/** The bodies of the closures no form of the program is the form of. */
		private final IdentityHashMap<List<LispVal>, Boolean> formless = new IdentityHashMap<>();

		/**
		 * The lambda forms as the interpreter resolved them, each beside the program's.
		 */
		private final List<LispCons[]> ranLambdas = new ArrayList<>();

		private void indexLambdas(LispVal form, int home) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
			work.push(form);
			while (!work.isEmpty()) {
				LispVal next = work.pop();
				if (!(next instanceof LispCons cons) || seen.put(cons, Boolean.TRUE) != null) {
					continue;
				}
				if (isQuote(cons)) {
					continue;
				}
				String member = member(cons);
				if (LispNames.LAMBDA.equals(member)) {
					LispEvaluator.LambdaSite site = this.run.evaluator.lambdaSite(cons);
					if (site != null) {
						this.lambdaForms.putIfAbsent(site.shape().body(), cons);
					}
					this.lambdaHomes.putIfAbsent(cons, home);
					this.lambdaSites.putIfAbsent(cons, cons);
				}
				if (LispNames.FUNCTION.equals(member) && cons.cdr() instanceof LispCons rest
						&& LispNames.LAMBDA.equals(member(rest.car()))) {
					this.lambdaSites.put((LispCons) rest.car(), cons);
				}
				work.push(cons.cdr());
				work.push(cons.car());
			}
		}

		String summary() {
			int closures = 0;
			for (Made made : this.objects) {
				if (made.kind() == CLOSURE) {
					closures++;
				}
			}
			int computed = 0;
			for (Made made : this.objects) {
				if (made.kind() == COPY || made.kind() == CONCAT || made.kind() == SLICE) {
					computed++;
				}
			}
			return (this.foldSummary != null ? "fold: " + this.foldSummary + "; " : "") + this.objects.size()
					+ " objects (" + closures + " closures, " + this.literals.size() + " literal strings and "
					+ this.pieceCount + " pieces of " + (this.pieceText == null ? 0 : this.pieceText.length())
					+ " characters, " + computed + " computed ones of " + this.ownText + " characters), "
					+ this.atoms.size() + " atoms, " + this.makers.size() + " makers, " + this.closureDefuns.size()
					+ " closure functions, " + this.globals.size() + " globals, " + this.bytes.size() + " bytes"
					+ (this.far ? " (" + this.hot.size() + " hot objects, the strings by a cursor of their own)" : "")
					+ (this.shortVectors ? " (vectors ending in nils filled up to them)" : "") + ", "
					+ this.run.written.size() + " writes"
					+ (this.restampsWritten > 0 ? ", " + this.restampsWritten + " values re-stamped where it starts"
							: "")
					+ (this.remakesCalled > 0 ? ", " + this.remakesCalled + " objects made again of them" : "");
		}

		/** The program that starts from the heap. */
		List<LispVal> rewrite() {
			checkInterpreterGlobals();
			forgetCaches();
			if (FOLD) {
				fold();
			}
			// The globals' values, every object they reach indexed.
			List<LispVal> values = new ArrayList<>();
			List<LispSymbol> objectGlobals = new ArrayList<>();
			Map<String, LispVal> literals = new HashMap<>();
			Set<String> unbound = new HashSet<>();
			Set<String> stamped = new HashSet<>();
			LispHashTable identities = identities();
			// of what makes that table, the whole: the fold read the one there is
			LispVal giving = identities == null ? null : definitionOf(IDENTITY_NUMBER);
			if (identities != null) {
				literals.put(IDENTITIES, LispNil.INSTANCE);
				literals.put(IDENTITY_COUNT, new LispInteger(0));
			}
			for (LispSymbol symbol : this.globals.values()) {
				if (literals.containsKey(symbol.name())) {
					continue;
				}
				LispVal value = this.run.valueOf(symbol);
				if (value == null || value == Environment.SPECIAL) {
					unbound.add(symbol.name());
					continue;
				}
				if (this.restampedGlobals.contains(symbol.name())) {
					// nil in its definition, no literal a backend may fold: the value is
					// the instance's, written where it starts
					(this.keptGlobals != null && !this.keptGlobals.contains(symbol.name()) ? unbound : stamped)
						.add(symbol.name());
					continue;
				}
				LispVal literal = literal(value);
				if (literal != null) {
					literals.put(symbol.name(), literal);
					continue;
				}
				if (this.keptGlobals != null && !this.keptGlobals.contains(symbol.name())) {
					// no kept code reads it: left unbound, so a read the fold missed
					// fails
					unbound.add(symbol.name());
					continue;
				}
				objectGlobals.add(symbol);
				values.add(value);
			}
			this.pool = interned();
			for (LispVal value : values) {
				reach(value);
			}
			LispArray classed = classed();
			if (classed != null) {
				values.add(classed);
				reach(classed);
			}
			if (identities != null) {
				LispArray numbered = numbered(identities);
				values.add(numbered);
				reach(numbered);
			}
			keepPooled();
			cutStrings();
			order();
			writeBytes(values);
			// The program: the definitions, the globals' definitions with their values,
			// the closures' functions and the decoder, the heap's globals set, what the
			// start-up wrote, the definitions after the entry.
			List<LispVal> out = new ArrayList<>();
			for (int i = 0; i < this.entry; i++) {
				LispVal form = this.program.get(i);
				if (isGlobalDefiner(form)) {
					LispCons cons = (LispCons) form;
					LispSymbol name = (LispSymbol) ((LispCons) cons.cdr()).car();
					if (unbound.contains(name.name())) {
						out.add(list(new LispSymbol(LispNames.DEFVAR), name));
					}
					else {
						LispVal literal = literals.get(name.name());
						out.add(list(cons.car(), name, literal != null ? literal : LispNil.INSTANCE));
					}
				}
				else if (isDefinition(form) && !this.deadDefuns.contains(form)) {
					out.add(form == giving ? form : replaced(form));
				}
			}
			for (LispVal closure : this.closureDefuns) {
				out.add(folded(closure));
			}
			out.addAll(instanceMakers());
			this.decided.put("FAR", this.far);
			this.decided.put("CLASSED", classed != null);
			this.decided.put("NUMBERED", identities != null);
			for (LispVal form : LispReader.readAllFromString(StartupImageSource.TEXT)) {
				LispVal made = held(form);
				if (made != null) {
					out.add(made);
				}
			}
			out.addAll(globalsSet(objectGlobals, classed != null, identities != null, stamped));
			for (Written written : this.run.written) {
				out.add(list(new LispSymbol("WRITE-STRING"), LispString.literal(decode(written.bytes())),
						new LispSymbol(written.error() ? LispNames.ERROR_OUTPUT_VAR : LispNames.STANDARD_OUTPUT_VAR)));
			}
			for (int i = this.entry + 1; i < this.program.size(); i++) {
				LispVal form = this.program.get(i);
				if (!this.deadDefuns.contains(form)) {
					out.add(replaced(form));
				}
			}
			return withoutUnnamedStructures(new Unmade(out, this.unmade).program());
		}

		/**
		 * The program without the structures of the Java program no other form names --
		 * by its tag, its name, a constructor, its predicate or an accessor -- and no
		 * kept structure includes: no instance of one can be made or tested, and the
		 * image holds none (the makers name the tags of those it holds). A wasm module
		 * lays out every structure its program defines (some 130 B of data each, its
		 * tag's and its slots' names among them), named or not.
		 */
		private static List<LispVal> withoutUnnamedStructures(List<LispVal> out) {
			Set<String> named = new HashSet<>();
			IdentityHashMap<LispVal, LispMacroExpander.StructDefinedNames> structures = new IdentityHashMap<>();
			for (LispVal form : out) {
				LispMacroExpander.StructDefinedNames names = LispMacroExpander.defstructDefinedNames(form);
				if (names != null && StartupFold.isJavaName(names.structName())) {
					structures.put(form, names);
				}
				else {
					namesIn(form, named);
				}
			}
			Set<LispVal> kept = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
			boolean more = true;
			while (more) {
				more = false;
				for (Map.Entry<LispVal, LispMacroExpander.StructDefinedNames> structure : structures.entrySet()) {
					if (!kept.contains(structure.getKey()) && isNamed(structure.getValue(), named)) {
						kept.add(structure.getKey());
						// what it includes, and what its slots' initial values name
						namesIn(((LispCons) structure.getKey()).cdr(), named);
						more = true;
					}
				}
			}
			if (kept.size() == structures.size()) {
				return out;
			}
			List<LispVal> left = new ArrayList<>();
			for (LispVal form : out) {
				if (!structures.containsKey(form) || kept.contains(form)) {
					left.add(form);
				}
			}
			return left;
		}

		private static boolean isNamed(LispMacroExpander.StructDefinedNames structure, Set<String> named) {
			if (named.contains(LispLayout.STRUCT_TAG_PREFIX + structure.structName())
					|| named.contains(structure.structName())) {
				return true;
			}
			for (String name : structure.definedNames()) {
				if (named.contains(name)) {
					return true;
				}
			}
			for (String slot : structure.ownSlotBases()) {
				for (String accessor : structure.accessorSpellings(slot)) {
					if (named.contains(accessor)) {
						return true;
					}
				}
			}
			return false;
		}

		/** The names of the symbols a form holds, in a quoted vector too. */
		private static void namesIn(LispVal form, Set<String> into) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(form);
			while (!work.isEmpty()) {
				switch (work.pop()) {
					case LispCons cons -> {
						work.push(cons.car());
						work.push(cons.cdr());
					}
					case LispSymbol symbol -> into.add(symbol.name());
					case LispArray array -> {
						for (LispVal element : array.data()) {
							if (element != null) {
								work.push(element);
							}
						}
					}
					default -> {
					}
				}
			}
		}

		/**
		 * The program without the structures of the Java program no run can make
		 * ({@link StartupFold#unmadeStructures}) where kept code names them only to test
		 * them or to make one where no run goes: their tags out of the tag lists of
		 * {@code %obj-which} and {@code %obj-is}, a call of one's predicate nil, a call
		 * making one the trap. A test of a tag no instance can carry is false; with no
		 * form naming a structure, {@link #withoutUnnamedStructures} leaves it out. A
		 * read or a write of one's field is its object, then {@code NullPointerException}
		 * ({@code %java-npe}), the value written evaluated between: the lowering applies
		 * an accessor to an object of its class or to null alone (where the program does
		 * not pollute a generic type's heap), and no run makes an object of the class, so
		 * the read throws what a read through null does. One kept code names otherwise --
		 * an accessor as a function or a place no plain {@code setf} writes, a quoted
		 * name -- keeps its tags, so whatever makes one is still told by them.
		 */
		private static final class Unmade {

			private final List<LispVal> out;

			/** The candidates' definitions, by form. */
			private final IdentityHashMap<LispVal, String> definitions = new IdentityHashMap<>();

			/**
			 * Every name of each candidate: its tag, the names it defines, its accessors.
			 */
			private final Map<String, Set<String>> names = new HashMap<>();

			/**
			 * Of each candidate: its tag and name in a tag list, its predicate, its
			 * makers.
			 */
			private final Map<String, String> tags = new HashMap<>();

			private final Map<String, String> predicates = new HashMap<>();

			private final Map<String, String> makers = new HashMap<>();

			/**
			 * Of each candidate: its accessors, its included slots' among them; none
			 * where the program has no {@code %java-npe} to throw what reading through
			 * null does.
			 */
			private final Map<String, String> accessors = new HashMap<>();

			Unmade(List<LispVal> out, Set<String> unmade) {
				this.out = out;
				if (unmade.isEmpty()) {
					return;
				}
				boolean throwsNull = false;
				for (LispVal form : out) {
					throwsNull |= form instanceof LispCons defun && defun.car() instanceof LispSymbol head
							&& LispNames.DEFUN.equals(head.name()) && defun.cdr() instanceof LispCons named
							&& named.car() instanceof LispSymbol name && JAVA_NPE.equals(name.name());
				}
				Map<String, String> includes = new HashMap<>();
				Map<String, List<String>> slots = new HashMap<>();
				List<LispMacroExpander.StructDefinedNames> candidates = new ArrayList<>();
				for (LispVal form : out) {
					LispMacroExpander.StructDefinedNames defined = LispMacroExpander.defstructDefinedNames(form);
					if (defined == null) {
						continue;
					}
					slots.put(defined.structName(), defined.ownSlotBases());
					if (defined.includeParent() != null) {
						includes.put(defined.structName(), defined.includeParent());
					}
					if (StartupFold.isJavaName(defined.structName()) && unmade.contains(defined.structName())) {
						candidates.add(defined);
						this.definitions.put(form, defined.structName());
						index(defined.structName(), (LispCons) form);
					}
				}
				for (LispMacroExpander.StructDefinedNames defined : candidates) {
					Set<String> all = new HashSet<>(defined.definedNames());
					all.add(LispLayout.STRUCT_TAG_PREFIX + defined.structName());
					// its accessors, of the slots it includes too
					for (String at = defined.structName(); at != null; at = includes.get(at)) {
						for (String slot : slots.getOrDefault(at, List.of())) {
							for (String accessor : defined.accessorSpellings(slot)) {
								all.add(accessor);
								if (throwsNull) {
									this.accessors.put(accessor, defined.structName());
								}
							}
						}
					}
					this.names.put(defined.structName(), all);
				}
			}

			/**
			 * A candidate's tag, predicate and makers, read off its definition's options.
			 */
			private void index(String name, LispCons form) {
				this.tags.put(LispLayout.STRUCT_TAG_PREFIX + name, name);
				this.tags.put(name, name);
				String predicate = name + "-P";
				String copier = "COPY-" + name;
				boolean constructed = false;
				boolean askedDefaultConstructor = false;
				if (form.cdr() instanceof LispCons rest && rest.car() instanceof LispCons header) {
					for (LispVal option = header.cdr(); option instanceof LispCons o; option = o.cdr()) {
						if (!(o.car() instanceof LispCons opt) || !(opt.car() instanceof LispSymbol key)) {
							continue;
						}
						LispVal arg = opt.cdr() instanceof LispCons a ? a.car() : LispNil.INSTANCE;
						String given = arg instanceof LispSymbol s && !(arg instanceof LispNil) ? s.name() : null;
						switch (key.name()) {
							case ":CONSTRUCTOR" -> {
								constructed = true;
								askedDefaultConstructor |= opt.cdr() instanceof LispNil;
								if (given != null) {
									this.makers.put(given, name);
								}
							}
							case ":PREDICATE" -> predicate = given;
							case ":COPIER" -> copier = given;
							default -> {
							}
						}
					}
				}
				if (askedDefaultConstructor || !constructed) {
					this.makers.put("MAKE-" + name, name);
				}
				if (predicate != null) {
					this.predicates.put(predicate, name);
				}
				if (copier != null) {
					this.makers.put(copier, name);
				}
			}

			/**
			 * Whether a set holds one of a few names, asked name by name of the few: the
			 * names kept code spells are some hundred thousand and a candidate's a
			 * handful, and {@code Collections.disjoint} walked the many for each
			 * candidate (5 s of a Spring Boot application's compile).
			 */
			private static boolean holdsAny(Set<String> names, Set<String> few) {
				for (String name : few) {
					if (names.contains(name)) {
						return true;
					}
				}
				return false;
			}

			/**
			 * The program, the candidates' tests and makers rewritten where no kept code
			 * names them otherwise: each named otherwise, and what it includes, is no
			 * candidate, until none is.
			 */
			List<LispVal> program() {
				if (this.names.isEmpty()) {
					return this.out;
				}
				// what kept code spells where it neither tests nor makes a candidate;
				// once
				// one is named so, what its definition names -- what it includes -- too
				Set<String> named = new HashSet<>();
				Map<String, LispVal> definitionOf = new HashMap<>();
				for (LispVal form : this.out) {
					String defined = this.definitions.get(form);
					if (defined == null) {
						spelled(form, named);
					}
					else {
						definitionOf.put(defined, form);
					}
				}
				while (true) {
					List<String> kept = new ArrayList<>();
					for (Map.Entry<String, Set<String>> candidate : this.names.entrySet()) {
						if (holdsAny(named, candidate.getValue())) {
							kept.add(candidate.getKey());
						}
					}
					if (kept.isEmpty()) {
						break;
					}
					for (String name : kept) {
						this.names.remove(name);
						spelled(Objects.requireNonNull(definitionOf.get(name)), named);
					}
					this.tags.values().removeIf(kept::contains);
					this.predicates.values().removeIf(kept::contains);
					this.makers.values().removeIf(kept::contains);
					this.accessors.values().removeIf(kept::contains);
				}
				if (this.names.isEmpty()) {
					return this.out;
				}
				List<LispVal> rewritten = new ArrayList<>(this.out.size());
				for (LispVal form : this.out) {
					rewritten.add(this.definitions.containsKey(form) ? form : rewritten(form));
				}
				return rewritten;
			}

			/**
			 * The names a form spells but a candidate's tag in a tag list, the predicate
			 * of a call of a candidate's and the maker of a call making one.
			 */
			private void spelled(LispVal form, Set<String> named) {
				ArrayDeque<LispVal> work = new ArrayDeque<>();
				work.push(form);
				while (!work.isEmpty()) {
					switch (work.pop()) {
						case LispCons cons -> {
							String head = cons.car() instanceof LispSymbol s ? s.name() : null;
							if (LispNames.QUOTE.equals(head)) {
								namesIn(cons, named);
								continue;
							}
							LispVal operands = rewrites(head) ? operands(cons, head, named) : null;
							if (operands == null && head != null && PLACES.contains(head)) {
								// a place no plain setf writes: the accessor stays
								for (LispVal rest = cons.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
									if (cell.car() instanceof LispCons place && place.car() instanceof LispSymbol read
											&& this.accessors.containsKey(read.name())) {
										named.add(read.name());
									}
								}
							}
							if (operands == null) {
								// no test or maker of a candidate: every element
								LispVal rest = cons;
								for (; rest instanceof LispCons cell; rest = cell.cdr()) {
									work.push(cell.car());
								}
								work.push(rest);
							}
							else {
								for (LispVal rest = operands; rest instanceof LispCons cell; rest = cell.cdr()) {
									work.push(cell.car());
								}
							}
						}
						case LispSymbol symbol -> named.add(symbol.name());
						case LispArray array -> namesIn(array, named);
						default -> {
						}
					}
				}
			}

			/**
			 * Of a test or a maker of a candidate: the operands evaluated in it, its tags
			 * left out (the other tags of its lists into {@code named}); else null.
			 */
			private @Nullable LispVal operands(LispCons cons, @Nullable String head, Set<String> named) {
				if (head == null) {
					return null;
				}
				if (this.makers.containsKey(head)) {
					// of no operand too: (%make-x)
					return cons.cdr();
				}
				if (!(cons.cdr() instanceof LispCons first)) {
					return null;
				}
				if (OBJ_WHICH.equals(head) || OBJ_IS.equals(head)) {
					for (LispVal rest = first.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
						LispVal datum = quotedDatum(cell.car());
						if (datum == null) {
							return null;
						}
						for (LispVal tag = datum instanceof LispSymbol ? new LispCons(datum, LispNil.INSTANCE)
								: datum; tag instanceof LispCons t; tag = t.cdr()) {
							if (t.car() instanceof LispSymbol symbol && !this.tags.containsKey(symbol.name())) {
								named.add(symbol.name());
							}
						}
					}
					return new LispCons(first.car(), LispNil.INSTANCE);
				}
				if (this.predicates.containsKey(head) && first.cdr() instanceof LispNil) {
					return first;
				}
				if (OBJ_NEW.equals(head) && quotedDatum(first.car()) instanceof LispSymbol tag
						&& this.tags.containsKey(tag.name())) {
					return first.cdr();
				}
				if (this.accessors.containsKey(head) && first.cdr() instanceof LispNil) {
					return first;
				}
				if (LispNames.SETF.equals(head) && read(first.car()) != null && first.cdr() instanceof LispCons value
						&& value.cdr() instanceof LispNil) {
					// the object, then the value
					return new LispCons(Objects.requireNonNull(read(first.car())), value);
				}
				return null;
			}

			/**
			 * The object of a read of a candidate's field, {@code (accessor object)};
			 * else null.
			 */
			private @Nullable LispVal read(LispVal form) {
				return form instanceof LispCons call && call.car() instanceof LispSymbol head
						&& this.accessors.containsKey(head.name()) && call.cdr() instanceof LispCons object
						&& object.cdr() instanceof LispNil ? object.car() : null;
			}

			/**
			 * Whether a form of the head may test, make or read a candidate, or write its
			 * field.
			 */
			private boolean rewrites(@Nullable String head) {
				return head != null && (OBJ_WHICH.equals(head) || OBJ_IS.equals(head) || OBJ_NEW.equals(head)
						|| this.predicates.containsKey(head) || this.makers.containsKey(head)
						|| this.accessors.containsKey(head)
						|| LispNames.SETF.equals(head) && !this.accessors.isEmpty());
			}

			/** A form with the candidates' tests and makers rewritten. */
			private LispVal rewritten(LispVal form) {
				if (!(form instanceof LispCons cons)) {
					return form;
				}
				String head = cons.car() instanceof LispSymbol s ? s.name() : null;
				if (LispNames.QUOTE.equals(head)) {
					return cons;
				}
				if (rewrites(head) && operands(cons, head, new HashSet<>()) != null) {
					return rewrittenTest(cons, head);
				}
				List<LispVal> items = new ArrayList<>();
				LispVal rest = cons;
				for (; rest instanceof LispCons cell; rest = cell.cdr()) {
					items.add(rewritten(cell.car()));
				}
				if (!(rest instanceof LispNil)) {
					// a dotted list: as it is
					return cons;
				}
				return LispCons.rebuiltList(cons, items);
			}

			private LispVal rewrittenTest(LispCons cons, @Nullable String head) {
				if (this.makers.containsKey(head) || OBJ_NEW.equals(head)) {
					// a maker of what no run makes: its operands, then the trap
					List<LispVal> items = new ArrayList<>();
					items.add(new LispSymbol(LispNames.PROGN));
					LispVal operands = cons.cdr();
					if (OBJ_NEW.equals(head) && operands instanceof LispCons tag) {
						operands = tag.cdr();
					}
					for (LispVal rest = operands; rest instanceof LispCons cell; rest = cell.cdr()) {
						items.add(rewritten(cell.car()));
					}
					items.add(trap("a maker of a structure no run makes"));
					return LispCons.rebuiltList(cons, items);
				}
				LispCons first = (LispCons) cons.cdr();
				if (this.accessors.containsKey(head) || LispNames.SETF.equals(head)) {
					// a read or a write of a field of what no run makes: the object, the
					// value written, then what a read through null throws
					List<LispVal> items = new ArrayList<>();
					items.add(new LispSymbol(LispNames.PROGN));
					LispVal object = LispNames.SETF.equals(head) ? Objects.requireNonNull(read(first.car()))
							: first.car();
					items.add(rewritten(object));
					if (LispNames.SETF.equals(head)) {
						items.add(rewritten(((LispCons) first.cdr()).car()));
					}
					items.add(list(new LispSymbol(JAVA_NPE)));
					return LispCons.rebuiltList(cons, items);
				}
				if (OBJ_WHICH.equals(head) || OBJ_IS.equals(head)) {
					boolean which = OBJ_WHICH.equals(head);
					List<LispVal> items = new ArrayList<>();
					items.add(cons.car());
					items.add(rewritten(first.car()));
					boolean any = false;
					for (LispVal rest = first.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
						LispVal datum = quotedDatum(cell.car());
						if (datum == null) {
							// no quoted tags: as it is (operands found none such)
							items.add(cell.car());
							any = true;
							continue;
						}
						List<LispVal> left = new ArrayList<>();
						boolean single = datum instanceof LispSymbol;
						for (LispVal tag = single ? new LispCons(datum, LispNil.INSTANCE)
								: datum; tag instanceof LispCons t; tag = t.cdr()) {
							if (!(t.car() instanceof LispSymbol symbol && this.tags.containsKey(symbol.name()))) {
								left.add(t.car());
							}
						}
						any |= !left.isEmpty();
						if (single && left.size() == 1) {
							items.add(cell.car());
						}
						else if (!single && (which || !left.isEmpty())) {
							// a list keeps its place: which answers the index of a list
							items.add(list(ReaderSymbols.QUOTE, toList(left)));
						}
					}
					if (!any) {
						return list(new LispSymbol(LispNames.PROGN), items.get(1), LispNil.INSTANCE);
					}
					return LispCons.rebuiltList(cons, items);
				}
				// a predicate no instance passes: nil, its operand evaluated
				return list(new LispSymbol(LispNames.PROGN), rewritten(first.car()), LispNil.INSTANCE);
			}

			private static @Nullable LispVal quotedDatum(LispVal form) {
				return form instanceof LispCons quoted && quoted.car() instanceof LispSymbol q
						&& LispNames.QUOTE.equals(q.name()) && quoted.cdr() instanceof LispCons datum ? datum.car()
								: null;
			}

			private static final String OBJ_WHICH = "%OBJ-WHICH";

			private static final String OBJ_IS = "%OBJ-IS";

			private static final String OBJ_NEW = "%OBJ-NEW";

			/** What a read through null throws in a Java program. */
			private static final String JAVA_NPE = "RONTOLISP::%JAVA-NPE";

			/**
			 * The operators modifying a place, whose accessor a write but a plain
			 * {@code setf}'s keeps.
			 */
			private static final Set<String> PLACES = Set.of(LispNames.SETF, "PSETF", "SHIFTF", "ROTATEF", "INCF",
					"DECF", "PUSH", "PUSHNEW", "POP", "REMF", "GETF", "CHECK-TYPE", "CCASE", "CTYPECASE", "ASSERT");

		}

		/**
		 * Empties what a class object kept of the questions the start-up asked of it and
		 * the annotations lines kept once asked: the module asks its first question
		 * again, as one without the image does, so the image holds none of it (measured
		 * 2026-12-21: 11,740 B of the spring-boot-webmvc Worker), and the fold reads the
		 * heap the module starts from.
		 */
		private void forgetCaches() {
			IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
			List<LispVal> heap = new ArrayList<>();
			for (LispSymbol global : this.globals.values()) {
				LispVal value = this.run.valueOf(global);
				if (value != null) {
					heap(value, seen, heap, new ArrayList<>(), new HashSet<>());
				}
			}
			for (LispVal object : heap) {
				if (object instanceof LispInstance instance
						&& StartupFold.CLASS_STRUCTURE.equals(instance.layout().tag())) {
					for (String cache : StartupFold.CLASS_CACHES) {
						int slot = instance.layout().slotIndex(cache);
						if (slot >= 0) {
							instance.setSlot(slot, LispNil.INSTANCE);
						}
					}
				}
			}
			this.run.setGlobal(new LispSymbol("%java-annotation-lines"), LispNil.INSTANCE);
		}

		// --- the fold ----------------------------------------------------------------

		/**
		 * Runs {@link StartupFold} over the program and the heap: the arms it finds no
		 * run takes become a trap, a function of the Java program it finds no run calls
		 * is dropped where no kept code names it, and so is the initializer of a class
		 * the start-up initialized, whose calls are none ({@link #initializes}); a global
		 * no kept code -- or kept closure -- reads is left out of the image.
		 */
		private void fold() {
			long started = System.nanoTime();
			IdentityHashMap<LispVal, List<@Nullable LispVal>> held = CHECK_HEAP ? holdings() : null;
			StartupFold analysis = walked(classObjects());
			if (held != null) {
				System.err.println("startup-image: the fold's questions left " + changes(held, holdings())
						+ " objects of the heap other than the start-up left them");
			}
			if (analysis.abandoned()) {
				// what the image adds is paid by what the fold drops: without it the
				// module is the larger one
				throw new Declined("the fold of the start-up's heap had not ended within its budget");
			}
			this.deadArms.putAll(analysis.deadArms());
			this.deadCalls.putAll(analysis.deadCalls());
			this.deadTails.addAll(analysis.deadTails());
			this.unmade = analysis.unmadeStructures();
			this.tailCauses.putAll(analysis.tailCauses());
			// The functions of the Java program no run calls, by the names kept code may
			// spell them with.
			Set<String> reached = analysis.reachedFunctions();
			Map<String, List<LispVal>> candidates = new HashMap<>();
			for (LispVal form : this.program) {
				if (LispNames.DEFUN.equals(member(form))) {
					String resolved = analysis.resolvedName(form);
					if (resolved != null && StartupFold.isJavaName(resolved)
							&& (!reached.contains(resolved) || this.run.initialized(resolved))) {
						candidates.computeIfAbsent(memberName(resolved), key -> new ArrayList<>()).add(form);
					}
				}
			}
			Map<String, LispSymbol> globalsByName = new HashMap<>();
			for (LispSymbol global : this.globals.values()) {
				globalsByName.put(memberName(global.name()), global);
			}
			boolean strings = am.ik.rontolisp.compiler.RuntimeNameProducers.anySymbolBuilder(this.program);
			Set<String> named = new HashSet<>();
			Set<String> kept = new HashSet<>();
			ArrayDeque<LispVal> scan = new ArrayDeque<>();
			for (int i = 0; i < this.program.size(); i++) {
				LispVal form = this.program.get(i);
				// the image stands for the entry as for the top-level forms before it:
				// main, and what main alone calls or reads, is no kept code's
				if (i <= this.entry && !isDefinition(form) || isGlobalDefiner(form) && i < this.entry) {
					continue;
				}
				scan.add(form);
			}
			Set<LispVal> pending = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
			candidates.values().forEach(pending::addAll);
			scan.removeIf(pending::contains);
			IdentityHashMap<LispVal, Boolean> walked = new IdentityHashMap<>();
			while (!scan.isEmpty()) {
				for (String name : names(scan.poll(), strings)) {
					if (!named.add(name)) {
						continue;
					}
					List<LispVal> defined = candidates.remove(name);
					if (defined != null) {
						scan.addAll(defined);
					}
					LispSymbol global = globalsByName.get(name);
					if (global != null && kept.add(global.name())) {
						LispVal value = this.run.valueOf(global);
						if (value != null) {
							List<LispCons> closures = new ArrayList<>();
							Set<String> calls = new HashSet<>();
							heap(value, walked, new ArrayList<>(), closures, calls);
							scan.addAll(closures);
							for (String call : calls) {
								scan.add(new LispSymbol(call));
							}
						}
					}
				}
			}
			candidates.values().forEach(this.deadDefuns::addAll);
			this.keptNames = named;
			this.keptGlobals = analysis.readsUnknown() ? null : kept;
			this.foldSummary = analysis.summary() + ", " + this.deadDefuns.size() + " functions dropped, "
					+ (this.keptGlobals == null ? "every global" : this.keptGlobals.size() + " globals") + " kept, "
					+ (System.nanoTime() - started) / 1_000_000 + " ms";
		}

		/**
		 * Whether the heap is compared before and after the fold's walks
		 * ({@code -Drontolisp.startup-image.fold.check-heap=true}): what a question of a
		 * walk writes ({@link Run.Questions}) must be none of it. A measurement, for a
		 * question added to those a walk asks.
		 */
		private static final boolean CHECK_HEAP = Boolean.getBoolean("rontolisp.startup-image.fold.check-heap");

		/**
		 * What each object the globals reach holds, by identity: an instance's slots, a
		 * vector's elements, a cons's parts, a table's keys and values.
		 */
		private IdentityHashMap<LispVal, List<@Nullable LispVal>> holdings() {
			IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
			List<LispVal> heap = new ArrayList<>();
			for (LispSymbol global : this.globals.values()) {
				LispVal value = this.run.valueOf(global);
				if (value != null) {
					heap(value, seen, heap, new ArrayList<>(), new HashSet<>());
				}
			}
			IdentityHashMap<LispVal, List<@Nullable LispVal>> held = new IdentityHashMap<>();
			for (LispVal object : heap) {
				List<@Nullable LispVal> parts = new ArrayList<>();
				switch (object) {
					case LispInstance instance -> {
						for (int i = 0; i < instance.cellCount(); i++) {
							parts.add(instance.slot(i));
						}
					}
					case LispArray array -> {
						for (LispVal element : array.data()) {
							parts.add(element);
						}
						parts.add(array.javaClass());
					}
					case LispCons cons -> {
						parts.add(cons.car());
						parts.add(cons.cdr());
					}
					case LispHashTable table -> {
						for (LispHashTable.Entry entry : table.entries()) {
							parts.add(entry.key());
							parts.add(entry.value());
						}
					}
					default -> {
					}
				}
				held.put(object, parts);
			}
			return held;
		}

		/** How many objects are in one of two holdings alone, or hold another thing. */
		private static int changes(IdentityHashMap<LispVal, List<@Nullable LispVal>> before,
				IdentityHashMap<LispVal, List<@Nullable LispVal>> after) {
			int changed = 0;
			for (Map.Entry<LispVal, List<@Nullable LispVal>> entry : after.entrySet()) {
				List<@Nullable LispVal> was = before.get(entry.getKey());
				List<@Nullable LispVal> is = entry.getValue();
				if (was == null || was.size() != is.size()) {
					changed++;
					continue;
				}
				for (int i = 0; i < was.size(); i++) {
					if (was.get(i) != is.get(i)) {
						changed++;
						break;
					}
				}
			}
			for (LispVal object : before.keySet()) {
				if (!after.containsKey(object)) {
					changed++;
				}
			}
			return changed;
		}

		/** The program resolved, and its forms beside the forms resolved, made once. */
		private StartupFold.Prepared prepared() {
			StartupFold.Prepared made = this.prepared;
			if (made == null) {
				PreparedAhead ahead = this.preparedAhead;
				made = ahead != null ? ahead.await() : null;
				if (made == null) {
					made = new StartupFold.Prepared(this.program);
				}
				this.prepared = made;
			}
			return made;
		}

		/**
		 * The fold, run over the heap: with the class objects a run makes later in their
		 * places while it runs, where there are any, and out of them again once it has.
		 * Where the fine walk may run ({@link StartupFold#FINE_JOINS}), it and the walk
		 * without its facts run side by side ({@link #walkedBeside}).
		 */
		private StartupFold walked(@Nullable Asked asked) {
			// before either of the two side-by-side walks starts its thread
			prepared();
			if (!CONSTANTS || StartupFold.FINE_JOINS <= 0) {
				return texts(asked, null, false);
			}
			// the two walks one after the other where asked to
			// (-Drontolisp.startup-image.fold.sequential=true): what the side-by-side
			// walks must give alike
			if (Boolean.getBoolean("rontolisp.startup-image.fold.sequential")) {
				return walkedSequential(asked);
			}
			return walkedBeside(asked);
		}

		/**
		 * The fold with the fine walk given up: the fine walk first, in a small part of
		 * the budget, and then the walk without its facts on what the one budget of both
		 * leaves.
		 */
		private StartupFold walkedSequential(@Nullable Asked asked) {
			if (!CONSTANTS || StartupFold.FINE_JOINS <= 0) {
				return texts(asked, null, false);
			}
			Asked objects = asked;
			StartupFold fine = texts(objects, null, true);
			if (!fine.abandoned()) {
				return fine;
			}
			if (DEBUG) {
				System.err.println("startup-image: the fine walk given up after " + fine.joins() + " joins, "
						+ fine.reachedSoFar() + " functions reached");
			}
			objects = classObjects();
			return texts(objects, fine, false);
		}

		/** The stack of the fold's threads: the compile's own depth ceiling. */
		private static final long FOLD_STACK_BYTES = 16L << 20;

		/**
		 * What one walk starts from, taken before either of two side-by-side walks runs.
		 */
		private record Starting(List<LispVal> heap, IdentityHashMap<LispVal, LispVal> frozen, @Nullable Asked asked,
				LispVal @Nullable [] data, @Nullable LispHashTable interned, boolean classObjectsMade) {
		}

		/** One of the two walks run side by side, and what it answers. */
		private static final class Side {

			volatile @Nullable StartupFold analysis;

			volatile @Nullable StartupFold result;

			volatile boolean stop;

			volatile boolean fallback;

			volatile boolean done;

			volatile @Nullable Throwable failure;

			void cancel(Object gate) {
				synchronized (gate) {
					this.stop = true;
					StartupFold current = this.analysis;
					if (current != null) {
						current.cancel();
					}
					gate.notifyAll();
				}
			}

		}

		/**
		 * The fine walk and the walk without its facts side by side: where the fine walk
		 * closes within its joins it is the fold and the other is cancelled; where it
		 * abandons, the other is the fold, on what the one budget of both leaves it. What
		 * both read of the run -- the heap and the values of the program's globals -- is
		 * taken here before either starts, and what a question of constants evaluates
		 * ({@link Run.Questions}) runs one at a time. Where the two threads cannot be
		 * made (a Web Image without threads), the walks run one after the other.
		 */
		private StartupFold walkedBeside(@Nullable Asked asked) {
			StartupFold.Prepared prepared = prepared();
			Starting fineStart = starting(asked);
			if (asked != null) {
				asked.forgotten();
			}
			Asked fullAsked = classObjects();
			Starting fullStart = starting(fullAsked);
			if (fullAsked != null) {
				fullAsked.forgotten();
			}
			LispHashTable fineInterned = interned();
			boolean fineClassObjectsMade = classObjectsMade(fineStart.data());
			Side fine = new Side();
			Side full = new Side();
			Object gate = new Object();
			Thread fineThread = null;
			Thread fullThread = null;
			try {
				fineThread = new Thread(null, () -> {
					try {
						fine.result = fineWalk(fineStart, prepared, fineInterned, fineClassObjectsMade, fine, gate);
					}
					catch (Throwable ex) {
						fine.failure = ex;
					}
					finally {
						synchronized (gate) {
							fine.done = true;
							gate.notifyAll();
						}
					}
				}, "rontolisp-startup-fold-fine", FOLD_STACK_BYTES);
				fullThread = new Thread(null, () -> {
					try {
						full.result = fullWalk(fullStart, prepared, full, gate);
					}
					catch (Throwable ex) {
						full.failure = ex;
					}
					finally {
						synchronized (gate) {
							full.done = true;
							gate.notifyAll();
						}
					}
				}, "rontolisp-startup-fold-full", FOLD_STACK_BYTES);
				fineThread.start();
				fullThread.start();
			}
			catch (Throwable ex) {
				// no threads here: the walks one after the other
				if (fineThread != null && fineThread.isAlive()) {
					fine.cancel(gate);
					join(fineThread);
				}
				return walkedSequential(classObjects());
			}
			try {
				synchronized (gate) {
					while (!fine.done) {
						gate.wait();
					}
				}
				if (fine.failure != null) {
					cancelAndJoin(full, fullThread, gate);
					throw rethrow(fine.failure);
				}
				if (fine.fallback) {
					cancelAndJoin(full, fullThread, gate);
					return walkedSequential(classObjects());
				}
				StartupFold closed = fine.result;
				if (closed == null) {
					cancelAndJoin(full, fullThread, gate);
					return walkedSequential(classObjects());
				}
				if (closed.textsUnsound()) {
					// a string a call of constants answered may have been written in
					// place:
					// the fine walk again, those strings no texts
					cancelAndJoin(full, fullThread, gate);
					if (DEBUG) {
						System.err.println("startup-image: the fold walked again, its strings of constants no texts");
					}
					StartupFold again = collect(classObjects(), null, false, true);
					if (!again.abandoned()) {
						return again;
					}
					if (DEBUG) {
						System.err.println("startup-image: the fine walk given up after " + again.joins() + " joins, "
								+ again.reachedSoFar() + " functions reached");
					}
					return texts(classObjects(), again, false);
				}
				if (!closed.abandoned()) {
					cancelAndJoin(full, fullThread, gate);
					return closed;
				}
				if (DEBUG) {
					System.err.println("startup-image: the fine walk given up after " + closed.joins() + " joins, "
							+ closed.reachedSoFar() + " functions reached");
				}
				synchronized (gate) {
					while (!full.done) {
						gate.wait();
					}
				}
				if (full.failure != null) {
					throw rethrow(full.failure);
				}
				if (full.fallback) {
					return walkedSequential(classObjects());
				}
				StartupFold analysis = full.result;
				if (analysis == null) {
					return walkedSequential(classObjects());
				}
				analysis.afterAbandoning(closed);
				if (analysis.textsUnsound()) {
					if (DEBUG) {
						System.err.println("startup-image: the fold walked again, its strings of constants no texts");
					}
					return collect(classObjects(), closed, false, false);
				}
				return analysis;
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			finally {
				join(fullThread);
			}
		}

		private void cancelAndJoin(Side side, Thread thread, Object gate) {
			side.cancel(gate);
			join(thread);
		}

		private void join(Thread thread) {
			boolean interrupted = false;
			while (thread.isAlive()) {
				try {
					thread.join();
				}
				catch (InterruptedException ex) {
					interrupted = true;
				}
			}
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}

		private static RuntimeException rethrow(Throwable ex) {
			if (ex instanceof Error error) {
				throw error;
			}
			if (ex instanceof RuntimeException runtime) {
				return runtime;
			}
			return new IllegalStateException(ex);
		}

		/**
		 * The heap, and the values the program's globals hold, as one walk of the fold
		 * sees them; with the class objects a run makes later in their places where a
		 * walk is given them, its own copy of what the vector then holds.
		 */
		private Starting starting(@Nullable Asked asked) {
			List<LispVal> heap = new ArrayList<>();
			IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
			for (LispSymbol global : this.globals.values()) {
				LispVal value = this.run.valueOf(global);
				if (value != null) {
					heap(value, seen, heap, new ArrayList<>(), new HashSet<>());
				}
			}
			IdentityHashMap<LispVal, LispVal> frozen = new IdentityHashMap<>();
			for (LispVal form : this.program) {
				if ((LispNames.DEFVAR.equals(member(form)) || "DEFPARAMETER".equals(member(form)))
						&& form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name) {
					frozen.put(form, frozenGlobal(name));
				}
			}
			return new Starting(heap, frozen, asked, asked == null ? null : asked.vector().data().clone(), null, false);
		}

		private StartupFold newWalk(Starting start, StartupFold.Prepared prepared) {
			return startingWith(new StartupFold(this.program, prepared, definition -> start.frozen().get(definition),
					start.heap(), this::lambdaFormOf, start.asked() == null ? null : start.asked().vector(),
					start.data(), this.restampedCells));
		}

		/**
		 * Tells a walk of the fold the calls the module makes as it starts, of the
		 * functions that make objects of the heap again ({@link Remake}): code that runs,
		 * given the object and a number the walk does not know, so that what it writes is
		 * no more what the start-up left and what it calls is kept.
		 */
		private StartupFold startingWith(StartupFold analysis) {
			analysis.arrayClasses(this.arrayClasses);
			for (Remake remake : this.remakes) {
				analysis.startsWith(definitionOf(remake.function()), remake.object(), remake.cell());
			}
			return analysis;
		}

		/** The program's definition of a function, by its name. */
		private LispVal definitionOf(String function) {
			for (LispVal form : this.program) {
				if (LispNames.DEFUN.equals(member(form)) && ((LispCons) form).cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name && name.name().equals(function)) {
					return form;
				}
			}
			throw new Declined("the program does not define " + function);
		}

		/**
		 * The value the start-up left in a global, for the fold: none, which it takes for
		 * anything, where it is unbound or written again where an instance starts.
		 */
		private @Nullable LispVal frozenGlobal(LispSymbol name) {
			if (this.restampedGlobals.contains(name.name())) {
				return null;
			}
			LispVal value = this.run.valueOf(name);
			return value == null || value == Environment.SPECIAL ? null : value;
		}

		/**
		 * The fine walk on its thread, under the fine walk's joins
		 * ({@link StartupFold#finely}).
		 */
		private @Nullable StartupFold fineWalk(Starting start, StartupFold.Prepared prepared,
				@Nullable LispHashTable interned, boolean classObjectsMade, Side self, Object gate) {
			StartupFold analysis = newWalk(start, prepared);
			synchronized (gate) {
				self.analysis = analysis;
				if (self.stop) {
					analysis.cancel();
					return null;
				}
				gate.notifyAll();
			}
			if (start.asked() != null
					&& !analysis.filledAsAsked(start.asked().vector(), start.asked().places(), CLASS_OBJECT)) {
				self.fallback = true;
				return null;
			}
			analysis.finely(interned, classObjectsMade);
			analysis.telling(TABLES && classObjectsMade);
			try (Run.Questions questions = this.run.new Questions(this.globals.values(), this.functionNames,
					CONSTANT_STEPS, start.asked() == null ? null : start.asked().vector(), start.data(),
					start.heap())) {
				if (CONSTANTS) {
					analysis.evaluatesWith(questions, true);
				}
				analysis.run();
			}
			return analysis;
		}

		/**
		 * The walk without the fine facts, on what the one budget of both leaves the fine
		 * walk.
		 */
		private @Nullable StartupFold fullWalk(Starting start, StartupFold.Prepared prepared, Side self, Object gate) {
			StartupFold analysis = newWalk(start, prepared);
			synchronized (gate) {
				self.analysis = analysis;
				if (self.stop) {
					analysis.cancel();
					return null;
				}
				gate.notifyAll();
			}
			if (start.asked() != null
					&& !analysis.filledAsAsked(start.asked().vector(), start.asked().places(), CLASS_OBJECT)) {
				self.fallback = true;
				return null;
			}
			boolean tells = TABLES && classObjectsMade(start.data());
			analysis.telling(tells);
			try (Run.Questions questions = this.run.new Questions(tells ? this.globals.values() : List.of(),
					tells ? this.functionNames : List.of(), CONSTANT_STEPS,
					start.asked() == null ? null : start.asked().vector(), start.data(), start.heap())) {
				if (CONSTANTS) {
					analysis.evaluatesWith(questions, true);
				}
				analysis.run();
			}
			return analysis;
		}

		/**
		 * Whether a walk of the fold asks the start-up's interpreter what the tables of a
		 * class's members answer ({@code StartupFold.MEMBER_TABLES};
		 * {@code -Drontolisp.startup-image.fold.tables=false} for none).
		 */
		private static final boolean TABLES = !"false"
			.equals(System.getProperty("rontolisp.startup-image.fold.tables"));

		/** The fold, its strings of constants texts where no code it finds writes one. */
		private StartupFold texts(@Nullable Asked asked, @Nullable StartupFold before, boolean fine) {
			StartupFold analysis = collect(asked, before, true, fine);
			if (!analysis.textsUnsound()) {
				return analysis;
			}
			// a string a call of constants answered may have been written in place: the
			// fold again, those strings no texts
			if (DEBUG) {
				System.err.println("startup-image: the fold walked again, its strings of constants no texts");
			}
			return collect(classObjects(), before, false, fine);
		}

		/**
		 * How many calls and loop steps a call of constants the fold evaluates may take
		 * ({@code StartupFold.constantCall}).
		 */
		private static final long CONSTANT_STEPS = 100_000L;

		/**
		 * @param before the walk given up before this one, whose joins are of the one
		 * budget of both
		 * @param texts whether a string a call of constants answers is known by its
		 * characters ({@code StartupFold.constantCall})
		 * @param fine whether the walk keeps the most apart ({@link StartupFold#finely})
		 */
		private StartupFold collect(@Nullable Asked asked, @Nullable StartupFold before, boolean texts, boolean fine) {
			try {
				List<LispVal> heap = new ArrayList<>();
				IdentityHashMap<LispVal, Boolean> seen = new IdentityHashMap<>();
				for (LispSymbol global : this.globals.values()) {
					LispVal value = this.run.valueOf(global);
					if (value != null) {
						heap(value, seen, heap, new ArrayList<>(), new HashSet<>());
					}
				}
				StartupFold analysis = startingWith(new StartupFold(this.program, prepared(),
						definition -> definition.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
								? frozenGlobal(name) : null,
						heap, this::lambdaFormOf, null, null, this.restampedCells));
				if (asked != null && !analysis.filledAsAsked(asked.vector(), asked.places(), CLASS_OBJECT)) {
					asked.forgotten();
					return collect(null, before, texts, fine);
				}
				if (before != null) {
					analysis.after(before);
				}
				boolean made = classObjectsMade(null);
				if (fine) {
					analysis.finely(interned(), made);
				}
				boolean tells = TABLES && made;
				analysis.telling(tells);
				try (Run.Questions questions = this.run.new Questions(fine || tells ? this.globals.values() : List.of(),
						fine || tells ? this.functionNames : List.of(), CONSTANT_STEPS, null, null, heap)) {
					if (CONSTANTS) {
						analysis.evaluatesWith(questions, texts);
					}
					analysis.run();
				}
				return analysis;
			}
			finally {
				if (asked != null) {
					asked.forgotten();
				}
			}
		}

		/**
		 * The global holding the class objects of a Java program that makes each where it
		 * first asks for it, by their places from 1, and the function of a place
		 * answering its object ({@code JavaLowering.lazyObjects}): it calls, where the
		 * place is empty, the one function that writes the vector -- the place's object,
		 * made of the place's record, its name, its test and the objects of other places,
		 * none of which a run changes.
		 */
		private static final String CLASS_OBJECTS = "%class-objects";

		private static final String CLASS_OBJECT = "%class-object";

		/**
		 * The class objects the start-up did not ask for, each made here as a run makes
		 * it where it first asks -- the same object whenever that is -- and put in its
		 * place for the fold alone, which then knows the object of a place: the image
		 * holds what the start-up left.
		 * @return the vector with what the start-up left in it and the places filled, or
		 * null where the program makes no object so or making one did not end
		 */
		private @Nullable Asked classObjects() {
			if (!this.functionNames.contains(CLASS_OBJECT)
					|| !(this.run.valueOf(new LispSymbol(CLASS_OBJECTS)) instanceof LispArray vector)) {
				return null;
			}
			@Nullable LispVal[] data = vector.data();
			Asked asked = new Asked(vector, data.clone(), new BitSet());
			LispSymbol asking = this.functionSymbols.getOrDefault(CLASS_OBJECT, new LispSymbol(CLASS_OBJECT));
			for (int place = 1; place < data.length; place++) {
				if (!empty(data[place])) {
					continue;
				}
				if (!this.run.asks(list(asking, new LispInteger(place))) || empty(data[place])) {
					asked.forgotten();
					if (DEBUG) {
						System.err.println("startup-image: the class object at " + place + " is not made for the fold");
					}
					return null;
				}
			}
			for (int place = 1; place < data.length; place++) {
				if (empty(asked.left()[place])) {
					asked.places().set(place);
				}
			}
			return asked.places().isEmpty() ? null : asked;
		}

		/**
		 * Whether no place of the class objects is empty, those filled for the fold too.
		 * @param data what the vector holds for this walk, or {@code null} for what the
		 * vector itself holds
		 */
		private boolean classObjectsMade(LispVal @Nullable [] data) {
			if (data == null && this.run.valueOf(new LispSymbol(CLASS_OBJECTS)) instanceof LispArray vector) {
				data = vector.data();
			}
			if (data != null) {
				for (int place = 1; place < data.length; place++) {
					if (empty(data[place])) {
						return false;
					}
				}
			}
			return true;
		}

		private static boolean empty(@Nullable LispVal held) {
			return held == null || held instanceof LispNil;
		}

		/**
		 * A vector filled for the fold alone: what the start-up left in it, and the
		 * places that were empty.
		 */
		private record Asked(LispArray vector, @Nullable LispVal[] left, BitSet places) {

			/** Leaves in the vector what the start-up left there. */
			void forgotten() {
				System.arraycopy(this.left, 0, this.vector.data(), 0, this.left.length);
			}

		}

		/**
		 * Walks the heap from a value: its objects, its closures' lambda forms, its named
		 * functions.
		 */
		private void heap(LispVal root, IdentityHashMap<LispVal, Boolean> seen, List<LispVal> objects,
				List<LispCons> lambdas, Set<String> functions) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(root);
			while (!work.isEmpty()) {
				LispVal value = work.pop();
				if (seen.put(value, Boolean.TRUE) != null) {
					continue;
				}
				objects.add(value);
				switch (value) {
					case LispCons cons -> {
						work.push(cons.car());
						work.push(cons.cdr());
					}
					case LispArray array -> {
						for (LispVal element : array.data()) {
							if (element != null) {
								work.push(element);
							}
						}
						LispVal given = this.arrayClasses.get(array);
						if (given != null) {
							work.push(given);
						}
					}
					case LispInstance instance -> {
						for (int i = 0; i < instance.cellCount(); i++) {
							LispVal slot = instance.slot(i);
							if (slot != null) {
								work.push(slot);
							}
						}
					}
					case LispHashTable table -> {
						for (LispHashTable.Entry entry : table.entries()) {
							work.push(entry.key());
							work.push(entry.value());
						}
					}
					case LispLambda closure -> {
						if (closure.name() != null) {
							functions.add(closure.name());
							continue;
						}
						LispCons form = this.lambdaForms.get(closure.body());
						if (form != null) {
							lambdas.add(form);
							for (String free : FreeVarAnalyzer.findFreeVars(List.of(form), Set.of(), this.functionNames,
									this.globalNames)) {
								LispVal captured = ((Environment) closure.closure()).lookupOrNull(free);
								if (captured != null && captured != Environment.SPECIAL) {
									work.push(captured);
								}
							}
						}
					}
					case LispFunction function -> functions.add(function.name());
					default -> {
					}
				}
			}
		}

		/**
		 * Whether a form is the call a use of a class begins with, of a class the
		 * start-up initialized: nil, whenever a run comes to it.
		 */
		private boolean initializes(LispCons form) {
			return form.cdr() instanceof LispNil && form.car() instanceof LispSymbol initializer
					&& this.run.initialized(initializer.name());
		}

		/** The names a form spells, past dead arms, by member; and its strings' texts. */
		private List<String> names(LispVal form, boolean strings) {
			List<String> out = new ArrayList<>();
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(form);
			while (!work.isEmpty()) {
				LispVal next = work.pop();
				switch (next) {
					case LispSymbol symbol -> out.add(memberName(symbol.name()));
					case LispString string -> {
						if (strings) {
							out.add(string.value());
							out.add(string.value().toUpperCase(java.util.Locale.ROOT));
						}
					}
					case LispCons cons when initializes(cons) -> {
					}
					case LispCons cons -> {
						// a form: its elements, but a decided if's dead arm, and of a
						// call no run makes, the arguments a run may evaluate alone
						Integer dead = this.deadArms.get(cons);
						Integer call = this.deadCalls.get(cons);
						int at = 0;
						LispVal rest = cons;
						for (; rest instanceof LispCons cell
								&& (at == 0 || !this.deadTails.contains(cell)); rest = cell.cdr(), at++) {
							if (call != null ? at >= 1 && at <= call
									: dead == null || (dead == StartupFold.BOTH_ARMS ? at <= 1 : at != 1 + dead)) {
								work.push(cell.car());
							}
						}
						if (!(rest instanceof LispCons) && call == null) {
							work.push(rest);
						}
					}
					case LispArray array -> {
						for (LispVal element : array.data()) {
							if (element != null) {
								work.push(element);
							}
						}
					}
					default -> {
					}
				}
			}
			return out;
		}

		/**
		 * A form with the arms the fold decided as a trap, where they are code: a run
		 * that takes one is no run the build saw, and fails by name.
		 */
		private LispVal folded(LispVal form) {
			if (!(form instanceof LispCons cons)) {
				return form;
			}
			if (initializes(cons)) {
				return LispNil.INSTANCE;
			}
			Integer dead = this.deadArms.get(cons);
			if (dead != null) {
				return foldedIf(cons, dead, this::folded);
			}
			Integer call = this.deadCalls.get(cons);
			if (call != null) {
				return deadCall(cons, call, this::folded);
			}
			if (isQuote(cons)) {
				return cons;
			}
			LispVal car = folded(cons.car());
			LispVal cdr = cons.cdr() instanceof LispCons tail && this.deadTails.contains(tail) ? unreachedTail(tail)
					: folded(cons.cdr());
			return car == cons.car() && cdr == cons.cdr() ? cons : LispCons.rebuilt(cons, car, cdr);
		}

		private LispVal foldedIf(LispCons cons, int dead, java.util.function.UnaryOperator<LispVal> inner) {
			if (dead == StartupFold.BOTH_ARMS) {
				// the test never returns: it, then the trap
				LispVal test = cons.cdr() instanceof LispCons rest ? rest.car() : LispNil.INSTANCE;
				return LispCons.rebuiltList(cons,
						List.of(new LispSymbol(LispNames.PROGN), inner.apply(test), trap(cons)));
			}
			List<LispVal> items = new ArrayList<>(cons.toList());
			for (int i = 1; i < items.size(); i++) {
				LispVal item = items.get(i);
				items.set(i, i == 1 + dead && item instanceof LispCons ? trap(cons) : inner.apply(item));
			}
			return LispCons.rebuiltList(cons, items);
		}

		/**
		 * A call no run makes: the arguments a run may evaluate, the last of which never
		 * returns, then the trap -- so the function, and the arguments no run evaluates,
		 * are named no more.
		 */
		private static LispVal deadCall(LispCons cons, int evaluated, java.util.function.UnaryOperator<LispVal> inner) {
			List<LispVal> items = new ArrayList<>();
			items.add(new LispSymbol(LispNames.PROGN));
			int at = 0;
			for (LispVal rest = cons.cdr(); rest instanceof LispCons cell && at < evaluated; rest = cell.cdr(), at++) {
				items.add(inner.apply(cell.car()));
			}
			items.add(TRACE ? trap("the call " + cons.print()) : trap(""));
			return LispCons.rebuiltList(cons, items);
		}

		/** The trap in place of an arm of a decided {@code if}. */
		private static LispVal trap(LispCons decided) {
			return trap("the test " + decided.print());
		}

		/** What stands for the rest of a body no run reaches: a trap. */
		private LispVal unreachedTail(LispCons tail) {
			LispVal cause = this.tailCauses.get(tail);
			return list(trap("what follows " + (cause == null ? "a form" : cause.print())));
		}

		/**
		 * A call of {@code %startup-unreached}; under
		 * {@code -Drontolisp.startup-image.fold.trace} an error naming what the fold
		 * decided, to find a decision a run contradicts.
		 */
		private static LispVal trap(String decided) {
			if (!TRACE) {
				return list(new LispSymbol(RONTOLISP + "%STARTUP-UNREACHED"));
			}
			return list(new LispSymbol("ERROR"),
					LispString.literal("unreached: " + decided.substring(0, Math.min(400, decided.length()))));
		}

		/** A name past its package's prefix. */
		private static String memberName(String name) {
			PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
			return qn != null ? qn.member() : name;
		}

		/**
		 * The interpreter's own globals the start-up changed, which no form sets again.
		 */
		private void checkInterpreterGlobals() {
			for (String name : this.run.global.boundNames()) {
				if (this.globalNames.contains(name)) {
					continue;
				}
				LispVal now = this.run.global.lookupOrNull(name);
				LispVal was = this.run.before.get(name);
				// A variable the interpreter's own library defined as it ran (its
				// printer's
				// state, loaded on the first print) is the module's own too, made by its
				// compile; it is the start-up's only when left holding something.
				if (now != was && !(was == null && now == LispNil.INSTANCE)) {
					LispSymbol symbol = new LispSymbol(name);
					if (this.run.evaluator.resolvePackages(symbol) instanceof LispSymbol resolved
							&& this.globalNames.contains(resolved.name())) {
						continue;
					}
					throw new Declined("the start-up changed the variable " + name + ", which the program defines not");
				}
			}
		}

		/** The literal a global's value is in its definition, or null for an object. */
		private @Nullable LispVal literal(LispVal value) {
			return switch (value) {
				case LispNil nil -> nil;
				case LispTrue t -> t;
				case LispInteger integer -> integer;
				case LispChar character -> character;
				case LispDouble number -> number;
				case LispSymbol symbol -> quoted(symbol);
				default -> null;
			};
		}

		// --- reaching ------------------------------------------------------------------

		private void reach(LispVal root) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.add(root);
			while (!work.isEmpty()) {
				LispVal value = work.poll();
				if (!isObject(value) || this.index.containsKey(value) || this.aliases.containsKey(value)) {
					continue;
				}
				int kind = kindOf(value);
				if (kind == LITERAL) {
					// Two literals of one text are one object where the program is
					// compiled (a string's identity is its text's place there), and the
					// interpreter compares two literals by their texts.
					LispVal one = this.literalByText.putIfAbsent(((LispString) value).value(), value);
					if (one != null) {
						this.aliases.put(value, one);
						continue;
					}
				}
				this.index.put(value, this.objects.size());
				this.objects.add(new Made(value, kind));
				switch (value) {
					case LispCons cons -> {
						work.add(cons.car());
						work.add(cons.cdr());
					}
					case LispArray array -> {
						for (LispVal element : array.data()) {
							work.add(element == null ? LispNil.INSTANCE : element);
						}
					}
					case LispInstance instance -> {
						for (int i = 0; i < instance.cellCount(); i++) {
							LispVal slot = instance.slot(i);
							work.add(slot == null ? LispNil.INSTANCE : slot);
						}
					}
					case LispHashTable table -> {
						if (table != this.pool) {
							for (LispHashTable.Entry entry : table.entries()) {
								work.add(entry.key());
								work.add(entry.value());
							}
						}
					}
					case LispLambda closure -> work.addAll(capture(closure).values());
					default -> {
					}
				}
			}
		}

		/**
		 * The entries of {@code String.intern()}'s table whose string the image holds
		 * otherwise too: a constant kept code reads (its global), a string of the heap.
		 * The others -- a constant of code no run after the start-up takes, a string the
		 * start-up interned and let go -- are left out, as native-image leaves out a
		 * literal only an initialization at build time used: {@code intern()} of its text
		 * answers the text itself there, the literal on a JDK. The fold reads no entry of
		 * this table as certain (a {@code gethash} answers nil too,
		 * {@link StartupFold#finely}), so none it read is missed.
		 */
		private void keepPooled() {
			LispHashTable table = this.pool;
			if (table == null || !this.index.containsKey(table)) {
				return;
			}
			List<LispHashTable.Entry> kept = new ArrayList<>();
			for (LispHashTable.Entry entry : table.entries()) {
				LispVal value = entry.value();
				if (!isObject(value) || this.index.containsKey(value) || this.aliases.containsKey(value)) {
					kept.add(entry);
				}
			}
			this.pooled = kept;
			for (LispHashTable.Entry entry : kept) {
				reach(entry.key());
				reach(entry.value());
			}
		}

		/** The table {@code String.intern()} answers from, or null. */
		private @Nullable LispHashTable interned() {
			return this.globals.get(INTERNED) instanceof LispSymbol interned
					&& this.run.valueOf(interned) instanceof LispHashTable table ? table : null;
		}

		private boolean isObject(LispVal value) {
			return switch (value) {
				case LispNil nil -> false;
				case LispTrue t -> false;
				case LispInteger integer -> false;
				case LispBigInteger integer -> false;
				case LispChar character -> false;
				case LispDouble number -> false;
				case LispSymbol symbol -> false;
				case LispFunction function -> true;
				default -> !isStandardStream(value) && !isAtom(value);
			};
		}

		private boolean isAtom(LispVal value) {
			String name = value.getClass().getSimpleName();
			return name.equals("LispRatio") || name.equals("LispComplex") || name.equals("LispSingleFloat");
		}

		private boolean isStandardStream(LispVal value) {
			return standardStream(value) >= 0;
		}

		private int standardStream(LispVal value) {
			if (value == this.run.before.get(LispNames.STANDARD_OUTPUT_VAR)) {
				return CONSTANT_STANDARD_OUTPUT;
			}
			if (value == this.run.before.get(LispNames.ERROR_OUTPUT_VAR)) {
				return CONSTANT_ERROR_OUTPUT;
			}
			if (value == this.run.before.get(LispNames.STANDARD_INPUT_VAR)) {
				return CONSTANT_STANDARD_INPUT;
			}
			return -1;
		}

		private int kindOf(LispVal value) {
			switch (value) {
				case LispCons cons -> {
					return CONS;
				}
				case LispString string -> {
					if (string.displacedTo() != null) {
						throw new Declined("a displaced string");
					}
					if (string.adjustable() || string.fillPointer() >= 0) {
						return FILL_STRING;
					}
					// A copy until cutStrings finds the literals it is made of.
					return string.sourceLiteral() ? LITERAL : COPY;
				}
				case LispArray array -> {
					if (array.displacedTo() != null || array.dimensions().length != 1) {
						throw new Declined("an array displaced or of rank " + array.dimensions().length);
					}
					int code = array.elementTypeCode();
					if (code == ArrayElementTypes.T) {
						return array.hasFillPointer() || array.adjustable() ? FILL_VECTOR : VECTOR;
					}
					if ((code == ArrayElementTypes.BIT || code == ArrayElementTypes.SINGLE_FLOAT
							|| code == ArrayElementTypes.DOUBLE_FLOAT) && !array.hasFillPointer()
							&& !array.adjustable()) {
						return TYPED;
					}
					throw new Declined("a vector of element type " + code
							+ (array.hasFillPointer() || array.adjustable() ? " with a fill pointer" : ""));
				}
				case LispInstance instance -> {
					if (!instance.layout().tag().startsWith("%struct-") || instance.funcallableFunction() != null) {
						throw new Declined("an instance of " + instance.layout().tag());
					}
					return INSTANCE;
				}
				case LispHashTable table -> {
					return HASH_TABLE;
				}
				case LispLambda closure -> {
					return CLOSURE;
				}
				case LispFunction function -> {
					return CLOSURE;
				}
				case LispIntVector vector -> {
					return PACKED;
				}
				case LispDoubleFloatArray doubles -> {
					if (doubles.dims().length != 1) {
						throw new Declined("a double-float array of rank " + doubles.dims().length);
					}
					return DOUBLES;
				}
				case LispSingleFloatArray singles -> {
					if (singles.dims().length != 1) {
						throw new Declined("a single-float array of rank " + singles.dims().length);
					}
					return TYPED;
				}
				default -> throw new Declined(
						"a value of " + value.getClass().getSimpleName() + ": " + abbreviated(value.print()));
			}
		}

		/** A closure's maker, and the values it captured, made once per closure. */
		private Captured capture(LispLambda closure) {
			Captured known = this.captures.get(closure);
			if (known != null) {
				return known;
			}
			Captured made = makeCapture(closure);
			this.captures.put(closure, made);
			return made;
		}

		private Captured makeCapture(LispLambda closure) {
			if (closure.name() != null) {
				LispVal defined = this.run.global.lookupFunctionOrNull(closure.name());
				if (defined != closure) {
					throw new Declined("the function " + closure.name() + " is no longer the one its name holds");
				}
				return new Captured(closure, functionMaker(closure, closure.name()), List.of(), true);
			}
			LispCons form = this.lambdaForms.get(closure.body());
			if (form == null) {
				throw new Declined("a closure whose lambda form is not the program's: "
						+ abbreviated(closure.body().isEmpty() ? "()" : closure.body().get(0).print()));
			}
			Integer homed = this.lambdaHomes.get(form);
			if (homed == null) {
				throw new Declined("a lambda form outside the program's forms");
			}
			int home = homed;
			LinkedHashSet<String> free = FreeVarAnalyzer.findFreeVars(List.of(form), Set.of(), this.functionNames,
					this.globalNames);
			List<LispSymbol> names = new ArrayList<>();
			List<LispVal> values = new ArrayList<>();
			Environment scope = (Environment) closure.closure();
			for (String name : free) {
				LispVal value = scope.lookupOrNull(name);
				if (value == null || value == Environment.SPECIAL) {
					LispSymbol resolved = this.run.evaluator
						.resolvePackages(new LispSymbol(name)) instanceof LispSymbol r ? r : null;
					if (resolved != null && this.globalNames.contains(resolved.name())) {
						continue;
					}
					throw new Declined("a closure's variable " + name + " is not where the closure was made");
				}
				names.add(new LispSymbol(name));
				values.add(value);
			}
			checkClosable(form, home, names);
			boolean kept = isDefinition(this.program.get(home)) || home > this.entry;
			Integer maker = this.closureMakers.get(form);
			if (maker == null) {
				maker = closureMaker(form, kept, names);
				this.closureMakers.put(form, maker);
			}
			int count = this.closureCounts.merge(form, 1, Integer::sum);
			if (count > 1 && !kept && names.isEmpty()) {
				throw new Declined("two closures of one closed lambda form the start-up held");
			}
			return new Captured(closure, maker, values, !kept && names.isEmpty());
		}

		/** The maker of a named function: the function itself. */
		private int functionMaker(LispVal function, String name) {
			Integer known = this.functionMakers.get(function);
			if (known != null) {
				return known;
			}
			LispSymbol symbol = this.functionSymbols.getOrDefault(name, new LispSymbol(name));
			int maker = this.makers.size();
			this.makers.add(list(new LispSymbol(LispNames.FUNCTION), symbol));
			this.functionMakers.put(function, maker);
			return maker;
		}

		/**
		 * The maker of a lambda form's closures. One the start-up's top-level forms held
		 * moves into the maker, which takes what its closures capture as one vector; one
		 * a definition holds becomes a function of what it captures, which the definition
		 * calls where it held the form, and the maker calls with the vector's elements.
		 */
		private int closureMaker(LispCons form, boolean kept, List<LispSymbol> names) {
			LispSymbol vector = new LispSymbol(RONTOLISP + "%STARTUP-CAPTURED");
			int maker = this.makers.size();
			if (!kept) {
				if (names.isEmpty()) {
					this.makers.add(form);
				}
				else {
					List<LispVal> bindings = new ArrayList<>();
					for (int i = 0; i < names.size(); i++) {
						bindings.add(list(names.get(i), list(new LispSymbol("SVREF"), vector, new LispInteger(i))));
					}
					this.makers.add(list(new LispSymbol(LispNames.LAMBDA), list(vector),
							list(new LispSymbol(LispNames.LET), toList(bindings), form)));
				}
				return maker;
			}
			LispSymbol function = new LispSymbol(CLOSURE_PREFIX + this.closureDefuns.size());
			this.closureDefuns
				.add(list(new LispSymbol(LispNames.DEFUN), function, toList(new ArrayList<>(names)), form));
			List<LispVal> call = new ArrayList<>();
			call.add(function);
			call.addAll(names);
			this.replacements.put(this.lambdaSites.get(form), toList(call));
			List<LispVal> made = new ArrayList<>();
			made.add(function);
			for (int i = 0; i < names.size(); i++) {
				made.add(list(new LispSymbol("SVREF"), vector, new LispInteger(i)));
			}
			this.makers.add(list(new LispSymbol(LispNames.LAMBDA), list(vector), toList(made)));
			return maker;
		}

		/**
		 * Refuses a lambda form whose closures a maker could not make: one assigning what
		 * it captures, or reaching past itself to a block, a tag or a local function.
		 */
		private void checkClosable(LispCons form, int home, List<LispSymbol> names) {
			Set<String> captured = new HashSet<>();
			for (LispSymbol name : names) {
				captured.add(name.name());
			}
			LispVal homeForm = this.program.get(home);
			if (!captured.isEmpty() && assigns(homeForm, captured)) {
				throw new Declined("a closure's variable is assigned where it is captured: " + captured);
			}
			Set<String> localFunctions = new HashSet<>();
			collectLocalFunctions(homeForm, localFunctions);
			Set<String> blocks = new HashSet<>();
			Set<String> exits = new HashSet<>();
			Set<String> called = new HashSet<>();
			walkExits(form, blocks, exits, called);
			for (String exit : exits) {
				if (!blocks.contains(exit)) {
					throw new Declined("a closure leaves through the block " + exit + " outside it");
				}
			}
			for (String name : called) {
				if (localFunctions.contains(name)) {
					throw new Declined("a closure calls the local function " + name + " outside it");
				}
			}
		}

		private static boolean assigns(LispVal form, Set<String> names) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(form);
			while (!work.isEmpty()) {
				LispVal next = work.pop();
				if (!(next instanceof LispCons cons) || isQuote(cons)) {
					continue;
				}
				String member = member(cons);
				if ((LispNames.SETQ.equals(member) || "SETF".equals(member) || "PSETQ".equals(member)
						|| "MULTIPLE-VALUE-SETQ".equals(member)) && cons.cdr() instanceof LispCons rest) {
					LispVal places = rest;
					while (places instanceof LispCons place) {
						if (place.car() instanceof LispSymbol symbol && names.contains(symbol.name())) {
							return true;
						}
						if (place.car() instanceof LispCons list && "MULTIPLE-VALUE-SETQ".equals(member)) {
							for (LispVal item : list.toList()) {
								if (item instanceof LispSymbol symbol && names.contains(symbol.name())) {
									return true;
								}
							}
						}
						places = place.cdr() instanceof LispCons valued ? valued.cdr() : LispNil.INSTANCE;
					}
				}
				work.push(cons.car());
				work.push(cons.cdr());
			}
			return false;
		}

		private static void collectLocalFunctions(LispVal form, Set<String> names) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(form);
			while (!work.isEmpty()) {
				LispVal next = work.pop();
				if (!(next instanceof LispCons cons) || isQuote(cons)) {
					continue;
				}
				String member = member(cons);
				if (("FLET".equals(member) || "LABELS".equals(member)) && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispCons bindings) {
					for (LispVal binding : bindings.toList()) {
						if (binding instanceof LispCons named && named.car() instanceof LispSymbol name) {
							names.add(name.name());
						}
					}
				}
				work.push(cons.car());
				work.push(cons.cdr());
			}
		}

		private static void walkExits(LispVal form, Set<String> blocks, Set<String> exits, Set<String> called) {
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			work.push(form);
			while (!work.isEmpty()) {
				LispVal next = work.pop();
				if (!(next instanceof LispCons cons) || isQuote(cons)) {
					continue;
				}
				String member = member(cons);
				if (cons.car() instanceof LispSymbol operator) {
					called.add(operator.name());
				}
				if (LispNames.FUNCTION.equals(member) && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol named) {
					called.add(named.name());
				}
				if (("BLOCK".equals(member) || "RETURN-FROM".equals(member)) && cons.cdr() instanceof LispCons rest) {
					String name = rest.car() instanceof LispSymbol symbol ? symbol.name() : "NIL";
					("BLOCK".equals(member) ? blocks : exits).add(name);
				}
				if ("RETURN".equals(member)) {
					exits.add("NIL");
				}
				// The iteration macros a body still holds unexpanded are a block named
				// nil
				// around an implicit tagbody, and a local function a block of its name.
				if (member != null && NIL_BLOCKS.contains(member)) {
					blocks.add("NIL");
					for (LispVal item : cons.toList()) {
						if (item instanceof LispSymbol tag) {
							blocks.add("tag " + tag.name());
						}
					}
				}
				if (("FLET".equals(member) || "LABELS".equals(member)) && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispCons bindings) {
					for (LispVal binding : bindings.toList()) {
						if (binding instanceof LispCons named && named.car() instanceof LispSymbol name) {
							blocks.add(name.name());
						}
					}
				}
				if ("TAGBODY".equals(member)) {
					for (LispVal item : cons.toList()) {
						if (item instanceof LispSymbol tag) {
							blocks.add("tag " + tag.name());
						}
						else if (item instanceof LispInteger tag) {
							blocks.add("tag " + tag.value());
						}
					}
				}
				if ("GO".equals(member) && cons.cdr() instanceof LispCons rest) {
					exits.add("tag " + (rest.car() instanceof LispInteger tag ? String.valueOf(tag.value())
							: rest.car() instanceof LispSymbol symbol ? symbol.name() : rest.car().print()));
				}
				work.push(cons.car());
				work.push(cons.cdr());
			}
		}

		/**
		 * Finds what each string a run made is made of again: a copy of the string of its
		 * text that comes before it -- a literal of the heap, another such string --, two
		 * such strings joined, or characters of the one text the image holds of its own,
		 * which a head several strings begin with and a part no other string is are too.
		 * No text is twice in the module so. A text with a character past ASCII is a
		 * literal of its own instead: only a text of one byte a character is indexed
		 * without a walk. A fill string's content is such a part.
		 */
		private void cutStrings() {
			List<Made> computed = new ArrayList<>();
			List<LispString> filled = new ArrayList<>();
			for (Made made : this.objects) {
				if (made.kind() == COPY) {
					computed.add(made);
				}
				else if (made.kind() == FILL_STRING) {
					filled.add((LispString) made.object());
				}
			}
			// The string of each text: a literal the heap holds, else the first one made.
			Map<String, LispVal> known = new HashMap<>(this.literalByText);
			List<LispString> fresh = new ArrayList<>();
			for (Made made : computed) {
				LispString string = (LispString) made.object();
				LispVal same = known.putIfAbsent(string.value(), string);
				if (same != null) {
					this.pieces.put(string, new LispVal[] { same });
				}
				else {
					fresh.add(string);
				}
			}
			// How many of the texts made begin with each head.
			Map<String, Integer> heads = new HashMap<>();
			for (LispString string : fresh) {
				String text = string.value();
				for (int cut = 1; cut < text.length() && cut <= PIECE_HEAD_LIMIT; cut++) {
					heads.merge(text.substring(0, cut), 1, Integer::sum);
				}
			}
			Map<String, LispVal> sliced = new LinkedHashMap<>();
			IdentityHashMap<LispVal, Made> recut = new IdentityHashMap<>();
			for (LispString string : fresh) {
				String text = string.value();
				int cut = cutOf(text, known, heads);
				if (cut > 0) {
					LispVal head = part(text.substring(0, cut), known, sliced);
					this.pieces.put(string, new LispVal[] { head, part(text.substring(cut), known, sliced) });
					recut.put(string, new Made(string, CONCAT));
				}
				else if (isOneByte(text)) {
					sliced.put(text, string);
					recut.put(string, new Made(string, SLICE));
				}
				else {
					this.pieces.put(string, new LispVal[] { piece(text) });
				}
			}
			for (LispString string : filled) {
				StringBuilder content = new StringBuilder();
				for (int i = 0; i < string.capacity(); i++) {
					content.appendCodePoint(string.charAt(i));
				}
				this.pieces.put(string, new LispVal[] { part(content.toString(), known, sliced) });
			}
			if (!sliced.isEmpty()) {
				// The longest first: a text another holds is characters of that one.
				List<String> texts = new ArrayList<>(sliced.keySet());
				texts.sort((a, b) -> Integer.compare(b.length(), a.length()));
				StringBuilder own = new StringBuilder();
				Map<String, Integer> starts = new HashMap<>();
				for (String text : texts) {
					int start = own.indexOf(text);
					if (start < 0) {
						start = own.length();
						own.append(text);
					}
					starts.put(text, start);
				}
				LispVal text = piece(own.toString());
				for (Map.Entry<String, LispVal> slice : sliced.entrySet()) {
					this.pieces.put(slice.getValue(), new LispVal[] { text });
					this.slices.put(slice.getValue(),
							new int[] { Objects.requireNonNull(starts.get(slice.getKey())), slice.getKey().length() });
				}
				this.ownText = own.length();
			}
			for (int i = 0; i < this.objects.size(); i++) {
				Made made = recut.get(this.objects.get(i).object());
				if (made != null) {
					this.objects.set(i, made);
				}
			}
		}

		/**
		 * Where a text a run made is cut into a head and a tail, or 0 for no cut: where
		 * the most of it is text the image holds anyway -- a string of the heap, a head
		 * other strings begin with -- past what two parts cost over one.
		 */
		private int cutOf(String text, Map<String, LispVal> known, Map<String, Integer> heads) {
			int length = text.length();
			int best = 0;
			int most = 0;
			for (int cut = 1; cut < length; cut++) {
				if (cut > PIECE_HEAD_LIMIT && cut < length - PIECE_TAIL_LIMIT) {
					// between a head and a tail of a length worth looking up
					cut = length - PIECE_TAIL_LIMIT - 1;
					continue;
				}
				if (Character.isLowSurrogate(text.charAt(cut))) {
					continue;
				}
				String head = text.substring(0, cut);
				int saved = -CUT_COST;
				if (known.containsKey(head)) {
					saved += cut;
				}
				else if (cut <= PIECE_HEAD_LIMIT && isOneByte(head)) {
					int sharing = heads.getOrDefault(head, 1);
					saved += cut - (cut + sharing - 1) / sharing;
				}
				if (known.containsKey(text.substring(cut))) {
					saved += length - cut;
				}
				if (saved > most) {
					best = cut;
					most = saved;
				}
			}
			return best;
		}

		/**
		 * The string a part of a text is: the one of that text if there is one, else
		 * characters of the image's own text, else a literal of its own.
		 */
		private LispVal part(String text, Map<String, LispVal> known, Map<String, LispVal> sliced) {
			LispVal string = known.get(text);
			if (string != null) {
				return string;
			}
			if (!isOneByte(text)) {
				LispVal literal = piece(text);
				known.put(text, literal);
				return literal;
			}
			LispString slice = new LispString(text);
			this.index.put(slice, this.objects.size());
			this.objects.add(new Made(slice, SLICE));
			known.put(text, slice);
			sliced.put(text, slice);
			return slice;
		}

		private static boolean isOneByte(String text) {
			for (int i = 0; i < text.length(); i++) {
				if (text.charAt(i) >= 128) {
					return false;
				}
			}
			return true;
		}

		private LispVal[] piecesOf(LispVal string) {
			LispVal[] found = this.pieces.get(string);
			if (found == null) {
				throw new IllegalStateException("a string not cut: " + string.print());
			}
			return found;
		}

		/** The literal of a text: the heap's, or a piece of its own. */
		private LispVal piece(String text) {
			LispVal known = this.literalByText.get(text);
			if (known != null) {
				return known;
			}
			LispString piece = LispString.literal(text);
			this.literalByText.put(text, piece);
			this.index.put(piece, this.objects.size());
			this.objects.add(new Made(piece, LITERAL));
			return piece;
		}

		/**
		 * Puts the literals first, the strings made of them next, the closures after
		 * every other object, each after the closures it captures: the decoder makes a
		 * string from literals and a closure from objects already made.
		 */
		private void order() {
			List<Made> literal = new ArrayList<>();
			List<Made> made = new ArrayList<>();
			List<Made> plain = new ArrayList<>();
			List<Made> closures = new ArrayList<>();
			for (Made object : this.objects) {
				switch (object.kind()) {
					case LITERAL -> literal.add(object);
					case COPY, CONCAT, SLICE -> made.add(object);
					case CLOSURE -> closures.add(object);
					default -> plain.add(object);
				}
			}
			// A literal no code spells, of one byte a character, is a piece of one text.
			Set<String> spelled = spelledTexts();
			List<Made> ordered = new ArrayList<>();
			List<Made> pieces = new ArrayList<>();
			StringBuilder text = new StringBuilder();
			for (Made object : literal) {
				LispString string = (LispString) object.object();
				if (isOneByte(string.value()) && !spelled.contains(string.value())) {
					pieces.add(new Made(string, PIECE));
					text.append(string.value());
				}
				else {
					this.literals.add(string);
					ordered.add(object);
				}
			}
			ordered.addAll(pieces);
			if (!pieces.isEmpty()) {
				this.pieceText = text.toString();
				this.pieceCount = pieces.size();
			}
			placeStrings(made, ordered);
			ordered.addAll(plain);
			IdentityHashMap<LispVal, Integer> state = new IdentityHashMap<>();
			for (Made closure : closures) {
				placeClosure(closure, ordered, state);
			}
			this.objects.clear();
			this.objects.addAll(ordered);
			this.index.clear();
			for (int i = 0; i < this.objects.size(); i++) {
				this.index.put(this.objects.get(i).object(), i);
			}
		}

		/**
		 * The texts of the string literals the module's code spells besides the image:
		 * the kept definitions (their dead arms too), the closures' functions, what the
		 * start-up wrote. A literal of the heap of such a text stays one of the literals'
		 * vector, which reads the text the module holds for that code; any other is a
		 * {@link #PIECE}.
		 */
		private Set<String> spelledTexts() {
			List<LispVal> forms = new ArrayList<>();
			for (int i = 0; i < this.program.size(); i++) {
				LispVal form = this.program.get(i);
				if ((i > this.entry || i < this.entry && isDefinition(form)) && !this.deadDefuns.contains(form)) {
					forms.add(form);
				}
			}
			forms.addAll(this.closureDefuns);
			Set<String> texts = new HashSet<>();
			for (Written written : this.run.written) {
				texts.add(decode(written.bytes()));
			}
			// a form's own nodes met: what two forms share is walked again by the second,
			// its texts already taken -- one set over every node of the program grew
			// and rehashed out of the cache
			ArrayDeque<LispVal> work = new ArrayDeque<>();
			for (LispVal form : forms) {
				Set<LispVal> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
				work.push(form);
				while (!work.isEmpty()) {
					LispVal next = work.pop();
					if (next instanceof LispString string) {
						texts.add(string.value());
					}
					else if (next instanceof LispCons cons && seen.add(cons)) {
						work.push(cons.cdr());
						work.push(cons.car());
					}
					else if (next instanceof LispArray array && seen.add(array)) {
						for (LispVal element : array.data()) {
							if (element != null) {
								work.push(element);
							}
						}
					}
				}
			}
			return texts;
		}

		/**
		 * Puts each string a run made after the strings it is made of, which are shorter,
		 * or of its text and before it.
		 */
		private void placeStrings(List<Made> strings, List<Made> ordered) {
			IdentityHashMap<LispVal, Made> made = new IdentityHashMap<>();
			for (Made string : strings) {
				made.put(string.object(), string);
			}
			Set<LispVal> placed = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
			ArrayDeque<Made> work = new ArrayDeque<>();
			for (Made string : strings) {
				work.push(string);
				while (!work.isEmpty()) {
					Made next = work.peek();
					boolean ready = !placed.contains(next.object());
					if (ready) {
						for (LispVal part : piecesOf(next.object())) {
							Made before = made.get(part);
							if (before != null && !placed.contains(part)) {
								work.push(before);
								ready = false;
							}
						}
					}
					if (ready) {
						placed.add(next.object());
						ordered.add(next);
					}
					if (work.peek() == next) {
						work.pop();
					}
				}
			}
		}

		private void placeClosure(Made closure, List<Made> ordered, IdentityHashMap<LispVal, Integer> state) {
			Integer known = state.get(closure.object());
			if (known != null) {
				if (known == 1) {
					throw new Declined("closures that capture each other");
				}
				return;
			}
			state.put(closure.object(), 1);
			if (closure.object() instanceof LispLambda lambda) {
				for (LispVal value : capture(lambda).values()) {
					if (value instanceof LispLambda || value instanceof LispFunction) {
						placeClosure(new Made(value, CLOSURE), ordered, state);
					}
				}
			}
			state.put(closure.object(), 2);
			ordered.add(closure);
		}

		// --- the digits
		// -----------------------------------------------------------------

		/**
		 * The bytes, the smallest with the decoder each needs: a vector ending in nils is
		 * {@link #SHORT_VECTOR} where its nils are more bytes than the decoder's clauses
		 * of that kind; the values name the strings by a cursor of their own and the
		 * objects named most often by their places among them ({@link #FAR}) where that
		 * is more than the decoder's part reading them. Written once with neither,
		 * counting what the values name, then once for each count of {@link #HOT_COUNTS}.
		 */
		private void writeBytes(List<LispVal> values) {
			long nils = 0;
			for (Made made : this.objects) {
				if (made.kind() == VECTOR) {
					int written = written((LispArray) made.object());
					if (written < 0) {
						// the nils past the count
						nils += ((LispArray) made.object()).data().length + written;
					}
				}
			}
			this.shortVectors = nils > SHORT_VECTOR_DECODER;
			this.named = new int[this.objects.size()];
			this.far = false;
			writeOnce(values, Map.of());
			int[] counts = this.named;
			this.named = null;
			byte[] smallest = this.bytes.toByteArray();
			List<Integer> often = new ArrayList<>();
			for (int i = 0; i < counts.length; i++) {
				if (counts[i] > 1) {
					often.add(i);
				}
			}
			often.sort((a, b) -> counts[a] != counts[b] ? counts[b] - counts[a] : a - b);
			Map<Integer, Integer> chosen = Map.of();
			boolean farther = false;
			this.far = true;
			for (int count : HOT_COUNTS) {
				if (count > often.size()) {
					break;
				}
				Map<Integer, Integer> places = new LinkedHashMap<>();
				for (int place = 0; place < count; place++) {
					places.put(often.get(place), place);
				}
				writeOnce(values, places);
				if (this.bytes.size() + (farther ? 0 : FAR_DECODER) < smallest.length) {
					smallest = this.bytes.toByteArray();
					chosen = places;
					farther = true;
				}
			}
			this.far = farther;
			this.hot = chosen;
			this.bytes.reset();
			this.bytes.writeBytes(smallest);
		}

		/**
		 * The hot objects' indices where the values name objects far, then every object
		 * made but the literals, then filled, the tables' entries, the globals.
		 */
		private void writeOnce(List<LispVal> values, Map<Integer, Integer> places) {
			this.bytes.reset();
			this.lastObject = 0;
			this.lastString = 0;
			this.lastMaker = 0;
			this.hot = places;
			if (this.far) {
				number(places.size());
				for (int at : places.keySet()) {
					number(at);
				}
			}
			for (Made made : this.objects) {
				if (made.kind() != LITERAL) {
					make(made);
				}
			}
			for (Made made : this.objects) {
				fill(made);
			}
			for (Made made : this.objects) {
				if (made.kind() == HASH_TABLE) {
					LispHashTable table = (LispHashTable) made.object();
					List<LispHashTable.Entry> entries = table == this.pool ? this.pooled : table.entries();
					number(entries.size());
					for (LispHashTable.Entry entry : entries) {
						value(entry.key());
						value(entry.value());
					}
				}
			}
			for (LispVal value : values) {
				value(value);
			}
		}

		/** Writes a number the decoder tells by a {@code case} of a variable. */
		private void told(String variable, int n) {
			this.held.computeIfAbsent(variable, key -> new HashSet<>()).add(n);
			number(n);
		}

		private void make(Made made) {
			told("KIND", made.kind() == VECTOR && this.shortVectors && written((LispArray) made.object()) < 0
					? SHORT_VECTOR : made.kind());
			switch (made.kind()) {
				case CONS, HASH_TABLE -> {
					if (made.object() instanceof LispHashTable table) {
						// The decoder's codes: eq, eql, equal, equalp.
						int test = table.testCode();
						told("TEST", test == LispHashTable.TEST_EQ ? 0
								: test == LispHashTable.TEST_EQL ? 1 : test == LispHashTable.TEST_EQUAL ? 2 : 3);
					}
				}
				case VECTOR -> number(((LispArray) made.object()).data().length);
				case COPY, CONCAT -> {
					for (LispVal piece : piecesOf(made.object())) {
						value(piece);
					}
				}
				case SLICE -> {
					value(piecesOf(made.object())[0]);
					int[] characters = Objects.requireNonNull(this.slices.get(made.object()));
					number(characters[0]);
					number(characters[1]);
				}
				case INSTANCE -> number(layoutMaker(((LispInstance) made.object()).layout().tag()));
				case PIECE -> number(((LispString) made.object()).value().length());
				case CLOSURE -> {
					if (made.object() instanceof LispFunction function) {
						maker(functionMaker(function, function.name()));
						number(0);
					}
					else {
						Captured captured = capture((LispLambda) made.object());
						maker(captured.maker());
						if (captured.direct()) {
							number(0);
						}
						else {
							number(captured.values().size() + 1);
							for (LispVal value : captured.values()) {
								value(value);
							}
						}
					}
				}
				case PACKED -> {
					LispIntVector vector = (LispIntVector) made.object();
					told("WIDTH", vector.width() == 8 ? 0 : vector.width() == 16 ? 1 : 2);
					number(vector.length());
				}
				case FILL_VECTOR -> {
					LispArray array = (LispArray) made.object();
					number(array.data().length);
					number(array.hasFillPointer() ? array.fillPointer() : array.data().length);
					told("ADJUSTABLE", array.adjustable() ? 1 : 0);
					if (!array.hasFillPointer()) {
						throw new Declined("an adjustable vector with no fill pointer");
					}
				}
				case FILL_STRING -> {
					LispString string = (LispString) made.object();
					number(string.capacity());
					// The fill pointer plus one, or 0 for none; then whether adjustable.
					number(string.fillPointer() >= 0 ? string.fillPointer() + 1 : 0);
					number(string.adjustable() ? 1 : 0);
					// what the decoder makes of the two: none, a fill pointer, both
					this.held.computeIfAbsent("FILLED", key -> new HashSet<>())
						.add(string.fillPointer() < 0 ? 0 : string.adjustable() ? 2 : 1);
					value(piecesOf(string)[0]);
				}
				case DOUBLES -> number(((LispDoubleFloatArray) made.object()).data().length);
				case TYPED -> {
					if (made.object() instanceof LispSingleFloatArray singles) {
						told("CODE", ArrayElementTypes.SINGLE_FLOAT);
						number(singles.data().length);
					}
					else {
						LispArray array = (LispArray) made.object();
						told("CODE", array.elementTypeCode());
						number(array.data().length);
					}
				}
				default -> throw new IllegalStateException("kind " + made.kind());
			}
		}

		private void fill(Made made) {
			switch (made.kind()) {
				case CONS -> {
					LispCons cons = (LispCons) made.object();
					value(cons.car());
					value(cons.cdr());
				}
				case VECTOR, FILL_VECTOR, TYPED -> {
					if (made.object() instanceof LispSingleFloatArray singles) {
						// a float is its double: the vector it is stored in narrows it
						// again
						for (float element : singles.data()) {
							value(new LispDouble(element, true));
						}
					}
					else {
						LispVal[] elements = ((LispArray) made.object()).data();
						int count = made.kind() == VECTOR && this.shortVectors ? written((LispArray) made.object())
								: elements.length;
						if (count < 0) {
							count = -count - 1;
							number(count);
						}
						for (int i = 0; i < count; i++) {
							value(elements[i] == null ? LispNil.INSTANCE : elements[i]);
						}
					}
				}
				case INSTANCE -> {
					LispInstance instance = (LispInstance) made.object();
					// the cells up to the last that is not nil: %obj-new left the others
					// nil
					int cells = instance.cellCount();
					while (cells > 0
							&& (instance.slot(cells - 1) == null || instance.slot(cells - 1) == LispNil.INSTANCE)) {
						cells--;
					}
					number(cells);
					for (int i = 0; i < cells; i++) {
						LispVal slot = instance.slot(i);
						value(slot == null ? LispNil.INSTANCE : slot);
					}
				}
				case PACKED -> {
					LispIntVector vector = (LispIntVector) made.object();
					for (int i = 0; i < vector.length(); i++) {
						number(vector.elementAt(i));
					}
				}
				case DOUBLES -> {
					for (double element : ((LispDoubleFloatArray) made.object()).data()) {
						value(new LispDouble(element, true));
					}
				}
				default -> {
				}
			}
		}

		/** The number %startup-new makes an instance of a tag by. */
		private int layoutMaker(String tag) {
			Integer known = this.layoutMakers.get(tag);
			if (known != null) {
				return known;
			}
			int maker = this.layoutTags.size();
			this.layoutTags.add(tag);
			this.layoutMakers.put(tag, maker);
			return maker;
		}

		/**
		 * {@code (defun %startup-new (k) ...)}: a new instance of the K-th tag, by halves
		 * of the numbers, as {@code %obj-new} names its tag where it is compiled. Past
		 * {@link #NEW_CHUNK} tags the halves end at functions of that many each.
		 */
		private List<LispVal> instanceMakers() {
			LispSymbol k = new LispSymbol(RONTOLISP + "%STARTUP-K");
			LispSymbol name = new LispSymbol(RONTOLISP + "%STARTUP-NEW");
			int tags = this.layoutTags.size();
			List<LispVal> forms = new ArrayList<>();
			if (tags <= NEW_CHUNK) {
				forms.add(list(new LispSymbol(LispNames.DEFUN), name, list(k),
						tags == 0 ? LispNil.INSTANCE : instanceMaker(k, 0, tags, 1)));
				return forms;
			}
			for (int from = 0; from < tags; from += NEW_CHUNK) {
				forms.add(list(new LispSymbol(LispNames.DEFUN),
						new LispSymbol(RONTOLISP + "%STARTUP-NEW-" + from / NEW_CHUNK), list(k),
						instanceMaker(k, from, Math.min(tags, from + NEW_CHUNK), 1)));
			}
			forms.add(list(new LispSymbol(LispNames.DEFUN), name, list(k),
					instanceMaker(k, 0, (tags + NEW_CHUNK - 1) / NEW_CHUNK, NEW_CHUNK)));
			return forms;
		}

		/**
		 * The halves of the numbers {@code from} to {@code to}, each {@code width} tags:
		 * at one of one tag its new instance, at one of more the call of its function.
		 */
		private LispVal instanceMaker(LispSymbol k, int from, int to, int width) {
			if (to - from == 1) {
				return width == 1
						? list(new LispSymbol(LispNames.OBJ_NEW), quoted(new LispSymbol(this.layoutTags.get(from))))
						: list(new LispSymbol(RONTOLISP + "%STARTUP-NEW-" + from), k);
			}
			int middle = (from + to) >>> 1;
			return list(new LispSymbol(LispNames.IF), list(new LispSymbol("<"), k, new LispInteger(middle * width)),
					instanceMaker(k, from, middle, width), instanceMaker(k, middle, to, width));
		}

		private void value(LispVal value) {
			switch (value) {
				case LispNil nil -> tagged(TAG_CONSTANT, CONSTANT_NIL);
				case LispTrue t -> tagged(TAG_CONSTANT, CONSTANT_T);
				case LispInteger integer when integer.value() > -INLINE_INTEGER_LIMIT
						&& integer.value() < INLINE_INTEGER_LIMIT -> {
					long n = integer.value();
					tagged(TAG_INTEGER, n >= 0 ? 2 * n : -2 * n - 1);
				}
				default -> {
					int stream = standardStream(value);
					if (stream >= 0) {
						tagged(TAG_CONSTANT, stream);
						return;
					}
					if (isObject(value)) {
						Integer at = this.index.get(this.aliases.getOrDefault(value, value));
						if (at == null) {
							throw new IllegalStateException("an object not reached: " + value.print());
						}
						if (this.named != null) {
							this.named[at]++;
						}
						Integer place = this.hot.get(at);
						if (place != null) {
							tagged(TAG_CONSTANT, FAR + place);
							return;
						}
						if (this.far && isString(this.objects.get(at).kind())) {
							// From the string named before: the strings are made ahead
							// of the objects that hold them, so a string named between
							// two objects is far from both.
							long delta = at - this.lastString;
							this.lastString = at;
							tagged(TAG_CONSTANT, FAR + this.hot.size() + (delta >= 0 ? 2 * delta : -2 * delta - 1));
							return;
						}
						// From the object named before: an object's parts mostly follow
						// it.
						long delta = at - this.lastObject;
						this.lastObject = at;
						tagged(TAG_OBJECT, delta >= 0 ? 2 * delta : -2 * delta - 1);
						return;
					}
					tagged(TAG_ATOM, atom(value));
				}
			}
		}

		/**
		 * Of a simple vector, its length where it ends in fewer than two nils, else
		 * {@code -1 - n} for the {@code n} elements before them ({@link #SHORT_VECTOR}).
		 */
		private static int written(LispArray vector) {
			LispVal[] elements = vector.data();
			int count = elements.length;
			while (count > 0 && (elements[count - 1] == null || elements[count - 1] == LispNil.INSTANCE)) {
				count--;
			}
			return elements.length - count >= 2 ? -1 - count : elements.length;
		}

		/**
		 * Whether a kind is one of the strings {@link #order} puts ahead of the objects.
		 */
		private static boolean isString(int kind) {
			return kind == LITERAL || kind == PIECE || kind == COPY || kind == CONCAT || kind == SLICE;
		}

		private int atom(LispVal value) {
			String key = switch (value) {
				case LispDouble number -> "d" + Double.doubleToRawLongBits(number.value());
				case LispSymbol symbol -> "s" + symbol.name();
				default -> value.getClass().getSimpleName() + ":" + value.print();
			};
			if (value instanceof LispSymbol symbol && symbol.name().startsWith("#:")) {
				throw new Declined("an uninterned symbol " + symbol.name());
			}
			Integer known = this.atomIndex.get(key);
			if (known != null) {
				return known;
			}
			int at = this.atoms.size();
			this.atoms.add(value);
			this.atomIndex.put(key, at);
			return at;
		}

		/** A closure's maker, by how far it is from the one named before (zigzag). */
		private void maker(int maker) {
			long delta = maker - this.lastMaker;
			this.lastMaker = maker;
			number(delta >= 0 ? 2 * delta : -2 * delta - 1);
		}

		private void tagged(int tag, long n) {
			number(n * 4 + tag);
		}

		/**
		 * A number as seven bits a byte, the low ones first, a byte of 128 or more
		 * followed by another.
		 */
		private void number(long n) {
			if (n < 0) {
				throw new IllegalStateException("a negative count " + n);
			}
			long rest = n;
			while (rest >= 128) {
				this.bytes.write((int) (128 + (rest & 127)));
				rest >>>= 7;
			}
			this.bytes.write((int) rest);
		}

		// --- the program
		// ----------------------------------------------------------------

		/**
		 * A form of the decoder for this image: of a {@code case} over a variable the
		 * bytes' numbers are told by, the clauses of the numbers they hold, so that the
		 * module carries nothing for a kind of object its heap has none of.
		 */
		private @Nullable LispVal held(LispVal form) {
			if (!(form instanceof LispCons cons) || isQuote(cons) || !cons.isProperList()) {
				return form;
			}
			List<LispVal> items = cons.toList();
			if (LispNames.CASE.equals(member(cons)) && items.size() > 1 && items.get(1) instanceof LispSymbol subject
					&& this.decided.containsKey(subject.name())) {
				// what the bytes are written as, decided here: the forms of that clause,
				// none where it has none
				for (LispVal item : items.subList(2, items.size())) {
					LispCons clause = (LispCons) item;
					if (((LispInteger) clause.car()).value() == (this.decided.get(subject.name()) ? 1 : 0)) {
						List<LispVal> body = new ArrayList<>(List.of(new LispSymbol(LispNames.PROGN)));
						for (LispVal each : ((LispCons) clause.cdr()).toList()) {
							LispVal kept = held(each);
							if (kept != null) {
								body.add(kept);
							}
						}
						return body.size() == 2 ? body.get(1) : toList(body);
					}
				}
				return null;
			}
			Set<Integer> numbers = LispNames.CASE.equals(member(cons)) && items.size() > 1
					&& items.get(1) instanceof LispSymbol subject ? heldBy(subject) : null;
			List<LispVal> kept = new ArrayList<>();
			for (int i = 0; i < items.size(); i++) {
				LispVal item = items.get(i);
				if (numbers != null && i >= 2 && item instanceof LispCons clause) {
					LispVal keys = keysHeld(clause.car(), numbers);
					if (keys == null) {
						continue;
					}
					item = new LispCons(keys, clause.cdr());
				}
				LispVal made = held(item);
				if (made != null) {
					kept.add(made);
				}
			}
			return toList(kept);
		}

		private @Nullable Set<Integer> heldBy(LispSymbol subject) {
			return switch (subject.name()) {
				case "KIND", "TEST", "WIDTH", "ADJUSTABLE", "FILLED", "CODE" ->
					this.held.getOrDefault(subject.name(), Set.of());
				default -> null;
			};
		}

		/** A clause's keys among the numbers held, or null where none is. */
		private static @Nullable LispVal keysHeld(LispVal keys, Set<Integer> numbers) {
			if (keys instanceof LispInteger key) {
				return numbers.contains((int) key.value()) ? keys : null;
			}
			List<LispVal> kept = new ArrayList<>();
			for (LispVal key : ((LispCons) keys).toList()) {
				if (numbers.contains((int) ((LispInteger) key).value())) {
					kept.add(key);
				}
			}
			return kept.isEmpty() ? null : toList(kept);
		}

		/**
		 * The decoder's call, which makes the heap from the bytes, the atoms, the
		 * literals and the makers; one assignment of each global the heap's value of,
		 * each a top-level form of its own; the arrays given their classes and the
		 * objects their numbers; the decoder's end.
		 */
		private List<LispVal> globalsSet(List<LispSymbol> objectGlobals, boolean classed, boolean numbered,
				Set<String> stamped) {
			List<LispVal> chunks = new ArrayList<>();
			chunks.add(new LispSymbol(LispNames.VECTOR));
			for (int start = 0; start < this.makers.size(); start += MAKER_CHUNK) {
				List<LispVal> chunk = new ArrayList<>();
				chunk.add(new LispSymbol(LispNames.VECTOR));
				for (LispVal maker : this.makers.subList(start, Math.min(this.makers.size(), start + MAKER_CHUNK))) {
					chunk.add(folded(maker));
				}
				chunks.add(toList(chunk));
			}
			List<LispVal> literalVector = new ArrayList<>();
			literalVector.add(new LispSymbol(LispNames.VECTOR));
			literalVector.addAll(this.literals);
			LispArray atomVector = new LispArray(new int[] { this.atoms.size() }, this.atoms.toArray(LispVal[]::new));
			List<LispVal> forms = new ArrayList<>();
			// The bytes are a bare literal, made where the call is and dropped after it,
			// in a function of its own: the loop that makes them spends the budget of
			// the function it is in, and that of the literals' -- the largest of the
			// module, run once -- was compiled again, optimized, for nothing. The wasm
			// backend reads the bytes of a function of this shape where they lie in its
			// data, and makes no vector of them (codegen/wasm/WasmStartupDecoder).
			LispSymbol data = new LispSymbol(RONTOLISP + "%STARTUP-DATA");
			forms.add(list(new LispSymbol(LispNames.DEFUN), data, LispNil.INSTANCE,
					LispIntVector.wrapOctets(this.bytes.toByteArray())));
			if (this.pieceText != null) {
				forms.add(list(new LispSymbol(LispNames.SETQ), new LispSymbol(RONTOLISP + "%STARTUP-TEXT"),
						LispString.literal(this.pieceText)));
			}
			forms.add(list(new LispSymbol(RONTOLISP + "%STARTUP-IMAGE"), list(data), quoted(atomVector),
					toList(literalVector), toList(chunks), new LispInteger(this.objects.size())));
			for (LispSymbol global : objectGlobals) {
				forms.add(list(new LispSymbol(LispNames.SETQ), global,
						list(new LispSymbol(RONTOLISP + "%STARTUP-VALUE"))));
			}
			if (classed) {
				forms.add(list(new LispSymbol(RONTOLISP + "%STARTUP-CLASSES"),
						list(new LispSymbol(RONTOLISP + "%STARTUP-VALUE"))));
			}
			if (numbered) {
				forms.add(list(new LispSymbol(RONTOLISP + "%STARTUP-NUMBERS"),
						list(new LispSymbol(RONTOLISP + "%STARTUP-VALUE"))));
			}
			forms.addAll(restamped(stamped));
			forms.addAll(remade());
			forms.add(list(new LispSymbol(RONTOLISP + "%STARTUP-END")));
			return forms;
		}

		/**
		 * The arrays of the image the start-up gave a class, each and then the class:
		 * what the module gives them again. Null for none, or where no kept code asks for
		 * one.
		 */
		private @Nullable LispArray classed() {
			if (this.keptNames != null && !this.keptNames.contains(LispNames.ARRAY_JAVA_CLASS)) {
				return null;
			}
			List<LispVal> given = new ArrayList<>();
			for (Made made : this.objects) {
				LispVal type = this.arrayClasses.get(made.object());
				if (type != null) {
					given.add(made.object());
					given.add(type);
				}
			}
			return given.isEmpty() ? null : new LispArray(new int[] { given.size() }, given.toArray(LispVal[]::new));
		}

		/**
		 * The table of the numbers the start-up gave the objects asked for theirs, or
		 * null where it gave none or no kept code asks for one.
		 */
		private @Nullable LispHashTable identities() {
			return (this.keptGlobals == null || this.keptGlobals.contains(IDENTITIES))
					&& this.run.valueOf(new LispSymbol(IDENTITIES)) instanceof LispHashTable table ? table : null;
		}

		/**
		 * The objects of the image the start-up gave a number, in the order it did, and
		 * between them how many it gave to objects the image has not. That tells the
		 * numbers, one sequence on every backend: the module asks for them again, and
		 * holds no table of them where its objects keep their own
		 * ({@code macro/JavaIdentitySlots}), nor an object for its number alone.
		 */
		private LispArray numbered(LispHashTable identities) {
			Map<Long, LispVal> objects = new HashMap<>();
			for (LispHashTable.Entry entry : identities.entries()) {
				objects.put(((LispInteger) entry.value()).value(), entry.key());
			}
			List<LispVal> given = new ArrayList<>();
			long last = ((LispInteger) Objects.requireNonNull(this.run.valueOf(new LispSymbol(IDENTITY_COUNT))))
				.value();
			int others = 0;
			for (long number = 0; number != last;) {
				number = number * 1103515245L + 12345 & Integer.MAX_VALUE;
				LispVal object = objects.get(number);
				if (object == null || isObject(object) && !this.index.containsKey(object)) {
					others++;
					continue;
				}
				if (others > 0) {
					given.add(new LispInteger(others));
					others = 0;
				}
				given.add(object);
			}
			if (others > 0) {
				given.add(new LispInteger(others));
			}
			return new LispArray(new int[] { given.size() }, given.toArray(LispVal[]::new));
		}

		/**
		 * The calls that make objects of the heap again of a value the module wrote from
		 * its clock ({@link Remake}), after those values and while the decoder's objects
		 * are there: the library's function given the object and what its cell holds
		 * then. An object the image holds no more is not made again.
		 */
		private List<LispVal> remade() {
			List<LispVal> forms = new ArrayList<>();
			for (Remake remake : this.remakes) {
				Integer at = this.index.get(remake.object());
				LispSymbol function = this.functionSymbols.get(remake.function());
				if (at == null || function == null) {
					continue;
				}
				LispVal object = list(new LispSymbol(LispNames.SVREF), new LispSymbol(RONTOLISP + "%STARTUP-OBJECTS"),
						new LispInteger(at));
				forms.add(list(function, object,
						list(new LispSymbol(LispNames.OBJ_REF), object, new LispInteger(remake.cell()))));
				this.remakesCalled++;
			}
			return forms;
		}

		/**
		 * The values the module writes again from its own clock as it starts, while the
		 * decoder's objects are there ({@link Restamp}): of each clock one reading, and
		 * of each form of it the values take -- in a unit, the nanoseconds of its second
		 * -- that form once, then each place given it plus its offset -- in 32 bits where
		 * the value is so kept --, or what the integer operations the start-up made the
		 * value by make of the reading ({@link ClockDerivation}), an instance's slot by
		 * {@code %obj-set}, a cons's car by {@code rplaca}, a global by {@code setq}. One
		 * reading, so that an instant's seconds and nanoseconds are of one time. A place
		 * the image holds no more (an object no kept global reaches, a global no kept
		 * code reads) is not written.
		 * @param stamped the globals written so
		 */
		private List<LispVal> restamped(Set<String> stamped) {
			Map<Boolean, Map<Form, List<LispVal>>> writes = new LinkedHashMap<>();
			for (Restamp restamp : this.restamps) {
				LispVal value = new LispSymbol(RONTOLISP + "%STARTUP-READING");
				if (restamp.derivation() != null) {
					// the operations the start-up made it by, of this reading
					value = restamp.derivation().form(value);
				}
				if (restamp.offset() != 0) {
					value = list(new LispSymbol("+"), value, new LispInteger(restamp.offset()));
				}
				if (restamp.int32()) {
					value = list(new LispSymbol(LispNames.MASK_SIGNED_FIELD), new LispInteger(32), value);
				}
				Place place = restamp.place();
				LispVal write;
				if (place.holder() == null) {
					LispSymbol global = stamped.contains(place.global()) ? this.globals.get(place.global()) : null;
					if (global == null) {
						continue;
					}
					write = list(new LispSymbol(LispNames.SETQ), global, value);
				}
				else {
					Integer at = this.index.get(place.holder());
					if (at == null) {
						continue;
					}
					LispVal object = list(new LispSymbol(LispNames.SVREF),
							new LispSymbol(RONTOLISP + "%STARTUP-OBJECTS"), new LispInteger(at));
					write = place.holder() instanceof LispCons ? list(new LispSymbol(LispNames.RPLACA), object, value)
							: list(new LispSymbol(LispNames.OBJ_SET), object, new LispInteger(place.cell()), value);
				}
				writes.computeIfAbsent(restamp.monotonic(), key -> new LinkedHashMap<>())
					.computeIfAbsent(restamp.form(), key -> new ArrayList<>())
					.add(write);
			}
			List<LispVal> forms = new ArrayList<>();
			for (Map.Entry<Boolean, Map<Form, List<LispVal>>> clock : writes.entrySet()) {
				LispVal reading = list(new LispSymbol(clock.getKey() ? LispNames.NANO_TIME : LispNames.UNIX_NANO_TIME));
				Map<Form, List<LispVal>> byForm = clock.getValue();
				if (byForm.size() == 1) {
					Map.Entry<Form, List<LispVal>> only = byForm.entrySet().iterator().next();
					forms.add(readingLet(only.getKey().of(reading), only.getValue()));
				}
				else {
					List<LispVal> each = new ArrayList<>();
					for (Map.Entry<Form, List<LispVal>> form : byForm.entrySet()) {
						each.add(readingLet(form.getKey().of(new LispSymbol(RONTOLISP + "%STARTUP-READING")),
								form.getValue()));
					}
					forms.add(readingLet(reading, each));
				}
				for (List<LispVal> written : byForm.values()) {
					this.restampsWritten += written.size();
				}
			}
			return forms;
		}

		/** {@code (let ((%startup-reading value)) body...)}. */
		private static LispVal readingLet(LispVal value, List<LispVal> body) {
			List<LispVal> let = new ArrayList<>(List.of(new LispSymbol(LispNames.LET),
					list(list(new LispSymbol(RONTOLISP + "%STARTUP-READING"), value))));
			let.addAll(body);
			return toList(let);
		}

		private LispVal replaced(LispVal form) {
			if (!(form instanceof LispCons cons)) {
				return form;
			}
			LispVal replacement = this.replacements.get(cons);
			if (replacement != null) {
				return replacement;
			}
			if (initializes(cons)) {
				return LispNil.INSTANCE;
			}
			Integer dead = this.deadArms.get(cons);
			if (dead != null) {
				return foldedIf(cons, dead, this::replaced);
			}
			Integer call = this.deadCalls.get(cons);
			if (call != null) {
				return deadCall(cons, call, this::replaced);
			}
			if (isQuote(cons)) {
				return cons;
			}
			LispVal car = replaced(cons.car());
			LispVal cdr = replacedTail(cons.cdr());
			return car == cons.car() && cdr == cons.cdr() ? cons : LispCons.rebuilt(cons, car, cdr);
		}

		private LispVal replacedTail(LispVal tail) {
			List<LispCons> spine = new ArrayList<>();
			LispVal rest = tail;
			while (rest instanceof LispCons cell && !this.replacements.containsKey(cell)
					&& !this.deadTails.contains(cell)) {
				spine.add(cell);
				rest = cell.cdr();
			}
			LispVal replacement = rest instanceof LispCons cell ? this.replacements.get(cell) : null;
			if (replacement == null && rest instanceof LispCons cell && this.deadTails.contains(cell)) {
				replacement = unreachedTail(cell);
			}
			LispVal built = replacement != null ? replacement : rest;
			boolean changed = built != rest;
			for (int i = spine.size() - 1; i >= 0; i--) {
				LispCons cell = spine.get(i);
				LispVal car = replaced(cell.car());
				if (!changed && car == cell.car()) {
					built = cell;
					continue;
				}
				changed = true;
				built = LispCons.rebuilt(cell, car, built);
			}
			return built;
		}

		private static String decode(byte[] bytes) {
			try {
				return StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes))
					.toString();
			}
			catch (CharacterCodingException ex) {
				throw new Declined("the start-up wrote bytes that are no UTF-8");
			}
		}

	}

	// --- forms -------------------------------------------------------------------------

	private static LispVal quoted(LispVal value) {
		return list(ReaderSymbols.QUOTE, value);
	}

	private static LispVal list(LispVal... items) {
		return toList(List.of(items));
	}

	private static LispVal toList(List<LispVal> items) {
		LispVal list = LispNil.INSTANCE;
		for (int i = items.size() - 1; i >= 0; i--) {
			list = new LispCons(items.get(i), list);
		}
		return list;
	}

	private static String abbreviated(String text) {
		return text.length() > 120 ? text.substring(0, 120) + "..." : text;
	}

	/** The decoder's source, read once. */
	private static final class StartupImageSource {

		static final String TEXT = read();

		private static String read() {
			try (InputStream in = StartupImage.class.getResourceAsStream("startup-image.lisp")) {
				if (in == null) {
					throw new IllegalStateException("startup-image.lisp is missing from the classpath");
				}
				ByteArrayOutputStream bytes = new ByteArrayOutputStream();
				in.transferTo(bytes);
				return bytes.toString(StandardCharsets.UTF_8);
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

	}

}
