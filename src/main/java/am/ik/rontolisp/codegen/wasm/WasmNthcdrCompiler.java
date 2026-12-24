package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;

/**
 * Compiles the {@code nthcdr} built-in function, which {@code nth} and {@code second} to
 * {@code tenth} are calls of. A small literal count is that many {@code cdr}s; any other
 * is a walk that takes {@code cdr} of the list until the count runs out: a call of
 * {@code _nthcdr} where size is asked for, a loop at the site where speed is
 * ({@link WasmConsRuntimeBuilder#emitNthcdrWalk} is either). In EH mode a count that is
 * no integer and a non-list met before the count runs out are {@code NTHCDR}'s type-error
 * in every spelling.
 */
final class WasmNthcdrCompiler {

	// The largest literal count written as calls of a step, where size is asked for:
	// tenth's, still shorter than the walk in a program of one site. Where the program
	// has the walk anyway, WasmRepeatedCalls makes one call of it of three steps or more.
	private static final int MAX_CALLED_STEPS = 9;

	// The largest written as steps at the site, where speed is: two are the loop's
	// length, and past that the loop is the faster of the two short spellings.
	private static final int MAX_INLINE_STEPS = 2;

	private WasmNthcdrCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		boolean called = ctx.optimize.prefersSizeOverSpeed();
		if (args.get(1) instanceof LispInteger count
				&& count.value() <= (called ? MAX_CALLED_STEPS : MAX_INLINE_STEPS)) {
			WasmExprCompiler.compileExpr(args.get(2), ctx);
			for (int i = 0; i < count.value(); i++) {
				emitStep(ctx, called);
			}
			return;
		}
		// The count is checked once the list is evaluated, as a function's argument is.
		boolean literal = args.get(1) instanceof LispInteger && !called;
		if (!literal) {
			WasmExprCompiler.compileExpr(args.get(1), ctx);
		}
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		if (called) {
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_NTHCDR);
			return;
		}
		int list = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(list);
		// The counter is raw: boxing it a step is what the loop would mostly take its
		// time for.
		if (literal) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(((LispInteger) args.get(1)).value());
		}
		else {
			WasmEmitHelper.emitIndexCheck(ctx);
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.I64_EXTEND_S_I32);
		}
		int left = ctx.allocI64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(left);
		WasmConsRuntimeBuilder.emitNthcdrWalk(ctx.writer, list, true, () -> ctx.writeI64LocalIndex(left),
				ctx.operandOpGlobalIndex, WasmOperandTypes.operatorId(ctx));
	}

	// One cdr of the list on the stack. In EH mode its type-error is NTHCDR's, which
	// _nthcdr_step signals; outside it the cast traps, as cdr's does.
	private static void emitStep(WasmLispCompiler.Ctx ctx, boolean called) {
		if (!WasmEmitHelper.checksConsFields(ctx)) {
			if (called) {
				WasmConsRuntimeBuilder.emitCall(ctx.writer, 1);
			}
			else {
				WasmEmitHelper.emitConsField(ctx, 1);
			}
		}
		else if (called) {
			callStep(ctx);
		}
		else {
			WasmEmitHelper.emitCheckedConsField(ctx.writer, 1, () -> callStep(ctx));
		}
	}

	private static void callStep(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_NTHCDR_STEP);
	}

}
