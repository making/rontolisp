package am.ik.rontolisp.codegen.wasm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.compiler.InstanceGateRefusal;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Compiles the instance primitives -- {@code %obj-new}, {@code %obj-ref},
 * {@code %obj-set}, {@code %obj-is}, {@code %obj-tag}, {@code %obj-p},
 * {@code %obj-slots}, {@code %obj-slot-index} and {@code copy-structure} -- through which
 * every {@code defstruct}/{@code defclass}/condition instance is built, read, written,
 * type-tested and (shallow-)copied.
 *
 * <p>
 * An instance is a {@code TYPE_INSTANCE} struct: field 0 is the absolute linear address
 * of the layout record {@code WasmInstanceLayouts} baked, field 1 a
 * {@code TYPE_HASH_BUCKETS} array of slot values. Everything is emitted INLINE, so no
 * {@code FUNC_*} index moves and a program without instances stays byte-identical.
 *
 * <p>
 * {@code %obj-is} compares layout ADDRESSES: the table interns exactly one record per tag
 * per compilation, so address equality is tag equality and the test is a single
 * {@code i32.eq}.
 */
final class WasmInstanceCompiler {

	private WasmInstanceCompiler() {
	}

	/** {@code (%obj-new '<tag> v1 ... vn)}. */
	static void compileNew(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		String tag = quotedTag(args.get(1), LispNames.OBJ_NEW);
		requireGate(ctx, LispNames.OBJ_NEW, tag);
		LispLayout layout = ctx.closRegistry.findLayoutByTag(tag);
		if (layout == null) {
			throw new UnsupportedOperationException(LispNames.OBJ_NEW + ": unknown instance type " + tag);
		}
		int address = layoutAddress(ctx, tag);
		// capacity, not the declared slot count: a class a change-class can widen
		// reserves the target's slot count up front (so the ONE allocation shape serves
		// both layouts), and a type keeping machinery beside its declared slots
		// (LispLayout.SYNONYM_STREAM's reader closure) is handed that cell as an
		// ordinary trailing argument.
		int capacity = layout.capacity();
		int given = Math.min(args.size() - 2, capacity);
		int held = 0;
		for (int i = 0; i < given; i++) {
			if (!(args.get(i + 2) instanceof LispNil)) {
				held++;
			}
		}
		// The slots, whichever is fewer bytes. Every element on the stack for
		// array.new_fixed, nil where none is given: 4 bytes and 2 a nil. Or an array of
		// nils, 7 bytes, and where a value is not the literal nil the array's local, 7
		// bytes with the cast that reads it back as an array, and 10 bytes a store.
		// array.new_fixed is capped at 10000 operands.
		boolean fixed = capacity <= 10000 && (held == 0 ? capacity <= 1 : 2 * capacity < 10 + 12 * held);
		if (fixed || held == 0) {
			// The array is on the stack as its own type: no cast ahead of the struct.
			i32Const(ctx, address);
			if (!fixed) {
				emitNilSlots(ctx, capacity);
			}
			for (int i = 2; i < args.size(); i++) {
				// A surplus argument is still evaluated, left to right, then dropped --
				// the interpreter evaluates every argument before taking the slots.
				boolean surplus = i - 2 >= capacity;
				if (fixed || surplus) {
					WasmExprCompiler.compileExpr(args.get(i), ctx);
					if (surplus) {
						ctx.writer.write(Instruction.DROP);
					}
				}
			}
			if (fixed) {
				for (int i = given; i < capacity; i++) {
					refNull(ctx);
				}
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
				ctx.writer.writeUnsignedLeb128(capacity);
			}
			if (ctx.identitySlots.objects()) {
				i32Const(ctx, 0);
			}
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
			ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
			return;
		}
		emitNilSlots(ctx, capacity);
		int slotsSlot = ctx.allocTemp();
		setLocal(ctx, slotsSlot);
		for (int i = 2; i < args.size(); i++) {
			int index = i - 2;
			if (index >= capacity) {
				WasmExprCompiler.compileExpr(args.get(i), ctx);
				ctx.writer.write(Instruction.DROP);
			}
			else if (!(args.get(i) instanceof LispNil)) {
				getLocal(ctx, slotsSlot);
				castBuckets(ctx);
				i32Const(ctx, index);
				WasmExprCompiler.compileExpr(args.get(i), ctx);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
			}
		}
		i32Const(ctx, address);
		getLocal(ctx, slotsSlot);
		WasmEmitHelper.emitNewInstance(ctx);
	}

