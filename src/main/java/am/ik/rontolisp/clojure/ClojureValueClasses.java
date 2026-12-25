package am.ik.rontolisp.clojure;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * The host classes the oracle's value of each kind is an instance of, so
 * {@code instance?} of an interface or a class no kind is named after answers the
 * oracle's {@code isInstance} for a Clojure value: {@code java.util.List} of a vector, a
 * list or a lazy seq, {@code clojure.lang.IFn} of a keyword. Each row is the value's
 * class and its {@code supers}, read off clj 1.12.6 on JDK 25 (2026-10-04) as tables, not
 * reflection: {@code clojure.lang} is not on this class path. {@code java.lang.Object} is
 * in every row and left out; {@code instance?} of it is every value but nil.
 *
 * <p>
 * A kind stands for the one host class its values have here. Where the oracle's values of
 * a kind have several, the row is the one the representation matches: a list is a
 * {@code PersistentList} (a strict seq shares it, where the oracle's is a
 * {@code LazySeq}), an integer a {@code Long}, a map both array and hash maps' classes,
 * and a two-member vector both a vector and a map entry (the {@code map-entry?}
 * deviation).
 */
final class ClojureValueClasses {

	private static final String SERIALIZABLE = "java.io.Serializable";

	private static final String COMPARABLE = "java.lang.Comparable";

	private static final String CLONEABLE = "java.lang.Cloneable";

	private static final String CONSTABLE = "java.lang.constant.Constable";

	private static final String CONSTANT_DESC = "java.lang.constant.ConstantDesc";

	private static final String NUMBER = "java.lang.Number";

	private static final String RUNNABLE = "java.lang.Runnable";

	private static final String CALLABLE = "java.util.concurrent.Callable";

	private static final String ITERABLE = "java.lang.Iterable";

	private static final List<String> SUPPLIERS = List.of("java.util.function.BooleanSupplier",
			"java.util.function.DoubleSupplier", "java.util.function.IntSupplier", "java.util.function.LongSupplier",
			"java.util.function.Supplier");

	/** A {@code PersistentVector}'s supers, a {@code MapEntry}'s but its own. */
	private static final List<String> VECTOR_SUPERS = List.of("clojure.lang.AFn", "clojure.lang.APersistentVector",
			"clojure.lang.Associative", "clojure.lang.Counted", "clojure.lang.IFn", "clojure.lang.IHashEq",
			"clojure.lang.ILookup", "clojure.lang.IPersistentCollection", "clojure.lang.IPersistentStack",
			"clojure.lang.IPersistentVector", "clojure.lang.Indexed", "clojure.lang.Reversible", "clojure.lang.Seqable",
			"clojure.lang.Sequential", SERIALIZABLE, COMPARABLE, ITERABLE, RUNNABLE, "java.util.Collection",
			"java.util.List", "java.util.RandomAccess", "java.util.SequencedCollection", CALLABLE);

	/** The supers a {@code LazySeq} shares with a {@code PersistentList}. */
	private static final List<String> SEQ_SUPERS = List.of("clojure.lang.IHashEq", "clojure.lang.IMeta",
			"clojure.lang.IObj", "clojure.lang.IPersistentCollection", "clojure.lang.ISeq", "clojure.lang.Obj",
			"clojure.lang.Seqable", "clojure.lang.Sequential", SERIALIZABLE, ITERABLE, "java.util.Collection",
			"java.util.List", "java.util.SequencedCollection");

	/** An {@code APersistentMap}'s supers. */
	private static final List<String> MAP_SUPERS = List.of("clojure.lang.AFn", "clojure.lang.APersistentMap",
			"clojure.lang.Associative", "clojure.lang.Counted", "clojure.lang.IFn", "clojure.lang.IHashEq",
			"clojure.lang.IKVReduce", "clojure.lang.ILookup", "clojure.lang.IMeta", "clojure.lang.IObj",
			"clojure.lang.IPersistentCollection", "clojure.lang.IPersistentMap", "clojure.lang.MapEquivalence",
			"clojure.lang.Seqable", SERIALIZABLE, ITERABLE, RUNNABLE, "java.util.Map", CALLABLE);

