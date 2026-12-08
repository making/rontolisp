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
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispDoubleFloatArray;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispIntVector;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * A lowered Java program's start-up -- its top-level forms, its static initialization and
 * {@code main} -- run where the program is compiled, and the program handed on as the
 * definitions plus the heap that start-up left: what a {@code --no-wasi} module at
 * {@code --optimize=closed} starts from instead of running it again
 * ({@code .kb/startup-image.md}).
 *
 * <p>
 * The start-up runs in the interpreter over the program's own forms, read and lowered for
 * the module, with the module's answers where the two differ: a lock is nothing on one
 * thread, a {@code --no-wasi} module has no environment. What a module reads of its host
 * as it starts -- the clock, entropy, input, a host call -- has no answer here: the run
 * stops, and the program is handed on as it came (the reason in
 * {@link Outcome#declined}). So does a heap holding a value this class cannot make again.
 * What the start-up wrote is written again as the module starts, in order.
 *
 * <p>
 * The heap becomes {@code startup-image.lisp}'s decoder over a text of digits, a vector
 * of atoms, the makers of its closures and instances and the text of its strings; each
 * global the program defines is set from it. A closure is made by its own {@code lambda}
 * form given what it captured: a form the start-up's top-level forms held moves into the
 * maker, one a definition holds becomes a function both the definition and the maker
 * call.
 */
public final class StartupImage {

	/**
	 * Whether a compile runs the start-up where it compiles at all
	 * ({@code -Drontolisp.startup-image=true}): off, since the image is larger than the
	 * code it replaces and slower to make than the start-up it stands for
	 * ({@code .kb/startup-image.md}, "Measured").
	 */
	public static final boolean REQUESTED = Boolean.getBoolean("rontolisp.startup-image");

	/** Prints why a start-up was not frozen and what was, on standard error. */
	private static final boolean DEBUG = Boolean.getBoolean("rontolisp.startup-image.debug");

	private static final String RONTOLISP = "RONTOLISP::";

	private static final String CLOSURE_PREFIX = RONTOLISP + "%STARTUP-CLOSURE-";

	private static final int DIGIT_BASE = '0';

	// The kinds of object the decoder makes (startup-image.lisp, %startup-make).
	private static final int CONS = 0;

	private static final int VECTOR = 1;

	private static final int STRING = 2;

	private static final int INSTANCE = 3;

	private static final int HASH_TABLE = 4;

	private static final int CLOSURE = 5;

	private static final int PACKED = 6;

	private static final int FILL_VECTOR = 7;

	private static final int FILL_STRING = 8;

	private static final int DOUBLES = 9;

	private static final int TYPED = 10;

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

	// The makers of one VECTOR form: the decoder reads (svref (svref makers (ash m -8))
	// (logand m 255)).
	private static final int MAKER_CHUNK = 256;

	private static final long INLINE_INTEGER_LIMIT = 1L << 40;

	private static final Set<String> DEFINITIONS = Set.of(LispNames.DEFUN, "ASYNC-DEFUN", LispNames.DEFMACRO,
			LispNames.DEFSTRUCT, LispNames.DEFCLASS, LispNames.DEFGENERIC, LispNames.DEFMETHOD, LispNames.DEFCONSTANT,
			LispNames.DECLAIM, LispNames.DEFTYPE, LispNames.STRUCT_DEFINITION, LispNames.WASM_EXPORT, "WASM-IMPORT",
			"DEFINE-CONDITION", "DEFPACKAGE", "IN-PACKAGE", "PROCLAIM");

	private static final Set<String> GLOBAL_DEFINERS = Set.of(LispNames.DEFVAR, LispNames.DEFPARAMETER);

	private static final Set<String> EFFECTS = Set.of(LispNames.SETQ, LispNames.LET, "LET*");

	private static final Set<String> NIL_BLOCKS = Set.of("DOLIST", "DOTIMES", "DO", "DO*", "LOOP", "PROG", "PROG*",
			"DO-SYMBOLS", "DO-EXTERNAL-SYMBOLS", "DO-ALL-SYMBOLS");

	private StartupImage() {
	}

	/**
	 * What came of a program: the forms the backend compiles, and why the start-up still
	 * runs where the program starts when it does.
	 *
	 * @param program the program
	 * @param declined why its start-up was not run here, or {@code null} when it was
	 */
	public record Outcome(List<LispVal> program, @Nullable String declined) {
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
		Outcome outcome = attempt(program, features);
		if (DEBUG && outcome.declined() != null) {
			System.err.println("startup-image: declined: " + outcome.declined());
		}
		return outcome;
	}

	private static Outcome attempt(List<LispVal> program, Features features) {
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
			if (!isDefinition(program.get(i))) {
				return new Outcome(program, "a form after the entry is no definition: " + head(program.get(i)));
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
		Run run = new Run(features);
		String stopped = run.evaluate(program, entry);
		if (stopped != null) {
			return new Outcome(program, stopped);
		}
		try {
			Image image = new Image(run, program, entry);
			List<LispVal> rewritten = image.rewrite();
			if (DEBUG) {
				System.err.println("startup-image: " + image.summary());
			}
			return new Outcome(rewritten, null);
		}
		catch (Declined declined) {
			return new Outcome(program, declined.getMessage());
		}
	}

	// --- the forms ---------------------------------------------------------------------

	private static boolean isJavaEntry(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& (RONTOLISP + "%JAVA-THREAD-MAIN").equals(head.name());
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
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(head.name());
		return qn != null ? qn.member() : head.name();
	}

	private static boolean isDefinition(LispVal form) {
		String member = member(form);
		return member != null && DEFINITIONS.contains(member);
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
		return LispNames.QUOTE.equals(member(form));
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

	/** The interpreter running the start-up, with the module's answers. */
	static final class Run {

		final List<Written> written = new ArrayList<>();

		final LispEvaluator evaluator;

		final Environment global;

		@Nullable String barrier;

		/** The values of the interpreter's own globals before the program ran. */
		final Map<String, LispVal> before = new HashMap<>();

		/** Each form as the program holds it and as the interpreter ran it, by index. */
		final Map<Integer, Pair> resolved = new HashMap<>();

		Run(Features features) {
			this.evaluator = new LispEvaluator(new PrintStream(recording(false), true, StandardCharsets.UTF_8),
					InputStream.nullInputStream());
			this.global = this.evaluator.globalEnvironment();
			this.global.recordProcessError(new PrintStream(recording(true), true, StandardCharsets.UTF_8));
			this.global.define(LispNames.FEATURES_VAR, Environment.featureKeywordList(features.names()));
			// One thread: a lock is nothing, as both wasm backends compile it.
			for (String member : List.of(LispNames.MUTEX_ACQUIRE, LispNames.MUTEX_RELEASE)) {
				String name = PackageRegistry.qualify(LispNames.RONTOLISP_PKG, member);
				this.global.defineFunction(name, new LispFunction(name, args -> args.get(0)));
			}
			// A --no-wasi module has no environment: environ_sizes_get reports none.
			answer(LispNames.HOST_GETENV, LispNil.INSTANCE);
			answer(LispNames.HOST_ENVIRON, LispNil.INSTANCE);
			// What the module reads of its host as it starts has no answer here.
			for (String name : List.of(LispNames.NANO_TIME, LispNames.UNIX_NANO_TIME, LispNames.LOCAL_TIME_OFFSET,
					LispNames.GET_UNIVERSAL_TIME, LispNames.GET_INTERNAL_REAL_TIME, LispNames.GET_INTERNAL_RUN_TIME,
					LispNames.GET_DECODED_TIME, LispNames.RANDOM, LispNames.MAKE_RANDOM_STATE, LispNames.SLEEP,
					LispNames.HOST_GETCWD, LispNames.HOST_EXIT, LispNames.MAKE_THREAD, "READ-LINE", "READ-CHAR",
					"READ-BYTE", "PEEK-CHAR", "READ", "LISTEN", "OPEN", "PROBE-FILE", "DIRECTORY", "LOAD", "EVAL",
					"COMPILE")) {
				stop(name);
			}
			for (String name : this.global.boundNames()) {
				LispVal value = this.global.lookupOrNull(name);
				if (value != null) {
					this.before.put(name, value);
				}
			}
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

		private void stop(String name) {
			if (this.global.lookupFunctionOrNull(name) == null) {
				return;
			}
			this.global.defineFunction(name, new LispFunction(name, args -> {
				String reason = "the start-up calls " + name + ", which reads the module's host";
				if (this.barrier == null) {
					this.barrier = reason;
				}
				throw new Barrier(reason);
			}));
		}

		/**
		 * Evaluates the forms up to and with the entry.
		 * @return why the run stopped, or {@code null}
		 */
		@Nullable String evaluate(List<LispVal> program, int entry) {
			for (int i = 0; i <= entry; i++) {
				LispVal form = program.get(i);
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
					return this.barrier != null ? this.barrier : "the start-up signalled: "
							+ String.valueOf(ex.getMessage()).lines().findFirst().orElse("");
				}
				if (this.barrier != null) {
					return this.barrier;
				}
			}
			return null;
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

		/** The program's cons of each cons the interpreter ran. */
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

		private final IdentityHashMap<LispCons, Integer> closureMakers = new IdentityHashMap<>();

		private final IdentityHashMap<LispCons, Integer> closureCounts = new IdentityHashMap<>();

		private final IdentityHashMap<LispVal, Integer> functionMakers = new IdentityHashMap<>();

		/** The lambda forms definitions hold, each replaced by a call of its maker. */
		private final IdentityHashMap<LispCons, LispVal> replacements = new IdentityHashMap<>();

		private final List<LispVal> closureDefuns = new ArrayList<>();

		private final IdentityHashMap<LispLambda, Captured> captures = new IdentityHashMap<>();

		private final StringBuilder strings = new StringBuilder();

		private int stringPoints;

		private final StringBuilder text = new StringBuilder();

		Image(Run run, List<LispVal> program, int entry) {
			this.run = run;
			this.program = program;
			this.entry = entry;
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
				LispEvaluator.LambdaSite site = this.run.evaluator.lambdaSite(source.getKey());
				if (site != null && this.lambdaHomes.containsKey(source.getValue())) {
					this.lambdaForms.putIfAbsent(site.shape().body(), source.getValue());
				}
			}
		}

		/**
		 * Pairs each cons of a form as the interpreter resolved it with the program's,
		 * the two walked together while their shapes agree.
		 */
		private void correspond(LispVal source, LispVal resolved) {
			ArrayDeque<LispVal[]> work = new ArrayDeque<>();
			work.push(new LispVal[] { source, resolved });
			while (!work.isEmpty()) {
				LispVal[] pair = work.pop();
				if (!(pair[0] instanceof LispCons original) || !(pair[1] instanceof LispCons made)
						|| this.sources.containsKey(made)) {
					continue;
				}
				this.sources.put(made, original);
				work.push(new LispVal[] { original.cdr(), made.cdr() });
				work.push(new LispVal[] { original.car(), made.car() });
			}
		}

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
			return this.objects.size() + " objects (" + closures + " closures), " + this.atoms.size() + " atoms, "
					+ this.makers.size() + " makers, " + this.closureDefuns.size() + " closure functions, "
					+ this.globals.size() + " globals, " + this.text.length() + " digits, " + this.strings.length()
					+ " characters of strings, " + this.run.written.size() + " writes";
		}

		/** The program that starts from the heap. */
		List<LispVal> rewrite() {
			checkInterpreterGlobals();
			// The globals' values, every object they reach indexed.
			List<LispVal> values = new ArrayList<>();
			List<LispSymbol> objectGlobals = new ArrayList<>();
			Map<String, LispVal> literals = new HashMap<>();
			Set<String> unbound = new HashSet<>();
			for (LispSymbol symbol : this.globals.values()) {
				LispVal value = this.run.valueOf(symbol);
				if (value == null || value == Environment.SPECIAL) {
					unbound.add(symbol.name());
					continue;
				}
				LispVal literal = literal(value);
				if (literal != null) {
					literals.put(symbol.name(), literal);
					continue;
				}
				objectGlobals.add(symbol);
				values.add(value);
			}
			for (LispVal value : values) {
				reach(value);
			}
			orderClosures();
			// The digits: every object made, then filled, the tables' entries, the
			// globals.
			for (Made made : this.objects) {
				make(made);
			}
			for (Made made : this.objects) {
				fill(made);
			}
			for (Made made : this.objects) {
				if (made.kind() == HASH_TABLE) {
					LispHashTable table = (LispHashTable) made.object();
					List<LispHashTable.Entry> entries = table.entries();
					digits(entries.size());
					for (LispHashTable.Entry entry : entries) {
						value(entry.key());
						value(entry.value());
					}
				}
			}
			for (LispVal value : values) {
				value(value);
			}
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
				else if (isDefinition(form)) {
					out.add(this.replacements.isEmpty() ? form : replaced(form));
				}
			}
			out.addAll(this.closureDefuns);
			out.addAll(LispReader.readAllFromString(StartupImageSource.TEXT));
			out.add(globalsSet(objectGlobals));
			for (Written written : this.run.written) {
				out.add(list(new LispSymbol("WRITE-STRING"), LispString.literal(decode(written.bytes())),
						new LispSymbol(written.error() ? LispNames.ERROR_OUTPUT_VAR : LispNames.STANDARD_OUTPUT_VAR)));
			}
			for (int i = this.entry + 1; i < this.program.size(); i++) {
				LispVal form = this.program.get(i);
				out.add(this.replacements.isEmpty() ? form : replaced(form));
			}
			return out;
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
				if (!isObject(value) || this.index.containsKey(value)) {
					continue;
				}
				int kind = kindOf(value);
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
						for (LispHashTable.Entry entry : table.entries()) {
							work.add(entry.key());
							work.add(entry.value());
						}
					}
					case LispLambda closure -> work.addAll(capture(closure).values());
					default -> {
					}
				}
			}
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
					return string.adjustable() || string.fillPointer() >= 0 ? FILL_STRING : STRING;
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
		 * Puts the closures after every other object, each after the closures it
		 * captures: the decoder makes a closure from objects already made.
		 */
		private void orderClosures() {
			List<Made> plain = new ArrayList<>();
			List<Made> closures = new ArrayList<>();
			for (Made made : this.objects) {
				(made.kind() == CLOSURE ? closures : plain).add(made);
			}
			List<Made> ordered = new ArrayList<>(plain);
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

		private void make(Made made) {
			digits(made.kind());
			switch (made.kind()) {
				case CONS, HASH_TABLE -> {
					if (made.object() instanceof LispHashTable table) {
						// The decoder's codes: eq, eql, equal, equalp.
						int test = table.testCode();
						digits(test == LispHashTable.TEST_EQ ? 0
								: test == LispHashTable.TEST_EQL ? 1 : test == LispHashTable.TEST_EQUAL ? 2 : 3);
					}
				}
				case VECTOR -> digits(((LispArray) made.object()).data().length);
				case STRING -> {
					LispString string = (LispString) made.object();
					digits(this.stringPoints);
					digits(string.codePointCount());
					appendString(string.value());
				}
				case INSTANCE -> digits(layoutMaker(((LispInstance) made.object()).layout().tag()));
				case CLOSURE -> {
					if (made.object() instanceof LispFunction function) {
						digits(functionMaker(function, function.name()));
						digits(0);
					}
					else {
						Captured captured = capture((LispLambda) made.object());
						digits(captured.maker());
						if (captured.direct()) {
							digits(0);
						}
						else {
							digits(captured.values().size() + 1);
							for (LispVal value : captured.values()) {
								value(value);
							}
						}
					}
				}
				case PACKED -> {
					LispIntVector vector = (LispIntVector) made.object();
					digits(vector.width() == 8 ? 0 : vector.width() == 16 ? 1 : 2);
					digits(vector.length());
				}
				case FILL_VECTOR -> {
					LispArray array = (LispArray) made.object();
					digits(array.data().length);
					digits(array.hasFillPointer() ? array.fillPointer() : array.data().length);
					digits(array.adjustable() ? 1 : 0);
					if (!array.hasFillPointer()) {
						throw new Declined("an adjustable vector with no fill pointer");
					}
				}
				case FILL_STRING -> {
					LispString string = (LispString) made.object();
					int size = string.capacity();
					digits(size);
					digits(string.fillPointer() >= 0 ? string.fillPointer() : size);
					digits(this.stringPoints);
					StringBuilder content = new StringBuilder();
					for (int i = 0; i < size; i++) {
						content.appendCodePoint(string.charAt(i));
					}
					appendString(content.toString());
				}
				case DOUBLES -> digits(((LispDoubleFloatArray) made.object()).data().length);
				case TYPED -> {
					LispArray array = (LispArray) made.object();
					digits(array.elementTypeCode());
					digits(array.data().length);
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
					for (LispVal element : ((LispArray) made.object()).data()) {
						value(element == null ? LispNil.INSTANCE : element);
					}
				}
				case INSTANCE -> {
					LispInstance instance = (LispInstance) made.object();
					digits(instance.cellCount());
					for (int i = 0; i < instance.cellCount(); i++) {
						LispVal slot = instance.slot(i);
						value(slot == null ? LispNil.INSTANCE : slot);
					}
				}
				case PACKED -> {
					LispIntVector vector = (LispIntVector) made.object();
					for (int i = 0; i < vector.length(); i++) {
						digits(vector.elementAt(i));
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

		private void appendString(String content) {
			this.strings.append(content);
			this.stringPoints += content.codePointCount(0, content.length());
		}

		private int layoutMaker(String tag) {
			Integer known = this.layoutMakers.get(tag);
			if (known != null) {
				return known;
			}
			int maker = this.makers.size();
			this.makers.add(list(new LispSymbol(LispNames.LAMBDA), LispNil.INSTANCE,
					list(new LispSymbol(LispNames.OBJ_NEW), quoted(new LispSymbol(tag)))));
			this.layoutMakers.put(tag, maker);
			return maker;
		}

		private void value(LispVal value) {
			switch (value) {
				case LispNil nil -> tagged(TAG_CONSTANT, CONSTANT_NIL);
				case LispTrue t -> tagged(TAG_CONSTANT, CONSTANT_T);
				case LispInteger integer when Math.abs(integer.value()) < INLINE_INTEGER_LIMIT -> {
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
						Integer at = this.index.get(value);
						if (at == null) {
							throw new IllegalStateException("an object not reached: " + value.print());
						}
						tagged(TAG_OBJECT, at);
						return;
					}
					tagged(TAG_ATOM, atom(value));
				}
			}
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

		private void tagged(int tag, long n) {
			digits(n * 4 + tag);
		}

		private void digits(long n) {
			if (n < 0) {
				throw new IllegalStateException("a negative count " + n);
			}
			long rest = n;
			while (rest >= 32) {
				this.text.append((char) (DIGIT_BASE + 32 + (rest & 31)));
				rest >>>= 5;
			}
			this.text.append((char) (DIGIT_BASE + rest));
		}

		// --- the program
		// ----------------------------------------------------------------

		private LispVal globalsSet(List<LispSymbol> objectGlobals) {
			LispSymbol vals = new LispSymbol(RONTOLISP + "%STARTUP-VALUES");
			List<LispVal> chunks = new ArrayList<>();
			chunks.add(new LispSymbol(LispNames.VECTOR));
			for (int start = 0; start < this.makers.size(); start += MAKER_CHUNK) {
				List<LispVal> chunk = new ArrayList<>();
				chunk.add(new LispSymbol(LispNames.VECTOR));
				chunk.addAll(this.makers.subList(start, Math.min(this.makers.size(), start + MAKER_CHUNK)));
				chunks.add(toList(chunk));
			}
			LispArray atomVector = new LispArray(new int[] { this.atoms.size() }, this.atoms.toArray(LispVal[]::new));
			LispVal decode = list(new LispSymbol(RONTOLISP + "%STARTUP-IMAGE"),
					LispString.literal(this.text.toString()), quoted(atomVector), toList(chunks),
					LispString.literal(this.strings.toString()), new LispInteger(this.objects.size()),
					new LispInteger(objectGlobals.size()));
			List<LispVal> body = new ArrayList<>();
			body.add(new LispSymbol(LispNames.LET));
			body.add(list(list(vals, decode)));
			for (int i = 0; i < objectGlobals.size(); i++) {
				body.add(list(new LispSymbol(LispNames.SETQ), objectGlobals.get(i),
						list(new LispSymbol("SVREF"), vals, new LispInteger(i))));
			}
			return toList(body);
		}

		private LispVal replaced(LispVal form) {
			if (!(form instanceof LispCons cons)) {
				return form;
			}
			LispVal replacement = this.replacements.get(cons);
			if (replacement != null) {
				return replacement;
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
			while (rest instanceof LispCons cell && !this.replacements.containsKey(cell)) {
				spine.add(cell);
				rest = cell.cdr();
			}
			LispVal replacement = rest instanceof LispCons cell ? this.replacements.get(cell) : null;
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
		return list(new LispSymbol(LispNames.QUOTE), value);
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
