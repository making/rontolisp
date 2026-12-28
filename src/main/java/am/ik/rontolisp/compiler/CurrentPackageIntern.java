package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispPackageException;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * A one-argument {@code intern} / {@code find-symbol} reads {@code *package*} when it
 * RUNS; the compile paths' one-argument lowerings build a bare (cl-user) spelling. In a
 * program that can run it under another package, this pass spells the default out:
 * {@code (intern x)} becomes {@code (intern x cl:*package*)} unless {@code *package*} is
 * {@code cl-user}, so the site takes the computed-designator lowering and the mention
 * keeps {@code *package*} live ({@code .kb/symbol-runtime-api.md}, "Packages at
 * runtime"). The function object -- {@code #'intern}, or {@code 'intern} in a
 * function-designator argument -- becomes a lambda making the same call, so a mapped or
 * funcalled intern reads {@code *package*} too.
 *
 * <p>
 * It runs on the user program (the read program, its inlined loads and its expanded user
 * macros) before any library is spliced: the implementation's own Lisp sources use the
 * one-argument form to intern a canonical spelling verbatim, and the lowerings synthesize
 * that form later still. A call over {@code (%home-spelling text)} is that verbatim one
 * wherever it stands, as is each in the definition of an {@link ImplementationNames
 * implementation name}, and is left as it is -- but over a literal, where it becomes the
 * bare call again, which the lowerings fold as they fold the one they were handed. A
 * program that never leaves {@code cl-user} ({@link #leavesClUser}) does without -- there
 * the bare build is the answer.
 *
 * <p>
 * So a program printed to be read back ({@code --dump-ir}) says which of its calls the
 * pass has been over already: {@link #spellingVerbatimCalls} spells them over
 * {@code %home-spelling}, and a compile reading the print is handed the calls the first
 * one was.
 */
public final class CurrentPackageIntern {

	private static final LispSymbol PACKAGE_VARIABLE = new LispSymbol(LispNames.CL_PKG + ":" + LispNames.PACKAGE_VAR);

	private static final LispSymbol NAME_VARIABLE = new LispSymbol("%CURRENT-PACKAGE-INTERN-NAME");

	private static final LispSymbol REST_VARIABLE = new LispSymbol("%CURRENT-PACKAGE-INTERN-PACKAGE");

	private CurrentPackageIntern() {
	}

	/**
	 * Whether the forms can run a call under a package other than {@code cl-user}: they
	 * switch to one, by an {@code in-package} of their own or of the data they evaluate,
	 * or give {@code *package*} one ({@link CurrentPackageScan}), as {@code uiop}'s safe
	 * syntax does around its caller's forms. Forms that mention the variable and do not
	 * resolve on their own can as well.
	 * @param program the top-level forms
	 * @return whether they can
	 */
	public static boolean leavesClUser(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		if (census.holdsMember(LispNames.IN_PACKAGE)) {
			boolean evaluates = census.holdsMember(LispNames.EVAL);
			if (program.stream().anyMatch(form -> switchesPackage(form, evaluates))) {
				return true;
			}
		}
		if (census.holdsMember(LispNames.WITH_SAFE_IO_SYNTAX, LispNames.CALL_WITH_SAFE_IO_SYNTAX)) {
			return true;
		}
		if (!census.holdsMember(LispNames.PACKAGE_VAR)) {
			return false;
		}
		try {
			return CurrentPackageScan.leavesClUser(new PackageResolver().resolveProgram(program));
		}
		catch (LispPackageException ex) {
			return true;
		}
	}

	/**
	 * Spells out the {@code *package*} default of every one-argument {@code intern} /
	 * {@code find-symbol} call of a program that {@link #leavesClUser}. A bare name the
	 * package of its form reads as another symbol -- one that shadows {@code intern} --
	 * is no call of the standard function.
	 * @param program the top-level forms
	 * @return the rewritten forms, or {@code program} itself when nothing changes
	 */
	public static List<LispVal> rewrite(List<LispVal> program) {
		PackageResolver packages = new PackageResolver();
		Defaults defaults = new Defaults(packages::currentPackageRereadsClName);
		BitSet calling = SymbolCensus.of(program)
			.placesHolding(LispNames.INTERN, LispNames.FIND_SYMBOL, LispNames.GENTEMP);
		List<LispVal> out = new ArrayList<>(program);
		boolean changed = false;
		for (int i = 0; i < out.size(); i++) {
			LispVal form = program.get(i);
			packages.followReadPackageDirective(form);
			if (calling.get(i) && !definesImplementationName(form)) {
				LispVal rewritten = CallSiteWalk.walk(form, defaults);
				changed |= rewritten != form;
				out.set(i, rewritten);
			}
		}
		return changed ? out : program;
	}

	/**
	 * {@link #rewrite(List)} of one form that runs in such a program, a macro's among
	 * them, whose bare names are those of {@code cl}.
	 * @param form the form
	 * @return the rewritten form, or {@code form} itself when nothing changes
	 */
	public static LispVal rewrite(LispVal form) {
		return CallSiteWalk.walk(form, new Defaults(name -> false));
	}

	/**
	 * A form of a program the pass has been over, as it prints to be read back by a
	 * compile: every one-argument {@code intern} / {@code find-symbol} call it holds is
	 * the verbatim one -- a library's, a lowering's, or the {@code cl-user} arm the pass
	 * wrote -- and is spelled over {@code (%home-spelling name)}, which {@link #rewrite}
	 * takes for that call. A call already so spelled, quoted data and a function object
	 * of either operator stay as they are, and so does the definition of an
	 * implementation name, which the pass leaves whole.
	 * @param form the form
	 * @param homeSpelling the operator's symbol, as the package the form is read back in
	 * reads it
	 * @return the form, rebuilt where a call is spelled
	 */
	public static LispVal spellingVerbatimCalls(LispVal form, LispSymbol homeSpelling) {
		return definesImplementationName(form) ? form : CallSiteWalk.walk(form, new Verbatim(homeSpelling));
	}

	/**
	 * The forms of a resolved program whose {@code cl-user} is known whole, with the
	 * one-argument {@code intern} calls told apart: those in the definitions of the
	 * implementation's own names are spelled over {@code (%home-spelling name)}, for they
	 * intern canonical spellings, and the backends leave such a call the primitive it is
	 * -- the loader of {@code cl-user}'s row is one of these definitions. Any other is
	 * the program's, also where a dump spells it so ({@link #spellingVerbatimCalls}), and
	 * adds its name to that row ({@code LispMacroExpander.clUserIntern}).
	 * @param program the resolved top-level forms
	 * @return the forms, rebuilt where a call is spelled otherwise
	 */
	public static List<LispVal> tellingInternsApart(List<LispVal> program) {
		BitSet calling = SymbolCensus.of(program).placesHolding(LispNames.INTERN);
		List<LispVal> out = new ArrayList<>(program);
		for (int i = calling.nextSetBit(0); i >= 0; i = calling.nextSetBit(i + 1)) {
			boolean implementation = program.get(i) instanceof LispCons definition
					&& definition.car() instanceof LispSymbol definer && LispNames.DEFUN.equals(definer.name())
					&& definition.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
					&& ImplementationNames.contains(name.name());
			out.set(i, CallSiteWalk.walk(program.get(i), new Interns(implementation)));
		}
		return out;
	}

	/**
	 * The spelling of the one-argument interns of one form of a resolved program.
	 *
	 * @param verbatim whether the form is a definition of the implementation's
	 */
	private record Interns(boolean verbatim) implements CallSiteWalk.Rewriter {

		private static final LispSymbol HOME_SPELLING = new LispSymbol(LispNames.HOME_SPELLING_INTERNAL);

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (!LispNames.INTERN.equals(head.name()) || !(form.cdr() instanceof LispCons argument)
					|| !(argument.cdr() instanceof LispNil) || argument.car() instanceof LispString) {
				return null;
			}
			if (!isHomeSpelling(argument.car())) {
				return this.verbatim ? list(head, list(HOME_SPELLING, CallSiteWalk.walk(argument.car(), this))) : null;
			}
			return !this.verbatim && ((LispCons) argument.car()).cdr() instanceof LispCons name
					? SourceProvenance.inherit(form, list(head, CallSiteWalk.walk(name.car(), this))) : null;
		}

	}

	/** The spelling of the calls of one printed form. */
	private record Verbatim(LispSymbol homeSpelling) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if ((isClOperator(head, LispNames.INTERN) || isClOperator(head, LispNames.FIND_SYMBOL))
					&& form.cdr() instanceof LispCons argument && argument.cdr() instanceof LispNil
					&& !isHomeSpelling(argument.car())) {
				return list(head, list(this.homeSpelling, CallSiteWalk.walk(argument.car(), this)));
			}
			return null;
		}

	}

	// (defun cl::%name ...): a definition of the implementation's own Lisp, which a
	// program holds where it is a dump (--dump-ir) read back. Its one-argument calls
	// name canonical spellings, and the table %baked-symbols fills by them is the one
	// a rewritten call would look in.
	private static boolean definesImplementationName(LispVal form) {
		return form instanceof LispCons definition && definition.car() instanceof LispSymbol definer
				&& isClOperator(definer, LispNames.DEFUN) && definition.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name && name.qualifiedName() != null
				&& clMember(name) instanceof String member && ImplementationNames.contains(member);
	}

	private static boolean switchesPackage(LispVal form, boolean evaluates) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head) {
				if (isClOperator(head, LispNames.QUOTE) && !evaluates) {
					return false;
				}
				if (isClOperator(head, LispNames.IN_PACKAGE) && cons.cdr() instanceof LispCons arg
						&& !isClUser(arg.car())) {
					return true;
				}
			}
			if (switchesPackage(cons.car(), evaluates)) {
				return true;
			}
			node = cons.cdr();
		}
		return false;
	}

	private static boolean isClUser(LispVal designator) {
		String name = switch (designator) {
			case LispString str -> str.value();
			case LispSymbol sym -> sym.name();
			default -> null;
		};
		if (name == null) {
			return false;
		}
		String bare = name.startsWith("#:") ? name.substring(2) : name.startsWith(":") ? name.substring(1) : name;
		String upper = bare.toUpperCase(Locale.ROOT);
		return LispNames.CL_USER_PKG.equals(upper) || "COMMON-LISP-USER".equals(upper);
	}

	// (if (eq cl:*package* :cl-user) (OP name) (OP name cl:*package*)): under cl-user the
	// one-argument lowering stays (a literal find-symbol folds, a fresh name is
	// :internal); elsewhere the computed-designator one runs. A name that is neither a
	// literal nor a variable is evaluated once, bound first.
	private static LispVal currentPackageCall(LispSymbol op, LispVal name) {
		boolean simple = name instanceof LispString || name instanceof LispSymbol;
		LispVal value = simple ? name : NAME_VARIABLE;
		LispVal choice = list(cl(LispNames.IF), list(cl("EQ"), PACKAGE_VARIABLE, new LispSymbol(":CL-USER")),
				list(op, value), list(op, value, PACKAGE_VARIABLE));
		return simple ? choice : list(cl(LispNames.LET), list(list(NAME_VARIABLE, name)), choice);
	}

	// The function object with the call's *package* default:
	// #'(lambda (name &rest p) (if p (OP name (car p)) <the call above>)).
	private static LispVal currentPackageFunction(LispSymbol op) {
		LispVal call = list(cl(LispNames.IF), REST_VARIABLE, list(op, NAME_VARIABLE, list(cl("CAR"), REST_VARIABLE)),
				currentPackageCall(op, NAME_VARIABLE));
		LispVal lambda = list(cl(LispNames.LAMBDA), list(NAME_VARIABLE, new LispSymbol("&REST"), REST_VARIABLE), call);
		return list(cl(LispNames.FUNCTION), lambda);
	}

	private static LispSymbol cl(String member) {
		return new LispSymbol(LispNames.CL_PKG + ":" + member);
	}

	private static LispVal list(LispVal... elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			result = new LispCons(elements[i], result);
		}
		return result;
	}

	// The operator spelled bare or cl-qualified, as the reader leaves it before package
	// resolution.
	private static boolean isClOperator(LispSymbol head, String member) {
		return member.equals(clMember(head));
	}

	/** The member a bare or cl-qualified spelling names, or null for any other. */
	private static @Nullable String clMember(LispSymbol symbol) {
		PackageRegistry.QualifiedName qn = symbol.qualifiedName();
		if (qn == null) {
			return symbol.name();
		}
		return LispNames.CL_PKG.equals(qn.pkg()) || "COMMON-LISP".equals(qn.pkg()) ? qn.member() : null;
	}

	// (%home-spelling text): the name of the symbol whose canonical spelling is the text,
	// whatever package is current -- how the implementation, and a program printed to be
	// read back (--dump-ir), spell the one-argument call they mean verbatim, and the call
	// stays the one it was.
	private static boolean isHomeSpelling(LispVal name) {
		return name instanceof LispCons call && call.car() instanceof LispSymbol op
				&& isClOperator(op, LispNames.HOME_SPELLING_INTERNAL);
	}

	/**
	 * The rewrite of the forms of one program.
	 *
	 * @param readsAsAnother whether the package of the form being walked reads a bare
	 * standard name as some other symbol
	 */
	private record Defaults(Predicate<String> readsAsAnother) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			List<LispVal> parts = form.toList();
			LispVal argument = parts.size() == 2 ? parts.get(1) : null;
			if (argument != null && isInternOperator(head)) {
				if (!isHomeSpelling(argument)) {
					return SourceProvenance.inherit(form, currentPackageCall(head, walked(argument)));
				}
				// The verbatim call of a literal is the bare one, which a lowering folds;
				// of a computed name it compiles to the same code either way, and keeps
				// saying what it is.
				if (((LispCons) argument).cdr() instanceof LispCons text && text.car() instanceof LispString
						&& text.cdr() instanceof LispNil) {
					return SourceProvenance.inherit(form, list(head, text.car()));
				}
			}
			if (parts.size() < 3 && isStandard(head, LispNames.GENTEMP)) {
				// The prelude's function interns through the one-argument form as well.
				LispVal prefix = argument != null ? walked(argument) : new LispString("T");
				return SourceProvenance.inherit(form, list(head, prefix, PACKAGE_VARIABLE));
			}
			if (argument instanceof LispSymbol name && isStandard(head, LispNames.FUNCTION) && isInternOperator(name)) {
				return SourceProvenance.inherit(form, currentPackageFunction(name));
			}
			// A quoted 'intern in a function designator position is #'intern.
			String operator = clMember(head);
			if (operator == null) {
				return null;
			}
			int designator = FunctionDesignators.designatorArgument(operator);
			if (designator > 0 && designator < parts.size()
					&& quotedInternOperator(parts.get(designator)) instanceof LispSymbol name
					&& isStandard(head, operator)) {
				for (int i = 1; i < parts.size(); i++) {
					parts.set(i, i == designator ? currentPackageFunction(name) : walked(parts.get(i)));
				}
				return SourceProvenance.inherit(form, LispCons.rebuiltList(form, parts));
			}
			return null;
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

		private LispVal walked(LispVal form) {
			return CallSiteWalk.walk(form, this);
		}

		private boolean isStandard(LispSymbol symbol, String member) {
			return isClOperator(symbol, member)
					&& (symbol.qualifiedName() != null || !this.readsAsAnother.test(member));
		}

		private boolean isInternOperator(LispSymbol symbol) {
			return isStandard(symbol, LispNames.INTERN) || isStandard(symbol, LispNames.FIND_SYMBOL);
		}

		private @Nullable LispSymbol quotedInternOperator(LispVal form) {
			return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& isClOperator(head, LispNames.QUOTE) && cons.cdr() instanceof LispCons arg
					&& arg.cdr() instanceof LispNil && arg.car() instanceof LispSymbol name && isInternOperator(name)
							? name : null;
		}

	}

}
