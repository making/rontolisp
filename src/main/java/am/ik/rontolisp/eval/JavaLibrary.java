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
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The run-time half of the EXPERIMENTAL front end for a subset of the Java language
 * ({@code java.lisp} on the classpath): the condition a thrown object travels in, the
 * text of a number and of a value, {@code Object}'s methods over the values no class of
 * the program answers for, and the collection helpers. It is Common Lisp source like
 * every other shipped library, so no backend learns a Java name
 * ({@code .kb/java-frontend.md}).
 *
 * <p>
 * Consumers, the {@link StarlarkLibrary} shape:
 * <ul>
 * <li>the interpreter evaluates {@link #forms()} into the global environment the first
 * time one of the {@code rontolisp::%java-} functions is resolved
 * ({@code LispEvaluator#resolveFunction});</li>
 * <li>the compile path calls {@link #process(List, Features)} inside
 * {@code CompileFrontend.expand}: a program that references one of the functions -- only
 * a lowered Java program does -- gets the definitions prepended, and
 * {@link LibraryDefunPruner} drops the ones it does not reach.</li>
 * </ul>
 */
public final class JavaLibrary {

	private static final String NAME_PREFIX = "%JAVA-";

	/**
	 * The targets the library has a variant for: the thread functions and a thread's wait
	 * for a socket differ, under the same names.
	 */
	private enum Variant {

		/** A target with threads: the interpreter. */
		HOST(Features.INTERPRETER),

		/** A target with threads: the JVM backend. */
		HOST_JVM(Features.JVM),

		/** One stack, nothing of the host's to wait for but the time: Preview 1. */
		ONE_STACK(Features.WASM),

		/**
		 * One stack under the {@code --native} runner, whose sockets a thread waits for
		 * among the others: Preview 1's otherwise.
		 */
		NATIVE(Features.WASM.with(List.of(Features.NATIVE))),

		/** One stack under a host with timers, replies and tasks of its own. */
		COMPONENT(Features.WASM.with(List.of(Features.COMPONENT))),

		/**
		 * One stack a host calls and nothing of the host's to wait for: a
		 * {@code --no-wasi} module, whose clock moves between the host's calls alone, so
		 * a wait for a time no thread can end is refused by name.
		 */
		REACTOR(Features.WASM_REACTOR),

		/**
		 * One stack a host calls and waits for ({@code --host-timer}): a wait for a time
		 * is the host's timer, and a request's call with nothing to do idles in the host,
		 * which calls the program for other requests meanwhile.
		 */
		HOST_TIMER(Features.WASM_REACTOR.with(List.of(Features.HOST_TIMER))),

		/**
		 * A reactor whose sockets are its host's ({@code --host-sockets}): a thread waits
		 * for a socket among the others, as under the {@code --native} runner, and where
		 * none can go on the wait is the host's.
		 */
		REACTOR_SOCKETS(Features.WASM_REACTOR.with(List.of(Features.HOST_SOCKETS))),

		/**
		 * A reactor of both: where no thread can go on and one waits for a socket, the
		 * call waits in the host's sockets, for the soonest time a thread waits for at
		 * most, and idles otherwise.
		 */
		HOST_TIMER_SOCKETS(Features.WASM_REACTOR.with(List.of(Features.HOST_TIMER, Features.HOST_SOCKETS))),

		/**
		 * One stack and one thread ({@code --optimize=closed}): a thread started runs to
		 * its end where the thread running waits or ends, and nothing is suspended.
		 */
		ONE_THREAD(Features.WASM.with(List.of(Features.ONE_THREAD))),

		/**
		 * A component of one thread: a thread runs to its end as on
		 * {@link #ONE_THREAD}'s, and what waits with no thread on the stack -- a request
		 * another answers, a task of a later time -- is the host's to wake, as on
		 * {@link #COMPONENT}'s.
		 */
		COMPONENT_ONE_THREAD(Features.WASM.with(List.of(Features.COMPONENT, Features.ONE_THREAD))),

		/** A reactor of one thread: its requests run on the host's call. */
		REACTOR_ONE_THREAD(Features.WASM_REACTOR.with(List.of(Features.ONE_THREAD)));

		private final Features features;

		/**
		 * The forms read so far, by the features they were read with beside the target's.
		 */
		private final Map<List<String>, List<LispVal>> read = new ConcurrentHashMap<>();

		Variant(Features features) {
			this.features = features;
		}

		static Variant of(Features target) {
			if (!target.contains("rontolisp-wasm")) {
				return target.contains("rontolisp-jvm") ? HOST_JVM : HOST;
			}
			if (target.contains(Features.ONE_THREAD)) {
				return target.contains("rontolisp-reactor") ? REACTOR_ONE_THREAD
						: target.contains(Features.COMPONENT) ? COMPONENT_ONE_THREAD : ONE_THREAD;
			}
			if (target.contains(Features.HOST_TIMER)) {
				return target.contains(Features.HOST_SOCKETS) ? HOST_TIMER_SOCKETS : HOST_TIMER;
			}
			if (target.contains("rontolisp-reactor")) {
				return target.contains(Features.HOST_SOCKETS) ? REACTOR_SOCKETS : REACTOR;
			}
			if (target.contains(Features.COMPONENT)) {
				return COMPONENT;
			}
			return target.contains(Features.NATIVE) ? NATIVE : ONE_STACK;
		}

		/**
		 * The feature a program that names a thread's group reads java.lisp with: the run
		 * time's group table and the main thread's dispatcher are lowered only then.
		 */
		private static final String GROUPS_FEATURE = "rontolisp-java-groups";

		/**
		 * The feature a {@code --native} program that starts a server reads java.lisp
		 * with: in a socket wait the scheduler's look takes a request and the socket
		 * poller hands over to the server poller once no socket is waited for, so a
		 * thread turning in a loop keeps taking requests after a socket wait. Other
		 * programs keep the socket wait's plain look and end
		 * ({@code .kb/java-frontend.md}, "A reply waited for among the threads on
		 * --native").
		 */
		private static final String SERVED_FEATURE = "rontolisp-java-served";

		/**
		 * The feature a component of more than one thread reads java.lisp with when the
		 * timer it may call is spliced ({@link WaitForLibrary}):
		 * {@code %java-thread-nap}, the only function of the library that calls
		 * {@code rontolisp:wait-for} outside a one-thread target, is defined only then --
		 * a program that cannot reach it is not warned of an undefined {@code wait-for}
		 * and carries none of its code.
		 */
		private static final String WAIT_FEATURE = "rontolisp-java-wait";

		/**
		 * The feature a WASM module whose program is Java alone reads java.lisp with: it
		 * signals the raw failures of its code itself
		 * ({@link LispNames#RAW_FAILURE_INTERNAL}), so the report of an uncaught error
		 * reads no failure of the host's off its text.
		 */
		private static final String ALONE_FEATURE = "rontolisp-java-alone";

		/**
		 * The feature a program that enters a monitor reads java.lisp with. A WASM module
		 * enters those a thread can find held or something asks for, and most enter none:
		 * its threads then have no record of what they hold, and a wait gives nothing up.
		 */
		private static final String MONITORS_FEATURE = "rontolisp-java-monitors";

		/**
		 * The feature a program that may give an array of {@code short} its class reads
		 * java.lisp with: such an array's vector has no place for it, and the run time
		 * keeps those arrays beside.
		 */
		private static final String SHORTS_FEATURE = "rontolisp-java-shorts";

		/**
		 * The feature a program that defines {@link #STRUCTURE_NAME} itself reads
		 * java.lisp with.
		 */
		private static final String NAMED_FEATURE = "rontolisp-java-named";

		List<LispVal> forms(boolean groups, boolean served) {
			return forms(groups, served, false, false, true, true, false);
		}

		/**
		 * The forms of the variant.
		 * @param groups whether a thread of the program can have a group of its own
		 * @param served whether the program starts a server
		 * @param timer whether the program of a component of more than one thread may
		 * call {@code rontolisp:wait-for} through {@code %java-thread-nap}: one that
		 * sleeps or starts threads beside a server or a host wait
		 * @param alone whether the program signals the raw failures of its module itself
		 * @param monitors whether the program enters a monitor
		 * @param shorts whether the program may give an array of {@code short} its class
		 * @param named whether the program names its structures itself
		 * @return the forms, read once
		 */
		List<LispVal> forms(boolean groups, boolean served, boolean timer, boolean alone, boolean monitors,
				boolean shorts, boolean named) {
			List<String> uses = new ArrayList<>();
			if (monitors || this == HOST || this == HOST_JVM) {
				uses.add(MONITORS_FEATURE);
			}
			if (groups) {
				uses.add(GROUPS_FEATURE);
			}
			if (served && this == NATIVE) {
				uses.add(SERVED_FEATURE);
			}
			if (timer && this == COMPONENT) {
				uses.add(WAIT_FEATURE);
			}
			if (alone) {
				uses.add(ALONE_FEATURE);
			}
			if (shorts) {
				uses.add(SHORTS_FEATURE);
			}
			if (named) {
				uses.add(NAMED_FEATURE);
			}
			return this.read.computeIfAbsent(List.copyOf(uses),
					key -> List.copyOf(LispReader.readAllFromString(readSource(), this.features.with(key))));
		}

	}

	@Nullable private static volatile Set<String> functionNames;

	private JavaLibrary() {
	}

	/**
	 * Returns the parsed library definitions for a target that has threads: the
	 * interpreter and the JVM. The source is written in canonical shape (internal
	 * double-colon {@code rontolisp::} helpers, bare {@code cl} names), so it needs no
	 * package resolution. Parsed once and cached.
	 * @return the library forms
	 * @see #forms(Features)
	 */
	public static List<LispVal> forms() {
		return Variant.HOST.forms(true, false);
	}

	/**
	 * Returns the parsed library definitions for a target. The variants differ in the
	 * thread functions alone, under the same names: a thread is the host's where the
	 * target has threads; where it has one stack a thread is a body suspended and
	 * resumed, and what gives the threads their turns is the program's own loop, or under
	 * a component the host's events ({@code .kb/java-frontend.md}, "Threads"); a
	 * {@code --native} module's loop also waits in its runner for the sockets its threads
	 * wait for ("java.net.Socket and ServerSocket").
	 * @param target the features of the target the program is compiled for
	 * @return the library forms
	 */
	public static List<LispVal> forms(Features target) {
		return Variant.of(target).forms(false, false);
	}

	/**
	 * The definition of one of the library's functions for a target.
	 * @param name the function's name
	 * @param target the features of the target the program is compiled for
	 * @return the form defining it
	 */
	static LispVal definition(String name, Features target) {
		for (LispVal form : forms(target)) {
			if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol defined && defined.name().equals(name)) {
				return form;
			}
		}
		throw new IllegalStateException("java.lisp defines no " + name + " for " + target);
	}

	/**
	 * The definitions of every variant: every name the library can define.
	 * @return the forms of the variants, one after the other
	 */
	public static List<LispVal> everyVariantForms() {
		List<LispVal> all = new ArrayList<>();
		for (Variant variant : Variant.values()) {
			all.addAll(variant.forms(false, false));
			all.addAll(variant.forms(true, false));
			all.addAll(variant.forms(false, true));
			all.addAll(variant.forms(true, true));
			all.addAll(variant.forms(false, false, false, false, false, false, false));
		}
		// The definitions a component of more than one thread reads only with the timer.
		all.addAll(Variant.COMPONENT.forms(false, false, true, false, true, true, false));
		all.addAll(Variant.COMPONENT.forms(true, false, true, false, true, true, false));
		return all;
	}

	private static String readSource() {
		try (InputStream in = JavaLibrary.class.getResourceAsStream("java.lisp")) {
			if (in == null) {
				throw new IllegalStateException("java.lisp is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * Returns whether the name is one of the functions {@code java.lisp} defines.
	 * @param symbolName the symbol name, in its canonical spelling
	 * @return {@code true} when the library defines the function
	 */
	public static boolean isJavaFunction(String symbolName) {
		return mayDefine(symbolName) && functionNames().contains(symbolName);
	}

	/**
	 * Whether the name can be one the library defines, answered from its spelling alone:
	 * every definition is a {@code rontolisp} {@code %java-} name. The interpreter asks
	 * {@link #isJavaFunction} for every function name it resolves for the first time and
	 * the compile path for every symbol of a program, so any other name must not read the
	 * library ({@code .kb/source-language.md}, "The run-time libraries' name gate").
	 * @param symbolName the symbol name, in its canonical spelling
	 * @return {@code false} when the library cannot define the name
	 */
	static boolean mayDefine(String symbolName) {
		return symbolName.contains(NAME_PREFIX) && LispSymbol.memberName(symbolName).startsWith(NAME_PREFIX);
	}

	private static Set<String> functionNames() {
		Set<String> names = functionNames;
		if (names == null) {
			names = new HashSet<>();
			for (LispVal form : everyVariantForms()) {
				if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol name) {
					names.add(name.name());
				}
			}
			for (String name : names) {
				if (!mayDefine(name)) {
					throw new IllegalStateException("java.lisp defines " + name + ", which mayDefine refuses");
				}
			}
			functionNames = names;
		}
		return names;
	}

	/**
	 * The compile-path pre-pass: prepends the library definitions when the program
	 * references one of its functions. A program that does not is returned unchanged.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @param target the features of the target the program is compiled for
	 * @return the program with the library spliced in when used
	 */
	public static List<LispVal> process(List<LispVal> program, Features target) {
		boolean groups = usesGroups(program);
		boolean served = usesServed(program);
		// wait.lisp is spliced ahead of this pass (WaitForLibrary), a user defun stands
		// as it is: either way a timer exists for %java-thread-nap to call.
		boolean timer = Variant.of(target) == Variant.COMPONENT && definesWaitFor(program);
		boolean named = program.stream().anyMatch(JavaLibrary::namesStructures);
		for (LispVal form : program) {
			if (references(form)) {
				List<LispVal> out = new ArrayList<>(Variant.of(target)
					.forms(groups, served, timer, LispMacroExpander.signalsRawFailures(program),
							entersMonitors(program), widensShorts(program), named));
				out.addAll(program);
				return out;
			}
		}
		return program;
	}

	// Whether the program defines rontolisp:wait-for (WaitForLibrary's splice, or the
	// program's own), so %java-thread-nap has a function to call.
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

	private static boolean isDefunHead(String name) {
		if (LispNames.DEFUN.equals(name)) {
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		return qn != null && ((LispNames.CL_PKG.equals(qn.pkg()) && LispNames.DEFUN.equals(qn.member()))
				|| (LispNames.RONTOLISP_PKG.equals(qn.pkg()) && LispNames.ASYNC_DEFUN.equals(qn.member())));
	}

	private static boolean namesRontolispMember(String symbolName, String member) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && member.equals(qn.member());
	}

	/**
	 * What the lowering of a program that names a thread's group calls to register its
	 * dispatch.
	 */
	private static final String REGISTER_DISPATCH = "RONTOLISP::%JAVA-REGISTER-DISPATCHER";

	/** Whether the lowered program names a thread's group. */
	private static boolean usesGroups(List<LispVal> program) {
		for (LispVal form : program) {
			if (names(form, Set.of(REGISTER_DISPATCH))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The function answering the name of an object's structure, which the lowering of a
	 * wasm module that is Java alone defines of the structures it has: the library's
	 * reads the tag of the object.
	 */
	private static final String STRUCTURE_NAME = "RONTOLISP::%JAVA-STRUCTURE-NAME";

	/** Whether a form of the lowered program defines {@link #STRUCTURE_NAME}. */
	private static boolean namesStructures(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && isDefunHead(head.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
				&& name.name().equals(STRUCTURE_NAME);
	}

	/** What a program that enters or passes a monitor, or asks who holds one, names. */
	private static final Set<String> MONITORS = Set.of("RONTOLISP::%JAVA-MONITOR-ENTER",
			"RONTOLISP::%JAVA-SUSPENDING-ENTER", "RONTOLISP::%JAVA-MONITOR-PASS", "RONTOLISP::%JAVA-MONITOR-HELD");

	/** Whether the lowered program enters or passes a monitor, or asks who holds one. */
	private static boolean entersMonitors(List<LispVal> program) {
		for (LispVal form : program) {
			if (names(form, MONITORS)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * What makes an array of a class known where the program runs, and the name of the
	 * class of an array of {@code short}, which a conversion of one spells.
	 */
	private static final Set<String> ARRAY_MAKER = Set.of("RONTOLISP::%JAVA-ARRAY-NEW");

	private static final String SHORTS = "[S";

	/**
	 * Whether the lowered program may give an array of {@code short} its class: it
	 * converts one to a wider type, its class among those it names, or makes arrays of a
	 * class it finds as it runs.
	 */
	private static boolean widensShorts(List<LispVal> program) {
		for (LispVal form : program) {
			if (names(form, ARRAY_MAKER) || spells(form, SHORTS)) {
				return true;
			}
		}
		return false;
	}

	private static boolean spells(LispVal form, String text) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (spells(cons.car(), text)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispString string && string.value().equals(text);
	}

	/** What a program that starts a server of {@code com.sun.net.httpserver} names. */
	private static final Set<String> SERVING = Set.of("RONTOLISP::%JAVA-HTTP-TURN");

	/** Whether the lowered program starts a server (the transport's turn names it). */
	private static boolean usesServed(List<LispVal> program) {
		for (LispVal form : program) {
			if (names(form, SERVING)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the program is one the library runs: it references one of the library's
	 * functions, as only a lowered Java program does. Such a program ends through the
	 * host's exit -- what its {@code main} left uncaught, {@code System.exit}, a wait
	 * refused by name -- so a reactor, which has no process, gives it the exit that ends
	 * the instance ({@link ExitLibrary}); and its code is written for Common Lisp's nil,
	 * which the scalar backend does not tell from 0 (the compile path's
	 * {@code CompileFrontend.Result#lowered}).
	 * @param program the top-level forms
	 * @return {@code true} when the program holds a call of the library
	 */
	public static boolean runs(List<LispVal> program) {
		for (LispVal form : program) {
			if (references(form)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The functions a lowered program calls whose wasm definitions reach {@code sleep}: a
	 * sleep and a wait, of a program that starts no thread and of one that does.
	 */
	private static final Set<String> SLEEPING = Set.of("RONTOLISP::%JAVA-THREAD-SLEEP", "RONTOLISP::%JAVA-MONITOR-WAIT",
			"RONTOLISP::%JAVA-SUSPENDING-SLEEP", "RONTOLISP::%JAVA-SUSPENDING-WAIT");

	/**
	 * Whether a lowered program can sleep through the library: a thread's sleep and a
	 * timed wait pass the time by {@code sleep} where the target has one stack. The
	 * library is spliced after the pass that binds {@code sleep} for a component
	 * ({@link WaitForLibrary}), so that pass asks here.
	 * @param program the top-level forms, before the library is spliced
	 * @return {@code true} when the program names one of those functions
	 */
	static boolean sleeps(List<LispVal> program) {
		for (LispVal form : program) {
			if (namesSleeping(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean namesSleeping(LispVal form) {
		return names(form, SLEEPING);
	}

	/** What {@code Thread.start()} is lowered over, on every target. */
	private static final Set<String> STARTING = Set.of("RONTOLISP::%JAVA-THREAD-START");

	/**
	 * What a lowered component program names when the host may have something for it
	 * while its threads go on: a server, a reply or a socket wait the host delivers.
	 */
	private static final Set<String> AWAITED = Set.of("RONTOLISP::%JAVA-HTTP-TURN", "RONTOLISP::%JAVA-HTTP-LAUNCHED",
			"RONTOLISP::%JAVA-HTTP-REPLY", "RONTOLISP::%JAVA-HTTP-EXCHANGE", "RONTOLISP::%JAVA-SUSPENDING-HTTP-REPLY",
			"RONTOLISP::%JAVA-SOCKET-CONNECT", "RONTOLISP::%JAVA-SOCKET-ACCEPT", "RONTOLISP::%JAVA-SOCKET-READ",
			"RONTOLISP::%JAVA-SUSPENDING-SOCKET-CONNECT", "RONTOLISP::%JAVA-SUSPENDING-SOCKET-ACCEPT",
			"RONTOLISP::%JAVA-SUSPENDING-SOCKET-READ");

	/**
	 * Whether a lowered component program can reach {@code %java-thread-nap}: a thread
	 * that goes on turning gives the host its turns through that timer while a server
	 * runs or a reply or socket wait is held ({@code %java-thread-pump}). The timer
	 * ({@link WaitForLibrary}) takes that call.
	 * @param program the top-level forms, before the library is spliced
	 * @return {@code true} when the program starts threads and names what the host awaits
	 */
	static boolean naps(List<LispVal> program) {
		if (!startsThreads(program)) {
			return false;
		}
		for (LispVal form : program) {
			if (names(form, AWAITED)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a lowered program can start a thread: its forms hold {@code Thread.start()}
	 * only when a call reaches it.
	 * @param program the top-level forms
	 * @return {@code true} when the program names the function a thread starts through
	 */
	static boolean startsThreads(List<LispVal> program) {
		for (LispVal form : program) {
			if (names(form, STARTING)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The prefix of what the library's file classes reach the host's file system through.
	 */
	private static final String FILES = "RONTOLISP::%JAVA-FILE-";

	/**
	 * Whether a lowered program can reach the host's file system: its forms call the
	 * run-time functions of {@code rontolisp.internal.Disk} only when a call of a file
	 * class reaches them, so a program computing paths alone does not.
	 * @param program the top-level forms
	 * @return {@code true} when the program names a function a file is reached through
	 */
	static boolean reachesFiles(List<LispVal> program) {
		for (LispVal form : program) {
			if (startsWith(form, FILES)) {
				return true;
			}
		}
		return false;
	}

	private static boolean startsWith(LispVal form, String prefix) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (startsWith(cons.car(), prefix)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && symbol.name().startsWith(prefix);
	}

	private static boolean names(LispVal form, Set<String> names) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (names(cons.car(), names)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && names.contains(symbol.name());
	}

	private static boolean references(LispVal form) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (references(cons.car())) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && isJavaFunction(symbol.name());
	}

}
