package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.RuntimeNameProducers;
import am.ik.rontolisp.macro.BuiltinKeywords;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The calls of {@code rontolisp:plist-hash-table} and {@code rontolisp:alist-hash-table}
 * that write the test of their table, each sent to a function that makes tables of that
 * test alone.
 *
 * <p>
 * The two functions hand their tail to {@code #'make-hash-table}, which is a test
 * computed at run time: a program calling one holds {@code %make-hash-table-by-test}, and
 * with it the run time of every test there is ({@code .kb/hash-tables.md}). Nearly every
 * call writes its test, or none. A function of one test writes it at its own
 * {@code make-hash-table}, so the program holds the tables its calls ask for.
 *
 * <p>
 * The calls of a program go together or not at all. Where something else of it can call
 * one of the two functions or make a table of a computed test -- a call whose tail is
 * computed, {@code #'plist-hash-table}, a name made of a string --, the helper stays, and
 * the functions of one test would only join it.
 */
final class LiteralTestTables {

	private static final List<String> MAKERS = List.of(LispNames.PLIST_HASH_TABLE, LispNames.ALIST_HASH_TABLE);

	private static final List<Integer> TESTS = List.of(LispHashTable.TEST_EQ, LispHashTable.TEST_EQL,
			LispHashTable.TEST_EQUAL, LispHashTable.TEST_EQUALP);

	private LiteralTestTables() {
	}

	/**
	 * A program whose calls were sent.
	 *
	 * @param program the top-level forms
	 * @param resolved the same forms, package-resolved
	 * @param census the census of {@code resolved}
	 */
	record Sent(List<LispVal> program, List<LispVal> resolved, SymbolCensus census) {
	}

	/**
	 * Sends the calls of a program.
	 * @param program the top-level forms
	 * @param resolved the same forms, package-resolved
	 * @param census the census of {@code resolved}
	 * @return the program with its calls sent, or null where they stay
	 */
	static @Nullable Sent send(List<LispVal> program, List<LispVal> resolved, SymbolCensus census) {
		boolean shaped = ShapedTestTables.any(resolved);
		if (shaped) {
			ShapedTestTables.Applied applied = ShapedTestTables.send(program, resolved, census);
			if (applied == null) {
				return null;
			}
			program = applied.program();
			resolved = applied.resolved();
			census = applied.census();
		}
		if (!census.holdsAny(name -> makerNamed(name) != null)) {
			return shaped ? new Sent(program, resolved, census) : null;
		}
		BitSet places = census.placesHolding(MAKERS.toArray(String[]::new));
		if (places.isEmpty()) {
			return shaped ? new Sent(program, resolved, census) : null;
		}
		if (census.anyHolding(form -> LispMacroExpander.mayMakeHashTableWithComputedTest(List.of(form)),
				LispNames.MAKE_HASH_TABLE)) {
			return null;
		}
		// The tests are read off the resolved forms, where they are spelled as the
		// standard spells them; the calls of the others are the same ones in the same
		// order.
		List<String> functions = new ArrayList<>();
		List<LispVal> resolvedOut = new ArrayList<>(resolved);
		List<LispVal> programOut = new ArrayList<>(program);
		Calls asked = new Calls(functions, true);
		Calls told = new Calls(functions, false);
		for (int i = places.nextSetBit(0); i >= 0; i = places.nextSetBit(i + 1)) {
			resolvedOut.set(i, CallSiteWalk.walk(resolved.get(i), asked));
			programOut.set(i, CallSiteWalk.walk(program.get(i), told));
		}
		if (functions.isEmpty() || told.calls != functions.size()) {
			return null;
		}
		SymbolCensus left = SymbolCensus.of(resolvedOut);
		if (left.holdsAny(name -> makerNamed(name) != null) || mayBeNamedAtRunTime(left)
				|| !StructureFunctions.names(programOut, left, LiteralTestTables::makerNamed).isEmpty()) {
			return null;
		}
		return new Sent(programOut, resolvedOut, left);
	}

	/**
	 * The code of the test a literal {@code make-hash-table} initarg tail writes, -1
	 * where a value is computed or the operator refuses them.
	 * @param arguments the initargs as a proper list
	 * @return the test code, or -1
	 */
	static int literalTailTest(LispVal arguments) {
		return Calls.literalTest(arguments);
	}

	/**
	 * The functions of one test made of one that takes its test.
	 * @param maker the function's name
	 * @param source its source
	 * @return the sources, by the functions' names
	 */
	static Map<String, String> sources(String maker, String source) {
		String name = PackageRegistry.qualify(LispNames.RONTOLISP_PKG, maker).toLowerCase(Locale.ROOT);
		String tail = " &rest hash-table-initargs)";
		String make = "(apply #'make-hash-table hash-table-initargs)";
		if (!source.contains(name) || !source.contains(tail) || !source.contains(make)) {
			throw new IllegalStateException(name + " lost what its functions of one test change");
		}
		Map<String, String> sources = new LinkedHashMap<>();
		for (int test : TESTS) {
			String function = functionOf(maker, test);
			sources.put(function,
					source
						.replace(name,
								PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, function)
									.toLowerCase(Locale.ROOT))
						.replace(tail, ")")
						.replace(make, "(make-hash-table :test '"
								+ LispHashTable.testNameFor(test).toLowerCase(Locale.ROOT) + ")"));
		}
		return sources;
	}

	private static String functionOf(String maker, int test) {
		return "%" + maker + "-" + LispHashTable.testNameFor(test);
	}

	/** Which of {@link #MAKERS} a symbol's name spells, or null. */
	private static @Nullable String makerNamed(String spelled) {
		PackageRegistry.QualifiedName name = PackageRegistry.splitQualified(spelled);
		return name != null && LispNames.RONTOLISP_PKG.equals(name.pkg()) && MAKERS.contains(name.member())
				? name.member() : null;
	}

	/**
	 * Whether a name the program makes as it runs can be one of {@link #MAKERS}: as far
	 * as the pruner takes a string for a name ({@link LibraryDefunPruner}).
	 */
	private static boolean mayBeNamedAtRunTime(SymbolCensus census) {
		Set<String> built = new HashSet<>();
		boolean ofAnyString = RuntimeNameProducers.anySymbolBuilderOfUnseenName(census, built)
				|| RuntimeNameProducers.anyNameResolvable(census::holds) || FormatRenderer.mayCallByName(census.forms())
				|| census.holds(BoundaryType.S_EXPR.designator());
		return built.stream().anyMatch(LiteralTestTables::spellsMaker) || ofAnyString
				&& (census.holdsAny(name -> MAKERS.contains(LispSymbol.memberName(name))) || census.forms()
					.stream()
					.anyMatch(form -> LispTrees.anyDatumNode(form,
							node -> node instanceof LispString text && spellsMaker(text.value()))));
	}

	private static boolean spellsMaker(String text) {
		String upper = text.toUpperCase(Locale.ROOT);
		return MAKERS.stream().anyMatch(upper::contains);
	}

	/** Sends each call of one of {@link #MAKERS}. */
	private static final class Calls implements CallSiteWalk.Rewriter {

		/** The function each call goes to, in the order the walk meets them. */
		private final List<String> functions;

		/** Whether this walk says so, or is told. */
		private final boolean decides;

		private int calls;

		private Calls(List<String> functions, boolean decides) {
			this.functions = functions;
			this.decides = decides;
		}

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			String maker = makerNamed(head.name());
			if (maker == null || !(form.cdr() instanceof LispCons arguments)) {
				return null;
			}
			if (this.decides) {
				int test = literalTest(arguments.cdr());
				if (test < 0) {
					return null;
				}
				this.functions.add(PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, functionOf(maker, test)));
			}
			else if (this.calls >= this.functions.size()) {
				return null;
			}
			LispSymbol function = new LispSymbol(this.functions.get(this.calls++));
			LispVal items = CallSiteWalk.walk(arguments.car(), this);
			return SourceProvenance.inherit(form, new LispCons(function, new LispCons(items, LispNil.INSTANCE)));
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

		/**
		 * The code of the test a {@code make-hash-table} of these arguments writes, -1
		 * where an argument is computed or the operator refuses them.
		 */
		private static int literalTest(LispVal arguments) {
			LispCons make = new LispCons(new LispSymbol(LispNames.MAKE_HASH_TABLE), arguments);
			List<LispVal> parts = make.toList();
			boolean literal = BuiltinKeywords.problem(LispNames.MAKE_HASH_TABLE, parts, 1) == null
					&& !LispMacroExpander.mayMakeHashTableWithComputedTest(List.of(make));
			for (int i = 2; literal && i < parts.size(); i += 2) {
				literal = isConstant(parts.get(i));
			}
			return literal ? LispMacroExpander.hashTableTestCode(make) : -1;
		}

		private static boolean isConstant(LispVal form) {
			return switch (form) {
				case LispSymbol symbol -> symbol.isKeyword();
				case LispCons cons -> cons.car() instanceof LispSymbol head
						&& (LispNames.isQuote(head.name()) || LispNames.FUNCTION.equals(head.name()));
				default -> true;
			};
		}

	}

}
