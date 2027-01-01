package am.ik.rontolisp.cli;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.codegen.jvm.JvmLispCompiler;
import am.ik.rontolisp.eval.DistClient;
import am.ik.rontolisp.eval.UserMacroExpander;
import am.ik.rontolisp.eval.DistTestSupport;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.SourceLoader;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReadException;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoadInlinerTest {

	// An in-memory SourceLoader so the tests need no files on disk.
	private static SourceLoader loaderOf(Map<String, String> files) {
		return path -> {
			String src = files.get(path);
			if (src == null) {
				throw new java.io.FileNotFoundException(path);
			}
			return src;
		};
	}

	private static List<LispVal> inline(String source, Map<String, String> files) {
		return LoadInliner.inline(LispReader.readAllFromString(source), loaderOf(files));
	}

	@Test
	void aProgramCarriesOnlyTheStubsAndMetadataItNames() {
		Map<String, String> files = Map.of("sq.asd", "(defsystem :sq :description \"Squares\")");
		java.util.function.Function<String, String> spliced = source -> inline(source, files).stream()
			.map(LispVal::print)
			.collect(java.util.stream.Collectors.joining(" "));
		assertThat(spliced.apply("(asdf:load-system :sq) (print (asdf:find-system :sq))")).contains("ASDF:FIND-SYSTEM")
			.doesNotContain("ASDF:TRAVERSE")
			.doesNotContain("Squares")
			.doesNotContain("SYSTEM-DEFINITION-SEARCH-FUNCTIONS");
		assertThat(spliced.apply("(print asdf:*system-definition-search-functions*)"))
			.contains("SYSDEF-SOURCE-REGISTRY-SEARCH");
		// The name, in the spelling of a package using asdf; the superclass it needs.
		assertThat(spliced.apply("""
				(asdf:load-system :sq)
				(defpackage :user-of-asdf (:use :cl :asdf))
				(in-package :user-of-asdf)
				(print (system-description (find-system :sq)))
				(print (traverse 'program-op "sq"))""")).contains("Squares")
			.contains("DEFMETHOD ASDF:TRAVERSE")
			.contains("ASDF:IMAGE-OP");
		// Where the registry gains a system, for what asks ahead of that.
		assertThat(spliced.apply("(print (asdf:registered-systems)) (asdf:load-system :sq)"))
			.contains("%ASDF-NOTE-REGISTERED (CL:QUOTE (\"sq\"))");
		assertThat(spliced.apply("""
				(defun systems () (asdf:registered-systems))
				(asdf:load-system :sq)
				(print (systems))""")).doesNotContain("%ASDF-NOTE-REGISTERED");
		// The definition a literal find-system reads; one with an error-p only asks, and
		// the call reports a system the file does not define.
		assertThat(spliced.apply("(asdf:find-system :sq)")).contains("((\"sq\" :SYSTEM");
		assertThat(spliced.apply("(asdf:find-system :sq nil)")).doesNotContain("((\"sq\" :SYSTEM");
		assertThat(spliced.apply("(asdf:find-system :sq/none)")).contains("(ASDF:FIND-SYSTEM :SQ/NONE)");
	}

	@Test
	void aLiteralSourceRegistryCallDecidesTheSearchWhileSplicing(@TempDir Path dir) throws Exception {
		// Ahead of and behind what it inherits, nothing of that once it ignores it, and
		// the search path again once cleared. A computed call is the program's alone.
		Path ahead = Files.createDirectories(dir.resolve("ahead"));
		Path path = Files.createDirectories(dir.resolve("path"));
		Path behind = Files.createDirectories(dir.resolve("behind"));
		Files.writeString(ahead.resolve("first.asd"), "(defsystem :first :description \"from ahead\")");
		Files.writeString(path.resolve("first.asd"), "(defsystem :first :description \"from the path\")");
		Files.writeString(path.resolve("second.asd"), "(defsystem :second :description \"from the path\")");
		Files.writeString(behind.resolve("second.asd"), "(defsystem :second :description \"from behind\")");
		Files.writeString(behind.resolve("third.asd"), "(defsystem :third :description \"from behind\")");
		SourceLoader loader = SourceLoader.fileSystem();
		List<String> systemPath = List.of(path.toString());
		String configured = """
				(asdf:initialize-source-registry
				 '(:source-registry (:directory "%s/") :inherit-configuration (:directory "%s/")))
				(asdf:load-system :first)
				(asdf:load-system :second)
				(asdf:load-system :third)
				(print (asdf:system-description (asdf:find-system :first)))""".formatted(ahead, behind);
		String printed = LoadInliner.inline(LispReader.readAllFromString(configured), loader, null, systemPath)
			.stream()
			.map(LispVal::print)
			.collect(java.util.stream.Collectors.joining(" "));
		assertThat(printed).contains("\"first\" :SYSTEM")
			.contains("from ahead")
			.contains("from the path")
			.contains("from behind");
		assertThat(printed).doesNotContain("\"second\" :DESCRIPTION \"from behind\"");
		assertThatThrownBy(() -> LoadInliner.inline(LispReader.readAllFromString("""
				(asdf:initialize-source-registry '(:source-registry :ignore-inherited-configuration))
				(asdf:load-system :first)"""), loader, null, systemPath))
			.hasMessageContaining("Component \"first\" not found");
		assertThat(LoadInliner.inline(LispReader.readAllFromString("""
				(asdf:initialize-source-registry '(:source-registry :ignore-inherited-configuration))
				(asdf:clear-source-registry)
				(asdf:load-system :first)"""), loader, null, systemPath)).isNotEmpty();
		assertThatThrownBy(() -> LoadInliner.inline(LispReader.readAllFromString("""
				(defvar *where* "%s/")
				(asdf:initialize-source-registry
				 (list :source-registry (list :directory *where*) :inherit-configuration))
				(asdf:load-system :third)""".formatted(behind)), loader, null, systemPath))
			.hasMessageContaining("Component \"third\" not found");
	}

	@Test
	void aClassLoadedCodeDefinesDecidesHowItsComponentIsSpliced() {
		// A primary load-op of its own defers the file, a :around does not, and a class
		// that is no cl-source-file has its file read by nothing (c.dat does not exist).
		Map<String, String> files = Map.of("tool.asd", "(defsystem :tool :components ((:file \"tool\")))", "tool.lisp",
				"""
						(defpackage :tool (:use :cl))
						(in-package :tool)
						(defclass later-file (asdf:cl-source-file) ())
						(defmethod asdf:perform ((op asdf:load-op) (c later-file)) nil)
						(defclass wrapped-file (asdf:cl-source-file) ())
						(defmethod asdf:perform :around ((op asdf:load-op) (c wrapped-file)) (call-next-method))
						(defclass data-file (asdf:source-file) () (:default-initargs :type "dat"))
						(import '(later-file wrapped-file data-file) :asdf)""", "app.asd", """
						(defsystem :app
						  :defsystem-depends-on (:tool)
						  :components ((:later-file "a") (:wrapped-file "b") (:data-file "c")))""", "a.lisp",
				"(print :a)", "b.lisp", "(print :b)");
		List<String> forms = inline("(asdf:load-system :app)", files).stream().map(LispVal::print).toList();
		assertThat(forms).contains("(%ASDF-COMPONENT \"app\" 0 :DEFERRED)", "(%ASDF-COMPONENT \"app\" 1)",
				"(%ASDF-COMPONENT \"app\" 2)", "(PRINT :A)", "(PRINT :B)");
	}

	@Test
	void inlinesTopLevelLoadInPlace() {
		List<LispVal> result = inline("(load \"core.lisp\") (print (f 5))",
				Map.of("core.lisp", "(defun f (x) (* x x))"));
		// (defun F ...) from the loaded file, bracketed with the file's load-context
		// marker pair (what *load-pathname* / *load-truename* lower from), then the
		// original (print (F 5)).
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-FILE \"core.lisp\" \"core.lisp\")",
				"(DEFUN F (X) (* X X))", "(%END-FILE)", "(PRINT (F 5))");
		// The spelling a package using no cl has, of the load and of the variable the
		// lowering's gate looks for.
		assertThat(am.ik.rontolisp.macro.LispMacroExpander
			.lowerLoadContextMarkers(
					inline("(cl:load \"core.lisp\")", Map.of("core.lisp", "(defvar *from* cl:*load-truename*)")))
			.stream()
			.map(LispVal::print)).containsExactly("(CL:SETQ CL:*LOAD-TRUENAME* \"core.lisp\")",
					"(DEFVAR *FROM* CL:*LOAD-TRUENAME*)", "(CL:SETQ CL:*LOAD-TRUENAME* NIL)");
	}

	@Test
	void inlinesALoadCarryingLiteralKeywordOptions() {
		// CL's load options do not change WHICH forms are loaded, so a keyworded load
		// splices exactly like a bare one -- the options are consumed with the form.
		List<LispVal> result = inline("(load \"core.lisp\" :verbose nil :print nil :external-format :utf-8)",
				Map.of("core.lisp", "(defun f (x) (* x x))"));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-FILE \"core.lisp\" \"core.lisp\")",
				"(DEFUN F (X) (* X X))", "(%END-FILE)");
	}

	@Test
	void aMissingFileUnderIfDoesNotExistNilBecomesNil() {
		// The path is literal, so the answer is decidable here: the nil the runtime load
		// would have returned, instead of the failed compile a missing splice is.
		List<LispVal> result = inline("(load \"gone.lisp\" :if-does-not-exist nil) (print 1)", Map.of());
		assertThat(result.stream().map(LispVal::print)).containsExactly("NIL", "(PRINT 1)");
		assertThatThrownBy(() -> inline("(load \"gone.lisp\")", Map.of())).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("cannot read file");
	}

	@Test
	void aComputedLoadOptionIsLeftToTheRuntimeLoad() {
		// Like a computed PATH: this pass does not guess what an expression answers, and
		// the runtime load understands the same options.
		List<LispVal> result = inline("(load \"core.lisp\" :if-does-not-exist (missingp))",
				Map.of("core.lisp", "(defun f (x) (* x x))"));
		assertThat(result.stream().map(LispVal::print))
			.containsExactly("(LOAD \"core.lisp\" :IF-DOES-NOT-EXIST (MISSINGP))");
	}

	@Test
	void inlineIsRecursive() {
		List<LispVal> result = inline("(load \"a.lisp\")",
				Map.of("a.lisp", "(load \"b.lisp\") (defun a () 1)", "b.lisp", "(defun b () 2)"));
		// The load-context brackets nest with the loads.
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-FILE \"a.lisp\" \"a.lisp\")",
				"(%BEGIN-FILE \"b.lisp\" \"b.lisp\")", "(DEFUN B NIL 2)", "(%END-FILE)", "(DEFUN A NIL 1)",
				"(%END-FILE)");
	}

	@Test
	void resolvesRelativePathsAgainstTheLoadingFile() {
		// The entry source lives in proj/; a top-level (load "core.lisp") resolves to
		// proj/core.lisp, and the nested (load "common.lisp") inside it resolves relative
		// to core.lisp's directory (proj/), not against the process working directory.
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("(load \"core.lisp\") (print (cube 3))"),
				loaderOf(Map.of("proj/core.lisp", "(load \"common.lisp\") (defun cube (x) (* x (sq x)))", //
						"proj/common.lisp", "(defun sq (x) (* x x))")),
				"proj");
		// The load-context marker carries both spellings: the path the load was CALLED
		// with (*load-pathname*) and the one it resolved to (*load-truename*).
		assertThat(result.stream().map(LispVal::print)).containsExactly(
				"(%BEGIN-FILE \"core.lisp\" \"proj/core.lisp\")", "(%BEGIN-FILE \"common.lisp\" \"proj/common.lisp\")",
				"(DEFUN SQ (X) (* X X))", "(%END-FILE)", "(DEFUN CUBE (X) (* X (SQ X)))", "(%END-FILE)",
				"(PRINT (CUBE 3))");
	}

	@Test
	void rebasesAWitImportPathWrittenInALoadedFile() {
		// A wit-import names its .wit relative to the file that WRITES it, like load. The
		// splice flattens both files into one program, though, and the later
		// WitImportInliner has only the ENTRY's directory left to resolve against -- so
		// the path a loaded library wrote is rewritten into that frame here. Without
		// this,
		// a library one directory over (examples/browser/webgl-common/gl.lisp naming its
		// own gl.wit) would send every consumer looking for the .wit beside ITSELF.
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("(require :gl \"../common/gl.lisp\")"),
				loaderOf(Map.of("common/gl.lisp", "(provide :gl) (rontolisp:wit-import \"gl.wit\" :interface gl)")),
				"demo");
		assertThat(result.stream().map(LispVal::print))
			.contains("(RONTOLISP:WIT-IMPORT \"../common/gl.wit\" :INTERFACE GL)");
	}

	@Test
	void leavesAWitImportInTheEntrySourceExactlyAsWritten() {
		// The entry is already in the frame the path is resolved against, so it is passed
		// through untouched -- an error still quotes the path its author typed.
		List<LispVal> result = LoadInliner.inline(
				LispReader.readAllFromString("(rontolisp:wit-import \"wit/gl.wit\" :interface gl)"), loaderOf(Map.of()),
				"demo");
		assertThat(result.stream().map(LispVal::print))
			.containsExactly("(RONTOLISP:WIT-IMPORT \"wit/gl.wit\" :INTERFACE GL)");
	}

	@Test
	void leavesNonLiteralLoadUntouched() {
		// A load with a computed argument is not a compile-time include.
		List<LispVal> result = inline("(load (concatenate 'string \"a\" \".lisp\"))", Map.of());
		assertThat(result).hasSize(1);
		assertThat(result.get(0).print()).startsWith("(LOAD");
	}

	@Test
	void readerErrorInALoadedFileNamesTheOriginFile() {
		// A stray token in a spliced file must name the FILE it came from plus its
		// line/column -- not a line of the flattened entry program.
		assertThatThrownBy(() -> inline("(load \"core.lisp\")", Map.of("core.lisp", "(defun f (x)\n  #\\Nope)")))
			.isInstanceOf(LispReadException.class)
			.hasMessageContaining("core.lisp:2:")
			.hasMessageContaining("Unknown character name: #\\Nope");
	}

	@Test
	void readerErrorInAQuickloadedSystemNamesTheOriginFile(@TempDir Path home) {
		// The ql:quickload download splices the system's component file through the same
		// path as load, so a reader error inside it names the downloaded component file.
		assertThatThrownBy(() -> LoadInliner.inline(LispReader.readAllFromString("(ql:quickload \"mylib\")"),
				SourceLoader.fileSystem(), null, List.of(), Features.INTERPRETER,
				quicklispClient(home, "(defun mylib-answer () 42)\n  #\\Nope)")))
			.isInstanceOf(LispReadException.class)
			.hasMessageContaining("mylib.lisp:")
			.hasMessageContaining("Unknown character name: #\\Nope");
	}

	@Test
	void detectsCircularLoad() {
		assertThatThrownBy(
				() -> inline("(load \"a.lisp\")", Map.of("a.lisp", "(load \"b.lisp\")", "b.lisp", "(load \"a.lisp\")")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Circular load");
	}

	@Test
	void requireSplicesTheModuleFile() {
		List<LispVal> result = inline("(require :util) (print (u-sq 5))",
				Map.of("util.lisp", "(provide :util) (defun u-sq (x) (* x x))"));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-FILE \"util.lisp\" \"util.lisp\")",
				"'UTIL", "(DEFUN U-SQ (X) (* X X))", "(%END-FILE)", "(PRINT (U-SQ 5))");
	}

	@Test
	void requireIsIdempotentAcrossDiamondDependencies() {
		// a.lisp and b.lisp both require utils; the provide inside utils.lisp marks the
		// module, so the second require is consumed without splicing again.
		List<LispVal> result = inline("(require :a) (require :b)",
				Map.of("a.lisp", "(provide :a) (require :utils) (defun a () (u 1))", //
						"b.lisp", "(provide :b) (require :utils) (defun b () (u 2))", //
						"utils.lisp", "(provide :utils) (defun u (x) x)"));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-FILE \"a.lisp\" \"a.lisp\")", "'A",
				"(%BEGIN-FILE \"utils.lisp\" \"utils.lisp\")", "'UTILS", "(DEFUN U (X) X)", "(%END-FILE)",
				"(DEFUN A NIL (U 1))", "(%END-FILE)", "(%BEGIN-FILE \"b.lisp\" \"b.lisp\")", "'B", "'UTILS",
				"(DEFUN B NIL (U 2))", "(%END-FILE)");
	}

	@Test
	void provideFirstConsumesALaterRequire() {
		List<LispVal> result = inline("(provide :util) (require :util)", Map.of());
		assertThat(result.stream().map(LispVal::print)).containsExactly("'UTIL", "'UTIL");
	}

	@Test
	void requireAcceptsAnExplicitPathAndAllDesignatorSpellings() {
		Map<String, String> files = Map.of("lib/util-v2.lisp", "(provide :util) (defun u () 1)", //
				"util.lisp", "(provide :util) (defun u () 2)");
		List<LispVal> result = inline("(require :util \"lib/util-v2.lisp\") (require 'util) (require \"UTIL\")", files);
		// The explicit path wins; the later requires (quoted-symbol and string
		// designators) see the module as provided and are consumed.
		assertThat(result.stream().map(LispVal::print)).containsExactly(
				"(%BEGIN-FILE \"lib/util-v2.lisp\" \"lib/util-v2.lisp\")", "'UTIL", "(DEFUN U NIL 1)", "(%END-FILE)",
				"'UTIL", "'UTIL");
	}

	@Test
	void requireMissingModuleFileThrows() {
		assertThatThrownBy(() -> inline("(require :nope)", Map.of())).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("REQUIRE: cannot read file nope.lisp");
	}

	@Test
	void requireNonLiteralModuleNameThrows() {
		// Unlike load, require cannot be deferred to runtime (the compiled runtime
		// reader does not know it), so a non-literal designator is a hard error.
		assertThatThrownBy(() -> inline("(require (concatenate 'string \"u\" \"til\"))", Map.of()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("literal module name");
		assertThatThrownBy(() -> inline("(provide some-variable)", Map.of())).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("literal module name");
	}

	@Test
	void requireResolvesRelativeToTheRequiringFile() {
		// The entry requires proj/core, whose own require of util resolves against
		// proj/, not the working directory.
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("(require :core)"),
				loaderOf(Map.of("proj/core.lisp", "(provide :core) (require :util) (defun c () (u))", //
						"proj/util.lisp", "(provide :util) (defun u () 42)")),
				"proj");
		assertThat(result.stream().map(LispVal::print)).containsExactly(
				"(%BEGIN-FILE \"core.lisp\" \"proj/core.lisp\")", "'CORE",
				"(%BEGIN-FILE \"util.lisp\" \"proj/util.lisp\")", "'UTIL", "(DEFUN U NIL 42)", "(%END-FILE)",
				"(DEFUN C NIL (U))", "(%END-FILE)");
	}

	@Test
	void requiredProgramCompilesAndRunsOnJvm() throws Exception {
		// A require below the top level loads nothing at run time: a provided module
		// answers nil, an absent one signals when the call runs.
		List<LispVal> program = inline("""
				(require :util) (require :util)
				(defun again (m) (require m))
				(print (list (u-sq 7) (again :util) (again "asdf")
				             (handler-case (again :nope) (error (e) (princ-to-string e)))))""",
				Map.of("util.lisp", "(provide :util) (defun u-sq (x) (* x x))"));
		byte[] classBytes = new JvmLispCompiler("TestRequire").compile(program);
		assertThat(runMain(classBytes, "TestRequire")).isEqualTo("(49 NIL NIL \"REQUIRE cannot load module NOPE"
				+ " at run time on the compiled backends (modules are spliced at compile time)\")");
	}

	@Test
	void loadSystemSplicesTheComponentFilesInDependencyOrder() {
		List<LispVal> result = inline("(asdf:load-system \"my-lib\") (print (my-lib:greet))", Map.of("my-lib.asd", """
				(defsystem :my-lib
				  :components ((:file "main" :depends-on ("package"))
				               (:file "package")))""", //
				"package.lisp", "(defpackage :my-lib (:use :cl) (:export :greet))", //
				"main.lisp", "(in-package :my-lib) (defun greet () 1)"));
		// The system's forms are bracketed with provenance markers (the tree-shaker's
		// only record of which forms came from a library) and each FILE with its
		// load-context pair; main.lisp additionally selects a package, so it is
		// bracketed with package save/restore markers inside its own file bracket
		// (package.lisp has no in-package, so it gets no package markers).
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-SYSTEM \"my-lib\")",
				"(%BEGIN-FILE \"package.lisp\" \"package.lisp\")", "(DEFPACKAGE :MY-LIB (:USE :CL) (:EXPORT :GREET))",
				"(%END-FILE)", "(%BEGIN-FILE \"main.lisp\" \"main.lisp\")", "(%PUSH-PACKAGE)", "(IN-PACKAGE :MY-LIB)",
				"(DEFUN GREET NIL 1)", "(%POP-PACKAGE)", "(%END-FILE)", "(%END-SYSTEM)", "'|my-lib|",
				"(PRINT (MY-LIB:GREET))");
	}

	@Test
	void loadSystemIsIdempotentAndLoadsDependencySystemsFirst() {
		List<LispVal> result = inline("(asdf:load-system :app) (asdf:load-system :base)",
				Map.of("app.asd", "(defsystem :app :depends-on (:base) :components ((:file \"app\")))", //
						"base.asd", "(defsystem :base :components ((:file \"base\")))", //
						"base.lisp", "(defun base () 1)", //
						"app.lisp", "(defun app () (base))"));
		// base splices once, before app; the second load-system is consumed. base's
		// provenance bracket nests inside app's, so the tree-shaker attributes each defun
		// to the system whose file it came from.
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-SYSTEM \"app\")",
				"(%BEGIN-SYSTEM \"base\")", "(%BEGIN-FILE \"base.lisp\" \"base.lisp\")", "(DEFUN BASE NIL 1)",
				"(%END-FILE)", "(%END-SYSTEM)", "(%BEGIN-FILE \"app.lisp\" \"app.lisp\")", "(DEFUN APP NIL (BASE))",
				"(%END-FILE)", "(%END-SYSTEM)", "'|app|", "'|base|");
	}

	@Test
	void inlineDefsystemIsConsumedAndRegisteredForALaterLoadSystem() {
		List<LispVal> result = inline("""
				(asdf:defsystem :inline-sys :components ((:file "main")))
				(asdf:load-system :inline-sys)""", Map.of("main.lisp", "(defun f () 42)"));
		assertThat(result.stream().map(LispVal::print)).containsExactly("'|inline-sys|",
				"(%BEGIN-SYSTEM \"inline-sys\")", "(%BEGIN-FILE \"main.lisp\" \"main.lisp\")", "(DEFUN F NIL 42)",
				"(%END-FILE)", "(%END-SYSTEM)", "'|inline-sys|");
		// The operators a package gets by using asdf are asdf's.
		assertThat(LoadInliner
			.inlineSource("""
					(defpackage :builds (:use :cl :asdf))
					(in-package :builds)
					(defsystem :inline-sys :components ((:file "main")))
					(load-system :inline-sys)""", loaderOf(Map.of("main.lisp", "(defun f () 42)")), null, List.of(),
					Features.JVM, DistClient.createDefault(), SourceStandards.DEFAULT, null)
			.stream()
			.map(LispVal::print)).contains("(DEFUN F NIL 42)").noneMatch(form -> form.contains("LOAD-SYSTEM"));
	}

	@Test
	void systemComponentsResolveAgainstTheAsdDirectoryAndSearchTheSystemPath() {
		// The .asd is found on the system path, not next to the entry source, and its
		// component (including a nested module) resolves against the .asd's directory.
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("(asdf:load-system :lib)"),
				loaderOf(Map.of("registry/lib.asd",
						"(defsystem :lib :components ((:module \"src\" :components ((:file \"main\")))))",
						"registry/src/main.lisp", "(defun f () 1)")),
				"proj", List.of("registry"));
		// A COMPONENT is loaded by its resolved path, so both halves of its load-context
		// marker are that path -- which is what asdf:component-pathname answers for it.
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-SYSTEM \"lib\")",
				"(%BEGIN-FILE \"registry/src/main.lisp\" \"registry/src/main.lisp\")", "(DEFUN F NIL 1)", "(%END-FILE)",
				"(%END-SYSTEM)", "'|lib|");
	}

	@Test
	void splicedComponentFilesMayLoadAndRequireTheirOwnCompanions() {
		List<LispVal> result = inline("(asdf:load-system :lib)",
				Map.of("lib.asd", "(defsystem :lib :components ((:file \"main\")))", //
						"main.lisp", "(load \"helper.lisp\") (defun f () (h))", //
						"helper.lisp", "(defun h () 7)"));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(%BEGIN-SYSTEM \"lib\")",
				"(%BEGIN-FILE \"main.lisp\" \"main.lisp\")", "(%BEGIN-FILE \"helper.lisp\" \"helper.lisp\")",
				"(DEFUN H NIL 7)", "(%END-FILE)", "(DEFUN F NIL (H))", "(%END-FILE)", "(%END-SYSTEM)", "'|lib|");
	}

	@Test
	void loadSystemNonLiteralNameThrows() {
		// Unlike the interpreter's runtime function, the compile path cannot evaluate a
		// computed system name.
		assertThatThrownBy(() -> inline("(asdf:load-system (concatenate 'string \"l\" \"ib\"))", Map.of()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("literal system name");
	}

	@Test
	void aMissingSystemIsReportedInTheInterpretersWords(@TempDir Path home) throws Exception {
		Path project = DistTestSupport.localProject(home.resolve("project"));
		String path = "; add its directory to --system-path or RONTOLISP_SOURCE_REGISTRY";
		DistTestSupport.RecordingDownloader dist = DistTestSupport.secondaryDependencyDist();
		assertMissing(project, distClient(home, dist, DistClient.MissingSystems.REPORT), path);
		assertMissing(project, distClient(home, dist, DistClient.MissingSystems.SUGGEST),
				path + ", or try --fetch-systems (or RONTOLISP_FETCH_SYSTEMS=1), which downloads it if an installed"
						+ " dist (quicklisp) has it (not checked)");
		assertThat(dist.hits).isEmpty();

		assertMissing(project,
				distClient(home, DistTestSupport.dist("", "", Map.of()), DistClient.MissingSystems.FETCH),
				", nor is it in the installed dists (quicklisp)" + path + ", or a dist that has it with --dist");
		assertMissing(project,
				distClient(home.resolve("down"), new DistTestSupport.RecordingDownloader(Map.of()),
						DistClient.MissingSystems.FETCH),
				", and downloading it from the installed dists (quicklisp) failed: no fake response for "
						+ DistTestSupport.DISTINFO_URL + path);
	}

	private static DistClient distClient(Path home, DistTestSupport.RecordingDownloader dist,
			DistClient.MissingSystems missingSystems) {
		DistClient client = new DistClient(home, dist);
		client.setMissingSystems(missingSystems);
		return client;
	}

	/**
	 * Loads the {@code mylib} nothing holds and the local project's {@code app}, which
	 * depends on it.
	 * @param rest what the report says behind the paths the search tried
	 */
	private static void assertMissing(Path project, DistClient dists, String rest) {
		String inProject = project + "/mylib.asd)" + rest;
		Map<String, String> reports = Map.of("mylib", "Component \"mylib\" not found (tried: mylib.asd, " + inProject,
				"app", "Component \"mylib\" not found, required by app (tried: " + inProject);
		reports.forEach((system, report) -> {
			String load = "(asdf:load-system \"" + system + "\")";
			assertThatThrownBy(() -> LoadInliner.inline(LispReader.readAllFromString(load), SourceLoader.fileSystem(),
					null, List.of(project.toString()), Features.JVM, dists))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage(report);
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true, StandardCharsets.UTF_8));
			evaluator.setDistClient(dists);
			evaluator.setSystemPath(List.of(project.toString()));
			evaluator.eval(LispReader
				.readFromString("(handler-case " + load + " (asdf:missing-component (condition) (princ condition)))"));
			assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo(report);
		});
	}

	@Test
	void circularSystemDependencyThrows() {
		assertThatThrownBy(() -> inline("(asdf:load-system :a)",
				Map.of("a.asd", "(defsystem :a :depends-on (:b))", "b.asd", "(defsystem :b :depends-on (:a))")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Circular system :depends-on");
	}

	@Test
	void loadSystemProgramCompilesAndRunsOnJvm() throws Exception {
		List<LispVal> program = inline("(asdf:load-system :sq) (print (sq 7))",
				Map.of("sq.asd", "(defsystem :sq :components ((:file \"sq\")))", //
						"sq.lisp", "(defun sq (x) (* x x))"));
		byte[] classBytes = new JvmLispCompiler("TestAsdf").compile(program);
		assertThat(runMain(classBytes, "TestAsdf")).isEqualTo("49");
	}

	@Test
	void nestedLoadSystemOfASplicedSystemAnswersNilOnJvm() throws Exception {
		// lack's find-package-or-load shape: a load-system nested in a defun. The
		// reference splices the asdf runtime (AsdfRuntimeLibrary), whose
		// asdf:load-system defun answers nil for the already-spliced system -- and the
		// call-time error for anything else.
		List<LispVal> program = UserMacroExpander.expand(inline("""
				(asdf:load-system :sq)
				(defun probe () (asdf:load-system "sq" :verbose nil))
				(print (null (probe)))
				(print (sq 7))""", Map.of("sq.asd", "(defsystem :sq :components ((:file \"sq\")))", //
				"sq.lisp", "(defun sq (x) (* x x))")));
		byte[] classBytes = new JvmLispCompiler("TestNestedLoad").compile(program);
		assertThat(runMain(classBytes, "TestNestedLoad").lines().map(String::trim)).containsExactly("T", "49");
	}

	@Test
	void loadSystemDoesNotLeakTheCurrentPackageToTheCallerOnJvm() throws Exception {
		// A component file's (in-package :my-lib) must not leak past the load: a defun
		// AFTER the load-system (referenced by unqualified quoted symbol) must resolve in
		// the caller's package, the shape of examples/net/http-handler-cl-who.lisp.
		// Without the package save/restore markers, `handle` would be defined under
		// my-lib and the quoted 'handle lookup would fail. Nor does the package a token
		// is read in: nil read in my-nocl, a package using no cl, is its own, and cl's
		// again in the caller (.kb/packages.md).
		List<LispVal> program = UserMacroExpander.expand(inline("""
				(asdf:load-system :my-lib)
				(defun handle () 42)
				(print (list (funcall (symbol-function 'handle)) (my-nocl:nils) 'nil))""", Map.of(//
				"my-lib.asd", """
						(defsystem :my-lib
						  :components ((:file "package") (:file "main" :depends-on ("package"))))""", //
				"package.lisp",
				"(defpackage :my-lib (:use :cl) (:export :greet)) (defpackage :my-nocl (:use) (:export :nils))", //
				"main.lisp", """
						(in-package :my-lib) (defun greet () 1)
						(cl:in-package :my-nocl) (cl:defun nils () (cl:list 'nil cl:nil))""")));
		byte[] classBytes = new JvmLispCompiler("TestPkgLeak").compile(program);
		assertThat(runMain(classBytes, "TestPkgLeak")).isEqualTo("(42 (MY-NOCL::NIL NIL) NIL)");
	}

	// --- built-in systems (BuiltinSystems: "usocket") ---

	private static long countUsocketSocketConnectDefuns(List<LispVal> program) {
		return program.stream()
			.map(LispVal::print)
			.filter(printed -> printed.startsWith("(DEFUN USOCKET:SOCKET-CONNECT "))
			.count();
	}

	@Test
	void loadSystemSplicesBuiltinUsocketWithoutAnAsdFile() {
		// "usocket" is a built-in system: the embedded library is spliced, no
		// usocket.asd is looked up (the empty file map would throw if it were), and a
		// duplicate load-system is a no-op.
		List<LispVal> result = inline("""
				(asdf:load-system "usocket")
				(asdf:load-system "usocket")
				(print (usocket:socket-stream 42))
				""", Map.of());
		assertThat(countUsocketSocketConnectDefuns(result)).isEqualTo(1);
		assertThat(result.getLast().print()).isEqualTo("(PRINT (USOCKET:SOCKET-STREAM 42))");
	}

	@Test
	void dependsOnBuiltinUsocketSplicesTheShimBeforeTheComponents() {
		List<LispVal> result = inline("(asdf:load-system :net-lib)", Map.of(//
				"net-lib.asd", """
						(defsystem :net-lib
						  :depends-on ("usocket")
						  :components ((:file "net")))""", //
				"net.lisp", "(defun stream-of (s) (USOCKET:SOCKET-STREAM s))"));
		assertThat(countUsocketSocketConnectDefuns(result)).isEqualTo(1);
		List<String> printed = result.stream().map(LispVal::print).toList();
		// The shim precedes the dependent component file.
		assertThat(printed.indexOf("(DEFUN STREAM-OF (S) (USOCKET:SOCKET-STREAM S))"))
			.isGreaterThan(printed.indexOf("(defparameter usocket:*wildcard-host* \"0.0.0.0\")"));
	}

	@Test
	void usocketProcessDoesNotSpliceASecondCopyAfterTheBuiltinSystemHook() {
		// A program that both load-systems usocket AND references usocket symbols
		// directly: the LoadInliner splices the library, and the outer
		// UsocketLibrary.process pre-pass must detect that and not prepend a second
		// copy (the dedup guard).
		List<LispVal> result = am.ik.rontolisp.eval.UsocketLibrary.process(inline("""
				(asdf:load-system "usocket")
				(print (usocket:socket-stream 42))
				""", Map.of()), Features.INTERPRETER);
		assertThat(countUsocketSocketConnectDefuns(result)).isEqualTo(1);
	}

	@Test
	void quickloadBuiltinUsocketSkipsTheDownloader(@TempDir Path home) {
		// The dist knows nothing about usocket, so reaching the downloader would
		// throw; the built-in check must short-circuit before it.
		List<LispVal> result = LoadInliner.inline(
				LispReader.readAllFromString("(ql:quickload :usocket) (print (usocket:socket-stream 1))"),
				SourceLoader.fileSystem(), null, List.of(), Features.INTERPRETER,
				quicklispClient(home, "(defun mylib-answer () 42)"));
		assertThat(countUsocketSocketConnectDefuns(result)).isEqualTo(1);
	}

	@Test
	void builtinUsocketProgramCompilesAndRunsOnJvm() throws Exception {
		List<LispVal> program = UserMacroExpander.expand(inline("""
				(asdf:load-system "usocket")
				(print (usocket:socket-stream 42))
				""", Map.of()));
		byte[] classBytes = new JvmLispCompiler("TestUsocketSystem").compile(program);
		assertThat(runMain(classBytes, "TestUsocketSystem")).isEqualTo("42");
	}

	// --- ql:quickload (compile-time download + asdf splice) ---

	private static final String QL_MYLIB_URL = "http://fake.quicklisp/archive/mylib-1.0.tar.gz";

	private static DistClient quicklispClient(Path home, String componentBody) {
		return new DistClient(home, DistTestSupport.dist(//
				"mylib mylib mylib\n", //
				"mylib " + QL_MYLIB_URL + " {sums} mylib-1.0 mylib\n", //
				Map.of(QL_MYLIB_URL, DistTestSupport.tarGz(Map.of(//
						"mylib-1.0/mylib.asd", "(defsystem \"mylib\" :components ((:file \"mylib\")))", //
						"mylib-1.0/mylib.lisp", componentBody)))));
	}

	private static final String UL_FRESH_URL = "http://fake.ultralisp/archive/fresh-1.0.tar.gz";

	@Test
	void installDistIsConsumedAtCompileTimeAndTheQuickloadBelowItUsesTheDist(@TempDir Path home) {
		// The system exists only in the second dist, so this splices at all only because
		// the install-dist ABOVE it was applied while inlining -- the compiled program
		// downloads nothing, so a run-time install would be too late.
		DistClient client = new DistClient(home, DistTestSupport.dists(//
				DistTestSupport.quicklisp("", "", Map.of()), //
				DistTestSupport.ultralisp(//
						"fresh fresh fresh\n", //
						"fresh " + UL_FRESH_URL + " {sums} fresh-1.0 fresh\n", //
						Map.of(UL_FRESH_URL, DistTestSupport.tarGz(Map.of(//
								"fresh-1.0/fresh.asd", "(defsystem \"fresh\" :components ((:file \"fresh\")))", //
								"fresh-1.0/fresh.lisp", "(defun fresh-answer () 42)"))))));

		List<LispVal> result = LoadInliner.inline(
				LispReader.readAllFromString(
						"(ql-dist:install-dist \"ultralisp\") (ql:quickload \"fresh\") (print (fresh-answer))"),
				SourceLoader.fileSystem(), null, List.of(), Features.INTERPRETER, client);

		assertThat(result.stream().map(LispVal::print).filter(form -> !form.startsWith("(%BEGIN-FILE ")))
			.containsExactly("\"ultralisp\"", "(%BEGIN-SYSTEM \"fresh\")", "(DEFUN FRESH-ANSWER NIL 42)", "(%END-FILE)",
					"(%END-SYSTEM)", "'|fresh|", "(PRINT (FRESH-ANSWER))");
	}

	@Test
	void quickloadDownloadsAndSplicesTheComponentFiles(@TempDir Path home) throws Exception {
		// The downloaded system's component file is spliced in exactly like
		// asdf:load-system (the download happens here, at compile time).
		List<LispVal> result = LoadInliner.inline(
				LispReader.readAllFromString("(ql:quickload \"mylib\") (print (mylib-answer))"),
				SourceLoader.fileSystem(), null, List.of(), Features.INTERPRETER,
				quicklispClient(home, "(defun mylib-answer () 42)"));
		// The component's load-context marker carries the path inside the temporary
		// quicklisp cache, so it is matched rather than spelled out: the pathname as
		// resolved, the truename with links resolved (macOS's /var is /private/var).
		assertThat(result.stream().map(LispVal::print).filter(form -> !form.startsWith("(%BEGIN-FILE ")))
			.containsExactly("(%BEGIN-SYSTEM \"mylib\")", "(DEFUN MYLIB-ANSWER NIL 42)", "(%END-FILE)", "(%END-SYSTEM)",
					"'|mylib|", "(PRINT (MYLIB-ANSWER))");
		assertThat(result.stream().map(LispVal::print).filter(form -> form.startsWith("(%BEGIN-FILE ")))
			.singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
			.endsWith("software/mylib-1.0/mylib.lisp\" \"" + home.toRealPath()
					+ "/quicklisp/software/mylib-1.0/mylib.lisp\")");
	}

	@Test
	void aProgramWhoseLoadDownloadsCompilesAndRunsOnJvm(@TempDir Path home) throws Exception {
		// A project of its own on the system path, which no dist lists: what it lacks is
		// downloaded, including a dependency the dist index never names (a secondary
		// system's). asdf:load-system is that load where the run fetches missing systems.
		String project = DistTestSupport.localProject(home.resolve("project")).toString();
		for (DistClient.MissingSystems missingSystems : List.of(DistClient.MissingSystems.REPORT,
				DistClient.MissingSystems.FETCH)) {
			String load = missingSystems == DistClient.MissingSystems.FETCH ? "asdf:load-system" : "ql:quickload";
			List<LispVal> program = LoadInliner.inline(
					LispReader.readAllFromString("(" + load + " \"app\") (print (app-answer))"),
					SourceLoader.fileSystem(), null, List.of(project), Features.JVM,
					distClient(home.resolve(missingSystems.name()), DistTestSupport.secondaryDependencyDist(),
							missingSystems));
			byte[] classBytes = new JvmLispCompiler("TestQuickload").compile(program);
			assertThat(runMain(classBytes, "TestQuickload")).as(load).isEqualTo("42");
		}
	}

	@Test
	void quickloadNonLiteralNameThrows(@TempDir Path home) {
		assertThatThrownBy(() -> LoadInliner.inline(
				LispReader.readAllFromString("(ql:quickload (concatenate 'string \"my\" \"lib\"))"),
				SourceLoader.fileSystem(), null, List.of(), Features.INTERPRETER,
				quicklispClient(home, "(defun mylib-answer () 42)")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("literal system name");
	}

	@Test
	void loadedFilesAreReadWithTheGivenFeatures() throws Exception {
		// The compile path passes the target backend's feature set, so #+/#-
		// conditionals inside loaded files (and .asd files) select per-backend code.
		List<LispVal> program = LoadInliner.inline(
				LispReader.readAllFromString("(asdf:load-system :lib) (print (which))", Features.JVM),
				loaderOf(Map.of("lib.asd",
						"(defsystem :lib :components ((:file \"jvm\" :if-feature :rontolisp-jvm)"
								+ " (:file \"wasm\" :if-feature :rontolisp-wasm)))", //
						"jvm.lisp", "#+rontolisp-jvm (defun which () \"jvm\")")),
				null, List.of(), Features.JVM);
		byte[] classBytes = new JvmLispCompiler("TestFeatures").compile(program);
		assertThat(runMain(classBytes, "TestFeatures")).isEqualTo("\"jvm\"");
	}

	@Test
	void aDeclaredRontolispFeatureWidensTheBackendSetForThatSystemOnly() throws Exception {
		// :rontolisp-features is the static encoding of a .asd that pushes onto
		// *features* from an eval-when -- which the reader honors inside that .asd but
		// cannot carry to the component files it names. It must
		// WIDEN the backend set rather than replace it -- the backend feature is still
		// the compile target's -- and it must not reach a dependency, which declares its
		// own.
		List<LispVal> program = LoadInliner.inline(
				LispReader.readAllFromString("(asdf:load-system :app) (print (which)) (print (dep-which))",
						Features.JVM),
				loaderOf(Map.of("app.asd",
						"(defsystem :app :rontolisp-features (:app-fancy) :depends-on (\"dep\")"
								+ " :components ((:file \"main\") (:file \"fancy\" :if-feature :app-fancy)))", //
						"main.lisp", "#+(and rontolisp-jvm app-fancy) (defun which () \"jvm+fancy\")", //
						"fancy.lisp", "(defun app-fancy-marker () t)", //
						"dep.asd", "(defsystem :dep :components ((:file \"dep\")))", //
						"dep.lisp", "(defun dep-which () #+app-fancy \"leaked\" #-app-fancy \"clean\")")),
				null, List.of(), Features.JVM);
		byte[] classBytes = new JvmLispCompiler("TestSystemFeatures").compile(program);
		assertThat(runMain(classBytes, "TestSystemFeatures")).isEqualTo("\"jvm+fancy\"\n\"clean\"");
	}

	@Test
	void aDefsystemDependsOnEntryIsSplicedAheadOfTheDependenciesAndAnnouncesItsFeatures() throws Exception {
		// dexador.asd's opener: the .asd-read-time dependency resolves through the
		// ordinary ladder (trivial-features is a built-in shim), splices BEFORE
		// :depends-on, and its announced :unix is in force while this system's own
		// component files are read. What the shim pushed reaches the dependency read
		// after it as well, as *features* carries it to every later read in CL.
		List<LispVal> program = LoadInliner.inline(
				LispReader.readAllFromString("(asdf:load-system :app) (print (which)) (print (dep-which))",
						Features.JVM),
				loaderOf(Map.of("app.asd",
						"(defsystem :app :defsystem-depends-on (\"trivial-features\") :depends-on (\"dep\")"
								+ " :components ((:file \"main\")))", //
						"main.lisp", "(defun which () #+unix \"unix\" #-unix \"unannounced\")", //
						"dep.asd", "(defsystem :dep :components ((:file \"dep\")))", //
						"dep.lisp", "(defun dep-which () #+unix \"after the shim\" #-unix \"ahead of it\")")),
				null, List.of(), Features.JVM);
		byte[] classBytes = new JvmLispCompiler("TestDefsystemDependsOn").compile(program);
		assertThat(runMain(classBytes, "TestDefsystemDependsOn")).isEqualTo("\"unix\"\n\"after the shim\"");
	}

	@Test
	void whatAnAsdLeavesIsInAProgramOnlyWhereASourceAsks() {
		// Two pushes, and two packages whose definitions name each other. A-USER uses
		// Z-BASE, whose defpackage goes ahead of its own.
		String leaves = """
				(defpackage :z-base (:use :cl) (:export :*level*))
				(defpackage :a-user (:use :cl :z-base) (:export :level))
				(in-package :z-base)
				(defparameter *level* (length '(a-user:level 2)))
				(in-package :a-user)
				(defun level () *level*)
				(pushnew :above *features*)
				(asdf:defsystem :lib :components ((:file "lib")))
				(pushnew :below *features*)""";
		String leavesNothing = "(asdf:defsystem :lib :components ((:file \"lib\")))";
		for (String asksNothing : List.of("(pushnew :own *features*) (defun lib () :lib)",
				"(defpackage :z-base (:use :cl)) (in-package :z-base) (defun lib () 'z-base::lib)")) {
			assertThat(lowered(leaves, asksNothing)).isEqualTo(lowered(leavesNothing, asksNothing));
		}
		assertThat(lowered(leaves, "(defun lib () (list (a-user:level) *features*))")).containsSubsequence(
				"(CL:PUSHNEW :ABOVE CL:*FEATURES*)", "(CL:PUSHNEW :BELOW CL:*FEATURES*)", "(%BEGIN-SYSTEM \"lib\")",
				"(CL:DEFPACKAGE \"Z-BASE\" (:USE \"CL\") (:NICKNAMES) (:SHADOW) (:EXPORT \"*LEVEL*\"))",
				"(CL:DEFPACKAGE \"A-USER\" (:USE \"CL\" \"Z-BASE\") (:NICKNAMES) (:SHADOW) (:EXPORT \"LEVEL\"))",
				"(CL:IN-PACKAGE \"CL-USER\")", "(CL:DEFPARAMETER Z-BASE:*LEVEL* (CL:QUOTE 2))",
				"(CL:IN-PACKAGE \"A-USER\")", "(DEFUN LEVEL NIL *LEVEL*)",
				"(DEFUN LIB NIL (LIST (A-USER:LEVEL) *FEATURES*))");
	}

	private static List<String> lowered(String asd, String source) {
		return am.ik.rontolisp.macro.LispMacroExpander
			.lowerLoadContextMarkers(inline("(asdf:load-system :lib)", Map.of("lib.asd", asd, "lib.lisp", source)))
			.stream()
			.map(LispVal::print)
			.toList();
	}

	@Test
	void loadedFileWithReadEvalCompilesAndRunsOnJvm() throws Exception {
		// #. in a loaded file rides the marker read; the markers resolve in
		// UserMacroExpander against the macro-time evaluator, mirroring the runtime
		// loadFile.
		List<LispVal> program = am.ik.rontolisp.eval.UserMacroExpander
			.expand(inline("(load \"lib.lisp\") (print (lib-get))",
					Map.of("lib.lisp", "(defvar +lib-val+ #.(+ 100 20 3)) (defun lib-get () +lib-val+)")));
		byte[] classBytes = new JvmLispCompiler("TestReadEval").compile(program);
		assertThat(runMain(classBytes, "TestReadEval")).isEqualTo("123");
	}

	@Test
	void readEvalInALoadedFileSeesThatFilesLoadContext() throws Exception {
		// The %begin-file bracket lowers to top-level (setq *load-pathname* ...)
		// STATEMENTS, which run long after a #. datum of the same file has been
		// resolved -- so a #. reading the load context used to answer NIL on the compile
		// paths while the interpreter, which binds the pair around its read, answered
		// the path. UserMacroExpander establishes the bracket's own two values around
		// the file's forms, so read time and run time agree by construction.
		List<LispVal> program = UserMacroExpander.expand(inline("(load \"lib.lisp\") (print (lib-where))",
				Map.of("lib.lisp", "(defvar +lib-where+ #.(format nil \"~A|~A\" *load-pathname* *load-truename*))"
						+ " (defun lib-where () +lib-where+)")));
		byte[] classBytes = new JvmLispCompiler("TestReadEvalLoadContext").compile(program);
		assertThat(runMain(classBytes, "TestReadEvalLoadContext")).isEqualTo("\"lib.lisp|lib.lisp\"");
	}

	@Test
	void readEvalLoadContextRestoresTheEnclosingFileAndIsTheEntryFilesAtTopLevel() throws Exception {
		// The brackets nest with the loads (see inlineIsRecursive), so a #. in the outer
		// file AFTER the nested load reads the outer file again, and one in the entry
		// file reads the entry's own context -- the entry is the file being loaded, as
		// the interpreter binds it. A program that is no file's has none (nil), which
		// LoadContextE2eTest pins.
		// The entry program has a #. of its own, so it needs the marker read the CLI
		// gives a source textually containing one.
		List<LispVal> read = LispReader
			.readAllWithReadEvalMarkers("(load \"a.lisp\") (print (list (a-first) (b-where) (a-after)))"
					+ " (print #.(format nil \"~A\" *load-truename*))", Features.JVM);
		List<LispVal> program = UserMacroExpander.expand(LoadInliner.inline(read,
				loaderOf(Map.of("a.lisp",
						"(defvar +a1+ #.(format nil \"~A\" *load-truename*)) (load \"b.lisp\")"
								+ " (defvar +a2+ #.(format nil \"~A\" *load-truename*))"
								+ " (defun a-first () +a1+) (defun a-after () +a2+)",
						"b.lisp", "(defvar +b+ #.(format nil \"~A\" *load-truename*)) (defun b-where () +b+)")),
				null, List.of(), Features.JVM, DistClient.createDefault(), SourceStandards.DEFAULT, "main.lisp"));
		byte[] classBytes = new JvmLispCompiler("TestReadEvalNestedLoadContext").compile(program);
		assertThat(runMain(classBytes, "TestReadEvalNestedLoadContext"))
			.isEqualTo("(\"a.lisp\" \"b.lisp\" \"a.lisp\")\n\"main.lisp\"");
	}

	@Test
	void aLoadedFileReadsWithTheReadtableItsEvalWhenInstallsAtCompileTime() throws Exception {
		// A source that can change how source reads is read a form at a time, each form
		// with the readtable the compile-time evaluation of the forms before it left
		// (.kb/readtables.md): the reader macro runs at compile time, the symbol it reads
		// is the file's package's, the property the eval-when set is there -- and the
		// readtable dies with the file, at compile time (the entry reads '@tag as a
		// symbol) and at run time (get-macro-character).
		Map<String, String> files = Map.of("rt.lisp", """
				(defpackage :rt-demo (:use :cl))
				(in-package :rt-demo)
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (setf (get 'tag 'arity) 2)
				  (setf *readtable* (copy-readtable nil))
				  (set-macro-character #\\@ (lambda (s c) (declare (ignore c))
				                              (let ((name (read s t nil t)))
				                                (list 'quote (list name (get name 'arity)))))))
				(defparameter cl-user::*annotated* @tag)
				""");
		List<LispVal> loaded = LoadInliner.inlineSource(
				"(load \"rt.lisp\") (print (list *annotated* (get-macro-character #\\@) '@tag))", loaderOf(files), null,
				List.of(), Features.JVM, DistClient.createDefault(), SourceStandards.DEFAULT, "main.lisp");
		List<LispVal> program = CompileFrontend
			.expand(new CompileFrontend.Loaded(loaded, Features.JVM), CompileFrontend.Options.builder().build())
			.program();
		byte[] classBytes = new JvmLispCompiler("TestLoadedReadtable").compile(program);
		assertThat(runMain(classBytes, "TestLoadedReadtable")).isEqualTo("((RT-DEMO::TAG 2) NIL @TAG)");
		// What a reader macro function answers becomes part of a compiled form, so a
		// value with no literal form is a read error at its character.
		assertThatThrownBy(() -> LoadInliner.inlineSource("""
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (set-macro-character #\\$ (lambda (s c) (declare (ignore s c)) (make-hash-table))))
				(print $)
				""", loaderOf(Map.of()), null, List.of(), Features.JVM, DistClient.createDefault(),
				SourceStandards.DEFAULT, "main.lisp"))
			.isInstanceOf(LispReadException.class)
			.hasMessageContaining("main.lisp:3:")
			.hasMessageContaining("cannot carry as a literal");
	}

	@Test
	void aLoadPathBuiltFromTheLoadContextSplicesLikeALiteral() {
		// The portable spelling of a relative load: merged onto the loading file's
		// truename, which the compiler knows -- in the entry file and in every spliced
		// one. Each shape reduces to the file a literal path would name; one the context
		// cannot answer stays a run-time load.
		Map<String, String> files = Map.of("/p/app/src/a.lisp", "(load (merge-pathnames \"b.lisp\" *load-truename*))",
				"/p/app/src/b.lisp", "(defun b () 2)", "/p/app/src/c.lisp", "(defun c () 3)", "/p/app/src/d.lisp",
				"(defun d () 4)", "/p/app/src/e.lisp", "(defun e () 5)");
		List<LispVal> program = LispReader.readAllFromString("""
				(load (merge-pathnames "src/a.lisp" *load-truename*))
				(load (uiop:merge-pathnames* "src/c.lisp" (or *compile-file-truename* cl:*load-truename*)))
				(require :d (uiop:subpathname *load-truename* "src/d.lisp"))
				(load (merge-pathnames "src/e.lisp" *load-pathname*))
				(load (merge-pathnames "x.lisp" (user-dir)))
				""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(files), "/p/app", List.of(), Features.JVM,
				DistClient.createDefault(), SourceStandards.DEFAULT, "/p/app/main.lisp");
		assertThat(result.stream().map(LispVal::print)).containsExactly(
				"(%BEGIN-FILE \"/p/app/main.lisp\" \"/p/app/main.lisp\")",
				"(%BEGIN-FILE \"/p/app/src/a.lisp\" \"/p/app/src/a.lisp\")",
				"(%BEGIN-FILE \"/p/app/src/b.lisp\" \"/p/app/src/b.lisp\")", "(DEFUN B NIL 2)", "(%END-FILE)",
				"(%END-FILE)", "(%BEGIN-FILE \"/p/app/src/c.lisp\" \"/p/app/src/c.lisp\")", "(DEFUN C NIL 3)",
				"(%END-FILE)", "(%BEGIN-FILE \"/p/app/src/d.lisp\" \"/p/app/src/d.lisp\")", "(DEFUN D NIL 4)",
				"(%END-FILE)", "(%BEGIN-FILE \"/p/app/src/e.lisp\" \"/p/app/src/e.lisp\")", "(DEFUN E NIL 5)",
				"(%END-FILE)", "(LOAD (MERGE-PATHNAMES \"x.lisp\" (USER-DIR)))", "(%END-FILE)");
		// Outside every file the variables are nil, as at run time: the merge leaves the
		// path relative, and it resolves against the entry's directory like a literal.
		List<LispVal> noFile = LoadInliner.inline(
				LispReader.readAllFromString("(load (merge-pathnames \"src/b.lisp\" *load-truename*))"),
				loaderOf(files), "/p/app");
		assertThat(noFile.stream().map(LispVal::print))
			.containsExactly("(%BEGIN-FILE \"src/b.lisp\" \"/p/app/src/b.lisp\")", "(DEFUN B NIL 2)", "(%END-FILE)");
	}

	@Test
	void splitProgramCompilesAndRunsOnJvm() throws Exception {
		// This is the regression: before compile-time inlining, a console driver that
		// (load "core.lisp")s its functions failed to compile on the JVM backend because
		// the static defun-collection pass never saw the loaded definitions.
		List<LispVal> program = inline("(load \"core.lisp\") (print (square 7))",
				Map.of("core.lisp", "(defun square (x) (* x x))"));
		byte[] classBytes = new JvmLispCompiler("Test").compile(program);
		assertThat(runMain(classBytes, "Test")).isEqualTo("49");
	}

	// -- compile-time pathname folding (CompileTimePathnameFolder via LoadInliner) --

	@Test
	void foldsMakePathnameLiteralArgs() {
		// A literal (make-pathname ...) with only self-evaluating args collapses to a
		// pathname VALUE so the compilers never see the primitive.
		List<LispVal> program = LispReader.readAllFromString(
				"(defparameter *dir* (make-pathname :directory '(:absolute \"a\" \"b\") :name nil :type nil))");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(DEFPARAMETER *DIR* #P\"/a/b/\")");
		// Not the package's own function of the name, nor a variable; and what an
		// assertion reports is the test as written.
		assertThat(LoadInliner
			.inlineSource("""
					(assert (null (make-pathname :name "a")))
					(check-type (car (list (make-pathname :name "a"))) string)
					(print (let ((make-pathname (make-pathname :name "a"))) make-pathname))
					(print (case (f) (make-pathname :name "a") (t 2)))
					(defpackage :own (:use :cl) (:shadow #:make-pathname))
					(in-package :own)
					(print (make-pathname :name "a"))
					""", loaderOf(Map.of()), null, List.of(), Features.JVM, DistClient.createDefault(),
					SourceStandards.DEFAULT, null)
			.stream()
			.map(LispVal::print)).containsExactly(
					"(ASSERT (NULL #P\"a\") NIL \"The assertion (NULL (MAKE-PATHNAME :NAME \\\"a\\\")) failed.\")",
					"(CHECK-TYPE (CAR (LIST #P\"a\")) STRING (%REPORT-SUBJECT \"The value of (CAR (LIST"
							+ " (MAKE-PATHNAME :NAME \\\"a\\\")))\"))",
					"(PRINT (LET ((MAKE-PATHNAME #P\"a\")) MAKE-PATHNAME))",
					"(PRINT (CASE (F) (MAKE-PATHNAME :NAME \"a\") (T 2)))",
					"(DEFPACKAGE :OWN (:USE :CL) (:SHADOW #:MAKE-PATHNAME))", "(IN-PACKAGE :OWN)",
					"(PRINT (OWN::MAKE-PATHNAME :NAME \"a\"))");
	}

	@Test
	void foldsMergePathnamesStarOfLiterals() {
		List<LispVal> program = LispReader.readAllFromString("""
				(defparameter *p* (uiop:merge-pathnames* "file.txt" "/abs/"))
				(defparameter *q* (uiop:merge-pathnames* "file.txt" nil))
				(defun r () (uiop:merge-pathnames* "file.txt"))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(DEFPARAMETER *P* #P\"/abs/file.txt\")",
				"(DEFPARAMETER *Q* \"file.txt\")", "(DEFUN R NIL #P\"file.txt\")");
		// Without defaults it merges with a variable this program binds.
		List<LispVal> binding = LispReader.readAllFromString("""
				(defun r () (uiop:merge-pathnames* "file.txt"))
				(let ((*default-pathname-defaults* #P"/abs/")) (r))""");
		assertThat(LoadInliner.inline(binding, loaderOf(Map.of())).stream().map(LispVal::print))
			.contains("(DEFUN R NIL (UIOP:MERGE-PATHNAMES* \"file.txt\"))");
	}

	@Test
	void foldsMergePathnamesStarAgainstRecordedDefparameter() {
		List<LispVal> program = LispReader.readAllFromString("""
				(defparameter *dir* "/base/")
				(defparameter *file* (uiop:merge-pathnames* *dir* "child.txt"))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(DEFPARAMETER *DIR* \"/base/\")",
				"(DEFPARAMETER *FILE* #P\"/base/child.txt\")");
	}

	@Test
	void doesNotSubstituteAVariableThatTopLevelSetqRebinds() {
		// The recorded defparameter/defvar value is a CONSTANT only while nothing
		// assigns the variable: a top-level setq runs before the following defvar,
		// so substituting the recorded literal into ITS init form (or into a foldable
		// primitive's argument) bakes the value the setq replaced.
		List<LispVal> program = LispReader.readAllFromString("""
				(defvar *s* "ab")
				(setq *s* (concatenate 'string *s* *s*))
				(defvar *v1* *s*)
				(defparameter *v4* *s*)""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(DEFVAR *S* \"ab\")",
				"(SETQ *S* (CONCATENATE 'STRING *S* *S*))", "(DEFVAR *V1* *S*)", "(DEFPARAMETER *V4* *S*)");
	}

	@Test
	void aSetqOrALetInvalidatesTheRecordedParameterEvenInAFoldableArgument() {
		List<LispVal> program = LispReader.readAllFromString("""
				(defparameter *dir* "/base/")
				(setq *dir* "/other/")
				(defparameter *file* (uiop:merge-pathnames* *dir* "child.txt"))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).containsExactly("(DEFPARAMETER *DIR* \"/base/\")",
				"(SETQ *DIR* \"/other/\")", "(DEFPARAMETER *FILE* (UIOP:MERGE-PATHNAMES* *DIR* \"child.txt\"))");
		// The variable is special: what the body calls reads the rebound value.
		List<LispVal> rebinding = LispReader.readAllFromString("""
				(defparameter *dir* "/base/")
				(defun child () (uiop:merge-pathnames* *dir* "child.txt"))
				(let ((*dir* "/other/")) (child))""");
		assertThat(LoadInliner.inline(rebinding, loaderOf(Map.of())).stream().map(LispVal::print)).containsExactly(
				"(DEFPARAMETER *DIR* \"/base/\")", "(DEFUN CHILD NIL (UIOP:MERGE-PATHNAMES* *DIR* \"child.txt\"))",
				"(LET ((*DIR* \"/other/\")) (CHILD))");
	}

	@Test
	void anAssignmentInsideAFunctionBodyInvalidatesTheParameterConservatively() {
		// The folder cannot know WHEN a top-level call runs relative to the fold site,
		// so a defun body that assigns the name disqualifies it outright.
		List<LispVal> program = LispReader.readAllFromString("""
				(defparameter *dir* "/base/")
				(defun reset () (setq *dir* "/x"))
				(defparameter *file* (uiop:merge-pathnames* *dir* "child.txt"))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print))
			.contains("(DEFPARAMETER *FILE* (UIOP:MERGE-PATHNAMES* *DIR*" + " \"child.txt\"))");
	}

	@Test
	void aDefparameterInsideADefunBodyRecordsNothing() {
		// The recorded value must be the value a top-level reference sees at run time;
		// a defparameter in a function body binds only when the body runs, so it is
		// folded in place but never recorded.
		List<LispVal> program = LispReader.readAllFromString("""
				(defun setup () (defparameter *dir* "/base/"))
				(defparameter *file* (uiop:merge-pathnames* *dir* "child.txt"))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print))
			.contains("(DEFPARAMETER *FILE* (UIOP:MERGE-PATHNAMES* *DIR*" + " \"child.txt\"))");
	}

	@Test
	void aSecondDefvarDoesNotOverwriteTheRecordedValue() {
		// defvar binds only when the variable is UNBOUND, so the value run time keeps
		// -- and records -- is the FIRST one.
		List<LispVal> program = LispReader.readAllFromString("""
				(defvar *dir* "/first/")
				(defvar *dir* "/second/")
				(defparameter *file* (uiop:merge-pathnames* *dir* "child.txt"))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).contains("(DEFPARAMETER *FILE* #P\"/first/child.txt\")");
	}

	@Test
	void foldsFindSystemAndSystemSourceDirectory() {
		// Inline defsystem registers the system's baseDir; a literal find-system in
		// system-source-directory's designator position unwraps (find-system itself no
		// longer folds -- at run time it answers a metaobject), and the composition
		// reduces to the baseDir with a trailing slash.
		List<LispVal> program = LispReader.readAllFromString("""
				(asdf:defsystem :demo :components ((:file "main")))
				(defparameter *root* (asdf:system-source-directory (asdf:find-system 'demo nil)))""");
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("""
				(asdf:defsystem :demo :components ((:file "main")))
				(defparameter *root* (asdf:system-source-directory (asdf:find-system 'demo nil)))"""),
				loaderOf(Map.of("main.lisp", "(defun m () 1)")), "projects/demo");
		List<String> printed = result.stream().map(LispVal::print).toList();
		assertThat(printed).contains("(DEFPARAMETER *ROOT* \"projects/demo/\")");
	}

	@Test
	void foldsEvalReadFromStringOfLocalTimeStyleLet() {
		// local-time computes *default-timezone-repository-path* at load time with
		// (eval (read-from-string "(let ((system (asdf:find-system :local-time nil)))
		// (when system (asdf:component-pathname system)))")) to learn where its
		// bundled zoneinfo/ lives. On the compile backends the runtime eval of a
		// reader-built form resolves no ASDF function, so the folder unwraps the
		// literal-string eval/read-from-string: the string is read at fold time and the
		// nested let/when reduces to the system's source directory, exactly as the
		// unwrapped (asdf:component-pathname (asdf:find-system ...)) already does.
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("""
				(asdf:defsystem :local-time :components ((:file "main")))
				(defparameter *root*
				  (eval (read-from-string "(let ((system (asdf:find-system :local-time nil)))
				    (when system (asdf:component-pathname system)))")))"""),
				loaderOf(Map.of("main.lisp", "(defun m () 1)")), "projects/local-time");
		assertThat(result.stream().map(LispVal::print)).contains("(DEFPARAMETER *ROOT* \"projects/local-time/\")");
	}

	@Test
	void leavesEvalReadFromStringIntactWhenNotFoldable() {
		// A non-literal read-from-string argument (or an unreadable/unevaluable string)
		// must not be silently dropped: the form stays as-is so the interpreter's runtime
		// eval still has the chance to run it.
		List<LispVal> result = LoadInliner.inline(
				LispReader.readAllFromString("(defparameter *x* (eval (read-from-string (compute-string))))"),
				loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print))
			.containsExactly("(DEFPARAMETER *X* (EVAL (READ-FROM-STRING (COMPUTE-STRING))))");
	}

	@Test
	void doesNotFoldEvalForAnUnregisteredSystem() {
		// The eval/read-from-string string names a system that is not in the compile-time
		// registry: find-system would answer nil, so reducing would invent a directory
		// the fold cannot justify. The eval must stay untouched (and not fold to a path).
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString("""
				(defparameter *root*
				  (eval (read-from-string "(let ((system (asdf:find-system :unknown nil)))
				    (when system (asdf:component-pathname system)))")))"""), loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print)).anyMatch(form -> form.startsWith("(DEFPARAMETER *ROOT* (EVAL"))
			.noneMatch(form -> form.contains("unknown/"));
	}

	@Test
	void foldsMakePathnameNestedInsideMergePathnamesStar() {
		// The uax-15 seed shape end-to-end: system-source-directory + find-system on the
		// currently-loading system merged with a make-pathname directory literal.
		List<LispVal> program = LispReader.readAllFromString("""
				(asdf:defsystem :demo :components ((:file "main")))
				(defparameter *data-dir*
				  (uiop:merge-pathnames*
				    (make-pathname :directory (list :relative "data") :name nil :type nil)
				    (asdf:system-source-directory (asdf:find-system 'demo nil))))""");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of("main.lisp", "(defun m () 1)")),
				"projects/demo");
		assertThat(result.stream().map(LispVal::print)).contains("(DEFPARAMETER *DATA-DIR* #P\"projects/demo/data/\")");
	}

	@Test
	void leavesUnfoldableMergePathnamesStarIntact() {
		// A non-literal specified path with no defparameter binding stays as-is so a
		// runtime uiop:merge-pathnames* implementation (interpreter path) still handles
		// it.
		List<LispVal> program = LispReader.readAllFromString("(defparameter *p* (uiop:merge-pathnames* (foo) \"x\"))");
		List<LispVal> result = LoadInliner.inline(program, loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print))
			.containsExactly("(DEFPARAMETER *P* (UIOP:MERGE-PATHNAMES* (FOO) \"x\"))");
	}

	@Test
	void bundlesLiteralUtf8WithOpenFile(@TempDir Path tempDir) throws Exception {
		// A (with-open-file (var <literal path> :external-format :utf-8) BODY) whose
		// path names a UTF-8 file on disk becomes a (with-input-from-string (var
		// "<contents>") BODY) so the compiled binary carries the data instead of
		// depending on the same absolute path at run time.
		Path dataFile = tempDir.resolve("payload.txt");
		java.nio.file.Files.writeString(dataFile, "hello world\n");
		String source = "(with-open-file (in \"" + dataFile.toAbsolutePath() + "\" :external-format :utf-8)"
				+ " (read-line in nil nil))";
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString(source), loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print).findFirst().orElseThrow())
			.startsWith("(WITH-INPUT-FROM-STRING (IN \"hello world\n\")");
		// A string stream has no file: a body that asks the stream for its own keeps the
		// with-open-file.
		for (String query : List.of("(file-length in)", "(cl:file-length in)", "(truename in)", "(file-author in)",
				"(wild-pathname-p in)", "(pathname-name in)", "(merge-pathnames in)",
				"(let ((n (file-length in))) (read-line in nil n))")) {
			String asked = "(with-open-file (in \"" + dataFile.toAbsolutePath() + "\") " + query + ")";
			assertThat(LoadInliner.inline(LispReader.readAllFromString(asked), loaderOf(Map.of()))).singleElement()
				.satisfies(form -> assertThat(form.print()).startsWith("(WITH-OPEN-FILE (IN "));
		}
		// A relative path is merged with *default-pathname-defaults* as the program runs:
		// one that can give the variable a value opens the file then.
		String relative = "(with-open-file (in \"pom.xml\") (read-line in))";
		assertThat(inline(relative, Map.of())).singleElement()
			.satisfies(form -> assertThat(form.print()).startsWith("(WITH-INPUT-FROM-STRING (IN "));
		for (String given : List.of("(let ((*default-pathname-defaults* #P\"/d/\")) %s)",
				"(defun f () (setq *default-pathname-defaults* #P\"/d/\")) %s",
				"(uiop:with-pathname-defaults (#P\"/d/\") %s)")) {
			assertThat(inline(given.formatted(relative), Map.of()).getLast().print()).as(given)
				.contains("(WITH-OPEN-FILE (IN \"pom.xml\")");
		}
	}

	@Test
	void bundlesChunksLargeUtf8Files(@TempDir Path tempDir) throws Exception {
		// A file larger than the safe single-string threshold is split into chunks
		// reassembled at runtime via (concatenate 'string CHUNK1 CHUNK2 ...) so the
		// JVM's 65535 UTF-8 byte per-string constant-pool ceiling is not exceeded.
		Path dataFile = tempDir.resolve("big.txt");
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 50_000; i++) {
			sb.append('a');
		}
		java.nio.file.Files.writeString(dataFile, sb.toString());
		String source = "(with-open-file (in \"" + dataFile.toAbsolutePath() + "\" :external-format :utf-8)"
				+ " (read-line in nil nil))";
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString(source), loaderOf(Map.of()));
		String printed = result.stream().map(LispVal::print).findFirst().orElseThrow();
		assertThat(printed).startsWith("(WITH-INPUT-FROM-STRING (IN (CONCATENATE 'STRING");
	}

	@Test
	void doesNotBundleAFileTheProgramItselfWrites(@TempDir Path tempDir) throws Exception {
		// The one shape where bundling is NOT conservative: a program that opens the
		// same literal path for OUTPUT would otherwise read what was on disk when it
		// was COMPILED instead of what it just wrote (the append-then-read round trip).
		Path dataFile = tempDir.resolve("roundtrip.txt");
		java.nio.file.Files.writeString(dataFile, "stale\n");
		String path = dataFile.toAbsolutePath().toString();
		String source = "(with-open-file (out \"" + path + "\" :direction :output) (write-string \"fresh\" out))"
				+ "(with-open-file (in \"" + path + "\" :external-format :utf-8) (read-line in nil nil))";
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString(source), loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print))
			.allSatisfy(form -> assertThat(form).doesNotContain("WITH-INPUT-FROM-STRING").doesNotContain("stale"));
	}

	@Test
	void leavesWithOpenFileUnchangedForMissingLiteralPath() {
		// Path is a literal but the file does not exist: pass through so the JVM path
		// still opens the file at run time with the folded literal.
		List<LispVal> result = LoadInliner.inline(LispReader.readAllFromString(
				"(with-open-file (in \"/nonexistent/path.txt\" :external-format :utf-8) (read-line in nil nil))"),
				loaderOf(Map.of()));
		assertThat(result.stream().map(LispVal::print).findFirst().orElseThrow())
			.startsWith("(WITH-OPEN-FILE (IN \"/nonexistent/path.txt\"");
	}

	// Defines the compiled class from its bytes and runs main, capturing stdout.
	private static String runMain(byte[] classBytes, String name) throws Exception {
		ClassLoader loader = new ClassLoader(LoadInlinerTest.class.getClassLoader()) {
			@Override
			protected Class<?> findClass(String n) throws ClassNotFoundException {
				if (n.equals(name)) {
					return defineClass(n, classBytes, 0, classBytes.length);
				}
				return super.findClass(n);
			}
		};
		java.lang.reflect.Method main = loader.loadClass(name).getMethod("main", String[].class);
		java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
		java.io.PrintStream oldOut = System.out;
		System.setOut(new java.io.PrintStream(baos));
		try {
			main.invoke(null, (Object) new String[0]);
		}
		finally {
			System.setOut(oldOut);
		}
		return baos.toString().trim();
	}

}
