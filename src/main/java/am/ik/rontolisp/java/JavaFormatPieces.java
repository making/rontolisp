package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.java.JavaEmitter.Context;
import am.ik.rontolisp.java.JavaEmitter.Elements;
import am.ik.rontolisp.java.JavaEmitter.Formatted;
import am.ik.rontolisp.java.JavaEmitter.Invocation;
import am.ik.rontolisp.java.JavaEmitter.Texts;
import am.ik.rontolisp.java.JavaEmitter.Typed;
import am.ik.rontolisp.java.JavaFormatControls.Refusal;
import am.ik.rontolisp.java.JavaFormatControls.Specifier;
import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import org.jspecify.annotations.Nullable;

import static am.ik.rontolisp.java.JavaForms.call;
import static am.ik.rontolisp.java.JavaForms.cl;
import static am.ik.rontolisp.java.JavaForms.integer;
import static am.ik.rontolisp.java.JavaForms.list;
import static am.ik.rontolisp.java.JavaForms.runtimeCall;
import static am.ik.rontolisp.java.JavaForms.string;

/**
 * A format whose control is one of texts known where the program is compiled, lowered
 * where it is called to the text of each of its pieces. The run time's walk of a control
 * ({@code %java-format} in {@code java.lisp}) holds every conversion a control can name;
 * a call read here holds the ones it names, each as the static type of its argument
 * decides it: the text of a number, an object, a date or a {@code char}, the refusal of a
 * class the conversion does not take, or, of an argument whose class is known only where
 * the program runs, the run time's part of the walk for that one conversion. What a JDK
 * refuses of the control before it writes anything, and an argument the control lacks,
 * are refusals here too. The walk is left a control computed where the program runs, an
 * array of arguments given as it is, a {@code Formattable}'s {@code %s}, a {@code %t} of
 * what no type tells the fields of or in the words of a locale, and a long control of a
 * program that holds the walk.
 *
 * <p>
 * What each conversion writes is the walk's rule for that type ({@code %java-format-one}
 * and {@code %java-format-float}), a flag a function of the text of a number both call;
 * {@code format-renders-the-conversions-programs-write} of {@code java-spec.yaml} asks
 * both, beside a JDK.
 */
final class JavaFormatPieces {

	private static final String NULL = "null";

	private static final String DECIMAL = "java.math.BigDecimal";

	private static final String INTEGER = "java.math.BigInteger";

	private static final String STRING = "java.lang.String";

	/** The refusal of an argument of a class its conversion does not take. */
	private static final String CONVERSION = "java.util.IllegalFormatConversionException";

	/** The refusal of a flag its conversion does not take of its argument. */
	private static final String FLAGS = "java.util.FormatFlagsConversionMismatchException";

	/** The refusal of a number under {@code %c} that is no code point. */
	private static final String CODE_POINT = "java.util.IllegalFormatCodePointException";

	/** The digits a double's conversion of no precision has. */
	private static final int PLACES = 6;

	/**
	 * The most parts a control is written by where the walk is there anyway: one call of
	 * the walk is fewer bytes than more of them. Three are faster than it, not fewer
	 * bytes, so an exception's text has one part less.
	 */
	private static final int FEW = 3;

	private final Context lowering;

	private final int pos;

	/**
	 * Whether the program runs nothing of its own between the texts: a {@code Date} it
	 * may change there is read where each text is written.
	 */
	private final boolean quiet;

	/** The array each conversion reads its argument of, or {@code null}. */
	private @Nullable LispVal array;

	/** The kinds of argument it holds, {@code null} where its type tells them. */
	private @Nullable Set<Formatted> kinds;

	/**
	 * The widths and the precisions only the run knows, {@code null} where it knows none.
	 */
	private final @Nullable JavaFormatNumbers numbers;

	/** The variables holding arguments, the type of each and what each is bound to. */
	private final List<LispSymbol> variables = new ArrayList<>();

	private final List<JavaType> types = new ArrayList<>();

	private final List<LispVal> bindings = new ArrayList<>();

	/** The variables of {@link #variables} that hold no {@code null}. */
	private final Set<LispVal> present = Collections.newSetFromMap(new IdentityHashMap<>());

	/** The variables holding the fields of an instant's milliseconds, by its argument. */
	private final Map<Integer, LispVal> fields = new HashMap<>();

	/** What is asked once the arguments have their values, ahead of the first text. */
	private final List<LispVal> asked = new ArrayList<>();

	/**
	 * Whether the control is the text at each place among those it can be, but the last.
	 */
	private final List<LispVal> tests = new ArrayList<>();

	/**
	 * The format as each control writes it, of controls of as many conversions as one:
	 * their texts and their conversions chosen one by one.
	 */
	private final List<Pieces> controls = new ArrayList<>();

	/** The texts of a control in order. */
	private static final class Pieces {

		/** No two literal ones side by side. */
		private final List<LispVal> texts = new ArrayList<>();

		/**
		 * Whether the last text is a string made for it: a number's or a character's, but
		 * a constant's, which a later pass writes as a literal.
		 */
		private boolean made;

		/** The refusal raised behind the texts, which nothing follows. */
		private @Nullable LispVal refused;

		private void add(LispVal text, boolean made) {
			int last = this.texts.size() - 1;
			if (text instanceof LispString literal && literal.value().isEmpty()) {
				return;
			}
			this.made = made;
			if (last >= 0 && this.texts.get(last) instanceof LispString before && text instanceof LispString after) {
				this.texts.set(last, string(before.value() + after.value()));
			}
			else {
				this.texts.add(text);
			}
		}

	}

	/**
	 * A conversion of a control.
	 *
	 * @param specifier its specifier, what names its argument left out
	 * @param argument the place of the argument it takes
	 * @param written the specifier as the refusal of a missing argument spells it, where
	 * only the run tells whether there is one, else {@code null}
	 */
	private record Taken(Specifier specifier, int argument, @Nullable String written) {

		Taken {
			specifier = new Specifier(null, specifier.flags().replace("<", ""), specifier.width(),
					specifier.precision(), specifier.conversion(), specifier.suffix(), 0);
		}

	}

	private JavaFormatPieces(Context lowering, @Nullable JavaFormatNumbers numbers, boolean quiet, int pos) {
		this.lowering = lowering;
		this.numbers = numbers;
		this.quiet = quiet;
		this.pos = pos;
	}

