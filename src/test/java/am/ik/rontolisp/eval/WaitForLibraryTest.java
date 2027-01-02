package am.ik.rontolisp.eval;

import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class WaitForLibraryTest {

	@ParameterizedTest
	@ValueSource(strings = { "(rontolisp:async-defun main () (rontolisp:await (rontolisp:wait-for 10)))",
			// a program that can set a socket deadline carries sockets.lisp's and
			// tls.lisp's
			// races against a wait-for timer
			"(print (rontolisp:tcp-set-timeout s 100))", "(setf (usocket:socket-option s :receive-timeout) 0.5)",
			"(print (rontolisp:tls-connect \"127.0.0.1\" 1))", "(rontolisp::%java-socket-deadline s 100)",
			// usocket:wait-for-input's shim polls with sleep
			"(print (usocket:wait-for-input s :timeout 1))" })
	void processSplicesWaitLibraryForCanonicalReference(String source) {
		List<LispVal> program = LispReader.readAllFromString(source);
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(HttpLibraryTest.definesDefun(out, "RONTOLISP:WAIT-FOR")).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "(print (rontolisp:tcp-connect \"127.0.0.1\" 1))",
			"(let ((s (usocket:socket-connect \"127.0.0.1\" 1))) (print (read-line s)))",
			// a program that sets no deadline and touches no socket keeps no clock, even
			// one that can call what a name it reads names (eval)
			"(print (eval (read-from-string \"(+ 1 2)\")))" })
	void processDoesNotSpliceWaitLibraryForASocketProgramThatSetsNoDeadline(String source) {
		// A socket program that can set no deadline carries no race against the clock:
		// wait.lisp would only add a clock import it never uses.
		List<LispVal> program = LispReader.readAllFromString(source);
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(out).isSameAs(program);
	}

	@Test
	void theUsocketShimTheProgramLoadsDoesNotMakeItOneThatSetsADeadline() {
		// (asdf:load-system "usocket") splices the shim, whose (setf socket-option) names
		// tcp-set-timeout; the question is the program's own.
		List<LispVal> program = new java.util.ArrayList<>();
		program.add(LispReader.readAllFromString("(%begin-system \"usocket\")").get(0));
		program.addAll(UsocketLibrary.forms());
		program.add(LispReader.readAllFromString("(%end-system)").get(0));
		program.add(LispReader.readAllFromString("(print (usocket:socket-connect \"127.0.0.1\" 1))").get(0));
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(out).isEqualTo(program);
	}

	@Test
	void processSplicesWaitLibraryForNicknameReference() {
		// rl: is a built-in nickname of rontolisp; the splice scan runs before
		// PackageResolver normalizes it, so the scan must normalize itself.
		List<LispVal> program = LispReader.readAllFromString("(rl:async-defun main () (rl:await (rl:wait-for 10)))");
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(HttpLibraryTest.definesDefun(out, "RONTOLISP:WAIT-FOR")).isTrue();
	}

	@Test
	void processSplicesWaitLibraryForAThreadedJavaProgramThatServes() {
		// A thread that goes on turning gives the host a moment through a timer
		// (%java-thread-nap) while a server runs or a reply or socket wait is held.
		List<LispVal> program = LispReader
			.readAllFromString("(rontolisp::%java-thread-start f) (rontolisp::%java-http-turn g)");
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(HttpLibraryTest.definesDefun(out, "RONTOLISP:WAIT-FOR")).isTrue();
	}

	@Test
	void processDoesNotSpliceWaitLibraryForAServedJavaProgramWithoutThreads() {
		List<LispVal> program = LispReader.readAllFromString("(rontolisp::%java-http-turn g)");
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(out).isEqualTo(program);
	}

	@Test
	void processDoesNotSpliceWhenProgramDefinesWaitForUnderNickname() {
		// The dedup guard must also recognize a user defun spelled through the
		// nickname, or the splice would collide with it.
		List<LispVal> program = LispReader.readAllFromString("(defun rl:wait-for (ms) ms)\n(rl:wait-for 10)");
		List<LispVal> out = WaitForLibrary.process(program, WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(out).isEqualTo(program);
	}

}
