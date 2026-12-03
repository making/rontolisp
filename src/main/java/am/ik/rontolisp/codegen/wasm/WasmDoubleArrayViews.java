package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.DeclaredArrayTypes;
import am.ik.wasm.Instruction;
import org.jspecify.annotations.Nullable;

/**
 * Arrays a declaration says hold doubles, read and written raw on wasm-GC
 * ({@code .kb/wasm-unboxed-locals.md}, "Declared arrays of doubles"). A variable a
 * {@code (declare (type (simple-array double-float dims) ...))} covers is the packed
 * float array of doubles of the declared rank
 * ({@link DeclaredArrayTypes#doubleArrayRank}), and a simple array's dimensions and
 * storage never change. So where the declaration starts to hold -- a function's entry for
 * its parameters, a {@code let}'s body -- and nothing in its scope assigns the variable,
 * the array is unpacked once: its rank checked, its storage held in a typed local, each
 * dimension in an {@code i64} local. An element access of the declared rank whose
 * subscripts are integers whatever they are ({@link WasmIntFusionCompiler#knownRange})
 * then compares each subscript with its dimension and reads or writes the storage raw: a
 * read is an {@code f64} a float site takes as it is ({@link WasmDeclaredDoubles}), boxed
 * only where a value is wanted; a store takes its value as {@code _as_f64} converts it.
 *
 * <p>
 * The contract is the declarations' ({@code .kb/declarations-type-checks.md}): a false
 * declaration traps where the array is unpacked, never yields a wrong element. An
 * out-of-range subscript is the access's report, as the generic access makes it, after
 * the subscripts and a store's value are evaluated.
 *
 * <p>
 * Not where a landing pad could follow in the scope: the storage's local is a reference
 * no pad carries ({@link WasmLandingPad}). Not under {@code --simd}, whose packed arrays
 * hold their elements in lane blocks; not under {@code --optimize=size}, where the
 * subscripts are no raw locals and the unpacking grows the module; not at top level,
 * under {@code --dynamic} or in an async body.
 */
final class WasmDoubleArrayViews {

	private WasmDoubleArrayViews() {
	}

	/**
	 * An unpacked array: its rank, the local holding the array itself, its storage's slot
	 * in the body's {@code (ref null TYPE_F64ARR)} run and each dimension's {@code i64}
	 * slot.
	 *
	 * @param rank the declared rank
	 * @param arraySlot the variable's own local
	 * @param dataSlot the storage's typed slot ({@code Ctx.writeF64ArrLocalIndex})
	 * @param dimSlots the dimensions' i64 slots, axis by axis
	 */
	record View(int rank, int arraySlot, int dataSlot, int[] dimSlots) {
	}

	/**
	 * Unpacks the arrays a function body's head declares of its parameters, at the entry.
	 * @param body the function body as lowered
	 * @param ctx the function's compile context, whose locals hold the parameters
	 */
	static void enterFunction(List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		if (enabled(ctx)) {
			enter(body, DeclaredArrayTypes.functionBodyDoubleArrays(body, ctx.closRegistry), ctx);
		}
	}

	/**
	 * Unpacks the arrays a {@code let} body's head declares, bound or free, once the
	 * bindings are made. The caller has removed the let's own names from
	 * {@code Ctx.doubleArrayViews} and restores the outer map, and {@code nextI64Local}
	 * with it, after the body.
	 * @param body the body forms, declarations included
	 * @param ctx the compile context
	 */
	static void enterLet(List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		if (enabled(ctx)) {
			enter(body, DeclaredArrayTypes.declaredDoubleArrays(body, ctx.closRegistry), ctx);
		}
	}

	private static boolean enabled(WasmLispCompiler.Ctx ctx) {
		return WasmDeclaredDoubles.enabled(ctx) && !ctx.simd && WasmIntFusionCompiler.speedTradesEnabled(ctx);
	}

	private static void enter(List<LispVal> body, Map<String, Integer> ranks, WasmLispCompiler.Ctx ctx) {
		if (ranks.isEmpty()) {
			return;
		}
		Set<String> assigned = null;
		Map<String, View> views = null;
		for (Map.Entry<String, Integer> entry : ranks.entrySet()) {
			String name = entry.getKey();
			int rank = entry.getValue();
			Integer slot = ctx.locals.get(name);
			if (slot == null || ctx.specialVars.contains(name) || ctx.boxedVars.contains(name)
					|| !hasAccess(body, name, rank)) {
				continue;
			}
			if (assigned == null) {
				if (WasmLandingPad.containsRegion(body)) {
					return;
				}
				assigned = new HashSet<>();
				for (LispVal form : body) {
					WasmLetCompiler.collectAssignedNames(form, assigned);
				}
			}
			if (assigned.contains(name)) {
				continue;
			}
			if (views == null) {
				views = new HashMap<>(ctx.doubleArrayViews);
			}
			views.put(name, unpack(slot, rank, ctx));
		}
		if (views != null) {
			ctx.doubleArrayViews = views;
		}
	}

