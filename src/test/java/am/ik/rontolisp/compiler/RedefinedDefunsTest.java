package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.PackedSpellings;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Which top-level {@code defun}s a program can write while it runs, and what each
 * definition becomes: a program's literal write moves the definition to the run-time
 * function namespace, a write by a name it cannot read gives the definition a cell.
 */
class RedefinedDefunsTest {

	private static String names(String source) {
		return String.join(" ", names(LispReader.readAllFromString(source)));
	}

	private static Set<String> names(List<LispVal> program) {
		return RedefinedDefuns.names(SymbolCensus.apart(program));
	}

	private static boolean computed(String source) {
		return RedefinedDefuns.writesComputedNames(LispReader.readAllFromString(source));
	}

	private static String celled(String source, Map<String, String> dispatchers) {
		List<LispVal> program = LispReader.readAllFromString(source);
		return String.join(" ", RedefinedDefuns.celledDefuns(program, names(program),
				RedefinedDefuns.writesComputedNames(program) || source.contains("(eval "), dispatchers));
	}

	private static List<LispVal> rewrite(List<LispVal> program, Set<String> celled, Map<String, String> dispatchers) {
		return RedefinedDefuns.rewrite(program, names(program), celled, dispatchers, name -> false);
	}

	private static String rewritten(String source, Set<String> celled) {
		return printed(rewrite(LispReader.readAllFromString(source), celled, Map.of()));
	}

	private static String printed(List<LispVal> program) {
		return String.join(" ", program.stream().map(LispVal::print).toList());
	}

	@Test
	void aLiteralWriteNamesTheDefinition() {
		assertThat(names("(defun f ()) (setf (fdefinition 'f) #'car)")).isEqualTo("F");
		assertThat(names("(defun f ()) (print (setf (symbol-function 'f) #'car))")).isEqualTo("F");
		assertThat(names("(defun f ()) (compile 'f '(lambda ()))")).isEqualTo("F");
		assertThat(names("(defun f ()) (fmakunbound 'f)")).isEqualTo("F");
		assertThat(names("(psetf (fdefinition 'f) #'car) (rotatef (symbol-function 'g) (fdefinition 'h))"))
			.isEqualTo("F G H");
		// A (setf name) list is its writer's name.
		assertThat(names("(compile '(setf f) #'car)")).isEqualTo("%setf-F");
		// Without a definition compile installs nothing, nor does a computed name say
		// which, and quoted data writes nothing.
		assertThat(names("(defun f ()) (compile 'f) (compile 'f nil) (let ((n 'f)) (setf (fdefinition n) #'car))"
				+ " (print '(setf (fdefinition 'f) 1))"))
			.isEmpty();
		// The program's own compile is no write, and retiring needs a definition: a
		// defun's, or a generic function's, which a later definition binds again.
		assertThat(names("(defun compile (a b) a) (defun f ()) (compile 'f 1)")).isEmpty();
		assertThat(names("(fmakunbound 'g)")).isEmpty();
		assertThat(names("(defmethod g (x) x) (fmakunbound 'g)")).isEqualTo("G");
		assertThat(names("(defgeneric g (x)) (fmakunbound 'g)")).isEqualTo("G");
		assertThat(names("(defmethod g (x) x) (setf (fdefinition 'g) #'car)")).isEqualTo("G");
		// trace puts a wrapper in the definition's place; a parameter of that name calls
		// nothing.
		assertThat(names("(defun f ()) (print (trace f (setf g)))")).isEqualTo("F %setf-G");
		assertThat(names("(defun x ()) (defun f (trace x) (funcall trace x)) (print '(trace x))")).isEmpty();
	}

	@Test
	void aWriteByANameTheCompileCannotReadIsFoundInEachOperator() {
		assertThat(computed("(setf (fdefinition n) #'car)")).isTrue();
		assertThat(computed("(defun f (n) (print (setf (symbol-function n) #'car)))")).isTrue();
		assertThat(computed("(psetf (fdefinition a) #'car)")).isTrue();
		assertThat(computed("(rotatef (fdefinition a) (fdefinition 'b))")).isTrue();
		assertThat(computed("(shiftf (symbol-function a) #'car)")).isTrue();
		assertThat(computed("(fmakunbound n)")).isTrue();
		assertThat(computed("(mapc #'fmakunbound '(a))")).isTrue();
		assertThat(computed("(funcall 'fmakunbound 'a)")).isTrue();
		assertThat(computed("(setf (fdefinition 'f) #'car) (rotatef (fdefinition 'f) (symbol-function 'g))"
				+ " (fmakunbound 'f) (fmakunbound '(setf f)) (setf (fdefinition '(setf f)) #'car)"
				+ " (print '(setf (fdefinition x) 1)) (setf x 1) (setf (car x) 1)"))
			.isFalse();
	}

