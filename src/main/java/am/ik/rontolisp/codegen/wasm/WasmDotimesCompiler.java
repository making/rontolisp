package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import org.jspecify.annotations.Nullable;

/**
 * Compiles {@code (dotimes (var count [result]) body...)}.
 *
 * <p>
 * The general shape goes through {@link LispMacroExpander#expandDotimes}: a {@code let}
 * binding the variable to 0 and the count to a temporary, a {@code while} over
 * {@code (< var limit)} and a {@code (setq var (+ var 1))} step. That lowering carries a
 * BOXED induction variable -- a generic {@code <} call per iteration whose {@code t}/nil
 * answer is immediately tested for nullness, and a re-box of the counter per step.
 *
 * <p>
 * When the count is a LITERAL non-negative integer below the i31 ceiling the whole loop
 * is decidable at compile time: the counter starts at 0, only ever grows by one, and
 * never leaves the fixnum range -- so it is compiled as a bare {@code i64} local with an
 * {@code i64.ge_s} exit test and an {@code i64.add} step, registered as a COUNTED
 * {@link WasmIntFusionCompiler.RawLocal} so that reads inside the body resolve to the
 * slot itself (raw inside a fused tree, a bare {@code ref.i31} outside it). A count whose
 * integer range is known ({@link WasmIntFusionCompiler#knownRange}) is the same loop over
 * a limit unboxed once, the counter within that range.
 *
 * <p>
 * Unlike the dual-representation locals it borrows the registration from
 * ({@code .kb/wasm-unboxed-locals.md}) this is not a speed-for-size trade and is
 * therefore NOT gated on {@code --optimize=size}: there is no boxed shadow, no per-leaf
 * guard and no duplicated generic fallback to pay for, so the counted loop is strictly
 * smaller AND strictly faster than the expansion it replaces.
 *
 * <p>
 * Any other count is at the speed levels tested where the loop starts: a fixnum runs the
 * counted loop, anything else (a bignum, a ratio, a float, a non-number that signals) the
 * expansion, over the value the count form answered once. That one IS a speed-for-size
 * trade, the body being compiled twice ({@code .kb/wasm-counted-loops.md}, "A count of
 * any other form").
 *
 * <p>
 * The eligibility scan is what keeps the shadow-free representation sound: it refuses the
 * shape whenever anything in the loop could write the variable, capture it or observe it
 * through a channel the slot is not on. It lives in {@link WasmCountedLoopCompiler},
 * which applies the same proof to {@code loop}'s numeric {@code for} head. See
 * {@code .kb/wasm-counted-loops.md}.
 */
final class WasmDotimesCompiler {

	private WasmDotimesCompiler() {
	}

	/**
	 * The largest literal count a counted loop accepts. The counter is boxed with a bare
	 * {@code ref.i31}, which is only exact within the i31 signed range, and the RESULT
	 * form sees the counter holding the count itself -- so the count, not just the last
	 * iteration's index, has to fit.
	 */
	private static final long MAX_COUNT = (1L << 30) - 1;

	/**
	 * The most conses a loop's body and result form may hold to be compiled twice for a
	 * count of unknown type: what a loop does per iteration grows with them while the
	 * counter's cost does not.
	 */
	private static final int MAX_VERSIONED_CONSES = 64;

	/**
	 * The name the expansion of a versioned loop reads its count by: an ordinary local
	 * holding the value the count form answered, suffixed by its slot. No reader spells a
	 * lowercase name.
	 */
	private static final String COUNT_LOCAL = "__dotimes_count";

