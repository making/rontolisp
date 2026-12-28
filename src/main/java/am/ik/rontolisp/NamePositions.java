package am.ik.rontolisp;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Which lists of a standard form are no forms: a lambda list, a binding, a clause, a
 * slot. What stands first in one is a name, a key or a form of its own. A program may
 * bind any {@code cl} symbol that is no variable (CLHS 11.1.2.1.2.1), so the name may be
 * an operator's, and {@code (let ((in-package x)) ...)} switches no package.
 *
 * <p>
 * {@code macro.CallSiteWalk} knows the same shapes for the passes over surface forms;
 * this is the part {@link PackageResolver}, below them, reads every symbol of a form by.
 */
final class NamePositions {

	/** What stands at an argument position. */
	enum Kind {

		/** A form. */
		FORM,

		/** A list of forms, whatever is first in it: a clause, a slot, a binding. */
		LIST,

		/** A list of those. */
		LISTS,

		/** A lambda list or a pattern, a list in it a pattern or an entry. */
		LAMBDA_LIST,

		/** A method's lambda list: {@code (variable specializer)} is no pattern. */
		METHOD_LAMBDA_LIST,

		/** {@code (name lambda-list form...)}: a local function, a handler's clause. */
		FUNCTION,

		/** A list of those. */
		FUNCTIONS

	}

	/** The operators {@link #at} answers anything but {@link Kind#FORM} for. */
	private static final Set<String> HOLDERS = Set.of(LispNames.LET, LispNames.LET_STAR, LispNames.PROG,
			LispNames.PROG_STAR, LispNames.SYMBOL_MACROLET, LispNames.HANDLER_BIND, LispNames.RESTART_BIND,
			LispNames.WITH_SLOTS, LispNames.WITH_ACCESSORS, LispNames.MULTIPLE_VALUE_BIND,
			LispNames.MULTIPLE_VALUE_SETQ, LispNames.DO, LispNames.DO_STAR, LispNames.DOLIST, LispNames.DOTIMES,
			LispNames.DO_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS, LispNames.DO_ALL_SYMBOLS, LispNames.WITH_OPEN_FILE,
			LispNames.WITH_OPEN_STREAM, LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_INPUT_FROM_STRING,
			LispNames.WITH_HASH_TABLE_ITERATOR, LispNames.WITH_PACKAGE_ITERATOR, LispNames.WITH_SIMPLE_RESTART,
			LispNames.PPRINT_LOGICAL_BLOCK, LispNames.PRINT_UNREADABLE_OBJECT, LispNames.WITH_MUTEX,
			LispNames.WITH_LOCK_HELD, LispNames.WITH_RECURSIVE_LOCK_HELD, LispNames.LAMBDA, LispNames.ASYNC_LAMBDA,
			LispNames.DESTRUCTURING_BIND, LispNames.DEFUN, LispNames.ASYNC_DEFUN, LispNames.DEFMACRO, LispNames.DEFTYPE,
			LispNames.DEFINE_COMPILER_MACRO, LispNames.DEFINE_SETF_EXPANDER, LispNames.DEFINE_MODIFY_MACRO,
			LispNames.DEFINE_METHOD_COMBINATION, LispNames.DEFSETF, LispNames.DEFGENERIC, LispNames.DEFMETHOD,
			LispNames.DEFCLASS, LispNames.DEFINE_CONDITION, LispNames.DEFSTRUCT, LispNames.FLET, LispNames.LABELS,
			LispNames.MACROLET, LispNames.HANDLER_CASE, LispNames.RESTART_CASE, LispNames.COND, LispNames.TYPECASE,
			LispNames.ETYPECASE, LispNames.CTYPECASE, LispNames.ASSERT, LispNames.LOOP, ":METHOD", ":CONSTRUCTOR",
			":INCLUDE");

	private NamePositions() {
	}

	/**
	 * Whether a form of the operator may hold a list that is no form.
	 * @param operator the operator, unqualified, or a definition option's keyword
	 * @return whether {@link #at} is worth asking
	 */
	static boolean heldBy(String operator) {
		return HOLDERS.contains(operator);
	}