	/** An {@code APersistentSet}'s supers. */
	private static final List<String> SET_SUPERS = List.of("clojure.lang.AFn", "clojure.lang.APersistentSet",
			"clojure.lang.Counted", "clojure.lang.IFn", "clojure.lang.IHashEq", "clojure.lang.IMeta",
			"clojure.lang.IObj", "clojure.lang.IPersistentCollection", "clojure.lang.IPersistentSet",
			"clojure.lang.Seqable", SERIALIZABLE, ITERABLE, RUNNABLE, "java.util.Collection", "java.util.Set",
			CALLABLE);

	/** The supers every transient's class shares. */
	private static final List<String> TRANSIENT_SUPERS = List.of("clojure.lang.AFn", "clojure.lang.Counted",
			"clojure.lang.IFn", "clojure.lang.ITransientCollection", RUNNABLE, CALLABLE);

	/** An {@code ARef}'s supers, an atom's and a var's. */
	private static final List<String> REF_SUPERS = List.of("clojure.lang.ARef", "clojure.lang.AReference",
			"clojure.lang.IDeref", "clojure.lang.IMeta", "clojure.lang.IRef", "clojure.lang.IReference");

	/**
	 * A kind of value with its classes. The order is the order {@code instance?} tests
	 * them in.
	 */
	enum Kind {

		/** {@code java.lang.String}. */
		STRING(List.of("java.lang.String", SERIALIZABLE, "java.lang.CharSequence", COMPARABLE, CONSTABLE,
				CONSTANT_DESC)),

		/** {@code java.lang.Character}. */
		CHAR(List.of("java.lang.Character", SERIALIZABLE, COMPARABLE, CONSTABLE)),

		/** {@code java.lang.Boolean}. */
		BOOLEAN(List.of("java.lang.Boolean", SERIALIZABLE, COMPARABLE, CONSTABLE)),

		/** An integer a long holds: {@code java.lang.Long}. */
		LONG(List.of("java.lang.Long", SERIALIZABLE, COMPARABLE, NUMBER, CONSTABLE, CONSTANT_DESC)),

		/** An integer past a long: {@code clojure.lang.BigInt}. */
		BIGINT(List.of("clojure.lang.BigInt", SERIALIZABLE, NUMBER, "clojure.lang.IHashEq")),

		/** {@code java.lang.Double}. */
		DOUBLE(List.of("java.lang.Double", SERIALIZABLE, COMPARABLE, NUMBER, CONSTABLE, CONSTANT_DESC)),

		/** {@code clojure.lang.Ratio}. */
		RATIO(List.of("clojure.lang.Ratio", SERIALIZABLE, COMPARABLE, NUMBER)),

		/** A decimal: {@code java.math.BigDecimal}. */
		DECIMAL(List.of("java.math.BigDecimal", SERIALIZABLE, COMPARABLE, NUMBER)),

		/** {@code clojure.lang.Keyword}. */
		KEYWORD(List.of("clojure.lang.Keyword", "clojure.lang.IFn", "clojure.lang.IHashEq", "clojure.lang.Named",
				SERIALIZABLE, COMPARABLE, RUNNABLE, CALLABLE)),

		/** {@code clojure.lang.Symbol}. */
		SYMBOL(List.of("clojure.lang.Symbol", "clojure.lang.AFn", "clojure.lang.IFn", "clojure.lang.IHashEq",
				"clojure.lang.IMeta", "clojure.lang.IObj", "clojure.lang.Named", SERIALIZABLE, COMPARABLE, RUNNABLE,
				CALLABLE)),

		/** {@code clojure.lang.PersistentVector}. */
		VECTOR(concat(List.of("clojure.lang.PersistentVector", "clojure.lang.IDrop", "clojure.lang.IEditableCollection",
				"clojure.lang.IKVReduce", "clojure.lang.IMeta", "clojure.lang.IObj", "clojure.lang.IReduce",
				"clojure.lang.IReduceInit"), VECTOR_SUPERS)),

