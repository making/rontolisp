package am.ik.rontolisp.codegen.wasm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Asm;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Kind;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmRefTypeFolder;

/**
 * The array type specifiers that state no size: {@code (%array-type-p value pattern)} is
 * a call of {@code _array_kind}, which answers everything such a specifier can ask of a
 * value as one number ({@link ArrayElementTypes#KIND_ELEMENT}), and a compare. The
 * predicates it stands for -- the representation, the element type and the rank, each
 * read off the value again -- were 260 to 670 octets at every place that made the test
 * ({@code .kb/packed-integer-vectors.md}).
 *
 * <p>
 * The function answers what the module's own tests ask ({@link Asked}) and no more: a
 * representation none of the patterns accepts has no arm, so its kind is 0 like that of a
 * value that is no array. Whether the array is simple is a second function's answer,
 * {@code _simple_array_kind}, the first one's with {@link ArrayElementTypes#KIND_SIMPLE}
 * beside it: a module with no live test that asks for it has none.
 */
final class WasmArrayKind {

	private static final int BUCKETS = WasmLispCompiler.TYPE_HASH_BUCKETS;

	private static final int CELL = WasmLispCompiler.TYPE_CELL;

	private static final int CONS = WasmLispCompiler.TYPE_CONS;

	private static final int FARRAY = WasmLispCompiler.TYPE_FARRAY;

	/** The packed integer vectors' types by element type code. */
	private static final Map<Integer, Integer> PACKED = new TreeMap<>(
			Map.of(ArrayElementTypes.UNSIGNED_BYTE_8, WasmLispCompiler.TYPE_I8ARR, ArrayElementTypes.UNSIGNED_BYTE_16,
					WasmLispCompiler.TYPE_I16ARR, ArrayElementTypes.UNSIGNED_BYTE_32, WasmLispCompiler.TYPE_I32ARR));

	private static final int KIND = WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.ARRAY_KIND;

	private static final int SIMPLE_KIND = WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.SIMPLE_ARRAY_KIND;

	private static final int VECTOR_SHIFT = Integer.numberOfTrailingZeros(ArrayElementTypes.KIND_VECTOR);

	private static final int SIMPLE_SHIFT = Integer.numberOfTrailingZeros(ArrayElementTypes.KIND_SIMPLE);

	private WasmArrayKind() {
	}

	/**
	 * The patterns a module's tests ask for, one holder shared by every body compiled
	 * into it: the function is built once they are.
	 */
	static final class Asked {

		// one bit a pattern
		private long patterns;

		// whether the function is built: it answers what was asked by then
		private boolean answered;

		private void note(int pattern) {
			long bit = 1L << pattern;
			if (this.answered && (this.patterns & bit) == 0) {
				throw new IllegalStateException("_array_kind is built without the pattern " + pattern);
			}
			this.patterns |= bit;
		}

		private boolean any(java.util.function.IntPredicate test) {
			for (int pattern = 0; pattern < Long.SIZE; pattern++) {
				if ((this.patterns & 1L << pattern) != 0 && test.test(pattern)) {
					return true;
				}
			}
			return false;
		}

		/** Whether a test asks for a bit of the kind. */
		private boolean bit(int bit) {
			return any(pattern -> (pattern & bit) != 0);
		}

		/** Whether a test can accept an array of an element type. */
		private boolean element(int code) {
			return any(pattern -> (pattern & ArrayElementTypes.KIND_ELEMENT) == 0
					|| (pattern & ArrayElementTypes.KIND_ELEMENT) == code + 1);
		}

	}

	/** Compiles the test as a value: {@code t} or nil. */
	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		emitI32(cons, ctx, false);
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	/**
	 * Emits the test as an i32 that is non-0 exactly when it is true.
	 * @param cons the {@code (%array-type-p value pattern)} form, or
	 * {@code (%simple-array-p value)}, which asks one bit
	 * @param ctx the function context
	 * @param negated whether to answer the complement
	 */
	static void emitI32(LispCons cons, WasmLispCompiler.Ctx ctx, boolean negated) {
		List<LispVal> args = cons.toList();
		int stated = args.size() == 3 ? (int) ((LispInteger) args.get(2)).value() : ArrayElementTypes.KIND_SIMPLE;
		int pattern = stated & ArrayElementTypes.kindMask(stated);
		ctx.arrayKindsAsked.note(pattern);
		if ((stated & ArrayElementTypes.KIND_NO_STRING) != 0) {
			// The fold sees no more of a string than its type: this test is what tells it
			// that the function's answer for one is not to be had here.
			WasmExprCompiler.compileExpr(args.get(1), ctx);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			ctx.writer.writeHeapType(WasmLispCompiler.TYPE_STRING);
			ctx.writer.write(Instruction.IF, Type.I32.code());
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(negated ? 1 : 0);
			ctx.writer.write(Instruction.ELSE);
			emitCompare(args.get(1), pattern, ctx, negated);
			ctx.writer.write(Instruction.END);
			return;
		}
		emitCompare(args.get(1), pattern, ctx, negated);
	}

