package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.macro.LispMacroExpander;

/**
 * The printer of a program that is in {@code cl-user} alone and has widened it, by
 * {@code use-package}, {@code import} or the like ({@code .kb/pretty-printer.md}). What
 * {@code cl-user} reads is then known when the program compiles, so the program gets the
 * answer as one function, {@link LispNames#PRINT_BARE_P_INTERNAL}, in the place of the
 * {@code SymbolPrintTable} and the text walk a program printing under other packages
 * carries: the emitted raw {@code prin1} drops the qualifier where the function says so.
 *
 * <p>
 * The raw text of a symbol is its identity too ({@code symbol-package} reads its package
 * off it) and what the reports of the implementation spell, so the function answers only
 * while a printing operator converts, which is what {@link LispNames#PRINT_ASKING_VAR}
 * says. A program that carries the walk, for a printer control of its own, prints through
 * it, and the walk asks the function itself; the raw {@code prin1} is as ever there.
 *
 * <p>
 * A program that can print no symbol {@code cl-user} has come to read is left as it is.
 */
public final class ClUserPrinter {

	private static final LispSymbol SYMBOL = new LispSymbol("%PB-SYMBOL");

	private static final LispSymbol QUALIFIER = new LispSymbol("%PB-QUALIFIER");

	private static final LispSymbol VALUE = new LispSymbol("%PC-X");

	private static final LispSymbol ESCAPE = new LispSymbol("%PC-ESC");

	private static final LispSymbol ASKING = new LispSymbol(LispNames.PRINT_ASKING_VAR);

	private static final LispSymbol WIDENED = new LispSymbol(LispNames.PRINT_WIDENED_VAR);

	/** What the two flags hold for true: a program need not have {@code t} for it. */
	public static final LispVal ON = new LispInteger(1);

	/** The top-level definitions that run nothing of the program where they stand. */
	private static final Set<String> DEFINITIONS = Set.of(LispNames.DEFUN, LispNames.DEFMACRO, LispNames.DEFSTRUCT,
			LispNames.DEFCLASS, LispNames.DEFINE_CONDITION, LispNames.DEFGENERIC, LispNames.DEFMETHOD,
			LispNames.DEFTYPE, LispNames.DEFSETF, LispNames.DECLAIM, LispNames.QUOTE);

	private ClUserPrinter() {
	}

	/**
	 * Gives a program the printer of its {@code cl-user}, where it needs one. Asked right
	 * after {@link PackageResolver#resolveProgram}.
	 * @param program the resolved top-level forms
	 * @param resolver the resolver holding the final registry
	 * @param threads whether another thread can print meanwhile
	 * @return the program, with the printer's definitions prepended when it needs them
	 */
	public static List<LispVal> inject(List<LispVal> program, PackageResolver resolver, boolean threads) {
		int widenedAt = resolver.clUserWidenedAt();
		if (widenedAt < 0 || !LispMacroExpander.reachesPrin1FromTheSurface(program)) {
			return program;
		}
		// Where the walk goes by *package*, the table answers. A library function's own
		// mention of the variable brings no walk, and finds cl-user in it.
		boolean walks = LispMacroExpander.carriesPrintCased(program);
		if (walks ? LispMacroExpander.printsUnderAPackage(program) : CurrentPackageScan.leavesClUser(program)) {
			return program;
		}
		PackageResolver.WidenedClUser clUser = resolver.widenedClUser(program,
				CurrentPackageScan.of(program).unspelledNames());
		if (clUser == null) {
			return program;
		}
		// A symbol printed ahead of the form that widens cl-user keeps its qualifier.
		boolean staged = program.subList(0, widenedAt).stream().anyMatch(ClUserPrinter::canPrint);
		List<LispVal> out = new ArrayList<>(program.size() + 6);
		LispVal answer = answer(clUser);
		if (staged) {
			out.add(list(LispNames.DEFVAR, WIDENED, LispNil.INSTANCE));
			answer = list(LispNames.IF, WIDENED, answer, LispNil.INSTANCE);
		}
		if (!walks) {
			answer = list(LispNames.IF, ASKING, answer, LispNil.INSTANCE);
			out.add(list(LispNames.DEFVAR, ASKING, LispNil.INSTANCE));
			out.add(list(LispNames.DEFUN, new LispSymbol(LispNames.PRINT_ASK_INTERNAL), list(VALUE),
					list(LispNames.PROG1, ASKING, list(LispNames.SETQ, ASKING, VALUE))));
			LispVal text = list(LispNames.PRIN1_TO_STRING_RAW, VALUE);
			// The conversion runs nothing that could leave it with the flag on.
			LispVal asking = threads ? list(LispNames.LET, list(list(ASKING, ON)), text)
					: list(LispNames.PROGN, list(LispNames.SETQ, ASKING, ON),
							list(LispNames.PROG1, text, list(LispNames.SETQ, ASKING, LispNil.INSTANCE)));
			out.add(list(LispNames.DEFUN, new LispSymbol(LispNames.PRINT_CASED_INTERNAL), list(VALUE, ESCAPE),
					list(LispNames.IF, ESCAPE, asking, list(LispNames.PRINC_TO_STRING_RAW, VALUE))));
		}
		// The raw prin1 spells the qualifier out for an answer that asks for it alone.
		out.add(list(LispNames.DEFUN, new LispSymbol(LispNames.PRINT_BARE_P_INTERNAL),
				walks || !clUser.used().isEmpty() ? list(SYMBOL, QUALIFIER) : list(SYMBOL), answer));
		out.addAll(program.subList(0, widenedAt + 1));
		if (staged) {
			out.add(list(LispNames.SETQ, WIDENED, ON));
		}
		out.addAll(program.subList(widenedAt + 1, program.size()));
		return out;
	}

