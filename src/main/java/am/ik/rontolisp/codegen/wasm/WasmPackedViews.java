package am.ik.rontolisp.codegen.wasm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.DeclaredArrayTypes;
import am.ik.rontolisp.macro.AssignedVariables;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.wasm.Instruction;

/**
 * Parameters a declaration says are packed integer vectors, held as that vector on
 * wasm-GC ({@code .kb/declarations-type-checks.md}, "Declaration-driven array emission").
 * A required parameter declared a simple array of {@code (unsigned-byte 8|16|32)} that
 * nothing assigns is cast once, where the function starts, into a local of the vector's
 * own type, and every access of the declared kind reads that local: the engine tests a
 * {@code (ref null eq)} local's type again at each cast and merges none of them, a dozen
 * instructions and four loads each, and an access in a module that reports its bounds
 * casts twice.
 *
 * <p>
 * The contract is the declarations': a false one traps at the entry, where it trapped at
 * the first access -- but for {@code nil}, which the cast lets through, so that an access
 * answers it as it did (a trap, or the rank check's report). A view is kept by the
 * parameter's own slot, so a binding that shadows the name has none, and only while the
 * body never assigns the variable itself ({@link AssignedVariables#assigns}): a store
 * through {@code aref} or a struct accessor writes the vector, never the variable a
 * declaration pins to it.
 *
 * <p>
 * Not under {@code --optimize=size}, whose sites the outliner shares; not under
 * {@code --dynamic} or in an async body, and not where {@code nil} may stand in for the
 * array, which an access reports.
 *
 * <p>
 * A constant's packed vector ({@code Ctx.constantArrays}) is held the same way by a
 * function that reads its elements: its global is read once where the function starts,
 * into a local and -- where it holds the vector -- a typed one. Nothing a function calls
 * can run the constant's top-level definition, so what the global held at the entry is
 * what every read of the activation would find; a read before the definition finds the
 * typed local null and reports as it did. The top level, which does run the definition,
 * has no views.
 */
final class WasmPackedViews {

	private WasmPackedViews() {
	}

	/**
	 * The fewest accesses of a parameter a view pays its cast and its local for, one in a
	 * loop counted twice.
	 */
	private static final int MIN_ACCESSES = 2;

	/** The forms whose body runs again: an access under one is worth a view alone. */
	private static final java.util.Set<String> LOOPS = java.util.Set.of(LispNames.WHILE, LispNames.LOOP, LispNames.DO,
			LispNames.DO_STAR, LispNames.DOTIMES, LispNames.DOLIST, LispNames.TAGBODY);

	/**
	 * Casts the parameters a function body's head declares packed vectors into their
	 * typed locals, at the entry.
	 * @param required the function's required parameters
	 * @param body its body as lowered
	 * @param ctx its compile context, whose locals hold the parameters
	 */
	static void enterFunction(List<String> required, List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		if (!WasmIntFusionCompiler.speedTradesEnabled(ctx) || ctx.dynamic || ctx.asyncResume != null
				|| Boolean.getBoolean("rontolisp.debug.norawlocals")) {
			return;
		}
		Map<Integer, int[]> views = null;
		for (String name : ctx.declaredArrays.isEmpty() ? List.<String>of() : required) {
			DeclaredArrayTypes.Pin pin = ctx.declaredArrays.get(name);
			Integer slot = ctx.locals.get(name);
			if (pin == null || slot == null || pin.orNull() || !pin.provesRepresentation()
					|| pin.kind().packedIntWidth() == 0 || ctx.boxedVars.contains(name)
					|| ctx.specialVars.contains(name) || accesses(body, name, ctx) < MIN_ACCESSES
					|| AssignedVariables.assigns(body, name, ctx.restartMode)) {
				continue;
			}
			int type = WasmArrayCompiler.intArrType(pin.kind().packedIntWidth());
			int typed = ctx.allocPackedViewLocal(type);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST_NULL);
			ctx.writer.writeHeapType(type);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writePackedViewIndex(type, typed);
			if (views == null) {
				views = new HashMap<>(ctx.packedViews);
			}
			views.put(slot, new int[] { type, typed });
		}
		Map<String, Integer> constants = null;
		Map<String, Integer> reads = new HashMap<>();
		if (!ctx.constantArrays.isEmpty() && !ctx.topLevel) {
			for (LispVal form : body) {
				constantReads(form, false, ctx, reads);
			}
		}
		for (Map.Entry<String, Integer> read : reads.entrySet()) {
			String name = read.getKey();
			WasmArrayCompiler.ConstantArray constant = ctx.constantArrays.get(name);
			Integer global = ctx.globalIndices.get(name);
			if (read.getValue() < MIN_ACCESSES || constant == null || global == null
					|| ctx.unboundGlobals.contains(name) || ctx.locals.containsKey(name)
					|| ctx.rawLocals.containsKey(name) || ctx.f64Locals.containsKey(name)
					|| ctx.captures.containsKey(name)) {
				continue;
			}
			int type = WasmArrayCompiler.intArrType(constant.kind().packedIntWidth());
			int typed = ctx.allocPackedViewLocal(type);
			// what the global holds, and the vector where that is one
			WasmExprCompiler.emitRawSpecialRead(ctx, name, global);
			int slot = ctx.allocTemp();
			ctx.writer.write(Instruction.TEE_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			ctx.writer.writeHeapType(type);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			ctx.writer.writeHeapType(type);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writePackedViewIndex(type, typed);
			ctx.writer.write(Instruction.END);
			if (views == null) {
				views = new HashMap<>(ctx.packedViews);
			}
			views.put(slot, new int[] { type, typed });
			if (constants == null) {
				constants = new HashMap<>();
			}
			constants.put(name, slot);
		}
		if (views != null) {
			ctx.packedViews = views;
		}
		if (constants != null) {
			ctx.constantViews = constants;
		}
	}

