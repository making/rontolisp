package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * Compiles the {@code float} type conversion function. Converts any number to a
 * floating-point value. Uses runtime dispatch: i31ref (integer) is converted via
 * f64.convert_s_i32, float_struct is passed through.
 */
final class WasmFloatConvCompiler {

	private WasmFloatConvCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		LispVal converted = converted(cons);
		WasmDeclaredDoubles.pushArgument(
				converted != null ? converted : LispMacroExpander.normalizeFloatCall(cons).toList().get(1), ctx);
		WasmEmitHelper.boxF64(ctx);
	}

	/**
	 * The number a {@code float} call converts: the argument of one with no prototype or
	 * a literal one, which is a double like every float here.
	 * @param form a call form
	 * @return the argument, or null for another form
	 */
	static @Nullable LispVal converted(LispCons form) {
		if (!form.isProperList() || !(form.car() instanceof LispSymbol head) || !LispNames.FLOAT.equals(head.name())) {
			return null;
		}
		List<LispVal> parts = form.toList();
		return parts.size() == 2 || parts.size() == 3 && parts.get(2) instanceof LispDouble ? parts.get(1) : null;
	}

}
