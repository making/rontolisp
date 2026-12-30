package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.macro.AssignedVariables;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import org.jspecify.annotations.Nullable;

/**
 * Recognizes the counted loop hiding inside a {@code let} + {@code while} sandwich: a
 * binding that starts at a literal integer, is stepped by a literal integer in exactly
 * one statement-position {@code setq} inside a {@code while}, and whose range is bounded
 * by that {@code while}'s own test.
 *
 * <p>
 * That is the shape {@code loop}'s numeric {@code for} head lowers to
 * ({@code .kb/loop-iteration-heads.md}) -- {@code (loop for i from 1 to 10 sum i)}
 * becomes {@code (%block (let* ((i 1) (acc 0)) (while (not (> i 10)) ... (setq i (+ i
 * 1))) acc))} -- and it is also what a hand-written {@code let}/{@code while} loop spells
 * out. Both then get what {@link WasmDotimesCompiler} gives {@code dotimes}: the variable
 * becomes a bare {@code i64} local with NO boxed shadow, registered as a COUNTED
 * {@link WasmIntFusionCompiler.RawLocal}, so a read inside a fused tree is the slot
 * itself and the step is an {@code i64.add}.
 *
 * <p>
 * The eligibility scan IS the soundness proof, and it is the one
 * {@code .kb/wasm-counted-loops.md} writes down for {@code dotimes}, re-established for
 * the more general head: nothing may assign the variable except the one step, nothing may
 * capture it, it may not be special, and the loop's own test must bound every value it
 * can take inside the i31 range -- which is what makes the shadow-free {@code ref.i31}
 * boxing of a read exact.
 */
final class WasmCountedLoopCompiler {

	private WasmCountedLoopCompiler() {
	}

	/**
	 * The largest magnitude a counted variable may reach. A counted read boxes with a
	 * bare {@code ref.i31}, exact only within the i31 signed range, and the value that
	 * FAILS the loop test is observable (by the forms after the loop, and by a
	 * {@code loop}'s {@code finally} clause), so the bound has to cover one step past the
	 * limit.
	 */
	private static final long MAX_MAGNITUDE = (1L << 30) - 1;

	/**
	 * A binding proven to be a counted loop's induction variable, and every value it can
	 * take: between its start and one step past the bound its loop's test checks.
	 */
	record Induction(String name, long start, long lo, long hi, @Nullable String limit) {
	}

	/**
	 * The largest magnitude a counted variable's bound may have when its loop's test
	 * reads it from a variable: a step past it stays far inside i64, so the unchecked
	 * {@code i64.add} of the step is exact.
	 */
	private static final long MAX_WIDE = 1L << 62;

	/**
	 * The first binding in this {@code let}'s binding list that is the induction variable
	 * of a {@code while} in its body, or null when there is none.
	 *
	 * <p>
	 * The caller has already established the context conditions the whole unboxing
	 * machinery shares ({@code --dynamic}, async bodies, a top-level closure); this
	 * decides only the per-variable question.
	 */
	@org.jspecify.annotations.Nullable
	static Induction analyze(LispVal bindings, List<LispVal> bodyExprs, Set<String> capturedInLet,
			WasmLispCompiler.Ctx ctx) {
		return analyze(bindings, bodyExprs, capturedInLet, ctx, limitsReadRaw(ctx));
	}

	/**
	 * What a loop test's variable bound is known to hold at the speed levels: the range
	 * of a shadowless unboxed local, whose every value lies in it whatever assigns it
	 * ({@link WasmIntFusionCompiler.RawLocal}); nothing at the size level, where a wide
	 * counter's boxed reads outweigh the generic test and step it saves (as for
	 * {@link WasmDotimesCompiler}'s count).
	 */
	private static @Nullable Function<String, WasmIntFusionCompiler.@Nullable Range> limitsReadRaw(
			WasmLispCompiler.Ctx ctx) {
		if (!WasmIntFusionCompiler.speedTradesEnabled(ctx)) {
			return null;
		}
		return name -> {
			WasmIntFusionCompiler.RawLocal raw = ctx.rawLocals.get(name);
			return raw == null || raw.shadowed() ? null : raw.range();
		};
	}

	/**
	 * As {@link #analyze(LispVal, List, Set, WasmLispCompiler.Ctx)}, a test's variable
	 * bound answered by {@code limits} (null: only a literal bounds a loop). The names
	 * this {@code let} binds never answer: the test reads the new binding, which
	 * {@code ctx} does not describe.
	 */
	private static @Nullable Induction analyze(LispVal bindings, List<LispVal> bodyExprs, Set<String> capturedInLet,
			WasmLispCompiler.Ctx ctx, @Nullable Function<String, WasmIntFusionCompiler.@Nullable Range> limits) {
		if (!(bindings instanceof LispCons bindingsCons) || !bindingsCons.isProperList()) {
			return null;
		}
		List<LispVal> bindingList = bindingsCons.toList();
		Set<String> seen = new HashSet<>();
		Set<String> duplicates = new HashSet<>();
		for (LispVal binding : bindingList) {
			if (binding instanceof LispCons pair && pair.car() instanceof LispSymbol name && !seen.add(name.name())) {
				duplicates.add(name.name());
			}
		}
		for (LispVal binding : bindingList) {
			if (!(binding instanceof LispCons pair) || !pair.isProperList()) {
				continue;
			}
			List<LispVal> pairParts = pair.toList();
			if (pairParts.size() != 2 || !(pairParts.get(0) instanceof LispSymbol varSym)
					|| !(WasmIntFusionCompiler.withoutThe(pairParts.get(1)) instanceof LispInteger start)) {
				continue;
			}
			String name = varSym.name();
			if (varSym.isKeyword() || duplicates.contains(name) || ctx.specialVars.contains(name)
					|| capturedInLet.contains(name) || !fits(start.value())) {
				continue;
			}
			Function<String, WasmIntFusionCompiler.@Nullable Range> outside = limits == null ? null
					: limit -> seen.contains(limit) ? null : limits.apply(limit);
			Induction induction = inductionRange(name, start.value(), bodyExprs, ctx, outside);
			if (induction != null) {
				return induction;
			}
		}
		return null;
	}

