package am.ik.rontolisp.codegen.wasm;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link WasmExportCompiler} parsing and for the module-level wiring of
 * {@code (rontolisp:wasm-export ...)} directives (export names present, error cases
 * rejected). These run without Docker; the end-to-end {@code wasmtime --invoke} checks
 * live in {@link WasmLispCompilerIntegrationTest}.
 */
class WasmExportCompilerTest {

	private static WasmExportCompiler.Decl parse(String source) {
		return WasmExportCompiler.parse((LispCons) LispReader.readFromString(source));
	}

	private static byte[] compile(String source) {
		List<LispVal> program = LispReader.readAllFromString(source);
		return new WasmLispCompiler().compile(program);
	}

	private static boolean containsAscii(byte[] bytes, String needle) {
		return new String(bytes, StandardCharsets.ISO_8859_1).contains(needle);
	}

	// A wasm name is length-prefixed, so an EXPORT of `name` is the LEB128 length byte
	// (one byte for anything under 128 chars) followed by the bytes. That prefix is what
	// separates a real export from the same spelling occurring inside an error message
	// in the data section, which is where a build that refuses names its own hook.
	private static boolean containsExportName(byte[] module, String name) {
		byte[] ascii = name.getBytes(StandardCharsets.US_ASCII);
		byte[] needle = new byte[ascii.length + 1];
		needle[0] = (byte) ascii.length;
		System.arraycopy(ascii, 0, needle, 1, ascii.length);
		return containsBytes(module, needle);
	}

	@Test
	void parsesScalarDirective() {
		WasmExportCompiler.Decl decl = parse("(rontolisp:wasm-export 'fact :params '(:int) :returns :int)");
		assertThat(decl.name()).isEqualTo("FACT");
		assertThat(decl.paramTypes()).containsExactly(BoundaryType.S32);
		assertThat(decl.returnType()).isEqualTo(BoundaryType.S32);
	}

	@Test
	void parsesMultipleParamsAndMemoryTypes() {
		WasmExportCompiler.Decl decl = parse(
				"(rontolisp:wasm-export 'concat :params '(:string :s-expr) :returns :string)");
		assertThat(decl.paramTypes()).containsExactly(BoundaryType.STRING, BoundaryType.S_EXPR);
		assertThat(WasmExportCompiler.usesMemory(decl)).isTrue();
		assertThat(WasmExportCompiler.paramSlotCount(decl)).isEqualTo(4);
	}

	@Test
	void parsesZeroArgDirective() {
		WasmExportCompiler.Decl decl = parse("(rontolisp:wasm-export 'now :params '() :returns :int)");
		assertThat(decl.paramTypes()).isEmpty();
		assertThat(WasmExportCompiler.usesMemory(decl)).isFalse();
	}

	@Test
	void treatsOmittedReturnsAsVoid() {
		assertThat(parse("(rontolisp:wasm-export 'go :params '(:int))").returnType()).isEqualTo(BoundaryType.VOID);
	}

	@Test
	void treatsExplicitVoidMarkersAsVoid() {
		assertThat(parse("(rontolisp:wasm-export 'go :params '(:int) :returns :void)").returnType())
			.isEqualTo(BoundaryType.VOID);
		assertThat(parse("(rontolisp:wasm-export 'go :params '(:int) :returns nil)").returnType())
			.isEqualTo(BoundaryType.VOID);
		assertThat(parse("(rontolisp:wasm-export 'go :params '(:int) :returns '())").returnType())
			.isEqualTo(BoundaryType.VOID);
	}

	@Test
	void voidReturnHasNoWasmResult() {
		WasmExportCompiler.Decl decl = parse("(rontolisp:wasm-export 'go :params '(:int))");
		assertThat(WasmExportCompiler.resultWasmTypes(decl)).isEmpty();
		assertThat(WasmExportCompiler.usesMemory(decl)).isFalse();
	}

	@Test
	void bytesResultTakesACallerBufferAndAnswersTheFullLength() {
		// :bytes is caller-buffered on the result side (the read(2) shape): the export
		// signature gains a trailing (ptr,cap) pair the host passes, and the single i32
		// result is the vector's FULL length -- an undersized buffer is a retry, not a
		// truncation. A :bytes parameter flattens like a string: raw (ptr,len).
		WasmExportCompiler.Decl decl = parse("(rontolisp:wasm-export 'pull :params '(:int :bytes) :returns :bytes)");
		assertThat(WasmExportCompiler.usesBytes(decl)).isTrue();
		assertThat(WasmExportCompiler.usesMemory(decl)).isTrue();
		assertThat(WasmExportCompiler.paramWasmTypes(decl)).containsExactly(am.ik.wasm.Type.I32, am.ik.wasm.Type.I32,
				am.ik.wasm.Type.I32, am.ik.wasm.Type.I32, am.ik.wasm.Type.I32);
		assertThat(WasmExportCompiler.resultWasmTypes(decl)).containsExactly(am.ik.wasm.Type.I32);
		assertThat(WasmExportCompiler.paramSlotCount(decl)).isEqualTo(5);
	}

	@Test
	void bytesExportCompilesOnTheCoreModulePathsAndIsRefusedElsewhere() {
		// :bytes is a core-module (Preview 1 / --no-wasi) transfer. The component
		// boundary would have to lift it as a canonical-ABI list<u8> (its own change),
		// and --no-gc has no arrays at all -- both reject with the reason.
		String program = """
				(defun blen (v) (length v))
				(rontolisp:wasm-export 'blen :params '(:bytes) :returns :int)
				""";
		List<LispVal> parsed = LispReader.readAllFromString(program);
		assertThat(compile(program)).isNotEmpty();
		assertThat(WasmLispCompiler.builder().noWasi(true).build().compile(LispReader.readAllFromString(program)))
			.isNotEmpty();
		assertThatThrownBy(() -> WasmLispCompiler.builder().component(true).build().compile(parsed))
			.hasMessageContaining(":bytes")
			.hasMessageContaining("--component");
		assertThatThrownBy(() -> new NoGcWasmCompiler().compile(LispReader.readAllFromString("""
				(defun bzero (v) 0)
				(rontolisp:wasm-export 'bzero :params '(:bytes) :returns :int)
				"""))).hasMessageContaining(":bytes");
	}

	@Test
	void defaultsExportNameToTheLispName() {
		assertThat(parse("(rontolisp:wasm-export 'fact :params '(:int) :returns :int)").exportName()).isEqualTo("fact");
	}

	@Test
	void defaultExportNameOfPackageQualifiedNameIsTheUnqualifiedMember() {
		// An export declared inside a user package resolves its name to pkg:name; the
		// host-facing export name must default to the bare member name.
		assertThat(parse("(rontolisp:wasm-export 'app:frame :params '(:float))").exportName()).isEqualTo("frame");
		assertThat(parse("(rontolisp:wasm-export 'app::tick :params '(:float))").exportName()).isEqualTo("tick");
	}

	@Test
	void parsesAsAlias() {
		assertThat(parse("(rontolisp:wasm-export 'fact :as \"fibonacci\" :params '(:int) :returns :int)").exportName())
			.isEqualTo("fibonacci");
		// Leniently, a quoted symbol names the export too.
		assertThat(parse("(rontolisp:wasm-export 'fact :as 'fib :params '(:int) :returns :int)").exportName())
			.isEqualTo("fib");
	}

	@Test
	void rejectsNonStringAsAlias() {
		assertThatThrownBy(() -> parse("(rontolisp:wasm-export 'fact :as 42 :params '(:int) :returns :int)"))
			.hasMessageContaining(":as");
	}

	@Test
	void compiledModuleExportsUnderTheAlias() {
		byte[] bytes = compile("(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))"
				+ "(rontolisp:wasm-export 'fact :as \"fibonacci\" :params '(:int) :returns :int)");
		assertThat(containsAscii(bytes, "fibonacci")).isTrue();
	}

	@Test
	void treatsNilParamsAsNoArguments() {
		assertThat(parse("(rontolisp:wasm-export 'go :params nil :returns :int)").paramTypes()).isEmpty();
		assertThat(parse("(rontolisp:wasm-export 'go :returns :int)").paramTypes()).isEmpty();
	}

