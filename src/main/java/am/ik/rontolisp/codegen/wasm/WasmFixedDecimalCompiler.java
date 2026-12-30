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

}
