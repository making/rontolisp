package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;

/**
 * Compiles the {@code listen} built-in. A string input stream answers whether a character
 * remains, without consuming anything, and an output one nil; anything else keeps the
 * call-time unsupported stub (no non-blocking input probe exists on this WASM target).
 * The parked unread-char cell rides ahead of this helper (the {@code %unread-listen}
 * rewrite), so only the record is consulted here.
 */
final class WasmListenCompiler {

	private WasmListenCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		// The source designator, as read-char compiles it: an omitted argument and an
		// explicit nil both mean the current *standard-input*.
		LispVal stream = WasmEmitHelper.inputStreamArg(ctx, parts.size() == 2 ? parts.get(1) : null);
		int tmp = ctx.allocTemp();
		WasmExprCompiler.compileExpr(stream != null ? stream : LispNil.INSTANCE, ctx);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(tmp);
		emitIsRecord(ctx, tmp, WasmLispCompiler.TYPE_STR_ISTREAM);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ.code());
		WasmStringStreamRuntimeBuilder.emitHasNext(ctx.writer, tmp);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ.code());
		WasmEmitHelper.emitTrue(ctx);
		ctx.writer.write(Instruction.ELSE);
		emitNil(ctx);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.ELSE);
		emitIsRecord(ctx, tmp, WasmLispCompiler.TYPE_STR_OSTREAM);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ.code());
		emitNil(ctx);
		ctx.writer.write(Instruction.ELSE);
		// Anything else keeps the call-time unsupported stub. The stream was
		// already evaluated once into the temp, so the stub errors without
		// re-running it: drop the temp, then signal. (A socket program's listen call
		// sites are rewritten onto the spliced provider's %io-listen first.)
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(tmp);
		ctx.writer.write(Instruction.DROP);
		WasmExprCompiler.compileExpr(LispMacroExpander.callTimeUnsupportedStub("listen requires the interpreter,"
				+ " the JVM backend, a string stream or a --component or --native socket"
				+ " (no non-blocking input probe exists for this stream on a WASM target)"), ctx);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.END);
	}

	private static void emitIsRecord(WasmLispCompiler.Ctx ctx, int tmp, int type) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(tmp);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(type);
	}

	private static void emitNil(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.REF_NULL);
		ctx.writer.writeHeapType(Type.EQ.code());
	}

}
