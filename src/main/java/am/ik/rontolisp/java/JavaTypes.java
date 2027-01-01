package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import am.ik.rontolisp.java.JavaType.TypeParameter;
import am.ik.rontolisp.java.JavaType.Variable;
import am.ik.rontolisp.java.JavaType.Wildcard;
import org.jspecify.annotations.Nullable;

/**
 * The relations between the static types of the Java subset: what a parameterized type's
 * member is through it, which type is under which, what an inference finds for a type
 * parameter. Types are erased where the program runs, so nothing here picks a form but
 * through the conversions the lowering makes of the answers: a boxing, an unboxing, a
 * refusal.
 *
 * <p>
 * Written from the language specification's rules, narrowed where the subset needs less:
 * <ul>
 * <li>A wildcard is captured where a member is read through it and projected back to its
 * bound in the member's type.</li>
 * <li>A raw type's members are read erased, and a raw type converts to and from any
 * parameterization of its class.</li>
 * <li>A type argument an inference found nothing to say about is left OPEN: a variable
 * every type converts to and from, which its context reads as the type it needs. A call
 * that is an argument of another leaves open, above the type it found, what only the
 * values given for it say: the call around it may need a type above. Both stand for the
 * inference a compiler finishes from the target type.</li>
 * </ul>
 */
final class JavaTypes implements JavaClasses.Relations {

	private final JavaClasses classes;

	final ClassType object;

	private int captures;

	JavaTypes(JavaClasses classes) {
		this.classes = classes;
		this.object = classes.libraryType("java.lang.Object");
	}

	// ---- substitution

	static JavaType substitute(JavaType type, Map<TypeParameter, JavaType> bindings) {
		if (bindings.isEmpty()) {
			return type;
		}
		return switch (type) {
			case Variable variable -> {
				JavaType bound = bindings.get(variable.parameter());
				yield bound != null ? bound : type;
			}
			case ClassType named -> {
				if (named.arguments().isEmpty()) {
					yield type;
				}
				List<JavaType> arguments = new ArrayList<>();
				for (JavaType argument : named.arguments()) {
					arguments.add(substitute(argument, bindings));
				}
				yield arguments.equals(named.arguments()) ? type : new ClassType(named.declaration(), arguments);
			}
			case ArrayType array -> {
				JavaType element = substitute(array.element(), bindings);
				yield element == array.element() ? type : new ArrayType(element);
			}
			case Wildcard wildcard ->
				new Wildcard(wildcard.upper() == null ? null : substitute(wildcard.upper(), bindings),
						wildcard.lower() == null ? null : substitute(wildcard.lower(), bindings));
			default -> type;
		};
	}

	@Override
	public JavaType substituted(JavaType type, Map<TypeParameter, JavaType> bindings) {
		return substitute(type, bindings);
	}

	/** Whether a type names one of some type parameters. */
	static boolean mentions(JavaType type, Set<TypeParameter> parameters) {
		return switch (type) {
			case Variable variable -> parameters.contains(variable.parameter());
			case ClassType named -> named.arguments().stream().anyMatch(argument -> mentions(argument, parameters));
			case ArrayType array -> mentions(array.element(), parameters);
			case Wildcard wildcard -> (wildcard.upper() != null && mentions(wildcard.upper(), parameters))
					|| (wildcard.lower() != null && mentions(wildcard.lower(), parameters));
			default -> false;
		};
	}

	/**
	 * A message naming types as a compiler does: each captured wildcard is {@code CAP#1},
	 * {@code CAP#2} in the order the message names them.
	 */
	static String diagnostic(String message, JavaType... types) {
		Set<TypeParameter> captures = new LinkedHashSet<>();
		for (JavaType type : types) {
			captures(type, captures);
		}
		List<String> names = new ArrayList<>();
		for (TypeParameter capture : captures) {
			if (message.contains(capture.name)) {
				names.add(capture.name);
			}
		}
		names.sort(java.util.Comparator.comparingInt(message::indexOf));
		String shown = message;
		for (int i = 0; i < names.size(); i++) {
			shown = shown.replace(names.get(i), "CAP#" + (i + 1));
		}
		return shown;
	}

	private static void captures(JavaType type, Set<TypeParameter> into) {
		switch (type) {
			case Variable variable when variable.parameter().captured != null -> into.add(variable.parameter());
			case ClassType named -> named.arguments().forEach(argument -> captures(argument, into));
			case ArrayType array -> captures(array.element(), into);
			case Wildcard wildcard -> {
				if (wildcard.upper() != null) {
					captures(wildcard.upper(), into);
				}
				if (wildcard.lower() != null) {
					captures(wildcard.lower(), into);
				}
			}
			default -> {
			}
		}
	}

	/** Whether a parameterized class is named with no argument. */
	static boolean isRaw(ClassType type) {
		return type.arguments().isEmpty() && !type.declaration().allTypeParameters().isEmpty();
	}

	/** A type as the program that runs has it: no argument, a variable its bound. */
	JavaType erased(JavaType type) {
		return switch (type) {
			case Variable variable ->
				variable.parameter().bounds.isEmpty() ? this.object : erased(variable.parameter().bounds.get(0));
			case ClassType named -> named.arguments().isEmpty() ? type : new ClassType(named.declaration(), List.of());
			case ArrayType array -> new ArrayType(erased(array.element()));
			case Wildcard wildcard -> wildcard.upper() == null ? this.object : erased(wildcard.upper());
			default -> type;
		};
	}

	/**
	 * What a parameterized type gives each parameter of its class; the erasure of the
	 * parameter's bound for a raw type.
	 */
	Map<TypeParameter, JavaType> bindings(ClassType type) {
		List<TypeParameter> parameters = type.declaration().allTypeParameters();
		if (parameters.isEmpty()) {
			return Map.of();
		}
		Map<TypeParameter, JavaType> bindings = new HashMap<>();
		for (int i = 0; i < parameters.size(); i++) {
			bindings.put(parameters.get(i),
					type.arguments().isEmpty() ? erased(new Variable(parameters.get(i))) : type.arguments().get(i));
		}
		return bindings;
	}

	// ---- supertypes

	/**
	 * The supertype of a type that is of a class, with the arguments the type gives it,
	 * or {@code null} when the type is not under the class.
	 */
	@Override
	public @Nullable ClassType asSuper(JavaType type, JavaClass above) {
		switch (type) {
			case ClassType named: {
				JavaClass declaration = named.declaration();
				if (declaration == above) {
					return named;
				}
				if (!declaration.isSubclassOf(above)) {
					return above == this.object.declaration() ? this.object : null;
				}
				boolean raw = isRaw(named);
				Map<TypeParameter, JavaType> bindings = raw ? Map.of() : bindings(named);
				List<JavaClass> direct = new ArrayList<>();
				if (declaration.superclass != null) {
					direct.add(declaration.superclass);
				}
				if (declaration.intrinsicSuperclass != null) {
					direct.add(declaration.intrinsicSuperclass);
				}
				direct.addAll(declaration.interfaces);
				for (JavaClass parent : direct) {
					ClassType seen = raw ? new ClassType(parent, List.of())
							: (ClassType) substitute(declaration.supertype(parent), bindings);
					ClassType found = asSuper(seen, above);
					if (found != null) {
						return found;
					}
				}
				return null;
			}
			case Variable variable: {
				for (JavaType bound : variable.parameter().bounds) {
					ClassType found = asSuper(bound, above);
					if (found != null) {
						return found;
					}
				}
				return above == this.object.declaration() ? this.object : null;
			}
			case ArrayType array:
				return above == this.object.declaration() ? this.object
						: isAboveArrays(above) ? new ClassType(above, List.of()) : null;
			default:
				return null;
		}
	}

	/** The two interfaces every array implements (JLS 4.10.3), in javac's order. */
	private static final List<String> ABOVE_ARRAYS = List.of("java.io.Serializable", "java.lang.Cloneable");