	/**
	 * What stands at an argument position of a form.
	 * @param operator the form's operator, as {@link #heldBy} takes it
	 * @param form the form
	 * @param index the position, 1 for the first argument
	 * @return what it holds
	 */
	static Kind at(String operator, LispCons form, int index) {
		return switch (operator) {
			case LispNames.LET, LispNames.LET_STAR, LispNames.PROG, LispNames.PROG_STAR, LispNames.SYMBOL_MACROLET,
					LispNames.HANDLER_BIND, LispNames.RESTART_BIND, LispNames.WITH_SLOTS, LispNames.WITH_ACCESSORS ->
				index == 1 ? Kind.LISTS : Kind.FORM;
			case LispNames.DO, LispNames.DO_STAR -> index == 1 ? Kind.LISTS : index == 2 ? Kind.LIST : Kind.FORM;
			case LispNames.LAMBDA, LispNames.ASYNC_LAMBDA, LispNames.DESTRUCTURING_BIND ->
				index == 1 ? Kind.LAMBDA_LIST : Kind.FORM;
			case LispNames.DEFUN, LispNames.ASYNC_DEFUN, LispNames.DEFMACRO, LispNames.DEFTYPE,
					LispNames.DEFINE_COMPILER_MACRO, LispNames.DEFINE_SETF_EXPANDER, LispNames.DEFINE_MODIFY_MACRO,
					LispNames.DEFGENERIC, ":CONSTRUCTOR" ->
				index == 2 ? Kind.LAMBDA_LIST : Kind.FORM;
			case LispNames.DEFSETF -> index == 2 ? Kind.LAMBDA_LIST : index == 3 ? Kind.LIST : Kind.FORM;
			case LispNames.DEFINE_METHOD_COMBINATION ->
				index == 2 ? Kind.LAMBDA_LIST : index == 3 ? Kind.LISTS : Kind.FORM;
			case LispNames.DEFMETHOD -> index == methodLambdaList(form, 2) ? Kind.METHOD_LAMBDA_LIST : Kind.FORM;
			case ":METHOD" -> index == methodLambdaList(form, 1) ? Kind.METHOD_LAMBDA_LIST : Kind.FORM;
			case LispNames.DEFCLASS, LispNames.DEFINE_CONDITION ->
				index == 2 ? Kind.LIST : index == 3 ? Kind.LISTS : Kind.FORM;
			case LispNames.DEFSTRUCT, LispNames.COND -> Kind.LIST;
			case ":INCLUDE", LispNames.TYPECASE, LispNames.ETYPECASE, LispNames.CTYPECASE ->
				index >= 2 ? Kind.LIST : Kind.FORM;
			case LispNames.ASSERT -> index == 2 ? Kind.LIST : Kind.FORM;
			case LispNames.FLET, LispNames.LABELS, LispNames.MACROLET -> index == 1 ? Kind.FUNCTIONS : Kind.FORM;
			case LispNames.HANDLER_CASE, LispNames.RESTART_CASE -> index >= 2 ? Kind.FUNCTION : Kind.FORM;
			case LispNames.LOOP -> bindsInLoop(form, index) ? Kind.LAMBDA_LIST : Kind.FORM;
			// The rest take one: (dolist (variable list) ...), (print-unreadable-object
			// (object stream) ...), (multiple-value-bind (variable ...) ...).
			default -> index == 1 && heldBy(operator) ? Kind.LIST : Kind.FORM;
		};
	}

	/**
	 * Rebuilds what stands at an argument position around its names and forms.
	 * @param held what stands there
	 * @param kind what it is
	 * @param element what a name, or a list that is a form, becomes
	 * @return the rebuilt list, {@code held} itself when nothing in it changed
	 */
	static LispVal map(LispVal held, Kind kind, UnaryOperator<LispVal> element) {
		if (kind == Kind.FORM || !(held instanceof LispCons list)) {
			return element.apply(held);
		}
		List<LispVal> elements = new ArrayList<>();
		boolean changed = false;
		boolean entries = false;
		LispVal rest = list;
		for (; rest instanceof LispCons cell; rest = cell.cdr()) {
			LispVal part = cell.car();
			if (part instanceof LispSymbol symbol && symbol.isLambdaListKeyword()) {
				entries = switch (symbol.name()) {
					case LispNames.LAMBDA_OPTIONAL, LispNames.LAMBDA_KEY, LispNames.LAMBDA_AUX -> true;
					default -> false;
				};
			}
			Kind inner = switch (kind) {
				case LISTS -> Kind.LIST;
				case FUNCTIONS -> Kind.FUNCTION;
				case FUNCTION -> elements.size() == 1 ? Kind.LAMBDA_LIST : Kind.FORM;
				case METHOD_LAMBDA_LIST -> Kind.LIST;
				case LAMBDA_LIST -> entries ? Kind.LIST : Kind.LAMBDA_LIST;
				default -> Kind.FORM;
			};
			// An entry's variable may be a pattern, or a key and one: ((:k (a b))
			// default).
			LispVal mapped = kind == Kind.LAMBDA_LIST && entries && part instanceof LispCons entry
					&& entry.car() instanceof LispCons
							? SourceProvenance.inherit(entry, LispCons.rebuilt(entry,
									map(entry.car(), Kind.LAMBDA_LIST, element), map(entry.cdr(), Kind.LIST, element)))
							: map(part, inner, element);
			changed |= mapped != part;
			elements.add(mapped);
		}
		LispVal result = rest instanceof LispNil ? rest : element.apply(rest);
		if (!changed && result == rest) {
			return list;
		}
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return SourceProvenance.inherit(list, result);
	}

	// A method's lambda list is the first list behind its name and its qualifiers.
	private static int methodLambdaList(LispCons form, int from) {
		int index = 0;
		for (LispVal rest = form; rest instanceof LispCons cell; rest = cell.cdr()) {
			if (index >= from && (cell.car() instanceof LispCons || cell.car() instanceof LispNil)) {
				return index;
			}
			index++;
		}
		return -1;
	}

	// Loop keywords are compared by name, whatever their package.
	private static boolean bindsInLoop(LispCons form, int index) {
		LispVal rest = form;
		for (int i = 1; i < index && rest instanceof LispCons cell; i++) {
			rest = cell.cdr();
		}
		if (!(rest instanceof LispCons cell) || !(cell.car() instanceof LispSymbol keyword)) {
			return false;
		}
		PackageRegistry.QualifiedName name = keyword.qualifiedName();
		return switch (name == null ? keyword.name() : name.member()) {
			case "FOR", "AS", "WITH", "AND" -> true;
			default -> false;
		};
	}

}
