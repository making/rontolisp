package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.ClRedefinitionWarnings;
import org.jspecify.annotations.Nullable;

/**
 * The functions of a module that hand some of their parameters to a host import and read
 * no other, and the call each call of one is: {@code (f this id text)} of
 * {@code (defun f (this id text) (js-set-text id text))} is {@code (js-set-text id text)}
 * where {@code this} is a variable or a constant, whose evaluation nothing can tell. A
 * literal is then an argument of the import itself, which is where
 * {@link NoGcWasmCompiler} folds one, and what made the argument nobody reads has no
 * reader left. A function handing on every parameter is the compiler's transparent
 * forwarder and none of these.
 */
final class NoGcForwarders {

	/**
	 * Such a function.
	 *
	 * @param target the import it calls
	 * @param arity how many parameters it takes
	 * @param handed the parameter each argument of the import is, by its place
	 */
	private record Forwarder(LispSymbol target, int arity, List<Integer> handed) {
	}

	private final Map<String, Forwarder> forwarders = new HashMap<>();

	/**
	 * Notes a function of the module, where it is one of these.
	 * @param name its name
	 * @param params its parameters
	 * @param body its body
	 * @param imports the names of the host imports
	 */
	void note(String name, List<String> params, List<LispVal> body, Set<String> imports) {
		if (body.size() != 1 || !(body.get(0) instanceof LispCons call) || !call.isProperList()
				|| !(call.car() instanceof LispSymbol target) || !imports.contains(target.name())
				|| ClRedefinitionWarnings.redefinesClFunction(name, Set.of(name))) {
			return;
		}
		List<LispVal> parts = call.toList();
		List<Integer> handed = new ArrayList<>();
		for (LispVal argument : parts.subList(1, parts.size())) {
			int at = argument instanceof LispSymbol read ? params.lastIndexOf(read.name()) : -1;
			if (at < 0 || (!handed.isEmpty() && at <= handed.get(handed.size() - 1))) {
				return;
			}
			handed.add(at);
		}
		if (handed.size() < params.size()) {
			this.forwarders.put(name, new Forwarder(target, params.size(), handed));
		}
	}

	/**
	 * The import's call a call of one of these functions is.
	 * @param name the function called
	 * @param cons the call
	 * @return the call of the import, or {@code null} for any other call
	 */
	@Nullable LispVal call(String name, LispCons cons) {
		Forwarder forwarder = this.forwarders.get(name);
		List<LispVal> parts = forwarder == null ? List.of() : cons.toList();
		if (forwarder == null || parts.size() - 1 != forwarder.arity()
				|| unread(name, parts).stream().anyMatch(LispCons.class::isInstance)) {
			return null;
		}
		List<LispVal> call = new ArrayList<>(List.of(forwarder.target()));
		forwarder.handed().forEach(at -> call.add(parts.get(at + 1)));
		return SourceProvenance.inherit(cons, NoGcInternalForms.list(call));
	}

	/**
	 * The arguments of a call {@link #call} answers that are none of the import's.
	 * @param name the function called
	 * @param parts the call, head included
	 * @return the arguments, none for a function that is none of these
	 */
	List<LispVal> unread(String name, List<LispVal> parts) {
		Forwarder forwarder = this.forwarders.get(name);
		List<LispVal> unread = new ArrayList<>();
		for (int at = 0; forwarder != null && at < forwarder.arity(); at++) {
			if (!forwarder.handed().contains(at)) {
				unread.add(parts.get(at + 1));
			}
		}
		return unread;
	}

}
