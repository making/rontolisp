package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;

/**
 * Compiles the {@code nthcdr} built-in function, which {@code nth} and {@code second} to
 * {@code tenth} are calls of. A small literal count is that many {@code cdr}s; any other
 * generates a block/loop that applies {@code cdr} n times to the list argument. In EH
 * mode a non-list met before the count runs out is {@code NTHCDR}'s type-error either
 * way. The loop's counter is kept as an i31ref since all locals are typed
 * {@code (ref null eq)}.
 */
final class WasmNthcdrCompiler {

	// The largest literal count written as calls of a step, where size is asked for:
	// tenth's, still shorter than the loop.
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
		// Evaluate n (checked: in EH mode a non-integer is NTHCDR's type-error)
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		WasmEmitHelper.emitIndexCheck(ctx);
		int nSlot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(nSlot);
		// Evaluate list
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		int listSlot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(listSlot);
		// (block $exit (loop $cont
		ctx.writer.write(Instruction.BLOCK, 0x40);
		ctx.writer.write(Instruction.LOOP, 0x40);
		// if n <= 0, break to $exit (br_if 1)
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(nSlot);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(0);
		ctx.writer.write(Instruction.I32_LE_S);
		ctx.writer.write(Instruction.BR_IF, 1);
		// nil short-circuits: (nthcdr n lst) past the end is nil, like CL.
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(listSlot);
		ctx.writer.write(Instruction.REF_IS_NULL);
		ctx.writer.write(Instruction.BR_IF, 1);
		// list = cdr(list). In EH mode a non-list is NTHCDR's catchable type-error, in
		// the
		// one type test the step makes anyway (nil left above); outside it the cast
		// traps.
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(listSlot);
		if (WasmEmitHelper.checksConsFields(ctx)) {
			WasmEmitHelper.emitCheckedConsField(ctx.writer, 1, () -> WasmEmitHelper.emitListTypeError(ctx));
		}
		else {
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CONS);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
			ctx.writer.writeUnsignedLeb128(1); // cdr
		}
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(listSlot);
		// n = n - 1 (unbox, sub, rebox)
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(nSlot);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(1);
		ctx.writer.write(Instruction.I32_SUB);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(nSlot);
		// br 0 (continue loop)
		ctx.writer.write(Instruction.BR, 0);
		ctx.writer.write(Instruction.END); // end loop
		ctx.writer.write(Instruction.END); // end block
		// result: load list
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(listSlot);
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
