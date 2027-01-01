package am.ik.rontolisp.clojure;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * The roots of vars in a lowering that replaces one where the calls lowered so far read
 * it ({@link ClojureLowering#repointsRoots}): a function's in the function cell its calls
 * name, any other var's in its value cell. An {@code alter-var-root}, a
 * {@code with-redefs} or a run-time {@code intern} of a function is then the store a
 * redefinition is, so nothing about it has to be known where the function is defined: no
 * pre-scan makes a function redefinable, no pass lowers the program again, and a library
 * function altered through a computed var still lowers its body where a form first names
 * it ({@link ClojureLateBodies}).
 *
 * <p>
 * A root that is no function -- {@code (alter-var-root #'f (constantly {:a 1}))} --
 * stands in the cell as a function calling it like the oracle's {@code IFn}: a call needs
 * no test, and a value position asks the cell's function for the root it stands for
 * ({@link #rootOf}).
 *
 * <p>
 * The evaluator defines the three functions the forms here call, beside the run-time
 * library ({@code eval/ClojureRootCells}).
 */
public final class ClojureRoots {

	/** {@code (f)}: the root a function cell's function stands for, itself for most. */
	public static final String FUNCTION_ROOT = "RONTOLISP::%CLOJURE-FUNCTION-ROOT";

	/**
	 * {@code (cell root)}: the root of a var that is not dynamic stored where its calls
	 * and its reads find it, which it answers.
	 */
	public static final String STORE_ROOT = "RONTOLISP::%CLOJURE-STORE-ROOT";

	/**
	 * {@code (cell)}: the function a {@code def} over a {@code defn} leaves in the
	 * function cell, calling what the value cell holds.
	 */
	public static final String CALLING_VALUE = "RONTOLISP::%CLOJURE-CALLING-VALUE";

	/**
	 * The lowering verb a running program asks the store of a computed var's root
	 * through, its key the argument ({@link #settableForm}): none of the oracle's.
	 */
	public static final String SETTABLE_VERB = "%settable";

	/** The head of the datum {@link #SETTABLE_VERB} lowers, matched by identity. */
	static final LispSymbol SETTABLE = new LispSymbol(SETTABLE_VERB);

	private ClojureRoots() {
	}

	/**
	 * Whether the name is one of the functions the evaluator defines for the forms here.
	 * @param symbolName the symbol name, in its canonical spelling
	 * @return whether it is
	 */
	public static boolean isRootFunction(String symbolName) {
		return symbolName.equals(FUNCTION_ROOT) || symbolName.equals(STORE_ROOT) || symbolName.equals(CALLING_VALUE);
	}

	/**
	 * A function's root in a value position: its cell's function, or what that stands for
	 * where a store may have put a root there.
	 * @param ctx the hub
	 * @param cell the function cell the var's calls name
	 * @return the read
	 */
	static LispVal rootOf(ClojureLowering ctx, LispSymbol cell) {
		LispVal function = ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), cell);
		return ctx.repointsRoots() ? ClojureLowerUtil.list(new LispSymbol(FUNCTION_ROOT), function) : function;
	}

	/**
	 * A var's root where the form cannot tell which definition of it ran last: the
	 * function's where one is defined, whatever defined it, else the value cell's, else
	 * the unbound root.
	 * @param ctx the hub, whose lowering {@link ClojureLowering#repointsRoots}
	 * @param key the var key
	 * @return the read
	 */
	static LispVal current(ClojureLowering ctx, String key) {
		LispSymbol cell = ClojureLowering.varSym(key);
		LispVal value = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("boundp"), quoted(cell)), valueOf(cell),
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-UNBOUND"), LispString.literal(key)));
		return ctx.dynamicVars.contains(key) ? value : ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("fboundp"), quoted(cell)), rootOf(ctx, cell), value);
	}

	/** A value cell by its name, whose {@code setf} place a redefinition's store is. */
	static LispVal valueOf(LispSymbol cell) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("symbol-value"), quoted(cell));
	}

	/**
	 * Whether a store replaces the var's root: a {@code def}'s or a {@code declare}d
	 * var's, and a function's a {@code defn} or a {@code defprotocol} defined -- not a
	 * macro's, a multimethod's, a record constructor's, a test's or a host import's,
	 * whose root the lowering keeps its own.
	 * @param ctx the hub
	 * @param key the var key
	 * @return whether it does
	 */
	static boolean settable(ClojureLowering ctx, String key) {
		ClojureLowering.Kind kind = ctx.globals.get(key);
		return kind == ClojureLowering.Kind.FUNCTION ? ctx.settableFunctions.contains(key)
				: kind != null && kind != ClojureLowering.Kind.MACRO;
	}

	/**
	 * The store of a settable var's root. A dynamic var's goes to its value cell, or to
	 * the binding in effect, like any other store of it.
	 * @param ctx the hub, whose lowering {@link ClojureLowering#repointsRoots}
	 * @param key the var key
	 * @param root the lowered root
	 * @return the store, answering the root
	 */
	static LispVal store(ClojureLowering ctx, String key, LispVal root) {
		LispSymbol cell = ClojureLowering.varSym(key);
		return ctx.dynamicVars.contains(key) ? ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), cell, root)
				: ClojureLowerUtil.list(new LispSymbol(STORE_ROOT), quoted(cell), root);
	}

	/** The one-argument function {@link #store} is the body of. */
	static LispVal setter(ClojureLowering ctx, String key) {
		LispSymbol root = ctx.freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(root),
				store(ctx, key, root));
	}

	/**
	 * A {@code with-redefs} set or restore of a settable var's root: {@link #store}, or
	 * the validating and notifying store over it where the var has watches or a
	 * validator.
	 * @param ctx the hub, whose lowering {@link ClojureLowering#repointsRoots}
	 * @param key the var key
	 * @param root the lowered root, a temporary
	 * @return the store
	 */
	static LispVal guardedStore(ClojureLowering ctx, String key, LispSymbol root) {
		LispVal getter = ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(),
				ClojureVarLowering.rootOfKey(ctx, key));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(ClojureStateLowering.VAR_GUARDED_P, LispString.literal(key)), ClojureLowerUtil
					.list(ClojureStateLowering.VAR_STORE, getter, setter(ctx, key), root, LispString.literal(key)),
				store(ctx, key, root));
	}

	/**
	 * The function a {@code def} leaves in the cells the calls of an earlier {@code defn}
	 * name: it calls what the value cell holds.
	 * @param key the var key
	 * @return the lowered function
	 */
	static LispVal callingValue(String key) {
		return ClojureLowerUtil.list(new LispSymbol(CALLING_VALUE), quoted(ClojureLowering.varSym(key)));
	}

	/**
	 * What a running program, or a macro body, evaluates before a verb stores the root of
	 * a var it computed: the var, its setter recorded for the verb -- or none, for a root
	 * no store replaces, where an earlier definition of the name recorded one. Nil for a
	 * name the program defines no var of, whose maker recorded its own (a run-time
	 * {@code intern}).
	 * @param ctx the hub
	 * @param key the var key
	 * @return the form
	 */
	static LispVal settableForm(ClojureLowering ctx, String key) {
		if (!ctx.repointsRoots() || !ctx.globals.containsKey(key)) {
			return ClojureLowering.NIL_CONST;
		}
		if (!settable(ctx, key)) {
			return ClojureLowerUtil.list(new LispSymbol("REMHASH"),
					ClojureLowerUtil.list(new LispSymbol("GETHASH"), LispString.literal(key),
							new LispSymbol("RONTOLISP::%CLOJURE-VAR-TABLE")),
					new LispSymbol("RONTOLISP::%CLOJURE-VAR-SETTERS"));
		}
		if (ctx.late != null) {
			// the store may not come before the definition it replaces
			ctx.late.named(key);
		}
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-VAR-SETTER"),
				ClojureVarLowering.internedVarOf(ctx, key), setter(ctx, key));
	}

	/**
	 * Whether datums are the one {@link #SETTABLE_VERB} lowers, which defines nothing.
	 */
	static boolean asks(List<LispVal> datums) {
		return datums.size() == 1 && datums.get(0) instanceof LispCons datum && datum.car() == SETTABLE;
	}

	private static LispVal quoted(LispSymbol cell) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), cell);
	}

}
