package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * {@code t} as the stream argument of an input or output operator: the value of
 * {@code *terminal-io*} (CLHS, "stream designator" on each operator's page), of every
 * operator but {@code format}, whose {@code t} is {@code *standard-output*}.
 *
 * <p>
 * Every backend takes {@code t} for the process's own streams, which is the same thing
 * while the variable keeps its first value. So only a program that gives it another
 * ({@link #rebinds}) is changed: a stream argument that is {@code t}, or can be, is read
 * through the variable, and the variable starts as a stream value over the process's
 * streams ({@link LispLayout.Kinds#TERMINAL}) -- the program may keep it aside or build a
 * stream on it, where a {@code t} would designate the new value. {@code *query-io*} and
 * {@code *debug-io*} keep the {@code t} and so follow the variable;
 * {@code *trace-output*} does not, as SBCL's does not, and takes the standard output's
 * stream value.
 *
 * <p>
 * {@link #seed} runs ahead of the prelude, whose selection sees what it writes;
 * {@link #resolve} behind it, over the prelude's own calls too, and ahead of the Gray
 * rewrite, which takes a literal {@code t} for no instance.
 */
public final class TerminalDesignators {

	/**
	 * The defun a stream argument that can be {@code t} is read through, which a program
	 * holds when it rebinds {@code *terminal-io*}.
	 */
	public static final String HELPER = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			LispNames.TERMINAL_DESIGNATOR_INTERNAL);

	private static final SequencedSet<String> VARIABLE = Collections
		.unmodifiableSequencedSet(new LinkedHashSet<>(List.of(LispNames.TERMINAL_IO_VAR)));

	private final boolean active;

	private final Set<String> defined;

	private TerminalDesignators(boolean active, Set<String> defined) {
		this.active = active;
		this.defined = defined;
	}

	/**
	 * What {@code *terminal-io*} is to the program.
	 * @param program the top-level forms, ahead of the prelude's
	 * @return the pass, which changes nothing in a program that does not rebind it
	 */
	public static TerminalDesignators of(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		if (!census.holdsMember(LispNames.TERMINAL_IO_VAR)
				|| !(rebinds(program) || (census.holdsMember(LispNames.MAKE_THREAD)
						&& program.stream().anyMatch(form -> quotesVariable(form, false))))) {
			return new TerminalDesignators(false, Set.of());
		}
		Set<String> defined = new HashSet<>();
		for (LispVal form : program) {
			StreamOperandChecks.collectDefinedOperators(form, defined);
		}
		return new TerminalDesignators(true, Set.copyOf(defined));
	}

	/**
	 * Puts the variable's stream and the defun that reads it in front of the program.
	 * @param program the top-level forms, ahead of the prelude's
	 * @return the forms, or {@code program} itself where nothing changes
	 */
	public List<LispVal> seed(List<LispVal> program) {
		if (!this.active) {
			return program;
		}
		LispSymbol stream = new LispSymbol("STREAM");
		LispSymbol terminal = new LispSymbol(LispNames.TERMINAL_IO_VAR);
		List<LispVal> out = new ArrayList<>();
		// (defun %terminal-designator (stream) (if (eq stream t) *terminal-io* stream))
		out.add(call(LispNames.DEFUN, new LispSymbol(HELPER), list(stream),
				call(LispNames.IF, call(LispNames.EQ_GENERAL, stream, LispTrue.INSTANCE), terminal, stream)));
		out.add(streamFor(LispNames.TERMINAL_IO_VAR, LispLayout.Kinds.TERMINAL));
		out.addAll(program);
		return out;
	}

	// (if (eq V t) (setq V STREAM) nil)
	private static LispVal streamFor(String variable, String kind) {
		LispSymbol symbol = new LispSymbol(variable);
		return call(LispNames.IF, call(LispNames.EQ_GENERAL, symbol, LispTrue.INSTANCE),
				call(LispNames.SETQ, symbol, StreamDesignators.standardStream(kind)), LispNil.INSTANCE);
	}

	/**
	 * Reads every stream argument that can be {@code t} through the variable.
	 * @param program the top-level forms, the prelude's among them
	 * @return the forms, or {@code program} itself where nothing changes
	 */
	public List<LispVal> resolve(List<LispVal> program) {
		if (!this.active) {
			return program;
		}
		List<LispVal> out = new ArrayList<>();
		if (SymbolCensus.of(program).holdsMember(LispNames.TRACE_OUTPUT_VAR)) {
			out.add(streamFor(LispNames.TRACE_OUTPUT_VAR, LispLayout.Kinds.STANDARD_OUTPUT));
		}
		Rewriter rewriter = new Rewriter(this.defined);
		for (LispVal form : program) {
			out.add(CallSiteWalk.walk(form, rewriter));
		}
		return out;
	}

	/**
	 * The function values' half: the bodies {@link FunctionValueWrappers} makes call the
	 * operators with the stream they are handed.
	 * @param wrapper a {@code (setq name (lambda ...))} form
	 * @param defined the names the program defines
	 * @return the form, unchanged for {@code format} and in a program {@link #seed} did
	 * not change
	 */
	static LispVal resolveWrapper(LispVal wrapper, Set<String> defined) {
		if (!defined.contains(HELPER) || (wrapper instanceof LispCons setq && setq.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name && LispNames.FORMAT.equals(name.name()))) {
			return wrapper;
		}
		return CallSiteWalk.walk(wrapper, new Rewriter(Set.of()));
	}

	/**
	 * Whether the forms give {@code *terminal-io*} another value: a binding of it, or of
	 * variables computed at run time, or an assignment.
	 * @param forms top-level forms
	 * @return whether they do
	 */
	public static boolean rebinds(List<LispVal> forms) {
		return !SpecialVarCollector.collectDynamicallyBound(forms, VARIABLE).isEmpty()
				|| forms.stream().anyMatch(TerminalDesignators::assigns);
	}

	private static boolean assigns(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && cons.isProperList()) {
			String operator = head.unqualifiedName();
			if (LispNames.isQuote(operator)) {
				return false;
			}
			List<LispVal> parts = cons.toList();
			boolean assigned = switch (operator) {
				case LispNames.SETQ, LispNames.SETF, LispNames.PSETQ, LispNames.PSETF -> places(parts, 2);
				case LispNames.SHIFTF, LispNames.ROTATEF -> places(parts, 1);
				case LispNames.MULTIPLE_VALUE_SETQ ->
					parts.size() > 1 && parts.get(1) instanceof LispCons variables && variables.isProperList()
							&& variables.toList().stream().anyMatch(TerminalDesignators::isPlace);
				case LispNames.SET -> parts.size() > 1 && isQuotedVariable(parts.get(1));
				default -> false;
			};
			if (assigned) {
				return true;
			}
		}
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (assigns(cons.car())) {
				return true;
			}
			rest = cons.cdr();
		}
		return false;
	}

	private static boolean places(List<LispVal> parts, int step) {
		for (int i = 1; i < parts.size(); i += step) {
			if (isPlace(parts.get(i))) {
				return true;
			}
		}
		return false;
	}

	// V or (symbol-value 'V)
	private static boolean isPlace(LispVal form) {
		return isVariable(form) || (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.SYMBOL_VALUE.equals(head.unqualifiedName()) && cons.cdr() instanceof LispCons argument
				&& isQuotedVariable(argument.car()));
	}

	// Whether quoted data holds the variable: the bindings of a thread the program makes.
	private static boolean quotesVariable(LispVal form, boolean quoted) {
		LispVal rest = form;
		boolean data = quoted || (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.isQuote(head.name()));
		while (rest instanceof LispCons cons) {
			if (quotesVariable(cons.car(), data)) {
				return true;
			}
			rest = cons.cdr();
		}
		return data && isVariable(rest);
	}

	private static boolean isQuotedVariable(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.isQuote(head.unqualifiedName()) && cons.cdr() instanceof LispCons quoted
				&& isVariable(quoted.car());
	}

	private static boolean isVariable(LispVal form) {
		return form instanceof LispSymbol symbol && LispNames.TERMINAL_IO_VAR.equals(symbol.unqualifiedName());
	}

	private record Rewriter(Set<String> defined) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (LispNames.PRINT_UNREADABLE_OBJECT.equals(head.unqualifiedName())) {
				return this.withObjectStream(form);
			}
			// Another package's operator of a standard name (P::READ-LINE) is not the
			// standard operator and takes no standard stream designator.
			String standard = StreamOperandChecks.standardName(head);
			if (standard == null) {
				return null;
			}
			List<LispVal> parts = form.toList();
			boolean format = LispNames.FORMAT.equals(standard);
			int index = format ? 1 : StreamOperandChecks.terminalArgument(head);
			if (index < 0 || parts.size() <= index || this.defined.contains(standard)
					|| (format ? !followsTerminal(parts.get(index)) : isNeverT(parts.get(index)))) {
				return null;
			}
			List<LispVal> out = new ArrayList<>(parts.size());
			out.add(head);
			for (int i = 1; i < parts.size(); i++) {
				out.add(CallSiteWalk.walk(parts.get(i), this));
			}
			out.set(index, designated(out.get(index)));
			return LispCons.rebuiltList(form, out);
		}

		// (print-unreadable-object (object stream ...) body...), whose writes its
		// expansion spells later.
		private @Nullable LispVal withObjectStream(LispCons form) {
			if (!(form.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispCons specCons)
					|| !specCons.isProperList()) {
				return null;
			}
			List<LispVal> spec = new ArrayList<>(specCons.toList());
			if (spec.size() < 2 || isNeverT(spec.get(1))) {
				return null;
			}
			spec.set(1, designated(spec.get(1)));
			return CallSiteWalk.walk(
					LispCons.rebuilt(form, form.car(), new LispCons(LispCons.rebuiltList(specCons, spec), rest.cdr())),
					this);
		}

		// The two variables that hold the t of *terminal-io*, which a format destination
		// would take for its own.
		private static boolean followsTerminal(LispVal stream) {
			return stream instanceof LispSymbol symbol && (LispNames.QUERY_IO_VAR.equals(symbol.unqualifiedName())
					|| LispNames.DEBUG_IO_VAR.equals(symbol.unqualifiedName()));
		}

		private static LispVal designated(LispVal stream) {
			return stream instanceof LispTrue ? new LispSymbol(LispNames.TERMINAL_IO_VAR)
					: list(new LispSymbol(HELPER), stream);
		}

		// nil, a keyword of a stream-less keyword call, a variable holding a stream, and
		// what the walk has resolved.
		private static boolean isNeverT(LispVal stream) {
			if (stream instanceof LispSymbol symbol) {
				return symbol.name().startsWith(":")
						|| (StreamOperandChecks.isStandardStreamVariable(symbol.unqualifiedName())
								&& !followsTerminal(stream));
			}
			return stream instanceof LispNil || stream instanceof LispInteger || (stream instanceof LispCons cons
					&& cons.car() instanceof LispSymbol head && HELPER.equals(head.name()));
		}

	}

	private static LispVal call(String operator, LispVal... arguments) {
		return new LispCons(new LispSymbol(operator), list(arguments));
	}

	private static LispVal list(LispVal... elements) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			tail = new LispCons(elements[i], tail);
		}
		return tail;
	}

}
