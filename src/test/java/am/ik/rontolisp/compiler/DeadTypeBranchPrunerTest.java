package am.ik.rontolisp.compiler;

import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The pin for the shape-driven prune: a {@code typecase} clause no call site's argument
 * can select leaves the program, and every case where the program does not decide that
 * keeps it. The shape of the test is clack's -- {@code clackup} dispatching on whether it
 * was handed a pathname or a function -- because that is the one that put
 * {@code %load-file} into every clack Worker.
 */
class DeadTypeBranchPrunerTest {

	/**
	 * clack's shape: the dispatch is inside a local function of the callee, whose name is
	 * a feature meanwhile.
	 */
	private static final String LIBRARY = """
			(defun eval-file (path) (probe-file path))
			(defun start (app)
			  (flet ((build (app)
			           (let* ((*features* (cons :start *features*))
			                  (app (typecase app
			                         ((or pathname string) (eval-file app))
			                         (otherwise app))))
			             app)))
			    (build app)))
			(defun handler () nil)
			""";

	private static String pruned(String source) {
		return pruned(source, false);
	}

	private static String pruned(String source, boolean restartMode) {
		List<LispVal> program = DeadTypeBranchPruner.prune(LispReader.readAllFromString(source), restartMode);
		StringBuilder out = new StringBuilder();
		program.forEach(form -> out.append(form.print()).append('\n'));
		return out.toString();
	}

	@Test
	void aFunctionArgumentTakesThePathnameClauseOutOfTheProgram() {
		// #'handler is neither a pathname nor a string, so the file loader behind that
		// clause is unreachable -- and the tree-shakers, which are name reachability, can
		// only see that once the clause is gone.
		String result = pruned(LIBRARY + "(start #'handler)\n");
		assertThat(result).doesNotContain("EVAL-FILE APP").contains("(TYPECASE APP (OTHERWISE APP))");
		// Only the clause goes: the definition it called is still there for anything else
		// that calls it, and dropping THAT is the tree-shaker's job.
		assertThat(result).contains("DEFUN EVAL-FILE");
	}

	@Test
	void aPathnameArgumentKeepsIt() {
		assertThat(pruned(LIBRARY + "(start \"app.lisp\")\n")).contains("EVAL-FILE APP");
	}

	@Test
	void twoCallSitesThatDisagreeKeepIt() {
		// The rewrite is whole-program, so one call that could take the clause is enough.
		assertThat(pruned(LIBRARY + "(start #'handler)\n(start \"app.lisp\")\n")).contains("EVAL-FILE APP");
	}

	@Test
	void anApplicationMiddlewareWrapsTakesThePathnameClauseOutToo() {
		String program = LIBRARY + NoWasiLoadPathRefusalsTest.MIDDLEWARE;
		String wrapped = NoWasiLoadPathRefusalsTest.built("#'handler",
				NoWasiLoadPathRefusalsTest.reconverted("(if *debug* #'wrap nil)"));
		assertThat(pruned(program + "(start " + wrapped + ")\n")).doesNotContain("EVAL-FILE APP")
			// The conversion of the middleware's own value is decided with it.
			.contains("(TYPECASE RES (OTHERWISE RES))");
		assertThat(pruned(program + "(start " + NoWasiLoadPathRefusalsTest.built("\"app.lisp\"", "#'wrap") + ")\n"))
			.contains("EVAL-FILE APP");
	}

