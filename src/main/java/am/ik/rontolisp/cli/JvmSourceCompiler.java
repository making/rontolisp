package am.ik.rontolisp.cli;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.codegen.jvm.JvmLispCompiler;
import am.ik.rontolisp.compiler.CompileProgress;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.JvmExportDirective;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.eval.CompiledAheadForms;
import am.ik.rontolisp.eval.DistClient;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.reader.Features;
import org.jspecify.annotations.Nullable;

/**
 * Compiles one Lisp source text to JVM bytecode IN PROCESS: the compile path's front end
 * ({@link CompileFrontend}) plus the JVM backend, with nothing of the command line and
 * nothing written to disk.
 * <p>
 * This is the seam an embedder compiles through -- {@code rontolisp-maven-plugin}, whose
 * {@code compile} goal turns {@code src/main/lisp} into classes in
 * {@code target/classes}. Shelling out to the CLI would work, but the front end is where
 * the library splices, the {@code (load ...)} inlining and the tree-shaker live, so a
 * second entry point into it is the only way an embedder gets the same program the CLI
 * gets. The CLI's own {@code -o out.class} / {@code -o out.jar} path shares the backend
 * half through {@link #compileProgram}, so the two cannot drift.
 * <p>
 * Fluent like {@link JvmLispCompiler} itself: every setter is one flag that reaches the
 * JVM backend, and the defaults are the CLI's defaults.
 * <p>
 * A compile runs on a thread of its own with the CLI's stack and the caller waits for it,
 * so a program compiles in an embedder exactly when it compiles on the command line.
 */
public final class JvmSourceCompiler {

	private final String internalClassName;

	private boolean dynamic;

	private OptimizeLevel optimize = OptimizeLevel.DEFAULT;

	private boolean simd;

	private boolean blas;

	private boolean gpu;

	private boolean parallel;

	private boolean noPrune;

	private boolean noMain;

	private boolean servlet;

	private @Nullable String baseDir;

	private List<String> systemPath = List.of();

	private List<String> dists = List.of();

	private List<String> features = List.of();

	private @Nullable String sourceLanguage;

	private SourceStandards standards = SourceStandards.DEFAULT;

	private @Nullable Integer javaRelease;

	private CompileProgress.@Nullable Listener progress;

	private List<java.nio.file.Path> javaClasspath = List.of();

	private boolean warnJavaReflection;

	private boolean javaStatic;

	private boolean warningsAsErrors;

	private long stackBytes = SizedThread.WORKER_STACK_BYTES;

	/**
	 * @param className the class to emit, in either the {@code com.acme.Kernels} or the
	 * {@code com/acme/Kernels} spelling
	 */
	public JvmSourceCompiler(String className) {
		this.internalClassName = className.replace('.', '/');
	}

	/**
	 * @param dynamic {@code --dynamic}: late binding, no static resolution
	 */
	public JvmSourceCompiler dynamic(boolean dynamic) {
		this.dynamic = dynamic;
		return this;
	}

	/**
	 * @param optimize the {@code --optimize} level
	 */
	public JvmSourceCompiler optimize(OptimizeLevel optimize) {
		this.optimize = optimize;
		return this;
	}

	/**
	 * @param simd {@code --simd}: the Vector API kernels
	 */
	public JvmSourceCompiler simd(boolean simd) {
		this.simd = simd;
		return this;
	}

	/**
	 * @param blas {@code --blas}: the native CBLAS kernels
	 */
	public JvmSourceCompiler blas(boolean blas) {
		this.blas = blas;
		return this;
	}

	/**
	 * @param gpu {@code --gpu}: the CUDA / Metal kernels
	 */
	public JvmSourceCompiler gpu(boolean gpu) {
		this.gpu = gpu;
		return this;
	}

	/**
	 * @param parallel {@code --parallel}: split the {@code --simd} kernels across cores
	 */
	public JvmSourceCompiler parallel(boolean parallel) {
		this.parallel = parallel;
		return this;
	}

	/**
	 * @param noPrune {@code --no-prune}: keep every definition, reachable or not
	 */
	public JvmSourceCompiler noPrune(boolean noPrune) {
		this.noPrune = noPrune;
		return this;
	}

	/**
	 * @param noMain {@code --no-main}: library mode, entered through its exports only
	 */
	public JvmSourceCompiler noMain(boolean noMain) {
		this.noMain = noMain;
		return this;
	}

