package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.java.JavaEmitter.Context;
import am.ik.rontolisp.java.JavaEmitter.Typed;
import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import org.jspecify.annotations.Nullable;

import static am.ik.rontolisp.java.JavaForms.call;
import static am.ik.rontolisp.java.JavaForms.integer;
import static am.ik.rontolisp.java.JavaForms.runtimeCall;
import static am.ik.rontolisp.java.JavaForms.string;

/**
 * What a {@code %t} writes of an argument whose static type tells where its fields are,
 * for a format written in pieces ({@link JavaFormatPieces}): of a class of
 * {@code java.time}, whose own members answer them, of a {@code long} and a
 * {@code java.util.Date}, whose milliseconds the library reads in the host's zone
 * ({@code rontolisp.internal.Dates}), and of a {@code java.util.Calendar}, which the
 * library reads in its own. A letter that writes several is each of them, as the walk of
 * a control writes it ({@code java.util.Conversions}), and what it refuses is the first
 * of them the argument has no field for: known here, by the type.
 *
 * <p>
 * The words are English's, which is what a format of no locale writes and one of
 * {@code Locale.US} or {@code Locale.ENGLISH}: a letter that writes one is the walk's in
 * any other ({@link #isWord}).
 */
final class JavaFormatTimes {

	private static final String DATE = "java.util.Date";

	private static final String CALENDAR = "java.util.Calendar";

	private static final String DATES = "rontolisp.internal.Dates";

	private static final String INSTANT = "java.time.Instant";

	private static final String LOCAL_DATE = "java.time.LocalDate";

	private static final String ZONED = "java.time.ZonedDateTime";

	private static final String ZONE_OFFSET = "java.time.ZoneOffset";

	/**
	 * The fields the classes of {@code java.time} have, each by the letter that writes
	 * its number: the hour, the minute, the second and the nanosecond; the year, the
	 * month, the day of the month, of the year and of the week; the offset, the zone and
	 * the seconds of the epoch.
	 */
	private static final Map<String, String> FIELDS = Map.ofEntries(Map.entry(LOCAL_DATE, "Ymdja"),
			Map.entry("java.time.LocalTime", "HMSN"), Map.entry("java.time.LocalDateTime", "HMSNYmdja"),
			Map.entry(ZONED, "HMSNYmdjazZs"), Map.entry("java.time.OffsetDateTime", "HMSNYmdjazZs"),
			Map.entry("java.time.OffsetTime", "HMSNzZ"), Map.entry(INSTANT, "Ns"),
			Map.entry("java.time.YearMonth", "Ym"), Map.entry("java.time.Year", "Y"),
			Map.entry("java.time.MonthDay", "md"), Map.entry("java.time.Month", "m"),
			Map.entry("java.time.DayOfWeek", "a"), Map.entry(ZONE_OFFSET, "zZ"));

	/** The member answering a field of more than one of them. */
	private static final Map<Character, String> MEMBERS = Map.of('H', "getHour", 'M', "getMinute", 'S', "getSecond",
			'N', "getNano", 'Y', "getYear", 'm', "getMonthValue", 'd', "getDayOfMonth", 'j', "getDayOfYear", 's',
			"toEpochSecond");

	/**
	 * The fields {@code Dates.fields} answers of an instant's milliseconds, in order, and
	 * {@code Calendar.formatted} of a calendar, the milliseconds after them.
	 */
	private static final String OF_MILLIS = "YmdaHMSLzjQ";

	/**
	 * What a letter that writes others writes: their letters, and the texts between them
	 * as they are. The year of an ISO date is {@code F}'s own, the capital half of a day
	 * {@code P}'s, which no control names.
	 */
	private static final Map<Character, String> COMPOSED = Map.of('R', "H:M", 'T', "H:M:S", 'r', "I:M:S P", 'D',
			"m/d/y", 'F', "F-m-d", 'c', "a b d H:M:S Z Y");

	/** The letters that write a word, which a locale has its own of. */
	private static final String WORDS = "BbhAapZrc";

	private final Context lowering;

	/** The argument, no {@code null}. */
	private final Typed argument;

	/** The variable of the fields of an instant's milliseconds, bound where asked for. */
	private final Function<LispVal, LispVal> bound;

	/** Whether the letters are written in capitals. */
	private final boolean capitals;

	/**
	 * @param lowering the lowering the format is called from
	 * @param argument the argument, a variable that is no {@code null}
	 * @param capitals whether the letters are written in capitals
	 * @param bound binds the array of an instant's fields, once for all the letters of
	 * its argument, and answers its variable
	 */
	JavaFormatTimes(Context lowering, Typed argument, boolean capitals, Function<LispVal, LispVal> bound) {
		this.lowering = lowering;
		this.argument = argument;
		this.capitals = capitals;
		this.bound = bound;
	}

