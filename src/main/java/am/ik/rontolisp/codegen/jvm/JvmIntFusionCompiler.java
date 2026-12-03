package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.ArgumentOrder;
import am.ik.rontolisp.compiler.DeclaredArrayTypes;
import am.ik.rontolisp.compiler.DeclaredIntegerTypes;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * The JVM analogue of the wasm backend's integer expression-tree fusion
 * ({@code WasmIntFusionCompiler}, {@code .kb/wasm-int-fusion.md}): a nested
 * arithmetic/bitwise tree over {@code + - * mod rem logand logior logxor lognot ash}
 * (plus {@code 1+}/{@code 1-}) compiles into ONE unboxed evaluation instead of a chain of
 * generic-helper calls that box every intermediate {@code java.lang.Long}.
 *
 * <p>
 * Unlike the wasm version, a fused site is OUTLINED into its own private static method
 * ({@code _fx$N}): the call site evaluates the non-constant leaves once, left to right,
 * as the call's arguments, and the method guards each leaf ({@code instanceof Long}),
 * unboxes it once into a primitive {@code long} local, runs the tree as raw {@code long}
 * arithmetic (checked through the {@code Math.*Exact} intrinsics, whose
 * {@code ArithmeticException} is the bail signal), and boxes only the root. The fallback
 * -- the target of every guard failure and of the overflow handler -- recomputes the SAME
 * tree from the SAME arguments through the generic runtime helpers the per-op compilers
 * call ({@code _add}-family, {@code _logand}-family), so a bailing fast path reproduces
 * the generic result bit for bit, including promotion to {@code BigInteger} and the
 * division-by-zero error shape. A fallback of more than a few operations is a method of
 * its own ({@code _fxb$N}, {@link #emitMethods}), so the fused method the JIT compiles
 * and inlines is the fast path. Outlining is what keeps the double emission from pushing
 * an enclosing method toward HotSpot's 8000-bytecode {@code HugeMethodLimit}
 * ({@code .kb/hot-path-method-size.md}): the enclosing method holds one
 * {@code invokestatic} where the generic emission held the whole per-op chain, and
 * structurally identical sites (SHA-256's 64 rounds) SHARE one method.
 *
 * <p>
 * The same classification serves three more entry points: fused binary comparisons
 * ({@code _fx$N} returning a raw {@code int} truth value, consumed boxed in value
 * position and raw by {@code if}/{@code while} tests), assignments into unboxed
 * dual-representation locals ({@link RawLocal}, registered by {@link JvmLetCompiler}),
 * and calls to fusion-inlinable one-liner defuns ({@code mod32+}/{@code rol32}) and
 * {@code flet}-bound local functions, whose bodies substitute into the tree.
 *
 * <p>
 * Everything here is a speed-for-size trade {@code --optimize=size} declines (the same
 * gate as {@link JvmTypedLoopCompiler}); with fusion off every call site falls through to
 * the per-op path it always had, byte for byte.
 */
final class JvmIntFusionCompiler {

	/** Force-disables integer fusion, for A/B profiling. */
	private static final boolean DISABLED = Boolean.getBoolean("rontolisp.debug.nointfusion");

	/**
	 * Trees past these bounds fall back to the generic per-op path: the fused method
	 * emits the tree twice (fast + fallback), and a method body must stay well under
	 * HotSpot's 8000-bytecode compile refusal.
	 */
	private static final int MAX_EXPR_LEAVES = 32;

	private static final int MAX_OPS = 64;

	/** How many nested defun/local-function body substitutions a tree may perform. */
	private static final int MAX_INLINE_DEPTH = 4;

	/**
	 * How many leaf checks the boundaries of one site may run between them
	 * ({@link #planOrder}): a tree whose nested operations complete in front of one
	 * observable leaf after another would re-check them at each, so past this the site
	 * declines, and the generic per-operation path keeps the order by construction.
	 */
	private static final int MAX_ORDER_CHECKS = 2 * MAX_EXPR_LEAVES;

	private JvmIntFusionCompiler() {
	}

	/**
	 * Whether this compile emits the integer-fusion speed-for-size trades at all: on at
	 * the default and speed levels, declined by {@code --optimize=size} (the
	 * {@code Ctx.intFusion} half of the same gate {@code Ctx.typedLoops} reads), never
	 * under {@code --dynamic} (late binding must keep observing redefinition).
	 * @param ctx the compilation context
	 * @return {@code true} when fused sites may be emitted
	 */
	static boolean enabled(JvmLispCompiler.Ctx ctx) {
		return ctx.intFusion && !ctx.dynamic && ctx.fusedState != null && !DISABLED;
	}

	// ------------------------------------------------------------------ the tree model

	private sealed interface Node permits OpNode, ConstLeaf, ExprLeaf, ArefLeaf, RandomLeaf, RawLeaf, CelledCall {

	}

	/**
	 * An operation over its argument nodes. {@code site} is the source site
	 * ({@link JvmSourceSites}) of the form the operation came from -- 0 without one --
	 * which the fallback marks before the operation's helper call, so a wrong-type
	 * operand reports the operation's own line and function even inside a fused tree or
	 * an inlined defun's body, as the interpreter does.
	 */
	private record OpNode(String op, List<Node> args, int site) implements Node {
	}

	private record ConstLeaf(long value) implements Node {
	}

	/** An opaque expression: evaluated at the call site, guarded in the method. */
	private static final class ExprLeaf implements Node {

		final LispVal expr;

		/** The caller's temporary holding the value, at a site evaluated in order. */
		int callSlot = -1;

		int paramSlot = -1;

		int longSlot = -1;

		int dblSlot = -1;

		/**
		 * Whether a declaration proves the value an integer within {@code long}, so a
		 * {@code Long}: the method casts it and never bails on it
		 * ({@link #emitTrustedCheck}).
		 */
		boolean trusted;

		ExprLeaf(LispVal expr) {
			this.expr = expr;
		}

	}

	/**
	 * A rank-1 {@code (aref a i)} leaf: the array evaluates once as a call argument and
	 * the fast path reads the element RAW -- no {@code Long.valueOf} per read -- from
	 * either packed representation, the bare {@code long[]} packed integer vector
	 * ({@code _iv*}) or the general array's length-6 header over a flat {@code long[]}
	 * ({@code .kb/adjustable-arrays.md}). Any other array shape, a non-{@code Long}
	 * index, an out-of-range position or the nil sentinel bails to the fallback, which
	 * reruns the ordinary rank-1 aref dispatch from the same arguments (the read is
	 * pure), reproducing today's behavior including the error shapes.
	 *
	 * <p>
	 * The INDEX is an ordinary operand of the tree ({@link #arefLeaf}): a literal folds
	 * into the method, an unboxed local and a {@code random} draw read the raw slot the
	 * prologue filled, an arithmetic index is computed raw in the prologue, and anything
	 * else is an ordinary guarded {@code Object} argument -- so {@code (aref a (+ i 1))},
	 * {@code (aref a (random n))} and {@code (aref a i)} over an unboxed {@code i} pay no
	 * box on the way in either.
	 */
	private static final class ArefLeaf implements Node {

		final LispVal arrayExpr;

		/** The caller's temporary holding the array, at a site evaluated in order. */
		int callSlot = -1;

		/**
		 * The source site of the {@code aref} form, 0 without one ({@link OpNode});
		 * cleared when the whole tree reports its caller's site ({@link #methodFor}).
		 */
		int site;

		@Nullable Node indexNode;

		int arrParam = -1;

		int longSlot = -1;

		/**
		 * The representation a declaration pins the array to ({@link #arrayPinOfExpr}):
		 * the read takes that arm alone, and anything else bails as an unpinned read's
		 * other shapes do. Null: every packed arm.
		 */
		DeclaredArrayTypes.@Nullable Pin pin;

		/**
		 * Whether this is a store's array ({@link #tryCompileStore}): evaluated first,
		 * its index an operand of the tree, read never; {@link #storeIndexSlot} then
		 * holds the index as an {@code int}, which the store takes once the value is
		 * computed.
		 */
		boolean store;

		/**
		 * Whether a store's fallback checks the index after the value: the index may be
		 * no integer and a value leaf can be observed ({@link #classifyStore}).
		 */
		boolean checkWaits;

		int storeIndexSlot = -1;

		/**
		 * The storage its caller resolved for the array ({@link #bindArrayStorage}),
		 * which the method takes after its leaves and asks {@code _fxFresh} of once;
		 * {@link #storageParam} then holds the packed {@code long[]}, or null. Null: the
		 * access asks {@code _fxLongs} itself.
		 */
		@Nullable Storage storage;

		int storageParam = -1;

		ArefLeaf(LispVal arrayExpr, int site) {
			this.arrayExpr = arrayExpr;
			this.site = site;
		}

	}

	/**
	 * A {@code (random <integer>)} leaf: the draw is a {@code long} internally already
	 * ({@code .kb/random.md}), so the tree takes the generator's raw result instead of
	 * {@code _random}'s boxed return -- and a LITERAL limit needs no call argument at
	 * all, so the boxed limit disappears from the call site too.
	 *
	 * <p>
	 * The fast path computes the same expression {@code _random} computes for a
	 * {@code Long} limit ({@code (long) (ThreadLocalRandom.current().nextDouble() *
	 * limit)}), so the two are one formula, not two generators.
	 *
	 * <p>
	 * This is the only leaf kind that is NOT pure, and the whole draw protocol exists for
	 * that: the fallback re-emits its tree, and a node bound to a substituted parameter
	 * used twice is re-emitted twice, so a fallback that could draw would draw a
	 * different number in each occurrence -- {@code (defun dif (x) (- x x))} over
	 * {@code (dif (random lim))} would stop answering 0. So the draw happens EXACTLY
	 * ONCE, in the prologue, for every leaf, on every path: a {@code Long} limit draws
	 * raw into {@code longSlot} (flag set), anything else calls {@code _random} into
	 * {@code boxSlot} (flag clear) and raises the method's bail flag, which is tested
	 * once after all the draws. Both branches assign every slot, so nothing here can bail
	 * past another leaf's draw, and the fallback only ever READS what the prologue
	 * already decided.
	 */
	private static final class RandomLeaf implements Node {

		/** The limit expression, or {@code null} when {@link #limitConst} is it. */
		@Nullable final LispVal limitExpr;

		/** The caller's temporary holding the limit, at a site evaluated in order. */
		int callSlot = -1;

		final long limitConst;

		int limitParam = -1;

		int longSlot = -1;

		/** Only for a non-literal limit: 0 means {@link #boxSlot} holds the draw. */
		int flagSlot = -1;

		/** Only for a non-literal limit: {@code _random}'s boxed draw. */
		int boxSlot = -1;

		/**
		 * The source site of the {@code random} form, which a rejected limit's throw
		 * reports ({@link #emitRandomDraw}); 0 without one, and cleared like
		 * {@link ArefLeaf#site}.
		 */
		int site;

		RandomLeaf(@Nullable LispVal limitExpr, long limitConst, int site) {
			this.limitExpr = limitExpr;
			this.limitConst = limitConst;
			this.site = site;
		}

	}

	/**
	 * A read of an unboxed dual-representation local ({@link RawLocal}) inside a fused
	 * tree: the call site passes the (raw {@code long}, boxed shadow, flag) slot triple
	 * as three arguments -- a snapshot at the read's source position -- and the method
	 * resolves them once: the raw value when the flag is set, the shadow's guarded unbox
	 * otherwise, the fallback for a non-{@code Long} shadow.
	 */
	private static final class RawLeaf implements Node {

		final RawLocal src;

		/**
		 * The caller's temporaries holding the snapshot, at a site evaluated in order.
		 */
		int callRaw = -1;

		int callShadow = -1;

		int callFlag = -1;

		int rawParam = -1;

		int shadowParam = -1;

		int flagParam = -1;

		int longSlot = -1;

		int dblSlot = -1;

		/**
		 * Whether a declaration proves the shadow a {@code Long} (as
		 * {@link ExprLeaf#trusted}).
		 */
		boolean trusted;

		RawLeaf(RawLocal src) {
			this.src = src;
		}

	}

	/**
	 * A substituted call of a defun whose name has a cell ({@link JvmFunctionCell}: a
	 * run-time write can replace it). The fast path computes {@link #body} while the cell
	 * is empty -- the fused method checks the cells of its calls first
	 * ({@link #emitCellChecks}) -- and the fallback calls the named entry over
	 * {@link #args}, which runs the compiled definition while the cell is empty and what
	 * a write left there once it is not. {@link #bodyStart} is where the site's events
	 * stood when the body's applications began ({@link #keepsCelledOrder}).
	 */
	private static final class CelledCall implements Node {

		final JvmLispCompiler.FunctionInfo function;

		final String name;

		final int bodyStart;

		List<Node> args;

		Node body;

		/** How many places of the fallback read the call ({@link #emitFallbacks}). */
		int fallbackUses;

		/** The call's value for the fallback's later reads, or -1 before the first. */
		int fallbackSlot = -1;

		CelledCall(JvmLispCompiler.FunctionInfo function, String name, List<Node> args, Node body, int bodyStart) {
			this.function = function;
			this.name = name;
			this.args = args;
			this.body = body;
			this.bodyStart = bodyStart;
		}

		JvmFunctionCell cell() {
			return java.util.Objects.requireNonNull(this.function.cell());
		}

	}

	/**
	 * An unboxed (dual-representation) {@code let} local: {@code longSlot} (two JVM
	 * slots) holds the raw value, {@code shadowSlot} an ordinary boxed reference, and
	 * {@code flagSlot} an {@code int} that is non-zero while the raw slot is
	 * authoritative. A cleared flag means "use the shadow, whatever it holds -- INCLUDING
	 * null, which is nil" (null cannot be the raw marker: a local assigned nil must read
	 * back as nil). A flag slot rather than a sentinel object, so no static field and no
	 * {@code <clinit>} ride along -- a program whose only fused shapes get
	 * dead-code-shaken leaves no residue. Registered per eligible binding by
	 * {@link JvmLetCompiler}; every assignment funnels through {@link #compileRawStore}
	 * and every boxed read through {@link #emitRawLocalBoxedRead}.
	 *
	 * <p>
	 * The EXACT flavour ({@link #exact}) is {@code longSlot} alone: a binding a
	 * declaration gives an integer range within {@code long}, whose value is a
	 * {@code Long} at every point -- the slot is always authoritative, so it has no
	 * shadow and no flag, a fused site takes it as one {@code long} argument, and a store
	 * of anything else is the false declaration's cast error.
	 */
	record RawLocal(int longSlot, int shadowSlot, int flagSlot, @Nullable FieldRefEntry longField,
			@Nullable FieldRefEntry shadowField, @Nullable FieldRefEntry flagField) {

		/** The triple as JVM local slots -- an eligible {@code let} binding. */
		static RawLocal slots(int longSlot, int shadowSlot, int flagSlot) {
			return new RawLocal(longSlot, shadowSlot, flagSlot, null, null, null);
		}

		/** One raw {@code long} slot pair, always authoritative -- a declared binding. */
		static RawLocal exact(int longSlot) {
			return new RawLocal(longSlot, -1, -1, null, null, null);
		}

		/** Whether this is the exact flavour: the raw slot, no shadow, no flag. */
		boolean isExact() {
			return this.longField == null && this.shadowSlot < 0;
		}

		/**
		 * The triple as static CLASS FIELDS -- an eligible promoted top-level global
		 * ({@code JvmRawGlobals}). The shadow IS the ordinary {@code _g$} field every
		 * other emission already reads, so a store that leaves the raw slot stale is
		 * exactly what the unfused compiler would have written.
		 */
		static RawLocal fields(FieldRefEntry longField, FieldRefEntry shadowField, FieldRefEntry flagField) {
			return new RawLocal(-1, -1, -1, longField, shadowField, flagField);
		}

		/** Whether the triple lives in class fields rather than local slots. */
		boolean isField() {
			return this.longField != null;
		}
	}

	/**
	 * Whether a declaration in scope gives the variable an integer range within
	 * {@code long}, and so a {@code Long} value: the declaration is the binding's own --
	 * the one a read of the name resolves to now is the one it was made over -- and the
	 * name is not special.
	 */
	static boolean declaredLong(String name, JvmLispCompiler.Ctx ctx) {
		Object binding = ctx.declaredIntegers.get(name);
		return binding != null && !ctx.specialVars.contains(name) && binding.equals(bindingOf(name, ctx));
	}

	/**
	 * Whether a read of the name always answers an integer within {@code long}: an exact
	 * raw local ({@link RawLocal#isExact}) or a {@link #declaredLong} variable.
	 */
	static boolean holdsLong(String name, JvmLispCompiler.Ctx ctx) {
		RawLocal raw = ctx.rawLocals.get(name);
		return raw != null && raw.isExact() || declaredLong(name, ctx);
	}

	/**
	 * What a read of the name resolves to, in {@link JvmExprCompiler#compileSymbolRef}'s
	 * order: a raw local, a slot, a captured cell, else the global. A binder that shadows
	 * the name without telling {@link JvmLispCompiler.Ctx#declaredIntegers} (a
	 * handler-case variable) changes it, and the declaration stops answering.
	 */
	private static Object bindingOf(String name, JvmLispCompiler.Ctx ctx) {
		RawLocal raw = ctx.rawLocals.get(name);
		if (raw != null) {
			return raw;
		}
		if (ctx.rawDoubleLocals.containsKey(name)) {
			return "double";
		}
		Integer slot = ctx.locals.get(name);
		if (slot != null) {
			return "local " + slot;
		}
		Integer capture = ctx.captures.get(name);
		return capture != null ? "capture " + capture : "global";
	}

	/**
	 * The declared integers of a defun's or lambda's body head, over the bindings its
	 * parameters already have in {@code ctx}
	 * ({@link JvmLispCompiler.Ctx#declaredIntegers}).
	 */
	static Map<String, Object> functionBodyDeclaredIntegers(List<LispVal> bodyExprs, JvmLispCompiler.Ctx ctx) {
		return declaredOver(Map.of(), List.of(),
				DeclaredIntegerTypes.functionBody(bodyExprs, ctx.closRegistry).keySet(), ctx);
	}

	/**
	 * The declared integers of a body that binds {@code bound} (a {@code let}, an inline
	 * lambda), its bindings made in {@code ctx}: the outer ones less the names it binds,
	 * plus its head's, bound and free.
	 */
	static Map<String, Object> bodyDeclaredIntegers(Map<String, Object> outer, java.util.Collection<String> bound,
			List<LispVal> bodyExprs, JvmLispCompiler.Ctx ctx) {
		return declaredOver(outer, bound, DeclaredIntegerTypes.declared(bodyExprs, ctx.closRegistry).keySet(), ctx);
	}

	private static Map<String, Object> declaredOver(Map<String, Object> outer, java.util.Collection<String> bound,
			Set<String> declared, JvmLispCompiler.Ctx ctx) {
		if (declared.isEmpty() && (outer.isEmpty() || bound.stream().noneMatch(outer::containsKey))) {
			return outer;
		}
		Map<String, Object> names = new HashMap<>(outer);
		bound.forEach(names::remove);
		for (String name : declared) {
			if (!ctx.specialVars.contains(name)) {
				names.put(name, bindingOf(name, ctx));
			}
		}
		return names.isEmpty() ? Map.of() : names;
	}

	/**
	 * A variable an array declaration pins ({@link DeclaredArrayTypes.Pin}), with the
	 * binding the declaration was made over ({@link #declaredLong}'s rule).
	 *
	 * @param binding what a read of the name resolved to where the declaration was read
	 * @param pin the representation the declaration proves
	 * @param storage the slots holding its storage, resolved where it was bound
	 * ({@link #bindArrayStorage}), or null
	 */
	record DeclaredArray(Object binding, DeclaredArrayTypes.Pin pin, @Nullable Storage storage) {
	}

	/**
	 * A general array's storage as the method that binds the variable resolved it: the
	 * header its list held ({@code _fxHeader}) and that header's packed {@code long[]}
	 * ({@code _fxStorage}), null where it has none. The pair names one header, whose
	 * {@code long[]} never changes, so a fused method that finds the list still holding
	 * the header ({@code _fxFresh}) reads and writes the array's elements through it; any
	 * other pair -- the array widened, written back from Java, or another array's -- is
	 * resolved again there.
	 *
	 * @param headerSlot the local holding the header
	 * @param longsSlot the local holding its {@code long[]}
	 */
	record Storage(int headerSlot, int longsSlot) {
	}

	/**
	 * The pin of a variable whose array declaration is its binding's own, or null: a
	 * binder that shadows the name without telling
	 * {@link JvmLispCompiler.Ctx#declaredArrays} changes what the name resolves to, and
	 * the declaration stops answering.
	 */
	static DeclaredArrayTypes.@Nullable Pin declaredArray(String name, JvmLispCompiler.Ctx ctx) {
		DeclaredArray declared = ctx.declaredArrays.get(name);
		return declared != null && !ctx.specialVars.contains(name) && declared.binding().equals(bindingOf(name, ctx))
				? declared.pin() : null;
	}

	/**
	 * The declared arrays of a defun's or lambda's body head ({@link #declaredArray}).
	 */
	static Map<String, DeclaredArray> functionBodyDeclaredArrays(List<LispVal> bodyExprs, JvmLispCompiler.Ctx ctx) {
		return declaredArraysOver(Map.of(), List.of(), DeclaredArrayTypes.functionBody(bodyExprs, ctx.closRegistry),
				ctx);
	}

	/**
	 * The declared arrays of a body that binds {@code bound}, as
	 * {@link #bodyDeclaredIntegers}.
	 */
	static Map<String, DeclaredArray> bodyDeclaredArrays(Map<String, DeclaredArray> outer,
			java.util.Collection<String> bound, List<LispVal> bodyExprs, JvmLispCompiler.Ctx ctx) {
		return declaredArraysOver(outer, bound, DeclaredArrayTypes.declared(bodyExprs, ctx.closRegistry), ctx);
	}

	private static Map<String, DeclaredArray> declaredArraysOver(Map<String, DeclaredArray> outer,
			java.util.Collection<String> bound, Map<String, DeclaredArrayTypes.Pin> declared, JvmLispCompiler.Ctx ctx) {
		if (declared.isEmpty() && (outer.isEmpty() || bound.stream().noneMatch(outer::containsKey))) {
			return outer;
		}
		Map<String, DeclaredArray> names = new HashMap<>(outer);
		bound.forEach(names::remove);
		declared.forEach((name, pin) -> {
			if (!ctx.specialVars.contains(name)) {
				// A free declaration of a variable an outer scope resolved the storage
				// of: the same binding keeps it, so an assignment here resolves it again.
				Object binding = bindingOf(name, ctx);
				DeclaredArray held = bound.contains(name) ? null : outer.get(name);
				names.put(name, new DeclaredArray(binding, pin,
						held != null && held.binding().equals(binding) ? held.storage() : null));
			}
		});
		return names.isEmpty() ? Map.of() : names;
	}

	/**
	 * Resolves the storage of each general array the scope just bound and declared
	 * ({@code .kb/jvm-int-fusion.md}, "Storage resolved once"): a plain local the body
	 * reads or stores by a subscript in a loop, or at least
	 * {@link #MIN_STRAIGHT_ACCESSES} times. Its fused accesses then take the pair
	 * ({@link Storage}) instead of asking the list for its header, its rank and its
	 * {@code long[]} each time; an assignment of the variable resolves its new value's
	 * ({@link #rebindArrayStorage}). Called once
	 * {@link JvmLispCompiler.Ctx#declaredArrays} holds the scope's declarations, behind a
	 * function's entry label: a tail call that jumps back resolves its new arguments.
	 * @param bound the names the scope binds, in order
	 * @param bodyForms the scope's body
	 * @param ctx the compile context
	 */
	static void bindArrayStorage(List<String> bound, List<LispVal> bodyForms, JvmLispCompiler.Ctx ctx) {
		if (!enabled(ctx) || !ctx.usesArrays || ctx.declaredArrays.isEmpty()) {
			return;
		}
		Map<String, DeclaredArray> names = null;
		for (String name : bound) {
			DeclaredArray declared = (names != null ? names : ctx.declaredArrays).get(name);
			Integer slot = ctx.locals.get(name);
			if (declared == null || declared.storage() != null
					|| declared.pin().kind() != DeclaredArrayTypes.Kind.GENERAL || slot == null
					|| ctx.boxedVars.contains(name) || !declared.binding().equals(bindingOf(name, ctx))
					|| ctx.nextLocal + 2 > 250) {
				continue;
			}
			int[] uses = new int[2];
			for (LispVal form : bodyForms) {
				scanArrayUses(form, name, false, uses);
			}
			if (uses[1] == 0 && uses[0] < MIN_STRAIGHT_ACCESSES) {
				continue;
			}
			Storage storage = new Storage(ctx.allocTemp(), ctx.allocTemp());
			emitResolveStorage(slot, storage, ctx);
			if (names == null) {
				names = new HashMap<>(ctx.declaredArrays);
			}
			names.put(name, new DeclaredArray(declared.binding(), declared.pin(), storage));
		}
		if (names != null) {
			ctx.declaredArrays = names;
		}
	}

	/**
	 * Resolves again the storage of the variable an assignment just stored into, where
	 * its scope resolved one ({@link #bindArrayStorage}); leaves the operand stack as it
	 * found it.
	 * @param name the assigned local
	 * @param ctx the compile context
	 */
	static void rebindArrayStorage(String name, JvmLispCompiler.Ctx ctx) {
		DeclaredArray declared = ctx.declaredArrays.get(name);
		Integer slot = ctx.locals.get(name);
		if (declared != null && declared.storage() != null && slot != null && declaredArray(name, ctx) != null) {
			emitResolveStorage(slot, declared.storage(), ctx);
		}
	}

	/**
	 * The pair of the array in {@code slot} into {@code storage}'s locals: the header,
	 * then its {@code long[]}, both stored once both are known -- nothing between the two
	 * stores can throw, so no exit leaves one array's header beside another's
	 * {@code long[]}.
	 */
	private static void emitResolveStorage(int slot, Storage storage, JvmLispCompiler.Ctx ctx) {
		State state = java.util.Objects.requireNonNull(ctx.fusedState);
		state.usesStorage = true;
		ctx.body.aload(slot);
		ctx.body.invokestatic(JvmEmitHelper.selfMethod(ctx, state.className, HEADER, HEADER_DESC)).dup();
		ctx.body.invokestatic(JvmEmitHelper.selfMethod(ctx, state.className, STORAGE, STORAGE_DESC));
		ctx.body.astore(storage.longsSlot()).astore(storage.headerSlot());
	}

	/**
	 * The accesses outside a loop from which resolving an array's storage once costs less
	 * than each access asking for it: the resolution is one such question, and each fused
	 * method asks whether it still holds.
	 */
	private static final int MIN_STRAIGHT_ACCESSES = 3;

	/**
	 * Counts in {@code form}, blind to shadowing, the {@code aref} and {@code %aset}
	 * forms over {@code name} ({@code out[0]}) and those of them inside a loop
	 * ({@code out[1]}).
	 */
	private static void scanArrayUses(LispVal form, String name, boolean inLoop, int[] out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head.name())) {
				return;
			}
			switch (head.name()) {
				case LispNames.AREF, LispNames.ASET -> {
					if (cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol array
							&& name.equals(array.name())) {
						out[0]++;
						if (inLoop) {
							out[1]++;
						}
					}
				}
				case LispNames.WHILE, LispNames.TAGBODY, LispNames.DOTIMES, LispNames.DOLIST, LispNames.DO,
						LispNames.DO_STAR, LispNames.LOOP ->
					inLoop = true;
				default -> {
				}
			}
		}
		for (LispVal cur = cons; cur instanceof LispCons cell; cur = cell.cdr()) {
			scanArrayUses(cell.car(), name, inLoop, out);
		}
	}

	/**
	 * The storage resolved for the array an access names ({@link #bindArrayStorage}), or
	 * null: the array is no variable holding one, or the access asks nothing of it -- a
	 * store where another thread can run, which {@code _fxPut} makes.
	 */
	private static @Nullable Storage storageOf(LispVal arrayExpr, DeclaredArrayTypes.@Nullable Pin pin, boolean store,
			JvmLispCompiler.Ctx ctx) {
		if (pin == null || pin.kind() != DeclaredArrayTypes.Kind.GENERAL || !(arrayExpr instanceof LispSymbol sym)
				|| (store && ctx.threadScopedSpecials)) {
			return null;
		}
		DeclaredArray declared = ctx.declaredArrays.get(sym.name());
		return declared != null && declaredArray(sym.name(), ctx) != null ? declared.storage() : null;
	}

	/**
	 * The storages the leaves take, each once, in the order the leaves first name them:
	 * the fused method's parameters after its leaves', a pair each.
	 */
	private static List<Storage> storagesOf(List<Node> leaves) {
		List<Storage> storages = new ArrayList<>();
		for (Node leaf : leaves) {
			if (leaf instanceof ArefLeaf l && l.storage != null && !storages.contains(l.storage)) {
				storages.add(l.storage);
			}
		}
		return storages;
	}

	/** The descriptor of one storage's parameters: its {@code long[]}, its header. */
	private static final String STORAGE_PARAMS = "[JLjava/lang/Object;";

	/**
	 * The representation a declaration pins the array an access names to, where this
	 * compile holds that representation and a fused site reads it raw: a declared
	 * variable ({@link #declaredArray}), or a {@code (the spec form)} whose spec, with
	 * what its form proves, pins one. A packed integer vector's kind needs the packed
	 * vectors ({@code Ctx.usesIntArray}); a packed float array's is no integer's and is
	 * not answered.
	 * @param expr the access's array form
	 * @param ctx the compile context
	 * @return the pin, or null when nothing pins one the fused read can take
	 */
	static DeclaredArrayTypes.@Nullable Pin arrayPinOfExpr(LispVal expr, JvmLispCompiler.Ctx ctx) {
		DeclaredArrayTypes.Pin pin = pinOfExpr(expr, ctx);
		if (pin == null || !ctx.usesArrays) {
			return null;
		}
		return switch (pin.kind()) {
			case U8, U16, U32 -> ctx.usesIntArray ? pin : null;
			case GENERAL -> pin;
			case FLOAT -> null;
		};
	}

	private static DeclaredArrayTypes.@Nullable Pin pinOfExpr(LispVal expr, JvmLispCompiler.Ctx ctx) {
		if (expr instanceof LispSymbol sym) {
			return declaredArray(sym.name(), ctx);
		}
		if (expr instanceof LispCons cons && cons.isProperList() && cons.car() instanceof LispSymbol head
				&& LispNames.THE.equals(head.name()) && cons.toList().size() == 3) {
			DeclaredArrayTypes.Pin pin = DeclaredArrayTypes.pinOfSpec(cons.toList().get(1), ctx.closRegistry);
			DeclaredArrayTypes.Pin inner = pinOfExpr(cons.toList().get(2), ctx);
			return pin == null ? inner : pin.and(inner);
		}
		return null;
	}

	/**
	 * Resolves a bare symbol to the dual representation that reads it HERE, in the same
	 * order {@link JvmExprCompiler#compileSymbolRef} does: an unboxed {@code let} local
	 * first, then -- only when no lexical binding of the name is in scope -- an unboxed
	 * promoted global. Answers null when the name is read some other way.
	 */
	@Nullable static RawLocal resolveRaw(String name, JvmLispCompiler.Ctx ctx) {
		RawLocal local = ctx.rawLocals.get(name);
		if (local != null) {
			return local;
		}
		if (ctx.locals.containsKey(name) || ctx.captures.containsKey(name) || ctx.rawDoubleLocals.containsKey(name)) {
			return null;
		}
		return ctx.rawGlobals.get(name);
	}

	/** Pushes the raw {@code long} half of the triple. */
	private static void emitRawLoad(RawLocal raw, JvmLispCompiler.Ctx ctx) {
		if (raw.isField()) {
			ctx.body.getstatic(java.util.Objects.requireNonNull(raw.longField()));
			return;
		}
		ctx.body.lload(raw.longSlot());
	}

	/** Pushes the boxed shadow half of the triple. */
	private static void emitShadowLoad(RawLocal raw, JvmLispCompiler.Ctx ctx) {
		if (raw.isField()) {
			ctx.body.getstatic(java.util.Objects.requireNonNull(raw.shadowField()));
			return;
		}
		ctx.body.aload(dualSlot(raw, raw.shadowSlot()));
	}

	/** Pushes the {@code int} flag half of the triple. */
	private static void emitFlagLoad(RawLocal raw, JvmLispCompiler.Ctx ctx) {
		if (raw.isField()) {
			ctx.body.getstatic(java.util.Objects.requireNonNull(raw.flagField()));
			return;
		}
		ctx.body.iload(dualSlot(raw, raw.flagSlot()));
	}

	/**
	 * A slot only the dual flavour has; an exact local reaching here is an emitter bug.
	 */
	private static int dualSlot(RawLocal raw, int slot) {
		if (raw.isExact()) {
			throw new IllegalStateException("an exact raw local has no shadow and no flag: " + raw);
		}
		return slot;
	}

	/**
	 * A let-bound local function eligible for fused-call substitution: the {@code (let
	 * ((__FLETn_f (lambda ...))) ...)} shape {@code flet} lowers to, with fixed plain
	 * parameters and a single body expression that is a closed integer-operation tree
	 * over them. Registered by {@link JvmLetCompiler} for the extent of the binding's
	 * body, consumed at {@code (funcall __FLETn_f ...)} sites.
	 */
	record LocalIntLambda(List<String> params, LispVal body) {
	}

	// ------------------------------------------------------------------ shared state

	/**
	 * The per-compile registry of outlined fused-site methods, shared by every
	 * {@code Ctx} of one {@link JvmLispCompiler} run: structurally identical sites share
	 * one method (SHA-256's 64 rounds are a handful of shapes), and the pending list is
	 * what the compiler's fused-method pass then emits bodies for.
	 */
	static final class State {

		final String className;

		final List<Pending> pending = new ArrayList<>();

		private final Map<String, MethodRefEntry> byKey = new HashMap<>();

		private int nextId;

		private int nextProbeId;

		/**
		 * Set when any raw local is read boxed: the {@code _ubRead} helper is emitted
		 * (and shaken back out with its callers when they turn out unreachable).
		 */
		boolean usesUbRead;

		/** Set when a fused fast path shifts: the {@code _fxAsh} helper is emitted. */
		boolean usesFxAsh;

		/**
		 * Set when a pinned read or store takes a general array: {@code _fxLongs} is
		 * emitted.
		 */
		boolean usesLongs;

		/** Set when a pinned read takes a general array: {@code _fxElt} is emitted. */
		boolean usesElement;

		/**
		 * Set when a scope resolves an array's storage ({@link #bindArrayStorage}):
		 * {@code _fxHeader} and {@code _fxStorage} are emitted.
		 */
		boolean usesStorage;

		/** Set when a fused method takes a storage: {@code _fxFresh} is emitted. */
		boolean usesFresh;

		/**
		 * Set when a read or store of an array declared to hold the integer
		 * {@code Long.MIN_VALUE} takes a general array: {@code _fxWords} is emitted.
		 */
		boolean usesWords;

		/**
		 * Set when a fused method takes the storage of such an array:
		 * {@code _fxFreshWords} is emitted.
		 */
		boolean usesFreshWords;

		/** Set when a pinned store takes a general array: {@code _fxPut} is emitted. */
		boolean usesPut;

		State(String className) {
			this.className = className;
		}

	}

	/**
	 * One outlined fused-site method awaiting its body (the compiler's fused pass).
	 * {@code clearsChannel}: the root is a call of a name with a cell
	 * ({@link CelledCall}) whose fast path clears the multiple-value channel, as the
	 * function's settled tail would; its fallback calls the function, which does.
	 * {@code rawReturn}: the method answers the raw {@code long} a declared local stores
	 * ({@link #compileRawStore}) -- no box on the fast path, and the fallback's value
	 * unboxed through the cast a false declaration fails.
	 */
	record Pending(MethodRefEntry ref, Utf8Entry nameUtf8, Utf8Entry descUtf8, Node root, List<Node> leaves,
			int cmpMask, boolean clearsChannel, boolean rawReturn) {

		boolean isCompare() {
			return this.cmpMask >= 0;
		}

		/** Whether this is a site's probe ({@link #probeFor}), not its fused method. */
		boolean isProbe() {
			return this.cmpMask == PROBE;
		}

		/** Whether this is an array store's method ({@link #tryCompileStore}). */
		boolean isStore() {
			return this.cmpMask == STORE_EFFECT || this.cmpMask == STORE_VALUE;
		}

	}

	/**
	 * The {@link Pending#cmpMask} of a probe: its root's arguments are what it applies.
	 */
	private static final int PROBE = -2;

	/** The synthetic root a probe's applications hang under. */
	private static final String PROBE_ROOT = "%probe";

	/**
	 * {@code (%mask-signed-field 64 (ash (logand a 2^64-1) (- n)))} over {@code (a, n)},
	 * {@code n} from 0 to 63 ({@link LispMacroExpander#unsignedShift}): a Java
	 * {@code long >>>}, one {@code LUSHR}. Its {@code a} is {@code (logand x -1)}, the
	 * application that signals where the masking {@code logand} would for a non-integer
	 * {@code x}, in its place in the interpreter's order.
	 */
	private static final String USHR = "%ushr";

	/**
	 * Per-site classification state: the registered leaves, plus what makes raw-local
	 * reads shareable -- a local no leaf of this site can reassign snapshots once and is
	 * read at every occurrence.
	 */
	private static final class Site {

		final List<Node> leaves = new ArrayList<>();

		final Map<String, RawLeaf> sharedRawLeaves = new HashMap<>();

		final Set<String> assignedNames = new HashSet<>();

		/**
		 * The calls of names with a cell the site substituted, in classification order.
		 */
		final List<CelledCall> celledCalls = new ArrayList<>();

		/**
		 * What the classified tree does, in the order the interpreter does it: each
		 * leaf's evaluation, and each application -- an operation, an aref read, a
		 * {@code random} draw -- once its operands are evaluated. An inlined body's
		 * applications follow its arguments' evaluation, as a call's do.
		 */
		final List<Event> events = new ArrayList<>();

		/**
		 * Each application's form at the caller's level ({@link #top} when it was built).
		 */
		final Map<Node, LispVal> origins = new java.util.IdentityHashMap<>();

		/** What every classification of this site shares ({@link Ordering}). */
		final Ordering ordering;

		/** The innermost caller-level form being classified. */
		@Nullable LispVal top;

		/**
		 * The owner code ({@link JvmSourceSites#owner}) the forms being classified belong
		 * to: the compiling method's function, and an inlined defun's own while its body
		 * is classified.
		 */
		int owner;

		Site(LispVal expr, JvmLispCompiler.Ctx ctx, Ordering ordering) {
			collectAssignedNames(expr, this.assignedNames);
			this.owner = ctx.siteOwner;
			this.ordering = ordering;
		}

		private static void collectAssignedNames(LispVal form, Set<String> out) {
			if (!(form instanceof LispCons cons)) {
				return;
			}
			if (cons.car() instanceof LispSymbol head && cons.isProperList()
					&& (LispNames.SETQ.equals(head.name()) || LispNames.SETF.equals(head.name()))) {
				List<LispVal> parts = cons.toList();
				for (int i = 1; i + 1 < parts.size(); i += 2) {
					if (parts.get(i) instanceof LispSymbol target) {
						out.add(target.name());
					}
				}
			}
			LispVal cur = cons;
			while (cur instanceof LispCons cell) {
				collectAssignedNames(cell.car(), out);
				cur = cell.cdr();
			}
		}

	}

	// ------------------------------------------------------------------ entry points

	/**
	 * Compiles the call as a fused integer expression tree (one {@code invokestatic} of
	 * an outlined method over the once-evaluated leaves), or returns {@code false}
	 * (emitting nothing) when the form does not qualify -- the caller then runs the
	 * ordinary per-operation path.
	 */
	static boolean tryCompile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		return tryCompile(cons, ctx, className, false);
	}

	/**
	 * As {@link #tryCompile(LispCons, JvmLispCompiler.Ctx, String)}; {@code call} when
	 * the form is a call whose substituted body is the root
	 * ({@link #tryCompileDefunCall}, {@link #tryCompileLocalCall}). The body is an
	 * integer tree, one value, and the function's own settled tail would have cleared
	 * what an argument published -- a lambda's as its compiler settles it, a defun's as
	 * {@link #inlinableBody} reads it without that clear -- so the fused call clears the
	 * channel: in the fused method's fast path alone when the root is a
	 * {@link CelledCall}, whose fallback calls the function and lets its tail settle it.
	 * Such a root stays a call where the ordinary call would be a proper tail call
	 * through the name ({@link #keepsTailCall}).
	 */
	private static boolean tryCompile(LispCons cons, JvmLispCompiler.Ctx ctx, String className, boolean call) {
		if (!enabled(ctx)) {
			return false;
		}
		if (JvmLispCompiler.hasComplexOperand(cons.toList())) {
			// A complex literal or complex/conjugate form voids every integer
			// proof: the fused tree would unbox a holder as a long
			// (`.kb/jvm-complex.md`).
			return false;
		}
		Classified classified = classifyOrdered(cons, ctx, site -> classify(cons, ctx, Map.of(), site, 0));
		Node root = classified.root();
		Site site = classified.site();
		CelledCall celledRoot = root instanceof CelledCall c ? c : null;
		Node tree = celledRoot != null ? celledRoot.body : root;
		if (root == null || !(tree instanceof OpNode)
				|| celledRoot != null && keepsTailCall(celledRoot, cons, call, ctx)) {
			return false;
		}
		int ops = countOps(root);
		if (ops > MAX_OPS || site.leaves.size() > MAX_EXPR_LEAVES) {
			return false;
		}
		if (ops < 2 && !hasRawRead(site.leaves) && !hasConstOperand(tree)
				&& !(tree instanceof OpNode op && LispNames.MASK_SIGNED_FIELD.equals(op.op()))) {
			// A single operation over plain boxed leaves runs no leaner fused; the
			// generic call keeps owning that shape (and its emission stays byte-stable).
			// A masked signed field has no call to keep: it declines to the lowering,
			// inline at every site, where the fused site is one call of a shared method.
			return false;
		}
		if (computedInPlace(root, site.leaves)) {
			emitInPlace(root, site.leaves, ctx);
			JvmEmitHelper.boxLong(ctx);
		}
		else {
			boolean lineFree = reportsOnlyCallerSite(root, ctx.siteCurrent);
			MethodRefEntry ref = methodFor(root, site.leaves, -1, call && celledRoot != null, false, ctx);
			pushLeaves(classified, lineFree, ctx, className);
			ctx.body.invokestatic(ref);
		}
		if (call && celledRoot == null && ctx.mvChannel != null) {
			ctx.mvChannel.emitClear(ctx);
		}
		return true;
	}

	/**
	 * Whether the tree is computed where it stands: every leaf an exact local, whose slot
	 * holds its value raw, and no operation of the fast path that can throw. Its fused
	 * method would be the fast path alone -- no guard, no fallback, no handler -- which
	 * the site then holds itself, as javac's code for the same expression does, so a JIT
	 * reads the arithmetic with no call to inline.
	 */
	private static boolean computedInPlace(Node root, List<Node> leaves) {
		for (Node leaf : leaves) {
			if (!(leaf instanceof RawLeaf raw && raw.src.isExact())) {
				return false;
			}
		}
		return !leaves.isEmpty() && root instanceof OpNode && !fastThrows(root);
	}

	/**
	 * The fast path of a tree {@link #computedInPlace}, over the exact locals' own slots:
	 * a raw {@code long} on the stack.
	 */
	private static void emitInPlace(Node root, List<Node> leaves, JvmLispCompiler.Ctx ctx) {
		for (Node leaf : leaves) {
			RawLeaf raw = (RawLeaf) leaf;
			raw.longSlot = raw.src.longSlot();
		}
		emitFast(root, ctx, java.util.Objects.requireNonNull(ctx.fusedState));
	}

	/**
	 * Whether a root {@link CelledCall} must stay a call: where the ordinary emission
	 * would take the name's tail entry, which hands a replacement's bounce on so a chain
	 * of tail calls through replaced names keeps no frame per hop
	 * ({@link JvmFunctionCell#tailEntryBody}) -- the fallback's call would keep one. A
	 * local function's body is a lambda's, whose tail call through such a name always
	 * takes it.
	 */
	private static boolean keepsTailCall(CelledCall root, LispCons cons, boolean call, JvmLispCompiler.Ctx ctx) {
		if (root.cell().tailNamed() == null) {
			return false;
		}
		if (call && cons.car() instanceof LispSymbol head && head.name().equals(root.name)) {
			return JvmTailBounce.takesTailEntry(root.function, cons, ctx);
		}
		return true;
	}

	/**
	 * Compiles a binary numeric comparison ({@code = < > <= >=}) whose operands are
	 * integer expression trees as one outlined raw {@code long} compare, leaving the
	 * BOXED t/nil on the stack (value position). Skips the both-plain-leaves shape to
	 * keep the generic emission unchanged; returns {@code false} (emitting nothing) when
	 * it does not apply.
	 */
	static boolean tryCompileCompareValue(LispCons cons, JvmLispCompiler.Ctx ctx, String className,
			Opcode branchOpcode) {
		if (!emitCompareCall(cons, ctx, className, branchOpcode)) {
			return false;
		}
		JvmEmitHelper.emitBoolFromInt(ctx);
		return true;
	}

	/**
	 * The condition-position variant for {@code if}/{@code while} tests: when the test is
	 * a fusable binary comparison, emits the outlined compare call and leaves the RAW
	 * {@code int} truth value (0 = false) on the stack -- the caller branches with
	 * {@code IFEQ} instead of {@code IFNULL}, skipping the boxed t/nil round trip every
	 * loop head used to pay. Returns {@code false} (emitting nothing) when the test is
	 * not that shape.
	 */
	static boolean tryCompileCondition(LispVal test, JvmLispCompiler.Ctx ctx, String className) {
		if (!(test instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)
				|| cons.toList().size() != 3) {
			return false;
		}
		Opcode branchOpcode = switch (head.name()) {
			case LispNames.EQ -> Opcode.IFEQ;
			case LispNames.LT -> Opcode.IFLT;
			case LispNames.GT -> Opcode.IFGT;
			case LispNames.LE -> Opcode.IFLE;
			case LispNames.GE -> Opcode.IFGE;
			default -> null;
		};
		return branchOpcode != null && emitCompareCall(cons, ctx, className, branchOpcode);
	}

	private static boolean emitCompareCall(LispCons cons, JvmLispCompiler.Ctx ctx, String className,
			Opcode branchOpcode) {
		if (!enabled(ctx)) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		if (JvmLispCompiler.hasComplexOperand(parts)) {
			// Same void integer proof as tryCompile: = compares part-wise and
			// ordering signals, neither of which a raw long compare expresses.
			return false;
		}
		if (JvmLispCompiler.hasDoubleLiteral(parts, ctx)) {
			// The double-literal path owns this shape (IEEE compare over unboxed
			// doubles); fusing it would change nothing for the better.
			return false;
		}
		Classified classified = classifyOrdered(cons, ctx, site -> {
			Node left = classify(parts.get(1), ctx, Map.of(), site, 0);
			Node right = left == null ? null : classify(parts.get(2), ctx, Map.of(), site, 0);
			return right == null ? null : new OpNode(CMP_ROOT, List.of(java.util.Objects.requireNonNull(left), right),
					sourceSite(cons, ctx, site));
		});
		if (!(classified.root() instanceof OpNode root)) {
			return false;
		}
		Site site = classified.site();
		Node left = root.args().get(0);
		Node right = root.args().get(1);
		if (countOps(left) + countOps(right) > MAX_OPS || site.leaves.size() > MAX_EXPR_LEAVES) {
			return false;
		}
		if (left instanceof ExprLeaf && right instanceof ExprLeaf) {
			return false;
		}
		if (computedInPlace(root, site.leaves)) {
			// The compare method's fast path where it stands: the truth value as an int.
			emitInPlace(left, site.leaves, ctx);
			emitInPlace(right, site.leaves, ctx);
			ctx.body.lcmp();
			MethodCode.Label isTrue = ctx.body.newLabel();
			MethodCode.Label done = ctx.body.newLabel();
			ctx.body.branch(branchOpcode, isTrue);
			ctx.body.iconst_0().goto_(done);
			ctx.body.labelBinding(isTrue);
			ctx.body.iconst_1();
			ctx.body.labelBinding(done);
			return true;
		}
		boolean lineFree = reportsOnlyCallerSite(root, ctx.siteCurrent);
		MethodRefEntry ref = methodFor(root, site.leaves, maskFor(branchOpcode), false, false, ctx);
		pushLeaves(classified, lineFree, ctx, className);
		ctx.body.invokestatic(ref);
		return true;
	}

	/** The operator a compare method's mask came from (maskFor's inverse). */
	private static String compareOperator(int cmpMask) {
		return switch (cmpMask) {
			case JvmNumericRuntimeBuilder.CMPB_LT -> LispNames.LT;
			case JvmNumericRuntimeBuilder.CMPB_LT | JvmNumericRuntimeBuilder.CMPB_EQ -> LispNames.LE;
			case JvmNumericRuntimeBuilder.CMPB_GT -> LispNames.GT;
			case JvmNumericRuntimeBuilder.CMPB_GT | JvmNumericRuntimeBuilder.CMPB_EQ -> LispNames.GE;
			default -> LispNames.EQ;
		};
	}

	/** The synthetic root op a compare method's two operand trees hang under. */
	private static final String CMP_ROOT = "%cmp";

	private static int maskFor(Opcode branchOpcode) {
		// _cmpb's bitmask vocabulary: 1 = lt, 2 = eq, 4 = gt, 0 = unordered -- a NaN
		// operand fails every operator on the fallback exactly as it does today.
		return switch (branchOpcode) {
			case Opcode.IFEQ -> 0b010;
			case Opcode.IFLT -> 0b001;
			case Opcode.IFGT -> 0b100;
			case Opcode.IFLE -> 0b011;
			case Opcode.IFGE -> 0b110;
			default -> throw new IllegalArgumentException("unexpected comparison branch: " + branchOpcode);
		};
	}

	/**
	 * The {@code funcall} entry point: compiles {@code (funcall var args...)} of a
	 * registered local function as a fused tree (the substituted body becomes the root),
	 * or returns {@code false} (emitting nothing) for anything else.
	 */
	static boolean tryCompileLocalCall(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		return enabled(ctx) && cons.cdr() instanceof LispCons fnCell && fnCell.car() instanceof LispSymbol fvar
				&& ctx.localIntLambdas.containsKey(fvar.name()) && tryCompile(cons, ctx, className, true);
	}

	/**
	 * The direct-call entry point: a ROOT-position call to a fusion-inlinable defun
	 * ({@code (mod32+ a b)} as a setf value or argument) fuses like a call inside a tree
	 * would, so the site pays one outlined call instead of a boxed call whose body
	 * re-guards its own arguments. Anything else declines with nothing emitted.
	 */
	static boolean tryCompileDefunCall(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		return cons.car() instanceof LispSymbol name && ctx.inlinableDefuns.containsKey(name.name())
				&& tryCompile(cons, ctx, className, true);
	}

	/** The synthetic root of a store method: the store's array leaf and the value. */
	private static final String STORE_ROOT = "%store";

	/** The {@link Pending#cmpMask} of a store method in statement position: no value. */
	private static final int STORE_EFFECT = -3;

	/** The {@link Pending#cmpMask} of a store method whose value is read. */
	private static final int STORE_VALUE = -4;

	/**
	 * Compiles a rank-1 {@code (%aset array index value)} of an array a declaration pins
	 * ({@link #arrayPinOfExpr}) as one outlined method over the store's leaves: the
	 * array, the index and the value are operands of one tree, the index and the value
	 * computed raw, the representation's one arm checked and written -- an
	 * {@code (unsigned-byte 8)} vector's byte, an {@code (unsigned-byte 16|32)} vector's
	 * masked word once its width is the declared one, a general array's word
	 * ({@link #emitFastStore}) -- and the value boxed only where it is read
	 * ({@code forEffect} false). Anything else -- another shape, an index out of range,
	 * an overflow, a value no integer -- falls back to the generic store from the same
	 * arguments, which checks and reports as the unfused {@code %aset} does
	 * ({@link #emitStoreFallback}). Returns {@code false}, emitting nothing, where the
	 * form does not qualify.
	 * @param cons the {@code %aset} form
	 * @param ctx the compile context
	 * @param className the class being generated
	 * @param forEffect whether the store's value is dropped
	 * @return whether the store was compiled
	 */
	static boolean tryCompileStore(LispCons cons, JvmLispCompiler.Ctx ctx, String className, boolean forEffect) {
		if (!enabled(ctx) || !cons.isProperList()) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() != 4) {
			return false;
		}
		DeclaredArrayTypes.Pin pin = arrayPinOfExpr(parts.get(1), ctx);
		if (pin == null || LispMacroExpander.containsComplex(parts.get(2))
				|| LispMacroExpander.containsComplex(parts.get(3))) {
			// A complex voids every integer proof, as in tryCompile.
			return false;
		}
		Classified classified = classifyOrdered(cons, ctx, site -> classifyStore(cons, pin, ctx, site));
		if (!(classified.root() instanceof OpNode root)) {
			return false;
		}
		Site site = classified.site();
		if (countOps(root) > MAX_OPS || site.leaves.size() > MAX_EXPR_LEAVES) {
			return false;
		}
		boolean lineFree = reportsOnlyCallerSite(root, ctx.siteCurrent);
		MethodRefEntry ref = methodFor(root, site.leaves, forEffect ? STORE_EFFECT : STORE_VALUE, false, false, ctx);
		pushLeaves(classified, lineFree, ctx, className);
		ctx.body.invokestatic(ref);
		return true;
	}

	/**
	 * A store's tree: the array's leaf first, as the generic store evaluates it, its
	 * index under it, then the value; null where a part does not classify. An index that
	 * may be no integer while a value leaf can be observed is checked by the fallback
	 * after the value ({@link ArefLeaf#checkWaits}), as the generic store checks it.
	 */
	private static @Nullable Node classifyStore(LispCons cons, DeclaredArrayTypes.Pin pin, JvmLispCompiler.Ctx ctx,
			Site site) {
		List<LispVal> parts = cons.toList();
		ArefLeaf target = new ArefLeaf(parts.get(1), sourceSite(cons, ctx, site));
		target.pin = pin;
		target.store = true;
		target.storage = storageOf(parts.get(1), pin, true, ctx);
		registerLeaf(target, site);
		int indexLeaves = site.leaves.size();
		Node index = classify(parts.get(2), ctx, Map.of(), site, 0);
		if (index == null) {
			return null;
		}
		target.indexNode = index;
		int valueLeaves = site.leaves.size();
		Node value = classify(parts.get(3), ctx, Map.of(), site, 0);
		if (value == null) {
			return null;
		}
		if (!subscriptChecked(index, site.leaves.subList(indexLeaves, valueLeaves))) {
			for (Node leaf : site.leaves.subList(valueLeaves, site.leaves.size())) {
				LispVal evaluated = evaluatedForm(leaf);
				if (evaluated != null
						&& !ArgumentOrder.isQuiet(evaluated, name -> JvmArithCompiler.isQuietVariable(name, ctx))) {
					target.checkWaits = true;
					break;
				}
			}
		}
		return new OpNode(STORE_ROOT, List.of(target, value), target.site);
	}

	/**
	 * Whether a store's index is an integer by what its leaves are -- constants, declared
	 * and exact variables -- and its operations, which answer an integer or signal in
	 * their order ({@link #planOrder}): no aref read, draw or call through a cell, whose
	 * value may be anything.
	 */
	private static boolean subscriptChecked(Node index, List<Node> indexLeaves) {
		for (Node leaf : indexLeaves) {
			boolean integer = switch (leaf) {
				case ExprLeaf l -> l.trusted;
				case RawLeaf l -> l.trusted || l.src.isExact();
				default -> false;
			};
			if (!integer) {
				return false;
			}
		}
		for (Node node : inTreeOrder(List.of(index))) {
			if (node instanceof CelledCall) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The function of a defun whose name has a cell ({@link JvmFunctionCell}), or null
	 * for any other name.
	 */
	private static JvmLispCompiler.@Nullable FunctionInfo cellOf(String name, JvmLispCompiler.Ctx ctx) {
		JvmLispCompiler.FunctionInfo function = ctx.functions.get(name);
		return function != null && function.cell() != null ? function : null;
	}

	// ------------------------------------------------------------------ raw locals

	/**
	 * A quick syntactic filter for {@link JvmLetCompiler}'s unboxed-local eligibility:
	 * does this assignment value LOOK like an integer-operation root? Precision only
	 * affects performance, never correctness -- {@link #compileRawStore} stores boxed
	 * into the shadow for anything that does not actually classify.
	 */
	static boolean isRawAssignShaped(LispVal expr, JvmLispCompiler.Ctx ctx) {
		if (expr instanceof LispInteger) {
			return true;
		}
		if (expr instanceof LispSymbol sym) {
			// An outer unboxed local: the assignment is a raw-to-raw slot copy.
			return ctx.rawLocals.containsKey(sym.name());
		}
		if (!(expr instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		if (cons.isProperList() && JvmLispCompiler.hasDoubleLiteral(cons.toList(), ctx)) {
			// Float-contaminated: the value can never land in the raw long slot, so the
			// dual representation would pay its per-site dispatch to always take the
			// shadow store -- and every read of the name would pay _ubRead for a value
			// the raw slot never holds.
			return false;
		}
		return switch (head.name()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.MOD, LispNames.REM, LispNames.LOGAND,
					LispNames.LOGIOR, LispNames.LOGXOR, LispNames.LOGNOT, LispNames.ASH, LispNames.ONE_PLUS,
					LispNames.ONE_MINUS, LispNames.LDB, LispNames.AREF, LispNames.MASK_SIGNED_FIELD ->
				true;
			default -> ctx.inlinableDefuns.containsKey(head.name());
		};
	}

	/**
	 * Assignment sites past this bound decline the dual representation: the raw store's
	 * per-site dispatch is larger than a plain boxed store, and a generated straight-line
	 * body with thousands of {@code setq}s (fast-http's state machines, the 16-bit-branch
	 * pinning test) must not outgrow the 64 KB method limit it fit before. A loop assigns
	 * at a handful of SITES however many times it runs, so the shapes the representation
	 * exists for are unaffected.
	 */
	private static final int MAX_RAW_ASSIGN_SITES = 64;

	/**
	 * A body with more assignment sites than this IN TOTAL (any name) declines the dual
	 * representation for every binding of its {@code let}: it is generated straight-line
	 * code (an unrolled hash function, a parser state machine), where the per-site
	 * dispatch bytes multiply into real method growth -- ironclad's unrolled
	 * {@code update-sha256-block} nearly doubled, past the 8000-byte JIT cliff the
	 * outlining exists to avoid. A loop body assigns at a handful of sites.
	 */
	private static final int MAX_LET_BODY_ASSIGN_SITES = 100;

	/**
	 * {@link JvmLetCompiler}'s eligibility scan over the parts it cannot see locally:
	 * some assignment (the init, or a {@code setq}/{@code setf} pair found by a
	 * shadowing-blind body walk) is integer-shaped, the site count stays under
	 * {@link #MAX_RAW_ASSIGN_SITES}, the name is not a promoted top-level global (a
	 * nested assignment inside a top-level form gives the name a global backing store
	 * other code reads -- the two homes must not diverge), and the body defines no nested
	 * {@code defun} (which lowers to a closure over this binding, and reaches the name
	 * through the global backing store as well). Whether the name is CAPTURED is not
	 * asked here at all: {@link JvmLetCompiler} asks
	 * {@code FreeVarAnalyzer.findCapturedVars} first and never offers a captured name to
	 * the raw path -- one owner, one answer ({@code .kb/core-representation.md}). A false
	 * positive only costs a shadow store; a false negative only costs the fast path.
	 */
	static boolean rawBindingEligible(String name, LispVal init, List<LispVal> bodyForms, JvmLispCompiler.Ctx ctx) {
		if (!enabled(ctx) || ctx.globals.contains(name)) {
			return false;
		}
		if (JvmLispCompiler.containsDouble(init, ctx)) {
			// A float initializer settles the representation: mandelbrot's (let ((zr
			// 0.0d0)) ...) accumulators are Doubles for the whole loop, and a raw long
			// slot they never fill only adds _ubRead to every read of them.
			return false;
		}
		int[] rawShapedAndSites = new int[3];
		for (LispVal form : bodyForms) {
			if (!scanAssigns(form, name, ctx, rawShapedAndSites)) {
				return false;
			}
		}
		if (rawShapedAndSites[1] > MAX_RAW_ASSIGN_SITES || rawShapedAndSites[2] > MAX_LET_BODY_ASSIGN_SITES) {
			return false;
		}
		// At least one integer-shaped BODY assignment, not merely an integer init: an
		// init-only binding is boxed once either way, so the dual representation would
		// pay its per-site dispatch bytes for nothing -- ironclad's functional
		// round-temp chains are that shape, and they nearly doubled update-sha512-block
		// before this required a reassignment. Loop counters and accumulators (the
		// shapes the representation exists for) are always reassigned.
		return rawShapedAndSites[0] > 0;
	}

	/**
	 * {@link JvmLetCompiler}'s choice of the exact flavour ({@link RawLocal#exact}) for a
	 * binding its body head declares an integer range within {@code long} of: fusion on,
	 * the name no promoted global (the caller asks the rest of the dual representation's
	 * conditions -- capture, a second binding of the name, a nested {@code defun}), and
	 * the variable read mostly raw ({@link DeclaredIntegerTypes#readMostlyRaw}, the init
	 * counted as its first assignment): a boxed read of an exact local boxes it again,
	 * where an ordinary slot holds the box its store made.
	 */
	static boolean exactBindingEligible(String name, LispVal init, List<LispVal> bodyForms, JvmLispCompiler.Ctx ctx) {
		if (!enabled(ctx) || ctx.globals.contains(name)) {
			return false;
		}
		List<LispVal> scope = new ArrayList<>(bodyForms.size() + 1);
		scope.add(new LispCons(new LispSymbol(LispNames.SETQ),
				new LispCons(new LispSymbol(name), new LispCons(init, am.ik.rontolisp.LispNil.INSTANCE))));
		scope.addAll(bodyForms);
		return DeclaredIntegerTypes.readMostlyRaw(name, scope);
	}

	/**
	 * Walks one form counting {@code setq}/{@code setf} sites of {@code name} (into
	 * {@code out[1]}, integer-shaped ones also into {@code out[0]}) and of ANY name
	 * ({@code out[2]}); answers false on a nested function definition, which vetoes the
	 * binding outright.
	 */
	private static boolean scanAssigns(LispVal form, String name, JvmLispCompiler.Ctx ctx, int[] out) {
		if (!(form instanceof LispCons cons)) {
			return true;
		}
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head.name())) {
				return true;
			}
			if (LispNames.DEFUN.equals(head.name()) || LispNames.ASYNC_DEFUN.equals(head.name())
					|| LispNames.ASYNC_DEFUN_QUALIFIED.equals(head.name())) {
				return false;
			}
			if (cons.isProperList() && (LispNames.SETQ.equals(head.name()) || LispNames.SETF.equals(head.name()))) {
				List<LispVal> parts = cons.toList();
				for (int i = 1; i + 1 < parts.size(); i += 2) {
					out[2]++;
					if (parts.get(i) instanceof LispSymbol target && name.equals(target.name())) {
						out[1]++;
						if (isRawAssignShaped(parts.get(i + 1), ctx)) {
							out[0]++;
						}
					}
				}
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			if (!scanAssigns(cell.car(), name, ctx, out)) {
				return false;
			}
			cur = cell.cdr();
		}
		return true;
	}

	/**
	 * Compiles an assignment into an unboxed local. The value classifies as an integer
	 * tree: the outlined fused method computes it (boxed at its root), and the site
	 * dispatches on the RESULT's type -- a {@code Long} fills the raw slot and sets the
	 * flag, anything else (overflow promotion, a float, nil) lands boxed in the shadow,
	 * which is then authoritative. A declared local -- the exact flavour, or a dual one a
	 * declaration covers -- holds a {@code Long} whatever path computes it: its fused
	 * method answers the raw {@code long} ({@link Pending#rawReturn}), and an exact
	 * local's any other value unboxes through the cast a false declaration fails. Leaves
	 * NOTHING on the stack; the caller re-reads through {@link #emitRawLocalBoxedRead}
	 * when the assignment's value is needed.
	 */
	static void compileRawStore(LispVal expr, JvmLispCompiler.Ctx ctx, String className, RawLocal target) {
		if (expr instanceof LispInteger lit) {
			JvmEmitHelper.emitRawLong(lit.value(), ctx);
			emitRawSlotStore(target, ctx);
			return;
		}
		if (expr instanceof LispSymbol sym && resolveRaw(sym.name(), ctx) instanceof RawLocal src
				&& (src.isExact() || !target.isExact())) {
			if (src.isExact()) {
				// An exact source is its raw slot, which the target's raw half takes as
				// authoritative.
				emitRawLoad(src, ctx);
				emitRawSlotStore(target, ctx);
				return;
			}
			// A raw-to-raw copy ((setq a b) with both dual) transfers ALL slots:
			// total for every tier, so no guard and no dispatch.
			emitRawLoad(src, ctx);
			emitRawHalfStore(target, ctx);
			emitShadowLoad(src, ctx);
			emitShadowHalfStore(target, ctx);
			emitFlagLoad(src, ctx);
			emitFlagStore(target, ctx);
			return;
		}
		boolean declared = target.isExact() || ctx.declaredIntegers.containsValue(target);
		if (enabled(ctx) && !LispMacroExpander.containsComplex(expr)) {
			// A complex literal or complex/conjugate form voids every integer
			// proof (the fused bail would fall back to _add, which signals
			// for a holder instead of answering complex -- `.kb/jvm-complex.md`).
			// The boxed value lands in the shadow instead, which is then
			// authoritative.
			Classified classified = classifyOrdered(expr, ctx, site -> classify(expr, ctx, Map.of(), site, 0));
			Node root = classified.root();
			Site site = classified.site();
			if (root instanceof ConstLeaf c) {
				// A tree folded to a literal: the raw value directly.
				JvmEmitHelper.emitRawLong(c.value(), ctx);
				emitRawSlotStore(target, ctx);
				return;
			}
			if ((root instanceof OpNode || root instanceof ArefLeaf || root instanceof CelledCall)
					&& countOps(root) <= MAX_OPS && site.leaves.size() <= MAX_EXPR_LEAVES) {
				if (computedInPlace(root, site.leaves)) {
					emitInPlace(root, site.leaves, ctx);
					emitRawSlotStore(target, ctx);
					return;
				}
				MethodCode.Label @Nullable [] step = emitRawStepFastPath(root, ctx, target);
				boolean lineFree = reportsOnlyCallerSite(root, ctx.siteCurrent);
				MethodRefEntry ref = methodFor(root, site.leaves, -1, false, declared, ctx);
				if (step != null) {
					ctx.body.labelBinding(step[0]);
				}
				pushLeaves(classified, lineFree, ctx, className);
				ctx.body.invokestatic(ref);
				if (declared) {
					// A declared variable holds a Long: the method answers it raw.
					emitRawSlotStore(target, ctx);
					if (step != null) {
						ctx.body.labelBinding(step[1]);
					}
					return;
				}
				// Dispatch on the VALUE's type, not on which path computed it: a Long
				// is the raw representation whichever path answered it.
				int tmp = ctx.allocTemp();
				ctx.body.astore(tmp).aload(tmp).instanceOf(ctx.longClass);
				MethodCode.Label notLong = ctx.body.newLabel();
				ctx.body.ifeq(notLong);
				ctx.body.aload(tmp);
				JvmEmitHelper.unboxLong(ctx);
				emitRawSlotStore(target, ctx);
				MethodCode.Label done = ctx.body.newLabel();
				ctx.body.goto_(done);
				ctx.body.labelBinding(notLong);
				ctx.body.aload(tmp);
				emitShadowSlotStore(target, ctx);
				ctx.body.labelBinding(done);
				if (step != null) {
					ctx.body.labelBinding(step[1]);
				}
				return;
			}
		}
		// Not an integer tree at all: the boxed value lands in the shadow, which is
		// then authoritative -- lists, floats, nil, anything. An exact local has no
		// shadow: its value unboxes, and anything but a Long fails the cast.
		JvmExprCompiler.compileExpr(expr, ctx, className);
		if (target.isExact()) {
			JvmEmitHelper.unboxLong(ctx);
			emitRawSlotStore(target, ctx);
			return;
		}
		emitShadowSlotStore(target, ctx);
	}

	/**
	 * The counted-loop STEP -- {@code (+ i c)} / {@code (- i c)} / {@code (1+ i)} over a
	 * dual-representation local or promoted global, assigned straight back into one --
	 * emitted inline as raw {@code long} arithmetic ahead of the outlined method, which
	 * stays as the fallback for the only two cases the inline form cannot answer: a raw
	 * slot the flag says is not authoritative, and an addition that would overflow into a
	 * bignum.
	 *
	 * <p>
	 * What this saves is not the call. The outlined method boxes at its root and this
	 * site unboxes it back one instruction later, so every step of every {@code dotimes}
	 * / {@code do} / {@code loop for} allocated a {@code Long} that died immediately. C2
	 * scalar-replaces that box once it compiles the loop -- but a loop that BUILDS a data
	 * structure typically runs far too few iterations to be compiled at all, and then the
	 * dead counter boxes are real objects INTERLEAVED with the cells the loop allocates:
	 * {@code (loop for i from 1 to 1000 collect i)} laid its list out over 64 bytes per
	 * element instead of 48, a third more cache footprint for every walk of it
	 * afterwards. Measured on an {@code nth} walk (10^9 {@code cdr} steps over that
	 * list), the interleave -- not the allocation -- is what the walk pays for.
	 *
	 * <p>
	 * The overflow guard is {@code Math.addExact}'s condition spelled out for a constant
	 * addend, so the fallback sees exactly the cases the outlined method's
	 * {@code addExact} would have thrown on.
	 * @return the label to bind at the fallback's first instruction, followed by the one
	 * to bind past it, or {@code null} when the shape does not apply
	 */
	private static MethodCode.Label @Nullable [] emitRawStepFastPath(Node root, JvmLispCompiler.Ctx ctx,
			RawLocal target) {
		if (!(root instanceof OpNode op) || op.args().size() != 2) {
			return null;
		}
		boolean sub = LispNames.SUB.equals(op.op());
		if (!sub && !LispNames.ADD.equals(op.op())) {
			return null;
		}
		RawLeaf leaf;
		long addend;
		if (op.args().get(0) instanceof RawLeaf r && op.args().get(1) instanceof ConstLeaf c) {
			leaf = r;
			addend = sub ? -c.value() : c.value();
			// (- i most-negative-fixnum) has no negation; leave it to the fallback.
			if (sub && c.value() == Long.MIN_VALUE) {
				return null;
			}
		}
		else if (!sub && op.args().get(0) instanceof ConstLeaf c && op.args().get(1) instanceof RawLeaf r) {
			leaf = r;
			addend = c.value();
		}
		else {
			return null;
		}
		if (addend == 0) {
			return null;
		}
		MethodCode.Label fallback = ctx.body.newLabel();
		MethodCode.Label joins = ctx.body.newLabel();
		if (!leaf.src.isExact()) {
			emitFlagLoad(leaf.src, ctx);
			ctx.body.ifeq(fallback);
		}
		emitRawLoad(leaf.src, ctx);
		JvmEmitHelper.emitRawLong(addend > 0 ? Long.MAX_VALUE - addend : Long.MIN_VALUE - addend, ctx);
		ctx.body.lcmp();
		if (addend > 0) {
			ctx.body.ifgt(fallback);
		}
		else {
			ctx.body.iflt(fallback);
		}
		emitRawLoad(leaf.src, ctx);
		JvmEmitHelper.emitRawLong(addend, ctx);
		ctx.body.ladd();
		emitRawSlotStore(target, ctx);
		ctx.body.goto_(joins);
		return new MethodCode.Label[] { fallback, joins };
	}

	/**
	 * Raw {@code long} on the stack -> the raw slot; the flag marks it authoritative (an
	 * exact local's always is, and has none).
	 */
	private static void emitRawSlotStore(RawLocal target, JvmLispCompiler.Ctx ctx) {
		emitRawHalfStore(target, ctx);
		if (!target.isExact()) {
			ctx.body.iconst_1();
			emitFlagStore(target, ctx);
		}
	}

	/** Boxed value on the stack -> the shadow slot; the flag marks the raw slot stale. */
	private static void emitShadowSlotStore(RawLocal target, JvmLispCompiler.Ctx ctx) {
		emitShadowHalfStore(target, ctx);
		ctx.body.iconst_0();
		emitFlagStore(target, ctx);
	}

	/** Raw {@code long} on the stack -> the raw half; the flag is NOT touched. */
	private static void emitRawHalfStore(RawLocal target, JvmLispCompiler.Ctx ctx) {
		if (target.isField()) {
			ctx.body.putstatic(java.util.Objects.requireNonNull(target.longField()));
			return;
		}
		ctx.body.lstore(target.longSlot());
	}

	/** Boxed value on the stack -> the shadow half; the flag is NOT touched. */
	private static void emitShadowHalfStore(RawLocal target, JvmLispCompiler.Ctx ctx) {
		if (target.isField()) {
			ctx.body.putstatic(java.util.Objects.requireNonNull(target.shadowField()));
			return;
		}
		ctx.body.astore(dualSlot(target, target.shadowSlot()));
	}

	/** {@code int} on the stack -> the flag half. */
	private static void emitFlagStore(RawLocal target, JvmLispCompiler.Ctx ctx) {
		if (target.isField()) {
			ctx.body.putstatic(java.util.Objects.requireNonNull(target.flagField()));
			return;
		}
		ctx.body.istore(dualSlot(target, target.flagSlot()));
	}

	/**
	 * Reads an unboxed local as an ordinary boxed value, through the shared
	 * {@code _ubRead} helper: the shadow unless the flag says the raw slot is
	 * authoritative, else the raw {@code long} boxed -- an exact local's slot boxed
	 * straight.
	 */
	static void emitRawLocalBoxedRead(RawLocal raw, JvmLispCompiler.Ctx ctx) {
		if (raw.isExact()) {
			emitRawLoad(raw, ctx);
			JvmEmitHelper.boxLong(ctx);
			return;
		}
		State state = java.util.Objects.requireNonNull(ctx.fusedState);
		emitShadowLoad(raw, ctx);
		emitRawLoad(raw, ctx);
		emitFlagLoad(raw, ctx);
		ctx.body.invokestatic(ubReadRef(ctx, state));
	}

	private static MethodRefEntry ubReadRef(JvmLispCompiler.Ctx ctx, State state) {
		state.usesUbRead = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, "_ubRead", "(Ljava/lang/Object;JI)Ljava/lang/Object;");
	}

	private static MethodRefEntry fxAshRef(JvmLispCompiler.Ctx ctx, State state) {
		state.usesFxAsh = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, "_fxAsh", "(JJ)J");
	}

	// ------------------------------------------------------------- inlinable functions

	/**
	 * Whether a defun qualifies for fused-call substitution: fixed arity and a single
	 * body expression (after any leading {@code declare}s) that is a CLOSED
	 * integer-operation tree over the parameters. Closedness is what makes the
	 * substitution hygienic and the pure-operator whitelist what makes the fallback's
	 * recomputation safe. Uniqueness of the definition is checked by the caller in
	 * {@link JvmLispCompiler}.
	 */
	static boolean isInlinableDefun(JvmLispCompiler.DefunDecl defun) {
		if (defun.variadic()) {
			return false;
		}
		for (String param : defun.paramNames()) {
			if (PackageRegistry.isClLambdaListKeyword(param)) {
				return false;
			}
		}
		LispVal body = inlinableBody(defun);
		return body != null && isClosedIntTree(body, defun.paramNames(), null);
	}

	/**
	 * The expression a call substitutes for a defun: its single body expression, read
	 * through the clear a program with a multiple-value operator settles every defun tail
	 * with ({@link LispMacroExpander#clearedForm}); the fused call clears instead
	 * ({@link #tryCompileDefunCall}).
	 */
	private static @Nullable LispVal inlinableBody(JvmLispCompiler.DefunDecl defun) {
		LispVal body = singleBodyExpr(defun.bodyExprs());
		return body == null ? null : LispMacroExpander.clearedForm(body);
	}

	/**
	 * Classifies a {@code let}-init lambda form as an inlinable local function, or
	 * returns {@code null}. The flet lowering wraps the body in {@code (block name
	 * expr)}; the block is transparent here because an exit form could never pass the
	 * closed-integer-tree check.
	 */
	@Nullable static LocalIntLambda eligibleLocalLambda(LispCons lambdaCons, JvmLispCompiler.Ctx ctx) {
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
			// The block body may carry leading (declare ...) forms; skipping them is
			// what singleBodyExpr already does for the lambda level.
			List<LispVal> blockParts = bodyCons.toList();
			body = blockParts.size() >= 3 ? singleBodyExpr(blockParts.subList(2, blockParts.size())) : null;
		}
		if (body == null || !isClosedIntTree(body, params, ctx)) {
			return null;
		}
		return new LocalIntLambda(params, body);
	}

	@Nullable private static LispVal singleBodyExpr(List<LispVal> bodyExprs) {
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
	 * With a non-null {@code ctx}, a call to a fusion-inlinable defun also qualifies as a
	 * tree node (a local function like sigma0 wraps {@code rol32}); defun eligibility
	 * itself always passes {@code null} -- it is decided before any {@code Ctx} exists,
	 * keeping defun bodies self-contained and order-independent.
	 */
	private static boolean isClosedIntTree(LispVal expr, List<String> params, JvmLispCompiler.@Nullable Ctx ctx) {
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
			case LispNames.LOGNOT, LispNames.ONE_PLUS, LispNames.ONE_MINUS -> arity == 1;
			default -> false;
		};
		if (!headOk) {
			if (ctx == null) {
				return false;
			}
			JvmLispCompiler.DefunDecl defun = ctx.inlinableDefuns.get(head.name());
			if (defun == null || arity != defun.paramNames().size()) {
				return false;
			}
		}
		for (int i = 1; i < parts.size(); i++) {
			if (!isClosedIntTree(parts.get(i), params, ctx)) {
				return false;
			}
		}
		return true;
	}

	// ------------------------------------------------------------------ classification

	/**
	 * Classifies an expression into a fusion tree. Anything that is not a literal integer
	 * or a fusable operation over fusable arguments becomes an {@link ExprLeaf}, compiled
	 * by the ordinary expression compiler at the call site and guarded at run time. Leaf
	 * nodes are REGISTERED at creation, so leaf evaluation order is the source order of
	 * the ORIGINAL call arguments -- inlined bodies reuse the already-registered argument
	 * nodes and add nothing.
	 */
	@Nullable private static Node classify(LispVal expr, JvmLispCompiler.Ctx ctx, Map<String, Node> env, Site site, int depth) {
		if (!env.isEmpty() || !(expr instanceof LispCons)) {
			return classifyHere(expr, ctx, env, site, depth);
		}
		if (site.ordering.opaque.contains(expr)) {
			// A form whose application must happen where it stands (OrderPlan): the
			// caller evaluates it, in order, like any other leaf -- a (the <integer
			// range> (aref ..)) read the leaf its spec trusts.
			ExprLeaf leaf = new ExprLeaf(expr);
			leaf.trusted = integerThe(expr, ctx) != null;
			return registerLeaf(leaf, site);
		}
		@Nullable LispVal outerTop = site.top;
		site.top = expr;
		try {
			return classifyHere(expr, ctx, env, site, depth);
		}
		finally {
			site.top = outerTop;
		}
	}

	@Nullable private static Node classifyHere(LispVal expr, JvmLispCompiler.Ctx ctx, Map<String, Node> env, Site site,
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
			boolean declared = declaredLong(sym.name(), ctx);
			RawLocal raw = resolveRaw(sym.name(), ctx);
			if (raw != null) {
				// An exact local's slot always holds its value: a Long, read as one.
				declared |= raw.isExact();
				if (!site.assignedNames.contains(sym.name())) {
					// No leaf in this site can reassign the local, so every occurrence
					// shares ONE snapshot instead of paying its own.
					RawLeaf shared = site.sharedRawLeaves.get(sym.name());
					if (shared == null) {
						shared = new RawLeaf(raw);
						site.sharedRawLeaves.put(sym.name(), shared);
						registerLeaf(shared, site);
					}
					shared.trusted |= declared;
					return shared;
				}
				RawLeaf leaf = new RawLeaf(raw);
				leaf.trusted = declared;
				return registerLeaf(leaf, site);
			}
			ExprLeaf leaf = new ExprLeaf(expr);
			leaf.trusted = declared;
			return registerLeaf(leaf, site);
		}
		if (!(expr instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol sym)) {
			return registerLeaf(new ExprLeaf(expr), site);
		}
		List<LispVal> parts = cons.toList();
		int arity = parts.size() - 1;
		String op = sym.name();
		if (LispNames.THE.equals(op) && arity == 2 && DeclaredIntegerTypes.of(parts.get(1), ctx.closRegistry) != null) {
			// (the <integer range within long> x): x holds a Long. A variable is read
			// as one; any other form is a leaf the call site evaluates through the
			// expansion of the.
			if (parts.get(2) instanceof LispSymbol) {
				Node read = classifyHere(parts.get(2), ctx, env, site, depth);
				if (read instanceof ExprLeaf leaf) {
					leaf.trusted = true;
				}
				else if (read instanceof RawLeaf leaf) {
					leaf.trusted = true;
				}
				return read;
			}
			if (env.isEmpty() && ctx.usesArrays && parts.get(2) instanceof LispCons read && read.isProperList()
					&& read.car() instanceof LispSymbol readHead && LispNames.AREF.equals(readHead.name())
					&& read.toList().size() == 3 && arrayPinOfExpr(read.toList().get(1), ctx) != null) {
				// The element of an array a declaration pins: the aref leaf its bare read
				// is, which reads that one representation raw. The spec asks nothing the
				// read's bail does not already answer.
				return arefLeaf(read.toList().get(1), read.toList().get(2), sourceSite(read, ctx, site), ctx, site,
						depth);
			}
			if (env.isEmpty()) {
				ExprLeaf leaf = new ExprLeaf(expr);
				leaf.trusted = true;
				return registerLeaf(leaf, site);
			}
		}
		if (LispNames.AREF.equals(op) && arity == 2 && env.isEmpty() && ctx.usesArrays) {
			// A rank-1 aref where a packed representation can exist: the fast path
			// reads the long[] element raw. Inside an inlined body (env non-empty) the
			// operands may be parameter references, which the argument-position
			// ArefLeaf cannot express; substituteCall handles the parameter-shaped
			// accessor case.
			return arefLeaf(parts.get(1), parts.get(2), sourceSite(cons, ctx, site), ctx, site, depth);
		}
		if (LispNames.RANDOM.equals(op) && arity == 1 && env.isEmpty()) {
			RandomLeaf leaf = randomLeaf(parts, ctx, sourceSite(cons, ctx, site));
			if (leaf != null) {
				return applied(registerLeaf(leaf, site), site);
			}
		}
		if (LispNames.LDB.equals(op) && arity == 2) {
			// (ldb (byte s p) x) with a literal byte spec lowers to its pure
			// logand/ash expansion, which classifies as an ordinary subtree.
			if (parts.get(1) instanceof LispCons spec && spec.car() instanceof LispSymbol specHead
					&& LispNames.BYTE.equals(specHead.name()) && spec.cdr() instanceof LispCons sCell
					&& sCell.car() instanceof LispInteger && sCell.cdr() instanceof LispCons pCell
					&& pCell.car() instanceof LispInteger && pCell.cdr() instanceof am.ik.rontolisp.LispNil) {
				// One expansion per form, so a classification repeated with a form made
				// opaque (OrderPlan) meets the same conses again.
				LispVal expanded = site.ordering.expansions.computeIfAbsent(cons, form -> SourceProvenance
					.inherit((LispCons) form, LispMacroExpander.expandLdb((LispCons) form)));
				return classify(expanded, ctx, env, site, depth);
			}
			return env.isEmpty() ? registerLeaf(new ExprLeaf(expr), site) : null;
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
						env, site, depth, site.owner, null, op);
				if (substituted != null) {
					return substituted;
				}
			}
		}
		JvmLispCompiler.DefunDecl inlinable = ctx.inlinableDefuns.get(op);
		JvmLispCompiler.FunctionInfo celled = inlinable == null ? null : cellOf(op, ctx);
		// A name with a cell is substituted where the site keeps the order a replacement
		// would see (keepsCelledOrder).
		if (inlinable != null && arity == inlinable.paramNames().size() && depth < MAX_INLINE_DEPTH
				&& (celled == null || site.ordering.substitutesCelled)) {
			LispVal body = java.util.Objects.requireNonNull(inlinableBody(inlinable));
			Node substituted = substituteCall(inlinable.paramNames(), body, parts.subList(1, parts.size()), ctx, env,
					site, depth, inlinedOwner(inlinable, ctx), celled, op);
			if (substituted != null) {
				return substituted;
			}
			// The body did not classify under this env (a parameter-shaped aref, say):
			// fall through to the ordinary leaf treatment of the call itself.
		}
		if (LispNames.MASK_SIGNED_FIELD.equals(op)) {
			return classifyMaskSignedField(cons, ctx, env, site, depth);
		}
		boolean fusable = switch (op) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR ->
				arity >= 2;
			case LispNames.MOD, LispNames.REM, LispNames.ASH -> arity == 2;
			case LispNames.LOGNOT, LispNames.ONE_PLUS, LispNames.ONE_MINUS -> arity == 1;
			default -> false;
		};
		if (!fusable) {
			// Inside an inlined body every form must classify; at the top level it is
			// an ordinary guarded leaf.
			return env.isEmpty() ? registerLeaf(new ExprLeaf(expr), site) : null;
		}
		if (JvmLispCompiler.hasDoubleLiteral(parts, ctx)) {
			// The double-literal routing predicate the per-op compilers read: such a
			// node takes the unboxed-double path today and keeps it (as a leaf here).
			return env.isEmpty() ? registerLeaf(new ExprLeaf(expr), site) : null;
		}
		for (int i = 1; i < parts.size(); i++) {
			// An immediate big-integer or ratio literal makes the fast path pointless
			// (the guard would fail every time); the generic compiler owns those.
			if (parts.get(i) instanceof am.ik.rontolisp.LispBigInteger
					|| parts.get(i) instanceof am.ik.rontolisp.LispRatio) {
				return env.isEmpty() ? registerLeaf(new ExprLeaf(expr), site) : null;
			}
		}
		List<Node> args = new ArrayList<>(arity);
		for (int i = 1; i < parts.size(); i++) {
			Node arg = classify(parts.get(i), ctx, env, site, depth);
			if (arg == null) {
				return null;
			}
			args.add(arg);
		}
		int sourceSite = sourceSite(cons, ctx, site);
		return applied(switch (op) {
			case LispNames.ONE_PLUS -> makeOp(LispNames.ADD, List.of(args.get(0), new ConstLeaf(1)), sourceSite);
			case LispNames.ONE_MINUS -> makeOp(LispNames.SUB, List.of(args.get(0), new ConstLeaf(1)), sourceSite);
			default -> makeOp(op, args, sourceSite);
		}, site);
	}

	/**
	 * The interval a {@code (the spec form)} gives its value, where the spec is an
	 * integer range within {@code long} ({@link DeclaredIntegerTypes#of}); null for any
	 * other form.
	 */
	private static DeclaredIntegerTypes.@Nullable Interval integerThe(LispVal expr, JvmLispCompiler.Ctx ctx) {
		if (!(expr instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)
				|| !LispNames.THE.equals(head.name()) || cons.toList().size() != 3) {
			return null;
		}
		return DeclaredIntegerTypes.of(cons.toList().get(1), ctx.closRegistry);
	}

	/**
	 * {@code (%mask-signed-field size x)} with a literal size from 1 to 64 is an
	 * operation node over {@code (size, x)}: the low {@code size} bits of the result
	 * depend only on the low bits of {@code x}, so the fast path computes {@code x}
	 * WRAPPED and sign-extends ({@link #emitFast}). Any other size is a leaf, which the
	 * lowering owns.
	 */
	@Nullable private static Node classifyMaskSignedField(LispCons cons, JvmLispCompiler.Ctx ctx, Map<String, Node> env,
			Site site, int depth) {
		int size = LispMacroExpander.maskSignedFieldSize(cons);
		if (size < 1 || size > 64) {
			return env.isEmpty() ? registerLeaf(new ExprLeaf(cons), site) : null;
		}
		LispMacroExpander.UnsignedShift shift = size == 64 ? LispMacroExpander.unsignedShift(cons.toList().get(2))
				: null;
		if (shift != null) {
			Node operand = classify(shift.operand(), ctx, env, site, depth);
			if (operand == null) {
				return null;
			}
			Node integer = applied(makeOp(LispNames.LOGAND, List.of(operand, new ConstLeaf(-1)),
					sourceSite(shift.masked(), ctx, site)), site);
			Node count = shift.count() instanceof LispInteger literal ? new ConstLeaf(literal.value())
					: classify(shift.count(), ctx, env, site, depth);
			if (count == null) {
				return null;
			}
			return applied(makeOp(USHR, List.of(integer, count), sourceSite(cons, ctx, site)), site);
		}
		Node arg = classify(cons.toList().get(2), ctx, env, site, depth);
		if (arg == null) {
			return null;
		}
		return applied(
				makeOp(LispNames.MASK_SIGNED_FIELD, List.of(new ConstLeaf(size), arg), sourceSite(cons, ctx, site)),
				site);
	}

	/**
	 * The signed value of the low {@code size} bits of {@code value},
	 * {@code 1 <= size <= 64}.
	 */
	private static long signExtend(long value, int size) {
		int shift = 64 - size;
		return (value << shift) >> shift;
	}

	/**
	 * The source site of a form classified into the tree, owned by the function the form
	 * belongs to ({@link Site#owner}); 0 when the compile records no positions or the
	 * form has none.
	 */
	private static int sourceSite(LispCons form, JvmLispCompiler.Ctx ctx, Site site) {
		JvmSourceSites table = ctx.sites;
		return table == null ? 0 : table.site(form, site.owner);
	}

	/**
	 * The owner an inlined defun's body is classified under: the defun itself when it is
	 * the program's own code -- the interpreter runs its body as its own function -- and
	 * 0 for a library defun, which a report never names.
	 */
	private static int inlinedOwner(JvmLispCompiler.DefunDecl inlinable, JvmLispCompiler.Ctx ctx) {
		JvmSourceSites table = ctx.sites;
		return table == null || !JvmSourceSites.sourced(inlinable.bodyExprs()) ? 0
				: table.owner(JvmSourceSites.reportedName(inlinable.name()));
	}

	/**
	 * Builds an operation node, folding it to a constant when every argument is a literal
	 * and the exact result fits a {@code long}. Folding never changes a result: it
	 * computes exactly what the fast path would (and bails to the ordinary node on
	 * overflow or a zero divisor, so promotion/error behavior is preserved).
	 */
	private static Node makeOp(String op, List<Node> args, int sourceSite) {
		for (Node arg : args) {
			if (!(arg instanceof ConstLeaf)) {
				return new OpNode(op, args, sourceSite);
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
					case LispNames.ASH -> foldAsh(acc, v);
					case LispNames.MASK_SIGNED_FIELD -> signExtend(v, (int) acc);
					case USHR -> acc >>> v;
					default -> throw new ArithmeticException("not foldable");
				};
			}
			return new ConstLeaf(acc);
		}
		catch (ArithmeticException overflowOrZeroDivide) {
			return new OpNode(op, args, sourceSite);
		}
	}

	private static long foldAsh(long value, long count) {
		int c = (int) count;
		if (count != c) {
			// The runtime narrows the count with L2I before anything else; folding a
			// literal that narrowing would change is left to the runtime path.
			throw new ArithmeticException("count out of int");
		}
		if (c <= -64) {
			return value >> 63;
		}
		if (c <= 0) {
			return value >> -c;
		}
		if (c > 62) {
			throw new ArithmeticException("shift out of long");
		}
		long shifted = value << c;
		if ((shifted >> c) != value) {
			throw new ArithmeticException("shift out of long");
		}
		return shifted;
	}

	/**
	 * Substitutes an inlinable body with the parameters bound to the classified
	 * arguments. Each argument is classified ONCE (registering its leaves in source
	 * order) and the resulting node is shared across every occurrence of its parameter.
	 * On failure the leaves registered by this attempt are rolled back, so the caller's
	 * fall-through leaf treatment does not ALSO evaluate them. A {@code celled}
	 * function's body comes back as a {@link CelledCall} of {@code name} over the
	 * arguments' nodes.
	 */
	@Nullable private static Node substituteCall(List<String> params, LispVal body, List<LispVal> args, JvmLispCompiler.Ctx ctx,
			Map<String, Node> env, Site site, int depth, int bodyOwner, JvmLispCompiler.@Nullable FunctionInfo celled,
			String name) {
		List<Node> leaves = site.leaves;
		// An accessor-shaped body -- exactly (aref P I) over parameters/literals -- maps
		// straight onto an ArefLeaf over the CALLER's operand expressions, provided each
		// is a bare symbol or literal at the top env (pure, so re-reading and eliding
		// the call are unobservable). This lets a typed-struct accessor call read a
		// packed vector's element raw inside a fused tree. Not for a name with a cell:
		// its fallback calls the entry over the arguments, which this shape never
		// classifies.
		if (celled == null && env.isEmpty() && ctx.usesArrays && body instanceof LispCons bodyCons
				&& bodyCons.isProperList() && bodyCons.car() instanceof LispSymbol bodyHead
				&& LispNames.AREF.equals(bodyHead.name())) {
			List<LispVal> bodyParts = bodyCons.toList();
			if (bodyParts.size() == 3) {
				LispVal arr = inlineArefOperand(bodyParts.get(1), params, args);
				LispVal idx = inlineArefOperand(bodyParts.get(2), params, args);
				if (arr != null && idx != null) {
					int callerOwner = site.owner;
					site.owner = bodyOwner;
					int arefSite = sourceSite(bodyCons, ctx, site);
					site.owner = callerOwner;
					return arefLeaf(arr, idx, arefSite, ctx, site, depth);
				}
			}
		}
		int mark = leaves.size();
		int eventMark = site.events.size();
		int celledMark = site.celledCalls.size();
		Set<String> shared = new HashSet<>(site.sharedRawLeaves.keySet());
		Map<String, Node> callEnv = new HashMap<>();
		List<Node> argNodes = new ArrayList<>(params.size());
		Node substituted = null;
		for (int i = 0; i < params.size(); i++) {
			Node argNode = classify(args.get(i), ctx, env, site, depth);
			if (argNode == null) {
				break;
			}
			callEnv.put(params.get(i), argNode);
			argNodes.add(argNode);
		}
		int bodyStart = site.events.size();
		if (callEnv.size() == params.size()) {
			// The arguments were the caller's forms; the body is the callee's.
			int callerOwner = site.owner;
			site.owner = bodyOwner;
			try {
				substituted = classify(body, ctx, callEnv, site, depth + 1);
			}
			finally {
				site.owner = callerOwner;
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
			CelledCall call = new CelledCall(celled, name, argNodes, substituted, bodyStart);
			site.celledCalls.add(call);
			return call;
		}
		return substituted;
	}

	/**
	 * Builds and registers a rank-1 aref leaf. The leaf registers BEFORE its index, so
	 * the call site pushes the array first and the index's own leaves after it -- the
	 * generic {@code (aref a i)} argument order. The index classifies like any other
	 * operand: an arithmetic index is part of the tree, its operations applied before the
	 * read in the interpreter's order, computed raw in the prologue and generically by
	 * the fallback.
	 */
	@Nullable private static Node arefLeaf(LispVal arrayExpr, LispVal indexExpr, int sourceSite, JvmLispCompiler.Ctx ctx,
			Site site, int depth) {
		ArefLeaf leaf = new ArefLeaf(arrayExpr, sourceSite);
		leaf.pin = arrayPinOfExpr(arrayExpr, ctx);
		leaf.storage = storageOf(arrayExpr, leaf.pin, false, ctx);
		registerLeaf(leaf, site);
		Node index = classify(indexExpr, ctx, Map.of(), site, depth);
		if (index == null) {
			return null;
		}
		leaf.indexNode = index;
		// The read applies once the array and the index are evaluated.
		return applied(leaf, site);
	}

	/**
	 * A {@code (random <limit>)} leaf, or {@code null} when the generic {@code _random}
	 * keeps the form: a float limit (whose result is a Double), and a big-integer or
	 * ratio literal, which the fast path's {@code Long} formula cannot answer.
	 */
	@Nullable private static RandomLeaf randomLeaf(List<LispVal> parts, JvmLispCompiler.Ctx ctx, int sourceSite) {
		if (!enabled(ctx) || JvmLispCompiler.hasDoubleLiteral(parts, ctx)) {
			return null;
		}
		LispVal limit = parts.get(1);
		if (limit instanceof LispInteger lit) {
			if (lit.value() <= 0) {
				// _random's domain violation: bail out of fusion so the
				// unfused path's call reaches the checked, throwing helper instead of
				// baking a bad constant into the draw.
				return null;
			}
			return new RandomLeaf(null, lit.value(), sourceSite);
		}
		if (limit instanceof am.ik.rontolisp.LispBigInteger || limit instanceof am.ik.rontolisp.LispRatio) {
			return null;
		}
		return new RandomLeaf(limit, 0, sourceSite);
	}

	private static Node registerLeaf(Node leaf, Site site) {
		site.leaves.add(leaf);
		site.events.add(new Event(leaf, false));
		return leaf;
	}

	/**
	 * Records an application -- an operation, an aref read, a draw -- at this point of
	 * the interpreter's order, with the caller-level form it can be made opaque as. A
	 * folded constant applies nothing.
	 */
	private static Node applied(Node node, Site site) {
		if (node instanceof OpNode || node instanceof ArefLeaf || node instanceof RandomLeaf) {
			site.events.add(new Event(node, true));
			site.origins.put(node, java.util.Objects.requireNonNull(site.top));
		}
		return node;
	}

	@Nullable private static LispVal inlineArefOperand(LispVal operand, List<String> params, List<LispVal> args) {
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
	 * Counts fused operations (an n-ary node left-folds into arity - 1 binary ops), an
	 * aref index's among them.
	 */
	private static int countOps(Node node) {
		return switch (node) {
			case ExprLeaf ignored -> 0;
			case ArefLeaf leaf -> countOps(java.util.Objects.requireNonNull(leaf.indexNode));
			case RandomLeaf ignored -> 0;
			case RawLeaf ignored -> 0;
			case ConstLeaf ignored -> 0;
			// What the fast path computes; the fallback's call is smaller.
			case CelledCall call -> countOps(call.body);
			case OpNode op -> {
				int ops = CMP_ROOT.equals(op.op()) ? 1 : Math.max(1, op.args().size() - 1);
				for (Node arg : op.args()) {
					ops += countOps(arg);
				}
				yield ops;
			}
		};
	}

	private static boolean hasRawRead(List<Node> leaves) {
		for (Node leaf : leaves) {
			if (leaf instanceof RawLeaf || leaf instanceof ArefLeaf || leaf instanceof RandomLeaf) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasConstOperand(Node root) {
		// A masked signed field's size is a parameter of the operation, not an operand:
		// over a lone leaf the fused site would only re-box what the lowering answers.
		return root instanceof OpNode op && !LispNames.MASK_SIGNED_FIELD.equals(op.op())
				&& op.args().stream().anyMatch(arg -> arg instanceof ConstLeaf);
	}

	// -------------------------------------------------------- the outlined method

	/**
	 * The method reference for this tree shape, minting (and queueing for the fused pass)
	 * a new {@code _fx$N} only when no structurally identical site exists yet;
	 * {@code clearsChannel} when its fast path clears the multiple-value channel
	 * ({@link Pending#clearsChannel}), {@code rawReturn} when it answers a raw
	 * {@code long} ({@link Pending#rawReturn}).
	 */
	private static MethodRefEntry methodFor(Node root, List<Node> leaves, int cmpMask, boolean clearsChannel,
			boolean rawReturn, JvmLispCompiler.Ctx ctx) {
		if (reportsOnlyCallerSite(root, ctx.siteCurrent)) {
			// Every form in the tree reports the site the call itself is at -- the
			// common one-line tree -- so the method needs no line numbers of its own: it
			// stays transparent to the uncaught report and shared by every structurally
			// identical site, as it was before sites existed. Only a tree that spans
			// lines, or an inlined defun's body, pays for a method of its own.
			root = withoutSites(root);
		}
		State state = java.util.Objects.requireNonNull(ctx.fusedState);
		StringBuilder desc = new StringBuilder("(");
		for (Node leaf : leaves) {
			switch (leaf) {
				case ExprLeaf ignored -> desc.append("Ljava/lang/Object;");
				case ArefLeaf ignored -> desc.append("Ljava/lang/Object;");
				case RandomLeaf l -> desc.append(l.limitExpr == null ? "" : "Ljava/lang/Object;");
				case RawLeaf l -> desc.append(rawLeafDescriptor(l));
				default -> throw new IllegalStateException("not a registered leaf: " + leaf);
			}
		}
		desc.append(STORAGE_PARAMS.repeat(storagesOf(leaves).size()))
			.append(")")
			.append(cmpMask >= 0 ? "I" : cmpMask == STORE_EFFECT ? "V" : rawReturn ? "J" : "Ljava/lang/Object;");
		// Which storage each array leaf reads through, by ordinal: its parameters follow
		// the leaves', so the descriptor alone does not say whose they are.
		StringBuilder taken = new StringBuilder();
		List<Storage> storages = storagesOf(leaves);
		for (Node leaf : leaves) {
			if (!storages.isEmpty() && leaf instanceof ArefLeaf l) {
				taken.append('^').append(storages.indexOf(l.storage));
			}
		}
		String key = cmpMask + (clearsChannel ? "c" : "") + "|" + desc + taken + "|" + structureKey(root, leaves);
		MethodRefEntry existing = state.byKey.get(key);
		if (existing != null) {
			return existing;
		}
		String name = "_fx$" + state.nextId++;
		Utf8Entry nameUtf8 = ctx.cp.utf8Entry(name);
		Utf8Entry descUtf8 = ctx.cp.utf8Entry(desc.toString());
		MethodRefEntry ref = ctx.cp.methodRef(ctx.cp.classEntry(state.className), nameUtf8, descUtf8);
		state.byKey.put(key, ref);
		state.pending.add(new Pending(ref, nameUtf8, descUtf8, root, leaves, cmpMask, clearsChannel, rawReturn));
		return ref;
	}

	/**
	 * A raw-local leaf's parameters: the exact flavour's {@code long} alone, the dual
	 * one's (raw, shadow, flag) triple.
	 */
	private static String rawLeafDescriptor(RawLeaf leaf) {
		return leaf.src.isExact() ? "J" : "JLjava/lang/Object;I";
	}

	/**
	 * Whether every operation of the tree reports {@code callerSite} (or no site at all):
	 * then a failure inside the fused method is reported exactly by the call it is made
	 * from.
	 */
	private static boolean reportsOnlyCallerSite(Node node, int callerSite) {
		return switch (node) {
			case OpNode op -> (op.site() == 0 || op.site() == callerSite)
					&& op.args().stream().allMatch(arg -> reportsOnlyCallerSite(arg, callerSite));
			case ArefLeaf leaf -> (leaf.site == 0 || leaf.site == callerSite)
					&& reportsOnlyCallerSite(java.util.Objects.requireNonNull(leaf.indexNode), callerSite);
			case RandomLeaf leaf -> leaf.site == 0 || leaf.site == callerSite;
			case CelledCall call -> reportsOnlyCallerSite(call.body, callerSite)
					&& call.args.stream().allMatch(arg -> reportsOnlyCallerSite(arg, callerSite));
			default -> true;
		};
	}

	/**
	 * The tree with its sites cleared: an ordinary, shareable, line-free fused method.
	 */
	private static Node withoutSites(Node node) {
		return switch (node) {
			case OpNode op -> op.site() == 0 && op.args().stream().allMatch(arg -> withoutSites(arg) == arg) ? op
					: new OpNode(op.op(), op.args().stream().map(JvmIntFusionCompiler::withoutSites).toList(), 0);
			case ArefLeaf leaf -> {
				leaf.site = 0;
				leaf.indexNode = withoutSites(java.util.Objects.requireNonNull(leaf.indexNode));
				yield leaf;
			}
			case RandomLeaf leaf -> {
				leaf.site = 0;
				yield leaf;
			}
			// In place, as a leaf: a call read twice stays one call.
			case CelledCall call -> {
				call.body = withoutSites(call.body);
				call.args = call.args.stream().map(JvmIntFusionCompiler::withoutSites).toList();
				yield call;
			}
			default -> node;
		};
	}

	/** A deterministic structural serialization: leaves by ordinal, ops by name. */
	private static String structureKey(Node root, List<Node> leaves) {
		StringBuilder sb = new StringBuilder();
		appendKey(root, leaves, new java.util.IdentityHashMap<>(), sb);
		return sb.toString();
	}

	/**
	 * Appends the node's structure; {@code calls} numbers each {@link CelledCall} met, so
	 * a call read in two places keys apart from two calls, which its fallback makes.
	 */
	private static void appendKey(Node node, List<Node> leaves, Map<CelledCall, Integer> calls, StringBuilder sb) {
		switch (node) {
			case ConstLeaf c -> sb.append('#').append(c.value());
			case OpNode op -> {
				sb.append('(').append(op.op());
				if (op.site() != 0) {
					// Sites differ, methods differ: a fused method's line numbers are its
					// forms' (JvmSourceSites), so it is shared only by sites of one form.
					sb.append('@').append(op.site());
				}
				for (Node arg : op.args()) {
					sb.append(' ');
					appendKey(arg, leaves, calls, sb);
				}
				sb.append(')');
			}
			case ExprLeaf leaf -> sb.append(leaf.trusted ? 'E' : 'e').append(leafIndex(leaf, leaves));
			case ArefLeaf leaf -> {
				sb.append(leaf.store ? leaf.checkWaits ? 'w' : 's' : 'a').append(leafIndex(leaf, leaves));
				if (leaf.pin != null) {
					// One representation's arm is another method than every arm, and
					// one whose elements may be the integer Long.MIN_VALUE (which takes
					// the packed shape of an array holding no nil alone) than one whose
					// may not.
					sb.append(':').append(leaf.pin.kind().name());
					if (holdsSentinelInteger(leaf.pin)) {
						sb.append('+');
					}
				}
				if (leaf.site != 0) {
					sb.append('@').append(leaf.site);
				}
				sb.append('[');
				appendKey(java.util.Objects.requireNonNull(leaf.indexNode), leaves, calls, sb);
				sb.append(']');
			}
			case RandomLeaf leaf -> sb.append('n')
				.append(leafIndex(leaf, leaves))
				.append(leaf.limitExpr == null ? "#" + leaf.limitConst : "")
				.append(leaf.site == 0 ? "" : "@" + leaf.site);
			case RawLeaf leaf ->
				sb.append(leaf.src.isExact() ? 'x' : leaf.trusted ? 'R' : 'r').append(leafIndex(leaf, leaves));
			case CelledCall call -> {
				Integer seen = calls.get(call);
				sb.append('c').append(seen == null ? calls.size() : seen);
				if (seen == null) {
					calls.put(call, calls.size());
					sb.append('(').append(call.name);
					for (Node arg : call.args) {
						sb.append(' ');
						appendKey(arg, leaves, calls, sb);
					}
					sb.append(" = ");
					appendKey(call.body, leaves, calls, sb);
					sb.append(')');
				}
			}
		}
	}

	private static int leafIndex(Node leaf, List<Node> leaves) {
		for (int i = 0; i < leaves.size(); i++) {
			if (leaves.get(i) == leaf) {
				return i;
			}
		}
		throw new IllegalStateException("leaf not registered");
	}

	/**
	 * Evaluates every non-constant leaf ONCE, left to right (the same observable order as
	 * the generic path's argument evaluation), as the outlined call's arguments. An aref
	 * leaf evaluates its array then its index, exactly like the generic aref argument
	 * order; a raw-local leaf pushes its (raw, shadow) slot pair, which IS the snapshot
	 * -- a later leaf's side effect cannot change what this read observed.
	 */
	private static void pushLeaves(List<Node> leaves, JvmLispCompiler.Ctx ctx, String className) {
		for (Node node : leaves) {
			switch (node) {
				case ExprLeaf leaf -> JvmExprCompiler.compileExpr(leaf.expr, ctx, className);
				case ArefLeaf leaf -> JvmExprCompiler.compileExpr(leaf.arrayExpr, ctx, className);
				case RandomLeaf leaf -> {
					if (leaf.limitExpr != null) {
						JvmExprCompiler.compileExpr(leaf.limitExpr, ctx, className);
					}
				}
				case RawLeaf leaf -> {
					emitRawLoad(leaf.src, ctx);
					if (!leaf.src.isExact()) {
						emitShadowLoad(leaf.src, ctx);
						emitFlagLoad(leaf.src, ctx);
					}
				}
				default -> throw new IllegalStateException("not a registered leaf: " + node);
			}
		}
	}

	// ------------------------------------------------------------ evaluation order

	/**
	 * What every classification of one site shares while {@link #classifyOrdered} repeats
	 * it: the caller-level forms kept as ordinary leaves, and each expansion made, so a
	 * repeat meets the same conses.
	 */
	private static final class Ordering {

		final Set<LispVal> opaque = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

		final Map<LispVal, LispVal> expansions = new java.util.IdentityHashMap<>();

		/**
		 * Whether calls of names with a cell are substituted ({@link #keepsCelledOrder}).
		 */
		boolean substitutesCelled = true;

	}

	/** One step of the interpreter's order: a leaf's evaluation, or an application. */
	private record Event(Node node, boolean applies) {
	}

	/** A site classified so that its call keeps the interpreter's order. */
	private record Classified(Site site, @Nullable Node root, OrderPlan plan) {
	}

	/**
	 * The checks a site's call runs between its leaves (`.kb/jvm-int-fusion.md`, "The
	 * interpreter's order"), and the caller-level forms the next classification must keep
	 * opaque.
	 */
	private record OrderPlan(Map<Node, Boundary> boundaries, Set<LispVal> demote, int checks) {
	}

	/**
	 * The check before a leaf whose evaluation can be observed, while applications are
	 * pending in front of it. Passing it proves that the applications may wait for the
	 * fused method; failing it calls the probe, which applies them through the generic
	 * helpers -- signalling where the interpreter signals -- before the leaf runs.
	 */
	private record Boundary(List<Node> probeRoots, Guard guard) {
	}

	private sealed interface Guard permits PendingGuard, LeafGuard {

	}

	/**
	 * The pending applications cannot signal: every leaf they read is a {@code Long},
	 * every divisor among them non-zero and every shift count no larger than an
	 * {@code int}; {@code never} when a literal operand makes one always signal.
	 */
	private record PendingGuard(List<Node> integers, List<Node> nonZero, List<Node> counts,
			boolean never) implements Guard {
	}

	/**
	 * The leaf cannot signal and changes nothing: it is integer arithmetic over these
	 * quiet variables ({@link ArgumentOrder#integerArithmeticVariables}), each of which
	 * holds a {@code Long}. The pending applications then stay pending.
	 */
	private record LeafGuard(List<String> variables) implements Guard {
	}

	/**
	 * Classifies a site until its plan asks for nothing more to be kept opaque: an
	 * application that must happen where it stands and that no check can stand in for
	 * becomes an ordinary leaf of the next classification.
	 */
	private static Classified classifyOrdered(LispVal form, JvmLispCompiler.Ctx ctx,
			java.util.function.Function<Site, @Nullable Node> classifier) {
		Ordering ordering = new Ordering();
		while (true) {
			Site site = new Site(form, ctx, ordering);
			Node root = classifier.apply(site);
			if (root != null && !keepsCelledOrder(site, ctx)) {
				// Those calls stay calls, each an ordinary leaf of the next
				// classification.
				ordering.substitutesCelled = false;
				continue;
			}
			OrderPlan plan = root == null ? new OrderPlan(Map.of(), Set.of(), 0) : planOrder(site, ctx);
			if (plan.demote().isEmpty()) {
				return plan.checks() > MAX_ORDER_CHECKS ? new Classified(site, null, plan)
						: new Classified(site, root, plan);
			}
			ordering.opaque.addAll(plan.demote());
		}
	}

	/**
	 * Walks the site's events in the interpreter's order and places a {@link Boundary}
	 * before every leaf whose evaluation can be observed while applications are pending:
	 * the fused call evaluates every leaf before it applies anything, which is the
	 * interpreter's order only where nothing in between can tell.
	 */
	private static OrderPlan planOrder(Site site, JvmLispCompiler.Ctx ctx) {
		Map<Node, Boundary> boundaries = new java.util.IdentityHashMap<>();
		Set<LispVal> demote = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		List<Node> pending = new ArrayList<>();
		int checks = 0;
		for (Event event : site.events) {
			if (event.applies()) {
				pending.add(event.node());
				continue;
			}
			LispVal evaluated = evaluatedForm(event.node());
			if (evaluated == null || pending.isEmpty()
					|| ArgumentOrder.isQuiet(evaluated, name -> JvmArithCompiler.isQuietVariable(name, ctx))) {
				continue;
			}
			List<Node> roots = maximal(pending);
			PendingGuard guard = pendingGuard(roots);
			if (guard != null) {
				if (!guard.never() && guard.integers().isEmpty() && guard.nonZero().isEmpty()
						&& guard.counts().isEmpty()) {
					// Over trusted leaves, with literal divisors and counts: nothing
					// pending can signal, so there is nothing to check.
					pending.clear();
					continue;
				}
				boundaries.put(event.node(), new Boundary(roots, guard));
				checks += guard.integers().size() + guard.nonZero().size() + guard.counts().size();
				pending.clear();
				continue;
			}
			List<String> variables = ArgumentOrder.integerArithmeticVariables(evaluated,
					name -> JvmArithCompiler.isQuietVariable(name, ctx));
			if (variables != null && pending.stream().noneMatch(RandomLeaf.class::isInstance)) {
				// A declared variable holds a Long: no check of its own.
				List<String> checked = variables.stream().filter(name -> !declaredLong(name, ctx)).toList();
				if (!checked.isEmpty()) {
					boundaries.put(event.node(), new Boundary(roots, new LeafGuard(checked)));
					checks += checked.size();
				}
				continue;
			}
			// No check stands in for these: an aref read sees what the leaf may store, a
			// draw is never repeated, and a computed divisor or shift count is not a
			// leaf to test. Each is applied where it stands, by the ordinary emission.
			for (Node item : pending) {
				if (item instanceof RandomLeaf || variables == null && !guardable(item)) {
					demote.add(java.util.Objects.requireNonNull(site.origins.get(item)));
				}
			}
		}
		return new OrderPlan(boundaries, demote, checks);
	}

	/**
	 * Whether every leaf the site evaluates after a {@link CelledCall}'s application
	 * began is inert: the call site evaluates every leaf before the fused method applies
	 * anything, and a replacement a write left in the cell runs where the call applies,
	 * in the fallback, so nothing evaluated after that point may run code or read what
	 * code can change. The fallback then calls each replacement in the interpreter's
	 * order: after its arguments and every application before it, which is all the leaves
	 * between could not tell from the fused one. An inert leaf is a quiet one, so no
	 * boundary ({@link #planOrder}) ever has a celled call's application pending.
	 */
	private static boolean keepsCelledOrder(Site site, JvmLispCompiler.Ctx ctx) {
		int first = site.events.size();
		for (CelledCall call : site.celledCalls) {
			first = Math.min(first, call.bodyStart);
		}
		for (int i = first; i < site.events.size(); i++) {
			Event event = site.events.get(i);
			if (event.node() instanceof RandomLeaf || !event.applies() && !inert(event.node(), ctx)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether evaluating the leaf neither runs code nor reads what code can change: an
	 * unboxed local (never captured), or a self-evaluating form, a quoted one, a constant
	 * variable or a lexical variable no closure holds -- read where the call site
	 * evaluates it or where the interpreter does, the same value.
	 */
	private static boolean inert(Node leaf, JvmLispCompiler.Ctx ctx) {
		if (leaf instanceof RawLeaf raw) {
			return !raw.src.isField();
		}
		LispVal evaluated = evaluatedForm(leaf);
		if (evaluated == null || ArgumentOrder.isOrderIndependent(evaluated)) {
			return true;
		}
		if (!(evaluated instanceof LispSymbol sym) || !JvmArithCompiler.isQuietVariable(sym.name(), ctx)) {
			return false;
		}
		String name = sym.name();
		return ctx.locals.containsKey(name) && !ctx.boxedVars.contains(name) && !ctx.specialVars.contains(name)
				|| ctx.closRegistry.constantNames().contains(name);
	}

	/** What evaluating the leaf runs at the call site, or null when nothing does. */
	private static @Nullable LispVal evaluatedForm(Node leaf) {
		return switch (leaf) {
			case ExprLeaf l -> l.expr;
			case ArefLeaf l -> l.arrayExpr;
			case RandomLeaf l -> l.limitExpr;
			default -> null;
		};
	}

	/** The pending applications no other pending one contains. */
	private static List<Node> maximal(List<Node> pending) {
		Set<Node> inside = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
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

	private static void collectSubtree(Node node, Set<Node> out) {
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
		Set<Node> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		List<Node> nodes = new ArrayList<>();
		for (Node root : roots) {
			walkInTreeOrder(root, seen, nodes);
		}
		return nodes;
	}

	private static void walkInTreeOrder(Node node, Set<Node> seen, List<Node> out) {
		if (seen.add(node)) {
			out.add(node);
			for (Node child : children(node)) {
				walkInTreeOrder(child, seen, out);
			}
		}
	}

	/**
	 * Whether an application's signals are decided by the leaves it reads: an operation
	 * whose divisor or shift count, if it has one, is a literal or a leaf. An aref read
	 * and a draw are not.
	 */
	private static boolean guardable(Node item) {
		if (!(item instanceof OpNode op)) {
			return false;
		}
		if (LispNames.MOD.equals(op.op()) || LispNames.REM.equals(op.op()) || LispNames.ASH.equals(op.op())) {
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
					if (!leaf.trusted) {
						integers.add(node);
					}
				}
				case RawLeaf leaf -> {
					if (!leaf.trusted) {
						integers.add(node);
					}
				}
				case ArefLeaf ignored -> {
					return null;
				}
				case RandomLeaf ignored -> {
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
					boolean divides = LispNames.MOD.equals(op.op()) || LispNames.REM.equals(op.op());
					if (divides || LispNames.ASH.equals(op.op())) {
						Node operand = op.args().get(1);
						if (operand instanceof ConstLeaf c) {
							never |= divides ? c.value() == 0 : c.value() > Integer.MAX_VALUE;
						}
						else {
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
	 * Evaluates the site's leaves for its call: pushed one after the other as today when
	 * the plan has no boundary -- the emission is then what it always was -- and through
	 * temporaries otherwise, each boundary's check run before its leaf.
	 */
	private static void pushLeaves(Classified classified, boolean lineFree, JvmLispCompiler.Ctx ctx, String className) {
		List<Node> leaves = classified.site().leaves;
		Map<Node, Boundary> boundaries = classified.plan().boundaries();
		if (boundaries.isEmpty()) {
			pushLeaves(leaves, ctx, className);
		}
		else {
			for (Node leaf : leaves) {
				Boundary boundary = boundaries.get(leaf);
				if (boundary != null) {
					emitBoundary(boundary, leaves, lineFree, ctx, className);
				}
				evaluateLeaf(leaf, ctx, className);
			}
			for (Node leaf : leaves) {
				pushLeafTemps(leaf, ctx);
			}
		}
		// The storage its scope resolved for each array, after the leaves: the method
		// asks whether the pair is still the array's (Storage).
		for (Storage storage : storagesOf(leaves)) {
			ctx.body.aload(storage.longsSlot()).aload(storage.headerSlot());
		}
	}

	/** One leaf evaluated into the caller's temporaries, in its place in the order. */
	private static void evaluateLeaf(Node node, JvmLispCompiler.Ctx ctx, String className) {
		switch (node) {
			case ExprLeaf leaf -> {
				JvmExprCompiler.compileExpr(leaf.expr, ctx, className);
				leaf.callSlot = ctx.allocTemp();
				ctx.body.astore(leaf.callSlot);
			}
			case ArefLeaf leaf -> {
				JvmExprCompiler.compileExpr(leaf.arrayExpr, ctx, className);
				leaf.callSlot = ctx.allocTemp();
				ctx.body.astore(leaf.callSlot);
			}
			case RandomLeaf leaf -> {
				if (leaf.limitExpr != null) {
					JvmExprCompiler.compileExpr(leaf.limitExpr, ctx, className);
					leaf.callSlot = ctx.allocTemp();
					ctx.body.astore(leaf.callSlot);
				}
			}
			case RawLeaf leaf -> {
				leaf.callRaw = ctx.allocTemp();
				ctx.allocTemp();
				emitRawLoad(leaf.src, ctx);
				ctx.body.lstore(leaf.callRaw);
				if (!leaf.src.isExact()) {
					leaf.callShadow = ctx.allocTemp();
					emitShadowLoad(leaf.src, ctx);
					ctx.body.astore(leaf.callShadow);
					leaf.callFlag = ctx.allocTemp();
					emitFlagLoad(leaf.src, ctx);
					ctx.body.istore(leaf.callFlag);
				}
			}
			default -> throw new IllegalStateException("not a registered leaf: " + node);
		}
	}

	/** A leaf's temporaries as the fused method's (or a probe's) arguments. */
	private static void pushLeafTemps(Node node, JvmLispCompiler.Ctx ctx) {
		switch (node) {
			case ExprLeaf leaf -> ctx.body.aload(leaf.callSlot);
			case ArefLeaf leaf -> ctx.body.aload(leaf.callSlot);
			case RandomLeaf leaf -> {
				if (leaf.limitExpr != null) {
					ctx.body.aload(leaf.callSlot);
				}
			}
			case RawLeaf leaf -> {
				ctx.body.lload(leaf.callRaw);
				if (!leaf.src.isExact()) {
					ctx.body.aload(leaf.callShadow).iload(leaf.callFlag);
				}
			}
			default -> throw new IllegalStateException("not a registered leaf: " + node);
		}
	}

	/** The boundary's check, and the probe call it falls into when the check fails. */
	private static void emitBoundary(Boundary boundary, List<Node> siteLeaves, boolean lineFree,
			JvmLispCompiler.Ctx ctx, String className) {
		MethodCode.Label checked = ctx.body.newLabel();
		if (!(boundary.guard() instanceof PendingGuard pending && pending.never())) {
			MethodCode.Label fails = ctx.body.newLabel();
			emitGuard(boundary.guard(), fails, ctx, className);
			ctx.body.goto_(checked);
			ctx.body.labelBinding(fails);
		}
		Probe probe = probeFor(boundary.probeRoots(), siteLeaves, lineFree, ctx);
		for (Node leaf : probe.leaves()) {
			pushLeafTemps(leaf, ctx);
		}
		ctx.body.invokestatic(probe.ref());
		ctx.body.labelBinding(checked);
	}

	private static void emitGuard(Guard guard, MethodCode.Label fails, JvmLispCompiler.Ctx ctx, String className) {
		switch (guard) {
			case PendingGuard pending -> {
				for (Node leaf : pending.integers()) {
					emitIsLong(leaf, fails, ctx);
				}
				for (Node leaf : pending.nonZero()) {
					emitLongValue(leaf, ctx);
					ctx.body.lconst_0().lcmp().ifeq(fails);
				}
				for (Node leaf : pending.counts()) {
					emitLongValue(leaf, ctx);
					JvmEmitHelper.emitRawLong(Integer.MAX_VALUE, ctx);
					ctx.body.lcmp().ifgt(fails);
				}
			}
			case LeafGuard leafGuard -> {
				for (String name : leafGuard.variables()) {
					RawLocal raw = resolveRaw(name, ctx);
					if (raw != null && raw.isExact()) {
						// Always a Long.
						continue;
					}
					if (raw != null) {
						MethodCode.Label isLong = ctx.body.newLabel();
						emitFlagLoad(raw, ctx);
						ctx.body.ifne(isLong);
						emitShadowLoad(raw, ctx);
						ctx.body.instanceOf(ctx.longClass).ifeq(fails);
						ctx.body.labelBinding(isLong);
					}
					else {
						JvmExprCompiler.compileSymbolRef(new LispSymbol(name), ctx);
						ctx.body.instanceOf(ctx.longClass).ifeq(fails);
					}
				}
			}
		}
	}

	/**
	 * Branches to {@code fails} unless the leaf's value, as evaluated, is a {@code Long}.
	 */
	private static void emitIsLong(Node node, MethodCode.Label fails, JvmLispCompiler.Ctx ctx) {
		if (node instanceof RawLeaf leaf && leaf.src.isExact()) {
			return;
		}
		if (node instanceof RawLeaf leaf) {
			MethodCode.Label isLong = ctx.body.newLabel();
			ctx.body.iload(leaf.callFlag).ifne(isLong);
			ctx.body.aload(leaf.callShadow).instanceOf(ctx.longClass).ifeq(fails);
			ctx.body.labelBinding(isLong);
			return;
		}
		ctx.body.aload(((ExprLeaf) node).callSlot).instanceOf(ctx.longClass).ifeq(fails);
	}

	/** The raw {@code long} of a leaf {@link #emitIsLong} has passed. */
	private static void emitLongValue(Node node, JvmLispCompiler.Ctx ctx) {
		if (node instanceof RawLeaf leaf && leaf.src.isExact()) {
			ctx.body.lload(leaf.callRaw);
			return;
		}
		if (node instanceof RawLeaf leaf) {
			MethodCode.Label boxed = ctx.body.newLabel();
			MethodCode.Label done = ctx.body.newLabel();
			ctx.body.iload(leaf.callFlag).ifeq(boxed);
			ctx.body.lload(leaf.callRaw).goto_(done);
			ctx.body.labelBinding(boxed);
			ctx.body.aload(leaf.callShadow);
			JvmEmitHelper.unboxLong(ctx);
			ctx.body.labelBinding(done);
			return;
		}
		ctx.body.aload(((ExprLeaf) node).callSlot);
		JvmEmitHelper.unboxLong(ctx);
	}

	/** A probe's method, and the site's leaves it takes, in its parameter order. */
	private record Probe(MethodRefEntry ref, List<Node> leaves) {
	}

	/**
	 * The probe applying {@code roots} through the generic helpers, minting it once per
	 * structure as {@link #methodFor} mints a fused method: {@code _fxp$N}, void, over
	 * the leaves the roots read, in the site's order.
	 */
	private static Probe probeFor(List<Node> roots, List<Node> siteLeaves, boolean lineFree, JvmLispCompiler.Ctx ctx) {
		List<Node> applied = lineFree ? roots.stream().map(JvmIntFusionCompiler::withoutSites).toList() : roots;
		Set<Node> reads = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (Node root : applied) {
			collectSubtree(root, reads);
		}
		List<Node> leaves = new ArrayList<>();
		for (Node leaf : siteLeaves) {
			if (reads.contains(leaf)) {
				leaves.add(leaf);
			}
		}
		State state = java.util.Objects.requireNonNull(ctx.fusedState);
		StringBuilder desc = new StringBuilder("(");
		for (Node leaf : leaves) {
			desc.append(leaf instanceof RawLeaf raw ? rawLeafDescriptor(raw) : "Ljava/lang/Object;");
		}
		desc.append(")V");
		StringBuilder key = new StringBuilder("probe|").append(desc);
		for (Node root : applied) {
			key.append('|');
			appendKey(root, leaves, new java.util.IdentityHashMap<>(), key);
		}
		MethodRefEntry existing = state.byKey.get(key.toString());
		if (existing != null) {
			return new Probe(existing, leaves);
		}
		Utf8Entry nameUtf8 = ctx.cp.utf8Entry("_fxp$" + state.nextProbeId++);
		Utf8Entry descUtf8 = ctx.cp.utf8Entry(desc.toString());
		MethodRefEntry ref = ctx.cp.methodRef(ctx.cp.classEntry(state.className), nameUtf8, descUtf8);
		state.byKey.put(key.toString(), ref);
		state.pending
			.add(new Pending(ref, nameUtf8, descUtf8, new OpNode(PROBE_ROOT, applied, 0), leaves, PROBE, false, false));
		return new Probe(ref, leaves);
	}

	/**
	 * A probe's body: each of its applications through the generic helpers, under its own
	 * operator and site, its value dropped. One that signals signals here, before the
	 * caller evaluates the leaf the probe stands in front of.
	 */
	private static void emitProbeBody(Pending pending, JvmLispCompiler.Ctx ctx, String className) {
		int slot = assignParameters(pending.leaves());
		ctx.nextLocal = slot;
		ctx.maxLocals = Math.max(ctx.maxLocals, slot);
		for (Node root : ((OpNode) pending.root()).args()) {
			emitFallback(root, ctx, className);
			ctx.body.pop();
		}
		ctx.body.return_();
	}

	// ------------------------------------------------------------- method body pass

	/**
	 * A fallback of at most this many bytecodes stays in its fused method; a longer one
	 * is a method of its own the bail calls. HotSpot's C2 inlines a method this small
	 * wherever it is called ({@code MaxInlineSize}), so outlining one would move nothing
	 * out of the compiled fast path.
	 */
	private static final int FALLBACK_INLINE_LIMIT = 35;

	/**
	 * One method of the fused pass: a pending site's own, or the fallback its bail calls.
	 */
	record Emitted(JvmLispCompiler.Ctx ctx, Utf8Entry nameUtf8, Utf8Entry descUtf8) {
	}

	/**
	 * Emits one pending fused method (the compiler's fused pass, after every program body
	 * is compiled): guards + unboxes each leaf once, the raw fast path -- under an
	 * {@code ArithmeticException} region whose handler is the bail where one of its
	 * operations can throw -- and the generic-helper fallback. A fallback past
	 * {@link #FALLBACK_INLINE_LIMIT} is the method {@code _fxb$N} the bail calls with the
	 * fused method's own arguments: the fused method is then the fast path alone, and a
	 * bail the JIT has seen once compiles as that one call
	 * ({@code .kb/jvm-int-fusion.md}, "The fallback is a method of its own").
	 * @param pending the method to emit
	 * @param fresh makes the context of one method
	 * @param className the class being generated
	 * @return the fused method, then its fallback when it has one of its own
	 */
	static List<Emitted> emitMethods(Pending pending, java.util.function.Supplier<JvmLispCompiler.Ctx> fresh,
			String className) {
		JvmLispCompiler.Ctx ctx = fresh.get();
		Emitted fused = new Emitted(ctx, pending.nameUtf8(), pending.descUtf8());
		if (pending.isProbe()) {
			emitProbeBody(pending, ctx, className);
			return List.of(fused);
		}
		if (!canBail(pending)) {
			emitMethodBody(pending, ctx, className, null);
			return List.of(fused);
		}
		// The fallback first, as the method it would be: its size decides where it goes.
		JvmLispCompiler.Ctx fallback = fresh.get();
		// The fallback takes the leaves alone: it asks the generic helpers, not a
		// storage.
		StringBuilder desc = new StringBuilder(pending.descUtf8().stringValue());
		int storageParams = STORAGE_PARAMS.length() * storagesOf(pending.leaves()).size();
		desc.delete(desc.indexOf(")") - storageParams, desc.indexOf(")"));
		int slot = assignParameters(pending.leaves());
		for (Node leaf : pending.leaves()) {
			// A draw is the prologue's (RandomLeaf): the fallback takes what it decided.
			if (leaf instanceof RandomLeaf l) {
				l.longSlot = slot;
				slot += 2;
				if (l.limitExpr != null) {
					l.flagSlot = slot++;
					l.boxSlot = slot++;
				}
				desc.insert(desc.indexOf(")"), l.limitExpr == null ? "J" : "JILjava/lang/Object;");
			}
		}
		fallback.nextLocal = slot;
		fallback.maxLocals = Math.max(fallback.maxLocals, slot);
		emitFallbackBody(pending, fallback, className);
		boolean inPlace = fallback.body.size() <= FALLBACK_INLINE_LIMIT;
		String number = pending.nameUtf8().stringValue().substring("_fx$".length());
		List<Emitted> emitted = new ArrayList<>(List.of(fused));
		MethodRefEntry fallbackRef = null;
		if (!inPlace) {
			Utf8Entry nameUtf8 = ctx.cp.utf8Entry("_fxb$" + number);
			Utf8Entry descUtf8 = ctx.cp.utf8Entry(desc.toString());
			fallbackRef = ctx.cp.methodRef(ctx.cp.classEntry(className), nameUtf8, descUtf8);
			emitted.add(new Emitted(fallback, nameUtf8, descUtf8));
		}
		if (inPlace) {
			forgetFallback(pending.root());
		}
		emitMethodBody(pending, ctx, className, fallbackRef);
		return emitted;
	}

	/**
	 * Clears what one emission of the fallback left on the tree
	 * ({@link #countFallbackUses}, {@link CelledCall#fallbackSlot}), for the next.
	 */
	private static void forgetFallback(Node node) {
		switch (node) {
			case CelledCall call -> {
				call.fallbackUses = 0;
				call.fallbackSlot = -1;
				for (Node arg : call.args) {
					forgetFallback(arg);
				}
			}
			case OpNode op -> {
				for (Node arg : op.args()) {
					forgetFallback(arg);
				}
			}
			case ArefLeaf leaf -> forgetFallback(java.util.Objects.requireNonNull(leaf.indexNode));
			default -> {
			}
		}
	}

	/**
	 * The fused method's body; its bail runs the fallback in place, or calls
	 * {@code outlined} when the fallback is that method.
	 */
	private static void emitMethodBody(Pending pending, JvmLispCompiler.Ctx ctx, String className,
			@Nullable MethodRefEntry outlined) {
		State state = java.util.Objects.requireNonNull(ctx.fusedState);
		int slot = assignParameters(pending.leaves());
		List<Storage> storages = storagesOf(pending.leaves());
		int storageBase = slot;
		slot += 2 * storages.size();
		ctx.nextLocal = slot;
		ctx.maxLocals = Math.max(ctx.maxLocals, slot);
		// Each storage its caller resolved is asked once, of its first leaf's array,
		// whether that array's list still holds its header; nothing the fast path runs
		// replaces one, so the answer holds for every access below. Otherwise the long[]
		// is the one the list names now.
		for (int i = 0; i < storages.size(); i++) {
			int longs = storageBase + 2 * i;
			int array = -1;
			for (Node leaf : pending.leaves()) {
				if (leaf instanceof ArefLeaf l && storages.get(i).equals(l.storage)) {
					l.storageParam = longs;
					array = array < 0 ? l.arrParam : array;
				}
			}
			ctx.body.aload(array).aload(longs + 1).aload(longs);
			ctx.body.invokestatic(takesWords(pinOf(storages.get(i), pending.leaves()), ctx) ? freshWordsRef(ctx, state)
					: freshRef(ctx, state))
				.astore(longs);
		}
		MethodCode.Label bails = ctx.body.newLabel();
		ClassEntry longArrayClass = ctx.cp.classEntry("[J");
		// Every random leaf draws ONCE, here, before any guard and without any bail of
		// its own: a leaf whose limit is not a Long takes its draw through _random and
		// raises the shared bail flag instead of jumping, so no draw can be skipped and
		// the fallback never draws (it must not -- it re-emits, and a substituted
		// parameter used twice re-emits twice). One test of the flag after the draws
		// is the bail.
		int bailFlag = -1;
		int limitScratch = -1;
		for (Node leaf : pending.leaves()) {
			if (leaf instanceof RandomLeaf l && l.limitExpr != null) {
				// One shared scratch pair for every non-literal limit: each draw
				// unboxes into it and reads it back immediately.
				limitScratch = ctx.allocTemp();
				ctx.allocTemp();
				bailFlag = ctx.allocTemp();
				ctx.body.iconst_0().istore(bailFlag);
				break;
			}
		}
		for (Node leaf : pending.leaves()) {
			if (leaf instanceof RandomLeaf l) {
				l.longSlot = ctx.allocTemp();
				ctx.allocTemp();
				if (l.limitExpr != null) {
					l.flagSlot = ctx.allocTemp();
					l.boxSlot = ctx.allocTemp();
				}
				// ctx.operator names the wrapper this numOp call resolves to: the
				// fusion planner reaches this leaf structurally, never
				// through JvmExprCompiler.compileCons's own (random ...) dispatch, so
				// nothing else sets it to RANDOM here.
				String outerOperator = ctx.operator;
				ctx.operator = LispNames.RANDOM;
				try {
					emitRandomDraw(l, ctx, ctx.numOp(JvmNumericRuntimeBuilder.RANDOM), limitScratch, bailFlag);
				}
				finally {
					ctx.operator = outerOperator;
				}
			}
		}
		if (bailFlag >= 0) {
			ctx.body.iload(bailFlag).ifne(bails);
		}
		emitCellChecks(pending.root(), ctx, bails);
		// One storage serves every leaf naming its variable, read once per leaf: one
		// array, unless a leaf between two of them assigned the variable -- a subscript
		// may -- which bails.
		for (Storage storage : storages) {
			ArefLeaf first = null;
			for (Node leaf : pending.leaves()) {
				if (leaf instanceof ArefLeaf l && storage.equals(l.storage)) {
					if (first == null) {
						first = l;
					}
					else {
						ctx.body.aload(first.arrParam).aload(l.arrParam).if_acmpne(bails);
					}
				}
			}
		}
		for (Node leaf : pending.leaves()) {
			switch (leaf) {
				case ExprLeaf l -> {
					if (!l.trusted) {
						ctx.body.aload(l.paramSlot).instanceOf(ctx.longClass).ifeq(bails);
					}
					else {
						emitTrustedCheck(l.paramSlot, ctx);
					}
					ctx.body.aload(l.paramSlot);
					JvmEmitHelper.unboxLong(ctx);
					l.longSlot = ctx.allocTemp();
					ctx.allocTemp();
					ctx.body.lstore(l.longSlot);
				}
				case RawLeaf l when l.src.isExact() -> l.longSlot = l.rawParam;
				case RawLeaf l -> {
					// Flag set: the raw param already holds the value. A Long shadow:
					// unbox into the raw param's slot (same numeric). Anything else:
					// bail.
					ctx.body.iload(l.flagParam);
					MethodCode.Label isRaw = ctx.body.newLabel();
					ctx.body.ifne(isRaw);
					if (!l.trusted) {
						ctx.body.aload(l.shadowParam).instanceOf(ctx.longClass).ifeq(bails);
					}
					else {
						emitTrustedCheck(l.shadowParam, ctx);
					}
					ctx.body.aload(l.shadowParam);
					JvmEmitHelper.unboxLong(ctx);
					ctx.body.lstore(l.rawParam);
					ctx.body.labelBinding(isRaw);
					l.longSlot = l.rawParam;
				}
				case ArefLeaf ignored -> {
					// Read in a later pass: the index resolves through another leaf's
					// slot, which this pass is still filling.
				}
				case RandomLeaf ignored -> {
					// Drawn above, before the guards.
				}
				default -> throw new IllegalStateException("not a registered leaf: " + leaf);
			}
		}
		// The fast path, protected: an ArithmeticException (Math.*Exact overflow,
		// _fxAsh, a zero divisor) discards the partial operand stack and lands in the
		// bail, whose fallback recomputes generically -- including the generic error
		// shape for the zero divisor. A computed aref index is part of it: the region
		// then opens before the reads.
		MethodCode.Label tryStart = null;
		ArefScratch arefScratch = null;
		java.util.Set<Node> read = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (Node leaf : pending.leaves()) {
			if (leaf instanceof ArefLeaf l) {
				if (arefScratch == null) {
					if (pending.leaves().stream().anyMatch(JvmIntFusionCompiler::computesIndex)) {
						tryStart = ctx.body.newBoundLabel();
					}
					arefScratch = new ArefScratch(ctx.allocTemp(), ctx.allocTemp(), ctx.allocTemp());
				}
				emitArefReads(l, read, ctx, state, bails, longArrayClass, arefScratch);
			}
		}
		if (tryStart == null) {
			tryStart = ctx.body.newBoundLabel();
		}
		if (pending.isCompare()) {
			OpNode root = (OpNode) pending.root();
			emitFast(root.args().get(0), ctx, state);
			emitFast(root.args().get(1), ctx, state);
			ctx.body.lcmp();
			emitCompareResult(branchForMask(pending.cmpMask()), ctx);
		}
		else if (pending.isStore()) {
			emitFastStore(pending, ctx, state, bails, longArrayClass, java.util.Objects.requireNonNull(arefScratch));
		}
		else {
			emitFast(pending.root(), ctx, state);
			if (!pending.rawReturn()) {
				JvmEmitHelper.boxLong(ctx);
			}
			if (pending.clearsChannel() && ctx.mvChannel != null) {
				ctx.mvChannel.emitClear(ctx);
			}
			if (pending.rawReturn()) {
				ctx.body.lreturn();
			}
			else {
				ctx.body.areturn();
			}
		}
		MethodCode.Label tryEnd = ctx.body.newBoundLabel();
		if (!canBail(pending)) {
			// Nothing above can leave the fast path but a trusted leaf's failed cast,
			// which is an error, not a bail: no fallback, no handler.
			return;
		}
		// The IEEE double fast path: the same tree over leaves that are all Doubles,
		// tried when the Long guards fail. It sits OUTSIDE the checked region -- an
		// overflow means the exact integer result did not fit, which the fallback owns,
		// not the doubles. A method answering a declared local's raw long has none: a
		// Double is the false declaration the fallback's cast reports.
		MethodCode.Label fallbackBails = bails;
		if (!pending.rawReturn() && !pending.isStore() && doubleEligible(pending.root(), pending.leaves())
				&& ctx.nextLocal + 2 * pending.leaves().size() <= 250) {
			ctx.body.labelBinding(bails);
			MethodCode.Label doubleBails = ctx.body.newLabel();
			emitDoubleGuards(pending.leaves(), ctx, doubleBails);
			if (pending.isCompare()) {
				OpNode root = (OpNode) pending.root();
				emitFastDouble(root.args().get(0), ctx);
				emitFastDouble(root.args().get(1), ctx);
				Opcode branchOpcode = branchForMask(pending.cmpMask());
				// javac's NaN rule, which is exactly the bitmask _cmpb answers: DCMPG
				// for < and <= (unordered falls out as +1, failing IFLT/IFLE), DCMPL
				// for the rest (unordered falls out as -1, failing IFEQ/IFGT/IFGE).
				if (branchOpcode == Opcode.IFLT || branchOpcode == Opcode.IFLE) {
					ctx.body.dcmpg();
				}
				else {
					ctx.body.dcmpl();
				}
				emitCompareResult(branchOpcode, ctx);
			}
			else {
				emitFastDouble(pending.root(), ctx);
				JvmEmitHelper.boxDouble(ctx);
				ctx.body.areturn();
			}
			fallbackBails = doubleBails;
		}
		emitBailAndFallback(pending, ctx, fallbackBails, tryStart, tryEnd, className, outlined);
	}

	/**
	 * A trusted leaf's check: anything but a {@code Long} fails the cast, an error
	 * ({@code .kb/declarations-type-checks.md}, "The false-declaration policy"), never a
	 * bail. The cast stands behind its own {@code instanceof}: under the Graal JIT a bare
	 * {@code checkcast} in a fused method made the sieve of {@code Sieve} run 0.8 s ->
	 * 1.5 s, the branch the profile never takes back to 0.8 (C2 is indifferent, 1.4 s).
	 */
	private static void emitTrustedCheck(int slot, JvmLispCompiler.Ctx ctx) {
		MethodCode.Label isLong = ctx.body.newLabel();
		ctx.body.aload(slot).instanceOf(ctx.longClass).ifne(isLong);
		ctx.body.aload(slot).checkcast(ctx.longClass).pop();
		ctx.body.labelBinding(isLong);
	}

	/**
	 * Bails to the fallback when a write filled the cell of a name the tree substituted,
	 * once per name: the fallback then calls through the cell. Nothing the fast path runs
	 * can write one, so a check up front holds for the whole tree.
	 */
	private static void emitCellChecks(Node root, JvmLispCompiler.Ctx ctx, MethodCode.Label bails) {
		Set<FieldRefEntry> checked = new java.util.LinkedHashSet<>();
		for (Node node : inTreeOrder(List.of(root))) {
			if (node instanceof CelledCall call && checked.add(call.cell().field())) {
				ctx.body.getstatic(call.cell().field());
				ctx.body.ifnonnull(bails);
			}
		}
	}

	/** Parameter slots in leaf order; answers the first free slot. */
	private static int assignParameters(List<Node> leaves) {
		int slot = 0;
		for (Node leaf : leaves) {
			switch (leaf) {
				case ExprLeaf l -> l.paramSlot = slot++;
				case ArefLeaf l -> l.arrParam = slot++;
				case RandomLeaf l -> {
					if (l.limitExpr != null) {
						l.limitParam = slot++;
					}
				}
				case RawLeaf l -> {
					l.rawParam = slot;
					slot += 2;
					if (!l.src.isExact()) {
						l.shadowParam = slot++;
						l.flagParam = slot++;
					}
				}
				default -> throw new IllegalStateException("not a registered leaf: " + leaf);
			}
		}
		return slot;
	}

	/**
	 * The prologue's {@code random} draw -- exactly one per leaf, on every path. A
	 * {@code Long} limit (and a literal one, which needs no argument at all) computes the
	 * same expression {@code _random} evaluates for it,
	 * {@code (long) (ThreadLocalRandom.current().nextDouble() * limit)}, straight into a
	 * raw slot, with the box on both ends gone -- unless it is non-positive, which
	 * {@code _random} rejects too: that joins the not-a-Long case below instead of
	 * drawing. Any other limit (a float reaching {@code random} through a variable) takes
	 * its ONE draw from {@code _random} into the boxed slot and raises the bail flag, so
	 * the tree falls back with the value already drawn -- or, for a rejected limit, with
	 * {@code _random}'s throw instead.
	 */
	private static void emitRandomDraw(RandomLeaf leaf, JvmLispCompiler.Ctx ctx, MethodRefEntry randomHelper,
			int limitScratch, int bailFlag) {
		if (leaf.limitExpr == null) {
			emitDrawTimesDouble(ctx, -1, leaf.limitConst);
			ctx.body.lstore(leaf.longSlot);
			return;
		}
		ctx.body.aload(leaf.limitParam).instanceOf(ctx.longClass);
		MethodCode.Label notLong = ctx.body.newLabel();
		ctx.body.ifeq(notLong);
		ctx.body.aload(leaf.limitParam);
		JvmEmitHelper.unboxLong(ctx);
		ctx.body.lstore(limitScratch);
		// A non-positive Long limit is _random's domain violation too: join
		// the not-a-Long trampoline below instead of drawing, so the boxed helper call
		// throws (its own check runs before any draw, so this never draws twice).
		ctx.body.lload(limitScratch).lconst_0().lcmp();
		MethodCode.Label notPositive = ctx.body.newLabel();
		ctx.body.ifle(notPositive);
		emitDrawTimesDouble(ctx, limitScratch, 0);
		ctx.body.lstore(leaf.longSlot).iconst_1().istore(leaf.flagSlot).aconst_null();
		ctx.body.astore(leaf.boxSlot);
		MethodCode.Label drawn = ctx.body.newLabel();
		ctx.body.goto_(drawn);
		ctx.body.labelBinding(notLong);
		ctx.body.labelBinding(notPositive);
		// _random may reject the limit: its throw reports the random form, whatever line
		// the tree around it started on.
		int outerSite = ctx.siteCurrent;
		ctx.restoreSite(leaf.site);
		ctx.body.aload(leaf.limitParam).invokestatic(randomHelper);
		ctx.restoreSite(outerSite);
		ctx.body.astore(leaf.boxSlot);
		JvmEmitHelper.emitRawLong(0, ctx);
		ctx.body.lstore(leaf.longSlot).iconst_0().istore(leaf.flagSlot).iconst_1().istore(bailFlag);
		ctx.body.labelBinding(drawn);
	}

	/**
	 * {@code (long) (ThreadLocalRandom.current().nextDouble() * limit)} -- {@code
	 * _random}'s own Long-limit expression, over a raw slot or a constant.
	 */
	private static void emitDrawTimesDouble(JvmLispCompiler.Ctx ctx, int limitSlot, long limitConst) {
		ctx.body.invokestatic(ctx.mathOp(JvmMathFnCompiler.TLR_CURRENT));
		ctx.body.invokevirtual(ctx.mathOp(JvmMathFnCompiler.TLR_NEXT_DOUBLE));
		if (limitSlot >= 0) {
			ctx.body.lload(limitSlot).l2d();
		}
		else {
			JvmEmitHelper.emitRawDouble(limitConst, ctx);
		}
		ctx.body.dmul().d2l();
	}

	/** Whether the leaf is an aref read whose index the prologue computes. */
	private static boolean computesIndex(Node leaf) {
		return leaf instanceof ArefLeaf l && (l.indexNode instanceof OpNode || l.indexNode instanceof CelledCall);
	}

	/**
	 * Reads the aref leaves under {@code node} in the order their values are needed: an
	 * aref in another's index is read before the read that indexes with it.
	 */
	private static void emitArefReads(Node node, java.util.Set<Node> read, JvmLispCompiler.Ctx ctx, State state,
			MethodCode.Label bails, ClassEntry longArrayClass, ArefScratch scratch) {
		switch (node) {
			case OpNode op -> {
				for (Node arg : op.args()) {
					emitArefReads(arg, read, ctx, state, bails, longArrayClass, scratch);
				}
			}
			case ArefLeaf leaf -> {
				if (read.add(leaf)) {
					emitArefReads(java.util.Objects.requireNonNull(leaf.indexNode), read, ctx, state, bails,
							longArrayClass, scratch);
					emitArefRead(leaf, ctx, state, bails, longArrayClass, scratch);
				}
			}
			case CelledCall call -> emitArefReads(call.body, read, ctx, state, bails, longArrayClass, scratch);
			default -> {
			}
		}
	}

	/**
	 * The prologue's raw rank-1 aref read, over whichever packed representation the
	 * program can hold: the bare {@code long[]} packed integer vector (elements from slot
	 * 1, past the width header) and the general array's length-6 header over a flat
	 * {@code long[]} (elements from slot 0, {@code Long.MIN_VALUE} for nil). Every other
	 * shape -- a string, a boxed general array, a displaced array, a character vector, an
	 * out-of-range index, a nil element -- bails into the same {@code _aref1} the unfused
	 * emission would have called.
	 */
	private static void emitArefRead(ArefLeaf leaf, JvmLispCompiler.Ctx ctx, State state, MethodCode.Label bails,
			ClassEntry longArrayClass, ArefScratch scratch) {
		// idx = (int) <index>, an index past the int range bailing: _aref1 checks the
		// whole value against the bound, so no truncation may read an element. A store's
		// index stays in a slot of its own until the value is computed, its reads
		// reusing the scratch.
		if (leaf.store) {
			leaf.storeIndexSlot = ctx.allocTemp();
		}
		int idxSlot = leaf.store ? leaf.storeIndexSlot : scratch.idxSlot();
		Node index = java.util.Objects.requireNonNull(leaf.indexNode);
		if (index instanceof ConstLeaf c) {
			if (c.value() != (int) c.value()) {
				ctx.body.goto_(bails);
			}
			JvmEmitHelper.emitIntConst(ctx, (int) c.value());
			ctx.body.istore(idxSlot);
		}
		else if (index instanceof OpNode || index instanceof CelledCall) {
			// Computed raw, inside the checked region: an overflow bails like the
			// tree's own.
			emitFast(index, ctx, state);
			ctx.body.dup2().l2i().istore(idxSlot);
			ctx.body.iload(idxSlot).i2l().lcmp().ifne(bails);
		}
		else {
			emitLongLoad(rawSlotOf(index), ctx);
			ctx.body.l2i().istore(idxSlot);
			emitLongLoad(rawSlotOf(index), ctx);
			ctx.body.iload(idxSlot).i2l().lcmp().ifne(bails);
		}
		if (leaf.store) {
			return;
		}
		leaf.longSlot = ctx.allocTemp();
		ctx.allocTemp();
		if (leaf.pin != null) {
			emitPinnedRead(leaf, idxSlot, ctx, state, bails, longArrayClass, scratch);
			return;
		}
		MethodCode.Label done = ctx.body.newLabel();
		if (ctx.usesIntArray) {
			// An (unsigned-byte 8) vector, the bare byte[]: element b[idx] & 0xFF.
			ClassEntry byteArrayClass = ctx.cp.classEntry("[B");
			MethodCode.Label notOctets = ctx.body.newLabel();
			ctx.body.aload(leaf.arrParam).instanceOf(byteArrayClass).ifeq(notOctets);
			ctx.body.iload(idxSlot).iflt(bails);
			ctx.body.iload(idxSlot).aload(leaf.arrParam).checkcast(byteArrayClass);
			ctx.body.arraylength().if_icmpge(bails);
			ctx.body.aload(leaf.arrParam).checkcast(byteArrayClass);
			ctx.body.iload(idxSlot).baload().loadConstant(0xFF).iand().i2l();
			ctx.body.lstore(leaf.longSlot).goto_(done);
			ctx.body.labelBinding(notOctets);
			ctx.body.aload(leaf.arrParam).instanceOf(longArrayClass);
			MethodCode.Label notPackedVector = ctx.body.newLabel();
			ctx.body.ifeq(notPackedVector);
			ctx.body.iload(idxSlot).iflt(bails);
			ctx.body.iload(idxSlot).aload(leaf.arrParam).checkcast(longArrayClass);
			ctx.body.arraylength().iconst_1().isub().if_icmpge(bails);
			ctx.body.aload(leaf.arrParam).checkcast(longArrayClass).iconst_1();
			ctx.body.iload(idxSlot).iadd().laload().lstore(leaf.longSlot).goto_(done);
			ctx.body.labelBinding(notPackedVector);
		}
		if (ctx.usesArrays) {
			ClassEntry arrayListClass = ctx.cp.classEntry("java/util/ArrayList");
			ClassEntry objectArrayClass = ctx.cp.classEntry("[Ljava/lang/Object;");
			MethodRefEntry alSize = ctx.cp.methodRef(arrayListClass, "size", "()I");
			MethodRefEntry alGet = ctx.cp.methodRef(arrayListClass, "get", "(I)Ljava/lang/Object;");
			int headerSlot = scratch.headerSlot();
			int dataSlot = scratch.dataSlot();
			ctx.body.aload(leaf.arrParam).instanceOf(arrayListClass).ifeq(bails);
			// The same "is this an array?" shape test _arrayp makes, so get(0) on an
			// ArrayList that is not one cannot throw past the bail.
			ctx.body.aload(leaf.arrParam).checkcast(arrayListClass);
			ctx.body.invokevirtual(alSize).ifeq(bails);
			ctx.body.aload(leaf.arrParam).checkcast(arrayListClass).iconst_0();
			ctx.body.invokevirtual(alGet).astore(headerSlot).aload(headerSlot);
			ctx.body.instanceOf(objectArrayClass).ifeq(bails);
			// Header length 6 IS the packed shape: 4 is a character vector, 5 a
			// displaced array, 3 the boxed general array -- all of them _aref1's.
			ctx.body.aload(headerSlot).checkcast(objectArrayClass).arraylength();
			JvmEmitHelper.emitIntConst(ctx, 6);
			ctx.body.if_icmpne(bails);
			// The packed shape holds every rank: only a rank-1 array's flat storage is
			// its elements, so any other dims (slot 0) bails to the fallback's rank
			// check.
			ctx.body.aload(headerSlot).checkcast(objectArrayClass).iconst_0().aaload();
			ctx.body.checkcast(objectArrayClass).arraylength().iconst_1().if_icmpne(bails);
			ctx.body.aload(headerSlot).checkcast(objectArrayClass).iconst_5().aaload();
			ctx.body.checkcast(longArrayClass).astore(dataSlot).iload(idxSlot).iflt(bails);
			ctx.body.iload(idxSlot).aload(dataSlot).arraylength().if_icmpge(bails);
			ctx.body.aload(dataSlot).iload(idxSlot).laload().lstore(leaf.longSlot);
			// Long.MIN_VALUE may be nil's word: the fallback reads what it stands for.
			ctx.body.lload(leaf.longSlot);
			JvmEmitHelper.emitRawLong(JvmArrayRuntimeBuilder.NIL_SENTINEL, ctx);
			ctx.body.lcmp().ifeq(bails);
		}
		else {
			ctx.body.goto_(bails);
		}
		ctx.body.labelBinding(done);
	}

	/**
	 * A read of an array a declaration pins ({@link ArefLeaf#pin}): the one arm of its
	 * representation, every other value bailing as an unpinned read's other shapes do --
	 * {@code nil}, an index out of range, and the value a false declaration names. The
	 * elements of an {@code (unsigned-byte 16)} and an {@code (unsigned-byte 32)} vector
	 * are read alike, stored masked. A general array's element is
	 * {@link #buildElement}'s, from the packed shape or the boxed one.
	 */
	private static void emitPinnedRead(ArefLeaf leaf, int idxSlot, JvmLispCompiler.Ctx ctx, State state,
			MethodCode.Label bails, ClassEntry longArrayClass, ArefScratch scratch) {
		switch (java.util.Objects.requireNonNull(leaf.pin).kind()) {
			case U8 -> {
				int octets = emitPackedVector(leaf.arrParam, idxSlot, ctx, bails, ctx.cp.classEntry("[B"),
						scratch.headerSlot(), 0);
				ctx.body.aload(octets).iload(idxSlot).baload();
				JvmEmitHelper.emitIntConst(ctx, 0xFF);
				ctx.body.iand().i2l().lstore(leaf.longSlot);
			}
			case U16, U32 -> {
				int longs = emitPackedVector(leaf.arrParam, idxSlot, ctx, bails, longArrayClass, scratch.dataSlot(), 1);
				ctx.body.aload(longs).iload(idxSlot).iconst_1().iadd().laload().lstore(leaf.longSlot);
			}
			default -> {
				// The packed shape inline, its element read raw; any other shape through
				// _fxElt, out of line so that its profile is the other shapes' alone.
				// Long.MIN_VALUE is the helper's "no integer here" and the packed shape's
				// nil where its list holds more than its header, so a read of it bails.
				// An array declared to hold that integer takes the packed shape only of a
				// list holding nothing but its header (_fxWords), which holds no nil:
				// each word is then the integer it is, and nothing is asked of it.
				MethodCode.Label boxed = ctx.body.newLabel();
				MethodCode.Label read = ctx.body.newLabel();
				boolean words = takesWords(leaf.pin, ctx);
				int data = leaf.storage != null ? leaf.storageParam : scratch.dataSlot();
				if (leaf.storage == null) {
					ctx.body.aload(leaf.arrParam);
					ctx.body.invokestatic(words ? wordsRef(ctx, state) : longsRef(ctx, state)).astore(data);
				}
				ctx.body.aload(data).ifnull(boxed);
				emitBound(idxSlot, data, 0, ctx, bails);
				ctx.body.aload(data).iload(idxSlot).laload();
				if (words) {
					ctx.body.lstore(leaf.longSlot).goto_(read);
				}
				else {
					ctx.body.goto_(read);
				}
				ctx.body.labelBinding(boxed);
				ctx.body.aload(leaf.arrParam).iload(idxSlot).invokestatic(elementRef(ctx, state));
				if (words) {
					ctx.body.lstore(leaf.longSlot);
					emitNilBail(leaf.longSlot, ctx, bails);
					ctx.body.labelBinding(read);
				}
				else {
					ctx.body.labelBinding(read);
					ctx.body.lstore(leaf.longSlot);
					emitNilBail(leaf.longSlot, ctx, bails);
				}
			}
		}
	}

	/**
	 * Bails where a general array's read raw in {@code slot} is {@code Long.MIN_VALUE}:
	 * {@code _fxElt}'s "no integer here", or the packed shape's nil where its list holds
	 * more than its header ({@code .kb/adjustable-arrays.md}, "Representation"), which
	 * the fallback tells from the integer.
	 */
	private static void emitNilBail(int slot, JvmLispCompiler.Ctx ctx, MethodCode.Label bails) {
		ctx.body.lload(slot);
		JvmEmitHelper.emitRawLong(JvmArrayRuntimeBuilder.NIL_SENTINEL, ctx);
		ctx.body.lcmp().ifeq(bails);
	}

	/**
	 * Whether {@code pin} declares a general array of integers the least of which is
	 * {@code Long.MIN_VALUE}: a {@code (signed-byte 64)} array, the Java front end's
	 * {@code long[]}, whose words hold that integer (SHA-512's padding word of a message
	 * a multiple of 8 bytes long, a {@code BitSet} word of bit 63).
	 */
	private static boolean holdsSentinelInteger(DeclaredArrayTypes.@Nullable Pin pin) {
		DeclaredIntegerTypes.Interval elements = pin == null ? null : pin.elements();
		return pin != null && pin.kind() == DeclaredArrayTypes.Kind.GENERAL && elements != null
				&& elements.lo() == JvmArrayRuntimeBuilder.NIL_SENTINEL;
	}

	/**
	 * Whether a read or store of the array {@code pin} declares takes the packed shape
	 * only of an array that holds no nil ({@code _fxWords}), whose words it reads and
	 * writes as they are: an array declared to hold the integer {@code Long.MIN_VALUE}
	 * ({@link #holdsSentinelInteger}) where no other thread runs Lisp. Where one can, a
	 * packed list holds every element boxed from the start, so no list tells by its size
	 * that its array holds no nil ({@code .kb/adjustable-arrays.md}, "Representation"),
	 * and such an access takes every packed shape, as any other does, and bails on that
	 * integer.
	 */
	private static boolean takesWords(DeclaredArrayTypes.@Nullable Pin pin, JvmLispCompiler.Ctx ctx) {
		return holdsSentinelInteger(pin) && !ctx.threadScopedSpecials;
	}

	/**
	 * A packed integer vector's arm: the array in {@code arrSlot} cast into {@code slot}
	 * when it is one, the index checked against its elements (its length less
	 * {@code header}, the width slot of a {@code long[]} vector); anything else bails.
	 * @return {@code slot}
	 */
	private static int emitPackedVector(int arrSlot, int idxSlot, JvmLispCompiler.Ctx ctx, MethodCode.Label bails,
			ClassEntry arrayClass, int slot, int header) {
		ctx.body.aload(arrSlot).instanceOf(arrayClass).ifeq(bails);
		ctx.body.aload(arrSlot).checkcast(arrayClass).astore(slot);
		emitBound(idxSlot, slot, header, ctx, bails);
		return slot;
	}

	/**
	 * Bails unless {@code 0 <= idx < length - header} of the array in {@code arraySlot}.
	 */
	private static void emitBound(int idxSlot, int arraySlot, int header, JvmLispCompiler.Ctx ctx,
			MethodCode.Label bails) {
		ctx.body.iload(idxSlot).iflt(bails);
		ctx.body.iload(idxSlot).aload(arraySlot).arraylength();
		if (header != 0) {
			JvmEmitHelper.emitIntConst(ctx, header);
			ctx.body.isub();
		}
		ctx.body.if_icmpge(bails);
	}

	private static MethodRefEntry longsRef(JvmLispCompiler.Ctx ctx, State state) {
		state.usesLongs = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, LONGS, LONGS_DESC);
	}

	private static MethodRefEntry elementRef(JvmLispCompiler.Ctx ctx, State state) {
		state.usesElement = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, ELEMENT, ELEMENT_DESC);
	}

	private static MethodRefEntry putRef(JvmLispCompiler.Ctx ctx, State state) {
		state.usesPut = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, PUT, PUT_DESC);
	}

	private static MethodRefEntry freshRef(JvmLispCompiler.Ctx ctx, State state) {
		// _fxFresh asks _fxLongs where the storage is no longer the array's.
		state.usesFresh = true;
		state.usesLongs = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, FRESH, FRESH_DESC);
	}

	private static MethodRefEntry wordsRef(JvmLispCompiler.Ctx ctx, State state) {
		state.usesWords = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, WORDS, LONGS_DESC);
	}

	private static MethodRefEntry freshWordsRef(JvmLispCompiler.Ctx ctx, State state) {
		// _fxFreshWords asks _fxWords where the storage is not the array's own.
		state.usesFreshWords = true;
		state.usesWords = true;
		return JvmEmitHelper.selfMethod(ctx, state.className, FRESH_WORDS, FRESH_DESC);
	}

	/** The pin of the leaves that take {@code storage}: one variable's declaration. */
	private static DeclaredArrayTypes.@Nullable Pin pinOf(Storage storage, List<Node> leaves) {
		for (Node leaf : leaves) {
			if (leaf instanceof ArefLeaf l && storage.equals(l.storage)) {
				return l.pin;
			}
		}
		return null;
	}

	/** {@code _fxHeader}: what an array's list holds first ({@link #buildHeader}). */
	static final String HEADER = "_fxHeader";

	static final String HEADER_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	/** {@code _fxStorage}: a header's packed storage ({@link #buildStorage}). */
	static final String STORAGE = "_fxStorage";

	static final String STORAGE_DESC = "(Ljava/lang/Object;)[J";

	/** {@code _fxFresh}: a resolved storage, asked again ({@link #buildFresh}). */
	static final String FRESH = "_fxFresh";

	static final String FRESH_DESC = "(Ljava/lang/Object;Ljava/lang/Object;[J)[J";

	/**
	 * {@code _fxHeader(Object a)}: slot 0 of the list {@code a} is, else null -- a
	 * general array's header ({@code .kb/adjustable-arrays.md}, "Representation"), which
	 * every change of its shape replaces. The first half of {@link Storage}.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildHeader(ConstantPool cp) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		MethodCode a = new MethodCode();
		MethodCode.Label none = a.newLabel();
		a.aload(0).instanceOf(arrayListClass).ifeq(none);
		a.aload(0).checkcast(arrayListClass).invokevirtual(cp.methodRef(arrayListClass, "size", "()I")).ifeq(none);
		a.aload(0).checkcast(arrayListClass).loadConstant(0);
		a.invokevirtual(cp.methodRef(arrayListClass, "get", "(I)Ljava/lang/Object;")).areturn();
		a.labelBinding(none);
		a.aconst_null().areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(HEADER), cp.utf8Entry(HEADER_DESC), a);
	}

	/**
	 * {@code _fxStorage(Object header)}: the flat {@code long[]} of a rank-1 packed
	 * header, else null -- what {@link #buildLongs} answers of the array holding it. The
	 * second half of {@link Storage}, read from the first so that the two name one header
	 * whatever another thread does to the array between them.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildStorage(ConstantPool cp) {
		ClassEntry objectArrayClass = cp.classEntry("[Ljava/lang/Object;");
		MethodCode a = new MethodCode();
		MethodCode.Label none = a.newLabel();
		// locals: 0 = the header, 1 = it as an array
		a.aload(0).instanceOf(objectArrayClass).ifeq(none);
		a.aload(0).checkcast(objectArrayClass).astore(1);
		a.aload(1).arraylength().loadConstant(6).if_icmpne(none);
		a.aload(1).loadConstant(0).aaload().checkcast(objectArrayClass).arraylength();
		a.loadConstant(1).if_icmpne(none);
		a.aload(1).loadConstant(5).aaload().checkcast(cp.classEntry("[J")).areturn();
		a.labelBinding(none);
		a.aconst_null().areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(STORAGE), cp.utf8Entry(STORAGE_DESC), a);
	}

	/**
	 * {@code _fxFresh(Object a, Object header, long[] longs)}: {@code longs} where the
	 * list {@code a} is still holds {@code header} first -- the pair its scope resolved
	 * ({@link Storage}) is then the array's own, since a header's {@code long[]} is never
	 * replaced -- else what {@link #buildLongs} answers of {@code a} now. What a fused
	 * method asks once of each storage it takes.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildFresh(ConstantPool cp, ClassEntry thisClass) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		MethodCode a = new MethodCode();
		MethodCode.Label stale = a.newLabel();
		// locals: 0 = a, 1 = the header, 2 = its long[], 3 = the list
		a.aload(0).instanceOf(arrayListClass).ifeq(stale);
		a.aload(0).checkcast(arrayListClass).astore(3);
		a.aload(3).invokevirtual(cp.methodRef(arrayListClass, "size", "()I")).ifeq(stale);
		a.aload(3).loadConstant(0).invokevirtual(cp.methodRef(arrayListClass, "get", "(I)Ljava/lang/Object;"));
		a.aload(1).if_acmpne(stale);
		a.aload(2).areturn();
		a.labelBinding(stale);
		a.aload(0).invokestatic(cp.methodRef(thisClass, LONGS, LONGS_DESC)).areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(FRESH), cp.utf8Entry(FRESH_DESC), a);
	}

	/** {@code _fxLongs}: a general array's packed storage ({@link #buildLongs}). */
	static final String LONGS = "_fxLongs";

	static final String LONGS_DESC = "(Ljava/lang/Object;)[J";

	/**
	 * {@code _fxWords}: the packed storage of a general array that holds no nil
	 * ({@link #buildWords}).
	 */
	static final String WORDS = "_fxWords";

	/**
	 * {@code _fxFreshWords}: a resolved storage, asked again of an array that holds no
	 * nil ({@link #buildFreshWords}).
	 */
	static final String FRESH_WORDS = "_fxFreshWords";

	/**
	 * {@code _fxWords(Object a)}: what {@link #buildLongs} answers where the list
	 * {@code a} holds nothing but its header -- an array made of integers, which holds no
	 * nil, each word the integer it is ({@code .kb/adjustable-arrays.md},
	 * "Representation") -- else {@code null}. What a read or store of an array declared
	 * to hold the integer {@code Long.MIN_VALUE} takes the packed shape through
	 * ({@link #takesWords}), so that it asks nothing of a word: an array holding more
	 * than its header takes {@code _fxElt} and {@code _fxPut}, which tell that integer
	 * from nil by bailing.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildWords(ConstantPool cp) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		MethodCode a = new MethodCode();
		MethodCode.Label none = a.newLabel();
		// locals: 0 = a, 1 = the list, 2 = its header
		emitRank1Shape(a, cp, 1, 2, none, none);
		a.aload(1).invokevirtual(cp.methodRef(arrayListClass, "size", "()I")).loadConstant(1).if_icmpne(none);
		a.aload(2).loadConstant(5).aaload().checkcast(cp.classEntry("[J")).areturn();
		a.labelBinding(none);
		a.aconst_null().areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(WORDS), cp.utf8Entry(LONGS_DESC), a);
	}

	/**
	 * {@code _fxFreshWords(Object a, Object header, long[] longs)}: {@code longs} where
	 * the list {@code a} still holds {@code header} and nothing more -- the storage its
	 * scope resolved ({@link Storage}) of an array holding no nil, which stays so while
	 * its header does: such a list never grows behind it -- else what {@link #buildWords}
	 * answers of {@code a} now. What a fused method asks once of each storage it takes of
	 * an array declared to hold the integer {@code Long.MIN_VALUE}.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildFreshWords(ConstantPool cp, ClassEntry thisClass) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		MethodCode a = new MethodCode();
		MethodCode.Label stale = a.newLabel();
		// locals: 0 = a, 1 = the header, 2 = its long[], 3 = the list
		a.aload(0).instanceOf(arrayListClass).ifeq(stale);
		a.aload(0).checkcast(arrayListClass).astore(3);
		a.aload(3).invokevirtual(cp.methodRef(arrayListClass, "size", "()I")).loadConstant(1).if_icmpne(stale);
		a.aload(3).loadConstant(0).invokevirtual(cp.methodRef(arrayListClass, "get", "(I)Ljava/lang/Object;"));
		a.aload(1).if_acmpne(stale);
		a.aload(2).areturn();
		a.labelBinding(stale);
		a.aload(0).invokestatic(cp.methodRef(thisClass, WORDS, LONGS_DESC)).areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(FRESH_WORDS), cp.utf8Entry(FRESH_DESC), a);
	}

	/** {@code _fxElt}: a general array's integer element ({@link #buildElement}). */
	static final String ELEMENT = "_fxElt";

	static final String ELEMENT_DESC = "(Ljava/lang/Object;I)J";

	/** {@code _fxPut}: a general array's raw store ({@link #buildPut}). */
	static final String PUT = "_fxPut";

	static final String PUT_DESC = "(Ljava/lang/Object;IJ)Z";

	/**
	 * {@code _fxLongs(Object a)}: the flat {@code long[]} of a rank-1 general array in
	 * its packed shape ({@code .kb/adjustable-arrays.md}, "Representation"), else
	 * {@code null}: {@link #emitRank1Shape}'s test, the one the unpinned read makes
	 * inline ({@link #emitArefRead}). Every pinned read and store of a general array asks
	 * it first and reads or writes the packed shape at its own site; a JIT inlines it.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildLongs(ConstantPool cp) {
		MethodCode a = new MethodCode();
		MethodCode.Label none = a.newLabel();
		// locals: 0 = a, 1 = the list, 2 = its header
		emitRank1Shape(a, cp, 1, 2, none, none);
		a.aload(2).loadConstant(5).aaload().checkcast(cp.classEntry("[J")).areturn();
		a.labelBinding(none);
		a.aconst_null().areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(LONGS), cp.utf8Entry(LONGS_DESC), a);
	}

	/**
	 * {@code _fxElt(Object a, int i)}: element {@code i} of a rank-1 general array as a
	 * raw {@code long}, from either shape it has ({@code .kb/adjustable-arrays.md},
	 * "Representation") -- the packed one's {@code long[]}, or the boxed one's
	 * {@code Long} past the header (a length-3 header, or a length-5 one remembering an
	 * element type, its slot 3 null) -- and {@code Long.MIN_VALUE} for anything else: an
	 * index out of range, the packed shape's word for nil, an element no {@code Long},
	 * another rank, a character vector, a view, no general array. That value is the fused
	 * read's bail ({@link #emitPinnedRead}): the fallback reads the element as the
	 * unfused {@code aref} does, that integer itself included. The shape test is the one
	 * the unpinned read makes inline ({@link #emitArefRead}). What a pinned read of a
	 * general array calls where {@link #buildLongs} answers no packed shape.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildElement(ConstantPool cp) {
		ClassEntry longClass = cp.classEntry("java/lang/Long");
		MethodCode a = new MethodCode();
		MethodCode.Label none = a.newLabel();
		MethodCode.Label boxed = a.newLabel();
		// locals: 0 = a, 1 = i, 2 = the list, 3 = its header, 4 = the long[] or element
		emitRank1Shape(a, cp, 2, 3, boxed, none);
		a.aload(3).loadConstant(5).aaload().checkcast(cp.classEntry("[J")).astore(4);
		a.iload(1).iflt(none);
		a.iload(1).aload(4).arraylength().if_icmpge(none);
		a.aload(4).iload(1).laload().lreturn();
		a.labelBinding(boxed);
		emitBoxedBound(a, cp, 2, none);
		a.aload(2).iload(1).loadConstant(1).iadd();
		a.invokevirtual(cp.methodRef(cp.classEntry("java/util/ArrayList"), "get", "(I)Ljava/lang/Object;"));
		a.astore(4);
		a.aload(4).instanceOf(longClass).ifeq(none);
		a.aload(4).checkcast(longClass).invokevirtual(cp.methodRef(longClass, "longValue", "()J")).lreturn();
		a.labelBinding(none);
		a.ldc(cp.entries().longEntry(JvmArrayRuntimeBuilder.NIL_SENTINEL)).lreturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(ELEMENT), cp.utf8Entry(ELEMENT_DESC), a);
	}

	/**
	 * {@code _fxPut(Object a, int i, long v)}: {@code v} stored as element {@code i} of a
	 * rank-1 general array, answering whether it was: raw into the packed shape's
	 * {@code long[]} (but {@code Long.MIN_VALUE}, nil's word, whose store is the generic
	 * one), boxed into the boxed shape's slot; nothing for every value
	 * {@link #buildElement} answers nothing for. Where Lisp code can run on another
	 * thread ({@code concurrent}) the packed shape's list holds every element boxed as
	 * well, and the store stores the box too, as {@code _rmSet} does
	 * ({@code .kb/adjustable-arrays.md}, "Representation"). A store answered false wrote
	 * nothing: the fused store's fallback stores through the generic helpers.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildPut(ConstantPool cp, boolean concurrent) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		MethodRefEntry alSet = cp.methodRef(arrayListClass, "set", "(ILjava/lang/Object;)Ljava/lang/Object;");
		MethodRefEntry longValueOf = cp.methodRef(cp.classEntry("java/lang/Long"), "valueOf", "(J)Ljava/lang/Long;");
		MethodCode a = new MethodCode();
		MethodCode.Label none = a.newLabel();
		MethodCode.Label boxed = a.newLabel();
		// locals: 0 = a, 1 = i, 2-3 = v, 4 = the list, 5 = its header, 6 = the long[]
		emitRank1Shape(a, cp, 4, 5, boxed, none);
		a.lload(2).ldc(cp.entries().longEntry(JvmArrayRuntimeBuilder.NIL_SENTINEL)).lcmp().ifeq(none);
		a.aload(5).loadConstant(5).aaload().checkcast(cp.classEntry("[J")).astore(6);
		a.iload(1).iflt(none);
		a.iload(1).aload(6).arraylength().if_icmpge(none);
		a.aload(6).iload(1).lload(2).lastore();
		if (concurrent) {
			a.aload(4).iload(1).loadConstant(1).iadd().lload(2).invokestatic(longValueOf);
			a.invokevirtual(alSet).pop();
		}
		a.loadConstant(1).ireturn();
		a.labelBinding(boxed);
		emitBoxedBound(a, cp, 4, none);
		a.aload(4).iload(1).loadConstant(1).iadd().lload(2).invokestatic(longValueOf);
		a.invokevirtual(alSet).pop();
		a.loadConstant(1).ireturn();
		a.labelBinding(none);
		a.loadConstant(0).ireturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry(PUT), cp.utf8Entry(PUT_DESC), a);
	}

	/**
	 * The shape test of {@link #buildElement} and {@link #buildPut} over the value in
	 * local 0: an {@code ArrayList} (into {@code listSlot}) whose slot 0 is a header
	 * (into {@code headerSlot}) of rank 1; falls through for the packed shape (length 6),
	 * branches to {@code boxed} for a length-3 header or a length-5 one with no
	 * displacement target, to {@code none} for anything else.
	 */
	private static void emitRank1Shape(MethodCode a, ConstantPool cp, int listSlot, int headerSlot,
			MethodCode.Label boxed, MethodCode.Label none) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		ClassEntry objectArrayClass = cp.classEntry("[Ljava/lang/Object;");
		MethodCode.Label notPacked = a.newLabel();
		a.aload(0).instanceOf(arrayListClass).ifeq(none);
		a.aload(0).checkcast(arrayListClass).astore(listSlot);
		a.aload(listSlot).invokevirtual(cp.methodRef(arrayListClass, "size", "()I")).ifeq(none);
		a.aload(listSlot).loadConstant(0);
		a.invokevirtual(cp.methodRef(arrayListClass, "get", "(I)Ljava/lang/Object;")).astore(headerSlot);
		a.aload(headerSlot).instanceOf(objectArrayClass).ifeq(none);
		a.aload(headerSlot).checkcast(objectArrayClass).astore(headerSlot);
		a.aload(headerSlot).loadConstant(0).aaload().checkcast(objectArrayClass).arraylength();
		a.loadConstant(1).if_icmpne(none);
		a.aload(headerSlot).arraylength().loadConstant(6).if_icmpne(notPacked);
		MethodCode.Label packed = a.newLabel();
		a.goto_(packed);
		a.labelBinding(notPacked);
		a.aload(headerSlot).arraylength().loadConstant(3).if_icmpeq(boxed);
		a.aload(headerSlot).arraylength().loadConstant(5).if_icmpne(none);
		a.aload(headerSlot).loadConstant(3).aaload().ifnull(boxed);
		a.goto_(none);
		a.labelBinding(packed);
	}

	/**
	 * Branches to {@code none} unless {@code 0 <= i < size - 1} of the list in
	 * {@code listSlot}: the boxed shape's elements follow its header.
	 */
	private static void emitBoxedBound(MethodCode a, ConstantPool cp, int listSlot, MethodCode.Label none) {
		a.iload(1).iflt(none);
		a.iload(1).aload(listSlot).invokevirtual(cp.methodRef(cp.classEntry("java/util/ArrayList"), "size", "()I"));
		a.loadConstant(1).isub().if_icmpge(none);
	}

	/**
	 * The scratch slots every aref read in one fused method shares: the narrowed index,
	 * the header the ArrayList's slot 0 lands in, and the packed {@code long[]}. Each is
	 * dead the instant the read that filled it is done, and every read stores the same
	 * type into it, so one triple serves the whole method -- keeping a leaf-heavy method
	 * away from the slot number past which every load and store costs a {@code wide}
	 * prefix ({@code .kb/jvm-method-size-limits.md}).
	 */
	private record ArefScratch(int idxSlot, int headerSlot, int dataSlot) {
	}

	/** The raw {@code long} slot a resolved aref index reads back from. */
	private static int rawSlotOf(Node index) {
		return switch (index) {
			case ExprLeaf l -> l.longSlot;
			case ArefLeaf l -> l.longSlot;
			case RawLeaf l -> l.longSlot;
			case RandomLeaf l -> l.longSlot;
			default -> throw new IllegalStateException("not a slot-resolved index: " + index);
		};
	}

	/** The compare methods' tail: 0 or 1 on the operand stack, returned. */
	private static void emitCompareResult(Opcode branchOpcode, JvmLispCompiler.Ctx ctx) {
		MethodCode.Label isTrue = ctx.body.newLabel();
		ctx.body.branch(branchOpcode, isTrue);
		ctx.body.iconst_0().ireturn();
		ctx.body.labelBinding(isTrue);
		ctx.body.iconst_1().ireturn();
	}

	private static Opcode branchForMask(int mask) {
		return switch (mask) {
			case 0b010 -> Opcode.IFEQ;
			case 0b001 -> Opcode.IFLT;
			case 0b100 -> Opcode.IFGT;
			case 0b011 -> Opcode.IFLE;
			case 0b110 -> Opcode.IFGE;
			default -> throw new IllegalStateException("unexpected compare mask: " + mask);
		};
	}

	// ----------------------------------------------------------- the double fast path

	/**
	 * Whether this tree admits the IEEE double path. Only {@code + - *} (and the
	 * synthetic compare root) carry over: {@code mod}/{@code rem}/the bitwise operators
	 * are integer-only, and a packed-{@code aref} leaf reads a {@code long[]}. Every
	 * non-constant leaf is guarded as a strict {@code Double} and every integer CONSTANT
	 * widens exactly as {@code _dbl} widens a {@code Long}, so the path computes what the
	 * generic helpers compute for the same operands -- float contagion included, since a
	 * leaf that is not a Double bails.
	 */
	private static boolean doubleEligible(Node root, List<Node> leaves) {
		for (Node leaf : leaves) {
			// A trusted leaf is never a Double: past its cast the double path is dead.
			if (!(leaf instanceof ExprLeaf e && !e.trusted) && !(leaf instanceof RawLeaf r && !r.trusted)) {
				return false;
			}
		}
		return doubleOps(root);
	}

	private static boolean doubleOps(Node node) {
		if (node instanceof CelledCall) {
			// Its fast path is the integer one, behind the cell checks.
			return false;
		}
		if (!(node instanceof OpNode op)) {
			return true;
		}
		boolean ok = CMP_ROOT.equals(op.op()) || LispNames.ADD.equals(op.op()) || LispNames.SUB.equals(op.op())
				|| LispNames.MUL.equals(op.op());
		if (!ok) {
			return false;
		}
		for (Node arg : op.args()) {
			if (!doubleOps(arg)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Unboxes every leaf into a {@code double} local behind a strict
	 * {@code instanceof Double}; anything else -- a Long, a BigInteger, a ratio, nil, an
	 * unboxed local whose raw slot is authoritative -- branches to the generic fallback.
	 */
	private static void emitDoubleGuards(List<Node> leaves, JvmLispCompiler.Ctx ctx, MethodCode.Label bails) {
		ClassEntry doubleClass = ctx.cp.classEntry("java/lang/Double");
		MethodRefEntry doubleValue = ctx.cp.methodRef(doubleClass, "doubleValue", "()D");
		for (Node leaf : leaves) {
			switch (leaf) {
				case ExprLeaf l -> {
					ctx.body.aload(l.paramSlot).instanceOf(doubleClass).ifeq(bails);
					ctx.body.aload(l.paramSlot);
					l.dblSlot = storeDouble(ctx, doubleClass, doubleValue);
				}
				case RawLeaf l -> {
					// The flag set means the raw long slot is authoritative -- an
					// integer, which this path does not mix in.
					ctx.body.iload(l.flagParam).ifne(bails);
					ctx.body.aload(l.shadowParam).instanceOf(doubleClass).ifeq(bails);
					ctx.body.aload(l.shadowParam);
					l.dblSlot = storeDouble(ctx, doubleClass, doubleValue);
				}
				default -> throw new IllegalStateException("not a double-path leaf: " + leaf);
			}
		}
	}

	/** Unboxes the reference on the stack into a fresh {@code double} local. */
	private static int storeDouble(JvmLispCompiler.Ctx ctx, ClassEntry doubleClass, MethodRefEntry doubleValue) {
		ctx.body.checkcast(doubleClass).invokevirtual(doubleValue);
		int slot = ctx.allocTemp();
		ctx.allocTemp();
		ctx.body.dstore(slot);
		return slot;
	}

	/**
	 * The raw {@code double} evaluation over the pre-unboxed leaf locals: the same left
	 * fold the generic helpers perform, with no intermediate box. An integer constant
	 * widens here exactly as {@code _dbl} widens the {@code Long} the generic path would
	 * have seen.
	 */
	private static void emitFastDouble(Node node, JvmLispCompiler.Ctx ctx) {
		switch (node) {
			case ConstLeaf c -> JvmEmitHelper.emitRawDouble(c.value(), ctx);
			case ExprLeaf leaf -> emitDoubleLoad(leaf.dblSlot, ctx);
			case RawLeaf leaf -> emitDoubleLoad(leaf.dblSlot, ctx);
			case ArefLeaf ignored -> throw new IllegalStateException("aref leaf on the double path");
			case RandomLeaf ignored -> throw new IllegalStateException("random leaf on the double path");
			case CelledCall ignored -> throw new IllegalStateException("celled call on the double path");
			case OpNode op -> {
				// The integer constants a node starts with fold exactly, as the generic
				// helpers fold them before they meet the first Double, and only their
				// value widens (`.kb/jvm-double-arithmetic.md`, "The exact prefix").
				int from = 0;
				while (from < op.args().size() && exactConstant(op.args().get(from)) != null) {
					from++;
				}
				if (from >= 2) {
					JvmEmitHelper.emitRawDouble(java.util.Objects
						.requireNonNull(exactConstant(new OpNode(op.op(), op.args().subList(0, from), op.site())))
						.doubleValue(), ctx);
				}
				else {
					from = 1;
					emitFastDouble(op.args().get(0), ctx);
				}
				for (int i = from; i < op.args().size(); i++) {
					emitFastDouble(op.args().get(i), ctx);
					switch (op.op()) {
						case LispNames.ADD -> ctx.body.dadd();
						case LispNames.SUB -> ctx.body.dsub();
						case LispNames.MUL -> ctx.body.dmul();
						default -> throw new IllegalStateException("not a double-path operator: " + op.op());
					}
				}
			}
		}
	}

	/**
	 * The exact value of a double-path node built from integer constants alone -- a
	 * constant, or a {@code + - *} node over such nodes that did not fold to a
	 * {@code long} -- or null for a node that reads a leaf.
	 */
	private static @Nullable BigInteger exactConstant(Node node) {
		if (node instanceof ConstLeaf c) {
			return BigInteger.valueOf(c.value());
		}
		if (!(node instanceof OpNode op) || op.args().size() < 2) {
			return null;
		}
		BigInteger acc = exactConstant(op.args().get(0));
		for (int i = 1; acc != null && i < op.args().size(); i++) {
			BigInteger next = exactConstant(op.args().get(i));
			acc = next == null ? null : switch (op.op()) {
				case LispNames.ADD -> acc.add(next);
				case LispNames.SUB -> acc.subtract(next);
				case LispNames.MUL -> acc.multiply(next);
				default -> null;
			};
		}
		return acc;
	}

	private static void emitDoubleLoad(int slot, JvmLispCompiler.Ctx ctx) {
		ctx.body.dload(slot);
	}

	/**
	 * The bail: where the guards branch and, when the fast path can throw, where its
	 * {@code ArithmeticException} lands -- a fast path of wrapped and bitwise operations
	 * throws nothing, and a handler over it would only keep a dispatch after each of its
	 * calls. Then the fallback: in place, or the call of its method with the fused
	 * method's arguments and what the prologue drew.
	 */
	private static void emitBailAndFallback(Pending pending, JvmLispCompiler.Ctx ctx, MethodCode.Label bails,
			MethodCode.Label tryStart, MethodCode.Label tryEnd, String className, @Nullable MethodRefEntry outlined) {
		if (!throwsArithmetic(pending)) {
			ctx.body.labelBinding(bails);
		}
		else {
			MethodCode.Label handler = ctx.body.newBoundLabel();
			ctx.stack.enterHandler();
			ctx.body.pop();
			ctx.body.labelBinding(bails);
			ctx.body.exceptionCatch(tryStart, tryEnd, handler, ctx.cp.classEntry("java/lang/ArithmeticException"));
		}
		if (outlined == null) {
			emitFallbackBody(pending, ctx, className);
			return;
		}
		for (Node leaf : pending.leaves()) {
			switch (leaf) {
				case ExprLeaf l -> ctx.body.aload(l.paramSlot);
				case ArefLeaf l -> ctx.body.aload(l.arrParam);
				case RandomLeaf l -> {
					if (l.limitExpr != null) {
						ctx.body.aload(l.limitParam);
					}
				}
				case RawLeaf l -> {
					// A dual local's raw half may hold its shadow's value by now (the
					// prologue's unbox): the fallback reads the half the flag names.
					ctx.body.lload(l.rawParam);
					if (!l.src.isExact()) {
						ctx.body.aload(l.shadowParam).iload(l.flagParam);
					}
				}
				default -> throw new IllegalStateException("not a registered leaf: " + leaf);
			}
		}
		for (Node leaf : pending.leaves()) {
			if (leaf instanceof RandomLeaf l) {
				ctx.body.lload(l.longSlot);
				if (l.limitExpr != null) {
					ctx.body.iload(l.flagSlot).aload(l.boxSlot);
				}
			}
		}
		ctx.body.invokestatic(outlined);
		if (pending.isCompare()) {
			ctx.body.ireturn();
		}
		else if (pending.cmpMask() == STORE_EFFECT) {
			ctx.body.return_();
		}
		else if (pending.rawReturn()) {
			ctx.body.lreturn();
		}
		else {
			ctx.body.areturn();
		}
	}

	/**
	 * Whether an operation of the fast path can throw the {@code ArithmeticException} the
	 * bail catches: the tree's ({@link #fastThrows}), a computed subscript's, a store's
	 * value's.
	 */
	private static boolean throwsArithmetic(Pending pending) {
		for (Node leaf : pending.leaves()) {
			if (leaf instanceof ArefLeaf l && fastThrows(java.util.Objects.requireNonNull(l.indexNode))) {
				return true;
			}
		}
		if (pending.isStore()) {
			return fastThrows(((OpNode) pending.root()).args().get(1));
		}
		return fastThrows(pending.root());
	}

	/**
	 * The fallback over the fused method's parameter slots (and, for a draw, the slots
	 * holding what the prologue drew): the whole tree through the generic helpers,
	 * answered as the method answers.
	 */
	private static void emitFallbackBody(Pending pending, JvmLispCompiler.Ctx ctx, String className) {
		countFallbackUses(pending.root());
		if (pending.isCompare()) {
			OpNode root = (OpNode) pending.root();
			emitFallback(root.args().get(0), ctx, className);
			emitFallback(root.args().get(1), ctx, className);
			ctx.restoreSite(root.site());
			// An ordering of a program that may observe a complex signals for one
			// (JvmComparisonCompiler.orderingOrEquality), so its bail must too.
			String operator = compareOperator(pending.cmpMask());
			if (ctx.usesComplex && !LispNames.EQ.equals(operator)) {
				@Nullable String outer = ctx.operator;
				ctx.operator = operator;
				try {
					ctx.body.invokestatic(JvmComplexCompiler.complexOp(ctx, className, JvmComplexRuntimeBuilder.CCPMB));
				}
				finally {
					ctx.operator = outer;
				}
			}
			else {
				ctx.body.invokestatic(numOpFor(operator, JvmNumericRuntimeBuilder.CMPB, ctx));
			}
			JvmEmitHelper.emitIntConst(ctx, pending.cmpMask());
			ctx.body.iand().ireturn();
		}
		else if (pending.isStore()) {
			emitStoreFallback(pending, ctx, className);
		}
		else if (pending.rawReturn()) {
			// What the generic helpers answered, as the declared local holds it: anything
			// but a Long -- a bignum, a float, nil -- is the false declaration, whose
			// cast error a store of the unfused value would have raised.
			emitFallback(pending.root(), ctx, className);
			JvmEmitHelper.unboxLong(ctx);
			ctx.body.lreturn();
		}
		else {
			emitFallback(pending.root(), ctx, className);
			ctx.body.areturn();
		}
	}

	/**
	 * A store method's fast path ({@link #tryCompileStore}), its index already in the
	 * target's slot ({@link #emitArefRead}): the value raw, then the representation's
	 * checks -- each failing one bails before anything is written -- and the one raw
	 * write, answering nothing or the element as stored, boxed.
	 */
	private static void emitFastStore(Pending pending, JvmLispCompiler.Ctx ctx, State state, MethodCode.Label bails,
			ClassEntry longArrayClass, ArefScratch scratch) {
		OpNode root = (OpNode) pending.root();
		ArefLeaf target = (ArefLeaf) root.args().get(0);
		int idxSlot = target.storeIndexSlot;
		emitFast(root.args().get(1), ctx, state);
		int value = ctx.allocTemp();
		ctx.allocTemp();
		ctx.body.lstore(value);
		DeclaredArrayTypes.Kind kind = java.util.Objects.requireNonNull(target.pin).kind();
		switch (kind) {
			case U8 -> {
				// The narrowing store is the mask.
				int octets = emitPackedVector(target.arrParam, idxSlot, ctx, bails, ctx.cp.classEntry("[B"),
						scratch.headerSlot(), 0);
				ctx.body.aload(octets).iload(idxSlot).lload(value).l2i().bastore();
				if (pending.cmpMask() == STORE_VALUE) {
					ctx.body.lload(value);
					JvmEmitHelper.emitRawLong(0xFF, ctx);
					ctx.body.land().lstore(value);
				}
			}
			case U16, U32 -> {
				int longs = emitPackedVector(target.arrParam, idxSlot, ctx, bails, longArrayClass, scratch.dataSlot(),
						1);
				// The width the vector was made at (its slot 0) masks the store: another
				// than the declared one bails.
				ctx.body.aload(longs).iconst_0().laload();
				JvmEmitHelper.emitRawLong(kind.packedIntWidth(), ctx);
				ctx.body.lcmp().ifne(bails);
				ctx.body.lload(value);
				JvmEmitHelper.emitRawLong((1L << kind.packedIntWidth()) - 1, ctx);
				ctx.body.land().lstore(value);
				ctx.body.aload(longs).iload(idxSlot).iconst_1().iadd().lload(value).lastore();
			}
			default -> {
				// The packed shape inline where no other thread stores into it, any
				// other shape and every one where one can through _fxPut. Long.MIN_VALUE
				// is the packed shape's nil where the list holds more than its header,
				// whose store _fxPut declines: it bails, and the fallback's _rmSet puts
				// the integer in the list as well. An array declared to hold that
				// integer takes the packed shape only of a list holding nothing but its
				// header (_fxWords), whose word it is.
				MethodCode.Label stored = ctx.body.newLabel();
				boolean inline = !ctx.threadScopedSpecials;
				boolean words = takesWords(target.pin, ctx);
				if (!words) {
					emitNilBail(value, ctx, bails);
				}
				if (inline) {
					MethodCode.Label boxed = ctx.body.newLabel();
					int data = target.storage != null ? target.storageParam : scratch.dataSlot();
					if (target.storage == null) {
						ctx.body.aload(target.arrParam);
						ctx.body.invokestatic(words ? wordsRef(ctx, state) : longsRef(ctx, state)).astore(data);
					}
					ctx.body.aload(data).ifnull(boxed);
					emitBound(idxSlot, data, 0, ctx, bails);
					ctx.body.aload(data).iload(idxSlot).lload(value).lastore().goto_(stored);
					ctx.body.labelBinding(boxed);
				}
				ctx.body.aload(target.arrParam).iload(idxSlot).lload(value).invokestatic(putRef(ctx, state));
				ctx.body.ifeq(bails);
				ctx.body.labelBinding(stored);
			}
		}
		if (pending.cmpMask() == STORE_EFFECT) {
			ctx.body.return_();
		}
		else {
			ctx.body.lload(value);
			JvmEmitHelper.boxLong(ctx);
			ctx.body.areturn();
		}
	}

	/**
	 * A store method's fallback: the unfused {@code %aset} from the same arguments, in
	 * its order -- the index computed, checked an integer (after the value where
	 * {@link ArefLeaf#checkWaits}), the value computed, the array checked of rank 1, the
	 * store helper coercing the value and checking the bound -- under the store's
	 * operator, so each reports as the generic store does.
	 */
	private static void emitStoreFallback(Pending pending, JvmLispCompiler.Ctx ctx, String className) {
		OpNode root = (OpNode) pending.root();
		ArefLeaf target = (ArefLeaf) root.args().get(0);
		ctx.body.aload(target.arrParam);
		emitFallback(java.util.Objects.requireNonNull(target.indexNode), ctx, className);
		@Nullable String outer = ctx.operator;
		if (!target.checkWaits) {
			ctx.restoreSite(target.site);
			ctx.operator = LispNames.ASET;
			try {
				JvmArrayCompiler.emitSubscriptCheck(ctx);
			}
			finally {
				ctx.operator = outer;
			}
		}
		emitFallback(root.args().get(1), ctx, className);
		ctx.restoreSite(target.site);
		ctx.operator = LispNames.ASET;
		try {
			if (target.checkWaits) {
				ctx.body.swap();
				JvmArrayCompiler.emitSubscriptCheck(ctx);
				ctx.body.swap();
			}
			JvmArrayCompiler.emitStore1(ctx, className, target.arrParam);
		}
		finally {
			ctx.operator = outer;
		}
		if (pending.cmpMask() == STORE_EFFECT) {
			ctx.body.pop().return_();
		}
		else {
			ctx.body.areturn();
		}
	}

	private static MethodRefEntry longIntValue(JvmLispCompiler.Ctx ctx) {
		return ctx.cp.methodRef(ctx.longClass, "intValue", "()I");
	}

	// ------------------------------------------------------------------ the fast path

	/**
	 * The raw-{@code long} fast path over the pre-unboxed leaf locals: stack-style,
	 * checked through the {@code Math.addExact}/{@code subtractExact}/{@code
	 * multiplyExact} intrinsics and {@code Math.floorMod}/{@code LREM}/{@code _fxAsh},
	 * whose {@code ArithmeticException} the enclosing region routes to the bail.
	 */
	private static void emitFast(Node node, JvmLispCompiler.Ctx ctx, State state) {
		switch (node) {
			case ConstLeaf c -> JvmEmitHelper.emitRawLong(c.value(), ctx);
			case ExprLeaf leaf -> emitLongLoad(leaf.longSlot, ctx);
			case ArefLeaf leaf -> emitLongLoad(leaf.longSlot, ctx);
			case RandomLeaf leaf -> emitLongLoad(leaf.longSlot, ctx);
			case RawLeaf leaf -> emitLongLoad(leaf.longSlot, ctx);
			// The cells were checked on entry (emitCellChecks).
			case CelledCall call -> emitFast(call.body, ctx, state);
			case OpNode op -> {
				// (%mask-signed-field k x) keeps the low k <= 64 bits, which the WRAPPED
				// subtree computes exactly; a narrower field sign-extends from bit k-1.
				if (LispNames.MASK_SIGNED_FIELD.equals(op.op())) {
					int size = (int) ((ConstLeaf) op.args().get(0)).value();
					emitFastWrapped(op.args().get(1), ctx, state);
					if (size < 64) {
						JvmEmitHelper.emitIntConst(ctx, 64 - size);
						ctx.body.lshl();
						JvmEmitHelper.emitIntConst(ctx, 64 - size);
						ctx.body.lshr();
					}
					return;
				}
				// The 64-bit field reads the operand's low 64 bits, and the count is
				// within 0..63.
				if (USHR.equals(op.op())) {
					Node operand = op.args().get(0);
					emitFastWrapped(operand instanceof OpNode integer && LispNames.LOGAND.equals(integer.op())
							&& integer.args().get(1) instanceof ConstLeaf all && all.value() == -1
									? integer.args().get(0) : operand,
							ctx, state);
					emitFast(op.args().get(1), ctx, state);
					ctx.body.l2i();
					ctx.body.lushr();
					return;
				}
				// (mod x 2^k) with a positive power-of-two literal is a plain mask --
				// two's complement makes x & (2^k - 1) the CL (divisor-signed) mod for
				// ANY long x, with no overflow; the masked subtree may compute WRAPPED.
				if (LispNames.MOD.equals(op.op()) && op.args().get(1) instanceof ConstLeaf c && c.value() > 0
						&& Long.bitCount(c.value()) == 1) {
					emitFastWrapped(op.args().get(0), ctx, state);
					JvmEmitHelper.emitRawLong(c.value() - 1, ctx);
					ctx.body.land();
					return;
				}
				// (ash x -k) with a literal non-positive count is a plain arithmetic
				// right shift (clamped at 63) -- it cannot overflow.
				if (LispNames.ASH.equals(op.op()) && op.args().get(1) instanceof ConstLeaf c && c.value() <= 0) {
					emitFast(op.args().get(0), ctx, state);
					JvmEmitHelper.emitIntConst(ctx, c.value() <= -63 ? 63 : (int) -c.value());
					ctx.body.lshr();
					return;
				}
				// (logand X mask) with a non-negative literal: the masked result keeps
				// only low bits, which wrap-around arithmetic computes EXACTLY -- the
				// whole subtree under the mask runs unchecked (mod32+/rol32-shaped code
				// pays no checks at all).
				if (LispNames.LOGAND.equals(op.op()) && op.args().size() == 2) {
					ConstLeaf mask = op.args().get(1) instanceof ConstLeaf m && m.value() >= 0 ? m
							: op.args().get(0) instanceof ConstLeaf m0 && m0.value() >= 0 ? m0 : null;
					if (mask != null) {
						emitFastWrapped(op.args().get(op.args().get(1) == mask ? 0 : 1), ctx, state);
						JvmEmitHelper.emitRawLong(mask.value(), ctx);
						ctx.body.land();
						return;
					}
				}
				emitFast(op.args().get(0), ctx, state);
				for (int i = 1; i < op.args().size(); i++) {
					emitFast(op.args().get(i), ctx, state);
					emitFastOp(op.op(), ctx, state);
				}
				if (LispNames.LOGNOT.equals(op.op())) {
					JvmEmitHelper.emitRawLong(-1, ctx);
					ctx.body.lxor();
				}
			}
		}
	}

	/**
	 * Whether the method needs its fallback: a leaf it guards, an array read, a draw over
	 * a computed limit, a substituted name's cell, or an operation of the fast path that
	 * can throw (mirroring {@link #emitFast} and {@link #emitFastWrapped}).
	 */
	private static boolean canBail(Pending pending) {
		for (Node leaf : pending.leaves()) {
			boolean guarded = switch (leaf) {
				case ExprLeaf l -> !l.trusted;
				case RawLeaf l -> !l.trusted;
				case RandomLeaf l -> l.limitExpr != null;
				default -> true;
			};
			if (guarded) {
				return true;
			}
		}
		return fastThrows(pending.root());
	}

	private static boolean fastThrows(Node node) {
		if (node instanceof CelledCall) {
			return true;
		}
		if (!(node instanceof OpNode op)) {
			return false;
		}
		String name = op.op();
		List<Node> args = op.args();
		if (LispNames.MASK_SIGNED_FIELD.equals(name)) {
			return wrappedThrows(args.get(1));
		}
		if (USHR.equals(name)) {
			return wrappedThrows(args.get(0)) || fastThrows(args.get(1));
		}
		if (LispNames.MOD.equals(name) && args.get(1) instanceof ConstLeaf c && c.value() > 0
				&& Long.bitCount(c.value()) == 1) {
			return wrappedThrows(args.get(0));
		}
		if (LispNames.ASH.equals(name) && args.get(1) instanceof ConstLeaf c && c.value() <= 0) {
			return fastThrows(args.get(0));
		}
		if (LispNames.LOGAND.equals(name) && args.size() == 2) {
			if (args.get(1) instanceof ConstLeaf m && m.value() >= 0) {
				return wrappedThrows(args.get(0));
			}
			if (args.get(0) instanceof ConstLeaf m && m.value() >= 0) {
				return wrappedThrows(args.get(1));
			}
		}
		switch (name) {
			case LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR, LispNames.LOGNOT, CMP_ROOT -> {
			}
			// LREM throws for a zero divisor alone (MIN_VALUE % -1 is 0).
			case LispNames.REM -> {
				for (int i = 1; i < args.size(); i++) {
					if (!(args.get(i) instanceof ConstLeaf c && c.value() != 0)) {
						return true;
					}
				}
			}
			default -> {
				return true;
			}
		}
		return args.stream().anyMatch(JvmIntFusionCompiler::fastThrows);
	}

	private static boolean wrappedThrows(Node node) {
		if (!(node instanceof OpNode op)) {
			return fastThrows(node);
		}
		return switch (op.op()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR,
					LispNames.LOGNOT ->
				op.args().stream().anyMatch(JvmIntFusionCompiler::wrappedThrows);
			case LispNames.ASH -> op.args().get(1) instanceof ConstLeaf c && c.value() > 0 && c.value() < 64
					? wrappedThrows(op.args().get(0)) : fastThrows(node);
			default -> fastThrows(node);
		};
	}

	private static void emitLongLoad(int slot, JvmLispCompiler.Ctx ctx) {
		ctx.body.lload(slot);
	}

	/**
	 * Emits a subtree whose consumer only keeps LOW bits (it sits under a literal
	 * {@code logand} mask or a power-of-two {@code mod}): {@code + - *} and
	 * left-{@code ash} by a literal emit as plain wrap-around ops with NO overflow check
	 * -- the low {@code k <= 63} bits of a wrapped result equal the infinite-precision
	 * ones -- and the bitwise ops pass the wrapping license through. Anything whose value
	 * depends on HIGH bits emits through the checked path.
	 */
	private static void emitFastWrapped(Node node, JvmLispCompiler.Ctx ctx, State state) {
		if (node instanceof CelledCall call) {
			emitFastWrapped(call.body, ctx, state);
			return;
		}
		if (!(node instanceof OpNode op)) {
			emitFast(node, ctx, state);
			return;
		}
		switch (op.op()) {
			case LispNames.ADD, LispNames.SUB, LispNames.MUL -> {
				emitFastWrapped(op.args().get(0), ctx, state);
				for (int i = 1; i < op.args().size(); i++) {
					emitFastWrapped(op.args().get(i), ctx, state);
					switch (op.op()) {
						case LispNames.ADD -> ctx.body.ladd();
						case LispNames.SUB -> ctx.body.lsub();
						default -> ctx.body.lmul();
					}
				}
			}
			case LispNames.LOGAND, LispNames.LOGIOR, LispNames.LOGXOR -> {
				emitFastWrapped(op.args().get(0), ctx, state);
				for (int i = 1; i < op.args().size(); i++) {
					emitFastWrapped(op.args().get(i), ctx, state);
					switch (op.op()) {
						case LispNames.LOGAND -> ctx.body.land();
						case LispNames.LOGIOR -> ctx.body.lor();
						default -> ctx.body.lxor();
					}
				}
			}
			case LispNames.LOGNOT -> {
				emitFastWrapped(op.args().get(0), ctx, state);
				JvmEmitHelper.emitRawLong(-1, ctx);
				ctx.body.lxor();
			}
			case LispNames.ASH -> {
				if (op.args().get(1) instanceof ConstLeaf c && c.value() > 0 && c.value() < 64) {
					emitFastWrapped(op.args().get(0), ctx, state);
					JvmEmitHelper.emitIntConst(ctx, (int) c.value());
					ctx.body.lshl();
				}
				else {
					emitFast(node, ctx, state);
				}
			}
			default -> emitFast(node, ctx, state);
		}
	}

	private static void emitFastOp(String op, JvmLispCompiler.Ctx ctx, State state) {
		switch (op) {
			case LispNames.LOGAND -> ctx.body.land();
			case LispNames.LOGIOR -> ctx.body.lor();
			case LispNames.LOGXOR -> ctx.body.lxor();
			case LispNames.REM -> ctx.body.lrem();
			case LispNames.ADD -> emitMathCall(ctx, "addExact");
			case LispNames.SUB -> emitMathCall(ctx, "subtractExact");
			case LispNames.MUL -> emitMathCall(ctx, "multiplyExact");
			case LispNames.MOD -> emitMathCall(ctx, "floorMod");
			case LispNames.ASH -> {
				ctx.body.invokestatic(fxAshRef(ctx, state));
			}
			default -> throw new IllegalStateException("Not a fusable operator: " + op);
		}
	}

	private static void emitMathCall(JvmLispCompiler.Ctx ctx, String name) {
		MethodRefEntry ref = ctx.cp.methodRef(ctx.cp.classEntry("java/lang/Math"), name, "(JJ)J");
		ctx.body.invokestatic(ref);
	}

	// ------------------------------------------------------------------ the fallback

	/**
	 * The boxed fallback: the same tree, left-folded through the generic runtime helpers
	 * the per-operation compilers call, reading the parameter slots -- so a bailing fast
	 * path costs a recomputation but reproduces the generic result bit for bit (the
	 * operations are pure; the leaves' side effects ran exactly once at the call site).
	 */
	private static void emitFallback(Node node, JvmLispCompiler.Ctx ctx, String className) {
		switch (node) {
			// The call itself, through the named entry: the compiled definition while the
			// cell is empty, the replacement once a write filled it. Called once however
			// many places read it.
			case CelledCall call -> {
				if (call.fallbackSlot >= 0) {
					ctx.body.aload(call.fallbackSlot);
					return;
				}
				for (Node arg : call.args) {
					emitFallback(arg, ctx, className);
				}
				JvmTailBounce.emitDirectCall(call.function, null, ctx, className);
				if (call.fallbackUses > 1) {
					call.fallbackSlot = ctx.allocTemp();
					ctx.body.dup().astore(call.fallbackSlot);
				}
			}
			case ConstLeaf c -> JvmEmitHelper.compileLong(c.value(), ctx);
			case ExprLeaf leaf -> {
				ctx.body.aload(leaf.paramSlot);
			}
			// The ordinary rank-1 aref from the SAME arguments, checks included, in the
			// interpreter's order: the index computes, the subscript must be an
			// integer, the array of rank 1, then the bound and the read. Strings, packed
			// and general arrays all behave exactly as an unfused (aref a i) would.
			case ArefLeaf leaf -> {
				emitFallback(java.util.Objects.requireNonNull(leaf.indexNode), ctx, className);
				ctx.restoreSite(leaf.site);
				@Nullable String outer = ctx.operator;
				ctx.operator = LispNames.AREF;
				try {
					JvmArrayCompiler.emitSubscriptCheck(ctx);
					ctx.body.aload(leaf.arrParam);
					JvmArrayCompiler.emitArefArrayCheck(ctx, className, 1);
				}
				finally {
					ctx.operator = outer;
				}
				ctx.body.swap();
				ctx.body.invokestatic(namedAref1Helper(ctx, className));
			}
			// The ONE draw the prologue took, re-boxed: raw from the slot, or the
			// boxed value _random answered for a limit the raw path could not take.
			// Never a draw -- this emission repeats for a node used twice.
			case RandomLeaf leaf -> {
				if (leaf.limitExpr == null) {
					ctx.body.lload(leaf.longSlot);
					JvmEmitHelper.boxLong(ctx);
				}
				else {
					ctx.body.iload(leaf.flagSlot);
					MethodCode.Label boxed = ctx.body.newLabel();
					ctx.body.ifeq(boxed);
					ctx.body.lload(leaf.longSlot);
					JvmEmitHelper.boxLong(ctx);
					MethodCode.Label done = ctx.body.newLabel();
					ctx.body.goto_(done);
					ctx.body.labelBinding(boxed);
					ctx.body.aload(leaf.boxSlot);
					ctx.body.labelBinding(done);
				}
			}
			// The snapshot re-boxed: the raw param when the flag is set (always, for an
			// exact local), else the shadow.
			case RawLeaf leaf when leaf.src.isExact() -> {
				ctx.body.lload(leaf.rawParam);
				JvmEmitHelper.boxLong(ctx);
			}
			case RawLeaf leaf -> {
				ctx.body.iload(leaf.flagParam);
				MethodCode.Label notRaw = ctx.body.newLabel();
				ctx.body.ifeq(notRaw);
				ctx.body.lload(leaf.rawParam);
				JvmEmitHelper.boxLong(ctx);
				MethodCode.Label done = ctx.body.newLabel();
				ctx.body.goto_(done);
				ctx.body.labelBinding(notRaw);
				ctx.body.aload(leaf.shadowParam);
				ctx.body.labelBinding(done);
			}
			case OpNode op when LispNames.MASK_SIGNED_FIELD.equals(op.op()) -> {
				emitFallback(op.args().get(1), ctx, className);
				emitSignedFieldFallback((int) ((ConstLeaf) op.args().get(0)).value(), op.site(), ctx);
			}
			case OpNode op when USHR.equals(op.op()) -> {
				// The lowering's own operations: (logand a 2^64-1), the count negated,
				// ash, the 64-bit field -- none of which can signal over the integers
				// the operand's (logand x -1) and the count's logand answer.
				emitFallback(op.args().get(0), ctx, className);
				ctx.restoreSite(op.site());
				JvmEmitHelper
					.compileBigInteger(java.math.BigInteger.ONE.shiftLeft(64).subtract(java.math.BigInteger.ONE), ctx);
				ctx.body.invokestatic(numOpFor(LispNames.LOGAND, JvmNumericRuntimeBuilder.LOGAND, ctx));
				JvmEmitHelper.compileLong(0, ctx);
				emitFallback(op.args().get(1), ctx, className);
				ctx.restoreSite(op.site());
				ctx.body.invokestatic(numOpFor(LispNames.SUB, JvmNumericRuntimeBuilder.SUB, ctx));
				ctx.body.invokestatic(numOpFor(LispNames.ASH, JvmNumericRuntimeBuilder.ASH, ctx));
				emitSignedFieldFallback(64, op.site(), ctx);
			}
			case OpNode op -> {
				emitFallback(op.args().get(0), ctx, className);
				for (int i = 1; i < op.args().size(); i++) {
					emitFallback(op.args().get(i), ctx, className);
					// A wrong-type operand fails in this call: it reports this node's
					// form.
					ctx.restoreSite(op.site());
					ctx.body.invokestatic(numOpFor(op.op(), fallbackKey(op.op()), ctx));
				}
				if (LispNames.LOGNOT.equals(op.op())) {
					ctx.restoreSite(op.site());
					ctx.body.invokestatic(numOpFor(op.op(), JvmNumericRuntimeBuilder.LOGNOT, ctx));
				}
			}
		}
	}

	/**
	 * The lowering's arm of {@code (%mask-signed-field size x)} over the {@code x} on the
	 * stack (LispMacroExpander.expandMaskSignedField), through the generic helpers: flip
	 * the sign bit, keep the field, take the sign bit's weight back off. A non-integer
	 * fails in the logxor, as it does there.
	 */
	private static void emitSignedFieldFallback(int size, int site, JvmLispCompiler.Ctx ctx) {
		long negativeSignBit = -(1L << (size - 1));
		JvmEmitHelper.compileLong(negativeSignBit, ctx);
		ctx.restoreSite(site);
		ctx.body.invokestatic(numOpFor(LispNames.LOGXOR, JvmNumericRuntimeBuilder.LOGXOR, ctx));
		if (size == 64) {
			JvmEmitHelper.compileBigInteger(java.math.BigInteger.ONE.shiftLeft(64).subtract(java.math.BigInteger.ONE),
					ctx);
		}
		else {
			JvmEmitHelper.compileLong((1L << size) - 1, ctx);
		}
		ctx.body.invokestatic(numOpFor(LispNames.LOGAND, JvmNumericRuntimeBuilder.LOGAND, ctx));
		JvmEmitHelper.compileLong(negativeSignBit, ctx);
		ctx.body.invokestatic(numOpFor(LispNames.ADD, JvmNumericRuntimeBuilder.ADD, ctx));
	}

	/**
	 * Counts how many places of the fallback read each {@link CelledCall} under
	 * {@code node}: a parameter of a substituted function used twice reads its argument
	 * twice, and the interpreter calls a function in an argument once.
	 */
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
	 * {@link #aref1Helper} under {@code AREF}'s wrapper, as the ordinary emission calls
	 * it: the fallback is compiled away from the form, so an out-of-range subscript names
	 * the access whatever operator the tree node is ({@link JvmOperandTypeRuntime}).
	 */
	private static MethodRefEntry namedAref1Helper(JvmLispCompiler.Ctx ctx, String className) {
		MethodRefEntry ref = aref1Helper(ctx, className);
		@Nullable String outer = ctx.operator;
		ctx.operator = LispNames.AREF;
		try {
			return ctx.wrapForOperator(aref1HelperName(ctx), JvmArrayRuntimeBuilder.AREF1_DESC, ref);
		}
		finally {
			ctx.operator = outer;
		}
	}

	/** The same helper the ordinary rank-1 aref emission calls for this program. */
	private static MethodRefEntry aref1Helper(JvmLispCompiler.Ctx ctx, String className) {
		return JvmEmitHelper.selfMethod(ctx, className, aref1HelperName(ctx), JvmArrayRuntimeBuilder.AREF1_DESC);
	}

	private static String aref1HelperName(JvmLispCompiler.Ctx ctx) {
		return ctx.usesIntArray ? JvmIntArrayRuntimeBuilder.AREF1
				: ctx.usesFloatArray ? JvmFloatArrayRuntimeBuilder.AREF1 : JvmArrayRuntimeBuilder.AREF1;
	}

	/**
	 * A fallback helper under the tree node's own operator: the outlined method is
	 * compiled away from the form, so the node names a wrong-type operand's report
	 * ({@link JvmOperandTypeRuntime}).
	 */
	private static MethodRefEntry numOpFor(String operator, String key, JvmLispCompiler.Ctx ctx) {
		@Nullable String outer = ctx.operator;
		ctx.operator = operator;
		try {
			return ctx.numOp(key);
		}
		finally {
			ctx.operator = outer;
		}
	}

	private static String fallbackKey(String op) {
		return switch (op) {
			case LispNames.ADD -> JvmNumericRuntimeBuilder.ADD;
			case LispNames.SUB -> JvmNumericRuntimeBuilder.SUB;
			case LispNames.MUL -> JvmNumericRuntimeBuilder.MUL;
			case LispNames.MOD -> JvmNumericRuntimeBuilder.MOD;
			case LispNames.REM -> JvmNumericRuntimeBuilder.REM;
			case LispNames.LOGAND -> JvmNumericRuntimeBuilder.LOGAND;
			case LispNames.LOGIOR -> JvmNumericRuntimeBuilder.LOGIOR;
			case LispNames.LOGXOR -> JvmNumericRuntimeBuilder.LOGXOR;
			case LispNames.ASH -> JvmNumericRuntimeBuilder.ASH;
			default -> throw new IllegalStateException("Not a fusable operator: " + op);
		};
	}

	// ------------------------------------------------------------- shared helpers

	/**
	 * {@code _ubRead(Object shadow, long raw, int flag)}: the boxed read of an unboxed
	 * local -- {@code Long.valueOf(raw)} when the flag says the raw slot is
	 * authoritative, else the shadow.
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildUbRead(ConstantPool cp, MethodRefEntry longValueOf) {
		MethodCode a = new MethodCode();
		MethodCode.Label useShadow = a.newLabel();
		a.iload(3);
		a.ifeq(useShadow);
		a.lload(1);
		a.invokestatic(longValueOf);
		a.areturn();
		a.labelBinding(useShadow);
		a.aload(0);
		a.areturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry("_ubRead"),
				cp.utf8Entry("(Ljava/lang/Object;JI)Ljava/lang/Object;"), a);
	}

	/**
	 * {@code _fxAsh(long v, long count)}: the raw checked shift matching {@code _ash}'s
	 * {@code Long} fast path exactly -- the count is compared as a {@code long} first
	 * (narrowing first would wrap a huge negative count positive), a count at or below
	 * -64 leaves the sign, a negative count shifts right, and a wide or overflowing left
	 * shift throws {@code ArithmeticException} (the fused region's bail signal, whose
	 * fallback then answers what {@code _ash} answers).
	 */
	static JvmNumericRuntimeBuilder.NumericMethod buildFxAsh(ConstantPool cp) {
		ClassEntry arithEx = cp.classEntry("java/lang/ArithmeticException");
		MethodRefEntry arithExInit = cp.methodRef(arithEx, "<init>", "()V");
		MethodCode a = new MethodCode();
		MethodCode.Label hugeNeg = a.newLabel();
		MethodCode.Label rightShift = a.newLabel();
		MethodCode.Label leftShift = a.newLabel();
		MethodCode.Label overflow = a.newLabel();
		// count < -64: the value shifts down to its sign.
		a.lload(2);
		a.loadConstant(-64);
		a.i2l();
		a.lcmp();
		a.iflt(hugeNeg);
		// count > 63: no shift of a full-width value stays in range (v == 0 bails
		// too -- the fallback answers it exactly).
		a.lload(2);
		a.loadConstant(63);
		a.i2l();
		a.lcmp();
		a.ifgt(overflow);
		// int c = (int) count -- exact: the count is within [-64, 63].
		a.lload(2);
		a.l2i();
		a.istore(4);
		a.iload(4);
		a.ifgt(leftShift);
		// c <= -64: the value shifts down to its sign.
		a.iload(4);
		a.loadConstant(-64);
		a.if_icmpgt(rightShift);
		a.lload(0);
		a.loadConstant(63);
		a.lshr();
		a.lreturn();
		// -64 < c <= 0: v >> -c.
		a.labelBinding(rightShift);
		a.lload(0);
		a.loadConstant(0);
		a.iload(4);
		a.isub();
		a.lshr();
		a.lreturn();
		// c > 0: kept only when the shift round-trips.
		a.labelBinding(leftShift);
		a.iload(4);
		a.loadConstant(64);
		a.if_icmpge(overflow);
		a.lload(0);
		a.iload(4);
		a.lshl();
		a.lstore(5);
		a.lload(5);
		a.iload(4);
		a.lshr();
		a.lload(0);
		a.lcmp();
		a.ifne(overflow);
		a.lload(5);
		a.lreturn();
		a.labelBinding(overflow);
		a.new_(arithEx);
		a.dup();
		a.invokespecial(arithExInit);
		a.athrow();
		a.labelBinding(hugeNeg);
		a.lload(0);
		a.loadConstant(63);
		a.lshr();
		a.lreturn();
		return new JvmNumericRuntimeBuilder.NumericMethod(cp.utf8Entry("_fxAsh"), cp.utf8Entry("(JJ)J"), a);
	}

}