	/** Whether a class is one of the two interfaces every array implements. */
	static boolean isAboveArrays(JavaClass declaration) {
		return ABOVE_ARRAYS.contains(declaration.name);
	}

	/**
	 * The type a member has through a type it is read through: the parameters of the
	 * class declaring it replaced by what that type gives them, erased through a raw
	 * type.
	 * @param declared the member's type as its class declares it
	 * @param site the type it is read through, or {@code null} inside the class itself
	 * @param owner the class declaring it
	 */
	/**
	 * What the type parameters of a member's class and the classes around it are on a
	 * type the member is looked for in: none where the member is not looked for in one.
	 */
	Map<TypeParameter, JavaType> bindings(@Nullable JavaType site, JavaClass owner) {
		if (site == null || owner.allTypeParameters().isEmpty()) {
			return Map.of();
		}
		ClassType above = asSuper(site, owner);
		return above == null ? Map.of() : bindings(above);
	}

	JavaType memberType(JavaType declared, @Nullable JavaType site, JavaClass owner) {
		if (site == null || owner.allTypeParameters().isEmpty()) {
			return declared;
		}
		ClassType above = asSuper(site, owner);
		if (above == null) {
			return declared;
		}
		return above.arguments().isEmpty() ? erased(declared) : substitute(declared, bindings(above));
	}

	/**
	 * The class type a member is looked for in: the type itself with its wildcards
	 * captured, a variable's bound, {@code Object} for an array.
	 */
	ClassType site(JavaType type) {
		return switch (type) {
			case ClassType named -> capture(named);
			case Variable variable ->
				variable.parameter().bounds.isEmpty() ? this.object : site(variable.parameter().bounds.get(0));
			default -> this.object;
		};
	}

	/**
	 * A type whose wildcards are each a type of its own: a fresh parameter bounded as the
	 * wildcard is.
	 */
	ClassType capture(ClassType type) {
		if (type.arguments().stream().noneMatch(Wildcard.class::isInstance)) {
			return type;
		}
		List<TypeParameter> declared = type.declaration().allTypeParameters();
		List<JavaType> arguments = new ArrayList<>();
		Map<TypeParameter, JavaType> bindings = new HashMap<>();
		List<TypeParameter> captured = new ArrayList<>();
		for (int i = 0; i < type.arguments().size(); i++) {
			JavaType argument = type.arguments().get(i);
			if (argument instanceof Wildcard wildcard) {
				TypeParameter capture = new TypeParameter("capture#" + (++this.captures) + " of " + wildcard, false,
						false);
				capture.captured = wildcard;
				capture.lower = wildcard.lower();
				captured.add(capture);
				argument = new Variable(capture);
			}
			else {
				captured.add(null);
			}
			arguments.add(argument);
			bindings.put(declared.get(i), argument);
		}
		for (int i = 0; i < captured.size(); i++) {
			TypeParameter capture = captured.get(i);
			if (capture == null) {
				continue;
			}
			Wildcard wildcard = java.util.Objects.requireNonNull(capture.captured);
			List<JavaType> bounds = new ArrayList<>();
			if (wildcard.upper() != null) {
				bounds.add(wildcard.upper());
			}
			for (JavaType bound : declared.get(i).bounds) {
				bounds.add(substitute(bound, bindings));
			}
			capture.bounds = List.copyOf(bounds);
		}
		return new ClassType(type.declaration(), List.copyOf(arguments));
	}

	/**
	 * A type with no captured wildcard left in it: a capture is its bound, and the
	 * wildcard itself where it is a type argument.
	 */
	JavaType upward(JavaType type) {
		return upward(type, 0);
	}

	private JavaType upward(JavaType type, int depth) {
		return switch (type) {
			case Variable variable when variable.parameter().captured != null -> {
				List<JavaType> bounds = variable.parameter().bounds;
				yield bounds.isEmpty() || depth > 4 ? this.object : upward(bounds.get(0), depth + 1);
			}
			case ClassType named -> {
				if (named.arguments().isEmpty()) {
					yield type;
				}
				List<JavaType> arguments = new ArrayList<>();
				for (JavaType argument : named.arguments()) {
					if (argument instanceof Variable variable && variable.parameter().captured != null) {
						arguments.add(uncaptured(variable.parameter(), depth));
					}
					else {
						arguments.add(depth > 4 ? argument : upward(argument, depth + 1));
					}
				}
				yield arguments.equals(named.arguments()) ? type : new ClassType(named.declaration(), arguments);
			}
			case ArrayType array -> {
				JavaType element = upward(array.element(), depth);
				yield element == array.element() ? type : new ArrayType(element);
			}
			default -> type;
		};
	}

	/**
	 * The wildcard a capture stands for where it is a type argument again. An unbounded
	 * one that took a bound from the parameter it is the argument of keeps it --
	 * {@code Box<?>} of {@code Box<T extends Shape>} gives a {@code Shape} through the
	 * type its member answers, as through the capture --; where that bound names the
	 * capture itself, with an unbounded wildcard in its place: the element of an
	 * {@code EnumSet<?>} ({@code E extends Enum<E>}) is an {@code Enum<?>}, whose members
	 * a compiler finds and which a method taking an {@code Enum<?>} takes.
	 */
	private JavaType uncaptured(TypeParameter capture, int depth) {
		Wildcard wildcard = java.util.Objects.requireNonNull(capture.captured);
		if (wildcard.upper() != null || wildcard.lower() != null || capture.bounds.isEmpty() || depth > 4) {
			return wildcard;
		}
		JavaType declared = capture.bounds.get(0);
		if (mentions(declared, Set.of(capture))) {
			declared = substitute(declared, Map.of(capture, new Wildcard(null, null)));
		}
		JavaType bound = upward(declared, depth + 1);
		return bound.equals(this.object) ? wildcard : new Wildcard(bound, null);
	}

	/**
	 * A type with what an inference left open read as the type it found, its bound when
	 * it found none.
	 */
	JavaType ground(JavaType type) {
		return ground(type, true);
	}

	/**
	 * A type with each open variable a type was found for read as that type, those
	 * nothing was found of left open.
	 */
	JavaType least(JavaType type) {
		return ground(type, false);
	}

	/**
	 * @param all whether a variable nothing was found of is read as its bound, too
	 */
	private JavaType ground(JavaType type, boolean all) {
		return switch (type) {
			case Variable variable when variable.parameter().open -> variable.parameter().lower != null
					? ground(variable.parameter().lower, all) : !all ? type : variable.parameter().bounds.isEmpty()
							? this.object : ground(variable.parameter().bounds.get(0), true);
			case ClassType named -> {
				if (named.arguments().isEmpty()) {
					yield type;
				}
				List<JavaType> arguments = new ArrayList<>();
				for (JavaType argument : named.arguments()) {
					arguments.add(ground(argument, all));
				}
				yield arguments.equals(named.arguments()) ? type : new ClassType(named.declaration(), arguments);
			}
			case ArrayType array -> {
				JavaType element = ground(array.element(), all);
				yield element == array.element() ? type : new ArrayType(element);
			}
			default -> type;
		};
	}

	/**
	 * A variable an inference leaves open, bounded as the parameter it stands for.
	 * @param found the type the inference found from the values given for it, which the
	 * variable is or is above, or {@code null}
	 */
	Variable open(TypeParameter parameter, Map<TypeParameter, JavaType> bindings, @Nullable JavaType found) {
		TypeParameter open = new TypeParameter(found != null ? found.toString()
				: parameter.bounds.isEmpty() ? "Object" : parameter.bounds.get(0).toString(), false, true);
		List<JavaType> bounds = new ArrayList<>();
		for (JavaType bound : parameter.bounds) {
			bounds.add(substitute(bound, bindings));
		}
		open.bounds = List.copyOf(bounds);
		open.lower = found;
		return new Variable(open);
	}