	// Whether the body holds an element access of the name at the rank: (aref name s...)
	// or (%aset name s... v), a setf's place included.
	private static boolean hasAccess(LispVal form, String name, int rank) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head.name())) {
				return false;
			}
			if (cons.isProperList() && cons.cdr() instanceof LispCons args && args.car() instanceof LispSymbol array
					&& array.name().equals(name)) {
				int size = cons.toList().size();
				if (LispNames.AREF.equals(head.name()) && size == rank + 2
						|| LispNames.ASET.equals(head.name()) && size == rank + 3) {
					return true;
				}
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			if (hasAccess(cell.car(), name, rank)) {
				return true;
			}
			cur = cell.cdr();
		}
		return false;
	}

	private static boolean hasAccess(List<LispVal> body, String name, int rank) {
		for (LispVal form : body) {
			if (hasAccess(form, name, rank)) {
				return true;
			}
		}
		return false;
	}

	// The array in slot, checked as the packed doubles of the rank -- a trap otherwise
	// -- into its storage's typed local and its dimensions' i64 ones.
	private static View unpack(int slot, int rank, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		castFarray(ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		ctx.writer.writeUnsignedLeb128(0);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		ctx.writer.write(Instruction.TEE_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(rank);
		ctx.writer.write(Instruction.I32_NE);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.writer.write(Instruction.UNREACHABLE);
		ctx.writer.write(Instruction.END);
		int[] dims = new int[rank];
		for (int axis = 0; axis < rank; axis++) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(axis);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.I64_EXTEND_U_I32);
			dims[axis] = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(dims[axis]);
		}
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		castFarray(ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_FARRAY);
		ctx.writer.writeUnsignedLeb128(1);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_F64ARR);
		int data = ctx.allocF64ArrTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeF64ArrLocalIndex(data);
		return new View(rank, slot, data, dims);
	}

	private static void castFarray(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_FARRAY);
	}

	/**
	 * An access this class compiles: the view and each subscript's range.
	 */
	private record Site(View view, List<LispVal> subscripts, List<WasmIntFusionCompiler.Range> ranges) {
	}

	// The access a form is, a read (aref) or a store (%aset), when its array is an
	// unpacked variable, it gives the view's rank of subscripts and each is an integer
	// in a known range; else null.
	private static @Nullable Site site(LispCons cons, boolean store, WasmLispCompiler.Ctx ctx) {
		if (ctx.doubleArrayViews.isEmpty() || !(cons.car() instanceof LispSymbol head)
				|| !(store ? LispNames.ASET : LispNames.AREF).equals(head.name()) || !cons.isProperList()) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || !(parts.get(1) instanceof LispSymbol array)) {
			return null;
		}
		View view = ctx.doubleArrayViews.get(array.name());
		if (view == null || parts.size() != view.rank() + (store ? 3 : 2)) {
			return null;
		}
		List<LispVal> subscripts = parts.subList(2, 2 + view.rank());
		List<WasmIntFusionCompiler.Range> ranges = new ArrayList<>(subscripts.size());
		for (LispVal subscript : subscripts) {
			WasmIntFusionCompiler.Range range = WasmIntFusionCompiler.knownRange(subscript, ctx);
			if (range == null) {
				return null;
			}
			ranges.add(range);
		}
		return new Site(view, subscripts, ranges);
	}

	/**
	 * Whether a form is a raw read of an unpacked array: an {@code f64} a float site
	 * takes as it is.
	 * @param form the form
	 * @param ctx the compile context
	 * @return whether the form reads a double raw
	 */
	static boolean readsRaw(LispVal form, WasmLispCompiler.Ctx ctx) {
		return form instanceof LispCons cons && site(cons, false, ctx) != null;
	}

	/**
	 * Pushes the element a raw read answers as an {@code f64}, compiled under the form's
	 * operator and line; emits nothing when the form is no such read.
	 * @param form the form
	 * @param ctx the compile context
	 * @return whether the {@code f64} was pushed
	 */
	static boolean tryCompileRaw(LispVal form, WasmLispCompiler.Ctx ctx) {
		Site site = form instanceof LispCons cons ? site(cons, false, ctx) : null;
		if (site == null) {
			return false;
		}
		WasmExprCompiler.compileAsForm((LispCons) form, ctx, () -> emitRead(site, ctx));
		return true;
	}

	/**
	 * Compiles an {@code aref} the operator dispatch hands over: a raw read boxed, when
	 * the form is one.
	 * @param cons the {@code aref} form
	 * @param ctx the compile context
	 * @return whether the form was compiled
	 */
	static boolean tryCompileBoxedRead(LispCons cons, WasmLispCompiler.Ctx ctx) {
		Site site = site(cons, false, ctx);
		if (site == null) {
			return false;
		}
		emitRead(site, ctx);
		WasmEmitHelper.boxF64(ctx);
		return true;
	}

	/**
	 * Compiles a {@code %aset} into an unpacked array: the subscripts, the value as
	 * {@code _as_f64} converts it, the bounds, the store, and the value as stored where
	 * it is wanted.
	 * @param cons the {@code %aset} form
	 * @param ctx the compile context
	 * @param resultNeeded whether the value is wanted
	 * @return whether the form was compiled
	 */
	static boolean tryCompileStore(LispCons cons, WasmLispCompiler.Ctx ctx, boolean resultNeeded) {
		Site site = site(cons, true, ctx);
		if (site == null) {
			return false;
		}
		int savedI64 = ctx.nextI64Local;
		int savedF64 = ctx.nextF64Local;
		Runnable[] subscripts = compileSubscripts(site, ctx);
		WasmDeclaredDoubles.pushF64(cons.toList().get(2 + site.view().rank()), ctx);
		int value = ctx.allocF64Temp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeF64LocalIndex(value);
		pushStorageAndIndex(site, subscripts, ctx);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeF64LocalIndex(value);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_F64ARR);
		if (resultNeeded) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeF64LocalIndex(value);
			WasmEmitHelper.boxF64(ctx);
		}
		ctx.nextI64Local = savedI64;
		ctx.nextF64Local = savedF64;
		return true;
	}

	private static void emitRead(Site site, WasmLispCompiler.Ctx ctx) {
		int savedI64 = ctx.nextI64Local;
		Runnable[] subscripts = compileSubscripts(site, ctx);
		pushStorageAndIndex(site, subscripts, ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_F64ARR);
		ctx.nextI64Local = savedI64;
	}

	// Each subscript in order as a raw i64: an unboxed local read where it is pushed,
	// anything else evaluated now into an i64 temp. Answers each one's push.
	private static Runnable[] compileSubscripts(Site site, WasmLispCompiler.Ctx ctx) {
		Runnable[] pushes = new Runnable[site.subscripts().size()];
		for (int k = 0; k < pushes.length; k++) {
			LispVal subscript = site.subscripts().get(k);
			if (subscript instanceof LispSymbol sym
					&& ctx.rawLocals.get(sym.name()) instanceof WasmIntFusionCompiler.RawLocal raw && !raw.shadowed()) {
				pushes[k] = () -> {
					ctx.writer.write(Instruction.GET_LOCAL);
					ctx.writeI64LocalIndex(raw.i64Slot());
				};
				continue;
			}
			WasmIntFusionCompiler.compileKnownRaw(subscript, site.ranges().get(k), ctx);
			int slot = ctx.allocI64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeI64LocalIndex(slot);
			pushes[k] = () -> {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(slot);
			};
		}
		return pushes;
	}

	// Each subscript checked against its dimension, axis by axis, then the storage and
	// the row-major index as an i32: what array.get and array.set take.
	private static void pushStorageAndIndex(Site site, Runnable[] subscripts, WasmLispCompiler.Ctx ctx) {
		View view = site.view();
		boolean reports = WasmArrayCompiler.reportsBounds(ctx);
		for (int k = 0; k < subscripts.length; k++) {
			WasmIntFusionCompiler.Range range = site.ranges().get(k);
			if (view.rank() == 1 && !reports && range.lo() >= 0 && range.hi() <= Integer.MAX_VALUE) {
				// the engine's own bound, as a rank-1 access outside EH mode keeps it
				continue;
			}
			subscripts[k].run();
			pushDim(view, k, ctx);
			ctx.writer.write(Instruction.I64_GE_U);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			emitMiss(view, k, subscripts[k], range, reports, ctx);
			ctx.writer.write(Instruction.END);
		}
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeF64ArrLocalIndex(view.dataSlot());
		subscripts[0].run();
		for (int k = 1; k < subscripts.length; k++) {
			pushDim(view, k, ctx);
			ctx.writer.write(Instruction.I64_MUL);
			subscripts[k].run();
			ctx.writer.write(Instruction.I64_ADD);
		}
		ctx.writer.write(Instruction.I32_WRAP_I64);
	}

	private static void pushDim(View view, int axis, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(view.dimSlots()[axis]);
	}

	// A subscript past its dimension, or negative: the report the generic access makes
	// of it -- a rank-1 one's through _idx_ref, an axis of a higher rank through _idx_in
	// against its dimension -- or, where a rank-1 access reports none, a trap.
	private static void emitMiss(View view, int axis, Runnable subscript, WasmIntFusionCompiler.Range range,
			boolean reports, WasmLispCompiler.Ctx ctx) {
		if (view.rank() == 1 && !reports) {
			ctx.writer.write(Instruction.UNREACHABLE);
			return;
		}
		subscript.run();
		if (range.fixnum()) {
			ctx.writer.write(Instruction.I32_WRAP_I64);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		else {
			WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_INT_NEW);
		}
		if (view.rank() == 1) {
			int boxed = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(boxed);
			WasmArrayCompiler.emitIndexReport(ctx, view.arraySlot(), boxed);
		}
		else {
			pushDim(view, axis, ctx);
			ctx.writer.write(Instruction.I32_WRAP_I64);
			WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_IDX_IN);
			ctx.writer.write(Instruction.DROP);
		}
		ctx.writer.write(Instruction.UNREACHABLE);
	}

}
