package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.IntFunction;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.reader.LispReader;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The type-test fold on hand-assembled modules small enough to read the rewritten body
 * back instruction by instruction, plus the program-level effect on a compiled reactor.
 * Each hand-built module is also validated and run when {@code wasm-tools} /
 * {@code wasmtime} are on the {@code PATH}, so a fold that changes an answer fails here
 * rather than in a program.
 */
class WasmRefTypeFolderTest {

	@TempDir
	Path tempDir;

	// Type 0: struct {i32} (its own rec group, as the backend declares every type);
	// type 1: (eqref) -> i32; type 2: () -> i32; type 3: struct {f64}; type 4: (eqref) ->
	// eqref; type 5: a cell, struct {eqref, eqref}; type 6: (eqref, eqref, eqref) ->
	// eqref; type 7: (eqref, i32) -> i32.
	private static final Consumer<am.ik.wasm.TypeDef> TYPES = types -> types
		.addRecGroup(rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I32))))
		.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 })
		.addRecGroup(rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.F64))))
		.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ })
		.addRecGroup(rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.writeRefType(true, Type.EQ))
			.addField(false, w -> w.writeRefType(true, Type.EQ))))
		.addFunc(new Type[] { Type.EQ, Type.EQ, Type.EQ }, new Type[] { Type.EQ })
		.addFunc(new Type[] { Type.EQ, Type.I32 }, new Type[] { Type.I32 });

	private static byte[] module(int[] funcTypes, List<byte[]> bodies, Map<String, Integer> exports) {
		return module(funcTypes, null, bodies, exports);
	}

	// With a global section when `globals` is not null.
	private static byte[] module(int[] funcTypes, @Nullable Consumer<GlobalDef> globals, List<byte[]> bodies,
			Map<String, Integer> exports) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(TYPES)
			.writeFunction(functions -> {
				for (int t : funcTypes) {
					functions.addFunction(t);
				}
			});
		if (globals != null) {
			w.writeGlobal(globals);
		}
		w.writeExport(ex -> exports.forEach((name, index) -> ex.addExport(name, ExternalKind.FUNCTION, index)))
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
			});
		return out.toByteArray();
	}

	private static byte[] body(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0); // no locals
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void local(WasmWriter w, int index) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(index);
	}

	private static void refTest(WasmWriter w, Type heapType) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(heapType);
	}

	private static void refTest(WasmWriter w, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(typeIndex);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void call(WasmWriter w, int function) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(function);
	}

	// i32.const v; ref.i31 -- an i31 argument.
	private static void i31(WasmWriter w, int value) {
		i32(w, value);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	// The decoded instruction stream of the definedIndex-th function of the module.
	private static List<Instr> code(byte[] module, int definedIndex) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		TypeSection types = WasmCodeModel
			.parseTypeSection(java.util.Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections
			.parseCodeEntries(java.util.Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(definedIndex);
		return WasmCodeModel.decode(entry, types).code();
	}

	private static List<String> mnemonics(List<Instr> code) {
		List<String> out = new ArrayList<>();
		for (Instr in : code) {
			out.add(switch (in.op) {
				case 0x0B -> "end";
				case 0x02 -> "block";
				case 0x04 -> "if";
				case 0x05 -> "else";
				case 0x0C -> "br " + in.a;
				case 0x00 -> "unreachable";
				case 0x10 -> "call " + in.a;
				case 0x20 -> "local.get " + in.a;
				case 0x23 -> "global.get " + in.a;
				case 0xD3 -> "ref.eq";
				case 0xD5 -> "br_on_null " + in.a;
				case 0xD6 -> "br_on_non_null " + in.a;
				case 0x41 -> "i32.const " + in.a;
				case 0x72 -> "i32.or";
				case 0xFB -> switch (in.sub) {
					case 0x14 -> "ref.test " + in.a;
					case 0x16 -> "ref.cast " + in.a;
					case 0x18 -> "br_on_cast " + in.a;
					case 0x19 -> "br_on_cast_fail " + in.a;
					case 0x1C -> "ref.i31";
					case 0x1D -> "i31.get_s";
					case 0x00 -> "struct.new " + in.a;
					case 0x02 -> "struct.get " + in.a + "." + in.b;
					default -> String.format("gc 0x%02X", in.sub);
				};
				default -> String.format("0x%02X", in.op);
			});
		}
		return out;
	}

	@Test
	void decidesAGuardAsOneQuestionAboutTheLocal() throws Exception {
		// f answers `x is i31 or x is struct{i32}`; its only caller hands it an i31, so
		// the two tests about local 0 combine into one question the local's set decides
		// -- the whole guard, the if and the dead arm fold to the constant.
		byte[] f = body(w -> {
			local(w, 0);
			refTest(w, Type.I31);
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.I32_OR);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 1);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("i32.const 1", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("1");
	}

	@Test
	void keepsAGuardTheSetsCannotDecideAndDropsOnlyTheDecidedHalf() throws Exception {
		// Called with an i31 AND with null, local 0 is {i31, null}: the i31 test stays a
		// question, the struct test is decided (no struct is ever made) and vanishes
		// with its `or`.
		byte[] f = body(w -> {
			local(w, 0);
			refTest(w, Type.I31);
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.I32_OR);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 1);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("local.get 0", "ref.test " + WasmCodeModel.HEAP_I31,
				"if", "i32.const 1", "else", "i32.const 0", "end", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("1");
	}

	// One eqref local, 1, then: the copy of local 0 into it, inside an `if` of its own
	// when `apart`; then `x1 is i31 ? (x0 is struct{i32} ? 9 : 1) : 0`.
	private static byte[] guardOfACopy(boolean apart) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(1);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		if (apart) {
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.IF, 0x40);
		}
		local(w, 0);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(1);
		if (apart) {
			w.write(Instruction.END);
		}
		local(w, 1);
		refTest(w, Type.I31);
		w.write(Instruction.IF, Type.I32.code());
		local(w, 0);
		refTest(w, 0);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, 9);
		w.write(Instruction.ELSE);
		i32(w, 1);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		i32(w, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	@Test
	void refinesTheLocalInsideTheArmTheGuardSelects() throws Exception {
		// Local 0 is {i31, struct{i32}}: the outer `x is i31` cannot fold, but inside its
		// then-arm x IS an i31, so the inner `x is struct{i32}` is decided there. A guard
		// of a copy, `(let ((t x)) (if (test t) .. x ..))`, says the same of the local
		// the copy was read from; a copy made in an arm that ended is not on every path
		// to the guard, and there the test of x stays. And an arm ending in a call of a
		// function that returns from nowhere never falls through: `(or x (never x))`
		// leaves x not null behind it, so the second null test goes.
		byte[] f = body(w -> {
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.IF, Type.I32.code());
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 9);
			w.write(Instruction.ELSE);
			i32(w, 1);
			w.write(Instruction.END);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
		});
		byte[] orNever = body(w -> {
			local(w, 0);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, Type.EQ.code());
			local(w, 0);
			call(w, 4);
			w.write(Instruction.ELSE);
			local(w, 0);
			w.write(Instruction.END);
			w.write(Instruction.DROP);
			local(w, 0);
			w.write(Instruction.REF_IS_NULL);
		});
		byte[] never = body(w -> w.write(Instruction.UNREACHABLE));
		byte[] g = body(w -> {
			i32(w, 0);
			for (int callee = 0; callee < 3; callee++) {
				i31(w, 5);
				call(w, callee);
				w.write(Instruction.I32_ADD);
				i32(w, 7);
				w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
				w.writeUnsignedLeb128(0);
				call(w, callee);
				w.write(Instruction.I32_ADD);
			}
			// A null no run hands over, which the sets count: the 0 is no constant
			// to the fold.
			i31(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
			w.write(Instruction.IF, 0x40);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			call(w, 3);
			w.write(Instruction.DROP);
			w.write(Instruction.END);
			i32(w, 7);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
			w.writeUnsignedLeb128(0);
			call(w, 3);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 1, 1, 1, 4, 2 },
				List.of(f, guardOfACopy(false), guardOfACopy(true), orNever, never, g), Map.of("g", 5)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("local.get 0", "ref.test " + WasmCodeModel.HEAP_I31,
				"if", "i32.const 1", "else", "i32.const 0", "end", "end");
		assertThat(mnemonics(code(folded, 1))).doesNotContain("ref.test 0").contains("i32.const 1");
		assertThat(mnemonics(code(folded, 2))).contains("ref.test 0");
		assertThat(mnemonics(code(folded, 3))).containsOnlyOnce("0xD1").endsWith("0x1A", "i32.const 0", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("3");
	}

	// Global 0: an immutable eqref initialized by `struct.new 0 (i32.const 0)` -- ONE
	// object, made once, at instantiation.
	private static void singletonGlobal(GlobalDef globals) {
		globals.add(g -> {
			g.writeRefType(true, Type.EQ);
			g.write(Mutability.CONST.code());
			struct(g, 0);
			g.write(Instruction.END);
		});
	}

	@Test
	void aGlobalTheStartFunctionAssignsIsNeverWhatItWasDeclaredWith() throws Exception {
		// A mutable global declared null and assigned a struct: a read answers either,
		// so its null test stays -- unless the caller says the start function assigns
		// it before anything reads it, and then the test is the constant.
		byte[] g = body(w -> {
			struct(w, 7);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.REF_IS_NULL);
		});
		byte[] module = module(new int[] { 2 }, globals -> globals.add(declared -> {
			declared.writeRefType(true, Type.EQ);
			declared.write(Mutability.VAR.code());
			declared.write(Instruction.REF_NULL);
			declared.writeHeapType(Type.EQ);
			declared.write(Instruction.END);
		}), List.of(g), Map.of("g", 0));

		assertThat(mnemonics(code(WasmRefTypeFolder.fold(module), 0))).contains("0xD1");
		byte[] folded = WasmRefTypeFolder.fold(module, global -> global == 0);
		assertThat(mnemonics(code(folded, 0))).doesNotContain("0xD1").endsWith("i32.const 0", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("0");
	}

	private static void identityTest(WasmWriter w) {
		local(w, 0);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.REF_EQ);
	}

	@Test
	void aClassifierCallDecidesAndRefinesAsTheTypeTestsInItsBodyWould() throws Exception {
		// k answers 3 for a struct{i32}, 5 for a struct{f64} and 0 for anything else, and
		// the caller says so. In `decided` nothing it is handed answers a 2 bit: the test
		// is a constant and the call goes with it. In `refined` a struct{i32} and an i31
		// arrive: the call stays, and behind it only the struct{i32} does. m, whether its
		// argument is a struct{i32} of the number behind it, is handed neither in
		// `asked`:
		// what makes that argument stays where it is a call, for what the call does.
		byte[] k = body(w -> {
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 3);
			w.write(Instruction.ELSE);
			local(w, 0);
			refTest(w, 3);
			i32(w, 5);
			w.write(Instruction.I32_MUL);
			w.write(Instruction.END);
		});
		Consumer<WasmWriter> test = w -> {
			local(w, 0);
			call(w, 0);
			i32(w, 2);
			w.write(Instruction.I32_AND);
			i32(w, 2);
			w.write(Instruction.I32_EQ);
		};
		byte[] decided = body(w -> {
			test.accept(w);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 1);
			w.write(Instruction.ELSE);
			i32(w, 4);
			w.write(Instruction.END);
		});
		byte[] refined = body(w -> {
			test.accept(w);
			w.write(Instruction.IF, Type.I32.code());
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
		});
		byte[] m = body(w -> numbered(w, () -> {
			local(w, 1);
			w.write(Instruction.I32_EQ);
		}));
		byte[] made = body(w -> local(w, 0));
		byte[] asked = body(w -> {
			local(w, 0);
			i32(w, 7);
			call(w, 4);
			local(w, 0);
			call(w, 5);
			i32(w, 9);
			call(w, 4);
			w.write(Instruction.I32_ADD);
		});
		byte[] g = body(w -> {
			w.write(Instruction.F64_CONST);
			w.writeF64(1.5);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
			w.writeUnsignedLeb128(3);
			call(w, 1);
			i31(w, 5);
			call(w, 1);
			w.write(Instruction.I32_MUL);
			i31(w, 9);
			call(w, 6);
			w.write(Instruction.I32_ADD);
			i32(w, 7);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
			w.writeUnsignedLeb128(0);
			call(w, 2);
			w.write(Instruction.I32_ADD);
			i31(w, 5);
			call(w, 2);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(
				module(new int[] { 1, 1, 1, 2, 7, 4, 1 }, List.of(k, decided, refined, g, m, made, asked),
						Map.of("g", 3)),
				global -> false,
				Map.of(0, new WasmRefTypeFolder.Classifier(Map.of(0, new int[] { 3 }, 3, new int[] { 5 }), 0), 4,
						new WasmRefTypeFolder.Classifier(Map.of(0, new int[] { 0, 1 }), 0)));

		assertThat(mnemonics(code(folded, 1))).containsExactly("i32.const 4", "end");
		assertThat(mnemonics(code(folded, 2))).containsExactly("local.get 0", "call 0", "i32.const 2", "0x71",
				"i32.const 2", "0x46", "if", "i32.const 1", "else", "i32.const 0", "end", "end");
		assertThat(mnemonics(code(folded, 6))).containsExactly("i32.const 0", "local.get 0", "call 5", "i32.const 9",
				"0x1A", "0x1A", "i32.const 0", "0x6A", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("17");
	}

	// Whether local 0 is a struct{i32} whose number `holds` answers of.
	private static void numbered(WasmWriter w, Runnable holds) {
		local(w, 0);
		refTest(w, 0);
		w.write(Instruction.IF, Type.I32.code());
		local(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(0);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(0);
		holds.run();
		w.write(Instruction.ELSE);
		i32(w, 0);
		w.write(Instruction.END);
	}

	@Test
	void aTestForANumberNoConstructorWritesIsFalse() throws Exception {
		// f is handed an i31, a struct{i32} of 7 and what h makes of its second argument,
		// 9. Whether that is one of 9, asked of m and in line, or of 8 to 10 is no
		// question where the caller says what h reads is 12, and nothing of the question
		// is left; whether it is one of 7 stays one. Where h is a function of which the
		// caller says nothing, or the number 9, every question stays.
		byte[] m = body(w -> numbered(w, () -> {
			local(w, 1);
			w.write(Instruction.I32_EQ);
		}));
		byte[] f = body(w -> {
			local(w, 0);
			i32(w, 9);
			call(w, 0);
			w.write(Instruction.BLOCK, Type.I32.code());
			w.write(Instruction.BLOCK, Type.EQ.code());
			local(w, 0);
			brOnCastFail(w, 0, 0);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(0);
			w.writeUnsignedLeb128(0);
			i32(w, 9);
			w.write(Instruction.I32_EQ, Instruction.BR);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.END, Instruction.DROP);
			i32(w, 0);
			w.write(Instruction.END, Instruction.I32_ADD);
			numbered(w, () -> {
				i32(w, 8);
				w.write(Instruction.I32_SUB);
				i32(w, 3);
				w.write(Instruction.I32_LT_U);
			});
			w.write(Instruction.I32_ADD);
			local(w, 0);
			i32(w, 7);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] h = body(w -> {
			local(w, 1);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
			w.writeUnsignedLeb128(0);
			call(w, 1);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 1);
			struct(w, 7);
			call(w, 1);
			w.write(Instruction.I32_ADD);
			nil(w);
			i32(w, 9);
			call(w, 2);
			i32(w, 10);
			w.write(Instruction.I32_MUL, Instruction.I32_ADD);
		});
		byte[] module = module(new int[] { 7, 1, 7, 2 }, List.of(m, f, h, g), Map.of("g", 3));
		BiFunction<Set<Integer>, Set<Integer>, byte[]> fold = (tabled, readers) -> WasmRefTypeFolder.fold(module,
				global -> false, Map.of(0, new WasmRefTypeFolder.Classifier(Map.of(0, new int[] { 0, 1 }), 0)),
				Map.of(), new WasmRefTypeFolder.Identities(0, tabled, readers, Set.of(0)));

		assertThat(mnemonics(code(fold.apply(Set.of(12), Set.of(2)), 1))).containsExactly("i32.const 0", "i32.const 0",
				"0x6A", "i32.const 0", "0x6A", "local.get 0", "i32.const 7", "call 0", "0x6A", "end");
		for (byte[] folded : List.of(fold.apply(Set.of(12), Set.of()), fold.apply(Set.of(9), Set.of(2)))) {
			assertThat(mnemonics(code(folded, 1))).isEqualTo(mnemonics(code(module, 1)));
			assertThat(validateAndInvoke(folded, "g")).isEqualTo("31");
		}
	}

	@Test
	void aSearchCallAnswersAsItsLoopWouldWhereTheCallStands() throws Exception {
		// s answers the second cell's car when the list's first car is the key, else its
		// last argument, and the caller says so. Of a null list it is its last argument,
		// call or tail call; a key of a type no car has finds nothing, so the answer is
		// that argument though the call stays; any other answers what a car holds too.
		Consumer<WasmWriter> cell = w -> {
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(5);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(5);
		};
		byte[] s = body(w -> {
			local(w, 0);
			w.write(Instruction.REF_IS_NULL, Instruction.IF);
			w.writeRefType(true, Type.EQ);
			local(w, 2);
			w.write(Instruction.ELSE);
			local(w, 0);
			cell.accept(w);
			w.writeUnsignedLeb128(0);
			local(w, 1);
			w.write(Instruction.REF_EQ, Instruction.IF);
			w.writeRefType(true, Type.EQ);
			local(w, 0);
			cell.accept(w);
			w.writeUnsignedLeb128(1);
			cell.accept(w);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.ELSE);
			local(w, 2);
			w.write(Instruction.END, Instruction.END);
		});
		// (1 2)
		Consumer<WasmWriter> list = w -> {
			i31(w, 1);
			i31(w, 2);
			nil(w);
			for (int i = 0; i < 2; i++) {
				w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
				w.writeUnsignedLeb128(5);
			}
		};
		byte[] ofNull = body(w -> {
			nil(w);
			i31(w, 1);
			struct(w, 7);
			call(w, 0);
			refTest(w, 0);
		});
		byte[] tail = body(w -> {
			nil(w);
			i31(w, 1);
			local(w, 0);
			w.write(Instruction.RETURN_CALL);
			w.writeUnsignedLeb128(0);
		});
		byte[] foreignKey = body(w -> {
			list.accept(w);
			struct(w, 1);
			struct(w, 7);
			call(w, 0);
			refTest(w, 0);
		});
		byte[] found = body(w -> {
			list.accept(w);
			i31(w, 1);
			struct(w, 7);
			call(w, 0);
			refTest(w, 0);
		});
		byte[] g = body(w -> {
			call(w, 1);
			i31(w, 5);
			call(w, 2);
			refTest(w, Type.I31);
			w.write(Instruction.I32_ADD);
			call(w, 3);
			w.write(Instruction.I32_ADD);
			i32(w, 10);
			w.write(Instruction.I32_MUL);
			call(w, 4);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(
				module(new int[] { 6, 2, 4, 2, 2, 2 }, List.of(s, ofNull, tail, foreignKey, found, g), Map.of("g", 5)),
				global -> false, Map.of(), Map.of(0, new WasmRefTypeFolder.Search(0, 1, 5, 0)));

		assertThat(mnemonics(code(folded, 1))).containsExactly("i32.const 7", "struct.new 0", "0x1A", "i32.const 1",
				"end");
		assertThat(mnemonics(code(folded, 2))).containsExactly("local.get 0", "0x0F", "end");
		assertThat(mnemonics(code(folded, 3))).contains("call 0").endsWith("0x1A", "i32.const 1", "end");
		assertThat(mnemonics(code(folded, 4))).endsWith("call 0", "ref.test 0", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("30");
	}

	@Test
	void decidesAnIdentityTestAgainstASingletonGlobal() throws Exception {
		// f asks whether its argument IS the global's object. Handed only a struct of the
		// same type made elsewhere, the answer is no -- a type test could not say that,
		// identity can; handed only the global's own value, the answer is yes.
		byte[] f = body(WasmRefTypeFolderTest::identityTest);
		byte[] g = body(w -> {
			struct(w, 7);
			call(w, 0);
		});
		byte[] folded = WasmRefTypeFolder
			.fold(module(new int[] { 1, 2 }, WasmRefTypeFolderTest::singletonGlobal, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("i32.const 0", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("0");

		byte[] h = body(w -> {
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(0);
			call(w, 0);
		});
		folded = WasmRefTypeFolder
			.fold(module(new int[] { 1, 2 }, WasmRefTypeFolderTest::singletonGlobal, List.of(f, h), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("i32.const 1", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("1");

		// An operand an if leaves goes with the test that chooses it.
		byte[] either = body(w -> {
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.IF);
			w.writeRefType(true, Type.EQ);
			struct(w, 7);
			w.write(Instruction.ELSE);
			struct(w, 5);
			w.write(Instruction.END);
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.REF_EQ);
		});
		byte[] asks = body(w -> {
			i31(w, 5);
			call(w, 0);
			struct(w, 7);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, WasmRefTypeFolderTest::singletonGlobal,
				List.of(either, asks), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("i32.const 0", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("0");
	}

	@Test
	void refinesTheLocalAnIdentityTestSelects() throws Exception {
		// f is handed the global's object and an i31: the identity test stays a question,
		// and each arm knows which of the two the local is -- the global's object is a
		// struct, so `is i31` is decided in both.
		byte[] f = body(w -> {
			identityTest(w);
			w.write(Instruction.IF, Type.I32.code());
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.ELSE);
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.END);
		});
		byte[] g = body(w -> {
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(0);
			call(w, 0);
			i31(w, 5);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder
			.fold(module(new int[] { 1, 2 }, WasmRefTypeFolderTest::singletonGlobal, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("local.get 0", "global.get 0", "ref.eq", "if",
				"i32.const 0", "else", "i32.const 1", "end", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("1");
	}

	@Test
	void aStructOfTheSingletonsTypeIsStillATestOfThatType() throws Exception {
		// The global's object is one more value of struct type 0: a type test on a local
		// that may hold it or a fresh struct of the same type is still decided.
		byte[] f = body(w -> {
			local(w, 0);
			refTest(w, 0);
		});
		byte[] g = body(w -> {
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(0);
			call(w, 0);
			struct(w, 7);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder
			.fold(module(new int[] { 1, 2 }, WasmRefTypeFolderTest::singletonGlobal, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("i32.const 1", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("2");
	}

	@Test
	void splicesAFoldedArmInWithoutItsLabelAndReindexesTheBranchesCrossingIt() throws Exception {
		// The if is decided, no branch targets it, so its arm is spliced in bare: the
		// `br 1` that used to cross the if's label to reach the block now crosses
		// nothing and becomes `br 0`.
		byte[] g = body(w -> {
			w.write(Instruction.BLOCK, Type.I32.code());
			i31(w, 5);
			refTest(w, Type.I31);
			w.write(Instruction.IF, Type.I32.code());
			i31(w, 7);
			w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(1);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
			w.write(Instruction.END);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 2 }, List.of(g), Map.of("g", 0)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("block", "i32.const 7", "ref.i31", "i31.get_s", "br 0",
				"end", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("7");
	}

	@Test
	void keepsTheLabelOfAFoldedArmSomethingBranchesTo() throws Exception {
		// Same fold, but the arm branches to the if's own label (`br 0` inside it): the
		// block wrapper has to stay so the branch keeps a target.
		byte[] g = body(w -> {
			i31(w, 5);
			refTest(w, Type.I31);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 7);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 2 }, List.of(g), Map.of("g", 0)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("block", "i32.const 7", "br 0", "end", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("7");
	}

	@Test
	void anIfBehindASplicedInArmReadsTheArmsConstant() throws Exception {
		// Each outer if is decided, so its arm is spliced in bare, and its constant is
		// then what the inner if reads: the then arm's in the first function, the else
		// arm's in the second. A merge is no such value, and the if behind it stays --
		// unless every way to its end leaves the same constant: a block's branches and
		// its last value, or both arms of an undecided if, as (and a b) does where b can
		// not hold.
		byte[] thenArm = body(w -> {
			i31(w, 5);
			refTest(w, Type.I31);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 0);
			w.write(Instruction.ELSE);
			i32(w, 1);
			w.write(Instruction.END);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 9);
			w.write(Instruction.ELSE);
			i32(w, 7);
			w.write(Instruction.END);
		});
		byte[] elseArm = body(w -> {
			i31(w, 5);
			refTest(w, 0);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 0);
			w.write(Instruction.ELSE);
			i32(w, 1);
			w.write(Instruction.END);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 7);
			w.write(Instruction.ELSE);
			i32(w, 9);
			w.write(Instruction.END);
		});
		IntFunction<byte[]> merging = branched -> body(w -> {
			w.write(Instruction.BLOCK, Type.I32.code());
			i32(w, branched);
			i31(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.DROP);
			i32(w, 1);
			w.write(Instruction.END);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 7);
			w.write(Instruction.ELSE);
			i32(w, 9);
			w.write(Instruction.END);
		});
		byte[] either = body(w -> {
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.IF, Type.I32.code());
			local(w, 0);
			refTest(w, 3);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, 9);
			w.write(Instruction.ELSE);
			i32(w, 7);
			w.write(Instruction.END);
		});
		byte[] callsEither = body(w -> {
			struct(w, 5);
			call(w, 3);
			i31(w, 5);
			call(w, 3);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 2, 2, 2, 1, 2, 2 },
				List.of(thenArm, elseArm, merging.apply(0), either, callsEither, merging.apply(1)),
				Map.of("t", 0, "e", 1, "m", 2, "b", 4, "s", 5)));

		assertThat(mnemonics(code(folded, 3))).doesNotContain("if").endsWith("i32.const 7", "end");
		assertThat(validateAndInvoke(folded, "b")).isEqualTo("14");
		assertThat(mnemonics(code(folded, 0))).doesNotContain("if").endsWith("i32.const 7", "end");
		assertThat(mnemonics(code(folded, 1))).doesNotContain("if").endsWith("i32.const 7", "end");
		assertThat(mnemonics(code(folded, 2))).contains("if", "else");
		assertThat(mnemonics(code(folded, 5))).doesNotContain("if").endsWith("i32.const 7", "end");
		assertThat(validateAndInvoke(folded, "t")).isEqualTo("7");
		assertThat(validateAndInvoke(folded, "e")).isEqualTo("7");
		assertThat(validateAndInvoke(folded, "m")).isEqualTo("7");
		assertThat(validateAndInvoke(folded, "s")).isEqualTo("7");
	}

	@Test
	void aGuardHoldsUpToTheLocalsNextAssignmentButNotAcrossALoopHoldingIt() throws Exception {
		// Local 0 is {i31, struct{i32}}. Past the `x is i31` guard the walk's read of x
		// is an i31 although x is assigned further down: the struct test goes, the way
		// nreverse's previous-cell read keeps a cdr's string out of its answer. A loop
		// opened behind the guard comes back around with the assigned value, so the same
		// test inside it stays.
		byte[] holds = body(w -> {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.LOOP, 0x40);
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(1);
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.IF, 0x40);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
			struct(w, 7);
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.END);
			i32(w, 3);
		});
		byte[] looped = body(w -> {
			w.write(Instruction.BLOCK, 0x40);
			local(w, 0);
			refTest(w, Type.I31);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.LOOP, 0x40);
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.IF, 0x40);
			i32(w, 4);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			struct(w, 7);
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.END);
			i32(w, 3);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
			i31(w, 5);
			call(w, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder
			.fold(module(new int[] { 1, 1, 2 }, List.of(holds, looped, g), Map.of("g", 2)));

		assertThat(mnemonics(code(folded, 0))).doesNotContain("ref.test 0");
		assertThat(mnemonics(code(folded, 1))).contains("ref.test 0");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("7");
	}

	@Test
	void turnsACastNoValueCanPassIntoATrap() throws Exception {
		// f casts its argument to struct{i32}, and the only value it is ever handed is
		// an i31: the cast can only fail, so it becomes the trap it always was and the
		// field read behind it goes.
		byte[] f = body(w -> {
			local(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(0);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(0);
			w.writeUnsignedLeb128(0);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("local.get 0", "unreachable", "end");
		assumeTrue(onPath("wasmtime"), "wasmtime not on PATH; skipping execution");
		Process process = wasmtime(folded, "g");
		String output = new String(process.getErrorStream().readAllBytes());
		assertThat(process.waitFor()).as("the folded module must still trap:%n%s", output).isNotZero();
	}

	@Test
	void anIfNoArmLeavesNeedsNoTrapWhereTheEndAroundTakesWhatItLeaves() throws Exception {
		// Both arms of f's if return, so its end is never reached and what follows it is
		// dead. The function's end takes the i32 the if leaves as it is: no trap goes
		// between the two ends (a trap is written where the frame around takes something
		// else: aCastBranchNoValueFailsBecomesTheCastItFallsThroughTo).
		byte[] f = body(w -> {
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.IF, Type.I32.code());
			local(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(0);
			readFieldAndReturn(w);
			w.write(Instruction.ELSE);
			i32(w, -1);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.DROP);
			i32(w, 0);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
			struct(w, 7);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("local.get 0", "ref.test 0", "if", "local.get 0",
				"ref.cast 0", "struct.get 0.0", "0x0F", "else", "i32.const -1", "0x0F", "end", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("6");
	}

	// br_on_cast_fail DEPTH eqref (ref TYPE): leaves for the label with the operand when
	// it is not a (ref TYPE), falls through with it cast otherwise.
	private static void brOnCastFail(WasmWriter w, int depth, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01); // the operand nullable, the cast not
		w.writeUnsignedLeb128(depth);
		w.writeHeapType(Type.EQ);
		w.writeHeapType(typeIndex);
	}

	// `block (result eqref) local.get 0; br_on_cast_fail 0 (ref 0); <fallThrough> end;
	// drop; i32.const -1`: the value a struct{i32} argument answers, or -1.
	private static byte[] castBranch(Consumer<WasmWriter> fallThrough) {
		return body(w -> {
			w.write(Instruction.BLOCK, Type.EQ.code());
			local(w, 0);
			brOnCastFail(w, 0, 0);
			fallThrough.accept(w);
			w.write(Instruction.END);
			w.write(Instruction.DROP);
			i32(w, -1);
		});
	}

	private static void readFieldAndReturn(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.RETURN);
	}

	private static void nil(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
	}

	private static void struct(WasmWriter w, int value) {
		i32(w, value);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(0);
	}

	@Test
	void aCastBranchNoValueFailsBecomesTheCastItFallsThroughTo() throws Exception {
		// Only a struct{i32} ever reaches f: the branch is never taken, so what is left
		// is
		// the cast its fall-through is -- and the label nothing reaches any more.
		byte[] f = castBranch(WasmRefTypeFolderTest::readFieldAndReturn);
		byte[] g = body(w -> {
			struct(w, 7);
			call(w, 0);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("block", "local.get 0", "ref.cast 0", "struct.get 0.0",
				"0x0F", "end", "unreachable", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("7");
	}

	@Test
	void aCastBranchEveryValueFailsBecomesAPlainBranch() throws Exception {
		// Only an i31 ever reaches f: the branch is always taken -- a br, and the
		// fall-through behind it is dead.
		byte[] f = castBranch(WasmRefTypeFolderTest::readFieldAndReturn);
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("block", "local.get 0", "br 0", "end", "0x1A",
				"i32.const -1", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("-1");
	}

	@Test
	void keepsACastBranchTheSetsCannotDecideAndRefinesTheLocalItFallsThroughWith() throws Exception {
		// f is handed an i31 and a struct{i32}: the branch stays. Past it the local IS a
		// struct{i32} -- the fall-through is a guard, as a br_if's is -- so the test of
		// the same local there is decided.
		byte[] f = castBranch(w -> {
			w.write(Instruction.DROP);
			local(w, 0);
			refTest(w, 0);
			w.write(Instruction.RETURN);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
			struct(w, 7);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("block", "local.get 0", "br_on_cast_fail 0", "0x1A",
				"i32.const 1", "0x0F", "end", "0x1A", "i32.const -1", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("0");
	}

	@Test
	void aNullBranchGoesTheWayTheSetsDecideAndRefinesTheLocalItAsksAbout() throws Exception {
		// block { local.get 0; br_on_null 0; drop; `is local 0 null`; return } -1, and
		// the
		// same with a br_on_non_null, whose operand rides out to a drop.
		byte[] onNull = body(w -> {
			w.write(Instruction.BLOCK, 0x40);
			local(w, 0);
			w.write(Instruction.BR_ON_NULL, 0, Instruction.DROP);
			local(w, 0);
			w.write(Instruction.REF_IS_NULL, Instruction.RETURN, Instruction.END);
			i32(w, -1);
		});
		byte[] onNonNull = body(w -> {
			w.write(Instruction.BLOCK, Type.EQ.code());
			local(w, 0);
			w.write(Instruction.BR_ON_NON_NULL, 0);
			local(w, 0);
			w.write(Instruction.REF_IS_NULL, Instruction.RETURN, Instruction.END, Instruction.DROP);
			i32(w, -1);
		});
		Consumer<WasmWriter> aNull = w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			call(w, 0);
		};
		Consumer<WasmWriter> aStruct = w -> {
			struct(w, 7);
			call(w, 0);
		};
		Consumer<WasmWriter> both = aNull.andThen(aStruct).andThen(w -> w.write(Instruction.I32_ADD));
		record Case(byte[] f, Consumer<WasmWriter> g, String answer, String left) {
		}
		for (Case c : List.of(
				new Case(onNull, both, "-1",
						"block, local.get 0, br_on_null 0, 0x1A, i32.const 0, 0x0F, end, i32.const -1, end"),
				new Case(onNull, aNull, "-1", "block, br 0, end, i32.const -1, end"),
				new Case(onNull, aStruct, "0",
						"block, local.get 0, br_on_null 0, 0x1A, i32.const 0, 0x0F, end, i32.const -1, end"),
				new Case(onNonNull, both, "0",
						"block, local.get 0, br_on_non_null 0, i32.const 1, 0x0F, end, 0x1A, i32.const -1, end"),
				new Case(onNonNull, aNull, "1", "block, i32.const 1, 0x0F, end, unreachable, end"),
				new Case(onNonNull, aStruct, "-1",
						"block, local.get 0, br_on_non_null 0, unreachable, end, 0x1A, i32.const -1, end"))) {
			byte[] folded = WasmRefTypeFolder
				.fold(module(new int[] { 1, 2 }, List.of(c.f(), body(c.g())), Map.of("g", 1)));
			assertThat(String.join(", ", mnemonics(code(folded, 0)))).isEqualTo(c.left());
			assertThat(validateAndInvoke(folded, "g")).isEqualTo(c.answer());
		}
	}

	@Test
	void reindexesACastBranchCrossingASplicedInArm() throws Exception {
		// The if is decided and spliced in bare: the cast branch that crossed its label
		// to reach the block crosses nothing now, and names the block one label closer.
		byte[] f = body(w -> {
			w.write(Instruction.BLOCK, Type.EQ.code());
			i31(w, 5);
			refTest(w, Type.I31);
			w.write(Instruction.IF, Type.I32.code());
			local(w, 0);
			brOnCastFail(w, 1, 0);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(0);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.DROP);
			i32(w, -1);
		});
		byte[] g = body(w -> {
			i31(w, 5);
			call(w, 0);
			struct(w, 7);
			call(w, 0);
			w.write(Instruction.I32_ADD);
		});
		byte[] folded = WasmRefTypeFolder.fold(module(new int[] { 1, 2 }, List.of(f, g), Map.of("g", 1)));

		assertThat(mnemonics(code(folded, 0))).containsExactly("block", "local.get 0", "br_on_cast_fail 0",
				"struct.get 0.0", "0x0F", "end", "0x1A", "i32.const -1", "end");
		assertThat(validateAndInvoke(folded, "g")).isEqualTo("6");
	}

	@Test
	void leavesAModuleWithAReferenceTypedBoundaryAlone() {
		// An exported function taking eqref is a door a host could hand any value
		// through; the licence (a closed module) does not hold, and the pass declines.
		byte[] f = body(w -> {
			local(w, 0);
			refTest(w, Type.I31);
		});
		byte[] module = module(new int[] { 1 }, List.of(f), Map.of("f", 0));

		assertThat(WasmRefTypeFolder.fold(module)).isSameAs(module);
	}

	@Test
	void theIntegerOnlyReactorLosesTheFloatAndRationalTiers() {
		// An integer-only reactor: three operators on a value that entered as an :s32 and
		// never leaves the exact tiers. Reachability alone keeps every arm of the generic
		// arithmetic (a float or ratio operand is a branch, not a call); the fold proves
		// those arms dead, and the float struct disappears from the module with them.
		String source = """
				(defun fib (n) (if (<= n 1) n (+ (fib (- n 1)) (fib (- n 2)))))
				(rontolisp:wasm-export 'fib :as "RunComputation" :params '(:s32) :returns :s32)
				""";
		List<LispVal> program = LispReader.readAllFromString(source);
		byte[] shakenOnly = WasmTreeShaker
			.shake(WasmLispCompiler.builder().noWasi(true).optimize(OptimizeLevel.NONE).build().compile(program));
		byte[] folded = WasmLispCompiler.builder().noWasi(true).optimize(OptimizeLevel.SIZE).build().compile(program);

		assertThat(folded.length).as("folded %d vs shaken-only %d", folded.length, shakenOnly.length)
			.isLessThan(shakenOnly.length * 65 / 100);
		// The float struct's rec group survives whole (a group is atomic to the shaker),
		// so the probe is the TESTS: no surviving body asks "is it a float" any more.
		assertThat(floatTests(shakenOnly)).isPositive();
		assertThat(floatTests(folded)).isZero();
		// The compiler's output is already folded: a second pass changes nothing.
		assertThat(WasmRefTypeFolder.fold(folded)).isSameAs(folded);
	}

	@Test
	void nreverseOfAListTheProgramBuiltLeavesNoGenericSequenceFunction() {
		// Its lowering dispatches over string and vector, whose arms call replace and the
		// conversions. The tests fold over a list the program builds, whether the answer
		// goes to a new variable or back into the one reversed, and whatever a cdr holds
		// elsewhere: the module is the size of the loop, not of the family.
		String tail = """
				(defvar *held* (cons "a" "dotted pair of strings"))
				(defun f (n)
				  (let ((acc '()))
				    (dotimes (i n) (push (cons i i) acc))
				    (setq acc (nreverse acc))
				    (setq *held* acc)
				    0))
				(rontolisp:wasm-export 'f :as "f" :params '(:s32) :returns :s32)
				""";
		byte[] module = WasmLispCompiler.builder()
			.noWasi(true)
			.optimize(OptimizeLevel.SIZE)
			.build()
			.compile(LispReader.readAllFromString(tail));

		assertThat(module.length).isLessThan(2048);
	}

	@Test
	void anOptionalNoCallPassesCostsNothingOnceTheMarkerTestIsDecided() {
		// A physical optional's prologue asks `(ref.eq b <the UNSUPPLIED global>)`. The
		// marker is a singleton global's object, so with every call leaving b out the
		// question is decided, b is the constant default, and `+` keeps no arm for a
		// non-fixnum -- the program is no larger than its two-required twin. Opaque, the
		// test kept the marker's type in b's set and cost 1,330 bytes against 981.
		byte[] optional = WasmLispCompiler.builder()
			.build()
			.compile(LispReader.readAllFromString("(defun f (a &optional (b 2)) (+ a b)) (print (f 1))"));
		byte[] required = WasmLispCompiler.builder()
			.build()
			.compile(LispReader.readAllFromString("(defun f (a b) (+ a b)) (print (f 1 2))"));

		assertThat(optional.length).isLessThanOrEqualTo(required.length);
	}

	// How many ref.test / ref.cast instructions across the module name a struct whose one
	// field is an f64 (the backend's TYPE_FLOAT).
	private static int floatTests(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		TypeSection types = WasmCodeModel
			.parseTypeSection(java.util.Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		int count = 0;
		for (byte[] entry : WasmSections
			.parseCodeEntries(java.util.Objects.requireNonNull(WasmSections.find(sections, 10)).payload())) {
			for (Instr in : WasmCodeModel.decode(entry, types).code()) {
				if (in.op == 0xFB && (in.sub == 0x14 || in.sub == 0x16) && in.a >= 0
						&& types.types().get((int) in.a) instanceof StructType s && s.fields().size() == 1
						&& s.fields().get(0).storage().code() == 0x7C) {
					count++;
				}
			}
		}
		return count;
	}

	// Validates the module with wasm-tools and returns what wasmtime prints for the
	// export; assumptions skip the halves whose tool is missing.
	private String validateAndInvoke(byte[] module, String export) throws Exception {
		assumeTrue(onPath("wasm-tools"), "wasm-tools not on PATH; skipping validation");
		Path file = this.tempDir.resolve("folded.wasm");
		Files.write(file, module);
		Process validate = new ProcessBuilder("wasm-tools", "validate", "-f", "gc", file.toString())
			.redirectErrorStream(true)
			.start();
		String output = new String(validate.getInputStream().readAllBytes());
		assertThat(validate.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
		assumeTrue(onPath("wasmtime"), "wasmtime not on PATH; skipping execution");
		Process run = wasmtime(module, export);
		String stdout = new String(run.getInputStream().readAllBytes());
		String stderr = new String(run.getErrorStream().readAllBytes());
		assertThat(run.waitFor()).as("wasmtime run failed:%n%s", stderr).isZero();
		return stdout.trim();
	}

	private Process wasmtime(byte[] module, String export) throws Exception {
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		// stderr stays separate: wasmtime warns there that --invoke is experimental.
		return new ProcessBuilder("wasmtime", "run", "--invoke", export, file.toString()).start();
	}

	private static boolean onPath(String command) {
		String path = System.getenv("PATH");
		if (path == null) {
			return false;
		}
		for (String dir : path.split(java.io.File.pathSeparator)) {
			if (Files.isExecutable(Path.of(dir, command))) {
				return true;
			}
		}
		return false;
	}

}