	/**
	 * An intersection type, {@code A & B}: a variable bounded by each type, the class
	 * first, which a cast names and a lub of types sharing several supertypes is.
	 */
	static Variable intersection(List<JavaType> bounds) {
		StringBuilder name = new StringBuilder();
		for (JavaType bound : bounds) {
			name.append(name.isEmpty() ? "" : "&").append(bound);
		}
		TypeParameter parameter = new TypeParameter(name.toString(), false, false);
		parameter.bounds = List.copyOf(bounds);
		parameter.intersection = true;
		return new Variable(parameter);
	}

	/**
	 * Whether a type is a checked exception class (JLS 11.1.1): {@code Throwable} or a
	 * class under it that is neither {@code RuntimeException}, {@code Error} nor under
	 * one of them; a type variable is what its bounds are. Asked by the classes' names,
	 * so that no program holds a class for the question.
	 */
	static boolean isChecked(JavaType type) {
		return switch (type) {
			case ClassType named -> {
				for (JavaClass up = named.declaration(); up != null; up = up.superclass) {
					if (up.name.equals("java.lang.RuntimeException") || up.name.equals("java.lang.Error")) {
						yield false;
					}
					if (up.name.equals("java.lang.Throwable")) {
						yield true;
					}
				}
				yield false;
			}
			case Variable variable -> {
				List<JavaType> bounds = variable.parameter().bounds;
				yield bounds.stream().anyMatch(JavaTypes::isChecked)
						&& bounds.stream().noneMatch(JavaTypes::isUnchecked);
			}
			default -> false;
		};
	}

