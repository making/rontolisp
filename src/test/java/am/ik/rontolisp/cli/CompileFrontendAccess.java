package am.ik.rontolisp.cli;

import java.io.FileNotFoundException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.codegen.jvm.JvmLispCompiler;
import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.JavaClassLookup;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.eval.CompiledAheadForms;
import am.ik.rontolisp.eval.DistClient;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.eval.StartupImage;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.testsupport.UndefinedWarnings;
import org.jspecify.annotations.Nullable;

/**
 * The compile path's front end as a TEST runs it: one door onto {@link CompileFrontend},
 * for the tests that need the program the CLI would hand a backend rather than a program
 * of their own making.
 *
 * <p>
 * <b>Why this class exists.</b> Every caller here used to spell the pass pipeline out by
 * hand, and every copy fell behind. The corpus guards
 * ({@code JvmDeadMethodEliminationCorpusTest}, {@code WasmTreeShakerCorpusTest}) were
 * eight passes short when a {@code tokenizer:} case joined the corpus and went red, and
 * ten short when that was fixed -- plus {@link am.ik.rontolisp.eval.VecLibrary} applied
 * in a DIFFERENT POSITION, which no census of pass names could have caught. The
 * {@code asdf:load-system} library E2Es ({@code AsdfLibraryE2eSupport},
 * {@code JvmLibraryMethodSizeTest}) carried a third and a fourth copy, stopped at six
 * passes: the coverage for compiling a real third-party tree was compiling a program no
 * user could build. A fifth survived all of that unnoticed --
 * {@code JvmOsrBackedgeCorpusTest}, found on 2026-09-19 still building its own corpus,
 * eleven splices behind and printing ten {@code TOKENIZER:... is undefined} warnings to
 * the console on every green run -- verbatim the shape of the corpus guards' failure.
 * <b>A copy announces itself in the console output of a PASSING test, so the census that
 * finds one is a grep for the pass names, not a reading of what each guard claims.</b>
 * The order now lives once, in {@link CompileFrontend#expand}, and every test reaches it
 * through here.
 *
 * <p>
 * This class lives in the {@code am.ik.rontolisp.cli} package so that
 * {@link CompileFrontend} and its {@code Result} stay package-private: the fix is to stop
 * duplicating an order, not to widen the CLI's API for a test.
 *
 * <p>
 * The one thing the front end does NOT settle for a caller is the source loader, which is
 * exactly what separates the two methods below: {@link #corpus} passes a loader that
 * THROWS, which is how the guards assert the catalogue never comes to depend on a file on
 * disk, while {@link #withSystemPath} reads the real filesystem because resolving an
 * {@code .asd} is the point of it.
 */
public final class CompileFrontendAccess {

	private CompileFrontendAccess() {
	}

	/**
	 * What the front end produced: the program a backend compiles, and the feature set it
	 * was read with -- which a backend re-reads to seed the compiled program's run-time
	 * {@code *features*}, so a {@code (member :F *features*)} and the {@code #+F} beside
	 * it cannot disagree.
	 *
	 * @param forms the expanded, spliced and pruned top-level forms
	 * @param features the feature set the program was read with
	 */
	public record Program(List<LispVal> forms, Features features) {
	}

	/**
	 * Reads, load-inlines and expands the corpus exactly as the CLI would for this
	 * target, with a source loader that refuses to read a file.
	 * @param source the corpus program text
	 * @param features the target feature set ({@code Features.JVM} /
	 * {@code Features.WASM})
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param noWasi {@code --no-wasi}; the WASM guard compiles both ways
	 * @return the expanded, spliced and pruned top-level forms
	 */
	public static List<LispVal> corpus(String source, Features features, boolean wasm, boolean noWasi) {
		return corpus(source, features, wasm, noWasi, null);
	}

	/**
	 * Like {@link #corpus(String, Features, boolean, boolean)}, with the entry file the
	 * CLI reads the program from: {@code *load-pathname*} and {@code *load-truename*}
	 * answer the CLI's values (the corpus's {@code local-time-enablement-language-group}
	 * case prints whether they are strings).
	 * @param source the corpus program text
	 * @param features the target feature set
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param noWasi {@code --no-wasi}
	 * @param entryFile the path the program text would have been read from, or
	 * {@code null} for none
	 * @return the expanded, spliced and pruned top-level forms
	 */
	public static List<LispVal> corpus(String source, Features features, boolean wasm, boolean noWasi,
			@Nullable String entryFile) {
		return expandCorpus(source, features, wasm, noWasi, entryFile).program();
	}