	/**
	 * Whether the emitted raw {@code prin1} of a program calls
	 * {@link LispNames#PRINT_BARE_P_INTERNAL}, which the program has for it alone, beside
	 * {@link LispNames#PRINT_ASK_INTERNAL}.
	 * @param definedFunction whether the program defines the named function
	 * @return whether it does
	 */
	public static boolean rawPrin1Asks(Predicate<String> definedFunction) {
		return definedFunction.test(LispNames.PRINT_ASK_INTERNAL);
	}

	// The corrections, then the rule: an external symbol of a package cl-user uses. The
	// symbol is its own true.
	private static LispVal answer(PackageResolver.WidenedClUser clUser) {
		LispVal rule = LispNil.INSTANCE;
		for (String used : clUser.used().reversed()) {
			rule = list(LispNames.IF, list(LispNames.STRING_EQ, QUALIFIER, new LispString(used)), SYMBOL, rule);
		}
		if (!clUser.used().isEmpty()) {
			rule = list(LispNames.IF, QUALIFIER, rule, LispNil.INSTANCE);
		}
		return ifOneOf(clUser.extra(), SYMBOL, ifOneOf(clUser.excluded(), LispNil.INSTANCE, rule));
	}

	private static LispVal ifOneOf(List<String> symbols, LispVal then, LispVal otherwise) {
		if (symbols.size() > PackageResolver.WidenedClUser.LISTED) {
			LispVal list = list(symbols.stream().map(LispSymbol::new).toArray(LispVal[]::new));
			return list(LispNames.IF, list(LispNames.MEMBER, SYMBOL, list(LispNames.UNSPELLED_QUOTE, list)), then,
					otherwise);
		}
		LispVal form = otherwise;
		for (String symbol : symbols.reversed()) {
			form = list(LispNames.IF,
					list(LispNames.EQ_GENERAL, SYMBOL, list(LispNames.UNSPELLED_QUOTE, new LispSymbol(symbol))), then,
					form);
		}
		return form;
	}

	private static boolean canPrint(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (!(cons.car() instanceof LispSymbol op)) {
			return true;
		}
		if (DEFINITIONS.contains(op.name())) {
			return false;
		}
		return switch (op.name()) {
			case LispNames.PROGN,
					LispNames.EVAL_WHEN ->
				cons.cdr() instanceof LispCons body && body.toList()
					.stream()
					.skip(LispNames.PROGN.equals(op.name()) ? 0 : 1)
					.anyMatch(ClUserPrinter::canPrint);
			case LispNames.DEFVAR, LispNames.DEFPARAMETER, LispNames.DEFCONSTANT, LispNames.SETQ ->
				LispMacroExpander.reachesPrin1FromTheSurface(List.of(form));
			default -> true;
		};
	}

	private static LispVal list(String operator, LispVal... arguments) {
		return new LispCons(new LispSymbol(operator), list(arguments));
	}

	private static LispVal list(LispVal... elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			list = new LispCons(elements[i], list);
		}
		return list;
	}

}