	/**
	 * Compiles the form. Its {@code %block} ends it, so when the form is in tail position
	 * the block is too: a {@code return} out of the body hands its value on as the
	 * function's ({@code BlockMarker.tail}), and so does the result form.
	 * @param tail whether the form is in tail position
	 */
	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		if (!compileCounted(cons, ctx, tail)) {
			ctx.tailPosition = tail;
			WasmExprCompiler.compileExpr(LispMacroExpander.expandDotimes(cons), ctx);
		}
	}

	/**
	 * Emits the counted loop, or returns false having emitted NOTHING when the form does
	 * not qualify.
	 */
	private static boolean compileCounted(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		List<LispVal> forms = cons.toList();
		if (ctx.asyncResume != null || ctx.dynamic
				|| LispMacroExpander.iterationBodyHasTags(forms.subList(Math.min(2, forms.size()), forms.size()))) {
			// An async body's locals belong to the spill machinery, and --dynamic
			// resolves variables through the environment. A top-level counter is fine:
			// the eval mirror writes a global backing store, never a lexical slot
			// (WasmSetqCompiler.mirrorsGlobal), and a dotimes counter is a
			// lexical no eval'd form can name.
			return false;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || !(parts.get(1) instanceof LispCons spec) || !spec.isProperList()) {
			return false;
		}
		List<LispVal> specParts = spec.toList();
		if (specParts.size() < 2 || specParts.size() > 3 || !(specParts.get(0) instanceof LispSymbol varSym)
				|| varSym.isKeyword()) {
			return false;
		}
		String name = varSym.name();
		if (ctx.specialVars.contains(name)) {
			return false;
		}
		List<LispVal> scoped = new ArrayList<>(parts.subList(2, parts.size()));
		if (specParts.size() == 3) {
			scoped.add(specParts.get(2));
		}
		LispVal countForm = specParts.get(1);
		Bound bound = bound(countForm, scoped, ctx);
		if (bound == null) {
			return false;
		}
		if (ctx.topLevel && FreeVarAnalyzer.createsAClosure(scoped)) {
			// Top level only: the capture test below has blind spots there that the
			// ordinary expansion's boxed slot tolerates and this i64 counter does not
			// (FreeVarAnalyzer.createsAClosure).
			return false;
		}
		if (WasmCountedLoopCompiler.assignsName(scoped, name)
				|| FreeVarAnalyzer.findCapturedVars(scoped, Set.of(name), ctx.functions.keySet(), ctx.captureMemo)
					.contains(name)) {
			// A captured counter needs a cell a nested lambda can read; an assigned one
			// needs somewhere to put a value that is not a fixnum. Either way the
			// ordinary expansion owns the shape.
			return false;
		}

		int slot = ctx.allocI64Temp();
		Map<String, Integer> savedLocals = ctx.locals;
		int savedNextI64Local = ctx.nextI64Local;

		// The %block boundary dotimes wraps its expansion in: a bare (return v) inside
		// the body -- or the count form -- exits the whole form carrying v.
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeRefType(true, Type.EQ.code());
		ctx.wasmCtrlDepth++;
		ctx.blockMarkers.push(new WasmLispCompiler.BlockMarker(ctx.wasmCtrlDepth, null, true, false, tail));
		int limitSlot = -1;
		int countSlot = -1;
		if (bound.range() != null) {
			// The count, evaluated once outside the binding and unboxed into a slot of
			// its own: the exit test is one i64 comparison.
			WasmIntFusionCompiler.compileKnownRaw(countForm, bound.range(), ctx);
			limitSlot = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(limitSlot);
		}
		else if (bound.versioned()) {
			// The count, evaluated once; a fixnum takes the counted loop, anything else
			// branches past it to the ordinary expansion over the same value.
			WasmExprCompiler.compileExpr(countForm, ctx);
			countSlot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(countSlot);
			ctx.writer.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.wasmCtrlDepth++;
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(countSlot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			ctx.writer.writeHeapType(Type.I31.code());
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.BR_IF, 0);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(countSlot);
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.I64_EXTEND_S_I32);
			limitSlot = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(limitSlot);
		}

		// The binding SHADOWS whatever the name meant outside, in every representation
		// the reader compilers consult (WasmExprCompiler.compileSymbolRef order: raw
		// locals, ordinary locals, captures, module globals) and every declared fact.
		// A versioned count that is a variable the loop leaves alone is the fixnum it
		// was tested to be over the counted copy: an exact local reading the limit's
		// slot, so a nested loop over it is counted with no test of its own.
		String countName = bound.versioned() ? fixnumCount(countForm, name, scoped, ctx) : null;
		ctx.locals = new HashMap<>(savedLocals);
		ctx.locals.remove(name);
		WasmShadowedNames outer = WasmShadowedNames.shadow(countName == null ? List.of(name) : List.of(name, countName),
				ctx);
		Map<String, WasmIntFusionCompiler.RawLocal> rawLocals = new HashMap<>(ctx.rawLocals);
		rawLocals.put(name, WasmIntFusionCompiler.RawLocal.counted(slot, 0, bound.last()));
		if (countName != null) {
			ctx.locals.remove(countName);
			rawLocals.put(countName, WasmIntFusionCompiler.RawLocal.exact(limitSlot, -MAX_COUNT - 1, MAX_COUNT));
		}
		ctx.rawLocals = rawLocals;

		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(0);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
		ctx.writer.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.writer.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.wasmCtrlDepth += 2;
		// Exit test: the counter has reached the count. (The ordinary lowering spells
		// this as a generic (< i limit) whose t/nil answer is then tested for null.)
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(slot);
		if (limitSlot < 0) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(bound.last());
		}
		else {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeI64LocalIndex(limitSlot);
		}
		ctx.writer.write(Instruction.I64_GE_S);
		ctx.writer.write(Instruction.BR_IF, 1);
		for (int i = 2; i < parts.size(); i++) {
			WasmExprCompiler.compileForEffect(parts.get(i), ctx);
		}
		// Step: +1 with no overflow check -- the exit test above bounds the counter by a
		// count within i64.
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(slot);
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(1);
		ctx.writer.write(Instruction.I64_ADD);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
		ctx.writer.write(Instruction.BR, 0);
		ctx.wasmCtrlDepth -= 2;
		ctx.writer.write(Instruction.END); // loop
		ctx.writer.write(Instruction.END); // block

		// The result form runs with the counter holding the count, like the let/while
		// expansion's post-loop value.
		if (specParts.size() == 3) {
			ctx.tailPosition = tail;
			WasmExprCompiler.compileExpr(specParts.get(2), ctx);
		}
		else {
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EQ.code());
		}
		ctx.locals = savedLocals;
		outer.restore(ctx);
		if (countSlot >= 0) {
			// The count no fixnum: the ordinary expansion, its limit the value the count
			// form answered, and no further copy of a loop inside it.
			ctx.writer.write(Instruction.BR, 1);
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END);
			ctx.blockMarkers.pop();
			String countLocal = COUNT_LOCAL + countSlot;
			ctx.locals = new HashMap<>(savedLocals);
			ctx.locals.put(countLocal, countSlot);
			boolean savedDeclines = ctx.declinesFixnumVersions;
			ctx.declinesFixnumVersions = true;
			List<LispVal> genericSpec = new ArrayList<>(specParts);
			genericSpec.set(1, new LispSymbol(countLocal));
			List<LispVal> generic = new ArrayList<>(parts);
			generic.set(1, list(genericSpec));
			ctx.tailPosition = tail;
			WasmExprCompiler.compileExpr(LispMacroExpander.expandDotimes((LispCons) list(generic)), ctx);
			ctx.declinesFixnumVersions = savedDeclines;
			ctx.locals = savedLocals;
		}
		else {
			ctx.blockMarkers.pop();
		}
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END); // %block
		ctx.nextI64Local = savedNextI64Local;
		return true;
	}

	private static LispVal list(List<LispVal> elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			list = new LispCons(elements.get(i), list);
		}
		return list;
	}

	/**
	 * What the count of a counted loop is known to be.
	 *
	 * @param last the greatest value the counter takes, the count's when it runs out
	 * @param range the count's range when a proof or a declaration gives one, its value
	 * then unboxed with no test; null for a literal and for a versioned count
	 * @param versioned whether the count is tested for a fixnum where the loop starts,
	 * any other value taking the ordinary expansion
	 */
	private record Bound(long last, WasmIntFusionCompiler.@Nullable Range range, boolean versioned) {
	}

	/**
	 * The bound of a counted loop over {@code countForm}, or null when the loop is the
	 * ordinary expansion: a literal within the i31 range; a form with a known integer
	 * range ({@link WasmIntFusionCompiler#knownRange}), its greatest member the counter's
	 * last value; and at the speed levels any other count, the loop compiled twice --
	 * counted for a fixnum count, the expansion for any other value -- where neither the
	 * forms nor a copy that declines its own copies ({@code Ctx.declinesFixnumVersions})
	 * forbid it.
	 */
	private static @Nullable Bound bound(LispVal countForm, List<LispVal> scoped, WasmLispCompiler.Ctx ctx) {
		if (countForm instanceof LispInteger count) {
			return count.value() < 0 || count.value() > MAX_COUNT ? null : new Bound(count.value(), null, false);
		}
		if (!WasmIntFusionCompiler.speedTradesEnabled(ctx) || Boolean.getBoolean("rontolisp.debug.norawlocals")) {
			// The limit's unbox and a wide counter's boxed reads outweigh the generic
			// test and step at the size level.
			return null;
		}
		WasmIntFusionCompiler.Range range = WasmIntFusionCompiler.knownRange(countForm, ctx);
		if (range != null) {
			return new Bound(Math.max(0, range.hi()), range, false);
		}
		if (ctx.declinesFixnumVersions || ctx.topLevel || FreeVarAnalyzer.createsAClosure(scoped)
				|| conses(scoped, MAX_VERSIONED_CONSES) > MAX_VERSIONED_CONSES) {
			// Not inside a copy for other values, nor at top level (as
			// WasmFixnumVersioning); a body compiled twice would register its closures
			// twice.
			return null;
		}
		return new Bound(MAX_COUNT, null, true);
	}

	/**
	 * The name of a versioned count that is an ordinary local of the function (no cell,
	 * not special, not unboxed already) the loop neither rebinds as its variable nor
	 * assigns nor captures, or null.
	 */
	private static @Nullable String fixnumCount(LispVal countForm, String var, List<LispVal> scoped,
			WasmLispCompiler.Ctx ctx) {
		if (!(countForm instanceof LispSymbol sym)) {
			return null;
		}
		String name = sym.name();
		if (name.equals(var) || !ctx.locals.containsKey(name) || ctx.boxedVars.contains(name)
				|| ctx.specialVars.contains(name) || ctx.rawLocals.containsKey(name) || ctx.f64Locals.containsKey(name)
				|| WasmCountedLoopCompiler.assignsName(scoped, name)
				|| FreeVarAnalyzer.findCapturedVars(scoped, Set.of(name), ctx.functions.keySet(), ctx.captureMemo)
					.contains(name)) {
			return null;
		}
		return name;
	}

	/** The conses of the forms, counted up to one past {@code limit}. */
	private static int conses(List<LispVal> forms, int limit) {
		int[] count = new int[1];
		for (LispVal form : forms) {
			if (!countConses(form, count, limit)) {
				break;
			}
		}
		return count[0];
	}

	private static boolean countConses(LispVal form, int[] count, int limit) {
		LispVal cur = form;
		while (cur instanceof LispCons cons) {
			if (++count[0] > limit) {
				return false;
			}
			if (!countConses(cons.car(), count, limit)) {
				return false;
			}
			cur = cons.cdr();
		}
		return true;
	}

}
