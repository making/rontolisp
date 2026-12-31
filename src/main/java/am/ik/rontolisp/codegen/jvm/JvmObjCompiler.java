package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.List;

import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.InstanceGateRefusal;

/**
 * Compiles the instance primitives -- {@code %obj-new}, {@code %obj-ref},
 * {@code %obj-set}, {@code %obj-is}, {@code %obj-tag}, {@code %obj-p},
 * {@code %obj-slots}, {@code %obj-slot-index} and {@code copy-structure} -- through which
 * every {@code defstruct}/{@code defclass}/condition instance is built, read, written,
 * type-tested and (shallow-)copied.
 *
 * <p>
 * An instance is {@code Object[]{ String[] layout, v1, ..., vn }}. The {@code String[]}
 * in slot 0 is both the layout (<code>{tag, printName, "S"|"C", slot0, ...}</code>,
 * interned once per tag by {@link JvmLispCompiler.LayoutPool}) and the type
 * discriminator: no other value this backend produces has a {@code String[]} there -- a
 * cons is {@code Object[2]} of Lisp values, a function value has an {@code Integer} in
 * slot 0, a ratio is {@code BigInteger[]}, a character is {@code int[]}, and the
 * {@code java:} bridge turns every host array into a list before it becomes a Lisp value.
 */
final class JvmObjCompiler {

	private JvmObjCompiler() {
	}

	/**
	 * Reads a literal quoted instance tag out of the AST. Verbatim: the tag prefix is the
	 * lowercase {@code %struct-}/{@code %class-} synthesized by the expander, which the
	 * upcasing reader can never produce, so no case folding or package stripping applies.
	 */
	private static String literalTag(LispVal form) {
		if (form instanceof LispCons c && c.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& c.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol tag) {
			return tag.name();
		}
		throw new UnsupportedOperationException(
				"an instance tag must be a literal quoted symbol on the compile path, got " + form.print());
	}

	private static int literalIndex(LispVal form) {
		if (form instanceof LispInteger i) {
			return (int) i.value();
		}
		throw new UnsupportedOperationException(
				"an instance slot index must be a literal integer on the compile path, got " + form.print());
	}

	// The gate says whether an instance can EXIST in this class. Only construction needs
	// it on; the four reading primitives answer nil without it (there is nothing to
	// read), which is also what keeps an instance-free class free of their code. A
	// %obj-new here with the gate off is a gate/expansion disagreement -- and a silent
	// one, because consp/listp would then NOT exclude the instance it builds -- so the
	// attempt ends here and the next one has the gate on
	// (JvmLispCompiler.compileAttempts).
	private static void requireGate(JvmLispCompiler.Ctx ctx, String name, String tag) {
		if (gateOff(ctx)) {
			throw InstanceGateRefusal.of(tag, name + " reached the compiler with no instance representation: " + tag);
		}
	}

	private static boolean gateOff(JvmLispCompiler.Ctx ctx) {
		return !ctx.mayUseInstances;
	}

	/** Compiles the operand for its side effects and leaves nil on the stack. */
	private static void evaluateForEffectThenNil(LispVal operand, JvmLispCompiler.Ctx ctx, String className) {
		JvmExprCompiler.compileExpr(operand, ctx, className);
		ctx.body.pop().aconst_null();
	}

	private static LispLayout requireLayout(JvmLispCompiler.Ctx ctx, String tag) {
		LispLayout layout = ctx.closRegistry.findLayoutByTag(tag);
		if (layout == null) {
			throw new UnsupportedOperationException("unknown instance type " + tag);
		}
		return layout;
	}

	/** {@code (%obj-new '<tag> v1 ... vn)}. */
	static void compileNew(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		String tag = literalTag(args.get(1));
		requireGate(ctx, LispNames.OBJ_NEW, tag);
		LispLayout layout = requireLayout(ctx, tag);
		FieldRefEntry lf = ctx.layoutPool.intern(ctx.cp, className, layout);
		int slots = layout.capacity();
		// capacity, not slotCount, in BOTH places: an instance IS its Object[] here, so a
		// change-class into a wider class of the same chain can only keep the object
		// identity if the room was reserved at construction (LispLayout.capacity), and a
		// type that keeps machinery beside its declared slots
		// (LispLayout.SYNONYM_STREAM's
		// reader closure) is handed that cell as an ordinary trailing argument. Cells no
		// argument reaches stay null (= nil).
		JvmEmitHelper.emitIntConst(ctx, 1 + layout.capacity());
		ctx.body.anewarray(ctx.objectClass).dup().iconst_0().getstatic(lf);
		ctx.body.aastore();
		for (int i = 0; i < slots; i++) {
			ctx.body.dup();
			JvmEmitHelper.emitIntConst(ctx, 1 + i);
			if (2 + i < args.size()) {
				JvmExprCompiler.compileExpr(args.get(2 + i), ctx, className);
			}
			else {
				ctx.body.aconst_null();
			}
			ctx.body.aastore();
		}
		// Surplus arguments are still evaluated (for effect) and dropped, matching the
		// interpreter, which evaluates every argument before taking the first slotCount.
		for (int i = 2 + slots; i < args.size(); i++) {
			JvmExprCompiler.compileExpr(args.get(i), ctx, className);
			ctx.body.pop();
		}
	}

