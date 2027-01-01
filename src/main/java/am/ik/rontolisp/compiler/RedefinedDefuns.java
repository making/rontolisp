package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.MintedName;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.WrittenPlaces;

/**
 * The top-level {@code defun}s a program can replace or retire while it runs. Both
 * compile backends bind a reference to a top-level {@code defun} when they compile it, so
 * without this such a write reached only a name computed at run time.
 *
 * <p>
 * <b>A write by a literal name</b>: {@code (setf (fdefinition 'n) ...)},
 * {@code (setf (symbol-function 'n) ...)}, {@code (compile 'n definition)},
 * {@code (fmakunbound 'n)}. Such a name gets the one home a setf-only name has: its
 * definition is renamed and installed in the run-time function namespace where the
 * {@code defun} stood, and every reference reads what the namespace holds when it runs
 * ({@code LispMacroExpander.symbolFunctionForwarderNames}); a miss is the
 * {@code undefined-function} of a call before the definition ran.
 *
 * <p>
 * <b>A write by a name the compile cannot read</b>: the same operators over a computed
 * name, and whatever {@code eval} or a run-time {@code load} runs. Moving every function
 * such a name might be into the namespace is not worth what a direct call would pay, so
 * the {@link #celledDefuns} keep their compiled definition and get a cell: a reference
 * reads it in constant time and takes the compiled definition while the program has
 * written nothing there ({@code .kb/symbol-runtime-api.md}, "A write through a computed
 * name"). From where a {@code defun} form stands the compiled definition answers again,
 * whatever a write did before it: a {@code %restore-compiled-definition} behind each run
 * of definitions says so for all of their names ({@link Restores}).
 */
public final class RedefinedDefuns {

	/** The variables of {@code cl}'s, which hold a value in every program. */
	private static final Set<String> STANDARD_VARIABLES = PackageRegistry.standardVariableNames();

	private RedefinedDefuns() {
	}

	/**
	 * The names the program writes by a literal name. Read before
	 * {@code expandTopLevelDefinitions}, which adds the compile runtime's own
	 * {@code compile} -- a {@code (compile 'n ...)} is a write only where {@code compile}
	 * is the standard one -- and the generated definitions. A {@code (fmakunbound 'n)}
	 * counts for a definition the program has: a {@code defun}, or a generic function,
	 * which each later definition of it binds again ({@link #rewrite}).
	 * @param program the census of the top-level forms
	 * @return the names, empty when the program writes none
	 */
	public static Set<String> names(SymbolCensus program) {
		List<LispVal> writing = program.formsHolding(0, LispNames.SYMBOL_FUNCTION, LispNames.FDEFINITION,
				LispNames.FMAKUNBOUND, LispNames.COMPILE);
		Set<String> traced = new LinkedHashSet<>();
		for (LispVal form : program.forms()) {
			collectTraceNames(form, traced);
		}
		if (writing.isEmpty() && traced.isEmpty()) {
			return new LinkedHashSet<>();
		}
		Set<String> defined = new HashSet<>();
		for (LispVal form : program.forms()) {
			String name = topLevelDefinitionName(form);
			if (name != null) {
				defined.add(name);
			}
		}
		Set<String> written = new LinkedHashSet<>();
		Set<String> retired = new LinkedHashSet<>();
		for (LispVal form : writing) {
			collectWrites(form, !defined.contains(LispNames.COMPILE), written, retired);
		}
		retired.retainAll(defined);
		written.addAll(retired);
		written.addAll(traced);
		return written;
	}