	/**
	 * @param servlet servlet mode ({@code -o app.war}): the source is read with
	 * {@code #+rontolisp-servlet} active, the top level moves into {@code <clinit>}, and
	 * the {@code rontolisp:http-handler} directive registers its handler and returns
	 * instead of binding a port -- the container owns the port
	 */
	public JvmSourceCompiler servlet(boolean servlet) {
		this.servlet = servlet;
		return this;
	}

	/**
	 * @param baseDir the directory a {@code (load "...")} resolves against
	 */
	public JvmSourceCompiler baseDir(@Nullable String baseDir) {
		this.baseDir = baseDir;
		return this;
	}

	/**
	 * @param systemPath the ASDF system search path ({@code --system-path})
	 */
	public JvmSourceCompiler systemPath(List<String> systemPath) {
		this.systemPath = List.copyOf(systemPath);
		return this;
	}

	/**
	 * @param dists the Quicklisp-format distributions ({@code --dist})
	 */
	public JvmSourceCompiler dists(List<String> dists) {
		this.dists = List.copyOf(dists);
		return this;
	}

	/**
	 * @param features read-time features the caller declares on top of the JVM target's
	 * own set ({@code --feature}), for a portable library whose {@code #+} chain names no
	 * rontolisp feature
	 */
	public JvmSourceCompiler features(List<String> features) {
		this.features = List.copyOf(features);
		return this;
	}

	/**
	 * @param sourceLanguage the entry source's language ({@code --source-language}),
	 * overriding the pick from the entry file's extension, or {@code null} for the
	 * default
	 */
	public JvmSourceCompiler sourceLanguage(@Nullable String sourceLanguage) {
		if (sourceLanguage != null) {
			SourceLanguage.parse(sourceLanguage);
		}
		this.sourceLanguage = sourceLanguage;
		return this;
	}

	/**
	 * @param schemeStandard the standard every Scheme file of the program is read against
	 * ({@code --scheme-standard}: {@code rontolisp} or {@code r7rs}), or {@code null} for
	 * the default
	 */
	public JvmSourceCompiler schemeStandard(@Nullable String schemeStandard) {
		this.standards = kept(SourceStandards.parse(schemeStandard, this.standards.starlark().optionName()));
		return this;
	}

	/**
	 * @param roots the source path of a program in the Java subset: the directories and
	 * jars its libraries are read from as source and compiled with it
	 * ({@code --java-source-path})
	 */
	public JvmSourceCompiler javaSourcePath(List<String> roots) {
		this.standards = this.standards.withJavaSourcePath(roots);
		return this;
	}

	/**
	 * @param repository the shared repository of reachability metadata the libraries of a
	 * program in the Java subset are looked up in, a directory or a zip of its layout
	 * ({@code --java-metadata-repository}), or {@code null} for none
	 * @param dependencies the Maven coordinates ({@code group:artifact:version}) of the
	 * libraries on the source path it is asked for
	 */
	public JvmSourceCompiler javaMetadataRepository(@Nullable String repository, List<String> dependencies) {
		this.standards = this.standards.withJavaMetadataRepository(repository, dependencies);
		return this;
	}

	/**
	 * @param target what the run of a Java file's tests is said to be of where it finds
	 * no test: the program compiled is then the run of the tests the file's classes
	 * declare, as {@code rontolisp test FILE.java} runs them
	 */
	public JvmSourceCompiler javaTests(String target) {
		return javaTests(target, List.of());
	}

	/**
	 * @param target what the run of the tests of several Java files is said to be of
	 * where it finds no test
	 * @param files the further files, of the source tree of the file compiled, whose
	 * classes' tests run after its own, in order: the program compiled is the run of the
	 * tests of them all, as {@code rontolisp test A.java B.java} runs them
	 */
	public JvmSourceCompiler javaTests(String target, List<String> files) {
		this.standards = this.standards.withJavaTests(target, files);
		return this;
	}

	/**
	 * @param own whether a Java program's AssertJ is its own, read from the source path
	 * as any library ({@code rontolisp test --assertj-from-source-path})
	 */
	public JvmSourceCompiler javaOwnAssertj(boolean own) {
		this.standards = this.standards.withJavaOwnAssertj(own);
		return this;
	}