	@Test
	void compilesVoidExport() {
		byte[] bytes = compile(
				"(defun ping () (print \"pong\")) (rontolisp:wasm-export 'ping :params '() :returns :void)");
		assertThat(containsAscii(bytes, "ping")).isTrue();
	}

	@Test
	void rejectsUnknownTypeDesignator() {
		assertThatThrownBy(() -> parse("(rontolisp:wasm-export 'g :params '(:widget) :returns :int)"))
			.hasMessageContaining(":WIDGET");
	}

	@Test
	void compiledModuleExportsScalarFunctionByName() {
		byte[] bytes = compile("(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))"
				+ "(rontolisp:wasm-export 'fact :params '(:int) :returns :int)");
		assertThat(containsAscii(bytes, "fact")).isTrue();
	}

	@Test
	void compiledModuleEmitsAllocatorForMemoryExport() {
		byte[] bytes = compile("(defun shout (s) (string-upcase s))"
				+ "(rontolisp:wasm-export 'shout :params '(:string) :returns :string)");
		assertThat(containsAscii(bytes, "__ronto_alloc")).isTrue();
		assertThat(containsAscii(bytes, "shout")).isTrue();
	}

	@Test
	void scalarExportDoesNotEmitAllocator() {
		byte[] bytes = compile("(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))"
				+ "(rontolisp:wasm-export 'fact :params '(:int) :returns :int)");
		assertThat(containsAscii(bytes, "__ronto_alloc")).isFalse();
	}

	@Test
	void memoryExportEmitsTheHostArenaApi() {
		// A memory-exporting module also exports the arena pair, so a resident
		// host can pop the input buffer it bump-allocated: the engine collects the Lisp
		// side, but linear memory at the boundary is invisible to it.
		byte[] bytes = compile("(defun shout (s) (string-upcase s))"
				+ "(rontolisp:wasm-export 'shout :params '(:string) :returns :string)");
		assertThat(containsAscii(bytes, "__ronto_alloc_mark")).isTrue();
		assertThat(containsAscii(bytes, "__ronto_alloc_reset")).isTrue();
	}

	@Test
	void scalarExportOmitsTheHostArenaApi() {
		// No memory-typed export: no linear-memory boundary, so no arena API (and the
		// module stays byte-identical to the shape it had before the arena API).
		byte[] bytes = compile("(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))"
				+ "(rontolisp:wasm-export 'fact :params '(:int) :returns :int)");
		assertThat(containsAscii(bytes, "__ronto_alloc_mark")).isFalse();
	}

	@Test
	void componentModeOmitsTheHostArenaApi() {
		// Under --component the memory is imported, not exported, and the host reaches
		// the heap through the canonical cabi_realloc / cabi_post_* pair -- which does
		// the same intern-guarded pop for itself. So no arena API here.
		List<LispVal> program = LispReader
			.readAllFromString("(defun shout (s) (string-upcase s)) (rontolisp:wasm-export 'shout :params '(:string)"
					+ " :returns :string) (print \"hi\")");
		byte[] component = component(program, OptimizeLevel.NONE);
		assertThat(containsAscii(component, "__ronto_alloc_mark")).isFalse();
		assertThat(containsAscii(component, "cabi_post_i32")).isTrue();
	}

	@Test
	void carriesTheSixtyFourBitDesignatorsOnTheGcBackend() {
		// The 64-bit types used to be a compile-time refusal here (integers widened to
		// a float past i31, exact only below 2^53). The boxed exact-integer
		// representation (.kb/wasm-bignum.md) carries the full signed 64-bit range, so
		// the declarations compile on the GC backend too; the legacy :long spelling is
		// the same type.
		assertThat(compile("(defun f (a b) (* (+ a b) (+ a b)))"
				+ "(rontolisp:wasm-export 'f :params '(:long :long) :returns :long)"))
			.isNotEmpty();
		assertThat(compile("(defun f (a b) (* (+ a b) (+ a b)))"
				+ "(rontolisp:wasm-export 'f :params '(:u64 :u64) :returns :u64)"))
			.isNotEmpty();
	}

	@Test
	void theLegacyIntAndLongSpellingsAreAliasesOfTheirWitTypes() {
		// Every program written against the pre-WIT vocabulary keeps parsing, and
		// normalizes to the canonical spelling -- which is what makes it compile to the
		// same bytes as the WIT-spelled twin.
		WasmExportCompiler.Decl legacy = parse("(rontolisp:wasm-export 'f :params '(:int :long) :returns :int)");
		WasmExportCompiler.Decl canonical = parse("(rontolisp:wasm-export 'f :params '(:s32 :s64) :returns :s32)");
		assertThat(legacy).isEqualTo(canonical);
		assertThat(legacy.paramTypes()).containsExactly(BoundaryType.S32, BoundaryType.S64);
	}

	@Test
	void componentLiftsEachIntegerTypeUnderItsOwnValueTypeCode() {
		// There is no integer subtyping in the component model: lifting a u32 export as
		// s32 would make `wasm-tools component targets` (and jco, and any bindgen host)
		// reject the component against its own world. The type code has to be exact, and
		// the recorded WIT is how the component's own type section reads back.
		WasmLispCompiler compiler = WasmLispCompiler.builder().component(true).build();
		compiler.compile(LispReader.readAllFromString("""
				(defun bump (n) (+ n 1))
				(defun narrow (a b c d) (+ a b c d))
				(rontolisp:wasm-export 'bump :params '(:u32) :returns :u32)
				(rontolisp:wasm-export 'narrow :params '(:s8 :s16 :u8 :u16) :returns :u8)
				"""));
		assertThat(compiler.componentWit()).contains("""
				  export bump: func(p0: u32) -> u32;
				  export narrow: func(p0: s8, p1: s16, p2: u8, p3: u16) -> u8;
				""");
	}

	@Test
	void rejectsExportOfUnknownFunction() {
		assertThatThrownBy(() -> compile("(rontolisp:wasm-export 'nope :params '(:int) :returns :int)"))
			.hasMessageContaining("unknown function");
	}

	@Test
	void rejectsArityMismatch() {
		assertThatThrownBy(
				() -> compile("(defun f (a b) (+ a b)) (rontolisp:wasm-export 'f :params '(:int) :returns :int)"))
			.hasMessageContaining("arity mismatch");
	}

	@Test
	void noWasiModeOmitsWasiImports() {
		// Reactor mode: no wasi_snapshot_preview1 imports, but the export wrapper stays.
		// Its static data packs with WasmDataPack like every other non-served target: the
		// active string data becomes one passive segment the start section's decoder
		// writes back.
		String text = "abcdefghij".repeat(2400);
		List<LispVal> program = LispReader.readAllFromString("(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))"
				+ "(rontolisp:wasm-export 'fact :params '(:int) :returns :int)" + "(defun big () \"" + text
				+ "\")(rontolisp:wasm-export 'big :returns :string)");
		byte[] bytes = WasmLispCompiler.builder().noWasi(true).build().compile(program);
		assertThat(containsAscii(bytes, "wasi_snapshot_preview1")).isFalse();
		assertThat(containsAscii(bytes, "fact")).isTrue();
		assertThat(firstDataSegmentFlags(bytes)).as("the first data segment is passive").isEqualTo(1);
	}

	// The mode byte of a module's first data segment (0 active, 1 passive).
	private static int firstDataSegmentFlags(byte[] module) {
		int[] p = { 8 };
		while (p[0] < module.length) {
			int id = module[p[0]++] & 0xff;
			int size = readUnsignedLeb128(module, p);
			int end = p[0] + size;
			if (id != 11) { // not the data section
				p[0] = end;
				continue;
			}
			readUnsignedLeb128(module, p);
			return readUnsignedLeb128(module, p);
		}
		throw new IllegalStateException("no data section");
	}

