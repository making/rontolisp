package am.ik.rontolisp.codegen.wasm;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.macro.IgnoredArgument;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.BuiltinCallArity;
import am.ik.rontolisp.compiler.BuiltinFunctionWrappers;
import am.ik.rontolisp.compiler.InternalOperatorCalls;
import am.ik.rontolisp.compiler.ClRedefinitionWarnings;
import am.ik.rontolisp.compiler.NestedDefunNamespace;
import am.ik.rontolisp.compiler.RuntimeFunctionNames;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.ConcatenateForms;
import am.ik.rontolisp.compiler.HostTimer;
import am.ik.rontolisp.compiler.MutableStringProducers;
import am.ik.rontolisp.compiler.OpenModes;
import am.ik.rontolisp.compiler.SplicedComponentGroups;
import am.ik.rontolisp.compiler.StreamDesignators;
import am.ik.rontolisp.compiler.UncaughtReport;
import am.ik.rontolisp.compiler.UndefinedVariableRefusal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;

/**
 * Compiles Lisp expressions to WASM instructions. Serves as the entry point and
 * dispatcher, delegating to specialized compiler classes for each built-in function and
 * special form. All values on the WASM stack are (ref eq); integers use i31ref, nil uses
 * ref.null eq.
 */
final class WasmExprCompiler {

	private WasmExprCompiler() {
	}

	/** A printing operator's own compilation. */
	private interface PrintOperator {

