package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.ConcatenateForms;

/**
 * Compiles the internal {@code %string-concat} built-in function. Runtime strings carry
 * surrounding quotes ({@code "abc"}), so the concatenation of {@code a} and {@code b} is
 * {@code a.substring(0, a.length() - 1).concat(b.substring(1, b.length()))}: drop the
 * closing quote of {@code a} and the opening quote of {@code b}.
 */
final class JvmStringConcatCompiler {

	private JvmStringConcatCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		MethodRefEntry length = JvmEmitHelper.stringMethod(ctx, "length", "()I");
		MethodRefEntry substring = JvmEmitHelper.stringMethod(ctx, "substring", "(II)Ljava/lang/String;");
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		// a.substring(0, a.length() - 1)
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		ctx.body.checkcast(ctx.stringClass).dup().invokevirtual(length);
		ctx.body.iconst_1().isub().iconst_0().swap().invokevirtual(substring);
		// b.substring(1, b.length())
		JvmExprCompiler.compileExpr(args.get(2), ctx, className);
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		ctx.body.checkcast(ctx.stringClass).dup().invokevirtual(length);
		ctx.body.iconst_1().swap().invokevirtual(substring).invokevirtual(concat);
	}

	/**
	 * Compiles a literal {@code (concatenate 'string args...)} for the JVM when the
	 * mutable-result wrap is on (the flipped producer contract): the arguments are
	 * evaluated once into temporaries and {@code _strConcatMut} builds the character
	 * vector directly when every argument is a string or a character vector, copying a
	 * character vector's elements by reference. When it declines (a list, a general
	 * vector, {@code nil}, ...), the old {@code %string-concat} chain runs over the same
	 * temporaries and its result goes through {@code _toMutStr}, with the argument
	 * normalization {@code expand} applies to program-written calls.
	 * @param cons the concatenate form
	 * @param ctx the compile context
	 * @param className the class being generated
	 */
	static void compileConcatenateMut(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = cons.toList();
		List<LispVal> args = parts.subList(2, parts.size());
		int n = args.size();
		int[] slots = new int[n];
		for (int i = 0; i < n; i++) {
			JvmExprCompiler.compileExpr(args.get(i), ctx, className);
			slots[i] = ctx.allocTemp();
			ctx.body.astore(slots[i]);
		}
		JvmEmitHelper.emitIntConst(ctx, n);
		ctx.body.anewarray(ctx.cp.classEntry("java/lang/Object"));
		for (int i = 0; i < n; i++) {
			ctx.body.dup();
			JvmEmitHelper.emitIntConst(ctx, i);
			ctx.body.aload(slots[i]);
			ctx.body.aastore();
		}
		ctx.body.invokestatic(JvmEmitHelper.selfMethod(ctx, className, JvmArrayRuntimeBuilder.STR_CONCAT_MUT,
				JvmArrayRuntimeBuilder.STR_CONCAT_MUT_DESC));
		int resultSlot = ctx.allocTemp();
		ctx.body.astore(resultSlot);
		MethodCode.Label fast = ctx.body.newLabel();
		MethodCode.Label done = ctx.body.newLabel();
		ctx.body.aload(resultSlot).ifnonnull(fast);
		Map<String, Integer> saved = ctx.locals;
		ctx.locals = new HashMap<>(saved);
		List<LispVal> fallbackParts = new ArrayList<>(n + 2);
		fallbackParts.add(new LispSymbol(LispNames.CONCATENATE));
		fallbackParts.add(parts.get(1));
		for (int i = 0; i < n; i++) {
			String name = "__sc_mut_" + i;
			ctx.locals.put(name, slots[i]);
			fallbackParts.add(new LispSymbol(name));
		}
		LispVal expanded = ConcatenateForms.expand((LispCons) listToCons(fallbackParts), ctx.usesSeqString,
				ctx.closRegistry);
		JvmExprCompiler.compileExpr(expanded, ctx, className);
		JvmArrayCompiler.emitToMutStr(ctx, className);
		ctx.locals = saved;
		ctx.body.goto_(done);
		ctx.body.labelBinding(fast);
		ctx.body.aload(resultSlot);
		ctx.body.labelBinding(done);
	}

	private static LispVal listToCons(List<LispVal> items) {
		LispVal result = am.ik.rontolisp.LispNil.INSTANCE;
		for (int i = items.size() - 1; i >= 0; i--) {
			result = new LispCons(items.get(i), result);
		}
		return result;
	}

}