	/**
	 * @param parameters whether a Java program's classes, and its libraries' read as
	 * source, keep their parameters' names as javac's {@code -parameters} keeps them
	 * ({@code --java-parameters})
	 */
	public JvmSourceCompiler javaParameters(boolean parameters) {
		this.standards = this.standards.withJavaParameters(parameters);
		return this;
	}

	/**
	 * @param report whether a Java program reports each reflection question it asks of a
	 * class whose members it does not keep ({@code --java-reflection-report})
	 */
	public JvmSourceCompiler javaReflectionReport(boolean report) {
		this.standards = this.standards.withJavaReflectionReport(report);
		return this;
	}

	/** Standards parsed again, with what the Java settings said before. */
	private SourceStandards kept(SourceStandards parsed) {
		SourceStandards kept = parsed.withJavaSourcePath(this.standards.javaSourcePath())
			.withJavaMetadataRepository(this.standards.javaMetadataRepository(), this.standards.javaDependencies())
			.withJavaOwnAssertj(this.standards.javaOwnAssertj())
			.withJavaParameters(this.standards.javaParameters())
			.withJavaReflectionReport(this.standards.javaReflectionReport());
		String tests = this.standards.javaTests();
		return tests == null ? kept : kept.withJavaTests(tests, this.standards.javaTestFiles());
	}

	/**
	 * @param starlarkStandard what every Starlark file of the program is read against
	 * ({@code --starlark-standard}: {@code rontolisp} or {@code spec}), or {@code null}
	 * for the default
	 */
	public JvmSourceCompiler starlarkStandard(@Nullable String starlarkStandard) {
		this.standards = kept(SourceStandards.parse(this.standards.scheme().optionName(), starlarkStandard));
		return this;
	}

	/**
	 * @param javaRelease {@code --java-release}: the Java release {@code java:} sites
	 * resolve against, or {@code null} for the newest the JDK holds
	 */
	public JvmSourceCompiler javaRelease(@Nullable Integer javaRelease) {
		this.javaRelease = javaRelease;
		return this;
	}

	/**
	 * @param javaClasspath {@code --java-classpath}: the directories and archives
	 * {@code java:} sites resolve against after the JDK
	 */
	public JvmSourceCompiler javaClasspath(List<java.nio.file.Path> javaClasspath) {
		this.javaClasspath = List.copyOf(javaClasspath);
		return this;
	}

	/**
	 * @param warnJavaReflection {@code --warn-java-reflection}: report each {@code java:}
	 * site left to run-time reflection
	 */
	public JvmSourceCompiler warnJavaReflection(boolean warnJavaReflection) {
		this.warnJavaReflection = warnJavaReflection;
		return this;
	}

	/**
	 * @param javaStatic {@code --java-static}: a {@code java:} site that needs the
	 * reflective bridge is a compile error, so the class carries no reflection
	 */
	public JvmSourceCompiler javaStatic(boolean javaStatic) {
		this.javaStatic = javaStatic;
		return this;
	}

	/**
	 * @param warningsAsErrors {@code --warnings-as-errors}: a compile that warns about
	 * the program's own source fails with a {@link WarningsAsErrorsException} once every
	 * warning is printed, instead of answering a class
	 */
	public JvmSourceCompiler warningsAsErrors(boolean warningsAsErrors) {
		this.warningsAsErrors = warningsAsErrors;
		return this;
	}

	/**
	 * @param progress who is told which stage a compile is in ({@code --progress});
	 * nobody by default
	 */
	public JvmSourceCompiler progress(CompileProgress.Listener progress) {
		this.progress = progress;
		return this;
	}

	/**
	 * @param stackBytes the stack of the thread {@link #compileProgram} is called on, for
	 * a second compile beside it (the {@code --stack} the command line's thread has)
	 */
	JvmSourceCompiler stackBytes(long stackBytes) {
		this.stackBytes = stackBytes;
		return this;
	}

	/**
	 * Compiles a source text.
	 * <p>
	 * A failure carries the frontend's {@code file:line:column:} prefix, exactly as the
	 * command line reports it, so a build tool can hand the diagnostic straight to an
	 * IDE.
	 * @param source the program text
	 * @param entryFile the path the text was read from, for diagnostics and for
	 * {@code (load ...)} provenance
	 * @return the emitted class and the runtime classes that travel with it
	 */
	public Result compile(String source, @Nullable String entryFile) {
		return run(source, entryFile, false).orElseThrow();
	}

