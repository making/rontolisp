package am.ik.rontolisp.clojure;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.ClojureLibrary;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The run-time class-name canon behind the multimethod value arms ({@code clojure.lisp},
 * {@code %clojure-class-kinds}) mirrors the lowering's
 * {@link ClojureValueClasses#kindOfClass(String)} entry for entry, so a run-time class
 * object or designator reads back as the keyword a class spelling stores, and a class
 * spelling lowers to the keyword {@code class} answers for its values.
 * {@code java.lang.Object} stays out of both: the lowering special-cases it to
 * {@code :object}, and the canon tests the full name.
 */
class ClojureDispatchKindsTest {

	@Test
	void theRunTimeCanonMirrorsTheLoweringKinds() {
		Map<String, String> names = new LinkedHashMap<>();
		for (LispVal form : ClojureLibrary.forms()) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head && head.name().equals("DEFVAR")
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
					&& name.name().equals("RONTOLISP::%CLOJURE-CLASS-KINDS") && rest.cdr() instanceof LispCons value
					&& value.car() instanceof LispCons quote && quote.car() instanceof LispSymbol quoted
					&& quoted.name().equals("QUOTE") && quote.cdr() instanceof LispCons quotedList) {
				for (LispVal entry : conses(quotedList.car())) {
					LispCons pair = (LispCons) entry;
					names.put(((LispString) pair.car()).value(), ((LispString) pair.cdr()).value());
				}
			}
		}
		assertThat(names).isNotEmpty();
		Map<String, String> expected = new LinkedHashMap<>();
		for (String keyword : ClojureClassBases.KINDS) {
			for (ClojureValueClasses.Kind kind : ClojureValueClasses.keywordKinds(keyword)) {
				if (kind != ClojureValueClasses.Kind.MAP_ENTRY) {
					for (String className : kind.own) {
						expected.put(className, keyword);
					}
				}
			}
		}
		expected.put("clojure.lang.AFunction", "function");
		assertThat(names).containsExactlyInAnyOrderEntriesOf(expected);
		expected
			.forEach((className, keyword) -> assertThat(ClojureValueClasses.kindOfClass(className)).isEqualTo(keyword));
		assertThat(ClojureValueClasses.kindOfClass("java.lang.Object")).isNull();
	}

	private static List<LispVal> conses(LispVal list) {
		List<LispVal> out = new ArrayList<>();
		while (list instanceof LispCons cons) {
			out.add(cons.car());
			list = cons.cdr();
		}
		return out;
	}

}
