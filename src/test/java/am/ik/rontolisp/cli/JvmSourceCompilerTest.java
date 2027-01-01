package am.ik.rontolisp.cli;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import am.ik.rontolisp.testsupport.CliStack;
import am.ik.rontolisp.testsupport.CompiledClasses;
import am.ik.rontolisp.testsupport.ThreadStdio;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The embedded compile seam: source text in, class bytes out, no command line and no
 * file. What must hold is that it is the SAME compile the CLI runs -- an embedder that
 * got a different program from the same source would be a second compiler.
 */
class JvmSourceCompilerTest {

	private static final String LIBRARY = """
			(defvar *scale* 2.0)
			(defun scaled-sum (a b) (* *scale* (+ a b)))
			(defun norm2 (x) (sqrt (vec:dot x x)))
			(rontolisp:jvm-export 'scaled-sum :params '(:float :float) :returns :float)
			(rontolisp:jvm-export 'norm2 :params '(:float-vector) :returns :float)
			""";

	@TempDir
	Path tempDir;

	@Test
	void theEmbeddedCompileIsByteIdenticalToTheCommandLines() throws Exception {
		Path source = this.tempDir.resolve("kernels.lisp");
		Files.writeString(source, LIBRARY);
		Path output = this.tempDir.resolve("com/example/Kernels.class");
		RontoLispCli cli = new RontoLispCli(new ByteArrayInputStream(new byte[0]),
				new PrintStream(new ByteArrayOutputStream()));
		// --class-name, because the -o path here is an absolute temp directory and the
		// path IS the class name without it.
		cli.run(new String[] { source.toString(), "-o", output.toString(), "--class-name", "com.example.Kernels",
				"--no-main", "--simd" });

		JvmSourceCompiler.Result compiled = new JvmSourceCompiler("com.example.Kernels").noMain(true)
			.simd(true)
			.baseDir(this.tempDir.toString())
			.compile(LIBRARY, source.toString());

		assertThat(compiled.internalClassName()).isEqualTo("com/example/Kernels");
		assertThat(compiled.className()).isEqualTo("com.example.Kernels");
		assertThat(compiled.classBytes()).isEqualTo(Files.readAllBytes(output));
		// The :float-vector export's handle class travels with the artifact, so an
		// embedder that writes only the class bytes would hand its consumer a
		// NoClassDefFoundError.
		assertThat(compiled.runtimeClasses()).containsKey("am/ik/rontolisp/runtime/RontoFloatArray.class");
	}

	@Test
	void theEmbeddedWasmCompileIsByteIdenticalToTheCommandLines() throws Exception {
		// A Java program of two packages and a library on its source path: the entry
		// file's path is what the front end finds the other class's source tree from, and
		// the source path where the library is, in the seam as on the command line.
		Path main = this.tempDir.resolve("app/Main.java");
		Files.createDirectories(main.getParent());
		Files.writeString(main, """
				package app;

				import geo.Place;
				import util.Greeting;

				public class Main {
				    public static void main(String[] args) {
				        System.out.println(Greeting.of(Place.HOME));
				    }
				}
				""");
		Path greeting = this.tempDir.resolve("util/Greeting.java");
		Files.createDirectories(greeting.getParent());
		Files.writeString(greeting, """
				package util;

				public class Greeting {
				    public static String of(String name) {
				        return "hello, " + name;
				    }
				}
				""");
		Path library = this.tempDir.resolve("lib");
		Path place = library.resolve("geo/Place.java");
		Files.createDirectories(place.getParent());
		Files.writeString(place, """
				package geo;

				public class Place {
				    public static final String HOME = "wasm";
				}
				""");
		Path output = this.tempDir.resolve("out/main.wasm");
		new RontoLispCli(new ByteArrayInputStream(new byte[0]), new PrintStream(new ByteArrayOutputStream()))
			.run(new String[] { main.toString(), "-o", output.toString(), "--component", "--emit-wit",
					"--java-source-path", library.toString() });

		Path embedded = this.tempDir.resolve("embedded/main.wasm");
		new WasmSourceCompiler().component(true)
			.emitWit(true)
			.baseDir(this.tempDir.resolve("app").toString())
			.javaSourcePath(List.of(library.toString()))
			.compile(Files.readString(main), main.toString())
			.write(embedded);

		assertThat(embedded).hasBinaryContent(Files.readAllBytes(output));
		assertThat(this.tempDir.resolve("embedded/main.wit"))
			.hasSameTextualContentAs(this.tempDir.resolve("out/main.wit"));
	}