		/** {@code clojure.lang.MapEntry}: any two-member vector. */
		MAP_ENTRY(concat(List.of("clojure.lang.MapEntry", "clojure.lang.AMapEntry", "clojure.lang.IMapEntry",
				"java.util.Map$Entry"), VECTOR_SUPERS)),

		/** {@code clojure.lang.PersistentList}: a list, a strict seq. */
		LIST(concat(List.of("clojure.lang.PersistentList", "clojure.lang.ASeq", "clojure.lang.Counted",
				"clojure.lang.IPersistentList", "clojure.lang.IPersistentStack", "clojure.lang.IReduce",
				"clojure.lang.IReduceInit"), SEQ_SUPERS)),

		/** {@code clojure.lang.LazySeq}. */
		LAZY_SEQ(concat(List.of("clojure.lang.LazySeq", "clojure.lang.IPending"), SEQ_SUPERS)),

		/** {@code clojure.lang.PersistentArrayMap} or {@code PersistentHashMap}. */
		MAP(concat(List.of("clojure.lang.PersistentArrayMap", "clojure.lang.PersistentHashMap", "clojure.lang.IDrop",
				"clojure.lang.IEditableCollection", "clojure.lang.IMapIterable"), MAP_SUPERS)),

		/** {@code clojure.lang.PersistentTreeMap}. */
		SORTED_MAP(concat(List.of("clojure.lang.PersistentTreeMap", "clojure.lang.Reversible", "clojure.lang.Sorted"),
				MAP_SUPERS)),

		/** {@code clojure.lang.PersistentHashSet}. */
		SET(concat(List.of("clojure.lang.PersistentHashSet", "clojure.lang.IEditableCollection"), SET_SUPERS)),

		/** {@code clojure.lang.PersistentTreeSet}. */
		SORTED_SET(concat(List.of("clojure.lang.PersistentTreeSet", "clojure.lang.Reversible", "clojure.lang.Sorted"),
				SET_SUPERS)),

		/** A function: a {@code clojure.lang.AFunction}. */
		FUNCTION(List.of("clojure.lang.AFn", "clojure.lang.AFunction", "clojure.lang.Fn", "clojure.lang.IFn",
				"clojure.lang.IMeta", "clojure.lang.IObj", SERIALIZABLE, RUNNABLE, "java.util.Comparator", CALLABLE)),

		/** {@code clojure.lang.Atom}. */
		ATOM(concat(List.of("clojure.lang.Atom", "clojure.lang.IAtom", "clojure.lang.IAtom2"),
				concat(REF_SUPERS, SUPPLIERS))),

		/** {@code clojure.lang.Volatile}. */
		VOLATILE(concat(List.of("clojure.lang.Volatile", "clojure.lang.IDeref"), SUPPLIERS)),

		/** {@code clojure.lang.Var}. */
		VAR(concat(List.of("clojure.lang.Var", "clojure.lang.IFn", "clojure.lang.Settable", SERIALIZABLE, RUNNABLE,
				CALLABLE), concat(REF_SUPERS, SUPPLIERS))),

		/** {@code java.util.regex.Pattern}. */
		PATTERN(List.of("java.util.regex.Pattern", SERIALIZABLE)),

		/** {@code java.util.regex.Matcher}. */
		MATCHER(List.of("java.util.regex.Matcher", "java.util.regex.MatchResult")),

		/** {@code clojure.lang.Namespace}. */
		NAMESPACE(List.of("clojure.lang.Namespace", "clojure.lang.AReference", "clojure.lang.IMeta",
				"clojure.lang.IReference", SERIALIZABLE)),

		/** {@code clojure.lang.ReaderConditional}. */
		READER_CONDITIONAL(List.of("clojure.lang.ReaderConditional", "clojure.lang.ILookup")),

		/** {@code clojure.lang.TaggedLiteral}. */
		TAGGED_LITERAL(List.of("clojure.lang.TaggedLiteral", "clojure.lang.ILookup")),

		/** {@code java.util.Date}, the instant {@code #inst} reads. */
		DATE(List.of("java.util.Date", SERIALIZABLE, CLONEABLE, COMPARABLE)),

