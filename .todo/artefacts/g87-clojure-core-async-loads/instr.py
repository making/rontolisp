"""Writes instrumented copies of five main sources: instr.py <checkout> <out-source-dir>.

Each patch replaces a piece of the source as it stood on 2026-12-25; an assertion names
the piece that moved. The copies call Prof (beside this file), so compile them with it,
ahead of the build's classes on the class path (mkprof.sh).
"""
import os
import sys
W=sys.argv[1].rstrip("/")+"/src/main/java/am/ik/rontolisp/"
O=sys.argv[2].rstrip("/")+"/am/ik/rontolisp/"
def patch(rel, pairs):
    s=open(W+rel).read()
    for old,new in pairs:
        assert old in s, (rel, old[:60])
        assert s.count(old)==1, (rel, old[:60], s.count(old))
        s=s.replace(old,new)
    os.makedirs(os.path.dirname(O+rel), exist_ok=True)
    open(O+rel,'w').write(s)

patch("eval/CompiledBody.java", [
("""	Object run(Environment scope, Environment owner) {
		CompiledForm form = this.last;""",
"""	String profName = "<unnamed>";

	Object run(Environment scope, Environment owner) {
		if (!am.ik.rontolisp.Prof.ON) {
			return run0(scope, owner);
		}
		int profDepth = am.ik.rontolisp.Prof.enter(this.profName);
		try {
			return run0(scope, owner);
		}
		finally {
			am.ik.rontolisp.Prof.exit(profDepth);
		}
	}

	Object run0(Environment scope, Environment owner) {
		CompiledForm form = this.last;"""),
])
patch("eval/BodyCompiler.java", [
("""		return new CompiledBody(this.ev, rewriteEpoch, specialEpoch, bound.toArray(new LispSymbol[0]),
				names.toArray(NO_NAMES), distinct, lambda.params().size(), lambda.rest() != null,
				marks.toArray(NO_NAMES), declared, blockName, statements, last);""",
"""		CompiledBody profBody = new CompiledBody(this.ev, rewriteEpoch, specialEpoch, bound.toArray(new LispSymbol[0]),
				names.toArray(NO_NAMES), distinct, lambda.params().size(), lambda.rest() != null,
				marks.toArray(NO_NAMES), declared, blockName, statements, last);
		String profName = lambda.name();
		if (profName == null) {
			String in = lambda.closure() instanceof Environment closure ? closure.lexicalFunction() : null;
			profName = "(fn in " + in + ")";
		}
		profBody.profName = profName.intern();
		return profBody;"""),
])
patch("eval/LispEvaluator.java", [
("""		CompiledBody body = BodyCompiler.compile(this, lambda,
				code instanceof BodyCompiler.Enclosed enclosed ? enclosed : null, this.bodyRewriteEpoch);
		slot.code(body != null ? body : NOT_COMPILED);""",
"""		CompiledBody body = BodyCompiler.compile(this, lambda,
				code instanceof BodyCompiler.Enclosed enclosed ? enclosed : null, this.bodyRewriteEpoch);
		if (body == null && System.getProperty("g87.uncompiled") != null) {
			String in = lambda.closure() instanceof Environment closure ? closure.lexicalFunction() : null;
			System.err.println("[g87] uncompiled " + (lambda.name() != null ? lambda.name() : "(fn in " + in + ")") + " params=" + lambda.params().size() + " body=" + am.ik.rontolisp.Prof.clip(lambda.body().toString(), 200));
		}
		slot.code(body != null ? body : NOT_COMPILED);"""),
])
patch("eval/ClojureMacroTime.java", [
("""				String state;
				String key;
				List<@Nullable String> parts;
				try {
					state = current.nsMappingState(args.get(1));""",
"""				String state;
				String key;
				List<@Nullable String> parts;
				long profC0 = am.ik.rontolisp.Prof.cpu();
				PROF_MAP[0]++;
				try {
					state = current.nsMappingState(args.get(1));"""),
("""				this.mappings.put(key, new Mapping(state, value));
				return value;
			});""",
"""				PROF_MAP[2]++;
				PROF_MAP[4] += am.ik.rontolisp.Prof.cpu() - profC0;
				this.mappings.put(key, new Mapping(state, value));
				return value;
			});"""),
("""			if (!this.pending.isEmpty()) {
				this.definitions++;
			}""",
"""			if (!this.pending.isEmpty()) {
				this.definitions++;
				PROF_MAP[1]++;
			}"""),
("""	private static final LispSymbol LIST = new LispSymbol("LIST");""",
"""	private static final LispSymbol LIST = new LispSymbol("LIST");

	/** asks, flushes, rebuilds, -, rebuild ns */
	public static final long[] PROF_MAP = new long[5];"""),
])
patch("clojure/ClojureMacroLowering.java", [
("""		handOverCaughtClasses(ctx, ctx.macroEvaluator);
		LispVal value;
		try {
			value = ctx.macroEvaluator.evaluate(invocation);
		}""",
"""		handOverCaughtClasses(ctx, ctx.macroEvaluator);
		LispVal value;
		long profC0 = am.ik.rontolisp.Prof.cpu();
		long profChildren0 = PROF_NESTED[0];
		String profPhase0 = am.ik.rontolisp.Prof.phase;
		am.ik.rontolisp.Prof.phase = profPhase0.startsWith("M:") ? profPhase0 : "M:" + name + "@" + profPhase0;
		try {
			try {
				value = ctx.macroEvaluator.evaluate(invocation);
			}
			finally {
				am.ik.rontolisp.Prof.phase = profPhase0;
			}
		}"""),
("""		if (topLevel) {
			// a top-level call's expansion stands at top level, so the definitions it
			// holds are pre-scanned like a top-level datum's
			ctx.declareExpansion(expansion);
		}
		ctx.macroDepth++;
		try {
			// the expansion stands where the call stood, so it inherits the call's
			// tail position: a recur it holds recurs (data.json's codepoint-case
			// around a loop's recur), one in an argument slot still refuses
			return ctx.lowerTailSlot(expansion);
		}
		finally {
			ctx.macroDepth--;
		}""",
"""		long profC1 = am.ik.rontolisp.Prof.cpu();
		if (topLevel) {
			// a top-level call's expansion stands at top level, so the definitions it
			// holds are pre-scanned like a top-level datum's
			ctx.declareExpansion(expansion);
		}
		ctx.macroDepth++;
		try {
			// the expansion stands where the call stood, so it inherits the call's
			// tail position: a recur it holds recurs (data.json's codepoint-case
			// around a loop's recur), one in an argument slot still refuses
			return ctx.lowerTailSlot(expansion);
		}
		finally {
			ctx.macroDepth--;
			long profC2 = am.ik.rontolisp.Prof.cpu();
			long nested = PROF_NESTED[0] - profChildren0;
			long evalNs = profC1 - profC0;
			long lowerNs = profC2 - profC1 - nested;
			PROF_NESTED[0] = profChildren0 + (profC2 - profC0);
			long[] acc = PROF_BY_NAME.computeIfAbsent(name, k -> new long[3]);
			acc[0]++;
			acc[1] += evalNs;
			acc[2] += lowerNs;
			if (System.getProperty("g87.macros") != null && (evalNs + lowerNs) / 1000000 >= Long.getLong("g87.macros.ms", 20L)) {
				System.err.println("[g87] macro " + name + " depth=" + ctx.macroDepth + " ns=" + ctx.currentNs + " eval="
						+ evalNs / 1000000 + "ms lower(self)=" + lowerNs / 1000000 + "ms conses=" + profConses(expansion));
			}
		}"""),
("""	static final LispSymbol FORM_OF = new LispSymbol("RONTOLISP::%CLOJURE-FORM-OF");""",
"""	static final LispSymbol FORM_OF = new LispSymbol("RONTOLISP::%CLOJURE-FORM-OF");

	static final long[] PROF_NESTED = new long[1];

	static final java.util.Map<String, long[]> PROF_BY_NAME = new java.util.HashMap<>();

	static int profConses(LispVal v) {
		int n = 0;
		java.util.ArrayDeque<LispVal> todo = new java.util.ArrayDeque<>();
		todo.push(v);
		while (!todo.isEmpty() && n < 10000000) {
			LispVal x = todo.pop();
			while (x instanceof LispCons c) {
				n++;
				todo.push(c.car());
				x = c.cdr();
			}
		}
		return n;
	}

	static void profReport(String label) {
		java.util.List<java.util.Map.Entry<String, long[]>> es = new java.util.ArrayList<>(PROF_BY_NAME.entrySet());
		es.sort((x, y) -> Long.compare(y.getValue()[1] + y.getValue()[2], x.getValue()[1] + x.getValue()[2]));
		long te = 0;
		long tl = 0;
		long tc = 0;
		for (java.util.Map.Entry<String, long[]> e : es) {
			tc += e.getValue()[0];
			te += e.getValue()[1];
			tl += e.getValue()[2];
		}
		System.err.println("[g87] macros " + label + ": calls=" + tc + " eval=" + te / 1000000 + "ms lower(self)=" + tl / 1000000 + "ms");
		for (int i = 0; i < Math.min(25, es.size()); i++) {
			long[] a = es.get(i).getValue();
			System.err.println("[g87]   " + es.get(i).getKey() + " calls=" + a[0] + " eval=" + a[1] / 1000000 + "ms lower(self)="
					+ a[2] / 1000000 + "ms");
		}
		PROF_BY_NAME.clear();
	}"""),
])
patch("clojure/ClojureLowering.java", [
("""			lowering.reach = runTimeTarget && !open ? new ClojureRunTime.Reach(lowering.mappedCoreVars) : null;""",
"""			long dbgT0 = System.nanoTime();
			long dbgC0 = am.ik.rontolisp.Prof.cpu();
			am.ik.rontolisp.Prof.own();
			am.ik.rontolisp.Prof.phase = open ? "open" : "closed";
			lowering.reach = runTimeTarget && !open ? new ClojureRunTime.Reach(lowering.mappedCoreVars) : null;"""),
("""			if (forms != null && !redefs && !walks && !guarded && !setters && !binders && !dynamics && !opens
					&& !named) {""",
"""			am.ik.rontolisp.Prof.phase = "between";
			System.err.println("[g87] pass wall=" + (System.nanoTime() - dbgT0) / 1000000 + "ms cpu="
					+ (am.ik.rontolisp.Prof.cpu() - dbgC0) / 1000000
					+ "ms early=" + (forms == null) + " redefs=" + redefs + "(" + lowering.redefMisses.size() + ") walks=" + walks + " guarded=" + guarded
					+ " setters=" + setters + " binders=" + binders + " dynamics=" + dynamics + " opens=" + opens
					+ " named=" + named + " open=" + open + " forms=" + (forms == null ? -1 : forms.size())
					+ " loaded=" + lowering.loadedNamespaces.size());
			ClojureMacroLowering.profReport(open ? "open" : "closed");
			try {
				long[] pm = (long[]) Class.forName("am.ik.rontolisp.eval.ClojureMacroTime").getField("PROF_MAP").get(null);
				System.err.println("[g87] mappings asks=" + pm[0] + " flushes=" + pm[1] + " rebuilds=" + pm[2] + " rebuild=" + pm[4] / 1000000 + "ms");
				java.util.Arrays.fill(pm, 0);
			}
			catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
			if (forms != null && !redefs && !walks && !guarded && !setters && !binders && !dynamics && !opens
					&& !named) {"""),
])
print("patched")