	/**
	 * The pieces of a format, or {@code null} for one the walk writes.
	 * @param lowering the lowering the format is called from
	 * @param control the control
	 * @param array the array of the arguments
	 * @param english whether a {@code %t} writes English's words: no locale is given or
	 * set that may have others
	 * @param apart whether each text is written on its own ({@link #written})
	 * @param opened what refuses the format once the arguments have their values, ahead
	 * of anything else, or {@code null}
	 * @param pos the call's position
	 * @return the pieces, or {@code null}
	 */
	static @Nullable JavaFormatPieces of(Context lowering, Typed control, Typed array, boolean english, boolean apart,
			@Nullable LispVal opened, int pos) {
		List<Typed> spread = lowering.spread(array);
		Elements elements = spread != null ? null : lowering.elementsRead(array);
		if (spread == null && elements == null) {
			return null;
		}
		List<String> texts = lowering.knownTexts(control);
		JavaFormatNumbers numbers = null;
		if (spread != null && texts == null && !lowering.walksEvery(spread)) {
			List<Object> parts = lowering.joinedTexts(control);
			numbers = parts == null ? null : JavaFormatNumbers.of(parts);
			texts = numbers == null ? null : List.of(numbers.control());
		}
		boolean absent = lowering.holdsNull(control);
		boolean told = texts != null && (numbers == null || !numbers.holdsTexts());
		if (texts == null) {
			Texts given = lowering.givenTexts(control);
			if (given != null) {
				// one given no text is null, or read where nothing runs
				absent = given.absent() || given.each().isEmpty();
				texts = given.each().isEmpty() ? List.of("") : given.each();
			}
		}
		if (texts == null) {
			return null;
		}
		int count = spread != null ? spread.size() : Integer.MAX_VALUE;
		List<List<Object>> controls = texts.stream().map(text -> steps(text, count)).toList();
		List<Object> all = controls.stream().flatMap(List::stream).toList();
		// of an array each conversion reads its own argument (element)
		List<Typed> arguments = spread != null ? spread : Collections.nCopies(
				all.stream().mapToInt(step -> step instanceof Taken taken ? taken.argument() + 1 : 1).max().orElse(1),
				new Typed(array.form(), Objects.requireNonNull(elements).type()));
		if (!all.stream()
			.allMatch(step -> !(step instanceof Taken taken) || ((spread != null || taken.specifier().suffix() == 0)
					&& writes(lowering, taken.specifier(), arguments.get(taken.argument()).type(), english)))) {
			return null;
		}
		if (numbers != null) {
			JavaFormatNumbers given = numbers;
			if (!all.stream().allMatch(step -> writes(given, step))) {
				return null;
			}
			lowering.readsJoined(control);
		}
		else {
			boolean asked = spread == null || all.stream()
				.anyMatch(step -> step instanceof Taken taken
						&& isTold(lowering, taken.specifier(), arguments.get(taken.argument()).type()));
			int few = lowering.isExceptional() ? FEW - 1 : FEW;
			if ((asked || all.stream().mapToInt(JavaFormatPieces::parts).sum() > few)
					&& all.stream().allMatch(step -> walked(lowering, step)) && (elements == null
							? lowering.walksFormats(arguments) : lowering.walksFormats(elements.kinds()))) {
				return null;
			}
		}
		if ((!told || spread == null) && !lowering.sparesWalk(all.stream().mapToInt(JavaFormatPieces::parts).sum())) {
			return null;
		}
		JavaFormatPieces pieces = new JavaFormatPieces(lowering, numbers, isQuiet(all, arguments), pos);
		if (opened != null) {
			pieces.asked.add(opened);
		}
		if (numbers != null) {
			pieces.count(numbers, arguments);
		}
		else {
			pieces.choose(control, texts, absent, spread != null ? spread : List.of(array));
		}
		if (elements != null) {
			pieces.kinds = lowering.holdsBoxes(elements.type()) ? elements.kinds() : null;
			pieces.array = pieces.moves(array.form()) || !JavaForms.isSimple(array.form())
					? pieces.bound(array.form(), array.type()) : array.form();
		}
		List<List<Taken>> taken = controls.stream()
			.map(steps -> steps.stream().filter(Taken.class::isInstance).map(Taken.class::cast).toList())
			.toList();
		List<Typed> held = spread == null || (pieces.asked.isEmpty() && inline(controls, taken, arguments, apart))
				? arguments : pieces.held(arguments);
		boolean alike = all.stream().noneMatch(Refusal.class::isInstance)
				&& taken.stream().allMatch(each -> each.size() == taken.get(0).size());
		if (alike && numbers == null) {
			pieces.controls.add(pieces.chosen(controls.stream().map(JavaFormatPieces::spaced).toList(), held));
		}
		else {
			controls.forEach(steps -> pieces.controls.add(pieces.pieces(steps, held)));
		}
		return pieces;
	}

	/**
	 * What a control is written by where so many arguments are given: its texts, no two
	 * side by side, and its conversions ({@link Taken}), in order. The refusal of what a
	 * JDK refuses before it writes anything stands alone; that of a missing argument ends
	 * them, spelled as a JDK spells it.
	 * @param arguments how many, the greatest {@code int} where only the run tells
	 */
	private static List<Object> steps(String control, int arguments) {
		List<Object> parts = JavaFormatControls.parts(control);
		if (parts == null) {
			return List.of(Objects.requireNonNull(JavaFormatControls.refusal(control)));
		}
		List<Object> steps = new ArrayList<>();
		int next = 0;
		int last = -1;
		for (Object part : parts) {
			if (part instanceof Specifier specifier && specifier.conversion() != '%' && specifier.conversion() != 'n') {
				// the argument it takes, by the rules of an index and of <
				Integer index = specifier.index();
				last = specifier.flags().indexOf('<') >= 0 ? last : index != null ? index - 1 : next++;
				if (last < 0 || last >= arguments) {
					steps.add(JavaFormatControls.missing(specifier));
					return steps;
				}
				steps.add(new Taken(specifier, last,
						arguments == Integer.MAX_VALUE ? JavaFormatControls.spelled(specifier) : null));
				continue;
			}
			String text = !(part instanceof Specifier specifier) ? (String) part
					: specifier.conversion() == 'n' ? "\n" : padded("%", specifier);
			if (!steps.isEmpty() && steps.get(steps.size() - 1) instanceof String before) {
				steps.set(steps.size() - 1, before + text);
			}
			else {
				steps.add(text);
			}
		}
		return steps;
	}

