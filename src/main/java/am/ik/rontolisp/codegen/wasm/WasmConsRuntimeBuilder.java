package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Builds {@code _car} / {@code _cdr} ({@code FUNC_CAR} / {@code FUNC_CDR}): the
 * nil-passing cons field readers, {@code ((ref null eq) list) -> (ref null eq)}. The body
 * is exactly the shape a {@code car}/{@code cdr} site emits inline -- nil is returned
 * as-is, a cons yields its field, anything else traps on the cast -- so a site that calls
 * it instead answers byte for byte what the inline spelling answered
 * ({@code .kb/cons-access-runtime.md}). {@code _nthcdr_step} ({@code FUNC_NTHCDR_STEP})
 * is {@code _cdr} once more, under {@code NTHCDR}'s name.
 */
final class WasmConsRuntimeBuilder {

	private WasmConsRuntimeBuilder() {
	}

	/**
	 * The body of {@code _car} (field 0) or {@code _cdr} (field 1); signature
	 * {@code TYPE_CALLABLE_BASE + 0}. Outside EH mode it is the inline shape, whose cast
	 * traps on a value that is no list. In EH mode it is CHECKED: a cons yields its
	 * field, nil itself, and anything else stores {@code car}'s / {@code cdr}'s operator
	 * id in the register and lands in {@code _type_err_list}, which never returns -- the
	 * slow path every checked inline site leaves for
	 * ({@code WasmEmitHelper.emitCheckedConsField}), so the id is the function's own.
	 * @param field the cons field the function reads
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @param operatorId the operator table's row for {@code CAR}/{@code CDR}/
	 * {@code NTHCDR}, 0 when the program does not spell it (the report is unnamed then)
	 * @return the code entry
	 */
	static byte[] buildFieldBody(int field, int operatorGlobal, int operatorId) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals: the one parameter is the list
		if (operatorGlobal < 0) {
			WasmEmitHelper.emitInlineConsField(w, 0, field);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		WasmEmitHelper.emitCheckedConsField(w, field, () -> {
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF);
			w.writeRefType(true, Type.EQ);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			w.write(Instruction.ELSE);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(operatorId);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(operatorGlobal);
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_LIST);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
		});
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * The body of {@code _nthcdr} ({@code FUNC_NTHCDR}), {@code ((ref null eq) count,
	 * (ref null eq) list) -> (ref null eq)}: the count read into a raw local
	 * ({@link #emitNthcdrCount}), refused when negative, and the walk.
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @param operatorId the operator table's row for {@code NTHCDR}
	 * @param unsignedByte the interned name of the type a negative count is not of, or
	 * null where no landing exists or names the operator: nothing negative passes unnamed
	 * @return the code entry
	 */
	static byte[] buildNthcdrBody(int operatorGlobal, int operatorId,
			WasmLispCompiler.StringTable.@Nullable StringEntry unsignedByte) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		boolean wide = operatorGlobal < 0;
		w.write(1, 1, wide ? Type.I64 : Type.I32);
		w.write(Instruction.GET_LOCAL, 0);
		emitNthcdrCount(w, wide, operatorGlobal, operatorId);
		w.write(Instruction.SET_LOCAL, 2);
		// A negative count is NTHCDR's UNSIGNED-BYTE type-error in EH mode; outside it
		// the trap. The signed read keeps it negative.
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(2);
		w.write(wide ? Instruction.I64_CONST : Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(wide ? Instruction.I64_LT_S : Instruction.I32_LT_S);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (operatorGlobal >= 0 && unsignedByte != null) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(operatorId);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(operatorGlobal);
			w.write(Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(unsignedByte.offset());
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(unsignedByte.length());
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_BUILD);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_OF);
			w.write(Instruction.UNREACHABLE);
		}
		else {
			w.write(Instruction.UNREACHABLE);
		}
		w.write(Instruction.END);
		emitNthcdrWalk(w, 1, wide, () -> w.write(2), operatorGlobal, operatorId);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Replaces the boxed count on the stack by the raw one the walk runs down. In EH mode
	 * it is checked to be an integer (else the operator's type-error) and read through
	 * the double it is, signed: a negative count stays negative (the caller refuses it,
	 * {@link #buildNthcdrBody}), and one past the raw type, which is past every list,
	 * saturates to that type's extreme. Outside EH mode {@code _int_val} reads it,
	 * signed, and a value that is no integer, or one past an {@code i64}, traps.
	 * @param w the writer
	 * @param wide whether the raw count is an {@code i64}, else an {@code i32}, which
	 * only EH mode can ask for
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @param operatorId the operator table's row for the operator
	 */
	static void emitNthcdrCount(WasmWriter w, boolean wide, int operatorGlobal, int operatorId) {
		if (operatorGlobal < 0) {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INT_VAL);
			return;
		}
		WasmEmitHelper.emitIndexCheck(w, operatorId);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_AS_F64);
		w.write(Instruction.MISC_PREFIX, wide ? Instruction.I64_TRUNC_SAT_F64_S : Instruction.I32_TRUNC_SAT_F64_S);
	}

	/**
	 * Emits the walk of an {@code nthcdr} and pushes what it answers: {@code cdr} of the
	 * list in a local as many times as a raw counter says ({@link #emitNthcdrCount}). Nil
	 * ends it. A value met on the way that is no list traps on its cast, or in EH mode is
	 * the operator's type-error.
	 * @param w the writer
	 * @param list the local that holds the list, which the walk steps
	 * @param wide whether the counter is an {@code i64}, else an {@code i32}
	 * @param left writes the index of the counter's local, which the walk steps
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @param operatorId the operator table's row for the operator
	 */
	static void emitNthcdrWalk(WasmWriter w, int list, boolean wide, Runnable left, int operatorGlobal,
			int operatorId) {
		boolean checked = operatorGlobal >= 0;
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.GET_LOCAL);
		left.run();
		w.write(wide ? Instruction.I64_CONST : Instruction.I32_CONST, 1);
		w.write(wide ? Instruction.I64_SUB : Instruction.I32_SUB);
		w.write(Instruction.TEE_LOCAL);
		left.run();
		// An unsigned counter ends below 0 at -1, and only there.
		w.write(wide ? Instruction.I64_CONST : Instruction.I32_CONST, checked ? 0x7F : 0);
		if (checked) {
			w.write(wide ? Instruction.I64_EQ : Instruction.I32_EQ);
		}
		else {
			w.write(wide ? Instruction.I64_LT_S : Instruction.I32_LT_S);
		}
		w.write(Instruction.BR_IF, 1);
		if (checked) {
			w.write(Instruction.BLOCK);
			w.writeRefType(true, Type.EQ);
		}
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(list);
		w.write(Instruction.BR_ON_NULL, checked ? 2 : 1);
		if (checked) {
			w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
			w.write(0); // neither the operand nor the cast nullable
			w.writeUnsignedLeb128(0);
			w.writeHeapType(Type.EQ);
		}
		else {
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		}
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1); // cdr
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(list);
		w.write(Instruction.BR, checked ? 1 : 0);
		if (checked) {
			w.write(Instruction.END);
			WasmEmitHelper.emitListTypeError(w, operatorGlobal, operatorId);
		}
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(list);
	}

	/** Emits {@code call FUNC_CAR} / {@code call FUNC_CDR} for the value on the stack. */
	static void emitCall(WasmWriter w, int field) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(field == 0 ? WasmLispCompiler.FUNC_CAR : WasmLispCompiler.FUNC_CDR);
	}

}
