package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.DeclaredScalarTypes;
import am.ik.rontolisp.compiler.FloatFold;
import am.ik.wasm.Instruction;
import org.jspecify.annotations.Nullable;

/**
 * Float declarations on wasm-GC ({@code .kb/wasm-unboxed-locals.md}, "Declared floats"):
 * a variable a {@code (declare (type double-float ...))} covers holds a double wherever
 * it is read, so a float site takes it as an {@code f64} with no test, and arithmetic and
 * comparisons over such values compute raw, boxing only the value that leaves them. A
 * {@code let} binding or a required parameter so declared and read mostly in float
 * arithmetic lives in an {@code f64} local ({@code Ctx.f64Locals}), the value at every
 * point: a store unboxes what it is given, a read anywhere else boxes it again.
 *
 * <p>
 * The safety contract is the declared integer ranges'
 * ({@code .kb/declarations-type-checks.md}): a true declaration never changes a result,
 * and a false one traps where the declared representation meets the value -- the cast of
 * a read or a store -- never coercing it. One softening, the JVM's: an integer literal
 * stored into a declared float widens at compile time. No declaration is read at top
 * level, under {@code --dynamic} or in an async body. Every optimize level takes it: the
 * raw emission is the smaller one too.
 *
 * <p>
 * With no declaration in scope an operation a float literal proves, and one over a single
 * {@code f64}, still take their operands raw ({@link #computesRaw},
 * {@link #pushArgument}).
 */
final class WasmDeclaredDoubles {

	private WasmDeclaredDoubles() {
	}

	/**
	 * Whether a body compiled in this context reads its float declarations: a function
	 * body, no {@code --dynamic}, no async body.
	 * @param ctx the compile context
	 * @return whether declarations are read
	 */
	static boolean enabled(WasmLispCompiler.Ctx ctx) {
		return !ctx.dynamic && ctx.asyncResume == null && !ctx.topLevel;
	}

	/**
	 * Whether a float declaration is in scope, or an array of doubles unpacked
	 * ({@link WasmDoubleArrayViews}): a variable or an element may then prove a site a
	 * double, which is asked ahead of the integer fusion.
	 * @param ctx the compile context
	 * @return whether a declared float is in scope
	 */
	static boolean active(WasmLispCompiler.Ctx ctx) {
		return !ctx.declaredDoubles.isEmpty() || !ctx.doubleArrayViews.isEmpty();
	}

	/**
	 * The names a body's head declares floats, specials left out (a special is never read
	 * through a declaration); empty where {@link #enabled} is false.
	 * @param body the body forms, declarations included
	 * @param ctx the compile context
	 * @return the declared names
	 */
	static Set<String> declared(List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		return enabled(ctx) ? withoutSpecials(DeclaredScalarTypes.declaredDoubles(body, ctx.closRegistry), ctx)
				: Set.of();
	}

	/**
	 * The names a function body declares floats, as {@link #declared}: its head and the
	 * head behind its {@code (block name ...)} or {@code %fn-block} wrap.
	 * @param body the function body as lowered
	 * @param ctx the function's compile context
	 * @return the declared names
	 */
	static Set<String> functionBodyDeclared(List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		return enabled(ctx)
				? withoutSpecials(DeclaredScalarTypes.functionBodyDeclaredDoubles(body, ctx.closRegistry), ctx)
				: Set.of();
	}

	private static Set<String> withoutSpecials(Set<String> names, WasmLispCompiler.Ctx ctx) {
		if (names.isEmpty()) {
			return Set.of();
		}
		Set<String> kept = new HashSet<>(names);
		kept.removeAll(ctx.specialVars);
		return kept.isEmpty() ? Set.of() : kept;
	}

	/**
	 * Whether a form's value is a double: a float literal, a declared variable, an
	 * element an unpacked array of doubles reads raw ({@link WasmDoubleArrayViews}), or
	 * {@code + - * / mod rem} over one ({@link WasmLispCompiler#isDefinitelyDouble}).
	 * @param form the form
	 * @param ctx the compile context, whose declarations are the ones in scope
	 * @return whether the value is certainly a double
	 */
	static boolean proves(LispVal form, WasmLispCompiler.Ctx ctx) {
		Set<String> declared = ctx.declaredDoubles;
		if (!active(ctx)) {
			return WasmLispCompiler.isDefinitelyDouble(form);
		}
		return WasmLispCompiler.isDefinitelyDouble(form, leaf -> leaf instanceof LispSymbol sym
				? declared.contains(sym.name()) : WasmDoubleArrayViews.readsRaw(leaf, ctx));
	}

