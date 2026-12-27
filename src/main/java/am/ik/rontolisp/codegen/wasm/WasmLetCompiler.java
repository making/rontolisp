package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.compiler.LetBoundDesignators;
import am.ik.rontolisp.compiler.ParallelLetStaging;
import am.ik.wasm.Instruction;

/**
 * Compiles the {@code let} special form.
 *
 * <p>
 * A binding whose name is a special (dynamically bound) variable saves the special's
 * module-level wasm global into a temp local, sets it to the init value, and restores the
 * previous value on EVERY exit from the body: the body is a protected region of the
 * {@code unwind-protect} machinery ({@link WasmUnwindProtectCompiler#compileRegion})
 * whose cleanups are {@code %dyn-restore} forms, so a {@code $lisp-cond} unwind, a
 * cross-lambda exit, a trampolined plain {@code return} and a
 * {@code return-from}/{@code go} escape all restore, in CL's innermost-first order
 * against any cleanup nested around or inside the binding -- the interpreter's
 * {@code finally}. The new value is visible (via {@code global.get}) to any function
 * called during the body. Outside EH mode an error is a trap that aborts the module, so
 * the region catches nothing there and only the {@code return} trampoline remains.
 */
final class WasmLetCompiler {

	/**
	 * The comparison-operand reads a declared fixnum binding needs at the size level for
	 * its raw slot to pay: the one unbox and range check at the binding cost ~20 B, each
	 * comparison site reads the raw slot in 5-6 B where the generic wrapper takes 9, so
	 * ten comparisons save more than the binding costs and fewer could grow the module.
	 */
	private static final int SIZE_DECLARED_COMPARISON_USES = 10;