	/**
	 * The range of a variable stepped by exactly one {@code (setq VAR (+ VAR LITERAL))}
	 * that sits in the statement list of a {@code while} whose test bounds it, or null
	 * when it is not one.
	 */
	private static @Nullable Induction inductionRange(String name, long start, List<LispVal> bodyExprs,
			WasmLispCompiler.Ctx ctx, @Nullable Function<String, WasmIntFusionCompiler.@Nullable Range> limits) {
		Stepped stepped = stepped(name, bodyExprs, ctx);
		if (stepped == null) {
			return null;
		}
		long delta = stepped.delta();
		LispCons loop = stepped.loop();
		LispVal test = ((LispCons) loop.cdr()).car();
		Bound bound = boundAtLoopTop(test, name, delta > 0, false, null);
		if (bound != null) {
			if (!fits(bound.extreme())) {
				return null;
			}
			// Every value the variable can take: the initial one, and (at the widest)
			// one step past the last that passed the test. Both have to box exactly as
			// an i31.
			long last = bound.extreme() + delta;
			return fits(last) && stepped.holds(start, last)
					? new Induction(name, start, Math.min(start, last), Math.max(start, last), null) : null;
		}
		if (limits == null) {
			return null;
		}
		// A variable bound: what it can hold when the test reads it, which is what it
		// holds here only while no binding between here and the loop takes its name.
		bound = boundAtLoopTop(test, name, delta > 0, false,
				limit -> visibleAt(bodyExprs, loop, limit) ? limits.apply(limit) : null);
		if (bound == null || Math.abs(bound.extreme()) > MAX_WIDE) {
			return null;
		}
		// A counted read boxes by range, so the range need not be the i31 one.
		long last = bound.extreme() + delta;
		return stepped.holds(start, last)
				? new Induction(name, start, Math.min(start, last), Math.max(start, last), bound.limit()) : null;
	}

	/**
	 * The one {@code while} that steps a variable, the {@code setq} that does, the
	 * literal it adds each trip, and the width of the signed field the sum is taken in,
	 * if it is ({@link #signedField}): such a variable is an exact local as it stands,
	 * with no range to prove and no copy of its loop to make.
	 */
	private record Stepped(LispCons loop, LispCons step, long delta, @Nullable LispInteger field) {

		/** Whether each sum from one to the other is what the field makes of it. */
		boolean holds(long from, long to) {
			if (this.field == null || this.field.value() >= Long.SIZE) {
				return true;
			}
			int unused = Long.SIZE - (int) this.field.value();
			return from << unused >> unused == from && to << unused >> unused == to;
		}

	}

	/**
	 * The step of a variable whose one assignment in the forms is
	 * {@code (setq VAR (+ VAR LITERAL))} -- or the other spellings of {@link #stepDelta},
	 * a signed field of the sum among them, as a Java {@code i++} is -- as a direct
	 * element of one {@code while}'s body list, or null.
	 */
	private static @Nullable Stepped stepped(String name, List<LispVal> forms, WasmLispCompiler.Ctx ctx) {
		List<LispCons> writers = new ArrayList<>();
		for (LispVal form : forms) {
			collectWriters(form, name, ctx, writers);
		}
		if (writers.size() != 1) {
			// No step at all, or a second assignment that the i64 slot could not
			// represent -- and, either way, one the range proof cannot account for.
			return null;
		}
		LispCons step = writers.get(0);
		List<LispVal> stepParts = step.toList();
		if (stepParts.size() != 3 || !(stepParts.get(0) instanceof LispSymbol setq)
				|| !LispNames.SETQ.equals(setq.name()) || !isVar(stepParts.get(1), name)) {
			return null;
		}
		long delta = stepDelta(stepParts.get(2), name);
		if (delta == 0) {
			return null;
		}
		// The step has to run in STATEMENT position -- a counted variable has no boxed
		// value to hand back -- which being a direct element of a while's body list is.
		List<LispCons> loops = new ArrayList<>();
		for (LispVal form : forms) {
			collectLoopsStepping(form, step, loops);
		}
		List<LispVal> field = signedField(stepParts.get(2));
		return loops.size() == 1
				? new Stepped(loops.get(0), step, delta, field == null ? null : (LispInteger) field.get(1)) : null;
	}

