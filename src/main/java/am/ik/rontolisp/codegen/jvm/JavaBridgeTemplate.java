package am.ik.rontolisp.codegen.jvm;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;

import org.jspecify.annotations.Nullable;

/**
 * The {@code java:} interop runtime injected into a compiled {@code .class} program. This
 * is a rewrite of the interpreter's {@code eval/JavaInterop} against the compiled runtime
 * value representation ({@code null} = nil, {@code Long} = integer, {@code BigInteger} =
 * bignum, {@code Double} = float, a {@code String} with surrounding quotes = string, any
 * other {@code String} = symbol ({@code "T"} = true), {@code Character} = character, an
 * exact {@code Object[]} = cons cell or (with an {@code Integer} head) a function value,
 * an {@code ArrayList} with a leading {@code Object[]} of dimension sizes = array, a
 * header-carrying {@code double[]} / {@code float[]} / {@code short[]} / {@code long[]} /
 * {@code byte[]} = specialized array); the overload selection costs and tie-breaking are
 * identical, so a program behaves the same interpreted and compiled.
 *
 * <p>
 * The class is never referenced by the rontolisp code base at runtime. Its compiled
 * bytecode is read from the classpath by {@link JvmJavaRuntimeBuilder}, renamed after the
 * compiled program ({@code <Program>$JavaBridge}, in the program's package: the entry
 * points are package-private), and written beside the program as an ordinary class file
 * -- never defined at run time, which a GraalVM native image cannot do. Because it is
 * compiled with the project's Java release, running a compiled program that uses
 * {@code java:} requires a JRE at least as new as the one rontolisp was built with (other
 * programs keep running on any Java 6+ JVM).
 *
 * <p>
 * Design constraints: no nested classes or records (each would become a second class file
 * the rename does not carry -- lambdas are fine, they stay in this class file) and no
 * references to other rontolisp classes (the bytes must stand alone). Lisp callables (for
 * {@code java:proxy} and auto-proxied arguments) are applied through the generated
 * program's {@code _apply(Object, Object)} eval-runtime method, handed over as a
 * {@link Method} by {@link #bind(Class)} from the emitted {@code _javaInit}.
 */
final class JavaBridgeTemplate {

	// Conversion cost of a single argument against a parameter type: lower is a better
	// (more specific, less lossy) match. Values mirror eval/JavaInterop exactly.
	private static final int COST_EXACT = 0;

	private static final int COST_WIDEN = 1;

	private static final int COST_CONVERT = 2;

	private static final int COST_NARROW = 4;

	private static final int COST_BOXED = 6;

	// A function where java.util.concurrent.Callable is expected: before every other
	// interface (mirrors compiler/JavaOverloads.COST_FUNCTION_CALLABLE).
	private static final int COST_FUNCTION_CALLABLE = 7;

	private static final int COST_PROXY = 8;

	// A function where java.lang.Object is expected: after every interface it implements,
	// before any other (mirrors compiler/JavaOverloads.COST_FUNCTION_OBJECT).
	private static final int COST_FUNCTION_OBJECT = 9;

	// A function where an interface of no single abstract method is expected: after every
	// functional one and Object (mirrors JavaOverloads.COST_PROXY_NOT_FUNCTIONAL).
	private static final int COST_PROXY_NOT_FUNCTIONAL = 10;

	private static final int COST_VARARGS = 10;

	private static final int NO_MATCH = -1;

	// How marshal() converts a function value (mirrors eval/JavaInterop): to nothing --
	// a value a java:reify / java:proxy function answers --, to the interface's
	// java:proxy -- an argument --, or, at a call ending in :functional, to the
	// implementation calling the function with each abstract method's arguments. The
	// mode is the low bits (FUNCTIONS_MODE); FUNCTIONS_JAVA_FALSE beside it makes the
	// implementation hand its function Java's false as |false| (:java-false), and
	// FUNCTIONS_OCTETS makes the call answer a byte[] as an (unsigned-byte 8) vector
	// (:octets), and the implementation hand its function one: Java's own array.
	private static final int FUNCTIONS_NONE = 0;

	private static final int FUNCTIONS_PROXY = 1;

	private static final int FUNCTIONS_BY_ARGUMENTS = 2;

	private static final int FUNCTIONS_MODE = 3;

	private static final int FUNCTIONS_JAVA_FALSE = 4;

	private static final int FUNCTIONS_OCTETS = 8;

	// The keywords a java: call may end in after its arguments (a java:proxy / java:reify
	// after its callable or last function), mirroring compiler/JavaMarkers; a keyword
	// compiles to its name.
	private static final String FUNCTIONAL_MARKER = ":FUNCTIONAL";

	private static final String JAVA_FALSE_MARKER = ":JAVA-FALSE";

	private static final String OCTETS_MARKER = ":OCTETS";

	// The keyword a java: form may end in followed by a function (mirrors
	// compiler/JavaMarkers.through): Java calls each function the form converts, or the
	// implementation it makes calls, through that function -- (f function kind resolved
	// args), kind how Java takes the answer (answerKind) and resolved nil, a site left to
	// run time choosing its member as it runs -- and takes what it answers.
	private static final String THROUGH_MARKER = ":THROUGH";

	// The interfaces Clojure's fn is: after :functional and :java-false a function
	// converted to one of them, or where Object is expected, is one object implementing
	// all three and standing for it (mirrors JavaImplementation.FUNCTION_INTERFACES and
	// JavaImplementations.functionObject, both in compiler/).
	private static final List<String> FUNCTION_INTERFACES = List.of("java.lang.Runnable",
			"java.util.concurrent.Callable", "java.util.Comparator");

	// The class the object a function is names itself by (mirrors
	// compiler/JavaImplementation.FUNCTION_CLASS).
	private static final String FUNCTION_CLASS = "clojure.lang.AFunction";

	// The refusal of a function where java.lang.Object is expected at any other call
	// (mirrors compiler/JavaImplementation.FUNCTION_OBJECT_REFUSAL).
	private static final String FUNCTION_OBJECT_REFUSAL = "java: a function where java.lang.Object is expected needs a java:handle, got ";

	// What Comparator.compare's slot key is (mirrors compiler/JavaImplementation's
	// COMPARATOR_COMPARE): a function implementing it by its arguments at a call ending
	// in :functional and :java-false may answer a boolean (comparison).
	private static final String COMPARATOR_COMPARE = "compare(java.lang.Object,java.lang.Object)";

	// Resolution caches, mirroring eval/JavaInterop: the class by name, the candidate
	// constructors / methods / field of a class, and the overload chosen for (class,
	// member, argument kinds). A kind is the smallest token of which every marshal()
	// cost is a pure function; lists and vectors have none and are resolved every call.
	// Kinds are canonical (a KIND_ constant or a Class), so a member's remembered choices
	// are scanned by identity. ConcurrentHashMap only -- a ClassValue would need a nested
	// subclass.
	private static final int CACHE_LIMIT = 4096; // a full cache is cleared, never grown

	private static final int CHOICES_PER_MEMBER = 16; // a full member starts over

	private static final String CONSTRUCTOR = "<init>";

	// A static call's member-key prefix: it chooses among static methods only, so its
	// choices are remembered apart from an instance call's (mirrors eval/JavaInterop).
	private static final String STATIC_PREFIX = "static ";

	private static final ConcurrentHashMap<String, Class<?>> CLASSES = new ConcurrentHashMap<>();

	private static final ConcurrentHashMap<Class<?>, List<Constructor<?>>> CONSTRUCTORS = new ConcurrentHashMap<>();

	private static final ConcurrentHashMap<List<Object>, List<Method>> METHODS = new ConcurrentHashMap<>();

	private static final ConcurrentHashMap<List<Object>, Field> FIELDS = new ConcurrentHashMap<>();

	// Parsed member designators: {String name, String[] tag or null}.
	private static final ConcurrentHashMap<String, Object[]> MEMBERS = new ConcurrentHashMap<>();

	// class -> member -> memos, each {Object[] kinds, Object[] overload}; an overload is
	// {Executable, Class<?>[] parameter types, Boolean packed-varargs} (plain arrays: a
	// nested record would become a second class file).
	private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Object[][]>> CHOICES = new ConcurrentHashMap<>();

	// How a java:reify of (interface, designators), or a java:proxy of an interface, is
	// implemented: its slots, resolved once.
	private static final ConcurrentHashMap<List<Object>, Map<String, Integer>> IMPLEMENTATIONS = new ConcurrentHashMap<>();

	// The designators stand-in of a java:proxy's key.
	private static final String PROXY_KEY = "proxy";

	// Object's methods a java:reify may implement and every implementation answers
	// (mirrors compiler/JavaImplementations).
	private static final List<String> OBJECT_METHODS = List.of("equals(java.lang.Object)", "hashCode()", "toString()");

	// Mirrors compiler/JavaImplementations.REIFY_USAGE.
	private static final String REIFY_USAGE = "java:reify expects (java:reify \"interface\"-or-list"
			+ " [:value v] [:class \"class\"] \"method\" function ...)";

	// The options after a java:reify's interfaces, a keyword compiled to its name
	// (mirrors am.ik.rontolisp.LispNames.JAVA_VALUE_OPTION and JAVA_CLASS_OPTION).
	private static final String VALUE_OPTION = ":VALUE";

	private static final String CLASS_OPTION = ":CLASS";

	// Mirrors compiler/JavaImplementations.PROXY_USAGE.
	private static final String PROXY_USAGE = "java:proxy expects (java:proxy \"interface\"... callable)";

	// Mirrors compiler/JavaImplementations.HANDLE_FUNCTION_USAGE.
	private static final String HANDLE_FUNCTION_USAGE = "java:handle expects"
			+ " (java:handle function :functional :java-false [:octets] [:through f])";

	private static final String KIND_NIL = "nil";

	private static final String KIND_T = "t";

	private static final String KIND_FALSE = "false";

	// The symbol java: passes as Java's false (am.ik.rontolisp.LispNames.JAVA_FALSE; this
	// class may import nothing of rontolisp): a bare String, as every compiled symbol.
	private static final String JAVA_FALSE = "false";

	private static final String KIND_INTEGER = "integer";

	private static final String KIND_BIGNUM = "bignum";

	private static final String KIND_FLOAT = "float";

	private static final String KIND_STRING_1 = "string/1";

	private static final String KIND_STRING = "string";

	private static final String KIND_CHAR = "char";

	private static final String KIND_SUPPLEMENTARY_CHAR = "char/supplementary";

	private static final String KIND_FUNCTION = "function";

	// The serialized per-kind rule table (compiler/JavaOverloads.ruleTable(); pinned by
	// JavaBridgeTemplateParityTest):
	// token|exact|widen|narrow|boxes|returnedExtras|receiver
	private static final String RULE_TABLE = """
			nil|||||boolean=0|0
			t|boolean|java.lang.Boolean||java.lang.Boolean||1
			false|boolean|java.lang.Boolean||java.lang.Boolean||1
			integer|long|int,java.lang.Long||java.lang.Long,java.lang.Integer|double=2,java.lang.Double=2,float=2,java.lang.Float=2,java.math.BigInteger=2,short=4,java.lang.Short=4,byte=4,java.lang.Byte=4|1
			bignum|java.math.BigInteger|||java.math.BigInteger||1
			float|double|java.lang.Double|float,java.lang.Float|java.lang.Double|float=4,java.lang.Float=4|1
			string/1|java.lang.String|||java.lang.String|char=4,java.lang.Character=4|1
			string|java.lang.String|||java.lang.String||1
			char|char|java.lang.Character||java.lang.Character|int=1,java.lang.Integer=1|1
			char/supplementary|long|int,java.lang.Long||java.lang.Long,java.lang.Integer||1
			function||||||0""";

	// Parsed RULE_TABLE rows keyed by kind token:
	// {token, exact, widen, narrow, boxes, returnedExtras, receiver}.
	private static final Map<String, String[]> KIND_RULES = parseRuleTable();

	private static Map<String, String[]> parseRuleTable() {
		Map<String, String[]> rules = new HashMap<>();
		for (String line : RULE_TABLE.split("\n")) {
			String[] cols = line.split("\\|", -1);
			rules.put(cols[0], cols);
		}
		return rules;
	}

	/**
	 * The generated program's {@code _apply(Object fn, Object argList)} eval-runtime
	 * method, used to apply Lisp callables from proxy invocation handlers.
	 */
	private static @Nullable Method applyMethod;

	/**
	 * The generated program's {@code _strv(Object)} character-vector renderer, or null
	 * when the program carries no array runtime (then no mutable character vector can
	 * exist). Bound reflectively beside {@code _apply}: a string a program builds with
	 * {@code concatenate} / {@code format nil} / the case family is a MUTABLE character
	 * vector on this backend ({@code .kb/string-write-runtime.md}), and every string this
	 * bridge accepts funnels through {@link #lispString(Object)}, which renders it once
	 * here -- the same one-chokepoint rule the IO/socket/fetch runtimes follow, without
	 * adding a class that must travel with the bridge or duplicating the representation
	 * walk {@code _strv} owns.
	 */
	private static @Nullable Method strvMethod;

	/**
	 * The generated program's {@code _lispToString(Object)} printer, or null when the
	 * program has none (then {@link #describe(Object)} falls back to its own minimal
	 * text). Bound beside {@code _apply}, so a message shows a value as the interpreter's
	 * does -- {@code (1 2)}, {@code 1.0e10}, {@code #(0 0)} -- and not as its Java class.
	 */
	private static @Nullable Method lispToStringMethod;

	/**
	 * The generated program's {@code _bf16Value(int)} -- the one widening of a bfloat16
	 * bit pattern the program's own {@code aref} reads through -- or null when the
	 * program carries no packed float runtime (then no {@code short[]} bfloat16 array can
	 * exist). Bound beside {@code _strv}, so an element this bridge marshals is the value
	 * {@code aref} answers without a fourth hand copy of the arithmetic.
	 */
	private static @Nullable Method bf16ValueMethod;

	/**
	 * The generated program's {@code _hashValues(Object)} -- a hash table's live entry
	 * pairs in insertion order, what {@code maphash} walks -- or null when the program
	 * carries no hash-table runtime (then no table can exist). Bound beside
	 * {@code _strv}, so a table this bridge marshals is read as the program reads it.
	 */
	private static @Nullable Method hashValuesMethod;

	/**
	 * {@code runtime/RontoJavaValue} -- what a {@code java:handle} or a {@code java:view}
	 * makes -- as the program's loader finds it, or null when it finds none (then no
	 * handle or view can exist): one Java hands back is the value it stands for, and one
	 * is a host object though its class travels with the program (mirrors
	 * {@code JvmJavaDirectSites}' unmarshal arm and {@code _jhost}). Bound beside
	 * {@code _apply}, by name: this class may import nothing of rontolisp's.
	 */
	private static @Nullable Class<?> javaValueClass;

	/** {@code RontoJavaValue.value()}, bound with {@link #javaValueClass}. */
	private static @Nullable Method javaValueMethod;

	/**
	 * {@code RontoJavaValue.sameValue}, {@code identityHash} and {@code identityText}:
	 * the {@code equals}, {@code hashCode} and {@code toString} of a {@code java:reify}
	 * standing for a value that names none of them, bound with {@link #javaValueClass}.
	 */
	private static @Nullable Method javaValueSame;

	private static @Nullable Method javaValueHash;

	private static @Nullable Method javaValueText;

	/**
	 * {@code runtime/RontoJavaListView} -- a {@code java:view} {@code List} -- bound with
	 * {@link #javaValueClass}: it has no kind, since where an array is expected it is an
	 * array of its items (mirrors {@code JvmJavaDirectSites}' view arms).
	 */
	private static @Nullable Class<?> javaListViewClass;

	/** {@code RontoJavaListView.items()}, bound with {@link #javaListViewClass}. */
	private static @Nullable Method javaListViewItems;

