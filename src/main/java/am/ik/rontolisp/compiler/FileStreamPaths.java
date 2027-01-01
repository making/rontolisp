package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * Whether a program can hand a file stream to an operator as its path. A file stream is a
 * pathname designator: it names the file it was opened on. The compile paths pay for that
 * in every {@code open}, which records its namestring on the stream, and at every path,
 * which is asked whether it is a stream, so only a program that can do it holds either.
 *
 * <p>
 * It can where both halves are there: an operator takes a path that is computed
 * ({@link #takesComputedPath}), and a file stream goes somewhere else than to a stream
 * operator ({@link Streams}).
 *
 * <p>
 * The forms are the program's own, before the bundled libraries are spliced in front of
 * them. What a library does with a path or a stream the program hands it is read off the
 * call.
 */
public final class FileStreamPaths {

	/** uiop's operators that open the file an argument names. */
	private static final Set<String> UIOP_OPENERS = Set.of(LispNames.READ_FILE_STRING, "READ-FILE-LINES",
			"READ-FILE-LINE", "READ-FILE-FORMS", "READ-FILE-FORM", "SAFE-READ-FILE-LINE", "SAFE-READ-FILE-FORM",
			LispNames.WITH_INPUT_FILE, LispNames.CALL_WITH_INPUT_FILE, LispNames.WITH_OUTPUT_FILE,
			LispNames.CALL_WITH_OUTPUT_FILE, "CONCATENATE-FILES", "COPY-FILE", "SAFE-FILE-WRITE-DATE",
			"PARSE-WINDOWS-SHORTCUT", "VALIDATE-CONFIGURATION-FILE");

	/** uiop's functions that read or write the streams they are given. */
	private static final Set<String> UIOP_STREAM_OPERATORS = Set.of("SLURP-STREAM-STRING", "SLURP-STREAM-LINES",
			"SLURP-STREAM-LINE", "SLURP-STREAM-FORMS", "SLURP-STREAM-FORM", "COPY-STREAM-TO-STREAM", "PRINTLN",
			"WRITELN", "FORMAT!", "SAFE-FORMAT!", "FINISH-OUTPUTS", "FILE-STREAM-P", "FILE-OR-SYNONYM-STREAM-P");

	/**
	 * The packages of the other libraries whose readers open the file an argument names.
	 */
	private static final Set<String> READER_PACKAGES = Set.of(LispNames.GEOM_PKG, LispNames.SAFETENSORS_PKG,
			LispNames.GGUF_PKG);

	private FileStreamPaths() {
	}

	/**
	 * Whether a file stream can reach an operator of the program as its path.
	 * @param program the program's own top-level forms
	 * @return whether one can
	 */
	public static boolean mayTakeStream(List<LispVal> program) {
		return program.stream().anyMatch(form -> takesComputedPath(form, false)) && Streams.leave(program);
	}

	/**
	 * Whether a form calls an operator that opens a file with a path that is no literal,
	 * or takes one as a value (quoted, {@code #'open}, or in quoted data a form evaluated
	 * at run time can hand it).
	 */
	private static boolean takesComputedPath(LispVal form, boolean quoted) {
		// The cdr is walked by the loop, so a wide list costs no stack per element.
		while (true) {
			if (form instanceof LispSymbol symbol) {
				return quoted && opensPath(symbol);
			}
			if (form instanceof LispArray array) {
				for (LispVal element : array.data()) {
					if (takesComputedPath(element, true)) {
						return true;
					}
				}
				return false;
			}
			if (!(form instanceof LispCons cons)) {
				return false;
			}
			if (!quoted && cons.car() instanceof LispSymbol head) {
				if (opensPath(head) && cons.cdr() instanceof LispCons args && isComputedPath(head, args)) {
					return true;
				}
				if (LispNames.isQuote(head.name()) || LispNames.FUNCTION.equals(head.name())) {
					form = cons.cdr();
					quoted = true;
					continue;
				}
			}
			if (takesComputedPath(cons.car(), quoted)) {
				return true;
			}
			form = cons.cdr();
		}
	}

	private static boolean opensPath(LispSymbol operator) {
		return switch (operator.unqualifiedName()) {
			case LispNames.OPEN, LispNames.WITH_OPEN_FILE, LispNames.LOAD, LispNames.FILE_WRITE_DATE -> true;
			default -> UIOP_OPENERS.contains(uiopName(operator)) || isLibraryReader(operator);
		};
	}

	private static boolean isLibraryReader(LispSymbol operator) {
		PackageRegistry.QualifiedName name = operator.qualifiedName();
		return name != null && READER_PACKAGES.contains(name.pkg())
				&& (name.member().startsWith("READ") || "HEADER".equals(name.member()));
	}

	// The name of an operator of uiop, else the empty string.
	private static String uiopName(LispSymbol operator) {
		PackageRegistry.QualifiedName name = operator.qualifiedName();
		return name != null && UiopExports.denotes(name.pkg(), name.member(), name.member()) ? name.member() : "";
	}

	private static boolean isComputedPath(LispSymbol operator, LispCons args) {
		return switch (operator.unqualifiedName()) {
			case LispNames.WITH_OPEN_FILE, LispNames.WITH_INPUT_FILE, LispNames.WITH_OUTPUT_FILE ->
				args.car() instanceof LispCons spec && spec.cdr() instanceof LispCons path && isComputed(path.car());
			// (operator from to)
			case "CONCATENATE-FILES", "COPY-FILE" ->
				isComputed(args.car()) || args.cdr() instanceof LispCons to && isComputed(to.car());
			default -> isComputed(args.car());
		};
	}

	private static boolean isComputed(LispVal path) {
		return path instanceof LispSymbol || path instanceof LispCons cons
				&& !(cons.car() instanceof LispSymbol head && LispNames.isQuote(head.name()));
	}

	/**
	 * Follows the program's file streams by the names of the variables that hold them: a
	 * {@code with-open-file} gives its variable one, an {@code open} the variable its
	 * value is bound or assigned to, such a variable another it is bound or assigned to,
	 * and the parameter of a function of the program called with it. What a stream
	 * operator does with its stream leads nowhere. Anything else does: a path, a
	 * library's function, a structure's slot, a value returned. Names stand for every
	 * variable spelled so, and the answer is yes wherever this cannot tell. A hook of the
	 * printer, which is called with the stream it prints to, is taken to write to it.
	 */
	private static final class Streams implements CallSiteWalk.Rewriter {

		// Their code is made at run time, or reaches a variable or a function by a name
		// made there.
		private static final Set<String> OPAQUE = Set.of(LispNames.EVAL, LispNames.LOAD, LispNames.COMPILE,
				LispNames.SYMBOL_VALUE, LispNames.SET, LispNames.PROGV, LispNames.SYMBOL_FUNCTION,
				LispNames.FDEFINITION, LispNames.STREAM_ERROR_STREAM);

		private final Map<String, List<LispVal>> lambdaLists = new HashMap<>();

		private final Set<String> holders = new HashSet<>();

		/** The forms whose value nothing takes, by identity. */
		private final Set<LispVal> statements = Collections.newSetFromMap(new IdentityHashMap<>());

		private boolean leaves;

		static boolean leave(List<LispVal> program) {
			Streams streams = new Streams();
			for (LispVal form : program) {
				CallSiteWalk.anyCall(form, streams::collectFunctions);
				streams.statements.add(form);
			}
			int followed;
			do {
				followed = streams.holders.size();
				for (LispVal form : program) {
					CallSiteWalk.walk(form, streams);
					if (streams.leaves) {
						return true;
					}
				}
			}
			while (streams.holders.size() > followed);
			return false;
		}

		// Visits a definition of a function; no call satisfies it.
		private boolean collectFunctions(LispCons form, LispSymbol head) {
			if (!(form.cdr() instanceof LispCons rest)) {
				return false;
			}
			switch (head.unqualifiedName()) {
				case LispNames.DEFUN -> collectFunction(rest);
				case LispNames.DEFMETHOD -> {
					// The lambda list follows the qualifiers.
					LispVal tail = rest.cdr();
					while (tail instanceof LispCons cell && cell.car() instanceof LispSymbol) {
						tail = cell.cdr();
					}
					if (tail instanceof LispCons) {
						collectFunction(new LispCons(rest.car(), tail));
					}
				}
				case LispNames.FLET, LispNames.LABELS -> {
					for (LispVal tail = rest.car(); tail instanceof LispCons cell; tail = cell.cdr()) {
						if (cell.car() instanceof LispCons definition) {
							collectFunction(definition);
						}
					}
				}
				default -> {
				}
			}
			return false;
		}

		// (name lambda-list ...)
		private void collectFunction(LispCons definition) {
			if (definition.car() instanceof LispSymbol name && definition.cdr() instanceof LispCons rest) {
				this.lambdaLists.computeIfAbsent(name.unqualifiedName(), key -> new ArrayList<>()).add(rest.car());
			}
		}

		// The variable of the argument at that index, where the lambda list names one by
		// its position.
		private static @Nullable String parameter(LispVal lambdaList, int index) {
			int left = index;
			for (LispVal tail = lambdaList; tail instanceof LispCons cell; tail = cell.cdr()) {
				LispVal parameter = cell.car();
				if (parameter instanceof LispSymbol keyword && keyword.isLambdaListKeyword()) {
					if (!LispNames.LAMBDA_OPTIONAL.equals(keyword.name())) {
						return null;
					}
				}
				else if (left-- == 0) {
					return (parameter instanceof LispCons entry ? entry.car() : parameter) instanceof LispSymbol name
							? name.unqualifiedName() : null;
				}
			}
			return null;
		}

		@Override
		public void variable(LispSymbol symbol) {
			this.leaves |= holds(symbol);
		}

		private boolean holds(LispSymbol symbol) {
			return !symbol.isKeyword() && this.holders.contains(symbol.unqualifiedName());
		}

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (this.leaves) {
				return form;
			}
			List<LispVal> parts = form.toList();
			List<LispVal> definitions = this.lambdaLists.get(head.unqualifiedName());
			if (definitions != null) {
				for (int i = 1; i < parts.size(); i++) {
					passed(parts.get(i), i - 1, definitions);
				}
				return form;
			}
			String operator = StreamOperandChecks.standardName(head);
			if (operator == null) {
				return uiopCall(form, uiopName(head), parts) ? form : null;
			}
			int stream = StreamOperandChecks.streamOperand(operator);
			if (stream > 0) {
				operands(parts, 1, i -> i == stream);
				return form;
			}
			if (OPAQUE.contains(operator)) {
				this.leaves = true;
				return form;
			}
			return standardCall(form, operator, parts) ? form : null;
		}

		// Whether the parts of the form have been walked; else the walk takes it apart.
		private boolean uiopCall(LispCons form, String operator, List<LispVal> parts) {
			if (UIOP_STREAM_OPERATORS.contains(operator)) {
				operands(parts, 1, i -> true);
				return true;
			}
			if (operator.startsWith("WITH-")) {
				for (String variable : CallSiteWalk.boundVariables(form)) {
					this.holders.add(new LispSymbol(variable).unqualifiedName());
				}
			}
			// The function it is given is called with a stream.
			this.leaves |= operator.startsWith("CALL-WITH-");
			return false;
		}

		// Likewise.
		private boolean standardCall(LispCons form, String operator, List<LispVal> parts) {
			boolean statement = this.statements.contains(form);
			body(operator, parts, statement);
			switch (operator) {
				case LispNames.OPEN -> this.leaves = true;
				case LispNames.QUOTE, LispNames.UNSPELLED_QUOTE ->
					this.leaves |= LispTrees.anyDatumNode(form.cdr(), datum -> datum instanceof LispSymbol symbol
							&& (holds(symbol) || LispNames.OPEN.equals(symbol.unqualifiedName())));
				case LispNames.FUNCTION -> {
					if (parts.get(1) instanceof LispSymbol name) {
						this.leaves |= LispNames.OPEN.equals(name.unqualifiedName());
						return true;
					}
					return false;
				}
				case LispNames.LET, LispNames.LET_STAR -> {
					for (LispVal tail = parts.get(1); tail instanceof LispCons cell; tail = cell.cdr()) {
						if (cell.car() instanceof LispCons binding && binding.cdr() instanceof LispCons init) {
							given(binding.car(), init.car());
						}
					}
					operands(parts, 2, i -> false);
				}
				case LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM -> {
					if (!(parts.get(1) instanceof LispCons spec && spec.cdr() instanceof LispCons opened)) {
						return false;
					}
					if (LispNames.WITH_OPEN_STREAM.equals(operator)) {
						given(spec.car(), opened.car());
					}
					else {
						if (spec.car() instanceof LispSymbol variable) {
							this.holders.add(variable.unqualifiedName());
						}
						CallSiteWalk.arguments(opened, this);
					}
					operands(parts, 2, i -> false);
				}
				case LispNames.DEFVAR, LispNames.DEFPARAMETER -> {
					if (parts.size() > 2) {
						given(parts.get(1), parts.get(2));
					}
				}
				case LispNames.SETQ, LispNames.SETF -> {
					for (int i = 1; i + 1 < parts.size(); i += 2) {
						LispVal place = parts.get(i);
						// The value of the last is the form's own.
						this.leaves |= !statement && isStream(parts.get(i + 1));
						if (place instanceof LispCons call) {
							CallSiteWalk.arguments(call.cdr(), this);
						}
						given(place, parts.get(i + 1));
					}
				}
				case LispNames.IF, LispNames.WHEN, LispNames.UNLESS -> operands(parts, 1, i -> i == 1);
				case LispNames.NULL, LispNames.NOT, LispNames.EQ, LispNames.EQL -> operands(parts, 1, i -> true);
				case LispNames.WRITE -> operands(parts, 1, i -> i > 2 && parts.get(i - 1) instanceof LispSymbol key
						&& LispNames.STREAM_KEYWORD.equals(key.name()));
				case LispNames.PRINT_UNREADABLE_OBJECT -> {
					if (parts.get(1) instanceof LispCons spec && spec.isProperList()) {
						operands(spec.toList(), 0, i -> i == 1);
					}
					operands(parts, 2, i -> false);
				}
				case LispNames.LOOP -> {
					for (int i = 1; i < parts.size(); i++) {
						// A variable may be spelled like a word of the loop: (for x in
						// in).
						if (!LispMacroExpander.isLoopKeyword(parts.get(i))
								|| LispMacroExpander.isLoopKeyword(parts.get(i - 1))) {
							CallSiteWalk.walk(parts.get(i), this);
						}
					}
				}
				default -> {
					return false;
				}
			}
			return true;
		}

		// Notes the forms of a body whose value nothing takes: all but the last, and that
		// one too where nothing takes the form's own.
		private void body(String operator, List<LispVal> parts, boolean statement) {
			int from = switch (operator) {
				case LispNames.PROGN, LispNames.LOCALLY -> 1;
				case LispNames.LET, LispNames.LET_STAR, LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM,
						LispNames.WHEN, LispNames.UNLESS, LispNames.BLOCK, LispNames.LAMBDA, LispNames.UNWIND_PROTECT ->
					2;
				case LispNames.DEFUN -> 3;
				default -> parts.size();
			};
			for (int i = from; i < parts.size(); i++) {
				if (statement || i < parts.size() - 1) {
					this.statements.add(parts.get(i));
				}
			}
		}

		// Walks the parts from that index on; a stream among those the test names goes to
		// an operator that takes one.
		private void operands(List<LispVal> parts, int from, IntPredicate asStream) {
			for (int i = from; i < parts.size(); i++) {
				if (asStream.test(i) && isStream(parts.get(i))) {
					opened(parts.get(i));
				}
				else {
					CallSiteWalk.walk(parts.get(i), this);
				}
			}
		}

		// The value of the form goes to the variable, or to a place that is none.
		private void given(LispVal variable, LispVal form) {
			if (variable instanceof LispSymbol symbol && isStream(form)) {
				this.holders.add(symbol.unqualifiedName());
				opened(form);
			}
			else {
				CallSiteWalk.walk(form, this);
			}
		}

		// The value of the form is the argument at that index of a function of the
		// program.
		private void passed(LispVal form, int index, List<LispVal> lambdaLists) {
			if (!isStream(form)) {
				CallSiteWalk.walk(form, this);
				return;
			}
			for (LispVal lambdaList : lambdaLists) {
				String parameter = parameter(lambdaList, index);
				if (parameter == null) {
					this.leaves = true;
				}
				else {
					this.holders.add(parameter);
				}
			}
			opened(form);
		}

		private boolean isStream(LispVal form) {
			return form instanceof LispSymbol symbol ? holds(symbol)
					: form instanceof LispCons open && open.car() instanceof LispSymbol head && open.isProperList()
							&& LispNames.OPEN.equals(StreamOperandChecks.standardName(head))
							&& !this.lambdaLists.containsKey(LispNames.OPEN);
		}

		// Walks the arguments of the open a stream comes from, where it comes from one.
		private void opened(LispVal stream) {
			if (stream instanceof LispCons open) {
				CallSiteWalk.arguments(open.cdr(), this);
			}
		}

	}

}
