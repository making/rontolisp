package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.java.JavaEmitter.Context;
import am.ik.rontolisp.java.JavaEmitter.Invocation;
import am.ik.rontolisp.java.JavaEmitter.Typed;
import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import am.ik.rontolisp.java.JavaType.TypeParameter;
import am.ik.rontolisp.java.JavaType.Variable;
import am.ik.rontolisp.java.JavaType.Wildcard;
import org.jspecify.annotations.Nullable;

import static am.ik.rontolisp.java.JavaForms.call;
import static am.ik.rontolisp.java.JavaForms.cl;
import static am.ik.rontolisp.java.JavaForms.integer;
import static am.ik.rontolisp.java.JavaForms.list;
import static am.ik.rontolisp.java.JavaForms.quote;
import static am.ik.rontolisp.java.JavaForms.runtimeCall;

/**
 * The classes of the library whose values are Lisp values, so that their members are
 * forms and not Java source: a {@code String} is the host's string, a boxed {@code int}
 * the number and a boxed {@code long} the number in a cons, a {@code StringBuilder} an
 * adjustable character vector; and the classes that hold no value at all ({@code Math},
 * {@code System}). Every other class of the library is Java source in the jar, and a
 * member of one that Java cannot say is declared {@code native} there and is a form here
 * ({@link #NATIVES}). Written here from the API specification's names and signatures;
 * nothing of a JDK is read ({@code .kb/java-frontend-provenance.md}). Each class has the
 * members programs reach, not its whole surface: a member missing here is refused by
 * name.
 */
final class JavaIntrinsics {

	/**
	 * The system properties every target answers ({@code rontolisp.internal.Support}'s
	 * {@code property}): any other key is {@code null} where a program is compiled.
	 * {@code user.dir} is the working directory, asked of the host where a constant key
	 * names it ({@link #WORKING_DIRECTORY}) and {@code null} where the host names none.
	 * The two versions are the Java SE release the subset's API follows, keys the
	 * specification of {@code System.getProperties} says are always there.
	 */
	static final Set<String> PROPERTIES = Set.of("line.separator", "file.separator", "path.separator", "file.encoding",
			"native.encoding", "stdin.encoding", "stdout.encoding", "stderr.encoding", "java.version",
			"java.specification.version");

	/**
	 * The key of the working directory: asked of the host only where a call names it by a
	 * constant, so that a program asking another key holds nothing of the files.
	 */
	static final String WORKING_DIRECTORY = "user.dir";

	/** The class holding the system properties of a program that sets one. */
	private static final String SYSTEM_PROPERTIES = "rontolisp.internal.SystemProperties";

	/** The class holding the native image's property of a program that sets it. */
	private static final String NATIVE_IMAGE_PROPERTY = "rontolisp.internal.NativeImageProperty";

	private static final String CONSOLE = "java.io.Console";

	/**
	 * The key GraalVM's native image answers {@code runtime} to in the image it built
	 * ({@code org.graalvm.nativeimage.ImageInfo}'s documented property): a program here
	 * is compiled ahead of time and reads no class file, as such an image, and a library
	 * asking it takes the way it takes in one (Spring's {@code NativeDetector}: its AOT
	 * artifacts, no type proxies, no class generated where it runs). Answered where a
	 * call names it by a constant, as the working directory is, so a program asking
	 * another key is compiled as before.
	 */
	static final String IMAGE_CODE = "org.graalvm.nativeimage.imagecode";

	/** What {@link #IMAGE_CODE} is: the code runs in the image, not in its build. */
	static final String IMAGE_CODE_RUNTIME = "runtime";

	private static final String OBJECT = "java.lang.Object";

	private static final String STRING = "java.lang.String";

	private static final String STRING_BUFFER = "java.lang.StringBuffer";

	private static final String NUMBER = "java.lang.Number";

	/**
	 * The three field updaters, whose {@code newUpdater} is lowered where it is called.
	 */
	static final List<String> FIELD_UPDATERS = List.of("java.util.concurrent.atomic.AtomicIntegerFieldUpdater",
			"java.util.concurrent.atomic.AtomicLongFieldUpdater",
			"java.util.concurrent.atomic.AtomicReferenceFieldUpdater");

	private static final String CHARS = "java.lang.CharSequence";

	private static final String COMPARABLE = "java.lang.Comparable";

	private static final String SERIALIZABLE = "java.io.Serializable";

	private static final String APPENDABLE = "java.lang.Appendable";

	/**
	 * The source class a thread is, which holds what the monitor members are written in.
	 */
	private static final String THREAD = "java.lang.Thread";

	private static final String THROWABLE = "java.lang.Throwable";

	private static final String INTERRUPTED = "java.lang.InterruptedException";

	private static final String UNSUPPORTED_ENCODING = "java.io.UnsupportedEncodingException";

	/** The source class holding the members of these classes that are written in Java. */
	private static final String SUPPORT = "rontolisp.internal.Support";

	private static final String DISK = "rontolisp.internal.Disk";

	/** The server of {@code com.sun.net.httpserver}, Java source over the transport. */
	static final String SERVING = "rontolisp.internal.HttpServing";

	/** The client of {@code java.net.http}, Java source over {@code rontolisp:fetch}. */
	private static final String HTTP = "rontolisp.internal.Http";

	/** The transport between the two in a run of tests its target sends no request. */
	private static final String LOOPBACK = "rontolisp.internal.Loopback";

	private static final String PATTERN = "java.util.regex.Pattern";

	private static final String SCANNER = "java.util.Scanner";

	/** The natives of the library whose {@code String} may be {@code null}. */
	private static final Set<String> NULLABLE_NATIVES = Set.of(SCANNER + ".findInLine(String)",
			SCANNER + ".findWithinHorizon(String,int)");

	static final String CHARSET = "java.nio.charset.Charset";

	/** The interface of the numbers a format writes by their own digits. */
	static final String EXACT = "rontolisp.internal.Exact";

	/** The conversions of a format the run time leaves to the library. */
	static final String CONVERSIONS = "java.util.Conversions";

	static final String FORMATTABLE = "java.util.Formattable";

	/**
	 * The static fields of the library's Java source that a static method of the class
	 * answers where they are read ({@link JavaClass.Accessor}), by qualified name: held
	 * in a variable, such a field's object would be made, and its class be one of the
	 * program's, in every program that uses any member of the class.
	 */
	static final Map<String, JavaClass.Accessor> ANSWERED_FIELDS = Map.of("java.util.Collections.EMPTY_LIST",
			new JavaClass.Accessor("java.util.Collections", "emptyList"), "java.util.Collections.EMPTY_SET",
			new JavaClass.Accessor("java.util.Collections", "emptySet"), "java.util.Collections.EMPTY_MAP",
			new JavaClass.Accessor("java.util.Collections", "emptyMap"));

	/**
	 * The questions of {@code java.util.Conversions} answered by whether a control of the
	 * program can name a conversion ({@code JavaEmitter.Context#namesConversion}).
	 */
	private static final Map<String, Character> FORMAT_CONVERSIONS = Map.of(CONVERSIONS + ".generals()", 'g',
			CONVERSIONS + ".hexes()", 'a', CONVERSIONS + ".times()", 't', CONVERSIONS + ".zoneTexts()", 'Z');

	/**
	 * The questions of {@code java.util.Conversions} answered by whether the program
	 * makes an instance of a class under one of the library's.
	 */
	private static final String MILLIS = CONVERSIONS + ".millis()";

	private static final String GIVEN_CALENDARS = CONVERSIONS + ".calendars()";

	private static final Map<String, String> FORMAT_ARGUMENTS = Map.of(CONVERSIONS + ".exacts()", EXACT,
			CONVERSIONS + ".dates()", "java.util.Date", CONVERSIONS + ".temporals()",
			"java.time.temporal.TemporalAccessor", CONVERSIONS + ".formattables()", FORMATTABLE);

	private static final String ASSERT = "org.assertj.core.api.";

	private static final String CLASS_CLASS = "java.lang.Class";

	/**
	 * The boxes, each with the method of {@code rontolisp.internal.Primitives} answering
	 * its {@code TYPE}.
	 */
	private static final Map<String, String> PRIMITIVE_TYPES = Map.of("java.lang.Boolean", "ofBoolean",
			"java.lang.Character", "ofChar", "java.lang.Byte", "ofByte", "java.lang.Short", "ofShort",
			"java.lang.Integer", "ofInt", "java.lang.Long", "ofLong", "java.lang.Float", "ofFloat", "java.lang.Double",
			"ofDouble");

	/**
	 * The library's members writing a format of the program's, by the index of their
	 * control: a call of one names its control as {@code String.format} does, and the
	 * library's own format of the control names nothing.
	 */
	private static final Map<String, Integer> FORMAT_CONTROLS = Map.ofEntries(
			Map.entry("java.io.PrintStream.printf(String,Object[])", 0),
			Map.entry("java.io.PrintStream.printf(java.util.Locale,String,Object[])", 1),
			Map.entry("java.io.PrintStream.format(String,Object[])", 0),
			Map.entry("java.io.PrintStream.format(java.util.Locale,String,Object[])", 1),
			Map.entry("java.io.PrintWriter.printf(String,Object[])", 0),
			Map.entry("java.io.PrintWriter.printf(java.util.Locale,String,Object[])", 1),
			Map.entry("java.io.PrintWriter.format(String,Object[])", 0),
			Map.entry("java.io.PrintWriter.format(java.util.Locale,String,Object[])", 1),
			Map.entry("java.util.Formatter.format(String,Object[])", 0),
			Map.entry("java.util.Formatter.format(java.util.Locale,String,Object[])", 1),
			// AssertJ's descriptions and messages of arguments
			Map.entry(ASSERT + "AbstractAssert.as(String,Object[])", 0),
			Map.entry(ASSERT + "AbstractAssert.describedAs(String,Object[])", 0),
			Map.entry(ASSERT + "AbstractAssert.withFailMessage(String,Object[])", 0),
			Map.entry(ASSERT + "AbstractAssert.failWithMessage(String,Object[])", 0),
			Map.entry(ASSERT + "AbstractThrowableAssert.hasMessage(String,Object[])", 0),
			Map.entry(ASSERT + "AbstractThrowableAssert.hasMessageContaining(String,Object[])", 0),
			Map.entry(ASSERT + "AbstractSoftAssertions.fail(String,Object[])", 0),
			Map.entry(ASSERT + "Assertions.fail(String,Object[])", 0),
			Map.entry(ASSERT + "ThrowableTypeAssert.as(String,Object[])", 0),
			Map.entry(ASSERT + "NotThrownAssert.as(String,Object[])", 0));

	/**
	 * A text a format's control is joined of names the conversions it holds, where each
	 * of its specifiers ends in it: a control of such texts holds those of each.
	 */
	private static final JavaEmitter.Naming FORMAT_PART = new JavaEmitter.Naming() {

		@Override
		public void name(Context lowering, @Nullable String text) {
			lowering.namesFormat(text != null && JavaFormatControls.parts(text) != null ? text : null);
		}

		@Override
		public JavaEmitter.Naming ofOperands() {
			return this;
		}
	};

	/** A format's control names the conversions it holds. */
	static final JavaEmitter.Naming FORMAT_NAMING = new JavaEmitter.Naming() {

		@Override
		public void name(Context lowering, @Nullable String text) {
			lowering.namesFormat(text);
		}

		@Override
		public JavaEmitter.Naming ofOperands() {
			return FORMAT_PART;
		}
	};

	/** Whether a member of {@code String} writes a format of the control it is given. */
	static boolean isFormat(JavaClass.Method method) {
		return method.owner.intrinsic && method.owner.name.equals(STRING)
				&& (method.name.equals("format") || method.name.equals("formatted"));
	}

	/** A message's pattern names the format types it holds. */
	private static final JavaEmitter.Naming MESSAGE_NAMING = (lowering, text) -> lowering.namesMessage(text);

	/** A date format's pattern names its letters. */
	private static final JavaEmitter.Naming DATE_NAMING = (lowering, text) -> lowering.namesDatePattern(text);

	/** What a call of a member of the library tells the lowering by what it gives it. */
	@FunctionalInterface
	interface Telling {

		void tell(Context lowering, List<Typed> arguments);

		/**
		 * Whether a call reflection makes tells it too: not where what nothing told is
		 * refused by name as the program runs.
		 */
		default boolean byReflection() {
			return true;
		}

		/** A text given tells what it names. */
		static Telling of(int index, JavaEmitter.Naming naming) {
			return (lowering, arguments) -> lowering.names(arguments.get(index), naming);
		}

		/** Styles of a date and a time, each {@code -1} where there is none. */
		static Telling ofStyles(int date, int time) {
			return (lowering, arguments) -> namesDateStyles(lowering, date, time);
		}

		/**
		 * Styles given, of a date and a time, by their places among the arguments, each
		 * {@code -1} where there is none.
		 */
		static Telling ofGivenStyles(int date, int time) {
			return (lowering, arguments) -> namesDateStyles(lowering, style(arguments, date), style(arguments, time));
		}

		private static int style(List<Typed> arguments, int index) {
			return index < 0 ? -1
					: arguments.get(index).constant() instanceof Number style ? style.intValue() : ANY_STYLE;
		}

	}

	/**
	 * The pattern of a message given, by its place among the arguments: {@code -1} for a
	 * member past which a message of any pattern may be formatted.
	 */
	private record MessageTelling(int index) implements Telling {

		@Override
		public void tell(Context lowering, List<Typed> arguments) {
			if (this.index < 0) {
				lowering.namesMessage(null);
			}
			else {
				lowering.names(arguments.get(this.index), MESSAGE_NAMING);
			}
		}

		@Override
		public boolean byReflection() {
			return false;
		}

	}

	/** A style of a date or a time computed where the program runs. */
	private static final int ANY_STYLE = 4;

	/**
	 * Notes what the style of a message's date or time names: a keyword's pattern, or its
	 * own.
	 */
	static void namesDateStyle(Context lowering, boolean time, String style) {
		int known = switch (style.trim().toLowerCase(java.util.Locale.ROOT)) {
			case "", "medium" -> 2;
			case "short" -> 3;
			case "long" -> 1;
			case "full" -> 0;
			default -> -1;
		};
		if (known < 0) {
			lowering.namesDatePattern(style);
		}
		else {
			namesDateStyles(lowering, time ? -1 : known, time ? known : -1);
		}
	}

	/**
	 * Notes the letters of the patterns the styles of a date and a time have in the
	 * library's kinds of locale ({@code DateFormat.Styles.PATTERNS}: eight a kind, the
	 * dates' before the times').
	 */
	private static void namesDateStyles(Context lowering, int date, int time) {
		String[] pieces = lowering.libraryText("java.text.DateFormat.Styles", "PATTERNS").split("\\|");
		StringBuilder named = new StringBuilder();
		for (int i = 0; i < pieces.length; i++) {
			int style = i % 8 < 4 ? date : time;
			if (style == ANY_STYLE || style == i % 4) {
				named.append(pieces[i]).append('|');
			}
		}
		lowering.namesDatePattern(named.toString());
	}

	/**
	 * The members of the library a call of the program's tells something by: a pattern of
	 * {@code MessageFormat} or {@code SimpleDateFormat} the format types or the letters
	 * it holds; a parameter given to a {@code LogRecord} that any message may be
	 * formatted with one; a localized pattern, in the letters of the format's symbols,
	 * that any letter may be named; the styles of a date and a time the letters of their
	 * patterns; a field set of a calendar that it is an offset. The library's own calls
	 * pass on what a call of the program's told.
	 */
	private static final Map<String, Telling> TELLING = Map.ofEntries(
			Map.entry("java.text.MessageFormat.<init>(String)", new MessageTelling(0)),
			Map.entry("java.text.MessageFormat.<init>(String,java.util.Locale)", new MessageTelling(0)),
			Map.entry("java.text.MessageFormat.applyPattern(String)", new MessageTelling(0)),
			Map.entry("java.text.MessageFormat.format(String,Object[])", new MessageTelling(0)),
			Map.entry("java.util.logging.Logger.log(java.util.logging.Level,String,Object)", new MessageTelling(1)),
			Map.entry("java.util.logging.Logger.log(java.util.logging.Level,String,Object[])", new MessageTelling(1)),
			Map.entry("java.util.logging.Logger.logp(java.util.logging.Level,String,String,String,Object)",
					new MessageTelling(3)),
			Map.entry("java.util.logging.Logger.logp(java.util.logging.Level,String,String,String,Object[])",
					new MessageTelling(3)),
			Map.entry("java.util.logging.LogRecord.setParameters(Object[])", new MessageTelling(-1)),
			Map.entry("java.text.SimpleDateFormat.<init>(String)", Telling.of(0, DATE_NAMING)),
			Map.entry("java.text.SimpleDateFormat.<init>(String,java.util.Locale)", Telling.of(0, DATE_NAMING)),
			Map.entry("java.text.SimpleDateFormat.<init>(String,java.text.DateFormatSymbols)",
					Telling.of(0, DATE_NAMING)),
			Map.entry("java.text.SimpleDateFormat.applyPattern(String)", Telling.of(0, DATE_NAMING)),
			Map.entry("java.text.SimpleDateFormat.applyLocalizedPattern(String)",
					(lowering, arguments) -> lowering.namesDatePattern(null)),
			Map.entry("java.text.SimpleDateFormat.<init>()", Telling.ofStyles(3, 3)),
			Map.entry("java.text.DateFormat.getInstance()", Telling.ofStyles(3, 3)),
			Map.entry("java.text.DateFormat.getDateInstance()", Telling.ofStyles(2, -1)),
			Map.entry("java.text.DateFormat.getTimeInstance()", Telling.ofStyles(-1, 2)),
			Map.entry("java.text.DateFormat.getDateTimeInstance()", Telling.ofStyles(2, 2)),
			Map.entry("java.text.DateFormat.getDateInstance(int)", Telling.ofGivenStyles(0, -1)),
			Map.entry("java.text.DateFormat.getDateInstance(int,java.util.Locale)", Telling.ofGivenStyles(0, -1)),
			Map.entry("java.text.DateFormat.getTimeInstance(int)", Telling.ofGivenStyles(-1, 0)),
			Map.entry("java.text.DateFormat.getTimeInstance(int,java.util.Locale)", Telling.ofGivenStyles(-1, 0)),
			Map.entry("java.text.DateFormat.getDateTimeInstance(int,int)", Telling.ofGivenStyles(0, 1)),
			Map.entry("java.text.DateFormat.getDateTimeInstance(int,int,java.util.Locale)",
					Telling.ofGivenStyles(0, 1)),
			Map.entry("java.util.Calendar.set(int,int)", (lowering, arguments) -> {
				// ZONE_OFFSET and DST_OFFSET, or a field computed where the program runs
				if (!(arguments.get(0).constant() instanceof Number field) || field.intValue() == 15
						|| field.intValue() == 16) {
					lowering.setsOffset();
				}
			}));

	/** What a call of a member tells, or {@code null} for one that tells nothing. */
	static @Nullable Telling telling(String member) {
		return TELLING.get(member);
	}

	/** Whether a message's pattern can name the format type number or choice. */
	private static final String MESSAGE_TYPED = "java.text.MessageFormat.typed()";

	/**
	 * Whether a message's pattern can name the format type date or time: a constant one
	 * does, or one is computed where the program runs and a message may be given a date.
	 */
	private static final String MESSAGE_DATED = "java.text.MessageFormat.dated()";

	/** Whether a message can hold a date format: one its pattern names, or one set. */
	private static final String MESSAGE_DATES = "java.text.MessageFormat.dates()";

	/** Whether a message may be given a date: the program hands one on as an object. */
	private static final String MESSAGE_MOMENTS = "java.text.MessageFormat.moments()";

	/** What sets a format of a message. */
	private static final List<String> MESSAGE_FORMATS_SET = List.of("java.text.MessageFormat.setFormat",
			"java.text.MessageFormat.setFormats", "java.text.MessageFormat.setFormatByArgumentIndex",
			"java.text.MessageFormat.setFormatsByArgumentIndex");

	/** The index of the control of a member of the library writing a format, or null. */
	static @Nullable Integer formatControl(String member) {
		return FORMAT_CONTROLS.get(member);
	}

	/**
	 * A library member's lowering that may keep its own body: {@code null} for the body.
	 */
	@FunctionalInterface
	interface LibraryEmitter {

		@Nullable LispVal emit(JavaEmitter.Context lowering, JavaEmitter.Invocation call);

	}

	/**
	 * {@code Objects.hashCode} and {@code Objects.hash} by the static types of their
	 * arguments, or {@code null} for a member that is neither: the library's own body
	 * where an argument's type tells none or the program holds the hash code of any
	 * object.
	 */
	static @Nullable LibraryEmitter objectHash(String member) {
		if (member.equals("java.util.Objects.hashCode(Object)")) {
			return (lowering, call) -> lowering.hashCodeOf(call.arguments().get(0), call.pos());
		}
		if (member.equals("java.util.Objects.hash(Object[])")) {
			return (lowering, call) -> {
				List<Typed> given = lowering.spread(call.arguments().get(0));
				if (given == null) {
					return null;
				}
				LispVal accumulated = integer(1);
				Integer constant = 1;
				for (Typed element : given) {
					LispVal hash = lowering.hashOf(element, call.pos());
					if (hash == null) {
						return null;
					}
					if (constant != null && hash instanceof LispInteger value) {
						// the same wrapping of an int as the loop's 31 * hash + element
						constant = 31 * constant + (int) value.value();
						accumulated = integer(constant);
					}
					else {
						accumulated = JavaForms.wrap(Primitive.INT,
								call("+", JavaForms.wrap(Primitive.INT, call("*", integer(31), accumulated)), hash));
						constant = null;
					}
				}
				return accumulated;
			};
		}
		return null;
	}

	private static final String STREAM = "java.util.stream.Stream";

	private static final String INT_STREAM = "java.util.stream.IntStream";

	/** The streams of a string, written in Java in the library's own source. */
	private static final String FLOWS = "rontolisp.internal.Flows";

	/** The source class of the UTF-16 charsets, which only a program naming one makes. */
	private static final String UTF16 = "rontolisp.internal.Utf16";

	private static final String LOCALE = "java.util.Locale";

	private static final String COMPARATOR = "java.util.Comparator";

	private static final String FUNCTION = "java.util.function.Function";

	private static final String SYSTEM = "java.lang.System";

	private static final String PROPERTIES_CLASS = "java.util.Properties";

	/**
	 * What {@code System.out} and {@code System.err} are as the receiver of a print: the
	 * host's stream itself. Their value anywhere else is an object of the library's
	 * {@code java.io.PrintStream}, made the first time one is asked for.
	 */
	static final String STANDARD_STREAM = "rontolisp.internal.StandardStream";

	/** The boxes, and what each holds. */
	private static final Map<String, Primitive> BOXES = Map.of("java.lang.Integer", Primitive.INT, "java.lang.Long",
			Primitive.LONG, "java.lang.Double", Primitive.DOUBLE, "java.lang.Boolean", Primitive.BOOLEAN,
			"java.lang.Character", Primitive.CHAR, "java.lang.Byte", Primitive.BYTE, "java.lang.Short", Primitive.SHORT,
			"java.lang.Float", Primitive.FLOAT);

	private static final LispSymbol OUT = cl("*standard-output*");

