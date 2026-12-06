package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * A {@code defmacro} as the definition a compiled {@code eval} calls to expand a form
 * naming the macro ({@code .kb/eval-runtime.md}, "A macro of the program"): {@code (defun
 * ROW (args env) ...)} answers the expansion of the form whose arguments are
 * {@code args}. The shape is {@code macrolet}'s: a {@code &whole} parameter is bound to
 * the form, an {@code &environment} one to nil, the rest of the lambda list destructures
 * the arguments, and the body runs in a block named for the macro. A leading
 * documentation string and declarations are dropped: a declaration would name a variable
 * the {@code let} binds, and a type or an ignore of a macro parameter changes nothing a
 * row answers.
 */
final class MacroRow {

	private static final String ARGUMENTS = "%EVAL-USER-ARGS";

	private static final String ENVIRONMENT = "%EVAL-USER-ENV";

	private MacroRow() {
	}

	/**
	 * The definition of a macro's row.
	 * @param definition the resolved {@code (defmacro name lambda-list body...)}
	 * @param name the macro's name
	 * @param rowName the name of the function to define
	 * @return the {@code defun}
	 */
	static LispVal definition(LispCons definition, String name, String rowName) {
		LispVal rest = ((LispCons) definition.cdr()).cdr();
		LispVal lambdaList = ((LispCons) rest).car();
		List<LispVal> body = list(((LispCons) rest).cdr());
		int first = 0;
		if (body.size() > 1 && body.get(0) instanceof LispString) {
			first = 1;
		}
		while (first < body.size() && body.get(first) instanceof LispCons form && form.car() instanceof LispSymbol head
				&& LispNames.DECLARE.equals(head.name())) {
			first++;
		}
		List<LispVal> forms = new ArrayList<>(body.subList(first, body.size()));
		LispSymbol macro = new LispSymbol(name);
		List<LispVal> block = new ArrayList<>(List.of(new LispSymbol(LispNames.BLOCK), macro));
		block.addAll(forms);
		List<LispVal> bind = new ArrayList<>();
		bind.add(new LispSymbol(LispNames.DESTRUCTURING_BIND));
		List<LispVal> bindings = new ArrayList<>();
		List<LispVal> parameters = new ArrayList<>();
		LispVal cursor = lambdaList;
		if (cursor instanceof LispCons cons && cons.car() instanceof LispSymbol whole
				&& LispNames.LAMBDA_WHOLE.equals(whole.name()) && cons.cdr() instanceof LispCons named) {
			bindings.add(list(named.car(), list(new LispSymbol(LispNames.CONS), quote(macro), argumentsSymbol())));
			cursor = named.cdr();
		}
		LispVal tail = LispNil.INSTANCE;
		while (cursor instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol marker && LispNames.LAMBDA_ENVIRONMENT.equals(marker.name())
					&& cons.cdr() instanceof LispCons named) {
				bindings.add(list(named.car(), LispNil.INSTANCE));
				cursor = named.cdr();
				continue;
			}
			parameters.add(cons.car());
			cursor = cons.cdr();
		}
		if (!(cursor instanceof LispNil)) {
			tail = cursor;
		}
		bind.add(improper(parameters, tail));
		bind.add(argumentsSymbol());
		bind.add(list(block));
		LispVal expander = list(bind);
		if (!bindings.isEmpty()) {
			expander = list(new LispSymbol(LispNames.LET), list(bindings), expander);
		}
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(rowName),
				list(argumentsSymbol(), new LispSymbol(ENVIRONMENT)), expander);
	}

	private static LispSymbol argumentsSymbol() {
		return new LispSymbol(ARGUMENTS);
	}

	private static LispVal quote(LispVal datum) {
		return list(new LispSymbol(LispNames.QUOTE), datum);
	}

	private static List<LispVal> list(LispVal cursor) {
		List<LispVal> out = new ArrayList<>();
		while (cursor instanceof LispCons cons) {
			out.add(cons.car());
			cursor = cons.cdr();
		}
		return out;
	}

	private static LispVal list(LispVal... elements) {
		return list(List.of(elements));
	}

	private static LispVal list(List<LispVal> elements) {
		return improper(elements, LispNil.INSTANCE);
	}

	private static LispVal improper(List<LispVal> elements, LispVal tail) {
		LispVal out = tail;
		for (int i = elements.size() - 1; i >= 0; i--) {
			out = new LispCons(elements.get(i), out);
		}
		return out;
	}

}