	@Test
	void aStreamCountsAsAPathOnlyWhereOneCanReachAnOperatorThatOpensAFile() {
		for (String program : List.of(
				// decode-universal-time splices localtime.lisp, whose %tz-read-file opens
				// its path with a variable: a library's open is no program's open.
				"(print (decode-universal-time 0))",
				// The path is computed, and the stream goes to stream operators alone.
				"""
						(defun lines (in) (loop for line = (read-line in nil) while line collect line))
						(defun f (path) (with-open-file (in path) (lines in)))
						(print (f "f"))
						""", """
						(defvar *log* (open "f" :direction :output))
						(defun note (x) (format *log* "~a~%" x))
						(defun f (path) (let (s) (setq s (open path)) (when s (note (read-line s)) (close s))))
						""")) {
			assertThat(pathMayTakeStream(program)).as(program).isFalse();
		}
		for (String program : List.of("(let ((s (open \"f\"))) (print (open s)))",
				"(let ((s (open \"f\"))) (print (file-write-date s)))",
				"(let ((s (open \"f\"))) (with-open-file (in s) (print (read-line in))))",
				"(with-open-file (s \"f\") (print (uiop:read-file-string s)))",
				"(uiop:with-input-file (s \"f\") (with-open-file (in s) (print (read-line in))))",
				"(defun date (in) (file-write-date in)) (with-open-file (s \"f\") (date s))",
				// The stream leaves for what the names do not follow.
				"(defun f (path g) (with-open-file (in path) (funcall g in)))",
				"(defvar *open* nil) (defun f (path) (with-open-file (in path) (push in *open*)))",
				"(defun f (path) (let ((s (open path))) s))",
				"(defun f (path) (with-open-file (in path) (read-line in))) (print (eval (read)))")) {
			assertThat(pathMayTakeStream(program)).as(program).isTrue();
		}
	}

	private static boolean pathMayTakeStream(String program) {
		return CompileFrontendAccess.sourcePathMayTakeStream(program, am.ik.rontolisp.reader.Features.WASM, true,
				false);
	}

	@Test
	void warningsAsErrorsFailsAnEmbeddedCompileThatWarns() {
		String source = """
				(defun add (a b) (+ a b))
				(defun warned (x) (add x))
				(rontolisp:jvm-export 'warned :params '(:float) :returns :float)
				""";
		assertThatThrownBy(() -> new JvmSourceCompiler("Warned").noMain(true)
			.warningsAsErrors(true)
			.compile(source, "warned.lisp")).isInstanceOf(WarningsAsErrorsException.class)
			.hasMessageContaining("1 warning about the program's source");
		assertThat(new JvmSourceCompiler("Warned").noMain(true).compile(source, "warned.lisp").classBytes())
			.isNotEmpty();
	}

	@Test
	void aFailureCarriesTheFrontendsPositionPrefix() {
		assertThatThrownBy(() -> new JvmSourceCompiler("com.example.Broken").compile("""
				(defmacro m () (error "cannot expand"))
				(defun f (x) (m))
				""", "broken.lisp")).isInstanceOf(LispCompileException.class)
			.hasMessageStartingWith("broken.lisp:2:14:")
			.hasMessageContaining("cannot expand");
	}

