package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.UnaryOperator;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.UiopExports;
import org.jspecify.annotations.Nullable;

/**
 * The one walk every call-site rewrite over surface forms takes: it offers the rewriter
 * each list in a CODE position and keeps the positions that are not code -- a binding's
 * variable, a lambda list's names (its default forms are code), a {@code case} key, a
 * {@code handler-case} clause's type and variable, a slot specification, a declaration, a
 * type, a {@code loop} destructuring pattern, the name in a {@code with-} macro's list,
 * quoted data. A lexical variable may be named like a function ({@code close},
 * {@code listen}, {@code read-line}: CLHS 11.1.2.1.2.1 allows binding any {@code cl}
 * symbol that is not a variable), so {@code (let ((close s)) ...)} holds a binding, not a
 * call of {@code close}, and {@code (case k (close 1))} a key.
 *
 * <p>
 * The walk runs on the forms the CLI front end hands the backends, where the built-in
 * macros are still unexpanded, so it knows their shapes too. It keeps cons identity
 * wherever nothing changed ({@link LispCons#rebuiltList}), so a source position below an
 * untouched form survives.
 */
public final class CallSiteWalk {

	private CallSiteWalk() {
	}

	/** A call-site rewrite: what to make of each list in a code position. */
	public interface Rewriter {

		/**
		 * The replacement of a proper list in a code position headed by a symbol, or null
		 * to let the walk take it apart -- by its shape for a binding or definition form,
		 * element by element for anything else.
		 * @param form the list
		 * @param head its head
		 * @return the replacement, or null
		 */
		@Nullable LispVal call(LispCons form, LispSymbol head);

		/**
		 * The replacement of any other list in a code position -- one no symbol heads
		 * ({@code nil} and {@code t} are none, and name a local function all the same),
		 * or one with a dotted tail -- or null to walk what it holds.
		 * @param form the list
		 * @return the replacement, or null
		 */
		default @Nullable LispVal other(LispCons form) {
			return null;
		}

		/**
		 * The rewriter where the form being walked binds functions or local macros: in
		 * the body of a {@code flet}, a {@code labels} (its definitions too), a
		 * {@code macrolet} or an iterator macro, whose list names a local macro.
		 * @param names the function names as written, a {@code (setf name)}, {@code nil}
		 * or {@code t} among them
		 * @return the rewriter where they are bound
		 */
		default Rewriter binding(List<LispVal> names) {
			return this;
		}

		/**
		 * The rewriter of a function body nested in the form being walked.
		 * @param definer the defining operator's standard name ({@code DEFUN},
		 * {@code LAMBDA}, {@code FLET}, ..., {@code DEFSTRUCT} for the code in a
		 * structure's options, or a {@code rontolisp:} async definer)
		 * @return the rewriter of that body
		 */
		default Rewriter body(String definer) {
			return this;
		}

		/**
		 * The rewriter of the definition of a function in the {@code flet} or
		 * {@code labels} being walked: its lambda list's default forms and its body.
		 * @param definer the defining operator, as {@link #body} takes it
		 * @param definition the {@code (name lambda-list form...)}
		 * @return the rewriter of that definition
		 */
		default Rewriter localFunction(String definer, LispCons definition) {
			return body(definer);
		}

		/**
		 * Sees a symbol in a code position: a variable reference (or a constant). A
		 * call's operator, a binding's variable and a place the walk takes apart are not
		 * code positions.
		 * @param symbol the symbol
		 */
		default void variable(LispSymbol symbol) {
		}