	/** Answers sixty-four bits of the host's entropy, as a long. */
	private static final LispSymbol ENTROPY = new LispSymbol(
			PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, LispNames.RANDOM_LONG_INTERNAL));

	private JavaIntrinsics() {
	}

	/**
	 * The primitive a box class holds, or {@code null} for any other type; a type
	 * variable bounded by a box is the box.
	 */
	static @Nullable Primitive unboxed(JavaType type) {
		if (type instanceof Variable variable) {
			for (JavaType bound : variable.parameter().bounds) {
				Primitive held = unboxed(bound);
				if (held != null) {
					return held;
				}
			}
			return null;
		}
		return type instanceof ClassType boxed ? BOXES.get(boxed.declaration().name) : null;
	}

	/** The box class of a primitive type. */
	static ClassType boxed(Primitive primitive, JavaClasses classes) {
		for (Map.Entry<String, Primitive> box : BOXES.entrySet()) {
			if (box.getValue() == primitive) {
				return classes.libraryType(box.getKey());
			}
		}
		throw new IllegalStateException("no box of " + primitive);
	}

	/** Whether a class's values are told from every other's by {@link #predicate}. */
	static boolean isPlain(JavaClass declaration) {
		return switch (declaration.name) {
			case "java.lang.StringBuilder", STRING_BUFFER, NUMBER -> true;
			default -> BOXES.containsKey(declaration.name);
		};
	}

	/**
	 * The methods of the library's Java source that answer a field or what a native does,
	 * which their bodies do not tell to be no {@code null}, and answer none by what is
	 * specified of them.
	 */
	private static final Set<String> PRESENT = Set.of("java.lang.Enum.name()", "java.lang.Enum.toString()",
			"java.lang.Class.getName()", "java.lang.Class.getTypeName()", "java.lang.Class.getSimpleName()",
			"java.lang.reflect.Method.getName()", "java.lang.reflect.Field.getName()",
			"java.math.BigInteger.toString()", "java.security.SecureRandom.toString()", "java.time.ZoneId.toString()",
			"java.time.ZoneOffset.toString()", "java.util.Locale.toString()");

	/** Whether a method of the library is one of {@link #PRESENT}. */
	static boolean isPresent(String member) {
		return PRESENT.contains(member);
	}

	/** Whether a class is one of the two whose values are texts that grow. */
	static boolean isBuilder(JavaClass declaration) {
		return declaration.name.equals("java.lang.StringBuilder") || declaration.name.equals(STRING_BUFFER);
	}

	/**
	 * The function testing that a value is an instance of an intrinsic class, or
	 * {@code null} for a class holding no value.
	 */
	static @Nullable LispSymbol predicate(JavaClass declaration) {
		return switch (declaration.name) {
			case STRING -> cl("simple-string-p");
			// a boxed int is the number, a boxed long the number in a cons with its tag
			case "java.lang.Integer" -> cl("integerp");
			case "java.lang.Long" -> JavaForms.runtime("long-p");
			case "java.lang.Byte" -> JavaForms.runtime("byte-p");
			case "java.lang.Short" -> JavaForms.runtime("short-p");
			case "java.lang.Float" -> JavaForms.runtime("float-p");
			case "java.lang.Double" -> cl("floatp");
			case "java.lang.Character" -> cl("characterp");
			case "java.lang.Boolean" -> JavaForms.runtime("boolean-p");
			case NUMBER -> JavaForms.runtime("number-p");
			case "java.lang.StringBuilder", STRING_BUFFER -> JavaForms.runtime("sb-p");
			default -> null;
		};
	}

	/**
	 * The digests of {@code java.security} by the number the library gives each
	 * ({@code rontolisp.internal.Hashing}), each with the names a JDK knows it by, its
	 * standard name first and its aliases after, as a running JDK's providers answer them
	 * through the public {@code Provider} API. The one table of them: a constant name is
	 * looked up here where it is written, whatever its case, any other name in the form
	 * {@code Hashing.digestNumber} is lowered to, and the library's providers hold these
	 * names ({@code Hashing.names}; {@code .kb/java-frontend.md}, "java.security and
	 * javax.crypto").
	 */
	private static final List<List<String>> DIGEST_NAMES = List.of(
			List.of("MD5", "1.2.840.113549.2.5", "OID.1.2.840.113549.2.5"),
			List.of("SHA-1", "SHA", "SHA1", "1.3.14.3.2.26", "OID.1.3.14.3.2.26"),
			List.of("SHA-224", "SHA224", "2.16.840.1.101.3.4.2.4", "OID.2.16.840.1.101.3.4.2.4"),
			List.of("SHA-256", "SHA256", "2.16.840.1.101.3.4.2.1", "OID.2.16.840.1.101.3.4.2.1"),
			List.of("SHA-384", "SHA384", "2.16.840.1.101.3.4.2.2", "OID.2.16.840.1.101.3.4.2.2"),
			List.of("SHA-512", "SHA512", "2.16.840.1.101.3.4.2.3", "OID.2.16.840.1.101.3.4.2.3"),
			List.of("SHA-512/224", "SHA512/224", "2.16.840.1.101.3.4.2.5", "OID.2.16.840.1.101.3.4.2.5"),
			List.of("SHA-512/256", "SHA512/256", "2.16.840.1.101.3.4.2.6", "OID.2.16.840.1.101.3.4.2.6"),
			List.of("MD2", "1.2.840.113549.2.2", "OID.1.2.840.113549.2.2"),
			List.of("SHA3-224", "2.16.840.1.101.3.4.2.7", "OID.2.16.840.1.101.3.4.2.7"),
			List.of("SHA3-256", "2.16.840.1.101.3.4.2.8", "OID.2.16.840.1.101.3.4.2.8"),
			List.of("SHA3-384", "2.16.840.1.101.3.4.2.9", "OID.2.16.840.1.101.3.4.2.9"),
			List.of("SHA3-512", "2.16.840.1.101.3.4.2.10", "OID.2.16.840.1.101.3.4.2.10"),
			List.of("SHAKE128-256", "SHAKE128", "2.16.840.1.101.3.4.2.11", "OID.2.16.840.1.101.3.4.2.11"),
			List.of("SHAKE256-512", "SHAKE256", "2.16.840.1.101.3.4.2.12", "OID.2.16.840.1.101.3.4.2.12"));

	/**
	 * The HMACs of {@code javax.crypto.Mac}, by their digest's number: a JDK has none
	 * over MD2 or SHAKE.
	 */
	private static final List<List<String>> MAC_NAMES = List.of(List.of("HmacMD5"),
			List.of("HmacSHA1", "1.2.840.113549.2.7", "OID.1.2.840.113549.2.7"),
			List.of("HmacSHA224", "1.2.840.113549.2.8", "OID.1.2.840.113549.2.8"),
			List.of("HmacSHA256", "1.2.840.113549.2.9", "OID.1.2.840.113549.2.9"),
			List.of("HmacSHA384", "1.2.840.113549.2.10", "OID.1.2.840.113549.2.10"),
			List.of("HmacSHA512", "1.2.840.113549.2.11", "OID.1.2.840.113549.2.11"),
			List.of("HmacSHA512/224", "1.2.840.113549.2.12", "OID.1.2.840.113549.2.12"),
			List.of("HmacSHA512/256", "1.2.840.113549.2.13", "OID.1.2.840.113549.2.13"), List.of(),
			List.of("HmacSHA3-224", "2.16.840.1.101.3.4.2.13", "OID.2.16.840.1.101.3.4.2.13"),
			List.of("HmacSHA3-256", "2.16.840.1.101.3.4.2.14", "OID.2.16.840.1.101.3.4.2.14"),
			List.of("HmacSHA3-384", "2.16.840.1.101.3.4.2.15", "OID.2.16.840.1.101.3.4.2.15"),
			List.of("HmacSHA3-512", "2.16.840.1.101.3.4.2.16", "OID.2.16.840.1.101.3.4.2.16"));

	/**
	 * The PBKDF2 factories of {@code javax.crypto.SecretKeyFactory}, by their HMAC's
	 * digest's number: a JDK has none over MD5, MD2, SHA-3 or SHAKE.
	 */
	private static final List<List<String>> FACTORY_NAMES = List.of(List.of(),
			List.of("PBKDF2WithHmacSHA1", "1.2.840.113549.1.5.12", "OID.1.2.840.113549.1.5.12"),
			List.of("PBKDF2WithHmacSHA224"), List.of("PBKDF2WithHmacSHA256"), List.of("PBKDF2WithHmacSHA384"),
			List.of("PBKDF2WithHmacSHA512"), List.of("PBKDF2WithHmacSHA512/224"), List.of("PBKDF2WithHmacSHA512/256"));

	/**
	 * The names of a JDK's Macs and factories this library has none of, in upper case: a
	 * program writing one as a constant is refused by name, where a name computed where
	 * it runs is the JDK's {@code NoSuchAlgorithmException}. It has every digest a JDK
	 * has.
	 */
	private static final Set<String> ABSENT_MACS = Set.of("SSLMACMD5", "SSLMACSHA1", "HMACPBESHA1", "HMACPBESHA224",
			"HMACPBESHA256", "HMACPBESHA384", "HMACPBESHA512", "HMACPBESHA512/224", "HMACPBESHA512/256",
			"PBEWITHHMACSHA1", "PBEWITHHMACSHA224", "PBEWITHHMACSHA256", "PBEWITHHMACSHA384", "PBEWITHHMACSHA512",
			"PBEWITHHMACSHA512/224", "PBEWITHHMACSHA512/256");

	private static final Set<String> ABSENT_FACTORIES = absentFactories();

	private static Set<String> absentFactories() {
		List<String> names = new ArrayList<>(List.of("DES", "DESEDE", "TRIPLEDES", "PBE", "PBEWITHMD5ANDDES",
				"PBEWITHMD5ANDTRIPLEDES", "PBEWITHSHA1ANDDESEDE", "PBEWITHSHA1ANDRC2_40", "PBEWITHSHA1ANDRC2_128",
				"PBEWITHSHA1ANDRC4_40", "PBEWITHSHA1ANDRC4_128"));
		for (String oid : List.of("1.2.840.113549.1.12.1.1", "1.2.840.113549.1.12.1.2", "1.2.840.113549.1.12.1.3",
				"1.2.840.113549.1.12.1.5", "1.2.840.113549.1.12.1.6", "1.2.840.113549.1.5.3")) {
			names.add(oid);
			names.add("OID." + oid);
		}
		for (String hmac : List.of("SHA1", "SHA224", "SHA256", "SHA384", "SHA512", "SHA512/224", "SHA512/256")) {
			names.add("PBEWITHHMAC" + hmac + "ANDAES_128");
			names.add("PBEWITHHMAC" + hmac + "ANDAES_256");
		}
		return Set.copyOf(names);
	}

	/** The number of a name in upper case in a table, -1 for none. */
	private static int numbered(List<List<String>> table, String upper) {
		for (int number = 0; number < table.size(); number++) {
			for (String name : table.get(number)) {
				if (name.toUpperCase(java.util.Locale.ROOT).equals(upper)) {
					return number;
				}
			}
		}
		return -1;
	}

	/**
	 * The keyword a WIT label names, from the constant a {@code @WitImport} binding
	 * writes it as: the label upcased, as the boundary spells it
	 * ({@code :NO-SUCH-STORE}).
	 */
	private static LispVal witLabel(Invocation call, int index) {
		if (!(call.arguments().get(index).constant() instanceof String label)) {
			throw new IllegalStateException("a WIT binding's label is a constant");
		}
		return new LispSymbol(":" + label.toUpperCase(java.util.Locale.ROOT));
	}

	/**
	 * The lookup of a name in upper case where the program runs: one {@code cond} over a
	 * table's names, -1 for none.
	 */
	private static LispVal numberForm(Context lowering, List<List<String>> table, LispVal upper) {
		LispSymbol name = lowering.temporary();
		List<LispVal> clauses = new ArrayList<>();
		for (int number = 0; number < table.size(); number++) {
			List<LispVal> tests = new ArrayList<>();
			for (String alias : table.get(number)) {
				tests.add(call("equal", name, JavaForms.string(alias.toUpperCase(java.util.Locale.ROOT))));
			}
			if (!tests.isEmpty()) {
				clauses.add(list(JavaForms.form(cl("or"), tests), integer(number)));
			}
		}
		clauses.add(list(JavaForms.T, integer(-1)));
		return JavaForms.let(name, upper, List.of(JavaForms.form(cl("cond"), clauses)));
	}

	/**
	 * The names of a kind of algorithm a JDK has (0 the digests, 1 the Macs, 2 the
	 * factories) by number, as the arrays of {@code String} a {@code String[][]} holds:
	 * its standard name first, then its aliases; no name for a number of none.
	 */
	private static LispVal namesForm(Invocation call) {
		if (!(call.arguments().get(0).constant() instanceof Integer kind)) {
			throw new IllegalStateException("the kind of the names a provider holds is a constant");
		}
		List<LispVal> numbers = new ArrayList<>();
		for (List<String> names : List.of(DIGEST_NAMES, MAC_NAMES, FACTORY_NAMES).get(kind)) {
			List<LispVal> strings = new ArrayList<>();
			for (String name : names) {
				strings.add(JavaForms.string(name));
			}
			numbers.add(JavaForms.form(cl("vector"), strings));
		}
		return JavaForms.form(cl("vector"), numbers);
	}

	/**
	 * A digest of its number at its start, under a name: its own class's constructor, so
	 * that no other digest's class is made.
	 */
	private static LispVal digestEngine(Context lowering, int digest, LispVal name) {
		String internal = "rontolisp.internal.";
		return switch (digest) {
			case 0 -> lowering.library(internal + "Md5", "of", List.of(name));
			case 1 -> lowering.library(internal + "Sha1", "of", List.of(name));
			case 2, 3 -> lowering.library(internal + "Sha256", "of", List.of(name, integer(digest)));
			case 8 -> lowering.library(internal + "Md2", "of", List.of(name));
			case 9, 10, 11, 12, 13, 14 -> lowering.library(internal + "Sha3", "of", List.of(name, integer(digest)));
			default -> lowering.library(internal + "Sha512", "of", List.of(name, integer(digest)));
		};
	}

	/**
	 * {@code getInstance(String)} of a digest, a Mac or a factory: a name written as a
	 * constant is its algorithm's class where it is written, so a program naming SHA-256
	 * holds no other digest; one a JDK has and this does not is refused by name, one no
	 * JDK has is the refusal a lookup would throw; any other name is looked up.
	 */
	private static JavaEmitter named(String className, List<List<String>> table, Set<String> absent, String what) {
		return (lowering, call) -> {
			if (!(call.arguments().get(0).constant() instanceof String name)) {
				return lowering.library(className, "lookup", List.of(call.argument(0)));
			}
			String upper = name.toUpperCase(java.util.Locale.ROOT);
			int number = numbered(table, upper);
			if (number < 0) {
				if (absent.contains(upper)) {
					throw lowering.unsupported(call.pos(), what + " " + name);
				}
				return lowering.library(className, "absent", List.of(call.argument(0)));
			}
			if (className.equals("java.security.MessageDigest")) {
				return digestEngine(lowering, number, call.argument(0));
			}
			LispVal engine = digestEngine(lowering, number, JavaForms.string(name));
			return lowering.library(className, "of", List.of(call.argument(0), engine));
		};
	}

	/**
	 * The static method of the library's Java source answering the charset a name written
	 * as a constant names, for the names programs write, whatever their case;
	 * {@code null} for any other name, which the library looks up where the program runs.
	 * A subset of what {@code Charset.find} takes: a call given such a name reaches that
	 * one charset, where a lookup reaches them all.
	 */
	static JavaClass.@Nullable Accessor charsetNamed(String name) {
		return switch (name.toUpperCase(java.util.Locale.ROOT)) {
			case "UTF-8", "UTF8" -> new JavaClass.Accessor(CHARSET, "utf8");
			case "ISO-8859-1", "ISO8859_1", "LATIN1" -> new JavaClass.Accessor(CHARSET, "latin1");
			case "US-ASCII", "ASCII" -> new JavaClass.Accessor(CHARSET, "ascii");
			case "UTF-16" -> new JavaClass.Accessor(UTF16, "marked");
			case "UTF-16BE" -> new JavaClass.Accessor(UTF16, "big");
			case "UTF-16LE" -> new JavaClass.Accessor(UTF16, "little");
			default -> null;
		};
	}

	private static final String ZONE_ID = "java.time.ZoneId";

	private static final String REGIONAL = ZONE_ID + ".regional()";

	/** The same question, asked where a formatter reads a zone's name. */
	private static final String STEP_REGIONAL = "java.time.format.Step.regional()";

	private static final String ZONE_CHANGES = "java.time.zone.ZoneChanges";

	private static final String TIME_ZONE = "java.util.TimeZone";

	/** The same question, asked where java.util makes a zone of a region. */
	private static final String UTIL_REGIONAL = TIME_ZONE + ".regional()";

	/**
	 * java.util's zone of a region whose offset changes, which asks java.time's rules in
	 * numbers.
	 */
	private static final String REGION_ZONE = "java.util.RegionZone";

	private static final String FOREIGN = "java.time.Iso.foreign()";

	/** Whether the program makes a {@code TemporalAdjuster} of its own. */
	private static final String ADJUSTERS = "java.time.Iso.adjusters()";

	private static final String ADJUSTER = "java.time.temporal.TemporalAdjuster";

	/**
	 * Whether a stream may meet a collector whose finisher its marks say not to apply:
	 * one of a class of the program's own, or one {@code Collector.of} is given a
	 * finisher for. In a program making neither, each finisher is applied unasked.
	 */
	private static final Set<String> COLLECTORS = Set.of("java.util.stream.Collected.own()",
			"rontolisp.internal.ObjectFlow.collectors()");

	private static boolean collectors(JavaEmitter.Context lowering) {
		return lowering.reaches("java.util.stream.Collected.given")
				|| lowering.makesOther("java.util.stream.Collector", "java.util.stream.Collected");
	}

	private static final String WANTED = "java.time.format.DateTimeFormatter.wanted()";

	/**
	 * Whether the build hands the log records to the host's log ({@code --wasi-logging}):
	 * the root logger's handler is then the host's.
	 */
	private static final String TO_HOST = "java.util.logging.LogManager.toHost()";

	/** Whether where a logger's call stands is each thread's own. */
	private static final String TOLD_AT_ONCE = "java.util.logging.Logger.atOnce()";

	private static final String POOL = "java.util.concurrent.ThreadPoolExecutor";

	private static final String TIMETABLE = "rontolisp.internal.Timetable";

	/**
	 * Whether a pool's worker, or a timetable's thread, rests where it would wait for
	 * work: no thread leaves a function in its middle ({@code --optimize=closed}).
	 */
	private static final List<String> RESTS = List.of(POOL + ".rests()", TIMETABLE + ".rests()");

	/** What a thread rests through, which the question below watches. */
	private static final String REST = THREAD + ".rest";

	/**
	 * Whether a thread may rest, so that its end asks whether it did: one reaching a
	 * rest.
	 */
	private static final String THREAD_RESTS = THREAD + ".rests()";

	/**
	 * Whether a class of the program overrides a thread's run(), so that a thread that
	 * would rest is asked whether it is of its own class.
	 */
	private static final String RUN_OVERRIDDEN = THREAD + ".overridden()";

	/**
	 * Whether a class below {@code Properties} has a {@code put} of its own, which then
	 * keeps a file's entries.
	 */
	private static final String PUT_OVERRIDDEN = PROPERTIES_CLASS + ".overridden()";

	/**
	 * Whether the program uses a thread's group: it asks for one, or names a handler or a
	 * method of {@code ThreadGroup}. What a thread is of its group -- its constructor,
	 * its text, its priority's cap, the handler that takes what it left -- is lowered
	 * only then ({@code .kb/java-frontend.md}, "Threads").
	 */
	private static final String GROUPS = THREAD + ".groups()";

	/** The Thread members whose reach makes the answer to {@link #GROUPS} yes. */
	private static final List<String> GROUP_ASKING = List.of(THREAD + ".getThreadGroup",
			THREAD + ".getUncaughtExceptionHandler", THREAD + ".setUncaughtExceptionHandler",
			THREAD + ".setDefaultUncaughtExceptionHandler");

	private static final String ZONE_WANTED = ZONE_ID + ".wanted()";

	private static final String LOCALE_WANTED = "java.util.Locale.wanted()";

	/**
	 * Whether the program can make a locale other than the five every program may have:
	 * whether it reaches the member making them, or code outside the library constructs
	 * one, which only the five do inside it (foreignLocales).
	 */
	private static final String LOCALES_FOREIGN = "rontolisp.internal.Locales.foreign()";

	/**
	 * Whether the program sets a default locale: whether it reaches the member keeping
	 * one, which a call giving {@code Locale.US}, the default where none is set, does
	 * not.
	 */
	private static final String LOCALE_CHOSEN = "rontolisp.internal.Locales.chosen()";

	/** The member keeping the default locale a program sets. */
	private static final String LOCALE_CHOOSE = "java.util.Locale.choose";

	/** What a {@code Formatter}'s format appends each text by. */
	private static final String FORMATTER_PUT = "java.util.Formatter.put";

	private static final String STANDARD_OUTPUT = "java.io.StandardOutput";

	private static final String STANDARD_INPUT = "java.io.StandardInput";

	/** Whether the program gives {@code System.setOut} or {@code setErr} a stream. */
	private static final String OUT_REPLACED = STANDARD_OUTPUT + ".replaced()";

	/** Whether the program gives {@code System.setIn} a stream. */
	private static final String IN_REPLACED = STANDARD_INPUT + ".replaced()";

	/**
	 * The member keeping the stream {@code System.setOut} and {@code setErr} are given.
	 */
	static final String OUT_REPLACE = STANDARD_OUTPUT + ".replace";

	/** The member keeping the stream {@code System.setIn} is given. */
	private static final String IN_REPLACE = STANDARD_INPUT + ".replace";

	/** Whether the program sets a default zone. */
	private static final String ZONE_CHOSEN = "rontolisp.internal.Dates.chosen()";

	/** Whether the default zone, where the program sets none, is the host's to name. */
	private static final String ZONE_HOSTED = "rontolisp.internal.Dates.hosted()";

	/** The member making every locale but the five. */
	private static final String LOCALE_MADE = "java.util.Locale.made";

	/** The constructors of a locale. */
	private static final String LOCALE_CONSTRUCTED = "java.util.Locale.<init>";

	/** The library's answers for a locale other than the five. */
	private static final String LOCALES = "rontolisp.internal.Locales";

	/** The question of a calendar, asked in each package that answers it. */
	private static final List<String> CALENDARS = List.of("java.time.Iso.calendars()",
			"java.time.temporal.TemporalQueries.calendars()", "java.time.format.Parsed.calendars()");

	private static final String FORMATTER = "java.time.format.DateTimeFormatter";

	private static final String FORMATTER_BUILDER = "java.time.format.DateTimeFormatterBuilder";

	/**
	 * What a pattern's run of three or more of M, L, e or c notes beside its letter: a
	 * field in words.
	 */
	static final char WORDS = '#';

	/**
	 * What a pattern's run of two of u or y notes beside its letter: a year of two
	 * digits.
	 */
	static final char TWO_DIGITS = '2';

	/** In a date pattern of the program's own source, the letter z. */
	static final char OWN_ZONE = '@';

	/**
	 * The letters of a pattern each question of Patterns asks for, with {@link #WORDS},
	 * {@link #TWO_DIGITS} and the {@code [} that opens an optional section.
	 */
	private static final Map<String, String> PATTERN_LETTERS = Map.ofEntries(
			Map.entry("java.time.format.Patterns.weeks()", "YwWec"),
			Map.entry("java.time.format.Patterns.quarters()", "Qq"),
			Map.entry("java.time.format.Patterns.julian()", "g"), Map.entry("java.time.format.Patterns.zones()", "zv"),
			Map.entry("java.time.format.Patterns.periods()", "B"),
			Map.entry("java.time.format.Patterns.localizedOffsets()", "OZ"),
			Map.entry("java.time.format.Patterns.words()", "GEa" + WORDS),
			Map.entry("java.time.format.Patterns.reduced()", String.valueOf(TWO_DIGITS)),
			Map.entry("java.time.format.Patterns.fractions()", "S"),
			Map.entry("java.time.format.Patterns.zoneIds()", "V"),
			Map.entry("java.time.format.Patterns.offsets()", "XxZ"), Map.entry("java.time.format.Patterns.pads()", "p"),
			Map.entry("java.time.format.Patterns.optionals()", "["));

	/** What reads a date by a date format's pattern. */
	private static final String DATE_READ = "java.text.SimpleDateFormat.parse";

	/**
	 * What a question of SimpleDateFormat is answered by.
	 *
	 * @param letters the letters of a pattern it asks for, with {@link #WORDS} for a
	 * month in words and {@link #TWO_DIGITS} for a year of one letter or two
	 * @param read whether they matter only where the program reads a date; a date format
	 * of the program's own, which sees its calendar, answers it then
	 * @param members what a program reaching one of them answers it by, whatever its
	 * patterns name
	 */
	private record DateAsked(String letters, boolean read, List<String> members) {

		boolean answer(Context lowering) {
			return (!this.read || lowering.reaches(DATE_READ))
					&& (lowering.namesDateLetter(this.letters) || messagesComputeDates(lowering))
					|| this.members.stream().anyMatch(lowering::reaches)
					|| this.read && lowering.makesOther("java.text.DateFormat", "java.text.SimpleDateFormat");
		}

	}

	/**
	 * The questions answered by the letters the program's date patterns name: a week
	 * year, a zone or an offset, a word -- or what makes symbols --, the century a year
	 * of two digits is read in -- or what tells where it starts.
	 */
	private static final Map<String, DateAsked> DATE_LETTERS = Map.of("java.text.SimpleDateFormat.weekYears()",
			new DateAsked("Y", false, List.of()), "java.text.SimpleDateFormat.zones()",
			new DateAsked("zZX", false, List.of()), "java.text.SimpleDateFormat.words()",
			new DateAsked("GEa" + WORDS, false,
					List.of("java.text.DateFormatSymbols.<init>", "java.text.MessageFormat.moment")),
			"java.text.SimpleDateFormat.centuries()",
			new DateAsked(String.valueOf(TWO_DIGITS), true, List.of("java.text.SimpleDateFormat.set2DigitYearStart",
					"java.text.SimpleDateFormat.get2DigitYearStart", "java.text.DateFormat.getCalendar")));

	/**
	 * Whether the program can set an offset field of a calendar, or a date format read
	 * one.
	 */
	private static final String OFFSETS_SET = "java.util.Calendar.offsets()";

	/** What reads the offset of a text by a date format's pattern. */
	private static final String OFFSET_READ = "java.text.SimpleDateFormat.zone";

	/**
	 * Whether a calendar of the program can have fields set whose instant is not computed
	 * yet: the program sets or clears one, or makes a calendar of its own.
	 */
	private static final String FIELDS_PENDING = "java.util.Calendar.pending()";

	/** What leaves the fields of a calendar pending. */
	private static final List<String> FIELDS_SET = List.of("java.util.Calendar.set", "java.util.Calendar.clear");

	/** Whether a question of a date format asks for a letter of its pattern. */
	static boolean asksDateLetter(char letter) {
		return letter == OWN_ZONE
				|| DATE_LETTERS.values().stream().anyMatch(asked -> asked.letters().indexOf(letter) >= 0);
	}

	/**
	 * Whether a date format writes the names of regions for the letter z: where the
	 * program's own source gives a pattern that may name it, or the names are there for
	 * another class. A pattern a library the program uses gives is refused by name where
	 * it meets a region: the names are 12 KB of a module, and Spring and Jackson read RFC
	 * 1123's GMT by such patterns.
	 */
	private static final String DATE_REGIONS = "java.text.SimpleDateFormat.regions()";

	private static final String ZONE_NAMED = "java.time.format.ZoneNames.name";

	private static boolean dateRegions(Context lowering) {
		return lowering.datesNameZones() || lowering.reaches(ZONE_NAMED);
	}

	/**
	 * The questions answered by whether the program makes an instance of a class of the
	 * library: the words of a quarter where it makes the fields of IsoFields, the
	 * resolving of a day's period where it makes the part that reads one, the reading of
	 * a zone's name in words where it makes the part that writes and reads one, the
	 * formatter's locale handed to its parts where it makes the part of a requested
	 * template, the calendar a text names kept where it makes the part that reads one, a
	 * MessageFormat's DecimalFormat or ChoiceFormat written back or chosen through where
	 * it makes one.
	 */
	private static final Map<String, String> MADE = Map.of(CONVERSIONS + ".regions()", "java.time.ZoneRegion",
			"java.time.format.Texts.quarters()", "java.time.temporal.IsoFields.Field",
			"java.time.format.Parsed.periods()", "java.time.format.Step.DayPeriod",
			"java.time.format.Parsed.zoneTexts()", "java.time.format.Step.ZoneText",
			"java.time.format.Step.zoneTexts()", "java.time.format.Step.ZoneText", "java.time.format.Step.templated()",
			"java.time.format.Step.Templated", "java.time.format.Parsed.calendarsRead()",
			"java.time.format.Step.CalendarName", "java.text.MessageFormat.decimals()", "java.text.DecimalFormat",
			"java.text.MessageFormat.choices()", "java.text.ChoiceFormat");

	/** A calendar of the program's own: a class under {@code Chronology} but ISO's. */
	private static final List<String> OWN_CALENDAR = List.of("java.time.chrono.Chronology",
			"java.time.chrono.IsoChronology");

	/**
	 * The questions answered by whether the program makes an instance of a class under
	 * one of the library's other than one of its own: the resolving of a field that is no
	 * {@code ChronoField} where it makes one; where it makes a calendar of its own, the
	 * refusal of a calendar of no type and what a value of another calendar is written,
	 * read, ordered and added in (each package asking its own).
	 */
	private static final Map<String, List<String>> OTHERS = Map.of("java.time.format.Parsed.others()",
			List.of("java.time.temporal.TemporalField", "java.time.temporal.ChronoField"),
			"java.time.format.Texts.ownCalendars()", OWN_CALENDAR, "java.time.Iso.ownCalendars()", OWN_CALENDAR,
			"java.time.temporal.IsoFields.ownCalendars()", OWN_CALENDAR, "java.time.Iso.fields()",
			List.of("java.time.temporal.TemporalField", "java.time.temporal.ChronoField"));

	/**
	 * Whether the program asks a stream for its spliterator, so that a stream keeps what
	 * its source reports.
	 */
	private static final String MARKED = "rontolisp.internal.Flow.marked()";

	/** What a stream's spliterator is made by: reached where the program asks for one. */
	private static final String SPLIT_ASKED = "rontolisp.internal.Flow.own";

	/**
	 * Whether a collection of the program's own source declares its spliterator, which a
	 * JDK's stream of a collection takes its elements from. One of a library the program
	 * uses is streamed by its iterator: Spring's maps have such a collection, and every
	 * program of it would pay for the asking.
	 */
	private static final String SPLIT_OVERRIDDEN = "rontolisp.internal.Flow.overridden()";

	/**
	 * The questions answered by whether the program reaches a method of the library: the
	 * characters of a formatter's numbers where it can give one a decimal style, the
	 * cutting of the fields read where it can name the fields to resolve, a lenient
	 * resolving where it can give a resolver style that is no read of STRICT or SMART, a
	 * zoned date-time of a calendar of its own written where it can give a formatter a
	 * zone, a method's text where it makes a method in full, a thread's own context
	 * loader where it can set one, a DecimalFormat's reading as a BigDecimal where it can
	 * ask for one, a SimpleDateFormat's number format where it can ask a date format for
	 * one, a calendar's leniency where it can set one, the properties of a logging
	 * configuration where it can give the log manager one to read.
	 */
	private static final Map<String, String> REACHES = Map.ofEntries(
			Map.entry("java.time.format.DateTimeFormatter.decimals()", FORMATTER + ".withDecimalStyle"),
			Map.entry("java.time.format.Parsed.filtered()", FORMATTER + ".withResolverFields"),
			Map.entry("java.time.format.Parsed.lenients()", FORMATTER + ".anyStyle"),
			Map.entry("java.time.format.DateTimeFormatter.zones()", FORMATTER + ".withZone"),
			Map.entry("java.lang.reflect.Method.full0()", "java.lang.reflect.Method.found"),
			Map.entry("java.lang.Thread.contextSet()", "java.lang.Thread.setContextClassLoader"),
			Map.entry("java.text.DecimalFormat.bigDecimals()", "java.text.DecimalFormat.setParseBigDecimal"),
			Map.entry("java.text.SimpleDateFormat.numbers()", "java.text.DateFormat.getNumberFormat"),
			Map.entry("java.util.Calendar.strict()", "java.util.Calendar.setLenient"),
			Map.entry("java.util.logging.LogManager.reads()", "java.util.logging.Configuration.read"),
			Map.entry(MARKED, SPLIT_ASKED), Map.entry(LOCALE_CHOSEN, LOCALE_CHOOSE),
			Map.entry(ZONE_CHOSEN, TIME_ZONE + ".setDefault"), Map.entry(OUT_REPLACED, OUT_REPLACE),
			Map.entry(IN_REPLACED, IN_REPLACE));

	/** The class a program that registers something for its end ends through. */
	static final String SHUTDOWN = "rontolisp.internal.Shutdown";

	/** What {@code chars()} of a text is: its UTF-16 units. */
	static final String UNITS = "rontolisp.internal.Flows.chars";

	/** Whether a text of the program can hold half a surrogate pair alone. */
	private static final String HALVES = "java.io.StandardOutput.halves()";

	/** Whether the program can tell what its comparators are asked. */
	private static final String ASKED = "java.util.Arrays.asked()";

	/** What registers something for the end: a hook, a file to delete. */
	static final List<String> ENDING = List.of(SHUTDOWN + ".addHook", SHUTDOWN + ".deleteOnExit");

	/**
	 * Whether the program registers something for its end, so that each of its ends goes
	 * through {@code Shutdown}: {@code System.exit} and the entry.
	 */
	static boolean ends(JavaEmitter.Context lowering) {
		return lowering.reaches(ENDING.get(0)) || lowering.reaches(ENDING.get(1));
	}

	/**
	 * Whether reaching a method of the library, by its class and name, answers a
	 * question.
	 */
	static boolean watched(String member) {
		return REACHES.containsValue(member) || member.equals(LOCALE_MADE) || ENDING.contains(member)
				|| member.equals(OFFSET_READ) || FIELDS_SET.contains(member) || member.equals(DATE_READ)
				|| MESSAGE_FORMATS_SET.contains(member) || member.equals(ZONE_NAMED)
				|| DATE_LETTERS.values().stream().anyMatch(asked -> asked.members().contains(member))
				|| member.equals(ANNOTATIONS_LISTED) || member.equals(REST) || GROUP_ASKING.contains(member)
				|| member.startsWith("java.lang.ThreadGroup.") || SOCKETS_MADE.contains(member) || member.equals(UNITS)
				|| member.equals(FORMATTER_PUT);
	}

	/**
	 * What a socket of the program's is made by. A program reaching one has its host's
	 * resolver beside its sockets ({@code eval/SocketsLibrary}), whose lookup waits for
	 * the host; one reaching neither is given a resolver that asks no host, or is no
	 * served program.
	 */
	private static final List<String> SOCKETS_MADE = List.of("java.net.Socket.<init>", "java.net.ServerSocket.<init>");

	/**
	 * What every list of annotations is made by: a program reaching it compares and
	 * writes annotations as a JDK does ({@code JavaClasses.annotationsInFull}).
	 */
	static final String ANNOTATIONS_LISTED = "rontolisp.internal.Annotations.listed";

	/** Whether reaching a method of the library from outside it answers a question. */
	static boolean watchedOutside(String member) {
		return member.equals(LOCALE_CONSTRUCTED);
	}

	/**
	 * Whether the program can make a locale other than the five every program may have.
	 */
	private static boolean foreignLocales(JavaEmitter.Context lowering) {
		return lowering.reaches(LOCALE_MADE) || lowering.reachesOutside(LOCALE_CONSTRUCTED);
	}

	/**
	 * Whether the program uses a thread's group ({@link #GROUPS}).
	 */
	private static boolean groups(JavaEmitter.Context lowering) {
		if (lowering.reaches("java.lang.ThreadGroup.<init>") || lowering.reaches("java.lang.ThreadGroup.getName")
				|| lowering.reaches("java.lang.ThreadGroup.getParent")
				|| lowering.reaches("java.lang.ThreadGroup.getMaxPriority")
				|| lowering.reaches("java.lang.ThreadGroup.setMaxPriority")
				|| lowering.reaches("java.lang.ThreadGroup.parentOf")
				|| lowering.reaches("java.lang.ThreadGroup.isDaemon")
				|| lowering.reaches("java.lang.ThreadGroup.setDaemon")
				|| lowering.reaches("java.lang.ThreadGroup.uncaughtException")
				|| lowering.reaches("java.lang.ThreadGroup.toString")) {
			return true;
		}
		for (String member : GROUP_ASKING) {
			if (lowering.reaches(member)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a constructor of {@code Thread} taking a {@code ThreadGroup} is refused
	 * where the program uses no thread group: as before groups existed, its lowering
	 * stays a throw in a library's body, so a program naming no group carries neither the
	 * constructor nor the resumable bodies and nextThreadName's calls it would reach.
	 */
	static boolean groupConstructorRefused(JavaClass.Method method, JavaEmitter.Context lowering) {
		return method.owner.name.equals(THREAD) && method.name.equals("<init>") && !method.parameters.isEmpty()
				&& method.parameters.get(0) instanceof ClassType first
				&& first.declaration().name.equals("java.lang.ThreadGroup") && !groups(lowering);
	}

	private static final String ZONED = "java.time.ZonedDateTime";

	private static final String ZONE_RULES_PROVIDER = "java.time.zone.ZoneRulesProvider";

	/**
	 * What a member of the library's Java source with no parameter asks of the program it
	 * is lowered into, where it is such a question; {@code null} for any other member.
	 * The lowering answers it before it lowers what the answer decides, so the statement
	 * or the operand not taken is in no program: a program holding no region of the tz
	 * database has nothing of what a region needs, one making no date of a formatter's
	 * nothing of reading a date's fields, one reading no ISO formatter none of them.
	 */
	static @Nullable Boolean answered(String member, JavaEmitter.Context lowering) {
		if (FORMAT_CONVERSIONS.containsKey(member)) {
			return lowering.convertsIn(FORMAT_CONVERSIONS.get(member));
		}
		if (FORMAT_ARGUMENTS.containsKey(member)) {
			return lowering.makesUnder(FORMAT_ARGUMENTS.get(member));
		}
		if (member.equals(MILLIS)) {
			return lowering.formats(JavaEmitter.Formatted.MILLIS);
		}
		if (member.equals(GIVEN_CALENDARS)) {
			return lowering.formatsCalendars();
		}
		if (member.equals(HALVES)) {
			return lowering.halvesPairs();
		}
		if (member.equals(ASKED)) {
			return lowering.comparisonsTold();
		}
		if (RESTS.contains(member)) {
			return lowering.oneThread();
		}
		if (member.equals(THREAD_RESTS)) {
			return lowering.oneThread() && lowering.reaches(REST);
		}
		if (member.equals(RUN_OVERRIDDEN)) {
			return lowering.declaresBelow(THREAD, Set.of("run"));
		}
		if (member.equals(PUT_OVERRIDDEN)) {
			return lowering.givenOutside(PROPERTIES_CLASS, "put");
		}
		if (member.equals(SPLIT_OVERRIDDEN)) {
			return lowering.sourceGives("java.util.Collection", "spliterator");
		}
		if (member.equals(GROUPS)) {
			return groups(lowering);
		}
		if (COLLECTORS.contains(member)) {
			return collectors(lowering);
		}
		return switch (member) {
			case REGIONAL, STEP_REGIONAL, UTIL_REGIONAL -> lowering.holdsRegions();
			case FOREIGN -> lowering.foreignTemporals();
			case WANTED, ZONE_WANTED, LOCALE_WANTED -> lowering.wantedField();
			case LOCALES_FOREIGN -> foreignLocales(lowering);
			case ZONE_HOSTED -> lowering.hostNamesZone();
			case TO_HOST -> lowering.hostLogs();
			case TOLD_AT_ONCE -> lowering.threadsAtOnce();
			case MESSAGE_TYPED -> messageTyped(lowering);
			case MESSAGE_DATED -> messageDated(lowering);
			case MESSAGE_DATES -> messageDates(lowering);
			case MESSAGE_MOMENTS -> lowering.handsDates();
			case OFFSETS_SET -> offsetsSet(lowering);
			case DATE_REGIONS -> dateRegions(lowering);
			case FIELDS_PENDING -> fieldsPending(lowering);
			case ADJUSTERS -> lowering.makesOwn(ADJUSTER);
			default -> OTHERS.containsKey(member)
					? Boolean.valueOf(lowering.makesOther(OTHERS.get(member).get(0), OTHERS.get(member).get(1)))
					: CALENDARS.contains(member) ? Boolean.valueOf(lowering.asksCalendars())
							: PATTERN_LETTERS.containsKey(member)
									? Boolean.valueOf(lowering.namesLetter(PATTERN_LETTERS.get(member)))
									: DATE_LETTERS.containsKey(member)
											? Boolean.valueOf(DATE_LETTERS.get(member).answer(lowering))
											: MADE.containsKey(member)
													? Boolean.valueOf(lowering.makesClass(MADE.get(member)))
													: REACHES.containsKey(member)
															? Boolean.valueOf(lowering.reaches(REACHES.get(member)))
															: null;
		};
	}

	/** The answer to {@link #MESSAGE_TYPED}. */
	private static boolean messageTyped(Context lowering) {
		return lowering.messageComputed() || lowering.namesMessageType("number", "choice");
	}

	/** The answer to {@link #MESSAGE_DATED}. */
	private static boolean messageDated(Context lowering) {
		return lowering.namesMessageType("date", "time") || messagesComputeDates(lowering);
	}

	/** The answer to {@link #MESSAGE_DATES}. */
	private static boolean messageDates(Context lowering) {
		return messageDated(lowering) || MESSAGE_FORMATS_SET.stream().anyMatch(lowering::reaches)
				&& lowering.makesOther("java.text.SimpleDateFormat", "");
	}

	/**
	 * Whether a message's pattern computed where the program runs can name a date's
	 * style.
	 */
	private static boolean messagesComputeDates(Context lowering) {
		return lowering.messageComputed() && lowering.handsDates();
	}

	/** The answer to {@link #OFFSETS_SET}. */
	private static boolean offsetsSet(Context lowering) {
		return lowering.offsetsSet() || lowering.reaches(OFFSET_READ);
	}

	/** The answer to {@link #FIELDS_PENDING}. */
	private static boolean fieldsPending(Context lowering) {
		return FIELDS_SET.stream().anyMatch(lowering::reaches)
				|| lowering.makesOther("java.util.Calendar", "java.util.GregorianCalendar");
	}

	/** The intrinsic classes, as the class table asks for them. */
	static final JavaClasses.Library LIBRARY = new JavaClasses.Library() {
		@Override
		public @Nullable JavaClass create(String name, JavaClasses classes) {
			return JavaIntrinsics.create(name, classes);
		}

		@Override
		public List<String> implemented(String name) {
			return switch (name) {
				case STRING -> List.of(SERIALIZABLE, COMPARABLE, CHARS);
				// each Comparable to its own class
				case "java.lang.StringBuilder", STRING_BUFFER -> List.of(APPENDABLE, SERIALIZABLE, COMPARABLE, CHARS);
				case NUMBER -> List.of(SERIALIZABLE);
				// the numeric boxes are Serializable through Number
				case "java.lang.Boolean", "java.lang.Character" -> List.of(SERIALIZABLE, COMPARABLE);
				default -> BOXES.containsKey(name) ? List.of(COMPARABLE) : List.of();
			};
		}

		@Override
		public @Nullable JavaEmitter emitter(String member) {
			return NATIVES.get(member);
		}

		@Override
		public boolean answersNull(String member) {
			return NULLABLE_NATIVES.contains(member);
		}

		@Override
		public void meets(JavaClass intrinsic, JavaClass named, JavaClasses classes) {
			JavaIntrinsics.meets(intrinsic, named, classes);
		}
	};

	/**
	 * The classes of the library's Java source that the members of a name have in their
	 * types, in an intrinsic class: {@link #meets} adds those members once the class is
	 * in the table.
	 */
	static List<String> named(String intrinsic, String member) {
		boolean builder = intrinsic.equals("java.lang.StringBuilder") || intrinsic.equals(STRING_BUFFER);
		if (member.equals("TYPE") && PRIMITIVE_TYPES.containsKey(intrinsic)) {
			return List.of(CLASS_CLASS);
		}
		if (member.equals("subSequence") && (intrinsic.equals(STRING) || builder)) {
			return List.of(CHARS);
		}
		if ((member.equals("codePointAt") || member.equals("codePointCount"))
				&& intrinsic.equals("java.lang.Character")) {
			return List.of(CHARS);
		}
		if (intrinsic.equals(STRING) && (member.equals("getBytes") || member.equals("<init>"))) {
			return List.of(CHARSET);
		}
		if ((member.equals("chars") || member.equals("codePoints")) && (intrinsic.equals(STRING) || builder)) {
			return List.of(INT_STREAM);
		}
		if (intrinsic.equals(STRING) && member.equals("lines")) {
			return List.of(STREAM);
		}
		if (intrinsic.equals(STRING) && member.equals("CASE_INSENSITIVE_ORDER")) {
			return List.of(COMPARATOR);
		}
		if (intrinsic.equals(STRING) && member.equals("transform")) {
			return List.of(FUNCTION);
		}
		if (intrinsic.equals(SYSTEM) && member.equals("getProperties")) {
			return List.of(PROPERTIES_CLASS);
		}
		if (intrinsic.equals(SYSTEM) && member.equals("console")) {
			return List.of(CONSOLE);
		}
		boolean formats = member.equals("format") || member.equals("printf");
		if ((intrinsic.equals(STRING)
				&& (member.equals("format") || member.equals("toUpperCase") || member.equals("toLowerCase")))
				|| (intrinsic.equals(STANDARD_STREAM) && formats)) {
			return List.of(LOCALE);
		}
		return List.of();
	}

	/**
	 * Adds to an intrinsic class the members whose types name a class of the library's
	 * Java source, once a program names that class: named from the start, every program
	 * would hold the class.
	 */
	private static void meets(JavaClass intrinsic, JavaClass named, JavaClasses classes) {
		boolean text = intrinsic.name.equals(STRING);
		boolean builder = intrinsic.name.equals("java.lang.StringBuilder") || intrinsic.name.equals(STRING_BUFFER);
		String primitive = PRIMITIVE_TYPES.get(intrinsic.name);
		if (named.name.equals(CLASS_CLASS) && primitive != null) {
			// a box's TYPE: the class object of its primitive type, which a static method
			// answers
			JavaClass.Field type = new JavaClass.Field(intrinsic, "TYPE",
					new ClassType(named, List.of(new ClassType(intrinsic, List.of()))), true, true, null, null);
			type.accessor = new JavaClass.Accessor("rontolisp.internal.Primitives", primitive);
			intrinsic.fields.add(type);
		}
		if (named.name.equals(CHARS) && (text || builder)) {
			JavaEmitter emitter = runtime(text ? "substring" : "sb-substring");
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "subSequence", List.of(Primitive.INT, Primitive.INT),
					new ClassType(named, List.of()), false, false, null,
					intrinsic.name.equals(STRING_BUFFER) ? guarded(emitter) : emitter, false));
		}
		if (named.name.equals(CHARS) && intrinsic.name.equals("java.lang.Character")) {
			// the members of a sequence of characters: a code point and a count of them
			ClassType characters = new ClassType(named, List.of());
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "codePointAt", List.of(characters, Primitive.INT),
					Primitive.INT, true, false, null, support("sequenceCodePointAt"), false));
			intrinsic.methods.add(
					new JavaClass.Method(intrinsic, "codePointCount", List.of(characters, Primitive.INT, Primitive.INT),
							Primitive.INT, true, false, null, support("sequenceCodePointCount"), false));
		}
		if (named.name.equals(APPENDABLE) && builder) {
			// the three members as the interface spells them, which a call through it
			// looks for by signature
			ClassType self = new ClassType(intrinsic, List.of());
			ClassType characters = classes.libraryType(CHARS);
			boolean held = intrinsic.name.equals(STRING_BUFFER);
			JavaEmitter whole = (lowering, call) -> runtimeCall("sb-append", call.self(), text(lowering, call, 0));
			JavaEmitter one = (lowering, call) -> runtimeCall("sb-append-char", call.self(), call.argument(0));
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "append", List.of(characters), self, false, false,
					null, held ? guarded(whole) : whole, false));
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "append", List.of(Primitive.CHAR), self, false, false,
					null, held ? guarded(one) : one, false));
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "append",
					List.of(characters, Primitive.INT, Primitive.INT), self, false, false, null,
					held ? guarded(JavaIntrinsics::appendRange) : JavaIntrinsics::appendRange, false));
		}
		if (named.name.equals(PROPERTIES_CLASS) && intrinsic.name.equals(SYSTEM)) {
			// the keys getProperty answers, in one Properties
			intrinsic.methods
				.add(new JavaClass.Method(intrinsic, "getProperties", List.of(), new ClassType(named, List.of()), true,
						false, null, library(SYSTEM_PROPERTIES, "properties"), false));
		}
		if (named.name.equals(CONSOLE) && intrinsic.name.equals(SYSTEM)) {
			// no target has a console, as a JDK has none where its input is no terminal
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "console", List.of(), new ClassType(named, List.of()),
					true, false, null, (lowering, call) -> JavaForms.NIL, false));
		}
		if (named.name.equals(CHARSET) && text) {
			ClassType charset = new ClassType(named, List.of());
			ArrayType bytes = new ArrayType(Primitive.BYTE);
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "getBytes", List.of(charset), bytes, false, false,
					null, support("encode"), false));
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "<init>", List.of(bytes, charset), Primitive.VOID,
					false, false, null, support("decode"), false));
			intrinsic.methods
				.add(new JavaClass.Method(intrinsic, "<init>", List.of(bytes, Primitive.INT, Primitive.INT, charset),
						Primitive.VOID, false, false, null, support("decode"), false));
		}
		if (named.name.equals(LOCALE) && (text || intrinsic.name.equals(STANDARD_STREAM))) {
			// the five locales every program may have write a number and a letter's case
			// as no locale does: the argument is evaluated and dropped. A program that
			// can make another hands its locale to the library, which refuses what it
			// would need the locale's own data for
			ClassType locale = new ClassType(named, List.of());
			ClassType string = classes.libraryType(STRING);
			List<JavaType> formatted = List.of(locale, string, new ArrayType(classes.libraryType(OBJECT)));
			if (text) {
				JavaClass.Method format = new JavaClass.Method(intrinsic, "format", formatted, string, true, false,
						null, (lowering, call) -> {
							Typed given = call.arguments().get(0);
							Typed control = call.arguments().get(1);
							Typed arguments = call.arguments().get(2);
							JavaFormatPieces pieces = pieces(lowering, control, arguments, given, false, call.pos());
							return pieces != null ? after(given.form(), pieces.text())
									: formatted(lowering, control, arguments, given);
						}, false);
				format.varargs = true;
				intrinsic.methods.add(format);
				for (String cased : List.of("toUpperCase", "toLowerCase")) {
					String piece = cased.equals("toUpperCase") ? "%string-upcase-piece" : "%string-downcase-piece";
					String member = cased.equals("toUpperCase") ? "upper" : "lower";
					intrinsic.methods
						.add(new JavaClass.Method(intrinsic, cased, List.of(locale), string, false, false, null,
								(lowering, call) -> foreignLocales(lowering)
										? lowering.library(LOCALES, member, List.of(call.self(), call.argument(0)))
										: after(call.argument(0), call(piece, call.self())),
								false));
				}
			}
			else {
				for (String name : List.of("printf", "format")) {
					JavaClass.Method print = new JavaClass.Method(intrinsic, name, formatted, Primitive.VOID, false,
							false, null, (lowering, call) -> {
								Invocation rest = new Invocation(call.receiver(),
										call.arguments().subList(1, call.arguments().size()), call.discard(),
										call.pos());
								return printf(lowering, rest, call.arguments().get(0));
							}, false);
					print.varargs = true;
					intrinsic.methods.add(print);
				}
			}
		}
		if (named.name.equals(INT_STREAM) && (text || builder)) {
			// the UTF-16 units toCharArray answers, and the code points that are a
			// string's elements
			for (String name : List.of("chars", "codePoints")) {
				JavaEmitter stream = (lowering, call) -> lowering.library(FLOWS, name,
						List.of(text ? call.self() : runtimeCall("sb-string", call.self())));
				intrinsic.methods.add(new JavaClass.Method(intrinsic, name, List.of(), new ClassType(named, List.of()),
						false, false, null, intrinsic.name.equals(STRING_BUFFER) ? guarded(stream) : stream, false));
			}
		}
		if (named.name.equals(STREAM) && text) {
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "lines", List.of(),
					new ClassType(named, List.of(new ClassType(intrinsic, List.of()))), false, false, null,
					(lowering, call) -> lowering.library(FLOWS, "lines", List.of(call.self())), false));
		}
		if (named.name.equals(COMPARATOR) && text) {
			JavaClass.Field order = new JavaClass.Field(intrinsic, "CASE_INSENSITIVE_ORDER",
					new ClassType(named, List.of(new ClassType(intrinsic, List.of()))), true, true, null, null);
			order.accessor = new JavaClass.Accessor("rontolisp.internal.CaseInsensitive", "order");
			intrinsic.fields.add(order);
		}
		if (named.name.equals(FUNCTION) && text) {
			TypeParameter made = new TypeParameter("R", true, false);
			JavaClass.Method transform = new JavaClass.Method(intrinsic, "transform",
					List.of(new ClassType(named,
							List.of(new Wildcard(null, new ClassType(intrinsic, List.of())),
									new Wildcard(new Variable(made), null)))),
					new Variable(made), false, false, null,
					(lowering, call) -> lowering.library(SUPPORT, "transform", List.of(call.self(), call.argument(0))),
					false);
			transform.typeParameters = List.of(made);
			intrinsic.methods.add(transform);
		}
		if (named.name.equals("java.lang.Iterable") && text) {
			intrinsic.methods.add(new JavaClass.Method(intrinsic, "join",
					List.of(classes.libraryType(OBJECT), new ClassType(named, List.of())),
					new ClassType(intrinsic, List.of()), true, false, null, (lowering, call) -> lowering
						.library(SUPPORT, "join", List.of(presentText(lowering, call, 0, false), call.argument(1))),
					false));
		}
	}

	// ---- emitters

	/**
	 * {@code append} of a range: of an array of characters by offset and count, of
	 * anything else -- a text, {@code null} read as its four letters -- by start and end.
	 */
	private static LispVal appendRange(Context lowering, Invocation call) {
		boolean array = call.arguments().get(0).type().equals(new ArrayType(Primitive.CHAR));
		return lowering.library(SUPPORT, array ? "appendChars" : "appendRange",
				List.of(call.self(), array ? call.argument(0) : lowering.stringOf(call.arguments().get(0), call.pos()),
						call.argument(1), call.argument(2)));
	}

	/** A form whose value is another's, evaluated after one that is only evaluated. */
	private static LispVal after(LispVal dropped, LispVal form) {
		return JavaForms.isSimple(dropped) ? form : call("progn", dropped, form);
	}

	/**
	 * {@code Integer.getInteger} and {@code Long.getLong}: a system property's number,
	 * else the default given. None a target has is a number (Support.property), so a name
	 * written as a constant is answered here.
	 * @param boxing the mark a primitive default is boxed with, or {@code null}
	 */
	private static JavaEmitter property(String function, @Nullable LispVal boxing) {
		return (lowering, call) -> {
			LispVal otherwise = call.arguments().size() < 2 ? JavaForms.NIL
					: boxing == null ? call.argument(1) : call("cons", call.argument(1), boxing);
			return call.arguments().get(0).constant() instanceof String key && !lowering.propertySet(key) ? otherwise
					: lowering.library(lowering.propertySet(null) ? SYSTEM_PROPERTIES : SUPPORT, function,
							List.of(call.argument(0), otherwise));
		};
	}

	/** A member that is a call of a run-time function: its receiver, its arguments. */
	private static JavaEmitter runtime(String name) {
		return (lowering, call) -> JavaForms.form(JavaForms.runtime(name), operands(call));
	}

	/**
	 * A request handed to fetch: the future in a vector, or the text of what fetch
	 * refused at the call. Where the reply is waited for on the stack the request starts
	 * on the waitable-set the waits there wait on (java.lisp's
	 * {@code %java-in-wait-set}).
	 */
	private static LispVal fetched(JavaEmitter.Context lowering, LispVal url, LispVal options) {
		LispSymbol condition = lowering.temporary();
		LispVal fetch = list(new LispSymbol("RONTOLISP:FETCH"), url, options);
		if (lowering.repliesOnTheStack()) {
			fetch = runtimeCall("in-wait-set", list(cl("lambda"), JavaForms.NIL, fetch));
		}
		return list(cl("handler-case"), runtimeCall("http-exchange", fetch),
				list(cl("error"), list(condition), call("princ-to-string", condition)));
	}

	/**
	 * A member that is a call of the run time which asks the program's host for more than
	 * its answer at once: where a thread waits on its own stack, what the call starts
	 * joins the waitable-set the waits there wait on (java.lisp's
	 * {@code %java-in-wait-set}). The call alone is made in that set: where an operand is
	 * computed, the operands are the program's to evaluate, in their order, before it.
	 */
	private static JavaEmitter hosted(String name) {
		return (lowering, call) -> {
			List<LispVal> operands = operands(call);
			if (!lowering.repliesOnTheStack()) {
				return JavaForms.form(JavaForms.runtime(name), operands);
			}
			List<LispVal> held = new ArrayList<>();
			if (operands.stream().anyMatch(LispCons.class::isInstance)) {
				for (int i = 0; i < operands.size(); i++) {
					LispVal operand = operands.get(i);
					if (operand instanceof LispCons || operand instanceof LispSymbol) {
						LispSymbol value = lowering.temporary();
						held.add(list(value, operand));
						operands.set(i, value);
					}
				}
			}
			LispVal asked = runtimeCall("in-wait-set",
					list(cl("lambda"), JavaForms.NIL, JavaForms.form(JavaForms.runtime(name), operands)));
			return held.isEmpty() ? asked : list(cl("let"), list(held), asked);
		};
	}

	/** A member that is a call of a host operator: its receiver, its arguments. */
	private static JavaEmitter host(String name) {
		return (lowering, call) -> JavaForms.form(cl(name), operands(call));
	}

	/** A member that is a static method of another class of the library's Java source. */
	private static JavaEmitter library(String className, String name) {
		return (lowering, call) -> lowering.library(className, name, operands(call));
	}

	/** A member written in Java, in the library's own source. */
	private static JavaEmitter support(String name) {
		return (lowering, call) -> lowering.library(SUPPORT, name, operands(call));
	}

	/**
	 * A member that is a function of the regular-expression engine every front end shares
	 * ({@code eval/regex.lisp}): its arguments.
	 */
	private static JavaEmitter engine(String name) {
		return (lowering, call) -> JavaForms.form(engineFunction(name), operands(call));
	}

	/**
	 * A member that is a function of {@code java.net.URI}'s rules as the front ends share
	 * them ({@code eval/uri.lisp}): its arguments.
	 */
	private static JavaEmitter shared(String name) {
		return (lowering, call) -> JavaForms.form(sharedFunction(name), operands(call));
	}

	private static LispSymbol sharedFunction(String name) {
		return new LispSymbol("RONTOLISP::%URI-" + name.toUpperCase(java.util.Locale.ROOT));
	}

	private static LispSymbol engineFunction(String name) {
		return new LispSymbol("RONTOLISP::%REGEX-" + name.toUpperCase(java.util.Locale.ROOT));
	}

	/**
	 * The engine's providers a pattern is compiled with, as three forms: of the Unicode
	 * properties, of the word characters past ASCII and of the grapheme clusters. The
	 * engine reaches its tables only through them, so a program carries a table only
	 * where a pattern may name what reads it: a pattern written as a constant is read for
	 * a backslash before {@code p}, {@code P}, {@code b}, {@code B} or {@code X} and for
	 * the {@code U} flag (too wide a yes costs the tables, never an answer), any other
	 * one may name anything.
	 * @param regex the pattern
	 * @param flags the flags it is compiled under, or {@code null} for none
	 * @return the three forms, {@code nil} for a provider the pattern cannot need
	 */
	private static List<LispVal> regexProviders(Typed regex, @Nullable Typed flags) {
		boolean unicode = true;
		boolean category = true;
		boolean grapheme = true;
		if (regex.constant() instanceof String text) {
			boolean anyFlags = flags != null && !(flags.constant() instanceof Number);
			int known = flags != null && flags.constant() instanceof Number number ? number.intValue() : 0;
			unicode = anyFlags || (known & 256) != 0 || text.contains("\\p") || text.contains("\\P")
					|| text.contains("(?") && text.indexOf('U') >= 0;
			category = unicode || text.contains("\\b") || text.contains("\\B");
			grapheme = text.contains("\\X") || text.contains("\\b") && text.contains("{g");
		}
		return List.of(unicode ? list(engineFunction("unicode-provider")) : JavaForms.NIL,
				category ? list(engineFunction("category-provider")) : JavaForms.NIL,
				grapheme ? list(engineFunction("grapheme-provider")) : JavaForms.NIL);
	}

	/** A call of one of {@code Pattern}'s entries: the arguments, then the providers. */
	private static LispVal pattern(Context lowering, String entry, List<LispVal> arguments, Typed regex,
			@Nullable Typed flags) {
		List<LispVal> all = new ArrayList<>(arguments);
		all.addAll(regexProviders(regex, flags));
		return lowering.library(PATTERN, entry, all);
	}

	/**
	 * A member of {@code Scanner} taking a pattern's text: the static member of
	 * {@code bridge} with the scanner, the text where {@code text} says, the pattern
	 * compiled here with the providers the text may need, and the arguments after the
	 * text. The scanner and the text are taken once, in that order.
	 */
	private static JavaEmitter scanning(String bridge, boolean text) {
		return (lowering, call) -> {
			LispSymbol scanner = lowering.temporary();
			LispSymbol regex = lowering.temporary();
			Typed written = call.arguments().get(0);
			List<LispVal> arguments = new ArrayList<>();
			arguments.add(scanner);
			if (text) {
				arguments.add(regex);
			}
			arguments.add(pattern(lowering, "make", List.of(regex, integer(0)), written, null));
			for (int i = 1; i < call.arguments().size(); i++) {
				arguments.add(call.argument(i));
			}
			return JavaForms.let(scanner, call.self(), List
				.of(JavaForms.let(regex, written.form(), List.of(lowering.library(SCANNER, bridge, arguments)))));
		};
	}

	/**
	 * The text a pattern written as a constant matches when it has no operator -- its
	 * characters, each but an operator as it is and a backslash ahead of an ASCII
	 * character that is no letter or digit, which stands for that character -- which
	 * {@code String.split} cuts by without the engine ({@code "\\."}, {@code "\\|"});
	 * {@code null} for any other pattern.
	 */
	private static @Nullable String plainText(Typed regex) {
		if (!(regex.constant() instanceof String text) || text.isEmpty()) {
			return null;
		}
		StringBuilder plain = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '\\' && i + 1 < text.length() && text.charAt(i + 1) < 128
					&& !Character.isLetterOrDigit(text.charAt(i + 1))) {
				plain.append(text.charAt(++i));
			}
			else if ("\\.[]{}()*+?^$|".indexOf(c) >= 0) {
				return null;
			}
			else {
				plain.append(c);
			}
		}
		return plain.toString();
	}

	private static LispVal split(Context lowering, Invocation call, LispVal limit) {
		Typed regex = call.arguments().get(0);
		String plain = plainText(regex);
		return plain != null ? runtimeCall("split-text", call.self(), JavaForms.string(plain), limit)
				: pattern(lowering, "splitText", List.of(call.self(), regex.form(), limit), regex, null);
	}

	/** A member that is one of fdlibm's functions over doubles. */
	private static JavaEmitter strict(String name) {
		return (lowering, call) -> JavaForms.form(cl("%strict-math"),
				prepend(new LispSymbol(":" + name.toUpperCase(java.util.Locale.ROOT)), operands(call)));
	}

	/**
	 * Whether a form reads a static field: its variable, after the initialization of its
	 * class where that is another's.
	 */
	private static boolean reads(LispVal form, String field) {
		LispVal value = form;
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && head.name().equals("PROGN")) {
			List<LispVal> body = cons.toList();
			value = body.get(body.size() - 1);
		}
		return value instanceof LispSymbol symbol && symbol.name().equals(field);
	}

	private static final String FORMS = "java.time.format.Texts.Forms";

	/** The constants of {@code FormatStyle} in their order. */
	private static final List<String> FORMAT_STYLES = List.of("FULL", "LONG", "MEDIUM", "SHORT");

	/**
	 * Notes the letters of the patterns a localized form's styles have in the library's
	 * kinds of locale ({@code Texts.Forms.STYLES}: eight a kind, the dates' before the
	 * times').
	 */
	private static void namesStyles(JavaEmitter.Context lowering, LispVal date, LispVal time) {
		String[] pieces = lowering.libraryText(FORMS, "STYLES").split("\\|");
		StringBuilder named = new StringBuilder();
		for (int first = 0; first < pieces.length; first += 8) {
			styled(named, pieces, first, date);
			styled(named, pieces, first + 4, time);
		}
		lowering.namesPattern(named.toString());
	}

	/**
	 * The patterns of a kind of locale for the style a form gives, from the first of its
	 * four: a read of a constant its own, a null none, any other form every style's.
	 */
	private static void styled(StringBuilder named, String[] pieces, int first, LispVal form) {
		if (form.equals(JavaForms.NIL)) {
			return;
		}
		int read = -1;
		for (int style = 0; style < FORMAT_STYLES.size(); style++) {
			if (reads(form, "java.time.format.FormatStyle." + FORMAT_STYLES.get(style))) {
				read = style;
			}
		}
		for (int style = 0; style < FORMAT_STYLES.size(); style++) {
			if (read < 0 || read == style) {
				named.append(pieces[first + style]).append('|');
			}
		}
	}

	/** A formatter's pattern names its letters. */
	private static final JavaEmitter.Naming PATTERN_NAMING = (lowering, text) -> lowering.namesPattern(text);

	/** A requested template names the letters its patterns can hold. */
	private static final JavaEmitter.Naming TEMPLATE_NAMING = (lowering, text) -> lowering
		.namesPattern(templatePatterns(lowering, text));

	/** A zone's id names its region. */
	private static final JavaEmitter.Naming ZONE_NAMING = (lowering, text) -> lowering.namesZone(text);

	/** A TimeZone's id names its region, a three-letter one the region it stands for. */
	private static final JavaEmitter.Naming TIME_ZONE_NAMING = (lowering, text) -> lowering
		.namesZone(text == null ? null : JavaZones.shipped().shortIds().getOrDefault(text, text));

	/** The sets of skeletons of the library's locales ({@code Texts.Forms}). */
	private static final List<String> SKELETON_SETS = List.of("ROOT_SKELETONS", "ENGLISH_SKELETONS",
			"BRITISH_SKELETONS", "CANADIAN_SKELETONS", "INTERNATIONAL_SKELETONS");

	/**
	 * The patterns a requested template can find in the library's locales, each ended by
	 * '|': of every skeleton whose letters can be the template's or its date's or time's
	 * ({@link #within}); every skeleton's for a template computed where the program runs.
	 * The skeleton nearest the template by the widths of its month and day of the week is
	 * not looked for: a template of a month as a number names words too, which a skeleton
	 * of its letters with the month in words holds.
	 */
	private static String templatePatterns(JavaEmitter.Context lowering, @Nullable String template) {
		StringBuilder patterns = new StringBuilder();
		for (String set : SKELETON_SETS) {
			for (String skeleton : lowering.libraryText(FORMS, set).split("\\|")) {
				int is = skeleton.indexOf('=');
				if (template == null || within(skeleton.substring(0, is), template)) {
					patterns.append(skeleton, is + 1, skeleton.length()).append('|');
				}
			}
		}
		return patterns.toString();
	}

	/**
	 * Whether a skeleton's letters can be those of a template or of a run of it: each at
	 * most as many as the template has, a run of M or of E of any width where it has one,
	 * an hour of either kind where it has j or C, which stand for the locale's.
	 */
	private static boolean within(String skeleton, String template) {
		int[] has = new int[128];
		for (int i = 0; i < template.length(); i++) {
			char c = template.charAt(i);
			if (c < has.length) {
				has[c]++;
			}
		}
		int hours = has['j'] + has['C'];
		has['h'] += hours;
		has['H'] += hours;
		int[] wants = new int[128];
		for (int i = 0; i < skeleton.length(); i++) {
			wants[skeleton.charAt(i)]++;
		}
		for (int c = 0; c < wants.length; c++) {
			if (wants[c] > 0 && (c == 'M' || c == 'E' ? has[c] == 0 : wants[c] > has[c])) {
				return false;
			}
		}
		return true;
	}

	private static List<LispVal> operands(Invocation call) {
		List<LispVal> operands = new ArrayList<>();
		if (call.receiver() != null) {
			operands.add(call.self());
		}
		for (Typed argument : call.arguments()) {
			operands.add(argument.form());
		}
		return operands;
	}

	private static List<LispVal> prepend(LispVal first, List<LispVal> rest) {
		List<LispVal> all = new ArrayList<>();
		all.add(first);
		all.addAll(rest);
		return all;
	}

	/**
	 * A member of a class every member of which holds its receiver's monitor
	 * ({@code StringBuffer}): the same form, held in a program that can tell.
	 */
	private static JavaEmitter guarded(JavaEmitter emitter) {
		return (lowering, call) -> lowering.holding(call, emitter);
	}

	private static final class Builder {

		private final JavaClass made;

		/** Whether every instance member holds its receiver's monitor. */
		private final boolean guarded;

		Builder(String name, boolean isAbstract, JavaClasses classes) {
			this.made = new JavaClass(name, false, isAbstract, true, null, null);
			// every such class of the JDK but Object and Number is final
			this.made.isFinal = !isAbstract && !name.equals(OBJECT);
			this.guarded = name.equals(STRING_BUFFER);
			classes.register(this.made);
		}

		Builder method(String name, JavaType returnType, JavaEmitter emitter, JavaType... parameters) {
			this.made.methods.add(new JavaClass.Method(this.made, name, Arrays.asList(parameters), returnType, false,
					false, null, guarded(name, emitter), false));
			return this;
		}

		/**
		 * A member a class of Java source under this one has to declare: abstract, and
		 * the form given answers for the values that are Lisp values.
		 */
		Builder required(String name, JavaType returnType, JavaEmitter emitter) {
			this.made.methods
				.add(new JavaClass.Method(this.made, name, List.of(), returnType, false, true, null, emitter, false));
			return this;
		}

		private JavaEmitter guarded(String name, JavaEmitter emitter) {
			return this.guarded && !name.equals("<init>") ? JavaIntrinsics.guarded(emitter) : emitter;
		}

		Builder statik(String name, JavaType returnType, JavaEmitter emitter, JavaType... parameters) {
			this.made.methods.add(new JavaClass.Method(this.made, name, Arrays.asList(parameters), returnType, true,
					false, null, emitter, false));
			return this;
		}

		/** A member of one argument of any type, which it takes as it is typed. */
		Builder any(String name, boolean isStatic, JavaType returnType, JavaType parameter, JavaEmitter emitter) {
			this.made.methods.add(new JavaClass.Method(this.made, name, List.of(parameter), returnType, isStatic, false,
					null, isStatic ? emitter : guarded(name, emitter), true));
			return this;
		}

		/** The member added last may answer {@code null} where it answers a text. */
		Builder nullable() {
			this.made.methods.get(this.made.methods.size() - 1).answersNull = true;
			return this;
		}

		/**
		 * The member added last throws checked exceptions, named here: the classes are
		 * read where a call of it is lowered.
		 */
		Builder throwing(String... exceptions) {
			this.made.methods.get(this.made.methods.size() - 1).raises = List.of(exceptions);
			return this;
		}

		/** The member added last is {@code final}. */
		Builder finalMember() {
			this.made.methods.get(this.made.methods.size() - 1).isFinal = true;
			return this;
		}

		/** The member added last is {@code protected}. */
		Builder protectedMember() {
			this.made.methods.get(this.made.methods.size() - 1).isProtected = true;
			return this;
		}

		/** The member added last takes the arguments past its others as an array. */
		Builder varargs() {
			this.made.methods.get(this.made.methods.size() - 1).varargs = true;
			return this;
		}

		Builder constructor(JavaEmitter emitter, JavaType... parameters) {
			return method("<init>", Primitive.VOID, emitter, parameters);
		}

		/**
		 * A field holding an object of the library's Java source, which the static method
		 * named as the field answers, and what it is as the receiver of a member that
		 * needs no object.
		 */
		Builder standard(String name, JavaType type, String source, @Nullable Typed direct) {
			return standard(name, type, new JavaClass.Accessor(source, name), direct);
		}

		Builder standard(String name, JavaType type, JavaClass.Accessor accessor, @Nullable Typed direct) {
			JavaClass.Field field = new JavaClass.Field(this.made, name, type, true, true, null, null);
			field.accessor = accessor;
			field.direct = direct;
			this.made.fields.add(field);
			return this;
		}

		Builder field(String name, JavaType type, LispVal form) {
			this.made.fields.add(new JavaClass.Field(this.made, name, type, true, true, null, form));
			return this;
		}

	}

	/**
	 * Makes the intrinsic class of a qualified name and adds it to the table.
	 * @param name the qualified name
	 * @param classes the table
	 * @return the class, or {@code null} when the name is no intrinsic class's
	 */
	private static @Nullable JavaClass create(String name, JavaClasses classes) {
		switch (name) {
			case OBJECT: {
				Builder builder = new Builder(name, false, classes);
				ClassType object = new ClassType(builder.made, List.of());
				// an Object that is no other class's is a vector nothing else makes
				builder
					.constructor((lowering, call) -> list(cl("make-array"), integer(0), new LispSymbol(":FILL-POINTER"),
							integer(0)))
					.method("toString", classes.libraryType(STRING),
							(lowering, call) -> lowering.objectMethod("toString()",
									java.util.Objects.requireNonNull(call.receiver()), call))
					.nullable()
					.method("equals", Primitive.BOOLEAN,
							(lowering, call) -> lowering.objectMethod("equals(Object)",
									java.util.Objects.requireNonNull(call.receiver()), call),
							object)
					.method("hashCode", Primitive.INT,
							(lowering, call) -> lowering.objectMethod("hashCode()",
									java.util.Objects.requireNonNull(call.receiver()), call))
					// the monitor members are Java over the run time's: Thread.java
					// throws
					// their exceptions
					.method("wait", Primitive.VOID,
							(lowering, call) -> lowering.owning(call,
									lowering.library(THREAD, "await", List.of(call.self(), integer(0)))))
					.throwing(INTERRUPTED)
					.finalMember()
					.method("wait", Primitive.VOID,
							(lowering, call) -> lowering.owning(call,
									lowering.library(THREAD, "await", List.of(call.self(), call.argument(0)))),
							Primitive.LONG)
					.throwing(INTERRUPTED)
					.finalMember()
					.method("notify", Primitive.VOID,
							(lowering, call) -> lowering.owning(call,
									lowering.library(THREAD, "signal", List.of(call.self(), JavaForms.NIL))))
					.finalMember()
					.method("notifyAll", Primitive.VOID,
							(lowering, call) -> lowering.owning(call,
									lowering.library(THREAD, "signal", List.of(call.self(), JavaForms.T))))
					.finalMember()
					// the two a class under it may override: a call reaching neither
					// override runs these
					.method("clone", object,
							(lowering, call) -> lowering.objectClone(java.util.Objects.requireNonNull(call.receiver())))
					.throwing("java.lang.CloneNotSupportedException")
					.protectedMember()
					.method("finalize", Primitive.VOID,
							(lowering, call) -> list(cl("progn"), call.self(), JavaForms.NIL))
					.throwing("java.lang.Throwable")
					.protectedMember();
				return builder.made;
			}
			case STRING:
				return string(new Builder(name, false, classes), classes);
			case "java.lang.StringBuilder":
			case STRING_BUFFER:
				return stringBuilder(new Builder(name, false, classes), classes);
			case "java.lang.Math":
			case "java.lang.StrictMath":
				return math(new Builder(name, false, classes));
			case NUMBER:
				// the four a class under it has to declare are the boxes' here; the two
				// it has a body for narrow what the receiver's class answers as an int
				return new Builder(name, true, classes).required("intValue", Primitive.INT, runtime("number-int"))
					.required("longValue", Primitive.LONG, runtime("number-long"))
					.required("floatValue", Primitive.FLOAT,
							(lowering, call) -> call("%single-float", runtimeCall("number-double", call.self())))
					.required("doubleValue", Primitive.DOUBLE, runtime("number-double"))
					.method("byteValue", Primitive.BYTE,
							(lowering, call) -> JavaForms.signed(lowering.member(NUMBER, "intValue()", call.receiver()),
									8))
					.method("shortValue", Primitive.SHORT, (lowering, call) -> JavaForms
						.signed(lowering.member(NUMBER, "intValue()", call.receiver()), 16)).made;
			case "java.lang.Integer":
				return constructed(integerClass(new Builder(name, false, classes), classes), Primitive.INT, classes);
			case "java.lang.Long":
				return constructed(longClass(new Builder(name, false, classes), classes), Primitive.LONG, classes);
			case "java.lang.Double":
				return constructed(doubleClass(new Builder(name, false, classes), classes), Primitive.DOUBLE, classes);
			case "java.lang.Float":
				return constructed(floatClass(new Builder(name, false, classes), classes), Primitive.FLOAT, classes);
			case "java.lang.Byte":
				return constructed(smallClass(new Builder(name, false, classes), classes, Primitive.BYTE),
						Primitive.BYTE, classes);
			case "java.lang.Short":
				return constructed(smallClass(new Builder(name, false, classes), classes, Primitive.SHORT),
						Primitive.SHORT, classes);
			case "java.lang.Boolean":
				return constructed(booleanClass(new Builder(name, false, classes), classes), Primitive.BOOLEAN,
						classes);
			case "java.lang.Character":
				return constructed(character(new Builder(name, false, classes), classes), Primitive.CHAR, classes);
			case "java.lang.System": {
				ClassType object = classes.libraryType(OBJECT);
				Builder system = new Builder(name, false, classes);
				ClassType stream = classes.libraryType("java.io.PrintStream");
				ClassType direct = classes.libraryType(STANDARD_STREAM);
				ClassType input = classes.libraryType("java.io.InputStream");
				system.standard("out", stream, STANDARD_OUTPUT, new Typed(OUT, direct))
					.standard("err", stream, STANDARD_OUTPUT, new Typed(cl("*error-output*"), direct))
					.standard("in", input, STANDARD_INPUT, null);
				return system
					.statik("setOut", Primitive.VOID,
							(lowering, call) -> lowering.library(STANDARD_OUTPUT, "replace",
									List.of(JavaForms.NIL, call.argument(0))),
							stream)
					.statik("setErr", Primitive.VOID,
							(lowering, call) -> lowering.library(STANDARD_OUTPUT, "replace",
									List.of(JavaForms.T, call.argument(0))),
							stream)
					.statik("setIn", Primitive.VOID, library(STANDARD_INPUT, "replace"), input)
					.statik("currentTimeMillis", Primitive.LONG,
							(lowering, call) -> call("values",
									call("floor", call("%unix-nano-time"), integer(1000000))))
					.statik("nanoTime", Primitive.LONG, host("%nano-time"))
					.statik("exit", Primitive.VOID,
							(lowering, call) -> ends(lowering)
									? lowering.library(SHUTDOWN, "exit", List.of(call.argument(0)))
									: JavaForms.form(JavaForms.runtime("exit"), operands(call)),
							Primitive.INT)
					.statik("arraycopy", Primitive.VOID, (lowering, call) -> runtimeCall("arraycopy", call.argument(0),
							call.argument(1), call.argument(2), call.argument(3), call.argument(4),
							arrayKind(call.arguments().get(0).type()), arrayKind(call.arguments().get(2).type())),
							object, Primitive.INT, object, Primitive.INT, Primitive.INT)
					.statik("identityHashCode", Primitive.INT, runtime("identity-hash-code"), object)
					.statik("getProperty", classes.libraryType(STRING), (lowering, call) -> {
						if (WORKING_DIRECTORY.equals(call.arguments().get(0).constant())) {
							return JavaForms.form(JavaForms.runtime("file-working-directory"), List.of());
						}
						if (IMAGE_CODE.equals(call.arguments().get(0).constant())) {
							return lowering.setsImageCode() ? lowering.library(NATIVE_IMAGE_PROPERTY, "get", List.of())
									: JavaForms.string(IMAGE_CODE_RUNTIME);
						}
						return lowering.propertySet(null) ? lowering.library(SYSTEM_PROPERTIES, "get", operands(call))
								: lowering.library(SUPPORT, "property", operands(call));
					}, classes.libraryType(STRING))
					.nullable()
					// a property a program sets is read back by every key no target
					// answers
					// itself: the first set or clear has the reads lowered again
					.statik("setProperty", classes.libraryType(STRING), (lowering, call) -> {
						Object key = call.arguments().get(0).constant();
						lowering.setsProperty(key instanceof String text ? text : null);
						return IMAGE_CODE.equals(key)
								? lowering.library(NATIVE_IMAGE_PROPERTY, "set", List.of(call.argument(1)))
								: lowering.library(SYSTEM_PROPERTIES, "set", operands(call));
					}, classes.libraryType(STRING), classes.libraryType(STRING))
					.nullable()
					.statik("clearProperty", classes.libraryType(STRING), (lowering, call) -> {
						Object key = call.arguments().get(0).constant();
						lowering.setsProperty(key instanceof String text ? text : null);
						return IMAGE_CODE.equals(key) ? lowering.library(NATIVE_IMAGE_PROPERTY, "clear", operands(call))
								: lowering.library(SYSTEM_PROPERTIES, "clear", operands(call));
					}, classes.libraryType(STRING))
					.nullable()
					// the host's variable, null where it has none: the function every
					// front end reads the environment through
					.statik("getenv", classes.libraryType(STRING), host("%host-getenv"), classes.libraryType(STRING))
					.nullable()
					// and every variable, over the same host's listing
					.statik("getenv",
							new ClassType(classes.library("java.util.Map"),
									List.of(classes.libraryType(STRING), classes.libraryType(STRING))),
							library("rontolisp.internal.Environment", "variables"))
					.statik("getProperty", classes.libraryType(STRING), (lowering, call) -> {
						if (WORKING_DIRECTORY.equals(call.arguments().get(0).constant())) {
							return lowering.library(DISK, "workingDirectoryOr", List.of(call.argument(1)));
						}
						if (IMAGE_CODE.equals(call.arguments().get(0).constant())) {
							return lowering.setsImageCode()
									? lowering.library(NATIVE_IMAGE_PROPERTY, "getOr", operands(call))
									: call("progn", call.argument(1), JavaForms.string(IMAGE_CODE_RUNTIME));
						}
						return lowering.propertySet(null) ? lowering.library(SYSTEM_PROPERTIES, "getOr", operands(call))
								: lowering.library(SUPPORT, "propertyOr", operands(call));
					}, classes.libraryType(STRING), classes.libraryType(STRING))
					.nullable()
					// no target installs a security manager, as a JDK since 24 installs
					// none
					.statik("getSecurityManager", classes.libraryType("java.lang.SecurityManager"),
							(lowering, call) -> JavaForms.NIL)
					.statik("setSecurityManager", Primitive.VOID, support("setSecurityManager"),
							classes.libraryType("java.lang.SecurityManager"))
					// nothing a program can tell is collected at its ask
					.statik("gc", Primitive.VOID, (lowering, call) -> JavaForms.NIL)
					.statik("lineSeparator", classes.libraryType(STRING),
							(lowering, call) -> JavaForms.string("\n")).made;
			}
			case "java.nio.charset.StandardCharsets": {
				// each field is read through the static method answering its charset,
				// so
				// that a program holds the UTF-16 ones only where it names one
				ClassType charset = classes.libraryType(CHARSET);
				Builder charsets = new Builder(name, false, classes);
				for (String field : List.of("UTF_8", "ISO_8859_1", "US_ASCII", "UTF_16", "UTF_16BE", "UTF_16LE")) {
					charsets.standard(field, charset,
							java.util.Objects.requireNonNull(charsetNamed(field.replace('_', '-'))), null);
				}
				return charsets.made;
			}
			case STANDARD_STREAM: {
				// printf and format answer nothing here: a call whose value is used is
				// the
				// object's
				ClassType object = classes.libraryType(OBJECT);
				return new Builder(name, false, classes)
					.any("println", false, Primitive.VOID, object,
							(lowering, call) -> print(lowering, call, true, call.self()))
					.method("println", Primitive.VOID, (lowering, call) -> newline(lowering, call.self()))
					.any("print", false, Primitive.VOID, object,
							(lowering, call) -> print(lowering, call, false, call.self()))
					.method("printf", Primitive.VOID, JavaIntrinsics::printf, classes.libraryType(STRING),
							new ArrayType(object))
					.varargs()
					.method("format", Primitive.VOID, JavaIntrinsics::printf, classes.libraryType(STRING),
							new ArrayType(object))
					.varargs()
					.method("flush", Primitive.VOID, host("finish-output")).made;
			}
			case "java.lang.IO": {
				ClassType object = classes.libraryType(OBJECT);
				ClassType string = classes.libraryType(STRING);
				// an array of chars is an object to IO, where a PrintStream prints its
				// characters
				JavaEmitter said = (lowering, call) -> lowering.stringOf(call.arguments().get(0), call.pos());
				JavaEmitter printed = (lowering, call) -> lowering
					.present(lowering.textOf(call.arguments().get(0), call.pos()));
				return new Builder(name, false, classes)
					.any("println", true, Primitive.VOID, object,
							(lowering, call) -> say(lowering, said.emit(lowering, call), true))
					.statik("println", Primitive.VOID,
							(lowering, call) -> lowering.reaches(OUT_REPLACE)
									? lowering.library(STANDARD_OUTPUT, "say", List.of()) : newline(lowering, OUT))
					.any("print", true, Primitive.VOID, object,
							(lowering, call) -> say(lowering, printed.emit(lowering, call), false))
					.statik("readln", string, (lowering, call) -> readln(lowering))
					.nullable()
					.statik("readln", string,
							(lowering, call) -> call("progn", say(lowering, call.argument(0), false),
									call("finish-output"), readln(lowering)),
							string)
					.nullable().made;
			}
			default:
				return null;
		}
	}

	/**
	 * The constructors of a box, deprecated and still a JDK 25's: what {@code valueOf} of
	 * the value and of its text answer, a box being its value.
	 */
	private static JavaClass constructed(JavaClass box, JavaType held, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		for (JavaClass.Method method : List.copyOf(box.methods)) {
			if (method.name.equals("valueOf") && method.isStatic && method.parameters.size() == 1
					&& (method.parameters.get(0).equals(held) || method.parameters.get(0).equals(string))) {
				box.methods.add(new JavaClass.Method(box, "<init>", method.parameters, Primitive.VOID, false, false,
						null, method.emitter, false));
			}
		}
		return box;
	}

	/**
	 * A text {@code IO} prints, to the stream the program gives {@code System.setOut}
	 * where it gives one.
	 */
	private static LispVal say(Context lowering, LispVal text, boolean line) {
		return lowering.reaches(OUT_REPLACE)
				? lowering.library(STANDARD_OUTPUT, "say", List.of(text, line ? JavaForms.T : JavaForms.NIL))
				: write(lowering, text, line, OUT);
	}

	private static LispVal readln(Context lowering) {
		return lowering.reaches(IN_REPLACE) ? lowering.library(STANDARD_INPUT, "readln", List.of())
				: runtimeCall("readln");
	}

	private static LispVal newline(Context lowering, LispVal stream) {
		return lowering.halvesPairs() ? write(lowering, JavaForms.string(""), true, stream)
				: stream.equals(OUT) ? call("terpri") : call("terpri", stream);
	}

	/**
	 * A print of any argument: a {@code toString()} answering null ends a line as
	 * {@code null}, where a print of it alone is refused.
	 */
	private static LispVal print(Context lowering, Invocation call, boolean line, LispVal stream) {
		Typed argument = call.arguments().get(0);
		boolean characters = argument.type().equals(new ArrayType(Primitive.CHAR));
		return write(lowering,
				line || characters ? text(lowering, call, 0) : lowering.present(lowering.textOf(argument, call.pos())),
				line, stream);
	}

	/**
	 * A text written to a standard stream, ending its line or not: through the run time's
	 * encoder where it can hold half a surrogate pair alone.
	 */
	private static LispVal write(Context lowering, LispVal text, boolean line, LispVal stream) {
		if (lowering.halvesPairs()) {
			LispVal written = runtimeCall("written", text, line ? JavaForms.T : JavaForms.NIL,
					stream.equals(OUT) ? JavaForms.NIL : JavaForms.T);
			return stream.equals(OUT) ? call("write-string", written) : call("write-string", written, stream);
		}
		String writer = line ? "write-line" : "write-string";
		return stream.equals(OUT) ? call(writer, text) : call(writer, text, stream);
	}

	/**
	 * The bytes of a text in UTF-8, half a surrogate pair alone in it a question mark.
	 */
	private static LispVal utf8(Context lowering, LispVal text) {
		return runtimeCall("utf8-bytes", lowering.halvesPairs() ? runtimeCall("encodable", text) : text);
	}

	/**
	 * An emitter of a number's two's complement in base two, eight or sixteen.
	 * @param shift the bits of a digit
	 * @param size the bits of the number
	 */
	private static JavaEmitter bitDigits(int shift, int size) {
		return (lowering, call) -> bitDigits(call.argument(0), shift, size, false);
	}

	/**
	 * The digits of a number's two's complement ({@code %java-bit-digits}).
	 * @param number the number
	 * @param shift the bits of a digit
	 * @param size the bits of the number
	 * @param capitals whether a digit past nine is a capital letter
	 */
	static LispVal bitDigits(LispVal number, int shift, int size, boolean capitals) {
		return runtimeCall("bit-digits", number, integer((1 << shift) - 1), integer((1L << (size - shift)) - 1),
				integer((capitals ? 'A' : 'a') - 10));
	}

	/** An emitter of what takes a text apart into UTF-16 units. */
	private static JavaEmitter units(JavaEmitter taken) {
		return (lowering, call) -> {
			lowering.takesUnits();
			return taken.emit(lowering, call);
		};
	}

	private static LispVal printf(Context lowering, Invocation call) {
		return printf(lowering, call, null);
	}

	/** A print of a format, of a locale where one is given. */
	private static LispVal printf(Context lowering, Invocation call, @Nullable Typed locale) {
		Typed control = call.arguments().get(0);
		Typed arguments = call.arguments().get(1);
		// a write a text, where nothing else can write between two of them
		boolean apart = !lowering.threaded() && !lowering.halvesPairs();
		JavaFormatPieces pieces = pieces(lowering, control, arguments, locale, apart, call.pos());
		if (pieces != null) {
			LispVal written = apart ? pieces.written((text, line) -> write(lowering, text, line, call.self()))
					: write(lowering, pieces.handed(), false, call.self());
			return locale == null ? written : after(locale.form(), written);
		}
		if (locale != null && !foreignLocales(lowering) && !localized(lowering, locale)) {
			return after(locale.form(), printf(lowering, call, null));
		}
		LispVal text = formatted(lowering, control, arguments,
				locale == null ? defaultFormats(lowering, control) : locale);
		return write(lowering, text, false, call.self());
	}

	/** The classes writing a format as one text ({@link #streamed}). */
	private static final Set<String> STREAMS = Set.of("java.io.PrintStream", "java.io.PrintWriter");

	/**
	 * A print of a format to a {@code PrintStream} or a {@code PrintWriter} of the
	 * library's Java source, where its pieces can be written: one text, made where it is
	 * called and handed to the class, whose own {@code printf} is the walk of any
	 * control. A class of the program that prints its formats itself is asked to. A
	 * {@code Formatter} is given each piece, as the walk gives it them, but in a program
	 * whose own {@code Appendable} tells how many it is given.
	 * @param owner the class
	 * @param control the index of the control among the arguments, a locale ahead of it
	 * @param stream what is written to, no {@code null}
	 * @return the print, the stream its value, or {@code null}
	 */
	static @Nullable LispVal streamed(Context lowering, String owner, int control, LispVal stream,
			List<Typed> arguments, int pos) {
		Typed locale = control == 0 ? null : arguments.get(0);
		if (owner.equals("java.util.Formatter")) {
			// of no locale given, by its own
			LispSymbol formatter = lowering.temporary();
			JavaFormatPieces pieces = foreignLocales(lowering)
					|| lowering.givenOutside("java.lang.Appendable", "append")
					|| lowering.givenOutside("java.lang.Appendable", "write")
							? null
							: JavaFormatPieces.of(lowering, arguments.get(control), arguments.get(control + 1),
									locale != null && lowering.readsEnglish(locale.form()), true,
									lowering.library(owner, "opened", List.of(formatter)), pos);
			if (pieces == null) {
				return null;
			}
			LispVal written = pieces.written(text -> lowering.library(owner, "piece", List.of(formatter, text)));
			return JavaForms.let(formatter, stream,
					List.of(locale == null ? written : after(locale.form(), written), formatter));
		}
		if (!STREAMS.contains(owner) || lowering.declaresBelow(owner, Set.of("printf", "format"))) {
			return null;
		}
		JavaFormatPieces pieces = pieces(lowering, arguments.get(control), arguments.get(control + 1), locale, false,
				pos);
		return pieces == null ? null : lowering.library(owner, "formatted",
				List.of(stream, locale == null ? pieces.handed() : after(locale.form(), pieces.handed())));
	}

	/**
	 * The pieces of a format, where its control is a constant they can write and no
	 * locale the program makes, given or the default it sets, may write a number's digits
	 * its own way; else {@code null}.
	 */
	private static @Nullable JavaFormatPieces pieces(Context lowering, Typed control, Typed arguments,
			@Nullable Typed locale, boolean apart, int pos) {
		boolean chosen = locale != null || lowering.reaches(LOCALE_CHOOSE);
		return chosen && foreignLocales(lowering) ? null : JavaFormatPieces.of(lowering, control, arguments,
				!chosen || (locale != null && lowering.readsEnglish(locale.form())), apart, null, pos);
	}

	/**
	 * {@code String.format} over a control and the array of its arguments. The control
	 * names the conversions it holds, so that the function answering those the run time
	 * leaves to the library goes with a format only in a program whose controls can name
	 * one, or that makes a class one reads.
	 */
	private static LispVal formatted(Context lowering, Typed control, Typed arguments, int pos) {
		JavaFormatPieces pieces = pieces(lowering, control, arguments, null, false, pos);
		return pieces != null ? pieces.text()
				: formatted(lowering, control, arguments, defaultFormats(lowering, control));
	}

	/**
	 * The locale a format of none is written by where the program sets a default the
	 * format can show, {@code null} where it writes what the United States' does.
	 */
	private static @Nullable Typed defaultFormats(Context lowering, Typed control) {
		if (!lowering.reaches(LOCALE_CHOOSE)) {
			return null;
		}
		lowering.names(control, FORMAT_NAMING);
		Typed locale = new Typed(lowering.library(LOCALE, "formats", List.of()), JavaType.Null.NULL);
		return foreignLocales(lowering) || localized(lowering, locale) ? locale : null;
	}

	/** The locale the library's own members of none format by. */
	private static LispVal defaultLocale(Context lowering) {
		return lowering.library(LOCALE, lowering.reaches(LOCALE_CHOOSE) ? "formats" : "getDefault", List.of());
	}

	/**
	 * A default locale set: nothing where every call of the program gives the United
	 * States'.
	 */
	private static LispVal setDefault(Context lowering, Invocation call) {
		int last = call.arguments().size() - 1;
		if (!lowering.reaches(LOCALE_CHOOSE) && reads(call.argument(last), LOCALE + ".US")) {
			return last == 0 ? JavaForms.NIL : after(call.argument(0), JavaForms.NIL);
		}
		return lowering.library(LOCALE, "choose", operands(call));
	}

	/**
	 * A text's letters in the case of the default locale, which only a program that sets
	 * one and can make another than the five has.
	 */
	private static JavaEmitter cased(String member, String piece) {
		return (lowering, call) -> !lowering.inLibrary() && lowering.reaches(LOCALE_CHOOSE) && foreignLocales(lowering)
				? lowering.library(LOCALES, member,
						List.of(call.self(), lowering.library(LOCALE, "getDefault", List.of())))
				: call(piece, call.self());
	}

	/**
	 * A format of a locale, where one is given: the locale, then the control, are
	 * evaluated before the arguments. The five locales every program may have write a
	 * number and a letter's case as no locale does, so the locale is evaluated and
	 * dropped where the program's controls name no %t and it makes no Formattable, and
	 * where it is {@code US} or {@code ENGLISH}; else it is bound and handed to the
	 * conversions that write its words. In a program that can make another locale the
	 * library first checks the control against it, refusing what it would need the
	 * locale's own data for.
	 */
	private static LispVal formatted(Context lowering, Typed control, Typed arguments, @Nullable Typed locale) {
		lowering.walksFormat(control, arguments);
		if (locale == null && !lowering.formats(JavaEmitter.Formatted.ANY)) {
			return runtimeCall("format-bare", control.form());
		}
		// a Formatter's walk and an argument that writes itself into one take a builder,
		// which no other format needs
		String walk = lowering.reaches(FORMATTER_PUT) || lowering.makesUnder(FORMATTABLE) ? "format-built" : "format";
		String format = lowering.checksFormats() ? walk + "-checked" : walk;
		if (locale == null) {
			return runtimeCall(format, control.form(), arguments.form(), lowering.formattedString(),
					lowering.formatFunction());
		}
		boolean foreign = foreignLocales(lowering);
		if (!localized(lowering, locale)) {
			LispVal checked = foreign ? lowering.library(LOCALES, "control", List.of(locale.form(), control.form()))
					: control.form();
			LispVal formatted = runtimeCall(format, checked, arguments.form(), lowering.formattedString(),
					lowering.formatFunction());
			return foreign ? formatted : after(locale.form(), formatted);
		}
		LispSymbol bound = lowering.temporary();
		LispVal checked = foreign ? lowering.library(LOCALES, "control", List.of(bound, control.form()))
				: control.form();
		return JavaForms.let(bound, locale.form(), List.of(runtimeCall(format, checked, arguments.form(),
				lowering.formattedString(), lowering.formatFunction(bound))));
	}

	/**
	 * Whether a format of a locale hands it to the conversions: where the program's
	 * controls can name %t or it makes a Formattable, and the locale is not read as one
	 * writing English.
	 */
	private static boolean localized(Context lowering, Typed locale) {
		return !lowering.readsEnglish(locale.form())
				&& (lowering.namesConversion('t') || lowering.makesUnder(FORMATTABLE));
	}

	/**
	 * An argument as the text concatenation makes of it, an array of chars as its own.
	 */
	private static LispVal text(Context lowering, Invocation call, int index) {
		Typed argument = call.arguments().get(index);
		if (argument.type().equals(new ArrayType(Primitive.CHAR))) {
			return runtimeCall("chars-string", argument.form(), integer(0), JavaForms.NIL);
		}
		return lowering.stringOf(argument, call.pos());
	}

	/**
	 * The text of an argument the API refuses where it is {@code null}: a text is handed
	 * on as it is where the member's run-time function asks (ASKED), else tested here; a
	 * sequence of another kind is tested before it is asked for its text.
	 */
	private static LispVal presentText(Context lowering, Invocation call, int index, boolean asked) {
		Typed argument = call.arguments().get(index);
		if (argument.type() == JavaType.Null.NULL
				|| argument.type() instanceof ClassType type && type.declaration().name.equals(STRING)) {
			return asked ? argument.form() : lowering.present(argument.form());
		}
		LispVal text = lowering.textOf(new Typed(lowering.present(argument.form()), argument.type()), call.pos());
		return asked ? text : lowering.present(text);
	}

	/**
	 * A member that is a function of the run time taking the receiver, a text it does not
	 * ask about and what else the member takes: the text is tested where it can be
	 * {@code null}, once the other arguments have their values, as a JDK refuses it
	 * inside the member.
	 */
	private static JavaEmitter asked(String name) {
		return (lowering, call) -> {
			List<LispVal> operands = operands(call);
			int at = call.receiver() == null ? 0 : 1;
			LispVal text = operands.get(at);
			if (lowering.present(text) == text) {
				return runtimeCall(name, operands.toArray(LispVal[]::new));
			}
			List<LispVal> bindings = new ArrayList<>();
			if (operands.subList(at + 1, operands.size()).stream().anyMatch(operand -> !JavaForms.isSimple(operand))) {
				for (int i = 0; i < operands.size(); i++) {
					operands.set(i, held(lowering, operands.get(i), bindings));
				}
			}
			operands.set(at, lowering.present(operands.get(at)));
			LispVal asked = runtimeCall(name, operands.toArray(LispVal[]::new));
			return bindings.isEmpty() ? asked : list(cl("let*"), list(bindings), asked);
		};
	}

	private static JavaClass string(Builder builder, JavaClasses classes) {
		ClassType string = new ClassType(builder.made, List.of());
		ClassType object = classes.libraryType(OBJECT);
		Primitive i = Primitive.INT;
		Primitive b = Primitive.BOOLEAN;
		ArrayType characters = new ArrayType(Primitive.CHAR);
		ArrayType bytes = new ArrayType(Primitive.BYTE);
		JavaEmitter format = (lowering, call) -> formatted(lowering, java.util.Objects.requireNonNull(call.receiver()),
				call.arguments().get(0), call.pos());
		// before an index below zero no text is asked for
		JavaEmitter startsAt = (lowering, call) -> {
			boolean present = lowering.present(call.argument(0)) == call.argument(0);
			return runtimeCall(present ? "starts-with" : "starts-with-asked", operands(call).toArray(LispVal[]::new));
		};
		return builder.constructor((lowering, call) -> JavaForms.string(""))
			.constructor(asked("string-copy"), string)
			.constructor((lowering, call) -> runtimeCall("chars-string", call.argument(0), integer(0), JavaForms.NIL),
					characters)
			.constructor((lowering, call) -> runtimeCall("chars-string", call.argument(0), call.argument(1),
					call.argument(2)), characters, i, i)
			.constructor((lowering, call) -> runtimeCall("utf8-string", call.argument(0), integer(0), JavaForms.NIL),
					bytes)
			.constructor(runtime("utf8-string"), bytes, i, i)
			.constructor(support("codePoints"), new ArrayType(i), i, i)
			.constructor(support("decodeNamed"), bytes, string)
			.throwing(UNSUPPORTED_ENCODING)
			.constructor(support("decodeNamed"), bytes, i, i, string)
			.throwing(UNSUPPORTED_ENCODING)
			.method("getBytes", bytes, (lowering, call) -> utf8(lowering, call.self()))
			.method("getBytes", bytes, support("encodeNamed"), string)
			.throwing(UNSUPPORTED_ENCODING)
			.method("length", i, host("length"))
			.method("charAt", Primitive.CHAR, JavaIntrinsics::charAt, i)
			// a string's elements are code points
			.method("codePointAt", i, JavaIntrinsics::charAt, i)
			.method("codePointBefore", i,
					(lowering, call) -> code(lowering, call.self(), call("-", call.argument(0), integer(1))), i)
			.method("isEmpty", b, (lowering, call) -> call("=", call("length", call.self()), integer(0)))
			.method("isBlank", b, runtime("blank-p"))
			.method("equals", b, (lowering, call) -> {
				JavaType other = call.arguments().get(0).type();
				return other.equals(string) || other == JavaType.Null.NULL
						? call("equal", call.self(), call.argument(0))
						: runtimeCall("string-equals", call.self(), call.argument(0));
			}, object)
			.method("equalsIgnoreCase", b, runtime("string-equals-ignore-case"), string)
			.method("hashCode", i, runtime("string-hash"))
			.method("compareTo", i, runtime("string-compare"), string)
			.method("compareToIgnoreCase", i, runtime("string-compare-ignore-case"), string)
			.method("toString", string, (lowering, call) -> call.self())
			.method("intern", string, runtime("intern"))
			.method("substring", string,
					(lowering, call) -> runtimeCall("substring", call.self(), call.argument(0), JavaForms.NIL), i)
			.method("substring", string, runtime("substring"), i, i)
			.method("indexOf", i, runtime("index-of-text"), string)
			.method("indexOf", i, asked("index-of"), string, i)
			.method("indexOf", i,
					(lowering, call) -> runtimeCall("index-of-char", call.self(), call.argument(0), integer(0)), i)
			.method("indexOf", i, runtime("index-of-char"), i, i)
			.method("indexOf", i, support("indexOfChar"), i, i, i)
			.method("indexOf", i, support("indexOfText"), string, i, i)
			.method("codePointCount", i, support("codePointCount"), i, i)
			.method("offsetByCodePoints", i, support("offsetByCodePoints"), i, i)
			.method("lastIndexOf", i, asked("last-index-of"), string)
			.method("lastIndexOf", i, runtime("last-index-of-char"), i)
			.method("lastIndexOf", i, asked("last-index-of-from"), string, i)
			.method("lastIndexOf", i, runtime("last-index-of-char-from"), i, i)
			.method("regionMatches", b,
					(lowering, call) -> runtimeCall("region-matches", call.self(), JavaForms.NIL, call.argument(0),
							call.argument(1), call.argument(2), call.argument(3)),
					i, string, i, i)
			.method("regionMatches", b, runtime("region-matches"), b, i, string, i, i)
			.method("contentEquals", b, support("contentEquals"), object)
			.method("getChars", Primitive.VOID, runtime("get-chars"), i, i, characters, i)
			.method("indent", string, support("indent"), i)
			.method("stripIndent", string, support("stripIndent"))
			.method("translateEscapes", string, support("translateEscapes"))
			.method("contains", b,
					(lowering, call) -> runtimeCall("contains", call.self(), presentText(lowering, call, 0, true)),
					object)
			.method("startsWith", b,
					(lowering, call) -> runtimeCall("starts-with", call.self(), lowering.present(call.argument(0)),
							integer(0)),
					string)
			.method("startsWith", b, startsAt, string, i)
			.method("endsWith", b, asked("ends-with"), string)
			.method("toUpperCase", string, cased("upper", "%string-upcase-piece"))
			.method("toLowerCase", string, cased("lower", "%string-downcase-piece"))
			.method("trim", string, runtime("trim"))
			.method("strip", string, (lowering, call) -> runtimeCall("strip", call.self(), JavaForms.T, JavaForms.T))
			.method("stripLeading", string,
					(lowering, call) -> runtimeCall("strip", call.self(), JavaForms.T, JavaForms.NIL))
			.method("stripTrailing", string,
					(lowering, call) -> runtimeCall("strip", call.self(), JavaForms.NIL, JavaForms.T))
			.method("repeat", string, runtime("repeat"), i)
			.method("replace", string, runtime("replace-char"), Primitive.CHAR, Primitive.CHAR)
			.method("replace", string,
					(lowering, call) -> runtimeCall("replace-text", call.self(), presentText(lowering, call, 0, true),
							presentText(lowering, call, 1, true)),
					object, object)
			// a null is no text of the run time's: wasm ends the program at one
			.method("concat", string,
					(lowering, call) -> call("%string-concat", call.self(), lowering.present(call.argument(0))), string)
			.method("toCharArray", characters, units(runtime("to-chars")))
			.method("split", new ArrayType(string), (lowering, call) -> split(lowering, call, integer(0)), string)
			.method("split", new ArrayType(string), (lowering, call) -> split(lowering, call, call.argument(1)), string,
					i)
			.method("matches", b,
					(lowering, call) -> call.arguments().get(0).constant() != null
							? matching(lowering, call, call.self())
							: once(lowering, call.self(), text -> matching(lowering, call, text)),
					string)
			.method("replaceAll", string,
					(lowering, call) -> pattern(lowering, "replaceText",
							List.of(call.self(), call.argument(0), call.argument(1), JavaForms.T),
							call.arguments().get(0), null),
					string, string)
			.method("replaceFirst", string,
					(lowering, call) -> pattern(lowering, "replaceText",
							List.of(call.self(), call.argument(0), call.argument(1), JavaForms.NIL),
							call.arguments().get(0), null),
					string, string)
			.method("formatted", string, format, new ArrayType(object))
			.varargs()
			.statik("format", string,
					(lowering, call) -> formatted(lowering, call.arguments().get(0), call.arguments().get(1),
							call.pos()),
					string, new ArrayType(object))
			.varargs()
			.statik("join", string,
					(lowering, call) -> runtimeCall("join", presentText(lowering, call, 0, true), call.argument(1),
							lowering.stringFunction(call.arguments().get(1))),
					object, new ArrayType(object))
			.varargs()
			.statik("copyValueOf", string,
					(lowering, call) -> runtimeCall("chars-string", call.argument(0), integer(0), JavaForms.NIL),
					characters)
			.statik("copyValueOf", string, runtime("chars-string"), characters, i, i)
			.statik("valueOf", string, runtime("chars-string"), characters, i, i)
			.any("valueOf", true, string, object,
					(lowering, call) -> call.arguments().get(0).type().equals(new ArrayType(Primitive.CHAR))
							? text(lowering, call, 0) : lowering.textOf(call.arguments().get(0), call.pos()))
			.nullable().made;
	}

	/**
	 * An array's type as the message of {@code System.arraycopy} names it: the element's
	 * primitive type, {@code object array}; {@code nil} for a type that is no array.
	 */
	private static LispVal arrayKind(JavaType type) {
		if (!(type instanceof ArrayType array)) {
			return JavaForms.NIL;
		}
		return JavaForms.string(array.element() instanceof Primitive primitive ? primitive.toString() : "object array");
	}

	/**
	 * {@code String.charAt}: the character's code where the index is one of the string,
	 * the language's exception where it is not -- one read that tests the index, the
	 * host's {@code char} checking nothing on the compiled backends
	 * (.kb/java-frontend.md, "Exceptions").
	 */
	private static LispVal charAt(Context lowering, Invocation call) {
		return code(lowering, call.self(), call.argument(0));
	}

	/** The code of a string's character at an index, the two given as forms. */
	private static LispVal code(Context lowering, LispVal string, LispVal at) {
		List<LispVal> bindings = new ArrayList<>();
		LispVal text = held(lowering, string, bindings);
		LispVal index = held(lowering, at, bindings);
		LispSymbol code = lowering.temporary();
		bindings.add(list(code, call("%string-code", text, index)));
		return list(cl("let*"), list(bindings),
				call("if", call("<", code, integer(0)), runtimeCall("string-index", index, text), code));
	}

	/** {@code String.matches} of a text, which {@code Pattern.matches} takes last. */
	private static LispVal matching(Context lowering, Invocation call, LispVal text) {
		return pattern(lowering, "matchesText", List.of(call.argument(0), text), call.arguments().get(0), null);
	}

	private static LispVal finite(Context lowering, Invocation call) {
		return once(lowering, call.argument(0),
				number -> call("not", call("or", runtimeCall("nan-p", number), runtimeCall("infinite-p", number))));
	}

	/**
	 * A form that reads a value more than once, or after others: evaluated once, first.
	 */
	private static LispVal once(Context lowering, LispVal value, UnaryOperator<LispVal> reading) {
		List<LispVal> bindings = new ArrayList<>();
		LispVal form = reading.apply(held(lowering, value, bindings));
		return bindings.isEmpty() ? form : list(cl("let"), list(bindings), form);
	}

	/** A form read twice: itself when it is simple, else a variable bound to it. */
	private static LispVal held(Context lowering, LispVal form, List<LispVal> bindings) {
		if (JavaForms.isSimple(form)) {
			return form;
		}
		LispSymbol variable = lowering.temporary();
		bindings.add(list(variable, form));
		return variable;
	}

	/**
	 * {@code new StringBuilder(capacity)}: a program sees nothing of the capacity it asks
	 * for but the refusal of one below zero, which the library never asks for.
	 */
	private static LispVal roomy(Context lowering, Invocation call) {
		LispVal capacity = call.argument(0);
		boolean fits = lowering.inLibrary() || capacity instanceof LispInteger constant && constant.value() >= 0;
		return after(fits ? capacity : runtimeCall("array-length", capacity), characters());
	}

	private static LispVal characters() {
		return list(cl("make-array"), integer(16), new LispSymbol(":ELEMENT-TYPE"), quote(cl("character")),
				new LispSymbol(":ADJUSTABLE"), JavaForms.T, new LispSymbol(":FILL-POINTER"), integer(0));
	}

	private static JavaClass stringBuilder(Builder builder, JavaClasses classes) {
		ClassType self = new ClassType(builder.made, List.of());
		ClassType string = classes.libraryType(STRING);
		ClassType object = classes.libraryType(OBJECT);
		Primitive i = Primitive.INT;
		// new String(builder): the text's class has it where the builder's class is read,
		// since reading a builder's with every text's reorders every program's structures
		string.declaration().methods
			.add(new JavaClass.Method(string.declaration(), "<init>", List.of(self), Primitive.VOID, false, false, null,
					(lowering, call) -> runtimeCall("sb-string", lowering.present(call.argument(0))), false));
		// a member for each type a primitive may be of: what the one of an Object takes
		// is
		// boxed, and its text the box's
		JavaEmitter inserted = (lowering, call) -> runtimeCall("sb-insert", call.self(), call.argument(0),
				text(lowering, new Invocation(call.receiver(), call.arguments().subList(1, 2), false, call.pos()), 0));
		for (JavaType inserting : List.of(string, new ArrayType(Primitive.CHAR), Primitive.BOOLEAN, Primitive.CHAR, i,
				Primitive.LONG, Primitive.FLOAT, Primitive.DOUBLE)) {
			builder.method("insert", self, inserted, i, inserting);
		}
		return builder.constructor((lowering, call) -> characters())
			.constructor(JavaIntrinsics::roomy, i)
			.constructor((lowering, call) -> runtimeCall("sb-append", characters(), lowering.present(call.argument(0))),
					string)
			.constructor(
					(lowering, call) -> runtimeCall("sb-append", characters(), presentText(lowering, call, 0, false)),
					object)
			.any("append", false, self, object,
					(lowering, call) -> call.arguments().get(0).type() == Primitive.CHAR
							? runtimeCall("sb-append-char", call.self(), call.argument(0))
							: runtimeCall("sb-append", call.self(), text(lowering, call, 0)))
			.method("append", self, JavaIntrinsics::appendRange, object, i, i)
			.method("insert", self, inserted, i, object)
			.method("insert", self, (lowering, call) -> lowering.library(SUPPORT, "insertRange",
					List.of(call.self(), call.argument(0), lowering.stringOf(call.arguments().get(1), call.pos()),
							call.argument(2), call.argument(3))),
					i, classes.libraryType(CHARS), i, i)
			.method("insert", self, support("insertChars"), i, new ArrayType(Primitive.CHAR), i, i)
			.method("getChars", Primitive.VOID, support("builderChars"), i, i, new ArrayType(Primitive.CHAR), i)
			// a builder holds no capacity a program can tell
			.method("ensureCapacity", Primitive.VOID,
					(lowering, call) -> after(call.self(), after(call.argument(0), JavaForms.NIL)), i)
			.method("reverse", self, runtime("sb-reverse"))
			.method("setLength", Primitive.VOID, runtime("sb-set-length"), i)
			.method("setCharAt", Primitive.VOID, runtime("sb-set-char"), i, Primitive.CHAR)
			.method("deleteCharAt", self,
					(lowering, call) -> runtimeCall("sb-delete-char", call.self(), call.argument(0)), i)
			.method("delete", self, runtime("sb-delete"), i, i)
			.method("replace", self, runtime("sb-replace"), i, i, string)
			.method("indexOf", i, asked("sb-index-of"), string)
			.method("indexOf", i, asked("index-of"), string, i)
			.method("lastIndexOf", i, asked("last-index-of"), string)
			.method("lastIndexOf", i, asked("last-index-of-from"), string, i)
			.method("compareTo", i,
					(lowering, call) -> runtimeCall("string-compare", runtimeCall("sb-string", call.self()),
							runtimeCall("sb-string", call.argument(0))),
					self)
			// a builder's element is a character or half a pair appended alone
			.method("codePointAt", i, runtime("sb-code-point"), i)
			.method("codePointBefore", i, runtime("sb-code-point-before"), i)
			.method("appendCodePoint", self,
					(lowering, call) -> runtimeCall("sb-append-char", call.self(),
							runtimeCall("code-point", call.argument(0))),
					i)
			.method("repeat", self, runtime("sb-repeat-code"), i, i)
			.method("repeat", self,
					(lowering, call) -> runtimeCall("sb-repeat", call.self(), text(lowering, call, 0),
							call.argument(1)),
					object, i)
			.method("toString", string, runtime("sb-string"))
			.method("length", i, host("length"))
			.method("isEmpty", Primitive.BOOLEAN,
					(lowering, call) -> call("=", call("length", call.self()), integer(0)))
			.method("charAt", Primitive.CHAR, runtime("sb-char"), i)
			.method("substring", string,
					(lowering, call) -> runtimeCall("sb-substring", call.self(), call.argument(0), JavaForms.NIL), i)
			.method("substring", string, runtime("sb-substring"), i, i).made;
	}

	/**
	 * The members of {@code Integer} and {@code Long} over the bits of a number: the same
	 * forms at 32 and at 64 bits.
	 */
	private static void bits(Builder builder, Primitive type, int width) {
		Primitive i = Primitive.INT;
		LispVal bits = integer(width);
		LispVal mask = integer(java.math.BigInteger.ONE.shiftLeft(width).subtract(java.math.BigInteger.ONE));
		builder.field("SIZE", i, integer(width)).field("BYTES", i, integer(width / 8));
		for (String name : List.of("highestOneBit", "lowestOneBit")) {
			String function = name.equals("highestOneBit") ? "highest-one-bit" : "lowest-one-bit";
			builder.statik(name, type, (lowering, call) -> runtimeCall(function, call.argument(0), bits), type);
		}
		String kind = width == 32 ? "Int" : "Long";
		builder.statik("compress", type, support("compress" + kind), type, type)
			.statik("expand", type, support("expand" + kind), type, type)
			.statik("numberOfLeadingZeros", i, (lowering, call) -> runtimeCall("leading-zeros", call.argument(0), bits),
					type)
			.statik("numberOfTrailingZeros", i,
					(lowering, call) -> runtimeCall("trailing-zeros", call.argument(0), bits), type)
			.statik("reverse", type,
					(lowering, call) -> runtimeCall("reverse-bits", call.argument(0), bits, integer(1)), type)
			.statik("reverseBytes", type,
					(lowering, call) -> runtimeCall("reverse-bits", call.argument(0), bits, integer(8)), type)
			.statik("rotateLeft", type,
					(lowering, call) -> runtimeCall("rotate", call.argument(0), call.argument(1), bits), type, i)
			.statik("rotateRight", type,
					(lowering, call) -> runtimeCall("rotate", call.argument(0), call("-", call.argument(1)), bits),
					type, i)
			.statik("divideUnsigned", type,
					(lowering, call) -> runtimeCall("unsigned-divide", call.argument(0), call.argument(1), bits), type,
					type)
			.statik("remainderUnsigned", type,
					(lowering, call) -> runtimeCall("unsigned-remainder", call.argument(0), call.argument(1), bits),
					type, type)
			.statik("compareUnsigned", i, (lowering, call) -> runtimeCall("compare",
					call("logand", call.argument(0), mask), call("logand", call.argument(1), mask)), type, type);
	}

	private static JavaClass integerClass(Builder builder, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		builder.made.superclass = classes.library(NUMBER);
		Primitive i = Primitive.INT;
		bits(builder, i, 32);
		return builder.field("MAX_VALUE", i, integer(Integer.MAX_VALUE))
			.field("MIN_VALUE", i, integer(Integer.MIN_VALUE))
			.statik("parseInt", i,
					(lowering, call) -> lowering.library(SUPPORT, "parseInt", List.of(call.argument(0), integer(10))),
					string)
			.statik("parseInt", i, support("parseInt"), string, i)
			// a part of a sequence; the sequence is typed as String's members type one
			.statik("parseInt", i, support("parseIntPart"), classes.libraryType(OBJECT), i, i, i)
			.statik("valueOf", self,
					(lowering, call) -> lowering.library(SUPPORT, "parseInt", List.of(call.argument(0), integer(10))),
					string)
			.statik("valueOf", self, support("parseInt"), string, i)
			.statik("parseUnsignedInt", i,
					(lowering, call) -> lowering.library(SUPPORT, "parseUnsignedInt",
							List.of(call.argument(0), integer(10))),
					string)
			.statik("parseUnsignedInt", i, support("parseUnsignedInt"), string, i)
			.statik("toUnsignedString", string,
					(lowering, call) -> runtimeCall("unsigned-string", call.argument(0), integer(10), integer(32)), i)
			.statik("toUnsignedString", string,
					(lowering, call) -> runtimeCall("unsigned-string", call.argument(0), call.argument(1), integer(32)),
					i, i)
			.statik("toUnsignedLong", Primitive.LONG,
					(lowering, call) -> call("logand", call.argument(0), integer(0xFFFFFFFFL)), i)
			.statik("decode", self,
					(lowering, call) -> lowering.library(SUPPORT, "decode",
							List.of(call.argument(0), integer(Integer.MIN_VALUE), integer(Integer.MAX_VALUE))),
					string)
			.statik("getInteger", self, property("intProperty", null), string)
			.statik("getInteger", self, property("intProperty", null), string, i)
			.statik("getInteger", self, property("intProperty", null), string, self)
			.statik("toString", string, host("%decimal-piece"), i)
			.statik("toString", string, runtime("radix-string"), i, i)
			.statik("toBinaryString", string, bitDigits(1, 32), i)
			.statik("toHexString", string, bitDigits(4, 32), i)
			.statik("toOctalString", string, bitDigits(3, 32), i)
			.statik("valueOf", self, (lowering, call) -> call.argument(0), i)
			.statik("compare", i, runtime("compare"), i, i)
			.statik("signum", i, host("signum"), i)
			.statik("sum", i, (lowering, call) -> JavaForms.wrap(i, call("+", call.argument(0), call.argument(1))), i,
					i)
			.statik("max", i, host("max"), i, i)
			.statik("min", i, host("min"), i, i)
			.statik("bitCount", i,
					(lowering, call) -> call("logcount", call("logand", call.argument(0), integer(0xFFFFFFFFL))), i)
			.statik("hashCode", i, (lowering, call) -> call.argument(0), i)
			.method("compareTo", i, runtime("compare"), self)
			.method("intValue", i, (lowering, call) -> call.self())
			.method("longValue", Primitive.LONG, (lowering, call) -> call.self())
			.method("doubleValue", Primitive.DOUBLE,
					(lowering, call) -> call("float", call.self(), new LispDouble(1.0))).made;
	}

	private static JavaClass longClass(Builder builder, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		builder.made.superclass = classes.library(NUMBER);
		Primitive i = Primitive.INT;
		Primitive l = Primitive.LONG;
		bits(builder, l, 64);
		return builder.field("MAX_VALUE", l, integer(Long.MAX_VALUE))
			.field("MIN_VALUE", l, integer(Long.MIN_VALUE))
			.statik("valueOf", self,
					(lowering, call) -> call("cons",
							lowering.library(SUPPORT, "parseLong", List.of(call.argument(0), call.argument(1))),
							JavaForms.BOXED_LONG),
					string, i)
			.statik("parseUnsignedLong", l,
					(lowering, call) -> lowering.library(SUPPORT, "parseUnsignedLong",
							List.of(call.argument(0), integer(10))),
					string)
			.statik("parseUnsignedLong", l, support("parseUnsignedLong"), string, i)
			.statik("decode", self,
					(lowering, call) -> call("cons",
							lowering.library(SUPPORT, "decode",
									List.of(call.argument(0), integer(Long.MIN_VALUE), integer(Long.MAX_VALUE))),
							JavaForms.BOXED_LONG),
					string)
			.statik("getLong", self, property("longProperty", null), string)
			.statik("getLong", self, property("longProperty", JavaForms.BOXED_LONG), string, l)
			.statik("getLong", self, property("longProperty", null), string, self)
			.statik("toUnsignedString", string,
					(lowering, call) -> runtimeCall("unsigned-string", call.argument(0), integer(10), integer(64)), l)
			.statik("toUnsignedString", string,
					(lowering, call) -> runtimeCall("unsigned-string", call.argument(0), call.argument(1), integer(64)),
					l, i)
			.statik("toOctalString", string, bitDigits(3, 64), l)
			.statik("parseLong", l,
					(lowering, call) -> lowering.library(SUPPORT, "parseLong", List.of(call.argument(0), integer(10))),
					string)
			.statik("parseLong", l, support("parseLong"), string, i)
			.statik("parseLong", l, support("parseLongPart"), classes.libraryType(OBJECT), i, i, i)
			.statik("valueOf", self,
					(lowering, call) -> call("cons",
							lowering.library(SUPPORT, "parseLong", List.of(call.argument(0), integer(10))),
							JavaForms.BOXED_LONG),
					string)
			.statik("toString", string, host("%decimal-piece"), l)
			.statik("toString", string, runtime("radix-string"), l, i)
			.statik("toBinaryString", string, bitDigits(1, 64), l)
			.statik("toHexString", string, bitDigits(4, 64), l)
			.statik("hashCode", i, runtime("long-hash"), l)
			.statik("valueOf", self, (lowering, call) -> call("cons", call.argument(0), JavaForms.BOXED_LONG), l)
			.statik("compare", i, runtime("compare"), l, l)
			.statik("signum", i, host("signum"), l)
			.statik("sum", l, (lowering, call) -> JavaForms.wrap(l, call("+", call.argument(0), call.argument(1))), l,
					l)
			.statik("max", l, host("max"), l, l)
			.statik("min", l, host("min"), l, l)
			.statik("bitCount", i,
					(lowering, call) -> call("logcount", call("logand", call.argument(0),
							integer(java.math.BigInteger.ONE.shiftLeft(64).subtract(java.math.BigInteger.ONE)))),
					l)
			.method("compareTo", i,
					(lowering, call) -> runtimeCall("compare", call("car", call.self()), call("car", call.argument(0))),
					self)
			.method("intValue", i, (lowering, call) -> JavaForms.wrap(i, call("car", call.self())))
			.method("longValue", l, (lowering, call) -> call("car", call.self()))
			.method("doubleValue", Primitive.DOUBLE,
					(lowering, call) -> call("float", call("car", call.self()), new LispDouble(1.0))).made;
	}

	private static JavaClass doubleClass(Builder builder, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		builder.made.superclass = classes.library(NUMBER);
		Primitive i = Primitive.INT;
		Primitive d = Primitive.DOUBLE;
		Primitive b = Primitive.BOOLEAN;
		JavaEmitter nan = (lowering, call) -> runtimeCall("nan-p", operands(call).get(0));
		JavaEmitter infinite = (lowering, call) -> runtimeCall("infinite-p", operands(call).get(0));
		return builder.field("MAX_VALUE", d, new LispDouble(Double.MAX_VALUE))
			.field("MIN_VALUE", d, new LispDouble(Double.MIN_VALUE))
			.field("POSITIVE_INFINITY", d, runtimeCall("infinity", JavaForms.NIL))
			.field("NEGATIVE_INFINITY", d, runtimeCall("infinity", JavaForms.T))
			.field("NaN", d, runtimeCall("nan"))
			.field("MIN_NORMAL", d, new LispDouble(Double.MIN_NORMAL))
			.field("MAX_EXPONENT", i, integer(Double.MAX_EXPONENT))
			.field("MIN_EXPONENT", i, integer(Double.MIN_EXPONENT))
			.field("SIZE", i, integer(Double.SIZE))
			.field("BYTES", i, integer(Double.BYTES))
			.statik("toHexString", string, support("hexString"), d)
			.statik("parseDouble", d, support("parseDouble"), string)
			.statik("valueOf", self, support("parseDouble"), string)
			.statik("toString", string, (lowering, call) -> call("%double-text", call.argument(0)), d)
			.statik("compare", i, runtime("double-compare"), d, d)
			.statik("hashCode", i, runtime("double-hash"), d)
			.statik("doubleToLongBits", Primitive.LONG, runtime("double-bits"), d)
			.statik("doubleToRawLongBits", Primitive.LONG, runtime("double-bits"), d)
			.statik("longBitsToDouble", d, runtime("bits-double"), Primitive.LONG)
			.statik("valueOf", self, (lowering, call) -> call.argument(0), d)
			.statik("isNaN", b, nan, d)
			.statik("isInfinite", b, infinite, d)
			.statik("isFinite", b, JavaIntrinsics::finite, d)
			.statik("sum", d, host("+"), d, d)
			.statik("max", d, runtime("double-max"), d, d)
			.statik("min", d, runtime("double-min"), d, d)
			.method("isNaN", b, nan)
			.method("isInfinite", b, infinite)
			.method("compareTo", i, runtime("double-compare"), self)
			.method("intValue", i, runtime("double-to-int"))
			.method("longValue", Primitive.LONG, runtime("double-to-long"))
			.method("doubleValue", d, (lowering, call) -> call.self()).made;
	}

	/**
	 * {@code Byte} and {@code Short}: the number in a cons with its tag, {@code :byte} or
	 * {@code :short}.
	 */
	private static JavaEmitter unsigned(boolean isByte) {
		return (lowering, call) -> unsigned(isByte, call.argument(0));
	}

	private static LispVal unsigned(boolean isByte, LispVal value) {
		return call("logand", value, integer(isByte ? 0xFF : 0xFFFF));
	}

	private static JavaClass smallClass(Builder builder, JavaClasses classes, Primitive held) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		builder.made.superclass = classes.library(NUMBER);
		Primitive i = Primitive.INT;
		boolean isByte = held == Primitive.BYTE;
		LispSymbol tag = java.util.Objects.requireNonNull(JavaForms.boxTag(held));
		String parse = isByte ? "parseByte" : "parseShort";
		JavaEmitter box = (lowering, call) -> call("cons", call.argument(0), tag);
		JavaEmitter value = (lowering, call) -> call("car", call.self());
		return builder.field("MAX_VALUE", held, integer(isByte ? Byte.MAX_VALUE : Short.MAX_VALUE))
			.field("MIN_VALUE", held, integer(isByte ? Byte.MIN_VALUE : Short.MIN_VALUE))
			.field("SIZE", i, integer(isByte ? Byte.SIZE : Short.SIZE))
			.field("BYTES", i, integer(isByte ? Byte.BYTES : Short.BYTES))
			.statik(parse, held,
					(lowering, call) -> lowering.library(SUPPORT, parse, List.of(call.argument(0), integer(10))),
					string)
			.statik(parse, held, support(parse), string, i)
			.statik("valueOf", self,
					(lowering, call) -> call("cons",
							lowering.library(SUPPORT, parse, List.of(call.argument(0), integer(10))), tag),
					string)
			.statik("valueOf", self, box, held)
			.statik("toString", string, host("%decimal-piece"), held)
			.statik("compare", i, host("-"), held, held)
			.statik("hashCode", i, (lowering, call) -> call.argument(0), held)
			.statik("toUnsignedInt", i, unsigned(isByte), held)
			.statik("toUnsignedLong", Primitive.LONG, unsigned(isByte), held)
			.statik("compareUnsigned", i,
					(lowering, call) -> call("-", unsigned(isByte, call.argument(0)),
							unsigned(isByte, call.argument(1))),
					held, held)
			.statik("valueOf", self,
					(lowering, call) -> call("cons",
							lowering.library(SUPPORT, parse, List.of(call.argument(0), call.argument(1))), tag),
					string, i)
			.statik("decode", self,
					(lowering, call) -> call("cons",
							lowering.library(SUPPORT, isByte ? "decodeByte" : "decodeShort", operands(call)), tag),
					string)
			.method("compareTo", i,
					(lowering, call) -> call("-", call("car", call.self()), call("car", call.argument(0))), self)
			.method(isByte ? "byteValue" : "shortValue", held, value)
			.method("intValue", i, value)
			.method("longValue", Primitive.LONG, value)
			.method("floatValue", Primitive.FLOAT,
					(lowering, call) -> call("float", call("car", call.self()), new LispDouble(1.0)))
			.method("doubleValue", Primitive.DOUBLE,
					(lowering, call) -> call("float", call("car", call.self()), new LispDouble(1.0))).made;
	}

	/**
	 * {@code Float}: the float, a double holding a binary32, in a cons with
	 * {@code :float}.
	 */
	private static JavaClass floatClass(Builder builder, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		builder.made.superclass = classes.library(NUMBER);
		Primitive i = Primitive.INT;
		Primitive f = Primitive.FLOAT;
		Primitive b = Primitive.BOOLEAN;
		LispSymbol tag = java.util.Objects.requireNonNull(JavaForms.boxTag(f));
		JavaEmitter value = (lowering, call) -> call("car", call.self());
		return builder.field("MAX_VALUE", f, new LispDouble(Float.MAX_VALUE))
			.field("MIN_VALUE", f, new LispDouble(Float.MIN_VALUE))
			.field("MIN_NORMAL", f, new LispDouble(Float.MIN_NORMAL))
			.field("POSITIVE_INFINITY", f, runtimeCall("infinity", JavaForms.NIL))
			.field("NEGATIVE_INFINITY", f, runtimeCall("infinity", JavaForms.T))
			.field("NaN", f, runtimeCall("nan"))
			.field("MAX_EXPONENT", i, integer(Float.MAX_EXPONENT))
			.field("MIN_EXPONENT", i, integer(Float.MIN_EXPONENT))
			.field("SIZE", i, integer(Float.SIZE))
			.field("BYTES", i, integer(Float.BYTES))
			.statik("toHexString", string, support("hexStringOfFloat"), f)
			.statik("parseFloat", f, support("parseFloat"), string)
			.statik("valueOf", self,
					(lowering, call) -> call("cons", lowering.library(SUPPORT, "parseFloat", List.of(call.argument(0))),
							tag),
					string)
			.statik("valueOf", self, (lowering, call) -> call("cons", call.argument(0), tag), f)
			.statik("toString", string, (lowering, call) -> call("%single-text", call.argument(0)), f)
			.statik("compare", i, runtime("double-compare"), f, f)
			.statik("hashCode", i, runtime("float-bits"), f)
			.statik("floatToIntBits", i, runtime("float-bits"), f)
			.statik("floatToRawIntBits", i, runtime("float-bits"), f)
			.statik("intBitsToFloat", f, runtime("bits-float"), i)
			.statik("isNaN", b, runtime("nan-p"), f)
			.statik("isInfinite", b, runtime("infinite-p"), f)
			.statik("isFinite", b, JavaIntrinsics::finite, f)
			.statik("sum", f, (lowering, call) -> call("%single-float", call("+", call.argument(0), call.argument(1))),
					f, f)
			.statik("max", f, runtime("double-max"), f, f)
			.statik("min", f, runtime("double-min"), f, f)
			.method("isNaN", b, (lowering, call) -> runtimeCall("nan-p", call("car", call.self())))
			.method("isInfinite", b, (lowering, call) -> runtimeCall("infinite-p", call("car", call.self())))
			.method("compareTo", i,
					(lowering, call) -> runtimeCall("double-compare", call("car", call.self()),
							call("car", call.argument(0))),
					self)
			.method("floatValue", f, value)
			.method("doubleValue", Primitive.DOUBLE, value)
			.method("intValue", i, (lowering, call) -> runtimeCall("double-to-int", call("car", call.self())))
			.method("longValue", Primitive.LONG,
					(lowering, call) -> runtimeCall("double-to-long", call("car", call.self()))).made;
	}

	private static JavaClass booleanClass(Builder builder, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		Primitive i = Primitive.INT;
		Primitive b = Primitive.BOOLEAN;
		JavaEmitter compare = (lowering, call) -> {
			List<LispVal> operands = operands(call);
			return call("-", call("if", operands.get(0), integer(1), integer(0)),
					call("if", operands.get(1), integer(1), integer(0)));
		};
		return builder.field("TRUE", self, JavaForms.T)
			.field("FALSE", self, JavaForms.BOXED_FALSE)
			.statik("parseBoolean", b, runtime("parse-boolean"), string)
			// whether a system property is "true": none a target has is
			// (Support.property), so a name written as a constant is answered here
			.statik("getBoolean", b,
					(lowering,
							call) -> call.arguments().get(0).constant() instanceof String key
									&& !lowering.propertySet(key)
											? JavaForms.NIL
											: lowering.library(lowering.propertySet(null) ? SYSTEM_PROPERTIES : SUPPORT,
													"flag", operands(call)),
					string)
			.statik("valueOf", self, (lowering, call) -> JavaForms.boxedBoolean(call.argument(0)), b)
			.statik("valueOf", self,
					(lowering, call) -> JavaForms.boxedBoolean(runtimeCall("parse-boolean", call.argument(0))), string)
			.statik("toString", string,
					(lowering, call) -> call("if", call.argument(0), JavaForms.string("true"),
							JavaForms.string("false")),
					b)
			.statik("hashCode", i, (lowering, call) -> call("if", call.argument(0), integer(1231), integer(1237)), b)
			.statik("compare", i, compare, b, b)
			.statik("logicalAnd", b, host("and"), b, b)
			.statik("logicalOr", b, host("or"), b, b)
			.statik("logicalXor", b, (lowering, call) -> call("not", call("eq", call.argument(0), call.argument(1))), b,
					b)
			.method("booleanValue", b, (lowering, call) -> runtimeCall("unbox-boolean", call.self()))
			.method("compareTo", i,
					(lowering, call) -> call("-",
							call("if", runtimeCall("unbox-boolean", call.self()), integer(1), integer(0)),
							call("if", runtimeCall("unbox-boolean", call.argument(0)), integer(1), integer(0))),
					self).made;
	}

	private static JavaClass character(Builder builder, JavaClasses classes) {
		ClassType string = classes.libraryType(STRING);
		ClassType self = new ClassType(builder.made, List.of());
		Primitive i = Primitive.INT;
		Primitive c = Primitive.CHAR;
		Primitive b = Primitive.BOOLEAN;
		// a boxed char is a character, a char its code
		builder.field("MAX_VALUE", c, integer(0xFFFF))
			.field("MIN_VALUE", c, integer(0))
			.statik("valueOf", self, (lowering, call) -> call("code-char", call.argument(0)), c)
			.statik("toString", string, runtime("char-string"), c)
			.statik("compare", i, host("-"), c, c)
			.statik("hashCode", i, (lowering, call) -> call.argument(0), c)
			.statik("getNumericValue", i, runtime("numeric-value"), c)
			.statik("digit", i, runtime("digit"), c, i)
			.statik("forDigit", c, runtime("for-digit"), i, i)
			.statik("toUpperCase", c, runtime("char-upcase"), c)
			.statik("toLowerCase", c, runtime("char-downcase"), c)
			.statik("toTitleCase", c, runtime("char-titlecase"), c)
			.method("compareTo", i,
					(lowering, call) -> call("-", call("char-code", call.self()), call("char-code", call.argument(0))),
					self)
			.method("charValue", c, (lowering, call) -> call("char-code", call.self()));
		for (Primitive unit : List.of(c, i)) {
			for (String test : List.of("isWhitespace", "isSpaceChar")) {
				String name = "char-"
						+ test.substring(2).replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase(java.util.Locale.ROOT)
						+ "-p";
				builder.statik(test, b, runtime(name), unit);
			}
			// the predicates the Unicode tables answer, each by its bit there
			// (regex.lisp)
			List<String> tabled = List.of("isAlphabetic", "isLowerCase", "isUpperCase", "isTitleCase", "isIdeographic",
					"isDigit", "isLetter", "isLetterOrDigit", "isDefined", "isMirrored", "isJavaIdentifierStart",
					"isJavaIdentifierPart", "isUnicodeIdentifierStart", "isUnicodeIdentifierPart",
					"isIdentifierIgnorable");
			for (int bit = 0; bit < tabled.size(); bit++) {
				LispVal mask = integer(1L << bit);
				builder.statik(tabled.get(bit), b, (lowering, call) -> runtimeCall("char-is", call.argument(0), mask),
						unit);
			}
			builder
				.statik("isISOControl", b, (lowering, call) -> runtimeCall("char-iso-control-p", call.argument(0)),
						unit)
				.statik("getType", i, runtime("char-type"), unit);
		}
		List<String> pictured = List.of("isEmoji", "isEmojiPresentation", "isEmojiModifier", "isEmojiModifierBase",
				"isEmojiComponent", "isExtendedPictographic");
		for (int bit = 0; bit < pictured.size(); bit++) {
			LispVal mask = integer(1L << (18 + bit));
			builder.statik(pictured.get(bit), b, (lowering, call) -> runtimeCall("char-is", call.argument(0), mask), i);
		}
		// the general categories, as getType numbers them
		List<String> categories = List.of("UNASSIGNED", "UPPERCASE_LETTER", "LOWERCASE_LETTER", "TITLECASE_LETTER",
				"MODIFIER_LETTER", "OTHER_LETTER", "NON_SPACING_MARK", "ENCLOSING_MARK", "COMBINING_SPACING_MARK",
				"DECIMAL_DIGIT_NUMBER", "LETTER_NUMBER", "OTHER_NUMBER", "SPACE_SEPARATOR", "LINE_SEPARATOR",
				"PARAGRAPH_SEPARATOR", "CONTROL", "FORMAT", "", "PRIVATE_USE", "SURROGATE", "DASH_PUNCTUATION",
				"START_PUNCTUATION", "END_PUNCTUATION", "CONNECTOR_PUNCTUATION", "OTHER_PUNCTUATION", "MATH_SYMBOL",
				"CURRENCY_SYMBOL", "MODIFIER_SYMBOL", "OTHER_SYMBOL", "INITIAL_QUOTE_PUNCTUATION",
				"FINAL_QUOTE_PUNCTUATION");
		for (int number = 0; number < categories.size(); number++) {
			if (!categories.get(number).isEmpty()) {
				builder.field(categories.get(number), Primitive.BYTE, integer(number));
			}
		}
		// a code point and the two units of one outside the first plane
		builder.field("MIN_RADIX", i, integer(2))
			.field("MAX_RADIX", i, integer(36))
			.field("SIZE", i, integer(16))
			.field("BYTES", i, integer(2))
			.field("MIN_CODE_POINT", i, integer(0))
			.field("MAX_CODE_POINT", i, integer(0x10FFFF))
			.field("MIN_SUPPLEMENTARY_CODE_POINT", i, integer(0x10000))
			.field("MIN_HIGH_SURROGATE", c, integer(0xD800))
			.field("MAX_HIGH_SURROGATE", c, integer(0xDBFF))
			.field("MIN_LOW_SURROGATE", c, integer(0xDC00))
			.field("MAX_LOW_SURROGATE", c, integer(0xDFFF))
			.field("MIN_SURROGATE", c, integer(0xD800))
			.field("MAX_SURROGATE", c, integer(0xDFFF))
			.statik("toString", string,
					(lowering, call) -> runtimeCall("char-string", runtimeCall("code-point", call.argument(0))), i)
			.statik("toChars", new ArrayType(c), units(runtime("code-point-chars")), i)
			.statik("toChars", i, units(support("toChars")), i, new ArrayType(c), i)
			.statik("codePointAt", i, support("codePointAt"), new ArrayType(c), i)
			.statik("reverseBytes", c,
					(lowering, call) -> once(lowering, call.argument(0),
							code -> call("logior", call("ash", call("logand", code, integer(0xFF)), integer(8)),
									call("ash", code, integer(-8)))),
					c)
			.statik("charCount", i,
					(lowering, call) -> call("if", call(">=", call.argument(0), integer(0x10000)), integer(2),
							integer(1)),
					i)
			.statik("isValidCodePoint", b, (lowering, call) -> between(call.argument(0), 0, 0x10FFFF), i)
			.statik("isBmpCodePoint", b, (lowering, call) -> between(call.argument(0), 0, 0xFFFF), i)
			.statik("isSupplementaryCodePoint", b, (lowering, call) -> between(call.argument(0), 0x10000, 0x10FFFF), i)
			.statik("isHighSurrogate", b, (lowering, call) -> between(call.argument(0), 0xD800, 0xDBFF), c)
			.statik("isLowSurrogate", b, (lowering, call) -> between(call.argument(0), 0xDC00, 0xDFFF), c)
			.statik("isSurrogate", b, (lowering, call) -> between(call.argument(0), 0xD800, 0xDFFF), c)
			.statik("isSurrogatePair", b,
					(lowering, call) -> call("and", between(call.argument(0), 0xD800, 0xDBFF),
							between(call.argument(1), 0xDC00, 0xDFFF)),
					c, c)
			.statik("toCodePoint", i,
					(lowering, call) -> call("+", call("ash", call.argument(0), integer(10)), call.argument(1),
							integer(0x10000 - (0xD800 << 10) - 0xDC00)),
					c, c)
			.statik("highSurrogate", c,
					units((lowering, call) -> call("+", integer(0xD800 - (0x10000 >> 10)),
							call("ash", call.argument(0), integer(-10)))),
					i)
			.statik("lowSurrogate", c,
					units((lowering, call) -> call("+", integer(0xDC00),
							call("logand", call.argument(0), integer(0x3FF)))),
					i)
			.statik("getNumericValue", i, runtime("numeric-value"), i)
			.statik("digit", i, runtime("digit"), i, i)
			.statik("toUpperCase", i, runtime("char-upcase"), i)
			.statik("toLowerCase", i, runtime("char-downcase"), i)
			.statik("toTitleCase", i, runtime("char-titlecase"), i);
		return builder.made;
	}

	/** Whether a number is one of a range, both ends in it: the number is read once. */
	private static LispVal between(LispVal number, int least, int most) {
		return call("<=", integer(least), number, integer(most));
	}

	/**
	 * {@code Math.floorDiv}: the floored quotient wrapped to its type, each operand
	 * asserted of its own as an operator's are ({@link JavaForms#known}).
	 */
	private static LispVal floorDiv(Primitive type, Primitive divisor, JavaEmitter.Invocation call) {
		return JavaForms.wrap(type, call("values",
				call("floor", JavaForms.known(type, call.argument(0)), JavaForms.known(divisor, call.argument(1)))));
	}

	private static JavaClass math(Builder builder) {
		Primitive i = Primitive.INT;
		Primitive l = Primitive.LONG;
		Primitive f = Primitive.FLOAT;
		Primitive d = Primitive.DOUBLE;
		builder.field("PI", d, new LispDouble(Math.PI))
			.field("E", d, new LispDouble(Math.E))
			.statik("pow", d, strict("pow"), d, d)
			.statik("atan2", d, strict("atan2"), d, d)
			.statik("hypot", d, strict("hypot"), d, d)
			.statik("abs", i, (lowering, call) -> JavaForms.wrap(i, call("abs", call.argument(0))), i)
			.statik("abs", l, (lowering, call) -> JavaForms.wrap(l, call("abs", call.argument(0))), l)
			.statik("abs", d, host("abs"), d)
			.statik("abs", f, host("abs"), f)
			.statik("round", l, runtime("round"), d)
			.statik("round", i,
					(lowering, call) -> call("max", integer(Integer.MIN_VALUE),
							call("min", integer(Integer.MAX_VALUE), runtimeCall("round", call.argument(0)))),
					f)
			.statik("signum", f, strict("signum"), f)
			.statik("random", d, (lowering, call) -> call("random", new LispDouble(1.0)))
			.statik("toRadians", d,
					(lowering, call) -> call("*", call.argument(0), new LispDouble(0.017453292519943295)), d)
			.statik("toDegrees", d, (lowering, call) -> call("*", call.argument(0), new LispDouble(57.29577951308232)),
					d)
			.statik("floorDiv", i, (lowering, call) -> floorDiv(i, i, call), i, i)
			.statik("floorDiv", l, (lowering, call) -> floorDiv(l, l, call), l, l)
			.statik("floorMod", i, host("mod"), i, i)
			.statik("floorMod", l, host("mod"), l, l);
		for (String name : List.of("sqrt", "cbrt", "floor", "ceil", "rint", "exp", "log", "log10", "sin", "cos", "tan",
				"asin", "acos", "atan", "sinh", "cosh", "tanh", "signum", "log1p", "expm1")) {
			builder.statik(name, d, strict(name), d);
		}
		for (String name : List.of("max", "min")) {
			for (Primitive type : List.of(i, l)) {
				builder.statik(name, type, host(name), type, type);
			}
			builder.statik(name, f, runtime("double-" + name), f, f);
			builder.statik(name, d, runtime("double-" + name), d, d);
		}
		for (String name : List.of("addExact", "subtractExact", "multiplyExact")) {
			builder.statik(name, i, support(name), i, i).statik(name, l, support(name + "Long"), l, l);
		}
		builder.statik("negateExact", i, support("negateExact"), i).statik("toIntExact", i, support("toIntExact"), l);
		for (String name : List.of("absExact", "incrementExact", "decrementExact")) {
			builder.statik(name, i, support(name), i).statik(name, l, support(name + "Long"), l);
		}
		for (String name : List.of("divideExact", "floorDivExact", "ceilDivExact")) {
			builder.statik(name, i, support(name), i, i).statik(name, l, support(name + "Long"), l, l);
		}
		builder.statik("negateExact", l, support("negateExactLong"), l)
			.statik("multiplyExact", l, support("multiplyExactLong"), l, i)
			.statik("clamp", i, support("clamp"), l, i, i)
			.statik("clamp", l, support("clampLong"), l, l, l)
			.statik("clamp", d, support("clampDouble"), d, d, d)
			.statik("clamp", f, support("clampFloat"), f, f, f)
			.field("TAU", d, new LispDouble(Math.TAU))
			.statik("multiplyFull", l, host("*"), i, i)
			.statik("multiplyHigh", l,
					(lowering, call) -> call("ash", call("*", call.argument(0), call.argument(1)), integer(-64)), l, l)
			.statik("unsignedMultiplyHigh", l, (lowering, call) -> {
				LispVal mask = integer(java.math.BigInteger.ONE.shiftLeft(64).subtract(java.math.BigInteger.ONE));
				return JavaForms.wrap(l, call("ash",
						call("*", call("logand", call.argument(0), mask), call("logand", call.argument(1), mask)),
						integer(-64)));
			}, l, l)
			.statik("IEEEremainder", d, strict("ieee-remainder"), d, d)
			.statik("copySign", d, strict("copy-sign"), d, d)
			.statik("copySign", f, strict("copy-sign"), f, f)
			.statik("getExponent", i, strict("get-exponent"), d)
			.statik("getExponent", i, runtime("float-exponent"), f)
			.statik("nextAfter", d,
					(lowering, call) -> runtimeCall("next-after", call.argument(0), call.argument(1), JavaForms.T), d,
					d)
			.statik("nextAfter", f,
					(lowering, call) -> runtimeCall("next-after", call.argument(0), call.argument(1), JavaForms.NIL), f,
					d);
		// a quotient rounded toward an infinity, and what is left of it
		for (List<Primitive> operands : List.of(List.of(i, i), List.of(l, i), List.of(l, l))) {
			Primitive wide = operands.get(0);
			Primitive divisor = operands.get(1);
			if (divisor != wide) {
				builder.statik("floorDiv", wide, (lowering, call) -> floorDiv(wide, divisor, call), wide, divisor)
					.statik("floorMod", divisor, host("mod"), wide, divisor);
			}
			builder
				.statik("ceilDiv", wide,
						(lowering, call) -> JavaForms.wrap(wide,
								call("values", call("ceiling", call.argument(0), call.argument(1)))),
						wide, divisor)
				.statik("ceilMod", divisor, runtime("ceil-mod"), wide, divisor);
		}
		// over the bits: a double's and a float's, the float rounded as one
		for (Primitive type : List.of(d, f)) {
			LispVal wide = type == d ? JavaForms.T : JavaForms.NIL;
			builder.statik("ulp", type, (lowering, call) -> runtimeCall("ulp", call.argument(0), wide), type)
				.statik("nextUp", type, (lowering, call) -> runtimeCall("next", call.argument(0), JavaForms.T, wide),
						type)
				.statik("nextDown", type,
						(lowering, call) -> runtimeCall("next", call.argument(0), JavaForms.NIL, wide), type)
				.statik("fma", type,
						(lowering, call) -> runtimeCall("fma", call.argument(0), call.argument(1), call.argument(2),
								wide),
						type, type, type)
				.statik("scalb", type,
						(lowering, call) -> runtimeCall("scalb", call.argument(0), call.argument(1), wide), type, i);
		}
		return builder.made;
	}

	/** The host's stream a standard stream writes to: the error stream or the output. */
	private static LispVal standard(LispVal error) {
		return call("if", error, cl("*error-output*"), OUT);
	}

	// ---- the native members of the library's Java source

	/**
	 * The {@code native} members of the library's Java source, by class, name and erased
	 * parameter types: what Java cannot say, or says slowly, over the value model.
	 */
	private static final Map<String, JavaEmitter> NATIVES = natives();

	private static Map<String, JavaEmitter> natives() {
		Map<String, JavaEmitter> natives = new HashMap<>();
		String arrays = "java.util.Arrays.";
		// an array of references is an untyped vector whatever its element type
		natives.put(arrays + "newArray(Object[],int)",
				(lowering, call) -> lowering.arrayLike(call("make-array", runtimeCall("array-length", call.argument(1)),
						new LispSymbol(":INITIAL-ELEMENT"), JavaForms.NIL), call.argument(0)));
		natives.put(arrays + "sortRange(int[],int,int)", runtime("sort-ints"));
		natives.put("java.util.Objects.requireNonNull(Object)",
				(lowering, call) -> call("or", call.argument(0), JavaForms.runtimeCall("npe")));
		natives.put(arrays + "sortRange(long[],int,int)", runtime("sort-numbers"));
		natives.put(arrays + "sortRange(double[],int,int)", runtime("sort-doubles"));
		natives.put(arrays + "sortRange(char[],int,int)", runtime("sort-numbers"));
		natives.put(SPLIT_OVERRIDDEN, (lowering, call) -> lowering.sourceGives("java.util.Collection", "spliterator")
				? JavaForms.T : JavaForms.NIL);
		// a source's stream is the one it is given but where the program asks a stream
		// for its spliterator
		for (String kind : List.of("ObjectFlow", "IntFlow", "LongFlow", "DoubleFlow")) {
			String flow = "rontolisp.internal." + kind;
			natives.put(flow + ".told(" + flow + ",int)", (lowering, call) -> lowering.reaches(SPLIT_ASKED)
					? lowering.library(flow, "marked", operands(call)) : call.argument(0));
		}
		// a list of List.of's kind that holds nulls, made by a class of java.util the
		// streams' package cannot name
		natives.put("rontolisp.internal.Flow.listed(Object[])", (lowering, call) -> lowering
			.library("java.util.ImmutableCollections", "listed", List.of(call.argument(0))));
		// the collector of a soft assertion: a slot of AssertJ's AbstractAssert that only
		// a program making soft assertions has
		natives.put("rontolisp.internal.Soft.collector0(Object)",
				(lowering, call) -> list(JavaLowering.COLLECTOR, call.argument(0)));
		natives.put("rontolisp.internal.Soft.collect0(Object,Object)",
				(lowering, call) -> call("setf", list(JavaLowering.COLLECTOR, call.argument(0)), call.argument(1)));
		// where in a run's own files a throwable was made: a slot of Throwable only a run
		// of tests has, the frames its marks name, and the functions of the program's
		// assertion classes running; outside a run, no mark
		String where = "rontolisp.internal.Where.";
		natives.put(where + "at(Throwable)", (lowering, call) -> lowering.testRun()
				? list(JavaLowering.THROWN_MARK, call.argument(0)) : call("progn", call.argument(0), integer(0)));
		natives.put(where + "frame(int)", (lowering, call) -> lowering.testRun()
				? list(JavaLowering.TEST_FRAME, call.argument(0)) : call("progn", call.argument(0), JavaForms.NIL));
		natives.put(where + "mark(Throwable,int)",
				(lowering, call) -> lowering.testRun()
						? call("setf", list(JavaLowering.THROWN_MARK, call.argument(0)), call.argument(1))
						: call("progn", call.argument(0), call.argument(1), JavaForms.NIL));
		natives.put(where + "checks()", (lowering, call) -> lowering.testChecks());
		natives.put(where + "calling()", (lowering, call) -> lowering.mockMark());
		natives.put("java.lang.StackWalker.launched0()", (lowering, call) -> lowering.launchedMain());
		natives
			.put("java.lang.Throwable.frames0(Throwable)",
					(lowering, call) -> lowering.testRun()
							? lowering.library("rontolisp.internal.Where",
									lowering.softProxies() ? "framesKept" : "frames", List.of(call.argument(0)))
							: call("progn", call.argument(0), JavaForms.NIL));
		natives.put("rontolisp.internal.Where.stored(Throwable)", (lowering, call) -> lowering.softProxies()
				? list(JavaLowering.THROWN_FRAMES, call.argument(0)) : JavaForms.NIL);
		natives.put("rontolisp.internal.Where.store0(Throwable,StackTraceElement[])",
				(lowering, call) -> lowering.softProxies()
						? call("setf", list(JavaLowering.THROWN_FRAMES, call.argument(0)), call.argument(1))
						: call("progn", call.argument(0), call.argument(1), JavaForms.NIL));
		natives.put(where + "checkFrame(Object)", (lowering, call) -> call("car", call.argument(0)));
		natives.put(where + "checkCalled(Object)", (lowering, call) -> call("cadr", call.argument(0)));
		natives.put(where + "outerChecks(Object)", (lowering, call) -> call("cddr", call.argument(0)));
		// a Lisp list, vector and hash table as the views of them a program Common Lisp
		// calls is handed, and what Java hands Common Lisp
		String lisp = "rontolisp.internal.LispValues.";
		natives.put(lisp + "cell(Object)", runtime("cell-p"));
		natives.put(lisp + "first(Object)", (lowering, call) -> call("car", call.argument(0)));
		natives.put(lisp + "number(Object)", (lowering, call) -> call("car", call.argument(0)));
		natives.put(lisp + "rest(Object)", (lowering, call) -> call("cdr", call.argument(0)));
		natives.put(lisp + "setFirst(Object,Object)",
				(lowering, call) -> call("rplaca", call.argument(0), call.argument(1)));
		natives.put(lisp + "setRest(Object,Object)",
				(lowering, call) -> call("rplacd", call.argument(0), call.argument(1)));
		natives.put(lisp + "cons(Object,Object)", (lowering, call) -> call("cons", call.argument(0), call.argument(1)));
		natives.put(lisp + "table(Object)", (lowering, call) -> call("hash-table-p", call.argument(0)));
		natives.put(lisp + "newTable()",
				(lowering, call) -> call("make-hash-table", new LispSymbol(":TEST"), quote(new LispSymbol("EQUAL"))));
		natives.put(lisp + "count(Object)", (lowering, call) -> call("hash-table-count", call.argument(0)));
		natives.put(lisp + "has(Object,Object)",
				(lowering, call) -> call("nth-value", integer(1), call("gethash", call.argument(1), call.argument(0))));
		natives.put(lisp + "lookup(Object,Object)",
				(lowering, call) -> call("values", call("gethash", call.argument(1), call.argument(0))));
		natives.put(lisp + "store(Object,Object,Object)", (lowering, call) -> call("setf",
				call("gethash", call.argument(1), call.argument(0)), call.argument(2)));
		natives.put(lisp + "drop(Object,Object)",
				(lowering, call) -> call("remhash", call.argument(1), call.argument(0)));
		natives.put(lisp + "empty(Object)", (lowering, call) -> call("clrhash", call.argument(0)));
		natives.put(lisp + "keys(Object)", runtime("table-keys"));
		natives.put(lisp + "text(Object)", (lowering, call) -> call("stringp", call.argument(0)));
		natives.put(lisp + "vector(Object)", runtime("vector-p"));
		natives.put(lisp + "length(Object)", (lowering, call) -> call("length", call.argument(0)));
		natives.put(lisp + "at(Object,int)", (lowering, call) -> call("aref", call.argument(0), call.argument(1)));
		natives.put(lisp + "setAt(Object,int,Object)",
				(lowering, call) -> call("setf", call("aref", call.argument(0), call.argument(1)), call.argument(2)));
		natives.put(lisp + "string(Object)", runtime("lisp-string"));
		natives.put("rontolisp.internal.Support.copy(Object)",
				(lowering, call) -> call("copy-structure", call.argument(0)));
		natives.put("rontolisp.internal.Support.readDouble(String)", runtime("read-double"));
		natives.put("rontolisp.internal.Support.utf8(String)", (lowering, call) -> utf8(lowering, call.argument(0)));
		// the constants an enum's class object holds for a set or a map made over it
		natives.put("rontolisp.internal.Support.universe(Class)",
				(lowering, call) -> lowering.library("java.lang.Class", "universe", List.of(call.argument(0))));
		natives.put("rontolisp.internal.Support.utf8String(byte[],int,int)", runtime("utf8-string"));
		// the host's environment, each NAME=value
		natives.put("rontolisp.internal.Environment.environ0()",
				(lowering, call) -> call("coerce", call("%host-environ"), list(cl("quote"), cl("vector"))));
		// the standard streams: the host's, which are streams of characters
		natives.put("java.io.StandardOutput.write0(boolean,String)",
				(lowering, call) -> call("write-string", call.argument(1), standard(call.argument(0))));
		natives.put(HALVES, (lowering, call) -> lowering.halvesPairs() ? JavaForms.T : JavaForms.NIL);
		natives.put(ASKED, (lowering, call) -> lowering.comparisonsTold() ? JavaForms.T : JavaForms.NIL);
		natives.put("java.io.StandardOutput.text0(boolean,String,boolean)",
				(lowering, call) -> call("write-string",
						runtimeCall("written", call.argument(1), call.argument(2), call.argument(0)),
						standard(call.argument(0))));
		natives.put("java.io.StandardOutput.put0(boolean,int)", (lowering, call) -> call("write-char",
				call("code-char", call.argument(1)), standard(call.argument(0))));
		natives.put("java.io.StandardOutput.octet0(boolean,int)", runtime("standard-octet"));
		natives.put("java.io.StandardOutput.octets0(boolean,byte[],int,int)", runtime("standard-octets"));
		natives.put("java.io.StandardOutput.flush0(boolean)",
				(lowering, call) -> call("finish-output", standard(call.argument(0))));
		natives.put("java.io.StandardInput.read0()", runtime("read-character"));
		natives.put("java.io.StandardInput.octet0()", runtime("standard-input-octet"));
		natives.put("java.io.StandardInput.line0()", runtime("readln"));
		natives.put("java.io.StandardInput.ready0()", runtime("input-ready"));
		natives.put("java.io.StandardInput.more0(int)", runtime("input-more"));
		// the host's file system: a file opened is a stream of octets of the host's
		String disk = "rontolisp.internal.Disk.";
		natives.put(disk + "stat(String,boolean)", runtime("file-stat"));
		natives.put(disk + "setTimes(String,boolean,Long,Long)", runtime("file-set-times"));
		natives.put(disk + "modes()", runtime("file-modes"));
		natives.put(disk + "access(String,int)", runtime("file-access"));
		natives.put(disk + "space(String,int)", runtime("file-space"));
		natives.put(disk + "setMode(String,int)", runtime("file-set-mode"));
		natives.put(disk + "make(String,int,boolean)", runtime("file-make"));
		natives.put(disk + "unix(String,boolean)", runtime("file-unix"));
		natives.put(disk + "owners(String,boolean)", runtime("file-owners"));
		natives.put(disk + "setOwner(String,boolean,int,int)", runtime("file-set-owner"));
		natives.put(disk + "open(String,int)", runtime("file-open"));
		natives.put(disk + "read(Object)", runtime("file-read-byte"));
		natives.put(disk + "read(Object,byte[],int,int)", runtime("file-read"));
		natives.put(disk + "write(Object,int)", runtime("file-write-byte"));
		natives.put(disk + "write(Object,byte[],int,int)", runtime("file-write"));
		natives.put(disk + "close(Object)", runtime("file-close"));
		natives.put(disk + "position(Object)", runtime("file-position"));
		natives.put(disk + "seek(Object,long)", runtime("file-seek"));
		natives.put(disk + "length(Object)", runtime("file-length"));
		natives.put(disk + "names(String)", runtime("file-names"));
		natives.put(disk + "makeDirectories(String)", runtime("file-make-directories"));
		natives.put(disk + "delete(String)", runtime("file-delete"));
		natives.put(disk + "rename(String,String)", runtime("file-rename"));
		natives.put(disk + "readLink(String)", runtime("file-read-link"));
		natives.put(disk + "link(String,String)", runtime("file-link"));
		natives.put(disk + "hardLink(String,String)", runtime("file-hard-link"));
		natives.put(disk + "workingDirectory()", runtime("file-working-directory"));
		natives.put(disk + "real(String)", runtime("file-real"));
		// what a class object holds of its class: the lowering's functions
		natives.put("java.lang.Class.test0(Object,Object,Class)",
				(lowering, call) -> lowering.classReflection(call, 51));
		natives.put("java.lang.Class.structureClass0(Object)", (lowering, call) -> lowering.classReflection(call, 52));
		natives.put("java.lang.Class.constants0(Object)",
				(lowering, call) -> lowering.madeCall(call("funcall", call.argument(0))));
		natives.put("java.lang.Class.methods0(Class)", (lowering, call) -> lowering.classReflection(call, 57));
		natives.put("java.lang.Class.unregistered(Class,String,int,int,String)",
				(lowering, call) -> lowering.classUnregistered(call));
		natives.put("java.lang.Class.unregisteredName(String,int)",
				(lowering, call) -> lowering.classUnregisteredName(call));
		natives.put("java.lang.Class.method0(Class,String,int)",
				(lowering, call) -> lowering.library("java.lang.reflect.Method", "declared",
						List.of(call.argument(0), call.argument(1), call.argument(2))));
		// a class by its name, a class's annotations and its constructor of no parameter:
		// the lowering's functions over the class objects it made
		natives.put("java.lang.Class.named0(String)", (lowering, call) -> lowering.classReflection(call, 0));
		natives.put("java.lang.Class.initialize0(Class)", (lowering, call) -> lowering.classReflection(call, 1));
		natives.put("java.lang.Class.annotation0(Class,Class,boolean)",
				(lowering, call) -> lowering.classReflection(call, 2));
		natives.put("java.lang.Class.constructor0(Class)", (lowering, call) -> lowering.classReflection(call, 3));
		natives.put("java.lang.reflect.Constructor.make0(Object)",
				(lowering, call) -> lowering.memberCall(call("funcall", call.argument(0))));
		// a constructor of a class of the JDK: the lowering's function of a number, told
		// the constructor's use and the count of its parameters
		natives.put("java.lang.reflect.Constructor.makes0(int,int)", (lowering, call) -> {
			LispSymbol use = new LispSymbol("%bk");
			LispSymbol arguments = new LispSymbol("%ba");
			LispSymbol through = new LispSymbol("%jdk-methods");
			return list(cl("let"), list(list(use, call.argument(0))),
					call("if", call("eql", call.argument(1), integer(0)),
							list(cl("lambda"), JavaForms.NIL, list(through, use, JavaForms.NIL, JavaForms.NIL)),
							list(cl("lambda"), list(arguments), list(through, use, JavaForms.NIL, arguments))));
		});
		natives.put("java.lang.reflect.Constructor.make1(Object,Object[])",
				(lowering, call) -> lowering.classReflection(call, 19));
		natives.put("java.lang.reflect.Constructor.raise0(Throwable)",
				(lowering, call) -> lowering.classReflection(call, 16));
		natives.put("java.lang.reflect.Constructor.newInstance(Object[])",
				(lowering, call) -> lowering.classReflection(call, 4));
		// a method of no parameter and a field by a name, and what uses one: told the
		// class using it
		natives.put("java.lang.Class.declaredMethod0(Class,String)",
				(lowering, call) -> lowering.classReflection(call, 5));
		natives.put("java.lang.Class.declaredField0(Class,String)",
				(lowering, call) -> lowering.classReflection(call, 6));
		natives.put("java.lang.reflect.Method.invoke(Object,Object[])",
				(lowering, call) -> lowering.classReflection(call, 7));
		natives.put("java.lang.reflect.Field.get(Object)", (lowering, call) -> lowering.classReflection(call, 8));
		natives.put("java.lang.reflect.Field.set(Object,Object)",
				(lowering, call) -> lowering.classReflection(call, 11));
		// the typed reads and writes, each told its primitive type by its place in this
		// list
		List<String> primitives = List.of("Boolean", "Byte", "Char", "Short", "Int", "Long", "Float", "Double");
		for (int i = 0; i < primitives.size(); i++) {
			String kind = primitives.get(i);
			String type = kind.equals("Int") ? "int" : kind.toLowerCase(java.util.Locale.ROOT);
			int read = 20 + i;
			int written = 30 + i;
			natives.put("java.lang.reflect.Field.get" + kind + "(Object)",
					(lowering, call) -> lowering.classReflection(call, read));
			natives.put("java.lang.reflect.Field.set" + kind + "(Object," + type + ")",
					(lowering, call) -> lowering.classReflection(call, written));
		}
		// a member's function: of a value and NIL whether it is one it can be used on, of
		// the arguments (T for a read) its use, of a list of a value a field written
		natives.put("java.lang.reflect.AccessibleObject.test0(Object,Object)", (lowering, call) -> lowering
			.madeCall(call("funcall", call.argument(0), call.argument(1), JavaForms.NIL)));
		natives.put("java.lang.reflect.AccessibleObject.use0(Object,Object,Object[])", (lowering, call) -> lowering
			.memberCall(
					call("funcall", call.argument(0), call.argument(1), call("or", call.argument(2), JavaForms.T))));
		natives.put("java.lang.reflect.AccessibleObject.write0(Object,Object,Object)", (lowering, call) -> lowering
			.memberCall(call("funcall", call.argument(0), call.argument(1), call("list", call.argument(2)))));
		// a member of a class of the JDK: the lowering's functions of a number, told its
		// class's test and its use
		for (String kind : List.of("calls0", "reads0")) {
			LispSymbol through = new LispSymbol(kind.equals("calls0") ? "%jdk-methods" : "%jdk-fields");
			natives.put("java.lang.reflect.AccessibleObject." + kind + "(int,int)", (lowering, call) -> {
				LispSymbol test = new LispSymbol("%bt");
				LispSymbol use = new LispSymbol("%bk");
				LispSymbol value = new LispSymbol("%bv");
				LispSymbol arguments = new LispSymbol("%ba");
				return list(cl("let"), list(list(test, call.argument(0)), list(use, call.argument(1))),
						list(cl("lambda"), list(value, arguments),
								call("if", arguments, list(through, use, value, arguments),
										list(new LispSymbol("%jdk-tests"), test, value))));
			});
		}
		// a member of a library's class whose line of the members' text tells its use:
		// the lowering's function over the class objects, told the class and the use
		natives.put("java.lang.reflect.AccessibleObject.uses0(Class,int)",
				(lowering, call) -> list(new LispSymbol("%class-uses"), call.argument(0), call.argument(1)));
		// the members of a class in full, a class's modifiers and an instance of its
		// constructor of no parameter
		natives.put("java.lang.Class.members0(Class,int)", (lowering, call) -> lowering.classReflection(call, 9));
		natives.put("java.lang.Class.copied0(java.lang.reflect.Method)",
				(lowering, call) -> lowering.library("java.lang.reflect.Method", "copied", List.of(call.argument(0))));
		natives.put("java.lang.Class.methodsTyped0()", (lowering, call) -> lowering.classReflection(call, 18));
		natives.put("java.lang.Class.constructorsTyped0()", (lowering, call) -> lowering.classReflection(call, 12));
		natives.put("java.lang.reflect.Executable.converted0(Class[],Object[])",
				(lowering, call) -> lowering.classReflection(call, 17));
		natives.put("java.lang.Class.getModifiers()", (lowering, call) -> lowering.classReflection(call, 14));
		natives.put("java.lang.Class.isSealed()", (lowering, call) -> lowering.classReflection(call, 58));
		natives.put("java.lang.Class.newInstance()", (lowering, call) -> lowering.classReflection(call, 15));
		// the generic signatures, the annotations of a class and of its members, a
		// record's
		// components, what a compiler keeps of a parameter, a package's annotations: the
		// lowering's functions over the class objects it made
		for (String owner : List.of("java.lang.Class", "java.lang.reflect.Types")) {
			natives.put(owner + ".generic0(Class,Object,int,Object)",
					(lowering, call) -> lowering.classReflection(call, 40));
		}
		for (String owner : List.of("java.lang.Class", "java.lang.reflect.AccessibleObject")) {
			natives.put(owner + ".annotations0(Class,Object,int)",
					(lowering, call) -> lowering.classReflection(call, 41));
		}
		natives.put("java.lang.Class.components0(Class)", (lowering, call) -> lowering.classReflection(call, 42));
		natives.put("java.lang.Class.declaredClasses0(Class)", (lowering, call) -> lowering.classReflection(call, 48));
		natives.put("java.lang.reflect.Method.defaultValue0(Class,String)",
				(lowering, call) -> lowering.classReflection(call, 49));
		natives.put("java.lang.Class.enclosing0(Class)", (lowering, call) -> lowering.classReflection(call, 50));
		natives.put("java.lang.reflect.Executable.parameters0(Class,Object)",
				(lowering, call) -> lowering.classReflection(call, 43));
		natives.put("java.lang.Package.annotations0(String)", (lowering, call) -> lowering.classReflection(call, 44));
		natives.put("rontolisp.internal.AnnotatedTypes.annotated0(Class,Object,int)",
				(lowering, call) -> lowering.classReflection(call, 45));
		natives.put("java.lang.reflect.Types.variableAnnotations0(Class,Object,int)",
				(lowering, call) -> lowering.classReflection(call, 46));
		// the names of a class's instance fields alone, which no member table makes
		natives.put("rontolisp.internal.Introspected.fieldNames0(Class)",
				(lowering, call) -> lowering.classReflection(call, 47));
		// the proxy class of a list of interfaces, whether a class is one and a proxy's
		// handler: what the lowering knows of the proxy classes it wrote, nothing in a
		// program that has none; and whether an interface is sealed, which a list refused
		// by name is refused for first
		natives.put("java.lang.reflect.Proxy.proxy0(Class[],java.lang.reflect.InvocationHandler,int)",
				(lowering, call) -> lowering.classReflection(call, 53));
		natives.put("java.lang.reflect.Proxy.proxied0(Class)", (lowering, call) -> lowering.classReflection(call, 54));
		natives.put("java.lang.reflect.Proxy.sealed0(Class)", (lowering, call) -> lowering.classReflection(call, 55));
		natives.put("java.lang.reflect.Proxy.handler0(Object)", (lowering, call) -> lowering.classReflection(call, 56));
		// an instance of the class written for the mocks of a type, that class, and what
		// makes a mock a copy of an object
		String mocking = "rontolisp.internal.Mocking.";
		natives.put(mocking + "mock0(Class)", (lowering, call) -> lowering.classReflection(call, 59));
		natives.put(mocking + "type0(Class)", (lowering, call) -> lowering.classReflection(call, 60));
		natives.put(mocking + "fields0(Class,Object,Object)", (lowering, call) -> lowering.classReflection(call, 61));
		natives.put(mocking + "bound0(Class,boolean)", (lowering, call) -> lowering.classReflection(call, 62));
		// the class written under an assertion class a program's own AssertJ makes softly
		natives.put("org.assertj.core.api.SoftProxies.class0(Class)",
				(lowering, call) -> lowering.classReflection(call, 63));
		arrays(natives);
		nativesB(natives);
		nativesC(natives);
		return Map.copyOf(natives);
	}

	/**
	 * A group of the natives, split off to keep each method under HotSpot's
	 * HugeMethodLimit.
	 */
	private static void nativesB(Map<String, JavaEmitter> natives) {
		String thread = THREAD + ".";
		natives.put("java.lang.Runtime.halt0(int)", runtime("exit"));
		natives.put(thread + "carrier0(Thread)", runtime("thread-carrier"));
		natives.put(thread + "adopt0(Thread)", runtime("thread-adopt"));
		natives.put(thread + "current0()", runtime("thread-current"));
		natives.put(thread + "named0()", runtime("thread-named"));
		natives.put(thread + "sleep0(long)", runtime("thread-sleep"));
		natives.put(thread + "yield0()", runtime("thread-yield"));
		natives.put(thread + "interrupt0(Object)", runtime("thread-interrupt"));
		natives.put(thread + "blocked0(Object)", runtime("thread-blocked"));
		natives.put(thread + "interrupted0(Object,boolean)", runtime("thread-interrupted"));
		natives.put(thread + "holds0(Object)", runtime("monitor-held"));
		natives.put(thread + "wait0(Object,long)", runtime("monitor-wait"));
		natives.put(thread + "notify0(Object,boolean)", runtime("monitor-notify"));
		// what a started thread runs: its run(), what it leaves uncaught written as a JDK
		// writes it, and its end, which the threads in join() wait for
		natives.put(thread + "start0(Thread,Object,boolean)", (lowering, call) -> {
			LispSymbol started = lowering.temporary();
			LispSymbol condition = lowering.temporary();
			LispSymbol thrown = lowering.temporary();
			LispVal trace = list(cl("lambda"), list(thrown), lowering.library(THROWABLE, "trace", List.of(thrown)));
			LispVal uncaught = list(cl("error"), list(condition),
					lowering.library(THREAD, "report", List.of(started, runtimeCall("traced-text", condition, trace))));
			LispVal body = list(cl("lambda"), JavaForms.NIL,
					list(cl("unwind-protect"),
							list(cl("handler-case"), lowering.library(THREAD, "body", List.of(started)), uncaught),
							lowering.library(THREAD, "finish", List.of(started))));
			if (lowering.interpreter()) {
				// the interpreter sizes a platform thread's stack, never a virtual
				// thread's (.kb/interpreter-stack.md)
				LispVal platform = runtimeCall("thread-start", call.argument(1), call.argument(2), body);
				LispVal virtual = runtimeCall("thread-start-virtual", call.argument(1), call.argument(2), body);
				return JavaForms.let(started, call.argument(0),
						List.of(call("if", lowering.libraryField(THREAD, "virtual", started), virtual, platform)));
			}
			return JavaForms.let(started, call.argument(0),
					List.of(runtimeCall("thread-start", call.argument(1), call.argument(2), body)));
		});
		// one thread (--optimize=closed): a pool's worker rests where it would wait for a
		// task, its body run again where it is woken (.kb/java-frontend.md, "One thread")
		natives.put(thread + "rest0(Object,boolean,long)", (lowering, call) -> runtimeCall("thread-rest",
				call.argument(0), call("if", call.argument(1), call.argument(2), JavaForms.NIL)));
		natives.put(thread + "resumed0()", runtime("thread-resumed"));
		natives.put(thread + "resting0()", runtime("thread-resting"));
		for (String resting : List.of(POOL, TIMETABLE)) {
			natives.put(resting + ".plain0(Thread,Runnable)", library(THREAD, "plain"));
			natives.put(resting + ".rest0(Object,Thread,boolean,long)", library(THREAD, "rest"));
			natives.put(resting + ".resumed0(Thread)", library(THREAD, "resumed"));
		}
		for (String question : RESTS) {
			natives.put(question, (lowering, call) -> lowering.oneThread() ? JavaForms.T : JavaForms.NIL);
		}
		natives.put(THREAD_RESTS,
				(lowering, call) -> lowering.oneThread() && lowering.reaches(REST) ? JavaForms.T : JavaForms.NIL);
		natives.put(RUN_OVERRIDDEN,
				(lowering, call) -> lowering.declaresBelow(THREAD, Set.of("run")) ? JavaForms.T : JavaForms.NIL);
		natives.put(PUT_OVERRIDDEN,
				(lowering, call) -> lowering.givenOutside(PROPERTIES_CLASS, "put") ? JavaForms.T : JavaForms.NIL);
		natives.put(thread + "groups()", (lowering, call) -> groups(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put(thread + "groupOf0(Object)", runtime("thread-group"));
		natives.put(thread + "groupSet0(Object,ThreadGroup)", runtime("thread-group-set"));
		// a program's threads that names a group: the main thread's throw goes to its
		// handler, or its group's, as a JDK's does
		natives.put(thread + "registerDispatch0()", (lowering, call) -> {
			LispSymbol thrown = new LispSymbol("%e");
			LispVal dispatch = list(cl("lambda"), list(thrown),
					lowering.library(THREAD, "dispatchMain", List.of(thrown)));
			return runtimeCall("register-dispatcher", dispatch);
		});
		natives.put("java.lang.ThreadGroup.traced(Throwable)",
				(lowering, call) -> lowering.library(THROWABLE, "trace", List.of(call.argument(0))));
		// afterExecute is handed what a pool's task threw: the catch of every exception
		// around a task is made only in a program one of whose classes declares a hook
		natives.put(POOL + ".hooks()",
				(lowering, call) -> lowering.declaresBelow(POOL, Set.of("beforeExecute", "afterExecute"))
						? lowering.library(POOL, "hooked", List.of()) : JavaForms.NIL);
		// the field updaters: a field is the name the lowering gave it where newUpdater
		// was called, and the program's three functions choose the field by it
		for (String updater : FIELD_UPDATERS) {
			String value = updater.endsWith("IntegerFieldUpdater") ? "int"
					: updater.endsWith("LongFieldUpdater") ? "long" : "Object";
			natives.put(updater + ".get0(Object,Object)", (lowering, call) -> lowering.updated("get", operands(call)));
			natives.put(updater + ".set0(Object,Object," + value + ")",
					(lowering, call) -> lowering.updated("set", operands(call)));
			natives.put(updater + ".swap0(Object,Object," + value + "," + value + ")",
					(lowering, call) -> lowering.updated("swap", operands(call)));
			natives.put(updater + ".newUpdater(Class," + (value.equals("Object") ? "Class," : "") + "String)",
					(lowering, call) -> {
						throw lowering.unsupported(call.pos(), "newUpdater but of class literals and a constant name");
					});
		}
		// java.util.regex over the engine every front end shares: compile and matches are
		// lowered where they are called, with the providers their pattern may need
		String regex = PATTERN + ".";
		natives.put(regex + "compile(String)", (lowering, call) -> pattern(lowering, "make",
				List.of(call.argument(0), integer(0)), call.arguments().get(0), null));
		natives.put(regex + "compile(String,int)", (lowering, call) -> pattern(lowering, "make",
				List.of(call.argument(0), call.argument(1)), call.arguments().get(0), call.arguments().get(1)));
		natives.put(regex + "matches(String,CharSequence)", (lowering, call) -> pattern(lowering, "matchesText",
				List.of(call.argument(0), call.argument(1)), call.arguments().get(0), null));
		// a Scanner's members of a pattern's text compile it where they are called
		natives.put(SCANNER + ".hasNext(String)", scanning("hasNextText", true));
		natives.put(SCANNER + ".next(String)", scanning("nextText", true));
		natives.put(SCANNER + ".useDelimiter(String)", scanning("delimiterText", false));
		natives.put(SCANNER + ".findInLine(String)", scanning("findInLineText", false));
		natives.put(SCANNER + ".findWithinHorizon(String,int)", scanning("findWithinHorizonText", false));
		natives.put(SCANNER + ".skip(String)", scanning("skipText", false));
		natives.put(SCANNER + ".findAll(String)", scanning("findAllText", false));
		// a charset named by a constant is that charset; any other name is looked up
		natives.put(CHARSET + ".forName(String)", (lowering, call) -> {
			JavaClass.Accessor named = call.arguments().get(0).constant() instanceof String name ? charsetNamed(name)
					: null;
			return named != null ? lowering.library(named.className(), named.method(), List.of())
					: lowering.library(CHARSET, "lookup", List.of(call.argument(0)));
		});
		natives.put(regex + "compile0(String,int,Object,Object,Object)", runtime("regex-compile"));
		natives.put(regex + "refused0(Object)", runtime("regex-refused-p"));
		natives.put(regex + "description0(Object)", runtime("regex-refusal-text"));
		natives.put(regex + "index0(Object)", runtime("regex-refusal-index"));
		natives.put(regex + "message0(String,int,String)", engine("syntax-message"));
		natives.put(regex + "quote0(String)", engine("quote"));
		natives.put(regex + "split0(Object,String,int)", runtime("regex-split"));
		natives.put(regex + "groupCount0(Object)", engine("group-count"));
		natives.put(regex + "groupIndex0(Object,String)", runtime("regex-group-index"));
		natives.put(regex + "names0(Object)",
				(lowering, call) -> call("coerce",
						call("mapcar", JavaForms.function(cl("car")),
								JavaForms.form(engineFunction("group-names"), operands(call))),
						list(cl("quote"), cl("vector"))));
		String matcher = "java.util.regex.Matcher.";
		natives.put(matcher + "matcher0(Object,String)", engine("matcher"));
		natives.put(matcher + "use0(Object,Object)", engine("matcher-use"));
		natives.put(matcher + "first0(Object)", engine("matcher-first"));
		natives.put(matcher + "last0(Object)", engine("matcher-last"));
		natives.put(matcher + "find0(Object)", engine("matcher-find"));
		natives.put(matcher + "findFrom0(Object,int)", engine("matcher-find-from"));
		natives.put(matcher + "lookingAt0(Object)", engine("matcher-looking-at"));
		natives.put(matcher + "matches0(Object)", engine("matcher-matches"));
		natives.put(matcher + "reset0(Object)", engine("matcher-reset"));
		natives.put(matcher + "region0(Object,int,int)", engine("matcher-region"));
		natives.put(matcher + "bounds0(Object,boolean,boolean)", engine("matcher-bounds"));
		natives.put(matcher + "expand0(Object,String)", runtime("regex-expand"));
		natives.put(matcher + "partial0(Object)", runtime("regex-refusal-partial"));
		natives.put(matcher + "hitEnd0(Object)", engine("matcher-hit-end"));
		natives.put(matcher + "requireEnd0(Object)", engine("matcher-require-end"));
		natives.put(matcher + "matched0(Object)", engine("matcher-matched-p"));
		natives.put(matcher + "start0(Object,int)", engine("matcher-start"));
		natives.put(matcher + "end0(Object,int)", engine("matcher-end"));
		natives.put(matcher + "group0(Object,int)", engine("matcher-group"));
		natives.put(matcher + "replace0(Object,String,String,boolean)", runtime("regex-replace"));
		natives.put(matcher + "text0(Object)", (lowering, call) -> call.argument(0));
		// java.net.http over rontolisp:fetch, which the program itself calls: the
		// transports see a program that fetches, and a target with none refuses it
		String http = HTTP + ".";
		// the future is held in a vector: a function a thread is suspended in answers
		// its value through an await, which would wait for a future handed back bare
		natives.put(http + "start0(String,String,String[],byte[])", (lowering, call) -> {
			LispVal options = call("list", new LispSymbol(":METHOD"), call.argument(1), new LispSymbol(":HEADERS"),
					runtimeCall("http-fields", call.argument(2)), new LispSymbol(":BODY"), call.argument(3));
			return fetched(lowering, call.argument(0), options);
		});
		// the two timeouts in milliseconds, 0 for none: fetch takes an absent option as
		// nil. Reached only by a program that gives a client or a request a time limit
		// (Http.TimedWire), so only it names the keywords a transport's timeout arm is
		// spliced for
		natives.put(http + "timed0(String,String,String[],byte[],long,long)", (lowering, call) -> {
			LispSymbol connect = lowering.temporary();
			LispSymbol reply = lowering.temporary();
			LispVal options = call("list", new LispSymbol(":METHOD"), call.argument(1), new LispSymbol(":HEADERS"),
					runtimeCall("http-fields", call.argument(2)), new LispSymbol(":BODY"), call.argument(3),
					new LispSymbol(":CONNECT-TIMEOUT"), call("and", call(">", connect, integer(0)), connect),
					new LispSymbol(":FIRST-BYTE-TIMEOUT"), call("and", call(">", reply, integer(0)), reply));
			return JavaForms.let(connect, call.argument(4), List
				.of(JavaForms.let(reply, call.argument(5), List.of(fetched(lowering, call.argument(0), options)))));
		});
		natives.put(http + "reply0(Object)", runtime("http-reply"));
		natives.put(http + "failed0(Object)", host("stringp"));
		natives.put(http + "text0(Object)", (lowering, call) -> call.argument(0));
		natives.put(http + "status0(Object)", (lowering, call) -> call("aref", call.argument(0), integer(0)));
		natives.put(http + "fields0(Object)", (lowering, call) -> call("aref", call.argument(0), integer(1)));
		natives.put(http + "octets0(Object)", (lowering, call) -> call("aref", call.argument(0), integer(2)));
		// com.sun.net.httpserver over the transport every adapter serves through
		// (http-serve.lisp), which the program itself calls: the passes that splice a
		// transport's leg read a program that serves. The application is a function of
		// Clack's environment answering Clack's delayed response, a function of the
		// transport's responder; each request runs HttpServing.answer, on the
		// transport's thread or, where the target has one stack, as a thread of the
		// program's (JavaResumable reads the function handed over as one awaited)
		String serving = SERVING + ".";
		natives.put(serving + "open0(Object,int,String)", (lowering, call) -> {
			LispSymbol server = lowering.temporary();
			LispSymbol env = lowering.temporary();
			LispSymbol responder = lowering.temporary();
			LispSymbol handed = lowering.temporary();
			LispSymbol condition = lowering.temporary();
			// the request's threads answer through the responder the run time hands
			// them: the transport's, or one of its own over it
			LispVal answer = list(cl("lambda"), list(handed),
					lowering.library(SERVING, "answer", List.of(server, env, handed)));
			LispVal application = list(cl("lambda"), list(env),
					list(cl("lambda"), list(responder), runtimeCall("http-request", answer, responder)));
			return JavaForms.let(server, call.argument(0),
					List.of(list(cl("handler-case"),
							list(new LispSymbol("RONTOLISP::%HTTP-SERVE-BEGIN"), application, call.argument(1),
									call.argument(2)),
							list(cl("error"), list(condition), call("princ-to-string", condition)))));
		});
		natives.put(serving + "second0(Object)", (lowering, call) -> lowering.servesSeveral() ? JavaForms.NIL
				: call("not", call("null", call.argument(0))));
		natives.put(serving + "failed0(Object)", host("stringp"));
		natives.put(serving + "text0(Object)", (lowering, call) -> call.argument(0));
		natives.put(serving + "port0(Object)", (lowering, call) -> call("or",
				list(new LispSymbol("RONTOLISP::%HTTP-SERVE-PORT"), call.argument(0)), integer(0)));
		// the octets the transport's socket is bound to: naming the function is what has
		// the serving library define it (HttpServeLibrary.ADDRESS_ASKED)
		natives.put(serving + "address0(Object)",
				(lowering, call) -> list(new LispSymbol("RONTOLISP::%HTTP-SERVE-ADDRESS"), call.argument(0)));
		// java.net's own account, which a class of another package cannot ask
		natives.put(serving + "ofName(java.net.InetSocketAddress)", (lowering, call) -> lowering
			.library("java.net.InetSocketAddress", "ofName", List.of(call.argument(0))));
		natives.put(serving + "close0(Object,boolean)", (lowering,
				call) -> list(new LispSymbol("RONTOLISP::%HTTP-SERVE-STOP"), call.argument(0), call.argument(1)));
		// the thread the program started on waits for the stop where the host's threads
		// serve, then for the transport to have stopped; where the target has one
		// stack the program's own scheduler serves, and this is not reached
		natives.put(serving + "run0(Object)", (lowering, call) -> call("progn", runtimeCall("http-wait"),
				list(new LispSymbol("RONTOLISP::%HTTP-SERVE-RUN"), call.argument(0))));
		natives.put(serving + "shared0()", runtime("http-shared"));
		natives.put(serving + "gate0()", runtime("http-gate"));
		natives.put(serving + "turn0(Object,Object,boolean)",
				(lowering, call) -> runtimeCall("http-turn", call.argument(0), call.argument(1),
						call("if", call.argument(2), new LispSymbol(":STARTED"), new LispSymbol(":STOPPED"))));
		natives.put(serving + "admitted0(Object)", runtime("http-admitted"));
		natives.put(serving + "method0(Object)", runtime("http-method"));
		natives.put(serving + "target0(Object)", runtime("http-target"));
		natives.put(serving + "protocol0(Object)", runtime("http-protocol"));
		// the transport's own account of the fields (http-serve.lisp): naming it is what
		// has a one-stack transport keep them apart for this program
		natives.put(serving + "fields0(Object,Object)", (lowering, call) -> runtimeCall("http-request-fields",
				list(new LispSymbol("RONTOLISP::%HTTP-SERVE-FIELDS"), call.argument(0), call.argument(1))));
		natives.put(serving + "body0(Object)", runtime("http-request-body"));
		natives.put(serving + "end0(Object,boolean)", runtime("http-end"));
		natives.put(serving + "respond0(Object,int,String[],byte[])", runtime("http-respond"));
		natives.put(serving + "stream0(Object,int,String[])", runtime("http-stream"));
		natives.put(serving + "write0(Object,byte[])", runtime("http-write"));
		natives.put(serving + "finish0(Object)", runtime("http-finish"));
		natives.put(serving + "cut0(Object,String)", runtime("http-cut"));
		natives.put(serving + "handling0(Object,boolean)", runtime("http-handling"));
		loopback(natives, http, serving);
		// java.net.Socket and ServerSocket over the program's own rontolisp:tcp-*, which
		// java.lisp's socket functions call (eval/SocketsLibrary splices a wasm target's
		// provider for a program naming them): a call answers its value or the text of
		// what failed, and a connect, an accept and a read are where a thread of a
		// program whose threads take turns on one stack waits (JavaResumable); on one
		// thread of a component the run time waits for each on the thread's own stack,
		// and what else asks the host there asks in the set of those waits (hosted)
		String sockets = "rontolisp.internal.Sockets.";
		natives.put(sockets + "socket(String,int)", hosted("socket-make"));
		natives.put(sockets + "connect(Object,String,int,int)", runtime("socket-connect"));
		natives.put(sockets + "listen(String,int)", hosted("socket-listen"));
		natives.put(sockets + "accept(Object)", runtime("socket-accept"));
		natives.put(sockets + "read(Object,byte[],int,int)", runtime("socket-read"));
		natives.put(sockets + "take(Object,byte[],int,int)", hosted("socket-take"));
		natives.put(sockets + "write(Object,byte[],int,int)", hosted("socket-write"));
		natives.put(sockets + "deadline(Object,int)", runtime("socket-deadline"));
		natives.put(sockets + "shutdown(Object,boolean)", hosted("socket-shutdown"));
		natives.put(sockets + "option(Object,int,int)", runtime("socket-option"));
		natives.put(sockets + "close(Object)", hosted("socket-close"));
		natives.put(sockets + "localPort(Object)", runtime("socket-local-port"));
		natives.put(sockets + "localAddress(Object)", runtime("socket-local-address"));
		natives.put(sockets + "peerAddress(Object)", runtime("socket-peer-address"));
		natives.put(sockets + "peerPort(Object)", runtime("socket-peer-port"));
		natives.put(sockets + "failed(Object)", host("stringp"));
		natives.put(sockets + "text(Object)", (lowering, call) -> call.argument(0));
		// java.net's InetAddress over the target's own lookups (java.lisp's name
		// functions; eval/SocketsLibrary splices a wasm target's provider): a lookup
		// answers a list of octet vectors or the text of why it found nothing
		String names = "rontolisp.internal.Names.";
		natives.put(names + "lookup(String)",
				(lowering, call) -> (lowering.reaches(SOCKETS_MADE.get(0)) || lowering.reaches(SOCKETS_MADE.get(1))
						? hosted("name-lookup") : runtime("name-lookup"))
					.emit(lowering, call));
		natives.put(names + "nameOf(byte[])", runtime("name-of"));
		natives.put(names + "local()", runtime("name-local"));
		natives.put(names + "failed(Object)", host("stringp"));
		natives.put(names + "text(Object)", (lowering, call) -> call.argument(0));
		natives.put(names + "first(Object)", host("car"));
		natives.put(names + "rest(Object)", host("cdr"));
		natives.put(names + "octets(Object)", host("car"));
		// the values of a WIT boundary, which a @WitImport interface's generated binding
		// reads and makes (JavaWitImports): the settled Common Lisp tier, a label the
		// keyword its constant names
		String wit = "rontolisp.internal.Wit.";
		natives.put(wit + "first(Object)", host("car"));
		natives.put(wit + "rest(Object)", host("cdr"));
		natives.put(wit + "cons(Object,Object)", host("cons"));
		natives.put(wit + "reversed(Object)", host("nreverse"));
		natives.put(wit + "label(String)", (lowering, call) -> witLabel(call, 0));
		natives.put(wit + "is(Object,String)", (lowering, call) -> call("eq", call.argument(0), witLabel(call, 1)));
		natives.put(wit + "field(Object,String)",
				(lowering, call) -> call("getf", call.argument(0), witLabel(call, 1)));
		natives.put(wit + "tag(Object)", (lowering, call) -> {
			LispSymbol value = lowering.temporary();
			return JavaForms.let(value, call.argument(0),
					List.of(call("if", call("consp", value), call("car", value), value)));
		});
		natives.put(wit + "payload(Object)", host("cdr"));
		natives.put(wit + "failed(Object)",
				(lowering, call) -> call("eq", call("car", call.argument(0)), new LispSymbol(":ERROR")));
		// a long of the value's bits: a u64 past a long's range is a negative one
		natives.put(wit + "inLong(Object)", (lowering, call) -> JavaForms.wrap(Primitive.LONG, call.argument(0)));
		natives.put(wit + "outSigned(long)", (lowering, call) -> call.argument(0));
		natives.put(wit + "outUnsigned(long,int)", (lowering, call) -> {
			Object bits = call.arguments().get(1).constant();
			if (!(bits instanceof Integer width)) {
				throw new IllegalStateException("a WIT binding's width is a constant");
			}
			return call("logand", call.argument(0),
					integer(java.math.BigInteger.ONE.shiftLeft(width).subtract(java.math.BigInteger.ONE)));
		});
		natives.put(wit + "inDouble(Object)", (lowering, call) -> call.argument(0));
		natives.put(wit + "outDouble(double)", (lowering, call) -> call.argument(0));
		natives.put(wit + "inBoolean(Object)",
				(lowering, call) -> call("if", call.argument(0), JavaForms.T, JavaForms.NIL));
		natives.put(wit + "outBoolean(boolean)", (lowering, call) -> call.argument(0));
		natives.put(wit + "inCodePoint(Object)", host("char-code"));
		natives.put(wit + "outCodePoint(int)", host("code-char"));
		natives.put(wit + "inString(Object)", runtime("lisp-string"));
		natives.put(wit + "outString(String)", (lowering, call) -> call.argument(0));
		// a byte[] is a vector of octets, which a list<u8> crosses as (:octets t)
		natives.put(wit + "inBytes(Object)", (lowering, call) -> call.argument(0));
		natives.put(wit + "outBytes(byte[])", (lowering, call) -> call.argument(0));
		natives.put(wit + "inHandle(Object)", (lowering, call) -> call.argument(0));
		natives.put(wit + "outHandle(int)", (lowering, call) -> call.argument(0));
	}

	/**
	 * The two ends of HTTP in a run of tests on a target whose commands take no request
	 * ({@link JavaEmitter.Context#servesItself}): the server's natives are the members of
	 * the same names of the library's {@code Loopback}, and so are the client's where the
	 * program makes a server, which hands a request for any other address to the host's
	 * transport, or refuses it where the target has none.
	 */
	private static void loopback(Map<String, JavaEmitter> natives, String http, String serving) {
		String own = LOOPBACK + ".";
		String start = "start0(String,String,String[],byte[])";
		String timed = "timed0(String,String,String[],byte[],long,long)";
		natives.put(own + "agent0()", (lowering, call) -> call("%string-concat", new LispString("rontolisp/"),
				call("lisp-implementation-version")));
		natives.put(own + "fetch0(String,String,String[],byte[])", outward(given(natives, http + start)));
		natives.put(own + "fetchTimed0(String,String,String[],byte[],long,long)",
				outward(given(natives, http + timed)));
		JavaEmitter reply = given(natives, http + "reply0(Object)");
		natives.put(own + "fetched0(Object)",
				(lowering, call) -> lowering.fetches() ? reply.emit(lowering, call) : call.argument(0));
		for (String member : List.of(start, timed, "reply0(Object)")) {
			JavaEmitter host = given(natives, http + member);
			JavaEmitter inside = library(LOOPBACK, member.substring(0, member.indexOf("0(")));
			natives.put(http + member,
					(lowering, call) -> (lowering.asksItself() ? inside : host).emit(lowering, call));
		}
		for (String member : List.of("open0(Object,int,String)", "port0(Object)", "address0(Object)",
				"close0(Object,boolean)", "gate0()", "turn0(Object,Object,boolean)", "admitted0(Object)",
				"method0(Object)", "target0(Object)", "protocol0(Object)", "fields0(Object,Object)", "body0(Object)",
				"end0(Object,boolean)", "respond0(Object,int,String[],byte[])", "stream0(Object,int,String[])",
				"write0(Object,byte[])", "finish0(Object)", "cut0(Object,String)", "handling0(Object,boolean)")) {
			JavaEmitter host = given(natives, serving + member);
			JavaEmitter inside = library(LOOPBACK, member.substring(0, member.indexOf("0(")));
			natives.put(serving + member,
					(lowering, call) -> (lowering.servesItself() ? inside : host).emit(lowering, call));
		}
	}

	private static JavaEmitter given(Map<String, JavaEmitter> natives, String member) {
		return Objects.requireNonNull(natives.get(member), member);
	}

	/** A request {@code Loopback} finds no server of the program's for. */
	private static JavaEmitter outward(JavaEmitter fetch) {
		return (lowering, call) -> lowering.fetches() ? fetch.emit(lowering, call)
				: lowering.library(LOOPBACK, "unreached", List.of(call.argument(0)));
	}

	/**
	 * A group of the natives, split off to keep each method under HotSpot's
	 * HugeMethodLimit.
	 */
	private static void nativesC(Map<String, JavaEmitter> natives) {
		// java.security and javax.crypto: the digests are the library's Java source, with
		// a kernel of the target's own where it has one -- the interpreter's
		// (eval/JavaDigestNative); java.lisp answers that there is none elsewhere. The
		// names are this class's tables, a constant one looked up where it is written
		String hashing = "rontolisp.internal.Hashing.";
		natives.put(hashing + "compressed(int,int[],byte[],int,int)", runtime("digest-blocks"));
		natives.put(hashing + "compressed(int,long[],byte[],int,int)", runtime("digest-blocks"));
		natives.put(hashing + "derived(int,byte[],byte[],int,int)", runtime("digest-derive"));
		natives.put(hashing + "digestNumber(String)",
				(lowering, call) -> numberForm(lowering, DIGEST_NAMES, call.argument(0)));
		natives.put(hashing + "macNumber(String)",
				(lowering, call) -> numberForm(lowering, MAC_NAMES, call.argument(0)));
		natives.put(hashing + "factoryNumber(String)",
				(lowering, call) -> numberForm(lowering, FACTORY_NAMES, call.argument(0)));
		natives.put(hashing + "names(int)", (lowering, call) -> namesForm(call));
		natives.put("java.security.MessageDigest.getInstance(String)",
				named("java.security.MessageDigest", DIGEST_NAMES, Set.of(), "the MessageDigest"));
		natives.put("javax.crypto.Mac.getInstance(String)",
				named("javax.crypto.Mac", MAC_NAMES, ABSENT_MACS, "the Mac"));
		natives.put("javax.crypto.SecretKeyFactory.getInstance(String)",
				named("javax.crypto.SecretKeyFactory", FACTORY_NAMES, ABSENT_FACTORIES, "the SecretKeyFactory"));
		natives.put("java.security.SecureRandom.fill(byte[])", runtime("random-fill"));
		natives.put("java.security.SecureRandom.bits()",
				(lowering, call) -> call("%mask-signed-field", integer(32), list(ENTROPY)));
		natives.put("java.util.UUID.entropy()", (lowering, call) -> list(ENTROPY));
		// java.net.URI over the rules the front ends share (eval/uri.lisp)
		String uri = "java.net.URI.";
		natives.put(uri + "refusal0(String)", shared("refusal"));
		natives.put(uri + "reason0(Object)", host("car"));
		natives.put(uri + "index0(Object)", host("cdr"));
		natives.put(uri + "split0(String)", (lowering, call) -> call("coerce",
				JavaForms.form(sharedFunction("split"), operands(call)), list(cl("quote"), cl("vector"))));
		natives.put(uri + "resolve0(String,String)", shared("resolve"));
		// java.text.Normalizer over the forms the front ends share
		// (eval/unicode-normalization.lisp)
		natives.put("java.text.Normalizer.normalize0(String,boolean,boolean)",
				(lowering, call) -> JavaForms.form(new LispSymbol("RONTOLISP::%UNORM-NORMALIZE"), operands(call)));
		// java.util.zip's decompressor: the streaming DEFLATE decoder every front end
		// shares (eval/inflate.lisp, runtime/RontoInflate)
		Map.of("create(int)", "NEW", "input(Object,byte[],int,int)", "INPUT", "into(Object,byte[],int,int)", "INTO",
				"message(Object)", "MESSAGE", "remaining(Object)", "REMAINING", "phase(Object)", "PHASE",
				"check(Object)", "CHECK-VALUE", "dictionary(Object,byte[],int,int)", "DICTIONARY")
			.forEach((member, primitive) -> natives.put("rontolisp.internal.Inflate." + member, (lowering,
					call) -> JavaForms.form(new LispSymbol("RONTOLISP::%INFLATE-" + primitive), operands(call))));
		// a double against a decimal, exactly: whether the double's own value stands
		// above,
		// at or below digits times ten to a power (a DecimalFormat's tie)
		natives.put("java.text.DecimalFormat.side(double,long,int)",
				(lowering, call) -> call("signum", call("-", call("rational", call.argument(0)),
						call("*", call.argument(1), call("expt", integer(10), call.argument(2))))));
		// java.time.Duration's division over the host's integers: the nanoseconds of the
		// longest duration times a long take 128 bits
		String duration = "java.time.Duration.";
		JavaEmitter truncated = (lowering, call) -> call("values", host("truncate").emit(lowering, call));
		natives.put(duration + "nanoseconds(long,int)",
				(lowering, call) -> call("+", call("*", call.argument(0), integer(1000000000)), call.argument(1)));
		natives.put(duration + "quotient(Object,long)", truncated);
		natives.put(duration + "quotient(Object,Object)", truncated);
		natives.put(duration + "floored(Object)",
				(lowering, call) -> call("values", call("floor", call.argument(0), integer(1000000000))));
		natives.put(duration + "remaining(Object)",
				(lowering, call) -> call("mod", call.argument(0), integer(1000000000)));
		natives.put(duration + "narrow(Object)",
				(lowering, call) -> call("<=", integer(Long.MIN_VALUE), call.argument(0), integer(Long.MAX_VALUE)));
		natives.put(duration + "low(Object)", (lowering, call) -> call.argument(0));
		natives.put(duration + "digits(Object)", host("%decimal-piece"));
		// java.math.BigInteger over the host's integers, which have no bound: the field
		// of a BigInteger holds one, so the arithmetic is the host's
		String big = "java.math.BigInteger.";
		natives.put(big + "wide(long)", (lowering, call) -> call.argument(0));
		natives.put(big + "low(Object)", (lowering, call) -> JavaForms.wrap(Primitive.LONG, call.argument(0)));
		natives.put(big + "sum(Object,Object)", host("+"));
		natives.put(big + "difference(Object,Object)", host("-"));
		natives.put(big + "product(Object,Object)", host("*"));
		natives.put(big + "quotient(Object,Object)",
				(lowering, call) -> call("values", host("truncate").emit(lowering, call)));
		natives.put(big + "rest(Object,Object)", host("rem"));
		natives.put(big + "modulo(Object,Object)", host("mod"));
		natives.put(big + "power(Object,int)", host("expt"));
		natives.put(big + "common(Object,Object)", host("gcd"));
		natives.put(big + "root(Object)", host("isqrt"));
		natives.put(big + "shifted(Object,long)", host("ash"));
		natives.put(big + "both(Object,Object)", host("logand"));
		natives.put(big + "either(Object,Object)", host("logior"));
		natives.put(big + "differing(Object,Object)", host("logxor"));
		natives.put(big + "inverted(Object)", host("lognot"));
		natives.put(big + "bit(int,Object)", host("logbitp"));
		natives.put(big + "length(Object)", host("integer-length"));
		natives.put(big + "count(Object)", host("logcount"));
		natives.put(big + "sign(Object)", host("signum"));
		natives.put(big + "below(Object,Object)", host("<"));
		natives.put(big + "same(Object,Object)", host("="));
		natives.put(big + "digits(Object,int)", runtime("digits"));
		natives.put(big + "rounded(Object,Object,int,int,int)", runtime("nearest-binary"));
		natives.put("rontolisp.internal.Support.floatHash(float)", runtime("float-bits"));
		// a Float is the float in a cons with its tag
		natives.put("rontolisp.internal.Support.readFloat(String)", (lowering, call) -> {
			LispSymbol read = new LispSymbol("%float");
			return JavaForms.let(read, runtimeCall("read-float", call.argument(0)),
					List.of(call("if", read,
							call("cons", read, java.util.Objects.requireNonNull(JavaForms.boxTag(Primitive.FLOAT))),
							JavaForms.NIL)));
		});
		// java.time: the host's wall clock in nanoseconds, and the offset its zone has
		// at an instant (seconds east of UTC, doubled, one more in summer time)
		natives.put("java.time.Instant.wall0()", host("%unix-nano-time"));
		natives.put("java.time.ZoneId.local0(long)", host("%local-time-offset"));
		// the regions of the tz database: a program holds the ones it names, so a call
		// naming a zone is noted before it is the library's own lookup, and what the
		// library asks of the program is answered here (answered, below)
		natives.put(ZONE_ID + ".of(String)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), ZONE_NAMING);
			return lowering.library(ZONE_ID, "ofId", List.of(call.argument(0)));
		});
		natives.put(ZONE_ID + ".getAvailableZoneIds()", (lowering, call) -> {
			lowering.namesZone(null);
			return lowering.library(ZONE_ID, "ids", List.of());
		});
		// a short name of SHORT_IDS brings the zone it stands for, any other map them all
		natives.put(ZONE_ID + ".of(String,java.util.Map)", (lowering, call) -> {
			lowering.namesZone(call.arguments().get(0).constant() instanceof String name
					&& reads(call.argument(1), ZONE_ID + ".SHORT_IDS")
							? JavaZones.shipped().shortIds().getOrDefault(name, name) : null);
			return lowering.library(ZONE_ID, "aliased", operands(call));
		});
		natives.put(ZONE_ID + ".wanted()", (lowering, call) -> lowering.wantedField() ? JavaForms.T : JavaForms.NIL);
		natives.put(LOCALE_WANTED, (lowering, call) -> lowering.wantedField() ? JavaForms.T : JavaForms.NIL);
		natives.put(LOCALES_FOREIGN, (lowering, call) -> foreignLocales(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put(LOCALE_CHOSEN, (lowering, call) -> lowering.reaches(LOCALE_CHOOSE) ? JavaForms.T : JavaForms.NIL);
		natives.put(OUT_REPLACED, (lowering, call) -> lowering.reaches(OUT_REPLACE) ? JavaForms.T : JavaForms.NIL);
		natives.put(IN_REPLACED, (lowering, call) -> lowering.reaches(IN_REPLACE) ? JavaForms.T : JavaForms.NIL);
		natives.put(LOCALES + ".format()", (lowering, call) -> defaultLocale(lowering));
		natives.put(LOCALE + ".setDefault(" + LOCALE + ")", JavaIntrinsics::setDefault);
		natives.put(LOCALE + ".setDefault(" + LOCALE + ".Category," + LOCALE + ")", JavaIntrinsics::setDefault);
		natives.put(ZONE_CHOSEN,
				(lowering, call) -> lowering.reaches(TIME_ZONE + ".setDefault") ? JavaForms.T : JavaForms.NIL);
		natives.put(ZONE_HOSTED, (lowering, call) -> lowering.hostNamesZone() ? JavaForms.T : JavaForms.NIL);
		// what is read at an offset alone is read at UTC's where the default zone is GMT
		natives.put("java.time.Clock.now0()",
				(lowering, call) -> lowering.library("java.time.Clock",
						lowering.hostNamesZone() || lowering.reaches(TIME_ZONE + ".setDefault") ? "systemDefaultZone"
								: "systemUTC",
						List.of()));
		natives.put("rontolisp.internal.Dates.zone()", library(TIME_ZONE, "chosen"));
		natives.put(TIME_ZONE + ".zone0(String)", library(ZONE_ID, "ofId"));
		natives.put(ZONE_ID + ".short0()", (lowering, call) -> JavaForms.string(JavaZones.shipped().shortIdsText()));
		natives.put(ZONE_ID + ".link0(String)", host("%read-link"));
		natives.put(ZONE_RULES_PROVIDER + ".getAvailableZoneIds()", (lowering, call) -> {
			lowering.namesZone(null);
			return lowering.library(ZONE_ID, "providedIds", List.of());
		});
		natives.put(ZONE_RULES_PROVIDER + ".getRules(String,boolean)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), ZONE_NAMING);
			return lowering.library(ZONE_ID, "provided", operands(call));
		});
		natives.put(ZONE_RULES_PROVIDER + ".getVersions(String)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), ZONE_NAMING);
			return lowering.library(ZONE_RULES_PROVIDER, "versions", operands(call));
		});
		natives.put(ZONE_RULES_PROVIDER + ".version0()",
				(lowering, call) -> JavaForms.string(JavaZones.shipped().version()));
		// a zoned text a file of the program or of a library of the source path parses:
		// the regions a constant names, all of them for one computed where the program
		// runs
		JavaEmitter parse = (lowering, call) -> {
			lowering.readsZones(call.arguments().get(0).constant() instanceof String text ? text : null);
			return lowering.library(ZONED, "parsed", operands(call));
		};
		natives.put(ZONED + ".parse(CharSequence)", parse);
		natives.put(ZONED + ".parse(CharSequence,java.time.format.DateTimeFormatter)", parse);
		natives.put(REGIONAL, (lowering, call) -> lowering.holdsRegions() ? JavaForms.T : JavaForms.NIL);
		// java.time's classes read a date of another class through its fields only in a
		// program that can hold one; a formatter's ISO constants are made where read; a
		// formatter reads a zone's name through ZoneId's own lookup, which notes none
		natives.put(FOREIGN, (lowering, call) -> lowering.foreignTemporals() ? JavaForms.T : JavaForms.NIL);
		natives.put(ADJUSTERS, (lowering, call) -> lowering.makesOwn(ADJUSTER) ? JavaForms.T : JavaForms.NIL);
		COLLECTORS.forEach(question -> natives.put(question,
				(lowering, call) -> collectors(lowering) ? JavaForms.T : JavaForms.NIL));
		natives.put(WANTED, (lowering, call) -> lowering.wantedField() ? JavaForms.T : JavaForms.NIL);
		// the conversions of a format the run time leaves to the library: each branch of
		// java.util.Conversions where a control of the program can name it, or the
		// program makes what it reads
		FORMAT_CONVERSIONS.forEach((question, conversion) -> natives.put(question,
				(lowering, call) -> lowering.convertsIn(conversion) ? JavaForms.T : JavaForms.NIL));
		FORMAT_ARGUMENTS.forEach((question, supertype) -> natives.put(question,
				(lowering, call) -> lowering.makesUnder(supertype) ? JavaForms.T : JavaForms.NIL));
		natives.put(MILLIS,
				(lowering, call) -> lowering.formats(JavaEmitter.Formatted.MILLIS) ? JavaForms.T : JavaForms.NIL);
		natives.put(GIVEN_CALENDARS, (lowering, call) -> lowering.formatsCalendars() ? JavaForms.T : JavaForms.NIL);
		natives.put(CONVERSIONS + ".refuse(String,String)", runtime("raise"));
		natives.put("java.util.Calendar.zone0(String,int,boolean,int)", library("java.time.format.ZoneNames", "name"));
		natives.put("java.util.Calendar.daylight0(boolean,String,long)",
				library("java.time.format.ZoneNames", "daylight"));
		natives.put(DATE_REGIONS, (lowering, call) -> dateRegions(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put("java.text.SimpleDateFormat.region0(java.util.Calendar,int,boolean)",
				library("java.util.Calendar", "zoneWritten"));
		natives.put("java.util.Calendar.fixed0(String,int,boolean)", library("java.time.format.ZoneNames", "fixed"));
		natives.put(CONVERSIONS + ".written0(String,int,String,int,int)",
				(lowering, call) -> runtimeCall("format-text", call.argument(0), call("code-char", call.argument(1)),
						call.argument(2), call.argument(3), call.argument(4)));
		natives.put(CONVERSIONS + ".exact0(int,String,int,int,Object[])", runtime("format-exact"));
		natives.put(CONVERSIONS + ".exactGeneral0(int,String,int,int,Object[])", runtime("format-exact-general"));
		natives.put(CONVERSIONS + ".fixed0(Object[],int)", runtime("exact-fixed"));
		natives.put(CONVERSIONS + ".scientific0(Object[],int)", runtime("exact-scientific"));
		natives.put(CONVERSIONS + ".general0(Object[],int)", runtime("exact-general"));
		// a Formatter's locale is handed to the conversions that write its words where
		// the program's controls can name %t; its Formattable gets a Formatter of the
		// locale from the Formatter itself
		natives.put("java.util.Formatter.format0(java.util.Formatter,java.util.Locale,String,Object[])",
				(lowering, call) -> {
					List<LispVal> piece = new ArrayList<>();
					for (int i = 0; i < 4; i++) {
						piece.add(lowering.temporary());
					}
					LispVal write = JavaForms.list(JavaForms.cl("lambda"), JavaForms.list(piece),
							lowering.library("java.util.Formatter", "put", piece));
					return runtimeCall("format-walk", call.argument(0), write, call.argument(2), call.argument(3),
							lowering.formattedString(),
							lowering.namesConversion('t') ? lowering.formatFunction(call.argument(1))
									: lowering.formatFunction(),
							lowering.checksFormats() ? JavaForms.T : JavaForms.NIL, JavaForms.T);
				});
		// a date or a time is asked its calendar only where the program can ask it
		for (String calendars : CALENDARS) {
			natives.put(calendars, (lowering, call) -> lowering.asksCalendars() ? JavaForms.T : JavaForms.NIL);
		}
		// a formatter's pattern: the parts of the letters of weeks, quarters and the
		// modified Julian day are made where a pattern of the program can name them, the
		// words of a quarter where it makes the fields of IsoFields, and the resolving of
		// a field that is no ChronoField where it makes one
		JavaEmitter pattern = (lowering, call) -> {
			lowering.names(call.arguments().get(0), PATTERN_NAMING);
			return lowering.library(FORMATTER, "patterned", operands(call));
		};
		natives.put(FORMATTER + ".ofPattern(String)", pattern);
		natives.put(FORMATTER + ".ofPattern(String,java.util.Locale)", pattern);
		natives.put(FORMATTER_BUILDER + ".appendPattern(String)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), PATTERN_NAMING);
			return lowering.library(FORMATTER_BUILDER, "appended", operands(call));
		});
		// a localized form names the letters of the patterns its styles have in the
		// library's locales
		natives.put(FORMATTER + ".ofLocalizedDate(java.time.format.FormatStyle)", (lowering, call) -> {
			namesStyles(lowering, call.argument(0), JavaForms.NIL);
			return lowering.library(FORMATTER, "localizedDate", operands(call));
		});
		natives.put(FORMATTER + ".ofLocalizedTime(java.time.format.FormatStyle)", (lowering, call) -> {
			namesStyles(lowering, JavaForms.NIL, call.argument(0));
			return lowering.library(FORMATTER, "localizedTime", operands(call));
		});
		natives.put(FORMATTER + ".ofLocalizedDateTime(java.time.format.FormatStyle)", (lowering, call) -> {
			namesStyles(lowering, call.argument(0), call.argument(0));
			return lowering.library(FORMATTER, "localizedDateTime", operands(call));
		});
		natives.put(FORMATTER + ".ofLocalizedDateTime(java.time.format.FormatStyle,java.time.format.FormatStyle)",
				(lowering, call) -> {
					namesStyles(lowering, call.argument(0), call.argument(1));
					return lowering.library(FORMATTER, "localizedDateTime", operands(call));
				});
		natives.put(FORMATTER_BUILDER + ".appendLocalized(java.time.format.FormatStyle,java.time.format.FormatStyle)",
				(lowering, call) -> {
					namesStyles(lowering, call.argument(0), call.argument(1));
					return lowering.library(FORMATTER_BUILDER, "localized", operands(call));
				});
		// a formatter resolves leniently only where it can be given a style that is no
		// read of STRICT or SMART
		natives.put(FORMATTER + ".withResolverStyle(java.time.format.ResolverStyle)", (lowering, call) -> lowering
			.library(FORMATTER,
					reads(call.argument(0), "java.time.format.ResolverStyle.STRICT")
							|| reads(call.argument(0), "java.time.format.ResolverStyle.SMART") ? "styled" : "anyStyle",
					operands(call)));
		// a localized form of a requested template names the letters its patterns can
		// hold
		natives.put(FORMATTER + ".ofLocalizedPattern(String)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), TEMPLATE_NAMING);
			return lowering.library(FORMATTER, "localizedPattern", operands(call));
		});
		natives.put(FORMATTER_BUILDER + ".appendLocalized(String)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), TEMPLATE_NAMING);
			return lowering.library(FORMATTER_BUILDER, "templated", operands(call));
		});
		PATTERN_LETTERS.forEach((question, letters) -> natives.put(question,
				(lowering, call) -> lowering.namesLetter(letters) ? JavaForms.T : JavaForms.NIL));
		DATE_LETTERS.forEach((question, asked) -> natives.put(question,
				(lowering, call) -> asked.answer(lowering) ? JavaForms.T : JavaForms.NIL));
		natives.put(OFFSETS_SET, (lowering, call) -> offsetsSet(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put(FIELDS_PENDING, (lowering, call) -> fieldsPending(lowering) ? JavaForms.T : JavaForms.NIL);
		MADE.forEach((question, made) -> natives.put(question,
				(lowering, call) -> lowering.makesClass(made) ? JavaForms.T : JavaForms.NIL));
		OTHERS.forEach((question, classes) -> natives.put(question,
				(lowering, call) -> lowering.makesOther(classes.get(0), classes.get(1)) ? JavaForms.T : JavaForms.NIL));
		REACHES.forEach((question, member) -> natives.put(question,
				(lowering, call) -> lowering.reaches(member) ? JavaForms.T : JavaForms.NIL));
		natives.put("java.time.format.Step.region0(String)", library(ZONE_ID, "region"));
		natives.put(TO_HOST, (lowering, call) -> lowering.hostLogs() ? JavaForms.T : JavaForms.NIL);
		natives.put(TOLD_AT_ONCE, (lowering, call) -> lowering.threadsAtOnce() ? JavaForms.T : JavaForms.NIL);
		natives.put("java.util.logging.Logger.tell0(String,String)", runtime("logger-tell"));
		natives.put("java.util.logging.Logger.told0(boolean)", runtime("logger-told"));
		// a MessageFormat makes a format of a type only where a pattern of the program
		// can
		// name one
		natives.put(MESSAGE_TYPED, (lowering, call) -> messageTyped(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put(MESSAGE_DATED, (lowering, call) -> messageDated(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put(MESSAGE_DATES, (lowering, call) -> messageDates(lowering) ? JavaForms.T : JavaForms.NIL);
		natives.put(MESSAGE_MOMENTS, (lowering, call) -> lowering.handsDates() ? JavaForms.T : JavaForms.NIL);
		// a record to the host's log: its level by its place, its context, its text
		natives.put("java.util.logging.HostHandler.log0(int,String,String)", host("%host-log"));
		natives.put("java.time.format.Step.held0()", library(ZONE_CHANGES, "held"));
		natives.put("java.time.format.Step.regional()",
				(lowering, call) -> lowering.holdsRegions() ? JavaForms.T : JavaForms.NIL);
		// the rules of a region are read and asked in their own package, which the
		// classes of java.time reach here: a static method each, of the class the rules
		// of a region are
		natives.put(ZONE_CHANGES + ".table0()", (lowering, call) -> lowering.regions());
		// the names in words of the regions a program holds, written and read
		natives.put("java.time.format.ZoneNames.place(String)", library(ZONE_CHANGES, "place"));
		natives.put("java.time.format.ZoneNames.held()", library(ZONE_CHANGES, "held"));
		natives.put("java.time.format.ZoneNames.written0()", (lowering, call) -> lowering.zonesWritten());
		natives.put("java.time.format.ZoneNames.shorts0()", (lowering, call) -> lowering.zonesRead(false));
		natives.put("java.time.format.ZoneNames.fulls0()", (lowering, call) -> lowering.zonesRead(true));
		natives.put(ZONE_ID + ".held0(String)", library(ZONE_CHANGES, "find"));
		natives.put(ZONE_ID + ".names0(java.util.Set)", library(ZONE_CHANGES, "names"));
		natives.put("java.time.TzRegion.wall0(java.time.zone.ZoneRules,long)", library(ZONE_CHANGES, "wall"));
		natives.put("java.time.TzRegion.placed0(java.time.zone.ZoneRules,long,long[])",
				library(ZONE_CHANGES, "placed"));
		// java.util's zones: an id names its region as ZoneId.of's does, a
		// three-letter one the region it stands for; the host's zone, named where the
		// program runs, names every region; a zone of a region asks its rules in numbers
		natives.put(TIME_ZONE + ".getTimeZone(String)", (lowering, call) -> {
			lowering.names(call.arguments().get(0), TIME_ZONE_NAMING);
			return lowering.library(TIME_ZONE, "named", operands(call));
		});
		natives.put(TIME_ZONE + ".host0()", (lowering, call) -> {
			lowering.namesHostZone();
			return lowering.library(ZONE_ID, "hostZone", List.of());
		});
		natives.put(UTIL_REGIONAL, (lowering, call) -> lowering.holdsRegions() ? JavaForms.T : JavaForms.NIL);
		natives.put(TIME_ZONE + ".region0(String)", library(ZONE_ID, "region"));
		natives.put(TIME_ZONE + ".short0()", (lowering, call) -> JavaForms.string(JavaZones.shipped().shortIdsText()));
		String rules = "(java.time.zone.ZoneRules";
		natives.put(REGION_ZONE + ".wall0" + rules + ",long)", library(ZONE_CHANGES, "wall"));
		natives.put(REGION_ZONE + ".standard0" + rules + ",long)", library(ZONE_CHANGES, "standard"));
		natives.put(REGION_ZONE + ".previous0" + rules + ",long,long[])", library(ZONE_CHANGES, "previous"));
		natives.put(REGION_ZONE + ".same0" + rules + ",java.time.zone.ZoneRules,long)", library(ZONE_CHANGES, "same"));
		natives.put(REGION_ZONE + ".quiet0" + rules + ",long)", library(ZONE_CHANGES, "quiet"));
		natives.put(REGION_ZONE + ".yearly0" + rules + ")", library(ZONE_CHANGES, "yearly"));
		natives.put(REGION_ZONE + ".savings0" + rules + ")", library(ZONE_CHANGES, "savings"));
		// the resources a program reads: found while it is lowered
		natives.put("java.lang.Class.getResourceAsStream(String)",
				(lowering, call) -> lowering.classResource(call, false));
		natives.put("java.lang.Class.getResource(String)", (lowering, call) -> lowering.classResource(call, true));
		natives.put("java.lang.Class.getClassLoader()", (lowering, call) -> lowering.classLoader(call));
		natives.put("java.lang.Class.getModule()", (lowering, call) -> lowering.library("java.lang.ClassLoader",
				"moduleOf", List.of(lowering.classLoader(call))));
		for (String loader : List.of("java.lang.ClassLoader.get", "java.lang.ClassLoader.getSystem")) {
			natives.put(loader + "ResourceAsStream(String)", (lowering, call) -> lowering.loaderResource(call, 0));
			natives.put(loader + "Resource(String)", (lowering, call) -> lowering.loaderResource(call, 1));
			natives.put(loader + "Resources(String)", (lowering, call) -> lowering.loaderResource(call, 2));
		}
		natives.put("rontolisp.internal.ResourceTable.table0()", (lowering, call) -> lowering.resourceTable());
		natives.put("rontolisp.internal.ResourceTable.located0(String,int,boolean,String)",
				library("java.net.URL", "located"));
		JavaEmitter bundle = (lowering, call) -> lowering.bundle(call);
		natives.put("java.util.ResourceBundle.getBundle(String)", bundle);
		natives.put("java.util.ResourceBundle.getBundle(String,java.util.Locale)", bundle);
		natives.put("java.util.ResourceBundle.getBundle(String,java.util.Locale,ClassLoader)", bundle);
		natives.put("java.util.ResourceBundle.getBundle(String,java.util.ResourceBundle.Control)", bundle);
		natives.put("java.util.ResourceBundle.getBundle(String,java.util.Locale,java.util.ResourceBundle.Control)",
				bundle);
		natives.put(
				"java.util.ResourceBundle.getBundle(String,java.util.Locale,ClassLoader,java.util.ResourceBundle.Control)",
				bundle);
		natives.put("java.util.ResourceBundle.getBundle(String,Module)", bundle);
		natives.put("java.util.ResourceBundle.getBundle(String,java.util.Locale,Module)", bundle);
		natives.put("java.util.ResourceBundle.reach(ClassLoader)", library("java.lang.ClassLoader", "reach"));
		natives.put("java.util.ResourceBundle.loader0(int)", library("java.lang.ClassLoader", "ofReach"));
		natives.put("java.util.ResourceBundle.classBundle(String,boolean)",
				(lowering, call) -> lowering.classBundle(call));
		natives.put("java.util.ServiceLoader.load(Class)", (lowering, call) -> lowering.services(call, 0));
		natives.put("java.util.ServiceLoader.load(Class,ClassLoader)", (lowering, call) -> lowering.services(call, 1));
		natives.put("java.util.ServiceLoader.loadInstalled(Class)", (lowering, call) -> lowering.services(call, 2));
		// java.util.Date and java.sql: the host's offset at any instant, as above
		natives.put("rontolisp.internal.Dates.local0(long)", host("%local-time-offset"));
	}

	/**
	 * The natives of {@code java.lang.reflect.Array}: an array as an object, its kind
	 * told by its class, an element read and stored as the vector of its kind holds it;
	 * an array made of the class a class object's table of arrays names.
	 */
	private static void arrays(Map<String, JavaEmitter> natives) {
		String array = "java.lang.reflect.Array.";
		natives.put(array + "kind0(Object)", (lowering, call) -> lowering.arrays(call, 0));
		natives.put(array + "length0(Object)", host("length"));
		natives.put(array + "record0(Class)", (lowering, call) -> lowering.arrays(call, 1));
		natives.put(array + "nest0(Object)", runtime("array-nest"));
		natives.put(array + "make0(Object,int)", runtime("array-new"));
		natives.put(array + "classes0(Class,int)", (lowering, call) -> lowering.arrays(call, 2));
		natives.put("java.lang.Class.arrayType0(Class)", (lowering, call) -> lowering.arrays(call, 3));
		// java.lang.invoke: a lookup told the class calling, a handle's call of a member
		// by
		// the lowering's function of it, its access decided by the member's own check
		String handles = "java.lang.invoke.MethodHandles.";
		natives.put(handles + "lookup()", (lowering, call) -> lowering.handles(call, 0));
		natives.put(handles + "looked0(java.lang.reflect.Method,String,String,String)",
				library("java.lang.reflect.Method", "lookedUp"));
		natives.put(handles + "constructed0(java.lang.reflect.Constructor,String,String,String)",
				library("java.lang.reflect.Constructor", "lookedUp"));
		String handle = "java.lang.invoke.MethodHandle.";
		natives.put(handle + "called0(java.lang.reflect.Method,Object,Object[])",
				(lowering, call) -> lowering.handles(call, 1));
		natives.put(handle + "made0(java.lang.reflect.Constructor,Object[])",
				(lowering, call) -> lowering.handles(call, 2));
		// invokeExact and invoke are the front end's: one reached by a method reference
		// or by
		// reflection is not
		for (String polymorphic : List.of("invokeExact(Object[])", "invoke(Object[])")) {
			natives.put(handle + polymorphic, (lowering, call) -> {
				throw lowering.unsupported(call.pos(),
						"MethodHandle." + polymorphic.substring(0, polymorphic.indexOf('('))
								+ " but called by its name on a method handle");
			});
		}
		LispVal references = list(cl("simple-array"), JavaForms.T, list(cl("*")));
		natives.put(array + "get0(Object,int)",
				(lowering, call) -> call("aref", call("the", references, call.argument(0)), call.argument(1)));
		natives.put(array + "set0(Object,int,Object)", (lowering, call) -> call("setf",
				call("aref", call("the", references, call.argument(0)), call.argument(1)), call.argument(2)));
		for (Primitive kind : List.of(Primitive.BOOLEAN, Primitive.BYTE, Primitive.CHAR, Primitive.SHORT, Primitive.INT,
				Primitive.LONG, Primitive.FLOAT, Primitive.DOUBLE)) {
			String name = kind.toString();
			String member = Character.toUpperCase(name.charAt(0)) + name.substring(1);
			LispVal vector = java.util.Objects.requireNonNull(JavaForms.arrayType(new ArrayType(kind)));
			natives.put(array + "get" + member + "0(Object,int)", (lowering, call) -> {
				LispVal read = call("aref", call("the", vector, call.argument(0)), call.argument(1));
				return switch (kind) {
					case BOOLEAN -> call("=", read, integer(1));
					case BYTE -> JavaForms.signed(read, 8);
					case SHORT -> JavaForms.signed(read, 16);
					case INT -> JavaForms.wrap(Primitive.INT, read);
					default -> read;
				};
			});
			natives.put(array + "set" + member + "0(Object,int," + name + ")", (lowering, call) -> {
				LispVal value = call.argument(2);
				return call("setf", call("aref", call("the", vector, call.argument(0)), call.argument(1)),
						kind == Primitive.BOOLEAN ? call("if", value, integer(1), integer(0)) : value);
			});
		}
	}

}
