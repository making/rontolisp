package am.ik.rontolisp.eval;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.clojure.ClojureRoots;
import org.jspecify.annotations.Nullable;

/**
 * The evaluator's half of {@link ClojureRoots}: the functions a Clojure lowering calls
 * where it replaces roots in the cells its calls read, and the run-time library's verbs
 * storing the root of a var handed to them, which ask the lowering for the var's setter
 * first.
 *
 * <p>
 * The verbs ask ahead of the var's monitor: the lowering runs one call at a time and may
 * run the program's forms meanwhile, which may take a monitor themselves.
 */
final class ClojureRootCells {

	private static final LispSymbol CALL = new LispSymbol("RONTOLISP::%CLOJURE-CALL");

	private static final LispSymbol SEQ = new LispSymbol("RONTOLISP::%CLOJURE-SEQ");

	private static final LispSymbol SYMBOL_P = new LispSymbol("RONTOLISP::%CLOJURE-REAL-SYMBOL-P");

	private static final LispSymbol SYMBOL_NAME = new LispSymbol("RONTOLISP::%CLOJURE-SYMBOL-FULL-NAME");

	private static final LispSymbol AREF = new LispSymbol(LispNames.AREF);

	private static final String ALTER_VAR_ROOT = "RONTOLISP::%CLOJURE-ALTER-VAR-ROOT";

	private static final String WITH_REDEFS_FN = "RONTOLISP::%CLOJURE-WITH-REDEFS-FN";

	private static final String INTERN_BARE = "RONTOLISP::%CLOJURE-INTERN-BARE";

	private static final String VAR_TAG = ":C%VAR";

	private final LispEvaluator evaluator;

	private final Environment globals;

	private final Consumer<LispString> asks;

	private final Writes writes;

	private ClojureRootCells(LispEvaluator evaluator, Consumer<LispString> asks, Writes writes) {
		this.evaluator = evaluator;
		this.globals = evaluator.globalEnvironment();
		this.asks = asks;
		this.writes = writes;
	}

	/** Hears of the cells the stores of roots are about to write. */
	@FunctionalInterface
	interface Writes {

		/**
		 * A bound cell about to be written.
		 * @param cell the cell's name
		 * @param function whether it is the function cell, rather than the value cell
		 */
		void writing(String cell, boolean function);

	}

	/**
	 * Defines the functions, over an evaluator holding the run-time library.
	 * @param evaluator the evaluator
	 * @param asks evaluates what the lowering answers for the key of a var whose root is
	 * about to be stored ({@link ClojureRoots#SETTABLE_VERB})
	 * @param writes hears of each cell before a store writes it
	 */
	static void install(LispEvaluator evaluator, Consumer<LispString> asks, Writes writes) {
		ClojureRootCells cells = new ClojureRootCells(evaluator, asks, writes);
		cells.define(ClojureRoots.FUNCTION_ROOT, args -> rootOf(args.get(0)));
		cells.define(ClojureRoots.STORE_ROOT, args -> cells.store(((LispSymbol) args.get(0)).name(), args.get(1)));
		cells.define(ClojureRoots.CALLING_VALUE, args -> cells.callingValue(((LispSymbol) args.get(0)).name()));
		cells.asking(ALTER_VAR_ROOT, args -> cells.ask(args.get(0)));
		cells.asking(WITH_REDEFS_FN, args -> {
			for (LispVal rest = cells.call(SEQ, args.get(0)); rest instanceof LispCons entry; rest = entry.cdr()) {
				cells.ask(cells.call(AREF, entry.car(), new LispInteger(0)));
			}
		});
		cells.asking(INTERN_BARE, args -> {
			if (!(args.get(3) instanceof LispNil) && !(cells.call(SYMBOL_P, args.get(0)) instanceof LispNil)
					&& !(cells.call(SYMBOL_P, args.get(1)) instanceof LispNil)
					&& cells.call(SYMBOL_NAME, args.get(0)) instanceof LispString ns
					&& cells.call(SYMBOL_NAME, args.get(1)) instanceof LispString name) {
				asks.accept(LispString.literal(ns.value() + "/" + name.value()));
			}
		});
	}

	private void define(String name, Function<List<LispVal>, LispVal> body) {
		this.globals.defineFunction(name, new LispFunction(name, body));
	}

	/** The library's verb behind the question its arguments ask of the lowering. */
	private void asking(String verb, Consumer<List<LispVal>> question) {
		LispVal library = this.globals.lookupFunction(verb);
		define(verb, args -> {
			question.accept(args);
			return this.evaluator.applyGlobal(library, args);
		});
	}

	private void ask(LispVal var) {
		if (var instanceof LispCons cons && cons.car() instanceof LispSymbol tag && tag.name().equals(VAR_TAG)
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispString key) {
			this.asks.accept(key);
		}
	}

	private LispVal call(LispSymbol function, LispVal... args) {
		return this.evaluator.applyGlobal(function, List.of(args));
	}

	/**
	 * A function in a function cell standing for a root that is none: it calls the root
	 * like the oracle's {@code IFn}.
	 *
	 * @param call calls a value over an argument list
	 * @param root answers the root
	 */
	private record Standing(Function<List<LispVal>, LispVal> call,
			Supplier<LispVal> root) implements Function<List<LispVal>, LispVal> {

		@Override
		public LispVal apply(List<LispVal> args) {
			return this.call.apply(List.of(this.root.get(), listOf(args)));
		}

	}

	private LispVal standing(String name, Supplier<LispVal> root) {
		return new LispFunction(name, new Standing(args -> this.evaluator.applyGlobal(CALL, args), root));
	}

	/** The root the function of a function cell stands for. */
	private static LispVal rootOf(LispVal function) {
		return function instanceof LispFunction cell && cell.body() instanceof Standing standing ? standing.root().get()
				: function;
	}

	/**
	 * The function calling what a value cell holds: the one a {@code def} leaves where
	 * the calls of the {@code defn} above it read, and the value cell's own from there
	 * on.
	 */
	private LispVal callingValue(String cell) {
		return standing(cell, new ValueCell(this.globals, cell));
	}

	/**
	 * What a value cell holds.
	 *
	 * @param globals the global environment
	 * @param name the cell
	 */
	private record ValueCell(Environment globals, String name) implements Supplier<LispVal> {

		@Override
		public LispVal get() {
			return this.globals.lookup(this.name);
		}

	}

	/**
	 * Stores a var's root where its calls and its reads find it: the value cell where one
	 * is bound -- a {@code def}'s, or one the reads lowered under an earlier {@code def}
	 * of the name still name -- and the function cell where the var is, or was, a
	 * function called by name, unless that calls the value cell.
	 */
	private LispVal store(String cell, LispVal root) {
		@Nullable LispVal function = this.globals.lookupFunctionOrNull(cell);
		boolean valued = this.globals.hasBinding(cell);
		if (valued) {
			this.writes.writing(cell, false);
		}
		if (valued || function == null) {
			this.globals.define(cell, root);
		}
		if (function != null && !(function instanceof LispFunction calling
				&& calling.body() instanceof Standing(var ignored, ValueCell value) && value.name().equals(cell))) {
			this.writes.writing(cell, true);
			this.globals.defineFunction(cell,
					root instanceof LispFunction || root instanceof LispLambda ? root : standing(cell, () -> root));
		}
		return root;
	}

	private static LispVal listOf(List<LispVal> items) {
		LispVal list = LispNil.INSTANCE;
		for (int i = items.size() - 1; i >= 0; i--) {
			list = new LispCons(items.get(i), list);
		}
		return list;
	}

}
