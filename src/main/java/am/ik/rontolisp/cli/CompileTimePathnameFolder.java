package am.ik.rontolisp.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.OpenModes;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.eval.AsdfSystems;
import am.ik.rontolisp.eval.PathnameOps;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time constant folding for the four ASDF/UIOP pathname primitives that a real
 * Quicklisp library evaluates at load time to build a namestring pointing at a bundled
 * data file (the seed case is uax-15's
 * {@code (asdf:system-source-directory (asdf:find-system 'uax-15 nil))} composed with a
 * {@code (make-pathname ...)} and merged via {@code uiop:merge-pathnames*}). The
 * interpreter has runtime companions for those calls in {@link PathnameOps} and
 * {@code LispEvaluator}; this pass gives the compile paths (JVM + both WASM backends) the
 * same reach, by reducing every call-shape whose arguments are ultimately literal strings
 * / symbols back to a literal namestring at inline time, before the compilers reject it
 * as an unknown call.
 *
 * <p>
 * The primitives handled are: {@link LispNames#MAKE_PATHNAME},
 * {@code uiop:merge-pathnames*} and {@link LispNames#ASDF_SYSTEM_SOURCE_DIRECTORY} /
 * {@code asdf:system-relative-pathname}. {@code asdf:find-system} itself no longer folds
 * (at run time it answers a memoized system metaobject, {@code AsdfRuntimeLibrary}), but
 * a nested literal {@code (asdf:find-system 'lib nil)} in a fold's system-designator
 * position still reduces, so the uax-15 shape keeps folding. The pass also detects
 * {@code (defparameter *NAME* <folded string>)} at top level: the recorded literal feeds
 * later folds that reference the same {@code *NAME*} inside another primitive's argument
 * -- the {@code *data-directory*} + {@code "file.txt"} idiom.
 *
 * <p>
 * On top of the pathname fold, the pass rewrites
 * {@code (with-open-file (VAR <literal utf-8 path> [:external-format :UTF-8]) BODY...)}
 * as {@code (with-input-from-string (VAR <inlined file contents>) BODY...)} when the
 * literal path names a file that exists at compile time. This is what lets the WASM
 * backends load a system whose {@code with-open-file} reads a bundled data file: the
 * wasmtime sandbox has no host filesystem, so the contents are baked into the module
 * instead. The JVM benefits too (the compiled binary stops depending on the same absolute
 * path being present at run time). Large contents are chunked below the 65535 UTF-8 byte
 * per-string ceiling ({@code CONSTANT_Utf8}) and reassembled at runtime via
 * {@code (concatenate 'string CHUNK1 CHUNK2 ...)}, so a multi-megabyte data file
 * (uax-15's 1.9 MB {@code UnicodeData.txt}) fits under the JVM class-format cap.
 *
 * <p>
 * Scope: only pattern-recognized call shapes are rewritten. Any bare symbol reference
 * substituted for a folded {@code *NAME*} happens INSIDE a foldable primitive's argument
 * or a {@code defparameter}/{@code defvar} init position, never as a general AST rewrite;
 * a {@code (let ((*NAME* ...)) ...)} rebinding is therefore left intact -- its
 * inner-scope value is never substituted. A {@code (quote DATUM)} form is passed through
 * untouched so quoted data structures are never rewritten.
 *
 * <p>
 * A recorded value is a constant only while NOTHING assigns the variable, and this pass
 * runs before anything executes, so it cannot ORDER a write against a use -- hence two
 * conservative rules. {@link #collectMutableNames}, a pre-pass over the whole program,
 * collects every name any form assigns ({@code setq} and friends, INCLUDING inside a
 * {@code defun} body, because a top-level call may run between the recording
 * {@code defparameter} and a later fold site); such a name is never recorded, so it is
 * never substituted -- the top-level {@code (setq *s* ...)} between a
 * {@code (defvar *s* "...")} and a {@code (defvar *v* *s*)} would otherwise bake the
 * replaced value into {@code *V*}. And recording is confined to a top-level position
 * (through {@code progn}/{@code eval-when}): a {@code defparameter} inside a function
 * body binds only when the body runs. A {@code defvar} never overwrites a recorded value,
 * mirroring the runtime rule that it binds only an UNBOUND variable.
 */
final class CompileTimePathnameFolder {

	private CompileTimePathnameFolder() {
	}

	/**
	 * Folds every recognized pathname / file-bundling shape in {@code program}, using
	 * {@code systems} as the compile-time system registry (populated by
	 * {@link LoadInliner} from {@code asdf:defsystem}/{@code .asd} parses). Top-level
	 * {@code defparameter}/{@code defvar} of a folded literal string is recorded so later
	 * forms can substitute the reference.
	 * @param program the (already-inlined) program forms
	 * @param systems the compile-time system registry
	 * @return a copy of {@code program} with folded forms
	 */
	public static List<LispVal> fold(List<LispVal> program, Map<String, AsdfSystems.LispSystem> systems) {
		Map<String, LispVal> parameters = new HashMap<>();
		java.util.Set<String> writtenPaths = new java.util.HashSet<>();
		java.util.Set<String> mutableNames = new java.util.HashSet<>();
		for (LispVal form : program) {
			collectWrittenPaths(form, writtenPaths);
			collectMutableNames(form, mutableNames);
		}
		List<LispVal> out = new ArrayList<>(program.size());
		for (LispVal form : program) {
			out.add(foldForm(form, systems, parameters, writtenPaths, mutableNames, true));
		}
		return out;
	}

	/**
	 * Folds the path argument of a top-level {@code load} / {@code require} written in
	 * the file whose load context is {@code pathname} / {@code truename} -- the portable
	 * idiom {@code (load (merge-pathnames "x.lisp" *load-truename*))}, which standard
	 * Common Lisp needs because it resolves a relative {@code load} against the working
	 * directory. Inside that file the four load and compile-file variables are known: the
	 * two load ones hold the file's context (nil outside every file, as at run time) and
	 * the two compile-file ones are nil on every backend. So the argument reduces exactly
	 * as the run time would compute it, and a {@code load} it reduces splices like a
	 * literal one.
	 * @param expr the argument
	 * @param systems the compile-time system registry
	 * @param pathname the file's {@code *load-pathname*}, or {@code null} outside a file
	 * @param truename the file's {@code *load-truename*}, or {@code null} outside a file
	 * @return the namestring the argument evaluates to, or {@code null} when it is not
	 * reducible here (the {@code load} is then left to the run time)
	 */
	static @Nullable String foldLoadPath(LispVal expr, Map<String, AsdfSystems.LispSystem> systems,
			@Nullable String pathname, @Nullable String truename) {
		Map<String, LispVal> locals = new HashMap<>();
		bindLoadVariable(locals, LispNames.LOAD_PATHNAME_VAR, pathname);
		bindLoadVariable(locals, LispNames.LOAD_TRUENAME_VAR, truename);
		bindLoadVariable(locals, LispNames.COMPILE_FILE_PATHNAME_VAR, null);
		bindLoadVariable(locals, LispNames.COMPILE_FILE_TRUENAME_VAR, null);
		LispVal value = reduce(expr, systems, Map.of(), locals, true);
		return value == null ? null : PathnameOps.designatorNamestring(value);
	}

	// One load variable under each spelling a reference may use.
	private static void bindLoadVariable(Map<String, LispVal> locals, String name, @Nullable String value) {
		LispVal bound = value == null ? LispNil.INSTANCE : new LispString(value);
		locals.put(name, bound);
		locals.put(LispNames.CL_PKG + ":" + name, bound);
		locals.put("COMMON-LISP:" + name, bound);
	}

	/**
	 * Collects the names the program assigns anywhere -- the recorded-parameter
	 * invalidator described in the class docs. Matched on the operator's MEMBER name so a
	 * qualified {@code cl:setq} counts too, and over-collection only costs a missed fold.
	 * Both the symbol's own spelling and its unqualified member are collected: the
	 * recorded name is the defvar's spelling, and a write may spell it differently
	 * ({@code (setq cl:*dir* ...)} invalidates a recorded {@code *DIR*}). A
	 * {@code (quote DATUM)} form is opaque here as everywhere else; an {@code eval} of a
	 * quoted assignment is beyond this pass's reach, as it is beyond the fold's.
	 */
	private static void collectMutableNames(LispVal form, java.util.Set<String> names) {
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return;
		}
		List<LispVal> items = cons.toList();
		if (!items.isEmpty() && items.get(0) instanceof LispSymbol op) {
			if (LispNames.isQuote(op.name())) {
				return;
			}
			switch (operatorMember(op)) {
				case LispNames.SETQ, LispNames.PSETQ, LispNames.SETF -> {
					for (int i = 1; i < items.size(); i += 2) {
						addName(items.get(i), names);
					}
				}
				case LispNames.PUSH, LispNames.PUSHNEW -> {
					if (items.size() >= 3) {
						addName(items.get(2), names);
					}
				}
				case LispNames.POP, LispNames.INCF, LispNames.DECF -> {
					if (items.size() >= 2) {
						addName(items.get(1), names);
					}
				}
				case LispNames.SHIFTF, LispNames.ROTATEF -> {
					for (int i = 1; i < items.size(); i++) {
						addName(items.get(i), names);
					}
				}
				case LispNames.MULTIPLE_VALUE_SETQ -> {
					if (items.size() >= 2 && items.get(1) instanceof LispCons places && places.isProperList()) {
						for (LispVal place : places.toList()) {
							addName(place, names);
						}
					}
				}
				default -> {
				}
			}
		}
		for (LispVal item : items) {
			collectMutableNames(item, names);
		}
	}

	// Records a place symbol under both its spelling and its unqualified member (see
	// collectMutableNames); a non-symbol place (a car/cdr form) names no global variable.
	private static void addName(LispVal place, java.util.Set<String> names) {
		if (place instanceof LispSymbol sym) {
			names.add(sym.name());
			PackageRegistry.QualifiedName qn = sym.qualifiedName();
			if (qn != null) {
				names.add(qn.member());
			}
		}
	}

	// The operator's MEMBER name: `foo:bar` and `foo::bar` both answer `bar`, an
	// unqualified name answers itself.
	private static String operatorMember(LispSymbol op) {
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		return qn == null ? op.name() : qn.member();
	}

	/**
	 * Collects the literal namestrings the program itself opens for OUTPUT. Bundling such
	 * a file's compile-time contents into a {@code with-input-from-string} would make the
	 * program read what was on disk when it was COMPILED instead of what it just wrote --
	 * a silent wrong answer, and the one shape where the input-bundling rewrite is not
	 * conservative (an append-then-read round trip is exactly it). Only LITERAL paths are
	 * collected: a computed output path cannot be matched against a literal input path
	 * anyway, and a program mixing the two is outside the rewrite's reach in the first
	 * place.
	 */
	private static void collectWrittenPaths(LispVal form, java.util.Set<String> writtenPaths) {
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return;
		}
		List<LispVal> items = cons.toList();
		if (!items.isEmpty() && items.get(0) instanceof LispSymbol op) {
			if (LispNames.isQuote(op.name())) {
				return;
			}
			if (LispNames.WITH_OPEN_FILE.equals(op.name()) && items.size() >= 2 && items.get(1) instanceof LispCons spec
					&& spec.isProperList()) {
				List<LispVal> specParts = spec.toList();
				String specPath = specParts.size() >= 2 ? PathnameOps.designatorNamestring(specParts.get(1)) : null;
				if (specPath != null && namesAnOutputDirection(specParts.subList(2, specParts.size()))) {
					writtenPaths.add(specPath);
				}
			}
			if (LispNames.OPEN.equals(op.name()) && items.size() >= 3
					&& PathnameOps.designatorNamestring(items.get(1)) instanceof String openPath
					&& namesAnOutputDirection(items.subList(2, items.size()))) {
				writtenPaths.add(openPath);
			}
		}
		for (LispVal item : items) {
			collectWrittenPaths(item, writtenPaths);
		}
	}

	/**
	 * Whether an {@code open}/{@code with-open-file} option or positional tail selects a
	 * WRITING direction -- {@code :output} / {@code :append} / {@code :overwrite} /
	 * {@code :io} and its two variants, as a bare positional or as the value of
	 * {@code :direction}. Deliberately loose: a false positive only costs the bundling of
	 * one file.
	 */
	private static boolean namesAnOutputDirection(List<LispVal> tail) {
		for (LispVal item : tail) {
			if (item instanceof LispSymbol sym && !LispNames.INPUT_KEYWORD.equals(sym.name())
					&& OpenModes.directionMode(sym.name()) > 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Walks {@code form}, rewriting the recognized shapes. Non-cons forms and cons forms
	 * whose operator is not one of the recognized shapes are recursed into so a primitive
	 * nested inside a larger expression still folds.
	 */
	private static LispVal foldForm(LispVal form, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, java.util.Set<String> writtenPaths, java.util.Set<String> mutableNames,
			boolean atTop) {
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return form;
		}
		List<LispVal> items = cons.toList();
		if (items.isEmpty() || !(items.get(0) instanceof LispSymbol op)) {
			return recurseCons(cons, items, systems, parameters, writtenPaths, mutableNames, false);
		}
		String opName = op.name();
		// Quoted data is opaque: never recurse into a datum, otherwise we would
		// rewrite quoted list literals as if they were code.
		if (LispNames.isQuote(opName)) {
			return form;
		}
		if (LispNames.DEFPARAMETER.equals(opName) || LispNames.DEFVAR.equals(opName)) {
			return foldDefParam(cons, items, systems, parameters, writtenPaths, mutableNames, atTop);
		}
		if (LispNames.WITH_OPEN_FILE.equals(opName)) {
			return foldWithOpenFile(cons, items, systems, parameters, writtenPaths, mutableNames, atTop);
		}
		if (isFoldablePrimitiveHead(op)) {
			LispVal reduced = reduce(form, systems, parameters, java.util.Map.of(), false);
			if (reduced != null) {
				return reduced;
			}
		}
		// A top-level progn/eval-when evaluates its forms IN PLACE, so a defparameter
		// inside one records just like a bare top-level one; every other operator drops
		// the flag -- the form's children may never run, or run later (a defun body).
		return recurseCons(cons, items, systems, parameters, writtenPaths, mutableNames, atTop
				&& (LispNames.PROGN.equals(operatorMember(op)) || LispNames.EVAL_WHEN.equals(operatorMember(op))));
	}

	/**
	 * Handles {@code (defparameter NAME VALUE [DOC])} and {@code (defvar NAME [VALUE
	 * [DOC]])}: folds VALUE, records NAME to the folded value if it reduced to a literal
	 * string.
	 */
	private static LispVal foldDefParam(LispCons original, List<LispVal> items,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters,
			java.util.Set<String> writtenPaths, java.util.Set<String> mutableNames, boolean atTop) {
		if (items.size() < 2 || !(items.get(1) instanceof LispSymbol nameSym)) {
			return recurseCons(original, items, systems, parameters, writtenPaths, mutableNames, false);
		}
		List<LispVal> out = new ArrayList<>(items.size());
		out.add(items.get(0));
		out.add(nameSym);
		boolean changed = false;
		if (items.size() >= 3) {
			LispVal valueExpr = items.get(2);
			LispVal reduced = reduce(valueExpr, systems, parameters, java.util.Map.of(), false);
			if (reduced instanceof LispString
					|| (reduced instanceof LispInstance inst && inst.layout().kind() == LispLayout.Kind.PATHNAME)) {
				// The recorded name must be one NOTHING assigns and the binding must be a
				// top-level one, or the recorded value is not what a later reference sees
				// (class docs). defvar binds only an UNBOUND variable, so it records at
				// most once; defparameter rebinds, so the LAST value wins.
				if (atTop && !mutableNames.contains(nameSym.name())) {
					if (LispNames.DEFVAR.equals(((LispSymbol) items.get(0)).name())) {
						parameters.putIfAbsent(nameSym.name(), reduced);
					}
					else {
						parameters.put(nameSym.name(), reduced);
					}
				}
				out.add(reduced);
				changed |= reduced != valueExpr;
			}
			else {
				LispVal foldedValue = foldForm(valueExpr, systems, parameters, writtenPaths, mutableNames, false);
				out.add(foldedValue);
				changed |= foldedValue != valueExpr;
			}
			for (int i = 3; i < items.size(); i++) {
				LispVal foldedDoc = foldForm(items.get(i), systems, parameters, writtenPaths, mutableNames, false);
				out.add(foldedDoc);
				changed |= foldedDoc != items.get(i);
			}
		}
		// Unchanged means unchanged, cons identity included -- see recurseCons.
		return changed ? listToCons(out) : original;
	}

	/**
	 * Rewrites {@code (with-open-file (VAR PATH [:external-format :UTF-8]) BODY...)} into
	 * {@code (with-input-from-string (VAR CONTENT) BODY...)} when PATH folds to a literal
	 * string that names a file existing on disk, the option set is bundleable and the
	 * body does not ask the stream for its file ({@link #asksForTheFile}). On any other
	 * shape, the with-open-file is passed through with PATH folded in place and the body
	 * recursively folded, so a downstream backend that DOES have filesystem access (the
	 * JVM) still sees a literal namestring.
	 */
	private static LispVal foldWithOpenFile(LispCons original, List<LispVal> items,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters,
			java.util.Set<String> writtenPaths, java.util.Set<String> mutableNames, boolean atTop) {
		if (items.size() < 2 || !(items.get(1) instanceof LispCons spec) || !spec.isProperList()) {
			return recurseCons(original, items, systems, parameters, writtenPaths, mutableNames, false);
		}
		List<LispVal> specParts = spec.toList();
		if (specParts.size() < 2 || !(specParts.get(0) instanceof LispSymbol var)) {
			return recurseCons(original, items, systems, parameters, writtenPaths, mutableNames, false);
		}
		LispVal pathExpr = specParts.get(1);
		LispVal reducedPath = reduce(pathExpr, systems, parameters, java.util.Map.of(), false);
		LispVal foldedPathExpr = reducedPath != null ? reducedPath
				: foldForm(pathExpr, systems, parameters, writtenPaths, mutableNames, false);
		boolean changed = foldedPathExpr != pathExpr;
		List<LispVal> options = specParts.subList(2, specParts.size());
		List<LispVal> body = new ArrayList<>();
		for (int i = 2; i < items.size(); i++) {
			LispVal foldedBody = foldForm(items.get(i), systems, parameters, writtenPaths, mutableNames, atTop);
			changed |= foldedBody != items.get(i);
			body.add(foldedBody);
		}
		String reducedPathNs = reducedPath == null ? null : PathnameOps.designatorNamestring(reducedPath);
		if (reducedPathNs != null && supportsInputBundling(options) && !writtenPaths.contains(reducedPathNs)
				&& body.stream().noneMatch(form -> asksForTheFile(form, var.name()))) {
			String contents = tryReadFile(reducedPathNs);
			if (contents != null) {
				return buildWithInputFromString(var, contents, body);
			}
		}
		List<LispVal> newSpec = new ArrayList<>(specParts.size());
		newSpec.add(var);
		newSpec.add(foldedPathExpr);
		for (LispVal opt : options) {
			LispVal foldedOpt = foldForm(opt, systems, parameters, writtenPaths, mutableNames, false);
			changed |= foldedOpt != opt;
			newSpec.add(foldedOpt);
		}
		// Unchanged means unchanged, cons identity included -- see recurseCons.
		if (!changed) {
			return original;
		}
		List<LispVal> out = new ArrayList<>(items.size());
		out.add(items.get(0));
		out.add(listToCons(newSpec));
		out.addAll(body);
		return listToCons(out);
	}

	/**
	 * The operators that take a file's stream for the file it is open on, which a string
	 * stream is not.
	 */
	private static final java.util.Set<String> FILE_OPERATORS = java.util.Set.of(LispNames.FILE_LENGTH,
			LispNames.PATHNAME, LispNames.TRUENAME, LispNames.PROBE_FILE, LispNames.FILE_WRITE_DATE,
			LispNames.ENSURE_DIRECTORIES_EXIST, LispNames.NAMESTRING);

	/** Whether the form hands the stream variable to one of {@link #FILE_OPERATORS}. */
	private static boolean asksForTheFile(LispVal form, String var) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		boolean queries = cons.car() instanceof LispSymbol op && FILE_OPERATORS.contains(operatorMember(op));
		for (LispVal cell = cons; cell instanceof LispCons c; cell = c.cdr()) {
			if (queries && c.car() instanceof LispSymbol argument && argument.name().equals(var)
					|| asksForTheFile(c.car(), var)) {
				return true;
			}
		}
		return false;
	}

	private static @Nullable String tryReadFile(String path) {
		try {
			return Files.readString(Path.of(path), StandardCharsets.UTF_8);
		}
		catch (IOException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Whether the option set only carries the input defaults ({@code :external-format
	 * :utf-8} or {@code :default}) that make a with-input-from-string substitution
	 * behaviorally equivalent. Any other option -- output direction, binary element type,
	 * unusual defaulting -- suppresses bundling and the with-open-file passes through.
	 */
	private static boolean supportsInputBundling(List<LispVal> options) {
		if ((options.size() & 1) != 0) {
			return false;
		}
		for (int i = 0; i < options.size(); i += 2) {
			if (!(options.get(i) instanceof LispSymbol key) || !key.isKeyword()) {
				return false;
			}
			LispVal value = options.get(i + 1);
			switch (key.name()) {
				case ":EXTERNAL-FORMAT" -> {
					if (!(value instanceof LispSymbol sym)
							|| !(":UTF-8".equals(sym.name()) || ":DEFAULT".equals(sym.name()))) {
						return false;
					}
				}
				case ":DIRECTION" -> {
					if (!(value instanceof LispSymbol sym) || !LispNames.INPUT_KEYWORD.equals(sym.name())) {
						return false;
					}
				}
				default -> {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Builds a {@code (with-input-from-string (VAR CONTENT-EXPR) BODY...)} form. When
	 * {@code contents} would exceed the 65535 UTF-8 byte per-string ceiling on the JVM,
	 * it is split into chunks reassembled at runtime as
	 * {@code (concatenate 'string CHUNK1 CHUNK2 ...)}.
	 */
	private static LispVal buildWithInputFromString(LispSymbol var, String contents, List<LispVal> body) {
		LispVal contentExpr = buildContentExpr(contents);
		List<LispVal> spec = new ArrayList<>();
		spec.add(var);
		spec.add(contentExpr);
		List<LispVal> out = new ArrayList<>();
		out.add(new LispSymbol(LispNames.WITH_INPUT_FROM_STRING));
		out.add(listToCons(spec));
		out.addAll(body);
		return listToCons(out);
	}

	// A safety margin below the 65535 UTF-8 byte per-string cap (CONSTANT_Utf8). Text
	// input is almost pure ASCII in the seed case (Unicode data files), but a
	// non-ASCII line can expand up to 4 bytes per code point, so the split point is
	// chosen so 20k Java chars fit even at the worst UTF-16 -> UTF-8 expansion (~60k
	// bytes), well below the ceiling.
	private static final int CHUNK_CODEPOINT_LIMIT = 20000;

	private static LispVal buildContentExpr(String contents) {
		List<String> chunks = splitAtCodePointBoundary(contents);
		if (chunks.size() == 1) {
			return new LispString(chunks.get(0));
		}
		List<LispVal> concat = new ArrayList<>(chunks.size() + 2);
		concat.add(new LispSymbol(LispNames.CONCATENATE));
		concat.add(new LispCons(new LispSymbol(LispNames.QUOTE),
				new LispCons(new LispSymbol(LispNames.STRING), LispNil.INSTANCE)));
		for (String chunk : chunks) {
			concat.add(new LispString(chunk));
		}
		return listToCons(concat);
	}

	/**
	 * Splits {@code s} into slices whose length is at most {@link #CHUNK_CODEPOINT_LIMIT}
	 * chars, always ending on a code-point boundary so a surrogate pair is never cut in
	 * half.
	 */
	private static List<String> splitAtCodePointBoundary(String s) {
		List<String> parts = new ArrayList<>();
		int len = s.length();
		int start = 0;
		while (start < len) {
			int end = Math.min(start + CHUNK_CODEPOINT_LIMIT, len);
			if (end < len && Character.isHighSurrogate(s.charAt(end - 1))) {
				end--;
			}
			parts.add(s.substring(start, end));
			start = end;
		}
		if (parts.isEmpty()) {
			parts.add("");
		}
		return parts;
	}

	/**
	 * Whether {@code op} names one of the four foldable primitives. A generic call (like
	 * {@code funcall}, {@code let}) is not considered a fold target: those forms recurse
	 * through {@link #recurseCons} instead.
	 */
	private static boolean isFoldablePrimitiveHead(LispSymbol op) {
		String name = op.name();
		if (LispNames.MAKE_PATHNAME.equals(name)) {
			return true;
		}
		if (LispNames.EVAL.equals(name)) {
			// (eval (read-from-string "<literal>")) -- a function hidden behind an
			// eval/read-from-string wrapper (the local-time idiom) folds through it.
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		if (qn == null) {
			return false;
		}
		if (UiopExports.denotes(qn.pkg(), qn.member(), LispNames.MERGE_PATHNAMES_STAR)
				|| UiopExports.denotes(qn.pkg(), qn.member(), LispNames.SUBPATHNAME)) {
			return true;
		}
		if (LispNames.ASDF_PKG.equals(qn.pkg()) && (LispNames.SYSTEM_SOURCE_DIRECTORY.equals(qn.member())
				|| LispNames.COMPONENT_PATHNAME.equals(qn.member())
				|| LispNames.SYSTEM_RELATIVE_PATHNAME.equals(qn.member()))) {
			return true;
		}
		return false;
	}

	/**
	 * Recurses into the children of a cons, folding each and rebuilding the list. If no
	 * child changed, the input list is still copied -- the cost is small next to the deep
	 * walk this pass does anyway.
	 */
	/**
	 * Folds every element of a form and rebuilds it -- but returns {@code original}
	 * untouched when nothing folded. A pass that changes nothing must hand back what it
	 * was given: {@link am.ik.rontolisp.SourceProvenance} is keyed by cons IDENTITY, so a
	 * gratuitous rebuild silently erases the source position of every form that flows
	 * through it (and allocates a copy of the whole program for nothing). Almost every
	 * program reaches this folder with nothing to fold.
	 */
	private static LispVal recurseCons(LispCons original, List<LispVal> items,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters,
			java.util.Set<String> writtenPaths, java.util.Set<String> mutableNames, boolean atTop) {
		List<LispVal> out = new ArrayList<>(items.size());
		boolean changed = false;
		for (LispVal item : items) {
			LispVal folded = foldForm(item, systems, parameters, writtenPaths, mutableNames, atTop);
			changed |= folded != item;
			out.add(folded);
		}
		return changed ? listToCons(out) : original;
	}

	// -- expression reduction ------------------------------------------------

	/**
	 * Attempts to reduce {@code expr} to a concrete {@link LispVal} literal.
	 * <p>
	 * Recognized: self-evaluating literals (strings, numbers, {@code nil}, {@code t},
	 * keyword symbols), a top-level parameter reference (a bare symbol previously
	 * recorded by {@link #foldDefParam}), {@code (quote DATUM)}, {@code (list ARGS...)},
	 * {@code (make-pathname ...)}, {@code (uiop:merge-pathnames* ...)},
	 * {@code (asdf:find-system ...)}, {@code (asdf:system-source-directory ...)}.
	 * <p>
	 * Returns {@code null} for any other shape -- the caller then falls back to a generic
	 * recursion.
	 * <p>
	 * {@code loadPath} is set only for the argument of a top-level {@code load} /
	 * {@code require} ({@link #foldLoadPath}), and adds the two shapes the portable load
	 * idiom is spelled with: {@code (or ...)} and two-argument CL
	 * {@code (merge-pathnames ...)}. Everywhere else they stay run-time calls, so no
	 * {@code with-open-file} over a computed path starts bundling the file it names.
	 */
	private static @Nullable LispVal reduce(LispVal expr, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals, boolean loadPath) {
		if (expr instanceof LispString || expr instanceof LispInteger || expr instanceof LispDouble
				|| expr instanceof LispNil || expr instanceof LispTrue) {
			return expr;
		}
		if (expr instanceof LispInstance inst && inst.layout().kind() == LispLayout.Kind.PATHNAME) {
			// A #P"..." literal (or an already-folded pathname) is its own reduction.
			return expr;
		}
		if (expr instanceof LispSymbol sym) {
			return reduceSymbol(sym, parameters, locals);
		}
		if (!(expr instanceof LispCons cons) || !cons.isProperList()) {
			return null;
		}
		List<LispVal> items = cons.toList();
		if (items.isEmpty() || !(items.get(0) instanceof LispSymbol op)) {
			return null;
		}
		String opName = op.name();
		List<LispVal> args = items.subList(1, items.size());
		if (LispNames.QUOTE.equals(opName)) {
			return args.size() == 1 ? args.get(0) : null;
		}
		if (LispNames.LIST.equals(opName)) {
			return reduceList(args, systems, parameters, locals, loadPath);
		}
		if (LispNames.MAKE_PATHNAME.equals(opName)) {
			return reduceMakePathname(args, systems, parameters, locals, loadPath);
		}
		if (LispNames.LET.equals(opName) || LispNames.LET_STAR.equals(opName)) {
			return reduceLet(args, LispNames.LET_STAR.equals(opName), systems, parameters, locals, loadPath);
		}
		if (LispNames.WHEN.equals(opName)) {
			return reduceWhen(args, systems, parameters, locals, loadPath);
		}
		if (LispNames.EVAL.equals(opName)) {
			return reduceEval(args, systems, parameters, locals, loadPath);
		}
		String clMember = clMember(opName);
		if (loadPath && LispNames.OR.equals(clMember)) {
			return reduceOr(args, systems, parameters, locals);
		}
		if (loadPath && LispNames.MERGE_PATHNAMES.equals(clMember) && args.size() == 2) {
			// Two arguments only: a one-argument call merges onto
			// *default-pathname-defaults*, which a program may have set.
			return reduceMergePathnames(args, systems, parameters, locals, true);
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(opName);
		if (qn == null) {
			return null;
		}
		if (UiopExports.denotes(qn.pkg(), qn.member(), LispNames.MERGE_PATHNAMES_STAR)) {
			return reduceMergePathnames(args, systems, parameters, locals, loadPath);
		}
		if (UiopExports.denotes(qn.pkg(), qn.member(), LispNames.SUBPATHNAME)) {
			return reduceSubpathname(args, systems, parameters, locals, loadPath);
		}
		if (LispNames.ASDF_PKG.equals(qn.pkg())) {
			if (LispNames.SYSTEM_SOURCE_DIRECTORY.equals(qn.member())) {
				return reduceSystemDirectory(args, systems, parameters, locals, false);
			}
			if (LispNames.COMPONENT_PATHNAME.equals(qn.member())) {
				// The argument folds only to a system designator, and a system's pathname
				// is its :pathname directory.
				return reduceSystemDirectory(args, systems, parameters, locals, true);
			}
			if (LispNames.SYSTEM_RELATIVE_PATHNAME.equals(qn.member())) {
				return reduceSystemRelativePathname(args, systems, parameters, locals, loadPath);
			}
		}
		return null;
	}

	/**
	 * {@code (or FORM...)} over constants: the first non-nil value, or nil. An unknown
	 * form before the first non-nil one declines the whole form -- it may be the answer.
	 */
	private static @Nullable LispVal reduceOr(List<LispVal> args, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals) {
		for (LispVal arg : args) {
			LispVal value = reduce(arg, systems, parameters, locals, true);
			if (value == null || !(value instanceof LispNil)) {
				return value;
			}
		}
		return LispNil.INSTANCE;
	}

	// The member a name of the COMMON-LISP package is spelled with, bare or qualified;
	// null for a name of any other package.
	private static @Nullable String clMember(String name) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		if (qn == null) {
			return name;
		}
		return LispNames.CL_PKG.equals(qn.pkg()) || "COMMON-LISP".equals(qn.pkg()) ? qn.member() : null;
	}

	private static @Nullable LispVal reduceSymbol(LispSymbol sym, Map<String, LispVal> parameters,
			Map<String, LispVal> locals) {
		String name = sym.name();
		if ("NIL".equals(name)) {
			return LispNil.INSTANCE;
		}
		if ("T".equals(name)) {
			return LispTrue.INSTANCE;
		}
		if (sym.isKeyword()) {
			return sym;
		}
		if (locals.containsKey(name)) {
			return locals.get(name);
		}
		return parameters.get(name);
	}

	/**
	 * {@code (eval (read-from-string "<literal>"))}. local-time asks ASDF for its source
	 * directory at load time through exactly this wrapper (so the same source skips the
	 * lookup when ASDF is absent). A literal string behind read-from-string is read at
	 * fold time and the resulting form reduced, so the nested
	 * {@code asdf:component-pathname} / {@code asdf:find-system} calls fold exactly as
	 * they do unwrapped. Any other shape -- a computed string, a non-read-from-string
	 * argument, an uninterruptible eval, a form that answers no path -- is returned null
	 * so the form is left alone: the runtime {@code eval} answers it, and this pass runs
	 * ahead of macro expansion, so the form may be a macro's data
	 * ({@code `(list ',form ,form)}).
	 */
	private static @Nullable LispVal reduceEval(List<LispVal> args, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals, boolean loadPath) {
		if (args.size() != 1) {
			return null;
		}
		if (!(args.get(0) instanceof LispCons rfs) || !rfs.isProperList()) {
			return null;
		}
		List<LispVal> rfsItems = rfs.toList();
		if (rfsItems.size() != 2 || !(rfsItems.get(0) instanceof LispSymbol rfsOp)
				|| !LispNames.READ_FROM_STRING.equals(rfsOp.name()) || !(rfsItems.get(1) instanceof LispString text)) {
			return null;
		}
		try {
			LispVal parsed = LispReader.readFromString(text.value());
			// A quoted datum holds nothing to fold, and its tokens read in the package
			// current when the read runs, which only the run time knows.
			if (parsed instanceof LispCons datum && datum.car() instanceof LispSymbol head
					&& LispNames.QUOTE.equals(head.name())) {
				return null;
			}
			LispVal reduced = reduce(parsed, systems, parameters, locals, loadPath);
			return reduced instanceof LispString
					|| (reduced instanceof LispInstance inst && inst.layout().kind() == LispLayout.Kind.PATHNAME)
							? reduced : null;
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/**
	 * {@code (let ((VAR INIT)...) BODY...)} / {@code let*} over constants. Each INIT is
	 * reduced in the current scope (binding-scope for {@code let*}, outer scope for
	 * {@code let}) and bound in a copy of the locals map, then BODY is reduced in it and
	 * the last body value returned. A binding whose INIT is a literal
	 * {@code (asdf:find-system NAME ERROR-P)} answers a system metaobject at run time --
	 * a value this pass cannot carry -- so the local is bound to the designator's NAME
	 * and the body's asdf query resolves it from the compile-time registry instead.
	 */
	private static @Nullable LispVal reduceLet(List<LispVal> args, boolean sequential,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters, Map<String, LispVal> locals,
			boolean loadPath) {
		if (args.isEmpty() || !(args.get(0) instanceof LispCons bindings) || !bindings.isProperList()) {
			return null;
		}
		Map<String, LispVal> scope = new HashMap<>(locals);
		for (LispVal binding : bindings.toList()) {
			if (!(binding instanceof LispCons bindingCons) || !bindingCons.isProperList()) {
				return null;
			}
			List<LispVal> parts = bindingCons.toList();
			if (parts.isEmpty() || !(parts.get(0) instanceof LispSymbol var)) {
				return null;
			}
			Map<String, LispVal> initScope = sequential ? scope : locals;
			LispVal init = parts.size() >= 2 ? parts.get(1) : LispNil.INSTANCE;
			LispVal value = reduce(init, systems, parameters, initScope, loadPath);
			if (value == null) {
				String systemName = systemDesignator(init, parameters, initScope);
				if (systemName == null) {
					return null;
				}
				value = new LispString(systemName);
			}
			scope.put(var.name(), value);
		}
		LispVal result = LispNil.INSTANCE;
		for (int i = 1; i < args.size(); i++) {
			LispVal reduced = reduce(args.get(i), systems, parameters, scope, loadPath);
			if (reduced == null) {
				return null;
			}
			result = reduced;
		}
		return result;
	}

	/**
	 * {@code (when TEST BODY...)} over constants: a nil test answers nil, a truthy test
	 * reduces to the last body value. An unknown test means the branch may not run, so
	 * the whole form is declined.
	 */
	private static @Nullable LispVal reduceWhen(List<LispVal> args, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals, boolean loadPath) {
		if (args.isEmpty()) {
			return null;
		}
		LispVal test = reduce(args.get(0), systems, parameters, locals, loadPath);
		if (test == null) {
			return null;
		}
		if (test instanceof LispNil) {
			return LispNil.INSTANCE;
		}
		LispVal result = LispNil.INSTANCE;
		for (int i = 1; i < args.size(); i++) {
			LispVal reduced = reduce(args.get(i), systems, parameters, locals, loadPath);
			if (reduced == null) {
				return null;
			}
			result = reduced;
		}
		return result;
	}

	private static @Nullable LispVal reduceList(List<LispVal> args, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals, boolean loadPath) {
		LispVal tail = LispNil.INSTANCE;
		List<LispVal> reduced = new ArrayList<>(args.size());
		for (LispVal arg : args) {
			LispVal r = reduce(arg, systems, parameters, locals, loadPath);
			if (r == null) {
				return null;
			}
			reduced.add(r);
		}
		for (int i = reduced.size() - 1; i >= 0; i--) {
			tail = new LispCons(reduced.get(i), tail);
		}
		return tail;
	}

	private static @Nullable LispVal reduceMakePathname(List<LispVal> args, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals, boolean loadPath) {
		List<LispVal> reduced = new ArrayList<>(args.size());
		for (LispVal arg : args) {
			LispVal r = reduce(arg, systems, parameters, locals, loadPath);
			if (r == null) {
				return null;
			}
			reduced.add(r);
		}
		try {
			// The value make-pathname answers at run time is a pathname VALUE, so the
			// fold produces the same -- PathnameOps.makePathname
			// itself unwraps a pathname :defaults argument.
			return PathnameOps.pathnameValue(PathnameOps.makePathname(reduced));
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	private static @Nullable LispVal reduceMergePathnames(List<LispVal> args,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters, Map<String, LispVal> locals,
			boolean loadPath) {
		if (args.isEmpty() || args.size() > 2) {
			return null;
		}
		LispVal specified = reduce(args.get(0), systems, parameters, locals, loadPath);
		String specifiedNs = specified == null ? null : PathnameOps.designatorNamestring(specified);
		if (specifiedNs == null) {
			return null;
		}
		String defaults = "";
		if (args.size() == 2) {
			LispVal defaultsVal = reduce(args.get(1), systems, parameters, locals, loadPath);
			String defaultsNs = defaultsVal == null ? null : PathnameOps.designatorNamestring(defaultsVal);
			if (defaultsNs != null) {
				defaults = defaultsNs;
			}
			else if (defaultsVal instanceof LispNil) {
				defaults = "";
			}
			else {
				return null;
			}
		}
		// Real uiop:merge-pathnames* answers a pathname; the interpreter's Java twin
		// wraps too, so the fold and the runtime agree.
		return PathnameOps.pathnameValue(PathnameOps.mergePathnames(specifiedNs, defaults));
	}

	/**
	 * {@code (uiop:subpathname BASE SUB [:type TYPE])} over literals -> the pathname
	 * literal the {@code uiop-pathname.lisp} definition answers at run time: an absolute
	 * pathname VALUE passes through, a relative namestring is normalized ({@code ""} and
	 * {@code "."} components dropped, {@code TYPE} appended to the last component) and
	 * appended under BASE's directory. An absolute STRING sub is declined -- at run time
	 * that arm is a {@code :want-relative} error, and a fold must never fold an error
	 * away.
	 */
	private static @Nullable LispVal reduceSubpathname(List<LispVal> args, Map<String, AsdfSystems.LispSystem> systems,
			Map<String, LispVal> parameters, Map<String, LispVal> locals, boolean loadPath) {
		if (args.size() != 2 && args.size() != 4) {
			return null;
		}
		String type = null;
		if (args.size() == 4) {
			if (!(args.get(2) instanceof LispSymbol key) || !":TYPE".equals(key.name())) {
				return null;
			}
			LispVal typeVal = reduce(args.get(3), systems, parameters, locals, loadPath);
			if (typeVal instanceof LispString typeStr) {
				type = typeStr.value();
			}
			else if (!(typeVal instanceof LispNil)) {
				return null;
			}
		}
		LispVal base = reduce(args.get(0), systems, parameters, locals, loadPath);
		String baseNs = base == null ? null : PathnameOps.designatorNamestring(base);
		if (baseNs == null) {
			return null;
		}
		LispVal sub = reduce(args.get(1), systems, parameters, locals, loadPath);
		if (sub instanceof LispInstance inst && inst.layout().kind() == LispLayout.Kind.PATHNAME) {
			String subNs = PathnameOps.designatorNamestring(sub);
			if (subNs != null && subNs.startsWith("/")) {
				// An absolute pathname VALUE passes through unchanged.
				return sub;
			}
		}
		String subNs = sub == null ? null : PathnameOps.designatorNamestring(sub);
		if (subNs == null || subNs.startsWith("/")) {
			return null;
		}
		int slash = baseNs.lastIndexOf('/');
		String baseDir = slash < 0 ? "" : baseNs.substring(0, slash + 1);
		boolean directory = subNs.isEmpty() || subNs.endsWith("/");
		List<String> components = new ArrayList<>();
		if (!subNs.isEmpty() && subNs.indexOf('/') < 0) {
			// The bare file-namestring fast path: no component filtering, exactly like
			// split-unix-namestring-directory-components (so "." stays a name).
			components.add(subNs);
		}
		else {
			for (String component : subNs.split("/")) {
				if (!component.isEmpty() && !".".equals(component)) {
					components.add(component);
				}
			}
		}
		StringBuilder normalized = new StringBuilder();
		for (int i = 0; i < components.size(); i++) {
			String component = components.get(i);
			boolean last = i == components.size() - 1;
			if (last && !directory && type != null) {
				component = component + "." + type;
			}
			normalized.append(component);
			if (!last || directory) {
				normalized.append('/');
			}
		}
		return PathnameOps.pathnameValue(baseDir + normalized);
	}

	/**
	 * {@code (asdf:system-relative-pathname SYSTEM RELATIVE)} -> the merged namestring:
	 * the system's recorded base directory with {@code RELATIVE} merged onto it. The
	 * one-call form of source-directory + merge, and the shape a library uses to name a
	 * data file bundled next to its {@code .asd} (quri's effective-TLD list). Trailing
	 * {@code :type}/{@code :name} keywords are not reduced -- no caller passes them and
	 * guessing would silently build the wrong path.
	 */
	private static @Nullable LispVal reduceSystemRelativePathname(List<LispVal> args,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters, Map<String, LispVal> locals,
			boolean loadPath) {
		if (args.size() != 2) {
			return null;
		}
		String name = systemDesignator(args.get(0), parameters, locals);
		if (name == null) {
			return null;
		}
		AsdfSystems.LispSystem system = systems.get(name);
		if (system == null) {
			return null;
		}
		LispVal relative = reduce(args.get(1), systems, parameters, locals, loadPath);
		String relativeNs = relative == null ? null : PathnameOps.designatorNamestring(relative);
		if (relativeNs == null) {
			return null;
		}
		String base = system.baseDir();
		if (base == null || base.isEmpty()) {
			base = "./";
		}
		return new LispString(PathnameOps.mergePathnames(relativeNs, base.endsWith("/") ? base : base + "/"));
	}

	private static @Nullable LispVal reduceSystemDirectory(List<LispVal> args,
			Map<String, AsdfSystems.LispSystem> systems, Map<String, LispVal> parameters, Map<String, LispVal> locals,
			boolean ownPathname) {
		if (args.size() != 1) {
			return null;
		}
		String name = systemDesignator(args.get(0), parameters, locals);
		if (name == null) {
			return null;
		}
		AsdfSystems.LispSystem system = systems.get(name);
		if (system == null) {
			return null;
		}
		if (ownPathname) {
			return new LispString(system.pathname());
		}
		String base = system.baseDir();
		if (base == null || base.isEmpty()) {
			return new LispString("./");
		}
		return new LispString(base.endsWith("/") ? base : base + "/");
	}

	/**
	 * A literal system designator in a fold's SYSTEM argument position: a plain literal
	 * ({@link #literalDesignator}) or a nested literal
	 * {@code (asdf:find-system NAME [ERROR-P])} call. find-system itself no longer folds
	 * -- at run time it answers a system metaobject ({@code AsdfRuntimeLibrary}) -- but
	 * the designator-position unwrap keeps the uax-15 seed shape
	 * {@code (asdf:system-source-directory (asdf:find-system 'lib nil))} folding to the
	 * same literal it always did.
	 */
	private static @Nullable String systemDesignator(LispVal arg, Map<String, LispVal> parameters,
			Map<String, LispVal> locals) {
		String literal = literalDesignator(arg, parameters, locals);
		if (literal != null) {
			return literal;
		}
		if (!(arg instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op) || !cons.isProperList()) {
			return null;
		}
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		if (qn == null || !LispNames.ASDF_PKG.equals(qn.pkg()) || !LispNames.FIND_SYSTEM.equals(qn.member())) {
			return null;
		}
		List<LispVal> items = cons.toList();
		if (items.size() < 2 || items.size() > 3) {
			return null;
		}
		return literalDesignator(items.get(1), parameters, locals);
	}

	/**
	 * Coerces a literal system-name designator ({@code "lib"}, {@code :lib},
	 * {@code 'lib}, {@code lib}) to the ASDF-canonical downcased name, matching
	 * {@link AsdfSystems#designator}. Returns {@code null} on a shape the compile path
	 * cannot resolve (a symbol previously bound to a non-literal value, a computed
	 * expression). A {@code let}/{@code lambda} local bound to a system name (a
	 * {@code find-system} init carried by {@link #reduceLet}) also answers through the
	 * {@code locals} map.
	 */
	private static @Nullable String literalDesignator(LispVal val, Map<String, LispVal> parameters,
			Map<String, LispVal> locals) {
		if (val instanceof LispString str) {
			return normalizeDesignator(str.value());
		}
		if (val instanceof LispSymbol sym) {
			if (sym.isKeyword()) {
				return normalizeDesignator(sym.name().substring(1));
			}
			if (locals != null && locals.get(sym.name()) instanceof LispString localStr) {
				return normalizeDesignator(localStr.value());
			}
			LispVal stored = parameters.get(sym.name());
			if (stored instanceof LispString storedStr) {
				return normalizeDesignator(storedStr.value());
			}
			PackageRegistry.QualifiedName qn = sym.qualifiedName();
			return normalizeDesignator(qn == null ? sym.name() : qn.member());
		}
		if (val instanceof LispCons quoted && quoted.car() instanceof LispSymbol quoteOp
				&& LispNames.QUOTE.equals(quoteOp.name()) && quoted.cdr() instanceof LispCons datumCell
				&& datumCell.car() instanceof LispSymbol datum) {
			return normalizeDesignator(datum.name());
		}
		return null;
	}

	private static String normalizeDesignator(String raw) {
		if (raw.startsWith("#:")) {
			raw = raw.substring(2);
		}
		else if (raw.startsWith(":")) {
			raw = raw.substring(1);
		}
		return raw.toLowerCase(java.util.Locale.ROOT);
	}

	private static LispVal listToCons(List<LispVal> items) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = items.size() - 1; i >= 0; i--) {
			tail = new LispCons(items.get(i), tail);
		}
		return tail;
	}

}