	/** Whether a type is {@code RuntimeException}, {@code Error} or a class under one. */
	private static boolean isUnchecked(JavaType type) {
		if (type instanceof ClassType named) {
			for (JavaClass up = named.declaration(); up != null; up = up.superclass) {
				if (up.name.equals("java.lang.RuntimeException") || up.name.equals("java.lang.Error")) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean isIntersection(JavaType type) {
		return type instanceof Variable variable && variable.parameter().intersection;
	}

	private static boolean isOpen(JavaType type) {
		return type instanceof Variable variable && variable.parameter().open;
	}

	/** Whether a type is an open variable or has one among its arguments. */
	private static boolean holdsOpen(JavaType type) {
		return switch (type) {
			case Variable variable -> variable.parameter().open;
			case ClassType named -> named.arguments().stream().anyMatch(JavaTypes::holdsOpen);
			case ArrayType array -> holdsOpen(array.element());
			case Wildcard wildcard -> (wildcard.upper() != null && holdsOpen(wildcard.upper()))
					|| (wildcard.lower() != null && holdsOpen(wildcard.lower()));
			default -> false;
		};
	}

	/**
	 * Whether a type is one an open variable can be: a reference type, any or one above
	 * what it found. No variable is a primitive type, so no {@code T[]} is an
	 * {@code int[]}.
	 */
	private boolean takes(JavaType open, JavaType type) {
		JavaType found = ((Variable) open).parameter().lower;
		return type.isReference() && (found == null || isOpen(type) || isSubtype(found, type));
	}

	// ---- subtyping

	/** Whether two types are one, an open variable being any type. */
	boolean sameType(@Nullable JavaType a, @Nullable JavaType b) {
		if (a == null || b == null) {
			return a == b;
		}
		if (a.equals(b)) {
			return true;
		}
		if (isOpen(a)) {
			return takes(a, b);
		}
		if (isOpen(b)) {
			return takes(b, a);
		}
		if (a instanceof ClassType left && b instanceof ClassType right) {
			if (left.declaration() != right.declaration() || left.arguments().size() != right.arguments().size()) {
				return false;
			}
			for (int i = 0; i < left.arguments().size(); i++) {
				if (!sameType(left.arguments().get(i), right.arguments().get(i))) {
					return false;
				}
			}
			return true;
		}
		if (a instanceof ArrayType left && b instanceof ArrayType right) {
			return sameType(left.element(), right.element());
		}
		if (isIntersection(a) && isIntersection(b)) {
			List<JavaType> left = ((Variable) a).parameter().bounds;
			List<JavaType> right = ((Variable) b).parameter().bounds;
			return left.size() == right.size()
					&& left.stream().allMatch(bound -> right.stream().anyMatch(other -> sameType(bound, other)));
		}
		if (a instanceof Wildcard left && b instanceof Wildcard right) {
			// ? is ? extends Object (JLS 4.5.1)
			return sameType(left.upper() != null ? left.upper() : this.object,
					right.upper() != null ? right.upper() : this.object) && sameType(left.lower(), right.lower());
		}
		return false;
	}

	/**
	 * Whether a value of one type is a value of another with no conversion but the
	 * unchecked one a raw type allows.
	 */
	@Override
	public boolean isSubtype(JavaType from, JavaType to) {
		if (sameType(from, to)) {
			return true;
		}
		if (!from.isReference() || !to.isReference() || to == JavaType.Null.NULL) {
			return false;
		}
		if (from == JavaType.Null.NULL) {
			return true;
		}
		if (isIntersection(to)) {
			return ((Variable) to).parameter().bounds.stream().allMatch(bound -> isSubtype(from, bound));
		}
		if (to instanceof Variable variable) {
			TypeParameter parameter = variable.parameter();
			if (parameter.lower != null && isSubtype(from, parameter.lower)) {
				return true;
			}
			if (!(from instanceof Variable)) {
				return false;
			}
		}
		if (from instanceof Variable variable) {
			for (JavaType bound : variable.parameter().bounds) {
				if (isSubtype(bound, to)) {
					return true;
				}
			}
			return to.equals(this.object);
		}
		if (to.equals(this.object)) {
			return true;
		}
		if (from instanceof ClassType source && to instanceof ClassType target) {
			ClassType above = asSuper(source, target.declaration());
			if (above == null) {
				return false;
			}
			if (above.arguments().isEmpty() || target.arguments().isEmpty()) {
				return true;
			}
			List<TypeParameter> parameters = target.declaration().allTypeParameters();
			for (int i = 0; i < target.arguments().size(); i++) {
				if (!contains(target.arguments().get(i), above.arguments().get(i),
						i < parameters.size() ? parameters.get(i) : null)) {
					return false;
				}
			}
			return true;
		}
		if (from instanceof ArrayType source && to instanceof ArrayType target) {
			return source.element().isReference() && target.element().isReference()
					&& isSubtype(source.element(), target.element());
		}
		return from instanceof ArrayType && to instanceof ClassType target && isAboveArrays(target.declaration());
	}

	/**
	 * Whether a type argument takes another: a wildcard what is inside its bound. A
	 * wildcard given stands for its capture, which is under the bounds the class declares
	 * for the parameter too (JLS 5.1.10): {@code ChronoLocalDateTime<?>} is a
	 * {@code ChronoLocalDateTime<? extends ChronoLocalDate>}.
	 */
	private boolean contains(JavaType argument, JavaType given, @Nullable TypeParameter parameter) {
		if (!(argument instanceof Wildcard wildcard)) {
			return sameType(argument, given);
		}
		if (wildcard.upper() != null) {
			JavaType upper = given instanceof Wildcard inner ? (inner.upper() != null ? inner.upper() : this.object)
					: given;
			if (!isSubtype(upper, wildcard.upper())
					&& !(given instanceof Wildcard && declaredUnder(parameter, wildcard.upper()))) {
				return false;
			}
		}
		if (wildcard.lower() != null) {
			if (given instanceof Wildcard inner) {
				return inner.lower() != null && isSubtype(wildcard.lower(), inner.lower());
			}
			return isSubtype(wildcard.lower(), given);
		}
		return true;
	}

	/**
	 * Whether a class's type parameter is declared under a type: by a bound naming no
	 * parameter of the class (one that does would have to be read with the arguments).
	 */
	private boolean declaredUnder(@Nullable TypeParameter parameter, JavaType upper) {
		if (parameter == null || parameter.owner == null) {
			return false;
		}
		Set<TypeParameter> own = new HashSet<>(parameter.owner.allTypeParameters());
		for (JavaType bound : parameter.bounds) {
			if (!mentions(bound, own) && isSubtype(bound, upper)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The classes a type is under: a variable's bounds are each; of the two above an
	 * array, the ones the table holds, as a class of the library has the interfaces the
	 * program names.
	 */
	private void supertypes(JavaType type, Set<JavaClass> into) {
		switch (type) {
			case ClassType named -> supertypes(named.declaration(), into);
			case Variable variable -> variable.parameter().bounds.forEach(bound -> supertypes(bound, into));
			case ArrayType array -> {
				for (String name : ABOVE_ARRAYS) {
					if (this.classes.inTable(name) instanceof JavaClass held) {
						into.add(held);
					}
				}
			}
			default -> {
			}
		}
	}

	private static void supertypes(JavaClass declaration, Set<JavaClass> into) {
		if (!into.add(declaration)) {
			return;
		}
		if (declaration.superclass != null) {
			supertypes(declaration.superclass, into);
		}
		if (declaration.intrinsicSuperclass != null) {
			supertypes(declaration.intrinsicSuperclass, into);
		}
		for (JavaClass implemented : declaration.interfaces) {
			supertypes(implemented, into);
		}
	}

	/**
	 * The type a type variable is under: its first bound where that is a type variable
	 * too -- two captures of {@code ? extends T} share {@code T} --, else the class it is
	 * read through.
	 */
	private JavaType above(Variable variable) {
		List<JavaType> bounds = variable.parameter().bounds;
		return !bounds.isEmpty() && bounds.get(0) instanceof Variable bound ? bound : site(variable);
	}

	/**
	 * The type two reference types share: the one that is above the other, else the
	 * classes and interfaces both are under and no other of theirs is under -- of two
	 * arrays of references, the array of what their elements share --, else
	 * {@code Object}.
	 */
	JavaType lub(JavaType a, JavaType b) {
		return lub(a, b, true);
	}

	/**
	 * @param bounded whether a type argument the two give different types is a wildcard
	 * under what those share (JLS 4.10.4); not in turn inside such a bound, which may
	 * name itself without end ({@code Comparable} of an {@code Integer} and a
	 * {@code String})
	 */
	private JavaType lub(JavaType a, JavaType b, boolean bounded) {
		if (isOpen(a) && ((Variable) a).parameter().lower != null) {
			return lub(java.util.Objects.requireNonNull(((Variable) a).parameter().lower), b, bounded);
		}
		if (isOpen(b) && ((Variable) b).parameter().lower != null) {
			return lub(a, java.util.Objects.requireNonNull(((Variable) b).parameter().lower), bounded);
		}
		if (a == JavaType.Null.NULL || isOpen(a)) {
			return b;
		}
		if (b == JavaType.Null.NULL || isOpen(b)) {
			return a;
		}
		if (isSubtype(a, b)) {
			return told(b, a);
		}
		if (isSubtype(b, a)) {
			return told(a, b);
		}
		if (a instanceof Variable variable && !isIntersection(a)) {
			return lub(above(variable), b, bounded);
		}
		if (b instanceof Variable variable && !isIntersection(b)) {
			return lub(a, above(variable), bounded);
		}
		if (a instanceof ArrayType left && b instanceof ArrayType right && left.element().isReference()
				&& right.element().isReference()) {
			return new ArrayType(lub(left.element(), right.element(), bounded));
		}
		if (a instanceof ArrayType && !(b instanceof ArrayType)) {
			// the two above an array in its order
			return lub(b, a, bounded);
		}
		Set<JavaClass> above = new LinkedHashSet<>();
		supertypes(a, above);
		Set<JavaClass> shared = new LinkedHashSet<>();
		supertypes(b, shared);
		shared.retainAll(above);
		shared.remove(this.object.declaration());
		// the least of them, the class first: several are their intersection
		List<JavaClass> least = new ArrayList<>(shared.stream()
			.filter(type -> shared.stream().noneMatch(other -> other != type && other.isSubclassOf(type)))
			.toList());
		least.sort(java.util.Comparator.comparing(type -> type.isInterface));
		if (least.isEmpty()) {
			return this.object;
		}
		List<JavaType> bounds = new ArrayList<>();
		for (JavaClass chosen : least) {
			bounds.add(shared(a, b, chosen, bounded));
		}
		return bounds.size() == 1 ? bounds.get(0) : intersection(bounds);
	}

	/**
	 * A type above another, what it leaves open read as what the other says of it: the
	 * {@code List} of nothing beside an {@code ArrayList<Integer>} is a
	 * {@code List<Integer>}. Two open variables are one above what both found.
	 */
	private JavaType told(JavaType above, JavaType below) {
		if (!holdsOpen(above) || !(above instanceof ClassType wide)
				|| !(asSuper(below, wide.declaration()) instanceof ClassType given)
				|| given.arguments().size() != wide.arguments().size()) {
			return above;
		}
		List<JavaType> arguments = new ArrayList<>();
		for (int i = 0; i < wide.arguments().size(); i++) {
			arguments.add(toldArgument(wide.arguments().get(i), given.arguments().get(i)));
		}
		return new ClassType(wide.declaration(), List.copyOf(arguments));
	}

	private JavaType toldArgument(JavaType above, JavaType below) {
		if (!isOpen(above)) {
			return told(above, below);
		}
		JavaType found = ((Variable) above).parameter().lower;
		JavaType other = isOpen(below) ? ((Variable) below).parameter().lower : null;
		return !isOpen(below) || found == null ? below
				: other == null ? above : open(((Variable) above).parameter(), Map.of(), lub(found, other));
	}

	/**
	 * A supertype two types share: its arguments where the two give it the same, a
	 * wildcard where they do not, none where either is raw.
	 */
	private ClassType shared(JavaType left, JavaType right, JavaClass chosen, boolean bounded) {
		ClassType mine = java.util.Objects.requireNonNull(asSuper(left, chosen));
		ClassType theirs = java.util.Objects.requireNonNull(asSuper(right, chosen));
		if (mine.arguments().isEmpty() || theirs.arguments().isEmpty()) {
			return new ClassType(chosen, List.of());
		}
		List<JavaType> arguments = new ArrayList<>();
		for (int i = 0; i < mine.arguments().size(); i++) {
			JavaType a = mine.arguments().get(i);
			JavaType b = theirs.arguments().get(i);
			arguments.add(sameType(a, b) ? toldArgument(a, b) : new Wildcard(bounded ? bound(a, b) : null, null));
		}
		return new ClassType(chosen, List.copyOf(arguments));
	}

	/**
	 * What two different type arguments are both under, wildcards by their upper bounds,
	 * or {@code null} for {@code Object}.
	 */
	private @Nullable JavaType bound(JavaType a, JavaType b) {
		JavaType left = a instanceof Wildcard wildcard ? wildcard.upper() : a;
		JavaType right = b instanceof Wildcard wildcard ? wildcard.upper() : b;
		JavaType shared = left == null || right == null ? this.object : lub(left, right, false);
		return shared.equals(this.object) ? null : shared;
	}

	/**
	 * The type a value of a static type has when it is an instance of a class: the class
	 * with the arguments the static type settles -- a wildcard of it where the class
	 * hands its own parameter on: a {@code Collection<? extends T>} that is a
	 * {@code List} is a {@code List<? extends T>} --, {@code ?} for each it does not.
	 * What a pattern naming a parameterized class with no argument binds, and what a
	 * sealed type's permitted class is under one of its parameterizations.
	 */
	ClassType refine(JavaClass declaration, JavaType from) {
		List<TypeParameter> parameters = declaration.allTypeParameters();
		if (parameters.isEmpty()) {
			return new ClassType(declaration, List.of());
		}
		ClassType self = declaration.self();
		Inference inference = new Inference(parameters);
		Map<TypeParameter, JavaType> wildcards = new HashMap<>();
		// a variable's bound as it is written: each capture of it would be another type
		JavaType source = from;
		while (source instanceof Variable variable) {
			source = variable.parameter().bounds.isEmpty() ? this.object : variable.parameter().bounds.get(0);
		}
		if (source instanceof ClassType named && !named.arguments().isEmpty()) {
			ClassType above = asSuper(self, named.declaration());
			if (above != null && above.arguments().size() == named.arguments().size()) {
				for (int i = 0; i < named.arguments().size(); i++) {
					if (!(named.arguments().get(i) instanceof Wildcard)) {
						inference.same(above.arguments().get(i), named.arguments().get(i));
					}
					else if (above.arguments().get(i) instanceof Variable handed) {
						wildcards.putIfAbsent(handed.parameter(), named.arguments().get(i));
					}
				}
			}
		}
		List<JavaType> arguments = new ArrayList<>();
		for (TypeParameter parameter : parameters) {
			JavaType found = inference.resolved(parameter);
			arguments.add(found != null ? found : wildcards.getOrDefault(parameter, new Wildcard(null, null)));
		}
		return new ClassType(declaration, List.copyOf(arguments));
	}

	/**
	 * Whether no value of a type is of a class under it, by the type arguments (JLS
	 * 14.11.1.1): with {@code BoolLiteral implements Expr<Boolean>}, none of an
	 * {@code Expr<Integer>} is a {@code BoolLiteral}.
	 */
	boolean excludes(ClassType type, JavaClass declaration) {
		ClassType above = asSuper(declaration.self(), type.declaration());
		if (above == null || above.arguments().size() != type.arguments().size()) {
			return false;
		}
		Set<TypeParameter> own = new HashSet<>(declaration.allTypeParameters());
		Map<TypeParameter, JavaType> found = new HashMap<>();
		for (int i = 0; i < above.arguments().size(); i++) {
			if (!hands(above.arguments().get(i), type.arguments().get(i), own, found)) {
				return true;
			}
		}
		for (Map.Entry<TypeParameter, JavaType> entry : found.entrySet()) {
			for (JavaType bound : entry.getKey().bounds) {
				JavaType given = entry.getValue();
				JavaType known = substitute(bound, found);
				if (given instanceof Wildcard ? distinct(given, new Wildcard(bound, null))
						: !mentions(known, own) && !isSubtype(given, known)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Whether what a class hands its superclass can be a type argument, its own
	 * parameters being any types, each one type: {@code Same<A>} implementing
	 * {@code Q<A, A>} is no {@code Q<String, Integer>}.
	 * @param found what the parameters are then
	 */
	private boolean hands(JavaType handed, JavaType argument, Set<TypeParameter> own,
			Map<TypeParameter, JavaType> found) {
		if (handed instanceof Variable variable && own.contains(variable.parameter())) {
			JavaType before = found.putIfAbsent(variable.parameter(), argument);
			return before == null || (before instanceof Wildcard && argument instanceof Wildcard
					? !distinct(before, argument) : before.equals(argument));
		}
		if (mentions(handed, own) && !(argument instanceof Wildcard)) {
			if (handed instanceof ArrayType array) {
				return argument instanceof ArrayType given && hands(array.element(), given.element(), own, found);
			}
			return handed instanceof ClassType named && argument instanceof ClassType given
					&& named.declaration() == given.declaration()
					&& named.arguments().size() == given.arguments().size()
					&& IntStream.range(0, named.arguments().size())
						.allMatch(i -> hands(named.arguments().get(i), given.arguments().get(i), own, found));
		}
		if (!own.isEmpty() && argument instanceof Variable) {
			// inferred: only a class with no parameter is asked whether a cast is one
			return handed.equals(argument);
		}
		return !distinct(handed, argument) && (!(argument instanceof Wildcard || argument instanceof Variable)
				|| isSubtype(erased(handed), erased(argument)));
	}

	/** Whether two type arguments are provably distinct (JLS 4.5.1). */
	private boolean distinct(JavaType a, JavaType b) {
		if (!(a instanceof Wildcard || a instanceof Variable || b instanceof Wildcard || b instanceof Variable)) {
			if (a instanceof ClassType left && b instanceof ClassType right) {
				return left.declaration() != right.declaration() || distinctArguments(left, right);
			}
			return !(a instanceof ArrayType left && b instanceof ArrayType right) ? !a.equals(b)
					: distinct(left.element(), right.element());
		}
		if (isAbove(a, b) || isAbove(b, a)) {
			return true;
		}
		JavaType left = a instanceof Wildcard wildcard && wildcard.upper() != null ? wildcard.upper() : a;
		JavaType right = b instanceof Wildcard wildcard && wildcard.upper() != null ? wildcard.upper() : b;
		boolean under = isSubtype(erased(left), erased(right));
		if (!under && !isSubtype(erased(right), erased(left))) {
			return true;
		}
		return (under ? left : right) instanceof ClassType narrow && (under ? right : left) instanceof ClassType wide
				&& asSuper(narrow, wide.declaration()) instanceof ClassType above && distinctArguments(above, wide);
	}

	/** Whether a {@code ? super T} is no type another argument can be. */
	private boolean isAbove(JavaType a, JavaType b) {
		return a instanceof Wildcard wildcard && wildcard.lower() != null
				&& !isSubtype(erased(wildcard.lower()), erased(b));
	}

	private boolean distinctArguments(ClassType left, ClassType right) {
		return IntStream.range(0, Math.min(left.arguments().size(), right.arguments().size()))
			.anyMatch(i -> distinct(left.arguments().get(i), right.arguments().get(i)));
	}

	// ---- inference

	/**
	 * What the arguments of one call, and the type its value is wanted as, say about the
	 * type parameters the call has to find: the types each is, is above and is under.
	 */
	final class Inference {

		final Set<TypeParameter> variables = new LinkedHashSet<>();

		private final Map<TypeParameter, JavaType> exact = new HashMap<>();

		private final Map<TypeParameter, List<JavaType>> lower = new HashMap<>();

		private final Map<TypeParameter, List<JavaType>> upper = new HashMap<>();

		/**
		 * What the type parameters of the class of the method are on the type it is
		 * called on: {@code <U extends S>} of {@code Junction<S>.and}, called on a
		 * {@code Junction<Method>}, is under {@code Method}.
		 */
		private final Map<TypeParameter, JavaType> site;

		Inference(List<TypeParameter> variables) {
			this(variables, Map.of());
		}

		Inference(List<TypeParameter> variables, Map<TypeParameter, JavaType> site) {
			this.variables.addAll(variables);
			this.site = site;
		}

		/** What the parameters are found to be, and the class's on the type called on. */
		private Map<TypeParameter, JavaType> withSite(Map<TypeParameter, JavaType> found) {
			if (this.site.isEmpty()) {
				return found;
			}
			Map<TypeParameter, JavaType> all = new HashMap<>(this.site);
			all.putAll(found);
			return all;
		}

		/** The bounds a parameter is declared with, read on the type called on. */
		private List<JavaType> bounds(TypeParameter parameter) {
			if (this.site.isEmpty()) {
				return parameter.bounds;
			}
			List<JavaType> bounds = new ArrayList<>();
			for (JavaType bound : parameter.bounds) {
				bounds.add(substitute(bound, this.site));
			}
			return bounds;
		}

		private boolean isVariable(JavaType type) {
			return type instanceof Variable variable && this.variables.contains(variable.parameter());
		}

		private JavaType boxed(JavaType type) {
			return type instanceof Primitive primitive && primitive != Primitive.VOID
					? JavaIntrinsics.boxed(primitive, JavaTypes.this.classes) : type;
		}

		void exactly(TypeParameter parameter, JavaType type) {
			this.exact.putIfAbsent(parameter, type);
		}

		/** A value of a type is given where a formal type is wanted. */
		void lowerBound(JavaType formal, JavaType actual) {
			lowerBound(formal, actual, true);
		}

		/**
		 * A value of a type is given where a formal type is wanted.
		 * @param captured whether the wildcards of the value's type are types of their
		 * own: not those of an array's element type, so that a wildcard meets a wildcard
		 */
		private void lowerBound(JavaType formal, JavaType actual, boolean captured) {
			if (isOpen(actual) && ((Variable) actual).parameter().lower != null) {
				actual = java.util.Objects.requireNonNull(((Variable) actual).parameter().lower);
			}
			if (actual == JavaType.Null.NULL || actual == Primitive.VOID || isOpen(actual)) {
				return;
			}
			actual = boxed(actual);
			if (formal instanceof Variable variable && this.variables.contains(variable.parameter())) {
				this.lower.computeIfAbsent(variable.parameter(), key -> new ArrayList<>()).add(actual);
			}
			else if (formal instanceof ClassType wanted && !wanted.arguments().isEmpty()) {
				JavaType source = captured && actual instanceof ClassType named ? capture(named) : actual;
				ClassType above = asSuper(source, wanted.declaration());
				if (above == null || above.arguments().size() != wanted.arguments().size()) {
					return;
				}
				// a variable the call that gave the value left open, where a parameter
				// stands in the formal type, is that parameter wherever else the value's
				// type names it: toList() given for Collector<T, A, R> makes R a List<T>,
				// identity() given for Function<? super T, ? extends U> gives U a T
				Map<TypeParameter, JavaType> tied = new HashMap<>();
				for (int i = 0; i < wanted.arguments().size(); i++) {
					tie(wanted.arguments().get(i), above.arguments().get(i), tied);
				}
				for (int i = 0; i < wanted.arguments().size(); i++) {
					JavaType given = above.arguments().get(i);
					JavaType at = wanted.arguments().get(i);
					JavaType known = isOpen(given) ? tied.get(((Variable) given).parameter()) : null;
					// the variable may be what stands here itself
					boolean other = known != null && (at instanceof Wildcard wildcard ? wildcard.upper() != null
							: isVariable(at) && !known.equals(at));
					argument(at, isOpen(given) && !other ? given : substitute(given, tied));
				}
			}
			else if (formal instanceof ArrayType wanted && actual instanceof ArrayType given
					&& given.element().isReference()) {
				lowerBound(wanted.element(), given.element(), false);
			}
		}

		/**
		 * Notes each open variable of a given type that stands where the formal type has
		 * one of the parameters this inference finds.
		 */
		private void tie(JavaType formal, JavaType given, Map<TypeParameter, JavaType> tied) {
			if (isVariable(formal) && isOpen(given)) {
				tied.putIfAbsent(((Variable) given).parameter(), formal);
				if (((Variable) given).parameter().lower != null) {
					// at least the type it found
					same(formal, given);
				}
			}
			else if (formal instanceof Wildcard wildcard && wildcard.lower() != null && isVariable(wildcard.lower())
					&& isOpen(given)) {
				// above the parameter: the parameter is the least it can be
				tied.putIfAbsent(((Variable) given).parameter(), wildcard.lower());
			}
			else if (isOpen(given)
					&& (formal instanceof Wildcard wildcard ? wildcard.lower() : formal) instanceof JavaType type
					&& settles((Variable) given, type)) {
				// a type stands there: toList() given to the collect of a Stream<String>
				// is a list of a type above String
				TypeParameter parameter = ((Variable) given).parameter();
				tied.putIfAbsent(parameter, formal instanceof Wildcard ? open(parameter, Map.of(), type) : type);
			}
			else if (formal instanceof ClassType wanted && given instanceof ClassType named
					&& wanted.declaration() == named.declaration()
					&& wanted.arguments().size() == named.arguments().size()) {
				for (int i = 0; i < wanted.arguments().size(); i++) {
					tie(wanted.arguments().get(i), named.arguments().get(i), tied);
				}
			}
		}

		/** Whether a type that stands where an open variable does is one it may be. */
		private boolean settles(Variable open, JavaType type) {
			JavaType least = open.parameter().lower;
			return !mentions(type, this.variables) && !isOpen(type) && (least == null || isSubtype(least, type));
		}

		/** A formal type argument takes a given one. */
		private void argument(JavaType formal, JavaType given) {
			if (!(formal instanceof Wildcard wildcard)) {
				same(formal, given);
				return;
			}
			if (wildcard.upper() != null) {
				JavaType inside = given instanceof Wildcard inner ? inner.upper() : given;
				if (inside != null) {
					lowerBound(wildcard.upper(), inside);
				}
			}
			if (wildcard.lower() != null) {
				JavaType inside = given instanceof Wildcard inner ? inner.lower() : given;
				if (inside != null) {
					upperBound(wildcard.lower(), inside);
				}
			}
		}

		/** A formal type and a given one are one type. */
		void same(JavaType formal, JavaType given) {
			if (isOpen(given)) {
				// at least the type it found
				JavaType found = ((Variable) given).parameter().lower;
				if (found != null) {
					lowerBound(formal, found);
				}
				return;
			}
			if (given instanceof Wildcard || (isVariable(formal) && given.equals(formal))) {
				return;
			}
			if (formal instanceof Variable variable && this.variables.contains(variable.parameter())) {
				this.exact.putIfAbsent(variable.parameter(), given);
			}
			else if (formal instanceof ClassType wanted && given instanceof ClassType named
					&& wanted.declaration() == named.declaration()
					&& wanted.arguments().size() == named.arguments().size()) {
				for (int i = 0; i < wanted.arguments().size(); i++) {
					JavaType inner = wanted.arguments().get(i);
					JavaType other = named.arguments().get(i);
					if (inner instanceof Wildcard mine && other instanceof Wildcard theirs) {
						if (mine.upper() != null && theirs.upper() != null) {
							same(mine.upper(), theirs.upper());
						}
						if (mine.lower() != null && theirs.lower() != null) {
							same(mine.lower(), theirs.lower());
						}
					}
					else if (!(inner instanceof Wildcard)) {
						same(inner, other);
					}
				}
			}
			else if (formal instanceof ArrayType wanted && given instanceof ArrayType array) {
				same(wanted.element(), array.element());
			}
		}

		/** A value of a formal type is wanted as a type: a call's value as its target. */
		void upperBound(JavaType formal, JavaType target) {
			if (isOpen(target) || target == Primitive.VOID) {
				return;
			}
			if (formal instanceof Variable variable && this.variables.contains(variable.parameter())) {
				this.upper.computeIfAbsent(variable.parameter(), key -> new ArrayList<>()).add(boxed(target));
			}
			else if (formal instanceof ClassType made && !made.arguments().isEmpty()
					&& target instanceof ClassType wanted && !wanted.arguments().isEmpty()) {
				ClassType above = asSuper(made, wanted.declaration());
				if (above == null || above.arguments().size() != wanted.arguments().size()) {
					return;
				}
				for (int i = 0; i < wanted.arguments().size(); i++) {
					JavaType inner = above.arguments().get(i);
					if (wanted.arguments().get(i) instanceof Wildcard wildcard) {
						if (wildcard.upper() != null) {
							upperBound(inner, wildcard.upper());
						}
						if (wildcard.lower() != null) {
							lowerBound(inner, wildcard.lower());
						}
					}
					else {
						same(inner, wanted.arguments().get(i));
					}
				}
			}
			else if (formal instanceof ArrayType made && target instanceof ArrayType wanted) {
				upperBound(made.element(), wanted.element());
			}
		}

		private boolean incorporated;

		/**
		 * What a value given for a parameter says through the bound the parameter is
		 * declared with: a {@code Leaf} given for {@code T extends Comparable<T>}, where
		 * {@code Leaf} is a {@code Comparable<Node>}, makes {@code T} a {@code Node}.
		 */
		private void incorporate() {
			incorporateExact();
			if (this.incorporated) {
				return;
			}
			this.incorporated = true;
			for (TypeParameter parameter : this.variables) {
				List<JavaType> given = this.lower.get(parameter);
				if (given == null) {
					continue;
				}
				for (JavaType bound : bounds(parameter)) {
					if (bound instanceof ClassType && mentions(bound, this.variables)) {
						for (JavaType type : List.copyOf(given)) {
							lowerBound(bound, type);
						}
					}
				}
			}
		}

		private final Set<TypeParameter> incorporatedExact = new HashSet<>();

		/**
		 * What the type a parameter has to be says through the bound the parameter is
		 * declared with: {@code M extends Map<K, D>} found to be a
		 * {@code Map<String, Long>} makes {@code K} a {@code String}. Said once for each
		 * parameter, when its type is found, which the type a call's value is wanted as
		 * may be the first to say.
		 */
		private void incorporateExact() {
			for (TypeParameter parameter : this.variables) {
				JavaType exact = this.exact.get(parameter);
				if (exact == null || mentions(exact, this.variables) || !this.incorporatedExact.add(parameter)) {
					continue;
				}
				for (JavaType bound : bounds(parameter)) {
					if (bound instanceof ClassType && mentions(bound, this.variables)) {
						lowerBound(bound, exact);
					}
				}
			}
		}

		/**
		 * A parameter's declared bound naming the others, where they are found: the type
		 * a value made for the parameter with {@code <>} is wanted as -- {@code C extends
		 * Collection<T>} of {@code toCollection(LinkedHashSet::new)}, {@code T} found --;
		 * {@code null} where no such bound names only parameters found.
		 */
		@Nullable JavaType foundBound(TypeParameter parameter) {
			return foundBound(parameter, false);
		}

		/**
		 * {@link #foundBound(TypeParameter)}.
		 * @param partly whether a bound naming one parameter found is enough, the others
		 * left open in it: nothing is still to come to say what they are
		 */
		@Nullable JavaType foundBound(TypeParameter parameter, boolean partly) {
			Map<TypeParameter, JavaType> found = null;
			for (JavaType bound : bounds(parameter)) {
				if (bound instanceof ClassType && mentions(bound, this.variables)) {
					found = found != null ? found : solution(false);
					JavaType known = substitute(bound, found);
					if (!mentions(known, this.variables)) {
						return known;
					}
					if (partly && mentions(bound, found.keySet())) {
						Map<TypeParameter, JavaType> open = new HashMap<>(found);
						for (TypeParameter other : this.variables) {
							open.computeIfAbsent(other, key -> open(key, Map.of(), null));
						}
						return substitute(bound, open);
					}
				}
			}
			return null;
		}

		/**
		 * The type an argument that waited is wanted as: for a parameter of the call
		 * itself the type it is wanted under, not what an argument before it was --
		 * {@code List.of(new Task<>(() -> 1), new Task<>(() -> 2))} given for a
		 * {@code List<? extends Task<? extends Number>>}.
		 */
		JavaType wanted(JavaType formal) {
			if (formal instanceof Variable variable && isVariable(formal)
					&& !this.exact.containsKey(variable.parameter()) && this.lower.containsKey(variable.parameter())) {
				List<JavaType> upper = this.upper.getOrDefault(variable.parameter(), List.of());
				if (upper.size() == 1 && !mentions(upper.get(0), this.variables)) {
					return upper.get(0);
				}
			}
			return substitute(formal, solution(true));
		}

		private boolean unsettled;

		/** A parameter nothing was said of is taken for a type a lambda needs. */
		void byDefault(TypeParameter parameter, JavaType type) {
			exactly(parameter, type);
			this.unsettled = true;
		}

		/** Notes what a lambda, its body about to be lowered, takes. */
		void taken(List<JavaType> types) {
			for (TypeParameter parameter : this.variables) {
				this.unsettled |= types.stream().anyMatch(type -> mentions(type, Set.of(parameter)))
						&& isLoose(parameter, new HashSet<>());
			}
		}

		/**
		 * Whether all that is known of a parameter is that it is under what a
		 * {@code ? super T} takes, itself or through another: {@code T} and {@code U} of
		 * {@code toMap(key, Function.identity(), ..)} given a
		 * {@code Function<? super T, K>}.
		 */
		private boolean isLoose(TypeParameter parameter, Set<TypeParameter> asked) {
			if (!asked.add(parameter)) {
				return false;
			}
			JavaType exact = this.exact.get(parameter);
			if (exact != null) {
				return this.variables.stream()
					.anyMatch(other -> mentions(exact, Set.of(other)) && isLoose(other, asked));
			}
			List<JavaType> lower = this.lower.get(parameter);
			if (lower != null) {
				return lower.stream()
					.allMatch(type -> isVariable(type) && isLoose(((Variable) type).parameter(), asked));
			}
			List<JavaType> upper = this.upper.get(parameter);
			return upper != null && upper.stream()
				.allMatch(type -> type instanceof Variable capture && capture.parameter().lower != null);
		}

		/**
		 * Whether a type was settled on that names a parameter nothing was said of, or no
		 * more than what it is under: a lambda took it for an {@code Object}, or the
		 * value made for {@code C extends Collection<T>} holds a {@code T} not found.
		 * What the call is given to may say.
		 */
		boolean unsettled() {
			if (this.unsettled) {
				return true;
			}
			for (TypeParameter parameter : this.variables) {
				if (isFree(parameter) || isLoose(parameter, new HashSet<>())) {
					Set<TypeParameter> only = Set.of(parameter);
					for (TypeParameter other : this.variables) {
						if (!isFree(other) && other.bounds.stream().anyMatch(bound -> mentions(bound, only))) {
							return true;
						}
					}
				}
			}
			return false;
		}

		/**
		 * Whether a type is a parameter nothing was said of whose bound names another
		 * such: the {@code M extends Map<K, D>} a {@code Supplier<M>} makes.
		 */
		boolean boundUnfound(JavaType type) {
			return type instanceof Variable variable && isVariable(type) && isFree(variable.parameter())
					&& bounds(variable.parameter()).stream().anyMatch(bound -> mentions(bound, this.variables))
					&& foundBound(variable.parameter()) == null;
		}

		/** Whether nothing was said of a parameter. */
		boolean isFree(TypeParameter parameter) {
			return resolved(parameter) == null;
		}

		/**
		 * What the parameters are found to be, without those a function returns, does not
		 * take, and may still say something of by what its body gives: the ones values
		 * were given for, or a type they are wanted under.
		 * @return {@code null} where the function returns no such parameter
		 */
		@Nullable Map<TypeParameter, JavaType> returning(Map<TypeParameter, JavaType> found, JavaType returned,
				List<JavaType> taken) {
			Map<TypeParameter, JavaType> open = new HashMap<>(found);
			for (TypeParameter parameter : found.keySet()) {
				Set<TypeParameter> only = Set.of(parameter);
				if (!this.exact.containsKey(parameter) && mentions(returned, only)
						&& taken.stream().noneMatch(type -> mentions(type, only))) {
					open.remove(parameter);
				}
			}
			return open.size() == found.size() ? null : open;
		}

		/**
		 * The type a parameter is found to be: the one it has to be, else the least type
		 * above every value given for it, else the type it is wanted under; {@code null}
		 * when nothing was said of it.
		 */
		@Nullable JavaType resolved(TypeParameter parameter) {
			return resolved(parameter, new HashSet<>());
		}

		/**
		 * {@link #resolved(TypeParameter)}, a value given that is another parameter of
		 * this inference read as what that one is found to be.
		 * @param asked the parameters whose types are being found, which one found
		 * through another does not ask again
		 */
		private @Nullable JavaType resolved(TypeParameter parameter, Set<TypeParameter> asked) {
			asked.add(parameter);
			JavaType exact = this.exact.get(parameter);
			if (exact != null) {
				return !isVariable(exact) ? exact : asked.contains(((Variable) exact).parameter()) ? null
						: resolved(((Variable) exact).parameter(), asked);
			}
			List<JavaType> lower = this.lower.get(parameter);
			if (lower != null) {
				JavaType least = null;
				for (JavaType type : lower) {
					JavaType given = isVariable(type) && !asked.contains(((Variable) type).parameter())
							? resolved(((Variable) type).parameter(), asked) : isVariable(type) ? null : type;
					if (given != null && !isOpen(given)) {
						least = least == null ? given : lub(least, given);
					}
				}
				if (least != null) {
					return least;
				}
			}
			List<JavaType> upper = this.upper.get(parameter);
			if (upper != null) {
				// the bounds it is declared with are upper bounds too (JLS 18.1.3): under
				// an Object and its declared Number, it is a Number (JLS 18.4)
				List<JavaType> above = new ArrayList<>(upper);
				for (JavaType bound : bounds(parameter)) {
					if (!mentions(bound, this.variables)) {
						above.add(bound);
					}
				}
				for (JavaType candidate : above) {
					if (!isVariable(candidate) && above.stream().allMatch(other -> isSubtype(candidate, other))) {
						return candidate;
					}
				}
				// under captures of {@code ? super T} is what they are above: T
				for (JavaType candidate : upper) {
					JavaType below = candidate instanceof Variable capture ? capture.parameter().lower : null;
					if (below != null && !isVariable(below)
							&& upper.stream().allMatch(other -> isSubtype(below, other))) {
						return below;
					}
				}
				for (JavaType candidate : upper) {
					if (!isVariable(candidate)) {
						return candidate;
					}
				}
			}
			return null;
		}

		/**
		 * What each parameter is found to be.
		 * @param open whether a parameter nothing was said of is left open; it is left as
		 * itself otherwise, for what is still to come to say
		 */
		Map<TypeParameter, JavaType> solution(boolean open) {
			return solution(open, false);
		}

		/**
		 * What each parameter is found to be.
		 * @param open whether a parameter nothing was said of is left open
		 * @param flexible whether a parameter only the call's own arguments say something
		 * of is left open: above the type of the values given for it, or, where they only
		 * say what it is under, as any type -- the call is an argument of another, which
		 * may need a type above or one its target says
		 */
		Map<TypeParameter, JavaType> solution(boolean open, boolean flexible) {
			if (open) {
				incorporate();
			}
			Map<TypeParameter, JavaType> found = new LinkedHashMap<>();
			for (TypeParameter parameter : this.variables) {
				JavaType type = resolved(parameter);
				if (type != null) {
					found.put(parameter, type);
				}
			}
			// what one parameter is found to be may name another
			for (int round = 0; round < 3; round++) {
				for (Map.Entry<TypeParameter, JavaType> entry : found.entrySet()) {
					entry.setValue(substitute(entry.getValue(), found));
				}
			}
			if (open) {
				for (TypeParameter parameter : this.variables) {
					JavaType type = found.get(parameter);
					if (type == null || flexible && isLoose(parameter, new HashSet<>())) {
						// with no value given, what it is under (an accessor taking ?
						// super X) leaves it any type to the outer call. Another
						// parameter nothing was said of, or at least one: that one, as K
						// is T in groupingBy(Function.identity(), counting())
						List<JavaType> given = this.lower.getOrDefault(parameter, List.of());
						JavaType known = this.exact.containsKey(parameter) ? this.exact.get(parameter)
								: given.size() == 1 ? given.get(0) : null;
						JavaType shared = known instanceof Variable other && isVariable(other)
								? found.get(other.parameter()) : null;
						found.put(parameter,
								shared != null && isOpen(shared) ? shared : open(parameter, withSite(found), null));
					}
					else if (flexible && !this.exact.containsKey(parameter) && !isOpen(type)) {
						// above the values given
						found.put(parameter,
								open(parameter, withSite(found), this.lower.containsKey(parameter) ? type : null));
					}
				}
				if (flexible) {
					// a type made of one left open is open there too: the List<U> of
					// mapping(f, toList())
					for (Map.Entry<TypeParameter, JavaType> entry : this.exact.entrySet()) {
						if (mentions(entry.getValue(), this.variables) && !isVariable(entry.getValue())) {
							found.computeIfPresent(entry.getKey(), (key, type) -> substitute(entry.getValue(), found));
						}
					}
				}
			}
			return found;
		}

		/**
		 * The parameter whose bounds no one type satisfies, or {@code null}: a value
		 * given for it is not the type it has to be, or the type found for it is not
		 * under a type it is wanted under.
		 */
		@Nullable TypeParameter conflict(Map<TypeParameter, JavaType> found) {
			for (TypeParameter parameter : this.variables) {
				JavaType type = found.get(parameter);
				if (type == null || isOpen(type)) {
					continue;
				}
				JavaType exact = this.exact.get(parameter);
				for (JavaType given : this.lower.getOrDefault(parameter, List.of())) {
					if (exact != null && !mentions(exact, this.variables) && !mentions(given, this.variables)
							&& !isSubtype(given, exact)) {
						return parameter;
					}
				}
				for (JavaType wanted : this.upper.getOrDefault(parameter, List.of())) {
					if (mentions(wanted, this.variables)) {
						continue;
					}
					if (!isSubtype(type, wanted)) {
						return parameter;
					}
					// the type found may be one an open variable makes fit where another
					// value given is not
					for (JavaType given : this.lower.getOrDefault(parameter, List.of())) {
						if (!mentions(given, this.variables) && !isSubtype(given, wanted)) {
							return parameter;
						}
					}
				}
			}
			return null;
		}

		/**
		 * How many types the values given for a parameter are of, a type holding an open
		 * variable not counted.
		 */
		int given(TypeParameter parameter) {
			List<JavaType> distinct = new ArrayList<>();
			for (JavaType type : this.lower.getOrDefault(parameter, List.of())) {
				if (!holdsOpen(type) && distinct.stream().noneMatch(known -> known.equals(type))) {
					distinct.add(type);
				}
			}
			return distinct.size();
		}

		/**
		 * Whether each parameter found is within the bounds it is declared with.
		 */
		boolean withinBounds(Map<TypeParameter, JavaType> found) {
			for (TypeParameter parameter : this.variables) {
				JavaType type = found.get(parameter);
				if (type == null || isOpen(type)) {
					continue;
				}
				for (JavaType bound : bounds(parameter)) {
					JavaType wanted = substitute(bound, found);
					if (!mentions(wanted, this.variables) && !isSubtype(type, wanted)) {
						return false;
					}
				}
			}
			return true;
		}

		/**
		 * Whether a type found is under a declared bound only by the unchecked conversion
		 * of a raw type: a {@code CAP#1} of {@code ? extends Enum} under {@code Enum<E>},
		 * which makes the call one a compiler applies unchecked (JLS 18.5.2).
		 */
		boolean uncheckedWithin(Map<TypeParameter, JavaType> found) {
			for (TypeParameter parameter : this.variables) {
				JavaType type = found.get(parameter);
				if (type == null || isOpen(type)) {
					continue;
				}
				for (JavaType bound : bounds(parameter)) {
					if (substitute(bound, found) instanceof ClassType wanted && !wanted.arguments().isEmpty()
							&& !mentions(wanted, this.variables)) {
						ClassType above = asSuper(type, wanted.declaration());
						if (above != null && isRaw(above)) {
							return true;
						}
					}
				}
			}
			return false;
		}

	}

}