		/**
		 * {@code java.sql.Timestamp}, {@code clojure.instant/read-instant-timestamp}'s.
		 */
		TIMESTAMP(List.of("java.sql.Timestamp", "java.util.Date", SERIALIZABLE, CLONEABLE, COMPARABLE)),

		/**
		 * {@code java.util.GregorianCalendar},
		 * {@code clojure.instant/read-instant-calendar}'s.
		 */
		CALENDAR(List.of("java.util.GregorianCalendar", "java.util.Calendar", SERIALIZABLE, CLONEABLE, COMPARABLE)),

		/** {@code java.util.UUID}, the value {@code #uuid} reads. */
		UUID(List.of("java.util.UUID", SERIALIZABLE, COMPARABLE)),

		/** A record: what every record class implements. */
		RECORD(List.of("clojure.lang.Associative", "clojure.lang.Counted", "clojure.lang.IHashEq",
				"clojure.lang.IKeywordLookup", "clojure.lang.ILookup", "clojure.lang.IMeta", "clojure.lang.IObj",
				"clojure.lang.IPersistentCollection", "clojure.lang.IPersistentMap", "clojure.lang.IRecord",
				"clojure.lang.Seqable", SERIALIZABLE, ITERABLE, "java.util.Map")),

		/** A deftype: what every deftype class implements. */
		DEFTYPE(List.of("clojure.lang.IType")),

		/** A reify: what every reify class implements. */
		REIFY(List.of("clojure.lang.IMeta", "clojure.lang.IObj")),

		/**
		 * {@code clojure.lang.PersistentVector$TransientVector} (read off clj 1.12.6,
		 * 2026-10-10).
		 */
		TRANSIENT_VECTOR(concat(List.of("clojure.lang.PersistentVector$TransientVector", "clojure.lang.Indexed",
				"clojure.lang.ITransientVector", "clojure.lang.ITransientAssociative",
				"clojure.lang.ITransientAssociative2", "clojure.lang.ILookup"), TRANSIENT_SUPERS)),

		/**
		 * {@code clojure.lang.PersistentArrayMap$TransientArrayMap} or
		 * {@code PersistentHashMap$TransientHashMap}.
		 */
		TRANSIENT_MAP(concat(List.of("clojure.lang.PersistentArrayMap$TransientArrayMap",
				"clojure.lang.PersistentHashMap$TransientHashMap", "clojure.lang.ATransientMap",
				"clojure.lang.ITransientMap", "clojure.lang.ITransientAssociative",
				"clojure.lang.ITransientAssociative2", "clojure.lang.ILookup"), TRANSIENT_SUPERS)),

		/** {@code clojure.lang.PersistentHashSet$TransientHashSet}. */
		TRANSIENT_SET(concat(List.of("clojure.lang.PersistentHashSet$TransientHashSet", "clojure.lang.ATransientSet",
				"clojure.lang.ITransientSet"), TRANSIENT_SUPERS)),

		/** {@code clojure.lang.Delay} (read off clj 1.12.6, 2026-10-11). */
		DELAY(concat(List.of("clojure.lang.Delay", "clojure.lang.IDeref", "clojure.lang.IPending"), SUPPLIERS));

		/** The classes, the value's own first where it has one. */
		final Set<String> classes;

		/**
		 * The classes in declaration order: the row's own first, then its supers. The set
		 * above answers membership; this list answers the deterministic order a class row
		 * or a printed answer needs.
		 */
		final List<String> ordered;

		Kind(List<String> classes) {
			this.classes = Set.copyOf(classes);
			this.ordered = List.copyOf(classes);
		}

	}

	/**
	 * The host classes a value of a Clojure kind may be or a host object of one is
	 * converted into at the {@code java:} boundary: no host object is an instance of one,
	 * so {@code instance?} needs no host arm for them.
	 */
	private static final Set<String> CONVERTED = Set.of("java.lang.String", "java.lang.Long", "java.lang.Integer",
			"java.lang.Short", "java.lang.Byte", "java.lang.Double", "java.lang.Float", "java.lang.Boolean",
			"java.lang.Character", "java.math.BigInteger");