	/** {@code RontoJavaListView.value()}, bound with {@link #javaListViewClass}. */
	private static @Nullable Method javaListViewValue;

	/**
	 * {@code runtime/RontoJavaBytesView} -- a {@code java:view} of shape {@code :bytes}
	 * -- bound with {@link #javaListViewClass}: the {@code byte[]} it hands Java wherever
	 * one fits, the vector's own octets (mirrors {@code JvmJavaDirectSites}' bytes arms).
	 */
	private static @Nullable Class<?> javaBytesViewClass;

	/** {@code RontoJavaBytesView.bytes()}, bound with {@link #javaBytesViewClass}. */
	private static @Nullable Method javaBytesViewBytes;

	/**
	 * The generated program's {@code _jsig(Throwable)}: what this bridge's {@code Proxy}
	 * records a throwable leaving its callback with, as a generated implementation's
	 * callback does, so the site whose Java call it reaches -- this bridge's or a direct
	 * one -- throws it on unchanged. Bound beside {@code _apply}.
	 */
	private static @Nullable Method signalMethod;

	/**
	 * The generated program's {@code _jfail(Throwable, String)}: what a failed call
	 * throws -- what a callback raised, as it is, or the error calling the member -- the
	 * one rule this bridge and the program's direct calls share. Bound beside
	 * {@code _apply}.
	 */
	private static @Nullable Method failMethod;

	/**
	 * The class a compiled hash table is; mirrors
	 * {@code runtime/RontoHashTable.MAP_CLASS} (this class may import nothing of
	 * rontolisp's).
	 */
	private static final String HASH_TABLE_CLASS = "am.ik.rontolisp.runtime.RontoHashTable";

	/**
	 * The package of the classes that travel with a compiled program and hold Lisp values
	 * ({@code RontoComplex}, ...): none of them is a host object.
	 */
	private static final String RUNTIME_PACKAGE_PREFIX = "am.ik.rontolisp.runtime.";

	private JavaBridgeTemplate() {
	}

	/**
	 * Binds the callback into the generated program. Called once by the emitted
	 * {@code _javaInit}, before the first bridge call.
	 * @param mainClass the generated program class
	 */
	static void bind(Class<?> mainClass) {
		applyMethod = required(mainClass, "_apply", Object.class, Object.class);
		signalMethod = required(mainClass, "_jsig", Throwable.class);
		failMethod = required(mainClass, "_jfail", Throwable.class, String.class);
		strvMethod = optional(mainClass, "_strv", Object.class);
		lispToStringMethod = optional(mainClass, "_lispToString", Object.class);
		bf16ValueMethod = optional(mainClass, "_bf16Value", int.class);
		hashValuesMethod = optional(mainClass, "_hashValues", Object.class);
		try {
			Class<?> valueClass = Class.forName(JAVA_VALUE_CLASS, false, mainClass.getClassLoader());
			javaValueMethod = valueClass.getMethod("value");
			javaValueSame = valueClass.getMethod("sameValue", valueClass, Object.class);
			javaValueHash = valueClass.getMethod("identityHash", valueClass);
			javaValueText = valueClass.getMethod("identityText", valueClass);
			javaValueClass = valueClass;
		}
		catch (ClassNotFoundException | NoSuchMethodException ex) {
			// No runtime/RontoJavaValue beside this program: no handle, view or reify
			// standing for a value can exist.
			javaValueClass = null;
			javaValueMethod = null;
			javaValueSame = null;
			javaValueHash = null;
			javaValueText = null;
		}
		try {
			Class<?> listViewClass = Class.forName(JAVA_LIST_VIEW_CLASS, false, mainClass.getClassLoader());
			javaListViewItems = listViewClass.getMethod("items");
			javaListViewValue = listViewClass.getMethod("value");
			javaListViewClass = listViewClass;
		}
		catch (ClassNotFoundException | NoSuchMethodException ex) {
			// No runtime/RontoJavaListView beside this program: no view can exist.
			javaListViewClass = null;
			javaListViewItems = null;
			javaListViewValue = null;
		}
		try {
			Class<?> bytesViewClass = Class.forName(JAVA_BYTES_VIEW_CLASS, false, mainClass.getClassLoader());
			javaBytesViewBytes = bytesViewClass.getMethod("bytes");
			javaBytesViewClass = bytesViewClass;
		}
		catch (ClassNotFoundException | NoSuchMethodException ex) {
			// No runtime/RontoJavaBytesView beside this program: no view can exist.
			javaBytesViewClass = null;
			javaBytesViewBytes = null;
		}
	}

	private static @Nullable Method optional(Class<?> mainClass, String name, Class<?>... parameterTypes) {
		try {
			Method method = mainClass.getDeclaredMethod(name, parameterTypes);
			method.setAccessible(true);
			return method;
		}
		catch (NoSuchMethodException ex) {
			return null;
		}
	}

	// What a java:handle or a java:view makes, and a java:view List (mirror
	// runtime/RontoJavaValue and runtime/RontoJavaListView).
	private static final String JAVA_VALUE_CLASS = "am.ik.rontolisp.runtime.RontoJavaValue";

	private static final String JAVA_LIST_VIEW_CLASS = "am.ik.rontolisp.runtime.RontoJavaListView";

	private static final String JAVA_BYTES_VIEW_CLASS = "am.ik.rontolisp.runtime.RontoJavaBytesView";

	// A java:view List converted to an array of its items: after every way to pass it
	// whole (mirrors compiler/JavaOverloads.COST_VIEW_ARRAY).
	private static final int COST_VIEW_ARRAY = 12;

	// The messages of a comparison's refusals (mirror compiler/JavaImplementation's
	// COMPARISON_OF_NIL and comparisonCastFailure).
	private static final String COMPARISON_OF_NIL = "Cannot invoke \"java.lang.Number.intValue()\" because \"n\" is null";

	private static final String COMPARISON_CAST_PREFIX = "class ";

	private static final String COMPARISON_CAST_SUFFIX = " cannot be cast to class java.lang.Number";

	// A method every program the bridge travels with declares.
	private static Method required(Class<?> mainClass, String name, Class<?>... parameterTypes) {
		try {
			Method method = mainClass.getDeclaredMethod(name, parameterTypes);
			method.setAccessible(true);
			return method;
		}
		catch (NoSuchMethodException ex) {
			throw new RuntimeException("java interop: no " + name + " method in " + mainClass.getName());
		}
	}

	/**
	 * Implements {@code (java:new "class" args...)}; the class may carry a parameter tag
	 * ({@code "java.lang.StringBuilder(int)"}).
	 */
	static @Nullable Object javaNew(@Nullable Object className, @Nullable Object[] args) {
		int marked = markerCount(args, 0);
		int functions = functionsOf(args, marked);
		Object through = throughOf(args, marked);
		args = Arrays.copyOf(args, args.length - marked);
		boolean javaFalse = (functions & FUNCTIONS_JAVA_FALSE) != 0;
		boolean octets = (functions & FUNCTIONS_OCTETS) != 0;
		String designator = lispString(className);
		if (designator == null) {
			throw new RuntimeException("java:new expects a class-name string, got " + describe(className));
		}
		boolean tagged = isTagged(designator);
		String name = tagged ? (String) member(designator)[0] : designator;
		Class<?> cls = loadClass(name);
		@Nullable Object[] values = renderedAll(args);
		// A tagged java:new is remembered under its designator, which no method name can
		// spell, so it never answers an untagged one's choice.
		Object[] resolution = resolve(cls, tagged ? designator : CONSTRUCTOR,
				() -> filterByTag(constructors(cls), tagged ? (String[]) member(designator)[1] : null), values);
		if (resolution == null) {
			throw noMatch("constructing " + name, noMatchingCtor(name));
		}
		Object[] overload = (Object[]) resolution[0];
		boolean forced = Boolean.TRUE.equals(resolution[1]);
		@Nullable Object[] handed = marshalArguments(overload, values, functions, through,
				forced ? "constructing " + name : null);
		try {
			Object made = ((Constructor<?>) overload[0]).newInstance(handed);
			writeBackArrays(values, overload, handed, javaFalse, octets);
			return unmarshal(made, javaFalse, octets);
		}
		catch (ReflectiveOperationException ex) {
			throw fail("constructing " + name, ex);
		}
		catch (NoClassDefFoundError ex) {
			throw unlinkable(name, ex);
		}
		catch (ExceptionInInitializerError ex) {
			throw initializerFailed(name, ex);
		}
	}

	/** Implements {@code (java:call obj "method" args...)}. */
	static @Nullable Object javaCall(@Nullable Object target, @Nullable Object methodName, @Nullable Object[] args) {
		String method = lispString(methodName);
		if (method == null) {
			throw new RuntimeException("java:call expects (java:call object \"method\" args...)");
		}
		Object receiver = receiverObject(target);
		if (receiver == null) {
			throw new RuntimeException(
					"java:call expects a java object as the first argument, got " + describe(target));
		}
		return invoke(receiver.getClass(), receiver, method, args);
	}

	// How many of the evaluated arguments, at or after FIRST, are markers ending them --
	// the keywords, and a :through with the function after it (mirrors
	// compiler/JavaMarkers.count): the caller then drops them.
	private static int markerCount(@Nullable Object[] args, int first) {
		int end = args.length;
		while (end > first) {
			if (FUNCTIONAL_MARKER.equals(args[end - 1]) || JAVA_FALSE_MARKER.equals(args[end - 1])
					|| OCTETS_MARKER.equals(args[end - 1])) {
				end--;
			}
			else if (end - 2 >= first && THROUGH_MARKER.equals(args[end - 2])) {
				end -= 2;
			}
			else {
				break;
			}
		}
		return args.length - end;
	}

	// How the call's function arguments convert, after the MARKED markers ending ARGS:
	// FUNCTIONS_BY_ARGUMENTS after :functional, else FUNCTIONS_PROXY, with
	// FUNCTIONS_JAVA_FALSE after :java-false and FUNCTIONS_OCTETS after :octets.
	private static int functionsOf(@Nullable Object[] args, int marked) {
		int functions = FUNCTIONS_PROXY;
		for (int i = args.length - marked; i < args.length; i++) {
			if (THROUGH_MARKER.equals(args[i])) {
				i++; // its function
			}
			else if (FUNCTIONAL_MARKER.equals(args[i])) {
				functions = (functions & ~FUNCTIONS_MODE) | FUNCTIONS_BY_ARGUMENTS;
			}
			else if (JAVA_FALSE_MARKER.equals(args[i])) {
				functions |= FUNCTIONS_JAVA_FALSE;
			}
			else {
				functions |= FUNCTIONS_OCTETS;
			}
		}
		return functions;
	}

	// The function after a :through among the MARKED markers ending ARGS, or null
	// (mirrors compiler/JavaMarkers.throughFunction).
	private static @Nullable Object throughOf(@Nullable Object[] args, int marked) {
		for (int i = args.length - marked; i < args.length; i++) {
			if (THROUGH_MARKER.equals(args[i])) {
				return args[i + 1];
			}
		}
		return null;
	}

	// The object a java:call is made on: a host object itself, or the one a Lisp value of
	// a receiver kind converts to for an Object parameter -- every kind but nil and a
	// function (compiler/JavaOverloads.isReceiverKind): a string's String, an integer's
	// narrowest box. Null when the value is neither.
	private static @Nullable Object receiverObject(@Nullable Object target) {
		if (target != null && isJavaObject(target)) {
			return target;
		}
		Class<?> bytesView = javaBytesViewClass;
		if (bytesView != null && bytesView.isInstance(target)) {
			// a :bytes view: the byte[] it is to Java
			return bytesOf(Objects.requireNonNull(target));
		}
		Object value = rendered(target);
		Object kind = kindOf(value);
		if (!(kind instanceof String token)) {
			return null;
		}
		String[] rule = KIND_RULES.get(token);
		return rule != null && "1".equals(rule[6]) ? convert(value, Object.class) : null;
	}

	/** Implements {@code (java:static "class" "method" args...)}. */
	static @Nullable Object javaStatic(@Nullable Object className, @Nullable Object methodName,
			@Nullable Object[] args) {
		String cls = lispString(className);
		String method = lispString(methodName);
		if (cls == null || method == null) {
			throw new RuntimeException("java:static expects (java:static \"class\" \"method\" args...)");
		}
		return invoke(loadClass(cls), null, method, args);
	}

	/**
	 * Implements {@code (java:field "class.Name" "CONSTANT")} (static) and
	 * {@code (java:field obj "name")} (instance) -- and, with a value after the name in
	 * {@code rest}, the write of that field, answering the value written.
	 */
	static @Nullable Object javaField(@Nullable Object classOrObject, @Nullable Object fieldName,
			@Nullable Object[] rest) {
		// The markers the form ends in: :java-false answers a false field as |false|,
		// :octets a byte[] one as an (unsigned-byte 8) vector; :functional and :through
		// convert a written function.
		int markerCount = markerCount(rest, 0);
		int marked = functionsOf(rest, markerCount);
		Object through = throughOf(rest, markerCount);
		boolean javaFalse = (marked & FUNCTIONS_JAVA_FALSE) != 0;
		boolean octets = (marked & FUNCTIONS_OCTETS) != 0;
		String name = lispString(fieldName);
		int values = rest.length - markerCount;
		if (name == null || values > 1) {
			throw new RuntimeException("java:field expects (java:field class-or-object \"field\" [value])");
		}
		boolean write = values == 1;
		String what = (write ? "writing" : "reading") + " field " + name;
		try {
			String staticClass = lispString(classOrObject);
			if (staticClass != null) {
				Class<?> cls = loadClass(staticClass);
				Field field = publicField(cls, name);
				if (!Modifier.isStatic(field.getModifiers())) {
					// Mirrors compiler/JavaSiteResolver.notStatic.
					throw new RuntimeException("java:field: field " + cls.getName() + "." + name + " is not static");
				}
				return write ? writeField(field, null, rest[0], marked, through, what)
						: unmarshal(field.get(null), javaFalse, octets);
			}
			if (classOrObject != null && isJavaObject(classOrObject)) {
				Field field;
				try {
					field = publicField(classOrObject.getClass(), name);
				}
				catch (NoSuchFieldException ex) {
					throw noMatch(what, noMatchingField(name, classOrObject.getClass().getName()));
				}
				return write ? writeField(field, classOrObject, rest[0], marked, through, what)
						: unmarshal(field.get(classOrObject), javaFalse, octets);
			}
			throw new RuntimeException(
					"java:field expects a class-name string or a java object, got " + describe(classOrObject));
		}
		catch (ReflectiveOperationException ex) {
			throw fail(what, ex);
		}
		catch (NoClassDefFoundError ex) {
			// Only a class a getField or field read touched throws: the named one, or
			// the object's own (null reaches no reflection).
			String owner = lispString(classOrObject);
			if (owner == null) {
				owner = classOrObject == null ? "null" : classOrObject.getClass().getName();
			}
			throw unlinkable(owner, ex);
		}
		catch (ExceptionInInitializerError ex) {
			String owner = lispString(classOrObject);
			if (owner == null) {
				owner = classOrObject == null ? "null" : classOrObject.getClass().getName();
			}
			throw initializerFailed(owner, ex);
		}
	}