	@Test
	void noWasiFdWriteStubIsASink() {
		// The nine omitted imports become internal stubs; eight are `unreachable`, and
		// fd_write is deliberately not one of them -- it reports the iovec as written
		// and returns errno 0, so a reactor discards its output instead of trapping.
		// Pinned on the emitted body, since the behaviour is invisible structurally:
		// unoptimized, before WasmUnusedParams drops the two parameters it never reads.
		List<LispVal> program = LispReader
			.readAllFromString("(defun f (n) (print n) n)(rontolisp:wasm-export 'f :params '(:int) :returns :int)");
		byte[] bytes = WasmLispCompiler.builder().noWasi(true).optimize(OptimizeLevel.NONE).build().compile(program);
		// 0 locals; local.get 3 ; local.get 1 ; i32.load off=4 ; i32.store ; i32.const 0
		byte[] sink = { 0x00, 0x20, 0x03, 0x20, 0x01, 0x28, 0x02, 0x04, 0x36, 0x02, 0x00, 0x41, 0x00, 0x0b };
		assertThat(containsBytes(bytes, sink)).as("the no-wasi fd_write sink body").isTrue();
	}

	// The nine --no-wasi stub bodies, in import-slot order: they are the first nine
	// entries of the code section (WasmLispCompiler emits them before the start
	// function).
	// Each element is the raw body -- the locals declaration included -- exactly as the
	// builders produce it, so a stub's whole policy can be pinned byte for byte.
	private static byte[][] noWasiStubBodies(byte[] module) {
		int[] p = { 8 }; // past the magic + version header
		while (p[0] < module.length) {
			int id = module[p[0]++] & 0xff;
			int size = readUnsignedLeb128(module, p);
			int end = p[0] + size;
			if (id != 10) { // not the code section
				p[0] = end;
				continue;
			}
			int count = readUnsignedLeb128(module, p);
			byte[][] bodies = new byte[Math.min(count, WasmLispCompiler.IMPORT_FUNC_COUNT)][];
			for (int i = 0; i < bodies.length; i++) {
				int bodySize = readUnsignedLeb128(module, p);
				bodies[i] = java.util.Arrays.copyOfRange(module, p[0], p[0] + bodySize);
				p[0] += bodySize;
			}
			return bodies;
		}
		throw new IllegalStateException("no code section");
	}

	private static int readUnsignedLeb128(byte[] buf, int[] p) {
		int result = 0, shift = 0, b;
		do {
			b = buf[p[0]++] & 0xff;
			result |= (b & 0x7f) << shift;
			shift += 7;
		}
		while ((b & 0x80) != 0);
		return result;
	}

	@Test
	void noWasiStubsAnswerWhereverThereIsATrueAnswerAndTrapWhereThereIsNot() {
		// The whole --no-wasi stub policy in one pin. A stub may answer when the answer
		// is TRUE OF THIS MODULE -- no destination for output, no environment
		// variables, no files -- and `random` may generate, because CL's random is a
		// pseudo-random draw from *random-state*, not an entropy API. It may NOT invent
		// input, and it may not name a time that is not the time: those two keep the
		// bare `unreachable`.
		List<LispVal> program = LispReader
			.readAllFromString("(defun f (n) n)(rontolisp:wasm-export 'f :params '(:int) :returns :int)");
		// OptimizeLevel.NONE: the bodies are read off the fixed FUNC_* indices, which the
		// tree shaker renumbers.
		byte[][] bodies = noWasiStubBodies(
				WasmLispCompiler.builder().noWasi(true).optimize(OptimizeLevel.NONE).build().compile(program));

		byte[] trap = { 0x00, 0x00, 0x0b };
		assertThat(bodies[WasmLispCompiler.FUNC_FD_READ]).as("fd_read: answering EOF would invent input")
			.isEqualTo(trap);
		assertThat(bodies[WasmLispCompiler.FUNC_CLOCK_TIME_GET]).as("clock_time_get: no reading means 'no time'")
			.isEqualTo(trap);

		// 0 locals; local.get 3; local.get 1; i32.load off=4; i32.store; i32.const 0
		assertThat(bodies[WasmLispCompiler.FUNC_FD_WRITE]).as("fd_write is a sink")
			.isEqualTo(
					new byte[] { 0x00, 0x20, 0x03, 0x20, 0x01, 0x28, 0x02, 0x04, 0x36, 0x02, 0x00, 0x41, 0x00, 0x0b });
		// 0 locals; *count = 0; *bufsize = 0; return errno 0 -- an EMPTY environment.
		assertThat(bodies[WasmLispCompiler.FUNC_ENVIRON_SIZES_GET]).as("environ_sizes_get reports an empty environment")
			.isEqualTo(new byte[] { 0x00, 0x20, 0x00, 0x41, 0x00, 0x36, 0x02, 0x00, 0x20, 0x01, 0x41, 0x00, 0x36, 0x02,
					0x00, 0x41, 0x00, 0x0b });
		assertThat(bodies[WasmLispCompiler.FUNC_ENVIRON_GET]).as("environ_get: nothing to write, errno 0")
			.isEqualTo(new byte[] { 0x00, 0x41, 0x00, 0x0b });
		// The filesystem family reports an errno the _open / _probe_file /
		// _list_directory / _load runtimes already turn into nil.
		assertThat(bodies[WasmLispCompiler.FUNC_PATH_OPEN]).as("path_open answers ENOENT")
			.isEqualTo(new byte[] { 0x00, 0x41, (byte) WasmIoRuntimeBuilder.ERRNO_NOENT, 0x0b });
		assertThat(bodies[WasmLispCompiler.FUNC_FD_CLOSE]).as("fd_close answers EBADF")
			.isEqualTo(new byte[] { 0x00, 0x41, (byte) WasmIoRuntimeBuilder.ERRNO_BADF, 0x0b });
		assertThat(bodies[WasmLispCompiler.FUNC_FD_READDIR]).as("fd_readdir answers EBADF")
			.isEqualTo(new byte[] { 0x00, 0x41, (byte) WasmIoRuntimeBuilder.ERRNO_BADF, 0x0b });

		// random_get is a SplitMix64 generator over RANDOM_STATE_ADDR: two i64 locals,
		// and the golden-ratio gamma as a signed LEB128 i64 constant.
		byte[] randomGet = bodies[WasmLispCompiler.FUNC_RANDOM_GET];
		assertThat(randomGet).as("random_get is not a trap").isNotEqualTo(trap);
		assertThat(java.util.Arrays.copyOf(randomGet, 3)).as("two i64 locals")
			.isEqualTo(new byte[] { 0x01, 0x02, 0x7e });
		assertThat(containsBytes(randomGet, new byte[] { (byte) 0x95, (byte) 0xf8, (byte) 0xa9, (byte) 0xfa,
				(byte) 0x97, (byte) 0xb7, (byte) 0xde, (byte) 0x9b, (byte) 0x9e, 0x7f }))
			.as("the SplitMix64 gamma")
			.isTrue();
	}

	@Test
	void noWasiCoreModuleExportsTheHostSeedHook() {
		// A --no-wasi module's `random` runs on its own generator from a CONSTANT start
		// state, so every instance would repeat one sequence. __ronto_seed_random lets a
		// host replace that state with real entropy before _initialize -- an export, not
		// an import, because an import would cost the module the one property the flag
		// exists for (instantiate with {}).
		String source = "(defun draw (n) (random n))(rontolisp:wasm-export 'draw :params '(:int) :returns :int)";
		List<LispVal> program = LispReader.readAllFromString(source);
		assertThat(
				containsAscii(WasmLispCompiler.builder().noWasi(true).build().compile(program), "__ronto_seed_random"))
			.as("--no-wasi core module")
			.isTrue();
		// Not on a WASI-carrying build (random_get is the host's there) ...
		assertThat(containsAscii(compile(source), "__ronto_seed_random")).as("Preview 1").isFalse();
		// ... and not on the reactor COMPONENT, whose top level runs at instantiation --
		// there is no window before the load-time draws, and exposing it at all would
		// mean lifting it into the WIT world.
		assertThat(containsAscii(WasmLispCompiler.builder().component(true).noWasi(true).build().compile(program),
				"__ronto_seed_random"))
			.as("--component --no-wasi reactor")
			.isFalse();
	}

