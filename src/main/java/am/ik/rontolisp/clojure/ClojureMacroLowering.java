package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.IntPredicate;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * Macro forms of the Clojure lowering: defmacro, expansion, syntax-quote and the macro
 * runtime.
 *
 * <p>
 * One slice of {@link ClojureLowering}: every method takes the hub as its first argument
 * and re-enters it for subforms.
 */
final class ClojureMacroLowering {

	private ClojureMacroLowering() {
	}

	/** The runtime once-expander behind {@code macroexpand-1}, as spelled in programs. */
	static final String MACROEXPAND_1 = "C%MACROEXPAND-1";

	/**
	 * The runtime fixpoint expander behind {@code macroexpand}, as spelled in programs.
	 */
	static final String MACROEXPAND = "C%MACROEXPAND";

	/**
	 * A whole program's expander table: the expander of a table global's index
	 * ({@link #macroRuntime}).
	 */
	static final String MACRO_EXPANDER = "C%MACRO-EXPANDER";

	/**
	 * The macro scopes of every namespace by name ({@link #macroScopeDefinition}).
	 */
	static final String MACRO_SCOPE = "C%MACRO-SCOPE";

	/**
	 * A program macro's root over its table global, the oracle's macro function
	 * ({@link #macroRuntime}).
	 */
	static final String MACRO_ROOT_OF = "C%MACRO-ROOT-OF";

	/**
	 * The expander of a core macro by name ({@link ClojureCoreMacros#lookupDefinition}).
	 */
	static final String CORE_MACRO = "C%CORE-MACRO";

	/**
	 * The oracle's special forms ({@code Compiler.specials}): a bare head of one of these
	 * names never reaches a macro, so a {@code defmacro} of one is reached only through a
	 * qualified spelling ({@link #namesQualifiedMacro}).
	 */
	static final Set<String> SPECIAL_FORMS = Set.of("def", "loop*", "recur", "if", "case*", "let*", "letfn*", "do",
			"fn*", "quote", "var", "import*", ".", "set!", "deftype*", "reify*", "try", "throw", "monitor-enter",
			"monitor-exit", "catch", "finally", "new", "&");

	/**
	 * The heads the reader itself spells ({@code `x}, {@code ~x}, {@code ~@x},
	 * {@code @x}) plus the two the pre-scan reads a namespace from: a macro of one would
	 * capture the reader's own forms (the oracle reads {@code @x} as
	 * {@code clojure.core/deref}, which no program macro shadows), so a {@code defmacro}
	 * of one is refused by name. {@code #(...)} reads as {@code fn*}, a special form, so
	 * {@code fn} is no reader head: a {@code fn} macro captures {@code fn} call sites
	 * only. {@code ^m x} reads as {@code %with-meta}, reserved by its {@code %}, so a
	 * {@code with-meta} macro shadows the call only.
	 */
	static final Set<String> READER_HEADS = Set.of("syntax-quote", "unquote", "unquote-splicing", "deref", "ns",
			"in-ns");

	/**
	 * The reader heads of a syntax-quote, which the oracle's reader never spells (it
	 * reads a template as the code building it): a program may define a macro of such a
	 * name -- tools.reader's {@code clojure.tools.reader/syntax-quote} -- reached through
	 * a qualified spelling, while the bare head stays the reader's form, never a call.
	 */
	static final Set<String> SYNTAX_QUOTE_HEADS = Set.of("syntax-quote", "unquote", "unquote-splicing");

	/**
	 * The names a syntax-quote leaves bare: the oracle's special forms, measured on
	 * {@code clj} 1.12.6.1673. One less than {@link #SPECIAL_FORMS}: {@code import*} is
	 * no special form there -- the oracle spells {@code ns/import*}.
	 */
	static final Set<String> SYNTAX_QUOTE_BARE = Set.of("def", "loop*", "recur", "if", "case*", "let*", "letfn*", "do",
			"fn*", "quote", "var", ".", "set!", "deftype*", "reify*", "try", "throw", "monitor-enter", "monitor-exit",
			"catch", "finally", "new", "&");

	/**
	 * Whether a head never reaches the macro table: a special form or a reader head. Any
	 * other name -- a lowering row like {@code with-out-str} or {@code when} included --
	 * expands through a program macro of that name once the macro is defined.
	 */
	static boolean isReservedHead(String name) {
		return SPECIAL_FORMS.contains(name) || READER_HEADS.contains(name) || name.startsWith("%");
	}

	/**
	 * Whether a reserved head may still name a macro, reached only through a qualified
	 * spelling while the bare head keeps its own meaning: a special form, which the
	 * oracle's compiler tests before any var ({@code clojure.spec.alpha/def}, spelled
	 * {@code s/def}), and a syntax-quote head, which its reader never spells.
	 */
	static boolean namesQualifiedMacro(String name) {
		return SPECIAL_FORMS.contains(name) || SYNTAX_QUOTE_HEADS.contains(name);
	}