	/** Whether a letter writes a word a locale has its own of. */
	static boolean isWord(char letter) {
		return WORDS.indexOf(letter) >= 0;
	}

	/** How many parts a letter writes. */
	static int parts(char letter) {
		return written(letter).length();
	}

	private static String written(char letter) {
		return COMPOSED.getOrDefault(letter, String.valueOf(letter));
	}

	/**
	 * Whether the fields of an argument of a type are told here: whichever of them it
	 * has.
	 */
	static boolean tells(JavaType type) {
		return isMillis(type) || (type instanceof ClassType named && FIELDS.containsKey(named.declaration().name));
	}

	/**
	 * Whether a type is a {@code long}, its box, a {@code Date} or a {@code Calendar}: of
	 * an instant, whose fields the library answers in one array.
	 */
	private static boolean isMillis(JavaType type) {
		return type == Primitive.LONG || JavaIntrinsics.unboxed(type) == Primitive.LONG || isCalendar(type)
				|| (type instanceof ClassType named && named.declaration().isUnder(DATE));
	}

	private static boolean isCalendar(JavaType type) {
		return type instanceof ClassType named && named.declaration().isUnder(CALENDAR);
	}

	/**
	 * The letter a JDK names where it refuses a type whose fields are told here under a
	 * letter: the first of those it writes that the type has no field for, or
	 * {@code null} where it has them all.
	 */
	static @Nullable Character refused(char letter, JavaType type) {
		if (isMillis(type)) {
			return null;
		}
		String fields = fields(((ClassType) type).declaration().name);
		for (char each : written(letter).toCharArray()) {
			if (Character.isLetter(each) && fields.indexOf(field(each)) < 0) {
				return each;
			}
		}
		return null;
	}

	/** The fields a class has that has any. */
	private static String fields(String name) {
		return Objects.requireNonNull(FIELDS.get(name), name);
	}

	/** The field a letter that writes one reads. */
	private static char field(char letter) {
		return switch (letter) {
			case 'I', 'k', 'l', 'p', 'P' -> 'H';
			case 'L' -> 'N';
			case 'C', 'y', 'F' -> 'Y';
			case 'B', 'b', 'h' -> 'm';
			case 'e' -> 'd';
			case 'A' -> 'a';
			case 'Q' -> 's';
			default -> letter;
		};
	}

	/** The texts a letter writes, each a string: none but a literal is another's. */
	List<LispVal> texts(char letter) {
		List<LispVal> texts = new ArrayList<>();
		for (char each : written(letter).toCharArray()) {
			texts.add(Character.isLetter(each) ? text(each) : string(String.valueOf(each)));
		}
		return texts;
	}

	private LispVal text(char letter) {
		boolean millis = isMillis(this.argument.type());
		char field = millis && "LN".indexOf(letter) >= 0 ? 'L' : field(letter);
		if (field == 'Z') {
			return cased(zone());
		}
		if (field == 's') {
			return decimal(seconds(letter));
		}
		LispVal value = millis ? ofMillis(field) : ofTime(field).form();
		return switch (letter) {
			case 'k', 'e' -> decimal(value);
			case 'I' -> digits(clock(value), 2);
			case 'l' -> decimal(clock(value));
			case 'L' -> digits(millis ? value : call("truncate", value, integer(1_000_000)), 3);
			case 'N' -> millis ? call("%string-concat", digits(value, 3), string("000000")) : digits(value, 9);
			case 'p', 'P' -> {
				boolean upper = this.capitals || letter == 'P';
				yield call("if", call("<", value, integer(12)), string(upper ? "AM" : "am"),
						string(upper ? "PM" : "pm"));
			}
			case 'z' -> runtimeCall("offset-text", value);
			case 'B' -> cased(word("month", value));
			case 'b', 'h' -> cased(word("shortMonth", value));
			case 'A' -> cased(word("day", value));
			case 'a' -> cased(word("shortDay", value));
			case 'C' -> digits(call("truncate", era(value), integer(100)), 2);
			case 'Y' -> digits(era(value), 4);
			case 'y' -> digits(call("rem", era(value), integer(100)), 2);
			case 'F' -> millis ? digits(value, 4) : runtimeCall("iso-year", value);
			case 'j' -> digits(value, 3);
			default -> digits(value, 2);
		};
	}

