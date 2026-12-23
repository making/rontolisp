package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SymbolCensusTest {

	private final List<LispVal> program = LispReader.readAllFromString("""
			(defun f (x) (cl:open x '(a (quoted) . tail)))
			alone
			#(inside)
			""");

	@AfterEach
	void forget() {
		SymbolCensus.forget();
	}

	@Test
	void aNameIsFoundWhereAWalkForItFindsIt() {
		// The question of each guard is what the walk behind it would match: an operator
		// is some cons's car, quoted or not, under its package or by its bare name; a
		// walk through a dotted list's end, or over the forms themselves, sees more than
		// cars.
		SymbolCensus census = SymbolCensus.of(this.program);
		assertThat(List.of("DEFUN", "X", "CL:OPEN", "QUOTED")).allMatch(census::lists).allMatch(census::holds);
		assertThat(List.of("TAIL", "ALONE")).noneMatch(census::lists).allMatch(census::holds);
		assertThat(List.of("OPEN", "INSIDE", "ABSENT")).noneMatch(census::holds);
		assertThat(census.listsMember("ABSENT", "OPEN")).isTrue();
		assertThat(census.listsMember("TAIL", "ALONE")).isFalse();
		assertThat(census.holdsMember("ABSENT", "TAIL")).isTrue();
		assertThat(census.holdsPackage("CL")).isTrue();
		assertThat(census.holdsPackage("OPEN")).isFalse();
		assertThat(census.holdsAny(name -> name.startsWith("AL"))).isTrue();
		assertThat(census.holdsAny(name -> name.startsWith("IN"))).isFalse();
		assertThat(census.names()).contains("CL:OPEN", "TAIL", "ALONE").doesNotContain("OPEN", "INSIDE");
		assertThat(census.literals()).containsExactly(this.program.get(2));
		// what a walk for an operator has to read, from a form on
		assertThat(census.formsHolding(0, "OPEN", "ALONE")).containsExactly(this.program.get(0), this.program.get(1));
		assertThat(census.formsHolding(1, "OPEN", "ALONE")).containsExactly(this.program.get(1));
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
			assertThat(after.literals()).containsExactlyInAnyOrderElementsOf(own.literals());
			for (String name : List.of("DEFUN", "OPEN", "TAIL", "ALONE", "X", "ADDED", "DEFVAR")) {
				assertThat(after.lists(name)).as(name).isEqualTo(own.lists(name));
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
