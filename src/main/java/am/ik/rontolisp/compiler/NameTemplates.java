package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.ChangedVariables;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;

/**
 * The names a program puts together out of literal pieces and computed ones and resolves
 * when it runs: what the string-assembling argument of an {@code intern} or a
 * {@code find-symbol} can spell. {@code (intern (concatenate 'string "MAKE-" x) pkg)}
 * spells some {@code MAKE-...}, so the library pruner keeps each definition of such a
 * name, and the {@code symbol-value} of it is that of some variable of such a name
 * ({@link ProgramShapes}).
 *
 * <p>
 * A piece that is a variable is read through its {@code let} where nothing gives it
 * another value, and one with some of its characters replaced as either character: lack's
 * {@code (format nil "*~A*" (substitute-if #\- .. package-name))} over
 * {@code "LACK/MIDDLEWARE/..."} spells a {@code *LACK-MIDDLEWARE-...*}, not every name
 * between two stars. A string put in one case is read in that case: rove's
 * {@code (string-upcase (format nil "~A-~A" style '#:reporter))} spells some
 * {@code ...-REPORTER}. A function such a string is handed to is taken not to write into
 * it.
 */
public final class NameTemplates {

	/** The element of a text any characters may stand at. */
	private static final String HOLE = "";

	/** What a form writes into a string it holds by. */
	private static final String[] WRITERS = { LispNames.SETF, LispNames.PSETF, LispNames.SHIFTF, LispNames.ROTATEF,
			LispNames.FILL, LispNames.REPLACE, LispNames.MAP_INTO, LispNames.NREVERSE, LispNames.SORT,
			LispNames.STABLE_SORT, LispNames.NSUBSTITUTE, LispNames.NSUBSTITUTE_IF, LispNames.NSUBSTITUTE_IF_NOT,
			LispNames.DELETE, LispNames.DELETE_IF, LispNames.DELETE_IF_NOT, LispNames.DELETE_DUPLICATES,
			LispNames.NSTRING_UPCASE, LispNames.NSTRING_DOWNCASE, LispNames.NSTRING_CAPITALIZE,
			LispNames.READ_SEQUENCE };

	private final Map<LispCons, Pattern> templates = new IdentityHashMap<>();

	private final List<LispVal> forms;

	private @Nullable Set<String> specials;

	private NameTemplates(List<LispVal> forms) {
		this.forms = forms;
	}

	/**
	 * Reads the calls of a program.
	 * @param forms the top-level forms
	 * @return the templates of the names they assemble
	 */
	public static NameTemplates of(List<LispVal> forms) {
		NameTemplates templates = new NameTemplates(forms);
		for (LispVal form : SymbolCensus.of(forms).formsHolding(0, LispNames.INTERN, LispNames.FIND_SYMBOL)) {
			templates.read(form, Map.of());
		}
		return templates;
	}

	/**
	 * Whether the call resolves a string it is handed into a symbol at run time.
	 * @param cons the call
	 * @return whether it is an {@code intern} or a {@code find-symbol}
	 */
	public static boolean isNameForgingCall(LispCons cons) {
		if (!(cons.car() instanceof LispSymbol op) || !cons.isProperList()) {
			return false;
		}
		String member = op.unqualifiedName();
		return LispNames.INTERN.equals(member) || LispNames.FIND_SYMBOL.equals(member);
	}

	/**
	 * The names a call can resolve: literal pieces stay literal, computed ones become
	 * holes.
	 * @param call a call {@link #isNameForgingCall} answers for
	 * @return the pattern of the names, null when the argument assembles no string or
	 * carries no literal piece at all -- a fully computed name is the library pruner's
	 * documented carve-out
	 */
	public @Nullable Pattern of(LispCons call) {
		// A call in quoted data was not read: its variables are no one's.
		Pattern read = this.templates.get(call);
		return read != null ? read : template(call, Map.of());
	}