	// array.new $buckets (ref.null eq) capacity: every element nil.
	private static void emitNilSlots(WasmLispCompiler.Ctx ctx, int capacity) {
		refNull(ctx);
		i32Const(ctx, capacity);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	/**
	 * Wraps the raw stream HANDLE already on the stack into the OPEN stream value of
	 * {@link am.ik.rontolisp.LispLayout#STREAM}. Emitted at every stream producer when
	 * {@code ctx.usesStreamValues} is on -- which is exactly when
	 * {@code WasmEmitHelper.streamDesignator} emits the matching unwrap, so the two
	 * halves cannot disagree.
	 * @param ctx the compile context (two temporaries are allocated)
	 * @param kind one of {@code LispLayout.Kinds}
	 */
	static void emitWrapStream(WasmLispCompiler.Ctx ctx, String kind) {
		requireGate(ctx, LispNames.OBJ_NEW, LispLayout.STREAM_TAG);
		int address = layoutAddress(ctx, LispLayout.STREAM_TAG);
		int handleSlot = ctx.allocTemp();
		setLocal(ctx, handleSlot);
		refNull(ctx);
		i32Const(ctx, LispLayout.STREAM.capacity());
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		int slotsSlot = ctx.allocTemp();
		setLocal(ctx, slotsSlot);
		getLocal(ctx, slotsSlot);
		castBuckets(ctx);
		i32Const(ctx, 0);
		getLocal(ctx, handleSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(ctx, slotsSlot);
		castBuckets(ctx);
		i32Const(ctx, 1);
		// Through the ordinary keyword compilation, so the KIND slot holds exactly what
		// the makeTypeTest kind comparison reads back.
		WasmExprCompiler.compileExpr(new LispSymbol(kind), ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		int abilities = LispLayout.Abilities.ofKind(kind);
		if (abilities != 0) {
			getLocal(ctx, slotsSlot);
			castBuckets(ctx);
			i32Const(ctx, LispLayout.STREAM_ABILITY_CELL);
			WasmExprCompiler.compileExpr(new LispInteger(abilities), ctx);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		}
		i32Const(ctx, address);
		getLocal(ctx, slotsSlot);
		WasmEmitHelper.emitNewInstance(ctx);
	}

	/**
	 * {@code (%abilities-hold-p held needed)} over two fixnums:
	 * {@code (~held & needed) == 0}.
	 */
	static void compileAbilitiesHold(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		WasmEmitHelper.castI31GetS(ctx);
		i32Const(ctx, -1);
		ctx.writer.write(Instruction.I32_XOR);
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		WasmEmitHelper.castI31GetS(ctx);
		ctx.writer.write(Instruction.I32_AND);
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		WasmEmitHelper.emitTrue(ctx);
		ctx.writer.write(Instruction.ELSE);
		refNull(ctx);
		ctx.writer.write(Instruction.END);
	}

	/** {@code (%obj-ref obj <k>)}. */
	static void compileRef(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		LispVal failure = checkedFailure(args, 3, ctx);
		if (gateOff(ctx)) {
			// No instance can exist in this module: the object is still evaluated for
			// effect, and the read answers nil -- or fails, when it checks.
			evaluateForEffectThenNil(args.get(1), ctx);
			if (failure != null) {
				ctx.writer.write(Instruction.DROP);
				WasmExprCompiler.compileExpr(failure, ctx);
			}
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		if (failure == null) {
			pushSlots(ctx);
			if (args.get(2) instanceof LispInteger literal) {
				pushCellIndex(ctx, (int) literal.value());
			}
			else {
				// A computed index (standard-instance-access) counts from the front only.
				WasmExprCompiler.compileExpr(args.get(2), ctx);
				WasmEmitHelper.castI31GetS(ctx);
			}
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
			return;
		}
		int index = literalIndex(args.get(2), LispNames.OBJ_REF);
		emitChecked(ctx, failure, () -> {
			pushCellIndex(ctx, index);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		});
	}

	/** What the failure form of a shared store reads its object by. */
	private static final LispSymbol SHARED_OBJECT = new LispSymbol("%shared-object");

	/**
	 * At the size levels, a {@code defstruct} place's checked store -- its failure the
	 * generated {@code %struct-type-error} or {@code %struct-miss} of the object's
	 * variable and constants -- as a call of the module's one function for the slot and
	 * that failure ({@code WasmQuoteCompiler.sharedFunction}):
	 * {@code (object, value) -> value}, the store or the failure inside it. Only for a
	 * value that is an atom, as a place's is: one that runs code could set the variable
	 * the failure form reads. A frame more on the store, so the size levels' alone.
	 * @return whether the store was compiled
	 */
	private static boolean compileSharedSet(List<LispVal> args, LispVal failure, WasmLispCompiler.Ctx ctx) {
		if (!ctx.optimize.prefersSizeOverSpeed() || !(args.get(1) instanceof LispSymbol object)
				|| !(args.get(2) instanceof LispInteger) || args.get(3) instanceof LispCons) {
			return false;
		}
		LispVal shared = overSharedObject(failure, object);
		if (shared == null) {
			return false;
		}
		int index = literalIndex(args.get(2), LispNames.OBJ_SET);
		String key = (LispNames.OBJ_SET + " " + index + " " + shared.print()).intern();
		int function = WasmQuoteCompiler.sharedFunction(key, ctx, 2, body -> {
			body.bindLocal(SHARED_OBJECT.name(), 1);
			getLocal(body, 1);
			emitChecked(body, shared, () -> {
				pushCellIndex(body, index);
				getLocal(body, 2);
				body.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
				body.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
				getLocal(body, 2);
			});
		});
		refNull(ctx);
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		WasmExprCompiler.compileExpr(args.get(3), ctx);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(function);
		return true;
	}

	// The failure form with SHARED_OBJECT where it reads the object's variable, or null
	// when it is no call of the two generated failures (any other head may be a special
	// form, a macro or a function of the site's own scope) or reads anything else that
	// is no constant.
	private static @Nullable LispVal overSharedObject(LispVal failure, LispSymbol object) {
		if (!(failure instanceof LispCons call) || !call.isProperList() || !(call.car() instanceof LispSymbol head)
				|| !(LispNames.STRUCT_TYPE_ERROR_INTERNAL.equals(head.name())
						|| LispNames.STRUCT_MISS_INTERNAL.equals(head.name()))) {
			return null;
		}
		List<LispVal> parts = call.toList();
		LispVal shared = LispNil.INSTANCE;
		for (int i = parts.size() - 1; i > 0; i--) {
			LispVal operand = parts.get(i);
			if (operand instanceof LispSymbol symbol && !symbol.isKeyword()) {
				if (!symbol.name().equals(object.name())) {
					return null;
				}
				operand = SHARED_OBJECT;
			}
			else if (!(operand instanceof LispNil || operand instanceof LispTrue || operand instanceof LispString
					|| operand instanceof LispInteger || operand instanceof LispSymbol
					|| operand instanceof LispCons quoted && quoted.car() instanceof LispSymbol quote
							&& LispNames.isQuote(quote.name()))) {
				return null;
			}
			shared = new LispCons(operand, shared);
		}
		return new LispCons(parts.get(0), shared);
	}

	/**
	 * Over the slots array on the stack, pushes the i32 index of slot {@code k}:
	 * {@code k} itself, or, for a negative {@code k}, counted back from the array's end
	 * ({@link am.ik.rontolisp.LispLayout#TAIL_CELL}). Leaves {@code [slots, index]}.
	 */
	private static void pushCellIndex(WasmLispCompiler.Ctx ctx, int k) {
		if (k >= 0) {
			i32Const(ctx, k);
			return;
		}
		int slotsSlot = ctx.allocTemp();
		setLocal(ctx, slotsSlot);
		getLocal(ctx, slotsSlot);
		castBuckets(ctx);
		getLocal(ctx, slotsSlot);
		castBuckets(ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32Const(ctx, k);
		ctx.writer.write(Instruction.I32_ADD);
	}

	/**
	 * The failure form of a {@code defstruct} accessor's checked {@code %obj-ref} /
	 * {@code %obj-set} (the operand at {@code position}), or null when the site does not
	 * check or nothing could read what it signals: outside exception-handling mode the
	 * non-instance traps either way, so the site keeps the plain trapping cast.
	 */
	private static @Nullable LispVal checkedFailure(List<LispVal> args, int position, WasmLispCompiler.Ctx ctx) {
		return args.size() > position && ctx.ehMode ? args.get(position) : null;
	}

	/**
	 * Over the object on the stack: its slots array, then {@code access} (which leaves
	 * one value), when it is an instance -- in the ONE type test the plain site's cast
	 * makes -- else the {@code failure} form's value:
	 * {@code block (eqref -> eqref) block (eqref -> eqref) br_on_cast_fail 0 eqref
	 * (ref $instance); struct.get $instance 1; <access>; br 1 end drop <failure> end}.
	 */
	private static void emitChecked(WasmLispCompiler.Ctx ctx, LispVal failure, Runnable access) {
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.TYPE_CALLABLE_BASE);
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeSignedLeb128(WasmLispCompiler.TYPE_CALLABLE_BASE);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		ctx.writer.write(0x01); // the operand nullable, the cast not
		ctx.writer.writeUnsignedLeb128(0);
		ctx.writer.writeHeapType(Type.EQ);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
		ctx.writer.writeUnsignedLeb128(1);
		access.run();
		ctx.writer.write(Instruction.BR);
		ctx.writer.writeUnsignedLeb128(1);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.DROP);
		WasmExprCompiler.compileExpr(failure, ctx);
		ctx.writer.write(Instruction.END);
	}

	/**
	 * {@code (copy-structure s)} (CLHS 18.3): a FRESH {@code TYPE_INSTANCE} struct
	 * sharing the source's layout ADDRESS and an {@code array.copy} of its slots array --
	 * shares slot VALUES, not slot storage, with the original. Unlike the
	 * {@code copy-<name>} copier {@code expandDefstruct} generates per type, this
	 * argument's type is not known until run time, so it cannot go through
	 * {@code %obj-new}'s literal-tag path -- it reads the source's own layout address and
	 * clones its slots array directly instead, the one case in this file building an
	 * instance without a compile-time-known tag.
	 */
	static void compileCopyStructure(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		getLocal(ctx, objSlot);
		pushSlots(ctx);
		// srcSlot/dstSlot are declared eqref like every temp local here (`pushSlots`
		// narrowed the value to $buckets only for the ONE instruction that consumed it
		// off the stack); every later use re-narrows with `castBuckets`, exactly as
		// `compileNew`'s `slotsSlot` does before each `ARRAY_SET`.
		int srcSlot = ctx.allocTemp();
		setLocal(ctx, srcSlot);
		getLocal(ctx, srcSlot);
		castBuckets(ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		refI31(ctx);
		int lenSlot = ctx.allocTemp();
		setLocal(ctx, lenSlot);
		// dst = array.new $buckets (ref.null eq) len
		refNull(ctx);
		getIndex(ctx, lenSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		int dstSlot = ctx.allocTemp();
		setLocal(ctx, dstSlot);
		// array.copy $buckets $buckets dst 0 src 0 len
		getLocal(ctx, dstSlot);
		castBuckets(ctx);
		i32Const(ctx, 0);
		getLocal(ctx, srcSlot);
		castBuckets(ctx);
		i32Const(ctx, 0);
		getIndex(ctx, lenSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(ctx, objSlot);
		pushLayoutAddress(ctx);
		getLocal(ctx, dstSlot);
		WasmEmitHelper.emitNewInstance(ctx);
	}

	/**
	 * {@code (%obj-become obj '<tag>)}: stores the new layout address into field 0, so
	 * the instance IS one of the new type from here on, and yields the instance. The
	 * slots array is untouched -- construction reserved
	 * {@link am.ik.rontolisp.LispLayout#capacity()} elements for exactly this, which is
	 * why field 0 is mutable (see {@code WasmLispCompiler.INSTANCE_TYPE_COUNT}).
	 */
	static void compileBecome(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		String tag = quotedTag(args.get(2), LispNames.OBJ_BECOME);
		requireGate(ctx, LispNames.OBJ_BECOME, tag);
		int address = layoutAddress(ctx, tag);
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		i32Const(ctx, address);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
		ctx.writer.writeUnsignedLeb128(0);
		getLocal(ctx, objSlot);
	}

	/**
	 * {@code (%obj-set obj <k> v)}, returning the value written; with a fifth operand, a
	 * {@code defstruct} accessor place's checked store ({@link #compileRef}), whose check
	 * follows the object AND the value.
	 *
	 * <p>
	 * The unchecked store compiles with the gate off too: no operand can be an instance
	 * then, so the operands are evaluated and the store traps, as the instance cast traps
	 * on a non-instance with the gate on. A library may so write a reserved cell behind
	 * an {@code %obj-is} test without knowing whether the module builds instances.
	 */
	static void compileSet(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx) && args.size() <= 4) {
			WasmExprCompiler.compileExpr(args.get(1), ctx);
			ctx.writer.write(Instruction.DROP);
			WasmExprCompiler.compileExpr(args.get(3), ctx);
			ctx.writer.write(Instruction.DROP);
			ctx.writer.write(Instruction.UNREACHABLE);
			return;
		}
		if (gateOff(ctx)) {
			throw new UnsupportedOperationException(
					LispNames.OBJ_SET + " reached the compiler with no instance type emitted");
		}
		LispVal failure = checkedFailure(args, 4, ctx);
		if (failure != null && compileSharedSet(args, failure, ctx)) {
			return;
		}
		// The object is evaluated before the index and the value, as in the interpreter.
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		boolean computedIndex = !(args.get(2) instanceof LispInteger) && failure == null;
		int indexSlot = -1;
		if (computedIndex) {
			WasmExprCompiler.compileExpr(args.get(2), ctx);
			indexSlot = ctx.allocTemp();
			setLocal(ctx, indexSlot);
		}
		WasmExprCompiler.compileExpr(args.get(3), ctx);
		int valSlot = ctx.allocTemp();
		setLocal(ctx, valSlot);
		getLocal(ctx, objSlot);
		int computedSlot = indexSlot;
		Runnable store = () -> {
			if (computedIndex) {
				getLocal(ctx, computedSlot);
				WasmEmitHelper.castI31GetS(ctx);
			}
			else {
				pushCellIndex(ctx, literalIndex(args.get(2), LispNames.OBJ_SET));
			}
			getLocal(ctx, valSlot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
			getLocal(ctx, valSlot);
		};
		if (failure == null) {
			pushSlots(ctx);
			store.run();
		}
		else {
			emitChecked(ctx, failure, store);
		}
	}

	/** {@code (%obj-is obj '<tag1> '<tag2> ...)}. */
	static void compileIs(LispCons cons, WasmLispCompiler.Ctx ctx) {
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(cons.toList().get(1), ctx);
			return;
		}
		emitIsI32(cons, ctx);
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	/**
	 * {@link #compileIs} as the raw i32 truth a test position consumes
	 * ({@link WasmConditionCompiler}): non-0 exactly when the object is an instance of
	 * one of the tags.
	 * @param cons the {@code %obj-is} form
	 * @param ctx the compile context
	 */
	static void emitIsI32(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		emitIsI32(ctx, objSlot, args.subList(2, args.size()));
	}

	/**
	 * Whether the object in {@code objSlot} is an instance of one of the quoted
	 * {@code tags}, as an i32: its record's address against each run of theirs, an
	 * equality where the run is one record. At the size levels a run is a call. At the
	 * speed levels one run is one type test, five bytes more than the test and the cast
	 * it replaces: {@code block (result i32) block (result eqref) local.get obj;
	 * br_on_cast_fail 0 eqref (ref $instance); struct.get $instance 0; i32.const address;
	 * i32.eq; br 1 end drop; i32.const 0 end}. A module no instance can exist in answers
	 * 0.
	 * @param ctx the compile context
	 * @param objSlot the local holding the object
	 * @param tags the quoted tags
	 */
	static void emitIsI32(WasmLispCompiler.Ctx ctx, int objSlot, List<LispVal> tags) {
		java.util.Set<Integer> addresses = new java.util.HashSet<>();
		for (LispVal tag : tags) {
			// A tag no registered layout carries can never match; the interpreter
			// answers nil for it too.
			Integer address = gateOff(ctx) ? null : ctx.layoutAddresses.get(quotedTag(tag, LispNames.OBJ_IS));
			if (address != null) {
				addresses.add(address);
			}
		}
		if (addresses.isEmpty()) {
			i32Const(ctx, 0);
			return;
		}
		List<Run> runs = runsOf(ctx.layoutRecords, addresses);
		if (ctx.optimize.prefersSizeOverSpeed()) {
			emitInRuns(ctx, objSlot, runs);
			return;
		}
		if (runs.size() == 1 && WasmIntFusionCompiler.speedTradesEnabled(ctx)) {
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.write(Type.I32);
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.writeRefType(true, Type.EQ);
			getLocal(ctx, objSlot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
			ctx.writer.write(0x01); // the operand nullable, the cast not
			ctx.writer.writeUnsignedLeb128(0);
			ctx.writer.writeHeapType(Type.EQ);
			ctx.writer.writeHeapType(ctx.instanceTypeIndex);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
			ctx.writer.writeUnsignedLeb128(0);
			emitInRun(ctx, runs.get(0));
			ctx.writer.write(Instruction.BR);
			ctx.writer.writeUnsignedLeb128(1);
			ctx.writer.write(Instruction.END);
			ctx.writer.write(Instruction.DROP);
			i32Const(ctx, 0);
			ctx.writer.write(Instruction.END);
			return;
		}
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.IF);
		ctx.writer.write(Type.I32);
		for (int i = 0; i < runs.size(); i++) {
			getLocal(ctx, objSlot);
			pushLayoutAddress(ctx);
			emitInRun(ctx, runs.get(i));
			if (i > 0) {
				ctx.writer.write(Instruction.I32_OR);
			}
		}
		ctx.writer.write(Instruction.ELSE);
		i32Const(ctx, 0);
		ctx.writer.write(Instruction.END);
	}

	/** The bytes of a run's test by a call, and of a call that names a table of runs. */
	private static final int RUN_CALL_BYTES = 10;

	/** What the function that reads the tables is, in bytes. */
	private static final int TABLE_READER_BYTES = 75;

	// Whether the object is an instance of one of the runs, at the size levels: a call a
	// run, or one that names a table of them (tabulatesRuns).
	private static void emitInRuns(WasmLispCompiler.Ctx ctx, int objSlot, List<Run> runs) {
		Map<java.nio.ByteBuffer, Integer> tables = ctx.runTables;
		if (tables != null && savedByTable(runs, ctx.layoutRecords) > 0) {
			byte[] table = counts(runs, ctx.layoutRecords[0]);
			getLocal(ctx, objSlot);
			i32Const(ctx, tables.computeIfAbsent(java.nio.ByteBuffer.wrap(table),
					counts -> ctx.stringTable.appendShakeableBlob(table)));
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.OBJ_AMONG);
			return;
		}
		for (int i = 0; i < runs.size(); i++) {
			Run run = runs.get(i);
			getLocal(ctx, objSlot);
			i32Const(ctx, run.start());
			if (run.span() > 0) {
				WasmEmitHelper.number(ctx, run.span());
			}
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_BULK_BASE
					+ (run.span() > 0 ? WasmBulkRuntimeBuilder.OBJ_IN : WasmBulkRuntimeBuilder.OBJ_IS));
			if (i > 0) {
				ctx.writer.write(Instruction.I32_OR);
			}
		}
	}

	/**
	 * Whether the tests of a program that ask after several runs of numbers name a table
	 * of them in the data, at the size levels ({@link WasmBulkRuntimeBuilder#OBJ_AMONG}):
	 * where the bytes that saves are four times the reader's of the tables, for a test
	 * may stand in a body the shake drops, and a table hardly packs.
	 * @param census the program's symbols
	 * @param layoutAddresses the numbers and the records' addresses, by tag
	 * @return whether they do
	 */
	static boolean tabulatesRuns(SymbolCensus census, Map<String, Integer> layoutAddresses) {
		int[] records = layoutAddresses.values().stream().mapToInt(Integer::intValue).sorted().toArray();
		java.util.Set<java.util.Set<Integer>> tests = new java.util.HashSet<>();
		for (String operator : List.of(LispNames.OBJ_WHICH, LispNames.OBJ_IS)) {
			for (LispVal form : census.formsHolding(0, operator)) {
				LispTrees.anyCons(form, cons -> {
					if (cons.car() instanceof LispSymbol head && operator.equals(head.name())) {
						tests.add(askedOf(cons, layoutAddresses));
					}
					return false;
				});
			}
		}
		return tests.stream().mapToInt(asked -> Math.max(savedByTable(runsOf(records, asked), records), 0)).sum() > 4
				* TABLE_READER_BYTES;
	}

	// The layouts a test asks after: %obj-is by its tags, %obj-which by its only clause.
	private static java.util.Set<Integer> askedOf(LispCons test, Map<String, Integer> layoutAddresses) {
		LispVal quoted = test.cdr() instanceof LispCons arguments ? arguments.cdr() : LispNil.INSTANCE;
		if (LispNames.OBJ_WHICH.equals(((LispSymbol) test.car()).name())
				&& (!(quoted instanceof LispCons only) || only.cdr() instanceof LispCons)) {
			return java.util.Set.of();
		}
		java.util.Set<Integer> asked = new java.util.HashSet<>();
		LispTrees.anyCons(quoted, cons -> {
			Integer address = cons.car() instanceof LispSymbol tag ? layoutAddresses.get(tag.name()) : null;
			if (address != null) {
				asked.add(address);
			}
			return false;
		});
		return asked;
	}

	// What a table of runs saves over a call each. Only numbers are counted in one.
	private static int savedByTable(List<Run> runs, int[] records) {
		return runs.size() < 2 || runs.get(runs.size() - 1).start() >= 0 ? 0
				: RUN_CALL_BYTES * (runs.size() - 1) - counts(runs, records[0]).length;
	}

	/**
	 * Runs of numbers as {@link WasmBulkRuntimeBuilder#OBJ_AMONG} reads them: from the
	 * last number down to the first, how many are in no run and how many are in one, in
	 * turn, a byte each. More than a byte holds are cut by none of the other kind.
	 */
	private static byte[] counts(List<Run> runs, int first) {
		java.io.ByteArrayOutputStream counts = new java.io.ByteArrayOutputStream();
		int above = WasmInstanceLayouts.LAST_NUMBER + 1;
		for (int i = runs.size() - 1; i >= 0; i--) {
			int start = runs.get(i).start();
			int end = start + Math.max(runs.get(i).span(), 1);
			count(counts, above - end);
			count(counts, end - start);
			above = start;
		}
		count(counts, above - first);
		return counts.toByteArray();
	}

	private static void count(java.io.ByteArrayOutputStream counts, int count) {
		int left = count;
		for (; left > 0xFF; left -= 0xFF) {
			counts.write(0xFF);
			counts.write(0);
		}
		counts.write(left);
	}

	/**
	 * Layout records no other stands among: the address of the first, and the bytes from
	 * there to the record behind them, 0 for one record, which is that address alone.
	 */
	private record Run(int start, int span) {
	}

	private static List<Run> runsOf(int[] records, java.util.Set<Integer> addresses) {
		int[] at = addresses.stream()
			.mapToInt(address -> java.util.Arrays.binarySearch(records, address))
			.sorted()
			.toArray();
		List<Run> runs = new java.util.ArrayList<>();
		for (int i = 0; i < at.length;) {
			int first = at[i];
			int last = first;
			while (++i < at.length && at[i] == last + 1) {
				last++;
			}
			int behind = last + 1 < records.length && records[last] >= 0 ? records[last + 1] : records[last] + 1;
			runs.add(new Run(records[first], last == first ? 0 : behind - records[first]));
		}
		return runs;
	}

	// Whether the address on the stack is in the run.
	private static void emitInRun(WasmLispCompiler.Ctx ctx, Run run) {
		i32Const(ctx, run.start());
		if (run.span() == 0) {
			ctx.writer.write(Instruction.I32_EQ);
			return;
		}
		ctx.writer.write(Instruction.I32_SUB);
		i32Const(ctx, run.span());
		ctx.writer.write(Instruction.I32_LT_U);
	}

	/**
	 * {@code (%obj-which obj '(<tag> ...) ...)}: the index of the first clause listing
	 * the instance's tag, as a fixnum, or nil.
	 * @param cons the {@code %obj-which} form
	 * @param ctx the compile context
	 */
	static void compileWhich(LispCons cons, WasmLispCompiler.Ctx ctx) {
		emitWhich(cons, ctx, false);
	}

	/**
	 * {@link #compileWhich} as the raw i32 truth a test position consumes: non-0 exactly
	 * when some clause lists the instance's tag.
	 * @param cons the {@code %obj-which} form
	 * @param ctx the compile context
	 */
	static void emitWhichI32(LispCons cons, WasmLispCompiler.Ctx ctx) {
		emitWhich(cons, ctx, true);
	}

	/**
	 * The clause of each layout, as a search over their records' addresses and their
	 * numbers ({@link WasmInstanceLayouts}): the layout of the object is read once, into
	 * an i64 scratch local, and a binary search over the runs of records answering one
	 * clause -- the records of a class and the classes under it, written one after
	 * another, are one run -- finds its clause. A test of {@code n} tags costs
	 * {@code log2} of the runs in compares, where {@code %obj-is} costs {@code n}.
	 * Numbers one after another whose clauses follow each other as they do are one run
	 * too, which computes its clause. A tag no baked record carries is in no run (nothing
	 * is an instance of it); an address past the runs answers nil.
	 *
	 * <pre>
	 * local.get obj  ref.test $instance
	 * if (result eqref)                       ;; i32 in a test position
	 *   local.get obj  ref.cast $instance  struct.get $instance 0  i64.extend_i32_s  local.set $k
	 *   ;; a split:  local.get $k  i64.const START  i64.lt_s  if (result eqref) ... else ... end
	 *   ;; a run:    i32.const CLAUSE  ref.i31  (ref.null eq where no clause)
	 *   ;;           local.get $k  i64.const START-CLAUSE  i64.sub  i32.wrap_i64  ref.i31
	 * else ref.null eq end
	 * </pre>
	 */
	private static void emitWhich(LispCons cons, WasmLispCompiler.Ctx ctx, boolean asI32) {
		List<LispVal> args = cons.toList();
		Map<Integer, Integer> clauseOf = new HashMap<>();
		if (!gateOff(ctx)) {
			for (int i = 2; i < args.size(); i++) {
				for (String tag : quotedTags(args.get(i), LispNames.OBJ_WHICH)) {
					Integer address = ctx.layoutAddresses.get(tag);
					if (address != null) {
						clauseOf.putIfAbsent(address, asI32 ? 0 : i - 2);
					}
				}
			}
		}
		if (clauseOf.isEmpty()) {
			WasmExprCompiler.compileExpr(args.get(1), ctx);
			ctx.writer.write(Instruction.DROP);
			if (asI32) {
				i32Const(ctx, 0);
			}
			else {
				refNull(ctx);
			}
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		if (ctx.asyncResume != null) {
			// a resume body declares no i64 scratch local: the clauses tested in turn
			emitClausesInTurn(ctx, objSlot, args.subList(2, args.size()), 0, asI32);
			return;
		}
		if (asI32 && ctx.optimize.prefersSizeOverSpeed()) {
			emitInRuns(ctx, objSlot, runsOf(ctx.layoutRecords, clauseOf.keySet()));
			return;
		}
		List<Clauses> runs = joined(runs(ctx, clauseOf));
		int savedI64Locals = ctx.nextI64Local;
		int key = ctx.allocI64Temp();
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.IF);
		writeResultType(ctx, asI32);
		ctx.wasmCtrlDepth++;
		getLocal(ctx, objSlot);
		pushLayoutAddress(ctx);
		ctx.writer.write(Instruction.I64_EXTEND_S_I32);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(key);
		if (!asI32 && searchesATable(ctx, runs)) {
			emitRunTable(ctx, runs, key);
		}
		else {
			emitRunNode(am.ik.rontolisp.compiler.NameDispatch
				.searchTree(runs.stream().mapToLong(Clauses::start).toArray(), 1), runs, key, ctx, asI32);
		}
		ctx.writer.write(Instruction.ELSE);
		emitClause(ctx, -1, asI32);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
		ctx.nextI64Local = savedI64Locals;
	}

	/**
	 * Layouts no other stands among and the clause each answers: the clause, or one more
	 * for each layout behind the first.
	 *
	 * @param start the first layout
	 * @param clause its clause, -1 answering nil
	 * @param following whether the clauses follow each other
	 */
	private record Clauses(long start, int clause, boolean following) {
	}

	/**
	 * Runs with those of one layout and the next clause each joined. Only numbers are one
	 * after another: the bytes of a record are between two addresses.
	 */
	private static List<Clauses> joined(List<Clauses> runs) {
		List<Clauses> joined = new java.util.ArrayList<>();
		for (int i = 0; i < runs.size();) {
			Clauses first = runs.get(i);
			int count = 1;
			while (i + count < runs.size() && first.clause() >= 0
					&& runs.get(i + count).start() == first.start() + count
					&& runs.get(i + count).clause() == first.clause() + count) {
				count++;
			}
			// the last of them is one layout where the run behind it starts at the next
			if (count > 1 && (i + count == runs.size() || runs.get(i + count).start() != first.start() + count)) {
				count--;
			}
			joined.add(count == 1 ? first : new Clauses(first.start(), first.clause(), true));
			i += count;
		}
		return joined;
	}

	/**
	 * The runs from which a search of clauses is a loop over a table in the data, at the
	 * levels that give up speed for size: a run is five bytes there where a split and its
	 * leaf are some sixteen of code, which an engine compiling a function at its first
	 * call compiles whole. Below it the tree stays, a test or a dispatch a program runs
	 * often being a few compares the processor predicts.
	 */
	static final int RUN_TABLE_MIN = 32;

	/** The bytes of a run in a table: its start, then its clause. */
	private static final int RUN_BYTES = 5;

	/** What a run's start in a table is below, and not below its negative. */
	private static final int START_LIMIT = 1 << 23;

	/** The clause a table writes for a run answering nil. */
	private static final int NO_CLAUSE = 0xFFFF;

	/**
	 * What a table adds to the clause of a run whose clauses follow each other, above
	 * every clause it writes.
	 */
	private static final int FOLLOWING = 0x8000;

	private static boolean searchesATable(WasmLispCompiler.Ctx ctx, List<Clauses> runs) {
		return ctx.optimize.prefersSizeOverSpeed() && runs.size() >= RUN_TABLE_MIN
				&& runs.stream()
					.allMatch(run -> run.start() >= -START_LIMIT && run.start() < START_LIMIT
							&& run.clause() < NO_CLAUSE - FOLLOWING);
	}

	/**
	 * The search of {@link #emitRunNode} as a loop over the runs written in the data,
	 * each its start in three bytes and its clause in two ({@link #NO_CLAUSE} for nil,
	 * {@link #FOLLOWING}), in order: the last run starting at or below the key answers.
	 * No layout is below the first, so the loop never reads its start.
	 *
	 * <pre>
	 * i64.const 0  local.set $lo   i64.const N  local.set $hi
	 * loop
	 *   local.get $lo  local.get $hi  i64.add  i64.const 1  i64.shr_u  local.tee $mid
	 *   local.get $lo  i64.ne
	 *   if
	 *     i32.const TABLE  local.get $mid  i64.const 5  i64.mul  i32.wrap_i64  i32.add
	 *     i64.load32_u  i64.const 40  i64.shl  i64.const 40  i64.shr_s  local.get $k  i64.gt_s
	 *     if  local.get $mid  local.set $hi  else  local.get $mid  local.set $lo  end
	 *     br 1
	 *   end
	 * end
	 * i32.const TABLE  local.get $lo  i64.const 5  i64.mul  i32.wrap_i64  i32.add
	 * i64.load16_u offset=3  local.tee $mid  i64.const 0xFFFF  i64.eq
	 * if (result eqref)  ref.null eq  else
	 *   ;; where the clauses of a run follow each other:
	 *   local.get $mid  i64.const 0x8000  i64.ge_u
	 *   if  local.get $mid  i64.const 0x8000  i64.sub  local.get $k  i64.add  START  i64.sub  local.set $mid  end
	 *   local.get $mid  i32.wrap_i64  ref.i31
	 * end
	 * </pre>
	 *
	 * The table's address is the one {@code i32.const} of the loop: what keeps its bytes
	 * through the data's shake, and every other constant an {@code i64}, which is no
	 * address ({@code WasmTreeShaker.DroppableDataRange}).
	 */
	private static void emitRunTable(WasmLispCompiler.Ctx ctx, List<Clauses> runs, int key) {
		byte[] table = new byte[runs.size() * RUN_BYTES];
		for (int i = 0; i < runs.size(); i++) {
			long start = runs.get(i).start();
			int clause = runs.get(i).clause() < 0 ? NO_CLAUSE
					: runs.get(i).clause() + (runs.get(i).following() ? FOLLOWING : 0);
			table[i * RUN_BYTES] = (byte) start;
			table[i * RUN_BYTES + 1] = (byte) (start >>> 8);
			table[i * RUN_BYTES + 2] = (byte) (start >>> 16);
			table[i * RUN_BYTES + 3] = (byte) clause;
			table[i * RUN_BYTES + 4] = (byte) (clause >>> 8);
		}
		int address = ctx.stringTable.appendShakeableBlob(table);
		int lo = ctx.allocI64Temp();
		int hi = ctx.allocI64Temp();
		int mid = ctx.allocI64Temp();
		am.ik.wasm.WasmWriter w = ctx.writer;
		i64Const(ctx, 0);
		setI64(ctx, lo);
		i64Const(ctx, runs.size());
		setI64(ctx, hi);
		w.write(Instruction.LOOP, 0x40);
		getI64(ctx, lo);
		getI64(ctx, hi);
		w.write(Instruction.I64_ADD);
		i64Const(ctx, 1);
		w.write(Instruction.I64_SHR_U);
		w.write(Instruction.TEE_LOCAL);
		ctx.writeI64LocalIndex(mid);
		getI64(ctx, lo);
		w.write(Instruction.I64_NE);
		w.write(Instruction.IF, 0x40);
		pushRunStart(ctx, address, mid);
		getI64(ctx, key);
		w.write(Instruction.I64_GT_S);
		w.write(Instruction.IF, 0x40);
		getI64(ctx, mid);
		setI64(ctx, hi);
		w.write(Instruction.ELSE);
		getI64(ctx, mid);
		setI64(ctx, lo);
		w.write(Instruction.END);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		pushRunAddress(ctx, address, lo);
		w.write(Instruction.I64_LOAD16_U, 0x00, 0x03);
		w.write(Instruction.TEE_LOCAL);
		ctx.writeI64LocalIndex(mid);
		i64Const(ctx, NO_CLAUSE);
		w.write(Instruction.I64_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		refNull(ctx);
		w.write(Instruction.ELSE);
		if (runs.stream().anyMatch(Clauses::following)) {
			getI64(ctx, mid);
			i64Const(ctx, FOLLOWING);
			w.write(Instruction.I64_GE_U);
			w.write(Instruction.IF, 0x40);
			getI64(ctx, mid);
			i64Const(ctx, FOLLOWING);
			w.write(Instruction.I64_SUB);
			getI64(ctx, key);
			w.write(Instruction.I64_ADD);
			pushRunStart(ctx, address, lo);
			w.write(Instruction.I64_SUB);
			setI64(ctx, mid);
			w.write(Instruction.END);
		}
		getI64(ctx, mid);
		w.write(Instruction.I32_WRAP_I64);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END);
	}

	// The start of the run a local numbers: three bytes, signed.
	private static void pushRunStart(WasmLispCompiler.Ctx ctx, int table, int index) {
		pushRunAddress(ctx, table, index);
		ctx.writer.write(Instruction.I64_LOAD32_U, 0x00, 0x00);
		i64Const(ctx, 40);
		ctx.writer.write(Instruction.I64_SHL);
		i64Const(ctx, 40);
		ctx.writer.write(Instruction.I64_SHR_S);
	}

	// The address of the run a local numbers: table + index * 5.
	private static void pushRunAddress(WasmLispCompiler.Ctx ctx, int table, int index) {
		i32Const(ctx, table);
		getI64(ctx, index);
		i64Const(ctx, RUN_BYTES);
		ctx.writer.write(Instruction.I64_MUL);
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.I32_ADD);
	}

	private static void getI64(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(slot);
	}

	private static void setI64(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
	}

	private static void i64Const(WasmLispCompiler.Ctx ctx, long value) {
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(value);
	}

	/**
	 * The runs of layouts answering one clause, in the order of their numbers and their
	 * records' addresses. No layout is below the first; the last, answering nil, starts
	 * past the last one a clause lists.
	 */
	private static List<Clauses> runs(WasmLispCompiler.Ctx ctx, Map<Integer, Integer> clauseOf) {
		int[] addresses = ctx.layoutRecords;
		int first = -1;
		int last = -1;
		for (int i = 0; i < addresses.length; i++) {
			if (clauseOf.containsKey(addresses[i])) {
				if (first < 0) {
					first = i;
				}
				last = i;
			}
		}
		List<Clauses> runs = new java.util.ArrayList<>();
		if (first < 0) {
			runs.add(new Clauses(0, -1, false));
			return runs;
		}
		if (addresses[first] > 0) {
			runs.add(new Clauses(Math.min(0, addresses[0]), -1, false));
		}
		else if (first > 0) {
			runs.add(new Clauses(addresses[0], -1, false));
		}
		for (int i = first; i <= last; i++) {
			int clause = clauseOf.getOrDefault(addresses[i], -1);
			if (runs.isEmpty() || runs.get(runs.size() - 1).clause() != clause) {
				runs.add(new Clauses(addresses[i], clause, false));
			}
		}
		runs.add(new Clauses(addresses[last] + 1L, -1, false));
		return runs;
	}

	private static void emitRunNode(am.ik.rontolisp.compiler.NameDispatch.Node node, List<Clauses> runs, int key,
			WasmLispCompiler.Ctx ctx, boolean asI32) {
		switch (node) {
			case am.ik.rontolisp.compiler.NameDispatch.Split split -> {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writeI64LocalIndex(key);
				ctx.writer.write(Instruction.I64_CONST);
				ctx.writer.writeSignedLeb128(split.pivot());
				if (asI32 && split.below() instanceof am.ik.rontolisp.compiler.NameDispatch.Leaf below
						&& split.atOrAbove() instanceof am.ik.rontolisp.compiler.NameDispatch.Leaf above
						&& (runs.get(below.from()).clause() >= 0) != (runs.get(above.from()).clause() >= 0)) {
					// Two leaves that disagree: the compare is the answer.
					ctx.writer
						.write(runs.get(below.from()).clause() >= 0 ? Instruction.I64_LT_S : Instruction.I64_GE_S);
					return;
				}
				ctx.writer.write(Instruction.I64_LT_S);
				ctx.writer.write(Instruction.IF);
				writeResultType(ctx, asI32);
				ctx.wasmCtrlDepth++;
				emitRunNode(split.below(), runs, key, ctx, asI32);
				ctx.writer.write(Instruction.ELSE);
				emitRunNode(split.atOrAbove(), runs, key, ctx, asI32);
				ctx.wasmCtrlDepth--;
				ctx.writer.write(Instruction.END);
			}
			case am.ik.rontolisp.compiler.NameDispatch.Leaf leaf -> {
				Clauses run = runs.get(leaf.from());
				if (!run.following()) {
					emitClause(ctx, run.clause(), asI32);
					return;
				}
				getI64(ctx, key);
				i64Const(ctx, run.start() - run.clause());
				ctx.writer.write(Instruction.I64_SUB);
				ctx.writer.write(Instruction.I32_WRAP_I64);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			}
		}
	}

	// The clauses tested one after another, each with %obj-is's test of its tags.
	private static void emitClausesInTurn(WasmLispCompiler.Ctx ctx, int objSlot, List<LispVal> clauses, int at,
			boolean asI32) {
		if (at == clauses.size()) {
			emitClause(ctx, -1, asI32);
			return;
		}
		List<LispVal> tags = new java.util.ArrayList<>();
		for (String tag : quotedTags(clauses.get(at), LispNames.OBJ_WHICH)) {
			tags.add(new LispCons(ReaderSymbols.QUOTE, new LispCons(new LispSymbol(tag), LispNil.INSTANCE)));
		}
		emitIsI32(ctx, objSlot, tags);
		ctx.writer.write(Instruction.IF);
		writeResultType(ctx, asI32);
		ctx.wasmCtrlDepth++;
		emitClause(ctx, at, asI32);
		ctx.writer.write(Instruction.ELSE);
		emitClausesInTurn(ctx, objSlot, clauses, at + 1, asI32);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
	}

	private static void emitClause(WasmLispCompiler.Ctx ctx, int clause, boolean asI32) {
		if (asI32) {
			i32Const(ctx, clause >= 0 ? 1 : 0);
		}
		else if (clause >= 0) {
			i32Const(ctx, clause);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		else {
			refNull(ctx);
		}
	}

	private static void writeResultType(WasmLispCompiler.Ctx ctx, boolean asI32) {
		if (asI32) {
			ctx.writer.write(Type.I32);
		}
		else {
			ctx.writer.writeRefType(true, Type.EQ);
		}
	}

	/** The tags of a clause, a literal quoted list of symbols. */
	private static List<String> quotedTags(LispVal form, String name) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest) {
			List<String> tags = new java.util.ArrayList<>();
			for (LispVal tag = rest.car(); tag instanceof LispCons list; tag = list.cdr()) {
				if (!(list.car() instanceof LispSymbol symbol)) {
					throw new UnsupportedOperationException(
							name + " expects a quoted list of tags, got " + form.print());
				}
				tags.add(symbol.name());
			}
			return tags;
		}
		throw new UnsupportedOperationException(name + " expects a quoted list of tags, got " + form.print());
	}

	/**
	 * Slot {@code index} of the object in {@code objSlot} when it is an instance, in one
	 * type test, else what {@code miss} leaves: {@link #emitChecked}'s shape over a
	 * local.
	 * @param ctx the compile context
	 * @param objSlot the local holding the object
	 * @param index the slot's index
	 * @param miss emits the value of a read of anything else
	 */
	static void emitReadOr(WasmLispCompiler.Ctx ctx, int objSlot, int index, Runnable miss) {
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeRefType(true, Type.EQ);
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeRefType(true, Type.EQ);
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		ctx.writer.write(0x01); // the operand nullable, the cast not
		ctx.writer.writeUnsignedLeb128(0);
		ctx.writer.writeHeapType(Type.EQ);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
		ctx.writer.writeUnsignedLeb128(1);
		pushCellIndex(ctx, index);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		ctx.writer.write(Instruction.BR);
		ctx.writer.writeUnsignedLeb128(1);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.DROP);
		miss.run();
		ctx.writer.write(Instruction.END);
	}