	// Writes VALUE to the field of TARGET (null for a static field) and answers it: a
	// number narrowed by its own intValue, longValue, ... where the field is a numeric
	// primitive, nil there the reflector's NullPointerException; anything else as an
	// argument of the field's type converts (marshal), else the field's type refuses it
	// -- a numeric primitive with the reflector's IllegalArgumentException, any other
	// type with the cast's ClassCastException (mirrors eval/JavaInterop.writeField and
	// compiler/JavaOverloads.writtenNumber / unexpectedParamType / nullFieldWrite).
	private static @Nullable Object writeField(Field field, @Nullable Object target, @Nullable Object value,
			int functions, @Nullable Object through, String what) throws IllegalAccessException {
		Class<?> type = field.getType();
		Object written = null;
		boolean converted = false;
		boolean numeric = type.isPrimitive() && type != boolean.class && type != char.class;
		if (numeric) {
			if (value instanceof Long || value instanceof BigInteger || value instanceof Double) {
				Number n = (Number) value;
				written = type == int.class ? (Object) n.intValue()
						: type == long.class ? (Object) n.longValue()
								: type == double.class ? (Object) n.doubleValue() : type == float.class
										? (Object) n.floatValue()
										: type == short.class ? (Object) n.shortValue() : (Object) n.byteValue();
				converted = true;
			}
			else if (value == null) {
				throw fail(what,
						new NullPointerException("Cannot invoke \"Object.getClass()\" because \"arg\" is null"));
			}
		}
		if (!converted) {
			@Nullable Object[] slot = new @Nullable Object[1];
			if (marshal(value, type, slot, 0, functions, through) == NO_MATCH) {
				String given = writtenClassName(value);
				throw fail(what,
						numeric ? new IllegalArgumentException(
								"Unexpected param type, expected: " + type + ", given: " + given)
								: castFailure(given, castTargetName(type)));
			}
			written = slot[0];
		}
		field.set(target, written);
		return value;
	}

	// The class a field write's refusal names a value by: the Java class a value with a
	// kind crosses as, a host object's own, anything else castFromName's (mirrors
	// eval/JavaInterop.writtenClassName).
	private static String writtenClassName(@Nullable Object value) {
		Object kind = kindOf(rendered(value));
		if (KIND_STRING.equals(kind) || KIND_STRING_1.equals(kind)) {
			return "java.lang.String";
		}
		if (KIND_CHAR.equals(kind) || KIND_SUPPLEMENTARY_CHAR.equals(kind)) {
			return "java.lang.Character";
		}
		if (KIND_T.equals(kind) || KIND_FALSE.equals(kind)) {
			return "java.lang.Boolean";
		}
		if (KIND_FUNCTION.equals(kind)) {
			return FUNCTION_CLASS;
		}
		return castFromName(value);
	}

	/**
	 * Implements {@code (java:proxy "fully.qualified.Interface"... callable)} left to run
	 * time: the rest is the other interface names, then the callable.
	 */
	static @Nullable Object javaProxy(@Nullable Object interfaceName, @Nullable Object[] rest) {
		// The markers after the callable: :java-false hands it Java's false as |false|,
		// :octets a byte[] as an (unsigned-byte 8) vector.
		int marked = markerCount(rest, 1);
		int markers = functionsOf(rest, marked);
		Object through = throughOf(rest, marked);
		boolean javaFalse = (markers & FUNCTIONS_JAVA_FALSE) != 0;
		boolean octets = (markers & FUNCTIONS_OCTETS) != 0;
		rest = Arrays.copyOf(rest, rest.length - marked);
		if (rest.length == 0) {
			throw new RuntimeException(PROXY_USAGE);
		}
		Class<?>[] interfaces = new Class<?>[rest.length];
		for (int i = 0; i < interfaces.length; i++) {
			String name = lispString(i == 0 ? interfaceName : rest[i - 1]);
			if (name == null) {
				throw new RuntimeException(PROXY_USAGE);
			}
			Class<?> iface = loadClass(name);
			if (!iface.isInterface()) {
				throw new RuntimeException("java:proxy expects an interface, got " + name);
			}
			for (int j = 0; j < i; j++) {
				if (interfaces[j] == iface) {
					throw new RuntimeException("java:proxy names interface " + name + " twice");
				}
			}
			interfaces[i] = iface;
		}
		return proxy(interfaces, rest[rest.length - 1], javaFalse, octets, through);
	}

	/**
	 * A {@code (java:subclass ...)} left to run time: refused by name (a class proxy
	 * needs its superclass before it runs, so the bridge generates no classes).
	 */
	static @Nullable Object javaSubclass(@Nullable Object superclassName, @Nullable Object[] rest) {
		String name = lispString(superclassName);
		throw new RuntimeException("java:subclass " + (name == null ? "(no superclass)" : name)
				+ " is left to run time: a class proxy needs its superclass before it runs");
	}

	/**
	 * Implements {@code (java:reify interfaces [:value v] [:class "c"] "method" function
	 * ...)} left to run time: the interfaces one name or a list of them, the rest the
	 * options, then designator, function, ... (mirrors
	 * {@code compiler/JavaImplementations.reify}).
	 */
	static @Nullable Object javaReify(@Nullable Object interfaceSpec, @Nullable Object[] rest) {
		// The options standing the object for a value (mirrors
		// compiler/JavaImplementations.reifyParts): each a keyword and its value.
		int first = 0;
		boolean standsFor = false;
		@Nullable Object value = null;
		@Nullable Object className = null;
		boolean named = false;
		while (first + 1 < rest.length
				&& (VALUE_OPTION.equals(rest[first]) && !standsFor || CLASS_OPTION.equals(rest[first]) && !named)) {
			if (VALUE_OPTION.equals(rest[first])) {
				standsFor = true;
				value = rest[first + 1];
			}
			else {
				named = true;
				className = rest[first + 1];
			}
			first += 2;
		}
		if (first + 1 < rest.length && (VALUE_OPTION.equals(rest[first]) || CLASS_OPTION.equals(rest[first]))
				|| named && !standsFor) {
			throw new RuntimeException(REIFY_USAGE);
		}
		// The markers after the last function: :java-false hands the functions Java's
		// false as |false|, :octets a byte[] as an (unsigned-byte 8) vector.
		int marked = markerCount(rest, first);
		int markers = functionsOf(rest, marked);
		Object through = throughOf(rest, marked);
		boolean javaFalse = (markers & FUNCTIONS_JAVA_FALSE) != 0;
		boolean octets = (markers & FUNCTIONS_OCTETS) != 0;
		rest = Arrays.copyOfRange(rest, first, rest.length - marked);
		List<String> names = interfaceNames(interfaceSpec);
		String standInClass = className == null ? null : lispString(className);
		if (names == null || rest.length % 2 != 0 || className != null && standInClass == null) {
			throw new RuntimeException(REIFY_USAGE);
		}
		String[] designators = new String[rest.length / 2];
		@Nullable Object[] functions = new @Nullable Object[rest.length / 2];
		for (int i = 0; i < designators.length; i++) {
			String designator = lispString(rest[2 * i]);
			if (designator == null) {
				throw new RuntimeException(REIFY_USAGE);
			}
			designators[i] = designator;
			functions[i] = rest[2 * i + 1];
		}
		List<Class<?>> listed = new ArrayList<>();
		for (String name : names) {
			Class<?> iface = loadClass(name);
			if (!iface.isInterface()) {
				throw new RuntimeException("java:reify expects an interface, got " + name);
			}
			if (listed.contains(iface)) {
				throw new RuntimeException("java:reify names interface " + name + " twice");
			}
			listed.add(iface);
		}
		Class<?>[] interfaces = mostSpecific(listed);
		List<Object> key = List.of(List.of(interfaces), List.of(designators));
		Map<String, Integer> slots = IMPLEMENTATIONS.get(key);
		if (slots == null) {
			slots = reifySlots(interfaces, designators);
			remember(IMPLEMENTATIONS, key, slots);
		}
		// Ending in :functional and :java-false, a Comparator's compare function may
		// answer a boolean (mirrors compiler/JavaImplementation.readsComparison).
		boolean comparison = readsComparison(interfaces, markers);
		if (standsFor) {
			return standIn(interfaces, slots, functions, javaFalse, octets, comparison, value, standInClass, through);
		}
		return implementation(interfaces, false, slots, functions, javaFalse, octets, comparison, through);
	}