	/**
	 * Collects the literal function names of {@code (trace ...)} and
	 * {@code (untrace ...)} forms: the trace macro replaces a name's function binding at
	 * run time, so its definition has to read the run-time function namespace.
	 */
	private static void collectTraceNames(LispVal form, Set<String> names) {
		while (form instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head) {
				String op = head.unqualifiedName();
				if (LispNames.isQuote(head)) {
					return;
				}
				if (LispNames.TRACE.equals(op) || LispNames.UNTRACE.equals(op)) {
					LispVal arg = cons.cdr();
					while (arg instanceof LispCons cell) {
						String name = functionName(cell.car());
						if (name != null) {
							names.add(name);
						}
						arg = cell.cdr();
					}
				}
			}
			collectTraceNames(cons.car(), names);
			form = cons.cdr();
		}
	}

	/**
	 * Whether the program holds a write of the function namespace whose name the compile
	 * cannot read: a place of {@code fdefinition} or {@code symbol-function} over a
	 * computed name, a {@code fmakunbound} of one, or {@code fmakunbound} as a function
	 * value. With {@code eval} and a run-time {@code load}, which the backends ask about
	 * themselves, it is what gives the {@link #celledDefuns} their cells.
	 * @param program the top-level forms, the compile runtime's {@code compile} included
	 * @return true when such a write is in the program
	 */
	public static boolean writesComputedNames(List<LispVal> program) {
		if (!SymbolCensus.of(program)
			.holdsMember(LispNames.SYMBOL_FUNCTION, LispNames.FDEFINITION, LispNames.FMAKUNBOUND)) {
			return false;
		}
		for (LispVal form : program) {
			if (writesComputedName(form)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The top-level {@code defun}s that keep their compiled definition and read a cell:
	 * those a write by a run-time name can reach, where the program holds such a write
	 * ({@code computedWrites}), each by {@link NestedDefunNamespace}'s rule: every
	 * function when the program evaluates data, else those a value of the program spells.
	 * An internal {@code %} name counts only where it is spelled: nothing the program
	 * reads from data is known to define one, and it is most of what a library brings
	 * along.
	 * <p>
	 * A generic on a compiler-lowered built-in is the other way in: its dispatcher is a
	 * function of another name ({@code ShadowedBuiltins}), so a write of the generic's
	 * name, literal too, reaches its calls through the dispatcher's cell.
	 * @param program the program, after every pass that can introduce a top-level defun
	 * @param written the {@link #names} of the program
	 * @param computedWrites whether the program holds a write by a run-time name
	 * @param dispatchers {@code ShadowedBuiltins.dispatchers}
	 * @return the names, in program order
	 */
	public static Set<String> celledDefuns(List<LispVal> program, Set<String> written, boolean computedWrites,
			Map<String, String> dispatchers) {
		Set<String> celled = new LinkedHashSet<>();
		dispatchers.forEach((generic, dispatcher) -> {
			if (written.contains(generic)) {
				celled.add(dispatcher);
			}
		});
		if (!computedWrites) {
			return celled;
		}
		Set<String> forwarders = LispMacroExpander.symbolFunctionForwarderNames(program);
		Set<String> named = new LinkedHashSet<>();
		Set<String> internal = new LinkedHashSet<>();
		for (LispVal form : program) {
			String name = topLevelDefunName(form);
			if (name != null && !written.contains(name) && !forwarders.contains(name) && !MintedName.isMinted(name)) {
				(isInternal(name) ? internal : named).add(name);
			}
		}
		named.addAll(dispatchers.keySet());
		Set<String> reached = RuntimeNameProducers.anyNameResolvable(program) ? new LinkedHashSet<>(named)
				: new LinkedHashSet<>(NestedDefunNamespace.spelledAsValues(program, named));
		reached.addAll(NestedDefunNamespace.spelledAsValues(program, internal));
		for (String name : reached) {
			celled.add(dispatchers.getOrDefault(name, name));
		}
		return celled;
	}

	/**
	 * What the program's definitions become: each top-level {@code defun} of
	 * {@code names} the definition of an internal name and its installation
	 * ({@link NestedDefunRedefinition#renameAndInstall}), with the forwarder of the name
	 * joining the program; each of {@code celled} the {@code defun} and its
	 * {@code %restore-compiled-definition}, shared with the definitions beside it
	 * ({@link Restores}). The definitions a pass generated count, a generic function's
	 * dispatcher and a slot accessor's among them. A name with a forwarder already has
	 * that home, and a name no {@code defun} defines stays as it is. A later definition
	 * of a generic function binds the name again, as the interpreter's regenerated
	 * dispatcher does, unless the name holds its metaobject.
	 * @param program the whole program, after every pass that can introduce a top-level
	 * defun of its own
	 * @param names the {@link #names} of the program
	 * @param celled the {@link #celledDefuns} of the program
	 * @param dispatchers {@code ShadowedBuiltins.dispatchers}
	 * @param metaobjects whether a name can hold a generic function metaobject
	 * ({@code ClosRegistry.gfProtocol}): a generic's definition then leaves it there
	 * @return the rewritten program, or the same list when nothing changes
	 * @throws UnsupportedOperationException when such a name is exported
	 */
	public static List<LispVal> rewrite(List<LispVal> program, Set<String> names, Set<String> celled,
			Map<String, String> dispatchers, Predicate<String> metaobjects) {
		Map<String, String> generics = new LinkedHashMap<>();
		dispatchers.forEach((generic, dispatcher) -> generics.put(dispatcher, generic));
		Set<String> forwarders = LispMacroExpander.symbolFunctionForwarderNames(program);
		Map<String, Integer> moved = new LinkedHashMap<>();
		List<LispVal> rewritten = new ArrayList<>(program.size());
		Restores restores = new Restores(rewritten);
		boolean changed = false;
		// No name holds a metaobject ahead of the table of them, whose reader would find
		// no table.
		boolean metaobjectsMade = false;
		for (LispVal form : program) {
			metaobjectsMade |= isMetaobjectTable(form);
			String name = topLevelDefunName(form);
			if (name != null && names.contains(name) && !forwarders.contains(name)) {
				NestedDefunRedefinition.renameAndInstall((LispCons) form, name, moved.merge(name, 1, Integer::sum),
						rewritten, metaobjectsMade && metaobjects.test(name));
				changed = true;
			}
			else if (name != null && celled.contains(name)) {
				String spelled = generics.getOrDefault(name, name);
				rewritten.add(form);
				restores.defined(spelled, metaobjectsMade && metaobjects.test(spelled));
				changed = true;
			}
			else if (LispMacroExpander.genericDefinedAgainName(form) instanceof String generic) {
				boolean metaobject = metaobjectsMade && metaobjects.test(generic);
				if (moved.containsKey(generic)) {
					rewritten
						.add(NestedDefunRedefinition.install((LispCons) form, generic, moved.get(generic), metaobject));
				}
				else if (celled.contains(dispatchers.getOrDefault(generic, generic))) {
					restores.defined(generic, metaobject);
				}
				changed = true;
			}
			else {
				if (name == null && !isQuiet(form)) {
					restores.functionsRun();
				}
				rewritten.add(form);
			}
		}
		restores.flush();
		if (!changed) {
			return program;
		}
		if (!moved.isEmpty()) {
			NestedDefunRedefinition.rejectExportCollision(program, moved.keySet(), "replaced by name");
			rewritten.addAll(LispMacroExpander.symbolFunctionForwarderDefuns(List.copyOf(moved.keySet())));
		}
		return rewritten;
	}

	/**
	 * The names a {@code %restore-compiled-definition} form takes back what was written
	 * of.
	 * @param form the form
	 * @return the names, in the order of their definitions
	 */
	public static List<String> restoredNames(LispCons form) {
		List<String> names = new ArrayList<>();
		for (LispVal rest = form.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
			names.add(((LispSymbol) ((LispCons) ((LispCons) cell.car()).cdr()).car()).name());
		}
		return names;
	}

	/**
	 * The {@code %restore-compiled-definition} forms of a program being rewritten. What a
	 * write did ahead of a definition shows only where a function runs, or a name's
	 * function is read: the definitions with nothing of the kind between them take back
	 * what was written of all their names in one form, behind the last of them. The
	 * definitions the program starts with, before a form that can have written a name,
	 * have nothing to take back.
	 */
	private static final class Restores {

		/** The most names of one form: a JVM method holds a call for each. */
		private static final int NAMES = 1_000;

		private final List<LispVal> program;

		private final Set<String> due = new LinkedHashSet<>();

		private int behind;

		private boolean written;

		private Restores(List<LispVal> program) {
			this.program = program;
		}

		/**
		 * The program's last form is a definition of the name.
		 * @param name the name, as a write spells it
		 * @param metaobject whether the name can hold a generic function metaobject,
		 * which the definition then leaves there
		 */
		private void defined(String name, boolean metaobject) {
			if (!this.written) {
				return;
			}
			if (metaobject) {
				this.program.add(NestedDefunRedefinition.unlessMetaobject(name, restore(Set.of(name)), true));
				return;
			}
			this.due.add(name);
			this.behind = this.program.size();
			if (this.due.size() == NAMES) {
				flush();
			}
		}

		/** The program's next form can run a function, and write or read a name's. */
		private void functionsRun() {
			flush();
			this.written = true;
		}

		private void flush() {
			if (!this.due.isEmpty()) {
				this.program.add(this.behind, restore(this.due));
				this.due.clear();
			}
		}

		private static LispVal restore(Set<String> names) {
			LispCons form = new LispCons(new LispSymbol(LispNames.RESTORE_COMPILED_DEFINITION_INTERNAL),
					LispNil.INSTANCE);
			LispCons last = form;
			for (String name : names) {
				LispCons quoted = new LispCons(ReaderSymbols.QUOTE,
						new LispCons(new LispSymbol(name), LispNil.INSTANCE));
				LispCons next = new LispCons(quoted, LispNil.INSTANCE);
				last.setCdr(next);
				last = next;
			}
			return form;
		}

	}

	/**
	 * Whether a top-level form runs no function of the program's and reads and writes no
	 * name's. A library has little else between its definitions: what the load of a file
	 * sets and puts back, and variables that start as a constant, an empty table or a
	 * stream of the process. An operator not named here counts as one that runs anything.
	 */
	private static boolean isQuiet(LispVal form) {
		// #'car as a form of its own opens the gate of the function value, and goes
		// (ToplevelStatements.pruneFunctionReferences).
		return isQuietValue(form) || form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.FUNCTION.equals(head.name()) && cons.cdr() instanceof LispCons named
				&& named.car() instanceof LispSymbol name && PackageRegistry.isClMemberName(name.name());
	}

	private static boolean isQuietValue(LispVal form) {
		if (ToplevelStatements.isConstant(form) || isBoundVariable(form)) {
			return true;
		}
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		return switch (head.name()) {
			case LispNames.DECLAIM, LispNames.LAMBDA -> true;
			case LispNames.DEFVAR, LispNames.DEFPARAMETER, LispNames.DEFCONSTANT ->
				parts.size() < 3 || isQuietValue(parts.get(2));
			case LispNames.SETQ -> parts.size() == 3 && isQuietValue(parts.get(2));
			case LispNames.PUSH, LispNames.PUSHNEW ->
				parts.size() == 3 && isQuietValue(parts.get(1)) && isBoundVariable(parts.get(2));
			case LispNames.POP -> parts.size() == 2 && isBoundVariable(parts.get(1));
			case LispNames.APPEND, LispNames.CHECK_STREAM_INTERNAL, LispNames.EQ_GENERAL, LispNames.IF,
					LispNames.MAKE_ARRAY, LispNames.MAKE_HASH_TABLE, LispNames.OBJ_NEW ->
				parts.stream().skip(1).allMatch(RedefinedDefuns::isQuietValue);
			default -> false;
		};
	}

	/**
	 * A variable that holds a value whatever ran, {@code cl}'s or the implementation's:
	 * the read of another may fail, and what reports that runs functions.
	 */
	private static boolean isBoundVariable(LispVal form) {
		return form instanceof LispSymbol variable
				&& (STANDARD_VARIABLES.contains(variable.name()) || ImplementationNames.isInternal(variable.name()));
	}

	private static boolean isMetaobjectTable(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DEFVAR.equals(head.name()) && cons.cdr() instanceof LispCons named
				&& named.car() instanceof LispSymbol variable && LispNames.GF_METAOBJECTS_VAR.equals(variable.name());
	}

	/**
	 * A name the {@code %} convention marks internal: not the writer of a
	 * {@code (setf place)} function, which a program spells as the place.
	 */
	private static boolean isInternal(String name) {
		return member(name).startsWith("%") && ClosRegistry.setfPlaceOfFunctionName(name) == null;
	}

	private static boolean writesComputedName(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (cons.car() instanceof LispSymbol head) {
			String op = head.unqualifiedName();
			if (LispNames.isQuote(head) || LispNames.FUNCTION.equals(op)) {
				return namesFmakunbound(cons.cdr());
			}
			if (WrittenPlaces.of(op, cons).stream().anyMatch(RedefinedDefuns::isComputedPlace)
					|| LispNames.FMAKUNBOUND.equals(op) && cons.isProperList() && cons.toList().size() > 1
							&& literalName(cons.toList().get(1)) == null) {
				return true;
			}
		}
		LispVal node = cons;
		while (node instanceof LispCons cell) {
			if (writesComputedName(cell.car())) {
				return true;
			}
			node = cell.cdr();
		}
		return false;
	}

	/** Whether a datum or a {@code #'} form names {@code fmakunbound} as a value. */
	private static boolean namesFmakunbound(LispVal datum) {
		if (datum instanceof LispSymbol symbol) {
			return LispNames.FMAKUNBOUND.equals(symbol.unqualifiedName());
		}
		LispVal node = datum;
		while (node instanceof LispCons cell) {
			if (namesFmakunbound(cell.car())) {
				return true;
			}
			node = cell.cdr();
		}
		return false;
	}

	private static boolean isComputedPlace(LispVal place) {
		if (!(place instanceof LispCons cons) || !(cons.car() instanceof LispSymbol accessor) || !cons.isProperList()) {
			return false;
		}
		String op = accessor.unqualifiedName();
		return (LispNames.SYMBOL_FUNCTION.equals(op) || LispNames.FDEFINITION.equals(op)) && cons.toList().size() > 1
				&& literalName(cons.toList().get(1)) == null;
	}

	private static void collectWrites(LispVal form, boolean standardCompile, Set<String> written, Set<String> retired) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head) {
				String op = head.unqualifiedName();
				if (LispNames.isQuote(head)) {
					return;
				}
				collectWrite(op, cons, standardCompile, written, retired);
			}
			collectWrites(cons.car(), standardCompile, written, retired);
			node = cons.cdr();
		}
	}

	private static void collectWrite(String op, LispCons call, boolean standardCompile, Set<String> written,
			Set<String> retired) {
		if (!call.isProperList()) {
			return;
		}
		for (LispVal place : WrittenPlaces.of(op, call)) {
			addPlaceName(place, written);
		}
		List<LispVal> parts = call.toList();
		switch (op) {
			case LispNames.FMAKUNBOUND -> addLiteralName(parts, retired);
			case LispNames.COMPILE -> {
				// Without a definition, compile installs nothing.
				if (standardCompile && parts.size() > 2 && parts.get(2) != LispNil.INSTANCE) {
					addLiteralName(parts, written);
				}
			}
			default -> {
			}
		}
	}

	private static void addPlaceName(LispVal place, Set<String> written) {
		if (place instanceof LispCons cons && cons.car() instanceof LispSymbol accessor && cons.isProperList()) {
			String op = accessor.unqualifiedName();
			if (LispNames.SYMBOL_FUNCTION.equals(op) || LispNames.FDEFINITION.equals(op)) {
				addLiteralName(cons.toList(), written);
			}
		}
	}

	/** The name a quoted first argument spells, a {@code (setf n)} list as its writer. */
	private static void addLiteralName(List<LispVal> call, Set<String> written) {
		if (call.size() > 1) {
			String name = literalName(call.get(1));
			if (name != null) {
				written.add(name);
			}
		}
	}

	private static @Nullable String literalName(LispVal arg) {
		return arg instanceof LispCons quote && quote.car() instanceof LispSymbol head && LispNames.isQuote(head)
				&& quote.cdr() instanceof LispCons datum ? functionName(datum.car()) : null;
	}

	private static @Nullable String topLevelDefunName(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DEFUN.equals(head.unqualifiedName()) && cons.cdr() instanceof LispCons nameCell
				&& nameCell.cdr() instanceof LispCons ? functionName(nameCell.car()) : null;
	}

	/**
	 * The name a top-level {@code defun}, {@code defgeneric} or {@code defmethod} binds.
	 */
	private static @Nullable String topLevelDefinitionName(LispVal form) {
		String name = topLevelDefunName(form);
		if (name != null) {
			return name;
		}
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& cons.cdr() instanceof LispCons nameCell) {
			String op = head.unqualifiedName();
			if (LispNames.DEFGENERIC.equals(op) || LispNames.DEFMETHOD.equals(op)) {
				return functionName(nameCell.car());
			}
		}
		return null;
	}

	private static @Nullable String functionName(LispVal name) {
		if (name instanceof LispSymbol symbol) {
			return symbol.name();
		}
		LispSymbol place = LambdaLists.setfFunctionPlaceName(name);
		return place == null ? null : LispMacroExpander.setfFunctionName(place.name());
	}

	/** The package-stripped member of a possibly qualified name. */
	private static String member(String name) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		return qualified == null ? name : qualified.member();
	}

}