	/**
	 * Every value of a binding a loop steps, where the loop's test bounds it or another
	 * counter beside it; null where neither is proven.
	 *
	 * <p>
	 * The binding starts within {@code start}, and its one assignment in the forms is a
	 * literal step in a {@code while} the forms reach through the bodies of {@code let},
	 * {@code let*}, {@code progn} and blocks alone, so that the {@code while} is entered
	 * at most once for each binding. Either its test bounds the variable against a
	 * literal or a limit of known range -- then no step leaves the bound by more than one
	 * step -- or it bounds so another variable the path binds, whose one assignment is a
	 * step of the same body: a trip begins only while that one is within its bound, each
	 * trip that ends has stepped it once, and one that does not end leaves the loop, so
	 * the trips are at most what its start and its bound leave room for, and this
	 * variable is stepped at most once a trip. A limit the path binds counts by its init
	 * where nothing assigns it; an init is read where the forms stand, clear of the names
	 * the path binds.
	 *
	 * <p>
	 * The ranges an init is read through are the declarations' ({@code knownRange}), so
	 * the range answered here holds of a correctly declared program: what keeps the
	 * variable in it checks its stores ({@code RawLocal.declared}), and a false
	 * declaration upstream is a trap there, never a value outside the range.
	 * @param name the variable
	 * @param start the range of its init
	 * @param bodyExprs the forms it is bound over
	 * @param ctx the compile context of the binding form
	 * @return the range of every value it takes, or null
	 */
	static WasmIntFusionCompiler.@Nullable Range steppedRange(String name, WasmIntFusionCompiler.Range start,
			List<LispVal> bodyExprs, WasmLispCompiler.Ctx ctx) {
		Stepped own = stepped(name, bodyExprs, ctx);
		if (own == null || own.field() != null || wide(start.lo(), start.hi()) == null) {
			return null;
		}
		java.util.Map<String, LispVal> path = new java.util.LinkedHashMap<>();
		Set<String> twice = new HashSet<>();
		if (!bindsAlongPath(bodyExprs, own.loop(), path, twice) || path.containsKey(name)) {
			return null;
		}
		Set<String> hidden = new HashSet<>(path.keySet());
		hidden.add(name);
		// What a name the path binds once starts as, read clear of the path's names.
		Function<String, WasmIntFusionCompiler.@Nullable Range> starts = bound -> {
			LispVal init = path.get(bound);
			if (init == null || twice.contains(bound) || ctx.specialVars.contains(bound)) {
				return null;
			}
			for (String other : hidden) {
				if (mentions(init, other)) {
					return null;
				}
			}
			return WasmIntFusionCompiler.knownRange(init, ctx);
		};
		Function<String, WasmIntFusionCompiler.@Nullable Range> limits = limit -> {
			if (hidden.contains(limit)) {
				return assignsName(bodyExprs, limit, ctx) ? null : starts.apply(limit);
			}
			WasmIntFusionCompiler.RawLocal raw = ctx.rawLocals.get(limit);
			return raw == null || raw.shadowed() ? null : raw.range();
		};
		LispVal test = ((LispCons) own.loop().cdr()).car();
		try {
			Bound bound = boundOf(test, name, own.delta() > 0, limits);
			if (bound != null) {
				long last = Math.addExact(bound.extreme(), own.delta());
				return wide(Math.min(start.lo(), last), Math.max(start.hi(), last));
			}
			for (String counter : path.keySet()) {
				Stepped beside = stepped(counter, bodyExprs, ctx);
				if (beside == null || beside.field() != null || beside.loop() != own.loop()) {
					continue;
				}
				WasmIntFusionCompiler.Range from = starts.apply(counter);
				Bound within = from == null ? null : boundOf(test, counter, beside.delta() > 0, limits);
				if (from == null || within == null) {
					continue;
				}
				// the trips its bound leaves the counter beside, from its first start
				long room = beside.delta() > 0 ? Math.subtractExact(within.extreme(), from.lo())
						: Math.subtractExact(from.hi(), within.extreme());
				long trips = room < 0 ? 0 : room / Math.abs(beside.delta()) + 1;
				long reach = Math.multiplyExact(trips, own.delta());
				return wide(Math.addExact(start.lo(), Math.min(0, reach)),
						Math.addExact(start.hi(), Math.max(0, reach)));
			}
		}
		catch (ArithmeticException ex) {
			// past i64: no range
		}
		return null;
	}

	/** The bound a test proves of a variable against a literal, or a limit of a range. */
	private static @Nullable Bound boundOf(LispVal test, String name, boolean ascending,
			Function<String, WasmIntFusionCompiler.@Nullable Range> limits) {
		Bound bound = boundAtLoopTop(test, name, ascending, false, null);
		if (bound == null) {
			bound = boundAtLoopTop(test, name, ascending, false, limits);
		}
		return bound == null || wide(bound.extreme(), bound.extreme()) == null ? null : bound;
	}

	// The range, or null where an end is past MAX_WIDE: spelled as a range and not
	// through Math.abs, which answers a negative number for Long.MIN_VALUE.
	private static WasmIntFusionCompiler.@Nullable Range wide(long lo, long hi) {
		return lo < -MAX_WIDE || hi > MAX_WIDE ? null : new WasmIntFusionCompiler.Range(lo, hi);
	}