	/**
	 * Compiles a source text only if the program it expands to declares at least one
	 * {@code rontolisp:jvm-export}, and answers empty otherwise.
	 * <p>
	 * This is what a SOURCE SET compiles through: a directory of Lisp is ordinary Lisp,
	 * of which only the files that declare an export have a Java caller at all. The
	 * question is asked of the EXPANDED program rather than of the text, so an export a
	 * {@code (load ...)}ed file or a user macro contributes counts -- it is the same list
	 * the backend collects its directives from.
	 * @param source the program text
	 * @param entryFile the path the text was read from, for diagnostics and for
	 * {@code (load ...)} provenance
	 * @return the emitted class, or empty when the program exports nothing
	 */
	public Optional<Result> compileIfExported(String source, @Nullable String entryFile) {
		return run(source, entryFile, true);
	}

	private Optional<Result> run(String source, @Nullable String entryFile, boolean onlyIfExported) {
		// On a thread of the CLI's stack, not the caller's: an embedder compiles on
		// whatever thread it has -- 1 MiB for Maven's main thread on linux-x64 -- and the
		// program's nesting must meet the ceiling the command line gives it
		// (.kb/interpreter-stack.md).
		return SizedThread.call("rontolisp-compile", SizedThread.WORKER_STACK_BYTES, () -> {
			try (CompileProgress.Scope told = this.progress == null ? null : CompileProgress.listen(this.progress)) {
				return compileRecording(source, entryFile, onlyIfExported);
			}
		});
	}

	private Optional<Result> compileRecording(String source, @Nullable String entryFile, boolean onlyIfExported) {
		DistClient dists = DistClient.createDefault(this.dists);
		return CompileDiagnostics.recording(dists, () -> {
			// The lowering sees the class path the backend resolves against, and the jars
			// a Clojure program's dependencies bring join both.
			try (JavaClassPath classPath = JavaClassPath.of(this.javaClasspath)) {
				// A compile failing on a literal form compiled ahead runs again with it
				// left to the compiled eval (CompiledAheadForms).
				Optional<Result> compiled = CompiledAheadForms.compiling(() -> {
					CompileFrontend.Result frontend = CompileFrontend.run(CompileFrontend.Request.builder()
						.source(source)
						.entryFile(entryFile)
						.sourceLanguage(this.sourceLanguage)
						.standards(this.standards)
						.systemPath(this.systemPath)
						.dists(dists)
						.declaredFeatures(this.features)
						.javaClassLoader(classPath.classLoader())
						.javaClassLookup(classPath.classFiles())
						.javaClassPath(classPath::add)
						.options(CompileFrontend.Options.builder()
							.baseDir(this.baseDir)
							.servlet(this.servlet)
							.dynamic(this.dynamic)
							.noPrune(this.noPrune)
							.build())
						.build());
					if (onlyIfExported && frontend.program().stream().noneMatch(JvmExportDirective::isExportForm)) {
						return Optional.empty();
					}
					return Optional.of(compileProgram(frontend, classPath.entries()));
				});
				CompileDiagnostics.failOnWarnings(this.warningsAsErrors);
				return compiled;
			}
		});
	}

	/**
	 * The backend half alone, for a caller that has already run the front end -- which
	 * the CLI has, because its front end is shared with the WASM backends.
	 * @param program the expanded program
	 * @param features the feature set it was read with
	 * @return the emitted class and the runtime classes that travel with it
	 */
	Result compileProgram(List<LispVal> program, Features features) {
		return compileProgram(program, features, Set.of(), this.javaClasspath, null, null, null);
	}

	/**
	 * The backend half alone over what the front end answered.
	 * @param frontend the expanded program and what a backend needs to know about it
	 * @return the emitted class and the runtime classes that travel with it
	 */
	Result compileProgram(CompileFrontend.Result frontend) {
		return compileProgram(frontend, this.javaClasspath);
	}

