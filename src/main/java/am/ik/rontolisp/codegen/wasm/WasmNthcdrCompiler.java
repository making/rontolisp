package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;

/**
 * Compiles the {@code nthcdr} built-in function, which {@code nth} and {@code second} to
 * {@code tenth} are calls of. A small non-negative literal count is that many
 * {@code cdr}s; any other is a walk that takes {@code cdr} of the list until the count
 * runs out: a call of {@code _nthcdr} where size is asked for, a loop at the site where
 * speed is ({@link WasmConsRuntimeBuilder#emitNthcdrWalk} is either). In EH mode a count
 * that is no integer, a negative count and a non-list met before the count runs out are
 * {@code NTHCDR}'s type-error in every spelling.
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
		if (args.get(1) instanceof LispInteger count && count.value() >= 0
				&& count.value() <= (called ? MAX_CALLED_STEPS : MAX_INLINE_STEPS)) {
			WasmExprCompiler.compileExpr(args.get(2), ctx);
			for (int i = 0; i < count.value(); i++) {
				emitStep(ctx, called);
			}
			return;
		}
		// The count is checked once the list is evaluated, as a function's argument is.
		boolean literal = args.get(1) instanceof LispInteger count && count.value() >= 0 && !called;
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
		int countSlot = -1;
		if (!literal && ctx.operandOpGlobalIndex >= 0) {
			// The boxed count, kept for the EH-mode refusal's datum: a bignum is not the
			// long it saturates to.
			countSlot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(countSlot);
		}
		// The counter is raw: boxing it a step is what the loop would mostly take its
		// time for.
		if (literal) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(((LispInteger) args.get(1)).value());
		}
		else {
			if (countSlot >= 0) {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(countSlot);
			}
			WasmConsRuntimeBuilder.emitNthcdrCount(ctx.writer, true, ctx.operandOpGlobalIndex,
					WasmOperandTypes.operatorId(ctx));
		}
		int left = ctx.allocI64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(left);
		if (!literal) {
			emitNegativeCheck(ctx, left, countSlot);
		}
		WasmConsRuntimeBuilder.emitNthcdrWalk(ctx.writer, list, true, () -> ctx.writeI64LocalIndex(left),
				ctx.operandOpGlobalIndex, WasmOperandTypes.operatorId(ctx));
	}

	// A negative count is NTHCDR's UNSIGNED-BYTE type-error in EH mode, the trap
	// outside it. _nthcdr's body holds the same check at the size levels.
	private static void emitNegativeCheck(WasmLispCompiler.Ctx ctx, int left, int countSlot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(left);
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(0);
		ctx.writer.write(Instruction.I64_LT_S);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (ctx.operandOpGlobalIndex >= 0) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(WasmOperandTypes.operatorId(ctx));
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			WasmCharCompiler.emitCompoundLanding(ctx, countSlot, new LispSymbol(LispNames.UNSIGNED_BYTE));
		}
		else {
			ctx.writer.write(Instruction.UNREACHABLE);
		}
		ctx.writer.write(Instruction.END);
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
