package am.ik.rontolisp.clojure;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * The host classes the oracle's value of each kind is an instance of, so
 * {@code instance?} of an interface or a class no kind is named after answers the
 * oracle's {@code isInstance} for a Clojure value: {@code java.util.List} of a vector, a
 * list or a lazy seq, {@code clojure.lang.IFn} of a keyword. Each kind names its values'
 * class, whose supers are read off {@link ClojureClassBases}' tables, not reflection:
 * {@code clojure.lang} is not on this class path. {@code java.lang.Object} is a super of
 * every one and left out; {@code instance?} of it is every value but nil.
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

	/**
	 * A kind of value with its classes. The order is the order {@code instance?} tests
	 * them in.
	 */
	enum Kind {

		/** {@code java.lang.String}. */
		STRING("java.lang.String"),

		/** {@code java.lang.Character}. */
		CHAR("java.lang.Character"),

		/** {@code java.lang.Boolean}. */
		BOOLEAN("java.lang.Boolean"),

		/** An integer a long holds: {@code java.lang.Long}. */
		LONG("java.lang.Long"),

		/** An integer past a long: {@code clojure.lang.BigInt}. */
		BIGINT("clojure.lang.BigInt"),

		/** {@code java.lang.Double}. */
		DOUBLE("java.lang.Double"),

		/** {@code clojure.lang.Ratio}. */
		RATIO("clojure.lang.Ratio"),

		/** A decimal: {@code java.math.BigDecimal}. */
		DECIMAL("java.math.BigDecimal"),

		/** {@code clojure.lang.Keyword}. */
		KEYWORD("clojure.lang.Keyword"),

		/** {@code clojure.lang.Symbol}. */
		SYMBOL("clojure.lang.Symbol"),

		/** {@code clojure.lang.PersistentVector}. */
		VECTOR("clojure.lang.PersistentVector"),

		/** {@code clojure.lang.MapEntry}: any two-member vector. */
		MAP_ENTRY("clojure.lang.MapEntry"),

		/** {@code clojure.lang.PersistentList}: a list, a strict seq. */
		LIST("clojure.lang.PersistentList"),

		/** {@code clojure.lang.LazySeq}. */
		LAZY_SEQ("clojure.lang.LazySeq"),

		/** {@code clojure.lang.PersistentArrayMap} or {@code PersistentHashMap}. */
		MAP("clojure.lang.PersistentArrayMap", "clojure.lang.PersistentHashMap"),

		/** {@code clojure.lang.PersistentTreeMap}. */
		SORTED_MAP("clojure.lang.PersistentTreeMap"),

		/** {@code clojure.lang.PersistentHashSet}. */
		SET("clojure.lang.PersistentHashSet"),

		/** {@code clojure.lang.PersistentTreeSet}. */
		SORTED_SET("clojure.lang.PersistentTreeSet"),

		/** A function: its class extends {@code clojure.lang.AFunction}. */
		FUNCTION(List.of(), List.of("clojure.lang.AFunction")),

		/** {@code clojure.lang.Atom}. */
		ATOM("clojure.lang.Atom"),

		/** {@code clojure.lang.Volatile}. */
		VOLATILE("clojure.lang.Volatile"),

		/** {@code clojure.lang.Var}. */
		VAR("clojure.lang.Var"),

		/** {@code java.util.regex.Pattern}. */
		PATTERN("java.util.regex.Pattern"),

		/** {@code java.util.regex.Matcher}. */
		MATCHER("java.util.regex.Matcher"),

		/** {@code clojure.lang.Namespace}. */
		NAMESPACE("clojure.lang.Namespace"),

		/** {@code clojure.lang.ReaderConditional}. */
		READER_CONDITIONAL("clojure.lang.ReaderConditional"),

		/** {@code clojure.lang.TaggedLiteral}. */
		TAGGED_LITERAL("clojure.lang.TaggedLiteral"),

		/** {@code java.util.Date}, the instant {@code #inst} reads. */
		DATE("java.util.Date"),

		/**
		 * {@code java.sql.Timestamp}, {@code clojure.instant/read-instant-timestamp}'s.
		 */
		TIMESTAMP("java.sql.Timestamp"),

		/**
		 * {@code java.util.GregorianCalendar},
		 * {@code clojure.instant/read-instant-calendar}'s.
		 */
		CALENDAR("java.util.GregorianCalendar"),

		/** {@code java.util.UUID}, the value {@code #uuid} reads. */
		UUID("java.util.UUID"),

		/** A record: what every record class implements. */
		RECORD(List.of(),
				List.of(ClojureClassBases.OBJECT, "clojure.lang.IRecord", "clojure.lang.IHashEq", "clojure.lang.IObj",
						"clojure.lang.ILookup", "clojure.lang.IKeywordLookup", "clojure.lang.IPersistentMap",
						"java.util.Map", "java.io.Serializable")),

		/** A deftype: what every deftype class implements. */
		DEFTYPE(List.of(), List.of(ClojureClassBases.OBJECT, "clojure.lang.IType")),

		/** A reify: what every reify class implements. */
		REIFY(List.of(), List.of(ClojureClassBases.OBJECT, "clojure.lang.IObj")),

		/** {@code clojure.lang.PersistentVector$TransientVector}. */
		TRANSIENT_VECTOR("clojure.lang.PersistentVector$TransientVector"),

		/**
		 * {@code clojure.lang.PersistentArrayMap$TransientArrayMap} or
		 * {@code PersistentHashMap$TransientHashMap}.
		 */
		TRANSIENT_MAP("clojure.lang.PersistentArrayMap$TransientArrayMap",
				"clojure.lang.PersistentHashMap$TransientHashMap"),

		/** {@code clojure.lang.PersistentHashSet$TransientHashSet}. */
		TRANSIENT_SET("clojure.lang.PersistentHashSet$TransientHashSet"),

		/** {@code clojure.lang.Delay}. */
		DELAY("clojure.lang.Delay");

		/** The classes the kind's values have, none where each value has its own. */
		final List<String> own;

		/** The bases of those classes but the classes themselves, each once. */
		final List<String> bases;

		/** The classes a value of the kind is an instance of but {@code Object}. */
		final Set<String> classes;

		Kind(String... own) {
			this(List.of(own), ClojureClassBases.basesOfAll(List.of(own)));
		}

		Kind(List<String> own, List<String> bases) {
			this.own = own;
			this.bases = bases;
			Set<String> all = new HashSet<>(own);
			for (String base : bases) {
				all.add(base);
				all.addAll(ClojureClassBases.supersOf(base));
			}
			all.remove(ClojureClassBases.OBJECT);
			this.classes = Set.copyOf(all);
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
	 * The kinds each class keyword of {@link ClojureClassBases#KINDS} stands for the
	 * values of: a map's and a sorted map's {@code :map}, a vector's and a map entry's
	 * {@code :vector} (the {@code map-entry?} deviation).
	 */
	private static final Map<String, List<Kind>> KEYWORD_KINDS = Map.ofEntries(
			Map.entry("boolean", List.of(Kind.BOOLEAN)), Map.entry("char", List.of(Kind.CHAR)),
			Map.entry("string", List.of(Kind.STRING)), Map.entry("keyword", List.of(Kind.KEYWORD)),
			Map.entry("symbol", List.of(Kind.SYMBOL)), Map.entry("vector", List.of(Kind.VECTOR, Kind.MAP_ENTRY)),
			Map.entry("list", List.of(Kind.LIST, Kind.LAZY_SEQ)), Map.entry("map", List.of(Kind.MAP, Kind.SORTED_MAP)),
			Map.entry("set", List.of(Kind.SET, Kind.SORTED_SET)), Map.entry("function", List.of(Kind.FUNCTION)),
			Map.entry("atom", List.of(Kind.ATOM)), Map.entry("pattern", List.of(Kind.PATTERN)),
			Map.entry("matcher", List.of(Kind.MATCHER)), Map.entry("reify", List.of(Kind.REIFY)));

	/**
	 * The bases a kind's class row holds: the bases of every class its values have, each
	 * once, but those classes themselves, so {@code (parents String)} is the oracle's
	 * six. A class of its values that does not read as the kind ({@link #isKindClass}: a
	 * vector may be a {@code MapEntry} here) is a base itself.
	 * @param keywordName the kind's keyword, without the colon
	 * @return the binary names
	 */
	static List<Kind> keywordKinds(String keywordName) {
		return Objects.requireNonNull(KEYWORD_KINDS.get(keywordName));
	}

	static List<String> kindBases(String keywordName) {
		Set<String> bases = new LinkedHashSet<>();
		List<Kind> kinds = Objects.requireNonNull(KEYWORD_KINDS.get(keywordName));
		for (Kind kind : kinds) {
			bases.addAll(kind == Kind.MAP_ENTRY ? kind.own : kind.bases);
		}
		kinds.forEach(kind -> kind.own.stream().filter(ClojureValueClasses::isKindClass).forEach(bases::remove));
		return List.copyOf(bases);
	}

	/**
	 * Whether a class value of the class reads as a kind's keyword ({@code clojure.lisp},
	 * {@code %clojure-class-kinds}): the class {@code class} answers for the values of a
	 * kind with a keyword, a function's {@code AFunction} -- and no {@code MapEntry},
	 * which {@code class} answers for no value.
	 * @param className the class's binary name
	 * @return {@code true} for one
	 */
	static boolean isKindClass(String className) {
		return kindOfClass(className) != null;
	}

	/**
	 * The keyword {@code class} answers in a dispatch function for the values of a class
	 * ({@code clojure.lisp}, {@code %clojure-class-kinds}), or null for a class no kind
	 * with a keyword has ({@link #isKindClass}) -- an interface or a superclass of a
	 * kind's class among them, which other values may have too.
	 * @param className the class's binary name
	 * @return the keyword's name, or null
	 */
	static @Nullable String kindOfClass(String className) {
		if (className.equals("clojure.lang.AFunction")) {
			return "function";
		}
		for (Map.Entry<String, List<Kind>> entry : KEYWORD_KINDS.entrySet()) {
			for (Kind kind : entry.getValue()) {
				if (kind != Kind.MAP_ENTRY && kind.own.contains(className)) {
					return entry.getKey();
				}
			}
		}
		return null;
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
		ctx.noteClassValue(fqn);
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
