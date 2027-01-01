package am.ik.rontolisp.eval;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

class AsdfSystemsTest {

	// The component order the vendored alexandria.asd resolves to: package first, then
	// the topological sort of its per-file :depends-on, modules staying contiguous.
	/** The order SBCL 2.2.9's ASDF plans the vendored alexandria.asd in. */
	private static final String[] ALEXANDRIA_FILES = { "alexandria-1/package.lisp", "alexandria-1/definitions.lisp",
			"alexandria-1/binding.lisp", "alexandria-1/strings.lisp", "alexandria-1/conditions.lisp",
			"alexandria-1/symbols.lisp", "alexandria-1/macros.lisp", "alexandria-1/functions.lisp",
			"alexandria-1/lists.lisp", "alexandria-1/types.lisp", "alexandria-1/io.lisp",
			"alexandria-1/hash-tables.lisp", "alexandria-1/control-flow.lisp", "alexandria-1/arrays.lisp",
			"alexandria-1/sequences.lisp", "alexandria-1/numbers.lisp", "alexandria-1/features.lisp",
			"alexandria-2/package.lisp", "alexandria-2/arrays.lisp", "alexandria-2/control-flow.lisp",
			"alexandria-2/sequences.lisp", "alexandria-2/lists.lisp" };

	private static LispVal form(String source) {
		return LispReader.readFromString(source);
	}

	private static AsdfSystems.LispSystem parse(String source) {
		return AsdfSystems.parseDefsystem(form(source), null, Features.INTERPRETER);
	}

	/**
	 * Loads a {@code .asd} the way both loaders do -- into an image, here a fresh build
	 * image for {@code features} -- and answers the systems it defined.
	 */
	private static List<AsdfSystems.LispSystem> loadAsd(String source, String asdPath, Features features) {
		return loadAsd(source, asdPath, features, new java.util.HashMap<>());
	}

	private static List<AsdfSystems.LispSystem> loadAsd(String source, String asdPath, Features features,
			Map<String, String> systemPackages) {
		Map<String, AsdfSystems.LispSystem> registry = new java.util.LinkedHashMap<>();
		LispEvaluator image = LispEvaluator.buildImage(new PrintStream(java.io.OutputStream.nullOutputStream()),
				features, SourceLoader.fileSystem(), registry, systemPackages);
		return AsdfSystems.loadAsd(source, asdPath, features, systemPackages, image.asdImage(),
				defined -> registry.putIfAbsent(defined.name(), defined));
	}

	/** What {@link #loadCapturingStderr} saw on {@code System.err}. */
	private String stderr = "";

	/**
	 * Loads a {@code .asd} with {@code System.err} redirected: the consumer-decides rule
	 * for {@code #.} markers is as much about what is NOT printed as about what parses,
	 * and only a capture can pin "says nothing" -- or what a {@code warn} in the file
	 * said.
	 */
	private List<AsdfSystems.LispSystem> loadCapturingStderr(String source, String asdPath) {
		ByteArrayOutputStream captured = new ByteArrayOutputStream();
		PrintStream oldErr = System.err;
		System.setErr(new PrintStream(captured));
		try {
			return loadAsd(source, asdPath, Features.INTERPRETER);
		}
		finally {
			System.setErr(oldErr);
			this.stderr = captured.toString();
		}
	}

	private static SourceLoader loaderOf(Map<String, String> files) {
		return path -> {
			String src = files.get(path);
			if (src == null) {
				throw new java.io.FileNotFoundException(path);
			}
			return src;
		};
	}

