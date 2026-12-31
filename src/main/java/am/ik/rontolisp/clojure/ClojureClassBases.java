package am.ik.rontolisp.clojure;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * The bases of the classes a class keyword may name -- the oracle's {@code bases}: the
 * superclass first, then the direct interfaces -- so {@code isa?}, {@code parents} and
 * {@code ancestors} follow Java inheritance the way the oracle does. The throwable half
 * extends {@link ClojureThrowables#PARENTS} with the interfaces, the stream half is
 * {@link #STREAM_SUPERS}, the half of the instants and the UUID
 * {@link #TIME_VALUE_SUPERS}; all are tables read off clj 1.12.6 on JDK 25 (2026-10-04,
 * the time half 2026-10-08), not reflection, so a host that reflects only what its image
 * holds resolves them alike. Any other throwable reflects, like its chain.
 */
final class ClojureClassBases {

	/** The root of every class's supers but an interface's. */
	static final String OBJECT = "java.lang.Object";

	/**
	 * The superclass of each stream class {@code class} answers ({@code clojure.lisp},
	 * {@code %clojure-stream-class}) and of theirs below {@code Writer} and
	 * {@code Reader}: the stream half of the class chains, as
	 * {@link ClojureThrowables#PARENTS} is the throwable half.
	 */
	static final Map<String, String> STREAM_SUPERS = Map.of("java.io.StringWriter", "java.io.Writer",
			"java.io.PrintWriter", "java.io.Writer", "java.io.OutputStreamWriter", "java.io.Writer",
			"java.io.BufferedWriter", "java.io.Writer", "java.io.BufferedReader", "java.io.Reader",
			"clojure.lang.LineNumberingPushbackReader", "java.io.PushbackReader", "java.io.PushbackReader",
			"java.io.FilterReader", "java.io.FilterReader", "java.io.Reader");

	/** The stream classes below {@code Object} that no other stream class extends. */
	private static final Set<String> STREAM_ROOTS = Set.of("java.io.Writer", "java.io.Reader");

	/**
	 * The superclass of each class a {@code clojure.java.io} value's {@code class}
	 * answers that is no character stream ({@code ClojureIoLowering.CLASSES}), and of
	 * theirs below {@code Object}: a dispatch value or a hierarchy argument spelling one
	 * lowers to the keyword {@code class} answers.
	 */
	static final Map<String, String> IO_SUPERS = Map.ofEntries(Map.entry("java.io.File", OBJECT),
			Map.entry("java.net.URL", OBJECT), Map.entry("java.net.URI", OBJECT),
			Map.entry("java.nio.charset.Charset", OBJECT), Map.entry("sun.nio.cs.UTF_8", "java.nio.charset.Charset"),
			Map.entry("sun.nio.cs.ISO_8859_1", "java.nio.charset.Charset"),
			Map.entry("sun.nio.cs.US_ASCII", "java.nio.charset.Charset"),
			Map.entry("sun.nio.cs.UTF_16", "java.nio.charset.Charset"),
			Map.entry("sun.nio.cs.UTF_16BE", "java.nio.charset.Charset"),
			Map.entry("sun.nio.cs.UTF_16LE", "java.nio.charset.Charset"),
			Map.entry("java.io.BufferedInputStream", "java.io.FilterInputStream"),
			Map.entry("java.io.FilterInputStream", "java.io.InputStream"), Map.entry("java.io.InputStream", OBJECT),
			Map.entry("java.io.BufferedOutputStream", "java.io.FilterOutputStream"),
			Map.entry("java.io.FilterOutputStream", "java.io.OutputStream"), Map.entry("java.io.OutputStream", OBJECT),
			Map.entry("java.io.ByteArrayInputStream", "java.io.InputStream"),
			Map.entry("java.io.ByteArrayOutputStream", "java.io.OutputStream"),
			// the classes of rontolisp.http-client's :as :stream body, and of an http:
			// URL's openStream
			Map.entry("java.util.zip.GZIPInputStream", "java.util.zip.InflaterInputStream"),
			Map.entry("java.util.zip.InflaterInputStream", "java.io.FilterInputStream"),
			Map.entry("jdk.internal.net.http.ResponseSubscribers$HttpResponseInputStream", "java.io.InputStream"),
			Map.entry("sun.net.www.protocol.http.HttpURLConnection$HttpInputStream", "java.io.FilterInputStream"),
			// the class of a Ring request :body
			Map.entry(ClojureIoLowering.RING_INPUT, "jakarta.servlet.ServletInputStream"),
			Map.entry("jakarta.servlet.ServletInputStream", "java.io.InputStream"));

	/**
	 * The superclass of each class an instant {@code class} answers that has one below
	 * {@code Object}: the time half of the class chains.
	 */
	static final Map<String, String> TIME_VALUE_SUPERS = Map.of("java.sql.Timestamp", "java.util.Date",
			"java.util.GregorianCalendar", "java.util.Calendar");

	/**
	 * The superclass of each class a number's {@code class} answers
	 * ({@code clojure.lisp}, {@code %clojure-number-class}, and a decimal's
	 * {@code java.math.BigDecimal}): the number half of the class chains, read off clj
	 * 1.12.6 on JDK 25 (2026-10-29). {@code Number}'s own is {@code Object}.
	 */
	static final Map<String, String> NUMBER_SUPERS = Map.of("java.lang.Long", "java.lang.Number", "java.lang.Double",
			"java.lang.Number", "clojure.lang.Ratio", "java.lang.Number", "clojure.lang.BigInt", "java.lang.Number",
			"java.math.BigDecimal", "java.lang.Number");

	/** The root of the number half. */
	static final String NUMBER = "java.lang.Number";

	/** The classes of the instants and the UUID whose superclass is {@code Object}. */
	private static final Set<String> TIME_VALUE_ROOTS = Set.of("java.util.Date", "java.util.Calendar",
			"java.util.UUID");

	/**
	 * The class keyword an {@code extend} of a class of the instants and the UUID
	 * dispatches on: the class's own, but for {@code Calendar}, whose one class here is
	 * {@code GregorianCalendar} (a protocol's rows are looked up by the exact class).
	 */
	static final Map<String, String> TIME_VALUE_DISPATCH = Map.of("java.util.Date", "java.util.Date",
			"java.sql.Timestamp", "java.sql.Timestamp", "java.util.Calendar", "java.util.GregorianCalendar",
			"java.util.GregorianCalendar", "java.util.GregorianCalendar", "java.util.UUID", "java.util.UUID");

	/**
	 * The direct interfaces of the tabled classes that have any, and the bases of the
	 * interfaces among their supers (an interface's bases are its superinterfaces).
	 */
	static final Map<String, List<String>> INTERFACES = Map.ofEntries(
			Map.entry("java.lang.Throwable", List.of("java.io.Serializable")),
			Map.entry("clojure.lang.ExceptionInfo", List.of("clojure.lang.IExceptionInfo")),
			Map.entry("clojure.lang.Compiler$CompilerException", List.of("clojure.lang.IExceptionInfo")),
			Map.entry("clojure.lang.LispReader$ReaderException", List.of("clojure.lang.IExceptionInfo")),
			Map.entry("java.io.Writer", List.of("java.lang.Appendable", "java.io.Closeable", "java.io.Flushable")),
			Map.entry("java.io.Reader", List.of("java.lang.Readable", "java.io.Closeable")),
			Map.entry("java.io.Closeable", List.of("java.lang.AutoCloseable")),
			Map.entry("java.io.File", List.of("java.io.Serializable", "java.lang.Comparable")),
			Map.entry("java.net.URL", List.of("java.io.Serializable")),
			Map.entry("java.net.URI", List.of("java.lang.Comparable", "java.io.Serializable")),
			Map.entry("java.nio.charset.Charset", List.of("java.lang.Comparable")),
			Map.entry("java.io.InputStream", List.of("java.io.Closeable")),
			Map.entry("java.io.OutputStream", List.of("java.io.Closeable", "java.io.Flushable")),
			Map.entry("java.util.Date", List.of("java.io.Serializable", "java.lang.Cloneable", "java.lang.Comparable")),
			Map.entry("java.util.Calendar",
					List.of("java.io.Serializable", "java.lang.Cloneable", "java.lang.Comparable")),
			Map.entry("java.util.UUID", List.of("java.io.Serializable", "java.lang.Comparable")),
			Map.entry(NUMBER, List.of("java.io.Serializable")),
			Map.entry("java.lang.Long",
					List.of("java.lang.Comparable", "java.lang.constant.Constable", "java.lang.constant.ConstantDesc")),
			Map.entry("java.lang.Double",
					List.of("java.lang.Comparable", "java.lang.constant.Constable", "java.lang.constant.ConstantDesc")),
			Map.entry("clojure.lang.Ratio", List.of("java.lang.Comparable")),
			Map.entry("clojure.lang.BigInt", List.of("clojure.lang.IHashEq")),
			Map.entry("java.math.BigDecimal", List.of("java.lang.Comparable")));

	/** The interfaces among the tabled classes' supers. */
	static final Set<String> TABLED_INTERFACES = Set.of("java.io.Serializable", "clojure.lang.IExceptionInfo",
			"java.lang.Appendable", "java.io.Closeable", "java.io.Flushable", "java.lang.Readable",
			"java.lang.AutoCloseable", "java.lang.Cloneable", "java.lang.Comparable", "java.lang.constant.Constable",
			"java.lang.constant.ConstantDesc", "clojure.lang.IHashEq");

	/**
	 * The bases of the {@code clojure.lang} classes the other tables leave out and of the
	 * JDK classes the kinds' and their supers name, one class a line: its name, its
	 * superclass ({@code -} for an interface), then its interfaces in
	 * {@code getInterfaces} order. The lines are {@code clojure.lisp}'s of the same
	 * classes ({@code %clojure-class-bases-text}, what {@code bases} of a designator
	 * reads).
	 */
	static final Map<String, List<String>> LANG = lines(
			"""
					clojure.asm.Opcodes -
					clojure.lang.AFn java.lang.Object clojure.lang.IFn
					clojure.lang.AFunction clojure.lang.AFn clojure.lang.IObj java.util.Comparator clojure.lang.Fn java.io.Serializable
					clojure.lang.AMapEntry clojure.lang.APersistentVector clojure.lang.IMapEntry
					clojure.lang.APersistentMap clojure.lang.AFn clojure.lang.IPersistentMap java.util.Map java.lang.Iterable java.io.Serializable clojure.lang.MapEquivalence clojure.lang.IHashEq
					clojure.lang.APersistentSet clojure.lang.AFn clojure.lang.IPersistentSet java.util.Collection java.util.Set java.io.Serializable clojure.lang.IHashEq
					clojure.lang.APersistentVector clojure.lang.AFn clojure.lang.IPersistentVector java.lang.Iterable java.util.List java.util.RandomAccess java.lang.Comparable java.io.Serializable clojure.lang.IHashEq
					clojure.lang.ARef clojure.lang.AReference clojure.lang.IRef
					clojure.lang.AReference java.lang.Object clojure.lang.IReference
					clojure.lang.ASeq clojure.lang.Obj clojure.lang.ISeq clojure.lang.Sequential java.util.List java.io.Serializable clojure.lang.IHashEq
					clojure.lang.ATransientMap clojure.lang.AFn clojure.lang.ITransientMap clojure.lang.ITransientAssociative2
					clojure.lang.ATransientSet clojure.lang.AFn clojure.lang.ITransientSet
					clojure.lang.Agent clojure.lang.ARef
					clojure.lang.Associative - clojure.lang.IPersistentCollection clojure.lang.ILookup
					clojure.lang.Atom clojure.lang.ARef clojure.lang.IAtom2
					clojure.lang.Box java.lang.Object
					clojure.lang.Compiler java.lang.Object clojure.asm.Opcodes
					clojure.lang.Cons clojure.lang.ASeq java.io.Serializable
					clojure.lang.Counted -
					clojure.lang.Delay java.lang.Object clojure.lang.IDeref clojure.lang.IPending
					clojure.lang.Fn -
					clojure.lang.IAtom -
					clojure.lang.IAtom2 - clojure.lang.IAtom
					clojure.lang.IBlockingDeref -
					clojure.lang.IChunk - clojure.lang.Indexed
					clojure.lang.IChunkedSeq - clojure.lang.ISeq clojure.lang.Sequential
					clojure.lang.IDeref - java.util.function.Supplier java.util.function.BooleanSupplier java.util.function.IntSupplier java.util.function.LongSupplier java.util.function.DoubleSupplier
					clojure.lang.IDrop -
					clojure.lang.IEditableCollection -
					clojure.lang.IFn - java.util.concurrent.Callable java.lang.Runnable
					clojure.lang.IKVReduce -
					clojure.lang.IKeywordLookup -
					clojure.lang.ILookup -
					clojure.lang.IMapEntry - java.util.Map$Entry
					clojure.lang.IMapIterable -
					clojure.lang.IMeta -
					clojure.lang.IObj - clojure.lang.IMeta
					clojure.lang.IPending -
					clojure.lang.IPersistentCollection - clojure.lang.Seqable
					clojure.lang.IPersistentList - clojure.lang.Sequential clojure.lang.IPersistentStack
					clojure.lang.IPersistentMap - java.lang.Iterable clojure.lang.Associative clojure.lang.Counted
					clojure.lang.IPersistentSet - clojure.lang.IPersistentCollection clojure.lang.Counted
					clojure.lang.IPersistentStack - clojure.lang.IPersistentCollection
					clojure.lang.IPersistentVector - clojure.lang.Associative clojure.lang.Sequential clojure.lang.IPersistentStack clojure.lang.Reversible clojure.lang.Indexed
					clojure.lang.IProxy -
					clojure.lang.IRecord -
					clojure.lang.IReduce - clojure.lang.IReduceInit
					clojure.lang.IReduceInit -
					clojure.lang.IRef - clojure.lang.IDeref
					clojure.lang.IReference - clojure.lang.IMeta
					clojure.lang.ISeq - clojure.lang.IPersistentCollection
					clojure.lang.ITransientAssociative - clojure.lang.ITransientCollection clojure.lang.ILookup
					clojure.lang.ITransientAssociative2 - clojure.lang.ITransientAssociative
					clojure.lang.ITransientCollection -
					clojure.lang.ITransientMap - clojure.lang.ITransientAssociative clojure.lang.Counted
					clojure.lang.ITransientSet - clojure.lang.ITransientCollection clojure.lang.Counted
					clojure.lang.ITransientVector - clojure.lang.ITransientAssociative clojure.lang.Indexed
					clojure.lang.IType -
					clojure.lang.Indexed - clojure.lang.Counted
					clojure.lang.Keyword java.lang.Object clojure.lang.IFn java.lang.Comparable clojure.lang.Named java.io.Serializable clojure.lang.IHashEq
					clojure.lang.LazilyPersistentVector java.lang.Object
					clojure.lang.LazySeq clojure.lang.Obj clojure.lang.ISeq clojure.lang.Sequential java.util.List clojure.lang.IPending clojure.lang.IHashEq
					clojure.lang.MapEntry clojure.lang.AMapEntry
					clojure.lang.MapEquivalence -
					clojure.lang.MultiFn clojure.lang.AFn
					clojure.lang.Named -
					clojure.lang.Namespace clojure.lang.AReference java.io.Serializable
					clojure.lang.Numbers java.lang.Object
					clojure.lang.Obj java.lang.Object clojure.lang.IObj java.io.Serializable
					clojure.lang.PersistentArrayMap clojure.lang.APersistentMap clojure.lang.IObj clojure.lang.IEditableCollection clojure.lang.IMapIterable clojure.lang.IKVReduce clojure.lang.IDrop
					clojure.lang.PersistentArrayMap$TransientArrayMap clojure.lang.ATransientMap
					clojure.lang.PersistentHashMap clojure.lang.APersistentMap clojure.lang.IEditableCollection clojure.lang.IObj clojure.lang.IMapIterable clojure.lang.IKVReduce
					clojure.lang.PersistentHashMap$TransientHashMap clojure.lang.ATransientMap
					clojure.lang.PersistentHashSet clojure.lang.APersistentSet clojure.lang.IObj clojure.lang.IEditableCollection
					clojure.lang.PersistentHashSet$TransientHashSet clojure.lang.ATransientSet
					clojure.lang.PersistentList clojure.lang.ASeq clojure.lang.IPersistentList clojure.lang.IReduce java.util.List clojure.lang.Counted
					clojure.lang.PersistentList$EmptyList clojure.lang.Obj clojure.lang.IPersistentList java.util.List clojure.lang.ISeq clojure.lang.Counted clojure.lang.IHashEq
					clojure.lang.PersistentTreeMap clojure.lang.APersistentMap clojure.lang.IObj clojure.lang.Reversible clojure.lang.Sorted clojure.lang.IKVReduce
					clojure.lang.PersistentTreeSet clojure.lang.APersistentSet clojure.lang.IObj clojure.lang.Reversible clojure.lang.Sorted
					clojure.lang.PersistentVector clojure.lang.APersistentVector clojure.lang.IObj clojure.lang.IEditableCollection clojure.lang.IReduce clojure.lang.IKVReduce clojure.lang.IDrop
					clojure.lang.PersistentVector$TransientVector clojure.lang.AFn clojure.lang.ITransientVector clojure.lang.ITransientAssociative2 clojure.lang.Counted
					clojure.lang.RT java.lang.Object
					clojure.lang.ReaderConditional java.lang.Object clojure.lang.ILookup
					clojure.lang.Reduced java.lang.Object clojure.lang.IDeref
					clojure.lang.Ref clojure.lang.ARef clojure.lang.IFn java.lang.Comparable clojure.lang.IRef
					clojure.lang.Reversible -
					clojure.lang.SeqIterator java.lang.Object java.util.Iterator
					clojure.lang.Seqable -
					clojure.lang.Sequential -
					clojure.lang.Settable -
					clojure.lang.Sorted -
					clojure.lang.Symbol clojure.lang.AFn clojure.lang.IObj java.lang.Comparable clojure.lang.Named java.io.Serializable clojure.lang.IHashEq
					clojure.lang.TaggedLiteral java.lang.Object clojure.lang.ILookup
					clojure.lang.Util java.lang.Object
					clojure.lang.Var clojure.lang.ARef clojure.lang.IFn clojure.lang.IRef clojure.lang.Settable java.io.Serializable
					clojure.lang.Var$Unbound clojure.lang.AFn
					clojure.lang.Volatile java.lang.Object clojure.lang.IDeref
					java.lang.Boolean java.lang.Object java.io.Serializable java.lang.Comparable java.lang.constant.Constable
					java.lang.CharSequence -
					java.lang.Character java.lang.Object java.io.Serializable java.lang.Comparable java.lang.constant.Constable
					java.lang.Iterable -
					java.lang.Runnable -
					java.lang.String java.lang.Object java.io.Serializable java.lang.Comparable java.lang.CharSequence java.lang.constant.Constable java.lang.constant.ConstantDesc
					java.util.Collection - java.lang.Iterable
					java.util.Comparator -
					java.util.Iterator -
					java.util.List - java.util.SequencedCollection
					java.util.Map -
					java.util.Map$Entry -
					java.util.RandomAccess -
					java.util.SequencedCollection - java.util.Collection
					java.util.Set - java.util.Collection
					java.util.concurrent.Callable -
					java.util.function.BooleanSupplier -
					java.util.function.DoubleSupplier -
					java.util.function.IntSupplier -
					java.util.function.LongSupplier -
					java.util.function.Supplier -
					java.util.regex.MatchResult -
					java.util.regex.Matcher java.lang.Object java.util.regex.MatchResult
					java.util.regex.Pattern java.lang.Object java.io.Serializable
					""");

	/**
	 * The bases of the classes a value's {@code class} answers that no table above holds,
	 * and of their supers: a class value's, a byte array's, a math context's and a
	 * rounding mode's.
	 */
	static final Map<String, List<String>> OTHERS = lines(
			"""
					[B java.lang.Object java.lang.Cloneable java.io.Serializable
					java.lang.Class java.lang.Object java.io.Serializable java.lang.reflect.GenericDeclaration java.lang.reflect.Type java.lang.reflect.AnnotatedElement java.lang.invoke.TypeDescriptor$OfField java.lang.constant.Constable
					java.lang.Enum java.lang.Object java.lang.constant.Constable java.lang.Comparable java.io.Serializable
					java.lang.invoke.TypeDescriptor -
					java.lang.invoke.TypeDescriptor$OfField - java.lang.invoke.TypeDescriptor
					java.lang.reflect.AnnotatedElement -
					java.lang.reflect.GenericDeclaration - java.lang.reflect.AnnotatedElement
					java.lang.reflect.Type -
					java.math.MathContext java.lang.Object java.io.Serializable
					java.math.RoundingMode java.lang.Enum
					""");

	private static Map<String, List<String>> lines(String text) {
		Map<String, List<String>> bases = new LinkedHashMap<>();
		for (String line : text.split("\n")) {
			List<String> words = List.of(line.split(" "));
			bases.put(words.get(0), words.subList(words.get(1).equals("-") ? 2 : 1, words.size()));
		}
		return Map.copyOf(bases);
	}

	/**
	 * The classes a condition's class may answer without the program naming them: every
	 * class the run-time library and the lowering throw -- the refusal carriers'
	 * ({@link ClojureRefusals#CLASSES}), the runtime errors'
	 * ({@code %clojure-error-chain}), {@code ex-info}'s {@code ExceptionInfo} and the
	 * classes of a failed future, the HTTP client's timeouts and a cut compressed reply.
	 * Each has its row wherever a class the program asks about is above it, so a
	 * condition's class value walks to them on every backend.
	 */
	static final List<String> RUNTIME_THROWABLES = runtimeThrowables();

	private static List<String> runtimeThrowables() {
		List<String> classes = new ArrayList<>(new java.util.TreeSet<>(ClojureRefusals.CLASSES.values()));
		classes.addAll(List.of("clojure.lang.ExceptionInfo", "java.io.EOFException",
				"java.net.http.HttpConnectTimeoutException", "java.net.http.HttpTimeoutException",
				"java.util.concurrent.CompletionException", "java.util.concurrent.ExecutionException"));
		classes.sort(null);
		return List.copyOf(classes);
	}

	/**
	 * The keywords {@code class} answers for a core kind (the
	 * {@code ClojureDispatchLowering
	 * classForm} arms but nil's, exceptions', streams' and numbers'): each stands for the
	 * host classes of its values -- {@code :map} is {@code PersistentArrayMap},
	 * {@code PersistentHashMap}... -- so its row holds the bases of them all
	 * ({@link ClojureValueClasses#kindBases}).
	 */
	static final List<String> KINDS = List.of("boolean", "keyword", "symbol", "char", "string", "set", "map", "vector",
			"pattern", "matcher", "list", "function", "atom", "reify");

	/** The numbers' classes every program's values may have. */
	static final List<String> NUMBERS = List.of("java.lang.Long", "java.lang.Double", "clojure.lang.Ratio",
			"clojure.lang.BigInt");

	/**
	 * The classes {@code class} answers for the values only some programs make, by the
	 * family of arms whose producers make them: the classes that family's arm of the
	 * class tag answers ({@link ClojureDispatchLowering#classTagForm}), so a program
	 * shedding the arm sheds their rows.
	 * @return the classes, in the families' order
	 */
	static Map<ClojureArms.Family, List<String>> valueClasses() {
		Map<ClojureArms.Family, List<String>> classes = new EnumMap<>(ClojureArms.Family.class);
		classes.put(ClojureArms.Family.EXCEPTION, RUNTIME_THROWABLES);
		classes.put(ClojureArms.Family.STREAM,
				List.of("java.io.OutputStreamWriter", "java.io.PrintWriter", "java.io.StringWriter",
						"clojure.lang.LineNumberingPushbackReader", "java.io.BufferedWriter",
						"java.io.BufferedReader"));
		classes.put(ClojureArms.Family.LINE_READER, List.of("clojure.lang.LineNumberingPushbackReader"));
		classes.put(ClojureArms.Family.IO,
				List.of("java.io.File", "java.net.URL", "java.net.URI", "java.io.BufferedReader",
						"java.io.BufferedWriter", "java.io.BufferedInputStream", "java.io.BufferedOutputStream",
						"java.io.ByteArrayInputStream", "java.io.ByteArrayOutputStream", "sun.nio.cs.UTF_8",
						"sun.nio.cs.ISO_8859_1", "sun.nio.cs.US_ASCII", "sun.nio.cs.UTF_16", "sun.nio.cs.UTF_16BE",
						"sun.nio.cs.UTF_16LE", ClojureIoLowering.RING_INPUT));
		classes.put(ClojureArms.Family.FETCH,
				List.of("java.util.zip.GZIPInputStream",
						"jdk.internal.net.http.ResponseSubscribers$HttpResponseInputStream",
						"sun.net.www.protocol.http.HttpURLConnection$HttpInputStream"));
		classes.put(ClojureArms.Family.VAR, List.of("clojure.lang.Var"));
		classes.put(ClojureArms.Family.UNBOUND, List.of("clojure.lang.Var$Unbound"));
		classes.put(ClojureArms.Family.DELAY, List.of("clojure.lang.Delay"));
		classes.put(ClojureArms.Family.VOLATILE, List.of("clojure.lang.Volatile"));
		classes.put(ClojureArms.Family.TRANSIENT, List.of("clojure.lang.PersistentVector$TransientVector",
				"clojure.lang.PersistentArrayMap$TransientArrayMap", "clojure.lang.PersistentHashMap$TransientHashMap",
				"clojure.lang.PersistentHashSet$TransientHashSet"));
		classes.put(ClojureArms.Family.READER_VALUE,
				List.of("clojure.lang.ReaderConditional", "clojure.lang.TaggedLiteral"));
		classes.put(ClojureArms.Family.NAMESPACE, List.of("clojure.lang.Namespace"));
		classes.put(ClojureArms.Family.CLASS_DESIGNATOR, List.of("java.lang.Class"));
		classes.put(ClojureArms.Family.BYTES, List.of(ClojureBytesLowering.CLASS_NAME));
		classes.put(ClojureArms.Family.DECIMAL,
				List.of("java.math.BigDecimal", "java.math.MathContext", "java.math.RoundingMode"));
		classes.put(ClojureArms.Family.INSTANT,
				List.of("java.util.Date", "java.sql.Timestamp", "java.util.GregorianCalendar"));
		classes.put(ClojureArms.Family.UUID, List.of("java.util.UUID"));
		return classes;
	}

	private ClojureClassBases() {
	}

	/**
	 * The bases of the class with this name, or null when it is none a class keyword
	 * names here: a tabled class, an interface among their supers, {@code Object}, or a
	 * throwable host reflection resolves.
	 * @param name the class's binary name
	 * @return its superclass then its interfaces, empty for {@code Object} and a root
	 * interface
	 */
	static @Nullable List<String> basesOf(String name) {
		if (name.equals(OBJECT)) {
			return List.of();
		}
		if (TABLED_INTERFACES.contains(name)) {
			return INTERFACES.getOrDefault(name, List.of());
		}
		String superclass = ClojureThrowables.PARENTS.get(name);
		if (superclass == null) {
			superclass = STREAM_SUPERS.get(name);
		}
		if (superclass == null) {
			superclass = IO_SUPERS.get(name);
		}
		if (superclass == null) {
			superclass = TIME_VALUE_SUPERS.get(name);
		}
		if (superclass == null) {
			superclass = NUMBER_SUPERS.get(name);
		}
		if (superclass == null && (name.equals(ClojureThrowables.THROWABLE) || STREAM_ROOTS.contains(name)
				|| TIME_VALUE_ROOTS.contains(name) || name.equals(NUMBER))) {
			superclass = OBJECT;
		}
		if (superclass != null) {
			List<String> bases = new ArrayList<>();
			bases.add(superclass);
			bases.addAll(INTERFACES.getOrDefault(name, List.of()));
			return bases;
		}
		return ClojureThrowables.chainOf(name) != null ? reflectedBases(name) : null;
	}

	/** The bases host reflection answers, or null when the class does not resolve. */
	private static @Nullable List<String> reflectedBases(String name) {
		ClojureJavaClasses.JavaClass type = ClojureHostClasses.find(name);
		if (type == null) {
			return null;
		}
		List<String> bases = new ArrayList<>();
		String superclass = type.superclass();
		if (superclass != null) {
			bases.add(superclass);
		}
		bases.addAll(type.interfaces());
		return bases;
	}

	/**
	 * The bases of any class: the tables first ({@link #basesOf}, {@link #LANG},
	 * {@link #OTHERS}), then reflection, or null for a class neither knows.
	 */
	static @Nullable List<String> superBasesOf(String name) {
		List<String> bases = basesOf(name);
		if (bases == null) {
			bases = LANG.get(name);
		}
		if (bases == null) {
			bases = OTHERS.get(name);
		}
		return bases != null ? bases : reflectedBases(name);
	}

	/**
	 * Whether a spelling of this class lowers to its class keyword: a throwable, a stream
	 * class, a class of the instants, the UUID or the numbers, an interface among their
	 * supers, or {@code Object}.
	 */
	static boolean isChained(String name) {
		return basesOf(name) != null;
	}

	/**
	 * Whether a table here holds the class: one whose spelling lowers to its class
	 * keyword ({@link #isChained}), or a class or an interface over the core kinds'
	 * values ({@link #LANG}, {@link #OTHERS}).
	 */
	static boolean isTabled(String name) {
		return isChained(name) || LANG.containsKey(name) || OTHERS.containsKey(name);
	}

	/**
	 * The classes of the instants below the class: what a spelling of
	 * {@code java.util.Date} records beside its own row, so the class keyword of a
	 * Timestamp walks to it, while a spelling of {@code Object} or an interface, which
	 * every class reaches, records none of them.
	 * @param name the spelled class
	 * @return the subclasses, sorted
	 */
	static List<String> timeValueSubclassesOf(String name) {
		List<String> subclasses = new ArrayList<>();
		for (Map.Entry<String, String> entry : TIME_VALUE_SUPERS.entrySet()) {
			if (entry.getValue().equals(name)) {
				subclasses.add(entry.getKey());
			}
		}
		subclasses.sort(null);
		return subclasses;
	}

	/**
	 * Whether the class is a stream class {@code class} may answer or a superclass of
	 * one.
	 */
	static boolean isStreamClass(String name) {
		return STREAM_SUPERS.containsKey(name) || STREAM_SUPERS.containsValue(name);
	}

	/**
	 * The class's supers (the oracle's {@code supers}): every base, and every base's
	 * supers.
	 * @param name a class {@link #basesOf} resolves
	 * @return its supers, nearest first
	 */
	static Set<String> supersOf(String name) {
		Set<String> supers = new LinkedHashSet<>();
		List<String> bases = superBasesOf(name);
		if (bases != null) {
			for (String base : bases) {
				if (supers.add(base)) {
					supers.addAll(supersOf(base));
				}
			}
		}
		return supers;
	}

	/**
	 * Adds the bases of a class and of each of its supers, a class no table and no
	 * reflection knows left out.
	 * @param name the class's binary name
	 * @param classes the bases so far, by class; what it holds is not read again
	 */
	static void collectBases(String name, Map<String, List<String>> classes) {
		if (classes.containsKey(name)) {
			return;
		}
		List<String> bases = superBasesOf(name);
		if (bases == null) {
			return;
		}
		classes.put(name, bases);
		for (String base : bases) {
			collectBases(base, classes);
		}
	}

	/**
	 * The nearest of some classes among the bases of a class and their supers: each base
	 * that is one of them and the nearest of any other base's own, but one another of the
	 * answer reaches.
	 * @param bases the class's bases
	 * @param asked the classes
	 * @return the nearest ones, in the bases' order
	 */
	static List<String> nearest(List<String> bases, Set<String> asked) {
		Set<String> found = new LinkedHashSet<>();
		for (String base : bases) {
			if (asked.contains(base)) {
				found.add(base);
			}
			else {
				List<String> further = superBasesOf(base);
				if (further != null) {
					found.addAll(nearest(further, asked));
				}
			}
		}
		Set<String> reached = new HashSet<>();
		found.forEach(name -> reached.addAll(supersOf(name)));
		return found.stream().filter(name -> !reached.contains(name)).toList();
	}

	/**
	 * The bases of several classes, each once, but the classes themselves.
	 * @param names the classes, each one a table here holds
	 * @return the bases, in the classes' order
	 */
	static List<String> basesOfAll(List<String> names) {
		Set<String> bases = new LinkedHashSet<>();
		for (String name : names) {
			bases.addAll(Objects.requireNonNull(superBasesOf(name), name));
		}
		names.forEach(bases::remove);
		return List.copyOf(bases);
	}

	/**
	 * The classes a value's {@code class} may answer without the program naming them: the
	 * runtime errors', the streams', the other {@code clojure.java.io} values' and the
	 * numbers'.
	 */
	static List<String> implicitClasses() {
		List<String> classes = new ArrayList<>(RUNTIME_THROWABLES);
		classes.addAll(NUMBER_SUPERS.keySet().stream().sorted().toList());
		classes.addAll(STREAM_SUPERS.keySet().stream().sorted().toList());
		classes.addAll(List.of("java.io.BufferedInputStream", "java.io.BufferedOutputStream", "java.io.File",
				"java.net.URI", "java.net.URL", ClojureIoLowering.RING_INPUT));
		return classes;
	}

}
