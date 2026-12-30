package am.ik.rontolisp.codegen.jvm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;

/**
 * Compiles the internal {@code %fixed-decimal} built-in function -- what {@code format}'s
 * {@code ~F} and {@code ~$} lower to -- as one call to the generated {@code _fixdec}
 * helper ({@link JvmNumericRuntimeBuilder#FIXED_DEC}). The helper does the coercions
 * itself, so the call site is the four argument expressions and nothing else. Its
 * {@code %shortest-decimal} twin is a call of {@code _shortdec} the same way.
 */
final class JvmFixedDecimalCompiler {

	private JvmFixedDecimalCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (args.size() != 5) {
			throw new UnsupportedOperationException("%fixed-decimal expects 4 arguments, got " + (args.size() - 1));
		}
		for (int i = 1; i <= 4; i++) {
			JvmExprCompiler.compileExpr(args.get(i), ctx, className);
		}
		ctx.body.invokestatic(ctx.numOp(JvmNumericRuntimeBuilder.FIXED_DEC));
	}

	static void compileShortest(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (args.size() != 3) {
			throw new UnsupportedOperationException("%shortest-decimal expects 2 arguments, got " + (args.size() - 1));
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		JvmExprCompiler.compileExpr(args.get(2), ctx, className);
		ctx.body.invokestatic(ctx.numOp(JvmNumericRuntimeBuilder.SHORTEST_DEC));
	}

}
