package am.ik.rontolisp.eval;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.cli.CompileFrontendAccess.Program;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LispPreludeLibraryTest {

	private static List<String> splicedNames(String source) {
		List<String> names = new ArrayList<>();
		for (LispVal form : splicedForms(source)) {
			String name = definitionName(form);
			if (name != null) {
				names.add(name);
			}
		}
		return names;
	}

	// The splice is prepended, so anything beyond the original tail is a prelude defun.
	private static List<LispVal> splicedForms(String source) {
		List<LispVal> program = LispReader.readAllFromString(source);
		List<LispVal> processed = LispPreludeLibrary.process(program);
		return processed.subList(0, processed.size() - program.size());
	}

	@Nullable private static String definitionName(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& (op.name().equals("DEFUN") || op.name().equals("RONTOLISP:ASYNC-DEFUN"))
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
			return name.name();
		}
		return null;
	}

	// %write-to-string-keyed binds the printer variables #'write-to-string's keyword
	// tail names, so splicing it routes the program's printing through the renderer:
	// it is selected only where the value can be handed more than one argument. A
	// designator in an exactly-one-argument position -- funcall with one argument,
	// mapcar and its siblings over one list, map over one sequence -- is not such a
	// spelling, nor is the call position, which lowers its own literal tail.
	@Test
	void theKeyedWriteToStringHelperIsSplicedOnlyWhereTheValueCanTakeAKeyword() {
		String helper = "%WRITE-TO-STRING-KEYED";
		for (String oneArgument : List.of("(print (mapcar #'write-to-string '(1 2)))",
				"(print (funcall #'write-to-string 1))", "(print (map 'list 'write-to-string '(1 2)))",
				"(print (mapc #'write-to-string '(1)))", "(print (write-to-string 10 :base 2))")) {
			assertThat(splicedNames(oneArgument)).as(oneArgument).doesNotContain(helper);
		}
		for (String escaping : List.of("(let ((f #'write-to-string)) (print (funcall f 1 :base 2)))",
				"(print (funcall #'write-to-string 10 :base 2))", "(print (apply 'write-to-string 1 '(:base 2)))",
				"(print (mapcar #'write-to-string '(1) '(2)))", "(print (list #'write-to-string))")) {
			assertThat(splicedNames(escaping)).as(escaping).contains(helper, "%PRINT-CASED");
		}
	}

	// Enumerating a package costs its universe, not the universe squared, on both
	// compiled backends (.kb/packages.md): their do-symbols / apropos-list walk the
	// prelude's %do-symbols-list and %package-symbols-where, which deduplicated with an
	// append per row, remove-duplicates over the whole universe and a member scan of
	// the answer -- 3.9 s for do-symbols and 18 s for apropos-list over 32,000 rows on
	// the JVM, against 0.1 s and 0.7 s by table, and one ci-spec do-all-symbols 8-25 s
	// on WASM. Both deduplicate through equal hash tables now.
	@Test
	void thePackageWalksDeduplicateThroughATableRatherThanAScan() {
		for (String walk : List.of(am.ik.rontolisp.LispNames.DO_SYMBOLS_LIST_INTERNAL,
				am.ik.rontolisp.LispNames.PACKAGE_SYMBOLS_WHERE_INTERNAL)) {
			String source = LispPreludeLibrary.formsFor(walk).stream().map(LispVal::print).reduce("", String::concat);
			assertThat(source).as(walk)
				.contains("(MAKE-HASH-TABLE ", "(GETHASH ")
				.doesNotContain("(REMOVE-DUPLICATES ", "(APPEND ", "(MEMBER ");
		}
		// So does a lookup in a run-time package: what a package it uses exports comes
		// from
		// a table decoded once, where a walk of cl's 979 names took 2 to 3 ms a lookup.
		for (String lookup : List.of(am.ik.rontolisp.LispNames.RUNTIME_EXTERNAL_FIND_INTERNAL,
				am.ik.rontolisp.LispNames.BAKED_IMPORT_REDIRECT_INTERNAL)) {
			String source = LispPreludeLibrary.formsFor(lookup).stream().map(LispVal::print).reduce("", String::concat);
			assertThat(source).as(lookup).contains("(GETHASH ").doesNotContain("%SPLIT-PACKED", "(DOLIST ");
		}
		// A walk of one package does not bring the walk of all of them, which reads every
		// row of the table.
		for (String one : List.of("(do-external-symbols (s :p) (print s))",
				"(print (loop :for s :being :the :symbols :of :p :collect s))")) {
			assertThat(splicedNames(one)).as(one)
				.contains(am.ik.rontolisp.LispNames.DO_SYMBOLS_LIST_INTERNAL)
				.doesNotContain(am.ik.rontolisp.LispNames.PACKAGE_SYMBOLS_WHERE_INTERNAL);
		}
		for (String all : List.of("(do-all-symbols (s) (print s))", "(print (apropos-list \"X\"))",
				"(print (find-all-symbols 'x))")) {
			assertThat(splicedNames(all)).as(all)
				.contains(am.ik.rontolisp.LispNames.DO_SYMBOLS_LIST_INTERNAL,
						am.ik.rontolisp.LispNames.PACKAGE_SYMBOLS_WHERE_INTERNAL);
		}
	}

	// %read-from-string-full is read-from-string's whole lambda list: a call passing
	// more than the string is rewritten onto it inside the expression compilers, and
	// #'read-from-string calls it where the value can be handed more than one argument.
	@Test
	void theRunTimeSetfFunctionNameHelpersAreSplicedOnlyWhereSuchANameCanReachAnOperator() {
		// A (setf name) list built at run time needs the symbol SETF: quoted data, a
		// string a symbol builder interns, or a data evaluator. Without one, or without
		// a computed function name to hand it to, nothing is spliced.
		List<String> helpers = List.of("%FUNCTION-NAME", "%FDEFINITION", "%FMAKUNBOUND");
		for (String none : List.of("(defun f (x) (fboundp x))", "(defun f (x) (list (fdefinition x) \"SETF\"))",
				"(defun f (x) (fboundp (intern x))) (print 'setf)",
				"(defun f (x) (fboundp x)) (print (fboundp '(setf g)))",
				"(defun f (x) (fmakunbound (find-symbol x))) (print '(setf g))")) {
			assertThat(splicedNames(none)).as(none).doesNotContainAnyElementsOf(helpers);
		}
		assertThat(splicedNames("(defun f (x) (fboundp (list 'setf x)))")).as("fboundp")
			.contains("%FUNCTION-NAME")
			.doesNotContain("%FDEFINITION", "%FMAKUNBOUND");
		assertThat(splicedNames("(defun f (x) (fdefinition `(setf ,x)))")).as("fdefinition")
			.contains("%FUNCTION-NAME", "%FDEFINITION");
		assertThat(splicedNames("(defun f (x) (fmakunbound (read-from-string x)))")).as("fmakunbound")
			.contains("%FUNCTION-NAME", "%FMAKUNBOUND");
		assertThat(splicedNames("(defun f (x) (setf (fdefinition (list (intern \"SETF\") x)) #'car))"))
			.as("(setf fdefinition)")
			.contains("%FUNCTION-NAME");
		assertThat(splicedNames("(print (mapcar #'fdefinition (list (list 'setf 'g))))")).as("#'fdefinition")
			.contains("%FUNCTION-NAME", "%FDEFINITION");
		// The (setf name) function of a standard accessor is a definition here: with the
		// place alone, none; where the program spells its name, that one.
		String place = "(defun g (x y) (setf (car x) y (cdr x) y))";
		assertThat(splicedNames(place)).as(place).isEmpty();
		for (String named : List.of("#'(setf car)", "(fdefinition '(setf car))", "(fboundp '(setf car))",
				"(eval '(funcall #'(setf car) 1 (list 2)))")) {
			assertThat(splicedNames(place + "(print " + named + ")")).as(named)
				.contains("%setf-CAR")
				.doesNotContain("%setf-CDR", "%FUNCTION-NAME");
		}
		assertThat(splicedNames("(print (list #'(setf fdefinition) '(setf g)))")).as("#'(setf fdefinition)")
			.contains("%setf-FDEFINITION", "%FUNCTION-NAME");
		assertThat(splicedNames("(print #'(setf macro-function))")).as("#'(setf macro-function)")
			.contains("%setf-MACRO-FUNCTION", "%SET-MACRO-FUNCTION");
	}

	// A coerce to a type known only at run time calls character inside the expression
	// compilers, after this pass, and a program can meet that type without spelling it.
	@Test
	void theCharacterConversionIsSplicedOnlyWhereAComputedCoerceCanMeetTheType() {
		String computed = "(defun f (x type) (coerce x type))";
		for (String meeting : List.of("(print (f \"a\" 'character))", "(print (f \"a\" (read)))",
				"(print (f \"a\" (array-element-type \"b\")))")) {
			assertThat(splicedNames(computed + meeting)).as(meeting).contains("CHARACTER");
		}
		for (String other : List.of(computed + "(print (f \"a\" 'list))", "(print (coerce (read) 'list))")) {
			assertThat(splicedNames(other)).as(other).doesNotContain("CHARACTER");
		}
	}

	@Test
	void theFullReadFromStringIsSplicedOnlyWhereACallCanPassMoreThanTheString() {
		String helper = "%READ-FROM-STRING-FULL";
		for (String oneArgument : List.of("(print (read-from-string \"a\"))",
				"(print (mapcar #'read-from-string '(\"a\")))", "(print (funcall #'read-from-string \"a\"))")) {
			assertThat(splicedNames(oneArgument)).as(oneArgument).doesNotContain(helper);
		}
		for (String more : List.of("(print (read-from-string \"a\" nil))",
				"(print (read-from-string \"a b\" t nil :start 1))",
				"(let ((f #'read-from-string)) (print (funcall f \"a\" nil :e)))",
				"(print (apply #'read-from-string \"a\" '(nil :e)))")) {
			assertThat(splicedNames(more)).as(more).contains(helper, "%RD-DATUM", "%RD-WHITESPACE-P");
		}
	}

	// A file operator merges its path with *default-pathname-defaults* in a program that
	// can give the variable a value (.kb/pathnames.md). Every other keeps the operators
	// it
	// had, and the calls the other languages' libraries make of them lose the binding
	// they stand in.
	@Test
	void thePathMergeIsSplicedOnlyWhereTheProgramCanGiveTheDefaultPathnameAValue() {
		String files = "(print (with-open-file (s \"a\") (list (probe-file s) (delete-file \"b\") (load \"c\"))))";
		for (Program plain : List.of(commonLisp(files),
				commonLisp(files + "(print (merge-pathnames \"a\" *default-pathname-defaults*))"),
				commonLisp(files + "(print (eval (read)))"),
				commonLisp("(let ((*default-pathname-defaults* #P\"\")) " + files + ")"),
				CompileFrontendAccess.clojure("(spit \"a\" 1) (print (slurp \"a\"))", false, false),
				CompileFrontendAccess.scheme("(load (call-with-input-file \"a\" read-line))", false, false))) {
			assertThat(plain.forms().stream().map(LispVal::print)).filteredOn(
					form -> form.contains("%DEFAULTED-PATH") || form.contains("(*DEFAULT-PATHNAME-DEFAULTS* #P\"\")"))
				.isEmpty();
		}
		for (String given : List.of("(let ((*default-pathname-defaults* #P\"/d/\")) %s)",
				"(setq *default-pathname-defaults* (pathname (read-line))) %s",
				"(defun f (*default-pathname-defaults*) %s)",
				"(progv (list '*default-pathname-defaults*) (list #P\"/d/\") %s)",
				"(uiop:with-pathname-defaults (#P\"/d/\") %s)",
				"(uiop:call-with-enough-pathname #P\"/d/a\" #P\"/d/\" (lambda (p) (print p) %s))")) {
			assertThat(splicedNames(given.formatted(files))).as(given).contains("%DEFAULTED-PATH");
		}
	}

	private static Program commonLisp(String source) {
		return new Program(CompileFrontendAccess.corpus(source, Features.JVM, false, false), Features.JVM);
	}

	// The readtable reader (.kb/readtables.md, "The run-time reader") is a program's
	// only where it can change a readtable AND read: such a program's reads test the
	// readtable first, and every other program keeps the reads it had -- spliced as
	// before, byte for byte.
	@Test
	void theReadtableReaderIsSplicedOnlyWhereAProgramCanChangeAReadtableAndRead() {
		String mutator = "(set-macro-character #\\! (lambda (s c) (declare (ignore s c)) 1))";
		for (String plain : List.of("(print (read-from-string \"a\"))", "(print (read))",
				"(print (read-from-string \"a\" nil))", "(print (read-delimited-list #\\] *standard-input*))",
				"(print (list (copy-readtable) (get-macro-character #\\()))",
				"(print (list (readtable-case *readtable*) (read-from-string \"a\")))", mutator)) {
			assertThat(splicedNames(plain)).as(plain)
				.doesNotContain("%RT-PLAIN-P", "%RTR-READ", "%RTR-READ-FROM-STRING", "%RTR-OBJECT");
		}
		assertThat(splicedNames(mutator + "(print (read-from-string \"a\"))")).as("the one-argument call")
			.contains("%RT-PLAIN-P", "%RTR-READ-FROM-STRING", "%RTR-END-OF", "%RTR-READ", "%RTR-OBJECT", "%RTR-TOKEN");
		for (String reading : List.of("(print (read))", "(print (read-preserving-whitespace))",
				"(print (read-delimited-list #\\] *standard-input*))", "(print (read-from-string \"a\" nil))")) {
			for (String changing : List.of(mutator, "(make-dispatch-macro-character #\\$)",
					"(set-dispatch-macro-character #\\# #\\? #'list)", "(set-syntax-from-char #\\[ #\\()",
					"(setf (readtable-case *readtable*) :invert)")) {
				assertThat(splicedNames(changing + reading)).as(changing + reading)
					.contains("%RT-PLAIN-P", "%RTR-READ", "%RTR-OBJECT", "%RTR-TOKEN");
			}
		}
		// a template is expanded for a program that spells the start of one in a string,
		// or that evaluates what it reads
		for (String none : List.of("(print (read))", "(print (read-from-string \"a `quoted' word\"))",
				"(print (list \"`(a)\" (eval '(+ 1 2))))", "(print (eval (read-from-string \"(+ 1 2)\")))",
				"(defun uiop/utility:ensure-function (f) (eval (list 'function (read-from-string f))))",
				mutator + "(print (read))")) {
			assertThat(splicedNames(none)).as(none).doesNotContain("%RD-TEMPLATE", "%RTR-BACKQUOTE");
		}
		for (String template : List.of("(print (read-from-string \"`(a ,b)\"))", "(print (list \"`\" (read)))",
				"(print (eval (read)))", "(print (eval (read-from-string (read-line))))",
				"(print (load (read-line)))")) {
			assertThat(splicedNames(template)).as(template).contains("%RD-TEMPLATE").doesNotContain("%RTR-BACKQUOTE");
			assertThat(splicedNames(mutator + template)).as(mutator + template)
				.contains("%RD-TEMPLATE", "%RTR-BACKQUOTE");
		}
		// an array or a pathname is built of any object for a program that spells one in
		// a
		// string literal, and for no other: every reading program would pay for it
		for (String none : List.of("(print (read))", "(print (eval (read)))", "(print \"#1Anil\")",
				"(print (read-from-string \"(#1A(1) #2A((1) (2)) #P\\\"a\\\")\"))",
				"(print (list (read) \"#1a2b3c\" \"#12a \" \"#P\" \"#1A\"))")) {
			assertThat(splicedNames(none)).as(none).doesNotContain("%RD-BUILD");
		}
		for (String built : List.of("(print (read-from-string \"#1A\\\"a\\\"\"))",
				"(print (list \"#2A(#(1))\" (read)))", "(print (read-from-string \"#1Anil\"))",
				"(print (read-from-string \"#P#.(f)\"))")) {
			assertThat(splicedNames(built)).as(built).contains("%RD-BUILD", "%READ-GUARDED");
		}
		// the read a plain program has is the standard scan alone
		assertThat(printed(LispPreludeLibrary.process(LispReader.readAllFromString("(print (read))"))))
			.doesNotContain("%RT-PLAIN-P");
		assertThat(printed(LispPreludeLibrary.process(LispReader.readAllFromString(mutator + "(print (read))"))))
			.contains("%RT-PLAIN-P");
	}

	private static String printed(List<LispVal> forms) {
		return forms.stream().map(LispVal::print).collect(java.util.stream.Collectors.joining("\n"));
	}

	// The two %make-array-et* helpers turn a RUNTIME :element-type designator back into
	// literal spellings, one arm per specialized code, because every backend but the
	// interpreter decides an array's representation from the literal designator at the
	// call site. The set of arms is a fact about ArrayElementTypes, and this test asks
	// the ENUM rather than listing the widths: a hand-written list of seven would be a
	// fifth transcription with a green tick on it. Four such transcriptions existed --
	// these two helpers, the inline lowering and the program-scan mask -- all documented
	// as covering seven codes and all spelling six, so bfloat16 through a runtime
	// designator degraded to a boxed general array everywhere but the interpreter.
	@Test
	void bothMakeArrayElementTypeHelpersCoverEverySpecializedCode() {
		// Each helper is selected by the call SHAPE: the -fp twin only by a site that
		// also spells :fill-pointer / :adjustable.
		Map<String, String> probes = Map.of("%MAKE-ARRAY-ET", "(defun f (n et) (make-array n :element-type et))",
				"%MAKE-ARRAY-ET-FP", "(defun f (n et) (make-array n :element-type et :fill-pointer 0 :adjustable t))");
		for (String helper : probes.keySet()) {
			List<LispVal> spliced = LispPreludeLibrary.process(LispReader.readAllFromString(probes.get(helper)));
			LispVal defun = spliced.stream().filter(v -> helper.equals(definitionName(v))).findFirst().orElse(null);
			assertThat(defun).as("%s must be spliced for a runtime :element-type site", helper).isNotNull();
			List<String> designators = new ArrayList<>();
			collectElementTypeDesignators(defun, designators);
			for (int code : ArrayElementTypes.specializedCodes()) {
				assertThat(designators)
					.as("%s must carry an arm allocating %s -- the arms are generated from "
							+ "ArrayElementTypes.specializedCodes(), so a missing one means the "
							+ "generator stopped agreeing with the code space", helper,
							ArrayElementTypes.valueOf(code).print())
					.contains(ArrayElementTypes.valueOf(code).print());
			}
		}
	}

	// Every (quote <designator>) that follows an :element-type keyword in the form,
	// printed. The helper's arms are the only place one appears in it.
	private static void collectElementTypeDesignators(LispVal form, List<String> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		List<LispVal> parts = cons.toList();
		for (int i = 0; i + 1 < parts.size(); i++) {
			if (parts.get(i) instanceof LispSymbol kw && ":ELEMENT-TYPE".equals(kw.name())
					&& parts.get(i + 1) instanceof LispCons quoted && quoted.car() instanceof LispSymbol q
					&& "QUOTE".equals(q.name()) && quoted.cdr() instanceof LispCons rest) {
				out.add(rest.car().print());
			}
		}
		for (LispVal part : parts) {
			collectElementTypeDesignators(part, out);
		}
	}

	@Test
	void splicesTheReferencedPreludeDefun() {
		assertThat(splicedNames("(print (rl:plist-alist '(:a 1)))")).contains("RONTOLISP:PLIST-ALIST");
	}

	// plist-hash-table and alist-hash-table hand their tail to #'make-hash-table, a test
	// computed at run time, for which a program carries the run time of every test. A
	// call
	// that writes its test goes to a function of that test, unless the program needs the
	// helper anyway: the function would only join it, and no program grows.
	@Test
	void aTableWhoseTestItsCallWritesBringsNoOther() {
		Map<String, List<String>> literal = Map.of("(print (rl:plist-hash-table x))", List.of("PLIST-HASH-TABLE-EQL"),
				"(print (rl:plist-hash-table x :test 'equal)) (f (rl:plist-hash-table y :size 4 :test #'equal))",
				List.of("PLIST-HASH-TABLE-EQUAL"),
				"(print (rl:plist-hash-table (list :a (rl:alist-hash-table x :test 'cl:eq) :b (rl:plist-hash-table y))))",
				List.of("PLIST-HASH-TABLE-EQL", "ALIST-HASH-TABLE-EQ"),
				"(print (intern (read-line) :rl)) (print (rl:alist-hash-table x :test 'equalp)) (print \"plist\")",
				List.of("ALIST-HASH-TABLE-EQUALP"));
		literal.forEach((program, tables) -> assertThat(splicedNames(program)).as(program)
			.contains(tables.stream().map(table -> "RONTOLISP::%" + table).toArray(String[]::new))
			.noneMatch(name -> name.contains("LIST-HASH-TABLE") && !tables.contains(name.replace("RONTOLISP::%", "")))
			.doesNotContain("%MAKE-HASH-TABLE-BY-TEST"));
		for (String beside : List.of("(defun f (test) (rl:plist-hash-table y :test test))",
				"(print (mapcar #'rl:alist-hash-table y))", "(print (apply 'rl:plist-hash-table y '(:test eq)))",
				"(print (rl:plist-hash-table y :weakness :key))", "(print (rl:plist-hash-table y :test))",
				"(defun f (test) (make-hash-table :test test))", "(print (eval '(rl:plist-hash-table y)))",
				"(print (funcall (find-symbol \"PLIST-HASH-TABLE\" :rl) y))",
				"(print (eval (read-from-string \"(rl:alist-hash-table y)\")))")) {
			assertThat(splicedNames("(print (rl:plist-hash-table x :test 'equal)) " + beside)).as(beside)
				.contains("RONTOLISP:PLIST-HASH-TABLE", "%MAKE-HASH-TABLE-BY-TEST")
				.noneMatch(name -> name.startsWith("RONTOLISP::%PLIST-HASH-TABLE"));
		}
	}

	// A program's own function over #'make-hash-table of the prelude's shape is sent
	// the same way: each call goes to a function that writes its test, so the program
	// holds the tables its calls ask for, not every test's run time.
	@Test
	void anOwnFunctionOverMakeHashTableHoldsOnlyTheTestsItsCallsWrite() {
		String fn = """
				(defun my-plist-table (plist &rest initargs)
				  (let ((table (apply #'make-hash-table initargs)))
				    (dolist (k plist table) (setf (gethash k table) t))))
				""";
		String same = printAll(processed(fn + """
				(print (my-plist-table (list "a") :test 'equal))
				(print (my-plist-table (list "b") :size 4 :test 'equal))
				"""));
		assertThat(same).doesNotContain("%MAKE-HASH-TABLE-BY-TEST")
			.doesNotContain("&REST")
			.doesNotContain("APPLY #'MAKE-HASH-TABLE")
			.contains("(DEFUN MY-PLIST-TABLE (PLIST)")
			.contains("(MAKE-HASH-TABLE :TEST 'CL:EQUAL)")
			.contains("(MY-PLIST-TABLE (LIST \"a\"))")
			.contains("(MY-PLIST-TABLE (LIST \"b\"))");
		String two = printAll(processed(fn + """
				(print (my-plist-table (list "a") :test 'equal))
				(print (my-plist-table (list "b") :test 'eq))
				"""));
		assertThat(two).doesNotContain("%MAKE-HASH-TABLE-BY-TEST")
			.doesNotContain("&REST")
			.doesNotContain("APPLY #'MAKE-HASH-TABLE")
			.contains("(DEFUN %MY-PLIST-TABLE-EQUAL (PLIST)")
			.contains("(DEFUN %MY-PLIST-TABLE-EQ (PLIST)")
			.contains("(MAKE-HASH-TABLE :TEST 'CL:EQUAL)")
			.contains("(MAKE-HASH-TABLE :TEST 'CL:EQ)")
			.contains("(%MY-PLIST-TABLE-EQUAL (LIST \"a\"))")
			.contains("(%MY-PLIST-TABLE-EQ (LIST \"b\"))");
		// All or none: a computed tail, the function as a value, a name made of a
		// string, another definition of it, or a computed :test elsewhere keeps the
		// computed table and the helper.
		for (String beside : List.of("(defun pass (f) (my-plist-table x :test f))",
				"(print (mapcar #'my-plist-table xs))",
				"(print (funcall (find-symbol \"MY-PLIST-TABLE\") x :test 'equal))", "(defun my-plist-table (x) x)",
				"(defun mk (tst) (make-hash-table :test tst))")) {
			String kept = printAll(processed(fn + " (print (my-plist-table x :test 'equal)) " + beside));
			assertThat(kept).as(beside)
				.contains("%MAKE-HASH-TABLE-BY-TEST")
				.contains("&REST INITARGS")
				.contains("APPLY #'MAKE-HASH-TABLE");
		}
		// Beside a prelude call of the same shape both go together.
		String both = printAll(processed(fn + """
				(print (rl:plist-hash-table (list :a 1) :test 'eq))
				(print (my-plist-table (list "a") :test 'equal))
				"""));
		assertThat(both).doesNotContain("%MAKE-HASH-TABLE-BY-TEST")
			.contains("RONTOLISP::%PLIST-HASH-TABLE-EQ")
			.contains("(MAKE-HASH-TABLE :TEST 'CL:EQUAL)");
	}

	private static List<LispVal> processed(String source) {
		return LispPreludeLibrary.process(LispReader.readAllFromString(source));
	}

	private static String printAll(List<LispVal> forms) {
		return forms.stream().map(LispVal::print).reduce("", (a, b) -> a + "\n" + b);
	}

	@Test
	void aProgramDefiningThePreludeNameItselfGetsNoSplice() {
		assertThat(splicedNames("""
				(defun rontolisp:alist-hash-table (alist) alist)
				(print (rl:alist-hash-table '(("a" . 1))))
				""")).isEmpty();
	}

	@Test
	void aSameMemberDefunInAnotherPackageDoesNotSuppressTheSplice() {
		// alexandria (loaded by cl-postgres, and pulled in by many quicklisp systems)
		// defines its OWN alist-hash-table. That is ALEXANDRIA:ALIST-HASH-TABLE and says
		// nothing about RONTOLISP:ALIST-HASH-TABLE, which the user program calls.
		assertThat(splicedNames("""
				(defpackage :alexandria (:use :cl) (:export #:alist-hash-table))
				(in-package :alexandria)
				(defun alist-hash-table (alist) alist)
				(in-package :cl-user)
				(print (rl:alist-hash-table '(("a" . 1))))
				""")).contains("RONTOLISP::%ALIST-HASH-TABLE-EQL");
	}

	@Test
	void aSameMemberDefunInAnotherPackageDoesNotSuppressABareClPreludeEntry() {
		// Same for the bare-CL entries: a library's own shadowing EQUALP under
		// (in-package :demo) is DEMO:EQUALP, not the CL:EQUALP the user program calls.
		assertThat(splicedNames("""
				(defpackage :demo (:use :cl) (:shadow #:equalp) (:export #:equalp))
				(in-package :demo)
				(defun equalp (a b) (eq a b))
				(in-package :cl-user)
				(print (equalp "a" "A"))
				""")).contains("EQUALP");
	}

	@Test
	void aBareReferenceInAnotherPackageDoesNotPullInThePreludeDefun() {
		// The mirror image: ALEXANDRIA:ALIST-HASH-TABLE being CALLED is not a reference
		// to the rontolisp one, so nothing is spliced for it.
		assertThat(splicedNames("""
				(defpackage :alexandria (:use :cl) (:export #:alist-hash-table))
				(in-package :alexandria)
				(defun alist-hash-table (alist) alist)
				(defun use-it (alist) (alist-hash-table alist))
				""")).isEmpty();
	}

	@Test
	void bareClNamesStillSelectTheirPreludeEntry() {
		assertThat(splicedNames("(print (equalp \"a\" \"A\"))")).contains("EQUALP");
		assertThat(splicedNames("(print (cl:equalp \"a\" \"A\"))")).contains("EQUALP");
		// A prelude defun pulled in only by ANOTHER prelude defun rides along.
		assertThat(splicedNames("(print (string< \"a\" \"b\"))")).contains("STRING<", "%STRING-COMPARE");
		// The atom arm of pprint-logical-block calls write from inside the expression
		// compilers, so the surface form is the only reference this pass can see.
		assertThat(splicedNames("(defun f (o s) (pprint-logical-block (s o) (princ 1 s)))")).contains("WRITE",
				"%PRINT-CASED");
		// An object spelled as a list has no atom arm, and carries no renderer.
		for (String list : List.of("nil", "'nil", "'(1 2)")) {
			assertThat(splicedNames("(defun f (s) (pprint-logical-block (s " + list + ") (princ 1 s)))")).as(list)
				.doesNotContain("WRITE", "%PRINT-CASED");
		}
		// A parameter, a variable or a slot of the name is no call: java.lisp has a
		// parameter named trace, and with it every Java program. Nor does a quoted
		// specifier leave proclaim anything to check.
		assertThat(splicedNames("""
				(defstruct place room trace)
				(defun f (trace room) (let ((untrace room)) (funcall trace untrace)))
				(proclaim '(optimize (speed 3)))
				""")).doesNotContain("%TRACE-ON", "%TRACE-OFF-ALL", "ROOM", "%PROCLAIM-CHECK");
		assertThat(splicedNames("(defun f ()) (print (trace f))")).contains("%TRACE-ON", "%TRACE-DEFINED")
			.doesNotContain("%TRACE-OFF", "%TRACE-LIST", "%TRACE-REFUSE");
		assertThat(splicedNames("(untrace)")).contains("%TRACE-OFF-ALL").doesNotContain("%TRACE-ON", "%TRACE-OFF");
		assertThat(splicedNames("(print (room))")).contains("ROOM");
		assertThat(splicedNames("(print (mapcar 'room '(nil)))")).contains("ROOM");
		for (String checked : List.of("(proclaim '(optimize . 3))", "(defun f (x) (proclaim x))",
				"(mapc #'proclaim '((optimize)))")) {
			assertThat(splicedNames(checked)).as(checked).contains("%PROCLAIM-CHECK");
		}
	}

	@Test
	void aProgramDefiningABareClPreludeNameItselfGetsNoSplice() {
		assertThat(splicedNames("""
				(defun equalp (a b) (eq a b))
				(print (equalp "a" "A"))
				""")).doesNotContain("EQUALP");
	}

	@Test
	void theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt() {
		// What a fresh interpreter binds to a Java function of its own among the names
		// the entries define: the ones whose spliced definition a --dump-ir prints behind
		// #-rontolisp-interpreter. Among them the macro reflection, which answers there
		// from the macros the interpreter holds -- the dump defines the program's for
		// it. An entry that gains or loses a native shows here.
		Environment global = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()))
			.globalEnvironment();
		java.util.Set<String> natives = new java.util.TreeSet<>();
		for (String key : LispPreludeLibrary.names()) {
			String defined = LispPreludeLibrary.definedName(key);
			if (global.lookupFunctionOrNull(defined) instanceof am.ik.rontolisp.LispFunction) {
				natives.add(defined);
			}
		}
		assertThat(natives).isEqualTo(new java.util.TreeSet<>(LispPreludeLibrary.INTERPRETER_NATIVE))
			.contains("MACRO-FUNCTION", "COMPILER-MACRO-FUNCTION", "%SET-COMPILER-MACRO-FUNCTION", "MACROEXPAND",
					"MACROEXPAND-1", "RONTOLISP::%MACROEXPAND-ALL")
			.hasSize(29);
		// Two more it binds to nothing and defines the first time a program read back
		// names them, as the operations a compile wrote them for: guarded all the same,
		// and no built-in to anything a compile reads.
		assertThat(natives).doesNotContain("%SET-MACRO-FUNCTION", "%OPERATOR-FUNCTION");
		assertThat(LispPreludeLibrary.isInterpretersOwn("%SET-MACRO-FUNCTION")).isTrue();
		assertThat(LispPreludeLibrary.isInterpretersOwn("%OPERATOR-FUNCTION")).isTrue();
		// The first top-level definition of a spliced name is the splice's, its marker
		// with it; a later one, and a name nothing spliced, are the program's.
		List<LispVal> program = LispReader.readAllFromString("""
				(%prelude-defun 'class-name)
				(defun class-name (c) c)
				(defun make-package (n) n)
				(defun package-name (p) p)
				(defun equalp (a b) (eq a b))
				(defun make-package (n) (list n))
				(defun class-name (c) (list c))
				(defun %operator-function (s) s)
				""");
		java.util.function.Predicate<LispVal> compiledBackendsOwn = LispPreludeLibrary
			.compiledBackendsOwn(java.util.Set.of("MAKE-PACKAGE", "PACKAGE-NAME", "%OPERATOR-FUNCTION"));
		assertThat(program.stream().map(compiledBackendsOwn::test)).containsExactly(true, true, true, false, false,
				false, false, true);
	}

	@Test
	void thePreludeOctetsToStringAgreesWithTheInterpretersNativeMirror() {
		// %octets-to-string is the lenient UTF-8 decoder read-all decodes an octet-chunk
		// body with: Lisp in the prelude for the compile paths, Java in Environment for
		// the interpreter (which finds the native first and never loads the Lisp one).
		// Evaluating the prelude defun HERE overrides the native in this evaluator, so
		// the two renderings of the same rule can be pinned against each other -- on
		// valid input, and on every malformed shape the rule names: a stray
		// continuation byte, an unpaired lead byte, a truncated sequence, an #xF8+ byte.
		//
		// The defun's first move is the NATIVE %octets-to-string-packed, which answers
		// every packed octet vector itself, so the loop is reached only by a GENERAL
		// array: each case is decoded both ways -- the general array through the Lisp
		// loop, the packed vector through the native -- and both must be the Java
		// mirror's answer. The cases walk both sides of every strict boundary (the
		// overlong forms, a surrogate, U+10FFFF and the code point after it), because
		// the native takes valid UTF-8 by a validate-then-copy and the rest by a
		// transcode, and the two must meet exactly where the validator draws the line.
		LispEvaluator evaluator = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		for (LispVal form : LispPreludeLibrary.formsFor(am.ik.rontolisp.LispNames.OCTETS_TO_STRING_INTERNAL)) {
			evaluator.eval(form);
		}
		int[][] cases = { { 0x41, 0x42 }, { 0xE3, 0x81, 0x93, 0xE3, 0x82, 0x93 }, { 0xF0, 0x9F, 0x98, 0x80, 0x41 },
				{ 0xFF, 0xFE, 0x41 }, { 0x80, 0xBF }, { 0xE3, 0x81 }, { 0xC3 }, { 0xF8, 0x41 },
				{ 0x41, 0xE3, 0x81, 0x82, 0xFF, 0x42, 0xC3, 0xBF }, {},
				// the strict boundaries, accepted side then refused side
				{ 0xC2, 0x80 }, { 0xC1, 0xBF }, { 0xC0, 0x80 }, { 0xDF, 0xBF }, { 0xE0, 0xA0, 0x80 },
				{ 0xE0, 0x80, 0x80 }, { 0xED, 0x9F, 0xBF }, { 0xED, 0xA0, 0x80 }, { 0xEF, 0xBF, 0xBF },
				{ 0xE3, 0x81, 0xC0 }, { 0xF0, 0x90, 0x80, 0x80 }, { 0xF0, 0x80, 0x80, 0x80 },
				{ 0xF4, 0x8F, 0xBF, 0xBF }, { 0xF4, 0x90, 0x80, 0x80 }, { 0xF5, 0x80, 0x80, 0x80 } };
		for (int[] c : cases) {
			long[] data = new long[c.length];
			StringBuilder contents = new StringBuilder();
			for (int i = 0; i < c.length; i++) {
				data[i] = c[i];
				contents.append(c[i]).append(' ');
			}
			int[] expected = Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, data));
			for (String elementType : List.of("", " :element-type '(unsigned-byte 8)")) {
				String literal = "(rontolisp::%octets-to-string (make-array " + c.length + elementType
						+ " :initial-contents '(" + contents + ")))";
				LispVal actual = evaluator.eval(LispReader.readFromString(literal));
				assertThat(actual).as(literal).isInstanceOf(am.ik.rontolisp.LispString.class);
				assertThat(codePoints((am.ik.rontolisp.LispString) actual)).as(literal).containsExactly(expected);
			}
		}
		// And the native itself decodes valid UTF-8 as the platform does.
		assertThat(Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8,
				new long[] { 0xE3, 0x81, 0x93, 0xE3, 0x82, 0x93, 0xF0, 0x9F, 0x98, 0x80 })))
			.containsExactly("こん\uD83D\uDE00".codePoints().toArray());
	}

	@Test
	void theDecodeOfValidUtf8IsThePlatformsStrictDecode() {
		// The interpreter decodes in ONE lenient pass: on well-formed input every arm
		// answers what a strict decoder answers, which is what lets it skip the platform
		// decode it used to try first. Pinned on both sides of every strict boundary --
		// the valid ones must be the platform's code points exactly, and each refused one
		// must still decode (never signal) to its lenient answer.
		List<long[]> valid = List.of(new long[] { 0xE3, 0x81, 0x93, 0xF0, 0x9F, 0x98, 0x80, 0x41 }, new long[0],
				new long[] { 0xC2, 0x80 }, new long[] { 0xDF, 0xBF }, new long[] { 0xE0, 0xA0, 0x80 },
				new long[] { 0xED, 0x9F, 0xBF }, new long[] { 0xEF, 0xBF, 0xBF }, new long[] { 0xF0, 0x90, 0x80, 0x80 },
				new long[] { 0xF4, 0x8F, 0xBF, 0xBF });
		for (long[] octets : valid) {
			byte[] bytes = new byte[octets.length];
			for (int i = 0; i < bytes.length; i++) {
				bytes[i] = (byte) octets[i];
			}
			assertThat(Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, octets)))
				.as(java.util.Arrays.toString(octets))
				.containsExactly(new String(bytes, java.nio.charset.StandardCharsets.UTF_8).codePoints().toArray());
		}
		// Refused by a strict decoder, each byte its own character here: a stray lead,
		// an unpaired continuation, a truncated sequence, and the 4-byte form past
		// U+10FFFF. An overlong form and an encoded surrogate assemble their bits.
		assertThat(Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, new long[] { 0xFF })))
			.containsExactly(0xFF);
		assertThat(Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, new long[] { 0x80 })))
			.containsExactly(0x80);
		assertThat(Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, new long[] { 0xE3, 0x81 })))
			.containsExactly(0xE3, 0x81);
		assertThat(Environment
			.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, new long[] { 0xF4, 0x90, 0x80, 0x80 })))
			.containsExactly(0xF4, 0x90, 0x80, 0x80);
		assertThat(Environment.decodeUtf8CodePoints(am.ik.rontolisp.LispIntVector.of(8, new long[] { 0xC1, 0x81 })))
			.containsExactly(0x41);
		// Two encoded surrogates stay two characters: the decoder answers code points,
		// and a pair of them is not re-read as the supplementary character a UTF-16
		// string would make of it.
		assertThat(Environment.decodeUtf8CodePoints(
				am.ik.rontolisp.LispIntVector.of(8, new long[] { 0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80 })))
			.containsExactly(0xD83D, 0xDE00);
	}

	private static int[] codePoints(am.ik.rontolisp.LispString string) {
		int[] out = new int[string.length()];
		for (int i = 0; i < out.length; i++) {
			out[i] = string.charAt(i);
		}
		return out;
	}

	@Test
	void theReplacingDecoderIsTheJdksOnTheCompilePathsAndOnTheInterpreter() {
		// %octets-to-string-replacing is the JDK's new String(bytes, UTF_8): the
		// interpreter's native IS that decoder, and the prelude's Lisp -- what the
		// compile paths run -- hands each well-formed run to the native lenient decoder
		// and decides every malformed sequence itself. Evaluating the prelude defuns
		// here overrides the native in this evaluator, so the Lisp rule is pinned
		// against the JDK's: each malformed shape the replacement counts tell apart, a
		// sequence the range ends inside, and a seeded sweep over the octets that make
		// them, each cut out of a longer vector, packed and general.
		LispEvaluator jdk = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		LispEvaluator lisp = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		for (LispVal form : LispPreludeLibrary
			.formsFor(am.ik.rontolisp.LispNames.OCTETS_TO_STRING_REPLACING_INTERNAL)) {
			lisp.eval(form);
		}
		List<int[]> cases = new ArrayList<>(List.of(new int[] { 0x61, 0xF0, 0x9F, 0x98, 0x80 }, new int[] {},
				new int[] { 0x68, 0xE9, 0x6C }, new int[] { 0xE4, 0xB8, 0x41 }, new int[] { 0xED, 0xA0, 0x80 },
				new int[] { 0xF0, 0x9F }, new int[] { 0xF0, 0x9F, 0x41 }, new int[] { 0xF0, 0x41 },
				new int[] { 0xE0, 0x80, 0x80 }, new int[] { 0xE0, 0xA0 }, new int[] { 0xC0, 0x80 }, new int[] { 0xC2 },
				new int[] { 0xF4, 0x90, 0x80, 0x80 }, new int[] { 0xF5, 0x80, 0x80, 0x80 }, new int[] { 0xF8, 0x41 },
				new int[] { 0x80, 0xBF, 0x41 }, new int[] { 0xF0, 0x9F, 0x98, 0x41 }, new int[] { 0xED, 0xA0 },
				new int[] { 0xE3, 0x81, 0x93, 0xFF, 0xE3, 0x81 }));
		java.util.Random random = new java.util.Random(7);
		int[] octets = { 0x41, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xBF, 0xC0, 0xC2, 0xDF, 0xE0, 0xE4, 0xED, 0xEF, 0xF0, 0xF4,
				0xF5, 0xFF };
		for (int k = 0; k < 300; k++) {
			int[] sweep = new int[random.nextInt(9)];
			for (int i = 0; i < sweep.length; i++) {
				sweep[i] = octets[random.nextInt(octets.length)];
			}
			cases.add(sweep);
		}
		for (int[] c : cases) {
			byte[] bytes = new byte[c.length];
			StringBuilder contents = new StringBuilder("120 ");
			for (int i = 0; i < c.length; i++) {
				bytes[i] = (byte) c[i];
				contents.append(c[i]).append(' ');
			}
			int[] expected = new String(bytes, java.nio.charset.StandardCharsets.UTF_8).codePoints().toArray();
			for (String elementType : List.of("", " :element-type '(unsigned-byte 8)")) {
				String call = "(rontolisp::%octets-to-string-replacing (make-array " + (c.length + 2) + elementType
						+ " :initial-contents '(" + contents + "121)) 1 " + (c.length + 1) + ")";
				for (LispEvaluator evaluator : List.of(lisp, jdk)) {
					LispVal actual = evaluator.eval(LispReader.readFromString(call));
					assertThat(actual).as(call).isInstanceOf(am.ik.rontolisp.LispString.class);
					assertThat(codePoints((am.ik.rontolisp.LispString) actual)).as(call).containsExactly(expected);
				}
			}
		}
	}

	@Test
	void aTextPullStreamPullsThePieceAReadNeedsAndReadsLinesAcrossPieces() {
		// the reader over a fetched reply: a Gray character stream whose text a function
		// answers a piece at a time, asked for the next only when a read needs it -- so
		// the first line is answered with two pieces pulled -- reading lines across
		// pieces by the read-line rule of every stream here (an LF ends a line, one CR
		// before it or before the end dropped), stepping back on unread-char, handing
		// the rest over at once, and closing once. A test of its type is what a reader of
		// any other text asks first, before the function that makes one is ever called.
		LispEvaluator evaluator = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		assertThat(evaluator.eval(LispReader.readFromString("(typep \"text\" 'rontolisp::%text-pull-stream)")).print())
			.isEqualTo("NIL");
		String program = """
				(let* ((pieces (list "one" (string #\\Return) (format nil "~%two") "" (format nil "~C~%" #\\Return)
				                     "x" "three" (string #\\Return)))
				       (pulled 0)
				       (released 0)
				       (s (rontolisp::%make-text-pull-stream
				           (lambda () (setq pulled (+ pulled 1)) (pop pieces))
				           (lambda () (setq released (+ released 1))))))
				  (list (read-line s) pulled
				        (multiple-value-list (read-line s)) pulled
				        (peek-char nil s) (read-char s) (progn (unread-char #\\x s) (read-char s)) pulled
				        (multiple-value-list (read-line s)) (read-line s nil :end)
				        (progn (rontolisp::%text-pull-stream-close s) (rontolisp::%text-pull-stream-close s) released)
				        (rontolisp::%text-pull-stream-closed-p s)))
				""";
		assertThat(evaluator.eval(LispReader.readFromString(program)).print())
			.isEqualTo("(\"one\" 3 (\"two\" NIL) 5 #\\x #\\x #\\x 6 (\"three\" T) :END 1 T)");
		String rest = """
				(let* ((pieces (list "ab" "" (format nil "c~%d") "e"))
				       (s (rontolisp::%make-text-pull-stream (lambda () (pop pieces)) nil)))
				  (list (read-char s) (rontolisp::%text-pull-stream-rest s) (read-char s nil :end)))
				""";
		assertThat(evaluator.eval(LispReader.readFromString(rest)).print()).isEqualTo("(#\\a \"bc\nde\" :END)");
	}

	@Test
	void thePreludeMergePathnamesAgreesWithPathnameOps() {
		// merge-pathnames lives in the prelude (one definition, all four backends) while
		// make-pathname :defaults and uiop:merge-pathnames* go through the Java
		// PathnameOps helper. The two renderings of the same merge rule are pinned
		// against each other here so neither can drift.
		LispEvaluator evaluator = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		String[][] cases = { { "zoneinfo/", "/opt/local-time/" }, { "b.txt", "/opt/a.txt" }, { "/abs/x", "/opt/dir/" },
				{ "x.txt", "" }, { "", "/opt/a.txt" }, { "sub/dir/f", "rel/base/" }, { "f", "nodir" }, { "d/", "" },
				{ "", "" }, { "z", "d/y.txt" }, { "z.", "d/y.txt" }, { "z", "d/y." }, { ".x", "d/y.txt" },
				{ "\0.x", "d/y.txt" }, { "e/", "d/\0.x" }, { "z", "d/\0.x" } };
		for (String[] c : cases) {
			LispVal actual = evaluator
				.eval(LispReader.readFromString("(merge-pathnames \"" + c[0] + "\" \"" + c[1] + "\")"));
			// The value is a pathname: #P + the merged namestring.
			assertThat(actual.print()).as("(merge-pathnames %s %s)", c[0], c[1])
				.isEqualTo("#P\"" + PathnameOps.mergePathnames(c[0], c[1]) + "\"");
		}
		// The one-argument shape merges against the empty (working-directory) defaults.
		assertThat(evaluator.eval(LispReader.readFromString("(merge-pathnames \"a/b.txt\")")).print())
			.isEqualTo("#P\"a/b.txt\"");
	}

	@Test
	void thePreludeMakePathnameAgreesWithPathnameOps() {
		// Same pinning as merge-pathnames above, for the pair that replaced the
		// compile-time-only make-pathname: the RUNTIME form is prelude Lisp (one
		// definition, all four backends) and cli/CompileTimePathnameFolder still folds
		// the literal shapes with PathnameOps.makePathname. Every case below was also
		// checked against SBCL 2.2.9, which is why :defaults is component-wise and not a
		// merge -- (:directory (:relative "m") :defaults "d/a.sql") is "m/b.sql", not
		// "d/m/b.sql".
		LispEvaluator evaluator = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		List<String> forms = List.of("(make-pathname :name \"b\" :defaults \"d/a.sql\")",
				"(make-pathname :name \"b\" :type nil :defaults \"d/a.sql\")",
				"(make-pathname :type \"txt\" :defaults \"d/a.sql\")",
				"(make-pathname :name \"x.up\" :type \"sql\" :defaults \"db/migrations/\")",
				"(make-pathname :name \"20260101.down\" :defaults \"db/migrations/20260101.up.sql\")",
				"(make-pathname :name nil :type nil :defaults \"d/a.sql\")",
				"(make-pathname :directory (list :relative \"m\") :name \"b\" :defaults \"d/a.sql\")",
				"(make-pathname :name \"b\" :defaults \"d/a\")", "(make-pathname :defaults \"d/a.sql\")",
				"(make-pathname :name \"b\" :type \"c\")", "(make-pathname :name \"b\" :type \"\")",
				"(make-pathname :type \"c\")", "(make-pathname :name nil :defaults \"d/a.sql\")",
				"(make-pathname :name \"b\" :type :unspecific :defaults \"d/a.sql\")",
				"(make-pathname :directory (list :absolute \"u\" \"s\") :name \"b\" :type \"c\")",
				"(make-pathname :directory (list :relative \"m\") :defaults \"d/a.sql\")",
				"(make-pathname :directory :wild :name \"b\")");
		for (String form : forms) {
			LispCons call = (LispCons) LispReader.readFromString(form);
			List<LispVal> args = new java.util.ArrayList<>(call.toList().subList(1, call.toList().size()));
			// The folder sees literal arguments; the prelude sees evaluated ones. The
			// only non-self-evaluating argument shape used above is the (list ...)
			// directory, which evaluates to the same list the folder reads.
			args.replaceAll(arg -> arg instanceof LispCons listCall && listCall.car() instanceof LispSymbol head
					&& "LIST".equals(head.name()) ? listToQuotedList(listCall) : arg);
			// The value is a pathname: #P + the composed namestring.
			assertThat(evaluator.eval(LispReader.readFromString(form)).print()).as(form)
				.isEqualTo("#P\"" + PathnameOps.makePathname(args) + "\"");
		}
	}

	@Test
	void thePreludePathnameSplitAgreesWithPathnameOps() {
		// pathname-name / pathname-type read %pathname-split; PathnameOps.components is
		// the Java twin make-pathname's :defaults handling uses. Both must implement the
		// one CL rule (the LAST dot separates the type, a dot at position 0 does not) --
		// the expectations are SBCL 2.2.9's answers.
		LispEvaluator evaluator = new LispEvaluator(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
		for (String path : List.of("d/a.sql", "d/a", "d/.a", "d/a.b.c", "a.sql", ".sql", "d/", "a.", "d.e/a",
				"d/\0.sql")) {
			PathnameOps.Components expected = PathnameOps.components(path);
			assertThat(expected.namestring()).isEqualTo(path);
			assertThat(evaluator.eval(LispReader.readFromString("(pathname-name \"" + path + "\")")).print())
				.as("(pathname-name %s)", path)
				.isEqualTo(expected.name() == null ? "NIL" : "\"" + expected.name() + "\"");
			assertThat(evaluator.eval(LispReader.readFromString("(pathname-type \"" + path + "\")")).print())
				.as("(pathname-type %s)", path)
				.isEqualTo(expected.type() == null ? "NIL" : "\"" + expected.type() + "\"");
		}
	}

	/**
	 * {@code (list :relative "m")} -> the LIST it evaluates to, which is the value
	 * PathnameOps reads.
	 */
	private static LispVal listToQuotedList(LispCons listCall) {
		List<LispVal> elements = listCall.toList();
		LispVal data = am.ik.rontolisp.LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 1; i--) {
			data = new LispCons(elements.get(i), data);
		}
		return data;
	}

	@Test
	void anUnresolvableProgramStillGetsItsSplice() {
		// A package error is not this pass's to report -- the compiler runs the identical
		// resolution first thing -- so selection falls back to member-name matching.
		assertThat(splicedNames("""
				(in-package :no-such-package)
				(print (rl:alist-hash-table '(("a" . 1))))
				""")).contains("RONTOLISP:ALIST-HASH-TABLE");
	}

	@Test
	void aPackageProgramThatPrin1sSplicesTheRendererWithoutTheCaseFold() {
		// The package gate: a program leaving cl-user with a prin1-style conversion in
		// reach carries %print-cased (and the qualifier strip it needs), but not the
		// case-fold and re-basing leaves only a printer-control VARIABLE can reach.
		List<String> names = splicedNames("""
				(defpackage :spa-app (:use :cl))
				(in-package :spa-app)
				(print 'x)
				""");
		assertThat(names).contains("%PRINT-CASED", "%PC-UNQUALIFIED")
			.doesNotContain("%PRINT-CASE-FOLD", "%PRINT-RADIXED", "%PC-NOT-READABLE");
		// Only a program that can bind *print-readably* and print under prin1 carries the
		// signal and the condition class it reaches, and it pulls no case fold for it.
		assertThat(splicedNames("(let ((*print-readably* t)) (print 'x))"))
			.contains("%PRINT-CASED", "%PC-NOT-READABLE", "%PC-READABLE-RAW", "%PC-READABLE-LEAF",
					"%PC-READABLE-INSTANCE")
			.doesNotContain("%PRINT-CASE-FOLD", "%PRINT-RADIXED");
		assertThat(splicedNames("(with-standard-io-syntax (prin1-to-string 'x))")).contains("%PC-NOT-READABLE");
		assertThat(splicedNames("(write 'x :readably t)")).contains("%PC-NOT-READABLE");
		assertThat(splicedNames("(write 'x)")).doesNotContain("%PC-NOT-READABLE");
		assertThat(splicedNames("(with-standard-io-syntax (error \"~S\" 'x))")).doesNotContain("%PC-NOT-READABLE");
		assertThat(splicedNames("(let ((*print-case* :downcase)) (print 'x))")).doesNotContain("%PC-NOT-READABLE");
		// macro-function's table of standard names is no such mention.
		assertThat(splicedNames("(print (macro-function 'when))")).doesNotContain("%PC-NOT-READABLE");
		// princ never spells a qualifier, so a program that only princs routes nothing.
		assertThat(splicedNames("""
				(defpackage :spa-app (:use :cl))
				(in-package :spa-app)
				(princ 'x)
				""")).doesNotContain("%PRINT-CASED");
		// Naming a variable pulls the leaves.
		assertThat(splicedNames("(let ((*print-case* :downcase)) (print 'x))")).contains("%PRINT-CASED",
				"%PRINT-CASE-FOLD", "%PRINT-RADIXED");
	}

	@Test
	void everyFunctionThatAnswersSeveralValuesIsKnownToTheTailDiscipline() {
		// The compile paths clear the multiple-value channel after a tail call of a
		// function that answers one value, by name (.kb/multiple-values.md, "A tail
		// settles the channel"), so a prelude defun of a cl name that answers other than
		// one value -- a (values) or a (values a b ...) anywhere in its body -- must be
		// listed in LispMacroExpander.passesMultipleValues, or its extra values die at
		// every caller's tail.
		List<String> misread = new ArrayList<>();
		for (String entry : LispPreludeLibrary.names()) {
			List<LispVal> forms = new ArrayList<>(LispPreludeLibrary.formsFor(entry));
			forms.addAll(LispPreludeLibrary.interpreterFormsFor(entry));
			for (LispVal form : forms) {
				String name = definitionName(form);
				if (name != null && am.ik.rontolisp.PackageRegistry.isClFunctionName(name)
						&& mentionsValuesOtherThanOne(form)
						&& !am.ik.rontolisp.macro.LispMacroExpander.passesMultipleValues(name)) {
					misread.add(name);
				}
			}
		}
		assertThat(misread).isEmpty();
		// A native says it itself (LispFunction.passesValues), and no defun's tail
		// settles
		// the channel behind one: it is known for one value exactly when it answers one,
		// or
		// its call hands on what a form before it published. A syntactic producer is
		// walked
		// as such; the MOP's entry points are defuns of a compiled program.
		Environment global = new LispEvaluator(new PrintStream(new ByteArrayOutputStream())).globalEnvironment();
		for (String name : global.functionNames()) {
			if (global.lookupFunctionOrNull(name) instanceof am.ik.rontolisp.LispFunction function
					&& !am.ik.rontolisp.macro.LispMacroExpander.isSyntacticMultipleValueProducerName(name)
					&& !name.contains("CLOSER-MOP:")
					&& am.ik.rontolisp.macro.LispMacroExpander.answersOneValue(name) == function.passesValues()) {
				misread.add(name);
			}
		}
		assertThat(misread).isEmpty();
	}

	// rename-file's truenames bring probe-file's walk of the links with them, 8.7 KB of a
	// Preview 1 module (2026-12-24), so a program gets the form that computes them only
	// where it can read them: it names an operator that reads further values, and a call
	// stands where they reach one.
	@Test
	void aFunctionsFurtherValuesAreSplicedOnlyWhereTheProgramCanReadThem() {
		String reader = "(print (multiple-value-list (floor 7 2))) ";
		for (String single : List.of("(rename-file \"a\" \"b\")", "(defun f (x) (rename-file x \"b\") x)",
				"(print (rename-file \"a\" \"b\"))", "(let ((x (rename-file \"a\" \"b\"))) (print x))",
				"(defun f (l) (dolist (x l) (rename-file x \"b\")))",
				"(defun f (x) (flet ((g (y) (rename-file y \"b\") y)) (if (rename-file x \"b\") (g x) nil)))",
				"(let (x) (setq x (rename-file \"a\" \"b\")) (print x))",
				"(defun f (x) (etypecase x (symbol x) ((or pathname string) (rename-file x \"b\") x)))",
				"(defun f (x) (ignore-errors (rename-file x \"b\")) x)",
				"(defun f (l) (loop for x in l do (rename-file x \"b\")))",
				"(defun f () (print '((a . 1) (b . 2))) (with-open-file (s (rename-file \"a\" \"b\")) (read-line s)))",
				"(defparameter *x* (rename-file \"a\" \"b\"))",
				"(defun f (x) (handler-case (rename-file x \"b\") (file-error () nil)) x)",
				"(mapc #'rename-file (list \"a\"))")) {
			assertThat(splicedNames(reader + single)).as(single).contains("RENAME-FILE").doesNotContain("PROBE-FILE");
		}
		for (String several : List.of("(defun f (x) (rename-file x \"b\"))",
				"(print (nth-value 1 (rename-file \"a\" \"b\")))",
				"(defun f (x) (when x (print x) (rename-file x \"b\")))",
				"(defun f (x) (flet ((g (y) (rename-file y \"b\"))) (g x)))",
				"(defun f (x) (cond ((stringp x) (print x) (rename-file x \"b\"))))",
				"(defun f (l) (loop for x in l return (rename-file x \"b\")))",
				"(defun f (l) (dolist (list l (rename-file \"a\" \"b\")) (print list)))",
				"(defun f (x) (block nil (when x (return (rename-file x \"b\"))) (print x)))",
				"(let (a b) (setf (values a b) (rename-file \"a\" \"b\")) (print b))",
				"(print (mapcar #'rename-file '(\"a\") '(\"b\")))",
				"(handler-case (rename-file \"a\" \"b\") (:no-error (a b c) (print (list a b c))))")) {
			assertThat(splicedNames(reader + several)).as(several).contains("RENAME-FILE", "PROBE-FILE");
		}
		assertThat(splicedNames("(defun f (x) (rename-file x \"b\"))")).as("no reader").doesNotContain("PROBE-FILE");
		// ensure-directories-exist's keyword is the wide form's too, whoever reads
		// values.
		for (String keyword : List.of("(ensure-directories-exist \"a/\" :verbose t)",
				"(apply #'ensure-directories-exist \"a/\" (list :verbose t))")) {
			assertThat(splicedForms(keyword).toString()).as(keyword).contains("VERBOSE");
		}
		for (String plain : List.of("(ensure-directories-exist \"a/\")",
				"(mapc #'ensure-directories-exist (list \"a/\"))")) {
			assertThat(splicedForms(plain).toString()).as(plain).doesNotContain("VERBOSE");
		}
		// make-pathname judges its keywords where the calls do not show them all to be
		// its own.
		for (String shown : List.of("(print (make-pathname :name (f) :type nil))",
				"(let ((x (make-pathname :defaults (make-pathname :directory d)))) x)")) {
			assertThat(splicedForms(shown).toString()).as(shown).contains("&ALLOW-OTHER-KEYS");
		}
		for (String hidden : List.of("(make-pathname :junk 1)", "(make-pathname :name)", "(make-pathname key 1)",
				"(make-pathname :name (make-pathname :junk 1 :allow-other-keys t))",
				"(apply #'make-pathname :name \"a\" l)", "(funcall 'make-pathname)")) {
			assertThat(splicedForms(hidden).toString()).as(hidden)
				.contains("MAKE-PATHNAME")
				.doesNotContain("&ALLOW-OTHER-KEYS");
		}
	}

	// type-of's array arms are 1.4 KB of a --optimize=size module (2026-12-25), 8 KB of
	// one that evaluates quoted forms, so a written :type brings them only where the
	// object may be an array: it is no instance, and the program makes or reads arrays.
	@Test
	void anUnreadableObjectsTypeIsReadByWhatTheObjectMayBe() {
		String write = "(print-unreadable-object (x s :type t) (princ 1 s))";
		String array = "(print #(1 2))";
		for (String instance : List.of("(defmethod print-object ((x c) s) " + write + ")",
				"(defmethod f :around (y (x c) &optional s) (with-accessors ((n n)) x (when n " + write + ")))",
				"(defmethod print-object ((x simple-error) s) " + write + ")",
				"(defmethod print-object ((x geom:solid) s) (print (geom:label-of x)) " + write + ")",
				"(defmethod f ((x c) s) (let ((y x)) (setq y 1) " + write + " y))")) {
			assertThat(splicedNames(instance + array)).as(instance)
				.contains("%PRINTED-TYPE-NAME")
				.doesNotContain("TYPE-OF");
			assertThat(splicedForms(instance + array).toString()).as(instance).doesNotContain("%CLASS-DESIGNATOR");
		}
		for (String any : List.of("(defun f (x s) " + write + ")", "(defmethod f (x (s c)) " + write + ")",
				"(defmethod f ((x t) s) " + write + ")", "(defmethod f ((x cl:integer) s) " + write + ")",
				"(defmethod f ((x standard-object) s) " + write + ")", "(defmethod f ((x (eql 1)) s) " + write + ")",
				"(defmethod f ((x rl:fundamental-stream) s) " + write + ")",
				"(defmethod f ((x c) s) (setq x 1) " + write + ")",
				"(defmethod f ((x c) s &optional (y (setq x 1))) " + write + " y)",
				"(defmethod f ((x c) s) (dolist (x '(1)) " + write + "))",
				"(defmethod f ((x c) s) (print-unreadable-object ((car x) s :type t)))",
				"(defmethod f ((y c) &optional (x y) s) " + write + ")",
				"(defmethod f ((x c) s) (eval '" + write + "))")) {
			assertThat(splicedNames(any + array)).as(any).contains("%PRINTED-TYPE-NAME", "TYPE-OF");
			assertThat(splicedNames(any)).as(any).contains("%PRINTED-TYPE-NAME").doesNotContain("TYPE-OF");
			assertThat(splicedForms(any).toString()).as(any).contains("%CLASS-DESIGNATOR");
		}
		for (String given : List.of("(read)", "(map 'simple-vector #'1+ '(1))", "(rontolisp:string-to-octets \"a\")",
				"(rontolisp:await (rontolisp:stream-read y))")) {
			assertThat(splicedNames("(defun f (x s) " + write + ") (f " + given + " *standard-output*)")).as(given)
				.contains("TYPE-OF");
		}
		assertThat(splicedNames("(defun f (x s) (print-unreadable-object (x s :identity t) (princ 1 s)))" + array))
			.doesNotContain("%PRINTED-TYPE-NAME", "TYPE-OF");
	}

	private static boolean mentionsValuesOtherThanOne(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (cons.car() instanceof LispSymbol op && (op.name().equals("VALUES") || op.name().equals("%QUIET-VALUES"))
				&& cons.isProperList() && cons.toList().size() != 2) {
			return true;
		}
		for (LispVal cur = cons; cur instanceof LispCons cell; cur = cell.cdr()) {
			if (mentionsValuesOtherThanOne(cell.car())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A Spellings the pruner grows round by round (the live forms gone live since the
	 * last) answers every surface-form entry as a Spellings over the whole program in one
	 * go does.
	 */
	@Test
	void anIncrementalWalkAnswersAsAOneShotWalkDoes() {
		String first = """
				(defun a (x) (write-to-string x))
				(defun b (x) (list x))
				""";
		String second = """
				(defun c (x) (pprint-logical-block (s x) (princ 1 s)))
				(defun d (p) (open p :element-type '(unsigned-byte 8)))
				(defun e (p) (make-array 3 :element-type (element-type-of p)))
				(defun f (p) (make-array 3 :element-type '(unsigned-byte 8) :fill-pointer t))
				(defun g (p) (find-symbol (symbol-name p) (package-of p)))
				(defun h (n) (fdefinition n))
				(defun i (n) (fmakunbound (list 'setf n)))
				(defun j (x) (read-from-string x t))
				(defun p (x) (cons x (read-from-string "`(a ,b)")))
				(defun k (p) (loop for s being the symbols of p collect s))
				(defun l (x) (let ((*print-readably* t)) (print x)))
				(defun m (x) (format x :fill-pointer t "~a" 1))
				(defun n (x) (list #'write-to-string))
				(defun o (s o) (print-unreadable-object (s o :type s) (princ 1 s)))
				(print '(setf z))
				""";
		List<String> entries = List.of(am.ik.rontolisp.LispNames.OPERATOR_FUNCTION_INTERNAL,
				am.ik.rontolisp.LispNames.SET_MACRO_FUNCTION, am.ik.rontolisp.LispNames.SET_COMPILER_MACRO_FUNCTION,
				am.ik.rontolisp.LispNames.WRITE, am.ik.rontolisp.LispNames.FORMAT_DESTINATION_INTERNAL,
				am.ik.rontolisp.LispNames.FORMAT_WRITE_INTERNAL,
				am.ik.rontolisp.LispNames.READ_FROM_STRING_FULL_INTERNAL,
				am.ik.rontolisp.LispNames.RD_EVALUATE_INTERNAL, am.ik.rontolisp.LispNames.READ_GUARDED_INTERNAL,
				am.ik.rontolisp.LispNames.WRITE_TO_STRING_KEYED_INTERNAL,
				am.ik.rontolisp.LispNames.MAKE_ARRAY_ET_INTERNAL, am.ik.rontolisp.LispNames.MAKE_ARRAY_ET_FP_INTERNAL,
				am.ik.rontolisp.LispNames.SIZED_SEQUENCE_INTERNAL,
				am.ik.rontolisp.LispNames.MAKE_HASH_TABLE_BY_TEST_INTERNAL,
				am.ik.rontolisp.LispNames.SYMBOL_IN_PACKAGE_INTERNAL, am.ik.rontolisp.LispNames.FUNCTION_NAME_INTERNAL,
				am.ik.rontolisp.LispNames.FDEFINITION_INTERNAL, am.ik.rontolisp.LispNames.FMAKUNBOUND_INTERNAL,
				am.ik.rontolisp.LispNames.WIDE_READ_BYTE_INTERNAL,
				am.ik.rontolisp.LispNames.FILE_STREAM_REGISTER_INTERNAL,
				am.ik.rontolisp.LispNames.CHARACTER_STREAM_P_INTERNAL,
				am.ik.rontolisp.LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL, am.ik.rontolisp.LispNames.STREAM_TARGET,
				am.ik.rontolisp.LispNames.PRINT_CASED_INTERNAL, am.ik.rontolisp.LispNames.PRINT_NOT_READABLE_INTERNAL,
				am.ik.rontolisp.LispNames.PRINT_CASE_FOLD_INTERNAL,
				am.ik.rontolisp.LispNames.PACKAGE_ITERATOR_ENTRIES_INTERNAL,
				am.ik.rontolisp.LispNames.DO_SYMBOLS_LIST_INTERNAL,
				am.ik.rontolisp.LispNames.MAKE_BROADCAST_STREAM_INTERNAL,
				am.ik.rontolisp.LispNames.DESCRIBE_OBJECT_DEFAULT_INTERNAL,
				am.ik.rontolisp.LispNames.PRINTED_TYPE_NAME_INTERNAL);
		for (boolean canonical : List.of(true, false)) {
			List<LispVal> before = forms(first, canonical);
			List<LispVal> after = forms(second, canonical);
			ArrayList<LispVal> growing = new ArrayList<>(before);
			LispPreludeLibrary.Spellings incremental = new LispPreludeLibrary.Spellings(growing, canonical);
			Map<String, Boolean> earlier = new java.util.LinkedHashMap<>();
			for (String entry : entries) {
				earlier.put(entry, LispPreludeLibrary.referencedBySurfaceForm(entry, incremental));
			}
			incremental.add(after);
			List<LispVal> whole = new ArrayList<>(before);
			whole.addAll(after);
			LispPreludeLibrary.Spellings oneShot = new LispPreludeLibrary.Spellings(whole, canonical);
			boolean flipped = false;
			for (String entry : entries) {
				boolean grown = LispPreludeLibrary.referencedBySurfaceForm(entry, incremental);
				assertThat(grown).as(entry + " canonical=" + canonical)
					.isEqualTo(LispPreludeLibrary.referencedBySurfaceForm(entry, oneShot));
				flipped |= grown != Boolean.TRUE.equals(earlier.get(entry));
			}
			assertThat(flipped).as("some entry turned on by the forms added later").isTrue();
		}
	}

	private static List<LispVal> forms(String source, boolean canonical) {
		List<LispVal> forms = LispReader.readAllFromString(source);
		return canonical ? new am.ik.rontolisp.PackageResolver().resolveProgram(forms) : forms;
	}

}