	/** A control's steps with a text, an empty one if need be, around each conversion. */
	private static List<Object> spaced(List<Object> steps) {
		List<Object> spaced = new ArrayList<>(List.of(""));
		for (Object step : steps) {
			if (step instanceof Taken) {
				spaced.add(step);
				spaced.add("");
			}
			else {
				spaced.set(spaced.size() - 1, step);
			}
		}
		return spaced;
	}

	/**
	 * Whether a step of a control joined of numbers is written here: not a point of its
	 * own behind the digits of a precision that can be zero, nor a refusal naming one.
	 */
	private static boolean writes(JavaFormatNumbers numbers, Object step) {
		return step instanceof Taken taken
				? taken.specifier().flags().indexOf('#') < 0 || !numbers.isGiven(taken.specifier().precision())
				: !(step instanceof Refusal refusal) || !numbers.isNamed(refusal);
	}

	/** Whether no conversion of a format runs what the program declares. */
	private static boolean isQuiet(List<Object> steps, List<Typed> arguments) {
		return steps.stream()
			.allMatch(step -> !(step instanceof Taken taken) || taken.specifier().suffix() != 0
					|| settled(arguments.get(taken.argument()).type()));
	}

	/**
	 * Binds the numbers a control is joined of ahead of the arguments, and asks of each
	 * what a JDK refuses.
	 */
	private void count(JavaFormatNumbers numbers, List<Typed> arguments) {
		List<Typed> given = numbers.given();
		for (int i = 0; i < given.size(); i++) {
			List<Typed> later = new ArrayList<>(given.subList(i + 1, given.size()));
			later.addAll(arguments);
			Typed value = given.get(i);
			boolean text = numbers.isText(i);
			LispVal form = text ? this.lowering.stringOf(value, this.pos) : value.form();
			numbers.holds(stays(value.form(), later) ? form : bound(form, text ? JavaType.Null.NULL : Primitive.INT));
		}
		this.asked.addAll(numbers.refusals((exception, message) -> {
			this.lowering.raisesRefusal(exception);
			return runtimeCall("raise", string(exception), message);
		}));
	}

	/** How many parts of a text a step is: those a date's letter writes. */
	private static int parts(Object step) {
		return step instanceof Taken taken && taken.specifier().suffix() != 0
				? JavaFormatTimes.parts(taken.specifier().suffix()) : 1;
	}

	/**
	 * Whether the walk a program holds writes a part of a control with nothing the
	 * program would hold for it alone: a double's conversion, a hash code's or a date's
	 * only where another control names it. A refusal is never the walk's: it holds none
	 * of a control's own unless a control computed where the program runs can be refused.
	 */
	private static boolean walked(Context lowering, Object step) {
		if (!(step instanceof Taken taken)) {
			return !(step instanceof Refusal);
		}
		char conversion = Character.toLowerCase(taken.specifier().conversion());
		return ("hgfecat".indexOf(conversion) < 0 || lowering.namesConversion(conversion))
				&& ("Zc".indexOf(taken.specifier().suffix()) < 0 || lowering.namesConversion('Z'));
	}

	/**
	 * Whether a conversion of an argument of a type is one written here.
	 * @param english whether the words of a date are English's
	 */
	private static boolean writes(Context lowering, Specifier specifier, JavaType type, boolean english) {
		return switch (specifier.conversion()) {
			// an object that writes itself is asked where the walk is
			case 's', 'S' -> held(type) != null || isNamed(type, STRING) || type == JavaType.Null.NULL
					|| !lowering.makesUnder(JavaIntrinsics.FORMATTABLE);
			case 't', 'T' -> (english || !JavaFormatTimes.isWord(specifier.suffix()))
					&& (type == JavaType.Null.NULL || JavaFormatTimes.tells(type) || timeless(type) != null);
			default -> true;
		};
	}

	/**
	 * The name of the class of every value of a type that no {@code %t} takes, or
	 * {@code null} where only the run tells what it is.
	 */
	private static @Nullable String timeless(JavaType type) {
		Primitive held = held(type);
		if (held != null) {
			return boxName(held);
		}
		return type instanceof ClassType named && named.declaration().isFinal
				&& !named.declaration().isUnder("java.time.temporal.TemporalAccessor") ? named.declaration().binaryName
						: null;
	}

	/**
	 * Whether the run tells what an argument of a type is under a conversion
	 * ({@link #told}), which is the walk's own work where the program holds it.
	 */
	private static boolean isTold(Context lowering, Specifier specifier, JavaType type) {
		return "sSbBhH".indexOf(specifier.conversion()) < 0 && held(type) == null && lowering.holdsBoxes(type)
				&& type != JavaType.Null.NULL;
	}

	/** The primitive a type is or boxes, or {@code null}. */
	private static @Nullable Primitive held(JavaType type) {
		return type instanceof Primitive primitive ? primitive : JavaIntrinsics.unboxed(type);
	}

	/** Whether no value of a type is refused under a conversion. */
	private static boolean takes(Specifier specifier, JavaType type) {
		Primitive held = held(type);
		boolean fixed = isFixed(held);
		return switch (specifier.conversion()) {
			case 's', 'S' -> specifier.flags().indexOf('#') < 0;
			case 'b', 'B', 'h', 'H' -> true;
			case 'd' -> fixed || isNamed(type, INTEGER);
			case 'x', 'X', 'o' -> fixed ? signs(specifier).isEmpty() : isNamed(type, INTEGER);
			case 'f', 'e', 'E', 'g', 'G' -> isFloating(held) || isNamed(type, DECIMAL);
			case 'a', 'A' -> isFloating(held);
			default -> held == Primitive.CHAR;
		};
	}

	/** Whether a type is of the whole numbers of a width of their own. */
	private static boolean isFixed(@Nullable Primitive held) {
		return held != null && held.isIntegral() && held != Primitive.CHAR;
	}

	private static boolean isFloating(@Nullable Primitive held) {
		return held != null && held.isFloating();
	}

	/**
	 * The flags of a {@code %x} or a {@code %o} that no number of a width of its own
	 * takes, whose bits it writes: a sign's and the parenthesis, in a JDK's order.
	 */
	private static String signs(Specifier specifier) {
		StringBuilder signs = new StringBuilder();
		specifier.flags().chars().filter(flag -> "+ (".indexOf(flag) >= 0).forEach(flag -> signs.append((char) flag));
		return signs.toString();
	}

	private static boolean isNamed(JavaType type, String name) {
		return type instanceof ClassType named && named.declaration().name.equals(name);
	}