	@Test
	void aCellGoesToTheDefinitionsARunTimeNameCanReach() {
		// Nothing written by a run-time name, nothing with a cell.
		assertThat(celled("(defun a ()) (setf (fdefinition 'b) #'a)", Map.of())).isEmpty();
		// What a value of the program spells, and beside a symbol builder a string.
		assertThat(celled("(defun a ()) (defun b ()) (defun c ()) (defun w (n) (fmakunbound n)) (w 'a)", Map.of()))
			.isEqualTo("A");
		assertThat(celled("(defun a ()) (defun b ()) (fmakunbound (intern \"B\"))", Map.of())).isEqualTo("B");
		assertThat(celled("(defun a ()) (defun b ()) (fmakunbound \"B\")", Map.of())).isEmpty();
		// Every function where data can name one: not what only the compiler names, nor
		// a name a literal write moved to the namespace. An internal name needs spelling.
		assertThat(celled("(defun a ()) (defun %b ()) (defun %g--m1 ()) (defun %c ()) (defun d ())"
				+ " (setf (fdefinition 'd) #'a) (print '%c) (eval 1)", Map.of()))
			.isEqualTo("A %C");
		// A package walk names what its table lists.
		String table = PackedSpellings.pack(List.of(new LispSymbol("A"), new LispSymbol("P::%B")));
		assertThat(celled("(defvar %baked-packages% '((\"P\" \"" + table + "\"))) (defun %split-packed (s) s)"
				+ " (defun a ()) (defun p::%b ()) (defun c ()) (fmakunbound n)", Map.of()))
			.isEqualTo("A P::%B");
		// A writer's name counts as the function it is, not as an internal one.
		assertThat(celled("(defun |%setf-A| (v)) (eval 1)", Map.of())).isEqualTo("%setf-A");
		// A generic on a lowered built-in is written through its dispatcher's cell, by
		// a literal write too.
		Map<String, String> dispatchers = Map.of("LENGTH", "%D");
		assertThat(celled("(defun %d (x)) (setf (symbol-function 'length) #'car)", dispatchers)).isEqualTo("%D");
		assertThat(celled("(defun %d (x)) (print 1)", dispatchers)).isEmpty();
		assertThat(celled("(defun %d (x)) (eval 1)", dispatchers)).isEqualTo("%D");
	}

