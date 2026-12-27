package am.ik.rontolisp.macro;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SpecialDeclarations;

/**
 * The variables a body may give another value: the names it assigns
 * ({@link AssignedVariables}) or binds again, anywhere in it. Reads forms in which the
 * program's own macros are expanded and the standard ones are not, and expands none, so
 * the names the expander numbers stay the ones they were. The answer may hold a name
 * nothing changes and never misses one: the operators whose parts are known are listed
 * here, and any other that is no function counts as changing every name in its form.
 */
public final class ChangedVariables {

	private final Set<String> names = new HashSet<>();

	private ChangedVariables() {
	}

	/**
	 * {@return the names the bindings and the forms under them assign or bind}
	 * @param bindings the bindings, each {@code name} or {@code (name form)}
	 * @param body the forms
	 */
	public static Set<String> in(List<LispVal> bindings, List<LispVal> body) {
		ChangedVariables changed = new ChangedVariables();
		bindings.forEach(changed::binding);
		body.forEach(changed::form);
		return changed.names;
	}

	private void form(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (!(cons.car() instanceof LispSymbol operator)) {
			// ((lambda (x) ...) arg...)
			forms(cons);
			return;
		}
		if (SpecialDeclarations.isDeclaration(cons)) {
			// (locally (declare (special x)) ...): the name is another variable there.
			this.names.addAll(SpecialDeclarations.leading(List.of(cons), false));
			return;
		}
		LispVal args = cons.cdr();
		if (AssignedVariables.MODIFY_OPERATORS.contains(operator.name()) && cons.isProperList()) {
			AssignedVariables.places(operator.name(), cons.toList()).forEach(this::place);
			forms(args);
			return;
		}
		switch (operator.name()) {
			case LispNames.QUOTE, LispNames.UNSPELLED_QUOTE -> {
			}
			case LispNames.PROGN, LispNames.IF, LispNames.WHEN, LispNames.UNLESS, LispNames.AND, LispNames.OR,
					LispNames.PROG1, LispNames.PROG2, LispNames.LOCALLY, LispNames.WHILE, LispNames.BLOCK,
					LispNames.RETURN_FROM, LispNames.RETURN, LispNames.TAGBODY, LispNames.GO, LispNames.CATCH,
					LispNames.THROW, LispNames.UNWIND_PROTECT, LispNames.THE, LispNames.EVAL_WHEN, LispNames.FUNCTION,
					LispNames.MULTIPLE_VALUE_LIST, LispNames.MULTIPLE_VALUE_CALL, LispNames.MULTIPLE_VALUE_PROG1,
					LispNames.NTH_VALUE, LispNames.IGNORE_ERRORS, LispNames.TIME ->
				// A name or a type among the forms reads as a form that changes nothing.
				forms(args);
			case LispNames.LET, LispNames.LET_STAR, LispNames.PROG, LispNames.PROG_STAR, LispNames.WITH_SLOTS,
					LispNames.WITH_ACCESSORS -> {
				each(car(args), this::binding);
				forms(cdr(args));
			}
			case LispNames.DO, LispNames.DO_STAR -> {
				each(car(args), this::binding);
				forms(car(cdr(args)));
				forms(cdr(cdr(args)));
			}
			case LispNames.DOLIST, LispNames.DOTIMES, LispNames.DO_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS,
					LispNames.DO_ALL_SYMBOLS, LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM,
					LispNames.WITH_OUTPUT_TO_STRING -> {
				binding(car(args));
				forms(cdr(args));
			}
			case LispNames.LAMBDA, LispNames.MULTIPLE_VALUE_BIND, LispNames.DESTRUCTURING_BIND,
					LispNames.WITH_INPUT_FROM_STRING -> {
				every(car(args));
				forms(cdr(args));
			}
			case LispNames.FLET, LispNames.LABELS -> {
				each(car(args), this::function);
				forms(cdr(args));
			}
			case LispNames.HANDLER_CASE, LispNames.RESTART_CASE -> {
				form(car(args));
				each(cdr(args), this::function);
			}
			case LispNames.HANDLER_BIND, LispNames.RESTART_BIND -> {
				each(car(args), binding -> forms(cdr(binding)));
				forms(cdr(args));
			}
			case LispNames.SYMBOL_MACROLET -> {
				// Assigning the name assigns the place it stands for.
				each(car(args), this::binding);
				each(car(args), binding -> place(car(cdr(binding))));
				forms(cdr(args));
			}
			case LispNames.COND -> each(args, this::forms);
			case LispNames.CASE, LispNames.ECASE, LispNames.TYPECASE, LispNames.ETYPECASE -> {
				form(car(args));
				each(cdr(args), clause -> forms(cdr(clause)));
			}
			case LispNames.CCASE, LispNames.CTYPECASE -> {
				// The store-value restart assigns the place, here and below.
				place(car(args));
				form(car(args));
				each(cdr(args), clause -> forms(cdr(clause)));
			}
			case LispNames.CHECK_TYPE -> {
				place(car(args));
				form(car(args));
			}
			case LispNames.ASSERT -> {
				each(car(cdr(args)), this::place);
				forms(args);
			}
			case LispNames.PRINT_UNREADABLE_OBJECT, LispNames.WITH_MUTEX_QUALIFIED, LispNames.WITH_LOCK_HELD_QUALIFIED,
					LispNames.WITH_RECURSIVE_LOCK_HELD_QUALIFIED -> {
				forms(car(args));
				forms(cdr(args));
			}
			case LispNames.LOOP -> {
				boolean data = false;
				for (LispVal rest = args; rest instanceof LispCons cell; rest = cell.cdr()) {
					if (data) {
						every(cell.car());
					}
					else {
						form(cell.car());
					}
					data = cell.car() instanceof LispSymbol keyword && keyword.isLoopDataKeyword();
				}
			}
			default -> {
				if (isFunction(operator)) {
					forms(args);
				}
				else {
					every(args);
				}
			}
		}
	}

