package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.stream.Stream;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.UnmergedPath;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The merge of a file operator's path with {@code *default-pathname-defaults*} (CLHS
 * 19.2.3), and which programs make it.
 *
 * <p>
 * The variable starts as the empty pathname, with which a path merges into itself. So
 * only a program that can give it another value ({@link #rebinds}) holds the merge: the
 * prelude's file operators in the form that makes it, and {@code %defaulted-path}, at
 * whose presence the backends hand it the path of an {@code open}, a {@code load} and a
 * {@code file-write-date}. Every other program keeps its bytes. The interpreter merges
 * always.
 *
 * <p>
 * The other languages have no such variable, and call a file operator in the binding of
 * {@link UnmergedPath}. {@link #settle} takes that, and a library's own
 * {@code %defaulted-path}, out of a program that holds no merge.
 */
public final class PathnameDefaults {

	private static final String VARIABLE = LispNames.DEFAULT_PATHNAME_DEFAULTS_VAR;

	/** The uiop exports that bind the variable where no form of the program says so. */
	private static final List<String> BINDERS = List.of(LispNames.WITH_PATHNAME_DEFAULTS,
			LispNames.WITH_ENOUGH_PATHNAME, LispNames.CALL_WITH_ENOUGH_PATHNAME, LispNames.WITH_CURRENT_DIRECTORY,
			LispNames.CALL_WITH_CURRENT_DIRECTORY);

	private PathnameDefaults() {
	}

	/**
	 * The unqualified names one of which stands in every form {@link #rebinds} says yes
	 * to.
	 * @return the names
	 */
	public static String[] names() {
		return Stream.concat(Stream.of(VARIABLE), BINDERS.stream()).toArray(String[]::new);
	}

	/**
	 * Whether some form can give the variable a value: a binding of it, an assignment,
	 * one of uiop's operators that bind it, or quoted data holding its name. A library's
	 * binding of it to the empty pathname is none, nor is a quotation by itself: a
	 * program that evaluates text it reads holds one of every standard variable
	 * ({@link EvalReferences}), and does not merge where only such a text binds this one.
	 * @param forms top-level forms, each of which answers by itself
	 * @param resolved whether the forms' packages are resolved; else an unqualified name
	 * may be uiop's
	 * @return whether one can
	 */
	public static boolean rebinds(List<LispVal> forms, boolean resolved) {
		List<LispVal> own = forms.stream()
			.filter(form -> !(form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.isQuote(head)))
			.map(PathnameDefaults::withoutMerge)
			.toList();
		return SpecialVarCollector.givesValue(own, VARIABLE) || SpecialVarCollector.quotes(own, VARIABLE)
				|| own.stream().anyMatch(form -> LispTrees.anyCons(form, cell -> isBinder(cell.car(), resolved)));
	}

	private static boolean isBinder(LispVal name, boolean resolved) {
		if (!(name instanceof LispSymbol symbol)) {
			return false;
		}
		PackageRegistry.QualifiedName parts = symbol.qualifiedName();
		return parts == null ? !resolved && BINDERS.contains(symbol.name())
				: BINDERS.stream().anyMatch(binder -> UiopExports.denotes(parts.pkg(), parts.member(), binder));
	}

	/**
	 * A program without its libraries' bindings of the variable and their merges, where
	 * nothing gives the variable a value.
	 * @param program the top-level forms
	 * @param census the census of the program, or of its resolution
	 * @param resolved whether the census is the resolution's
	 * @return the forms, or {@code program} itself where nothing changes
	 */
	public static List<LispVal> settle(List<LispVal> program, SymbolCensus census, boolean resolved) {
		BitSet places = census.placesHolding(VARIABLE, LispNames.DEFAULTED_PATH_INTERNAL);
		if (places.isEmpty() || rebinds(census.formsHolding(0, names()), resolved)) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(program);
		boolean changed = false;
		for (int i = places.nextSetBit(0); i >= 0; i = places.nextSetBit(i + 1)) {
			out.set(i, withoutMerge(program.get(i)));
			changed |= out.get(i) != program.get(i);
		}
		return changed ? out : program;
	}

	private static LispVal withoutMerge(LispVal form) {
		return CallSiteWalk.walk(form, new Unmerged());
	}

	private record Unmerged() implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			boolean merge = LispNames.DEFAULTED_PATH_INTERNAL.equals(head.unqualifiedName());
			LispVal unmerged = merge && form.cdr() instanceof LispCons path ? path.car() : UnmergedPath.operation(form);
			return unmerged == form ? null : CallSiteWalk.walk(unmerged, this);
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

	}

}
