package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.java.JavaEmitter.Typed;
import am.ik.rontolisp.java.JavaFormatControls.Refusal;
import am.ik.rontolisp.java.JavaFormatControls.Specifier;
import am.ik.rontolisp.java.JavaType.Primitive;
import org.jspecify.annotations.Nullable;

import static am.ik.rontolisp.java.JavaForms.call;
import static am.ik.rontolisp.java.JavaForms.integer;
import static am.ik.rontolisp.java.JavaForms.string;

/**
 * A format's control joined of texts known where it is compiled and of whole numbers only
 * the run knows, each a width, a precision or digits of the text: {@code "%-" + width +
 * "s"}. So is a value of another type whose text holds no {@code %}, a part of the
 * control's text alone: {@code indent + "%s"}. {@link JavaFormatControls} reads the
 * control with a number of no program's own standing for each ({@link #control}), and
 * what a JDK refuses of a number -- as a width zero, and a negative one behind a flag
 * that takes none, as a precision a negative one -- is asked of it ahead of the first
 * text ({@link #refusals}).
 */
final class JavaFormatNumbers {

	/** The first of the numbers standing for the run's: no width there is memory for. */
	private static final int FIRST = 2_147_480_000;

	/** The most numbers a control is read with. */
	private static final int MOST = 16;

	private final List<Object> parts;

	/** The run's numbers in order, each a variable or a literal once it is held. */
	private final List<LispVal> numbers = new ArrayList<>();

	/** The places of the numbers in {@link #parts}. */
	private final List<Integer> places;

	/** The numbers that are widths a negative one is a left-justified one of. */
	private final List<Integer> either = new ArrayList<>();

	private final List<Asked> asked = new ArrayList<>();

	/**
	 * What a JDK refuses of one of the numbers.
	 *
	 * @param number the number's place among them
	 * @param zero the refusal of zero, or {@code null}
	 * @param negative the refusal of a negative one, or {@code null}
	 * @param first the number whose first character the refusal of a negative one names,
	 * a JDK's name of what is no specifier, or -1
	 * @param least the refusal of the least {@code int}, whose digits are no width, where
	 * it is not every negative one's; or {@code null}
	 */
	private record Asked(int number, @Nullable Refusal zero, @Nullable Refusal negative, int first,
			@Nullable Refusal least) {
	}

	private JavaFormatNumbers(List<Object> parts) {
		this.parts = parts;
		this.places = IntStream.range(0, parts.size()).filter(i -> parts.get(i) instanceof Typed).boxed().toList();
	}

	/**
	 * A control read with its numbers, or {@code null} where one of them is no width, no
	 * precision and no text, or what a JDK makes of it is not told by its sign.
	 * @param parts what the control is joined of ({@code Context.joinedTexts})
	 */
	static @Nullable JavaFormatNumbers of(List<Object> parts) {
		JavaFormatNumbers numbers = new JavaFormatNumbers(parts);
		return numbers.places.size() <= MOST && numbers.isRead() ? numbers : null;
	}

	/** The numbers, in the order they are evaluated in. */
	List<Typed> given() {
		return this.places.stream().map(place -> (Typed) this.parts.get(place)).toList();
	}

	/** Gives a number's variable, or itself where it is a literal, in order. */
	void holds(LispVal number) {
		this.numbers.add(number);
	}

	/**
	 * Whether the value at a place among them is no {@code int}: its text, which holds no
	 * {@code %} and is held for it, is of the control's own and neither a width nor a
	 * precision.
	 */
	boolean isText(int number) {
		JavaType type = given().get(number).type();
		return type != Primitive.INT && (!type.isBelowInt() || type == Primitive.CHAR);
	}

	/** Whether one of them is a text ({@link #isText}). */
	boolean holdsTexts() {
		return IntStream.range(0, this.places.size()).anyMatch(this::isText);
	}

	/** The control, with the number of its own standing for each of the run's. */
	String control() {
		return control(i -> String.valueOf(FIRST + i));
	}

	private String control(IntFunction<String> number) {
		StringBuilder control = new StringBuilder();
		int next = 0;
		for (Object part : this.parts) {
			control.append(part instanceof String text ? text : number.apply(next++));
		}
		return control.toString();
	}

	/** The refusal of the control where two of its numbers are others. */
	private @Nullable Refusal refusal(int one, String its, int other, String others, boolean standing) {
		return JavaFormatControls
			.refusal(control(i -> i == one ? its : i == other ? others : standing ? String.valueOf(FIRST + i) : "1"));
	}

