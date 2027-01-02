package am.ik.rontolisp.eval;

import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.HostSockets;
import am.ik.rontolisp.compiler.WasmImportDirective;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StdinLibraryTest {

	private static final WitExportDirective.Backend COMPONENT = WitExportDirective.Backend.WASM_COMPONENT;

	@Test
	void nonComponentBackendIsUntouched() {
		List<LispVal> program = LispReader
			.readAllFromString("(rontolisp:async-defun main () (print (read-line)))\n(rontolisp:await (main))");
		assertThat(StdinLibrary.process(program, WitExportDirective.Backend.WASM_GC, false)).isSameAs(program);
	}

	@Test
	void nonAsyncStdinProgramIsUntouched() {
		// The byte-stability contract: a synchronous stdin program gains nothing from
		// the migration and keeps the preview1 adapter's stdin branch (and its
		// wasmtime flags) untouched.
		List<LispVal> program = LispReader.readAllFromString("(print (read-line))");
		assertThat(StdinLibrary.process(program, COMPONENT, false)).isSameAs(program);
	}

	@Test
	void asyncProgramWithoutStdinReadIsUntouched() {
		List<LispVal> program = LispReader
			.readAllFromString("(rontolisp:async-defun main () 1)\n(print (rontolisp:await (main)))");
		assertThat(StdinLibrary.process(program, COMPONENT, false)).isSameAs(program);
	}

	@Test
	void asyncStdinProgramGetsTheDispatchSplice() {
		List<LispVal> program = LispReader
			.readAllFromString("(rontolisp:async-defun main () (print (read-line)))\n(rontolisp:await (main))");
		List<LispVal> out = StdinLibrary.process(program, COMPONENT, false);
		assertThat(definesInternal(out, "RONTOLISP::%IO-READ-LINE")).isTrue();
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-READ-LINE-OR-RAW-F")).isTrue();
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-READ-LINE-F")).isTrue();
	}

	@Test
	void nicknameSpellingsTrigger() {
		// rl: is a built-in nickname of rontolisp; cl:read-line is the qualified
		// spelling of the bare built-in. The scan runs before PackageResolver, so it
		// must normalize both itself.
		List<LispVal> program = LispReader
			.readAllFromString("(rl:async-defun main () (print (cl:read-line)))\n(rl:await (main))");
		List<LispVal> out = StdinLibrary.process(program, COMPONENT, false);
		assertThat(definesInternal(out, "RONTOLISP::%IO-READ-LINE")).isTrue();
	}

	@Test
	void serveStdinOnlyProgramIsUntouched() {
		// The wasi:http service world has no stdin; a served handler's fd_read is EOF
		// by construction, so there is nothing to migrate.
		List<LispVal> program = LispReader.readAllFromString(
				"(rontolisp:async-defun h (env) (list 200 nil (list (read-line))))\n(rontolisp:http-handler 'h)");
		assertThat(StdinLibrary.process(program, COMPONENT, true)).isSameAs(program);
	}

	@Test
	void socketsSplicedProgramGetsTheHelpersWithoutTheDispatchers() {
		// sockets.lisp's own dispatchers fall through to the %stdin-*-or-raw-f
		// helpers; the stdin-dispatch.lisp dispatchers must NOT be spliced beside
		// them (they would define %io-read-line twice).
		List<LispVal> program = SocketsLibrary
			.process(LispReader.readAllFromString("(close (rontolisp:tcp-listen 7777))"), COMPONENT);
		List<LispVal> out = StdinLibrary.process(program, COMPONENT, false);
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-READ-LINE-OR-RAW-F")).isTrue();
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-READ-LINE-F")).isTrue();
		assertThat(countDefuns(out, "RONTOLISP::%IO-READ-LINE")).isEqualTo(1);
	}

	@Test
	void socketsSplicedServeProgramGetsTheStub() {
		// A serve+tcp program still needs the or-raw helper names sockets.lisp's
		// dispatchers reference, but as raw passthroughs: the service world has no
		// wasi:cli/stdin to bind, so the real machinery (and its wit-import) must be
		// absent.
		List<LispVal> program = SocketsLibrary.process(LispReader.readAllFromString("""
				(defun h (env) (list 200 nil (list (rontolisp:tcp-peer-address 0))))
				(rontolisp:http-handler 'h)
				"""), COMPONENT);
		List<LispVal> out = StdinLibrary.process(program, COMPONENT, true);
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-READ-LINE-OR-RAW-F")).isTrue();
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-READ-LINE-F")).isFalse();
		assertThat(definesInternal(out, "RONTOLISP::%STDIN-PEEK-CHAR-OR-RAW")).isTrue();
	}

	@Test
	void theThreeDispatchSplicesDefineTheSameNamesAndShapes() {
		// stdin-dispatch.lisp, sockets.lisp and runner-sockets.lisp (the --native
		// runner's provider) are ALTERNATIVE providers of the same %io-* / %*-future
		// dispatch names -- exactly one of them is spliced. The WASM socket/stdin I/O
		// rewrite picks its target by CALL SHAPE and cannot know which file it got, so a
		// name or an argument shape that only one file defines is a compile failure
		// ("the function RONTOLISP::%IO-... is undefined", or an arity error) for every
		// program on the other splices. That is not hypothetical: the bounded sequence
		// ops and the eof-carrying read-char/read-line landed in sockets.lisp first and
		// broke every async stdin component until stdin-dispatch.lisp caught up. Compare
		// the name -> (required, optional) shape maps, not just the names.
		List<LispVal> tcp = LispReader.readAllFromString("(close (rontolisp:tcp-listen 7777))");
		List<LispVal> socketsForms = SocketsLibrary.process(tcp, COMPONENT);
		List<LispVal> stdinForms = StdinLibrary.process(
				LispReader.readAllFromString(
						"(rontolisp:async-defun main () (print (read-line)))\n" + "(rontolisp:await (main))"),
				COMPONENT, false);
		List<LispVal> runnerForms = SocketsLibrary.process(tcp, WitExportDirective.Backend.WASM_GC, true);
		Map<String, String> sockets = dispatchShapes(socketsForms);
		Map<String, String> stdin = dispatchShapes(stdinForms);
		Map<String, String> runner = dispatchShapes(runnerForms);
		assertThat(stdin).isNotEmpty();
		assertThat(stdin).containsAllEntriesOf(sockets);
		assertThat(runner).containsAllEntriesOf(sockets);
		assertThat(sockets).containsAllEntriesOf(runner);
		// A program that speaks TLS is given sockets.lisp with the pace of a TLS socket's
		// output, and the same dispatch; any other is not given the pace.
		List<LispVal> tlsForms = SocketsLibrary.process(TlsLibrary
			.process(LispReader.readAllFromString("(rontolisp:tls-connect \"localhost\" 443)"), COMPONENT), COMPONENT);
		assertThat(dispatchShapes(tlsForms)).isEqualTo(sockets);
		assertThat(defun(tlsForms, "RONTOLISP::%SOCK-SET-PACE")).isNotNull();
		assertThat(defun(socketsForms, "RONTOLISP::%SOCK-SET-PACE")).isNull();
		// The deadline race (a read or an accept raced against a wait-for timer, the
		// loser withdrawn, "Read timed out") is read only for a program that can set a
		// deadline: its own forms name a setter, directly or as a function value or a
		// quoted symbol, the client tls's or the Java subset's, or an operator that
		// calls by a name built or read at run time. A socket program without one
		// carries neither the race nor the clock it waits on.
		String timedOut = "Read timed out";
		String acceptTimedOut = "Accept timed out";
		assertThat(String.valueOf(defun(socketsForms, "RONTOLISP::%SOCK-FILL"))).doesNotContain(timedOut);
		assertThat(String.valueOf(defun(socketsForms, "RONTOLISP::%TCP-ACCEPT-F"))).doesNotContain(acceptTimedOut);
		assertThat(String.valueOf(defun(tlsForms, "RONTOLISP::%SOCK-FILL"))).contains(timedOut);
		assertThat(String.valueOf(defun(tlsForms, "RONTOLISP::%TCP-ACCEPT-F"))).contains(acceptTimedOut);
		for (String source : List.of("(rontolisp:tcp-connect \"127.0.0.1\" 1) (rontolisp:tcp-set-timeout s 100)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (setf (usocket:socket-option s :receive-timeout) 0.5)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (funcall #'rontolisp:tcp-set-timeout s 100)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (apply 'rontolisp:tcp-set-timeout s '(100))",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (rontolisp::%java-socket-deadline s 100)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (rontolisp::%java-socket-connect s \"h\" 1 100)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (rontolisp::%tcp-connect-socket s \"h\" 1 100)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (eval (read-from-string \"x\"))",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (funcall (intern \"F\" \"P\") s)",
				"(rontolisp:tcp-connect \"127.0.0.1\" 1) (uiop:symbol-call :rontolisp \"f\" s)")) {
			List<LispVal> spliced = SocketsLibrary.process(LispReader.readAllFromString(source), COMPONENT);
			assertThat(String.valueOf(defun(spliced, "RONTOLISP::%SOCK-FILL"))).as(source).contains(timedOut);
		}
		for (String source : List.of("(rontolisp:tcp-listen 7777)", "(usocket:socket-connect \"h\" 1)",
				"(usocket:with-client-socket (c s \"h\" 1) (write-line \"x\" s))")) {
			List<LispVal> spliced = SocketsLibrary.process(LispReader.readAllFromString(source), COMPONENT);
			assertThat(String.valueOf(defun(spliced, "RONTOLISP::%SOCK-FILL"))).as(source).doesNotContain(timedOut);
		}
		// The usocket shim names tcp-set-timeout itself ((setf socket-option)): neither
		// spliced ahead of this pass nor loading its built-in system makes the program
		// one that sets a deadline.
		List<LispVal> usocket = new java.util.ArrayList<>(UsocketLibrary
			.process(LispReader.readAllFromString("(usocket:socket-connect \"127.0.0.1\" 1)"), Features.INTERPRETER));
		assertThat(String.valueOf(defun(SocketsLibrary.process(usocket, COMPONENT), "RONTOLISP::%SOCK-FILL")))
			.doesNotContain(timedOut);
		List<LispVal> loaded = new java.util.ArrayList<>();
		loaded.add(LispReader.readAllFromString("(%begin-system \"usocket\")").get(0));
		loaded.addAll(UsocketLibrary.forms());
		loaded.add(LispReader.readAllFromString("(%end-system)").get(0));
		loaded.add(LispReader.readAllFromString("(rontolisp:tcp-connect \"127.0.0.1\" 1)").get(0));
		assertThat(String.valueOf(defun(SocketsLibrary.process(loaded, COMPONENT), "RONTOLISP::%SOCK-FILL")))
			.doesNotContain(timedOut);
		// The peek decoder is each provider's own copy of one text: stdin.lisp's peek
		// looks with whichever dispatch file was spliced beside it.
		String decoder = "RONTOLISP::%SOCK-PEEK-OCTETS";
		assertThat(defun(stdinForms, decoder)).isNotNull()
			.hasToString(String.valueOf(defun(socketsForms, decoder)))
			.hasToString(String.valueOf(defun(runnerForms, decoder)));
		// The runner's splice is the --native module's alone: a plain Preview 1 .wasm
		// and a component read with the runner flag keep their own answers.
		assertThat(SocketsLibrary.process(tcp, WitExportDirective.Backend.WASM_GC, false)).isSameAs(tcp);
		assertThat(dispatchShapes(SocketsLibrary.process(tcp, COMPONENT, true))).isEqualTo(sockets);
		// A --no-wasi module's host (--host-sockets) is answered by the runner's
		// provider read in that host's shape: the same dispatch names, and exactly the
		// imports the glue's host half is written for (compiler/HostSockets). A
		// component read with the flag keeps its own.
		List<LispVal> host = SocketsLibrary.process(tcp, WitExportDirective.Backend.WASM_GC, false, true);
		assertThat(dispatchShapes(host)).isEqualTo(runner);
		Map<String, HostSockets.Shape> imports = new java.util.LinkedHashMap<>();
		for (LispVal form : host) {
			if (WasmImportDirective.isImportForm(form)) {
				WasmImportDirective directive = WasmImportDirective.parse((LispCons) form);
				assertThat(directive.module()).isEqualTo(HostSockets.MODULE);
				assertThat(directive.async()).isFalse();
				imports.put(directive.field(), new HostSockets.Shape(
						directive.paramTypes().stream().map(StdinLibraryTest::boundaryType).toList(),
						directive.returnType() == null ? BoundaryType.VOID : boundaryType(directive.returnType())));
			}
		}
		assertThat(imports).containsExactlyEntriesOf(HostSockets.FIELDS);
		assertThat(imports.keySet()).containsAll(HostSockets.SUSPENDING);
		assertThat(dispatchShapes(SocketsLibrary.process(tcp, COMPONENT, false, true))).isEqualTo(sockets);
		// The host's resolver is each provider's, of one shape, spliced where the program
		// looks names up -- a socket program that does not keeps its module -- and alone
		// where it opens no socket: on a component the resolver over ip-name-lookup, or
		// for a served one the resolver of none, which imports nothing.
		Map<String, String> resolver = Map.of("RONTOLISP::%HOST-LOOKUP", "1/0", "RONTOLISP::%HOST-NAME-OF", "1/0",
				"RONTOLISP::%HOST-LOCAL", "0/0");
		List<LispVal> names = LispReader.readAllFromString("(print (rontolisp::%host-lookup \"localhost\"))");
		List<LispVal> both = new java.util.ArrayList<>(tcp);
		both.addAll(names);
		for (List<LispVal> spliced : List.of(SocketsLibrary.process(both, COMPONENT),
				SocketsLibrary.process(both, WitExportDirective.Backend.WASM_GC, true),
				SocketsLibrary.process(both, WitExportDirective.Backend.WASM_GC, false, true),
				SocketsLibrary.process(names, COMPONENT), SocketsLibrary.process(names, COMPONENT, false, false, true),
				SocketsLibrary.process(names, WitExportDirective.Backend.WASM_GC, true))) {
			assertThat(shapes(spliced, "RONTOLISP::%HOST-")).isEqualTo(resolver);
		}
		for (List<LispVal> spliced : List.of(socketsForms, runnerForms, host)) {
			assertThat(shapes(spliced, "RONTOLISP::%HOST-")).isEmpty();
			assertThat(spliced).noneMatch(form -> String.valueOf(form).contains("RLTCP-LOOKUP"));
		}
		assertThat(dispatchShapes(SocketsLibrary.process(names, COMPONENT))).isEmpty();
		assertThat(SocketsLibrary.process(names, COMPONENT, false, false, true))
			.noneMatch(form -> String.valueOf(form).contains("ip-name-lookup"));
	}

	private static BoundaryType boundaryType(String designator) {
		BoundaryType type = BoundaryType.forDesignator(designator);
		assertThat(type).as("the boundary type %s", designator).isNotNull();
		return type;
	}

	// name -> "required/optional" for every dispatch defun a splice provides. Only the
	// names the rewrite can target are compared; each file is free to carry its own
	// internals (sockets.lisp's %sock-* helpers) beside them.
	private static Map<String, String> dispatchShapes(List<LispVal> forms) {
		Map<String, String> shapes = shapes(forms, "RONTOLISP::%IO-");
		shapes.putAll(shapes(forms, "-FUTURE"));
		return shapes;
	}

	// name -> "required/optional" for every defun whose name starts (or, for a
	// "-"-led text, ends) with TEXT.
	private static Map<String, String> shapes(List<LispVal> forms, String text) {
		Map<String, String> shapes = new java.util.LinkedHashMap<>();
		for (LispVal form : forms) {
			if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)
					|| !("DEFUN".equals(head.name()) || "RONTOLISP:ASYNC-DEFUN".equals(head.name()))
					|| !(cons.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispSymbol name)
					|| !(rest.cdr() instanceof LispCons afterName)) {
				continue;
			}
			String member = name.name();
			if (text.startsWith("-") ? !member.endsWith(text) : !member.startsWith(text)) {
				continue;
			}
			int required = 0;
			int optional = 0;
			boolean seenOptional = false;
			if (afterName.car() instanceof LispCons params && params.isProperList()) {
				for (LispVal param : params.toList()) {
					if (param instanceof LispSymbol p && "&OPTIONAL".equals(p.name())) {
						seenOptional = true;
					}
					else if (seenOptional) {
						optional++;
					}
					else {
						required++;
					}
				}
			}
			shapes.put(member, required + "/" + optional);
		}
		return shapes;
	}

	@Test
	void processingTwiceIsANoOp() {
		List<LispVal> program = LispReader
			.readAllFromString("(rontolisp:async-defun main () (print (read-line)))\n(rontolisp:await (main))");
		List<LispVal> once = StdinLibrary.process(program, COMPONENT, false);
		assertThat(StdinLibrary.process(once, COMPONENT, false)).isSameAs(once);
	}

	private static @org.jspecify.annotations.Nullable LispVal defun(List<LispVal> forms, String name) {
		for (LispVal form : forms) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& ("DEFUN".equals(head.name()) || "RONTOLISP:ASYNC-DEFUN".equals(head.name()))
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol defunName
					&& name.equals(defunName.name())) {
				return form;
			}
		}
		return null;
	}

	private static boolean definesInternal(List<LispVal> forms, String name) {
		return countDefuns(forms, name) > 0;
	}

	private static int countDefuns(List<LispVal> forms, String name) {
		int count = 0;
		for (LispVal form : forms) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& ("DEFUN".equals(head.name()) || "RONTOLISP:ASYNC-DEFUN".equals(head.name()))
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol defunName
					&& name.equals(defunName.name())) {
				count++;
			}
		}
		return count;
	}

}