	/**
	 * Slot {@code index} of the object in {@code objSlot}, which a declaration says is an
	 * instance: the cast traps on anything else.
	 * @param ctx the compile context
	 * @param objSlot the local holding the object
	 * @param index the slot's index
	 */
	static void emitRead(WasmLispCompiler.Ctx ctx, int objSlot, int index) {
		getLocal(ctx, objSlot);
		pushSlots(ctx);
		pushCellIndex(ctx, index);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	/**
	 * {@return whether an instance can exist in this module}
	 * @param ctx the compile context
	 */
	static boolean instancesExist(WasmLispCompiler.Ctx ctx) {
		return !gateOff(ctx);
	}

	/**
	 * {@code (%obj-tag obj)}: the tag symbol, or nil for a non-instance;
	 * {@code (%obj-tag obj t)} for an instance of no bare structure, whose layout is a
	 * record's address.
	 */
	static void compileTag(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileLayoutSymbol(cons, ctx, false);
	}

	/**
	 * Pushes whether two variables' values are of one type, which
	 * {@code (equal (%obj-tag a) (%obj-tag b))} asks: a tag has one layout. Two values
	 * that are no instances are of one, as their tags are both nil. Only where a bare
	 * structure has no tag to read: elsewhere reading the two is the smaller, by the code
	 * the module shares.
	 * @param args the {@code equal} form's elements
	 * @param ctx the compile context
	 * @return {@code false}, with nothing pushed, where the form is another
	 */
	static boolean tryEmitSameTag(List<LispVal> args, WasmLispCompiler.Ctx ctx) {
		if (gateOff(ctx) || !ctx.layoutFormat.numbers() || args.size() != 3 || !isTagOfVariable(args.get(1))
				|| !isTagOfVariable(args.get(2))) {
			return false;
		}
		for (LispVal tag : args.subList(1, 3)) {
			WasmExprCompiler.compileExpr(((LispCons) tag).toList().get(1), ctx);
			int objSlot = ctx.allocTemp();
			setLocal(ctx, objSlot);
			getLocal(ctx, objSlot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			ctx.writer.writeHeapType(ctx.instanceTypeIndex);
			ctx.writer.write(Instruction.IF);
			ctx.writer.write(Type.I32);
			pushLayout(ctx, objSlot);
			ctx.writer.write(Instruction.ELSE);
			i32Const(ctx, 0);
			ctx.writer.write(Instruction.END);
		}
		ctx.writer.write(Instruction.I32_EQ);
		return true;
	}

	private static boolean isTagOfVariable(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.OBJ_TAG.equals(head.name()) && cons.cdr() instanceof LispCons object
				&& object.car() instanceof LispSymbol && object.cdr() instanceof LispNil;
	}

	/** {@code (%obj-type obj)}: the type's name, or nil for a non-instance. */
	static void compileType(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileLayoutSymbol(cons, ctx, true);
	}

	/**
	 * {@code (%obj-bare-name obj)}: the name of the bare structure an object is of, a
	 * string, or nil for any other value.
	 */
	static void compileBareName(LispCons cons, WasmLispCompiler.Ctx ctx) {
		LispVal object = cons.toList().get(1);
		if (gateOff(ctx) || !ctx.layoutFormat.hasBare()) {
			evaluateForEffectThenNil(object, ctx);
			return;
		}
		WasmExprCompiler.compileExpr(object, ctx);
		if (ctx.layoutFormat.numbers()) {
			refNull(ctx);
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.BARE_NAME);
			return;
		}
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.IF);
		ctx.writer.write(Type.I32);
		pushLayout(ctx, objSlot);
		ctx.layoutFormat.kind(ctx.writer);
		i32Const(ctx, WasmInstanceLayouts.KIND_BARE);
		ctx.writer.write(Instruction.I32_EQ);
		ctx.writer.write(Instruction.ELSE);
		i32Const(ctx, 0);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		emitFramedString(ctx, () -> ctx.layoutFormat.nameOffset(ctx.writer, w -> pushLayout(ctx, objSlot)),
				() -> ctx.layoutFormat.nameLength(ctx.writer, w -> pushLayout(ctx, objSlot)));
		ctx.writer.write(Instruction.ELSE);
		refNull(ctx);
		ctx.writer.write(Instruction.END);
	}