	@Test
	void anOptimizedModuleDropsTheHostHooksItsProgramCannotUse() {
		// Both hooks used to be emitted on EVERY --no-wasi core module: two bodies, two
		// function-section entries and two names in the export section -- 65 bytes, 4%
		// of a 1.7 KB reactor that draws no random number and reads no clock. The shake
		// decides it by OBSERVATION rather than by name: a hook survives only while
		// some other surviving body still holds an i32.const naming the cell it writes
		// (WasmTreeShaker.HostCellHook). A string crosses here, so the module encodes and
		// decodes UTF-8, whose three-byte lead 0xE0 is the clock cell's address, a
		// number.
		String neither = """
				(defun fib (n) (if (<= n 1) n (+ (fib (- n 1)) (fib (- n 2)))))
				(rontolisp:wasm-export 'fib :params '(:s32) :returns :s32)
				(defun shout (s) (string-upcase s))
				(rontolisp:wasm-export 'shout :params '(:string) :returns :string)
				""";
		byte[] unoptimized = compileNoWasi(neither);
		assertThat(containsExportName(unoptimized, "__ronto_seed_random")).as("--optimize=off keeps both").isTrue();
		assertThat(containsExportName(unoptimized, "__ronto_set_time")).as("--optimize=off keeps both").isTrue();

		byte[] optimized = compileNoWasiOptimized(neither);
		assertThat(containsExportName(optimized, "__ronto_seed_random")).as("no draw, no seed hook").isFalse();
		assertThat(containsExportName(optimized, "__ronto_set_time")).as("no clock read, no clock hook").isFalse();
		assertThat(containsAscii(optimized, "__ronto_seed_random")).as("and the NAME goes with the entry").isFalse();
		assertThat(optimized.length).isLessThan(unoptimized.length);

		// Each hook answers for its own cell: a program that only draws keeps only the
		// seed hook, one that only reads the clock only the clock hook.
		byte[] draws = compileNoWasiOptimized("""
				(defun draw () (random 100))
				(rontolisp:wasm-export 'draw :params '() :returns :s32)
				""");
		assertThat(containsExportName(draws, "__ronto_seed_random")).as("a draw keeps its seed hook").isTrue();
		assertThat(containsExportName(draws, "__ronto_set_time")).as("but not the clock hook").isFalse();

		byte[] clocks = compileNoWasiOptimized("""
				(defun now () (mod (get-universal-time) 100000))
				(rontolisp:wasm-export 'now :params '() :returns :s32)
				""");
		assertThat(containsExportName(clocks, "__ronto_set_time")).as("a clock read keeps its clock hook").isTrue();
		assertThat(containsExportName(clocks, "__ronto_seed_random")).as("but not the seed hook").isFalse();
	}

	private static byte[] compileNoWasiOptimized(String source) {
		return WasmLispCompiler.builder()
			.noWasi(true)
			.optimize(OptimizeLevel.SIZE)
			.build()
			.compile(LispReader.readAllFromString(source));
	}

	@Test
	void noWasiCoreModuleExportsTheHostClockHook() {
		// The same move as the seed hook, for the one service a module with no imports
		// cannot answer on its own: the host writes the time it really knows (nanos
		// since the Unix epoch) and the clock built-ins report it. Calling it before
		// _initialize is what makes a library that timestamps while it LOADS -- the
		// lack-middleware-session case -- loadable on a reactor at all.
		// ignore-errors puts the module in EH mode, and READING its secondary value is
		// what materializes the refusal MESSAGE in the data section (outside EH mode
		// %error is a bare `unreachable`; and since signal messages are lazy on this
		// backend, a program that never reads the condition does not carry the text
		// either) -- the shape the assertions on the message below need.
		String source = """
				(defun t0 () (multiple-value-bind (v c) (ignore-errors (get-universal-time)) (or v 0)))
				(rontolisp:wasm-export 't0 :returns :s64)
				""";
		List<LispVal> program = LispReader.readAllFromString(source);
		byte[] core = WasmLispCompiler.builder().noWasi(true).build().compile(program);
		assertThat(containsExportName(core, "__ronto_set_time")).as("--no-wasi core module").isTrue();
		// Until it is called the cell is zero, which names 1970 rather than "no time",
		// so the built-ins refuse -- and say which hook fills it.
		assertThat(containsAscii(core, "hands to the exported __ronto_set_time hook")).as("the refusal names it")
			.isTrue();
		// It survives --host-random, which retires only the seed hook: entropy and the
		// clock are independent services, and only one of them has a module-local
		// generator to make redundant.
		byte[] hostRandom = WasmLispCompiler.builder()
			.noWasi(true)
			.optimize(OptimizeLevel.NONE)
			.hostRandom(true)
			.build()
			.compile(program);
		assertThat(containsExportName(hostRandom, "__ronto_set_time")).as("--host-random").isTrue();
		assertThat(containsAscii(hostRandom, "__ronto_seed_random")).as("--host-random retires the seed hook")
			.isFalse();
		// Not on a WASI-carrying build (the clock is the host's there) ...
		assertThat(containsAscii(compile(source), "__ronto_set_time")).as("Preview 1").isFalse();
		// ... and not on the reactor COMPONENT: its top level runs at instantiation, so
		// there is no window in which a host could set the time before the first read,
		// and exposing the hook would mean lifting it into the WIT world. The clock
		// there keeps signalling, with a message that says so instead of naming a hook
		// the build does not have (the export name only appears inside that text).
		byte[] reactor = WasmLispCompiler.builder().component(true).noWasi(true).build().compile(program);
		assertThat(containsExportName(reactor, "__ronto_set_time")).as("--component --no-wasi reactor").isFalse();
		assertThat(containsAscii(reactor, "reactor component imports nothing")).as("it says so instead").isTrue();
	}

	@Test
	void aTopLevelClockReadOnTheReactorComponentNamesNoHook() {
		// The top level compiles in contexts of its own; a clock read there must refuse
		// with the reactor component's text, as one inside a defun does, not point at a
		// hook the shape does not have.
		String source = """
				(defvar *t0* (handler-case (get-universal-time) (error (c) (length (princ-to-string c)))))
				(defun t0 () *t0*)
				(rontolisp:wasm-export 't0 :returns :s64)
				""";
		byte[] reactor = WasmLispCompiler.builder()
			.component(true)
			.noWasi(true)
			.build()
			.compile(LispReader.readAllFromString(source));
		assertThat(containsAscii(reactor, "reactor component imports nothing")).isTrue();
		assertThat(containsAscii(reactor, "hands to the exported __ronto_set_time hook")).isFalse();
	}

