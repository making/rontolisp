package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * What {@code _getenv} and {@code _argv} share: the strings a WASI host hands over in two
 * calls -- how many there are and the bytes they take, then an array of pointers and the
 * NUL-terminated strings they point at.
 *
 * <p>
 * Array and strings are staged above {@code HEAP_PTR} without advancing it, as every
 * transient string is ({@code .kb/wasm-gc-strings.md}): nothing between the host's call
 * and the last string read takes linear memory. They get the size the host said, the
 * memory grown to hold them, and one byte of the program's own in front of the first
 * string, so that a string is framed where it stands: its quotes are written over the
 * byte in front of it and over its NUL.
 */
final class WasmHostStrings {

	private static final int QUOTE = 0x22;

	private WasmHostStrings() {
	}

	/**
	 * Emits the two host calls.
	 * @param w the writer
	 * @param sizesGetFunc the function answering the count and the byte size
	 * @param getFunc the function writing the pointers and the strings
	 * @param ptrs the i32 local to hold the address of the first pointer
	 * @param end the i32 local to hold the address past the last one
	 */
	static void emitFetch(WasmWriter w, int sizesGetFunc, int getFunc, int ptrs, int end) {
		i32(w, WasmLispCompiler.ENV_COUNT_ADDR);
		i32(w, WasmLispCompiler.ENV_BUFSIZE_ADDR);
		call(w, sizesGetFunc);
		w.write(Instruction.DROP);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			// ptrs = align4(HEAP_PTR) ; end = ptrs + 4 * count
			load(w, WasmLispCompiler.HEAP_PTR_ADDR);
			i32(w, 3);
			w.write(Instruction.I32_ADD);
			i32(w, -4);
			w.write(Instruction.I32_AND);
			teeLocal(w, ptrs);
			load(w, WasmLispCompiler.ENV_COUNT_ADDR);
			i32(w, 2);
			w.write(Instruction.I32_SHL);
			w.write(Instruction.I32_ADD);
			teeLocal(w, end);
			// the byte in front of the first string, then the strings
			load(w, WasmLispCompiler.ENV_BUFSIZE_ADDR);
			w.write(Instruction.I32_ADD);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
		});
		getLocal(w, ptrs);
		getLocal(w, end);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		call(w, getFunc);
		w.write(Instruction.DROP);
	}

	/**
	 * Emits the string standing behind the byte at {@code at} as a fresh Lisp string on
	 * the stack. That byte and the string's NUL become its quotes and stay so.
	 * @param w the writer
	 * @param at the i32 local holding the address of the byte in front of the string
	 * @param nul an i32 local, left holding the address of the string's NUL
	 */
	static void emitString(WasmWriter w, int at, int nul) {
		storeByte(w, at, QUOTE);
		getLocal(w, at);
		setLocal(w, nul);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, nul);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		teeLocal(w, nul);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END);
		storeByte(w, nul, QUOTE);
		// _str_fresh(at, nul + 1 - at)
		getLocal(w, at);
		getLocal(w, nul);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, at);
		w.write(Instruction.I32_SUB);
		WasmEmitHelper.emitStrFreshCall(w);
	}

	/**
	 * Emits the loop consing every string {@link #emitFetch} brought onto the list in
	 * {@code acc}, the last one first, so the list has the host's order.
	 * @param w the writer
	 * @param ptrs the i32 local holding the address of the first pointer
	 * @param end the i32 local holding the address past the last one; it ends as
	 * {@code ptrs}
	 * @param at an i32 local
	 * @param nul an i32 local
	 * @param acc the local holding the list, nil at the start
	 * @param identityHash whether the module's conses carry the identity-hash slot
	 */
	static void emitList(WasmWriter w, int ptrs, int end, int at, int nul, int acc, boolean identityHash) {
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, end);
		getLocal(w, ptrs);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		getLocal(w, end);
		i32(w, 4);
		w.write(Instruction.I32_SUB);
		teeLocal(w, end);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, at);
		emitString(w, at, nul);
		getLocal(w, acc);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, acc);
		// the string in front of this one, still to be read, ends at that byte
		storeByte(w, at, 0);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * The body of a helper with no host to ask, which answers nil: the helper's index is
	 * fixed, so there must be one.
	 * @return the encoded body
	 */
	static byte[] buildStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.END);
		return body.toByteArray();
	}

	private static void storeByte(WasmWriter w, int address, int value) {
		getLocal(w, address);
		i32(w, value);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
	}

	private static void load(WasmWriter w, int address) {
		i32(w, address);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

	private static void getLocal(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void setLocal(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void teeLocal(WasmWriter w, int slot) {
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void call(WasmWriter w, int func) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(func);
	}

}