	/**
	 * The classes {@code clojure.lisp}'s {@code %clojure-stream-class} answers for a
	 * stream.
	 */
	static final List<String> STREAM_CLASSES = List.of("java.io.OutputStreamWriter", "java.io.PrintWriter",
			"java.io.StringWriter", "clojure.lang.LineNumberingPushbackReader", "java.io.BufferedReader");

	private static final Set<String> NAMED = named();

	/**
	 * The number kinds: a class every one of them is an instance of tests them at once
	 * ({@code numberp}).
	 */
	static final List<Kind> NUMBER_KINDS = List.of(Kind.LONG, Kind.BIGINT, Kind.DOUBLE, Kind.RATIO);

	private ClojureValueClasses() {
	}

	private static List<String> concat(List<String> a, List<String> b) {
		List<String> out = new ArrayList<>(a);
		out.addAll(b);
		return out;
	}

	private static Set<String> named() {
		Set<String> names = new HashSet<>();
		for (Kind kind : Kind.values()) {
			names.addAll(kind.classes);
		}
		return names;
	}

	/**
	 * The kinds whose values are instances of the class.
	 * @param className the class's binary name
	 * @return the kinds, in {@link Kind} order
	 */
	static List<Kind> kindsOf(String className) {
		List<Kind> kinds = new ArrayList<>();
		for (Kind kind : Kind.values()) {
			if (kind.classes.contains(className)) {
				kinds.add(kind);
			}
		}
		return kinds;
	}

	/**
	 * The keyword a value of the kind dispatches a protocol on, the {@code class} kind
	 * its rows stand under; null for a kind with no such keyword: a record, deftype or
	 * reify (its own tag), an instant (its class's keyword), a var, a pattern ...
	 * @param kind the kind
	 * @return the keyword's name, or null
	 */
	static @Nullable String dispatchKeyword(Kind kind) {
		return switch (kind) {
			case STRING -> "string";
			case CHAR -> "char";
			case BOOLEAN -> "boolean";
			case LONG -> "java.lang.Long";
			case BIGINT -> "clojure.lang.BigInt";
			case DOUBLE -> "java.lang.Double";
			case RATIO -> "clojure.lang.Ratio";
			case DECIMAL -> "java.math.BigDecimal";
			case KEYWORD -> "keyword";
			case SYMBOL -> "symbol";
			case VECTOR, MAP_ENTRY -> "vector";
			case LIST, LAZY_SEQ -> "list";
			case MAP, SORTED_MAP -> "map";
			case SET, SORTED_SET -> "set";
			case FUNCTION -> "function";
			case ATOM -> "atom";
			default -> null;
		};
	}

	/**
	 * The {@code clojure.lang} class a bare simple name spells when no import or
	 * {@code java.lang} default claims it ({@code Keyword}, {@code IPersistentMap}), the
	 * leniency the dispatch keywords have too; null when no kind names one.
	 * @param simpleName the spelling, without a package
	 * @return the binary name, or null
	 */
	static @Nullable String clojureLang(String simpleName) {
		String name = "clojure.lang." + simpleName;
		return NAMED.contains(name) ? name : null;
	}

