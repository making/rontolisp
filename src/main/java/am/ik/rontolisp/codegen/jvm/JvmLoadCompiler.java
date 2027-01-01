package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;

/**
 * Compiles the {@code load} built-in. The path argument is compiled to a runtime string
 * value, then the {@code _load} runtime helper reads the file, parses every top-level
 * datum, and evaluates each in the global environment via the {@code _eval} runtime; it
 * answers the text from the first datum it cannot parse on, which {@code %load-source}
 * reads, and nil when the file cannot be opened, which the shared lowering around it
 * turns into a {@code file-error} ({@code LispMacroExpander.expandLoadFileErrorSignal}).
 */
final class JvmLoadCompiler {

	private JvmLoadCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		boolean defaulted = ctx.openAdmission.mergesPath();
		LispVal options = LispMacroExpander.lowerLoadOptions(cons, defaulted);
		if (options != null) {
			// CL's keyword options: bound in order, then dropped except
			// :if-does-not-exist, which becomes the probe-file guard.
			JvmExprCompiler.compileExpr(options, ctx, className);
			return;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() != 2) {
			throw new UnsupportedOperationException("load expects 1 argument, got " + (parts.size() - 1));
		}
		// A file the load cannot open signals a file-error naming the designator; the
		// expansion unwraps a pathname itself and comes back here for the raw call.
		LispVal checked = LispMacroExpander.expandLoadFileErrorSignal(cons, ctx.mayUseInstances,
				ctx.functions.containsKey(LispNames.LOAD_SOURCE_INTERNAL), defaulted);
		if (checked != null) {
			JvmExprCompiler.compileExpr(checked, ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		// A path built by a flipped producer (concatenate, format nil) is a mutable
		// character vector: render it before _load's (String) cast (a no-op without
		// the array runtime).
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		Utf8Entry nameUtf8 = ctx.cp.utf8Entry("_load");
		Utf8Entry descUtf8 = ctx.cp.utf8Entry("(Ljava/lang/Object;)Ljava/lang/Object;");
		MethodRefEntry loadRef = ctx.cp.methodRef(ctx.cp.classEntry(className), nameUtf8, descUtf8);
		ctx.body.invokestatic(loadRef);
	}

}