	/**
	 * Whether the text of every value of a type is the value's alone, so that one
	 * argument may be written ahead of the evaluation of the next.
	 */
	private static boolean settled(JavaType type) {
		return held(type) != null || isNamed(type, STRING);
	}

	/**
	 * Whether each argument is evaluated where its one conversion is written: where every
	 * control has the same conversions, one of each argument in order, and nothing is
	 * written and no conversion refused ahead of the evaluation of another argument.
	 */
	private static boolean inline(List<List<Object>> controls, List<List<Taken>> taken, List<Typed> arguments,
			boolean apart) {
		List<Taken> first = taken.get(0);
		if (first.size() != arguments.size() || !taken.stream().allMatch(first::equals)
				|| controls.stream().anyMatch(steps -> steps.stream().anyMatch(Refusal.class::isInstance))) {
			return false;
		}
		if (arguments.size() == 1) {
			return !apart || controls.stream().allMatch(steps -> steps.get(0) instanceof Taken);
		}
		for (int i = 0; i < first.size(); i++) {
			JavaType type = arguments.get(i).type();
			if (first.get(i).argument() != i || !settled(type) || !takes(first.get(i).specifier(), type)) {
				return false;
			}
		}
		return !apart || first.isEmpty();
	}

	/**
	 * The arguments as conversions read them that no evaluation of an argument may
	 * follow: each a variable bound ahead of them all, but a literal, or a variable no
	 * later argument can assign, itself.
	 */
	private List<Typed> held(List<Typed> arguments) {
		List<Typed> held = new ArrayList<>();
		for (int i = 0; i < arguments.size(); i++) {
			Typed argument = arguments.get(i);
			held.add(argument.constant() != null || stays(argument.form(), arguments.subList(i + 1, arguments.size()))
					? argument : new Typed(boundPresent(argument), argument.type()));
		}
		return held;
	}

	/** A variable bound to an argument, known to be no {@code null} where that is. */
	private LispSymbol boundPresent(Typed argument) {
		boolean present = isPresent(argument);
		LispSymbol variable = bound(argument.form(), argument.type());
		if (present) {
			this.present.add(variable);
		}
		return variable;
	}

	private boolean isPresent(Typed argument) {
		return argument.type() instanceof Primitive || this.present.contains(argument.form())
				|| this.lowering.present(argument.form()) == argument.form();
	}

	/** Whether a form is a variable none of the arguments evaluated after it assigns. */
	private static boolean stays(LispVal form, List<Typed> later) {
		return JavaForms.isSimple(form) && (!(form instanceof LispSymbol)
				|| later.stream().allMatch(argument -> JavaForms.isSimple(argument.form())));
	}

	private LispSymbol bound(LispVal form, JavaType type) {
		LispSymbol variable = this.lowering.temporary();
		this.variables.add(variable);
		this.types.add(type);
		this.bindings.add(list(variable, form));
		return variable;
	}

	/**
	 * How the control tells which of its texts it is ({@link #tests}), evaluated ahead of
	 * the arguments: a conditional or a switch by what it chooses by, any other by a
	 * length no other of the texts has, or by the text. One that can be {@code null} is
	 * refused once the arguments have their values.
	 */
	private void choose(Typed control, List<String> texts, boolean absent, List<Typed> arguments) {
		if (control.constant() != null || control.form() instanceof LispString) {
			return;
		}
		int count = texts.size();
		LispVal choice = this.lowering.choice(control, texts);
		if (choice != null) {
			LispSymbol place = bound(choice, count == 2 ? Primitive.BOOLEAN : Primitive.INT);
			for (int i = 0; i < count - 1; i++) {
				this.tests.add(count == 2 ? place : call("=", place, integer(i)));
			}
			return;
		}
		if (count == 1 && !absent && JavaForms.isSimple(control.form())) {
			return;
		}
		LispVal held = stays(control.form(), arguments) && (count == 1 || !moves(control.form())) ? control.form()
				: bound(control.form(), control.type());
		if (absent) {
			this.asked.add(this.lowering.present(held));
		}
		for (String text : texts.subList(0, count - 1)) {
			int length = length(text);
			this.tests.add(texts.stream().filter(other -> length(other) == length).count() == 1
					? call("=", call("length", held), integer(length)) : call("equal", held, string(text)));
		}
	}

	/**
	 * Whether a variable can be another between two of its reads by a format: a static
	 * field's, which a conversion that runs the program's code can assign, or a thread.
	 */
	private boolean moves(LispVal form) {
		return (!this.quiet || this.lowering.threaded()) && !this.lowering.isLocal(form);
	}

	private static int length(String text) {
		return text.codePointCount(0, text.length());
	}

	/** One of forms by the text the control is, the last where it is no other. */
	private LispVal chosen(List<LispVal> each) {
		LispVal chosen = each.get(each.size() - 1);
		LispVal last = chosen;
		for (int i = each.size() - 2; i >= 0; i--) {
			LispVal form = each.get(i);
			boolean same = form == last || form instanceof LispString one && last instanceof LispString other
					&& one.value().equals(other.value());
			chosen = same ? chosen : call("if", this.tests.get(i), form, chosen);
		}
		return chosen;
	}

	/**
	 * The pieces of controls of as many conversions, each piece chosen by the control.
	 */
	private Pieces chosen(List<List<Object>> controls, List<Typed> arguments) {
		Pieces pieces = new Pieces();
		for (int at = 0; at < controls.get(0).size() && pieces.refused == null; at++) {
			int place = at;
			List<Object> steps = controls.stream().map(control -> control.get(place)).toList();
			if (steps.get(0) instanceof Taken taken && steps.stream().allMatch(taken::equals)) {
				convert(pieces, taken, arguments);
				continue;
			}
			List<LispVal> texts = new ArrayList<>();
			for (Object step : steps) {
				if (step instanceof Taken taken) {
					Pieces one = new Pieces();
					convert(one, taken, arguments);
					texts.add(one.refused != null ? one.refused : one.texts.isEmpty() ? string("") : joined(one.texts));
				}
				else {
					texts.add(string((String) step));
				}
			}
			pieces.add(chosen(texts), false);
		}
		return pieces;
	}

	/** The pieces of one control. */
	private Pieces pieces(List<Object> steps, List<Typed> arguments) {
		Pieces pieces = new Pieces();
		for (Object step : steps) {
			if (pieces.refused != null) {
				break;
			}
			switch (step) {
				case Taken taken -> convert(pieces, taken, arguments);
				case Refusal refusal -> pieces.refused = refuse(refusal.exception(), refusal.message());
				default -> (this.numbers == null ? List.of(string((String) step)) : this.numbers.forms((String) step))
					.forEach(text -> pieces.add(text, this.numbers != null && !this.numbers.holdsTexts()));
			}
		}
		return pieces;
	}

