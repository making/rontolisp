package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds the {@code _getenv} runtime helper for WASM Preview 1:
 * {@code ((ref null eq) name) -> (ref null eq)}. It scans the entries
 * {@code environ_sizes_get} / {@code environ_get} hand over ({@link WasmHostStrings}) for
 * {@code NAME=} and returns the value as a fresh heap string (with the surrounding quotes
 * rontolisp strings carry), or {@code nil} when the variable is unset. A
 * {@code --component} program never calls it: its {@code %host-getenv} is the spliced
 * {@code environment.lisp} defun.
 *
 * <p>
 * Called with a NIL name the helper answers the whole environment instead, as a list of
 * {@code "NAME=value"} strings (the {@code %host-environ} primitive). That arm is built
 * only for a program that references the primitive; a module that does gets one helper
 * answering both, rather than a function slot every module would carry.
 */
final class WasmGetenvRuntimeBuilder {

	private static final int NAME = 0; // param: the variable name (a string struct)

	private static final int PTRS = 1; // the next entry's pointer

	private static final int END = 2; // past the last entry's pointer

	private static final int AT = 3; // the byte in front of an entry, then of its value

	private static final int J = 4;

	private static final int LAST = 5; // the index of the name's closing quote

	private static final int NAME_ARR = 6; // the name string's $str_bytes data array

	private static final int ACC = 7; // the listing arm's list built so far

	private static final int EQUALS = 0x3d; // '='

	private WasmGetenvRuntimeBuilder() {
	}

	/**
	 * The helper's body.
	 * @param listing whether a NIL name answers the whole environment (the program
	 * references {@code %host-environ})
	 * @param identityHash whether the module's conses carry the identity-hash slot
	 * @return the encoded function body
	 */
	static byte[] build(boolean listing, boolean identityHash) {
		final ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		final WasmWriter w = new WasmWriter(body);

		// 5 i32 locals (1..5) + the name's $str_bytes (6) + the listing's list (7).
		w.write(listing ? 3 : 2);
		w.writeUnsignedLeb128(5);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		if (listing) {
			w.writeUnsignedLeb128(1);
			w.writeRefType(true, Type.EQ.code());
		}

		WasmHostStrings.emitFetch(w, WasmLispCompiler.FUNC_ENVIRON_SIZES_GET, WasmLispCompiler.FUNC_ENVIRON_GET, PTRS,
				END, AT);
		if (listing) {
			getLocal(w, NAME);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, 0x40);
			WasmHostStrings.emitList(w, PTRS, END, AT, J, ACC, identityHash);
			getLocal(w, ACC);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
		}

		// The name's bytes stand between its quotes, at 1 .. last - 1.
		getLocal(w, NAME);
		WasmEmitHelper.emitStrBytesArray(w);
		setLocal(w, NAME_ARR);
		getLocal(w, NAME);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(1);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, LAST);

		w.write(Instruction.LOOP, 0x40); // $entry
		getLocal(w, PTRS);
		getLocal(w, END);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		// at = the byte in front of the entry ; ptrs += 4 ; j = 0
		getLocal(w, PTRS);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, AT);
		getLocal(w, PTRS);
		i32(w, 4);
		w.write(Instruction.I32_ADD);
		setLocal(w, PTRS);
		i32(w, 0);
		setLocal(w, J);
		w.write(Instruction.LOOP, 0x40); // $byte
		// j++ ; the entry's byte is the name's, or '=' where the name has its closing
		// quote; else on to the next entry
		getLocal(w, AT);
		getLocal(w, J);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(J);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, EQUALS);
		getLocal(w, NAME_ARR);
		getLocal(w, J);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		getLocal(w, J);
		getLocal(w, LAST);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.SELECT);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 2); // $entry
		getLocal(w, J);
		getLocal(w, LAST);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 0); // $byte
		w.write(Instruction.END);
		// the value stands behind the '='
		getLocal(w, AT);
		getLocal(w, LAST);
		w.write(Instruction.I32_ADD);
		setLocal(w, AT);
		WasmHostStrings.emitString(w, AT, J);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.END);
		return body.toByteArray();
	}

	private static void getLocal(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void setLocal(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

}
