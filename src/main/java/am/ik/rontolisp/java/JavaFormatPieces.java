package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.IntStream;

import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.java.JavaEmitter.Context;
import am.ik.rontolisp.java.JavaEmitter.Invocation;
import am.ik.rontolisp.java.JavaEmitter.Typed;
import am.ik.rontolisp.java.JavaFormatControls.Specifier;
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
 * A format of a constant control, lowered where it is called to the text of each of its
 * pieces. The run time's walk of a control ({@code %java-format} in {@code java.lisp})
 * holds every conversion a control can name; a call read here holds the ones it names.
 * That is a control whose every conversion the static type of its argument decides, and
 * that refuses nothing: anything under {@code %s}, {@code %b} and {@code %h}, a whole
 * number under {@code %d}, {@code %x} and {@code %o}, a floating one or a
 * {@code BigDecimal} under {@code %f}, {@code %e} and {@code %g}, a {@code char} under
 * {@code %c}, the box of each too. Any other goes to the walk whole, and so does a long
 * one of a program that holds the walk.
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

	/** The digits a double's conversion of no precision has. */
	private static final int PLACES = 6;

	/**
	 * The most parts a control is written by where the walk is there anyway: one call of
	 * the walk is fewer bytes than more of them.
	 */
	private static final int FEW = 4;

	private final Context lowering;

	private final int pos;

	/** The variables holding arguments, the type of each and what each is bound to. */
	private final List<LispSymbol> variables = new ArrayList<>();

	private final List<JavaType> types = new ArrayList<>();

	private final List<LispVal> bindings = new ArrayList<>();

	/** The texts in order, no two literal ones side by side. */
	private final List<LispVal> texts = new ArrayList<>();

	/**
	 * Whether the last text is a string made for it: a number's or a character's, but a
	 * constant's, which a later pass writes as a literal.
	 */
	private boolean made;

	private JavaFormatPieces(Context lowering, int pos) {
		this.lowering = lowering;
		this.pos = pos;
	}

	/**
	 * The pieces of a format, or {@code null} for one the walk writes.
	 * @param lowering the lowering the format is called from
	 * @param control the control
	 * @param array the array of the arguments
	 * @param apart whether each text is written on its own ({@link #written})
	 * @param pos the call's position
	 * @return the pieces, or {@code null}
	 */
	static @Nullable JavaFormatPieces of(Context lowering, Typed control, Typed array, boolean apart, int pos) {
		List<Typed> arguments = lowering.spread(array);
		String constant = lowering.knownText(control);
		List<Object> parts = arguments != null && constant != null ? JavaFormatControls.parts(constant) : null;
		if (arguments == null || parts == null) {
			return null;
		}
		if (parts.size() > FEW && lowering.walksFormats(arguments)
				&& parts.stream().allMatch(part -> walked(lowering, part))) {
			return null;
		}
		// the argument each conversion takes, by the rules of an index and of <
		List<Integer> taken = new ArrayList<>();
		int next = 0;
		for (Object part : parts) {
			if (part instanceof Specifier specifier && takes(specifier)) {
				Integer index = specifier.index();
				int at = specifier.flags().indexOf('<') >= 0 ? taken.isEmpty() ? -1 : taken.get(taken.size() - 1)
						: index != null ? index - 1 : next++;
				if (at < 0 || at >= arguments.size() || !writes(lowering, specifier, arguments.get(at).type())) {
					return null;
				}
				taken.add(at);
			}
		}
		JavaFormatPieces pieces = new JavaFormatPieces(lowering, pos);
		boolean inline = apart ? arguments.size() == 1 && parts.get(0) instanceof Specifier first && takes(first)
				: IntStream.range(0, taken.size()).allMatch(i -> taken.get(i) == i)
						&& arguments.stream().allMatch(argument -> settled(argument.type()));
		List<Typed> held = inline && taken.size() == arguments.size() ? arguments : pieces.held(arguments);
		int conversion = 0;
		for (Object part : parts) {
			if (part instanceof Specifier specifier) {
				pieces.add(takes(specifier) ? pieces.converted(specifier, held.get(taken.get(conversion++)))
						: string(specifier.conversion() == 'n' ? "\n" : padded("%", specifier)));
			}
			else {
				pieces.add(string((String) part));
			}
		}
		return pieces;
	}

	/**
	 * Whether the walk a program holds writes a part of a control with nothing the
	 * program would hold for it alone: a double's conversion or a hash code's only where
	 * another control names it.
	 */
	private static boolean walked(Context lowering, Object part) {
		return !(part instanceof Specifier specifier)
				|| "hgfec".indexOf(Character.toLowerCase(specifier.conversion())) < 0
				|| lowering.namesConversion(Character.toLowerCase(specifier.conversion()));
	}

	private static boolean takes(Specifier specifier) {
		return specifier.conversion() != '%' && specifier.conversion() != 'n';
	}

	/**
	 * Whether a conversion of an argument of a type is one written here: the type alone
	 * tells what it writes, and no value of the type is refused.
	 */
	private static boolean writes(Context lowering, Specifier specifier, JavaType type) {
		Primitive boxed = JavaIntrinsics.unboxed(type);
		Primitive held = type instanceof Primitive primitive ? primitive : boxed;
		boolean whole = held != null && held.isIntegral() && held != Primitive.CHAR;
		String flags = specifier.flags();
		return switch (specifier.conversion()) {
			// an object that writes itself is asked where the walk is, and # is for one
			case 's', 'S' -> flags.indexOf('#') < 0
					&& (held != null || isString(type) || !lowering.makesUnder(JavaIntrinsics.FORMATTABLE));
			case 'b', 'B', 'h', 'H' -> true;
			case 'd' -> whole || isNamed(type, INTEGER);
			// a number of a width of its own takes no sign, a BigInteger's 0x stands
			// behind it
			case 'x', 'X', 'o' -> whole ? flags.indexOf('+') < 0 && flags.indexOf(' ') < 0 && flags.indexOf('(') < 0
					: isNamed(type, INTEGER) && flags.indexOf('#') < 0;
			case 'f', 'e', 'E', 'g', 'G' -> (held != null && held.isFloating()) || isNamed(type, DECIMAL);
			case 'c', 'C' -> held == Primitive.CHAR;
			default -> false;
		};
	}

	private static boolean isString(JavaType type) {
		return isNamed(type, "java.lang.String");
	}

	private static boolean isNamed(JavaType type, String name) {
		return type instanceof ClassType named && named.declaration().name.equals(name);
	}

	/**
	 * Whether the text of every value of a type is the value's alone, so that one
	 * argument may be written ahead of the evaluation of the next.
	 */
	private static boolean settled(JavaType type) {
		return type instanceof Primitive || JavaIntrinsics.unboxed(type) != null || isString(type);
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
			LispVal form = argument.form();
			if (argument.constant() != null || (JavaForms.isSimple(form)
					&& (!(form instanceof LispSymbol) || arguments.subList(i + 1, arguments.size())
						.stream()
						.allMatch(later -> JavaForms.isSimple(later.form()))))) {
				held.add(argument);
				continue;
			}
			LispSymbol variable = this.lowering.temporary();
			this.variables.add(variable);
			this.types.add(argument.type());
			this.bindings.add(list(variable, form));
			held.add(new Typed(variable, argument.type()));
		}
		return held;
	}

	private void add(LispVal text) {
		int last = this.texts.size() - 1;
		if (last >= 0 && this.texts.get(last) instanceof LispString before && text instanceof LispString after) {
			this.texts.set(last, string(before.value() + after.value()));
		}
		else {
			this.texts.add(text);
		}
	}

	/** The text of an argument under a conversion {@link #writes} answers for. */
	private LispVal converted(Specifier specifier, Typed argument) {
		char conversion = Character.toLowerCase(specifier.conversion());
		JavaType type = argument.type();
		Primitive boxed = JavaIntrinsics.unboxed(type);
		this.made = conversion != 'b' && type instanceof Primitive && type != Primitive.BOOLEAN
				&& argument.constant() == null;
		if (conversion == 'b') {
			return truth(specifier, argument, boxed);
		}
		if (type instanceof Primitive primitive) {
			return converted(specifier, primitive, argument);
		}
		if (conversion == 's') {
			return text(specifier, this.lowering.stringOf(argument, this.pos));
		}
		// null writes its name, else a box's value is written, or an object's hash code
		LispVal form = argument.form();
		LispSymbol variable = form instanceof LispSymbol symbol ? symbol : this.lowering.temporary();
		LispVal present;
		if (boxed != null) {
			LispVal value = boxed == Primitive.BOOLEAN ? call("eq", variable, JavaForms.T) : boxed == Primitive.CHAR
					? call("char-code", variable) : JavaForms.boxTag(boxed) != null ? call("car", variable) : variable;
			present = converted(specifier, boxed, new Typed(value, boxed));
		}
		else if (conversion != 'h') {
			present = number(specifier, exactly(specifier, variable));
		}
		else {
			present = hashed(specifier,
					isString(type) ? runtimeCall("string-hash", variable) : this.lowering.objectMethod("hashCode()",
							new Typed(variable, type), new Invocation(argument, List.of(), false, this.pos)));
		}
		LispVal text = call("if", variable, present, string(known(NULL, specifier)));
		return variable == form ? text : JavaForms.let(variable, form, List.of(text));
	}

	/**
	 * The digits of a {@code BigDecimal} or a {@code BigInteger} under a number's
	 * conversion.
	 */
	private LispVal exactly(Specifier specifier, LispVal value) {
		Integer precision = specifier.precision();
		int places = precision == null ? PLACES : precision;
		return switch (Character.toLowerCase(specifier.conversion())) {
			case 'f' -> exactly("fixed", value, places);
			case 'e' -> exactly("scientific", value, places);
			case 'g' -> exactly("general", value, Math.max(0, places - 1));
			case 'd' -> exactly("whole", value, 10);
			case 'o' -> exactly("whole", value, 8);
			default -> exactly("whole", value, 16);
		};
	}

	private LispVal exactly(String member, LispVal value, int count) {
		return this.lowering.library(JavaIntrinsics.CONVERSIONS, member, List.of(value, integer(count)));
	}

	/** {@code %b}: false of a null and of a false, true of anything else. */
	private static LispVal truth(Specifier specifier, Typed argument, @Nullable Primitive boxed) {
		LispVal form = argument.form();
		JavaType type = argument.type();
		LispVal yes = string(known("true", specifier));
		LispVal no = string(known("false", specifier));
		if (type instanceof Primitive && type != Primitive.BOOLEAN) {
			return JavaForms.isSimple(form) ? yes : JavaForms.progn(List.of(form, yes));
		}
		if (type == Primitive.BOOLEAN || isString(type) || (boxed != null && boxed != Primitive.BOOLEAN)) {
			return call("if", form, yes, no);
		}
		return boxed != null ? call("if", call("eq", form, JavaForms.T), yes, no)
				: call("if", call("eq", call("or", form, JavaForms.BOXED_FALSE), JavaForms.BOXED_FALSE), no, yes);
	}

	/** {@code %h} of a value of a hash code. */
	private static LispVal hashed(Specifier specifier, LispVal code) {
		return text(specifier, digits(specifier, code, Primitive.INT), false);
	}

	private LispVal converted(Specifier specifier, Primitive type, Typed argument) {
		LispVal form = argument.form();
		String flags = specifier.flags();
		Integer precision = specifier.precision();
		int places = precision == null ? PLACES : precision;
		boolean zeros = flags.indexOf('0') >= 0;
		return switch (Character.toLowerCase(specifier.conversion())) {
			case 'x', 'o' -> {
				LispVal digits = digits(specifier, form, type);
				boolean octal = specifier.conversion() == 'o';
				Integer width = specifier.width();
				if (flags.indexOf('#') >= 0 && octal) {
					digits = call("%string-concat", string("0"), digits);
				}
				if (flags.indexOf('#') < 0 || octal) {
					yield padded(digits, specifier, zeros);
				}
				// the zeros of a width stand behind the 0x
				String prefix = "0" + specifier.conversion();
				yield zeros && width != null
						? call("%string-concat", string(prefix),
								runtimeCall("pad", digits, integer(width - prefix.length()), JavaForms.NIL,
										string("0")))
						: padded(call("%string-concat", string(prefix), digits), specifier, false);
			}
			case 'h' -> hashed(specifier, switch (type) {
				case LONG -> runtimeCall("long-hash", form);
				case DOUBLE -> runtimeCall("double-hash", form);
				case FLOAT -> runtimeCall("float-bits", form);
				case BOOLEAN -> call("if", form, integer(1231), integer(1237));
				default -> form;
			});
			case 'f' -> number(specifier, call("%shortest-decimal", form, integer(places)));
			case 'e' -> number(specifier, call("%shortest-scientific", form, integer(places)));
			// a precision of 0 is one of 1
			case 'g' -> number(specifier, call("%shortest-general", form, integer(Math.max(0, places - 1))));
			case 'd' -> number(specifier, this.lowering.stringOf(new Typed(form, type, argument.constant()), this.pos));
			default -> text(specifier, this.lowering.stringOf(new Typed(form, type, argument.constant()), this.pos));
		};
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
	private static LispVal number(Specifier specifier, LispVal digits) {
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
		return flags.indexOf('0') >= 0 && width != null ? runtimeCall("zero-pad", text, integer(width))
				: padded(text, specifier, false);
	}

	/**
	 * A text cut to a specifier's precision, in capitals where it asks for them, at its
	 * width.
	 */
	private static LispVal text(Specifier specifier, LispVal text) {
		return text(specifier, text, Character.isUpperCase(specifier.conversion()));
	}

	private static LispVal text(Specifier specifier, LispVal text, boolean capitals) {
		Integer precision = specifier.precision();
		return padded(capitals(precision == null ? text : runtimeCall("cut", text, integer(precision)), capitals),
				specifier, false);
	}

	/** {@link #text} of a text of ASCII letters known here. */
	private static String known(String text, Specifier specifier) {
		Integer precision = specifier.precision();
		String cut = precision != null && precision < text.length() ? text.substring(0, precision) : text;
		return padded(Character.isUpperCase(specifier.conversion()) ? cut.toUpperCase(java.util.Locale.ROOT) : cut,
				specifier);
	}

	private static LispVal capitals(LispVal text, boolean capitals) {
		return capitals ? call("%string-upcase-piece", text) : text;
	}

	/** A text at a specifier's width, spaces or zeros filling it. */
	private static LispVal padded(LispVal text, Specifier specifier, boolean zeros) {
		Integer width = specifier.width();
		return width == null ? text : runtimeCall("pad", text, integer(width),
				specifier.flags().indexOf('-') >= 0 ? JavaForms.T : JavaForms.NIL, string(zeros ? "0" : " "));
	}

	/** A text known here at a specifier's width, spaces filling it. */
	private static String padded(String text, Specifier specifier) {
		Integer width = specifier.width();
		String spaces = width == null ? "" : " ".repeat(Math.max(0, width - text.length()));
		return specifier.flags().indexOf('-') >= 0 ? text + spaces : spaces + text;
	}

	/** The format's text: a string of its own, as a concatenation is. */
	LispVal text() {
		if (this.texts.isEmpty()) {
			return bound(List.of(string("")));
		}
		LispVal text = this.texts.get(0);
		for (LispVal more : this.texts.subList(1, this.texts.size())) {
			text = call("%string-concat", text, more);
		}
		return bound(List.of(this.texts.size() > 1 || this.made ? text : call("%string-concat", text, string(""))));
	}

	/**
	 * The format written, each text on its own.
	 * @param writer what writes a text, and whether the line ends behind it
	 */
	LispVal written(BiFunction<LispVal, Boolean, LispVal> writer) {
		List<LispVal> writes = new ArrayList<>();
		int size = this.texts.size();
		for (int i = 0; i < size; i++) {
			LispVal text = this.texts.get(i);
			if (i == size - 2 && this.texts.get(size - 1) instanceof LispString last && last.value().equals("\n")) {
				writes.add(writer.apply(text, true));
				break;
			}
			boolean line = text instanceof LispString literal && literal.value().length() > 1
					&& literal.value().endsWith("\n");
			writes.add(writer.apply(line
					? string(((LispString) text).value().substring(0, ((LispString) text).value().length() - 1)) : text,
					line));
		}
		return bound(writes);
	}

	private LispVal bound(List<LispVal> body) {
		if (this.variables.isEmpty()) {
			return JavaForms.progn(body);
		}
		List<LispVal> form = new ArrayList<>(List.of(cl("let*"), list(this.bindings)));
		LispVal declared = JavaForms.typeDeclaration(this.variables, this.types);
		if (declared != null) {
			form.add(declared);
		}
		form.addAll(body);
		return list(form);
	}

}
