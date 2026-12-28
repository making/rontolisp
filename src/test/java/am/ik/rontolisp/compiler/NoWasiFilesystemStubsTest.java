package am.ik.rontolisp.compiler;

import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NoWasiFilesystemStubsTest {

	@Test
	void anOpenCallBecomesACallTimeStubThatStillEvaluatesItsArguments() {
		// The real form computes its arguments and then opens, so the stub keeps the
		// argument expressions and replaces only the opening.
		assertThat(rewrite("(open (path-for x) :direction :input)")).contains("(PATH-FOR X)")
			.contains("has no filesystem");
	}

	@Test
	void withOpenFileKeepsItsPathAndDropsTheBodyItCouldNeverRun() {
		String out = rewrite("(with-open-file (s (path-for x) :direction :input) (read-line s))");
		assertThat(out).contains("(PATH-FOR X)").contains("has no filesystem").doesNotContain("READ-LINE");
		// The front end leaves the body out ahead of its splices and keeps the form. An
		// open that may answer nil keeps its body, which a start-up run at compile time
		// runs, and a package's own operator of that name is another one.
		assertThat(printed(NoWasiFilesystemStubs.withoutBodies(LispReader.readAllFromString("""
				(with-open-file (s (path-for x) :direction :input) (read-line s))
				(with-open-file (s "zone" :if-does-not-exist nil) (read-char s))
				(defpackage :own (:use :cl) (:shadow #:with-open-file))
				(in-package :own)
				(with-open-file (s "own") (read-byte s))
				""")))).contains("(WITH-OPEN-FILE (S (PATH-FOR X) :DIRECTION :INPUT))")
			.contains("(READ-CHAR S)")
			.contains("(READ-BYTE S)");
		// So nothing of a reader comes into the program for clack's file loader, and
		// nothing in it evaluates; with WASI the loader reads and evaluates.
		String loader = """
				(defun load-it (file) (with-open-file (in file) (eval (read in nil))))
				(rontolisp:wasm-export 'load-it :params '(:string) :returns :s-expr)
				""";
		assertThat(
				RuntimeNameProducers.anyNameResolvable(CompileFrontendAccess.corpus(loader, Features.WASM, true, true)))
			.isFalse();
		assertThat(RuntimeNameProducers
			.anyNameResolvable(CompileFrontendAccess.corpus(loader, Features.WASM, true, false))).isTrue();
	}

	@Test
	void aVariableNamedOpenIsNotACallToOpen() {
		// Only a code position is a call. `open` is an ordinary variable name as well as
		// a CL function: walking a list's TAIL as if it were a form rewrote the (OPEN T)
		// tail of (setq open t) into a stub, and a lambda list or binding list headed by
		// OPEN reads exactly like a call -- both leave a form the WASM backend rejects.
		String source = """
				(defvar open nil)
				(defun f () (setq open t) open)
				(defun g (open close) (list open close))
				(defun h () (let ((open 1)) open))
				(defun f1 (open) (list open))
				(let ((open nil)) (list open))
				(let ((open nil)) (open "x"))
				(defun f2 (open) (open open))
				""";
		String out = rewrite(source);
		assertThat(out).contains("(SETQ OPEN T)")
			.contains("(OPEN CLOSE)")
			.contains("((OPEN 1))")
			.contains("(DEFUN F1 (OPEN) (LIST OPEN))")
			.contains("(LET ((OPEN NIL)) (LIST OPEN))");
		// The binding stays; only the genuine call in its body becomes a stub.
		assertThat(out).contains("(LET ((OPEN NIL)) (PROGN \"x\" (ERROR")
			.contains("(DEFUN F2 (OPEN) (PROGN OPEN (ERROR");
		// The two real calls are the only stubs.
		assertThat(out.split("has no filesystem", -1)).hasSize(3);
	}

	@Test
	void theNameTakenAsAValueIsNotACall() {
		// (function open) has the same tail shape, and rewriting it produced a
		// (function (progn ...)) that names no function at all.
		assertThat(rewrite("(mapcar #'open paths)")).doesNotContain("has no filesystem").contains("#'OPEN");
	}

	@Test
	void aProgramThatDefinesItsOwnOpenKeepsIt() {
		String source = """
				(defun open (p) p)
				(open "x")
				""";
		assertThat(rewrite(source)).doesNotContain("has no filesystem");
	}

	private static String rewrite(String source) {
		return printed(NoWasiFilesystemStubs.rewrite(LispReader.readAllFromString(source)));
	}

	private static String printed(List<LispVal> program) {
		StringBuilder sb = new StringBuilder();
		for (LispVal form : program) {
			sb.append(form.print()).append('\n');
		}
		return sb.toString();
	}

}