	/**
	 * The class keywords' supers: each keyword {@code class} answers (the
	 * {@link ClojureClassBases#KINDS} names that name a kind here) to the kinds whose
	 * values it stands for. A kind stands for the one host class its values have here, so
	 * the row is every kind's classes -- the value's own first where it has one -- merged
	 * in {@link Kind} order where a keyword stands for several ({@code :vector} both a
	 * vector and a map entry, the {@code map-entry?} deviation), with
	 * {@code java.lang.Object} last (a number's class is a chained class instead, with
	 * the oracle's bases: {@link ClojureClassBases#NUMBER_SUPERS}): the oracle's
	 * {@code supers} include it for every one of these values' classes, and the hierarchy
	 * bridge ({@code (isa? (class 1) :o)} past {@code (derive Object :o)}) walks through
	 * it.
	 */
	private static final Map<String, List<Kind>> KIND_SUPERS = Map.ofEntries(
			Map.entry("boolean", List.of(Kind.BOOLEAN)), Map.entry("char", List.of(Kind.CHAR)),
			Map.entry("string", List.of(Kind.STRING)), Map.entry("keyword", List.of(Kind.KEYWORD)),
			Map.entry("symbol", List.of(Kind.SYMBOL)), Map.entry("vector", List.of(Kind.VECTOR, Kind.MAP_ENTRY)),
			Map.entry("list", List.of(Kind.LIST, Kind.LAZY_SEQ)), Map.entry("map", List.of(Kind.MAP, Kind.SORTED_MAP)),
			Map.entry("set", List.of(Kind.SET, Kind.SORTED_SET)), Map.entry("function", List.of(Kind.FUNCTION)),
			Map.entry("atom", List.of(Kind.ATOM)), Map.entry("pattern", List.of(Kind.PATTERN)),
			Map.entry("matcher", List.of(Kind.MATCHER)), Map.entry("reify", List.of(Kind.REIFY)),
			Map.entry("clojure.lang.Namespace", List.of(Kind.NAMESPACE)));

	/**
	 * The supers of the class keyword: the classes every value of its kinds is an
	 * instance of, in declaration order ({@link Kind#ordered}, duplicates dropped), with
	 * {@code java.lang.Object} last; null when the name is no class keyword with a kind
	 * here (a record or deftype tag keeps its opaque row). A value's own class that
	 * spells the keyword itself ({@code String} spells {@code :string}) is that class,
	 * not one of its supers, so it is left out: {@code (parents String)} is the oracle's
	 * six. So is the class a keyword is the name of ({@code clojure.lang.Namespace}): a
	 * row naming itself among its bases never ends a walk that finds nothing.
	 * @param keywordName the keyword's spelling, without the colon
	 * @return the binary names, or null
	 */
	static @Nullable List<String> kindSupers(String keywordName) {
		List<Kind> kinds = KIND_SUPERS.get(keywordName);
		if (kinds == null) {
			return null;
		}
		List<String> supers = new ArrayList<>();
		for (Kind kind : kinds) {
			for (String name : kind.ordered) {
				if (name.equals(keywordName) || name.equals(kind.ordered.get(0))
						&& keywordName.equals(ClojureDispatchLowering.DISPATCH_CLASS_KEYWORDS
							.get(name.substring(name.lastIndexOf('.') + 1)))) {
					continue;
				}
				if (!supers.contains(name)) {
					supers.add(name);
				}
			}
		}
		supers.add(ClojureClassBases.OBJECT);
		return supers;
	}

	/**
	 * A class name in value position to its class value, or null when it names none here:
	 * a {@code clojure.lang} class the host does not load but a kind's values implement
	 * ({@code clojure.lang.IFn}, spelled dotted or imported), or any other class of the
	 * oracle's jar ({@link ClojureLangJar}). A typo keeps the unknown-name refusal. The
	 * class of a {@code clojure.core} function's value is the class {@code class} answers
	 * for every function here.
	 * @param ctx the lowering
	 * @param name the spelling, as written
	 * @return the class value's form, or null
	 */
	static @Nullable LispVal classKeyword(ClojureLowering ctx, String name) {
		if (!ClojureNamespaceLowering.isClasslike(ctx, name)) {
			return null;
		}
		String fqn = ClojureNamespaceLowering.resolveClass(ctx, name);
		String core = coreFunctionOf(fqn);
		if (core != null) {
			// the class of a core function's value: what class answers for it
			// (datascript's :tag clojure.core$long)
			ctx.classObjects = true;
			return ClojureLowerUtil.list(new LispSymbol(ClojureValueMethodLowering.FN_CLASS),
					ctx.lower(new LispSymbol("clojure.core/" + core)));
		}
		if (fqn.indexOf('.') < 0 || ClojureHostClasses.exists(fqn)
				|| kindsOf(fqn).isEmpty() && !ClojureLangJar.holds(fqn)) {
			return null;
		}
		ctx.classObjects = true;
		return ClojureInteropLowering.classValueForm(fqn);
	}

	/** The package of the classes of the {@code clojure.core} functions. */
	private static final String CORE_FUNCTION_PREFIX = "clojure.core$";

