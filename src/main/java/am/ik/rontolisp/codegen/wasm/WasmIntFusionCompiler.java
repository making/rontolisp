package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.ArgumentOrder;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import org.jspecify.annotations.Nullable;

/**
 * Fuses a nested integer arithmetic/bitwise expression tree ({@code + - * mod rem logand
 * logior logxor lognot ash}, plus {@code 1+}/{@code 1-}) into ONE unboxed evaluation: the
 * leaves are evaluated once into scratch locals, the interior stays raw {@code i64} on
 * the wasm stack, and only the root result boxes through {@code _int_new}. Without this,
 * every interior operation of {@code (logand (+ a b) mask)} pays its own generic-helper
 * call plus an unbox/re-box round trip -- and outside the i31 range each re-box ALLOCATES
 * a {@code TYPE_BIGNUM}, which is what dominated the SHA-256 profile.
 *
 * <p>
 * Exactness is preserved by construction: the fast path is guarded per leaf ({@code
 * _fx_val} bails on anything but an i31 / {@code TYPE_BIGNUM}) and per checked operation
 * ({@code _fx_add/_fx_sub/_fx_mul/_fx_ash} bail on i64 overflow,
 * {@link WasmFxRuntimeBuilder}); any bail branches to a fallback that recomputes the
 * whole tree from the SAME leaf locals through the generic {@code _rat_*}/{@code _big_*}
 * helpers -- identical results (including bignum promotion and the narrowest-tier
 * invariant, {@code .kb/wasm-bignum.md}), the leaves' side effects run exactly once, and
 * a float or ratio reaching a fused site simply always takes the fallback. A tree
 * carrying a syntactic complex never fuses at all ({@code containsComplex} voids the
 * proof up front): the same fallback would signal for a holder through the real-only
 * helpers instead of answering complex. A node whose immediate argument is a literal
 * double keeps the existing f64 path (it becomes an unfused leaf), matching
 * {@code WasmLispCompiler.hasDoubleLiteral}.
 *
 * <p>
 * Fusion triggers only for trees with at least two fusable operations (a single operation
 * is already one generic call today) and stays out of async resume bodies (their
 * spine/hoist analysis owns the argument shapes there).
 */
final class WasmIntFusionCompiler {

	/**
	 * Trees past these bounds fall back to the generic per-op path: the fused site emits
	 * the tree twice (fast + fallback), and emitted body size must stay bounded
	 * (.kb/wasm-function-body-size.md).
	 */
	private static final int MAX_EXPR_LEAVES = 32;

	private static final int MAX_OPS = 64;

	/**
	 * How many leaf checks the boundaries of one site may run between them
	 * ({@code planOrder}): a tree whose nested operations complete in front of one
	 * observable leaf after another would re-check them at each, so past this the site
	 * declines, and the generic per-operation path keeps the order by construction.
	 */
	private static final int MAX_ORDER_CHECKS = 2 * MAX_EXPR_LEAVES;

	private WasmIntFusionCompiler() {
	}

	/**
	 * Whether this module emits the two speed-for-size trades this file implements --
	 * fusion itself (a fused site emits its tree TWICE, once raw and once through the
	 * generic helpers) and the unboxed dual-representation locals that feed it
	 * ({@link WasmLetCompiler}'s eligibility scan asks here too). {@code false} only
	 * under {@code --optimize=size}, where a site is still fused when that is the smaller
	 * of its two emissions ({@link WasmSizeChoice}).
	 *
	 * <p>
	 * <strong>One switch for both, deliberately.</strong> An unboxed local's whole payoff
	 * is being read raw inside a fused tree and stored raw from one; with fusion off
	 * every assignment would bail into the boxed shadow and every read would go through
	 * {@code _ub_read}. Measured, that half-configuration is dominated on BOTH axes --
	 * larger than declining both, slower than keeping both
	 * ({@code .kb/optimize-dead-code-elimination.md}, "What {@code SIZE} declines"), so
	 * it is a configuration nobody can want and it gets no spelling. A leaf's copy for a
	 * filled cell declines both too ({@link WasmLeafVersioning}).
	 * @param ctx the compilation context
	 * @return {@code true} when the trades are emitted
	 */
	static boolean speedTradesEnabled(WasmLispCompiler.Ctx ctx) {
		return !ctx.optimize.prefersSizeOverSpeed() && !ctx.declinesSpeedTrades;
	}

	/**
	 * Whether a site is classified at all: at the speed levels to be fused, under
	 * {@code --optimize=size} to be measured against its unfused path
	 * ({@link WasmSizeChoice}), which it replaces only when smaller. Not in an async
	 * resume body, nor in the cold copy of a leaf.
	 */
	private static boolean sitesConsidered(WasmLispCompiler.Ctx ctx) {
		return ctx.asyncResume == null && (speedTradesEnabled(ctx) || WasmSizeChoice.applies(ctx));
	}

	/** The forms a site's fused emission compiles for its leaves. */
	private static List<LispVal> leafForms(List<Node> leaves) {
		List<LispVal> forms = new ArrayList<>();
		for (Node leaf : leaves) {
			if (leaf instanceof ExprLeaf e) {
				forms.add(e.expr);
			}
			else if (leaf instanceof ArefLeaf a) {
				forms.add(a.arrayExpr);
			}
		}
		return forms;
	}

	private sealed interface Node permits OpNode, ConstLeaf, ExprLeaf, ArefLeaf, RawLeaf, CelledCall {

	}

	/**
	 * An unboxed (dual-representation) local variable: {@code
	 * i64Slot} holds the raw value and {@code shadowSlot} (an ordinary eqref local) holds
	 * the module's raw-local SENTINEL (a private TYPE_CELL instance,
	 * {@code Ctx.rawSentinelGlobalIndex}) while the raw value is authoritative. An
	 * assignment whose fused fast path succeeds stores raw and sets the shadow to the
	 * sentinel; a bailing assignment (overflow promotion, a non-integer value) stores the
	 * boxed result into the shadow instead -- so "shadow != sentinel" means "use the
	 * shadow, whatever it is, INCLUDING nil/null" (null cannot be the marker: nil IS
	 * null, and a local assigned nil must read back as nil, not as the stale raw slot).
	 * Registered per eligible {@code let} binding by {@link WasmLetCompiler}.
	 *
	 * <p>
	 * {@code counted} marks the OTHER flavour: a counted loop's induction variable
	 * ({@link WasmDotimesCompiler}), which has NO shadow slot at all
	 * ({@code shadowSlot < 0}). Its bound is a literal, it starts at zero and the only
	 * assignment anywhere is the loop's own {@code +1} step, so the i64 slot is
	 * authoritative at every point and its value provably stays inside the i31 fixnum
	 * range -- every guard, every bail and every {@code _ub_read} the dual representation
	 * needs is statically dead. That is what makes it a size AND speed win at every
	 * optimize level, where the dual representation is a speed-for-size trade
	 * {@code --optimize=size} declines.
	 *
	 * <p>
	 * The third flavour, {@code exact}, has no shadow either but is ASSIGNABLE: a binding
	 * every assignment of which -- its init included -- answers an integer in
	 * {@code [lo, hi]} whatever path computes it ({@link #valueRange}, e.g. a
	 * {@code mod32+}'s masked root or a declared {@code (unsigned-byte 32)} vector's
	 * element). Its slot is authoritative at every point: a fused store writes it raw and
	 * a bailing one unboxes the fallback's value into it, so its reads need no sentinel
	 * test and its value carries a range the fast paths read checks off ({@link #range}).
	 * {@code [lo, hi]} is every flavour's range: the counted variable's loop bounds, the
	 * exact one's proof, and all of i64 for the dual one (meaningful only while its slot
	 * is authoritative).
	 *
	 * <p>
	 * {@code checked} marks an exact local whose range a declaration gives
	 * ({@link #declared}) rather than a proof: a store checks what the stored value's
	 * shape does not prove and traps outside the range ({@link #compileRawStore}), so the
	 * range holds whenever it is read.
	 *
	 * <p>
	 * A boxed read of an exact local boxes its slot ({@link #emitBoxRanged}). Where
	 * nothing assigns the variable after its first value and that value came in a box,
	 * {@code boxSlot} is the ordinary local that still holds it, and the read is that
	 * local; {@code boxedByCall} marks a variable read boxed more often than raw, whose
	 * box is then a call rather than in line.
	 */
	record RawLocal(int i64Slot, int shadowSlot, boolean counted, long lo, long hi, boolean checked, int boxSlot,
			boolean boxedByCall) {

		RawLocal {
			if (counted && shadowSlot >= 0) {
				throw new IllegalArgumentException("a counted raw local has no shadow slot");
			}
			if (lo > hi) {
				throw new IllegalArgumentException("an empty range: [" + lo + ", " + hi + "]");
			}
			if (checked && (counted || shadowSlot >= 0)) {
				throw new IllegalArgumentException("only an exact raw local is checked");
			}
			if (boxSlot >= 0 && (counted || shadowSlot >= 0)) {
				throw new IllegalArgumentException("only an exact raw local keeps its box");
			}
		}

		/** The dual-representation flavour: an i64 slot plus its boxed shadow. */
		static RawLocal dual(int i64Slot, int shadowSlot) {
			return new RawLocal(i64Slot, shadowSlot, false, Long.MIN_VALUE, Long.MAX_VALUE, false, -1, false);
		}

		/**
		 * The counted-loop flavour: an i64 slot that is always authoritative and that
		 * nothing but its loop's step assigns, its value within {@code [lo, hi]}.
		 */
		static RawLocal counted(int i64Slot, long lo, long hi) {
			return new RawLocal(i64Slot, -1, true, lo, hi, false, -1, false);
		}

		/**
		 * The exact flavour: an assignable i64 slot that is always authoritative, every
		 * value it is assigned an integer within {@code [lo, hi]}.
		 */
		static RawLocal exact(int i64Slot, long lo, long hi) {
			return new RawLocal(i64Slot, -1, false, lo, hi, false, -1, false);
		}

		/**
		 * The exact flavour over a declared range: every store checks what its value's
		 * shape does not prove.
		 */
		static RawLocal declared(int i64Slot, long lo, long hi) {
			return new RawLocal(i64Slot, -1, false, lo, hi, true, -1, false);
		}

		/**
		 * The same local, whose value nothing assigns again and an ordinary local holds
		 * boxed.
		 * @param slot that local, or -1 for none
		 */
		RawLocal boxedIn(int slot) {
			return slot < 0 ? this : new RawLocal(this.i64Slot, this.shadowSlot, this.counted, this.lo, this.hi,
					this.checked, slot, this.boxedByCall);
		}

		/** The same local, boxed by a call. */
		RawLocal boxedByCalls() {
			return new RawLocal(this.i64Slot, this.shadowSlot, this.counted, this.lo, this.hi, this.checked,
					this.boxSlot, true);
		}

		/** The range every value of the local lies in. */
		Range range() {
			return new Range(lo, hi);
		}

		/** Whether a boxed shadow can hold the value instead of the slot. */
		boolean shadowed() {
			return shadowSlot >= 0;
		}

		/** Whether every value the slot can hold boxes as an i31. */
		boolean fixnum() {
			return lo >= I31_MIN && hi <= I31_MAX;
		}
	}

	/**
	 * A fused operation. {@code source} is the innermost form read from a file it
	 * evaluates under and {@code owner} the defun whose body holds that form
	 * ({@code null} for the function the tree compiles in): where
	 * {@code --report-locations} places a condition its generic helper signals
	 * ({@link WasmUncaughtLocations#enterOperation}).
	 */
	private record OpNode(String op, List<Node> args, @Nullable LispCons source,
			@Nullable String owner) implements Node {
	}

	/**
	 * {@code (%mask-signed-field 64 (ash (logand a 2^64-1) (- n)))} over {@code (a, n)},
	 * {@code n} from 0 to 63 ({@link LispMacroExpander#unsignedShift}): a Java
	 * {@code long >>>}, one {@code i64.shr_u}. Its {@code a} is {@code (logand x -1)},
	 * the application that signals where the masking {@code logand} would for a
	 * non-integer {@code x}, in its place in the interpreter's order.
	 */
	private static final String USHR = "%ushr";

	private record ConstLeaf(long value) implements Node {
	}

	private static final class ExprLeaf implements Node {

		final LispVal expr;

		/**
		 * The range a declaration gives the value ({@link #trustedRange}), or null: a
		 * trusted leaf unboxes without a bail and traps on what contradicts it
		 * ({@link #emitTrustedUnbox}).
		 */
		@Nullable Range trusted;

		int slot = -1;

		int i64Slot = -1;

		ExprLeaf(LispVal expr, @Nullable Range trusted) {
			this.expr = expr;
			this.trusted = trusted;
		}

	}

	/**
	 * A rank-1 {@code (aref a i)} leaf: the array evaluates once into a scratch local,
	 * and the fast path reads the element RAW when the array is a packed integer vector
	 * -- no {@code _int_new} box, which for an out-of-i31 {@code (unsigned-byte 32)}
	 * element deletes a {@code TYPE_BIGNUM} allocation per read. Any other array shape
	 * (or a non-i31 index) bails to the fallback, which reruns the ordinary aref dispatch
	 * from the SAME locals.
	 *
	 * <p>
	 * The INDEX is an ordinary operand of the tree ({@link #arefLeaf}): a literal folds,
	 * an unboxed local reads its snapshot and an arithmetic index is computed raw before
	 * the read, so {@code (aref a (+ i 1))} boxes no index; the fallback computes it
	 * generically.
	 */
	private static final class ArefLeaf implements Node {

		final LispVal arrayExpr;

		@Nullable Node indexNode;

		int arrSlot = -1;

		/** The fallback's boxed index, unless the index is an expression leaf's own. */
		int idxSlot = -1;

		int i64Slot = -1;

		/** As {@link OpNode#source}: where the generic read's condition is reported. */
		final @Nullable LispCons source;

		final @Nullable String owner;

		/**
		 * The packed integer-vector type a declaration pins the array to
		 * ({@link WasmArrayCompiler#arrayKindOfExpr}), or -1: the read then tests that
		 * ONE representation where it would test all three widths three times over.
		 */
		final int packedType;

		/**
		 * Whether the read reports what it cannot read itself instead of bailing
		 * ({@link #markDirectReads}): an array of another representation traps on the
		 * declaration's cast, an index out of the bound calls the generic read, which
		 * signals.
		 */
		boolean direct;

		/**
		 * Whether {@link #packedType} is a constant's vector ({@code Ctx.constantArrays})
		 * rather than a declaration's: the read then tests for it, the global holding
		 * nothing before the definition runs, and knows its {@link #length}.
		 */
		final boolean constant;

		/**
		 * The vector's length when {@link #constant}, the dimension a declaration of a
		 * packed vector spells ({@code DeclaredArrayTypes.Pin#length}), else -1: a direct
		 * read of an index its range proves below it keeps the engine's check alone.
		 */
		final int length;

		/**
		 * Whether a declaration lets {@code nil} stand in for the array
		 * ({@code DeclaredArrayTypes.Pin#orNull}): a direct read then tests for it, which
		 * the generic read reports, where the declaration's cast would trap.
		 */
		final boolean orNull;

		/**
		 * Whether a declaration pins the array to the general representation, whose
		 * element a read takes off the vector's storage ({@link #emitGeneralArefRead}).
		 */
		final boolean general;

		/**
		 * The integers a general array's elements are, by the declaration of the array
		 * ({@code DeclaredArrayTypes.Pin#elements}) or a {@code the} of the read, or
		 * null: the element is then taken in that range and checked against it
		 * ({@link #emitTrustedUnbox}), and the read needs no bail of its own.
		 */
		@Nullable Range elements;

		ArefLeaf(LispVal arrayExpr, @Nullable LispCons source, @Nullable String owner, WasmLispCompiler.Ctx ctx) {
			this.arrayExpr = arrayExpr;
			this.source = source;
			this.owner = owner;
			am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin pin = WasmArrayCompiler.arrayPinOfExpr(arrayExpr, ctx);
			am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind kind = pin == null ? null : pin.kind();
			WasmArrayCompiler.ConstantArray constantArray = kind == null && arrayExpr instanceof LispSymbol sym
					&& !ctx.locals.containsKey(sym.name()) && !ctx.rawLocals.containsKey(sym.name())
					&& !ctx.f64Locals.containsKey(sym.name()) && !ctx.captures.containsKey(sym.name())
							? ctx.constantArrays.get(sym.name()) : null;
			if (constantArray != null) {
				kind = constantArray.kind();
			}
			this.constant = constantArray != null;
			this.length = constantArray != null ? constantArray.length()
					: pin != null && !pin.orNull() && pin.kind().packedIntWidth() != 0 ? pin.length() : -1;
			this.packedType = kind == null || kind.packedIntWidth() == 0 ? -1
					: WasmArrayCompiler.intArrType(kind.packedIntWidth());
			this.orNull = pin != null && pin.orNull();
			this.general = kind == am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind.GENERAL;
			am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval elements = pin == null ? null : pin.elements();
			this.elements = this.general && elements != null ? new Range(elements.lo(), elements.hi()) : null;
		}

	}

	/**
	 * A read of an unboxed local ({@link RawLocal}) inside a fused tree. Registered as a
	 * leaf so the leaf-evaluation loop SNAPSHOTS the pair at the read's source position
	 * (a later leaf's side effect may reassign the local); the unbox hoist then resolves
	 * the snapshot into a single i64 ({@code snapI64}): the raw value when the shadow is
	 * null, the shadow's guarded unbox otherwise (bailing to the fallback on a
	 * non-i64-integer shadow).
	 */
	private static final class RawLeaf implements Node {

		final RawLocal src;

		int snapI64 = -1;

		int snapShadow = -1;

		RawLeaf(RawLocal src) {
			this.src = src;
		}

	}

	/**
	 * A substituted call of a defun whose name has a cell ({@link WasmFunctionCells}: a
	 * run-time write can replace it). The fast path computes {@code body} while the cell
	 * is empty -- every fast path checks the cells of its calls first
	 * ({@link #emitCellChecks}) -- and the fallback calls the named entry over
	 * {@code args}, which runs the compiled definition while the cell is empty and what a
	 * write left there once it is not. {@code bodyStart} is where the site's events stood
	 * when the body's applications began ({@link #keepsCelledOrder}).
	 */
	private static final class CelledCall implements Node {

		final List<Node> args;

		final Node body;

		final int entry;

		final int cell;

		final int bodyStart;

		/** How many places of the fallback read the call ({@link #emitFallbacks}). */
		int fallbackUses;

		/** The call's value for the fallback's later reads, or -1 before the first. */
		int fallbackSlot = -1;

		CelledCall(List<Node> args, Node body, WasmLispCompiler.WasmFunctionInfo function, int bodyStart) {
			this.args = args;
			this.body = body;
			this.entry = function.entryIndex();
			this.cell = function.cellGlobal();
			this.bodyStart = bodyStart;
		}

	}

	/**
	 * Per-fused-site classification state: the registered leaves, plus what makes
	 * raw-local reads shareable -- a local that NO leaf of this site can reassign (no
	 * setq/setf of the name anywhere in the site's expression) snapshots once and is read
	 * at every occurrence, instead of paying a snapshot + resolve per occurrence.
	 */
	private static final class Site {

		final List<Node> leaves = new ArrayList<>();

		final java.util.Map<String, RawLeaf> sharedRawLeaves = new java.util.HashMap<>();

		final java.util.Set<String> assignedNames = new java.util.HashSet<>();

		/**
		 * While a body is substituted, its parameters that only ever name the array of an
		 * {@code aref} ({@link #arrayParams}), each to the caller-level form it reads --
		 * a variable of the function the tree compiles in.
		 */
		java.util.Map<String, LispVal> arrayEnv = java.util.Map.of();

		/**
		 * The calls of names with a cell the site substituted, in classification order.
		 */
		final List<CelledCall> celledCalls = new ArrayList<>();

		/**
		 * The innermost form read from a file the classification is under, and the defun
		 * whose body holds it ({@code null}: the function the tree compiles in).
		 */
		@Nullable LispCons source;

		@Nullable String sourceOwner;

		/**
		 * The defun whose body the classification is in -- an inlined one's -- or
		 * {@code null} for the function the tree compiles in.
		 */
		@Nullable String bodyOwner;

		/**
		 * What the classified tree does, in the order the interpreter does it: each
		 * leaf's evaluation, and each application -- an operation, an aref read -- once
		 * its operands are evaluated. An inlined body's applications follow its
		 * arguments' evaluation, as a call's do.
		 */
		final List<Event> events = new ArrayList<>();

		/**
		 * Each application's form at the caller's level ({@link #top} when it was built).
		 */
		final java.util.Map<Node, LispVal> origins = new java.util.IdentityHashMap<>();

		/** What every classification of this site shares ({@link Ordering}). */
		final Ordering ordering;

		/** The innermost caller-level form being classified. */
		@Nullable LispVal top;

		/**
		 * The low bits its consumer keeps of the root's value, a packed store's element
		 * width, or 0 where it takes the value itself.
		 */
		int kept;

		Site(LispVal expr, WasmLispCompiler.Ctx ctx, Ordering ordering) {
			WasmLetCompiler.collectAssignedNames(expr, ctx, this.assignedNames);
			this.ordering = ordering;
		}

	}