	private @Nullable Refusal refusal(int one, String its) {
		return refusal(one, its, one, its, true);
	}

	private boolean isRead() {
		String control = control();
		List<Object> read = JavaFormatControls.parts(control);
		if (read == null || this.parts.stream().anyMatch(part -> part instanceof String text && isStanding(text))) {
			return false;
		}
		int count = this.places.size();
		int seen = 0;
		boolean[] swapped = new boolean[count];
		for (Object part : read) {
			if (part instanceof String text) {
				seen += texts(text).size() / 2;
				continue;
			}
			Specifier specifier = (Specifier) part;
			int width = number(specifier.width());
			int precision = number(specifier.precision());
			if (((width >= 0 || precision >= 0) && "%n".indexOf(specifier.conversion()) >= 0)
					|| (width >= 0 && isText(width)) || (precision >= 0 && isText(precision))) {
				return false;
			}
			seen += (width >= 0 ? 1 : 0) + (precision >= 0 ? 1 : 0);
			if (width >= 0 && precision >= 0) {
				swapped[width] = true;
			}
		}
		if (seen != count) {
			return false;
		}
		for (int i = 0; i < count; i++) {
			Refusal negative = refusal(i, "-1");
			Refusal least = refusal(i, String.valueOf(Integer.MIN_VALUE));
			Asked one = new Asked(i, refusal(i, "0"), negative, first(negative, i),
					Objects.equals(negative, least) ? null : least);
			boolean told = Objects.equals(negative, refusal(i, "-23")) && told(one.zero(), i, "0")
					&& (one.first() >= 0 || told(negative, i, "-1")) && (Objects.equals(negative, least)
							|| least != null && told(least, i, String.valueOf(Integer.MIN_VALUE)));
			if (!told) {
				return false;
			}
			if (negative == null) {
				this.either.add(i);
			}
			this.asked.add(one);
		}
		// of a width and a precision of one specifier the precision is read first
		for (int i = 0; i + 1 < count; i++) {
			if (swapped[i]) {
				this.asked.add(i, this.asked.remove(i + 1));
			}
		}
		return IntStream.range(0, count).allMatch(i -> IntStream.range(i + 1, count).allMatch(j -> inOrder(i, j)));
	}

	/**
	 * Whether a refusal reads the same whatever the other numbers are, but where it names
	 * one of them whole, as its own digits.
	 */
	private boolean told(@Nullable Refusal refusal, int number, String its) {
		Refusal others = refusal(number, its, number, its, false);
		if (refusal == null || others == null) {
			return refusal == others;
		}
		StringBuilder message = new StringBuilder();
		for (Object part : texts(refusal.message())) {
			message.append(part instanceof String text ? text : "1");
		}
		return refusal.exception().equals(others.exception()) && message.toString().equals(others.message());
	}

	/**
	 * The number right behind a {@code %} whose first character is all a negative
	 * number's refusal names, or -1.
	 */
	private int first(@Nullable Refusal negative, int number) {
		return negative == null ? -1
				: IntStream.range(0, this.places.size())
					.filter(i -> i != number && this.places.get(i) > 0
							&& this.parts.get(this.places.get(i) - 1) instanceof String text && text.endsWith("%"))
					.filter(i -> List.of(String.valueOf(FIRST + i), "7", "-7")
						.stream()
						.allMatch(its -> new Refusal(negative.exception(), named(its))
							.equals(refusal(number, "-1", i, its, true))))
					.findFirst()
					.orElse(-1);
	}

	private static String named(String number) {
		return UNKNOWN + number.charAt(0) + "'";
	}

	/** How a JDK begins to name what is no conversion. */
	private static final String UNKNOWN = "Conversion = '";

	/**
	 * Whether what is refused of two numbers asked in turn is what a JDK refuses of both.
	 */
	private boolean inOrder(int first, int second) {
		Asked one = this.asked.get(first);
		Asked other = this.asked.get(second);
		for (String its : List.of("0", "-1")) {
			for (String others : List.of("0", "-1")) {
				Refusal ones = its.equals("0") ? one.zero() : one.negative();
				Refusal theirs = others.equals("0") ? other.zero() : other.negative();
				Refusal expected = ones != null ? ones : theirs;
				Refusal both = refusal(one.number(), its, other.number(), others, true);
				boolean character = ones != null && one.first() == other.number() && its.equals("-1");
				if (expected == null ? both != null
						: both == null || !expected.exception().equals(both.exception())
								|| !(character ? named(others) : given(expected, one, its, other, others))
									.equals(both.message())) {
					return false;
				}
			}
		}
		return true;
	}

