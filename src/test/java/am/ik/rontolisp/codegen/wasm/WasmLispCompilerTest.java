package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.cli.WasmSourceCompiler;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import am.ik.rontolisp.testsupport.ThreadStdio;
import am.ik.wasm.Instruction;
import am.ik.wasm.ModuleCalls;
import am.ik.wasm.Type;
import am.ik.wasm.UnpackedData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * In-memory compiles, no files, no streams: the methods run concurrently. That a compile
 * answers the same bytes whatever else the JVM compiles alongside it is itself pinned
 * ({@code cli/CompileIndependenceTest}), which is what the byte-identity assertions here
 * lean on.
 */
@Execution(ExecutionMode.CONCURRENT)
class WasmLispCompilerTest {

	private static byte[] compile(String lispCode) {
		return compile(lispCode, OptimizeLevel.DEFAULT);
	}

	private static byte[] compile(String lispCode, OptimizeLevel level) {
		return compile(new WasmSourceCompiler().optimize(level), lispCode);
	}

	private static byte[] compile(WasmSourceCompiler compiler, String lispCode) {
		return CompileFrontendAccess.compile(compiler, lispCode).module();
	}

	// The UNOPTIMIZED core module, for the tests that count type-section or function
	// entries: the tree shaker drops what the program cannot reach and renumbers the
	// survivors, so those counts belong to a build that declined the optimizer.
	private static byte[] compileUnshaken(String lispCode) {
		return compile(lispCode, OptimizeLevel.NONE);
	}

	private static byte[] compileComponent(String lispCode) {
		return compileComponent(lispCode, OptimizeLevel.DEFAULT);
	}

	private static byte[] compileComponent(String lispCode, OptimizeLevel level) {
		return compile(new WasmSourceCompiler().component(true).optimize(level), lispCode);
	}

	/** The names of every instance the component imports, in declaration order. */
	private static List<String> componentImportNames(byte[] component) {
		List<String> names = new java.util.ArrayList<>();
		int[] p = { 8 };
		while (p[0] < component.length) {
			int id = component[p[0]++] & 0xff;
			int size = readLeb(component, p);
			int end = p[0] + size;
			if (id == 10) { // component import section
				int count = readLeb(component, p);
				for (int i = 0; i < count; i++) {
					p[0]++; // extern-name tag
					int len = readLeb(component, p);
					names.add(new String(component, p[0], len, java.nio.charset.StandardCharsets.UTF_8));
					p[0] += len;
					p[0]++; // extern descriptor sort
					readLeb(component, p); // its index
				}
			}
			p[0] = end;
		}
		return names;
	}

	private static int readLeb(byte[] buf, int[] p) {
		int value = 0;
		int shift = 0;
		while (true) {
			int b = buf[p[0]++] & 0xff;
			value |= (b & 0x7f) << shift;
			if ((b & 0x80) == 0) {
				return value;
			}
			shift += 7;
		}
	}

	@Test
	void aComponentAlwaysDeclaresTheWholeFixedWasiSurface() {
		// At --optimize=off the adapter keeps every branch and the block keeps every
		// interface, the terminal ones fd_fdstat_get reads included -- the "before" of
		// the narrowing the next test pins.
		assertThat(componentImportNames(compileComponent("(print 1)", OptimizeLevel.NONE))).containsExactly(
				"wasi:cli/types@0.3.0", "wasi:cli/stdout@0.3.0", "wasi:cli/stdin@0.3.0", "wasi:cli/environment@0.3.0",
				"wasi:clocks/types@0.3.0", "wasi:clocks/system-clock@0.3.0", "wasi:clocks/monotonic-clock@0.3.0",
				"wasi:filesystem/types@0.3.0", "wasi:filesystem/preopens@0.3.0", "wasi:random/random@0.3.0",
				"wasi:cli/stderr@0.3.0", "wasi:cli/terminal-input@0.3.0", "wasi:cli/terminal-output@0.3.0",
				"wasi:cli/terminal-stdin@0.3.0", "wasi:cli/terminal-stdout@0.3.0", "wasi:cli/terminal-stderr@0.3.0");
	}

	@Test
	void anOptimizedComponentImportsOnlyTheWasiInterfacesItCanReach() {
		// A printing program's core imports fd_write alone; the adapter is narrowed to
		// the
		// stdout-only implementation, so nothing reaches wasi:filesystem, wasi:clocks,
		// wasi:random, wasi:cli/environment or wasi:cli/stdin -- nor wasi:cli/stderr: fd
		// 2 is a runtime value rather than an edge the shaker can follow, so the SOURCE
		// answers for it, and this program names neither *error-output* nor warn.
		assertThat(componentImportNames(compileComponent("(print 1)"))).containsExactly("wasi:cli/types@0.3.0",
				"wasi:cli/stdout@0.3.0");
	}

	@Test
	void anOptimizedComponentThatCanWriteFdTwoKeepsTheStderrSurface() {
		// The other side of the same judgement. Both spellings that materialize the
		// reserved *error-output* handle hold wasi:cli/stderr open, and so does the WIDE
		// fd_write a file-opening program needs -- it can route fd 2 whatever the source
		// says.
		assertThat(componentImportNames(compileComponent("(warn \"careful\")"))).contains("wasi:cli/stderr@0.3.0");
		assertThat(componentImportNames(compileComponent("(format *error-output* \"careful~%\")")))
			.contains("wasi:cli/stderr@0.3.0");
		assertThat(componentImportNames(compileComponent("""
				(with-open-file (s "x.txt" :direction :output) (format s "hi~%"))
				"""))).contains("wasi:cli/stderr@0.3.0");
	}

	@Test
	void anOptimizedComponentWithAnUncaughtReportLandingPadKeepsTheStderrSurface() {
		// The producer no source scan can see: the entry function's EH-mode landing pad
		// is SYNTHESIZED by the compiler and writes the uncaught condition's report to
		// fd 2, while the program's own text names none of the stderr spellings. EH
		// mode -- the very fact that decides the pad is emitted -- has to answer here
		// too, at every optimize level, or --optimize turns the report into the trap it
		// is meant to precede.
		String reports = """
				(print (handler-case (error "caught: ~a" 2) (error (e) (princ-to-string e))))
				(error "boom: ~a" 42)
				""";
		assertThat(componentImportNames(compileComponent(reports))).contains("wasi:cli/stderr@0.3.0");
		assertThat(componentImportNames(compileComponent(reports, OptimizeLevel.SIZE)))
			.contains("wasi:cli/stderr@0.3.0");
		// ...and the widening stays keyed to that fact: a program with no landing pad
		// still drops the surface at both levels.
		assertThat(componentImportNames(compileComponent("(print 1)", OptimizeLevel.SIZE)))
			.doesNotContain("wasi:cli/stderr@0.3.0");
		// ...one the shake took it from too: EH mode, with nothing left that throws
		assertThat(componentImportNames(compileComponent("(handler-case (print 1) (error (e) (print e)))")))
			.doesNotContain("wasi:cli/stderr@0.3.0");
	}

	@Test
	void anOptimizedComponentThatOpensAFileKeepsTheFilesystemSurface() {
		// path_open is the only writer of the adapter's fd table, so importing it is what
		// makes the file arms of fd_write / fd_read live -- and with them
		// wasi:filesystem. wasi:clocks/system-clock does NOT come with it: only
		// descriptor-stat and new-timestamp name that interface's `instant`, and a
		// program that writes a file binds no function over either. One that asks for a
		// file's date does, and keeps the clock for that one type -- which is no
		// evidence that it reads the clock.
		assertThat(componentImportNames(compileComponent("""
				(with-open-file (s "x.txt" :direction :output) (format s "hi~%"))
				"""))).contains("wasi:filesystem/types@0.3.0", "wasi:filesystem/preopens@0.3.0")
			.doesNotContain("wasi:random/random@0.3.0", "wasi:cli/stdin@0.3.0", "wasi:clocks/system-clock@0.3.0");
		assertThat(componentImportNames(compileComponent("(print (file-write-date \"x.txt\"))")))
			.contains("wasi:filesystem/types@0.3.0", "wasi:clocks/system-clock@0.3.0");
	}

	@Test
	void anOptimizedComponentsEmittedWitDescribesThePrunedSurface() {
		// The emitted world and the emitted bytes come from ONE computation: a WIT that
		// still advertised the dropped interfaces would describe a component that does
		// not
		// exist. (WitOracleE2eTest byte-diffs the same text against wasm-tools.)
		WasmLispCompiler compiler = WasmLispCompiler.builder().component(true).build();
		CompileFrontendAccess.compileComponent(compiler, "(print 1)");
		assertThat(compiler.componentWit()).isEqualTo("""
				package root:component;

				world root {
				  import wasi:cli/types@0.3.0;
				  import wasi:cli/stdout@0.3.0;

				  export wasi:cli/run@0.3.0;
				}
				package wasi:cli@0.3.0 {
				  interface types {
				    enum error-code {
				      io,
				      illegal-byte-sequence,
				      pipe,
				    }
				  }
				  interface stdout {
				    use types.{error-code};

				    write-via-stream: func(data: stream<u8>) -> future<result<_, error-code>>;
				  }
				  interface run {
				    run: async func() -> result;
				  }
				}
				""");
	}

	@Test
	void conditionFormsCompileOnWasm() {
		// define-condition (top-level, spliced like defclass), make-condition,
		// typecase-on-conditions, with-slots and signal (unhandled -> nil) all compile;
		// a typed error traps like a plain %error.
		assertThat(compile("""
				(define-condition my-cond (error) ((v :initarg :v)))
				(print (signal "quiet"))
				(print (typecase (make-condition 'my-cond :v 1) (warning 'w) (error 'e) (t 'o)))
				(print (with-slots (v) (make-condition 'my-cond :v 9) v))
				""")).isNotEmpty();
	}

	@Test
	void unwindProtectCompilesInEhMode() {
		// The wasm exception-handling proposal: unwind-protect compiles into
		// a try_table (catch_ref) whose landing runs the cleanups and rethrows. The
		// normal exit goes the same way, so the cleanups stand once; a form without any
		// is its protected form.
		byte[] region = { Instruction.TRY_TABLE, (byte) Type.EQ.code(), 1, Instruction.CATCH_REF, 0, 0 };
		byte[] seven = { Instruction.I32_CONST, (byte) 0xE1, 0x3C }; // 7777
		byte[] module = compile("(unwind-protect (error \"x\") (princ (list 7777)))");
		assertThat(count(module, region)).isOne();
		assertThat(count(module, seven)).isOne();
		assertThat(count(compile("(unwind-protect (princ 7777))"), region)).isZero();
		assertThat(compileComponent("(unwind-protect 1 2)")).isNotEmpty();
	}

	@Test
	void handlerCaseAndIgnoreErrorsCompileInEhMode() {
		assertThat(compile("(handler-case 1 (error (e) 2))")).isNotEmpty();
		assertThat(compile("(ignore-errors 1)")).isNotEmpty();
		assertThat(compileComponent("(handler-case 1 (error (e) 2))")).isNotEmpty();
	}

	@Test
	void ehModeEmitsTagSectionAndPlainModuleDoesNot() {
		// The EH machinery (tag section id 13) is emitted ONLY when the program uses a
		// catching/cleanup form around what can throw; a program without them stays
		// byte-identical to a build that never knew about EH and in particular carries
		// no tag section.
		byte[] plain = compile("(print 1)");
		byte[] eh = compile("(print (ignore-errors (error \"x\")))");
		assertThat(containsSection(plain, 13)).isFalse();
		assertThat(containsSection(eh, 13)).isTrue();
	}

	@Test
	void withStarFormsRideUnwindProtectAndFlipEhMode() {
		// The with-* expansions ride unwind-protect on WASM too (close on EVERY exit,
		// interpreter/JVM parity), so a with-* program
		// flips into EH mode (tag section present) and needs the host's
		// exception-handling proposal (default-on since wasmtime 47) to run.
		byte[] wof = compile("(with-open-file (s \"f.txt\") (read-line s))");
		assertThat(wof).isNotEmpty();
		assertThat(containsSection(wof, 13)).isTrue();
		byte[] wots = compile("(print (with-output-to-string (s) (princ \"x\" s)))");
		assertThat(containsSection(wots, 13)).isTrue();
		assertThat(compile("(with-input-from-string (s \"a\") (read-line s))")).isNotEmpty();
	}

	@Test
	void typedErrorWithLambdaReportCompilesOutsideEhMode() {
		// A :report lambda's rendering rides an internally-generated
		// with-output-to-string; in a module without any literal catching/with-*
		// form it must keep the close-after-body shape and compile WITHOUT the tag
		// section (the gate scans the pre-expansion program).
		byte[] module = compile("""
				(define-condition rep-err (error) ((v :initarg :v :reader rep-err-v))
				  (:report (lambda (c s) (format s "bad ~a" (rep-err-v c)))))
				(error 'rep-err :v 1)
				""");
		assertThat(module).isNotEmpty();
		assertThat(containsSection(module, 13)).isFalse();
	}

	/**
	 * Returns whether the core module contains a top-level section with the given id
	 * (skipping section payloads, so an id byte inside a payload cannot false-match).
	 */
	private static boolean containsSection(byte[] module, int sectionId) {
		int p = 8;
		while (p < module.length) {
			int id = module[p++] & 0xff;
			int size = 0;
			int shift = 0;
			while (true) {
				int b = module[p++] & 0xff;
				size |= (b & 0x7f) << shift;
				if ((b & 0x80) == 0) {
					break;
				}
				shift += 7;
			}
			if (id == sectionId) {
				return true;
			}
			p += size;
		}
		return false;
	}

