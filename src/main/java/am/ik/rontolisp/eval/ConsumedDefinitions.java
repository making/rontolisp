package am.ik.rontolisp.eval;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import am.ik.rontolisp.LispJavaObject;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The definitions the compile path's macro pass consumes, carried in the program for a
 * consumer that runs it in order. {@link UserMacroExpander} evaluates a {@code defmacro},
 * a {@code define-compiler-macro}, a {@code (setf (macro-function ...))}, a parameterized
 * {@code deftype} and their kin in its own evaluator and drops them: a compiled program
 * has no macro table, and asks what is left of one -- {@code macro-function}, an
 * {@code eval} of a macro call -- of tables the pass appends. The interpreter keeps its
 * table as it runs, so a program printed for it to read back ({@code --dump-ir}) holds
 * each consumed definition where it stood.
 *
 * <p>
 * A carrier is one top-level element of the program, an atom no pass reads into: the
 * passes behind the macro pass splice, rewrite and prune around it as around any atom, so
 * it is still in its place when the program is printed, and what they make of the program
 * is what they make of it without the carriers. No backend compiles one: only a front end
 * asked to carry them emits any.
 */
public final class ConsumedDefinitions {

	/**
	 * What a carrier holds.
	 *
	 * @param definition the definition, spelled for the package it stood in
	 */
	private record Carried(LispVal definition) {
	}

	/**
	 * What stands ahead of the tables the pass appended for a compiled program to ask in
	 * the place of the consumed definitions.
	 *
	 * @param names the functions the tables define, as their definitions spell them
	 */
	private record Tables(Set<String> names) {
	}

	private ConsumedDefinitions() {
	}

	/**
	 * The carrier of a definition.
	 * @param definition the definition, spelled for the package it stood in
	 * @return the top-level element standing for it
	 */
	static LispVal carrier(LispVal definition) {
		return new LispJavaObject(new Carried(definition));
	}

	/**
	 * The element that stands ahead of the tables the pass appended: definitions of
	 * {@code macro-function} and its kin over the names and functions of the program's
	 * macros, which a compiled program asks and the interpreter, holding the macros,
	 * answers itself.
	 * @param tables the appended definitions
	 * @return the top-level element announcing them
	 */
	static LispVal announcing(List<LispVal> tables) {
		Set<String> names = new HashSet<>();
		for (LispVal table : tables) {
			String name = LispPreludeLibrary.defunName(table);
			if (name != null) {
				names.add(name);
			}
		}
		return new LispJavaObject(new Tables(Set.copyOf(names)));
	}

	/**
	 * The definition a top-level element of a program carries.
	 * @param form a top-level element
	 * @return the definition, or {@code null} for an element that carries none
	 */
	public static @Nullable LispVal carried(LispVal form) {
		return form instanceof LispJavaObject host && host.ref() instanceof Carried carried ? carried.definition()
				: null;
	}

	/**
	 * Whether a top-level element of a program is one this class made, which stands for
	 * no form of the program.
	 * @param form a top-level element
	 * @return whether it is a carrier or announces the tables
	 */
	public static boolean stands(LispVal form) {
		return form instanceof LispJavaObject host && (host.ref() instanceof Carried || host.ref() instanceof Tables);
	}

	/**
	 * Says, of each top-level element of a program in turn, whether it is the compiled
	 * backends' alone: one of the tables the pass appended. The program defines none of
	 * their names -- the pass appends a table only where it does not -- so the first
	 * definition of an announced name is the table.
	 * @return the test, to be asked once of every top-level element, in program order
	 */
	public static Predicate<LispVal> compiledBackendsOwn() {
		Set<String> pending = new HashSet<>();
		return form -> {
			if (form instanceof LispJavaObject host && host.ref() instanceof Tables tables) {
				pending.addAll(tables.names());
				return false;
			}
			String defined = pending.isEmpty() ? null : LispPreludeLibrary.defunName(form);
			return defined != null && pending.remove(defined);
		};
	}

}
