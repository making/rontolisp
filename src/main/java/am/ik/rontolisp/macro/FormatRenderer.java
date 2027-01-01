package am.ik.rontolisp.macro;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The runtime {@code format} renderer: the ONE implementation of the directive set that
 * runs when the control string is not a compile-time literal.
 *
 * <p>
 * {@code (format dest "literal" args...)} is lowered by
 * {@link LispMacroExpander#expandFormat} into string pieces and never reaches this class.
 * Every other shape funnels into {@code %fmt-render}: a computed control expression,
 * {@code #'format} taken as a value (its {@code BuiltinFunctionWrappers} wrapper), the
 * {@code ~?} directive, a literal control the static expansion declines
 * ({@code UnsupportedOperationException}), and a condition's {@code format-control} slot
 * ({@code %format-condition}). Before this class existed each of those inlined a
 * hand-assembled lambda that understood {@code ~~ ~% ~a ~s ~d ~x ~c} only and emitted
 * every other directive LITERALLY while still consuming its argument -- so the tail of a
 * mixed control string came out shifted, not merely unrendered.
 *
 * <p>
 * The renderer is Lisp source ({@code format-render.lisp} on the classpath), read with
 * the real {@link LispReader}. That is why this package sits ABOVE {@code reader} in the
 * dependency order: an expander pass may BUILD the AST it injects by reading Lisp instead
 * of assembling {@code LispCons} nodes in Java. The forms are plain {@code defun}s, so
 * both consumers get the identical implementation:
 * <ul>
 * <li>the compile path injects {@link #defuns()} once per program from
 * {@link LispMacroExpander#expandTopLevelDefinitions} (gated by
 * {@code needsFormatRenderer}), like the condition-report runtime beside it;</li>
 * <li>the interpreter evaluates the same forms into the global environment on first
 * use.</li>
 * </ul>
 *
 * <p>
 * <strong>The {@code ~/name/} arm is a separate file</strong>
 * ({@link #functionDesignatorDefuns()}) because it is the one part of the renderer that
 * resolves a function out of runtime data -- and the renderer is spliced into every
 * program that formats a computed control, so carrying that arm cost every such program
 * {@code --optimize}'s funcall-dispatch gate
 * ({@code .kb/optimize-dead-code-elimination.md}). The compile path injects it only when
 * {@link #namesFunctionDesignator} holds (or under {@code --dynamic}) and
 * {@link #functionDesignatorStubDefuns()} otherwise; the interpreter always loads the
 * real one.
 */
public final class FormatRenderer {

	/**
	 * The renderer entry point: {@code (%fmt-render control-string argument-list)}
	 * answers the rendered string.
	 */
	public static final String RENDER = LispNames.FMT_RENDER;

	/**
	 * The prefix every renderer definition carries. A cheap pre-test for the
	 * interpreter's lazy load, so an unresolved user name never parses the source.
	 */
	public static final String NAME_PREFIX = "%FMT-";

	/**
	 * The {@code ~/name/} designator resolver, defined ONLY by the real arm
	 * ({@link #functionDesignatorDefuns()}), never by the stub. Its presence in a program
	 * is therefore exactly "this program resolves function names out of control strings
	 * at run time", which is what {@code compiler/RuntimeNameProducers} keys the
	 * funcall-dispatch bail on -- a control string is runtime data, so no probe of the
	 * module's constants can bound what the arm resolves.
	 */
	public static final String FUNCTION_DESIGNATOR = "%FMT-FUNCTION-DESIGNATOR";

	@Nullable private static volatile List<LispVal> forms;

	@Nullable private static volatile List<LispVal> slashForms;

	@Nullable private static volatile List<LispVal> slashStubForms;

	@Nullable private static volatile List<LispVal> floatForms;

	@Nullable private static volatile List<LispVal> radixForms;

	@Nullable private static volatile List<LispVal> prettyForms;

	@Nullable private static volatile List<LispVal> prettyStubForms;

	@Nullable private static volatile List<LispVal> justifyForms;

	@Nullable private static volatile List<LispVal> justifyStubForms;

	@Nullable private static volatile Set<String> names;

	private FormatRenderer() {
	}

	/**
	 * The renderer's {@code defun} forms, in definition order, WITHOUT the
	 * {@code ~/name/} arm -- a consumer splices {@link #functionDesignatorDefuns()} or
	 * {@link #functionDesignatorStubDefuns()} after them. Parsed once and cached; the
	 * list is immutable, so callers may splice it into a program directly.
	 * @return the renderer definitions
	 */
	public static List<LispVal> defuns() {
		List<LispVal> cached = forms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = forms;
				if (cached == null) {
					cached = read("format-render.lisp");
					forms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * The {@code ~/name/} arm: {@code %fmt-user-function} and the designator resolution
	 * below it. Split from {@link #defuns()} because it is the only part of the renderer
	 * that names a function out of runtime data.
	 * @return the arm's definitions
	 */
	public static List<LispVal> functionDesignatorDefuns() {
		List<LispVal> cached = slashForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = slashForms;
				if (cached == null) {
					cached = read("format-render-slash.lisp");
					slashForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * The float directives that print the shortest digits -- {@code ~E} and {@code ~F}
	 * without a digit count, and {@code ~G} ({@code format-float.lisp}). Both paths call
	 * them: a consumer splices them beside {@link #defuns()}, and into a program whose
	 * literal controls spell one of them ({@link #spellsFloatDirective}).
	 * @return the definitions
	 */
	public static List<LispVal> floatDefuns() {
		List<LispVal> cached = floatForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = floatForms;
				if (cached == null) {
					cached = read("format-float.lisp");
					floatForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * The text of {@code ~X}, {@code ~O}, {@code ~B} and {@code ~nR}
	 * ({@code format-radix.lisp}). Both paths call it: a consumer splices it beside
	 * {@link #defuns()}, and into a program whose literal controls spell one of them
	 * ({@link #spellsRadixDirective}).
	 * @return the definitions
	 */
	public static List<LispVal> radixDefuns() {
		List<LispVal> cached = radixForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = radixForms;
				if (cached == null) {
					cached = read("format-radix.lisp");
					radixForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * Whether any string literal in the program spells a directive whose literal
	 * expansion calls {@link #radixDefuns()}: {@code ~X}, {@code ~O}, {@code ~B} or
	 * {@code ~R}.
	 * @param program the top-level forms
	 * @return true when the definition has to be injected
	 */
	public static boolean spellsRadixDirective(List<LispVal> program) {
		return anyLiteralSpells(program, FormatRenderer::callsRadixDefuns);
	}

	private static boolean callsRadixDefuns(Directive directive) {
		return "xobr".indexOf(directive.character()) >= 0;
	}

	/**
	 * The renderer's pretty-printing arms ({@code format-render-pretty.lisp}): the
	 * logical block {@code ~<...~:>}, {@code ~_}, {@code ~I}, and {@code ~T} and
	 * {@code ~&} where a block's layout decides them, written as the pretty printer's
	 * markers; and the entry points, which lay a rendered block out where its text is
	 * written. They call {@code eval/pretty-printer.lisp}, so a compiled program carries
	 * them only beside it and {@link #prettyStubDefuns()} otherwise.
	 * @return the definitions
	 */
	public static List<LispVal> prettyDefuns() {
		List<LispVal> cached = prettyForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = prettyForms;
				if (cached == null) {
					cached = read("format-render-pretty.lisp");
					prettyForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * The stand-in for {@link #prettyDefuns()} in a program without the pretty printer:
	 * the directives as on a stream that is no pretty stream.
	 * @return the definitions
	 */
	public static List<LispVal> prettyStubDefuns() {
		List<LispVal> cached = prettyStubForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = prettyStubForms;
				if (cached == null) {
					cached = read("format-render-pretty-stub.lisp");
					prettyStubForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * A definition of {@link #prettyDefuns()} or {@link #prettyStubDefuns()} as a
	 * compiled program carries it: {@code %fmt-apply}, the one that writes to a stream it
	 * is handed, writes with the given operator.
	 * @param writer {@code ClosRegistry.textWriter()}
	 * @param defun the definition
	 * @return the definition, itself where nothing changed
	 */
	static LispVal writingWith(String writer, LispVal defun) {
		if (LispNames.WRITE_STRING.equals(writer) || !(defun instanceof LispCons cons)
				|| !(cons.cdr() instanceof LispCons named) || !(named.car() instanceof LispSymbol name)
				|| !LispNames.FMT_APPLY.equals(name.name())) {
			return defun;
		}
		return LispTrees.rewriteDatumSymbols(defun,
				symbol -> LispNames.WRITE_STRING.equals(symbol.name()) ? new LispSymbol(writer) : symbol);
	}

	/**
	 * The renderer's justification arm ({@code format-render-justify.lisp}): the padding
	 * of {@code ~mincol,colinc,minpad,padchar<...~>} and its {@code ~:;} overflow. A
	 * compiled program carries it where a control string spells a justification
	 * ({@link #spellsJustification}), and {@link #justifyStubDefuns()} otherwise.
	 * @return the definitions
	 */
	public static List<LispVal> justifyDefuns() {
		List<LispVal> cached = justifyForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = justifyForms;
				if (cached == null) {
					cached = read("format-render-justify.lisp");
					justifyForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * The stand-in for {@link #justifyDefuns()}: the clauses one after another, unpadded.
	 * @return the definitions
	 */
	public static List<LispVal> justifyStubDefuns() {
		List<LispVal> cached = justifyStubForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = justifyStubForms;
				if (cached == null) {
					cached = read("format-render-justify-stub.lisp");
					justifyStubForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * Whether any string literal in the program spells a justification: a {@code ~>}
	 * close without the colon of a logical block's.
	 * @param program the top-level forms
	 * @return true when one does
	 */
	public static boolean spellsJustification(List<LispVal> program) {
		return anyLiteralSpells(program, directive -> directive.character() == '>' && !directive.colon());
	}

	/**
	 * Whether any string literal in the program spells a directive the pretty printer
	 * lays out: {@code ~_}, {@code ~I}, a {@code ~:T} or a logical block's {@code ~:>}.
	 * The pretty printer is spliced for such a program (eval's
	 * {@code PrettyPrinterLibrary}), which is what gives its renderer the real pretty
	 * arms. A false positive costs definitions the program never calls.
	 * @param program the top-level forms
	 * @return true when the pretty printer has to be spliced
	 */
	public static boolean spellsPrettyDirective(List<LispVal> program) {
		return anyLiteralSpells(program, FormatRenderer::laysOut);
	}

	private static boolean laysOut(Directive directive) {
		char character = directive.character();
		return character == '_' || character == 'i' || directive.colon() && (character == '>' || character == 't');
	}

	/**
	 * Whether any string literal in the program spells {@code ~W}, which the literal
	 * expansion lowers onto a read of {@code *print-escape*} and
	 * {@code *print-readably*}.
	 * @param program the top-level forms
	 * @return true when one does
	 */
	public static boolean spellsWriteDirective(List<LispVal> program) {
		return anyLiteralSpells(program, directive -> directive.character() == 'w');
	}

	/**
	 * Whether the program defines the pretty printer's layout, which the renderer's real
	 * pretty arms call: the compile path's choice between {@link #prettyDefuns()} and
	 * {@link #prettyStubDefuns()}.
	 * @param program the top-level forms
	 * @return true when a top-level form defines {@code %pp-layout}
	 */
	public static boolean definesPrettyLayout(List<LispVal> program) {
		for (LispVal form : program) {
			if (form instanceof LispCons defun && defun.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.unqualifiedName()) && defun.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && PRETTY_LAYOUT.equals(name.unqualifiedName())) {
				return true;
			}
		}
		return false;
	}

	/** The pretty printer's layout, which the renderer's real pretty arms call. */
	public static final String PRETTY_LAYOUT = "%PP-LAYOUT";

	/**
	 * What {@link #prettyDefuns()} name of the pretty printer: a program that defines the
	 * layout gets them, so it has to define these too.
	 * @return the names, variables among them
	 */
	public static List<String> prettyPrinterNames() {
		return SymbolCensus.apart(prettyDefuns())
			.names()
			.stream()
			.filter(name -> name.startsWith(LispNames.PP_PREFIX))
			.toList();
	}

	/**
	 * Whether any string literal in the program spells a directive whose literal
	 * expansion calls {@link #floatDefuns()}: a {@code ~G}, an {@code ~E} or {@code ~F}
	 * without a digit count, or an {@code ~E} past a double's digits. A false positive
	 * costs the program definitions it never calls; a miss is a call to an undefined
	 * function.
	 * @param program the top-level forms
	 * @return true when the definitions have to be injected
	 */
	public static boolean spellsFloatDirective(List<LispVal> program) {
		return anyLiteralSpells(program, FormatRenderer::callsFloatDefuns);
	}

	/**
	 * The control-string half of {@link #spellsFloatDirective(List)}.
	 * @param control a string literal
	 * @return true when it spells one of the directives
	 */
	static boolean spellsFloatDirective(String control) {
		return spells(control, FormatRenderer::callsFloatDefuns);
	}

	private static boolean callsFloatDefuns(Directive directive) {
		return switch (directive.character()) {
			case 'g' -> true;
			case 'f' -> directive.digits() == null;
			case 'e' -> {
				Integer places = literalInt(directive.digits());
				Integer scale = directive.scale() == null ? Integer.valueOf(1) : literalInt(directive.scale());
				// A count v or # reads is not in the text; the expansion declines what it
				// would call for one (requireSpelled).
				yield directive.digits() == null
						|| places != null && scale != null && exponentDigits(places, scale) >= DOUBLE_DIGITS;
			}
			default -> false;
		};
	}

	/**
	 * The significant digits that tell any double from its neighbours: from here on
	 * {@code ~,dE} prints the shortest digits padded with zeros, and nothing rounds.
	 */
	static final int DOUBLE_DIGITS = 17;

	/**
	 * The significant digits {@code ~,dE} renders for the digit count {@code places} and
	 * the scale factor {@code k}. An out-of-range {@code k} (CLHS 22.3.3.2 requires
	 * {@code -places < k < places + 2}) still renders at least one, and no negative digit
	 * count.
	 */
	static int exponentDigits(int places, int k) {
		return (k > 0) ? Math.max(places + 1, k) : Math.max(1, places + k);
	}

	/**
	 * A directive as a control string spells it, which a definition gate is asked about.
	 *
	 * @param character the directive character, lower-cased
	 * @param colon whether it carries the colon modifier
	 * @param digits its second prefix parameter's text, null when absent
	 * @param scale its fourth prefix parameter's text, null when absent
	 */
	private record Directive(char character, boolean colon, @Nullable String digits, @Nullable String scale) {
	}

	private static boolean anyLiteralSpells(List<LispVal> program, Predicate<Directive> gate) {
		for (LispVal form : program) {
			if (literalSpells(form, gate)) {
				return true;
			}
		}
		return false;
	}

	private static boolean literalSpells(LispVal form, Predicate<Directive> gate) {
		while (form instanceof LispCons cons) {
			if (literalSpells(cons.car(), gate)) {
				return true;
			}
			form = cons.cdr();
		}
		return form instanceof LispString literal && spells(literal.value(), gate);
	}

	/**
	 * A prefix parameter written as a decimal integer, or null for any other or none.
	 */
	@Nullable private static Integer literalInt(@Nullable String parameter) {
		if (parameter == null) {
			return null;
		}
		try {
			return Integer.valueOf(parameter);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	// Walks each directive's prefix parameters and modifiers to its character, which the
	// gate is asked about.
	private static boolean spells(String control, Predicate<Directive> gate) {
		int n = control.length();
		int i = control.indexOf('~');
		while (i >= 0 && i + 1 < n) {
			int j = i + 1;
			int param = 0;
			String digits = null;
			String scale = null;
			while (j < n) {
				char c = control.charAt(j);
				int start = j;
				if (c == '\'') {
					j = Math.min(n, j + 2);
				}
				else if (c == 'v' || c == 'V' || c == '#') {
					j++;
				}
				else {
					while (j < n && (Character.isDigit(control.charAt(j)) || control.charAt(j) == '+'
							|| control.charAt(j) == '-')) {
						j++;
					}
				}
				if (j > start && param == 1) {
					digits = control.substring(start, j);
				}
				else if (j > start && param == 3) {
					scale = control.substring(start, j);
				}
				if (j < n && control.charAt(j) == ',') {
					param++;
					j++;
				}
				else {
					break;
				}
			}
			boolean colon = false;
			while (j < n && (control.charAt(j) == ':' || control.charAt(j) == '@')) {
				colon = colon || control.charAt(j) == ':';
				j++;
			}
			if (j >= n) {
				return false;
			}
			if (gate.test(new Directive(Character.toLowerCase(control.charAt(j)), colon, digits, scale))) {
				return true;
			}
			i = control.indexOf('~', j + 1);
		}
		return false;
	}

	/**
	 * The stand-in for {@link #functionDesignatorDefuns()}: one
	 * {@code %fmt-user-function} that signals when called, for a compiled program whose
	 * control strings never spell the directive.
	 * @return the stub definition
	 */
	public static List<LispVal> functionDesignatorStubDefuns() {
		List<LispVal> cached = slashStubForms;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = slashStubForms;
				if (cached == null) {
					cached = read("format-render-slash-stub.lisp");
					slashStubForms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * Whether the name is one of the renderer's own definitions -- the interpreter's test
	 * for "an unresolved function name that the renderer would define". Covers the
	 * {@code ~/name/} arm too: the interpreter loads it along with the rest.
	 * @param name the function name being resolved
	 * @return true when {@link #defuns()} or {@link #functionDesignatorDefuns()} defines
	 * it
	 */
	public static boolean definesFunction(String name) {
		Set<String> cached = names;
		if (cached == null) {
			synchronized (FormatRenderer.class) {
				cached = names;
				if (cached == null) {
					Set<String> collected = new java.util.HashSet<>();
					collectDefinedNames(defuns(), collected);
					collectDefinedNames(functionDesignatorDefuns(), collected);
					collectDefinedNames(floatDefuns(), collected);
					collectDefinedNames(radixDefuns(), collected);
					collectDefinedNames(prettyDefuns(), collected);
					collectDefinedNames(justifyDefuns(), collected);
					cached = Set.copyOf(collected);
					names = cached;
				}
			}
		}
		return cached.contains(name);
	}

	private static void collectDefinedNames(List<LispVal> definitions, Set<String> out) {
		for (LispVal form : definitions) {
			if (form instanceof LispCons defun && defun.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol defined) {
				out.add(defined.name());
			}
		}
	}

	/**
	 * Builds a call to the renderer.
	 * @param control the form producing the control string
	 * @param args the form producing the argument list
	 * @return {@code (%fmt-render control args)}
	 */
	public static LispVal call(LispVal control, LispVal args) {
		return new LispCons(new LispSymbol(RENDER), new LispCons(control, new LispCons(args, LispNil.INSTANCE)));
	}

	/**
	 * Builds a call to the renderer for a text written to a format destination, which a
	 * logical block in the control is laid out for.
	 * @param control the form producing the control string
	 * @param args the form producing the argument list
	 * @param destination the form producing the format destination
	 * @return {@code (%fmt-render-to control args destination)}
	 */
	public static LispVal callTo(LispVal control, LispVal args, LispVal destination) {
		return new LispCons(new LispSymbol(LispNames.FMT_RENDER_TO),
				new LispCons(control, new LispCons(args, new LispCons(destination, LispNil.INSTANCE))));
	}

	/**
	 * Whether the expression already contains a renderer call -- the test the injection
	 * gate uses for code that was lowered before it ran (an injected {@code #'format}
	 * wrapper, a spliced library).
	 * @param form the expression to scan
	 * @return true when {@code %fmt-render} appears anywhere in it
	 */
	public static boolean isUsed(LispVal form) {
		while (form instanceof LispCons cons) {
			if (isUsed(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return form instanceof LispSymbol sym && (RENDER.equals(sym.name())
				|| LispNames.FMT_RENDER_TO.equals(sym.name()) || LispNames.FMT_APPLY.equals(sym.name()));
	}

	/**
	 * Whether any string literal in the program spells a {@code ~/name/} directive -- the
	 * compile path's gate for injecting the arm rather than the stub. A control string is
	 * runtime data, so this is the honest question the source CAN answer: a program whose
	 * every control the compile sees carries no such directive cannot render one, unless
	 * it assembles the control out of pieces.
	 * @param program the top-level forms, after every splice the backend performs
	 * @return true when the arm has to be injected
	 */
	public static boolean namesFunctionDesignator(List<LispVal> program) {
		return program.stream()
			.anyMatch(form -> holdsText(form,
					text -> !functionDesignatorNames(text.toUpperCase(java.util.Locale.ROOT)).isEmpty()));
	}

	/**
	 * Whether any string literal in the forms spells a {@code ~/name/} directive or the
	 * start of one. A backend may put the literals of a {@code concatenate} together
	 * before it asks {@link #namesFunctionDesignator}, and where the arm is in, a control
	 * the program assembles calls any function by its name.
	 * @param forms the forms, ahead of a backend
	 * @return true when a control string may call a function no form names
	 */
	public static boolean mayCallByName(List<LispVal> forms) {
		return forms.stream().anyMatch(form -> holdsText(form, text -> STARTS_FUNCTION_NAME.matcher(text).find()));
	}

	private static final Pattern STARTS_FUNCTION_NAME = Pattern.compile("~[0-9,'vV#:@]*(?:/|\\z)");

	private static boolean holdsText(LispVal form, Predicate<String> matches) {
		while (form instanceof LispCons cons) {
			if (holdsText(cons.car(), matches)) {
				return true;
			}
			form = cons.cdr();
		}
		return form instanceof LispString literal && matches.test(literal.value());
	}

	/**
	 * The function names a {@code format} control string names with {@code ~/name/}, in
	 * the reader's upcased spelling. The scan is deliberately shallow -- it does not
	 * parse the control, it just pairs slashes after a {@code ~} -- because both
	 * consumers err safely on a false positive: {@code LibraryDefunPruner} only KEEPS a
	 * definition, and the injection gate only keeps the arm. A MISS is what costs: the
	 * pruner deletes a definition the program calls, and the gate leaves a stub where the
	 * program renders. They share this one scanner so those two answers cannot drift
	 * apart.
	 * @param upcasedControl the string literal, already upcased
	 * @return the names, or an empty list
	 */
	public static List<String> functionDesignatorNames(String upcasedControl) {
		List<String> names = new java.util.ArrayList<>();
		int i = upcasedControl.indexOf('~');
		while (i >= 0 && i + 1 < upcasedControl.length()) {
			int open = upcasedControl.indexOf('/', i + 1);
			// Only a directive whose PARAMETERS/modifiers separate the ~ from the /, or
			// nothing at all: a / further away belongs to some other directive's text.
			if (open < 0) {
				break;
			}
			int close = upcasedControl.indexOf('/', open + 1);
			if (close > open && upcasedControl.substring(i + 1, open).matches("[0-9,'vV#:@]*")) {
				names.add(upcasedControl.substring(open + 1, close));
				i = upcasedControl.indexOf('~', close + 1);
			}
			else {
				i = upcasedControl.indexOf('~', i + 1);
			}
		}
		return names;
	}

	// A resource's definitions, each at speed 0 but where a declaration of its own says
	// otherwise: the renderer makes a list and a text of every character it takes, and an
	// operation in line saves nothing beside them (.kb/declarations-type-checks.md, "The
	// run time's own Lisp").
	private static List<LispVal> read(String resource) {
		LispVal speedZero = LispReader.readAllFromString("(declare (optimize (speed 0)))").get(0);
		return LispReader.readAllFromString(readSource(resource)).stream().map(form -> {
			LispCons defun = (LispCons) form;
			LispCons name = (LispCons) defun.cdr();
			LispCons parameters = (LispCons) name.cdr();
			LispVal body = new LispCons(speedZero, parameters.cdr());
			return (LispVal) new LispCons(defun.car(), new LispCons(name.car(), new LispCons(parameters.car(), body)));
		}).toList();
	}

	private static String readSource(String resource) {
		try (InputStream in = FormatRenderer.class.getResourceAsStream(resource)) {
			if (in == null) {
				throw new IllegalStateException(resource + " is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
