package am.ik.rontolisp.e2e;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.RontoLispCli;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.testsupport.CliStack;
import am.ik.rontolisp.testsupport.NativeBinary;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/**
 * The native binary lowers a Clojure program to the IR this JVM's front end lowers it to.
 * A Clojure host form means what the Java class it names says -- a static method or a
 * field, a throwable constructed as an exception or left to {@code java:new}, the methods
 * a Java face implements -- so the lowering asks the class, and a native image holds only
 * the classes and the reflection its build registered: it reads the JDK's class files and
 * the program's class path instead ({@code .kb/clojure-frontend.md}, "Host classes"). A
 * divergence is a program the binary compiles differently from the jar, which the
 * examples' output checks see only where the output differs -- the 2026-10-12 one left
 * {@code (Exception. "outer" cause)} to {@code java:new}, undefined on wasm.
 * <p>
 * Each program of {@link ClojureLoweringCorpus} is dumped with {@code --dump-ir} by the
 * binary and by this JVM's {@link RontoLispCli}; the binary finds the JDK this JVM runs
 * on ({@code JAVA_HOME} or the {@code java} on {@code PATH}). The corpus program whose
 * host forms name only the JDK classes the image registers is dumped a second time with
 * the binary seeing no JDK, when it lowers from its own reflection and warns it found
 * none.
 * <p>
 * Runs only when {@code -Drontolisp.binary=<path>} points at a built native binary.
 */
class ClojureNativeLoweringE2eTest {

	private static final Path PROJECT_DIR = Path.of("").toAbsolutePath();

	private static final long TIMEOUT_SECONDS = 300;

	private static final Pattern EXPANDER_NAME = Pattern.compile("(__[a-z]+)[0-9]+");

	@TempDir
	static Path workDir;

	@TestFactory
	Stream<DynamicTest> theBinaryLowersEveryProgramAsTheJvmDoes() throws Exception {
		String binary = System.getProperty("rontolisp.binary");
		assumeTrue(binary != null, "rontolisp.binary not set; skipping native-binary E2E");
		Path bin = Path.of(binary).toAbsolutePath();
		assumeTrue(Files.isExecutable(bin), () -> "not an executable binary: " + bin);
		List<DynamicTest> tests = new ArrayList<>();
		for (ClojureLoweringCorpus.Program program : ClojureLoweringCorpus.programs(workDir)) {
			tests.add(dynamicTest(program.name(), () -> {
				List<String> jvm = renumbered(dumpOnThisJvm(program));
				List<String> image = renumbered(dumpWithBinary(bin, program));
				assertThat(jvm).as("%s: the JVM's dump", program.name()).isNotEmpty();
				int differs = firstDifference(jvm, image);
				assertThat(differs)
					.as("%s: the binary's IR differs from the JVM's at form %d%n  jvm:    %s%n  binary: %s",
							program.name(), differs, excerpt(jvm, differs), excerpt(image, differs))
					.isEqualTo(-1);
			}));
		}
		return tests.stream();
	}