	// Counts into reads the element reads of each constant's packed vector in the form,
	// one in a loop counted twice.
	private static void constantReads(LispVal form, boolean looping, WasmLispCompiler.Ctx ctx,
			Map<String, Integer> reads) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		boolean loops = looping;
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head.name())) {
				return;
			}
			if (LispNames.AREF.equals(head.name()) && cons.cdr() instanceof LispCons args
					&& args.car() instanceof LispSymbol array && ctx.constantArrays.containsKey(array.name())) {
				reads.merge(array.name(), looping ? MIN_ACCESSES : 1, Integer::sum);
			}
			loops = looping || LOOPS.contains(head.name());
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			constantReads(cell.car(), loops, ctx, reads);
			cur = cell.cdr();
		}
	}

	/**
	 * {@return whether the value in the slot is held as the packed vector of the type, or
	 * is nil} A site then needs no cast of it, and tests it for nil alone.
	 * @param ctx the compile context
	 * @param slot the local the site reads its array from
	 * @param type the packed vector type the site's declaration pins the array to
	 */
	static boolean holds(WasmLispCompiler.Ctx ctx, int slot, int type) {
		int[] view = ctx.packedViews.get(slot);
		return view != null && view[0] == type;
	}

	/**
	 * Pushes the array in the slot as the packed vector of the type: the typed local of
	 * the slot's view, or the slot behind the declaration's trapping cast.
	 * @param ctx the compile context
	 * @param slot the local the site reads its array from
	 * @param type the packed vector type the site's declaration pins the array to
	 */
	static void push(WasmLispCompiler.Ctx ctx, int slot, int type) {
		int[] view = ctx.packedViews.get(slot);
		ctx.writer.write(Instruction.GET_LOCAL);
		if (view != null && view[0] == type) {
			ctx.writePackedViewIndex(type, view[1]);
			return;
		}
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(type);
	}

	/**
	 * The slot an access reads its array from when the form is a parameter with a view:
	 * the parameter's own, which nothing assigns, so no copy of it is taken -- or a
	 * constant with one, the local its global was read into where the function starts; -1
	 * for any other form, whose value the site evaluates into a temp.
	 * @param arrayExpr the form at the array position
	 * @param ctx the compile context
	 * @return the parameter's slot, or -1
	 */
	static int slotOf(LispVal arrayExpr, WasmLispCompiler.Ctx ctx) {
		if (ctx.packedViews.isEmpty() || !(arrayExpr instanceof LispSymbol sym) || ctx.rawLocals.containsKey(sym.name())
				|| ctx.f64Locals.containsKey(sym.name())) {
			return -1;
		}
		Integer slot = ctx.locals.get(sym.name());
		if (slot == null && !ctx.captures.containsKey(sym.name())) {
			// a constant's vector, held since the entry
			slot = ctx.constantViews.get(sym.name());
		}
		return slot != null && ctx.packedViews.containsKey(slot) ? slot : -1;
	}

	// How many forms of the body read or store an element of the vector, or its length,
	// with the name at the array position: aref, svref, %aset, length, a struct accessor
	// that is such a vector's element, a defun fused sites read through.
	private static int accesses(List<LispVal> forms, String name, WasmLispCompiler.Ctx ctx) {
		int count = 0;
		for (LispVal form : forms) {
			count += accesses(form, name, false, ctx);
		}
		return count;
	}

	private static int accesses(LispVal form, String name, boolean looping, WasmLispCompiler.Ctx ctx) {
		if (!(form instanceof LispCons cons)) {
			return 0;
		}
		int count = 0;
		boolean loops = looping;
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head.name())) {
				return 0;
			}
			if (cons.cdr() instanceof LispCons args && args.car() instanceof LispSymbol array
					&& array.name().equals(name) && readsVector(head.name(), ctx)) {
				count += looping ? MIN_ACCESSES : 1;
			}
			loops = looping || LOOPS.contains(head.name());
			if ((LispNames.SETF.equals(head.name()) || LispNames.PSETF.equals(head.name())) && cons.isProperList()) {
				// A place that is no element's is stored through its own writer, a
				// call the vector is handed to: only its subforms read here.
				List<LispVal> parts = cons.toList();
				for (int i = 1; i < parts.size(); i++) {
					LispVal part = parts.get(i);
					if (i % 2 == 1 && part instanceof LispCons place && place.car() instanceof LispSymbol writer
							&& !storesElement(writer.name(), ctx)) {
						for (LispVal sub = place.cdr(); sub instanceof LispCons cell; sub = cell.cdr()) {
							count += accesses(cell.car(), name, loops, ctx);
						}
					}
					else {
						count += accesses(part, name, loops, ctx);
					}
				}
				return count;
			}
		}
		LispVal cur = cons;
		while (cur instanceof LispCons cell) {
			count += accesses(cell.car(), name, loops, ctx);
			cur = cell.cdr();
		}
		return count;
	}

	private static boolean readsVector(String operator, WasmLispCompiler.Ctx ctx) {
		return LispNames.ASET.equals(operator) || LispNames.LENGTH.equals(operator)
				|| ctx.inlinableDefuns.containsKey(operator) || storesElement(operator, ctx);
	}

	// Whether a place of the operator is an element of its first argument: aref, svref,
	// a struct accessor that is a vector's element.
	private static boolean storesElement(String operator, WasmLispCompiler.Ctx ctx) {
		if (LispNames.AREF.equals(operator) || LispNames.SVREF.equals(operator)) {
			return true;
		}
		Integer slot = ctx.structAccessors.get(operator);
		return slot != null && slot <= LispMacroExpander.TYPED_VECTOR_SLOT_BASE;
	}

}
