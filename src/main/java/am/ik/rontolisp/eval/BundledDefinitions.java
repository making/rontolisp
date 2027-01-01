package am.ik.rontolisp.eval;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.clojure.ClojureLowering;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.reader.Features;
import org.jspecify.annotations.Nullable;

/**
 * The definitions of the bundled Lisp libraries, told apart from the program's own by
 * NAME: what {@link LibraryDefunPruner} may drop when nothing reaches it, wherever the
 * splice put it and whether or not a {@code %begin-system} bracket stands around it.
 *
 * <p>
 * Each library is read once, when a name that can be its own is first asked about
 * ({@code mayDefine}): the read of the Scheme and Clojure run times was 0.33 s of a 0.9 s
 * compile ({@code .kb/library-defun-pruning.md}).
 */
final class BundledDefinitions {

	/** The libraries behind a gate their every definition's name passes. */
	private static final List<BundledDefinitions> GATED = List.of(
			new BundledDefinitions("asdf.lisp", AsdfRuntimeLibrary::mayDefine, AsdfRuntimeLibrary::prunableForms),
			new BundledDefinitions("uiop-*.lisp", UiopLibrary::mayDefine, UiopLibrary::forms),
			new BundledDefinitions("scheme.lisp", SchemeLibrary::mayDefine, SchemeLibrary::everyVariantForms),
			new BundledDefinitions("clojure.lisp", ClojureLibrary::mayDefine, ClojureLibrary::forms),
			new BundledDefinitions("starlark.lisp", StarlarkLibrary::mayDefine, StarlarkLibrary::forms),
			new BundledDefinitions("java.lisp", JavaLibrary::mayDefine, JavaLibrary::everyVariantForms),
			new BundledDefinitions("regex.lisp", RegexLibrary::mayDefine, RegexLibrary::forms),
			new BundledDefinitions("uri.lisp", UriLibrary::mayDefine, UriLibrary::forms),
			new BundledDefinitions("unicode-normalization.lisp", UnicodeNormalizationLibrary::mayDefine,
					UnicodeNormalizationLibrary::forms));

	/**
	 * The prefixes of the internal names a library alone defines: Gray streams, the
	 * pushback of {@code unread-char}, the HTTP server with its transports, the pretty
	 * printer, and what is generated beside {@code asdf.lisp} per program.
	 */
	private static final List<String> INTERNAL_PREFIXES = List.of("RONTOLISP::%GRAY-", "RONTOLISP::%UNREAD-",
			"RONTOLISP::*UNREAD-", "RONTOLISP::%HTTP-", "%PP-", "%ASDF-");

	/**
	 * The libraries whose classes, generics and methods are candidates as their functions
	 * are, by the prefix of the internal functions that say one is in the program.
	 */
	private static final Map<String, Supplier<List<LispVal>>> PROTOCOLS = Map.of("RONTOLISP::%GRAY-",
			GrayStreamsLibrary::forms, "%ASDF-", AsdfRuntimeLibrary::prunableForms, "RONTOLISP::%HTTP-",
			HttpServerLibrary::forms);

	private static final Map<String, Set<String>> PROTOCOL_HEADS = new ConcurrentHashMap<>();

	@Nullable private static volatile Set<String> ungated;

	private final String source;

	private final Predicate<String> mayDefine;

	private final Supplier<List<LispVal>> forms;

	@Nullable private volatile Set<String> names;

	@Nullable private volatile Set<String> structs;

	@Nullable private volatile Set<String> types;

	private BundledDefinitions(String source, Predicate<String> mayDefine, Supplier<List<LispVal>> forms) {
		this.source = source;
		this.mayDefine = mayDefine;
		this.forms = forms;
	}

