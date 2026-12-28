package am.ik.rontolisp.compiler;

import java.util.HashMap;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.MintedName;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The spellings both backends' funcall-dispatch gate probes. The list is shared for one
 * reason -- a designator that resolves on the JVM and not on WASM is a divergence -- so
 * these assertions are the pin for both.
 */
class DesignatorSpellingsTest {

	@Test
	void withoutASymbolBuilderOnlyTheSymbolSpellingsCount() {
		assertThat(DesignatorSpellings.of("PKG::FN", false)).containsExactly("PKG::FN", "PKG:FN", "FN");
		// No colon: the canonical spelling is the member spelling, and it is listed
		// once.
		assertThat(DesignatorSpellings.of("FN", false)).containsExactly("FN");
	}

	@Test
	void aSymbolBuilderWidensToTheStringAndPackagelessSpellings() {
		// (intern "PKG:FN") answers the internal function's symbol, and (intern
		// "PKG::FN") the exported one's
		assertThat(DesignatorSpellings.of("PKG:FN", true)).containsExactly("PKG:FN", "PKG::FN", "FN", "\"PKG:FN\"",
				"\"PKG::FN\"", "\"FN\"", ":FN", "#:FN");
		assertThat(DesignatorSpellings.of("PKG::FN", true)).containsExactly("PKG::FN", "PKG:FN", "FN", "\"PKG::FN\"",
				"\"PKG:FN\"", "\"FN\"", ":FN", "#:FN");
	}

	@Test
	void aQualifiedNameIsAskedForWithEitherNumberOfColons() {
		for (String name : List.of("PKG::FN", "PKG:FN", "%setf-PKG::FN")) {
			assertThat(DesignatorSpellings.functionTakesOther(name, Set.of(), true, true, true, Set.of())).isTrue();
			// (intern "FN" pkg) spells the name's own
			assertThat(DesignatorSpellings.functionTakesOther(name, Set.of(), true, true, false, Set.of())).isFalse();
		}
		assertThat(DesignatorSpellings.functionTakesOther("FN", Set.of(), true, false, true, Set.of())).isFalse();
		// a computed designator of a pre-seeded package spells one colon; a % name is the
		// implementation's own, unless the program spells it or its source writes it
		assertThat(DesignatorSpellings.functionTakesOther("RONTOLISP::FN", Set.of(), true, false, false, Set.of()))
			.isTrue();
		assertThat(DesignatorSpellings.functionTakesOther("RONTOLISP::%FN", Set.of(), true, false, true, Set.of()))
			.isFalse();
		assertThat(DesignatorSpellings.functionTakesOther("RONTOLISP::%FN", Set.of(), true, false, true, Set.of("%FN")))
			.isTrue();
		assertThat(DesignatorSpellings.functionTakesOther("RONTOLISP::%FN", Set.of("\"%FN\""), true, false, false,
				Set.of()))
			.isTrue();
		assertThat(
				DesignatorSpellings.functionTakesOther("RONTOLISP:FN", Set.of("\"FN\""), true, false, true, Set.of()))
			.isFalse();
		assertThat(DesignatorSpellings.functionTakesOther("RONTOLISP:FN", Set.of("\"RONTOLISP::FN\""), true, false,
				true, Set.of()))
			.isTrue();
	}

	@Test
	void aNameArrivesAsAStringSpellsItWhereNoPackageIsGiven() {
		assertThat(List.of("(intern s)", "(defun f (s) (find-symbol s))", "(intern \"PKG:FN\")",
				"(mapcar #'intern (names))", "(eval (form))"))
			.allMatch(form -> RuntimeNameProducers.anyNameAsGiven(LispReader.readAllFromString(form)));
		assertThat(List.of("(intern s :pkg)", "(find-symbol (string s) p)", "(intern \"FN\")", "(read-from-string s)",
				"(defun gentemp () (intern s))"))
			.noneMatch(form -> RuntimeNameProducers.anyNameAsGiven(LispReader.readAllFromString(form)));
	}

	@Test
	void aSymbolIsAskedForAsAFunctionsNameIs() {
		assertThat(List.of("PKG::*VAR*", "PKG:*VAR*", "RONTOLISP::*VAR*", "RONTOLISP::%VAR"))
			.allMatch(name -> DesignatorSpellings.symbolTakesOther(name, Set.of("\"*VAR*\"", ":%VAR"), true));
		assertThat(DesignatorSpellings.symbolTakesOther("RONTOLISP:*VAR*", Set.of("\"RONTOLISP::*VAR*\""), true))
			.isTrue();
		assertThat(DesignatorSpellings.symbolTakesOther("RONTOLISP::*VAR*", Set.of("#:*VAR*"), false)).isTrue();
		assertThat(DesignatorSpellings.symbolTakesOther("PKG::*VAR*", Set.of("\"*VAR*\""), false)).isFalse();
		// not a symbol of a package, or one only the implementation spells
		assertThat(List.of("VAR", ":VAR", "#:VAR", "\"PKG::VAR\"", "%class-PKG::VAR", "%struct-PKG::VAR",
				"%setf-PKG::VAR", "RONTOLISP::%FN", "RONTOLISP:*VAR*"))
			.noneMatch(name -> DesignatorSpellings.symbolTakesOther(name, Set.of("\"*VAR*\"", "RONTOLISP::%FN"), true));
	}