	/** A field of a class of {@code java.time}. */
	private Typed ofTime(char field) {
		String name = ((ClassType) this.argument.type()).declaration().name;
		if (field == 'z') {
			return asks(name.equals(ZONE_OFFSET) ? this.argument : asks(this.argument, "getOffset"), "getTotalSeconds");
		}
		boolean one = fields(name).length() == 1;
		if (field == 'a' && !one) {
			// the enum of the days has no part in it
			Typed date = name.equals(LOCAL_DATE) ? this.argument : asks(this.argument, "toLocalDate");
			return number(this.lowering.library(JavaIntrinsics.CONVERSIONS, "weekday", List.of(date.form())),
					Primitive.INT);
		}
		if (one) {
			// a year, a month and a day of the week are their number, Sunday the seventh
			Typed value = asks(this.argument, "getValue");
			return field == 'a' ? number(call("rem", value.form(), integer(7)), Primitive.INT) : value;
		}
		return asks(this.argument,
				name.equals(INSTANT) && field == 's' ? "getEpochSecond" : Objects.requireNonNull(MEMBERS.get(field)));
	}

	private Typed asks(Typed object, String member) {
		Typed answer = this.lowering.asks(object, member);
		return number(answer.form(), answer.type());
	}

	private static Typed number(LispVal form, JavaType type) {
		return new Typed(JavaForms.asserted(type, form), type);
	}

	/** A field of an instant's milliseconds, an {@code int}. */
	private LispVal ofMillis(char field) {
		return JavaForms.signed(call("aref", JavaForms.vector(new ArrayType(Primitive.LONG), millisFields()),
				integer(OF_MILLIS.indexOf(field))), Integer.SIZE);
	}

	private LispVal millisFields() {
		return this.bound.apply(isCalendar(this.argument.type())
				? this.lowering.library(CALENDAR, "formatted", List.of(this.argument.form()))
				: this.lowering.library(DATES, "fields", List.of(millis())));
	}

	private LispVal millis() {
		if (isCalendar(this.argument.type())) {
			return JavaForms.asserted(Primitive.LONG, call("aref",
					JavaForms.vector(new ArrayType(Primitive.LONG), millisFields()), integer(OF_MILLIS.indexOf('Q'))));
		}
		return this.argument.type() == Primitive.LONG ? this.argument.form()
				: JavaForms.asserted(Primitive.LONG,
						this.argument.type() instanceof ClassType named && named.declaration().isUnder(DATE)
								? this.lowering.asks(this.argument, "getTime").form()
								: call("car", this.argument.form()));
	}

	/** The seconds of the epoch, {@code Q}'s thousandths of them. */
	private LispVal seconds(char letter) {
		if (isMillis(this.argument.type())) {
			return letter == 'Q' ? millis()
					: JavaForms.asserted(Primitive.LONG, call("truncate", millis(), integer(1000)));
		}
		LispVal seconds = ofTime('s').form();
		return letter == 's' ? seconds
				: JavaForms.wrap(Primitive.LONG,
						call("+", JavaForms.wrap(Primitive.LONG, call("*", seconds, integer(1000))),
								call("truncate", ofTime('N').form(), integer(1_000_000))));
	}

	private LispVal zone() {
		if (isCalendar(this.argument.type())) {
			// in English (1)
			return this.lowering.library(CALENDAR, "zoneNamed",
					List.of(this.argument.form(), millisFields(), integer(1)));
		}
		if (isMillis(this.argument.type())) {
			return this.lowering.library(DATES, "zoneName", List.of(millisFields()));
		}
		String name = ((ClassType) this.argument.type()).declaration().name;
		return name.equals(ZONED)
				? this.lowering.library(JavaIntrinsics.CONVERSIONS, "zone", List.of(this.argument.form()))
				: this.lowering
					.asks(name.equals(ZONE_OFFSET) ? this.argument : this.lowering.asks(this.argument, "getOffset"),
							"getId")
					.form();
	}

	private LispVal word(String member, LispVal value) {
		return this.lowering.library(JavaIntrinsics.CONVERSIONS, member, List.of(value));
	}

	/** The year of its era: a millisecond's is one already. */
	private LispVal era(LispVal year) {
		return isMillis(this.argument.type()) ? year
				: JavaForms.asserted(Primitive.INT, runtimeCall("year-of-era", year));
	}

	private static LispVal clock(LispVal hour) {
		return JavaForms.asserted(Primitive.INT, runtimeCall("clock-hour", hour));
	}

	private LispVal cased(LispVal text) {
		return this.capitals ? call("%string-upcase-piece", text) : text;
	}

	private static LispVal decimal(LispVal number) {
		return call("%decimal-piece", number);
	}

	/** A number of so many digits at least. */
	private static LispVal digits(LispVal number, int count) {
		return runtimeCall("pad", decimal(number), integer(count), JavaForms.NIL, string("0"));
	}

}
