package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.HostSockets;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.compiler.WitImportDirective;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The WASM implementations of the {@code rontolisp:tcp-*} built-ins, two Lisp-source
 * providers of ONE dispatch layer, the second for two hosts:
 * <ul>
 * <li>{@code --component}: {@code sockets.lisp} over a wit-imported
 * {@code wasi:sockets/types@0.3.0} surface ({@code sockets.wit}). This library replaced
 * the hand-written {@code adapter-sockets.wat} -- a component tcp program is the base
 * variant plus one appended user import.</li>
 * <li>{@code --native}: {@code runner-sockets.lisp} over the runner's {@code rltcp}
 * imports ({@link #RUNNER_IMPORT_MODULE}; {@code rontolisp-native/runner/src/tcp.rs}),
 * which only the network runner answers -- the Preview 1 module of a native executable
 * has no socket import of its own, and every call blocks the module's one thread.</li>
 * <li>{@code --no-wasi --host-sockets}: the same file read with
 * {@link Features#HOST_SOCKETS}, over the {@link HostSockets#MODULE} imports the glue
 * {@code --emit-js-glue} writes answers over {@code connect()} of
 * {@code cloudflare:sockets}: a host that only connects, and that the module waits in
 * suspended (JSPI).</li>
 * </ul>
 * The interpreter and the JVM keep their {@code java.net.Socket} implementations; a plain
 * Preview 1 {@code .wasm} and a {@code --no-wasi} module without the flag keep the
 * call-time error (no host sockets).
 *
 * <p>
 * Both providers carry the {@code %io-*} dispatch defuns the WASM compiler's
 * socket-read/write rewrite targets ({@code read-line}/{@code read-byte}/
 * {@code read-char}/{@code write-line}/{@code write-byte}/{@code close} on a socket
 * handle consume the socket's stream instead of {@code fd_read}/{@code fd_write}), and
 * the {@code %...-future} internals the async-body promotion awaits -- real async
 * internals on the component, settled plain defuns on the runner. The rewrite picks its
 * target by call shape without knowing which provider it got, so the two define the same
 * names with the same shapes ({@code StdinLibraryTest} pins it).
 *
 * <p>
 * Like {@link HttpLibrary}, <strong>it lowers {@code sockets.lisp}'s own
 * {@code rontolisp:wit-import} directive ITSELF</strong> (calling
 * {@link WitImportDirective#lower}): {@code eval/WitImportInliner} has already run by the
 * time a library is spliced. {@code runner-sockets.lisp}'s {@code rontolisp:wasm-import}
 * directives are Preview 1 core imports the backend binds as they are.
 */
public final class SocketsLibrary {

	/**
	 * The runner's host module {@code runner-sockets.lisp} imports from
	 * ({@code rontolisp-native/runner/src/tcp.rs}): a module importing it starts with the
	 * network runner.
	 */
	public static final String RUNNER_IMPORT_MODULE = "rltcp";

	/**
	 * The prefix of the Java subset's socket functions ({@code java.lisp}), which a
	 * lowered program calls in its canonical spelling.
	 */
	private static final String JAVA_SOCKETS = "RONTOLISP::%JAVA-SOCKET-";

	/**
	 * The prefix of the Java subset's name functions ({@code java.lisp}), which a lowered
	 * program calls in its canonical spelling.
	 */
	private static final String JAVA_NAMES = "RONTOLISP::%JAVA-NAME-";

	/**
	 * The feature {@code sockets.lisp} is read with, beside the interpreter's, for a
	 * program that {@link TlsLibrary} gave the TLS client: a TLS socket's output waits
	 * before it goes out, which lets another task in, where every other program's is a
	 * plain call. The library read's alone: no target has it.
	 */
	private static final String TLS = "rontolisp-tls";

	/**
	 * The feature a provider is read with for a program that asks a listener for its
	 * connections ({@code usocket:wait-for-input}): on the component its accept takes the
	 * connection the asking took, where every other program's has none to take. The
	 * library read's alone, as {@link #TLS} is.
	 */
	private static final String PENDING = "rontolisp-tcp-pending";

	/**
	 * The feature {@code sockets.lisp} is read with, beside the interpreter's, for a
	 * program that can set a read or accept deadline ({@link #setsDeadline}): a deadline
	 * has no host knob, so {@code %sock-fill} and {@code %tcp-accept-f} race the read or
	 * the accept against a {@code wait-for} timer and withdraw the loser. The library
	 * read's alone, as {@link #TLS} is: no target has it.
	 */
	private static final String DEADLINE = "rontolisp-tcp-deadline";

	/**
	 * The Java subset's deadline setter ({@code rontolisp.internal.Sockets.deadline}).
	 */
	private static final String JAVA_SOCKET_DEADLINE = JAVA_SOCKETS + "DEADLINE";

	/** The Java subset's connect with a time limit. */
	private static final String JAVA_SOCKET_CONNECT = JAVA_SOCKETS + "CONNECT";

	/**
	 * The Java subset's connect with a time limit on a target whose threads take turns.
	 */
	private static final String JAVA_SUSPENDING_SOCKET_CONNECT = "RONTOLISP::%JAVA-SUSPENDING-SOCKET-CONNECT";

	/**
	 * The usocket member that sets and reads a read deadline ({@code :receive-timeout}).
	 */
	private static final String USOCKET_SOCKET_OPTION = "SOCKET-OPTION";

	/**
	 * The operators that can call a function under a name the compile does not read -- a
	 * symbol built or read at run time -- so a program naming one can reach a deadline
	 * setter no symbol of it names: the set {@code EvalReferences} counts as taking
	 * unseen text, and {@code eval}.
	 */
	private static final Set<String> CALLS_BY_NAME = Set.of(LispNames.EVAL, LispNames.LOAD, LispNames.READ,
			LispNames.READ_FROM_STRING, LispNames.READ_PRESERVING_WHITESPACE, LispNames.READ_DELIMITED_LIST,
			LispNames.INTERN, LispNames.FIND_SYMBOL, LispNames.MAKE_SYMBOL, LispNames.SYMBOL_CALL, LispNames.DO_SYMBOLS,
			LispNames.DO_EXTERNAL_SYMBOLS, LispNames.DO_ALL_SYMBOLS, LispNames.FIND_ALL_SYMBOLS, LispNames.APROPOS_LIST,
			LispNames.WITH_PACKAGE_ITERATOR);

	private static final List<String> RESOLVER_MEMBERS = List.of(LispNames.HOST_LOOKUP_INTERNAL,
			LispNames.HOST_NAME_OF_INTERNAL, LispNames.HOST_LOCAL_INTERNAL);

	/** The runner's imports only its resolver calls ({@code runner-sockets.lisp}). */
	private static final Set<String> RESOLVER_IMPORTS = Set.of("RONTOLISP::%RLTCP-LOOKUP", "RONTOLISP::%RLTCP-NAME-OF",
			"RONTOLISP::%RLTCP-HOST-NAME");

	/**
	 * The resolver of a served component that opens no socket: none, so that it imports
	 * nothing of {@code wasi:sockets}.
	 */
	private static final String UNSERVED_NAMES = """
			(defun rontolisp::%host-lookup (name)
			  "no name is looked up by a served component that opens no socket")
			(defun rontolisp::%host-name-of (octets) nil)
			(defun rontolisp::%host-local () "a component is told no name of its host")
			""";

	private static final List<String> TCP_MEMBERS = List.of(LispNames.TCP_CONNECT, LispNames.TCP_LISTEN,
			LispNames.TCP_ACCEPT, LispNames.TCP_LOCAL_PORT, LispNames.TCP_LOCAL_ADDRESS, LispNames.TCP_PEER_ADDRESS,
			LispNames.TCP_PEER_PORT, LispNames.TCP_SET_TIMEOUT);

	/** The providers' forms, each file once per feature set it is read with. */
	private static final Map<String, List<LispVal>> FORMS = new ConcurrentHashMap<>();

	private static volatile @Nullable String witText;

	private SocketsLibrary() {
	}

	/**
	 * The {@code --component} splice:
	 * {@link #process(List, WitExportDirective.Backend, boolean)} with no runner.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend) {
		return process(program, backend, false);
	}

	/**
	 * The compile-path splice: when a {@code --component} program, or the Preview 1
	 * module of a {@code --native} executable, references a {@code rontolisp:tcp-*}
	 * built-in (or the usocket package, whose shim rides them -- the usocket splice
	 * itself runs later in the pipeline, so its tcp references are not visible here),
	 * splice the target's provider: {@code sockets.lisp} (its {@code wit-import}
	 * directive already lowered) for the component, {@code runner-sockets.lisp} for the
	 * runner; the component's program then ends in a flush of every socket's buffered
	 * output. A no-op on every other backend and when the program does not touch sockets.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @param runnerHosted whether the module runs under the {@code --native} runner
	 * ({@code CompileFrontend.Options.runnerHosted()})
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend,
			boolean runnerHosted) {
		return process(program, backend, runnerHosted, false);
	}

	/**
	 * The compile-path splice for every target: the one above, and for a
	 * {@code --no-wasi} module whose sockets are its host's ({@code --host-sockets}) the
	 * runner's provider in its host's shape.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @param runnerHosted whether the module runs under the {@code --native} runner
	 * @param hostSockets whether the module is a {@code --no-wasi} core module compiled
	 * with {@code --host-sockets}
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend, boolean runnerHosted,
			boolean hostSockets) {
		return process(program, backend, runnerHosted, hostSockets, false);
	}

	/**
	 * The compile-path splice for every target, the host's resolver included
	 * ({@code rontolisp::%host-lookup}, {@code %host-name-of}, {@code %host-local}, and
	 * the Java subset's name functions over them): each provider defines it, and a
	 * component program that looks names up and opens no socket is spliced it alone --
	 * {@code sockets.lisp}'s {@code wasi:sockets/ip-name-lookup} directive and its three
	 * defuns, or, for a served component, the three answering that it has no resolver: a
	 * served component that imports {@code wasi:sockets} instantiates under
	 * {@code wasmtime serve} only with {@code -S cli=y}, which serving alone does not ask
	 * for.
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @param runnerHosted whether the module runs under the {@code --native} runner
	 * @param hostSockets whether the module is a {@code --no-wasi} core module compiled
	 * with {@code --host-sockets}
	 * @param serve whether the component serves ({@code wasi:http/handler})
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend, boolean runnerHosted,
			boolean hostSockets, boolean serve) {
		return process(program, backend, runnerHosted, hostSockets, serve, setsDeadline(program));
	}

	/**
	 * The compile-path splice of
	 * {@link #process(List, WitExportDirective.Backend, boolean, boolean, boolean)} with
	 * the deadline question answered by the caller, who holds the program's own forms
	 * before any library was spliced into them (a spliced library names the deadline
	 * setters itself).
	 * @param program the top-level forms
	 * @param backend the backend being compiled for
	 * @param runnerHosted whether the module runs under the {@code --native} runner
	 * @param hostSockets whether the module is a {@code --no-wasi} core module compiled
	 * with {@code --host-sockets}
	 * @param serve whether the component serves ({@code wasi:http/handler})
	 * @param deadline whether the program can set a socket deadline
	 * @return the program, spliced when applicable
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend, boolean runnerHosted,
			boolean hostSockets, boolean serve, boolean deadline) {
		boolean host = hostSockets && backend == WitExportDirective.Backend.WASM_GC;
		boolean runner = host || (runnerHosted && backend == WitExportDirective.Backend.WASM_GC);
		if (backend != WitExportDirective.Backend.WASM_COMPONENT && !runner) {
			return program;
		}
		boolean referenced = false;
		for (LispVal form : program) {
			// The host's provider carries the client tls built-ins too, so a program
			// naming only them needs it (the component's tls.lisp names tcp-connect
			// for the same effect).
			if (references(form) || (host && TlsLibrary.references(form))) {
				referenced = true;
				break;
			}
		}
		boolean names = false;
		for (LispVal form : program) {
			if (referencesNames(form)) {
				names = true;
				break;
			}
		}
		if ((!referenced && !names) || definesTcpConnect(program)) {
			return program;
		}
		List<String> extra = new ArrayList<>();
		if (referencesPending(program)) {
			extra.add(PENDING);
		}
		if (runner) {
			if (host) {
				extra.add(Features.HOST_SOCKETS);
			}
			List<LispVal> provider = read("runner-sockets.lisp",
					(host ? Features.WASM_REACTOR : Features.INTERPRETER).with(extra));
			List<LispVal> out = new ArrayList<>(names ? provider : withoutResolver(provider));
			out.addAll(program);
			return out;
		}
		if (!referenced) {
			List<LispVal> out = new ArrayList<>(serve ? unservedNames() : nameForms());
			out.addAll(program);
			return out;
		}
		if (program.stream().anyMatch(TlsLibrary::references)) {
			extra.add(TLS);
		}
		if (deadline) {
			extra.add(DEADLINE);
		}
		List<LispVal> provider = read("sockets.lisp", Features.INTERPRETER.with(extra));
		List<LispVal> sockForms = names ? provider : withoutResolver(provider);
		// The WIT member filter: every name a sockets.lisp defun mentions (the
		// WaitForLibrary derivation).
		Set<String> members = new HashSet<>();
		for (LispVal form : sockForms) {
			if (!WitImportDirective.isDirective(form)) {
				collectNames(form, members);
			}
		}
		List<LispVal> out = new ArrayList<>();
		for (LispVal form : sockForms) {
			if (WitImportDirective.isDirective(form)) {
				WitImportDirective.Directive directive = WitImportDirective.parse((LispCons) form);
				out.addAll(WitImportDirective.lower(directive, witText(), directive.path(),
						WitExportDirective.Backend.WASM_COMPONENT, members, members));
				continue;
			}
			out.add(form);
		}
		out.addAll(program);
		// A connected socket buffers its writes (sockets.lisp, "the output buffer"):
		// what a program wrote last and never flushed goes out when it ends.
		out.add(LispReader.readAllFromString("(rontolisp::%sock-flush-all)", Features.INTERPRETER).get(0));
		return out;
	}

	/**
	 * Whether a form names a {@code rontolisp:tcp-*} built-in, any usocket member or a
	 * socket function of the Java subset's run time -- {@code java.lisp}'s calls of the
	 * tcp built-ins are spliced after this pass, so a lowered Java program names them
	 * through its own calls: this splice's trigger, and {@link WaitForLibrary}'s too
	 * (sockets.lisp races its reads against a {@code wait-for} timer).
	 * @param form a top-level form
	 * @return whether it touches sockets
	 */
	static boolean references(LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					return namesTcp(sym.name());
				}
				case LispCons cons -> {
					if (references(cons.car())) {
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

	/**
	 * Whether a program can set a read or accept deadline on a socket, and so must carry
	 * the deadline races of {@code %sock-fill} and {@code %tcp-accept-f} (and
	 * {@code wait.lisp}): it names {@code rontolisp:tcp-set-timeout},
	 * {@code usocket:socket-option}, a client tls built-in (its handshake honours the
	 * deadline), the Java subset's {@code setSoTimeout} or a connect with a limit, as a
	 * function value or a quoted symbol too, or an operator that calls a function under a
	 * name built or read at run time. Asked of the program's OWN forms -- the built-in
	 * systems it loads are dropped ({@link BuiltinSystems#excludedFrom}), since the
	 * usocket shim's {@code (setf socket-option)} names {@code tcp-set-timeout} -- before
	 * any library is spliced into it, as the other splices ask their questions of
	 * {@code UsocketLibrary}'s {@code *remote-host*}. A program that does not is read
	 * without the race, the withdrawal and the timed-out texts.
	 * @param program the top-level forms
	 * @return whether it can set a deadline
	 */
	public static boolean setsDeadline(List<LispVal> program) {
		for (LispVal form : BuiltinSystems.excludedFrom(program)) {
			if (!usocketDefinition(form) && namesDeadlineSetter(form)) {
				return true;
			}
		}
		// the client tls built-ins (and the cl+ssl shim, a built-in system whose forms
		// mention tls-upgrade): tls-connect sets a handshake deadline and tls-upgrade
		// honours one
		return program.stream().anyMatch(TlsLibrary::references);
	}

	// Whether the top-level form defines a name of the usocket package: the shim's own
	// definitions, whose (setf socket-option) names tcp-set-timeout, however the shim
	// got into the program (spliced ahead of this pass or by a load).
	private static boolean usocketDefinition(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& cons.cdr() instanceof LispCons rest) {
			LispVal defined = rest.car();
			if (defined instanceof LispCons place && place.car() instanceof LispSymbol setf
					&& LispNames.SETF.equals(setf.name()) && place.cdr() instanceof LispCons named) {
				defined = named.car();
			}
			if (!(defined instanceof LispSymbol name)) {
				return false;
			}
			PackageRegistry.QualifiedName qn = name.qualifiedName();
			return qn != null && LispNames.USOCKET_PKG.equals(qn.pkg())
					&& (isDefunHead(head.name()) || LispNames.DEFPARAMETER.equals(head.name())
							|| LispNames.DEFVAR.equals(head.name()) || LispNames.DEFINE_CONDITION.equals(head.name()));
		}
		return false;
	}

	private static boolean namesDeadlineSetter(@Nullable LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					return namesDeadlineSetter(sym.name());
				}
				case LispCons cons -> {
					if (namesDeadlineSetter(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				case null, default -> {
					return false;
				}
			}
		}
	}

	// Whether the symbol can set a socket deadline: a rontolisp tcp built-in or internal,
	// a usocket member or a Java subset call (in any source spelling -- this scan runs
	// before PackageResolver), or an operator that calls a function by a name built at
	// run time, qualified or bare.
	private static boolean namesDeadlineSetter(String symbolName) {
		if (symbolName.equals(JAVA_SOCKET_DEADLINE) || symbolName.equals(JAVA_SOCKET_CONNECT)
				|| symbolName.equals(JAVA_SUSPENDING_SOCKET_CONNECT)) {
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		String member = qn == null ? symbolName : qn.member();
		if (qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg())
				&& (LispNames.TCP_SET_TIMEOUT.equals(member) || LispNames.TCP_CONNECT_SOCKET_INTERNAL.equals(member)
						|| "%TCP-CONNECT-SOCKET-F".equals(member) || "%SOCK-SET-DEADLINE".equals(member))) {
			return true;
		}
		if (qn != null && LispNames.USOCKET_PKG.equals(qn.pkg()) && USOCKET_SOCKET_OPTION.equals(member)) {
			return true;
		}
		return CALLS_BY_NAME.contains(member);
	}

	// Whether a form names usocket:wait-for-input in any source spelling, the bare one
	// too (as namesUsocketLookup's): the shim usocket-wait.lisp that UsocketLibrary
	// splices for it polls with sleep, which a component lowers to a wait-for the
	// program does not name (WaitForLibrary's question).
	static boolean namesWaitForInput(@Nullable LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(sym.name());
					return qn == null ? LispNames.USOCKET_WAIT_FOR_INPUT.equalsIgnoreCase(sym.name())
							: LispNames.USOCKET_PKG.equals(qn.pkg())
									&& LispNames.USOCKET_WAIT_FOR_INPUT.equals(qn.member());
				}
				case LispCons cons -> {
					if (namesWaitForInput(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				case null, default -> {
					return false;
				}
			}
		}
	}

	/**
	 * Whether a form names the host's resolver, a name function of the Java subset's run
	 * time or {@code usocket:get-host-by-name} ({@code java.lisp}'s and
	 * {@code usocket-names.lisp}'s calls of the resolver are spliced after this pass).
	 * @param form a top-level form
	 * @return whether it looks names up
	 */
	static boolean referencesNames(@Nullable LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					return namesResolver(sym.name()) || namesUsocketLookup(sym.name());
				}
				case LispCons cons -> {
					if (referencesNames(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				case null, default -> {
					return false;
				}
			}
		}
	}

	private static boolean namesResolver(String symbolName) {
		if (symbolName.startsWith(JAVA_NAMES)) {
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && RESOLVER_MEMBERS.contains(qn.member());
	}

	// usocket:get-host-by-name in any source spelling, the bare one too: this scan runs
	// before PackageResolver, so a consumer using the package names it bare (a
	// program's own function of that name costs it only the resolver's splice).
	private static boolean namesUsocketLookup(String symbolName) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		return qn == null ? LispNames.USOCKET_GET_HOST_BY_NAME.equalsIgnoreCase(symbolName)
				: LispNames.USOCKET_PKG.equals(qn.pkg()) && LispNames.USOCKET_GET_HOST_BY_NAME.equals(qn.member());
	}

	// Whether the program asks a listener for its connections: it names
	// usocket:wait-for-input in any source spelling, the bare one too (as
	// namesUsocketLookup's), or %tcp-pending itself.
	private static boolean referencesPending(List<LispVal> program) {
		for (LispVal form : program) {
			if (namesPending(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean namesPending(@Nullable LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					if (namesWaitForInput(sym)) {
						return true;
					}
					PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(sym.name());
					return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg())
							&& LispNames.TCP_PENDING_INTERNAL.equals(qn.member());
				}
				case LispCons cons -> {
					if (namesPending(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				case null, default -> {
					return false;
				}
			}
		}
	}

	// Whether the symbol names a rontolisp tcp built-in or ANY usocket-package member,
	// in any source spelling: this scan runs before PackageResolver normalizes the
	// program, so it must normalize itself -- splitQualified resolves the built-in
	// nicknames.
	private static boolean namesTcp(String symbolName) {
		if (symbolName.startsWith(JAVA_SOCKETS)) {
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		if (qn == null) {
			return false;
		}
		if (LispNames.USOCKET_PKG.equals(qn.pkg())) {
			return true;
		}
		return LispNames.RONTOLISP_PKG.equals(qn.pkg()) && TCP_MEMBERS.contains(qn.member());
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

	// Whether the user program already defines rontolisp:tcp-connect (a defun of it),
	// so the splice does not collide with it -- the dedup guard every library splice
	// carries.
	private static boolean definesTcpConnect(List<LispVal> program) {
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && isDefunHead(head.name())
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
				PackageRegistry.QualifiedName qn = name.qualifiedName();
				if (qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg())
						&& LispNames.TCP_CONNECT.equals(qn.member())) {
					return true;
				}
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

	/**
	 * A provider's forms without its resolver -- the three defuns and the runner's
	 * imports only they call -- for a program that looks no name up: the program-wide
	 * scans read the forms before the tree shaker drops what is not reached, so a socket
	 * program's module stays what it was.
	 */
	private static List<LispVal> withoutResolver(List<LispVal> forms) {
		List<LispVal> kept = new ArrayList<>();
		for (LispVal form : forms) {
			if (!(form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& resolverOnly(rest.car() instanceof LispCons quoted && quoted.cdr() instanceof LispCons named
							? named.car() : rest.car()))) {
				kept.add(form);
			}
		}
		return kept;
	}

	// Whether a defun's name, or a runner import's, is the resolver's alone.
	private static boolean resolverOnly(LispVal name) {
		return name instanceof LispSymbol symbol
				&& (namesResolver(symbol.name()) || RESOLVER_IMPORTS.contains(symbol.name()));
	}

	// sockets.lisp's resolver alone: its ip-name-lookup directive, lowered for the
	// members the three defuns name, and the defuns.
	private static List<LispVal> nameForms() {
		List<LispVal> defuns = new ArrayList<>();
		LispCons lookup = null;
		for (LispVal form : forms()) {
			if (WitImportDirective.isDirective(form)) {
				WitImportDirective.Directive directive = WitImportDirective.parse((LispCons) form);
				if (directive.iface().contains("ip-name-lookup")) {
					lookup = (LispCons) form;
				}
			}
			else if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && namesResolver(name.name())) {
				defuns.add(form);
			}
		}
		if (lookup == null) {
			throw new IllegalStateException("sockets.lisp imports no wasi:sockets/ip-name-lookup");
		}
		Set<String> members = new HashSet<>();
		for (LispVal form : defuns) {
			collectNames(form, members);
		}
		WitImportDirective.Directive directive = WitImportDirective.parse(lookup);
		List<LispVal> out = new ArrayList<>(WitImportDirective.lower(directive, witText(), directive.path(),
				WitExportDirective.Backend.WASM_COMPONENT, members, members));
		out.addAll(defuns);
		return out;
	}

	private static List<LispVal> unservedNames() {
		return LispReader.readAllFromString(UNSERVED_NAMES, Features.INTERPRETER);
	}

	private static List<LispVal> forms() {
		return read("sockets.lisp", Features.INTERPRETER);
	}

	// A provider's file, parsed once for each set of features a program reads it with.
	private static List<LispVal> read(String name, Features features) {
		return FORMS.computeIfAbsent(name + " " + String.join(",", features.names()),
				ignored -> List.copyOf(LispReader.readAllFromString(readResource(name), features)));
	}

	private static String witText() {
		String cached = witText;
		if (cached == null) {
			synchronized (SocketsLibrary.class) {
				cached = witText;
				if (cached == null) {
					cached = readResource("sockets.wit");
					witText = cached;
				}
			}
		}
		return cached;
	}

	private static String readResource(String name) {
		try (InputStream in = SocketsLibrary.class.getResourceAsStream(name)) {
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