	/**
	 * Whether the name is a bundled library's function, variable or condition. The
	 * Clojure core macros' shipped expanders are keyed by their namespace's prefix: a
	 * program loads them for a macro-time expansion as well as a run-time one.
	 * @param name a definition's canonical name
	 * @return whether a bundled library defines it
	 */
	static boolean defines(String name) {
		if (ungated().contains(name) || EvalMacroRows.defines(name) || ClojureLowering.isCoreMacroDefinition(name)
				|| INTERNAL_PREFIXES.stream().anyMatch(name::startsWith)) {
			return true;
		}
		for (BundledDefinitions library : GATED) {
			if (library.mayDefine.test(name) && library.names().contains(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the name is a structure a library of the Scheme, Starlark or Java front end
	 * defines (a promise, a list, a thread's carrier). By name, since their helpers live
	 * in {@code rontolisp::}: a record every program of the language would otherwise
	 * carry whole costs 1.2 KB of class and 0.6 KB of wasm where nothing builds one.
	 * @param name the structure's canonical name
	 * @return whether one of them defines it
	 */
	static boolean definesStruct(String name) {
		for (BundledDefinitions library : GATED) {
			if (library.mayDefine.test(name) && library.structs().contains(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the name is a type one of the libraries behind a gate defines with a
	 * {@code deftype} ({@code uiop:fatal-condition}).
	 * @param name the type's canonical name
	 * @return whether one of them defines it
	 */
	static boolean definesType(String name) {
		for (BundledDefinitions library : GATED) {
			if (library.mayDefine.test(name) && library.types().contains(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The classes, generics and methods of the {@link #PROTOCOLS} the program carries,
	 * each by its {@link #head}.
	 * @param program the top-level forms, package-resolved
	 * @return their heads
	 */
	static Set<String> protocolHeads(List<LispVal> program) {
		Set<String> heads = new HashSet<>();
		PROTOCOLS.forEach((prefix, forms) -> {
			if (program.stream()
				.map(BundledDefinitions::definitionName)
				.anyMatch(name -> name != null && name.startsWith(prefix))) {
				heads.addAll(PROTOCOL_HEADS.computeIfAbsent(prefix, ignored -> heads(forms.get())));
			}
		});
		return heads;
	}

	private static Set<String> heads(List<LispVal> forms) {
		Set<String> heads = new HashSet<>();
		for (LispVal form : forms) {
			String head = head(form);
			if (head != null) {
				heads.add(head);
			}
		}
		return Set.copyOf(heads);
	}

	/**
	 * What identifies a class, a generic or a method: the operator and the name, and a
	 * method's qualifiers and specializers, so that a program's own method on a library's
	 * generic is not the library's.
	 * @param form a top-level form
	 * @return its head, or {@code null} for any other form
	 */
	static @Nullable String head(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
				|| !(cons.cdr() instanceof LispCons rest)) {
			return null;
		}
		switch (op.name()) {
			case LispNames.DEFCLASS, LispNames.DEFGENERIC -> {
				return op.name() + " " + rest.car().print();
			}
			case LispNames.DEFMETHOD -> {
				StringBuilder head = new StringBuilder(op.name()).append(' ').append(rest.car().print());
				LispVal cell = rest.cdr();
				for (; cell instanceof LispCons part && part.car() instanceof LispSymbol qualifier; cell = part.cdr()) {
					head.append(' ').append(qualifier.name());
				}
				LispVal parameters = cell instanceof LispCons part ? part.car() : cell;
				for (; parameters instanceof LispCons parameter; parameters = parameter.cdr()) {
					if (parameter.car() instanceof LispSymbol name && name.isLambdaListKeyword()) {
						break;
					}
					head.append(" (")
						.append(parameter.car() instanceof LispCons typed && typed.cdr() instanceof LispCons specializer
								? specializer.car().print() : "")
						.append(')');
				}
				return head.toString();
			}
			default -> {
				return null;
			}
		}
	}

	private Set<String> names() {
		Set<String> cached = this.names;
		if (cached == null) {
			Set<String> read = new HashSet<>();
			collectNames(this.forms.get(), read);
			cached = checked(read);
			this.names = cached;
		}
		return cached;
	}

	private Set<String> structs() {
		Set<String> cached = this.structs;
		if (cached == null) {
			Set<String> read = new HashSet<>();
			for (LispVal form : this.forms.get()) {
				LispMacroExpander.StructDefinedNames summary = LispMacroExpander.defstructDefinedNames(form);
				if (summary != null) {
					read.add(summary.structName());
				}
			}
			cached = checked(read);
			this.structs = cached;
		}
		return cached;
	}

	private Set<String> types() {
		Set<String> cached = this.types;
		if (cached == null) {
			Set<String> read = new HashSet<>();
			for (LispVal form : this.forms.get()) {
				List<String> names = LispMacroExpander.deftypeDefinedNames(form);
				if (names != null) {
					read.addAll(names);
				}
			}
			cached = checked(read);
			this.types = cached;
		}
		return cached;
	}

	/** A name the gate refuses would never be asked for, so it could not be pruned. */
	private Set<String> checked(Set<String> read) {
		for (String name : read) {
			if (!this.mayDefine.test(name)) {
				throw new IllegalStateException(this.source + " defines " + name + ", which its name gate refuses");
			}
		}
		return Set.copyOf(read);
	}

	/**
	 * The definition names of the libraries no gate stands before. geom's four
	 * {@code defclass} forms are not among them and stay roots, which is what a program
	 * using {@code geom:box} alone carries beyond its own reachable functions: the type
	 * model, not {@code geom:revolution}'s tessellator.
	 */
	private static Set<String> ungated() {
		Set<String> cached = ungated;
		if (cached == null) {
			synchronized (BundledDefinitions.class) {
				cached = ungated;
				if (cached == null) {
					Set<String> read = new HashSet<>();
					collectNames(LinalgLibrary.forms(), read);
					collectNames(GeomLibrary.forms(), read);
					collectNames(CheckpointLibrary.forms(), read);
					collectNames(SafetensorsLibrary.forms(), read);
					collectNames(MetalLibrary.forms(), read);
					collectNames(SceneLibrary.forms(), read);
					collectNames(TorchLibrary.forms(), read);
					collectNames(TokenizersLibrary.forms(), read);
					collectNames(GgufLibrary.forms(), read);
					collectNames(VecLibrary.forms(), read);
					collectNames(JsonLibrary.forms(), read);
					collectNames(JsonLibrary.wrapperForms(), read);
					collectNames(UrlLibrary.forms(), read);
					collectNames(UsocketLibrary.forms(), read);
					collectNames(UsocketLibrary.nameForms(), read);
					collectNames(UsocketLibrary.waitForms(), read);
					collectNames(UsocketLibrary.serverForms(Features.INTERPRETER, false), read);
					collectNames(InflateLibrary.forms(), read);
					collectNames(LocalTimeLibrary.forms(), read);
					collectNames(LocalTimeLibrary.utcForms(), read);
					collectNames(ClojureLowering.programMacroRuntimeForms(), read);
					for (String name : LispPreludeLibrary.names()) {
						collectNames(LispPreludeLibrary.formsFor(name), read);
					}
					cached = Set.copyOf(read);
					ungated = cached;
				}
			}
		}
		return cached;
	}

	private static void collectNames(List<LispVal> forms, Set<String> out) {
		for (LispVal form : forms) {
			String name = definitionName(form);
			if (name != null) {
				out.add(name);
			}
			List<String> condition = conditionDefinedNames(form);
			if (condition != null) {
				out.add(condition.get(0));
			}
		}
	}

	static @Nullable List<String> conditionDefinedNames(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
				|| !LispNames.DEFINE_CONDITION.equals(op.memberName())) {
			return null;
		}
		List<String> names = LispMacroExpander.classDefinedNames(form);
		return names == null || names.isEmpty() ? null : names;
	}

	/**
	 * Returns the defined name of a top-level {@code defun}/{@code defparameter}/
	 * {@code defvar}/{@code defconstant} form, or {@code null} for anything else. A
	 * {@code (defun (setf N) ...)} writer is keyed under N, the same name every
	 * {@code (setf (N ...))} place and {@code #'(setf N)} reference contains textually.
	 *
	 * <p>
	 * The CLOS definition kinds -- {@code defclass}/{@code defgeneric}/
	 * {@code defmethod}/{@code define-condition}/{@code defstruct} -- and {@code deftype}
	 * are not keyed here: the pruner reads them with name sets and gates of their own (a
	 * defmethod is reachable through its generic and its specializers, not through one
	 * name). {@code defmacro}, {@code define-compiler-macro},
	 * {@code define-modify-macro}, {@code defsetf} and {@code define-setf-expander} never
	 * reach a pass over definitions: {@code UserMacroExpander} registers and drops them.
	 */
	@Nullable static String definitionName(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
				|| !(cons.cdr() instanceof LispCons rest)) {
			return null;
		}
		String operator = op.name();
		// A resumable function of the Java run time (java.lisp's wasm variant: the
		// functions a thread is suspended in) is a function as its defuns are; the
		// async-defuns of every other library stay roots.
		if (LispNames.ASYNC_DEFUN_QUALIFIED.equals(operator)) {
			return rest.car() instanceof LispSymbol name && JavaLibrary.mayDefine(name.name()) ? name.name() : null;
		}
		// defconstant rides with defparameter/defvar: the backends compile all three
		// through the same case (a global variable definition), and so do
		// GlobalVarCollector and SpecialVarCollector.
		if (!LispNames.DEFUN.equals(operator) && !LispNames.DEFPARAMETER.equals(operator)
				&& !LispNames.DEFVAR.equals(operator) && !LispNames.DEFCONSTANT.equals(operator)) {
			return null;
		}
		return switch (rest.car()) {
			case LispSymbol name -> name.name();
			// (defun (setf N) ...) -> keyed under N (kept iff N is referenced).
			case LispCons designator when LispNames.DEFUN.equals(operator)
					&& designator.car() instanceof LispSymbol setf && LispNames.SETF.equals(setf.name())
					&& designator.cdr() instanceof LispCons placeCell && placeCell.car() instanceof LispSymbol place ->
				place.name();
			default -> null;
		};
	}

}
