package am.ik.rontolisp.compiler;

import java.util.LinkedHashSet;
import java.util.Set;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;

import org.jspecify.annotations.Nullable;

/**
 * The functions a program traces. While a name is traced its function is a wrapper, in
 * the run-time function namespace, and a new definition of the name goes behind the
 * wrapper ({@code .kb/time-environment-builtins.md}).
 */
final class TracedFunctions {

	private TracedFunctions() {
	}

	/**
	 * The names the {@code trace} forms of a program hold.
	 * @param program the program
	 * @return the names, a {@code setf} function under its writer's
	 */
	static Set<String> names(SymbolCensus program) {
		Set<String> names = new LinkedHashSet<>();
		for (LispVal form : program.formsHolding(0, LispNames.TRACE)) {
			CallSiteWalk.anyCall(form, (call, head) -> {
				if (LispNames.TRACE.equals(head.unqualifiedName())) {
					for (LispVal rest = call.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
						String name = functionName(cell.car());
						if (name != null) {
							names.add(name);
						}
					}
				}
				return false;
			});
		}
		return names;
	}

	/**
	 * {@code (%set-symbol-function 'name function)}, or in a program that traces the name
	 * the {@code %trace-defined} call that keeps its wrapper.
	 * @param name the function's name
	 * @param function the form of its new function
	 * @param traced whether the program traces the name
	 * @return the form
	 */
	static LispCons define(String name, LispVal function, boolean traced) {
		LispVal quotedName = new LispCons(ReaderSymbols.QUOTE, new LispCons(new LispSymbol(name), LispNil.INSTANCE));
		return new LispCons(
				new LispSymbol(traced ? LispNames.TRACE_DEFINED_INTERNAL : LispNames.SET_SYMBOL_FUNCTION_INTERNAL),
				new LispCons(quotedName, new LispCons(function, LispNil.INSTANCE)));
	}

	/**
	 * The name of the function a function name names.
	 * @param name a symbol or a {@code (setf symbol)}
	 * @return the name, a {@code setf} function's being its writer's, or null for
	 * anything else
	 */
	static @Nullable String functionName(LispVal name) {
		if (name instanceof LispSymbol symbol) {
			return symbol.name();
		}
		LispSymbol place = LambdaLists.setfFunctionPlaceName(name);
		return place == null ? null : LispMacroExpander.setfFunctionName(place.name());
	}

}
