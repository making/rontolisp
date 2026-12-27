package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.StoredPlaces;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * Marks the places the {@code store-value} restart of {@code check-type}, {@code assert},
 * {@code ccase} and {@code ctypecase} stores into ({@link StoredPlaces}), where what
 * reads the form and does not know that its program is in restart mode loses the store:
 * <ul>
 * <li>a call of a local function. The expansion of the {@code flet} or {@code labels}
 * makes it a {@code funcall} of a variable, which is no place, and drops a local
 * {@code (setf name)} nothing calls. Of a marked place it keeps the store.
 * <li>a place of an {@code assert} that names a variable the rest of the form does not.
 * Outside the mode the form reads its test alone, and a pass that takes it for that has a
 * closure around the form miss the variable.
 * </ul>
 */
public final class CorrectablePlaces {

	private CorrectablePlaces() {
	}

	/**
	 * Marks the places of a program.
	 * @param program the resolved top-level forms of a program in restart mode
	 * @return the forms, the program itself when there is no such place
	 */
	public static List<LispVal> process(List<LispVal> program) {
		return SymbolCensus.of(program)
			.rewrite(program, CorrectablePlaces::marked, LispNames.CHECK_TYPE, LispNames.ASSERT, LispNames.CCASE,
					LispNames.CTYPECASE);
	}

	/**
	 * Marks the places of a form.
	 * @param form the resolved form, its macro calls expanded
	 * @return the form, itself when there is no such place
	 */
	public static LispVal marked(LispVal form) {
		return CallSiteWalk.walk(form, new Marks(Set.of(), Map.of(), null));
	}

	/**
	 * The walk of a scope.
	 *
	 * @param functions the names of the local functions, a {@code (setf name)} by its
	 * {@code name}
	 * @param macros what the names of the symbol macros stand for
	 * @param entered the form the walk is inside of: its names are in the scope and its
	 * places marked
	 */
	private record Marks(Set<String> functions, Map<String, LispVal> macros,
			@Nullable LispCons entered) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			List<LispVal> parts = form.toList();
			if (form == this.entered || parts.size() < 2) {
				return null;
			}
			switch (head.name()) {
				case LispNames.FLET, LispNames.LABELS -> {
					Set<String> names = new HashSet<>(this.functions);
					elements(parts.get(1)).forEach(definition -> functionName(definition, names));
					return CallSiteWalk.walk(form, new Marks(names, this.macros, form));
				}
				case LispNames.SYMBOL_MACROLET, LispNames.WITH_ACCESSORS -> {
					boolean accessors = LispNames.WITH_ACCESSORS.equals(head.name());
					Map<String, LispVal> names = new HashMap<>(this.macros);
					elements(parts.get(1)).forEach(binding -> symbolMacro(binding, accessors, names));
					return CallSiteWalk.walk(form, new Marks(this.functions, names, form));
				}
				case LispNames.CHECK_TYPE, LispNames.CCASE, LispNames.CTYPECASE -> {
					if (isLocal(parts.get(1))) {
						parts.set(1, StoredPlaces.stored(parts.get(1)));
					}
				}
				case LispNames.ASSERT -> {
					if (parts.size() < 3 || !(parts.get(2) instanceof LispCons list)) {
						return null;
					}
					Set<String> read = variables(parts.get(1), new HashSet<>());
					parts.subList(3, parts.size()).forEach(part -> variables(part, read));
					List<LispVal> places = elements(list);
					places.replaceAll(place -> isLocal(place) || !read.containsAll(variables(place, new HashSet<>()))
							? StoredPlaces.stored(place) : place);
					parts.set(2, places.isEmpty() ? list : rebuilt(list, LispCons.rebuiltList(list, places)));
				}
				default -> {
					return null;
				}
			}
			LispVal marked = rebuilt(form, LispCons.rebuiltList(form, parts));
			return marked == form ? null
					: CallSiteWalk.walk(marked, new Marks(this.functions, this.macros, (LispCons) marked));
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

		/**
		 * Whether a store into the place calls a local function's name: the place is such
		 * a call, stores back through one inside it, or is a symbol macro of one.
		 */
		private boolean isLocal(LispVal place) {
			if (place instanceof LispSymbol name) {
				Map<String, LispVal> others = new HashMap<>(this.macros);
				return others.remove(name.name()) instanceof LispVal expansion
						&& new Marks(this.functions, others, null).isLocal(expansion);
			}
			return place instanceof LispCons call
					&& LispMacroExpander.setfPlaceFunction(call) instanceof LispSymbol function
					&& (this.functions.contains(function.name())
							|| LispMacroExpander.subplaces(call).stream().anyMatch(this::isLocal));
		}

		/** Adds the name of {@code (name ...)} or {@code ((setf name) ...)}. */
		private static void functionName(LispVal definition, Set<String> names) {
			LispVal name = definition instanceof LispCons function ? function.car() : definition;
			if (name instanceof LispCons setf && setf.cdr() instanceof LispCons writer) {
				name = writer.car();
			}
			if (name instanceof LispSymbol symbol) {
				names.add(symbol.name());
			}
		}

		/**
		 * Adds what the name of {@code (name form)} stands for, a call of an accessor.
		 */
		private static void symbolMacro(LispVal binding, boolean accessor, Map<String, LispVal> macros) {
			if (binding instanceof LispCons pair && pair.car() instanceof LispSymbol name
					&& pair.cdr() instanceof LispCons bound) {
				macros.put(name.name(), accessor ? new LispCons(bound.car(), LispNil.INSTANCE) : bound.car());
			}
		}

		private static List<LispVal> elements(LispVal list) {
			return list instanceof LispCons cons && cons.isProperList() ? cons.toList() : new ArrayList<>();
		}

		/** Adds the symbols of a form but for the operators of its calls. */
		private static Set<String> variables(LispVal form, Set<String> names) {
			if (form instanceof LispSymbol symbol) {
				names.add(symbol.name());
			}
			if (!(form instanceof LispCons cons)) {
				return names;
			}
			if (cons.car() instanceof LispCons) {
				variables(cons.car(), names);
			}
			LispVal rest = cons.cdr();
			while (rest instanceof LispCons cell) {
				variables(cell.car(), names);
				rest = cell.cdr();
			}
			return names;
		}

	}

}