	/**
	 * Compiles the call as a fused integer expression tree, or returns {@code false}
	 * (emitting nothing) when the form does not qualify -- the caller then runs the
	 * ordinary per-operation path.
	 */
	static boolean tryCompile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		return tryCompile(cons, ctx, false, false);
	}

	/**
	 * As {@link #tryCompile(LispCons, WasmLispCompiler.Ctx)}; {@code call} when the form
	 * is a call whose substituted body is the root ({@link #tryCompileDefunCall},
	 * {@link #tryCompileLocalCall}). The body is an integer tree, one value, and the
	 * function's own settled tail would have cleared what an argument published -- a
	 * lambda's as its compiler settles it, a defun's as {@link #inlinableBody} reads it
	 * without that clear -- so the fused call clears the channel: on the fast path alone
	 * when the root is a {@link CelledCall}, whose fallback calls the function and lets
	 * its tail settle it. Such a root in {@code tail} position stays a call: the fallback
	 * calls with a plain {@code call}, and a tail call through a replaced name stays a
	 * {@code return_call} ({@code .kb/symbol-runtime-api.md}).
	 */
	private static boolean tryCompile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean call, boolean tail) {
		if (!sitesConsidered(ctx) || WasmSizeChoice.declines(WasmSizeChoice.Kind.VALUE, cons, ctx)) {
			return false;
		}
		if (LispMacroExpander.containsComplex(cons)) {
			// A complex literal or complex/conjugate form voids every integer
			// proof: a bailing leaf would fall back to the real-only _rat_*
			// helpers, which signal for a holder instead of answering complex
			// (the JVM twin's identical gate, `.kb/jvm-complex.md`).
			return false;
		}
		Classified classified = classifyOrdered(cons, ctx,
				site -> nodes(classify(cons, ctx, java.util.Map.of(), site, 0)));
		if (classified == null) {
			return false;
		}
		Node top = classified.roots().get(0);
		List<Node> leaves = classified.site().leaves;
		if (call && top instanceof ArefLeaf && speedTradesEnabled(ctx)) {
			// A call that is one element read, an accessor's: the read where the call
			// stands when nothing in it can bail -- a vector a declaration pins, a
			// subscript of a range -- and the call for anything else. The callee's own
			// read is the generic one: a call, the dispatch over every representation
			// and its bound's helper.
			markDirectReads(classified.site());
			if (leaves.size() > MAX_EXPR_LEAVES || canBail(classified.site(), List.of(top))) {
				return false;
			}
		}
		else if (!acceptsTree(cons, classified, top, call, tail, ctx)) {
			return false;
		}

		// block $done (result eqref) { block $bail { guard+unbox each leaf once into
		// an i64 scratch local; fast path; box (inline i31 / _int_new); br $done }
		// boxed fallback } -- a bail (guard or overflow) discards the partial i64
		// stack on its way to $bail and recomputes generically.
		int savedI64 = ctx.nextI64Local;
		evalLeaves(classified, ctx);
		ctx.fxLitTempSlot = -1;
		if (!canBail(classified.site(), List.of(top))) {
			// Nothing can bail: the fast path is the whole evaluation.
			emitFastEntry(classified.site(), ctx);
			emitFast(top, ctx);
			int rootI64 = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(rootI64);
			if (range(top).fixnum()) {
				emitCountedBox(rootI64, ctx);
			}
			else {
				emitBoxI64FromSlot(rootI64, ctx);
			}
			if (call) {
				emitChannelClear(ctx);
			}
			ctx.nextI64Local = savedI64;
			return true;
		}
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeRefType(true, Type.EQ);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		emitFastEntry(classified.site(), ctx);
		emitFast(top, ctx);
		int rootI64 = ctx.allocI64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(rootI64);
		emitBoxI64FromSlot(rootI64, ctx);
		if (call && top instanceof CelledCall) {
			emitChannelClear(ctx);
		}
		ctx.writer.write(Instruction.BR, 1);
		ctx.writer.write(Instruction.END);
		emitFallbacks(List.of(top), ctx);
		ctx.writer.write(Instruction.END);
		if (call && !(top instanceof CelledCall)) {
			emitChannelClear(ctx);
		}
		ctx.nextI64Local = savedI64;
		return true;
	}

	// Whether a classified tree whose root is an operation is worth its fused emission:
	// within the caps, more than a lone operation over plain leaves at the speed levels,
	// the smaller of the two emissions at the size level.
	private static boolean acceptsTree(LispCons cons, Classified classified, Node top, boolean call, boolean tail,
			WasmLispCompiler.Ctx ctx) {
		if (!((top instanceof CelledCall celled ? celled.body : top) instanceof OpNode root)
				|| (tail && top instanceof CelledCall)) {
			return false;
		}
		List<Node> leaves = classified.site().leaves;
		int ops = countOps(root);
		if (ops > MAX_OPS || leaves.size() > MAX_EXPR_LEAVES) {
			return false;
		}
		if (speedTradesEnabled(ctx) && ops < 2 && !hasRawRead(leaves) && !hasConstOperand(root)
				&& !(LispNames.MASK_SIGNED_FIELD.equals(root.op()) && !canBail(classified.site(), List.of(top)))) {
			// A masked signed field over a leaf it cannot bail on is fused all the same:
			// what it declines to is the lowering, inline, not a call.
			return false;
		}
		return speedTradesEnabled(ctx) || WasmSizeChoice.fusedIsSmaller(WasmSizeChoice.Kind.VALUE, cons,
				leafForms(leaves), ctx, () -> tryCompile(cons, ctx, call, tail),
				() -> WasmExprCompiler.compileDispatched(cons, ctx, tail));
	}

	/** Clears the multiple-value channel, in a module that has one. */
	private static void emitChannelClear(WasmLispCompiler.Ctx ctx) {
		Integer spillGlobal = ctx.globalIndices.get(LispNames.MV_SPILL);
		if (spillGlobal != null) {
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EQ);
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(spillGlobal);
		}
	}

	/**
	 * Whether {@code expr} answers an integer whenever it answers at all, by its shape:
	 * an integer literal, a counted loop's induction variable (always a fixnum,
	 * {@link RawLocal#counted}), a bitwise operation or {@code ldb} (an integer or a
	 * signal, whatever its operands), or {@code + - * mod rem 1+ 1-} over such forms. An
	 * element access's subscript of this shape needs no integer check: the check could
	 * only pass.
	 * @param expr the form
	 * @param ctx the compile context, whose raw locals are the ones in scope
	 * @return {@code true} when the form's value can only be an integer
	 */
	static boolean answersInteger(LispVal expr, WasmLispCompiler.Ctx ctx) {
		if (expr instanceof LispInteger) {
			return true;
		}
		if (expr instanceof LispSymbol sym) {
			RawLocal raw = ctx.rawLocals.get(sym.name());
			return raw != null && !raw.shadowed();
		}
		if (!(expr instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		int arity = parts.size() - 1;
		switch (head.name()) {
			case LispNames.THE -> {
				return arity == 2 && answersInteger(parts.get(2), ctx);
			}
			case LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR, LispNames.LOGNOT, LispNames.ASH,
					LispNames.LDB -> {
				return true;
			}
			case LispNames.ADD, LispNames.SUB, LispNames.MUL -> {
				if (arity < 1) {
					return false;
				}
			}
			case LispNames.MOD, LispNames.REM -> {
				if (arity != 2) {
					return false;
				}
			}
			case LispNames.ONE_PLUS, LispNames.ONE_MINUS -> {
				if (arity != 1) {
					return false;
				}
			}
			default -> {
				return false;
			}
		}
		for (int i = 1; i < parts.size(); i++) {
			if (!answersInteger(parts.get(i), ctx)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether any leaf reads raw (an unboxed local's snapshot or a packed element). A
	 * SINGLE fused operation is only worth the double emission when it does: the raw read
	 * plus one i64 op beats the generic helper's dispatch there ({@code (- i 2)}
	 * loop-index math over an unboxed counter paid a {@code _rat_sub} call per
	 * evaluation), where a single op over plain boxed leaves would not.
	 */
	private static boolean hasRawRead(List<Node> leaves) {
		for (Node leaf : leaves) {
			if (leaf instanceof RawLeaf || leaf instanceof ArefLeaf) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the root operation has a literal operand. A single op with one, like the
	 * {@code (+ start 1)} an {@code incf} of a plain local or parameter expands to, also
	 * fuses: the i64 constant plus a checked {@code _fx_*} (or plain bitwise) op beats
	 * the generic helper's full tier dispatch. A single op over two plain boxed leaves
	 * keeps the generic call: the helper's own i31 head answers that shape without the
	 * per-site double emission ({@code .kb/wasm-int-fusion.md}).
	 */
	private static boolean hasConstOperand(Node root) {
		// A masked signed field's size is a parameter of the operation, not an operand:
		// over a lone leaf the fused site would only re-box what the lowering answers.
		return root instanceof OpNode op && !LispNames.MASK_SIGNED_FIELD.equals(op.op())
				&& op.args().stream().anyMatch(arg -> arg instanceof ConstLeaf);
	}

	/**
	 * Compiles a binary numeric comparison ({@code = < > <= >=}) whose operands are
	 * integer expression trees as ONE raw i64 compare: the operands evaluate/unbox
	 * through the shared leaf machinery, the compare runs on the wasm stack, and the i32
	 * result boxes once into the cached {@code t} / nil -- no {@code _rat_cmp_bits}
	 * dispatch (which itself calls {@code _rat_cmp}) and no boxed operand reads, which is
	 * what every loop-termination test ({@code (< i 64)}) paid per iteration. A bail (a
	 * float or ratio operand, i64 overflow inside a subtree) recomputes the SAME leaves
	 * through the generic {@code _rat_cmp_bits} fallback with the operator's mask, so NaN
	 * and cross-tier comparisons keep the generic result exactly. Skips the
	 * both-plain-leaves shape ({@code (< x y)} with nothing fusable on either side) to
	 * keep the emission of generic code unchanged; returns {@code false} (emitting
	 * nothing) when it does not apply. {@code unfused} writes the caller's own i32 path,
	 * which {@code --optimize=size} measures against the fused one
	 * ({@link WasmSizeChoice}).
	 */
	static boolean tryCompileCompare(LispCons cons, WasmLispCompiler.Ctx ctx, int i64Opcode, int cmpMask,
			Runnable unfused) {
		return tryCompileCompare(cons, ctx, i64Opcode, cmpMask, true, unfused);
	}

	/**
	 * The {@code boxResult = false} variant leaves the RAW i32 truth value (0 = false,
	 * non-0 = true) on the stack instead of boxing it into t/nil -- for CONDITION
	 * positions ({@code while}/{@code if} tests), whose consumer immediately re-derives
	 * an i32; the boxed form paid a {@code _t_sym} call plus a null test per loop
	 * iteration.
	 */
	static boolean tryCompileCompare(LispCons cons, WasmLispCompiler.Ctx ctx, int i64Opcode, int cmpMask,
			boolean boxResult, Runnable unfused) {
		return tryCompileCompare(cons, ctx, i64Opcode, cmpMask, boxResult, unfused, false) != 0;
	}

	/**
	 * {@link #tryCompileCompare} for a CONDITION position, where a negated test asks for
	 * the complement. A site that cannot bail comparing a raw local with a constant or
	 * another raw local -- the declared binding at the size level and the arm search
	 * nodes -- has no fallback and no operand prefix a later outlining run shares with
	 * another site's: the complemented i64 compare is emitted directly, one byte shorter
	 * than the compare and its {@code i32.eqz}. A site that can bail, or any other shape,
	 * keeps the plain compare (the mask cannot express a negated {@code =} over NaN, and
	 * breaking a shared instruction run would cost more than the byte) and its caller's
	 * {@code i32.eqz}.
	 * @param cons the comparison form
	 * @param ctx the compile context
	 * @param i64Opcode the operator's i64 opcode
	 * @param cmpMask the operator's {@code _rat_cmp_bits} mask
	 * @param negated whether the condition asks for the comparison's complement
	 * @param unfused writes the caller's generic path
	 * @return 0 not fused, 1 fused with the plain opcode, 2 fused already negated
	 */
	static int tryCompileConditionCompare(LispCons cons, WasmLispCompiler.Ctx ctx, int i64Opcode, int cmpMask,
			boolean negated, Runnable unfused) {
		return tryCompileCompare(cons, ctx, i64Opcode, cmpMask, false, unfused, negated);
	}

	/**
	 * A comparison of raw local reads and constants, with at least one raw local read.
	 */
	private static boolean directRawCompare(Node left, Node right) {
		return (left instanceof RawLeaf || right instanceof RawLeaf)
				&& (left instanceof RawLeaf || left instanceof ConstLeaf)
				&& (right instanceof RawLeaf || right instanceof ConstLeaf);
	}

	private static int tryCompileCompare(LispCons cons, WasmLispCompiler.Ctx ctx, int i64Opcode, int cmpMask,
			boolean boxResult, Runnable unfused, boolean negated) {
		if (!sitesConsidered(ctx) || WasmSizeChoice.declines(WasmSizeChoice.Kind.COMPARE, cons, ctx)) {
			return 0;
		}
		List<LispVal> parts = cons.toList();
		Classified classified = classifyOrdered(cons, ctx, site -> {
			Node left = classify(parts.get(1), ctx, java.util.Map.of(), site, 0);
			Node right = left == null ? null : classify(parts.get(2), ctx, java.util.Map.of(), site, 0);
			return right == null ? List.of() : List.of(java.util.Objects.requireNonNull(left), right);
		});
		if (classified == null) {
			return 0;
		}
		List<Node> leaves = classified.site().leaves;
		Node left = classified.roots().get(0);
		Node right = classified.roots().get(1);
		if (countOps(left) + countOps(right) > MAX_OPS || leaves.size() > MAX_EXPR_LEAVES) {
			return 0;
		}
		if (left instanceof ExprLeaf && right instanceof ExprLeaf) {
			return 0;
		}
		// Measured without the box: the unfused comparison is boxed by its caller as the
		// fused one boxes itself.
		if (!speedTradesEnabled(ctx)
				&& !WasmSizeChoice.fusedIsSmaller(WasmSizeChoice.Kind.COMPARE, cons, leafForms(leaves), ctx,
						() -> tryCompileCompare(cons, ctx, i64Opcode, cmpMask, false, unfused, false) != 0, unfused)) {
			return 0;
		}
		// block $done (result i32) { block $bail { leaf unboxes; fast left; fast
		// right; i64 compare; br $done } boxed fallback -> _rat_cmp_bits & mask } end;
		// then the shared i32 -> t/nil boxing.
		int savedI64 = ctx.nextI64Local;
		evalLeaves(classified, ctx);
		ctx.fxLitTempSlot = -1;
		if (!canBail(classified.site(), List.of(left, right))) {
			emitFastEntry(classified.site(), ctx);
			emitFast(left, ctx);
			emitFast(right, ctx);
			if (negated && directRawCompare(left, right)) {
				ctx.writer.write(complement(i64Opcode));
				ctx.nextI64Local = savedI64;
				return 2;
			}
			ctx.writer.write(i64Opcode);
			if (boxResult) {
				WasmEmitHelper.emitBoolFromI32(ctx);
			}
			ctx.nextI64Local = savedI64;
			return 1;
		}
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.write(Type.I32);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		emitFastEntry(classified.site(), ctx);
		emitFast(left, ctx);
		emitFast(right, ctx);
		ctx.writer.write(i64Opcode);
		ctx.writer.write(Instruction.BR, 1);
		ctx.writer.write(Instruction.END);
		emitFallbacks(List.of(left, right), ctx);
		// The comparison compiler's own generic form, so = finds a complex a leaf held
		// the way an unfused = does.
		WasmComparisonCompiler.emitGenericCompare(ctx, cmpMask);
		ctx.writer.write(Instruction.END);
		if (boxResult) {
			WasmEmitHelper.emitBoolFromI32(ctx);
		}
		ctx.nextI64Local = savedI64;
		return 1;
	}

	/** The i64 comparison opcode that answers the truth of {@code opcode} on integers. */
	private static int complement(int opcode) {
		return switch (opcode) {
			case Instruction.I64_EQ -> Instruction.I64_NE;
			case Instruction.I64_NE -> Instruction.I64_EQ;
			case Instruction.I64_LT_S -> Instruction.I64_GE_S;
			case Instruction.I64_GE_S -> Instruction.I64_LT_S;
			case Instruction.I64_GT_S -> Instruction.I64_LE_S;
			case Instruction.I64_LE_S -> Instruction.I64_GT_S;
			default -> throw new IllegalArgumentException("unexpected comparison opcode: " + opcode);
		};
	}

	/**
	 * The RAW-result variant behind the packed integer-vector store ({@code %aset} with a
	 * fusable value): compiles {@code expr} to ONE raw {@code i64} on the stack -- the
	 * fast path never boxes at all, and a bail recomputes through the boxed fallback and
	 * unboxes the result with the store semantics (an out-of-i64 fallback value
	 * contributes its low 32 bits, exactly what the masked store keeps). A single
	 * operation qualifies here (unlike the boxed entry point: the raw result saves the
	 * box even for one op), and so does a bare raw READ -- a packed {@code (aref b i)} or
	 * an unboxed local as the whole stored value ({@code copy-to-buffer}-style
	 * vector-to-vector copy loops), which previously boxed every element through the
	 * generic read only for the store to unbox it again. The store keeps {@code width}
	 * low bits of the value, 32 at most: those are what the {@code i64} answers, a root's
	 * own mask of them left to the store ({@link #emitFastWrapped}). Returns
	 * {@code false} (emitting nothing) when the expression is not an integer operation
	 * tree. {@code unfused} writes the caller's boxed value unboxed for the store, which
	 * {@code --optimize=size} measures against the fused one ({@link WasmSizeChoice}).
	 */
	static boolean tryCompileRaw(LispVal expr, WasmLispCompiler.Ctx ctx, int width, Runnable unfused) {
		if (!sitesConsidered(ctx) || WasmSizeChoice.declines(WasmSizeChoice.Kind.RAW, expr, ctx)) {
			return false;
		}
		if (LispMacroExpander.containsComplex(expr)) {
			// Same void proof as tryCompile: the raw store's bail fallback
			// folds through the real-only _rat_* helpers, which signal for a
			// holder instead of answering complex.
			return false;
		}
		Classified classified = classifyOrdered(expr, ctx,
				site -> nodes(classify(expr, ctx, java.util.Map.of(), site, 0)));
		if (classified == null) {
			return false;
		}
		classified.site().kept = width;
		List<Node> leaves = classified.site().leaves;
		Node root = classified.roots().get(0);
		if (root instanceof ExprLeaf) {
			return false;
		}
		int ops = countOps(root);
		if (ops > MAX_OPS || leaves.size() > MAX_EXPR_LEAVES) {
			return false;
		}
		if (!speedTradesEnabled(ctx) && !WasmSizeChoice.fusedIsSmaller(WasmSizeChoice.Kind.RAW, expr, leafForms(leaves),
				ctx, () -> tryCompileRaw(expr, ctx, width, unfused), unfused)) {
			return false;
		}
		if (root instanceof ConstLeaf) {
			// A literal (or a tree folded to one): the raw value directly, no blocks.
			emitFastWrapped(root, width, ctx);
			return true;
		}
		// block $done (result i64) { block $bail { leaf unboxes; fast; br $done }
		// fallback -> boxed; unbox with the store semantics } end
		int savedI64 = ctx.nextI64Local;
		evalLeaves(classified, ctx);
		ctx.fxLitTempSlot = -1;
		if (!canBail(classified.site(), List.of(root))) {
			emitFastEntry(classified.site(), ctx);
			emitFastWrapped(root, width, ctx);
			ctx.nextI64Local = savedI64;
			return true;
		}
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.write(Type.I64);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		emitFastEntry(classified.site(), ctx);
		emitFastWrapped(root, width, ctx);
		ctx.writer.write(Instruction.BR, 1);
		ctx.writer.write(Instruction.END);
		emitFallbacks(List.of(root), ctx);
		WasmArrayCompiler.emitIntLowCall(ctx.writer);
		ctx.writer.write(Instruction.END);
		ctx.nextI64Local = savedI64;
		return true;
	}

	/**
	 * Whether {@link #tryCompileRaw} makes an integer operation tree or a raw read of
	 * {@code expr}, no literal: what a packed vector then takes with no box.
	 * @param expr the value of a store
	 * @param ctx the compile context
	 * @return whether the value is raw at the speed levels
	 */
	static boolean storesRaw(LispVal expr, WasmLispCompiler.Ctx ctx) {
		if (!sitesConsidered(ctx) || LispMacroExpander.containsComplex(expr)) {
			return false;
		}
		Classified classified = classifyOrdered(expr, ctx,
				site -> nodes(classify(expr, ctx, java.util.Map.of(), site, 0)));
		if (classified == null || classified.site().leaves.size() > MAX_EXPR_LEAVES) {
			return false;
		}
		Node root = classified.roots().get(0);
		return !(root instanceof ExprLeaf) && !(root instanceof ConstLeaf) && countOps(root) <= MAX_OPS;
	}

	/**
	 * Compiles an element access's subscript to a raw {@code i64} on the stack when it is
	 * an integer operation tree, an unboxed local or a literal whose site cannot bail
	 * ({@link #canBail}) -- the value is then an integer whatever it is, needing no type
	 * check and no box -- and answers its range; emits nothing and answers null
	 * otherwise, a boxed variable alone included: its box is the subscript the boxed
	 * access takes as it is.
	 * @param expr the subscript form
	 * @param ctx the compile context
	 * @return the range of the raw subscript left on the stack, or null
	 */
	static @Nullable Range tryCompileRawSubscript(LispVal expr, WasmLispCompiler.Ctx ctx) {
		if (!speedTradesEnabled(ctx) || ctx.asyncResume != null || LispMacroExpander.containsComplex(expr)) {
			return null;
		}
		Classified classified = classifyOrdered(expr, ctx,
				site -> nodes(classify(expr, ctx, java.util.Map.of(), site, 0)));
		if (classified == null) {
			return null;
		}
		Node root = classified.roots().get(0);
		if (root instanceof ExprLeaf || countOps(root) > MAX_OPS || classified.site().leaves.size() > MAX_EXPR_LEAVES
				|| canBail(classified.site(), List.of(root))) {
			return null;
		}
		if (root instanceof ConstLeaf c) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(c.value());
			return range(root);
		}
		int savedI64 = ctx.nextI64Local;
		evalLeaves(classified, ctx);
		ctx.fxLitTempSlot = -1;
		emitFastEntry(classified.site(), ctx);
		emitFast(root, ctx);
		ctx.nextI64Local = savedI64;
		return range(root);
	}

	/**
	 * The range of every integer a form can answer, or null when it might answer
	 * something else: its shape's ({@link #valueRange}) over the unboxed locals' ranges
	 * and the declared variables', met with what a declaration or a {@code the} says of
	 * it ({@link #trustedRange}). A false declaration is the one way to answer outside
	 * it, and what takes the range on trust then traps
	 * ({@code .kb/declarations-type-checks.md}). A {@code length} is in the range every
	 * length has ({@link #answersLength}): a loop counted to one has its one body.
	 * @param expr the form
	 * @param ctx the compile context, whose locals and declarations are the ones in scope
	 * @return the range, or null
	 */
	static @Nullable Range knownRange(LispVal expr, WasmLispCompiler.Ctx ctx) {
		Range shape = valueRange(expr, ctx, name -> {
			RawLocal raw = ctx.rawLocals.get(name);
			if (raw != null) {
				return raw.shadowed() ? null : raw.range();
			}
			return ctx.declaredIntegers.get(name);
		}, true);
		Range known = meet(shape, trustedRange(expr, ctx));
		return answersLength(expr, ctx) ? meet(known, LENGTHS) : known;
	}

	/**
	 * How many nested defun/local-function body substitutions a fused tree may perform.
	 */
	private static final int MAX_INLINE_DEPTH = 4;

	/**
	 * Where a substituted body's parameter comes from in {@link #valueRange}: the
	 * caller's argument form, and the parameters that form's own symbols resolve through
	 * (empty at the caller's level).
	 */
	private record ArgBinding(LispVal expr, java.util.Map<String, ArgBinding> env) {
	}

	/**
	 * The range of every value {@code expr} can answer, by its shape alone: the fused
	 * fast path and the generic fallback compute the same exact value, so a range proven
	 * here holds whichever runs -- or null when the form might answer a non-integer or an
	 * integer outside i64. What an exact local's eligibility rests on
	 * ({@link RawLocal#exact}):
	 * <ul>
	 * <li>a {@code logand} with a non-negative literal operand answers within it, and an
	 * {@code ldb} within its literal size, WHATEVER the other operand -- an integer, or
	 * the operation signals;</li>
	 * <li>{@code + - * 1+ 1- logior logxor lognot ash mod rem} over operands with ranges,
	 * by interval arithmetic in exact integers;</li>
	 * <li>a rank-1 {@code aref} of an array a declaration pins to a packed integer kind
	 * ({@link WasmArrayCompiler#arrayKindOfExpr}), within its element width -- a false
	 * declaration is the one way to answer something else, and the store then traps
	 * ({@code .kb/declarations-type-checks.md});</li>
	 * <li>a call of a fusion-inlinable defun with no cell, or of a let-bound integer
	 * local function, through its body over the arguments.</li>
	 * </ul>
	 * {@code free} answers a free variable's range (null: none), and only with
	 * {@code freeArrays} does a free array variable's declared kind count: both describe
	 * the scope the form is evaluated in, which the caller vouches for.
	 * @param expr the form
	 * @param ctx the compile context
	 * @param free the range of a free variable, or null
	 * @param freeArrays whether a free array variable's kind in {@code ctx} applies
	 * @return the range, or null
	 */
	static @Nullable Range valueRange(LispVal expr, WasmLispCompiler.Ctx ctx,
			java.util.function.Function<String, @Nullable Range> free, boolean freeArrays) {
		return valueRange(expr, ctx, free, freeArrays, java.util.Map.of(), 0);
	}

	private static @Nullable Range valueRange(LispVal expr, WasmLispCompiler.Ctx ctx,
			java.util.function.Function<String, @Nullable Range> free, boolean freeArrays,
			java.util.Map<String, ArgBinding> env, int depth) {
		if (expr instanceof LispInteger i) {
			return new Range(i.value(), i.value());
		}
		if (expr instanceof LispSymbol sym) {
			ArgBinding arg = env.get(sym.name());
			if (arg != null) {
				return valueRange(arg.expr(), ctx, free, freeArrays, arg.env(), depth);
			}
			return env.isEmpty() ? free.apply(sym.name()) : null;
		}
		if (!(expr instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> args = parts.subList(1, parts.size());
		String op = head.name();
		switch (op) {
			case LispNames.LOGAND -> {
				long mask = Long.MAX_VALUE;
				boolean masked = false;
				for (LispVal arg : args) {
					if (arg instanceof LispInteger lit && lit.value() >= 0) {
						mask = Math.min(mask, lit.value());
						masked = true;
					}
				}
				if (masked) {
					return new Range(0, mask);
				}
			}
			case LispNames.LDB -> {
				if (args.size() == 2 && args.get(0) instanceof LispCons spec && spec.isProperList()
						&& spec.car() instanceof LispSymbol specHead && LispNames.BYTE.equals(specHead.name())
						&& spec.toList().size() == 3 && spec.toList().get(1) instanceof LispInteger size
						&& size.value() >= 0 && size.value() <= 63) {
					return size.value() == 63 ? new Range(0, Long.MAX_VALUE) : Range.unsigned((int) size.value());
				}
				return null;
			}
			case LispNames.THE -> {
				return args.size() == 2 ? valueRange(args.get(1), ctx, free, freeArrays, env, depth) : null;
			}
			case LispNames.MASK_SIGNED_FIELD -> {
				// the field whatever the operand: an integer's low bits, or a signal
				int size = LispMacroExpander.maskSignedFieldSize(cons);
				if (size < 0 || size > 64) {
					return null;
				}
				return size == 0 ? new Range(0, 0) : signedField(size);
			}
			case LispNames.AREF -> {
				if (args.size() != 2) {
					return null;
				}
				LispVal array = args.get(0);
				java.util.Map<String, ArgBinding> arrayEnv = env;
				while (array instanceof LispSymbol sym && arrayEnv.get(sym.name()) instanceof ArgBinding bound) {
					array = bound.expr();
					arrayEnv = bound.env();
				}
				if (!arrayEnv.isEmpty() || !freeArrays) {
					return null;
				}
				am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind kind = WasmArrayCompiler.arrayKindOfExpr(array, ctx);
				return kind == null || kind.packedIntWidth() == 0 ? null : Range.unsigned(kind.packedIntWidth());
			}
			case LispNames.FUNCALL -> {
				if (args.isEmpty() || !(args.get(0) instanceof LispSymbol fvar) || env.containsKey(fvar.name())
						|| depth >= MAX_INLINE_DEPTH) {
					return null;
				}
				LocalIntLambda lambda = ctx.localIntLambdas.get(fvar.name());
				if (lambda == null || lambda.params().size() != args.size() - 1) {
					return null;
				}
				return substitutedRange(lambda.params(), lambda.body(), args.subList(1, args.size()), ctx, free,
						freeArrays, env, depth);
			}
			default -> {
			}
		}
		if (LispNames.LOGAND.equals(op) || LispNames.ADD.equals(op) || LispNames.SUB.equals(op)
				|| LispNames.MUL.equals(op) || LispNames.LOGIOR.equals(op) || LispNames.LOGXOR.equals(op)
				|| LispNames.LOGNOT.equals(op) || LispNames.ONE_PLUS.equals(op) || LispNames.ONE_MINUS.equals(op)
				|| LispNames.ASH.equals(op) || LispNames.MOD.equals(op) || LispNames.REM.equals(op)) {
			List<Range> ranges = new ArrayList<>(args.size());
			for (LispVal arg : args) {
				Range r = valueRange(arg, ctx, free, freeArrays, env, depth);
				if (r == null) {
					return null;
				}
				ranges.add(r);
			}
			return operationRange(op, ranges, args);
		}
		WasmLispCompiler.DefunDecl defun = ctx.inlinableDefuns.get(op);
		if (defun == null || defun.paramNames().size() != args.size() || depth >= MAX_INLINE_DEPTH
				|| cellOf(op, ctx) != null) {
			// A name with a cell can be replaced at run time, by a definition answering
			// anything.
			return null;
		}
		LispVal body = inlinableBody(defun);
		return body == null ? null
				: substitutedRange(defun.paramNames(), body, args, ctx, free, freeArrays, env, depth);
	}

	private static @Nullable Range substitutedRange(List<String> params, LispVal body, List<LispVal> args,
			WasmLispCompiler.Ctx ctx, java.util.function.Function<String, @Nullable Range> free, boolean freeArrays,
			java.util.Map<String, ArgBinding> env, int depth) {
		java.util.Map<String, ArgBinding> callEnv = new java.util.HashMap<>();
		for (int i = 0; i < params.size(); i++) {
			callEnv.put(params.get(i), new ArgBinding(args.get(i), env));
		}
		return valueRange(body, ctx, free, freeArrays, callEnv, depth + 1);
	}

	/**
	 * The exact range of an integer operation over operands of the given ranges, or null
	 * when its exact result could leave i64.
	 */
	private static @Nullable Range operationRange(String op, List<Range> ranges, List<LispVal> args) {
		switch (op) {
			case LispNames.ONE_PLUS, LispNames.ONE_MINUS -> {
				return ranges.size() != 1 ? null : combine(
						LispNames.ONE_PLUS.equals(op) ? LispNames.ADD : LispNames.SUB, ranges.get(0), new Range(1, 1));
			}
			case LispNames.LOGNOT -> {
				return ranges.size() != 1 ? null : new Range(~ranges.get(0).hi(), ~ranges.get(0).lo());
			}
			case LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR -> {
				return bitwiseRange(op, ranges);
			}
			case LispNames.MOD, LispNames.REM -> {
				if (ranges.size() != 2 || !(args.get(1) instanceof LispInteger c) || c.value() == 0
						|| c.value() == Long.MIN_VALUE) {
					return null;
				}
				if (LispNames.MOD.equals(op)) {
					return c.value() > 0 ? new Range(0, c.value() - 1) : new Range(c.value() + 1, 0);
				}
				long m = Math.abs(c.value()) - 1;
				return new Range(ranges.get(0).lo() >= 0 ? 0 : -m, ranges.get(0).hi() <= 0 ? 0 : m);
			}
			case LispNames.ASH -> {
				if (ranges.size() != 2 || !(args.get(1) instanceof LispInteger c)) {
					return null;
				}
				Range x = ranges.get(0);
				if (c.value() <= 0) {
					int shift = c.value() <= -63 ? 63 : (int) -c.value();
					return new Range(x.lo() >> shift, x.hi() >> shift);
				}
				return combine(LispNames.ASH, x, ranges.get(1));
			}
			case LispNames.SUB -> {
				if (ranges.size() == 1) {
					return combine(LispNames.SUB, new Range(0, 0), ranges.get(0));
				}
			}
			default -> {
			}
		}
		if (ranges.isEmpty()) {
			return null;
		}
		Range acc = ranges.get(0);
		for (int i = 1; i < ranges.size(); i++) {
			acc = combine(op, acc, ranges.get(i));
			if (acc == null) {
				return null;
			}
		}
		return acc;
	}

	/**
	 * The range of {@code logand}, {@code logior} or {@code logxor} over operands of the
	 * given ranges: a {@code logand} with a non-negative operand within the least such
	 * operand's, the other two over non-negative operands within the bits of the
	 * greatest, and any of the three within the narrowest signed field that holds every
	 * operand -- the bits above it copies of its sign in each operand, and so in the
	 * result.
	 */
	private static Range bitwiseRange(String op, List<Range> ranges) {
		int width = 1;
		boolean anyNonNegative = false;
		boolean allNonNegative = true;
		long leastHi = Long.MAX_VALUE;
		long greatestHi = 0;
		for (Range r : ranges) {
			width = Math.max(width, Math.max(signedWidth(r.lo()), signedWidth(r.hi())));
			if (r.lo() >= 0) {
				anyNonNegative = true;
				leastHi = Math.min(leastHi, r.hi());
				greatestHi = Math.max(greatestHi, r.hi());
			}
			else {
				allNonNegative = false;
			}
		}
		if (LispNames.LOGAND.equals(op)) {
			if (anyNonNegative) {
				return new Range(0, leastHi);
			}
		}
		else if (allNonNegative) {
			return new Range(0, greatestHi == 0 ? 0 : (Long.highestOneBit(greatestHi) << 1) - 1 & Long.MAX_VALUE);
		}
		return signedField(width);
	}

	/** The least {@code k} with {@code v} inside {@code [-2^(k-1), 2^(k-1) - 1]}. */
	private static int signedWidth(long v) {
		return 65 - Long.numberOfLeadingZeros(v < 0 ? ~v : v);
	}

	/** {@code [-2^(k-1), 2^(k-1) - 1]}, all of i64 from 64 bits on; {@code k >= 1}. */
	private static Range signedField(int k) {
		return k >= 64 ? Range.FULL : new Range(-(1L << (k - 1)), (1L << (k - 1)) - 1);
	}

	/**
	 * The exact range of {@code a OP b} for {@code + - *} (or a left {@code ash} by a
	 * count {@code b} within {@code [0, 62]}), or null when the exact result could leave
	 * i64.
	 */
	private static @Nullable Range combine(String op, Range a, Range b) {
		try {
			return switch (op) {
				case LispNames.ADD -> new Range(Math.addExact(a.lo(), b.lo()), Math.addExact(a.hi(), b.hi()));
				case LispNames.SUB -> new Range(Math.subtractExact(a.lo(), b.hi()), Math.subtractExact(a.hi(), b.lo()));
				case LispNames.MUL -> {
					long p1 = Math.multiplyExact(a.lo(), b.lo());
					long p2 = Math.multiplyExact(a.lo(), b.hi());
					long p3 = Math.multiplyExact(a.hi(), b.lo());
					long p4 = Math.multiplyExact(a.hi(), b.hi());
					yield new Range(Math.min(Math.min(p1, p2), Math.min(p3, p4)),
							Math.max(Math.max(p1, p2), Math.max(p3, p4)));
				}
				case LispNames.ASH -> {
					if (b.lo() < 0 || b.hi() > 62) {
						yield null;
					}
					// a << s is monotonic in a and, for each a, in s: its extremes are at
					// the corners
					yield new Range(Math.min(shiftedLeft(a.lo(), b.lo()), shiftedLeft(a.lo(), b.hi())),
							Math.max(shiftedLeft(a.hi(), b.lo()), shiftedLeft(a.hi(), b.hi())));
				}
				default -> null;
			};
		}
		catch (ArithmeticException overflow) {
			return null;
		}
	}

	/** {@code v << s} for {@code 0 <= s <= 62}, throwing where it leaves i64. */
	private static long shiftedLeft(long v, long s) {
		long shifted = v << s;
		if (shifted >> s != v) {
			throw new ArithmeticException("a left shift leaves i64");
		}
		return shifted;
	}

	/**
	 * Whether a shift count's range is within {@code [lo, hi]}: an {@code ash} by such a
	 * count is one i64 shift.
	 */
	private static boolean countWithin(Node count, long lo, long hi) {
		Range r = range(count);
		return r.lo() >= lo && r.hi() <= hi;
	}

	/**
	 * A let-bound local function eligible for fused-call substitution: the {@code (let
	 * ((__FLETn_f (lambda ...))) ...)} shape {@code flet} lowers to
	 * ({@code .kb/flet-labels.md}), with fixed plain parameters and a single body
	 * expression that is a closed integer-operation tree over them (the
	 * {@code isClosedIntTree} whitelist widened with calls to fusion-inlinable defuns, so
	 * a {@code sigma0}-style wrapper over {@code rol32} qualifies). Registered by
	 * {@link WasmLetCompiler} for the extent of the binding's body, consumed by
	 * {@code classify} at {@code (funcall __FLETn_f ...)} sites.
	 */
	record LocalIntLambda(List<String> params, LispVal body) {
	}

	/**
	 * Classifies a {@code let}-init lambda form as an inlinable local function, or
	 * returns {@code null}. The flet lowering wraps the body in {@code (block name
	 * expr)}; the block is transparent here because an exit form ({@code return-from})
	 * could never pass the closed-integer-tree check.
	 */
	@org.jspecify.annotations.Nullable
	static LocalIntLambda eligibleLocalLambda(LispCons lambdaCons, WasmLispCompiler.Ctx ctx) {
		if (!lambdaCons.isProperList()) {
			return null;
		}
		List<LispVal> parts = lambdaCons.toList();
		if (parts.size() < 3 || !(parts.get(0) instanceof LispSymbol head) || !LispNames.LAMBDA.equals(head.name())) {
			return null;
		}
		List<String> params = new ArrayList<>();
		if (parts.get(1) instanceof LispCons paramCons) {
			if (!paramCons.isProperList()) {
				return null;
			}
			for (LispVal p : paramCons.toList()) {
				if (!(p instanceof LispSymbol ps) || ps.isLambdaListKeyword()) {
					return null;
				}
				params.add(ps.name());
			}
		}
		else if (!(parts.get(1) instanceof am.ik.rontolisp.LispNil)) {
			return null;
		}
		LispVal body = singleBodyExpr(parts.subList(2, parts.size()));
		if (body instanceof LispCons bodyCons && bodyCons.isProperList() && bodyCons.car() instanceof LispSymbol h
				&& LispNames.BLOCK.equals(h.name())) {
			// The block body may carry leading (declare ...) forms (ironclad's
			// sha256-expand-block declares its flet parameters' types); they are
			// meaningless to the classifier and skipping them is what singleBodyExpr
			// already does for the lambda level.
			List<LispVal> blockParts = bodyCons.toList();
			body = blockParts.size() >= 3 ? singleBodyExpr(blockParts.subList(2, blockParts.size())) : null;
		}
		if (body == null || !isClosedIntTree(body, params, ctx) || !ArgumentOrder.readsEach(body, params)) {
			return null;
		}
		return new LocalIntLambda(params, body);
	}

	/**
	 * The {@code funcall} entry point: compiles {@code (funcall var args...)} of a
	 * registered local function as a fused tree (the substituted body becomes the root),
	 * or returns {@code false} (emitting nothing) for anything else.
	 */
	static boolean tryCompileLocalCall(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		return cons.cdr() instanceof LispCons fnCell && fnCell.car() instanceof LispSymbol fvar
				&& ctx.localIntLambdas.containsKey(fvar.name()) && tryCompile(cons, ctx, true, tail);
	}

	/**
	 * The direct-call entry point: compiles {@code (name args...)} of a fusion-inlinable
	 * defun as a fused tree (the substituted body becomes the root), or returns
	 * {@code false} (emitting nothing) for anything else.
	 */
	static boolean tryCompileDefunCall(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		return cons.car() instanceof LispSymbol name && ctx.inlinableDefuns.containsKey(name.name())
				&& tryCompile(cons, ctx, true, tail);
	}

	/**
	 * The function of a defun whose name has a cell ({@link WasmFunctionCells}), or null
	 * for any other name -- and for one the copy of a leaf's body being compiled runs
	 * only while its cell is empty ({@code Ctx.uncelled}).
	 */
	private static WasmLispCompiler.@Nullable WasmFunctionInfo cellOf(String name, WasmLispCompiler.Ctx ctx) {
		WasmLispCompiler.WasmFunctionInfo function = ctx.functions.get(name);
		return function != null && function.entryIndex() >= 0 && !ctx.uncelled.contains(name) ? function : null;
	}

	/**
	 * A quick syntactic filter for {@link WasmLetCompiler}'s unboxed-local eligibility:
	 * does this assignment value LOOK like an integer-operation root (so a raw store has
	 * a fast path worth having)? Precision does not matter for correctness --
	 * {@link #compileRawStore} falls back to a boxed shadow store for anything that does
	 * not actually classify. A bare read of an array a declaration pins to elements no
	 * declaration makes integers is not one: its raw read bails at every evaluation.
	 */
	static boolean isRawAssignShaped(LispVal form, WasmLispCompiler.Ctx ctx) {
		LispVal expr = withoutThe(form);
		if (expr instanceof LispInteger) {
			return true;
		}
		if (WasmDeclaredDoubles.active(ctx) && WasmDeclaredDoubles.proves(expr, ctx)) {
			// a double a float declaration proves: never stored raw
			return false;
		}
		if (expr instanceof LispSymbol sym) {
			// An outer unboxed local: the assignment is a raw-to-raw slot copy.
			return ctx.rawLocals.containsKey(sym.name());
		}
		if (!(expr instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		return switch (head.name()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.MOD, LispNames.REM, LispNames.LOGAND,
					LispNames.LOGIOR, LispNames.LOGXOR, LispNames.LOGNOT, LispNames.ASH, LispNames.ONE_PLUS,
					LispNames.ONE_MINUS, LispNames.LDB, LispNames.MASK_SIGNED_FIELD ->
				true;
			case LispNames.AREF -> expr != form || !readsBoxedElements(cons, ctx);
			default -> ctx.inlinableDefuns.containsKey(head.name());
		};
	}

	/**
	 * Whether a rank-1 {@code aref} reads an array a declaration pins to elements that
	 * are no packed integers -- the general representation with no integer elements
	 * declared, or floats. A local only such reads assign would hold its value in the
	 * shadow at every point, the store's fast path bailing to a fallback that recomputes
	 * the subscript generically, and every boxed read of the local a {@code _ub_read}
	 * call: the heap of a Java {@code PriorityQueue}, whose elements are an
	 * {@code Object[]}, read them so (.kb/wasm-unboxed-locals.md).
	 */
	private static boolean readsBoxedElements(LispCons aref, WasmLispCompiler.Ctx ctx) {
		if (!aref.isProperList()) {
			return false;
		}
		List<LispVal> parts = aref.toList();
		if (parts.size() != 3) {
			return false;
		}
		am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin pin = WasmArrayCompiler.arrayPinOfExpr(parts.get(1), ctx);
		if (pin == null || pin.kind().packedIntWidth() > 0) {
			return false;
		}
		return pin.kind() != am.ik.rontolisp.compiler.DeclaredArrayTypes.Kind.GENERAL || pin.elements() == null;
	}

	/**
	 * The form a {@code (the type form)} wraps, through any nesting, or the form itself:
	 * {@code the} compiles to its value form, so every shape test reads that one
	 * (.kb/declarations-type-checks.md).
	 */
	static LispVal withoutThe(LispVal form) {
		LispVal expr = form;
		while (expr instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.THE.equals(head.name()) && cons.isProperList() && cons.toList().size() == 3) {
			expr = cons.toList().get(2);
		}
		return expr;
	}

	/**
	 * The integer ranges a function body's head declares, for its parameters: the
	 * declarations at the head, and those at the head of a body that is one
	 * {@code (block name ...)} or {@code %fn-block} wrap -- where a defun's and a local
	 * function's sit -- as {@code WasmArrayCompiler.functionBodyDeclaredPins} reads the
	 * array kinds. Specials are left out.
	 * @param bodyExprs the body forms
	 * @param ctx the function's compile context
	 * @return name to declared range
	 */
	static java.util.Map<String, Range> functionBodyDeclaredIntegers(List<LispVal> bodyExprs,
			WasmLispCompiler.Ctx ctx) {
		java.util.Map<String, am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval> intervals = am.ik.rontolisp.compiler.DeclaredIntegerTypes
			.functionBody(bodyExprs, ctx.closRegistry);
		java.util.Map<String, Range> ranges = new java.util.HashMap<>();
		intervals.forEach((name, interval) -> {
			if (!ctx.specialVars.contains(name)) {
				ranges.put(name, new Range(interval.lo(), interval.hi()));
			}
		});
		return ranges.isEmpty() ? java.util.Map.of() : ranges;
	}

	/**
	 * Keeps the required parameters a function body declares an integer range of raw from
	 * the entry on, as a declared {@code let} binding is ({@code WasmLetCompiler}): each
	 * unboxes once, checked against its range ({@link #emitTrustedUnbox}), into an exact
	 * local over that range ({@link RawLocal#declared}) -- where nothing captures it and
	 * only a plain {@code setq} or {@code setf} assigns it. One nothing assigns is worth
	 * it for two raw reads: its boxed ones take the argument as it came.
	 * @param required the function's required parameters
	 * @param bodyExprs its body
	 * @param ctx its compile context, whose locals hold the parameters
	 */
	static void unboxDeclaredParameters(List<String> required, List<LispVal> bodyExprs, WasmLispCompiler.Ctx ctx) {
		if (ctx.declaredIntegers.isEmpty() || !speedTradesEnabled(ctx) || ctx.dynamic || ctx.asyncResume != null
				|| Boolean.getBoolean("rontolisp.debug.norawlocals")) {
			return;
		}
		java.util.Map<String, RawLocal> raw = null;
		for (String name : required) {
			Range range = ctx.declaredIntegers.get(name);
			Integer slot = ctx.locals.get(name);
			if (range == null || slot == null || ctx.boxedVars.contains(name) || ctx.specialVars.contains(name)) {
				continue;
			}
			List<LispVal> assigned = WasmCountedLoopCompiler.plainAssignedValues(bodyExprs, name, ctx);
			if (assigned == null || !am.ik.rontolisp.compiler.DeclaredIntegerTypes.readMostlyRaw(name, bodyExprs)
					&& (!assigned.isEmpty()
							|| am.ik.rontolisp.compiler.DeclaredIntegerTypes.rawUses(name, bodyExprs) < 2)) {
				continue;
			}
			emitTrustedUnbox(slot, range, ctx);
			int i64Slot = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(i64Slot);
			if (raw == null) {
				raw = new java.util.HashMap<>(ctx.rawLocals);
			}
			raw.put(name, RawLocal.declared(i64Slot, range.lo(), range.hi()).boxedIn(assigned.isEmpty() ? slot : -1));
			ctx.locals.remove(name);
		}
		if (raw != null) {
			ctx.rawLocals = raw;
		}
	}

	/**
	 * An expression leaf over the form, taken in the range a declaration gives it, and a
	 * {@code length} in the range every length has ({@link #answersLength}).
	 */
	private static ExprLeaf exprLeaf(LispVal expr, WasmLispCompiler.Ctx ctx) {
		Range trusted = trustedRange(expr, ctx);
		return new ExprLeaf(expr, answersLength(expr, ctx) ? meet(trusted, LENGTHS) : trusted);
	}

	/** What a {@code length} answers: an i31 that is not negative. */
	private static final Range LENGTHS = new Range(0, WasmBignumRuntimeBuilder.I31_MAX);

	/**
	 * Whether a form is a {@code length}, under any number of {@code the}: its value is
	 * an i31 whatever it measures ({@link WasmEmitHelper#tryEmitDirectComparison}), so it
	 * unboxes by the cast alone, with no arm for a boxed integer and nothing to bail on
	 * ({@link #emitTrustedUnboxOf}). Never so at {@code --optimize=size}: there a length
	 * is the operand of the calls every other integer is, whose runs the outliner shares.
	 */
	static boolean answersLength(LispVal expr, WasmLispCompiler.Ctx ctx) {
		if (ctx.optimize.prefersSizeOverSpeed()) {
			return false;
		}
		while (expr instanceof LispCons cons && cons.car() instanceof LispSymbol head && cons.isProperList()) {
			List<LispVal> parts = cons.toList();
			if (LispNames.LENGTH.equals(head.name())) {
				// a program's own definition of the name answers what it likes
				return parts.size() == 2 && !ctx.userDefunNames.contains(LispNames.LENGTH);
			}
			if (!LispNames.THE.equals(head.name()) || parts.size() != 3) {
				return false;
			}
			expr = parts.get(2);
		}
		return false;
	}

	/**
	 * Unboxes the value of {@code expr} held in {@code slot}, an integer of
	 * {@code range}: by {@link #emitTrustedUnbox}, and where the form is a {@code length}
	 * by the i31 cast alone, trapping only on a range that leaves a length out, a false
	 * declaration.
	 */
	private static void emitTrustedUnboxOf(LispVal expr, int slot, Range range, WasmLispCompiler.Ctx ctx) {
		if (!answersLength(expr, ctx)) {
			emitTrustedUnbox(slot, range, ctx);
			return;
		}
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I64_EXTEND_S_I32);
		if (!within(LENGTHS, range)) {
			emitRangeTrap(range, ctx);
		}
	}

	/**
	 * The range a declaration gives the value of a form, or null: a variable's
	 * ({@code Ctx.declaredIntegers}), and the integer type of a {@code (the type form)}
	 * met with its form's. A leaf in such a range unboxes with no bail and traps on a
	 * value outside it ({@link #emitTrustedUnbox}): a false declaration is a trap, never
	 * a wrong value ({@code .kb/declarations-type-checks.md}).
	 * @param expr the form
	 * @param ctx the compile context, whose declarations are the ones in scope
	 * @return the range, or null
	 */
	static @Nullable Range trustedRange(LispVal expr, WasmLispCompiler.Ctx ctx) {
		if (expr instanceof LispSymbol sym) {
			return ctx.rawLocals.containsKey(sym.name()) ? null : ctx.declaredIntegers.get(sym.name());
		}
		if (expr instanceof LispCons cons && cons.car() instanceof LispSymbol head && LispNames.THE.equals(head.name())
				&& cons.isProperList() && cons.toList().size() == 3) {
			List<LispVal> parts = cons.toList();
			return meet(trustedRange(parts.get(2), ctx), declaredRange(parts.get(1), ctx));
		}
		return null;
	}

	/** The range an integer type specifier gives a value, or null. */
	private static @Nullable Range declaredRange(LispVal spec, WasmLispCompiler.Ctx ctx) {
		am.ik.rontolisp.compiler.DeclaredIntegerTypes.Interval interval = am.ik.rontolisp.compiler.DeclaredIntegerTypes
			.of(spec, ctx.closRegistry);
		return interval == null ? null : new Range(interval.lo(), interval.hi());
	}

	/**
	 * The ranges' meet: either alone when the other is null, the first when they do not
	 * meet -- two declarations no value satisfies, one of them false.
	 */
	private static @Nullable Range meet(@Nullable Range a, @Nullable Range b) {
		if (a == null || b == null) {
			return a == null ? b : a;
		}
		long lo = Math.max(a.lo(), b.lo());
		long hi = Math.min(a.hi(), b.hi());
		return lo > hi ? a : new Range(lo, hi);
	}

	/** Whether every value of {@code inner} lies in {@code outer}. */
	private static boolean within(Range inner, Range outer) {
		return inner.lo() >= outer.lo() && inner.hi() <= outer.hi();
	}

	/**
	 * Compiles a form whose {@link #knownRange} is {@code range} to its integer as a raw
	 * {@code i64} on the stack: a shadowless unboxed local's slot, a site with nothing to
	 * bail on raw ({@link #tryCompileRawSubscript}), anything else boxed and unboxed in
	 * that range ({@link #emitTrustedUnbox}), a false declaration trapping there.
	 * @param expr the form
	 * @param range its known range
	 * @param ctx the compile context, whose locals and declarations are the ones in scope
	 */
	static void compileKnownRaw(LispVal expr, Range range, WasmLispCompiler.Ctx ctx) {
		if (expr instanceof LispSymbol sym && ctx.rawLocals.get(sym.name()) instanceof RawLocal raw
				&& !raw.shadowed()) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeI64LocalIndex(raw.i64Slot());
			return;
		}
		if (tryCompileRawSubscript(expr, ctx) != null) {
			return;
		}
		WasmExprCompiler.compileExpr(expr, ctx);
		int slot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		emitTrustedUnboxOf(expr, slot, range, ctx);
	}

	/**
	 * Unboxes the integer in {@code slot} that a declaration gives {@code range}: an i31
	 * or a {@code TYPE_BIGNUM}'s field, with no bail. Anything else traps on the cast,
	 * and a value outside the range on {@link #emitRangeTrap}, each arm checking only
	 * what its representation does not prove: an i31 is within every range that holds the
	 * i31 range, a {@code TYPE_BIGNUM} within i64. A range within the i31 range has the
	 * i31 arm alone: an integer there is never a {@code TYPE_BIGNUM}
	 * ({@code .kb/wasm-bignum.md}), so the cast traps on what the range check would.
	 */
	private static void emitTrustedUnbox(int slot, Range range, WasmLispCompiler.Ctx ctx) {
		if (range.fixnum()) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.I64_EXTEND_S_I32);
			if (!within(new Range(I31_MIN, I31_MAX), range)) {
				emitRangeTrap(range, ctx);
			}
			return;
		}
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		if (!speedTradesEnabled(ctx)) {
			// The size level and a cold copy: _fx_val reads either representation, and
			// anything else -- answered not ok -- traps here as the cast would.
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_FX_VAL);
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.writer.write(Instruction.UNREACHABLE);
			ctx.writer.write(Instruction.END);
			if (!within(Range.FULL, range)) {
				emitRangeTrap(range, ctx);
			}
			return;
		}
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(Type.I31);
		ctx.writer.write(Instruction.IF);
		ctx.writer.write(Type.I64);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I64_EXTEND_S_I32);
		if (!within(new Range(I31_MIN, I31_MAX), range)) {
			emitRangeTrap(range, ctx);
		}
		ctx.writer.write(Instruction.ELSE);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.writeUnsignedLeb128(0);
		if (!within(Range.FULL, range)) {
			emitRangeTrap(range, ctx);
		}
		ctx.writer.write(Instruction.END);
	}

	/**
	 * Traps unless the i64 on the stack lies in {@code range}, leaving it there: a signed
	 * field of 8, 16 or 32 bits by its sign extension, an unsigned field by its bits
	 * above, any other range by one unsigned comparison of the distance from its least
	 * member.
	 */
	private static void emitRangeTrap(Range range, WasmLispCompiler.Ctx ctx) {
		int value = ctx.allocI64Temp();
		ctx.writer.write(Instruction.TEE_LOCAL);
		ctx.writeI64LocalIndex(value);
		int extend = range.equals(signedField(8)) ? Instruction.I64_EXTEND8_S : range.equals(signedField(16))
				? Instruction.I64_EXTEND16_S : range.equals(signedField(32)) ? Instruction.I64_EXTEND32_S : -1;
		if (extend >= 0) {
			ctx.writer.write(extend);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeI64LocalIndex(value);
			ctx.writer.write(Instruction.I64_NE);
		}
		else if (range.lo() == 0 && Long.bitCount(range.hi() + 1) == 1) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(Long.numberOfTrailingZeros(range.hi() + 1));
			ctx.writer.write(Instruction.I64_SHR_U);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(0);
			ctx.writer.write(Instruction.I64_NE);
		}
		else {
			if (range.lo() != 0) {
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(range.lo());
				ctx.writer.write(Instruction.I64_SUB);
			}
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(range.hi() - range.lo());
			ctx.writer.write(Instruction.I64_GT_U);
		}
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.writer.write(Instruction.UNREACHABLE);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(value);
	}

	/**
	 * Compiles an assignment into an unboxed local: the fused fast path stores the raw
	 * i64 into {@code target.i64Slot()} and NULLS the shadow; a bail (or a value that
	 * does not classify as an integer tree at all) stores the BOXED result into the
	 * shadow instead -- the raw slot is then stale and the non-null shadow is
	 * authoritative, whatever tier or type the value is. An exact target has no shadow:
	 * its value is an integer in its range whatever path computes it
	 * ({@link #valueRange}), so the boxed result unboxes into the slot
	 * ({@link #emitUnboxExact}). Leaves NOTHING on the stack; the caller re-reads through
	 * {@link #emitRawLocalBoxedRead} when the assignment's value is needed.
	 * @return the ordinary local that holds the stored value boxed, whichever path
	 * computed it, or -1 where none does ({@link RawLocal#boxedIn})
	 */
	static int compileRawStore(LispVal form, WasmLispCompiler.Ctx ctx, RawLocal target) {
		LispVal expr = withoutThe(form);
		if (target.counted()) {
			// A counted induction variable has no shadow to bail into, which is exactly
			// why WasmDotimesCompiler refuses the shape when anything in the loop could
			// assign the name. Reaching here means that scan missed a write.
			throw new IllegalStateException("a counted loop variable cannot be assigned");
		}
		if (expr instanceof LispInteger lit) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(lit.value());
			emitStoreCheck(new Range(lit.value(), lit.value()), target, ctx);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(target.i64Slot());
			emitNullShadow(target, ctx);
			return -1;
		}
		if (ctx.asyncResume == null && !LispMacroExpander.containsComplex(expr)) {
			// A complex literal or complex/conjugate form voids every integer
			// proof (the fused bail would fall back to the real-only _rat_*
			// helpers, which signal for a holder instead of answering complex
			// -- the JVM twin's identical gate). The boxed value lands in the
			// shadow instead, which is then authoritative.
			if (expr instanceof LispSymbol sym && ctx.rawLocals.get(sym.name()) instanceof RawLocal src
					&& (target.shadowed() || !src.shadowed())) {
				// A raw-to-raw copy ((setq a b) with both unboxed) transfers BOTH
				// slots: total for every tier -- whatever the source holds, its shadow
				// (sentinel or boxed value) carries it -- so no guard and no bail.
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(src.i64Slot());
				if (!src.shadowed()) {
					emitStoreCheck(src.range(), target, ctx);
				}
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(target.i64Slot());
				if (!src.shadowed()) {
					// A counted or exact source has no shadow: its raw slot is always
					// authoritative, so the target's is too.
					emitNullShadow(target, ctx);
					return src.boxSlot();
				}
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(src.shadowSlot());
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writer.writeUnsignedLeb128(target.shadowSlot());
				return -1;
			}
			Classified classified = classifyOrdered(expr, ctx,
					site -> nodes(classify(expr, ctx, java.util.Map.of(), site, 0)));
			List<Node> leaves = classified == null ? List.of() : classified.site().leaves;
			Node root = classified == null ? null : classified.roots().get(0);
			if (root instanceof ConstLeaf c) {
				// A tree folded to a literal: the raw value directly, no blocks.
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(c.value());
				emitStoreCheck(new Range(c.value(), c.value()), target, ctx);
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(target.i64Slot());
				emitNullShadow(target, ctx);
				return -1;
			}
			if (classified != null && (root instanceof OpNode || root instanceof ArefLeaf || root instanceof CelledCall)
					&& countOps(root) <= MAX_OPS && leaves.size() <= MAX_EXPR_LEAVES) {
				int savedI64 = ctx.nextI64Local;
				evalLeaves(classified, ctx);
				ctx.fxLitTempSlot = -1;
				if (!canBail(classified.site(), List.of(root))) {
					// Nothing can bail: the raw store is the whole assignment.
					emitFastEntry(classified.site(), ctx);
					emitFast(root, ctx);
					emitStoreCheck(range(root), target, ctx);
					ctx.writer.write(Instruction.SET_LOCAL);
					ctx.writeI64LocalIndex(target.i64Slot());
					emitNullShadow(target, ctx);
					ctx.nextI64Local = savedI64;
					return -1;
				}
				// block $done { block $bail { unboxes; fast; raw store; null shadow;
				// br $done } fallback -> shadow store } end
				ctx.writer.write(Instruction.BLOCK, 0x40);
				ctx.writer.write(Instruction.BLOCK, 0x40);
				emitFastEntry(classified.site(), ctx);
				emitFast(root, ctx);
				emitStoreCheck(range(root), target, ctx);
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(target.i64Slot());
				emitNullShadow(target, ctx);
				ctx.writer.write(Instruction.BR, 1);
				ctx.writer.write(Instruction.END);
				emitFallbacks(List.of(root), ctx);
				emitShadowStore(target, ctx);
				ctx.writer.write(Instruction.END);
				ctx.nextI64Local = savedI64;
				return -1;
			}
		}
		WasmExprCompiler.compileExpr(expr, ctx);
		if (!target.shadowed() && answersLength(expr, ctx)) {
			// A length into a slot: an i31, checked against a declared range that
			// leaves a length out.
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.I64_EXTEND_S_I32);
			emitStoreCheck(LENGTHS, target, ctx);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(target.i64Slot());
			return -1;
		}
		return emitShadowStore(target, ctx);
	}

	/**
	 * Stores the boxed value on the stack into an unboxed local: into its shadow, or for
	 * an exact local, which has none, unboxed into its slot -- a declared one's checked
	 * against its range in the arm of each representation that does not prove it
	 * ({@link #emitTrustedUnbox}), so a fixnum stored into a 32-bit slot is checked by
	 * nothing.
	 * @return the ordinary local an exact local's box was read from, or -1 for a shadowed
	 * one
	 */
	private static int emitShadowStore(RawLocal target, WasmLispCompiler.Ctx ctx) {
		if (target.shadowed()) {
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(target.shadowSlot());
			return -1;
		}
		int slot = ctx.allocTemp();
		if (target.checked()) {
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			emitTrustedUnbox(slot, target.range(), ctx);
		}
		else {
			emitUnboxExact(slot, ctx);
		}
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(target.i64Slot());
		return slot;
	}

	/**
	 * Traps unless the i64 on the stack lies in a declared local's range, where the
	 * value's own range does not prove it does ({@link RawLocal#checked}).
	 */
	private static void emitStoreCheck(Range value, RawLocal target, WasmLispCompiler.Ctx ctx) {
		if (target.checked() && !within(value, target.range())) {
			emitRangeTrap(target.range(), ctx);
		}
	}

	/**
	 * Unboxes the integer on the stack that an exact local's assignment answers -- an i31
	 * or a {@code TYPE_BIGNUM}, an integer inside i64 being one of the two
	 * ({@code .kb/wasm-bignum.md}). Anything else traps: only a false declaration of the
	 * array an element was read from can answer one ({@link #valueRange}).
	 * @param slot the ordinary local that keeps the box
	 */
	private static void emitUnboxExact(int slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.TEE_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(Type.I31);
		ctx.writer.write(Instruction.IF);
		ctx.writer.write(Type.I64);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I64_EXTEND_S_I32);
		ctx.writer.write(Instruction.ELSE);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.writeUnsignedLeb128(0);
		ctx.writer.write(Instruction.END);
	}

	// Marks the raw i64 slot authoritative: shadow := the module's raw-local
	// sentinel (a private TYPE_CELL instance). Null cannot be the marker -- nil IS
	// null, and a local assigned nil must read back as nil. An exact local has no
	// shadow: its slot is always authoritative.
	private static void emitNullShadow(RawLocal target, WasmLispCompiler.Ctx ctx) {
		if (!target.shadowed()) {
			return;
		}
		ctx.writer.write(Instruction.GET_GLOBAL);
		ctx.writer.writeUnsignedLeb128(ctx.rawSentinelGlobalIndex);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(target.shadowSlot());
	}

	// Pushes i32 1 when the shadow in `slot` is the sentinel (raw value valid).
	private static void emitShadowIsSentinel(int slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GET_GLOBAL);
		ctx.writer.writeUnsignedLeb128(ctx.rawSentinelGlobalIndex);
		ctx.writer.write(Instruction.REF_EQ);
	}

	/**
	 * Reads an unboxed local as an ordinary boxed value: the shadow when it is not the
	 * sentinel, else the raw i64 boxed (an i31 in the fixnum range, so a loop-counter
	 * read allocates nothing).
	 *
	 * <p>
	 * The whole sequence lives in the shared {@code _ub_read} helper
	 * ({@link WasmFxRuntimeBuilder#buildUbReadBody}) rather than inline, so an occurrence
	 * costs three instructions instead of ~42 bytes. It used to inline because
	 * {@code _int_new}'s call overhead dominated for loop counters -- but stage 4's fused
	 * comparisons took every hot counter read onto the RAW path, which never reaches
	 * here, and the sites that remain are cold generic readers in library code: 19,392 of
	 * them in a cl-postgres component, 9.5% of the module. That is exactly the
	 * "re-measure before restructuring" trigger {@code .kb/wasm-unboxed-locals.md}
	 * recorded.
	 */
	static void emitRawLocalBoxedRead(RawLocal raw, WasmLispCompiler.Ctx ctx) {
		if (!raw.shadowed()) {
			emitBoxRanged(raw.i64Slot(), raw, ctx);
			return;
		}
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(raw.shadowSlot());
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(raw.i64Slot());
		WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_UB_READ);
	}

	/**
	 * Reads a shadowless local -- counted or exact -- boxed: the box its value came in
	 * where a local holds it ({@link RawLocal#boxedIn}), else its i64 slot boxed by its
	 * range, a bare {@code ref.i31} when every value it can hold is a fixnum
	 * ({@link #emitCountedBox}), the i31 test and {@code _int_new} otherwise
	 * ({@link #emitBoxI64FromSlot}), or the call alone ({@link RawLocal#boxedByCalls}).
	 */
	private static void emitBoxRanged(int i64Slot, RawLocal raw, WasmLispCompiler.Ctx ctx) {
		if (raw.boxSlot() >= 0) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(raw.boxSlot());
		}
		else if (raw.fixnum()) {
			emitCountedBox(i64Slot, ctx);
		}
		else if (raw.boxedByCall()) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeI64LocalIndex(i64Slot);
			WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
		}
		else {
			emitBoxI64FromSlot(i64Slot, ctx);
		}
	}

	/**
	 * Boxes a COUNTED loop variable's i64 slot: a bare {@code ref.i31}, with neither the
	 * range test {@link #emitBoxI64FromSlot} needs nor the shadow test
	 * {@link #emitRawLocalBoxedRead} needs. A literal bound below the i31 ceiling is what
	 * buys both away ({@link WasmDotimesCompiler}).
	 */
	static void emitCountedBox(int i64Slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(i64Slot);
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	/**
	 * Boxes the raw i64 held in an i64 scratch/raw local into an eqref: the i31 range
	 * boxes inline ({@code ref.i31}, allocation- and call-free -- a loop counter's every
	 * read and most fused-site roots take this arm); only an out-of-range value pays the
	 * {@code _int_new} call and its TYPE_BIGNUM allocation.
	 */
	private static void emitBoxI64FromSlot(int i64Slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(i64Slot);
		if (!speedTradesEnabled(ctx)) {
			// The size level and a cold copy: _int_new makes the same test.
			WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
			return;
		}
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(33);
		ctx.writer.write(Instruction.I64_SHL);
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(33);
		ctx.writer.write(Instruction.I64_SHR_S);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(i64Slot);
		ctx.writer.write(Instruction.I64_EQ);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(i64Slot);
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.writer.write(Instruction.ELSE);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(i64Slot);
		WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
		ctx.writer.write(Instruction.END);
	}

	/**
	 * Whether a defun qualifies for fused-call substitution: fixed arity (no lambda-list
	 * markers), and a single body expression (after any leading {@code declare}s) that is
	 * a CLOSED integer-operation tree over the parameters -- every symbol in it is a
	 * parameter or a whitelisted operator head ({@code + - * mod rem logand logior
	 * logxor lognot ash 1+ 1- ldb byte aref}), every literal an integer. Closedness is
	 * what makes the substitution hygienic (the body cannot capture a caller binding) and
	 * the pure-operator whitelist is what makes the fallback's recomputation safe.
	 * Uniqueness of the defun (single definition, non-{@code --dynamic}) is checked by
	 * the caller in {@code WasmLispCompiler}.
	 */
	static boolean isInlinableDefun(WasmLispCompiler.DefunDecl defun) {
		return isInlinableDefun(defun, java.util.Map.of());
	}

	/**
	 * As {@link #isInlinableDefun(WasmLispCompiler.DefunDecl)}, a call of a defun in
	 * {@code inlinable} counting as a node of the body: what lets ironclad's
	 * {@code ub32ref/be}, a {@code dpb} of two {@code ub16ref/be} calls, substitute whole
	 * once {@code ub16ref/be} is known to ({@code WasmLispCompiler} grows the set to a
	 * fixpoint, so the order of the definitions decides nothing).
	 * @param defun the defun
	 * @param inlinable the defuns already found inlinable
	 * @return whether its calls may substitute its body
	 */
	static boolean isInlinableDefun(WasmLispCompiler.DefunDecl defun,
			java.util.Map<String, WasmLispCompiler.DefunDecl> inlinable) {
		if (defun.variadic()) {
			return false;
		}
		for (String param : defun.paramNames()) {
			if (PackageRegistry.isClLambdaListKeyword(param)) {
				return false;
			}
		}
		LispVal body = inlinableBody(defun);
		return body != null && isClosedIntTree(body, defun.paramNames(), inlinable)
				&& ArgumentOrder.readsEach(body, defun.paramNames());
	}

	/**
	 * The expression a call substitutes for a defun: its single body expression, read
	 * through the clear a program with a multiple-value operator settles every defun tail
	 * with ({@link LispMacroExpander#clearedForm}); the fused call clears instead
	 * ({@link #tryCompileDefunCall}).
	 */
	static @Nullable LispVal inlinableBody(WasmLispCompiler.DefunDecl defun) {
		LispVal body = singleBodyExpr(defun.bodyExprs());
		return body == null ? null : LispMacroExpander.clearedForm(body);
	}

	// The single non-declare body expression, or null when the body has none or more
	// than one.
	@org.jspecify.annotations.Nullable
	private static LispVal singleBodyExpr(List<LispVal> bodyExprs) {
		LispVal single = null;
		for (LispVal expr : bodyExprs) {
			if (expr instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DECLARE.equals(head.name())) {
				continue;
			}
			if (single != null) {
				return null;
			}
			single = expr;
		}
		return single;
	}

	/**
	 * Whether {@code spec} is a {@code (byte size position)} of two literal non-negative
	 * integers.
	 */
	private static boolean isLiteralByteSpec(LispVal spec) {
		if (!(spec instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)
				|| !LispNames.BYTE.equals(head.name())) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		return parts.size() == 3 && parts.get(1) instanceof LispInteger size && size.value() >= 0
				&& parts.get(2) instanceof LispInteger position && position.value() >= 0;
	}

	private static boolean isClosedIntTree(LispVal expr, List<String> params) {
		return isClosedIntTree(expr, params, java.util.Map.of());
	}

	/**
	 * With a non-null {@code ctx}, a call to a fusion-inlinable defun also qualifies as a
	 * tree node (a local function like sigma0 wraps {@code rol32}); the defun's own body
	 * was validated when it was collected.
	 */
	private static boolean isClosedIntTree(LispVal expr, List<String> params,
			WasmLispCompiler.@org.jspecify.annotations.Nullable Ctx ctx) {
		return isClosedIntTree(expr, params, ctx == null ? java.util.Map.of() : ctx.inlinableDefuns);
	}

	/**
	 * Whether the expression is a closed integer tree over the parameters, a call of a
	 * defun in {@code inlinable} counting as a node.
	 */
	private static boolean isClosedIntTree(LispVal form, List<String> params,
			java.util.Map<String, WasmLispCompiler.DefunDecl> inlinable) {
		LispVal expr = withoutThe(form);
		if (expr instanceof LispInteger) {
			return true;
		}
		if (expr instanceof LispSymbol sym) {
			return params.contains(sym.name());
		}
		if (!(expr instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		int arity = parts.size() - 1;
		boolean headOk = switch (head.name()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR ->
				arity >= 2;
			case LispNames.MOD, LispNames.REM, LispNames.ASH, LispNames.AREF, LispNames.BYTE, LispNames.LDB ->
				arity == 2;
			case LispNames.DPB -> arity == 3 && isLiteralByteSpec(parts.get(2));
			case LispNames.LOGNOT, LispNames.ONE_PLUS, LispNames.ONE_MINUS -> arity == 1;
			default -> false;
		};
		if (!headOk) {
			WasmLispCompiler.DefunDecl defun = inlinable.get(head.name());
			if (defun == null || arity != defun.paramNames().size()) {
				return false;
			}
		}
		for (int i = 1; i < parts.size(); i++) {
			if (!isClosedIntTree(parts.get(i), params, inlinable)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Classifies an expression into a fusion tree. Anything that is not a literal
	 * i64-range integer or a fusable operation over fusable arguments becomes an
	 * {@link ExprLeaf}, compiled by the ordinary expression compiler and guarded at
	 * runtime. Leaf nodes are REGISTERED into {@code leaves} at creation, so the leaf
	 * evaluation order is the source order of the ORIGINAL call arguments -- inlined
	 * defun bodies reuse the already-registered argument nodes and add nothing.
	 *
	 * <p>
	 * A call to an inlinable defun ({@code Ctx.inlinableDefuns}: mod32+/rol32-style
	 * one-liner arithmetic wrappers) substitutes the defun's body with the parameters
	 * bound to the classified arguments: a parameter used ONCE takes the argument's tree
	 * directly (fusion continues through it), a parameter used more than once takes the
	 * argument demoted to a shared leaf (evaluated once into its scratch local, read at
	 * every occurrence -- the call-by-value semantics). The fallback recomputes the SAME
	 * substituted tree through the generic helpers, which computes exactly what the real
	 * call chain would: the same operations over the same values.
	 */
	@org.jspecify.annotations.Nullable
	private static Node classify(LispVal expr, WasmLispCompiler.Ctx ctx, java.util.Map<String, Node> env, Site site,
			int depth) {
		if (!env.isEmpty() || !(expr instanceof LispCons)) {
			return classifyLocated(expr, ctx, env, site, depth);
		}
		if (site.ordering.opaque.contains(expr)) {
			// A form whose application must happen where it stands (OrderPlan): the
			// leaf evaluation runs it, in order, like any other leaf.
			return registerLeaf(exprLeaf(expr, ctx), site);
		}
		@Nullable LispVal outerTop = site.top;
		site.top = expr;
		try {
			return classifyLocated(expr, ctx, env, site, depth);
		}
		finally {
			site.top = outerTop;
		}
	}

	@org.jspecify.annotations.Nullable
	private static Node classifyLocated(LispVal expr, WasmLispCompiler.Ctx ctx, java.util.Map<String, Node> env,
			Site site, int depth) {
		SourceLocation location = expr instanceof LispCons ? SourceProvenance.locate(expr) : null;
		if (location == null || location.file() == null) {
			return classifyHere(expr, ctx, env, site, depth);
		}
		LispCons outerSource = site.source;
		String outerOwner = site.sourceOwner;
		site.source = (LispCons) expr;
		site.sourceOwner = site.bodyOwner;
		try {
			return classifyHere(expr, ctx, env, site, depth);
		}
		finally {
			site.source = outerSource;
			site.sourceOwner = outerOwner;
		}
	}

	@org.jspecify.annotations.Nullable
	private static Node classifyHere(LispVal expr, WasmLispCompiler.Ctx ctx, java.util.Map<String, Node> env, Site site,
			int depth) {
		List<Node> leaves = site.leaves;
		if (expr instanceof LispInteger i) {
			return new ConstLeaf(i.value());
		}
		if (expr instanceof LispSymbol sym) {
			Node bound = env.get(sym.name());
			if (bound != null) {
				return bound;
			}
			if (!env.isEmpty()) {
				// A free symbol inside an inlined body would compile in the CALLER's
				// scope -- a hygiene violation. Bodies are pre-checked closed, so this
				// is a defensive bail, not a reachable path.
				return null;
			}
			RawLocal raw = ctx.rawLocals.get(sym.name());
			if (raw != null) {
				if (!site.assignedNames.contains(sym.name())) {
					// No leaf in this site can reassign the local, so every occurrence
					// may share ONE snapshot/resolve instead of paying its own.
					RawLeaf shared = site.sharedRawLeaves.get(sym.name());
					if (shared == null) {
						shared = new RawLeaf(raw);
						site.sharedRawLeaves.put(sym.name(), shared);
						registerLeaf(shared, site);
					}
					return shared;
				}
				return registerLeaf(new RawLeaf(raw), site);
			}
		}
		if (!(expr instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol sym)) {
			return registerLeaf(exprLeaf(expr, ctx), site);
		}
		List<LispVal> parts = cons.toList();
		int arity = parts.size() - 1;
		String op = sym.name();
		if (LispNames.THE.equals(op) && arity == 2) {
			// (the type form) compiles to its form; the type is not evaluated. An integer
			// type is a range the value of a leaf is taken in (trustedRange).
			Node inner = classify(parts.get(2), ctx, env, site, depth);
			Range declared = declaredRange(parts.get(1), ctx);
			if (inner instanceof ExprLeaf leaf && declared != null) {
				leaf.trusted = meet(leaf.trusted, declared);
			}
			if (inner instanceof ArefLeaf leaf && leaf.general && declared != null) {
				// a general array's element asserted of an integer type
				leaf.elements = meet(leaf.elements, declared);
			}
			return inner;
		}
		if (LispNames.AREF.equals(op) && arity == 2 && env.isEmpty()) {
			// A rank-1 aref: the fast path reads a packed integer vector's element raw
			// (no _int_new box); any other array bails to the generic aref fallback.
			// Inside an inlined body (env non-empty) the array is a parameter, which
			// the slot-based ArefLeaf reads through the caller's variable it stands for
			// (the case below) or not at all.
			return arefLeaf(new ArefLeaf(parts.get(1), site.source, site.sourceOwner, ctx), parts.get(2), ctx, site,
					depth);
		}
		if (LispNames.AREF.equals(op) && arity == 2 && parts.get(1) instanceof LispSymbol array
				&& site.arrayEnv.get(array.name()) instanceof LispVal callerArray) {
			// An inlined body's read of an array parameter: the read is of the caller's
			// variable the parameter stands for, its index this body's.
			return arefLeaf(new ArefLeaf(callerArray, site.source, site.sourceOwner, ctx), parts.get(2), ctx, site,
					depth, env);
		}
		if (LispNames.LDB.equals(op) && arity == 2) {
			// (ldb (byte s p) x) with a literal byte spec lowers to its pure
			// logand/ash expansion, which classifies as an ordinary subtree -- exactly
			// the code the unfused compiler would emit for it.
			if (parts.get(1) instanceof LispCons spec && spec.car() instanceof LispSymbol specHead
					&& LispNames.BYTE.equals(specHead.name()) && spec.cdr() instanceof LispCons sCell
					&& sCell.car() instanceof LispInteger && sCell.cdr() instanceof LispCons pCell
					&& pCell.car() instanceof LispInteger && pCell.cdr() instanceof am.ik.rontolisp.LispNil) {
				// One expansion per form, so a classification repeated with a form made
				// opaque (OrderPlan) meets the same conses again.
				LispVal expanded = site.ordering.expansions.computeIfAbsent(cons,
						form -> LispMacroExpander.expandLdb((LispCons) form));
				return classify(expanded, ctx, env, site, depth);
			}
			return env.isEmpty() ? registerLeaf(exprLeaf(expr, ctx), site) : null;
		}
		if (LispNames.DPB.equals(op) && arity == 3 && isLiteralByteSpec(parts.get(2))) {
			// (dpb new (byte s p) n) with a literal byte spec lowers to its masked
			// logior expansion, as the unfused compiler lowers it, the new byte first.
			LispVal expanded = site.ordering.expansions.computeIfAbsent(cons,
					form -> LispMacroExpander.expandDpb((LispCons) form));
			return classify(expanded, ctx, env, site, depth);
		}
		if (LispNames.FUNCALL.equals(op) && arity >= 1 && parts.get(1) instanceof LispSymbol fvar
				&& !env.containsKey(fvar.name()) && depth < MAX_INLINE_DEPTH) {
			// (funcall __FLETn_f args...) of a let-bound local function (the flet
			// lowering): substitute its body exactly like an inlinable defun's. The
			// function-position read of the variable is pure, so eliding it is
			// unobservable.
			LocalIntLambda lambda = ctx.localIntLambdas.get(fvar.name());
			if (lambda != null && arity - 1 == lambda.params().size()) {
				Node substituted = substituteCall(lambda.params(), lambda.body(), parts.subList(2, parts.size()), ctx,
						env, site, depth, null, null);
				if (substituted != null) {
					return substituted;
				}
			}
		}
		WasmLispCompiler.DefunDecl inlinable = ctx.inlinableDefuns.get(op);
		WasmLispCompiler.WasmFunctionInfo celled = inlinable == null ? null : cellOf(op, ctx);
		// A name with a cell is substituted where the site keeps the order a replacement
		// would see (keepsCelledOrder) and its entry takes the arguments as they are.
		if (inlinable != null && arity == inlinable.paramNames().size() && depth < MAX_INLINE_DEPTH
				&& (celled == null || (site.ordering.substitutesCelled && celled.cellGlobal() >= 0 && !celled.variadic()
						&& celled.optionals() == 0))) {
			LispVal body = java.util.Objects.requireNonNull(inlinableBody(inlinable));
			Node substituted = substituteCall(inlinable.paramNames(), body, parts.subList(1, parts.size()), ctx, env,
					site, depth, op, celled);
			if (substituted != null) {
				return substituted;
			}
			// The body did not classify under this env (a parameter-shaped aref, say):
			// fall through to the ordinary leaf treatment of the call itself.
		}
		if (LispNames.MASK_SIGNED_FIELD.equals(op)) {
			// A literal size from 1 to 64: the low bits of the result depend only on the
			// low bits of the operand, which emitFast computes WRAPPED and then
			// sign-extends. Any other size is a leaf the lowering owns.
			int size = LispMacroExpander.maskSignedFieldSize(cons);
			if (size < 1 || size > 64) {
				return env.isEmpty() ? registerLeaf(exprLeaf(expr, ctx), site) : null;
			}
			LispMacroExpander.UnsignedShift shift = size == 64 ? LispMacroExpander.unsignedShift(parts.get(2)) : null;
			if (shift != null) {
				return classifyUnsignedShift(shift, ctx, env, site, depth);
			}
			Node arg = classify(parts.get(2), ctx, env, site, depth);
			return arg == null ? null : applied(makeOp(op, List.of(new ConstLeaf(size), arg), site), site);
		}
		if (LispNames.VALUES.equals(op) && arity == 1 && parts.get(1) instanceof LispCons quotient
				&& quotient.car() instanceof LispSymbol quotientOp && LispNames.FLOOR.equals(quotientOp.name())) {
			// (values (floor a b)), Java's floorDiv: the one value an operand takes
			return classify(quotient, ctx, env, site, depth);
		}
		boolean fusable = switch (op) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR ->
				arity >= 2;
			case LispNames.MOD, LispNames.REM, LispNames.ASH, LispNames.TRUNCATE, LispNames.FLOOR -> arity == 2;
			case LispNames.LOGNOT, LispNames.ONE_PLUS, LispNames.ONE_MINUS -> arity == 1;
			default -> false;
		};
		if (!fusable) {
			// Inside an inlined body every form must classify (an unfusable form would
			// compile in the CALLER's scope and break hygiene); at the top level it is
			// an ordinary guarded leaf.
			return env.isEmpty() ? registerLeaf(exprLeaf(expr, ctx), site) : null;
		}
		for (int i = 1; i < parts.size(); i++) {
			// A literal double keeps the node on the existing f64 literal path; any
			// other non-integer literal (ratio, big integer) would make the fast path
			// pointless -- the generic compiler owns those shapes. So does an operand a
			// float declaration proves a double (WasmDeclaredDoubles), outside an inlined
			// body, whose symbols are its parameters.
			if (parts.get(i) instanceof LispDouble || parts.get(i) instanceof am.ik.rontolisp.LispBigInteger
					|| parts.get(i) instanceof am.ik.rontolisp.LispRatio || env.isEmpty()
							&& WasmDeclaredDoubles.active(ctx) && WasmDeclaredDoubles.proves(parts.get(i), ctx)) {
				return env.isEmpty() ? registerLeaf(exprLeaf(expr, ctx), site) : null;
			}
		}
		int leafMark = leaves.size();
		int eventMark = site.events.size();
		int celledMark = site.celledCalls.size();
		java.util.Set<String> shared = new java.util.HashSet<>(site.sharedRawLeaves.keySet());
		List<Node> args = new ArrayList<>(arity);
		for (int i = 1; i < parts.size(); i++) {
			Node arg = classify(parts.get(i), ctx, env, site, depth);
			if (arg == null) {
				return null;
			}
			args.add(arg);
		}
		if ((LispNames.TRUNCATE.equals(op) || LispNames.FLOOR.equals(op))
				&& args.stream().anyMatch(WasmIntFusionCompiler::readsBailingLeaf)) {
			// A quotient over a leaf that can bail stays the leaf it was: unfused it
			// divides two i31s inline, where fused it brings its generic division into
			// the fallback and into every order probe -- and over bignums, which bail
			// every time, it is the faster.
			leaves.subList(leafMark, leaves.size()).clear();
			site.events.subList(eventMark, site.events.size()).clear();
			site.celledCalls.subList(celledMark, site.celledCalls.size()).clear();
			site.sharedRawLeaves.keySet().retainAll(shared);
			return env.isEmpty() ? registerLeaf(exprLeaf(expr, ctx), site) : null;
		}
		return applied(switch (op) {
			case LispNames.ONE_PLUS -> makeOp(LispNames.ADD, List.of(args.get(0), new ConstLeaf(1)), site);
			case LispNames.ONE_MINUS -> makeOp(LispNames.SUB, List.of(args.get(0), new ConstLeaf(1)), site);
			default -> makeOp(op, args, site);
		}, site);
	}

	@Nullable private static Node classifyUnsignedShift(LispMacroExpander.UnsignedShift shift, WasmLispCompiler.Ctx ctx,
			java.util.Map<String, Node> env, Site site, int depth) {
		Node operand = classify(shift.operand(), ctx, env, site, depth);
		if (operand == null) {
			return null;
		}
		SourceLocation location = SourceProvenance.locate(shift.masked());
		LispCons outerSource = site.source;
		String outerOwner = site.sourceOwner;
		if (location != null && location.file() != null) {
			site.source = shift.masked();
			site.sourceOwner = site.bodyOwner;
		}
		Node integer;
		try {
			integer = applied(makeOp(LispNames.LOGAND, List.of(operand, new ConstLeaf(-1)), site), site);
		}
		finally {
			site.source = outerSource;
			site.sourceOwner = outerOwner;
		}
		Node count = shift.count() instanceof LispInteger literal ? new ConstLeaf(literal.value())
				: classify(shift.count(), ctx, env, site, depth);
		return count == null ? null : applied(makeOp(USHR, List.of(integer, count), site), site);
	}

	/**
	 * Builds an operation node, folding it to a constant when every argument is a literal
	 * and the exact result fits an i64 -- inlined bodies produce shapes like
	 * {@code (ash a (- s 32))} with both shift operands literal, where folding turns a
	 * checked {@code _fx_sub} + {@code _fx_ash} helper pair into a plain shift. Folding
	 * never changes a result: it computes exactly what the fast path would (and bails to
	 * the ordinary node on overflow or a zero divisor, so the runtime's promotion/trap
	 * behavior is preserved).
	 */
	private static Node makeOp(String op, List<Node> args, Site site) {
		for (Node arg : args) {
			if (!(arg instanceof ConstLeaf)) {
				return new OpNode(op, args, site.source, site.sourceOwner);
			}
		}
		try {
			long acc = ((ConstLeaf) args.get(0)).value();
			if (LispNames.LOGNOT.equals(op)) {
				return new ConstLeaf(~acc);
			}
			for (int i = 1; i < args.size(); i++) {
				long v = ((ConstLeaf) args.get(i)).value();
				acc = switch (op) {
					case LispNames.ADD -> Math.addExact(acc, v);
					case LispNames.SUB -> Math.subtractExact(acc, v);
					case LispNames.MUL -> Math.multiplyExact(acc, v);
					case LispNames.LOGAND -> acc & v;
					case LispNames.LOGIOR -> acc | v;
					case LispNames.LOGXOR -> acc ^ v;
					case LispNames.MOD -> Math.floorMod(acc, v);
					case LispNames.REM -> acc % v;
					case LispNames.TRUNCATE, LispNames.FLOOR -> {
						if (acc == Long.MIN_VALUE && v == -1) {
							throw new ArithmeticException("quotient out of i64");
						}
						yield LispNames.FLOOR.equals(op) ? Math.floorDiv(acc, v) : acc / v;
					}
					case LispNames.ASH -> foldAsh(acc, v);
					case LispNames.MASK_SIGNED_FIELD -> signExtend(v, (int) acc);
					case USHR -> acc >>> v;
					default -> throw new ArithmeticException("not foldable");
				};
			}
			return new ConstLeaf(acc);
		}
		catch (ArithmeticException overflowOrZeroDivide) {
			return new OpNode(op, args, site.source, site.sourceOwner);
		}
	}

	/**
	 * The signed value of the low {@code size} bits of {@code value},
	 * {@code 1 <= size <= 64}.
	 */
	private static long signExtend(long value, int size) {
		int shift = 64 - size;
		return (value << shift) >> shift;
	}

	private static long foldAsh(long value, long count) {
		if (count <= 0) {
			return value >> Math.min(-count, 63);
		}
		if (count > 62) {
			throw new ArithmeticException("shift out of i64");
		}
		long shifted = value << count;
		if ((shifted >> count) != value) {
			throw new ArithmeticException("shift out of i64");
		}
		return shifted;
	}

	/**
	 * Substitutes an inlinable body with the parameters bound to the classified
	 * arguments. Each argument is classified ONCE (registering its leaves in source
	 * order, so evaluation order and once-only side effects are preserved) and the
	 * resulting node is shared across every occurrence of its parameter -- a shared
	 * interior node re-emits its pure arithmetic, a shared leaf re-reads its scratch
	 * slot. On failure the leaves registered by this attempt are rolled back, so the
	 * caller's fall-through leaf treatment does not ALSO evaluate them (evaluating a
	 * side-effecting argument twice). A {@code celled} function's body comes back as a
	 * {@link CelledCall} over the arguments' nodes.
	 */
	@org.jspecify.annotations.Nullable
	private static Node substituteCall(List<String> params, LispVal body, List<LispVal> args, WasmLispCompiler.Ctx ctx,
			java.util.Map<String, Node> env, Site site, int depth, @Nullable String owner,
			WasmLispCompiler.@Nullable WasmFunctionInfo celled) {
		List<Node> leaves = site.leaves;
		// An accessor-shaped body -- exactly (aref P I) over parameters/literals -- maps
		// straight onto an ArefLeaf over the CALLER's operand expressions, provided each
		// is a bare symbol or literal at the top env (pure, so re-reading and eliding the
		// call are unobservable). This is what lets a typed-struct accessor call
		// ((sha256-regs-a regs), a one-line (aref s 0) defun) read a packed vector's
		// element raw inside a fused tree instead of surviving as a boxed call leaf: the
		// general classify below refuses aref under a non-empty env, because the
		// slot-based ArefLeaf cannot express parameter references. Not for a name with a
		// cell: its fallback calls the entry over the arguments, which this shape never
		// classifies.
		if (celled == null && env.isEmpty() && body instanceof LispCons bodyCons && bodyCons.isProperList()
				&& bodyCons.car() instanceof LispSymbol bodyHead && LispNames.AREF.equals(bodyHead.name())) {
			List<LispVal> bodyParts = bodyCons.toList();
			if (bodyParts.size() == 3) {
				LispVal arr = inlineArefOperand(bodyParts.get(1), params, args);
				LispVal idx = inlineArefOperand(bodyParts.get(2), params, args);
				if (arr != null && idx != null) {
					SourceLocation location = SourceProvenance.locate(bodyCons);
					boolean located = location != null && location.file() != null;
					return arefLeaf(
							new ArefLeaf(arr, located ? bodyCons : site.source,
									located ? (owner != null ? owner : site.bodyOwner) : site.sourceOwner, ctx),
							idx, ctx, site, depth);
				}
			}
		}
		// A parameter that only ever names an aref's array (ironclad's ub16ref/be over
		// its octet vector) is no operand: the body's reads read the caller's variable it
		// stands for. Not for a name with a cell, whose fallback calls the entry over
		// every argument's node.
		java.util.Map<String, LispVal> arrayEnv = celled == null ? arrayParams(params, body, args, env, site, ctx)
				: java.util.Map.of();
		if (arrayEnv == null) {
			return null;
		}
		int mark = leaves.size();
		int eventMark = site.events.size();
		int celledMark = site.celledCalls.size();
		java.util.Set<String> shared = new java.util.HashSet<>(site.sharedRawLeaves.keySet());
		java.util.Map<String, Node> callEnv = new java.util.HashMap<>();
		List<Node> argNodes = new ArrayList<>(params.size());
		Node substituted = null;
		boolean classified = true;
		for (int i = 0; i < params.size(); i++) {
			if (arrayEnv.containsKey(params.get(i))) {
				continue;
			}
			Node argNode = classify(args.get(i), ctx, env, site, depth);
			if (argNode == null) {
				classified = false;
				break;
			}
			callEnv.put(params.get(i), argNode);
			argNodes.add(argNode);
		}
		int bodyStart = site.events.size();
		if (classified) {
			String outerBody = site.bodyOwner;
			java.util.Map<String, LispVal> outerArrays = site.arrayEnv;
			if (owner != null) {
				site.bodyOwner = owner;
			}
			site.arrayEnv = arrayEnv;
			try {
				substituted = classify(body, ctx, callEnv, site, depth + 1);
			}
			finally {
				site.bodyOwner = outerBody;
				site.arrayEnv = outerArrays;
			}
		}
		if (substituted == null) {
			leaves.subList(mark, leaves.size()).clear();
			site.events.subList(eventMark, site.events.size()).clear();
			site.celledCalls.subList(celledMark, site.celledCalls.size()).clear();
			// A shared read made by this attempt went with its leaves: the next read of
			// the name registers its own.
			site.sharedRawLeaves.keySet().retainAll(shared);
			return null;
		}
		if (celled != null) {
			CelledCall call = new CelledCall(argNodes, substituted, celled, bodyStart);
			site.celledCalls.add(call);
			return call;
		}
		return substituted;
	}

	/**
	 * The parameters of a substituted body that only ever name the array of a rank-1
	 * {@code aref}, each mapped to the caller-level variable its argument reads -- the
	 * argument a bare variable of the function the tree compiles in, or an outer body's
	 * array parameter -- or null when one's argument is anything else: the substitution
	 * then declines. The other arguments may not assign such a variable: the reads read
	 * it where the body reads, after them.
	 */
	private static java.util.@Nullable Map<String, LispVal> arrayParams(List<String> params, LispVal body,
			List<LispVal> args, java.util.Map<String, Node> env, Site site, WasmLispCompiler.Ctx ctx) {
		java.util.Map<String, LispVal> arrays = new java.util.HashMap<>();
		for (int i = 0; i < params.size(); i++) {
			String param = params.get(i);
			if (!namesOnlyArrays(body, param, ctx.inlinableDefuns, 0)) {
				continue;
			}
			LispVal arg = args.get(i);
			LispVal callerArray = !(arg instanceof LispSymbol sym) ? null
					: site.arrayEnv.get(sym.name()) instanceof LispVal outer ? outer
							: env.isEmpty() && !sym.isKeyword() ? sym : null;
			if (callerArray == null) {
				return null;
			}
			List<LispVal> others = new ArrayList<>(args);
			others.remove(i);
			if (callerArray instanceof LispSymbol variable
					&& WasmCountedLoopCompiler.assignsName(others, variable.name(), ctx)) {
				return null;
			}
			arrays.put(param, callerArray);
		}
		return arrays;
	}

	/**
	 * Whether {@code name} occurs in the closed body, and only as the array of a rank-1
	 * {@code aref} -- directly, or as the argument of an inlinable defun whose parameter
	 * is one such itself ({@code ub32ref/be} hands its vector to {@code ub16ref/be}).
	 */
	private static boolean namesOnlyArrays(LispVal body, String name,
			java.util.Map<String, WasmLispCompiler.DefunDecl> inlinable, int depth) {
		boolean[] seen = new boolean[1];
		return namesOnlyArrays(body, name, inlinable, depth, seen) && seen[0];
	}

	private static boolean namesOnlyArrays(LispVal form, String name,
			java.util.Map<String, WasmLispCompiler.DefunDecl> inlinable, int depth, boolean[] seen) {
		if (form instanceof LispSymbol sym) {
			return !name.equals(sym.name());
		}
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return true;
		}
		List<LispVal> parts = cons.toList();
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.AREF.equals(head.name()) && parts.size() == 3 && parts.get(1) instanceof LispSymbol array
					&& name.equals(array.name())) {
				seen[0] = true;
				return namesOnlyArrays(parts.get(2), name, inlinable, depth, seen);
			}
			WasmLispCompiler.DefunDecl callee = inlinable.get(head.name());
			if (callee != null && callee.paramNames().size() == parts.size() - 1 && depth < MAX_INLINE_DEPTH) {
				LispVal calleeBody = inlinableBody(callee);
				for (int i = 1; i < parts.size(); i++) {
					LispVal arg = parts.get(i);
					if (arg instanceof LispSymbol sym && name.equals(sym.name())) {
						if (calleeBody == null
								|| !namesOnlyArrays(calleeBody, callee.paramNames().get(i - 1), inlinable, depth + 1)) {
							return false;
						}
						seen[0] = true;
					}
					else if (!namesOnlyArrays(arg, name, inlinable, depth, seen)) {
						return false;
					}
				}
				return true;
			}
		}
		for (LispVal part : parts) {
			if (!namesOnlyArrays(part, name, inlinable, depth, seen)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Registers a rank-1 aref leaf and classifies its index. The leaf registers BEFORE
	 * its index, so the array evaluates first and the index's own leaves after it -- the
	 * generic {@code (aref a i)} argument order -- and the index's operations apply
	 * before the read, in the interpreter's order.
	 */
	@org.jspecify.annotations.Nullable
	private static Node arefLeaf(ArefLeaf leaf, LispVal indexExpr, WasmLispCompiler.Ctx ctx, Site site, int depth) {
		return arefLeaf(leaf, indexExpr, ctx, site, depth, java.util.Map.of());
	}

	@org.jspecify.annotations.Nullable
	private static Node arefLeaf(ArefLeaf leaf, LispVal indexExpr, WasmLispCompiler.Ctx ctx, Site site, int depth,
			java.util.Map<String, Node> env) {
		registerLeaf(leaf, site);
		Node index = classify(indexExpr, ctx, env, site, depth);
		if (index == null) {
			return null;
		}
		leaf.indexNode = index;
		// The read applies once the array and the index are evaluated.
		return applied(leaf, site);
	}

	private static Node registerLeaf(Node leaf, Site site) {
		site.leaves.add(leaf);
		site.events.add(new Event(leaf, false));
		return leaf;
	}

	/**
	 * Records an application -- an operation, an aref read -- at this point of the
	 * interpreter's order, with the caller-level form it can be made opaque as. A folded
	 * constant applies nothing.
	 */
	private static Node applied(Node node, Site site) {
		if (node instanceof OpNode || node instanceof ArefLeaf) {
			site.events.add(new Event(node, true));
			site.origins.put(node, java.util.Objects.requireNonNull(site.top));
		}
		return node;
	}

	/**
	 * Resolves one operand of an accessor-shaped inlined {@code aref} body onto the
	 * caller's expression: a literal passes through, a parameter maps to its argument
	 * when that argument is itself a bare symbol or an integer literal (pure -- safe to
	 * read in leaf position without an evaluation-order hazard). Anything else answers
	 * null and the ordinary substitution path decides.
	 */
	@org.jspecify.annotations.Nullable
	private static LispVal inlineArefOperand(LispVal operand, List<String> params, List<LispVal> args) {
		if (operand instanceof LispInteger) {
			return operand;
		}
		if (operand instanceof LispSymbol sym) {
			int i = params.indexOf(sym.name());
			if (i >= 0 && i < args.size()
					&& (args.get(i) instanceof LispSymbol || args.get(i) instanceof LispInteger)) {
				return args.get(i);
			}
		}
		return null;
	}

	/**
	 * Whether a leaf {@code node} reads can bail: an unboxed expression no declaration
	 * gives a range, a shadowed local, an element read of an array no declaration pins, a
	 * substituted name's cell.
	 */
	private static boolean readsBailingLeaf(Node node) {
		return switch (node) {
			case ExprLeaf leaf -> leaf.trusted == null;
			case RawLeaf leaf -> leaf.src.shadowed();
			case ArefLeaf leaf -> leaf.packedType < 0 && leaf.elements == null
					|| readsBailingLeaf(java.util.Objects.requireNonNull(leaf.indexNode));
			case CelledCall ignored -> true;
			case ConstLeaf ignored -> false;
			case OpNode op -> op.args().stream().anyMatch(WasmIntFusionCompiler::readsBailingLeaf);
		};
	}

	/**
	 * Counts fused operations (an n-ary node left-folds into arity - 1 binary ops), an
	 * aref index's among them.
	 */
	private static int countOps(Node node) {
		return switch (node) {
			case ExprLeaf ignored -> 0;
			case ArefLeaf leaf -> countOps(java.util.Objects.requireNonNull(leaf.indexNode));
			case RawLeaf ignored -> 0;
			case ConstLeaf ignored -> 0;
			case OpNode op -> {
				int ops = Math.max(1, op.args().size() - 1);
				for (Node arg : op.args()) {
					ops += countOps(arg);
				}
				yield ops;
			}
			// What the fast path computes; the fallback's call is smaller.
			case CelledCall call -> countOps(call.body);
		};
	}

	/**
	 * Evaluates every non-constant leaf ONCE, left to right (the same observable order as
	 * the generic path's argument evaluation), into scratch locals both paths read. An
	 * aref leaf evaluates its array, its index's leaves following it -- the generic aref
	 * argument order; a raw-local leaf snapshots its (i64, shadow) pair so a later leaf's
	 * side effect cannot change what this read observes. A site that cannot bail whose
	 * every leaf is an exact raw local's read has nothing that could assign -- the reads
	 * and the site's own operations assign no name -- so the leaf is the slot itself.
	 */
	private static void evalLeaves(Classified classified, WasmLispCompiler.Ctx ctx) {
		java.util.Map<Node, Boundary> boundaries = classified.plan().boundaries();
		markDirectReads(classified.site());
		boolean bails = canBail(classified.site(), classified.roots());
		boolean directRaw = !bails && boundaries.isEmpty() && !classified.site().leaves.isEmpty()
				&& classified.site().leaves.stream()
					.allMatch(leaf -> leaf instanceof RawLeaf raw && !raw.src.shadowed());
		List<Integer> snapshots = new ArrayList<>();
		for (Node node : classified.site().leaves) {
			Boundary boundary = boundaries.get(node);
			if (boundary != null) {
				emitSnapshotBarrier(snapshots, ctx);
				emitBoundary(boundary, ctx);
			}
			if (directRaw && node instanceof RawLeaf raw) {
				raw.snapI64 = raw.src.i64Slot();
				continue;
			}
			evalLeaf(node, ctx);
			if (bails && node instanceof RawLeaf raw && !raw.src.counted()) {
				snapshots.add(raw.snapI64);
			}
		}
		emitSnapshotBarrier(snapshots, ctx);
	}

	/**
	 * Makes the raw snapshots taken so far block parameters before a branch can leave the
	 * fast path: {@code memory.size; i32.eqz; if; (i64.const 0; local.set snap)*; end}, a
	 * branch never taken (a module's memory is never empty) that the engine cannot prove
	 * so.
	 *
	 * <p>
	 * A local's raw value is a PURE expression from its last join on, and since the
	 * no-bail stores ({@link #canBail}) an exact local's runs through every assignment
	 * that bails nowhere -- a chain over a whole unrolled compression. Cranelift places a
	 * pure value at its first use, and a use in a fallback does not dominate the fast
	 * path nor anything after the site, so each later use rebuilt the chain from its last
	 * join: quadratic in the rounds. Measured 2026-11-09 (Xeon E5-2697A v4, wasmtime 49),
	 * the 64-round SHA-256 block grew from 0.78 MB to 1.3 MB of machine code and ran 2.9x
	 * slower than the shadowed locals it replaced. A join here is one place where the
	 * value is computed for every use after it.
	 */
	private static void emitSnapshotBarrier(List<Integer> snapshots, WasmLispCompiler.Ctx ctx) {
		if (snapshots.isEmpty()) {
			return;
		}
		ctx.writer.write(Instruction.CURRENT_MEMORY, 0x00);
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		for (int snapshot : snapshots) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(0);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(snapshot);
		}
		ctx.writer.write(Instruction.END);
		snapshots.clear();
	}

	private static void evalLeaf(Node node, WasmLispCompiler.Ctx ctx) {
		if (node instanceof ExprLeaf leaf) {
			WasmExprCompiler.compileExpr(leaf.expr, ctx);
			leaf.slot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(leaf.slot);
		}
		else if (node instanceof ArefLeaf aref) {
			// a parameter held as its packed vector is read where it lives
			aref.arrSlot = WasmArrayCompiler.evalArray(aref.arrayExpr, ctx);
		}
		else if (node instanceof RawLeaf raw) {
			if (raw.src.counted()) {
				// A counted loop variable cannot be assigned anywhere in the loop, so
				// there is nothing a later leaf could change: the leaf IS the slot,
				// snapshot-free and guard-free.
				raw.snapI64 = raw.src.i64Slot();
				return;
			}
			raw.snapI64 = ctx.allocI64Temp();
			if (!raw.src.shadowed()) {
				// An exact local: the slot alone holds it, so the snapshot is one i64
				// copy (a later leaf may assign the name).
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(raw.src.i64Slot());
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(raw.snapI64);
				return;
			}
			raw.snapShadow = ctx.allocTemp();
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeI64LocalIndex(raw.src.i64Slot());
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(raw.snapI64);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(raw.src.shadowSlot());
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(raw.snapShadow);
		}
	}

	// ------------------------------------------------------------ evaluation order

	/**
	 * What every classification of one site shares while {@link #classifyOrdered} repeats
	 * it: the caller-level forms kept as ordinary leaves, and each expansion made, so a
	 * repeat meets the same conses.
	 */
	private static final class Ordering {

		final java.util.Set<LispVal> opaque = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

		final java.util.Map<LispVal, LispVal> expansions = new java.util.IdentityHashMap<>();

		/**
		 * Whether calls of names with a cell are substituted ({@link #keepsCelledOrder}).
		 */
		boolean substitutesCelled = true;

	}

	/** One step of the interpreter's order: a leaf's evaluation, or an application. */
	private record Event(Node node, boolean applies) {
	}

	/** A site classified so that its leaf evaluation keeps the interpreter's order. */
	private record Classified(Site site, List<Node> roots, OrderPlan plan) {
	}

	/**
	 * The checks a site runs between its leaves (`.kb/wasm-int-fusion.md`, "The
	 * interpreter's order"), the caller-level forms the next classification must keep
	 * opaque, and how many operations the checks' probes apply between them.
	 */
	private record OrderPlan(java.util.Map<Node, Boundary> boundaries, java.util.Set<LispVal> demote, int probed,
			int checks) {
	}

	/**
	 * The check before a leaf whose evaluation can be observed, while applications are
	 * pending in front of it. Passing it proves that the applications may wait for the
	 * fused evaluation; failing it runs the probe, which applies them through the generic
	 * helpers -- signalling where the interpreter signals -- before the leaf runs.
	 */
	private record Boundary(List<Node> probeRoots, Guard guard) {
	}

	private sealed interface Guard permits PendingGuard, LeafGuard {

	}

	/**
	 * The pending applications cannot signal: every leaf they read is an i31 or a
	 * {@code TYPE_BIGNUM}, every divisor among them non-zero and every shift count no
	 * larger than an {@code i32}; {@code never} when a literal operand makes one always
	 * signal.
	 */
	private record PendingGuard(List<Node> integers, List<Node> nonZero, List<Node> counts,
			boolean never) implements Guard {
	}

	/**
	 * The leaf cannot signal and changes nothing: it is integer arithmetic over these
	 * quiet variables ({@code ArgumentOrder.integerArithmeticVariables}), each of which
	 * holds an i31 or a {@code TYPE_BIGNUM}. The pending applications then stay pending.
	 */
	private record LeafGuard(List<String> variables) implements Guard {
	}

	/** One root as the classifier's result list: empty when the form did not classify. */
	private static List<Node> nodes(@Nullable Node root) {
		return root == null ? List.of() : List.of(root);
	}

	/**
	 * Classifies a site until its plan asks for nothing more to be kept opaque: an
	 * application that must happen where it stands and that no check can stand in for
	 * becomes an ordinary leaf of the next classification. Null when the form does not
	 * classify, when the probes would apply more operations than the tree has room for
	 * ({@code MAX_OPS}) -- each probe is emitted inline -- or when the checks would run
	 * more than {@code MAX_ORDER_CHECKS} leaf tests: the generic per-operation path keeps
	 * the order by construction.
	 */
	private static @Nullable Classified classifyOrdered(LispVal form, WasmLispCompiler.Ctx ctx,
			java.util.function.Function<Site, List<Node>> classifier) {
		Ordering ordering = new Ordering();
		while (true) {
			Site site = new Site(form, ctx, ordering);
			List<Node> roots = classifier.apply(site);
			if (roots.isEmpty()) {
				return null;
			}
			if (!keepsCelledOrder(site, ctx)) {
				// Those calls stay calls, each an ordinary leaf of the next
				// classification.
				ordering.substitutesCelled = false;
				continue;
			}
			OrderPlan plan = planOrder(site, ctx);
			if (plan.demote().isEmpty()) {
				return plan.probed() > MAX_OPS || plan.checks() > MAX_ORDER_CHECKS ? null
						: new Classified(site, roots, plan);
			}
			ordering.opaque.addAll(plan.demote());
		}
	}

	/**
	 * Walks the site's events in the interpreter's order and places a {@link Boundary}
	 * before every leaf whose evaluation can be observed while applications are pending:
	 * the fused evaluation evaluates every leaf before it applies anything, which is the
	 * interpreter's order only where nothing in between can tell.
	 */
	private static OrderPlan planOrder(Site site, WasmLispCompiler.Ctx ctx) {
		java.util.Map<Node, Boundary> boundaries = new java.util.IdentityHashMap<>();
		java.util.Set<LispVal> demote = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		List<Node> pending = new ArrayList<>();
		int probed = 0;
		int checks = 0;
		for (Event event : site.events) {
			if (event.applies()) {
				pending.add(event.node());
				continue;
			}
			if (pending.isEmpty() || !observable(event.node(), ctx)) {
				continue;
			}
			List<Node> roots = maximal(pending);
			PendingGuard guard = pendingGuard(roots);
			if (guard != null && !guard.never() && guard.integers().isEmpty() && guard.nonZero().isEmpty()
					&& guard.counts().isEmpty()) {
				// Nothing to test: no pending application can signal, whatever the leaf
				// does.
				pending.clear();
				continue;
			}
			if (guard != null) {
				boundaries.put(event.node(), new Boundary(roots, guard));
				probed += probedOps(roots);
				checks += guard.integers().size() + guard.nonZero().size() + guard.counts().size();
				pending.clear();
				continue;
			}
			List<String> variables = leafGuardVariables(event.node(), ctx);
			if (variables != null) {
				boundaries.put(event.node(), new Boundary(roots, new LeafGuard(variables)));
				probed += probedOps(roots);
				checks += variables.size();
				continue;
			}
			// No check stands in for these: an aref read sees what the leaf may store,
			// and a computed divisor or shift count is not a leaf to test. Each is
			// applied where it stands, by the ordinary emission.
			for (Node item : pending) {
				if (!guardable(item)) {
					demote.add(java.util.Objects.requireNonNull(site.origins.get(item)));
				}
			}
		}
		return new OrderPlan(boundaries, demote, probed, checks);
	}

	/**
	 * Whether evaluating the leaf can be observed: anything but a constant or a quiet
	 * read.
	 */
	private static boolean observable(Node leaf, WasmLispCompiler.Ctx ctx) {
		LispVal evaluated = evaluatedForm(leaf);
		return evaluated != null
				&& !ArgumentOrder.isQuiet(evaluated, name -> WasmArithCompiler.isQuietVariable(name, ctx));
	}

	/**
	 * Whether every leaf the site evaluates after a {@link CelledCall}'s application
	 * began is inert: the fused evaluation runs every leaf before any application, and a
	 * replacement a write left in the cell runs where the call applies, so nothing
	 * evaluated after that point may run code or read what code can change. The fallback
	 * then calls each replacement in the interpreter's order: after its arguments and
	 * every application before it, which is all the leaves between could not tell from
	 * the fused one. A leaf no check can stand in for is not inert either, so no boundary
	 * ({@link #planOrder}) ever has a celled call pending.
	 */
	private static boolean keepsCelledOrder(Site site, WasmLispCompiler.Ctx ctx) {
		int first = site.events.size();
		for (CelledCall call : site.celledCalls) {
			first = Math.min(first, call.bodyStart);
		}
		for (int i = first; i < site.events.size(); i++) {
			Event event = site.events.get(i);
			if (!event.applies() && !inert(event.node(), ctx)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether evaluating the leaf neither runs code nor reads what code can change: a
	 * constant, an unboxed local (never captured), or a self-evaluating form, a quoted
	 * one, a constant variable or a lexical variable no closure holds -- read where the
	 * leaf evaluates or where the interpreter evaluates it, the same value.
	 */
	private static boolean inert(Node leaf, WasmLispCompiler.Ctx ctx) {
		if (observable(leaf, ctx)) {
			return false;
		}
		LispVal evaluated = evaluatedForm(leaf);
		if (evaluated instanceof LispSymbol sym) {
			return sym.isKeyword() || WasmExprCompiler.plainLocalSlot(sym, ctx) >= 0
					|| ctx.closRegistry.constantNames().contains(sym.name());
		}
		return !(evaluated instanceof LispCons cons)
				|| cons.car() instanceof LispSymbol head && LispNames.QUOTE.equals(head.name());
	}

	/** What evaluating the leaf runs, or null when nothing does. */
	private static @Nullable LispVal evaluatedForm(Node leaf) {
		return switch (leaf) {
			case ExprLeaf l -> l.expr;
			case ArefLeaf l -> l.arrayExpr;
			default -> null;
		};
	}

	/**
	 * The variables whose integer values prove that evaluating the leaf can neither
	 * signal nor change anything, or null when no such check exists.
	 */
	private static @Nullable List<String> leafGuardVariables(Node leaf, WasmLispCompiler.Ctx ctx) {
		LispVal evaluated = evaluatedForm(leaf);
		return evaluated == null ? null : ArgumentOrder.integerArithmeticVariables(evaluated,
				name -> WasmArithCompiler.isQuietVariable(name, ctx));
	}

	/** The pending applications no other pending one contains. */
	private static List<Node> maximal(List<Node> pending) {
		java.util.Set<Node> inside = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (Node item : pending) {
			for (Node child : children(item)) {
				collectSubtree(child, inside);
			}
		}
		List<Node> roots = new ArrayList<>();
		for (Node item : pending) {
			if (!inside.contains(item)) {
				roots.add(item);
			}
		}
		return roots;
	}

	private static List<Node> children(Node node) {
		return switch (node) {
			case OpNode op -> op.args();
			case ArefLeaf leaf -> List.of(java.util.Objects.requireNonNull(leaf.indexNode));
			case CelledCall call -> {
				List<Node> nodes = new ArrayList<>(call.args);
				nodes.add(call.body);
				yield nodes;
			}
			default -> List.of();
		};
	}

	private static void collectSubtree(Node node, java.util.Set<Node> out) {
		if (out.add(node)) {
			for (Node child : children(node)) {
				collectSubtree(child, out);
			}
		}
	}

	/**
	 * Every node under {@code roots}, each once, in the order a walk of the trees meets
	 * it: what the emitted checks follow, so the same program always compiles to the same
	 * bytes (`.kb/emitted-output-determinism.md`).
	 */
	private static List<Node> inTreeOrder(List<Node> roots) {
		java.util.Set<Node> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		List<Node> nodes = new ArrayList<>();
		for (Node root : roots) {
			walkInTreeOrder(root, seen, nodes);
		}
		return nodes;
	}

	private static void walkInTreeOrder(Node node, java.util.Set<Node> seen, List<Node> out) {
		if (seen.add(node)) {
			out.add(node);
			for (Node child : children(node)) {
				walkInTreeOrder(child, seen, out);
			}
		}
	}

	/** How many operations a probe over these roots applies (an aref read counts one). */
	private static int probedOps(List<Node> roots) {
		int ops = 0;
		for (Node node : inTreeOrder(roots)) {
			if (node instanceof OpNode op) {
				ops += Math.max(1, op.args().size() - 1);
			}
			else if (node instanceof ArefLeaf) {
				ops++;
			}
		}
		return ops;
	}

	/**
	 * Whether an application's signals are decided by the leaves it reads: an operation
	 * whose divisor or shift count, if it has one, is a literal or a leaf. An aref read
	 * is not.
	 */
	private static boolean guardable(Node item) {
		if (!(item instanceof OpNode op)) {
			return false;
		}
		if (divides(op) || LispNames.ASH.equals(op.op())) {
			Node operand = op.args().get(1);
			return operand instanceof ConstLeaf || operand instanceof ExprLeaf || operand instanceof RawLeaf;
		}
		return true;
	}

	/**
	 * The check that the applications under {@code roots} cannot signal, or null when one
	 * of them is not {@link #guardable}.
	 */
	private static @Nullable PendingGuard pendingGuard(List<Node> roots) {
		List<Node> nodes = inTreeOrder(roots);
		List<Node> integers = new ArrayList<>();
		List<Node> nonZero = new ArrayList<>();
		List<Node> counts = new ArrayList<>();
		boolean never = false;
		for (Node node : nodes) {
			switch (node) {
				case ExprLeaf leaf -> {
					// a declared leaf is an integer: no application over it can signal
					if (leaf.trusted == null) {
						integers.add(node);
					}
				}
				case RawLeaf leaf -> {
					if (leaf.src.shadowed()) {
						integers.add(node);
					}
				}
				case ArefLeaf ignored -> {
					return null;
				}
				// A replacement decides what it signals (never pending:
				// keepsCelledOrder).
				case CelledCall ignored -> {
					return null;
				}
				case OpNode op -> {
					if (!guardable(op)) {
						return null;
					}
					boolean divides = divides(op);
					if (divides || LispNames.ASH.equals(op.op())) {
						Node operand = op.args().get(1);
						if (operand instanceof ConstLeaf c) {
							never |= divides ? c.value() == 0 : c.value() > Integer.MAX_VALUE;
						}
						else if (divides ? range(operand).lo() <= 0 && range(operand).hi() >= 0
								: !countWithin(operand, Integer.MIN_VALUE, Integer.MAX_VALUE)) {
							// a divisor whose range holds 0, a count whose range leaves
							// an i32
							(divides ? nonZero : counts).add(operand);
						}
					}
				}
				default -> {
				}
			}
		}
		return new PendingGuard(integers, nonZero, counts, never);
	}

	/**
	 * The boundary's check, and the probe it falls into when the check fails:
	 * {@code block $checked { block $fails { checks; br $checked } probe }}, the probe
	 * being each pending root's generic fallback with its value dropped.
	 */
	private static void emitBoundary(Boundary boundary, WasmLispCompiler.Ctx ctx) {
		boolean never = boundary.guard() instanceof PendingGuard pending && pending.never();
		if (!never) {
			ctx.writer.write(Instruction.BLOCK, 0x40);
			ctx.writer.write(Instruction.BLOCK, 0x40);
			emitGuard(boundary.guard(), ctx);
			ctx.writer.write(Instruction.BR, 1);
			ctx.writer.write(Instruction.END);
		}
		for (Node root : boundary.probeRoots()) {
			emitFallback(root, ctx);
			ctx.writer.write(Instruction.DROP);
		}
		if (!never) {
			ctx.writer.write(Instruction.END);
		}
	}

	/** The checks, each branching to the probe ({@code br_if 0}) when it fails. */
	private static void emitGuard(Guard guard, WasmLispCompiler.Ctx ctx) {
		switch (guard) {
			case PendingGuard pending -> {
				for (Node leaf : pending.integers()) {
					emitIsFastInteger(leaf, ctx);
					ctx.writer.write(Instruction.I32_EQZ);
					ctx.writer.write(Instruction.BR_IF, 0);
				}
				for (Node leaf : pending.nonZero()) {
					emitFastIntegerValue(leaf, ctx);
					ctx.writer.write(Instruction.I64_EQZ);
					ctx.writer.write(Instruction.BR_IF, 0);
				}
				for (Node leaf : pending.counts()) {
					emitFastIntegerValue(leaf, ctx);
					ctx.writer.write(Instruction.I64_CONST);
					ctx.writer.writeSignedLeb128(Integer.MAX_VALUE);
					ctx.writer.write(Instruction.I64_GT_S);
					ctx.writer.write(Instruction.BR_IF, 0);
				}
			}
			case LeafGuard leafGuard -> {
				for (String name : leafGuard.variables()) {
					RawLocal raw = ctx.rawLocals.get(name);
					if (raw != null && !raw.shadowed()) {
						continue;
					}
					if (raw != null) {
						// The raw slot is authoritative, or the shadow is a fast-tier
						// integer.
						emitShadowIsSentinel(raw.shadowSlot(), ctx);
						emitIsFastIntegerRef(() -> {
							ctx.writer.write(Instruction.GET_LOCAL);
							ctx.writer.writeUnsignedLeb128(raw.shadowSlot());
						}, ctx);
						ctx.writer.write(Instruction.I32_OR);
					}
					else {
						emitIsFastIntegerRef(() -> WasmExprCompiler.compileSymbolRef(new LispSymbol(name), ctx), ctx);
					}
					ctx.writer.write(Instruction.I32_EQZ);
					ctx.writer.write(Instruction.BR_IF, 0);
				}
			}
		}
	}

	/**
	 * The i32 truth of "the leaf's evaluated value is an i31 or a {@code TYPE_BIGNUM}".
	 */
	private static void emitIsFastInteger(Node node, WasmLispCompiler.Ctx ctx) {
		if (node instanceof RawLeaf raw) {
			emitShadowIsSentinel(raw.snapShadow, ctx);
			emitIsFastIntegerRef(() -> {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(raw.snapShadow);
			}, ctx);
			ctx.writer.write(Instruction.I32_OR);
			return;
		}
		int slot = ((ExprLeaf) node).slot;
		emitIsFastIntegerRef(() -> {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
		}, ctx);
	}

	/**
	 * The i32 truth of "the reference {@code push} pushes is an i31 or a
	 * {@code TYPE_BIGNUM}".
	 */
	private static void emitIsFastIntegerRef(Runnable push, WasmLispCompiler.Ctx ctx) {
		push.run();
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(Type.I31);
		push.run();
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.write(Instruction.I32_OR);
	}

	/** The i64 of a leaf {@link #emitIsFastInteger} has passed. */
	private static void emitFastIntegerValue(Node node, WasmLispCompiler.Ctx ctx) {
		if (node instanceof RawLeaf raw) {
			if (!raw.src.shadowed()) {
				writeI64LocalRead(raw.snapI64, ctx);
				return;
			}
			emitShadowIsSentinel(raw.snapShadow, ctx);
			ctx.writer.write(Instruction.IF);
			ctx.writer.write(Type.I64);
			writeI64LocalRead(raw.snapI64, ctx);
			ctx.writer.write(Instruction.ELSE);
			emitRefFastIntegerValue(raw.snapShadow, ctx);
			ctx.writer.write(Instruction.END);
			return;
		}
		emitRefFastIntegerValue(((ExprLeaf) node).slot, ctx);
	}

	// The i64 of the i31 or TYPE_BIGNUM in slot.
	private static void emitRefFastIntegerValue(int slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(Type.I31);
		ctx.writer.write(Instruction.IF);
		ctx.writer.write(Type.I64);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I64_EXTEND_S_I32);
		ctx.writer.write(Instruction.ELSE);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGNUM);
		ctx.writer.writeUnsignedLeb128(0);
		ctx.writer.write(Instruction.END);
	}

	/**
	 * What every fast path opens with, directly inside its bail block: the cell checks,
	 * then the leaves' guards and unboxes.
	 */
	private static void emitFastEntry(Site site, WasmLispCompiler.Ctx ctx) {
		emitCellChecks(site, ctx);
		emitLeafUnboxes(site.leaves, ctx);
	}

	/**
	 * Bails to the fallback ({@code br_if 0}) when a write filled the cell of a name the
	 * site substituted, once per name: the fallback then calls through the cell. Nothing
	 * the fast path runs can write one, so a check up front holds for the whole tree.
	 */
	private static void emitCellChecks(Site site, WasmLispCompiler.Ctx ctx) {
		java.util.Set<Integer> checked = new java.util.HashSet<>();
		for (CelledCall call : site.celledCalls) {
			if (checked.add(call.cell)) {
				ctx.writer.write(Instruction.GET_GLOBAL);
				ctx.writer.writeUnsignedLeb128(call.cell);
				ctx.writer.write(Instruction.REF_IS_NULL);
				ctx.writer.write(Instruction.I32_EQZ);
				ctx.writer.write(Instruction.BR_IF, 0);
			}
		}
	}

	/**
	 * Guards and unboxes every non-constant leaf ONCE, in registration (source) order and
	 * the aref reads after the rest, into an i64 scratch local -- the fast path re-reads
	 * the local at every occurrence. The guard used to be re-emitted at every occurrence
	 * of a shared leaf, which made inlined local-function bodies (whose parameters are
	 * used repeatedly) pay more in guards than they saved in dispatch. Emitted directly
	 * inside the bail block: a failed guard branches to the fallback ({@code br_if} at
	 * depth 0, or depth 1 from inside the ExprLeaf guard's own {@code if}).
	 */
	private static void emitLeafUnboxes(List<Node> leaves, WasmLispCompiler.Ctx ctx) {
		for (Node node : leaves) {
			// The _fx_val semantics inlined (an i31's value, a TYPE_BIGNUM's field,
			// anything else bails): the profile showed the call wrapper alone costing
			// more than the two type tests it performs.
			if (node instanceof ExprLeaf leaf && leaf.trusted != null) {
				// A declared leaf: no bail, a trap on what contradicts the declaration.
				emitTrustedUnboxOf(leaf.expr, leaf.slot, leaf.trusted, ctx);
				leaf.i64Slot = ctx.allocI64Temp();
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(leaf.i64Slot);
			}
			else if (node instanceof ExprLeaf leaf) {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(leaf.slot);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
				ctx.writer.writeHeapType(Type.I31);
				ctx.writer.write(Instruction.IF);
				ctx.writer.write(Type.I64);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(leaf.slot);
				WasmEmitHelper.castI31GetS(ctx);
				ctx.writer.write(Instruction.I64_EXTEND_S_I32);
				ctx.writer.write(Instruction.ELSE);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(leaf.slot);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
				ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
				ctx.writer.write(Instruction.I32_EQZ);
				ctx.writer.write(Instruction.BR_IF, 1);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(leaf.slot);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
				ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGNUM);
				ctx.writer.writeUnsignedLeb128(0);
				ctx.writer.write(Instruction.END);
				leaf.i64Slot = ctx.allocI64Temp();
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(leaf.i64Slot);
			}
			// A raw-local snapshot resolves to snapI64: the raw value when the shadow
			// is null (the common case, no guard at all), else the shadow's guarded
			// unbox (i31 / TYPE_BIGNUM; anything else -- a float or limb-tier shadow
			// -- bails at depth 2: past the inner guard if and the outer if).
			else if (node instanceof RawLeaf raw) {
				if (!raw.src.shadowed()) {
					// Nothing to resolve: emitFast reads the counted slot (or the exact
					// one's snapshot) directly.
					continue;
				}
				emitShadowIsSentinel(raw.snapShadow, ctx);
				ctx.writer.write(Instruction.IF);
				ctx.writer.write(Type.I64);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(raw.snapI64);
				ctx.writer.write(Instruction.ELSE);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(raw.snapShadow);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
				ctx.writer.writeHeapType(Type.I31);
				ctx.writer.write(Instruction.IF);
				ctx.writer.write(Type.I64);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(raw.snapShadow);
				WasmEmitHelper.castI31GetS(ctx);
				ctx.writer.write(Instruction.I64_EXTEND_S_I32);
				ctx.writer.write(Instruction.ELSE);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(raw.snapShadow);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
				ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
				ctx.writer.write(Instruction.I32_EQZ);
				ctx.writer.write(Instruction.BR_IF, 2);
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(raw.snapShadow);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
				ctx.writer.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGNUM);
				ctx.writer.writeUnsignedLeb128(0);
				ctx.writer.write(Instruction.END);
				ctx.writer.write(Instruction.END);
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(raw.snapI64);
			}
		}
		// The aref reads last: an index reads the other leaves' values.
		java.util.Set<Node> read = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (Node node : leaves) {
			if (node instanceof ArefLeaf) {
				emitArefReads(node, read, ctx);
			}
		}
	}

	/**
	 * Reads the aref leaves under {@code node} raw, in the order their values are needed:
	 * an aref in another's index is read before the read that indexes with it.
	 */
	private static void emitArefReads(Node node, java.util.Set<Node> read, WasmLispCompiler.Ctx ctx) {
		switch (node) {
			case OpNode op -> {
				for (Node arg : op.args()) {
					emitArefReads(arg, read, ctx);
				}
			}
			case CelledCall call -> emitArefReads(call.body, read, ctx);
			case ArefLeaf leaf -> {
				if (read.add(leaf)) {
					emitArefReads(java.util.Objects.requireNonNull(leaf.indexNode), read, ctx);
					emitArefRead(leaf, ctx);
				}
			}
			default -> {
			}
		}
	}

	/**
	 * The raw element read: bail unless the array is a packed integer vector -- of the
	 * one width a declaration pins it to ({@link ArefLeaf#packedType}), else of any --
	 * AND the index an i31 -- computed raw when it is an operation, itself able to bail
	 * -- then read {@code data[idx]} unsigned as an i64. A pinned array of another
	 * representation bails like an undeclared one: the fallback's generic read answers
	 * it, where the unfused declared read would trap.
	 */
	private static void emitArefRead(ArefLeaf leaf, WasmLispCompiler.Ctx ctx) {
		if (leaf.elements != null) {
			emitGeneralArefRead(leaf, ctx);
			return;
		}
		if (leaf.direct) {
			emitDirectArefRead(leaf, ctx);
			return;
		}
		int type = leaf.packedType;
		if (type >= 0) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(leaf.arrSlot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			ctx.writer.writeHeapType(type);
		}
		else {
			WasmArrayCompiler.testIntVector(ctx, leaf.arrSlot);
		}
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.BR_IF, 0);
		Node index = java.util.Objects.requireNonNull(leaf.indexNode);
		Runnable pushIndex;
		if (index instanceof ConstLeaf c) {
			if (c.value() < I31_MIN || c.value() > I31_MAX) {
				ctx.writer.write(Instruction.BR, 0);
			}
			pushIndex = () -> {
				ctx.writer.write(Instruction.I32_CONST);
				ctx.writer.writeSignedLeb128((int) c.value());
			};
		}
		else {
			int slot;
			if (index instanceof OpNode || index instanceof CelledCall) {
				emitFast(index, ctx);
				slot = ctx.allocI64Temp();
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writeI64LocalIndex(slot);
			}
			else {
				slot = rawSlotOf(index);
			}
			if (!range(index).fixnum()) {
				// An i31 is [-2^30, 2^30): offset by 2^30, it is below 2^31 unsigned. An
				// index whose range says it is one needs no test.
				writeI64LocalRead(slot, ctx);
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(-I31_MIN);
				ctx.writer.write(Instruction.I64_ADD);
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(2 * -I31_MIN);
				ctx.writer.write(Instruction.I64_GE_U);
				ctx.writer.write(Instruction.BR_IF, 0);
			}
			pushIndex = () -> {
				writeI64LocalRead(slot, ctx);
				ctx.writer.write(Instruction.I32_WRAP_I64);
			};
		}
		if (WasmArrayCompiler.reportsBounds(ctx)) {
			// An out-of-range index bails too, to the fallback's checked read, which
			// reports it rather than trapping here.
			pushIndex.run();
			if (type >= 0) {
				WasmPackedViews.push(ctx, leaf.arrSlot, type);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
			}
			else {
				WasmArrayCompiler.emitPackedIntLen(ctx, leaf.arrSlot);
			}
			ctx.writer.write(Instruction.I32_GE_U);
			ctx.writer.write(Instruction.BR_IF, 0);
		}
		if (type >= 0) {
			WasmArrayCompiler.emitIntArrGetU(ctx, leaf.arrSlot, pushIndex, type);
		}
		else {
			WasmArrayCompiler.emitPackedIntRead(ctx, leaf.arrSlot, pushIndex);
		}
		leaf.i64Slot = ctx.allocI64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(leaf.i64Slot);
	}

	/**
	 * A direct read ({@link ArefLeaf#direct}) of the packed vector a declaration pins the
	 * array to: the declaration's cast (a false one traps, as the unfused declared read
	 * does, {@code .kb/declarations-type-checks.md}), the bound in a module that reports
	 * it -- an index outside it, a negative or a wide one included, calls the generic
	 * read ({@link #emitReadReport}), which signals -- and the element. Outside such a
	 * module the engine's own check of the read traps, as everywhere there.
	 */
	private static void emitDirectArefRead(ArefLeaf leaf, WasmLispCompiler.Ctx ctx) {
		int type = leaf.packedType;
		Node index = java.util.Objects.requireNonNull(leaf.indexNode);
		Range indexRange = range(index);
		int slot;
		if (index instanceof ConstLeaf) {
			slot = -1;
		}
		else if (index instanceof OpNode || index instanceof CelledCall) {
			emitFast(index, ctx);
			slot = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(slot);
		}
		else {
			slot = rawSlotOf(index);
		}
		Runnable pushIndex64 = () -> {
			if (index instanceof ConstLeaf c) {
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(c.value());
			}
			else {
				writeI64LocalRead(slot, ctx);
			}
		};
		// A constant's global holds its vector, or nothing before the definition ran --
		// which the generic read reports; so does a nil a declaration lets stand in for
		// the array.
		boolean tested = leaf.constant || leaf.orNull;
		// A constant's own length, or a declared dimension, bounds every index the
		// range allows: a shorter array is a false declaration, and the engine's check
		// its trap.
		boolean inBounds = leaf.length >= 0 && indexRange.lo() >= 0 && indexRange.hi() < leaf.length;
		boolean bounded = !inBounds && WasmArrayCompiler.reportsBounds(ctx);
		if (tested) {
			if (leaf.constant && WasmPackedViews.holds(ctx, leaf.arrSlot, type)) {
				// held as the vector since the function's entry, or as nothing: a null
				// test where the type's would be
				WasmPackedViews.push(ctx, leaf.arrSlot, type);
				ctx.writer.write(Instruction.REF_IS_NULL);
				ctx.writer.write(Instruction.I32_EQZ);
			}
			else {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(leaf.arrSlot);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
				ctx.writer.writeHeapType(type);
			}
			if (bounded) {
				// the vector's bound only where it is the vector: one report for both
				ctx.writer.write(Instruction.IF);
				ctx.writer.write(Type.I32);
				emitPastBound(leaf, pushIndex64, ctx);
				ctx.writer.write(Instruction.ELSE);
				ctx.writer.write(Instruction.I32_CONST);
				ctx.writer.writeSignedLeb128(1);
				ctx.writer.write(Instruction.END);
			}
			else {
				ctx.writer.write(Instruction.I32_EQZ);
			}
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			emitReadReport(leaf, pushIndex64, indexRange, ctx);
			ctx.writer.write(Instruction.END);
		}
		else if (bounded) {
			emitPastBound(leaf, pushIndex64, ctx);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			emitReadReport(leaf, pushIndex64, indexRange, ctx);
			ctx.writer.write(Instruction.END);
		}
		if (!bounded && !inBounds && (indexRange.lo() < Integer.MIN_VALUE || indexRange.hi() > Integer.MAX_VALUE)) {
			// Only an index the i32 holds reads where it says: a wider one is no i31,
			// which the generic read's unboxing traps on.
			pushIndex64.run();
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(1L << 31);
			ctx.writer.write(Instruction.I64_ADD);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(1L << 32);
			ctx.writer.write(Instruction.I64_GE_U);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.writer.write(Instruction.UNREACHABLE);
			ctx.writer.write(Instruction.END);
		}
		WasmArrayCompiler.emitIntArrGetU(ctx, leaf.arrSlot, () -> {
			pushIndex64.run();
			ctx.writer.write(Instruction.I32_WRAP_I64);
		}, type);
		leaf.i64Slot = ctx.allocI64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(leaf.i64Slot);
	}

	/**
	 * Pushes whether the index is past the bound of the packed vector a direct read's
	 * array is, an i32: unsigned, so a negative index is past it too.
	 */
	private static void emitPastBound(ArefLeaf leaf, Runnable pushIndex64, WasmLispCompiler.Ctx ctx) {
		pushIndex64.run();
		WasmPackedViews.push(ctx, leaf.arrSlot, leaf.packedType);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		ctx.writer.write(Instruction.I64_EXTEND_U_I32);
		ctx.writer.write(Instruction.I64_GE_U);
	}

	/**
	 * The read of an element of a general array a declaration pins the array to, whose
	 * integers the declaration or a {@code the} gives ({@link ArefLeaf#elements}): the
	 * vector's own storage when the cell names it ({@code .kb/adjustable-arrays.md},
	 * "What an element access costs") and the index is in its bound, the element taken in
	 * the range and checked against it ({@link #emitTrustedUnbox}, which traps on what
	 * contradicts it, as a declared leaf does). Anything else -- {@code nil}, a view,
	 * another rank, an index out of the bound -- bails, or in a direct read
	 * ({@link ArefLeaf#direct}) is the generic read of the general array: the one
	 * {@code _idx_ref} call reports what it refuses ({@link #emitReadReport}'s), the
	 * element of what it passes is read, a value of another representation trapping on
	 * the cast.
	 */
	private static void emitGeneralArefRead(ArefLeaf leaf, WasmLispCompiler.Ctx ctx) {
		Node index = java.util.Objects.requireNonNull(leaf.indexNode);
		Range indexRange = range(index);
		int slot;
		if (index instanceof ConstLeaf) {
			slot = -1;
		}
		else if (index instanceof OpNode || index instanceof CelledCall) {
			emitFast(index, ctx);
			slot = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(slot);
		}
		else {
			slot = rawSlotOf(index);
		}
		Runnable pushIndex64 = () -> {
			if (index instanceof ConstLeaf c) {
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(c.value());
			}
			else {
				writeI64LocalRead(slot, ctx);
			}
		};
		// an index whose range is in [0, 2^31) is compared and read as the i32 it is
		boolean narrow = indexRange.lo() >= 0 && indexRange.hi() <= Integer.MAX_VALUE;
		Runnable pushIndex32 = () -> {
			if (index instanceof ConstLeaf c) {
				ctx.writer.write(Instruction.I32_CONST);
				ctx.writer.writeSignedLeb128((int) c.value());
			}
			else {
				writeI64LocalRead(slot, ctx);
				ctx.writer.write(Instruction.I32_WRAP_I64);
			}
		};
		am.ik.wasm.WasmWriter w = ctx.writer;
		// block $got (result eqref) { block $miss { block $cast (result eqref) { the
		// storage's element; br $got } drop } miss }: a failed cast leaves through $cast
		// with the value it refused, a cell with no storage or an index out of its bound
		// through $miss.
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(leaf.arrSlot);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01); // the operand nullable, the cast not
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(WasmLispCompiler.CELL_STORAGE_FIELD);
		w.write(Instruction.TEE_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		// unsigned, so a negative index is out of the bound too, and a wide one
		if (narrow) {
			pushIndex32.run();
		}
		else {
			pushIndex64.run();
		}
		w.write(Instruction.GET_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		if (narrow) {
			w.write(Instruction.I32_GE_U);
		}
		else {
			w.write(Instruction.I64_EXTEND_U_I32);
			w.write(Instruction.I64_GE_U);
		}
		w.write(Instruction.BR_IF, 1);
		w.write(Instruction.GET_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		pushIndex32.run();
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		if (!leaf.direct) {
			// to the bail block around $got
			w.write(Instruction.BR, 1);
		}
		else {
			int idxSlot = ctx.allocTemp();
			if (indexRange.fixnum()) {
				pushIndex32.run();
				w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			}
			else {
				pushIndex64.run();
				WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
			}
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(idxSlot);
			WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(leaf.source, leaf.owner,
					ctx);
			WasmOperandTypes.withOperator(ctx, LispNames.AREF, () -> {
				if (WasmArrayCompiler.reportsBounds(ctx)) {
					WasmArrayCompiler.emitIndexReport(ctx, leaf.arrSlot, idxSlot);
				}
				else {
					WasmArrayCompiler.emitRank1Check(ctx, leaf.arrSlot);
				}
				WasmArrayCompiler.emitGeneralRead(ctx, leaf.arrSlot, idxSlot);
			});
			WasmUncaughtLocations.leaveOperation(located, ctx);
		}
		w.write(Instruction.END);
		int element = ctx.allocTemp();
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(element);
		emitTrustedUnbox(element, java.util.Objects.requireNonNull(leaf.elements), ctx);
		leaf.i64Slot = ctx.allocI64Temp();
		w.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(leaf.i64Slot);
	}

	/**
	 * The report of a direct read its array or bound refused, under {@code AREF}: in a
	 * module that reports bounds, the one {@code _idx_ref} call checking the array's rank
	 * and the bound, which signals what the fallback's read would
	 * ({@link #emitFallback}); elsewhere that generic read itself. Then
	 * {@code unreachable}: neither returns.
	 */
	private static void emitReadReport(ArefLeaf leaf, Runnable pushIndex64, Range indexRange,
			WasmLispCompiler.Ctx ctx) {
		int idxSlot = ctx.allocTemp();
		pushIndex64.run();
		if (indexRange.fixnum()) {
			ctx.writer.write(Instruction.I32_WRAP_I64);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		else {
			WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
		}
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(idxSlot);
		WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(leaf.source, leaf.owner, ctx);
		WasmOperandTypes.withOperator(ctx, LispNames.AREF, () -> {
			if (WasmArrayCompiler.reportsBounds(ctx)) {
				WasmArrayCompiler.emitIndexReport(ctx, leaf.arrSlot, idxSlot);
			}
			else {
				WasmArrayCompiler.emitRank1Check(ctx, leaf.arrSlot);
				WasmArrayCompiler.emitAref1FromSlots(ctx, leaf.arrSlot, idxSlot, false);
				ctx.writer.write(Instruction.DROP);
			}
		});
		WasmUncaughtLocations.leaveOperation(located, ctx);
		ctx.writer.write(Instruction.UNREACHABLE);
	}

	private static final long I31_MIN = -(1L << 30);

	private static final long I31_MAX = (1L << 30) - 1;

	/** The i64 slot a leaf index's unboxed value is in. */
	private static int rawSlotOf(Node index) {
		return switch (index) {
			case ExprLeaf l -> l.i64Slot;
			case RawLeaf l -> l.snapI64;
			case ArefLeaf l -> l.i64Slot;
			default -> throw new IllegalStateException("not a slot-resolved index: " + index);
		};
	}

	private static void writeI64LocalRead(int i64Slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(i64Slot);
	}

	// ------------------------------------------------------------ ranges

	/**
	 * An inclusive range of i64 values.
	 *
	 * @param lo the least value
	 * @param hi the greatest value
	 */
	record Range(long lo, long hi) {

		static final Range FULL = new Range(Long.MIN_VALUE, Long.MAX_VALUE);

		/** The range of an unsigned field {@code bits} wide, {@code bits <= 63}. */
		static Range unsigned(int bits) {
			return new Range(0, (1L << bits) - 1);
		}

		/** Whether every value boxes as an i31. */
		boolean fixnum() {
			return this.lo >= I31_MIN && this.hi <= I31_MAX;
		}

	}

	/**
	 * The range of the i64 the fast path computes for {@code node} when it does not bail:
	 * a leaf's own (a constant, a packed element, an exact or counted local's, anything
	 * at all for an unboxed expression leaf), and an operation's by interval arithmetic
	 * in the order {@link #emitFast} emits it -- a masked or wrapped one through its
	 * mask, an add/sub/mul/shift step whose exact result could leave i64 through
	 * {@link Range#FULL} (that step is checked, {@link #stepRange}).
	 */
	private static Range range(Node node) {
		return switch (node) {
			case ConstLeaf c -> new Range(c.value(), c.value());
			case ExprLeaf leaf -> leaf.trusted != null ? leaf.trusted : Range.FULL;
			case ArefLeaf leaf ->
				leaf.elements != null ? leaf.elements : Range.unsigned(leaf.packedType == WasmLispCompiler.TYPE_I8ARR
						? 8 : leaf.packedType == WasmLispCompiler.TYPE_I16ARR ? 16 : 32);
			case RawLeaf leaf -> new Range(leaf.src.lo(), leaf.src.hi());
			case CelledCall call -> range(call.body);
			case OpNode op -> opRange(op);
		};
	}

	private static Range opRange(OpNode op) {
		List<Node> args = op.args();
		switch (op.op()) {
			case LispNames.MASK_SIGNED_FIELD -> {
				return signedField((int) ((ConstLeaf) args.get(0)).value());
			}
			case USHR -> {
				// a shift by one bit or more clears the sign
				long least = range(args.get(1)).lo();
				return least <= 0 ? Range.FULL : new Range(0, Long.MAX_VALUE >>> (least - 1));
			}
			case LispNames.LOGAND -> {
				Masked masked = masked(op);
				if (masked != null) {
					return masked.redundant() ? range(masked.operand()) : new Range(0, masked.mask());
				}
				return bitwiseRange(op.op(), args.stream().map(WasmIntFusionCompiler::range).toList());
			}
			case LispNames.LOGIOR, LispNames.LOGXOR -> {
				return bitwiseRange(op.op(), args.stream().map(WasmIntFusionCompiler::range).toList());
			}
			case LispNames.LOGNOT -> {
				Range r = range(args.get(0));
				return new Range(~r.hi(), ~r.lo());
			}
			case LispNames.MOD -> {
				if (args.get(1) instanceof ConstLeaf c && c.value() != 0 && c.value() != Long.MIN_VALUE) {
					return c.value() > 0 ? new Range(0, c.value() - 1) : new Range(c.value() + 1, 0);
				}
				return Range.FULL;
			}
			case LispNames.REM -> {
				if (args.get(1) instanceof ConstLeaf c && c.value() != 0 && c.value() != Long.MIN_VALUE) {
					long m = Math.abs(c.value()) - 1;
					Range x = range(args.get(0));
					return new Range(x.lo() >= 0 ? 0 : -m, x.hi() <= 0 ? 0 : m);
				}
				return Range.FULL;
			}
			case LispNames.TRUNCATE, LispNames.FLOOR -> {
				return quotientRange(op.op(), range(args.get(0)), args.get(1));
			}
			case LispNames.ASH -> {
				if (args.get(1) instanceof ConstLeaf c && c.value() <= 0) {
					int shift = c.value() <= -63 ? 63 : (int) -c.value();
					Range x = range(args.get(0));
					return new Range(x.lo() >> shift, x.hi() >> shift);
				}
				if (!(args.get(1) instanceof ConstLeaf) && countWithin(args.get(1), -63, 0)) {
					// a right shift by up to that many bits: between the value and it so
					// shifted
					int most = (int) -range(args.get(1)).lo();
					Range x = range(args.get(0));
					return new Range(Math.min(x.lo(), x.lo() >> most), Math.max(x.hi(), x.hi() >> most));
				}
				Range r = stepRange(op.op(), range(args.get(0)), args.get(1));
				return r == null ? Range.FULL : r;
			}
			default -> {
				Range acc = range(args.get(0));
				for (int i = 1; i < args.size(); i++) {
					Range r = stepRange(op.op(), acc, args.get(i));
					acc = r == null ? Range.FULL : r;
				}
				return acc;
			}
		}
	}

	/** The mask of a 32-bit field. */
	private static final long U32 = 0xFFFF_FFFFL;

	/**
	 * An operation that keeps the bits a literal spells: {@code (logand operand mask)} by
	 * a mask that is not negative, or {@code (mod operand 2^k)}, whose mask is
	 * {@code 2^k - 1} -- two's complement makes that the CL {@code mod} of any i64.
	 */
	private record Masked(Node operand, long mask) {

		/** Whether the mask keeps all of the {@code bits} low bits. */
		boolean keeps(int bits) {
			return (~this.mask & lowBits(bits)) == 0;
		}

		/**
		 * Whether the mask keeps the whole of every value {@link #emitFast} computes for
		 * the operand, by its range.
		 */
		boolean redundant() {
			if ((this.mask & this.mask + 1) != 0) {
				return false;
			}
			Range value = range(this.operand);
			return value.lo() >= 0 && value.hi() <= this.mask;
		}

	}

	private static @Nullable Masked masked(Node node) {
		if (!(node instanceof OpNode op) || op.args().size() != 2) {
			return null;
		}
		Node a = op.args().get(0);
		Node b = op.args().get(1);
		if (LispNames.LOGAND.equals(op.op())) {
			return b instanceof ConstLeaf m && m.value() >= 0 ? new Masked(a, m.value())
					: a instanceof ConstLeaf m && m.value() >= 0 ? new Masked(b, m.value()) : null;
		}
		return LispNames.MOD.equals(op.op()) && b instanceof ConstLeaf c && c.value() > 0
				&& Long.bitCount(c.value()) == 1 ? new Masked(a, c.value() - 1) : null;
	}

	/** The {@code n} low bits, {@code 1 <= n <= 64}. */
	private static long lowBits(int n) {
		return -1L >>> (Long.SIZE - n);
	}

	/** How many low bits a mask that is not negative reaches, one at least. */
	private static int width(long mask) {
		return Math.max(1, Long.SIZE - Long.numberOfLeadingZeros(mask));
	}

	/**
	 * The low bits of its operand that a shift by a literal {@code count} needs for the
	 * {@code kept} low bits of its value, or -1 where one i64 shift does not make them: a
	 * left shift by 64 or more, bits shifted down from past bit 63.
	 */
	private static int shiftNeeds(long count, int kept) {
		if (count > 0) {
			return count < Long.SIZE ? (int) Math.max(1, kept - count) : -1;
		}
		return count > -Long.SIZE && kept - count <= Long.SIZE ? (int) (kept - count) : -1;
	}

	/**
	 * A 32-bit field turned left by {@code left} bits, written as the two shifts it is
	 * made of: {@code (logior (logand (ash x left) #xFFFFFFFF) (ash x (- left 32)))} over
	 * an {@code x} in {@code [0, 2^32)}, in either order, {@code logxor} the same (the
	 * two have no bit in common). One {@code i32.rotl}, over an operand computed once.
	 *
	 * @param operand the {@code x} of the right shift, whose range says it is the field
	 * @param left the bits it turns left by, {@code 1 <= left <= 31}
	 * @param signed whether the value is the field read signed: the left shift under
	 * {@code (%mask-signed-field 32 ..)}
	 */
	private record Rotation(Node operand, int left, boolean signed) {
	}

	/**
	 * The rotation {@code node} is, or null. {@code kept} low bits of its value are used,
	 * 64 for all of it: up to 32 of them, the left shift needs no mask of its own.
	 */
	private static @Nullable Rotation rotation(Node node, int kept) {
		if (!(node instanceof OpNode op) || op.args().size() != 2
				|| !LispNames.LOGIOR.equals(op.op()) && !LispNames.LOGXOR.equals(op.op())) {
			return null;
		}
		Rotation rotation = rotation(op.args().get(0), op.args().get(1), kept);
		return rotation != null ? rotation : rotation(op.args().get(1), op.args().get(0), kept);
	}

	private static @Nullable Rotation rotation(Node high, Node low, int kept) {
		if (!(low instanceof OpNode down) || !LispNames.ASH.equals(down.op())
				|| !(down.args().get(1) instanceof ConstLeaf right) || right.value() >= 0
				|| right.value() <= -Integer.SIZE) {
			return null;
		}
		int left = (int) (Integer.SIZE + right.value());
		boolean signed = high instanceof OpNode field && LispNames.MASK_SIGNED_FIELD.equals(field.op())
				&& ((ConstLeaf) field.args().get(0)).value() == Integer.SIZE;
		if (kept > Integer.SIZE && !signed && !(masked(high) instanceof Masked field && field.mask() == U32)) {
			return null;
		}
		if (!(low32(high) instanceof OpNode up) || !LispNames.ASH.equals(up.op())
				|| !(up.args().get(1) instanceof ConstLeaf count) || count.value() != left) {
			return null;
		}
		Node field = down.args().get(0);
		if (low32(up.args().get(0)) != low32(field)) {
			return null;
		}
		Range value = range(field);
		return value.lo() >= 0 && value.hi() <= U32 ? new Rotation(field, left, signed) : null;
	}

	/** {@code node} without the operations around it that keep its low 32 bits. */
	private static Node low32(Node node) {
		Node inner = node;
		while (true) {
			if (masked(inner) instanceof Masked masked && masked.keeps(Integer.SIZE)) {
				inner = masked.operand();
			}
			else if (inner instanceof OpNode op && LispNames.MASK_SIGNED_FIELD.equals(op.op())
					&& ((ConstLeaf) op.args().get(0)).value() >= Integer.SIZE) {
				inner = op.args().get(1);
			}
			else {
				return inner;
			}
		}
	}

	/**
	 * Whether {@code (%mask-signed-field size x)} is {@code x} for every value
	 * {@link #emitFast} computes for it, by its range.
	 */
	private static boolean keepsSignedField(OpNode op) {
		long size = ((ConstLeaf) op.args().get(0)).value();
		return size < Long.SIZE && within(range(op.args().get(1)), signedField((int) size));
	}

	/**
	 * The exact range of one left-folded step {@code acc OP arg} of an {@code + - *} (or
	 * a left {@code ash} by a count within {@code [0, 62]}), or null when its exact
	 * result could leave i64 -- the step that {@link #emitFast} must check.
	 */
	private static @Nullable Range stepRange(String op, Range acc, Node arg) {
		return combine(op, acc, range(arg));
	}

	/**
	 * Whether the fast path {@link #emitFast} emits for {@code node} can bail on an
	 * operation -- a checked step whose exact result could leave i64 ({@link #stepRange})
	 * -- mirroring its choices exactly: a masked or wrapped subtree's arithmetic never
	 * bails, a right shift by a literal never does, {@code mod}/{@code rem} trap rather
	 * than bail. Leaves are not asked here: their guards are {@link #leavesBail}'s.
	 */
	private static boolean fastBails(Node node) {
		return switch (node) {
			case CelledCall call -> fastBails(call.body);
			case OpNode op -> opBails(op);
			// A read computes its index before it reads (emitArefRead).
			case ArefLeaf leaf -> fastBails(java.util.Objects.requireNonNull(leaf.indexNode));
			default -> false;
		};
	}

	/**
	 * Marks the reads of the site's arrays a declaration pins to a packed kind, or to the
	 * general kind with integer elements, as direct ({@link ArefLeaf#direct}) when
	 * nothing the interpreter applies before a read can signal but what its own index
	 * computes: the leaves' guards and the cells' checks run before every read and bail
	 * on their own, so what remains is an operation over integers, which signals only as
	 * a {@code mod}/{@code rem} by a divisor that may be zero or an {@code ash} by a
	 * computed count -- and one in the read's index is computed ahead of the read in the
	 * fast path too. With none other before it, the first thing to go wrong in the
	 * interpreter's order at a read is the read itself, so it may report there, and a
	 * site whose reads are all direct has no fallback to keep for them.
	 */
	private static void markDirectReads(Site site) {
		List<OpNode> signalling = new ArrayList<>();
		for (Event event : site.events) {
			if (!event.applies()) {
				continue;
			}
			if (event.node() instanceof OpNode op && signalsOnIntegers(op)) {
				signalling.add(op);
			}
			else if (event.node() instanceof ArefLeaf aref) {
				Node index = java.util.Objects.requireNonNull(aref.indexNode);
				aref.direct = (aref.packedType >= 0 || aref.elements != null)
						&& signalling.stream().allMatch(op -> computes(index, op));
			}
		}
	}

	/** Whether {@code node}'s fast path computes {@code op}: it is in its subtree. */
	private static boolean computes(Node node, Node op) {
		return node == op || switch (node) {
			case OpNode inner -> inner.args().stream().anyMatch(arg -> computes(arg, op));
			case ArefLeaf leaf -> computes(java.util.Objects.requireNonNull(leaf.indexNode), op);
			case CelledCall call -> computes(call.body, op);
			default -> false;
		};
	}

	/**
	 * Whether the operation can signal over integer operands: a {@code mod}/{@code rem}
	 * by other than a non-zero literal, an {@code ash} by other than a literal count.
	 */
	private static boolean signalsOnIntegers(OpNode op) {
		return switch (op.op()) {
			case LispNames.MOD, LispNames.REM, LispNames.TRUNCATE, LispNames.FLOOR -> mayBeZero(op.args().get(1));
			case LispNames.ASH -> !(op.args().get(1) instanceof ConstLeaf)
					&& !countWithin(op.args().get(1), Integer.MIN_VALUE, Integer.MAX_VALUE);
			default -> false;
		};
	}

	private static boolean opBails(OpNode op) {
		List<Node> args = op.args();
		Rotation rotation = rotation(op, Long.SIZE);
		if (rotation != null) {
			return rotationBails(rotation);
		}
		if (LispNames.MASK_SIGNED_FIELD.equals(op.op())) {
			return keepsSignedField(op) ? fastBails(args.get(1))
					: wrappedBails(args.get(1), (int) ((ConstLeaf) args.get(0)).value());
		}
		if (USHR.equals(op.op())) {
			return wrappedBails(args.get(0), Long.SIZE) || fastBails(args.get(1));
		}
		if (isQuotient(op)) {
			return fastBails(args.get(0)) || fastBails(args.get(1)) || quotientOverflows(op);
		}
		Masked masked = masked(op);
		if (masked != null) {
			return masked.redundant() ? fastBails(masked.operand())
					: wrappedBails(masked.operand(), width(masked.mask()));
		}
		if (LispNames.ASH.equals(op.op()) && args.get(1) instanceof ConstLeaf c && c.value() <= 0) {
			return fastBails(args.get(0));
		}
		if (LispNames.ASH.equals(op.op()) && !(args.get(1) instanceof ConstLeaf) && countWithin(args.get(1), -63, 0)) {
			return fastBails(args.get(0)) || fastBails(args.get(1));
		}
		if (fastBails(args.get(0))) {
			return true;
		}
		boolean arithmetic = switch (op.op()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.ASH -> true;
			default -> false;
		};
		Range acc = range(args.get(0));
		for (int i = 1; i < args.size(); i++) {
			if (fastBails(args.get(i))) {
				return true;
			}
			if (arithmetic) {
				Range r = stepRange(op.op(), acc, args.get(i));
				if (r == null) {
					return true;
				}
				acc = r;
			}
		}
		return false;
	}

	/** {@link #fastBails} of what {@link #emitFastWrapped} emits. */
	private static boolean wrappedBails(Node node, int kept) {
		if (node instanceof CelledCall call) {
			return wrappedBails(call.body, kept);
		}
		if (!(node instanceof OpNode op)) {
			return fastBails(node);
		}
		Rotation rotation = rotation(op, kept);
		if (rotation != null) {
			return rotationBails(rotation);
		}
		Masked masked = masked(op);
		if (masked != null) {
			return masked.keeps(kept) ? wrappedBails(masked.operand(), kept)
					: masked.redundant() ? fastBails(masked.operand())
							: wrappedBails(masked.operand(), width(masked.mask() & lowBits(kept)));
		}
		return switch (op.op()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR,
					LispNames.LOGNOT ->
				op.args().stream().anyMatch(arg -> wrappedBails(arg, kept));
			case LispNames.MASK_SIGNED_FIELD ->
				((ConstLeaf) op.args().get(0)).value() >= kept ? wrappedBails(op.args().get(1), kept) : fastBails(node);
			case LispNames.ASH -> {
				if (op.args().get(1) instanceof ConstLeaf count) {
					int needs = shiftNeeds(count.value(), kept);
					yield needs > 0 ? wrappedBails(op.args().get(0), needs) : fastBails(node);
				}
				yield countWithin(op.args().get(1), 0, 63)
						? wrappedBails(op.args().get(0), kept) || fastBails(op.args().get(1)) : fastBails(node);
			}
			// the quotient past i64 wraps
			case LispNames.TRUNCATE, LispNames.FLOOR -> fastBails(op.args().get(0)) || fastBails(op.args().get(1));
			default -> fastBails(node);
		};
	}

	/** {@link #fastBails} of what {@link #emitRotation} emits. */
	private static boolean rotationBails(Rotation rotation) {
		Node field = rotation.operand();
		return masked(field) instanceof Masked masked && masked.mask() == U32
				? wrappedBails(masked.operand(), Integer.SIZE) : fastBails(field);
	}

	/**
	 * Whether a leaf of the site can bail before its operations run: a guarded unbox (an
	 * expression leaf, a dual local's shadow), an element read (its array, index and
	 * bound), a substituted name's cell.
	 */
	private static boolean leavesBail(Site site) {
		if (!site.celledCalls.isEmpty()) {
			return true;
		}
		for (Node leaf : site.leaves) {
			if (leaf instanceof ExprLeaf expr && expr.trusted == null || leaf instanceof ArefLeaf aref && !aref.direct
					|| leaf instanceof RawLeaf raw && raw.src.shadowed()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the site's fast path over {@code roots} can bail at all. One that cannot is
	 * the whole evaluation: it is emitted with no bail block and no fallback, the
	 * fallback's code being unreachable.
	 */
	private static boolean canBail(Site site, List<Node> roots) {
		if (leavesBail(site)) {
			return true;
		}
		for (Node root : roots) {
			if (site.kept > 0 ? wrappedBails(root, site.kept) : fastBails(root)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The raw-i64 fast path over the pre-unboxed leaves. Straight-line code directly
	 * inside the bail block -- checked ops branch to it at depth 0; a taken branch
	 * discards whatever partial i64 stack the tree has built so far. A step whose exact
	 * result provably stays in i64 ({@link #stepRange}) emits as the plain i64 op.
	 */
	private static void emitFast(Node node, WasmLispCompiler.Ctx ctx) {
		switch (node) {
			case ConstLeaf c -> {
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(c.value());
			}
			case ExprLeaf leaf -> writeI64LocalRead(leaf.i64Slot, ctx);
			case ArefLeaf leaf -> writeI64LocalRead(leaf.i64Slot, ctx);
			case RawLeaf leaf -> writeI64LocalRead(leaf.snapI64, ctx);
			// The cells were checked on entry (emitCellChecks).
			case CelledCall call -> emitFast(call.body, ctx);
			case OpNode op -> {
				Rotation rotation = rotation(op, Long.SIZE);
				if (rotation != null) {
					emitRotation(rotation, ctx);
					return;
				}
				if (isQuotient(op)) {
					emitQuotient(op, false, ctx);
					return;
				}
				// (%mask-signed-field k x) keeps the low k <= 64 bits, which the WRAPPED
				// subtree computes exactly; a narrower field sign-extends from bit k-1.
				if (LispNames.MASK_SIGNED_FIELD.equals(op.op())) {
					int size = (int) ((ConstLeaf) op.args().get(0)).value();
					if (keepsSignedField(op)) {
						emitFast(op.args().get(1), ctx);
						if (!speedTradesEnabled(ctx)) {
							// Changes nothing, and is one run with every other int step:
							// `i64.add; i64.extend32_s` and the box, which a module at
							// the
							// size level holds once.
							emitSignedField(size, ctx);
						}
						return;
					}
					emitFastWrapped(op.args().get(1), size, ctx);
					emitSignedField(size, ctx);
					return;
				}
				// The 64-bit field reads the operand's low 64 bits, and the count is
				// within 0..63.
				if (USHR.equals(op.op())) {
					Node operand = op.args().get(0);
					emitFastWrapped(operand instanceof OpNode integer && LispNames.LOGAND.equals(integer.op())
							&& integer.args().get(1) instanceof ConstLeaf all && all.value() == -1
									? integer.args().get(0) : operand,
							Long.SIZE, ctx);
					emitFast(op.args().get(1), ctx);
					ctx.writer.write(Instruction.I64_SHR_U);
					return;
				}
				// (logand X mask) with a non-negative literal, or (mod X 2^k): the masked
				// result keeps only low bits, which wrap-around i64 arithmetic computes
				// EXACTLY -- the whole add/sub/mul/shift subtree under the mask can run
				// unchecked (mod32+-style code pays no _fx_* calls at all).
				Masked masked = masked(op);
				if (masked != null) {
					if (masked.redundant()) {
						emitFast(masked.operand(), ctx);
						return;
					}
					emitFastWrapped(masked.operand(), width(masked.mask()), ctx);
					emitMask(masked.mask(), ctx);
					return;
				}
				// (ash x -k) with a literal non-positive count is a plain arithmetic
				// right shift (clamped at 63: the value shifts down to its sign) --
				// it cannot overflow, so no helper call.
				if (LispNames.ASH.equals(op.op()) && op.args().get(1) instanceof ConstLeaf c && c.value() <= 0) {
					emitFast(op.args().get(0), ctx);
					if (c.value() != 0) {
						ctx.writer.write(Instruction.I64_CONST);
						ctx.writer.writeSignedLeb128(c.value() <= -63 ? 63 : -c.value());
						ctx.writer.write(Instruction.I64_SHR_S);
					}
					return;
				}
				// and by a computed count no shift past 63 bits: its negation
				if (LispNames.ASH.equals(op.op()) && !(op.args().get(1) instanceof ConstLeaf)
						&& countWithin(op.args().get(1), -63, 0)) {
					emitFast(op.args().get(0), ctx);
					ctx.writer.write(Instruction.I64_CONST);
					ctx.writer.writeSignedLeb128(0);
					emitFast(op.args().get(1), ctx);
					ctx.writer.write(Instruction.I64_SUB);
					ctx.writer.write(Instruction.I64_SHR_S);
					return;
				}
				emitFast(op.args().get(0), ctx);
				boolean arithmetic = switch (op.op()) {
					case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.ASH -> true;
					default -> false;
				};
				Range acc = range(op.args().get(0));
				for (int i = 1; i < op.args().size(); i++) {
					Range step = arithmetic ? stepRange(op.op(), acc, op.args().get(i)) : null;
					acc = step == null ? Range.FULL : step;
					if (step != null) {
						// The operands' ranges keep the exact result inside i64: the
						// plain op, nothing to check.
						emitFast(op.args().get(i), ctx);
						ctx.writer.write(switch (op.op()) {
							case LispNames.ADD -> Instruction.I64_ADD;
							case LispNames.SUB -> Instruction.I64_SUB;
							case LispNames.MUL -> Instruction.I64_MUL;
							default -> Instruction.I64_SHL;
						});
						continue;
					}
					// A literal +/- operand: the checked op inlines as a plain i64
					// add/sub plus ONE compare-and-bail instead of the _fx_add/_fx_sub
					// helper call -- exact for every i64 accumulator (see
					// emitInlineCheckedLiteral). Loop counters and aref index math
					// ((+ i 1), (- i 15)) are this shape.
					boolean addOrSub = LispNames.ADD.equals(op.op()) || LispNames.SUB.equals(op.op());
					if (addOrSub && op.args().get(i) instanceof ConstLeaf c) {
						emitInlineCheckedLiteral(LispNames.ADD.equals(op.op()), c.value(), ctx);
						continue;
					}
					if (op.args().get(i) instanceof ConstLeaf c && emitInlineLiteralOp(op.op(), c.value(), ctx)) {
						continue;
					}
					emitFast(op.args().get(i), ctx);
					emitFastOp(op.op(), ctx);
				}
				if (LispNames.LOGNOT.equals(op.op())) {
					ctx.writer.write(Instruction.I64_CONST);
					ctx.writer.writeSignedLeb128(-1);
					ctx.writer.write(Instruction.I64_XOR);
				}
			}
		}
	}

	/**
	 * Emits a subtree whose consumer only keeps the {@code kept} LOW bits of its value --
	 * it sits under a literal {@code logand} mask, a power-of-two {@code mod} or a signed
	 * field, or a packed store takes it: those bits are the value's, what is above them
	 * is anything. {@code + - *} and left-{@code ash} by a literal emit as plain
	 * wrap-around i64 ops with NO overflow check -- the low bits of a wrapped result
	 * equal the infinite-precision ones -- and the bitwise ops pass the license through,
	 * as does a right shift by a literal, which needs as many more bits as it shifts
	 * down. A mask or a field that keeps all of the {@code kept} bits is nothing to emit.
	 * Anything whose value depends on HIGH bits (a longer right shift, a general mod/rem,
	 * a leaf) emits through the ordinary checked path, whose value is exact.
	 * <p>
	 * {@link #range} speaks of what {@link #emitFast} computes: here a step it takes for
	 * checked is not, so a choice made by a range emits its operand there.
	 */
	private static void emitFastWrapped(Node node, int kept, WasmLispCompiler.Ctx ctx) {
		if (node instanceof CelledCall call) {
			emitFastWrapped(call.body, kept, ctx);
			return;
		}
		if (node instanceof ConstLeaf c) {
			// read signed at that width: the shortest literal with those bits, and an
			// operand the engine's instructions hold where the unsigned one is none
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(signExtend(c.value(), kept));
			return;
		}
		if (!(node instanceof OpNode op)) {
			emitFast(node, ctx);
			return;
		}
		Rotation rotation = rotation(op, kept);
		if (rotation != null) {
			emitRotation(rotation, ctx);
			return;
		}
		Masked masked = masked(op);
		if (masked != null) {
			if (masked.keeps(kept)) {
				emitFastWrapped(masked.operand(), kept, ctx);
			}
			else if (masked.redundant()) {
				emitFast(masked.operand(), ctx);
			}
			else {
				long mask = masked.mask() & lowBits(kept);
				emitFastWrapped(masked.operand(), width(mask), ctx);
				emitMask(mask, ctx);
			}
			return;
		}
		switch (op.op()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL -> {
				emitFastWrapped(op.args().get(0), kept, ctx);
				for (int i = 1; i < op.args().size(); i++) {
					emitFastWrapped(op.args().get(i), kept, ctx);
					ctx.writer.write(switch (op.op()) {
						case LispNames.ADD -> Instruction.I64_ADD;
						case LispNames.SUB -> Instruction.I64_SUB;
						default -> Instruction.I64_MUL;
					});
				}
			}
			case LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR -> {
				emitFastWrapped(op.args().get(0), kept, ctx);
				for (int i = 1; i < op.args().size(); i++) {
					emitFastWrapped(op.args().get(i), kept, ctx);
					ctx.writer.write(switch (op.op()) {
						case LispNames.LOGAND -> Instruction.I64_AND;
						case LispNames.LOGIOR -> Instruction.I64_OR;
						default -> Instruction.I64_XOR;
					});
				}
			}
			case LispNames.LOGNOT -> {
				emitFastWrapped(op.args().get(0), kept, ctx);
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(-1);
				ctx.writer.write(Instruction.I64_XOR);
			}
			case LispNames.MASK_SIGNED_FIELD -> {
				if (((ConstLeaf) op.args().get(0)).value() >= kept) {
					emitFastWrapped(op.args().get(1), kept, ctx);
				}
				else {
					emitFast(node, ctx);
				}
			}
			case LispNames.ASH -> {
				if (op.args().get(1) instanceof ConstLeaf count) {
					int needs = shiftNeeds(count.value(), kept);
					if (needs < 0) {
						emitFast(node, ctx);
						return;
					}
					emitFastWrapped(op.args().get(0), needs, ctx);
					if (count.value() != 0) {
						ctx.writer.write(Instruction.I64_CONST);
						ctx.writer.writeSignedLeb128(Math.abs(count.value()));
						ctx.writer.write(count.value() > 0 ? Instruction.I64_SHL : Instruction.I64_SHR_S);
					}
				}
				else if (countWithin(op.args().get(1), 0, 63)) {
					// a computed count of at most 63: the wrapped shift keeps every low
					// bit
					emitFastWrapped(op.args().get(0), kept, ctx);
					emitFast(op.args().get(1), ctx);
					ctx.writer.write(Instruction.I64_SHL);
				}
				else {
					emitFast(node, ctx);
				}
			}
			case LispNames.TRUNCATE, LispNames.FLOOR -> emitQuotient(op, true, ctx);
			default -> emitFast(node, ctx);
		}
	}

	/**
	 * Keeps the bits of {@code mask} of the i64 on the stack. A 32-bit field is the i32
	 * read unsigned: 2 bytes where the literal and its {@code i64.and} are 7, and one
	 * register move where the engine has no such immediate and loads it.
	 */
	private static void emitMask(long mask, WasmLispCompiler.Ctx ctx) {
		if (mask == U32) {
			ctx.writer.write(Instruction.I32_WRAP_I64);
			ctx.writer.write(Instruction.I64_EXTEND_U_I32);
			return;
		}
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(mask);
		ctx.writer.write(Instruction.I64_AND);
	}

	/** Reads the {@code size} low bits of the i64 on the stack as a signed number. */
	private static void emitSignedField(int size, WasmLispCompiler.Ctx ctx) {
		int extend = size == 8 ? Instruction.I64_EXTEND8_S
				: size == 16 ? Instruction.I64_EXTEND16_S : size == 32 ? Instruction.I64_EXTEND32_S : -1;
		if (extend >= 0) {
			// A byte, a short or an int: one instruction where the shifts were four.
			ctx.writer.write(extend);
		}
		else if (size < 64) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(64 - size);
			ctx.writer.write(Instruction.I64_SHL);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(64 - size);
			ctx.writer.write(Instruction.I64_SHR_S);
		}
	}

	/** Emits a rotation: 5 instructions where its shifts, mask and union are 10. */
	private static void emitRotation(Rotation rotation, WasmLispCompiler.Ctx ctx) {
		Node field = rotation.operand();
		if (masked(field) instanceof Masked masked && masked.mask() == U32) {
			// a field by its mask, which the wrap is
			emitFastWrapped(masked.operand(), Integer.SIZE, ctx);
		}
		else {
			emitFast(field, ctx);
		}
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(rotation.left());
		ctx.writer.write(Instruction.I32_ROTL);
		ctx.writer.write(rotation.signed() ? Instruction.I64_EXTEND_S_I32 : Instruction.I64_EXTEND_U_I32);
	}

	/**
	 * {@code (truncate a b)} or {@code (floor a b)} of two integers: {@code i64.div_s},
	 * which truncates, and for {@code floor} one step down where a remainder's sign
	 * differs from the divisor's. A divisor that may be zero is tested first and reports
	 * as the generic division does ({@code _div_zero}, a trap outside EH mode).
	 * {@code MIN_VALUE / -1}, the one quotient past i64 and the one {@code i64.div_s}
	 * traps on, bails where the operands' ranges hold it, or under a mask
	 * ({@code wrapped}) is the negation, which wraps to the low bits the mask keeps.
	 */
	private static void emitQuotient(OpNode op, boolean wrapped, WasmLispCompiler.Ctx ctx) {
		Node divisor = op.args().get(1);
		boolean overflows = quotientOverflows(op);
		boolean floor = LispNames.FLOOR.equals(op.op());
		emitFast(op.args().get(0), ctx);
		ConstLeaf literal = divisor instanceof ConstLeaf c && c.value() != 0 ? c : null;
		if (literal != null && !overflows && !floor) {
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(literal.value());
			ctx.writer.write(Instruction.I64_DIV_S);
			return;
		}
		int x = ctx.allocI64Temp();
		int y = literal != null ? -1 : ctx.allocI64Temp();
		Runnable pushDivisor = () -> {
			if (literal != null) {
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(literal.value());
			}
			else {
				writeI64LocalRead(y, ctx);
			}
		};
		if (literal == null) {
			emitFast(divisor, ctx);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(y);
		}
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(x);
		if (literal == null && mayBeZero(divisor)) {
			pushDivisor.run();
			ctx.writer.write(Instruction.I64_EQZ);
			ctx.writer.write(Instruction.IF, 0x40);
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_DIV_ZERO);
			ctx.writer.write(Instruction.UNREACHABLE);
			ctx.writer.write(Instruction.END);
		}
		if (overflows && !wrapped) {
			writeI64LocalRead(x, ctx);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(Long.MIN_VALUE);
			ctx.writer.write(Instruction.I64_EQ);
			pushDivisor.run();
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(-1);
			ctx.writer.write(Instruction.I64_EQ);
			ctx.writer.write(Instruction.I32_AND);
			ctx.writer.write(Instruction.BR_IF, 0);
		}
		if (overflows && wrapped) {
			pushDivisor.run();
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(-1);
			ctx.writer.write(Instruction.I64_EQ);
			ctx.writer.write(Instruction.IF);
			ctx.writer.write(Type.I64);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(0);
			writeI64LocalRead(x, ctx);
			ctx.writer.write(Instruction.I64_SUB);
			ctx.writer.write(Instruction.ELSE);
		}
		writeI64LocalRead(x, ctx);
		pushDivisor.run();
		ctx.writer.write(Instruction.I64_DIV_S);
		if (floor) {
			// q - (r != 0 & (r ^ y) < 0), r = x - q*y: |q*y| <= |x|, so r is exact
			int q = ctx.allocI64Temp();
			int r = ctx.allocI64Temp();
			ctx.writer.write(Instruction.TEE_LOCAL);
			ctx.writeI64LocalIndex(q);
			writeI64LocalRead(x, ctx);
			writeI64LocalRead(q, ctx);
			pushDivisor.run();
			ctx.writer.write(Instruction.I64_MUL);
			ctx.writer.write(Instruction.I64_SUB);
			ctx.writer.write(Instruction.TEE_LOCAL);
			ctx.writeI64LocalIndex(r);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(0);
			ctx.writer.write(Instruction.I64_NE);
			writeI64LocalRead(r, ctx);
			pushDivisor.run();
			ctx.writer.write(Instruction.I64_XOR);
			ctx.writer.write(Instruction.I64_CONST);
			ctx.writer.writeSignedLeb128(0);
			ctx.writer.write(Instruction.I64_LT_S);
			ctx.writer.write(Instruction.I32_AND);
			ctx.writer.write(Instruction.I64_EXTEND_U_I32);
			ctx.writer.write(Instruction.I64_SUB);
		}
		if (overflows && wrapped) {
			ctx.writer.write(Instruction.END);
		}
	}

	/** Whether the fast value of {@code node} may be zero. */
	private static boolean mayBeZero(Node node) {
		Range r = range(node);
		return r.lo() <= 0 && r.hi() >= 0;
	}

	/** Whether the operation divides: {@code mod}, {@code rem}, {@code truncate}. */
	private static boolean divides(OpNode op) {
		return LispNames.MOD.equals(op.op()) || LispNames.REM.equals(op.op()) || isQuotient(op);
	}

	/**
	 * Whether the operation is a quotient of two integers: {@code truncate},
	 * {@code floor}.
	 */
	private static boolean isQuotient(OpNode op) {
		return LispNames.TRUNCATE.equals(op.op()) || LispNames.FLOOR.equals(op.op());
	}

	/**
	 * Whether a {@code truncate}'s operands' ranges hold {@code MIN_VALUE / -1}, whose
	 * quotient {@code 2^63} is past i64.
	 */
	private static boolean quotientOverflows(OpNode op) {
		Range divisor = range(op.args().get(1));
		return range(op.args().get(0)).lo() == Long.MIN_VALUE && divisor.lo() <= -1 && divisor.hi() >= -1;
	}

	/**
	 * The range of the truncating or floored quotient of a dividend in {@code x} by
	 * {@code divisor} where it does not bail: by a literal its two ends divided,
	 * otherwise within the dividend's magnitude (a floored step past a truncated quotient
	 * stays within it: the dividend is a nonzero integer there) and of its sign or the
	 * other, as the divisor's range allows.
	 */
	private static Range quotientRange(String op, Range x, Node divisor) {
		Range d = range(divisor);
		if (divisor instanceof ConstLeaf c && c.value() != 0 && !(c.value() == -1 && x.lo() == Long.MIN_VALUE)) {
			boolean floor = LispNames.FLOOR.equals(op);
			long p = floor ? Math.floorDiv(x.lo(), c.value()) : x.lo() / c.value();
			long q = floor ? Math.floorDiv(x.hi(), c.value()) : x.hi() / c.value();
			return new Range(Math.min(p, q), Math.max(p, q));
		}
		Range same = new Range(Math.min(x.lo(), 0), Math.max(x.hi(), 0));
		Range flipped = new Range(Math.min(negated(x.hi()), 0), Math.max(negated(x.lo()), 0));
		if (d.lo() >= 1) {
			return same;
		}
		if (d.hi() <= -1) {
			return flipped;
		}
		return new Range(Math.min(same.lo(), flipped.lo()), Math.max(same.hi(), flipped.hi()));
	}

	/** {@code -v}, {@code MIN_VALUE}'s saturated: past i64 the quotient bails. */
	private static long negated(long v) {
		return v == Long.MIN_VALUE ? Long.MAX_VALUE : -v;
	}

	/**
	 * The checked add/sub of a LITERAL operand, inline: with the accumulator {@code a} on
	 * the i64 stack, computes {@code r = a +/- k} wrapped and bails ({@code br_if} to the
	 * fallback, like {@code emitCheckedCall}) exactly when the infinite-precision result
	 * left i64. The test is one signed compare of {@code r} against {@code a} (recomputed
	 * from {@code r} by the inverse wrap op, so only one scratch local is needed): adding
	 * a positive {@code p < 2^64} wraps iff {@code r < a}, subtracting one wraps iff
	 * {@code r > a}, and a negative literal mirrors -- exact for EVERY i64 accumulator,
	 * {@code Long.MIN_VALUE} literals included. {@code k = 0} emits nothing. This is the
	 * profile-driven replacement for the {@code _fx_add}/{@code _fx_sub} helper call on
	 * the loop-counter / index-math shape ({@code (+ i 1)}, {@code (- i 15)}), which no
	 * literal mask covers and which paid a function call per evaluation.
	 */
	private static void emitInlineCheckedLiteral(boolean add, long k, WasmLispCompiler.Ctx ctx) {
		if (k == 0) {
			return;
		}
		if (ctx.fxLitTempSlot < 0) {
			ctx.fxLitTempSlot = ctx.allocI64Temp();
		}
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(k);
		ctx.writer.write(add ? Instruction.I64_ADD : Instruction.I64_SUB);
		ctx.writer.write(Instruction.TEE_LOCAL);
		ctx.writeI64LocalIndex(ctx.fxLitTempSlot);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(ctx.fxLitTempSlot);
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(k);
		// The inverse op recovers a exactly (wrap-around), leaving [r, a] for the
		// compare.
		ctx.writer.write(add ? Instruction.I64_SUB : Instruction.I64_ADD);
		boolean bailIfLess = add == (k > 0);
		ctx.writer.write(bailIfLess ? Instruction.I64_LT_S : Instruction.I64_GT_S);
		ctx.writer.write(Instruction.BR_IF, 0);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(ctx.fxLitTempSlot);
	}

	/**
	 * A {@code mod}, {@code rem} or {@code *} by a LITERAL, inline over the accumulator
	 * on the i64 stack, or nothing for any other operator or literal. The helpers were a
	 * call each, and {@code _fx_mod}'s divisor a variable to the engine: a 64-bit
	 * division of some 40-90 cycles where a division by a constant is a multiplication
	 * (measured 2026-11-16, wasmtime 49: 30,000,000 {@code (mod i 7)} 0.63 -> 0.35 s).
	 * <ul>
	 * <li>{@code (rem a k)}, {@code k > 0}: {@code i64.rem_s}, which neither traps nor
	 * overflows for a positive divisor.</li>
	 * <li>{@code (mod a k)}, {@code k > 0}: the remainder {@code r}, plus {@code k} when
	 * it is negative -- {@code r + ((r >> 63) & k)}.</li>
	 * <li>{@code (* a k)}, {@code |k| <= 2^31}: bails unless {@code a} is within the i32
	 * range, where the product cannot leave i64; {@code _fx_mul} bails on a wider band
	 * than it must as well, and the fallback is exact.</li>
	 * </ul>
	 * @return whether the operation was emitted
	 */
	private static boolean emitInlineLiteralOp(String op, long k, WasmLispCompiler.Ctx ctx) {
		am.ik.wasm.WasmWriter w = ctx.writer;
		switch (op) {
			case LispNames.REM -> {
				if (k <= 0) {
					return false;
				}
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I64_REM_S);
				return true;
			}
			case LispNames.MOD -> {
				if (k <= 0) {
					return false;
				}
				int slot = literalTemp(ctx);
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I64_REM_S);
				w.write(Instruction.TEE_LOCAL);
				ctx.writeI64LocalIndex(slot);
				w.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(slot);
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(63);
				w.write(Instruction.I64_SHR_S);
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I64_AND);
				w.write(Instruction.I64_ADD);
				return true;
			}
			case LispNames.MUL -> {
				if (k < -(1L << 31) || k > 1L << 31) {
					return false;
				}
				int slot = literalTemp(ctx);
				w.write(Instruction.TEE_LOCAL);
				ctx.writeI64LocalIndex(slot);
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(1L << 31);
				w.write(Instruction.I64_ADD);
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(1L << 32);
				w.write(Instruction.I64_GE_U);
				w.write(Instruction.BR_IF, 0);
				w.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(slot);
				w.write(Instruction.I64_CONST);
				w.writeSignedLeb128(k);
				w.write(Instruction.I64_MUL);
				return true;
			}
			default -> {
				return false;
			}
		}
	}

	// The site's scratch slot for an inline literal operation, made on first use.
	private static int literalTemp(WasmLispCompiler.Ctx ctx) {
		if (ctx.fxLitTempSlot < 0) {
			ctx.fxLitTempSlot = ctx.allocI64Temp();
		}
		return ctx.fxLitTempSlot;
	}

	private static void emitFastOp(String op, WasmLispCompiler.Ctx ctx) {
		switch (op) {
			case LispNames.LOGAND -> ctx.writer.write(Instruction.I64_AND);
			case LispNames.LOGIOR -> ctx.writer.write(Instruction.I64_OR);
			case LispNames.LOGXOR -> ctx.writer.write(Instruction.I64_XOR);
			case LispNames.ADD -> emitCheckedCall(WasmLispCompiler.FUNC_FX_ADD, ctx);
			case LispNames.SUB -> emitCheckedCall(WasmLispCompiler.FUNC_FX_SUB, ctx);
			case LispNames.MUL -> emitCheckedCall(WasmLispCompiler.FUNC_FX_MUL, ctx);
			case LispNames.ASH -> emitCheckedCall(WasmLispCompiler.FUNC_FX_ASH, ctx);
			case LispNames.MOD -> emitCall(WasmLispCompiler.FUNC_FX_MOD, ctx);
			case LispNames.REM -> emitCall(WasmLispCompiler.FUNC_FX_REM, ctx);
			default -> throw new IllegalStateException("Not a fusable operator: " + op);
		}
	}

	private static void emitCheckedCall(int func, WasmLispCompiler.Ctx ctx) {
		emitCall(func, ctx);
		ctx.writer.write(Instruction.BR_IF, 0);
	}

	private static void emitCall(int func, WasmLispCompiler.Ctx ctx) {
		WasmOperandTypes.emitCall(ctx, func);
	}

	/**
	 * A site's fallback: each root's {@link #emitFallback}, its value left on the stack,
	 * after counting how many places read each {@link CelledCall} -- a parameter of a
	 * substituted local function used twice reads its argument twice, and the interpreter
	 * calls a function in an argument once.
	 */
	private static void emitFallbacks(List<Node> roots, WasmLispCompiler.Ctx ctx) {
		for (Node root : roots) {
			countFallbackUses(root);
		}
		for (Node root : roots) {
			emitFallback(root, ctx);
		}
	}

	private static void countFallbackUses(Node node) {
		switch (node) {
			case CelledCall call -> {
				if (call.fallbackUses++ == 0) {
					for (Node arg : call.args) {
						countFallbackUses(arg);
					}
				}
			}
			case OpNode op -> {
				for (Node arg : op.args()) {
					countFallbackUses(arg);
				}
			}
			case ArefLeaf leaf -> countFallbackUses(java.util.Objects.requireNonNull(leaf.indexNode));
			default -> {
			}
		}
	}

	/**
	 * The boxed fallback: the same tree, left-folded through the generic runtime helpers
	 * the per-operation compilers call ({@code _rat_add}-family, {@code _big_*} bitwise),
	 * reading the leaf locals -- so a bailing fast path costs a recomputation but
	 * reproduces the generic result bit for bit.
	 */
	private static void emitFallback(Node node, WasmLispCompiler.Ctx ctx) {
		switch (node) {
			// The call itself, through the named entry: the compiled definition while the
			// cell is empty, the replacement once a write filled it. Called once however
			// many places read it.
			case CelledCall call -> {
				if (call.fallbackSlot >= 0) {
					ctx.writer.write(Instruction.GET_LOCAL);
					ctx.writer.writeUnsignedLeb128(call.fallbackSlot);
					return;
				}
				ctx.writer.write(Instruction.REF_NULL);
				ctx.writer.writeHeapType(Type.EQ);
				for (Node arg : call.args) {
					emitFallback(arg, ctx);
				}
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(call.entry);
				if (call.fallbackUses > 1) {
					call.fallbackSlot = ctx.allocTemp();
					ctx.writer.write(Instruction.TEE_LOCAL);
					ctx.writer.writeUnsignedLeb128(call.fallbackSlot);
				}
			}
			case ConstLeaf c -> WasmEmitHelper.compileIntegerLiteral(c.value(), ctx);
			case ExprLeaf leaf -> {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(leaf.slot);
			}
			// The ordinary rank-1 aref dispatch from the SAME locals: string, packed
			// float, packed integer and general arrays all behave exactly as an
			// unfused (aref a i) call would (the read is pure, so recomputing it in
			// the fallback is safe).
			case ArefLeaf leaf -> {
				// The index first, generically -- an expression leaf's is its own slot.
				Node index = java.util.Objects.requireNonNull(leaf.indexNode);
				int idxSlot;
				if (index instanceof ExprLeaf l) {
					idxSlot = l.slot;
				}
				else {
					emitFallback(index, ctx);
					if (leaf.idxSlot < 0) {
						leaf.idxSlot = ctx.allocTemp();
					}
					idxSlot = leaf.idxSlot;
					ctx.writer.write(Instruction.SET_LOCAL);
					ctx.writer.writeUnsignedLeb128(idxSlot);
				}
				WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(leaf.source, leaf.owner,
						ctx);
				// Under AREF's name: the fallback runs away from the aref form, and an
				// out-of-range index reports the access. The interpreter's order: the
				// subscript must be an integer (a literal is), the array of rank 1, then
				// the bound and the read.
				WasmOperandTypes.withOperator(ctx, LispNames.AREF, () -> {
					Runnable read = () -> {
						boolean shared = speedTradesEnabled(ctx);
						if (!(index instanceof ConstLeaf) && WasmEmitHelper.checksConsFields(ctx)
								&& !(shared && WasmArrayCompiler.reportsBounds(ctx))) {
							ctx.writer.write(Instruction.GET_LOCAL);
							ctx.writer.writeUnsignedLeb128(idxSlot);
							WasmEmitHelper.emitIndexCheck(ctx);
							ctx.writer.write(Instruction.DROP);
						}
						if (shared) {
							WasmArrayCompiler.emitVectorRef(ctx, leaf.arrSlot, idxSlot);
							return;
						}
						WasmArrayCompiler.emitRank1Check(ctx, leaf.arrSlot);
						WasmArrayCompiler.emitAref1FromSlots(ctx, leaf.arrSlot, idxSlot, false);
					};
					if (leaf.packedType < 0) {
						// No declaration: what sent the tree here is most often a general
						// vector -- a loop over one reads it by a raw index -- read
						// inline.
						WasmArrayCompiler.emitSimpleVectorAccess(ctx, leaf.arrSlot, idxSlot, -1, read);
					}
					else {
						read.run();
					}
				});
				WasmUncaughtLocations.leaveOperation(located, ctx);
			}
			// The snapshot re-boxed: the shadow when non-null, else the raw value
			// through _int_new (an i31 for the fixnum range -- allocation-free).
			case RawLeaf leaf -> {
				if (!leaf.src.shadowed()) {
					// The slot is always authoritative: a counted or exact local's
					// value boxed by its range.
					emitBoxRanged(leaf.snapI64, leaf.src, ctx);
				}
				else {
					emitShadowIsSentinel(leaf.snapShadow, ctx);
					ctx.writer.write(Instruction.IF);
					ctx.writer.writeRefType(true, Type.EQ);
					ctx.writer.write(Instruction.GET_LOCAL);
					ctx.writeI64LocalIndex(leaf.snapI64);
					WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
					ctx.writer.write(Instruction.ELSE);
					ctx.writer.write(Instruction.GET_LOCAL);
					ctx.writer.writeUnsignedLeb128(leaf.snapShadow);
					ctx.writer.write(Instruction.END);
				}
			}
			case OpNode op when LispNames.MASK_SIGNED_FIELD.equals(op.op()) -> {
				// The lowering's arm (LispMacroExpander.expandMaskSignedField) through
				// the generic helpers: flip the sign bit, keep the field, take the sign
				// bit's weight back off. A non-integer fails in the logxor, as it does
				// there.
				WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(op.source(), op.owner(),
						ctx);
				emitFallback(op.args().get(1), ctx);
				emitSignedFieldFallback((int) ((ConstLeaf) op.args().get(0)).value(), ctx);
				WasmUncaughtLocations.leaveOperation(located, ctx);
			}
			case OpNode op when USHR.equals(op.op()) -> {
				// The lowering's own operations: (logand a 2^64-1), the count negated,
				// ash, the 64-bit field -- none of which can signal over the integers
				// the operand's (logand x -1) and the count's logand answer.
				WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(op.source(), op.owner(),
						ctx);
				emitFallback(op.args().get(0), ctx);
				WasmEmitHelper.compileExactIntegerLiteral(
						java.math.BigInteger.ONE.shiftLeft(64).subtract(java.math.BigInteger.ONE), ctx);
				WasmOperandTypes.withOperator(ctx, LispNames.LOGAND,
						() -> emitCall(WasmLispCompiler.FUNC_BIG_AND, ctx));
				WasmEmitHelper.compileIntegerLiteral(0, ctx);
				emitFallback(op.args().get(1), ctx);
				WasmOperandTypes.withOperator(ctx, LispNames.SUB, () -> emitCall(WasmLispCompiler.FUNC_RAT_SUB, ctx));
				WasmOperandTypes.withOperator(ctx, LispNames.ASH, () -> emitCall(WasmLispCompiler.FUNC_BIG_ASH, ctx));
				emitSignedFieldFallback(64, ctx);
				WasmUncaughtLocations.leaveOperation(located, ctx);
			}
			case OpNode op when isQuotient(op) -> {
				// The quotient as the unfused (truncate a b) or (floor a b) divides, over
				// the operands' values: exact integers through _big_fdiv, a float or a
				// ratio as the generic conversion takes it.
				WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(op.source(), op.owner(),
						ctx);
				int aSlot = ctx.allocTemp();
				int bSlot = ctx.allocTemp();
				emitFallback(op.args().get(0), ctx);
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writer.writeUnsignedLeb128(aSlot);
				emitFallback(op.args().get(1), ctx);
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writer.writeUnsignedLeb128(bSlot);
				WasmOperandTypes.withOperator(ctx, op.op(),
						() -> WasmIntConvCompiler.emitQuotientOfSlots(op.op(), ctx, aSlot, bSlot));
				WasmUncaughtLocations.leaveOperation(located, ctx);
			}
			case OpNode op -> {
				// --report-locations: the operation's own line (and inlined function)
				// while its helper runs; a no-op outside a frame.
				WasmUncaughtLocations.Operation located = WasmUncaughtLocations.enterOperation(op.source(), op.owner(),
						ctx);
				emitFallback(op.args().get(0), ctx);
				// A node's generic call reports under the NODE's operator: the tree is
				// compiled under its root's form ((evenp x) is one (= (mod x 2) 0) tree).
				for (int i = 1; i < op.args().size(); i++) {
					emitFallback(op.args().get(i), ctx);
					WasmOperandTypes.withOperator(ctx, op.op(), () -> emitCall(fallbackFunc(op.op()), ctx));
				}
				if (LispNames.LOGNOT.equals(op.op())) {
					WasmOperandTypes.withOperator(ctx, op.op(), () -> emitCall(WasmLispCompiler.FUNC_BIG_NOT, ctx));
				}
				WasmUncaughtLocations.leaveOperation(located, ctx);
			}
		}
	}

	/**
	 * The lowering's arm of {@code (%mask-signed-field size x)} over the {@code x} on the
	 * stack (LispMacroExpander.expandMaskSignedField), through the generic helpers: flip
	 * the sign bit, keep the field, take the sign bit's weight back off. A non-integer
	 * fails in the logxor, as it does there.
	 */
	private static void emitSignedFieldFallback(int size, WasmLispCompiler.Ctx ctx) {
		long negativeSignBit = -(1L << (size - 1));
		WasmEmitHelper.compileIntegerLiteral(negativeSignBit, ctx);
		WasmOperandTypes.withOperator(ctx, LispNames.LOGXOR, () -> emitCall(WasmLispCompiler.FUNC_BIG_XOR, ctx));
		WasmEmitHelper.compileExactIntegerLiteral(
				java.math.BigInteger.ONE.shiftLeft(size).subtract(java.math.BigInteger.ONE), ctx);
		WasmOperandTypes.withOperator(ctx, LispNames.LOGAND, () -> emitCall(WasmLispCompiler.FUNC_BIG_AND, ctx));
		WasmEmitHelper.compileIntegerLiteral(negativeSignBit, ctx);
		WasmOperandTypes.withOperator(ctx, LispNames.ADD, () -> emitCall(WasmLispCompiler.FUNC_RAT_ADD, ctx));
	}

	private static int fallbackFunc(String op) {
		return switch (op) {
			case LispNames.ADD -> WasmLispCompiler.FUNC_RAT_ADD;
			case LispNames.SUB -> WasmLispCompiler.FUNC_RAT_SUB;
			case LispNames.MUL -> WasmLispCompiler.FUNC_RAT_MUL;
			case LispNames.MOD -> WasmLispCompiler.FUNC_RAT_MOD;
			case LispNames.REM -> WasmLispCompiler.FUNC_RAT_REM;
			case LispNames.LOGAND -> WasmLispCompiler.FUNC_BIG_AND;
			case LispNames.LOGIOR -> WasmLispCompiler.FUNC_BIG_OR;
			case LispNames.LOGXOR -> WasmLispCompiler.FUNC_BIG_XOR;
			case LispNames.ASH -> WasmLispCompiler.FUNC_BIG_ASH;
			default -> throw new IllegalStateException("Not a fusable operator: " + op);
		};
	}

}
