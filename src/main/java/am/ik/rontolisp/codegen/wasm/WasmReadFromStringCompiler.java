package am.ik.rontolisp.codegen.wasm;

import am.ik.rontolisp.LispCons;
import am.ik.wasm.Instruction;

/**
 * Compiles the one-argument {@code read-from-string} (a call passing more than the string
 * is the prelude {@code %read-from-string-full},
 * {@code LispMacroExpander.expandReadFromString}), which arrives as
 * {@code %read-from-string-raw} inside
 * {@code LispMacroExpander.expandReadFromStringFailure}: that lowering reads
 * {@code %read-failure} after the parse and signals over malformed text. The parse is
 * {@code _read_str} ({@link WasmReadRuntimeBuilder#buildReadStrBody}).
 */
final class WasmReadFromStringCompiler {

	private WasmReadFromStringCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		emitText(cons, ctx);
		emitRead(ctx);
	}

	/**
	 * Compiles {@code (%read-from-string-end s)} -- the stop index
	 * {@code read-from-string} answers as its SECOND value, emitted only by the
	 * multiple-value lowering of a {@code read-from-string} producer. The datum is parsed
	 * and dropped; the answer is how many CHARACTERS the reader's cursor moved over: the
	 * bytes between the string's start and the cursor that are not UTF-8 continuation
	 * bytes ({@code 10xxxxxx}), still where the parse read them. The start rides an i64
	 * scratch local across the parse call, which doubles as the scan pointer afterwards.
	 * @param cons the call form
	 * @param ctx the compilation context
	 */
	static void compileEnd(LispCons cons, WasmLispCompiler.Ctx ctx) {
		emitText(cons, ctx);
		int savedI64Locals = ctx.nextI64Local;
		int ptr = ctx.allocI64Temp();
		int count = ctx.allocI64Temp();
		// ptr = HEAP_PTR + 1, the first byte behind the opening quote
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.HEAP_PTR_ADDR);
		ctx.writer.write(Instruction.I32_LOAD, 0x02, 0x00);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(1);
		ctx.writer.write(Instruction.I32_ADD);
		ctx.writer.write(Instruction.I64_EXTEND_U_I32);
		setI64(ctx, ptr);
		emitRead(ctx);
		ctx.writer.write(Instruction.DROP);
		// CLHS 2.2 / 23.2: read consumes one whitespace byte that terminates the datum --
		// a list and a character literal alike, not only a token -- so advance the
		// cursor past it here (mirroring the frontend lexer's "<=32" byte-level
		// whitespace test) before the characters are counted. This only moves the
		// cursor used by the SECOND value; the datum above was already parsed and
		// dropped.
		// if (cursor < end) { if (byte_at_cursor <= 32) mem[CURSOR] = cursor + 1 }
		loadCursor(ctx);
		loadEnd(ctx);
		ctx.writer.write(Instruction.I32_LT_S);
		ctx.writer.write(Instruction.IF, 0x40);
		curByte(ctx);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(32);
		ctx.writer.write(Instruction.I32_LE_S);
		ctx.writer.write(Instruction.IF, 0x40);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.READ_CURSOR_ADDR);
		loadCursor(ctx);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(1);
		ctx.writer.write(Instruction.I32_ADD);
		ctx.writer.write(Instruction.I32_STORE, 0x02, 0x00);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.END);
		// count = 0; while (ptr < cursor) { count += (byte[ptr] & 0xC0) != 0x80; ptr++ }
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(0);
		setI64(ctx, count);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		ctx.wasmCtrlDepth++;
		ctx.writer.write(Instruction.LOOP, 0x40);
		ctx.wasmCtrlDepth++;
		getI64(ctx, ptr);
		loadCursor(ctx);
		ctx.writer.write(Instruction.I64_EXTEND_U_I32);
		ctx.writer.write(Instruction.I64_GE_U);
		ctx.writer.write(Instruction.BR_IF);
		ctx.writer.writeUnsignedLeb128(1);
		getI64(ctx, ptr);
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(0xC0);
		ctx.writer.write(Instruction.I32_AND);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(0x80);
		ctx.writer.write(Instruction.I32_NE);
		ctx.writer.write(Instruction.I64_EXTEND_U_I32);
		getI64(ctx, count);
		ctx.writer.write(Instruction.I64_ADD);
		setI64(ctx, count);
		getI64(ctx, ptr);
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(1);
		ctx.writer.write(Instruction.I64_ADD);
		setI64(ctx, ptr);
		ctx.writer.write(Instruction.BR);
		ctx.writer.writeUnsignedLeb128(0);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
		getI64(ctx, count);
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.nextI64Local = savedI64Locals;
	}

	private static void getI64(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(slot);
	}

	private static void setI64(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
	}

	/**
	 * Compiles {@code (%read-failure)} -- how the reader's last parse ended
	 * ({@code WasmLispCompiler.READ_FAIL_ADDR}), as a fixnum. Emitted only by
	 * {@code LispMacroExpander.expandReadFromStringFailure}, right after the parse.
	 * @param ctx the compilation context
	 */
	static void compileFailure(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.READ_FAIL_ADDR);
		ctx.writer.write(Instruction.I32_LOAD, 0x02, 0x00);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	// Pushes mem[READ_CURSOR_ADDR].
	private static void loadCursor(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.READ_CURSOR_ADDR);
		ctx.writer.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

	// Pushes mem[READ_END_ADDR].
	private static void loadEnd(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.READ_END_ADDR);
		ctx.writer.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

	// Pushes the byte at the cursor.
	private static void curByte(WasmLispCompiler.Ctx ctx) {
		loadCursor(ctx);
		ctx.writer.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
	}

	// Pushes the text; a mutable character vector normalizes to a string.
	private static void emitText(LispCons cons, WasmLispCompiler.Ctx ctx) {
		WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
		WasmEmitHelper.emitCharvecToStrCall(ctx);
	}

	private static void emitRead(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_STR);
	}

}
