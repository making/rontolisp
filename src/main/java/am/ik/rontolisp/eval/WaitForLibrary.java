package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.clojure.ClojureArms;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.compiler.WitImportDirective;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The {@code --component} implementation of {@code rontolisp:wait-for}: a Lisp-source
 * shim ({@code wait.lisp}) over a wit-imported {@code wasi:clocks/monotonic-clock@0.3.0}
 * surface ({@code clocks.wit}), both on the classpath. The interpreter and the JVM keep
 * their {@code CompletableFuture.completeOnTimeout} timer; Preview 1 has no host timer
 * and keeps the compile error.
 *
 * <p>
 * The host's {@code wait-for} is an {@code async func}, so its binding returns a
 * first-class PENDING future ({@code rontolisp::%subtask-future} over the async-lowered
 * call) that the scheduler settles when the timer subtask returns -- concurrent timers
 * genuinely overlap, matching the interpreter/JVM contract. The interface is part of
 * every GC component variant's fixed WASI surface, so {@code WasmComponentBuilder} binds
 * it FROM the import block's already-declared instance rather than as a user import (a
 * second import of the same interface name would be invalid).
 *
 * <p>
 * Like {@link HttpLibrary}, <strong>it lowers {@code wait.lisp}'s own
 * {@code rontolisp:wit-import} directive ITSELF</strong> (calling
 * {@link WitImportDirective#lower}): {@code eval/WitImportInliner} has already run by the
 * time a library is spliced.
 */
public final class WaitForLibrary {

	private static volatile @Nullable List<LispVal> forms;

	private static volatile @Nullable String witText;

	private WaitForLibrary() {
	}

	/**
	 * The compile-path splice: when a {@code --component} program references
	 * {@code rontolisp:wait-for} -- or {@code sleep}, or a surface whose library spliced
	 * later calls one ({@code usocket:wait-for-input}, or a socket program that can set a
	 * deadline: {@code sockets.lisp}'s and {@code tls.lisp}'s races wait on a timer, and
	 * client tls's output pace does too) -- splice {@code wait.lisp} (its
	 * {@code wit-import} directive already lowered). A no-op on every other backend and
	 * when the program references none of them.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend) {
		return process(program, backend, Features.INTERPRETER);
	}

	/**
	 * The compile-path splice, as {@link #process(List, WitExportDirective.Backend)}, for
	 * a target whose features are known: the Java library's thread functions of a
	 * component of one thread call {@code sleep} and {@code rontolisp:wait-for} in every
	 * program that reaches one.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @param target the features of the target the program is compiled for
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend, Features target) {
		return process(program, backend, target, SocketsLibrary.setsDeadline(program));
	}

	/**
	 * The compile-path splice of
	 * {@link #process(List, WitExportDirective.Backend, Features)} with the socket
	 * deadline question answered by the caller, who holds the program's own forms before
	 * any library was spliced into them.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @param target the features of the target the program is compiled for
	 * @param socketDeadline whether the program can set a socket deadline
	 * ({@link SocketsLibrary#setsDeadline(List)})
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend, Features target,
			boolean socketDeadline) {
		if (backend != WitExportDirective.Backend.WASM_COMPONENT) {
			return program;
		}
		boolean referenced = false;
		for (LispVal form : program) {
			// `sleep` counts as a reference here: under --component it lowers to
			// (await (wait-for ms)) in WasmExprCompiler, which resolves to THIS splice's
			// defun -- and that lowering happens long after this pass, so the trigger has
			// to name the surface form. Preview 1 polls instead and never gets here.
			// A usocket:wait-for-input call counts too: its shim (usocket-wait.lisp)
			// splices later in the pipeline and polls with sleep, so the sleep call site
			// is not visible to this pass. A socket program's deadline races
			// (sockets.lisp's read and accept, tls.lisp's handshake, both waiting on a
			// timer) count only where the program can set a deadline or speaks tls (whose
			// paced output waits too): no other socket program calls wait-for, and one
			// would keep the clock import for nothing.
			if (references(form, LispNames.WAIT_FOR) || referencesSleep(form) || SocketsLibrary.namesWaitForInput(form)
					|| (socketDeadline && (SocketsLibrary.references(form) || TlsLibrary.references(form)))) {
				referenced = true;
				break;
			}
		}
		// A Clojure timed deref of a rontolisp future polls between sleeps
		// (clojure.lisp's %clojure-future-get-within), and that library splices later in
		// the pipeline too: its sleep call site counts where the program can make such a
		// future and waits on one with a timeout.
		referenced |= ClojureArms.sleepsOnAFuture(program);
		// A Java program's thread that sleeps, or waits with a limit, passes the time by
		// sleep in java.lisp, spliced later as well.
		referenced |= JavaLibrary.sleeps(program) || target.contains(Features.ONE_THREAD) && JavaLibrary.runs(program);
		// A Java program whose threads give the host its turns while a server runs or a
		// host wait is held passes the time by a timer of the host's (java.lisp's
		// %java-thread-nap), spliced later too.
		referenced |= JavaLibrary.naps(program);
		if (!referenced || definesWaitFor(program)) {
			return program;
		}
		List<LispVal> waitForms = forms();
		// The WIT member filter: every name a wait.lisp defun mentions (one binding,
		// wait-for -- but derived like HttpLibrary's, not hardcoded).
		Set<String> members = new HashSet<>();
		for (LispVal form : waitForms) {
			if (!WitImportDirective.isDirective(form)) {
				collectNames(form, members);
			}
		}
		List<LispVal> out = new ArrayList<>();
		for (LispVal form : waitForms) {
			if (WitImportDirective.isDirective(form)) {
				WitImportDirective.Directive directive = WitImportDirective.parse((LispCons) form);
				out.addAll(WitImportDirective.lower(directive, witText(), directive.path(),
						WitExportDirective.Backend.WASM_COMPONENT, members, members));
				continue;
			}
			out.add(form);
		}
		out.addAll(program);
		return out;
	}

	private static boolean references(LispVal form, String member) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					return namesRontolispMember(sym.name(), member);
				}
				case LispCons cons -> {
					if (references(cons.car(), member)) {
						return true;
					}
					form = cons.cdr();
				}
				default -> {
					return false;
				}
			}
		}
	}

	// Whether the form mentions cl:sleep, in either source spelling (bare or cl:sleep --
	// this scan runs before PackageResolver, so it normalizes itself). A #'sleep counts:
	// (function sleep) contains the symbol, and its wrapper body compiles through the
	// same lowering.
	private static boolean referencesSleep(LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					if (LispNames.SLEEP.equals(sym.name())) {
						return true;
					}
					PackageRegistry.QualifiedName qn = sym.qualifiedName();
					return qn != null && LispNames.CL_PKG.equals(qn.pkg()) && LispNames.SLEEP.equals(qn.member());
				}
				case LispCons cons -> {
					if (referencesSleep(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				default -> {
					return false;
				}
			}
		}
	}

	// Whether the symbol names the given rontolisp-package member, in any source
	// spelling (rontolisp:wait-for, rl:wait-for, rontolisp::wait-for): this scan runs
	// before PackageResolver normalizes the program, so it must normalize itself --
	// splitQualified resolves the built-in nicknames.
	private static boolean namesRontolispMember(String symbolName, String member) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && member.equals(qn.member());
	}

	// A defun head in any source spelling: bare defun, cl:defun and
	// rontolisp:async-defun, the latter two normalized through splitQualified so the
	// built-in nicknames (rl:async-defun) and the :: spelling count too.
	private static boolean isDefunHead(String name) {
		if (LispNames.DEFUN.equals(name)) {
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		return qn != null && ((LispNames.CL_PKG.equals(qn.pkg()) && LispNames.DEFUN.equals(qn.member()))
				|| (LispNames.RONTOLISP_PKG.equals(qn.pkg()) && LispNames.ASYNC_DEFUN.equals(qn.member())));
	}

	// Whether the user program already defines rontolisp:wait-for (a defun of it), so
	// the splice does not collide with it -- the dedup guard every library splice
	// carries.
	private static boolean definesWaitFor(List<LispVal> program) {
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && isDefunHead(head.name())
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
					&& namesRontolispMember(name.name(), LispNames.WAIT_FOR)) {
				return true;
			}
		}
		return false;
	}

	private static void collectNames(@Nullable LispVal form, Set<String> names) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					names.add(sym.name());
					// The reader upcases user spellings while WIT member names are
					// lower-kebab:
					// record the lowercase twin too, so the member filter matches every
					// referenced binding (mirrors WitImportInliner.collectNames).
					names.add(sym.name().toLowerCase(java.util.Locale.ROOT));
					PackageRegistry.QualifiedName qn = sym.qualifiedName();
					if (qn != null) {
						names.add(qn.member());
						names.add(qn.member().toLowerCase(java.util.Locale.ROOT));
					}
				}
				case LispCons cons -> {
					collectNames(cons.car(), names);
					form = cons.cdr();
					continue;
				}
				case null, default -> {
				}
			}
			return;
		}
	}

	private static List<LispVal> forms() {
		List<LispVal> cached = forms;
		if (cached == null) {
			synchronized (WaitForLibrary.class) {
				cached = forms;
				if (cached == null) {
					cached = List.copyOf(LispReader.readAllFromString(readResource("wait.lisp"), Features.INTERPRETER));
					forms = cached;
				}
			}
		}
		return cached;
	}

	private static String witText() {
		String cached = witText;
		if (cached == null) {
			synchronized (WaitForLibrary.class) {
				cached = witText;
				if (cached == null) {
					cached = readResource("clocks.wit");
					witText = cached;
				}
			}
		}
		return cached;
	}

	private static String readResource(String name) {
		try (InputStream in = WaitForLibrary.class.getResourceAsStream(name)) {
			if (in == null) {
				throw new IllegalStateException(name + " is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