	/** Raises a refusal of the format's as the run time raises its own. */
	private LispVal refuse(String exception, String message) {
		this.lowering.raisesRefusal(exception);
		return runtimeCall("raise", string(exception), string(message));
	}

	/** The refusal of an argument of a class. */
	private LispVal refuse(Specifier specifier, String type) {
		return refuse(CONVERSION, Character.toLowerCase(specifier.conversion()) + " != " + type);
	}

	/** The refusal of the flags no value a conversion is given takes. */
	private LispVal refuseFlags(Specifier specifier, String flags) {
		return refuse(FLAGS, "Conversion = " + Character.toLowerCase(specifier.conversion()) + ", Flags = " + flags);
	}

	/** Adds the text of an argument under a conversion, or its refusal whatever it is. */
	private void convert(Pieces pieces, Taken taken, List<Typed> arguments) {
		Specifier specifier = taken.specifier();
		Typed argument = argument(taken, arguments);
		char conversion = Character.toLowerCase(specifier.conversion());
		JavaType type = argument.type();
		LispVal form = argument.form();
		if (conversion == 's' && specifier.flags().indexOf('#') >= 0) {
			pieces.refused = refuseFlags(specifier, "#");
		}
		else if (conversion == 'b') {
			pieces.add(truth(specifier, argument, JavaIntrinsics.unboxed(type)), false);
		}
		else if (conversion == 't' && type != JavaType.Null.NULL) {
			time(pieces, taken, argument);
		}
		else if (type instanceof Primitive primitive) {
			LispVal refused = refused(specifier, primitive);
			if (refused != null) {
				pieces.refused = JavaForms.isSimple(form) ? refused : JavaForms.progn(List.of(form, refused));
			}
			else {
				pieces.add(converted(specifier, primitive, argument),
						type != Primitive.BOOLEAN && argument.constant() == null);
			}
		}
		else if (type == JavaType.Null.NULL) {
			pieces.add(known(NULL, specifier), false);
		}
		else if (conversion == 's' && (this.kinds == null || this.lowering.formattedText(form, this.kinds) == null)) {
			// a toString() answering null is its name where nothing is done to the text
			boolean plain = specifier.width() == null && specifier.precision() == null
					&& conversion == specifier.conversion();
			pieces.add(text(specifier, plain ? this.lowering.stringOf(argument, this.pos)
					: this.lowering.present(this.lowering.textOf(argument, this.pos))), false);
		}
		else {
			// null writes its name
			LispSymbol variable = form instanceof LispSymbol symbol ? symbol : this.lowering.temporary();
			LispVal text = call("if", variable, present(specifier, new Typed(variable, type), argument),
					known(NULL, specifier));
			pieces.add(variable == form ? text : JavaForms.let(variable, form, List.of(text)), false);
		}
	}

	/**
	 * The argument a conversion takes, of an array read where the conversion is written.
	 */
	private Typed argument(Taken taken, List<Typed> arguments) {
		Typed argument = arguments.get(taken.argument());
		if (this.array == null) {
			return argument;
		}
		this.lowering.raisesRefusal(JavaFormatControls.MISSING);
		return new Typed(runtimeCall("format-argument", this.array, integer(taken.argument()),
				string(Objects.requireNonNull(taken.written()))), argument.type());
	}

	/**
	 * Adds what a {@code %t} writes of an argument ({@link JavaFormatTimes}), or the
	 * refusal of its class: where it is {@code null}, that name.
	 */
	private void time(Pieces pieces, Taken taken, Typed argument) {
		Specifier specifier = taken.specifier();
		JavaType type = argument.type();
		boolean told = JavaFormatTimes.tells(type);
		Character letter = told ? JavaFormatTimes.refused(specifier.suffix(), type) : (Character) specifier.suffix();
		boolean present = isPresent(argument);
		// an argument of a form of its own is the only one
		LispVal value = JavaForms.isSimple(argument.form()) ? argument.form() : boundPresent(argument);
		List<LispVal> texts;
		if (letter != null) {
			LispVal refused = refuse(CONVERSION, letter + " != "
					+ (told ? ((ClassType) type).declaration().binaryName : Objects.requireNonNull(timeless(type))));
			if (present) {
				pieces.refused = refused;
				return;
			}
			texts = List.of(refused);
		}
		else {
			List<LispVal> read = new ArrayList<>();
			Function<LispVal, LispVal> fields = this.quiet || held(type) != null ? form -> this.fields.computeIfAbsent(
					taken.argument(),
					at -> bound(present ? form : call("if", value, form, JavaForms.NIL), new ArrayType(Primitive.LONG)))
					: form -> {
						if (read.isEmpty()) {
							read.add(this.lowering.temporary());
							read.add(form);
						}
						return read.get(0);
					};
			texts = new JavaFormatTimes(this.lowering, new Typed(value, type), specifier.conversion() == 'T', fields)
				.texts(specifier.suffix());
			if (!read.isEmpty()) {
				texts = List.of(JavaForms.let((LispSymbol) read.get(0), read.get(1), List.of(joined(texts))));
			}
		}
		if (present && specifier.width() == null) {
			boolean made = texts.size() > 1 || !JavaFormatTimes.isWord(specifier.suffix());
			texts.forEach(text -> pieces.add(text, made));
			return;
		}
		LispVal text = padded(joined(texts), specifier, false);
		pieces.add(present ? text : call("if", value, text, known(NULL, specifier)), false);
	}