		/**
		 * Sees a list the walk put together again because something in it changed.
		 * @param original the list it was
		 * @param rebuilt what it is now
		 * @return the list to use: {@code rebuilt}, or a copy that stands where
		 * {@code original} stood ({@link SourceProvenance#inherit})
		 */
		default LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return rebuilt;
		}

	}

	/**
	 * Walks one form.
	 * @param form the form, in a code position
	 * @param rewriter the rewrite
	 * @return the rewritten form, or {@code form} itself when nothing changed
	 */
	public static LispVal walk(LispVal form, Rewriter rewriter) {
		if (!(form instanceof LispCons cons)) {
			if (form instanceof LispSymbol symbol) {
				rewriter.variable(symbol);
			}
			return form;
		}
		LispVal replaced = cons.car() instanceof LispSymbol head && cons.isProperList() ? rewriter.call(cons, head)
				: rewriter.other(cons);
		return replaced != null ? replaced : parts(cons, rewriter);
	}

	/**
	 * Walks what a list in a code position holds, without offering the rewriter the list
	 * itself: by its shape for a binding or definition form, element by element for
	 * anything else. What a walk that has looked at the form itself goes on with.
	 * @param form the list
	 * @param rewriter the rewrite
	 * @return the rewritten form, or {@code form} itself when nothing changed
	 */
	public static LispVal parts(LispCons form, Rewriter rewriter) {
		LispVal shaped = form.car() instanceof LispSymbol head && form.isProperList()
				? byShape(form, standardName(head), rewriter) : null;
		if (shaped != null) {
			return shaped;
		}
		LispVal operator = form.car() instanceof LispSymbol ? form.car() : walk(form.car(), rewriter);
		return changed(form, LispCons.rebuilt(form, operator, arguments(form.cdr(), rewriter)), rewriter);
	}

	private static LispVal changed(LispCons original, LispVal walked, Rewriter rewriter) {
		return walked == original ? original : rewriter.rebuilt(original, walked);
	}

	private static LispVal rebuilt(LispCons original, List<LispVal> elements, Rewriter rewriter) {
		return changed(original, LispCons.rebuiltList(original, elements), rewriter);
	}

	/**
	 * Walks a call's arguments: each element of the list is a form. The tail is walked
	 * element-wise and never re-read as a call, so an argument sequence starting with an
	 * operator-named symbol -- {@code (error 'ty :format-control format)} -- stays data.
	 * @param tail the argument list
	 * @param rewriter the rewrite
	 * @return the rewritten list, or {@code tail} itself when nothing changed
	 */
	public static LispVal arguments(LispVal tail, Rewriter rewriter) {
		return LispTrees.rebuildSpine(tail, node -> node instanceof LispCons ? null : node,
				element -> walk(element, rewriter));
	}

	/**
	 * Walks a {@code (lambda lambda-list body...)} form with its body under the given
	 * rewriter, for a rewriter that knows the body's context better than its own
	 * {@link Rewriter#body} does (an asynchronous thunk).
	 * @param lambda the lambda form
	 * @param body the rewriter of the lambda list's default forms and the body
	 * @return the rewritten form
	 */
	public static LispVal lambda(LispCons lambda, Rewriter body) {
		return function(lambda, lambda.toList(), 1, body);
	}

	/**
	 * Whether a call of the form satisfies a test: what a scan of a program for the calls
	 * of an operator asks. A name spelled like the operator is no call where the program
	 * binds it, names a slot by it or keys a {@code case} with it, and an argument list
	 * whose rest starts with a variable of that name is none of it either.
	 * @param form the form, in a code position
	 * @param test the test of a list in a code position headed by a symbol, quoted data
	 * offered as the {@code quote} form that holds it
	 * @return whether one satisfies it
	 */
	public static boolean anyCall(LispVal form, BiPredicate<LispCons, LispSymbol> test) {
		boolean[] found = { false };
		walk(form, (call, head) -> {
			found[0] = found[0] || test.test(call, head);
			return found[0] ? call : null;
		});
		return found[0];
	}

	/**
	 * Replaces the forms a {@code defstruct}'s options hold: the initforms of the slots
	 * an {@code :include} overrides, the defaults of a {@code :constructor}'s lambda list
	 * and a printer's lambda expression.
	 * @param nameAndOptions the structure's name, or the list of it and its options
	 * @param form what a form becomes
	 * @return the name and options, themselves when no form changed
	 */
	public static LispVal mapStructureOptionForms(LispVal nameAndOptions, UnaryOperator<LispVal> form) {
		if (!(nameAndOptions instanceof LispCons cons) || !cons.isProperList()) {
			return nameAndOptions;
		}
		List<LispVal> options = cons.toList();
		for (int i = 1; i < options.size(); i++) {
			if (!(options.get(i) instanceof LispCons option) || !option.isProperList()
					|| !(option.car() instanceof LispSymbol key)) {
				continue;
			}
			List<LispVal> parts = option.toList();
			switch (key.name()) {
				case ":INCLUDE" -> {
					for (int j = 2; j < parts.size(); j++) {
						if (parts.get(j) instanceof LispCons slot && slot.isProperList()
								&& slot.cdr() instanceof LispCons) {
							List<LispVal> slotParts = slot.toList();
							slotParts.set(1, form.apply(slotParts.get(1)));
							parts.set(j, LispCons.rebuiltList(slot, slotParts));
						}
					}
				}
				case ":CONSTRUCTOR" -> {
					if (parts.size() > 2) {
						parts.set(2, LambdaLists.mapDefaults(parts.get(2), false, form));
					}
				}
				case ":PRINT-FUNCTION", ":PRINT-OBJECT" -> {
					if (parts.size() > 1 && parts.get(1) instanceof LispCons) {
						parts.set(1, form.apply(parts.get(1)));
					}
				}
				default -> {
				}
			}
			options.set(i, LispCons.rebuiltList(option, parts));
		}
		return LispCons.rebuiltList(cons, options);
	}

	// A CL symbol's spelling, unqualified, or the name as it stands: a front end that
	// runs before package resolution still sees the explicit cl:let a program wrote.
	private static String standardName(LispSymbol head) {
		PackageRegistry.QualifiedName qn = head.qualifiedName();
		return qn != null && (LispNames.CL_PKG.equals(qn.pkg()) || "COMMON-LISP".equals(qn.pkg())) ? qn.member()
				: head.name();
	}

	private static @Nullable LispVal byShape(LispCons cons, String op, Rewriter rewriter) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2) {
			return null;
		}
		return switch (op) {
			case LispNames.QUOTE, LispNames.UNSPELLED_QUOTE, LispNames.DEFMACRO, LispNames.DEFPACKAGE,
					LispNames.DECLARE, LispNames.DECLAIM ->
				cons;
			case LispNames.MACROLET -> {
				List<LispVal> out = new ArrayList<>(parts);
				walkFrom(out, parts, 2, rewriter.binding(definedNames(parts.get(1))));
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.DEFUN, LispNames.ASYNC_DEFUN_QUALIFIED, LispNames.DEFTYPE, LispNames.DEFINE_COMPILER_MACRO,
					LispNames.DEFINE_MODIFY_MACRO, LispNames.DEFINE_SETF_EXPANDER ->
				function(cons, parts, 2, rewriter.body(op));
			// (definer name lambda-list (variable...) form...), a method group a
			// variable too, or a short form of names.
			case LispNames.DEFSETF, LispNames.DEFINE_METHOD_COMBINATION ->
				parts.size() < 4 || parts.get(2) instanceof LispSymbol ? null
						: function(cons, parts, 2, 4, rewriter.body(op));
			case LispNames.LAMBDA, LispNames.ASYNC_LAMBDA_QUALIFIED -> function(cons, parts, 1, rewriter.body(op));
			case LispNames.DEFMETHOD -> function(cons, parts, lambdaListAfterQualifiers(parts, 2), rewriter.body(op));
			case LispNames.FLET, LispNames.LABELS -> {
				List<LispVal> out = new ArrayList<>(parts);
				Rewriter inner = rewriter.binding(definedNames(parts.get(1)));
				Rewriter definitions = LispNames.LABELS.equals(op) ? inner : rewriter;
				out.set(1,
						mapList(parts.get(1), def -> def instanceof LispCons defCons && defCons.isProperList()
								? function(defCons, defCons.toList(), 1, definitions.localFunction(op, defCons)) : def,
								rewriter));
				walkFrom(out, parts, 2, inner);
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.LET, LispNames.LET_STAR, LispNames.PROG, LispNames.PROG_STAR, LispNames.SYMBOL_MACROLET,
					LispNames.HANDLER_BIND, LispNames.RESTART_BIND ->
				withBindings(cons, parts, rewriter, -1);
			case LispNames.DO, LispNames.DO_STAR -> withBindings(cons, parts, rewriter, 2);
			case LispNames.DOLIST, LispNames.DOTIMES, LispNames.DO_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS,
					LispNames.DO_ALL_SYMBOLS, LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM,
					LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_INPUT_FROM_STRING, LispNames.WITH_SIMPLE_RESTART,
					LispNames.PPRINT_LOGICAL_BLOCK, LispNames.USOCKET_WITH_CONNECTED_SOCKET_QUALIFIED,
					LispNames.USOCKET_WITH_SERVER_SOCKET_QUALIFIED, LispNames.USOCKET_WITH_SOCKET_LISTENER_QUALIFIED,
					LispNames.USOCKET_WITH_MAPPED_CONDITIONS_QUALIFIED ->
				specThenWalk(cons, parts, 1, rewriter);
			// (with-client-socket (socket stream host port ...) body...)
			case LispNames.USOCKET_WITH_CLIENT_SOCKET_QUALIFIED -> specThenWalk(cons, parts, 2, rewriter);
			// The name of the spec is a local macro's in the body.
			case LispNames.WITH_HASH_TABLE_ITERATOR, LispNames.WITH_PACKAGE_ITERATOR -> specThenWalk(cons, parts, 1,
					rewriter, parts.get(1) instanceof LispCons spec ? rewriter.binding(List.of(spec.car())) : rewriter);
			// (print-unreadable-object (object stream &key ...) body...): every
			// element of the spec is a form, its head included.
			case LispNames.PRINT_UNREADABLE_OBJECT, LispNames.WITH_COMPILATION_UNIT, LispNames.WITH_MUTEX_QUALIFIED,
					LispNames.WITH_LOCK_HELD_QUALIFIED, LispNames.WITH_RECURSIVE_LOCK_HELD_QUALIFIED ->
				specThenWalk(cons, parts, 0, rewriter);
			// (eval-when (situation...) form...), (the type form) and names.
			case LispNames.MULTIPLE_VALUE_BIND, LispNames.MULTIPLE_VALUE_SETQ, LispNames.WITH_SLOTS,
					LispNames.WITH_ACCESSORS, LispNames.THE, LispNames.EVAL_WHEN ->
				keepThenWalk(cons, parts, 2, rewriter);
			case LispNames.DESTRUCTURING_BIND -> {
				List<LispVal> out = new ArrayList<>(parts);
				out.set(1, LambdaLists.mapDefaults(parts.get(1), true, form -> walk(form, rewriter)));
				walkFrom(out, parts, 2, rewriter);
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.CASE, LispNames.ECASE, LispNames.CCASE, LispNames.TYPECASE, LispNames.ETYPECASE,
					LispNames.CTYPECASE ->
				clauses(cons, parts, 1, rewriter);
			case LispNames.HANDLER_CASE, LispNames.RESTART_CASE -> {
				// (op form (name lambda-list form...)...): a clause is a function.
				List<LispVal> out = new ArrayList<>(parts);
				out.set(1, walk(parts.get(1), rewriter));
				for (int i = 2; i < parts.size(); i++) {
					if (parts.get(i) instanceof LispCons clause && clause.isProperList()) {
						out.set(i, function(clause, clause.toList(), 1, rewriter));
					}
				}
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.COND -> clauses(cons, parts, 0, rewriter);
			case LispNames.SETF, LispNames.PSETF, LispNames.INCF, LispNames.DECF, LispNames.POP, LispNames.REMF,
					LispNames.PUSH, LispNames.PUSHNEW, LispNames.ROTATEF, LispNames.SHIFTF -> {
				List<LispVal> out = new ArrayList<>(parts.size());
				out.add(parts.get(0));
				for (int i = 1; i < parts.size(); i++) {
					out.add(isPlacePosition(op, i, parts.size()) ? place(parts.get(i), rewriter)
							: walk(parts.get(i), rewriter));
				}
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.CHECK_TYPE -> {
				// (check-type place type [string]): the type is data.
				List<LispVal> out = new ArrayList<>(parts);
				out.set(1, walk(parts.get(1), rewriter));
				walkFrom(out, parts, 3, rewriter);
				yield WrittenReports.keeping(cons, rebuilt(cons, out, rewriter));
			}
			case LispNames.ASSERT -> {
				// (assert test [(place...) [datum argument...]]): the list is no call.
				List<LispVal> out = new ArrayList<>(parts);
				out.set(1, walk(parts.get(1), rewriter));
				if (parts.size() > 2) {
					out.set(2, mapList(parts.get(2), place -> walk(place, rewriter), rewriter));
				}
				walkFrom(out, parts, 3, rewriter);
				yield WrittenReports.keeping(cons, rebuilt(cons, out, rewriter));
			}
			case LispNames.DEFCLASS, LispNames.DEFINE_CONDITION -> {
				if (parts.size() < 4) {
					yield cons;
				}
				List<LispVal> out = new ArrayList<>(parts);
				out.set(3, mapList(parts.get(3), slot -> slot(slot, false, rewriter), rewriter));
				for (int i = 4; i < parts.size(); i++) {
					out.set(i, classOption(parts.get(i), rewriter));
				}
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.DEFSTRUCT -> {
				List<LispVal> out = new ArrayList<>(parts);
				Rewriter body = rewriter.body(op);
				out.set(1, mapStructureOptionForms(parts.get(1), form -> walk(form, body)));
				int slotsFrom = parts.size() > 2 && parts.get(2) instanceof LispString ? 3 : 2;
				for (int i = slotsFrom; i < parts.size(); i++) {
					out.set(i, slot(parts.get(i), true, rewriter));
				}
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.DEFGENERIC -> {
				// (defgeneric name lambda-list option...): an option is data but a
				// (:method qualifier* lambda-list body...), which is a method.
				List<LispVal> out = new ArrayList<>(parts);
				for (int i = 3; i < parts.size(); i++) {
					if (parts.get(i) instanceof LispCons option && option.isProperList()
							&& option.car() instanceof LispSymbol key && ":METHOD".equals(key.name())) {
						List<LispVal> method = option.toList();
						out.set(i, function(option, method, lambdaListAfterQualifiers(method, 1),
								rewriter.body(LispNames.DEFMETHOD)));
					}
				}
				yield rebuilt(cons, out, rewriter);
			}
			case LispNames.LOOP -> {
				// A list in a variable or type position is data: a destructuring pattern
				// is a tree of variables.
				List<LispVal> out = new ArrayList<>(parts.size());
				out.add(parts.get(0));
				for (int i = 1; i < parts.size(); i++) {
					boolean data = parts.get(i) instanceof LispCons && parts.get(i - 1) instanceof LispSymbol key
							&& key.isLoopDataKeyword();
					out.add(data ? parts.get(i) : walk(parts.get(i), rewriter));
				}
				yield rebuilt(cons, out, rewriter);
			}
			default -> op.startsWith(LispNames.UIOP_PKG) ? byUiopShape(cons, parts, rewriter) : null;
		};
	}

	// The macros of uiop that hold a list which is no call.
	private static @Nullable LispVal byUiopShape(LispCons cons, List<LispVal> parts, Rewriter rewriter) {
		PackageRegistry.QualifiedName name = cons.car() instanceof LispSymbol op ? op.qualifiedName() : null;
		if (name == null || !UiopExports.denotes(name.pkg(), name.member(), name.member())) {
			return null;
		}
		return switch (name.member()) {
			// (operator (variable form...) body...)
			case LispNames.WITH_INPUT, LispNames.WITH_OUTPUT, LispNames.WITH_INPUT_FILE, LispNames.WITH_OUTPUT_FILE,
					LispNames.WITH_NULL_INPUT, LispNames.WITH_NULL_OUTPUT, LispNames.WITH_STAGING_PATHNAME,
					LispNames.WITH_ENOUGH_PATHNAME ->
				specThenWalk(cons, parts, 1, rewriter);
			// (operator (form...) body...)
			case LispNames.WITH_TEMPORARY_FILE, LispNames.WITH_SAFE_IO_SYNTAX, LispNames.WITH_PATHNAME_DEFAULTS,
					LispNames.WITH_CURRENT_DIRECTORY, LispNames.WITH_MUFFLED_CONDITIONS, LispNames.WITH_DEPRECATION ->
				specThenWalk(cons, parts, 0, rewriter);
			// The bindings, or one of them without the list around it.
			case LispNames.IF_LET, LispNames.WHEN_LET, LispNames.WHEN_LET_STAR ->
				parts.get(1) instanceof LispCons bindings && bindings.car() instanceof LispSymbol
						? specThenWalk(cons, parts, 1, rewriter) : withBindings(cons, parts, rewriter, -1);
			case LispNames.OS_COND -> clauses(cons, parts, 0, rewriter);
			// (while-collecting (function...) body...)
			case LispNames.WHILE_COLLECTING ->
				keepThenWalk(cons, parts, 2, parts.get(1) instanceof LispCons names && names.isProperList()
						? rewriter.binding(names.toList()) : rewriter);
			default -> null;
		};
	}

	/**
	 * The names a {@code flet}, {@code labels} or {@code macrolet} defines, as
	 * {@link Rewriter#binding} takes them.
	 * @param definitions the list of definitions
	 * @return the names
	 */
	public static List<LispVal> definedNames(LispVal definitions) {
		List<LispVal> names = new ArrayList<>();
		for (LispVal cur = definitions; cur instanceof LispCons cell; cur = cell.cdr()) {
			if (cell.car() instanceof LispCons definition) {
				names.add(definition.car());
			}
		}
		return names;
	}

	/**
	 * The variables a form binds around what it holds: a function's parameters, the
	 * variable of a {@code dolist}, those of a {@code multiple-value-bind}, of a
	 * {@code handler-case} clause, of a {@code loop}. A name that is none of them may be
	 * among them, never one missing. A {@code let}, a {@code symbol-macrolet} and a form
	 * that binds functions answer none: their bindings are the caller's to read.
	 * @param form the form
	 * @return the names
	 */
	public static Set<String> boundVariables(LispCons form) {
		if (!(form.car() instanceof LispSymbol head) || !(form.cdr() instanceof LispCons rest)) {
			return Set.of();
		}
		Set<String> names = new HashSet<>();
		String op = standardName(head);
		switch (op) {
			case LispNames.LAMBDA, LispNames.ASYNC_LAMBDA_QUALIFIED, LispNames.MULTIPLE_VALUE_BIND,
					LispNames.DESTRUCTURING_BIND ->
				LambdaLists.collectDestructured(rest.car(), names);
			case LispNames.DEFUN, LispNames.ASYNC_DEFUN_QUALIFIED, LispNames.DEFMETHOD ->
				collectParameters(rest.cdr(), names);
			case LispNames.DEFGENERIC -> {
				for (LispVal tail = rest.cdr(); tail instanceof LispCons cell; tail = cell.cdr()) {
					if (cell.car() instanceof LispCons option) {
						// (:method qualifier* lambda-list form...)
						collectParameters(option.cdr(), names);
					}
				}
			}
			case LispNames.DO, LispNames.DO_STAR, LispNames.PROG, LispNames.PROG_STAR, LispNames.WITH_SLOTS,
					LispNames.WITH_ACCESSORS -> {
				for (LispVal tail = rest.car(); tail instanceof LispCons cell; tail = cell.cdr()) {
					collectVariable(cell.car(), names);
				}
			}
			case LispNames.DOLIST, LispNames.DOTIMES, LispNames.DO_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS,
					LispNames.DO_ALL_SYMBOLS, LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM,
					LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_INPUT_FROM_STRING ->
				collectVariable(rest.car(), names);
			case LispNames.HANDLER_CASE, LispNames.RESTART_CASE -> {
				for (LispVal tail = rest.cdr(); tail instanceof LispCons cell; tail = cell.cdr()) {
					if (cell.car() instanceof LispCons clause && clause.cdr() instanceof LispCons parameters) {
						LambdaLists.collectDestructured(parameters.car(), names);
					}
				}
			}
			case LispNames.LOOP -> {
				for (LispCons cell = rest; cell.cdr() instanceof LispCons next; cell = next) {
					if (cell.car() instanceof LispSymbol keyword && keyword.isLoopDataKeyword()) {
						LambdaLists.collectDestructured(next.car(), names);
					}
				}
			}
			default -> {
				PackageRegistry.QualifiedName name = head.qualifiedName();
				if (name != null && rest.car() instanceof LispCons bindings
						&& (name.member().startsWith("WITH-") || UiopExports.isUiopFamily(name.pkg()))) {
					// A macro of a library the walk knows: a socket's, a stream's.
					LambdaLists.collectDestructured(bindings, names);
				}
			}
		}
		return names;
	}

	// The parameters of a function whose lambda list follows a method's qualifiers.
	private static void collectParameters(LispVal tail, Set<String> names) {
		while (tail instanceof LispCons cell && cell.car() instanceof LispSymbol) {
			tail = cell.cdr();
		}
		if (tail instanceof LispCons cell) {
			LambdaLists.collectDestructured(cell.car(), names);
		}
	}

	private static void collectVariable(LispVal binding, Set<String> names) {
		if ((binding instanceof LispCons entry ? entry.car() : binding) instanceof LispSymbol variable) {
			names.add(variable.name());
		}
	}

	// (definer [name] lambda-list body...) with the lambda list at lambdaListAt: the
	// lambda list's default forms and the body are walked under the body's rewriter.
	private static LispVal function(LispCons cons, List<LispVal> parts, int lambdaListAt, Rewriter body) {
		return function(cons, parts, lambdaListAt, lambdaListAt + 1, body);
	}

	private static LispVal function(LispCons cons, List<LispVal> parts, int lambdaListAt, int bodyAt, Rewriter body) {
		if (lambdaListAt >= parts.size()) {
			return cons;
		}
		List<LispVal> out = new ArrayList<>(parts);
		out.set(lambdaListAt, mapList(parts.get(lambdaListAt), param -> clause(param, 1, body), body));
		walkFrom(out, parts, bodyAt, body);
		return rebuilt(cons, out, body);
	}

	// A defmethod's lambda list follows its qualifiers (symbols), which follow its name.
	private static int lambdaListAfterQualifiers(List<LispVal> parts, int from) {
		int i = from;
		while (i < parts.size() && parts.get(i) instanceof LispSymbol) {
			i++;
		}
		return i;
	}

	// (op (binding...) form...): a binding's variable stays, its value forms evaluate.
	// clauseAt, when not -1, is a following list every element of which is a form (do's
	// end-test clause).
	private static LispVal withBindings(LispCons cons, List<LispVal> parts, Rewriter rewriter, int clauseAt) {
		if (parts.size() < 2) {
			return cons;
		}
		List<LispVal> out = new ArrayList<>(parts);
		out.set(1, mapList(parts.get(1), binding -> clause(binding, 1, rewriter), rewriter));
		for (int i = 2; i < parts.size(); i++) {
			out.set(i, i == clauseAt ? clause(parts.get(i), 0, rewriter) : walk(parts.get(i), rewriter));
		}
		return rebuilt(cons, out, rewriter);
	}

	// (op form clause...) with each clause's first keep elements data.
	private static LispVal clauses(LispCons cons, List<LispVal> parts, int keep, Rewriter rewriter) {
		List<LispVal> out = new ArrayList<>(parts);
		int from = keep == 0 ? 1 : 2;
		if (keep > 0 && parts.size() > 1) {
			out.set(1, walk(parts.get(1), rewriter));
		}
		for (int i = from; i < parts.size(); i++) {
			out.set(i, clause(parts.get(i), keep, rewriter));
		}
		return rebuilt(cons, out, rewriter);
	}

	// A list whose first keep elements are data and whose rest are forms; anything that
	// is not a proper list is data.
	private static LispVal clause(LispVal clause, int keep, Rewriter rewriter) {
		if (!(clause instanceof LispCons cons) || !cons.isProperList()) {
			return clause;
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> out = new ArrayList<>(parts);
		walkFrom(out, parts, keep, rewriter);
		return rebuilt(cons, out, rewriter);
	}

	// A slot specification: data but for the initform, a structure's second element and
	// what follows a class's :initform.
	private static LispVal slot(LispVal slot, boolean structure, Rewriter rewriter) {
		if (!(slot instanceof LispCons cons) || !cons.isProperList()) {
			return slot;
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> out = new ArrayList<>(parts);
		for (int i = structure ? 1 : 2; i < parts.size(); i += 2) {
			if (structure ? i == 1 : parts.get(i - 1) instanceof LispSymbol key && ":INITFORM".equals(key.name())) {
				out.set(i, walk(parts.get(i), rewriter));
			}
		}
		return rebuilt(cons, out, rewriter);
	}

	// (:default-initargs name form...) and the lambda expression of a (:report ...): any
	// other option of a class is data.
	private static LispVal classOption(LispVal option, Rewriter rewriter) {
		if (!(option instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol key)) {
			return option;
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> out = new ArrayList<>(parts);
		switch (key.name()) {
			case ":DEFAULT-INITARGS" -> {
				for (int i = 2; i < parts.size(); i += 2) {
					out.set(i, walk(parts.get(i), rewriter));
				}
			}
			case ":REPORT" -> {
				if (parts.size() > 1 && parts.get(1) instanceof LispCons) {
					out.set(1, walk(parts.get(1), rewriter));
				}
			}
			default -> {
			}
		}
		return rebuilt(cons, out, rewriter);
	}

	// A place names its setf expansion, not a call: (setf (gethash k h) v) keeps the
	// head, and only the place's argument forms evaluate. (the type place)'s type is
	// data.
	private static LispVal place(LispVal place, Rewriter rewriter) {
		if (place instanceof LispCons cons && cons.car() instanceof LispSymbol head && cons.isProperList()) {
			return LispNames.THE.equals(standardName(head)) ? keepThenWalk(cons, cons.toList(), 2, rewriter)
					: changed(cons, LispCons.rebuilt(cons, head, arguments(cons.cdr(), rewriter)), rewriter);
		}
		return walk(place, rewriter);
	}

	/**
	 * Whether element {@code index} of a place-modifying form is a place: every other
	 * element from the first for {@code setf}/{@code psetf}, the second for
	 * {@code push}/{@code pushnew}, all but the new value for {@code shiftf}, every one
	 * for {@code rotatef}, and the first for the rest.
	 */
	private static boolean isPlacePosition(String op, int index, int size) {
		return switch (op) {
			case LispNames.SETF, LispNames.PSETF -> index % 2 == 1;
			case LispNames.PUSH, LispNames.PUSHNEW -> index == 2;
			case LispNames.ROTATEF -> true;
			case LispNames.SHIFTF -> index < size - 1;
			default -> index == 1;
		};
	}

	// (op (data... form...) body...): the spec's first keep elements are data.
	private static LispVal specThenWalk(LispCons cons, List<LispVal> parts, int keep, Rewriter rewriter) {
		return specThenWalk(cons, parts, keep, rewriter, rewriter);
	}

	private static LispVal specThenWalk(LispCons cons, List<LispVal> parts, int keep, Rewriter rewriter,
			Rewriter body) {
		List<LispVal> out = new ArrayList<>(parts);
		out.set(1, clause(parts.get(1), keep, rewriter));
		walkFrom(out, parts, 2, body);
		return rebuilt(cons, out, rewriter);
	}

	private static LispVal keepThenWalk(LispCons cons, List<LispVal> parts, int from, Rewriter rewriter) {
		List<LispVal> out = new ArrayList<>(parts);
		walkFrom(out, parts, from, rewriter);
		return rebuilt(cons, out, rewriter);
	}

	private static void walkFrom(List<LispVal> out, List<LispVal> parts, int from, Rewriter rewriter) {
		for (int i = from; i < parts.size(); i++) {
			out.set(i, walk(parts.get(i), rewriter));
		}
	}

	// Each element of a proper list mapped; anything else is data.
	private static LispVal mapList(LispVal list, UnaryOperator<LispVal> element, Rewriter rewriter) {
		if (!(list instanceof LispCons cons) || !cons.isProperList()) {
			return list;
		}
		List<LispVal> out = new ArrayList<>();
		for (LispVal item : cons.toList()) {
			out.add(element.apply(item));
		}
		return rebuilt(cons, out, rewriter);
	}

}