	/**
	 * Whether the forms reach {@code loop} through the bodies of {@code let},
	 * {@code let*}, {@code progn} and blocks alone, collecting each binding on the way
	 * into {@code path} by its name; a name bound twice on the way goes to {@code twice}
	 * and keeps no init.
	 */
	private static boolean bindsAlongPath(List<LispVal> forms, LispCons loop, java.util.Map<String, LispVal> path,
			Set<String> twice) {
		for (LispVal form : forms) {
			if (form == loop) {
				return true;
			}
		}
		for (LispVal form : forms) {
			if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
				continue;
			}
			List<LispVal> parts = cons.toList();
			boolean binds = LispNames.LET.equals(head.name()) || LispNames.LET_STAR.equals(head.name());
			int body = binds || LispNames.BLOCK.equals(head.name()) ? 2
					: LispNames.PROGN.equals(head.name()) || LispNames.BLOCK_INTERNAL.equals(head.name()) ? 1 : -1;
			if (body < 0 || body > parts.size()) {
				continue;
			}
			java.util.Map<String, LispVal> inner = new java.util.LinkedHashMap<>();
			Set<String> innerTwice = new HashSet<>();
			if (!bindsAlongPath(parts.subList(body, parts.size()), loop, inner, innerTwice)) {
				continue;
			}
			if (binds && !(parts.get(1) instanceof LispNil)) {
				if (!(parts.get(1) instanceof LispCons bindings) || !bindings.isProperList()) {
					return false;
				}
				for (LispVal binding : bindings.toList()) {
					LispVal var = binding instanceof LispCons pair ? pair.car() : binding;
					if (!(var instanceof LispSymbol sym)) {
						return false;
					}
					LispVal init = binding instanceof LispCons pair && pair.cdr() instanceof LispCons value
							? value.car() : LispNil.INSTANCE;
					if (path.put(sym.name(), init) != null) {
						twice.add(sym.name());
					}
				}
			}
			for (java.util.Map.Entry<String, LispVal> bound : inner.entrySet()) {
				if (path.put(bound.getKey(), bound.getValue()) != null) {
					twice.add(bound.getKey());
				}
			}
			twice.addAll(innerTwice);
			return true;
		}
		return false;
	}

	/**
	 * The inclusive extreme a loop test proves of its variable, and the variable bound it
	 * read (null: a literal).
	 */
	private record Bound(long extreme, @Nullable String limit) {
	}

	/**
	 * Whether {@code loop} is reached from the forms through bodies of {@code let},
	 * {@code let*}, {@code progn} and blocks that bind no variable named {@code name}: a
	 * test there reads the binding the forms see.
	 */
	private static boolean visibleAt(List<LispVal> forms, LispCons loop, String name) {
		for (LispVal form : forms) {
			if (reaches(form, loop, name)) {
				return true;
			}
		}
		return false;
	}

	private static boolean reaches(LispVal form, LispCons loop, String name) {
		if (form == loop) {
			return true;
		}
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		int body = switch (head.name()) {
			case LispNames.LET, LispNames.LET_STAR -> parts.size() > 1 && !bindsName(parts.get(1), name) ? 2 : -1;
			case LispNames.PROGN, LispNames.BLOCK_INTERNAL -> 1;
			case LispNames.BLOCK -> 2;
			default -> -1;
		};
		return body >= 0 && body <= parts.size() && visibleAt(parts.subList(body, parts.size()), loop, name);
	}

	/** Whether a binding list may bind {@code name}; true for one this cannot read. */
	private static boolean bindsName(LispVal bindings, String name) {
		if (bindings instanceof LispNil) {
			return false;
		}
		if (!(bindings instanceof LispCons list) || !list.isProperList()) {
			return true;
		}
		for (LispVal binding : list.toList()) {
			LispVal var = binding instanceof LispCons pair ? pair.car() : binding;
			if (!(var instanceof LispSymbol sym) || name.equals(sym.name())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the value boxes exactly as an i31. Spelled as a range rather than through
	 * {@code Math.abs}, which answers a NEGATIVE number for {@code Long.MIN_VALUE} and
	 * would let that literal through.
	 */
	private static boolean fits(long value) {
		return value >= -MAX_MAGNITUDE && value <= MAX_MAGNITUDE;
	}

	/**
	 * The literal amount the value of a {@code setq} of {@code name} adds to it per
	 * iteration -- {@code (+ VAR n)}, {@code (+ n VAR)} or {@code (- VAR n)}, or the
	 * signed field of one ({@link #signedField}) -- and 0 for every other shape,
	 * including a zero step (which never terminates and never needed an unboxed counter).
	 */
	private static long stepDelta(LispVal valueExpr, String name) {
		List<LispVal> field = signedField(valueExpr);
		if (!(WasmIntFusionCompiler.withoutThe(field == null ? valueExpr : field.get(2)) instanceof LispCons value)
				|| !value.isProperList()) {
			return 0;
		}
		List<LispVal> parts = operands(value);
		if (parts.size() != 3 || !(parts.get(0) instanceof LispSymbol op)) {
			return 0;
		}
		boolean add = LispNames.ADD.equals(op.name());
		if (!add && !LispNames.SUB.equals(op.name())) {
			return 0;
		}
		if (isVar(parts.get(1), name) && parts.get(2) instanceof LispInteger by) {
			long delta = add ? by.value() : -by.value();
			return fits(delta) ? delta : 0;
		}
		// (+ n VAR) commutes; (- n VAR) reflects the variable instead of stepping it.
		if (add && isVar(parts.get(2), name) && parts.get(1) instanceof LispInteger by) {
			return fits(by.value()) ? by.value() : 0;
		}
		return 0;
	}

	/** The parts of {@code (%mask-signed-field W ..)}, W a positive literal, or null. */
	private static @Nullable List<LispVal> signedField(LispVal form) {
		if (!(WasmIntFusionCompiler.withoutThe(form) instanceof LispCons field) || !field.isProperList()
				|| !(field.car() instanceof LispSymbol op) || !LispNames.MASK_SIGNED_FIELD.equals(op.name())) {
			return null;
		}
		List<LispVal> parts = field.toList();
		return parts.size() == 3 && parts.get(1) instanceof LispInteger width && width.value() > 0 ? parts : null;
	}

	/**
	 * The elements of a form, each read through the {@code the} around it
	 * ({@link WasmIntFusionCompiler#withoutThe}).
	 */
	private static List<LispVal> operands(LispCons form) {
		List<LispVal> parts = new ArrayList<>();
		for (LispVal part : form.toList()) {
			parts.add(WasmIntFusionCompiler.withoutThe(part));
		}
		return parts;
	}

	private static boolean isVar(LispVal form, String name) {
		return form instanceof LispSymbol sym && name.equals(sym.name());
	}

	/**
	 * Every {@code while} whose body list holds {@code step} ITSELF (by identity). One
	 * means the step is a statement of exactly that loop; anything else -- none, or a
	 * hand-built AST that shares the cons between two loops -- is a shape the range proof
	 * cannot follow.
	 */
	private static void collectLoopsStepping(LispVal form, LispCons step, List<LispCons> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head && LispNames.WHILE.equals(head.name()) && cons.isProperList()) {
			List<LispVal> parts = cons.toList();
			for (int i = 2; i < parts.size(); i++) {
				if (parts.get(i) == step) {
					out.add(cons);
					break;
				}
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			collectLoopsStepping(cell.car(), step, out);
			cur = cell.cdr();
		}
	}

	/**
	 * The inclusive extreme the variable is known to hold whenever the loop test passes
	 * -- the largest value for an ascending step, the smallest for a descending one -- or
	 * null when the test proves no such bound.
	 *
	 * <p>
	 * A conjunction is enough: whichever conjunct bounds the variable, failing it ends
	 * the loop before the step runs again. A NEGATED conjunction is not (it is a
	 * disjunction of negations, and a bound from one disjunct proves nothing), so the
	 * recursion into {@code and} only happens on the positive side.
	 */
	@org.jspecify.annotations.Nullable
	private static Bound boundAtLoopTop(LispVal test, String name, boolean ascending, boolean negated,
			@Nullable Function<String, WasmIntFusionCompiler.@Nullable Range> limits) {
		if (!(WasmIntFusionCompiler.withoutThe(test) instanceof LispCons cons) || !cons.isProperList()
				|| !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		List<LispVal> parts = operands(cons);
		String op = head.name();
		if ((LispNames.NOT.equals(op) || LispNames.NULL.equals(op)) && parts.size() == 2) {
			return boundAtLoopTop(parts.get(1), name, ascending, !negated, limits);
		}
		if (!negated && LispNames.AND.equals(op)) {
			for (int i = 1; i < parts.size(); i++) {
				Bound bound = boundAtLoopTop(parts.get(i), name, ascending, false, limits);
				if (bound != null) {
					return bound;
				}
			}
			return null;
		}
		if (parts.size() != 3) {
			return null;
		}
		// Normalize to "VAR op LIMIT", then apply the pending negation. Negating a
		// comparison is sound because both operands are integers -- the variable by
		// construction, the other by this very test or by its range -- so there is no
		// NaN to make an operator and its negation both false.
		String effective;
		LispVal other;
		if (isVar(parts.get(1), name) && !isVar(parts.get(2), name)) {
			effective = op;
			other = parts.get(2);
		}
		else if (isVar(parts.get(2), name) && !isVar(parts.get(1), name)) {
			effective = mirror(op);
			other = parts.get(1);
		}
		else {
			return null;
		}
		long limit;
		String limitName = null;
		if (other instanceof LispInteger literal) {
			if (limits != null || !fits(literal.value())) {
				return null;
			}
			limit = literal.value();
		}
		else if (limits != null && other instanceof LispSymbol sym && !sym.isKeyword()
				&& limits.apply(sym.name()) instanceof WasmIntFusionCompiler.Range range) {
			// The bound's extreme over every value the variable can hold.
			limit = ascending ? range.hi() : range.lo();
			limitName = sym.name();
		}
		else {
			return null;
		}
		if (effective == null) {
			return null;
		}
		if (negated) {
			effective = negate(effective);
		}
		if (effective == null) {
			return null;
		}
		Long extreme;
		if (ascending) {
			extreme = switch (effective) {
				case LispNames.LT -> limit - 1;
				case LispNames.LE -> limit;
				default -> null;
			};
		}
		else {
			extreme = switch (effective) {
				case LispNames.GT -> limit + 1;
				case LispNames.GE -> limit;
				default -> null;
			};
		}
		return extreme == null ? null : new Bound(extreme, limitName);
	}

	/** The operator with its operands swapped. */
	@org.jspecify.annotations.Nullable
	private static String mirror(String op) {
		return switch (op) {
			case LispNames.LT -> LispNames.GT;
			case LispNames.GT -> LispNames.LT;
			case LispNames.LE -> LispNames.GE;
			case LispNames.GE -> LispNames.LE;
			default -> null;
		};
	}

	/** The operator that holds exactly when this one fails. */
	@org.jspecify.annotations.Nullable
	private static String negate(String op) {
		return switch (op) {
			case LispNames.LT -> LispNames.GE;
			case LispNames.GE -> LispNames.LT;
			case LispNames.GT -> LispNames.LE;
			case LispNames.LE -> LispNames.GT;
			default -> null;
		};
	}

	/**
	 * The variable a {@code let}'s counted loop would be bounded by, were it a fixnum: an
	 * ordinary local of the function that the body neither assigns nor captures, to be
	 * tested once where the {@code let} starts and the {@code let} compiled twice
	 * ({@link WasmFixnumVersioning#compileTwice}) -- the counted loop for a fixnum, as
	 * written for any other value. Null when the {@code let} is not such a loop or may
	 * not be copied: at the size level, at top level, in a copy for other values, around
	 * a closure or a body over {@link WasmDotimesCompiler#MAX_VERSIONED_CONSES}. The
	 * variable is tested before the bindings' inits run, which may not assign it either.
	 */
	static @Nullable String versionedLimit(LispVal bindings, List<LispVal> bodyExprs, Set<String> capturedInLet,
			WasmLispCompiler.Ctx ctx) {
		if (!copiesAllowed(ctx) || !(bindings instanceof LispCons bindingList) || !bindingList.isProperList()) {
			return null;
		}
		List<LispVal> copied = new ArrayList<>();
		for (LispVal binding : bindingList.toList()) {
			if (binding instanceof LispCons pair && pair.cdr() instanceof LispCons init) {
				copied.add(init.car());
			}
		}
		copied.addAll(bodyExprs);
		if (FreeVarAnalyzer.createsAClosure(copied)) {
			return null;
		}
		Induction induction = analyze(bindings, bodyExprs, capturedInLet, ctx,
				name -> versionable(name, copied, ctx) ? FIXNUMS : null);
		return induction != null && withinCopyCap(induction, bodyExprs, copied, ctx) ? induction.limit() : null;
	}

	/** The range of a fixnum: what a limit tested for one holds. */
	private static final WasmIntFusionCompiler.Range FIXNUMS = new WasmIntFusionCompiler.Range(
			WasmBignumRuntimeBuilder.I31_MIN, WasmBignumRuntimeBuilder.I31_MAX);

	private static boolean copiesAllowed(WasmLispCompiler.Ctx ctx) {
		return WasmIntFusionCompiler.speedTradesEnabled(ctx) && !ctx.declinesFixnumVersions && !ctx.topLevel
				&& !ctx.dynamic && ctx.asyncResume == null && !Boolean.getBoolean("rontolisp.debug.norawlocals");
	}

	/** Whether a fixnum test can stand for the variable over the forms. */
	private static boolean versionable(String name, List<LispVal> forms, WasmLispCompiler.Ctx ctx) {
		return ctx.locals.containsKey(name) && !ctx.boxedVars.contains(name) && !ctx.specialVars.contains(name)
				&& !ctx.rawLocals.containsKey(name) && !ctx.f64Locals.containsKey(name)
				&& !assignsName(forms, name, ctx);
	}

	/**
	 * Whether the loop is worth compiling twice ({@link Stepped}) and small enough to:
	 * its forms but the test and the step hold what a {@code dotimes} body may
	 * ({@link WasmDotimesCompiler}).
	 */
	private static boolean withinCopyCap(Induction induction, List<LispVal> bodyExprs, List<LispVal> copied,
			WasmLispCompiler.Ctx ctx) {
		Stepped stepped = stepped(induction.name(), bodyExprs, ctx);
		if (stepped == null || stepped.field() != null) {
			return false;
		}
		LispVal test = ((LispCons) stepped.loop().cdr()).car();
		int cap = WasmDotimesCompiler.MAX_VERSIONED_CONSES
				+ WasmDotimesCompiler.conses(List.of(test), Integer.MAX_VALUE)
				+ WasmDotimesCompiler.conses(List.of(stepped.step()), Integer.MAX_VALUE);
		return WasmDotimesCompiler.conses(copied, cap) <= cap;
	}

	/**
	 * Compiles {@code (let ((VAR START)) (let ((LIMIT FORM)) BODY...))} -- the head
	 * {@code loop}'s {@code for VAR from START below FORM} lowers to, the limit bound
	 * after the variable -- with the variable counted, or returns false having emitted
	 * nothing. The limit form does not read the variable and the start is a literal, so
	 * evaluating the limit first changes nothing; it then stands for the loop test as an
	 * exact local: unboxed once over its known range
	 * ({@link WasmIntFusionCompiler#knownRange}), or tested for a fixnum and the inner
	 * {@code let} compiled twice, the expansion's way for any other value
	 * ({@link #versionedLimit}'s conditions). A limit form that is a variable the body
	 * leaves alone is an exact local over the counted copy too, so a nested loop over it
	 * is counted with no test of its own.
	 * @param let the outer {@code let}
	 * @param ctx the compile context
	 * @param forEffect whether the value is discarded
	 * @param tail whether the form is in tail position
	 * @return whether it was compiled
	 */
	static boolean compileOverBoundLimit(LispCons let, WasmLispCompiler.Ctx ctx, boolean forEffect, boolean tail) {
		if (!WasmIntFusionCompiler.speedTradesEnabled(ctx) || ctx.topLevel || ctx.dynamic || ctx.asyncResume != null
				|| Boolean.getBoolean("rontolisp.debug.norawlocals") || !let.isProperList()) {
			return false;
		}
		List<LispVal> parts = let.toList();
		if (parts.size() != 3 || !(parts.get(1) instanceof LispCons outerBindings) || !outerBindings.isProperList()
				|| outerBindings.toList().size() != 1 || !(outerBindings.car() instanceof LispCons counter)
				|| !(counter.car() instanceof LispSymbol var) || !(parts.get(2) instanceof LispCons inner)
				|| !inner.isProperList() || !(inner.car() instanceof LispSymbol innerHead)
				|| !LispNames.LET.equals(innerHead.name())) {
			return false;
		}
		List<LispVal> innerParts = inner.toList();
		if (innerParts.size() < 3 || !(innerParts.get(1) instanceof LispCons innerBindings)
				|| !innerBindings.isProperList() || innerBindings.toList().size() != 1
				|| !(innerBindings.car() instanceof LispCons limitPair) || !limitPair.isProperList()
				|| limitPair.toList().size() != 2 || !(limitPair.car() instanceof LispSymbol limitSym)
				|| limitSym.isKeyword() || ctx.specialVars.contains(limitSym.name())
				|| limitSym.name().equals(var.name())) {
			return false;
		}
		String limit = limitSym.name();
		LispVal limitForm = limitPair.toList().get(1);
		List<LispVal> body = innerParts.subList(2, innerParts.size());
		if (body.get(0) instanceof LispCons first && first.car() instanceof LispSymbol firstHead
				&& LispNames.DECLARE.equals(firstHead.name())) {
			// A declaration would move from the limit's binding to the variable's.
			return false;
		}
		if (mentions(limitForm, var.name()) || FreeVarAnalyzer.createsAClosure(body) || assignsName(body, limit, ctx)) {
			return false;
		}
		WasmIntFusionCompiler.Range known = WasmIntFusionCompiler.knownRange(limitForm, ctx);
		WasmIntFusionCompiler.Range range = known != null ? known : FIXNUMS;
		Induction induction = analyze(outerBindings, body, Set.of(), ctx, name -> name.equals(limit) ? range : null);
		if (induction == null || known == null && (!copiesAllowed(ctx) || !withinCopyCap(induction, body, body, ctx))) {
			return false;
		}
		// The variable's let, its body the limit's.
		LispCons counted = new LispCons(let.car(), new LispCons(outerBindings, ((LispCons) inner.cdr()).cdr()));
		int savedNextI64Local = ctx.nextI64Local;
		Map<String, Integer> savedLocals = ctx.locals;
		if (known != null) {
			ctx.tailPosition = false;
			WasmIntFusionCompiler.compileKnownRaw(limitForm, known, ctx);
			compileOverExactLimit(counted, limit, null, known, ctx, forEffect, tail);
			ctx.nextI64Local = savedNextI64Local;
			return true;
		}
		am.ik.wasm.WasmWriter w = ctx.writer;
		w.write(Instruction.BLOCK);
		if (forEffect) {
			w.write(WasmLispCompiler.BLOCKTYPE_EMPTY);
		}
		else {
			w.writeRefType(true, Type.EQ);
		}
		ctx.wasmCtrlDepth++;
		ctx.tailPosition = false;
		WasmExprCompiler.compileExpr(limitForm, ctx);
		int valueSlot = ctx.allocTemp();
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(valueSlot);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.wasmCtrlDepth++;
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(valueSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(valueSlot);
		WasmEmitHelper.castI31GetS(ctx);
		w.write(Instruction.I64_EXTEND_S_I32);
		compileOverExactLimit(counted, limit, WasmDotimesCompiler.fixnumCount(limitForm, var.name(), body, ctx),
				FIXNUMS, ctx, forEffect, tail);
		w.write(Instruction.BR, 1);
		ctx.wasmCtrlDepth--;
		w.write(Instruction.END);
		// Any other value: the limit an ordinary local holding it, and no further copy
		// of a loop inside.
		WasmShadowedNames outer = WasmShadowedNames.shadow(List.of(limit), ctx);
		ctx.locals = new java.util.HashMap<>(savedLocals);
		ctx.bindLocal(limit, valueSlot);
		boolean savedDeclines = ctx.declinesFixnumVersions;
		ctx.declinesFixnumVersions = true;
		WasmLetCompiler.compile(counted, ctx, forEffect, tail);
		ctx.declinesFixnumVersions = savedDeclines;
		ctx.locals = savedLocals;
		outer.restore(ctx);
		ctx.wasmCtrlDepth--;
		w.write(Instruction.END);
		ctx.nextI64Local = savedNextI64Local;
		return true;
	}

	/**
	 * Compiles the variable's {@code let} with the limit -- the i64 on the stack -- an
	 * exact local over {@code range}, and so the {@code alias} the limit form read, if
	 * any.
	 */
	private static void compileOverExactLimit(LispCons counted, String limit, @Nullable String alias,
			WasmIntFusionCompiler.Range range, WasmLispCompiler.Ctx ctx, boolean forEffect, boolean tail) {
		int slot = ctx.allocI64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
		List<String> names = alias == null ? List.of(limit) : List.of(limit, alias);
		Map<String, Integer> savedLocals = ctx.locals;
		WasmShadowedNames outer = WasmShadowedNames.shadow(names, ctx);
		ctx.locals = new java.util.HashMap<>(savedLocals);
		Map<String, WasmIntFusionCompiler.RawLocal> rawLocals = new java.util.HashMap<>(ctx.rawLocals);
		for (String name : names) {
			ctx.locals.remove(name);
			rawLocals.put(name, WasmIntFusionCompiler.RawLocal.exact(slot, range.lo(), range.hi()));
		}
		ctx.rawLocals = rawLocals;
		WasmLetCompiler.compile(counted, ctx, forEffect, tail);
		ctx.locals = savedLocals;
		outer.restore(ctx);
	}

	/**
	 * Emits the binding of a counted variable: the literal start straight into a fresh
	 * i64 slot, with no ordinary local and no boxed shadow behind it.
	 */
	static WasmIntFusionCompiler.RawLocal compileBinding(Induction induction, WasmLispCompiler.Ctx ctx) {
		int slot = ctx.allocI64Temp();
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(induction.start());
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
		return WasmIntFusionCompiler.RawLocal.counted(slot, induction.lo(), induction.hi());
	}

	/**
	 * Emits the step of a counted variable: an {@code i64.add} into the slot, with no
	 * overflow check and no re-box, because the loop test bounds the result
	 * ({@link #isInductionVariable}).
	 *
	 * <p>
	 * Reaching this with any other value shape means the eligibility scan and the emitter
	 * disagree -- and a counted variable has no shadow to fall back into -- so it throws
	 * rather than inventing a representation.
	 */
	static void compileStep(String name, LispVal valueExpr, WasmIntFusionCompiler.RawLocal raw,
			WasmLispCompiler.Ctx ctx) {
		long delta = stepDelta(valueExpr, name);
		if (delta == 0) {
			throw new IllegalStateException("a counted loop variable cannot be assigned: " + name);
		}
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(raw.i64Slot());
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(delta);
		ctx.writer.write(Instruction.I64_ADD);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(raw.i64Slot());
	}

	/**
	 * The value form of every assignment of {@code name} in the forms, when each writer
	 * is a {@code setq}/{@code setf} assigning it as a bare symbol or an
	 * {@code incf}/{@code decf} of it, which is such a {@code setf}
	 * ({@code LispMacroExpander.modifiedVariableValue}); null when any other writer could
	 * assign it ({@link AssignedVariables#writes}: a {@code psetq}, a place through it).
	 * As blind to scope and quoting as the counted scan, which can only find more
	 * writers.
	 * @param forms the forms the name is bound over
	 * @param name the variable
	 * @param ctx the compile context
	 * @return the assigned value forms, or null
	 */
	static @org.jspecify.annotations.Nullable List<LispVal> plainAssignedValues(List<LispVal> forms, String name,
			WasmLispCompiler.Ctx ctx) {
		List<LispCons> writers = new ArrayList<>();
		for (LispVal form : forms) {
			collectWriters(form, name, ctx, writers);
		}
		List<LispVal> values = new ArrayList<>();
		for (LispCons writer : writers) {
			List<LispVal> parts = writer.toList();
			String op = ((LispSymbol) writer.car()).name();
			LispVal stepped = am.ik.rontolisp.macro.LispMacroExpander.modifiedVariableValue(writer);
			if (stepped != null) {
				// an incf or decf of the variable: the setq of its sum or difference
				values.add(stepped);
				continue;
			}
			if (!LispNames.SETQ.equals(op) && !LispNames.SETF.equals(op) || parts.size() % 2 != 1) {
				return null;
			}
			for (int i = 1; i + 1 < parts.size(); i += 2) {
				LispVal place = parts.get(i);
				if (place instanceof LispSymbol sym && name.equals(sym.name())) {
					values.add(parts.get(i + 1));
				}
				else if (writesName(place, name)) {
					return null;
				}
			}
		}
		return values;
	}

	/** Whether any form in the list could assign {@code name}. */
	static boolean assignsName(List<LispVal> forms, String name, WasmLispCompiler.Ctx ctx) {
		for (LispVal form : forms) {
			List<LispCons> writers = new ArrayList<>();
			collectWriters(form, name, ctx, writers);
			if (!writers.isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Every node in the tree that ASSIGNS {@code name} -- the modify form itself, so a
	 * caller can ask what shape it has and where it sits. Deliberately blind to lexical
	 * scope and to quoting: an inner binding's assignment also lands here, which only
	 * narrows eligibility.
	 */
	private static void collectWriters(LispVal form, String name, WasmLispCompiler.Ctx ctx, List<LispCons> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head && cons.isProperList()
				&& AssignedVariables.writes(head.name(), ctx.restartMode)) {
			for (LispVal place : AssignedVariables.places(head.name(), cons.toList())) {
				if (writesName(place, name)) {
					out.add(cons);
					break;
				}
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			collectWriters(cell.car(), name, ctx, out);
			cur = cell.cdr();
		}
	}

	/**
	 * Whether writing through this place could write the VARIABLE {@code name}.
	 *
	 * <p>
	 * A bare symbol place is the variable itself. A place FORM writes its own sub-place
	 * -- {@code (setf (getf pl k) v)} stores back through {@code pl}, {@code (setf (ldb
	 * spec x) v)} through {@code x}, {@code (setf (aref s i) c)} through {@code s} when
	 * {@code s} turns out to be a string. For the indexed accessors below the sub-place
	 * is a known argument and the rest are pure subscript/key READS, which is what keeps
	 * the overwhelmingly common {@code (dotimes (i 16) (setf (aref buf i) 0))} eligible;
	 * every other accessor is treated as writing anything it mentions.
	 */
	private static boolean writesName(LispVal place, String name) {
		if (place instanceof LispSymbol sym) {
			return name.equals(sym.name());
		}
		if (!(place instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			// Not a place shape this knows how to read: assume it writes anything it
			// mentions (an atom that is not a symbol writes nothing).
			return mentions(place, name);
		}
		List<LispVal> parts = cons.toList();
		int subPlace = switch (head.name()) {
			// (aref a i...) / (svref v i) / (elt s i) / (char s i) / (schar s i) /
			// (row-major-aref a k) / (vec:aref v i) / (fill-pointer v) / (subseq s a b)
			case LispNames.AREF, LispNames.SVREF, LispNames.ELT, LispNames.CHAR, LispNames.SCHAR,
					LispNames.ROW_MAJOR_AREF, LispNames.VEC_QUALIFIED_AREF, LispNames.FILL_POINTER, LispNames.SUBSEQ ->
				1;
			// (the type place)
			case LispNames.THE -> 2;
			// (gethash key table [default]) -- the TABLE is the sub-place.
			case LispNames.GETHASH -> 2;
			// (values place...) -- setf distributes over every one of them.
			case LispNames.VALUES -> -1;
			default -> 0;
		};
		if (subPlace == -1) {
			for (int i = 1; i < parts.size(); i++) {
				if (writesName(parts.get(i), name)) {
					return true;
				}
			}
			return false;
		}
		if (subPlace == 0) {
			// An accessor with no known sub-place: assume anything it mentions.
			return mentions(cons, name);
		}
		return subPlace < parts.size() && writesName(parts.get(subPlace), name);
	}

	/** Whether the symbol occurs anywhere in the form. */
	private static boolean mentions(LispVal form, String name) {
		if (form instanceof LispSymbol sym) {
			return name.equals(sym.name());
		}
		LispVal cur = form;
		while (cur instanceof LispCons cell) {
			if (mentions(cell.car(), name)) {
				return true;
			}
			cur = cell.cdr();
		}
		return cur instanceof LispSymbol tail && name.equals(tail.name());
	}

}
