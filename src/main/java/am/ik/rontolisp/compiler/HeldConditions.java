package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.ChangedVariables;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * Marks the datum of an {@code error}, a {@code signal} or a {@code cerror} that is the
 * condition a handler was called with, as the runtime's own Lisp marks one it holds
 * ({@link LispNames#CONDITION_TYPE_INTERNAL}): the variable of a {@code handler-case}
 * clause, or of a {@code handler-bind} handler written as a {@code lambda}, that is
 * lexical and that no form of the body assigns or binds again. The signal is then one of
 * a condition, where any other computed datum takes a dispatch over all it can designate.
 * A {@code warn} asks which condition its datum is, so it is none of the three.
 */
public final class HeldConditions {

	private static final LispSymbol CONDITION = new LispSymbol(LispNames.CONDITION_TYPE_INTERNAL_QUALIFIED);

	private HeldConditions() {
	}

	/**
	 * Marks the held conditions of a program.
	 * @param program the resolved top-level forms
	 * @return the forms, the program itself when none signals a condition it holds
	 */
	public static List<LispVal> process(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		if (!census.holds(LispNames.HANDLER_CASE) && !census.holds(LispNames.HANDLER_BIND)) {
			return program;
		}
		Marker outside = new Marker(new Specials(program), Set.of());
		return census.rewrite(program, form -> CallSiteWalk.walk(form, outside), LispNames.HANDLER_CASE,
				LispNames.HANDLER_BIND);
	}

	/** The program's special variables, collected once a signal asks. */
	private static final class Specials {

		private final List<LispVal> program;

		private @Nullable Set<String> names;

		private Specials(List<LispVal> program) {
			this.program = program;
		}

		private boolean contains(String name) {
			if (this.names == null) {
				this.names = SpecialVarCollector.collect(this.program);
			}
			return this.names.contains(name);
		}

	}

	/**
	 * @param specials the program's special variables, which any function may assign
	 * @param held the variables no form in view gives another value than a condition
	 */
	private record Marker(Specials specials, Set<String> held) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			return switch (head.name()) {
				case LispNames.HANDLER_CASE -> handlerCase(form);
				case LispNames.HANDLER_BIND -> handlerBind(form);
				case LispNames.ERROR, LispNames.SIGNAL -> signal(form, 1);
				case LispNames.CERROR -> signal(form, 2);
				default -> null;
			};
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

		private @Nullable LispVal signal(LispCons form, int datum) {
			List<LispVal> parts = form.toList();
			if (parts.size() != datum + 1 || !(parts.get(datum) instanceof LispSymbol variable)
					|| !this.held.contains(variable.name()) || this.specials.contains(variable.name())) {
				return null;
			}
			parts.set(datum, list(new LispSymbol(LispNames.THE), CONDITION, variable));
			return rebuilt(form, LispCons.rebuiltList(form, parts));
		}

		// (handler-case form (type (variable) form...)...)
		private LispVal handlerCase(LispCons form) {
			List<LispVal> parts = form.toList();
			for (int i = 1; i < parts.size(); i++) {
				LispVal part = parts.get(i);
				if (i == 1) {
					parts.set(i, CallSiteWalk.walk(part, this));
				}
				else if (part instanceof LispCons clause && clause.isProperList()
						&& clause.cdr() instanceof LispCons function) {
					// The values of the form are what :no-error is called with.
					boolean values = clause.car() instanceof LispSymbol type && ":NO-ERROR".equals(type.name());
					LispVal walked = function(function, values ? this : holding(function));
					parts.set(i, walked == function ? clause
							: rebuilt(clause, LispCons.rebuilt(clause, clause.car(), walked)));
				}
			}
			LispVal walked = LispCons.rebuiltList(form, parts);
			return walked == form ? form : rebuilt(form, walked);
		}

		// (handler-bind ((type handler)...) form...)
		private LispVal handlerBind(LispCons form) {
			List<LispVal> parts = form.toList();
			if (parts.size() > 1 && parts.get(1) instanceof LispCons bindings && bindings.isProperList()) {
				List<LispVal> handlers = bindings.toList();
				handlers.replaceAll(binding -> binding instanceof LispCons pair && pair.isProperList()
						&& pair.cdr() instanceof LispCons handler ? binding(pair, handler) : binding);
				parts.set(1, LispCons.rebuiltList(bindings, handlers));
			}
			for (int i = 2; i < parts.size(); i++) {
				parts.set(i, CallSiteWalk.walk(parts.get(i), this));
			}
			LispVal walked = LispCons.rebuiltList(form, parts);
			return walked == form ? form : rebuilt(form, walked);
		}

		private LispVal binding(LispCons binding, LispCons handler) {
			LispVal walked = handler(handler.car());
			return walked == handler.car() ? binding
					: rebuilt(binding, LispCons.rebuilt(binding, binding.car(), new LispCons(walked, handler.cdr())));
		}

		private LispVal handler(LispVal handler) {
			if (handler instanceof LispCons cons && cons.car() instanceof LispSymbol head && cons.isProperList()
					&& cons.cdr() instanceof LispCons rest) {
				if (LispNames.FUNCTION.equals(head.name()) && rest.cdr() instanceof LispNil) {
					LispVal walked = handler(rest.car());
					return walked == rest.car() ? handler : rebuilt(cons, list(head, walked));
				}
				if (LispNames.LAMBDA.equals(head.name())) {
					return CallSiteWalk.lambda(cons, holding(rest));
				}
			}
			return CallSiteWalk.walk(handler, this);
		}

		/** Inside a function of a condition: {@code (lambda-list form...)}. */
		private Marker holding(LispCons function) {
			if (!(function.car() instanceof LispCons parameters) || !(parameters.cdr() instanceof LispNil)
					|| !(parameters.car() instanceof LispSymbol variable) || variable.isLambdaListKeyword()) {
				return this;
			}
			List<LispVal> parts = function.toList();
			if (ChangedVariables.in(List.of(), parts.subList(1, parts.size())).contains(variable.name())) {
				return this;
			}
			Set<String> names = new HashSet<>(this.held);
			names.add(variable.name());
			return new Marker(this.specials, names);
		}

		private static LispVal function(LispCons function, Marker body) {
			List<LispVal> parts = function.toList();
			List<LispVal> walked = new ArrayList<>(parts);
			for (int i = 1; i < parts.size(); i++) {
				walked.set(i, CallSiteWalk.walk(parts.get(i), body));
			}
			return LispCons.rebuiltList(function, walked);
		}

		private static LispVal list(LispVal... elements) {
			LispVal list = LispNil.INSTANCE;
			for (int i = elements.length - 1; i >= 0; i--) {
				list = new LispCons(elements[i], list);
			}
			return list;
		}

	}

}