	@Test
	void aHostOptInForwardsItsSlotAndHostRandomRetiresTheSeedHook() {
		// --host-random is the ONE opt-in out of the zero-import contract, and it opts
		// out of exactly one slot: random_get stops being the module's own SplitMix64
		// and forwards its (buf, len) to the injected host import, whose call index the
		// WasmImportInjector has rewritten to 0 (it is the only import). Everything the
		// module-local generator implied goes with it -- there is no state left to
		// seed, so no __ronto_seed_random -- and the entropy API is sound again,
		// because the bytes really are the host's.
		// %random-byte is the primitive rontolisp:random-bytes is built out of, and the
		// one the compiler gates -- spelled directly here so the check does not depend
		// on the CLI's library splice.
		String source = """
				(defun draw (n) (random n))
				(rontolisp:wasm-export 'draw :params '(:int) :returns :int)
				(defun secret () (rontolisp::%random-byte))
				(rontolisp:wasm-export 'secret :params '() :returns :int)
				""";
		List<LispVal> program = LispReader.readAllFromString(source);
		byte[] hostRandom = WasmLispCompiler.builder()
			.noWasi(true)
			.optimize(OptimizeLevel.NONE)
			.hostRandom(true)
			.build()
			.compile(program);
		// 0 locals; local.get 0; local.get 1; call 0; end
		assertThat(noWasiStubBodies(hostRandom)[WasmLispCompiler.FUNC_RANDOM_GET]).as("random_get forwards to the host")
			.isEqualTo(new byte[] { 0x00, 0x20, 0x00, 0x20, 0x01, 0x10, 0x00, 0x0b });
		assertThat(containsAscii(hostRandom, "__ronto_seed_random")).as("nothing left to seed").isFalse();

		// The default is unchanged: the module-local generator and the seed hook beside
		// it. That the ENTROPY API follows the slot is pinned in WasmImportCompilerTest,
		// where a surviving import is the proof that %random-byte reaches the host.
		byte[] selfContained = WasmLispCompiler.builder().noWasi(true).build().compile(program);
		assertThat(noWasiStubBodies(selfContained)[WasmLispCompiler.FUNC_RANDOM_GET])
			.isNotEqualTo(noWasiStubBodies(hostRandom)[WasmLispCompiler.FUNC_RANDOM_GET]);
		assertThat(containsAscii(selfContained, "__ronto_seed_random")).isTrue();

		// --host-output: fd_write forwards its four parameters to the import appended
		// after the entropy source; the sink is the default.
		byte[] hostOutput = WasmLispCompiler.builder()
			.noWasi(true)
			.optimize(OptimizeLevel.NONE)
			.hostRandom(true)
			.hostOutput(true)
			.build()
			.compile(program);
		// 0 locals; local.get 0..3; call 1; end
		assertThat(noWasiStubBodies(hostOutput)[WasmLispCompiler.FUNC_FD_WRITE]).as("fd_write forwards to the host")
			.isEqualTo(new byte[] { 0x00, 0x20, 0x00, 0x20, 0x01, 0x20, 0x02, 0x20, 0x03, 0x10, 0x01, 0x0b });
		assertThat(noWasiStubBodies(hostRandom)[WasmLispCompiler.FUNC_FD_WRITE])
			.isEqualTo(WasmIoRuntimeBuilder.buildNoWasiFdWriteSinkBody());
	}

	@Test
	void aHostOptInIsRejectedWhereThereIsNoSlotToRoute() {
		// Every other WASM build already draws from the host (preview1's random_get,
		// the component's wasi:random), and a --no-wasi reactor COMPONENT imports
		// nothing at all by contract -- an entropy import there would be a WIT
		// world-shape decision, not a core export one.
		assertThatThrownBy(() -> WasmLispCompiler.builder().optimize(OptimizeLevel.NONE).hostRandom(true).build())
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--host-random requires --no-wasi");
		assertThatThrownBy(() -> WasmLispCompiler.builder()
			.component(true)
			.noWasi(true)
			.optimize(OptimizeLevel.NONE)
			.hostRandom(true)
			.build()).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--host-random cannot be combined with --component");
		assertThatThrownBy(() -> WasmLispCompiler.builder().hostOutput(true).build())
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--host-output requires --no-wasi");
		assertThatThrownBy(() -> WasmLispCompiler.builder().component(true).noWasi(true).hostOutput(true).build())
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--host-output cannot be combined with --component");
	}

	private static boolean containsBytes(byte[] haystack, byte[] needle) {
		outer: for (int i = 0; i + needle.length <= haystack.length; i++) {
			for (int j = 0; j < needle.length; j++) {
				if (haystack[i + j] != needle[j]) {
					continue outer;
				}
			}
			return true;
		}
		return false;
	}

	@Test
	void defaultModeKeepsWasiImports() {
		// OptimizeLevel.NONE: the assertion is that the import is THERE, and a shaken
		// module keeps only the WASI functions its program can reach -- this one prints
		// nothing.
		byte[] bytes = WasmLispCompiler.builder()
			.optimize(OptimizeLevel.NONE)
			.build()
			.compile(LispReader.readAllFromString("(defun fact (n) (if (<= n 1) 1 (* n (fact (- n 1)))))"
					+ "(rontolisp:wasm-export 'fact :params '(:int) :returns :int)"));
		assertThat(containsAscii(bytes, "wasi_snapshot_preview1")).isTrue();
	}

	@Test
	void componentNoWasiIsAReactorThatImportsNothing() {
		// --no-wasi under --component: a REACTOR component. No component-level import
		// section (the import block, the adapter and the shared memory module are all
		// gone), no wasi:cli/run export, ONE core module whose START SECTION runs the
		// top level at instantiation. Asserted on the component's structure, not on an
		// ASCII needle: the bundled adapter used to carry "wasi_snapshot_preview1" in
		// its own export names, which made the needle-based predecessor of this test
		// pass whatever the compiler did. The zero-import property must hold with AND
		// without --optimize -- it is the flag's contract, not a narrowing outcome.
		List<LispVal> program = LispReader.readAllFromString("""
				(print (+ 1 2))
				(defparameter *base* 41)
				(defun bump () (+ *base* 1))
				(rontolisp:wasm-export 'bump :params '() :returns :int)
				""");
		for (OptimizeLevel level : List.of(OptimizeLevel.NONE, OptimizeLevel.DEFAULT)) {
			byte[] component = WasmLispCompiler.builder()
				.component(true)
				.noWasi(true)
				.optimize(level)
				.build()
				.compile(program);
			assertThat(componentSectionIds(component)).as("component import section under " + level)
				.doesNotContain(am.ik.wasm.ComponentWriter.SEC_IMPORT);
			assertThat(containsAscii(component, "wasi:cli/run")).as("run export under " + level).isFalse();
			List<byte[]> cores = componentCoreModules(component);
			assertThat(cores).as("core modules under " + level).hasSize(1);
			// Core section id 8 = start: the engine runs the top level at instantiation.
			assertThat(componentSectionIds(cores.get(0))).as("core start section under " + level).contains(8);
			assertThat(containsAscii(component, "bump")).isTrue();
		}
	}

	@Test
	void componentNoWasiReactorRecordsTheEmptyWorldWit() {
		// The reactor's --emit-wit world: no imports, no fixed export -- exactly the
		// appended wasm-export items (byte-diffed against wasm-tools component wit in
		// WitOracleE2eTest). Exact equality is the point: it proves no import line and
		// no wasi:cli/run survive.
		List<LispVal> program = LispReader.readAllFromString("""
				(defparameter *greeting* "hello, ")
				(defun greet (name) (concatenate 'string *greeting* name))
				(rontolisp:wasm-export 'greet :params '(:string) :returns :string)
				""");
		WasmLispCompiler compiler = WasmLispCompiler.builder().component(true).noWasi(true).build();
		compiler.compile(program);
		assertThat(compiler.componentWit()).isEqualTo("""
				package root:component;

				world root {
				  export greet: func(p0: string) -> string;
				}
				""");
	}

	@Test
	void componentNoWasiRejectsServeAndWitImports() {
		// A serve component's entire surface is wasi:http, and any WIT interface
		// binding is a component-level import: both contradict "imports nothing", so
		// both must refuse by name instead of quietly dropping a flag.
		assertThatThrownBy(() -> WasmLispCompiler.builder()
			.component(true)
			.noWasi(true)
			.optimize(OptimizeLevel.NONE)
			.serve(true)
			.build()).hasMessageContaining("--no-wasi").hasMessageContaining("rontolisp:http-handler");
	}

	// The (id, size, payload) section ids of a component OR a core module (both share
	// the same section framing after the 8-byte magic/version preamble).
	private static List<Integer> componentSectionIds(byte[] binary) {
		List<Integer> ids = new java.util.ArrayList<>();
		int pos = 8;
		while (pos < binary.length) {
			ids.add((int) binary[pos++]);
			int size = 0;
			int shift = 0;
			while (true) {
				int b = binary[pos++] & 0xFF;
				size |= (b & 0x7F) << shift;
				if ((b & 0x80) == 0) {
					break;
				}
				shift += 7;
			}
			pos += size;
		}
		return ids;
	}