	private WasmLetCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compile(cons, ctx, false);
	}

	/**
	 * With {@code forEffect}, the {@code let}'s value is discarded by the caller: the
	 * LAST body form also compiles for effect, so a tail-position setq of an unboxed
	 * local (or a packed-array store) materializes no value -- and nothing is left on the
	 * stack. The caller must NOT emit its own DROP.
	 */
	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean forEffect) {
		compile(cons, ctx, forEffect, false);
	}

	/**
	 * As above; with {@code tail}, the last body form is in tail position
	 * ({@code Ctx.tailPosition}) -- unless a binding here is dynamic, whose restore runs
	 * after the body, or the let compiles for effect.
	 */
	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean forEffect, boolean tail) {
		compile(cons, ctx, forEffect, tail, null);
	}

	/**
	 * The {@code let} as a test: the i32 {@link WasmConditionCompiler#compile} answers,
	 * its last body form compiled as a test where nothing runs behind it.
	 * @param cons the {@code let} form
	 * @param ctx the function context
	 * @param negated whether to answer the complement
	 */
	static void compileTest(LispCons cons, WasmLispCompiler.Ctx ctx, boolean negated) {
		if (!compile(cons, ctx, false, false, negated)) {
			WasmConditionCompiler.emitTruthOfValue(ctx, negated);
		}
	}

	// With `negated` given, the last body form is a test wherever it is what the let
	// answers: whether the i32 of that test, and not the let's value, is on the stack.
	private static boolean compile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean forEffect, boolean tail,
			@org.jspecify.annotations.Nullable Boolean negated) {
		if (WasmCountedLoopCompiler.compileOverBoundLimit(cons, ctx, forEffect, tail)) {
			return false;
		}
		// A binding that only holds a literal designator for the body's funcall sites is
		// propagated into them and dropped, so the designator never becomes a VALUE here
		// (LetBoundDesignators; the JVM twin does the same). It cannot collide with the
		// __FLET registration below: that one wants a LAMBDA init, this one a designator.
		LispCons letForm = LetBoundDesignators.propagate(cons, ctx.specialVars, name -> ctx.functions.containsKey(name)
				&& !ctx.functionCells.containsKey(name) && !ctx.fenvForwarders.contains(name));
		// A let is PARALLEL, and the loop below binds one variable at a time: a let in
		// which a later init reads an earlier variable's name, or runs code after a
		// special binding, is staged through temporaries first (ParallelLetStaging; the
		// JVM twin does the same). Any other let comes back as the same object.
		letForm = ParallelLetStaging.stage(letForm, ctx.specialVars);
		List<LispVal> parts = letForm.toList();
		// A bare symbol entry is an init-less binding to nil.
		LispVal bindings = LispMacroExpander.letBindingList(parts.get(1));
		Map<String, Integer> savedLocals = new HashMap<>(ctx.locals);
		// State-machine mode (asyncMode, awaits under this let): each init is guarded
		// like a sequence statement (a resume restores the bound locals from the spill
		// and skips the init), and the body routes through the shared guarded progn. A
		// dynamic (special) binding cannot survive a suspension, so it is rejected.
		boolean async = ctx.asyncResume != null && WasmAwaitAnalysis.countAwaits(letForm) > 0;

		// Pre-scan body for captured vars. Specials are globals reachable from any
		// function, never captured lexicals, so they are excluded from the capture
		// analysis: a closure built in the body reads the binding active when it runs
		// (.kb/dynamic-special-variables.md).
		List<LispVal> bodyExprs = parts.subList(2, parts.size());
		Set<String> letVarNames = new HashSet<>();
		if (bindings instanceof LispCons bindingsCons) {
			for (LispVal binding : bindingsCons.toList()) {
				String name = ((LispSymbol) ((LispCons) binding).toList().get(0)).name();
				if (!ctx.specialVars.contains(name)) {
					letVarNames.add(name);
				}
			}
		}
		Set<String> capturedInLet = FreeVarAnalyzer.findCapturedVars(bodyExprs, letVarNames, ctx.functions.keySet(),
				ctx.captureMemo);

		// Float declarations (WasmDeclaredDoubles): the ones the body's head makes, bound
		// and free, take effect for the body; a bound one read mostly in float arithmetic
		// keeps its binding in an f64 local, decided before the integer representations
		// below, which leave it alone.
		Set<String> declaredFloats = async ? Set.of() : WasmDeclaredDoubles.declared(bodyExprs, ctx);
		Set<String> f64Bindings = WasmDeclaredDoubles.rawBindings(bindings, bodyExprs, declaredFloats, capturedInLet);
		int savedNextF64Local = ctx.nextF64Local;
		Set<String> notIntegerRaw = capturedInLet;
		if (!f64Bindings.isEmpty()) {
			notIntegerRaw = new HashSet<>(capturedInLet);
			notIntegerRaw.addAll(f64Bindings);
		}

		// Unboxed (dual-representation) locals: a binding that is
		// never captured or special and has at least one integer-tree-shaped assignment
		// (its init, or a setq/setf pair in the body) gets an i64 slot + a boxed shadow
		// slot instead of an ordinary local. Every assignment funnels through
		// WasmSetqCompiler (psetq/rotatef/incf/... all expand to setq), which stores
		// raw on the fused fast path and boxes into the shadow otherwise. Gated off
		// under --dynamic and in async bodies, like the rest of the fusion machinery --
		// and under --optimize=size, which declines both halves of that machinery
		// through the one predicate (WasmIntFusionCompiler.speedTradesEnabled): a local
		// kept raw with fusion off would bail into its boxed shadow on every
		// assignment. At TOP LEVEL a closure-free body qualifies too (a top-level loop
		// counter is 3x on the boxed shape) -- see createsAClosure for why only a
		// closure-free one.
		Set<String> rawEligible = new HashSet<>();
		int savedNextI64Local = ctx.nextI64Local;
		// A COUNTED induction variable: the treatment the wasm backend gives a dotimes
		// counter, for the let + while sandwich `loop`'s numeric `for` head lowers to
		// (and that a hand-written loop spells out). It is the STRONGER representation
		// -- an i64 slot with no boxed shadow at all -- so it is decided before the dual
		// one and wins the binding; and like dotimes it is not gated on
		// speedTradesEnabled, because the loop head it replaces always shrinks and
		// always runs faster (.kb/wasm-counted-loops.md).
		WasmCountedLoopCompiler.Induction counted = null;
		if (!ctx.dynamic && !async && ctx.asyncResume == null
				&& (!ctx.topLevel || !FreeVarAnalyzer.createsAClosure(bodyExprs))
				&& !Boolean.getBoolean("rontolisp.debug.norawlocals")) {
			counted = WasmCountedLoopCompiler.analyze(bindings, bodyExprs, notIntegerRaw, ctx);
			String limit = counted == null && !async
					? WasmCountedLoopCompiler.versionedLimit(bindings, bodyExprs, notIntegerRaw, ctx) : null;
			if (limit != null) {
				// A loop over a variable not known to be a fixnum: one copy for a fixnum
				// limit, the counted loop's, and one as written for any other value.
				WasmFixnumVersioning.compileTwice(List.of(limit), letForm, ctx, tail, forEffect);
				return false;
			}
		}
		// An EXACT binding (WasmIntFusionCompiler.RawLocal.exact): one whose every
		// assignment, its init included, answers an integer within a range whatever path
		// computes it -- a mod32+ round variable, a declared u32 vector's element -- gets
		// an i64 slot with no shadow, so reading it needs no sentinel test and the fast
		// paths over it can drop their overflow checks and, with nothing left to bail on,
		// their fallbacks. Decided after the counted binding (which wins) and before the
		// dual one, under the dual one's conditions; not at top level, whose locals the
		// eval mirror reads. The init is analyzed in the scope it is evaluated in (outer
		// exact/counted locals, declared arrays); an assignment in the body only by what
		// its shape bounds alone (a literal mask, an ldb), the body's own bindings being
		// invisible to a scope-blind scan. A binding the body's head declares an integer
		// range of is exact over that range wherever no proof is as narrow: each store
		// then checks what its value's shape does not prove (RawLocal.declared).
		Map<String, WasmIntFusionCompiler.Range> exactRanges = new HashMap<>();
		Set<String> checkedExact = new HashSet<>();
		// The exact ones nothing assigns after their init, which are read boxed as the
		// box it came in, and the ones boxed by a call (RawLocal.boxedIn, boxedByCalls).
		Set<String> initOnly = new HashSet<>();
		Set<String> boxedByCall = new HashSet<>();
		boolean exactSpeed = WasmIntFusionCompiler.speedTradesEnabled(ctx);
		// At the size level only a declared fixnum binding whose every use is a
		// comparison operand is kept raw: each of its sites then compares the i64
		// directly instead of calling the generic comparison wrapper, and the gate's
		// use count pays the binding's unbox (SIZE_DECLARED_COMPARISON_USES).
		boolean exactSize = !exactSpeed && ctx.optimize.prefersSizeOverSpeed() && !ctx.declinesSpeedTrades;
		if ((exactSpeed || exactSize) && !ctx.dynamic && !async && ctx.asyncResume == null && !ctx.topLevel
				&& !Boolean.getBoolean("rontolisp.debug.norawlocals") && bindings instanceof LispCons exactScan) {
			Map<String, am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval> declaredIntervals = am.ik.rontolisp.compiler.DeclaredIntegerTypes
				.declared(bodyExprs, ctx.closRegistry);
			Set<String> seenNames = new HashSet<>();
			Set<String> duplicateNames = new HashSet<>();
			for (LispVal binding : exactScan.toList()) {
				String name = ((LispSymbol) ((LispCons) binding).toList().get(0)).name();
				if (!seenNames.add(name)) {
					duplicateNames.add(name);
				}
			}
			for (LispVal binding : exactScan.toList()) {
				List<LispVal> pairList = ((LispCons) binding).toList();
				String name = ((LispSymbol) pairList.get(0)).name();
				if (ctx.specialVars.contains(name) || notIntegerRaw.contains(name) || duplicateNames.contains(name)
						|| counted != null && counted.name().equals(name) || pairList.size() < 2) {
					continue;
				}
				WasmIntFusionCompiler.Range range = WasmIntFusionCompiler.valueRange(pairList.get(1), ctx,
						free -> outerExactRange(free, ctx), true);
				am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval declared = declaredIntervals.get(name);
				if (declared == null && exactSpeed) {
					// a counter a loop steps beside the one its test bounds, or from a
					// start of known range: the range its trips leave it, kept as a
					// declared one is
					WasmIntFusionCompiler.Range start = range != null ? range
							: WasmIntFusionCompiler.knownRange(pairList.get(1), ctx);
					WasmIntFusionCompiler.Range stepped = start == null ? null
							: WasmCountedLoopCompiler.steppedRange(name, start, bodyExprs, ctx);
					if (stepped != null) {
						declared = new am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval(stepped.lo(),
								stepped.hi());
					}
				}
				if (range == null && declared == null) {
					continue;
				}
				List<LispVal> assigned = WasmCountedLoopCompiler.plainAssignedValues(bodyExprs, name, ctx);
				if (assigned == null) {
					continue;
				}
				if (exactSize) {
					if (declared == null) {
						continue;
					}
					WasmIntFusionCompiler.Range declaredRange = new WasmIntFusionCompiler.Range(declared.lo(),
							declared.hi());
					if (!declaredRange.fixnum() || !assigned.isEmpty() || am.ik.rontolisp.compiler.DeclaredIntegerTypes
						.comparisonOperandUses(name, bodyExprs) < SIZE_DECLARED_COMPARISON_USES) {
						continue;
					}
					exactRanges.put(name, declaredRange);
					checkedExact.add(name);
					continue;
				}
				for (int i = 0; range != null && i < assigned.size(); i++) {
					WasmIntFusionCompiler.Range r = WasmIntFusionCompiler.valueRange(assigned.get(i), ctx, free -> null,
							false);
					range = r == null ? null : new WasmIntFusionCompiler.Range(Math.min(range.lo(), r.lo()),
							Math.max(range.hi(), r.hi()));
				}
				if (declared != null && (range == null || range.lo() < declared.lo() || range.hi() > declared.hi())) {
					// the init a first assignment
					List<LispVal> scope = new ArrayList<>();
					scope.add(new LispCons(new LispSymbol(LispNames.SETQ), new LispCons(pairList.get(0),
							new LispCons(pairList.get(1), am.ik.rontolisp.LispNil.INSTANCE))));
					scope.addAll(bodyExprs);
					// read mostly raw; or what would be a dual local, the declaration
					// making every store one the slot takes, its boxed reads a call as
					// the dual one's are where they outnumber the raw ones, subscripts
					// among them; or read raw twice and never assigned, the boxed reads
					// then the box the init came in
					boolean shaped = WasmIntFusionCompiler.isRawAssignShaped(pairList.get(1), ctx);
					for (LispVal value : assigned) {
						shaped = shaped || WasmIntFusionCompiler.isRawAssignShaped(value, ctx);
					}
					range = am.ik.rontolisp.compiler.DeclaredIntegerTypes.readMostlyRaw(name, scope)
							|| shaped && am.ik.rontolisp.compiler.DeclaredIntegerTypes.usedRaw(name, bodyExprs)
							|| assigned.isEmpty()
									&& am.ik.rontolisp.compiler.DeclaredIntegerTypes.rawUses(name, bodyExprs) > 1
											? new WasmIntFusionCompiler.Range(declared.lo(), declared.hi()) : null;
					if (range != null) {
						checkedExact.add(name);
						if (!am.ik.rontolisp.compiler.DeclaredIntegerTypes.readNoLessRaw(name, scope)) {
							boxedByCall.add(name);
						}
					}
				}
				if (range != null) {
					exactRanges.put(name, range);
					if (assigned.isEmpty()) {
						initOnly.add(name);
					}
				}
			}
		}
		if (WasmIntFusionCompiler.speedTradesEnabled(ctx) && !ctx.dynamic && !async && ctx.asyncResume == null
				&& (!ctx.topLevel || !FreeVarAnalyzer.createsAClosure(bodyExprs))
				&& !Boolean.getBoolean("rontolisp.debug.norawlocals") && bindings instanceof LispCons rawScan) {
			Map<String, List<LispVal>> assignedValues = new HashMap<>();
			for (LispVal bodyForm : bodyExprs) {
				collectAssignedValues(bodyForm, assignedValues);
			}
			Set<String> seenNames = new HashSet<>();
			Set<String> duplicateNames = new HashSet<>();
			for (LispVal binding : rawScan.toList()) {
				String name = ((LispSymbol) ((LispCons) binding).toList().get(0)).name();
				if (!seenNames.add(name)) {
					duplicateNames.add(name);
				}
			}
			for (LispVal binding : rawScan.toList()) {
				List<LispVal> pairList = ((LispCons) binding).toList();
				String name = ((LispSymbol) pairList.get(0)).name();
				if (ctx.specialVars.contains(name) || notIntegerRaw.contains(name) || duplicateNames.contains(name)
						|| exactRanges.containsKey(name)) {
					continue;
				}
				boolean anyRaw = WasmIntFusionCompiler.isRawAssignShaped(pairList.get(1), ctx);
				for (LispVal value : assignedValues.getOrDefault(name, List.of())) {
					anyRaw = anyRaw || WasmIntFusionCompiler.isRawAssignShaped(value, ctx);
				}
				// a binding the body only reads boxed (the value a compound assignment
				// hands its setter) would box its raw slot at every read
				if (anyRaw && am.ik.rontolisp.compiler.DeclaredIntegerTypes.usedRaw(name, bodyExprs)) {
					rawEligible.add(name);
				}
			}
		}
		Map<String, WasmIntFusionCompiler.RawLocal> rawRegistrations = new HashMap<>();
		Map<String, Integer> f64Registrations = new HashMap<>();
		for (String name : LetBoundDesignators.onlyCalledLambdas(bindings, bodyExprs)) {
			if (letVarNames.contains(name)) {
				ctx.designatorFlow.isOnlyCalled(name, ctx);
			}
		}

		// Each dynamic (special) binding established here: {globalIndex, saveSlot}.
		// Restored
		// (reverse order) after the body.
		List<int[]> dynamicRestores = null;
		Set<String> savedBoundSpecials = ctx.boundSpecials;
		if (async && bindings instanceof LispCons asyncBindings) {
			compileAsyncBindings(asyncBindings.toList(), capturedInLet, ctx);
		}
		else if (bindings instanceof LispCons bindingsCons) {
			for (LispVal binding : bindingsCons.toList()) {
				LispCons pair = (LispCons) binding;
				List<LispVal> pairList = pair.toList();
				String name = ((LispSymbol) pairList.get(0)).name();
				if (ctx.specialVars.contains(name)) {
					// The global is saved and overwritten with the init: the binding
					// every read of the name sees while it is active -- the body's, a
					// called function's and a closure's alike -- and a setq writes
					// (WasmSetqCompiler). No lexical slot: a closure that runs after this
					// extent reads the binding active then, as in CL. --reentrant: the
					// same save/set/restore discipline over the per-call task record's
					// slot instead of the module global (WasmDynVars) -- the record is
					// what keeps two overlapped call extents from reading each other's
					// binding back.
					int globalIndex = Objects.requireNonNull(ctx.globalIndices.get(name));
					WasmExprCompiler.compileExpr(pairList.get(1), ctx);
					int saveSlot;
					int restoreKey;
					if (WasmDynVars.handles(ctx, name)) {
						int valueSlot = ctx.allocTemp();
						ctx.writer.write(Instruction.SET_LOCAL);
						ctx.writer.writeUnsignedLeb128(valueSlot);
						saveSlot = WasmDynVars.emitBind(ctx, name, valueSlot);
						restoreKey = Objects.requireNonNull(ctx.dynSlots.get(name));
					}
					else if (ctx.reentrant) {
						// The JvmLetCompiler rule: a special being BOUND that the
						// dynamically-bound collection missed must fail the compile,
						// never fall back to a silent process-global binding.
						throw new IllegalStateException(
								"special variable " + name + " is bound here but was not collected as dynamically bound"
										+ " (SpecialVarCollector.collectDynamicallyBound)");
					}
					else {
						ctx.writer.write(Instruction.GET_GLOBAL);
						ctx.writer.writeUnsignedLeb128(globalIndex);
						saveSlot = ctx.allocTemp();
						ctx.writer.write(Instruction.SET_LOCAL);
						ctx.writer.writeUnsignedLeb128(saveSlot);
						ctx.writer.write(Instruction.SET_GLOBAL);
						ctx.writer.writeUnsignedLeb128(globalIndex);
						restoreKey = globalIndex;
					}
					if (dynamicRestores == null) {
						dynamicRestores = new ArrayList<>();
					}
					dynamicRestores.add(new int[] { restoreKey, saveSlot });
					// A special is never a lexical: nothing of the name answers for the
					// body but its binding, which is active here -- so a read in this
					// function skips the UNBOUND test
					// (WasmExprCompiler.compileSymbolRef).
					ctx.locals.remove(name);
					if (ctx.boundSpecials == savedBoundSpecials) {
						ctx.boundSpecials = new HashSet<>(savedBoundSpecials);
					}
					ctx.boundSpecials.add(name);
					continue;
				}
				if (f64Bindings.contains(name)) {
					// A declared float's f64 local: the init lands raw.
					int slot = ctx.allocF64Temp();
					WasmDeclaredDoubles.compileStore(pairList.get(1), slot, ctx);
					f64Registrations.put(name, slot);
					continue;
				}
				if (counted != null && counted.name().equals(name)) {
					// Counted binding: an i64 slot, no ordinary local and no shadow.
					rawRegistrations.put(name, WasmCountedLoopCompiler.compileBinding(counted, ctx));
					continue;
				}
				WasmIntFusionCompiler.Range exact = exactRanges.get(name);
				if (exact != null) {
					// Exact binding: an i64 slot alone, its value always in range.
					WasmIntFusionCompiler.RawLocal raw = checkedExact.contains(name)
							? WasmIntFusionCompiler.RawLocal.declared(ctx.allocI64Temp(), exact.lo(), exact.hi())
							: WasmIntFusionCompiler.RawLocal.exact(ctx.allocI64Temp(), exact.lo(), exact.hi());
					if (boxedByCall.contains(name)) {
						raw = raw.boxedByCalls();
					}
					int box = WasmIntFusionCompiler.compileRawStore(pairList.get(1), ctx, raw);
					rawRegistrations.put(name, initOnly.contains(name) ? raw.boxedIn(box) : raw);
					continue;
				}
				if (rawEligible.contains(name)) {
					// Unboxed dual-representation binding: no ordinary local at all.
					WasmIntFusionCompiler.RawLocal raw = WasmIntFusionCompiler.RawLocal.dual(ctx.allocI64Temp(),
							ctx.allocTemp());
					WasmIntFusionCompiler.compileRawStore(pairList.get(1), ctx, raw);
					ctx.designatorFlow.binds(name, pairList.get(1), ctx);
					rawRegistrations.put(name, raw);
					continue;
				}
				if (declaredFloats.contains(name)) {
					// a declared float no f64 local holds: computed raw, boxed once
					WasmDeclaredDoubles.compileBoxedValue(pairList.get(1), ctx);
				}
				else {
					WasmExprCompiler.compileExpr(pairList.get(1), ctx);
				}
				if (capturedInLet.contains(name)) {
					// Box in a cell
					WasmEmitHelper.emitNewCell(ctx);
				}
				int slot = ctx.allocLocal(name, pairList.get(1));
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writer.writeUnsignedLeb128(slot);
			}
		}

		// Register let-bound local functions (the __FLETn_f lambdas the flet lowering
		// produces, .kb/flet-labels.md) whose bodies are closed integer-operation
		// trees, so fused sites in the body substitute them instead of paying the
		// funcall dispatch + box round trip. The binding is
		// immutable by construction (generated unique names, and the lowering never
		// assigns them); the setf-family scan guards against a hand-written collision.
		// Shadowed outer registrations are removed whatever the new binding's shape.
		Map<String, WasmIntFusionCompiler.LocalIntLambda> savedLocalLambdas = ctx.localIntLambdas;
		Map<String, WasmIntFusionCompiler.LocalIntLambda> newLocalLambdas = null;
		for (String name : letVarNames) {
			if (savedLocalLambdas.containsKey(name)) {
				if (newLocalLambdas == null) {
					newLocalLambdas = new HashMap<>(savedLocalLambdas);
				}
				newLocalLambdas.remove(name);
			}
		}
		if (!ctx.dynamic && !async && bindings instanceof LispCons lambdaBindings) {
			Set<String> assignedInBody = null;
			for (LispVal binding : lambdaBindings.toList()) {
				List<LispVal> pairList = ((LispCons) binding).toList();
				String name = ((LispSymbol) pairList.get(0)).name();
				if (!name.startsWith("__FLET") || ctx.specialVars.contains(name)
						|| !(pairList.get(1) instanceof LispCons init)) {
					continue;
				}
				WasmIntFusionCompiler.LocalIntLambda lambda = WasmIntFusionCompiler.eligibleLocalLambda(init, ctx);
				if (lambda == null) {
					continue;
				}
				if (assignedInBody == null) {
					assignedInBody = new HashSet<>();
					for (LispVal bodyForm : bodyExprs) {
						collectAssignedNames(bodyForm, ctx, assignedInBody);
					}
				}
				if (assignedInBody.contains(name)) {
					continue;
				}
				if (newLocalLambdas == null) {
					newLocalLambdas = new HashMap<>(savedLocalLambdas);
				}
				newLocalLambdas.put(name, lambda);
			}
		}
		if (newLocalLambdas != null) {
			ctx.localIntLambdas = newLocalLambdas;
		}

		// Register the unboxed bindings for the body (and unregister every outer raw
		// local this let shadows, whatever the new binding's representation).
		Map<String, WasmIntFusionCompiler.RawLocal> savedRawLocals = ctx.rawLocals;
		Map<String, WasmIntFusionCompiler.RawLocal> newRawLocals = null;
		for (String name : letVarNames) {
			if (savedRawLocals.containsKey(name)) {
				if (newRawLocals == null) {
					newRawLocals = new HashMap<>(savedRawLocals);
				}
				newRawLocals.remove(name);
			}
		}
		if (!rawRegistrations.isEmpty()) {
			if (newRawLocals == null) {
				newRawLocals = new HashMap<>(savedRawLocals);
			}
			newRawLocals.putAll(rawRegistrations);
		}
		if (newRawLocals != null) {
			ctx.rawLocals = newRawLocals;
		}
		// The float declarations for the body, and its f64 locals: what an outer binding
		// of a name this let binds was stops answering, whatever the new binding is.
		Set<String> savedDeclaredDoubles = ctx.declaredDoubles;
		Map<String, Integer> savedF64Locals = ctx.f64Locals;
		if (!declaredFloats.isEmpty() || letVarNames.stream().anyMatch(savedDeclaredDoubles::contains)) {
			Set<String> newDeclaredDoubles = new HashSet<>(savedDeclaredDoubles);
			newDeclaredDoubles.removeAll(letVarNames);
			newDeclaredDoubles.addAll(declaredFloats);
			ctx.declaredDoubles = newDeclaredDoubles;
		}
		if (!f64Registrations.isEmpty() || letVarNames.stream().anyMatch(savedF64Locals::containsKey)) {
			Map<String, Integer> newF64Locals = new HashMap<>(savedF64Locals);
			newF64Locals.keySet().removeAll(letVarNames);
			newF64Locals.putAll(f64Registrations);
			ctx.f64Locals = newF64Locals;
			// an outer local of the name is not this binding
			ctx.locals.keySet().removeAll(f64Registrations.keySet());
		}

		// Declared/derived array kinds for the body: a (declare (type <array-spec> v))
		// at the body head pins v's representation (bound OR free names -- a free
		// declaration covers references in this body, which is also where the let*
		// prologue a lambda list generates leaves its parameter declarations); a binding
		// whose INIT already proves a representation (a literal packed make-array, a
		// slot-typed accessor call, a kinded outer variable) derives it with no
		// declaration, but only while the body never reassigns the name -- a declaration
		// needs no such check, it covers assignments too. Shadowed outer entries are
		// removed whatever the new binding proves. Skipped at top level (the eval mirror
		// owns those slots) and in async bodies, like the raw locals.
		// Beside them, the weaker "this name holds an array" fact (ctx.arrayLocals), for
		// an init that proves the VALUE is an array without proving its representation --
		// a make-array whose size is computed, whose rank and therefore whose packed-or-
		// general representation is a runtime fact. It routes replace/fill sites to the
		// array-arm-only shared runtime (.kb/sequence-op-runtimes.md) and is registered,
		// shadowed and restored exactly like the kinds.
		Map<String, am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin> savedDeclaredArrays = ctx.declaredArrays;
		Map<String, am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin> newDeclaredArrays = null;
		Set<String> savedArrayLocals = ctx.arrayLocals;
		Set<String> newArrayLocals = null;
		// The integer ranges declared for the body, bound and free names alike, scoped as
		// the array kinds are: a fused site takes such a variable with no bail
		// (WasmIntFusionCompiler.trustedRange).
		Map<String, WasmIntFusionCompiler.Range> savedDeclaredIntegers = ctx.declaredIntegers;
		Map<String, WasmIntFusionCompiler.Range> newDeclaredIntegers = null;
		if (letVarNames.stream().anyMatch(savedDeclaredIntegers::containsKey)) {
			newDeclaredIntegers = new HashMap<>(savedDeclaredIntegers);
			newDeclaredIntegers.keySet().removeAll(letVarNames);
		}
		if (!ctx.topLevel && !async && ctx.asyncResume == null) {
			Map<String, am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval> intervals = am.ik.rontolisp.compiler.DeclaredIntegerTypes
				.declared(bodyExprs, ctx.closRegistry);
			for (Map.Entry<String, am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval> entry : intervals
				.entrySet()) {
				if (ctx.specialVars.contains(entry.getKey())) {
					continue;
				}
				if (newDeclaredIntegers == null) {
					newDeclaredIntegers = new HashMap<>(savedDeclaredIntegers);
				}
				newDeclaredIntegers.put(entry.getKey(),
						new WasmIntFusionCompiler.Range(entry.getValue().lo(), entry.getValue().hi()));
			}
		}
		if (newDeclaredIntegers != null) {
			ctx.declaredIntegers = newDeclaredIntegers;
		}
		for (String name : letVarNames) {
			if (savedDeclaredArrays.containsKey(name)) {
				if (newDeclaredArrays == null) {
					newDeclaredArrays = new HashMap<>(savedDeclaredArrays);
				}
				newDeclaredArrays.remove(name);
			}
			if (savedArrayLocals.contains(name)) {
				if (newArrayLocals == null) {
					newArrayLocals = new HashSet<>(savedArrayLocals);
				}
				newArrayLocals.remove(name);
			}
		}
		if (!ctx.topLevel && !async && ctx.asyncResume == null) {
			Map<String, am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin> declared = am.ik.rontolisp.compiler.DeclaredArrayTypes
				.declared(bodyExprs, ctx.closRegistry);
			Set<String> assignedInBody = null;
			Map<String, am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin> additions = new HashMap<>();
			for (Map.Entry<String, am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin> entry : declared.entrySet()) {
				if (!letVarNames.contains(entry.getKey()) && !ctx.specialVars.contains(entry.getKey())) {
					// A free declaration: applies to the outer binding within this body,
					// with what that binding's own declaration proves.
					additions.put(entry.getKey(), entry.getValue().and(savedDeclaredArrays.get(entry.getKey())));
				}
			}
			if (bindings instanceof LispCons kindScan) {
				for (LispVal binding : kindScan.toList()) {
					List<LispVal> pairList = ((LispCons) binding).toList();
					String name = ((LispSymbol) pairList.get(0)).name();
					if (ctx.specialVars.contains(name)) {
						continue;
					}
					am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin pin = declared.get(name);
					if (pin == null || pin.orNull() || !pin.provesRepresentation()) {
						// What the init proves holds while the body never reassigns the
						// name: a representation, or that the array a declaration lets
						// nil stand in for is one
						am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin init = WasmArrayCompiler
							.initExprPin(pairList.get(1), ctx);
						boolean made = pin != null && init == null
								&& WasmArrayCompiler.makeArrayBuildsArrayValue(pairList.get(1), ctx);
						if (init != null || made) {
							if (assignedInBody == null) {
								assignedInBody = new HashSet<>();
								for (LispVal bodyForm : bodyExprs) {
									collectAssignedNames(bodyForm, ctx, assignedInBody);
								}
							}
							if (!assignedInBody.contains(name)) {
								pin = pin == null ? init
										: made ? new am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin(pin.kind(), false,
												pin.elements(), pin.simple()) : pin.and(init);
							}
						}
					}
					if (pin != null) {
						additions.put(name, pin);
					}
					else {
						additions.remove(name);
						// No representation, but the init may still prove the value is an
						// ARRAY. Same never-reassigned condition as the kinds above.
						if (WasmArrayCompiler.makeArrayBuildsArrayValue(pairList.get(1), ctx)) {
							if (assignedInBody == null) {
								assignedInBody = new HashSet<>();
								for (LispVal bodyForm : bodyExprs) {
									collectAssignedNames(bodyForm, ctx, assignedInBody);
								}
							}
							if (!assignedInBody.contains(name)) {
								if (newArrayLocals == null) {
									newArrayLocals = new HashSet<>(savedArrayLocals);
								}
								newArrayLocals.add(name);
							}
						}
					}
				}
			}
			if (!additions.isEmpty()) {
				if (newDeclaredArrays == null) {
					newDeclaredArrays = new HashMap<>(savedDeclaredArrays);
				}
				newDeclaredArrays.putAll(additions);
			}
		}
		if (newDeclaredArrays != null) {
			ctx.declaredArrays = newDeclaredArrays;
		}
		if (newArrayLocals != null) {
			ctx.arrayLocals = newArrayLocals;
		}

		// Save and adjust boxedVars for the let body. The set tracks names, so each
		// binding's boxedness must REPLACE a shadowed outer binding's: a raw value
		// stored under a name whose outer binding was boxed would otherwise be
		// cell-read in the body.
		Set<String> savedBoxed = ctx.boxedVars;
		Set<String> newBoxed = new HashSet<>(savedBoxed);
		newBoxed.removeAll(letVarNames);
		newBoxed.addAll(capturedInLet);
		ctx.boxedVars = newBoxed;

		// Arrays of doubles the body's head declares, unpacked once the bindings are
		// made (WasmDoubleArrayViews); an outer one of a name bound here is shadowed.
		Map<String, WasmDoubleArrayViews.View> savedViews = ctx.doubleArrayViews;
		int savedNextF64ArrLocal = ctx.nextF64ArrLocal;
		if (letVarNames.stream().anyMatch(savedViews::containsKey)) {
			Map<String, WasmDoubleArrayViews.View> views = new HashMap<>(savedViews);
			views.keySet().removeAll(letVarNames);
			ctx.doubleArrayViews = views;
		}
		if (!async) {
			WasmDoubleArrayViews.enterLet(bodyExprs, ctx);
		}

		boolean tested = false;
		if (async) {
			WasmAsyncEmit.compileGuardedProgn(parts.subList(2, parts.size()), ctx);
			if (forEffect) {
				ctx.writer.write(Instruction.DROP);
			}
		}
		else if (dynamicRestores != null && parts.size() > 2) {
			// A body under dynamic bindings is a PROTECTED REGION whose cleanups restore
			// each special to its saved value, innermost first: the unwind-protect
			// machinery then restores on every exit channel -- normal completion, a
			// $lisp-cond unwind (caught in this function or across a callee's), a
			// cross-lambda exit on the block-exit tag, a trampolined plain return and a
			// return-from/go escape, which inline the escaped scopes' cleanups in CL's
			// innermost-first order (.kb/dynamic-special-variables.md). Catching only
			// in EH mode: outside it an error is a trap and nothing can cross the
			// region, so only the return trampoline remains. The tail form always
			// produces the region's value; a forEffect let drops it after.
			List<int[]> restores = dynamicRestores;
			WasmUnwindProtectCompiler.compileRegion(() -> {
				for (int i = 2; i < parts.size(); i++) {
					if (i < parts.size() - 1) {
						WasmExprCompiler.compileForEffect(parts.get(i), ctx);
					}
					else {
						WasmExprCompiler.compileExpr(parts.get(i), ctx);
					}
				}
			}, restoreForms(restores), ctx, ctx.ehMode, false);
			if (forEffect) {
				ctx.writer.write(Instruction.DROP);
			}
		}
		else {
			// Non-tail statements compile for effect: a statement-position setq of an
			// unboxed local (or a packed-array setf) then materializes no value. In a
			// forEffect let the tail form is a statement too.
			for (int i = 2; i < parts.size(); i++) {
				if (forEffect || i < parts.size() - 1) {
					WasmExprCompiler.compileForEffect(parts.get(i), ctx);
				}
				else if (negated != null) {
					WasmConditionCompiler.compile(parts.get(i), ctx, negated);
					tested = true;
				}
				else {
					// Lexical bindings only (a dynamic one has a region above): the
					// body's value is the let's, and nothing runs after it.
					ctx.tailPosition = tail && dynamicRestores == null;
					WasmExprCompiler.compileExpr(parts.get(i), ctx);
				}
			}
			if (parts.size() == 2 && !forEffect) {
				// CLHS: a body-less let/let* returns nil (the loop above pushed nothing).
				ctx.writer.write(Instruction.REF_NULL);
				ctx.writer.writeHeapType(am.ik.wasm.Type.EQ);
			}
			// A body-less let has no region (nothing can exit it abnormally): its
			// restores run straight after the bindings, innermost first.
			if (dynamicRestores != null) {
				for (int i = dynamicRestores.size() - 1; i >= 0; i--) {
					WasmDynVars.emitRestore(ctx, dynamicRestores.get(i));
				}
			}
		}

		ctx.boxedVars = savedBoxed;
		ctx.locals = savedLocals;
		ctx.localIntLambdas = savedLocalLambdas;
		ctx.rawLocals = savedRawLocals;
		ctx.declaredArrays = savedDeclaredArrays;
		ctx.declaredIntegers = savedDeclaredIntegers;
		ctx.declaredDoubles = savedDeclaredDoubles;
		ctx.f64Locals = savedF64Locals;
		ctx.doubleArrayViews = savedViews;
		ctx.arrayLocals = savedArrayLocals;
		ctx.nextI64Local = savedNextI64Local;
		ctx.nextF64Local = savedNextF64Local;
		ctx.nextF64ArrLocal = savedNextF64ArrLocal;
		ctx.boundSpecials = savedBoundSpecials;
		return tested;
	}

	/**
	 * The {@code (%dyn-restore key saveSlot)} cleanup forms of a body under dynamic
	 * bindings, innermost first -- the order the bindings must be undone in.
	 * @param dynamicRestores {@code {restoreKey, saveSlot}} per binding, in binding order
	 * @return the cleanup forms
	 */
	private static List<LispVal> restoreForms(List<int[]> dynamicRestores) {
		List<LispVal> forms = new ArrayList<>();
		for (int i = dynamicRestores.size() - 1; i >= 0; i--) {
			int[] restore = dynamicRestores.get(i);
			forms.add(new LispCons(new LispSymbol(LispNames.DYN_RESTORE_INTERNAL), new LispCons(
					new am.ik.rontolisp.LispInteger(restore[0]),
					new LispCons(new am.ik.rontolisp.LispInteger(restore[1]), am.ik.rontolisp.LispNil.INSTANCE))));
		}
		return forms;
	}

	/**
	 * Compiles the internal {@code (%dyn-restore key saveSlot)} form
	 * ({@link LispNames#DYN_RESTORE_INTERNAL}): restores one special's binding from the
	 * local the binding site saved the previous value in, and yields nil. Built by
	 * {@link #restoreForms} only, as the cleanups of a special {@code let}'s protected
	 * region; {@link WasmUnwindProtectCompiler#compileCleanups} calls
	 * {@link #emitRestoreForEffect} directly and skips the nil.
	 */
	static void compileDynRestore(LispCons cons, WasmLispCompiler.Ctx ctx) {
		emitRestoreForEffect(cons, ctx);
		ctx.writer.write(Instruction.REF_NULL);
		ctx.writer.writeHeapType(am.ik.wasm.Type.EQ);
	}

	/** The {@code %dyn-restore} form compiled for effect: the restore, no value. */
	static void emitRestoreForEffect(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		WasmDynVars.emitRestore(ctx, new int[] { (int) ((am.ik.rontolisp.LispInteger) parts.get(1)).value(),
				(int) ((am.ik.rontolisp.LispInteger) parts.get(2)).value() });
	}

	/**
	 * The range of an outer variable a binding's init reads: a shadowless (counted or
	 * exact) unboxed local's, or null for any other variable.
	 */
	private static WasmIntFusionCompiler.@org.jspecify.annotations.Nullable Range outerExactRange(String name,
			WasmLispCompiler.Ctx ctx) {
		WasmIntFusionCompiler.RawLocal raw = ctx.rawLocals.get(name);
		return raw == null || raw.shadowed() ? null : new WasmIntFusionCompiler.Range(raw.lo(), raw.hi());
	}

	/**
	 * Collects the value expression of every {@code setq}/{@code setf} pair whose
	 * assignment target is a plain symbol, anywhere in the tree (shadowing-blind: an
	 * inner binding's setq also lands here, which only widens the eligibility heuristic,
	 * never the compiled scoping). Feeds the unboxed-local eligibility check above.
	 */
	private static void collectAssignedValues(LispVal form, Map<String, List<LispVal>> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head && cons.isProperList()) {
			String name = head.name();
			if (LispNames.SETQ.equals(name) || LispNames.SETF.equals(name)) {
				List<LispVal> parts = cons.toList();
				for (int i = 1; i + 1 < parts.size(); i += 2) {
					if (parts.get(i) instanceof LispSymbol target) {
						out.computeIfAbsent(target.name(), k -> new java.util.ArrayList<>()).add(parts.get(i + 1));
					}
				}
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			collectAssignedValues(cell.car(), out);
			cur = cell.cdr();
		}
	}

	/**
	 * Collects every name a form of the tree assigns as a variable
	 * ({@link am.ik.rontolisp.macro.AssignedVariables#collect}) -- conservatively
	 * including quoted data. Used to refuse what holds of a name only while the body
	 * never reassigns it: a local function's registration, a binding's initializer pin,
	 * an unpacked array.
	 */
	static void collectAssignedNames(LispVal form, WasmLispCompiler.Ctx ctx, Set<String> out) {
		am.ik.rontolisp.macro.AssignedVariables.collect(form, ctx.restartMode, out);
	}

	/**
	 * State-machine mode: the bindings in turn, each guarded
	 * ({@link #compileAsyncBinding}), but a run of bindings with no await under ONE
	 * guard: their inits run when executing normally and are skipped when resuming, the
	 * locals coming back from the frame's spill restore, as under a guard each
	 * ({@code $rt} changes in none of them).
	 */
	private static void compileAsyncBindings(List<LispVal> bindings, Set<String> captured, WasmLispCompiler.Ctx ctx) {
		int b = 0;
		while (b < bindings.size()) {
			int run = b;
			while (run < bindings.size()
					&& WasmAwaitAnalysis.countAwaits(((LispCons) bindings.get(run)).toList().get(1)) == 0) {
				run++;
			}
			if (run <= b + 1) {
				List<LispVal> pairList = ((LispCons) bindings.get(b)).toList();
				String name = asyncBound(pairList, ctx);
				compileAsyncBinding(name, pairList.get(1), captured.contains(name), ctx);
				b++;
				continue;
			}
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(WasmAsyncEmit.RT_SLOT);
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.wasmCtrlDepth++;
			for (int k = b; k < run; k++) {
				List<LispVal> pairList = ((LispCons) bindings.get(k)).toList();
				String name = asyncBound(pairList, ctx);
				int slot = ctx.allocTemp();
				WasmAsyncEmit.spine(pairList.get(1), ctx);
				if (captured.contains(name)) {
					WasmEmitHelper.emitNewCell(ctx);
				}
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writer.writeUnsignedLeb128(slot);
				ctx.bindLocal(name, slot, pairList.get(1));
			}
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END);
			b = run;
		}
	}

	/** A binding's name in a body that can suspend: no dynamic binding there. */
	private static String asyncBound(List<LispVal> pairList, WasmLispCompiler.Ctx ctx) {
		String name = ((LispSymbol) pairList.get(0)).name();
		if (ctx.specialVars.contains(name)) {
			throw new UnsupportedOperationException("a dynamic (special) binding of " + name
					+ " around rontolisp:await is not supported on the --component backend"
					+ " (the saved global cannot be restored across a suspension)");
		}
		return name;
	}

	/**
	 * State-machine mode: one guarded binding -- {@code init; [box]; local.set} runs when
	 * executing normally or when the resume target lies inside the init (it dispatches
	 * there); otherwise it is skipped, the local's value coming back from the frame's
	 * spill restore.
	 */
	private static void compileAsyncBinding(String name, LispVal init, boolean boxed, WasmLispCompiler.Ctx ctx) {
		int n = WasmAwaitAnalysis.countAwaits(init);
		// The slot is reserved up front (the guard needs it) but the NAME binds only
		// after the init compiles, so the init still sees an outer binding of the same
		// name (let, not let*).
		int slot = ctx.allocTemp();
		int lo = java.util.Objects.requireNonNull(ctx.asyncResume).nextState;
		if (n == 0) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(WasmAsyncEmit.RT_SLOT);
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		}
		else {
			ctx.writer.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		}
		ctx.wasmCtrlDepth++;
		if (n > 0) {
			WasmAsyncEmit.emitRangeSkip(ctx, lo, lo + n - 1);
			ctx.writer.write(Instruction.BR_IF, 0);
		}
		WasmAsyncEmit.spine(init, ctx);
		if (boxed) {
			WasmEmitHelper.emitNewCell(ctx);
		}
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
		ctx.bindLocal(name, slot, init);
		if (n > 0) {
			WasmAsyncEmit.assertStates(ctx, lo, n, init);
		}
	}

}
