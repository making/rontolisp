package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;

/**
 * Compiles the internal {@code %fixed-decimal} built-in function -- what {@code format}'s
 * {@code ~F} and {@code ~$} lower to -- as one call to the {@code _fixed_dec} runtime
 * helper ({@link WasmFixedDecimalRuntimeBuilder}), and its {@code %shortest-decimal} twin
 * as one to {@code _shortest_dec}.
 *
 * <p>
 * The helper takes the four arguments boxed and does its own coercions, so the whole
 * directive costs a call and four argument pushes at the site. That is the point of it:
 * the numeric type ladders live in the shared function instead of being inlined once per
 * generic operation per directive.
 */
final class WasmFixedDecimalCompiler {

	private WasmFixedDecimalCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (args.size() != 5) {
			throw new UnsupportedOperationException("%fixed-decimal expects 4 arguments, got " + (args.size() - 1));
		}
		for (int i = 1; i <= 4; i++) {
			WasmExprCompiler.compileExpr(args.get(i), ctx);
		}
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_FIXED_DEC);
	}

	static void compileShortest(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (args.size() != 3) {
			throw new UnsupportedOperationException("%shortest-decimal expects 2 arguments, got " + (args.size() - 1));
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		WasmEmitHelper.castI31GetS(ctx.writer);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_SHORTEST_DEC);
	}

	/**
	 * Compiles {@code %double-text} or {@code %single-text}: the runtime function over
	 * the number unboxed.
	 */
	static void compileText(LispCons cons, WasmLispCompiler.Ctx ctx, boolean single) {
		List<LispVal> args = cons.toList();
		if (args.size() != 2) {
			throw new UnsupportedOperationException(
					(single ? "%single-text" : "%double-text") + " expects 1 argument, got " + (args.size() - 1));
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_FLOAT);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_FLOAT);
		ctx.writer.writeUnsignedLeb128(0);
		if (single) {
			ctx.writer.write(Instruction.F32_DEMOTE_F64);
		}
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(single ? WasmLispCompiler.FUNC_F32_TEXT : WasmLispCompiler.FUNC_F64_TEXT);
	}

}