	@Test
	void aLiteralFormTheCompilePathsRefuseIsLeftToTheCompiledEval() throws Exception {
		// The first eval's class has a slot option the compile paths refuse: that one
		// site runs through the compiled eval, which has no defclass, and the other is
		// still compiled ahead. What the first compile warned is printed once.
		String source = """
				(print (handler-case (eval '(let ((d 1)) (defclass cap () ((x :no-such d))))) (error () :left-to-eval)))
				(print (eval '(defstruct kept (x (no-such-fn)))))
				(print (kept-p (make-kept :x 1)))
				""";
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		JvmSourceCompiler.Result compiled;
		try (ThreadStdio.Scope _ = ThreadStdio.err(err)) {
			compiled = new JvmSourceCompiler("Refused").compile(source, "refused.lisp");
		}
		assertThat(err.toString(StandardCharsets.UTF_8).lines().filter(line -> line.contains("NO-SUCH-FN"))).hasSize(1);
		ClassLoader loader = new CompiledClasses(compiled, JvmSourceCompilerTest.class.getClassLoader());
		Method main = loader.loadClass(compiled.className()).getMethod("main", String[].class);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ThreadStdio.Scope _ = ThreadStdio.out(out)) {
			CliStack.call("refused", () -> main.invoke(null, (Object) new String[0]));
		}
		assertThat(out.toString(StandardCharsets.UTF_8).lines().map(String::strip).filter(line -> !line.isEmpty()))
			.containsExactly(":LEFT-TO-EVAL", "KEPT", "T");
		// On wasm, a lambda the second site's function builds is refused (Preview 1 has
		// no timer) where no position places it: the failure is the site's, so the
		// structure the first one defines stays compiled ahead.
		String wasmSource = """
				(defmacro w4-wait (x) (list 'funcall (list 'lambda nil (list 'rontolisp:wait-for x))))
				(print (eval '(defstruct w4-point x)))
				(print (w4-point-p (make-w4-point :x 1)))
				(print (funcall (compile nil '(lambda (&optional (a 1)) (w4-wait a)))))
				""";
		ByteArrayOutputStream wasmErr = new ByteArrayOutputStream();
		try (ThreadStdio.Scope _ = ThreadStdio.err(wasmErr)) {
			new WasmSourceCompiler().compile(wasmSource, "refused.lisp");
		}
		assertThat(wasmErr.toString(StandardCharsets.UTF_8)).doesNotContain("W4-POINT");
	}

	@Test
	void aLibraryWithNoExportCannotDropItsMain() {
		assertThatThrownBy(() -> new JvmSourceCompiler("com.example.Empty").noMain(true)
			.compile("(defun f (x) x)\n", "empty.lisp")).hasMessageContaining("jvm-export");
	}

	@Test
	void compileIfExportedAnswersEmptyForOrdinaryLisp() {
		// What a SOURCE SET asks: most of a directory of Lisp has no Java caller, so the
		// question is whether the file has one, not whether it could be forced into one.
		assertThat(new JvmSourceCompiler("com.example.Helpers").noMain(true)
			.compileIfExported("(defun f (x) x)\n", "helpers.lisp")).isEmpty();
	}

	@Test
	void compileIfExportedSeesAnExportALoadedFileContributes() throws Exception {
		// The question is asked of the EXPANDED program, so a declaration that arrives
		// through (load ...) counts -- the backend collects its directives from the same
		// list.
		Files.writeString(this.tempDir.resolve("exports.lisp"),
				"(rontolisp:jvm-export 'twice :params '(:float) :returns :float)\n");
		String source = """
				(defun twice (x) (* 2 x))
				(load "exports.lisp")
				""";

		assertThat(new JvmSourceCompiler("com.example.Kernels").noMain(true)
			.baseDir(this.tempDir.toString())
			.compileIfExported(source, this.tempDir.resolve("kernels.lisp").toString())).isPresent();
	}

}
