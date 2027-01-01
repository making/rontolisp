package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The {@code usocket} package (a usocket-compatible API shim over the
 * {@code rontolisp:tcp-*} built-ins), implemented once in rontolisp itself
 * ({@code usocket.lisp} on the classpath) so a single hand-written implementation runs on
 * every backend -- the {@code linalg}/{@code vec} pattern: plain {@code defun}s (keyword
 * parameters desugar through {@code LambdaLists}), no call-site rewriting. The four
 * {@code with-*} convenience macros are built-in {@code LispMacroExpander} expansions,
 * not library defuns. Its name service ({@code get-host-by-name} and the {@code ns-}
 * conditions) is {@code usocket-names.lisp}, apart: it asks the host's resolver, so the
 * compile path splices it only into a program that names one of them
 * ({@link #nameForms()}).
 *
 * <p>
 * Consumers:
 * <ul>
 * <li>the interpreter lazily evaluates {@link #forms()} and {@link #nameForms()} into the
 * global environment the first time a {@code usocket:}-qualified function or variable is
 * resolved (see {@code LispEvaluator});</li>
 * <li>the compile path ({@code RontoLispCli}, the web playground, and tests that drive
 * the compilers directly) calls {@link #process(List)} after user-macro expansion: when
 * the program references the {@code usocket} package (qualified anywhere, or bare
 * exported names while {@code (in-package usocket)} is in effect), the library
 * definitions are prepended;</li>
 * <li>the built-in ASDF system {@code "usocket"} ({@code BuiltinSystems}) splices
 * {@link #forms()} for {@code asdf:load-system}/{@code ql:quickload}/{@code :depends-on}
 * requests; {@link #process(List)} skips a program that already carries the definitions
 * (the dedup guard).</li>
 * </ul>
 */
public final class UsocketLibrary {

	@Nullable private static volatile List<LispVal> forms;

	@Nullable private static volatile List<LispVal> nameForms;

	/**
	 * The members {@code usocket-names.lisp} defines: a program naming one is spliced the
	 * name service, and no other is, since {@code get-host-by-name} asks the host's
	 * resolver, which a program carries on every target once it names it.
	 */
	private static final Set<String> NAME_MEMBERS = Set.of(LispNames.USOCKET_GET_HOST_BY_NAME,
			LispNames.USOCKET_HOST_OR_IP, "NS-CONDITION", "NS-ERROR", "NS-HOST-NOT-FOUND-ERROR");

	private UsocketLibrary() {
	}

	/**
	 * Returns the parsed library definitions (the {@code usocket:} defuns/defparameters
	 * and their {@code usocket::%usock-} helpers). The source is written in canonical
	 * shape (external single-colon public names, internal double-colon helpers, bare
	 * {@code cl} names), so it needs no package resolution and re-resolving it is a
	 * no-op. Parsed once and cached.
	 * @return the library forms
	 */
	public static List<LispVal> forms() {
		List<LispVal> cached = forms;
		if (cached == null) {
			synchronized (UsocketLibrary.class) {
				cached = forms;
				if (cached == null) {
					cached = List
						.copyOf(LispReader.readAllFromString(readSource("usocket.lisp"), Features.INTERPRETER));
					forms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * Returns the name service ({@code usocket-names.lisp}): {@code get-host-by-name}
	 * over the host's resolver and the {@code ns-} conditions, which the interpreter
	 * loads with {@link #forms()} and the compile path splices only into a program naming
	 * one of them. Parsed once and cached.
	 * @return the name service's forms
	 */
	public static List<LispVal> nameForms() {
		List<LispVal> cached = nameForms;
		if (cached == null) {
			synchronized (UsocketLibrary.class) {
				cached = nameForms;
				if (cached == null) {
					cached = List
						.copyOf(LispReader.readAllFromString(readSource("usocket-names.lisp"), Features.INTERPRETER));
					nameForms = cached;
				}
			}
		}
		return cached;
	}

	private static String readSource(String name) {
		try (InputStream in = UsocketLibrary.class.getResourceAsStream(name)) {
			if (in == null) {
				throw new IllegalStateException(name + " is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * Returns whether the given symbol name references the {@code usocket} package: any
	 * {@code usocket:}/{@code usocket::} qualified name.
	 * @param symbolName the symbol name as written
	 * @return {@code true} when the name is usocket-qualified
	 */
	public static boolean isUsocketQualified(String symbolName) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		return qn != null && LispNames.USOCKET_PKG.equals(qn.pkg());
	}

	/**
	 * The program with every {@code with-mapped-conditions} expanded, as soon as its own
	 * macros are: whether a program binds a handler is asked by the operator's name, of
	 * the whole program, and this one is a {@code handler-bind}.
	 * @param program the top-level forms (after user-macro expansion)
	 * @return the program, itself when it does not reference the {@code usocket} package
	 */
	public static List<LispVal> expandMappedConditions(List<LispVal> program) {
		return PackageReferences.possible(program, LispNames.USOCKET_PKG)
				? program.stream().map(UsocketLibrary::expandMappedConditions).toList() : program;
	}

	private static LispVal expandMappedConditions(LispVal form) {
		return CallSiteWalk.walk(form, (call, head) -> {
			PackageRegistry.QualifiedName name = head.qualifiedName();
			return name != null && LispNames.USOCKET_PKG.equals(name.pkg())
					&& LispNames.USOCKET_WITH_MAPPED_CONDITIONS.equals(name.member())
							? expandMappedConditions(LispMacroExpander.expandUsocketWithMappedConditions(call)) : null;
		});
	}

	/**
	 * The compile-path pre-pass: when the program references the {@code usocket} package
	 * (a {@code usocket:}/{@code usocket::} qualified symbol anywhere, or a bare exported
	 * name while {@code (in-package usocket)} is in effect), prepends the library
	 * definitions. A program that does not use usocket -- or that already carries the
	 * definitions because the {@code LoadInliner} satisfied a built-in-system request for
	 * {@code "usocket"} -- is returned unchanged.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @return the program with the usocket library spliced in when used
	 */
	public static List<LispVal> process(List<LispVal> program) {
		if (!PackageReferences.possible(program, LispNames.USOCKET_PKG)) {
			return program;
		}
		Walker walker = new Walker();
		for (LispVal form : program) {
			walker.trackTopLevelInPackage(form);
			walker.detect(form);
		}
		boolean library = walker.found
				&& !defines(program, PackageRegistry.qualify(LispNames.USOCKET_PKG, LispNames.USOCKET_SOCKET_CONNECT));
		boolean names = walker.names && !defines(program,
				PackageRegistry.qualify(LispNames.USOCKET_PKG, LispNames.USOCKET_GET_HOST_BY_NAME));
		if (!library && !names) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(library ? forms() : List.of());
		if (names) {
			out.addAll(nameForms());
		}
		out.addAll(program);
		return out;
	}

	/**
	 * Returns whether the program already contains a top-level {@code (defun NAME ...)}
	 * -- for {@code usocket:socket-connect}, the marker that the library was already
	 * spliced (by the {@code LoadInliner} built-in-system hook), so
	 * {@link #process(List)} must not prepend a second copy; for
	 * {@code usocket:get-host-by-name}, the name service's.
	 */
	private static boolean defines(List<LispVal> program, String qualified) {
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& LispNames.DEFUN.equals(op.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol defName && qualified.equals(defName.name())) {
				return true;
			}
		}
		return false;
	}

	private static final class Walker {

		private boolean found;

		private boolean names;

		private String currentPackage = LispNames.CL_USER_PKG;

		private void trackTopLevelInPackage(LispVal form) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& LispNames.IN_PACKAGE.equals(op.unqualifiedName()) && cons.cdr() instanceof LispCons argCell) {
				String name = switch (argCell.car()) {
					case LispSymbol sym -> sym.isKeyword() ? sym.name().substring(1) : sym.name();
					case LispString str -> str.value();
					default -> this.currentPackage;
				};
				this.currentPackage = PackageRegistry.canonicalBuiltinName(name);
			}
		}

		private void detect(LispVal form) {
			while (true) {
				if (this.found && this.names) {
					return;
				}
				switch (form) {
					case LispSymbol sym -> {
						PackageRegistry.QualifiedName qn = sym.qualifiedName();
						if (qn != null && LispNames.USOCKET_PKG.equals(qn.pkg())) {
							this.found = true;
							this.names |= NAME_MEMBERS.contains(qn.member());
						}
						else if (LispNames.USOCKET_PKG.equals(this.currentPackage)) {
							// a bare name, upcased only where usocket is the package
							String bare = sym.name().toUpperCase(java.util.Locale.ROOT);
							if (PackageRegistry.usocketExportedNames().contains(bare)) {
								this.found = true;
								this.names |= NAME_MEMBERS.contains(bare);
							}
						}
					}
					case LispCons cons -> {
						detect(cons.car());
						form = cons.cdr();
						continue;
					}
					default -> {
					}
				}
				return;
			}
		}

	}

}