	@Test
	void aClauseAValueNoCallSiteStatesCanSelectIsKept() {
		// Each program hands its typecase a string and says 5 somewhere a reader of less
		// than all of it stops.
		String kind = "(defun kind (x) (typecase x (string :string) (otherwise :other)))\n";
		String read = "(typecase *v* (string :string) (otherwise :other))";
		assertThat(List.of(
				// a function taken as a value
				kind + "(kind 5) (mapcar #'kind '(\"s\"))", kind + "(kind 5) (funcall 'kind \"s\")",
				kind + "(kind 5) (defstruct (p (:print-function kind)) x)",
				kind + "(kind 5) (define-condition oops (error) () (:report kind))",
				kind + "(kind 5) (typecase \"s\" ((satisfies kind) 1))", kind + "(kind 5) (format t \"~/kind/\" \"s\")",
				kind + "(kind 5) (funcall (intern \"KIND\") \"s\")",
				kind + "(defun call (k l x) l (funcall (intern (string k)) x)) (kind 5) (call :kind *features* \"s\")",
				"(defun f () (flet ((kind (x) (typecase x (string :string)))) (kind 5) (mapcar #'kind '(\"s\"))))",
				"(defun f () (flet ((kind (x) (typecase x (string :string)))) (kind 5) (defun later () (kind \"s\"))))",
				// a parameter no argument is passed for, or a default assigns
				"(defun kind (&optional (x \"s\")) (typecase x (string :string))) (kind 5) (kind)",
				"(defun kind (x &optional (y (setq x \"s\"))) y (typecase x (string :string))) (kind 5)",
				"(defun f (*v*) (rontolisp:async-lambda (*v*) " + read + ")) (f 5)",
				// a function with another definition
				kind + "(defun make () 5) (setf (symbol-function 'make) (lambda () \"s\")) (kind (make))",
				kind + "(defun make () 5) (defun again () (defun make () \"s\")) (again) (kind (make))",
				kind + "(defun make () 5) (flet ((make () \"s\")) (kind (make)))",
				kind + "(defgeneric make (x) (:method ((x integer)) 5)) (defclass c () ((v :reader make))) (kind (make 1))",
				kind + "(defun p-v (p) p 5) (defstruct p v) (defstruct (q (:include p))) (kind (p-v (make-q :v \"s\")))",
				kind + "(defun q-v (q) q 5) (defstruct p v) (defstruct (q (:include p))) (kind (q-v (make-q :v \"s\")))",
				// a variable a form assigns that names it no other way than by its name
				"(defvar *v* 5) (defun f () (set '*v* \"s\") " + read + ")",
				"(defvar *v* 5) (defun f () (progv '(*v*) '(\"s\") " + read + "))",
				"(defvar *v* 5) (defun later () (defparameter *v* \"s\")) (later) " + read,
				// a special a callee assigns, a variable an inner definition does
				"(defvar *v* 1) (defun put () (setq *v* \"s\")) (let ((*v* 5)) (put) " + read + ")",
				"(defun f () 1) (let ((*v* 5)) (setq *v* \"s\") " + read + ")",
				"(defun f () (let ((*v* 5)) (defun put () (setq *v* \"s\")) (put) " + read + "))",
				// a call of a lambda, and a list another holder stores into
				kind + "(kind ((lambda (x) x) \"s\"))",
				kind + "(defun put (l) (setf (car l) (lambda (x) x \"s\"))) (let ((l (list #'list))) (put l)"
						+ " (kind (reduce #'funcall l :initial-value 5 :from-end t)))"))
			.allSatisfy(source -> assertThat(pruned(source)).contains("(STRING :STRING)"));
		// A store-value restart assigns the place it corrects.
		assertThat(pruned("(defun f () (let ((*v* 5)) (check-type *v* string) " + read + "))", true))
			.contains("(STRING :STRING)");
	}

	@Test
	void aProgramThatCanEvaluateDataPrunesNothing() {
		// (eval (read)) calls a function whose name is in the input, with arguments that
		// are in the input too -- the one case no scan of the source can bound.
		assertThat(pruned(LIBRARY + "(start #'handler)\n(eval (read))\n")).contains("EVAL-FILE APP");
	}

	@Test
	void aRestartModeCtypecaseKeepsItsClauses() {
		// A store-value restart stores a value of any type, so restart-mode ctypecase
		// clauses are never pruned. Outside it the error still names the types.
		String source = "(defun dispatch (x) (ctypecase x (integer :i) (string :s)))\n(dispatch 'sym)\n";
		assertThat(pruned(source))
			.contains("(CTYPECASE X (INTEGER (%UNSPELLED-QUOTE :UNSELECTED)) (STRING (%UNSPELLED-QUOTE :UNSELECTED)))");
		assertThat(pruned(source, true)).contains("(INTEGER :I)").contains("(STRING :S)");
	}

	@Test
	void aShapeTheLatticeDoesNotDecideKeepsEveryClause() {
		// A defclass name is not in the decided set, so an instance may be one, or a
		// function where its class is a funcallable one -- and a computed argument states
		// nothing at all.
		String classes = """
				(defclass thing () ())
				(defun dispatch (x)
				  (typecase x (thing :instance) ((or function cons) :called) (string :string) (otherwise :other)))
				""";
		assertThat(pruned(classes + "(dispatch (make-instance 'thing))\n")).contains("(THING :INSTANCE)")
			.contains("((OR FUNCTION CONS) :CALLED)")
			.doesNotContain("(STRING :STRING)");
		assertThat(pruned(classes + "(dispatch (compute))\n")).contains("(THING :INSTANCE)")
			.contains("(STRING :STRING)");
	}

}
