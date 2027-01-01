package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.wasm.Instruction;

/**
 * Compiles the {@code load} built-in. The path argument is compiled to a runtime string
 * value, then the {@code _load} runtime helper reads the file, parses every top-level
 * datum, and evaluates each in the global environment via the {@code _eval} runtime; it
 * answers the text from the first datum it cannot parse on, which {@code %load-source}
 * reads, and nil when the file cannot be opened, which the shared lowering around it
 * turns into a {@code file-error} ({@code LispMacroExpander.expandLoadFileErrorSignal}).
 */
final class WasmLoadCompiler {

	private WasmLoadCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		boolean defaulted = ctx.openAdmission.mergesPath();
		LispVal options = LispMacroExpander.lowerLoadOptions(cons, defaulted);
		if (options != null) {
			// CL's keyword options: bound in order, then dropped except
			// :if-does-not-exist, which becomes the probe-file guard.
			WasmExprCompiler.compileExpr(options, ctx);
			return;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() != 2) {
			throw new UnsupportedOperationException("load expects 1 argument, got " + (parts.size() - 1));
		}
		// A file the load cannot open signals a file-error naming the designator; the
		// expansion unwraps a pathname itself and comes back here for the raw call.
		LispVal checked = LispMacroExpander.expandLoadFileErrorSignal(cons, ctx.instanceTypeIndex >= 0,
				ctx.functions.containsKey(LispNames.LOAD_SOURCE_INTERNAL), defaulted);
		if (checked != null) {
			WasmExprCompiler.compileExpr(checked, ctx);
			return;
		}
		WasmExprCompiler.compileExpr(parts.get(1), ctx);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOAD);
	}

}