	/**
	 * {@code (defmacro name doc? attr? ([params] body...)+)}: a compile-time expander
	 * plus its runtime table entry, so {@code macroexpand-1} sees the same function the
	 * lower-time expansion runs. One entry per arity is overkill here (unlike
	 * {@code defn}, whose arities are callable separately): the expander is a single
	 * lambda over the call's argument list dispatching on its length, applying each
	 * arity's parameters the way {@code multiFn} binds its. A docstring and an attr map
	 * are skipped, like {@code defn} and {@code defmulti}; {@code &} rest, destructured
	 * parameters and several arities work the same way. {@code &form} and {@code &env}
	 * are refused: there is no compilation environment to bind. The definition emits
	 * {@code (progn (setq c%name%macro expander) nil)} -- a lone {@code %} no mangled
	 * identifier spells, so the table stays apart from user definitions, like the
	 * multi-arity helpers -- and registers the expander for the call sites below it. A
	 * whole program stores the expander's index instead and keeps the expander in
	 * {@code C%MACRO-EXPANDER} ({@link #macroRuntime}), which only the run-time expansion
	 * calls: a program expanding nothing at run time sheds every expander and whatever
	 * its body and template name, the template's qualified symbols included (the dispatch
	 * gate reads a spelled defun name as a call it may resolve). A call above the
	 * definition names the missing expander instead of an unknown name, unless the name
	 * is a {@code clojure.core} one, whose core meaning holds there. Behind the table
	 * entry the site notes its present expander under its var key
	 * ({@link ClojureStateLowering#NOTE_MACRO_EXPANDER}), so a computed
	 * {@code set-validator!} of its var checks the expander without touching the var's
	 * signaling site -- a statement the strip drops where the program names no watch
	 * verb.
	 */
	static List<LispVal> defmacroForms(ClojureLowering ctx, LispVal form, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 2, "defmacro needs a name, a parameter vector and a body");
		// & is a special form too, so a macro of it is reached only qualified (s/&)
		String name = ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol amp && amp.name().equals("&") ? "&"
				: ClojureLowerUtil.plainName(items.get(1), "defmacro");
		ClojureLowerUtil.isTrue(!isReservedHead(name) || namesQualifiedMacro(name),
				name + " cannot name a macro: the reader spells its own forms with it");
		ClojureLowerUtil.isTrue(
				!name.startsWith(".") && !ClojureInteropLowering.isConstructionHead(name) && name.indexOf('/') < 0,
				name + " cannot name a macro: it names an interop or qualified form");
		int at = 2;
		LispString doc = null;
		if (items.size() > at && items.get(at) instanceof LispString string) {
			doc = string; // the docstring
			at++;
		}
		LispVal attrMap = null;
		if (items.size() > at) {
			List<LispVal> attr = ClojureLowerUtil.items(items.get(at));
			if (attr != null && !attr.isEmpty() && ClojureLowerUtil.isSymbolNamed(attr.get(0), "%hash-map")) {
				attrMap = items.get(at); // the attr map
				at++;
			}
		}
		ClojureLowerUtil.isTrue(items.size() > at, "defmacro needs a parameter vector and a body");
		List<ClojureLowering.Clause> clauses;
		boolean outerReads = ctx.macroReadsEnv;
		ctx.macroReadsEnv = false;
		ctx.macroBodyDepth++;
		boolean readsEnv;
		try {
			if (items.get(at) instanceof LispCons && !ClojureBindingLowering.isVectorDatum(items.get(at))) {
				List<LispVal> raw = items.subList(at, items.size());
				for (LispVal clauseDatum : raw) {
					List<LispVal> parts = ClojureLowerUtil.items(clauseDatum);
					if (parts != null && !parts.isEmpty()) {
						refuseEnvForm(parts.get(0));
					}
				}
				clauses = ClojureBindingLowering.arityClauses(ctx, raw, "defmacro");
			}
			else {
				refuseEnvForm(items.get(at));
				clauses = List
					.of(ClojureBindingLowering.clause(ctx, items.get(at), items.subList(at + 1, items.size())));
			}
		}
		finally {
			ctx.macroBodyDepth--;
			readsEnv = ctx.macroReadsEnv;
			ctx.macroReadsEnv = outerReads;
		}
		LispVal expander = macroExpander(ctx, name, clauses);
		String key = ctx.intern(name, ClojureLowerUtil.nameIsPrivate(items.get(1)));
		if (readsEnv) {
			ctx.envMacros.add(key);
		}
		else {
			ctx.envMacros.remove(key);
		}
		LispSymbol table = macroTable(key);
		LispVal superseded = ctx.macros.get(key);
		ctx.macros.put(key, expander);
		// a defmacro a wrapper holds expands through the closure the wrapper's own run
		// made, not through the expander datum evaluated with no binding in reach
		boolean nested = !ctx.isTopDatum(form);
		if (nested) {
			ctx.nestedMacros.add(key);
		}
		else {
			ctx.nestedMacros.remove(key);
		}
		ctx.globals.put(key, ClojureLowering.Kind.MACRO);
		List<LispVal> metaStore = ClojureVarLowering.record(ctx, key, form, items.get(1),
				ClojureBindingLowering.arglistsOf(items.subList(at, items.size())), doc, attrMap, false, true);
		LispVal setq = ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), table, expander);
		if (ctx.macroEvaluator != null) {
			// the macro-time table entry, so a macro body calling macroexpand-1
			// at expansion time sees the macros defined so far
			try {
				handOverCaughtClasses(ctx, ctx.macroEvaluator);
				ctx.macroEvaluator.evaluate(setq);
				if (nested) {
					// what an expansion above the wrapper's run calls: the datum, until
					// the run stores the closure over the wrapper's bindings (handed
					// over whole, ClojureMacroLowering#handOver)
					ctx.macroEvaluator
						.evaluate(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), macroClosure(key), expander));
				}
			}
			catch (RuntimeException ex) {
				throw ctx.positioned(new LispReadException(exMessage(ex)), items.get(0));
			}
		}
		List<LispVal> forms = new ArrayList<>();
		if (ctx.open) {
			forms.add(setq);
		}
		else {
			// a whole program's table holds the expander's index, the expander itself
			// living in the one function only the run-time expansion calls
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), table,
					new LispInteger(ctx.macroExpanders.size())));
			// a wrapper-defined macro's arm is the closure its definition stored: the
			// datum itself would name the wrapper's locals, which a back-end cannot
			// capture where C%MACRO-EXPANDER is compiled outside the wrapper
			ctx.macroExpanders.add(nested ? macroClosureRef(key) : expander);
			ctx.macroExpanderKeys.add(key);
		}
		if (nested) {
			// the definition runs inside its wrapper, so the expander evaluates with the
			// bindings in reach: the closure goes to the macro-time image's global
			// (ClojureMacroLowering#macroClosure), which the expansion above reads
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), macroClosure(key), expander));
		}
		// the present expander noted under the var key, ahead of the notify
		// statement: a refused redefinition still serves its new expander, so the
		// note carries it too
		forms.add(ClojureLowerUtil.list(ClojureStateLowering.NOTE_MACRO_EXPANDER, LispString.literal(key), expander));
		forms.addAll(metaStore);
		LispVal redefined = macroNotify(ctx, key, expander, superseded);
		if (redefined != null) {
			forms.add(redefined);
		}
		forms.add(ClojureLowering.NIL_CONST);
		return List.of(ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), forms));
	}

	/**
	 * The validate-and-notify statement behind a {@code defmacro} replacing a root: the
	 * new expander validated against the var's validator and its watches called with the
	 * replaced root and the expander, like the oracle's {@code bindRoot} -- a statement
	 * arm the strip drops where the program names no watch verb. A macro has no function
	 * value and no value cell, so this is the same statement shape as a cell-less
	 * {@code defn}'s. Null for a first definition over no root.
	 * @param ctx the hub
	 * @param key the var key
	 * @param expander the new expander
	 * @param superseded the previous definition's expander, or null
	 * @return the statement, or null
	 */
	private static @Nullable LispVal macroNotify(ClojureLowering ctx, String key, LispVal expander,
			@Nullable LispVal superseded) {
		if (superseded != null) {
			// a redefinition: the replaced root is the previous expander
			return ClojureStateLowering.varDefnNotify(key, expander, superseded);
		}
		if (ctx.defnCounts.containsKey(key)) {
			// over a function definition: the replaced root is its current one
			return ClojureStateLowering.varDefnNotify(key, expander,
					ctx.repointsRoots() ? ClojureRoots.current(ctx, key)
							: ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ctx.currentDefnSym(key)));
		}
		if (ctx.valuedAbove.contains(key)) {
			// over a valued root: the value cell still holds it, read where bound
			return ClojureStateLowering.varDefnNotify(key, expander,
					ClojureStateLowering.guardedOldRead(ClojureLowering.varSym(key), key));
		}
		if (ctx.declaredAbove.contains(key)) {
			// over a declared root: the unbound root
			return ClojureStateLowering.varDefnNotify(key, expander,
					ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-UNBOUND"), LispString.literal(key)));
		}
		return null;
	}

	/**
	 * The var-metadata writes a top-level datum performed on a literal var, run in the
	 * macro-time image in order, then the var's {@code :macro} flag read: the oracle
	 * decides macro-ness per call from that metadata, so a write that sets it makes the
	 * var a macro from the next form on ({@code ^:macro}, {@code alter-meta!},
	 * {@code .setMacro} and potemkin's re-export idiom alike), and one that clears it
	 * takes the meaning away again.
	 *
	 * <p>
	 * The write evaluates the same lowered form the program runs, in the image built from
	 * the definitions handed over so far, so an alias whose root is another var answers
	 * that var's root. A write the image cannot evaluate (a runtime value in reach) is
	 * skipped: its flag stays what the lowering last decided.
	 * @param ctx the lowering
	 * @return the macro table entries of the macros it made, if any
	 */
	static List<LispVal> applyMacroFlagWrites(ClojureLowering ctx) {
		List<ClojureLowering.MacroFlagWrite> writes = new ArrayList<>(ctx.macroFlagWrites);
		ctx.macroFlagWrites.clear();
		if (writes.isEmpty() || ctx.macroEvaluator == null) {
			return List.of();
		}
		List<LispVal> forms = new ArrayList<>();
		for (ClojureLowering.MacroFlagWrite write : writes) {
			if (ctx.late != null) {
				int slash = write.key().indexOf('/');
				ctx.late.changing(write.key().substring(0, slash), write.key().substring(slash + 1));
			}
			if (ctx.globals.get(write.key()) != ClojureLowering.Kind.MACRO) {
				// a definition since the flag replaced the kind and the metadata: the
				// tracking is stale, so a flag this write clears restores nothing
				ctx.metadataMacros.remove(write.key());
				ctx.metadataMacroKinds.remove(write.key());
			}
			boolean macro;
			try {
				ctx.macroEvaluator.evaluate(write.write());
				LispVal flag = ctx.macroEvaluator.evaluate(macroFlagProbe(ctx, write.var()));
				macro = truthy(flag);
			}
			catch (RuntimeException ex) {
				continue;
			}
			if (macro) {
				if (ctx.metadataMacros.contains(write.key())
						|| ctx.globals.get(write.key()) == ClojureLowering.Kind.MACRO) {
					continue;
				}
				forms.addAll(metadataMacro(ctx, write.key(), ClojureVarLowering.rootOfKey(ctx, write.key()),
						ctx.globals.get(write.key())));
			}
			else if (ctx.metadataMacros.remove(write.key())) {
				ctx.macros.remove(write.key());
				ctx.envMacros.remove(write.key());
				ClojureLowering.Kind previous = ctx.metadataMacroKinds.remove(write.key());
				if (previous != null) {
					ctx.globals.put(write.key(), previous);
				}
				// a run-time expansion reads the table, so the cleared flag must clear it
				forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), macroTable(write.key()),
						ClojureLowering.NIL_CONST));
			}
		}
		return forms;
	}

	/**
	 * The metadata read the flag probe performs over a var form: {@code (get (meta v)
	 * :macro)}, through the table-aware read the oracle's {@code meta} and {@code get}
	 * lower to.
	 */
	private static LispVal macroFlagProbe(ClojureLowering ctx, LispVal var) {
		LispVal meta = ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-META"), var);
		return ClojureCollectionLowering.getForm(ctx, meta, ClojureCollectionLowering.keywordForm("macro"),
				ClojureLowering.NIL_CONST, ClojureLowering.NIL_CONST);
	}

	/** Whether a macro-time value is the oracle's {@code true}: neither nil nor false. */
	private static boolean truthy(LispVal value) {
		return !(value instanceof LispNil) && !(value instanceof LispSymbol s && s.name().equals("false"));
	}

	/**
	 * A var made a macro by its metadata: an expander that calls the var's root the way
	 * the oracle calls a macro function, with the call and its environment ahead of the
	 * arguments ({@code (&form &env & args)}). The root is read where the flag was set: a
	 * function the var holds, a function defined directly, or -- the re-export idiom -- a
	 * var object, which the call dispatches through.
	 *
	 * <p>
	 * The expander takes the encoded argument values the macro-time image holds
	 * ({@link #expandMacro}'s calling convention for a program macro) and hands them,
	 * with the call and environment the expansion bound, to the root. It is registered in
	 * the macro table and, for a whole program, indexed like a {@code defmacro}'s so a
	 * run-time expansion reaches it.
	 * @param ctx the lowering
	 * @param key the var key
	 * @param root the var's root where the flag was set
	 * @param previous the kind the var had before the flag made it a macro
	 * @return the forms the program carries for the table entry
	 */
	static List<LispVal> metadataMacro(ClojureLowering ctx, String key, LispVal root,
			ClojureLowering.@Nullable Kind previous) {
		LispSymbol args = new LispSymbol("__clojure_macro_args");
		LispVal call = ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-CALL"), root,
				ClojureLowerUtil.list(ClojureLowerUtil.sym("cons"), new LispSymbol(MACRO_FORM),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cons"), new LispSymbol(MACRO_ENV), args)));
		// the internal expander convention, like a defmacro's: one argument, the list of
		// the call's argument values
		LispVal expander = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(args), call);
		ctx.metadataMacros.add(key);
		if (previous != null) {
			ctx.metadataMacroKinds.putIfAbsent(key, previous);
		}
		ctx.macros.put(key, expander);
		ctx.envMacros.add(key);
		ctx.globals.put(key, ClojureLowering.Kind.MACRO);
		List<LispVal> forms = new ArrayList<>();
		LispSymbol table = macroTable(key);
		if (ctx.open) {
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), table, expander));
		}
		else {
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), table,
					new LispInteger(ctx.macroExpanders.size())));
			ctx.macroExpanders.add(expander);
			ctx.macroExpanderKeys.add(key);
		}
		forms.add(ClojureLowerUtil.list(ClojureStateLowering.NOTE_MACRO_EXPANDER, LispString.literal(key), expander));
		if (ctx.macroEvaluator != null) {
			try {
				handOverCaughtClasses(ctx, ctx.macroEvaluator);
				ctx.macroEvaluator.evaluate(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), table, expander));
			}
			catch (RuntimeException ex) {
				// the table is read only when a later expansion takes the root
			}
		}
		return forms;
	}

	/**
	 * Hands one top-level datum's lowered forms to the macro evaluator, so a macro body
	 * expanding below it calls what it defined, like the oracle's form-by-form load. A
	 * {@code defun} and a {@code declaim} go as they are; a {@code def}'s store
	 * ({@code setq}, a dynamic var's {@code defparameter}) as a root whose value runs
	 * only when an expansion reads it; a {@code defonce}'s the same, unless the var is
	 * bound; a {@code progn} member by member; any other form only from a datum that
	 * defines something. The predicates of the classes caught so far go first. Nothing
	 * runs here: the evaluator queues it for its next evaluation.
	 *
	 * <p>
	 * A datum defines when one of its forms holds a definition
	 * ({@link #holdsDefinition}): a record's or a protocol's table stores run beside its
	 * functions, and so does all of a wrapper (a let, a when, a binding, a letfn, an if)
	 * around a definition, or of what a program macro expands to -- the oracle defines a
	 * var there all the same, and the wrapper's bindings are in reach of what it defines,
	 * so the function (or the macro) it makes closes over them. A top-level do is its
	 * members instead, each handed over on its own (the lowering splits it), so it keeps
	 * its statements out of the macro-time image. The statements of any other datum
	 * ({@code prn}, a {@code swap!}, a server start) run only in the program.
	 * @param ctx the lowering
	 * @param datum the top-level datum
	 * @param forms its lowered forms
	 */
	static void handOver(ClojureLowering ctx, LispVal datum, List<LispVal> forms) {
		ClojureMacroEvaluator evaluator = ctx.macroEvaluator;
		if (evaluator == null) {
			return;
		}
		handOverCaughtClasses(ctx, evaluator);
		List<LispVal> items = ClojureLowerUtil.items(datum);
		if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "defmacro")) {
			return; // its expander is already there
		}
		boolean defines = !isDoDatum(items) && forms.stream().anyMatch(form -> holdsDefinition(ctx, form, Set.of()));
		for (LispVal form : forms) {
			handOverForm(ctx, evaluator, form, defines, false);
		}
	}

	private static boolean isDoDatum(@Nullable List<LispVal> items) {
		return items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "do");
	}

	/**
	 * Whether a lowered form makes a definition when it runs: a {@code defun}, a
	 * {@code declaim}, a var store ({@code defparameter}, a {@code %clojure-var-store}, a
	 * {@code setq} of a variable no binding of the form around it binds), what a
	 * multimethod or a protocol answers changed ({@link ClojureLowering#defining}).
	 * Quoted data holds none, and neither does a function: a {@code lambda}'s body and a
	 * local function's run when they are called, not when the form runs (until 2026-11-09
	 * a statement calling a fn that assigns a local -- {@code dissoc}'s walk -- was a
	 * wrapper, so it ran at lower time, where the native binary refused the reflection it
	 * reached). Anything else is searched member by member, a {@code let}'s body with its
	 * names bound.
	 * @param ctx the lowering
	 * @param form the lowered form
	 * @param locals the variables a binding around the form binds
	 * @return whether it defines something
	 */
	private static boolean holdsDefinition(ClojureLowering ctx, LispVal form, Set<String> locals) {
		if (ctx.isDefining(form)) {
			return true;
		}
		List<LispVal> items = ClojureLowerUtil.items(form);
		if (items == null || items.isEmpty() || !(items.get(0) instanceof LispSymbol head)) {
			return false;
		}
		switch (head.name().toUpperCase(java.util.Locale.ROOT)) {
			case "DEFUN", "DECLAIM", "DEFPARAMETER", "RONTOLISP::%CLOJURE-VAR-STORE" -> {
				return true;
			}
			case "SETQ" -> {
				for (int i = 1; i < items.size(); i += 2) {
					if (items.get(i) instanceof LispSymbol var && !locals.contains(var.name())
							|| i + 1 < items.size() && holdsDefinition(ctx, items.get(i + 1), locals)) {
						return true;
					}
				}
				return false;
			}
			case "QUOTE", "FUNCTION", "LAMBDA" -> {
				return false;
			}
			case "LET", "LET*" -> {
				return items.size() > 1 && letHoldsDefinition(ctx, items, head.name().endsWith("*"), locals);
			}
			case "LABELS", "FLET" -> {
				// the local functions run when called; the body runs with the form
				for (LispVal member : items.subList(Math.min(2, items.size()), items.size())) {
					if (holdsDefinition(ctx, member, locals)) {
						return true;
					}
				}
				return false;
			}
			default -> {
				for (LispVal member : items.subList(1, items.size())) {
					if (holdsDefinition(ctx, member, locals)) {
						return true;
					}
				}
				return false;
			}
		}
	}

	/**
	 * {@link #holdsDefinition} of a {@code let} or {@code let*}: an init in the scope it
	 * runs in (a {@code let*}'s sees the names bound ahead of it), the body with every
	 * name bound.
	 */
	private static boolean letHoldsDefinition(ClojureLowering ctx, List<LispVal> items, boolean sequential,
			Set<String> locals) {
		Set<String> bound = new HashSet<>(locals);
		List<LispVal> bindings = ClojureLowerUtil.items(items.get(1));
		for (LispVal binding : bindings == null ? List.<LispVal>of() : bindings) {
			List<LispVal> pair = ClojureLowerUtil.items(binding);
			if (pair != null && pair.size() > 1 && holdsDefinition(ctx, pair.get(1), sequential ? bound : locals)) {
				return true;
			}
			LispVal name = pair != null && !pair.isEmpty() ? pair.get(0) : binding;
			if (name instanceof LispSymbol symbol) {
				bound.add(symbol.name());
			}
		}
		for (LispVal member : items.subList(2, items.size())) {
			if (holdsDefinition(ctx, member, bound)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The predicates of the classes a {@code catch} named since the last hand-over: a
	 * lowered body that catches calls one by name, and a program defines only the ones it
	 * catches.
	 */
	static void handOverCaughtClasses(ClojureLowering ctx, ClojureMacroEvaluator evaluator) {
		List<List<String>> fresh = new ArrayList<>();
		for (Map.Entry<String, List<String>> caught : ctx.caughtChains.entrySet()) {
			if (ctx.macroTimeChains.add(caught.getKey())) {
				fresh.add(caught.getValue());
			}
		}
		for (LispVal predicate : ClojureThrowables.catchRuntime(fresh, false)) {
			evaluator.define(predicate);
		}
	}

	private static void handOverForm(ClojureLowering ctx, ClojureMacroEvaluator evaluator, LispVal form,
			boolean defines, boolean once) {
		LispVal guarded = ctx.defonceStores.get(form);
		if (guarded != null) {
			handOverForm(ctx, evaluator, guarded, defines, true);
			return;
		}
		List<LispVal> items = ClojureLowerUtil.items(form);
		if (items == null || items.isEmpty() || !(items.get(0) instanceof LispSymbol head)) {
			return;
		}
		switch (head.name().toUpperCase(java.util.Locale.ROOT)) {
			case "PROGN" -> {
				for (LispVal member : items.subList(1, items.size())) {
					handOverForm(ctx, evaluator, member, defines, once);
				}
			}
			case "DEFUN", "DECLAIM" -> evaluator.define(form);
			case "SETF" -> {
				LispSymbol function = repointedCell(items, "SYMBOL-FUNCTION");
				LispSymbol cell = function != null ? function : repointedCell(items, "SYMBOL-VALUE");
				if (cell != null) {
					evaluator.repoint(cell, function != null, form);
				}
				else if (defines) {
					evaluator.define(form);
				}
			}
			case "SETQ" -> {
				for (int i = 1; i + 1 < items.size(); i += 2) {
					if (items.get(i) instanceof LispSymbol var) {
						evaluator.defineLazy(var, items.get(i + 1), false, once);
					}
				}
			}
			case "DEFPARAMETER" -> {
				if (items.size() == 3 && items.get(1) instanceof LispSymbol var) {
					evaluator.defineLazy(var, validatedInitOf(items.get(2)), true, once);
				}
			}
			case "RONTOLISP::%CLOJURE-VAR-STORE" -> {
				// a def's store over its value cell: the init runs when an
				// expansion first reads it, like the setq it stands for
				if (items.size() == 5) {
					LispSymbol cell = storeCellOf(items.get(1), items.get(2));
					if (cell != null) {
						evaluator.defineLazy(cell, items.get(3), false, once);
					}
				}
			}
			case "RONTOLISP::%CLOJURE-VAR-NOTIFY-STORED", "RONTOLISP::%CLOJURE-VAR-DEFN-NOTIFY",
					"RONTOLISP::%CLOJURE-NOTE-MACRO-EXPANDER", ClojureValueMethodLowering.NOTE_FN_CLASS -> {
				// a watch/validator arm or a fn-class registration behind a
				// definition: nothing to hand over (a registration would force a
				// def's lazy init)
			}
			default -> {
				if (defines) {
					evaluator.define(form);
				}
			}
		}
	}

	/**
	 * The cell a redefinition's store ({@link ClojureLowering#repointed},
	 * {@link ClojureRoots#valueOf}) points at a function, or null for any other
	 * {@code setf}.
	 * @param items the form's items
	 * @param accessor the accessor of the cell's kind
	 * @return the cell, or null
	 */
	private static @Nullable LispSymbol repointedCell(List<LispVal> items, String accessor) {
		List<LispVal> place = items.size() == 3 ? ClojureLowerUtil.items(items.get(1)) : null;
		if (place == null || place.size() != 2 || !(place.get(0) instanceof LispSymbol reader)
				|| !reader.name().equals(accessor)) {
			return null;
		}
		List<LispVal> cell = ClojureLowerUtil.items(place.get(1));
		return cell != null && cell.size() == 2 && cell.get(1) instanceof LispSymbol name ? name : null;
	}

	/**
	 * A dynamic definition's init behind its validated view: the init itself, which an
	 * expansion reads, or the value for any other shape.
	 * @param value the defparameter's init
	 * @return the init an expansion reads
	 */
	private static LispVal validatedInitOf(LispVal value) {
		List<LispVal> call = ClojureLowerUtil.items(value);
		if (call != null && call.size() == 3 && call.get(0) instanceof LispSymbol head
				&& head.name().equals("RONTOLISP::%CLOJURE-VAR-VALIDATED")) {
			return call.get(1);
		}
		return value;
	}

	/**
	 * The value cell a var-root store reads and writes, or null for any other shape (the
	 * strip refuses those where it folds).
	 * @param getter the store's getter closure
	 * @param setter the store's setter closure
	 * @return the cell, or null
	 */
	private static @Nullable LispSymbol storeCellOf(LispVal getter, LispVal setter) {
		List<LispVal> get = ClojureLowerUtil.items(getter);
		List<LispVal> set = ClojureLowerUtil.items(setter);
		if (get == null || get.size() != 3 || set == null || set.size() != 3 || !(set.get(2) instanceof LispCons store)
				|| !(store.car() instanceof LispSymbol setq) || !setq.name().equals("SETQ")) {
			return null;
		}
		List<LispVal> guarded = ClojureLowerUtil.items(get.get(2));
		if (guarded == null || guarded.size() != 4 || !(guarded.get(1) instanceof LispCons boundp)
				|| !(boundp.car() instanceof LispSymbol boundpHead) || !boundpHead.name().equals("BOUNDP")
				|| !(boundp.cdr() instanceof LispCons quotedCell) || !(quotedCell.car() instanceof LispCons quoted)
				|| !(quoted.car() instanceof LispSymbol quoteHead) || !LispNames.isQuote(quoteHead.name())) {
			return null;
		}
		List<LispVal> name = ClojureLowerUtil.items(quotedCell.car());
		if (name == null || name.size() != 2 || !(name.get(1) instanceof LispSymbol cell)
				|| !(guarded.get(2) instanceof LispSymbol read) || !read.name().equals(cell.name())) {
			return null;
		}
		return cell;
	}

	/**
	 * The runtime table global holding a macro's expander: the var's symbol plus
	 * {@code %macro}.
	 */
	static LispSymbol macroTable(String key) {
		return new LispSymbol(ClojureLowering.varSym(key).name() + "%macro");
	}

	/**
	 * The macro-time image's global holding a macro a wrapper defined: the closure its
	 * definition made, with the wrapper's bindings in reach ({@code
	 * ClojureLowering#nestedMacros}). The program's table ({@link #macroTable}) holds the
	 * expander's index in a whole program, which is why the two cannot share a name.
	 */
	static LispSymbol macroClosure(String key) {
		return new LispSymbol(ClojureLowering.varSym(key).name() + "%macro-closure");
	}

	/**
	 * The form an expansion of a wrapper-defined macro calls: the closure its definition
	 * stored in the macro-time image ({@link #macroClosure}). The expander datum itself
	 * would evaluate with none of the wrapper's bindings in reach, and a back-end cannot
	 * capture them where the datum is compiled outside the wrapper.
	 * @param key the var key
	 * @return the form
	 */
	static LispVal macroClosureRef(String key) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("SYMBOL-VALUE"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), macroClosure(key)));
	}

	/**
	 * Refuses {@code &form} and {@code &env} anywhere in a macro parameter datum: both
	 * are the body's implicit arguments ({@link #MACRO_FORM}, {@link #MACRO_ENV}), which
	 * a parameter of the name would hide.
	 */
	static void refuseEnvForm(LispVal datum) {
		if (datum instanceof LispSymbol s) {
			if (s.name().equals("&form") || s.name().equals("&env")) {
				throw new LispReadException(
						s.name() + " cannot name a macro parameter: it is the body's implicit argument");
			}
			return;
		}
		List<LispVal> parts = ClojureLowerUtil.items(datum);
		if (parts == null) {
			return;
		}
		for (LispVal part : parts) {
			refuseEnvForm(part);
		}
	}

	/**
	 * A macro's expander: one lambda over the call's argument list, dispatching on its
	 * length like the multi-arity dispatch and applying each arity's parameters (with
	 * their destructuring prologue) to the lowered body. The same lambda runs at lower
	 * time (through the macro evaluator) and at run time (through the table global), so
	 * the two expansions agree by construction.
	 */
	static LispVal macroExpander(ClojureLowering ctx, String name, List<ClojureLowering.Clause> clauses) {
		LispSymbol args = ctx.freshTemp();
		if (clauses.size() == 1 && !clauses.get(0).variadic()) {
			ClojureLowering.Clause only = clauses.get(0);
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(args),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil.sym("="),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args), new LispInteger(only.fixed())),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
											ClojureLowerUtil.list(only.params()), only.wrapped()),
									args),
							ClojureRefusals.refusal(ClojureRefusals.ARITY,
									LispString.literal("wrong number of arguments passed to macro: " + name))));
		}
		LispSymbol count = ctx.freshTemp();
		List<LispVal> arms = new ArrayList<>();
		for (ClojureLowering.Clause clause : clauses) {
			LispVal test = clause.variadic()
					? ClojureLowerUtil.list(ClojureLowerUtil.sym(">="), count, new LispInteger(clause.fixed()))
					: ClojureLowerUtil.list(ClojureLowerUtil.sym("="), count, new LispInteger(clause.fixed()));
			arms.add(ClojureLowerUtil.list(test,
					ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), ClojureLowerUtil
						.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(clause.params()), clause.wrapped()),
							args)));
		}
		arms.add(ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, ClojureRefusals.refusal(ClojureRefusals.ARITY,
				LispString.literal("wrong number of arguments passed to macro: " + name))));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(args), ClojureLowerUtil.list(
				ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(List
					.of(ClojureLowerUtil.list(count, ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args)))),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("cond"), arms)));
	}

	/**
	 * A call whose head names a macro -- the current namespace's own, a referred one, or
	 * one reached through an alias or its namespace's full name: the expansion, lowered
	 * in place of the call. A local binding shadows the macro (a parameter, a {@code let}
	 * name); a macro name without its expander is a call above its definition. Null when
	 * the head names no macro.
	 */
	static @Nullable LispVal macroCall(ClojureLowering ctx, LispVal form, String name, List<LispVal> items) {
		String key = macroKey(ctx, name);
		if (key == null) {
			return null;
		}
		LispVal expander = ctx.macros.get(key);
		if (expander == null) {
			throw new LispReadException("macro `" + name + "` used before its definition");
		}
		// a macro a wrapper defined closes over the wrapper's bindings: the closure its
		// run stored in the macro-time image, not the expander datum re-evaluated with
		// no binding in reach
		LispVal callable = ctx.nestedMacros.contains(key) ? macroClosureRef(key) : expander;
		return expandMacro(ctx, name, callable, items, ctx.envMacros.contains(key), ctx.standsAtTopLevel(form));
	}

	/**
	 * The special a macro body's {@code &env} reads: the call's locals, nil outside an
	 * expansion while the program lowers (a run-time {@code macroexpand}'s, the oracle's
	 * nil).
	 */
	static final String MACRO_ENV = "RONTOLISP::%CLOJURE-MACRO-ENV";

	/** The special a macro body's {@code &form} reads: the call being expanded. */
	static final String MACRO_FORM = "RONTOLISP::%CLOJURE-MACRO-FORM";

	/**
	 * The locals in reach while a macro body runs, the oracle's
	 * {@code Compiler/LOCAL_ENV}: every expansion binds it to the call's {@code &env},
	 * and {@code macroexpand-1} hands it on as the {@code &env} of the macro it expands,
	 * so a body expanding a form of its call (a walker's,
	 * {@code clojure.walk/macroexpand-all}'s) expands it among the call's locals, like
	 * the oracle's; riddley's walk grows it as it enters binding forms.
	 */
	static final String LOCAL_ENV = "RONTOLISP::%CLOJURE-LOCAL-ENV";

	/**
	 * The run-time library's local binding of a symbol and a class value, what
	 * {@code &env} holds for a local: the oracle's {@code Compiler$LocalBinding}, whose
	 * {@code sym}, {@code tag}, {@code hasJavaClass} and {@code getJavaClass} the
	 * instance calls answer ({@link ClojureValueMethodLowering}).
	 */
	static final String LOCAL_BINDING = "RONTOLISP::%CLOJURE-LOCAL-BINDING";

	/** Whether a value is a local binding. */
	static final String LOCAL_BINDING_P = "RONTOLISP::%CLOJURE-LOCAL-BINDING-P";

	/**
	 * The value of {@code &env} at a call: nil where the call sees no local, like the
	 * oracle's, else a map of each local's symbol to its local binding
	 * ({@link #LOCAL_BINDING}), which holds the class the lowering knows of the local --
	 * its hint ({@link ClojureLowering#localHint}), else the construction a {@code let}
	 * binds it to ({@link ClojureInteropLowering#hostClassOf}). The oracle's compiler
	 * infers one for a literal and a tagged call too.
	 */
	private static LispVal envValue(ClojureLowering ctx) {
		java.util.TreeSet<String> locals = new java.util.TreeSet<>(ctx.visibleLocals());
		if (locals.isEmpty()) {
			return ClojureLowering.NIL_CONST;
		}
		List<LispVal> pairs = new ArrayList<>();
		for (String local : locals) {
			LispVal key = ctx.quote(new LispSymbol(local));
			String inferred = ctx.localHint(local);
			if (inferred == null) {
				inferred = ClojureInteropLowering.hostClassOf(ctx, ctx.localSym(local));
			}
			pairs.add(key);
			pairs.add(ClojureLowerUtil.list(new LispSymbol(LOCAL_BINDING), key,
					inferred == null ? ClojureLowering.NIL_CONST : ClojureInteropLowering.classValueForm(inferred)));
		}
		return ClojureCollectionLowering.mapBuild(pairs);
	}

	/**
	 * The var key of the program macro a head names at the current point, or null: a
	 * local binding shadows the macro, and a name no macro owns has none.
	 */
	static @Nullable String macroKey(ClojureLowering ctx, String name) {
		if (ctx.isLocal(name)) {
			return null; // a local binding shadows the macro
		}
		String key = ctx.resolveVar(name);
		return key != null && ctx.globals.get(key) == ClojureLowering.Kind.MACRO ? key : null;
	}

	/**
	 * One macro call expanded: the argument datums travel quoted (the same values a
	 * quoted form answers at run time, so the two expanders agree) into one application
	 * of the expander, the answer decodes back to a datum and lowers like any other form
	 * -- which expands the macros the expansion calls, one depth deeper. Reader metadata
	 * travels with the arguments ({@link ClojureLowering#quoteData}) as the metadata of
	 * the symbol or collection it sits on, like the oracle's forms carry it, so the body
	 * reads it with {@code meta} and a mutable deftype flag below a selecting macro
	 * survives.
	 */
	static LispVal expandMacro(ClojureLowering ctx, String name, LispVal expander, List<LispVal> items,
			boolean bindsEnv, boolean topLevel) {
		if (ctx.macroDepth >= ClojureLowering.MAX_MACRO_DEPTH) {
			throw new LispReadException("macro expansion of `" + name + "` did not terminate");
		}
		if (ctx.macroEvaluator == null) {
			throw new LispReadException(
					"macro `" + name + "` cannot expand without a macro evaluator (lower with one)");
		}
		List<LispVal> quoted = new ArrayList<>();
		for (int i = 1; i < items.size(); i++) {
			quoted.add(ctx.quoteData(items.get(i)));
		}
		// the body reads the load's specials where the call expands, like the oracle's
		// macroexpansion inside the load, the call's locals as the locals in reach (what
		// a macroexpand in the body hands on), and a body reading &env or &form the
		// call's locals and the call
		LispSymbol localEnv = new LispSymbol(LOCAL_ENV);
		List<LispVal> bindings = new ArrayList<>(List.of(
				ClojureLowerUtil.list(ClojureCoreSpecials.NS, ClojureCoreSpecials.namespaceObject(ctx.currentNs)),
				ClojureLowerUtil.list(ClojureCoreSpecials.FILE, LispString.literal(ctx.loadingFile)),
				ClojureLowerUtil.list(ClojureCoreSpecials.SOURCE_PATH, LispString.literal(ctx.loadingSourcePath)),
				ClojureLowerUtil.list(localEnv, envValue(ctx))));
		if (bindsEnv) {
			bindings.add(ClojureLowerUtil.list(new LispSymbol(MACRO_ENV), localEnv));
			bindings
				.add(ClojureLowerUtil.list(new LispSymbol(MACRO_FORM), ctx.quoteData(ClojureLowerUtil.list(items))));
		}
		// the answer as a form: a lazy seq in it (a concat, a lazy map) realizes, since
		// no datum spells one (until 2026-10-29 a concat answer was an unreadable value)
		LispVal invocation = ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), ClojureLowerUtil.list(bindings),
				ClojureLowerUtil.list(FORM_OF, ClojureLowerUtil.list(ClojureLowerUtil.sym("funcall"), expander,
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), quoted))));
		handOverCaughtClasses(ctx, ctx.macroEvaluator);
		LispVal value;
		try {
			value = ctx.macroEvaluator.evaluate(invocation);
		}
		catch (RuntimeException ex) {
			throw new LispReadException("in macro `" + name + "`: " + exMessage(ex));
		}
		LispVal expansion;
		try {
			expansion = decodeDatum(ctx, value);
		}
		catch (LispReadException ex) {
			throw new LispReadException("macro `" + name + "` answered an unreadable value: " + ex.getMessage());
		}
		if (topLevel) {
			// a top-level call's expansion stands at top level, so the definitions it
			// holds are pre-scanned like a top-level datum's
			ctx.declareExpansion(expansion);
		}
		ctx.macroDepth++;
		try {
			// the expansion stands where the call stood, so it inherits the call's
			// tail position: a recur it holds recurs (data.json's codepoint-case
			// around a loop's recur), one in an argument slot still refuses
			return ctx.lowerTailSlot(expansion);
		}
		finally {
			ctx.macroDepth--;
		}
	}

	/**
	 * The run-time library's value as a form: every lazy seq in its lists and vectors
	 * realized, the value itself where none is ({@code %clojure-form-of}).
	 */
	static final LispSymbol FORM_OF = new LispSymbol("RONTOLISP::%CLOJURE-FORM-OF");

	static String exMessage(RuntimeException ex) {
		String message = ex.getMessage();
		return message == null ? ex.toString() : message;
	}

	/**
	 * The name of the namespace a run-time value stands for: a namespace object
	 * {@code (:C%NS-OBJECT "name")} or a symbol naming one (carrying metadata or not);
	 * null for anything else.
	 */
	static @Nullable String namespaceName(ClojureLowering ctx, LispVal value) {
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol tag && tag.name().equals(":C%NS-OBJECT")
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispString name) {
			return name.value();
		}
		if (value instanceof LispSymbol
				|| value instanceof LispCons wrapper && ClojureLowerUtil.isSymbolNamed(wrapper.car(), ":C%SYMBOL")) {
			LispVal datum = ClojureLowerUtil.stripMeta(decodeDatum(ctx, value));
			return datum instanceof LispSymbol symbol ? symbol.name() : null;
		}
		return null;
	}

	/**
	 * A macro answer back to a datum: the inverse of {@link #quote}, so the expansion
	 * lowers the way the quoted call-site data would. Mangled symbols shed the prefix,
	 * keyword and set wrappers answer their datum, a pattern its regex literal, vectors
	 * and tables their literals, a host UUID or instant its literal's marker
	 * ({@link #decodeHostValue}), and a gensym ({@code #:}-spelled, uninterned) travels
	 * as itself so the {@code #:} bypass lowers it back to the same symbol. A value
	 * carrying metadata -- a symbol carrying it, a collection {@code with-meta} or a
	 * reader layer attached at macro time -- decodes with it as reader metadata, so a
	 * defn name varied at macro time keeps what the expansion attached and a literal
	 * keeps the metadata it travelled with.
	 */
	static LispVal decodeDatum(ClojureLowering ctx, LispVal value) {
		return decodeWithMetas(ctx, value, collectMetas(ctx, value),
				Collections.newSetFromMap(new IdentityHashMap<>()));
	}

	/**
	 * The macro-time metadata of the expansion's collections, by identity, in one
	 * evaluation: the maps a {@code with-meta} or an argument's reader layer attached, so
	 * decoding wraps only the collections carrying some. (A symbol carrying metadata
	 * carries it itself.) Empty without an evaluator, without collections, or when the
	 * evaluator cannot answer.
	 */
	private static Map<LispVal, LispVal> collectMetas(ClojureLowering ctx, LispVal value) {
		// a run-time value's metadata is the running program's, a macro-time value's
		// the macro-time evaluator's
		ClojureRunTime.Host host = ctx.decodingFor;
		ClojureMacroEvaluator macroEvaluator = ctx.macroEvaluator;
		if (host == null && macroEvaluator == null) {
			return Map.of();
		}
		List<LispVal> nodes = new ArrayList<>();
		collectNodes(value, nodes, new IdentityHashMap<>());
		if (nodes.isEmpty()) {
			return Map.of();
		}
		List<LispVal> metas = host != null ? host.metasOf(nodes)
				: macroEvaluator != null ? macroEvaluator.metasOf(nodes) : null;
		if (metas == null || metas.size() != nodes.size()) {
			return Map.of();
		}
		Map<LispVal, LispVal> out = new IdentityHashMap<>();
		for (int i = 0; i < nodes.size(); i++) {
			if (!(metas.get(i) instanceof LispNil)) {
				out.put(nodes.get(i), metas.get(i));
			}
		}
		return out;
	}

	/**
	 * Every collection of a macro-time value metadata may sit on -- a list (its head
	 * cell), a wrapper (a set, a sorted collection), a vector, a table -- once each by
	 * identity, the members of each walked. A keyword wrapper carries none.
	 */
	private static void collectNodes(LispVal value, List<LispVal> nodes, Map<LispVal, Boolean> seen) {
		boolean vector = value instanceof am.ik.rontolisp.LispArray array && array.dimensions().length == 1;
		if (!(value instanceof LispCons || vector || value instanceof LispHashTable) || seen.containsKey(value)
				|| value instanceof LispCons keyword && ClojureLowerUtil.isSymbolNamed(keyword.car(), ":C%KEYWORD")) {
			return;
		}
		seen.put(value, Boolean.TRUE);
		nodes.add(value);
		if (value instanceof LispCons) {
			LispVal run = value;
			while (run instanceof LispCons cell) {
				collectNodes(cell.car(), nodes, seen);
				run = cell.cdr();
			}
			return;
		}
		if (value instanceof am.ik.rontolisp.LispArray array) {
			for (int i = 0; i < array.totalSize(); i++) {
				collectNodes(array.readFlat(i), nodes, seen);
			}
			return;
		}
		for (LispHashTable.Entry entry : ((LispHashTable) value).entries()) {
			collectNodes(entry.key(), nodes, seen);
			collectNodes(entry.value(), nodes, seen);
		}
	}

	private static LispVal decodeWithMetas(ClojureLowering ctx, LispVal value, Map<LispVal, LispVal> metas,
			Set<LispVal> active) {
		LispVal decoded = decodeValue(ctx, value, metas, active);
		LispVal meta = metas.get(value);
		return meta == null ? decoded : readerMeta(ctx, decoded, meta, metas, active);
	}

	/**
	 * A decoded datum under the reader metadata {@code (%with-meta datum meta)} of a
	 * metadata map, decoded in turn (a map holding itself stays out).
	 */
	private static LispVal readerMeta(ClojureLowering ctx, LispVal decoded, LispVal meta, Map<LispVal, LispVal> metas,
			Set<LispVal> active) {
		if (meta instanceof LispNil || !active.add(meta)) {
			return decoded;
		}
		try {
			return ClojureLowerUtil.list(new LispSymbol(ClojureLowerUtil.READER_META), decoded,
					decodeWithMetas(ctx, meta, metas, active));
		}
		finally {
			active.remove(meta);
		}
	}

	private static LispVal decodeValue(ClojureLowering ctx, LispVal value, Map<LispVal, LispVal> metas,
			Set<LispVal> active) {
		if (value instanceof LispNil) {
			return new LispSymbol("nil");
		}
		if (value instanceof LispTrue) {
			return new LispSymbol("true");
		}
		if (value instanceof LispSymbol s) {
			String symbol = s.name();
			if (symbol.equals("false") || symbol.equals("T")) {
				return new LispSymbol(symbol.equals("T") ? "true" : "false");
			}
			if (symbol.startsWith("#:")) {
				return new LispSymbol(symbol);
			}
			if (symbol.startsWith(ClojureLowering.PREFIX)) {
				return new LispSymbol(unmangleName(symbol.substring(ClojureLowering.PREFIX.length())));
			}
			if (ctx.decodingFor != null) {
				return embedded(ctx, value);
			}
			throw new LispReadException("an unreadable symbol: " + value.print());
		}
		if (value instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol tag) {
				if (tag.name().equals(":C%KEYWORD")) {
					return decodeKeyword(ctx, cons);
				}
				if (tag.name().equals(":C%SYMBOL")) {
					return decodeMetaSymbol(ctx, cons, metas, active);
				}
				if (tag.name().equals(":C%SET")) {
					return decodeSet(ctx, cons, metas, active);
				}
				if (tag.name().equals(":C%RECORD")) {
					return decodeRecord(ctx, cons, metas, active);
				}
				if (tag.name().equals(":C%SORTED")) {
					return decodeSorted(ctx, cons, metas, active);
				}
				if (tag.name().equals(":C%PATTERN")) {
					return decodePattern(cons);
				}
				if (tag.name().equals(":C%CLASS")) {
					return decodeClass(ctx, cons);
				}
				if (tag.name().equals(":C%INST") || tag.name().equals(":C%TIMESTAMP")
						|| tag.name().equals(":C%CALENDAR") || tag.name().equals(":C%UUID")) {
					return decodeTagged(cons);
				}
				if (tag.name().equals(ClojureDecimalLowering.TAG)) {
					return decodeDecimal(cons);
				}
				if (ctx.decodingFor != null && tag.name().startsWith(":")) {
					// any other run-time value of a tagged kind -- an atom, a var, a
					// deftype, a delay ... -- is the object itself where it is evaluated
					return embedded(ctx, value);
				}
				if (tag.name().equals(":C%ATOM")) {
					throw new LispReadException("an atom cannot travel through a macro expansion");
				}
				if (tag.name().equals(":C%VAR")) {
					return decodeVar(cons);
				}
			}
			List<LispVal> out = new ArrayList<>();
			LispVal run = value;
			while (run instanceof LispCons cell) {
				String named = out.size() == 1 && namesClassNext(out.get(0)) ? classValueName(cell.car()) : null;
				out.add(named != null ? new LispSymbol(named) : decodeWithMetas(ctx, cell.car(), metas, active));
				run = cell.cdr();
			}
			if (run instanceof LispNil) {
				return ClojureLowerUtil.list(out);
			}
			LispVal tail = decodeWithMetas(ctx, run, metas, active);
			for (int i = out.size() - 1; i >= 0; i--) {
				tail = new LispCons(out.get(i), tail);
			}
			return tail;
		}
		if (value instanceof LispArray array && array.dimensions().length == 1) {
			List<LispVal> elements = new ArrayList<>();
			elements.add(ClojureReader.VECTOR);
			for (int i = 0; i < array.totalSize(); i++) {
				elements.add(decodeWithMetas(ctx, array.readFlat(i), metas, active));
			}
			return ClojureLowerUtil.list(elements);
		}
		if (value instanceof LispHashTable table) {
			List<LispVal> elements = new ArrayList<>();
			elements.add(new LispSymbol("%hash-map"));
			for (LispHashTable.Entry entry : table.entries()) {
				elements.add(decodeWithMetas(ctx, entry.key(), metas, active));
				elements.add(decodeWithMetas(ctx, entry.value(), metas, active));
			}
			return ClojureLowerUtil.list(elements);
		}
		if (value instanceof LispString || value instanceof LispChar || value instanceof LispInteger
				|| value instanceof am.ik.rontolisp.LispBigInteger || value instanceof am.ik.rontolisp.LispRatio
				|| value instanceof am.ik.rontolisp.LispDouble) {
			return value;
		}
		if (value instanceof am.ik.rontolisp.LispJavaObject host) {
			LispVal own = decodeHostValue(ctx, host.ref());
			if (own != null) {
				return own;
			}
		}
		if (ctx.decodingFor != null) {
			return embedded(ctx, value);
		}
		throw new LispReadException("an unreadable value: " + value.print());
	}

	/**
	 * Whether a form's head is a special form reading a class name next: {@code new},
	 * {@code .} and {@code catch}, whose operand the oracle's compiler takes as a class
	 * object too (measured on clj 1.12.6: {@code (list 'new java.util.ArrayList 3)},
	 * {@code (list '. Math 'abs -1)} and a {@code catch} of a class object in a macro's
	 * answer compile like the spelled name) -- what tools.analyzer.jvm's ASTs hand
	 * core.async's state machine.
	 */
	private static boolean namesClassNext(LispVal head) {
		return head instanceof LispSymbol symbol
				&& (symbol.name().equals("new") || symbol.name().equals(".") || symbol.name().equals("catch"));
	}

	/**
	 * The binary name of the class a macro-time class value stands for -- a host class
	 * object or a {@code (:C%CLASS name)} designator -- or null for any other value.
	 */
	private static @Nullable String classValueName(LispVal value) {
		if (value instanceof am.ik.rontolisp.LispJavaObject host && host.ref() instanceof Class<?> type) {
			return type.getName();
		}
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol tag && tag.name().equals(":C%CLASS")
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispString name
				&& rest.cdr() instanceof LispNil) {
			return name.value();
		}
		return null;
	}

	/**
	 * A run-time value no datum spells -- a function, an atom, a host object -- as the
	 * object itself, the oracle's compiler's constant: the marker over the core form the
	 * running program evaluates to the very object ({@link ClojureRunTime#EMBEDDED}).
	 */
	private static LispVal embedded(ClojureLowering ctx, LispVal value) {
		ClojureRunTime.Host host = ctx.decodingFor;
		if (host == null) {
			throw new LispReadException("an unreadable value: " + value.print());
		}
		return ClojureLowerUtil.list(ClojureRunTime.EMBEDDED, host.constant(value));
	}

	/**
	 * A host {@code java.util.UUID} or instant back to the marker of its literal: the
	 * oracle's compiler embeds one by printing its {@code #uuid} or {@code #inst} and
	 * reading it back, which here reads this front end's own value (a {@code Timestamp}
	 * and a {@code Calendar}, like the oracle's, come back a Date). A class value, which
	 * the oracle's compiler embeds as a constant, comes back the class literal's own
	 * spelling. Null for any other host object, which has no spelling to compile.
	 */
	private static @Nullable LispVal decodeHostValue(ClojureLowering ctx, Object ref) {
		if (ref instanceof java.util.UUID uuid) {
			return ClojureLowerUtil.list(ClojureDefaultReaders.UUID, new LispInteger(uuid.getMostSignificantBits()),
					new LispInteger(uuid.getLeastSignificantBits()));
		}
		if (ref instanceof java.util.Date date) {
			return ClojureLowerUtil.list(ClojureDefaultReaders.INST, new LispInteger(date.getTime()));
		}
		if (ref instanceof java.util.Calendar calendar) {
			return ClojureLowerUtil.list(ClojureDefaultReaders.INST, new LispInteger(calendar.getTimeInMillis()));
		}
		if (ref instanceof Class<?> type) {
			// a class value the oracle's compiler embeds as a constant: the class
			// literal's own spelling, the same value a source spelling lowers to
			return ClojureLowerUtil.list(ClojureRunTime.EMBEDDED, classSpelling(ctx, type.getName()));
		}
		return null;
	}

	/**
	 * A class designator answer -- {@code (:C%CLASS name)}, a class value where the
	 * macro-time host makes none (a native image), a record's or deftype's class -- back
	 * to the value it is ({@link #classSpelling}), the same form a macro-time host class
	 * decodes to ({@link #decodeHostValue}), so the binary lowers as the JVM does. Its
	 * head is this front end's own keyword symbol, which no quoted datum spells (a
	 * keyword literal quotes to the {@code :C%KEYWORD} wrapper), so it travels under
	 * {@link ClojureRunTime#EMBEDDED}.
	 */
	static LispVal decodeClass(ClojureLowering ctx, LispCons wrapper) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() == 2 && parts.get(1) instanceof LispString name) {
			return ClojureLowerUtil.list(ClojureRunTime.EMBEDDED, classSpelling(ctx, name.value()));
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * The form a class value of the class {@code name} lowers to as the class's source
	 * spelling would ({@link ClojureInteropLowering#classValue},
	 * {@link ClojureValueClasses#classKeyword}), else -- a record's or deftype's class, a
	 * class no spelling here names -- its {@code (list :C%CLASS name)} construction.
	 */
	private static LispVal classSpelling(ClojureLowering ctx, String name) {
		LispVal literal = ClojureInteropLowering.classValue(ctx, name);
		if (literal == null) {
			literal = ClojureValueClasses.classKeyword(ctx, name);
		}
		return literal != null ? literal : ClojureCoreLowering.classDesignator(name);
	}

	/**
	 * A symbol carrying metadata back to the symbol under its reader metadata, which the
	 * lowering reads where it consumes the name ({@code ^:private}, {@code :tag},
	 * {@code :test} ...) and drops elsewhere.
	 */
	private static LispVal decodeMetaSymbol(ClojureLowering ctx, LispCons wrapper, Map<LispVal, LispVal> metas,
			Set<LispVal> active) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() == 3 && parts.get(1) instanceof LispSymbol) {
			return readerMeta(ctx, decodeWithMetas(ctx, parts.get(1), metas, active), parts.get(2), metas, active);
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	static LispVal decodeKeyword(ClojureLowering ctx, LispCons wrapper) {
		if (wrapper.cdr() instanceof LispCons rest && rest.car() instanceof LispString spelling
				&& rest.cdr() instanceof LispNil) {
			return new LispSymbol(":" + spelling.value());
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * A record answer back to its literal: {@code (%record ns.Name {entries})}, which
	 * lowers through the map constructor like the source spelling.
	 */
	static LispVal decodeRecord(ClojureLowering ctx, LispCons wrapper, Map<LispVal, LispVal> metas,
			Set<LispVal> active) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() == 5 && parts.get(3) instanceof LispHashTable table
				&& parts.get(4) instanceof LispString className) {
			return ClojureLowerUtil.list(new LispSymbol("%record"), new LispSymbol(className.value()),
					decodeWithMetas(ctx, table, metas, active));
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * A sorted collection answer back to its literal: a map or set literal of its entries
	 * or members in order, which builds an unsorted one, like the oracle's compiler (a
	 * returned collection is a literal of its kind, so {@code sorted?} of it is false).
	 */
	static LispVal decodeSorted(ClojureLowering ctx, LispCons wrapper, Map<LispVal, LispVal> metas,
			Set<LispVal> active) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() == 4 && parts.get(3) instanceof LispArray items
				&& items.dimensions().length == 1) {
			boolean set = !(parts.get(1) instanceof LispNil);
			List<LispVal> elements = new ArrayList<>();
			elements.add(new LispSymbol(set ? "%hash-set" : "%hash-map"));
			for (int i = 0; i < items.totalSize(); i++) {
				LispVal item = items.readFlat(i);
				if (set) {
					elements.add(decodeWithMetas(ctx, item, metas, active));
				}
				else if (item instanceof LispArray entry && entry.totalSize() == 2) {
					elements.add(decodeWithMetas(ctx, entry.readFlat(0), metas, active));
					elements.add(decodeWithMetas(ctx, entry.readFlat(1), metas, active));
				}
				else {
					throw new LispReadException("an unreadable value: " + wrapper.print());
				}
			}
			return ClojureLowerUtil.list(elements);
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * A pattern answer back to the regex literal of its source, which compiles to an
	 * equivalent pattern (the oracle's expansion holds the one Pattern object; this one
	 * compiles its own, so only identity tells them apart).
	 */
	static LispVal decodePattern(LispCons wrapper) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() == 6 && parts.get(2) instanceof LispString source) {
			return ClojureLowerUtil.list(ClojureReader.REGEX, source);
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * An instant or UUID answer back to its literal's marker: a UUID's two halves, any
	 * instant's milliseconds, so a Timestamp or a Calendar comes back a Date, like the
	 * oracle's compiler, which embeds such a constant by printing its {@code #inst} and
	 * reading it back.
	 */
	static LispVal decodeTagged(LispCons wrapper) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		boolean uuid = ClojureLowerUtil.isSymbolNamed(wrapper.car(), ":C%UUID");
		if (parts != null && parts.size() >= 2 && parts.get(1) instanceof LispInteger first) {
			if (!uuid) {
				return ClojureLowerUtil.list(ClojureDefaultReaders.INST, first);
			}
			if (parts.size() == 3 && parts.get(2) instanceof LispInteger second) {
				return ClojureLowerUtil.list(ClojureDefaultReaders.UUID, first, second);
			}
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * A decimal answer back to its literal's marker, {@code (%decimal unscaled scale)},
	 * which lowers to the same decimal: the oracle's compiler embeds the BigDecimal
	 * constant itself.
	 */
	static LispVal decodeDecimal(LispCons wrapper) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() == 3
				&& (parts.get(1) instanceof LispInteger || parts.get(1) instanceof am.ik.rontolisp.LispBigInteger)
				&& parts.get(2) instanceof LispInteger) {
			return ClojureLowerUtil.list(ClojureDecimalLowering.MARKER, parts.get(1), parts.get(2));
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * A var answer back to its {@code (var ns/name)} datum, which lowers back to the same
	 * var: what {@code #=(var x)} stands as, and what a macro answering a var expands to.
	 */
	static LispVal decodeVar(LispCons wrapper) {
		List<LispVal> parts = ClojureLowerUtil.items(wrapper);
		if (parts != null && parts.size() >= 3 && parts.get(1) instanceof LispString name) {
			return ClojureLowerUtil.list(new LispSymbol("var"), new LispSymbol(name.value()));
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	static LispVal decodeSet(ClojureLowering ctx, LispCons wrapper, Map<LispVal, LispVal> metas, Set<LispVal> active) {
		if (wrapper.cdr() instanceof LispCons rest && rest.car() instanceof LispHashTable table
				&& rest.cdr() instanceof LispNil) {
			List<LispVal> elements = new ArrayList<>();
			elements.add(new LispSymbol("%hash-set"));
			for (LispHashTable.Entry entry : table.entries()) {
				elements.add(decodeWithMetas(ctx, entry.key(), metas, active));
			}
			return ClojureLowerUtil.list(elements);
		}
		throw new LispReadException("an unreadable value: " + wrapper.print());
	}

	/**
	 * The inverse of {@link #mangle}: {@code %%} is {@code %}, {@code %c} is {@code :},
	 * anything else travels as spelled.
	 */
	static String unmangleName(String mangled) {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < mangled.length(); i++) {
			char c = mangled.charAt(i);
			if (c == '%' && i + 1 < mangled.length()) {
				char next = mangled.charAt(i + 1);
				if (next == '%') {
					out.append('%');
					i++;
					continue;
				}
				if (next == 'c') {
					out.append(':');
					i++;
					continue;
				}
			}
			out.append(c);
		}
		return out.toString();
	}

	/**
	 * {@code `form}: syntax-quote, lowered to {@code quote} with unquote splicing over
	 * the mangled namespace, a qualified symbol through {@link #unspelled}. A symbol
	 * naming a var the defining namespace sees qualifies with its namespace (like the
	 * oracle's read-time resolution, so the expansion reaches it from any namespace); a
	 * special form stays bare, while every other symbol qualifies even when it resolves
	 * to nothing: a core name the namespace sees spells {@code clojure.core/name}, any
	 * other unresolved spelling the defining namespace, an alias head its namespace, a
	 * class head its fully qualified name. {@code ~} lowers its form as code, {@code ~@}
	 * splices a sequence into the enclosing list, vector, map or set, and each {@code x#}
	 * binds one fresh {@code x__N__auto__} (the oracle's spelling) per syntax-quote node,
	 * so the name is one symbol per expansion and the same symbol at every occurrence
	 * within it.
	 */
	static LispVal syntaxQuote(ClojureLowering ctx, LispVal datum) {
		return syntaxQuoteNode(ctx, datum);
	}

	static LispVal syntaxQuoteNode(ClojureLowering ctx, LispVal datum) {
		Map<String, LispSymbol> gens = new LinkedHashMap<>();
		ctx.syntaxGens.add(gens);
		try {
			LispVal body = syntaxQuoted(ctx, datum, 1, gens);
			if (gens.isEmpty()) {
				return body;
			}
			List<LispVal> bindings = new ArrayList<>();
			for (Map.Entry<String, LispSymbol> entry : gens.entrySet()) {
				bindings.add(ClojureLowerUtil.list(entry.getValue(), ClojureLowerUtil
					.list(new LispSymbol("RONTOLISP::%CLOJURE-AUTO-GENSYM"), LispString.literal(entry.getKey()))));
			}
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let"), ClojureLowerUtil.list(bindings), body);
		}
		finally {
			ctx.syntaxGens.remove(ctx.syntaxGens.size() - 1);
		}
	}

	static LispVal syntaxQuoted(ClojureLowering ctx, LispVal datum, int level, Map<String, LispSymbol> gens) {
		List<LispVal> marked = ClojureLowerUtil.items(datum, List.of());
		if (!marked.isEmpty() && marked.get(0) == ClojureReader.VECTOR) {
			return syntaxQuotedVector(ctx, marked.subList(1, marked.size()), level, gens);
		}
		if (!marked.isEmpty() && ClojureLowerUtil.isSymbolNamed(marked.get(0), "%hash-map")) {
			return syntaxQuotedMap(ctx, marked.subList(1, marked.size()), level, gens);
		}
		if (!marked.isEmpty() && ClojureLowerUtil.isSymbolNamed(marked.get(0), "%hash-set")) {
			return syntaxQuotedSet(ctx, marked.subList(1, marked.size()), level, gens);
		}
		if (!marked.isEmpty()
				&& (marked.get(0) == ClojureReader.REGEX || ClojureLowerUtil.isSymbolNamed(marked.get(0), "%regex"))) {
			return ClojureCollectionLowering.regexForm(marked);
		}
		if (!marked.isEmpty() && ClojureLowerUtil.isSymbolNamed(marked.get(0), "%record")) {
			// a record literal is already a value: syntax-quote leaves it alone
			return ClojureProtocolLowering.recordLiteral(ctx, marked);
		}
		if (!marked.isEmpty() && ClojureDefaultReaders.isMarker(marked.get(0))) {
			// so is an #inst or #uuid literal
			return ClojureDefaultReaders.construction(marked);
		}
		if (!marked.isEmpty() && ClojureDecimalLowering.isMarker(marked.get(0))) {
			// and a decimal literal
			return ClojureDecimalLowering.literal(ctx, marked);
		}
		if (datum instanceof LispCons) {
			List<LispVal> parts = ClojureLowerUtil.items(datum);
			if (parts == null) {
				throw new LispReadException("a dotted list is not a Clojure form");
			}
			if (!parts.isEmpty() && parts.get(0) instanceof LispSymbol head) {
				if (head.name().equals(ClojureLowerUtil.READER_META) && parts.size() == 3) {
					return syntaxQuotedMeta(ctx, datum, level, gens);
				}
				if (head.name().equals("syntax-quote")) {
					ClojureLowerUtil.isTrue(parts.size() == 2, "syntax-quote takes one form");
					return syntaxQuoteNode(ctx, parts.get(1));
				}
				if (head.name().equals("unquote")) {
					ClojureLowerUtil.isTrue(parts.size() == 2, "unquote takes one form");
					if (level == 1) {
						return unquoted(ctx, parts.get(1));
					}
					return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"), syntaxQuotedSymbol(ctx, "unquote"),
							syntaxQuoted(ctx, parts.get(1), level - 1, gens));
				}
				if (head.name().equals("unquote-splicing")) {
					ClojureLowerUtil.isTrue(parts.size() == 2, "unquote-splicing takes one form");
					if (level == 1) {
						throw new LispReadException(
								"unquote-splicing outside a sequence: `~@` only splices inside a list, vector, map or set");
					}
					return ClojureLowerUtil.list(ClojureLowerUtil.sym("list"),
							syntaxQuotedSymbol(ctx, "unquote-splicing"),
							syntaxQuoted(ctx, parts.get(1), level - 1, gens));
				}
			}
			return syntaxQuotedSeq(ctx, parts, level, gens);
		}
		if (datum instanceof LispSymbol s) {
			return syntaxQuotedSymbol(ctx, s.name(), gens);
		}
		return datum; // numbers, strings and characters are self-evaluating
	}

	/**
	 * A template's form carrying reader metadata ({@code `^String s#},
	 * {@code `(def ^:private ~n v)}), like the oracle's syntax-quote: the form carries
	 * its metadata, a map syntax-quoted in turn ({@code String} qualifies as
	 * {@code java.lang.String}, a {@code ~} inside unquotes), and an unquoted form
	 * answers its value without it, the oracle dropping the metadata of a {@code ~}.
	 */
	static LispVal syntaxQuotedMeta(ClojureLowering ctx, LispVal datum, int level, Map<String, LispSymbol> gens) {
		LispVal target = ClojureLowerUtil.stripMeta(datum);
		List<LispVal> single = unquoteOf(target, level);
		if (single != null) {
			return unquoted(ctx, single.get(1));
		}
		List<LispVal> meta = ClojureLowerUtil
			.items(ClojureCoreLowering.metaDatum(ClojureCoreLowering.metaLayers(datum)), List.of());
		return ClojureCoreLowering.carryingMeta(target, syntaxQuoted(ctx, target, level, gens),
				syntaxQuotedMap(ctx, meta.subList(1, meta.size()), level, gens));
	}

	static LispVal syntaxQuotedSymbol(ClojureLowering ctx, String name) {
		return syntaxQuotedSymbol(ctx, name, null);
	}

	static LispVal syntaxQuotedSymbol(ClojureLowering ctx, String name, @Nullable Map<String, LispSymbol> gens) {
		if (name.equals("nil")) {
			return ClojureLowering.NIL_CONST;
		}
		if (name.equals("true")) {
			return ClojureLowering.TRUE_CONST;
		}
		if (name.equals("false")) {
			return ctx.falseVariable;
		}
		if (name.startsWith(":")) {
			return ClojureCollectionLowering.keywordForm(ClojureCollectionLowering.resolveKeywordSpelling(ctx, name));
		}
		if (name.endsWith("#") && name.length() > 1 && gens != null) {
			String stem = name.substring(0, name.length() - 1);
			LispSymbol bound = gens.get(stem);
			if (bound == null) {
				bound = ctx.freshTemp();
				gens.put(stem, bound);
			}
			return bound;
		}
		// a var of a project namespace qualifies with its namespace, like the
		// oracle's read-time resolution, so the expansion reaches it from any
		// namespace it expands in; a special form stays bare, while every other
		// symbol qualifies even unresolved: a core name the namespace sees
		// as clojure.core/name (a pending program macro below still shadows:
		// shadowedCoreName above), any other unresolved spelling with the defining
		// namespace, an alias head with its namespace, a class head with its fully
		// qualified name -- only a qualified head naming neither stays as written
		if (SYNTAX_QUOTE_BARE.contains(name)) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureLowerUtil.dataSym(name));
		}
		if (ctx.shadowedCoreName(name)) {
			return unspelled(ClojureCoreNames.PREFIX + name);
		}
		String key = ctx.lookupVar(name);
		if (key != null) {
			return unspelled(key);
		}
		return unspelled(unresolvedQualification(ctx, name));
	}

	/**
	 * A template's qualified symbol, quoted through {@link LispNames#UNSPELLED_QUOTE}: it
	 * spells the defun name of the var it names, and a Clojure symbol is never a function
	 * designator by name (run-time {@code eval}/{@code resolve} are refused, a symbol
	 * called as a function looks itself up), so the expanders a run-time expansion keeps
	 * must not arm the dispatch gate for every function their templates name.
	 */
	static LispVal unspelled(String qualified) {
		return ClojureLowerUtil.list(new LispSymbol(LispNames.UNSPELLED_QUOTE), ClojureLowerUtil.dataSym(qualified));
	}

	/**
	 * Where an unresolved syntax-quoted symbol qualifies, like the oracle (measured on
	 * {@code clj} 1.12.6.1673): unqualified, a core name the namespace sees
	 * ({@code (:refer-clojure ...)} may hide it) spells {@code clojure.core/name}, a
	 * class spelling its fully qualified name (an import, then {@code java.lang}, then a
	 * dotted spelling as written -- the oracle refuses to {@code def} over one, so the
	 * class wins) and anything else the defining namespace; qualified, an alias head
	 * spells its namespace (no var check, like the oracle) and a class head its fully
	 * qualified name (dotted as written, imported, or {@code java.lang}); a qualified
	 * head naming neither stays as written.
	 */
	static String unresolvedQualification(ClojureLowering ctx, String name) {
		int slash = ClojureLowering.qualifierSlash(name);
		if (slash < 0) {
			if (name.indexOf('/') >= 0) {
				return name; // several slashes: no one namespace to qualify with
			}
			if (ClojureCoreNames.contains(name) && ClojureNamespaceLowering.coreAllowed(ctx, name)) {
				return ClojureCoreNames.PREFIX + name;
			}
			String renamed = ctx.renamedCore(name);
			if (renamed != null) {
				return ClojureCoreNames.PREFIX + renamed;
			}
			// a class spelling is already fully qualified (measured on the
			// oracle: `java.io.StringWriter reads as written, `String as
			// java.lang.String, an imported name through its import -- and the
			// oracle refuses to def over one, so the class wins over any var)
			String imported = ctx.ns().classNames.get(name);
			if (imported != null) {
				return imported;
			}
			String defaulted = ClojureNamespaceLowering.DEFAULT_IMPORTS.get(name);
			if (defaulted != null) {
				return defaulted;
			}
			if (name.length() > 1 && name.indexOf('.') == name.length() - 1) {
				// a constructor head of an imported class: the class fully
				// qualified ahead of the dot (measured on the oracle: `(String. "a")
				// reads (java.lang.String. "a"), a base naming no class as written),
				// so the expansion constructs it in a namespace without the import
				String base = name.substring(0, name.length() - 1);
				String constructed = ctx.ns().classNames.get(base);
				if (constructed == null) {
					constructed = ClojureNamespaceLowering.DEFAULT_IMPORTS.get(base);
				}
				return constructed == null ? name : constructed + ".";
			}
			if (name.indexOf('.') >= 0) {
				return name;
			}
			return ClojureLowering.varKey(ctx.currentNs, name);
		}
		String head = name.substring(0, slash);
		String tail = name.substring(slash + 1);
		String aliased = ctx.ns().aliases.get(head);
		if (aliased != null) {
			return aliased + "/" + tail;
		}
		if (head.indexOf('.') >= 0) {
			return name; // already fully qualified
		}
		String imported = ctx.ns().classNames.get(head);
		if (imported != null) {
			return imported + "/" + tail;
		}
		String defaulted = ClojureNamespaceLowering.DEFAULT_IMPORTS.get(head);
		if (defaulted != null) {
			return defaulted + "/" + tail;
		}
		return name;
	}

	/**
	 * An unquoted form: code, lowered as written -- except {@code ~x#}, which answers the
	 * gensym the enclosing template bound for {@code x#}.
	 */
	static LispVal unquoted(ClojureLowering ctx, LispVal datum) {
		if (datum instanceof LispSymbol s && s.name().endsWith("#") && s.name().length() > 1) {
			String stem = s.name().substring(0, s.name().length() - 1);
			for (int i = ctx.syntaxGens.size() - 1; i >= 0; i--) {
				LispSymbol bound = ctx.syntaxGens.get(i).get(stem);
				if (bound != null) {
					return bound;
				}
			}
		}
		return ctx.lower(datum);
	}

	static LispVal syntaxQuotedSeq(ClojureLowering ctx, List<LispVal> parts, int level, Map<String, LispSymbol> gens) {
		List<LispVal> segments = new ArrayList<>();
		List<LispVal> run = new ArrayList<>();
		for (LispVal element : parts) {
			List<LispVal> spliced = splicingOf(element, level);
			if (spliced != null) {
				if (!run.isEmpty()) {
					segments.add(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run));
					run = new ArrayList<>();
				}
				segments.add(ClojureSeqLowering.seqAllForm(ctx, ctx.lower(spliced.get(1))));
				continue;
			}
			List<LispVal> single = unquoteOf(element, level);
			run.add(single != null ? unquoted(ctx, single.get(1)) : syntaxQuoted(ctx, element, level, gens));
		}
		if (!run.isEmpty()) {
			segments.add(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run));
		}
		if (segments.isEmpty()) {
			return ClojureLowering.NIL_CONST;
		}
		if (segments.size() == 1) {
			return segments.get(0);
		}
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym("append"), segments);
	}

	/**
	 * The {@code (unquote-splicing X)} parts, or null when the element splices nothing;
	 * reader metadata on it drops, like the oracle's splice.
	 */
	static @Nullable List<LispVal> splicingOf(LispVal element, int level) {
		if (level != 1) {
			return null;
		}
		List<LispVal> parts = ClojureLowerUtil.items(ClojureLowerUtil.stripMeta(element));
		if (parts != null && parts.size() == 2 && ClojureLowerUtil.isSymbolNamed(parts.get(0), "unquote-splicing")) {
			return parts;
		}
		return null;
	}

	/** The {@code (unquote X)} parts, or null when the element unquotes nothing. */
	static @Nullable List<LispVal> unquoteOf(LispVal element, int level) {
		if (level != 1) {
			return null;
		}
		List<LispVal> parts = ClojureLowerUtil.items(element);
		if (parts != null && parts.size() == 2 && ClojureLowerUtil.isSymbolNamed(parts.get(0), "unquote")) {
			return parts;
		}
		return null;
	}

	static LispVal syntaxQuotedVector(ClojureLowering ctx, List<LispVal> elements, int level,
			Map<String, LispSymbol> gens) {
		List<LispVal> segments = new ArrayList<>();
		List<LispVal> run = new ArrayList<>();
		boolean spliced = false;
		for (LispVal element : elements) {
			List<LispVal> splice = splicingOf(element, level);
			if (splice != null) {
				if (!run.isEmpty()) {
					segments.add(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run));
					run = new ArrayList<>();
				}
				segments.add(ClojureSeqLowering.seqAllForm(ctx, ctx.lower(splice.get(1))));
				spliced = true;
				continue;
			}
			List<LispVal> single = unquoteOf(element, level);
			run.add(single != null ? unquoted(ctx, single.get(1)) : syntaxQuoted(ctx, element, level, gens));
		}
		if (!spliced) {
			return ClojureLowerUtil.cons(ClojureLowerUtil.sym("vector"), run);
		}
		if (!run.isEmpty()) {
			segments.add(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run));
		}
		LispVal appended = segments.size() == 1 ? segments.get(0)
				: ClojureLowerUtil.cons(ClojureLowerUtil.sym("append"), segments);
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowerUtil.sym("vector")), appended);
	}

	static LispVal syntaxQuotedMap(ClojureLowering ctx, List<LispVal> pairs, int level, Map<String, LispSymbol> gens) {
		List<LispVal> segments = new ArrayList<>();
		List<LispVal> run = new ArrayList<>();
		boolean spliced = false;
		for (LispVal element : pairs) {
			List<LispVal> splice = splicingOf(element, level);
			if (splice != null) {
				if (!run.isEmpty()) {
					segments.add(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run));
					run = new ArrayList<>();
				}
				// a flat sequence of alternating keys and values, like the
				// literal pairs around it
				segments.add(ClojureSeqLowering.seqAllForm(ctx, ctx.lower(splice.get(1))));
				spliced = true;
				continue;
			}
			List<LispVal> single = unquoteOf(element, level);
			run.add(single != null ? unquoted(ctx, single.get(1)) : syntaxQuoted(ctx, element, level, gens));
		}
		if (!spliced) {
			return ClojureCollectionLowering.mapBuild(run);
		}
		if (!run.isEmpty()) {
			segments.add(ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run));
		}
		LispVal appended = segments.size() == 1 ? segments.get(0)
				: ClojureLowerUtil.cons(ClojureLowerUtil.sym("append"), segments);
		return ClojureCollectionLowering.grownTable(ClojureLowering.NIL_CONST, appended);
	}

	static LispVal syntaxQuotedSet(ClojureLowering ctx, List<LispVal> elements, int level,
			Map<String, LispSymbol> gens) {
		boolean spliced = false;
		for (LispVal element : elements) {
			if (splicingOf(element, level) != null) {
				spliced = true;
				break;
			}
		}
		if (!spliced) {
			List<LispVal> lowered = new ArrayList<>();
			for (LispVal element : elements) {
				List<LispVal> single = unquoteOf(element, level);
				lowered.add(single != null ? unquoted(ctx, single.get(1)) : syntaxQuoted(ctx, element, level, gens));
			}
			return ClojureCollectionLowering.setBuild(ctx, lowered);
		}
		LispSymbol table = ctx.freshTemp();
		List<LispVal> inits = new ArrayList<>();
		List<LispVal> run = new ArrayList<>();
		for (LispVal element : elements) {
			List<LispVal> splice = splicingOf(element, level);
			if (splice != null) {
				if (!run.isEmpty()) {
					inits.add(setSplice(ctx, table, ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run)));
					run = new ArrayList<>();
				}
				inits.add(setSplice(ctx, table, ClojureSeqLowering.seqAllForm(ctx, ctx.lower(splice.get(1)))));
				continue;
			}
			List<LispVal> single = unquoteOf(element, level);
			run.add(single != null ? unquoted(ctx, single.get(1)) : syntaxQuoted(ctx, element, level, gens));
		}
		if (!run.isEmpty()) {
			inits.add(setSplice(ctx, table, ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), run)));
		}
		List<LispVal> body = new ArrayList<>(inits);
		body.add(ClojureCollectionLowering.wrapSet(table));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(List.of(ClojureLowerUtil.list(table, ClojureCollectionLowering.makeTable()))),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), body));
	}

	static LispVal setSplice(ClojureLowering ctx, LispSymbol table, LispVal members) {
		LispSymbol one = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("dolist"), ClojureLowerUtil.list(List.of(one, members)),
				ClojureCollectionLowering.setPut(table, one));
	}

	/**
	 * {@code (gensym)} / {@code (gensym prefix)}: the ordinary uninterned symbol, a fresh
	 * one per evaluation -- per expansion inside a macro, per call at run time -- the
	 * prefix {@code G__} when none is given, like the oracle's. The prefix is what
	 * {@code str} spells of it, like the oracle's ({@code (gensym 'ex)} of core.async's
	 * state machine, a keyword with its colon, nil the empty string): a string literal is
	 * itself, so a program spelling one lowers as it did.
	 */
	static LispVal gensymOf(ClojureLowering ctx, List<LispVal> items) {
		int n = items.size() - 1;
		ClojureLowerUtil.isTrue(n <= 1, "gensym takes an optional prefix");
		if (n == 0) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("gensym"), LispString.literal("G__"));
		}
		LispVal prefix = ctx.lower(items.get(1));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("gensym"),
				prefix instanceof LispString ? prefix : gensymPrefix(ctx, prefix));
	}

	/**
	 * A computed {@code gensym} prefix as {@code str} spells it, nil the empty string.
	 */
	private static LispVal gensymPrefix(ClojureLowering ctx, LispVal prefix) {
		return ClojureStringLowering.strOf(ctx, prefix, LispString.literal(""), ClojureLowering.NIL_CONST);
	}

	/** {@code gensym} as a value: the prefix {@code G__} when none is given. */
	static LispVal gensymValue(ClojureLowering ctx) {
		LispSymbol args = new LispSymbol("args");
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("gensym"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), args,
								gensymPrefix(ctx, ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args)),
								LispString.literal("G__"))));
	}

	/**
	 * The run-time library's {@code eval}: refused there, the lowering's at macro time.
	 */
	static final LispSymbol EVAL = new LispSymbol("RONTOLISP::%CLOJURE-EVAL");

	/**
	 * The run-time library's {@code resolve} of a computed symbol: refused there, the
	 * lowering's at macro time.
	 */
	static final LispSymbol RESOLVE = new LispSymbol("RONTOLISP::%CLOJURE-RESOLVE");

	/**
	 * {@code (eval form)}: a call of the run-time library's {@code eval}, which refuses
	 * in the program and lowers its argument in the macro-time environment
	 * ({@link #evalLowering}), so a macro body, and every helper it calls, evaluates a
	 * form while it expands.
	 */
	static LispVal evalCall(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 2,
				"Wrong number of args (" + (items.size() - 1) + ") passed to: clojure.core/eval");
		return ClojureLowerUtil.list(EVAL, ctx.lower(items.get(1)));
	}

	/** {@code eval} as a value. */
	static LispVal evalValue() {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), EVAL);
	}

	/**
	 * The lowering's half of the macro-time {@code eval} and {@code resolve}, handed to
	 * the macro evaluator when a lowering starts: the value decodes back to its datum
	 * ({@link #decodeDatum}) and lowers in the namespace of the expansion, from a clean
	 * cursor. A macro body's run-time expansion reads the scopes as they stand.
	 * @param ctx the lowering
	 * @return its half
	 */
	static ClojureMacroEvaluator.Lowering evalLowering(ClojureLowering ctx) {
		return new ClojureMacroEvaluator.Lowering() {

			@Override
			public LispVal evalForm(LispVal value) {
				Set<String> known = new HashSet<>(ctx.globals.keySet());
				String own = ctx.currentNs + "/";
				LispVal lowered = ctx.lowerDetached(decodeDatum(ctx, value));
				// a var the form defines is the program's from here on, but the
				// definition runs here only: the program starts with it unbound, like
				// a var a macro body interns (a namespace the form loads joins the
				// program with its definitions)
				for (String key : List.copyOf(ctx.globals.keySet())) {
					if (key.startsWith(own) && !known.contains(key)
							&& ctx.globals.get(key) == ClojureLowering.Kind.VARIABLE) {
						ctx.startsUnbound(key);
					}
				}
				return lowered;
			}

			@Override
			public LispVal resolveForm(LispVal value) {
				LispVal datum = ClojureLowerUtil.stripMeta(decodeDatum(ctx, value));
				if (!(datum instanceof LispSymbol symbol) || symbol.name().startsWith(":")) {
					throw new LispReadException("resolve takes a symbol: " + datum.print());
				}
				return ClojureVarLowering.resolved(ctx, symbol.name());
			}

			@Override
			public LispVal nsResolveForm(LispVal pair) {
				List<LispVal> parts = ClojureLowerUtil.items(pair);
				if (parts == null || parts.size() != 2) {
					throw new LispReadException("ns-resolve takes a namespace and a symbol");
				}
				String namespace = namespaceName(ctx, parts.get(0));
				LispVal datum = ClojureLowerUtil.stripMeta(decodeDatum(ctx, parts.get(1)));
				if (namespace == null || !(datum instanceof LispSymbol symbol) || symbol.name().startsWith(":")) {
					throw new LispReadException(
							"ns-resolve takes a namespace and a symbol: " + parts.get(0).print() + " " + datum.print());
				}
				return ClojureVarLowering.resolvedInNamespace(ctx, namespace, symbol.name());
			}

			@Override
			public String nsMappingState(LispVal namespace) {
				String name = mappedNamespace(namespace);
				// the state is the loaded namespace's
				ClojureNamespaceLowering.loadMapped(ctx, name);
				return name + "\0" + ClojureNamespaceLowering.mappingsState(ctx, name);
			}

			@Override
			public List<@Nullable String> nsMappingParts(String verb, LispVal namespace) {
				String name = mappedNamespace(namespace);
				ClojureNamespaceLowering.loadMapped(ctx, name);
				return ClojureNamespaceLowering.mappingParts(ctx, verb, name);
			}

			@Override
			public LispVal nsMappingForm(String verb, LispVal namespace, int part) {
				String name = mappedNamespace(namespace);
				// a startup namespace the mapping reaches first loads as the program's,
				// ahead of the mapping; a macro's var among the mappings reads its root
				// in this image
				ClojureNamespaceLowering.loadMapped(ctx, name);
				ctx.macroBodyDepth++;
				try {
					Supplier<LispVal> mapping = () -> ctx
						.detached(() -> ClojureNamespaceLowering.mappingPartOfNamed(ctx, verb, name, part));
					// a var it lists is named by whoever takes it out
					return ctx.late == null ? mapping.get() : ctx.late.asking(mapping);
				}
				finally {
					ctx.macroBodyDepth--;
				}
			}

			private String mappedNamespace(LispVal namespace) {
				String name = namespaceName(ctx, namespace);
				if (name == null) {
					throw new LispReadException("a namespace mapping takes a namespace: " + namespace.print());
				}
				return name;
			}

			@Override
			public List<String> namespaceNames() {
				return List.copyOf(ctx.knownNamespaceNames());
			}

			@Override
			public LispVal macroScopeForm(LispVal namespace) {
				String name = namespace instanceof LispString string ? string.value() : "";
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), macroScope(ctx, name));
			}

			@Override
			public LispVal settableForm(LispVal key) {
				return ctx.repointsRoots() && key instanceof LispString name
						? ctx.detached(() -> ClojureRoots.settableForm(ctx, name.value())) : ClojureLowering.NIL_CONST;
			}

			@Override
			public void interned(LispVal var) {
				List<LispVal> parts = ClojureLowerUtil.items(var);
				if (parts != null && parts.size() == 3 && ClojureLowerUtil.isSymbolNamed(parts.get(0), ":C%VAR")
						&& parts.get(1) instanceof LispString key) {
					ctx.macroTimeInterns.add(key.value());
				}
			}

		};
	}

	/**
	 * {@code macroexpand-1} / {@code macroexpand} as a value: the runtime expander
	 * itself.
	 */
	static LispVal macroexpandValue(ClojureLowering ctx, String helper) {
		expandsAtRunTime(ctx);
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol(helper));
	}

	/**
	 * {@code (macroexpand-1 form)} / {@code (macroexpand form)}: the runtime expander
	 * over the form, which resolves its head in {@code *ns*} when it runs.
	 */
	static LispVal macroexpandCall(ClojureLowering ctx, String helper, LispVal form) {
		expandsAtRunTime(ctx);
		return ClojureLowerUtil.list(new LispSymbol(helper), form);
	}

	/**
	 * A core macro's var root as a value, the oracle's macro function over
	 * {@code (&form &env & args)} ({@link ClojureCoreMacros#root}): so {@code @#'when},
	 * {@code @(resolve 'when)} and {@code (def x when)} hand out the function a call
	 * through the var expands with -- {@code (#'when '(when a b) nil 'a 'b)} is
	 * {@code (if a (do b))}. The oracle refuses a bare macro name in value position at
	 * compile time and hands the function out through {@code deref} of the var; here both
	 * positions answer it (deviation).
	 * @param ctx the hub
	 * @param name the macro's name
	 * @return the value form
	 */
	static LispVal coreMacroValue(ClojureLowering ctx, String name) {
		return ClojureCoreMacros.root(ctx, name);
	}

	/**
	 * A program macro's var root, the oracle's macro function: its expander over
	 * {@code (&form &env & args)}, read from the table where the root is read, so a later
	 * {@code defmacro} of the name answers its own ({@link #MACRO_ROOT_OF}). A whole
	 * program carries the table's expanders for it; an open lowering's table holds them
	 * already, and its macro runtime the root's reader.
	 * @param ctx the hub
	 * @param key the macro's var key
	 * @return the root's form
	 */
	static LispVal programMacroRoot(ClojureLowering ctx, String key) {
		if (ctx.open) {
			expandsAtRunTime(ctx);
		}
		else if (ctx.macroBodyDepth == 0) {
			// a macro body reads the root at macro time, through the macro-time
			// runtime's reader
			ctx.takesMacroRoots = true;
			ctx.macroRootsRead.add(key);
		}
		return ClojureLowerUtil.list(new LispSymbol(MACRO_ROOT_OF),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), macroTable(key)));
	}

	/**
	 * The program expands at run time: it carries the macro runtime, which reads
	 * {@code *ns*}, and the core macros' expanders it may reach.
	 */
	private static void expandsAtRunTime(ClojureLowering ctx) {
		ctx.expandsAtRunTime = true;
		ctx.usedSpecials.add("*ns*");
		ClojureCoreMacros.need(ctx);
	}

	/**
	 * The macros a run-time expansion in the namespace reaches by a spelling the table
	 * lookup alone cannot -- the oracle resolves the head in {@code *ns*}: a bare name of
	 * the namespace's own macro (outside {@code user}, whose table spells the bare name
	 * already), a bare name a refer brought in, and an alias-qualified name -- and the
	 * core macros it resolves otherwise than by their bare names: nil for one a
	 * definition, a refer, an exclusion or a rename hides, the core name for a rename's
	 * spelling and an alias of {@code clojure.core}'s. An alist of data symbol to table
	 * global, core name or nil, nil when there is none (a fully qualified name, every
	 * {@code user} macro and a core macro seen by its name need no entry).
	 * @param ctx the lowering
	 * @param namespace the namespace's name
	 * @return the alist
	 */
	static LispVal macroScope(ClojureLowering ctx, String namespace) {
		// sorted, so the same program spells the same alist on every run
		Map<String, LispVal> spelled = new java.util.TreeMap<>();
		ClojureNsState here = ctx.namespaces.get(namespace);
		for (Map.Entry<String, ClojureLowering.Kind> global : ctx.globals.entrySet()) {
			if (global.getValue() != ClojureLowering.Kind.MACRO) {
				continue;
			}
			String key = global.getKey();
			int slash = key.indexOf('/');
			String ns = key.substring(0, slash);
			String macro = key.substring(slash + 1);
			if (ns.equals(namespace) && !ns.equals("user")) {
				spelled.putIfAbsent(macro, macroTable(key));
			}
			if (here == null) {
				continue;
			}
			for (Map.Entry<String, String> alias : here.aliases.entrySet()) {
				if (alias.getValue().equals(ns) && !alias.getKey().equals(ns)) {
					spelled.putIfAbsent(alias.getKey() + "/" + macro, macroTable(key));
				}
			}
		}
		if (here != null) {
			for (Map.Entry<String, ClojureLowering.VarRef> referred : here.refers.entrySet()) {
				String key = ClojureLowering.varKey(referred.getValue().ns(), referred.getValue().var());
				if (ctx.globals.get(key) == ClojureLowering.Kind.MACRO
						&& !ctx.globals.containsKey(ClojureLowering.varKey(namespace, referred.getKey()))) {
					spelled.putIfAbsent(referred.getKey(), macroTable(key));
				}
			}
			for (String macro : ClojureCoreNames.MACROS) {
				if (hidesCoreMacro(ctx, namespace, here, macro)) {
					spelled.putIfAbsent(macro, LispNil.INSTANCE);
				}
			}
			for (Map.Entry<String, String> renamed : here.coreRenames.entrySet()) {
				if (ClojureCoreNames.isMacro(renamed.getValue())) {
					spelled.putIfAbsent(renamed.getKey(), LispString.literal(renamed.getValue()));
				}
			}
			for (Map.Entry<String, String> alias : here.aliases.entrySet()) {
				if (alias.getValue().equals(ClojureCoreNames.NAMESPACE)
						&& !alias.getKey().equals(ClojureCoreNames.NAMESPACE)) {
					for (String macro : ClojureCoreNames.MACROS) {
						spelled.putIfAbsent(alias.getKey() + "/" + macro, LispString.literal(macro));
					}
				}
			}
		}
		LispVal alist = LispNil.INSTANCE;
		List<Map.Entry<String, LispVal>> entries = new ArrayList<>(spelled.entrySet());
		for (int i = entries.size() - 1; i >= 0; i--) {
			alist = new LispCons(
					new LispCons(ClojureLowerUtil.idSym(entries.get(i).getKey()), entries.get(i).getValue()), alist);
		}
		return alist;
	}

	/**
	 * Whether the namespace's bare name of a core macro names something else: a function
	 * or value it defines or declares, a refer of anything but a macro (a macro has its
	 * own scope entry or table), an exclusion from {@code :refer-clojure} or a rename.
	 */
	private static boolean hidesCoreMacro(ClojureLowering ctx, String namespace, ClojureNsState here, String macro) {
		ClojureLowering.Kind own = ctx.globals.get(ClojureLowering.varKey(namespace, macro));
		if (own != null) {
			return own != ClojureLowering.Kind.MACRO;
		}
		ClojureLowering.VarRef referred = here.refers.get(macro);
		if (referred != null) {
			return ctx.globals.get(ClojureLowering.varKey(referred.ns(), referred.var())) != ClojureLowering.Kind.MACRO;
		}
		return here.referClojureExclude.contains(macro)
				|| here.referClojureOnly != null && !here.referClojureOnly.contains(macro)
				|| here.coreRenames.containsValue(macro);
	}

	/**
	 * {@code (defun C%MACRO-SCOPE (ns) ...)}: every namespace's {@link #macroScope} by
	 * the namespace's name, which the run-time expansion reads from {@code *ns*}. A
	 * session defines it again when a buffer changed it; the macro-time evaluator
	 * replaces it by a call back into the lowering.
	 * @param ctx the lowering
	 * @return the definition
	 */
	static LispVal macroScopeDefinition(ClojureLowering ctx) {
		Set<String> namespaces = new java.util.TreeSet<>(ctx.namespaces.keySet());
		for (Map.Entry<String, ClojureLowering.Kind> global : ctx.globals.entrySet()) {
			if (global.getValue() == ClojureLowering.Kind.MACRO) {
				namespaces.add(global.getKey().substring(0, global.getKey().indexOf('/')));
			}
		}
		LispSymbol ns = new LispSymbol("ns");
		List<LispVal> clauses = new ArrayList<>();
		clauses.add(ClojureLowerUtil.sym("cond"));
		for (String namespace : namespaces) {
			LispVal scope = macroScope(ctx, namespace);
			if (scope != LispNil.INSTANCE) {
				clauses.add(ClojureLowerUtil.list(
						ClojureHierarchyLowering.hfn("STRING=", ns, LispString.literal(namespace)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), scope)));
			}
		}
		clauses.add(ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, ClojureLowering.NIL_CONST));
		return ClojureHierarchyLowering.hdefun(MACRO_SCOPE, List.of(ns), ClojureLowerUtil.list(clauses));
	}

	/**
	 * The macro runtime, spliced once behind the false binding when the program expands
	 * at run time: the program macros' roots ({@link #macroRootRuntime}), the scopes, the
	 * core macros' expanders by name, the macro function of a call's head resolved in
	 * {@code *ns*} and the once/fixpoint expanders. A macro function takes the call, its
	 * environment and the call's arguments, the oracle's calling convention, so a program
	 * macro's root and a core macro's expander answer alike. The expanders answer the
	 * mangled data itself, so {@code =} against a quoted form holds and the Clojure
	 * printer (which demangles {@code c%} symbols) spells the oracle's lowercase. Pure
	 * lowering over the shared primitives, so every backend runs it unchanged.
	 * @param ctx the lowering
	 * @param expanders a whole program's expanders, whose index each table global holds,
	 * or null where the globals hold the expanders themselves (a session, the macro-time
	 * evaluator)
	 * @return the runtime's definitions
	 */
	static List<LispVal> macroRuntime(ClojureLowering ctx, @Nullable List<LispVal> expanders) {
		// the head of a run-time expansion is computed as it runs: any macro's
		List<LispVal> runtime = new ArrayList<>(macroRootRuntime(expanders, id -> true));
		runtime.add(macroScopeDefinition(ctx));
		runtime.add(ClojureCoreMacros.lookupDefinition(CORE_MACRO));
		LispSymbol op = new LispSymbol("op");
		LispSymbol name = new LispSymbol("name");
		LispSymbol table = new LispSymbol("table");
		LispSymbol target = new LispSymbol("target");
		LispSymbol form = new LispSymbol("form");
		LispSymbol next = new LispSymbol("next");
		LispSymbol expansion = new LispSymbol("expansion");
		LispSymbol here = new LispSymbol("here");
		LispSymbol hit = new LispSymbol("hit");
		// (defun C%MACRO-FN (op) ...): the macro function of a call's head, or nil,
		// resolved in *ns* -- its scope first (a bare or alias-qualified spelling the
		// table cannot spell, a core macro the namespace shadows or renames), else the
		// table global a qualified symbol spells, user's qualified spelling (a
		// syntax-quoted user macro) read as the bare one, and a bare one only in user,
		// whose table spells it, else the core macro a bare or clojure.core/ name names
		LispVal isMangled = ClojureHierarchyLowering.hfn("AND",
				ClojureHierarchyLowering.hfn(">=", ClojureHierarchyLowering.hfn("LENGTH", name), new LispInteger(2)),
				ClojureHierarchyLowering.hfn("CHAR=", ClojureHierarchyLowering.hfn("CHAR", name, new LispInteger(0)),
						new LispChar('c')),
				ClojureHierarchyLowering.hfn("CHAR=", ClojureHierarchyLowering.hfn("CHAR", name, new LispInteger(1)),
						new LispChar('%')));
		// c%ns/name: a slash past the prefix's first character (c%/ is the bare /)
		LispVal isQualified = ClojureHierarchyLowering.hfn(
				">", ClojureHierarchyLowering.hfn("OR",
						ClojureHierarchyLowering.hfn("POSITION", new LispChar('/'), name), new LispInteger(0)),
				new LispInteger(2));
		LispVal reachesTable = ClojureHierarchyLowering.hfn("AND", isMangled, ClojureHierarchyLowering.hfn("OR",
				ClojureHierarchyLowering.hfn("STRING=", here, LispString.literal("user")), isQualified));
		String userPrefix = ClojureLowering.PREFIX + "user/";
		LispVal unqualified = ClojureHierarchyLowering.hfn("IF", startsWith(name, userPrefix),
				ClojureHierarchyLowering.hfn("CONCATENATE", ClojureLowerUtil.quoted("string"),
						LispString.literal(ClojureLowering.PREFIX),
						ClojureHierarchyLowering.hfn("SUBSEQ", name, new LispInteger(userPrefix.length()))),
				name);
		LispVal tableOf = ClojureHierarchyLowering.hfn("IF", reachesTable,
				ClojureHierarchyLowering.hfn("INTERN", ClojureHierarchyLowering.hfn("CONCATENATE",
						ClojureLowerUtil.quoted("string"), unqualified, LispString.literal("%macro"))),
				ClojureLowering.NIL_CONST);
		// the core name a bare c%name or a c%clojure.core/name spells
		String corePrefix = ClojureLowering.PREFIX + ClojureCoreNames.PREFIX;
		LispVal coreName = ClojureHierarchyLowering.hfn("IF", startsWith(name, corePrefix),
				ClojureHierarchyLowering.hfn("SUBSEQ", name, new LispInteger(corePrefix.length())),
				ClojureHierarchyLowering.hfn("IF",
						ClojureHierarchyLowering.hfn("AND", isMangled,
								ClojureHierarchyLowering.hfn("NOT", isQualified)),
						ClojureHierarchyLowering.hfn("SUBSEQ", name, new LispInteger(2)), ClojureLowering.NIL_CONST));
		LispVal scoped = ClojureHierarchyLowering.hlet(
				List.of(ClojureLowerUtil.list(target, ClojureHierarchyLowering.hfn("CDR", hit))),
				ClojureHierarchyLowering.hfn("IF", ClojureHierarchyLowering.hfn("STRINGP", target),
						ClojureHierarchyLowering.hfn(CORE_MACRO, target), ClojureHierarchyLowering.hfn("IF", target,
								ClojureHierarchyLowering.hfn(MACRO_ROOT_OF, target), ClojureLowering.NIL_CONST)));
		LispVal unscoped = ClojureHierarchyLowering.hlet(List.of(ClojureLowerUtil.list(table, tableOf)),
				ClojureHierarchyLowering.hfn("OR",
						ClojureHierarchyLowering.hfn("IF", table, ClojureHierarchyLowering.hfn(MACRO_ROOT_OF, table),
								ClojureLowering.NIL_CONST),
						ClojureHierarchyLowering.hlet(List.of(ClojureLowerUtil.list(target, coreName)),
								ClojureHierarchyLowering.hfn("IF", target,
										ClojureHierarchyLowering.hfn(CORE_MACRO, target), ClojureLowering.NIL_CONST))));
		// *ns* holds (:C%NS-OBJECT "name")
		LispVal namespace = ClojureHierarchyLowering.hfn("CAR",
				ClojureHierarchyLowering.hfn("CDR", ClojureCoreSpecials.NS));
		runtime.add(
				ClojureHierarchyLowering
					.hdefun("C%MACRO-FN", List.of(op),
							ClojureHierarchyLowering
								.hfn("IF", ClojureHierarchyLowering.hfn("SYMBOLP", op),
										ClojureHierarchyLowering.hlet(
												List.of(ClojureLowerUtil.list(here, namespace),
														ClojureLowerUtil.list(hit,
																ClojureHierarchyLowering.hfn("ASSOC", op,
																		ClojureHierarchyLowering.hfn(MACRO_SCOPE,
																				here))),
														ClojureLowerUtil.list(name,
																ClojureHierarchyLowering.hfn("SYMBOL-NAME", op))),
												ClojureHierarchyLowering.hfn("IF", hit, scoped, unscoped)),
										ClojureLowering.NIL_CONST)));
		// (defun C%MACROEXPAND-1 (form) ...): one expansion, the macro function applied
		// to the call, the locals in reach as its environment (nil where the program
		// runs, the call's locals while a macro body runs) and the call's arguments,
		// answered as the mangled data itself; a non-macro head, and a head naming a
		// local in reach, answers the form itself, like the oracle's isMacro
		LispSymbol localEnv = new LispSymbol(LOCAL_ENV);
		// a lazy seq, or a cons whose tail is one (list* and cons over a lazy seq), is
		// read
		// through its realized list, like the oracle's ISeq; any other wrapper keeps its
		// own shape
		LispSymbol view = new LispSymbol("C%EXPAND-VIEW");
		LispVal isSeqForm = ClojureHierarchyLowering.hfn("AND", ClojureHierarchyLowering.hfn("CONSP", form),
				ClojureHierarchyLowering.hfn("OR", ClojureHierarchyLowering.hfn("RONTOLISP::%CLOJURE-LAZY-P", form),
						ClojureHierarchyLowering.hfn("NOT",
								ClojureHierarchyLowering.hfn("KEYWORDP", ClojureHierarchyLowering.hfn("CAR", form)))));
		runtime.add(ClojureHierarchyLowering.hdefun(MACROEXPAND_1, List.of(form), ClojureHierarchyLowering.hlet(
				List.of(ClojureLowerUtil.list(view,
						ClojureHierarchyLowering.hfn("IF", isSeqForm,
								ClojureHierarchyLowering.hfn("RONTOLISP::%CLOJURE-SEQ-ALL", form), form))),
				ClojureHierarchyLowering.hlet(
						List.of(ClojureLowerUtil.list(next, ClojureHierarchyLowering.hfn("IF",
								ClojureHierarchyLowering.hfn("AND", ClojureHierarchyLowering.hfn("CONSP", view),
										ClojureHierarchyLowering.hfn("NOT",
												ClojureHierarchyLowering.hfn("RONTOLISP::%CLOJURE-LOCAL-HEAD-P",
														ClojureHierarchyLowering.hfn("CAR", view)))),
								ClojureHierarchyLowering.hfn("C%MACRO-FN", ClojureHierarchyLowering.hfn("CAR", view)),
								ClojureLowering.NIL_CONST))),
						ClojureHierarchyLowering.hfn("IF", next, ClojureHierarchyLowering.hfn("APPLY", next, view,
								localEnv, ClojureHierarchyLowering.hfn("CDR", view)), form)))));
		// (defun C%MACROEXPAND (form) ...): to the fixpoint, where an expansion answers
		// its form itself (a core macro this front end does not expand as data), the
		// mangled data itself
		LispVal walkExpand = ClojureHierarchyLowering.hfnDef("WALK", List.of(form),
				ClojureHierarchyLowering.hlet(
						List.of(ClojureLowerUtil.list(expansion, ClojureHierarchyLowering.hfn(MACROEXPAND_1, form))),
						ClojureHierarchyLowering.hfn("IF", ClojureHierarchyLowering.hfn("EQ", expansion, form), form,
								ClojureHierarchyLowering.hfn("WALK", expansion))));
		runtime.add(ClojureHierarchyLowering.hdefun(MACROEXPAND, List.of(form),
				ClojureHierarchyLowering.hlabels(List.of(walkExpand), ClojureHierarchyLowering.hfn("WALK", form))));
		return runtime;
	}

	/**
	 * The part of the macro runtime a program macro's var root reads: a whole program's
	 * {@code (defun C%MACRO-EXPANDER (id) (case id (0 expander) ...))} and the root
	 * itself, {@code (defun C%MACRO-ROOT-OF (table) ...)} -- the expander a table global
	 * holds (or indexes) over the oracle's {@code (&form &env & args)}, binding
	 * {@code &form} and {@code &env} for its body. Nil for a table no definition set, and
	 * for one whose expander nothing reaches.
	 * @param expanders a whole program's expanders, or null where the globals hold them
	 * @param reached whether the run time reaches the expander at an index: a run-time
	 * expansion reaches any macro, a read of a root its macro's alone
	 * @return the definitions
	 */
	static List<LispVal> macroRootRuntime(@Nullable List<LispVal> expanders, IntPredicate reached) {
		List<LispVal> runtime = new ArrayList<>();
		if (expanders != null) {
			// the only reference to a whole program's expanders, so the shake drops
			// them all with the run-time expansion
			LispSymbol id = new LispSymbol("id");
			List<LispVal> arms = new ArrayList<>();
			arms.add(ClojureLowerUtil.sym("case"));
			arms.add(id);
			for (int i = 0; i < expanders.size(); i++) {
				if (reached.test(i)) {
					arms.add(ClojureLowerUtil.list(new LispInteger(i), expanders.get(i)));
				}
			}
			arms.add(ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, ClojureLowering.NIL_CONST));
			runtime.add(ClojureHierarchyLowering.hdefun(MACRO_EXPANDER, List.of(id), ClojureLowerUtil.list(arms)));
		}
		LispSymbol table = new LispSymbol("table");
		LispSymbol expander = new LispSymbol("expander");
		LispSymbol form = new LispSymbol("form");
		LispSymbol env = new LispSymbol("env");
		LispSymbol args = new LispSymbol("args");
		LispVal cell = ClojureHierarchyLowering.hfn("SYMBOL-VALUE", table);
		LispVal root = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(form, env, ClojureLowering.AMPERSAND_REST, args),
				ClojureHierarchyLowering.hlet(
						List.of(ClojureLowerUtil.list(new LispSymbol(MACRO_FORM), form),
								ClojureLowerUtil.list(new LispSymbol(MACRO_ENV), env)),
						ClojureHierarchyLowering.hfn("FUNCALL", expander, args)));
		// a whole program's index answers its expander or nil; an open table may hold
		// anything a definition stored
		LispVal held = expanders != null ? expander : ClojureHierarchyLowering.hfn("FUNCTIONP", expander);
		runtime
			.add(ClojureHierarchyLowering.hdefun(MACRO_ROOT_OF, List.of(table),
					ClojureHierarchyLowering.hfn("IF", ClojureHierarchyLowering.hfn("BOUNDP", table),
							ClojureHierarchyLowering.hlet(
									List.of(ClojureLowerUtil.list(expander,
											expanders != null ? ClojureHierarchyLowering.hfn(MACRO_EXPANDER, cell)
													: cell)),
									ClojureHierarchyLowering.hfn("IF", held, root, ClojureLowering.NIL_CONST)),
							ClojureLowering.NIL_CONST)));
		return runtime;
	}

	/** Whether the string {@code name} starts with {@code prefix}, as a form. */
	private static LispVal startsWith(LispSymbol name, String prefix) {
		return ClojureHierarchyLowering.hfn("AND",
				ClojureHierarchyLowering.hfn(">=", ClojureHierarchyLowering.hfn("LENGTH", name),
						new LispInteger(prefix.length())),
				ClojureHierarchyLowering.hfn("STRING=", ClojureHierarchyLowering.hfn("SUBSEQ", name, new LispInteger(0),
						new LispInteger(prefix.length())), LispString.literal(prefix)));
	}

}
