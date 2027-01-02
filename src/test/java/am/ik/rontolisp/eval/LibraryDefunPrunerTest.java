package am.ik.rontolisp.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.cli.LoadInliner;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class LibraryDefunPrunerTest {

	// Mirror the CLI compile-path splice chain (RontoLispCli.compileToFile), then prune.
	private static List<LispVal> spliceAndPrune(String source) {
		return LibraryDefunPruner.prune(splice(source)).whole();
	}

	private static List<LispVal> splice(String source) {
		return UsocketLibrary.process(
				VecLibrary.process(LispPreludeLibrary.process(UrlLibrary.process(LinalgLibrary
					.process(TorchLibrary.process(JsonLibrary.process(LispReader.readAllFromString(source))))))),
				Features.JVM);
	}

	// The geom nesting CompileFrontend uses: GeomLibrary INSIDE LinalgLibrary (the
	// spliced geom bodies reference linalg:) and JsonLibrary outside both.
	private static List<String> geomSurvivingNames(String source) {
		return definedNames(LibraryDefunPruner
			.prune(VecLibrary.process(LispPreludeLibrary
				.process(UrlLibrary.process(JsonLibrary.process(LinalgLibrary.process(GeomLibrary
					.process(TorchLibrary.process(UserMacroExpander.expand(LispReader.readAllFromString(source))))))))))
			.whole());
	}

	private static List<String> definedNames(List<LispVal> program) {
		List<String> names = new ArrayList<>();
		for (LispVal form : program) {
			String name = definitionName(form);
			if (name != null) {
				names.add(name);
			}
		}
		return names;
	}

	@Nullable private static String definitionName(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& (op.name().equals("DEFUN") || op.name().equals("RONTOLISP:ASYNC-DEFUN")
						|| op.name().equals("DEFPARAMETER") || op.name().equals("DEFVAR")
						|| op.name().equals("DEFCONSTANT"))
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
			return name.name();
		}
		return null;
	}

	// An ASDF system spliced from an in-memory "disk", then run through the CLI's
	// compile-path chain and pruned -- the third-party half of the pass. LoadInliner
	// brackets what it splices with the provenance markers the pruner reads.
	private static List<LispVal> spliceSystem(String source, Map<String, String> files) {
		List<LispVal> loaded = LoadInliner.inline(LispReader.readAllFromString(source), path -> {
			String src = files.get(path);
			if (src == null) {
				throw new java.io.FileNotFoundException(path);
			}
			return src;
		});
		return UsocketLibrary.process(GrayStreamsLibrary.process(LispPreludeLibrary.process(loaded)), Features.JVM);
	}

	// The surviving names by MEMBER. A form UserMacroExpander rebuilt comes back
	// canonically qualified (DEMO:USED) while one it left alone keeps the library's raw
	// spelling (USED); which of the two a defun gets is not what these tests are about.
	private static List<String> memberNames(List<LispVal> program) {
		return definedNames(program).stream().map(LispSymbol::memberName).toList();
	}

	private static List<String> systemDefinedNames(String source, Map<String, String> files) {
		return memberNames(LibraryDefunPruner.prune(UserMacroExpander.expand(spliceSystem(source, files))).whole());
	}

	// A one-file system named "demo" exporting USED; the caller supplies its body.
	private static Map<String, String> demoSystem(String body) {
		return Map.of("demo.asd", "(defsystem :demo :components ((:file \"demo\")))", "demo.lisp",
				"(defpackage :demo (:use :cl) (:export :used))\n(in-package :demo)\n" + body);
	}

	@Test
	void keepsOnlyTheTransitiveClosureOfTheCalledLinalgFunction() {
		List<String> names = definedNames(spliceAndPrune("(print (linalg:to-list (linalg:zeros '(2 2))))"));
		assertThat(names).contains("LINALG:ZEROS", "LINALG:TO-LIST")
			// %la-make is the constructor funnel zeros goes through
			.contains("LINALG::%LA-MAKE")
			// unrelated members of the library are dropped
			.doesNotContain("LINALG:DET", "LINALG:INV", "LINALG:RANDN", "LINALG:MATMUL");
	}

	@Test
	void dropsTheRngSeedsWhenNoRngFunctionIsReachable() {
		List<String> names = definedNames(spliceAndPrune("(print (linalg:to-list (linalg:zeros '(2))))"));
		assertThat(names).doesNotContain("LINALG::%LA-RNG-S1", "LINALG::%LA-RNG-S2", "LINALG::%LA-RNG-S3",
				"LINALG::%LA-RNG-NEXT");
	}

	@Test
	void keepsTheRngSeedsThroughTheRngClosure() {
		List<String> names = definedNames(
				spliceAndPrune("(linalg:seed 42) (print (linalg:to-list (linalg:randn '(2))))"));
		assertThat(names).contains("LINALG:SEED", "LINALG:RANDN", "LINALG::%LA-RNG-NEXT", "LINALG::%LA-RNG-S1",
				"LINALG::%LA-RNG-S2", "LINALG::%LA-RNG-S3");
	}

	@Test
	void keepsOnlyTheTransitiveClosureOfTheCalledTorchFunction() {
		List<String> names = definedNames(spliceAndPrune("(print (torch:data (torch:tensor '(1.0 2.0))))"));
		assertThat(names).contains("TORCH:TENSOR", "TORCH:DATA")
			// the record constructor and the data coercion funnel tensor goes through
			.contains("TORCH::%T-NEW", "TORCH::%T-AS-DATA")
			// the linalg defuns the kept torch bodies reference stay too
			.contains("LINALG:FROM-LIST")
			// unrelated members of both libraries are dropped
			.doesNotContain("TORCH:BACKWARD", "TORCH:MATMUL", "TORCH:SOFTMAX", "LINALG:DET", "LINALG:MATMUL")
			// the tensor record's own accessors prune with them: only the two the kept
			// bodies (and the tensor's printer) read survive, and the module and
			// optimizer records leave whole -- printer method included
			.contains("TORCH::%T-DATA", "TORCH::%T-REQUIRES-GRAD")
			.doesNotContain("TORCH::%T-PARENTS", "TORCH::%T-BACKWARD-FN", "TORCH::%M-NEW", "TORCH::%M-KIND",
					"TORCH::%M-PRINT", "TORCH::%O-NEW", "TORCH::%O-KIND", "TORCH::%O-PRINT");
	}

	@Test
	void keepsOnlyTheModuleLayerTheProgramReaches() {
		// The 461 module layer is defun-only for exactly this reason: a program that
		// builds one layer carries that layer's forward and the field accessors, and
		// none of the other layers, losses or the parameter walk.
		List<String> names = definedNames(
				spliceAndPrune("(print (torch:shape (torch:field (torch:linear 2 2) :weight)))"));
		assertThat(names).contains("TORCH:LINEAR", "TORCH:FIELD", "TORCH:MODULE", "TORCH:PARAMETER")
			.contains("TORCH::%M-LINEAR-FORWARD", "TORCH::%M-CELL")
			.doesNotContain("TORCH:EMBEDDING", "TORCH:LAYER-NORM", "TORCH:DROPOUT", "TORCH:SEQUENTIAL",
					"TORCH:MSE-LOSS", "TORCH:CROSS-ENTROPY-LOSS", "TORCH:PARAMETERS", "TORCH::%M-SET-MODE");
	}

	@Test
	void torchNoGradKeepsTheSynthesizedGradEnabledVariable() {
		// (torch:no-grad ...) expands to a let over torch::*grad-enabled* AFTER the
		// pruner runs (LispMacroExpander.expandTorchNoGrad), so the variable is a
		// hardcoded edge of the macro name -- the vec:aref -> vec:aset pattern.
		List<String> names = definedNames(spliceAndPrune("(torch:no-grad (print (torch:data (torch:tensor 1.0))))"));
		assertThat(names).contains("TORCH::*GRAD-ENABLED*");
	}

	@Test
	void setfOfVecArefKeepsTheSynthesizedVecAset() {
		// (setf (vec:aref v i) x) expands to (vec:aset v i x) AFTER the pruner runs,
		// so vec:aset is a hardcoded edge of vec:aref.
		List<String> names = definedNames(
				spliceAndPrune("(let ((v (vec:zeros 3))) (setf (vec:aref v 0) 1.0) (print (vec:aref v 0)))"));
		assertThat(names).contains("VEC:AREF", "VEC:ASET");
	}

	@Test
	void functionQuoteAndQuotedDesignatorAndAStringARunMakesANameOfCountAsReferences() {
		assertThat(definedNames(spliceAndPrune("(print (funcall #'linalg:ndim (linalg:zeros '(2))))")))
			.contains("LINALG:NDIM");
		assertThat(definedNames(spliceAndPrune("(print (funcall 'linalg:ndim (linalg:zeros '(2))))")))
			.contains("LINALG:NDIM");
		// A string holding the qualified name keeps the target once a live form can make
		// that name of a string, whoever hands it over; without one it is data.
		String shape = "(print (linalg:shape (linalg:zeros '(2)))) ";
		for (String text : List.of("linalg:ndim", "(linalg:ndim x)", "(linalg:ndim~{ ~a~})")) {
			String held = shape + "(print \"" + text + "\") ";
			for (String none : List.of("", "(print (intern (read-line) :keyword))",
					"(print (intern (concatenate 'string \"X-\" (read-line))))")) {
				assertThat(definedNames(spliceAndPrune(held + none))).as(held + none).doesNotContain("LINALG:NDIM");
			}
			for (String maker : List.of("(print (intern (read-line)))", "(print (mapcar #'find-symbol (list 1)))",
					"(print (read-from-string (read-line)))", "(print (funcall (aref #(intern) 0) (read-line)))",
					"(print (funcall (find-symbol \"INTERN\") (read-line)))",
					"(print (intern (concatenate 'string \"LINALG:\" (read-line))))",
					"(print (intern \"LINALG:NDIM\"))")) {
				assertThat(definedNames(spliceAndPrune(held + maker))).as(held + maker).contains("LINALG:NDIM");
			}
		}
		// ... where a reader ends the name there: what an error message opens with, and a
		// longer name, are other tokens.
		assertThat(definedNames(spliceAndPrune(
				shape + "(print (intern (read-line))) (print \"LINALG:NDIM: ~a is no array (linalg:ndim-of x)\")")))
			.doesNotContain("LINALG:NDIM");
	}

	@Test
	void anUnqualifiedNameInAStringCountsOnlyAsCodeNotAsAWord() {
		// A dead definition spells `read` and so pulls the prelude reader in; whether it
		// SURVIVES the prune is the string rule's. "already" and a docstring's "read"
		// hold the letters READ and are prose; "(read s)" is code text a read-from-string
		// could evaluate.
		Function<String, List<String>> beside = form -> systemDefinedNames(
				"(asdf:load-system :demo) (print (demo:used)) (print (intern (read-line))) " + form,
				demoSystem("(defun used () 1) (defun unused (s) (read s))"));
		assertThat(beside.apply("(print \"already read\")")).doesNotContain("READ", "%RD-DATUM");
		assertThat(beside.apply("(print \"(read s)\")")).contains("READ", "%RD-DATUM");
		assertThat(beside.apply("(print \"#'read\")")).contains("READ");
		assertThat(beside.apply("(print \"read\")")).contains("READ");
		// The "read" of a component import is the stream's, an operation of the canonical
		// ABI, and the import calls nothing.
		assertThat(beside.apply("(rontolisp::%component-import (:async \"body-stream\" \"read\" body-read))"))
			.doesNotContain("READ", "%RD-DATUM");
		// clojure.lisp spells it too, as the name of a method as well; a program that
		// makes no name of a string calls nothing by its keywords and texts.
		for (String source : List.of("(println \"(read s)\")", "(println (:read {:read 1}))")) {
			assertThat(clojureDefinedNames(source)).as(source).doesNotContain("READ", "%RD-DATUM");
		}
	}

	private static List<String> clojureDefinedNames(String source) {
		return definedNames(CompileFrontendAccess.clojure(source, true, false).forms());
	}

	@Test
	void bareNamesInsideInPackageResolveAgainstTheLibrary() {
		// The analysis runs on a PackageResolver-resolved copy, so a bare exported name
		// under (in-package linalg) references the qualified library defun.
		List<String> names = definedNames(spliceAndPrune("""
				(in-package :linalg)
				(cl:print (to-list (zeros (cl:quote (2)))))
				"""));
		assertThat(names).contains("LINALG:ZEROS", "LINALG:TO-LIST").doesNotContain("LINALG:DET");
	}

	@Test
	void aResidualRuntimeLoadKeepsEverything() {
		String source = "(print (linalg:shape (linalg:zeros '(2)))) (load (concatenate 'string \"x\" \".lisp\"))";
		List<LispVal> spliced = splice(source);
		assertThat(LibraryDefunPruner.prune(spliced).whole()).isSameAs(spliced);
	}

	@Test
	void usocketKeepsWhatItsMacrosExpandIntoAndNothingElse() {
		// usocket's with-* macros and %usock-guard expand after this pass, into calls the
		// AST does not contain: each is an edge of the macro's name.
		assertThat(definedNames(
				spliceAndPrune("(usocket:with-client-socket (s st \"127.0.0.1\" 1234) (print (read-line st)))")))
			.contains("USOCKET:SOCKET-CONNECT", "USOCKET:SOCKET-STREAM", "USOCKET:SOCKET-CLOSE",
					"USOCKET::%USOCK-RESIGNAL")
			.doesNotContain("USOCKET:SOCKET-LISTEN", "USOCKET:GET-PEER-ADDRESS", "USOCKET:WAIT-FOR-INPUT");
		assertThat(definedNames(spliceAndPrune("(usocket:with-socket-listener (l \"127.0.0.1\" 0) (print l))")))
			.contains("USOCKET:SOCKET-LISTEN", "USOCKET:SOCKET-CLOSE")
			.doesNotContain("USOCKET:SOCKET-CONNECT");
		// A printed condition name keeps its class and not the name service's defuns,
		// whose make-array turned the printer's vector walk on (about 144 KB of wasm).
		List<LispVal> printed = spliceAndPrune("(print 'usocket:ns-error)");
		assertThat(printed.stream().map(LispVal::print))
			.anyMatch(form -> form.startsWith("(DEFINE-CONDITION USOCKET:NS-ERROR "));
		assertThat(definedNames(printed)).isEmpty();
		// The server, which starts threads, comes only with one of its own names.
		assertThat(definedNames(splice("(print (usocket:socket-listen nil 0))")))
			.doesNotContain("USOCKET:SOCKET-SERVER");
		assertThat(definedNames(spliceAndPrune("(print #'usocket:echo-tcp-handler)")))
			.containsExactly("USOCKET:ECHO-TCP-HANDLER");
	}

	@Test
	void httpLispDefinitionsAreNeverPruned() {
		// http.lisp (the --component fetch/serve glue over wit-imported wasi:http) is
		// not a prunable library: its defuns -- including the stream/future body
		// helpers -- must survive the default-on pruner, or a compiled fetch would
		// error at runtime. HttpLibrary does its own reachability-based member filter.
		List<LispVal> spliced = HttpLibrary.process(
				LispReader.readAllFromString("(print (rontolisp:await (rontolisp:fetch \"http://example.com\")))"),
				am.ik.rontolisp.compiler.WitExportDirective.Backend.WASM_COMPONENT, false);
		List<String> names = definedNames(LibraryDefunPruner.prune(spliced).whole());
		assertThat(names).contains("RONTOLISP:FETCH", "%HTTP-BODY-VALUE", "%HTTP-WRITE-BODY", "%FETCH-SEND");
	}

	@Test
	void aProgramWithoutLibrariesIsReturnedUnchanged() {
		List<LispVal> program = LispReader.readAllFromString("(defun f (x) (+ x 1)) (print (f 2))");
		assertThat(LibraryDefunPruner.prune(program).whole()).isSameAs(program);
	}

	@Test
	void uiopWithInputAndWithOutputKeepTheirPreludeHelpers() {
		// The %call-with-input / %call-with-output prelude entries are reached from
		// the with-input / with-output expansions, which run inside the expression
		// compilers, after this walk -- without the surface-form roots the
		// tree-shaker drops the very entries the splice just added, and the
		// compiled program fails with "The function %CALL-WITH-INPUT is undefined"
		// while the interpreter (and the pruner-free test harnesses) work.
		assertThat(definedNames(spliceAndPrune("(print (uiop:with-input (s \"ab\") (read-char s)))")))
			.contains("%CALL-WITH-INPUT", "UIOP/STREAM:CALL-WITH-INPUT-FILE");
		assertThat(definedNames(spliceAndPrune("(print (uiop:with-output (o nil) (write-string \"q\" o)))")))
			.contains("%CALL-WITH-OUTPUT", "UIOP/STREAM:CALL-WITH-OUTPUT-FILE");
	}

	@Test
	void survivingFormsKeepTheirOrderAndPrinting() {
		String source = "(print (linalg:to-list (linalg:zeros '(2))))";
		List<LispVal> spliced = splice(source);
		List<LispVal> pruned = LibraryDefunPruner.prune(spliced).whole();
		assertThat(pruned.size()).isLessThan(spliced.size());
		// pruned is a subsequence of spliced: same objects, same relative order
		int j = 0;
		for (LispVal form : spliced) {
			if (j < pruned.size() && pruned.get(j) == form) {
				j++;
			}
		}
		assertThat(j).isEqualTo(pruned.size());
		// the user form survives verbatim at the end
		assertThat(pruned.get(pruned.size() - 1).print()).isEqualTo(spliced.get(spliced.size() - 1).print());
	}

	@Test
	void aThirdPartySystemsUnreachableDefinitionsAreDropped() {
		List<String> names = systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defun helper () 1)
				(defun used () (helper))
				(defun unused () 2)
				(defvar *dead-var* 3)
				(defconstant +dead-constant+ 4)
				"""));
		assertThat(names).contains("USED", "HELPER").doesNotContain("UNUSED", "*DEAD-VAR*", "+DEAD-CONSTANT+");
	}

	@Test
	void aSynthesizedCallEntryIsRootedByTheLiveFormsOnly() {
		// %stream-target is spliced on a surface fact (a stream producer is spelled) and
		// rooted on the same fact, because the call to it is synthesized after this
		// pass. A DEAD definition's spelling is no such fact: every lowered Scheme
		// program carried the resolver -- and, through its closure funcall, the JVM
		// eval runtime -- because scheme.lisp spells with-output-to-string in helpers
		// the program never calls.
		String dead = """
				(defun used () 1)
				(defun unused () (with-output-to-string (s) (princ 1 s)))
				""";
		assertThat(systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem(dead)))
			.contains("USED")
			.doesNotContain("UNUSED", "%STREAM-TARGET");
		String live = """
				(defun used () (helper))
				(defun helper () (with-output-to-string (s) (princ 1 s)))
				""";
		assertThat(systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem(live)))
			.contains("USED", "HELPER", "%STREAM-TARGET");
		// write, for pprint-logical-block's atom arm.
		assertThat(systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defun used () 1)
				(defun unused (o s) (pprint-logical-block (s o) (princ 1 s)))
				"""))).doesNotContain("UNUSED", "WRITE");
		assertThat(systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defun used () (helper 1 *standard-output*))
				(defun helper (o s) (pprint-logical-block (s o) (princ 1 s)))
				"""))).contains("USED", "HELPER", "WRITE");
		// The lists of operator names macro-function and special-operator-p ask are the
		// implementation's own: neither says the program walks a package or prints
		// pretty.
		assertThat(systemDefinedNames("(asdf:load-system :demo) (print (demo:used 'when))", demoSystem("""
				(defun used (name) (or (macro-function name) (special-operator-p name)))
				(defun unused (p s)
				  (do-symbols (x p) (princ x))
				  (with-package-iterator (next p :external) (next))
				  (pprint-logical-block (s p) (princ 1 s)))
				"""))).contains("USED", "%MACRO-FN", "SPECIAL-OPERATOR-P")
			.doesNotContain("UNUSED", "%DO-SYMBOLS-LIST", "%PACKAGE-SYMBOLS-WHERE", "%PACKAGE-ITERATOR-ENTRIES",
					"WRITE");
	}

	@Test
	void aThirdPartyVariableWithAnImpureInitformStaysEvenWhenNobodyReadsIt() {
		// Dropping a definition drops its initform with it. A defun can only ever fail
		// loudly ("undefined function"), but a (defvar *x* (register ...)) nobody READS
		// would lose the registration silently -- so an initform that is not provably a
		// pure value computation keeps its definition, and everything it names.
		List<String> names = systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defvar *registry* (make-hash-table))
				(defun register (k) (setf (gethash k *registry*) t))
				(defvar *registered* (register :thing))
				(defparameter *pure-but-dead* (list 1 2 3))
				(defun used () 1)
				"""));
		assertThat(names).contains("*REGISTERED*", "REGISTER", "*REGISTRY*").doesNotContain("*PURE-BUT-DEAD*");
		// A readtable the initform makes is no one else's while it is given its macro
		// characters; the current one is.
		List<String> readtables = systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defun array-reader (stream char arg) (list stream char arg))
				(defparameter *made* (let ((rt (copy-readtable nil)))
				                       (set-dispatch-macro-character #\\# #\\@ #'array-reader rt)
				                       rt))
				(defun at-reader (stream char) (list stream char))
				(defparameter *changed* (let ((rt (copy-readtable nil)))
				                          (set-macro-character #\\@ #'at-reader)
				                          rt))
				(defun used () 1)
				"""));
		assertThat(readtables).contains("*CHANGED*", "AT-READER").doesNotContain("*MADE*", "ARRAY-READER");
	}

	@Test
	void thirdPartyProvenanceSurvivesUserMacroExpansion() {
		// A library defun that calls the library's OWN macro is rebuilt by
		// UserMacroExpander (fresh cons cells, and the defmacro itself is dropped), which
		// is why provenance rides in the form list as a marker rather than on the form
		// objects or their indexes. Both defuns below take that path.
		List<String> names = systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defmacro twice (x) (list '* 2 x))
				(defun used () (twice 21))
				(defun unused () (twice 1))
				"""));
		assertThat(names).contains("USED").doesNotContain("UNUSED");
	}

	@Test
	void definitionsHiddenInAMacroProducedPrognAreStillPruned() {
		// UserMacroExpander flattens top-level progn/eval-when BEFORE expanding macros,
		// so
		// a progn a macro produced is never re-flattened -- the pruner does it itself, or
		// every definition inside one stays a root.
		List<String> names = systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defmacro defpair (a b) (list 'progn (list 'defun a '() 1) (list 'defun b '() 2)))
				(defpair alive orphan)
				(defun used () (alive))
				"""));
		assertThat(names).contains("ALIVE", "USED").doesNotContain("ORPHAN");
	}

	@Test
	void theProgramsOwnDeadDefinitionsGoUnlessTheirFormSaysSomethingOrALiveFormMakesNames() {
		// What runs as the form of a dead definition stands: the value of a variable or
		// of a slot the instances share, the object of an EQL specializer, the refusal
		// of a method its generic function does not take. All else a dead one has to say
		// a compile of the whole program says (RontoLispCliStreamsTest). And whatever a
		// live form can reach by a name it makes out of data stays: the program calls its
		// own functions so. What only a dead form makes reaches nothing. A function only
		// what a compound type expands to calls is called where the type is asked for.
		String definitions = """
				(defvar *count* 0)
				(defvar *counted* (incf *count*))
				(defparameter *unread* (list 1 2))
				(defstruct vertex x)
				(defclass shape () ())
				(defclass counting () ((n :allocation :class :initform (incf *count*))))
				(defgeneric area (shape))
				(defmethod area ((shape shape)) (vertex-x (make-vertex :x 1)))
				(defgeneric narrow (x))
				(defmethod narrow (x y) (list x y))
				(defmethod keyed ((key (eql (incf *count*)))) key)
				(defmethod print-object ((shape shape) stream) (princ "shape" stream))
				(define-condition unmet (error) ())
				(defun dead (x) (area (make-instance 'shape)) (error 'unmet) (eval (read)) (load x))
				(defun |small| () 1)
				(defun live () 2)
				(defun countedp (x) (eql x 1))
				(deftype counted (&optional n) (if (eql n 1) '(satisfies countedp) 'integer))
				""";
		String[] alwaysThere = { "DEFVAR *COUNT*", "DEFVAR *COUNTED*", "DEFCLASS COUNTING", "DEFGENERIC NARROW",
				"DEFMETHOD NARROW", "DEFMETHOD KEYED", "DEFTYPE COUNTED" };
		Function<String, List<String>> surviving = entry -> survivingHeads(
				CompileFrontendAccess.withSystemPath(definitions + entry, List.of(), true, false).forms())
			.stream()
			.filter(head -> head.matches("DEF.* (\\*COUNT\\*|\\*COUNTED\\*|\\*UNREAD\\*|VERTEX|SHAPE|COUNTING|AREA"
					+ "|NARROW|KEYED|PRINT-OBJECT|UNMET|DEAD|small|LIVE|COUNTEDP?)"))
			.toList();
		assertThat(surviving.apply("(print (live))")).contains(alwaysThere)
			.contains("DEFUN LIVE")
			.hasSize(alwaysThere.length + 1);
		assertThat(surviving.apply("(print (funcall (intern \"small\")))")).contains(alwaysThere)
			.contains("DEFUN small")
			.hasSize(alwaysThere.length + 1);
		assertThat(surviving.apply("(print (typep 1 '(counted 1)))")).contains(alwaysThere)
			.contains("DEFUN COUNTEDP")
			.hasSize(alwaysThere.length + 1);
		assertThat(surviving.apply("(area (make-instance 'shape))")).contains(alwaysThere)
			.contains("DEFSTRUCT VERTEX", "DEFCLASS SHAPE", "DEFGENERIC AREA", "DEFMETHOD AREA",
					"DEFMETHOD PRINT-OBJECT")
			.hasSize(alwaysThere.length + 5);
		assertThat(surviving.apply("(print (list #(1 (|small|)) #S(VERTEX :X LIVE)))")).contains(alwaysThere)
			.contains("DEFSTRUCT VERTEX", "DEFUN small", "DEFUN LIVE")
			.hasSize(alwaysThere.length + 3);
		for (String entry : List.of("(funcall (intern (string-upcase (read-line))))", "(funcall (read))",
				"(do-symbols (s) (when (fboundp s) (funcall s)))",
				"(mapcar #'funcall (package-shadowing-symbols :cl-user))",
				"(format t (concatenate 'string \"~/sma\" \"ll/\") 1)",
				"(loop :for s :being :the :symbols :do (when (fboundp s) (funcall s)))",
				"(defun total (l) (length l)) (rontolisp:wasm-export 'total :params '(:s-expr) :returns :int)")) {
			assertThat(surviving.apply(entry)).as(entry)
				.contains(alwaysThere)
				.contains("DEFPARAMETER *UNREAD*", "DEFSTRUCT VERTEX", "DEFCLASS SHAPE", "DEFGENERIC AREA",
						"DEFMETHOD AREA", "DEFMETHOD PRINT-OBJECT", "DEFINE-CONDITION UNMET", "DEFUN DEAD",
						"DEFUN small", "DEFUN LIVE", "DEFUN COUNTEDP")
				.hasSize(alwaysThere.length + 11);
		}
		// What the program's compiler-macro-function reads stays where the one form that
		// could have written it is dead.
		assertThat(survivingHeads(CompileFrontendAccess.withSystemPath("""
				(defun cm (x) (list x))
				(define-compiler-macro cm (x) (list 'list x))
				(defun dead (name) (setf (compiler-macro-function name) (lambda (form env) form)))
				(print (if (funcall #'compiler-macro-function 'cm) 1 2))
				""", List.of(), true, false).forms()))
			.contains("DEFUN COMPILER-MACRO-FUNCTION", "DEFVAR %COMPILER-MACRO-FUNCTION-WRITES%")
			.doesNotContain("DEFUN DEAD", "DEFUN %SET-COMPILER-MACRO-FUNCTION");
	}

	@Test
	void anExportedButUnreferencedThirdPartyFunctionIsStillPruned() {
		// Load-bearing tripwire: the scan runs on the PackageResolver-resolved copy,
		// where
		// the whole defpackage has already become (quote DEMO). If a future change let
		// the
		// :export clause survive into that copy, every exported name would anchor its
		// definition and the pass would stop pruning a library's public API -- measured
		// at
		// 62% of the reachable win on the cl-postgres tree.
		List<String> names = definedNames(
				LibraryDefunPruner.prune(UserMacroExpander.expand(spliceSystem("(asdf:load-system :demo) (print 1)",
						Map.of("demo.asd", "(defsystem :demo :components ((:file \"demo\")))", "demo.lisp",
								"(defpackage :demo (:use :cl) (:export :exported-but-dead))\n(in-package :demo)\n"
										+ "(defun exported-but-dead () 1)"))))
					.whole());
		assertThat(names).doesNotContain("EXPORTED-BUT-DEAD");
	}

	@Test
	void anUninternedDesignatorAWholeStringLiteralAndALiteralsElementKeepTheirThirdPartyTarget() {
		// (string '#:foo) / (find-symbol "FOO" :pkg) name a symbol without naming its
		// package, and find-symbol is folded at codegen time -- after this pass -- so the
		// designator is the only trace of the call it becomes. An element of a vector and
		// a slot of a structure name one as an element of a quoted list does.
		List<String> names = systemDefinedNames("""
				(asdf:load-system :demo)
				(print (funcall (intern (concatenate 'string "DEMO:" (string '#:by-designator)))))
				(print (find-symbol "BY-STRING" :demo))
				(defstruct vertex x)
				(print (list #(1 (demo::by-element)) #S(vertex :x demo::by-slot)))
				""", demoSystem("""
				(defun by-designator () 1)
				(defun by-string () 2)
				(defun by-element () 3)
				(defun by-slot () 4)
				(defun neither () 5)
				"""));
		assertThat(names).contains("BY-DESIGNATOR", "BY-STRING", "BY-ELEMENT", "BY-SLOT").doesNotContain("NEITHER");
		// The table of the systems spells each file, which is often named as the function
		// in it; what a system says in :entry-point names a function.
		Function<String, List<String>> asked = reader -> systemDefinedNames("""
				(asdf:load-system :demo)
				(print (funcall (intern (read-line))))
				(print (%s (asdf:find-system :demo)))
				""".formatted(reader), Map.of("demo.asd", """
				(defsystem :demo :entry-point "demo:main" :components ((:file "main")))
				""", "main.lisp", """
				(defpackage :demo (:use :cl))
				(in-package :demo)
				(defun main () 1)
				"""));
		assertThat(asked.apply("asdf:component-name")).doesNotContain("MAIN");
		assertThat(asked.apply("asdf::component-entry-point")).contains("MAIN");
	}

	@Test
	void aDeclaimIsNotAReferenceSource() {
		// declaim and a literal proclaim expand to nil on every backend, so nothing they
		// name can be called through them -- but an (inline F) specifier would otherwise
		// anchor F. A computed proclaim calls what it names.
		List<String> names = systemDefinedNames("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(declaim (inline dead-but-declaimed))
				(proclaim '(inline dead-but-proclaimed))
				(proclaim (declaration-of))
				(defun dead-but-declaimed () 1)
				(defun dead-but-proclaimed () 1)
				(defun declaration-of () '(optimize (speed 1)))
				(defun used () 2)
				"""));
		assertThat(names).contains("USED", "DECLARATION-OF")
			.doesNotContain("DEAD-BUT-DECLAIMED", "DEAD-BUT-PROCLAIMED");
	}

	// The surviving top-level operator+name pairs, so CLOS definitions are visible to
	// the assertions (definedNames sees only the defun family).
	private static List<String> survivingHeads(List<LispVal> program) {
		List<String> heads = new ArrayList<>();
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& cons.cdr() instanceof LispCons rest) {
				String name = switch (rest.car()) {
					case LispSymbol sym -> sym.name();
					// (defmethod (setf place) ...) renders as "(SETF PLACE)"; an
					// option-headed (defstruct (name (:opt ...)) ...) as its name.
					case LispCons designator when designator.car() instanceof LispSymbol head ->
						"SETF".equals(LispSymbol.memberName(head.name()))
								&& designator.cdr() instanceof LispCons placeCell
								&& placeCell.car() instanceof LispSymbol place
										? "(SETF " + LispSymbol.memberName(place.name()) + ")" : head.name();
					default -> null;
				};
				if (name != null) {
					heads.add(LispSymbol.memberName(op.name()) + " " + LispSymbol.memberName(name));
				}
			}
		}
		return heads;
	}

	private static List<String> systemSurvivingHeads(String source, Map<String, String> files) {
		return survivingHeads(LibraryDefunPruner.prune(UserMacroExpander.expand(spliceSystem(source, files))).whole());
	}

	// --- a class header is not a call site (the Lisp-2 namespaces) ---------------------

	@Test
	void aDefclassDoesNotKeepTheDefunOfTheSameName() {
		// geom:bounds is BOTH a defclass -- an unkeyed root, always emitted -- and a
		// defun. Counting the class header's own name as a function reference kept the
		// whole measurement chain in EVERY program that splices geom, one that touches
		// no solid included.
		List<String> names = geomSurvivingNames("(print (geom:vec3 1 2 3))");
		assertThat(names).contains("GEOM:VEC3")
			.doesNotContain("GEOM:BOUNDS", "GEOM:BOUNDS-UNION", "GEOM::%SOLID-BOUNDS", "GEOM::%VERTEX-EXTREMES",
					"GEOM:WORLD-TRANSFORM", "GEOM:COMPOSE", "GEOM:MAKE-TRANSFORM");
		// A program that actually measures still carries it whole.
		assertThat(geomSurvivingNames("(print (geom:bounds (geom:box 10)))")).contains("GEOM:BOUNDS",
				"GEOM:BOUNDS-UNION", "GEOM::%SOLID-BOUNDS", "GEOM::%VERTEX-EXTREMES", "GEOM:WORLD-TRANSFORM");
	}

	@Test
	void aSlotAccessorNameIsADefinitionAndAnInitformIsStillCode() {
		// The positional walk skips only the DEFINING names. A root defclass whose
		// accessor is spelled like a library defun does not keep it; the same form's
		// :initform does.
		List<String> names = geomSurvivingNames("""
				(defclass holder ()
				  ((seed :initform (linalg:zeros '(2 2)))
				   (extent :accessor geom:bounds-extent)))
				(print (make-instance 'holder))
				""");
		assertThat(names).contains("LINALG:ZEROS").doesNotContain("GEOM:BOUNDS-EXTENT");
	}

	@Test
	void unreferencedClosDefinitionsArePrunedAndTheirDefunClosureWithThem() {
		// The CLOS definition kinds are candidates like defuns now: a class, condition,
		// struct, generic and method nothing references leave, and a defun only their
		// bodies mentioned leaves with them.
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct point x y)
				(defclass shape () ((size :initarg :size)))
				(define-condition demo-error (error) ())
				(defgeneric area (s))
				(defmethod area ((s shape)) (scale 2))
				(defun scale (n) n)
				(defun used () 1)
				"""));
		assertThat(heads).contains("DEFUN USED")
			.doesNotContain("DEFSTRUCT POINT", "DEFCLASS SHAPE", "DEFINE-CONDITION DEMO-ERROR", "DEFGENERIC AREA",
					"DEFMETHOD AREA", "DEFUN SCALE");
	}

	@Test
	void aReferencedGenericKeepsItsMethodsAndTheirSpecializerClasses() {
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo::area (demo:used)))",
				demoSystem("""
						(defclass shape () ((size :initarg :size)))
						(defgeneric area (s))
						(defmethod area ((s shape)) (scale 2))
						(defun scale (n) n)
						(defun used () (make-instance 'shape :size 1))
						"""));
		assertThat(heads).contains("DEFGENERIC AREA", "DEFMETHOD AREA", "DEFCLASS SHAPE", "DEFUN SCALE", "DEFUN USED");
	}

	@Test
	void aMethodOnALiveGenericSpecializingADeadClassIsPruned() {
		// Per-method reachability: AREA is called, but no instance of GHOST can exist
		// (nothing references the class), so its method leaves while SHAPE's stays. A
		// method on a built-in type specializer has no class to gate on and stays with
		// the generic.
		List<String> heads = systemSurvivingHeads(
				"(asdf:load-system :demo) (print (demo::area (make-instance 'demo::shape)))", demoSystem("""
						(defclass shape () ())
						(defclass ghost () ())
						(defgeneric area (s))
						(defmethod area ((s shape)) 1)
						(defmethod area ((s ghost)) (ghost-helper))
						(defmethod area ((s string)) 3)
						(defun ghost-helper () 2)
						"""));
		assertThat(heads).contains("DEFCLASS SHAPE", "DEFMETHOD AREA", "DEFMETHOD AREA")
			.doesNotContain("DEFCLASS GHOST", "DEFUN GHOST-HELPER");
		assertThat(heads.stream().filter("DEFMETHOD AREA"::equals)).hasSize(2);
	}

	@Test
	void aLiveSubclassKeepsTheMethodsOnItsSuperclass() {
		// Applicability flows through inheritance textually: instantiating the subclass
		// references the superclass in its defclass form, so a method specializing on
		// the superclass stays reachable.
		List<String> heads = systemSurvivingHeads(
				"(asdf:load-system :demo) (print (demo::area (make-instance 'demo::square)))", demoSystem("""
						(defclass shape () ())
						(defclass square (shape) ())
						(defgeneric area (s))
						(defmethod area ((s shape)) 1)
						"""));
		assertThat(heads).contains("DEFCLASS SHAPE", "DEFCLASS SQUARE", "DEFMETHOD AREA");
	}

	@Test
	void aProtocolMethodIsGatedByItsSpecializerAlone() {
		// initialize-instance/print-object calls are synthesized by the expansions with
		// no textual reference, so methods on CL protocol names have no generic gate:
		// the live class keeps its :after method, the dead class loses it -- and the
		// defun only the dead one called leaves with it.
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (make-instance 'demo::live-class))",
				demoSystem("""
						(defclass live-class () ())
						(defclass dead-class () ())
						(defmethod initialize-instance :after ((obj live-class) &key) (live-hook obj))
						(defmethod initialize-instance :after ((obj dead-class) &key) (dead-hook obj))
						(defmethod print-object ((obj dead-class) stream) stream)
						(defun live-hook (o) o)
						(defun dead-hook (o) o)
						"""));
		assertThat(heads).contains("DEFCLASS LIVE-CLASS", "DEFMETHOD INITIALIZE-INSTANCE", "DEFUN LIVE-HOOK")
			.doesNotContain("DEFCLASS DEAD-CLASS", "DEFMETHOD PRINT-OBJECT", "DEFUN DEAD-HOOK");
		assertThat(heads.stream().filter("DEFMETHOD INITIALIZE-INSTANCE"::equals)).hasSize(1);
	}

	@Test
	void anAccessorReferenceKeepsTheDefiningClassButProvesNoInstance() {
		// (size x) needs the class kept so the reader generic exists -- but an accessor
		// reference alone is not an instantiation, so a protocol method on the class
		// still leaves when nothing can create one.
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo::size demo::*thing*))",
				demoSystem("""
						(defclass shape () ((size :initarg :size :accessor size)))
						(defmethod initialize-instance :after ((obj shape) &key) obj)
						(defparameter *thing* nil)
						"""));
		assertThat(heads).contains("DEFCLASS SHAPE").doesNotContain("DEFMETHOD INITIALIZE-INSTANCE");
	}

	@Test
	void structGeneratedNamesEachKeepTheDefstruct() {
		Map<String, String> files = demoSystem("""
				(defstruct point x y)
				(defstruct (rect (:constructor build-rect) (:conc-name rc-) (:predicate rectp)) w h)
				(defstruct orphan z)
				(defun used () 1)
				""");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (print (demo::make-point :x 1))", files))
			.contains("DEFSTRUCT POINT")
			.doesNotContain("DEFSTRUCT ORPHAN", "DEFSTRUCT RECT");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (print (demo::point-x demo::pt))", files))
			.contains("DEFSTRUCT POINT");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (print (demo::copy-point demo::pt))", files))
			.contains("DEFSTRUCT POINT");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (print (demo::rc-w demo::r))", files))
			.contains("DEFSTRUCT RECT")
			.doesNotContain("DEFSTRUCT POINT");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (print (demo::rectp demo::r))", files))
			.contains("DEFSTRUCT RECT");
	}

	@Test
	void anIncludingStructsInheritedAccessorKeepsIt() {
		// child-x reads an inherited slot: the accessor name is generated over the
		// :include parent's slot list, so the child must be keyed under it -- and the
		// kept child's form references the parent, which :include needs registered.
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo::child-x demo::c))",
				demoSystem("""
						(defstruct parent x)
						(defstruct (child (:include parent)) y)
						(defun used () 1)
						"""));
		assertThat(heads).contains("DEFSTRUCT CHILD", "DEFSTRUCT PARENT");
	}

	@Test
	void aConditionIsKeptByItsSignallingReferenceOrItsReader() {
		Map<String, String> files = demoSystem("""
				(define-condition demo-error (error) ((code :initarg :code :reader demo-error-code)))
				(define-condition dead-error (error) ())
				(defun used () 1)
				""");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (error 'demo::demo-error :code 1)", files))
			.contains("DEFINE-CONDITION DEMO-ERROR")
			.doesNotContain("DEFINE-CONDITION DEAD-ERROR");
		assertThat(systemSurvivingHeads(
				"(asdf:load-system :demo) (handler-case (demo:used) (error (e) (demo::demo-error-code e)))", files))
			.contains("DEFINE-CONDITION DEMO-ERROR");
	}

	@Test
	void aDeftypeIsKeptByWhatNamesItOrByARunThatCanBringItsName() {
		// A type is asked for by its name alone, so it goes as a function does, and what
		// only its expansion calls with it: one a macro wrote, which stands behind the
		// program again for the compilers, and the record of what a compound specifier
		// expands to, or a binding that reads as one. A declamation asks for none.
		Map<String, String> files = demoSystem("""
				(deftype small () '(satisfies smallp))
				(defun smallp (x) (< -10 x 10))
				(deftype chain () 'small)
				(deftype odds (&optional n) (if (eql n 1) '(satisfies oddsp) 'integer))
				(defun oddsp (x) (member x '(1 3)))
				(macrolet ((define (name predicate)
				             `(progn (deftype ,name () '(satisfies ,predicate)) (defun ,predicate (x) x))))
				  (define made madep))
				(deftype octet () '(unsigned-byte 8))
				(declaim (ftype (function (small octet) t) used))
				(defun used (x) x)
				(defun checked (x) (declare (type small x)) x)
				(defun odds-of (x) (let ((odds (smallp x))) odds))
				(defclass holder () ((item :type small)))
				""");
		Function<String, List<String>> types = program -> systemSurvivingHeads("(asdf:load-system :demo) " + program,
				files)
			.stream()
			.filter(head -> head.matches("DEFTYPE .*|DEFUN (SMALL|ODDS|MADE)P"))
			.distinct()
			.toList();
		String[] every = { "DEFTYPE SMALL", "DEFUN SMALLP", "DEFTYPE CHAIN", "DEFTYPE ODDS", "DEFTYPE MADE",
				"DEFUN MADEP", "DEFTYPE OCTET" };
		assertThat(types.apply("(print (demo:used 1))")).isEmpty();
		for (String named : List.of("(typep 1 'demo::small)", "(demo::checked 1)", "(make-instance 'demo::holder)",
				"(let ((type 'demo::small)) (subtypep type 'integer))")) {
			assertThat(types.apply("(print " + named + ")")).as(named)
				.containsExactlyInAnyOrder("DEFTYPE SMALL", "DEFUN SMALLP");
		}
		assertThat(types.apply("(print (typep 1 'demo::chain))")).containsExactlyInAnyOrder("DEFTYPE CHAIN",
				"DEFTYPE SMALL", "DEFUN SMALLP");
		assertThat(types.apply("(print (typep 1 'demo::made))")).containsExactlyInAnyOrder("DEFTYPE MADE",
				"DEFUN MADEP");
		assertThat(types.apply("(print (typep 1 '(demo::odds 1)))")).containsExactlyInAnyOrder("DEFTYPE ODDS",
				"DEFUN ODDSP");
		assertThat(types.apply("(deftype mine () 'demo::octet)")).containsExactlyInAnyOrder("DEFTYPE MINE",
				"DEFTYPE OCTET");
		// A name no form spells comes of data. A subtypep answers for one without a
		// definition and a make-array makes a general array of it, where a typep signals
		// that it is no type's.
		for (String made : List.of("(read)", "(intern (string-upcase (read-line)) :demo)",
				"(do-symbols (s :demo) (return s))")) {
			for (String compared : List.of("(subtypep %s 'integer)", "(reduce 'subtypep (list %s 'integer))")) {
				assertThat(types.apply("(print " + compared.formatted(made) + ")")).as(compared, made)
					.containsExactlyInAnyOrder(every);
			}
			assertThat(types.apply("(print (make-array 1 :element-type %s))".formatted(made))).as(made)
				.containsExactly("DEFTYPE OCTET");
			assertThat(types.apply("(print (typep 1 %s))".formatted(made))).as(made).isEmpty();
			assertThat(types.apply("(print %s)".formatted(made))).as(made).isEmpty();
		}
	}

	@Test
	void aMetaclassDefclassStaysARoot() {
		// A (:metaclass ...) definition runs the ensure-class driver at load time --
		// user :around code with arbitrary side effects -- so it is never a candidate.
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defclass meta-thing () ((x :initarg :x)) (:metaclass standard-class))
				(defun used () 1)
				"""));
		assertThat(heads).contains("DEFCLASS META-THING");
	}

	@Test
	void aMetaclassProtocolMethodIsCalledByTheRuntimeOfAMetaclassClass() {
		// The runtime of a (:metaclass ...) class is injected after this pass, and no
		// form
		// spells what it calls -- postmodern's dao-class slot methods were pruned, so
		// every DAO slot became a standard one on the compile paths ("Class FRUIT has a
		// key that is not also a slot"). A program with no such class calls none of them,
		// the closer-mop shim's own included.
		String methods = """
				(defclass meta (standard-class) ())
				(defclass dead-meta (standard-class) ())
				(defmethod closer-mop:validate-superclass ((c meta) (s standard-class)) t)
				(defmethod closer-mop:direct-slot-definition-class ((c meta) &rest initargs)
				  (declare (ignore initargs)) (call-next-method))
				(defmethod closer-mop:effective-slot-definition-class ((c meta) &rest initargs)
				  (declare (ignore initargs)) (call-next-method))
				(defmethod closer-mop:compute-effective-slot-definition ((c meta) name slots)
				  (declare (ignore name slots)) (call-next-method))
				(defmethod closer-mop:compute-slots :around ((c meta)) (call-next-method))
				(defmethod closer-mop:slot-value-using-class ((c meta) object slot)
				  (declare (ignore object slot)) (call-next-method))
				(defmethod (setf closer-mop:slot-value-using-class) (value (c meta) object slot)
				  (declare (ignore value object slot)) (call-next-method))
				(defmethod closer-mop:effective-slot-definition-class ((c dead-meta) &rest initargs)
				  (declare (ignore initargs)) (call-next-method))
				""";
		assertThat(systemSurvivingHeads("""
				(asdf:load-system :demo)
				(defclass thing () ((x :initarg :x)) (:metaclass demo::meta))
				(print (make-instance 'thing :x 1))
				""", demoSystem(methods)).stream().filter(head -> head.startsWith("DEFMETHOD ")))
			.containsExactlyInAnyOrder("DEFMETHOD VALIDATE-SUPERCLASS", "DEFMETHOD DIRECT-SLOT-DEFINITION-CLASS",
					"DEFMETHOD EFFECTIVE-SLOT-DEFINITION-CLASS", "DEFMETHOD COMPUTE-EFFECTIVE-SLOT-DEFINITION",
					"DEFMETHOD COMPUTE-SLOTS", "DEFMETHOD SLOT-VALUE-USING-CLASS",
					"DEFMETHOD (SETF SLOT-VALUE-USING-CLASS)");
		assertThat(systemSurvivingHeads(
				"(asdf:load-system :closer-mop) (asdf:load-system :demo) (print (find-class 'demo::meta))",
				demoSystem(methods)))
			.contains("DEFCLASS META")
			.noneMatch(head -> head.startsWith("DEFMETHOD "));
	}

	@Test
	void aSetfMethodIsKeyedUnderItsPlaceName() {
		// The place reference (setf (width ...)) is what keeps the writer generic: the
		// defgeneric survives (so the place stays registrable and dispatchable), and
		// with the class instantiated the methods survive too.
		List<String> heads = systemSurvivingHeads("""
				(asdf:load-system :demo)
				(defun poke (r) (setf (demo::width r) 3))
				(print (poke (make-instance 'demo::rect)))
				""", demoSystem("""
				(defclass rect () ())
				(defgeneric width (r))
				(defgeneric (setf width) (v r))
				(defmethod width ((r rect)) 1)
				(defmethod (setf width) (v (r rect)) v)
				(defclass dead () ())
				"""));
		assertThat(heads)
			.contains("DEFMETHOD (SETF WIDTH)", "DEFGENERIC (SETF WIDTH)", "DEFMETHOD WIDTH", "DEFCLASS RECT")
			.doesNotContain("DEFCLASS DEAD");
	}

	@Test
	void aMethodOnlySetfGenericKeepsItsMethodOnThePlaceReferenceAlone() {
		// No (defgeneric (setf title)) anywhere: pruning the only setf method would
		// leave a kept (setf (title ...)) place with no writer registration to expand
		// through, so a method-only setf generic has no specializer gate.
		List<String> heads = systemSurvivingHeads("""
				(asdf:load-system :demo)
				(defun poke (r) (setf (demo::title r) 3))
				(print (poke nil))
				""", demoSystem("""
				(defclass rect () ())
				(defmethod (setf title) (v (r rect)) v)
				"""));
		assertThat(heads).contains("DEFMETHOD (SETF TITLE)");
	}

	@Test
	void aMethodOnlyLocalGenericKeepsItsMethodsOnceTheNameIsLive() {
		// No defgeneric anywhere: pruning the last method of a live name would leave a
		// kept call site compiling against no definition at all, so a method-only
		// generic has no specializer gate -- and the kept method's own specializer
		// keeps its class registered.
		List<String> heads = systemSurvivingHeads("""
				(asdf:load-system :demo)
				(defun poke (x) (demo::render x))
				(print (poke nil))
				""", demoSystem("""
				(defclass never-made () ())
				(defmethod render ((x never-made)) x)
				"""));
		assertThat(heads).contains("DEFMETHOD RENDER", "DEFCLASS NEVER-MADE");
	}

	@Test
	void aForgedNameTemplateKeepsEveryDefinitionItCanProduce() {
		// sxql's find-constructor: (symbol-function (intern (concatenate 'string
		// "MAKE-" (symbol-name x) suffix))) resolves struct constructors the program
		// never spells. The literal pieces form a template; every member it can
		// produce counts as referenced -- while a definition outside the template
		// still prunes.
		List<String> heads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo:used :=))", demoSystem("""
				(defstruct (=-op (:constructor make-=-op)) left right)
				(defstruct unrelated-thing a)
				(defun used (name)
				  (funcall (symbol-function
				            (intern (concatenate 'string "MAKE-" (symbol-name name) "-OP")))))
				"""));
		assertThat(heads).contains("DEFSTRUCT =-OP").doesNotContain("DEFSTRUCT UNRELATED-THING");
		// The format spelling of the same forge, with the pieces in a control string.
		List<String> formatHeads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo:used :=))",
				demoSystem("""
						(defstruct (=-op (:constructor make-=-op)) left right)
						(defstruct unrelated-thing a)
						(defun used (name)
						  (funcall (symbol-function (intern (format nil "MAKE-~a-OP" name)))))
						"""));
		assertThat(formatHeads).contains("DEFSTRUCT =-OP").doesNotContain("DEFSTRUCT UNRELATED-THING");
		// The whole of it put in one case, a quoted symbol among its pieces: rove's
		// reporter class.
		List<String> casedHeads = systemSurvivingHeads("(asdf:load-system :demo) (print (demo:used :spec))",
				demoSystem("""
						(defclass spec-reporter () ())
						(defclass spec-other () ())
						(defun used (style)
						  (make-instance (intern (string-upcase (format nil "~a-~A" style '#:reporter)) :demo)))
						"""));
		assertThat(casedHeads).contains("DEFCLASS SPEC-REPORTER").doesNotContain("DEFCLASS SPEC-OTHER");
		// A piece is read through the let that names it, a substituted character as
		// either
		// one (lack's find-middleware), unless the variable or its characters may change.
		String finder = """
				(defparameter *demo-part-one* 1)
				(defparameter *other* 2)
				(defun used (name)
				  (let* ((part (concatenate 'string "DEMO/PART/" (symbol-name name))) (in :demo))
				    CHANGE
				    (intern (format nil "*~A*" (substitute-if #\\- (lambda (c) (char= c #\\/)) part)) in)))
				""";
		String user = "(asdf:load-system :demo) (print (demo:used :one))";
		assertThat(systemDefinedNames(user, demoSystem(finder.replace("CHANGE", "")))).contains("*DEMO-PART-ONE*")
			.doesNotContain("*OTHER*");
		for (String change : List.of("(setq part name)", "(nstring-upcase part)", "(setf (char part 0) #\\X)",
				"(dolist (part (list name)) (used part))")) {
			assertThat(systemDefinedNames(user, demoSystem(finder.replace("CHANGE", change)))).as(change)
				.contains("*DEMO-PART-ONE*", "*OTHER*");
		}
	}

	@Test
	void subclassEnumerationRootsEveryClass() {
		// cl-dbi's find-driver reaches a driver class through
		// (c2mop:class-direct-subclasses (find-class 'dbi-driver)) and a forged
		// string -- no name reference at all -- so a program that enumerates
		// subclasses keeps every third-party class; defuns still prune.
		List<String> heads = systemSurvivingHeads("""
				(asdf:load-system :demo)
				(print (demo:used "x"))
				""", demoSystem("""
				(defclass driver-base () ())
				(defclass secret-driver (driver-base) ())
				(defun used (name)
				  (find name (%class-direct-subclasses (find-class 'driver-base))
				        :key (lambda (c) c) :test (lambda (a b) t)))
				(defun unused () 1)
				"""));
		assertThat(heads).contains("DEFCLASS SECRET-DRIVER", "DEFCLASS DRIVER-BASE").doesNotContain("DEFUN UNUSED");
	}

	@Test
	void defgenericInlineMethodsFallAndStayWithTheGeneric() {
		Map<String, String> files = demoSystem("""
				(defgeneric describe-it (x) (:method ((x string)) x))
				(defgeneric dead-generic (x) (:method ((x string)) x))
				(defun used () 1)
				""");
		assertThat(systemSurvivingHeads("(asdf:load-system :demo) (print (demo::describe-it \"a\"))", files))
			.contains("DEFGENERIC DESCRIBE-IT")
			.doesNotContain("DEFGENERIC DEAD-GENERIC");
	}

	@Test
	void aBuiltinSystemSplicedAsADependencyPrunesToWhatTheProgramReaches() {
		// The shims: usocket, with the %usock-guard edge to %usock-resignal;
		// bordeaux-threads, with the edges of with-lock-held's expansion; the
		// trivial-gray-streams adapter, whose methods specialize on its own classes and
		// are defined on rontolisp's generics. The class registry finds bordeaux-threads'
		// timeout by its member. A walk hands out every symbol of the package it says,
		// of any where it says none.
		Map<String, String> files = Map.of("netapp.asd", """
				(defsystem :netapp
				  :depends-on (:usocket :bordeaux-threads :trivial-gray-streams)
				  :components ((:file "netapp")))
				""", "netapp.lisp", """
				(defpackage :netapp (:use :cl) (:export :connect :counted :locks :own :walked))
				(in-package :netapp)
				(defvar *lock* nil)
				(defclass counting (trivial-gray-streams:fundamental-character-output-stream) ())
				(defmethod trivial-gray-streams:stream-write-char ((stream counting) character) character)
				(defun connect ()
				  (bordeaux-threads:with-lock-held (*lock*) (usocket:socket-connect "127.0.0.1" 1234)))
				(defun counted ()
				  (handler-case (write-char #\\a (make-instance 'counting)) (timeout () nil)))
				(defun locks () (loop for s being the external-symbols of :bt collect (fboundp s)))
				(defun own (&aux n) (do-symbols (s '#:netapp n) (push (fboundp s) n)))
				(defun walked (p &aux n) (do-external-symbols (s p n) (push (fboundp s) n)))
				""");
		assertThat(systemSurvivingHeads("(asdf:load-system :netapp) (netapp:connect)", files))
			.contains("DEFUN SOCKET-CONNECT", "DEFUN %USOCK-RESIGNAL", "DEFUN %USOCK-FAILED", "DEFUN ACQUIRE-LOCK",
					"DEFUN RELEASE-LOCK")
			.doesNotContain("DEFUN SOCKET-CLOSE", "DEFUN GET-PEER-ADDRESS", "DEFUN MAKE-SEMAPHORE",
					"DEFSTRUCT SEMAPHORE", "DEFINE-CONDITION TIMEOUT", "DEFCLASS FUNDAMENTAL-STREAM",
					"DEFMETHOD STREAM-WRITE-CHAR");
		assertThat(systemSurvivingHeads("(asdf:load-system :netapp) (netapp:counted)", files))
			.contains("DEFCLASS FUNDAMENTAL-CHARACTER-OUTPUT-STREAM", "DEFMETHOD STREAM-WRITE-CHAR",
					"DEFUN %GRAY-WRITE-CHAR-DISPATCH", "DEFINE-CONDITION TIMEOUT")
			.doesNotContain("DEFUN ACQUIRE-LOCK", "DEFUN SOCKET-CONNECT", "DEFMETHOD STREAM-READ-BYTE");
		assertThat(systemSurvivingHeads("(asdf:load-system :netapp) (netapp:locks)", files))
			.contains("DEFUN MAKE-SEMAPHORE", "DEFSTRUCT SEMAPHORE", "DEFINE-CONDITION TIMEOUT")
			.doesNotContain("DEFUN SOCKET-CONNECT", "DEFCLASS FUNDAMENTAL-STREAM");
		assertThat(systemSurvivingHeads("(asdf:load-system :netapp) (netapp:own)", files))
			.doesNotContain("DEFUN MAKE-SEMAPHORE", "DEFUN SOCKET-CONNECT", "DEFCLASS FUNDAMENTAL-STREAM");
		assertThat(systemSurvivingHeads("(asdf:load-system :netapp) (netapp:walked :usocket)", files))
			.contains("DEFUN MAKE-SEMAPHORE", "DEFUN SOCKET-CONNECT", "DEFCLASS FUNDAMENTAL-STREAM");
	}

	@Test
	void aLibrarySplicedBesideTheProgramPrunesToWhatTheLiveFormsReach(@TempDir Path systems) throws IOException {
		// Gray streams, the pushback of unread-char, the pretty printer, uiop and the
		// ASDF
		// runtime stand beside the program with no bracket of a system around them, and a
		// dead definition of the system splices each: no function, class, generic or
		// method
		// of theirs may stay. Alive, the same definitions keep what a macro's expansion
		// or
		// a backend calls of them after this pass, which no form spells.
		for (Map.Entry<String, String> file : demoSystem("""
				(export '(quiet))
				(defun doubled (x) (list '* x 2))
				(defmacro twice (x) (doubled x))
				(defclass upcased (rontolisp:fundamental-character-output-stream) ())
				(defmethod rontolisp:stream-write-char ((stream upcased) character) character)
				(defun quiet () 1)
				(defun used (x)
				  (let ((*standard-output* (make-instance 'upcased)) (*error-output* *standard-output*))
				    (mapc #'write-line x)
				    (warn "~a" x)
				    (pprint-logical-block (*standard-output* x) (princ x))
				    (format t "~<~a~:>" x))
				  (unread-char (read-char *query-io*) *query-io*)
				  (uiop:with-temporary-file (:pathname p) (print p))
				  (asdf:oos 'asdf:load-op (asdf:find-system :demo)))
				""").entrySet()) {
			Files.writeString(systems.resolve(file.getKey()), file.getValue());
		}
		Function<String, List<String>> surviving = program -> CompileFrontendAccess
			.withSystemPath("(asdf:load-system :demo) " + program, List.of(systems.toString()), true, false)
			.forms()
			.stream()
			.map(LispVal::print)
			.toList();
		assertThat(surviving.apply("(demo:quiet)")).noneMatch(
				form -> form.matches("(?s)\\(DEF\\S+ \\(?(SETF )?(RONTOLISP:+(%GRAY|STREAM|FUNDAMENTAL|[%*]UNREAD)"
						+ "|%PP-|UIOP|%?ASDF|DOUBLED).*"));
		// A form read at run time reaches the (setf name) function of a standard accessor
		// where the program names it, not by the names the read makes reachable.
		assertThat(surviving.apply("(print (eval (read)))")).noneMatch(form -> form.startsWith("(DEFUN |%setf-C"));
		// What an expander calls stays where an evaluator can expand the macro.
		assertThat(surviving.apply("(mapc #'eval '((demo::twice 2)))"))
			.anyMatch(form -> form.startsWith("(DEFUN DOUBLED "));
		assertThat(surviving.apply("(demo:used '(\"a\"))"))
			.anyMatch(form -> form.startsWith("(DEFUN RONTOLISP::%GRAY-WRITE-LINE-BOUNDS-DISPATCH "))
			.anyMatch(form -> form.startsWith("(DEFUN RONTOLISP::%GRAY-WRITE-LINE-DISPATCH "))
			.anyMatch(form -> form.startsWith("(DEFGENERIC RONTOLISP:STREAM-WRITE-CHAR "))
			.anyMatch(form -> form.startsWith("(DEFUN %PP-START "))
			.anyMatch(form -> form.startsWith("(DEFUN %PP-END "))
			.anyMatch(form -> form.startsWith("(DEFUN %PP-LAYOUT "))
			.anyMatch(form -> form.startsWith("(DEFUN %PP-EMIT "))
			.anyMatch(form -> form.startsWith("(DEFUN UIOP/STREAM:CALL-WITH-TEMPORARY-FILE "))
			.anyMatch(form -> form.startsWith("(DEFCLASS ASDF:LOAD-OP "))
			.noneMatch(form -> form.startsWith("(DEFCLASS ASDF:PROGRAM-OP "));
	}

	@Test
	void theVendoredClPpcreLosesItsStaticallyDeadDefunsAndKeepsTheCalledOnes() {
		// Pins the vendored src/test/resources/cl-ppcre snapshot, not upstream. Both dead
		// names occur exactly once in that tree (their own defun) and neither is
		// exported, so no program can reach them.
		List<String> names = memberNames(
				LibraryDefunPruner.prune(UserMacroExpander.expand(UsocketLibrary.process(
						GrayStreamsLibrary.process(LispPreludeLibrary.process(LoadInliner.inline(
								LispReader.readAllFromString(
										"(asdf:load-system :cl-ppcre) (print (cl-ppcre:scan \"a\" \"a\"))"),
								SourceLoader.fileSystem(), null, List.of("src/test/resources/cl-ppcre")))),
						Features.JVM)))
					.whole());
		// scan itself is a defgeneric, so the defuns on its path are what this asserts.
		assertThat(names).contains("CREATE-SCANNER-AUX", "PARSE-STRING")
			.doesNotContain("CHARMAP-CONTENTS", "STRING-LIST-TO-SIMPLE-STRING");
	}

	@Test
	void stripSystemMarkersDropsTheBracketsWithoutPruningAnything() {
		// What the CLI runs under --dynamic/--no-prune: those escape hatches must emit
		// the artifact they emitted before the markers existed.
		List<LispVal> spliced = spliceSystem("(asdf:load-system :demo) (print 1)",
				demoSystem("(defun used () 1)\n(defun unused () 2)"));
		List<LispVal> stripped = LibraryDefunPruner.stripSystemMarkers(spliced);
		assertThat(stripped.stream().map(LispVal::print))
			.noneMatch(form -> form.contains("%BEGIN-SYSTEM") || form.contains("%END-SYSTEM"));
		assertThat(definedNames(stripped)).contains("USED", "UNUSED");
		assertThat(stripped.size()).isEqualTo(spliced.size() - 2);
	}

	@Test
	void jsonParseClosureKeepsTheParserHelpers() {
		List<String> names = definedNames(spliceAndPrune("(print (rontolisp:json-parse \"[1,2]\"))"));
		assertThat(names).contains("RONTOLISP::%JSON-PARSE", "RONTOLISP::%JSON-VALUE", "RONTOLISP::%JSON-ARRAY")
			// the stringify side is unreachable from parse alone (shared low-level
			// helpers like %json-concat stay, but the %json-out* family goes)
			.doesNotContain("RONTOLISP::%JSON-OUT", "RONTOLISP::%JSON-STRINGIFY");
	}

	// The printed body of the surviving definition whose name has the given member.
	private static String survivingPrintOf(List<LispVal> program, String member) {
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && member.equals(LispSymbol.memberName(name.name()))) {
				return form.print();
			}
		}
		return "";
	}

	private static List<LispVal> systemPruned(String source, Map<String, String> files) {
		return LibraryDefunPruner.prune(UserMacroExpander.expand(spliceSystem(source, files))).whole();
	}

	@Test
	void aCaseArmNoCallerConstantCanReachIsFoldedAndItsTreeWithIt() {
		// Stage A (ConstantCaseArmPruner): every call site passes 'fast, so the
		// (:slow slow) arm can never run -- it is deleted from make-thing and the slow
		// constructor tree leaves with it. The default (t ...) arm always stays.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used 'demo::fast))", demoSystem("""
				(defun make-thing (format)
				  (case format
				    ((:fast fast) (make-fast))
				    ((:slow slow) (make-slow))
				    (t (error "bad format"))))
				(defun make-fast () 1)
				(defun make-slow () 2)
				(defun used (format) (make-thing format))
				"""));
		assertThat(memberNames(program)).contains("MAKE-FAST").doesNotContain("MAKE-SLOW");
		assertThat(survivingPrintOf(program, "MAKE-THING")).contains(":FAST").contains("ERROR").doesNotContain(":SLOW");
		// The otherwise of a package using no cl is a key like any other, so KIND
		// answers nil too and its caller's arm of nil stays.
		assertThat(survivingPrintOf(systemPruned("(asdf:load-system :demo) (print (demo:used 'demo::fast))",
				Map.of("demo.asd", "(defsystem :demo :components ((:file \"demo\")))", "demo.lisp", """
						(defpackage :demo (:use) (:export :used))
						(in-package :demo)
						(cl:defun kind (format) (cl:case format (slow 1) (otherwise 2)))
						(cl:defun used (format) (cl:case (kind format) (2 :two) ((cl:nil) :none)))
						""")), "USED"))
			.contains(":NONE");
	}

	@Test
	void aLookupsPackageEveryCallerNamesAlikeIsThatLiteral() {
		// lack's locate-symbol: every call passes '#:ql, so the lookup is one in that
		// package. A second package, a name that may be called by its spelling -- a
		// first-class #'find-in, the keyword of a uiop:symbol-call, a symbol of any other
		// package interned over -- and a variable that is assigned leave the argument
		// alone.
		String lookup = "(defun find-in (name pkg) (find-symbol (string-upcase name) pkg))";
		String used = "(defun used () (find-in \"a\" '#:ql))";
		String program = "(asdf:load-system :demo) (print (demo:used))";
		assertThat(survivingPrintOf(systemPruned(program, demoSystem(lookup + used)), "FIND-IN"))
			.contains("(FIND-SYMBOL (STRING-UPCASE NAME) :QL)");
		for (String other : List.of("(print (demo::find-in \"b\" :cl))",
				"(print (mapcar #'demo::find-in '(\"b\") '(:cl)))",
				"(print (uiop:symbol-call :demo :find-in \"b\" :cl))",
				"(print (funcall (intern (symbol-name 'find-in) :demo) \"b\" :cl))")) {
			assertThat(survivingPrintOf(systemPruned(program + other, demoSystem(lookup + used)), "FIND-IN")).as(other)
				.contains(" PKG))");
		}
		assertThat(survivingPrintOf(systemPruned(program, demoSystem("""
				(defun find-in (name pkg) (setq pkg (or (find-package pkg) :cl)) (find-symbol (string-upcase name) pkg))
				""" + used)), "FIND-IN")).contains(" PKG))");
	}

	@Test
	void aCaseArmSurvivesWhenTheDispatchArgumentEscapes() {
		// #'make-thing outside funcall/apply head position: calls through the escaped
		// value are invisible, so every arm stays reachable.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used 'demo::fast))"
				+ " (print (mapcar #'demo::make-thing (list :fast)))", demoSystem("""
						(defun make-thing (format)
						  (case format
						    ((:fast fast) (make-fast))
						    ((:slow slow) (make-slow))
						    (t (error "bad format"))))
						(defun make-fast () 1)
						(defun make-slow () 2)
						(defun used (format) (make-thing format))
						"""));
		assertThat(memberNames(program)).contains("MAKE-FAST", "MAKE-SLOW");
		assertThat(survivingPrintOf(program, "MAKE-THING")).contains(":SLOW");
	}

	@Test
	void theCallerConstantFlowsThroughAGenericAndApplyIntoTheCaseFold() {
		// The chipz shape end to end: user constant -> the defgeneric's default method
		// -> %decomp -> make-thing, with the recursive (apply #'decomp output state ...)
		// contributing only a NON-KEY struct instance -- so the :slow arm folds, its
		// constructor dies, and the slow struct definition leaves with it.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct fast-state)
				(defstruct slow-state)
				(defgeneric decomp (output state input &key &allow-other-keys)
				  (:method (output format input &rest keys)
				    (%decomp output format input keys)))
				(defmethod decomp ((output null) (state fast-state) (input vector) &key)
				  :inflated)
				(defun %decomp (output format input keys)
				  (let ((state (make-thing format)))
				    (apply #'decomp output state input keys)))
				(defun make-thing (format)
				  (case format
				    ((:fast fast) (make-fast-state))
				    ((:slow slow) (make-slow-state))
				    (t (error "bad format"))))
				(defun used () (decomp nil 'fast (vector 1)))
				"""));
		assertThat(survivingHeads(program)).contains("DEFSTRUCT FAST-STATE").doesNotContain("DEFSTRUCT SLOW-STATE");
		assertThat(survivingPrintOf(program, "MAKE-THING")).doesNotContain(":SLOW");
	}

	@Test
	void aCaseArmNoStoredSlotValueCanReachIsFolded() {
		// Slot-carried constants: the only writer of THING's MODE slot is the BOA
		// constructor, called with 'fast everywhere -- so an ecase over the slot READ
		// can only see FAST, whatever instance flows in, and the slow arm folds.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct (thing (:constructor %make-thing (mode))) (mode 'fast))
				(defun run (thing)
				  (ecase (thing-mode thing)
				    (fast (do-fast))
				    (slow (do-slow))))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (run (%make-thing 'fast)))
				"""));
		assertThat(memberNames(program)).contains("DO-FAST").doesNotContain("DO-SLOW");
		// The error still names the key.
		assertThat(survivingPrintOf(program, "RUN"))
			.contains("(ECASE (THING-MODE THING) (FAST (DO-FAST)) (SLOW (%UNSPELLED-QUOTE :UNSELECTED)))");
	}

	@Test
	void aDefaultedSlotContributesItsInitformValue() {
		// (make-thing) leaves MODE defaulted, so the initform's 'slow is a stored value:
		// the slow arm stays, and the fast arm (which nothing stores) folds.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct thing (mode 'slow))
				(defun run (thing)
				  (ecase (thing-mode thing)
				    (fast (do-fast))
				    (slow (do-slow))))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (run (make-thing)))
				"""));
		assertThat(memberNames(program)).contains("DO-SLOW").doesNotContain("DO-FAST");
		// (:constructor) with no name is the default constructor too.
		program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct (thing (:constructor) (:constructor %make-thing (mode))) (mode 'slow))
				(defun run (thing)
				  (ecase (thing-mode thing)
				    (fast (do-fast))
				    (slow (do-slow))))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (run (make-thing :mode 'fast)))
				"""));
		assertThat(memberNames(program)).contains("DO-FAST");
	}

	@Test
	void aSetfOfTheSlotJoinsTheWrittenValue() {
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct (thing (:constructor %make-thing (mode))) (mode 'fast))
				(defun run (thing which)
				  (setf (thing-mode thing) which)
				  (ecase (thing-mode thing)
				    (fast (do-fast))
				    (slow (do-slow))))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (run (%make-thing 'fast) 'slow))
				"""));
		assertThat(memberNames(program)).contains("DO-FAST", "DO-SLOW");
	}

	@Test
	void aWriteThroughAChildConstructorReachesTheParentAccessorsRead() {
		// :include aliases storage: the child's BOA constructor writes the slot the
		// parent's accessor reads, so the join must be shared along the chain.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct (base (:conc-name b-)) (mode 'fast))
				(defstruct (child (:include base) (:constructor %make-child (mode))))
				(defun run (x)
				  (ecase (b-mode x)
				    (fast (do-fast))
				    (slow (do-slow))))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (run (%make-child 'slow)))
				"""));
		assertThat(memberNames(program)).contains("DO-SLOW").doesNotContain("DO-FAST");
	}

	@Test
	void aReadModifyWriteOnTheSlotPlaceKeepsEveryArm() {
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct (thing (:constructor %make-thing (mode))) (mode 'fast))
				(defun run (thing)
				  (push 1 (thing-mode thing))
				  (ecase (thing-mode thing)
				    (fast (do-fast))
				    (slow (do-slow))))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (run (%make-thing 'fast)))
				"""));
		assertThat(memberNames(program)).contains("DO-FAST", "DO-SLOW");
	}

	@Test
	void anEscapedAccessorNameKeepsEveryArm() {
		// 'thing-mode in quoted data: an eval-family forge could write through the
		// accessor, so the slot goes wide and both arms stay.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used)) (print '(demo::thing-mode))",
				demoSystem("""
						(defstruct (thing (:constructor %make-thing (mode))) (mode 'fast))
						(defun run (thing)
						  (ecase (thing-mode thing)
						    (fast (do-fast))
						    (slow (do-slow))))
						(defun do-fast () 1)
						(defun do-slow () 2)
						(defun used () (run (%make-thing 'fast)))
						"""));
		assertThat(memberNames(program)).contains("DO-FAST", "DO-SLOW");
	}

	@Test
	void aRuntimeReadStandsTheSlotTrackingDown() {
		// (read) can construct a #S literal with slot values this walk never saw.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used)) (print (read))",
				demoSystem("""
						(defstruct (thing (:constructor %make-thing (mode))) (mode 'fast))
						(defun run (thing)
						  (ecase (thing-mode thing)
						    (fast (do-fast))
						    (slow (do-slow))))
						(defun do-fast () 1)
						(defun do-slow () 2)
						(defun used () (run (%make-thing 'fast)))
						"""));
		assertThat(memberNames(program)).contains("DO-FAST", "DO-SLOW");
	}

	@Test
	void aTypecaseArmOnAnUninstantiatedStructIsDeletedAndItsBodyPrunedWithIt() {
		// Stage B: no instantiator of SLOW-STATE is live, so the (slow-state #'do-slow)
		// arm contributes no references -- do-slow and the struct leave, and the arm is
		// deleted from the surviving defun (its #'do-slow would no longer compile).
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct fast-state)
				(defstruct slow-state)
				(defun pick (state)
				  (typecase state
				    (fast-state #'do-fast)
				    (slow-state #'do-slow)))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (funcall (pick (make-fast-state))))
				"""));
		assertThat(memberNames(program)).contains("DO-FAST").doesNotContain("DO-SLOW");
		assertThat(survivingHeads(program)).doesNotContain("DEFSTRUCT SLOW-STATE");
		assertThat(survivingPrintOf(program, "PICK")).contains("FAST-STATE").doesNotContain("SLOW-STATE");
	}

	@Test
	void aReadModifyWritePlaceKeepsTheCaseSubjectUnknown() {
		// (setf (ldb ...) result) assigns RESULT even though the place is a cons --
		// cl-postgres's generated read-uint4 builds its network integer exactly this
		// way, and folding its callers' ecase arms broke AUTHENTICATE. Every symbol
		// inside a non-symbol place is poisoned, so both arms stay.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defun read-code ()
				  (let ((result 0))
				    (setf (ldb (byte 8 0) result) 3)
				    result))
				(defun dispatch (code)
				  (ecase code
				    (3 (do-three))
				    (10 (do-ten))))
				(defun do-three () 3)
				(defun do-ten () 10)
				(defun used () (dispatch (read-code)))
				"""));
		assertThat(memberNames(program)).contains("DO-THREE", "DO-TEN");
		assertThat(survivingPrintOf(program, "DISPATCH")).contains("DO-TEN");
	}

	@Test
	void aTypecaseArmOpensWhenAnInstantiatorOfItsHeadGoesLive() {
		// The gate is monotone: the moment a live form references a constructor, the
		// arm's references join the fixpoint and everything stays.
		List<LispVal> program = systemPruned("(asdf:load-system :demo) (print (demo:used))", demoSystem("""
				(defstruct fast-state)
				(defstruct slow-state)
				(defun pick (state)
				  (typecase state
				    (fast-state #'do-fast)
				    (slow-state #'do-slow)))
				(defun do-fast () 1)
				(defun do-slow () 2)
				(defun used () (list (funcall (pick (make-fast-state))) (make-slow-state)))
				"""));
		assertThat(memberNames(program)).contains("DO-FAST", "DO-SLOW");
		assertThat(survivingHeads(program)).contains("DEFSTRUCT SLOW-STATE");
		assertThat(survivingPrintOf(program, "PICK")).contains("SLOW-STATE");
	}

	// ------------------------------------------------------------------
	// Bundled-library defstructs: expanded into their generated defuns AHEAD of the
	// reachability pass (each prunes individually), with a %struct-definition marker
	// left in the stream for the compilers' registration side effects. A bundled
	// defstruct is recognized by its struct name's package (torch/linalg/vec -- the
	// libraries' reserved namespaces), which is also what lets these fixtures write
	// one directly.

	private static boolean isStructDefinitionMarker(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& "%STRUCT-DEFINITION".equals(op.name());
	}

	@Test
	void aBundledDefstructsGeneratedDefunsPruneIndividually() {
		// One accessor referenced: the other accessors, the constructor, the predicate
		// and the copier all go, and the bookkeeping marker survives for the compilers.
		List<LispVal> program = LibraryDefunPruner.prune(LispReader.readAllFromString("""
				(defstruct (torch::rec (:%intern-package "TORCH")) a b c d e f)
				(print (torch::rec-b (car (list 1))))
				""")).whole();
		assertThat(definedNames(program)).contains("TORCH::REC-B")
			.doesNotContain("TORCH::MAKE-REC", "TORCH::REC-P", "TORCH::COPY-REC", "TORCH::REC-A", "TORCH::REC-C",
					"TORCH::REC-D", "TORCH::REC-E", "TORCH::REC-F");
		assertThat(program.stream().filter(LibraryDefunPrunerTest::isStructDefinitionMarker)).hasSize(1);
	}

	@Test
	void theStructDefinitionMarkerAnchorsNothingItSpells() {
		// The marker carries the whole defstruct form -- custom option names included --
		// and is this pass's own bookkeeping: it must not count as a reference to what
		// it spells, or the expansion would anchor exactly the defuns it made prunable
		// (a custom predicate/copier name is spelled verbatim in the payload).
		List<LispVal> program = LibraryDefunPruner
			.prune(LispReader.readAllFromString(
					"""
							(defstruct (torch::rec (:%intern-package "TORCH") (:predicate torch::recp) (:copier torch::clone-rec)) a)
							(print (torch::rec-a (car (list 1))))
							"""))
			.whole();
		assertThat(definedNames(program)).contains("TORCH::REC-A")
			.doesNotContain("TORCH::RECP", "TORCH::CLONE-REC", "TORCH::MAKE-REC");
	}

	@Test
	void aBundledDefstructIncludeChainPrunesInheritedAccessorsIndividually() {
		// The child re-generates accessors over inherited slots; referencing one keeps
		// only it -- the parent's own accessor over the same slot goes.
		List<LispVal> program = LibraryDefunPruner.prune(LispReader.readAllFromString("""
				(defstruct (torch::base (:%intern-package "TORCH")) x y)
				(defstruct (torch::child (:%intern-package "TORCH") (:include torch::base)) z)
				(print (torch::child-x (car (list 1))))
				""")).whole();
		assertThat(definedNames(program)).contains("TORCH::CHILD-X")
			.doesNotContain("TORCH::BASE-X", "TORCH::BASE-Y", "TORCH::CHILD-Y", "TORCH::CHILD-Z", "TORCH::MAKE-BASE",
					"TORCH::MAKE-CHILD", "TORCH::BASE-P", "TORCH::CHILD-P");
		assertThat(program.stream().filter(LibraryDefunPrunerTest::isStructDefinitionMarker)).hasSize(2);
	}

	@Test
	void aTypedVectorStructsSetfWriterRidesItsAccessor() {
		// (setf (acc x) v) and #'(setf acc) spell only the accessor textually -- the
		// %setf- writer call is synthesized AFTER this pass -- so the generated writer
		// defun is keyed under the accessor too. The untouched slot's accessor and
		// writer still go.
		List<LispVal> program = LibraryDefunPruner.prune(LispReader.readAllFromString("""
				(defstruct (torch::regs (:%intern-package "TORCH") (:type (vector (unsigned-byte 32)))) a b)
				(let ((r (torch::make-regs :a 1 :b 2)))
				  (setf (torch::regs-a r) 3)
				  (print (torch::regs-a r)))
				""")).whole();
		assertThat(definedNames(program)).contains("TORCH::MAKE-REGS", "TORCH::REGS-A", "%setf-TORCH::REGS-A")
			.doesNotContain("TORCH::REGS-B", "%setf-TORCH::REGS-B", "TORCH::COPY-REGS");
	}

	@Test
	void aBundledDefstructsPrinterMethodLeavesWithItsConstructor() {
		// The (:print-object ...) method is the one generated form with no definition
		// name of its own. Keyed under the struct's CONSTRUCTORS rather than standing as
		// a root: the struct nothing builds takes its printer -- and the accessors only
		// the printer reads -- with it, while the one a program does build keeps both.
		List<LispVal> program = LibraryDefunPruner.prune(LispReader.readAllFromString("""
				(defstruct (torch::kept (:%intern-package "TORCH")
					     (:print-object (lambda (r s) (write-string (torch::kept-a r) s))))
				  a)
				(defstruct (torch::gone (:%intern-package "TORCH")
					     (:print-object (lambda (r s) (write-string (torch::gone-a r) s))))
				  a)
				(print (torch::make-kept :a 1))
				""")).whole();
		assertThat(definedNames(program)).contains("TORCH::MAKE-KEPT", "TORCH::KEPT-A")
			.doesNotContain("TORCH::MAKE-GONE", "TORCH::GONE-A");
		assertThat(survivingHeads(program)).contains("DEFMETHOD PRINT-OBJECT");
		assertThat(survivingPrintOf(program, "PRINT-OBJECT")).contains("TORCH::KEPT").doesNotContain("TORCH::GONE");
	}

	@Test
	void theFrontEndsRecordsPruneByNameThoughTheyLiveInRontolisp() {
		// scheme.lisp's promise record is recognized by its NAME, not its package: a
		// lowered Scheme program that never delays keeps only the predicate its printer
		// tests, and one that delays keeps the constructor too.
		List<String> printing = definedNames(LibraryDefunPruner
			.prune(SchemeLibrary.process(LispReader.readAllFromString("(rontolisp::%scheme-display (car (list 1)))")))
			.whole());
		assertThat(printing).contains("RONTOLISP::%SCHEME-PROMISE-P")
			.doesNotContain("RONTOLISP::%SCHEME-NEW-PROMISE", "RONTOLISP::%SCHEME-PROMISE-BOX",
					"RONTOLISP::%SCHEME-TEST-AND-SET-LOCK");
		List<String> delaying = definedNames(
				LibraryDefunPruner
					.prune(SchemeLibrary.process(LispReader
						.readAllFromString("(rontolisp::%scheme-force (rontolisp::%scheme-delay 0 (lambda () 1)))")))
					.whole());
		assertThat(delaying).contains("RONTOLISP::%SCHEME-NEW-PROMISE", "RONTOLISP::%SCHEME-PROMISE-BOX");
		// java.lisp's carrier and monitor: a program that enters no monitor carries none
		// of them, one that enters one keeps the slots the entry and the exit read -- on
		// wasm, where a monitor is what the threads hold of it, none of a record's.
		List<String> converting = definedNames(LibraryDefunPruner
			.prune(JavaLibrary.process(LispReader.readAllFromString("(print (rontolisp::%java-lisp-string \"a\"))"),
					Features.WASM))
			.whole());
		assertThat(converting).noneMatch(
				(name) -> name.startsWith("RONTOLISP::%JAVA-CARRIER-") || name.startsWith("RONTOLISP::%JAVA-MONITOR-"));
		String enters = "(rontolisp::%java-monitor-exit (rontolisp::%java-monitor-enter (list 1)))";
		assertThat(definedNames(
				LibraryDefunPruner.prune(JavaLibrary.process(LispReader.readAllFromString(enters), Features.WASM))
					.whole()))
			.contains("RONTOLISP::%JAVA-MONITOR-HOLDER", "RONTOLISP::%JAVA-CARRIER-NEW")
			.doesNotContain("RONTOLISP::%JAVA-MONITOR-NEW", "RONTOLISP::%JAVA-WAITS-ON",
					"RONTOLISP::%JAVA-CARRIER-INTERRUPTED");
		assertThat(definedNames(
				LibraryDefunPruner.prune(JavaLibrary.process(LispReader.readAllFromString(enters), Features.JVM))
					.whole()))
			.contains("RONTOLISP::%JAVA-MONITOR-NEW", "RONTOLISP::%JAVA-MONITOR-OWNER", "RONTOLISP::%JAVA-CARRIER-NEW")
			.doesNotContain("RONTOLISP::%JAVA-MONITOR-WAITING", "RONTOLISP::%JAVA-CARRIER-INTERRUPTED");
		// a wait of a program that enters none gives none up: a WASM module's waiting
		// threads are a list of their own, the hosts' are in the monitor
		String waits = "(rontolisp::%java-monitor-wait (list 1) 1)";
		assertThat(definedNames(
				LibraryDefunPruner.prune(JavaLibrary.process(LispReader.readAllFromString(waits), Features.WASM))
					.whole()))
			.contains("RONTOLISP::%JAVA-WAITS-ON", "RONTOLISP::%JAVA-CARRIER-INTERRUPTED")
			.noneMatch((name) -> name.startsWith("RONTOLISP::%JAVA-MONITOR-") && !name.endsWith("-WAIT"));
		assertThat(definedNames(
				LibraryDefunPruner.prune(JavaLibrary.process(LispReader.readAllFromString(waits), Features.JVM))
					.whole()))
			.contains("RONTOLISP::%JAVA-MONITOR-OWNED", "RONTOLISP::%JAVA-MONITOR-WAITERS");
	}

	@Test
	void theSchemeEvaluatorAndItsProcedureTableFollowOnlyAProgramThatEvals() {
		List<String> printing = definedNames(LibraryDefunPruner
			.prune(SchemeLibrary.process(LispReader.readAllFromString("(rontolisp::%scheme-display (car (list 1)))")))
			.whole());
		assertThat(printing).doesNotContain("RONTOLISP::%SCHEME-EVAL", "RONTOLISP::%SCHEME-BUILTIN",
				"RONTOLISP::%SCHEME-LIBRARY-P");
		// The table a compiled program carries holds the procedures the program SPELLS
		// -- as a symbol anywhere, quoted data included, or inside a string literal --
		// never the whole table, which reaches every helper there is.
		List<LispVal> evaluating = LibraryDefunPruner.prune(SchemeLibrary.process(LispReader.readAllFromString(
				"(rontolisp::%scheme-eval-in '(|s%+| 1 2) '|#[environment]|) (rontolisp::%scheme-string->symbol \"vector-ref\")")))
			.whole();
		assertThat(definedNames(evaluating)).contains("RONTOLISP::%SCHEME-EVAL", "RONTOLISP::%SCHEME-BUILTIN");
		String table = survivingPrintOf(evaluating, "%SCHEME-BUILTIN");
		assertThat(table).contains("((|s%+|) #'+)", "((|vector-ref|) ").doesNotContain("(|car|)", "(|display|)");
	}

	@Test
	void thePrintersBytevectorArmFollowsOnlyAProgramThatCanMakeABytevector() {
		// A program that cannot make a bytevector keeps its printer byte for byte: no
		// #u8( arm, no (unsigned-byte 8) test. One that can -- a constructor, a literal,
		// or read, whose reader knows #u8( -- gets both.
		String plain = survivingPrintOf(LibraryDefunPruner
			.prune(SchemeLibrary
				.process(LispReader.readAllFromString("(rontolisp::%scheme-display (list 1 (vector 2)))")))
			.whole(), "%SCHEME-PRINT-DATUM");
		assertThat(plain).contains("#(").doesNotContain("#u8(");
		for (String program : List.of("(rontolisp::%scheme-display (rontolisp::%scheme-bytevector (list 1)))",
				"(rontolisp::%scheme-display #8@(1 2))", "(rontolisp::%scheme-display (rontolisp::%scheme-read))",
				"(rontolisp::%scheme-display (rontolisp::%scheme-string->utf8 \"a\"))")) {
			String printer = survivingPrintOf(
					LibraryDefunPruner.prune(SchemeLibrary.process(LispReader.readAllFromString(program))).whole(),
					"%SCHEME-PRINT-DATUM");
			assertThat(printer).as(program).contains("#u8(");
		}
	}

	@Test
	void thePortSectionFollowsOnlyAProgramThatUsesAPortProcedure() {
		// (read) on standard input keeps the one stream-keyed pushback cell and no port
		// record at all -- not even the layout; a port procedure (a current port
		// included) switches the reader to the port's own state.
		List<LispVal> reader = LibraryDefunPruner
			.prune(SchemeLibrary
				.process(LispReader.readAllFromString("(rontolisp::%scheme-display (rontolisp::%scheme-read))")))
			.whole();
		assertThat(survivingPrintOf(reader, "%SCHEME-NEXT-CHAR")).contains("%SCHEME-PUSHBACK-CHARS")
			.doesNotContain("%SCHEME-READING-PORT");
		assertThat(reader.toString()).doesNotContain("%SCHEME-PORT");
		for (String program : List.of(
				"(rontolisp::%scheme-display (rontolisp::%scheme-read-from (rontolisp::%scheme-open-input-string \"1\")))",
				"(rontolisp::%scheme-display (rontolisp::%scheme-current-port 0)) (rontolisp::%scheme-read)")) {
			List<LispVal> pruned = LibraryDefunPruner
				.prune(SchemeLibrary.process(LispReader.readAllFromString(program)))
				.whole();
			assertThat(survivingPrintOf(pruned, "%SCHEME-NEXT-CHAR")).as(program)
				.contains("%SCHEME-READING-PORT")
				.doesNotContain("%SCHEME-PUSHBACK-CHARS");
			assertThat(survivingPrintOf(pruned, "%SCHEME-PRINT-DATUM")).as(program).contains("%SCHEME-PRINT-PORT");
		}
	}

	@Test
	void theFileSectionFollowsOnlyAProgramThatUsesAFileProcedure() {
		// A string or bytevector port program gets the port section with no file arm:
		// closing a port only marks it, and the binary procedures know no file stream.
		List<LispVal> ports = LibraryDefunPruner
			.prune(SchemeLibrary.process(LispReader.readAllFromString(
					"(rontolisp::%scheme-close-port \"close-port\" (rontolisp::%scheme-open-input-string \"1\") :any)"
							+ " (rontolisp::%scheme-read-u8 (rontolisp::%scheme-open-input-bytevector nil) t)")))
			.whole();
		assertThat(survivingPrintOf(ports, "%SCHEME-CLOSE-PORT")).isNotEmpty().doesNotContain("%SCHEME-RELEASE-PORT");
		assertThat(survivingPrintOf(ports, "%SCHEME-READ-U8")).isNotEmpty().doesNotContain("%SCHEME-FILE-READ-U8");
		assertThat(ports.toString()).doesNotContain("%SCHEME-FILE-ERROR-CONDITION");
		// A file opener turns on the file arms and the port section it builds on.
		List<LispVal> files = LibraryDefunPruner.prune(SchemeLibrary.process(LispReader
			.readAllFromString("(rontolisp::%scheme-read-u8 (rontolisp::%scheme-open-binary-input-file \"f\") t)"
					+ " (rontolisp::%scheme-close-port \"close-port\" (rontolisp::%scheme-open-input-string \"1\") :any)")))
			.whole();
		assertThat(survivingPrintOf(files, "%SCHEME-CLOSE-PORT")).contains("%SCHEME-RELEASE-PORT");
		assertThat(survivingPrintOf(files, "%SCHEME-READ-U8")).contains("%SCHEME-FILE-READ-U8");
		assertThat(files.toString()).contains("%SCHEME-FILE-ERROR-CONDITION");
	}

	@Test
	void aUserDefstructIsNeverExpandedOrPruned() {
		// A user (or third-party) defstruct stays on the compilers' expansion path,
		// which alone has the program's export oracle at the right time; here it rides
		// through verbatim as a root.
		List<LispVal> program = LibraryDefunPruner.prune(LispReader.readAllFromString("""
				(defstruct point x y)
				(defstruct torch::rec a)
				(print (point-x (make-point :x 1 :y 2)))
				""")).whole();
		assertThat(survivingHeads(program)).contains("DEFSTRUCT POINT");
		assertThat(program.stream().filter(LibraryDefunPrunerTest::isStructDefinitionMarker)).hasSize(1);
	}

	@Test
	void withoutPruningABundledDefstructStaysUntouched() {
		// The --dynamic/--no-prune escape hatches run stripSystemMarkers instead of
		// prune: no expansion, no marker -- the compilers expand the defstruct
		// themselves, exactly as before this pass existed.
		List<LispVal> program = LispReader
			.readAllFromString("(defstruct torch::rec a)\n(print (torch::rec-a (car (list 1))))");
		assertThat(LibraryDefunPruner.stripSystemMarkers(program)).isSameAs(program);
	}

	@Test
	void aPrunedThirdPartyDefstructKeepsItsSlotNamesResolvableToALaterImportFrom() {
		// quri's shape: a later file's defpackage :import-from names a DEFPACKAGE SLOT
		// name of the struct defined earlier in the system -- internal in CL because
		// defstruct interned it. When nothing references the struct, pruning drops the
		// defstruct form, and the compilers' own re-resolution (a fresh PackageResolver
		// over the pruned program) would re-create the struct's package SEALED and
		// refuse the import. The dropped defstruct therefore leaves a
		// %struct-definition marker: the compilers re-run the expansion's registration
		// side effects from it, and the replay's resolution mints the slot names
		// exactly as evaluating the defstruct would have.
		Map<String, String> files = Map.of("demo.asd",
				"(defsystem :demo :components ((:file \"demo\") (:file \"lib\")))", "demo.lisp", """
						(defpackage :demo (:use :cl) (:export :used))
						(in-package :demo)
						(defun used () 1)
						(defstruct point x)
						""", "lib.lisp", """
						(defpackage :demo.lib (:use :cl) (:import-from :demo :x))
						(in-package :demo.lib)
						(defun libfn () 1)
						""");
		List<LispVal> pruned = LibraryDefunPruner
			.prune(UserMacroExpander.expand(spliceSystem("(asdf:load-system :demo) (print (demo:used))", files)))
			.whole();
		assertThat(pruned.stream().filter(LibraryDefunPrunerTest::isStructDefinitionMarker)).hasSize(1);
		// The compiler's re-resolution over the pruned program must answer the import:
		// a sealed QURI.URI-like source with the slot name minted by the marker's
		// payload, not a "no symbol named X" package error.
		new PackageResolver().resolveProgram(pruned);
	}

}
