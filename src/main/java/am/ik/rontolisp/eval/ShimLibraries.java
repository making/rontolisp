package am.ik.rontolisp.eval;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The lite dependency-shim libraries behind the built-in ASDF systems that real
 * third-party libraries name in {@code :depends-on} clauses: {@code closer-mop} (no slot
 * metaobjects -- class introspection yields no slots), {@code flexi-streams} (a flexi
 * stream wrapper and in-memory octet streams over the UTF-8, Latin-1 and ASCII external
 * formats), {@code float-features} (wrappers over the IEEE 754 bit primitives) and
 * {@code trivial-gray-streams} (the Gray base classes + generics the {@code write-string}
 * built-in dispatches to for CLOS-instance streams). Each is a small canonical-shape
 * {@code .lisp} resource next to this class (the {@code usocket.lisp} pattern); the
 * packages are seeded in {@code PackageRegistry}.
 *
 * <p>
 * Besides whole shim systems, this class also substitutes LEAF MODULES -- individual
 * component files INSIDE a real third-party system whose contract with the rest of that
 * system is a few package-qualified functions. The jzon numeric leaves
 * ({@code eisel-lemire.lisp}/{@code ratio-to-double.lisp}/{@code schubfach.lisp}) are
 * replaced with shims over rontolisp's native float arithmetic and printer: the
 * originals' {@code #.}-generated power-of-ten tables reference a load-time special the
 * macro-time evaluator cannot see, and their u64/u128 bit algorithms are beyond the WASM
 * numeric model, so the real files are interpreter-only while the shims run on every
 * backend. Each shim carries the replaced file's {@code defpackage} (so the package
 * registers exactly as the original would) followed by canonical-shape qualified defuns;
 * both system loaders ({@code LispEvaluator.loadSystem} and
 * {@code cli.LoadInliner.spliceSystem}) consult {@link #leafModuleForms} before reading a
 * component file. Tradeoff: float text is rontolisp's cross-backend-identical shape, not
 * schubfach's shortest-round-trip string, and parsing extreme exponents is a few ulps off
 * eisel-lemire's exact rounding.
 *
 * <p>
 * ironclad's core carries one more leaf, for a different reason: the file is not
 * unportable, it is merely a CSPRNG the backends already provide. {@code
 * src/prng/prng.lisp} is the Fortuna generator plus seed-file plumbing over
 * {@code /dev/urandom}; the shim is real rather than a stub, drawing every byte from
 * {@code rontolisp:random-bytes} (which exists on all four backends), which is exactly
 * the entropy RSA key generation and the PSS salt consume. Its sibling {@code
 * src/public-key/public-key.lisp} used to be shimmed too, for a third motive again --
 * size of file -- and that shim was RETIRED when the real RSA stack came in: keeping a
 * verbatim copy of two converters beside the file that defines them is a redefinition
 * race, not a saving. See {@code .kb/asdf.md}.
 *
 * <p>
 * {@code swank} is the thin end of the same ladder: a shim system whose whole content is
 * {@code create-server} and {@code stop-server} over the interpreter's {@link SwankHost},
 * signalling in a compiled program. clack's {@code .asd} hard-depends on it, and the
 * alternative -- letting {@code ql:quickload} fetch SLIME -- ends in an unparseable
 * system definition rather than a clear message.
 *
 * <p>
 * A third, lighter form of substitution rewrites INDIVIDUAL FORMS of a real component and
 * leaves the rest of the file verbatim: {@link #rewriteComponentSource} hands uax-15's
 * table-building forms to {@link Uax15Tables}, which derives the same tables from the
 * same bundled Unicode data at compile time and emits them as data (and quri's
 * effective-TLD tables to {@link QuriEtldTables}).
 */
public final class ShimLibraries {

	/**
	 * Built-in system name (canonical lower-case coerce-name form -- a separate namespace
	 * from the upcase-canonical package names) to its classpath resource.
	 */
	private static final Map<String, String> RESOURCES = Map.ofEntries(Map.entry("closer-mop", "closer-mop.lisp"),
			Map.entry("flexi-streams", "flexi-streams.lisp"), Map.entry("float-features", "float-features.lisp"),
			Map.entry("trivial-gray-streams", "trivial-gray-streams.lisp"),
			Map.entry("bordeaux-threads", "bordeaux-threads.lisp"), Map.entry("babel", "babel.lisp"),
			Map.entry("swank", "swank.lisp"), Map.entry("trivial-cltl2", "trivial-cltl2.lisp"),
			// The mgl-pax package stub (trivial-utf-8's hard dependency, on the uuid /
			// mito path).
			Map.entry("mgl-pax-bootstrap", "mgl-pax-bootstrap.lisp"),
			// GC finalizers (dbd-postgres's dependency): no backend exposes GC hooks,
			// and CL guarantees finalizers nothing anyway -- finalize is a no-op
			// returning the object, so explicit dbi:disconnect stays the contract.
			Map.entry("trivial-garbage", "trivial-garbage.lisp"),
			// Client-side TLS (every CL HTTP client's dependency): the real library
			// is a CFFI binding to OpenSSL, unloadable here. make-ssl-client-stream
			// upgrades an already-connected stream over rontolisp:tls-upgrade; what
			// has no backing (client certificates, CA paths) signals.
			Map.entry("cl+ssl", "cl-ssl.lisp"),
			// The Clack handler backend (run/stop over the %http-server-* seam). Both
			// system spellings resolve to the ONE resource: the hyphenated name is the
			// ecosystem convention a user names directly, the dotted one is what lack's
			// find-package-or-load derives from the package name at clackup time.
			Map.entry(LispNames.CLACK_HANDLER_RONTOLISP_SYSTEM, "clack-handler-rontolisp.lisp"),
			Map.entry(LispNames.CLACK_HANDLER_RONTOLISP_DOTTED_SYSTEM, "clack-handler-rontolisp.lisp"),
			// The Clack handler backend that is a HOST-DRIVEN REACTOR on every
			// backend (a Cloudflare Worker, a browser page, a node or JVM
			// embedding): a JSON request string in, a JSON response string out.
			// Thin public names over the shared rontolisp::%http-reactor-*
			// transport (http-reactor.lisp, HttpReactorLibrary), which
			// :server :rontolisp's #+rontolisp-reactor leg rides too. Both
			// spellings again.
			Map.entry(LispNames.CLACK_HANDLER_REACTOR_SYSTEM, "clack-handler-reactor.lisp"),
			Map.entry(LispNames.CLACK_HANDLER_REACTOR_DOTTED_SYSTEM, "clack-handler-reactor.lisp"));

	/**
	 * Leaf-module substitutions: system name to (component file relative to the system's
	 * base directory, shim classpath resource). {@code tiny-routes/lite} is the one
	 * OPT-IN entry: the key is a system name that exists solely to carry this
	 * substitution (declared by the {@code tiny-routes-lite.asd} replacement, see
	 * {@link AsdOverrides}), so the full {@code tiny-routes} system keeps the real
	 * cl-ppcre-backed {@code path-template.lisp} and the user chooses the ppcre-free
	 * matcher by naming the lite system in their own source.
	 */
	private static final Map<String, Map<String, String>> LEAF_MODULES = Map.of("com.inuoe.jzon",
			Map.of("eisel-lemire.lisp", "jzon-eisel-lemire.lisp", "ratio-to-double.lisp", "jzon-ratio-to-double.lisp",
					"schubfach.lisp", "jzon-schubfach.lisp"),
			"ironclad/core", Map.of("src/prng/prng.lisp", "ironclad-prng.lisp"), "tiny-routes/lite",
			Map.of("src/middleware/path-template.lisp", "tiny-routes-lite-path-template.lisp"), "cffi",
			// The cffi-sys backend is a component that exists ONLY as a resource:
			// the replacement cffi.asd declares it (AsdOverrides) and upstream's
			// tree has no such file, so nothing on disk is edited to add it.
			// strings.lisp is the one portable file that cannot load -- it drives
			// babel's instantiate-concrete-mappings code generator, which the babel
			// shim does not have (.kb/cffi.md).
			Map.of("src/cffi-rontolisp.lisp", "cffi-rontolisp.lisp", "src/strings.lisp", "cffi-strings.lisp"));

	/**
	 * Systems rontolisp REFUSES to load, with the reason. A system naming one of these
	 * gets a message saying why instead of a download that ends in an unparseable
	 * definition or a half-loaded library -- the {@code swank} shim's motive, at the end
	 * of the ladder where even a stub would be a lie. Both loaders check the map before
	 * anything else.
	 */
	private static final Map<String, String> REFUSED = Map.of("cffi-libffi",
			"structures by value need no libffi here: rontolisp's cffi-sys backend passes "
					+ "and returns them through the foreign function API's own struct layout, "
					+ "so cffi:*foreign-structures-by-value* already works.");

	/**
	 * The system refused only on a host without what it runs: the groveller compiles a C
	 * program with the host's compiler, cffi-toolchain's {@code $CC} or else {@code cc}.
	 */
	private static final String GROVEL_SYSTEM = "cffi-grovel";

	/**
	 * The answer of {@link #groveller(Map)} for this process, valid once
	 * {@link #grovellerProbed}: the PATH is read once per run, at the first ask (not at
	 * class initialization, which a native image may do at build time).
	 */
	private static volatile @Nullable String grovellerRefusal;

	private static volatile boolean grovellerProbed;

	/**
	 * System pairs that must not be loaded into one program: both define the same
	 * packages, so whichever loads LAST silently redefines the other's functions --
	 * {@code tiny-routes/lite}'s ppcre-free matcher versus the full system's cl-ppcre
	 * one. Both loaders refuse the second load loudly instead (the lite system's whole
	 * contract is "matches identically or refuses loudly", and a program that wants both
	 * has its answer: load the full system only).
	 */
	private static final Map<String, String> CONFLICTS = Map.of("tiny-routes/lite", "tiny-routes", "tiny-routes",
			"tiny-routes/lite");

	private static final Map<String, List<LispVal>> CACHE = new ConcurrentHashMap<>();

	private ShimLibraries() {
	}

	/**
	 * Returns whether the named system is one of the dependency shims.
	 * @param name the system name (canonical lower-case)
	 * @return {@code true} when a shim satisfies it
	 */
	public static boolean isShim(String name) {
		return RESOURCES.containsKey(name);
	}

	/**
	 * Returns the system the named one must not be loaded alongside, or {@code null} when
	 * there is no such conflict. Both loaders check the answer against their
	 * loaded-systems set before loading {@code name} and refuse with a clear error -- see
	 * {@code CONFLICTS} for why redefinition is not an acceptable fallback.
	 * @param name the system name about to be loaded (canonical lower-case)
	 * @return the conflicting system's name, or {@code null}
	 */
	@Nullable public static String conflictingSystem(String name) {
		return CONFLICTS.get(name);
	}

	/**
	 * Returns why the named system is refused, or {@code null} when it is not one of the
	 * refused ones. See {@code REFUSED}; {@code cffi-grovel} is refused only where the
	 * host has no C compiler ({@link #groveller(Map)}).
	 * @param name the system name (canonical lower-case)
	 * @return the reason, or {@code null}
	 */
	@Nullable public static String refusalReason(String name) {
		if (GROVEL_SYSTEM.equals(name)) {
			if (!grovellerProbed) {
				grovellerRefusal = groveller(System.getenv());
				grovellerProbed = true;
			}
			return grovellerRefusal;
		}
		return REFUSED.get(name);
	}

	/**
	 * Returns why the named system is refused for a compile target: as
	 * {@link #refusalReason(String)}, and {@code cffi-grovel} on a WASM target before its
	 * build actions run -- a grovelled binding calls C through {@code ffi:}, which the
	 * WASM backends refuse anyway, and the build image reading with the target's features
	 * (no OS announced) would fail first, on something else.
	 * @param name the system name (canonical lower-case)
	 * @param target the features the compile path reads with
	 * @return the reason, or {@code null}
	 */
	@Nullable public static String refusalReason(String name, Features target) {
		if (GROVEL_SYSTEM.equals(name) && target.contains("rontolisp-wasm")) {
			return "a binding that grovels calls C through the ffi: package, which runs on the interpreter "
					+ "(java -jar, or the rontolisp binary) and in a compiled .class or .jar, not in a .wasm";
		}
		return refusalReason(name);
	}

	/**
	 * Why {@code cffi-grovel} cannot load in an environment, or {@code null} when it can:
	 * the compiler cffi-toolchain runs -- {@code CC}, else {@code cc} -- is a path to an
	 * executable or one on {@code PATH}.
	 * @param environment the process environment
	 * @return the refusal naming the missing compiler, or {@code null}
	 */
	static @Nullable String groveller(Map<String, String> environment) {
		String given = environment.get("CC");
		String compiler = given == null || given.isEmpty() ? "cc" : given;
		if (compiler.contains("/")) {
			if (Files.isExecutable(Path.of(compiler))) {
				return null;
			}
		}
		else {
			String path = environment.getOrDefault("PATH", "");
			for (String dir : path.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
				if (!dir.isEmpty() && Files.isExecutable(Path.of(dir, compiler))) {
					return null;
				}
			}
		}
		return "grovelling compiles and runs a C program to read the platform's headers, and the C compiler "
				+ "cffi-toolchain runs, " + compiler
				+ (compiler.contains("/") ? ", is not an executable file. " : ", is not on PATH. ")
				+ "Install one, or set CC to the compiler to run.";
	}

	/**
	 * Returns the parsed library definitions of the named shim system. The source is in
	 * canonical shape (qualified public names), so it needs no package resolution. Parsed
	 * once per feature set and cached.
	 *
	 * <p>
	 * The shim is read with the TARGET backend's features, not the interpreter's, so a
	 * {@code #+}/{@code #-} conditional in a shim source says what it means on the
	 * backend the program is being built for -- {@code bordeaux-threads}'
	 * {@code *supports-threads-p*} is the first such branch.
	 * @param name a name for which {@link #isShim} is true
	 * @param features the reader features of the target backend
	 * @return the library forms
	 */
	public static List<LispVal> forms(String name, Features features) {
		String resource = RESOURCES.get(name);
		if (resource == null) {
			throw new IllegalArgumentException("Not a shim system: " + name);
		}
		return CACHE.computeIfAbsent(name + "#" + String.join(",", features.names()), ignored -> {
			List<LispVal> parsed = LispReader.readAllFromString(readSource(resource), features);
			if ("trivial-gray-streams".equals(name)) {
				// The adapter's superclasses and delegation targets are rontolisp's
				// own Gray protocol: its definitions must precede the adapter's. The
				// protocol only -- the on-use dispatch defuns are spliced by
				// GrayStreamsLibrary.process exactly when a call-site rewrite
				// references them (%gray-listen-dispatch does not compile on Preview 1
				// WASM, and --no-prune compiles what nothing calls).
				List<LispVal> combined = new java.util.ArrayList<>(GrayStreamsLibrary.protocolForms());
				combined.addAll(parsed);
				return List.copyOf(combined);
			}
			return List.copyOf(parsed);
		});
	}

	/**
	 * Returns the parsed shim forms replacing the given component file of the named
	 * system, or {@code null} when the component is not substituted. The forms start with
	 * the replaced file's {@code defpackage} and must be resolved through the package
	 * resolver in order (like any loaded source), so the package registers before the
	 * dependent components resolve against it.
	 * @param systemName the ASDF system name (canonical lower-case)
	 * @param componentFile the component source file, relative to the system's base
	 * directory
	 * @param baseDir the system's base directory (a GENERATED component's data files
	 * resolve against it)
	 * @param loader the loader those data files are read through
	 * @return the shim forms, or {@code null} when the real file should be loaded
	 */
	@Nullable public static List<LispVal> leafModuleForms(String systemName, String componentFile, @Nullable String baseDir,
			SourceLoader loader) {
		if (ClUnicodeTables.SYSTEM.equals(systemName) && ClUnicodeTables.generates(componentFile)) {
			// Not a substitution but a GENERATION: the component does not exist in the
			// release at all, and the build system that would have written it is outside
			// the defsystem subset (see ClUnicodeTables).
			return ClUnicodeTables.forms(componentFile, baseDir, loader);
		}
		Map<String, String> modules = LEAF_MODULES.get(systemName);
		String resource = modules == null ? null : modules.get(componentFile);
		if (resource == null) {
			return null;
		}
		return CACHE.computeIfAbsent(resource,
				key -> List.copyOf(LispReader.readAllFromString(readSource(key), Features.INTERPRETER)));
	}

	/**
	 * Returns the source of the given component of the named system, REWRITTEN when the
	 * component is one whose load-time table building rontolisp derives at compile time
	 * instead ({@code uax-15}, see {@link Uax15Tables}) or defers to first read
	 * ({@code quri}, see {@link QuriEtldTables}). Unlike {@link #leafModuleForms}, which
	 * substitutes a whole component with canonical-shape forms, this rewrites the real
	 * source in place and hands it back to the caller's normal read: everything the
	 * rewrite does not touch stays verbatim upstream, and it keeps the package resolution
	 * a real component file gets.
	 * @param systemName the ASDF system name (canonical lower-case)
	 * @param componentFile the component source file, relative to the system's base
	 * directory
	 * @param source the real component source
	 * @param baseDir the system's base directory (bundled data files resolve against it)
	 * @param loader the loader those data files are read through
	 * @return the source to read, the given one when nothing is rewritten
	 */
	public static String rewriteComponentSource(String systemName, String componentFile, String source,
			@Nullable String baseDir, SourceLoader loader) {
		String rewritten = null;
		if (Uax15Tables.SYSTEM.equals(systemName)) {
			rewritten = Uax15Tables.rewrite(componentFile, source, baseDir, loader);
		}
		else if (QuriEtldTables.SYSTEM.equals(systemName)) {
			rewritten = QuriEtldTables.rewrite(componentFile, source, baseDir);
		}
		else if (NamedReadtablesForms.SYSTEM.equals(systemName)) {
			rewritten = NamedReadtablesForms.rewrite(componentFile, source);
		}
		else if (ClFadForms.SYSTEM.equals(systemName)) {
			rewritten = ClFadForms.rewrite(componentFile, source);
		}
		else if (LocalTimeForms.SYSTEM.equals(systemName)) {
			rewritten = LocalTimeForms.rewrite(componentFile, source);
		}
		else if (WithUserAbortForms.SYSTEM.equals(systemName)) {
			rewritten = WithUserAbortForms.rewrite(componentFile, source);
		}
		else if (TrivialMimesForms.SYSTEM.equals(systemName)) {
			rewritten = TrivialMimesForms.rewrite(componentFile, source, baseDir);
		}
		else if (ClsqlForms.SYSTEM.equals(systemName)) {
			rewritten = ClsqlForms.rewrite(componentFile, source);
		}
		else if (ClReexportForms.SYSTEM.equals(systemName)) {
			rewritten = ClReexportForms.rewrite(componentFile, source);
		}
		else if (AtomicsForms.SYSTEM.equals(systemName)) {
			rewritten = AtomicsForms.rewrite(componentFile, source);
		}
		else if (FsetForms.SYSTEM.equals(systemName)) {
			rewritten = FsetForms.rewrite(componentFile, source);
		}
		else if (CoaltonForms.SYSTEM.equals(systemName) || CoaltonForms.COMPILER_SYSTEM.equals(systemName)) {
			rewritten = CoaltonForms.rewrite(componentFile, source);
		}
		else if (DeployForms.SYSTEM.equals(systemName)) {
			rewritten = DeployForms.rewrite(componentFile, source);
		}
		else if (TrivialArgumentsForms.SYSTEM.equals(systemName)) {
			rewritten = TrivialArgumentsForms.rewrite(componentFile, source);
		}
		else if (TrivialMacroexpandAllForms.SYSTEM.equals(systemName)) {
			rewritten = TrivialMacroexpandAllForms.rewrite(componentFile, source);
		}
		else if (PetalispForms.SYSTEMS.contains(systemName)) {
			rewritten = PetalispForms.rewrite(componentFile, source);
		}
		else if (HunchentootForms.SYSTEMS.contains(systemName)) {
			rewritten = HunchentootForms.rewrite(componentFile, source);
		}
		return rewritten == null ? source : rewritten;
	}

	private static String readSource(String resource) {
		try (InputStream in = ShimLibraries.class.getResourceAsStream(resource)) {
			if (in == null) {
				throw new IllegalStateException(resource + " is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