	/**
	 * Wraps the raw stream HANDLE already on the stack into the OPEN stream value of
	 * {@link LispLayout#STREAM}: {@code Object[]{layout, handle, :kind}}. Emitted at
	 * every stream producer when {@code ctx.usesStreamValues} is on -- which is exactly
	 * when {@code JvmStringStreamCompiler.streamDesignator} emits the matching unwrap, so
	 * the two halves cannot disagree.
	 * @param ctx the compile context (a temporary local is allocated)
	 * @param className the class being emitted
	 * @param kind one of {@link LispLayout.Kinds}
	 */
	static void emitWrapStream(JvmLispCompiler.Ctx ctx, String className, String kind) {
		requireGate(ctx, LispNames.OBJ_NEW, LispLayout.STREAM_TAG);
		FieldRefEntry lf = ctx.layoutPool.intern(ctx.cp, className, LispLayout.STREAM);
		int handleSlot = ctx.allocTemp();
		ctx.body.astore(handleSlot);
		JvmEmitHelper.emitIntConst(ctx, 1 + LispLayout.STREAM.capacity());
		ctx.body.anewarray(ctx.objectClass).dup().iconst_0().getstatic(lf);
		ctx.body.aastore().dup().iconst_1().aload(handleSlot).aastore().dup().iconst_2();
		// Through the ordinary keyword compilation, so the KIND slot holds exactly what
		// the makeTypeTest kind comparison reads back.
		JvmExprCompiler.compileExpr(new LispSymbol(kind), ctx, className);
		ctx.body.aastore();
		int abilities = LispLayout.Abilities.ofKind(kind);
		if (abilities != 0) {
			ctx.body.dup();
			JvmEmitHelper.emitIntConst(ctx, 1 + LispLayout.STREAM_ABILITY_CELL);
			JvmExprCompiler.compileExpr(new LispInteger(abilities), ctx, className);
			ctx.body.aastore();
		}
	}

	/**
	 * {@code (%abilities-hold-p held needed)} over two fixnums, unboxed in place:
	 * {@code (held & needed) == needed}.
	 */
	static void compileAbilitiesHold(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		JvmExprCompiler.compileExpr(args.get(2), ctx, className);
		int needed = ctx.allocTemp();
		ctx.body.astore(needed);
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.checkcast(ctx.longClass).invokevirtual(ctx.longValue);
		ctx.body.aload(needed).checkcast(ctx.longClass).invokevirtual(ctx.longValue);
		ctx.body.land();
		ctx.body.aload(needed).checkcast(ctx.longClass).invokevirtual(ctx.longValue);
		// lcmp answers 0 on a match and -1 where a needed bit is missing: plus 1, the
		// truth.
		ctx.body.lcmp().iconst_1().iadd();
		JvmEmitHelper.emitBoolFromInt(ctx);
	}

