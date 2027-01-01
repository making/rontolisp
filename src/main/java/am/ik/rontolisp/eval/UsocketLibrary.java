package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
 * ({@link #nameForms()}). {@code wait-for-input} is {@code usocket-wait.lisp}, apart for
 * what asking a listener takes ({@link #waitForms()}). Its server ({@code socket-server}
 * and what a handler reads) is {@code usocket-server.lisp}, apart for the threads it may
 * start ({@link #serverForms(Features, boolean)}).
 *
 * <p>
 * Consumers:
 * <ul>
 * <li>the interpreter lazily evaluates {@link #forms()}, {@link #nameForms()} and
 * {@link #waitForms()} into the global environment the first time a
 * {@code usocket:}-qualified function or variable is resolved, and
 * {@link #serverForms(Features, boolean)} the first time one of the server's is (see
 * {@code LispEvaluator});</li>
 * <li>the compile path ({@code RontoLispCli}, the web playground, and tests that drive
 * the compilers directly) calls {@link #process(List, Features)} after user-macro
 * expansion: when the program references the {@code usocket} package (qualified anywhere,
 * or bare exported names while {@code (in-package usocket)} is in effect), the library
 * definitions are prepended;</li>
 * <li>the built-in ASDF system {@code "usocket"} ({@code BuiltinSystems}) splices
 * {@link #forms()} for {@code asdf:load-system}/{@code ql:quickload}/{@code :depends-on}
 * requests; {@link #process(List, Features)} skips a program that already carries the
 * definitions (the dedup guard). The system {@code "usocket-server"} is its two
 * dependencies: the server comes from the two consumers above, which see what the whole
 * program names.</li>
 * </ul>
 */
public final class UsocketLibrary {

	/**
	 * The members {@code usocket-names.lisp} defines: a program naming one is spliced the
	 * name service, and no other is, since {@code get-host-by-name} asks the host's
	 * resolver, which a program carries on every target once it names it.
	 */
	private static final Set<String> NAME_MEMBERS = Set.of(LispNames.USOCKET_GET_HOST_BY_NAME,
			LispNames.USOCKET_HOST_OR_IP, "NS-CONDITION", "NS-ERROR", "NS-HOST-NOT-FOUND-ERROR");

	/**
	 * The member {@code usocket-wait.lisp} defines: a program naming it is spliced the
	 * wait, and no other is, since it asks a listener for its connections, which changes
	 * the accept of a program on every target that has one.
	 */
	private static final Set<String> WAIT_MEMBERS = Set.of(LispNames.USOCKET_WAIT_FOR_INPUT);

	/**
	 * The members {@code usocket-server.lisp} defines: a program naming one is spliced
	 * the server, and no other is, since a server may start threads.
	 */
	private static final Set<String> SERVER_MEMBERS = Set.of(LispNames.USOCKET_SOCKET_SERVER,
			LispNames.USOCKET_REMOTE_HOST, LispNames.USOCKET_REMOTE_PORT, "*SERVER*",
			LispNames.USOCKET_DEFAULT_TCP_HANDLER, LispNames.USOCKET_ECHO_TCP_HANDLER);

	/**
	 * The features {@code usocket-server.lisp} is read with beside the target's. They are
	 * the library read's alone: no target has one and no program's {@code *features*}
	 * lists it. This one is for a program that carries the {@code bordeaux-threads} shim,
	 * whose threads its server's then are.
	 */
	private static final String BORDEAUX_THREADS = "rontolisp-bordeaux-threads";

	/**
	 * For a program that names {@code usocket:*remote-host*}: no other server asks for a
	 * connection's address, whose text and octets are 10 KB of wasm.
	 */
	private static final String REMOTE_HOST = "rontolisp-remote-host";

	/** For a program that names {@code usocket:*remote-port*}. */
	private static final String REMOTE_PORT = "rontolisp-remote-port";

	/** The files' forms, each file once per feature set it is read with. */
	private static final Map<String, List<LispVal>> FORMS = new ConcurrentHashMap<>();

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
		return read("usocket.lisp", Features.INTERPRETER);
	}

	/**
	 * Returns the name service ({@code usocket-names.lisp}): {@code get-host-by-name}
	 * over the host's resolver and the {@code ns-} conditions, which the interpreter
	 * loads with {@link #forms()} and the compile path splices only into a program naming
	 * one of them. Parsed once and cached.
	 * @return the name service's forms
	 */
	public static List<LispVal> nameForms() {
		return read("usocket-names.lisp", Features.INTERPRETER);
	}

	/**
	 * Returns {@code wait-for-input} ({@code usocket-wait.lisp}), which the interpreter
	 * loads with {@link #forms()} and the compile path splices only into a program naming
	 * it. Parsed once and cached.
	 * @return the wait's forms
	 */
	public static List<LispVal> waitForms() {
		return read("usocket-wait.lisp", Features.INTERPRETER);
	}

	/**
	 * Returns the server ({@code usocket-server.lisp}): {@code socket-server}, the
	 * variables its handlers read and the example handlers. Parsed once per feature set.
	 * @param features the target's reader features: a wasm module's server starts no
	 * thread
	 * @param bordeauxThreads whether the server's threads are those of the
	 * {@code bordeaux-threads} shim, which the program then carries, else of the built-in
	 * {@code rontolisp:make-thread}
	 * @return the server's forms
	 */
	public static List<LispVal> serverForms(Features features, boolean bordeauxThreads) {
		return serverForms(features, bordeauxThreads, SERVER_MEMBERS);
	}

	private static List<LispVal> serverForms(Features features, boolean bordeauxThreads, Set<String> named) {
		List<String> extra = new ArrayList<>();
		if (bordeauxThreads) {
			extra.add(BORDEAUX_THREADS);
		}
		if (named.contains(LispNames.USOCKET_REMOTE_HOST)) {
			extra.add(REMOTE_HOST);
		}
		if (named.contains(LispNames.USOCKET_REMOTE_PORT)) {
			extra.add(REMOTE_PORT);
		}
		return read("usocket-server.lisp", features.with(extra));
	}

	private static List<LispVal> read(String name, Features features) {
		return FORMS.computeIfAbsent(name + " " + String.join(",", features.names()),
				ignored -> List.copyOf(LispReader.readAllFromString(readSource(name), features)));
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
	 * Returns whether {@code usocket-server.lisp} defines the given name.
	 * @param symbolName the symbol name as written
	 * @return {@code true} for a {@code usocket}-qualified name of the server's
	 */
	static boolean isServerName(String symbolName) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		return qn != null && LispNames.USOCKET_PKG.equals(qn.pkg()) && SERVER_MEMBERS.contains(qn.member());
	}

	/**
	 * The compile-path pre-pass: when the program references the {@code usocket} package
	 * (a {@code usocket:}/{@code usocket::} qualified symbol anywhere, or a bare exported
	 * name while {@code (in-package usocket)} is in effect), prepends the library
	 * definitions. A program that does not use usocket -- or that already carries the
	 * definitions because the {@code LoadInliner} satisfied a built-in-system request for
	 * {@code "usocket"} -- is returned unchanged.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @param features the target's reader features, which the server is read with
	 * @return the program with the usocket library spliced in when used
	 */
	public static List<LispVal> process(List<LispVal> program, Features features) {
		if (!PackageReferences.possible(program, LispNames.USOCKET_PKG)) {
			return program;
		}
		Walker walker = new Walker();
		for (LispVal form : program) {
			walker.trackTopLevelInPackage(form);
			walker.detect(form);
		}
		boolean library = !walker.members.isEmpty()
				&& !defines(program, PackageRegistry.qualify(LispNames.USOCKET_PKG, LispNames.USOCKET_SOCKET_CONNECT));
		boolean names = !Collections.disjoint(walker.members, NAME_MEMBERS) && !defines(program,
				PackageRegistry.qualify(LispNames.USOCKET_PKG, LispNames.USOCKET_GET_HOST_BY_NAME));
		boolean wait = !Collections.disjoint(walker.members, WAIT_MEMBERS)
				&& !defines(program, PackageRegistry.qualify(LispNames.USOCKET_PKG, LispNames.USOCKET_WAIT_FOR_INPUT));
		boolean server = !Collections.disjoint(walker.members, SERVER_MEMBERS)
				&& !defines(program, PackageRegistry.qualify(LispNames.USOCKET_PKG, LispNames.USOCKET_SOCKET_SERVER));
		if (!library && !names && !wait && !server) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(library ? forms() : List.of());
		if (names) {
			out.addAll(nameForms());
		}
		if (wait) {
			out.addAll(waitForms());
		}
		if (server) {
			out.addAll(serverForms(features,
					defines(program, PackageRegistry.qualify(LispNames.BT2_PKG, LispNames.MAKE_THREAD)),
					walker.members));
		}
		out.addAll(program);
		return out;
	}

	/**
	 * Returns whether the program already contains a top-level {@code (defun NAME ...)}
	 * -- for {@code usocket:socket-connect}, the marker that the library was already
	 * spliced (by the {@code LoadInliner} built-in-system hook), so
	 * {@link #process(List, Features)} must not prepend a second copy; for
	 * {@code usocket:get-host-by-name}, {@code usocket:wait-for-input} and
	 * {@code usocket:socket-server}, that the program brings that part itself.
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

		/** The usocket members the program names. */
		private final Set<String> members = new HashSet<>();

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
				switch (form) {
					case LispSymbol sym -> {
						PackageRegistry.QualifiedName qn = sym.qualifiedName();
						if (qn != null && LispNames.USOCKET_PKG.equals(qn.pkg())) {
							this.members.add(qn.member());
						}
						else if (LispNames.USOCKET_PKG.equals(this.currentPackage)) {
							// a bare name, upcased only where usocket is the package
							String bare = sym.name().toUpperCase(java.util.Locale.ROOT);
							if (PackageRegistry.usocketExportedNames().contains(bare)) {
								this.members.add(bare);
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