	/**
	 * The front end's answer to whether an {@code open} of the program's own source forms
	 * can take a file stream as its filespec
	 * ({@link CompileFrontend.Result#pathMayTakeStream()}).
	 * @param source the program text
	 * @param features the target feature set
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param noWasi {@code --no-wasi}
	 * @return whether a stream can reach an {@code open} of the program
	 */
	public static boolean sourcePathMayTakeStream(String source, Features features, boolean wasm, boolean noWasi) {
		return expandCorpus(source, features, wasm, noWasi, null).pathMayTakeStream();
	}

	private static CompileFrontend.Result expandCorpus(String source, Features features, boolean wasm, boolean noWasi,
			@Nullable String entryFile) {
		// The read is the CLI's (LoadInliner.inlineSource): #. in the corpus rides the
		// marker read (resolved in UserMacroExpander), and a case that installs a
		// readtable at compile time is read with it, so neither decision can drift
		// from the production read. LoadInliner splices the built-in ASDF shim systems
		// the corpus load-systems (bordeaux-threads' bt2 case), exactly like the CLI.
		// The loader throws: see the class comment -- the corpus must reference no
		// filesystem source.
		List<LispVal> loaded = LoadInliner.inlineSource(source, path -> {
			throw new FileNotFoundException(path);
		}, null, List.of(), features, DistClient.createDefault(), SourceStandards.DEFAULT, entryFile);
		// The inliner refused the program's own definitions ahead of the ASDF runtime it
		// splices, as it does for the CLI.
		return CompileFrontend.expand(
				new CompileFrontend.Loaded(loaded, features, SourceStandards.DEFAULT, false, null, true),
				CompileFrontend.Options.builder().wasm(wasm).noWasi(noWasi).build());
	}

	/**
	 * Compiles the program that ships, and the whole one first where a definition of the
	 * source is dead ({@link CheckedCompile}).
	 */
	private static <T> T compile(CompileFrontend.Result frontend, Function<List<LispVal>, T> backend) {
		List<LispVal> whole = frontend.whole();
		return whole == null ? backend.apply(frontend.program())
				: CheckedCompile.inTurn(() -> backend.apply(frontend.program()), () -> backend.apply(whole));
	}

	/**
	 * {@link #compile(CompileFrontend.Result, Function)} with the front end's
	 * leavesClUser.
	 */
	private static <T> T compile(CompileFrontend.Result frontend, BiFunction<List<LispVal>, Boolean, T> backend) {
		Function<List<LispVal>, T> bound = program -> backend.apply(program, frontend.leavesClUser());
		return compile(frontend, bound);
	}

	/**
	 * Compiles the corpus as the CLI does: the front end and a backend run together, and
	 * run again with a literal form compiled ahead left to the compiled {@code eval} when
	 * the compile fails on it ({@link CompiledAheadForms#compiling}). A corpus case that
	 * hands {@code eval} a definition the compilers refuse is a program the CLI builds.
	 * @param <T> what the backend answers
	 * @param source the corpus program text
	 * @param features the target feature set
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param noWasi {@code --no-wasi}
	 * @param backend the backend's compile of the expanded forms
	 * @return what the last run of the backend answered
	 */
	public static <T> T compileCorpus(String source, Features features, boolean wasm, boolean noWasi,
			Function<List<LispVal>, T> backend) {
		return compileCorpus(source, features, wasm, noWasi, null, backend);
	}

	/**
	 * Like {@link #compileCorpus(String, Features, boolean, boolean, Function)}, with the
	 * entry file the CLI reads the program from.
	 * @param <T> what the backend answers
	 * @param source the corpus program text
	 * @param features the target feature set
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param noWasi {@code --no-wasi}
	 * @param entryFile the path the program text would have been read from, or
	 * {@code null} for none
	 * @param backend the backend's compile of the expanded forms
	 * @return what the last run of the backend answered
	 */
	public static <T> T compileCorpus(String source, Features features, boolean wasm, boolean noWasi,
			@Nullable String entryFile, Function<List<LispVal>, T> backend) {
		return CompiledAheadForms
			.compiling(() -> compile(expandCorpus(source, features, wasm, noWasi, entryFile), backend));
	}