	/**
	 * Pushes a form's value as an {@code f64} when it is a double this class computes
	 * raw: a float literal, a declared variable, an element an unpacked array of doubles
	 * reads raw, and {@code + - * /} proven a double ({@link #proves}) over operands no
	 * complex can reach. Emits nothing otherwise.
	 * @param form the form
	 * @param ctx the compile context
	 * @return whether the {@code f64} was pushed
	 */
	static boolean tryCompileRaw(LispVal form, WasmLispCompiler.Ctx ctx) {
		if (form instanceof LispDouble d) {
			ctx.writer.write(Instruction.F64_CONST);
			ctx.writer.writeF64(d.value());
			return true;
		}
		if (form instanceof LispSymbol sym) {
			Integer slot = ctx.f64Locals.get(sym.name());
			if (slot != null) {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writeF64LocalIndex(slot);
				return true;
			}
			if (!ctx.declaredDoubles.contains(sym.name())) {
				return false;
			}
			WasmExprCompiler.compileSymbolRef(sym, ctx);
			emitStrictUnbox(ctx);
			return true;
		}
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (WasmDoubleArrayViews.tryCompileRaw(cons, ctx)) {
			return true;
		}
		LispVal converted = WasmFloatConvCompiler.converted(cons);
		if (converted != null) {
			WasmExprCompiler.compileAsForm(cons, ctx, () -> pushArgument(converted, ctx));
			return true;
		}
		RawSite site = rawSite(cons, ctx);
		if (site == null) {
			return false;
		}
		// Compiled outside the operator dispatch, under the form's own operator and line.
		WasmExprCompiler.compileAsForm(cons, ctx, () -> site.emit(ctx));
		return true;
	}

	/**
	 * A {@code + - * /} site proven a double over operands no complex can reach: its
	 * operands, its {@code f64} instruction and its generic helper.
	 */
	private record RawSite(List<LispVal> operands, int f64Opcode, int ratioFunc) {

		/** Pushes the site's {@code f64}. */
		void emit(WasmLispCompiler.Ctx ctx) {
			if (this.operands.size() > 1) {
				WasmArithCompiler.compileRawFold(this.operands,
						FloatFold.exactPrefix(this.operands, operand -> proves(operand, ctx)), ctx, this.f64Opcode,
						this.ratioFunc);
				return;
			}
			// The lone operand is the double: (+ x) and (* x) are x, (- x) its IEEE
			// negation, (/ x) its reciprocal.
			if (this.ratioFunc == WasmLispCompiler.FUNC_RAT_DIV) {
				ctx.writer.write(Instruction.F64_CONST);
				ctx.writer.writeF64(1.0);
			}
			pushF64(this.operands.get(0), ctx);
			if (this.ratioFunc == WasmLispCompiler.FUNC_RAT_SUB) {
				ctx.writer.write(Instruction.F64_NEG);
			}
			else if (this.ratioFunc == WasmLispCompiler.FUNC_RAT_DIV) {
				ctx.writer.write(Instruction.F64_DIV);
			}
		}

	}