	private static void compileLayoutSymbol(LispCons cons, WasmLispCompiler.Ctx ctx, boolean name) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx);
			return;
		}
		if (ctx.layoutFormat.numbers() && args.size() == 2) {
			// the object may be of a bare structure, which has a record in a module that
			// asks for its symbols: another compile, told so
			throw InstanceGateRefusal.of(LispLayout.STRUCT_TAG_PREFIX,
					"the tag or the type of an object whose layout is a number is asked: " + cons.print());
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		// _str_build (NOT _str_fresh): WasmInstanceLayouts interned the text, so the
		// symbol's id is the interned offset and it is eq to the same symbol spelled in
		// the program or interned at run time.
		if (name) {
			ctx.layoutFormat.name(ctx.writer, w -> pushLayout(ctx, objSlot));
		}
		else {
			ctx.layoutFormat.tag(ctx.writer, w -> pushLayout(ctx, objSlot));
		}
		WasmEmitHelper.emitStrBuildCall(ctx.writer);
		ctx.writer.write(Instruction.ELSE);
		refNull(ctx);
		ctx.writer.write(Instruction.END);
	}

	/**
	 * {@code (%obj-slots obj)}: a FRESH list of the slot values in layout order, nil for
	 * a non-instance. Built back to front so each cons closes as it is made -- one loop,
	 * no tail pointer. Every local here is an {@code eqref} (the only local type the
	 * emitted functions declare), so the cursor rides as an i31.
	 */
	static void compileSlots(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		int listSlot = ctx.allocTemp();
		int idxSlot = ctx.allocTemp();
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		refNull(ctx);
		setLocal(ctx, listSlot);
		// The cursor starts at the LAYOUT's slot count, not at array.len: a
		// change-class-reserved slots array is longer than the layout describes.
		// A number has no count, and its structure no such room.
		if (ctx.layoutFormat.numbers()) {
			ctx.layoutFormat.isNumber(ctx.writer, w -> pushLayout(ctx, objSlot));
			ctx.writer.write(Instruction.IF);
			ctx.writer.write(Type.I32);
			getLocal(ctx, objSlot);
			pushSlots(ctx);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
			ctx.writer.write(Instruction.ELSE);
		}
		pushLayout(ctx, objSlot);
		ctx.layoutFormat.slotCount(ctx.writer);
		if (ctx.layoutFormat.numbers()) {
			ctx.writer.write(Instruction.END);
		}
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_SUB);
		refI31(ctx);
		setLocal(ctx, idxSlot);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		ctx.writer.write(Instruction.LOOP, 0x40);
		getIndex(ctx, idxSlot);
		i32Const(ctx, 0);
		ctx.writer.write(Instruction.I32_LT_S);
		ctx.writer.write(Instruction.BR_IF, 1);
		getLocal(ctx, objSlot);
		pushSlots(ctx);
		getIndex(ctx, idxSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(ctx, listSlot);
		WasmEmitHelper.emitNewCons(ctx);
		setLocal(ctx, listSlot);
		getIndex(ctx, idxSlot);
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_SUB);
		refI31(ctx);
		setLocal(ctx, idxSlot);
		ctx.writer.write(Instruction.BR, 0);
		ctx.writer.write(Instruction.END); // end loop
		ctx.writer.write(Instruction.END); // end block
		getLocal(ctx, listSlot);
		ctx.writer.write(Instruction.ELSE);
		refNull(ctx);
		ctx.writer.write(Instruction.END);
	}

	/**
	 * {@code (%obj-slot-index obj name)}: the index of the first slot of the instance's
	 * layout that the symbol names, as a fixnum, or nil -- a call of the module's one
	 * {@code _slot_index} ({@link WasmBulkRuntimeBuilder#SLOT_INDEX}).
	 */
	static void compileSlotIndex(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		if (gateOff(ctx)) {
			ctx.writer.write(Instruction.DROP);
			evaluateForEffectThenNil(args.get(2), ctx);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.SLOT_INDEX);
	}

	/**
	 * {@code (%obj-print-frame obj)}: the fresh list {@code (class-p type slot...)} of
	 * what the instance renderer writes around the slot values, read off the layout
	 * record; nil where it writes no slot syntax (a non-instance, a pathname, a stream).
	 * The type is its symbol. Each slot name reaches a string or a keyword
	 * ({@link LispLayout.Keys}) through the {@code HEAP_PTR} scratch with its frame
	 * quotes or its colon added: the record's bytes are bare, a symbol the name itself
	 * is.
	 */
	static void compilePrintFrame(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		int objSlot = ctx.allocTemp();
		setLocal(ctx, objSlot);
		int listSlot = ctx.allocTemp();
		int idxSlot = ctx.allocTemp();
		refNull(ctx);
		setLocal(ctx, listSlot);
		getLocal(ctx, objSlot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.IF, 0x40);
		ctx.layoutFormat.printsSlots(ctx.writer, w -> pushLayout(ctx, objSlot));
		ctx.writer.write(Instruction.IF, 0x40);
		pushLayout(ctx, objSlot);
		ctx.layoutFormat.slotCount(ctx.writer);
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_SUB);
		refI31(ctx);
		setLocal(ctx, idxSlot);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		ctx.writer.write(Instruction.LOOP, 0x40);
		getIndex(ctx, idxSlot);
		i32Const(ctx, 0);
		ctx.writer.write(Instruction.I32_LT_S);
		ctx.writer.write(Instruction.BR_IF, 1);
		Runnable pushOff = () -> {
			pushSlotEntry(ctx, objSlot, idxSlot);
			ctx.layoutFormat.slotNameOffset(ctx.writer);
		};
		Runnable pushLen = () -> {
			pushSlotEntry(ctx, objSlot, idxSlot);
			ctx.layoutFormat.slotNameLength(ctx.writer);
		};
		LispLayout.Keys keys = ctx.closRegistry == null ? LispLayout.Keys.TEXT : ctx.closRegistry.slotKeys();
		if (keys == LispLayout.Keys.TEXT) {
			emitFramedString(ctx, pushOff, pushLen);
		}
		else {
			int keywordsBelow = WasmInstanceLayouts.keywordsBelow(keys, ctx.closRegistry.layouts().values(),
					ctx.layoutAddresses);
			boolean told = keywordsBelow != 0 && keywordsBelow != Integer.MAX_VALUE;
			if (told) {
				pushLayout(ctx, objSlot);
				i32Const(ctx, keywordsBelow);
				ctx.writer.write(Instruction.I32_LT_U);
				ctx.writer.write(Instruction.IF);
				ctx.writer.writeRefType(true, Type.EQ);
			}
			if (keywordsBelow != 0) {
				emitKeyedSymbol(ctx, pushOff, pushLen);
			}
			if (told) {
				ctx.writer.write(Instruction.ELSE);
			}
			if (keywordsBelow != Integer.MAX_VALUE) {
				pushOff.run();
				pushLen.run();
				WasmEmitHelper.emitStrBuildCall(ctx.writer);
			}
			if (told) {
				ctx.writer.write(Instruction.END);
			}
		}
		getLocal(ctx, listSlot);
		WasmEmitHelper.emitNewCons(ctx);
		setLocal(ctx, listSlot);
		getIndex(ctx, idxSlot);
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_SUB);
		refI31(ctx);
		setLocal(ctx, idxSlot);
		ctx.writer.write(Instruction.BR, 0);
		ctx.writer.write(Instruction.END); // end loop
		ctx.writer.write(Instruction.END); // end block
		ctx.layoutFormat.name(ctx.writer, w -> pushLayout(ctx, objSlot));
		WasmEmitHelper.emitStrBuildCall(ctx.writer);
		getLocal(ctx, listSlot);
		WasmEmitHelper.emitNewCons(ctx);
		setLocal(ctx, listSlot);
		// (class-p . list)
		pushLayout(ctx, objSlot);
		ctx.layoutFormat.kind(ctx.writer);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		WasmEmitHelper.emitTrue(ctx);
		ctx.writer.write(Instruction.ELSE);
		refNull(ctx);
		ctx.writer.write(Instruction.END);
		getLocal(ctx, listSlot);
		WasmEmitHelper.emitNewCons(ctx);
		setLocal(ctx, listSlot);
		ctx.writer.write(Instruction.END); // end kind test
		ctx.writer.write(Instruction.END); // end instance test
		getLocal(ctx, listSlot);
	}

	// Pushes the address of the layout record of the instance in objSlot.
	private static void pushLayout(WasmLispCompiler.Ctx ctx, int objSlot) {
		getLocal(ctx, objSlot);
		pushLayoutAddress(ctx);
	}

	// Pushes the address of the slot-name entry the i31-boxed cursor selects.
	private static void pushSlotEntry(WasmLispCompiler.Ctx ctx, int objSlot, int idxSlot) {
		pushLayout(ctx, objSlot);
		getIndex(ctx, idxSlot);
		ctx.layoutFormat.slotEntry(ctx.writer);
	}

	/**
	 * Pushes a fresh string over {@code linear[off..off+len)}, quote-framed as a string's
	 * bytes are (the frame form of a program with no barred slot name). The bytes are
	 * staged at {@code HEAP_PTR}, which does not advance: the string's own copy lives on
	 * the GC heap. Both pushes must be side-effect free.
	 */
	private static void emitFramedString(WasmLispCompiler.Ctx ctx, Runnable pushOff, Runnable pushLen) {
		Runnable pushHeap = () -> {
			i32Const(ctx, WasmLispCompiler.HEAP_PTR_ADDR);
			ctx.writer.write(Instruction.I32_LOAD, 0x02, 0x00);
		};
		WasmEmitHelper.emitGrowHeapTo(ctx.writer, () -> {
			pushHeap.run();
			pushLen.run();
			ctx.writer.write(Instruction.I32_ADD);
			i32Const(ctx, 2);
			ctx.writer.write(Instruction.I32_ADD);
		});
		pushHeap.run();
		i32Const(ctx, '"');
		ctx.writer.write(Instruction.I32_STORE8, 0x00, 0x00);
		pushHeap.run();
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_ADD);
		pushOff.run();
		pushLen.run();
		ctx.writer.write(Instruction.MISC_PREFIX);
		ctx.writer.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		ctx.writer.write(0x00, 0x00);
		pushHeap.run();
		pushLen.run();
		ctx.writer.write(Instruction.I32_ADD);
		i32Const(ctx, '"');
		ctx.writer.write(Instruction.I32_STORE8, 0x00, 0x01);
		pushHeap.run();
		pushLen.run();
		i32Const(ctx, 2);
		ctx.writer.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrFreshCall(ctx.writer);
	}

	/**
	 * Pushes a fresh symbol over {@code linear[off..off+len)} with a {@code :} keyword
	 * marker ahead of it (a frame's slot key). The bytes are staged at {@code HEAP_PTR},
	 * which does not advance: the symbol's own copy lives on the GC heap. Both pushes
	 * must be side-effect free.
	 */
	private static void emitKeyedSymbol(WasmLispCompiler.Ctx ctx, Runnable pushOff, Runnable pushLen) {
		Runnable pushHeap = () -> {
			i32Const(ctx, WasmLispCompiler.HEAP_PTR_ADDR);
			ctx.writer.write(Instruction.I32_LOAD, 0x02, 0x00);
		};
		WasmEmitHelper.emitGrowHeapTo(ctx.writer, () -> {
			pushHeap.run();
			pushLen.run();
			ctx.writer.write(Instruction.I32_ADD);
			i32Const(ctx, 1);
			ctx.writer.write(Instruction.I32_ADD);
		});
		pushHeap.run();
		i32Const(ctx, ':');
		ctx.writer.write(Instruction.I32_STORE8, 0x00, 0x00);
		pushHeap.run();
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_ADD);
		pushOff.run();
		pushLen.run();
		ctx.writer.write(Instruction.MISC_PREFIX);
		ctx.writer.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		ctx.writer.write(0x00, 0x00);
		pushHeap.run();
		pushLen.run();
		i32Const(ctx, 1);
		ctx.writer.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrFreshCall(ctx.writer);
	}

	// Pushes the i32 value of the i31-boxed cursor in the given local.
	private static void getIndex(WasmLispCompiler.Ctx ctx, int slot) {
		getLocal(ctx, slot);
		WasmEmitHelper.castI31GetS(ctx);
	}

	private static void refI31(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	/** {@code (%obj-p x)}. */
	static void compileP(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	// --- helpers -------------------------------------------------------------

	// The gate says whether an instance can EXIST in this module. Only construction
	// needs it to be on; the four reading primitives answer nil without it, which is
	// exactly right (there is nothing to read) and keeps an instance-free module
	// byte-identical to a build that never knew about instances. A %obj-new that gets
	// here with the gate off is a gate/expansion disagreement -- it would emit a
	// negative heap type, which validates as garbage rather than failing loudly -- so
	// the attempt ends here and the next one has the gate on (WasmLispCompiler.compile).
	private static void requireGate(WasmLispCompiler.Ctx ctx, String name, String tag) {
		if (gateOff(ctx)) {
			throw InstanceGateRefusal.of(tag, name + " reached the compiler with no instance type emitted: " + tag);
		}
	}

	private static boolean gateOff(WasmLispCompiler.Ctx ctx) {
		return ctx.instanceTypeIndex < 0;
	}

	/** Compiles the operand for its side effects and leaves nil on the stack. */
	private static void evaluateForEffectThenNil(LispVal operand, WasmLispCompiler.Ctx ctx) {
		WasmExprCompiler.compileExpr(operand, ctx);
		ctx.writer.write(Instruction.DROP);
		refNull(ctx);
	}

	private static int layoutAddress(WasmLispCompiler.Ctx ctx, String tag) {
		Integer address = ctx.layoutAddresses.get(tag);
		if (address == null) {
			throw InstanceGateRefusal.of(tag, "no layout was baked for instance type " + tag);
		}
		return address;
	}

	/**
	 * The instance tag named by a literal quoted symbol, verbatim: the prefix is the
	 * lowercase {@code %struct-}/{@code %class-} the expander synthesizes, which the
	 * upcasing reader cannot produce, so nothing is folded or package-stripped.
	 */
	private static String quotedTag(LispVal form, String name) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol tag) {
			return tag.name();
		}
		throw new UnsupportedOperationException(name + " expects a literal quoted instance tag, got " + form.print());
	}

	private static int literalIndex(LispVal form, String name) {
		if (form instanceof LispInteger i) {
			return (int) i.value();
		}
		throw new UnsupportedOperationException(name + " expects a literal integer slot index, got " + form.print());
	}

	// Consumes an instance on the stack, pushes its slots array (the field's own type).
	private static void pushSlots(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
		ctx.writer.writeUnsignedLeb128(1);
	}

	// Consumes an instance on the stack, pushes its i32 layout address.
	private static void pushLayoutAddress(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(ctx.instanceTypeIndex);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(ctx.instanceTypeIndex);
		ctx.writer.writeUnsignedLeb128(0);
	}

	private static void castBuckets(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	private static void getLocal(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
	}

	private static void setLocal(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
	}

	private static void i32Const(WasmLispCompiler.Ctx ctx, int value) {
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(value);
	}

	private static void refNull(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.REF_NULL);
		ctx.writer.writeHeapType(Type.EQ);
	}

}
