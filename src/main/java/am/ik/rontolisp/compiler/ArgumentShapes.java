package am.ik.rontolisp.compiler;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispRatio;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.AssignedVariables;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * The one predicate behind "a {@code typecase} clause whose type this argument cannot
 * have is dead": a lattice of what a form says about its value, and the test asking
 * whether a value of that shape could satisfy a type specifier. What the forms of a
 * program say is {@link ProgramShapes}'.
 *
 * <p>
 * Two analyses read it and they must agree, which is why it is here rather than inside
 * either: {@link NoWasiLoadPathRefusals} uses it to keep a build line off a branch no
 * reaching call can take, and {@link DeadTypeBranchPruner} uses it to take that branch
 * out of the program so the tree-shaker stops paying for it. Both symptoms are one
 * blindness -- clack's {@code clackup} dispatches on whether it was handed a pathname or
 * a function, and a reactor only ever hands it a function, so the file loader behind the
 * pathname clause is statically reachable and dynamically dead.
 *
 * <p>
 * <strong>Every approximation leans the same way</strong>: {@link #maySatisfy} answers
 * "yes, possibly" whenever it is not certain of the answer, so an unknown shape, an
 * unrecognized type name, a {@code (satisfies ...)} and a user {@code deftype} all keep
 * their branch. A wrong "no" is a branch deleted out of a live program (and, in the
 * refusals pass, a refusal never named) -- the failure mode both callers exist to prevent
 * -- while a wrong "yes" only costs what the state before this class cost anyway.
 */
public final class ArgumentShapes {

	private ArgumentShapes() {
	}

	/**
	 * One kind of value the type tests here tell apart.
	 */
	private enum Kind {

		/** {@code #'f} or a {@code (lambda ...)}. */
		FUNCTION,
		/** A string. */
		STRING,
		/** An integer (fixnum or bignum). */
		INTEGER,
		/** A float. */
		FLOAT,
		/** A ratio. */
		RATIO,
		/** A character. */
		CHARACTER,
		/** A symbol that is neither a keyword nor {@code nil}/{@code t}. */
		SYMBOL,
		/** A keyword. */
		KEYWORD,
		/** {@code t}. */
		TRUE,
		/** {@code nil} -- the empty list AND the false value AND a symbol. */
		NULL,
		/** A non-empty list. */
		CONS,
		/**
		 * A rank-1 non-string, non-bit array: the result of a {@code (make-array n ...)}
		 * whose element type is numeric or unstated, of {@code (vector ...)}, or of a
		 * {@code subseq}/{@code copy-seq} over a value already of this kind. Strings and
		 * bit vectors are deliberately NOT this kind -- each has type memberships this
		 * one must not claim ({@code string}) or rule out ({@code bit-vector}).
		 */
		VECTOR,
		/**
		 * {@code (make-instance 'some-class)}: an instance of a class this lattice has no
		 * point for. It is a kind rather than {@code UNKNOWN} because the instance TYPES
		 * are mutually exclusive -- a ningle app is not a pathname, which is an instance
		 * of its own fixed layout here -- while any name this class does not decide (the
		 * class itself, its superclasses) stays satisfiable.
		 */
		INSTANCE

	}

	/**
	 * What can be said about a value: the kinds it is one of, or {@link #UNKNOWN}. Two
	 * further facts serve {@link ProgramShapes} alone: what a function among them may be,
	 * and what a list among them holds.
	 */
	public static final class Shape {

		/** Nothing is known: satisfies every type. */
		public static final Shape UNKNOWN = new Shape(-1, null, null);

		/** A function. */
		public static final Shape FUNCTION = of(Kind.FUNCTION);

		/** A string. */
		public static final Shape STRING = of(Kind.STRING);

		/** An integer. */
		public static final Shape INTEGER = of(Kind.INTEGER);

		/** A float. */
		public static final Shape FLOAT = of(Kind.FLOAT);

		/** A ratio. */
		public static final Shape RATIO = of(Kind.RATIO);

		/** A character. */
		public static final Shape CHARACTER = of(Kind.CHARACTER);

		/** A symbol that is neither a keyword nor {@code nil}/{@code t}. */
		public static final Shape SYMBOL = of(Kind.SYMBOL);

		/** A keyword. */
		public static final Shape KEYWORD = of(Kind.KEYWORD);

		/** {@code t}. */
		public static final Shape TRUE = of(Kind.TRUE);

		/** {@code nil}. */
		public static final Shape NULL = of(Kind.NULL);

		/** A non-empty list. */
		public static final Shape CONS = of(Kind.CONS);

		/** A rank-1 non-string, non-bit array. */
		public static final Shape VECTOR = of(Kind.VECTOR);

		/** An instance of a class this lattice has no kind for. */
		public static final Shape INSTANCE = of(Kind.INSTANCE);

		/** A symbol of any kind, {@code nil}, {@code t} and a keyword included. */
		static final Shape ANY_SYMBOL = new Shape(SYMBOL.kinds | KEYWORD.kinds | TRUE.kinds | NULL.kinds, null, null);

		/** The value of a form that never returns one. */
		static final Shape NONE = new Shape(0, null, null);

		/** The kinds, a bit each; -1 where the value may be of none of them. */
		private final int kinds;

		/** What a function or a function's name may be, null where nothing says. */
		private final @Nullable Set<Callee> callees;

		/** What a list holds, null where nothing says. */
		private final @Nullable Shape elements;

		private Shape(int kinds, @Nullable Set<Callee> callees, @Nullable Shape elements) {
			this.kinds = kinds;
			this.callees = callees;
			this.elements = elements;
		}

		private static Shape of(Kind kind) {
			return new Shape(1 << kind.ordinal(), null, null);
		}

		/** A value of this shape that calls one of these. */
		Shape calling(Set<Callee> callees) {
			return new Shape(this.kinds, callees, this.elements);
		}

		/** A list of this shape that holds values of another. */
		Shape holding(Shape elements) {
			return new Shape(this.kinds, this.callees, elements);
		}

		/** What calling the value calls, null where nothing says. */
		@Nullable Set<Callee> callees() {
			return (this.kinds & ~(FUNCTION.kinds | SYMBOL.kinds)) == 0 ? this.callees : null;
		}

		/** The symbols the value is one of, null where nothing says. */
		@Nullable Set<Callee> symbols() {
			return (this.kinds & ~ANY_SYMBOL.kinds) == 0 ? this.callees : null;
		}

		/** What the elements of the value are, {@link #UNKNOWN} where nothing says. */
		Shape elements() {
			if (this == UNKNOWN || (this.kinds & ~(CONS.kinds | NULL.kinds)) != 0) {
				return UNKNOWN;
			}
			if (this.kinds == NULL.kinds) {
				return NONE;
			}
			return this.elements == null ? UNKNOWN : this.elements;
		}

		/** Whether a value of this shape can be one of the other. */
		boolean mayBe(Shape other) {
			return (this.kinds & other.kinds) != 0;
		}

		/** Whether every value of the other shape is one of this. */
		boolean covers(Shape other) {
			return this == UNKNOWN || other != UNKNOWN && (other.kinds & ~this.kinds) == 0;
		}

		/** This shape without the kinds of another. */
		Shape without(Shape other) {
			return this == UNKNOWN ? this : new Shape(this.kinds & ~other.kinds, this.callees, this.elements);
		}

		/** This shape with nothing said of what a list holds. */
		Shape withoutElements() {
			return this.elements == null ? this : new Shape(this.kinds, this.callees, null);
		}

		/** The kinds alone. */
		Shape kindsOnly() {
			return this.callees == null && this.elements == null ? this : new Shape(this.kinds, null, null);
		}

		@Override
		public boolean equals(@Nullable Object other) {
			return this == other || other instanceof Shape shape && this.kinds == shape.kinds
					&& Objects.equals(this.callees, shape.callees) && Objects.equals(this.elements, shape.elements);
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.kinds, this.callees, this.elements);
		}

		@Override
		public String toString() {
			if (this == UNKNOWN) {
				return "UNKNOWN";
			}
			StringJoiner joiner = new StringJoiner("|");
			for (Kind kind : Kind.values()) {
				if ((this.kinds & 1 << kind.ordinal()) != 0) {
					joiner.add(kind.name());
				}
			}
			return joiner.toString();
		}

	}

	/**
	 * What a function value calls, or a symbol names: a function of the program or the
	 * standard by its name, or a lambda with what it closes over ({@link ProgramShapes}).
	 */
	sealed interface Callee {

		/** The global function, or the variable, of a name. */
		record Named(String name) implements Callee {
		}

		/**
		 * That of some name a program assembles.
		 *
		 * @param names the {@link NameTemplates} pattern of the names
		 */
		record Spelled(String names) implements Callee {
		}

		/** A lambda expression, the very form, and the shapes of what it closes over. */
		record Closure(LispCons lambda, Map<String, Shape> captured) implements Callee {

			@Override
			public boolean equals(@Nullable Object other) {
				return other instanceof Closure closure && this.lambda == closure.lambda
						&& this.captured.equals(closure.captured);
			}

			@Override
			public int hashCode() {
				return System.identityHashCode(this.lambda);
			}

		}

	}

	/** How many functions a value may be before nothing is said about its calls. */
	private static final int MAX_CALLEES = 16;

	/**
	 * Every type name a value of a kind may satisfy. Read against
	 * {@code LispMacroExpander.makeTypeTest}, which is what a surviving clause actually
	 * compiles to: {@code pathname} is an instance type that a STRING is deliberately
	 * not, a {@code package} value is a keyword naming a registered package, and
	 * {@code vector}/{@code array} include strings.
	 */
	private static final Map<Kind, Set<String>> SUPERTYPES = supertypeTable();

	private static Map<Kind, Set<String>> supertypeTable() {
		Map<Kind, Set<String>> table = new EnumMap<>(Kind.class);
		table.put(Kind.FUNCTION, Set.of("FUNCTION", "ATOM", "T"));
		table.put(Kind.STRING, Set.of("STRING", "SIMPLE-STRING", "BASE-STRING", "SIMPLE-BASE-STRING", "VECTOR",
				"SIMPLE-VECTOR", "ARRAY", "SIMPLE-ARRAY", "SEQUENCE", "ATOM", "T"));
		table.put(Kind.INTEGER, Set.of("INTEGER", "FIXNUM", "BIGNUM", "SIGNED-BYTE", "UNSIGNED-BYTE", "RATIONAL",
				"REAL", "NUMBER", "ATOM", "T"));
		table.put(Kind.FLOAT, Set.of("FLOAT", "SINGLE-FLOAT", "DOUBLE-FLOAT", "SHORT-FLOAT", "LONG-FLOAT", "REAL",
				"NUMBER", "ATOM", "T"));
		table.put(Kind.RATIO, Set.of("RATIO", "RATIONAL", "REAL", "NUMBER", "ATOM", "T"));
		table.put(Kind.CHARACTER, Set.of("CHARACTER", "BASE-CHAR", "STANDARD-CHAR", "ATOM", "T"));
		table.put(Kind.SYMBOL, Set.of("SYMBOL", "ATOM", "T"));
		table.put(Kind.KEYWORD, Set.of("KEYWORD", "SYMBOL", "PACKAGE", "ATOM", "T"));
		table.put(Kind.TRUE, Set.of("SYMBOL", "BOOLEAN", "ATOM", "T"));
		table.put(Kind.NULL, Set.of("NULL", "SYMBOL", "BOOLEAN", "LIST", "SEQUENCE", "ATOM", "T"));
		// A cons is the one shape that is not an atom.
		table.put(Kind.CONS, Set.of("CONS", "LIST", "SEQUENCE", "T"));
		// SIMPLE-VECTOR is CL-strictly (simple-array t (*)), but the runtime type
		// tests here do not discriminate element types, so it stays satisfiable --
		// the same lean the STRING row takes.
		table.put(Kind.VECTOR, Set.of("VECTOR", "SIMPLE-VECTOR", "ARRAY", "SIMPLE-ARRAY", "SEQUENCE", "ATOM", "T"));
		// An instance answers to its own class name and to its superclasses' -- none of
		// which this class decides, so all of them stay satisfiable through the default
		// arm of maySatisfyNamed. What it must NOT answer to is another instance type,
		// pathname above all. STREAM is in the row because a Gray stream and a synonym
		// stream are both INSTANCES that streamp answers t for: without it an
		// (etypecase x (integer ...) (stream ...)) -- cl+ssl's file-descriptor-vs-Lisp-
		// stream dispatch, the shape this row exists to serve -- lost the arm the value
		// actually selects. FUNCTION, because one of a funcallable class is a function.
		table.put(Kind.INSTANCE, Set.of("STANDARD-OBJECT", "STRUCTURE-OBJECT", "STREAM", "FUNCTION", "ATOM", "T"));
		return Collections.unmodifiableMap(table);
	}

	/**
	 * The type names whose membership this class DECIDES. A name outside it -- a
	 * {@code defclass}/{@code defstruct}/{@code deftype} name, anything a later release
	 * adds -- is never used to prune: {@link #maySatisfy} answers yes for it.
	 */
	private static final Set<String> DECIDED_TYPES = decidedTypes();

	private static Set<String> decidedTypes() {
		Set<String> names = new HashSet<>();
		SUPERTYPES.values().forEach(names::addAll);
		// Types with no shape in the lattice at all: naming one is what prunes a
		// FUNCTION out of a (or pathname string) clause. Each is a value shape this
		// class can never produce, so "no shape satisfies it" is exact rather than
		// an omission -- the metaclass and bit-vector rows are additionally types
		// makeTypeTest answers NIL for, i.e. types with no instances here at all.
		// (generic-function is not one: an instance of a user subclass satisfies it.)
		names.addAll(Set.of("PATHNAME", "HASH-TABLE", "STREAM", "STRUCTURE-CLASS", "BUILT-IN-CLASS", "BIT-VECTOR",
				"SIMPLE-BIT-VECTOR"));
		return Set.copyOf(names);
	}

	/**
	 * The names of {@link #SUPERTYPES} that every value of the kind is of, where a name
	 * narrows it: {@code fixnum} of an integer, {@code base-char} of a character.
	 */
	private static final Map<Kind, Set<String>> CERTAIN = Map.of(Kind.FUNCTION, Set.of("FUNCTION"), Kind.STRING,
			Set.of("STRING"), Kind.INTEGER, Set.of("INTEGER"), Kind.SYMBOL, Set.of("SYMBOL"), Kind.KEYWORD,
			Set.of("KEYWORD", "SYMBOL"), Kind.TRUE, Set.of("SYMBOL"), Kind.NULL, Set.of("NULL", "SYMBOL", "LIST"),
			Kind.CONS, Set.of("CONS", "LIST"));

	/**
	 * Whether a value of this shape could be of this type -- "could", so the answer is
	 * yes whenever the class is not certain.
	 * @param shape what the call site said about the value
	 * @param typeSpec a type specifier, in the {@code typecase}-clause-head vocabulary
	 * ({@code t} and {@code otherwise} included)
	 * @return false only when no value of that shape is of that type
	 */
	public static boolean maySatisfy(Shape shape, LispVal typeSpec) {
		return shape == Shape.UNKNOWN || only(shape, typeSpec).kinds != 0;
	}

	/** The kinds of a shape a value of the type can be. */
	static Shape only(Shape shape, LispVal typeSpec) {
		if (shape == Shape.UNKNOWN) {
			return shape;
		}
		int kept = 0;
		for (Kind kind : Kind.values()) {
			int bit = 1 << kind.ordinal();
			if ((shape.kinds & bit) != 0 && maySatisfy(kind, typeSpec)) {
				kept |= bit;
			}
		}
		return kept == shape.kinds ? shape : new Shape(kept, shape.callees, shape.elements);
	}

	/** The kinds of a shape a value not of the type can be. */
	static Shape except(Shape shape, LispVal typeSpec) {
		if (shape == Shape.UNKNOWN || !(typeSpec instanceof LispSymbol || typeSpec instanceof LispTrue)) {
			return shape;
		}
		String name = typeSpec instanceof LispSymbol symbol ? symbol.standardTypeName() : LispNames.OTHERWISE;
		int kept = 0;
		for (Kind kind : Kind.values()) {
			int bit = 1 << kind.ordinal();
			if ((shape.kinds & bit) != 0 && !LispNames.OTHERWISE.equals(name)
					&& !CERTAIN.getOrDefault(kind, Set.of()).contains(name)) {
				kept |= bit;
			}
		}
		return kept == shape.kinds ? shape : new Shape(kept, shape.callees, shape.elements);
	}

	private static boolean maySatisfy(Kind kind, LispVal typeSpec) {
		if (typeSpec instanceof LispTrue) {
			return true;
		}
		if (typeSpec instanceof LispNil) {
			// The empty type: no object is of type nil.
			return false;
		}
		// Testing a value against a list that is no specifier signals: that arm stays.
		if (typeSpec instanceof LispCons compound && !LispMacroExpander.isMalformedTypeSpecifier(compound)
				&& compound.car() instanceof LispSymbol head) {
			List<LispVal> parts = compound.toList();
			switch (head.standardTypeName()) {
				case LispNames.OR: {
					for (int i = 1; i < parts.size(); i++) {
						if (maySatisfy(kind, parts.get(i))) {
							return true;
						}
					}
					return parts.size() == 1;
				}
				case LispNames.AND: {
					for (int i = 1; i < parts.size(); i++) {
						if (!maySatisfy(kind, parts.get(i))) {
							return false;
						}
					}
					return true;
				}
				// (not x) is satisfiable by everything this lattice can rule out of x,
				// and (member ...)/(eql ...)/(satisfies ...) test VALUES, not shapes.
				case LispNames.NOT, "MEMBER", "EQL", "SATISFIES":
					return true;
				default:
					// (integer 0 10), (simple-array character (*)): the bounds narrow the
					// type, so ignoring them can only widen the answer.
					return maySatisfyNamed(kind, head.standardTypeName());
			}
		}
		if (typeSpec instanceof LispSymbol sym) {
			String name = sym.standardTypeName();
			return LispNames.OTHERWISE.equals(name) || maySatisfyNamed(kind, name);
		}
		// Not a type specifier this class understands.
		return true;
	}

	private static boolean maySatisfyNamed(Kind kind, String name) {
		return !DECIDED_TYPES.contains(name) || SUPERTYPES.getOrDefault(kind, Set.of()).contains(name);
	}

	/**
	 * The shape a form states SYNTACTICALLY: a literal, a function reference, a
	 * constructor whose result has one, or a variable whose shape the environment already
	 * carries. Anything else -- a call, an arithmetic form, a variable nobody bound -- is
	 * {@link Shape#UNKNOWN}; {@link ProgramShapes} reads further.
	 * @param form the argument form
	 * @param env variable name to shape, empty when the caller tracks no variables
	 * @return the shape, never null
	 */
	public static Shape of(LispVal form, Map<String, Shape> env) {
		if (form instanceof LispSymbol sym) {
			return sym.isKeyword() ? Shape.KEYWORD : env.getOrDefault(sym.name(), Shape.UNKNOWN);
		}
		if (!(form instanceof LispCons cons)) {
			return ofDatum(form);
		}
		if (!(cons.car() instanceof LispSymbol head)) {
			// ((lambda ...) ...)
			return Shape.UNKNOWN;
		}
		switch (head.name()) {
			case LispNames.LAMBDA, LispNames.ASYNC_LAMBDA, LispNames.ASYNC_LAMBDA_QUALIFIED, LispNames.FUNCTION:
				return Shape.FUNCTION;
			case LispNames.QUOTE:
				return cons.cdr() instanceof LispCons quoted ? ofDatum(quoted.car()) : Shape.UNKNOWN;
			case LispNames.MAKE_INSTANCE:
				return cons.cdr() instanceof LispCons classCell ? ofClassName(classCell.car()) : Shape.UNKNOWN;
			case LispNames.MAKE_ARRAY:
				return ofMakeArray(cons);
			case LispNames.VECTOR:
				return Shape.VECTOR;
			case LispNames.MAKE_STRING:
				return Shape.STRING;
			case LispNames.SUBSEQ, LispNames.COPY_SEQ:
				return cons.cdr() instanceof LispCons seqCell ? ofSubsequence(of(seqCell.car(), env)) : Shape.UNKNOWN;
			default:
				return Shape.UNKNOWN;
		}
	}

	/**
	 * What {@code subseq} and {@code copy-seq} make of a sequence: both preserve a
	 * string/vector argument's type. A LIST argument is NOT propagated: an empty subseq
	 * of a cons is nil, a different shape.
	 */
	static Shape ofSubsequence(Shape sequence) {
		return sequence.without(Shape.STRING).without(Shape.VECTOR).equals(Shape.NONE) ? sequence : Shape.UNKNOWN;
	}

	/**
	 * {@code (make-instance 'name)}: {@link Shape#INSTANCE} for a class this lattice does
	 * not otherwise decide, and nothing for a literal name it does -- a
	 * {@code (make-instance 'string)} would be a value with a shape of its own, so
	 * claiming INSTANCE for it would be a claim about a different value.
	 */
	private static Shape ofClassName(LispVal classForm) {
		if (classForm instanceof LispCons quoted && quoted.car() instanceof LispSymbol head
				&& LispNames.QUOTE.equals(head.name()) && quoted.cdr() instanceof LispCons datum
				&& datum.car() instanceof LispSymbol className) {
			return DECIDED_TYPES.contains(className.standardTypeName()) ? Shape.UNKNOWN : Shape.INSTANCE;
		}
		return Shape.UNKNOWN;
	}

	/**
	 * {@code (make-array dims ...)}: {@link Shape#VECTOR} only when the shape is certain
	 * -- a literal integer dimension (rank 1) and an element type that cannot make the
	 * result a string ({@code character}) or a bit vector ({@code bit}). A computed
	 * dimension form, a dimension LIST, or an unrecognized element-type spelling stays
	 * {@link Shape#UNKNOWN}.
	 */
	private static Shape ofMakeArray(LispCons cons) {
		if (!(cons.cdr() instanceof LispCons dimsCell) || !(dimsCell.car() instanceof LispInteger)) {
			return Shape.UNKNOWN;
		}
		LispVal rest = dimsCell.cdr();
		while (rest instanceof LispCons keyCell) {
			if (keyCell.car() instanceof LispSymbol key && ":ELEMENT-TYPE".equals(key.name())
					&& keyCell.cdr() instanceof LispCons valueCell) {
				return safeVectorElementType(valueCell.car()) ? Shape.VECTOR : Shape.UNKNOWN;
			}
			rest = keyCell.cdr();
		}
		return Shape.VECTOR;
	}

	/**
	 * Whether a literal {@code :element-type} argument certainly yields a non-string,
	 * non-bit vector: a quoted numeric type -- {@code (unsigned-byte 8)},
	 * {@code single-float}, plain {@code integer} -- or {@code t}.
	 */
	private static boolean safeVectorElementType(LispVal spec) {
		if (spec instanceof LispTrue) {
			return true;
		}
		if (!(spec instanceof LispCons quoted && quoted.car() instanceof LispSymbol quote
				&& LispNames.QUOTE.equals(quote.name()) && quoted.cdr() instanceof LispCons cell)) {
			return false;
		}
		String name = switch (cell.car()) {
			case LispSymbol sym -> sym.standardTypeName();
			case LispTrue ignored -> "T";
			case LispCons compound when compound.car() instanceof LispSymbol head -> head.standardTypeName();
			default -> null;
		};
		return name != null && Set
			.of("T", "UNSIGNED-BYTE", "SIGNED-BYTE", "INTEGER", "FIXNUM", "FLOAT", "SINGLE-FLOAT", "DOUBLE-FLOAT",
					"SHORT-FLOAT", "LONG-FLOAT", "REAL", "NUMBER")
			.contains(name);
	}

	/** The shape of a self-evaluating or quoted datum. */
	private static Shape ofDatum(LispVal datum) {
		return switch (datum) {
			case LispString ignored -> Shape.STRING;
			case LispInteger ignored -> Shape.INTEGER;
			case LispBigInteger ignored -> Shape.INTEGER;
			case LispDouble ignored -> Shape.FLOAT;
			case LispRatio ignored -> Shape.RATIO;
			case LispChar ignored -> Shape.CHARACTER;
			case LispTrue ignored -> Shape.TRUE;
			case LispNil ignored -> Shape.NULL;
			case LispCons ignored -> Shape.CONS;
			case LispSymbol sym -> sym.isKeyword() ? Shape.KEYWORD : Shape.SYMBOL;
			default -> Shape.UNKNOWN;
		};
	}

	// ---------------------------------------------------------------------------
	// The names a body rebinds outside the scoping its walker models
	// ---------------------------------------------------------------------------

	/**
	 * Binding forms whose SCOPE the shape walkers do not model, so every name they
	 * mention in their binding position leaves the shape environment for the whole body.
	 * Precision is all that is lost: the name simply becomes {@code UNKNOWN}, which
	 * prunes nothing. Completeness is not a hope -- a binding form outside this list and
	 * the ones modelled properly
	 * ({@code let}/{@code let*}/{@code do}/{@code do*}/{@code flet}/{@code labels} and
	 * {@code lambda}) is one this compiler does not implement, so it cannot appear in a
	 * program it compiles.
	 */
	private static final Set<String> UNMODELLED_BINDING_HEADS = Set.of(LispNames.MULTIPLE_VALUE_BIND,
			LispNames.DESTRUCTURING_BIND, LispNames.DOLIST, LispNames.DOTIMES, LispNames.WITH_SLOTS,
			LispNames.WITH_ACCESSORS, LispNames.PROG, LispNames.PROG_STAR, LispNames.WITH_OPEN_FILE,
			LispNames.WITH_OPEN_STREAM, LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_INPUT_FROM_STRING,
			LispNames.PPRINT_LOGICAL_BLOCK, LispNames.DO_EXTERNAL_SYMBOLS, LispNames.DO_SYMBOLS,
			LispNames.DO_ALL_SYMBOLS, LispNames.MACROLET, LispNames.SYMBOL_MACROLET);

	/** {@code (head form (type (var) body...) ...)}: the clause variable binds. */
	private static final Set<String> CLAUSE_BINDING_HEADS = Set.of(LispNames.HANDLER_CASE, LispNames.RESTART_CASE);

	/**
	 * Every name a body rebinds outside the modelled scoping, and every one it assigns,
	 * since no reader of this class is flow-sensitive. A shape must not survive into one
	 * of these: a caller's {@code #'app} says nothing about the {@code app} some
	 * {@code dolist} inside the callee binds.
	 * @param forms the body forms
	 * @param restarts whether the program uses the restart system, where a
	 * {@code store-value} assigns the place of a {@code check-type} and its kin
	 * @return the names that must read as {@link Shape#UNKNOWN} throughout
	 */
	static Set<String> shadowedNames(List<LispVal> forms, boolean restarts) {
		Set<String> out = new HashSet<>();
		for (LispVal form : forms) {
			collectUnmodelledBindings(form, out);
			AssignedVariables.collect(form, restarts, out);
		}
		return out;
	}

	/** The names the binding forms whose scope the walkers do not model mention. */
	static void collectUnmodelledBindings(LispVal form, Set<String> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head) {
			String name = head.name();
			if (LispNames.isQuote(name)) {
				return;
			}
			if (LispNames.LOOP.equals(name)) {
				// A loop's own bindings are spread over its keywords, so every symbol in
				// it counts -- the alternative is parsing the loop grammar twice.
				collectSymbols(cons.cdr(), out);
				return;
			}
			if (UNMODELLED_BINDING_HEADS.contains(name) && cons.cdr() instanceof LispCons rest) {
				collectSymbols(rest.car(), out);
			}
			else if (CLAUSE_BINDING_HEADS.contains(name) && cons.cdr() instanceof LispCons rest) {
				LispVal clauses = rest.cdr();
				while (clauses instanceof LispCons clauseCell) {
					if (clauseCell.car() instanceof LispCons clause && clause.cdr() instanceof LispCons varCell) {
						collectSymbols(varCell.car(), out);
					}
					clauses = clauseCell.cdr();
				}
			}
		}
		collectUnmodelledBindings(cons.car(), out);
		LispVal rest = cons.cdr();
		while (rest instanceof LispCons cell) {
			collectUnmodelledBindings(cell.car(), out);
			rest = cell.cdr();
		}
	}

	/** Every symbol anywhere in a tree. */
	static void collectSymbols(LispVal form, Set<String> out) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			collectSymbols(cons.car(), out);
			node = cons.cdr();
		}
		if (node instanceof LispSymbol sym) {
			out.add(sym.name());
		}
	}

	/**
	 * The join of two shapes: a value of either.
	 * @param a one shape
	 * @param b the other
	 * @return the shape both states satisfy
	 */
	public static Shape join(Shape a, Shape b) {
		if (a == Shape.UNKNOWN || b == Shape.UNKNOWN) {
			return Shape.UNKNOWN;
		}
		if (a.kinds == b.kinds && a.callees == b.callees && a.elements == b.elements) {
			return a;
		}
		return new Shape(a.kinds | b.kinds, joinCallees(a, b), joinElements(a, b));
	}

	private static @Nullable Set<Callee> joinCallees(Shape a, Shape b) {
		int calling = Shape.FUNCTION.kinds | Shape.SYMBOL.kinds;
		if ((a.kinds & calling) == 0) {
			return b.callees;
		}
		if ((b.kinds & calling) == 0) {
			return a.callees;
		}
		if (a.callees == null || b.callees == null) {
			return null;
		}
		// In one order: Set.copyOf's differs by the run, and what a question costs with
		// it.
		Set<Callee> joined = new LinkedHashSet<>(a.callees);
		joined.addAll(b.callees);
		return joined.size() > MAX_CALLEES ? null : Collections.unmodifiableSet(joined);
	}

	private static @Nullable Shape joinElements(Shape a, Shape b) {
		if ((a.kinds & Shape.CONS.kinds) == 0) {
			return b.elements;
		}
		if ((b.kinds & Shape.CONS.kinds) == 0) {
			return a.elements;
		}
		return a.elements == null || b.elements == null ? null : join(a.elements, b.elements);
	}

	/**
	 * Binds positional argument shapes to a lambda list's parameters. EVERY parameter the
	 * list names is in the answer, {@link Shape#UNKNOWN} where nothing is known: a
	 * parameter missing from the map would read through to an enclosing binding of the
	 * same name, which is exactly the shadowing bug that turns a narrowing into a wrong
	 * one.
	 * @param lambdaList the parameter list ({@code &optional} positional; a specialized
	 * {@code (var class)} element names {@code var}), or null where there is none
	 * @param argShapes the shapes the call site stated, in order
	 * @return parameter name to shape
	 */
	static Map<String, Shape> bind(@Nullable LispVal lambdaList, List<Shape> argShapes) {
		Map<String, Shape> bound = new HashMap<>();
		int positional = 0;
		boolean positionalSection = true;
		LispVal rest = lambdaList;
		while (rest instanceof LispCons cons) {
			LispVal element = cons.car();
			if (element instanceof LispSymbol sym && sym.isLambdaListKeyword()) {
				// &optional keeps consuming positions; every other keyword ends them.
				positionalSection = "&OPTIONAL".equals(sym.name());
			}
			else {
				String name = parameterName(element);
				if (name != null) {
					Shape shape = Shape.UNKNOWN;
					if (positionalSection && positional < argShapes.size()) {
						shape = argShapes.get(positional);
					}
					bound.put(name, shape);
				}
				if (element instanceof LispCons withDefault && withDefault.cdr() instanceof LispCons init
						&& init.cdr() instanceof LispCons supplied && supplied.car() instanceof LispSymbol given) {
					bound.put(given.name(), Shape.UNKNOWN);
				}
				if (positionalSection) {
					positional++;
				}
			}
			rest = cons.cdr();
		}
		if (rest instanceof LispSymbol tail) {
			// A dotted lambda list's tail is a rest parameter.
			bound.put(tail.name(), Shape.UNKNOWN);
		}
		return bound;
	}

	/**
	 * The variable one lambda-list element names: the symbol itself, or the first symbol
	 * of {@code (var init)} / {@code (var class)} / {@code ((:key var) init)}.
	 */
	private static @Nullable String parameterName(LispVal element) {
		if (element instanceof LispSymbol sym) {
			return sym.name();
		}
		if (element instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol sym) {
				return sym.name();
			}
			if (cons.car() instanceof LispCons keyed && keyed.cdr() instanceof LispCons varCell
					&& varCell.car() instanceof LispSymbol var) {
				return var.name();
			}
		}
		return null;
	}

}
