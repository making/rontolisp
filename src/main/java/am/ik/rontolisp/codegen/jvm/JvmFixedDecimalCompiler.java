package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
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

	/**
	 * Compiles {@code %shortest-scientific} or {@code %shortest-general}: the host's own
	 * {@code %e} or {@code %g} of the number with no locale, between the two quotes a
	 * compiled string carries.
	 */
	static void compileFormatted(LispCons cons, JvmLispCompiler.Ctx ctx, String className, String operator) {
		List<LispVal> args = cons.toList();
		if (args.size() != 3) {
			throw new UnsupportedOperationException(operator + " expects 2 arguments, got " + (args.size() - 1));
		}
		boolean general = LispNames.SHORTEST_GENERAL.equals(operator);
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ClassEntry number = ctx.cp.classEntry("java/lang/Number");
		ClassEntry string = ctx.cp.classEntry("java/lang/String");
		ctx.body.aconst_null();
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.checkcast(number)
			.invokevirtual(ctx.cp.methodRef(number, "doubleValue", "()D"))
			.invokestatic(ctx.cp.methodRef(ctx.cp.classEntry("java/lang/Double"), "valueOf", "(D)Ljava/lang/Double;"));
		JvmExprCompiler.compileExpr(args.get(2), ctx, className);
		ctx.body.checkcast(number).invokevirtual(ctx.cp.methodRef(number, "intValue", "()I"));
		if (general) {
			// %g counts the digit ahead of the point too
			ctx.body.iconst_1().iadd();
		}
		ctx.body.invokestatic(ctx.cp.methodRef(string, "valueOf", "(I)Ljava/lang/String;"));
		JvmEmitHelper.compileUnspelledLiteral("\"%.", ctx);
		ctx.body.swap().invokevirtual(concat);
		JvmEmitHelper.compileUnspelledLiteral(general ? "g\"" : "e\"", ctx);
		ctx.body.invokevirtual(concat)
			.swap()
			.iconst_1()
			.anewarray(ctx.objectClass)
			.dup_x1()
			.swap()
			.iconst_0()
			.swap()
			.aastore()
			.invokestatic(ctx.cp.methodRef(string, "format",
					"(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;"));
	}

	/**
	 * Compiles {@code %double-text} or {@code %single-text}: the host's own text of the
	 * number, between the two quotes a compiled string carries.
	 */
	static void compileText(LispCons cons, JvmLispCompiler.Ctx ctx, String className, boolean single) {
		List<LispVal> args = cons.toList();
		if (args.size() != 2) {
			throw new UnsupportedOperationException(
					(single ? "%single-text" : "%double-text") + " expects 1 argument, got " + (args.size() - 1));
		}
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ClassEntry number = ctx.cp.classEntry("java/lang/Number");
		JvmEmitHelper.compileStringLiteral("\"", ctx);
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.checkcast(number)
			.invokevirtual(ctx.cp.methodRef(number, single ? "floatValue" : "doubleValue", single ? "()F" : "()D"))
			.invokestatic(ctx.cp.methodRef(ctx.cp.classEntry(single ? "java/lang/Float" : "java/lang/Double"),
					"toString", single ? "(F)Ljava/lang/String;" : "(D)Ljava/lang/String;"))
			.invokevirtual(concat);
		JvmEmitHelper.compileStringLiteral("\"", ctx);
		ctx.body.invokevirtual(concat);
	}

}