	/**
	 * The text of an object under a conversion that is none of {@code %s} and {@code %b},
	 * where it is not {@code null}: of a box what its value has, of any object its hash
	 * code's digits, of a number of any size its own, and of one of a type any of them
	 * can be what the run time tells of it.
	 * @param argument the argument as it was given
	 */
	private LispVal present(Specifier specifier, Typed held, Typed argument) {
		char conversion = Character.toLowerCase(specifier.conversion());
		JavaType type = held.type();
		LispVal variable = held.form();
		Primitive boxed = JavaIntrinsics.unboxed(type);
		if (conversion == 's') {
			return text(specifier,
					Objects.requireNonNull(this.lowering.formattedText(variable, Objects.requireNonNull(this.kinds))));
		}
		LispVal hash = conversion != 'h' || this.kinds == null ? null
				: this.lowering.formattedHash(variable, this.kinds);
		if (hash != null) {
			return hashed(specifier, hash);
		}
		if (conversion == 'h') {
			return boxed != null ? converted(specifier, boxed, new Typed(unboxed(variable, boxed), boxed))
					: hashed(specifier, isNamed(type, STRING) ? runtimeCall("string-hash", variable) : this.lowering
						.objectMethod("hashCode()", held, new Invocation(argument, List.of(), false, this.pos)));
		}
		if (boxed != null) {
			LispVal refused = refused(specifier, boxed);
			return refused != null ? refused : converted(specifier, boxed, new Typed(unboxed(variable, boxed), boxed));
		}
		boolean integer = isNamed(type, INTEGER);
		if (integer || isNamed(type, DECIMAL)) {
			return !takes(specifier, type) ? refuse(specifier, integer ? INTEGER : DECIMAL)
					: "xo".indexOf(conversion) >= 0 && specifier.flags().indexOf('#') >= 0 ? exact(specifier, variable)
							: number(specifier, exactly(specifier, variable));
		}
		if (isNamed(type, STRING)) {
			return refuse(specifier, STRING);
		}
		if (this.lowering.holdsBoxes(type)) {
			LispVal text = told(specifier, variable);
			return this.lowering.makesUnder(JavaIntrinsics.EXACT) ? call("or", exact(specifier, variable), text) : text;
		}
		if (!isNamed(type, "java.lang.CharSequence")) {
			// a class no other extends is the object's
			return refuse(specifier, type instanceof ClassType named && named.declaration().isFinal
					? named.declaration().binaryName : "an object");
		}
		this.lowering.raisesRefusal(CONVERSION);
		return runtimeCall("format-mismatch", new LispChar(conversion), variable);
	}

	private static LispVal unboxed(LispVal box, Primitive boxed) {
		return boxed == Primitive.BOOLEAN ? call("eq", box, JavaForms.T) : boxed == Primitive.CHAR
				? call("char-code", box) : JavaForms.boxTag(boxed) != null ? call("car", box) : box;
	}

	/**
	 * The text of an object whose class is known where the program runs under a
	 * conversion of a number or a character: the run time takes the value out of its box
	 * or refuses its class ({@code %java-format-whole}, {@code -double},
	 * {@code -character}), and the rest is written as a value's of a static type.
	 */
	private LispVal told(Specifier specifier, LispVal object) {
		this.lowering.raisesRefusal(CONVERSION);
		char conversion = Character.toLowerCase(specifier.conversion());
		LispVal letter = new LispChar(conversion);
		switch (conversion) {
			case 'c': {
				this.lowering.raisesRefusal(CODE_POINT);
				return text(specifier, runtimeCall("format-character", object));
			}
			case 'd':
				return number(specifier, call("%decimal-piece",
						JavaForms.asserted(Primitive.LONG, runtimeCall("format-whole", letter, object))));
			case 'x', 'o': {
				String signs = signs(specifier);
				return signs.isEmpty()
						? radix(specifier,
								runtimeCall("format-bits", runtimeCall("format-whole", letter, object), object,
										new LispChar(specifier.conversion())))
						: JavaForms
							.progn(List.of(runtimeCall("format-whole", letter, object), refuseFlags(specifier, signs)));
			}
			default:
				return converted(specifier, Primitive.DOUBLE,
						new Typed(runtimeCall("format-double", letter, object), Primitive.DOUBLE));
		}
	}

	/**
	 * A conversion of a number written by its own digits as the walk writes it, flags and
	 * width too; {@code null} of any other object.
	 */
	private LispVal exact(Specifier specifier, LispVal value) {
		Integer precision = specifier.precision();
		this.lowering.raisesRefusal(CONVERSION);
		return this.lowering.library(JavaIntrinsics.CONVERSIONS,
				Character.toLowerCase(specifier.conversion()) == 'g' ? "exactGeneral" : "exact",
				List.of(value, integer(specifier.conversion()), flags(specifier), width(specifier),
						count(precision == null ? -1 : precision)));
	}

	/**
	 * The digits of a {@code BigDecimal} or a {@code BigInteger} under a number's
	 * conversion.
	 */
	private LispVal exactly(Specifier specifier, LispVal value) {
		Integer precision = specifier.precision();
		int places = precision == null ? PLACES : precision;
		return switch (Character.toLowerCase(specifier.conversion())) {
			case 'f' -> exactly("fixed", value, count(places));
			case 'e' -> exactly("scientific", value, count(places));
			case 'g' -> exactly("general", value, general(places));
			case 'd' -> exactly("whole", value, integer(10));
			case 'o' -> exactly("whole", value, integer(8));
			default -> exactly("whole", value, integer(16));
		};
	}

	private LispVal exactly(String member, LispVal value, LispVal count) {
		return this.lowering.library(JavaIntrinsics.CONVERSIONS, member, List.of(value, count));
	}

	/** {@code %b}: false of a null and of a false, true of anything else. */
	private LispVal truth(Specifier specifier, Typed argument, @Nullable Primitive boxed) {
		LispVal form = argument.form();
		JavaType type = argument.type();
		LispVal yes = known("true", specifier);
		LispVal no = known("false", specifier);
		if (type instanceof Primitive && type != Primitive.BOOLEAN) {
			return JavaForms.isSimple(form) ? yes : JavaForms.progn(List.of(form, yes));
		}
		if (type == Primitive.BOOLEAN || isNamed(type, STRING) || (boxed != null && boxed != Primitive.BOOLEAN)) {
			return call("if", form, yes, no);
		}
		return boxed != null ? call("if", call("eq", form, JavaForms.T), yes, no)
				: call("if", call("eq", call("or", form, JavaForms.BOXED_FALSE), JavaForms.BOXED_FALSE), no, yes);
	}

	/** {@code %h} of a value of a hash code. */
	private LispVal hashed(Specifier specifier, LispVal code) {
		return text(specifier, digits(specifier, code, Primitive.INT), false);
	}

	/**
	 * The refusal of every value of a primitive type, or of its box, under a conversion,
	 * {@code null} where the conversion takes one.
	 */
	private @Nullable LispVal refused(Specifier specifier, Primitive type) {
		boolean fixed = isFixed(type);
		return switch (Character.toLowerCase(specifier.conversion())) {
			case 'd' -> fixed ? null : refuse(specifier, boxName(type));
			case 'x', 'o' -> !fixed ? refuse(specifier, boxName(type))
					: signs(specifier).isEmpty() ? null : refuseFlags(specifier, signs(specifier));
			case 'f', 'e', 'g', 'a' -> type.isFloating() ? null : refuse(specifier, boxName(type));
			case 'c' ->
				(fixed && type != Primitive.LONG) || type == Primitive.CHAR ? null : refuse(specifier, boxName(type));
			default -> null;
		};
	}