	/**
	 * {@code (%obj-ref obj <k>)}, and a {@code defstruct} accessor's checked
	 * {@code (%obj-ref obj <k> failure)}: {@code failure} is compiled on the arm the
	 * instance guard rejects, so a non-instance signals the accessor's type-error rather
	 * than a {@code ClassCastException} -- or, being a cons, reading a slot.
	 */
	static void compileRef(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		LispVal failure = args.size() > 3 ? args.get(3) : null;
		if (gateOff(ctx)) {
			// No instance can exist here: the object is still evaluated for effect, and
			// the read answers nil -- or fails, when it checks.
			if (failure == null) {
				evaluateForEffectThenNil(args.get(1), ctx, className);
			}
			else {
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				ctx.body.pop();
				JvmExprCompiler.compileExpr(failure, ctx, className);
			}
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		if (failure == null) {
			ctx.body.checkcast(ctx.objectArrayClass);
			emitCellIndex(ctx, className, args.get(2));
			ctx.body.aaload();
			return;
		}
		int objSlot = ctx.allocTemp();
		ctx.body.astore(objSlot);
		emitChecked(ctx, className, objSlot, failure, () -> {
			ctx.body.aload(objSlot).checkcast(ctx.objectArrayClass);
			emitCellIndex(ctx, literalIndex(args.get(2)));
			ctx.body.aaload();
		});
	}

	/**
	 * Over the instance array on the stack, pushes the array index of slot {@code k}:
	 * {@code 1 + k} past the layout in element 0, or, for a negative {@code k}, counted
	 * back from the array's end ({@link am.ik.rontolisp.LispLayout#TAIL_CELL}). Leaves
	 * {@code [array, index]}.
	 */
	private static void emitCellIndex(JvmLispCompiler.Ctx ctx, String className, LispVal k) {
		if (k instanceof LispInteger) {
			emitCellIndex(ctx, literalIndex(k));
			return;
		}
		// A computed index (standard-instance-access) counts from the front only.
		JvmExprCompiler.compileExpr(k, ctx, className);
		JvmEmitHelper.unboxLong(ctx);
		ctx.body.l2i().iconst_1().iadd();
	}

	private static void emitCellIndex(JvmLispCompiler.Ctx ctx, int k) {
		if (k >= 0) {
			JvmEmitHelper.emitIntConst(ctx, 1 + k);
			return;
		}
		ctx.body.dup().arraylength();
		JvmEmitHelper.emitIntConst(ctx, k);
		ctx.body.iadd();
	}

	/**
	 * Emits {@code access} when the value in {@code objSlot} passes the instance guard,
	 * else {@code failure}; either arm leaves one value. The guard is a call of the
	 * class's shared {@code _isInst}, which answers its operand when it is an instance
	 * and null when not: five bytes a site where the guard inline is some 25 bytes and
	 * fifteen instructions, which every loaded class's verification walks.
	 */
	private static void emitChecked(JvmLispCompiler.Ctx ctx, String className, int objSlot, LispVal failure,
			Runnable access) {
		MethodCode.Label toFailure = ctx.body.newLabel();
		ctx.body.aload(objSlot);
		JvmEmitHelper.emitSharedCall(ctx, className, "_isInst", 1, helper -> {
			MethodCode.Label notInstance = helper.body.newLabel();
			MethodCode.Label done = helper.body.newLabel();
			emitInstanceGuard(helper, 0, helper.allocTemp(), notInstance);
			helper.body.aload(0).goto_(done);
			helper.body.labelBinding(notInstance);
			helper.body.aconst_null();
			helper.body.labelBinding(done);
		});
		ctx.body.ifnull(toFailure);
		access.run();
		MethodCode.Label gotoEndPos = ctx.body.newLabel();
		ctx.body.goto_(gotoEndPos);
		ctx.body.labelBinding(toFailure);
		JvmExprCompiler.compileExpr(failure, ctx, className);
		ctx.body.labelBinding(gotoEndPos);
	}

	private static MethodRefEntry arraysCopyOfMethod(JvmLispCompiler.Ctx ctx) {
		return ctx.cp.methodRef(ctx.cp.classEntry("java/util/Arrays"), "copyOf",
				"([Ljava/lang/Object;I)[Ljava/lang/Object;");
	}

	/**
	 * {@code (copy-structure s)} (CLHS 18.3): {@code java.util.Arrays.copyOf} over the
	 * argument's {@code Object[]} representation -- a FRESH array carrying the same
	 * layout constant and slot VALUES (a shallow copy). Unlike the {@code copy-<name>}
	 * copier {@code expandDefstruct} generates per type, this argument's type is not
	 * known until run time, so it cannot expand into a literal-tag {@code %obj-new} call
	 * the way that copier does -- it clones the representation directly instead, the one
	 * exception the instance-primitives file makes for a generic (not per-type) copy.
	 */
	static void compileCopyStructure(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.checkcast(ctx.objectArrayClass).dup().arraylength();
		ctx.body.invokestatic(arraysCopyOfMethod(ctx));
	}

	/**
	 * {@code (%obj-become obj '<tag>)}: swaps the layout constant in slot 0, so the
	 * instance IS one of the new type from here on, and yields the instance. The slot
	 * storage is untouched -- construction reserved
	 * {@link am.ik.rontolisp.LispLayout#capacity()} cells for exactly this.
	 */
	static void compileBecome(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		String tag = literalTag(args.get(2));
		requireGate(ctx, LispNames.OBJ_BECOME, tag);
		LispLayout layout = requireLayout(ctx, tag);
		FieldRefEntry lf = ctx.layoutPool.intern(ctx.cp, className, layout);
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.checkcast(ctx.objectArrayClass).dup().iconst_0().getstatic(lf);
		ctx.body.aastore();
	}

	/**
	 * {@code (%obj-set obj <k> v)}, returning the value written; with a fifth operand, a
	 * {@code defstruct} accessor place's checked store ({@link #compileRef}), whose check
	 * follows the object AND the value.
	 *
	 * <p>
	 * The unchecked store compiles with the gate off too: no operand can be an instance
	 * then, and the code below meets a non-instance the same way whatever the gate says
	 * (the {@code checkcast} fails). A library may so write a reserved cell behind an
	 * {@code %obj-is} test without knowing whether the artifact builds instances.
	 */
	static void compileSet(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (args.size() > 4) {
			if (gateOff(ctx)) {
				throw new UnsupportedOperationException(
						LispNames.OBJ_SET + " reached the compiler with no instance representation");
			}
			JvmExprCompiler.compileExpr(args.get(1), ctx, className);
			int objSlot = ctx.allocTemp();
			ctx.body.astore(objSlot);
			JvmExprCompiler.compileExpr(args.get(3), ctx, className);
			int valSlot = ctx.allocTemp();
			ctx.body.astore(valSlot);
			emitChecked(ctx, className, objSlot, args.get(4), () -> {
				ctx.body.aload(objSlot).checkcast(ctx.objectArrayClass);
				emitCellIndex(ctx, literalIndex(args.get(2)));
				ctx.body.aload(valSlot).aastore().aload(valSlot);
			});
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.checkcast(ctx.objectArrayClass);
		emitCellIndex(ctx, className, args.get(2));
		JvmExprCompiler.compileExpr(args.get(3), ctx, className);
		// [arr, idx, v] -> [v, arr, idx, v]: keeps left-to-right evaluation without a
		// temp, so the object is evaluated before the value as in the interpreter.
		ctx.body.dup_x2().aastore();
	}

	/**
	 * Emits the shared instance guard over the value already stored in {@code objSlot}:
	 * it must be an {@code Object[]}, non-empty, with a {@code String[]} in slot 0. The
	 * header is left in {@code hdrSlot} and the operand stack empty; every escape branch
	 * jumps to {@code toFalse}.
	 */
	private static void emitInstanceGuard(JvmLispCompiler.Ctx ctx, int objSlot, int hdrSlot, MethodCode.Label toFalse) {
		ctx.body.aload(objSlot).instanceOf(ctx.objectArrayClass).ifeq(toFalse);
		ctx.body.aload(objSlot).checkcast(ctx.objectArrayClass).arraylength().ifeq(toFalse);
		ctx.body.aload(objSlot).checkcast(ctx.objectArrayClass).iconst_0().aaload();
		ctx.body.astore(hdrSlot).aload(hdrSlot);
		ctx.body.instanceOf(ctx.layoutPool.stringArrayClass(ctx.cp)).ifeq(toFalse);
	}

	/** {@code (%obj-is obj '<tag1> '<tag2> ...)}. */
	static void compileIs(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		int objSlot = ctx.allocTemp();
		ctx.body.astore(objSlot);
		int hdrSlot = ctx.allocTemp();
		MethodCode.Label toFalse = ctx.body.newLabel();
		MethodCode.Label toTrue = ctx.body.newLabel();
		emitInstanceGuard(ctx, objSlot, hdrSlot, toFalse);
		for (int i = 2; i < args.size(); i++) {
			// Compares the tag TEXT, not layout-array identity: an instance may be built
			// by the runtime reader or the embedded eval as well as by %obj-new here.
			ctx.body.aload(hdrSlot).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp));
			ctx.body.iconst_0().aaload();
			JvmEmitHelper.compileStringLiteral(literalTag(args.get(i)), ctx);
			ctx.body.invokevirtual(ctx.objectEquals).ifne(toTrue);
		}
		MethodCode.Label gotoFalsePos = ctx.body.newLabel();
		ctx.body.goto_(gotoFalsePos);
		ctx.body.labelBinding(toTrue);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label gotoEndPos = ctx.body.newLabel();
		ctx.body.goto_(gotoEndPos);
		ctx.body.labelBinding(gotoFalsePos);
		ctx.body.labelBinding(toFalse);
		ctx.body.aconst_null();
		ctx.body.labelBinding(gotoEndPos);
	}

