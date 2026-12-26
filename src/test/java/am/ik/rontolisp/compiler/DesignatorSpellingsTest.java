package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Set;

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
		// The program's own, the documented ones, and those the eval runtime calls.
		assertThat(List.of("FN", "%FN", "PKG::%FN", "CAR", "RONTOLISP:JSON-PARSE", "%EVAL-EXPANSION"))
			.allMatch(name -> DesignatorSpellings.arrivesUnspelled(name, Set.of()));
		// The bundled Lisp's own, and what a defmethod becomes.
		assertThat(List.of("%SUBTYPEP-RUNTIME", "RONTOLISP::%JSON-PARSE", "%FN--m0", "PKG::%FN--m12"))
			.noneMatch(name -> DesignatorSpellings.arrivesUnspelled(name, Set.of()));
		// A function the program defines in a built-in package, which its source writes.
		Set<String> written = RuntimeNameProducers.writtenInternals(LispReader
			.readAllFromString("(defun rontolisp::%mine (x) x) (in-package :rontolisp) (defun %own () #(%held))"));
		assertThat(written).containsExactlyInAnyOrder("%MINE", "%OWN", "%HELD");
		assertThat(DesignatorSpellings.arrivesUnspelled("RONTOLISP::%MINE", written)).isTrue();
	}

}