	private static String boxName(Primitive type) {
		return "java.lang." + switch (type) {
			case INT -> "Integer";
			case CHAR -> "Character";
			default -> {
				String name = type.toString();
				yield Character.toUpperCase(name.charAt(0)) + name.substring(1);
			}
		};
	}

	/** The text of a value of a primitive type its conversion takes. */
	private LispVal converted(Specifier specifier, Primitive type, Typed argument) {
		LispVal form = argument.form();
		Integer precision = specifier.precision();
		int places = precision == null ? PLACES : precision;
		return switch (Character.toLowerCase(specifier.conversion())) {
			case 'x', 'o' -> radix(specifier, digits(specifier, form, type));
			case 'h' -> hashed(specifier, switch (type) {
				case LONG -> runtimeCall("long-hash", form);
				case DOUBLE -> runtimeCall("double-hash", form);
				case FLOAT -> runtimeCall("float-bits", form);
				case BOOLEAN -> call("if", form, integer(1231), integer(1237));
				default -> form;
			});
			case 'f' -> number(specifier, call("%shortest-decimal", form, count(places)));
			case 'e' -> number(specifier, call("%shortest-scientific", form, count(places)));
			case 'g' -> number(specifier, call("%shortest-general", form, general(places)));
			case 'a' -> hexadecimal(specifier, form);
			case 'd' -> number(specifier, this.lowering.stringOf(new Typed(form, type, argument.constant()), this.pos));
			case 'c' -> {
				if (type == Primitive.CHAR) {
					yield text(specifier, this.lowering.stringOf(new Typed(form, type, argument.constant()), this.pos));
				}
				this.lowering.raisesRefusal(CODE_POINT);
				yield text(specifier, runtimeCall("format-code-point", form));
			}
			default -> text(specifier, this.lowering.stringOf(new Typed(form, type, argument.constant()), this.pos));
		};
	}

	/** {@code %a} of a double, a float's its double. */
	private LispVal hexadecimal(Specifier specifier, LispVal value) {
		Integer precision = specifier.precision();
		return padded(
				capitals(
						this.lowering.library(JavaIntrinsics.CONVERSIONS, "hex",
								List.of(value, flags(specifier), width(specifier),
										count(precision == null ? -1 : precision))),
						Character.isUpperCase(specifier.conversion())),
				specifier, false);
	}

	/** {@code %x} or {@code %o} of the digits of a number of a width of its own. */
	private LispVal radix(Specifier specifier, LispVal digits) {
		String flags = specifier.flags();
		boolean zeros = flags.indexOf('0') >= 0;
		if (flags.indexOf('#') < 0) {
			return padded(digits, specifier, zeros);
		}
		if (specifier.conversion() == 'o') {
			return padded(call("%string-concat", string("0"), digits), specifier, zeros);
		}
		// the zeros of a width stand behind the 0x
		String prefix = "0" + specifier.conversion();
		Integer width = specifier.width();
		return zeros && width != null
				? call("%string-concat", string(prefix),
						runtimeCall("pad", digits, less(width, prefix.length()), JavaForms.NIL, string("0")))
				: padded(call("%string-concat", string(prefix), digits), specifier, false);
	}

	/**
	 * The digits of the bits a whole number of a type is held in: base eight or sixteen.
	 */
	private static LispVal digits(Specifier specifier, LispVal form, Primitive type) {
		// a byte and a short as the int of their bits
		LispVal bits = type == Primitive.BYTE ? call("logand", form, integer(0xff))
				: type == Primitive.SHORT ? call("logand", form, integer(0xffff)) : form;
		return JavaIntrinsics.bitDigits(bits, specifier.conversion() == 'o' ? 3 : 4,
				type == Primitive.LONG ? Long.SIZE : Integer.SIZE, Character.isUpperCase(specifier.conversion()));
	}

	/**
	 * The text of a number under the flags of its conversion, at its width.
	 * @param digits the number's text, a sign ahead of a negative one's
	 */
	private LispVal number(Specifier specifier, LispVal digits) {
		String flags = specifier.flags();
		Integer precision = specifier.precision();
		Integer width = specifier.width();
		LispVal text = capitals(digits, Character.isUpperCase(specifier.conversion()));
		if (flags.indexOf('#') >= 0 && precision != null && precision == 0) {
			text = runtimeCall("pointed", text);
		}
		if (flags.indexOf(',') >= 0) {
			text = runtimeCall("grouped-text", text);
		}
		if (flags.indexOf('+') >= 0 || flags.indexOf(' ') >= 0) {
			text = runtimeCall("signed-text", text, string(flags.indexOf('+') >= 0 ? "+" : " "));
		}
		if (flags.indexOf('(') >= 0) {
			text = runtimeCall("parenthesized", text);
		}
		return flags.indexOf('0') >= 0 && width != null ? runtimeCall("zero-pad", text, count(width))
				: padded(text, specifier, false);
	}

	/**
	 * A text cut to a specifier's precision, in capitals where it asks for them, at its
	 * width.
	 */
	private LispVal text(Specifier specifier, LispVal text) {
		return text(specifier, text, Character.isUpperCase(specifier.conversion()));
	}

	private LispVal text(Specifier specifier, LispVal text, boolean capitals) {
		Integer precision = specifier.precision();
		return padded(capitals(precision == null ? text : runtimeCall("cut", text, count(precision)), capitals),
				specifier, false);
	}

	/** {@link #text} of a text of ASCII letters known here. */
	private LispVal known(String text, Specifier specifier) {
		Integer precision = specifier.precision();
		String cased = Character.isUpperCase(specifier.conversion()) ? text.toUpperCase(java.util.Locale.ROOT) : text;
		if (this.numbers != null && (this.numbers.isGiven(precision) || this.numbers.isGiven(specifier.width()))) {
			return text(specifier, string(cased), false);
		}
		String cut = precision != null && precision < text.length() ? cased.substring(0, precision) : cased;
		return string(padded(cut, specifier));
	}

	private static LispVal capitals(LispVal text, boolean capitals) {
		return capitals ? call("%string-upcase-piece", text) : text;
	}

