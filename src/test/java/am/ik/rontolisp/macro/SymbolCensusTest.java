package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SymbolCensusTest {

	private final List<LispVal> program = LispReader.readAllFromString("""
			(defun f (x) (cl:open x '(a (quoted) . tail)))
			alone
			#(inside #(deeper) #S(thing :name (slot)))
			""");

	@AfterEach
	void forget() {
		SymbolCensus.forget();
	}

	@Test
	void aNameIsFoundWhereAWalkForItFindsIt() {
		// Quoted or not, under its package or by its bare name: a list's element, a
		// dotted list's end, a form of its own, a vector's element, a structure's slot
		// and the type a structure literal names.
		SymbolCensus census = SymbolCensus.of(this.program);
		assertThat(List.of("DEFUN", "X", "CL:OPEN", "QUOTED", "TAIL", "ALONE", "INSIDE", "DEEPER", "THING", "SLOT"))
			.allMatch(census::holds);
		assertThat(List.of("OPEN", "ABSENT")).noneMatch(census::holds);
		assertThat(census.holdsMember("ABSENT", "OPEN")).isTrue();
		assertThat(census.holdsMember("ABSENT", "INSIDE")).isTrue();
		assertThat(census.holdsMember("ABSENT")).isFalse();
		assertThat(census.holdsPackage("CL")).isTrue();
		assertThat(census.holdsPackage("OPEN")).isFalse();
		assertThat(census.holdsAny(name -> name.startsWith("IN"))).isTrue();
		assertThat(census.holdsAny(name -> name.startsWith("AB"))).isFalse();
		assertThat(census.names()).contains("CL:OPEN", "TAIL", "ALONE", "DEEPER").doesNotContain("OPEN");
		// what a walk for an operator has to read, from a form on
		assertThat(census.formsHolding(0, "OPEN", "ALONE")).containsExactly(this.program.get(0), this.program.get(1));
		assertThat(census.formsHolding(1, "OPEN", "ALONE")).containsExactly(this.program.get(1));
		// a walk of those alone, which no other form may pass
		assertThat(census.anyHolding(form -> form instanceof LispSymbol, "OPEN", "ALONE")).isTrue();
		assertThat(census.anyHolding(form -> false, "OPEN")).isFalse();
		assertThatThrownBy(() -> census.anyHolding(form -> form instanceof LispSymbol, "OPEN"))
			.isInstanceOf(AssertionError.class);
		LispVal passed = new LispSymbol("PASSED");
		assertThat(census.rewrite(this.program, form -> passed, "OPEN")).containsExactly(passed, this.program.get(1),
				this.program.get(2));
	}

	@Test
	void theCensusOfAPassesProgramAnswersAsOneOfItsOwn() {
		SymbolCensus census = SymbolCensus.of(this.program);
		assertThat(SymbolCensus.of(new ArrayList<>(this.program))).isSameAs(census);
		// Forms a pass put in front, made anew, left out, moved, or has twice.
		LispVal added = LispReader.readAllFromString("(defvar *v* '(x . added))").getFirst();
		LispVal open = this.program.get(0);
		LispVal alone = this.program.get(1);
		LispVal inside = this.program.get(2);
		for (List<LispVal> passed : List.of(List.of(added, open, alone, inside), List.of(open, added, inside),
				List.of(inside, added, open, added, open), List.of(alone), List.<LispVal>of(), this.program)) {
			SymbolCensus after = SymbolCensus.of(passed);
			SymbolCensus own = new SymbolCensus();
			own.add(passed);
			assertThat(after.forms()).isEqualTo(passed);
			assertThat(after.names()).isEqualTo(own.names());
			for (String name : List.of("DEFUN", "OPEN", "TAIL", "ALONE", "X", "ADDED", "DEFVAR", "SLOT")) {
				assertThat(after.holds(name)).as(name).isEqualTo(own.holds(name));
				assertThat(after.holdsMember(name)).as(name).isEqualTo(own.holdsMember(name));
				assertThat(after.formsHolding(0, name)).as(name).isEqualTo(own.formsHolding(0, name));
			}
			assertThat(after.holdsPackage("CL")).isEqualTo(own.holdsPackage("CL"));
		}
		// One that starts from a program's census and grows holds what was added to it.
		SymbolCensus growing = new SymbolCensus(census);
		assertThat(growing.names()).isEmpty();
		growing.add(List.of(alone));
		assertThat(growing.names()).containsExactly("ALONE");
		growing.add(List.of(added, open));
		assertThat(growing.formsHolding(0, "TAIL", "ALONE", "ADDED")).containsExactly(alone, added, open);
		assertThat(growing.holdsPackage("CL")).isTrue();
		assertThat(census.holds("ADDED")).isFalse();
	}

}