	/**
	 * Whether the name is the oracle's class of a {@code clojure.core} function's value,
	 * {@code clojure.core$} and its munged name ({@code clojure.core$long},
	 * {@code clojure.core$_PLUS_}).
	 * @param fqn the class's binary name
	 * @return {@code true} for one
	 */
	static boolean isCoreFunctionClass(String fqn) {
		return coreFunctionOf(fqn) != null;
	}

	/**
	 * The {@code clojure.core} function whose value's class the oracle names so, or null
	 * ({@link #isCoreFunctionClass}).
	 * @param fqn the class's binary name
	 * @return the function's name
	 */
	static @Nullable String coreFunctionOf(String fqn) {
		if (!fqn.startsWith(CORE_FUNCTION_PREFIX)) {
			return null;
		}
		String munged = fqn.substring(CORE_FUNCTION_PREFIX.length());
		for (String core : ClojureCoreNames.NAMES) {
			if (!ClojureCoreNames.isMacro(core) && ClojureLowerUtil.munge(core).equals(munged)) {
				return core;
			}
		}
		return null;
	}

	/**
	 * Whether a call's head spells a class the oracle resolves there: a dotted name of a
	 * host class, a {@code clojure.lang} class of its jar, a kind's class or a core
	 * function's class. Its call is the oracle's cast of the class to {@code IFn},
	 * failing when it runs; a bare imported name is its compile-time refusal, as here.
	 * @param ctx the lowering
	 * @param name the head, as written
	 * @return {@code true} for one
	 */
	static boolean isCalledClass(ClojureLowering ctx, String name) {
		if (name.indexOf('.') <= 0 || name.endsWith(".") || ClojureLowering.qualifierSlash(name) >= 0
				|| !ClojureNamespaceLowering.isClasslike(ctx, name)) {
			return false;
		}
		String fqn = ClojureNamespaceLowering.resolveClass(ctx, name);
		return ClojureHostClasses.exists(fqn) || ClojureLangJar.holds(fqn) || !kindsOf(fqn).isEmpty()
				|| isCoreFunctionClass(fqn) || ctx.typeDefOf(name) != null;
	}

	/**
	 * The stream classes whose values are instances of the class: a stream class or one
	 * of its supers ({@link ClojureClassBases#supersOf}).
	 * @param className the class's binary name
	 * @return the classes {@code %clojure-stream-class} answers that are instances
	 */
	static List<String> streamClassesOf(String className) {
		List<String> classes = new ArrayList<>();
		for (String stream : STREAM_CLASSES) {
			if (stream.equals(className) || ClojureClassBases.supersOf(stream).contains(className)) {
				classes.add(stream);
			}
		}
		return classes;
	}

	/**
	 * The throwable classes a condition's chain may name whose instances the interface
	 * covers, the highest of each line: {@code Throwable} for {@code Serializable},
	 * {@code ExceptionInfo} and its {@code clojure.lang} siblings for
	 * {@code IExceptionInfo}. Empty for a class, whose chain {@code instance?} tests
	 * itself.
	 * @param className the class's binary name
	 * @return the classes, sorted
	 */
	static List<String> throwablesImplementing(String className) {
		Set<String> candidates = new LinkedHashSet<>();
		candidates.add(ClojureThrowables.THROWABLE);
		candidates.addAll(ClojureThrowables.PARENTS.keySet());
		List<String> hits = new ArrayList<>();
		for (String candidate : candidates) {
			if (ClojureClassBases.supersOf(candidate).contains(className)) {
				hits.add(candidate);
			}
		}
		List<String> highest = new ArrayList<>();
		for (String hit : hits) {
			List<String> chain = ClojureThrowables.chainOf(hit);
			boolean covered = false;
			for (int i = 1; chain != null && i < chain.size(); i++) {
				covered |= hits.contains(chain.get(i));
			}
			if (!covered) {
				highest.add(hit);
			}
		}
		highest.sort(null);
		return highest;
	}