	private static final Set<String> MACROS = Set.copyOf(PackageRegistry.runtimeMacroNames());

	/** The built-in packages of functions alone, whose own methods call them. */
	private static final Set<String> FUNCTION_PACKAGES = Set.of(LispNames.GEOM_PKG, LispNames.LINALG_PKG);

	/**
	 * Whether a call of the operator evaluates its arguments: it is no standard operator
	 * without a function and no name of a built-in package, whose macros
	 * ({@code uiop:while-collecting}) are still to be expanded, but of one that has none.
	 */
	private static boolean isFunction(LispSymbol operator) {
		PackageRegistry.QualifiedName qualified = operator.qualifiedName();
		return qualified != null
				? !PackageRegistry.isBuiltinPackageName(qualified.pkg()) || FUNCTION_PACKAGES.contains(qualified.pkg())
				: !MACROS.contains(operator.name())
						&& !PackageRegistry.ansiSpecialOperatorNames().contains(operator.name());
	}

	private void forms(LispVal list) {
		each(list, this::form);
	}

	/** {@code name} or {@code (name form...)}. */
	private void binding(LispVal binding) {
		every(binding instanceof LispCons cons ? cons.car() : binding);
		forms(cdr(binding));
	}

	/** {@code (name lambda-list form...)}. */
	private void function(LispVal definition) {
		every(car(cdr(definition)));
		forms(cdr(cdr(definition)));
	}

	private void place(LispVal place) {
		AssignedVariables.collectPlace(place, this.names);
	}

	/** Every name in the data. */
	private void every(LispVal data) {
		if (data instanceof LispSymbol symbol) {
			this.names.add(symbol.name());
		}
		else if (!(car(data) instanceof LispSymbol head && LispNames.isQuote(head.name()))) {
			each(data, this::every);
		}
	}

	private static void each(LispVal list, Consumer<LispVal> action) {
		LispVal rest = list;
		while (rest instanceof LispCons cell) {
			action.accept(cell.car());
			rest = cell.cdr();
		}
		if (rest instanceof LispSymbol) {
			// The tail of a dotted pattern: (a . rest).
			action.accept(rest);
		}
	}

	private static LispVal car(LispVal list) {
		return list instanceof LispCons cell ? cell.car() : LispNil.INSTANCE;
	}

	private static LispVal cdr(LispVal list) {
		return list instanceof LispCons cell ? cell.cdr() : LispNil.INSTANCE;
	}

}