	/**
	 * Compiles a program with a JVM backend the test has set up, as the CLI compiles it
	 * ({@link #compileCorpus}), and fails on a warning that a function the program
	 * reaches is undefined: a test whose program is short of a library definition would
	 * print the warning and pass. A program that calls an undefined function on purpose
	 * goes through {@link #corpus}.
	 * @param compiler the backend
	 * @param source the program text
	 * @return the emitted class
	 */
	public static byte[] compile(JvmLispCompiler compiler, String source) {
		return UndefinedWarnings.forbid(source, () -> CompiledAheadForms.compiling(() -> {
			CompileFrontend.Result frontend = expandCorpus(source, Features.JVM, false, false, null);
			return compile(frontend, (program, leaves) -> compiler.compile(program, leaves));
		}));
	}

	/**
	 * Compiles a program to a class as the CLI does under the same flags, and fails on
	 * the warning {@link #compile(JvmLispCompiler, String)} fails on: the door for a flag
	 * the front end takes as well as the backend ({@code --dynamic}, a base directory).
	 * @param compiler the compiler, its flags set
	 * @param source the program text
	 * @return the emitted class and what travels with it
	 */
	public static JvmSourceCompiler.Result compile(JvmSourceCompiler compiler, String source) {
		return UndefinedWarnings.forbid(source, () -> compiler.compile(source, null));
	}

	/**
	 * Compiles a program to WASM as the CLI does under the same flags, and fails on the
	 * warning {@link #compile(JvmLispCompiler, String)} fails on.
	 * @param compiler the compiler, its flags set
	 * @param source the program text
	 * @return what was compiled
	 */
	public static WasmSourceCompiler.Result compile(WasmSourceCompiler compiler, String source) {
		return UndefinedWarnings.forbid(source, () -> compiler.compile(source, null));
	}

	/**
	 * Compiles a program with a component backend the test has set up, for what only the
	 * backend answers ({@link WasmLispCompiler#componentWit()}), and fails on the warning
	 * {@link #compile(JvmLispCompiler, String)} fails on.
	 * @param compiler the backend
	 * @param source the program text
	 * @return the component
	 */
	public static byte[] compileComponent(WasmLispCompiler compiler, String source) {
		return UndefinedWarnings.forbid(source, () -> CompiledAheadForms.compiling(() -> {
			CompileFrontend.Result frontend = expandWithSystemPath(source, List.of(), true, true);
			return compile(frontend, (program, leaves) -> compiler.compile(program, leaves));
		}));
	}

	/**
	 * Reads and expands a WASM program whose relative paths (a
	 * {@code rontolisp:wit-import}'s {@code .wit}) resolve against a directory on disk,
	 * for whichever of the two core-module backends {@code noGc} names.
	 * @param source the program text
	 * @param baseDir the directory relative paths resolve against
	 * @param noGc {@code --no-gc}
	 * @return the expanded, spliced and pruned top-level forms
	 */
	public static List<LispVal> wasmReactor(String source, String baseDir, boolean noGc) {
		return wasmReactor(source, baseDir, noGc, null);
	}

	/**
	 * Like {@link #wasmReactor(String, String, boolean)}, on a body boundary of its own.
	 * @param source the program text
	 * @param baseDir the directory relative paths resolve against
	 * @param noGc {@code --no-gc}
	 * @param boundary {@code --host-boundary}, or {@code null} for the default
	 * @return the expanded, spliced and pruned top-level forms
	 */
	public static List<LispVal> wasmReactor(String source, String baseDir, boolean noGc,
			am.ik.rontolisp.compiler.@Nullable HostBoundary boundary) {
		return CompileFrontend
			.run(CompileFrontend.Request.builder()
				.source(source)
				.options(CompileFrontend.Options.builder()
					.baseDir(baseDir)
					.wasm(true)
					.noWasi(true)
					.noGc(noGc)
					.hostBoundary(boundary)
					.build())
				.build())
			.program();
	}

	/**
	 * Reads and expands a Common Lisp program as a {@code --no-wasi} reactor whose
	 * sockets are its host's ({@code --host-sockets}).
	 * @param source the program text
	 * @return the expanded, spliced and pruned top-level forms
	 */
	public static List<LispVal> wasmReactorWithHostSockets(String source) {
		return CompileFrontend
			.run(CompileFrontend.Request.builder()
				.source(source)
				.options(CompileFrontend.Options.builder().wasm(true).noWasi(true).hostSockets(true).build())
				.build())
			.program();
	}