	/**
	 * {@code (%obj-slots obj)}: a FRESH list of the slot values in layout order, nil for
	 * a non-instance. Built back to front so each cons can be closed as it is made, which
	 * keeps the whole thing one loop with no tail pointer.
	 */
	static void compileSlots(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		// The inline walk below is a loop in expression position: its head must sit at
		// operand stack depth 0, or HotSpot refuses to OSR-compile the method
		// (JvmEmitHelper.inLoopScope).
		JvmEmitHelper.inLoopScope(ctx, () -> compileSlotsLoop(cons, ctx, className));
	}

	private static void compileSlotsLoop(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		int objSlot = ctx.allocTemp();
		ctx.body.astore(objSlot);
		int hdrSlot = ctx.allocTemp();
		MethodCode.Label toFalse = ctx.body.newLabel();
		emitInstanceGuard(ctx, objSlot, hdrSlot, toFalse);
		// list = null; for (i = layout.length - 3; i >= 1; i--) list = new
		// Object[]{obj[i], list}. The cursor stops at 1, not 0: slot 0 of the instance
		// array is the layout, not a slot value. It starts at the LAYOUT's slot count
		// (its String[] is {tag, printName, kind, slot...}), not at the array length,
		// because a change-class-reserved array is longer than the layout describes.
		int listSlot = ctx.allocTemp();
		ctx.body.aconst_null().astore(listSlot);
		int idxSlot = ctx.allocTemp();
		ctx.body.aload(hdrSlot).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp));
		ctx.body.arraylength().iconst_3().isub().istore(idxSlot);
		MethodCode.Label loopTop = ctx.body.newBoundLabel();
		ctx.body.iload(idxSlot);
		MethodCode.Label exitLoop = ctx.body.newLabel();
		ctx.body.ifle(exitLoop);
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0().aload(objSlot);
		ctx.body.checkcast(ctx.objectArrayClass).iload(idxSlot).aaload().aastore().dup();
		ctx.body.iconst_1().aload(listSlot).aastore().astore(listSlot);
		// Through the typed layer: the byte emitter wrote iinc's slot in one byte, which
		// past 255 named another local.
		ctx.body.iinc(idxSlot, -1).goto_(loopTop);
		ctx.body.labelBinding(exitLoop);
		ctx.body.aload(listSlot);
		MethodCode.Label gotoEndPos = ctx.body.newLabel();
		ctx.body.goto_(gotoEndPos);
		ctx.body.labelBinding(toFalse);
		ctx.body.aconst_null();
		ctx.body.labelBinding(gotoEndPos);
	}

	/**
	 * {@code (%obj-slot-index obj name)}: the index of the first slot of the instance's
	 * layout that the symbol names, as a fixnum, or nil -- a call of the class's shared
	 * {@code _slotIndex}, whose body grows with no program.
	 */
	static void compileSlotIndex(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		if (gateOff(ctx)) {
			ctx.body.pop();
			evaluateForEffectThenNil(args.get(2), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(2), ctx, className);
		JvmEmitHelper.emitSharedCall(ctx, className, "_slotIndex", 2, JvmObjCompiler::emitSlotIndex);
	}

	/**
	 * The body of {@code _slotIndex(Object obj, Object name)}, a symbol's member being
	 * what follows its package's marker ({@link LispSymbol#unqualifiedName}):
	 *
	 * <pre>
	 * if (obj is an instance of the layout l && name instanceof String s) {
	 *   int c = s.indexOf(':');
	 *   // no marker, or a keyword's or an uninterned symbol's, which no slot's name has
	 *   int from = c <= 0 || c == 1 && s.charAt(0) == '#' ? 0 : s.startsWith("::", c) ? c + 2 : c + 1;
	 *   for (int i = 3; i < l.length; i++)
	 *     if (l[i].length() == s.length() - from && s.startsWith(l[i], from)) return Long.valueOf(i - 3);
	 * }
	 * return null;
	 * </pre>
	 */
	private static void emitSlotIndex(JvmLispCompiler.Ctx ctx) {
		MethodRefEntry length = JvmEmitHelper.stringMethod(ctx, "length", "()I");
		MethodRefEntry charAt = JvmEmitHelper.stringMethod(ctx, "charAt", "(I)C");
		MethodRefEntry startsWith = JvmEmitHelper.stringMethod(ctx, "startsWith", "(Ljava/lang/String;I)Z");
		int layout = ctx.allocTemp();
		int symbol = ctx.allocTemp();
		int from = ctx.allocTemp();
		int at = ctx.allocTemp();
		MethodCode.Label none = ctx.body.newLabel();
		emitInstanceGuard(ctx, 0, layout, none);
		ctx.body.aload(1).instanceOf(ctx.stringClass).ifeq(none);
		ctx.body.aload(layout).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp)).astore(layout);
		ctx.body.aload(1).checkcast(ctx.stringClass).astore(symbol);
		MethodCode.Label bare = ctx.body.newLabel();
		MethodCode.Label qualifier = ctx.body.newLabel();
		MethodCode.Label found = ctx.body.newLabel();
		ctx.body.aload(symbol).loadConstant(':');
		ctx.body.invokevirtual(JvmEmitHelper.stringMethod(ctx, "indexOf", "(I)I")).istore(from);
		ctx.body.iload(from).ifle(bare);
		ctx.body.iload(from).iconst_1().if_icmpne(qualifier);
		ctx.body.aload(symbol).iconst_0().invokevirtual(charAt).loadConstant('#').if_icmpeq(bare);
		ctx.body.labelBinding(qualifier);
		ctx.body.aload(symbol);
		JvmEmitHelper.compileUnspelledLiteral("::", ctx);
		ctx.body.iload(from).invokevirtual(startsWith);
		// 1 behind an external marker, 2 behind an internal one
		ctx.body.iload(from).iadd().iconst_1().iadd().istore(from).goto_(found);
		ctx.body.labelBinding(bare);
		ctx.body.iconst_0().istore(from);
		ctx.body.labelBinding(found);
		ctx.body.iconst_3().istore(at);
		MethodCode.Label loop = ctx.body.newBoundLabel();
		MethodCode.Label next = ctx.body.newLabel();
		ctx.body.iload(at).aload(layout).arraylength().if_icmpge(none);
		ctx.body.aload(layout).iload(at).aaload().invokevirtual(length);
		ctx.body.aload(symbol).invokevirtual(length).iload(from).isub().if_icmpne(next);
		ctx.body.aload(symbol).aload(layout).iload(at).aaload().iload(from).invokevirtual(startsWith).ifeq(next);
		ctx.body.iload(at).iconst_3().isub().i2l().invokestatic(ctx.longValueOf).areturn();
		ctx.body.labelBinding(next);
		ctx.body.iinc(at, 1).goto_(loop);
		ctx.body.labelBinding(none);
		ctx.body.aconst_null();
	}

	/**
	 * {@code (%obj-which obj '(<tag> ...) ...)}: the index of the first clause listing
	 * the instance's tag, as a fixnum, or nil -- the rank of the object's layout
	 * ({@link JvmStructRanks}), then a binary search over the runs of ranks answering one
	 * clause. A rank no clause lists, or none ({@code -1}), answers nil.
	 *
	 * <pre>
	 * aload obj  invokestatic _rank(Object)I  istore k
	 * ;; a split:  iload k  PIVOT  if_icmplt BELOW  ...at or above...  goto END  BELOW: ...below...
	 * ;; a run:    the clause as an int, -1 for none
	 * END: dup  iflt NONE  i2l  invokestatic Long.valueOf  ...  NONE: pop  aconst_null
	 * </pre>
	 */
	static void compileWhich(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		java.util.Map<Integer, Integer> clauseOf = new java.util.HashMap<>();
		if (!gateOff(ctx)) {
			for (int i = 2; i < args.size(); i++) {
				for (String tag : literalTags(args.get(i))) {
					int rank = ctx.structRanks.rank(ctx.closRegistry, tag);
					if (rank >= 0) {
						clauseOf.putIfAbsent(rank, i - 2);
					}
				}
			}
		}
		if (clauseOf.isEmpty()) {
			evaluateForEffectThenNil(args.get(1), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		ctx.body.invokestatic(ctx.structRanks.rankMethod(ctx.cp, className));
		int key = ctx.allocTemp();
		ctx.body.istore(key);
		// the runs over every rank, each {start, clause}: the first from below every rank
		// (-1, no instance, among them), the last from past the last rank a clause lists
		int first = Integer.MAX_VALUE;
		int last = -1;
		for (int rank : clauseOf.keySet()) {
			first = Math.min(first, rank);
			last = Math.max(last, rank);
		}
		List<long[]> runs = new java.util.ArrayList<>();
		runs.add(new long[] { Integer.MIN_VALUE, -1 });
		for (int rank = first; rank <= last; rank++) {
			int clause = clauseOf.getOrDefault(rank, -1);
			if (runs.get(runs.size() - 1)[1] != clause) {
				runs.add(new long[] { rank, clause });
			}
		}
		runs.add(new long[] { last + 1L, -1 });
		long[] starts = new long[runs.size()];
		for (int i = 0; i < starts.length; i++) {
			starts[i] = runs.get(i)[0];
		}
		// the runs leave their clause as an int, -1 for none, boxed once below them
		emitRunNode(am.ik.rontolisp.compiler.NameDispatch.searchTree(starts, 1), runs, key, ctx);
		MethodCode.Label none = ctx.body.newLabel();
		MethodCode.Label end = ctx.body.newLabel();
		ctx.body.dup().iflt(none).i2l().invokestatic(ctx.longValueOf).goto_(end);
		ctx.body.labelBinding(none);
		ctx.body.pop().aconst_null();
		ctx.body.labelBinding(end);
	}

	private static void emitRunNode(am.ik.rontolisp.compiler.NameDispatch.Node node, List<long[]> runs, int key,
			JvmLispCompiler.Ctx ctx) {
		switch (node) {
			case am.ik.rontolisp.compiler.NameDispatch.Split split -> {
				MethodCode.Label below = ctx.body.newLabel();
				MethodCode.Label end = ctx.body.newLabel();
				ctx.body.iload(key).loadConstant(ctx.cp, (int) split.pivot()).if_icmplt(below);
				emitRunNode(split.atOrAbove(), runs, key, ctx);
				ctx.body.goto_(end);
				ctx.body.labelBinding(below);
				emitRunNode(split.below(), runs, key, ctx);
				ctx.body.labelBinding(end);
			}
			case am.ik.rontolisp.compiler.NameDispatch.Leaf leaf ->
				ctx.body.loadConstant(ctx.cp, (int) runs.get(leaf.from())[1]);
		}
	}

	/** The tags of a clause, a literal quoted list of symbols. */
	private static List<String> literalTags(LispVal form) {
		if (form instanceof LispCons c && c.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& c.cdr() instanceof LispCons rest) {
			List<String> tags = new java.util.ArrayList<>();
			for (LispVal tag = rest.car(); tag instanceof LispCons list; tag = list.cdr()) {
				if (!(list.car() instanceof LispSymbol symbol)) {
					throw new UnsupportedOperationException(
							"a clause of %obj-which must be a quoted list of tags, got " + form.print());
				}
				tags.add(symbol.name());
			}
			return tags;
		}
		throw new UnsupportedOperationException(
				"a clause of %obj-which must be a quoted list of tags on the compile path, got " + form.print());
	}

	/**
	 * {@code (%obj-print-frame obj)}: the fresh list {@code (class-p type :key...)} of
	 * what {@code _instToString} writes around the slot values, read off the layout
	 * <code>{tag, printName, kind, slot...}</code>: the type as its symbol, each slot
	 * name as a string or as the symbol its key prints as ({@link LispLayout.Keys}); nil
	 * where that renderer writes no slot syntax (a non-instance, a pathname, a stream).
	 */
	static void compilePrintFrame(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		// A loop in expression position, like %obj-slots.
		JvmEmitHelper.inLoopScope(ctx, () -> compilePrintFrameLoop(cons, ctx, className));
	}

	private static void compilePrintFrameLoop(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		int objSlot = ctx.allocTemp();
		ctx.body.astore(objSlot);
		int hdrSlot = ctx.allocTemp();
		MethodCode.Label toFalse = ctx.body.newLabel();
		emitInstanceGuard(ctx, objSlot, hdrSlot, toFalse);
		int layoutSlot = ctx.allocTemp();
		ctx.body.aload(hdrSlot).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp)).astore(layoutSlot);
		int classSlot = ctx.allocTemp();
		ctx.body.aload(layoutSlot).iconst_2().aaload();
		JvmEmitHelper.compileUnspelledLiteral("C", ctx);
		ctx.body.invokevirtual(ctx.objectEquals).istore(classSlot);
		MethodCode.Label slotSyntax = ctx.body.newLabel();
		ctx.body.iload(classSlot).ifne(slotSyntax);
		ctx.body.aload(layoutSlot).iconst_2().aaload();
		JvmEmitHelper.compileUnspelledLiteral("S", ctx);
		ctx.body.invokevirtual(ctx.objectEquals).ifeq(toFalse);
		ctx.body.labelBinding(slotSyntax);
		// list = null; for (i = layout.length - 1; i >= 3; i--) list = cons(frame(i),
		// list); then the type's symbol and the kind ahead of them
		int listSlot = ctx.allocTemp();
		ctx.body.aconst_null().astore(listSlot);
		int idxSlot = ctx.allocTemp();
		ctx.body.aload(layoutSlot).arraylength().iconst_1().isub().istore(idxSlot);
		MethodCode.Label loopTop = ctx.body.newBoundLabel();
		MethodCode.Label exitLoop = ctx.body.newLabel();
		ctx.body.iload(idxSlot).iconst_3().if_icmplt(exitLoop);
		LispLayout.Keys keys = ctx.closRegistry.slotKeys();
		if (keys == LispLayout.Keys.TEXT) {
			emitFramedLayoutEntry(ctx, layoutSlot, idxSlot, listSlot);
		}
		else {
			emitKeyedLayoutEntry(ctx, keys, layoutSlot, idxSlot, listSlot, className);
		}
		ctx.body.iinc(idxSlot, -1).goto_(loopTop);
		ctx.body.labelBinding(exitLoop);
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0().aload(layoutSlot).iconst_1().aaload().aastore();
		ctx.body.dup().iconst_1().aload(listSlot).aastore().astore(listSlot);
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0();
		MethodCode.Label struct = ctx.body.newLabel();
		MethodCode.Label classPushed = ctx.body.newLabel();
		ctx.body.iload(classSlot).ifeq(struct);
		JvmEmitHelper.compileTrue(ctx);
		ctx.body.goto_(classPushed);
		ctx.body.labelBinding(struct);
		ctx.body.aconst_null();
		ctx.body.labelBinding(classPushed);
		ctx.body.aastore().dup().iconst_1().aload(listSlot).aastore();
		MethodCode.Label end = ctx.body.newLabel();
		ctx.body.goto_(end);
		ctx.body.labelBinding(toFalse);
		ctx.body.aconst_null();
		ctx.body.labelBinding(end);
	}

	/**
	 * {@code list = cons("\"" + layout[idx] + "\"", list)}: a string value is framed (a
	 * program with no barred slot name keeps this form of the frame).
	 */
	private static void emitFramedLayoutEntry(JvmLispCompiler.Ctx ctx, int layoutSlot, int idxSlot, int listSlot) {
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0();
		JvmEmitHelper.compileUnspelledLiteral("\"", ctx);
		ctx.body.aload(layoutSlot).iload(idxSlot).aaload().invokevirtual(concat);
		JvmEmitHelper.compileUnspelledLiteral("\"", ctx);
		ctx.body.invokevirtual(concat).aastore().dup().iconst_1().aload(listSlot).aastore().astore(listSlot);
	}

	/** The name of the test {@link #namedKeysMethod} refers to. */
	static final String NAMED_KEYS_METHOD = "_namedKeys";

	/** Its descriptor. */
	static final String NAMED_KEYS_DESC = "([Ljava/lang/String;)Z";

	/**
	 * {@code _namedKeys(String[] layout)Z}, of a program whose layouts print their keys
	 * by {@link LispLayout.Keys#BOTH} rules: whether this one's are names.
	 */
	static MethodRefEntry namedKeysMethod(ConstantPool cp, ClassEntry thisClass) {
		return cp.methodRef(thisClass, NAMED_KEYS_METHOD, NAMED_KEYS_DESC);
	}

	/**
	 * {@code list = cons(key, list)}: the slot name as the symbol its key prints as, the
	 * keyword {@code ":" + layout[idx]} or the name itself.
	 */
	private static void emitKeyedLayoutEntry(JvmLispCompiler.Ctx ctx, LispLayout.Keys keys, int layoutSlot, int idxSlot,
			int listSlot, String className) {
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0();
		if (keys == LispLayout.Keys.NAME) {
			ctx.body.aload(layoutSlot).iload(idxSlot).aaload();
		}
		else {
			MethodCode.Label named = ctx.body.newLabel();
			MethodCode.Label pushed = ctx.body.newLabel();
			if (keys == LispLayout.Keys.BOTH) {
				ctx.body.aload(layoutSlot)
					.invokestatic(namedKeysMethod(ctx.cp, ctx.cp.classEntry(className)))
					.ifne(named);
			}
			MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
			JvmEmitHelper.compileUnspelledLiteral(":", ctx);
			ctx.body.aload(layoutSlot).iload(idxSlot).aaload().invokevirtual(concat);
			if (keys == LispLayout.Keys.BOTH) {
				ctx.body.goto_(pushed);
				ctx.body.labelBinding(named);
				ctx.body.aload(layoutSlot).iload(idxSlot).aaload();
				ctx.body.labelBinding(pushed);
			}
		}
		ctx.body.aastore().dup().iconst_1().aload(listSlot).aastore().astore(listSlot);
	}

	/** {@code (%obj-tag obj)}: the tag symbol, or nil for a non-instance. */
	static void compileTag(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		compileGuarded(cons, ctx, className, 0);
	}

	/** {@code (%obj-type obj)}: the type's name, or nil for a non-instance. */
	static void compileType(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		compileGuarded(cons, ctx, className, 1);
	}

	/**
	 * {@code (%obj-bare-name obj)}: the name of the bare structure an object is of, a
	 * string, or nil for any other value.
	 */
	static void compileBareName(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		LispVal object = cons.toList().get(1);
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(object, ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(object, ctx, className);
		int objSlot = ctx.allocTemp();
		ctx.body.astore(objSlot);
		int hdrSlot = ctx.allocTemp();
		MethodCode.Label toFalse = ctx.body.newLabel();
		MethodCode.Label toEnd = ctx.body.newLabel();
		emitInstanceGuard(ctx, objSlot, hdrSlot, toFalse);
		ctx.body.aload(hdrSlot).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp)).iconst_2().aaload();
		JvmEmitHelper.compileStringLiteral(JvmLispCompiler.LayoutPool.BARE_KIND, ctx);
		ctx.body.invokevirtual(JvmEmitHelper.stringMethod(ctx, "equals", "(Ljava/lang/Object;)Z")).ifeq(toFalse);
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		JvmEmitHelper.compileStringLiteral("\"", ctx);
		ctx.body.aload(hdrSlot).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp)).iconst_1().aaload();
		ctx.body.invokevirtual(concat);
		JvmEmitHelper.compileStringLiteral("\"", ctx);
		ctx.body.invokevirtual(concat).goto_(toEnd);
		ctx.body.labelBinding(toFalse);
		ctx.body.aconst_null();
		ctx.body.labelBinding(toEnd);
	}

	/** {@code (%obj-p obj)}. */
	static void compileP(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		compileGuarded(cons, ctx, className, -1);
	}

	/**
	 * The shared body of {@code %obj-tag}, {@code %obj-type} and {@code %obj-p}: guard,
	 * then either read the header's entry at an index (a symbol IS a bare String on this
	 * backend) or, below 0, answer {@code t}.
	 */
	private static void compileGuarded(LispCons cons, JvmLispCompiler.Ctx ctx, String className, int entry) {
		List<LispVal> args = cons.toList();
		if (gateOff(ctx)) {
			evaluateForEffectThenNil(args.get(1), ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(args.get(1), ctx, className);
		int objSlot = ctx.allocTemp();
		ctx.body.astore(objSlot);
		int hdrSlot = ctx.allocTemp();
		MethodCode.Label toFalse = ctx.body.newLabel();
		emitInstanceGuard(ctx, objSlot, hdrSlot, toFalse);
		if (entry >= 0) {
			ctx.body.aload(hdrSlot).checkcast(ctx.layoutPool.stringArrayClass(ctx.cp));
			ctx.body.loadConstant(entry).aaload();
		}
		else {
			JvmEmitHelper.compileTrue(ctx);
		}
		MethodCode.Label gotoEndPos = ctx.body.newLabel();
		ctx.body.goto_(gotoEndPos);
		ctx.body.labelBinding(toFalse);
		ctx.body.aconst_null();
		ctx.body.labelBinding(gotoEndPos);
	}

}
