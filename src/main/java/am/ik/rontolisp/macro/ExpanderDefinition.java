package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The definition of an expander: a {@code defmacro}, a {@code define-modify-macro}, a
 * {@code define-compiler-macro}, a {@code define-setf-expander}, a long {@code defsetf}
 * or a {@code deftype}. An expander is a function of the environment its definition
 * stands in (CLHS {@code defmacro}, {@code defsetf}, {@code deftype}), so the local
 * functions, the local macros and the symbol macros around it reach its parameters'
 * default forms and its body.
 *
 * @param form the definition
 * @param bodyAt the index of its body's first form, the length of a definition that names
 * a function in the place of one
 * @param variables the names the lambda list binds, and the store variables of a
 * {@code defsetf}
 */
public record ExpanderDefinition(LispCons form, int bodyAt, Set<String> variables) {

	/**
	 * A definition as the one of an expander.
	 * @param form a list
	 * @return the definition, or null when it is none, or has no lambda list
	 */
	public static @Nullable ExpanderDefinition of(LispCons form) {
		if (!(form.car() instanceof LispSymbol definer)) {
			return null;
		}
		int bodyAt = switch (definer.name()) {
			case LispNames.DEFMACRO, LispNames.DEFINE_COMPILER_MACRO, LispNames.DEFINE_SETF_EXPANDER,
					LispNames.DEFTYPE ->
				3;
			// (define-modify-macro name lambda-list function documentation)
			case LispNames.DEFINE_MODIFY_MACRO -> form.properLength();
			// (defsetf name lambda-list (variable...) form...)
			case LispNames.DEFSETF -> 4;
			default -> 0;
		};
		if (bodyAt < 3 || form.properLength() < bodyAt) {
			return null;
		}
		List<LispVal> parts = form.toList();
		if (!(parts.get(2) instanceof LispCons || parts.get(2) instanceof LispNil)) {
			return null;
		}
		Set<String> variables = new HashSet<>();
		LambdaLists.collectDestructured(parts.get(2), variables);
		if (LispNames.DEFSETF.equals(definer.name())) {
			LambdaLists.collectDestructured(parts.get(3), variables);
		}
		return new ExpanderDefinition(form, bodyAt, variables);
	}

	/**
	 * The definition with each form it evaluates replaced.
	 * @param code what a default form or a form of the body becomes
	 * @return the definition, itself when no form changed
	 */
	public LispCons mapCode(UnaryOperator<LispVal> code) {
		List<LispVal> parts = new ArrayList<>(this.form.toList());
		parts.set(2, LambdaLists.mapDefaults(parts.get(2), true, code));
		for (int i = this.bodyAt; i < parts.size(); i++) {
			parts.set(i, code.apply(parts.get(i)));
		}
		return (LispCons) LispCons.rebuiltList(this.form, parts);
	}

}