	// The payloads of a component's core-module sections (each a whole core module).
	private static List<byte[]> componentCoreModules(byte[] component) {
		List<byte[]> modules = new java.util.ArrayList<>();
		int pos = 8;
		while (pos < component.length) {
			int id = component[pos++];
			int size = 0;
			int shift = 0;
			while (true) {
				int b = component[pos++] & 0xFF;
				size |= (b & 0x7F) << shift;
				if ((b & 0x80) == 0) {
					break;
				}
				shift += 7;
			}
			if (id == am.ik.wasm.ComponentWriter.SEC_CORE_MODULE) {
				modules.add(java.util.Arrays.copyOfRange(component, pos, pos + size));
			}
			pos += size;
		}
		return modules;
	}

	@Test
	void componentModeLiftsScalarExport() {
		// A scalar export is core-exported, aliased and canonically lifted into a
		// component-model export under its name; no memory allocator and none
		// of the string-ABI helpers appear (cabi_realloc exists in every GC component --
		// the shared mem module exports one -- so absence is pinned on cabi_post_).
		List<LispVal> program = LispReader
			.readAllFromString("(defun sumsq (a b) (* (+ a b) (+ a b))) (rontolisp:wasm-export 'sumsq"
					+ " :params '(:int :int) :returns :int) (print \"hi\")");
		byte[] component = component(program, OptimizeLevel.NONE);
		assertThat(containsAscii(component, "sumsq")).isTrue();
		assertThat(containsAscii(component, "__ronto_alloc")).isFalse();
		assertThat(containsAscii(component, "cabi_post_")).isFalse();
	}

	@Test
	void componentModeLiftsStringExportThroughCanonicalStringAbi() {
		// A :string export appends the canonical string ABI helpers to
		// the core module: the core's own cabi_realloc and the shared per-signature
		// post-return (here cabi_post_i32 -- a :string result flattens to a single i32
		// return pointer, so the shim's flat result and a :int result share one kind).
		List<LispVal> program = LispReader
			.readAllFromString("(defun shout (s) (string-upcase s)) (rontolisp:wasm-export 'shout :params '(:string)"
					+ " :returns :string) (print \"hi\")");
		byte[] component = component(program, OptimizeLevel.NONE);
		assertThat(containsAscii(component, "shout")).isTrue();
		// Nothing outside the component reads what its core modules call each other, so
		// every other level spells it as short as it goes.
		byte[] shortened = component(program, OptimizeLevel.DEFAULT);
		assertThat(containsAscii(shortened, "shout")).isTrue();
		for (String name : List.of("cabi_post_i32", "cabi_realloc", "wasi_snapshot_preview1", "fd_write",
				"stdout-write")) {
			assertThat(containsAscii(component, name)).as(name).isTrue();
			assertThat(containsAscii(shortened, name)).as(name).isFalse();
		}
	}

	private static byte[] component(List<LispVal> program, OptimizeLevel level) {
		return WasmLispCompiler.builder().component(true).optimize(level).build().compile(program);
	}

	@Test
	void componentModeStringExportKindsShareOnePostReturnPerSignature() {
		// Post-returns are shared per flat-result signature: :string + :int returns both
		// use cabi_post_i32, a :float return adds cabi_post_f64, a :void one
		// cabi_post_void.
		List<LispVal> program = LispReader.readAllFromString("""
				(defun echo (s) s)
				(defun measure (s) (length s))
				(defun ratio (s) 0.5)
				(defun sink (s) nil)
				(rontolisp:wasm-export 'echo :params '(:string) :returns :string)
				(rontolisp:wasm-export 'measure :params '(:string) :returns :int)
				(rontolisp:wasm-export 'ratio :params '(:string) :returns :float)
				(rontolisp:wasm-export 'sink :params '(:string) :returns :void)
				""");
		byte[] component = component(program, OptimizeLevel.NONE);
		assertThat(containsAscii(component, "cabi_post_i32")).isTrue();
		assertThat(containsAscii(component, "cabi_post_f64")).isTrue();
		assertThat(containsAscii(component, "cabi_post_void")).isTrue();
	}

	@Test
	void parsesAsyncOption() {
		// :async t marks the component lift async; default is sync.
		assertThat(parse("(rontolisp:wasm-export 'f :params '(:int) :returns :int :async t)").async()).isTrue();
		assertThat(parse("(rontolisp:wasm-export 'f :params '(:int) :returns :int :async nil)").async()).isFalse();
		assertThat(parse("(rontolisp:wasm-export 'f :params '(:int) :returns :int)").async()).isFalse();
	}

	@Test
	void defaultsParamNamesToPositionalLabels() {
		// A WASM parameter has no name; p0, p1, ... are the labels the --component lift
		// encodes into the export's function type, and therefore what --emit-wit shows.
		assertThat(parse("(rontolisp:wasm-export 'f :params '(:int :string) :returns :int)").paramNames())
			.containsExactly("p0", "p1");
		assertThat(parse("(rontolisp:wasm-export 'now :params '() :returns :int)").paramNames()).isEmpty();
		assertThat(parse("(rontolisp:wasm-export 'now :returns :int)").paramNames()).isEmpty();
	}

	@Test
	void parsesExplicitParamNames() {
		// rontolisp:wit-export fills these in from the WIT world, which is why an
		// implemented world round-trips through --emit-wit with its own parameter names.
		assertThat(parse("(rontolisp:wasm-export 'f :params '(:string :int) :param-names '(text repeat-count)"
				+ " :returns :string)")
			.paramNames()).containsExactly("text", "repeat-count");
		// Leniently, strings name parameters too.
		assertThat(parse("(rontolisp:wasm-export 'f :params '(:string) :param-names '(\"text\") :returns :string)")
			.paramNames()).containsExactly("text");
		assertThat(parse("(rontolisp:wasm-export 'f :params '() :param-names nil :returns :int)").paramNames())
			.isEmpty();
	}

