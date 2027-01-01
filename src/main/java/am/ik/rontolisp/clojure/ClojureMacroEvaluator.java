package am.ik.rontolisp.clojure;

import java.util.List;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * Evaluates one lowered core form in a macro-time environment: the false value, the
 * spliced {@code clojure.lisp} library, the per-program runtimes and the core builtins,
 * plus the program's top-level definitions lowered so far. A Clojure macro is a lowered
 * lambda over encoded argument values, so expanding a call site means evaluating one such
 * application; the implementation lives in {@code eval} (which owns the evaluator) and is
 * supplied by whoever drives the lowering -- a file read, a session buffer -- so this
 * package keeps seeing only the AST types and {@code reader}.
 */
public interface ClojureMacroEvaluator {

	/**
	 * Evaluates one core form in the macro-time environment, after every definition
	 * handed over so far.
	 * @param form the lowered form
	 * @return the value
	 */
	LispVal evaluate(LispVal form);

	/**
	 * Hands over one lowered top-level definition (a {@code defun}, a {@code declaim}, a
	 * method or protocol table store): it evaluates, in order, before the next
	 * {@link #evaluate}. One that fails to evaluate is dropped, so a definition only the
	 * run time can make never fails a compile no expansion of which reads it.
	 * @param form the lowered definition
	 */
	default void define(LispVal form) {
	}

	/**
	 * Hands over a lowered store pointing a cell of a var at another function (a
	 * redefinition's, where the calls name one cell whatever defines it): it evaluates in
	 * order like {@link #define}, and what was handed over ahead of it still reads what
	 * it replaces.
	 * @param cell the cell
	 * @param function whether it is the function cell, rather than the value cell
	 * @param form the store
	 */
	default void repoint(LispSymbol cell, boolean function, LispVal form) {
		define(form);
	}

	/**
	 * Hands over a var's root whose value form runs only when an expansion reads the var:
	 * a top-level {@code def} builds its value for the program, so a value no expansion
	 * reads -- a server started at load time -- is never built here.
	 * @param var the var's global
	 * @param value the lowered value form
	 * @param special whether the var is dynamic (proclaimed special)
	 * @param once whether a var already bound keeps its root ({@code defonce})
	 */
	default void defineLazy(LispSymbol var, LispVal value, boolean special, boolean once) {
	}

	/**
	 * Hands over who lowers what {@code eval} and {@code resolve} of a computed symbol
	 * run in this environment: the lowering driving the evaluator, which hands itself
	 * over when it starts (each pass of a program, a session once). The run-time library
	 * refuses both; this environment answers them through the lowering instead.
	 * @param lowering the lowering
	 */
	default void lowerThrough(Lowering lowering) {
	}

	/**
	 * Whether an evaluation is under way: the lowering then runs under a macro body, an
	 * {@code eval}'d form or a reader function, which may catch what the lowering throws.
	 * @return {@code true} inside {@link #evaluate}
	 */
	default boolean evaluating() {
		return false;
	}

	/**
	 * The metadata maps of macro-time values, in order, or null when this evaluator
	 * cannot answer: one {@code meta} of each quoted value. Decoding a macro expansion
	 * back to a datum consults it, so a collection carrying metadata at macro time (an
	 * argument's reader layer, a {@code with-meta}) decodes with it as reader metadata. A
	 * value with none contributes nil.
	 * @param values the values, as quoted data answers them
	 * @return the metadata maps in order, or null
	 */
	default @Nullable List<LispVal> metasOf(List<LispVal> values) {
		return null;
	}

	/**
	 * The lowering's half of the macro-time {@code eval}, {@code resolve}, macro scopes,
	 * {@code alter-var-root} and {@code intern}: each takes a value as the run-time
	 * library holds it, and all but the last answer what to evaluate or what is known.
	 */
	interface Lowering {

		/**
		 * The form {@code (eval value)} evaluates: the value as a datum, lowered in the
		 * current namespace with no local of the form being lowered in reach.
		 * @param value the form, as a quoted datum answers it
		 * @return the lowered form
		 */
		LispVal evalForm(LispVal value);

		/**
		 * The form {@code (resolve value)} evaluates: what {@code resolve} of the symbol
		 * quoted lowers to.
		 * @param value the symbol, as a quoted datum answers it
		 * @return the lowered form
		 */
		LispVal resolveForm(LispVal value);

		/**
		 * The form {@code (ns-resolve ns sym)} evaluates where both are computed: what
		 * {@code resolve} of the symbol lowers to in the namespace (a namespace object or
		 * a symbol naming one), the oracle's {@code No namespace: n found} for one that
		 * does not exist.
		 * @param pair the list of the namespace and the symbol, as the run-time library
		 * holds them
		 * @return the lowered form
		 */
		LispVal nsResolveForm(LispVal pair);

		/**
		 * The form the macro scope of a namespace evaluates to
		 * ({@code ClojureMacroLowering.macroScope}): the scope as the lowering knows it
		 * now, so a macro body's {@code macroexpand} resolves its head in {@code *ns*}
		 * over the macros, aliases and refers made so far.
		 * @param namespace the namespace's name, a string
		 * @return the quoted scope
		 */
		LispVal macroScopeForm(LispVal namespace);

		/**
		 * What the answer of a namespace mapping verb ({@code ns-map}, {@code ns-aliases}
		 * ...) over a computed namespace is made of, the namespace's name ahead: two
		 * calls answering one string answer one mapping, so this environment keeps the
		 * mapping it built under the string.
		 * @param namespace the namespace, as the run-time library holds it (a namespace
		 * object or a symbol naming one)
		 * @return the namespace's name, a NUL and the state
		 */
		String nsMappingState(LispVal namespace);

		/**
		 * What the parts of that answer are made of, in the order they merge, a later
		 * part's entry over an earlier one's: a string for a part every namespace
		 * answering it holds alike (the referred core vars, the imports), which this
		 * environment builds once and keeps under the string, and null for a part that is
		 * the namespace's own.
		 * @param verb the verb's name
		 * @param namespace the namespace, as the run-time library holds it
		 * @return each part's state, or null
		 */
		List<@Nullable String> nsMappingParts(String verb, LispVal namespace);

		/**
		 * The form one part of a namespace mapping verb's answer over a computed
		 * namespace evaluates: its entries as the lowering knows them now, the oracle's
		 * {@code No namespace: n found} for a namespace that does not exist.
		 * @param verb the verb's name
		 * @param namespace the namespace, as the run-time library holds it
		 * @param part the part's index among {@link #nsMappingParts}
		 * @return the lowered form
		 */
		LispVal nsMappingForm(String verb, LispVal namespace, int part);

		/**
		 * The namespaces that exist now, what {@code all-ns}, {@code find-ns} and
		 * {@code the-ns} answer from in this environment: a function of a namespace
		 * loaded earlier holds the names of its own call site only.
		 * @return the names
		 */
		List<String> namespaceNames();

		/**
		 * The form this environment evaluates before a verb stores the root of a var it
		 * computed ({@code ClojureRoots.settableForm}): nil where the sites of the vars
		 * recorded their setters.
		 * @param key the var's qualified name, a string
		 * @return the form
		 */
		LispVal settableForm(LispVal key);

		/**
		 * Hears of a var this environment's {@code intern} found or made -- a macro
		 * body's inline cache, made while the call site expands: a name below that
		 * resolves to no definition of the program resolves to it.
		 * @param var the var, as the run-time library holds it
		 */
		void interned(LispVal var);

	}

}
