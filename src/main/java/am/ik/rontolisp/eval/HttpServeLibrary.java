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
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * "Serve this application on the target's native inbound transport"
 * ({@code http-serve.lisp}): {@code rontolisp::%http-serve} and
 * {@code rontolisp::%http-serve-stop}, the transport legs written once for every adapter
 * that offers them -- the {@code clack-handler-rontolisp} shim's {@code run}/{@code stop}
 * and the Clojure front end's {@code ring.adapter.rontolisp/run-server}
 * ({@code .kb/clack.md}, "Transport selection").
 *
 * <p>
 * The source branches on reader features, so it is read with the TARGET's features, like
 * a shim ({@link ShimLibraries#forms}): a socket server on the interpreter and the JVM,
 * the Servlet registration under {@code #+rontolisp-servlet}, the
 * {@code rontolisp:http-handler} directive on WASI WASM, the reactor store and marker
 * under {@code #+rontolisp-reactor}. Consumers:
 * <ul>
 * <li>the interpreter loads {@link #forms(Features)} with its own features on the first
 * resolution of one of the library's functions ({@link #isServeFunction}), ahead of the
 * broader {@code RONTOLISP::%HTTP-} hook that loads {@code http-server.lisp};</li>
 * <li>the compile path calls {@link #process(List, Features)} first in
 * {@code CompileFrontend.expand}, BEFORE every pass that reads what a leg contains: the
 * {@code http-handler} directive detection and splice ({@code HttpHandlerInliner},
 * {@code HttpLibrary}), the reactor marker ({@code HttpReactorInliner}) and the
 * {@code :raw-body} mode scan.</li>
 * </ul>
 */
public final class HttpServeLibrary {

	/** The serve entry point: {@code (app port address join)}. */
	public static final String SERVE = "RONTOLISP::%HTTP-SERVE";

	/** The stop entry point: {@code (server)}. */
	public static final String STOP = "RONTOLISP::%HTTP-SERVE-STOP";

	/** The two-step serve's first: {@code (app port address)}, the server at once. */
	public static final String BEGIN = "RONTOLISP::%HTTP-SERVE-BEGIN";

	/** The two-step serve's second: {@code (server)}, answering once it has stopped. */
	public static final String RUN = "RONTOLISP::%HTTP-SERVE-RUN";

	/** The port a begun server bound: {@code (server)}. */
	public static final String PORT = "RONTOLISP::%HTTP-SERVE-PORT";

	/**
	 * The octets of the address a begun server's socket is bound to, nil where the host
	 * owns the socket: {@code (server)}.
	 */
	public static final String ADDRESS = "RONTOLISP::%HTTP-SERVE-ADDRESS";

	/**
	 * A request's fields as they were sent: {@code (env responder)}, a pair for each
	 * value of a field sent more than once.
	 */
	public static final String FIELDS = "RONTOLISP::%HTTP-SERVE-FIELDS";

	/**
	 * The feature the serving libraries are read with for a program that names
	 * {@link #FIELDS}: {@code http-serve.lisp} then has the function, and a one-stack
	 * transport keeps a request's fields apart in its environment. It is the library
	 * read's alone -- no target has it and no program's {@code *features*} lists it -- so
	 * every other served program is built as before; the interpreter reads the library
	 * with it.
	 */
	public static final String FIELDS_APART = "rontolisp-fields-apart";

	/**
	 * The feature the serving libraries are read with for a program that names
	 * {@link #ADDRESS}, as {@link #FIELDS_APART} for {@link #FIELDS}: no other served
	 * program carries the function or a {@code --native} module's import of it.
	 */
	public static final String ADDRESS_ASKED = "rontolisp-serve-address";

	private static final Set<String> ENTRY_POINTS = Set.of(SERVE, STOP, BEGIN, RUN, PORT, ADDRESS, FIELDS);

	private static final Map<String, List<LispVal>> FORMS = new ConcurrentHashMap<>();

	private HttpServeLibrary() {
	}

	/**
	 * Returns the library definitions read with the given features. The source is written
	 * in canonical shape (internal double-colon names, bare {@code cl} names), so it
	 * needs no package resolution. Parsed once per feature set.
	 * @param features the target's reader features
	 * @return the library forms
	 */
	public static List<LispVal> forms(Features features) {
		return FORMS.computeIfAbsent(String.join(",", features.names()),
				ignored -> List.copyOf(LispReader.readAllFromString(readSource(), features)));
	}

	private static String readSource() {
		try (InputStream in = HttpServeLibrary.class.getResourceAsStream("http-serve.lisp")) {
			if (in == null) {
				throw new IllegalStateException("http-serve.lisp is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * Returns whether the name is one of the entry points the interpreter loads the
	 * library for.
	 * @param symbolName the symbol name, in its canonical spelling
	 * @return {@code true} for {@link #SERVE}, {@link #STOP} and the two-step serve's
	 * {@link #BEGIN}, {@link #RUN}, {@link #PORT}, {@link #ADDRESS} and {@link #FIELDS}
	 */
	public static boolean isServeFunction(String symbolName) {
		return ENTRY_POINTS.contains(symbolName);
	}

	/**
	 * The features the serving libraries ({@code http-serve.lisp},
	 * {@code http-server.lisp}) are read with for a program: the target's,
	 * {@link #FIELDS_APART} where the program names {@link #FIELDS} and
	 * {@link #ADDRESS_ASKED} where it names {@link #ADDRESS}. Asked before the library is
	 * spliced, whose own definitions name them.
	 * @param program the top-level forms, the library not yet among them
	 * @param features the target's reader features
	 * @return the features to read the serving libraries with
	 */
	public static Features serving(List<LispVal> program, Features features) {
		boolean fields = false;
		boolean address = false;
		for (LispVal form : program) {
			fields = fields || names(form, FIELDS);
			address = address || names(form, ADDRESS);
		}
		List<String> extra = new ArrayList<>();
		if (fields) {
			extra.add(FIELDS_APART);
		}
		if (address) {
			extra.add(ADDRESS_ASKED);
		}
		return extra.isEmpty() ? features : features.with(extra);
	}

	private static boolean names(LispVal form, String name) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (names(cons.car(), name)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && name.equals(symbol.name());
	}

	/**
	 * The compile-path pre-pass: prepends the library, read with the target's features,
	 * when the program names one of its entry points and defines neither. Any other
	 * program is returned unchanged.
	 * @param program the top-level forms
	 * @param features the target's reader features
	 * @return the program with the library spliced in when used
	 */
	public static List<LispVal> process(List<LispVal> program, Features features) {
		Set<String> defined = new HashSet<>();
		boolean referenced = false;
		for (LispVal form : program) {
			String name = definedName(form);
			if (name != null) {
				defined.add(name);
			}
			referenced = referenced || references(form);
		}
		if (!referenced || defined.contains(SERVE) || defined.contains(STOP) || defined.contains(BEGIN)) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(forms(features));
		out.addAll(program);
		return out;
	}

	private static @Nullable String definedName(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op && "DEFUN".equals(op.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
			return name.name();
		}
		return null;
	}

	private static boolean references(LispVal form) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (references(cons.car())) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && isServeFunction(symbol.name());
	}

}