	private Result compileProgram(CompileFrontend.Result frontend, List<java.nio.file.Path> javaClasspath) {
		List<LispVal> whole = frontend.whole();
		return whole == null ? compileProgram(frontend, frontend.program(), javaClasspath) : CheckedCompile.of(
				() -> compileProgram(frontend, frontend.program(), javaClasspath),
				() -> backend(frontend.features(), frontend.writtenInternals(), javaClasspath, frontend.runTimeImage(),
						frontend.pathMayTakeStream(), frontend.leavesClUser())
					.checks(true)
					.build()
					.compile(TlsPemInliner.inline(whole, this.baseDir)),
				this.stackBytes);
	}

	private Result compileProgram(CompileFrontend.Result frontend, List<LispVal> program,
			List<java.nio.file.Path> javaClasspath) {
		return compileProgram(program, frontend.features(), frontend.writtenInternals(), javaClasspath,
				frontend.runTimeImage(), frontend.pathMayTakeStream(), frontend.leavesClUser());
	}

	private Result compileProgram(List<LispVal> program, Features features, Set<String> writtenInternals,
			List<java.nio.file.Path> javaClasspath, @Nullable String runTimeImage,
			@Nullable Boolean sourcePathMayTakeStream, @Nullable Boolean leavesClUser) {
		CompileProgress.stage("generating JVM bytecode");
		JvmLispCompiler compiler = backend(features, writtenInternals, javaClasspath, runTimeImage,
				sourcePathMayTakeStream, leavesClUser)
			.build();
		// The JVM backend cannot parse PEM in hand-assembled bytecode, so rewrite
		// rontolisp:tls-listen-pem to embed the compile-time-parsed PKCS12 keystore
		// (WASM keeps tls-listen-pem, which its compiler rejects outright).
		byte[] bytes = compiler.compile(TlsPemInliner.inline(program, this.baseDir));
		// A :float-vector / :float-matrix export hands out a handle class; it travels
		// beside the program's own class so the artifact still has no dependency
		// (.kb/jvm-export.md).
		if (runTimeImage == null) {
			return new Result(this.internalClassName, bytes, compiler.runtimeClassFiles());
		}
		// A class that lowers its program as it runs calls the compiler it carries
		// (JvmRunTimeLowering): the build's own classes and resources travel with it.
		Map<String, byte[]> carried = RunTimeCompilerFiles.read();
		if (carried.isEmpty()) {
			CompileWarnings.note("warning: this compiler has no class files to carry: the class lowers its "
					+ "program as it runs (eval, a computed resolve or require ...) only with the rontolisp jar "
					+ "on its class path");
		}
		Map<String, byte[]> files = new java.util.HashMap<>(carried);
		files.putAll(compiler.runtimeClassFiles());
		return new Result(this.internalClassName, bytes, Map.copyOf(files));
	}

	/** The backend under these flags. */
	private JvmLispCompiler.Builder backend(Features features, Set<String> writtenInternals,
			List<java.nio.file.Path> javaClasspath, @Nullable String runTimeImage,
			@Nullable Boolean sourcePathMayTakeStream, @Nullable Boolean leavesClUser) {
		return JvmLispCompiler.builder()
			.className(this.internalClassName)
			.dynamic(this.dynamic)
			.optimize(this.optimize)
			.simd(this.simd)
			.blas(this.blas)
			.gpu(this.gpu)
			.parallel(this.parallel)
			.noMain(this.noMain)
			.servlet(this.servlet)
			.runtimeFeatures(features.names())
			.writtenInternals(writtenInternals)
			.javaRelease(this.javaRelease)
			.javaClasspath(javaClasspath)
			.warnJavaReflection(this.warnJavaReflection)
			.javaStatic(this.javaStatic)
			.runTimeImage(runTimeImage)
			.sourcePathMayTakeStream(sourcePathMayTakeStream)
			.leavesClUser(leavesClUser);
	}

	/**
	 * A compiled class.
	 *
	 * @param internalClassName the emitted class's internal (slash-separated) name
	 * @param classBytes the class file
	 * @param runtimeClasses the files that must travel beside it, keyed by their path
	 * within an output tree ({@link JvmLispCompiler#runtimeClassFiles()}): a split
	 * program's {@code $PartN} classes, the runtime classes it reaches, and for a class
	 * that lowers its program as it runs the compiler it carries
	 */
	public record Result(String internalClassName, byte[] classBytes, Map<String, byte[]> runtimeClasses) {

		/**
		 * @return the emitted class's binary ({@code com.acme.Kernels}) name
		 */
		public String className() {
			return this.internalClassName.replace('/', '.');
		}

	}

}