	/**
	 * Whether a Clojure value may be an instance of the class: {@code Object}, an
	 * interface (a reify, deftype or record may implement one) or a class some kind's
	 * values have.
	 * @param className the class's binary name
	 * @return {@code true} when a value receiver is possible
	 */
	static boolean mayHoldValue(String className) {
		return className.equals(ClojureClassBases.OBJECT) || isInterface(className) || !kindsOf(className).isEmpty();
	}

	/**
	 * Whether the host loads the class.
	 * @param className the class's binary name
	 * @return {@code true} when it resolves
	 */
	static boolean loads(String className) {
		return ClojureHostClasses.exists(className);
	}

	/**
	 * Whether a host object may be an instance of the class: the host loads it and no
	 * value of it is converted into a Clojure value at the {@code java:} boundary.
	 * @param className the class's binary name
	 * @param loads whether the host loads it ({@link #loads})
	 * @return {@code true} when {@code instance?} needs the host arm
	 */
	static boolean hostMayHold(String className, boolean loads) {
		return loads && !CONVERTED.contains(className) && !className.equals(ClojureClassBases.OBJECT);
	}

	/**
	 * The {@code clojure.lang} interfaces among the kinds' classes whose simple name does
	 * not start with {@code I}: {@code clojure.lang} is not on this class path, so its
	 * interfaces are told by name ({@link #isInterface}).
	 */
	private static final Set<String> CLOJURE_LANG_INTERFACES = Set.of("Associative", "Counted", "Fn", "Indexed",
			"MapEquivalence", "Named", "Reversible", "Seqable", "Sequential", "Settable", "Sorted");

	/**
	 * Whether the class is an interface: the tabled ones, any class the host loads by
	 * reflection, a {@code clojure.lang} one by its name ({@code IRef}, {@code Counted};
	 * {@code ARef}, {@code Atom} are classes).
	 * @param className the class's binary name
	 * @return {@code true} for an interface
	 */
	static boolean isInterface(String className) {
		if (ClojureClassBases.TABLED_INTERFACES.contains(className)) {
			return true;
		}
		if (ClojureClassBases.basesOf(className) != null) {
			return false;
		}
		ClojureJavaClasses.JavaClass host = ClojureHostClasses.find(className);
		if (host != null) {
			return host.isInterface();
		}
		String simple = className.substring(className.lastIndexOf('.') + 1);
		return simple.length() > 1 && simple.charAt(0) == 'I' && Character.isUpperCase(simple.charAt(1))
				|| CLOJURE_LANG_INTERFACES.contains(simple);
	}

	/**
	 * Whether one class is a proper subtype of another, as far as this class path tells:
	 * the class rows ({@link ClojureClassBases#supersOf}) or host reflection, and for two
	 * {@code clojure.lang} classes the kinds -- the subtype's values a proper subset of
	 * the supertype's ({@code IRef} below {@code IDeref}).
	 * @param sub the candidate subtype
	 * @param sup the candidate supertype
	 * @return {@code true} when {@code sub} is below {@code sup}
	 */
	static boolean isSubtype(String sub, String sup) {
		if (sub.equals(sup)) {
			return false;
		}
		if (ClojureClassBases.basesOf(sub) != null) {
			return ClojureClassBases.supersOf(sub).contains(sup);
		}
		ClojureJavaClasses.JavaClass subClass = ClojureHostClasses.find(sub);
		if (subClass != null) {
			ClojureJavaClasses.JavaClass supClass = ClojureHostClasses.find(sup);
			return supClass != null && supClass.isAssignableFrom(subClass);
		}
		ClojureInterfaces.HostInterface subInterface = ClojureInterfaces.named(sub);
		ClojureInterfaces.HostInterface supInterface = ClojureInterfaces.named(sup);
		if (subInterface != null && supInterface != null) {
			// two interfaces a body may implement: their super-interfaces, read off the
			// oracle's jar
			return ClojureInterfaces.closure(List.of(subInterface)).contains(supInterface);
		}
		List<Kind> subKinds = kindsOf(sub);
		List<Kind> supKinds = kindsOf(sup);
		return !subKinds.isEmpty() && supKinds.containsAll(subKinds) && !subKinds.containsAll(supKinds);
	}

}