	/**
	 * Compiles a source text read from a file as a {@code --no-wasi} reactor at
	 * {@code --optimize=closed}, through the whole front end, the way the CLI does for
	 * that entry file: the extension picks the language, and what it requires is found
	 * beside it. The program runs on one thread, and the features say so. Its start-up is
	 * not run here: the forms are the ones {@code StartupImage} is given.
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @return the expanded, spliced and pruned top-level forms, with their features
	 */
	public static Program closedReactorFile(String source, String entryFile) {
		return closedModuleFile(source, entryFile, true);
	}

	/**
	 * {@link #closedReactorFile} for a {@code --component} of a WASI world.
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @return the expanded, spliced and pruned top-level forms, with their features
	 */
	public static Program closedComponentFile(String source, String entryFile) {
		return closedModuleFile(source, entryFile, false);
	}

	/**
	 * The {@code --no-wasi} module of a program at {@code --optimize=closed} with its
	 * start-up left to the module, whatever the module of its start-up run where the
	 * program is compiled would be: what {@code WasmSourceCompiler#compile} measures that
	 * one against.
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @return the module
	 */
	public static byte[] closedModuleWithItsStartUp(String source, String entryFile) {
		return new WasmSourceCompiler().noWasi(true)
			.optimize(OptimizeLevel.CLOSED)
			.startupImage(StartupImage.Level.OFF)
			.compile(source, entryFile)
			.module();
	}

	/**
	 * Whether, of the two modules {@code WasmSourceCompiler#compile} makes of a program
	 * whose start-up ran where it is compiled, it keeps that start-up's.
	 * @param started the module of the start-up run where the program is compiled
	 * @param left the module the start-up is left to
	 * @return whether the first is kept
	 */
	public static boolean keepsTheStartUpRunHere(byte[] started, byte[] left) {
		return WasmSourceCompiler.keepsStarted(started, left);
	}

