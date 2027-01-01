package am.ik.rontolisp.eval;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The names of a library the structures of a program define a function under, which no
 * form of the program spells. An accessor's is made of the structure's and the slot's,
 * and read in the package current there: {@code (defstruct json value)} in a package that
 * uses {@code rontolisp} defines {@code json-value}.
 */
final class StructureFunctions {

	/** The library's name for a symbol's, or null for a symbol of another. */
	private final Function<String, @Nullable String> libraryName;

	private final Set<String> names = new HashSet<>();

	private final ImplementationNameRead read = new ImplementationNameRead();

	private final Map<String, LispMacroExpander.StructDefinedNames> structures = new HashMap<>();

	private StructureFunctions(Function<String, @Nullable String> libraryName) {
		this.libraryName = libraryName;
	}

	/**
	 * The names of the library the program's structures define a function under.
	 * @param program the top-level forms
	 * @param census the program's census
	 * @param libraryName the library's name for a symbol's, or null for a symbol that is
	 * none of the library's
	 * @return the library's names, the caller's to add to
	 */
	static Set<String> names(List<LispVal> program, SymbolCensus census,
			Function<String, @Nullable String> libraryName) {
		StructureFunctions functions = new StructureFunctions(libraryName);
		if (census.holdsMember(LispNames.DEFSTRUCT)) {
			program.forEach(functions::topLevel);
		}
		return functions.names;
	}

	private void topLevel(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& (LispNames.PROGN.equals(op.name()) || LispNames.EVAL_WHEN.equals(op.name()))) {
			for (LispVal rest = cons.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
				topLevel(cell.car());
			}
			return;
		}
		LispMacroExpander.StructDefinedNames structure = LispMacroExpander.defstructDefinedNames(form);
		if (structure != null) {
			this.structures.put(structure.structName(), structure);
			structure.definedNames().forEach(this::collect);
			Set<String> walked = new HashSet<>();
			for (LispMacroExpander.StructDefinedNames from = structure; from != null
					&& walked.add(from.structName()); from = this.structures.get(from.includeParent())) {
				from.ownSlotBases().forEach(slot -> structure.accessorSpellings(slot).forEach(this::collect));
			}
		}
		this.read.follow(form);
	}

	private void collect(String function) {
		String name = this.read.read(new LispSymbol(function)) instanceof LispSymbol symbol
				? this.libraryName.apply(symbol.name()) : null;
		if (name != null) {
			this.names.add(name);
		}
	}

}
