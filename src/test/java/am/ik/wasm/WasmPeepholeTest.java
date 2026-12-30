package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The adjacent-instruction peepholes, one shape per test on a hand-assembled body: what
 * each rule rewrites, that a rewrite the rule enables is taken in the same pass, and the
 * two things that must stop a rule -- a block boundary between the pair, and a loop tail
 * whose {@code unreachable} the type checker or the program still needs.
 */
class WasmPeepholeTest {

	// Type 0: (i32) -> i32; type 1: () -> (); type 2: () -> i32; type 3: () -> eqref;
	// type 4: a struct of two i32; type 5: an array of them.
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] {})
		.addFunc(new Type[] {}, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.EQ })
		.addRecGroup(rec -> rec
			.addSubFinalStruct(
					fields -> fields.addField(false, w -> w.write(Type.I32)).addField(false, w -> w.write(Type.I32)))
			.addSubFinalArray(w -> {
				w.write(Type.I32);
				w.write(0);
			}));

	private static byte[] module(int[] funcTypes, List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(TYPES).writeFunction(functions -> {
			for (int t : funcTypes) {
				functions.addFunction(t);
			}
		}).writeCode(code -> {
			for (byte[] body : bodies) {
				code.addFunction(body);
			}
		});
		return out.toByteArray();
	}

	private static byte[] body(int i32Locals, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (i32Locals == 0) {
			w.write(0);
		}
		else {
			w.write(1);
			w.write(i32Locals);
			w.write(Type.I32);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void local(WasmWriter w, int opcode, int index) {
		w.write(opcode);
		w.writeUnsignedLeb128(index);
	}

	/** The defined function's instruction stream, as {@code "name immediate"} rows. */
	private static List<String> code(byte[] module, int definedIndex) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(java.util.Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections
			.parseCodeEntries(java.util.Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(definedIndex);
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			out.add(switch (in.op) {
				case Instruction.UNREACHABLE -> "unreachable";
				case Instruction.BLOCK -> "block";
				case Instruction.LOOP -> "loop";
				case Instruction.END -> "end";
				case Instruction.BR -> "br " + in.a;
				case Instruction.DROP -> "drop";
				case Instruction.GET_LOCAL -> "local.get " + in.a;
				case Instruction.SET_LOCAL -> "local.set " + in.a;
				case Instruction.TEE_LOCAL -> "local.tee " + in.a;
				case Instruction.I32_CONST -> "i32.const";
				case Instruction.I32_ADD -> "i32.add";
				case Instruction.I32_AND -> "i32.and";
				case Instruction.I32_EQZ -> "i32.eqz";
				case Instruction.IF -> "if";
				case Instruction.ELSE -> "else";
				case Instruction.BR_IF -> "br_if " + in.a;
				case Instruction.CALL -> "call " + in.a;
				case Instruction.REF_NULL -> "ref.null";
				case Instruction.REF_IS_NULL -> "ref.is_null";
				default -> String.format("0x%02X", in.op);
			});
		}
		return out;
	}

	@Test
	void foldsAStoreAndTheMatchingLoadIntoATee() {
		// The two-value shape too: `set b; set a; get a; get b` is this rule's pair with
		// one instruction on either side of it.
		byte[] one = body(1, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.SET_LOCAL, 1);
			local(w, Instruction.GET_LOCAL, 1);
		});
		byte[] two = body(2, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.SET_LOCAL, 2);
			local(w, Instruction.SET_LOCAL, 1);
			local(w, Instruction.GET_LOCAL, 1);
			local(w, Instruction.GET_LOCAL, 2);
			w.write(Instruction.I32_ADD);
		});
		byte[] rewritten = WasmPeephole.rewrite(module(new int[] { 0, 0 }, List.of(one, two)));

		assertThat(code(rewritten, 0)).containsExactly("local.get 0", "local.tee 1", "end");
		assertThat(code(rewritten, 1)).containsExactly("local.get 0", "local.get 0", "local.set 2", "local.tee 1",
				"local.get 2", "i32.add", "end");
	}

	@Test
	void foldsATeeThatIsDroppedBackIntoAStore() {
		// Both the tee that was written as one and the tee the rule above has just made:
		// a statement-position assignment comes back as the plain store it started as.
		byte[] written = body(2, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.TEE_LOCAL, 1);
			w.write(Instruction.DROP);
		});
		byte[] made = body(2, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.SET_LOCAL, 1);
			local(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.DROP);
		});
		byte[] rewritten = WasmPeephole.rewrite(module(new int[] { 1, 1 }, List.of(written, made)));

		assertThat(code(rewritten, 0)).containsExactly("local.get 0", "local.set 1", "end");
		assertThat(code(rewritten, 1)).containsExactly("local.get 0", "local.set 1", "end");
	}

	@Test
	void deletesAPureValueThatIsOnlyDropped() {
		// And keeps going: with the constant and its drop gone, the store and the load
		// around them are adjacent, so the tee rule sees them.
		byte[] entry = body(1, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.SET_LOCAL, 1);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(7);
			w.write(Instruction.DROP);
			local(w, Instruction.GET_LOCAL, 1);
		});
		// An object made only to be dropped is as many drops as it took values, the pure
		// ones among them going with theirs, up to the bytes that made it.
		byte[] objects = body(1, w -> {
			local(w, Instruction.CALL, 1);
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW, 4);
			w.write(Instruction.DROP);
			for (int i = 0; i < 9; i++) {
				local(w, Instruction.GET_LOCAL, 0);
			}
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED, 5, 9);
			w.write(Instruction.DROP);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW_DEFAULT, 4);
			w.write(Instruction.DROP);
		});
		byte[] many = body(0, w -> {
			for (int i = 0; i < 6; i++) {
				local(w, Instruction.CALL, 1);
			}
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED, 5, 6);
			w.write(Instruction.DROP);
		});
		byte[] called = body(1, w -> {
			local(w, Instruction.CALL, 1);
			local(w, Instruction.CALL, 1);
			w.write(Instruction.I32_ADD);
		});
		byte[] rewritten = WasmPeephole
			.rewrite(module(new int[] { 0, 2, 1, 1 }, List.of(entry, called, objects, many)));

		assertThat(code(rewritten, 0)).containsExactly("local.get 0", "local.tee 1", "end");
		assertThat(code(rewritten, 2)).containsExactly("call 1", "drop", "end");
		assertThat(code(rewritten, 3)).as("six values that are not pure stay an array")
			.containsExactly("call 1", "call 1", "call 1", "call 1", "call 1", "call 1", "0xFB", "drop", "end");
	}

	@Test
	void foldsALiteralBoxedForAParameterThatUnboxesIt() {
		// A cast of an i31 just boxed needs no check, a constant the box holds comes back
		// out as itself, and a call the caller vouches for is only there for its value --
		// one that takes an argument too, whose push then goes with it; a call nobody
		// vouches for, of a body more than one pure value, stays. A constant past 31 bits
		// is what the unboxing changes, so it stays.
		byte[] literal = body(0, w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(7);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(Type.I31);
			w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		});
		byte[] wide = body(0, w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1 << 30);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		});
		byte[] vouched = body(0, w -> {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(3);
			w.write(Instruction.DROP);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(4);
			w.write(Instruction.DROP);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(9);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(5);
			w.write(Instruction.DROP);
		});
		byte[] value = body(0, w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		});
		byte[] boxed = body(0, w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(7);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		});
		byte[] made = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_EQZ);
		});
		byte[] rewritten = WasmPeephole.rewrite(
				module(new int[] { 2, 2, 1, 3, 3, 0 }, List.of(literal, wide, vouched, value, boxed, made)),
				f -> f == 3 || f == 5);

		assertThat(code(rewritten, 0)).containsExactly("i32.const", "end");
		assertThat(code(rewritten, 1)).containsExactly("i32.const", "0xFB", "0xFB", "end");
		assertThat(code(rewritten, 2)).containsExactly("call 4", "drop", "end");
	}

	@Test
	void keepsAPairThatABlockBoundarySeparates() {
		// The load starts a block body, so it is not the store's consumer -- and the
		// store's own value has to stay on the stack for nobody.
		byte[] entry = body(2, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			local(w, Instruction.SET_LOCAL, 1);
			w.write(Instruction.BLOCK);
			w.write(0x40);
			local(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.DROP);
			w.write(Instruction.END);
		});
		byte[] module = module(new int[] { 1 }, List.of(entry));

		// The `local.get 1; drop` inside the block still goes: that pair IS adjacent.
		assertThat(code(WasmPeephole.rewrite(module), 0)).containsExactly("local.get 0", "local.set 1", "block", "end",
				"end");
	}

	// `if (result eqref) call tSym else ref.null eq end`: an i32 boxed into a language's
	// true object (tSym, a pure non-null producer) or its nil.
	private static void boxedTruth(WasmWriter w, int tSym) {
		boxedTruth(w, tSym, true);
	}

	// The same with the arms where the caller says: the box of an i32 or of its
	// complement.
	private static void boxedTruth(WasmWriter w, int tSym, boolean trueFirst) {
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		for (int arm = 0; arm < 2; arm++) {
			if (arm == 1) {
				w.write(Instruction.ELSE);
			}
			if (trueFirst == (arm == 0)) {
				w.write(Instruction.CALL);
				w.writeUnsignedLeb128(tSym);
			}
			else {
				w.write(Instruction.REF_NULL);
				w.writeHeapType(Type.EQ);
			}
		}
		w.write(Instruction.END);
	}

	@Test
	void foldsABoxedTruthThatIsOnlyTestedForNullIntoTheTestOfItsCondition() {
		// The box is null exactly when the condition was 0, so `ref.is_null` of the box
		// is `i32.eqz` of the condition -- but only when the caller vouches for the
		// call: without that, the call may be what the program is there for. With its
		// arms the other way round it is null exactly when the condition was not: the
		// condition itself where that is 0 or 1, else its two negations.
		byte[] tested = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			boxedTruth(w, 3);
			w.write(Instruction.REF_IS_NULL);
		});
		byte[] complement = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			boxedTruth(w, 3, false);
			w.write(Instruction.REF_IS_NULL);
		});
		byte[] complementOfATruth = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_EQZ);
			boxedTruth(w, 3, false);
			w.write(Instruction.REF_IS_NULL);
		});
		byte[] tSym = body(0, w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		});
		byte[] module = module(new int[] { 0, 0, 0, 3 }, List.of(tested, complement, complementOfATruth, tSym));
		byte[] rewritten = WasmPeephole.rewrite(module, f -> f == 3);

		assertThat(code(rewritten, 0)).containsExactly("local.get 0", "i32.eqz", "end");
		assertThat(code(rewritten, 1)).containsExactly("local.get 0", "i32.eqz", "i32.eqz", "end");
		assertThat(code(rewritten, 2)).containsExactly("local.get 0", "i32.eqz", "end");
		assertThat(WasmPeephole.rewrite(module)).isSameAs(module);
	}

	@Test
	void foldsACallOfAFunctionWhoseWholeBodyIsAConstantOrAPureValue() {
		// The call only consumes its argument: it becomes a drop and the constant, and
		// the drop takes the argument's pure push with it. A call of a body that is one
		// pure value, dropped, goes the same way. A callee with anything else in its body
		// -- here one more instruction -- is a real call and stays.
		byte[] caller = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(1);
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(2);
			w.write(Instruction.I32_ADD);
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(3);
			w.write(Instruction.DROP);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(4);
			w.write(Instruction.DROP);
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(2);
			w.write(Instruction.DROP);
		});
		byte[] constant = body(0, w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(300);
		});
		byte[] computed = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_EQZ);
		});
		byte[] parameter = body(0, w -> local(w, Instruction.GET_LOCAL, 0));
		byte[] nil = body(0, w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		});
		byte[] rewritten = WasmPeephole
			.rewrite(module(new int[] { 0, 0, 0, 0, 3 }, List.of(caller, constant, computed, parameter, nil)));

		assertThat(code(rewritten, 0)).containsExactly("i32.const", "local.get 0", "call 2", "i32.add", "local.get 0",
				"call 2", "drop", "end");
	}

	@Test
	void foldsAnIfWhoseArmsPushTheSameConstant() {
		// The condition decides nothing, so it is dropped -- and a test that cannot trap
		// goes with its drop, and the operand's push with that. Two different constants
		// are a real choice and stay.
		byte[] same = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF);
			w.write(Type.I32);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.ELSE);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.END);
		});
		byte[] different = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(Type.I32);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.ELSE);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.END);
		});
		// Two i64 constants are never taken for the same: the decoder does not keep their
		// immediates, so the rule cannot compare them.
		byte[] wide = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(Type.I64);
			w.write(Instruction.I64_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.ELSE);
			w.write(Instruction.I64_CONST);
			w.writeSignedLeb128(2);
			w.write(Instruction.END);
			w.write(Instruction.I32_WRAP_I64);
		});
		byte[] module = module(new int[] { 0, 0, 0 }, List.of(same, different, wide));
		byte[] rewritten = WasmPeephole.rewrite(module);

		assertThat(code(rewritten, 0)).containsExactly("i32.const", "end");
		assertThat(code(rewritten, 1)).containsExactly("local.get 0", "if", "i32.const", "else", "i32.const", "end",
				"end");
		assertThat(code(rewritten, 2)).isEqualTo(code(module, 2));
	}

	@Test
	void deletesADoubleNegationOnlyABranchConsumes() {
		// An `if`/`br_if` asks whether the operand is zero, which two negations leave
		// as it was; an `i32.and` would see the value itself, so that pair stays -- but
		// for behind a test, whose 0 or 1 they leave as it was too. The third body is
		// the chain a re-tested box leaves in front of its consumer's own negation: the
		// first rule makes the pair, this one takes it, in one pass.
		byte[] branched = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF);
			w.write(Type.I32);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.ELSE);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.END);
		});
		byte[] valued = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.I32_AND);
		});
		byte[] tested = body(0, w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.I32_AND);
		});
		byte[] chained = body(0, w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			local(w, Instruction.GET_LOCAL, 0);
			boxedTruth(w, 3);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
		});
		byte[] tSym = body(0, w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		});
		byte[] rewritten = WasmPeephole.rewrite(
				module(new int[] { 0, 0, 0, 3, 0 }, List.of(branched, valued, chained, tSym, tested)), f -> f == 3);

		assertThat(code(rewritten, 0)).containsExactly("local.get 0", "if", "i32.const", "else", "i32.const", "end",
				"end");
		assertThat(code(rewritten, 1)).containsExactly("local.get 0", "i32.eqz", "i32.eqz", "i32.const", "i32.and",
				"end");
		assertThat(code(rewritten, 2)).containsExactly("block", "local.get 0", "br_if 0", "end", "i32.const", "end");
		assertThat(code(rewritten, 4)).containsExactly("ref.null", "ref.is_null", "i32.const", "i32.and", "end");
	}

	@Test
	void foldsTheTestsOfAFinishedModuleOnly() {
		// A negated comparison is the opposite one, one with zero a negation, or nothing
		// in front of a branch, and a constant widened a wide constant -- unsigned, one
		// that is not negative -- or narrowed the narrow one of its low bits, and what is
		// widened to be narrowed itself. A comparison of doubles, which a NaN answers no
		// either way, keeps its negation. The passes in front look for these shapes, so
		// the other entry point leaves them.
		byte[] negated = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(5);
			w.write(Instruction.I32_LT_S);
			w.write(Instruction.I32_EQZ);
		});
		byte[] withZero = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.I32_NE);
			w.write(Instruction.IF);
			w.write(Type.I32);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.ELSE);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(2);
			w.write(Instruction.END);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.I32_GT_U);
			w.write(Instruction.IF, 0x40);
			w.write(Instruction.END);
			local(w, Instruction.GET_LOCAL, 0);
		});
		byte[] widened = body(0, w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(-300);
			w.write(Instruction.I64_EXTEND_S_I32);
			w.write(Instruction.I64_EXTEND32_S);
			w.write(Instruction.I32_WRAP_I64);
		});
		byte[] unsigned = body(0, w -> {
			for (int k : new int[] { 300, -300 }) {
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I64_EXTEND_U_I32);
				w.write(Instruction.I64_EXTEND32_S);
				w.write(Instruction.I32_WRAP_I64);
			}
			w.write(Instruction.I32_ADD);
		});
		byte[] narrowed = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I64_EXTEND_U_I32);
			w.write(Instruction.I32_WRAP_I64);
			for (long k : new long[] { 0xFFFF_FFFFL, 1L << 40 | 5, Long.MIN_VALUE, -70 }) {
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I32_WRAP_I64);
				w.write(Instruction.I32_ADD);
			}
		});
		byte[] narrow = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			for (int k : new int[] { -1, 5, 0, -70 }) {
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I32_ADD);
			}
		});
		byte[] doubles = body(0, w -> {
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.F64_CONVERT_S_I32);
			local(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.F64_CONVERT_S_I32);
			w.write(Instruction.F64_LT);
			w.write(Instruction.I32_EQZ);
		});
		// An instruction the code model does not have: the body stays as it is.
		byte[] outside = body(0, w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(4);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DATA, 0, 0);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		});
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 0, 0 },
				List.of(negated, withZero, widened, doubles, outside, unsigned, narrowed));
		byte[] finished = WasmPeephole.finish(module);

		assertThat(code(finished, 0)).containsExactly("local.get 0", "i32.const", "0x4E", "end");
		assertThat(code(finished, 1)).containsExactly("local.get 0", "i32.eqz", "if", "i32.const", "else", "i32.const",
				"end", "if", "end", "local.get 0", "end");
		assertThat(code(finished, 2)).containsExactly("0x42", "0xC4", "0xA7", "end");
		assertThat(code(finished, 3)).hasSize(7);
		assertThat(code(finished, 5)).containsExactly("0x42", "0xC4", "0xA7", "i32.const", "0xAD", "0xC4", "0xA7",
				"i32.add", "end");
		List<byte[]> bodies = WasmSections.parseCodeEntries(
				java.util.Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(finished), 10))
					.payload());
		assertThat(bodies.get(4)).isEqualTo(outside);
		assertThat(bodies.get(6)).isEqualTo(narrow);
		assertThat(WasmPeephole.rewrite(module)).isSameAs(module);
	}

	@Test
	void deletesTheTrapAfterALoopThatNeverEnds() {
		// `block; loop; br 0; end; unreachable; end`: the loop's last instruction is the
		// branch back, so nothing falls out of it and nothing reaches the trap; the
		// enclosing block leaves nothing, so the type checker does not need it either.
		byte[] entry = body(0, w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.LOOP);
			w.write(0x40);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
		});
		byte[] rewritten = WasmPeephole.rewrite(module(new int[] { 1 }, List.of(entry)));

		assertThat(code(rewritten, 0)).containsExactly("block", "loop", "br 0", "end", "end", "end");
	}

	@Test
	void keepsATrapTheBlockStructureStillNeeds() {
		// A plain block instead of a loop: `br 0` LEAVES it, so the trap is reachable
		// and deleting it would let the program run on.
		byte[] escapable = body(0, w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
		});
		// A loop that is not the whole of the enclosing block: a value of the enclosing
		// block's own is on the stack, and only the trap makes the `end` below accept it.
		byte[] loaded = body(0, w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.LOOP);
			w.write(0x40);
			w.write(Instruction.BR);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
		});
		byte[] module = module(new int[] { 1, 1 }, List.of(escapable, loaded));

		assertThat(WasmPeephole.rewrite(module)).isSameAs(module);
	}

}