	/** A text at a specifier's width, spaces or zeros filling it. */
	private LispVal padded(LispVal text, Specifier specifier, boolean zeros) {
		Integer width = specifier.width();
		if (width != null && isEither(width)) {
			return runtimeCall("pad-either", text, count(width));
		}
		return width == null ? text : runtimeCall("pad", text, count(width),
				specifier.flags().indexOf('-') >= 0 ? JavaForms.T : JavaForms.NIL, string(zeros ? "0" : " "));
	}

	/** Whether a width is one a number of the run's below zero is the {@code -} of. */
	private boolean isEither(int width) {
		return this.numbers != null && this.numbers.isEither(width);
	}

	/** A specifier's flags for what writes its width too. */
	private LispVal flags(Specifier specifier) {
		Integer width = specifier.width();
		LispVal flags = string(specifier.flags());
		return width != null && isEither(width)
				? call("if", call("<", count(width), integer(0)), string("-" + specifier.flags()), flags) : flags;
	}

	/** A specifier's width for what is given its {@link #flags}, 0 for none. */
	private LispVal width(Specifier specifier) {
		Integer width = specifier.width();
		return width == null ? integer(0) : isEither(width) ? call("abs", count(width)) : count(width);
	}

	/** A width or a precision, the run's as its variable. */
	private LispVal count(int number) {
		return this.numbers == null ? integer(number) : this.numbers.form(number);
	}

	private LispVal less(int number, int by) {
		return this.numbers == null || !this.numbers.isGiven(number) ? integer(number - by)
				: JavaForms.wrap(Primitive.INT, call("-", count(number), integer(by)));
	}

	/**
	 * The places of a {@code %g} behind its first digit: a precision of 0 is one of 1.
	 */
	private LispVal general(int places) {
		return this.numbers == null || !this.numbers.isGiven(places) ? integer(Math.max(0, places - 1))
				: call("if", call("=", count(places), integer(0)), integer(0), less(places, 1));
	}

	/** A text known here at a specifier's width, spaces filling it. */
	private static String padded(String text, Specifier specifier) {
		Integer width = specifier.width();
		String spaces = width == null ? "" : " ".repeat(Math.max(0, width - text.length()));
		return specifier.flags().indexOf('-') >= 0 ? text + spaces : spaces + text;
	}

	/** The format's text: a string of its own, as a concatenation is. */
	LispVal text() {
		return text(true);
	}

	/** The format's text, for what reads it and is done: no string of its own. */
	LispVal handed() {
		return text(false);
	}

	private LispVal text(boolean own) {
		return bound(List.of(chosen(this.controls.stream().map(pieces -> text(pieces, own)).toList())));
	}

	private static LispVal text(Pieces pieces, boolean own) {
		List<LispVal> texts = pieces.texts;
		if (pieces.refused != null) {
			// what is written ahead of the refusal can be refused itself
			List<LispVal> body = new ArrayList<>(texts.stream().filter(text -> !JavaForms.isSimple(text)).toList());
			body.add(pieces.refused);
			return JavaForms.progn(body);
		}
		if (texts.isEmpty()) {
			return string("");
		}
		LispVal text = joined(texts);
		return !own || texts.size() > 1 || pieces.made ? text : call("%string-concat", text, string(""));
	}

	private static LispVal joined(List<LispVal> texts) {
		LispVal text = texts.get(0);
		for (LispVal more : texts.subList(1, texts.size())) {
			text = call("%string-concat", text, more);
		}
		return text;
	}

	/**
	 * The format written, each text on its own: what is refused is refused behind the
	 * texts ahead of it.
	 */
	LispVal written(Function<LispVal, LispVal> writer) {
		return bound(List.of(chosen(this.controls.stream().map(pieces -> {
			List<LispVal> writes = new ArrayList<>(pieces.texts.stream().map(writer).toList());
			if (pieces.refused != null) {
				writes.add(pieces.refused);
			}
			return JavaForms.progn(writes);
		}).toList())));
	}

	/**
	 * The format written, each text on its own: what is refused is refused behind the
	 * texts ahead of it, as a JDK's print is.
	 * @param writer what writes a text, and whether the line ends behind it
	 */
	LispVal written(BiFunction<LispVal, Boolean, LispVal> writer) {
		return bound(this.controls.size() == 1 ? writes(this.controls.get(0), writer) : List
			.of(chosen(this.controls.stream().map(pieces -> JavaForms.progn(writes(pieces, writer))).toList())));
	}

	private static List<LispVal> writes(Pieces pieces, BiFunction<LispVal, Boolean, LispVal> writer) {
		List<LispVal> writes = new ArrayList<>();
		int size = pieces.texts.size();
		for (int i = 0; i < size; i++) {
			LispVal text = pieces.texts.get(i);
			if (i == size - 2 && pieces.texts.get(size - 1) instanceof LispString last && last.value().equals("\n")) {
				writes.add(writer.apply(text, true));
				break;
			}
			LispVal line = line(text);
			writes.add(writer.apply(line != null ? line : text, line != null));
		}
		if (pieces.refused != null) {
			writes.add(pieces.refused);
		}
		return writes;
	}

	/**
	 * A text without the end of the line it ends with, or {@code null} where it ends with
	 * none or is no more: a literal, or one of them ({@link #chosen(List)}).
	 */
	private static @Nullable LispVal line(LispVal text) {
		if (text instanceof LispString literal) {
			String line = literal.value();
			return line.length() > 1 && line.endsWith("\n") ? string(line.substring(0, line.length() - 1)) : null;
		}
		if (!(text instanceof LispCons chosen && chosen.car().equals(cl("if")) && chosen.cdr() instanceof LispCons test
				&& test.cdr() instanceof LispCons one && one.cdr() instanceof LispCons other)) {
			return null;
		}
		LispVal line = line(one.car());
		if (line == null) {
			return null;
		}
		LispVal otherwise = line(other.car());
		return otherwise == null ? null : call("if", test.car(), line, otherwise);
	}

	private LispVal bound(List<LispVal> body) {
		List<LispVal> asking = new ArrayList<>(this.asked);
		asking.addAll(body);
		if (this.variables.isEmpty()) {
			return JavaForms.progn(asking);
		}
		List<LispVal> form = new ArrayList<>(List.of(cl("let*"), list(this.bindings)));
		LispVal declared = JavaForms.typeDeclaration(this.variables, this.types);
		if (declared != null) {
			form.add(declared);
		}
		form.addAll(asking);
		return list(form);
	}

}
