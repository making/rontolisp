package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;

/**
 * Whether a value is one of a few literal characters, as an i32 truth value: what
 * {@code (member x '(#\a #\b))}, {@code (find x "ab")} and an {@code or} of {@code eql}s
 * of a variable with literals ask in a test. No character is made, and neither a list nor
 * a string is walked: the code is read once and compared with each of the set's, or, for
 * codes that stand near each other, is the bit of a mask ({@code .kb/eq-numbers.md}, "A
 * set of characters").
 */
final class WasmCharacterSet {

	/** The codes a mask of the size levels' {@code _chr_in} covers. */
	private static final int NARROW = Integer.SIZE;

	/** The codes a mask in line covers, from a multiple of as many. */
	private static final int WIDE = Long.SIZE;

	/** The most tests a set may take in line in place of a walk over a string of it. */
	private static final int MAX_TESTS = 8;

	/**
	 * The bytes of a call of {@code %position-runtime} but its string's, counted short.
	 */
	private static final int FIND_BYTES = 16;

	private WasmCharacterSet() {
	}

	/**
	 * Whether a {@code find} in a literal string is to be tested so: in a few tests, at
	 * the size levels in no more bytes than the string and the call that walks it.
	 * @param string the characters looked in
	 * @param ctx the compilation context
	 * @return whether {@link #emitTest} is to take their codes
	 */
	static boolean replacesWalk(String string, WasmLispCompiler.Ctx ctx) {
		boolean size = ctx.optimize.prefersSizeOverSpeed();
		List<int[]> windows = windows(string.codePoints().toArray(), size);
		if (!size) {
			return windows.size() <= MAX_TESTS;
		}
		int bytes = 0;
		for (int[] window : windows) {
			// the item, the code, the mask, the call and the or
			bytes += 2 + 1 + WasmKeyDispatchCompiler.signedLebBytes(window[0]) + 2 + 1;
			bytes += window.length > 1 ? 1 + WasmKeyDispatchCompiler.signedLebBytes((int) mask(window, window[0])) : 0;
		}
		return bytes <= FIND_BYTES + string.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
	}

	/**
	 * The operand is a character of one of {@code codes}, as an i32 truth value (the
	 * complement when {@code negated}). Not in state-machine mode, whose resume bodies
	 * declare no i64 scratch local.
	 * @param operand the form to compile
	 * @param codes the codes, in any order, one given twice counting once
	 * @param ctx the compilation context
	 * @param negated whether to answer the complement
	 */
	static void emitTest(LispVal operand, int[] codes, WasmLispCompiler.Ctx ctx, boolean negated) {
		int item = WasmExprCompiler.plainLocalSlot(operand, ctx);
		if (item < 0) {
			item = ctx.allocTemp();
			WasmExprCompiler.compileExpr(operand, ctx);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(item);
		}
		if (codes.length == 0) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(0);
		}
		else if (ctx.optimize.prefersSizeOverSpeed()) {
			emitCalls(item, windows(codes, true), ctx);
		}
		else {
			emitInLine(item, windows(codes, false), ctx);
		}
		if (negated) {
			ctx.writer.write(Instruction.I32_EQZ);
		}
	}

	// A call a window: of _chr_is for one code, of _chr_in for more.
	private static void emitCalls(int item, List<int[]> windows, WasmLispCompiler.Ctx ctx) {
		for (int i = 0; i < windows.size(); i++) {
			int[] window = windows.get(i);
			int function = WasmBulkRuntimeBuilder.CHARACTER_IS;
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(item);
			WasmEmitHelper.number(ctx, window[0]);
			if (window.length > 1) {
				WasmEmitHelper.number(ctx, (int) mask(window, window[0]));
				function = WasmBulkRuntimeBuilder.CHARACTER_IN;
			}
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_BULK_BASE + function);
			if (i > 0) {
				ctx.writer.write(Instruction.I32_OR);
			}
		}
	}

	// ref.test $char; if (result i32) the code, a comparison or a mask a window; else 0.
	private static void emitInLine(int item, List<int[]> windows, WasmLispCompiler.Ctx ctx) {
		int savedI64Locals = ctx.nextI64Local;
		int code = ctx.allocI64Temp();
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(item);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		ctx.writer.write(Instruction.IF);
		ctx.writer.write(Type.I32);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(item);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
		ctx.writer.writeUnsignedLeb128(0);
		ctx.writer.write(Instruction.I64_EXTEND_U_I32);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(code);
		for (int i = 0; i < windows.size(); i++) {
			int[] window = windows.get(i);
			if (window.length == 1) {
				getCode(ctx, code);
				i64Const(ctx, window[0]);
				ctx.writer.write(Instruction.I64_EQ);
			}
			else {
				// a shift counts modulo 64, so the code is the bit's place as it is;
				// what is outside the window differs from its start in a higher bit
				int start = window[0] & -WIDE;
				i64Const(ctx, mask(window, start));
				getCode(ctx, code);
				ctx.writer.write(Instruction.I64_SHR_U);
				ctx.writer.write(Instruction.I32_WRAP_I64);
				getCode(ctx, code);
				if (start != 0) {
					i64Const(ctx, start);
					ctx.writer.write(Instruction.I64_XOR);
				}
				i64Const(ctx, WIDE);
				ctx.writer.write(Instruction.I64_LT_U);
				ctx.writer.write(Instruction.I32_AND);
			}
			if (i > 0) {
				ctx.writer.write(Instruction.I32_OR);
			}
		}
		ctx.writer.write(Instruction.ELSE);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(0);
		ctx.writer.write(Instruction.END);
		ctx.nextI64Local = savedI64Locals;
	}

	private static void getCode(WasmLispCompiler.Ctx ctx, int code) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(code);
	}

	private static void i64Const(WasmLispCompiler.Ctx ctx, long value) {
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(value);
	}

	/**
	 * The codes, ascending, in the windows a test asks for: one code, or those a mask
	 * covers, where a mask is no more bytes than a comparison a code.
	 */
	private static List<int[]> windows(int[] codes, boolean size) {
		int[] sorted = Arrays.stream(codes).sorted().distinct().toArray();
		List<int[]> windows = new ArrayList<>();
		for (int from = 0; from < sorted.length;) {
			int end = size ? sorted[from] + NARROW : (sorted[from] & -WIDE) + WIDE;
			int to = from + 1;
			while (to < sorted.length && sorted[to] < end) {
				to++;
			}
			int[] window = Arrays.copyOfRange(sorted, from, to);
			if (size || window.length > 3) {
				windows.add(window);
			}
			else {
				for (int code : window) {
					windows.add(new int[] { code });
				}
			}
			from = to;
		}
		return windows;
	}

	private static long mask(int[] window, int start) {
		long mask = 0;
		for (int code : window) {
			mask |= 1L << (code - start);
		}
		return mask;
	}

}