	@Test
	void theUninternedSpellingArmsTheName() {
		// (uiop:symbol-call '#:pkg '#:fn ...) -- dexador's spelling -- reaches the
		// function through (string '#:FN), exactly as the keyword one does, so it has
		// to probe the same way. Before this, the '#: form compiled and
		// then died undefined at run time.
		assertThat(DesignatorSpellings.matched("PKG:FN", Set.of("#:FN"), true, false)).isEqualTo("#:FN");
		assertThat(DesignatorSpellings.anySpelled("PKG:FN", Set.of("#:FN"), false, false)).isFalse();
	}

	@Test
	void aSetfFunctionIsArmedByItsPlaceWhereTheProgramBuildsSetfNames() {
		// (fdefinition (list 'setf 'fn)) reaches %setf-FN through the spelled place,
		// and only in a program that maps such a list at run time.
		assertThat(DesignatorSpellings.matched("%setf-PKG::FN", Set.of("PKG::FN"), false, true)).isEqualTo("PKG::FN");
		assertThat(DesignatorSpellings.matched("%setf-FN", Set.of("\"FN\""), true, true)).isEqualTo("\"FN\"");
		assertThat(DesignatorSpellings.anySpelled("%setf-FN", Set.of("FN"), false, false)).isFalse();
		assertThat(DesignatorSpellings.anySpelled("FN", Set.of("SETF"), false, true)).isFalse();
	}

	@Test
	void anUnspelledNameIsNotArmed() {
		assertThat(DesignatorSpellings.anySpelled("PKG:FN", Set.of("OTHER", ":OTHER", "#:OTHER"), true, false))
			.isFalse();
		assertThat(DesignatorSpellings.matched("PKG:FN", Set.of(), true, false)).isNull();
	}

	@Test
	void aProgramThatReadsNamesAsksForTheFunctionsItIsToldOf() {
		// The program's own and the documented ones. The reader upcases what a program
		// writes, so none of these is the compiler's.
		assertThat(
				List.of("FN", "%FN", "PKG::%FN", "%MAKE-FN", "PKG::%FN--M0", "%FN--NEW", "CAR", "RONTOLISP:JSON-PARSE"))
			.allMatch(name -> DesignatorSpellings.arrivesUnspelled(name, Set.of()));
		// The bundled Lisp's own, those the eval runtime calls among them.
		assertThat(List.of("%SUBTYPEP-RUNTIME", "RONTOLISP::%JSON-PARSE", "%RD-FIRST-E", "%EVAL-EXPANSION"))
			.noneMatch(name -> DesignatorSpellings.arrivesUnspelled(name, Set.of()));
		// What the compiler makes of a name: a method's body, a class's constructor, the
		// parts of a shared dispatch. A report calls each by the name it was made of.
		for (MintedName kind : MintedName.values()) {
			for (String owner : List.of("FN", "%FN", "PKG:FN", "PKG::FN", "PKG::%FN", "%setf-PKG:FN")) {
				for (String name : List.of(kind.of(owner), kind.of(owner, 12), kind.of(owner, "3-1"))) {
					assertThat(DesignatorSpellings.arrivesUnspelled(name, Set.of())).as(name).isFalse();
					assertThat(kind.ownerOf(name)).as(name).isEqualTo(owner);
				}
			}
		}
		assertThat(List.of(MintedName.METHOD.of("PKG:FN", 0), MintedName.CONSTRUCTOR.of("FN")))
			.containsExactly("PKG:%FN--m0", "%FN--new");
		// So a program's definitions add the functions they name to its own, whatever
		// else they expand to.
		List<LispVal> expanded = LispMacroExpander.expandTopLevelDefinitions(LispReader.readAllFromString("""
				(defclass p () ((x :initarg :x :accessor p-x) (s :allocation :class :initform 1 :accessor p-s)))
				(defclass q (p) ((s :allocation :instance :initform 2 :accessor p-s)))
				(define-condition c (error) ((w :initarg :w :reader c-w)))
				(defgeneric area (s) (:method ((s p)) 1))
				(defmethod initialize-instance :after ((s p) &key) s)
				(defun f (n &rest args)
				  (list (ignore-errors (error n)) (signal n) (warn n) (make-condition n)
				        (change-class (apply #'make-instance n args) n) (allocate-instance (find-class n))
				        (slot-value n n) (setf (slot-value n n) 1) (slot-boundp n n) (p-s n)))
				(f (intern "C"))
				"""), new HashMap<>(), new ClosRegistry());
		assertThat(expanded.stream()
			.filter(form -> form instanceof LispCons cons && cons.car() instanceof LispSymbol operator
					&& LispNames.DEFUN.equals(operator.name()))
			.map(defun -> ((LispSymbol) ((LispCons) ((LispCons) defun).cdr()).car()).name())
			.filter(name -> DesignatorSpellings.arrivesUnspelled(name, Set.of()))).containsExactlyInAnyOrder("P-X",
					"%setf-P-X", "P-S", "%setf-P-S", "C-W", "AREA", "F", "INITIALIZE-INSTANCE", "SHARED-INITIALIZE",
					"ALLOCATE-INSTANCE", "FIND-CLASS");
		// A function the program defines in a built-in package, which its source writes.
		Set<String> written = RuntimeNameProducers.writtenInternals(LispReader
			.readAllFromString("(defun rontolisp::%mine (x) x) (in-package :rontolisp) (defun %own () #(%held))"));
		assertThat(written).containsExactlyInAnyOrder("%MINE", "%OWN", "%HELD");
		assertThat(DesignatorSpellings.arrivesUnspelled("RONTOLISP::%MINE", written)).isTrue();
		// One a language that keeps the case of names spells as the compiler would.
		assertThat(DesignatorSpellings.arrivesUnspelled("%fn--new", Set.of("%fn--new"))).isTrue();
	}

}
