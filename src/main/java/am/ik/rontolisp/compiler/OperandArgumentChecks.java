package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The compile paths' check that an operator taking a STRING or a SYMBOL gets one: its
 * compiled lowering reads the argument blind -- a cast that traps on wasm-GC, a symbol's
 * text read as a string's (a symbol and a string share one representation on both
 * compiled backends), a host cast failure on the JVM. A call whose argument may be of
 * another type gets it wrapped in {@code (%check-string arg 'op)} /
 * {@code (%check-symbol arg 'op)}, which answers the argument or signals the operator's
 * {@code type-error}, {@code OP: The value X is not of type STRING} or {@code SYMBOL} --
 * the interpreter's report ({@code .kb/error-handling.md}, "A string or symbol argument
 * is checked").
 *
 * <p>
 * It runs on the surface forms a program and its libraries wrote, the user's macros
 * expanded, before the built-in lowerings: a call a lowering builds over a value it made
 * ({@code format}'s write of its text) is no call to check. A {@code %}-named top-level
 * defun is left alone, as {@link StreamOperandChecks} leaves it: an internal helper's
 * argument was checked where its caller named it. Every argument form runs before the
 * check (CL's left-to-right call, the interpreter's order): where a later argument is a
 * form whose evaluation can be observed, the arguments up to it are bound first and the
 * check reads the binding. wasm-GC applies the pass to a module that can catch or report
 * a condition only, so every other module keeps its bytes.
 */
public final class OperandArgumentChecks {

	private OperandArgumentChecks() {
	}

	/**
	 * What a call head checks: the operator its report names and the type of its first
	 * argument -- a kind {@code %check-string} / {@code %check-symbol} tests, or a
	 * compound type an inline test refuses with {@code %operand-type-error}.
	 *
	 * @param operator the reported name
	 * @param kind {@link OperandTypes.Kind#STRING} or {@link OperandTypes.Kind#SYMBOL},
	 * or null for a compound type
	 * @param type {@link OperandTypes#FUNCTION_NAME_TYPE}, or {@link #checkedCodePoint}'s
	 * {@link OperandTypes#CODE_POINT_TYPE}; null for a kind
	 */
	private record Check(String operator, OperandTypes.@Nullable Kind kind, @Nullable List<Object> type) {

		Check(String operator, OperandTypes.Kind kind) {
			this(operator, kind, null);
		}

		Check(String operator, List<Object> type) {
			this(operator, null, type);
		}

	}

	/**
	 * What {@code set} checks, and a {@code setf} of {@code symbol-value}, which stores
	 * through it. Ahead of {@link #CHECKS}, whose initializer reads it, as the two below.
	 */
	private static final Check SET_CHECK = new Check(LispNames.SET, OperandTypes.Kind.SYMBOL);

	private static final Check WRITE_STRING_CHECK = new Check(LispNames.WRITE_STRING, OperandTypes.Kind.STRING);

	private static final Check WRITE_LINE_CHECK = new Check(LispNames.WRITE_LINE, OperandTypes.Kind.STRING);

	private static final Check WITH_INPUT_FROM_STRING_CHECK = new Check(LispNames.WITH_INPUT_FROM_STRING,
			OperandTypes.Kind.STRING);

	private static final Map<String, Check> CHECKS = checks();

	/**
	 * The Gray streams' dispatch helpers a {@code write-string} / {@code write-line} call
	 * becomes in a program with stream classes ({@code GrayStreamsLibrary}), the string
	 * first, each to what its operator checks -- as {@link StreamOperandChecks} reads
	 * them. No definition of the program shadows one.
	 */
	private static final Map<String, Check> HELPERS = Map.of(grayHelper("%GRAY-WRITE-STRING-DISPATCH"),
			WRITE_STRING_CHECK, grayHelper("%GRAY-WRITE-STRING-BOUNDS-DISPATCH"), WRITE_STRING_CHECK,
			grayHelper("%GRAY-WRITE-LINE-DISPATCH"), WRITE_LINE_CHECK, grayHelper("%GRAY-WRITE-LINE-BOUNDS-DISPATCH"),
			WRITE_LINE_CHECK);

	/**
	 * The forms whose value is a string whenever they answer: what a check of one could
	 * never refuse.
	 */
	private static final Set<String> STRING_VALUED = Set.of(LispNames.SYMBOL_NAME, LispNames.SYMBOL_NAME_RAW,
			LispNames.PRINC_TO_STRING, LispNames.PRIN1_TO_STRING, LispNames.WRITE_TO_STRING, LispNames.STRING,
			LispNames.STRING_RAW, LispNames.STRING_UPCASE, LispNames.STRING_DOWNCASE, LispNames.STRING_CAPITALIZE,
			LispNames.STRING_TRIM, LispNames.STRING_LEFT_TRIM, LispNames.STRING_RIGHT_TRIM,
			LispNames.CHECK_STRING_INTERNAL);

	/** The forms whose value is a symbol whenever they answer (nil included). */
	private static final Set<String> SYMBOL_VALUED = Set.of(LispNames.INTERN, LispNames.MAKE_SYMBOL, LispNames.GENSYM,
			LispNames.GENTEMP, LispNames.FIND_SYMBOL, LispNames.CHECK_SYMBOL_INTERNAL);

	/** The binding each argument a check waits behind is held in, by its position. */
	private static final String TEMP_PREFIX = "__oac";

	private static final Set<String> DEFINERS = Set.of(LispNames.DEFUN, LispNames.DEFGENERIC, LispNames.DEFMETHOD,
			LispNames.DEFMACRO);

	private static String grayHelper(String member) {
		return PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, member);
	}

	private static Map<String, Check> checks() {
		OperandTypes.Kind string = OperandTypes.Kind.STRING;
		OperandTypes.Kind symbol = OperandTypes.Kind.SYMBOL;
		return Map.ofEntries(Map.entry(LispNames.WRITE_STRING, WRITE_STRING_CHECK),
				Map.entry(LispNames.WRITE_LINE, WRITE_LINE_CHECK),
				Map.entry(LispNames.READ_FROM_STRING, new Check(LispNames.READ_FROM_STRING, string)),
				Map.entry(LispNames.INTERN, new Check(LispNames.INTERN, string)),
				Map.entry(LispNames.FIND_SYMBOL, new Check(LispNames.FIND_SYMBOL, string)),
				Map.entry(LispNames.MAKE_SYMBOL, new Check(LispNames.MAKE_SYMBOL, string)),
				Map.entry(LispNames.SYMBOL_NAME, new Check(LispNames.SYMBOL_NAME, symbol)),
				Map.entry(LispNames.SYMBOL_NAME_RAW, new Check(LispNames.SYMBOL_NAME, symbol)),
				Map.entry(LispNames.SYMBOL_VALUE, new Check(LispNames.SYMBOL_VALUE, symbol)),
				Map.entry(LispNames.SET, SET_CHECK), Map.entry(LispNames.BOUNDP, new Check(LispNames.BOUNDP, symbol)),
				Map.entry(LispNames.MAKUNBOUND, new Check(LispNames.MAKUNBOUND, symbol)),
				Map.entry(LispNames.SYMBOL_FUNCTION, new Check(LispNames.SYMBOL_FUNCTION, symbol)),
				Map.entry(LispNames.FBOUNDP, new Check(LispNames.FBOUNDP, OperandTypes.FUNCTION_NAME_TYPE)),
				Map.entry(LispNames.FMAKUNBOUND, new Check(LispNames.FMAKUNBOUND, OperandTypes.FUNCTION_NAME_TYPE)),
				Map.entry(LispNames.FDEFINITION, new Check(LispNames.FDEFINITION, OperandTypes.FUNCTION_NAME_TYPE)));
	}

	/**
	 * Collects the operators the program's {@code %check-string} / {@code %check-symbol}
	 * / {@code %check-character} sites name that are no named operators of
	 * {@link OperandTypes} -- this pass's and the prelude's ({@code symbol-package},
	 * {@code %read-from-string-full}, {@code character}) -- each to the type its check
	 * lands: what a backend that numbers the operators it reports (the wasm-GC operator
	 * table) adds for them. A {@code %schar-set} store's check names a named operator,
	 * which has its row already.
	 * @param form a form to scan
	 * @param into the operator names to their kinds
	 */
	public static void collectCheckedOperators(LispVal form, Map<String, OperandTypes.Kind> into) {
		if (form instanceof LispCons site && site.car() instanceof LispSymbol head) {
			OperandTypes.Kind kind = switch (head.name()) {
				case LispNames.CHECK_STRING_INTERNAL -> OperandTypes.Kind.STRING;
				case LispNames.CHECK_SYMBOL_INTERNAL -> OperandTypes.Kind.SYMBOL;
				case LispNames.CHECK_CHARACTER_INTERNAL -> OperandTypes.Kind.CHARACTER;
				default -> null;
			};
			String operator = kind == null ? null : LispMacroExpander.checkOperator(site);
			if (operator != null && OperandTypes.operatorType(operator) == null) {
				into.put(operator, kind);
			}
		}
		while (form instanceof LispCons cons) {
			collectCheckedOperators(cons.car(), into);
			form = cons.cdr();
		}
	}

	/**
	 * Adds the checks to a program.
	 * @param program the resolved top-level forms
	 * @return the forms with their string and symbol arguments checked
	 */
	public static List<LispVal> process(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		Set<String> defined = new HashSet<>();
		for (LispVal form : census.formsHolding(0, CHECKS.keySet().toArray(String[]::new))) {
			collectDefined(form, defined);
		}
		Rewriter rewriter = new Rewriter(Set.copyOf(defined));
		return census.rewrite(program, form -> isInternalDefun(form) ? form : CallSiteWalk.walk(form, rewriter),
				REWRITTEN);
	}

	/** What a form the rewrite changes names: every other form is left as it is. */
	private static final String[] REWRITTEN = Stream
		.of(CHECKS.keySet(), HELPERS.keySet(), Set.of(LispNames.SYMBOL_VALUE, LispNames.WITH_INPUT_FROM_STRING))
		.flatMap(Set::stream)
		.toArray(String[]::new);

	/**
	 * Adds the checks to the wrappers that make built-ins function values
	 * ({@link FunctionValueWrappers}), a {@code (setq name (lambda ...))} each, for the
	 * names {@code reachable} admits: a backend that numbers the operators its checks
	 * report gives every checked wrapper's operator a row, and a wrapper no program can
	 * reach would pay for one it never reports.
	 * @param wrappers the wrapper forms
	 * @param reachable whether the wrapper of the named built-in can be reached
	 * @return the wrappers, those reachable with their arguments checked
	 */
	public static List<LispVal> processWrappers(List<LispVal> wrappers, Predicate<String> reachable) {
		Rewriter rewriter = new Rewriter(Set.of());
		List<LispVal> out = new ArrayList<>(wrappers.size());
		for (LispVal form : wrappers) {
			boolean checked = form instanceof LispCons setq && setq.cdr() instanceof LispCons args
					&& args.car() instanceof LispSymbol name && reachable.test(name.name());
			out.add(checked ? CallSiteWalk.walk(form, rewriter) : form);
		}
		return out;
	}

	private static void collectDefined(LispVal form, Set<String> defined) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && DEFINERS.contains(head.name())
				&& cons.cdr() instanceof LispCons args && args.car() instanceof LispSymbol name
				&& CHECKS.containsKey(name.name())) {
			defined.add(name.name());
		}
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			collectDefined(cons.car(), defined);
			rest = cons.cdr();
		}
	}

	private static boolean isInternalDefun(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons args
				&& args.car() instanceof LispSymbol name) {
			PackageRegistry.QualifiedName qualified = name.qualifiedName();
			return (qualified == null ? name.name() : qualified.member()).startsWith("%");
		}
		return false;
	}

	/**
	 * The call with its STRING or SYMBOL argument checked, or null when the argument's
	 * form cannot hold a value of another type: a literal of the type, a call answering
	 * one, a check already made. The argument is checked where it is evaluated when every
	 * later argument is a constant or a variable; otherwise the arguments up to the last
	 * other form are bound first, in order, and the call reads the bindings -- a constant
	 * is left in place, since nothing can tell when it was evaluated.
	 */
	private static @Nullable LispVal checkedCall(LispCons call, Check check) {
		List<LispVal> parts = call.toList();
		if (parts.size() < 2 || passes(parts.get(1), check)) {
			return null;
		}
		int last = 0;
		for (int i = 2; i < parts.size(); i++) {
			if (!isQuiet(parts.get(i))) {
				last = i;
			}
		}
		List<LispVal> out = new ArrayList<>(parts);
		if (last == 0) {
			out.set(1, checkOf(check, parts.get(1)));
			return LispCons.rebuiltList(call, out);
		}
		List<LispVal> bindings = new ArrayList<>();
		for (int i = 1; i <= last; i++) {
			if (i == 1 || !ArgumentOrder.isOrderIndependent(parts.get(i))) {
				LispSymbol held = new LispSymbol(TEMP_PREFIX + i);
				bindings.add(list(List.of(held, parts.get(i))));
				out.set(i, held);
			}
		}
		out.set(1, checkOf(check, out.get(1)));
		return SourceProvenance.inherit(call,
				list(List.of(ReaderSymbols.LET_STAR, list(bindings), LispCons.rebuiltList(call, out))));
	}

	/**
	 * A {@code with-input-from-string} form with its string checked as the
	 * {@code make-string-input-stream} call CLHS expands it into checks one: after the
	 * bounds are evaluated. The interpreter calls it ahead of the expansion, whose
	 * {@code subseq} of a bounded string would name another type, and the pushback pass
	 * where it expands an indexed form itself.
	 * @param form the form
	 * @return the form checked, or {@code form} itself when its string's form cannot hold
	 * another value or its shape is the expansion's to refuse
	 */
	public static LispVal checkedInputString(LispCons form) {
		if (!form.isProperList() || !(form.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispCons specCons)
				|| !specCons.isProperList()) {
			return form;
		}
		List<LispVal> spec = specCons.toList();
		if (spec.size() < 2 || passes(spec.get(1), OperandTypes.Kind.STRING)) {
			return form;
		}
		List<LispVal> out = new ArrayList<>(spec);
		List<LispVal> bindings = new ArrayList<>();
		for (int i = 3; i < spec.size(); i += 2) {
			boolean place = spec.get(i - 1) instanceof LispSymbol key && ":INDEX".equals(key.name());
			if (!place && !isQuiet(spec.get(i))) {
				LispSymbol held = new LispSymbol(TEMP_PREFIX + i);
				bindings.add(list(List.of(held, spec.get(i))));
				out.set(i, held);
			}
		}
		if (!bindings.isEmpty()) {
			LispSymbol held = new LispSymbol(TEMP_PREFIX + 1);
			bindings.add(0, list(List.of(held, spec.get(1))));
			out.set(1, held);
		}
		out.set(1, checkOf(WITH_INPUT_FROM_STRING_CHECK, out.get(1)));
		LispVal checked = LispCons.rebuilt(form, form.car(),
				new LispCons(LispCons.rebuiltList(specCons, out), rest.cdr()));
		return bindings.isEmpty() ? checked
				: SourceProvenance.inherit(form, list(List.of(ReaderSymbols.LET_STAR, list(bindings), checked)));
	}

	// A form that may be evaluated after the check: a constant, or a variable read.
	private static boolean isQuiet(LispVal form) {
		return form instanceof LispSymbol || ArgumentOrder.isOrderIndependent(form);
	}

	/**
	 * {@code code-char}'s argument checked as the JVM backend compiles it: the value when
	 * it is an integer in {@code [0, char-code-limit)}, else {@code CODE-CHAR}'s
	 * {@link OperandTypes#CODE_POINT_TYPE} type-error. wasm-GC tests the same inline in
	 * EH mode ({@code WasmCharCompiler.compileCodeChar}).
	 * @param form the argument form
	 * @return the checked form, or {@code form} itself when it is a code point literal
	 */
	public static LispVal checkedCodePoint(LispVal form) {
		if (form instanceof LispInteger code && code.value() >= 0 && code.value() < OperandTypes.CHAR_CODE_LIMIT) {
			return form;
		}
		return checkOf(new Check(LispNames.CODE_CHAR, OperandTypes.CODE_POINT_TYPE), form);
	}

	// A form whose value the check cannot refuse.
	private static boolean passes(LispVal form, Check check) {
		if (check.type() == OperandTypes.FUNCTION_NAME_TYPE) {
			return passes(form, OperandTypes.Kind.SYMBOL) || isQuotedSetfName(form);
		}
		return passes(form, java.util.Objects.requireNonNull(check.kind()));
	}

	// '(setf name): a function name whatever its symbol.
	private static boolean isQuotedSetfName(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol op && LispNames.isQuote(op.name())
				&& cons.cdr() instanceof LispCons body && body.car() instanceof LispCons name && name.isProperList()
				&& name.toList().size() == 2 && name.car() instanceof LispSymbol head
				&& LispNames.SETF.equals(head.name()) && name.toList().get(1) instanceof LispSymbol;
	}

	// A form whose value no check of the kind can refuse: a literal of the kind, or a
	// call answering one. A variable is checked whatever its name: a front-end rewrite
	// binds the program's value to a %-named one (CurrentPackageIntern's #'intern).
	private static boolean passes(LispVal form, OperandTypes.Kind kind) {
		if (kind == OperandTypes.Kind.STRING) {
			return form instanceof LispString || StringValuedForms.certainlyString(form) || callOf(form, STRING_VALUED)
					|| formatsToAString(form);
		}
		if (form instanceof LispNil || form instanceof LispTrue) {
			return true;
		}
		if (form instanceof LispSymbol symbol) {
			return symbol.isKeyword() || "NIL".equals(symbol.name()) || "T".equals(symbol.name());
		}
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op && LispNames.isQuote(op.name())) {
			return cons.cdr() instanceof LispCons body && (body.car() instanceof LispSymbol
					|| body.car() instanceof LispNil || body.car() instanceof LispTrue);
		}
		return callOf(form, SYMBOL_VALUED);
	}

	// (format nil ...): the text, a string.
	private static boolean formatsToAString(LispVal form) {
		return form instanceof LispCons call && call.car() instanceof LispSymbol head
				&& LispNames.FORMAT.equals(head.name()) && call.cdr() instanceof LispCons args
				&& (args.car() instanceof LispNil
						|| args.car() instanceof LispSymbol destination && "NIL".equals(destination.name()));
	}

	private static boolean callOf(LispVal form, Set<String> heads) {
		return form instanceof LispCons call && call.car() instanceof LispSymbol head && heads.contains(head.name());
	}

	// (%check-string form (%unspelled-quote OP)): the operator is read where the check
	// compiles, never evaluated, so it spells no designator. A compound type is tested
	// inline: (let ((__oacv form)) (if TEST __oacv (%operand-type-error __oacv OP
	// TYPE))),
	// the operator and the type unspelled as well.
	private static LispVal checkOf(Check check, LispVal form) {
		LispVal operator = unspelled(new LispSymbol(check.operator()));
		List<Object> type = check.type();
		if (type != null) {
			LispSymbol held = new LispSymbol(TEMP_PREFIX + "v");
			LispVal test = type == OperandTypes.CODE_POINT_TYPE ? codePointTest(held) : functionNameTest(held);
			LispVal signal = list(List.of(new LispSymbol(LispNames.OPERAND_TYPE_ERROR_INTERNAL), held, operator,
					unspelled(OperandTypes.typeForm(type))));
			return list(List.of(ReaderSymbols.LET, list(List.of(list(List.of(held, form)))),
					list(List.of(ReaderSymbols.IF, test, held, signal))));
		}
		String internal = check.kind() == OperandTypes.Kind.STRING ? LispNames.CHECK_STRING_INTERNAL
				: LispNames.CHECK_SYMBOL_INTERNAL;
		return list(List.of(new LispSymbol(internal), form, operator));
	}

	// (if (integerp v) (if (< v char-code-limit) (>= v 0)))
	private static LispVal codePointTest(LispSymbol v) {
		return list(List.of(ReaderSymbols.IF, call(LispNames.INTEGERP, v),
				list(List.of(ReaderSymbols.IF, call(LispNames.LT, v, new LispInteger(OperandTypes.CHAR_CODE_LIMIT)),
						call(LispNames.GE, v, new LispInteger(0))))));
	}

	// (if (symbolp v) t (if (consp v) (if (eq (car v) 'setf) (if (consp (cdr v))
	// (if (symbolp (car (cdr v))) (null (cdr (cdr v))))))))
	private static LispVal functionNameTest(LispSymbol v) {
		LispVal rest = call(LispNames.CDR, v);
		LispVal tail = list(List.of(ReaderSymbols.IF, call(LispNames.SYMBOLP, call(LispNames.CAR, rest)),
				call(LispNames.NULL, call(LispNames.CDR, rest))));
		LispVal setfHead = list(List.of(ReaderSymbols.IF,
				call(LispNames.EQ_GENERAL, call(LispNames.CAR, v), unspelled(new LispSymbol(LispNames.SETF))),
				list(List.of(ReaderSymbols.IF, call(LispNames.CONSP, rest), tail))));
		return list(List.of(ReaderSymbols.IF, call(LispNames.SYMBOLP, v), LispTrue.INSTANCE,
				list(List.of(ReaderSymbols.IF, call(LispNames.CONSP, v), setfHead))));
	}

	private static LispVal unspelled(LispVal datum) {
		return list(List.of(new LispSymbol(LispNames.UNSPELLED_QUOTE), datum));
	}

	private static LispVal call(String operator, LispVal... arguments) {
		List<LispVal> parts = new ArrayList<>();
		parts.add(new LispSymbol(operator));
		parts.addAll(List.of(arguments));
		return list(parts);
	}

	private static LispVal list(List<LispVal> elements) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			tail = new LispCons(elements.get(i), tail);
		}
		return tail;
	}

	private record Rewriter(Set<String> shadowed) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			String name = head.name();
			if (LispNames.FLET.equals(name) || LispNames.LABELS.equals(name) || LispNames.MACROLET.equals(name)) {
				return this.withLocalDefinitions(form);
			}
			if (LispNames.SETF.equals(name)) {
				return this.withCheckedSymbolValuePlace(form);
			}
			if (LispNames.WITH_INPUT_FROM_STRING.equals(name)) {
				LispVal checked = checkedInputString(form);
				return checked == form ? null : CallSiteWalk.walk(checked, this);
			}
			Check check = this.shadowed.contains(name) ? null : CHECKS.get(name);
			if (check == null) {
				check = HELPERS.get(name);
			}
			if (check == null) {
				return null;
			}
			LispCons walked = LispCons.rebuilt(form, head, CallSiteWalk.arguments(form.cdr(), this));
			LispVal checked = checkedCall(walked, check);
			return checked != null ? checked : walked;
		}

		// (setf (symbol-value x) v) stores through set, so x is set's to check -- after
		// v, as the store reads both. Any other setf is walked as it is.
		private @Nullable LispVal withCheckedSymbolValuePlace(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() != 3 || !(parts.get(1) instanceof LispCons place) || !place.isProperList()
					|| !(place.car() instanceof LispSymbol placeHead)
					|| !LispNames.SYMBOL_VALUE.equals(placeHead.name()) || this.shadowed.contains(LispNames.SET)
					|| place.toList().size() != 2) {
				return null;
			}
			LispVal symbol = CallSiteWalk.walk(place.toList().get(1), this);
			LispVal value = CallSiteWalk.walk(parts.get(2), this);
			Check check = SET_CHECK;
			LispVal checkedSymbol;
			if (passes(symbol, check)) {
				checkedSymbol = symbol;
			}
			else if (isQuiet(value)) {
				checkedSymbol = checkOf(check, symbol);
			}
			else {
				LispSymbol heldSymbol = new LispSymbol(TEMP_PREFIX + 1);
				LispSymbol heldValue = new LispSymbol(TEMP_PREFIX + 2);
				LispVal store = LispCons.rebuiltList(form, List.of(parts.get(0),
						LispCons.rebuiltList(place, List.of(placeHead, checkOf(check, heldSymbol))), heldValue));
				return SourceProvenance.inherit(form, list(List.of(ReaderSymbols.LET_STAR,
						list(List.of(list(List.of(heldSymbol, symbol)), list(List.of(heldValue, value)))), store)));
			}
			return LispCons.rebuiltList(form,
					List.of(parts.get(0), LispCons.rebuiltList(place, List.of(placeHead, checkedSymbol)), value));
		}

		// A local function named like a checked operator is that function within its
		// form.
		private @Nullable LispVal withLocalDefinitions(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() < 2) {
				return null;
			}
			Set<String> names = new HashSet<>();
			LispVal rest = parts.get(1);
			while (rest instanceof LispCons cons) {
				if (cons.car() instanceof LispCons def && def.car() instanceof LispSymbol local
						&& CHECKS.containsKey(local.name()) && !this.shadowed.contains(local.name())) {
					names.add(local.name());
				}
				rest = cons.cdr();
			}
			if (names.isEmpty()) {
				return null;
			}
			names.addAll(this.shadowed);
			return CallSiteWalk.walk(form, new Rewriter(Set.copyOf(names)));
		}

	}

}