	// Whether a java:reify of these interfaces ending in these markers reads its
	// Comparator's compare function's answer as Clojure's AFunction.compare: after
	// :functional and :java-false, whichever of the interfaces is the Comparator,
	// :value or not (mirrors compiler/JavaImplementation.readsComparison).
	static boolean readsComparison(Class<?>[] interfaces, int markers) {
		if ((markers & FUNCTIONS_JAVA_FALSE) == 0 || (markers & FUNCTIONS_MODE) != FUNCTIONS_BY_ARGUMENTS) {
			return false;
		}
		for (Class<?> iface : interfaces) {
			if ("java.util.Comparator".equals(iface.getName())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Implements {@code (java:handle function marker...)} -- a {@code java:handle} of a
	 * function -- whose {@code :through} function no {@code #'name} names: the object the
	 * function is at a call ending in the markers (mirrors {@code eval/JavaInterop
	 * .handle} and {@code compiler/JavaImplementations.handleFunctionMarkers}; the
	 * compiled form makes it itself otherwise).
	 * @param function the value
	 * @param markers the evaluated markers, {@code :functional} and {@code :java-false}
	 * among them
	 * @return the object
	 */
	static @Nullable Object javaHandle(@Nullable Object function, @Nullable Object[] markers) {
		int marked = markerCount(markers, 0);
		int functions = functionsOf(markers, marked);
		if (marked != markers.length || (functions & FUNCTIONS_MODE) != FUNCTIONS_BY_ARGUMENTS
				|| (functions & FUNCTIONS_JAVA_FALSE) == 0) {
			throw new IllegalStateException("java:handle: not a handle of a function");
		}
		if (!KIND_FUNCTION.equals(kindOf(function))) {
			throw new RuntimeException(HANDLE_FUNCTION_USAGE + ", got " + describe(function));
		}
		Object object = functionObject(function, (functions & FUNCTIONS_OCTETS) != 0, throughOf(markers, marked));
		if (object == null) {
			throw new IllegalStateException("java:handle: no runtime/RontoJavaValue beside the program");
		}
		return object;
	}

	// A java:reify's interfaces: one name, or a non-empty proper list of names; null for
	// anything else.
	private static @Nullable List<String> interfaceNames(@Nullable Object spec) {
		String one = lispString(spec);
		if (one != null) {
			return List.of(one);
		}
		List<@Nullable Object> elements = spec != null && spec.getClass() == Object[].class
				? properListElements((Object[]) spec) : null;
		if (elements == null || elements.isEmpty()) {
			return null;
		}
		List<String> names = new ArrayList<>();
		for (Object element : elements) {
			String name = lispString(element);
			if (name == null) {
				return null;
			}
			names.add(name);
		}
		return names;
	}

	// The interfaces an implementation of all of them declares: those no other one of
	// them extends, in their order (mirrors compiler/JavaImplementations.mostSpecific).
	private static Class<?>[] mostSpecific(List<Class<?>> interfaces) {
		List<Class<?>> out = new ArrayList<>();
		for (Class<?> iface : interfaces) {
			boolean implied = false;
			for (Class<?> other : interfaces) {
				if (other != iface && iface.isAssignableFrom(other)) {
					implied = true;
					break;
				}
			}
			if (!implied) {
				out.add(iface);
			}
		}
		return out.toArray(new Class<?>[0]);
	}

	// A function value where an interface is expected: the interface's java:proxy.
	private static Object proxy(Class<?> iface, @Nullable Object callable, boolean javaFalse, boolean octets,
			@Nullable Object through) {
		return proxy(new Class<?>[] { iface }, callable, javaFalse, octets, through);
	}

	// The designators stand-in of a :functional implementation's key.
	private static final String FUNCTIONAL_KEY = "functional";

	// A function value where an interface is expected at a call ending in :functional:
	// every abstract method calls the function with its arguments (mirrors
	// compiler/JavaImplementations.functional).
	private static Object functional(Class<?> iface, @Nullable Object function, boolean javaFalse, boolean octets,
			@Nullable Object through) {
		if (javaFalse && FUNCTION_INTERFACES.contains(iface.getName())) {
			// ... after :java-false too a Runnable, Callable or Comparator is the object
			// the function is, which Java hands back as itself
			// (JavaImplementation.standsForItsFunction): the program carries the value
			// class wherever a form ends in both markers
			Object object = functionObject(function, octets, through);
			if (object != null) {
				return object;
			}
		}
		List<Object> key = List.of(iface, FUNCTIONAL_KEY);
		Map<String, Integer> slots = IMPLEMENTATIONS.get(key);
		if (slots == null) {
			slots = functionalSlots(new Class<?>[] { iface });
			remember(IMPLEMENTATIONS, key, slots);
		}
		// After :java-false too, a Comparator's function may answer a boolean (mirrors
		// compiler/JavaImplementation.readsComparison).
		boolean comparison = javaFalse && "java.util.Comparator".equals(iface.getName());
		return implementation(new Class<?>[] { iface }, false, slots, new @Nullable Object[] { function }, javaFalse,
				octets, comparison, through);
	}

	// The designators stand-in of the key of the object a function is.
	private static final String FUNCTION_OBJECT_KEY = "function object";

	// The object a function converted at a call ending in :functional and :java-false is
	// where Object, Runnable, Callable or Comparator is expected: one Proxy implementing
	// the three by the function's arguments, its compare read as Clojure's
	// AFunction.compare, standing for the function (mirrors
	// compiler/JavaImplementations.functionObject); null without the value class beside
	// the program.
	private static @Nullable Object functionObject(@Nullable Object function, boolean octets,
			@Nullable Object through) {
		if (javaValueClass == null) {
			return null;
		}
		Class<?>[] interfaces = new Class<?>[] { Runnable.class, java.util.concurrent.Callable.class,
				java.util.Comparator.class };
		List<Object> key = List.of(FUNCTION_OBJECT_KEY);
		Map<String, Integer> slots = IMPLEMENTATIONS.get(key);
		if (slots == null) {
			slots = functionalSlots(interfaces);
			remember(IMPLEMENTATIONS, key, slots);
		}
		return standIn(interfaces, slots, new @Nullable Object[] { function }, true, octets, true, function,
				FUNCTION_CLASS, through);
	}

	// Whether the interface has exactly one method a class must implement, Object's
	// three aside: what a Java lambda can implement (mirrors
	// compiler/JavaInterfaceMethods.isFunctionalInterface). Remembered per interface.
	private static boolean isFunctionalInterface(Class<?> iface) {
		Boolean known = FUNCTIONAL_INTERFACES.get(iface);
		if (known == null) {
			int abstractMethods = 0;
			for (Map.Entry<String, List<Method>> group : groups(new Class<?>[] { iface }).entrySet()) {
				if (OBJECT_METHODS.contains(group.getKey())) {
					continue;
				}
				for (List<Method> variant : variants(group.getValue()).values()) {
					if (mustImplement(variant)) {
						abstractMethods++;
						break;
					}
				}
			}
			known = abstractMethods == 1;
			remember(FUNCTIONAL_INTERFACES, iface, known);
		}
		return known;
	}

	private static final ConcurrentHashMap<Class<?>, Boolean> FUNCTIONAL_INTERFACES = new ConcurrentHashMap<>();

	// Every method a class implementing the interface must implement, by
	// name(parameters)return -- an abstract one, Object's three aside -- each variant of
	// it calling the function (mirrors compiler/JavaImplementations.functional).
	private static Map<String, Integer> functionalSlots(Class<?>[] interfaces) {
		Map<String, Integer> slots = new HashMap<>();
		for (Map.Entry<String, List<Method>> group : groups(interfaces).entrySet()) {
			if (OBJECT_METHODS.contains(group.getKey())) {
				continue;
			}
			Map<String, List<Method>> variants = variants(group.getValue());
			boolean abstractMethod = false;
			for (List<Method> variant : variants.values()) {
				abstractMethod |= mustImplement(variant);
			}
			if (abstractMethod) {
				for (List<Method> variant : variants.values()) {
					slots.put(group.getKey() + variant.get(0).getReturnType().getName(), 0);
				}
			}
		}
		return slots;
	}

	// java:proxy: every method of every interface but Object's three calls the callable
	// with the method's name first.
	private static Object proxy(Class<?>[] interfaces, @Nullable Object callable, boolean javaFalse, boolean octets,
			@Nullable Object through) {
		List<Object> key = List.of(List.of(interfaces), PROXY_KEY);
		Map<String, Integer> slots = IMPLEMENTATIONS.get(key);
		if (slots == null) {
			slots = proxySlots(interfaces);
			remember(IMPLEMENTATIONS, key, slots);
		}
		return implementation(interfaces, true, slots, new @Nullable Object[] { callable }, javaFalse, octets, false,
				through);
	}

	// Every method a java:proxy of the interfaces declares, by name(parameters)return:
	// all but Object's three call the callable (mirrors
	// compiler/JavaImplementations.proxy).
	private static Map<String, Integer> proxySlots(Class<?>[] interfaces) {
		Map<String, Integer> slots = new HashMap<>();
		for (Map.Entry<String, List<Method>> group : groups(interfaces).entrySet()) {
			if (OBJECT_METHODS.contains(group.getKey())) {
				continue;
			}
			for (List<Method> variant : variants(group.getValue()).values()) {
				slots.put(group.getKey() + variant.get(0).getReturnType().getName(), 0);
			}
		}
		return slots;
	}

	// The object: a Proxy whose handler dispatches by name(parameters)return on the
	// slots -- a function's index, or -1 for an abstract method no function implements --
	// as the interpreter's and a compiled program's generated class do. A default method
	// no slot names runs its body; Object's three keep their identity behavior. What the
	// function raises -- or the refusal of its value -- is recorded on its way out to the
	// Java caller (the program's _jsig), as a generated class's callback records it.
	// JAVA_FALSE hands the functions Java's false as |false|, OCTETS a byte[] as an
	// (unsigned-byte 8) vector; COMPARISON reads compare's answer as Clojure's
	// AFunction.compare; Java calls each function through THROUGH when it is not null.
	private static Object implementation(Class<?>[] interfaces, boolean proxy, Map<String, Integer> slots,
			@Nullable Object[] functions, boolean javaFalse, boolean octets, boolean comparison,
			@Nullable Object through) {
		return implementation(interfaces, proxy, slots, functions, javaFalse, octets, comparison, false, null, null,
				through);
	}

	// A java:reify given :value: the object implements runtime/RontoJavaValue too -- its
	// value() the value, its className() the class (its own when null) -- and the
	// equals, hashCode and toString no slot implements are the interface's shared rules
	// (mirrors eval/JavaInterop's handler and a generated class's writeStandIn).
	private static Object standIn(Class<?>[] interfaces, Map<String, Integer> slots, @Nullable Object[] functions,
			boolean javaFalse, boolean octets, boolean comparison, @Nullable Object value, @Nullable String className,
			@Nullable Object through) {
		Class<?> valueClass = javaValueClass;
		if (valueClass == null) {
			throw new RuntimeException("java:reify: :value needs " + JAVA_VALUE_CLASS + " beside the program");
		}
		Class<?>[] all = Arrays.copyOf(interfaces, interfaces.length + 1);
		all[interfaces.length] = valueClass;
		return implementation(all, false, slots, functions, javaFalse, octets, comparison, true, value, className,
				through);
	}

	private static Object implementation(Class<?>[] interfaces, boolean proxy, Map<String, Integer> slots,
			@Nullable Object[] functions, boolean javaFalse, boolean octets, boolean comparison, boolean standsFor,
			@Nullable Object value, @Nullable String className, @Nullable Object through) {
		// a stand-in's last interface is runtime/RontoJavaValue, which the messages
		// leave out
		Class<?>[] named = standsFor ? Arrays.copyOf(interfaces, interfaces.length - 1) : interfaces;
		StringBuilder names = new StringBuilder();
		for (Class<?> iface : named) {
			names.append(names.length() == 0 ? "" : " ").append(iface.getName());
		}
		String name = names.toString();
		Class<?> valueClass = javaValueClass;
		return Proxy.newProxyInstance(proxyLoader(interfaces), interfaces, (p, method, methodArgs) -> {
			if (standsFor && method.getDeclaringClass() == valueClass) {
				return "value".equals(method.getName()) ? value
						: className != null ? className : p.getClass().getName();
			}
			String key = keyOf(method);
			Integer index = slots.get(key + method.getReturnType().getName());
			if (index == null) {
				switch (key) {
					case "hashCode()" -> {
						return standsFor ? standInRule(javaValueHash, p) : System.identityHashCode(p);
					}
					case "equals(java.lang.Object)" -> {
						Object other = methodArgs == null ? null : methodArgs[0];
						return standsFor ? standInRule(javaValueSame, p, other) : p == other;
					}
					case "toString()" -> {
						return standsFor ? standInRule(javaValueText, p)
								: "#<java-" + (proxy ? "proxy " : "reify ") + name + ">";
					}
					default -> {
					}
				}
				if (method.isDefault()) {
					return InvocationHandler.invokeDefault(p, method, methodArgs);
				}
				index = -1;
			}
			if (index < 0) {
				throw new UnsupportedOperationException(
						"java:reify: no implementation of " + declaringName(named, key) + "." + key);
			}
			boolean compares = comparison && COMPARATOR_COMPARE.equals(key) && method.getReturnType() == int.class;
			Object answer;
			try {
				answer = callback(proxy ? name : declaringName(named, key), proxy, method, methodArgs, functions[index],
						javaFalse, octets, compares, through);
			}
			catch (Throwable raised) {
				throw signal(raised);
			}
			if (compares && answer instanceof RuntimeException refusal) {
				// A comparison's own failure -- AFunction.compare's cast to Number --
				// like an abstract method's: not recorded, so the site wraps it.
				throw refusal;
			}
			return answer;
		});
	}

	// One of runtime/RontoJavaValue's shared rules (sameValue, identityHash,
	// identityText) applied to the object standing for a value and the arguments.
	private static Object standInRule(@Nullable Method rule, @Nullable Object... args) {
		if (rule == null) {
			throw new RuntimeException("java:reify: :value needs " + JAVA_VALUE_CLASS + " beside the program");
		}
		try {
			return Objects.requireNonNull(rule.invoke(null, args));
		}
		catch (InvocationTargetException ex) {
			// what the object's own hashCode, called by the text, threw
			if (ex.getCause() instanceof RuntimeException failure) {
				throw failure;
			}
			if (ex.getCause() instanceof Error error) {
				throw error;
			}
			throw new RuntimeException(ex.getCause());
		}
		catch (ReflectiveOperationException ex) {
			throw new RuntimeException(ex);
		}
	}

	// A slot's function applied to the ([method-name] arg...) list -- through THROUGH
	// when it is not null -- its value marshalled to the method's return type. After
	// :octets (OCTETS) a byte[] argument is the (unsigned-byte 8) vector it is: the
	// function stores into Java's own array.
	private static @Nullable Object callback(String name, boolean proxy, Method method,
			@Nullable Object @Nullable [] methodArgs, @Nullable Object function, boolean javaFalse, boolean octets,
			boolean comparison, @Nullable Object through) {
		// Build the ([method-name] arg...) cons list, tail-first.
		Object argList = null;
		if (methodArgs != null) {
			for (int i = methodArgs.length - 1; i >= 0; i--) {
				argList = new Object[] { unmarshal(methodArgs[i], javaFalse, octets), argList };
			}
		}
		if (proxy) {
			argList = new Object[] { quote(method.getName()), argList };
		}
		Class<?> ret = method.getReturnType();
		Object result = callBack(function, argList, ret, comparison, through);
		if (ret == void.class) {
			return null;
		}
		if (comparison) {
			return comparison(function, (Object[]) Objects.requireNonNull(argList), result, through);
		}
		@Nullable Object[] slot = new @Nullable Object[1];
		if (marshal(result, ret, slot, 0, FUNCTIONS_NONE, null) == NO_MATCH) {
			throw new RuntimeException((proxy ? "java:proxy" : "java:reify") + ": cannot return " + describe(result)
					+ " as " + ret + " from " + name + (proxy ? "" : "." + method.getName()));
		}
		return slot[0];
	}

	// FUNCTION applied to the argument list ARGS Java hands it: directly, or through
	// THROUGH -- (through function kind resolved args), kind how Java takes the answer of
	// a method of return type RET (answerKind; none for a COMPARISON the caller reads
	// itself) and resolved nil, a site left to run time choosing its member as it runs --
	// mirroring eval/JavaInterop's callBack and the generated callbacks' _jthrough$N.
	private static @Nullable Object callBack(@Nullable Object function, @Nullable Object args, Class<?> ret,
			boolean comparison, @Nullable Object through) {
		if (through == null) {
			return applyCallable(function, args);
		}
		Object kind = answerKind(ret, comparison);
		return applyCallable(through,
				new Object[] { function, new Object[] { kind, new Object[] { null, new Object[] { args, null } } } });
	}

	// How Java takes the answer of a method of return type RET, as a :through function is
	// handed it (mirrors compiler/JavaImplementation.answerKind): a primitive's keyword,
	// :OBJECT for a reference, none (null) for void and for a comparison read as
	// AFunction.compare. A keyword compiles to its name, a constant: one string a symbol
	// is compared by identity with.
	private static @Nullable String answerKind(Class<?> ret, boolean comparison) {
		if (comparison) {
			return null;
		}
		return switch (ret.getName()) {
			case "void" -> null;
			case "boolean" -> ":BOOLEAN";
			case "char" -> ":CHAR";
			case "byte" -> ":BYTE";
			case "short" -> ":SHORT";
			case "int" -> ":INT";
			case "long" -> ":LONG";
			case "float" -> ":FLOAT";
			case "double" -> ":DOUBLE";
			default -> ":OBJECT";
		};
	}

	// What a function implementing Comparator.compare answered, read as Clojure's
	// AFunction.compare reads it (mirrors JvmJavaDirectSites' _jcmp): t is -1; |false|
	// 1 when the function answers true -- neither nil nor |false| -- for the two
	// arguments of ARGS swapped, else 0; a fixnum or bignum its low 32 bits, a float
	// truncated, a ratio its DECIMAL64 quotient truncated; nil the NullPointerException
	// and anything else the ClassCastException AFunction.compare's cast to Number throws,
	// answered for the handler to throw as the comparator's own failure.
	private static Object comparison(@Nullable Object function, Object[] args, @Nullable Object answer,
			@Nullable Object through) {
		if ("T".equals(answer)) {
			return -1;
		}
		if (JAVA_FALSE.equals(answer)) {
			Object a = args[0];
			Object b = ((Object[]) Objects.requireNonNull(args[1]))[0];
			Object back = callBack(function, new Object[] { b, new Object[] { a, null } }, int.class, true, through);
			return back != null && !JAVA_FALSE.equals(back) ? 1 : 0;
		}
		if (answer instanceof Long l) {
			return l.intValue();
		}
		if (answer instanceof Double d) {
			return (int) d.doubleValue();
		}
		if (answer instanceof BigInteger b) {
			return b.intValue();
		}
		if (answer instanceof BigInteger[] ratio) {
			return (int) new BigDecimal(ratio[0]).divide(new BigDecimal(ratio[1]), MathContext.DECIMAL64).doubleValue();
		}
		if (answer == null) {
			return new NullPointerException(COMPARISON_OF_NIL);
		}
		Object object = isJavaObject(answer) ? answer : receiverObject(answer);
		String className = object != null ? object.getClass().getName() : describe(answer);
		return new ClassCastException(COMPARISON_CAST_PREFIX + className + COMPARISON_CAST_SUFFIX);
	}

	// Records a throwable leaving a callback through the program's _jsig; answers it.
	private static Throwable signal(Throwable throwable) {
		Method record = signalMethod;
		if (record != null) {
			try {
				record.invoke(null, throwable);
			}
			catch (ReflectiveOperationException ex) {
				// Not recorded: the site wraps it as a failure of the Java call.
			}
		}
		return throwable;
	}

	// The methods (java:reify interfaces designator ...) declares, by
	// name(parameters)return: the index of the designator that names it, or -1 for an
	// abstract one none names. Mirrors compiler/JavaImplementations.reify, errors and
	// all.
	private static Map<String, Integer> reifySlots(Class<?>[] interfaces, String[] designators) {
		TreeMap<String, List<Method>> groups = groups(interfaces);
		StringBuilder joined = new StringBuilder();
		for (Class<?> iface : interfaces) {
			joined.append(joined.length() == 0 ? "" : " ").append(iface.getName());
		}
		String names = joined.toString();
		TreeMap<String, List<Method>> objectGroups = new TreeMap<>();
		for (Method method : Object.class.getMethods()) {
			String key = keyOf(method);
			if (OBJECT_METHODS.contains(key)) {
				objectGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(method);
			}
		}
		Map<String, Integer> assigned = new HashMap<>();
		for (int i = 0; i < designators.length; i++) {
			Object[] member = member(designators[i]);
			List<String> candidates = new ArrayList<>();
			for (Map.Entry<String, List<Method>> group : groups.entrySet()) {
				if (named(group.getValue().get(0), member)) {
					candidates.add(group.getKey());
				}
			}
			for (Map.Entry<String, List<Method>> group : objectGroups.entrySet()) {
				if (!groups.containsKey(group.getKey()) && named(group.getValue().get(0), member)) {
					candidates.add(group.getKey());
				}
			}
			if (candidates.isEmpty()) {
				throw new RuntimeException("java:reify: "
						+ (interfaces.length == 1 ? "interface " + names + " has" : "interfaces " + names + " have")
						+ " no method " + designators[i]);
			}
			if (candidates.size() > 1) {
				throw new RuntimeException("java:reify: " + designators[i] + " names more than one method of " + names
						+ ": " + String.join(", ", candidates));
			}
			if (assigned.putIfAbsent(candidates.get(0), i) != null) {
				throw new RuntimeException("java:reify: " + declaringName(interfaces, candidates.get(0)) + "."
						+ candidates.get(0) + " is implemented twice");
			}
		}
		Map<String, Integer> slots = new HashMap<>();
		for (Map.Entry<String, List<Method>> group : groups.entrySet()) {
			Integer implementation = assigned.get(group.getKey());
			for (List<Method> variant : variants(group.getValue()).values()) {
				String dispatch = group.getKey() + variant.get(0).getReturnType().getName();
				if (implementation != null) {
					slots.put(dispatch, implementation);
				}
				else if (mustImplement(variant) && !OBJECT_METHODS.contains(group.getKey())) {
					slots.put(dispatch, -1);
				}
			}
		}
		for (Map.Entry<String, List<Method>> group : objectGroups.entrySet()) {
			Integer implementation = assigned.get(group.getKey());
			if (implementation != null && !groups.containsKey(group.getKey())) {
				slots.put(group.getKey() + group.getValue().get(0).getReturnType().getName(), implementation);
			}
		}
		return slots;
	}

	// The loader a Proxy class over the interfaces is defined in: the first of theirs
	// that
	// sees every one of them (mirrors eval/JavaInterop.proxyLoader).
	private static @Nullable ClassLoader proxyLoader(Class<?>[] interfaces) {
		// The bootstrap loader (null) only when every interface is the JDK's: a native
		// image finds every class it holds by name through any loader, the bootstrap's
		// too, and then refuses a proxy defined there over an interface of the
		// program. Where no loader passes the test (an image answers by name only what
		// it registers), the first of the program's, whose parents load the JDK's.
		ClassLoader program = null;
		for (Class<?> candidate : interfaces) {
			ClassLoader loader = candidate.getClassLoader();
			if (loader != null) {
				if (seesAll(loader, interfaces)) {
					return loader;
				}
				program = (program != null) ? program : loader;
			}
		}
		return program;
	}

	private static boolean seesAll(@Nullable ClassLoader loader, Class<?>[] interfaces) {
		for (Class<?> iface : interfaces) {
			try {
				if (Class.forName(iface.getName(), false, loader) != iface) {
					return false;
				}
			}
			catch (ClassNotFoundException ex) {
				return false;
			}
		}
		return true;
	}

	// The interface's instance methods by name(parameters), in key order.
	private static TreeMap<String, List<Method>> groups(Class<?> iface) {
		return groups(new Class<?>[] { iface });
	}

	// The interfaces' instance methods by name(parameters), in key order; a declaration
	// two of them inherit counts once (mirrors compiler/JavaInterfaceMethods.groups).
	private static TreeMap<String, List<Method>> groups(Class<?>[] interfaces) {
		TreeMap<String, List<Method>> groups = new TreeMap<>();
		for (Class<?> iface : interfaces) {
			try {
				for (Method method : iface.getMethods()) {
					if (!Modifier.isStatic(method.getModifiers())) {
						List<Method> group = groups.computeIfAbsent(keyOf(method), k -> new ArrayList<>());
						if (!group.contains(method)) {
							group.add(method);
						}
					}
				}
			}
			catch (NoClassDefFoundError ex) {
				throw unlinkable(iface.getName(), ex);
			}
		}
		return groups;
	}

	// The interface a message names a method by: of several, the first that declares it,
	// else the first (mirrors compiler/JavaImplementation.declaringName).
	private static String declaringName(Class<?>[] interfaces, String key) {
		if (interfaces.length > 1) {
			for (Class<?> iface : interfaces) {
				try {
					for (Method method : iface.getMethods()) {
						if (!Modifier.isStatic(method.getModifiers()) && keyOf(method).equals(key)) {
							return iface.getName();
						}
					}
				}
				catch (NoClassDefFoundError ex) {
					throw unlinkable(iface.getName(), ex);
				}
			}
		}
		return interfaces[0].getName();
	}

	// One method's declarations by return type name.
	private static TreeMap<String, List<Method>> variants(List<Method> declarations) {
		TreeMap<String, List<Method>> variants = new TreeMap<>();
		for (Method declaration : declarations) {
			variants.computeIfAbsent(declaration.getReturnType().getName(), k -> new ArrayList<>()).add(declaration);
		}
		return variants;
	}

	// A class must implement a variant one declaration leaves abstract, or two
	// interfaces supply a default for.
	private static boolean mustImplement(List<Method> variant) {
		int defaults = 0;
		for (Method declaration : variant) {
			if (Modifier.isAbstract(declaration.getModifiers())) {
				return true;
			}
			defaults++;
		}
		return defaults > 1;
	}

	// Whether a parsed designator {name, tag} names the method.
	private static boolean named(Method method, Object[] member) {
		if (!method.getName().equals(member[0])) {
			return false;
		}
		String[] tag = (String[]) member[1];
		if (tag == null) {
			return true;
		}
		Class<?>[] params = method.getParameterTypes();
		if (params.length != tag.length) {
			return false;
		}
		for (int i = 0; i < params.length; i++) {
			if (!"_".equals(tag[i]) && !tag[i].equals(params[i].getName())) {
				return false;
			}
		}
		return true;
	}

	// name(p1,p2), the parameters in Class.getName() spelling.
	private static String keyOf(Method method) {
		StringBuilder sb = new StringBuilder(method.getName()).append('(');
		Class<?>[] params = method.getParameterTypes();
		for (int i = 0; i < params.length; i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append(params[i].getName());
		}
		return sb.append(')').toString();
	}

	private static @Nullable Object applyCallable(@Nullable Object callable, @Nullable Object argList) {
		Method apply = applyMethod;
		if (apply == null) {
			throw new RuntimeException("java interop: callback is not bound");
		}
		try {
			return apply.invoke(null, callable, argList);
		}
		catch (InvocationTargetException ex) {
			// What the callable raised -- an exit, a condition -- goes on as it is.
			Throwable raised = ex.getCause();
			throw rethrow(raised != null ? raised : ex);
		}
		catch (ReflectiveOperationException ex) {
			throw new RuntimeException("error applying callback: " + ex);
		}
	}

	// Throws a throwable as it is, whatever its class: only bytecode's rules apply to
	// what a compiled program throws.
	@SuppressWarnings("unchecked")
	private static <T extends Throwable> RuntimeException rethrow(Throwable throwable) throws T {
		throw (T) throwable;
	}

	private static @Nullable Object invoke(Class<?> cls, @Nullable Object receiver, String methodName,
			@Nullable Object[] args) {
		int marked = markerCount(args, 0);
		int functions = functionsOf(args, marked);
		Object through = throughOf(args, marked);
		args = Arrays.copyOf(args, args.length - marked);
		boolean javaFalse = (functions & FUNCTIONS_JAVA_FALSE) != 0;
		boolean octets = (functions & FUNCTIONS_OCTETS) != 0;
		@Nullable Object[] values = renderedAll(args);
		// A static call (no receiver) chooses among the static methods only. The
		// designator is parsed only when the candidates are needed: a remembered choice
		// is found by the designator as written.
		boolean statics = receiver == null;
		Object[] resolution = resolve(cls, statics ? STATIC_PREFIX + methodName : methodName, () -> {
			if (!isTagged(methodName)) {
				return statics ? staticMethods(methods(cls, methodName)) : methods(cls, methodName);
			}
			Object[] member = member(methodName);
			List<Method> candidates = methods(cls, (String) member[0]);
			return filterByTag(statics ? staticMethods(candidates) : candidates, (String[]) member[1]);
		}, values);
		if (resolution == null) {
			String bare = isTagged(methodName) ? (String) member(methodName)[0] : methodName;
			throw noMatch("calling " + cls.getName() + "." + methodName,
					noMatchingMethod(bare, values.length, receiver == null ? null : receiver.getClass().getName()));
		}
		Object[] overload = (Object[]) resolution[0];
		boolean forced = Boolean.TRUE.equals(resolution[1]);
		@Nullable Object[] handed = marshalArguments(overload, values, functions, through,
				forced ? "calling " + cls.getName() + "." + ((Method) overload[0]).getName() : null);
		try {
			Object answer = ((Method) overload[0]).invoke(receiver, handed);
			writeBackArrays(values, overload, handed, javaFalse, octets);
			return unmarshal(answer, javaFalse, octets);
		}
		catch (ReflectiveOperationException ex) {
			throw fail("calling " + cls.getName() + "." + ((Method) overload[0]).getName(), ex);
		}
		catch (NoClassDefFoundError ex) {
			throw unlinkable(cls.getName(), ex);
		}
		catch (ExceptionInInitializerError ex) {
			throw initializerFailed(cls.getName(), ex);
		}
	}

	// Whether a designator carries a parameter tag (or a stray parenthesis parseMember
	// reports): the untagged common case is never looked up in MEMBERS.
	private static boolean isTagged(String designator) {
		return designator.indexOf('(') >= 0 || designator.indexOf(')') >= 0;
	}

	// Parsed member designators {String name, String[] tag or null}, mirroring
	// compiler/JavaOverloads.parseMember: a tag is parsed once, not per call.
	private static Object[] member(String designator) {
		Object[] cached = MEMBERS.get(designator);
		if (cached == null) {
			cached = parseMember(designator);
			remember(MEMBERS, designator, cached);
		}
		return cached;
	}

	// "max", "max(long,long)", "max(long,_)", "java.lang.StringBuilder(int)": the name
	// and the tag's types in Class.getName() spelling ("_" matches any type). A tag of
	// "^C" hints ("submit(^java.lang.Runnable,_)") is no tag: the bridge calls by
	// reflection, which reads no hint, as the oracle's reflector reads none. Mirrors
	// compiler/JavaOverloads.parseMember.
	private static Object[] parseMember(String designator) {
		int open = designator.indexOf('(');
		if (open < 0) {
			if (designator.indexOf(')') >= 0) {
				throw new RuntimeException("malformed parameter tag in \"" + designator + "\"");
			}
			return new Object[] { designator, null };
		}
		if (!designator.endsWith(")") || open == 0 || designator.indexOf('(', open + 1) >= 0
				|| designator.indexOf(')') != designator.length() - 1) {
			throw new RuntimeException("malformed parameter tag in \"" + designator + "\"");
		}
		String name = designator.substring(0, open).strip();
		String inside = designator.substring(open + 1, designator.length() - 1).strip();
		List<String> types = new ArrayList<>();
		int hints = 0;
		boolean tagged = false;
		if (!inside.isEmpty()) {
			for (String part : inside.split(",", -1)) {
				String type = part.strip();
				if (type.isEmpty()) {
					throw new RuntimeException("malformed parameter tag in \"" + designator + "\"");
				}
				if (type.startsWith("^")) {
					String hint = type.substring(1).strip();
					if (hint.isEmpty() || "_".equals(hint)) {
						throw new RuntimeException("malformed parameter tag in \"" + designator + "\"");
					}
					hints++;
					continue;
				}
				String tagType = tagTypeName(type);
				tagged |= !"_".equals(tagType);
				types.add(tagType);
			}
		}
		if (hints == 0) {
			return new Object[] { name, types.toArray(new String[0]) };
		}
		if (tagged) {
			throw new RuntimeException("malformed parameter tag in \"" + designator + "\"");
		}
		return new Object[] { name, null };
	}

	// A tag type in Class.getName() spelling (int, java.lang.String, [I): "String"
	// means java.lang.String, "T[]" and "T..." an array. Mirrors
	// compiler/JavaOverloads.tagTypeName.
	private static String tagTypeName(String type) {
		if ("_".equals(type) || type.startsWith("[")) {
			return type;
		}
		int dimensions = 0;
		String base = type;
		while (true) {
			if (base.endsWith("[]")) {
				base = base.substring(0, base.length() - 2).strip();
				dimensions++;
			}
			else if (base.endsWith("...")) {
				base = base.substring(0, base.length() - 3).strip();
				dimensions++;
			}
			else {
				break;
			}
		}
		String descriptor = switch (base) {
			case "boolean" -> "Z";
			case "byte" -> "B";
			case "char" -> "C";
			case "short" -> "S";
			case "int" -> "I";
			case "long" -> "J";
			case "float" -> "F";
			case "double" -> "D";
			default -> null;
		};
		if (descriptor == null && base.indexOf('.') < 0) {
			base = "java.lang." + base;
		}
		if (dimensions == 0) {
			return base;
		}
		return "[".repeat(dimensions) + (descriptor != null ? descriptor : "L" + base + ";");
	}

	// The static methods among the candidates, what java:static chooses from (mirrors
	// compiler/JavaOverloads.staticMethods).
	private static List<Method> staticMethods(List<Method> candidates) {
		List<Method> statics = new ArrayList<>();
		for (Method candidate : candidates) {
			if (Modifier.isStatic(candidate.getModifiers())) {
				statics.add(candidate);
			}
		}
		return statics;
	}

	// The candidates a parameter tag leaves: one parameter per tag type, each the type
	// the tag names ("_": any).
	private static <E extends Executable> List<E> filterByTag(List<E> candidates, String @Nullable [] tag) {
		if (tag == null) {
			return candidates;
		}
		List<E> matching = new ArrayList<>();
		for (E candidate : candidates) {
			Class<?>[] params = candidate.getParameterTypes();
			if (params.length != tag.length) {
				continue;
			}
			boolean all = true;
			for (int i = 0; i < params.length; i++) {
				if (!"_".equals(tag[i]) && !tag[i].equals(params[i].getName())) {
					all = false;
					break;
				}
			}
			if (all) {
				matching.add(candidate);
			}
		}
		return matching;
	}

	// The one fixed-arity member of the argument count, or null (mirrors
	// compiler/JavaOverloads.singleFixed; this class must stand alone).
	private static Object @Nullable [] singleFixed(List<? extends Executable> candidates, int argc) {
		Object[] found = null;
		for (Executable e : candidates) {
			Class<?>[] params = e.getParameterTypes();
			if (params.length == argc && !e.isVarArgs()) {
				if (found != null) {
					return null;
				}
				found = new Object[] { e, params, Boolean.FALSE };
			}
			else if (e.isVarArgs() && argc >= params.length - 1
					&& params[params.length - 1].getComponentType() != null) {
				return null;
			}
		}
		return found;
	}

	// The overload of `member` on `cls` for these (rendered) arguments: the one
	// remembered
	// for their kinds, otherwise select() over the candidates by argument kind (and
	// remembered). A cons or Lisp array has no kind: such a call is costed by marshalling
	// its arguments and never remembered -- but one candidate of the arity still takes
	// them however they convert (as the oracle's reflector calls one directly),
	// converting forced when it runs.
	private static Object @Nullable [] resolve(Class<?> cls, String member,
			Supplier<? extends List<? extends Executable>> candidates, @Nullable Object[] values) {
		// Returns {overload, forced}: forced when the only candidate of the arity takes
		// the arguments however they convert (as the oracle's reflector calls one
		// directly).
		Object[] kinds = kindsOf(values);
		if (kinds == null) {
			@Nullable Object[] slot = new @Nullable Object[1];
			Object[] chosen = select(candidates.get(), values.length,
					(i, target) -> marshal(values[i], target, slot, 0));
			if (chosen != null) {
				return new Object[] { chosen, Boolean.FALSE };
			}
			Object[] only = singleFixed(candidates.get(), values.length);
			return only == null ? null : new Object[] { only, Boolean.TRUE };
		}
		Object[] remembered = remembered(cls, member, kinds);
		if (remembered != null) {
			return new Object[] { remembered[1], remembered[2] };
		}
		Object[] chosen = select(candidates.get(), kinds.length, (i, target) -> kindCost(kinds[i], target));
		if (chosen != null) {
			rememberChoice(cls, member, new Object[] { kinds, chosen, Boolean.FALSE });
			return new Object[] { chosen, Boolean.FALSE };
		}
		Object[] only = singleFixed(candidates.get(), kinds.length);
		if (only != null) {
			rememberChoice(cls, member, new Object[] { kinds, only, Boolean.TRUE });
			return new Object[] { only, Boolean.TRUE };
		}
		return null;
	}

	private static Object @Nullable [] remembered(Class<?> cls, String member, Object[] kinds) {
		ConcurrentHashMap<String, Object[][]> members = CHOICES.get(cls);
		Object[][] memos = members == null ? null : members.get(member);
		if (memos != null) {
			for (Object[] memo : memos) {
				if (sameKinds((Object[]) memo[0], kinds)) {
					return memo;
				}
			}
		}
		return null;
	}

	private static boolean sameKinds(Object[] a, Object[] b) {
		if (a.length != b.length) {
			return false;
		}
		for (int i = 0; i < a.length; i++) {
			if (a[i] != b[i]) {
				return false;
			}
		}
		return true;
	}

	// Copy-on-write: a racing update may drop a choice, which is only resolved again.
	private static void rememberChoice(Class<?> cls, String member, Object[] memo) {
		ConcurrentHashMap<String, Object[][]> members = CHOICES.get(cls);
		if (members == null) {
			members = new ConcurrentHashMap<>();
			remember(CHOICES, cls, members);
		}
		Object[][] old = members.get(member);
		Object[][] memos;
		if (old == null || old.length >= CHOICES_PER_MEMBER) {
			memos = new Object[][] { memo };
		}
		else {
			memos = Arrays.copyOf(old, old.length + 1);
			memos[old.length] = memo;
		}
		members.put(member, memos);
	}

	// Mutable character vectors rendered once per call, before both the kinds and
	// marshal() see them (marshal() renders again, a no-op on a rendered string).
	private static @Nullable Object[] renderedAll(@Nullable Object[] args) {
		@Nullable Object[] values = args;
		for (int i = 0; i < args.length; i++) {
			Object v = rendered(args[i]);
			if (v != args[i]) {
				if (values == args) {
					values = args.clone();
				}
				values[i] = v;
			}
		}
		return values;
	}

	// The kind of every argument, or null when one has none.
	private static Object @Nullable [] kindsOf(@Nullable Object[] values) {
		Object[] kinds = new Object[values.length];
		for (int i = 0; i < values.length; i++) {
			Object kind = kindOf(values[i]);
			if (kind == null) {
				return null;
			}
			kinds[i] = kind;
		}
		return kinds;
	}

	// The token of which every conversion cost is a pure function (kindCost), or null
	// when there is none: a cons, a Lisp array or a hash table (the cost sums its
	// elements), and the values marshal() never bridges. The tests mirror marshal()'s, in
	// its order.
	private static @Nullable Object kindOf(@Nullable Object value) {
		if (value == null) {
			return KIND_NIL;
		}
		if (value instanceof Long) {
			return KIND_INTEGER;
		}
		if (value instanceof BigInteger) {
			return KIND_BIGNUM;
		}
		if (value instanceof Double) {
			return KIND_FLOAT;
		}
		if (value instanceof int[] chBox && chBox.length == 1) {
			return Character.isBmpCodePoint(chBox[0]) ? KIND_CHAR : KIND_SUPPLEMENTARY_CHAR;
		}
		if (value instanceof String s) {
			if (isLispString(s)) {
				return stringValue(s).length() == 1 ? KIND_STRING_1 : KIND_STRING;
			}
			return "T".equals(s) ? KIND_T : (JAVA_FALSE.equals(s) ? KIND_FALSE : null);
		}
		if (value.getClass() == Object[].class) {
			Object[] arr = (Object[]) value;
			return arr.length > 0 && arr[0] instanceof Integer ? KIND_FUNCTION : null;
		}
		// A host object's kind is its exact class -- but a java:view List's, an array of
		// its items where one is expected; any other value (a ratio, a Lisp array or hash
		// table, ...) has none.
		Class<?> listView = javaListViewClass;
		if (listView != null && listView.isInstance(value)) {
			return null;
		}
		Class<?> bytesView = javaBytesViewClass;
		if (bytesView != null && bytesView.isInstance(value)) {
			return null; // a :bytes view: the byte[] it hands Java, where one fits
		}
		return isJavaObject(value) ? value.getClass() : null;
	}

	private static List<Constructor<?>> constructors(Class<?> cls) {
		List<Constructor<?>> cached = CONSTRUCTORS.get(cls);
		if (cached == null) {
			try {
				cached = List.of(cls.getConstructors());
			}
			catch (NoClassDefFoundError ex) {
				throw unlinkable(cls.getName(), ex);
			}
			remember(CONSTRUCTORS, cls, cached);
		}
		return cached;
	}

	private static List<Method> methods(Class<?> cls, String methodName) {
		List<Object> key = List.of(cls, methodName);
		List<Method> cached = METHODS.get(key);
		if (cached == null) {
			List<Method> candidates = new ArrayList<>();
			try {
				for (Method method : cls.getMethods()) {
					if (method.getName().equals(methodName)) {
						Method accessible = accessibleMethod(cls, method);
						if (accessible != null) {
							candidates.add(accessible);
						}
					}
				}
			}
			catch (NoClassDefFoundError ex) {
				throw unlinkable(cls.getName(), ex);
			}
			cached = List.copyOf(candidates);
			remember(METHODS, key, cached);
		}
		return cached;
	}

	private static Field publicField(Class<?> cls, String fieldName) throws NoSuchFieldException {
		List<Object> key = List.of(cls, fieldName);
		Field cached = FIELDS.get(key);
		if (cached == null) {
			try {
				cached = cls.getField(fieldName);
			}
			catch (NoClassDefFoundError ex) {
				throw unlinkable(cls.getName(), ex);
			}
			remember(FIELDS, key, cached);
		}
		return cached;
	}

	private static <K, V> void remember(ConcurrentHashMap<K, V> cache, K key, V value) {
		if (cache.size() >= CACHE_LIMIT) {
			cache.clear();
		}
		cache.put(key, value);
	}

	// A public method declared in a non-exported/non-public class (e.g. the List.of
	// result type) cannot be invoked reflectively; re-resolve it to the same method on
	// an accessible superclass or interface declaration of the receiver class, the walk
	// starting at the receiver (as in compiler/ReflectiveJavaClasses).
	private static @Nullable Method accessibleMethod(Class<?> receiver, Method method) {
		if (method.trySetAccessible()) {
			return method;
		}
		for (Class<?> c = receiver; c != null; c = c.getSuperclass()) {
			Method onInterface = accessibleOnInterfaces(c, method);
			if (onInterface != null) {
				return onInterface;
			}
			if (c != method.getDeclaringClass()) {
				Method declared = accessibleDeclaration(c, method);
				if (declared != null) {
					return declared;
				}
			}
		}
		return null;
	}

	private static @Nullable Method accessibleOnInterfaces(Class<?> cls, Method method) {
		for (Class<?> iface : cls.getInterfaces()) {
			Method declared = accessibleDeclaration(iface, method);
			if (declared != null) {
				return declared;
			}
			Method nested = accessibleOnInterfaces(iface, method);
			if (nested != null) {
				return nested;
			}
		}
		return null;
	}

	private static @Nullable Method accessibleDeclaration(Class<?> cls, Method method) {
		try {
			Method declared = cls.getMethod(method.getName(), method.getParameterTypes());
			return declared.trySetAccessible() ? declared : null;
		}
		catch (NoSuchMethodException ex) {
			return null;
		}
	}

	// Picks the overload whose arguments convert at the lowest total cost; ties broken
	// by the parameter-type signature (never by getMethods() order). A varargs
	// executable is tried both as-is and with the trailing arguments packed (at a flat
	// extra cost). A pure function of the candidates and the argument costs (cost(i,
	// target)): over kindCost of argument kinds it needs no argument value. Returns the
	// overload {Executable, Class<?>[] params, Boolean packed-varargs}.
	private static Object @Nullable [] select(List<? extends Executable> candidates, int argc,
			ToIntBiFunction<Integer, Class<?>> cost) {
		Object[] best = null;
		int bestCost = 0;
		for (Executable e : candidates) {
			Class<?>[] params = e.getParameterTypes();
			int fixedCost = fixedArityCost(params, argc, cost);
			if (fixedCost != NO_MATCH) {
				Object[] fixed = new Object[] { e, params, Boolean.FALSE };
				if (best == null || beats(fixed, fixedCost, best, bestCost)) {
					best = fixed;
					bestCost = fixedCost;
				}
			}
			if (e.isVarArgs()) {
				int packedCost = varargsCost(params, argc, cost);
				if (packedCost != NO_MATCH) {
					Object[] packed = new Object[] { e, params, Boolean.TRUE };
					if (best == null || beats(packed, packedCost, best, bestCost)) {
						best = packed;
						bestCost = packedCost;
					}
				}
			}
		}
		return best;
	}

	private static boolean beats(Object[] a, int costA, Object[] b, int costB) {
		if (costA != costB) {
			return costA < costB;
		}
		int bySignature = signatureOf(a).compareTo(signatureOf(b));
		if (bySignature != 0) {
			return bySignature < 0;
		}
		// One parameter list, several return types: the covariant override over the
		// bridge that erases it (mirrors compiler/JavaOverloads.beats).
		Class<?> ra = returnType(a);
		Class<?> rb = returnType(b);
		if (ra != rb) {
			if (rb.isAssignableFrom(ra)) {
				return true;
			}
			if (ra.isAssignableFrom(rb)) {
				return false;
			}
		}
		return tieKey(a).compareTo(tieKey(b)) < 0;
	}

	private static Class<?> returnType(Object[] overload) {
		return overload[0] instanceof Method method ? method.getReturnType()
				: ((Executable) overload[0]).getDeclaringClass();
	}

	private static String tieKey(Object[] overload) {
		return ((Executable) overload[0]).getDeclaringClass().getName() + ':' + returnType(overload).getName();
	}

	private static int fixedArityCost(Class<?>[] params, int argc, ToIntBiFunction<Integer, Class<?>> cost) {
		if (params.length != argc) {
			return NO_MATCH;
		}
		int total = 0;
		for (int i = 0; i < params.length; i++) {
			int c = cost.applyAsInt(i, params[i]);
			if (c == NO_MATCH) {
				return NO_MATCH;
			}
			total += c;
		}
		return total;
	}

	private static int varargsCost(Class<?>[] params, int argc, ToIntBiFunction<Integer, Class<?>> cost) {
		int fixed = params.length - 1;
		if (argc < fixed) {
			return NO_MATCH;
		}
		int total = COST_VARARGS;
		for (int i = 0; i < fixed; i++) {
			int c = cost.applyAsInt(i, params[i]);
			if (c == NO_MATCH) {
				return NO_MATCH;
			}
			total += c;
		}
		Class<?> component = params[fixed].getComponentType();
		for (int i = fixed; i < argc; i++) {
			int c = cost.applyAsInt(i, component);
			if (c == NO_MATCH) {
				return NO_MATCH;
			}
			total += c;
		}
		return total;
	}

	// The tie-break key: the parameter-type names, with a "*" that keeps a packed varargs
	// interpretation distinct from the fixed-arity one, so the tie-break stays a total
	// order. Built only on a cost tie.
	private static String signatureOf(Object[] overload) {
		StringBuilder sb = new StringBuilder();
		for (Class<?> p : (Class<?>[]) overload[1]) {
			sb.append(p.getName()).append(',');
		}
		return (Boolean) overload[2] ? sb.append('*').toString() : sb.toString();
	}

	// The Java arguments for the chosen overload, packing a varargs tail; when
	// FORCED_WHAT is non-null, converts forced for a single candidate.
	private static @Nullable Object[] marshalArguments(Object[] overload, @Nullable Object[] values, int functions,
			@Nullable Object through, @Nullable String forcedWhat) {
		Class<?>[] params = (Class<?>[]) overload[1];
		boolean packs = (Boolean) overload[2];
		@Nullable Object[] out = new @Nullable Object[params.length];
		int fixed = packs ? params.length - 1 : params.length;
		for (int i = 0; i < fixed; i++) {
			if (forcedWhat != null) {
				out[i] = convertForced(values[i], params[i], functions, through, forcedWhat);
			}
			else {
				marshalSelected(values[i], params[i], out, i, functions, through);
			}
		}
		if (packs) {
			Class<?> component = params[fixed].getComponentType();
			Object packed = Array.newInstance(component, values.length - fixed);
			@Nullable Object[] slot = new @Nullable Object[1];
			for (int i = fixed; i < values.length; i++) {
				if (forcedWhat != null) {
					slot[0] = convertForced(values[i], component, functions, through, forcedWhat);
				}
				else {
					marshalSelected(values[i], component, slot, 0, functions, through);
				}
				Array.set(packed, i - fixed, slot[0]);
			}
			out[fixed] = packed;
		}
		return out;
	}

	// A value converted however the target of a run-time resolution's only candidate
	// takes it: a value with a kind by the unchecked arms, anything else by the
	// checked casts (as a resolved site converts it): what marshal() cannot convert
	// refuses with the oracle's ClassCastException, as the oracle's reflector's
	// checked cast does (mirrors eval/JavaInterop.convertForced). The refusal is the
	// error calling the member WHAT names, carrying the real exception.
	private static @Nullable Object convertForced(@Nullable Object value, Class<?> target, int functions,
			@Nullable Object through, String what) {
		if (kindOf(value) != null) {
			return convert(value, target, functions, through);
		}
		@Nullable Object[] slot = new @Nullable Object[1];
		if (marshal(value, target, slot, 0, functions, through) == NO_MATCH) {
			throw fail(what, castFailure(castFromName(value), castTargetName(target)));
		}
		return slot[0];
	}

	// select() costed this argument against this type, so it converts.
	private static void marshalSelected(@Nullable Object value, Class<?> target, @Nullable Object[] out, int index,
			int functions, @Nullable Object through) {
		if (marshal(value, target, out, index, functions, through) == NO_MATCH) {
			throw new IllegalStateException("java interop: the selected overload rejects " + describe(value));
		}
	}

	// Writes the Java value for `value` into out[index] and returns its conversion
	// cost, or NO_MATCH if it cannot convert, mirroring eval/JavaInterop over the
	// compiled value representation. A value with a kind is costed by kindCost -- the
	// one cost table -- and converted by convert(); a cons or Lisp array element-wise. A
	// function becomes a proxy of an interface: an argument's conversion.
	private static int marshal(@Nullable Object value, Class<?> target, @Nullable Object[] out, int index) {
		return marshal(value, target, out, index, FUNCTIONS_PROXY, null);
	}

	// With FUNCTIONS_NONE a function converts to nothing: the conversion of a value a
	// java:reify / java:proxy function answers (mirrors eval/JavaInterop). A function
	// converted is called through THROUGH when it is not null.
	private static int marshal(@Nullable Object value, Class<?> target, @Nullable Object[] out, int index,
			int functions, @Nullable Object through) {
		// A mutable character vector marshals as the string it spells: rendered once
		// here, the single source of truth for every argument position (fixed arity,
		// varargs, constructors and sequence elements alike).
		value = rendered(value);
		Object kind = kindOf(value);
		if (kind != null) {
			if ((functions & FUNCTIONS_MODE) == FUNCTIONS_NONE && KIND_FUNCTION.equals(kind)) {
				return NO_MATCH;
			}
			int cost = (functions & FUNCTIONS_MODE) == FUNCTIONS_NONE ? returnedCost(kind, target)
					: kindCost(kind, target);
			if (cost != NO_MATCH) {
				out[index] = convert(value, target, functions, through);
			}
			return cost;
		}
		Class<?> listView = javaListViewClass;
		if (listView != null && listView.isInstance(value)) {
			return marshalListView(Objects.requireNonNull(value), target, out, index, functions, through);
		}
		Class<?> bytesView = javaBytesViewClass;
		if (bytesView != null && bytesView.isInstance(value)) {
			// a :bytes view: the byte[] it is, wherever one fits (mirrors
			// compiler/JavaOverloads.bytesViewCost): the vector's own octets
			int cost = target == byte[].class ? COST_EXACT
					: !target.isPrimitive() && target.isAssignableFrom(byte[].class) ? COST_WIDEN : NO_MATCH;
			if (cost != NO_MATCH) {
				out[index] = bytesOf(Objects.requireNonNull(value));
			}
			return cost;
		}
		if (value != null && value.getClass() == Object[].class) {
			List<@Nullable Object> elements = properListElements((Object[]) value);
			if (elements == null) {
				return NO_MATCH; // a dotted (improper) list is not a sequence
			}
			return marshalSequence(elements, target, out, index, functions, through, null);
		}
		Object @Nullable [] header = lispArrayHeader(value);
		if (header != null) {
			ArrayList<?> list = (ArrayList<?>) Objects.requireNonNull(value);
			// The compiled Lisp array representation: slot 0 = the {dims, fillPointer,
			// adjustable} header. The fill pointer, when present, is the effective
			// length of the marshaled sequence.
			if (!(header[0] instanceof Object[] dims) || dims.length != 1) {
				return NO_MATCH; // only rank-1 vectors are bridged
			}
			if (header.length == 6 && header[5] instanceof long[] packed) {
				// The PACKED shape: the elements live unboxed in the long[] behind the
				// length-6 header, Long.MIN_VALUE standing for what the list holds at its
				// slot -- nil, or that integer where one was stored -- and for the
				// integer
				// itself where the list holds nothing but its header, which holds no nil
				// (JvmArrayRuntimeBuilder.emitSentinelElement).
				List<@Nullable Object> elements = new ArrayList<>(packed.length);
				for (int i = 0; i < packed.length; i++) {
					long v = packed[i];
					elements.add(v != Long.MIN_VALUE || list.size() == 1 ? (Object) v
							: list.size() > 1 + i ? list.get(1 + i) : null);
				}
				return marshalSequence(elements, target, out, index, functions, through, javaComponentOf(value));
			}
			int count = header[1] instanceof Long fp ? fp.intValue() : list.size() - 1;
			return marshalSequence(new ArrayList<>(list.subList(1, 1 + count)), target, out, index, functions, through,
					javaComponentOf(value));
		}
		List<@Nullable Object> packed = packedElements(value);
		if (packed != null) {
			return marshalSequence(packed, target, out, index, functions, through, null);
		}
		List<@Nullable Object> entries = tableEntries(value);
		if (entries != null) {
			return marshalTable(entries, target, out, index, functions, through);
		}
		return NO_MATCH; // other symbols, ratios, rank-2+ arrays are not bridged (as
							// interpreted)
	}

	// A java:view List converts, for a target it is an instance of, to itself -- a host
	// object of its class -- and, where an array is expected, to an array of its items,
	// at COST_VIEW_ARRAY plus their costs as the component, or at what the stamp of the
	// typed array it stands for costs (mirrors eval/JavaInterop's marshalListView).
	private static int marshalListView(Object view, Class<?> target, @Nullable Object[] out, int index, int functions,
			@Nullable Object through) {
		if (!target.isPrimitive() && target.isInstance(view)) {
			out[index] = view;
			return target == view.getClass() ? COST_EXACT : COST_WIDEN;
		}
		if (!target.isArray()) {
			return NO_MATCH;
		}
		Object items;
		try {
			items = Objects.requireNonNull(javaListViewItems).invoke(view);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("java interop: cannot read a view", ex);
		}
		// The vector the view stands for: a Clojure typed array's stamp is its Java array
		// component, which decides the target arrays it fits (a view is every Clojure
		// java: argument, so the component has to be read through it).
		String component = javaComponentOf(viewValueOf(view));
		if (component != null) {
			List<@Nullable Object> elements = items == null ? List.of()
					: items.getClass() == Object[].class ? properListElements((Object[]) items) : null;
			if (elements != null) {
				return marshalSequence(elements, target, out, index, functions, through, component);
			}
		}
		if (items == null) {
			out[index] = Array.newInstance(target.getComponentType(), 0);
			return COST_VIEW_ARRAY;
		}
		int cost = marshal(items, target, out, index, functions, through);
		return cost == NO_MATCH ? NO_MATCH : cost - COST_CONVERT + COST_VIEW_ARRAY;
	}

	// The value a java:view stands for (runtime/RontoJavaListView.value), or null.
	private static @Nullable Object viewValueOf(Object view) {
		Method value = javaListViewValue;
		if (value == null) {
			return null;
		}
		try {
			return value.invoke(view);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("java interop: cannot read a view", ex);
		}
	}

	// A Lisp hash table's entries in insertion order, keys and values alternating (an
	// equalp table's key as first stored, not its fold), or null for anything else.
	// Mirrors JvmJavaDirectSites' _jtab.
	private static @Nullable List<@Nullable Object> tableEntries(@Nullable Object value) {
		Method hashValues = hashValuesMethod;
		if (hashValues == null || !isLispTable(value)) {
			return null;
		}
		Object[] pairs;
		try {
			pairs = (Object[]) Objects.requireNonNull(hashValues.invoke(null, value));
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("java interop: cannot read a hash table", ex);
		}
		List<@Nullable Object> entries = new ArrayList<>(2 * pairs.length);
		for (Object entry : pairs) {
			Object[] pair = (Object[]) entry;
			entries.add(pair.length > 2 ? pair[2] : pair[0]);
			entries.add(pair[1]);
		}
		return entries;
	}

	// A hash table converts, for any target a java.util.LinkedHashMap is assignable to,
	// to a fresh one of its entries, each key and value marshalled as an Object (mirrors
	// eval/JavaInterop.marshalTable).
	private static int marshalTable(List<@Nullable Object> entries, Class<?> target, @Nullable Object[] out, int index,
			int functions, @Nullable Object through) {
		if (!target.isAssignableFrom(LinkedHashMap.class)) {
			return NO_MATCH;
		}
		@Nullable Object[] slot = new @Nullable Object[2];
		Map<@Nullable Object, @Nullable Object> map = new LinkedHashMap<>();
		int total = COST_BOXED;
		for (int i = 0; i < entries.size(); i += 2) {
			int keyCost = marshal(entries.get(i), Object.class, slot, 0, functions, through);
			if (keyCost == NO_MATCH) {
				return NO_MATCH;
			}
			int valueCost = marshal(entries.get(i + 1), Object.class, slot, 1, functions, through);
			if (valueCost == NO_MATCH) {
				return NO_MATCH;
			}
			total += keyCost + valueCost;
			map.put(slot[0], slot[1]);
		}
		out[index] = map;
		return total;
	}

	// The elements of a rank-1 SPECIALIZED vector -- a bare primitive array -- as aref
	// reads them, or null for anything else: a packed float vector (double[] / float[]
	// {rank, dim, e...}, bfloat16 short[] {rank, hi, lo, e...}, each element a Double), a
	// packed (unsigned-byte 16|32) vector (long[] {width, e...}) or an octet vector (the
	// bare byte[], widened unsigned), each element a Long. A packed array of another rank
	// is no sequence. Mirrors JvmJavaDirectSites' _jseq.
	private static @Nullable List<@Nullable Object> packedElements(@Nullable Object value) {
		List<@Nullable Object> elements = new ArrayList<>();
		if (value instanceof double[] d) {
			if (d[0] != 1) {
				return null;
			}
			for (int i = 2; i < d.length; i++) {
				elements.add(d[i]);
			}
			return elements;
		}
		if (value instanceof float[] f) {
			if (f[0] != 1) {
				return null;
			}
			for (int i = 2; i < f.length; i++) {
				elements.add((double) f[i]);
			}
			return elements;
		}
		if (value instanceof short[] s) {
			Method bf16Value = bf16ValueMethod;
			if (s[0] != 1 || bf16Value == null) {
				return null;
			}
			for (int i = 3; i < s.length; i++) {
				try {
					elements.add(bf16Value.invoke(null, (int) s[i]));
				}
				catch (ReflectiveOperationException ex) {
					throw new IllegalStateException("java interop: cannot read a bfloat16 element", ex);
				}
			}
			return elements;
		}
		if (value instanceof long[] l) {
			for (int i = 1; i < l.length; i++) {
				elements.add(l[i]);
			}
			return elements;
		}
		if (value instanceof byte[] b) {
			for (byte octet : b) {
				elements.add((long) (octet & 0xFF));
			}
			return elements;
		}
		return null;
	}

	// The conversion cost of a value of `kind` where `target` is expected, or NO_MATCH,
	// read from KIND_RULES (mirrors compiler/JavaOverloads.kindCost). Pure: it reads no
	// value, so overload selection over kinds needs none.
	private static int kindCost(Object kind, Class<?> target) {
		if (kind instanceof Class<?> host) { // a wrapped host object's exact class
			if (!target.isAssignableFrom(host)) {
				return NO_MATCH;
			}
			return target == host ? COST_EXACT : COST_WIDEN;
		}
		String token = (String) kind;
		if (KIND_NIL.equals(token)) {
			return target.isPrimitive() ? NO_MATCH : COST_BOXED;
		}
		if (KIND_FUNCTION.equals(token)) {
			return target == Object.class ? COST_FUNCTION_OBJECT
					: target == java.util.concurrent.Callable.class ? COST_FUNCTION_CALLABLE : !target.isInterface()
							? NO_MATCH : isFunctionalInterface(target) ? COST_PROXY : COST_PROXY_NOT_FUNCTIONAL;
		}
		String[] rule = KIND_RULES.get(token);
		if (rule == null) {
			throw new IllegalArgumentException("unknown argument kind " + kind);
		}
		String name = target.getName();
		if (name.equals(rule[1])) {
			return COST_EXACT;
		}
		if (inList(rule[2], name)) {
			return COST_WIDEN;
		}
		if (inList(rule[3], name)) {
			return COST_NARROW;
		}
		if (!target.isPrimitive() && !rule[4].isEmpty()) {
			for (String box : rule[4].split(",")) {
				if (target.isAssignableFrom(loadClass(box))) {
					return COST_BOXED;
				}
			}
		}
		return NO_MATCH;
	}

	private static boolean inList(String csv, String item) {
		if (csv.isEmpty()) {
			return false;
		}
		for (String part : csv.split(",")) {
			if (part.equals(item)) {
				return true;
			}
		}
		return false;
	}

	// What a java:reify / java:proxy function answers costs: read from KIND_RULES'
	// returnedExtras, falling back to kindCost (mirrors
	// compiler/JavaOverloads.returnedCost).
	private static int returnedCost(Object kind, Class<?> target) {
		if (kind instanceof String token) {
			String[] rule = KIND_RULES.get(token);
			if (rule != null && !rule[5].isEmpty()) {
				String prefix = target.getName() + "=";
				for (String item : rule[5].split(",")) {
					if (item.startsWith(prefix)) {
						return Integer.parseInt(item.substring(prefix.length()));
					}
				}
			}
		}
		return kindCost(kind, target);
	}

	// The Java value of a (rendered) value with a kind, for a target kindCost accepted.
	private static @Nullable Object convert(@Nullable Object value, Class<?> target) {
		return convert(value, target, FUNCTIONS_PROXY, null);
	}

	private static @Nullable Object convert(@Nullable Object value, Class<?> target, int functions,
			@Nullable Object through) {
		if (value == null) { // nil
			return target == boolean.class ? Boolean.FALSE : null;
		}
		if (value instanceof Long l) {
			return convertLong(l, target);
		}
		if (value instanceof BigInteger) {
			return value; // a bignum, for BigInteger or a supertype
		}
		if (value instanceof Double d) {
			return target == float.class || target == Float.class ? (Object) (float) d.doubleValue() : (Object) d;
		}
		if (value instanceof int[] chBox) { // a CHARACTER
			int cp = chBox[0];
			return Character.isBmpCodePoint(cp)
					&& (target == char.class || target == Character.class || target.isAssignableFrom(Character.class))
							? (Object) (char) cp : convertLong(cp, target);
		}
		if (value instanceof String s) {
			if (!isLispString(s)) {
				return JAVA_FALSE.equals(s) ? Boolean.FALSE : Boolean.TRUE; // |false| or
																			// t
			}
			String str = stringValue(s);
			return target.isAssignableFrom(String.class) ? str : (Object) str.charAt(0);
		}
		if (value.getClass() == Object[].class) { // a function value
			boolean javaFalse = (functions & FUNCTIONS_JAVA_FALSE) != 0;
			boolean octets = (functions & FUNCTIONS_OCTETS) != 0;
			boolean byArguments = (functions & FUNCTIONS_MODE) == FUNCTIONS_BY_ARGUMENTS;
			if (target == Object.class) {
				// the object a function is (mirrors eval/JavaInterop.functionObject)
				Object object = byArguments && javaFalse ? functionObject(value, octets, through) : null;
				if (object == null) {
					throw new RuntimeException(FUNCTION_OBJECT_REFUSAL + describe(value));
				}
				return object;
			}
			return byArguments ? functional(target, value, javaFalse, octets, through)
					: proxy(target, value, javaFalse, octets, through);
		}
		return value; // a wrapped host object
	}

	private static Object convertLong(long v, Class<?> target) {
		if (target == int.class || target == Integer.class) {
			return (int) v;
		}
		if (target == long.class || target == Long.class) {
			return v;
		}
		if (target == double.class || target == Double.class) {
			return (double) v;
		}
		if (target == float.class || target == Float.class) {
			return (float) v;
		}
		if (target == short.class || target == Short.class) {
			return (short) v;
		}
		if (target == byte.class || target == Byte.class) {
			return (byte) v;
		}
		if (target == BigInteger.class) {
			return BigInteger.valueOf(v);
		}
		// Box to the narrowest type that holds the value, like Common Lisp fixnums.
		return v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE ? (Object) (int) v : (Object) v;
	}

	// A proper list (or rank-1 vector) converts to a Java array (element-wise to the
	// component type, recursively) or, for any List-compatible reference target, to a
	// java.util.List of boxed elements.
	private static int marshalSequence(List<@Nullable Object> elements, Class<?> target, @Nullable Object[] out,
			int index, int functions, @Nullable Object through, @Nullable String javaComponent) {
		@Nullable Object[] slot = new @Nullable Object[1];
		if (target.isArray()) {
			int componentCost = arrayComponentCost(javaComponent, target);
			if (componentCost == NO_MATCH) {
				return NO_MATCH;
			}
			Class<?> component = target.getComponentType();
			Object array = Array.newInstance(component, elements.size());
			int total = javaComponent != null ? componentCost : COST_CONVERT;
			for (int i = 0; i < elements.size(); i++) {
				int cost = marshal(elements.get(i), component, slot, 0, functions, through);
				if (cost == NO_MATCH) {
					return NO_MATCH;
				}
				if (javaComponent == null) {
					total += cost;
				}
				Array.set(array, i, slot[0]);
			}
			out[index] = array;
			return total;
		}
		if (target.isAssignableFrom(ArrayList.class)) {
			List<@Nullable Object> list = new ArrayList<>(elements.size());
			int total = COST_BOXED;
			for (Object element : elements) {
				int cost = marshal(element, Object.class, slot, 0, functions, through);
				if (cost == NO_MATCH) {
					return NO_MATCH;
				}
				total += cost;
				list.add(slot[0]);
			}
			out[index] = list;
			return total;
		}
		return NO_MATCH;
	}

	private static @Nullable List<@Nullable Object> properListElements(Object[] cons) {
		List<@Nullable Object> result = new ArrayList<>();
		Object current = cons;
		while (current != null) {
			if (!(current instanceof Object[] cell) || current.getClass() != Object[].class || cell.length != 2
					|| cell[0] instanceof Integer) {
				return null; // improper tail (incl. a function value)
			}
			result.add(cell[0]);
			current = cell[1];
		}
		return result;
	}

	static @Nullable Object unmarshal(@Nullable Object o) {
		return unmarshal(o, false, false);
	}

	// The Lisp value of a Java value: Java's false is nil, or |false| (javaFalse, a call
	// ending in :java-false) -- an array's elements alike (mirrors JvmJavaDirectSites'
	// _junm / _junf).
	static @Nullable Object unmarshal(@Nullable Object o, boolean javaFalse) {
		return unmarshal(o, javaFalse, false);
	}

	// unmarshal at a call ending in :octets too (octets): a byte[] -- the value or an
	// element of an array -- is the (unsigned-byte 8) vector it is (mirrors
	// JvmJavaDirectSites' _juno / _jufo).
	static @Nullable Object unmarshal(@Nullable Object o, boolean javaFalse, boolean octets) {
		if (o == null) {
			return null;
		}
		if (o instanceof Boolean b) {
			return b ? "T" : javaFalse ? JAVA_FALSE : null;
		}
		if (o instanceof Integer i) {
			return (long) i;
		}
		if (o instanceof Long) {
			return o;
		}
		if (o instanceof Short s) {
			return (long) s;
		}
		if (o instanceof Byte b) {
			return (long) b;
		}
		if (o instanceof Double) {
			return o;
		}
		if (o instanceof Float f) {
			return (double) f;
		}
		if (o instanceof BigInteger b) {
			// A Java BigInteger is a Lisp integer, a fixnum when it fits (as
			// interpreted).
			return b.bitLength() < 64 ? (Object) b.longValue() : b;
		}
		if (o instanceof Character c) {
			// A Java char is a UTF-16 code unit; the Lisp CHARACTER is a length-1
			// int[]{codePoint}. Wrap directly (BMP code units are also code points).
			return new int[] { c.charValue() };
		}
		if (o instanceof String s) {
			return quote(s);
		}
		if (octets && o instanceof byte[]) {
			return o;
		}
		if (o.getClass().isArray()) {
			// A byte[] without :octets stays the list of signed bytes a java: call has
			// always answered; every other array is the Clojure typed array it stands for
			// (a rank-1 vector stamped with its component), as interpreted.
			return o instanceof byte[] ? arrayToList(o, javaFalse, octets) : arrayToVector(o, javaFalse, octets);
		}
		Class<?> valueClass = javaValueClass;
		Method value = javaValueMethod;
		if (valueClass != null && value != null && valueClass.isInstance(o)) {
			try {
				return value.invoke(o); // a java:handle or java:view: the value it stands
										// for
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException("java interop: cannot read a handle", ex);
			}
		}
		return o; // any other object stays a wrapped host object
	}

	// The byte[] a :bytes view hands Java (runtime/RontoJavaBytesView.bytes).
	private static Object bytesOf(Object view) {
		try {
			return Objects.requireNonNull(Objects.requireNonNull(javaBytesViewBytes).invoke(view));
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException("java interop: cannot read a :bytes view", ex);
		}
	}

	// A Java array result surfaces as a Lisp list, elements unmarshalled recursively (a
	// byte[] without :octets).
	private static @Nullable Object arrayToList(Object array, boolean javaFalse, boolean octets) {
		Object result = null;
		for (int i = Array.getLength(array) - 1; i >= 0; i--) {
			result = new Object[] { unmarshal(Array.get(array, i), javaFalse, octets), result };
		}
		return result;
	}

	// Every other Java array answers the Clojure typed array it stands for: a rank-1
	// general array of its unmarshalled elements, its header's slot 4 stamping the
	// component type so a later java: call passes the array type it really is (mirrors
	// eval/JavaInterop's arrayToVector and the interpreter's LispArray.javaComponent).
	private static Object arrayToVector(Object array, boolean javaFalse, boolean octets) {
		int length = Array.getLength(array);
		ArrayList<Object> list = new ArrayList<>(length + 1);
		Object[] header = new Object[] { new Object[] { Long.valueOf(length) }, null, null, null,
				"\"" + array.getClass().getComponentType().getName() + "\"" };
		list.add(header);
		for (int i = 0; i < length; i++) {
			list.add(unmarshal(Array.get(array, i), javaFalse, octets));
		}
		return list;
	}

	// The Java array component a Lisp vector stands for (header slot 4 of a
	// non-displaced array long enough to have one), or null. The slot is shared with a
	// remembered element type, whose names are raw strings; a Lisp string is
	// quote-framed, so only a quoted String there is the component.
	private static @Nullable String javaComponentOf(@Nullable Object value) {
		Object[] header = lispArrayHeader(value);
		if (header == null || header.length < 5 || header[3] != null || !isLispString(header[4])) {
			return null;
		}
		return stringValue((String) header[4]);
	}

	// What an array target costs a value stamped with a Java component: exact for its own
	// array type, WIDEN for a supertype array, NO_MATCH for anything else (mirrors
	// eval/JavaInterop's arrayComponentCost).
	private static int arrayComponentCost(@Nullable String javaComponent, Class<?> target) {
		if (javaComponent == null || !target.isArray()) {
			return COST_CONVERT;
		}
		Class<?> component = target.getComponentType();
		if (component == null) {
			return COST_CONVERT;
		}
		String name = component.getName();
		if (javaComponent.equals(name)) {
			return COST_EXACT;
		}
		return "java.lang.Object".equals(name) && javaComponent.indexOf('.') >= 0 ? COST_WIDEN : NO_MATCH;
	}

	// After a call, copies what Java stored into an array argument back into the Clojure
	// typed array it was marshalled from, so the program reads what Java wrote (mirrors
	// eval/JavaInterop's writeBackArrays). The vector is rebuilt boxed from the array's
	// elements; only a value stamped with a Java component writes back.
	private static void writeBackArrays(@Nullable Object[] values, Object[] overload, @Nullable Object[] handed,
			boolean javaFalse, boolean octets) {
		if (handed == null) {
			return;
		}
		Class<?>[] params = (Class<?>[]) overload[1];
		boolean packs = (Boolean) overload[2];
		int fixed = packs ? params.length - 1 : params.length;
		for (int i = 0; i < fixed && i < values.length; i++) {
			writeBackArray(values[i], params[i], handed[i], javaFalse, octets);
		}
		if (packs && !params[fixed].isPrimitive()) {
			Class<?> component = params[fixed].getComponentType();
			Object packed = handed[fixed];
			if (component != null && packed != null) {
				for (int i = fixed; i < values.length; i++) {
					writeBackArray(values[i], component, Array.get(packed, i - fixed), javaFalse, octets);
				}
			}
		}
	}

	private static void writeBackArray(@Nullable Object value, Class<?> target, @Nullable Object javaArray,
			boolean javaFalse, boolean octets) {
		if (javaArray == null || !target.isArray()) {
			return;
		}
		Object lisp = value;
		Class<?> viewClass = javaListViewClass;
		if (viewClass != null && viewClass.isInstance(value)) {
			lisp = viewValueOf(value);
		}
		Object[] header = lispArrayHeader(lisp);
		if (header == null || header.length < 5 || header[3] != null || !isLispString(header[4])) {
			return;
		}
		String component = stringValue((String) header[4]);
		if (arrayComponentCost(component, target) == NO_MATCH) {
			return;
		}
		Object[] dims = (Object[]) header[0];
		int length = Math.min(Array.getLength(javaArray), ((Number) dims[0]).intValue());
		ArrayList<Object> list = (ArrayList<Object>) Objects.requireNonNull(lisp);
		list.clear();
		list.add(new Object[] { header[0], null, null, null, header[4] });
		for (int i = 0; i < length; i++) {
			list.add(unmarshal(Array.get(javaArray, i), javaFalse, octets));
		}
	}

	private static boolean isLispString(@Nullable Object v) {
		return v instanceof String s && !s.isEmpty() && s.charAt(0) == '"';
	}

	/**
	 * The unquoted value when {@code v} is a Lisp string -- a mutable character vector
	 * rendered first -- otherwise null.
	 */
	private static @Nullable String lispString(@Nullable Object v) {
		return rendered(v) instanceof String s && isLispString(s) ? stringValue(s) : null;
	}

	/**
	 * The value with a mutable character vector rendered to its quote-framed string;
	 * anything else (including an {@code ArrayList} that is not a character vector, which
	 * {@code _strv} passes through) is returned as it is.
	 */
	private static @Nullable Object rendered(@Nullable Object v) {
		Method strv = strvMethod;
		if (strv != null && v != null && v.getClass() == ArrayList.class) {
			try {
				return strv.invoke(null, v);
			}
			catch (ReflectiveOperationException ex) {
				return v;
			}
		}
		return v;
	}

	private static String stringValue(String s) {
		return s.substring(1, s.length() - 1);
	}

	private static String quote(String s) {
		return "\"" + s + "\"";
	}

	// A wrapped host object is any value outside the compiled Lisp representation:
	// not a Long/Double/BigInteger integer or float, not a String symbol or string, not
	// a Java array (an int[]{codePoint} CHARACTER, a BigInteger[] ratio, an Object[]
	// cons / function value / instance, a double[]/float[]/byte[] specialized vector --
	// a Java array a call answers is unmarshalled into a list, so none is ever a host
	// object), not a Lisp array (an ArrayList whose slot 0 is its Object[] header), not a
	// Lisp hash table and not a travelling runtime class's value (a complex number).
	// Mirrored by JvmJavaDirectSites' _jhost: a resolved site and the bridge classify
	// alike.
	private static boolean isJavaObject(@Nullable Object v) {
		if (v == null || v instanceof Long || v instanceof Double || v instanceof BigInteger || v instanceof String
				|| v.getClass().isArray()) {
			return false;
		}
		if (lispArrayHeader(v) != null || isLispTable(v)) {
			return false;
		}
		// A handle or a view is a host object, though its class travels with the program.
		Class<?> valueClass = javaValueClass;
		if (valueClass != null && valueClass.isInstance(v)) {
			return true;
		}
		return !v.getClass().getName().startsWith(RUNTIME_PACKAGE_PREFIX);
	}

	// A Lisp array's Object[] header (slot 0 of an ArrayList), or null for anything else.
	// The class is exact -- a Lisp array is never a subclass of it -- so a host
	// subclass's own isEmpty / get are never asked. Mirrors JvmJavaDirectSites' _jlarr.
	private static Object @Nullable [] lispArrayHeader(@Nullable Object v) {
		if (v == null || v.getClass() != ArrayList.class) {
			return null;
		}
		ArrayList<?> list = (ArrayList<?>) v;
		return !list.isEmpty() && list.get(0) instanceof Object[] header ? header : null;
	}

	// Whether a value is a Lisp hash table: an instance of the travelling table class,
	// which no host value is. Mirrors JvmJavaDirectSites' _jltab.
	private static boolean isLispTable(@Nullable Object v) {
		return v != null && v.getClass().getName().equals(HASH_TABLE_CLASS);
	}

	// How a message shows a value: the program's printer (prin1), as the interpreter
	// shows it; a minimal prin1-ish text when the program has none.
	private static String describe(@Nullable Object v) {
		Method print = lispToStringMethod;
		if (print != null) {
			try {
				return (String) print.invoke(null, v);
			}
			catch (ReflectiveOperationException ex) {
				// Fall through to the minimal text.
			}
		}
		if (v == null) {
			return "NIL";
		}
		if (v instanceof int[] cp && cp.length == 1) {
			return "#\\" + Character.toString(cp[0]);
		}
		if (v instanceof String || v instanceof Long || v instanceof Double) {
			return String.valueOf(v);
		}
		return "#<java " + v.getClass().getName() + ">";
	}

	private static Class<?> loadClass(String name) {
		Class<?> cached = CLASSES.get(name);
		if (cached != null) {
			return cached;
		}
		try {
			// Initializing, as a direct call's class constant does: static state is
			// ready when the member runs. A class that cannot link refuses here, naming
			// the missing class (.kb/clojure-frontend.md, "Classes compiled against
			// `clojure.lang`").
			Class<?> cls = Class.forName(name);
			remember(CLASSES, name, cls);
			return cls;
		}
		catch (ClassNotFoundException ex) {
			throw new RuntimeException("No such class: " + name);
		}
		catch (NoClassDefFoundError ex) {
			throw unlinkable(name, ex);
		}
		catch (ExceptionInInitializerError ex) {
			throw initializerFailed(name, ex);
		}
	}

	// What the oracle's reflector refuses a call, a construction or a field with
	// (mirrors compiler/JavaOverloads.noMatchingMethod/noMatchingCtor/noMatchingField;
	// this class must stand alone).
	private static String noMatchingMethod(String name, int argc, @Nullable String contextClass) {
		return "No matching method " + name + " found taking " + argc + " args"
				+ (contextClass != null ? " for " + contextClass : "");
	}

	private static String noMatchingCtor(String className) {
		return "No matching ctor found for class " + className;
	}

	private static String noMatchingField(String name, String className) {
		return "No matching field found: " + name + " for class " + className;
	}

	// What a failed resolution throws: the oracle's refusal carried by a
	// java:java-exception, as the program's _jfail decides for a failed call.
	private static RuntimeException noMatch(String what, String oracleWords) {
		return fail(what, new IllegalArgumentException(oracleWords));
	}

	// The ClassCastException of a forced conversion marshal() refuses, in the
	// oracle's words but without its module tail (as the portable lowering spells
	// them; mirrors eval/JavaInterop's checked conversions, whose Lisp class names
	// castFromName spells here too -- this class must stand alone).
	private static ClassCastException castFailure(String from, String to) {
		return new ClassCastException("class " + from + " cannot be cast to class " + to);
	}

	// The class a forced conversion casts to for the target: the box for a
	// primitive (as the oracle's emitUnboxArg casts a primitive target through its
	// box), the target's own name otherwise (mirrors eval/JavaInterop).
	private static String castTargetName(Class<?> target) {
		if (target == boolean.class) {
			return "java.lang.Boolean";
		}
		if (target == char.class) {
			return "java.lang.Character";
		}
		if (target.isPrimitive()) {
			return "java.lang.Number";
		}
		return target.getName();
	}

	// The class a forced conversion names a kindless value with: a list's LispCons
	// (an instance's LispInstance) or a ratio's LispRatio (as the direct sites'
	// _jcls spells them), anything else the representation's own (a view's, as the
	// interpreter's checked conversion refuses it).
	private static String castFromName(@Nullable Object value) {
		if (value != null && value.getClass() == Object[].class) {
			Object[] arr = (Object[]) value;
			if (arr.length > 0 && arr[0] instanceof String[]) {
				return "am.ik.rontolisp.LispInstance";
			}
			return "am.ik.rontolisp.LispCons";
		}
		if (value instanceof BigInteger[]) {
			return "am.ik.rontolisp.LispRatio";
		}
		return value == null ? "null" : value.getClass().getName();
	}

	// What a failed Java call throws when the failure is already a throwable (a
	// resolution's): the error calling the member, a java:java-exception carrying
	// it, as the program's _jfail decides for its direct calls.
	private static RuntimeException fail(String what, Throwable cause) {
		String text = "error " + what + ": ";
		Method fail = failMethod;
		if (fail != null) {
			try {
				Throwable answer = (Throwable) fail.invoke(null, cause, text);
				if (answer instanceof RuntimeException exception) {
					return exception;
				}
				throw rethrow(answer);
			}
			catch (ReflectiveOperationException unexpected) {
				// The error calling the member, below.
			}
		}
		RuntimeException failure = new RuntimeException(text + cause);
		failure.initCause(cause);
		return failure;
	}

	// What a failed call throws, as the program's _jfail decides for its direct calls:
	// what a callback raised, as it is, or the error calling the member.
	private static RuntimeException fail(String what, ReflectiveOperationException ex) {
		return fail(what, ex instanceof InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : ex);
	}

	// What a java: site over a class that cannot link throws: the interpreter's
	// refusal in words (eval/JavaInterop.unlinkable), as the RuntimeException a
	// program's catch takes -- a dependency's class compiled against a language that
	// is not here (metosin/reitit-core's reitit.Trie over clojure.lang;
	// .kb/clojure-frontend.md, "Classes compiled against `clojure.lang`").
	// Any other LinkageError is not caught: it propagates as it did.
	// KEEP THE TWO IN SYNC (JavaBridgeTemplateParityTest).
	private static RuntimeException unlinkable(String className, NoClassDefFoundError ex) {
		String detail = ex.getMessage();
		String missing = detail != null ? detail.replace('/', '.') : String.valueOf(ex);
		return new RuntimeException("Cannot link class " + className + ": missing class " + missing);
	}

	// The missing class an ExceptionInInitializerError's cause chain holds, or
	// null: a dependency class whose static initializer needs a missing class
	// initializes with it, while a genuinely broken initializer holds none
	// (.kb/clojure-frontend.md, "Classes compiled against `clojure.lang`").
	// KEEP IN SYNC with eval/JavaInterop.unlinkableCause.
	private static @Nullable NoClassDefFoundError unlinkableCause(Throwable ex) {
		Throwable current = ex;
		while (current != null) {
			if (current instanceof NoClassDefFoundError missing) {
				return missing;
			}
			current = current.getCause();
		}
		return null;
	}

	// What a java: site over a class whose initialization needs a missing class
	// throws: the same refusal unlinkable answers; a genuinely broken
	// initializer's own failure is rethrown as it was.
	private static RuntimeException initializerFailed(String className, ExceptionInInitializerError ex) {
		NoClassDefFoundError cause = unlinkableCause(ex);
		if (cause != null) {
			return unlinkable(className, cause);
		}
		throw ex;
	}

}