	@Test
	void rejectsParamNamesThatDoNotMatchTheParamCount() {
		assertThatThrownBy(
				() -> parse("(rontolisp:wasm-export 'f :params '(:int :int) :param-names '(a) :returns :int)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(":param-names has 1 name(s) but :params has 2 type(s)");
	}

	@Test
	void rejectsAParamNameThatIsNotAComponentModelLabel() {
		// The lifted function type's parameter labels obey the same lower-kebab-case
		// grammar as an export name.
		assertThatThrownBy(
				() -> parse("(rontolisp:wasm-export 'f :params '(:int) :param-names '(\"Foo\") :returns :int)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("is not a valid component-model parameter name");
		assertThatThrownBy(() -> parse("(rontolisp:wasm-export 'f :params '(:int) :param-names '(x_y) :returns :int)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("'x_y' is not a valid component-model parameter name");
		assertThatThrownBy(() -> parse("(rontolisp:wasm-export 'f :params '(:int) :param-names '(:x) :returns :int)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(":param-names expects symbols or strings");
		assertThatThrownBy(() -> parse("(rontolisp:wasm-export 'f :params '(:int) :param-names (a) :returns :int)"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(":param-names expects a quoted list");
	}

	@Test
	void componentLiftsTheExportWithItsOwnParamNames() {
		// The labels ride into the component's function type, so --emit-wit prints them
		// (this
		// is what makes an implemented WIT world round-trip with its parameter names).
		List<LispVal> program = LispReader
			.readAllFromString("(defun shout (s) (string-upcase s)) (rontolisp:wasm-export 'shout :params '(:string)"
					+ " :param-names '(text) :returns :string)");
		WasmLispCompiler compiler = WasmLispCompiler.builder().component(true).build();
		byte[] component = compiler.compile(program);
		assertThat(containsAscii(component, "text")).isTrue();
		assertThat(compiler.componentWit()).contains("export shout: func(text: string) -> string;");
	}

	@Test
	void defaultParamNamesAreByteIdenticalToTheExplicitPositionalOnes() {
		// The default is exactly p0, p1, ... : spelling them out changes nothing, so
		// every
		// artifact predating :param-names is unaffected by it.
		String defun = "(defun sumsq (a b) (* (+ a b) (+ a b)))";
		byte[] omitted = WasmLispCompiler.builder()
			.component(true)
			.build()
			.compile(LispReader.readAllFromString(
					defun + " (rontolisp:wasm-export 'sumsq :params '(:int :int) :returns :int) (print \"hi\")"));
		byte[] explicit = WasmLispCompiler.builder()
			.component(true)
			.build()
			.compile(LispReader.readAllFromString(
					defun + " (rontolisp:wasm-export 'sumsq :params '(:int :int) :param-names '(p0 p1) :returns :int)"
							+ " (print \"hi\")"));
		assertThat(explicit).isEqualTo(omitted);
	}

	@Test
	void rejectsNonBooleanAsyncValue() {
		assertThatThrownBy(() -> parse("(rontolisp:wasm-export 'f :params '(:int) :returns :int :async :yes)"))
			.hasMessageContaining(":async expects t or nil");
	}

	@Test
	void componentModeLiftsAsyncExportWithAsyncFuncType() {
		// An :async t export lifts against an async function type (tag 0x43, the run
		// shape) instead of the sync 0x40 form -- the ONLY byte difference, so I/O inside
		// the export blocks cooperatively instead of trapping. The core module and the
		// rest of the component wiring are unchanged.
		String defun = "(defun noisy (a b) (print (+ a b)) (+ a b))";
		List<LispVal> syncProgram = LispReader.readAllFromString(
				defun + " (rontolisp:wasm-export 'noisy :params '(:int :int) :returns :int) (print \"hi\")");
		List<LispVal> asyncProgram = LispReader.readAllFromString(
				defun + " (rontolisp:wasm-export 'noisy :params '(:int :int) :returns :int :async t) (print \"hi\")");
		byte[] sync = WasmLispCompiler.builder().component(true).build().compile(syncProgram);
		byte[] async = WasmLispCompiler.builder().component(true).build().compile(asyncProgram);
		// (s32 p0, s32 p1) -> s32 golden bytes, sync (0x40...) vs async (0x43...); see
		// ComponentWriterTest.asyncFuncTypeScalarsEncoding.
		byte[] syncType = hexBytes("40020270307a0270317a007a");
		byte[] asyncType = hexBytes("43020270307a0270317a007a");
		assertThat(indexOf(sync, syncType)).isNotNegative();
		assertThat(indexOf(sync, asyncType)).isNegative();
		assertThat(indexOf(async, asyncType)).isNotNegative();
		assertThat(indexOf(async, syncType)).isNegative();
		assertThat(async).hasSameSizeAs(sync);
	}

	@Test
	void asyncNilComponentIsByteIdenticalToOmittedAsync() {
		String defun = "(defun sumsq (a b) (* (+ a b) (+ a b)))";
		byte[] omitted = WasmLispCompiler.builder()
			.component(true)
			.build()
			.compile(LispReader.readAllFromString(
					defun + " (rontolisp:wasm-export 'sumsq :params '(:int :int) :returns :int) (print \"hi\")"));
		byte[] explicitNil = WasmLispCompiler.builder()
			.component(true)
			.build()
			.compile(LispReader.readAllFromString(defun
					+ " (rontolisp:wasm-export 'sumsq :params '(:int :int) :returns :int :async nil) (print \"hi\")"));
		assertThat(explicitNil).isEqualTo(omitted);
	}

	@Test
	void arenaResetIsGuardedByTheInternPoolHighWater() {
		// The pop is HEAP_PTR = max(mark, RT_INTERN_HEAP) -- HEAP_PTR is a stack pointer
		// over a PERMANENT low region here (the interned-symbol byte pool _intern copies
		// into), so popping to a bare mark would dangle the intern registry's records.
		// Pin both halves: the guarded reset body is in the module, and _intern records
		// the pool's top only for the modules that export the arena. As the backend
		// writes
		// it: the passes over a body spell it in fewer bytes.
		byte[] bytes = WasmLispCompiler.builder()
			.optimize(OptimizeLevel.NONE)
			.build()
			.compile(LispReader.readAllFromString("(defun shout (s) (string-upcase s))"
					+ "(rontolisp:wasm-export 'shout :params '(:string) :returns :string)"));
		assertThat(indexOf(bytes, WasmExportRuntimeBuilder.buildAllocResetBody(false)))
			.as("the guarded reset body is emitted")
			.isNotNegative();
		byte[] guardStore = hexBytes("41AC01"); // i32.const 172 (RT_INTERN_HEAP_ADDR)
		assertThat(indexOf(WasmReadRuntimeBuilder.buildInternBody(0, 0, true), guardStore)).isNotNegative();
		assertThat(indexOf(WasmReadRuntimeBuilder.buildInternBody(0, 0, false), guardStore)).isNegative();
	}

	private static byte[] hexBytes(String hex) {
		byte[] out = new byte[hex.length() / 2];
		for (int i = 0; i < out.length; i++) {
			out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
		}
		return out;
	}

	private static int indexOf(byte[] haystack, byte[] needle) {
		outer: for (int i = 0; i <= haystack.length - needle.length; i++) {
			for (int j = 0; j < needle.length; j++) {
				if (haystack[i + j] != needle[j]) {
					continue outer;
				}
			}
			return i;
		}
		return -1;
	}

	@Test
	void anExportNameTheModuleExportsAlreadyIsRefused() {
		// "run" is taken by the lifted wasi:cli/run entry; a second core export under
		// the same name would make the module invalid.
		List<LispVal> program = LispReader.readAllFromString(
				"(defun run-it (a) a) (rontolisp:wasm-export 'run-it :as \"run\" :params '(:int) :returns :int)");
		assertThatThrownBy(() -> WasmLispCompiler.builder().component(true).build().compile(program))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("collides with the component's wasi:cli/run entry");
		// So are a core module's own exports and a name two exports give, on both
		// backends, where the engine would refuse the module ("Duplicate export name").
		String own = "rontolisp:wasm-export of F names the export '%s', which the module exports itself (its "
				+ "memory, its entry and the names starting __ronto_ or cabi_); rename it with :as";
		String twice = "rontolisp:wasm-export of G and of F both name the export 'h': a module exports a name "
				+ "once; rename one with :as";
		String exported = "(defun f (x) (+ x 1)) (defun g (x) (+ x 2)) (rontolisp:wasm-export 'f :as \"%s\" "
				+ ":params '(:s32) :returns :s32) (rontolisp:wasm-export 'g :as \"%s\" :params '(:s32) :returns :s32)";
		for (String[] names : new String[][] { { "memory", "g" }, { "h", "h" }, { "_initialize", "g" },
				{ "__ronto_alloc", "g" } }) {
			List<LispVal> clash = LispReader.readAllFromString(exported.formatted(names[0], names[1]));
			String expected = names[0].equals("h") ? twice : own.formatted(names[0]);
			assertThatThrownBy(() -> WasmLispCompiler.builder().noWasi(true).build().compile(clash)).as(names[0])
				.hasMessage(expected);
			assertThatThrownBy(() -> new NoGcWasmCompiler().compile(clash)).as(names[0]).hasMessage(expected);
		}
	}

	@Test
	void componentModeRejectsNonKebabExportName() {
		// A component export name must fit the component-model label grammar; :as fixes
		// it.
		List<LispVal> program = LispReader
			.readAllFromString("(defun sum*of* (a b) (+ a b)) (rontolisp:wasm-export 'sum*of*"
					+ " :params '(:int :int) :returns :int)");
		assertThatThrownBy(() -> WasmLispCompiler.builder().component(true).build().compile(program))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("not a valid component-model export name");
	}

	@Test
	void componentCompileRecordsTheWitText() {
		// The CLI's --emit-wit output: the compiled component's typed world, with the
		// user
		// exports after the fixed run export (WitEmitter renders; templates + export
		// lines proven against wasm-tools component wit in WitOracleE2eTest).
		List<LispVal> program = LispReader.readAllFromString("""
				(defun pure-add (a b) (+ a b))
				(rontolisp:wasm-export 'pure-add :params '(:int :int) :returns :int)
				(rontolisp:wasm-export 'pure-add :as "add-async" :params '(:int :int) :returns :int :async t)
				""");
		WasmLispCompiler compiler = WasmLispCompiler.builder().component(true).build();
		assertThat(compiler.componentWit()).isNull();
		compiler.compile(program);
		assertThat(compiler.componentWit()).contains("""
				  export wasi:cli/run@0.3.0;
				  export pure-add: func(p0: s32, p1: s32) -> s32;
				  export add-async: async func(p0: s32, p1: s32) -> s32;
				}
				""");
	}

	@Test
	void componentWitPicksTheImportVariantOfTheCompiledBlobSet() {
		// The world's fixed imports come from the ONE base variant; fetch and tcp both
		// show up as user WIT-interface imports on top of it (the http.lisp /
		// sockets.lisp splices), so the recorded WIT tracks what the program uses.
		WasmLispCompiler base = WasmLispCompiler.builder().component(true).build();
		base.compile(LispReader.readAllFromString("(print 1)"));
		assertThat(base.componentWit()).doesNotContain("wasi:http").doesNotContain("wasi:sockets");
		WasmLispCompiler http = WasmLispCompiler.builder().component(true).build();
		http.compile(am.ik.rontolisp.eval.WitLibrary.process(am.ik.rontolisp.eval.HttpLibrary.process(
				LispReader.readAllFromString("(print (rontolisp:fetch \"http://127.0.0.1:9/\"))"),
				am.ik.rontolisp.compiler.WitExportDirective.Backend.WASM_COMPONENT, false)));
		assertThat(http.componentWit()).contains("  import wasi:http/client@0.3.0;");
		WasmLispCompiler sock = WasmLispCompiler.builder().component(true).build();
		sock.compile(am.ik.rontolisp.eval.WitLibrary.process(am.ik.rontolisp.eval.StdinLibrary.process(
				am.ik.rontolisp.eval.SocketsLibrary.process(
						LispReader.readAllFromString("(close (rontolisp:tcp-listen 7777))"),
						am.ik.rontolisp.compiler.WitExportDirective.Backend.WASM_COMPONENT),
				am.ik.rontolisp.compiler.WitExportDirective.Backend.WASM_COMPONENT, false)));
		String sockWit = java.util.Objects.requireNonNull(sock.componentWit());
		assertThat(sockWit).contains("  import wasi:sockets/types@0.3.0;")
			.contains("  import wasi:sockets/ip-name-lookup@0.3.0;");
		// stdin.lisp rides the FIXED import block (wasi:cli/stdin is already one of the
		// base world's fixed imports), so splicing it adds no import line: exactly one
		// mention, the fixed one.
		assertThat(sockWit.split("import wasi:cli/stdin@0.3.0;", -1)).hasSize(2);
	}

	@Test
	void serveComponentExportsTheIncomingHandlerAndAtClosedTakesTheSmallerPack() {
		String source = """
				(defun h (env) (list 200 nil (list "%s")))
				(rontolisp:http-handler 'h)
				""";
		WasmLispCompiler compiler = serveCompiler(OptimizeLevel.NONE);
		compiler.compile(serveProgram(source.formatted("x")));
		assertThat(compiler.componentWit()).contains("  export wasi:http/handler@0.3.0;")
			.doesNotContain("http-dispatch");
		// Sixteen symbols in no order: about four bits a byte in Huffman codes, and too
		// few matches for LZ4 to take much off.
		String text = new Random(11).ints(60_000, 0, 16)
			.mapToObj(i -> String.valueOf(Character.forDigit(i, 16)))
			.collect(Collectors.joining());
		int bare = serveCompiler(OptimizeLevel.CLOSED).compile(serveProgram(source.formatted("x"))).length;
		int carrying = serveCompiler(OptimizeLevel.CLOSED).compile(serveProgram(source.formatted(text))).length;
		assertThat(carrying - bare).isBetween(text.length() / 2, text.length() * 65 / 100);
	}

	private static WasmLispCompiler serveCompiler(OptimizeLevel level) {
		return WasmLispCompiler.builder().component(true).optimize(level).serve(true).build();
	}

	// The serve pipeline CompileFrontend runs, so the handler is what the module calls.
	private static List<LispVal> serveProgram(String source) {
		var backend = am.ik.rontolisp.compiler.WitExportDirective.Backend.WASM_COMPONENT;
		List<LispVal> loaded = LispReader.readAllFromString(source);
		boolean bufferBody = am.ik.rontolisp.compiler.ClackEnv.usesBufferedBody(loaded);
		loaded = am.ik.rontolisp.eval.HttpLibrary.process(loaded, backend, true);
		loaded = am.ik.rontolisp.eval.HttpServerLibrary.process(loaded, bufferBody,
				am.ik.rontolisp.reader.Features.WASM);
		loaded = am.ik.rontolisp.eval.WaitForLibrary.process(loaded, backend);
		return am.ik.rontolisp.eval.WitLibrary
			.process(am.ik.rontolisp.eval.GrayStreamsLibrary.process(am.ik.rontolisp.eval.LispPreludeLibrary
				.process(am.ik.rontolisp.eval.UserMacroExpander.expand(loaded))));
	}

	// OptimizeLevel.NONE: its one caller matches `call FUNC_P1_FUTURE_AWAIT` as literal
	// bytes, and the tree shaker renumbers functions.
	private static byte[] compileNoWasi(String source) {
		return WasmLispCompiler.builder()
			.noWasi(true)
			.optimize(OptimizeLevel.NONE)
			.build()
			.compile(LispReader.readAllFromString(source));
	}

	// The LAST body of the code section, which on the core-module path is the export
	// wrapper: the wrapper bodies are appended after every other function.
	private static byte[] lastFunctionBody(byte[] module) {
		int[] cursor = { 8 }; // past the magic + version header
		while (cursor[0] < module.length) {
			int sectionId = module[cursor[0]++] & 0xFF;
			int sectionSize = readUnsignedLeb128(module, cursor);
			if (sectionId != 10) { // not the code section
				cursor[0] += sectionSize;
				continue;
			}
			int count = readUnsignedLeb128(module, cursor);
			byte[] body = new byte[0];
			for (int i = 0; i < count; i++) {
				int size = readUnsignedLeb128(module, cursor);
				body = java.util.Arrays.copyOfRange(module, cursor[0], cursor[0] + size);
				cursor[0] += size;
			}
			return body;
		}
		throw new IllegalStateException("no code section");
	}

	// `call <funcIndex>`, as the body bytes spell it.
	private static byte[] callBytes(int funcIndex) {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		new am.ik.wasm.WasmWriter(out).write(am.ik.wasm.Instruction.CALL).writeUnsignedLeb128(funcIndex);
		return out.toByteArray();
	}

	@Test
	void anExportResolvesADegenerateFutureOnlyWhereOneCanExist() {
		// Outside asyncMode a future is the settled TYPE_P1_FUTURE, and an export whose
		// target answers one must resolve it rather than unbox it as the declared
		// scalar. _p1_future_await passes a non-future through, so the wrapper needs no
		// ref.test around the call -- but it costs a module that can never hold a
		// future, and a :void export whose value is dropped anyway, exactly nothing:
		// their wrappers unbox the target's result directly, as they always did.
		String async = "(rontolisp:async-defun probe (n) (+ n 100))";
		String plain = "(defun probe (n) (+ n 100))";
		String scalar = "(rontolisp:wasm-export 'probe :params '(:int) :returns :int)";
		String discarded = "(rontolisp:wasm-export 'probe :params '(:int))";
		byte[] resolve = callBytes(WasmLispCompiler.FUNC_P1_FUTURE_AWAIT);
		assertThat(containsBytes(lastFunctionBody(compileNoWasi(async + scalar)), resolve)).isTrue();
		assertThat(containsBytes(lastFunctionBody(compileNoWasi(plain + scalar)), resolve)).isFalse();
		assertThat(containsBytes(lastFunctionBody(compileNoWasi(async + discarded)), resolve)).isFalse();
	}

	@Test
	void nonComponentCompileRecordsNoWitText() {
		List<LispVal> program = LispReader
			.readAllFromString("(defun f (a) a) (rontolisp:wasm-export 'f :params '(:int) :returns :int)");
		WasmLispCompiler compiler = new WasmLispCompiler();
		compiler.compile(program);
		assertThat(compiler.componentWit()).isNull();
	}

}
