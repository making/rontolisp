package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ReaderSymbols;

/**
 * A {@code defmacro} as the definition a compiled {@code eval} calls to expand a form
 * naming the macro ({@code .kb/eval-runtime.md}, "A macro of the program"): {@code (defun
 * ROW (args env) ...)} answers the expansion of the form whose arguments are
 * {@code args}. The shape is {@code macrolet}'s: a {@code &whole} parameter is bound to
 * the form, an {@code &environment} one to nil, the rest of the lambda list destructures
 * the arguments, and the body runs in a block named for the macro. The leading
 * declarations, a documentation string among them, are dropped: a declaration would name
 * a variable the {@code let} binds, and a type or an ignore of a macro parameter changes
 * nothing a row answers. The same shape is a macro's function as code
 * ({@link #function}): of a {@code macrolet} definition quoted into code, and of a
 * {@code defmacro} below the top level; and a setf expander's ({@link #setfExpander}).
 */
final class MacroRow {

	private static final String ARGUMENTS = "%EVAL-USER-ARGS";

	private static final String ENVIRONMENT = "%EVAL-USER-ENV";

	private static final String FORM = "%EVAL-USER-FORM";

	private static final String STORES = "%EVAL-USER-STORES";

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
		LispVal expander = expander(((LispCons) rest).car(), list(((LispCons) rest).cdr()), name,
				list(new LispSymbol(LispNames.CONS), quote(new LispSymbol(name)), argumentsSymbol()), argumentsSymbol(),
				LispNil.INSTANCE);
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(rowName),
				list(argumentsSymbol(), new LispSymbol(ENVIRONMENT)), expander);
	}

	/**
	 * How many arguments a dotted call of a macro has ahead of the tail its {@code &rest}
	 * parameter, or the variable its lambda list ends in, takes.
	 * @param lambdaList the macro lambda list
	 * @return the number of the required parameters, or -1 for a macro that takes no tail
	 */
	static int tailAfter(LispVal lambdaList) {
		int required = 0;
		boolean counting = true;
		LispVal cursor = lambdaList;
		while (cursor instanceof LispCons cell) {
			cursor = cell.cdr();
			if (!(cell.car() instanceof LispSymbol parameter) || !parameter.isLambdaListKeyword()) {
				required += counting ? 1 : 0;
			}
			else if (LispNames.LAMBDA_REST.equals(parameter.name()) || LispNames.LAMBDA_BODY.equals(parameter.name())) {
				return required;
			}
			else if (LispNames.LAMBDA_WHOLE.equals(parameter.name())
					|| LispNames.LAMBDA_ENVIRONMENT.equals(parameter.name())) {
				cursor = cursor instanceof LispCons named ? named.cdr() : cursor;
			}
			else {
				counting = false;
			}
		}
		return cursor instanceof LispNil ? -1 : required;
	}

	/**
	 * A macro's function as code: {@code (function (lambda (form env) ...))}, the
	 * two-argument function CLHS 3.1.2.1.2.2 calls with the whole form and an
	 * environment. A {@code macrolet} definition may reference no binding around it (CLHS
	 * macrolet), and a {@code defmacro}'s closes over the ones where it stands, so the
	 * expander is a lambda of the definition's own source.
	 * @param lambdaList the macro lambda list
	 * @param body the body forms
	 * @param name the macro's name
	 * @return the {@code function} form
	 */
	static LispVal function(LispVal lambdaList, List<LispVal> body, String name) {
		LispSymbol form = new LispSymbol(FORM);
		LispVal expander = expander(lambdaList, body, name, form, list(new LispSymbol(LispNames.CDR), form),
				new LispSymbol(ENVIRONMENT));
		return list(new LispSymbol(LispNames.FUNCTION),
				list(new LispSymbol(LispNames.LAMBDA), list(form, new LispSymbol(ENVIRONMENT)), expander));
	}

	/**
	 * A setf expander's definition as the call handing it to a compiled {@code eval},
	 * what the row of an eval'd one evaluates, its function code of the definition's own
	 * source.
	 * @param definition the resolved {@code defsetf} or {@code define-setf-expander}
	 * @param accessor the accessor it names
	 * @return the call of {@link LispNames#EVAL_DEFINE_SETF_EXPANDER}
	 */
	static LispVal setfExpander(LispCons definition, LispSymbol accessor) {
		List<LispVal> parts = definition.toList();
		LispVal function;
		if (LispNames.DEFINE_SETF_EXPANDER.equals(((LispSymbol) parts.get(0)).unqualifiedName())) {
			function = function(parts.get(2), parts.subList(3, parts.size()), accessor.name());
		}
		else if (parts.get(2) instanceof LispSymbol update) {
			function = list(new LispSymbol(LispNames.EVAL_SHORT_EXPANDER), quote(accessor), quote(update));
		}
		else {
			LispSymbol stores = new LispSymbol(STORES);
			List<LispVal> store = new ArrayList<>(
					List.of(new LispSymbol(LispNames.DESTRUCTURING_BIND), parts.get(3), stores));
			store.addAll(undeclared(parts.subList(4, parts.size())));
			LispVal body = expander(parts.get(2), List.of(list(store)), accessor.name(), LispNil.INSTANCE,
					argumentsSymbol(), LispNil.INSTANCE);
			function = list(new LispSymbol(LispNames.EVAL_LONG_EXPANDER), quote(accessor), quote(parts.get(3)),
					list(new LispSymbol(LispNames.FUNCTION),
							list(new LispSymbol(LispNames.LAMBDA), list(argumentsSymbol(), stores), body)));
		}
		return list(new LispSymbol(LispNames.EVAL_DEFINE_SETF_EXPANDER), quote(accessor), function);
	}

	// A body without its leading declarations, a documentation string among them.
	private static List<LispVal> undeclared(List<LispVal> body) {
		int first = 0;
		boolean documented = false;
		while (first < body.size()) {
			if (!documented && first + 1 < body.size() && body.get(first) instanceof LispString) {
				documented = true;
			}
			else if (!(body.get(first) instanceof LispCons form && form.car() instanceof LispSymbol head
					&& LispNames.DECLARE.equals(head.name()))) {
				break;
			}
			first++;
		}
		return body.subList(first, body.size());
	}

	// The body over the macro's parameters: &whole bound to whole, &environment to
	// environment, the rest destructuring arguments, inside the block named for the
	// macro.
	private static LispVal expander(LispVal lambdaList, List<LispVal> body, String name, LispVal whole,
			LispVal arguments, LispVal environment) {
		LispSymbol macro = new LispSymbol(name);
		List<LispVal> block = new ArrayList<>(List.of(new LispSymbol(LispNames.BLOCK), macro));
		block.addAll(undeclared(body));
		List<LispVal> bind = new ArrayList<>();
		bind.add(new LispSymbol(LispNames.DESTRUCTURING_BIND));
		List<LispVal> bindings = new ArrayList<>();
		List<LispVal> parameters = new ArrayList<>();
		LispVal cursor = lambdaList;
		LispVal wholePattern = null;
		if (cursor instanceof LispCons cons && cons.car() instanceof LispSymbol marker
				&& LispNames.LAMBDA_WHOLE.equals(marker.name()) && cons.cdr() instanceof LispCons named) {
			if (named.car() instanceof LispSymbol) {
				bindings.add(list(named.car(), whole));
			}
			else {
				wholePattern = named.car();
			}
			cursor = named.cdr();
		}
		LispVal tail = LispNil.INSTANCE;
		while (cursor instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol marker && LispNames.LAMBDA_ENVIRONMENT.equals(marker.name())
					&& cons.cdr() instanceof LispCons named) {
				bindings.add(list(named.car(), environment));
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
		bind.add(arguments);
		bind.add(list(block));
		LispVal expander = list(bind);
		if (wholePattern != null) {
			expander = list(new LispSymbol(LispNames.DESTRUCTURING_BIND), wholePattern, whole, expander);
		}
		if (!bindings.isEmpty()) {
			expander = list(new LispSymbol(LispNames.LET), list(bindings), expander);
		}
		return expander;
	}

	private static LispSymbol argumentsSymbol() {
		return new LispSymbol(ARGUMENTS);
	}

	private static LispVal quote(LispVal datum) {
		return list(ReaderSymbols.QUOTE, datum);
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