	@Test
	void parsesNameDependsOnAndComponents() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :my-lib
				  :description "test"
				  :version "0.1.0"
				  :author "someone"
				  :license "MIT"
				  :depends-on ("other" :third)
				  :components ((:file "package")
				               (:file "main" :depends-on ("package"))))""");
		assertThat(system.name()).isEqualTo("my-lib");
		assertThat(system.dependsOn()).containsExactly("other", "third");
		assertThat(system.files()).containsExactly("package.lisp", "main.lisp");
	}

	@Test
	void nameDesignatorAcceptsStringKeywordAndSymbol() {
		assertThat(parse("(asdf:defsystem \"lib\")").name()).isEqualTo("lib");
		assertThat(parse("(asdf:defsystem :lib)").name()).isEqualTo("lib");
		assertThat(parse("(asdf:defsystem lib)").name()).isEqualTo("lib");
		// The package resolver may have qualified a bare symbol; the qualifier is
		// stripped.
		assertThat(parse("(asdf:defsystem my-pkg::lib)").name()).isEqualTo("lib");
	}

	@Test
	void componentDependsOnReordersFilesInAsdfPlanOrder() {
		// ASDF's plan: definition order, each component after its dependencies, depth
		// first -- so "debug", declaring none, still loads after "api" (arnesi's
		// debug.lisp
		// opens with an in-package of the package "api"'s dependencies define).
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "api" :depends-on ("core" "util"))
				               (:file "core" :depends-on ("util"))
				               (:file "debug" :depends-on ())
				               (:file "util")))""");
		assertThat(system.files()).containsExactly("util.lisp", "core.lisp", "api.lisp", "debug.lisp");
	}

	@Test
	void unconstrainedComponentsKeepOriginalOrder() {
		AsdfSystems.LispSystem system = parse("(asdf:defsystem :lib :components ((:file \"a\") (:file \"b\")))");
		assertThat(system.files()).containsExactly("a.lisp", "b.lisp");
	}

	@Test
	void serialMakesEachFileDependOnThePrevious() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :serial t
				  :components ((:file "one") (:file "two") (:file "three")))""");
		assertThat(system.files()).containsExactly("one.lisp", "two.lisp", "three.lisp");
	}

	@Test
	void moduleAddsAPathPrefix() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:module "src"
				                :serial t
				                :components ((:file "package") (:file "main")))
				               (:file "driver" :depends-on ("src"))))""");
		assertThat(system.files()).containsExactly("src/package.lisp", "src/main.lisp", "driver.lisp");
	}

	@Test
	void aModuleComponentNameAcceptsASymbolLikeCoerceName() {
		// cl-json/test's shape: (:module :t :components (...)). Real ASDF runs every
		// component name through coerce-name, which accepts any string designator and
		// downcases a symbol, so :t names the t/ directory.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib/test
				  :components ((:module :t
				                :components ((:file "package")))))""");
		assertThat(system.files()).containsExactly("t/package.lisp");
	}

	@Test
	void aFileComponentNameAcceptsASymbol() {
		AsdfSystems.LispSystem system = parse("(asdf:defsystem :lib :components ((:file package)))");
		assertThat(system.files()).containsExactly("package.lisp");
	}

	@Test
	void staticFileContributesNoSource() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:static-file "version.sexp") (:file "main")))""");
		assertThat(system.files()).containsExactly("main.lisp");
	}

	@Test
	void longNameAndPropertiesAreToleratedMetadata() {
		// array-operations.asd carries :long-name beside :homepage and :bug-tracker;
		// arnesi.asd (djula's cl-locale dependency) a :properties list; clingon's demo
		// the options that drive program-op, which has no meaning here.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :long-name "A library with a long name"
				  :properties ((:features "v1.4.0" "cc-interpreter"))
				  :entry-point "lib:main"
				  :build-operation "program-op"
				  :build-pathname "bin/lib"
				  :depends-on ("alexandria"))""");
		assertThat(system.dependsOn()).containsExactly("alexandria");
	}

	@Test
	void unsupportedOptionIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :output-files \"x\")"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unsupported option :OUTPUT-FILES");
	}

	@Test
	void anEncodingOtherThanTheOneTheReaderHonorsIsRefusedByName() {
		// Source is read as UTF-8, which is what :utf-8 and :default mean here (pngload).
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :encoding :utf-8
				  :components ((:file "a" :encoding :default)))""");
		assertThat(system.files()).containsExactly("a.lisp");
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :encoding :latin-1)"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unsupported :encoding :LATIN-1");
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :components ((:file \"a\" :encoding :latin-1)))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unsupported :encoding :LATIN-1");
	}

	@Test
	void anAroundCompileHookIsInheritedByEveryComponentThatDoesNotSayOtherwise() {
		// ASDF's around-compile-hook: the nearest component with the slot bound, nil
		// binding it to no hook at all.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "inherits")
				               (:file "off" :around-compile nil)
				               (:file "own" :around-compile own-hook)
				               (:module "m" :around-compile module-hook
				                :components ((:file "from-module")
				                             (:file "off-in-module" :around-compile nil))))
				  :around-compile system-hook)""");
		Map<String, String> hooks = new java.util.HashMap<>();
		system.aroundCompile().forEach((file, hook) -> hooks.put(file, hook.print()));
		assertThat(hooks).containsOnly(Map.entry("inherits.lisp", "SYSTEM-HOOK"), Map.entry("own.lisp", "OWN-HOOK"),
				Map.entry("m/from-module.lisp", "MODULE-HOOK"));
	}

	@Test
	void weaklyDependsOnIsKeptApartUntilALoaderAsksWhatIsAvailable() {
		// The built-in shim and a sibling are available; nothing is downloaded for one
		// that is not.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :depends-on ("alexandria")
				  :weakly-depends-on ("trivial-features" "sibling" "absent"))""");
		assertThat(system.dependsOn()).containsExactly("alexandria");
		assertThat(system.features()).as("a built-in system announces, whatever option names it").contains("unix");
		Map<String, AsdfSystems.LispSystem> systems = new java.util.HashMap<>();
		systems.put("lib", system);
		systems.put("sibling", parse("(asdf:defsystem :sibling)"));
		AsdfSystems.LispSystem resolved = AsdfSystems.resolveWeakDependencies(system, systems, name -> false);
		assertThat(resolved.dependsOn()).containsExactly("alexandria", "trivial-features", "sibling");
		assertThat(systems.get("lib")).isSameAs(resolved);
	}

	@Test
	void defsystemDependsOnIsRecordedSeparatelyFromTheSidewayDependencies() {
		// dexador.asd's shape: the .asd-read-time dependency is not a dependency of the
		// system (asdf:component-sideway-dependencies never lists it), and each loader
		// resolves it through the ordinary ladder BEFORE :depends-on.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :defsystem-depends-on ("trivial-features")
				  :depends-on ("alexandria"))""");
		assertThat(system.defsystemDependsOn()).containsExactly("trivial-features");
		assertThat(system.dependsOn()).containsExactly("alexandria");
	}

	@Test
	void aBuiltInDefsystemDependsOnAnnouncesItsFeaturesToTheSystemThatNamesIt() {
		// The read-time half of the option, and the reason anyone depends on
		// trivial-features: the component files (and this system's own clauses) are read
		// with the announced features in force.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :defsystem-depends-on ("trivial-features")
				  :components ((:file "posix" :if-feature :unix) (:file "win" :if-feature :windows)))""");
		assertThat(system.features()).contains("unix");
		assertThat(system.files()).containsExactly("posix.lisp");
	}

	@Test
	void aPlainDependsOnBuiltinAnnouncesItsFeaturesToo() {
		// Real ASDF loads a :depends-on system before this system's files are compiled,
		// so its pushes reach them there as well -- cl+ssl's spelling of the same
		// dependency.
		AsdfSystems.LispSystem system = parse("(asdf:defsystem :lib :depends-on (\"trivial-features\"))");
		assertThat(system.features()).contains("unix", "little-endian");
		assertThat(system.defsystemDependsOn()).isEmpty();
	}

	@Test
	void trivialFeaturesAnnouncesTheHostOsAndCpuToAJvmFamilyTarget() {
		// The other half of what upstream trivial-features exists to normalize, and the
		// half that cannot be a constant: cffi picks its define-foreign-library clause
		// and its :default suffix with featurep, so a Mac reading only :unix asked the
		// loader for libsqlite3.so.
		AsdfSystems.LispSystem system = parse("(asdf:defsystem :lib :depends-on (\"trivial-features\"))");
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		if (os.contains("mac") || os.contains("darwin")) {
			assertThat(system.features()).contains("darwin", "bsd").doesNotContain("linux");
		}
		else if (os.contains("linux")) {
			assertThat(system.features()).contains("linux").doesNotContain("darwin", "bsd");
		}
		String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
		if (arch.equals("aarch64") || arch.equals("arm64")) {
			assertThat(system.features()).contains("arm64").doesNotContain("x86-64");
		}
		else if (arch.equals("x86_64") || arch.equals("amd64")) {
			assertThat(system.features()).contains("x86-64").doesNotContain("arm64");
		}
	}

	@Test
	void trivialFeaturesAnnouncesNoHostNameToAWasmTarget() {
		// A wasm module runs on WASI, not on the machine that compiled it, so the
		// portable half (:unix, :little-endian, :64-bit) is the whole truth there --
		// whichever machine the build happens to run on.
		AsdfSystems.LispSystem system = AsdfSystems
			.parseDefsystem(form("(asdf:defsystem :lib :depends-on (\"trivial-features\"))"), null, Features.WASM);
		assertThat(system.features()).contains("unix", "little-endian", "64-bit")
			.doesNotContain("darwin", "bsd", "linux", "arm64", "x86-64");
	}

	@Test
	void aThirdPartyDefsystemDependsOnAnnouncesNothing() {
		// A real system announces its features by RUNNING, and a .asd is parsed as data
		// -- so it is loaded first and contributes no read-time feature.
		AsdfSystems.LispSystem system = parse("(asdf:defsystem :lib :defsystem-depends-on (\"cffi-grovel\"))");
		assertThat(system.defsystemDependsOn()).containsExactly("cffi-grovel");
		assertThat(system.features()).isEmpty();
	}

	@Test
	void aStringVersionIsRecordedAndAnyOtherSpellingIsNot() {
		assertThat(parse("(asdf:defsystem :lib :version \"0.9.15\")").version()).isEqualTo("0.9.15");
		// ASDF's file indirection is never evaluated here, so there is no version to
		// answer -- silently, like the metadata option it stays.
		assertThat(parse("(asdf:defsystem :lib :version (:read-file-form \"version.sexp\"))").version()).isNull();
		assertThat(parse("(asdf:defsystem :lib)").version()).isNull();
	}

	@Test
	void testOpWiringOptionsAreToleratedAndIgnored() {
		// Real libraries wire their test systems through :in-order-to/:perform (e.g.
		// split-sequence); there is no operate/test-op machinery, so both parse as
		// ignored metadata instead of failing the whole .asd.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "main"))
				  :in-order-to ((test-op (test-op :lib/tests)))
				  :perform (test-op (o c) (symbol-call :5am :run! :lib)))""");
		assertThat(system.files()).containsExactly("main.lisp");
	}

	@Test
	void unsupportedComponentTypeIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :components ((:c-source-file \"ffi\")))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unsupported component type :C-SOURCE-FILE");
	}

	@Test
	void asdfsOwnDocComponentTypesAreOrderingOnly() {
		AsdfSystems.LispSystem system = parse(
				"(asdf:defsystem :lib :components ((:doc-file \"README\") (:html-file \"index\") (:file \"main\")))");
		assertThat(system.files()).containsExactly("main.lisp");
	}

	@Test
	void unknownComponentDependencyIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :components ((:file \"a\" :depends-on (\"nope\"))))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":depends-on unknown component nope");
	}

	@Test
	void circularComponentDependencyIsAHardError() {
		assertThatThrownBy(() -> parse("""
				(asdf:defsystem :lib
				  :components ((:file "a" :depends-on ("b")) (:file "b" :depends-on ("a"))))"""))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("circular component :depends-on");
	}

	@Test
	void loadAsdRunsThePackageHeaderAndResolvesAgainstTheAsdDirectory() {
		// A .asd loads in asdf-user, so its own (in-package :asdf-user) names a package
		// that exists.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(in-package :asdf-user)
				(defsystem :lib :components ((:file "main")))
				(defsystem :lib/tests :components ((:file "tests")))""", "proj/lib.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(2);
		assertThat(systems.get(0).name()).isEqualTo("lib");
		assertThat(systems.get(0).baseDir()).isEqualTo("proj");
		assertThat(systems.get(1).name()).isEqualTo("lib/tests");
	}

	@Test
	void theClCsvHeaderRunsItsConditionalDefpackage() {
		// cl-csv.asd verbatim (function-cache.asd opens the same way): the defpackage is
		// guarded by find-package, so it is code, and the in-package below it selects
		// the package it made.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (unless (find-package :cl-csv.system)
				    (defpackage :cl-csv.system
					(:use :common-lisp :asdf))))

				(in-package cl-csv.system)

				(defsystem :cl-csv
				  :serial t
				  :components ((:file "packages")
				               (:file "vars"))
				  :depends-on (:iterate :alexandria :cl-interpol)
				  :in-order-to ((test-op (test-op :cl-csv/test))))

				(defsystem :cl-csv/test
				  :components ((:module :tests :serial t :components ((:file "csv"))))
				  :depends-on (:cl-csv :lisp-unit2)
				  :perform (test-op (op system)
				                    (uiop:symbol-call :cl-csv-test 'run-all-tests)))""", "sw/cl-csv.asd",
				Features.INTERPRETER);
		assertThat(systems).extracting(AsdfSystems.LispSystem::name).containsExactly("cl-csv", "cl-csv/test");
		assertThat(systems.get(0).files()).containsExactly("packages.lisp", "vars.lisp");
		assertThat(systems.get(1).testOp()).isNotNull();
	}

	@Test
	void theClContainersHeaderProbesForAnOptionalSystemAndWarns() {
		// cl-containers.asd verbatim: asdf-system-connections is optional -- probed with
		// find-system, warned about when absent, loaded when present. Nothing registers
		// it here, so the warning runs, on stderr like real ASDF's, the load does not,
		// and the forms behind #+asdf-system-connections stay unread.
		List<AsdfSystems.LispSystem> systems = loadCapturingStderr("""
				(unless (or (member :asdf-system-connections *features*)
					    (find-system 'asdf-system-connections nil))
				  (warn "The CL-Containers system would enjoy having ~
				asdf-system-connections around. See
				http://www.cliki.net/asdf-system-connections for details and download
				instructions."))
				(when (and (not (member :asdf-system-connections *features*))
					   (find-system 'asdf-system-connections nil))
				  (load-system "asdf-system-connections"))

				(defsystem "cl-containers"
				  :components ((:module "setup" :pathname "dev/" :components ((:file "package")))))

				#+asdf-system-connections
				(defsystem-connection "cl-containers/with-moptilities"
				  :requires ("cl-containers" "moptilities")
				  :components ((:module "dev" :components ((:file "containers-moptilities")))))""",
				"sw/cl-containers.asd");
		assertThat(systems).singleElement()
			.extracting(AsdfSystems.LispSystem::files)
			.isEqualTo(List.of("dev/package.lisp"));
		assertThat(this.stderr)
			.contains("WARNING: The CL-Containers system would enjoy having asdf-system-connections");
	}

	@Test
	void theClPdfHeaderComputesAFeatureTheFormsBelowItRead() {
		// cl-pdf.asd verbatim: a feature COMPUTED from *features* and pushed, an #- guard
		// below it that has to see the push -- each form is read only after the ones
		// above it ran, CL's load -- or the file signals its own error, and a component
		// and a dependency behind #+ on the alternatives. The push holds for the system
		// defined after it.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(in-package :common-lisp-user)

				(defpackage #:cl-pdf-system
				    (:use #:cl #:asdf))

				(in-package #:cl-pdf-system)

				(eval-when (:load-toplevel :compile-toplevel :execute)
				  (when (notany #'(lambda (feature) (find feature *features*))
				                '(:use-salza2-zlib :use-salza-zlib :use-uffi-zlib :use-abcl-zlib :use-no-zlib))
				    (push :use-no-zlib *features*))
				  )

				#-(or use-uffi-zlib use-salza-zlib use-salza2-zlib use-abcl-zlib use-no-zlib)
				(error "You must choose which zlib implementation you want to use!")

				(defsystem :cl-pdf
				  :perform (load-op :after (op cl-pdf)
				                    (pushnew :cl-pdf *features*))
				  :components ((:file "defpackage")
				               #+use-uffi-zlib (:file "init" :depends-on ("defpackage"))
				               (:file "zlib" :depends-on ("defpackage" #+use-uffi-zlib "init")))
				  :depends-on (:iterate #+use-salza-zlib :salza #+use-salza2-zlib :salza2 :zpb-ttf :uiop))""",
				"sw/cl-pdf.asd", Features.INTERPRETER);
		assertThat(systems).singleElement().satisfies(system -> {
			assertThat(system.features()).containsExactly("use-no-zlib");
			assertThat(system.files()).containsExactly("defpackage.lisp", "zlib.lisp");
			assertThat(system.dependsOn()).containsExactly("iterate", "zpb-ttf", "uiop");
		});
	}

	@Test
	void anErrorTheFileSignalsFailsTheLoadByItsOwnMessage() {
		// trivial-garbage.asd's implementation guard, now run rather than refused by
		// shape.
		assertThatThrownBy(() -> loadAsd("""
				#-(or cmu scl sbcl allegro clisp openmcl corman lispworks ecl abcl clasp mezzano genera)
				(error "Sorry, your Lisp is not supported by trivial-garbage.")

				(defsystem trivial-garbage :components ((:file "trivial-garbage")))""", "sw/trivial-garbage.asd",
				Features.INTERPRETER))
			.hasMessageContaining("Sorry, your Lisp is not supported by trivial-garbage.");
	}

	@Test
	void aTopLevelPrognIsFlattened() {
		// cl-json.asd's shape: the outer reader conditional survives (rontolisp declares
		// no :no-cl-json-clos), the inner #+ drops every implementation keyword it lists,
		// so what reaches the load is the literal (PROGN) -- a no-op -- and :cl-json-clos
		// is NOT pushed (exactly as on an implementation outside that #+ list).
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				#-no-cl-json-clos
				(progn
				  #+(or mcl openmcl cmu sbcl clisp ecl scl lispworks allegro abcl genera)
				  (pushnew :cl-json-clos *features*))
				(defsystem :cl-json :components ((:file "package")))""", "cl-json.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		assertThat(systems.get(0).features()).doesNotContain("cl-json-clos");
		assertThat(systems.get(0).files()).containsExactly("package.lisp");
	}

	@Test
	void aNestedPrognFlattensRecursivelyAndAnEmptyOneIsANoOp() {
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(progn)
				(progn
				  (progn
				    (defsystem :lib :components ((:file "main")))))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		assertThat(systems.get(0).name()).isEqualTo("lib");
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
	}

	@Test
	void aReplacementKeepsTheSystemNameOverOtherDependencies() {
		// uffi: the same system over cffi's compatibility layer.
		String source = AsdOverrides.replacementSource("uffi.asd");
		assertThat(source).isNotNull();
		List<AsdfSystems.LispSystem> systems = loadAsd(source, "sw/uffi.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		assertThat(systems.get(0).name()).isEqualTo("uffi");
		assertThat(systems.get(0).dependsOn()).containsExactly("cffi-uffi-compat");
		assertThat(systems.get(0).files()).isEmpty();
		// petalisp's native backend: its own .asd, edited to skip the static-vectors its
		// SBCL and CCL arms read storage through (PetalispForms); a release that moved
		// the marker is refused rather than read unedited.
		String petalisp = AsdOverrides.effectiveSource("petalisp.native-backend.asd", """
				(defsystem "petalisp.native-backend"
				  :depends-on ("cffi" "lparallel" "static-vectors" "typo")
				  :serial t
				  :components ((:file "packages") (:file "evaluator")))""");
		List<AsdfSystems.LispSystem> backend = loadAsd(petalisp, "sw/code/native-backend/petalisp.native-backend.asd",
				Features.INTERPRETER);
		assertThat(backend).hasSize(1);
		assertThat(backend.get(0).name()).isEqualTo("petalisp.native-backend");
		assertThat(backend.get(0).dependsOn()).containsExactly("cffi", "lparallel", "typo");
		assertThat(backend.get(0).files()).containsExactly("packages.lisp", "evaluator.lisp");
		assertThatThrownBy(() -> AsdOverrides.effectiveSource("petalisp.native-backend.asd", "(defsystem \"p\")"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("static-vectors");
	}

	@Test
	void parsesTheBundledClUnicodeReplacementAsd() {
		// Upstream's cl-unicode.asd declares four systems, two of which are outside the
		// defsystem-as-data subset: cl-unicode/build declares :output-files and performs
		// load-op by WRITING the three components the primary system names and the
		// release does not ship, wired in by a component-depends-on method on prepare-op.
		// rontolisp generates those three itself (ClUnicodeTables), so the replacement
		// drops the build system and the test system with it.
		String source = AsdOverrides.replacementSource("cl-unicode.asd");
		assertThat(source).isNotNull();
		List<AsdfSystems.LispSystem> systems = loadAsd(source, "sw/cl-unicode.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(2);
		assertThat(systems.get(0).name()).isEqualTo("cl-unicode/base");
		assertThat(systems.get(0).dependsOn()).containsExactly("cl-ppcre");
		assertThat(systems.get(0).files()).containsExactly("packages.lisp", "specials.lisp", "util.lisp");
		assertThat(systems.get(1).name()).isEqualTo("cl-unicode");
		assertThat(systems.get(1).dependsOn()).containsExactly("cl-unicode/base");
		assertThat(systems.get(1).files()).containsExactly("conditions.lisp", "lists.lisp", "hash-tables.lisp",
				"api.lisp", "methods.lisp", "test-functions.lisp", "derived.lisp", "alias.lisp");
		// The three generated ones are exactly the ones ClUnicodeTables answers for.
		for (String generated : List.of("lists.lisp", "hash-tables.lisp", "methods.lisp")) {
			assertThat(ClUnicodeTables.generates(generated)).isTrue();
		}
	}

	@Test
	void parsesTheBundledCffiReplacementAsd() {
		// Upstream's own cffi.asd cannot be read as data twice over: it opens with
		// (error "Sorry, this Lisp is not yet supported") for an implementation its list
		// does not name, and ends in a defmethod version-satisfies. AsdOverrides
		// substitutes this replacement, whose ONE substantive change is the
		// implementation component -- (:file "cffi-rontolisp"), spliced from a bundled
		// resource, so upstream's tree on disk is never edited (.kb/cffi.md).
		String source = AsdOverrides.replacementSource("cffi.asd");
		assertThat(source).isNotNull();
		List<AsdfSystems.LispSystem> systems = loadAsd(source, "sw/cffi.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		AsdfSystems.LispSystem cffi = systems.get(0);
		assertThat(cffi.name()).isEqualTo("cffi");
		// :64-bit comes from upstream's own route -- trivial-features named in
		// :defsystem-depends-on -- not from a feature this file declares. The same
		// announcement carries the HOST, which is what the two darwin-only clauses this
		// file keeps from upstream are for: on a Mac (:feature :darwin :uiop) resolves
		// and darwin-frameworks.lisp joins the components, which is where cffi's DYLD
		// fallback search path comes from (.kb/cffi.md).
		boolean darwin = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
		assertThat(cffi.defsystemDependsOn()).containsExactly("trivial-features");
		assertThat(cffi.dependsOn()).containsExactly(
				darwin ? new String[] { "uiop", "alexandria", "babel" } : new String[] { "alexandria", "babel" });
		// The portable files are upstream's, in upstream's order, with the backend
		// spliced in where the per-implementation component goes and strings.lisp still
		// named (ShimLibraries substitutes its CONTENT, not its place).
		List<String> expected = new java.util.ArrayList<>(List.of("src/package.lisp", "src/sys-utils.lisp",
				"src/cffi-rontolisp.lisp", "src/utils.lisp", "src/libraries.lisp", "src/early-types.lisp",
				"src/types.lisp", "src/enum.lisp", "src/strings.lisp", "src/structures.lisp", "src/functions.lisp",
				"src/foreign-vars.lisp", "src/features.lisp"));
		if (darwin) {
			expected.add(expected.indexOf("src/libraries.lisp"), "src/darwin-frameworks.lisp");
		}
		assertThat(cffi.files()).containsExactlyElementsOf(expected);
	}

	@Test
	void parsesTheBundledDbiReplacementAsd() {
		// The dbi.asd upstream ships parses fine as data, but its cache selection
		// rides a thread-capability feature expression that can never match
		// rontolisp's feature set -- so the verbatim parse would pick the
		// single-threaded cache on backends that really run concurrent handlers.
		// AsdOverrides substitutes this replacement: thread.lisp + the real
		// bordeaux-threads dependency on the thread-capable backends, single.lisp
		// (upstream's own threadless choice) on WASM.
		String source = AsdOverrides.replacementSource("dbi.asd");
		assertThat(source).isNotNull();
		for (Features features : List.of(Features.INTERPRETER, Features.JVM)) {
			List<AsdfSystems.LispSystem> systems = loadAsd(source, "sw/dbi.asd", features);
			assertThat(systems).hasSize(1);
			assertThat(systems.get(0).dependsOn()).containsExactly("split-sequence", "closer-mop", "cl-ppcre",
					"bordeaux-threads");
			assertThat(systems.get(0).files()).containsExactly("src/utils.lisp", "src/error.lisp", "src/driver.lisp",
					"src/cache/thread.lisp", "src/logger.lisp", "src/dbi.lisp");
		}
		List<AsdfSystems.LispSystem> wasmSystems = loadAsd(source, "sw/dbi.asd", Features.WASM);
		assertThat(wasmSystems.get(0).files()).containsExactly("src/utils.lisp", "src/error.lisp", "src/driver.lisp",
				"src/cache/single.lisp", "src/logger.lisp", "src/dbi.lisp");
	}

	@Test
	void aVersionDependsOnEntryResolvesToThePlainDependency() {
		// mito-core.asd's shape. The version constraint is parsed and IGNORED like the
		// defsystem-level :version metadata: the systems reachable here carry no
		// reliable :version to check against.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem "mito-core"
				  :depends-on ((:version "dbi" "0.11.1") "sxql")
				  :components ((:file "src/core")))""");
		assertThat(system.dependsOn()).containsExactly("dbi", "sxql");
	}

	@Test
	void aVersionDependsOnEntryWithoutAVersionIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :x :depends-on ((:version \"dbi\")))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":version");
	}

	@Test
	void toleratesATopLevelPerformDefmethod() {
		// iterate.asd's test-op wiring and esrap.asd's feature-pushing load-op hook.
		// The esrap pushes are IGNORED with the whole body (grep-verified 2026-08-03:
		// nothing in the dist reads #+esrap.*), so they must NOT surface as system
		// features.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defsystem :lib :components ((:file "main")))
				(defmethod perform ((operation test-op) (component (eql (find-system :lib))))
				  (uiop:symbol-call '#:lib.test '#:run))
				(defmethod perform :after ((op load-op) (sys (eql (find-system "lib"))))
				  (pushnew :lib.extra *features*)
				  (provide :lib))
				(defsystem :lib/late :components ((:file "late")))""", "sw/lib.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(2);
		assertThat(systems.get(0).features()).isEmpty();
		assertThat(systems.get(1).features()).isEmpty();
	}

	@Test
	void aTopLevelDefmethodOnAnotherNameIsToleratedAndIgnored() {
		// Any top-level method is tolerated now, not just perform: there is no operate
		// machinery for one to run on, and the only method whose EFFECT is representable
		// here (source-file-type) has its own channel. An unrepresentable method that
		// really did move a file surfaces as the missing file at load time, named.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defmethod operation-done-p ((o compile-op) (c t)) nil)
				(defmethod component-pathname ((c my-file)) (call-next-method))
				(defsystem :lib :components ((:file "main")))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems).singleElement().extracting(AsdfSystems.LispSystem::files).isEqualTo(List.of("main.lisp"));
	}

	@Test
	void toleratesADocFileDefclassAndItsComponentTypes() {
		// chipz.asd's documentation-file machinery: two defclasses over ASDF's
		// doc-file, whose component types then appear inside a :module. They
		// participate in ordering but contribute no source, like :static-file.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(cl:defpackage :chipz-system (:use :cl :asdf) (:export #:gray-streams))
				(cl:in-package :chipz-system)
				(defclass txt-file (doc-file) ((type :initform "txt")))
				(defclass css-file (doc-file) ((type :initform "css")))
				(asdf:defsystem :chipz
				  :components ((:file "package")
				               (:module "doc"
				                :components ((:html-file "index")
				                             (:txt-file "chipz-doc")
				                             (:css-file "style")))
				               (:file "inflate" :depends-on ("package"))))""", "sw/chipz.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		assertThat(systems.get(0).files()).containsExactly("package.lisp", "inflate.lisp");
	}

	@Test
	void aDefclassThatIsNotAComponentClassRunsAndTypesNoComponent() {
		// A class whose superclass is not a component class (an operation, here) is the
		// file's own business and runs; it is no component type, so naming it as one
		// still fails by name.
		assertThat(loadAsd("""
				(defclass my-op (operation) ())
				(defsystem :lib :components ((:file "main")))""", "lib.asd", Features.INTERPRETER)).singleElement()
			.extracting(AsdfSystems.LispSystem::files)
			.isEqualTo(List.of("main.lisp"));
		assertThatThrownBy(() -> loadAsd("""
				(defclass my-op (operation) ())
				(defsystem :lib :components ((:my-op "main")))""", "lib.asd", Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":MY-OP");
	}

	@Test
	void toleratesAClSourceFileSubclassAndLoadsItsComponents() {
		// portableaserve aserve.asd, the whole extension chain in one file: a
		// cl-source-file.cl subclass, a perform :around hook on it, a
		// :default-component-class, and components of both the declared class and the
		// built-in one. Every file the system names is .cl, not .lisp.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defpackage #:aserve-system (:use #:cl #:asdf))
				(in-package #:aserve-system)
				(defclass legacy-acl-source-file (cl-source-file.cl)
				    ()
				  (:documentation "Common Lisp source code module with (non-style) warnings."))
				(defmethod perform :around ((operation compile-op) (c legacy-acl-source-file))
				  (handler-bind (((or style-warning warning) #'muffle-warning))
				    (call-next-method)))
				(defsystem aserve
				    :name "AllegroServe (portable)"
				    :default-component-class cl-source-file.cl
				    :components ((:file "packages")
				                 (:file "macs" :depends-on ("packages"))
				                 (:legacy-acl-source-file "main" :depends-on ("macs"))
				                 (:file "headers" :depends-on ("main")))
				    :depends-on (htmlgen acl-compat))""", "sw/aserve/aserve.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		assertThat(systems.get(0).files()).containsExactly("packages.cl", "macs.cl", "main.cl", "headers.cl");
		assertThat(systems.get(0).dependsOn()).containsExactly("htmlgen", "acl-compat");
	}

	@Test
	void aSourceFileTypeMethodSetsTheClassExtensionWhereverItSits() {
		// portableaserve htmlgen.asd/webactions.asd: the class itself is a plain
		// cl-source-file subclass, and a source-file-type method is what says .cl. Real
		// ASDF calls that generic function when it OPERATES, so the method BELOW the
		// defsystem must mean the same as one above it -- pinned here by writing the two
		// systems' methods on either side of their defsystems. (The CLASS still has to
		// precede its use: real ASDF resolves a component type by find-class while it
		// reads the defsystem.)
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defclass acl-file (cl-source-file) ())
				(defmethod asdf:source-file-type ((c acl-file) (s module)) "cl")
				(defclass late-file (cl-source-file) ())
				(defsystem htmlgen
				    :default-component-class acl-file
				    :components ((:file "htmlgen")))
				(defsystem webactions
				    :default-component-class late-file
				    :components ((:file "websession")
				                 (:module :clpcode
				                          :components ((:file "clp") (:file "wa"))
				                          :depends-on ("websession"))))
				(defmethod source-file-type ((c late-file) (s module)) "cl")""", "sw/htmlgen.asd",
				Features.INTERPRETER);
		assertThat(systems).hasSize(2);
		assertThat(systems.get(0).files()).containsExactly("htmlgen.cl");
		assertThat(systems.get(1).files()).containsExactly("websession.cl", "clpcode/clp.cl", "clpcode/wa.cl");
	}

	@Test
	void aTypeInitformSlotSetsTheClassExtension() {
		// The other half of how a class says "my sources are .cl": the very slot ASDF's
		// own source-file-type reads, which is also how chipz spells its doc classes.
		AsdfSystems.LispSystem system = loadAsd("""
				(defclass acl-file (cl-source-file) ((type :initform "cl")))
				(defsystem :lib :components ((:acl-file "main") (:file "plain")))""", "lib.asd", Features.INTERPRETER)
			.get(0);
		assertThat(system.files()).containsExactly("main.cl", "plain.lisp");
	}

	@Test
	void theBuiltInSourceFileClassesAreComponentTypes() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:cl-source-file "a") (:cl-source-file.cl "b") (:cl-source-file.lsp "c")))""");
		assertThat(system.files()).containsExactly("a.lisp", "b.cl", "c.lsp");
	}

	@Test
	void aModuleMayRePointTheDefaultComponentClass() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :default-component-class :cl-source-file.cl
				  :components ((:file "top")
				               (:module "legacy" :default-component-class :cl-source-file
				                :components ((:file "old")))))""");
		assertThat(system.files()).containsExactly("top.cl", "legacy/old.lisp");
	}

	@Test
	void anUnknownDefaultComponentClassIsAHardError() {
		assertThatThrownBy(() -> parse(
				"(asdf:defsystem :lib :default-component-class fancy-file" + " :components ((:file \"main\")))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":default-component-class")
			.hasMessageContaining("FANCY-FILE");
	}

	@Test
	void aDefaultComponentClassIsNotAComponentOptionOnAFile() {
		assertThatThrownBy(
				() -> parse("(asdf:defsystem :lib :components ((:file \"main\" :default-component-class x)))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":DEFAULT-COMPONENT-CLASS");
	}

	@Test
	void aDocComponentTypeWithoutItsDefclassIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :x :components ((:txt-file \"readme\")))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":TXT-FILE");
	}

	// The verbatim fast-io.asd header: an eval-when pushing :fast-io onto *features*,
	// then a second one gated OFF by #+ that would have pushed :fast-io-sv.
	private static final String FAST_IO_ASD = """
			(eval-when (:compile-toplevel :load-toplevel :execute)
			  (pushnew :fast-io *features*))

			#+(or sbcl ccl cmucl ecl lispworks allegro)
			(eval-when (:compile-toplevel :load-toplevel :execute)
			  (pushnew :fast-io-sv *features*))

			(defsystem :fast-io
			  :depends-on (:alexandria :trivial-gray-streams
			               #+fast-io-sv
			               :static-vectors)
			  :pathname "src"
			  :serial t
			  :components ((:file "package") (:file "types") (:file "io") (:file "gray")))""";

	@Test
	void parsesTheFastIoAsdFeatureAnnouncementHeader() {
		// The push is recorded as a declared feature of the system defined after it (so
		// its component files are read with :fast-io active); the second push sits
		// behind an #+(or sbcl ccl ...) no rontolisp backend satisfies, so the
		// #+fast-io-sv :depends-on entry drops :static-vectors. Checked on every
		// backend: the announcement must not depend on which set is reading.
		for (Features features : List.of(Features.INTERPRETER, Features.JVM, Features.WASM)) {
			List<AsdfSystems.LispSystem> systems = loadAsd(FAST_IO_ASD, "sw/fast-io.asd", features);
			assertThat(systems).hasSize(1);
			assertThat(systems.get(0).features()).containsExactly("fast-io");
			assertThat(systems.get(0).dependsOn()).containsExactly("alexandria", "trivial-gray-streams");
			assertThat(systems.get(0).files()).containsExactly("src/package.lisp", "src/types.lisp", "src/io.lisp",
					"src/gray.lisp");
		}
	}

	@Test
	void anAnnouncedFeatureReachesTheSystemsOwnFeatureClauses() {
		// What the declaration buys inside the same defsystem: :if-feature and
		// (:feature ...) see the pushed name. (A #+ below the push sees it too: each form
		// is read after the ones above it ran.)
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(eval-when (:load-toplevel :execute) (pushnew :lib-sv *features*))
				(defsystem :lib
				  :depends-on ((:feature :lib-sv "static-vectors"))
				  :components ((:file "main") (:file "sv" :if-feature :lib-sv)))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems.get(0).dependsOn()).containsExactly("static-vectors");
		assertThat(systems.get(0).files()).containsExactly("main.lisp", "sv.lisp");
	}

	@Test
	void anAnnouncedFeatureReachesTheSystemsDefinedAfterItAndNoOtherAsd() {
		// A push takes effect where it stands, and stays in the image's *features* for
		// the sources. The next .asd does not see it, neither in a #+ nor in a pushnew of
		// its own, so its plan never depends on which files happened to load first.
		Map<String, AsdfSystems.LispSystem> registry = new java.util.LinkedHashMap<>();
		LispEvaluator image = LispEvaluator.buildImage(new PrintStream(java.io.OutputStream.nullOutputStream()),
				Features.INTERPRETER, SourceLoader.fileSystem(), registry, new java.util.HashMap<>());
		List<AsdfSystems.LispSystem> systems = AsdfSystems.loadAsd("""
				(defsystem :lib/early)
				(pushnew :lib *features*)
				(defsystem :lib)""", "lib.asd", Features.INTERPRETER, new java.util.HashMap<>(), image.asdImage(),
				defined -> registry.putIfAbsent(defined.name(), defined));
		assertThat(systems.get(0).features()).isEmpty();
		assertThat(systems.get(1).features()).containsExactly("lib");
		List<AsdfSystems.LispSystem> others = AsdfSystems.loadAsd("""
				(defsystem :other/early :components (#+lib (:file "a") (:file "b" :if-feature :lib)))
				(pushnew :lib *features*)
				(defsystem :other :components (#+lib (:file "a") (:file "b" :if-feature :lib)))""", "other.asd",
				Features.INTERPRETER, new java.util.HashMap<>(), image.asdImage(),
				defined -> registry.putIfAbsent(defined.name(), defined));
		assertThat(others.get(0).files()).isEmpty();
		assertThat(others.get(1).files()).containsExactly("a.lisp", "b.lisp");
		assertThat(image.eval(form("(count :lib *features*)")).print()).isEqualTo("1");
		assertThat(registry).containsOnlyKeys("lib/early", "lib", "other/early", "other");
	}

	@Test
	void anAnnouncedFeatureJoinsTheDeclaredOnes() {
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(eval-when (:execute) (pushnew :pushed *features*))
				(defsystem :lib :rontolisp-features (:declared))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems.get(0).features()).containsExactly("pushed", "declared");
	}

	@Test
	void aCompileToplevelOnlyPushIsInert() {
		// ASDF loads a .asd, it never compiles one, so such a push has no effect in a
		// real implementation either.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(eval-when (:compile-toplevel) (pushnew :never *features*))
				(defsystem :lib)""", "lib.asd", Features.INTERPRETER);
		assertThat(systems.get(0).features()).isEmpty();
	}

	@Test
	void ifFeatureDisabledComponentContributesNoFiles() {
		// The split-sequence shape: the CLOS-only file is gated behind other
		// implementations' features, so it drops out while keeping its graph slot.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "main")
				               (:file "extended" :depends-on ("main") :if-feature (:or :sbcl :abcl))))""");
		assertThat(system.files()).containsExactly("main.lisp");
	}

	@Test
	void ifFeatureEnabledComponentKeepsItsFiles() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "main" :if-feature :rontolisp)
				               (:file "extra" :if-feature (:not :sbcl))))""");
		assertThat(system.files()).containsExactly("main.lisp", "extra.lisp");
	}

	@Test
	void ifFeatureDisabledComponentStillSatisfiesDependencies() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "b" :depends-on ("a"))
				               (:file "a" :if-feature :sbcl)))""");
		assertThat(system.files()).containsExactly("b.lisp");
	}

	@Test
	void ifFeatureOnAModuleDropsTheWholeModule() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:module "impl" :if-feature :sbcl :components ((:file "sbcl")))
				               (:file "main")))""");
		assertThat(system.files()).containsExactly("main.lisp");
	}

	@Test
	void ifFeatureIsEvaluatedAgainstTheGivenFeatures() {
		AsdfSystems.LispSystem system = AsdfSystems.parseDefsystem(
				form("(asdf:defsystem :lib :components ((:file \"jvm\" :if-feature :rontolisp-jvm)))"), null,
				Features.JVM);
		assertThat(system.files()).containsExactly("jvm.lisp");
	}

	@Test
	void aTopLevelReadEvalGuardIsIgnored() {
		// The ASDF-version-guard idiom: a leading top-level #. form is skipped, silently
		// -- nothing consumes its value, so nothing may complain about it.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				#.(unless (uiop-version<= "3.1" (asdf-version)) (error "too old"))
				(defsystem :lib :components ((:file "main")))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
	}

	@Test
	void loadAsdHonorsFeatureConditionals() {
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defsystem :lib
				  :components (#+rontolisp (:file "main")
				               #+sbcl (:file "sbcl-only")))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
	}

	@Test
	void designatorsAcceptUninternedSymbols() {
		// The portable defsystem idiom spells names #:lib.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem #:lib
				  :depends-on (#:other)
				  :components ((:file "main")))""");
		assertThat(system.name()).isEqualTo("lib");
		assertThat(system.dependsOn()).containsExactly("other");
		assertThat(AsdfSystems.loadSystemName(form("(asdf:load-system #:lib)"))).isEqualTo("lib");
	}

	@Test
	void loadSystemNameMatchesLiteralDesignators() {
		assertThat(AsdfSystems.loadSystemName(form("(asdf:load-system \"lib\")"))).isEqualTo("lib");
		assertThat(AsdfSystems.loadSystemName(form("(asdf:load-system :lib)"))).isEqualTo("lib");
		assertThat(AsdfSystems.loadSystemName(form("(asdf:load-system 'lib)"))).isEqualTo("lib");
		assertThat(AsdfSystems.loadSystemName(form("(load \"lib.lisp\")"))).isNull();
	}

	@Test
	void loadSystemNameRejectsAComputedName() {
		assertThatThrownBy(() -> AsdfSystems.loadSystemName(form("(asdf:load-system (concatenate 'string \"l\"))")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("literal system name");
	}

	@Test
	void locateSearchesDirectoriesInOrder() {
		SourceLoader loader = loaderOf(Map.of("registry/lib.asd", "(defsystem :lib)"));
		assertThat(AsdfSystems.locate("lib", List.of("proj", "registry"), loader)).isNotNull()
			.extracting(AsdfSystems.LocatedAsd::path)
			.isEqualTo("registry/lib.asd");
		assertThat(AsdfSystems.locate("lib", List.of("proj"), loader)).isNull();
	}

	@Test
	void locateUsesThePrimaryNameForASecondarySystem() {
		SourceLoader loader = loaderOf(Map.of("lib.asd", "(defsystem :lib)"));
		assertThat(AsdfSystems.locate("lib/tests", List.of(""), loader)).isNotNull()
			.extracting(AsdfSystems.LocatedAsd::path)
			.isEqualTo("lib.asd");
	}

	@Test
	void parsesTheClPostgresAsdHeaderShape() {
		// The verbatim cl-postgres.asd header shape: defpackage +
		// in-package, #+/#- conditional defparameters feeding #. component names, and
		// (:feature ...) clauses inside :depends-on. rontolisp advertises :unicode, so
		// *unicode* is true and #.*string-file* resolves to "strings-utf-8".
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defpackage :cl-postgres-system
				  (:use :common-lisp :asdf))
				(in-package :cl-postgres-system)

				(defparameter *unicode*
				  #+(or sb-unicode unicode ics openmcl-unicode-strings abcl) t
				  #-(or sb-unicode unicode ics openmcl-unicode-strings abcl) nil)
				(defparameter *string-file* (if *unicode* "strings-utf-8" "strings-ascii"))

				(defsystem "cl-postgres"
				  :description "Low-level client library for PostgreSQL"
				  :author "Marijn Haverbeke <marijnh@gmail.com>"
				  :license "zlib"
				  :version "1.33.11"
				  :depends-on ("md5" "split-sequence" "ironclad" "cl-base64" "uax-15"
				                     (:feature (:or :allegro :ccl :clisp :genera
				                                :armedbear :cmucl :lispworks :ecl)
				                               "usocket")
				                     (:feature :sbcl (:require :sb-bsd-sockets)))
				  :components
				  ((:module "cl-postgres"
				    :components ((:file "package")
				                 (:file "trivial-utf-8" :depends-on ("package"))
				                 (:file #.*string-file*
				                  :depends-on ("package" "trivial-utf-8"))
				                 (:file "communicate"
				                  :depends-on (#.*string-file*))))))""", "proj/cl-postgres.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		AsdfSystems.LispSystem system = systems.get(0);
		assertThat(system.name()).isEqualTo("cl-postgres");
		// The usocket clause is feature-gated to implementations without built-in
		// sockets and the (:require ...) clause to sbcl; both drop here.
		assertThat(system.dependsOn()).containsExactly("md5", "split-sequence", "ironclad", "cl-base64", "uax-15");
		assertThat(system.files()).containsExactly("cl-postgres/package.lisp", "cl-postgres/trivial-utf-8.lisp",
				"cl-postgres/strings-utf-8.lisp", "cl-postgres/communicate.lisp");
	}

	@Test
	void parsesTheVendoredAlexandriaAsd() throws Exception {
		// The verbatim alexandria.asd (vendored under src/test/resources/alexandria) is
		// the richest ORDERING case on the loadable list: two :modules, a :static-file
		// per module that must contribute no source while keeping its place, per-file
		// :depends-on in an order that is NOT the declared one (io comes before the
		// macros/lists/types it needs), and an :in-order-to test-op clause the data-only
		// front end tolerates and ignores. Pinned as data, so a regression in the
		// topological sort shows up here rather than as a mid-load "undefined function"
		// in AlexandriaE2eTest.
		String source = java.nio.file.Files
			.readString(java.nio.file.Path.of("src", "test", "resources", "alexandria", "alexandria.asd"));
		List<AsdfSystems.LispSystem> systems = loadAsd(source, "alexandria/alexandria.asd", Features.INTERPRETER);
		// The file defines two systems: alexandria and the secondary alexandria/tests
		// (whose own :depends-on carries the #+sbcl/#-sbcl pair -- :rt survives here).
		assertThat(systems).extracting(AsdfSystems.LispSystem::name).containsExactly("alexandria", "alexandria/tests");
		assertThat(systems.get(1).dependsOn()).containsExactly("alexandria", "rt");
		AsdfSystems.LispSystem system = systems.get(0);
		assertThat(system.name()).isEqualTo("alexandria");
		assertThat(system.dependsOn()).isEmpty();
		assertThat(system.files()).containsExactly(ALEXANDRIA_FILES);
		// Every dependency of every component precedes it, and no :static-file
		// (LICENCE, the two tests.lisp) contributes a source file.
		assertThat(system.files()).doesNotContain("alexandria-1/tests.lisp", "alexandria-2/tests.lisp", "LICENCE");
		assertThat(system.files().indexOf("alexandria-1/package.lisp")).isZero();
		assertThat(system.files().indexOf("alexandria-1/macros.lisp"))
			.isLessThan(system.files().indexOf("alexandria-1/io.lisp"));
		assertThat(system.files().indexOf("alexandria-1/functions.lisp"))
			.isLessThan(system.files().indexOf("alexandria-1/lists.lisp"));
	}

	@Test
	void featureDependencyContributesWhenEnabled() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :depends-on ("base" (:feature :rontolisp "extra") (:feature :sbcl "sbcl-only")))""");
		assertThat(system.dependsOn()).containsExactly("base", "extra");
	}

	@Test
	void parsesTheBundledPostmodernReplacementAsd() {
		// The .asd upstream postmodern ships opens with an eval-when that pushes its two
		// features, which the data-only front end cannot read; AsdOverrides substitutes
		// this replacement. Pin the resolved graph: the MOP build is ON (table.lisp in,
		// deftable after it, closer-mop through upstream's (:feature ...) clause),
		// global-vars (declared upstream, zero call sites) is gone, and cl-ppcre +
		// uax-15 (called by the sources, never declared upstream) are present.
		String source = AsdOverrides.replacementSource("postmodern.asd");
		assertThat(source).isNotNull();
		List<AsdfSystems.LispSystem> systems = loadAsd(source, "sw/postmodern.asd", Features.INTERPRETER);
		assertThat(systems).hasSize(1);
		AsdfSystems.LispSystem system = systems.get(0);
		assertThat(system.name()).isEqualTo("postmodern");
		assertThat(system.dependsOn()).containsExactly("alexandria", "bordeaux-threads", "cl-postgres", "s-sql",
				"split-sequence", "uiop", "cl-ppcre", "uax-15", "closer-mop");
		// Both features are declared statically (upstream pushes them from an
		// eval-when, which the reader never sees): the lock sites take their
		// #+postmodern-thread-safe branch, package.lisp/table.lisp/deftable.lisp/
		// json-encoder.lisp their #+postmodern-use-mop branches.
		assertThat(system.features()).containsExactly("postmodern-thread-safe", "postmodern-use-mop");
		assertThat(system.files()).containsExactly("postmodern/package.lisp", "postmodern/config.lisp",
				"postmodern/connect.lisp", "postmodern/json-encoder.lisp", "postmodern/query.lisp",
				"postmodern/prepare.lisp", "postmodern/roles.lisp", "postmodern/util.lisp",
				"postmodern/transaction.lisp", "postmodern/namespace.lisp", "postmodern/execute-file.lisp",
				"postmodern/table.lisp", "postmodern/deftable.lisp");
	}

	@Test
	void thePostmodernMopBuildIsAFeatureFlip() {
		// The :if-feature / (:feature ...) clauses stay verbatim in the replacement so
		// the DAO layer rides the feature, not a file edit: with the declared features
		// stripped of :postmodern-use-mop, table.lisp (and the closer-mop dependency)
		// would leave the build again -- pinned by re-parsing the same source with the
		// declaration line reduced to :postmodern-thread-safe alone.
		String source = AsdOverrides.replacementSource("postmodern.asd");
		assertThat(source).isNotNull();
		String nonMop = source.replace(":rontolisp-features (:postmodern-thread-safe :postmodern-use-mop)",
				":rontolisp-features (:postmodern-thread-safe)");
		assertThat(nonMop).isNotEqualTo(source);
		List<AsdfSystems.LispSystem> systems = loadAsd(nonMop, "sw/postmodern.asd", Features.INTERPRETER);
		assertThat(systems.get(0).files()).doesNotContain("postmodern/table.lisp").contains("postmodern/deftable.lisp");
		assertThat(systems.get(0).dependsOn()).doesNotContain("closer-mop");
	}

	@Test
	void aModulePathnameDecouplesTheComponentNameFromItsDirectory() {
		// quri's shape: the module is NAMED uri-classes (so a sibling can depend on
		// that name) but its files live in src/uri/.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:module "src"
				                :components ((:file "uri")
				                             (:module "uri-classes"
				                              :pathname "uri"
				                              :depends-on ("uri")
				                              :components ((:file "http")))))))
				""");
		assertThat(system.files()).containsExactly("src/uri.lisp", "src/uri/http.lisp");
	}

	@Test
	void anEmptyModulePathnameAddsNoDirectoryLevel() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:module "flat" :pathname "" :components ((:file "a")))))
				""");
		assertThat(system.files()).containsExactly("a.lisp");
	}

	@Test
	void aFilePathnameNamesTheSourceFile() {
		// A string gets the class's extension as the component name would have, even
		// past a dot; a #P literal names its file verbatim (SBCL 2.2.9's ASDF 3.3.1).
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "one" :pathname "one.cl")
				               (:file "two" :pathname "other")
				               (:file "three" :pathname #P"three.cl")
				               (:file "four" :pathname #P"four")
				               (:cl-source-file.cl "five" :pathname "five.x")))
				""");
		assertThat(system.files()).containsExactly("one.cl.lisp", "other.lisp", "three.cl", "four", "five.x.cl");
	}

	@Test
	void aComputedComponentPathnameIsAHardError() {
		assertThatThrownBy(() -> parse("""
				(asdf:defsystem :lib
				  :components ((:module "m" :pathname (foo) :components ((:file "a")))))
				""")).isInstanceOf(IllegalStateException.class).hasMessageContaining(":pathname");
	}

	@Test
	void componentFeatureDependencyIsDroppedWhenTheFeatureIsOff() {
		// postmodern's deftable depends on the DAO layer only in the MOP build. The
		// gated component keeps its place in the graph (it is :if-feature'd, so it
		// contributes no source) and the dependency simply disappears, so the
		// remaining components still order.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "query")
				               (:file "table" :depends-on ("query") :if-feature :postmodern-use-mop)
				               (:file "deftable" :depends-on
				                      ("query" (:feature :postmodern-use-mop "table")))))""");
		assertThat(system.files()).containsExactly("query.lisp", "deftable.lisp");
	}

	@Test
	void componentFeatureDependencyContributesWhenTheFeatureIsOn() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :components ((:file "deftable" :depends-on ((:feature :rontolisp "table")))
				               (:file "table")))""");
		// deftable really depends on table now, so the declaration order is reversed.
		assertThat(system.files()).containsExactly("table.lisp", "deftable.lisp");
	}

	@Test
	void featureDependencyIgnoresElementsPastTheDependency() {
		// Real ASDF's :feature combinator reads exactly the feature expression and the
		// first dependency; upstream postmodern's deftable carries a third element
		// ("config") that has never had an effect. Erroring on it would make a
		// widely-deployed .asd unreadable.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem :lib
				  :depends-on ((:feature :rontolisp "base" "ignored"))
				  :components ((:file "deftable" :depends-on
				                      ("query" (:feature :rontolisp "table" "ignored")))
				               (:file "query")
				               (:file "table")))""");
		assertThat(system.dependsOn()).containsExactly("base");
		assertThat(system.files()).containsExactly("query.lisp", "table.lisp", "deftable.lisp");
	}

	@Test
	void featureDependencyWithoutADependencyIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :depends-on ((:feature :rontolisp)))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("(:feature FEATURE-EXPR DEPENDENCY-DEF)");
	}

	@Test
	void requireDependencyIsAHardError() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :depends-on ((:require :sb-bsd-sockets)))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("(:require ...) is not supported");
	}

	@Test
	void aReadEvalReadsWhatTheFileComputedAboveIt() {
		// A defparameter runs in the image, whatever its value form computes, and a #.
		// in a load-bearing option reads it there -- cl-postgres's #.*string-file*, with
		// a value no data parse could have computed.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defparameter *main* (concatenate 'string "ma" "in"))
				(defsystem :lib :components ((:file #.*main*)))""", "lib.asd", Features.INTERPRETER);
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
	}

	@Test
	void unresolvableReadEvalInIgnoredMetadataIsSilent() {
		// A #. in ignored metadata (the :version read-file indirection) must not fail
		// the parse -- and must not SAY anything either: the option loop throws the value
		// away one line later, so a warning about it is noise with nothing to act on.
		List<AsdfSystems.LispSystem> systems = loadCapturingStderr("""
				(defsystem :lib
				  :version #.(uiop:read-file-form "version.sexp")
				  :components ((:file "main")))""", "lib.asd");
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
		assertThat(stderr).isEmpty();
	}

	@Test
	void theClProjectLongDescriptionSkeletonIsSilent() {
		// Verbatim myway.asd (the cl-project skeleton every fukamachi library carries):
		// a :long-description that opens the project's README at load time. Seven of
		// these are on the ningle/clack dependency graph, and each one used to print a
		// 370-character warning about a value :long-description discards.
		List<AsdfSystems.LispSystem> systems = loadCapturingStderr("""
				(defsystem myway
				  :version "0.1.0"
				  :author "Eitaro Fukamachi"
				  :license "LLGPL"
				  :depends-on (:cl-ppcre :quri)
				  :components ((:module "src"
				                :components ((:file "myway"))))
				  :description "Sinatra-compatible routing library."
				  :long-description
				  #.(with-open-file (stream (merge-pathnames
				                             #p"README.markdown"
				                             (or *load-pathname* *compile-file-pathname*))
				                            :if-does-not-exist nil
				                            :direction :input)
				      (when stream
				        (let ((seq (make-array (file-length stream)
				                               :element-type 'character
				                               :fill-pointer t)))
				          (setf (fill-pointer seq) (read-sequence seq stream))
				          seq)))
				  :in-order-to ((test-op (test-op myway-test))))""", "myway/myway.asd");
		assertThat(systems.get(0).name()).isEqualTo("myway");
		assertThat(systems.get(0).dependsOn()).containsExactly("cl-ppcre", "quri");
		assertThat(systems.get(0).files()).containsExactly("src/myway.lisp");
		assertThat(stderr).isEmpty();
	}

	@Test
	void aPerformBodyReadEvalReadsInTheImage() {
		// Prove's consumers: test-op's :after spelling (ASDF's own method does nothing,
		// so it is the body that runs) and a #. the image reads. One the image cannot
		// read drops the clause, silently: the option complains about nothing.
		List<AsdfSystems.LispSystem> systems = loadCapturingStderr("""
				(defsystem "lib-test"
				  :depends-on ("lib")
				  :components ((:file "main"))
				  :perform (test-op :after (op c)
				                    (funcall (intern #.(string :run-test-system) :prove-asdf) c)))
				(defsystem "lib-test/unread"
				  :perform (test-op (op c) #.(error "unreadable")))""", "lib-test.asd");
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
		assertThat(stderr).isEmpty();
		AsdfSystems.TestOp testOp = systems.get(0).testOp();
		assertThat(testOp).isNotNull();
		assertThat(testOp.body().get(0).print()).isEqualTo("(FUNCALL (INTERN \"RUN-TEST-SYSTEM\" :PROVE-ASDF) C)");
		assertThat(systems.get(1).testOp()).isNull();
	}

	@Test
	void recordsATestOpPerformBodyWithAsdfUserResolution() {
		// fukamachi's shape: :perform (test-op (op c) (symbol-call :rove :run c)). The
		// bare symbol-call resolves the way asdf-user would resolve it -- to the uiop
		// home spelling -- while the parameter symbols stay as written.
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem "lib/tests"
				  :components ((:file "main"))
				  :perform (test-op (op c) (symbol-call :rove :run c)))""");
		AsdfSystems.TestOp testOp = system.testOp();
		assertThat(testOp).isNotNull();
		assertThat(testOp.params()).hasSize(2);
		assertThat(testOp.body()).hasSize(1);
		assertThat(testOp.body().get(0).print())
			.isEqualTo("(" + am.ik.rontolisp.UiopExports.qualified("SYMBOL-CALL") + " :ROVE :RUN C)");
	}

	@Test
	void recordsATestOpPerformBodyWritingTheUiopPrefixItself() {
		// The other half of the same resolution: a .asd may spell the call
		// uiop:symbol-call (or uiop::, or the home sub-package) instead of leaning on
		// asdf-user's :use. Only the HOME spelling has a definition behind it, so an
		// explicit uiop-family prefix has to be rewritten here too -- left as written it
		// reached the perform body as "The function UIOP:SYMBOL-CALL is undefined", while
		// the identical call in a .lisp file worked.
		String home = am.ik.rontolisp.UiopExports.qualified("SYMBOL-CALL");
		for (String written : List.of("uiop:symbol-call", "uiop::symbol-call", home.toLowerCase())) {
			AsdfSystems.LispSystem system = parse("""
					(asdf:defsystem "lib/tests"
					  :components ((:file "main"))
					  :perform (test-op (op c) (%s :rove :run c)))""".formatted(written));
			AsdfSystems.TestOp testOp = system.testOp();
			assertThat(testOp).isNotNull();
			assertThat(testOp.body().get(0).print()).as(written).isEqualTo("(" + home + " :ROVE :RUN C)");
		}
	}

	@Test
	void recordsTheInOrderToTestOpChain() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem "lib"
				  :components ((:file "main"))
				  :in-order-to ((test-op (test-op "lib/tests"))))""");
		assertThat(system.testOpEdges()).containsExactly("lib/tests");
		assertThat(system.testOp()).isNull();
	}

	@Test
	void aPerformBodyNamingAnAsdfReaderQualifiesIt() {
		AsdfSystems.LispSystem system = parse("""
				(asdf:defsystem "lib/tests"
				  :components ((:file "main"))
				  :perform (test-op (o c) (run-tests (component-name c))))""");
		AsdfSystems.TestOp testOp = system.testOp();
		assertThat(testOp).isNotNull();
		assertThat(testOp.body().get(0).print()).isEqualTo("(RUN-TESTS (ASDF:COMPONENT-NAME C))");
	}

	@Test
	void anUnresolvableReadEvalInDependsOnIsAHardError() {
		// The other half of the same rule: where the value DECIDES something, a silent
		// nil drops a dependency and surfaces much later as an undefined symbol far from
		// the cause, so the parse fails naming the .asd and the clause instead.
		assertThatThrownBy(() -> loadAsd("""
				(defsystem :lib
				  :depends-on ("base" #.(uiop:read-file-form "extra.sexp"))
				  :components ((:file "main")))""", "proj/lib.asd", Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("proj/lib.asd")
			.hasMessageContaining(":depends-on")
			.hasMessageContaining("READ-FILE-FORM");
	}

	@Test
	void anUnresolvableReadEvalInComponentsIsAHardError() {
		// Same rule one level down: an unresolvable #. inside :components would silently
		// REMOVE a source file from the system (the cffi-toolchain :if-feature shape).
		assertThatThrownBy(() -> loadAsd("""
				(defsystem :lib
				  :components ((:file "main")
				               (:file "bundle" :if-feature (#.(if (no-such-operator) :or :and)))))""", "proj/lib.asd",
				Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("proj/lib.asd")
			.hasMessageContaining(":components")
			.hasMessageContaining("NO-SUCH-OPERATOR");
	}

	@Test
	void anUnreadableReadEvalIsSilentInMetadataAndNamedWhereItDecides() {
		// A #. whose datum the lexer cannot even re-lex reaches the parse as raw source
		// text rather than as a warning: same consumer-decides rule, so it is dropped
		// with the metadata and quoted verbatim where it would pick a dependency.
		List<AsdfSystems.LispSystem> systems = loadCapturingStderr("""
				(defsystem :lib
				  :long-description #.,readme
				  :components ((:file "main")))""", "lib.asd");
		assertThat(systems.get(0).files()).containsExactly("main.lisp");
		assertThat(stderr).isEmpty();
		assertThatThrownBy(() -> loadAsd("""
				(defsystem :lib :depends-on (#.,extra) :components ((:file "main")))""", "proj/lib.asd",
				Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("proj/lib.asd")
			.hasMessageContaining(":depends-on")
			.hasMessageContaining(",extra");
	}

	@Test
	void aSystemPathnameIsAPrefixForEveryComponent() {
		// lack.asd's shape: the system says :pathname "src" once and then names its
		// components bare.
		AsdfSystems.LispSystem system = parse("""
				(defsystem "lack"
				  :depends-on ("lack-component" "lack-util")
				  :pathname "src"
				  :components ((:file "lack" :depends-on ("builder"))
				               (:file "builder")))""");
		assertThat(system.dependsOn()).containsExactly("lack-component", "lack-util");
		assertThat(system.files()).containsExactly("src/builder.lisp", "src/lack.lisp");
	}

	@Test
	void aSystemPathnameComposesWithModulesAndComponentPathnames() {
		// The prefix nests: a module adds its own level inside it, and a component-level
		// :pathname still names the file within the composed directory.
		AsdfSystems.LispSystem system = parse("""
				(defsystem :lib
				  :pathname "src/"
				  :components ((:file "one")
				               (:file "two" :pathname "other")
				               (:module "sub" :components ((:file "three")))))""");
		assertThat(system.files()).containsExactly("src/one.lisp", "src/other.lisp", "src/sub/three.lisp");
		// A #P literal is constant data: read as the namestring (clingon's modules).
		AsdfSystems.LispSystem literals = parse("""
				(defsystem :lib
				  :pathname #P"src/"
				  :components ((:file "one" :pathname #P"other.lisp")
				               (:module "sub" :pathname #P"dir/" :components ((:file "three")))))""");
		assertThat(literals.files()).containsExactly("src/other.lisp", "src/dir/three.lisp");
	}

	@Test
	void anEmptySystemPathnameAddsNoDirectoryLevel() {
		AsdfSystems.LispSystem system = parse("""
				(defsystem :lib :pathname "" :components ((:file "main")))""");
		assertThat(system.files()).containsExactly("main.lisp");
	}

	@Test
	void aComputedSystemPathnameIsAHardError() {
		assertThatThrownBy(() -> parse("(defsystem :lib :pathname (foo) :components ((:file \"a\")))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(":pathname expects a namestring literal");
	}

	@Test
	void parsesTheVerbatimLackAsd() {
		// The whole upstream lack.asd (lack-20260101-git): the :pathname system, the
		// eighteen one-line alias systems, and the lack/tests system whose :pathname,
		// nested :module, #+todo-guarded component and :perform must all parse.
		List<AsdfSystems.LispSystem> systems = loadAsd("""
				(defsystem "lack"
				  :version "0.3.0"
				  :author "Eitaro Fukamachi"
				  :license "MIT"
				  :depends-on ("lack-component"
				               "lack-util")
				  :pathname "src"
				  :components ((:file "lack" :depends-on ("builder"))
				               (:file "builder"))
				  :description "A minimal Clack"
				  :in-order-to ((test-op (test-op "lack/tests"))))

				(defsystem "lack/component" :depends-on ("lack-component"))
				(defsystem "lack/middleware/backtrace" :depends-on ("lack-middleware-backtrace"))

				(defsystem "lack/tests"
				  :depends-on ("lack" "lack/component" "rove")
				  :pathname "tests"
				  :serial t
				  :components ((:file "builder")
				               (:file "util")
				               (:module "middleware"
				                :components
				                ((:file "static")
				                 (:file "auth/basic")))
				               (:module "session"
				                :components
				                ((:module "store"
				                  :components
				                  ((:file "dbi")
				                   #+todo
				                   (:file "redis"))))))
				  :perform (test-op (op c) (symbol-call :rove :run c)))""", "lack/lack.asd", Features.INTERPRETER);
		assertThat(systems.stream().map(AsdfSystems.LispSystem::name)).containsExactly("lack", "lack/component",
				"lack/middleware/backtrace", "lack/tests");
		assertThat(systems.get(0).files()).containsExactly("src/builder.lisp", "src/lack.lisp");
		assertThat(systems.get(0).baseDir()).isEqualTo("lack");
		assertThat(systems.get(1).dependsOn()).containsExactly("lack-component");
		assertThat(systems.get(1).files()).isEmpty();
		// :serial t makes the modules follow the two files; the #+todo component is
		// read-suppressed, so the store module contributes dbi.lisp alone.
		assertThat(systems.get(3).files()).containsExactly("tests/builder.lisp", "tests/util.lisp",
				"tests/middleware/static.lisp", "tests/middleware/auth/basic.lisp", "tests/session/store/dbi.lisp");
	}

	@Test
	void loadSystemNameIgnoresKeywordOptions() {
		// lack's find-package-or-load spells its runtime reload
		// (asdf:load-system name :verbose nil).
		assertThat(AsdfSystems.loadSystemName(form("(asdf:load-system \"lib\" :verbose nil)"))).isEqualTo("lib");
		assertThat(AsdfSystems.loadSystemName(form("(asdf:load-system :lib :force t :verbose nil)"))).isEqualTo("lib");
	}

	@Test
	void loadSystemNameRejectsANonKeywordSecondArgument() {
		// The shape is still checked, so a second system name is an error rather than a
		// silently dropped load.
		assertThatThrownBy(() -> AsdfSystems.loadSystemName(form("(asdf:load-system \"a\" \"b\" \"c\")")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("expects a keyword option");
		assertThatThrownBy(() -> AsdfSystems.loadSystemName(form("(asdf:load-system \"a\" :verbose)")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("expects :option value pairs");
	}

	// --- :class :package-inferred-system -------------------------------------------

	/** The verbatim ningle.asd (ningle 0.3.0, LLGPL): the whole file, nothing elided. */
	private static final String NINGLE_ASD = """
			(defsystem "ningle"
			  :class :package-inferred-system
			  :version "0.3.0"
			  :author "Eitaro Fukamachi"
			  :license "LLGPL"
			  :depends-on ("ningle/main")
			  :description "Super micro framework for Common Lisp."
			  :in-order-to ((test-op (test-op "ningle-test"))))

			(register-system-packages "lack-component" '(#:lack.component))
			(register-system-packages "lack-request" '(#:lack.request))
			(register-system-packages "lack-response" '(#:lack.response))
			""";

	/** The leading defpackage of each of ningle's four sources, verbatim. */
	private static final Map<String, String> NINGLE_FILES = Map.of("sw/ningle/main.lisp", """
			(uiop:define-package #:ningle
			  (:nicknames #:ningle/main)
			  (:use #:cl)
			  (:use-reexport #:ningle/app
			                 #:ningle/context)
			  (:import-from #:myway
			                #:next-route)
			  (:export #:next-route))
			(in-package #:ningle)
			""", "sw/ningle/app.lisp", """
			(defpackage #:ningle/app
			  (:nicknames #:ningle.app)
			  (:use #:cl)
			  (:shadowing-import-from #:ningle/context
			                          #:*context*)
			  (:import-from #:ningle/route
			                #:ningle-route)
			  (:import-from #:lack.request
			                #:request-headers)
			  (:import-from #:lack.response
			                #:response-body)
			  (:import-from #:lack.component
			                #:lack-component)
			  (:import-from #:myway
			                #:make-mapper)
			  (:import-from #:alexandria
			                #:delete-from-plist)
			  (:export #:app))
			(in-package #:ningle/app)
			""", "sw/ningle/context.lisp", """
			(defpackage #:ningle/context
			  (:nicknames #:ningle.context)
			  (:use #:cl)
			  (:export #:*context*))
			(in-package #:ningle/context)
			""", "sw/ningle/route.lisp", """
			(defpackage #:ningle/route
			  (:nicknames #:ningle.route)
			  (:use #:cl)
			  (:import-from #:myway
			                #:route)
			  (:export #:ningle-route))
			(in-package #:ningle/route)
			""");

	private static Map<String, AsdfSystems.LispSystem> registryOf(List<AsdfSystems.LispSystem> systems) {
		Map<String, AsdfSystems.LispSystem> registry = new java.util.HashMap<>();
		for (AsdfSystems.LispSystem system : systems) {
			registry.put(system.name(), system);
		}
		return registry;
	}

	private static AsdfSystems.LispSystem registered(Map<String, AsdfSystems.LispSystem> registry, String name) {
		AsdfSystems.LispSystem system = registry.get(name);
		assertThat(system).as(name).isNotNull();
		return java.util.Objects.requireNonNull(system);
	}

	@Test
	void parsesTheVerbatimNingleAsd() {
		// The .asd names ONE sub-system and no components at all: everything the load
		// needs beyond "ningle/main" is reachable only through the component files.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		List<AsdfSystems.LispSystem> systems = loadAsd(NINGLE_ASD, "sw/ningle/ningle.asd", Features.INTERPRETER,
				systemPackages);
		assertThat(systems).hasSize(1);
		AsdfSystems.LispSystem ningle = systems.get(0);
		assertThat(ningle.name()).isEqualTo("ningle");
		assertThat(ningle.dependsOn()).containsExactly("ningle/main");
		assertThat(ningle.files()).isEmpty();
		// No :pathname, so sub-system names resolve beside the .asd.
		assertThat(ningle.packageInferredDir()).isEmpty();
		assertThat(systemPackages).containsOnly(entry("lack.component", "lack-component"),
				entry("lack.request", "lack-request"), entry("lack.response", "lack-response"));
	}

	@Test
	void anOrdinarySystemIsNotPackageInferred() {
		assertThat(parse("(asdf:defsystem :lib :components ((:file \"main\")))").packageInferredDir()).isNull();
	}

	@Test
	void packageInferredSubSystemsAreDerivedFromTheirFilesDefpackage() {
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd(NINGLE_ASD, "sw/ningle/ningle.asd", Features.INTERPRETER, systemPackages));
		AsdfSystems.inferPackageInferredSystems("ningle/main", registry, systemPackages, loaderOf(NINGLE_FILES),
				Features.INTERPRETER);
		// One pass derives the whole closure reachable from ningle/main, so the .asd is
		// not re-read once per sub-system.
		assertThat(registry).containsOnlyKeys("ningle", "ningle/main", "ningle/app", "ningle/context", "ningle/route");
		AsdfSystems.LispSystem main = registered(registry, "ningle/main");
		assertThat(main.files()).containsExactly("main.lisp");
		assertThat(main.baseDir()).isEqualTo("sw/ningle");
		// :use-reexport contributes every package it names; :import-from only its first.
		assertThat(main.dependsOn()).containsExactly("ningle/app", "ningle/context", "myway");
		// :use #:cl drops out, :nicknames/:export contribute nothing, and the three
		// lack.* packages resolve through register-system-packages -- without that map
		// this would ask for a system called lack.request.
		assertThat(registered(registry, "ningle/app").dependsOn()).containsExactly("ningle/context", "ningle/route",
				"lack-request", "lack-response", "lack-component", "myway", "alexandria");
		assertThat(registered(registry, "ningle/context").dependsOn()).isEmpty();
		assertThat(registered(registry, "ningle/route").dependsOn()).containsExactly("myway");
		// A derived sub-system is a component file, never itself a root for more names
		// -- but its runtime metaobject is still an asdf:package-inferred-system
		// instance, real ASDF's shape (the branch rove's run-system typecase takes).
		assertThat(registered(registry, "ningle/route").packageInferredDir()).isNull();
		assertThat(registered(registry, "ningle/route").packageInferredClass()).isTrue();
		assertThat(registered(registry, "ningle").packageInferredClass()).isTrue();
	}

	@Test
	void aNestedSubSystemNameResolvesToANestedPath() {
		// rove's shape: rove/tests/main is tests/main.lisp, and rove/tests is defined by
		// the .asd itself so the derivation must not overwrite it.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(loadAsd("""
				(defsystem "rove"
				  :class :package-inferred-system
				  :depends-on ("rove/main"))
				(defsystem "rove/tests"
				  :class :package-inferred-system
				  :depends-on ("rove" "rove/tests/main"))""", "sw/rove/rove.asd", Features.INTERPRETER,
				systemPackages));
		SourceLoader loader = loaderOf(Map.of("sw/rove/tests/main.lisp", """
				(defpackage #:rove/tests/main
				  (:use #:cl #:rove/core/suite/package))""", "sw/rove/core/suite/package.lisp", """
				(defpackage #:rove/core/suite/package
				  (:use #:cl))"""));
		AsdfSystems.inferPackageInferredSystems("rove/tests/main", registry, systemPackages, loader,
				Features.INTERPRETER);
		assertThat(registered(registry, "rove/tests/main").files()).containsExactly("tests/main.lisp");
		assertThat(registered(registry, "rove/tests/main").dependsOn()).containsExactly("rove/core/suite/package");
		assertThat(registered(registry, "rove/core/suite/package").files()).containsExactly("core/suite/package.lisp");
		// The explicitly defined secondary system keeps its own :depends-on.
		assertThat(registered(registry, "rove/tests").dependsOn()).containsExactly("rove", "rove/tests/main");
	}

	@Test
	void thePrimarysPathnameIsWhereItsSubSystemsResolve() {
		// array-operations.asd's shape: :pathname "src/" plus a package-inferred class,
		// so array-operations/all is src/all.lisp.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(loadAsd("""
				(defsystem "array-operations"
				  :class :package-inferred-system
				  :pathname "src/"
				  :depends-on ("let-plus" "array-operations/all"))""", "sw/aops/array-operations.asd",
				Features.INTERPRETER, systemPackages));
		assertThat(registered(registry, "array-operations").packageInferredDir()).isEqualTo("src");
		AsdfSystems.inferPackageInferredSystems("array-operations/all", registry, systemPackages,
				loaderOf(Map.of("sw/aops/src/all.lisp", """
						(uiop:define-package :array-operations/all
						  (:nicknames :array-operations :aops)
						  (:use-reexport :array-operations/generic))""", "sw/aops/src/generic.lisp", """
						(defpackage :array-operations/generic (:use :cl))""")), Features.INTERPRETER);
		assertThat(registered(registry, "array-operations/all").files()).containsExactly("src/all.lisp");
		assertThat(registered(registry, "array-operations/generic").files()).containsExactly("src/generic.lisp");
	}

	@Test
	void aSubSystemCycleIsLeftToTheLoadersDependsOnCheck() {
		// Two siblings that name each other: the derivation registers both and stops,
		// rather than recursing until the stack ends. The cycle itself is reported by
		// the loader's own :depends-on guard, with the stack that reached it.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd("(defsystem \"lib\" :class :package-inferred-system :depends-on (\"lib/a\"))", "sw/lib/lib.asd",
						Features.INTERPRETER, systemPackages));
		AsdfSystems.inferPackageInferredSystems("lib/a", registry, systemPackages,
				loaderOf(Map.of("sw/lib/a.lisp", "(defpackage #:lib/a (:use #:cl #:lib/b))", "sw/lib/b.lisp",
						"(defpackage #:lib/b (:use #:cl #:lib/a))")),
				Features.INTERPRETER);
		assertThat(registry).containsOnlyKeys("lib", "lib/a", "lib/b");
		assertThat(registered(registry, "lib/a").dependsOn()).containsExactly("lib/b");
		assertThat(registered(registry, "lib/b").dependsOn()).containsExactly("lib/a");
	}

	@Test
	void aSubSystemOfAnOrdinarySystemIsNotDerived() {
		// Only a package-inferred PRIMARY roots sub-system names; a secondary name of an
		// ordinary system stays "the .asd does not define it", as before.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd("(defsystem \"lib\" :components ((:file \"main\")))", "sw/lib/lib.asd", Features.INTERPRETER,
						systemPackages));
		AsdfSystems.inferPackageInferredSystems("lib/tests", registry, systemPackages,
				loaderOf(Map.of("sw/lib/tests.lisp", "(defpackage #:lib/tests (:use #:cl))")), Features.INTERPRETER);
		assertThat(registry).containsOnlyKeys("lib");
	}

	@Test
	void aMissingSubSystemFileNamesThePathItLooked() {
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd("(defsystem \"lib\" :class :package-inferred-system)", "sw/lib/lib.asd", Features.INTERPRETER,
						systemPackages));
		assertThatThrownBy(() -> AsdfSystems.inferPackageInferredSystems("lib/missing", registry, systemPackages,
				loaderOf(Map.of()), Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("sw/lib/missing.lisp");
	}

	@Test
	void aSubSystemFileWithoutADefpackageAtAllIsAHardError() {
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd("(defsystem \"lib\" :class :package-inferred-system)", "sw/lib/lib.asd", Features.INTERPRETER,
						systemPackages));
		assertThatThrownBy(() -> AsdfSystems.inferPackageInferredSystems("lib/a", registry, systemPackages,
				loaderOf(Map.of("sw/lib/a.lisp", "(in-package #:lib)\n(defun f () 1)")), Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("sw/lib/a.lisp")
			.hasMessageContaining("no package definition form was found");
	}

	@Test
	void aDefpackageBehindAnInPackageHeaderStillNamesTheDependencies() {
		// rove's core/*.lisp shape: (in-package #:cl-user) first, the defpackage second.
		// Real ASDF (file-defpackage-form) reads forms until the first package
		// definition form, so the header must not hide the dependency graph.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd("(defsystem \"lib\" :class :package-inferred-system)", "sw/lib/lib.asd", Features.INTERPRETER,
						systemPackages));
		AsdfSystems.inferPackageInferredSystems("lib/a", registry, systemPackages, loaderOf(Map.of("sw/lib/a.lisp", """
				(in-package #:cl-user)
				(defpackage #:lib/a
				  (:use #:cl #:lib/b))
				(in-package #:lib/a)""", "sw/lib/b.lisp", "(defpackage #:lib/b (:use #:cl))")), Features.INTERPRETER);
		assertThat(registered(registry, "lib/a").dependsOn()).containsExactly("lib/b");
	}

	@Test
	void severalFormsMayPrecedeTheDefpackage() {
		// Not just in-package: anything ahead of the package definition form is skipped,
		// and a defpackage further down is NOT a second declaration to merge.
		Map<String, String> systemPackages = new java.util.HashMap<>();
		Map<String, AsdfSystems.LispSystem> registry = registryOf(
				loadAsd("(defsystem \"lib\" :class :package-inferred-system)", "sw/lib/lib.asd", Features.INTERPRETER,
						systemPackages));
		AsdfSystems.inferPackageInferredSystems("lib/a", registry, systemPackages, loaderOf(Map.of("sw/lib/a.lisp", """
				;; a comment, then two forms before the package declaration
				(in-package #:cl-user)
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (setf *read-default-float-format* 'double-float))
				(uiop:define-package #:lib/a
				  (:use #:cl)
				  (:import-from #:lib/b #:helper))
				(defpackage #:lib/a-internal (:use #:cl #:lib/c))""", "sw/lib/b.lisp",
				"(defpackage #:lib/b (:use #:cl))")), Features.INTERPRETER);
		assertThat(registered(registry, "lib/a").dependsOn()).containsExactly("lib/b");
		assertThat(registry).containsOnlyKeys("lib", "lib/a", "lib/b");
	}

	@Test
	void anUnsupportedClassNamesTheClause() {
		assertThatThrownBy(() -> parse("(asdf:defsystem :lib :class :my-system)"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unsupported :class")
			.hasMessageContaining(":package-inferred-system");
	}

	@Test
	void aPackageInferredSystemWithComponentsIsAHardError() {
		// The class means "there is no component list"; one that also lists components
		// is declaring two graphs, and the derived one would silently win.
		assertThatThrownBy(
				() -> parse("(asdf:defsystem :lib :class :package-inferred-system :components ((:file \"main\")))"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("has no :components");
	}

	@Test
	void registerSystemPackagesAcceptsEverySpelling() {
		Map<String, String> systemPackages = new java.util.HashMap<>();
		loadAsd("""
				(defsystem "lib")
				(register-system-packages "a-sys" '(#:a.one #:a.two))
				(register-system-packages :b-sys :b.one)
				(register-system-packages "c-sys" '("C.ONE"))""", "lib.asd", Features.INTERPRETER, systemPackages);
		assertThat(systemPackages).containsOnly(entry("a.one", "a-sys"), entry("a.two", "a-sys"),
				entry("b.one", "b-sys"), entry("c.one", "c-sys"));
	}

	@Test
	void registerSystemPackagesChecksItsShape() {
		assertThatThrownBy(() -> loadAsd("(register-system-packages \"a\")", "lib.asd", Features.INTERPRETER))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("REGISTER-SYSTEM-PACKAGES expects");
	}

}