	// The site a form is when it is one, else null.
	private static @Nullable RawSite rawSite(LispCons cons, WasmLispCompiler.Ctx ctx) {
		if (!cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		int f64Opcode;
		int ratioFunc;
		switch (head.name()) {
			case LispNames.ADD -> {
				f64Opcode = Instruction.F64_ADD;
				ratioFunc = WasmLispCompiler.FUNC_RAT_ADD;
			}
			case LispNames.SUB -> {
				f64Opcode = Instruction.F64_SUB;
				ratioFunc = WasmLispCompiler.FUNC_RAT_SUB;
			}
			case LispNames.MUL -> {
				f64Opcode = Instruction.F64_MUL;
				ratioFunc = WasmLispCompiler.FUNC_RAT_MUL;
			}
			case LispNames.DIV -> {
				f64Opcode = Instruction.F64_DIV;
				ratioFunc = WasmLispCompiler.FUNC_RAT_DIV;
			}
			default -> {
				return null;
			}
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> operands = parts.subList(1, parts.size());
		if (operands.isEmpty() || !proves(cons, ctx) || WasmFloatOperands.guards(operands, ctx)) {
			return null;
		}
		return new RawSite(operands, f64Opcode, ratioFunc);
	}

	/**
	 * Pushes an operand of a float site as an {@code f64}, as {@code _as_f64} converts
	 * it: a double raw ({@link #tryCompileRaw}), an integer literal as its constant, an
	 * unboxed integer local that is its own value (counted, exact or declared) converted
	 * in place, anything else boxed and converted.
	 * @param operand the operand form
	 * @param ctx the compile context
	 */
	static void pushF64(LispVal operand, WasmLispCompiler.Ctx ctx) {
		if (operand instanceof LispInteger integer) {
			ctx.writer.write(Instruction.F64_CONST);
			ctx.writer.writeF64(integer.value());
			return;
		}
		if (tryCompileRaw(operand, ctx)) {
			return;
		}
		if (operand instanceof LispSymbol sym
				&& ctx.rawLocals.get(sym.name()) instanceof WasmIntFusionCompiler.RawLocal raw && !raw.shadowed()) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writeI64LocalIndex(raw.i64Slot());
			ctx.writer.write(Instruction.F64_CONVERT_S_I64);
			return;
		}
		WasmExprCompiler.compileExpr(operand, ctx);
		WasmEmitHelper.castFloatGetF64(ctx);
	}

	/**
	 * Pushes the argument of an operation over an {@code f64} that no declaration need be
	 * in scope of, as {@link #pushF64} pushes an operand; boxed and converted where
	 * nothing computes raw.
	 * @param argument the argument form
	 * @param ctx the compile context
	 */
	static void pushArgument(LispVal argument, WasmLispCompiler.Ctx ctx) {
		if (computesRaw(ctx)) {
			pushF64(argument, ctx);
			return;
		}
		WasmExprCompiler.compileExpr(argument, ctx);
		WasmEmitHelper.castFloatGetF64(ctx);
	}

	/**
	 * Pushes an argument that is a double as an {@code f64}: raw where it is computed so,
	 * else unboxed through the cast that traps on anything else.
	 * @param argument the argument form
	 * @param ctx the compile context
	 */
	static void pushDouble(LispVal argument, WasmLispCompiler.Ctx ctx) {
		if (computesRaw(ctx) && tryCompileRaw(argument, ctx)) {
			return;
		}
		WasmExprCompiler.compileExpr(argument, ctx);
		emitStrictUnbox(ctx);
	}

	/**
	 * Whether the body compiled may hold a raw value over the evaluation of a form.
	 * @param ctx the compile context
	 * @return whether a float operation computes over raw values
	 */
	static boolean computesRaw(WasmLispCompiler.Ctx ctx) {
		return !ctx.dynamic && ctx.asyncResume == null;
	}

	/**
	 * A {@code + - * /} site the operator dispatch hands over in scope of a float
	 * declaration: computed raw and boxed once, when it proves a double.
	 * @param cons the site
	 * @param ctx the compile context
	 * @return whether the site was compiled
	 */
	static boolean tryCompileBoxed(LispCons cons, WasmLispCompiler.Ctx ctx) {
		RawSite site = active(ctx) ? rawSite(cons, ctx) : null;
		if (site == null) {
			return false;
		}
		site.emit(ctx);
		WasmEmitHelper.boxF64(ctx);
		return true;
	}

	/**
	 * Compiles the value of a binding a declaration makes a float but no {@code f64}
	 * local holds: a double computed raw and boxed once, anything else as it is.
	 * @param value the init form
	 * @param ctx the compile context
	 */
	static void compileBoxedValue(LispVal value, WasmLispCompiler.Ctx ctx) {
		if (value instanceof LispCons && tryCompileRaw(value, ctx)) {
			WasmEmitHelper.boxF64(ctx);
			return;
		}
		WasmExprCompiler.compileExpr(value, ctx);
	}

	/**
	 * Pushes a value stored into a declared float's {@code f64} local: an integer literal
	 * widened at compile time, a double raw, anything else unboxed through the cast that
	 * traps on a false declaration.
	 * @param value the value form
	 * @param ctx the compile context
	 */
	private static void pushStored(LispVal value, WasmLispCompiler.Ctx ctx) {
		if (value instanceof LispInteger integer) {
			ctx.writer.write(Instruction.F64_CONST);
			ctx.writer.writeF64(integer.value());
			return;
		}
		if (tryCompileRaw(value, ctx)) {
			return;
		}
		WasmExprCompiler.compileExpr(value, ctx);
		emitStrictUnbox(ctx);
	}

	/**
	 * Stores a value into an {@code f64} local.
	 * @param value the value form
	 * @param slot the local's slot in the body's {@code f64} run
	 * @param ctx the compile context
	 */
	static void compileStore(LispVal value, int slot, WasmLispCompiler.Ctx ctx) {
		pushStored(value, ctx);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeF64LocalIndex(slot);
	}

	/**
	 * A {@code setq} of an {@code f64} local whose value is wanted: the store, then the
	 * value boxed.
	 * @param value the value form
	 * @param slot the local's slot in the body's {@code f64} run
	 * @param ctx the compile context
	 */
	static void compileStoreAndRead(LispVal value, int slot, WasmLispCompiler.Ctx ctx) {
		pushStored(value, ctx);
		ctx.writer.write(Instruction.TEE_LOCAL);
		ctx.writeF64LocalIndex(slot);
		WasmEmitHelper.boxF64(ctx);
	}

	/**
	 * Reads an {@code f64} local where a value is wanted: boxed.
	 * @param slot the local's slot in the body's {@code f64} run
	 * @param ctx the compile context
	 */
	static void emitBoxedRead(int slot, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeF64LocalIndex(slot);
		WasmEmitHelper.boxF64(ctx);
	}

	/**
	 * Unboxes the float on the stack, trapping on anything else: where a declaration is
	 * trusted, a value it rules out is a trap, never a coerced value.
	 * @param ctx the compile context
	 */
	static void emitStrictUnbox(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_FLOAT);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_FLOAT);
		ctx.writer.writeUnsignedLeb128(0);
	}

	/**
	 * The bindings of a {@code let} kept in {@code f64} locals: declared floats by the
	 * body's head ({@code declared}), neither special, captured nor bound twice, each
	 * read mostly raw over its scope ({@link DeclaredScalarTypes#readMostlyRaw}).
	 * @param bindings the binding list
	 * @param body the body forms
	 * @param declared the floats the body's head declares ({@link #declared})
	 * @param captured the bindings that live in a cell
	 * @return the names
	 */
	static Set<String> rawBindings(LispVal bindings, List<LispVal> body, Set<String> declared, Set<String> captured) {
		if (declared.isEmpty() || !(bindings instanceof LispCons list)
				|| Boolean.getBoolean("rontolisp.debug.norawlocals")) {
			return Set.of();
		}
		Map<String, LispVal> inits = new HashMap<>();
		Set<String> duplicates = new HashSet<>();
		for (LispVal binding : list.toList()) {
			List<LispVal> pair = ((LispCons) binding).toList();
			String name = ((LispSymbol) pair.get(0)).name();
			if (inits.put(name, pair.size() > 1 ? pair.get(1) : LispNil.INSTANCE) != null) {
				duplicates.add(name);
			}
		}
		Set<String> raw = new HashSet<>();
		for (Map.Entry<String, LispVal> entry : inits.entrySet()) {
			String name = entry.getKey();
			if (!declared.contains(name) || captured.contains(name) || duplicates.contains(name)) {
				continue;
			}
			List<LispVal> scope = new ArrayList<>(body.size() + 1);
			scope.add(new LispCons(new LispSymbol(LispNames.SETQ),
					new LispCons(new LispSymbol(name), new LispCons(entry.getValue(), LispNil.INSTANCE))));
			scope.addAll(body);
			if (DeclaredScalarTypes.readMostlyRaw(name, scope)) {
				raw.add(name);
			}
		}
		return raw;
	}

	/**
	 * Keeps the required parameters a function body declares floats in {@code f64} locals
	 * from the entry on, as a declared {@code let} binding is: each unboxes once through
	 * the trapping cast, where nothing captures it and it is read mostly raw.
	 * @param required the function's required parameters
	 * @param body its body
	 * @param ctx its compile context, whose locals hold the parameters
	 */
	static void unboxDeclaredParameters(List<String> required, List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		if (ctx.declaredDoubles.isEmpty() || Boolean.getBoolean("rontolisp.debug.norawlocals")) {
			return;
		}
		Map<String, Integer> raw = null;
		for (String name : required) {
			Integer slot = ctx.locals.get(name);
			if (slot == null || !ctx.declaredDoubles.contains(name) || ctx.boxedVars.contains(name)
					|| ctx.specialVars.contains(name) || !DeclaredScalarTypes.readMostlyRaw(name, body)) {
				continue;
			}
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			emitStrictUnbox(ctx);
			int f64Slot = ctx.allocF64Temp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writeF64LocalIndex(f64Slot);
			if (raw == null) {
				raw = new HashMap<>(ctx.f64Locals);
			}
			raw.put(name, f64Slot);
			ctx.locals.remove(name);
		}
		if (raw != null) {
			ctx.f64Locals = raw;
		}
	}

}