	/**
	 * The front end's half of a compile: the program the backend is handed for a source
	 * text read from a file, and what the build says by then.
	 * @param flags the compiler whose flags it is compiled under
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @param said what each line the build says is told
	 * @return the expanded, spliced and pruned top-level forms, with their features
	 */
	public static Program frontEndOf(WasmSourceCompiler flags, String source, String entryFile, Consumer<String> said) {
		try (CompileWarnings.RedirectedOutput output = CompileWarnings.output(said)) {
			CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
				.source(source)
				.entryFile(entryFile)
				.options(flags.frontendOptions(null).build())
				.build());
			return new Program(result.program(), result.features());
		}
	}

	private static Program closedModuleFile(String source, String entryFile, boolean reactor) {
		CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.entryFile(entryFile)
			.options(CompileFrontend.Options.builder()
				.baseDir(java.util.Objects.requireNonNull(Path.of(entryFile).toAbsolutePath().getParent()).toString())
				.wasm(true)
				.noWasi(reactor)
				.component(!reactor)
				.oneThread(true)
				.startupImage(StartupImage.Level.OFF)
				.build())
			.build());
		return new Program(result.program(), result.features());
	}

	/**
	 * Reads and expands a {@code --no-gc --component} program whose relative paths (a
	 * {@code rontolisp:wit-import}'s {@code .wit}) resolve against a directory on disk:
	 * the {@code WASM_NO_GC_COMPONENT} lowering, with WASI kept (a printing program gets
	 * the print micro-adapter, not the {@code --no-wasi} sink).
	 * @param source the program text
	 * @param baseDir the directory relative paths resolve against
	 * @return the expanded, spliced and pruned top-level forms
	 */
	public static List<LispVal> noGcComponent(String source, String baseDir) {
		return CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.options(CompileFrontend.Options.builder().baseDir(baseDir).wasm(true).component(true).noGc(true).build())
			.build()).program();
	}

	/**
	 * Compiles a source text through the WHOLE front end the CLI runs -- the read (with
	 * the target's own feature set), the {@code (load ...)} and ASDF inlining over the
	 * real filesystem, and the pass pipeline -- for a test that hands a library E2E's
	 * exercise to a backend.
	 * @param source the program text
	 * @param systemPath the ASDF system search path ({@code --system-path}): the
	 * directories holding the {@code .asd} files
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program withSystemPath(String source, List<String> systemPath, boolean wasm, boolean component) {
		CompileFrontend.Result result = expandWithSystemPath(source, systemPath, wasm, component);
		return new Program(result.program(), result.features());
	}

	private static CompileFrontend.Result expandWithSystemPath(String source, List<String> systemPath, boolean wasm,
			boolean component) {
		// DistClient.createDefault mirrors the CLI's default (Quicklisp, cached under
		// ~/.rontolisp) and touches neither network nor disk unless the program actually
		// ql:quickloads something -- a vendored system resolves against systemPath.
		return CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.systemPath(systemPath)
			.dists(DistClient.createDefault(List.of()))
			.options(CompileFrontend.Options.builder().wasm(wasm).component(component).build())
			.build());
	}

	/**
	 * Compiles a SCHEME source text through the whole front end, the way the CLI does for
	 * a {@code .scm} entry file: the read goes through the source-language seam, and the
	 * run-time helpers are spliced by the pass pipeline like any other library.
	 * @param source the Scheme program text
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program scheme(String source, boolean wasm, boolean component) {
		return scheme(source, wasm, component, "rontolisp");
	}

	/**
	 * {@link #scheme(String, boolean, boolean)} read against a {@code --scheme-standard}.
	 * @param source the Scheme program text
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @param standard the {@code --scheme-standard} value
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program scheme(String source, boolean wasm, boolean component, String standard) {
		return scheme(source, null, wasm, component, standard);
	}

	/**
	 * {@link #scheme(String, boolean, boolean, String)} read from a file, which what the
	 * program includes and imports is found beside.
	 * @param source the Scheme program text
	 * @param entryFile the path the text was read from, or {@code null}
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @param standard the {@code --scheme-standard} value
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program scheme(String source, @Nullable String entryFile, boolean wasm, boolean component,
			String standard) {
		CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.entryFile(entryFile)
			.sourceLanguage("scheme")
			.standards(SourceStandards.parse(standard))
			// The CLI resolves a relative load/include against the entry file's
			// directory; a test naming an entry file gets the same rule.
			.options(CompileFrontend.Options.builder()
				.wasm(wasm)
				.component(component)
				.baseDir(entryFile == null ? null
						: java.util.Objects
							.requireNonNullElse(Path.of(entryFile).toAbsolutePath().getParent(),
									Path.of(entryFile).toAbsolutePath())
							.toString())
				.build())
			.build());
		return new Program(result.program(), result.features());
	}

	/**
	 * Compiles a CLOJURE source text through the whole front end, the way the CLI does
	 * for a {@code .clj} entry file.
	 * @param source the Clojure program text
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program clojure(String source, boolean wasm, boolean component) {
		return clojure(source, null, wasm, component);
	}

	/**
	 * {@link #clojure(String, boolean, boolean)} read from a file.
	 * @param source the Clojure program text
	 * @param entryFile the path the text was read from, or {@code null}
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program clojure(String source, @Nullable String entryFile, boolean wasm, boolean component) {
		CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.entryFile(entryFile)
			.sourceLanguage("clojure")
			.options(CompileFrontend.Options.builder().wasm(wasm).component(component).build())
			.build());
		return new Program(result.program(), result.features());
	}

	/**
	 * Compiles a STARLARK source text through the whole front end, the way the CLI does
	 * for a {@code .star} entry file.
	 * @param source the Starlark program text
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @param standard the {@code --starlark-standard} value, or {@code null} for the
	 * default
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program starlark(String source, boolean wasm, boolean component, @Nullable String standard) {
		CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.sourceLanguage("starlark")
			.standards(SourceStandards.parse(null, standard))
			.options(CompileFrontend.Options.builder().wasm(wasm).component(component).build())
			.build());
		return new Program(result.program(), result.features());
	}

	/**
	 * Compiles a source text read from a file through the whole front end, the way the
	 * CLI does for that entry file: its extension picks the language, and what it loads
	 * is found beside it, each file in the language its own extension picks.
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @param starlarkStandard the {@code --starlark-standard} value, or {@code null} for
	 * the default
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program file(String source, String entryFile, boolean wasm, boolean component,
			@Nullable String starlarkStandard) {
		return file(source, entryFile, wasm, component, SourceStandards.parse(null, starlarkStandard));
	}

	/**
	 * {@link #file(String, String, boolean, boolean, String)} with the standards the
	 * program's files are read against given whole.
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @param standards what each language is read against
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program file(String source, String entryFile, boolean wasm, boolean component,
			SourceStandards standards) {
		return file(source, entryFile, wasm, component, standards, false);
	}

	/**
	 * {@link #file(String, String, boolean, boolean, SourceStandards)} under
	 * {@code --wasi-logging}.
	 * @param source the program text
	 * @param entryFile the path the text was read from
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @param standards what each language is read against
	 * @param wasiLogging {@code --wasi-logging}
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program file(String source, String entryFile, boolean wasm, boolean component,
			SourceStandards standards, boolean wasiLogging) {
		CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.entryFile(entryFile)
			.standards(standards)
			.options(CompileFrontend.Options.builder()
				.wasm(wasm)
				.component(component)
				.wasiLogging(wasiLogging)
				.baseDir(java.util.Objects.requireNonNull(Path.of(entryFile).toAbsolutePath().getParent()).toString())
				.build())
			.build());
		return new Program(result.program(), result.features());
	}

	/**
	 * Expands forms a test has read and lowered itself -- a front end's read, wrapped by
	 * the test -- through the pass pipeline, as {@code run} expands the forms the read of
	 * a non-Lisp entry file answers.
	 * @param forms the lowered top-level forms
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set of its target
	 */
	public static Program lowered(List<LispVal> forms, boolean wasm, boolean component) {
		Features features = wasm ? Features.WASM : Features.JVM;
		if (wasm && component) {
			features = features.with(List.of(Features.COMPONENT));
		}
		CompileFrontend.Result result = CompileFrontend.expand(new CompileFrontend.Loaded(forms, features),
				CompileFrontend.Options.builder().wasm(wasm).component(component).build());
		return new Program(result.program(), result.features());
	}

	/**
	 * The JVM backend half alone over a program {@link #lowered} expanded.
	 * @param className the class to emit
	 * @param program the expanded program
	 * @return the emitted class
	 */
	public static JvmSourceCompiler.Result jvmClass(String className, Program program) {
		return new JvmSourceCompiler(className).compileProgram(program.forms(), program.features());
	}

	/**
	 * A Clojure entry file through the whole front end the way the CLI compiles it, the
	 * classes its host forms name those of a Java class path: described by reflection
	 * through a loader over it, as on a JVM, or by {@code classFiles}, as a native image
	 * reads them ({@code JavaClassPath.classFiles}).
	 * @param entryFile the program file
	 * @param javaClassPath the program's Java class path ({@code --java-classpath})
	 * @param classFiles the classes to lower against instead of reflecting, or
	 * {@code null}
	 * @return the expanded program and the feature set it was read with
	 * @throws java.io.IOException when the file cannot be read
	 */
	public static Program clojureFile(Path entryFile, List<Path> javaClassPath, @Nullable JavaClassLookup classFiles)
			throws java.io.IOException {
		return clojureFile(entryFile, javaClassPath, classFiles, false, false);
	}

	/**
	 * {@link #clojureFile(Path, List, JavaClassLookup)} for a target.
	 * @param entryFile the program file
	 * @param javaClassPath the program's Java class path ({@code --java-classpath})
	 * @param classFiles the classes to lower against instead of reflecting, or
	 * {@code null}
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set it was read with
	 * @throws java.io.IOException when the file cannot be read
	 */
	public static Program clojureFile(Path entryFile, List<Path> javaClassPath, @Nullable JavaClassLookup classFiles,
			boolean wasm, boolean component) throws java.io.IOException {
		Path file = entryFile.toAbsolutePath();
		String source = java.nio.file.Files.readString(file);
		try (JavaClassPath classPath = JavaClassPath.of(javaClassPath)) {
			CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
				.source(source)
				.entryFile(file.toString())
				.javaClassLoader(classPath.classLoader())
				.javaClassLookup(classFiles)
				.javaClassPath(classPath::add)
				.options(CompileFrontend.Options.builder()
					.wasm(wasm)
					.component(component)
					.baseDir(java.util.Objects.requireNonNull(file.getParent()).toString())
					.build())
				.build());
			return new Program(result.program(), result.features());
		}
	}

	/**
	 * A Common Lisp source text read from a file, through the whole front end the way the
	 * CLI does for a {@code .lisp} entry file: what its {@code (load ...)} forms name is
	 * found beside {@code baseDir}, in whatever language each file's extension picks.
	 * @param source the Common Lisp program text
	 * @param entryFile the path the text was read from
	 * @param baseDir the directory relative loads resolve against
	 * @param wasm whether the target is a {@code .wasm} output
	 * @param component {@code --component}
	 * @return the expanded program and the feature set it was read with
	 */
	public static Program commonLisp(String source, String entryFile, String baseDir, boolean wasm, boolean component) {
		CompileFrontend.Result result = CompileFrontend.run(CompileFrontend.Request.builder()
			.source(source)
			.entryFile(entryFile)
			.options(CompileFrontend.Options.builder().wasm(wasm).component(component).baseDir(baseDir).build())
			.build());
		return new Program(result.program(), result.features());
	}

}
