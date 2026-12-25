package am.ik.rontolisp.codegen.jvm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;

/**
 * Compiles the {@code isqrt} built-in: the exact integer square root (floor of the real
 * square root) computed via {@code BigInteger.sqrt()}, of a value checked to be an
 * integer that is not negative.
 */
final class JvmIsqrtCompiler {

	private JvmIsqrtCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		JvmExprCompiler.compileExpr(LispMacroExpander.checkedCountOf(args.get(1), LispNames.ISQRT), ctx, className);
		JvmEmitHelper.toBigInteger(ctx);
		ctx.body.invokevirtual(JvmEmitHelper.bigIntegerMethod(ctx, "sqrt", "()Ljava/math/BigInteger;"));
		JvmEmitHelper.normalizeBigInteger(ctx);
	}

}
