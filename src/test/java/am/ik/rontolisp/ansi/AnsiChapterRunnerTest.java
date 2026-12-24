package am.ik.rontolisp.ansi;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import am.ik.rontolisp.testsupport.HostWasmtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AnsiChapterRunnerTest {

	/**
	 * {@code setf} on an unrecognized place throws a raw
	 * {@code UnsupportedOperationException} at macroexpansion time (LispMacroExpander),
	 * which the suite shim's own {@code handler-case} cannot catch -- the failure mode
	 * that used to drop a failing test from the report's denominator. Before the fix,
	 * this form escapes {@code AnsiChapterRunner}'s outer catch as {@code %%%EVAL}, which
	 * {@code ChapterResult.parse} counts into neither {@code pass}, {@code fail} nor
	 * {@code error} -- the passing test right after it is the control that shows the loss
	 * costs exactly one test, not the rest of the chapter. It sits behind a nested
	 * {@code load.lsp} (the suite's {@code printer/format/}), whose loads are relative to
	 * the chapter, and its expected value is spelled {@code #.}, which the driver
	 * resolves before it evaluates the form, as the CLI does. It carries an RT property
	 * ({@code :notes}) between its name and its form, runs in the suite's own package and
	 * reads a variable of the auxiliary file its file loads itself.
	 */
	@Test
	void aRawExceptionEscapingADeftestIsCountedAsAnErrorNotALostForm(@TempDir Path tempDir) throws Exception {
		Path suite = chapter(tempDir);
		// A form lost in a shared prefix file is every chapter's loss, not this one's.
		Files.writeString(suite.resolve("universe.lsp"), "(%no-such-function-in-universe)\n");

		String output = runChapter(suite, "mychapter", Path.of("ansi-test/rt-shim.lisp"));

		assertThat(output).isEqualToNormalizingWhitespace("""
				%%%FILE universe.lsp
				%%%AT 0
				%%%EVAL 0 CellErrorException: The function CL-TEST::%NO-SUCH-FUNCTION-IN-UNIVERSE is undefined
				%%%FILE mychapter/test.lsp
				%%%AT 1
				ERROR MY-BROKEN-TEST UnsupportedOperationException: setf does not support place: LENGTH
				%%%FILE mychapter/sub/ok-aux.lsp
				%%%AT 2
				%%%FILE mychapter/sub/ok.lsp
				%%%AT 3
				%%%AT 5
				PASS MY-OK-TEST
				%%%END 6
				""");

		AnsiCompliance.ChapterResult result = AnsiCompliance.ChapterResult.parse("mychapter", output);
		assertThat(result.pass()).isEqualTo(1);
		assertThat(result.error()).isEqualTo(1);
		assertThat(result.fail()).isZero();
		assertThat(result.evalFailures()).isZero();
		assertThat(result.readFailures()).isZero();
		assertThat(result.total()).isEqualTo(2);
		// one row per test in reasons, the shared lost form in its own table
		assertThat(result.reasons()).hasSize(1);
		assertThat(result.formReasons()).isEmpty();
		assertThat(result.sharedLost()).isEqualTo(1);
		assertThat(result.sharedReasons()).hasSize(1);
	}

	/**
	 * The same chapter as one compiled program, plus a test after the passing one that
	 * ends the run: the form the compiler refuses refuses the whole program, and a form
	 * that ends the run ends every form behind it, yet each costs exactly its own test --
	 * the refused one is taken out and the chapter compiled again, the ending one skipped
	 * on a run that resumes at it and keeps the passing test's result from the run
	 * before. On the JVM a deep recursion is a {@code StackOverflowError} the test's own
	 * {@code handler-case} takes, so the ending form there is an exit.
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|',
			textBlock = """
					WASM | (labels ((f (n) (1+ (f n)))) (f 0)) | setf does not support place: X | wasm trap: call stack exhausted
					JVM  | (uiop:quit 3)                        | setf does not support place: X | the run ended without a message
					""")
	void aRefusedAndAnEndingDeftestEachCostOneTest(CompiledBackend backend, String ending, String refusal,
			String reason, @TempDir Path tempDir) throws Exception {
		assumeTrue(backend != CompiledBackend.WASM || HostWasmtime.isAvailable(), "no usable wasmtime on PATH");
		Path suite = chapter(tempDir);
		Files.writeString(suite.resolve("mychapter").resolve("sub").resolve("ok.lsp"),
				"(deftest my-ending-test " + ending + " 0)\n", StandardCharsets.UTF_8,
				java.nio.file.StandardOpenOption.APPEND);

		AnsiCompliance.ChapterResult result = AnsiCompliance.ChapterResult.parse("mychapter", AnsiCompiledChapterRunner
			.run(suite, "mychapter", Path.of("ansi-test/rt-shim.lisp"), tempDir.resolve("work"), backend));

		assertThat(result.pass()).isEqualTo(1);
		assertThat(result.refused()).isEqualTo(1);
		assertThat(result.trapped()).isEqualTo(1);
		assertThat(result.reasons()).containsOnlyKeys("refused: " + refusal, "ended the run: " + reason);
		assertThat(result.total()).isEqualTo(3);
	}

	private static Path chapter(Path tempDir) throws Exception {
		Path suite = tempDir.resolve("suite");
		Path chapter = suite.resolve("mychapter");
		Files.createDirectories(chapter);
		Files.createDirectories(chapter.resolve("sub"));
		Files.writeString(chapter.resolve("load.lsp"), "(load \"test.lsp\")\n(load \"sub/load.lsp\")\n");
		Files.writeString(chapter.resolve("test.lsp"), "(deftest my-broken-test (setf (length x) 1) nil)\n");
		Files.writeString(chapter.resolve("sub").resolve("load.lsp"), "(load \"sub/ok.lsp\")\n");
		Files.writeString(chapter.resolve("sub").resolve("ok-aux.lsp"), "(defparameter *three* 3)\n");
		Files.writeString(chapter.resolve("sub").resolve("ok.lsp"), """
				(in-package :cl-test)
				(compile-and-load "ok-aux.lsp")
				(deftest my-ok-test :notes (:a-note)
				  (values *three* (eq 'x 'cl-test::x))
				  #.(+ 1 2) t)
				""");
		return suite;
	}

	private static String runChapter(Path suite, String chapter, Path shim) throws Exception {
		PrintStream original = System.out;
		ByteArrayOutputStream captured = new ByteArrayOutputStream();
		System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
		try {
			AnsiChapterRunner.main(new String[] { suite.toString(), chapter, shim.toString() });
		}
		finally {
			System.setOut(original);
		}
		return captured.toString(StandardCharsets.UTF_8);
	}

}