	@Test
	void eachDefinitionTakesEffectWhereItStood() {
		// A literal write: each definition installs its own function.
		assertThat(rewritten("(defun f () 1) (f) (defun f () 2) (fmakunbound 'f)", Set.of()))
			.isEqualTo("(DEFUN |%F--def1| NIL 1) (%SET-SYMBOL-FUNCTION 'F #'|%F--def1|) (F)"
					+ " (DEFUN |%F--def2| NIL 2) (%SET-SYMBOL-FUNCTION 'F #'|%F--def2|)"
					+ " (FMAKUNBOUND 'F) (DEFUN F (&REST %SFW-ARGS) (APPLY (%FENV-FUNCTION 'F) %SFW-ARGS))");
		// With a cell: the compiled definition answers again from there, once a form that
		// can have written the name ran.
		assertThat(rewritten("(defun f () 1) (f) (defun f () 2) (f)", Set.of("F")))
			.isEqualTo("(DEFUN F NIL 1) (F) (DEFUN F NIL 2) (%RESTORE-COMPILED-DEFINITION 'F) (F)");
		// Definitions with nothing that runs or reads a function between them do so
		// together, behind the last of them.
		assertThat(List.of("(defvar *v*)", "(defparameter *v* '(f g))", "(setq *v* *package*)", "(declaim (inline g))",
				"(defvar *v* (make-hash-table :test 'equal))", "(push :v *features*)", "(setq *v* (lambda () (g)))",
				"(if (eq *terminal-io* t) (setq *terminal-io* nil) nil)", "#'car"))
			.allSatisfy(quiet -> {
				String between = printed(LispReader.readAllFromString(quiet));
				assertThat(rewritten(quiet + " (defun g () 1) (f) (defun f () 2) (defun g () 3) " + quiet
						+ " (defun f () 4) " + quiet, Set.of("F", "G")))
					.isEqualTo(between + " (DEFUN G NIL 1) (F) (DEFUN F NIL 2) (DEFUN G NIL 3) " + between
							+ " (DEFUN F NIL 4) (%RESTORE-COMPILED-DEFINITION 'F 'G) " + between);
			});
		assertThat(List.of("(g)", "*v*", "(defvar *v* (g))", "(setq *v* #'g)", "(setq *v* 1 *w* (g))",
				"(push (g) *features*)", "(make-array (g))", "(rontolisp:wasm-export 'h)"))
			.allSatisfy(running -> {
				String between = printed(LispReader.readAllFromString(running));
				assertThat(rewritten(running + " (defun f () 1) " + running + " (defun g () 2)", Set.of("F", "G")))
					.isEqualTo(between + " (DEFUN F NIL 1) (%RESTORE-COMPILED-DEFINITION 'F) " + between
							+ " (DEFUN G NIL 2) (%RESTORE-COMPILED-DEFINITION 'G)");
			});
		// A later definition of a generic function binds the name again, wherever a
		// write can have put it; with neither its mark goes.
		String generic = "(defun g (x) x) (%generic-defined-again \"G\")";
		assertThat(rewritten(generic + " (fmakunbound 'g)", Set.of()))
			.isEqualTo("(DEFUN |%G--def1| (X) X) (%SET-SYMBOL-FUNCTION 'G #'|%G--def1|)"
					+ " (%SET-SYMBOL-FUNCTION 'G #'|%G--def1|) (FMAKUNBOUND 'G)"
					+ " (DEFUN G (&REST %SFW-ARGS) (APPLY (%FENV-FUNCTION 'G) %SFW-ARGS))");
		assertThat(rewritten("(g 1) " + generic + " (g 2) (%generic-defined-again \"G\")", Set.of("G"))).isEqualTo(
				"(G 1) (DEFUN G (X) X) (%RESTORE-COMPILED-DEFINITION 'G) (G 2)" + " (%RESTORE-COMPILED-DEFINITION 'G)");
		assertThat(rewritten(generic, Set.of())).isEqualTo("(DEFUN G (X) X)");
		// A generic on a lowered built-in restores by the name a write spells.
		List<LispVal> shadowed = LispReader
			.readAllFromString("(f) (defun %d (x) x) (%generic-defined-again \"LENGTH\")");
		assertThat(printed(rewrite(shadowed, Set.of("%D"), Map.of("LENGTH", "%D"))))
			.isEqualTo("(F) (DEFUN %D (X) X) (%RESTORE-COMPILED-DEFINITION 'LENGTH)");
		// A name holding a generic function metaobject keeps it across a definition,
		// which it cannot hold ahead of the table of them.
		List<LispVal> metaobjects = LispReader
			.readAllFromString("(f) (defun g (x) x) (defvar %gf-metaobjects% nil) (defun g (x) x)");
		assertThat(printed(RedefinedDefuns.rewrite(metaobjects, Set.of(), Set.of("G"), Map.of(), name -> true)))
			.isEqualTo("(F) (DEFUN G (X) X) (%RESTORE-COMPILED-DEFINITION 'G) (DEFVAR %GF-METAOBJECTS% NIL)"
					+ " (DEFUN G (X) X) (IF (%GF-INSTALLED-P 'G) NIL (%RESTORE-COMPILED-DEFINITION 'G))");
	}

	@Test
	void aNameWithNoDefunStaysAsItIs() {
		List<LispVal> program = LispReader.readAllFromString("(print 1) (setf (fdefinition 'f) #'car)");
		assertThat(rewrite(program, Set.of(), Map.of())).isSameAs(program);
		// A forwarder is that home already.
		List<LispVal> forwarded = new ArrayList<>(program);
		forwarded.addAll(LispMacroExpander.symbolFunctionForwarderDefuns(List.of("F")));
		assertThat(rewrite(forwarded, Set.of(), Map.of())).isSameAs(forwarded);
	}

	@Test
	void anExportedDefinitionIsRefused() {
		List<LispVal> program = LispReader
			.readAllFromString("(defun f (x) x) (rontolisp:wasm-export 'f) (setf (fdefinition 'f) #'car)");
		assertThatThrownBy(() -> rewrite(program, Set.of(), Map.of())).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("exported")
			.hasMessageContaining("replaced by name");
	}

}
