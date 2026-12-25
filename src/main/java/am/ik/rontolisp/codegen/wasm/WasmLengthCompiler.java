package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Compiles the {@code length} built-in. A string returns its character count via
 * {@code _str_char_count} (a UTF-8 walk of the byte data between the two surrounding
 * quotes, counting one per lead byte); a vector (rank-1 array) returns its element count;
 * any other argument is treated as a list and its cons cells are counted (Common Lisp
 * sequences). A symbol (which shares the string struct representation but lacks the
 * leading quote), a hash table, any other non-list and a dotted list's tail are no
 * sequence: {@code LENGTH}'s type-error in EH mode, a trap outside it. A rank-2 array is
 * not a sequence and signals the same type-error. An array and a hash table are both
 * {@code TYPE_CELL} boxes; the header's car distinguishes them (a bucket array for an
 * array, an i31 count for a hash table). A packed float vector ({@code TYPE_FARRAY}): a
 * rank-1 one yields its {@code dims[0]}, a higher-rank one signals the same type-error.
 *
 * <p>
 * The dispatch is ONE shared function, {@code _seq_len}
 * ({@link WasmLispCompiler#FUNC_SEQ_LEN}, built by {@link #buildSeqLenBody}), rather than
 * the ~300-byte ladder every site used to inline -- the zlib module carried 66 copies,
 * 13.6% of its bytes ({@code .kb/wasm-shared-coercion.md} is the precedent, and the JVM
 * backend's {@code _length} was already out of line). A site whose argument's
 * representation {@code DeclaredArrayTypes} already pins to a packed integer vector keeps
 * its direct {@code array.len} and never calls; one it pins to the general kind reads the
 * vector's cell inline at the speed levels and calls for anything else.
 */
final class WasmLengthCompiler {

	private WasmLengthCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		// A declared packed integer vector's length is its array.len, with the same
		// trapping ref.cast as the declared accessors (.kb/declarations-type-checks.md)
		// -- rank-1 by construction, no fill pointer possible, so no dispatch is needed.
		// Not where nil may stand in for it, whose length is 0: the general arm's miss
		// answers that.
		am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin pin = WasmArrayCompiler.arrayPinOfExpr(args.get(1), ctx);
		am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind kind = pin == null ? null : pin.kind();
		am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind vector = pin == null ? null : pin.arrayKind();
		if (vector != null && vector.packedIntWidth() != 0) {
			int type = WasmArrayCompiler.intArrType(vector.packedIntWidth());
			int viewed = WasmPackedViews.slotOf(args.get(1), ctx);
			if (viewed >= 0) {
				WasmPackedViews.push(ctx, viewed, type);
			}
			else {
				WasmExprCompiler.compileExpr(args.get(1), ctx);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
				ctx.writer.writeHeapType(type);
			}
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		emitLength(ctx, kind == am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind.GENERAL);
	}

	/**
	 * The length of the value on the stack, as an i31: {@code _seq_len}'s, behind the
	 * inline read of a general vector's at the speed levels where {@code vector} says the
	 * value mostly is one.
	 */
	static void emitLength(WasmLispCompiler.Ctx ctx, boolean vector) {
		if (vector && WasmIntFusionCompiler.speedTradesEnabled(ctx) && ctx.asyncResume == null) {
			emitGeneralVectorLength(ctx);
			return;
		}
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
	}

	/**
	 * The length of the value on the stack at a site that knows it for a general array,
	 * at the speed levels: a cell naming its meta cons -- a rank-1 vector with storage of
	 * its own ({@link WasmLispCompiler#CELL_STORAGE_FIELD}) -- answers inline, the fill
	 * pointer or the storage's own length behind the one cast; anything else is
	 * {@code _seq_len}'s, which is what checks and reports. Not every site: the arm is
	 * some 60 B where the call is 3, and a length is mostly asked of a list or a string.
	 */
	private static void emitGeneralVectorLength(WasmLispCompiler.Ctx ctx) {
		WasmWriter w = ctx.writer;
		int valSlot = ctx.allocTemp();
		int fpSlot = ctx.allocTemp();
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(valSlot);
		// block $done (result eqref) { block $miss { block $cast (result eqref) {
		// test; length; br $done } drop } _seq_len }: a failed cast leaves through
		// $cast with the value it refused, a cell with no meta cons through $miss.
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ.code());
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ.code());
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01); // the operand nullable, the cast not
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ.code());
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.TEE_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(WasmLispCompiler.CELL_META_FIELD);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitVectorLength(w, () -> {
			w.write(Instruction.GET_LOCAL);
			ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.CELL);
		}, fpSlot);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(valSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
		w.write(Instruction.END);
	}

	// The length of a cell that names its meta cons, as an i31: the fill pointer when
	// the cons carries one, else the storage's own length. pushCell pushes the cell as a
	// (ref null TYPE_CELL); fpSlot is a (ref null eq) scratch.
	private static void emitVectorLength(WasmWriter w, Runnable pushCell, int fpSlot) {
		pushCell.run();
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(WasmLispCompiler.CELL_META_FIELD);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(fpSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fpSlot);
		w.write(Instruction.ELSE);
		pushCell.run();
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(WasmLispCompiler.CELL_STORAGE_FIELD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END);
	}

	/**
	 * Builds {@code _seq_len} ({@link WasmLispCompiler#FUNC_SEQ_LEN}): the generic
	 * sequence-length dispatch over its single parameter, answering an i31-boxed count.
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * {@code TYPE_CALLABLE_BASE + 0})
	 */
	static byte[] buildSeqLenBody(int operatorGlobal, int operatorId) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// Two scratch (ref null eq) locals: slot 1 holds the dims array of whichever
		// array branch runs, slot 2 the fill pointer / the list-walk counter. The
		// parameter (slot 0) is the value, reused as the list-walk cursor. Slot 3 is the
		// value as a cell.
		w.write(2);
		w.write(2);
		w.writeRefType(true, Type.EQ.code());
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_CELL);
		int valSlot = 0;
		int dimsSlot = 1;
		int fpSlot = 2;
		int cellSlot = 3;

		// The arms are tested in the order of what a length is most often asked of and
		// what it costs there: a general vector first, whose answer is a field read and
		// whose test the others only delayed; then a list, whose walk dwarfs the tests;
		// then the packed arrays and the string. The representations are disjoint, so
		// the order decides nothing but that.
		// An array and a hash table are both TYPE_CELL boxes holding a header cons. They
		// are told apart by the header's car: an array's car is the dims bucket array, a
		// hash table's car is an i31 count.
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		// A rank-1 vector with storage of its own names its meta cons in the cell
		// (WasmLispCompiler.CELL_STORAGE_FIELD): the fill pointer, else the
		// storage's own length, and no walk of the header.
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(cellSlot);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(WasmLispCompiler.CELL_META_FIELD);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		emitVectorLength(w, () -> get(w, cellSlot), fpSlot);
		w.write(Instruction.ELSE);
		// dims = car(header) where header = cell.field0, kept in fpSlot for the fill
		// pointer's read below
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0); // header cons
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(fpSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0); // car
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(dimsSlot);
		// if (car is a bucket array) it is an array
		get(w, dimsSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		// array: a vector (rank 1) has dims length 1; otherwise it is not a sequence.
		get(w, dimsSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		// rank 1: the fill pointer when the meta cons carries one (the effective
		// length), else dims[0] (both already i31s). meta = (cadr header), see
		// WasmArrayCompiler.
		get(w, fpSlot); // the header cons
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1); // (meta . data)
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0); // meta
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0); // fill pointer or null
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(fpSlot);
		get(w, fpSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		get(w, fpSlot);
		w.write(Instruction.ELSE);
		get(w, dimsSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		// rank 2+: not a sequence.
		emitNotSequence(w, valSlot, operatorGlobal, operatorId);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		// hash table: not a sequence.
		emitNotSequence(w, valSlot, operatorGlobal, operatorId);
		w.write(Instruction.END);
		w.write(Instruction.END); // no meta cons in the cell
		w.write(Instruction.ELSE);
		// A list: a cons or nil. Count cons cells until the value is no longer a cons,
		// which must be nil -- a dotted list's tail is no sequence. The counter reuses
		// fpSlot; the cursor is the parameter itself.
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		get(w, valSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		int countSlot = fpSlot;
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(countSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1); // break to $exit
		// count = count + 1
		get(w, countSlot);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(countSlot);
		// val = cdr(val)
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1); // cdr
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(valSlot);
		w.write(Instruction.BR, 0); // continue loop
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		get(w, valSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitNotSequence(w, valSlot, operatorGlobal, operatorId);
		w.write(Instruction.END);
		get(w, countSlot);
		w.write(Instruction.ELSE);

		// A packed float array (TYPE_FARRAY): a rank-1 vector's length is dims[0]; a
		// higher-rank array is not a sequence (like a general rank-n array).
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		// dimsSlot = farray.dims (field 0, held as eq; cast to buckets on each use)
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(dimsSlot);
		// rank != 1 -> not a sequence
		get(w, dimsSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitNotSequence(w, valSlot, operatorGlobal, operatorId);
		w.write(Instruction.END);
		// dims[0] (already an i31)
		get(w, dimsSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.ELSE);

		// A packed integer vector: rank-1 by construction, so its length is array.len.
		WasmArrayCompiler.testIntVector(w, valSlot);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		WasmArrayCompiler.emitPackedIntLen(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.ELSE);

		// if (val is a TYPE_STRING struct)
		get(w, valSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());

		// A string struct or a symbol struct -- distinguish by the leading '"' byte.
		get(w, valSlot);
		WasmEmitHelper.emitStrBytesArray(w);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(34); // '"'
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		// String: character count via a UTF-8 walk (byte data between the two quotes
		// carries the string's content as its UTF-8 encoding, so the byte length and
		// character count can diverge on non-ASCII input).
		get(w, valSlot);
		WasmEmitHelper.emitStrCharCountCall(w);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.ELSE);
		// Symbol: not a sequence.
		emitNotSequence(w, valSlot, operatorGlobal, operatorId);
		w.write(Instruction.END);

		w.write(Instruction.ELSE);
		// Anything else is no sequence.
		emitNotSequence(w, valSlot, operatorGlobal, operatorId);
		w.write(Instruction.END); // string if
		w.write(Instruction.END); // packed integer vector if
		w.write(Instruction.END); // packed farray if
		w.write(Instruction.END); // list if
		w.write(Instruction.END); // array/hash-table if
		w.write(Instruction.END); // function body
		return out.toByteArray();
	}

	/**
	 * Emits the no-sequence exit: in EH mode {@code LENGTH}'s type-error
	 * ({@code _type_err_list} under its row, whose type is {@code SEQUENCE}), then
	 * {@code unreachable} -- the only exit outside EH mode.
	 */
	private static void emitNotSequence(WasmWriter w, int valSlot, int operatorGlobal, int operatorId) {
		if (operatorGlobal >= 0) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(operatorId);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(operatorGlobal);
			get(w, valSlot);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_LIST);
		}
		w.write(Instruction.UNREACHABLE);
	}

	private static void get(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

}