	@Test
	void fetchInPreview1ModeIsCompileError() {
		assertThatThrownBy(() -> compile("(rontolisp:fetch \"http://x/\")"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("component");
	}

	// This backend has no bfloat16 packed array. A width this backend does not
	// carry has to be REFUSED where the representation is chosen, not misread: there is a
	// TYPE_F32ARR and a TYPE_F64ARR and nothing else, so an unrefused bfloat16 request
	// used to fall through to the general BOXED array and answer different numbers here
	// than on the interpreter -- a wrong number rather than a crash, which is exactly the
	// failure the refusal exists to prevent (.kb/bfloat16.md).
	// A make-array of this width becomes a CALL-TIME signal rather than a compile error,
	// unlike the literal below: vec.lisp's width-dispatching cond carries a bfloat16 arm
	// that every backend compiles, and here it is provably dead (no bfloat16 array can be
	// built or read on this backend at all), so refusing it at compile time fails builds
	// of programs that never name the width -- which is what it did, on two --simd tests,
	// before the shape was changed. So what is asserted is that it COMPILES. The sentence
	// itself is pinned where it is thrown (the literal case below, and
	// NoGcWasmCompilerTest); it cannot be looked for in the module bytes, because a
	// wasm-GC string is emitted as code that builds a $str_bytes array rather than as a
	// contiguous data segment (.kb/wasm-gc-strings.md).
	@Test
	void aBfloat16MakeArrayCompilesToACallTimeSignalOnTheWasmGcBackend() {
		assertThat(compile("(defun f () (make-array 4 :element-type 'bfloat16)) (print (f))")).isNotEmpty();
	}

	// A program that merely CARRIES the width-dispatching arm still compiles: that is the
	// property the call-time shape exists for.
	@Test
	void aProgramThatOnlyCarriesTheBfloat16ArmStillCompilesOnTheWasmGcBackend() {
		assertThat(compile("""
				(defun mk (et n) (if (eq et 'bfloat16)
				                     (make-array n :element-type 'bfloat16)
				                     (make-array n :element-type 'double-float)))
				(print (aref (mk 'double-float 4) 0))
				""")).isNotEmpty();
	}

	@Test
	void quantizeIsRefusedOnTheWasmGcBackendAndTheDeadArmsStillCompile() {
		// The block-quantized weight matrix exists on the interpreter and the JVM only
		// (.kb/quantized-matrix.md): the user-facing operations refuse at compile time.
		assertThatThrownBy(() -> compile("(print (rontolisp:quantize #f(1.0 2.0) 'q8-0))"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("quantized matrices are supported on the interpreter and the JVM only")
			.hasMessageContaining("the wasm-GC backend");
		assertThatThrownBy(() -> compile("(print (rontolisp:dequantize 3 'single-float))"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("quantized matrices are supported on the interpreter and the JVM only");
		// vec.lisp's integer-dot GEMV arm and a reader's make-quantized-matrix are dead
		// arms every backend compiles: a call-time signal, never a compile error, and the
		// predicate they branch on is a constant nil.
		assertThat(compile("""
				(defun f (w x) (vec:matvec w x))
				(print (f #f((1.0 2.0)) #f(1.0 1.0)))
				(print (rontolisp:quantized-matrix-p 3))
				(defun g (dims) (rontolisp:make-quantized-matrix 'q8-0 dims))
				(defun h (m) (rontolisp:quantized-rows m '(0)))
				(print (rontolisp::%quantized-quant 1 2 3))
				""")).isNotEmpty();
	}

	@Test
	void bfloat16LiteralsAreRefusedOnTheWasmGcBackend() {
		assertThatThrownBy(() -> compile("(print #bf16(1.0 2.0))")).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("bfloat16 arrays are supported on the interpreter and the JVM only")
			.hasMessageContaining("the wasm-GC backend");
	}

	@Test
	void httpHandlerInPreview1ModeCompilesToACallTimeError() {
		// In Preview 1 (no --component) the http-handler directive compiles to a
		// CALL-time error stub (the socket policy: the
		// clack-handler-rontolisp shim carries the directive as dead code there,
		// and rejecting it would fail the whole clack graph). The "requires
		// --component" message is pinned end to end by ClackE2eTest's Preview 1
		// leg through handler-case; the component path is exercised in
		// WasmLispCompilerIntegrationTest.
		assertThat(compile("(defun h (r) nil) (rontolisp:http-handler 'h)")).isNotEmpty();
	}

	@Test
	void awaitCompilesInEveryMode() {
		// await compiles in Preview 1 mode too; unlike fetch it is not component-only.
		assertThat(compile("(print (rontolisp:await 42))")).isNotEmpty();
	}

	@Test
	void aLocalBoundOnceCostsTheSuspendSitesThatNeedItNothing() {
		// Ten more awaits cost the same bytes whether twenty locals bound once (and the
		// parameter) are needed after each or not: such a local is stored in the spill
		// array behind its one write, not at every site. Stored at each site, the twenty
		// cost 10 x 20 x 12 bytes more.
		assertThat(awaitsAfterLocals(21, 20) - awaitsAfterLocals(11, 20))
			.isEqualTo(awaitsAfterLocals(21, 0) - awaitsAfterLocals(11, 0));
	}

	// A module of one async function binding LOCALS locals and then awaiting AWAITS
	// times,
	// all of the locals read after the last: its size.
	private int awaitsAfterLocals(int awaits, int locals) {
		StringBuilder bindings = new StringBuilder();
		StringBuilder reads = new StringBuilder();
		for (int i = 0; i < locals; i++) {
			bindings.append("(a%d (+ x %d)) ".formatted(i, i));
			reads.append(" a").append(i);
		}
		return compile("(defvar *f* (rontolisp::%future-new))\n(rontolisp:async-defun f (x)\n  (let (" + bindings
				+ ")\n" + "    (rontolisp:await *f*)\n".repeat(awaits) + "    (list x" + reads
				+ ")))\n(print (rontolisp:await (f 1)))\n").length;
	}

	@Test
	void awaitOfFetchCompilesInComponentMode() {
		assertThat(compileComponent("(print (getf (rontolisp:await (rontolisp:fetch \"http://x/\")) :status))"))
			.isNotEmpty();
		assertThat(compileComponent("(let ((p (rontolisp:fetch \"http://x/\"))) (rontolisp:await p))")).isNotEmpty();
	}

	@Test
	void socketBuiltinsInPreview1ModeAreCallTimeErrors() {
		// Preview 1 has no host sockets, but the call sites compile to CALL-TIME
		// errors (not compile errors) so a spliced library whose socket layer is
		// dead code still builds -- s-sql drags in cl-postgres without ever
		// opening a connection, and the pruner cannot drop cl-postgres'
		// defmethod-anchored socket chain.
		assertThat(compile("(rontolisp:tcp-connect \"127.0.0.1\" 7777)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-listen 7777)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-accept 0)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-local-port 0)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-set-timeout 200 1000)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-peer-address 0)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-peer-port 0)")).isNotEmpty();
		assertThat(compile("(rontolisp:tcp-local-address 0)")).isNotEmpty();
		// The client tls pair too: dexador's request reaches the cl+ssl shim's
		// tls-upgrade on its https branch, which an http:// program never runs.
		assertThat(compile("(rontolisp:tls-connect \"example.com\" 443)")).isNotEmpty();
		assertThat(compile("(rontolisp:tls-upgrade 200 \"example.com\")")).isNotEmpty();
		// And the host's resolver, which no Preview 1 host has either.
		assertThat(compile("(rontolisp::%host-lookup \"localhost\")")).isNotEmpty();
		assertThat(compile("(rontolisp::%host-name-of (rontolisp::%host-local))")).isNotEmpty();
	}

	@Test
	void listenInPreview1ModeIsACallTimeError() {
		// listen was a COMPILE error on Preview 1 until the usocket shim grew
		// wait-for-input (a listen-based poll): the shim is spliced unpruned into
		// every usocket program, so its listen call site is dead code that must
		// still build -- the same policy as the tcp built-ins above. A plain
		// Preview 1 module holds no socket, so a program that calls it on any stream
		// but a string one gets the message at CALL time (catchable under EH mode); a
		// --native module's socket is runner-sockets.lisp's, which asks the runner.
		assertThat(compile("(listen 5)")).isNotEmpty();
	}

	@Test
	void tcpBuiltinsCompileInComponentMode() {
		assertThat(compileComponent("""
				(let* ((listener (rontolisp:tcp-listen 0 "127.0.0.1"))
				       (port (rontolisp:tcp-local-port listener))
				       (client (rontolisp:tcp-connect "127.0.0.1" port))
				       (server (rontolisp:tcp-accept listener)))
				  (write-line "hi" client)
				  (print (read-line server))
				  (close server)
				  (close client)
				  (close listener))
				""")).isNotEmpty();
		// tcp-listen without a host (bind all interfaces) compiles too
		assertThat(compileComponent("(rontolisp:tcp-listen 7777)")).isNotEmpty();
		// tcp-set-timeout resolves against its sockets.lisp defun (a real read
		// deadline, raced against a wasi:clocks timer -- .kb/tcp-sockets.md)
		assertThat(compileComponent("(rontolisp:tcp-set-timeout 200 1000)")).isNotEmpty();
	}

	@Test
	void promotedSocketReadHoistsOutOfADispatchDefunArgument() {
		// In an async context a socket read is promoted to (await (%read-line-future s))
		// while write-line redirects onto the library's %io-write-line dispatch defun, so
		// the await lands in that call's argument. %io-write-line is an ordinary defun
		// whose arguments are all value positions, so the await must hoist to a spine
		// position exactly as it does for a head the rewrite leaves alone (princ below).
		assertThat(compileComponent("""
				(let ((s (rontolisp:tcp-connect "127.0.0.1" 7777)))
				  (write-line (read-line s)))
				""")).isNotEmpty();
		assertThat(compileComponent("""
				(let ((s (rontolisp:tcp-connect "127.0.0.1" 7777)))
				  (princ (read-line s)))
				""")).isNotEmpty();
	}

	@Test
	void tcpWrongArgCountsAreCallTimeProgramErrors() {
		// The component's tcp operators are sockets.lisp defuns with the built-ins' own
		// lambda lists, so a wrong count is judged as the built-in: a program-error
		// when it runs, under the interpreter's name for it, with a compile-time
		// warning (compiler/BuiltinCallArity#builtinShapedDefuns), never a failed
		// compile.
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		try (var _ = ThreadStdio.err(err)) {
			assertThat(compileComponent("(rontolisp:tcp-connect \"127.0.0.1\")")).isNotEmpty();
			assertThat(compileComponent("(rontolisp:tcp-listen)")).isNotEmpty();
			assertThat(compileComponent("(rontolisp:tcp-accept)")).isNotEmpty();
			assertThat(compileComponent("(rontolisp:tcp-local-port 1 2)")).isNotEmpty();
		}
		assertThat(err.toString()).contains("warning: TCP-CONNECT expects 2 arguments, got 1")
			.contains("warning: TCP-LISTEN expects at least 1 argument, got 0")
			.contains("warning: TCP-ACCEPT expects 1 argument, got 0")
			.contains("warning: TCP-LOCAL-PORT expects 1 argument, got 2");
	}

	@Test
	void tcpAddressAccessorsCompileInComponentMode() {
		// REAL on the component now: sockets.lisp reads get-local-address /
		// get-remote-address, so the accessors report actual addresses (the old
		// adapter-era nil stubs are gone).
		assertThat(compileComponent("""
				(let* ((listener (rontolisp:tcp-listen 0 "127.0.0.1"))
				       (client (rontolisp:tcp-connect "127.0.0.1" (rontolisp:tcp-local-port listener))))
				  (print (rontolisp:tcp-peer-address client))
				  (print (rontolisp:tcp-peer-port client))
				  (print (rontolisp:tcp-local-address listener)))
				""")).isNotEmpty();
		assertThat(compileComponent("(rontolisp:tcp-peer-address 1 2)")).isNotEmpty();
	}

	@Test
	void usocketSpliceCompilesInPreview1ModeWithCallTimeSocketErrors() {
		// The usocket shim (usocket.lisp, spliced by UsocketLibrary.process) calls
		// rontolisp:tcp-connect in its defun bodies; on Preview 1 those calls
		// compile to call-time errors -- the same policy as direct tcp use -- so a
		// program that never reaches a socket still builds.
		assertThat(compile("(print (usocket:socket-stream 1))")).isNotEmpty();
		assertThat(compile("(usocket:socket-server \"127.0.0.1\" 0 'usocket:echo-tcp-handler)")).isNotEmpty();
	}

	@Test
	void usocketSpliceCompilesInComponentMode() {
		String program = """
				(usocket:with-socket-listener (listener "127.0.0.1" 0)
				  (usocket:with-client-socket (client stream "127.0.0.1" (usocket:get-local-port listener)
				                               :element-type '(unsigned-byte 8))
				    (write-line "hi" stream)
				    (usocket:with-connected-socket (server (usocket:socket-accept listener))
				      (print (read-line server))
				      (print (usocket:get-peer-address server)))))
				""";
		assertThat(compileComponent(program)).isNotEmpty();
	}

	@Test
	void asyncStdinReadCompilesAsComponent() {
		// The stdin.lisp + stdin-dispatch.lisp splice: read-line in an async body
		// promotes to an await over the wit-imported wasi:cli/stdin stream, bound
		// FROM the fixed import block.
		assertThat(compileComponent("""
				(rontolisp:async-defun main () (print (read-line)))
				(rontolisp:await (main))
				""")).isNotEmpty();
	}

	@Test
	void tcpProgramReadingStdinCompilesAsComponent() {
		// sockets.lisp's dispatchers fall through to the real stdin machinery, so a
		// socket program reading stdin compiles with BOTH splices present (one
		// %io-read-line definition).
		assertThat(compileComponent("""
				(rontolisp:async-defun main ()
				  (let ((l (rontolisp:tcp-listen 7777)))
				    (print (read-line))
				    (close l)))
				(rontolisp:await (main))
				""")).isNotEmpty();
	}

	@Test
	void tlsClientProgramCompilesAsComponentWithWasiTlsImports() {
		// The client tls built-ins under --component are the tls.lisp splice over
		// wit-imported wasi:tls@0.3.0-draft: the component imports BOTH tls
		// instances (types carries the error resource the client results use).
		byte[] component = compileComponent("""
				(let ((s (rontolisp:tcp-connect "127.0.0.1" 8443)))
				  (print (rontolisp:tls-upgrade s "localhost"))
				  (print (rontolisp:tls-connect "127.0.0.1" 8443)))
				""");
		assertThat(componentImportNames(component)).contains("wasi:tls/types@0.3.0-draft",
				"wasi:tls/client@0.3.0-draft");
	}

	@Test
	void tlsFreeSocketComponentImportsNoWasiTls() {
		// The splice is reference-gated: a plain socket program must not grow the
		// wasi:tls imports (they would demand -S tls=y at run time).
		byte[] component = compileComponent("""
				(let ((s (rontolisp:tcp-connect "127.0.0.1" 8080)))
				  (print s))
				""");
		assertThat(componentImportNames(component)).noneMatch(name -> name.startsWith("wasi:tls/"));
	}

	@Test
	void tlsListenIsCompileErrorOnEveryWasmTarget() {
		// PERMANENT: the wasi:tls proposal is client-only by design (no server
		// interface exists in any draft), so the server family stays off every WASM
		// target, --component included.
		assertThatThrownBy(() -> compile("(rontolisp:tls-listen \"ks.p12\" \"pw\" 8443)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("TLS-LISTEN is not supported on any WASM target")
			.hasMessageContaining("no server interface");
		assertThatThrownBy(() -> compileComponent("(rontolisp:tls-listen \"ks.p12\" \"pw\" 8443)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("TLS-LISTEN is not supported on any WASM target")
			.hasMessageContaining("no server interface");
	}

	@Test
	void tlsListenPemIsCompileErrorOnEveryWasmTarget() {
		assertThatThrownBy(() -> compile("(rontolisp:tls-listen-pem \"cert.pem\" \"key.pem\" 8443)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("TLS-LISTEN-PEM is not supported on any WASM target");
		assertThatThrownBy(() -> compileComponent("(rontolisp:tls-listen-pem \"cert.pem\" \"key.pem\" 8443)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("TLS-LISTEN-PEM is not supported on any WASM target");
		// The internal %tls-listen-p12 shape (were the inliner ever run for WASM) also
		// reports as tls-listen-pem.
		assertThatThrownBy(() -> compile("(rontolisp:%tls-listen-p12 \"blob\" \"pw\" 8443)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("TLS-LISTEN-PEM is not supported on any WASM target");
	}

	@Test
	void getenvInServeModeImportsWasiCliEnvironment() {
		// A served handler reads the environment through environment.lisp's wit-imported
		// wasi:cli/environment@0.3.0. The serve import block declares no environment
		// interface (the wasi:http service world carries none -- which is why the
		// preview1 bridge answers environ_* with a zero environment), so the binding
		// joins as an APPENDED USER IMPORT, and the emitted WIT must say so. The
		// `wasmtime serve --env` round trip is
		// WasmLispCompilerIntegrationTest#httpHandlerReadsTheEnvironmentUnderWasmtimeServe.
		String program = """
				(defun handle (env)
				  (list 200 nil (list (or (uiop:getenv "RLENV") "unset"))))
				(rontolisp:http-handler 'handle)
				""";
		WasmLispCompiler compiler = WasmLispCompiler.builder()
			.component(true)
			.optimize(OptimizeLevel.NONE)
			.serve(true)
			.build();
		byte[] component = CompileFrontendAccess.compileComponent(compiler, program);
		assertThat(new String(component, java.nio.charset.StandardCharsets.ISO_8859_1))
			.contains("wasi:cli/environment@0.3.0", "[async-new]body-stream", "wasi_snapshot_preview1");
		assertThat(compiler.componentWit()).contains("import wasi:cli/environment@0.3.0;");
		// The core modules' names for the canonical built-ins and for one another are
		// the component's own, so only that level keeps them.
		byte[] shortened = compileComponent(program);
		assertThat(new String(shortened, java.nio.charset.StandardCharsets.ISO_8859_1))
			.contains("wasi:cli/environment@0.3.0")
			.doesNotContain("[async-new]", "wasi_snapshot_preview1", "cabi_realloc", "async_cb");
	}

	@Test
	void getenvInBaseComponentBindsTheBlocksEnvironmentInstance() {
		// Off serve the import block ALREADY declares wasi:cli/environment (the preview1
		// adapter's own get-environment alias rides it), so the very same binding is
		// lowered FROM the block instead of re-imported: a component importing one
		// interface name twice is invalid. So the emitted world declares the import
		// EXACTLY ONCE -- the unchanged fixed world, with nothing appended for the
		// binding -- and the component still instantiates (the wasmtime leg is
		// WasmLispCompilerIntegrationTest#componentGetenvFromWasiEnvironment).
		WasmLispCompiler compiler = WasmLispCompiler.builder().component(true).build();
		CompileFrontendAccess.compileComponent(compiler, "(print (uiop:getenv \"RLENV\"))");
		String wit = compiler.componentWit();
		assertThat(wit).isNotNull();
		assertThat(wit.split("import wasi:cli/environment@0\\.3\\.0;", -1)).hasSize(2);
	}

	@Test
	void httpHandlerWithFetchCompilesInServeMode() {
		// fetch inside a served handler compiles: serve.lisp and fetch.lisp are spliced
		// together over the wider serve+fetch block (no hand-written adapter); the round
		// trip
		// under `wasmtime serve -S http=y` is exercised in
		// WasmLispCompilerIntegrationTest.
		String program = """
				(rontolisp:async-defun h (env)
				  (list 200 nil
				        (getf (rontolisp:await (rontolisp:fetch "http://127.0.0.1:9/")) :body)))
				(rontolisp:http-handler 'h)
				""";
		assertThat(compileComponent(program, OptimizeLevel.NONE)).isNotEmpty();
	}

	@Test
	void httpHandlerWithTcpCompilesInServeMode() {
		// tcp inside a served handler compiles now: sockets.lisp is one more user WIT
		// import beside the fixed wasi:http surface (the dedicated sockets blob
		// variant and its adapter are gone).
		String program = """
				(defun h (env) (list 200 nil (list "x")))
				(rontolisp:http-handler 'h)
				(rontolisp:tcp-listen 7777)
				""";
		assertThat(compileComponent(program, OptimizeLevel.NONE)).isNotEmpty();
	}

	@Test
	void fetchAndTcpInOneComponentProgramCompiles() {
		// fetch and tcp compose now: both are user WIT imports of different
		// interfaces (wasi:http vs wasi:sockets) on the one base variant.
		assertThat(compileComponent("(rontolisp:fetch \"http://x/\") (rontolisp:tcp-connect \"127.0.0.1\" 7777)"))
			.isNotEmpty();
	}

	@Test
	void fetchWithLiteralUnsupportedMethodIsCompileError() {
		// A method outside the supported set is rejected at compile time (only literal
		// methods are checked; a runtime-computed one signals at the fetch call).
		assertThatThrownBy(() -> compileComponent("(rontolisp:fetch \"http://x/\" (list :method \"CONNECT\"))"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("unsupported method");
		assertThatThrownBy(() -> compileComponent("(rontolisp:fetch \"http://x/\" '(:method \"FOO\"))"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("unsupported method");
	}

	@Test
	void fetchWithSupportedMethodsAndBodyCompilesInComponentMode() {
		// literal GET (any case), the other supported methods, a request :body, and a
		// runtime-computed options value all compile
		assertThat(compileComponent("(rontolisp:fetch \"http://x/\" (list :method \"get\"))")).isNotEmpty();
		assertThat(compileComponent("(rontolisp:fetch \"http://x/\" (list :method \"POST\" :body \"data\"))"))
			.isNotEmpty();
		assertThat(compileComponent("(rontolisp:fetch \"http://x/\" '(:method \"DELETE\"))")).isNotEmpty();
		assertThat(compileComponent("(let ((opts (list :method \"PUT\"))) (rontolisp:fetch \"http://x/\" opts))"))
			.isNotEmpty();
	}

	@Test
	void componentModeEmitsComponentPreamble() {
		// Component preamble: magic "\0asm" then version 0x000d, layer 0x0001.
		byte[] component = compileComponent("(print (+ 1 2))");
		assertThat(component[0]).isEqualTo((byte) 0x00);
		assertThat(component[1]).isEqualTo((byte) 'a');
		assertThat(component[2]).isEqualTo((byte) 's');
		assertThat(component[3]).isEqualTo((byte) 'm');
		assertThat(component[4]).isEqualTo((byte) 0x0d);
		assertThat(component[5]).isEqualTo((byte) 0x00);
		assertThat(component[6]).isEqualTo((byte) 0x01);
		assertThat(component[7]).isEqualTo((byte) 0x00);
	}

	@Test
	void componentModeWrapsAndExceedsCoreModule() {
		// The component embeds the core module plus the memory/adapter modules and
		// wiring,
		// so it is strictly larger than the Preview 1 core module for the same program.
		assertThat(compileComponent("(print (+ 1 2))").length).isGreaterThan(compile("(print (+ 1 2))").length);
	}

	@Test
	void componentModeDeclaresWasiCliRunExport() {
		// The assembled component must export the wasi:cli/run interface so `wasmtime
		// run`
		// can drive it.
		byte[] component = compileComponent("(print 1)");
		assertThat(new String(component, java.nio.charset.StandardCharsets.ISO_8859_1)).contains("wasi:cli/run@0.3.0");
	}

	@Test
	void defaultModeEmitsCoreModulePreamble() {
		// magic "\0asm", then version 1
		assertThat(compile("(print 1)")).startsWith(0x00, 'a', 's', 'm', 0x01, 0x00, 0x00, 0x00);
	}

	@Test
	void wasmContainsTypeSection() {
		byte[] wasm = compile("(print 1)");
		assertThat(containsSectionId(wasm, 0x01)).isTrue();
	}

	@Test
	void wasmContainsRecTypeGroup() {
		// The UNOPTIMIZED module: the shaker now retires a rec group whose last user was
		// a dead GLOBAL, and `(print 1)` declares no top-level variable, so the shaken
		// module carries none at all -- the group's last citation was the initializer of
		// a global nothing read.
		byte[] wasm = compileUnshaken("(print 1)");
		// rec group marker 0x4E should be present in the type section
		assertThat(containsByte(wasm, (byte) 0x4E)).isTrue();
	}

	@Test
	void wasmContainsExportSection() {
		byte[] wasm = compile("(print 1)");
		String wasmStr = new String(wasm);
		assertThat(wasmStr).contains("memory");
		assertThat(wasmStr).contains("_start");
	}

	@Test
	void wasmContainsImportSection() {
		byte[] wasm = compile("(print 1)");
		String wasmStr = new String(wasm);
		assertThat(wasmStr).contains("wasi_snapshot_preview1");
	}

	@Test
	void wasmContainsGcInstructions() {
		byte[] wasm = compile("(+ 1 2)");
		// GC prefix byte 0xFB should be present (for i31.get_s, ref.i31, etc.)
		assertThat(containsByte(wasm, (byte) 0xFB)).isTrue();
	}

	private boolean containsSectionId(byte[] wasm, int sectionId) {
		// Section IDs appear after the 8-byte header
		for (int i = 8; i < wasm.length; i++) {
			if ((wasm[i] & 0xFF) == sectionId) {
				return true;
			}
		}
		return false;
	}

	private boolean containsByte(byte[] wasm, byte target) {
		for (byte b : wasm) {
			if (b == target) {
				return true;
			}
		}
		return false;
	}

	@Test
	void jsonOpsCompileInEveryMode() {
		// The spliced JSON library's entry points over the native codec compile in
		// Preview 1, component and no-WASI modes.
		String source = "(print (rontolisp:json-stringify (rontolisp:json-parse \"{\\\"a\\\": [1, 2.5]}\")))";
		assertThat(compile(source)).isNotEmpty();
		assertThat(compileComponent(source)).isNotEmpty();
		assertThat(compile(new WasmSourceCompiler().noWasi(true), source)).isNotEmpty();
		// a transport's head (http-reactor.lisp's envelope) holds no instance: written
		// without the instance's arm unless the program names json-stringify itself,
		// where the two share the program's serializer
		String head = "(print (rontolisp::%json-stringify-head (rontolisp:json-parse \"[1, \\\"a\\\"]\")))";
		for (String program : List.of(head, head + source)) {
			List<LispVal> forms = CompileFrontendAccess.corpus(program, Features.WASM, true, true);
			String printed = forms.get(forms.size() - (program.equals(head) ? 1 : 2)).print();
			assertThat(printed)
				.contains(program.equals(head) ? "RONTOLISP::%JSON-NATIVE-HEAD" : "RONTOLISP::%JSON-NATIVE-STRINGIFY");
			assertThat(compile(new WasmSourceCompiler().noWasi(true), program)).isNotEmpty();
		}
	}

	@Test
	void linalgOpsCompileInEveryMode() {
		// The spliced linalg library compiles in Preview 1 and component modes (it is
		// plain Lisp source over the array built-ins, so no backend-specific lowering
		// is involved).
		String source = "(print (linalg:solve (linalg:from-list '((2 1) (1 3))) (linalg:from-list '(3 5))))";
		assertThat(compile(source)).isNotEmpty();
		assertThat(compileComponent(source)).isNotEmpty();
	}

	@Test
	void linalgSingleFloatCompilesInEveryMode() {
		// Single-float (#f) linalg output compiles in Preview 1 and component
		// modes. Every linalg::%la-make branch takes a literal :element-type, so the
		// wasm-GC backend picks the TYPE_F32ARR/F64ARR repr statically (no reader
		// conditional needed -- unlike the earlier vec::%make-like assumption, wasm-GC
		// produces #f directly).
		String source = "(print (linalg:sub (linalg:ones '(2 2) :element-type 'single-float) "
				+ "(linalg:full '(2 2) 0.5 :element-type 'single-float)))";
		assertThat(compile(source)).isNotEmpty();
		assertThat(compileComponent(source)).isNotEmpty();
	}

	@Test
	void linalgCarriesTheBfloat16ArmOnThisBackendWithoutRefusingAtCompileTime() {
		// linalg::%la-make grew a third branch when linalg: took the width (2026-09-06),
		// and this backend has no bfloat16 array. The branch is therefore a DEAD arm
		// spliced into every wasm program that touches linalg: -- so it must lower to
		// WasmArrayCompiler's call-time signal, exactly as vec::%make's does, and NOT to
		// a compile error. A compile error here would fail every wasm-GC linalg build,
		// which is the failure the call-time shape exists to prevent.
		String program = "(print (linalg:sum (linalg:arange 4)))";
		assertThat(compile(program)).isNotEmpty();
		assertThat(compileComponent(program)).isNotEmpty();
		// Asking for the width by name compiles too, and signals at the call. (A #bf16
		// LITERAL is still a compile error -- see
		// bfloat16LiteralsAreRefusedOnTheWasmGcBackend
		// -- because there the representation is chosen at compile time, not at a call.)
		String asks = "(print (linalg:zeros '(2) :element-type 'bfloat16))";
		assertThat(compile(asks)).isNotEmpty();
	}

	@Test
	void urlOpsCompileInEveryMode() {
		// The spliced URL library compiles in Preview 1 and component modes (it is
		// plain Lisp source, so no backend-specific lowering is involved).
		String source = "(print (rontolisp:query-param (rontolisp:url-query \"/get?q=%E3%81%82\") \"q\"))";
		assertThat(compile(source)).isNotEmpty();
		assertThat(compileComponent(source)).isNotEmpty();
	}

	// --- --simd: v128 kernels over GC (array (mut v128)) packed arrays ----------------

	private static byte[] compileVec(String source, boolean simd) {
		return compile(new WasmSourceCompiler().simd(simd).optimize(OptimizeLevel.NONE), source);
	}

	@Test
	void simdEmitsV128LocalsAndTheDefaultBuildDeclaresNone() {
		// The dead-flag guard. Correctness alone cannot prove the interception fired: a
		// --simd module computes exactly what the scalar vec.lisp defuns do. A v128 local
		// can only come from a lane loop, and local declarations are the one part of a
		// code section that decodes without a full opcode walker (an opcode-byte scan
		// false-positives on immediates), so assert on those. The runnable half of the
		// guard is in WasmLispCompilerIntegrationTest: a --simd module is REJECTED by a
		// wasmtime with the SIMD proposal turned off, a default one runs.
		String source = "(print (vec:dot (vec:ones 5) (vec:ones 5)))";
		assertThat(declaresV128Local(compileVec(source, true))).as("v128 locals in the --simd kernels").isTrue();
		assertThat(declaresV128Local(compileVec(source, false))).as("no v128 local in the default wasm-GC module")
			.isFalse();
	}

	@Test
	void simdAppendsExactlyTheVecTypeBlockAndTheVecAndLinalgFunctionBlocks() {
		// --simd appends its four types AFTER the last fixed one (TYPE_F32ARR) and its
		// two function blocks after the last fixed function, so every fixed TYPE_*/FUNC_*
		// index
		// -- and with it the byte-identical component blobs -- keeps its value, and only
		// the export/import wrapper bases and FUNC_USER_BASE shift. The default module's
		// type section is a strict PREFIX of the --simd one: an (array (mut v128)) type
		// needs the SIMD proposal, so it must not appear unless --simd asked for it.
		String source = "(print (aref #d(1.0 2.0 3.0) 1))";
		byte[] scalar = compileVec(source, false);
		byte[] simd = compileVec(source, true);
		byte[] scalarTypes = typeSectionEntries(scalar);
		byte[] simdTypes = typeSectionEntries(simd);
		assertThat(typeSectionCount(simd) - typeSectionCount(scalar)).as("--simd appends four type entries")
			.isEqualTo(WasmLispCompiler.SIMD_TYPE_COUNT);
		assertThat(simdTypes).as("the default types are a prefix of the --simd types").startsWith(scalarTypes);
		// The four appended entries, in TYPE_V128ARR .. TYPE_V_SET order.
		byte[] appended = Arrays.copyOfRange(simdTypes, scalarTypes.length, simdTypes.length);
		// Every reference below is `(ref null eq)` written in its one-byte form (0x6D IS
		// `eqref`), and the struct is a bare `structtype` -- the format's own spelling of
		// `sub final` with no supertype, so it is still FINAL
		// (.kb/wasm-gc-final-types.md, .kb/wasm-shortest-encoding.md).
		assertThat(appended).isEqualTo(new byte[] {
				// TYPE_V128ARR: (array (mut v128)) -- the type that needs the SIMD
				// proposal
				0x5E, 0x7B, 0x01,
				// TYPE_VBLOCK: rec { struct {i32, i32, eqref} }
				0x4E, 0x01, 0x5F, 0x03, 0x7F, 0x00, 0x7F, 0x00, 0x6D, 0x00,
				// TYPE_V_GET: (func (param eqref i32) (result f64))
				0x60, 0x02, 0x6D, 0x7F, 0x01, 0x7C,
				// TYPE_V_SET: (func (param eqref i32 f64) (result f64))
				0x60, 0x03, 0x6D, 0x7F, 0x7C, 0x01, 0x7C });
		// --simd emits TWO function blocks: the vec: kernels, then the linalg: ones.
		// Both are absent from a default module -- this delta is the only
		// structural guard that a build without the flag stays byte-identical to one that
		// never knew about it, so it must count BOTH blocks rather than be relaxed.
		assertThat(functionCount(simd) - functionCount(scalar)).as("the vec: block plus the linalg: block")
			.isEqualTo(WasmVecSimdRuntimeBuilder.FUNC_COUNT + WasmLinalgSimdRuntimeBuilder.FUNC_COUNT);
		// The linalg: block sits immediately after the vec: one, and the user defuns
		// after
		// both, so every fixed FUNC_* index below FUNC_USER_BASE keeps its value.
		assertThat(WasmLispCompiler.linalgFuncBase())
			.isEqualTo(WasmLispCompiler.FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.FUNC_COUNT);
		assertThat(new WasmLispCompiler().userFuncBase()).isEqualTo(WasmLispCompiler.FUNC_USER_BASE);
		assertThat(WasmLispCompiler.builder().optimize(OptimizeLevel.NONE).simd(true).build().userFuncBase())
			.isEqualTo(WasmLispCompiler.FUNC_USER_BASE + WasmVecSimdRuntimeBuilder.FUNC_COUNT
					+ WasmLinalgSimdRuntimeBuilder.FUNC_COUNT);
	}

	@Test
	void onlyAModuleThatCanAskALineStartKeepsThem() {
		// A compiled _fresh_line_stream call allocates the table's global, and that is
		// what gives the writes their bookkeeping. Standard output's own flag needs none,
		// and a statement's answer keeps nothing of the symbol t.
		int writes = globalCount(compileUnshaken("(defun f (s) (format s \"x\")) (print #'f)"));
		assertThat(globalCount(compileUnshaken("(defun f (s) (format s \"~&x\")) (print #'f)"))).isEqualTo(writes + 1);
		assertThat(globalCount(compileUnshaken("(defun f (s) (format s \"x\") (fresh-line s)) (print #'f)")))
			.isEqualTo(writes + 1);
		assertThat(globalCount(compileUnshaken("(defun f (s) (format s \"x\") (fresh-line)) (print #'f)")))
			.isEqualTo(writes);
		assertThat(functionCount(compile("(princ \"x\") (fresh-line)")))
			.isEqualTo(functionCount(compile("(princ \"x\")")));
		assertThat(functionCount(compile("(princ \"x\") (print (fresh-line))")))
			.isGreaterThan(functionCount(compile("(princ \"x\") (print nil)")));
	}

	// The number of entries in the global section (id 6).
	private static int globalCount(byte[] module) {
		return readUleb(section(module, 6), new int[] { 0 });
	}

	@Test
	void theP1StreamBlockRidesOnlyAStreamCreatingModule() {
		// TYPE_P1_STREAM and the two _p1_stream_* runtime functions are emitted exactly
		// when the program names rontolisp::%stream-new -- their one producer -- so every
		// other module stays byte-identical to a build that never knew about streams. The
		// type goes in the slot the async block would take (the two never coexist) and
		// before the instance one, so the plain module's type section stays a strict
		// PREFIX of the stream module's.
		String withoutStream = """
				(defun rd () nil)
				(defun cl () nil)
				(defvar *s* (cons #'rd #'cl))
				(print (rontolisp:streamp *s*))
				""";
		String withStream = """
				(defun rd () nil)
				(defun cl () nil)
				(defvar *s* (rontolisp::%stream-new #'rd #'cl))
				(print (rontolisp:streamp *s*))
				""";
		byte[] plain = compileUnshaken(withoutStream);
		byte[] stream = compileUnshaken(withStream);
		assertThat(typeSectionCount(stream) - typeSectionCount(plain)).as("TYPE_P1_STREAM, and nothing else")
			.isEqualTo(1);
		assertThat(typeSectionEntries(stream)).as("the plain types are a prefix of the stream module's")
			.startsWith(typeSectionEntries(plain));
		assertThat(functionCount(stream) - functionCount(plain)).as("_p1_stream_read + _p1_stream_close")
			.isEqualTo(WasmP1StreamRuntimeBuilder.FUNC_COUNT);
	}

	@Test
	void simdComposesWithComponentAndOptimize() {
		// --simd is orthogonal to the output mode: the packed arrays are ordinary GC
		// objects, so a component core needs no extra pages, and the tree shaker decodes
		// the 0xFD prefix (including v128.const and i8x16.shuffle's 16 immediate bytes).
		String source = "(print (vec:sum (vec:matvec #d((1.0 2.0) (3.0 4.0)) #d(5.0 6.0))))";
		assertThat(compile(new WasmSourceCompiler().component(true).simd(true).optimize(OptimizeLevel.NONE), source))
			.isNotEmpty();
		assertThat(compile(new WasmSourceCompiler().simd(true).optimize(OptimizeLevel.DEFAULT), source)).isNotEmpty();
	}

	// --- minimal module reader (sections + code-section local declarations) -----------

	// The payload of the given section id, or an empty array when absent.
	private static byte[] section(byte[] module, int wanted) {
		int[] p = { 8 }; // past the magic + version
		while (p[0] < module.length) {
			int id = module[p[0]++] & 0xFF;
			int size = readUleb(module, p);
			if (id == wanted) {
				byte[] payload = new byte[size];
				System.arraycopy(module, p[0], payload, 0, size);
				return payload;
			}
			p[0] += size;
		}
		return new byte[0];
	}

	// The number of entries in the function section (id 3).
	private static int functionCount(byte[] module) {
		return readUleb(section(module, 3), new int[] { 0 });
	}

	// The number of entries in the type section (id 1). A rec group counts as one entry
	// even when it declares several type indices.
	private static int typeSectionCount(byte[] module) {
		return readUleb(section(module, 1), new int[] { 0 });
	}

	// The type section (id 1) with its leading entry count stripped, so two sections can
	// be compared for a common prefix.
	private static byte[] typeSectionEntries(byte[] module) {
		byte[] payload = section(module, 1);
		int[] p = { 0 };
		readUleb(payload, p);
		return Arrays.copyOfRange(payload, p[0], payload.length);
	}

	// Whether any function body in the code section (id 10) declares a v128 local. The
	// local declarations are a decodable prefix of each body -- unlike its instructions,
	// which need a full opcode walker to scan safely.
	private static boolean declaresV128Local(byte[] module) {
		byte[] code = section(module, 10);
		int[] p = { 0 };
		int bodies = readUleb(code, p);
		for (int i = 0; i < bodies; i++) {
			int size = readUleb(code, p);
			int end = p[0] + size;
			int groups = readUleb(code, p);
			for (int g = 0; g < groups; g++) {
				readUleb(code, p); // the group's local count
				int valType = code[p[0]++] & 0xFF;
				if (valType == 0x7B) { // v128
					return true;
				}
				if (valType == 0x63 || valType == 0x64) { // (ref null ht) / (ref ht)
					readUleb(code, p);
				}
			}
			p[0] = end;
		}
		return false;
	}

	@Test
	void theSizeLevelShrinksTheModuleAndTheDefaultLevelIsTheBareFlag() {
		// The Docker-free half of the level's coverage (behavior parity under wasmtime
		// is WasmLispCompilerIntegrationTest's). Two things are pinned here: an
		// integer-hot program is SMALLER at --optimize=size, because the fused sites
		// that emit their tree twice are gone; and DEFAULT is byte-for-byte what the
		// bare --optimize has always emitted, which is the whole reason the flag took a
		// value instead of growing a second flag. Every site here can bail (the
		// parameters are boxed leaves, acc and i shadowed locals), so each keeps its
		// fallback: a site that cannot bail emits none, and an accumulator masked at its
		// root (an exact local) once made this program smaller at the default level
		// (2807 bytes against 2922, 2026-11-09).
		String program = """
				(defun rol32d (x s) (logand (logior (ash x s) (ash x (- s 32))) 4294967295))
				(defun mixd (a b)
				  (let ((acc 0) (i 0))
				    (tagbody top
				      (setq acc (+ (logand (rol32d acc 7) 65535) (* a b) i))
				      (setq i (+ i 1))
				      (if (< i 64) (go top)))
				    acc))
				(print (mixd 12345 6789))
				""";
		byte[] none = compile(program, OptimizeLevel.NONE);
		byte[] fast = compile(program);
		byte[] small = compile(program, OptimizeLevel.SIZE);
		assertThat(fast.length).isLessThan(none.length);
		assertThat(small.length).isLessThan(fast.length);
		// A Java int's operations: masked signed fields over trusted 32-bit leaves. Each
		// fused site has nothing to bail on and is one i64 operation, where the
		// per-operation path calls into the bignum-capable helpers and keeps them, so the
		// size level takes the fused one (3299 bytes against 1044, 2026-11-25).
		String ints = """
				(defun add32 (a b)
				  (%mask-signed-field 32 (+ (the (signed-byte 32) a) (the (signed-byte 32) b))))
				(defun hash32 (h c)
				  (%mask-signed-field 32
				    (+ (%mask-signed-field 32 (* (the (signed-byte 32) h) 31)) (the (signed-byte 32) c))))
				(print (add32 2147483647 1))
				(print (hash32 (hash32 (hash32 0 104) 105) 2147483647))
				""";
		assertThat(compile(ints, OptimizeLevel.SIZE)).hasSizeLessThanOrEqualTo(compile(ints).length);
		// A step over a byte, whose range says the int holds it, keeps the int's sign
		// extension at the size level: the operation, the extension and the box are the
		// run every int step shares, a call, and two functions the same but for the call
		// are one. Without it long+ and long- were two: 6,029 bytes at the size level
		// where it had 5,956 (5,710 since, 5,949 at the default one, 2026-12-26).
		String step = "(%%mask-signed-field 32 (%s (the (signed-byte %d) x) 1))";
		StringBuilder steps = new StringBuilder();
		for (String op : List.of("+", "-")) {
			steps.append("""
					(defun long%1$s (x s)
					  (case s
					    (0 (list x s)) (1 (vector s x)) (2 (list s s x)) (3 (vector x x s)) (4 (cons x s))
					    (5 (list (vector x) s)) (t (let ((v %2$s)) (list v (vector v s))))))
					(print (long%1$s 1 9))
					""".formatted(op, step.formatted(op, 8)));
			List<String> uses = List.of("(list %s)", "(vector %s)", "(cons x %s)", "(list x %s)", "(vector x %s)",
					"(cons %s x)", "(list %s x)", "(vector %s x)", "(list x x %s)", "(vector x x %s)");
			for (int i = 0; i < uses.size(); i++) {
				steps.append("(defun use%1$s%2$d (x) %3$s) (print (use%1$s%2$d 1))%n".formatted(op, i,
						uses.get(i).formatted(step.formatted(op, 32))));
			}
		}
		assertThat(compile(steps.toString(), OptimizeLevel.SIZE))
			.hasSizeLessThanOrEqualTo(compile(steps.toString(), OptimizeLevel.DEFAULT).length);
		// A declared fixnum binding read only in comparisons keeps its raw value at the
		// size level too: each comparison is one i64 compare where the same binding
		// without the declaration calls the generic comparison wrapper.
		String compared = """
				(defun grade (x)
				  (let ((i x))
				    %s
				    (list (if (< i 100) 1 0) (if (< i 200) 1 0) (if (< i 300) 1 0)
				          (if (< i 400) 1 0) (if (< i 500) 1 0) (if (< i 600) 1 0)
				          (if (< i 700) 1 0) (if (< i 800) 1 0) (if (< i 900) 1 0)
				          (if (< i 1000) 1 0) (if (< i 1100) 1 0) (if (< i 1200) 1 0))))
				(print (grade 42))
				""";
		String declaredAtSize = compared.formatted("(declare (type (integer 0 1000) i))");
		String undeclaredAtSize = compared.formatted("");
		assertThat(compile(declaredAtSize, OptimizeLevel.SIZE).length)
			.isLessThan(compile(undeclaredAtSize, OptimizeLevel.SIZE).length);
		// At the default level a declared variable nothing assigns is computed with raw
		// and handed on in the box it came in, and a number the body made in the one box
		// it is made for all: 5 bytes an element of the list, where each was 25 with a
		// box made again (2026-12-26).
		String handedOn = """
				(defun spread (a)
				  (declare (type (signed-byte 32) a))
				  (let ((b (+ a 1)))
				    (declare (type (signed-byte 33) b))
				    (list (* b 3) (- b 7) (logxor b 5) (+ b 9) (* a 3) (- a 7) %s)))
				(dotimes (i 3) (print (spread (- 2147483647 i))))
				""";
		for (String number : List.of("a", "b")) {
			assertThat(compile(handedOn.formatted("%1$s %1$s %1$s".formatted(number))).length
					- compile(handedOn.formatted("%1$s %1$s".formatted(number))).length)
				.isLessThanOrEqualTo(6);
		}
		// What a call hands to a function that computes with it, and what the function
		// answers, are the numbers (.kb/wasm-unboxed-locals.md, "An integer handed on as
		// a number"): 12 bytes a call, 53 with a box made and read each way (2027-01-01).
		String called = """
				(defun mixed (h n)
				  (declare (type (signed-byte 64) h) (type (signed-byte 32) n))
				  (if (= n 0)
				      (%%mask-signed-field 64 (* h h))
				      (mixed (%%mask-signed-field 64 (+ (* h 31) n)) (%%mask-signed-field 32 (- n 1)))))
				(defun steps (s)
				  (declare (type (signed-byte 64) s))%s
				  s)
				(dotimes (i 3) (print (steps i)))
				""";
		String call = """

				(setq s (%mask-signed-field 64
				          (+ s (the (signed-byte 64) (mixed (%mask-signed-field 64 (* s 7)) 5)))))""";
		assertThat(compile(called.formatted(call.repeat(4))).length - compile(called.formatted(call.repeat(3))).length)
			.isLessThanOrEqualTo(14);
		// A function whose head declares (optimize (speed 0)) is written for its bytes at
		// the speed levels, as CLHS asks of speed 0; at the size levels every function
		// is, and the declaration changes nothing. The head is the function's own
		// whatever its parameters: a keyword's stands behind the let* that binds it.
		String hot = """
				(defun rol32d (x s) (logand (logior (ash x s) (ash x (- s 32))) 4294967295))
				(defun mixd (a %s)
				  %s
				  (let ((acc 0) (i 0))
				    (tagbody top
				      (setq acc (+ (logand (rol32d acc 7) 65535) (* a b) i))
				      (setq i (+ i 1))
				      (if (< i 64) (go top)))
				    acc))
				(print (mixd 12345 %s 6789))
				""";
		for (List<String> second : List.of(List.of("b", ""), List.of("&key (b 3)", ":b"))) {
			String speedZero = hot.formatted(second.get(0), "(declare (optimize (speed 0)))", second.get(1));
			String noDeclaration = hot.formatted(second.get(0), "", second.get(1));
			for (OptimizeLevel level : List.of(OptimizeLevel.DEFAULT, OptimizeLevel.NONE)) {
				assertThat(compile(speedZero, level).length).isLessThan(compile(noDeclaration, level).length);
			}
			assertThat(compile(speedZero, OptimizeLevel.SIZE)).isEqualTo(compile(noDeclaration, OptimizeLevel.SIZE));
		}
		// A run of instructions it repeats is a function, as at the size levels, and a
		// place of it a call.
		String nested = """
				(defun nested (s x)
				  (declare (optimize (speed 0)))%s
				  s)
				(dotimes (i 3) (print (nested (list i) 1)) (print (nested (list i 2) 3)))
				""";
		String again = "\n  (setq s (list s (* 31 (length s)) x))";
		assertThat(
				compile(nested.formatted(again.repeat(5))).length - compile(nested.formatted(again.repeat(4))).length)
			.isLessThanOrEqualTo(16);
		// A declared variable is read as a number in a do's end test too: the loop is the
		// while it stands for, where it had a second copy for a limit of any type.
		String counted = """
				(defun told (x) (print x))
				(defun count-to (a)
				  (let ((n (length (read-line *standard-input* nil a))))
				    (declare (type (signed-byte 31) n))
				    %s))
				(count-to "ab")
				""";
		assertThat(compile(counted.formatted("(do ((k 0 (+ k 1))) ((>= k n) nil) (told k))")))
			.isEqualTo(compile(counted.formatted("""
					(let ((k 0))
					  (while (not (>= k n)) (told k) (setq k (+ k 1)))
					  nil)""")));
	}

	@Test
	void aFunctionThatOnlyHandsItsParametersOnIsNoneAtTheOptimizingLevels() {
		// A defun's closure environment stands in front of its parameters, so handing
		// them on is a forwarder only once the parameter no body reads is gone.
		String program = """
				(defun work (x) (if (consp x) (list (car x) x) (vector x x)))
				(defun hand (x) (work x))
				(print (list (%1$s 1) (%1$s (list 2)) (%1$s "3")))
				""";
		for (OptimizeLevel level : List.of(OptimizeLevel.DEFAULT, OptimizeLevel.SIZE)) {
			assertThat(compile(program.formatted("hand"), level)).isEqualTo(compile(program.formatted("work"), level));
		}
	}

	@Test
	void aFunctionCalledOnceIsPartOfItsCallerAtTheSizeLevel() {
		// More bytes than the move in front of the shake takes.
		String body = "(if (consp x) (list (car x) (cdr x) x (list x x) (vector x (car x))) (vector x (list x x)))";
		String program = "(defun twice (x) (list %s x)) (print (twice (list 1 2))) (print (twice 3))";
		assertThat(compile("(defun work (x) " + body + ")" + program.formatted("(work x)"), OptimizeLevel.SIZE))
			.isEqualTo(compile(program.formatted(body), OptimizeLevel.SIZE));
	}

	@Test
	void theRuntimesFunctionsAndTheOnesAPassMadeKeepTheirBodiesAtTheSizeLevel() throws Exception {
		// One import, then the compiler's functions 0 to 5 at the indices 1 to 6 of the
		// emitted module, and at 7 a function a pass appended in front of the shake. The
		// compiler's 0 and 1 are the runtime's own and 3 is a start-up image's; the shake
		// dropped 2 and gave 4 the body of 0.
		int[] remap = { 0, 1, 2, -1, 3, 1, 5, 4 };
		java.util.function.IntPredicate runtime = f -> f < 2 || f == 3;
		java.util.function.IntPredicate whole = WasmLispCompiler.keptWhole(remap, 1, 7, runtime);
		// Whole: the import, the runtime's two (the first although a user function
		// shares its body), the image's, the pass's, and one a later pass appends. Not
		// whole: the user function left.
		assertThat(java.util.stream.IntStream.range(0, 7).filter(whole::test).boxed()).containsExactly(0, 1, 2, 3, 4,
				6);
		// Where the shake renumbered nothing the indices are the emitted module's.
		java.util.function.IntPredicate unmoved = WasmLispCompiler.keptWhole(null, 1, 7, runtime);
		assertThat(java.util.stream.IntStream.range(0, 9).filter(unmoved::test).boxed()).containsExactly(0, 1, 2, 4, 7,
				8);
		// The image's functions are known by their names: every function the decoder
		// defines carries the prefix.
		String decoder;
		try (java.io.InputStream in = WasmLispCompilerTest.class
			.getResourceAsStream("/am/ik/rontolisp/eval/startup-image.lisp")) {
			decoder = new String(java.util.Objects.requireNonNull(in).readAllBytes(),
					java.nio.charset.StandardCharsets.UTF_8);
		}
		List<String> defined = java.util.regex.Pattern.compile("^\\(defun\\s+(\\S+)", java.util.regex.Pattern.MULTILINE)
			.matcher(decoder)
			.results()
			.map(m -> m.group(1).toUpperCase(java.util.Locale.ROOT))
			.toList();
		assertThat(defined).isNotEmpty()
			.allMatch(name -> name.startsWith(am.ik.rontolisp.LispNames.STARTUP_IMAGE_PREFIX));
	}

	@Test
	void aStartUpImagesInstanceMakerIsATableThoughItsTailsAreSettled() {
		// WasmStartupDecoder reads the tags off the halves the image's writer makes, and
		// in a program with a multiple-value consumer -- every Java program -- each tail
		// clears the channel around its instance. A shape it does not read is compiled as
		// it stands, without a word: some 30 B a tag, 56 KB of Spring Boot's Worker. Two
		// tags hardly pay for the table itself, so four.
		String program = """
				(defstruct sta a)
				(defstruct stb a b)
				(defstruct stc a b c)
				(defstruct std a b c d)
				(defun rontolisp::%startup-new (k)
				  (if (< k 2)
				      (if (< k 1) (%obj-new '|%struct-STA|) (%obj-new '|%struct-STB|))
				      (if (< k 3) (%obj-new '|%struct-STC|) (%obj-new '|%struct-STD|))))
				(print (multiple-value-list (rontolisp::%startup-new 1)))
				""";
		assertThat(compile(program).length)
			.isLessThan(compile(program.replace("%startup-new", "%startup-nex")).length - 40);
	}

	@Test
	void aConsAccessSiteIsOneCallAtTheSizeLevelAndReadsAPlainLocalInPlaceOtherwise() {
		// The three spellings of a (car x) site (.kb/cons-access-runtime.md), pinned as
		// byte budgets on one site in statement position (its value dropped): under
		// --optimize=size the operand plus one call of the shared _car body; at the
		// default level the 17-byte inline shape, reading a plain local operand where
		// it lives -- it used to spill into a fresh temp first, 4 bytes and a local per
		// site that nothing else read; a computed operand still needs that temp. The
		// sites read a parameter each, the x of the operand: what has been read of one
		// is not computed again where no instruction of the module stores a car or a cdr
		// (.kb/optimize-dead-code-elimination.md, "A value computed again, computed
		// once").
		assertThat(marginalConsSiteBytes(OptimizeLevel.SIZE, "x")).isLessThanOrEqualTo(6);
		assertThat(marginalConsSiteBytes(OptimizeLevel.DEFAULT, "x")).isLessThanOrEqualTo(18);
		assertThat(marginalConsSiteBytes(OptimizeLevel.DEFAULT, "(cdr x)")).isBetween(19, 36);
		assertThat(marginalConsSiteBytes(OptimizeLevel.DEFAULT, "(cdr (cdr a))")).isLessThanOrEqualTo(2);
		// (second x) is (car (nthcdr 1 x)), and a small literal count is that many cdrs:
		// two calls. By any other count it is a call too, of the walk; at the default
		// level a loop at the site, whose raw counter a literal count starts unchecked.
		assertThat(marginalConsSiteBytes(OptimizeLevel.SIZE, "(nthcdr 1 x)")).isLessThanOrEqualTo(9);
		assertThat(marginalConsSiteBytes(OptimizeLevel.SIZE, "(nthcdr (car x) x)")).isLessThanOrEqualTo(12);
		// The steps of a larger literal count are a call of the walk where the program
		// holds it anyway, and steps where it does not.
		assertThat(compileConsSites(OptimizeLevel.SIZE,
				"(nthcdr 5 (nthcdr (car x) (nthcdr 9 (nthcdr (car (cdr x)) x))))", 1).length)
			.isLessThanOrEqualTo(
					compileConsSites(OptimizeLevel.SIZE, "(nthcdr (car x) (nthcdr (car (cdr x)) x))", 1).length + 16);
		assertThat(compileConsSites(OptimizeLevel.SIZE, "(nthcdr 9 x)", 1).length)
			.isLessThanOrEqualTo(compileConsSites(OptimizeLevel.SIZE, "(nthcdr 2 x)", 1).length + 14);
		// The computed count's negative check and, in EH mode, its kept datum take 7 B
		// more: 74.
		assertThat(marginalConsSiteBytes(OptimizeLevel.DEFAULT, "(nthcdr (car x) x)")).isLessThanOrEqualTo(74);
		assertThat(marginalConsSiteBytes(OptimizeLevel.DEFAULT, "(nthcdr 3 x)")).isLessThanOrEqualTo(60);
		// The shared body ships once, and only when a site calls it: five sites make the
		// functions two do. Counted rather than searched for by its bytes: the type-test
		// fold sees every caller here passing a cons and re-spells the body without its
		// nil arm.
		assertThat(functionCount(compileConsSites(OptimizeLevel.SIZE, "x", 5)))
			.isEqualTo(functionCount(compileConsSites(OptimizeLevel.SIZE, "x", 2)))
			.isGreaterThan(functionCount(compileConsSites(OptimizeLevel.SIZE, "x", 0)));
		// A sum at the default level tries the i31 inline, and what the failed cast
		// leaves on the stack is the parameter: the arms behind it read that where it
		// lives too, and the one local is the sum's (.kb/defstruct.md, "A call of a
		// predicate or a reader is the primitive").
		assertThat(declaredLocals(compileSums(3)) - declaredLocals(compileSums(2))).isEqualTo(1);
	}

	// `count` functions of an argument of any kind, called through a list of them.
	private static byte[] compileSums(int count) {
		StringBuilder source = new StringBuilder();
		StringBuilder functions = new StringBuilder();
		for (int k = 1; k <= count; k++) {
			source.append("(defun f").append(k).append(" (n) (if (integerp n) (+ n ").append(k).append(") (car n)))\n");
			functions.append(" #'f").append(k);
		}
		source.append("(dolist (f (list")
			.append(functions)
			.append(")) (print (mapcar f (list 1 (expt 7 40) (list 2)))))");
		return compile(source.toString());
	}

	private static int marginalConsSiteBytes(OptimizeLevel level, String operand) {
		return compileConsSites(level, operand, 5).length - compileConsSites(level, operand, 4).length;
	}

	// The sites stand in a function a loop calls: what runs once shares its runs of
	// instructions at every level.
	private static byte[] compileConsSites(OptimizeLevel level, String operand, int count) {
		StringBuilder source = new StringBuilder("(defun f (a b c d e)");
		for (int k = 0; k < count; k++) {
			source.append(" (car ").append(operand.replace('x', (char) ('a' + k))).append(')');
		}
		source.append(" (list a b c d e))\n(dotimes (k 2) (print (f").append(" (list 1 2 3)".repeat(5)).append(")))");
		return compile(source.toString(), level);
	}

	@Test
	void aCheckedConsAccessSiteTestsItsOperandOnceAndNeedsNoLocal() {
		// In EH mode a (car x) site checks its operand (.kb/cons-access-runtime.md) with
		// ONE br_on_cast_fail over the operand on the stack: no ref.test in front of a
		// ref.cast, and no temp for a computed operand, which the old two-read shape
		// needed. An nthcdr by a small literal count is that many cdrs, and the loop of
		// any other tests what it steps over once too, behind its test for nil. Counted
		// per site as the difference between five sites and four, at the level that
		// leaves the emitted bytes alone (so $cons is still type 3).
		byte[] brOnCastFailCons = { (byte) 0xFB, 0x19, 0x01, 0x00, 0x6D, WasmLispCompiler.TYPE_CONS };
		byte[] brOnCastFailNonNullCons = { (byte) 0xFB, 0x19, 0x00, 0x00, 0x6D, WasmLispCompiler.TYPE_CONS };
		byte[] refTestCons = { (byte) 0xFB, 0x14, WasmLispCompiler.TYPE_CONS };
		byte[] refCastCons = { (byte) 0xFB, 0x16, WasmLispCompiler.TYPE_CONS };
		for (String site : List.of("(car x)", "(car (cdr x))", "(nthcdr 2 x)", "(nthcdr (car x) x)")) {
			byte[] four = compileCheckedConsSites(site, 4);
			byte[] five = compileCheckedConsSites(site, 5);
			int walks = site.startsWith("(nthcdr (") ? 1 : 0;
			int checks = site.equals("(car x)") ? 1 : 2 - walks;
			assertThat(count(five, brOnCastFailCons) - count(four, brOnCastFailCons)).as(site).isEqualTo(checks);
			assertThat(count(five, brOnCastFailNonNullCons) - count(four, brOnCastFailNonNullCons)).as(site)
				.isEqualTo(walks);
			assertThat(count(five, refTestCons) - count(four, refTestCons)).as(site).isZero();
			assertThat(count(five, refCastCons) - count(four, refCastCons)).as(site).isZero();
			// the loop's counter, its list and the boxed count a negative count's
			// type-error names as its datum
			assertThat(declaredLocals(five)).as(site).isEqualTo(declaredLocals(four) + 3 * walks);
		}
	}

	// `count` copies of `site` in statement position, in a program that compiles in EH
	// mode and hands the function a list and a non-list, so no site is decided.
	private static byte[] compileCheckedConsSites(String site, int count) {
		StringBuilder source = new StringBuilder("(defun f (x)");
		for (int k = 0; k < count; k++) {
			source.append(' ').append(site);
		}
		source.append(" x)\n(print (f (list 1 2 3)))\n(print (handler-case (f 5) (error () :e)))");
		return compile(source.toString(), OptimizeLevel.NONE);
	}

	// How many times the module's bytes spell `needle`.
	private static int count(byte[] module, byte[] needle) {
		int n = 0;
		outer: for (int i = 0; i + needle.length <= module.length; i++) {
			for (int k = 0; k < needle.length; k++) {
				if (module[i + k] != needle[k]) {
					continue outer;
				}
			}
			n++;
		}
		return n;
	}

	// The locals every function body declares, summed (parameters excluded).
	private static int declaredLocals(byte[] module) {
		byte[] code = section(module, 10);
		int[] p = { 0 };
		int bodies = readUleb(code, p);
		int total = 0;
		for (int i = 0; i < bodies; i++) {
			int size = readUleb(code, p);
			int end = p[0] + size;
			int groups = readUleb(code, p);
			for (int g = 0; g < groups; g++) {
				total += readUleb(code, p);
				int valType = code[p[0]++] & 0xFF;
				if (valType == 0x63 || valType == 0x64) { // (ref null ht) / (ref ht)
					readUleb(code, p);
				}
			}
			p[0] = end;
		}
		return total;
	}

	@Test
	void aComputedFindPackageSiteDoesNotCarryItsOwnCopyOfThePackageTable() {
		// A computed find-package is one call to the %find-package helper the backend
		// injects with the baked package table, not the table built at every site
		// (~1.6 KB per site, ~2.3 KB with runtime packages, measured 2026-09-26).
		assertThat(findPackageBytes(3, false) - findPackageBytes(2, false)).isLessThan(100);
		assertThat(findPackageBytes(3, true) - findPackageBytes(2, true)).isLessThan(100);
		// Nor does a program for making a package hold the functions of cl its baked
		// table spells: no scan of the tables calls a function a symbol could name
		// (181,019 bytes with one that did, 57,951 without).
		assertThat(findPackageBytes(2, true)).isLessThan(100_000);
		// Nor does a program asking fboundp of a computed name hold what the special
		// operators and the macros it knows by name need (46,863 bytes with their lists
		// of symbols, 6,627 as text).
		assertThat(compile("(defvar *p* 'when)\n(print (if (fboundp *p*) 1 2))\n").length).isLessThan(20_000);
	}

	private static int findPackageBytes(int sites, boolean runtimePackages) {
		StringBuilder source = new StringBuilder("(defvar *p* :cl)\n");
		if (runtimePackages) {
			source.append("(defvar *q* (make-package \"FPB-RT\"))\n");
		}
		for (int k = 0; k < sites; k++) {
			source.append("(print (find-package *p*))\n");
		}
		return compile(source.toString()).length;
	}

	@Test
	void anElementAccessSiteDoesNotCarryItsOwnCopyOfTheSharedRuntime() {
		// A byte budget, because nothing else notices: every arrangement of this code
		// compiles and runs correctly, and the only difference is how many times the
		// shared body is spelled out (.kb/subseq-runtime.md).
		//
		// The general-array arm of %aset calls _arr_set rather than re-emitting the
		// displacement-chain walk, ~105-140 bytes of it per site, and behind the inline
		// arm of an aref is one call of _vec_ref, which holds the checks and the dispatch
		// over the representations: measured 62 and 79 here.
		assertThat(marginalBytesPerSite("(aref *v* i)")).isLessThan(100);
		assertThat(marginalBytesPerSite("(%aset *v* i 1)")).isLessThan(100);
		// So is one of a store, _vec_set, where the array may be of any representation:
		// measured 71, and 138 with an arm for each at the site.
		String any = "(defvar *w* 1)\n(defvar *v* (make-array 8 :initial-element 0))\n(print (aref *v* 1))\n"
				+ "(setq *v* (make-array 8 :element-type '(unsigned-byte 8)))\n(print (aref *v* 1))\n"
				+ "(setq *v* (make-array 8 :element-type 'double-float))\n";
		assertThat(marginalBytesPerSite(any, "(%aset *v* i *w*)", OptimizeLevel.DEFAULT)).isLessThan(100);
		// A subseq site is one call to %subseq-runtime; the array arm it used to inline
		// -- a %array-alike plus a copy loop built out of exactly those two accessors --
		// was 2,316 bytes per site. Measured 11.
		assertThat(marginalBytesPerSite("(subseq *v* i)")).isLessThan(60);
		// An array type test is a call and a compare, and a shape reader a call
		// (.kb/packed-integer-vectors.md).
		assertThat(marginalBytesPerSite("(when (typep *v* '(vector (unsigned-byte 8))) (setq i 2))")).isLessThan(60);
		assertThat(marginalBytesPerSite("(when (typep *v* '(simple-array t (*))) (setq i 2))")).isLessThan(60);
		assertThat(marginalBytesPerSite("(array-rank *v*)")).isLessThan(60);
	}

	@Test
	void aLengthSiteDoesNotCarryItsOwnCopyOfTheSharedDispatch() {
		// Same budget idea: a generic length site is one call to _seq_len rather than
		// the whole sequence-type ladder -- ~300 bytes per site, 66 copies and 13.6% of
		// the zlib module before the sharing (the JVM backend's _length was always out
		// of line). Measured 4.
		assertThat(marginalBytesPerSite("(length *v*)")).isLessThan(60);
		// A length is an i31 whatever it measures, so a site computing with one has
		// nothing to bail on and no generic arm beside its integers, and `=` against a
		// literal compares the two references, as `eql` does (305 B more with the
		// fallback and the comparison it calls).
		String asked = "(defun e1 (s) (%s (length s) 0))\n(defun e2 (s n) (- (length s) n))\n"
				+ "(print (list (e1 \"\") (e1 \"a\") (e1 (list 1 2)) (e1 (vector)) (e2 \"abc\" 1)))";
		assertThat(compile(asked.formatted("=")).length).isEqualTo(compile(asked.formatted("eql")).length);
		// And a loop counted to one has the one body a count of a declared range has,
		// where a count of no known range is compiled a second time for what is no
		// fixnum (738 B apart).
		String counted = "(defun s1 (v) (let ((n 0)) (dotimes (i %s) (setq n (+ n (aref v i)))) n))\n"
				+ "(print (list (s1 (vector 1 2 3)) (s1 (list 4 5)) (s1 \"\")))";
		assertThat(compile(counted.formatted("(length v)")).length
				- compile(counted.formatted("(the (integer 0 1073741823) (length v))")).length)
			.isLessThan(8);
		// A close in a program of two or more is one call too (.kb/read-load-streams.md,
		// "A stream is a VALUE, not a handle"): measured 2, and 179 with the check of the
		// argument, the closed mark and the descriptor's close at every site.
		assertThat(marginalBytesPerSite("(defvar *s* (make-string-input-stream \"a\"))\n", "(close *s*)",
				OptimizeLevel.DEFAULT))
			.isLessThan(60);
		// And so is the class of a value (.kb/clos.md, "MOP boundary"): measured 2 each,
		// against 146 and 50 with the type tests at every site.
		assertThat(marginalBytesPerSite("(class-of *v*)")).isLessThan(30);
		assertThat(marginalBytesPerSite("(%class-designator *v*)")).isLessThan(30);
		// The one site a program runs holds the tests itself, however many it spells.
		String runs = "(defun kind (x) (%class-designator x)) (print (kind (car (list 1 \"a\"))))";
		for (OptimizeLevel level : List.of(OptimizeLevel.DEFAULT, OptimizeLevel.SIZE)) {
			assertThat(compile("(defun unused (x) (%class-designator x)) " + runs, level))
				.hasSizeLessThanOrEqualTo(compile(runs, level).length);
		}
	}

	@Test
	void aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions() {
		// Same budget idea as the element-access test above, for the
		// .kb/seq-conversion-runtime.md trio. A literal coerce site is one call; the
		// conversion it used to inline -- a full map loop per arm, the string builder
		// dragging the value printer -- was ~8-10 KB per site. Measured 66.
		assertThat(marginalBytesPerSite("(coerce *v* 'list)")).isLessThan(150);
		// The generic sequence lowerings funnel their string/vector dispatch into the
		// same trio, so what stays at a site is its own scan loop. Measured 489
		// (reverse), 852 (remove); pre-trio these inlined the whole dispatch at
		// 6,699-7,656 bytes per site.
		assertThat(marginalBytesPerSite("(reverse *v*)")).isLessThan(1200);
		assertThat(marginalBytesPerSite("(remove i *v*)")).isLessThan(1600);
		// position/find no longer COERCE the sequence to a list per call -- the site
		// carries a dual scan instead (the cons-cursor walk plus an indexed
		// string/vector arm), trading ~0.9 KB of site bytes for a scan that allocates
		// nothing: the position+subseq+string= tokenizer went 3,221 -> 52 ms on this
		// backend (.kb/seq-coerce-runtime.md). A program of two sites or more calls
		// that scan as one function, as it does parse-integer's
		// (.kb/position-runtime.md): measured 21, 21 and 19, against 815, 973 and 2,429
		// with the scan at every site.
		assertThat(marginalBytesPerSite("(position i *v*)")).isLessThan(150);
		assertThat(marginalBytesPerSite("(find i *v* :start 1)")).isLessThan(150);
		assertThat(marginalBytesPerSite("(parse-integer *v* :start i)")).isLessThan(150);
		// What finds a character in a string by its bytes is in no program that looks for
		// none: measured 3,690, the bytes without it, and 4,864 once a character is
		// looked for, 297 of them the scan and its question; the size levels never ask.
		String scan = "(defun f (x s) (position x s)) (print (list (f 2 (list 1 2)) (f 'b (vector 'a 'b))%s))";
		assertThat(compile(scan.formatted(""))).hasSizeLessThan(3_730);
		assertThat(compile(scan.formatted(" (f #\\b \"ab\")"))).hasSizeLessThan(5_000);
		// A vector is listed by a function of the runtime, not by a loop over aref, which
		// brought the checks and the dispatch of one and a generic subtraction: measured
		// 4,029, and 5,071 with the loop. At the size level it is the loop, whose index
		// steps where it stands in a module that calls the generic subtraction nowhere
		// else: measured 4,251, and 4,821 with the call.
		String listed = "(defun f (s) (every #'characterp s))"
				+ "(print (list (f (vector 1 2)) (f (list 1 2)) (f \"ab\")))";
		assertThat(compile(listed)).hasSizeLessThan(4_500);
		assertThat(compile(listed, OptimizeLevel.SIZE)).hasSizeLessThan(4_500);
		// A list becomes a vector by one loop over its cells into the storage the shared
		// maker of vectors is given, so a program that has no array operator has none of
		// the generic element accesses either: over the same program calling vector,
		// measured 188, and 1,248 with the loop a defun's over (setf aref).
		String program = "(defun f (l) (%s (mapcar #'1+ l)%s))(print (length (f (list 1 2))))";
		assertThat(compile(program.formatted("coerce", " 'vector"), OptimizeLevel.DEFAULT).length
				- compile(program.formatted("vector", ""), OptimizeLevel.DEFAULT).length)
			.isLessThan(300);
		// An array of any shape is made by a shared maker, over its dimensions and its
		// elements: measured 27 for a literal of rank 2, and 123 with the header, the
		// cell and the stores of the dimensions at the site.
		assertThat(marginalBytesPerSite("'#2A((1 2) (3 4))")).isLessThan(60);
		// A getf is its own loop at the default level, the faster there; at the size
		// levels a program's sites call one scan, and so do those of a wrapper of a
		// built-in, whose keyword parsing is ten of them, at every level
		// (.kb/getf-runtime.md): measured 2 and 1,544, against 49 and 2,749.
		assertThat(marginalBytesPerSite("(defvar *v* (list :a 1 :b 2))", "(getf *v* :b)", OptimizeLevel.SIZE))
			.isLessThan(25);
		String wrappers = "(print (funcall (car (list #'remove%s)) 1 (list 1 2) :start 1 :count 1))";
		assertThat(compile(wrappers.formatted(" #'delete"), OptimizeLevel.DEFAULT).length
				- compile(wrappers.formatted(""), OptimizeLevel.DEFAULT).length)
			.isLessThan(2_100);
	}

	@Test
	void aDestructiveSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedRuntime() {
		// Same budget idea again, for the .kb/sequence-op-runtimes.md helpers. Each of
		// these used to inline its whole runtime dispatch -- replace 3,806 bytes per
		// site, map-into 1,949, fill 1,718; chipz's update-window is four replaces and
		// was 18 KB, 9.5% of the whole zlib module. Measured 21 / 17 / 15.
		assertThat(marginalBytesPerSite("(replace *v* *w* :start1 i :start2 1 :end2 4)")).isLessThan(120);
		assertThat(marginalBytesPerSite("(fill *v* i :start 1)")).isLessThan(120);
		assertThat(marginalBytesPerSite("(map-into *v* #'1+ *w*)")).isLessThan(120);
		// A push is a call of the one function that checks the value, grows and reports
		// (.kb/adjustable-arrays.md), 2 to 28 bytes against 110 and 314 with all of that
		// at the site; and a character vector's literal contents are the string they
		// spell, 2 bytes against 186 for the list and its check.
		String characters = """
				(defvar *v* (make-array 8 :element-type 'character :fill-pointer 0))
				(print (handler-case (car *v*) (type-error () 1)))
				""";
		for (String site : List.of("(vector-push i *v*)", "(vector-push-extend i *v* 3)",
				"(setq *v* (make-array 3 :element-type 'character :initial-contents '(#\\a #\\b #\\c)))")) {
			assertThat(marginalBytesPerSite(characters, site, OptimizeLevel.DEFAULT)).as(site).isLessThan(60);
		}
		// What a module's calls ask is what its copy of that function is made of: one
		// that only calls vector-push carries no growth, measured 398 bytes.
		assertThat(compileWithSites(characters, "(vector-push i *v*)", 1, OptimizeLevel.SIZE).length)
			.isLessThan(compileWithSites(characters, "(vector-push-extend i *v*)", 1, OptimizeLevel.SIZE).length - 300);
	}

	@Test
	void aProvenArrayDestinationLeavesTheSharedRuntimesNonArrayArmsWithoutACaller() {
		// The narrowing gate (.kb/sequence-op-runtimes.md). A replace/fill destination
		// the compile has PROVED to be an array routes past the wide dispatch to its
		// array arm, so the list rewrite and the copy of a string literal have no caller
		// left and the shaker drops them.
		String proven = """
				(defun sq-work (n)
				  (let ((a (make-array (* 2 n) :element-type '(unsigned-byte 8)))
				        (b (make-array (* 2 n) :element-type '(unsigned-byte 8))))
				    (fill b 7 :start 1)
				    (replace a b :start1 1)
				    (aref a 1)))
				(print (sq-work 4))
				""";
		// The same program with the ONE fact the gate rests on taken away: the
		// destination is a parameter nothing pins down, an array at one call and a list
		// at the other, so both sites keep the wide dispatch and the module carries its
		// non-array arms. (With arrays at its only call, the type-test fold decides the
		// wide dispatch without the gate.) Its arrays are made as the proven ones are, of
		// a size that may be a list: a literal size is rank 1, and the module then makes
		// no general array, whose arms the fold drops from both runtimes.
		String unproven = """
				(defun sq-work2 (a b)
				  (fill b 7 :start 1)
				  (replace a b :start1 1)
				  (elt a 1))
				(defun sq-make (n) (make-array (* 2 n) :element-type '(unsigned-byte 8)))
				(print (sq-work2 (sq-make 4) (sq-make 4)))
				(print (sq-work2 (list 1 2 3) (list 4 5 6)))
				""";
		assertThat(compileForSize(proven).length).isLessThan(compileForSize(unproven).length - 1000);
		// Under-predicting costs the module bytes and never its correctness -- the wide
		// helper's own array arm is a call to the same helper. That both arrangements
		// ANSWER the same thing is pinned by
		// WasmLispCompilerIntegrationTest.sequenceOpRuntimeArmRouting and the
		// sequence-op-runtime-arm-routing ci-spec case (all four backends).
	}

	@Test
	void aHandlerBindHandlerThatPrintsItsConditionCarriesOnlyTheReportsItCanReach() {
		// handler-bind puts the program into restart mode, and restart mode used to skip
		// the condition narrowing entirely: printing the condition brought in every
		// registered class's report arm and the runtime format renderer. Measured on
		// wasm-GC, default optimize: 113,391 bytes against 18,094 for the same handler
		// ignoring its condition; narrowed, 26,365 against 16,614.
		String printing = """
				(defun main ()
				  (handler-bind ((error (lambda (c) (format t "saw ~a~%" c))))
				    (car 5)))
				(print (ignore-errors (main)))
				""";
		String ignoring = printing.replace("(format t \"saw ~a~%\" c)", "(print :saw)");
		int printingSize = compile(printing).length;
		int ignoringSize = compile(ignoring).length;
		assertThat(printingSize - ignoringSize).isLessThan(20_000);
		// A program that signals its raw failures itself carries the text of none, that
		// of a wrong count included, and prints atoms alone.
		String failing = """
				(defun f (x v i) (+ (car x) (aref v i) (truncate i (car x))))
				(handler-case (princ (f (list 1) (vector 1 2) 3)) (error (e) (princ e)))
				(handler-case (princ (funcall (if (f (list 1) (vector 1) 0) (lambda (x) x) #'f))) (error (e) (princ e)))
				""";
		String signalled = """
				(defun rontolisp::%raw-failure (datum) (%error "type"))
				(defun rontolisp::%raw-index-failure (index length) (%error "index"))
				(defun rontolisp::%raw-division-failure () (%error "division"))
				""" + failing;
		java.nio.charset.Charset bytes = java.nio.charset.StandardCharsets.ISO_8859_1;
		assertThat(new String(compileForSize(failing), bytes)).contains(" is not of type ");
		assertThat(new String(compileForSize(signalled), bytes)).doesNotContain(" is not of type ")
			.hasSizeLessThan(compileForSize(failing).length / 2);
		for (String counted : List.of("PROGRAM-ERROR", " expects ")) {
			assertThat(occurrences(compileForSize(failing), counted)).as(counted).isPositive();
			assertThat(occurrences(compileForSize(signalled), counted)).as(counted).isZero();
		}
	}

	private static byte[] compileForSize(String source) {
		return compile(source, OptimizeLevel.SIZE);
	}

	@Test
	void aJavaObjectsNumberAndAStringsHashHoldNoRunTimeOfTables() {
		// java.lisp keeps the number an object is printed with in an eq table: a program
		// that makes no other holds no run time of one for it. One that hashes by
		// identity anyway keeps the numbers there, as do one that asks the number of what
		// has no slot and one whose numbers a start-up image began
		// (macro/JavaIdentitySlots).
		String asked = "(print (rontolisp::%java-identity-number #'print))";
		int held = compileForSize(asked).length;
		for (String beside : List.of("(print (gethash 1 (make-hash-table :test 'eq)))",
				"(print (rontolisp::%java-identity-hash-code \"a\"))",
				"(setq rontolisp::%java-identity-count 12345)")) {
			assertThat(compileForSize(asked + beside).length).as(beside).isGreaterThan(held + 4000);
		}
		// nor does what the threads hold of a monitor, a list, or the class of an array,
		// which the array keeps -- or, of an array of short, a list
		for (String beside : List.of("(rontolisp::%java-monitor-exit (rontolisp::%java-monitor-enter #'print))",
				"(print (null (rontolisp::%java-array-recorded (rontolisp::%java-array-widened (make-array 1)"
						+ " '((\"String[]\" \"[Ljava.lang.String;\"))))))",
				"(print (null (rontolisp::%java-array-recorded (rontolisp::%java-array-widened (make-array 1"
						+ " :element-type '(unsigned-byte 16)) '((\"short[]\" \"[S\"))))))")) {
			assertThat(compileForSize(asked + beside).length).as(beside).isLessThan(held + 5000);
		}
		// a string's hash is what places a table's key: of a string alone in a module
		// that asks a table it never makes, as the run time does of an array's class
		String asks = """
				(defun held (key table) (gethash key table))
				(defvar *values* (list 1 2.5 #\\a (vector 1 2) 3))
				(print (%string-hash "a"))
				(print (ignore-errors (held (nth 2 *values*) (nth 4 *values*))))
				""";
		String makes = asks.replace("3))\n(print", "(make-hash-table :test 'equal)))\n(print");
		assertThat(makes).isNotEqualTo(asks);
		assertThat(compileForSize(makes).length).isGreaterThan(compileForSize(asks).length + 200);
	}

	@Test
	void aTopLevelFormThatIsNothingButAConstantEmitsNothing() {
		// _start drops what a top-level form returns, so a form that only produces a
		// value has nothing to emit -- and the module has to be BYTE-identical to the one
		// without it, not merely close (compiler/ToplevelStatements,
		// .kb/toplevel-statement-values.md). Every (in-package ...) of every file of a
		// quickloaded system resolves to exactly the quoted symbol below.
		String bare = "(print 1)\n";
		String padded = "'chipz\nnil\nt\n:key\n\"doc\"\n42\n" + bare + "'cl-user\n";
		assertThat(compileForSize(padded)).isEqualTo(compileForSize(bare));
	}

	@Test
	void eqlOfAQuotedFixnumCompilesAsTheBareFixnum() {
		// case quotes its keys: (eql k '3) is (eql k 3), a ref.eq with no boolean
		// rebuilt around it.
		String quoted = "(defun f (k) (if (eql k '3) 1 2))\n(print (f (read)))\n";
		String bare = "(defun f (k) (if (eql k 3) 1 2))\n(print (f (read)))\n";
		assertThat(compileForSize(quoted)).isEqualTo(compileForSize(bare));
	}

	@Test
	void aTopLevelDefinerBuildsNeitherTheNameItReturnsNorTheNilItsGlobalHolds() {
		// defvar/defparameter/defconstant bind, then return the name -- which _start
		// drops, so at top level the name is not built at all
		// (compiler/ToplevelStatements,
		// .kb/toplevel-statement-values.md). Lengthening the name is what shows it: a
		// name that reached the module would cost its own bytes in the data section, so
		// the two modules would differ in size. Compiled at SIZE, where the string shake
		// is on and an unreferenced name would be dropped anyway -- the assertion below
		// is the stronger one, that nothing referenced it in the first place.
		String shortName = "(defparameter *a* 1)\n(print *a*)\n";
		String longName = "(defparameter *a-parameter-name-long-enough-to-be-visible-in-the-bytes* 1)\n"
				+ "(print *a-parameter-name-long-enough-to-be-visible-in-the-bytes*)\n";
		assertThat(compileForSize(longName).length).isEqualTo(compileForSize(shortName).length);
		assertThat(new String(compileForSize(longName), java.nio.charset.StandardCharsets.ISO_8859_1))
			.doesNotContain("A-PARAMETER-NAME-LONG-ENOUGH");
		// The first defvar of nil stores nothing: the global starts as nil
		// (WasmDefvarCompiler.holdsNilOrItsValue). A defparameter, which assigns
		// whatever the variable holds, stores it.
		String nil = "(defvar *n* nil)\n(defun n () *n*)\n(print (n))\n";
		assertThat(compileForSize(nil).length).isLessThan(compileForSize(nil.replace("defvar", "defparameter")).length);
	}

	@Test
	void aVariableNamedLikeAnEvalRuntimeReaderCostsNothing() {
		// set, symbol-value and fboundp resolve a symbol at run time, so CALLING one puts
		// the eval runtime and the spread dispatcher in the module. A variable NAMED one
		// calls nothing: uri.lisp's parameter set cost every Java program reaching
		// java.net.URI 54 KB of a YAVI schema's module.
		String neutral = "(defun a (c cs) (list c cs)) (print (a #\\a \"abc\"))"
				+ " (print (funcall (lambda (c) c) #\\a))";
		int size = compileForSize(neutral).length;
		for (String name : List.of("set", "symbol-value", "fboundp")) {
			assertThat(compileForSize(neutral.replace("cs", name)).length).as(name).isEqualTo(size);
		}
	}

	@Test
	void aFuncallPastTheFixedDispatcherBlockCostsALadderAndNotTheSpreadDispatcher() {
		// The byte budget behind .kb/wasm-callable-arity.md's derived ceiling. A funcall
		// past MAX_CALLABLE_ARITY used to be rewritten into apply, and _apply drags in
		// the SPREAD dispatcher -- ONE function over every callable at every width,
		// 12,156 B and 7.3% of the zlib --optimize=size artifact for what was an
		// eleven-argument call. Inside the derived ceiling the site gets its own
		// per-arity dispatcher instead: measured 41 bytes here, 975 on zlib, against the
		// 2,405 the spread dispatcher costs even in this two-callable program (before the
		// fold learned what a decided arm leaves: since 2026-11-05 it folds down to a
		// few hundred bytes here, where the one callable takes a rest list).
		int fixed = compileFuncallOfWidth(10).length;
		assertThat(compileFuncallOfWidth(11).length - fixed).isLessThan(500);
		int atTheCap = compileFuncallOfWidth(
				WasmLispCompiler.MAX_CALLABLE_ARITY + WasmLispCompiler.MAX_EXTRA_CALL_ARITY).length;
		assertThat(atTheCap - fixed).isLessThan(500);
		// One argument past the cap the ladders would outgrow the one function that
		// serves every arity, so the program keeps the old ceiling and spreads.
		assertThat(compileFuncallOfWidth(
				WasmLispCompiler.MAX_CALLABLE_ARITY + WasmLispCompiler.MAX_EXTRA_CALL_ARITY + 1).length)
			.isGreaterThan(atTheCap);
	}

	// A program whose only wide call is one funcall of `width` arguments through a
	// function VALUE (the shape the defun-side bundler never sees).
	private static byte[] compileFuncallOfWidth(int width) {
		StringBuilder source = new StringBuilder(
				"(defun v (&rest xs) (length xs))\n(defun pickv () #'v)\n" + "(print (funcall (pickv)");
		for (int i = 1; i <= width; i++) {
			source.append(' ').append(i);
		}
		source.append("))");
		return compile(source.toString(), OptimizeLevel.SIZE);
	}

	@Test
	void aLongQuotedListKeepsNoMoreThanOneRunOfCellsOnTheOperandStack() {
		// Every car before the first cons left a list's whole length live across the
		// call each symbol makes, and Cranelift's time grew with the square of it:
		// `wasmtime compile` of 5,000 quoted symbols took 9.9 s, 20,000 took 161 s
		// (.kb/quoted-data.md, "A long list is built in runs"). A run of conses is the
		// longest stretch of the list the stack holds at once. Counted as the compiler
		// emits it: a list built once is runs of instructions made functions.
		StringBuilder source = new StringBuilder("(defparameter *table* '(");
		for (int k = 0; k < 1000; k++) {
			source.append('s').append(k).append(' ');
		}
		source.append("))\n(print (length *table*))\n");
		byte[] module = compile(source.toString(), OptimizeLevel.NONE);

		assertThat(longestRun(module,
				new byte[] { (byte) Instruction.GC_PREFIX, (byte) Instruction.STRUCT_NEW,
						(byte) WasmLispCompiler.TYPE_CONS }))
			.isBetween(WasmQuoteCompiler.QUOTED_RUN / 2, WasmQuoteCompiler.QUOTED_RUN);
	}

	// The most back-to-back repetitions of `pattern` anywhere in `bytes`.
	private static int longestRun(byte[] bytes, byte[] pattern) {
		int longest = 0;
		for (int start = 0; start < bytes.length; start++) {
			int run = 0;
			int at = start;
			while (at + pattern.length <= bytes.length
					&& Arrays.equals(bytes, at, at + pattern.length, pattern, 0, pattern.length)) {
				run++;
				at += pattern.length;
			}
			longest = Math.max(longest, run);
		}
		return longest;
	}

	@Test
	void anIntegerLiteralEqualToARuntimeTableAddressDoesNotKeepTheTable() {
		// The fdlibm reduction tables are read by known runtime bodies that cite their
		// BASE word. The shaker used to probe that word by observation, so a live user
		// literal equal to the address pinned a table no reachable function reads:
		// chipz's `2048` held ~990 dead bytes of them the day a 52-byte string shift
		// moved their base there. Nothing reaches sin here.
		byte[] prefix = Arrays.copyOf(WasmFdlibmRuntimeBuilder.tables(), 16);
		int base = WasmModuleInspector.dataAddressOf(compileBumping(0, OptimizeLevel.NONE), prefix);
		assertThat(base).as("the unoptimized module places the table").isPositive();
		assertThat(WasmModuleInspector.dataAddressOf(compileBumping(base, OptimizeLevel.DEFAULT), prefix))
			.as("a literal %d equal to the table's address keeps it", base)
			.isEqualTo(-1);
		byte[] trig = compile("(print (sin (float (length (list 1 2)))))");
		assertThat(indexOf(UnpackedData.of(trig), prefix)).as("a reachable sin keeps its tables").isPositive();
	}

	@Test
	void everyFdlibmBodyThatCitesTheTablesIsOneTheShakerCountsAsTheirReader() {
		// The shaker keeps the tables exactly while an addressesTables function
		// survives, so a body citing the base outside that set would read zeros.
		int base = 0x5A5A5; // a three-byte LEB no other immediate is likely to spell
		java.io.ByteArrayOutputStream cite = new java.io.ByteArrayOutputStream();
		new am.ik.wasm.WasmWriter(cite).write(Instruction.I32_CONST).writeSignedLeb128(base);
		for (WasmFdlibmRuntimeBuilder.Fn fn : WasmFdlibmRuntimeBuilder.Fn.values()) {
			byte[] body = WasmFdlibmRuntimeBuilder.build(fn, f -> 1000 + f.ordinal(), base);
			assertThat(indexOf(body, cite.toByteArray()) >= 0).as(fn.name())
				.isEqualTo(WasmFdlibmRuntimeBuilder.addressesTables(fn));
		}
	}

	private static int indexOf(byte[] bytes, byte[] needle) {
		outer: for (int i = 0; i + needle.length <= bytes.length; i++) {
			for (int k = 0; k < needle.length; k++) {
				if (bytes[i + k] != needle[k]) {
					continue outer;
				}
			}
			return i;
		}
		return -1;
	}

	// A program that spells sin (so the fdlibm tables are placed) in a function of which
	// it takes the name alone, and holds `constant` as a live integer immediate.
	private static byte[] compileBumping(int constant, OptimizeLevel level) {
		return compile("(defun unused (x) (sin x))\n(defun bump (x) (+ x " + constant
				+ "))\n(print (bump (length (list 1 2 'unused))))", level);
	}

	@Test
	void anElementOfALiteralTableOrAVectorCallCostsItsOwnBytes() {
		// A literal (unsigned-byte N) table is baked into the module's static data at the
		// element width, so one more element costs w/8 bytes -- not the ~11.8 the cons
		// list of the (coerce '(...) '(vector ...)) spelling used to cost, nor the ~12 an
		// array.set run costs. Measured 4.0 / 2.0 / 1.0 (the exact element width).
		assertThat(marginalBytesPerTableElement("(unsigned-byte 32)", 0xF0F0F0F0L)).isLessThanOrEqualTo(4);
		assertThat(marginalBytesPerTableElement("(unsigned-byte 16)", 0xF0F0L)).isLessThanOrEqualTo(2);
		assertThat(marginalBytesPerTableElement("(unsigned-byte 8)", 0xF0L)).isLessThanOrEqualTo(1);
		// A vector call's element is its own push (a global.get, 2 bytes) and its share
		// of a run's array.new_fixed and _vec_put call -- not the aset of each element it
		// was,
		// some 110 bytes. Measured 2.9.
		assertThat((compileWithVectorCall(512).length - compileWithVectorCall(256).length) / 256.0)
			.isLessThanOrEqualTo(3.0);
		// A packed vector of a literal length is its allocation alone: no array of its
		// dimensions is made and dropped behind it, and a literal :initial-element is
		// the array.new's operand, not a loop of stores. Measured a site: 0.75 B at the
		// size level, where a site is then shared whole (6.0 with the dropped array),
		// and filled 10.25 B at the default (68.25 as a loop).
		assertThat(marginalBytesPerPackedVector("", OptimizeLevel.SIZE)).isLessThanOrEqualTo(2.0);
		assertThat(marginalBytesPerPackedVector(" :initial-element 7", OptimizeLevel.DEFAULT))
			.isLessThanOrEqualTo(12.0);
	}

	// The bytes one more (make-array 16 :element-type '(unsigned-byte 8) ..) site adds to
	// a function of 32.
	private static double marginalBytesPerPackedVector(String fill, OptimizeLevel level) {
		String site = " (make-array 16 :element-type '(unsigned-byte 8)" + fill + ")";
		java.util.function.IntFunction<byte[]> compile = count -> compile(
				"(defun f (n) (list" + site.repeat(count) + "))\n(print (length (f 3)))", level);
		return (compile.apply(64).length - compile.apply(32).length) / 32.0;
	}

	private static byte[] compileWithVectorCall(int count) {
		String elements = " *x*".repeat(count);
		return compile("(defvar *x* 7)\n(print (vector" + elements + "))");
	}

	// The bytes one more element adds to a literal table of 256, i.e. the per-element
	// cost with the site's fixed copy loop paid for in both measurements.
	private static int marginalBytesPerTableElement(String elementType, long fill) {
		return compileWithTable(elementType, fill, 257).length - compileWithTable(elementType, fill, 256).length;
	}

	private static byte[] compileWithTable(String elementType, long fill, int count) {
		StringBuilder source = new StringBuilder("(defvar *t* (coerce '(");
		for (int k = 0; k < count; k++) {
			source.append(fill).append(' ');
		}
		source.append(") '(vector ").append(elementType).append(")))\n(print (aref *t* 1))");
		return compile(source.toString());
	}

	@Test
	void aSlotAccessorDispatcherDoesNotCarryItsOwnCopyOfTheNoApplicableMethodTail() {
		// Every synthesized accessor is a pair of dispatchers (reader + %setf- writer)
		// whose last resort used to inline the whole error tail -- condition
		// construction plus the class-naming render, well over a kilobyte each; it is
		// one call of the shared %no-applicable-method defun now. Measured 597 per
		// accessor (both dispatchers plus the call site).
		assertThat(compileWithAccessors(5).length - compileWithAccessors(4).length).isLessThan(1500);
	}

	private static byte[] compileWithAccessors(int count) {
		StringBuilder source = new StringBuilder("(defclass c () (");
		for (int k = 0; k < count; k++) {
			source.append("(s").append(k).append(" :initform 0 :accessor c-s").append(k).append(") ");
		}
		source.append("))\n(defvar *o* (make-instance 'c))\n(print (list");
		for (int k = 0; k < count; k++) {
			source.append(" (c-s").append(k).append(" *o*)");
		}
		source.append("))");
		return compile(source.toString());
	}

	@Test
	void anInstanceSiteDoesNotCarryWhatEveryOneOfItsKindDoes() {
		// A byte budget again. An instance's slots are one array.new_fixed, or an array
		// of nils and a store for each value that is not the literal nil, whichever is
		// fewer bytes (.kb/defstruct.md): measured 35 for a structure of eight slots
		// given one value, 123 when every slot was stored through the array's local.
		String structure = "(defstruct pt a b c d e f g h)\n(defvar *p* (make-pt))\n(print (ignore-errors (car 1)))\n";
		assertThat(marginalBytesPerSite(structure, "(print (%obj-new '|%struct-PT| i nil nil nil nil nil nil nil))",
				OptimizeLevel.DEFAULT))
			.isLessThan(60);
		// At the size levels a place's checked store is a call of the one function its
		// slot and failure have, and a function named is a call of the one function
		// reading its box: measured 15 and 15, against 53 and 30 with both at the site.
		assertThat(marginalBytesPerSite(structure, "(print (setf (pt-a *p*) i))", OptimizeLevel.SIZE)).isLessThan(30);
		assertThat(marginalBytesPerSite(structure, "(print (funcall i #'car))", OptimizeLevel.SIZE)).isLessThan(22);
		// A reader of a value declared the structure is the read alone, with no miss
		// calling the definition (WasmStructAccess): measured 23 bytes against 36. The
		// parameter holds an instance at one call and a fixnum at another, so no fold
		// decides the cast.
		String either = structure + "(defun g () (f *p*))\n(g)\n";
		int declared = marginalBytesPerSite(either, "(print (pt-b (the pt i)))", OptimizeLevel.DEFAULT);
		int undeclared = marginalBytesPerSite(either, "(print (pt-b i))", OptimizeLevel.DEFAULT);
		assertThat(declared).isLessThan(undeclared - 8);
		// The size levels keep the reader's call either way.
		assertThat(marginalBytesPerSite(either, "(print (pt-b (the pt i)))", OptimizeLevel.SIZE))
			.isEqualTo(marginalBytesPerSite(either, "(print (pt-b i))", OptimizeLevel.SIZE));
	}

	// The bytes one more occurrence of `site` adds to a module that already has four of
	// them, so the shared runtime each of them calls is paid for in both measurements.
	private static int marginalBytesPerSite(String site) {
		return marginalBytesPerSite(
				"(defvar *v* (make-array 8 :initial-element 0))\n" + "(defvar *w* (make-array 8 :initial-element 0))\n",
				site, OptimizeLevel.DEFAULT);
	}

	private static int marginalBytesPerSite(String prelude, String site, OptimizeLevel level) {
		return compileWithSites(prelude, site, 5, level).length - compileWithSites(prelude, site, 4, level).length;
	}

	// In a function a loop calls, as compileConsSites has them.
	private static byte[] compileWithSites(String prelude, String site, int count, OptimizeLevel level) {
		StringBuilder source = new StringBuilder(prelude).append("(defun f (i)");
		for (int k = 0; k < count; k++) {
			source.append(' ').append(site);
		}
		source.append(")\n(dotimes (k 2) (print (f 1)))");
		return compile(source.toString(), level);
	}

	private static int readUleb(byte[] buf, int[] p) {
		int result = 0;
		int shift = 0;
		while (true) {
			int b = buf[p[0]++] & 0xFF;
			result |= (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				return result;
			}
			shift += 7;
		}
	}

	/** How many times the module's bytes spell {@code text}. */
	private static int occurrences(byte[] packed, String text) {
		byte[] module = UnpackedData.of(packed);
		byte[] needle = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		int count = 0;
		outer: for (int i = 0; i + needle.length <= module.length; i++) {
			for (int j = 0; j < needle.length; j++) {
				if (module[i + j] != needle[j]) {
					continue outer;
				}
			}
			count++;
		}
		return count;
	}

	@Test
	void aNameOfAPackageIsHeldOnceForItsTwoSpellings() {
		// A symbol is its interned OFFSET, and a run-time intern can be handed PKG:NAME
		// for the internal PKG::NAME, or the other way round for an exported name:
		// _intern_sym answers the program's own symbol, so neither the registry and the
		// function cells nor a class designator's tables hold the other. One per
		// internal function of a library was 21 KB of hello-ningle's Worker, one per
		// class and type name another 20 KB.
		String pkg = """
				(defpackage :geo (:use :cl) (:export #:ring))
				(in-package :geo)
				(defvar *unit* 7)
				(defun helper (x) (* x 2))
				(defclass shape () ())
				(deftype ring () '(integer 0 9))
				(in-package :cl-user)
				""";
		for (String program : List.of("(defvar *f* 'geo::helper) (print (funcall *f* 4))",
				"(defun f (p) (funcall (intern \"HELPER\" p) 4)) (print (f :geo))", """
						(defun f (p) (intern "HELPER" p))
						(setf (symbol-function (f :geo)) (lambda (x) x))
						(print (geo::helper 4))
						""", """
						(defun f (name) (intern (concatenate 'string "GEO:" name)))
						(print (list (funcall (f "HELPER") 4) (symbol-value (f "*UNIT*")) (make-instance (f "SHAPE"))
						             (typep 4 (f ":RING"))))
						""")) {
			byte[] module = compileUnshaken(pkg + program);
			assertThat(occurrences(module, "GEO::HELPER")).as(program).isEqualTo(1);
			assertThat(List.of("GEO:HELPER", "GEO:*UNIT*", "GEO:SHAPE", "GEO::RING")).as(program)
				.allMatch(other -> occurrences(module, other) == 0);
		}
	}

	@Test
	void aLayoutPrintNameIsAViewIntoItsOwnTag() {
		// A layout record holds both %struct-ZZTOP and the ZZTOP it prints; the second
		// is the first minus a fixed prefix, so it is interned as an offset into those
		// same bytes rather than a second copy (~600 bytes on a library with two dozen
		// classes and structs).
		byte[] module = compile("(defstruct (zztop (:conc-name q-)) a) (print (make-zztop :a 1))");
		assertThat(occurrences(module, "%struct-ZZTOP")).isEqualTo(1);
		assertThat(occurrences(module, "ZZTOP")).isEqualTo(1);
		// Where nothing makes one, a test for it is false at every level, and its record
		// and that name go with the test.
		String asked = "(defstruct zztop a) (defstruct other b) (defun f (x) (typep x 'zztop)) "
				+ "(print (list (f (make-other :b 1)) (f 5)))";
		for (OptimizeLevel level : List.of(OptimizeLevel.DEFAULT, OptimizeLevel.SIZE)) {
			assertThat(occurrences(compile(asked, level), "ZZTOP")).as(level.name()).isZero();
		}
	}

	@Test
	void onlyAnUnreadableDesignatorPullsInTheNameRegistry() {
		// The registry is what resolves a SYMBOL designator at run time, and it embeds
		// every dispatchable defun NAME -- so it is emitted only for a program that can
		// hand a symbol to a call site: one that DISPATCHES a designator the compiler
		// cannot read AND spells a name the registry could answer with. Both halves
		// matter. The wrapper catalog dispatches its parameter in every program ever
		// compiled and quotes 'list / 'cons for its own coerce calls, so a gate reading
		// either half over the whole module is permanently true; and (every #'pred l)
		// binds the predicate to a macro temp, so the funcall its expansion builds
		// dispatches a variable however statically the user spelled it -- the compiler
		// still proves the temp only ever holds functions, so no registry row is pulled
		// in. The computed module spells PRED exactly ONCE, by the registry row that
		// resolves the quoted designator -- and only that one, since the value it
		// resolves to exists only at run time and so earns no fun-name row. The readable
		// one spells it NOWHERE: the materialized #'pred value earns a fun-name row (a
		// printer would answer with that name; .kb/core-representation.md), but the only
		// reader of that table is the printer's closure arm, and the type-test fold
		// proves no closure ever reaches the printer here -- so the arm, the table and
		// the name it alone read all go (.kb/wasm-ref-type-fold.md).
		String defs = "(defun pred (x) (evenp x)) ";
		byte[] readable = compile(defs + "(let ((f #'pred)) (print (mapcar f '(1 2))) (print (every f '(1 2))))");
		byte[] computed = compile(defs + "(let ((f (car (list 'pred)))) (print (mapcar f '(1 2))))");
		assertThat(occurrences(readable, "PRED")).isZero();
		assertThat(occurrences(computed, "PRED")).isEqualTo(1);
	}

	@Test
	void aTopLevelLexicalIsNotMirroredIntoTheEvalGlobalEnv() {
		// The eval mirror (_store into GLOBAL_ENV) exists so an eval'd form can read a
		// variable the compiled program assigned at top level. A LEXICAL of a top-level
		// form is not one: CL's eval resolves against the null lexical environment, so
		// no eval'd form can name a top-level let/loop variable -- nor the temporaries
		// the macro expanders generate, which are symbols in no package at all. Each
		// mirror costs a linear walk of the eval global alist, per assignment, per
		// iteration. The witness is the mirror's own instruction, a call of _store:
		// more assignments of the lexicals add none, one more of the global adds one.
		// (The name alone no longer witnesses it: the eval runtime's store dispatch
		// spells every global with a backing store, a scope-blind collection.)
		String base = """
				(setq mirrored-global 0)
				(let ((probe-lexical 0)) (setq probe-lexical 1) (print probe-lexical))
				(print (loop for probe-counter from 1 to 3 sum probe-counter))
				(eval '(print mirrored-global))
				""";
		String moreLexical = base.replace("(setq probe-lexical 1)",
				"(setq probe-lexical 1) (setq probe-lexical 2) (setq probe-lexical 3)");
		String moreGlobal = base + "(setq mirrored-global 2)\n";
		int stores = storeCalls(base);
		assertThat(storeCalls(moreLexical)).isEqualTo(stores);
		assertThat(storeCalls(moreGlobal)).isEqualTo(stores + 1);
		assertThat(occurrences(compile(base), "PROBE-COUNTER")).isZero();
		// Nor is a compiler channel: the multiple-value spill nearly every function
		// return writes was mirrored, so each call paid that walk and 4,000 program
		// globals made a package walk 50x slower. Functions answering several values add
		// no store.
		String moreValues = base + """
				(defun mv-two () (values 1 2))
				(defun mv-three () (values 1 2 3))
				(print (multiple-value-list (mv-two)))
				(print (multiple-value-list (mv-three)))
				""";
		assertThat(storeCalls(moreValues)).isEqualTo(stores);
	}

	@Test
	void aProgramWhoseEveryBoundpReadsAVariableCarriesNoEvalRuntime() {
		// The wasm twin of the JvmLispCompilerTest test of this name: a literal probe of
		// a special whose module global carries its bound-ness reads that global alone,
		// so a program whose every boundp is one carries neither the eval runtime nor
		// its mirror stores -- its module is within a few bytes of the same program
		// reading the variable instead. So does a probe of a global only a function
		// assigns. A literal probe of a global a definer gives a value, here from a
		// function, still reads the mirror.
		String probe = "(defvar *bx*) (defun bx-p () (boundp '*bx*)) (defun bx-s (v) (setq *bx* v))"
				+ " (print (let ((*bx* 1)) (bx-p))) (bx-s 2) (print (bx-p))";
		String read = probe.replace("(boundp '*bx*)", "(if *bx* t nil)");
		String mixed = "(defvar *bn* 0) " + probe.replace("(boundp '*bx*)", "(list (boundp '*bx*) (boundp '*bn*))");
		String unbound = "(defun bu-s () (setq *bu* 1)) (bu-s) (print (boundp '*bu*))";
		String unboundRead = unbound.replace("(boundp '*bu*)", "(if *bu* t nil)");
		assertThat(storeCalls(probe)).isZero();
		assertThat(storeCalls(unbound)).isZero();
		assertThat(storeCalls(mixed)).isPositive();
		int probed = compile(probe).length;
		assertThat(probed).isLessThan(compile(read).length + 64);
		assertThat(compile(unbound).length).isLessThan(compile(unboundRead).length + 64);
		assertThat(compile(mixed).length).isGreaterThan(probed + 1024);
	}

	@Test
	void aGlobalCarriesTheUnboundCheckOnlyWhereAReadCanComeBeforeItsFirstStore() {
		// The wasm twin of the JvmLispCompilerTest test of this name: the same forms in
		// two orders. Assigned before the call that reads it, the global keeps the plain
		// module global and the plain read, so nothing in the module can signal the
		// unbound-variable and its report text is not there; called first, the read is
		// tested against the UNBOUND marker and the module carries _unbound_variable
		// (EH mode: the handler-case) and the report (compiler/ReadBeforeStore).
		String inc = "(defun rb-inc () (setq *rb* (+ *rb* 1)))";
		String call = " (print (handler-case (rb-inc) (unbound-variable () :unbound)))";
		byte[] plain = compile("(setq *rb* 0) " + inc + call);
		byte[] checked = compile(inc + call + " (setq *rb* 0)");
		assertThat(occurrences(plain, " is unbound")).isZero();
		assertThat(occurrences(checked, " is unbound")).isOne();
		assertThat(functionCount(checked)).isGreaterThan(functionCount(plain));
	}

	// How many call instructions of _store an unoptimized module spells (no shake, so
	// the fixed index stays the index).
	private static int storeCalls(String source) {
		return ModuleCalls.of(compile(source, OptimizeLevel.NONE), WasmLispCompiler.FUNC_STORE);
	}

	@Test
	void aDeepElseChainCompilesOnAMegabyteStack() throws Exception {
		// A 315-level chain (the progv dispatch over the ci-spec special set)
		// overflowed a 1 MiB compile stack cold (2026-09-25): an else-chain compiles
		// iteratively, so depth costs no Java stack whatever builds it. The shared
		// runtimes cut the dispatches into segments now; user definitions taking their
		// names keep them inline, the thousand-level shape this pins. Built
		// programmatically: the reader itself recurses per
		// nesting level, and a deep chain as source would overflow it instead.
		byte[] module = compileOnOneMebibyte(progvThousandSpecials());
		assertThat(module.length).isGreaterThan(0);
	}

	@Test
	void aSymbolValueSiteDoesNotPayForTheSpecialSet() {
		// symbol-value reads a special through its variable, a computed name through one
		// shared dispatch over the special set: eight more computed sites cost their
		// calls, not eight copies of the 300-arm dispatch (~6 KB each when every site
		// spelled it inline). The run half is WasmLispCompilerIntegrationTest's.
		String more = """
				(defun svs-more (a)
				  (list (symbol-value a) (symbol-value a) (symbol-value a) (symbol-value a)
				        (symbol-value a) (symbol-value a) (symbol-value a) (symbol-value a)))
				(print (svs-more '*svs-2*))
				""";
		int base = compile(am.ik.rontolisp.SymbolValueSiteFixture.SOURCE).length;
		int grown = compile(am.ik.rontolisp.SymbolValueSiteFixture.SOURCE + more).length;
		assertThat(grown - base).isLessThan(1_000);
	}

	@Test
	void progvAndSetSitesDoNotPayForTheSpecialSet() {
		// progv dispatches each runtime name over the special set and set over the
		// global set through shared runtimes: four more sites of each cost their calls,
		// not four copies of the 300-arm dispatch (~18 KB a progv when every site
		// spelled it inline). The run half is WasmLispCompilerIntegrationTest's.
		String more = """
				(defun pvs-more (a v)
				  (list (progv (list a) (list v) (symbol-value a)) (progv (list a) (list v) (symbol-value a))
				        (progv (list a) (list v) (symbol-value a)) (progv (list a) (list v) (symbol-value a))
				        (set a v) (set a v) (set a v) (set a v)))
				(print (pvs-more '*pvs-2* 7))
				""";
		int base = compile(am.ik.rontolisp.ProgvSetSiteFixture.SOURCE).length;
		int grown = compile(am.ik.rontolisp.ProgvSetSiteFixture.SOURCE + more).length;
		assertThat(grown - base).isLessThan(2_000);
	}

	@Test
	void aNameDispatchArmIsAnOffsetCompare() {
		// A name dispatch reads the name's string-table offset once and searches the
		// arms' offsets: an arm of the accessor is a local, a constant and a compare in
		// front of its access, ~28 B here (43 B when every arm repeated the ref.test,
		// ref.cast and struct.get of the name). One full segment, set storing through
		// it; the accessor is the module's largest body.
		int arms = 128;
		String program = java.util.stream.IntStream.range(0, arms)
			.mapToObj(i -> "(defvar *nda-" + i + "* " + i + ")")
			.collect(java.util.stream.Collectors.joining("\n", "",
					"\n(defun nda-set (s v) (set s v))\n(print (nda-set (intern \"*NDA-7*\") 3))\n"));
		assertThat(WasmModuleInspector.largestFunctionBodySize(compile(program))).isLessThan(arms * 32);
		// So is every test over literal symbols (.kb/eq-numbers.md): of t, which the
		// symbol's global is one reference to and intern another, and a member over a
		// quoted list, which neither holds the list nor walks it (measured 66 for one
		// name and 83 for three, the pop included; 98 of t, 171 and 181 of the lists).
		// And over literal characters, by code: in a list, in a string and as the keys of
		// a case's arm, codes near each other one test of a mask. An integer is a
		// constant and a ref.eq. At the size level each is a call, one the type-test fold
		// still decides: of a vector every one of them is nothing.
		String unknown = "(defvar *u* (list 1 'foo t nil))\n";
		for (OptimizeLevel level : List.of(OptimizeLevel.DEFAULT, OptimizeLevel.SIZE)) {
			int name = marginalBytesPerSite(unknown, "(when (eq (pop *u*) 'foo) (print i))", level);
			for (String test : List.of("(eq %s t)", "(member %s '(foo))", "(member %s '(foo bar baz))", "(eql %s #\\a)",
					"(member %s '(#\\Space #\\Tab #\\Newline #\\Return))", "(find %s \"0123456789\")",
					"(member %s '(8 16 32))",
					"(let ((c %s)) (or (eql c #\\a) (eql c #\\e) (eql c #\\i) (eql c #\\o) (eql c #\\u)))")) {
				assertThat(marginalBytesPerSite(unknown, "(when " + test.formatted("(pop *u*)") + " (print i))", level))
					.as("%s at %s", test, level)
					.isLessThan(name + 25);
				assertThat(marginalBytesPerSite("(defvar *v* (vector 1 2))\n",
						"(when " + test.formatted("*v*") + " (setq i 2))", level))
					.as("%s of a vector at %s", test, level)
					.isLessThanOrEqualTo(0);
			}
			// eql with nil is null, and literals of every kind are a test a kind, as a
			// list or as a case's keys (177 for nil and a newline as a list, 180 and 117
			// for the six; 63 and 60 of the lists at the size level).
			int isNull = marginalBytesPerSite(unknown, "(when (null (pop *u*)) (print i))", level);
			for (String test : List.of("(eql %s 'nil)", "(eq nil %s)", "(member %s '(nil))")) {
				assertThat(marginalBytesPerSite(unknown, "(when " + test.formatted("(pop *u*)") + " (print i))", level))
					.as("%s at %s", test, level)
					.isEqualTo(isNull);
			}
			for (String test : List.of("(member %s '(nil #\\Newline))", "(member %s '(nil 3 #\\a #\\b foo :bar))",
					"(let ((c %s)) (or (eql c 'nil) (eql c 3) (eql c #\\a) (eql c #\\b) (eql c 'foo) (eql c :bar)))")) {
				assertThat(marginalBytesPerSite(unknown, "(when " + test.formatted("(pop *u*)") + " (print i))", level))
					.as("%s at %s", test, level)
					.isLessThan(name + 40);
			}
			// An instance's layout record is such an id too, and records in a row are one
			// range: forty of them are a constant and a subtraction more than one.
			String structures = unknown + java.util.stream.IntStream.range(0, 40)
				.mapToObj(i -> "(defstruct ids" + i + ")\n")
				.collect(java.util.stream.Collectors.joining());
			String tags = java.util.stream.IntStream.range(0, 40)
				.mapToObj(i -> " '|%struct-IDS" + i + "|")
				.collect(java.util.stream.Collectors.joining());
			String is = "(when (%%obj-is (pop *u*)%s) (print i))";
			assertThat(marginalBytesPerSite(structures, is.formatted(tags), level)).as("forty records at %s", level)
				.isLessThan(marginalBytesPerSite(structures, is.formatted(" '|%struct-IDS0|"), level) + 10);
		}
	}

	@Test
	void aChainOverIntegerKeysIsATable() {
		// A case over integer keys selects its arm by a br_table where that is the fewer
		// bytes (KeyDispatch): the same 256 arms over the keys 0 to 255 and over keys
		// 1,000 apart -- a test a key, a table would be a label each of 255,001 -- are
		// some 8 B an arm apart (2,140 B; 310 B, the keys' literals, as two chains).
		int[] sizes = new int[2];
		for (int i = 0; i < sizes.length; i++) {
			int step = i == 0 ? 1 : 1000;
			sizes[i] = compile(java.util.stream.IntStream.range(0, 256)
				.mapToObj(k -> "(" + k * step + " " + k * 3 + ")")
				.collect(java.util.stream.Collectors.joining(" ", "(defun kdt (x) (case x ",
						" (t nil)))\n(print (kdt (parse-integer \"7\")))\n"))).length;
		}
		assertThat(sizes[1] - sizes[0]).isGreaterThan(256 * 5);
		// At the size level the keys too spread for a table are searched in the data,
		// three bytes a key and its place's label where a test was eleven: some 1,000 B
		// apart where 2,140 were.
		int[] searched = new int[2];
		for (int i = 0; i < searched.length; i++) {
			int step = i == 0 ? 1 : 1000;
			searched[i] = compile(java.util.stream.IntStream.range(0, 256)
				.mapToObj(k -> "(" + k * step + " " + k * 3 + ")")
				.collect(java.util.stream.Collectors.joining(" ", "(defun kdt (x) (case x ",
						" (t nil)))\n(print (kdt (parse-integer \"7\")))\n")),
					OptimizeLevel.SIZE).length;
		}
		assertThat(searched[1] - searched[0]).isBetween(256 * 3, 256 * 5);
		// The same chain over a declared integer binding, the Java front end's arm
		// search: the declaration does not keep the subject out of the table.
		int[] declared = new int[2];
		for (int i = 0; i < declared.length; i++) {
			int step = i == 0 ? 1 : 1000;
			StringBuilder chain = new StringBuilder("nil");
			for (int k = 255; k >= 0; k--) {
				chain.insert(0, "(if (eql v " + k * step + ") " + k * 3 + " ").append(')');
			}
			declared[i] = compile("(defun kdt (x) (let ((v x)) (declare (type (integer 0 255) v)) " + chain
					+ "))\n(print (kdt (parse-integer \"7\")))\n").length;
		}
		assertThat(declared[1] - declared[0]).isGreaterThan(256 * 5);
		// And over an unboxed local of 32 bits, a Java switch's subject where its method
		// computes with it: the slot is the table's index with no test in front, and a
		// chain over keys too spread compares the slot with each key, where the slot
		// boxed by its range for every key was 40 B a key.
		int[] unboxed = new int[3];
		for (int i = 0; i < unboxed.length; i++) {
			int step = i == 0 ? 1 : 1000;
			int keys = i == 2 ? 64 : 256;
			StringBuilder chain = new StringBuilder("nil");
			for (int k = keys - 1; k >= 0; k--) {
				chain.insert(0, "(if (eql v " + k * step + ") " + k * 3 + " ").append(')');
			}
			unboxed[i] = compile("(defun kdt (x) (let ((v (%mask-signed-field 32 x))) (+ v (or " + chain
					+ " -1))))\n(print (kdt (parse-integer \"7\")))\n").length;
		}
		assertThat(unboxed[1] - unboxed[0]).isGreaterThan(256 * 3);
		assertThat((unboxed[1] - unboxed[2]) / 192).isLessThan(20);
		// And over characters, by their codes: in a row a table, 80 apart a test a key or
		// at the size level a search.
		for (OptimizeLevel level : List.of(OptimizeLevel.DEFAULT, OptimizeLevel.SIZE)) {
			int[] characters = new int[2];
			for (int i = 0; i < characters.length; i++) {
				int step = i == 0 ? 1 : 80;
				characters[i] = compile(java.util.stream.IntStream.range(0, 256)
					.mapToObj(k -> "(#\\" + Character.toString(0x4E00 + k * step) + " " + k * 3 + ")")
					.collect(java.util.stream.Collectors.joining(" ", "(defun kdt (x) (case x ",
							" (t nil)))\n(print (kdt (char (princ-to-string 7) 0)))\n")),
						level).length;
			}
			assertThat(characters[1] - characters[0]).as("characters at %s", level).isGreaterThan(256 * 3);
		}
	}

	/**
	 * A thousand specials, a computed `symbol-value` and a `progv`: shallow source whose
	 * progv lowering expands to thousand-level else-chains at codegen time, the ci-spec
	 * failure's shape -- inline, because user definitions take the names of the shared
	 * runtimes that would otherwise hold the dispatches.
	 */
	private static List<LispVal> progvThousandSpecials() {
		List<LispVal> program = new java.util.ArrayList<>();
		for (String shadow : List.of("%SYMBOL-VALUE-DYNAMIC-SHADOW", "%PROGV-BIND-SHADOW", "%PROGV-UNBIND-SHADOW")) {
			program.add(cons(sym("DEFUN"),
					cons(sym(shadow), cons(LispNil.INSTANCE, cons(LispNil.INSTANCE, LispNil.INSTANCE)))));
		}
		for (int i = 0; i < 1000; i++) {
			program.add(cons(sym("DEFVAR"),
					cons(sym("*PS-" + i + "*"), cons(new am.ik.rontolisp.LispInteger(i), LispNil.INSTANCE))));
		}
		// (defun probe (s) (symbol-value s))
		program.add(cons(sym("DEFUN"), cons(sym("PROBE"), cons(cons(sym("S"), LispNil.INSTANCE),
				cons(cons(sym("SYMBOL-VALUE"), cons(sym("S"), LispNil.INSTANCE)), LispNil.INSTANCE)))));
		// (progv '(*ps-0*) '(1) (symbol-value '*ps-0*)): the progv's inline chains.
		program.add(cons(sym("PROGV"), cons(quoted(cons(sym("*PS-0*"), LispNil.INSTANCE)), cons(
				quoted(cons(new am.ik.rontolisp.LispInteger(1), LispNil.INSTANCE)),
				cons(cons(sym("SYMBOL-VALUE"), cons(quoted(sym("*PS-0*")), LispNil.INSTANCE)), LispNil.INSTANCE)))));
		return program;
	}

	private static LispSymbol sym(String name) {
		return new LispSymbol(name);
	}

	private static LispCons cons(LispVal car, LispVal cdr) {
		return new LispCons(car, cdr);
	}

	private static LispVal quoted(LispVal datum) {
		return cons(sym("QUOTE"), cons(datum, LispNil.INSTANCE));
	}

	/** Compiles on a 1 MiB thread: a chain that recursed per level overflows it. */
	private static byte[] compileOnOneMebibyte(List<LispVal> program) throws Exception {
		java.util.concurrent.atomic.AtomicReference<byte[]> module = new java.util.concurrent.atomic.AtomicReference<>();
		java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
		Thread thread = new Thread(null, () -> {
			try {
				module.set(WasmLispCompiler.builder().optimize(OptimizeLevel.NONE).build().compile(program));
			}
			catch (Throwable throwable) {
				failure.set(throwable);
			}
		}, "deep-else-chain-compile", 1 << 20);
		thread.start();
		thread.join();
		if (failure.get() instanceof Error error) {
			throw error;
		}
		if (failure.get() instanceof Exception exception) {
			throw exception;
		}
		return java.util.Objects.requireNonNull(module.get());
	}

	@Test
	void aReleasableHolderIsEmptiedAndItsPositionsDropped() {
		SourceProvenance.startRecording();
		try {
			List<LispVal> forms = LispReader.readAllFromString("(print 1)\n", Features.JVM, "prog.lisp");
			LispVal top = forms.get(0);
			assertThat(SourceProvenance.locate(top)).isNotNull();
			WasmLispCompiler.ProgramForms holder = WasmLispCompiler.ProgramForms.releasable(forms, forms::clear);
			assertThat(new WasmLispCompiler().compile(holder)).isNotEmpty();
			assertThat(forms).isEmpty();
			assertThat(SourceProvenance.locate(top)).isNull();
			assertThatThrownBy(holder::forms).isInstanceOf(IllegalStateException.class);
		}
		finally {
			SourceProvenance.stopRecording();
		}
	}

	@Test
	void aReleasableHolderSurvivesARetryAndADirectCompileKeepsItsCallersList() {
		// A read of a name nothing defines makes the attempt loop compile a second
		// time: the holder still holds the forms until that round's end.
		List<LispVal> forms = LispReader.readAllFromString("(print no-such-variable-xyz)", Features.JVM, "prog.lisp");
		WasmLispCompiler.ProgramForms holder = WasmLispCompiler.ProgramForms.releasable(forms, forms::clear);
		try (CompileWarnings.Held ignored = CompileWarnings.hold()) {
			assertThat(new WasmLispCompiler().compile(holder)).isNotEmpty();
		}
		assertThat(forms).isEmpty();
		// A caller that keeps the list keeps it: compile(List) never empties it.
		List<LispVal> kept = LispReader.readAllFromString("(print 1)", Features.JVM, "prog.lisp");
		assertThat(new WasmLispCompiler().compile(kept)).isNotEmpty();
		assertThat(kept).hasSize(1);
	}

}