	/** A refusal's message where two numbers are these. */
	private String given(Refusal refusal, Asked one, String its, Asked other, String others) {
		StringBuilder message = new StringBuilder();
		for (Object part : texts(refusal.message())) {
			message.append(part instanceof String text ? text : (int) part == one.number() ? its
					: (int) part == other.number() ? others : String.valueOf(FIRST + (int) part));
		}
		return message.toString();
	}

	/** The place of the number a width or a precision stands for, or -1. */
	private int number(@Nullable Integer standing) {
		int number = standing == null ? -1 : standing - FIRST;
		return number < this.places.size() ? number : -1;
	}

	private static boolean isStanding(String text) {
		return text.contains(String.valueOf(FIRST).substring(0, 7));
	}

	/**
	 * A text and what stands in it: texts, the first and the last among them, and between
	 * two of them the place of a number.
	 */
	private List<Object> texts(String text) {
		List<Object> texts = new ArrayList<>();
		int from = 0;
		for (int i = 0; i < this.places.size(); i++) {
			String standing = String.valueOf(FIRST + i);
			int at = text.indexOf(standing, from);
			if (at >= 0) {
				texts.add(text.substring(from, at));
				texts.add(i);
				from = at + standing.length();
			}
		}
		texts.add(text.substring(from));
		return texts;
	}

	/** Whether a width or a precision is a number of the run's. */
	boolean isGiven(@Nullable Integer count) {
		return number(count) >= 0;
	}

	/** Whether a width that is a number of the run's can be negative. */
	boolean isEither(int width) {
		return this.either.contains(number(width));
	}

	/** Whether a refusal names a number of the run's. */
	boolean isNamed(Refusal refusal) {
		return texts(refusal.message()).size() > 1;
	}

	/** A width or a precision as a form. */
	LispVal form(int count) {
		int number = number(count);
		return number < 0 ? integer(count) : this.numbers.get(number);
	}

	/** The texts of a part of the control outside its specifiers. */
	List<LispVal> forms(String text) {
		List<LispVal> forms = new ArrayList<>();
		for (Object part : texts(text)) {
			if (part instanceof String known) {
				if (!known.isEmpty()) {
					forms.add(string(known));
				}
			}
			else {
				LispVal held = this.numbers.get((int) part);
				forms.add(isText((int) part) ? held : call("%decimal-piece", held));
			}
		}
		return forms;
	}

	/**
	 * What is asked of the numbers, in the order a JDK reads them.
	 * @param raise raises an exception's class of a message
	 */
	List<LispVal> refusals(BiFunction<String, LispVal, LispVal> raise) {
		List<LispVal> refusals = new ArrayList<>();
		for (Asked one : this.asked) {
			LispVal number = this.numbers.get(one.number());
			LispVal isZero = call("=", number, integer(0));
			LispVal isLeast = call("=", number, integer(Integer.MIN_VALUE));
			LispVal zero = raised(one.zero(), -1, raise);
			LispVal least = raised(one.least(), -1, raise);
			LispVal negative = raised(one.negative(), one.first(), raise);
			if (negative != null && least != null) {
				negative = call("if", isLeast, least, negative);
			}
			if (zero != null && negative != null) {
				refusals
					.add(call("if", call(">", number, integer(0)), JavaForms.NIL, call("if", isZero, zero, negative)));
				continue;
			}
			if (zero != null) {
				refusals.add(call("if", isZero, zero, JavaForms.NIL));
			}
			if (negative != null) {
				refusals.add(call("if", call("<", number, integer(0)), negative, JavaForms.NIL));
			}
			else if (least != null) {
				refusals.add(call("if", isLeast, least, JavaForms.NIL));
			}
		}
		return refusals;
	}

	private @Nullable LispVal raised(@Nullable Refusal refusal, int first, BiFunction<String, LispVal, LispVal> raise) {
		if (refusal == null) {
			return null;
		}
		List<LispVal> forms = first < 0 ? forms(refusal.message())
				: List.of(string(UNKNOWN),
						call("%substring", call("%decimal-piece", this.numbers.get(first)), integer(0), integer(1)),
						string("'"));
		LispVal message = forms.get(0);
		for (LispVal form : forms.subList(1, forms.size())) {
			message = call("%string-concat", message, form);
		}
		return raise.apply(refusal.exception(), message);
	}

}
