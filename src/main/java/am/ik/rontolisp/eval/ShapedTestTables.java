package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.RuntimeNameProducers;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * A program's or a spliced library's own function over {@code #'make-hash-table} of the
 * shape of the prelude's {@code plist-hash-table}: {@code (x... &rest rest)} with
 * {@code rest} standing once in its body, as the last argument of
 * {@code (apply #'make-hash-table rest)}. A call whose initargs are literal goes to a
 * function that writes its test at its own {@code make-hash-table}, so the program holds
 * the tables its calls ask for, not the run time of all four tests
 * ({@link LiteralTestTables}, {@code .kb/hash-tables.md}).
 *
 * <p>
 * All or none, as the prelude's: a computed tail, the function as a value, a name made of
 * a string, another definition of it or a computed {@code :test} elsewhere leaves every
 * shaped function of the program as it is.
 */
final class ShapedTestTables {

	private static final List<String> PRELUDE_MAKERS = List.of(LispNames.PLIST_HASH_TABLE, LispNames.ALIST_HASH_TABLE);

	private ShapedTestTables() {
	}

	/**
	 * A program whose shaped functions were sent.
	 *
	 * @param program the top-level forms
	 * @param resolved the same forms, package-resolved
	 * @param census the census of {@code resolved}
	 */
	record Applied(List<LispVal> program, List<LispVal> resolved, SymbolCensus census) {
	}

	/**
	 * A top-level function of the shape, and what its calls ask of it.
	 */
	private static final class Plan {

		final int index;

		final String name;

		final String member;

		final @Nullable String pkg;

		final int fixed;

		final String rest;

		final LispVal resolvedForm;

		final List<Integer> tests = new ArrayList<>();

		boolean ineligible;

		Plan(int index, String name, String member, @Nullable String pkg, int fixed, String rest,
				LispVal resolvedForm) {
			this.index = index;
			this.name = name;
			this.member = member;
			this.pkg = pkg;
			this.fixed = fixed;
			this.rest = rest;
			this.resolvedForm = resolvedForm;
		}

	}

	/**
	 * Whether any top-level form is a shaped function: the caller tells an absent shape
	 * from a present one that must stay.
	 * @param resolved the resolved program
	 * @return whether one is
	 */
	static boolean any(List<LispVal> resolved) {
		for (LispVal form : resolved) {
			if (parse(-1, form) != null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Sends the calls of the program's shaped functions.
	 * @param program the top-level forms
	 * @param resolved the same forms, package-resolved
	 * @param census the census of {@code resolved}
	 * @return the program with its functions sent, or null where a shaped function
	 * matches and the all-or-none rules keep the program as it is
	 */
	static @Nullable Applied send(List<LispVal> program, List<LispVal> resolved, SymbolCensus census) {
		if (program.size() != resolved.size()) {
			return null;
		}
		List<Plan> plans = find(resolved);
		if (plans.isEmpty()) {
			return null;
		}
		if (!eligible(program, resolved, census, plans)) {
			return null;
		}
		Applied applied = apply(program, resolved, census, plans);
		if (applied == null) {
			return null;
		}
		return applied;
	}

	private static List<Plan> find(List<LispVal> resolved) {
		List<Plan> plans = new ArrayList<>();
		Map<String, Integer> definitions = new HashMap<>();
		for (LispVal form : resolved) {
			String name = defunName(form);
			if (name != null) {
				definitions.merge(name, 1, Integer::sum);
			}
		}
		for (int i = 0; i < resolved.size(); i++) {
			Plan plan = parse(i, resolved.get(i));
			if (plan != null) {
				if (definitions.getOrDefault(plan.name, 0) > 1) {
					plan.ineligible = true;
				}
				plans.add(plan);
			}
		}
		return plans;
	}

	private static @Nullable Plan parse(int index, LispVal resolvedForm) {
		if (!(resolvedForm instanceof LispCons cons) || !cons.isProperList() || cons.properLength() < 3) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		if (!(parts.get(0) instanceof LispSymbol op) || !"DEFUN".equals(standardName(op))) {
			return null;
		}
		if (!(parts.get(1) instanceof LispSymbol name) || !(parts.get(2) instanceof LispCons lambdaCons)
				|| !lambdaCons.isProperList()) {
			return null;
		}
		List<LispVal> lambda = lambdaCons.toList();
		if (lambda.size() < 2) {
			return null;
		}
		if (!(lambda.get(lambda.size() - 2) instanceof LispSymbol keyword)
				|| !"&REST".equals(keyword.unqualifiedName())) {
			return null;
		}
		if (!(lambda.get(lambda.size() - 1) instanceof LispSymbol rest) || rest.name().startsWith("&")) {
			return null;
		}
		for (int i = 0; i < lambda.size() - 2; i++) {
			if (!(lambda.get(i) instanceof LispSymbol parameter) || parameter.name().startsWith("&")) {
				return null;
			}
		}
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name.name());
		String member = qualified == null ? name.name() : qualified.member();
		String pkg = qualified == null ? null : qualified.pkg();
		if (LispNames.RONTOLISP_PKG.equals(pkg) && PRELUDE_MAKERS.contains(member)) {
			return null;
		}
		List<LispVal> body = parts.subList(3, parts.size());
		if (body.isEmpty() || occurrences(body, rest.name()) != 1) {
			return null;
		}
		if (findApply(body, rest.name()) == null) {
			return null;
		}
		return new Plan(index, name.name(), member, pkg, lambda.size() - 2, rest.name(), resolvedForm);
	}

	private static @Nullable String defunName(LispVal form) {
		return form instanceof LispCons cons && cons.isProperList() && cons.car() instanceof LispSymbol op
				&& "DEFUN".equals(standardName(op)) && cons.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name ? name.name() : null;
	}

	private static boolean eligible(List<LispVal> program, List<LispVal> resolved, SymbolCensus census,
			List<Plan> plans) {
		Map<String, Plan> byName = new HashMap<>();
		Set<String> members = new HashSet<>();
		for (Plan plan : plans) {
			byName.put(plan.name, plan);
			members.add(plan.member);
		}
		// A computed :test outside a shaped function keeps the helper, and a shaped
		// function with another one of its own stays as it is too.
		java.util.BitSet shapedForms = new java.util.BitSet(resolved.size());
		for (Plan plan : plans) {
			shapedForms.set(plan.index);
		}
		for (int i = 0; i < resolved.size(); i++) {
			LispVal form = resolved.get(i);
			if (shapedForms.get(i)) {
				continue;
			}
			if (LispMacroExpander.mayMakeHashTableWithComputedTest(List.of(form))) {
				return false;
			}
		}
		// Literal tails, in the walk's order.
		CallSiteWalk.Rewriter decide = new CallSiteWalk.Rewriter() {
			@Override
			public @Nullable LispVal call(LispCons form, LispSymbol head) {
				Plan plan = planOf(head, byName, plans);
				if (plan == null) {
					return null;
				}
				if (!(form.cdr() instanceof LispCons arguments) || !arguments.isProperList()) {
					plan.ineligible = true;
					return null;
				}
				List<LispVal> args = arguments.toList();
				if (args.size() < plan.fixed) {
					plan.ineligible = true;
					return null;
				}
				LispVal tail = list(args.subList(plan.fixed, args.size()));
				int test = LiteralTestTables.literalTailTest(tail);
				if (test < 0) {
					plan.ineligible = true;
				}
				else {
					plan.tests.add(test);
				}
				return null;
			}
		};
		java.util.BitSet places = census.placesHolding(members.toArray(String[]::new));
		for (int i = places.nextSetBit(0); i >= 0; i = places.nextSetBit(i + 1)) {
			CallSiteWalk.walk(resolved.get(i), decide);
		}
		for (Plan plan : plans) {
			if (plan.ineligible) {
				return false;
			}
			if (plan.tests.isEmpty()) {
				plan.ineligible = true;
				return false;
			}
			// Another occurrence of the name -- as a value, quoted, or beside a
			// string -- keeps the function as it is.
			int calls = plan.tests.size();
			boolean same = distinct(plan.tests).size() == 1;
			int occurrences = 0;
			for (LispVal form : resolved) {
				occurrences += occurrences(form, plan.name);
			}
			// Every call's head and the defun's own name, and nothing else.
			if (occurrences != calls + 1) {
				return false;
			}
			// A shaped function's own body holds no other computed test.
			LispVal transformed = transformedDefun(plan.resolvedForm, plan, plan.tests.get(0), plan.name);
			if (transformed == null || LispMacroExpander.mayMakeHashTableWithComputedTest(List.of(transformed))) {
				return false;
			}
			if (!same) {
				for (int test : distinct(plan.tests)) {
					if (census.holdsAny(named -> named.equals(copyName(plan, test)))) {
						return false;
					}
				}
			}
		}
		return !mayBeNamedAtRunTime(census, members);
	}

	private static @Nullable Plan planOf(LispSymbol head, Map<String, Plan> byName, List<Plan> plans) {
		Plan exact = byName.get(head.name());
		if (exact != null) {
			return exact;
		}
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(head.name());
		if (qualified == null) {
			return null;
		}
		Plan match = null;
		for (Plan plan : plans) {
			if (plan.member.equals(qualified.member()) && (plan.pkg == null || plan.pkg.equals(qualified.pkg()))) {
				if (match != null) {
					return null;
				}
				match = plan;
			}
		}
		return match;
	}

	private record Event(Plan plan, int test) {
	}

	private static @Nullable Applied apply(List<LispVal> program, List<LispVal> resolved, SymbolCensus census,
			List<Plan> plans) {
		Map<Integer, Map<Integer, Event>> events = collectEvents(resolved, census, plans);
		if (events == null) {
			return null;
		}
		List<LispVal> newProgram = rewriteTree(program, plans, events);
		List<LispVal> newResolved = rewriteTree(resolved, plans, events);
		if (newProgram == null || newResolved == null) {
			return null;
		}
		return new Applied(newProgram, newResolved, SymbolCensus.of(newResolved));
	}

	/**
	 * The shaped calls of each form, by their ordinal among the walk's call sites. The
	 * program and resolved trees have the same shape, so the ordinals pair them even
	 * where an unqualified head in the program resolves to a qualified one.
	 */
	private static @Nullable Map<Integer, Map<Integer, Event>> collectEvents(List<LispVal> resolved,
			SymbolCensus census, List<Plan> plans) {
		Map<String, Plan> byName = new HashMap<>();
		Set<String> members = new HashSet<>();
		for (Plan plan : plans) {
			byName.put(plan.name, plan);
			members.add(plan.member);
		}
		Map<Integer, Map<Integer, Event>> events = new HashMap<>();
		Map<Plan, Integer> cursor = new HashMap<>();
		boolean[] mismatch = { false };
		java.util.BitSet places = census.placesHolding(members.toArray(String[]::new));
		for (int i = places.nextSetBit(0); i >= 0; i = places.nextSetBit(i + 1)) {
			Map<Integer, Event> map = new HashMap<>();
			int[] ordinal = { 0 };
			CallSiteWalk.Rewriter calls = new CallSiteWalk.Rewriter() {
				@Override
				public @Nullable LispVal call(LispCons form, LispSymbol head) {
					int at = ordinal[0]++;
					Plan plan = planOf(head, byName, plans);
					if (plan == null) {
						return null;
					}
					int next = cursor.getOrDefault(plan, 0);
					if (next >= plan.tests.size()) {
						mismatch[0] = true;
						return null;
					}
					cursor.put(plan, next + 1);
					map.put(at, new Event(plan, plan.tests.get(next)));
					return null;
				}
			};
			CallSiteWalk.walk(resolved.get(i), calls);
			events.put(i, map);
		}
		if (mismatch[0]) {
			return null;
		}
		for (Plan plan : plans) {
			if (cursor.getOrDefault(plan, 0) != plan.tests.size()) {
				return null;
			}
		}
		return events;
	}

	private static @Nullable List<LispVal> rewriteTree(List<LispVal> forms, List<Plan> plans,
			Map<Integer, Map<Integer, Event>> events) {
		Map<Integer, Plan> byIndex = new HashMap<>();
		for (Plan plan : plans) {
			byIndex.put(plan.index, plan);
		}
		List<LispVal> out = new ArrayList<>(forms.size());
		for (int i = 0; i < forms.size(); i++) {
			LispVal form = forms.get(i);
			LispVal walked = form;
			Map<Integer, Event> map = events.get(i);
			if (map != null && !map.isEmpty()) {
				int[] ordinal = { 0 };
				int[] used = { 0 };
				boolean[] mismatch = { false };
				CallSiteWalk.Rewriter calls = new CallSiteWalk.Rewriter() {
					@Override
					public @Nullable LispVal call(LispCons form, LispSymbol head) {
						int at = ordinal[0]++;
						Event event = map.get(at);
						if (event == null) {
							return null;
						}
						Plan plan = event.plan;
						if (!head.unqualifiedName().equals(plan.member) || !(form.cdr() instanceof LispCons arguments)
								|| !arguments.isProperList()) {
							mismatch[0] = true;
							return null;
						}
						List<LispVal> args = arguments.toList();
						if (args.size() < plan.fixed) {
							mismatch[0] = true;
							return null;
						}
						used[0]++;
						LispSymbol target = distinct(plan.tests).size() == 1 ? head
								: new LispSymbol(copyName(plan, event.test));
						List<LispVal> kept = new ArrayList<>();
						for (int j = 0; j < plan.fixed; j++) {
							kept.add(CallSiteWalk.walk(args.get(j), this));
						}
						return SourceProvenance.inherit(form, new LispCons(target, list(kept)));
					}

					@Override
					public LispVal rebuilt(LispCons original, LispVal rebuilt) {
						return SourceProvenance.inherit(original, rebuilt);
					}
				};
				walked = CallSiteWalk.walk(form, calls);
				if (mismatch[0] || used[0] != map.size()) {
					return null;
				}
			}
			Plan plan = byIndex.get(i);
			if (plan == null) {
				out.add(walked);
				continue;
			}
			List<Integer> tests = distinct(plan.tests);
			if (tests.size() == 1) {
				LispVal transformed = transformedDefun(walked, plan, tests.get(0), plan.name);
				if (transformed == null) {
					return null;
				}
				out.add(transformed);
			}
			else {
				for (int test : tests) {
					LispVal transformed = transformedDefun(walked, plan, test, copyName(plan, test));
					if (transformed == null) {
						return null;
					}
					out.add(transformed);
				}
			}
		}
		return out;
	}

	/**
	 * The function with its initargs gone and the test written at its
	 * {@code make-hash-table}, under {@code name} or as itself.
	 * @param form the defun form (possibly already call-rewritten)
	 * @param plan the function's plan
	 * @param test the test code to write
	 * @param name the name to define it under
	 * @return the new form, or null where it no longer has the shape
	 */
	private static @Nullable LispVal transformedDefun(LispVal form, Plan plan, int test, String name) {
		if (!(form instanceof LispCons cons) || !cons.isProperList() || cons.properLength() < 3) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		if (!(parts.get(1) instanceof LispSymbol originalName) || !(parts.get(2) instanceof LispCons lambdaCons)
				|| !lambdaCons.isProperList()) {
			return null;
		}
		List<LispVal> lambda = lambdaCons.toList();
		if (lambda.size() < 2) {
			return null;
		}
		List<LispVal> body = new ArrayList<>(parts.subList(3, parts.size()));
		int n = rewriteApply(body, plan.rest, test);
		if (n != 1) {
			return null;
		}
		List<LispVal> newParts = new ArrayList<>();
		newParts.add(parts.get(0));
		newParts.add(new LispSymbol(name));
		newParts.add(SourceProvenance.inherit(lambdaCons, list(lambda.subList(0, lambda.size() - 2))));
		newParts.addAll(body);
		return SourceProvenance.inherit(cons, list(newParts));
	}

	private static int rewriteApply(List<LispVal> body, String rest, int test) {
		int[] replaced = { 0 };
		CallSiteWalk.Rewriter rewriter = new CallSiteWalk.Rewriter() {
			@Override
			public @Nullable LispVal call(LispCons form, LispSymbol head) {
				if (!"APPLY".equals(standardName(head)) || !form.isProperList() || form.properLength() != 3) {
					return null;
				}
				List<LispVal> parts = form.toList();
				if (!isMakeHashTableFunction(parts.get(1)) || !(parts.get(2) instanceof LispSymbol r)
						|| !r.name().equals(rest)) {
					return null;
				}
				LispVal make = makeHashTableSymbol(parts.get(1));
				if (make == null) {
					return null;
				}
				replaced[0]++;
				LispSymbol testSymbol = new LispSymbol(
						PackageRegistry.qualify(LispNames.CL_PKG, LispHashTable.testNameFor(test)));
				LispCons quoted = new LispCons(new LispSymbol(LispNames.QUOTE),
						new LispCons(testSymbol, LispNil.INSTANCE));
				return SourceProvenance.inherit(form, list(List.of(make, new LispSymbol(":TEST"), quoted)));
			}

			@Override
			public LispVal rebuilt(LispCons original, LispVal rebuilt) {
				return SourceProvenance.inherit(original, rebuilt);
			}
		};
		for (int i = 0; i < body.size(); i++) {
			body.set(i, CallSiteWalk.walk(body.get(i), rewriter));
		}
		return replaced[0];
	}

	private static @Nullable LispVal makeHashTableSymbol(LispVal form) {
		if (form instanceof LispCons cons && cons.isProperList() && cons.properLength() == 2
				&& cons.car() instanceof LispSymbol head
				&& ("FUNCTION".equals(standardName(head)) || "QUOTE".equals(standardName(head)))
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
				&& LispNames.MAKE_HASH_TABLE.equals(standardName(name))) {
			return name;
		}
		return null;
	}

	private static boolean isMakeHashTableFunction(LispVal form) {
		return makeHashTableSymbol(form) != null;
	}

	private static List<Integer> distinct(List<Integer> tests) {
		return new ArrayList<>(new LinkedHashSet<>(tests));
	}

	private static String copyName(Plan plan, int test) {
		String member = "%" + plan.member + "-" + LispHashTable.testNameFor(test);
		return plan.pkg == null ? member : PackageRegistry.qualifyInternal(plan.pkg, member);
	}

	private static @Nullable LispCons findApply(List<LispVal> body, String rest) {
		LispCons[] found = { null };
		CallSiteWalk.Rewriter finder = new CallSiteWalk.Rewriter() {
			@Override
			public @Nullable LispVal call(LispCons form, LispSymbol head) {
				if ("APPLY".equals(standardName(head)) && form.isProperList() && form.properLength() == 3) {
					List<LispVal> parts = form.toList();
					if (isMakeHashTableFunction(parts.get(1)) && parts.get(2) instanceof LispSymbol r
							&& r.name().equals(rest)) {
						found[0] = form;
					}
				}
				return null;
			}
		};
		for (LispVal form : body) {
			CallSiteWalk.walk(form, finder);
		}
		return found[0];
	}

	private static int occurrences(List<LispVal> forms, String name) {
		int count = 0;
		for (LispVal form : forms) {
			count += occurrences(form, name);
		}
		return count;
	}

	private static int occurrences(LispVal form, String name) {
		if (form instanceof LispSymbol symbol) {
			return symbol.name().equals(name) ? 1 : 0;
		}
		if (form instanceof LispCons cons) {
			return occurrences(cons.car(), name) + occurrences(cons.cdr(), name);
		}
		if (form instanceof LispArray array) {
			int count = 0;
			for (LispVal element : array.data()) {
				if (element != null) {
					count += occurrences(element, name);
				}
			}
			return count;
		}
		return 0;
	}

	private static @Nullable String standardName(LispSymbol symbol) {
		PackageRegistry.QualifiedName qualified = symbol.qualifiedName();
		if (qualified == null) {
			return symbol.name();
		}
		return LispNames.CL_PKG.equals(qualified.pkg()) || "COMMON-LISP".equals(qualified.pkg())
				|| LispNames.CL_USER_PKG.equals(qualified.pkg()) && LispNames.MODIFY_INTERNAL.equals(qualified.member())
						? qualified.member() : null;
	}

	private static LispVal list(List<LispVal> elements) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			tail = new LispCons(elements.get(i), tail);
		}
		return tail;
	}

	/**
	 * Whether a name the program makes as it runs can be one of the shaped functions: as
	 * far as the pruner takes a string for a name.
	 */
	private static boolean mayBeNamedAtRunTime(SymbolCensus census, Set<String> members) {
		Set<String> built = new HashSet<>();
		boolean ofAnyString = RuntimeNameProducers.anySymbolBuilderOfUnseenName(census, built)
				|| RuntimeNameProducers.anyNameResolvable(census::holds) || FormatRenderer.mayCallByName(census.forms())
				|| census.holds(BoundaryType.S_EXPR.designator());
		return built.stream().anyMatch(name -> spellsOne(name, members)) || ofAnyString && census.forms()
			.stream()
			.anyMatch(form -> LispTrees.anyDatumNode(form,
					node -> node instanceof LispString text && spellsOne(text.value(), members)));
	}

	private static boolean spellsOne(String text, Set<String> members) {
		String upper = text.toUpperCase(Locale.ROOT);
		return members.stream().anyMatch(upper::contains);
	}

}
