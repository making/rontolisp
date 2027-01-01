package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The compile paths' check that a stream operator's argument is a stream: a call site
 * whose stream argument is not a literal designator gets it wrapped in
 * {@code (%check-stream x 'op designator-p)}, which answers {@code x} or signals
 * {@code op}'s {@code STREAM} type-error ({@code .kb/error-handling.md}, "A wrong-type
 * argument names its operator"). A binding of a standard stream variable is checked the
 * same way, which is when SBCL's declared type refuses it, so a stream-less call needs no
 * check. Where a stream can be a value the check also refuses a closed stream and one
 * that cannot do what the operator does ({@link #neededAbilities}).
 *
 * <p>
 * A stream bound to {@code *standard-output*} or {@code *standard-input*} may have been
 * closed since. In a program that gives one of the two another value
 * ({@link Result#resolvesDesignators}) a stream-less call is checked too, and a check
 * given nil answers the stream nil stands for there, checked ({@link #helperCall}): a
 * function value called without a stream and a nil no form shows need no site of their
 * own.
 *
 * <p>
 * It runs on the resolved program, so {@code foo::read} is no {@code read}, and after the
 * front end's Gray and pushback rewrites, whose helpers stand in for the operators. A
 * defun of the implementation's own ({@link ImplementationNames#isInternalDefun}) is left
 * alone: an internal helper's stream was checked where its caller named it. So is a write
 * to the variable of a {@code with-output-to-string} that nothing but its body's own
 * writes reads: the stream is open, and takes text, until the form ends.
 *
 * <p>
 * {@code format} also takes a string with a fill pointer, and a {@code write-string} of
 * its text would not. In a program that can hold one, which the prelude's splice of
 * {@code %format-write} says, a computed destination goes through
 * {@link #formatThroughDestination} instead ({@code .kb/format.md}, "A string with a fill
 * pointer").
 */
public final class StreamOperandChecks {

	private StreamOperandChecks() {
	}

	/**
	 * The operator a call head stands for and where its stream argument is.
	 *
	 * @param operator the reported name
	 * @param streamIndex the stream argument's index in the call form
	 * @param designator whether nil designates a standard stream rather than being
	 * refused
	 */
	private record Site(String operator, int streamIndex, boolean designator) {
	}

	private static final int TEXT_OUT = LispLayout.Abilities.OUTPUT | LispLayout.Abilities.CHARACTER;

	private static final Map<String, Site> SITES = sites();

	private static final Map<String, Site> CHECKED_OPERATORS = plainOperators();

	private static final Map<String, Integer> NEEDED_ABILITIES = neededAbilities();

	private static final Set<String> STANDARD_STREAM_VARS = Set.of(LispNames.STANDARD_OUTPUT_VAR,
			LispNames.STANDARD_INPUT_VAR, LispNames.ERROR_OUTPUT_VAR, LispNames.TRACE_OUTPUT_VAR,
			LispNames.DEBUG_IO_VAR, LispNames.QUERY_IO_VAR, LispNames.TERMINAL_IO_VAR);

	private static final Set<String> DESIGNATED_STREAM_VARS = Set.of(LispNames.STANDARD_OUTPUT_VAR,
			LispNames.STANDARD_INPUT_VAR);

	// What a rewrite ahead of this pass has put around a format destination, whose value
	// it hands to the write alone.
	private static final Set<String> DESTINATION_CHECKS = Set.of(LispNames.CHECK_STREAM_INTERNAL,
			LispNames.FORMAT_DESTINATION_INTERNAL);

	private static final Set<String> DEFINERS = Set.of(LispNames.DEFUN, LispNames.DEFGENERIC, LispNames.DEFMETHOD,
			LispNames.DEFMACRO);

	private static Map<String, Site> plainOperators() {
		Map<String, Site> table = new HashMap<>();
		// nil designates a standard stream for the binary operators too, here where SBCL
		// refuses it (.kb/read-load-streams.md, "Binary streams and binary standard
		// I/O").
		for (String op : List.of(LispNames.WRITE_CHAR, LispNames.WRITE_STRING, LispNames.WRITE_LINE, LispNames.PRINC,
				LispNames.PRIN1, LispNames.PRINT, LispNames.UNREAD_CHAR, LispNames.PEEK_CHAR, LispNames.WRITE_BYTE,
				LispNames.READ_SEQUENCE, LispNames.WRITE_SEQUENCE)) {
			table.put(op, new Site(op, 2, true));
		}
		for (String op : List.of(LispNames.TERPRI, LispNames.FRESH_LINE, LispNames.FORCE_OUTPUT,
				LispNames.FINISH_OUTPUT, LispNames.CLEAR_OUTPUT, LispNames.FORMAT, LispNames.READ_CHAR,
				LispNames.READ_CHAR_NO_HANG, LispNames.READ_LINE, LispNames.LISTEN, LispNames.READ_BYTE)) {
			table.put(op, new Site(op, 1, true));
		}
		for (String op : List.of(LispNames.FILE_POSITION, LispNames.FILE_LENGTH, LispNames.INPUT_STREAM_P,
				LispNames.OUTPUT_STREAM_P, LispNames.OPEN_STREAM_P, LispNames.STREAM_ELEMENT_TYPE)) {
			table.put(op, new Site(op, 1, false));
		}
		return Map.copyOf(table);
	}

	private static Map<String, Integer> neededAbilities() {
		Map<String, Integer> table = new HashMap<>();
		int textOut = TEXT_OUT;
		for (String op : List.of(LispNames.WRITE_CHAR, LispNames.WRITE_STRING, LispNames.WRITE_LINE, LispNames.PRINC,
				LispNames.PRIN1, LispNames.PRINT, LispNames.TERPRI, LispNames.FORMAT)) {
			table.put(op, textOut);
		}
		int textIn = LispLayout.Abilities.INPUT | LispLayout.Abilities.CHARACTER;
		for (String op : List.of(LispNames.READ_CHAR, LispNames.READ_CHAR_NO_HANG, LispNames.READ_LINE,
				LispNames.PEEK_CHAR, LispNames.UNREAD_CHAR, LispNames.READ, LispNames.READ_PRESERVING_WHITESPACE)) {
			table.put(op, textIn);
		}
		table.put(LispNames.WRITE_BYTE, LispLayout.Abilities.OUTPUT | LispLayout.Abilities.BINARY);
		table.put(LispNames.READ_BYTE, LispLayout.Abilities.INPUT | LispLayout.Abilities.BINARY);
		// A sequence's buffer picks the element (.kb/read-load-streams.md, "The stream
		// picks the element").
		table.put(LispNames.WRITE_SEQUENCE, LispLayout.Abilities.OUTPUT);
		table.put(LispNames.READ_SEQUENCE, LispLayout.Abilities.INPUT);
		// A binary stream stays at column 0, and has an answer to whether input waits.
		table.put(LispNames.FRESH_LINE, LispLayout.Abilities.OUTPUT);
		table.put(LispNames.LISTEN, LispLayout.Abilities.INPUT);
		// These four only ask that it is open: SBCL answers nil on an input stream.
		for (String op : List.of(LispNames.FORCE_OUTPUT, LispNames.FINISH_OUTPUT, LispNames.CLEAR_OUTPUT,
				LispNames.CLEAR_INPUT)) {
			table.put(op, 0);
		}
		// The pretty-printer entry points write text to the stream they name; the block's
		// own check lives in its expansion (LispMacroExpander.expandPprintLogicalBlock).
		for (String op : List.of(LispNames.PPRINT_LOGICAL_BLOCK, LispNames.PPRINT_FILL, LispNames.PPRINT_LINEAR,
				LispNames.PPRINT_TABULAR)) {
			table.put(op, textOut);
		}
		return Map.copyOf(table);
	}

	/**
	 * What an operator needs of a stream value, as the {@code %check-stream} helper's
	 * argument: {@link LispLayout.Abilities} bits, 0 for an open stream of any kind, nil
	 * for an operator that asks nothing of an open or closed stream (the queries).
	 * @param operator the operator a check reports
	 * @return the form
	 */
	public static LispVal neededAbilities(@Nullable String operator) {
		Integer needed = operator == null ? null : NEEDED_ABILITIES.get(operator);
		return needed == null ? LispNil.INSTANCE : new LispInteger(needed);
	}

	/**
	 * {@link #neededAbilities(String)} for the interpreter.
	 * @param operator the operator a check reports
	 * @return the bits, null when it asks nothing
	 */
	public static @Nullable Integer neededAbilityBits(@Nullable String operator) {
		return operator == null ? null : NEEDED_ABILITIES.get(operator);
	}

	private static Map<String, Site> sites() {
		Map<String, Site> table = new HashMap<>(plainOperators());
		helper(table, "%GRAY-WRITE-STRING-DISPATCH", LispNames.WRITE_STRING);
		helper(table, "%GRAY-WRITE-STRING-BOUNDS-DISPATCH", LispNames.WRITE_STRING);
		helper(table, "%GRAY-WRITE-CHAR-DISPATCH", LispNames.WRITE_CHAR);
		helper(table, "%GRAY-WRITE-LINE-DISPATCH", LispNames.WRITE_LINE);
		helper(table, "%GRAY-WRITE-LINE-BOUNDS-DISPATCH", LispNames.WRITE_LINE);
		helper(table, "%GRAY-PRINC-DISPATCH", LispNames.PRINC);
		helper(table, "%GRAY-PRIN1-DISPATCH", LispNames.PRIN1);
		helper(table, "%GRAY-PRINT-DISPATCH", LispNames.PRINT);
		helper(table, "%GRAY-TERPRI-DISPATCH", LispNames.TERPRI);
		helper(table, "%GRAY-FRESH-LINE-DISPATCH", LispNames.FRESH_LINE);
		helper(table, "%GRAY-FORCE-OUTPUT-DISPATCH", LispNames.FORCE_OUTPUT);
		helper(table, "%GRAY-FINISH-OUTPUT-DISPATCH", LispNames.FINISH_OUTPUT);
		helper(table, "%GRAY-CLEAR-OUTPUT-DISPATCH", LispNames.CLEAR_OUTPUT);
		helper(table, "%GRAY-WRITE-BYTE-DISPATCH", LispNames.WRITE_BYTE);
		helper(table, "%GRAY-READ-BYTE-DISPATCH", LispNames.READ_BYTE);
		helper(table, "%GRAY-READ-CHAR-DISPATCH", LispNames.READ_CHAR);
		helper(table, "%GRAY-READ-CHAR-NO-HANG-DISPATCH", LispNames.READ_CHAR_NO_HANG);
		helper(table, "%GRAY-READ-LINE-DISPATCH", LispNames.READ_LINE);
		helper(table, "%GRAY-PEEK-CHAR-DISPATCH", LispNames.PEEK_CHAR);
		helper(table, "%GRAY-UNREAD-CHAR-DISPATCH", LispNames.UNREAD_CHAR);
		helper(table, "%GRAY-LISTEN-DISPATCH", LispNames.LISTEN);
		helper(table, "%GRAY-READ-SEQUENCE-DISPATCH", LispNames.READ_SEQUENCE);
		helper(table, "%GRAY-WRITE-SEQUENCE-DISPATCH", LispNames.WRITE_SEQUENCE);
		helper(table, "%GRAY-FILE-POSITION-DISPATCH", LispNames.FILE_POSITION);
		helper(table, "%GRAY-FILE-POSITION-SET-DISPATCH", LispNames.FILE_POSITION);
		helper(table, "%GRAY-BROADCAST-FILE-LENGTH", LispNames.FILE_LENGTH);
		helper(table, "%GRAY-INPUT-STREAM-P-DISPATCH", LispNames.INPUT_STREAM_P);
		helper(table, "%GRAY-OUTPUT-STREAM-P-DISPATCH", LispNames.OUTPUT_STREAM_P);
		helper(table, "%GRAY-OPEN-STREAM-P-DISPATCH", LispNames.OPEN_STREAM_P);
		helper(table, "%GRAY-STREAM-ELEMENT-TYPE-DISPATCH", LispNames.STREAM_ELEMENT_TYPE);
		helper(table, LispNames.UNREAD_READ_CHAR_INTERNAL, LispNames.READ_CHAR);
		helper(table, LispNames.UNREAD_PEEK_CHAR_INTERNAL, LispNames.PEEK_CHAR);
		helper(table, LispNames.UNREAD_READ_LINE_INTERNAL, LispNames.READ_LINE);
		helper(table, LispNames.UNREAD_LISTEN_INTERNAL, LispNames.LISTEN);
		helper(table, LispNames.UNREAD_CHAR_PUSH_INTERNAL, LispNames.UNREAD_CHAR);
		helper(table, LispNames.UNREAD_FILE_POSITION_INTERNAL, LispNames.FILE_POSITION);
		helper(table, LispNames.UNREAD_FILE_POSITION_SET_INTERNAL, LispNames.FILE_POSITION);
		// What #'read-line calls where it can be handed a true eof-error-p.
		table.put(LispNames.READ_LINE_FULL_INTERNAL, Objects.requireNonNull(table.get(LispNames.READ_LINE)));
		return Map.copyOf(table);
	}

	// A helper keeps the shape of the operator it stands for, under its internal name.
	private static void helper(Map<String, Site> table, String helper, String operator) {
		table.put(PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, helper),
				Objects.requireNonNull(table.get(operator)));
	}

	/**
	 * The stream operators the interpreter checks at its function seam, each to whether
	 * nil designates a standard stream.
	 * @return the operator names to their designator flags
	 */
	public static Map<String, Boolean> designatorByOperator() {
		Map<String, Boolean> flags = new HashMap<>();
		CHECKED_OPERATORS.forEach((op, site) -> flags.put(op, site.designator()));
		return Map.copyOf(flags);
	}

	/**
	 * The argument index of a checked operator's stream.
	 * @param operator the operator
	 * @return the index among the arguments, the first being 0
	 */
	public static int streamArgument(String operator) {
		return Objects.requireNonNull(CHECKED_OPERATORS.get(operator)).streamIndex() - 1;
	}

	/**
	 * Where a call spells the stream for which {@code t} stands for {@code *terminal-io*}
	 * ({@link TerminalDesignators}): that of every operator checked here, resolved or
	 * not, but {@code format} and the queries, which take no designator, and of the
	 * prelude's reading functions, whose bodies hand it on.
	 * @param head the call's operator
	 * @return the argument's index in the call form, or -1
	 */
	static int terminalArgument(LispSymbol head) {
		Site site = SITES.get(head.name());
		if (site == null) {
			site = CHECKED_OPERATORS.get(head.unqualifiedName());
		}
		if (site != null) {
			return site.designator() && !LispNames.FORMAT.equals(site.operator()) ? site.streamIndex() : -1;
		}
		return switch (head.unqualifiedName()) {
			case LispNames.READ, LispNames.READ_PRESERVING_WHITESPACE, LispNames.CLEAR_INPUT -> 1;
			case LispNames.READ_DELIMITED_LIST -> 2;
			default -> -1;
		};
	}

	/**
	 * Where a call of a standard operator spells the stream it works on, or asks about:
	 * that of every operator checked here and of the others that take one.
	 * @param operator the operator's standard name
	 * @return the argument's index in the call form, or -1
	 */
	static int streamOperand(String operator) {
		Site site = CHECKED_OPERATORS.get(operator);
		if (site != null) {
			return site.streamIndex();
		}
		return switch (operator) {
			case LispNames.READ, LispNames.READ_PRESERVING_WHITESPACE, LispNames.CLEAR_INPUT, LispNames.CLOSE,
					LispNames.STREAMP, LispNames.INTERACTIVE_STREAM_P, LispNames.STREAM_EXTERNAL_FORMAT,
					LispNames.FILE_STRING_LENGTH ->
				1;
			case LispNames.READ_DELIMITED_LIST, LispNames.PPRINT -> 2;
			default -> -1;
		};
	}

	/**
	 * The name the stream checks and the terminal-designator rewrite know an operator by:
	 * a bare or {@code cl}-qualified symbol's member, an implementation name of
	 * {@code rontolisp}'s as it stands (a Gray dispatch helper is such a name), and null
	 * for another package's symbol -- {@code P::READ-LINE} names a package's own
	 * operator, not the standard one (.kb/packages.md, "The names the passes match").
	 * @param symbol the symbol
	 * @return the operator's name, or null
	 */
	static @Nullable String standardName(LispSymbol symbol) {
		PackageRegistry.QualifiedName qn = symbol.qualifiedName();
		if (qn == null) {
			return symbol.name();
		}
		if (LispNames.CL_PKG.equals(qn.pkg()) || "COMMON-LISP".equals(qn.pkg())) {
			return qn.member();
		}
		return LispNames.RONTOLISP_PKG.equals(qn.pkg()) ? symbol.name() : null;
	}

	/**
	 * Adds the names of the standard operators taking a stream that a form of the program
	 * defines itself: a definition of another package's operator of the same name is no
	 * definition of the standard one.
	 * @param form a top-level form, resolved or not
	 * @param defined the standard operators' names
	 */
	static void collectDefinedOperators(LispVal form, Set<String> defined) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& DEFINERS.contains(head.unqualifiedName()) && cons.cdr() instanceof LispCons args
				&& args.car() instanceof LispSymbol name && terminalArgument(name) >= 0) {
			String standard = standardName(name);
			if (standard != null) {
				defined.add(standard);
			}
		}
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			collectDefinedOperators(cons.car(), defined);
			rest = cons.cdr();
		}
	}

	/**
	 * Whether the symbol names a standard stream variable, whose binding is checked.
	 * @param name the variable's symbol name
	 * @return whether it does
	 */
	public static boolean isStandardStreamVariable(String name) {
		return STANDARD_STREAM_VARS.contains(name);
	}

	/**
	 * A call whose lowering writes through another operator, with its stream checked
	 * first, so its report names the operator called: the interpreter's expansions of
	 * {@code format} and the print family when a condition report or a method routes
	 * them.
	 * @param call the call
	 * @return the call to expand
	 */
	public static LispCons checkedCall(LispCons call) {
		if (call.car() instanceof LispSymbol head && call.isProperList()) {
			Site site = CHECKED_OPERATORS.get(head.name());
			List<LispVal> parts = call.toList();
			if (site != null && parts.size() > site.streamIndex()
					&& !needsNoCheck(parts.get(site.streamIndex()), site.designator(), site.operator())) {
				List<LispVal> out = new ArrayList<>(parts);
				out.set(site.streamIndex(), checked(parts.get(site.streamIndex()), site.operator(), site.designator()));
				return (LispCons) list(out.toArray(LispVal[]::new));
			}
		}
		return call;
	}

	/**
	 * The check of a {@code format} destination, for a rewrite that binds it and writes
	 * through {@code write-string}.
	 * @param destination the destination's form
	 * @return the form
	 */
	public static LispVal checkedFormatDestination(LispVal destination) {
		return needsNoCheck(destination, true, LispNames.FORMAT) ? destination
				: checked(destination, LispNames.FORMAT, true);
	}

	/**
	 * Whether a {@code format} destination's form can hold a value that takes a run-time
	 * check.
	 * @param destination the destination's form
	 * @return whether it can
	 */
	public static boolean formatDestinationIsComputed(LispVal destination) {
		return !needsNoCheck(destination, true, LispNames.FORMAT);
	}

	/**
	 * Whether the prelude spliced {@code %format-write}, so {@code format} can meet a
	 * string with a fill pointer in this program.
	 * @param program the top-level forms
	 * @return whether it did
	 */
	public static boolean formatTakesStrings(List<LispVal> program) {
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons args
					&& args.car() instanceof LispSymbol name && LispNames.FORMAT_WRITE_INTERNAL.equals(name.name())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A {@code format} call with a computed destination, as what takes a string with a
	 * fill pointer too: {@code (%format-write (%format-destination D) (format nil C
	 * ARGS...) FRESH)}, {@code FRESH} what the destination is asked of a {@code ~&} that
	 * opens the control. The destination is evaluated and checked first, as everywhere,
	 * and the text is written once, after the arguments. Any other call is returned as it
	 * is.
	 * @param call the call
	 * @return the call to evaluate
	 */
	public static LispCons formatThroughDestination(LispCons call) {
		if (call.car() instanceof LispSymbol head && LispNames.FORMAT.equals(head.name()) && call.isProperList()) {
			List<LispVal> parts = call.toList();
			if (parts.size() >= 3 && formatDestinationIsComputed(parts.get(1))) {
				LispVal distributed = LispMacroExpander.distributeFormat(call);
				return (LispCons) (distributed != null ? distributed : formatThroughDestination(call, parts));
			}
		}
		return call;
	}

	/**
	 * {@link #formatThroughDestination(LispCons)} of a call's parts, its subforms already
	 * rewritten by the caller.
	 * @param call the call they replace
	 * @param parts the head, the destination, the control, undistributed, and the
	 * arguments
	 * @return the replacing form
	 */
	public static LispVal formatThroughDestination(LispCons call, List<LispVal> parts) {
		List<LispVal> render = new ArrayList<>(parts);
		render.set(1, LispNil.INSTANCE);
		LispVal destination = list(new LispSymbol(LispNames.FORMAT_DESTINATION_INTERNAL), parts.get(1));
		if (parts.get(2) instanceof LispString && !LispMacroExpander.rendersWholeAtRunTime(call)) {
			LispMacroExpander.FormatOpening opening = LispMacroExpander.formatOpening(parts.get(2),
					parts.subList(3, parts.size()));
			render = new ArrayList<>(render.subList(0, 3));
			render.addAll(opening.args());
			boolean bound = !opening.bindings().isEmpty();
			LispVal written = SourceProvenance.inherit(call,
					list(new LispSymbol(LispNames.FORMAT_WRITE_INTERNAL),
							bound ? new LispSymbol(FORMAT_DESTINATION_VAR) : destination,
							SourceProvenance.inherit(call, list(render.toArray(LispVal[]::new))),
							opening.test() == null ? LispNil.INSTANCE : opening.test()));
			return bound
					? SourceProvenance.inherit(call,
							list(ReaderSymbols.LET, list(list(new LispSymbol(FORMAT_DESTINATION_VAR), destination)),
									list(ReaderSymbols.LET, list(opening.bindings().toArray(LispVal[]::new)), written)))
					: written;
		}
		// A computed control is held, evaluated after the destination, and rendered for
		// the destination, where a logical block, a ~T or a ~_ in it is laid out -- as a
		// literal control the static expansion declines is. The reader's own let*:
		// GrayStreamsLibrary calls this ahead of the compilers' resolver, in a form whose
		// package may shadow the name.
		LispSymbol held = new LispSymbol(FORMAT_DESTINATION_VAR);
		LispSymbol control = new LispSymbol(FORMAT_CONTROL_VAR);
		List<LispVal> arguments = new ArrayList<>();
		arguments.add(ReaderSymbols.LIST);
		arguments.addAll(parts.subList(3, parts.size()));
		LispVal rendered = am.ik.rontolisp.macro.FormatRenderer.callTo(control,
				parts.size() > 3 ? list(arguments.toArray(LispVal[]::new)) : LispNil.INSTANCE, held);
		return SourceProvenance.inherit(call,
				list(ReaderSymbols.LET_STAR, list(list(held, destination), list(control, parts.get(2))),
						list(new LispSymbol(LispNames.FORMAT_WRITE_INTERNAL), held,
								SourceProvenance.inherit(call, rendered),
								list(new LispSymbol(LispNames.FMT_STARTS_FRESH), control))));
	}

	private static final String FORMAT_DESTINATION_VAR = "__format_destination";

	private static final String FORMAT_CONTROL_VAR = "__format_held_control";

	/**
	 * A program with its checks.
	 *
	 * @param program the forms with their stream arguments checked
	 * @param rebound the standard stream variables given another value in a program that
	 * can hold a stream value
	 */
	public record Result(List<LispVal> program, Set<String> rebound) {

		/**
		 * Whether the checks resolve the designator ({@link #helperCall}): the program
		 * gives a variable nil designates another value.
		 * @return whether they do
		 */
		public boolean resolvesDesignators() {
			return DESIGNATED_STREAM_VARS.stream().anyMatch(this.rebound::contains);
		}
	}

	/**
	 * Adds the checks to a program.
	 * @param program the resolved top-level forms
	 * @return the forms with their stream arguments checked
	 */
	public static Result process(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		Set<String> rebound = new HashSet<>();
		if (LispMacroExpander.mayCreateStreamValues(program)) {
			for (LispVal form : census.formsHolding(0, STANDARD_STREAM_VARS.toArray(String[]::new))) {
				collectRebound(form, rebound);
			}
		}
		return new Result(process(program, census, rebound), Set.copyOf(rebound));
	}

	/**
	 * Adds the checks to forms whose census is taken.
	 * @param program the resolved top-level forms
	 * @param census their census
	 * @param rebound the standard stream variables whose value a stream-less call checks
	 * @return the forms with their stream arguments checked
	 */
	static List<LispVal> process(List<LispVal> program, SymbolCensus census, Set<String> rebound) {
		Set<String> defined = new HashSet<>();
		for (LispVal form : census.formsHolding(0, CHECKED_OPERATORS.keySet().toArray(String[]::new))) {
			collectDefined(form, defined);
		}
		Rewriter rewriter = new Rewriter(Set.copyOf(defined), formatTakesStrings(program), Set.copyOf(rebound),
				Set.of(), Set.of(), new Specials(program));
		return census.rewrite(program,
				form -> ImplementationNames.isInternalDefun(form) ? form : CallSiteWalk.walk(form, rewriter),
				REWRITTEN);
	}

	/** What a form the rewrite changes names: every other form is left as it is. */
	private static final String[] REWRITTEN = Stream
		.of(SITES.keySet(), STANDARD_STREAM_VARS, Set.of(LispNames.PRINT_UNREADABLE_OBJECT))
		.flatMap(Set::stream)
		.toArray(String[]::new);

	private static void collectDefined(LispVal form, Set<String> defined) {
		LispVal rest = form;
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && DEFINERS.contains(head.name())
				&& cons.cdr() instanceof LispCons args && args.car() instanceof LispSymbol name
				&& CHECKED_OPERATORS.containsKey(name.name())) {
			defined.add(name.name());
		}
		while (rest instanceof LispCons cons) {
			collectDefined(cons.car(), defined);
			rest = cons.cdr();
		}
	}

	// What nil stands for at a check that asks something of the stream, for a program
	// whose checks resolve it: the operator's variable, or t, the process's own stream,
	// where the program gives that variable no global. A format check that is no
	// destination's is never given nil and says what the other output operators do: the
	// shaker takes an argument every call spells alike.
	private static LispVal designated(String operator, Predicate<String> hasGlobal) {
		String variable = standardStreamOf(operator);
		return hasGlobal.test(variable) ? new LispSymbol(variable) : LispTrue.INSTANCE;
	}

	/**
	 * The call a compiled {@code %check-stream} form is: the program's helper for it over
	 * the value and the operator's token, and what that helper asks for besides -- in a
	 * program with no stream value whether nil passes, else what the operator needs of
	 * the stream, after the stream nil stands for where the checks resolve it.
	 * @param check the form
	 * @param token the backend's spelling of the operator
	 * @param streamValues whether a stream can be a value in the program
	 * @param resolves whether its checks resolve the designator
	 * ({@link Result#resolvesDesignators})
	 * @param hasGlobal whether the program gives a variable a global
	 * @return the call
	 */
	public static LispCons helperCall(LispCons check, LispVal token, boolean streamValues, boolean resolves,
			Predicate<String> hasGlobal) {
		List<LispVal> parts = check.toList();
		String operator = LispMacroExpander.checkListOperator(check);
		LispVal value = parts.get(1);
		LispVal designator = parts.get(3);
		if (!streamValues) {
			return call(LispNames.CHECK_STREAM_RUNTIME, value, token, designator);
		}
		if (resolves && LispNames.FORMAT.equals(operator) && !(designator instanceof LispNil)) {
			// A destination, whose nil asks for the string.
			return call(LispNames.CHECK_FORMAT_DESTINATION_RUNTIME, value);
		}
		LispVal needed = neededAbilities(operator);
		if (needed instanceof LispNil) {
			return call(LispNames.CHECK_ANY_STREAM_RUNTIME, value, token);
		}
		return resolves ? call(LispNames.CHECK_STREAM_RUNTIME, value, token, designated(operator, hasGlobal), needed)
				: call(LispNames.CHECK_STREAM_RUNTIME, value, token, needed);
	}

	private static LispCons call(String helper, LispVal... arguments) {
		return new LispCons(new LispSymbol(helper), list(arguments));
	}

	// The standard stream variables a form gives another value: a binding pair or a
	// lambda list starts with the variable, an assignment names it. A stream-less call
	// reads such a variable, and what it holds may have been closed since.
	private static void collectRebound(LispVal form, Set<String> rebound) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head) {
			if (STANDARD_STREAM_VARS.contains(head.name())) {
				rebound.add(head.name());
			}
			else if (LispNames.SETQ.equals(head.name()) || LispNames.SETF.equals(head.name())) {
				LispVal rest = cons.cdr();
				while (rest instanceof LispCons pair) {
					if (pair.car() instanceof LispSymbol place && STANDARD_STREAM_VARS.contains(place.name())) {
						rebound.add(place.name());
					}
					rest = pair.cdr() instanceof LispCons next ? next.cdr() : LispNil.INSTANCE;
				}
			}
		}
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			collectRebound(cons.car(), rebound);
			rest = cons.cdr();
		}
	}

	/**
	 * The variable a call with no stream argument reads.
	 * @param operator the operator
	 * @return the standard stream variable's name
	 */
	public static String standardStreamOf(String operator) {
		Integer needed = NEEDED_ABILITIES.get(operator);
		return LispNames.CLEAR_INPUT.equals(operator) || (needed != null && (needed & LispLayout.Abilities.INPUT) != 0)
				? LispNames.STANDARD_INPUT_VAR : LispNames.STANDARD_OUTPUT_VAR;
	}

	/**
	 * Whether a form this pass reads names {@code file-length}, or the helper a rewrite
	 * put for it, where a check can follow: any but a library's internal function, whose
	 * calls take what the library hands them, and a call of a certain file's stream
	 * ({@link #certainFile}).
	 * @param forms top-level forms, resolved or not
	 * @return whether one does
	 */
	public static boolean mayCheckFileLength(List<LispVal> forms) {
		for (LispVal form : forms) {
			if (!ImplementationNames.isInternalDefun(form) && mayCheckFileLength(form, Set.of())) {
				return true;
			}
		}
		return false;
	}

	private static boolean mayCheckFileLength(LispVal form, Set<String> files) {
		Set<String> inner = files;
		if (form instanceof LispCons call) {
			if (isLengthOfCertainFile(call, files)) {
				return false;
			}
			String file = certainFile(call);
			inner = file == null ? files : with(files, file);
		}
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (mayCheckFileLength(cons.car(), inner)) {
				return true;
			}
			rest = cons.cdr();
		}
		if (!(rest instanceof LispSymbol symbol)) {
			return false;
		}
		Site site = SITES.get(symbol.name());
		return LispNames.FILE_LENGTH.equals(site == null ? symbol.unqualifiedName() : site.operator());
	}

	// The variable of a with-open-file that holds a file's stream wherever its body runs:
	// the open answers no nil, and every occurrence in the body is an argument of a
	// stream
	// operator, so nothing binds or assigns the name there.
	private static @Nullable String certainFile(LispCons form) {
		if (!(form.car() instanceof LispSymbol head) || !LispNames.WITH_OPEN_FILE.equals(head.name())
				|| !(form.cdr() instanceof LispCons args) || !(args.car() instanceof LispCons spec)
				|| !spec.isProperList() || !(spec.car() instanceof LispSymbol variable)) {
			return null;
		}
		List<LispVal> parts = spec.toList();
		for (int i = 2; i < parts.size(); i += 2) {
			// An :if-exists or :if-does-not-exist that is no keyword may be nil.
			if (!(parts.get(i) instanceof LispSymbol key) || !key.name().startsWith(":") || i + 1 == parts.size()
					|| key.name().startsWith(":IF-")
							&& !(parts.get(i + 1) instanceof LispSymbol action && action.name().startsWith(":"))) {
				return null;
			}
		}
		String name = variable.name();
		return onlyAnOperand(spec.cdr(), name, false) && onlyAnOperand(args.cdr(), name, true) ? name : null;
	}

	// Whether every occurrence of the variable in the list and below is an argument of a
	// stream operator, or, not even that, there is none.
	private static boolean onlyAnOperand(LispVal form, String variable, boolean operands) {
		boolean operator = operands && form instanceof LispCons call && call.car() instanceof LispSymbol head
				&& SITES.containsKey(head.name());
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol symbol) {
				if (variable.equals(symbol.name()) && !(operator && rest != form)) {
					return false;
				}
			}
			else if (!onlyAnOperand(cons.car(), variable, operands)) {
				return false;
			}
			rest = cons.cdr();
		}
		return !(rest instanceof LispSymbol symbol && variable.equals(symbol.name()));
	}

	private static boolean isLengthOfCertainFile(LispCons call, Set<String> files) {
		return call.car() instanceof LispSymbol head && SITES.get(head.name()) instanceof Site site
				&& LispNames.FILE_LENGTH.equals(site.operator()) && call.cdr() instanceof LispCons args
				&& args.car() instanceof LispSymbol stream && files.contains(stream.name());
	}

	// The variable of a with-output-to-string that holds an open stream wherever its body
	// reads it: every occurrence is the stream of a write the body itself makes, so
	// nothing closes the stream or hands it on, nothing binds or assigns the name, and no
	// closure writes after the form has closed it.
	private static @Nullable String openString(LispCons form, Set<String> shadowed) {
		if (!(form.car() instanceof LispSymbol head) || !LispNames.WITH_OUTPUT_TO_STRING.equals(head.name())
				|| !(form.cdr() instanceof LispCons args) || !(args.car() instanceof LispCons spec)
				|| !(spec.car() instanceof LispSymbol variable) || STANDARD_STREAM_VARS.contains(variable.name())) {
			return null;
		}
		TextWrites writes = new TextWrites(variable.name(), shadowed);
		CallSiteWalk.arguments(args.cdr(), writes);
		return writes.count > 0 && occurrences(args, variable.name()) == writes.count + 1 ? variable.name() : null;
	}

	private static int occurrences(LispVal form, String variable) {
		int count = 0;
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			count += occurrences(cons.car(), variable);
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && variable.equals(symbol.name()) ? count + 1 : count;
	}

	// Counts the calls that write text to the variable's stream, outside every closure.
	private static final class TextWrites implements CallSiteWalk.Rewriter {

		private final String variable;

		private final Set<String> shadowed;

		private int count;

		TextWrites(String variable, Set<String> shadowed) {
			this.variable = variable;
			this.shadowed = shadowed;
		}

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (LispNames.FLET.equals(head.name()) || LispNames.LABELS.equals(head.name())
					|| LispNames.MACROLET.equals(head.name())) {
				return definesOperator(form) ? form : null;
			}
			if (DESTINATION_CHECKS.contains(head.name())) {
				this.count(form.toList(), 1);
				return null;
			}
			Site site = SITES.get(head.name());
			if (site != null && !this.shadowed.contains(head.name())) {
				Integer needed = NEEDED_ABILITIES.get(site.operator());
				if (needed != null && (needed & ~TEXT_OUT) == 0) {
					this.count(form.toList(), site.streamIndex());
				}
			}
			return null;
		}

		private void count(List<LispVal> call, int index) {
			if (index < call.size() && call.get(index) instanceof LispSymbol stream
					&& this.variable.equals(stream.name())) {
				this.count++;
			}
		}

		@Override
		public CallSiteWalk.Rewriter body(String definer) {
			return (form, head) -> form;
		}

	}

	private static boolean definesOperator(LispCons form) {
		LispVal rest = form.cdr() instanceof LispCons args ? args.car() : LispNil.INSTANCE;
		while (rest instanceof LispCons cons) {
			if (cons.car() instanceof LispCons def && def.car() instanceof LispSymbol local
					&& SITES.containsKey(local.name())) {
				return true;
			}
			rest = cons.cdr();
		}
		return false;
	}

	// The program's special variables, collected when one is first asked for.
	private static final class Specials {

		private final List<LispVal> program;

		private @Nullable Set<String> names;

		Specials(List<LispVal> program) {
			this.program = program;
		}

		boolean contains(String name) {
			Set<String> collected = this.names;
			if (collected == null) {
				collected = SpecialVarCollector.collect(this.program);
				this.names = collected;
			}
			return collected.contains(name);
		}

	}

	private static Set<String> with(Set<String> names, String name) {
		Set<String> more = new HashSet<>(names);
		more.add(name);
		return Set.copyOf(more);
	}

	/**
	 * The check of one value.
	 * @param value the stream argument's form
	 * @param operator the name the report gives
	 * @param designator whether nil passes
	 * @return the form
	 */
	private static LispVal checked(LispVal value, String operator, boolean designator) {
		if (LispNames.FILE_LENGTH.equals(operator)) {
			return list(new LispSymbol(LispNames.CHECK_FILE_STREAM_INTERNAL), value);
		}
		return list(new LispSymbol(LispNames.CHECK_STREAM_INTERNAL), value,
				list(new LispSymbol(LispNames.UNSPELLED_QUOTE), new LispSymbol(operator)),
				designator ? LispTrue.INSTANCE : LispNil.INSTANCE);
	}

	/**
	 * Whether the value at a stream position begins the keyword arguments of a call that
	 * leaves the stream out, {@code (write-string s :end 3)}, whose lowering reads them.
	 * To any other operator a keyword is no stream.
	 * @param value the value or its form
	 * @param operator the operator's name, or null
	 * @return whether it does
	 */
	public static boolean beginsKeywords(LispVal value, @Nullable String operator) {
		return (LispNames.WRITE_STRING.equals(operator) || LispNames.WRITE_LINE.equals(operator))
				&& value instanceof LispSymbol symbol && symbol.name().startsWith(":");
	}

	/**
	 * Whether the value at the stream position of an operator that takes a designator
	 * stands for its standard stream variable: nil or a keyword that begins the keyword
	 * arguments of a stream-less call, and of {@code format}, whose nil asks for the
	 * string, {@code t}.
	 * @param value the value or its form
	 * @param operator the operator's name
	 * @return whether it does
	 */
	public static boolean designatesStandardStream(LispVal value, String operator) {
		return LispNames.FORMAT.equals(operator) ? value instanceof LispTrue
				: value instanceof LispNil || beginsKeywords(value, operator);
	}

	// A form that cannot hold anything but what a check would pass: a call of the check
	// itself, t, a read of a standard stream variable, whose bindings are checked, a
	// keyword that is no stream's and, where nil designates a stream, nil.
	private static boolean needsNoCheck(LispVal value, boolean designator, @Nullable String operator) {
		if (value instanceof LispTrue || (designator && value instanceof LispNil)) {
			return true;
		}
		if (value instanceof LispSymbol symbol) {
			return beginsKeywords(symbol, operator) || STANDARD_STREAM_VARS.contains(symbol.name());
		}
		return value instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.CHECK_STREAM_INTERNAL.equals(head.name());
	}

	private static LispVal list(LispVal... elements) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			tail = new LispCons(elements[i], tail);
		}
		return tail;
	}

	private record Rewriter(Set<String> shadowed, boolean formatTakesStrings, Set<String> rebound, Set<String> files,
			Set<String> open, Specials specials) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			String name = head.name();
			if (LispNames.FLET.equals(name) || LispNames.LABELS.equals(name) || LispNames.MACROLET.equals(name)) {
				return this.withLocalDefinitions(form);
			}
			if (LispNames.LET.equals(name) || LispNames.LET_STAR.equals(name)) {
				return this.withCheckedBindings(form);
			}
			if (LispNames.SETQ.equals(name) || LispNames.SETF.equals(name)) {
				return this.withCheckedAssignments(form);
			}
			if (LispNames.PRINT_UNREADABLE_OBJECT.equals(name)) {
				return this.withCheckedObjectStream(form);
			}
			String file = certainFile(form);
			if (file != null && !this.files.contains(file)) {
				return CallSiteWalk.walk(form, new Rewriter(this.shadowed, this.formatTakesStrings, this.rebound,
						with(this.files, file), this.open, this.specials));
			}
			String string = openString(form, this.shadowed);
			if (string != null && !this.open.contains(string) && !this.specials.contains(string)) {
				return CallSiteWalk.walk(form, new Rewriter(this.shadowed, this.formatTakesStrings, this.rebound,
						this.files, with(this.open, string), this.specials));
			}
			if (DESTINATION_CHECKS.contains(name) && form.cdr() instanceof LispCons args && this.isOpen(args.car())) {
				return args.car();
			}
			Site site = SITES.get(name);
			if (site == null || this.shadowed.contains(name)) {
				return null;
			}
			List<LispVal> parts = form.toList();
			if (parts.size() <= site.streamIndex()) {
				return this.withCheckedStandardStream(form, site);
			}
			if (isLengthOfCertainFile(form, this.files)) {
				return null;
			}
			LispVal stream = parts.get(site.streamIndex());
			if (this.isOpen(stream)) {
				return null;
			}
			if (site.designator() && designatesStandardStream(stream, site.operator())) {
				return this.withCheckedStandardStream(form, site);
			}
			// file-length takes no terminal, which is what t is and most of the variables
			// hold.
			if (needsNoCheck(stream, site.designator(), site.operator())
					&& !LispNames.FILE_LENGTH.equals(site.operator()) && !this.isRebound(stream)) {
				return null;
			}
			if (this.formatTakesStrings && LispNames.FORMAT.equals(name)) {
				LispVal distributed = LispMacroExpander.distributeFormat(form);
				if (distributed != null) {
					return CallSiteWalk.walk(distributed, this);
				}
			}
			List<LispVal> out = new ArrayList<>(parts.size());
			out.add(head);
			for (int i = 1; i < parts.size(); i++) {
				LispVal walked = CallSiteWalk.walk(parts.get(i), this);
				out.add(walked);
			}
			if (this.formatTakesStrings && LispNames.FORMAT.equals(name) && out.size() >= 3) {
				return formatThroughDestination(form, out);
			}
			out.set(site.streamIndex(), checked(out.get(site.streamIndex()), site.operator(), site.designator()));
			return LispCons.rebuiltList(form, out);
		}

		// A structure's printer writes to the stream its print call checked.
		@Override
		public CallSiteWalk.Rewriter body(String definer) {
			return LispNames.DEFSTRUCT.equals(definer) ? (form, head) -> null : this;
		}

		private boolean isOpen(LispVal stream) {
			return stream instanceof LispSymbol variable && this.open.contains(variable.name());
		}

		private boolean isRebound(LispVal stream) {
			return stream instanceof LispSymbol read && this.rebound.contains(read.name());
		}

		// A call that reads a standard stream variable the program rebinds, with the
		// check of the stream nil stands for in the stream's position. format's t stays
		// the literal its lowering reads, the variable checked ahead of the call.
		private @Nullable LispVal withCheckedStandardStream(LispCons form, Site site) {
			int index = site.streamIndex();
			if (!this.rebound.contains(standardStreamOf(site.operator()))) {
				return null;
			}
			List<LispVal> out = new ArrayList<>();
			out.add(form.car());
			LispVal rest = form.cdr();
			while (rest instanceof LispCons cons) {
				out.add(CallSiteWalk.walk(cons.car(), this));
				rest = cons.cdr();
			}
			if (LispNames.FORMAT.equals(site.operator())) {
				return SourceProvenance.inherit(form,
						list(new LispSymbol(LispNames.PROGN),
								checked(new LispSymbol(LispNames.STANDARD_OUTPUT_VAR), LispNames.FORMAT, false),
								LispCons.rebuiltList(form, out)));
			}
			if (out.size() < index) {
				return null;
			}
			LispVal check = checked(LispNil.INSTANCE, site.operator(), true);
			if (index < out.size() && out.get(index) instanceof LispNil) {
				out.set(index, check);
			}
			else {
				out.add(index, check);
			}
			return LispCons.rebuiltList(form, out);
		}

		// (print-unreadable-object (object stream ...) body...): the stream is first
		// written with write-string, and the report says so, as the interpreter's does.
		private @Nullable LispVal withCheckedObjectStream(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() < 2 || !(parts.get(1) instanceof LispCons specCons) || !specCons.isProperList()) {
				return null;
			}
			List<LispVal> spec = specCons.toList();
			if (spec.size() < 2 || (needsNoCheck(spec.get(1), true, null) && !this.isRebound(spec.get(1))
					&& !(spec.get(1) instanceof LispNil && this.rebound.contains(LispNames.STANDARD_OUTPUT_VAR)))) {
				return null;
			}
			List<LispVal> checkedSpec = new ArrayList<>(spec);
			checkedSpec.set(1, checked(spec.get(1), LispNames.WRITE_STRING, true));
			List<LispVal> out = new ArrayList<>(parts);
			out.set(1, list(checkedSpec.toArray(LispVal[]::new)));
			return CallSiteWalk.walk(LispCons.rebuiltList(form, out), this);
		}

		// A local function named like an operator is that function within its form.
		private @Nullable LispVal withLocalDefinitions(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() < 2) {
				return null;
			}
			Set<String> names = new HashSet<>();
			LispVal rest = parts.get(1);
			while (rest instanceof LispCons cons) {
				if (cons.car() instanceof LispCons def && def.car() instanceof LispSymbol local
						&& SITES.containsKey(local.name()) && !this.shadowed.contains(local.name())) {
					names.add(local.name());
				}
				rest = cons.cdr();
			}
			if (names.isEmpty()) {
				return null;
			}
			names.addAll(this.shadowed);
			return CallSiteWalk.walk(form, new Rewriter(Set.copyOf(names), this.formatTakesStrings, this.rebound,
					this.files, this.open, this.specials));
		}

		private @Nullable LispVal withCheckedBindings(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() < 2 || !(parts.get(1) instanceof LispCons bindings) || !bindings.isProperList()) {
				return null;
			}
			boolean changed = false;
			List<LispVal> out = new ArrayList<>();
			for (LispVal binding : bindings.toList()) {
				if (binding instanceof LispCons pair && pair.isProperList() && pair.car() instanceof LispSymbol variable
						&& STANDARD_STREAM_VARS.contains(variable.name()) && pair.cdr() instanceof LispCons value
						&& !needsNoCheck(value.car(), false, null)) {
					out.add(list(variable, checked(value.car(), variable.name(), false)));
					changed = true;
				}
				else {
					out.add(binding);
				}
			}
			if (!changed) {
				return null;
			}
			List<LispVal> rebuilt = new ArrayList<>(parts);
			rebuilt.set(1, list(out.toArray(LispVal[]::new)));
			return CallSiteWalk.walk(LispCons.rebuiltList(form, rebuilt), this);
		}

		private @Nullable LispVal withCheckedAssignments(LispCons form) {
			List<LispVal> parts = form.toList();
			boolean changed = false;
			List<LispVal> out = new ArrayList<>(parts);
			for (int i = 1; i + 1 < parts.size(); i += 2) {
				if (parts.get(i) instanceof LispSymbol variable && STANDARD_STREAM_VARS.contains(variable.name())
						&& !needsNoCheck(parts.get(i + 1), false, null)) {
					out.set(i + 1, checked(parts.get(i + 1), variable.name(), false));
					changed = true;
				}
			}
			return changed ? CallSiteWalk.walk(LispCons.rebuiltList(form, out), this) : null;
		}

	}

}