		void compile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean asks);

	}

	/**
	 * Compiles a printing operator, routed through {@code print-object} when the program
	 * defines a method on it and through {@code %print-cased} when it mentions a
	 * printer-control variable; compiled as it always was otherwise -- the gate that
	 * keeps every module using neither byte-identical -- but that the raw {@code prin1}
	 * asks which symbols print bare in a program that has a function for it alone
	 * ({@code compiler.PackagePrinter}).
	 */
	private static void compilePrintOperator(LispCons cons, WasmLispCompiler.Ctx ctx, PrintOperator plain) {
		LispVal hooked = LispMacroExpander.expandPrintObjectHook(cons, ctx.closRegistry, ctx.routesPrintControls());
		if (hooked == null) {
			plain.compile(cons, ctx, ctx.rawPrin1Asks());
			return;
		}
		compileExpr(hooked, ctx);
	}

	static void compileExpr(LispVal expr, WasmLispCompiler.Ctx ctx) {
		// Consume the tail marker: it applies to THIS form only, and only a
		// tail-transparent form hands it on to a sub-form (Ctx.tailPosition).
		boolean tail = ctx.tailPosition;
		ctx.tailPosition = false;
		if (ctx.asyncResume != null) {
			// Consume the spine marker set by the async-aware form compilers: it
			// applies to THIS form only (WasmAsyncEmit).
			ctx.asyncSpineCurrent = ctx.asyncSpine;
			ctx.asyncSpine = false;
		}
		if (WasmSizeChoice.placeholder(expr, ctx)) {
			return;
		}
		switch (expr) {
			case LispInteger i -> WasmEmitHelper.compileIntegerLiteral(i.value(), ctx);
			case am.ik.rontolisp.LispBigInteger bi -> WasmEmitHelper.compileBigIntegerLiteral(bi.value(), ctx);
			case LispNil ignored -> {
				ctx.writer.write(Instruction.REF_NULL);
				ctx.writer.writeHeapType(Type.EQ);
			}
			case LispTrue ignored -> WasmEmitHelper.emitTrue(ctx);
			case am.ik.rontolisp.LispRatio r -> WasmEmitHelper.compileRatioLiteral(r, ctx);
			case LispDouble d -> {
				ctx.writer.write(Instruction.F64_CONST);
				ctx.writer.writeF64(d.value());
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_FLOAT);
			}
			case am.ik.rontolisp.LispComplex c -> WasmComplexCompiler.compileLiteral(c, ctx);
			case LispString s -> WasmEmitHelper.compileStringLiteral(s.literal(), ctx);
			case am.ik.rontolisp.LispChar c -> {
				ctx.writer.write(Instruction.I32_CONST);
				ctx.writer.writeSignedLeb128(c.codePoint());
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
			}
			case LispSymbol sym -> {
				if (sym.isKeyword()) {
					WasmEmitHelper.compileStringLiteral(sym.name(), ctx);
				}
				else {
					compileSymbolRef(sym, ctx);
				}
			}
			case LispCons cons -> compileCons(cons, ctx, tail);
			case am.ik.rontolisp.LispArray array -> WasmQuoteCompiler.compileLiteralArray(array, ctx);
			case am.ik.rontolisp.LispCircularLiteral literal -> WasmQuoteCompiler.compileCircularLiteral(literal, ctx);
			// An instance is self-evaluating (CLHS 3.1.2.1.3: neither a symbol nor a
			// cons), so a #S(...) literal in code position builds the same TYPE_INSTANCE
			// struct %obj-new does.
			case am.ik.rontolisp.LispInstance inst -> WasmQuoteCompiler.compileLiteralInstance(inst, ctx);
			case am.ik.rontolisp.LispDoubleFloatArray fa -> WasmQuoteCompiler.compilePackedLiteral(fa, ctx);
			case am.ik.rontolisp.LispSingleFloatArray fa -> WasmQuoteCompiler.compileSinglePackedLiteral(fa, ctx);
			// This backend has no bfloat16 representation; refused where the
			// representation is chosen (.kb/bfloat16.md).
			case am.ik.rontolisp.LispBFloat16Array ignored -> throw am.ik.rontolisp.compiler.UnsupportedFloatWidth
				.refuse(am.ik.rontolisp.FloatWidth.BFLOAT16, "the wasm-GC backend");
			case am.ik.rontolisp.LispIntVector iv -> WasmQuoteCompiler.compileIntVectorLiteral(iv, ctx);
			default -> throw new UnsupportedOperationException("Cannot compile: " + expr.print());
		}
	}

	/**
	 * Compiles a statement-position expression (its value is discarded): a
	 * {@code setf}/{@code %aset} store into a packed integer vector skips materializing
	 * the value-as-stored entirely (the hot-loop store allocates nothing); anything else
	 * compiles normally and DROPs. The caller must NOT emit its own DROP.
	 */
	static void compileForEffect(LispVal expr, WasmLispCompiler.Ctx ctx) {
		if (ctx.ucFrame == null || !(expr instanceof LispCons cons)) {
			compileForEffectHere(expr, ctx);
			return;
		}
		// The statement forms below bypass compileCons, so they note their own line.
		long located = WasmUncaughtLocations.enterForm(cons, ctx);
		compileForEffectHere(expr, ctx);
		WasmUncaughtLocations.leaveForm(located, cons, ctx);
	}

	private static void compileForEffectHere(LispVal expr, WasmLispCompiler.Ctx ctx) {
		// A self-evaluating literal in statement position (a defun docstring, a bare
		// number in a progn) has no effect and no consumer: emit nothing. A string
		// literal otherwise BUILDS its runtime string on every evaluation only to
		// drop it -- ironclad's docstring'd hot loops paid a _str_build per call.
		if (ctx.asyncResume == null && (expr instanceof am.ik.rontolisp.LispString || expr instanceof LispInteger
				|| expr instanceof am.ik.rontolisp.LispDouble || expr instanceof am.ik.rontolisp.LispChar
				|| expr instanceof am.ik.rontolisp.LispBigInteger || expr instanceof am.ik.rontolisp.LispRatio)) {
			return;
		}
		if (ctx.asyncResume == null && expr instanceof LispCons cons && cons.isProperList()
				&& cons.car() instanceof LispSymbol sym) {
			if (LispNames.SETF.equals(sym.name())) {
				LispVal pairs = LispMacroExpander.setfPairs(cons);
				if (pairs != null) {
					// Each pair as a setf of its own, so the store below is asked of
					// every one.
					compileForEffect(pairs, ctx);
					return;
				}
				LispCons knownArrayStore = WasmArrayCompiler.nonStringArefStore(cons, ctx);
				if (knownArrayStore != null) {
					// A variable place whose array kind is pinned down cannot be a
					// string, so the expansion's stringp/schar-set branch is dead --
					// compile the %aset (itself single-arm) directly.
					WasmArrayCompiler.compileAset(knownArrayStore, ctx, false);
					return;
				}
				compileForEffect(LispMacroExpander.expandSetf(cons, ctx.structAccessors, ctx.closRegistry,
						ctx::assignableByCall), ctx);
				return;
			}
			if (LispNames.ASET.equals(sym.name())) {
				WasmArrayCompiler.compileAset(cons, ctx, false);
				return;
			}
			if (LispNames.SETQ.equals(sym.name())) {
				WasmSetqCompiler.compileForEffect(cons, ctx);
				return;
			}
			if (LispNames.INCF.equals(sym.name()) || LispNames.DECF.equals(sym.name())) {
				// The setf it expands to, as a statement too: a loop's (incf i) stores
				// and stops, where the expansion compiled as a value boxed the sum to
				// drop it.
				compileForEffect(
						LispNames.INCF.equals(sym.name()) ? LispMacroExpander.expandIncf(cons, ctx::assignableByCall)
								: LispMacroExpander.expandDecf(cons, ctx::assignableByCall),
						ctx);
				return;
			}
			// Statement position propagates through the sequencing forms, so a
			// tail-position setq of an unboxed local inside them stops re-reading the
			// value it just stored only to have it dropped here (ironclad's SHA-256
			// rounds end in (let ((x ..)) (setf d .. h ..)) and paid a _ub_read per
			// round for the discarded let value).
			if (LispNames.LET.equals(sym.name())) {
				WasmLetCompiler.compile(cons, ctx, true);
				return;
			}
			if (LispNames.LET_STAR.equals(sym.name())) {
				compileForEffect(LispMacroExpander.expandLetStar(cons), ctx);
				return;
			}
			if (LispNames.PROGN.equals(sym.name())) {
				WasmPrognCompiler.compileForEffect(cons, ctx);
				return;
			}
			// A conditional in statement position selects between arms nobody reads: a
			// void wasm if over arms compiled for effect (WasmIfCompiler), which the
			// when/unless/cond/and/or expansions reach through their if.
			if (LispNames.IF.equals(sym.name()) && cons.toList().size() >= 3) {
				WasmIfCompiler.compileForEffect(cons, ctx);
				return;
			}
			if (LispNames.WHEN.equals(sym.name())) {
				compileForEffect(LispMacroExpander.expandWhen(cons), ctx);
				return;
			}
			if (LispNames.UNLESS.equals(sym.name())) {
				compileForEffect(LispMacroExpander.expandUnless(cons), ctx);
				return;
			}
			if (LispNames.COND.equals(sym.name())) {
				compileForEffect(LispMacroExpander.expandCond(cons), ctx);
				return;
			}
			if (LispNames.AND.equals(sym.name())) {
				compileForEffect(LispMacroExpander.expandAnd(cons), ctx);
				return;
			}
			if (LispNames.OR.equals(sym.name())) {
				compileForEffect(LispMacroExpander.expandOr(cons), ctx);
				return;
			}
		}
		// A fresh-line's answer is built only for a site that reads it, and the offer is
		// read back: a call the dispatch routes elsewhere leaves its value for the drop.
		if (am.ik.rontolisp.compiler.ToplevelStatements.isFreshLine(expr)) {
			LispVal outer = ctx.valueDropped;
			ctx.valueDropped = expr;
			compileExpr(expr, ctx);
			boolean taken = ctx.valueDropped == null;
			ctx.valueDropped = outer;
			if (!taken) {
				ctx.writer.write(Instruction.DROP);
			}
			return;
		}
		compileExpr(expr, ctx);
		ctx.writer.write(Instruction.DROP);
	}

	/**
	 * The local slot a form reads as a bare {@code local.get}, or -1. Exactly the
	 * variables {@link #compileSymbolRef} compiles to that one instruction: a lexical
	 * local that is not a special (a special reads its global), not an unboxed
	 * dual-representation local (a boxing read) and not a boxed captured cell (an unbox).
	 * An emitter that needs its operand twice reads such a slot in place instead of
	 * spilling a copy into a temp.
	 * @param form the operand form
	 * @param ctx the compile context
	 * @return the slot, or -1 when the form is anything else
	 */
	static int plainLocalSlot(LispVal form, WasmLispCompiler.Ctx ctx) {
		if (!(form instanceof LispSymbol sym) || sym.isKeyword()) {
			return -1;
		}
		String name = sym.name();
		if (ctx.specialVars.contains(name) || ctx.rawLocals.containsKey(name) || ctx.boxedVars.contains(name)
				|| ctx.f64Locals.containsKey(name)) {
			return -1;
		}
		Integer slot = ctx.locals.get(name);
		return slot == null ? -1 : slot;
	}

	static void compileSymbolRef(LispSymbol sym, WasmLispCompiler.Ctx ctx) {
		String name = sym.name();
		if (ctx.isLexical(name)) {
			ctx.designatorFlow.reads(name, ctx);
		}
		if (LispNames.MV_SPILL.equals(name) && !ctx.globalIndices.containsKey(name)) {
			// A module without the spill global publishes nothing, so an expansion's
			// read of the channel answers nil (.kb/multiple-values.md).
			compileExpr(LispNil.INSTANCE, ctx);
			return;
		}
		// A special is never a lexical (WasmLetCompiler binds it in its global alone),
		// so it is read from the global below wherever it is read -- in a closure as in
		// the binding function. In the function whose let made the binding it is active,
		// so the value is never the UNBOUND marker (a progv inside, which can bind it,
		// compiles with no such special) -- unless a makunbound can unbind it.
		if (!ctx.unbindsSpecials && ctx.boundSpecials.contains(name) && ctx.globalIndices.containsKey(name)) {
			emitRawSpecialRead(ctx, name, java.util.Objects.requireNonNull(ctx.globalIndices.get(name)));
			return;
		}
		// A declared float's f64 local, boxed where a value is wanted.
		Integer f64Slot = ctx.f64Locals.get(name);
		if (f64Slot != null) {
			WasmDeclaredDoubles.emitBoxedRead(f64Slot, ctx);
			return;
		}
		// An unboxed (dual-representation) local: box on demand (an i31 for the fixnum
		// range -- allocation-free), or hand out the shadow.
		WasmIntFusionCompiler.RawLocal raw = ctx.rawLocals.get(name);
		if (raw != null) {
			WasmIntFusionCompiler.emitRawLocalBoxedRead(raw, ctx);
			return;
		}
		// Check local variables
		Integer slot = ctx.locals.get(name);
		if (slot != null) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			if (ctx.boxedVars.contains(name)) {
				// Unbox from cell
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
				ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CELL);
				ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
				ctx.writer.writeUnsignedLeb128(0);
			}
			return;
		}
		// Check captured variables
		Integer captureIdx = ctx.captures.get(name);
		if (captureIdx != null) {
			WasmEmitHelper.emitLoadCapture(ctx, captureIdx);
			return;
		}
		// A top-level global variable: read from its module-level wasm global. Works from
		// any function body, so a defun/lambda can reference a defvar/defparameter
		// global. --reentrant: a dynamically-bound special reads DYNAMIC-FIRST through
		// the per-call task record (WasmDynVars), the global being only its default.
		Integer globalIndex = ctx.globalIndices.get(name);
		if (globalIndex != null) {
			if (ctx.undefinedGlobals.contains(name)) {
				CompileWarnings.warnUndefinedVariable(name);
			}
			emitCheckedRead(ctx, name, globalIndex);
			return;
		}
		if (LispNames.REPL_VARIABLES.contains(name)) {
			// A REPL history variable the program never assigns: nil, as outside any
			// REPL.
			compileExpr(LispNil.INSTANCE, ctx);
			return;
		}
		if (ctx.dynamic) {
			WasmDynamicCallCompiler.compileVarRef(name, ctx);
			return;
		}
		if (LispNames.STANDARD_OUTPUT_VAR.equals(name) || LispNames.STANDARD_INPUT_VAR.equals(name)) {
			// A read the source scan cannot see -- the stream an omitted
			// print/read-family
			// argument denotes -- in a program that never names the variable, which a
			// global would hold otherwise (StreamDesignators): the designator t, the
			// process standard stream, which nothing can tell from the root value there.
			compileExpr(LispTrue.INSTANCE, ctx);
			return;
		}
		if (LispNames.ERROR_OUTPUT_VAR.equals(name)) {
			// *error-output* is the process standard ERROR, which t does not name: it is
			// the stream VALUE over the reserved handle 2 -- the fd the write helpers
			// already send stderr to. A program that names the variable gives it a module
			// global seeded once (WasmLispCompiler), so this arm is reached only by a
			// read the source scan cannot see. Mentioning the variable is what turns the
			// stream-value gate on (LispMacroExpander.mayCreateStreamValues), so the
			// constructor form always compiles here.
			compileExpr(StreamDesignators.standardError(), ctx);
			return;
		}
		// Lisp-2: a bare symbol is a variable reference only; functions must be
		// referenced via (function name) / #'name.
		throw new UndefinedVariableRefusal("Cannot compile symbol: " + name + PackageRegistry.standardNameAdvice(name));
	}

	/**
	 * A global's current value as stored: the per-task binding of a dynamically-bound
	 * special under {@code --reentrant}, else the module global (under shallow binding a
	 * special's active binding) -- the UNBOUND marker of {@link #emitCheckedRead}
	 * included. Leaves one {@code (ref null eq)} on the stack.
	 * @param ctx the compilation context
	 * @param name the global's name
	 * @param globalIndex its module global
	 */
	static void emitRawSpecialRead(WasmLispCompiler.Ctx ctx, String name, int globalIndex) {
		if (WasmDynVars.handles(ctx, name)) {
			WasmDynVars.emitRead(ctx, name, globalIndex);
			return;
		}
		ctx.writer.write(Instruction.GET_GLOBAL);
		ctx.writer.writeUnsignedLeb128(globalIndex);
	}

	/**
	 * Reads a global outside a binding of it this function holds: its current value
	 * ({@link #emitRawSpecialRead}), and for a global in {@code Ctx.unboundGlobals} --
	 * whose module global holds the UNBOUND marker, the raw-local sentinel, until a store
	 * gives it a value -- the {@code unbound-variable} naming it when the value is the
	 * marker, which is what the interpreter's read of a variable nothing has given a
	 * value signals. In EH mode the throw is {@code _unbound_variable}'s, handed the
	 * name's string-table entry; outside it nothing could catch the signal, so the read
	 * traps in place, as {@code error} does there. A plain module global is tested BEFORE
	 * it is read, and the throw arm ends in {@code unreachable}: nothing is live across
	 * the test, and the engine keeps nothing for a path that cannot come back, so a hot
	 * read costs what the bare read does (.kb/dynamic-special-variables.md, "A read of a
	 * special without a value"). The per-task read of {@code --reentrant} is tested
	 * through a temp.
	 * @param ctx the compilation context
	 * @param name the variable read
	 * @param globalIndex its module global
	 */
	private static void emitCheckedRead(WasmLispCompiler.Ctx ctx, String name, int globalIndex) {
		if (!ctx.unboundGlobals.contains(name)) {
			emitRawSpecialRead(ctx, name, globalIndex);
			return;
		}
		int value = -1;
		if (WasmDynVars.handles(ctx, name)) {
			emitRawSpecialRead(ctx, name, globalIndex);
			value = ctx.allocTemp();
			ctx.writer.write(Instruction.TEE_LOCAL);
			ctx.writer.writeUnsignedLeb128(value);
		}
		else {
			ctx.writer.write(Instruction.GET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(globalIndex);
		}
		ctx.writer.write(Instruction.GET_GLOBAL);
		ctx.writer.writeUnsignedLeb128(ctx.rawSentinelGlobalIndex);
		ctx.writer.write(Instruction.REF_EQ);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.wasmCtrlDepth++;
		if (ctx.unboundVariableFuncIndex >= 0) {
			WasmLispCompiler.StringTable.StringEntry entry = ctx.stringTable.addString(name);
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(entry.offset());
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(entry.length());
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(ctx.unboundVariableFuncIndex);
		}
		ctx.writer.write(Instruction.UNREACHABLE);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
		if (value >= 0) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(value);
		}
		else {
			ctx.writer.write(Instruction.GET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(globalIndex);
		}
	}

	/**
	 * Compiles what a built-in macro or lowering turned {@code cons} into. The expansion
	 * IS the form, so it takes the form's tail position ({@code Ctx.tailPosition}): a
	 * {@code cond}, {@code case}, {@code when}, {@code flet} or {@code labels} in tail
	 * position hands it on to its own tail exactly as the {@code if} and {@code let} it
	 * expands into would.
	 */
	// A call of one of WasmBulkRuntimeBuilder's functions over the form's operands.
	private static void compileBulkCall(LispCons cons, int operands, int function, WasmLispCompiler.Ctx ctx) {
		java.util.List<LispVal> args = cons.toList();
		if (args.size() != operands + 1) {
			throw new UnsupportedOperationException(args.get(0) + " expects " + operands + " arguments");
		}
		for (LispVal arg : args.subList(1, operands + 1)) {
			WasmExprCompiler.compileExpr(arg, ctx);
		}
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_BULK_BASE + function);
	}

	private static void compileExpansion(LispVal expansion, WasmLispCompiler.Ctx ctx, boolean tail) {
		ctx.tailPosition = tail;
		compileExpr(expansion, ctx);
	}

	// The expansion of a form that signals: a literal in it -- the control string, a
	// condition's name -- is evaluated on the way to a handler or a report, so it is
	// built where it stands and has no global of its own (Ctx.signalling).
	private static void compileSignalling(LispVal expansion, WasmLispCompiler.Ctx ctx, boolean tail) {
		ctx.signalling++;
		try {
			compileExpansion(expansion, ctx, tail);
		}
		finally {
			ctx.signalling--;
		}
	}

	// class-of and %class-designator: a call of the shared helper where the program has
	// it (.kb/clos.md, "MOP boundary"), else its body in place.
	private static void compileClassSite(LispCons cons, String runtime, WasmLispCompiler.Ctx ctx, boolean tail) {
		LispVal expansion;
		if (ctx.functions.containsKey(runtime) && LispMacroExpander.isSharedClassSite(cons)) {
			expansion = new LispCons(new LispSymbol(runtime), cons.cdr());
		}
		else if (LispNames.CLASS_OF_RUNTIME.equals(runtime)) {
			expansion = LispMacroExpander.expandClassOf(cons, true, ctx.usesSynonymStreams, ctx.usesStreamValues,
					ctx.closRegistry, ctx.functions.containsKey(LispNames.CLASS_DESIGNATOR_RUNTIME));
		}
		else {
			expansion = LispMacroExpander.expandClassDesignator(cons, true, ctx.usesSynonymStreams,
					ctx.usesStreamValues, ctx.closRegistry);
		}
		compileExpansion(expansion, ctx, tail);
	}

	private static void compileCons(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCons(cons, ctx, false);
	}

	/**
	 * Compiles a compound form. {@code tail} is the consumed {@code Ctx.tailPosition}:
	 * passed EXPLICITLY to the tail-transparent forms and the call emitters below rather
	 * than read back off the context, so a compiler that reaches one of them directly
	 * (not through {@code compileExpr}) can never see a stale marker.
	 */
	private static void compileCons(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		compileCons(cons, ctx, tail, null);
	}

	/**
	 * Runs an emission of a form that does not go through the operator dispatch -- a
	 * float site's operand computed raw ({@link WasmDeclaredDoubles}) -- under what
	 * {@link #compileCons} gives every form: its operator, its line, its warnings.
	 * @param cons the form
	 * @param ctx the compile context
	 * @param emission what the form compiles to
	 */
	static void compileAsForm(LispCons cons, WasmLispCompiler.Ctx ctx, Runnable emission) {
		compileCons(cons, ctx, false, emission);
	}

	private static void compileCons(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail,
			@org.jspecify.annotations.Nullable Runnable emission) {
		// The innermost form's operator names a wrong-type operand's report
		// (WasmOperandTypes): a numeric helper called while compiling THIS form is
		// called under its operator, one called while compiling an argument form under
		// that form's.
		String outerOperator = ctx.operator;
		ctx.operator = cons.car() instanceof LispSymbol head ? head.name() : null;
		// --report-locations: the frame's line local holds this form's line while it runs
		// (WasmUncaughtLocations; a no-op outside a frame).
		long located = WasmUncaughtLocations.enterForm(cons, ctx);
		// A warning about a form a macro built is placed at this one when it is the
		// innermost located form around it (CompileWarnings).
		LispCons enclosing = SourceProvenance.enterForm(cons);
		try {
			if (emission == null) {
				compileConsLocated(cons, ctx, tail);
			}
			else {
				emission.run();
			}
		}
		catch (RuntimeException ex) {
			// The innermost cons that came from source names the position; the exception
			// itself is rethrown untouched, since passes above catch it by type.
			throw SourceProvenance.noteFailure(cons, InternalOperatorCalls.refusal(cons, ex));
		}
		finally {
			ctx.operator = outerOperator;
			SourceProvenance.leaveForm(enclosing);
		}
		WasmUncaughtLocations.leaveForm(located, cons, ctx);
	}

	/**
	 * Compiles {@code cons} through the operator dispatch again, from inside that
	 * dispatch: the per-operation path of a site whose fused entry point declines it
	 * ({@link WasmSizeChoice}).
	 * @param cons the form being compiled
	 * @param ctx the compile context
	 * @param tail whether the form is in tail position
	 */
	static void compileDispatched(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		compileConsLocated(cons, ctx, tail);
	}

	/**
	 * Clears the {@code %mv-spill} channel behind a kernel called in place of a library
	 * function: the function's tail would have, and the tail walk leaves its call alone
	 * ({@link LispMacroExpander#settleMvTail}).
	 */
	private static void settleKernelCall(WasmLispCompiler.Ctx ctx) {
		Integer channel = ctx.globalIndices.get(LispNames.MV_SPILL);
		if (channel != null) {
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EQ);
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(channel);
		}
	}

	/**
	 * Refuses a dotted list where a form stands: the {@code toList()} walks would drop
	 * its tail, which is meaningful only as data.
	 * @param form the form
	 */
	static void requireProperList(LispCons form) {
		if (!form.isProperList()) {
			throw new UnsupportedOperationException("Improper list in call position: " + form.print());
		}
	}

	private static void compileConsLocated(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		LispVal head = cons.car();
		requireProperList(cons);
		if (ctx.asyncResume != null) {
			// A strict call with an await somewhere in its arguments hoists them into
			// a let* so the await lands at a spine position (WasmAwaitNormalizer).
			LispVal hoisted = WasmAwaitNormalizer.hoistCallArgs(cons, ctx);
			if (hoisted != null) {
				ctx.asyncSpine = ctx.asyncSpineCurrent;
				compileExpr(hoisted, ctx);
				return;
			}
		}
		if (head instanceof LispSymbol sym) {
			if (LispNames.RUN_TOP_GROUP.equals(sym.name())) {
				// A top-level group's forms, run where this thunk body stands: the
				// top-level emission compiled them into chunk functions _start does not
				// call (compiler/SplicedComponentGroups), each an arity-0 callable
				// ((env) -> eq) like every chunk. Lambda bodies compile after _start, so
				// the chunks are known here.
				for (int chunk : ctx.topGroupChunks.getOrDefault(SplicedComponentGroups.runTopGroupIndex(cons),
						java.util.List.of())) {
					ctx.writer.write(Instruction.REF_NULL);
					ctx.writer.writeHeapType(Type.EQ);
					ctx.writer.write(Instruction.CALL);
					ctx.writer.writeUnsignedLeb128(chunk);
					ctx.writer.write(Instruction.DROP);
				}
				ctx.writer.write(Instruction.REF_NULL);
				ctx.writer.writeHeapType(Type.EQ);
				return;
			}
			// A wrapped built-in called with a count its lambda list rules out never
			// reaches a lowering, which would drop the surplus or index past the form: it
			// evaluates its arguments and signals the interpreter's program-error
			// (compiler/BuiltinCallArity). A program's own definition of the name keeps
			// its own call path -- unless it is a native built-in's and its lambda list
			// takes the built-in's own counts (a library's implementation of it), which
			// reports as the built-in.
			boolean builtinCall = !ctx.userDefunNames.contains(sym.name())
					|| ctx.builtinShapedDefuns.contains(sym.name());
			LispVal wrongCount = builtinCall ? BuiltinCallArity.wrongCountSignal(cons) : null;
			if (wrongCount != null) {
				compileExpr(wrongCount, ctx);
				return;
			}
			// An argument the operator accepts and ignores -- by position, in a count no
			// lowering takes (read's recursive-p, subtypep's environment), or by keyword
			// (make-hash-table's :size) -- is evaluated in its place and the call
			// compiled without it.
			LispVal withoutIgnored = builtinCall
					? IgnoredArgument.drop(cons, name -> WasmArithCompiler.isQuietVariable(name, ctx)) : cons;
			if (withoutIgnored != cons) {
				compileExpansion(withoutIgnored, ctx, tail);
				return;
			}
			// --simd: the vectorizable vec: kernels are routed to the emitted v128
			// runtime
			// helpers instead of the scalar vec.lisp defun of the same name.
			if (ctx.simd && WasmVecSimdCompiler.handles(sym.name())) {
				WasmVecSimdCompiler.compile(sym.name(), cons, ctx);
				settleKernelCall(ctx);
				return;
			}
			// --simd: the fifteen accelerated linalg: kernels. Unlike vec:, each call is
			// guarded -- a kernel that declines the operands (a general array, a mixed
			// width, a shape error) returns null and the emitted call site runs the
			// scalar linalg.lisp defun over the same locals.
			if (ctx.simd && WasmLinalgSimdCompiler.handles(sym.name())) {
				WasmLinalgSimdCompiler.compile(sym.name(), cons, ctx);
				settleKernelCall(ctx);
				return;
			}
			PackageRegistry.QualifiedName qn = sym.qualifiedName();
			if (qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg())) {
				if (LispNames.VERSION.equals(qn.member())) {
					WasmVersionCompiler.compile(cons, ctx);
					return;
				}
				if (LispNames.FETCH.equals(qn.member())) {
					if (ctx.component || ctx.hostFetch) {
						// Under --component, fetch is the spliced http.lisp defun (over
						// wit-imported wasi:http) on BOTH serve and non-serve -- a served
						// handler that fetches reaches http.lisp's fetch half too. Under
						// --no-wasi --host-fetch it is the spliced HostFetchLibrary
						// defun over the injected env.fetch host import. Either way, run
						// the compile-time checks a defun cannot -- arity and a literal
						// unsupported :method -- then fall through to the ordinary call
						// path, which resolves the defun. Preview 1 keeps the special
						// form (the component-only compile error).
						WasmFetchCompiler.validate(cons);
					}
					else {
						WasmFetchCompiler.reject(ctx.noWasi);
					}
				}
				if (LispNames.HTTP_HANDLER.equals(qn.member())) {
					// In component mode HttpLibrary.process rewrites http-handler into
					// the %serve-handle export before compilation, so it never reaches
					// here; reaching here means Preview 1 (no --component), which has
					// no incoming TCP by design (.kb/tcp-sockets.md). A CALL-TIME error
					// (the socket policy), not a compile error: the call may be
					// dead code -- the clack-handler-rontolisp shim's run defun is
					// compiled whenever clack is loaded, reached only by an actual
					// clackup.
					WasmExprCompiler.compileExpr(LispMacroExpander.callTimeUnsupportedStub(LispNames.HTTP_HANDLER
							+ " requires --component (it compiles to a wasi:http/incoming-handler component "
							+ "runnable with `wasmtime serve`)"), ctx);
					return;
				}
				if (LispNames.AWAIT.equals(qn.member())) {
					WasmAwaitCompiler.compile(cons, ctx);
					return;
				}
				if (LispNames.FUTUREP.equals(qn.member())) {
					// one ref.test against TYPE_P1_FUTURE (the degenerate Preview-1
					// future), plus TYPE_FUTURE under the asyncMode state machines
					WasmFuturepCompiler.compile(cons, ctx);
					return;
				}
				if (LispNames.ASYNC_RUN.equals(qn.member())) {
					WasmAsyncRunCompiler.compile(cons, ctx);
					return;
				}
				if (LispNames.ASYNC.equals(qn.member())) {
					// normally rewritten by the compile() pre-pass; a stray nested
					// wrapper expands to async-defun/async-lambda and re-dispatches here
					WasmExprCompiler.compileExpr(LispMacroExpander.expandAsync(cons), ctx);
					return;
				}
				if (LispNames.ASYNC_DEFUN.equals(qn.member())) {
					if (ctx.futureTypeIndex >= 0) {
						// asyncMode compiles top-level async-defuns as state machines;
						// there is no nested form (the degenerate %async-run lowering
						// would silently change its semantics).
						throw new UnsupportedOperationException(LispNames.ASYNC_DEFUN_QUALIFIED
								+ " is only supported as a top-level form with --component"
								+ " (use rontolisp:async-lambda for a nested async function)");
					}
					// normally lowered by the compile() pre-pass; a stray nested form
					// lowers here
					WasmExprCompiler.compileExpr(LispMacroExpander.expandAsyncDefun(cons), ctx);
					return;
				}
				if (LispNames.ASYNC_LAMBDA.equals(qn.member())) {
					if (ctx.futureTypeIndex >= 0) {
						WasmAsyncEmit.compileAsyncLambdaValue(cons, ctx);
						return;
					}
					WasmExprCompiler.compileExpr(LispMacroExpander.expandAsyncLambda(cons), ctx);
					return;
				}
				if (LispNames.FUTURE_NEW_INTERNAL.equals(qn.member())
						|| LispNames.FUTURE_SETTLE_INTERNAL.equals(qn.member())
						|| LispNames.TASK_SWAP_INTERNAL.equals(qn.member())
						|| LispNames.WAIT_SET_SWAP_INTERNAL.equals(qn.member())
						|| LispNames.FUTURE_REJECT_INTERNAL.equals(qn.member())
						|| LispNames.SUBTASK_FUTURE_INTERNAL.equals(qn.member())
						|| LispNames.STREAM_NEW_INTERNAL.equals(qn.member())
						|| LispNames.FUTURE_FORCE_INTERNAL.equals(qn.member())
						|| LispNames.FUTURE_SETTLED_INTERNAL.equals(qn.member())
						|| LispNames.FUTURE_DEFERRED_INTERNAL.equals(qn.member())) {
					WasmFutureInternalCompiler.compile(qn.member(), cons, ctx);
					return;
				}
				if (LispNames.READ_LINE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.READ_CHAR_RAW_INTERNAL.equals(qn.member())
						|| LispNames.PEEK_CHAR_RAW_INTERNAL.equals(qn.member())
						|| LispNames.READ_BYTE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.WRITE_LINE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.WRITE_BYTE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.WRITE_STRING_RAW_INTERNAL.equals(qn.member())
						|| LispNames.FRESH_LINE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.READ_SEQUENCE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.WRITE_SEQUENCE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.CLOSE_RAW_INTERNAL.equals(qn.member())
						|| LispNames.LISTEN_RAW_INTERNAL.equals(qn.member())
						|| LispNames.FORCE_OUTPUT_RAW_INTERNAL.equals(qn.member())
						|| LispNames.OPEN_STREAM_P_RAW_INTERNAL.equals(qn.member())) {
					// The NATIVE stream built-ins under their internal alias names: the
					// %io-* socket-dispatch defuns a socket provider splices
					// (sockets.lisp under --component, runner-sockets.lisp on a --native
					// module) fall back through these, so the compile-time socket rewrite
					// of the public names cannot recurse (the names exist only
					// post-splice).
					// The socket rewrite maps a 0/1-argument (read-char s) to
					// (%io-read-char s), whose non-socket arm lands here -- so the typed
					// end-of-file lowering has to apply under the alias too, or a
					// module would keep the old uncatchable TRAP for exactly the
					// programs that splice a provider.
					LispVal wideRaw = switch (qn.member()) {
						case LispNames.READ_BYTE_RAW_INTERNAL ->
							ctx.functions.containsKey(LispNames.WIDE_READ_BYTE_INTERNAL)
									? LispMacroExpander.expandWideReadByte(cons) : null;
						case LispNames.WRITE_BYTE_RAW_INTERNAL ->
							ctx.functions.containsKey(LispNames.WIDE_WRITE_BYTE_INTERNAL)
									? LispMacroExpander.expandWideWriteByte(cons) : null;
						default -> null;
					};
					if (wideRaw != null) {
						// A wide element composes above the octet primitive, the public
						// case's lowering (.kb/read-load-streams.md).
						WasmExprCompiler.compileExpr(wideRaw, ctx);
						return;
					}
					LispVal typedRaw = switch (qn.member()) {
						case LispNames.READ_CHAR_RAW_INTERNAL, LispNames.READ_BYTE_RAW_INTERNAL,
								LispNames.PEEK_CHAR_RAW_INTERNAL ->
							LispMacroExpander.expandReadEofSignal(cons, true,
									ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR));
						case LispNames.READ_LINE_RAW_INTERNAL -> LispMacroExpander.expandReadEofSignal(cons, false,
								ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR));
						default -> null;
					};
					if (typedRaw != null) {
						WasmExprCompiler.compileExpr(typedRaw, ctx);
						return;
					}
					switch (qn.member()) {
						case LispNames.READ_LINE_RAW_INTERNAL -> {
							// The %io-read-line fallback a component's socket splice
							// routes a non-socket read-line through: wrap like the
							// public case, so a component's read-line result carries
							// the same identity as Preview 1's. The eof-value shape
							// takes the same detour, so only the LINE is wrapped.
							LispVal compatRaw = LispMacroExpander.expandReadLineCompat(cons);
							if (compatRaw != null) {
								WasmExprCompiler.compileExpr(compatRaw, ctx);
							}
							else {
								WasmReadLineCompiler.compile(cons, ctx);
								WasmEmitHelper.emitToMutStrCall(ctx);
							}
						}
						case LispNames.READ_CHAR_RAW_INTERNAL -> WasmReadCharCompiler.compile(cons, ctx);
						case LispNames.PEEK_CHAR_RAW_INTERNAL -> WasmPeekCharCompiler.compile(cons, ctx);
						case LispNames.LISTEN_RAW_INTERNAL -> WasmListenCompiler.compile(cons, ctx);
						case LispNames.FORCE_OUTPUT_RAW_INTERNAL -> compileForceOutput(cons, ctx);
						case LispNames.READ_BYTE_RAW_INTERNAL -> WasmReadByteCompiler.compile(cons, ctx);
						case LispNames.WRITE_LINE_RAW_INTERNAL -> WasmWriteLineCompiler.compile(cons, ctx);
						case LispNames.WRITE_BYTE_RAW_INTERNAL -> WasmWriteByteCompiler.compile(cons, ctx);
						case LispNames.WRITE_STRING_RAW_INTERNAL ->
							WasmWriteStringCompiler.compileWriteString(cons, ctx);
						case LispNames.FRESH_LINE_RAW_INTERNAL -> WasmFreshLineCompiler.compile(cons, ctx);
						case LispNames.READ_SEQUENCE_RAW_INTERNAL ->
							compileExpansion(guardPackedForWideStreams(LispMacroExpander.expandReadSequence(cons, false,
									characterStreams(ctx), boundsCheck(ctx)), ctx), ctx, tail);
						case LispNames.WRITE_SEQUENCE_RAW_INTERNAL ->
							compileExpansion(guardPackedForWideStreams(LispMacroExpander.expandWriteSequence(cons,
									false, characterStreams(ctx), boundsCheck(ctx)), ctx), ctx, tail);
						// The designator resolution has to apply under the alias too:
						// the socket rewrite maps (close s) to (%io-close s), whose
						// non-socket arm lands here, so without it a component would
						// hand a synonym stream or an open-stream VALUE to the
						// handle-typed close and TRAP. The read/write aliases need
						// nothing -- they share the compilers whose designator seam
						// already resolves it.
						case LispNames.OPEN_STREAM_P_RAW_INTERNAL -> compileOpenStreamP(cons, ctx);
						default -> compileClose(cons, ctx);
					}
					return;
				}
				if (LispNames.STREAM_HANDLE_P_INTERNAL.equals(qn.member())) {
					WasmConditionCompiler.compile(cons, ctx, false);
					WasmEmitHelper.emitBoolFromI32(ctx);
					return;
				}
				if (LispNames.STR_BYTE_LENGTH_INTERNAL.equals(qn.member())
						|| LispNames.STR_BYTE_REF_INTERNAL.equals(qn.member())
						|| LispNames.STR_FROM_BYTE_INTERNAL.equals(qn.member())
						|| LispNames.STR_FROM_OCTETS_INTERNAL.equals(qn.member())
						|| LispNames.STR_DECODE_RAW_INTERNAL.equals(qn.member())) {
					// Byte-level string access for the socket providers' chunk
					// bookkeeping (sockets.lisp, runner-sockets.lisp): a socket chunk's
					// BYTES are the wire truth, and the character accessors UTF-8-decode
					// them (the names exist only post-splice).
					WasmStrByteCompiler.compile(qn.member(), cons, ctx);
					return;
				}
				if (LispNames.COPY_EQUAL_TABLE_INTERNAL.equals(qn.member())) {
					// The copy every Clojure map verb takes: _ht_copy, which shares an
					// equal table's structure.
					WasmHashTableCompiler.compileCopy(cons, ctx);
					return;
				}
				if (LispNames.JSON_DECODE_INTERNAL.equals(qn.member())
						|| LispNames.JSON_ENCODE_INTERNAL.equals(qn.member())
						|| LispNames.JSON_SCAN_INTERNAL.equals(qn.member())) {
					// json.lisp's wasm-GC entry points: the module's JSON codec and scan.
					WasmJsonCompiler.compile(qn.member(), cons, ctx);
					return;
				}
				if (LispNames.OCTETS_TO_STRING_PACKED_INTERNAL.equals(qn.member())) {
					// The native half of the prelude's lenient octet decoder: a packed
					// (unsigned-byte 8) vector decoded (one copy when it is valid UTF-8,
					// a transcode of the lenient arms when not), or nil for any other
					// value.
					if (cons.toList().size() != 2) {
						throw new UnsupportedOperationException(
								"rontolisp::" + qn.member() + " expects 1 argument, got " + (cons.toList().size() - 1));
					}
					WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
					ctx.writer.write(Instruction.CALL);
					ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_IV_UTF8_STR);
					return;
				}
				if (LispNames.TRAP_INTERNAL.equals(qn.member())) {
					if (cons.cdr() != LispNil.INSTANCE) {
						throw new UnsupportedOperationException("rontolisp::" + qn.member() + " expects no argument");
					}
					// stack-polymorphic, as a signalled error's instruction is
					ctx.writer.write(Instruction.UNREACHABLE);
					return;
				}
				boolean entropyByte = LispNames.RANDOM_BYTE_INTERNAL.equals(qn.member());
				if (entropyByte || LispNames.RANDOM_LONG_INTERNAL.equals(qn.member())) {
					if (ctx.noWasi && !ctx.hostRandom) {
						// The one place where the module-local PRNG must NOT stand in
						// for the host. `random` is an inlined SplitMix64 on EVERY wasm
						// build (CL's random is a pseudo-random draw from
						// *random-state*, so a module-local generator -- with a fixed
						// start where there is no host to seed it from -- is inside its
						// contract, .kb/random.md), but random-bytes promises
						// CRYPTOGRAPHIC entropy -- answering that from a fixed-seed
						// generator is precisely the "data the program cannot tell from
						// real" the trapping stubs exist to avoid. A call-time error, not
						// a compile error: the site may be dead code in a spliced
						// library.
						// --host-random lifts exactly this: the random_get slot then
						// forwards to a host import, so the bytes ARE the host's and
						// nothing is being passed off as something it is not.
						WasmExprCompiler
							.compileExpr(LispMacroExpander.callTimeUnsupportedStub("rontolisp:" + LispNames.RANDOM_BYTES
									+ " requires a host entropy source, which --no-wasi excludes (a --no-wasi module"
									+ " imports nothing; its `random` is a deterministic generator and must not be"
									+ " passed off as cryptographic entropy). Add --host-random to route random_get"
									+ " at a host import (env.random_get) and this works again"), ctx);
						return;
					}
					// One cryptographically strong byte: the low byte of a WASI
					// random_get draw (real host entropy in Preview 1, wasi:random
					// under --component, the env.random_get host import under
					// --no-wasi --host-random), boxed as an i31 fixnum. A host call PER
					// BYTE, deliberately -- this and %random-long, all eight bytes of
					// one draw, are the callers `random`'s cheap module-local generator
					// may never answer.
					if (entropyByte) {
						WasmRandomCompiler.compileRandomByte(cons, ctx);
					}
					else {
						WasmRandomCompiler.compileRandomLong(cons, ctx);
					}
					return;
				}
				if (LispNames.WAIT_FOR.equals(qn.member()) && !ctx.component) {
					// Under --component, wait-for is the spliced wait.lisp defun (over
					// the wit-imported wasi:clocks monotonic-clock, a pending future the
					// scheduler settles) -- the symbol falls through to the ordinary
					// call path, which resolves the defun. Preview 1 keeps the special
					// form (the compile error: no host timer), and so does a --no-wasi
					// build of either shape, whose message names the actual conflict.
					if (ctx.noWasi) {
						throw new UnsupportedOperationException("rontolisp:" + qn.member()
								+ " requires the component's wasi:clocks timer import, which --no-wasi excludes"
								+ " (a --no-wasi build imports nothing); drop --no-wasi");
					}
					throw new UnsupportedOperationException(
							"rontolisp:" + qn.member() + " requires the interpreter, the JVM backend or --component"
									+ " (no host timer is wired on Preview 1 WASM)");
				}
				if (LispNames.ASYNC_STREAMP.equals(qn.member()) || LispNames.STREAM_READ.equals(qn.member())
						|| LispNames.STREAM_CLOSE.equals(qn.member())) {
					// streamp/stream-read/stream-close operate on whichever first-class
					// stream value this module can hold: the TYPE_WASI_STREAM of an
					// asyncMode --component's fetch/serve bodies, or the TYPE_P1_STREAM a
					// Preview 1 / --no-wasi module builds over a host import.
					if (ctx.wasiStreamTypeIndex >= 0 || ctx.p1StreamTypeIndex >= 0) {
						WasmStreamCompiler.compile(qn.member(), cons, ctx);
						return;
					}
					// No stream value can EXIST here (nothing names %stream-new, and
					// there is no async block to produce one). The predicate is still
					// total -- nothing is a stream, so streamp is nil ...
					if (LispNames.ASYNC_STREAMP.equals(qn.member())) {
						WasmStreamCompiler.compileStreampConstantNil(cons, ctx);
						return;
					}
					// ... and every argument of a read or a close is a non-stream: the
					// operator's type-error, as on every other backend. The SITE may
					// still be dead code (the clack-handler-rontolisp bridge drains a
					// request body it can never receive on Preview 1), so it signals at
					// CALL time and never rejects the program (the socket policy).
					WasmStreamCompiler.compileNoStream(qn.member(), cons, ctx);
					return;
				}
				if (LispNames.MAKE_STREAM.equals(qn.member()) || LispNames.STREAM_WRITE.equals(qn.member())) {
					throw new UnsupportedOperationException(
							"rontolisp:" + qn.member() + " requires the interpreter or the JVM backend"
									+ " (guest-created streams are not available on the WASM backends yet; a"
									+ " --component program's streams come from fetch / http-handler bodies)");
				}
				if ((LispNames.HOST_LOOKUP_INTERNAL.equals(qn.member())
						|| LispNames.HOST_NAME_OF_INTERNAL.equals(qn.member())
						|| LispNames.HOST_LOCAL_INTERNAL.equals(qn.member()))
						&& !ctx.functions.containsKey(LispNames.RONTOLISP_PKG + "::" + qn.member())) {
					// The host's resolver is a spliced defun where the target has one
					// (sockets.lisp on --component, runner-sockets.lisp on --native),
					// which the symbol then falls through to; elsewhere a call-time
					// error, as for the tcp built-ins below.
					WasmExprCompiler.compileExpr(LispMacroExpander.callTimeUnsupportedStub("rontolisp:" + qn.member()
							+ " requires the interpreter, the JVM backend, --component or --native"
							+ " (no host resolver is wired on Preview 1 WASM or a --no-wasi module)"), ctx);
					return;
				}
				if ((LispNames.TCP_CONNECT.equals(qn.member()) || LispNames.TCP_LISTEN.equals(qn.member())
						|| LispNames.TCP_ACCEPT.equals(qn.member()) || LispNames.TCP_LOCAL_PORT.equals(qn.member())
						|| LispNames.TCP_LOCAL_ADDRESS.equals(qn.member())
						|| LispNames.TCP_PEER_ADDRESS.equals(qn.member()) || LispNames.TCP_PEER_PORT.equals(qn.member())
						|| LispNames.TCP_SET_TIMEOUT.equals(qn.member())
						|| LispNames.TCP_READ_SOME_INTERNAL.equals(qn.member())
						|| LispNames.TCP_SOCKET_INTERNAL.equals(qn.member())
						|| LispNames.TCP_CONNECT_SOCKET_INTERNAL.equals(qn.member())
						|| LispNames.TCP_SHUTDOWN_INTERNAL.equals(qn.member())
						|| LispNames.TCP_OPTION_INTERNAL.equals(qn.member())
						|| LispNames.TCP_PENDING_INTERNAL.equals(qn.member())) && !ctx.component
						&& !ctx.socketsSpliced) {
					// Under --component the tcp built-ins are the spliced sockets.lisp
					// defuns (over the wit-imported wasi:sockets@0.3.0), and on a
					// --native module the spliced runner-sockets.lisp defuns (over the
					// runner's rltcp imports) -- the symbol falls through to the
					// ordinary call path, which resolves the defun (the wait-for
					// pattern). A plain Preview 1 module has no host sockets; the call
					// site compiles to a call-time error (not a compile error) so a
					// spliced library whose socket layer is dead code still compiles --
					// s-sql depends on cl-postgres but never opens a connection, and the
					// pruner cannot drop cl-postgres' defmethod-anchored socket chain.
					// A --no-wasi build (either shape) keeps the same call-time policy
					// with a message naming the actual conflict: a core module's
					// sockets are its host's once --host-sockets says so.
					WasmExprCompiler.compileExpr(LispMacroExpander.callTimeUnsupportedStub(ctx.noWasi
							? "rontolisp:" + qn.member() + (ctx.reactorComponent
									? " requires the component's wasi:sockets imports, which --no-wasi excludes (a"
											+ " --no-wasi build imports nothing); drop --no-wasi"
									: " requires the host's sockets, which a --no-wasi module imports only with"
											+ " --host-sockets (a --no-wasi build imports nothing); add --host-sockets")
							: "rontolisp:" + qn.member()
									+ " requires the interpreter, the JVM backend, --component or --native"
									+ " (no host socket API is wired on Preview 1 WASM)"),
							ctx);
					return;
				}
				if (LispNames.WITH_ARENA.equals(qn.member())) {
					// A reclamation boundary for --no-gc; the wasm-GC heap is
					// garbage-collected, so the body runs as a plain progn.
					compileExpansion(LispMacroExpander.expandWithArena(cons), ctx, tail);
					return;
				}
				if (LispNames.WITH_MUTEX.equals(qn.member())) {
					// The mutex form for its effects, then the body: acquire and release
					// are the identity here (WasmMutexCompiler), so no exit needs the
					// release an unwind-protect would run -- in a module of exception
					// handling a try_table and a rethrow around every volatile field's
					// access of a Java program. Nor does it flip the module into EH mode
					// (programUsesEhForm).
					compileExpansion(LispMacroExpander.expandWithMutexUncontended(cons), ctx, tail);
					return;
				}
				if (LispNames.BFLOAT16_BITS.equals(qn.member())) {
					// Real here, unlike the %ieee754-* quartet: sixteen bits fit an i31.
					WasmBFloat16Compiler.compileBits(cons, ctx);
					return;
				}
				if (LispNames.BITS_BFLOAT16.equals(qn.member())) {
					WasmBFloat16Compiler.compileFromBits(cons, ctx);
					return;
				}
				if (LispNames.FLOAT16_BITS.equals(qn.member())) {
					// Real here too: sixteen bits fit an i31.
					WasmFloat16Compiler.compileBits(cons, ctx);
					return;
				}
				if (LispNames.BITS_FLOAT16.equals(qn.member())) {
					WasmFloat16Compiler.compileFromBits(cons, ctx);
					return;
				}
				if (LispNames.WIDEN_FLOAT_BITS.equals(qn.member())) {
					WasmFloat16Compiler.compileWiden(cons, ctx);
					return;
				}
				if (LispNames.QUANTIZE.equals(qn.member()) || LispNames.DEQUANTIZE.equals(qn.member())) {
					// PERMANENT: the block-quantized weight matrix exists on the
					// interpreter and the JVM only (.kb/quantized-matrix.md), and these
					// two are the user-facing operations on it.
					throw am.ik.rontolisp.compiler.UnsupportedFloatWidth.refuseQuantized("the wasm-GC backend");
				}
				if (LispNames.MAKE_QUANTIZED_MATRIX.equals(qn.member()) || LispNames.QUANTIZED_ROWS.equals(qn.member())
						|| LispNames.QUANTIZED_QUANT_INTERNAL.equals(qn.member())
						|| LispNames.QUANTIZED_SCALE_INTERNAL.equals(qn.member())) {
					// A CALL-TIME signal, the shape the bfloat16 make-array arm takes:
					// gguf.lisp's Q8_0 arm and vec.lisp's integer-dot GEMV name these
					// in arms every backend compiles and only two can reach.
					WasmExprCompiler.compileExpr(LispMacroExpander.expandUnsupportedCall(cons,
							am.ik.rontolisp.compiler.UnsupportedFloatWidth.quantizedMessage("the wasm-GC backend")),
							ctx);
					return;
				}
				if (LispNames.QUANTIZED_MATRIX_P.equals(qn.member())) {
					// No quantized matrix can exist here, so the predicate is nil --
					// evaluated, so its argument's effects still happen.
					java.util.List<LispVal> predicateParts = cons.toList();
					if (predicateParts.size() != 2) {
						throw new UnsupportedOperationException(
								"rontolisp:quantized-matrix-p expects 1 argument, got " + (predicateParts.size() - 1));
					}
					WasmExprCompiler.compileExpr(new LispCons(new LispSymbol(LispNames.PROGN),
							new LispCons(predicateParts.get(1), new LispCons(LispNil.INSTANCE, LispNil.INSTANCE))),
							ctx);
					return;
				}
				if (LispNames.NARROW_FLOAT_BITS.equals(qn.member())) {
					WasmFloat16Compiler.compileNarrow(cons, ctx);
					return;
				}
				if (LispNames.MAKE_MUTEX.equals(qn.member()) || LispNames.MUTEX_ACQUIRE.equals(qn.member())
						|| LispNames.MUTEX_RELEASE.equals(qn.member())) {
					// No-ops: both WASM backends are single-threaded by construction.
					WasmMutexCompiler.compile(qn.member(), cons, ctx);
					return;
				}
				if ((LispNames.TLS_CONNECT.equals(qn.member()) || LispNames.TLS_UPGRADE.equals(qn.member()))
						&& !ctx.component && !(ctx.noWasi && !ctx.reactorComponent && ctx.socketsSpliced)) {
					// Under --component the CLIENT tls built-ins are the spliced tls.lisp
					// defuns (over the wit-imported wasi:tls@0.3.0-draft), and on a
					// --no-wasi module whose sockets are its host's (--host-sockets, the
					// one socket provider a --no-wasi module is spliced) the provider's
					// -- the symbol falls through to the ordinary call path like the tcp
					// family above. Preview 1 has no TLS host API (a --native runner's
					// sockets carry none either), so the call site compiles to a
					// call-time error, the tcp policy: dexador's request reaches the
					// cl+ssl shim's tls-upgrade on its https branch, live code no
					// http:// request runs, and a compile error refused the whole
					// program.
					WasmExprCompiler.compileExpr(LispMacroExpander.callTimeUnsupportedStub(ctx.noWasi
							? "rontolisp:" + qn.member() + (ctx.reactorComponent
									? " requires the component's wasi:tls imports, which --no-wasi excludes (a"
											+ " --no-wasi build imports nothing); drop --no-wasi"
									: " requires the host's sockets, which a --no-wasi module imports only with"
											+ " --host-sockets (a --no-wasi build imports nothing); add --host-sockets")
							: "rontolisp:" + qn.member() + " requires the interpreter, the JVM backend or --component"
									+ " (no TLS host API is wired on Preview 1 WASM, --native included)"),
							ctx);
					return;
				}
				if (LispNames.TLS_LISTEN.equals(qn.member()) || LispNames.TLS_LISTEN_PEM.equals(qn.member())
						|| LispNames.TLS_LISTEN_P12.equals(qn.member())) {
					// PERMANENT, not a not-yet: the wasi:tls proposal is client-only by
					// design -- client.wit is all any draft defines, there is no
					// server/accept interface to bind -- so TLS servers are
					// interpreter/JVM only on every WASM target, --component included.
					// (%tls-listen-p12 is the internal shape the tls-listen-pem inliner
					// produces on the JVM path; the name is normalized to tls-listen-pem
					// in the message.)
					String name = LispNames.TLS_LISTEN_P12.equals(qn.member()) ? LispNames.TLS_LISTEN_PEM : qn.member();
					throw new UnsupportedOperationException("rontolisp:" + name
							+ " is not supported on any WASM target: the wasi:tls proposal defines no server"
							+ " interface (it is client-only by design), so TLS servers are interpreter/JVM only");
				}
				// Other rontolisp: members (user defuns in that package) fall through.
			}
			// The uiop MACROS with real expansions. A macro cannot reach the uiop stub
			// lowering (which only sees function-call shapes), and these are not stubs:
			// smart-buffer's disk-spill path runs with-temporary-file, and the
			// definition wrappers (with-deprecation / with-upgradability) reach here for
			// the occurrences nested in an expression -- the flattening pass has already
			// spliced the top-level ones. One dispatcher shared with the interpreter,
			// the JVM compiler and FreeVarAnalyzer; unwindProtect = ctx.ehMode, like the
			// usocket with-*s below, so outside EH mode with-temporary-file's cleanup
			// runs on normal exit only.
			if (qn != null && UiopExports.isUiopFamily(qn.pkg())) {
				// Other uiop members fall through to the stub lowering.
				LispVal uiopMacro = LispMacroExpander.expandUiopMacro(cons, ctx.ehMode);
				if (uiopMacro != null) {
					compileExpr(uiopMacro, ctx);
					return;
				}
				// A uiop MACRO nothing implements yet, lowered HERE rather than in
				// WasmFunctionCallCompiler: its synthesized stub is a real variadic defun
				// (so the name is fboundp), which means the ordinary call path finds it
				// and compiles its ARGUMENT FORMS before signalling -- and a macro that
				// does nothing must not evaluate what it was handed. The stub lowering
				// further down only runs for a name with no defun at all.
				LispVal uiopStub = LispMacroExpander.expandUnimplementedUiopMacro(cons);
				if (uiopStub != null) {
					compileExpr(uiopStub, ctx);
					return;
				}
			}
			if (qn != null && LispNames.OBJC_PKG.equals(qn.pkg())
					&& LispNames.OBJC_WITH_AUTORELEASE_POOL.equals(qn.member())) {
				compileExpr(LispMacroExpander.expandObjcWithAutoreleasePool(cons), ctx);
				return;
			}
			// The usocket with-* convenience macros are built-in LispMacroExpander
			// expansions (the rontolisp:with-arena pattern) over the usocket.lisp defuns.
			if (qn != null && LispNames.USOCKET_PKG.equals(qn.pkg())) {
				switch (qn.member()) {
					// unwindProtect = ctx.ehMode: a literal usocket
					// with-*/guard flips the module into EH mode via the gate, so these
					// sites ride unwind-protect / the typed handler-case re-signal like
					// the interpreter and the JVM; the flag is only false for
					// internally-generated occurrences in a non-EH module.
					case LispNames.USOCKET_WITH_CLIENT_SOCKET -> {
						compileExpr(LispMacroExpander.expandUsocketWithClientSocket(cons, ctx.ehMode), ctx);
						return;
					}
					case LispNames.USOCKET_WITH_CONNECTED_SOCKET, LispNames.USOCKET_WITH_SERVER_SOCKET -> {
						compileExpr(LispMacroExpander.expandUsocketWithConnectedSocket(cons, ctx.ehMode), ctx);
						return;
					}
					case LispNames.USOCKET_WITH_SOCKET_LISTENER -> {
						compileExpr(LispMacroExpander.expandUsocketWithSocketListener(cons, ctx.ehMode), ctx);
						return;
					}
					case LispNames.USOCKET_GUARD -> {
						compileExpr(LispMacroExpander.expandUsocketGuard(cons, ctx.ehMode), ctx);
						return;
					}
					default -> {
						// Other usocket: members (the usocket.lisp defuns) fall through
						// to
						// the ordinary qualified-call path.
					}
				}
			}
			// bordeaux-threads:with-lock-held -- and its recursive twin, the shim's
			// lock being reentrant -- is the same built-in expansion as
			// rontolisp:with-mutex; the rest of the bt shim is bordeaux-threads.lisp
			// defuns, which fall through to the ordinary qualified-call path.
			if (qn != null && LispNames.BORDEAUX_THREADS_PKG.equals(qn.pkg())
					&& (LispNames.WITH_LOCK_HELD.equals(qn.member())
							|| LispNames.WITH_RECURSIVE_LOCK_HELD.equals(qn.member()))) {
				compileExpr(LispMacroExpander.expandWithMutex(cons, ctx.ehMode), ctx);
				return;
			}
			// torch:no-grad is a built-in LispMacroExpander expansion (the usocket with-*
			// pattern): a let that dynamically rebinds the spliced torch.lisp
			// defparameter torch::*grad-enabled* (ordinary special-binding
			// save/restore, so no EH mode is forced). The other torch: members are the
			// torch.lisp defuns and fall through to the ordinary qualified-call path.
			if (qn != null && LispNames.TORCH_PKG.equals(qn.pkg()) && LispNames.TORCH_NO_GRAD.equals(qn.member())) {
				compileExpr(LispMacroExpander.expandTorchNoGrad(cons), ctx);
				return;
			}
			// sleep: on Preview 1 %sleep-ms, a block in the injected poll_oneoff
			// (.kb/time-environment-builtins.md). Under --component it is the SPLICED
			// wait.lisp defun instead
			// (eval/WaitForLibrary), which awaits the real wasi:clocks timer and so
			// YIELDS -- the rest of the instance keeps running -- so the name falls
			// through to the ordinary call path that resolves the defun, exactly like
			// uiop:getenv above. The lowering cannot live here for the component: the
			// await it introduces has to exist before WasmLispCompiler's async pass runs,
			// and this compiler runs long after it. Reaching here with no such defun
			// means
			// the pipeline skipped the splice.
			// A program that defines its own function on a cl name loses every call site
			// the operator dispatch below claims -- silently, until this. Armed here and
			// disarmed in the switch's default arm (the ordinary call path, which DOES
			// resolve the defun), so a cl name this backend never intercepts stays
			// quiet: wait.lisp's `sleep` under --component, compile-runtime.lisp's
			// `compile`. See compiler/ClRedefinitionWarnings for why the answer is a
			// diagnostic rather than honouring the definition.
			boolean redefinedClFunction = ClRedefinitionWarnings.redefinesClFunction(sym.name(), ctx.userDefunNames);
			if (LispNames.SLEEP.equals(sym.name())) {
				if (!ctx.component) {
					if (redefinedClFunction) {
						warnClRedefinition(sym.name(), cons, ctx);
					}
					if (ctx.noWasi && ctx.functions.containsKey(HostTimer.SLEEP_FUNCTION)
							&& cons.toList().size() == 2) {
						// --host-timer: the host's timer, which suspends the call (JSPI)
						// and moves the module's clock before it returns -- the env.sleep
						// directive eval/HostTimerLibrary spliced, in milliseconds.
						LispVal millis = new LispCons(new LispSymbol(LispNames.MUL), new LispCons(cons.toList().get(1),
								new LispCons(new LispDouble(1000.0), LispNil.INSTANCE)));
						LispVal wait = new LispCons(new LispSymbol(HostTimer.SLEEP_FUNCTION),
								new LispCons(millis, LispNil.INSTANCE));
						compileExpr(new LispCons(new LispSymbol(LispNames.PROGN),
								new LispCons(wait, new LispCons(LispNil.INSTANCE, LispNil.INSTANCE))), ctx);
						return;
					}
					if (ctx.noWasi) {
						// Preview 1 waits in the host's poll_oneoff. A --no-wasi module
						// imports no timer, and its clock is a cell only the host writes,
						// which no host can do while a call is running -- so no interval
						// could elapse. Signalling names that; the argument still
						// evaluates for effect, and the condition is catchable like every
						// other --no-wasi refusal. --host-timer gives it the host's.
						compileExpr(LispMacroExpander.expandConstantResult(cons,
								LispMacroExpander.callTimeUnsupportedStub(sym.name()
										+ " cannot wait on a --no-wasi module: it imports no timer, and its clock"
										+ " cannot advance while a call is running (only a host write moves it), so"
										+ " no interval could elapse here")),
								ctx);
						return;
					}
					if (ctx.functions.containsKey(LispNames.OBJC_SLEEP_INTERNAL)) {
						// A --native program using objc: runs on thread 0, whose event
						// loop only turns while the module waits: its sleep is the
						// host's run loop (objc-native-primitives.lisp), never a poll.
						compileExpr(new LispCons(new LispSymbol(LispNames.OBJC_SLEEP_INTERNAL), cons.cdr()), ctx);
						return;
					}
					compileExpr(LispMacroExpander.expandSleep(cons), ctx);
					return;
				}
				if (!ctx.functions.containsKey(LispNames.SLEEP)) {
					throw new UnsupportedOperationException(LispNames.SLEEP
							+ " under --component is the spliced wait.lisp binding, but the program was compiled without it (eval/WaitForLibrary.process must run on the compile path)");
				}
			}
			// A rontolisp:-qualified name never reaches this switch -- sym.name() for one
			// is the QUALIFIED spelling ("RONTOLISP:FOO"), which matches none of the case
			// labels below (those are cl:/bare names). Add a rontolisp: primitive's case
			// to the qn.pkg()-keyed if-chain ABOVE instead (see rontolisp:version,
			// rontolisp:tcp-connect, rontolisp:bfloat16-bits for the shape); a case added
			// here compiles clean and then silently falls through to "undefined function"
			// at the call site.
			//
			// The dispatch is sliced across compileOperator1..5 because one switch over
			// every operator made this method ~28 KB of bytecode: past HotSpot's
			// HugeMethodLimit (8,000 B) a method is never JIT-compiled, and this one runs
			// once per compiled cons -- interpreted, it was 12% of a WASM compile's CPU.
			// HugeMethodTest pins every slice under the limit.
			if (!compileOperator1(sym, cons, ctx, tail) && !compileOperator2(sym, cons, ctx, tail)
					&& !compileOperator3(sym, cons, ctx, tail) && !compileOperator4(sym, cons, ctx, tail)
					&& !compileOperator5(sym, cons, ctx, tail)) {
				// The ordinary call path resolves the program's own defun, so
				// nothing was overridden here.
				redefinedClFunction = false;
				if (LispNames.isCarCdrComposition(sym.name())) {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandCarCdrComposition(cons), ctx);
				}
				// A direct call to a fusion-inlinable defun (mod32+/rol32-style
				// arithmetic wrapper) in a non-fused position: substitute and fuse
				// the body right here, so the call boundary's box/unbox round trip
				// disappears even outside a larger expression tree.
				else if (!WasmIntFusionCompiler.tryCompileDefunCall(cons, ctx, tail)) {
					// A defstruct predicate or slot reader is the type test or the field
					// read its body is, not a call of it.
					if (!WasmStructAccess.tryCompile(cons, ctx)) {
						WasmFunctionCallCompiler.compileDefault(sym.name(), cons, ctx, tail);
					}
				}
			}
			if (redefinedClFunction) {
				warnClRedefinition(sym.name(), cons, ctx);
			}
		}
		else if (head instanceof LispCons headCons && headCons.car() instanceof LispSymbol headSym
				&& LispNames.LAMBDA.equals(headSym.name())) {
			WasmLambdaCompiler.compileCall(headCons, cons, ctx, tail);
		}
		else {
			throw new UnsupportedOperationException("Cannot compile: " + cons.print());
		}
	}

	/**
	 * One slice of the operator dispatch of {@link #compileConsLocated} (see there).
	 * @param sym the operator
	 * @param cons the whole form
	 * @param ctx the compilation context
	 * @param tail whether the form is in tail position
	 * @return whether {@code sym} names an operator of this slice (the form is then
	 * compiled)
	 */
	private static boolean compileOperator1(LispSymbol sym, LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		switch (sym.name()) {
			case LispNames.ADD -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileArith(cons, ctx, WasmLispCompiler.FUNC_C_ADD);
				}
				else if (!WasmDeclaredDoubles.tryCompileBoxed(cons, ctx)
						&& !WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmArithCompiler.compile(cons, ctx, Instruction.F64_ADD, WasmLispCompiler.FUNC_RAT_ADD);
				}
			}
			case LispNames.SUB -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileArith(cons, ctx, WasmLispCompiler.FUNC_C_SUB);
				}
				else if (!WasmDeclaredDoubles.tryCompileBoxed(cons, ctx)
						&& !WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmArithCompiler.compile(cons, ctx, Instruction.F64_SUB, WasmLispCompiler.FUNC_RAT_SUB);
				}
			}
			case LispNames.MUL -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileArith(cons, ctx, WasmLispCompiler.FUNC_C_MUL);
				}
				else if (!WasmDeclaredDoubles.tryCompileBoxed(cons, ctx)
						&& !WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmArithCompiler.compile(cons, ctx, Instruction.F64_MUL, WasmLispCompiler.FUNC_RAT_MUL);
				}
			}
			case LispNames.DIV -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileArith(cons, ctx, WasmLispCompiler.FUNC_C_DIV);
				}
				else if (!WasmDeclaredDoubles.tryCompileBoxed(cons, ctx)) {
					WasmArithCompiler.compile(cons, ctx, Instruction.F64_DIV, WasmLispCompiler.FUNC_RAT_DIV);
				}
			}
			case LispNames.MOD -> {
				if (!WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmArithCompiler.compileModRem(cons, ctx, WasmLispCompiler.FUNC_RAT_MOD);
				}
			}
			case LispNames.REM -> {
				if (!WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmArithCompiler.compileModRem(cons, ctx, WasmLispCompiler.FUNC_RAT_REM);
				}
			}
			case LispNames.EQ -> compileComparison(cons, ctx, Instruction.I32_EQ, Instruction.F64_EQ);
			case LispNames.LT -> compileComparison(cons, ctx, Instruction.I32_LT_S, Instruction.F64_LT);
			case LispNames.GT -> compileComparison(cons, ctx, Instruction.I32_GT_S, Instruction.F64_GT);
			case LispNames.LE -> compileComparison(cons, ctx, Instruction.I32_LE_S, Instruction.F64_LE);
			case LispNames.GE -> compileComparison(cons, ctx, Instruction.I32_GE_S, Instruction.F64_GE);
			case LispNames.PRINT -> compilePrintOperator(cons, ctx, WasmPrintCompiler::compilePrint);
			case LispNames.PRIN1 -> compilePrintOperator(cons, ctx, WasmPrintCompiler::compilePrin1);
			case LispNames.PRINC ->
				compilePrintOperator(cons, ctx, (form, context, asks) -> WasmPrintCompiler.compilePrinc(form, context));
			case LispNames.TERPRI -> WasmTerpriCompiler.compile(cons, ctx);
			case LispNames.FRESH_LINE -> WasmFreshLineCompiler.compile(cons, ctx);
			// The public print-to-string names finish with the mutable-result wrap
			// every flipped producer emits (a no-op unless the producer flip is on);
			// the %princ-piece / %prin1-piece aliases the expander builds its own
			// pieces with are the same routed conversion WITHOUT it
			// (.kb/string-write-runtime.md, "Allocated strings are mutable with
			// identity").
			case LispNames.PRINC_TO_STRING -> {
				compilePrintOperator(cons, ctx,
						(form, context, asks) -> WasmPrincToStringCompiler.compile(form, context));
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			case LispNames.PRIN1_TO_STRING -> {
				compilePrintOperator(cons, ctx, WasmPrin1ToStringCompiler::compile);
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			case LispNames.PRINC_PIECE_INTERNAL -> compilePrintOperator(cons, ctx,
					(form, context, asks) -> WasmPrincToStringCompiler.compile(form, context));
			case LispNames.PRIN1_PIECE_INTERNAL -> compilePrintOperator(cons, ctx, WasmPrin1ToStringCompiler::compile);
			// The print-object-free aliases the generated renderer's fallback calls.
			case LispNames.PRINC_TO_STRING_RAW -> WasmPrincToStringCompiler.compile(cons, ctx);
			// A fold-produced fresh-string constant: the literal, plus one
			// mutable-copy wrap so each evaluation answers a fresh mutable string
			// (PureBuiltinFolder's %str-fresh spelling).
			case LispNames.STR_FRESH -> {
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			case LispNames.PRIN1_TO_STRING_RAW -> WasmPrin1ToStringCompiler.compile(cons, ctx, false);
			case LispNames.STRING_CONCAT -> WasmStringConcatCompiler.compile(cons, ctx);
			case LispNames.FIXED_DECIMAL -> WasmFixedDecimalCompiler.compile(cons, ctx);
			case LispNames.SHORTEST_DECIMAL, LispNames.SHORTEST_SCIENTIFIC, LispNames.SHORTEST_GENERAL ->
				WasmFixedDecimalCompiler.compileShortest(cons, ctx, sym.name());
			case LispNames.DOUBLE_TEXT -> WasmFixedDecimalCompiler.compileText(cons, ctx, false);
			case LispNames.SINGLE_TEXT -> WasmFixedDecimalCompiler.compileText(cons, ctx, true);
			// A rendered text as its format-control, and back, and a computed datum's
			// text (WasmStringRuntimeBuilder.buildTildeBody).
			case LispNames.TEXT_CONTROL_INTERNAL, LispNames.CONTROL_TEXT_INTERNAL, LispNames.DATUM_TEXT_INTERNAL -> {
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				WasmEmitHelper.emitCharvecToStrCall(ctx);
				ctx.datumTextCompiled[0] |= LispNames.DATUM_TEXT_INTERNAL.equals(sym.name());
				WasmRuntimeBuilder.emitTildeCall(ctx.writer, !LispNames.TEXT_CONTROL_INTERNAL.equals(sym.name()));
			}
			case LispNames.GENSYM -> WasmGensymCompiler.compile(cons, ctx);
			case LispNames.STRING -> WasmSymbolApiCompiler.compileString(cons, ctx, true);
			case LispNames.STRING_RAW -> WasmSymbolApiCompiler.compileString(cons, ctx, false);
			// The transport boundary's explicit render: normalize a mutable
			// character vector into its framed string, anything else through
			// unchanged (a no-op unless a character vector is possible).
			case LispNames.NORMALIZE_STRING -> {
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				WasmEmitHelper.emitCharvecToStrCall(ctx);
			}
			// (%substring string start end): the byte-level _subseq of the string's
			// immutable representation, with no character vector made of the slice as
			// subseq makes one (.kb/string-write-runtime.md).
			case LispNames.SUBSTRING_INTERNAL -> {
				java.util.List<LispVal> operands = cons.toList();
				WasmExprCompiler.compileExpr(operands.get(1), ctx);
				WasmEmitHelper.emitCharvecToStrCall(ctx);
				WasmExprCompiler.compileExpr(operands.get(2), ctx);
				WasmExprCompiler.compileExpr(operands.get(3), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_SUBSEQ);
			}
			// The case functions and the stream capture without the mutable-string wrap
			// their public names finish with (.kb/string-write-runtime.md).
			case LispNames.STRING_UPCASE_PIECE ->
				WasmStringUpcaseCompiler.compileUpcase(LispMacroExpander.normalizeStringDesignatorArg(cons, 1), ctx);
			case LispNames.STRING_DOWNCASE_PIECE ->
				WasmStringUpcaseCompiler.compileDowncase(LispMacroExpander.normalizeStringDesignatorArg(cons, 1), ctx);
			case LispNames.STRING_STREAM_PIECE -> WasmWriteStringCompiler.compileContents(cons, ctx);
			// (%string-order a b): two immutable strings compared as bytes, nothing
			// allocated (WasmStringRuntimeBuilder.buildStrOrderBody).
			case LispNames.STRING_ORDER -> {
				java.util.List<LispVal> operands = cons.toList();
				WasmExprCompiler.compileExpr(operands.get(1), ctx);
				WasmExprCompiler.compileExpr(operands.get(2), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_ORDER);
			}
			// (%string-code string index): the character's code, -1 outside the string
			// (WasmStringRuntimeBuilder.buildStrCodeBody).
			case LispNames.STRING_CODE -> {
				java.util.List<LispVal> operands = cons.toList();
				WasmExprCompiler.compileExpr(operands.get(1), ctx);
				WasmExprCompiler.compileExpr(operands.get(2), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CODE);
			}
			// (%string-hash string): String.hashCode()'s number, which _hash answers of
			// a string in a module with such a site.
			case LispNames.STRING_HASH -> {
				ctx.stringHashCompiled[0] = true;
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_HASH);
				ctx.writer.write(Instruction.I64_EXTEND_S_I32);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_INT_NEW);
			}
			case LispNames.SYMBOL_NAME -> WasmSymbolApiCompiler.compileSymbolName(cons, ctx);
			case LispNames.SYMBOL_NAME_RAW -> WasmSymbolApiCompiler.compileUnaryCall(cons, LispNames.SYMBOL_NAME_RAW,
					WasmLispCompiler.FUNC_PRINC_TO_STR, ctx);
			case LispNames.INTERN -> WasmSymbolApiCompiler.compileIntern(cons, ctx);
			case LispNames.FIND_SYMBOL -> WasmSymbolApiCompiler.compileFindSymbol(cons, ctx);
			case LispNames.FIND_SYMBOL_STATUS -> WasmSymbolApiCompiler.compileFindSymbolStatus(cons, ctx);
			case LispNames.CELL_PACKAGE_INTERNAL -> compileExpr(((LispCons) cons.cdr()).car(), ctx);
			// A runtime export/unexport/import/use-package/unuse-package (inside a
			// defun body): the compiled package registry is frozen, so evaluate the
			// arguments, check the packages they name and yield t. The use-list pair
			// goes together -- a literal top-level use-package is consumed at compile
			// time and has no runtime form here, so its inverse must not have one
			// either. Outside EH mode no symbol is checked, as by %check-symbol.
			case LispNames.EXPORT, LispNames.UNEXPORT, LispNames.IMPORT, LispNames.USE_PACKAGE,
					LispNames.UNUSE_PACKAGE ->
				compileExpansion(LispMacroExpander.expandRuntimeExport(cons, ctx.packageTable, ctx.usesRuntimePackages,
						name -> ctx.functions.containsKey(name) && (WasmEmitHelper.checksConsFields(ctx)
								|| !LispNames.REQUIRE_SYMBOLS_INTERNAL.equals(name))),
						ctx, tail);
			// The package-registry queries: answered from the use table baked in at
			// compile time (the compiled runtimes have no registry), plus the
			// runtime table when the program can create packages.
			case LispNames.LIST_ALL_PACKAGES, LispNames.PACKAGE_USE_LIST, LispNames.PACKAGE_USED_BY_LIST ->
				compileExpansion(LispMacroExpander.expandPackageQuery(cons, ctx.packageTable, ctx.packageUseTable,
						ctx.usesRuntimePackages, ctx.functions::containsKey), ctx, tail);
			// The printer's accessibility question (CLHS 22.1.3.3.1), answered from
			// the
			// table baked in at compile time (.kb/pretty-printer.md).
			case LispNames.SYMBOL_PRINT_BARE_P_INTERNAL -> compileExpansion(
					LispMacroExpander.expandSymbolPrintBareP(cons, ctx.symbolPrintTable, ctx.functions::containsKey),
					ctx, tail);
			case LispNames.HOME_SPELLING_INTERNAL -> compileExpansion(((LispCons) cons.cdr()).car(), ctx, tail);
			case LispNames.SYMBOL_PRINT_PREFIX_INTERNAL -> compileExpansion(
					LispMacroExpander.expandSymbolPrintPrefix(cons, ctx.symbolPrintTable, ctx.functions::containsKey),
					ctx, tail);
			case LispNames.PRINT_PACKAGE_RAW_P_INTERNAL -> compileExpansion(
					LispMacroExpander.expandPrintPackageRawP(ctx.symbolPrintTable, ctx.functions::containsKey), ctx,
					tail);
			case LispNames.PRINT_CASED_QUALIFIER_INTERNAL ->
				compileExpansion(LispMacroExpander.expandPrintQualifier(cons, ctx.functions::containsKey), ctx, tail);
			case LispNames.PRINT_CASED_FOLD_LEAF_INTERNAL, LispNames.PRINT_CASED_RADIXED_LEAF_INTERNAL ->
				compileExpansion(LispMacroExpander.expandPrintCasedLeaf(cons, ctx.printControlVariables), ctx, tail);
			case LispNames.PRINT_CASED_OPEN_INTERNAL, LispNames.PRINT_CASED_CLOSE_INTERNAL ->
				compileExpansion(LispMacroExpander.expandPrintCasedStream(cons, ctx.usesStreamValues), ctx, tail);
			case LispNames.DECIMAL_PIECE_INTERNAL,
					LispNames.DECIMAL_PRINC_INTERNAL ->
				compileExpansion(LispMacroExpander.expandDecimalLeaf(cons,
						ctx.functions.containsKey(LispNames.DECIMAL_TEXT_INTERNAL),
						LispMacroExpander.signalsRawFailures(ctx.functions::containsKey)), ctx, tail);
			case LispNames.PRINT_CASED_RAW_LEAF_INTERNAL, LispNames.PRINT_CASED_TEXT_LEAF_INTERNAL,
					LispNames.PRINT_CASED_INSTANCE_CHECK_INTERNAL, LispNames.PRINT_WITHOUT_READABLY_INTERNAL ->
				compileExpansion(LispMacroExpander.expandPrintReadableLeaf(cons,
						ctx.functions.containsKey(LispNames.PRINT_NOT_READABLE_INTERNAL)), ctx, tail);
			case LispNames.PRINT_CASED_TYPE_NAME_INTERNAL ->
				compileExpansion(
						LispMacroExpander.expandPrintedTypeName(cons,
								ctx.printControls && ctx.functions.containsKey(LispNames.PRINT_CASED_INTERNAL)),
						ctx, tail);
			case LispNames.PRINT_OBJECT_DEFAULT_INTERNAL ->
				compileExpansion(LispMacroExpander.expandPrintObjectDefault(cons.toList().get(1),
						ctx.functions.containsKey(LispMacroExpander.POS_DEFAULT),
						ctx.closRegistry.printObjectDefaultReports()), ctx, tail);
			case LispNames.MAKE_SYMBOL -> WasmSymbolApiCompiler.compileMakeSymbol(cons, ctx);
			case LispNames.BOUNDP -> WasmSymbolApiCompiler.compileBoundp(cons, ctx);
			case LispNames.FBOUNDP -> WasmSymbolApiCompiler.compileFboundp(cons, ctx);
			case LispNames.SYMBOL_VALUE -> WasmSymbolApiCompiler.compileSymbolValue(cons, ctx);
			case LispNames.SET -> WasmSymbolApiCompiler.compileSet(cons, ctx);
			case LispNames.MAKUNBOUND -> WasmSymbolApiCompiler.compileMakunbound(cons, ctx);
			case LispNames.FMAKUNBOUND -> WasmSymbolApiCompiler.compileFmakunbound(cons, ctx);
			case LispNames.SET_SYMBOL_FUNCTION_INTERNAL -> WasmSymbolApiCompiler.compileSetSymbolFunction(cons, ctx);
			case LispNames.FENV_FUNCTION_INTERNAL -> WasmSymbolApiCompiler.compileFenvFunction(cons, ctx);
			case LispNames.RESTORE_COMPILED_DEFINITION_INTERNAL ->
				WasmSymbolApiCompiler.compileRestoreCompiledDefinition(cons, ctx);
			case LispNames.SETF_FUNCTION_SYMBOL_INTERNAL -> WasmSymbolApiCompiler.compileSetfFunctionSymbol(cons, ctx);
			case LispNames.UNDEFINED_SETF_FUNCTION_INTERNAL ->
				WasmSymbolApiCompiler.compileUndefinedSetfFunction(cons, ctx);
			// Only a COMPUTED designator reaches here: PackageResolver folds a
			// literal
			// one to the quoted package keyword before the compiler ever sees it
			// (unless the program can create packages at run time).
			case LispNames.FIND_PACKAGE ->
				compileExpansion(LispMacroExpander.expandRuntimeFindPackage(cons.toList().get(1), ctx.packageTable,
						ctx.usesRuntimePackages, ctx.functions::containsKey), ctx, tail);
			case LispNames.CONCATENATE -> {
				WasmExprCompiler.compileExpr(ConcatenateForms.expand(cons, ctx.usesSeqString, ctx.closRegistry), ctx);
				// The string family's fresh result carries a writable identity
				// (a no-op unless the producer flip is on -- see _to_mut_str).
				if (ConcatenateForms.literalResultFamily(cons.toList().get(1),
						ctx.closRegistry) == ConcatenateForms.ResultFamily.STRING) {
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			case LispNames.READ_LINE -> {
				LispVal typed = LispMacroExpander.expandReadEofSignal(cons, false,
						ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR));
				LispVal compat = typed == null ? LispMacroExpander.expandReadLineCompat(cons) : null;
				if (typed != null) {
					WasmExprCompiler.compileExpr(typed, ctx);
				}
				else if (compat != null) {
					// (read-line s nil eof-value) -> (or (read-line s) eof-value).
					// Compiling the rewrite here rather than below the wrap keeps
					// the wrap on the LINE only: the eof-value is the caller's own
					// object and must come back by identity, not as a copy of it.
					WasmExprCompiler.compileExpr(compat, ctx);
				}
				else {
					WasmReadLineCompiler.compile(cons, ctx);
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			case LispNames.READ_LINE_PAIR_INTERNAL ->
				compileExpansion(WasmReadLineCompiler.pairExpansion(cons), ctx, tail);
			case WasmReadLineCompiler.LINE_END_FLAG -> WasmReadLineCompiler.compileLineEndFlag(ctx);
			case LispNames.READ_CHAR -> {
				LispVal typed = LispMacroExpander.expandReadEofSignal(cons, true,
						ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR));
				if (typed != null) {
					WasmExprCompiler.compileExpr(typed, ctx);
				}
				else {
					WasmReadCharCompiler.compile(cons, ctx);
				}
			}
			case LispNames.PEEK_CHAR -> compileExpansion(LispMacroExpander.expandPeekChar(cons), ctx, tail);
			case LispNames.READ_CHAR_NO_HANG ->
				compileExpansion(LispMacroExpander.expandReadCharNoHang(cons), ctx, tail);
			case LispNames.UNREAD_CHAR -> compileExpansion(LispMacroExpander.expandUnreadChar(cons), ctx, tail);
			case LispNames.PEEK_CHAR_INTERNAL -> {
				LispVal typed = LispMacroExpander.expandReadEofSignal(cons, true,
						ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR));
				if (typed != null) {
					WasmExprCompiler.compileExpr(typed, ctx);
				}
				else {
					WasmPeekCharCompiler.compile(cons, ctx);
				}
			}
			case LispNames.MAKE_SYNONYM_STREAM ->
				compileExpansion(LispMacroExpander.expandMakeSynonymStream(cons), ctx, tail);
			case LispNames.OPEN -> {
				// A failure signals a file-error (expandOpenFileErrorSignal), which
				// unwraps a pathname designator itself. A computed option -- or an
				// :if-exists / :if-does-not-exist the mode cannot express -- lowers
				// onto literal open LEAVES first, and each leaf comes back through
				// this case, so that shape is already a stream value and must NOT be
				// wrapped again (the JVM twin says the same).
				LispVal recording = recordsStreamPaths(ctx)
						? LispMacroExpander.recordingStreamPath(cons, ctx.openAdmission) : null;
				if (recording != null) {
					// The namestring on the stream value (the JVM twin's rule).
					WasmExprCompiler.compileExpr(recording, ctx);
					break;
				}
				LispVal lowered = OpenModes.lowerRuntimeOptions(cons, ctx.openAdmission);
				if (lowered != null) {
					WasmExprCompiler.compileExpr(lowered, ctx);
					break;
				}
				LispVal checked = LispMacroExpander.expandOpenFileErrorSignal(cons, ctx.instanceTypeIndex >= 0);
				LispVal registered = registeredOpenLeaf(cons, checked, ctx);
				if (registered != null) {
					// Already the stream VALUE (%file-stream-register answers it).
					WasmExprCompiler.compileExpr(registered, ctx);
					break;
				}
				if (checked != null && ctx.usesStreamValues) {
					// The stream VALUE, with what this open can do.
					WasmExprCompiler.compileExpr(LispMacroExpander.fileStreamValue(checked,
							OpenModes.abilities(OpenModes.normalizeKeywordForm(cons).toList())), ctx);
					break;
				}
				if (checked != null) {
					WasmExprCompiler.compileExpr(checked, ctx);
				}
				else {
					WasmOpenCompiler.compile(coercePathArgWhenGated(cons, 0, ctx), ctx);
				}
				wrapStreamValue(ctx, am.ik.rontolisp.LispLayout.Kinds.FILE);
			}
			case LispNames.OPEN_OR_NIL_INTERNAL -> WasmOpenCompiler.compile(cons, ctx);
			case LispNames.ABILITIES_HOLD_INTERNAL -> WasmInstanceCompiler.compileAbilitiesHold(cons, ctx);
			case LispNames.CLOSED_STREAM_ERROR_INTERNAL -> compileExpansion(
					LispMacroExpander.lowerClosedStreamError(cons, ctx.hasLandingPad && ctx.instanceTypeIndex >= 0),
					ctx, tail);
			case LispNames.FILE_ERROR_INTERNAL -> compileExpansion(LispMacroExpander.lowerFileError(cons,
					ctx.closRegistry, ctx.hasLandingPad && ctx.instanceTypeIndex >= 0), ctx, tail);
			case LispNames.PACKAGE_ERROR_INTERNAL -> compileExpansion(LispMacroExpander.lowerPackageError(cons,
					ctx.closRegistry, ctx.hasLandingPad && ctx.instanceTypeIndex >= 0), ctx, tail);
			case LispNames.CLOSE -> compileClose(cons, ctx);
			case LispNames.CLOSE_INTERNAL -> WasmCloseCompiler.compile(cons, ctx);
			case LispNames.PROBE_FILE_INTERNAL -> WasmProbeFileCompiler.compile(cons, ctx);
			// The host environment read behind uiop:getenv (the public name is Lisp
			// over it -- uiop-os.lisp -- consulting the override map a
			// (setf (uiop:getenv ...)) wrote first). Under --component it is the
			// spliced environment.lisp defun over wit-imported wasi:cli/environment
			// (eval/EnvironmentLibrary), so the call falls through to the ordinary
			// call path: there is no preview1 host to fill the environ buffer
			// _getenv scans. Reaching here with no such defun means the pipeline
			// skipped the splice, which the ordinary path would otherwise turn into
			// a runtime "undefined function".
			case LispNames.HOST_GETENV -> {
				if (!ctx.component) {
					WasmGetenvCompiler.compile(cons, ctx);
				}
				else if (!ctx.functions.containsKey(LispNames.HOST_GETENV)) {
					throw new UnsupportedOperationException(LispNames.HOST_GETENV
							+ " under --component is the spliced environment.lisp binding, but the program was compiled without it (eval/EnvironmentLibrary.process must run on the compile path)");
				}
				else {
					// The ordinary call path resolves the spliced defun.
					WasmFunctionCallCompiler.compileDefault(sym.name(), cons, ctx);
				}
				// The host's answer is a fresh string on every path here, so it
				// carries the same writable identity the other producers do; a
				// missing variable answers nil and passes the wrap through.
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			// The whole host environment behind Scheme's get-environment-variables, as
			// "NAME=value" strings. Preview 1 calls _getenv with no name; --component
			// takes the spliced environment.lisp defun over get-environment, and so
			// falls through to the ordinary call path like %host-getenv does.
			case LispNames.HOST_ENVIRON -> {
				if (!ctx.component) {
					WasmEnvironCompiler.compile(cons, ctx);
				}
				else if (!ctx.functions.containsKey(LispNames.HOST_ENVIRON)) {
					throw new UnsupportedOperationException(LispNames.HOST_ENVIRON
							+ " under --component is the spliced environment.lisp binding, but the program was compiled without it (eval/EnvironmentLibrary.process must run on the compile path)");
				}
				else {
					WasmFunctionCallCompiler.compileDefault(sym.name(), cons, ctx);
				}
			}
			// The host command line behind the uiop/image family (the public five
			// are Lisp over it -- uiop-image.lisp). Preview 1 scans the buffer its
			// two appended WASI imports fill (_argv); --component takes the spliced
			// environment.lisp defun over wit-imported wasi:cli/environment's
			// get-arguments, the sibling of the get-environment binding, and so
			// falls through to the ordinary call path like %host-getenv does. A
			// --no-wasi reactor answers nil: it owns no WASI world and is entered
			// through exported functions, so there is no command line of its own to
			// read -- the same value-not-a-code-path rule %host-getcwd follows.
			case LispNames.HOST_ARGV -> {
				if (ctx.noWasi) {
					WasmExprCompiler.compileExpr(LispNil.INSTANCE, ctx);
				}
				else if (!ctx.component) {
					WasmArgvCompiler.compile(cons, ctx);
				}
				else if (!ctx.functions.containsKey(LispNames.HOST_ARGV)) {
					throw new UnsupportedOperationException(LispNames.HOST_ARGV
							+ " under --component is the spliced environment.lisp binding, but the program was compiled without it (eval/EnvironmentLibrary.process must run on the compile path)");
				}
				else {
					WasmFunctionCallCompiler.compileDefault(sym.name(), cons, ctx);
				}
			}
			default -> {
				return false;
			}
		}
		return true;
	}

	/**
	 * One slice of the operator dispatch of {@link #compileConsLocated} (see there).
	 * @param sym the operator
	 * @param cons the whole form
	 * @param ctx the compilation context
	 * @param tail whether the form is in tail position
	 * @return whether {@code sym} names an operator of this slice (the form is then
	 * compiled)
	 */
	private static boolean compileOperator2(LispSymbol sym, LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		switch (sym.name()) {
			// %sleep-ms: Preview 1's wait, _sleep_ms over the injected poll_oneoff,
			// which this site asks for. Only sleep's expansion reaches it, and only off
			// --component (wait.lisp's defun) and --no-wasi (a refusal).
			case LispNames.SLEEP_MS -> {
				if (cons.toList().size() != 2) {
					throw new UnsupportedOperationException(
							LispNames.SLEEP_MS + " expects 1 argument, got " + (cons.toList().size() - 1));
				}
				if (ctx.component || ctx.noWasi) {
					throw new UnsupportedOperationException(
							LispNames.SLEEP_MS + " is Preview 1's wait; --component and --no-wasi have none");
				}
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_SLEEP_MS);
				ctx.sleepCompiled[0] = true;
			}
			// %terminal-p: _terminal_p over the injected fd_fdstat_get, a nil stub on a
			// --no-wasi module.
			case LispNames.TERMINAL_P_INTERNAL -> {
				if (cons.toList().size() != 2) {
					throw new UnsupportedOperationException(
							LispNames.TERMINAL_P_INTERNAL + " expects 1 argument, got " + (cons.toList().size() - 1));
				}
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_TERMINAL_P);
			}
			// %host-getcwd: _host_getcwd, fd 3's preopen name when the host spells it
			// absolute (the --native runner stub names it after the current
			// directory), nil otherwise. A WASI program has preopened directories and
			// no CURRENT one; fd 3 is what every relative path resolves against, so an
			// absolute name for it is the one working directory the module can know.
			// Where it is nil, uiop:getcwd's one shared Lisp definition turns it into
			// its not-implemented-error, so the divergence is a value rather than a
			// second code path.
			case LispNames.HOST_GETCWD -> {
				if (cons.toList().size() != 1) {
					throw new UnsupportedOperationException(
							LispNames.HOST_GETCWD + " expects no arguments, got " + (cons.toList().size() - 1));
				}
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_HOST_GETCWD);
			}
			// %target-machine-type: the ABI this artifact targets, the one thing the
			// environment-enquiry family (machine-type, a prelude defun over it)
			// answers differently per backend. Both WASM backends emit wasm32
			// modules, so the module -- not the host processor, which no wasm
			// program can see -- is the answer, matching uiop:architecture.
			case LispNames.TARGET_MACHINE_TYPE -> compileExpansion(new LispString("WASM32"), ctx, tail);
			case LispNames.LIST_DIRECTORY -> WasmListDirectoryCompiler.compile(cons, ctx);
			case LispNames.WRITE_LINE -> {
				LispVal bounded = LispMacroExpander.lowerWriteLineBounds(cons);
				if (bounded != null) {
					WasmExprCompiler.compileExpr(bounded, ctx);
				}
				else {
					WasmWriteLineCompiler.compile(cons, ctx);
				}
			}
			case LispNames.WRITE_STRING -> {
				LispVal bounded = LispMacroExpander.lowerWriteStringBounds(cons);
				if (bounded != null) {
					WasmExprCompiler.compileExpr(bounded, ctx);
				}
				else {
					WasmWriteStringCompiler.compileWriteString(cons, ctx);
				}
			}
			case LispNames.WRITE_TO_STRING -> {
				// A keyword tail binds the printer variables around the one-argument
				// primitive (LispMacroExpander.expandWriteToStringKeywords).
				LispVal conversion = cons.isProperList()
						? LispMacroExpander.expandWriteToStringConversion(cons, ctx.specialVars) : null;
				if (cons.isProperList() && cons.toList().size() > 2) {
					compileExpr(LispMacroExpander.expandWriteToStringKeywords(cons), ctx);
				}
				else if (conversion != null) {
					compileExpr(conversion, ctx);
				}
				else {
					compilePrintOperator(cons, ctx, WasmPrin1ToStringCompiler::compile);
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			case LispNames.MAKE_STRING_OUTPUT_STREAM_INTERNAL -> {
				WasmWriteStringCompiler.compileMakeOutputStream(cons, ctx);
				wrapStreamValue(ctx, am.ik.rontolisp.LispLayout.Kinds.STRING_OUTPUT);
			}
			case LispNames.MAKE_STRING_OUTPUT_STREAM ->
				compileExpansion(LispMacroExpander.expandMakeStringOutputStream(cons), ctx, tail);
			case LispNames.GET_OUTPUT_STREAM_STRING ->
				compileExpansion(LispMacroExpander.expandGetOutputStreamString(cons), ctx, tail);
			case LispNames.MAKE_STRING_INPUT_STREAM_INTERNAL -> {
				WasmWriteStringCompiler.compileMakeInputStream(cons, ctx);
				wrapStreamValue(ctx, am.ik.rontolisp.LispLayout.Kinds.STRING_INPUT);
			}
			case LispNames.MAKE_STRING_INPUT_STREAM ->
				compileExpansion(LispMacroExpander.expandMakeStringInputStream(cons), ctx, tail);
			case LispNames.STRING_STREAM_CONTENTS_INTERNAL -> {
				// The with-output-to-string / get-output-stream-string capture.
				WasmWriteStringCompiler.compileContents(cons, ctx);
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			// unwindProtect = ctx.ehMode: a literal with-* flips the
			// module into EH mode via the gate, so these expansions ride
			// unwind-protect like the interpreter/JVM (close on EVERY exit); the flag
			// is only false for internally-generated occurrences (a :report lambda's
			// with-output-to-string) inside a non-EH module, which keep the
			// close-after-body shape so they still compile without the tag section.
			case LispNames.WITH_OUTPUT_TO_STRING -> compileExpansion(
					LispMacroExpander.expandWithOutputToString(cons, ctx.ehMode, ctx.usesStreamValues), ctx, tail);
			case LispNames.PPRINT_LOGICAL_BLOCK ->
				compileExpansion(LispMacroExpander.expandPprintLogicalBlock(cons), ctx, tail);
			case LispNames.WITH_INPUT_FROM_STRING ->
				compileExpansion(LispMacroExpander.expandWithInputFromString(cons, ctx.ehMode), ctx, tail);
			case LispNames.PUSHNEW ->
				compileExpansion(LispMacroExpander.expandPushnew(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.DEFTYPE -> compileExpansion(LispMacroExpander.expandDeftype(cons), ctx, tail);
			case LispNames.DEFINE_CONDITION ->
				// Like defclass: top-level define-conditions are spliced into their
				// generated defuns before Pass 1; one reaching this compiler is
				// nested.
				throw new UnsupportedOperationException(
						LispNames.DEFINE_CONDITION + " is only supported as a top-level form");
			case LispNames.DEFINE_SETF_EXPANDER ->
				compileExpansion(LispMacroExpander.expandDefineSetfExpander(cons), ctx, tail);
			case LispNames.DEFINE_COMPILER_MACRO ->
				compileExpansion(LispMacroExpander.expandDefineCompilerMacro(cons), ctx, tail);
			case LispNames.RESTART_CASE -> compileExpansion(LispMacroExpander.expandRestartCase(cons,
					ctx.closRegistry.associatesRestarts(), ctx.closRegistry.restartRecord()), ctx, tail);
			case LispNames.WITH_CONDITION_RESTARTS ->
				compileExpansion(LispMacroExpander.expandWithConditionRestarts(cons), ctx, tail);
			case LispNames.RESTART_BIND -> compileExpansion(
					LispMacroExpander.expandRestartBind(cons, ctx.closRegistry.restartRecord()), ctx, tail);
			case LispNames.WITH_SIMPLE_RESTART ->
				compileExpansion(LispMacroExpander.expandWithSimpleRestart(cons), ctx, tail);
			case LispNames.MAKE_CONDITION ->
				compileExpansion(LispMacroExpander.expandMakeCondition(cons, ctx.closRegistry), ctx, tail);
			case LispNames.DOCUMENTATION -> compileExpansion(LispMacroExpander.expandDocumentation(cons), ctx, tail);
			case LispNames.WITH_OPEN_STREAM ->
				compileExpansion(LispMacroExpander.expandWithOpenStream(cons, ctx.ehMode), ctx, tail);
			case LispNames.WITH_OPEN_FILE ->
				compileExpansion(LispMacroExpander.expandWithOpenFile(cons, ctx.ehMode), ctx, tail);
			case LispNames.READ_BYTE -> {
				LispVal wide = ctx.functions.containsKey(LispNames.WIDE_READ_BYTE_INTERNAL)
						? LispMacroExpander.expandWideReadByte(cons) : null;
				LispVal typed = wide != null ? wide : LispMacroExpander.expandReadEofSignal(cons, true,
						ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR));
				if (typed != null) {
					WasmExprCompiler.compileExpr(typed, ctx);
				}
				else {
					WasmReadByteCompiler.compile(cons, ctx);
				}
			}
			// The one-octet primitives the wide-element helpers compose from: the
			// unlowered read-byte / write-byte (.kb/read-load-streams.md, "Element
			// types wider and narrower than one octet").
			case LispNames.READ_OCTET_INTERNAL -> WasmReadByteCompiler.compile(cons, ctx);
			case LispNames.WRITE_BYTE -> {
				LispVal wide = ctx.functions.containsKey(LispNames.WIDE_WRITE_BYTE_INTERNAL)
						? LispMacroExpander.expandWideWriteByte(cons) : null;
				if (wide != null) {
					WasmExprCompiler.compileExpr(wide, ctx);
				}
				else {
					WasmWriteByteCompiler.compile(cons, ctx);
				}
			}
			case LispNames.WRITE_OCTET_INTERNAL -> WasmWriteByteCompiler.compile(cons, ctx);
			case LispNames.CLEAR_OUTPUT -> compileExpansion(LispMacroExpander.expandClearOutput(cons), ctx, tail);
			case LispNames.FORCE_OUTPUT, LispNames.FINISH_OUTPUT -> compileForceOutput(cons, ctx);
			case LispNames.OPEN_STREAM_P -> compileOpenStreamP(cons, ctx);
			case LispNames.LISTEN -> WasmListenCompiler.compile(cons, ctx);
			case LispNames.READ_SEQUENCE -> compileExpansion(guardPackedForWideStreams(
					LispMacroExpander.expandReadSequence(cons, false, characterStreams(ctx), boundsCheck(ctx)), ctx),
					ctx, tail);
			case LispNames.WRITE_SEQUENCE -> compileExpansion(guardPackedForWideStreams(
					LispMacroExpander.expandWriteSequence(cons, false, characterStreams(ctx), boundsCheck(ctx)), ctx),
					ctx, tail);
			case LispNames.READ_SEQUENCE_PACKED, LispNames.WRITE_SEQUENCE_PACKED ->
				WasmSequencePackedCompiler.compile(cons, ctx);
			case LispNames.READ_SEQUENCE_CHARS -> WasmSequenceCharsCompiler.compile(cons, ctx);
			case LispNames.MAKE_STRING -> compileExpansion(LispMacroExpander.expandMakeString(cons), ctx, tail);
			// A site whose DESTINATION is provably an array calls the shared
			// runtime's array arm directly, skipping the %arrayp dispatch. A program
			// with no unproven site then leaves the wide one -- the list rewrite and
			// the string rebuild -- without a caller (.kb/sequence-op-runtimes.md).
			case LispNames.REPLACE -> {
				boolean arrayArm = routesToArrayArm(cons, LispNames.REPLACE_ARRAY_RUNTIME, ctx);
				if (!WasmArrayCompiler.tryCompilePackedReplace(cons, ctx,
						site -> compileReplaceSite(site, ctx, false, arrayArm))) {
					compileReplaceSite(cons, ctx, tail, arrayArm);
				}
			}
			case LispNames.FILL ->
				compileExpansion(LispMacroExpander.expandFill(cons, ctx.functions.containsKey(LispNames.FILL_RUNTIME),
						routesToArrayArm(cons, LispNames.FILL_ARRAY_RUNTIME, ctx)), ctx, tail);
			case LispNames.SCHAR_SET ->
				compileExpansion(LispMacroExpander.expandScharSetFunctional(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.SCHAR_SET_RUNTIME -> {
				LispCons rewritten = WasmCharCompiler.scharSetRuntimeCall(cons, ctx);
				if (rewritten == null) {
					return false;
				}
				compileDispatched(rewritten, ctx, tail);
			}
			case LispNames.LOWER_CASE_P -> WasmCharCompiler.compileLowerCaseP(cons, ctx);
			case LispNames.UPPER_CASE_P -> WasmCharCompiler.compileUpperCaseP(cons, ctx);
			case LispNames.CONSTANTP ->
				compileExpansion(LispMacroExpander.expandConstantp(cons, ctx.closRegistry.constantNames()), ctx, tail);
			case LispNames.STREAMP -> compileExpansion(LispMacroExpander.expandStreamp(cons, ctx.usesSynonymStreams,
					ctx.usesStreamValues, ctx.closRegistry), ctx, tail);
			case LispNames.SIMPLE_STRING_P -> compileExpansion(LispMacroExpander.expandSimpleStringP(cons), ctx, tail);
			case LispNames.INPUT_STREAM_P, LispNames.OUTPUT_STREAM_P ->
				compileExpansion(LispMacroExpander.expandStreamDirectionP(cons, ctx.usesSynonymStreams,
						ctx.usesStreamValues, ctx.asksStreamDirection), ctx, tail);
			// file-length is REAL here: it stats the stream's descriptor through the
			// fd_filestat_get import and answers nil only for what genuinely has no
			// length (a string stream, a standard stream, a socket, a closed or
			// non-handle designator) -- the same set the interpreter and the JVM
			// answer nil for.
			case LispNames.FILE_LENGTH -> {
				LispVal wide = ctx.functions.containsKey(LispNames.WIDE_ELEMENTS_INTERNAL)
						? LispMacroExpander.expandWideFileLength(cons) : null;
				if (wide != null) {
					WasmExprCompiler.compileExpr(wide, ctx);
				}
				else {
					WasmFileLengthCompiler.compile(cons, ctx);
				}
			}
			case LispNames.FILE_OCTET_LENGTH_INTERNAL -> WasmFileLengthCompiler.compile(cons, ctx);
			// file-position is REAL on both WASI backends: the query and the set talk
			// to preview1's fd_seek, or to the adapter's tracked per-fd byte offset
			// through the injected file_position_get / file_position_set imports
			// (WasmFilePositionCompiler), so a binary file stream's position
			// round-trips. A --no-wasi module has no filesystem, so there only a
			// string stream answers, and file-write-date answers nil -- "cannot be
			// determined" being what Common Lisp prescribes for exactly that. The
			// three write-side operators are REAL here -- %make-directories creates
			// every missing level through path_create_directory (signalling on
			// failure, since its contract has no "cannot be determined" answer),
			// %delete-file unlinks through path_unlink_file (an empty directory
			// through the injected path_remove_directory) and %rename-file moves
			// through path_rename (both answering nil when there is nothing to do,
			// with the file-error raised once in the Lisp above them).
			case LispNames.FILE_POSITION -> {
				// CL's two position DESIGNATORS are a call-site rewrite shared with
				// the JVM backend, so no primitive learns a keyword.
				LispVal positioned = LispMacroExpander.rewriteFilePositionArg(cons);
				LispVal wide = positioned == cons && ctx.functions.containsKey(LispNames.WIDE_ELEMENTS_INTERNAL)
						? LispMacroExpander.expandWideFilePosition(cons) : null;
				if (positioned != cons) {
					WasmExprCompiler.compileExpr(positioned, ctx);
				}
				else if (wide != null) {
					WasmExprCompiler.compileExpr(wide, ctx);
				}
				else if (ctx.filePosition) {
					WasmFilePositionCompiler.compile(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandConstantResult(cons, LispNil.INSTANCE), ctx);
				}
			}
			case LispNames.FILE_OCTET_POSITION_INTERNAL -> {
				if (ctx.filePosition) {
					WasmFilePositionCompiler.compile(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandConstantResult(cons, LispNil.INSTANCE), ctx);
				}
			}
			case LispNames.FILE_WRITE_DATE -> {
				// The path stat: _file_write_date over the injected path_filestat_get,
				// a nil stub on a --no-wasi module (no files, so the date "cannot be
				// determined").
				LispCons coerced = coercePathArgWhenGated(cons, 0, ctx);
				if (coerced.toList().size() != 2) {
					throw new UnsupportedOperationException(
							LispNames.FILE_WRITE_DATE + " expects 1 argument, got " + (coerced.toList().size() - 1));
				}
				WasmExprCompiler.compileExpr(coerced.toList().get(1), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_FILE_WRITE_DATE);
			}
			case LispNames.PATHNAMEP -> compileExpansion(LispMacroExpander.expandPathnamep(cons), ctx, tail);
			case LispNames.MAKE_DIRECTORIES -> WasmMakeDirectoriesCompiler.compile(cons, ctx);
			case LispNames.DELETE_FILE_INTERNAL -> WasmDeleteFileCompiler.compile(cons, ctx);
			case LispNames.RENAME_FILE_INTERNAL -> WasmRenameFileCompiler.compile(cons, ctx);
			case LispNames.READ_LINK_INTERNAL -> {
				// _read_link over the injected path_readlink, a nil stub on a --no-wasi
				// module (no files, so no links).
				if (cons.toList().size() != 2) {
					throw new UnsupportedOperationException(
							LispNames.READ_LINK_INTERNAL + " expects 1 argument, got " + (cons.toList().size() - 1));
				}
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_LINK);
			}
			case LispNames.MAKE_LINK_INTERNAL -> {
				// _make_link over the injected path_symlink, a nil stub on a --no-wasi
				// module, which has no files.
				java.util.List<LispVal> parts = cons.toList();
				if (parts.size() != 3) {
					throw new UnsupportedOperationException(
							LispNames.MAKE_LINK_INTERNAL + " expects 2 arguments, got " + (parts.size() - 1));
				}
				WasmExprCompiler.compileExpr(parts.get(1), ctx);
				WasmExprCompiler.compileExpr(parts.get(2), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_MAKE_LINK);
			}
			case LispNames.MAKE_HARD_LINK_INTERNAL -> {
				// _make_hard_link over the injected path_link, the fixnum 44 on a
				// --no-wasi module, which has no files.
				java.util.List<LispVal> parts = cons.toList();
				if (parts.size() != 3) {
					throw new UnsupportedOperationException(
							LispNames.MAKE_HARD_LINK_INTERNAL + " expects 2 arguments, got " + (parts.size() - 1));
				}
				WasmExprCompiler.compileExpr(parts.get(1), ctx);
				WasmExprCompiler.compileExpr(parts.get(2), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_MAKE_HARD_LINK);
			}
			case LispNames.FILE_STAT_INTERNAL, LispNames.FILE_SET_TIMES_INTERNAL -> {
				// _file_stat over the injected path_filestat_get, _file_set_times over
				// path_filestat_set_times; the fixnum 1 (nothing there) on a --no-wasi
				// module, which has no files.
				boolean stat = LispNames.FILE_STAT_INTERNAL.equals(sym.name());
				java.util.List<LispVal> parts = cons.toList();
				if (parts.size() != (stat ? 3 : 5)) {
					throw new UnsupportedOperationException(
							sym.name() + " expects " + (stat ? 2 : 4) + " arguments, got " + (parts.size() - 1));
				}
				for (int i = 1; i < parts.size(); i++) {
					WasmExprCompiler.compileExpr(parts.get(i), ctx);
				}
				ctx.writer.write(Instruction.CALL);
				ctx.writer
					.writeUnsignedLeb128(stat ? WasmLispCompiler.FUNC_FILE_STAT : WasmLispCompiler.FUNC_FILE_SET_TIMES);
			}
			case LispNames.STREAM_ELEMENT_TYPE -> compileExpansion(LispMacroExpander.expandStreamElementType(cons,
					ctx.functions.containsKey(LispNames.FILE_STREAM_ELEMENT_TYPE_INTERNAL)), ctx, tail);
			case LispNames.MAKE_BROADCAST_STREAM ->
				compileExpansion(LispMacroExpander.expandMakeBroadcastStream(cons), ctx, tail);
			case LispNames.FDEFINITION -> {
				// A name built at run time may be a (setf place) list.
				LispCons computed = RuntimeFunctionNames.fdefinitionCall(cons,
						ctx.functions.containsKey(LispNames.FDEFINITION_INTERNAL));
				compileExpansion(computed != null ? computed : LispMacroExpander.expandFdefinition(cons), ctx, tail);
			}
			case LispNames.MASK_FIELD -> compileExpansion(LispMacroExpander.expandMaskField(cons), ctx, tail);
			case LispNames.SCALE_FLOAT -> compileExpansion(LispMacroExpander.expandScaleFloat(cons), ctx, tail);
			case LispNames.CLASS_OF -> compileClassSite(cons, LispNames.CLASS_OF_RUNTIME, ctx, tail);
			case LispNames.CLASS_DESIGNATOR_INTERNAL ->
				compileClassSite(cons, LispNames.CLASS_DESIGNATOR_RUNTIME, ctx, tail);
			case LispNames.SLOT_VALUES_INTERNAL ->
				compileExpansion(LispMacroExpander.expandSlotValues(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SLOT_BOUNDP, LispNames.SLOT_HELD_P_INTERNAL ->
				compileExpansion(LispMacroExpander.expandSlotBoundp(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SLOT_EXISTS_P ->
				compileExpansion(LispMacroExpander.expandSlotExistsP(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SLOT_MAKUNBOUND ->
				compileExpansion(LispMacroExpander.expandSlotMakunbound(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SIMPLE_CONDITION_FORMAT_CONTROL -> compileExpansion(
					LispMacroExpander.expandSimpleConditionFormatControl(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SIMPLE_CONDITION_FORMAT_ARGUMENTS -> compileExpansion(
					LispMacroExpander.expandSimpleConditionFormatArguments(cons, ctx.closRegistry), ctx, tail);
			// The IEEE 754 bit primitives. A single's bits fit the exact integer as they
			// are; a double's are an i64 reinterpretation lifted into the UNSIGNED range
			// the interpreter answers (a negative double's bits are a bignum), and the
			// way back lowers that range onto the signed i64 first.
			case LispNames.IEEE754_SINGLE_BITS -> {
				WasmDeclaredDoubles.pushArgument(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.F32_DEMOTE_F64);
				ctx.writer.write(Instruction.I32_REINTERPRET_F32);
				ctx.writer.write(Instruction.I64_EXTEND_U_I32);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_INT_NEW);
			}
			case LispNames.IEEE754_SINGLE_FROM_BITS -> {
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				WasmExportCompiler.emitWideIntResult(ctx, true);
				ctx.writer.write(Instruction.I32_WRAP_I64);
				ctx.writer.write(Instruction.F32_REINTERPRET_I32);
				ctx.writer.write(Instruction.F64_PROMOTE_F32);
				WasmEmitHelper.boxF64(ctx);
			}
			case LispNames.SINGLE_FLOAT_P_INTERNAL -> WasmSingleFloatCompiler.compileSingleFloatP(cons, ctx);
			case LispNames.SINGLE_FLOAT_INTERNAL -> WasmSingleFloatCompiler.compileSingleFloat(cons, ctx);
			// The identity-hash slot an eq table places an aggregate by: a module
			// calling this carries the slot (LispMacroExpander.programHashesByIdentity),
			// as one asking for a Java object's number does (programAsksIdentitySlots).
			case LispNames.IDENTITY_HASH, LispNames.IDENTITY_SLOT -> {
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_IHASH);
				ctx.writer.write(Instruction.I64_EXTEND_S_I32);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_INT_NEW);
			}
			case LispNames.IEEE754_DOUBLE_BITS_SIGNED -> {
				WasmDeclaredDoubles.pushArgument(cons.toList().get(1), ctx);
				ctx.writer.write(Instruction.I64_REINTERPRET_F64);
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_INT_NEW);
			}
			case LispNames.IEEE754_DOUBLE_FROM_SIGNED_BITS -> {
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
				WasmExportCompiler.emitWideIntResult(ctx, true);
				ctx.writer.write(Instruction.F64_REINTERPRET_I64);
				WasmEmitHelper.boxF64(ctx);
			}
			case LispNames.IEEE754_DOUBLE_BITS -> {
				LispSymbol bits = new LispSymbol("__ieee754_bits");
				WasmExprCompiler.compileExpr(ieee754Let(bits,
						list(new LispSymbol(LispNames.IEEE754_DOUBLE_BITS_SIGNED), cons.toList().get(1)),
						list(new LispSymbol(LispNames.IF), list(new LispSymbol(LispNames.LT), bits, new LispInteger(0)),
								list(new LispSymbol(LispNames.ADD), bits, new LispBigInteger(TWO_TO_THE_64)), bits)),
						ctx);
			}
			case LispNames.IEEE754_DOUBLE_FROM_BITS -> {
				LispSymbol bits = new LispSymbol("__ieee754_bits");
				LispVal signed = list(new LispSymbol(LispNames.IF),
						list(new LispSymbol(LispNames.GT), bits, new LispInteger(Long.MAX_VALUE)),
						list(new LispSymbol(LispNames.SUB), bits, new LispBigInteger(TWO_TO_THE_64)), bits);
				WasmExprCompiler.compileExpr(ieee754Let(bits, cons.toList().get(1),
						list(new LispSymbol(LispNames.IEEE754_DOUBLE_FROM_SIGNED_BITS), signed)), ctx);
			}
			case LispNames.STRICT_MATH_INTERNAL -> WasmStrictMathCompiler.compile(cons, ctx);
			case LispNames.READ_EVAL, LispNames.READ_EVAL_TEMPLATE ->
				// Identity: a #. marker split into code position by a backquote
				// template
				// arrives here with its (already evaluated) argument.
				WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
			case LispNames.STRING_UPCASE -> {
				LispVal bounded = LispMacroExpander.expandBoundedCaseConversion(cons);
				if (bounded != null) {
					WasmExprCompiler.compileExpr(bounded, ctx);
				}
				else {
					WasmStringUpcaseCompiler.compileUpcase(LispMacroExpander.normalizeStringDesignatorArg(cons, 1),
							ctx);
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			default -> {
				return false;
			}
		}
		return true;
	}

	/**
	 * One slice of the operator dispatch of {@link #compileConsLocated} (see there).
	 * @param sym the operator
	 * @param cons the whole form
	 * @param ctx the compilation context
	 * @param tail whether the form is in tail position
	 * @return whether {@code sym} names an operator of this slice (the form is then
	 * compiled)
	 */
	private static boolean compileOperator3(LispSymbol sym, LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		switch (sym.name()) {
			case LispNames.STRING_DOWNCASE -> {
				LispVal bounded = LispMacroExpander.expandBoundedCaseConversion(cons);
				if (bounded != null) {
					WasmExprCompiler.compileExpr(bounded, ctx);
				}
				else {
					WasmStringUpcaseCompiler.compileDowncase(LispMacroExpander.normalizeStringDesignatorArg(cons, 1),
							ctx);
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			case LispNames.STRING_CAPITALIZE -> {
				LispVal bounded = LispMacroExpander.expandBoundedCaseConversion(cons);
				if (bounded != null) {
					WasmExprCompiler.compileExpr(bounded, ctx);
				}
				else {
					WasmStringCapitalizeCompiler.compile(LispMacroExpander.normalizeStringDesignatorArg(cons, 1), ctx);
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			case LispNames.SUBSEQ, LispNames.SUBSEQ_CORE -> WasmSubseqCompiler.compile(cons, ctx);
			case LispNames.SUBSEQ_END -> WasmSubseqCompiler.compileEnd(cons, ctx);
			case LispNames.CHAR, LispNames.SCHAR -> WasmCharCompiler.compileChar(cons, ctx);
			case LispNames.CHAR_CODE -> WasmCharCompiler.compileCharCode(cons, ctx);
			case LispNames.CHAR_INT -> WasmCharCompiler.compileCharInt(cons, ctx);
			case LispNames.CODE_CHAR -> WasmCharCompiler.compileCodeChar(cons, ctx);
			case LispNames.CHARACTERP -> WasmCharCompiler.compileCharacterp(cons, ctx);
			case LispNames.CHAR_UPCASE -> WasmCharCompiler.compileUpcase(cons, ctx);
			case LispNames.CHAR_DOWNCASE -> WasmCharCompiler.compileDowncase(cons, ctx);
			case LispNames.ALPHA_CHAR_P -> WasmCharCompiler.compileAlphaCharP(cons, ctx);
			case LispNames.DIGIT_CHAR_P -> WasmCharCompiler.compileDigitCharP(cons, ctx);
			case LispNames.CHAR_EQ -> WasmCharCompiler.compileEq(cons, ctx);
			case LispNames.CHAR_LT -> WasmCharCompiler.compileLt(cons, ctx);
			case LispNames.CHAR_LE -> WasmCharCompiler.compileLe(cons, ctx);
			case LispNames.CHAR_GT -> WasmCharCompiler.compileGt(cons, ctx);
			case LispNames.CHAR_GE -> WasmCharCompiler.compileGe(cons, ctx);
			case LispNames.CHAR_NE -> WasmCharCompiler.compileNe(cons, ctx);
			case LispNames.CHAR_EQUAL -> WasmCharCompiler.compileEqual(cons, ctx);
			case LispNames.PARSE_INTEGER -> compileExpansion(LispMacroExpander.expandParseInteger(cons,
					ctx.functions.containsKey(LispNames.PARSE_INTEGER_RUNTIME)), ctx, tail);
			case LispNames.VALUES_LIST -> compileExpansion(LispMacroExpander.expandValuesList(cons), ctx, tail);
			case LispNames.COMPLEX -> WasmComplexCompiler.compileComplex(cons, ctx);
			case LispNames.NE -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileNotEqual(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandNumericNotEqual(cons), ctx);
				}
			}
			case LispNames.READ_FROM_STRING -> {
				// More than the string: the prelude defun's whole lambda list.
				LispVal full = LispMacroExpander.expandReadFromString(cons);
				if (full != cons) {
					compileExpansion(full, ctx, tail);
				}
				else {
					// Malformed text signals (expandReadFromStringFailure).
					compileExpansion(
							LispMacroExpander.expandReadFromStringFailure(cons,
									ctx.hasLandingPad && ctx.instanceTypeIndex >= 0, ctx.functions::containsKey),
							ctx, tail);
				}
			}
			case LispNames.READ_FROM_STRING_RAW_INTERNAL -> WasmReadFromStringCompiler.compile(cons, ctx);
			case LispNames.READ_FAILURE_INTERNAL -> WasmReadFromStringCompiler.compileFailure(ctx);
			case LispNames.READ_FROM_STRING_END -> {
				// Behind the *read-suppress* test where the program can suppress a read,
				// and the feature-guard arm where it can hand a guard to the scanner.
				if (ctx.functions.containsKey(LispNames.READ_SUPPRESSED_INTERNAL)
						|| ctx.functions.containsKey(LispNames.READ_GUARDED_INTERNAL)
						|| ctx.functions.containsKey(LispNames.RTR_END_OF)) {
					compileExpansion(LispMacroExpander.expandReadFromStringEnd(cons, ctx.functions::containsKey), ctx,
							tail);
				}
				else {
					WasmReadFromStringCompiler.compileEnd(cons, ctx);
				}
			}
			case LispNames.READ_FROM_STRING_END_RAW_INTERNAL -> WasmReadFromStringCompiler.compileEnd(cons, ctx);
			// A string=/string-equal call with the bounding-index keywords is lowered
			// onto subseq first, so the intrinsic below always sees two strings.
			case LispNames.STRING_EQ -> {
				if (LispMacroExpander.hasStringComparisonBounds(cons)) {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandStringComparisonBounds(cons), ctx);
				}
				else {
					WasmStringEqCompiler
						.compileEq((LispCons) LispMacroExpander.normalizeStringComparisonDesignators(cons), ctx);
				}
			}
			case LispNames.STRING_EQUAL -> {
				if (LispMacroExpander.hasStringComparisonBounds(cons)) {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandStringComparisonBounds(cons), ctx);
				}
				else {
					WasmStringEqCompiler
						.compileEqual((LispCons) LispMacroExpander.normalizeStringComparisonDesignators(cons), ctx);
				}
			}
			// The trim family answers a fresh string, so its result carries the same
			// writable identity every other flipped producer's does.
			case LispNames.STRING_TRIM -> {
				WasmStringTrimCompiler.compileTrim(LispMacroExpander.normalizeStringTrimArgs(cons), ctx);
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			case LispNames.STRING_LEFT_TRIM -> {
				WasmStringTrimCompiler.compileLeft(LispMacroExpander.normalizeStringTrimArgs(cons), ctx);
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			case LispNames.STRING_RIGHT_TRIM -> {
				WasmStringTrimCompiler.compileRight(LispMacroExpander.normalizeStringTrimArgs(cons), ctx);
				WasmEmitHelper.emitToMutStrCall(ctx);
			}
			case LispNames.LOAD -> WasmLoadCompiler.compile(cons, ctx);
			// A literal top-level require/provide (and the asdf directives) was
			// consumed by the compile-time LoadInliner pass, which also lowers a
			// require written below the top level; anything left is nested or
			// non-literal (a require: one a macro expanded to), which the compiled
			// runtime reader cannot execute (unlike a runtime load).
			// Same for the dist directives: which dists ql:quickload downloads
			// from is decided while the LoadInliner splices, so a nested/computed
			// one has nothing left to configure by the time the program runs.
			// defpackage is here for a different reason: the program's resolver
			// defines a nested one when the program compiles and leaves its value
			// or a %defpackage-run in its place, so only a backend compile with no
			// resolver in front meets one.
			case LispNames.REQUIRE, LispNames.PROVIDE, LispNames.ASDF_DEFSYSTEM, LispNames.QL_DIST_INSTALL_DIST,
					LispNames.QL_UPDATE_DIST, LispNames.DEFPACKAGE ->
				throw new UnsupportedOperationException(
						sym.name() + " is only supported as a literal top-level form on the compile path");
			// A nested/computed load reached at run time: the CLI pipeline splices
			// the asdf runtime (AsdfRuntimeLibrary) whenever these names occur, so
			// the calls resolve to its defuns -- an already-spliced system is a nil
			// no-op, anything else the call-time error. The stub below serves only
			// a direct backend compile with no LoadInliner in front (a test seam).
			case LispNames.ASDF_LOAD_SYSTEM, LispNames.QL_QUICKLOAD -> {
				if (ctx.functions.containsKey(sym.name())) {
					WasmFunctionCallCompiler.compileDefault(sym.name(), cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.callTimeUnsupportedStub(
							sym.name() + " cannot load a system at run time on the compiled backends"
									+ " (systems are spliced at compile time)"),
							ctx);
				}
			}
			// asdf:find-system: a real defun whenever the asdf runtime was spliced
			// (the CLI pipeline splices it on any reference); without the splice it
			// keeps the historical nil lowering (see
			// LispMacroExpander.expandRuntimeFindSystem).
			case LispNames.ASDF_FIND_SYSTEM -> {
				if (ctx.functions.containsKey(sym.name())) {
					WasmFunctionCallCompiler.compileDefault(sym.name(), cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandRuntimeFindSystem(cons), ctx);
				}
			}
			case LispNames.EVAL -> WasmEvalCompiler.compile(cons, ctx);
			case LispNames.QUOTE -> WasmQuoteCompiler.compile(cons, ctx);
			// quote for a compiler-synthesized name: same value, but the spelling is
			// not recorded as program-spelled (see LispNames.UNSPELLED_QUOTE).
			case LispNames.UNSPELLED_QUOTE -> WasmQuoteCompiler.compileUnspelled(cons, ctx);
			case LispNames.IF -> WasmIfCompiler.compile(cons, ctx, tail);
			case LispNames.WHILE -> WasmWhileCompiler.compile(cons, ctx);
			case LispNames.LET -> WasmLetCompiler.compile(cons, ctx, false, tail);
			case LispNames.PROGV -> {
				// The symbols are runtime-computed, but the candidate SPECIALS are
				// static: lower to a loop dispatching each name over that set, with
				// an unwind-protect carrying the restores (.kb/dynamic-special-
				// variables.md). The unwind-protect is why progv forces EH mode. A
				// special this function's let binds may be bound to the UNBOUND marker
				// inside, so no read there skips its test (Ctx.boundSpecials).
				java.util.Set<String> boundSpecials = ctx.boundSpecials;
				ctx.boundSpecials = java.util.Set.of();
				try {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandProgvForCompile(cons, ctx.specialVars,
							ctx.usesEval, ctx.functions.containsKey(LispNames.PROGV_BIND_RUNTIME)
									&& ctx.functions.containsKey(LispNames.PROGV_UNBIND_RUNTIME)),
							ctx);
				}
				finally {
					ctx.boundSpecials = boundSpecials;
				}
			}
			case LispNames.PROGV_DYN_BIND -> WasmProgvCompiler.compileDynBind(cons, ctx);
			case LispNames.PROGV_DYN_UNBIND -> WasmProgvCompiler.compileDynUnbind(cons, ctx);
			case LispNames.PROGV_UNBOUND -> WasmProgvCompiler.compileUnbound(ctx);
			case LispNames.PROGV_GENV -> WasmProgvCompiler.compileGenvRead(ctx);
			case LispNames.PROGV_GENV_SET -> WasmProgvCompiler.compileGenvWrite(cons, ctx);
			case LispNames.SYMBOL_VALUE_RAW -> WasmSymbolApiCompiler.compileSymbolValueRaw(cons, ctx);
			case LispNames.BOUNDP_RAW -> WasmSymbolApiCompiler.compileBoundpRaw(cons, ctx);
			case LispNames.GLOBAL_BOUNDP -> WasmSymbolApiCompiler.compileGlobalBoundp(cons, ctx);
			case LispNames.SYMBOL_IS -> WasmSymbolApiCompiler.compileSymbolIs(cons, ctx);
			case LispNames.GLOBAL_STORE_SET -> WasmSymbolApiCompiler.compileGlobalStoreSet(cons, ctx);
			case LispNames.SET_MIRROR -> WasmSymbolApiCompiler.compileSetMirror(cons, ctx);
			case LispNames.UNWIND_PROTECT -> WasmUnwindProtectCompiler.compile(cons, ctx);
			case LispNames.HANDLER_CASE -> WasmHandlerCaseCompiler.compile(cons, ctx);
			case LispNames.HB_GUARD_INTERNAL -> WasmHandlerCaseCompiler.compileGuard(cons, ctx);
			// The entry's landing pad reads the reporter off the program
			// (WasmUncaughtReportCompiler); where it is written, the form is its body.
			case LispNames.REPORTING_UNCAUGHT_INTERNAL ->
				WasmExprCompiler.compileExpr(UncaughtReport.reportingBody(cons), ctx);
			case LispNames.PROGRAM_ERROR_INTERNAL -> {
				CompileWarnings.warnStaticProgramError(cons);
				WasmExprCompiler.compileExpr(LispMacroExpander.lowerProgramError(cons, ctx.closRegistry,
						ctx.hasLandingPad && ctx.instanceTypeIndex >= 0), ctx);
			}
			case LispNames.CONTROL_ERROR_INTERNAL -> WasmExprCompiler.compileExpr(LispMacroExpander
				.lowerControlError(cons, ctx.closRegistry, ctx.hasLandingPad && ctx.instanceTypeIndex >= 0), ctx);
			case LispNames.COMPILE_WARNING_INTERNAL ->
				WasmExprCompiler.compileExpr(CompileWarnings.warnedForm(cons), ctx);
			case LispNames.PARSE_ERROR_INTERNAL -> WasmExprCompiler.compileExpr(
					LispMacroExpander.lowerParseError(cons, ctx.hasLandingPad && ctx.instanceTypeIndex >= 0), ctx);
			// Evaluated on the way to a handler or a report, as what a signal is handed
			// is.
			case LispNames.NO_KEY_MATCHES_INTERNAL, LispNames.NO_TYPE_MATCHES_INTERNAL,
					LispNames.CHECK_TYPE_FAILED_INTERNAL, LispNames.CORRECTED_KEY_INTERNAL,
					LispNames.CORRECTED_TYPE_INTERNAL, LispNames.CORRECTED_CHECK_INTERNAL -> {
				ctx.signalling++;
				try {
					if (ctx.functions.containsKey(sym.name())) {
						WasmFunctionCallCompiler.compileDefault(sym.name(),
								LispMacroExpander.unspelledNoClauseMatches(cons), ctx, tail);
					}
					else {
						compileExpansion(LispMacroExpander.lowerNoClauseMatches(cons,
								ctx.hasLandingPad && ctx.instanceTypeIndex >= 0), ctx, tail);
					}
				}
				finally {
					ctx.signalling--;
				}
			}
			case LispNames.ARITY_SURPLUS_MESSAGE_INTERNAL ->
				compileExpansion(
						am.ik.rontolisp.LambdaLists.lowerAritySurplusMessage(cons,
								BuiltinFunctionWrappers
									.arityOperator(am.ik.rontolisp.LambdaLists.aritySurplusFunctionName(cons))),
						ctx, tail);
			case LispNames.ARITY_MISSING_MESSAGE_INTERNAL ->
				compileExpansion(am.ik.rontolisp.LambdaLists.lowerArityMissingMessage(cons), ctx, tail);
			case LispNames.SUPPLIED_P_INTERNAL -> WasmPhysicalArgs.compileSuppliedP(cons, ctx);
			case LispNames.HANDLER_BIND ->
				compileExpansion(LispMacroExpander.expandHandlerBind(cons, ctx.closRegistry), ctx, tail);
			case LispNames.IGNORE_ERRORS -> compileExpansion(LispMacroExpander.expandIgnoreErrors(cons), ctx, tail);
			case LispNames.PROGN -> WasmPrognCompiler.compile(cons, ctx, tail);
			case LispNames.TAGBODY -> WasmTagbodyCompiler.compile(cons, ctx);
			case LispNames.GO -> WasmTagbodyCompiler.compileGo(cons, ctx);
			case LispNames.PRINT_UNREADABLE_OBJECT ->
				compileExpansion(LispMacroExpander.expandPrintUnreadableObject(cons,
						ctx.functions.containsKey(LispNames.PRINT_NOT_READABLE_INTERNAL),
						ctx.closRegistry.textWriter()), ctx, tail);
			case LispNames.DO_EXTERNAL_SYMBOLS ->
				compileExpansion(LispMacroExpander.expandDoSymbols(cons, true), ctx, tail);
			case LispNames.DO_SYMBOLS -> compileExpansion(LispMacroExpander.expandDoSymbols(cons, false), ctx, tail);
			case LispNames.DO_ALL_SYMBOLS -> compileExpansion(LispMacroExpander.expandDoAllSymbols(cons), ctx, tail);
			case LispNames.WITH_PACKAGE_ITERATOR ->
				compileExpansion(LispMacroExpander.expandWithPackageIterator(cons), ctx, tail);
			case LispNames.WITH_HASH_TABLE_ITERATOR ->
				compileExpansion(LispMacroExpander.expandWithHashTableIterator(cons), ctx, tail);
			case LispNames.PROG -> compileExpansion(LispMacroExpander.expandProg(cons, false), ctx, tail);
			case LispNames.PROG_STAR -> compileExpansion(LispMacroExpander.expandProg(cons, true), ctx, tail);
			case LispNames.SETQ -> WasmSetqCompiler.compile(cons, ctx);
			case LispNames.LAMBDA -> WasmLambdaCompiler.compileValue(cons, ctx);
			case LispNames.DEFUN -> {
				LispVal lowered = LispMacroExpander.expandDefun(cons);
				WasmUncaughtLocations.nestedDefun(lowered, ctx);
				// A name the run-time function namespace holds
				// (compiler/NestedDefunNamespace) installs the lambda there.
				UncaughtReport.NestedDefun nested = UncaughtReport.nestedDefun(lowered);
				WasmExprCompiler.compileExpr(nested != null && ctx.fenvForwarders.contains(nested.name())
						? NestedDefunNamespace.install(nested, ctx.functions) : lowered, ctx);
			}
			case LispNames.DEFSTRUCT ->
				// Top-level defstructs are spliced into defuns before Pass 1; one
				// reaching this compiler is nested inside another form.
				throw new UnsupportedOperationException(LispNames.DEFSTRUCT + " is only supported as a top-level form");
			case LispNames.DEFCLASS, LispNames.DEFGENERIC, LispNames.DEFMETHOD ->
				// Like defstruct: the CLOS forms are spliced before Pass 1.
				throw new UnsupportedOperationException(sym.name() + " is only supported as a top-level form");
			case LispNames.MAKE_INSTANCE ->
				compileExpansion(LispMacroExpander.expandMakeInstance(cons, ctx.closRegistry, true), ctx, tail);
			case LispNames.SLOT_VALUE ->
				compileExpansion(LispMacroExpander.expandSlotValue(cons, ctx.closRegistry), ctx, tail);
			case LispNames.WITH_SLOTS -> compileExpansion(LispMacroExpander.expandWithSlots(cons), ctx, tail);
			case LispNames.SYMBOL_MACROLET ->
				// No user-macro hook: UserMacroExpander has already expanded every
				// user
				// macro on the compile path.
				compileExpansion(LispMacroExpander.expandSymbolMacrolet(cons), ctx, tail);
			case LispNames.WITH_ACCESSORS -> compileExpansion(LispMacroExpander.expandWithAccessors(cons), ctx, tail);
			case LispNames.CHANGE_CLASS ->
				compileExpansion(LispMacroExpander.expandChangeClass(cons, ctx.closRegistry, true), ctx, tail);
			case LispNames.DEFVAR -> WasmDefvarCompiler.compile(cons, ctx, false);
			case LispNames.DEFPARAMETER, LispNames.DEFCONSTANT -> WasmDefvarCompiler.compile(cons, ctx, true);
			case LispNames.LIST -> WasmListCompiler.compile(cons, ctx);
			case LispNames.CAR -> WasmCarCompiler.compile(cons, ctx);
			case LispNames.CDR -> WasmCdrCompiler.compile(cons, ctx);
			case LispNames.CONS -> WasmConsCompiler.compile(cons, ctx);
			case LispNames.NTHCDR -> WasmNthcdrCompiler.compile(cons, ctx);
			case LispNames.ELT_CELL -> WasmEltCellCompiler.compile(cons, ctx);
			case LispNames.ELT_INDEX -> WasmEltCellCompiler.compileIndex(cons, ctx);
			case LispNames.ELT_READ -> compileExpansion(LispMacroExpander.expandEltRead(cons, true), ctx, tail);
			case LispNames.RPLACA -> WasmRplacaCompiler.compile(cons, ctx);
			case LispNames.RPLACD -> WasmRplacdCompiler.compile(cons, ctx);
			case LispNames.SETF -> {
				LispVal pairs = LispMacroExpander.setfPairs(cons);
				LispCons knownArrayStore = pairs != null ? null : WasmArrayCompiler.nonStringArefStore(cons, ctx);
				if (pairs != null) {
					compileExpansion(pairs, ctx, tail);
				}
				else if (knownArrayStore != null) {
					// The variable place's pinned array kind makes the expansion's
					// stringp/schar-set branch dead; the %aset answers the value as
					// stored, which IS the setf value here.
					WasmArrayCompiler.compileAset(knownArrayStore, ctx, true);
				}
				else {
					compileExpansion(LispMacroExpander.expandSetf(cons, ctx.structAccessors, ctx.closRegistry,
							ctx::assignableByCall), ctx, tail);
				}
			}
			case LispNames.PUSH ->
				compileExpansion(LispMacroExpander.expandPush(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.POP -> compileExpansion(LispMacroExpander.expandPop(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.REMF ->
				compileExpansion(LispMacroExpander.expandRemf(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.LET_STAR -> compileExpansion(LispMacroExpander.expandLetStar(cons), ctx, tail);
			case LispNames.DOLIST -> compileExpansion(LispMacroExpander.expandDolist(cons), ctx, tail);
			case LispNames.DO -> compileExpansion(LispMacroExpander.expandDo(cons), ctx, tail);
			case LispNames.DO_STAR -> compileExpansion(LispMacroExpander.expandDoStar(cons), ctx, tail);
			case LispNames.LOOP -> compileExpansion(LispMacroExpander.expandLoop(cons), ctx, tail);
			case LispNames.BLOCK_INTERNAL -> WasmBlockCompiler.compile(cons, ctx, tail);
			case LispNames.BLOCK -> WasmBlockCompiler.compileNamed(cons, ctx, tail);
			case LispNames.FN_BLOCK_INTERNAL -> WasmBlockCompiler.compileFnBlock(cons, ctx, tail);
			case LispNames.NLX_TAG_INTERNAL -> WasmNlxCompiler.compileTag(ctx);
			case LispNames.NLX_CATCH_INTERNAL -> WasmNlxCompiler.compileCatch(cons, ctx);
			case LispNames.NLX_THROW_INTERNAL -> WasmNlxCompiler.compileThrow(cons, ctx);
			case LispNames.CATCH -> WasmNlxCompiler.compileTagCatch(cons, ctx);
			case LispNames.THROW -> WasmNlxCompiler.compileTagThrow(cons, ctx);
			case LispNames.RETURN_FROM -> WasmReturnFromCompiler.compile(cons, ctx);
			case LispNames.RETURN -> WasmReturnCompiler.compile(cons, ctx);
			case LispNames.INCF ->
				compileExpansion(LispMacroExpander.expandIncf(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.DECF ->
				compileExpansion(LispMacroExpander.expandDecf(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.FORMAT -> {
				WasmExprCompiler.compileExpr(LispMacroExpander.expandFormat(cons), ctx);
				// A literal-nil destination is a string PRODUCER: its capture
				// carries a writable identity (a computed destination stays
				// un-flipped, see MutableStringProducers).
				if (MutableStringProducers.isFormatToString(cons)) {
					WasmEmitHelper.emitToMutStrCall(ctx);
				}
			}
			case LispNames.LENGTH -> WasmLengthCompiler.compile(cons, ctx);
			case LispNames.REVERSE -> compileExpansion(LispMacroExpander.expandReverse(cons), ctx, tail);
			case LispNames.MEMBER -> compileExpansion(LispMacroExpander.expandMember(cons), ctx, tail);
			case LispNames.FIND -> compileExpansion(
					LispMacroExpander.expandFind(cons, true, ctx.functions.containsKey(LispNames.POSITION_RUNTIME),
							WasmIntFusionCompiler.speedTradesEnabled(ctx)),
					ctx, tail);
			case LispNames.FIND_IF -> compileExpansion(LispMacroExpander.expandFindIf(cons), ctx, tail);
			case LispNames.FIND_IF_NOT -> compileExpansion(LispMacroExpander.expandFindIfNot(cons), ctx, tail);
			case LispNames.MEMBER_IF -> compileExpansion(LispMacroExpander.expandMemberIf(cons), ctx, tail);
			case LispNames.POSITION -> compileExpansion(
					LispMacroExpander.expandPosition(cons, true, ctx.functions.containsKey(LispNames.POSITION_RUNTIME),
							WasmIntFusionCompiler.speedTradesEnabled(ctx)),
					ctx, tail);
			case LispNames.POSITION_SCAN -> compileExpansion(
					LispMacroExpander.expandPositionScan(cons, true, WasmIntFusionCompiler.speedTradesEnabled(ctx)),
					ctx, tail);
			case LispNames.POSITION_IF -> compileExpansion(LispMacroExpander.expandPositionIf(cons), ctx, tail);
			case LispNames.POSITION_IF_NOT -> compileExpansion(LispMacroExpander.expandPositionIfNot(cons), ctx, tail);
			case LispNames.COMPLEMENT -> compileExpansion(LispMacroExpander.expandComplement(cons), ctx, tail);
			case LispNames.COUNT -> compileExpansion(LispMacroExpander.expandCount(cons), ctx, tail);
			case LispNames.COUNT_IF -> compileExpansion(LispMacroExpander.expandCountIf(cons), ctx, tail);
			case LispNames.ASSOC -> compileExpansion(LispMacroExpander.expandAssoc(cons), ctx, tail);
			case LispNames.ASSOC_IF -> compileExpansion(LispMacroExpander.expandAssocIf(cons), ctx, tail);
			case LispNames.RASSOC_IF -> compileExpansion(LispMacroExpander.expandRassocIf(cons), ctx, tail);
			case LispNames.GETF -> compileExpansion(callsSharedGetf(ctx) ? LispMacroExpander.expandSharedGetf(cons)
					: LispMacroExpander.expandGetf(cons), ctx, tail);
			case LispNames.EVERY -> compileExpansion(LispMacroExpander.expandEvery(cons), ctx, tail);
			case LispNames.SOME -> compileExpansion(LispMacroExpander.expandSome(cons), ctx, tail);
			case LispNames.REMOVE -> compileExpansion(LispMacroExpander.expandRemove(cons), ctx, tail);
			case LispNames.REMOVE_IF -> compileExpansion(LispMacroExpander.expandRemoveIf(cons), ctx, tail);
			case LispNames.REMOVE_IF_NOT -> compileExpansion(LispMacroExpander.expandRemoveIfNot(cons), ctx, tail);
			case LispNames.DELETE -> compileExpansion(LispMacroExpander.expandDelete(cons), ctx, tail);
			case LispNames.DELETE_IF -> compileExpansion(LispMacroExpander.expandDeleteIf(cons), ctx, tail);
			case LispNames.DELETE_IF_NOT -> compileExpansion(LispMacroExpander.expandDeleteIfNot(cons), ctx, tail);
			case LispNames.SUBSTITUTE -> compileExpansion(LispMacroExpander.expandSubstitute(cons), ctx, tail);
			case LispNames.NSUBSTITUTE -> compileExpansion(LispMacroExpander.expandNsubstitute(cons), ctx, tail);
			default -> {
				return false;
			}
		}
		return true;
	}

	/**
	 * One slice of the operator dispatch of {@link #compileConsLocated} (see there).
	 * @param sym the operator
	 * @param cons the whole form
	 * @param ctx the compilation context
	 * @param tail whether the form is in tail position
	 * @return whether {@code sym} names an operator of this slice (the form is then
	 * compiled)
	 */
	private static boolean compileOperator4(LispSymbol sym, LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		switch (sym.name()) {
			case LispNames.SUBSTITUTE_IF -> compileExpansion(LispMacroExpander.expandSubstituteIf(cons), ctx, tail);
			case LispNames.SUBSTITUTE_IF_NOT ->
				compileExpansion(LispMacroExpander.expandSubstituteIfNot(cons), ctx, tail);
			case LispNames.NSUBSTITUTE_IF -> compileExpansion(LispMacroExpander.expandNsubstituteIf(cons), ctx, tail);
			case LispNames.NSUBSTITUTE_IF_NOT ->
				compileExpansion(LispMacroExpander.expandNsubstituteIfNot(cons), ctx, tail);
			case LispNames.REMOVE_DUPLICATES, LispNames.DELETE_DUPLICATES ->
				compileExpansion(LispMacroExpander.expandRemoveDuplicates(cons), ctx, tail);
			case LispNames.NCONC -> compileExpansion(LispMacroExpander.expandNconc(cons), ctx, tail);
			case LispNames.LAST -> compileExpansion(LispMacroExpander.expandLast(cons), ctx, tail);
			case LispNames.BUTLAST -> compileExpansion(LispMacroExpander.expandButlast(cons), ctx, tail);
			case LispNames.IDENTITY -> compileExpansion(LispMacroExpander.expandIdentity(cons), ctx, tail);
			case LispNames.COPY_LIST -> compileExpansion(
					LispMacroExpander.expandCopyList(cons, ctx.functions.containsKey(LispNames.COPY_LIST_RUNTIME)), ctx,
					tail);
			case LispNames.NREVERSE -> {
				// A string/vector sequence reverses via a coerced list and is
				// rebuilt in its own representation; null when the call is already
				// the inner list reversal (wrapSortForStringSeq precedent).
				LispVal wrappedNreverse = LispMacroExpander.wrapNreverseForStringSeq(cons, true);
				if (wrappedNreverse != null) {
					WasmExprCompiler.compileExpr(wrappedNreverse, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandNreverse(cons), ctx);
				}
			}
			case LispNames.MAKE_LIST -> compileExpansion(LispMacroExpander.expandMakeList(cons), ctx, tail);
			case LispNames.UNION -> compileExpansion(LispMacroExpander.expandUnion(cons), ctx, tail);
			case LispNames.INTERSECTION -> compileExpansion(LispMacroExpander.expandIntersection(cons), ctx, tail);
			case LispNames.SET_DIFFERENCE -> compileExpansion(LispMacroExpander.expandSetDifference(cons), ctx, tail);
			case LispNames.ADJOIN -> compileExpansion(LispMacroExpander.expandAdjoin(cons), ctx, tail);
			case LispNames.SUBSETP -> compileExpansion(LispMacroExpander.expandSubsetp(cons), ctx, tail);
			case LispNames.EQ_GENERAL, LispNames.EQL -> WasmEqGeneralCompiler.compile(cons, ctx);
			case LispNames.EQUAL -> WasmEqualCompiler.compile(cons, ctx);
			case LispNames.REMF_TAIL -> WasmRemfTailCompiler.compile(cons, ctx);
			case LispNames.MAKE_HASH_TABLE -> WasmHashTableCompiler.compileMake(cons, ctx);
			case LispNames.GETHASH -> WasmHashTableCompiler.compileGet(cons, ctx);
			case LispNames.PUTHASH -> WasmHashTableCompiler.compilePut(cons, ctx);
			case LispNames.REMHASH -> WasmHashTableCompiler.compileRem(cons, ctx);
			case LispNames.CLRHASH -> WasmHashTableCompiler.compileClr(cons, ctx);
			case LispNames.HASH_TABLE_COUNT -> WasmHashTableCompiler.compileCount(cons, ctx);
			case LispNames.HASH_TABLE_TEST -> WasmHashTableCompiler.compileTest(cons, ctx);
			case LispNames.HASH_TABLE_SIZE -> WasmHashTableCompiler.compileCount(cons, ctx);
			case LispNames.HASH_TABLE_REHASH_SIZE -> WasmHashTableCompiler
				.compileTableThenConstant(LispMacroExpander.expandHashTableGrowthConstant(cons, 1.5), ctx);
			case LispNames.HASH_TABLE_REHASH_THRESHOLD -> WasmHashTableCompiler
				.compileTableThenConstant(LispMacroExpander.expandHashTableGrowthConstant(cons, 1.0), ctx);
			case LispNames.HASH_TABLE_P -> WasmHashTableCompiler.compileP(cons, ctx);
			case LispNames.MAPHASH -> WasmHashTableCompiler.compileMaphash(cons, ctx);
			case LispNames.MAKE_ARRAY -> WasmArrayCompiler.compileMake(cons, ctx);
			case LispNames.AREF -> WasmArrayCompiler.compileAref(cons, ctx);
			case LispNames.ASET -> WasmArrayCompiler.compileAset(cons, ctx);
			case LispNames.ARRAY_DIMENSIONS -> WasmArrayCompiler.compileDims(cons, ctx);
			case LispNames.ROW_MAJOR_AREF -> WasmArrayCompiler.compileRowMajorAref(cons, ctx);
			case LispNames.ROW_MAJOR_ASET -> WasmArrayCompiler.compileRowMajorAset(cons, ctx);
			case LispNames.REPLACE_BULK -> WasmArrayCompiler.compileReplaceBulk(cons, ctx);
			case LispNames.STRING_SEARCH -> {
				for (LispVal arg : cons.toList().subList(1, 7)) {
					WasmExprCompiler.compileExpr(arg, ctx);
				}
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_SEARCH);
			}
			// The primitives that take a whole sequence at once
			// (WasmBulkRuntimeBuilder, .kb/bulk-primitives.md).
			case LispNames.STRING_SPLIT -> compileBulkCall(cons, 3, WasmBulkRuntimeBuilder.SPLIT, ctx);
			case LispNames.STRING_JOIN -> compileBulkCall(cons, 2, WasmBulkRuntimeBuilder.JOIN, ctx);
			case LispNames.STRING_COUNT -> compileBulkCall(cons, 4, WasmBulkRuntimeBuilder.COUNT, ctx);
			case LispNames.SORT_BY_KEYS -> compileBulkCall(cons, 4, WasmBulkRuntimeBuilder.SORT, ctx);
			case LispNames.SEQ_LIST_TO_VECTOR -> compileBulkCall(cons, 1, WasmBulkRuntimeBuilder.LIST_TO_VECTOR, ctx);
			case LispNames.VECTOR_TO_LIST -> compileBulkCall(cons, 1, WasmBulkRuntimeBuilder.VECTOR_TO_LIST, ctx);
			case LispNames.STRING_POSITION -> compileBulkCall(cons, 5, WasmBulkRuntimeBuilder.STRING_POSITION, ctx);
			case LispNames.REVERSED_CHARS_TO_STRING_INTERNAL -> {
				WasmEmitHelper.requireCharvecPossible(ctx, "%reversed-chars-to-string");
				compileBulkCall(cons, 1, WasmBulkRuntimeBuilder.REVERSED_CHARS_TO_STRING, ctx);
			}
			case LispNames.ARRAY_ROW_MAJOR_INDEX ->
				compileExpansion(LispMacroExpander.expandArrayRowMajorIndex(cons), ctx, tail);
			case LispNames.VECTOR -> WasmArrayCompiler.compileVector(cons, ctx);
			case LispNames.SVREF -> compileExpansion(LispMacroExpander.expandSvref(cons), ctx, tail);
			case LispNames.ARRAY_RANK -> compileExpansion(LispMacroExpander.expandArrayRank(cons), ctx, tail);
			case LispNames.ARRAY_DIMENSION -> compileExpansion(LispMacroExpander.expandArrayDimension(cons), ctx, tail);
			case LispNames.ARRAY_TOTAL_SIZE ->
				compileExpansion(LispMacroExpander.expandArrayTotalSize(cons), ctx, tail);
			case LispNames.FILL_POINTER -> WasmArrayCompiler.compileFillPointer(cons, ctx);
			case LispNames.SET_FILL_POINTER -> WasmArrayCompiler.compileSetFillPointer(cons, ctx);
			case LispNames.ARRAY_HAS_FILL_POINTER_P -> WasmArrayCompiler.compileHasFillPointer(cons, ctx);
			case LispNames.ADJUSTABLE_ARRAY_P -> WasmArrayCompiler.compileAdjustableArrayP(cons, ctx);
			case LispNames.ARRAY_ELEMENT_TYPE -> WasmArrayCompiler.compileElementType(cons, ctx);
			case LispNames.VECTOR_PUSH -> WasmArrayCompiler.compileVectorPush(cons, ctx);
			case LispNames.VECTOR_POP -> WasmArrayCompiler.compileVectorPop(cons, ctx);
			case LispNames.VECTOR_PUSH_EXTEND -> WasmArrayCompiler.compileVectorPushExtend(cons, ctx);
			case LispNames.ADJUST_ARRAY -> compileExpansion(LispMacroExpander.expandAdjustArray(cons), ctx, tail);
			case LispNames.ARRAY_BECOME -> WasmArrayCompiler.compileArrayBecome(cons, ctx);
			case LispNames.ARRAY_BECOME_DISPLACED -> WasmArrayCompiler.compileArrayBecomeDisplaced(cons, ctx);
			case LispNames.ARRAY_DEFAULT_ELEMENT -> WasmArrayCompiler.compileArrayDefaultElement(cons, ctx);
			case LispNames.ARRAY_ADOPT_ELEMENT_TYPE -> WasmArrayCompiler.compileArrayAdoptElementType(cons, ctx);
			case LispNames.ARRAY_JAVA_COMPONENT -> WasmArrayCompiler.compileArrayJavaComponent(cons, ctx);
			case LispNames.ARRAY_JAVA_CLASS -> WasmArrayCompiler.compileArrayJavaClass(cons, ctx);
			case LispNames.ARRAY_ALIKE -> WasmArrayCompiler.compileArrayAlike(cons, ctx);
			case LispNames.ARRAY_DISPLACEMENT ->
				compileExpansion(LispMacroExpander.expandArrayDisplacement(cons), ctx, tail);
			case LispNames.ARRAY_DISP_TARGET -> WasmArrayCompiler.compileDispTarget(cons, ctx);
			case LispNames.ARRAY_DISP_OFFSET -> WasmArrayCompiler.compileDispOffset(cons, ctx);
			case LispNames.ARRAY_UNDISPLACE -> WasmArrayCompiler.compileArrayUndisplace(cons, ctx);
			case LispNames.COERCE -> {
				LispVal resolved = ConcatenateForms.resolvedCoerce(cons, ctx.closRegistry);
				WasmExprCompiler
					.compileExpr(
							resolved != null ? resolved
									: LispMacroExpander.expandCoerce(cons, true,
											ctx.functions.containsKey(LispNames.SEQ_TO_LIST),
											ctx.functions::containsKey, ctx.functions.containsKey(LispNames.COMPILE)),
							ctx);
			}
			case LispNames.MAP_INTO -> compileExpansion(LispMacroExpander.expandMapInto(cons,
					ctx.functions.containsKey(LispNames.mapIntoRuntime(cons.toList().size() - 3))), ctx, tail);
			case LispNames.APPEND -> WasmAppendCompiler.compile(cons, ctx);
			case LispNames.FUNCALL -> {
				// A direct (funcall __FLETn_f ...) of a registered local function in
				// a non-fused position: substitute and fuse the body right here,
				// mirroring the inlinable-defun direct-call path.
				if (!WasmIntFusionCompiler.tryCompileLocalCall(cons, ctx, tail)) {
					WasmFunctionCallCompiler.compileFuncall(cons, ctx, tail);
				}
			}
			case LispNames.FUNCTION -> WasmFunctionFormCompiler.compile(cons, ctx);
			case LispNames.SYMBOL_FUNCTION -> WasmFunctionFormCompiler.compileSymbolFunction(cons, ctx);
			case LispNames.MAP -> {
				LispVal resolved = ConcatenateForms.resolvedMap(cons, ctx.closRegistry);
				if (resolved != cons) {
					WasmExprCompiler.compileExpr(resolved, ctx);
				}
				else {
					// (map 'string ...) answers what %reversed-chars-to-string built, a
					// mutable string here: no wrap.
					WasmExprCompiler.compileExpr(LispMacroExpander.expandMap(cons), ctx);
				}
			}
			case LispNames.LIST_AS_SEQUENCE_INTERNAL -> {
				// The run-time typep's table names every sequence type as data.
				boolean namesAsData = ctx.optimize.prefersSizeOverSpeed()
						&& ctx.functions.containsKey(LispNames.TYPEP_RUNTIME);
				compileExpansion(LispMacroExpander.expandListAsSequence(cons, ctx.functions::containsKey,
						(ctx.typedArrayCodes & (1 << ArrayElementTypes.BIT)) != 0, namesAsData), ctx, tail);
			}
			case LispNames.MAPCAR -> WasmMapcarCompiler.compile(cons, ctx);
			case LispNames.MAPC -> WasmMapcCompiler.compile(cons, ctx);
			case LispNames.MAPCAN -> WasmMapcanCompiler.compile(cons, ctx);
			case LispNames.REDUCE -> {
				// :from-end/:key lower to a plain reduce first; then a string
				// sequence
				// folds over a list of its characters (the wrapper is null when the
				// call
				// is already the inner list fold).
				LispVal loweredReduce = LispMacroExpander.expandReduce(cons);
				if (loweredReduce != null) {
					WasmExprCompiler.compileExpr(loweredReduce, ctx);
				}
				else {
					LispVal wrappedReduce = LispMacroExpander.wrapReduceForStringSeq(cons);
					if (wrappedReduce != null) {
						WasmExprCompiler.compileExpr(wrappedReduce, ctx);
					}
					else {
						WasmReduceCompiler.compile(cons, ctx);
					}
				}
			}
			case LispNames.SORT -> {
				// (sort seq pred :key ...) routes through stable-sort; otherwise a
				// string sequence sorts as a list of its characters and is coerced
				// back
				// to a string; null when the call is already the inner sort.
				LispVal keyedSort = LispMacroExpander.expandSortWithKey(cons);
				if (keyedSort != null) {
					WasmExprCompiler.compileExpr(keyedSort, ctx);
				}
				else {
					LispVal wrappedSort = LispMacroExpander.wrapSortForStringSeq(cons);
					if (wrappedSort != null) {
						WasmExprCompiler.compileExpr(wrappedSort, ctx);
					}
					else {
						// The list sort itself: the shared merge sort when the
						// program carries it, else the inline one (.kb/sort.md).
						LispVal sharedSort = LispMacroExpander.sortRuntimeCall(cons,
								ctx.functions.containsKey(LispNames.SORT_RUNTIME));
						if (sharedSort != null) {
							WasmExprCompiler.compileExpr(sharedSort, ctx);
						}
						else {
							WasmSortCompiler.compile(cons, ctx);
						}
					}
				}
			}
			case LispNames.STABLE_SORT -> compileExpansion(LispMacroExpander.expandStableSort(cons), ctx, tail);
			case LispNames.COPY_SEQ -> compileExpansion(LispMacroExpander.expandCopySeq(cons), ctx, tail);
			case LispNames.VECTORP -> compileExpansion(LispMacroExpander.expandVectorp(cons), ctx, tail);
			case LispNames.ARRAYP -> compileExpansion(LispMacroExpander.expandArrayp(cons), ctx, tail);
			case LispNames.APPLY -> WasmApplyCompiler.compile(cons, ctx, tail);
			case LispNames.NULL -> WasmNullPredCompiler.compile(cons, ctx);
			case LispNames.ATOM -> WasmAtomCompiler.compile(cons, ctx);
			case LispNames.NUMBERP -> WasmNumberpCompiler.compile(cons, ctx);
			case LispNames.INTEGERP -> WasmIntegerpCompiler.compile(cons, ctx);
			case LispNames.FLOATP -> WasmFloatpCompiler.compile(cons, ctx);
			case LispNames.RATIONALP -> WasmRationalpCompiler.compile(cons, ctx);
			case LispNames.COMPLEXP -> WasmComplexCompiler.compileComplexp(cons, ctx);
			case LispNames.REALP -> WasmComplexCompiler.compileRealp(cons, ctx);
			case LispNames.REALPART -> WasmComplexCompiler.compileRealpart(cons, ctx);
			case LispNames.IMAGPART -> WasmComplexCompiler.compileImagpart(cons, ctx);
			case LispNames.CONJUGATE -> WasmComplexCompiler.compileConjugate(cons, ctx);
			case LispNames.PHASE -> WasmComplexCompiler.compilePhase(cons, ctx);
			case LispNames.NUMERATOR -> WasmRatioAccessorCompiler.compile(cons, ctx, WasmLispCompiler.FUNC_RAT_NUM);
			case LispNames.DENOMINATOR -> WasmRatioAccessorCompiler.compile(cons, ctx, WasmLispCompiler.FUNC_RAT_DEN);
			case LispNames.RATIONAL -> WasmRationalCompiler.compile(cons, ctx);
			case LispNames.SYMBOLP -> WasmSymbolpCompiler.compile(cons, ctx);
			case LispNames.STRINGP -> WasmStringpCompiler.compile(cons, ctx);
			case LispNames.LISTP -> WasmListpCompiler.compile(cons, ctx);
			case LispNames.CONSP -> WasmConspCompiler.compile(cons, ctx);
			case WasmArityBundler.CHECK -> WasmArityBundler.compileCheck(cons, ctx);
			case LispNames.OBJ_NEW -> WasmInstanceCompiler.compileNew(cons, ctx);
			case LispNames.OBJ_BECOME -> WasmInstanceCompiler.compileBecome(cons, ctx);
			case LispNames.OBJ_REF -> WasmInstanceCompiler.compileRef(cons, ctx);
			case LispNames.OBJ_SET -> WasmInstanceCompiler.compileSet(cons, ctx);
			case LispNames.OBJ_IS -> WasmInstanceCompiler.compileIs(cons, ctx);
			case LispNames.OBJ_WHICH -> WasmInstanceCompiler.compileWhich(cons, ctx);
			case LispNames.OBJ_TAG -> WasmInstanceCompiler.compileTag(cons, ctx);
			case LispNames.OBJ_TYPE -> WasmInstanceCompiler.compileType(cons, ctx);
			case LispNames.OBJ_BARE_NAME -> WasmInstanceCompiler.compileBareName(cons, ctx);
			case LispNames.OBJ_P -> WasmInstanceCompiler.compileP(cons, ctx);
			case LispNames.OBJ_SLOTS -> WasmInstanceCompiler.compileSlots(cons, ctx);
			case LispNames.OBJ_SLOT_INDEX -> WasmInstanceCompiler.compileSlotIndex(cons, ctx);
			case LispNames.OBJ_PRINT_FRAME -> WasmInstanceCompiler.compilePrintFrame(cons, ctx);
			case LispNames.COPY_STRUCTURE -> WasmInstanceCompiler.compileCopyStructure(cons, ctx);
			case LispNames.FUNCTIONP -> WasmFunctionpCompiler.compile(cons, ctx);
			case LispNames.ARRAYP_INTERNAL -> WasmArraypCompiler.compile(cons, ctx);
			case LispNames.ARRAY_TYPE_P_INTERNAL, LispNames.SIMPLE_ARRAY_P_INTERNAL -> WasmArrayKind.compile(cons, ctx);
			case LispNames.STRING_DIMENSION_INTERNAL -> WasmArrayCompiler.compileStringDimension(cons, ctx);
			case LispNames.KEYWORDP -> WasmKeywordpCompiler.compile(cons, ctx);
			case LispNames.FLOAT -> WasmFloatConvCompiler.compile(cons, ctx);
			case LispNames.TRUNCATE, LispNames.FLOOR, LispNames.CEILING, LispNames.ROUND -> {
				// (floor a b) -> (floor (/ a b)); the one-argument form compiles
				// natively. (truncate a b) or (floor a b) of integers may be a fused
				// tree's i64.div_s.
				LispVal withDivisor = LispMacroExpander.expandFloorFamilyDivisor(cons);
				if (withDivisor != null && (LispNames.TRUNCATE.equals(sym.name()) || LispNames.FLOOR.equals(sym.name()))
						&& WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					return true;
				}
				if (withDivisor != null) {
					WasmExprCompiler.compileExpr(withDivisor, ctx);
				}
				else {
					switch (sym.name()) {
						case LispNames.TRUNCATE -> WasmIntConvCompiler.compileTruncate(cons, ctx);
						case LispNames.FLOOR -> WasmIntConvCompiler.compileFloor(cons, ctx);
						case LispNames.CEILING -> WasmIntConvCompiler.compileCeiling(cons, ctx);
						default -> WasmIntConvCompiler.compileRound(cons, ctx);
					}
				}
			}
			case LispNames.FFLOOR, LispNames.FCEILING, LispNames.FROUND, LispNames.FTRUNCATE ->
				compileExpansion(LispMacroExpander.expandFFamily(cons), ctx, tail);
			case LispNames.COND -> compileExpansion(LispMacroExpander.expandCond(cons), ctx, tail);
			case LispNames.CASE -> compileExpansion(LispMacroExpander.expandCase(cons), ctx, tail);
			case LispNames.ECASE -> compileExpansion(LispMacroExpander.expandEcase(cons), ctx, tail);
			case LispNames.CCASE -> compileExpansion(
					LispMacroExpander.expandCcase(cons, ctx.restartMode, ctx.functions::containsKey), ctx, tail);
			case LispNames.ERROR -> compileSignalling(
					LispMacroExpander.expandError(cons, ctx.closRegistry, false, ctx.restartMode), ctx, tail);
			case LispNames.CERROR ->
				compileSignalling(LispMacroExpander.expandCerror(cons, ctx.restartMode), ctx, tail);
			case LispNames.ERROR_INTERNAL -> WasmErrorCompiler.compile(cons, ctx);
			case LispNames.ERROR_COND_INTERNAL ->
				// Outside EH mode the condition-carrying variant traps like %error (a
				// WASM trap is uncatchable and carries no payload; the arguments are
				// not evaluated); in EH mode it throws the typed instance.
				WasmErrorCompiler.compileCond(cons, ctx);
			case LispNames.WARN -> compileSignalling(
					LispMacroExpander.expandWarn(cons, ctx.closRegistry, ctx.restartMode, ctx.signalClauseMatch), ctx,
					tail);
			case LispNames.WARN_INTERNAL -> WasmWarnCompiler.compile(cons, ctx);
			case LispNames.SIGNAL -> compileSignalling(
					LispMacroExpander.expandSignalMacro(cons, ctx.closRegistry, ctx.restartMode), ctx, tail);
			case LispNames.SIGNAL_COND_INTERNAL -> WasmSignalCondCompiler.compile(cons, ctx);
			case LispNames.HC_DEPTH_DEC_INTERNAL -> WasmHandlerCaseCompiler.compileDepthDec(ctx);
			case LispNames.DYN_RESTORE_INTERNAL -> WasmLetCompiler.compileDynRestore(cons, ctx);
			case LispNames.AND -> compileExpansion(LispMacroExpander.expandAnd(cons), ctx, tail);
			case LispNames.OR -> compileExpansion(LispMacroExpander.expandOr(cons), ctx, tail);
			case LispNames.WHEN -> compileExpansion(LispMacroExpander.expandWhen(cons), ctx, tail);
			case LispNames.DOTIMES -> WasmDotimesCompiler.compile(cons, ctx, tail);
			case LispNames.PROG1 -> compileExpansion(LispMacroExpander.expandProg1(cons), ctx, tail);
			case LispNames.TIME -> compileExpansion(LispMacroExpander.expandTime(cons), ctx, tail);
			case LispNames.TRACE -> compileExpansion(LispMacroExpander.expandTrace(cons), ctx, tail);
			case LispNames.UNTRACE -> compileExpansion(LispMacroExpander.expandUntrace(cons), ctx, tail);
			case LispNames.UNLESS -> compileExpansion(LispMacroExpander.expandUnless(cons), ctx, tail);
			case LispNames.ONE_PLUS -> compileExpansion(LispMacroExpander.expandOnePlus(cons), ctx, tail);
			case LispNames.ONE_MINUS -> compileExpansion(LispMacroExpander.expandOneMinus(cons), ctx, tail);
			case LispNames.ZEROP -> compileExpansion(LispMacroExpander.expandZerop(cons), ctx, tail);
			case LispNames.PLUSP -> compileExpansion(LispMacroExpander.expandPlusp(cons), ctx, tail);
			case LispNames.MINUSP -> compileExpansion(LispMacroExpander.expandMinusp(cons), ctx, tail);
			case LispNames.EVENP -> compileExpansion(LispMacroExpander.expandEvenp(cons), ctx, tail);
			case LispNames.ODDP -> compileExpansion(LispMacroExpander.expandOddp(cons), ctx, tail);
			case LispNames.ABS -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileAbs(cons, ctx);
				}
				else {
					WasmAbsCompiler.compile(cons, ctx);
				}
			}
			default -> {
				return false;
			}
		}
		return true;
	}

	/**
	 * One slice of the operator dispatch of {@link #compileConsLocated} (see there).
	 * @param sym the operator
	 * @param cons the whole form
	 * @param ctx the compilation context
	 * @param tail whether the form is in tail position
	 * @return whether {@code sym} names an operator of this slice (the form is then
	 * compiled)
	 */
	private static boolean compileOperator5(LispSymbol sym, LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		switch (sym.name()) {
			case LispNames.MIN -> {
				if (isBinaryCall(cons)) {
					WasmMinCompiler.compile(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.MAX -> {
				if (isBinaryCall(cons)) {
					WasmMaxCompiler.compile(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.RANDOM_NATIVE_INTERNAL -> {
				ctx.operator = LispNames.RANDOM;
				WasmRandomCompiler.compile(cons, ctx);
			}
			case LispNames.RANDOM_FROM_INTERNAL -> {
				ctx.operator = LispNames.RANDOM;
				WasmRandomCompiler.compileFrom(cons, ctx);
			}
			case LispNames.RANDOM -> {
				boolean states = ctx.functions.containsKey(LispNames.RANDOM_IN_INTERNAL);
				if (cons.toList().size() == 3 || states && ctx.specialVars.contains(LispNames.RANDOM_STATE_VAR)) {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandRandomWithState(cons, states), ctx);
				}
				else {
					WasmRandomCompiler.compile(cons, ctx);
				}
			}
			// Under --no-wasi these read the cell a host writes through the exported
			// __ronto_set_time hook instead of the (unimported) clock, and signal
			// while it is unset -- the branch is WasmTimeCompiler's, which is also
			// where the reason lives.
			case LispNames.GET_UNIVERSAL_TIME, LispNames.GET_INTERNAL_REAL_TIME, LispNames.GET_INTERNAL_RUN_TIME,
					LispNames.NANO_TIME, LispNames.UNIX_NANO_TIME ->
				WasmTimeCompiler.compile(cons, ctx, sym.name());
			case LispNames.SQRT -> WasmComplexCompiler.compileSqrt(cons, ctx);
			case LispNames.CIS -> WasmComplexCompiler.compileCis(cons, ctx);
			case LispNames.ASINH -> WasmComplexCompiler.compileAsinh(cons, ctx);
			case LispNames.ACOSH -> WasmComplexCompiler.compileAcosh(cons, ctx);
			case LispNames.ATANH -> WasmComplexCompiler.compileAtanh(cons, ctx);
			case LispNames.EXP -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileUnaryMath(cons, ctx, sym.name());
				}
				else {
					WasmTranscendentalCompiler.compileUnary(cons, ctx, WasmFdlibmRuntimeBuilder.Fn.EXP, sym.name());
				}
			}
			case LispNames.LOG -> {
				boolean logPlane = WasmComplexCompiler.hasComplex(cons)
						|| LispMacroExpander.escapesToComplex(sym.name(), cons.toList());
				if (cons.toList().size() == 3) {
					// (log n base): the quotient of the two logarithms.
					WasmComplexCompiler.compileLogBase(cons, ctx, logPlane);
				}
				else if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileUnaryMath(cons, ctx, sym.name());
				}
				else if (logPlane) {
					// A negative argument leaves the real line, and no literal
					// here rules that out: the site carries the plane arm.
					WasmComplexCompiler.compileLog(cons, ctx);
				}
				else {
					WasmTranscendentalCompiler.compileUnary(cons, ctx, WasmFdlibmRuntimeBuilder.Fn.LOG, sym.name());
				}
			}
			case LispNames.TANH -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileUnaryMath(cons, ctx, sym.name());
				}
				else {
					WasmTranscendentalCompiler.compileUnary(cons, ctx, WasmFdlibmRuntimeBuilder.Fn.TANH, sym.name());
				}
			}
			case LispNames.SIN, LispNames.COS, LispNames.TAN -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileUnaryMath(cons, ctx, sym.name());
				}
				else {
					WasmTranscendentalCompiler.compileUnary(cons, ctx, switch (sym.name()) {
						case LispNames.SIN -> WasmFdlibmRuntimeBuilder.Fn.SIN;
						case LispNames.COS -> WasmFdlibmRuntimeBuilder.Fn.COS;
						default -> WasmFdlibmRuntimeBuilder.Fn.TAN;
					}, sym.name());
				}
			}
			case LispNames.ASIN, LispNames.ACOS, LispNames.ATAN -> {
				if (LispNames.ATAN.equals(sym.name()) && cons.toList().size() == 3) {
					// (atan y x): atan2 over the full circle, both arguments real.
					WasmComplexCompiler.compileAtan2(cons, ctx);
				}
				else if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileUnaryMath(cons, ctx, sym.name());
				}
				else if (LispMacroExpander.escapesToComplex(sym.name(), cons.toList())) {
					// asin/acos of an argument no literal proves inside [-1, 1]
					// (atan's real domain is the whole line, so it never gets here).
					WasmComplexCompiler.compileAsinAcos(cons, ctx, sym.name());
				}
				else {
					WasmTranscendentalCompiler.compileUnary(cons, ctx, switch (sym.name()) {
						case LispNames.ASIN -> WasmFdlibmRuntimeBuilder.Fn.ASIN;
						case LispNames.ACOS -> WasmFdlibmRuntimeBuilder.Fn.ACOS;
						default -> WasmFdlibmRuntimeBuilder.Fn.ATAN;
					}, sym.name());
				}
			}
			case LispNames.SINH, LispNames.COSH -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileUnaryMath(cons, ctx, sym.name());
				}
				else {
					WasmTranscendentalCompiler.compileUnary(cons, ctx, LispNames.SINH.equals(sym.name())
							? WasmFdlibmRuntimeBuilder.Fn.SINH : WasmFdlibmRuntimeBuilder.Fn.COSH, sym.name());
				}
			}
			case LispNames.ISQRT -> WasmIsqrtCompiler.compile(cons, ctx);
			case LispNames.SIGNUM -> WasmSignumCompiler.compile(cons, ctx);
			case LispNames.LOGAND -> {
				if (WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					// compiled as a fused integer expression tree
				}
				else if (isBinaryCall(cons)) {
					WasmBitwiseCompiler.compileLogand(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.LOGIOR -> {
				if (WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					// compiled as a fused integer expression tree
				}
				else if (isBinaryCall(cons)) {
					WasmBitwiseCompiler.compileLogior(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.LOGXOR -> {
				if (WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					// compiled as a fused integer expression tree
				}
				else if (isBinaryCall(cons)) {
					WasmBitwiseCompiler.compileLogxor(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.LOGNOT -> {
				if (!WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmBitwiseCompiler.compileLognot(cons, ctx);
				}
			}
			case LispNames.ASH -> {
				if (!WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					WasmBitwiseCompiler.compileAsh(cons, ctx);
				}
			}
			case LispNames.MASK_SIGNED_FIELD -> {
				LispVal number = signedDoubleBits(cons);
				if (number != null) {
					compileExpr(list(new LispSymbol(LispNames.IEEE754_DOUBLE_BITS_SIGNED), number), ctx);
				}
				else if (!WasmIntFusionCompiler.tryCompile(cons, ctx)) {
					compileExpansion(LispMacroExpander.expandMaskSignedField(cons), ctx, tail);
				}
			}
			case LispNames.INTEGER_LENGTH -> WasmBitwiseCompiler.compileIntegerLength(cons, ctx);
			case LispNames.LOGBITP -> WasmBitwiseCompiler.compileLogbitp(cons, ctx);
			case LispNames.LIST_STAR -> WasmListCompiler.compileStar(cons, ctx, tail);
			case LispNames.ACONS -> compileExpansion(LispMacroExpander.expandAcons(cons), ctx, tail);
			case LispNames.ENDP -> WasmNullPredCompiler.compileEndp(cons, ctx);
			case LispNames.CHECK_LIST_INTERNAL -> WasmNullPredCompiler.compileCheckList(cons, ctx);
			case LispNames.CHECK_STRING_INTERNAL -> WasmCharCompiler.compileCheckString(cons, ctx);
			case LispNames.CHECK_SYMBOL_INTERNAL -> WasmCharCompiler.compileCheckSymbol(cons, ctx);
			case LispNames.CHECK_INDEX_INTERNAL -> WasmCharCompiler.compileCheckIndex(cons, ctx);
			case LispNames.CHECK_STRING_SLOT_INTERNAL -> WasmCharCompiler.compileCheckStringSlot(cons, ctx);
			case LispNames.CHECK_DIMENSION_INTERNAL -> WasmArrayCompiler.compileCheckDimension(cons, ctx);
			case LispNames.OPERAND_TYPE_ERROR_INTERNAL -> WasmCharCompiler.compileOperandTypeError(cons, ctx);
			case LispNames.CHECK_SEQUENCE_INTERNAL -> WasmCharCompiler.compileCheckSequence(cons, ctx);
			case LispNames.CHECK_COUNT_INTERNAL -> WasmCharCompiler.compileCheckCount(cons, ctx);
			case LispNames.CHECK_STREAM_INTERNAL -> WasmCharCompiler.compileCheckStream(cons, ctx);
			case LispNames.CHECK_FILE_STREAM_INTERNAL -> {
				if (WasmEmitHelper.checksConsFields(ctx)) {
					return false;
				}
				// Outside EH mode a check is its operand alone, as %check-stream's is.
				compileExpr(cons.toList().get(1), ctx);
			}
			case LispNames.CHECK_BOUNDS_INTERNAL -> WasmSubseqCompiler.compileCheckBounds(cons, ctx);
			case LispNames.CHECK_CHARACTER_INTERNAL -> WasmCharCompiler.compileCheckCharacter(cons, ctx);
			case LispNames.ELT -> {
				if (cons.toList().size() == 3 && WasmArrayCompiler.declaresSimpleArray(cons.toList().get(1), ctx)) {
					WasmArrayCompiler.compileAref(cons, ctx);
				}
				else {
					compileExpansion(
							LispMacroExpander.expandElt(cons, true, ctx.functions.containsKey(LispNames.ELT_RUNTIME)),
							ctx, tail);
				}
			}
			case LispNames.RASSOC -> compileExpansion(LispMacroExpander.expandRassoc(cons), ctx, tail);
			case LispNames.PAIRLIS -> compileExpansion(LispMacroExpander.expandPairlis(cons), ctx, tail);
			case LispNames.COPY_ALIST -> compileExpansion(LispMacroExpander.expandCopyAlist(cons), ctx, tail);
			case LispNames.REVAPPEND -> compileExpansion(LispMacroExpander.expandRevappend(cons), ctx, tail);
			case LispNames.NRECONC -> compileExpansion(LispMacroExpander.expandNreconc(cons), ctx, tail);
			case LispNames.MAPLIST -> compileExpansion(LispMacroExpander.expandMaplist(cons), ctx, tail);
			case LispNames.MAPCON -> compileExpansion(LispMacroExpander.expandMapcon(cons), ctx, tail);
			case LispNames.MAPL -> compileExpansion(LispMacroExpander.expandMapl(cons), ctx, tail);
			case LispNames.NOTANY -> compileExpansion(LispMacroExpander.expandNotany(cons), ctx, tail);
			case LispNames.NOTEVERY -> compileExpansion(LispMacroExpander.expandNotevery(cons), ctx, tail);
			case LispNames.PROG2 -> compileExpansion(LispMacroExpander.expandProg2(cons), ctx, tail);
			case LispNames.PSETQ -> compileExpansion(LispMacroExpander.expandPsetq(cons), ctx, tail);
			case LispNames.PSETF ->
				compileExpansion(LispMacroExpander.expandPsetf(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.TYPECASE ->
				compileExpansion(LispMacroExpander.expandTypecase(cons, ctx.closRegistry), ctx, tail);
			case LispNames.ETYPECASE ->
				compileExpansion(LispMacroExpander.expandEtypecase(cons, ctx.closRegistry), ctx, tail);
			case LispNames.CTYPECASE -> compileExpansion(LispMacroExpander.expandCtypecase(cons, ctx.closRegistry,
					ctx.restartMode, ctx.functions::containsKey), ctx, tail);
			case LispNames.TYPEP -> compileExpansion(LispMacroExpander.expandTypep(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SUBTYPEP ->
				compileExpansion(LispMacroExpander.expandSubtypep(cons, ctx.closRegistry), ctx, tail);
			case LispNames.SUBTYPEP_VALID ->
				compileExpansion(LispMacroExpander.expandSubtypepValid(cons, ctx.closRegistry), ctx, tail);
			case LispNames.UPGRADED_COMPLEX_PART_TYPE ->
				compileExpansion(LispMacroExpander.expandUpgradedComplexPartType(cons), ctx, tail);
			case LispNames.CHECK_TYPE -> compileExpansion(LispMacroExpander.expandCheckType(cons, ctx.closRegistry,
					ctx.ehMode, ctx.restartMode, ctx.functions::containsKey), ctx, tail);
			case LispNames.ASSERT -> compileExpansion(
					LispMacroExpander.expandAssert(cons, ctx.restartMode, ctx.closRegistry.continuesAssertions()), ctx,
					tail);
			case LispNames.DECLARE -> compileExpansion(LispMacroExpander.expandDeclare(cons), ctx, tail);
			case LispNames.DECLAIM -> compileExpansion(LispMacroExpander.expandDeclaim(cons), ctx, tail);
			case LispNames.PROCLAIM -> compileExpansion(LispMacroExpander.expandProclaim(cons), ctx, tail);
			case LispNames.THE -> {
				ctx.designatorFlow.keeps(cons, ctx);
				compileExpansion(LispMacroExpander.expandThe(cons), ctx, tail);
			}
			case LispNames.EVAL_WHEN -> compileExpansion(LispMacroExpander.expandEvalWhen(cons), ctx, tail);
			case LispNames.WITH_COMPILATION_UNIT ->
				compileExpansion(LispMacroExpander.expandWithCompilationUnit(cons), ctx, tail);
			case LispNames.FORMATTER -> compileExpansion(LispMacroExpander.expandFormatter(cons), ctx, tail);
			case LispNames.LOCALLY -> compileExpansion(LispMacroExpander.expandLocally(cons), ctx, tail);
			case LispNames.WITH_STANDARD_IO_SYNTAX ->
				compileExpansion(LispMacroExpander.expandWithStandardIoSyntax(cons, ctx.specialVars), ctx, tail);
			case LispNames.WRITE_CHAR -> compileExpansion(LispMacroExpander.expandWriteChar(cons), ctx, tail);
			case LispNames.FLET -> compileExpansion(WasmLeafVersioning.fletExpansion(cons, ctx), ctx, tail);
			case LispNames.LABELS -> compileExpansion(LispMacroExpander.expandLabels(cons), ctx, tail);
			case LispNames.VALUES -> compileExpansion(LispMacroExpander.expandValues(cons), ctx, tail);
			case LispNames.MULTIPLE_VALUE_BIND ->
				compileExpansion(LispMacroExpander.expandMultipleValueBind(cons), ctx, tail);
			case LispNames.MULTIPLE_VALUE_LIST ->
				compileExpansion(LispMacroExpander.expandMultipleValueList(cons), ctx, tail);
			case LispNames.MULTIPLE_VALUE_CALL ->
				compileExpansion(LispMacroExpander.expandMultipleValueCall(cons), ctx, tail);
			case LispNames.NTH_VALUE -> compileExpansion(LispMacroExpander.expandNthValue(cons), ctx, tail);
			case LispNames.MULTIPLE_VALUE_SETQ ->
				compileExpansion(LispMacroExpander.expandMultipleValueSetq(cons), ctx, tail);
			case LispNames.MULTIPLE_VALUE_PROG1 ->
				compileExpansion(LispMacroExpander.expandMultipleValueProg1(cons), ctx, tail);
			case LispNames.ROTATEF ->
				compileExpansion(LispMacroExpander.expandRotatef(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.SHIFTF ->
				compileExpansion(LispMacroExpander.expandShiftf(cons, ctx::assignableByCall), ctx, tail);
			case LispNames.LOAD_TIME_VALUE -> compileExpansion(LispMacroExpander.expandLoadTimeValue(cons), ctx, tail);
			case LispNames.BYTE -> compileExpansion(LispMacroExpander.expandByte(cons), ctx, tail);
			case LispNames.BYTE_SIZE -> compileExpansion(LispMacroExpander.expandByteSize(cons), ctx, tail);
			case LispNames.BYTE_POSITION -> compileExpansion(LispMacroExpander.expandBytePosition(cons), ctx, tail);
			case LispNames.LDB -> compileExpansion(LispMacroExpander.expandLdb(cons), ctx, tail);
			case LispNames.DPB -> compileExpansion(LispMacroExpander.expandDpb(cons), ctx, tail);
			case LispNames.DEPOSIT_FIELD -> compileExpansion(LispMacroExpander.expandDepositField(cons), ctx, tail);
			case LispNames.LOGANDC1, LispNames.LOGANDC2, LispNames.LOGORC1, LispNames.LOGORC2, LispNames.LOGNAND,
					LispNames.LOGNOR ->
				compileExpansion(LispMacroExpander.expandLogComplement(cons), ctx, tail);
			case LispNames.LOGEQV -> compileExpansion(LispMacroExpander.expandLogEqv(cons), ctx, tail);
			case LispNames.FLOAT_RADIX -> compileExpansion(LispMacroExpander.expandFloatRadix(cons), ctx, tail);
			case LispNames.LOGTEST -> compileExpansion(LispMacroExpander.expandLogtest(cons), ctx, tail);
			case LispNames.MAKE_SEQUENCE ->
				compileExpansion(LispMacroExpander.expandMakeSequence(cons, ctx.closRegistry), ctx, tail);
			case LispNames.DESTRUCTURING_BIND ->
				compileExpansion(LispMacroExpander.expandDestructuringBind(cons), ctx, tail);
			case LispNames.GCD -> {
				if (isBinaryCall(cons)) {
					WasmGcdCompiler.compile(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.LCM -> {
				if (isBinaryCall(cons)) {
					WasmLcmCompiler.compile(cons, ctx);
				}
				else {
					WasmExprCompiler.compileExpr(LispMacroExpander.expandReduction(cons), ctx);
				}
			}
			case LispNames.EXPT -> {
				if (WasmComplexCompiler.hasComplex(cons)) {
					WasmComplexCompiler.compileExpt(cons, ctx);
				}
				else {
					WasmExptCompiler.compile(cons, ctx, LispMacroExpander.escapesToComplex(sym.name(), cons.toList()));
				}
			}
			case LispNames.FIRST -> compileExpansion(LispMacroExpander.expandFirst(cons), ctx, tail);
			case LispNames.REST -> compileExpansion(LispMacroExpander.expandRest(cons), ctx, tail);
			case LispNames.NTH -> compileExpansion(LispMacroExpander.expandNth(cons), ctx, tail);
			case LispNames.SECOND -> compileExpansion(LispMacroExpander.expandSecond(cons), ctx, tail);
			case LispNames.THIRD -> compileExpansion(LispMacroExpander.expandThird(cons), ctx, tail);
			case LispNames.FOURTH -> compileExpansion(LispMacroExpander.expandFourth(cons), ctx, tail);
			case LispNames.FIFTH -> compileExpansion(LispMacroExpander.expandFifth(cons), ctx, tail);
			case LispNames.SIXTH -> compileExpansion(LispMacroExpander.expandSixth(cons), ctx, tail);
			case LispNames.SEVENTH -> compileExpansion(LispMacroExpander.expandSeventh(cons), ctx, tail);
			case LispNames.EIGHTH -> compileExpansion(LispMacroExpander.expandEighth(cons), ctx, tail);
			case LispNames.NINTH -> compileExpansion(LispMacroExpander.expandNinth(cons), ctx, tail);
			case LispNames.TENTH -> compileExpansion(LispMacroExpander.expandTenth(cons), ctx, tail);
			case LispNames.NOT -> WasmNullPredCompiler.compile(cons, ctx);
			default -> {
				return false;
			}
		}
		return true;
	}

	/**
	 * Reports, ONCE per name, that an operator interception overrode the program's own
	 * {@code defun} of a {@code cl} function. The first call site names the position, and
	 * the rest of them stay quiet -- a program that redefines {@code length} and then
	 * calls it fifty times has one thing wrong with it, not fifty.
	 */
	private static void warnClRedefinition(String name, LispCons cons, WasmLispCompiler.Ctx ctx) {
		if (ctx.warnedClRedefinitions.add(name)) {
			CompileWarnings.warn(cons, ClRedefinitionWarnings.message(name));
		}
	}

	/**
	 * Compiles a numeric comparison. The binary form uses the dedicated comparison
	 * compiler; any other arity is desugared into nested binary comparisons.
	 */
	private static void compileComparison(LispCons cons, WasmLispCompiler.Ctx ctx, int i32Opcode, int f64Opcode) {
		// A syntactic complex anywhere in the form takes the complex-aware
		// compilation at any arity: the n-ary expansion binds its operands to
		// temporaries first, which would hide the complex from this gate.
		if (WasmComplexCompiler.hasComplex(cons)) {
			if (i32Opcode == Instruction.I32_EQ) {
				WasmComplexCompiler.compileEqual(cons, ctx);
			}
			else {
				WasmComplexCompiler.compileOrdering(cons, ctx, maskForComplex(i32Opcode));
			}
			return;
		}
		if (isBinaryCall(cons)) {
			WasmComparisonCompiler.compile(cons, ctx, i32Opcode, f64Opcode);
		}
		else {
			WasmExprCompiler.compileExpr(LispMacroExpander.expandComparison(cons), ctx);
		}
	}

	// The _rat_cmp_bits mask accepting the relation (1 = lt, 2 = eq, 4 = gt).
	private static int maskForComplex(int i32Opcode) {
		return switch (i32Opcode) {
			case Instruction.I32_LT_S -> 0b001;
			case Instruction.I32_GT_S -> 0b100;
			case Instruction.I32_LE_S -> 0b011;
			case Instruction.I32_GE_S -> 0b110;
			default -> throw new IllegalArgumentException("unexpected comparison opcode: " + i32Opcode);
		};
	}

	/**
	 * Returns whether the call has exactly two arguments (operator plus two operands).
	 */
	private static boolean isBinaryCall(LispCons cons) {
		return cons.toList().size() == 3;
	}

	/**
	 * Wraps a path-taking builtin's path argument in the pathname-to-namestring unwrap
	 * ({@link LispMacroExpander#coercePathArg}) -- but ONLY when this compilation's
	 * instance gate is on. With the gate off no pathname value can exist, and skipping
	 * the wrap keeps every instance-free program byte-identical to a build that never
	 * knew about pathnames (the {@code .kb/instance-syntax.md} rule).
	 */
	/**
	 * Wraps the raw handle a stream PRODUCER just left on the stack into the open stream
	 * VALUE, when a stream value can exist in this module at all. With the gate off no
	 * producer is wrapped and no consumer unwraps, so such a program keeps raw handles --
	 * and its exact bytes.
	 */
	/**
	 * The registering shape of a literal BINARY {@code open} leaf, or null when the leaf
	 * compiles as it always did -- the JVM twin's rule
	 * (JvmExprCompiler.registeredOpenLeaf).
	 */
	private static @org.jspecify.annotations.Nullable LispVal registeredOpenLeaf(LispCons cons,
			@org.jspecify.annotations.Nullable LispVal checked, WasmLispCompiler.Ctx ctx) {
		am.ik.rontolisp.macro.StreamElementType type = OpenModes
			.staticElementType(OpenModes.normalizeKeywordForm(cons).toList());
		if (type == null || type.isCharacter()) {
			return null;
		}
		if (checked == null || !ctx.usesStreamValues
				|| !ctx.functions.containsKey(LispNames.FILE_STREAM_REGISTER_INTERNAL)) {
			return type.isWide() ? LispMacroExpander.wideElementTypeUnavailableStub() : null;
		}
		return LispMacroExpander.registeredOpen(checked, type,
				OpenModes.abilities(OpenModes.normalizeKeywordForm(cons).toList()));
	}

	/**
	 * {@code close} and its component alias {@code %close-raw}. Closing a SYNONYM stream
	 * closes the synonym, not what it forwards to -- which is nothing to do; an OPEN
	 * stream resolves to its handle, after the registries forget it
	 * (.kb/read-load-streams.md, "Element types wider and narrower than one octet"). The
	 * guard is emitted only when the program can build one of the two; %close is the
	 * raw-handle close it falls through to. A stream VALUE is marked closed first, and a
	 * second close of it touches nothing (LispMacroExpander.markingClose): the WASI
	 * descriptor may already belong to a newer stream.
	 */
	private static void compileClose(LispCons cons, WasmLispCompiler.Ctx ctx) {
		if (ctx.functions.containsKey(LispNames.CLOSE_RUNTIME)) {
			LispVal shared = LispMacroExpander.sharedClose(cons);
			if (shared != null) {
				WasmExprCompiler.compileExpr(shared, ctx);
				return;
			}
		}
		// t answers t and a non-stream is close's type-error before anything is closed
		// (LispMacroExpander.checkedClose); the inner call, over the checked temporary,
		// comes back here.
		LispVal checked = LispMacroExpander.checkedClose(cons,
				ctx.usesStreamValues && (ctx.globalIndices.containsKey(LispNames.STANDARD_OUTPUT_VAR)
						|| ctx.globalIndices.containsKey(LispNames.STANDARD_INPUT_VAR)));
		if (checked != null) {
			WasmExprCompiler.compileExpr(checked, ctx);
			return;
		}
		if (!(ctx.usesSynonymStreams || ctx.usesStreamValues)) {
			WasmCloseCompiler.compile(cons, ctx);
			return;
		}
		java.util.function.Function<LispCons, LispVal> close = c -> {
			LispVal forgetting = forgettingClose(c, ctx);
			return forgetting != null ? forgetting : LispMacroExpander.expandCloseOverStream(c, ctx.usesSynonymStreams,
					ctx.functions.containsKey(LispNames.STREAM_TARGET));
		};
		WasmExprCompiler
			.compileExpr(ctx.usesStreamValues
					? LispMacroExpander.markingClose(cons,
							am.ik.rontolisp.compiler.StreamDesignators.STANDARD_ERROR_HANDLE, close)
					: close.apply(cons), ctx);
	}

	/**
	 * {@code force-output} / {@code finish-output} and their socket-dispatch fallback
	 * {@code %force-output-raw}. Every WASM write goes out synchronously (fd_write per
	 * call), so flushing is the identity: the designator is still evaluated, the value is
	 * nil. The one buffered stream, a TLS socket on {@code --component}, is flushed by
	 * its dispatch defun ({@code %io-force-output}) and never reaches this.
	 */
	private static void compileForceOutput(LispCons cons, WasmLispCompiler.Ctx ctx) {
		java.util.List<LispVal> foParts = cons.toList();
		if (foParts.size() > 2) {
			throw new UnsupportedOperationException(
					"force-output expects 0 or 1 arguments, got " + (foParts.size() - 1));
		}
		LispVal foExpansion = foParts.size() == 2
				? new LispCons(new LispSymbol(LispNames.PROGN),
						new LispCons(foParts.get(1), new LispCons(LispNil.INSTANCE, LispNil.INSTANCE)))
				: LispNil.INSTANCE;
		WasmExprCompiler.compileExpr(foExpansion, ctx);
	}

	/**
	 * {@code open-stream-p} and its component alias {@code %open-stream-p-raw}: off the
	 * stream value's closed mark once the program can build one
	 * (LispMacroExpander.expandOpenStreamPOnValue), the lite non-nil answer otherwise --
	 * no stream value, so nothing can have been closed.
	 */
	private static void compileOpenStreamP(LispCons cons, WasmLispCompiler.Ctx ctx) {
		WasmExprCompiler
			.compileExpr(ctx.usesStreamValues ? LispMacroExpander.expandOpenStreamPOnValue(cons, ctx.usesSynonymStreams)
					: LispMacroExpander.expandOpenStreamPLite(cons), ctx);
	}

	/**
	 * The registry-forgetting {@code close} (LispMacroExpander.forgettingClose), or null
	 * when the program has no element-type registry.
	 */
	private static @org.jspecify.annotations.Nullable LispVal forgettingClose(LispCons cons, WasmLispCompiler.Ctx ctx) {
		if (!(ctx.usesSynonymStreams || ctx.usesStreamValues)
				|| !ctx.functions.containsKey(LispNames.FILE_STREAM_FORGET_INTERNAL)) {
			return null;
		}
		return LispMacroExpander.forgettingClose(cons, c -> LispMacroExpander.expandCloseOverStream(c,
				ctx.usesSynonymStreams, ctx.functions.containsKey(LispNames.STREAM_TARGET)));
	}

	/**
	 * {@link LispMacroExpander#guardPackedSequenceForWideStreams} when the program opens
	 * a wide stream.
	 */
	// Whether a string stream can reach a read-sequence / write-sequence site, so the
	// expansion asks %character-stream-p (.kb/read-load-streams.md, "The stream picks
	// the element").
	private static boolean characterStreams(WasmLispCompiler.Ctx ctx) {
		return ctx.usesStreamValues && ctx.functions.containsKey(LispNames.CHARACTER_STREAM_P_INTERNAL);
	}

	// Whether the read-sequence / write-sequence expansion runs its
	// %check-sequence-bounds call: only when the prelude defun is spliced into the
	// program -- a direct compile of reader output (a backend unit test without the
	// front end) never spliced it, and the call would dangle.
	private static boolean boundsCheck(WasmLispCompiler.Ctx ctx) {
		return ctx.functions.containsKey(LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL);
	}

	private static LispVal guardPackedForWideStreams(LispVal expansion, WasmLispCompiler.Ctx ctx) {
		return ctx.functions.containsKey(LispNames.WIDE_WIDTH_INTERNAL)
				? LispMacroExpander.guardPackedSequenceForWideStreams(expansion) : expansion;
	}

	// Whether every open records its namestring on the stream value it answers -- the
	// JVM twin's rule (JvmExprCompiler.recordsStreamPaths).
	private static boolean recordsStreamPaths(WasmLispCompiler.Ctx ctx) {
		return ctx.usesStreamValues && ctx.instanceTypeIndex >= 0
				&& LispMacroExpander.recordsStreamPaths(ctx.functions::containsKey, ctx.pathMayTakeStream);
	}

	private static void wrapStreamValue(WasmLispCompiler.Ctx ctx, String kind) {
		if (ctx.usesStreamValues) {
			WasmInstanceCompiler.emitWrapStream(ctx, kind);
		}
	}

	private static LispCons coercePathArgWhenGated(LispCons cons, int argIndex, WasmLispCompiler.Ctx ctx) {
		LispCons merged = ctx.openAdmission.mergesPath()
				? LispMacroExpander.translatePathArg(cons, argIndex, LispNames.DEFAULTED_PATH_INTERNAL) : cons;
		LispCons coerced = !(ctx.instanceTypeIndex >= 0) ? merged
				: ctx.pathMayTakeStream
						? LispMacroExpander.coerceStreamPathArg(merged, argIndex, ctx.functions::containsKey)
						: LispMacroExpander.coercePathArg(merged, argIndex);
		return ctx.functions.containsKey(LispNames.FILE_PATH_NAMESTRING_INTERNAL)
				? LispMacroExpander.translatePathArg(coerced, argIndex, LispNames.FILE_PATH_NAMESTRING_INTERNAL)
				: coerced;
	}

	/**
	 * Whether a {@code replace} / {@code fill} site may call the named array-arm-only
	 * shared runtime instead of the wide dispatch: its first argument -- the DESTINATION
	 * sequence -- must be provably an array, and the program must carry that helper.
	 * Answering false only costs the site the narrower callee
	 * ({@code .kb/sequence-op-runtimes.md}).
	 */
	private static boolean routesToArrayArm(LispCons cons, String helper, WasmLispCompiler.Ctx ctx) {
		if (!ctx.functions.containsKey(helper) || !(cons.cdr() instanceof LispCons rest)) {
			return false;
		}
		return WasmArrayCompiler.provesArrayValue(rest.car(), ctx);
	}

	// A replace site through the shared runtime: its array arm alone where the
	// destination is a proven array.
	private static void compileReplaceSite(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail, boolean arrayArm) {
		compileExpansion(LispMacroExpander.expandReplace(cons, true,
				ctx.functions.containsKey(LispNames.REPLACE_RUNTIME), arrayArm), ctx, tail);
	}

	/** 2^64: what lifts a signed 64-bit pattern into the unsigned range and back. */
	private static final java.math.BigInteger TWO_TO_THE_64 = java.math.BigInteger.ONE.shiftLeft(64);

	private static LispCons list(LispVal... items) {
		LispVal out = LispNil.INSTANCE;
		for (int i = items.length - 1; i >= 0; i--) {
			out = new LispCons(items[i], out);
		}
		return (LispCons) out;
	}

	/**
	 * The double whose bits {@code (%mask-signed-field 64 (%ieee754-double-bits x))}
	 * reads as a signed integer, {@code null} for any other form: they are an {@code i64}
	 * already, which nothing has to lift into the unsigned range first.
	 */
	private static @org.jspecify.annotations.Nullable LispVal signedDoubleBits(LispCons cons) {
		java.util.List<LispVal> parts = cons.toList();
		return parts.size() == 3 && parts.get(1) instanceof LispInteger size && size.value() == Long.SIZE
				&& parts.get(2) instanceof LispCons bits && bits.car() instanceof LispSymbol operator
				&& LispNames.IEEE754_DOUBLE_BITS.equals(operator.name()) && bits.toList().size() == 2
						? bits.toList().get(1) : null;
	}

	// (let ((var init)) body)
	private static LispCons ieee754Let(LispSymbol var, LispVal init, LispVal body) {
		return list(new LispSymbol(LispNames.LET), list(list(var, init)), body);
	}

	/**
	 * Whether a {@code getf} is a call of {@code %getf-runtime} rather than a loop of its
	 * own, in a module that holds the helper: at the size levels, and at every level in
	 * the functions of the runtime that hold many, the keyword parsing of a built-in's
	 * wrapper most of all. At the others the program's keep the loop, the faster there
	 * (.kb/getf-runtime.md).
	 */
	private static boolean callsSharedGetf(WasmLispCompiler.Ctx ctx) {
		return ctx.functions.containsKey(LispNames.GETF_RUNTIME)
				&& (ctx.prefersSize() || ctx.writtenIn != null && ctx.getfCallers.contains(ctx.writtenIn));
	}

}
