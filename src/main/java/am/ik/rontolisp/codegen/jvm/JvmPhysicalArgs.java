package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import am.ik.jvm.MethodCode;

/**
 * The argument sequence a compiled callee takes, emitted where a call's argument count is
 * known: its required parameters, then its PHYSICAL optionals -- each an argument or the
 * UNSUPPLIED marker ({@link JvmUnsupplied}) -- then, for a variadic callee, the rest list
 * of whatever is past them (nil when nothing is). An optional argument therefore travels
 * as a parameter and conses nothing; only a surplus past the last physical optional is
 * linked into a list ({@code LambdaLists.toNative}). The dispatchers
 * ({@code JvmRuntimeBuilder.renderCase}) and the spread walk ({@code renderSpreadCase},
 * {@code JvmApplyCompiler}) build the same sequence out of their own sources.
 */
final class JvmPhysicalArgs {

	private JvmPhysicalArgs() {
	}

	/**
	 * Pushes the UNSUPPLIED marker.
	 * @param ctx the compilation context
	 * @param className the class being emitted
	 */
	static void emitUnsupplied(JvmLispCompiler.Ctx ctx, String className) {
		ctx.body.invokestatic(ctx.unsupplied.ref(ctx.cp, className));
	}

	/**
	 * Emits the physical arguments of a call to {@code fi}. Each element of {@code args}
	 * pushes one argument and is run exactly once, left to right.
	 * @param ctx the compilation context
	 * @param className the class being emitted
	 * @param fi the callee
	 * @param args one emitter per argument; a count the callee accepts
	 */
	static void emit(JvmLispCompiler.Ctx ctx, String className, JvmLispCompiler.FunctionInfo fi, List<Runnable> args) {
		emit(ctx, className, fi.required(), fi.optionals(), fi.variadic(), args);
	}

	/**
	 * Emits the physical arguments of a call to a callee of the given shape. Each element
	 * of {@code args} pushes one argument and is run exactly once, left to right: the
	 * ones a parameter takes straight onto the operand stack, a surplus into temps first
	 * and then linked into the rest list, newest link first.
	 * @param ctx the compilation context
	 * @param className the class being emitted
	 * @param required the callee's required parameter count
	 * @param optionals its physical optional count
	 * @param variadic whether it takes a rest list
	 * @param args one emitter per argument; a count the callee accepts
	 */
	static void emit(JvmLispCompiler.Ctx ctx, String className, int required, int optionals, boolean variadic,
			List<Runnable> args) {
		int positional = required + optionals;
		int supplied = args.size();
		if (!variadic || supplied <= positional) {
			args.forEach(Runnable::run);
			for (int i = supplied; i < positional; i++) {
				emitUnsupplied(ctx, className);
			}
			if (variadic) {
				ctx.body.aconst_null();
			}
			return;
		}
		for (int i = 0; i < positional; i++) {
			args.get(i).run();
		}
		List<Integer> extraSlots = new ArrayList<>();
		for (int i = positional; i < supplied; i++) {
			args.get(i).run();
			int slot = ctx.allocTemp();
			ctx.body.astore(slot);
			extraSlots.add(slot);
		}
		int restSlot = ctx.allocTemp();
		ctx.body.aconst_null().astore(restSlot);
		for (int k = extraSlots.size() - 1; k >= 0; k--) {
			ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0();
			ctx.body.aload(extraSlots.get(k)).aastore().dup().iconst_1().aload(restSlot).aastore();
			ctx.body.astore(restSlot);
		}
		ctx.body.aload(restSlot);
	}

	/**
	 * Emits the physical arguments of a call to {@code fi} read out of the argument LIST
	 * in {@code listSlot} ({@link #emitWalk}).
	 * @param ctx the compilation context
	 * @param className the class being emitted
	 * @param fi the callee
	 * @param listSlot the local holding the argument list
	 */
	static void emitFromList(JvmLispCompiler.Ctx ctx, String className, JvmLispCompiler.FunctionInfo fi, int listSlot) {
		ClassEntry owner = ctx.cp.classEntry(className);
		if (fi.positional() > 0 || fi.variadic()) {
			ctx.body.aload(listSlot);
		}
		emitWalk(ctx.body, fi,
				JvmOperandTypeRuntime.self(ctx.cp, owner, JvmOperandTypeRuntime.CAR, JvmOperandTypeRuntime.FIELD_DESC),
				JvmOperandTypeRuntime.self(ctx.cp, owner, JvmOperandTypeRuntime.CDR, JvmOperandTypeRuntime.FIELD_DESC),
				fi.positional() > fi.required() ? ctx.unsupplied.optArgRef(ctx.cp, owner) : null);
	}

	/**
	 * Replaces the argument list on the stack -- pushed by the caller when {@code fi}
	 * takes a parameter -- with the physical arguments of a call to {@code fi}: each
	 * required parameter its element, each physical optional its element or, past the end
	 * of the list, the marker ({@code optArg}), and for a variadic callee the tail past
	 * them, which IS its rest parameter. The count has been judged already
	 * ({@code _arityChk}); a required parameter past the end binds nil, like the
	 * {@code car}/{@code cdr} it is. The list walks down the stack once
	 * ({@code dup, car, swap, cdr}) through calls, not inline null tests: a parameter is
	 * a few bytes and no branch, where each re-walked from the head made the bytes and
	 * the stack-map frames of a case grow with the square of its parameters.
	 * @param code the method being emitted
	 * @param fi the callee
	 * @param car the class's {@code _car}
	 * @param cdr the class's {@code _cdr}
	 * @param optArg the class's {@code _optArg}, or {@code null} for a callee with no
	 * physical optional
	 */
	static void emitWalk(MethodCode code, JvmLispCompiler.FunctionInfo fi, MethodRefEntry car, MethodRefEntry cdr,
			@Nullable MethodRefEntry optArg) {
		int positional = fi.positional();
		for (int i = 0; i < positional; i++) {
			boolean last = i == positional - 1 && !fi.variadic();
			if (!last) {
				code.dup();
			}
			code.invokestatic(i < fi.required() ? car : Objects.requireNonNull(optArg));
			if (!last) {
				code.swap();
				code.invokestatic(cdr);
			}
		}
	}

}
