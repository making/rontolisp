package am.ik.rontolisp.e2e;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.cli.JvmSourceCompiler;
import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.testsupport.CliStack;
import am.ik.rontolisp.testsupport.CompiledClasses;
import am.ik.rontolisp.testsupport.HostWasmtime;
import am.ik.rontolisp.testsupport.ThreadStdio;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

/**
 * Programs whose answer hangs on what they do not do, each compiled alone and run on the
 * interpreter, the JVM and both wasm backends. The spec corpus cannot pin them: it is one
 * program, which does it. Answers are clj 1.12.6's.
 *
 * <ul>
 * <li>{@code subs}, {@code .substring} and {@code .charAt} take a double or ratio bound
 * as its truncation where no condition's class is read (the refusal family is stripped
 * there, so its alias of {@code subseq} is plain {@code subseq}).</li>
 * <li>A multimethod finds the method a class value in a dispatch value spells where no
 * class chain is walked, and its dispatch function reads a class as one.</li>
 * <li>{@code extenders} and {@code descendants} answer class values, the only ones the
 * program makes.</li>
 * </ul>
 */
class ClojureLoneProgramE2eTest {

	record Program(String name, String source, String expected) {

		@Override
		public String toString() {
			return this.name;
		}

	}

	@TempDir
	static Path workDir;

