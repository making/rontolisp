package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Asm;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Kind;
import am.ik.rontolisp.compiler.OperandTypes;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * The GENERAL-array arm of every element access, and the dimension parse every ALLOCATION
 * shares -- both emitted once per module instead of at each site.
 *
 * <p>
 * A general array is a cell whose field 0 is the header cons
 * {@code (dims . (meta . data))}. When {@code data} is itself a cell the array is a
 * DISPLACED VIEW: the read has to add that view's offset (the cddr of its meta) to the
 * index and continue at the target's header, repeatedly, until a header whose data slot
 * is the buckets array is reached. That walk is a loop of about forty-five instructions,
 * and it used to be spelled at every {@code aref} / {@code row-major-aref} /
 * {@code %aset} / {@code %row-major-aset} -- together with the two never-released temps
 * it needs. Here it is two functions:
 *
 * <ul>
 * <li>{@code _arr_get (header, flat) -> value} ({@link WasmLispCompiler#FUNC_ARR_GET},
 * reusing {@code TYPE_BIG_SHIFT}),</li>
 * <li>{@code _arr_set (header, flat, value) -> value}
 * ({@link WasmLispCompiler#FUNC_ARR_SET}, {@code TYPE_ARR_SET}) -- answering the value it
 * stored, which is what the accessors leave on the stack.</li>
 * </ul>
 *
 * <p>
 * The packed float and packed integer arms deliberately stay inline at the site: the
 * integer one is the fused raw-{@code i64} store (`.kb/packed-integer-vectors.md`), which
 * a call would give up. Same lesson as {@code .kb/wasm-shared-coercion.md} -- when a
 * per-site expansion grows past a few hundred bytes, it becomes a callee.
 *
 * <p>
 * The allocation half is three more, shared by every {@code make-array} shape -- general,
 * general with {@code :fill-pointer}/{@code :adjustable}, packed float, packed integer
 * and the {@code :displaced-to} view:
 *
 * <ul>
 * <li>{@code _arr_dims (dims) -> buckets} ({@link WasmLispCompiler#FUNC_ARR_DIMS}) -- the
 * dimension argument as a buckets array of i31 sizes,</li>
 * <li>{@code _arr_total (buckets) -> i31} ({@link WasmLispCompiler#FUNC_ARR_TOTAL}) --
 * the product of that array, which is both the allocation size and the bound a displaced
 * view is checked against,</li>
 * <li>{@code _arr_fp (fp, buckets) -> i31 | null} ({@link WasmLispCompiler#FUNC_ARR_FP})
 * -- the {@code :fill-pointer} argument resolved against the shape.</li>
 * </ul>
 *
 * <p>
 * All three reuse existing callable signatures, so no type index moves. The rank-1
 * integer shorthand is NOT here: it is three instructions and the shape nearly every
 * allocation writes, so {@code WasmArrayCompiler.emitParseDims} keeps it inline and only
 * the list arm calls (`.kb/array-literals.md` has the per-site bytes and the timings).
 */
final class WasmArrayRuntimeBuilder {

	/**
	 * The rank byte of an EH-mode {@code _arr_check_rank} call that reads every rank
	 * alike: the check is then that the value is an array at all
	 * ({@link #buildArrCheckRankBody(int)}).
	 */
	static final int ANY_RANK = 0xFF;

	private WasmArrayRuntimeBuilder() {
	}

	/**
	 * Builds {@code _idx_bound (array, subscript) -> subscript}
	 * ({@link WasmLispCompiler#FUNC_IDX_BOUND}): the subscript checked against the
	 * array's TOTAL size through {@code _idx_in} -- the product of a packed float or a
	 * general array's dims, a packed integer vector's length -- and answered unchanged.
	 * The total is the bound of every flat access: a rank-1 subscript's (its one
	 * dimension) and a row-major index's. A string passes unchecked, and the operator
	 * register the caller set is cleared on every path that does not reach
	 * {@code _idx_in}, which clears it itself.
	 * @param operatorGlobal the operator register, or -1 when the module has none to
	 * clear
	 * @return the function body (signature {@code ((ref null eq), (ref null eq)) ->
	 * (ref null eq)}, the binary callable)
	 */
	static byte[] buildIndexBoundBody(int operatorGlobal) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0); // no locals: the array and the subscript
		w.write(Instruction.BLOCK, 0x40);
		// packed float: the product of its dims (field 0)
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		w.writeUnsignedLeb128(0);
		emitTotalAndCheck(w);
		w.write(Instruction.END);
		// packed integer vector: its length
		WasmArrayCompiler.testIntVector(w, 0);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(1);
		WasmArrayCompiler.emitPackedIntLen(w, 0);
		call(w, WasmLispCompiler.FUNC_IDX_IN);
		w.write(Instruction.DROP);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// general: the product of the header's dims (its car)
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0);
		emitTotalAndCheck(w);
		w.write(Instruction.END);
		// immutable string: its character count
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		call(w, WasmLispCompiler.FUNC_STR_CHAR_COUNT);
		call(w, WasmLispCompiler.FUNC_IDX_IN);
		w.write(Instruction.DROP);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// anything else (no string at all): passes unchecked
		if (operatorGlobal >= 0) {
			i32(w, 0);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(operatorGlobal);
		}
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * Builds {@code _idx_ref (array, subscript, given) -> subscript}
	 * ({@link WasmLispCompiler#FUNC_IDX_REF}): an element READ's whole check in one call,
	 * EH mode only, in the interpreter's order -- the check {@code _idx_chk} makes (a
	 * subscript that is no integer is the operator's {@code INTEGER} type-error, through
	 * {@code _int_val}), then the array and its rank ({@code _arr_check_rank} over
	 * {@code given}, unless its rank byte is {@link #ANY_RANK}: a store or a pinned-kind
	 * read checked them at the site), then the flat bound {@link #buildIndexBoundBody}
	 * checks (the array's total size by representation; a string passes). {@code given}
	 * is {@code _arr_check_rank}'s, the operator id above the rank byte, as an i31; the
	 * id becomes the register value the landings read, and a subscript that passes clears
	 * it. A rank-1 read site calls this INSTEAD of {@code _idx_chk} and
	 * {@code _arr_check_rank}, so its hot path pays the two calls it paid when the rank
	 * came first.
	 * @param operatorGlobal the operator register (EH mode with the landing's index arm),
	 * or -1, when the body is a bare trap no site calls
	 * @return the function body (signature
	 * {@code ((ref null eq), (ref null eq), (ref null
	 * eq)) -> (ref null eq)}, the ternary callable)
	 */
	static byte[] buildIndexRefBody(int operatorGlobal) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (operatorGlobal < 0) {
			w.write(0);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
			return out.toByteArray();
		}
		int arr = 0, idx = 1, op = 2, bound = 3;
		// locals: the bound (i32), the dims buckets being totalled
		w.writeUnsignedLeb128(2);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ);
		// the register: the operator both landings name
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(op);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		i32(w, 8);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(operatorGlobal);
		// the subscript's type first: a non-fixnum that is no wide integer lands
		// INTEGER (a wide one is out of range below)
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitNotWideIntegerLands(w, idx);
		w.write(Instruction.END);
		// then the array and its rank, unless the site checked them
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(op);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		i32(w, ANY_RANK);
		w.write(Instruction.I32_AND);
		i32(w, ANY_RANK);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(op);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		call(w, WasmLispCompiler.FUNC_ARR_CHECK_RANK);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		// the bound, by representation; anything else passes with the register cleared
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		w.writeUnsignedLeb128(0);
		emitDimsTotal(w);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(bound);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		WasmArrayCompiler.testIntVector(w, arr);
		w.write(Instruction.IF, 0x40);
		WasmArrayCompiler.emitPackedIntLen(w, arr);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(bound);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0);
		emitDimsTotal(w);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(bound);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// immutable string: its character count
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		call(w, WasmLispCompiler.FUNC_STR_CHAR_COUNT);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(bound);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// no bound to check: the subscript's own type still is
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitNotWideIntegerLands(w, idx);
		w.write(Instruction.END);
		clearRegister(w, operatorGlobal);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// a fixnum inside the bound passes
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(bound);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		clearRegister(w, operatorGlobal);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		// no fixnum: a wide integer (an i64 box or a limb one) is out of range below;
		// anything else is the operator's INTEGER type-error (_int_val lands under the
		// register -- only for a non-integer, whose limb-tier arm would trap)
		emitNotWideIntegerLands(w, idx);
		w.write(Instruction.END);
		// out of range: the index arm of the shared landing, kind -1 - bound
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		i32(w, -1);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(bound);
		w.write(Instruction.I32_SUB);
		call(w, WasmLispCompiler.FUNC_TYPE_ERR);
		w.write(Instruction.DROP);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// Unless the non-fixnum in local idx is a wide integer (TYPE_BIGNUM, TYPE_BIGINT),
	// lands through _int_val: the operator's INTEGER type-error. A wide integer is left
	// to its caller -- _int_val's limb-tier arm traps rather than answering.
	private static void emitNotWideIntegerLands(WasmWriter w, int idx) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_BIGINT);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(idx);
		call(w, WasmLispCompiler.FUNC_INT_VAL);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
	}

	// Over the dims buckets on the stack (in _idx_ref's body, whose local 4 holds them):
	// their product as an i32 -- the one dimension of a rank-1 array read directly, any
	// other rank through _arr_total.
	private static void emitDimsTotal(WasmWriter w) {
		int dims = 4;
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(dims);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(dims);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, Type.I32.code());
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(dims);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(Instruction.ELSE);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(dims);
		call(w, WasmLispCompiler.FUNC_ARR_TOTAL);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(Instruction.END);
	}

	private static void clearRegister(WasmWriter w, int operatorGlobal) {
		i32(w, 0);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(operatorGlobal);
	}

	// Over [subscript, dims buckets] on the stack: _idx_in(subscript, _arr_total(dims)),
	// its answer dropped, then out of the enclosing check block (depth 1 from inside
	// its arm's if).
	private static void emitTotalAndCheck(WasmWriter w) {
		call(w, WasmLispCompiler.FUNC_ARR_TOTAL);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		call(w, WasmLispCompiler.FUNC_IDX_IN);
		w.write(Instruction.DROP);
		w.write(Instruction.BR, 1);
	}

	/**
	 * Builds {@code _vec_ref (array, subscript, given) -> element}
	 * ({@link WasmBulkRuntimeBuilder#VECTOR_REF}): a rank-1 {@code aref} of no known
	 * representation behind the arm its site has in line, that of a general vector with
	 * storage of its own ({@link WasmArrayCompiler#emitSimpleVectorAccess}). A character
	 * in the bound of a string, or of the one a string in string form holds, is read
	 * first: the byte where it stands as {@code _str_char_ref} reads it, or by the
	 * string's cursor. Anything else goes through the checks a site makes --
	 * {@code _idx_ref} over {@code given}, {@code _arr_check_rank}'s argument as an i31,
	 * or outside EH mode the rank's -- and is a general array's element or a packed
	 * one's.
	 * @param operatorGlobal the operator register of a module that reports a bound, else
	 * -1
	 * @param simd whether packed floats are vector blocks
	 * @return the function body (the ternary callable's signature)
	 */
	static byte[] buildVectorRefBody(int operatorGlobal, boolean simd) {
		Asm a = new Asm(3);
		WasmStringRuntimeBuilder.emitStringElement(a, 0, 1, operatorGlobal);
		if (operatorGlobal >= 0) {
			a.get(0).get(1).get(2).call(WasmLispCompiler.FUNC_IDX_REF).op(Instruction.DROP);
		}
		else {
			a.get(0).get(2).unI31().call(WasmLispCompiler.FUNC_ARR_CHECK_RANK).op(Instruction.DROP);
			if (simd) {
				a.get(0).get(1).call(WasmLispCompiler.FUNC_IDX_BOUND).op(Instruction.DROP);
			}
		}
		int at = a.local(Kind.I32);
		a.get(1).unI31().set(at);
		a.get(0).refTest(WasmLispCompiler.TYPE_CELL).ifEq();
		a.get(0).refCast(WasmLispCompiler.TYPE_CELL).structGet(WasmLispCompiler.TYPE_CELL, 0);
		a.get(at).call(WasmLispCompiler.FUNC_ARR_GET);
		a.elseArm();
		emitPackedTargetRead(a.w, 0, at, simd);
		return a.end().finish();
	}

	/**
	 * Builds {@code _vec_set (array, subscript, value) -> value as stored}
	 * ({@link WasmBulkRuntimeBuilder#VECTOR_SET}): a rank-1 store into an array of no
	 * known representation behind the arm its site has in line, that of a general vector
	 * with storage of its own ({@link WasmArrayCompiler#emitSimpleVectorAccess}). Each
	 * packed representation is an arm of its own that returns, behind the test of its
	 * type: a module that makes none of it keeps none of the arm, so that the last site
	 * of a module holds no more than its stores. A subscript an arm refuses leaves for
	 * the checks a general array's store makes, which report it -- the array's rank, then
	 * the bound; a packed value's coercion stands between the two.
	 * @param operatorGlobal the operator register, -1 outside EH mode
	 * @param boundsOperator the operator register of a module that reports a bound, else
	 * -1: the engine's own check of a packed store is then the bound
	 * @param row the store's row in the operator table, or 0
	 * @param simd whether packed floats are vector blocks
	 * @return the function body (the ternary callable's signature)
	 */
	static byte[] buildVectorSetBody(int operatorGlobal, int boundsOperator, int row, boolean simd) {
		boolean bounded = boundsOperator >= 0;
		int given = operatorGlobal < 0 ? 1 : 1 | row << 8;
		int farray = WasmLispCompiler.TYPE_FARRAY;
		int buckets = WasmLispCompiler.TYPE_HASH_BUCKETS;
		Asm a = new Asm(3);
		int at = a.local(Kind.I32);
		int raw = a.local(Kind.I64);
		int dims = a.local(Kind.ARR);
		if (bounded) {
			a.block("refused");
		}
		emitIntegerStore(a, WasmLispCompiler.TYPE_I8ARR, at, raw, bounded);
		emitIntegerStore(a, WasmLispCompiler.TYPE_I32ARR, at, raw, bounded);
		emitIntegerStore(a, WasmLispCompiler.TYPE_I16ARR, at, raw, bounded);
		a.get(0).refTest(farray).ifVoid();
		a.get(0).refCast(farray).structGet(farray, 0).refCast(buckets).tee(dims);
		a.arrayLen().i32(1).op(Instruction.I32_NE);
		if (bounded) {
			a.brIf("refused");
		}
		else {
			a.ifVoid().get(0).i32(given).call(WasmLispCompiler.FUNC_ARR_CHECK_RANK).op(Instruction.DROP).end();
		}
		a.block("number").get(2).refTest(WasmLispCompiler.TYPE_FLOAT).brIf("number");
		if (operatorGlobal >= 0) {
			a.i32(row).globalSet(operatorGlobal);
		}
		a.get(2).call(WasmLispCompiler.FUNC_AS_F64).structNew(WasmLispCompiler.TYPE_FLOAT).set(2);
		if (operatorGlobal >= 0) {
			a.i32(0).globalSet(operatorGlobal);
		}
		a.end();
		if (simd && !bounded) {
			a.get(0).get(1).call(WasmLispCompiler.FUNC_IDX_BOUND).op(Instruction.DROP);
		}
		emitStoreIndex(a, at, bounded, () -> a.get(dims).i32(0).arrayGet(buckets).unI31());
		Runnable number = () -> a.get(2).refCast(WasmLispCompiler.TYPE_FLOAT).structGet(WasmLispCompiler.TYPE_FLOAT, 0);
		if (simd) {
			farrayData(a.w, 0);
			a.get(at);
			number.run();
			a.call(WasmLispCompiler.FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.V_SET);
			a.structNew(WasmLispCompiler.TYPE_FLOAT);
		}
		else {
			farrayData(a.w, 0);
			a.refTest(WasmLispCompiler.TYPE_F32ARR).ifVoid();
			farrayData(a.w, 0);
			a.refCast(WasmLispCompiler.TYPE_F32ARR).get(at);
			number.run();
			a.op(Instruction.F32_DEMOTE_F64).arraySet(WasmLispCompiler.TYPE_F32ARR);
			number.run();
			a.op(Instruction.F32_DEMOTE_F64).op(Instruction.F64_PROMOTE_F32);
			a.structNew(WasmLispCompiler.TYPE_FLOAT).ret().end();
			farrayData(a.w, 0);
			a.refCast(WasmLispCompiler.TYPE_F64ARR).get(at);
			number.run();
			a.arraySet(WasmLispCompiler.TYPE_F64ARR).get(2);
		}
		a.ret().end();
		if (bounded) {
			a.end();
			a.get(0).get(1).i32(given).i31().call(WasmLispCompiler.FUNC_IDX_REF);
		}
		else {
			a.get(0).i32(given).call(WasmLispCompiler.FUNC_ARR_CHECK_RANK);
		}
		a.op(Instruction.DROP);
		a.get(0).refCast(WasmLispCompiler.TYPE_CELL).structGet(WasmLispCompiler.TYPE_CELL, 0);
		return a.get(1).unI31().get(2).call(WasmLispCompiler.FUNC_ARR_SET).finish();
	}

	// The arm of _vec_set for a packed integer vector of a type, which keeps the value's
	// low bits.
	private static void emitIntegerStore(Asm a, int type, int at, int raw, boolean bounded) {
		a.get(0).refTest(type).ifVoid();
		if (type == WasmLispCompiler.TYPE_I32ARR) {
			// as often a box as a fixnum
			WasmBulkRuntimeBuilder.emitIntLow(a.w, 2);
		}
		else {
			WasmArrayCompiler.emitUnboxIntForStore(a.w, 2, true);
		}
		a.set(raw);
		emitStoreIndex(a, at, bounded, () -> a.get(0).refCast(type).arrayLen());
		a.get(0).refCast(type).get(at).get(raw).op(Instruction.I32_WRAP_I64).arraySet(type);
		if (type == WasmLispCompiler.TYPE_I32ARR) {
			// the value as it came, where it is what is stored: no box of a wide one
			a.block("other").get(2).refTest(WasmLispCompiler.TYPE_BIGINT).brIf("other");
			a.get(raw).i64(32).op(Instruction.I64_SHR_U).op(Instruction.I32_WRAP_I64).brIf("other");
			a.get(2).ret().end();
			a.get(raw).i64(0xFFFFFFFFL).op(Instruction.I64_AND).call(WasmLispCompiler.FUNC_INT_NEW);
		}
		else {
			a.get(raw).op(Instruction.I32_WRAP_I64);
			a.i32(type == WasmLispCompiler.TYPE_I8ARR ? 0xFF : 0xFFFF).op(Instruction.I32_AND).i31();
		}
		a.ret().end();
	}

	// The subscript of a packed store into its i32 local, below the length the arm pushes
	// where the module reports a bound.
	private static void emitStoreIndex(Asm a, int at, boolean bounded, Runnable length) {
		if (!bounded) {
			a.get(1).unI31().set(at);
			return;
		}
		a.get(1).refTest(Type.I31).op(Instruction.I32_EQZ).brIf("refused");
		a.get(1).unI31().tee(at);
		length.run();
		a.op(Instruction.I32_GE_U).brIf("refused");
	}

	/**
	 * Builds {@code _arr_get (header, flat) -> value}: the displacement walk, then
	 * {@code buckets[index]}.
	 * @return the function body (signature {@code ((ref null eq), i32) -> (ref null eq)},
	 * {@code TYPE_BIG_SHIFT})
	 */
	static byte[] buildArrGetBody(boolean simd) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// One extra local: the data slot of the header the walk is at, which is the
		// parameter itself -- the storage, a string, or the PACKED target the chain ends
		// on.
		declareEqrefLocals(w, 1);
		int dataSlot = 2;
		emitResolve(w, 0, 1, dataSlot, -1);
		// A string in string form holds its string in the data slot (a view of one
		// reaches it through its cell): read character `flat` through the shared UTF-8
		// accessor and box it as the runtime CHARACTER.
		w.write(Instruction.BLOCK, 0x40);
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		get(w, dataSlot);
		get(w, 1);
		WasmEmitHelper.emitStrCharAtCall(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block
		// A view over a PACKED target: the data slot IS that target and the elements
		// live unboxed in it.
		w.write(Instruction.BLOCK, 0x40);
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.BR_IF, 0);
		emitPackedTargetRead(w, dataSlot, 1, simd);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * Builds {@code _arr_set (array, flat, value) -> value}: the displacement walk, then
	 * {@code buckets[index] = value}, answering the value. The array is its header, or
	 * its cell where the caller has it ({@code %row-major-aset}, which every store of a
	 * character into a string is): the cell whose header the walk ends on -- that one, or
	 * the last target of a chain of views -- is then at hand, and a store into a string
	 * in string form gives it the fields of the vector it becomes.
	 * @param simd whether packed floats are vector blocks
	 * @param identityHash which objects carry the identity-hash slot
	 * @param speed whether the module is compiled at a speed level: the characters of a
	 * string in string form are then made from its bytes where each is one
	 * @return the function body (signature
	 * {@code ((ref null eq), i32, (ref null eq)) -> (ref null eq)},
	 * {@link WasmLispCompiler#TYPE_ARR_SET})
	 */
	static byte[] buildArrSetBody(boolean simd, IdentitySlots identityHash, boolean speed) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// locals: 3 = cur, 4 = data (ref null eq); 5 = buckets (ref null buckets); 6 =
		// owner (ref null cell); 7 = rest (ref null cons); 8 = n, 9 = i, 10 = the index
		// as it arrived (i32); at the speed levels 11 = the string's bytes (ref null
		// bytes).
		w.write(speed ? 6 : 5);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_CELL);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_CONS);
		w.write(3);
		w.write(Type.I32);
		int curSlot = 3, dataSlot = 4, bucketsSlot = 5, ownerSlot = 6, restSlot = 7, nSlot = 8, iSlot = 9,
				rawIdxSlot = 10;
		int bytesSlot = speed ? 11 : -1;
		if (speed) {
			w.write(1);
			w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		}
		// The walk folds each hop's offset into the index parameter, so the index a
		// packed store has to READ BACK through _arr_get (which walks again) is kept
		// here first -- three instructions instead of a second copy of the packed read.
		get(w, 1);
		set(w, rawIdxSlot);
		// The array as its cell is the owner of the header the walk starts at; the
		// parameter is the header from here on.
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		get(w, 0);
		brOnCastFail(w, WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ownerSlot);
		structGet(w, WasmLispCompiler.TYPE_CELL, 0);
		w.write(Instruction.END);
		set(w, 0);
		emitResolve(w, curSlot, 1, dataSlot, ownerSlot);
		// The header the walk ends on holds an IMMUTABLE string in its data slot: a
		// string in STRING FORM (emitNewStringFormCell), which a producer made, a view
		// of a literal was given as its target or a whole-string reader left of a
		// vector it rendered, and which nothing has written since. This store makes a
		// character vector of it IN PLACE: one TYPE_CHAR per character in a buckets
		// array of its own, and a fresh (adjustable . offset) -- no flag, the character
		// vector's marker 1. The string itself is left as it was: a literal stays as
		// written, and a view over the header keeps seeing it, the header being the
		// same. The cell of that header, when the walk had it, names the storage and
		// the meta cons again: one dimension, the buckets as long as it says.
		w.write(Instruction.BLOCK, 0x40);
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		emitStringToBuckets(w, dataSlot, bucketsSlot, nSlot, iSlot, bytesSlot);
		get(w, curSlot);
		consGet(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(restSlot);
		get(w, bucketsSlot);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		get(w, restSlot);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		i32(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		WasmEmitHelper.emitNewCons(w, identityHash);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		get(w, ownerSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, ownerSlot);
		get(w, bucketsSlot);
		structSet(w, WasmLispCompiler.TYPE_CELL, WasmLispCompiler.CELL_STORAGE_FIELD);
		get(w, ownerSlot);
		get(w, restSlot);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structSet(w, WasmLispCompiler.TYPE_CELL, WasmLispCompiler.CELL_META_FIELD);
		w.write(Instruction.END);
		get(w, bucketsSlot);
		set(w, dataSlot);
		w.write(Instruction.END); // block
		// A view over a PACKED target stores into that target's unboxed slot and
		// answers the value AS STORED -- read back through the same arm the read uses,
		// so a masked or narrowed store answers what the next read will answer.
		w.write(Instruction.BLOCK, 0x40);
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.BR_IF, 0);
		emitPackedTargetWrite(w, dataSlot, 1, 2, simd);
		get(w, 0);
		get(w, rawIdxSlot);
		call(w, WasmLispCompiler.FUNC_ARR_GET);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, 1);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(2);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(2);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * Builds {@code _arr_dims (dims) -> buckets}: the {@code make-array} DIMENSION
	 * argument -- an integer for the rank-1 shorthand, otherwise a list of sizes of any
	 * rank -- as a fresh buckets array of i31 sizes. Two list walks (count, then copy),
	 * which is why it is a callee: every {@code make-array} shape parses its dimensions
	 * the same way, and the walk used to be spelled at every one of them.
	 *
	 * <p>
	 * Every dimension is checked first, as the interpreter's
	 * {@code Environment.parseDimensions} checks it: one that is no integer in
	 * {@code [0, array-dimension-limit)}, and the first running product (an i64) at or
	 * past {@code array-total-size-limit}, go through {@code _idx_in} against the limit
	 * -- the operator's {@code (INTEGER 0 (limit))} type-error in EH mode, a trap outside
	 * it -- and a dotted list's tail is the operator's {@code LIST} type-error. A site
	 * keeps the in-range i31 shorthand inline and hands an out-of-range one here, to the
	 * i31 arm's check. The operator register the caller set is re-armed before each check
	 * ({@code _idx_in} clears it on success).
	 * @param operatorGlobal the operator register in EH mode, else -1
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * {@code TYPE_CALLABLE_BASE + 0})
	 */
	static byte[] buildArrDimsBody(int operatorGlobal) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		boolean eh = operatorGlobal >= 0;
		int limit = (int) am.ik.rontolisp.ClConstants.arraySizeLimit(true);
		// locals: 1 = cur, 2 = buckets (ref null eq); 3 = n, 4 = idx, 5 = the caller's
		// operator register (i32); 6 = the running product (i64).
		w.write(3);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(3);
		w.write(Type.I32);
		w.write(1);
		w.write(Type.I64);
		int curSlot = 1, bucketsSlot = 2, nSlot = 3, idxSlot = 4, opSlot = 5, totalSlot = 6;
		if (eh) {
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(operatorGlobal);
			set(w, opSlot);
		}
		// The rank-1 shorthand: an integer is a one-element shape.
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.IF, 0x40);
		get(w, 0);
		emitDimensionCheck(w, eh, operatorGlobal, opSlot, limit);
		w.write(Instruction.DROP);
		get(w, 0);
		i32(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		set(w, bucketsSlot);
		w.write(Instruction.ELSE);
		// n = (length dims)
		i32(w, 0);
		set(w, nSlot);
		get(w, 0);
		set(w, curSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, curSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		get(w, nSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, nSlot);
		get(w, curSlot);
		consGet(w, 1);
		set(w, curSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// The walk ended on something other than nil: the argument itself is no
		// dimension (no cons at all), or a dotted list's tail is no list.
		get(w, curSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, nSlot);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, 0);
		emitDimensionCheck(w, eh, operatorGlobal, opSlot, limit);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		if (eh) {
			rearm(w, operatorGlobal, opSlot);
			get(w, curSlot);
			call(w, WasmLispCompiler.FUNC_TYPE_ERR_LIST);
		}
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		// buckets = array.new_default n, then buckets[idx] = (nth idx dims), each
		// checked and its running product with it
		get(w, nSlot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		set(w, bucketsSlot);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(1L);
		set(w, totalSlot);
		i32(w, 0);
		set(w, idxSlot);
		get(w, 0);
		set(w, curSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, idxSlot);
		get(w, nSlot);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		// total *= the checked dimension; past the limit, the product is the culprit
		get(w, curSlot);
		consGet(w, 0);
		emitDimensionCheck(w, eh, operatorGlobal, opSlot, limit);
		w.write(Instruction.I64_EXTEND_U_I32);
		get(w, totalSlot);
		w.write(Instruction.I64_MUL);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(totalSlot);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128((long) limit);
		w.write(Instruction.I64_GE_U);
		w.write(Instruction.IF, 0x40);
		get(w, totalSlot);
		call(w, WasmLispCompiler.FUNC_INT_NEW);
		emitDimensionCheck(w, eh, operatorGlobal, opSlot, limit);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		buckets(w, bucketsSlot);
		get(w, idxSlot);
		get(w, curSlot);
		consGet(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, curSlot);
		consGet(w, 1);
		set(w, curSlot);
		get(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, idxSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		w.write(Instruction.END); // if
		get(w, bucketsSlot);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// Checks the dimension on the stack against the limit through _idx_in, leaving it
	// unboxed (i32): in EH mode under the caller's operator, re-armed first.
	private static void emitDimensionCheck(WasmWriter w, boolean eh, int operatorGlobal, int opSlot, int limit) {
		i32(w, limit);
		if (eh) {
			rearm(w, operatorGlobal, opSlot);
		}
		call(w, WasmLispCompiler.FUNC_IDX_IN);
	}

	// operator register = the value the caller set, saved in opSlot
	private static void rearm(WasmWriter w, int operatorGlobal, int opSlot) {
		get(w, opSlot);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(operatorGlobal);
	}

	/**
	 * Builds {@code _arr_total (buckets) -> i31}: the product of a dimension buckets
	 * array, i.e. the element count of an array of that shape (1 for a rank-0 shape).
	 * Both {@code make-array}'s allocation size and the bound a {@code :displaced-to}
	 * view is checked against are this fold.
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * {@code TYPE_CALLABLE_BASE + 0})
	 */
	static byte[] buildArrTotalBody() {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// locals: 1 = product, 2 = i (i32).
		w.write(1);
		w.write(2);
		w.write(Type.I32);
		int prodSlot = 1, iSlot = 2;
		i32(w, 1);
		set(w, prodSlot);
		i32(w, 0);
		set(w, iSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, iSlot);
		buckets(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, prodSlot);
		buckets(w, 0);
		get(w, iSlot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_MUL);
		set(w, prodSlot);
		get(w, iSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, iSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		get(w, prodSlot);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * Builds {@code _arr_fp (fp, buckets) -> i31 | null}: the {@code :fill-pointer}
	 * argument resolved against the shape it is given -- {@code nil} answers null (the
	 * array has none), an integer answers itself after {@code 0 <= fp <= size}, anything
	 * else ({@code t}, the usual spelling) answers the vector size. A fill pointer
	 * requires a rank-1 shape, so a wider one traps, as does an out-of-range integer.
	 * @return the function body (signature
	 * {@code ((ref null eq), (ref null eq)) -> (ref null eq)},
	 * {@code TYPE_CALLABLE_BASE + 1})
	 */
	static byte[] buildArrFpBody() {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// local 2 = the resolved value (ref null eq), null until proven otherwise.
		declareOneEqrefLocal(w);
		int valSlot = 2;
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		set(w, valSlot);
		get(w, 0);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		// a fill pointer requires a rank-1 array
		buckets(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32(w, 1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.IF, 0x40);
		// integer: 0 <= fp <= dims[0], else trap
		get(w, 0);
		WasmEmitHelper.castI31GetS(w);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		get(w, 0);
		WasmEmitHelper.castI31GetS(w);
		firstDim(w);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		get(w, 0);
		set(w, valSlot);
		w.write(Instruction.ELSE);
		// t: the vector size (dims[0] is already an i31)
		firstDim(w);
		set(w, valSlot);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, valSlot);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * Builds {@code _arr_check_rank (arr, given) -> arr}: traps (unreachable) unless
	 * {@code arr}'s actual rank equals {@code given} -- 1 for a string (always a rank-1
	 * character array) or a packed integer vector (rank-1 by construction), else the dims
	 * buckets length (a packed farray's own field 0, or the general array header's car).
	 * {@code aref}/{@code %aset} evaluate the array once into a temp and call this once
	 * their subscripts (and a store's value) are evaluated, before any arm reads or
	 * stores, so the check runs regardless of which representation arm the value turns
	 * out to be (the JVM backend's
	 * {@code _arrayCheckRank}/{@code _fvCheckRank}/{@code _ivCheckRank} chain, in
	 * {@code JvmArrayRuntimeBuilder}, closes the same hole with the report the
	 * interpreter gives, which the three-argument overload lands in EH mode).
	 * {@code given} used to be inlined as a per-site constant compare; moved here (a
	 * call, not ~90 bytes of REF_TEST chain per {@code aref}/{@code %aset} site) once
	 * {@code WasmLispCompilerTest#anElementAccessSiteDoesNotCarryItsOwnCopyOfTheSharedRuntime}
	 * priced the inline form.
	 * @return the function body (signature {@code ((ref null eq), i32) -> (ref null eq)},
	 * {@code TYPE_BIG_SHIFT})
	 */
	static byte[] buildArrCheckRankBody() {
		return buildArrCheckRankBody(-1);
	}

	/**
	 * Builds {@code _arr_check_rank} for a module that does or does not report a
	 * wrong-type operand ({@code operatorGlobal}, the operator register, or -1 outside EH
	 * mode, where the body is {@link #buildArrCheckRankBody()}'s byte for byte).
	 *
	 * <p>
	 * In EH mode {@code given} carries two fields: the low byte is the rank the site
	 * spells, {@link #ANY_RANK} for a site that reads every rank alike
	 * ({@code row-major-aref}, {@code array-dimensions}), and the bits above it the
	 * site's operator id, which the check hands the operator register only when it fails
	 * -- so a site pays no register write. A value that is no array (neither a
	 * quote-framed string -- a symbol's name shares the string struct -- a packed array
	 * nor a cell whose header car is the dims array -- a hash table shares the cell box
	 * with an i31 count there) lands as the operator's {@code ARRAY} type-error
	 * ({@code _type_err}); it trapped on the general arm's cast, and a symbol read as its
	 * name.
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @return the function body
	 */
	static byte[] buildArrCheckRankBody(int operatorGlobal) {
		return buildArrCheckRankBody(operatorGlobal, null, IdentitySlots.NONE, false);
	}

	/**
	 * Builds {@code _arr_check_rank} as {@link #buildArrCheckRankBody(int)} does, and in
	 * EH mode with the three symbol names a rank mismatch lands the site's operator's
	 * {@code type-error} over the array ({@code _type_err_of}), the expected type the
	 * array of the rank the site spells -- {@code VECTOR}, {@code (ARRAY * NIL)},
	 * {@code (ARRAY * (* *))} ({@code OperandTypes.rankType}), built here at run time --
	 * where it trapped. Without the names the body is
	 * {@link #buildArrCheckRankBody(int)}'s byte for byte.
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @param rankNames the interned {@code VECTOR}, {@code ARRAY} and {@code *}, or null
	 * @param identityHash which objects carry the identity-hash slot
	 * @param unread whether nothing reads a report ({@code Ctx.unreadReports}), so a
	 * mismatch needs no type built
	 * @return the function body
	 */
	static byte[] buildArrCheckRankBody(int operatorGlobal, @Nullable RankNames rankNames, IdentitySlots identityHash,
			boolean unread) {
		boolean reports = operatorGlobal >= 0;
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// EH mode: 2 = the general arm's header (eqref), then the expected type's
		// wildcards when a mismatch signals; 3 = the rank the site wants, then the
		// wildcards still to cons
		int headerSlot = 2;
		int wantSlot = 3;
		if (reports) {
			w.writeUnsignedLeb128(2);
			w.writeUnsignedLeb128(1);
			w.writeRefType(true, Type.EQ);
			w.writeUnsignedLeb128(1);
			w.write(Type.I32);
		}
		else {
			w.write(0); // no extra locals -- every value here lives on the operand stack
		}
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, Type.I32.code());
		if (reports) {
			// A string struct is a string only quote-framed: a symbol's name shares
			// the type without the frame, and is no array (stringp's test).
			get(w, 0);
			WasmEmitHelper.emitStrBytesArray(w);
			i32(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
			i32(w, '"');
			w.write(Instruction.I32_NE);
			w.write(Instruction.IF, 0x40);
			emitArrayLanding(w, operatorGlobal);
			w.write(Instruction.END);
		}
		i32(w, 1);
		w.write(Instruction.ELSE);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.IF, Type.I32.code());
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.ELSE);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I8ARR);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I16ARR);
		w.write(Instruction.I32_OR);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I32ARR);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, 1);
		w.write(Instruction.ELSE);
		if (reports) {
			// general: header = the cell's field 0, when the value is a cell at all
			get(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(WasmLispCompiler.TYPE_CELL);
			w.write(Instruction.IF);
			w.writeRefType(true, Type.EQ);
			get(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CELL);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.ELSE);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			w.write(Instruction.END);
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(headerSlot);
			// ... a cons whose car is the dims array (a hash table's is an i31 count)
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(WasmLispCompiler.TYPE_CONS);
			w.write(Instruction.IF, Type.I32.code());
			get(w, headerSlot);
			consGet(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
			w.write(Instruction.ELSE);
			i32(w, 0);
			w.write(Instruction.END);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			emitArrayLanding(w, operatorGlobal);
			w.write(Instruction.END);
			get(w, headerSlot);
		}
		else {
			// general: arr.field0 (the header cons) -> car (the dims buckets) -> its
			// length.
			get(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CELL);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
			w.writeUnsignedLeb128(0);
		}
		consGet(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		if (reports) {
			// rank != want, unless the site reads any rank
			get(w, 1);
			i32(w, ANY_RANK);
			w.write(Instruction.I32_AND);
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(wantSlot);
			w.write(Instruction.I32_NE);
			get(w, wantSlot);
			i32(w, ANY_RANK);
			w.write(Instruction.I32_NE);
			w.write(Instruction.I32_AND);
		}
		else {
			get(w, 1);
			w.write(Instruction.I32_NE);
		}
		w.write(Instruction.IF, 0x40);
		if (reports && unread) {
			emitArrayLanding(w, operatorGlobal);
		}
		else if (reports && rankNames != null) {
			emitRankMismatchLanding(w, operatorGlobal, rankNames, headerSlot, wantSlot, identityHash);
		}
		else {
			w.write(Instruction.UNREACHABLE);
		}
		w.write(Instruction.END);
		get(w, 0);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/**
	 * The symbol names {@code _arr_check_rank}'s expected type spells, interned where the
	 * operator table names an access that checks a rank.
	 *
	 * @param vector {@code VECTOR}
	 * @param array {@code ARRAY}
	 * @param wildcard {@code *}
	 */
	record RankNames(WasmLispCompiler.StringTable.StringEntry vector, WasmLispCompiler.StringTable.StringEntry array,
			WasmLispCompiler.StringTable.StringEntry wildcard) {
	}

	// A rank mismatch: the site's operator (the bits of `given` above the rank byte) into
	// the register, then _type_err_of over the array and the type of the rank the site
	// wants -- VECTOR, or (ARRAY * stars) with `want` wildcards consed in a loop that
	// counts the want local down. Never returns.
	private static void emitRankMismatchLanding(WasmWriter w, int operatorGlobal, RankNames names, int listSlot,
			int countSlot, IdentitySlots identityHash) {
		get(w, 1);
		i32(w, 8);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(operatorGlobal);
		get(w, 0);
		get(w, countSlot);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		emitText(w, names.vector());
		w.write(Instruction.ELSE);
		emitText(w, names.array());
		emitText(w, names.wildcard());
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(listSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, countSlot);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		emitText(w, names.wildcard());
		get(w, listSlot);
		WasmEmitHelper.emitNewCons(w, identityHash);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(listSlot);
		get(w, countSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(countSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, listSlot);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		WasmEmitHelper.emitNewCons(w, identityHash);
		WasmEmitHelper.emitNewCons(w, identityHash);
		WasmEmitHelper.emitNewCons(w, identityHash);
		w.write(Instruction.END);
		call(w, WasmLispCompiler.FUNC_TYPE_ERR_OF);
		w.write(Instruction.UNREACHABLE);
	}

	private static void emitText(WasmWriter w, WasmLispCompiler.StringTable.StringEntry text) {
		i32(w, text.offset());
		i32(w, text.length());
		call(w, WasmLispCompiler.FUNC_STR_BUILD);
	}

	// _arr_check_rank's miss: the site's operator (the bits of `given` above the rank
	// byte) into the register, then ARRAY's landing over the value, which never returns.
	private static void emitArrayLanding(WasmWriter w, int operatorGlobal) {
		get(w, 1);
		i32(w, 8);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(operatorGlobal);
		get(w, 0);
		i32(w, OperandTypes.Kind.ARRAY.ordinal() + 1);
		call(w, WasmLispCompiler.FUNC_TYPE_ERR);
		w.write(Instruction.UNREACHABLE);
	}

	/**
	 * Builds {@code _arr_undisplace (header) -> header}: copies a DISPLACED view's
	 * current contents into a buckets array of its own and drops the displacement,
	 * keeping the dims, the fill pointer and the adjustable flag. A header whose data
	 * slot is already the buckets array is returned untouched.
	 *
	 * <p>
	 * {@code vector-push-extend} calls it when a full fill-pointered view has to grow:
	 * the growth then extends storage of its own instead of running off the end of the
	 * target's, and {@code array-displacement} answers nil from there on -- which is what
	 * SBCL 2.2.9 does. The meta OFFSET word doubles as the element-type marker, so the
	 * resolved target's marker is copied into it (1, the character-vector marker, when
	 * the chain ends on a string), exactly as {@code %array-adopt-element-type} copies
	 * it: a grown string view is still a string, and a grown view over a
	 * {@code (unsigned-byte 8)} array still answers {@code (unsigned-byte 8)} -- the same
	 * marker the view itself answered, since a view's element type IS its target's.
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * {@code TYPE_CALLABLE_BASE + 0})
	 */
	static byte[] buildArrUndisplaceBody(boolean simd) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// locals: 1 = cur, 2 = newData (ref null eq); 3 = n, 4 = i, 5 = marker (i32).
		w.write(2);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(3);
		w.write(Type.I32);
		int curSlot = 1, newDataSlot = 2, nSlot = 3, iSlot = 4, markerSlot = 5;
		// An ordinary array's data slot is the buckets array: nothing to do. Every
		// OTHER data slot is a displacement -- a target cell, a string, or a packed
		// vector.
		emitDataSlot(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.IF, 0x40);
		get(w, 0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// n = the VIEW's own element count (the product of its dims).
		get(w, 0);
		consGet(w, 0);
		call(w, WasmLispCompiler.FUNC_ARR_TOTAL);
		WasmEmitHelper.castI31GetS(w);
		set(w, nSlot);
		// Walk to the end of the chain to decide the marker the view's own offset word
		// has to become: the chain end's own marker, or 1 (the character-vector marker)
		// when the chain ends on a string. That is the marker array-element-type read
		// for the VIEW while it was still a view -- a view owns no storage, so its
		// elements are the target's and its element type is the target's, resolved the
		// same way through the same chain (WasmArrayCompiler's
		// emitStorageElementType). Copying it here is therefore not a CHANGE of an
		// existing array's element type (an array's element type never changes) but the
		// only way to keep the answer: once the displacement drops there is no chain
		// left to walk. The JVM carries the same fact in its own header (7 -> 4 for a
		// string view, else the chain end's slot 4 into the freed offset slot).
		get(w, 0);
		set(w, curSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		emitDataSlot(w, curSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		emitDataSlot(w, curSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		set(w, curSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		emitDataSlot(w, curSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, 1);
		w.write(Instruction.ELSE);
		// A PACKED chain end's element type IS its representation, so the marker is
		// read off the target's width rather than out of a meta word it does not have
		// (the view's own word still holds its OFFSET at this point).
		emitDataSlot(w, curSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, Type.I32.code());
		emitDataSlot(w, curSlot);
		set(w, newDataSlot);
		emitPackedTargetMarker(w, newDataSlot, simd);
		w.write(Instruction.ELSE);
		get(w, curSlot);
		consGet(w, 1);
		consGet(w, 0);
		consGet(w, 1);
		consGet(w, 1);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.END);
		w.write(Instruction.END);
		set(w, markerSlot);
		// newData[i] = _arr_get(header, i) -- read through the chain BEFORE the data slot
		// is replaced, since that is what the reads resolve against.
		get(w, nSlot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		set(w, newDataSlot);
		i32(w, 0);
		set(w, iSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, iSlot);
		get(w, nSlot);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		buckets(w, newDataSlot);
		get(w, iSlot);
		get(w, 0);
		get(w, iSlot);
		call(w, WasmLispCompiler.FUNC_ARR_GET);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, iSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, iSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// (meta . data).cdr = newData, and the offset word becomes the marker.
		get(w, 0);
		consGet(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		get(w, newDataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		get(w, 0);
		consGet(w, 1);
		consGet(w, 0);
		consGet(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		get(w, markerSlot);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		get(w, 0);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// Pushes buckets[0] of local 1: the size of the rank-1 shape, as an i31.
	private static void firstDim(WasmWriter w) {
		buckets(w, 1);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	// Pushes the local as a TYPE_HASH_BUCKETS reference.
	private static void buckets(WasmWriter w, int slot) {
		get(w, slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	private static void set(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	// One local group of count (ref null eq).
	private static void declareEqrefLocals(WasmWriter w, int count) {
		w.write(1);
		w.write(count);
		w.writeRefType(true, Type.EQ);
	}

	// One local group of one (ref null eq).
	private static void declareOneEqrefLocal(WasmWriter w) {
		declareEqrefLocals(w, 1);
	}

	// Pushes the data slot (cur.cdr.cdr) of the header in curSlot: the element buckets
	// of an ordinary array, the target CELL of an array view, or the STRING a string
	// view aliases.
	private static void emitDataSlot(WasmWriter w, int curSlot) {
		get(w, curSlot);
		consGet(w, 1);
		consGet(w, 1);
	}

	// Walks the displacement chain from local 0 (the header) with the flat index in
	// flatSlot (an i32 parameter, updated in place). curSlot is a (ref null eq) local --
	// local 0 itself where the caller has no further use of the header -- and holds the
	// FINAL header on exit, dataSlot its data slot: the buckets array, the string of a
	// string in string form, or a PACKED target. A header whose data slot is the buckets
	// array ends the walk with the index as it stands (the offset word of an array with
	// storage of its own is its element type's marker). Any other header's offset is
	// added first -- a view's own, 0 of a string in string form -- and the walk goes on
	// at the target's header while the data slot is a cell; a string or a packed target
	// ends it. ownerSlot, a (ref null TYPE_CELL) local or -1, is given the cell of each
	// header the walk moves to, so it names the final header's when the walk moved at
	// all (and what the caller put there when it did not).
	private static void emitResolve(WasmWriter w, int curSlot, int flatSlot, int dataSlot, int ownerSlot) {
		if (curSlot != 0) {
			get(w, 0);
			set(w, curSlot);
		}
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, curSlot);
		consGet(w, 1);
		consGet(w, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.BR_IF, 1);
		emitAddMetaOffset(w, curSlot, flatSlot);
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		// cur = the target cell's header
		get(w, dataSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		if (ownerSlot >= 0) {
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(ownerSlot);
		}
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		set(w, curSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
	}

	// Pushes the boxed element the PACKED displacement target in targetSlot holds at the
	// raw i32 flat index in flatSlot: a packed integer vector's element widened UNSIGNED
	// and boxed through _int_new, a packed float array's widened to f64 and boxed as a
	// TYPE_FLOAT. This is the same element semantics the site-level packed arms
	// (WasmArrayCompiler's emitPackedIntRead / emitPackedReadF64) give for a direct
	// access -- the view just reaches the storage through one more indirection.
	static void emitPackedTargetRead(WasmWriter w, int targetSlot, int flatSlot, boolean simd) {
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		emitFarrayReadF64(w, targetSlot, flatSlot, simd);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_FLOAT);
		w.write(Instruction.ELSE);
		emitIntVectorRead(w, targetSlot, flatSlot);
		call(w, WasmLispCompiler.FUNC_INT_NEW);
		w.write(Instruction.END);
	}

	// Pushes the f64 the packed float array in targetSlot holds at flatSlot, promoting a
	// single-float element. Under --simd the data is a TYPE_VBLOCK read through _v_get.
	private static void emitFarrayReadF64(WasmWriter w, int targetSlot, int flatSlot, boolean simd) {
		if (simd) {
			farrayData(w, targetSlot);
			get(w, flatSlot);
			call(w, WasmLispCompiler.FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.V_GET);
			return;
		}
		farrayData(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_F32ARR);
		w.write(Instruction.IF);
		w.write(Type.F64);
		farrayData(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_F32ARR);
		get(w, flatSlot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_F32ARR);
		w.write(Instruction.F64_PROMOTE_F32);
		w.write(Instruction.ELSE);
		farrayData(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_F64ARR);
		get(w, flatSlot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_F64ARR);
		w.write(Instruction.END);
	}

	// Pushes the meta ELEMENT-TYPE MARKER of the PACKED value in targetSlot: the marker
	// WasmArrayCompiler.elementTypeMarker gives for the width it holds. Used where a
	// packed chain end's element type has to be recorded in a word (the un-displace) or
	// answered from one (array-element-type).
	private static void emitPackedTargetMarker(WasmWriter w, int targetSlot, boolean simd) {
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I8ARR);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.UNSIGNED_BYTE_8));
		w.write(Instruction.ELSE);
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I16ARR);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.UNSIGNED_BYTE_16));
		w.write(Instruction.ELSE);
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I32ARR);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.UNSIGNED_BYTE_32));
		w.write(Instruction.ELSE);
		// A packed float array: single when the data array is a TYPE_F32ARR (--simd:
		// when the vblock's kind field is 1), else double.
		if (simd) {
			farrayData(w, targetSlot);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_VBLOCK);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_VBLOCK);
			w.writeUnsignedLeb128(1);
		}
		else {
			farrayData(w, targetSlot);
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(WasmLispCompiler.TYPE_F32ARR);
		}
		w.write(Instruction.IF, Type.I32.code());
		i32(w, WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.SINGLE_FLOAT));
		w.write(Instruction.ELSE);
		i32(w, WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.DOUBLE_FLOAT));
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	// Pushes the data field of the TYPE_FARRAY in targetSlot.
	private static void farrayData(WasmWriter w, int targetSlot) {
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		w.writeUnsignedLeb128(1);
	}

	// Pushes the element the packed integer vector in targetSlot holds at flatSlot as an
	// UNSIGNED i64 (array.get_u for the sub-word widths, an unsigned extend for i32).
	private static void emitIntVectorRead(WasmWriter w, int targetSlot, int flatSlot) {
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I8ARR);
		w.write(Instruction.IF);
		w.write(Type.I64);
		emitIntArrGet(w, targetSlot, flatSlot, WasmLispCompiler.TYPE_I8ARR);
		w.write(Instruction.ELSE);
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I16ARR);
		w.write(Instruction.IF);
		w.write(Type.I64);
		emitIntArrGet(w, targetSlot, flatSlot, WasmLispCompiler.TYPE_I16ARR);
		w.write(Instruction.ELSE);
		emitIntArrGet(w, targetSlot, flatSlot, WasmLispCompiler.TYPE_I32ARR);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	private static void emitIntArrGet(WasmWriter w, int targetSlot, int flatSlot, int type) {
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(type);
		get(w, flatSlot);
		w.write(Instruction.GC_PREFIX,
				type == WasmLispCompiler.TYPE_I32ARR ? Instruction.ARRAY_GET : Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(type);
		w.write(Instruction.I64_EXTEND_U_I32);
	}

	// Stores the value in valSlot into the PACKED displacement target in targetSlot at
	// the raw i32 flat index in flatSlot, leaving nothing: an integer vector truncates
	// to its element width through the shared _iv_set, a float array narrows to its
	// backing width. The caller reads the element back for the value AS STORED, which is
	// what every other packed store answers.
	private static void emitPackedTargetWrite(WasmWriter w, int targetSlot, int flatSlot, int valSlot, boolean simd) {
		get(w, targetSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.IF, 0x40);
		if (simd) {
			farrayData(w, targetSlot);
			get(w, flatSlot);
			get(w, valSlot);
			call(w, WasmLispCompiler.FUNC_AS_F64);
			call(w, WasmLispCompiler.FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.V_SET);
			w.write(Instruction.DROP);
		}
		else {
			farrayData(w, targetSlot);
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(WasmLispCompiler.TYPE_F32ARR);
			w.write(Instruction.IF, 0x40);
			farrayData(w, targetSlot);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_F32ARR);
			get(w, flatSlot);
			get(w, valSlot);
			call(w, WasmLispCompiler.FUNC_AS_F64);
			w.write(Instruction.F32_DEMOTE_F64);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_F32ARR);
			w.write(Instruction.ELSE);
			farrayData(w, targetSlot);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_F64ARR);
			get(w, flatSlot);
			get(w, valSlot);
			call(w, WasmLispCompiler.FUNC_AS_F64);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_F64ARR);
			w.write(Instruction.END);
		}
		w.write(Instruction.ELSE);
		get(w, targetSlot);
		get(w, flatSlot);
		WasmBulkRuntimeBuilder.emitIntLow(w, valSlot);
		call(w, WasmLispCompiler.FUNC_IV_SET);
		w.write(Instruction.END);
	}

	// flat += the meta offset (cur.cdr.car.cdr.cdr) of the header in curSlot.
	private static void emitAddMetaOffset(WasmWriter w, int curSlot, int flatSlot) {
		get(w, flatSlot);
		get(w, curSlot);
		consGet(w, 1);
		consGet(w, 0);
		consGet(w, 1);
		consGet(w, 1);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(flatSlot);
	}

	// Fills bucketsSlot, a (ref null TYPE_HASH_BUCKETS) local, with a fresh buckets array
	// of one TYPE_CHAR per character of the string in strSlot, and nSlot with their
	// count: the storage of the mutable character vector a string in string form becomes
	// when it is written (buildArrSetBody; the JVM twin is JvmArrayRuntimeBuilder's
	// _strToCharVec). With a bytesSlot, a (ref null TYPE_STR_BYTES) local, a string whose
	// characters are a byte each is read by its bytes; without one (-1) every character
	// is decoded.
	private static void emitStringToBuckets(WasmWriter w, int strSlot, int bucketsSlot, int nSlot, int iSlot,
			int bytesSlot) {
		get(w, strSlot);
		WasmEmitHelper.emitStrCharCountCall(w);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(nSlot);
		get(w, nSlot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(bucketsSlot);
		if (bytesSlot >= 0) {
			get(w, strSlot);
			WasmEmitHelper.emitStrBytesArray(w);
			set(w, bytesSlot);
		}
		i32(w, 0);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(iSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, iSlot);
		get(w, nSlot);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, bucketsSlot);
		get(w, iSlot);
		if (bytesSlot >= 0) {
			// as many characters as bytes between the two quotes
			get(w, nSlot);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
			get(w, bytesSlot);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, Type.I32.code());
			get(w, bytesSlot);
			get(w, iSlot);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
			w.write(Instruction.ELSE);
		}
		get(w, strSlot);
		get(w, iSlot);
		WasmEmitHelper.emitStrCharAtCall(w);
		if (bytesSlot >= 0) {
			w.write(Instruction.END);
		}
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, iSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(iSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
	}

	/**
	 * Builds a mutable string in STRING FORM around the immutable string in
	 * {@code strSlot}, and leaves its cell on the stack: the general array shape whose
	 * data slot is that string -- no element is made -- with one dimension, the character
	 * count, no fill pointer, no flag and offset 0. It is what a string producer answers
	 * ({@code _str_to_cv}): a string nothing has written yet, which most never are. A
	 * whole-string consumer reads the string it holds ({@code _charvec_to_str}), an index
	 * reads a character of it ({@code _str_char_ref}), and the first store makes a
	 * character vector of it in place ({@link #buildArrSetBody}).
	 *
	 * <p>
	 * <b>No other header holds a string in its data slot</b>, so that slot's type is the
	 * whole test. A view of an immutable string ({@code make-array :displaced-to}) is a
	 * view of a string in string form made around it ({@code _view_target},
	 * {@link WasmBulkRuntimeBuilder}).
	 * @param w the writer
	 * @param strSlot the local holding the quote-framed {@code TYPE_STRING}
	 * @param identityHash which objects carry the identity-hash slot
	 * @param viewTarget whether it is made as the target of a view of the string, its
	 * flag slot then set ({@code _view_target})
	 */
	static void emitNewStringFormCell(WasmWriter w, int strSlot, IdentitySlots identityHash, boolean viewTarget) {
		// dims = [the character count]
		get(w, strSlot);
		WasmEmitHelper.emitStrCharCountCall(w);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		i32(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		// meta = (null . (flag . i31 0)), the flag null but for a view's target
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		if (viewTarget) {
			i32(w, 1);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		else {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		}
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		WasmEmitHelper.emitNewCons(w, identityHash);
		WasmEmitHelper.emitNewCons(w, identityHash);
		// (meta . string), then (dims . that), then the cell, whose vector fields are
		// null: it has no storage of its own
		get(w, strSlot);
		WasmEmitHelper.emitNewCons(w, identityHash);
		WasmEmitHelper.emitNewCons(w, identityHash);
		WasmEmitHelper.emitNewCell(w, identityHash);
	}

	// The fresh character vector over a buckets array of TYPE_CHAR elements, left on the
	// stack: no fill pointer, not adjustable (WasmBulkRuntimeBuilder.CHARVEC_OF).
	static void emitFreshCharVecCellFromBuckets(WasmWriter w, int bucketsSlot) {
		get(w, bucketsSlot);
		call(w, WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.CHARVEC_OF);
	}

	private static void structGet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	private static void structSet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	// br_on_cast_fail 0 (ref null eq) (ref type): the operand cast on the stack, or the
	// branch to the innermost block taken with it as it was.
	private static void brOnCastFail(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01); // the operand nullable, the cast not
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ);
		w.writeHeapType(type);
	}

	// call <index> -- a fixed runtime helper (indices below FX_FUNC_LAST never shift).
	private static void call(WasmWriter w, int index) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(index);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void get(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	// Casts the (ref null eq) on the stack to TYPE_CONS and reads car (0) or cdr (1).
	private static void consGet(WasmWriter w, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(field);
	}

}