	private static void emitCompare(LispVal value, int pattern, WasmLispCompiler.Ctx ctx, boolean negated) {
		boolean simple = (pattern & ArrayElementTypes.KIND_SIMPLE) != 0;
		int mask = ArrayElementTypes.kindMask(pattern);
		WasmExprCompiler.compileExpr(value, ctx);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(simple ? SIMPLE_KIND : KIND);
		if (mask != 0 && mask != (ArrayElementTypes.KIND_ELEMENT | ArrayElementTypes.KIND_VECTOR
				| (simple ? ArrayElementTypes.KIND_SIMPLE : 0))) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(mask);
			ctx.writer.write(Instruction.I32_AND);
		}
		if (Integer.bitCount(mask) < 2) {
			// the kind itself, or its one bit
			if (negated) {
				ctx.writer.write(Instruction.I32_EQZ);
			}
			return;
		}
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(pattern);
		ctx.writer.write(negated ? Instruction.I32_NE : Instruction.I32_EQ);
	}

	/**
	 * {@code _array_kind (value) -> i32}: the kind of an array without its
	 * {@link ArrayElementTypes#KIND_SIMPLE}, 0 for any other value.
	 * @param asked what the module's tests ask
	 * @param simd whether a packed float array's data is a vblock
	 * @return the function body
	 */
	static byte[] buildBody(Asked asked, boolean simd) {
		asked.answered = true;
		boolean vector = asked.bit(ArrayElementTypes.KIND_VECTOR);
		Asm a = new Asm(1);
		if (asked.patterns == 0) {
			return a.i32(0).finish();
		}
		a.blockEq("no");
		PACKED.forEach((code, type) -> packed(a, asked, code, type));
		if (asksFloats(asked)) {
			a.get(0).refTest(FARRAY).ifVoid();
			// a single-float's kind is one below a double-float's
			a.i32(ArrayElementTypes.kindOf(ArrayElementTypes.DOUBLE_FLOAT, false, false));
			a.get(0).refCast(FARRAY).structGet(FARRAY, 1);
			if (simd) {
				a.refCast(WasmLispCompiler.TYPE_VBLOCK).structGet(WasmLispCompiler.TYPE_VBLOCK, 1);
			}
			else {
				a.refTest(WasmLispCompiler.TYPE_F32ARR);
			}
			a.op(Instruction.I32_SUB);
			if (vector) {
				a.get(0).refCast(FARRAY).structGet(FARRAY, 0).refCast(BUCKETS);
				rankOne(a).op(Instruction.I32_OR);
			}
			a.ret().end();
		}
		if (asked.element(ArrayElementTypes.CHARACTER)) {
			WasmStringpCompiler.emitImmutableStringpI32(a.w, 0);
			a.ifVoid().i32(ArrayElementTypes.kindOf(ArrayElementTypes.CHARACTER, true, false)).ret().end();
		}
		int header = a.local(Kind.CONS);
		int rest = a.local(Kind.CONS);
		int data = a.local(Kind.EQ);
		// (dims . ((fill-pointer . (adjustable . marker)) . data)) in a cell; the dims
		// tell an array from a hash table
		a.get(0).brOnCastFail("no", CELL).structGet(CELL, 0).brOnCastFail("no", CONS).tee(header);
		a.structGet(CONS, 0).brOnCastFail("no", BUCKETS);
		if (vector) {
			rankOne(a);
		}
		else {
			a.op(Instruction.DROP);
		}
		a.get(header).structGet(CONS, 1).refCast(CONS).tee(rest).structGet(CONS, 1).tee(data).refTest(BUCKETS);
		a.ifI32();
		int marker = a.local(Kind.I32);
		a.get(rest).structGet(CONS, 0).refCast(CONS).structGet(CONS, 1).refCast(CONS).structGet(CONS, 1).unI31();
		// the character vector's marker is 1, every other element type's its code + 1
		a.tee(marker).get(marker).i32(2).op(Instruction.I32_LT_S).op(Instruction.I32_ADD);
		a.elseArm();
		// a view's elements are its target's
		a.get(data).call(KIND);
		a.i32(ArrayElementTypes.KIND_ELEMENT).op(Instruction.I32_AND);
		a.end();
		if (vector) {
			a.op(Instruction.I32_OR);
		}
		a.ret();
		a.end();
		return a.op(Instruction.DROP).i32(0).finish();
	}

	/**
	 * {@code _simple_array_kind (value) -> i32}: the kind of an array, whole.
	 * @param javaClasses whether an array's flag can be the class of a Java array, a cons
	 * ({@link WasmArrayCompiler#compileArrayJavaClass}), which is none
	 * @return the function body
	 */
	static byte[] buildSimpleBody(boolean javaClasses) {
		Asm a = new Asm(1);
		int kind = a.local(Kind.I32);
		int meta = a.local(Kind.CONS);
		a.get(0).call(KIND).tee(kind).ifI32();
		// only an array in a cell can be other than simple, its meta says how
		a.get(0).refTest(CELL).ifI32();
		a.get(0).refCast(CELL).structGet(CELL, 0).refCast(CONS).structGet(CONS, 1).refCast(CONS);
		a.tee(meta).structGet(CONS, 1).refTest(BUCKETS);
		// the string a string in string form holds is its own, as storage is
		// (WasmArrayRuntimeBuilder.emitNewStringFormCell)
		a.get(meta).structGet(CONS, 1).refTest(WasmLispCompiler.TYPE_STRING).op(Instruction.I32_OR);
		a.get(meta).structGet(CONS, 0).refCast(CONS).tee(meta).structGet(CONS, 0).isNull().op(Instruction.I32_AND);
		a.get(meta).structGet(CONS, 1).refCast(CONS).structGet(CONS, 0);
		if (javaClasses) {
			int flag = a.local(Kind.EQ);
			a.tee(flag).isNull().get(flag).refTest(CONS).op(Instruction.I32_OR);
		}
		else {
			a.isNull();
		}
		a.op(Instruction.I32_AND);
		a.elseArm().i32(1).end();
		a.i32(SIMPLE_SHIFT).op(Instruction.I32_SHL).get(kind).op(Instruction.I32_OR);
		return a.elseArm().i32(0).end().finish();
	}

	/**
	 * What the two functions answer by their argument's representation, for the type-test
	 * fold: a call whose argument can be no array is 0, and one whose argument can only
	 * be a packed vector is that vector's kind, as the predicates' own type tests decided
	 * where they stood ({@code .kb/wasm-ref-type-fold.md}). The answers of the bodies
	 * built of the same questions.
	 * @param asked what the module's tests ask
	 * @param importShift what the functions' indices are moved by
	 * @return the claims by function index
	 */
	static Map<Integer, WasmRefTypeFolder.Classifier> classifiers(Asked asked, int importShift) {
		return Map.of(KIND + importShift, classifier(asked, false), SIMPLE_KIND + importShift, classifier(asked, true));
	}

	private static WasmRefTypeFolder.Classifier classifier(Asked asked, boolean simple) {
		boolean vector = asked.bit(ArrayElementTypes.KIND_VECTOR);
		Map<Integer, int[]> byType = new HashMap<>();
		PACKED.forEach((code, type) -> {
			if (asked.element(code)) {
				byType.put(type, new int[] { ArrayElementTypes.kindOf(code, true, simple) });
			}
		});
		if (asksFloats(asked)) {
			byType.put(FARRAY,
					IntStream.of(ArrayElementTypes.SINGLE_FLOAT, ArrayElementTypes.DOUBLE_FLOAT)
						.flatMap(code -> IntStream.of(ArrayElementTypes.kindOf(code, false, simple),
								ArrayElementTypes.kindOf(code, vector, simple)))
						.distinct()
						.toArray());
		}
		if (asked.element(ArrayElementTypes.CHARACTER)) {
			// a symbol's name is the struct a string is
			byType.put(WasmLispCompiler.TYPE_STRING,
					new int[] { 0, ArrayElementTypes.kindOf(ArrayElementTypes.CHARACTER, true, simple) });
		}
		byType.put(CELL, new int[0]);
		return new WasmRefTypeFolder.Classifier(byType, 0);
	}

	private static boolean asksFloats(Asked asked) {
		return asked.element(ArrayElementTypes.SINGLE_FLOAT) || asked.element(ArrayElementTypes.DOUBLE_FLOAT);
	}

	// A packed integer vector: a simple vector of its element type.
	private static void packed(Asm a, Asked asked, int code, int type) {
		if (asked.element(code)) {
			a.get(0).refTest(type).ifVoid().i32(ArrayElementTypes.kindOf(code, true, false)).ret().end();
		}
	}

	// The KIND_VECTOR bit of the dims array on the stack.
	private static Asm rankOne(Asm a) {
		return a.arrayLen().i32(1).op(Instruction.I32_EQ).i32(VECTOR_SHIFT).op(Instruction.I32_SHL);
	}

}
