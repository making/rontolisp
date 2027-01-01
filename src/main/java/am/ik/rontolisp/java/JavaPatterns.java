package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.java.JavaType.ClassType;

/**
 * What a set of patterns covers: whether the cases of a switch take every value of its
 * selector's type, as the language asks of a switch expression and of a switch with a
 * pattern. A sealed type is covered when every type it permits is; a record, when its
 * record patterns cover its components together.
 */
final class JavaPatterns {

	private JavaPatterns() {
	}

	/** A pattern as far as covering goes. */
	sealed interface Shape {

	}

	/** A pattern taking every value: {@code var x}, the unnamed {@code _}. */
	record Any() implements Shape {
	}

	/** A type pattern. */
	record OfType(JavaType type) implements Shape {
	}

	/** A record pattern. */
	record OfRecord(JavaClass record, List<Shape> components) implements Shape {
	}

	/**
	 * Whether patterns cover the values of a type as the language asks of a switch: a
	 * {@code null} component of a record may be left out (JLS 14.11.1.1).
	 * @param patterns the patterns
	 * @param type the selector's type
	 * @param algebra the relations between types
	 * @return whether the switch compiles
	 */
	static boolean covers(List<Shape> patterns, JavaType type, JavaTypes algebra) {
		return covers(patterns.stream().map(List::of).toList(), List.of(type), algebra, false, false);
	}

	/**
	 * Whether patterns take every value of a type but {@code null} itself, those with a
	 * {@code null} component too: nothing is left for a {@code MatchException}.
	 * @param patterns the patterns
	 * @param type the selector's type
	 * @param algebra the relations between types
	 * @return whether some pattern takes each value
	 */
	static boolean takesAll(List<Shape> patterns, JavaType type, JavaTypes algebra) {
		return covers(patterns.stream().map(List::of).toList(), List.of(type), algebra, true, false);
	}

	/**
	 * Whether rows of patterns, one pattern a column, cover every tuple of values of the
	 * columns' types.
	 * @param rows the rows
	 * @param types the columns' types
	 * @param algebra the relations between types
	 * @param nulls whether a {@code null} component counts
	 * @param components whether the columns are a record's components, not the selector
	 * @return whether no tuple is left out
	 */
	private static boolean covers(List<List<Shape>> rows, List<JavaType> types, JavaTypes algebra, boolean nulls,
			boolean components) {
		if (types.isEmpty()) {
			return !rows.isEmpty();
		}
		if (rows.isEmpty()) {
			return false;
		}
		List<JavaType> rest = types.subList(1, types.size());
		if (nulls && components && types.get(0).isReference()) {
			// what takes a null is what takes every value of the component's type
			List<List<Shape>> taking = rows.stream()
				.filter(row -> row.get(0) instanceof Any
						|| (row.get(0) instanceof OfType typed && algebra.isSubtype(types.get(0), typed.type())))
				.map(row -> row.subList(1, row.size()))
				.toList();
			if (!covers(taking, rest, algebra, true, true)) {
				return false;
			}
		}
		for (JavaType leaf : leaves(types.get(0), algebra, !nulls)) {
			List<List<Shape>> applicable = new ArrayList<>();
			JavaClass deconstructed = null;
			for (List<Shape> row : rows) {
				Shape head = row.get(0);
				// what takes the column's type takes each leaf: the T v of a T, whose
				// leaf is
				// its bound
				if (head instanceof Any || (head instanceof OfType typed
						&& (algebra.isSubtype(leaf, typed.type()) || algebra.isSubtype(types.get(0), typed.type())))) {
					applicable.add(row);
				}
				else if (head instanceof OfRecord record && leaf instanceof ClassType named
						&& named.declaration() == record.record()) {
					applicable.add(row);
					deconstructed = record.record();
				}
			}
			List<List<Shape>> narrowed = new ArrayList<>();
			List<JavaType> columns = new ArrayList<>();
			if (deconstructed != null) {
				ClassType through = algebra.capture((ClassType) leaf);
				for (JavaClass.Field component : deconstructed.fields) {
					if (!component.isStatic) {
						columns.add(algebra.upward(algebra.memberType(component.type, through, deconstructed)));
					}
				}
			}
			int width = columns.size();
			columns.addAll(rest);
			for (List<Shape> row : applicable) {
				List<Shape> next = new ArrayList<>();
				if (row.get(0) instanceof OfRecord record) {
					next.addAll(record.components());
				}
				else {
					for (int i = 0; i < width; i++) {
						next.add(new Any());
					}
				}
				next.addAll(row.subList(1, row.size()));
				narrowed.add(next);
			}
			if (!covers(narrowed, columns, algebra, nulls, true)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The types a value of a type is one of: under a sealed type, the ones it permits,
	 * each with the type arguments the sealed type's own settle.
	 * @param typed whether those the type arguments exclude are left out: an unchecked
	 * cast makes a value of one all the same, which is a {@code MatchException}
	 */
	private static List<JavaType> leaves(JavaType type, JavaTypes algebra, boolean typed) {
		JavaType subject = type instanceof JavaType.Variable ? algebra.site(type) : type;
		if (!(subject instanceof ClassType named)) {
			return List.of(type);
		}
		List<JavaType> leaves = new ArrayList<>();
		leaves(named, leaves, new HashSet<>(), algebra, typed);
		return leaves;
	}

	private static void leaves(ClassType type, List<JavaType> into, Set<JavaClass> seen, JavaTypes algebra,
			boolean typed) {
		JavaClass declaration = type.declaration();
		if (!seen.add(declaration)) {
			return;
		}
		if (!declaration.isSealed || declaration.isEnum) {
			into.add(type);
			return;
		}
		if (!declaration.isAbstract) {
			into.add(type);
		}
		for (JavaClass permitted : declaration.permits) {
			if (!typed || !algebra.excludes(type, permitted)) {
				leaves(algebra.refine(permitted, type), into, seen, algebra, typed);
			}
		}
	}

}