	static List<Program> programs() {
		return List.of(
				new Program("literal-string-literal-bounds",
						"(println [(subs \"abc\" 1.0) (.substring \"abc\" 1.0) (.substring \"abc\" 1 2.9)"
								+ " (.charAt \"abc\" 1.5) (.charAt \"abc\" 1/2) (subs \"abc\" 1.5M)])",
						"[bc bc b b a bc]\n"),
				new Program("built-string-computed-bounds",
						"(def s (apply str [\"ab\" \"c\"])) (def i 1.0) (def j 2.9) (def r 1/2)"
								+ " (println [(subs s i) (subs s i j) (.substring s i) (.substring s i j) (subs s r)"
								+ " (subs s 0 (+ r r)) (.charAt s i) (.charAt s j) (.charAt s r)])",
						"[bc b bc b abc a b c a]\n"),
				new Program("bounds-a-function-hands-over",
						"(def s (apply str [\"ab\" \"c\"]))" + " (println (map #(subs s %) [0.0 1.5 2.9 3.0]))"
								+ " (println (map #(subs s 1 %) [1.0 2.5 3.0]))"
								+ " (println (apply subs s [1.5 2.5]))",
						"(abc bc c )\n( b bc)\nb\n"),
				new Program("nan-truncates-to-zero",
						"(def s (apply str [\"ab\" \"c\"])) (def nan (/ 0.0 0))"
								+ " (println [(subs s nan) (.charAt s nan) (.substring s 0 nan)])",
						"[abc a ]\n"),
				new Program("integers-and-in-loop-indexes-are-unchanged", "(def s (apply str [\"ab\" \"c\"]))"
						+ " (println (apply str (for [i (range 3)] (subs s i (inc i)))) (.substring s 1) (.charAt s 2))",
						"abc bc c\n"),
				new Program("a-class-in-a-vector-a-function-made-outside-the-defmulti-answers", """
						(defrecord R [a])
						(def outside (let [n 3] (fn [x] [(class x) [n (class x)]])))
						(defmulti m outside)
						(defmethod m [String [3 String]] [x] :string)
						(defmethod m [R [3 R]] [x] :record)
						(defmethod m :default [x] :default)
						(println (m "a") (m (->R 1)) (m 1))
						(println (= (get-method m [(class "a") [3 String]]) (get-method m [String [3 String]])))
						(defmulti listed (let [n 3] (fn [x] (list (class x) n))))
						(defmethod listed [String 3] [x] :string)
						(defmethod listed :default [x] :default)
						(println (listed "a") (listed 1))
						""", ":string :record :default\ntrue\n:string :default\n"),
				new Program("a-class-a-dispatch-function-reads", """
						(defmulti mapped (fn [x] {:c (class x)}))
						(defmethod mapped {:c String} [x] :string)
						(defmethod mapped :default [x] :default)
						(defmulti member (fn [x] #{(class x) 1}))
						(defmethod member #{String 1} [x] :string)
						(defmethod member :default [x] :default)
						(defmulti tested (fn [x] (if (= String (class x)) :s :o)))
						(defmethod tested :s [x] :string)
						(defmethod tested :o [x] :other)
						(defmulti named (fn [x] (.getName (class x))))
						(defmethod named "java.lang.String" [x] :string)
						(defmethod named :default [x] :default)
						(defmulti spelled (fn [x] (str (class x))))
						(defmethod spelled "class java.lang.String" [x] :string)
						(defmethod spelled :default [x] :default)
						(defmulti looked-up (fn [x] (get {String :s} (class x) :none)))
						(defmethod looked-up :s [x] :string)
						(defmethod looked-up :none [x] :none)
						(println (map (juxt mapped member tested named spelled looked-up) ["a" 1]))
						""",
						"([:string :string :string :string :string :string]"
								+ " [:default :default :other :default :default :none])\n"),
				new Program("a-computed-dispatch-value-holding-a-class", """
						(def k [String 3])
						(def cls (class :a))
						(defmulti m (fn [x] [(class x) 3]))
						(defmethod m k [x] :string)
						(defmethod m [cls 3] [x] :keyword)
						(defmethod m :default [x] :default)
						(println (m "a") (m :a) (m 1))
						(defmulti conv (fn [from to] [(class from) to]))
						(defmethod conv [clojure.lang.Keyword String] [x _] (name x))
						(println (conv :a String))
						(defmethod m (list (class 1) 3) [x] :long)
						(println (m 1) (contains? (methods m) [Long 3]) (contains? (methods m) [String 3]))
						(remove-method m [(class "a") 3])
						(println (m "a") (sort-by str (keys (methods m))))
						(derive cls ::word)
						(defmulti kind class :default String)
						(defmethod kind ::word [x] :word)
						(defmethod kind String [x] :string)
						(println (kind :a) (kind "a") (kind 1))
						""", """
						:string :keyword :default
						a
						:long true true
						:default ((java.lang.Long 3) :default [clojure.lang.Keyword 3])
						:word :string :string
						"""), new Program("the-classes-a-protocol-is-extended-to", """
						(defprotocol P (pm [x]))
						(extend-protocol P String (pm [x] 1) nil (pm [x] 2) Object (pm [x] 3))
						(println (extenders P))
						""", "(java.lang.String nil java.lang.Object)\n"),
				new Program("a-class-a-hierarchy-derives", """
						(println (descendants (derive (make-hierarchy) String ::text) ::text))
						""", "#{java.lang.String}\n"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("programs")
	void interpreter(Program program) throws Exception {
		assertThat(interpret(program.source())).isEqualTo(program.expected());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("programs")
	void jvm(Program program) throws Exception {
		assertThat(runOnJvm(program.source())).isEqualTo(program.expected());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("programs")
	void wasmPreview1(Program program) throws Exception {
		assertThat(runOnWasm(program, false)).isEqualTo(program.expected());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("programs")
	void wasmComponent(Program program) throws Exception {
		assertThat(runOnWasm(program, true)).isEqualTo(program.expected());
	}

	private static String interpret(String program) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		CliStack.call("clojure-lone-program", () -> {
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true, StandardCharsets.UTF_8));
			for (LispVal form : evaluator
				.clojureProgram(SourceLanguage.CLOJURE.read(program, Features.INTERPRETER, "lone.clj"))) {
				evaluator.eval(form);
			}
			return null;
		});
		return out.toString(StandardCharsets.UTF_8);
	}

	private static String runOnJvm(String program) throws Exception {
		String name = "ClojureLoneProgram";
		ClassLoader loader = new CompiledClasses(
				new JvmSourceCompiler(name).sourceLanguage("clojure").compile(program, null),
				ClojureLoneProgramE2eTest.class.getClassLoader());
		Method main = loader.loadClass(name).getMethod("main", String[].class);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (var _ = ThreadStdio.out(out)) {
			CliStack.call("clojure-lone-program", () -> main.invoke(null, (Object) new String[0]));
		}
		return out.toString(StandardCharsets.UTF_8);
	}

	private static String runOnWasm(Program program, boolean component) throws Exception {
		if (!HostWasmtime.isAvailable()) {
			abort("no usable wasmtime on PATH");
		}
		CompileFrontendAccess.Program frontend = CompileFrontendAccess.clojure(program.source(), true, component);
		byte[] module = WasmLispCompiler.builder()
			.component(component)
			.runtimeFeatures(frontend.features().names())
			.build()
			.compile(frontend.forms());
		Path path = Files.createTempFile(workDir, "lone", component ? "-c.wasm" : ".wasm");
		Files.write(path, module);
		Path outFile = Files.createTempFile(workDir, "lone", ".out");
		Path errFile = Files.createTempFile(workDir, "lone", ".err");
		Process process = new ProcessBuilder("wasmtime", "run", path.toString()).redirectOutput(outFile.toFile())
			.redirectError(errFile.toFile())
			.start();
		if (!process.waitFor(300, TimeUnit.SECONDS)) {
			process.destroyForcibly().waitFor();
			throw new IllegalStateException("wasmtime command timed out: " + path);
		}
		assertThat(process.exitValue()).as("wasmtime exit code: %s", Files.readString(errFile)).isZero();
		return Files.readString(outFile, StandardCharsets.UTF_8);
	}

}
