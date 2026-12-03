package am.ik.rontolisp.compiler;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.BuiltinKeywords;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.eval.Environment;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShadowedBuiltinsTest {

	@Test
	void everyLoweredNameIsAJavaBackedBuiltinOnTheInterpreter() {
		// Parity pin with the interpreter half: the interpreter stashes a
		// shadowed built-in only when the global binding is a Java-backed LispFunction
		// (LispEvaluator.builtinDefaultMethodFor), so every name this pass treats as
		// shadowable on the compile paths must be one -- otherwise a defmethod on it
		// would keep the built-in here and lose it there. A name in this set that is
		// NOT a LispFunction (a macro, a special form, a prelude defun) is a
		// misclassification: its call sites are not function calls, and rewriting them
		// onto a dispatcher would corrupt the form.
		Environment env = Environment.createGlobal(System.out);
		List<String> notBuiltins = new ArrayList<>();
		for (String name : ShadowedBuiltins.loweredBuiltinFunctions()) {
			if (!(env.lookupFunctionOrNull(name) instanceof LispFunction)) {
				notBuiltins.add(name);
			}
		}
		assertThat(notBuiltins).isEmpty();
	}

	@Test
	void everyLoweredNameDispatchesAUserMethodOnTheInterpreter() {
		// The other half of the parity: being a LispFunction is what makes the
		// interpreter STASH the built-in, but its operator tables expand many of these
		// names before the global binding is read ((byte-size x) into (car x)), and its
		// multiple-value lowerings spell a producer's values by name ((floor x) into
		// quotient and remainder). Each name is methoded in a fresh evaluator and called
		// on an instance directly, from a function's tail, under a consumer and from a
		// lambda's tail -- every one must reach the method, as it does on the compile
		// paths, which rename the call onto the dispatcher.
		Map<String, String> ignored = new TreeMap<>();
		for (String name : ShadowedBuiltins.loweredBuiltinFunctions()) {
			String program = """
					(defclass shadow-probe () ())
					(defmethod %1$s ((p shadow-probe) &rest r) (declare (ignore r)) :dispatched)
					(defun shadow-probe-call (x) (%1$s x))
					(let ((p (make-instance 'shadow-probe)))
					  (list (%1$s p) (shadow-probe-call p) (multiple-value-list (%1$s p))
					        (funcall (lambda (x) (%1$s x)) p)))
					""".formatted(name);
			String answer;
			try {
				LispEvaluator evaluator = new LispEvaluator(new PrintStream(OutputStream.nullOutputStream()));
				LispVal result = LispNil.INSTANCE;
				for (LispVal form : LispReader.readAllFromString(program)) {
					result = evaluator.eval(form);
				}
				answer = result.print();
			}
			catch (RuntimeException ex) {
				answer = ex.getMessage();
			}
			if (!"(:DISPATCHED :DISPATCHED (:DISPATCHED) :DISPATCHED)".equals(answer)) {
				ignored.put(name, answer);
			}
		}
		assertThat(ignored).isEmpty();
	}

	@Test
	void everyLoweredNameDispatchesFromAFunctionDefinedBeforeTheMethod() {
		// Order independence: the interpreter lowers a multiple-value producer in a
		// function's tail when the function is DEFINED (quotient + (- x q) for floor),
		// so a defun, a defmethod body, a closure and a labels function made before the
		// first defmethod on the name must still reach the method once it exists -- the
		// compile paths see the whole program and dispatch every one.
		Map<String, String> ignored = new TreeMap<>();
		for (String name : ShadowedBuiltins.loweredBuiltinFunctions()) {
			String program = """
					(defclass shadow-probe () ())
					(defun shadow-probe-call (x) (%1$s x))
					(defgeneric shadow-probe-gf (x))
					(defmethod shadow-probe-gf (x) (%1$s x))
					(defvar *shadow-probe-fn* (lambda (x) (%1$s x)))
					(defun shadow-probe-local (x) (labels ((f (y) (%1$s y))) (f x)))
					(defmethod %1$s ((p shadow-probe) &rest r) (declare (ignore r)) :dispatched)
					(let ((p (make-instance 'shadow-probe)))
					  (list (shadow-probe-call p) (shadow-probe-gf p) (funcall *shadow-probe-fn* p)
					        (shadow-probe-local p) (multiple-value-list (shadow-probe-call p))))
					""".formatted(name);
			String answer;
			try {
				LispEvaluator evaluator = new LispEvaluator(new PrintStream(OutputStream.nullOutputStream()));
				LispVal result = LispNil.INSTANCE;
				for (LispVal form : LispReader.readAllFromString(program)) {
					result = evaluator.eval(form);
				}
				answer = result.print();
			}
			catch (RuntimeException ex) {
				answer = ex.getMessage();
			}
			if (!"(:DISPATCHED :DISPATCHED :DISPATCHED :DISPATCHED (:DISPATCHED))".equals(answer)) {
				ignored.put(name, answer);
			}
		}
		assertThat(ignored).isEmpty();
	}

	@Test
	void aReloweredProducerTailStillPublishesForTheBuiltinsOwnArguments() {
		// The re-lowered tail calls the dispatcher, whose fall-through is the built-in
		// function object: an argument the method does not take still answers both
		// values, through a defun and a closure defined before the method.
		String program = """
				(defclass bx () ())
				(defun early (x) (floor x 2))
				(defvar *early* (lambda (x) (gethash x *table*)))
				(defvar *table* (make-hash-table))
				(setf (gethash :k *table*) :v)
				(defmethod floor ((b bx) &optional d) (declare (ignore d)) 44)
				(defmethod gethash ((b bx) h &optional d) (declare (ignore h d)) 45)
				(list (early (make-instance 'bx)) (multiple-value-list (early 7))
				      (funcall *early* (make-instance 'bx)) (multiple-value-list (funcall *early* :k))
				      (multiple-value-list (funcall *early* :absent)))
				""";
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(OutputStream.nullOutputStream()));
		LispVal result = LispNil.INSTANCE;
		for (LispVal form : LispReader.readAllFromString(program)) {
			result = evaluator.eval(form);
		}
		assertThat(result.print()).isEqualTo("(44 (3 1) 45 (:V T) (NIL NIL))");
	}

	@Test
	void theFastIoGrayMethodNamesAreAllShadowable() {
		// The measured trigger: fast-io's gray.lisp defines methods on
		// these five CL built-ins. Each must be in the computed set, or loading
		// fast-io silently loses the user methods on the compile paths again.
		assertThat(ShadowedBuiltins.loweredBuiltinFunctions()).contains("CLOSE", "OPEN-STREAM-P", "INPUT-STREAM-P",
				"OUTPUT-STREAM-P", "STREAM-ELEMENT-TYPE");
	}

	@Test
	void aVariadicForwarderCallsTheBuiltinPerTailLength() {
		assertThat(forwarder("FLOOR", 1, null).print()).isEqualTo("(DEFUN |%FLOOR--builtin| (P0 &REST |%gf-rest|) "
				+ "(IF |%gf-rest| (IF (CDR |%gf-rest|) (%PROGRAM-ERROR (%STRING-CONCAT "
				+ "\"FLOOR expects at most 2 arguments, got \" (%PRIN1-PIECE (+ 1 (LENGTH |%gf-rest|))))) "
				+ "(FLOOR P0 (CAR |%gf-rest|))) (FLOOR P0)))");
		// Past the positional counts a keyword tail goes through the function value; a
		// backend alias is called only for a count inside its range.
		assertThat(forwarder("WRITE-LINE", 1,
				Map.entry("RONTOLISP::%IO-WRITE-LINE", new ShadowedBuiltins.BuiltinAlias("WRITE-LINE", 1, 2)))
			.print())
			.isEqualTo("(DEFUN |%WRITE-LINE--builtin| (P0 &REST |%gf-rest|) "
					+ "(IF |%gf-rest| (IF (CDR |%gf-rest|) (APPLY #'WRITE-LINE P0 |%gf-rest|) "
					+ "(RONTOLISP::%IO-WRITE-LINE P0 (CAR |%gf-rest|))) (RONTOLISP::%IO-WRITE-LINE P0)))");
		// A non-variadic generic forwards its parameters, as before.
		ClosRegistry registry = new ClosRegistry();
		registry.registerGeneric(new ClosRegistry.GenericInfo("CAR", List.of("P0")));
		assertThat(ShadowedBuiltins.forwarderDefun("CAR", registry, null).print())
			.isEqualTo("(DEFUN |%CAR--builtin| (P0) (CAR P0))");
	}

	@Test
	void everyForwarderCallsItsBuiltinWithACountTheCallShapeAccepts() {
		// Whatever a generic requires, no arm of its forwarder is a direct call the call
		// shape or the keyword row rejects (a compile-time warning and a certain error:
		// a parameter in keyword position is no literal keyword) or a literal
		// %program-error (the same warning): each wrong count is a run-time report.
		List<String> rejected = new ArrayList<>();
		for (String name : ShadowedBuiltins.loweredBuiltinFunctions()) {
			for (int required = 0; required <= 4; required++) {
				LispVal body = ((LispCons) ((LispCons) ((LispCons) ((LispCons) forwarder(name, required, null)).cdr())
					.cdr()).cdr()).car();
				collectRejected(body, name, rejected);
			}
		}
		assertThat(rejected).isEmpty();
	}

	private static LispVal forwarder(String name, int required,
			Map.@org.jspecify.annotations.Nullable Entry<String, ShadowedBuiltins.BuiltinAlias> alias) {
		List<String> params = new ArrayList<>();
		for (int i = 0; i < required; i++) {
			params.add("P" + i);
		}
		ClosRegistry registry = new ClosRegistry();
		ClosRegistry.GenericInfo generic = new ClosRegistry.GenericInfo(name, params);
		generic.markVariadic();
		registry.registerGeneric(generic);
		return ShadowedBuiltins.forwarderDefun(name, registry, alias);
	}

	private static void collectRejected(LispVal form, String name, List<String> rejected) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head && head.name().equals(name)
				&& (BuiltinCallArity.wrongCountSignal(cons) != null
						|| BuiltinKeywords.of(name) != null && BuiltinKeywords.problem(name, cons.toList(),
								1 + ShadowedBuiltins.positionalCount(name)) != null)) {
			rejected.add(cons.print());
		}
		if (LispMacroExpander.staticProgramErrorMessage(cons) != null) {
			rejected.add(cons.print());
		}
		for (LispVal rest = cons; rest instanceof LispCons cell; rest = cell.cdr()) {
			collectRejected(cell.car(), name, rejected);
		}
	}

}