	private void read(LispVal form, Map<String, List<String>> variables) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		Map<String, List<String>> scope = variables;
		LispVal rest = cons;
		if (cons.car() instanceof LispSymbol op) {
			if (LispNames.isQuote(op.name())) {
				return;
			}
			if ((LispNames.LET.equals(op.name()) || LispNames.LET_STAR.equals(op.name())) && cons.isProperList()
					&& cons.cdr() instanceof LispCons parts && parts.car() instanceof LispCons bindings
					&& bindings.isProperList()) {
				scope = bound(bindings.toList(), parts.cdr(), LispNames.LET_STAR.equals(op.name()), variables);
				rest = parts.cdr();
			}
			else if (!variables.isEmpty() && isNameForgingCall(cons)) {
				Pattern template = template(cons, variables);
				if (template != null) {
					this.templates.put(cons, template);
				}
			}
		}
		for (; rest instanceof LispCons cell; rest = cell.cdr()) {
			read(cell.car(), scope);
		}
	}

	/** The texts of the variables under a {@code let}, whose forms it reads. */
	private Map<String, List<String>> bound(List<LispVal> bindings, LispVal body, boolean sequential,
			Map<String, List<String>> variables) {
		List<LispVal> forms = body instanceof LispCons cell ? cell.toList() : List.of();
		Map<String, List<String>> scope = variables;
		for (int i = 0; i < bindings.size(); i++) {
			if (!(bindings.get(i) instanceof LispCons binding) || !(binding.car() instanceof LispSymbol variable)
					|| !(binding.cdr() instanceof LispCons value)) {
				continue;
			}
			read(value.car(), sequential ? scope : variables);
			List<String> text = text(value.car(), sequential ? scope : variables);
			if (text != null && !isSpecial(variable.name()) && !changes(variable.name(),
					sequential ? bindings.subList(i + 1, bindings.size()) : List.of(), forms)) {
				scope = new HashMap<>(scope);
				scope.put(variable.name(), text);
			}
		}
		return scope;
	}

	/** Whether the bindings or the forms may change the variable, or its characters. */
	private static boolean changes(String variable, List<LispVal> bindings, List<LispVal> forms) {
		List<LispVal> scope = new ArrayList<>(bindings);
		scope.addAll(forms);
		return SymbolCensus.apart(scope).holdsMember(WRITERS)
				|| ChangedVariables.in(bindings, forms).contains(variable);
	}

	private boolean isSpecial(String name) {
		if (this.specials == null) {
			this.specials = SpecialVarCollector.collect(this.forms);
		}
		return this.specials.contains(name);
	}

	private static @Nullable Pattern template(LispCons call, Map<String, List<String>> variables) {
		if (!(call.cdr() instanceof LispCons arguments) || !isAssembly(arguments.car())) {
			return null;
		}
		List<String> text = text(arguments.car(), variables);
		if (text == null) {
			return null;
		}
		StringBuilder regex = new StringBuilder();
		for (String characters : text) {
			if (characters.equals(HOLE)) {
				regex.append(".*");
				continue;
			}
			regex.append("(?:");
			characters.codePoints()
				.distinct()
				.forEach(c -> regex.append(Pattern.quote(Character.toString(c))).append('|'));
			regex.setCharAt(regex.length() - 1, ')');
		}
		return Pattern.compile(regex.toString(), Pattern.DOTALL);
	}

	/** Whether the form puts a string together, in whatever case it is then written. */
	private static boolean isAssembly(LispVal form) {
		if (!(form instanceof LispCons call) || !(call.car() instanceof LispSymbol op)) {
			return false;
		}
		return switch (op.unqualifiedName()) {
			case LispNames.CONCATENATE, LispNames.FORMAT -> true;
			case LispNames.STRING_UPCASE, LispNames.STRING_DOWNCASE, LispNames.STRING_CAPITALIZE ->
				call.cdr() instanceof LispCons arguments && isAssembly(arguments.car());
			default -> false;
		};
	}

	/**
	 * What a form's text can hold: the characters that may stand at each place, a
	 * {@link #HOLE} for each part this does not know. Null where it knows none.
	 */
	private static @Nullable List<String> text(LispVal form, Map<String, List<String>> variables) {
		if (form instanceof LispString string) {
			return characters(string.value());
		}
		if (form instanceof LispSymbol variable) {
			return variables.get(variable.name());
		}
		if (!(form instanceof LispCons call) || !(call.car() instanceof LispSymbol op) || !call.isProperList()) {
			return null;
		}
		List<LispVal> parts = call.toList();
		return switch (op.unqualifiedName()) {
			case LispNames.CONCATENATE -> {
				List<String> text = new ArrayList<>();
				for (LispVal piece : parts.subList(Math.min(2, parts.size()), parts.size())) {
					text.addAll(textOrHole(piece, variables));
				}
				yield known(text);
			}
			case LispNames.FORMAT -> parts.size() >= 3 && parts.get(2) instanceof LispString control
					? known(formatted(control.value(), parts.subList(3, parts.size()), variables)) : null;
			case LispNames.SUBSTITUTE, LispNames.SUBSTITUTE_IF, LispNames.SUBSTITUTE_IF_NOT -> {
				List<String> text = parts.size() > 3 ? text(parts.get(3), variables) : null;
				if (text == null || !(parts.get(1) instanceof LispChar put)) {
					yield null;
				}
				String character = Character.toString(put.codePoint());
				yield text.stream().map(at -> at.equals(HOLE) ? at : at + character).toList();
			}
			case LispNames.STRING_UPCASE, LispNames.STRING_DOWNCASE, LispNames.STRING_CAPITALIZE -> {
				List<String> text = parts.size() > 1 ? text(parts.get(1), variables) : null;
				if (text == null) {
					yield null;
				}
				boolean upper = !LispNames.STRING_DOWNCASE.equals(op.unqualifiedName());
				boolean lower = !LispNames.STRING_UPCASE.equals(op.unqualifiedName());
				// The bounds leave the characters outside them as they are.
				yield inCase(text, upper, lower, parts.size() > 2);
			}
			default -> null;
		};
	}

	/** The text with each character in the cases asked for: its own, upper and lower. */
	private static List<String> inCase(List<String> text, boolean upper, boolean lower, boolean own) {
		return text.stream().map(at -> {
			StringBuilder characters = new StringBuilder(own ? at : "");
			at.codePoints().forEach(c -> {
				if (upper) {
					characters.appendCodePoint(Character.toUpperCase(c));
				}
				if (lower) {
					characters.appendCodePoint(Character.toLowerCase(c));
				}
			});
			return characters.toString();
		}).toList();
	}

	private static List<String> textOrHole(LispVal piece, Map<String, List<String>> variables) {
		List<String> text = text(piece, variables);
		return text != null ? text : List.of(HOLE);
	}

	/** What {@code ~A} writes: a symbol's name, in the case {@code *print-case*} says. */
	private static List<String> printed(LispVal argument, Map<String, List<String>> variables) {
		LispVal datum = argument instanceof LispCons quoted && quoted.car() instanceof LispSymbol op
				&& LispNames.isQuote(op.name()) && quoted.cdr() instanceof LispCons cell ? cell.car() : argument;
		return datum instanceof LispSymbol symbol && (datum != argument || symbol.isKeyword())
				? inCase(characters(symbol.memberName()), true, true, true) : textOrHole(argument, variables);
	}

	private static List<String> characters(String string) {
		return string.codePoints().mapToObj(Character::toString).toList();
	}

	private static @Nullable List<String> known(List<String> text) {
		return text.stream().allMatch(HOLE::equals) ? null : text;
	}

	/**
	 * The text of a {@code format} control. A plain {@code ~A} is its argument while the
	 * directives before it were; every other directive is a hole, and so is what follows
	 * one, which may have taken any number of arguments.
	 */
	private static List<String> formatted(String control, List<LispVal> arguments,
			Map<String, List<String>> variables) {
		List<String> text = new ArrayList<>();
		int argument = 0;
		for (int i = 0; i < control.length(); i++) {
			int c = control.codePointAt(i);
			if (c != '~') {
				text.add(Character.toString(c));
				i += Character.charCount(c) - 1;
				continue;
			}
			// A directive: skip its prefix parameters and one directive character (a
			// ~/name/ runs to the closing slash). ~~ is the literal tilde.
			int j = i + 1;
			while (j < control.length()
					&& (Character.isDigit(control.charAt(j)) || ",'+-:@vV#".indexOf(control.charAt(j)) >= 0)) {
				j++;
			}
			if (j >= control.length()) {
				break;
			}
			char directive = control.charAt(j);
			if (directive == '~') {
				text.add("~");
			}
			else if (j == i + 1 && (directive == 'A' || directive == 'a') && argument < arguments.size()) {
				text.addAll(printed(arguments.get(argument++), variables));
			}
			else {
				text.add(HOLE);
				argument = arguments.size();
			}
			if (directive == '/') {
				int close = control.indexOf('/', j + 1);
				j = close < 0 ? control.length() - 1 : close;
			}
			i = j;
		}
		return text;
	}

}
