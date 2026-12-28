package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * Lowers the file-opening forms to call-time error stubs on a {@code --no-wasi} module,
 * which by construction has no filesystem: the module imports nothing, so there is no
 * {@code path_open} behind {@code open} and the call could only trap. The stub turns that
 * trap into the ordinary signaled error the other impossible-here directives already use
 * (the Preview-1 {@code http-handler} policy: a call-time error, never a compile error,
 * because the call may be dead code -- clack's {@code clackup} keeps a
 * {@code (clackup "app.lisp")} branch that a Worker never reaches).
 *
 * <p>
 * The size consequence is the point, not a side effect: dropping the dead bodies drops
 * their {@code read}/{@code eval} occurrences, and those are what hold the
 * funcall-dispatch gate open ({@code RuntimeNameProducers},
 * {@code .kb/optimize-dead-code-elimination.md}) and force the reader/eval runtimes into
 * the module. clack's {@code %load-file} -- {@code (read in nil eof)} +
 * {@code (eval form)} inside a {@code with-open-file} that can never open -- kept every
 * defun of a Worker module dispatchable.
 *
 * <p>
 * What is rewritten: a {@code (with-open-file (var path opts...) body...)} form becomes
 * {@code (progn path (error ...))} -- the path expression keeps its evaluation, matching
 * the real form, whose open runs after the path is computed and before any body -- and an
 * {@code (open path opts...)} call becomes the same shape over all its arguments. Quoted
 * data is left alone, and {@code open} is left alone entirely when the program defines
 * its own {@code (defun open ...)} (the canonical bare {@code OPEN} then names the user
 * function, not CL's).
 *
 * <p>
 * Only a list in a CODE position is a call: the rewrite rides {@link CallSiteWalk}, so
 * {@code open} as a variable -- {@code (setq open t)}, {@code (let ((open nil)) ...)},
 * {@code (defun fenced-box (open close) ...)} -- keeps its binding.
 *
 * <p>
 * WASM {@code --no-wasi} only -- the JVM and the WASI-carrying WASM targets have real
 * files, and the interpreter always does. This divergence is per-target fact, not policy
 * drift: it is the same "no filesystem" line {@code .kb/wasm-export-no-wasi.md} already
 * documents, moved from a trap to a diagnosis.
 */
public final class NoWasiFilesystemStubs {

	private NoWasiFilesystemStubs() {
	}

	private static final String STUB_SUFFIX = " requires WASI; a --no-wasi module has no filesystem";

	private static final String IF_DOES_NOT_EXIST_KEYWORD = ":IF-DOES-NOT-EXIST";

	/**
	 * Rewrites every reachable file-opening form to its call-time stub.
	 * @param program the resolved, flattened top-level forms
	 * @return the rewritten program (the same list when nothing matched)
	 */
	public static List<LispVal> rewrite(List<LispVal> program) {
		boolean userOpen = definesOpen(program);
		return SymbolCensus.of(program)
			.rewrite(program, form -> rewriteForm(form, userOpen), LispNames.WITH_OPEN_FILE, LispNames.OPEN);
	}

	/**
	 * The program with the bodies of its {@code with-open-file} forms left out. No open
	 * of the module succeeds, so none runs, and what such a body alone names is not the
	 * program's: the front end asks ahead of its splices, which take in what the program
	 * names -- a library's reader for clack's {@code (read in nil eof)}, whose own
	 * {@code read} would hold the funcall-dispatch gate open past {@link #rewrite}. The
	 * form itself stays, which that rewrite and the build's load-path warning
	 * ({@link NoWasiLoadPathRefusals}) still read, and so does the body of an open that
	 * may answer nil for a missing file, which a start-up run at compile time runs.
	 * Packages are unresolved there: a bare name the package of its form reads as another
	 * symbol is no such form.
	 * @param program the top-level forms, user macros expanded
	 * @return the rewritten program (the same list when nothing matched)
	 */
	public static List<LispVal> withoutBodies(List<LispVal> program) {
		BitSet opening = SymbolCensus.of(program).placesHolding(LispNames.WITH_OPEN_FILE);
		if (opening.isEmpty()) {
			return program;
		}
		PackageResolver packages = new PackageResolver();
		List<LispVal> out = new ArrayList<>(program);
		for (int i = 0; i < opening.length(); i++) {
			LispVal form = program.get(i);
			packages.followReadPackageDirective(form);
			if (opening.get(i) && !packages.currentPackageRereadsClName(LispNames.WITH_OPEN_FILE)) {
				out.set(i, CallSiteWalk.walk(form, (cons, head) -> {
					LispCons spec = openingSpec(cons, head);
					return spec == null || mayAnswerNil(spec) ? null
							: SourceProvenance.inherit(cons, listToCons(List.of(head, spec)));
				}));
			}
		}
		return out;
	}

	/**
	 * Whether the open of a {@code (var path opts...)} may answer nil for a file that is
	 * not there: its options hold an {@code :if-does-not-exist}, or a key that is no
	 * literal.
	 */
	private static boolean mayAnswerNil(LispCons spec) {
		List<LispVal> parts = spec.isProperList() ? spec.toList() : List.of();
		for (int i = 2; i < parts.size(); i += 2) {
			if (!(parts.get(i) instanceof LispSymbol key && key.isKeyword())
					|| IF_DOES_NOT_EXIST_KEYWORD.equals(key.name())) {
				return true;
			}
		}
		return parts.isEmpty();
	}

	/** The {@code (var path opts...)} of a {@code with-open-file} form, or null. */
	private static @Nullable LispCons openingSpec(LispCons cons, LispSymbol head) {
		return LispNames.WITH_OPEN_FILE.equals(head.name()) && cons.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispCons spec && spec.cdr() instanceof LispCons ? spec : null;
	}

	/** Whether the program defines its own {@code (defun open ...)}. */
	private static boolean definesOpen(List<LispVal> program) {
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && LispNames.OPEN.equals(name.name())) {
				return true;
			}
		}
		return false;
	}

	private static LispVal rewriteForm(LispVal val, boolean userOpen) {
		return CallSiteWalk.walk(val, (cons, head) -> {
			if (openingSpec(cons, head) instanceof LispCons spec && spec.cdr() instanceof LispCons pathCell) {
				// (with-open-file (var PATH opts...) body...) -> (progn PATH' (error
				// ...)). The real form computes PATH, then opens -- which here can only
				// fail -- so the body and the option values never run.
				return SourceProvenance.inherit(cons,
						stub(List.of(rewriteForm(pathCell.car(), userOpen)), head.name()));
			}
			if (!userOpen && LispNames.OPEN.equals(head.name())) {
				List<LispVal> parts = cons.toList();
				List<LispVal> args = new ArrayList<>(parts.size() - 1);
				for (int i = 1; i < parts.size(); i++) {
					args.add(rewriteForm(parts.get(i), userOpen));
				}
				return SourceProvenance.inherit(cons, stub(args, head.name()));
			}
			return null;
		});
	}

	/** {@code (progn args... (error "OPERATOR requires WASI; ..."))}. */
	private static LispVal stub(List<LispVal> evaluatedArgs, String operator) {
		List<LispVal> progn = new ArrayList<>(evaluatedArgs.size() + 2);
		progn.add(new LispSymbol(LispNames.PROGN));
		progn.addAll(evaluatedArgs);
		progn.add(LispMacroExpander.callTimeUnsupportedStub(operator + STUB_SUFFIX));
		return listToCons(progn);
	}

	private static LispVal listToCons(List<LispVal> elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return result;
	}

}
