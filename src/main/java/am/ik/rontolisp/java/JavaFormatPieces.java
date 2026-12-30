package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.IntStream;

import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.java.JavaEmitter.Context;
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
 * that refuses nothing: a text or an object under {@code %s}, a whole number under
 * {@code %d} and {@code %x}, a floating one under {@code %f}, a {@code char} under
 * {@code %c} and a {@code boolean} under {@code %b}, the box of each too. Any other goes
 * to the walk whole, and so does a long one of a program that holds the walk.
 *
 * <p>
 * What each conversion writes is the walk's rule for that type ({@code %java-format-one}
 * and {@code %java-format-float}); {@code format-renders-the-conversions-programs-write}
 * of {@code java-spec.yaml} asks both, beside a JDK.
 */
final class JavaFormatPieces {

	private static final String NULL = "null";

	/** The digits a {@code %f} of no precision has behind its point. */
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
		List<Object> parts = arguments != null && control.constant() instanceof String constant
				? JavaFormatControls.parts(constant) : null;
		if (arguments == null || parts == null) {
			return null;
		}
		if (parts.size() > FEW && lowering.walksFormats() && parts.stream().allMatch(part -> walked(lowering, part))) {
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
	 * program would hold for it alone: a double's conversion only where another control
	 * names it.
	 */
	private static boolean walked(Context lowering, Object part) {
		return !(part instanceof Specifier specifier) || "fcC".indexOf(specifier.conversion()) < 0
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
		String flags = specifier.flags();
		boolean plain = flags.indexOf('#') < 0 && flags.indexOf('+') < 0 && flags.indexOf(' ') < 0
				&& flags.indexOf('(') < 0;
		return plain && switch (specifier.conversion()) {
			// an object that writes itself is asked where the walk is
			case 's', 'S' -> specifier.precision() == null
					&& (held != null || isString(type) || !lowering.makesUnder(JavaIntrinsics.FORMATTABLE));
			case 'd' -> held != null && held.isIntegral() && held != Primitive.CHAR;
			case 'x', 'X' -> held != null && held.isIntegral() && held != Primitive.CHAR;
			case 'f' -> held != null && held.isFloating();
			case 'c', 'C' -> held == Primitive.CHAR;
			case 'b', 'B' -> held == Primitive.BOOLEAN && specifier.precision() == null;
			default -> false;
		};
	}

	private static boolean isString(JavaType type) {
		return type instanceof ClassType named && named.declaration().name.equals("java.lang.String");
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
		boolean capitals = Character.isUpperCase(specifier.conversion());
		JavaType type = argument.type();
		Primitive boxed = JavaIntrinsics.unboxed(type);
		this.made = type instanceof Primitive && type != Primitive.BOOLEAN && argument.constant() == null;
		if (type instanceof Primitive primitive) {
			return converted(specifier, primitive, argument);
		}
		if (boxed == null || Character.toLowerCase(specifier.conversion()) == 's') {
			return padded(capitals(this.lowering.stringOf(argument, this.pos), capitals), specifier, null);
		}
		if (boxed == Primitive.BOOLEAN) {
			return converted(specifier, boxed, new Typed(call("eq", argument.form(), JavaForms.T), boxed));
		}
		// a box: null writes its name, cut to the precision
		LispVal form = argument.form();
		LispSymbol variable = form instanceof LispSymbol symbol ? symbol : this.lowering.temporary();
		LispVal value = boxed == Primitive.CHAR ? call("char-code", variable)
				: JavaForms.boxTag(boxed) != null ? call("car", variable) : variable;
		Integer precision = specifier.precision();
		String none = precision != null && precision < NULL.length() ? NULL.substring(0, precision) : NULL;
		LispVal text = call("if", variable, converted(specifier, boxed, new Typed(value, boxed)),
				string(padded(capitals ? "NULL" : none, specifier)));
		return variable == form ? text : JavaForms.let(variable, form, List.of(text));
	}

	private LispVal converted(Specifier specifier, Primitive type, Typed argument) {
		LispVal form = argument.form();
		boolean grouped = specifier.flags().indexOf(',') >= 0;
		boolean zeros = specifier.flags().indexOf('0') >= 0;
		boolean capitals = Character.isUpperCase(specifier.conversion());
		return switch (Character.toLowerCase(specifier.conversion())) {
			case 'x' -> padded(
					capitals(runtimeCall("digits", call("logand", form, integer(bits(type))), integer(16)), capitals),
					specifier, zeros ? JavaForms.T : null);
			case 'f' -> {
				Integer precision = specifier.precision();
				LispVal text = call("%shortest-decimal", form, integer(precision == null ? PLACES : precision));
				text = grouped ? runtimeCall("grouped-text", text) : text;
				if (!zeros) {
					yield padded(text, specifier, null);
				}
				// a NaN and an infinity are padded with spaces
				LispSymbol variable = this.lowering.temporary();
				yield JavaForms.let(variable, text,
						List.of(padded(variable, specifier, runtimeCall("ends-in-digit", variable))));
			}
			default -> {
				LispVal text = this.lowering.stringOf(new Typed(form, type, argument.constant()), this.pos);
				yield padded(capitals(grouped ? runtimeCall("grouped-text", text) : text, capitals), specifier,
						zeros ? JavaForms.T : null);
			}
		};
	}

	/** The bits a whole number of a type is held in, all of them set. */
	private static java.math.BigInteger bits(Primitive type) {
		int size = type == Primitive.LONG ? Long.SIZE
				: type == Primitive.BYTE ? Byte.SIZE : type == Primitive.SHORT ? Short.SIZE : Integer.SIZE;
		return java.math.BigInteger.ONE.shiftLeft(size).subtract(java.math.BigInteger.ONE);
	}

	private static LispVal capitals(LispVal text, boolean capitals) {
		return capitals ? call("%string-upcase-piece", text) : text;
	}

	/** A text at a specifier's width, zeros filling it where {@code zeros} answers so. */
	private static LispVal padded(LispVal text, Specifier specifier, @Nullable LispVal zeros) {
		Integer width = specifier.width();
		return width == null ? text
				: runtimeCall("pad", text, integer(width),
						specifier.flags().indexOf('-') >= 0 ? JavaForms.T : JavaForms.NIL,
						zeros == null ? JavaForms.NIL : zeros);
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