	private static String dumpOnThisJvm(ClojureLoweringCorpus.Program program) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		RontoLispCli cli = new RontoLispCli(new ByteArrayInputStream(new byte[0]), new PrintStream(out, true));
		cli.run(arguments(program).toArray(String[]::new));
		return out.toString(StandardCharsets.UTF_8);
	}

	/**
	 * The corpus program whose host forms name only the registered JDK classes, dumped by
	 * the binary seeing no JDK: with neither {@code JAVA_HOME} nor a {@code java} on
	 * {@code PATH} holding a {@code lib/ct.sym} (a native image's own {@code java.home}
	 * holds none), the binary lowers from its image's reflection, as the jar does from
	 * the JDK's classes, and warns it found no JDK.
	 */
	@TestFactory
	Stream<DynamicTest> theBinaryWithoutAJdkLowersRegisteredHostFormsAsTheJvmDoes() throws Exception {
		String binary = System.getProperty("rontolisp.binary");
		assumeTrue(binary != null, "rontolisp.binary not set; skipping native-binary E2E");
		Path bin = Path.of(binary).toAbsolutePath();
		assumeTrue(Files.isExecutable(bin), () -> "not an executable binary: " + bin);
		List<DynamicTest> tests = new ArrayList<>();
		for (ClojureLoweringCorpus.Program program : ClojureLoweringCorpus.programs(workDir)) {
			if (!program.name().equals(ClojureLoweringCorpus.NO_JDK_PROGRAM)) {
				continue;
			}
			tests.add(dynamicTest(program.name() + " (no JDK)", () -> {
				List<String> jvm = renumbered(dumpOnThisJvm(program));
				NoJdkDump image = dumpWithBinaryWithoutJdk(bin, program);
				assertThat(image.errors()).as("%s: the binary warned it found no JDK", program.name())
					.contains("no JDK found");
				List<String> lines = renumbered(image.output());
				assertThat(jvm).as("%s: the JVM's dump", program.name()).isNotEmpty();
				int differs = firstDifference(jvm, lines);
				assertThat(differs)
					.as("%s: the binary's IR differs from the JVM's at form %d%n  jvm:    %s%n  binary: %s",
							program.name(), differs, excerpt(jvm, differs), excerpt(lines, differs))
					.isEqualTo(-1);
			}));
		}
		assertThat(tests).as("the " + ClojureLoweringCorpus.NO_JDK_PROGRAM + " program").isNotEmpty();
		return tests.stream();
	}

	/**
	 * The binary's interpreter prints what the other legs print for the corpus of
	 * {@code clojure-spec.yaml}, but for the cases whose {@code skip:} says what an image
	 * cannot do ({@code native}).
	 */
	@TestFactory
	Stream<DynamicNode> theBinaryInterpretsTheSpec() throws Exception {
		String binary = System.getProperty("rontolisp.binary");
		assumeTrue(binary != null, "rontolisp.binary not set; skipping native-binary E2E");
		Path bin = Path.of(binary).toAbsolutePath();
		assumeTrue(Files.isExecutable(bin), () -> "not an executable binary: " + bin);
		List<ClojureSpecE2eTest.Case> cases = ClojureSpecE2eTest.loadSpec().onNativeInterpreter();
		Path file = workDir.resolve("spec-native.clj");
		Files.writeString(file, ClojureSpecE2eTest.Spec.program(cases));
		return Stream.of(ClojureSpecE2eTest.backend("NATIVE", cases, () -> runWithBinary(bin, file), List.of()));
	}

	/**
	 * The binary's interpreter answers a Clojure program's host class walk as this JVM's
	 * interpreter does. The image defines no class while it runs, so the class value of a
	 * {@code clojure.lang} class, a type or a function is a designator there beside the
	 * host's class objects: {@code isa?}, {@code parents}, {@code ancestors},
	 * {@code class?} and {@code str} read both (2026-11-27: the walk stopped on
	 * {@code Class.isAssignableFrom}). A class the host has is its Class whatever answers
	 * it -- a literal, {@code class}, {@code Class/forName} -- so it keys a map and a set
	 * (2027-01-02: a literal's key missed the designator {@code class} answered, and the
	 * lookup took its default).
	 * <p>
	 * A host class a program makes, calls or reads there answers as the JVM's: the image
	 * registers the constructors, the members and the fields of the types a program names
	 * ({@code ClojureInteropLowering.HOST_CALLABLE_CLASSES}), so a map takes an entry, a
	 * static call parses, a caught exception prints its message, and a class value's
	 * readers answer (2026-11-28: each of those stopped the run). An object of a class
	 * the image holds no member of -- an iterator, an entry, what {@code Collections}
	 * wraps, an enum constant -- answers by the declaration its member implements.
	 */
	@Test
	void theBinaryWalksAHostClassAsTheJvmInterpreterDoes() throws Exception {
		String binary = System.getProperty("rontolisp.binary");
		assumeTrue(binary != null, "rontolisp.binary not set; skipping native-binary E2E");
		Path bin = Path.of(binary).toAbsolutePath();
		assumeTrue(Files.isExecutable(bin), () -> "not an executable binary: " + bin);
		String program = """
				(def s String)
				(println (.getName String) (isa? (class "a") CharSequence))
				(println (isa? s CharSequence) (isa? s java.lang.Object))
				(println (sort (map str (parents s))))
				(println (sort (map str (ancestors s))))
				(defn f [x] x)
				(println (isa? (class f) clojure.lang.IFn))
				(println (sort (map str (parents (class f)))))
				(println (instance? String "a") (class? String) (.getSimpleName String) (str String))
				(def c (class 1))
				(println (.isAssignableFrom Number c) (.isAssignableFrom c Number))
				(println (.isInstance c 1) (.isInstance c "a"))
				(println (= c (Class/forName "java.lang.Long")) (= String (class "")))
				(def m (java.util.HashMap.))
				(.put m 1 2)
				(println (.get m 1) (.size m))
				(def l (java.util.ArrayList.))
				(.add l 1)
				(println (.size l) (.get (java.util.IdentityHashMap. 16) 1))
				(println (try (java.lang.Integer/parseInt "x") (catch Exception e (ex-message e))))
				(println (try (throw (java.lang.Exception. "boom")) (catch Exception e (str e))))
				(println (.isEnum String) (.isInterface String) (.isAnnotation String))
				(println (.getComponentType (class (byte-array 1))) (.asSubclass Integer Number))
				(def keyed {String :string java.util.regex.Pattern :pattern java.util.Date :date java.io.File :file
				            clojure.lang.Keyword :keyword})
				(println (map (fn [x] (get keyed (type x) :miss)) ["a" #"x" (java.util.Date.) (java.io.File. "x") :k 1]))
				(println (map #{java.util.regex.Pattern Long} (map class [#"x" 1 "a"])) (get {(class "a") 1} String))
				(println (identical? String (class "a")) (= (hash String) (hash (class "a"))))
				(println (count (distinct [String (class "a") (Class/forName "java.lang.String")])) (group-by class [1 "a" 2]))
				(defmulti by-class class)
				(defmethod by-class String [_] :s)
				(println (by-class "a") (some? (get (methods by-class) (class "a"))) (case (.getName (class 1)) "java.lang.Long" :l))
				(println (sort (map str (supers (class "a")))) (bases java.util.ArrayList))
				(println (.isArray (class (byte-array 1))) (.getModifiers String) (.getCanonicalName String))
				(def it (.iterator (java.util.ArrayList. [1 1.50M])))
				(println (.hasNext it) (.next it) (.next it) (.hasNext it))
				(doseq [e (.entrySet (java.util.TreeMap. {1 2 3 4}))] (println (.getKey e) (.getValue e)))
				(def sm (java.util.Collections/synchronizedMap (java.util.HashMap.)))
				(.put sm 1 2)
				(println (.get sm 1) (.size sm) (.equals (java.util.Collections/emptyList) (java.util.ArrayList.)))
				(prn (.subList (java.util.ArrayList. [1 2 3]) 0 2) (.keySet sm) (java.util.List/of 1 2) (map inc (.values sm)))
				(println (try (Character/isWhitespace "x") (catch IllegalArgumentException e (ex-message e))))
				(println (str java.util.concurrent.TimeUnit/SECONDS) (.name java.util.concurrent.TimeUnit/SECONDS))
				(println (try (java.util.Objects/requireNonNull nil "none") (catch NullPointerException e (.getMessage e))))
				(println (= (System/getenv "PATH") (get (System/getenv) "PATH")) (java.math.BigInteger. "12"))
				(doseq [s ["https://u@h:8443/a/b?q=1#f" "http://h/" "jar:file:/x.jar!/a.txt"]]
				  (let [u (java.net.URL. s)]
				    (println (.getProtocol u) (.getHost u) (.getPort u) (.getPath u) (.getQuery u) (.getRef u) (str u))))
				""";
		Path file = workDir.resolve("host-class-walk.clj");
		Files.writeString(file, program);
		assertThat(runWithBinary(bin, file)).as("the binary's answer to a host class walk")
			.isEqualTo(interpretOnThisJvm(program));
	}

	/**
	 * What the image cannot do is a refusal the program catches, naming what runs it: a
	 * member, a field or a class its build registered nothing for, a class made while the
	 * program runs -- a proxy's, the one of a fn taken as an interface -- and a library
	 * that needs one as it lowers, {@code clojure.core.async} over a stand-in for what
	 * its {@code go} expands through. The image itself throws an Error there, which ended
	 * the process past every handler.
	 */
	@Test
	void whatTheImageCannotDoIsARefusalTheProgramCatches() throws Exception {
		String binary = System.getProperty("rontolisp.binary");
		assumeTrue(binary != null, "rontolisp.binary not set; skipping native-binary E2E");
		Path bin = Path.of(binary).toAbsolutePath();
		assumeTrue(Files.isExecutable(bin), () -> "not an executable binary: " + bin);
		Path project = Files.createDirectories(workDir.resolve("host-refusals"));
		Files.writeString(project.resolve("deps.edn"), "{}\n");
		Path libraries = Files.createDirectories(project.resolve("src/clojure/tools/analyzer"));
		Files.writeString(libraries.resolve("jvm.clj"), "(ns clojure.tools.analyzer.jvm)\n");
		libraries = Files.createDirectories(project.resolve("src/clojure/core"));
		Files.writeString(libraries.resolve("async.clj"),
				"(ns clojure.core.async (:require [clojure.tools.analyzer.jvm :as ana]))\n");
		Path file = project.resolve("main.clj");
		Files.writeString(file, """
				(require '[clojure.reflect :as reflect])
				(defmacro refusal [form]
				  `(println (try ~form (catch Exception e# (str (.getName (class e#)) ": " (ex-message e#))))))
				(refusal (reflect/reflect String))
				(refusal (.isRecord String))
				(refusal (.get (proxy [java.util.function.Supplier] [] (get [] 1))))
				(refusal (.lastModified (proxy [java.io.File] ["x"] (lastModified [] 1))))
				(refusal (.get (proxy [ThreadLocal] [] (initialValue [] 1))))
				(refusal (.forEach (java.util.ArrayList. [1]) (fn [x] (println x))))
				(refusal (java.util.concurrent.locks.ReentrantLock.))
				(refusal (ThreadLocal.))
				(refusal Void/TYPE)
				(refusal (require 'clojure.core.async))
				(refusal (.get (java.util.ArrayList. [1]) 0))
				""");
		String jar = ": java -jar rontolisp-exec.jar runs this";
		String unsupported = "java.lang.UnsupportedOperationException: ";
		String held = " (the native binary holds only the Java classes and members it was built with; "
				+ "java -jar rontolisp-exec.jar has them all)";
		String made = " is a class defined while the program runs, which the native binary cannot do" + jar;
		assertThat(runWithBinary(bin, file).lines()).containsExactly(unsupported
				+ "calling java.lang.Class.getDeclaredFields takes reflection the native binary was not built with"
				+ jar,
				unsupported + "calling java.lang.Class.isRecord takes reflection the native binary was not built with"
						+ jar,
				unsupported + "a proxy of java.util.function.Supplier" + made,
				unsupported + "a subclass of java.io.File" + made,
				unsupported + "a subclass of java.lang.ThreadLocal" + made,
				unsupported + "a proxy of java.util.function.Consumer" + made,
				"java.lang.RuntimeException: No such class: java.util.concurrent.locks.ReentrantLock" + held,
				"java.lang.IllegalArgumentException: No matching ctor found for class java.lang.ThreadLocal" + held,
				"java.lang.NoSuchFieldException: TYPE" + held,
				unsupported + "clojure.core.async needs java -jar rontolisp-exec.jar, not the native binary: it "
						+ "requires clojure.tools.analyzer.jvm, which loads and defines Java classes while the "
						+ "program lowers",
				"1");
	}

	private static String interpretOnThisJvm(String program) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		CliStack.call("clojure-native", () -> {
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true, StandardCharsets.UTF_8));
			for (LispVal form : evaluator
				.clojureProgram(SourceLanguage.CLOJURE.read(program, Features.INTERPRETER, "host-class-walk.clj"))) {
				evaluator.eval(form);
			}
			return null;
		});
		return out.toString(StandardCharsets.UTF_8);
	}

	private static String runWithBinary(Path bin, Path file) throws IOException, InterruptedException {
		List<String> command = new ArrayList<>(NativeBinary.command(bin));
		command.add(file.toString());
		Process process = new ProcessBuilder(command).directory(PROJECT_DIR.toFile()).start();
		process.getOutputStream().close();
		byte[] out = process.getInputStream().readAllBytes();
		assertThat(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("the binary's run finished").isTrue();
		assertThat(process.exitValue()).as("the binary's run exited").isZero();
		return new String(out, StandardCharsets.UTF_8);
	}

	/** A dump by the binary seeing no JDK: its standard output and error. */
	private record NoJdkDump(String output, String errors) {
	}

	private static NoJdkDump dumpWithBinaryWithoutJdk(Path bin, ClojureLoweringCorpus.Program program)
			throws IOException, InterruptedException {
		List<String> command = new ArrayList<>();
		command.addAll(NativeBinary.command(bin));
		command.addAll(arguments(program));
		Path errors = Files.createTempFile(workDir, "dump-", ".err");
		ProcessBuilder builder = new ProcessBuilder(command).directory(PROJECT_DIR.toFile())
			.redirectError(errors.toFile());
		// The binary finds its JDK through java.home (none in an image), JAVA_HOME and
		// the java on PATH: unset the first a process controls and keep the second free
		// of any java, so no lib/ct.sym is found.
		builder.environment().remove("JAVA_HOME");
		builder.environment().put("PATH", jdkFreePath(builder.environment().get("PATH")));
		Process process = builder.start();
		process.getOutputStream().close();
		byte[] out = process.getInputStream().readAllBytes();
		assertThat(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS))
			.as("%s: the binary's dump finished", program.name())
			.isTrue();
		String reported = Files.readString(errors);
		assertThat(process.exitValue()).as("%s: the binary's dump exited%n%s", program.name(), reported).isZero();
		return new NoJdkDump(new String(out, StandardCharsets.UTF_8), reported);
	}

	/** A {@code PATH} value with no directory holding a {@code java} executable. */
	private static String jdkFreePath(@Nullable String path) {
		if (path == null || path.isEmpty()) {
			return "";
		}
		StringJoiner kept = new StringJoiner(File.pathSeparator);
		for (String dir : path.split(File.pathSeparator)) {
			if (!dir.isEmpty() && !Files.isRegularFile(Path.of(dir, "java"))) {
				kept.add(dir);
			}
		}
		return kept.toString();
	}

	private static String dumpWithBinary(Path bin, ClojureLoweringCorpus.Program program)
			throws IOException, InterruptedException {
		List<String> command = new ArrayList<>();
		command.addAll(NativeBinary.command(bin));
		command.addAll(arguments(program));
		Path errors = Files.createTempFile(workDir, "dump-", ".err");
		Process process = new ProcessBuilder(command).directory(PROJECT_DIR.toFile())
			.redirectError(errors.toFile())
			.start();
		process.getOutputStream().close();
		byte[] out = process.getInputStream().readAllBytes();
		assertThat(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS))
			.as("%s: the binary's dump finished", program.name())
			.isTrue();
		assertThat(process.exitValue()).as("%s: the binary's dump exited%n%s", program.name(), Files.readString(errors))
			.isZero();
		return new String(out, StandardCharsets.UTF_8);
	}

	private static List<String> arguments(ClojureLoweringCorpus.Program program) {
		List<String> arguments = new ArrayList<>();
		arguments.add(program.file().toString());
		for (Path entry : program.javaClassPath()) {
			arguments.add("--java-classpath");
			arguments.add(entry.toString());
		}
		arguments.add("--dump-ir");
		return arguments;
	}

	/**
	 * A dump's lines, the names the macro expander numbers ({@code __mv12_0}) numbered in
	 * the order they appear: the expander counts for its whole process, and this one may
	 * have compiled other tests' programs first.
	 */
	private static List<String> renumbered(String dump) {
		Map<String, Integer> numbers = new HashMap<>();
		return dump.lines()
			.map(line -> EXPANDER_NAME.matcher(line)
				.replaceAll(name -> name.group(1) + numbers.computeIfAbsent(name.group(), key -> numbers.size())))
			.toList();
	}

	/** The index of the first line the two dumps differ at, or -1 when they are equal. */
	private static int firstDifference(List<String> a, List<String> b) {
		int common = Math.min(a.size(), b.size());
		for (int i = 0; i < common; i++) {
			if (!a.get(i).equals(b.get(i))) {
				return i;
			}
		}
		return a.size() == b.size() ? -1 : common;
	}

	private static String excerpt(List<String> lines, int index) {
		if (index < 0 || index >= lines.size()) {
			return "(none)";
		}
		String line = lines.get(index);
		return line.length() <= 400 ? line : line.substring(0, 400) + " ...";
	}

}
