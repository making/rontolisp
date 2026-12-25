package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.OperandTypes;
import am.ik.rontolisp.compiler.StreamOperandChecks;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Compiles the character built-ins. A character is a {@code TYPE_CHAR} struct holding the
 * i32 code point. Because every compiler-allocated temporary local is a {@code (ref null
 * eq)}, i32 intermediates that must outlive a single stack expression are boxed as i31
 * refs and unboxed on use. Strings are UTF-8 encoded byte sequences (a Lisp index
 * {@code i} names the i-th Unicode CHARACTER, whose UTF-8 sequence starts at a byte
 * offset the {@code _str_char_at} runtime helper walks to and decodes).
 */
final class WasmCharCompiler {

	private WasmCharCompiler() {
	}

	/** {@code (char string index)} / {@code (schar string index)}. */
	static void compileChar(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		// A character built-in that reads this form's code point asked for the code
		// alone (pushCheckedCode): no character is made of it.
		boolean codeOnly = ctx.charCodeAsked == cons;
		ctx.charCodeAsked = null;
		// _str_char_ref reads a mutable character vector's ELEMENT (O(1), no rendered
		// string) and decodes an immutable string's UTF-8 through _str_char_at.
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		// In EH mode an index that is no integer is CHAR's / SCHAR's type-error, and so
		// is a string that is no string: _str_char_ref lands under the register's
		// operator. The subscript stays BOXED into _str_char_ref, whose bound check
		// reports an out-of-range one (a wide integer included) as the operator's
		// type-error naming (INTEGER 0 (capacity)). At the speed levels _str_char_ref
		// asks
		// for the integer too, behind its reads in place: no call of the site's own.
		if (ctx.optimize.prefersSizeOverSpeed()) {
			WasmEmitHelper.emitIndexCheck(ctx);
		}
		WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_STR_CHAR_REF);
		if (codeOnly) {
			ctx.charCodeLeft = cons;
		}
		else {
			makeChar(ctx);
		}
	}

	/**
	 * Compiles {@code (%check-string x 'op)}: {@code x}, which in EH mode lands as
	 * {@code op}'s {@code STRING} type-error when it is no string; outside EH mode no
	 * check is made (the store fails as it always did).
	 */
	static void compileCheckString(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCheck(cons, ctx, OperandTypes.Kind.STRING, slot -> WasmStringpCompiler.emitStringpI32(ctx, slot));
	}

	/**
	 * Compiles {@code (%check-symbol x 'op)}: {@code x}, which in EH mode lands as
	 * {@code op}'s {@code SYMBOL} type-error when it is no symbol; outside EH mode no
	 * check is made (the operator reads it as it always did).
	 */
	static void compileCheckSymbol(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCheck(cons, ctx, OperandTypes.Kind.SYMBOL, slot -> WasmSymbolpCompiler.emitSymbolpI32(ctx, slot));
	}

	/**
	 * Compiles {@code (%check-character x 'op)}: {@code x}, which in EH mode lands as
	 * {@code op}'s {@code CHARACTER} type-error when it is no character; outside EH mode
	 * no check is made (the store's cast traps). A store into an array
	 * ({@code (%check-character x 'op array)}) refuses it only where that is a character
	 * vector, and no check is made in a program that can hold none.
	 */
	static void compileCheckCharacter(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		if (parts.size() == 3) {
			compileCheck(cons, ctx, OperandTypes.Kind.CHARACTER, slot -> emitCharacterpI32(ctx, slot));
			return;
		}
		WasmExprCompiler.compileExpr(parts.get(1), ctx);
		if (!WasmEmitHelper.checksConsFields(ctx) || !ctx.charvecPossible) {
			return;
		}
		int slot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		emitCharacterpI32(ctx, slot);
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		WasmExprCompiler.compileExpr(parts.get(3), ctx);
		WasmEmitHelper.emitCharvecPCall(ctx);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		WasmOperandTypes.emitTypeError(ctx, slot, OperandTypes.Kind.CHARACTER,
				WasmOperandTypes.checkSiteOperatorId(ctx, LispMacroExpander.checkOperator(cons)));
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
	}

	private static void emitCharacterpI32(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
	}

	/**
	 * Compiles {@code (%operand-type-error x 'op 'kind)}: in EH mode {@code op}'s
	 * {@code kind} type-error over {@code x} (unnamed when the operator table has no row
	 * for it), outside it a trap -- the form never answers. In
	 * {@code %check-sequence-runtime}'s body the operator is a run-time token instead:
	 * the row id as an i31 ({@link #compileCheckSequence}), which goes into the operator
	 * register as it is.
	 */
	static void compileOperandTypeError(LispCons cons, WasmLispCompiler.Ctx ctx) {
		LispMacroExpander.OperandTypeErrorForm form = LispMacroExpander.OperandTypeErrorForm.of(cons);
		WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
		LispVal operatorForm = form.operatorForm();
		if (!WasmEmitHelper.checksConsFields(ctx)) {
			if (operatorForm != null) {
				WasmExprCompiler.compileExpr(operatorForm, ctx);
				ctx.writer.write(Instruction.DROP);
			}
			ctx.writer.write(Instruction.UNREACHABLE);
			return;
		}
		int slot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		LispCons compoundType = form.compoundType();
		LispVal typeForm = form.typeForm();
		if (compoundType != null || typeForm != null) {
			// A compound type is the report's own, printed and carried as it is: the
			// compound landing under the operator's row.
			int typeSlot = -1;
			if (typeForm != null) {
				WasmExprCompiler.compileExpr(typeForm, ctx);
				typeSlot = ctx.allocTemp();
				ctx.writer.write(Instruction.SET_LOCAL);
				ctx.writer.writeUnsignedLeb128(typeSlot);
			}
			if (operatorForm != null) {
				WasmExprCompiler.compileExpr(operatorForm, ctx);
				WasmEmitHelper.castI31GetS(ctx);
				ctx.writer.write(Instruction.SET_GLOBAL);
				ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			}
			else {
				ctx.writer.write(Instruction.I32_CONST);
				ctx.writer.writeSignedLeb128(WasmOperandTypes.siteOperatorId(ctx, form.operator()));
				ctx.writer.write(Instruction.SET_GLOBAL);
				ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			}
			if (compoundType != null) {
				emitCompoundLanding(ctx, slot, compoundType);
				return;
			}
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(typeSlot);
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_OF);
			ctx.writer.write(Instruction.UNREACHABLE);
			return;
		}
		OperandTypes.Kind kind = OperandTypes.Kind.named(java.util.Objects.requireNonNull(form.kind()));
		if (operatorForm != null) {
			WasmExprCompiler.compileExpr(operatorForm, ctx);
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			WasmOperandTypes.emitLanding(ctx.writer, kind);
			return;
		}
		if (OperandTypes.reportedOperator(form.operator()) == null
				&& OperandTypes.siteOperators().contains(form.operator())) {
			WasmOperandTypes.emitTypeError(ctx, slot, kind, WasmOperandTypes.siteOperatorId(ctx, form.operator()));
			return;
		}
		WasmOperandTypes.withOperator(ctx, form.operator(), () -> WasmOperandTypes.emitTypeError(ctx, slot, kind));
	}

	/**
	 * Emits the compound landing over the value in {@code slot}, under the operator the
	 * register holds: {@code _type_err_of(value, type)}, which never returns. EH mode
	 * only.
	 * @param ctx the emission context
	 * @param slot the local holding the culprit
	 * @param compoundType the type the report names, as the Lisp value it spells
	 */
	static void emitCompoundLanding(WasmLispCompiler.Ctx ctx, int slot, LispVal compoundType) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		emitTypeValue(compoundType, ctx);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_OF);
		ctx.writer.write(Instruction.UNREACHABLE);
	}

	/**
	 * Pushes a compound type as the Lisp value it spells: a symbol its name (unspelled,
	 * as {@code digit-char-p}'s {@code (INTEGER 2 36)} spells its head), an integer a
	 * fixnum, a list a chain of conses, nil the null reference.
	 */
	private static void emitTypeValue(LispVal type, WasmLispCompiler.Ctx ctx) {
		if (type instanceof LispCons list) {
			List<LispVal> elements = list.toList();
			for (LispVal element : elements) {
				emitTypeValue(element, ctx);
			}
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EQ);
			for (int i = 0; i < elements.size(); i++) {
				WasmEmitHelper.emitNewCons(ctx);
			}
		}
		else if (type instanceof LispSymbol symbol) {
			WasmEmitHelper.compileUnspelledLiteral(symbol.name(), ctx);
		}
		else if (type instanceof LispInteger n) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(Math.toIntExact(n.value()));
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		else if (type instanceof LispNil) {
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EQ);
		}
		else {
			throw new IllegalArgumentException("not a type: " + type.print());
		}
	}

	/**
	 * Compiles {@code (%check-sequence x 'op)}: a call to the module's shared
	 * {@code %check-sequence-runtime} with the operator's token -- its row id in the
	 * operator table, 0 for none (and outside EH mode, where no table exists) -- and the
	 * inline check when the module carries no such defun.
	 */
	static void compileCheckSequence(LispCons cons, WasmLispCompiler.Ctx ctx) {
		if (!ctx.functions.containsKey(LispNames.CHECK_SEQUENCE_RUNTIME)) {
			WasmExprCompiler.compileExpr(LispMacroExpander.checkSequenceInline(cons), ctx);
			return;
		}
		int id = WasmOperandTypes.operatorId(ctx, LispMacroExpander.checkSequenceOperator(cons));
		LispVal call = new LispCons(new LispSymbol(LispNames.CHECK_SEQUENCE_RUNTIME),
				new LispCons(cons.toList().get(1), new LispCons(new LispInteger(id), LispNil.INSTANCE)));
		WasmExprCompiler.compileExpr(call, ctx);
	}

	/**
	 * Compiles {@code (%check-stream x 'op designator-p)}: a call to the module's shared
	 * {@code %check-stream-runtime} with the operator's row, as
	 * {@link #compileCheckSequence} does -- and, where a stream can be a value, what the
	 * operator needs of it -- and the value alone in a module without it. Where the
	 * checks resolve the designator, the stream nil stands for takes the place of
	 * {@code designator-p}, and a {@code format} destination has a helper of its own.
	 */
	static void compileCheckStream(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		if (!ctx.functions.containsKey(LispNames.CHECK_STREAM_RUNTIME)) {
			WasmExprCompiler.compileExpr(parts.get(1), ctx);
			return;
		}
		String operator = LispMacroExpander.checkListOperator(cons);
		if (ctx.resolvesStreamDesignators && StreamOperandChecks.isFormatDestination(operator, parts.get(3))) {
			WasmExprCompiler.compileExpr(new LispCons(new LispSymbol(LispNames.CHECK_FORMAT_DESTINATION_RUNTIME),
					new LispCons(parts.get(1), LispNil.INSTANCE)), ctx);
			return;
		}
		LispVal designated = ctx.resolvesStreamDesignators
				? StreamOperandChecks.designated(operator, parts.get(3), ctx.globalIndices::containsKey) : parts.get(3);
		int id = WasmOperandTypes.streamOperatorId(ctx, operator);
		LispVal rest = ctx.usesStreamValues
				? new LispCons(StreamOperandChecks.neededAbilities(operator), LispNil.INSTANCE) : LispNil.INSTANCE;
		LispVal call = new LispCons(new LispSymbol(LispNames.CHECK_STREAM_RUNTIME),
				new LispCons(parts.get(1), new LispCons(new LispInteger(id), new LispCons(designated, rest))));
		WasmExprCompiler.compileExpr(call, ctx);
	}

	/**
	 * Compiles a check form's operand and, in EH mode, lands it as the form's operator's
	 * {@code kind} type-error when {@code test} (an i32 over the operand's local) fails.
	 */
	private static void compileCheck(LispCons cons, WasmLispCompiler.Ctx ctx, OperandTypes.Kind kind,
			java.util.function.IntConsumer test) {
		LispVal opForm = LispMacroExpander.checkOperatorForm(cons);
		if (opForm != null) {
			// The runtime operator token a helper ({@code %schar-set-runtime}) checks
			// under:
			// the register takes its unboxed id, and the report reads the register.
			WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
			if (!WasmEmitHelper.checksConsFields(ctx)) {
				return;
			}
			int slot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			WasmExprCompiler.compileExpr(opForm, ctx);
			int tokenSlot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(tokenSlot);
			test.accept(slot);
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(tokenSlot);
			WasmEmitHelper.castI31GetS(ctx);
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			WasmOperandTypes.emitLanding(ctx.writer, kind);
			ctx.writer.write(Instruction.END);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			return;
		}
		WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
		if (!WasmEmitHelper.checksConsFields(ctx)) {
			return;
		}
		int slot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		test.accept(slot);
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		WasmOperandTypes.emitTypeError(ctx, slot, kind,
				WasmOperandTypes.checkSiteOperatorId(ctx, LispMacroExpander.checkOperator(cons)));
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
	}

	/**
	 * Compiles {@code (%check-index x 'op)}: {@code x}, checked in EH mode to be an
	 * integer under {@code op} ({@link WasmEmitHelper#emitIndexCheck}) -- unnamed when
	 * {@code op} is nil. A runtime operator token (a symbol variable) goes to
	 * {@code _idx_chk} as it is.
	 */
	static void compileCheckIndex(LispCons cons, WasmLispCompiler.Ctx ctx) {
		LispVal opForm = LispMacroExpander.checkOperatorForm(cons);
		if (opForm != null) {
			WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
			if (!WasmEmitHelper.checksConsFields(ctx)) {
				return;
			}
			WasmExprCompiler.compileExpr(opForm, ctx);
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_IDX_CHK);
			return;
		}
		WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
		WasmOperandTypes.withOperator(ctx, LispMacroExpander.checkOperator(cons),
				() -> WasmEmitHelper.emitIndexCheck(ctx));
	}

	/**
	 * Compiles {@code (%check-string-slot s i 'op)}: {@code s}, {@code i} evaluated left
	 * to right; the subscript checked against the string's capacity through
	 * {@code _str_char_ref} under {@code op} ({@code _str_char_ref} answers the code
	 * point, dropped here, and signals {@code op}'s type-error naming
	 * {@code (INTEGER 0 (capacity))} on an out-of-range subscript), and the subscript
	 * answered unchanged for the store that follows. A runtime operator token (a symbol
	 * variable) is unboxed into the register first.
	 */
	static void compileCheckStringSlot(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		LispVal opForm = LispMacroExpander.checkOperatorForm(cons);
		if (opForm != null) {
			boolean checks = WasmEmitHelper.checksConsFields(ctx);
			if (checks) {
				WasmExprCompiler.compileExpr(opForm, ctx);
				WasmEmitHelper.castI31GetS(ctx);
				ctx.writer.write(Instruction.SET_GLOBAL);
				ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			}
			WasmExprCompiler.compileExpr(args.get(1), ctx);
			WasmExprCompiler.compileExpr(args.get(2), ctx);
			int indexSlot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(indexSlot);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(indexSlot);
			// _str_char_ref clears the operator register itself (a landing-calibre
			// helper).
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_REF);
			ctx.writer.write(Instruction.DROP);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(indexSlot);
			return;
		}
		WasmExprCompiler.compileExpr(args.get(1), ctx);
		WasmExprCompiler.compileExpr(args.get(2), ctx);
		int indexSlot = ctx.allocTemp();
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(indexSlot);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(indexSlot);
		WasmOperandTypes.withOperator(ctx, LispMacroExpander.stringSlotOperator(cons),
				() -> WasmOperandTypes.emitCall(ctx, WasmLispCompiler.FUNC_STR_CHAR_REF));
		ctx.writer.write(Instruction.DROP);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(indexSlot);
	}

	/**
	 * The rewrite of a {@code (%schar-set-runtime s i c 'op)} call that replaces the
	 * literal operator argument with this backend's operator token (the table row id as a
	 * fixnum, in EH mode), or null when the call is no literal-operator call.
	 * @param cons the call
	 * @param ctx the compilation context
	 * @return the rewritten call, or null
	 */
	static @org.jspecify.annotations.Nullable LispCons scharSetRuntimeCall(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		if (parts.size() != 5) {
			return null;
		}
		LispVal op = LispMacroExpander.scharSetRuntimeOperatorArg(parts.get(4));
		if (op == null) {
			return null;
		}
		// A fixnum token in both modes (0 outside EH mode, where no register exists and
		// the helper's checks are no-ops): the rewritten call is recognisable by it.
		int id = ctx.operandOpGlobalIndex >= 0
				? WasmOperandTypes.operatorId(ctx, op instanceof LispSymbol s ? s.name() : null) : 0;
		LispVal token = new LispInteger(id);
		LispVal tail = new LispCons(token, LispNil.INSTANCE);
		for (int k = 3; k >= 0; k--) {
			tail = new LispCons(parts.get(k), tail);
		}
		return (LispCons) tail;
	}

	/**
	 * In front of the body of the shared string store ({@code %schar-set-runtime}), at
	 * the speed levels: a character stored into a character vector with storage of its
	 * own, at a fixnum below its capacity, is stored here and the string answered.
	 * Everything else -- the first store into a string in string form or an immutable
	 * one, a view of a string, an operand the body reports -- falls through to the body
	 * with nothing changed. The checks are the body's, each made by a type test of the
	 * parameter it is about, in one function: what the store cost was the calls making
	 * them ({@code .kb/string-write-runtime.md}).
	 * @param ctx the compile context, at the start of the function's body
	 * @param string the local holding the string
	 * @param index the local holding the boxed subscript
	 * @param character the local holding the character
	 */
	static void emitStoreInPlace(WasmLispCompiler.Ctx ctx, int string, int index, int character) {
		if (!WasmIntFusionCompiler.speedTradesEnabled(ctx)) {
			return;
		}
		WasmWriter w = ctx.writer;
		int cell = WasmLispCompiler.TYPE_CELL;
		int cons = WasmLispCompiler.TYPE_CONS;
		int buckets = WasmLispCompiler.TYPE_HASH_BUCKETS;
		// block $general { block $other (result eqref) { tests; store; return } drop }: a
		// failed cast leaves through $other with the value it refused, a failed test
		// through $general.
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		get(w, string);
		WasmArrayCompiler.brOnCastFail(w, cell);
		structGet(w, cell, WasmLispCompiler.CELL_STORAGE_FIELD);
		w.write(Instruction.TEE_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		// characters', where the marker of its (fill-pointer . (adjustable . marker))
		// says so
		get(w, string);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(cell);
		structGet(w, cell, WasmLispCompiler.CELL_META_FIELD);
		structGet(w, cons, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(cons);
		structGet(w, cons, 1);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.CHARACTER));
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		get(w, character);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		get(w, index);
		WasmArrayCompiler.brOnCastFail(w, Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(Instruction.GET_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		w.write(Instruction.GET_LOCAL);
		ctx.writeScratchIndex(WasmLispCompiler.Ctx.Scratch.STORAGE);
		get(w, index);
		WasmEmitHelper.castI31GetS(w);
		get(w, character);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(buckets);
		get(w, string);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
	}

	private static void get(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void structGet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	/** {@code (char-code ch)}. */
	static void compileCharCode(LispCons cons, WasmLispCompiler.Ctx ctx) {
		pushCheckedCode(cons.toList().get(1), ctx, false);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	/**
	 * {@code (char-int ch)}: the same code point {@code char-code} answers -- with no
	 * implementation-defined attributes beyond it, char-int has nothing else to encode.
	 */
	static void compileCharInt(LispCons cons, WasmLispCompiler.Ctx ctx) {
		pushCheckedCode(cons.toList().get(1), ctx, false);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	/**
	 * {@code (code-char n)}. In EH mode a code that is no fixnum in
	 * {@code [0, char-code-limit)} lands as {@code CODE-CHAR}'s {@code (MOD 1114112)}
	 * type-error ({@code _type_err_of}, the operator's register set first) -- every valid
	 * code is an i31, so one test and one unsigned compare decide it; outside EH mode the
	 * cast traps on a non-fixnum and an out-of-range code is built as it is.
	 */
	static void compileCodeChar(LispCons cons, WasmLispCompiler.Ctx ctx) {
		LispVal arg = cons.toList().get(1);
		WasmExprCompiler.compileExpr(arg, ctx);
		if (WasmEmitHelper.checksConsFields(ctx) && !(arg instanceof LispInteger code && code.value() >= 0
				&& code.value() < OperandTypes.CHAR_CODE_LIMIT)) {
			int slot = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			ctx.writer.write(Instruction.BLOCK, 0x40);
			ctx.writer.write(Instruction.BLOCK, 0x40);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			ctx.writer.writeHeapType(Type.I31);
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.BR_IF, 0);
			getI32(ctx, slot);
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128((int) OperandTypes.CHAR_CODE_LIMIT);
			ctx.writer.write(Instruction.I32_GE_U);
			ctx.writer.write(Instruction.BR_IF, 0);
			ctx.writer.write(Instruction.BR, 1);
			ctx.writer.write(Instruction.END);
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(WasmOperandTypes.operatorId(ctx, LispNames.CODE_CHAR));
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			emitTypeValue(listOf(OperandTypes.CODE_POINT_TYPE), ctx);
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_OF);
			ctx.writer.write(Instruction.UNREACHABLE);
			ctx.writer.write(Instruction.END);
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
		}
		WasmEmitHelper.castI31GetS(ctx);
		makeChar(ctx);
	}

	// A type spelled as OperandTypes spells one -- symbol names and Longs in nested
	// lists -- as the Lisp value emitTypeValue builds.
	private static LispVal listOf(Object type) {
		if (type instanceof List<?> elements) {
			LispVal tail = LispNil.INSTANCE;
			for (int i = elements.size() - 1; i >= 0; i--) {
				tail = new LispCons(listOf(java.util.Objects.requireNonNull(elements.get(i))), tail);
			}
			return tail;
		}
		return type instanceof Long n ? new LispInteger(n) : new LispSymbol((String) type);
	}

	/** {@code (characterp x)}. */
	static void compileCharacterp(LispCons cons, WasmLispCompiler.Ctx ctx) {
		WasmExprCompiler.compileExpr(cons.toList().get(1), ctx);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	/** {@code (char-upcase ch)}. Full-Unicode fold via {@code _char_upcase}. */
	static void compileUpcase(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCaseFold(cons, ctx, WasmLispCompiler.FUNC_CHAR_UPCASE);
	}

	/** {@code (char-downcase ch)}. Full-Unicode fold via {@code _char_downcase}. */
	static void compileDowncase(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCaseFold(cons, ctx, WasmLispCompiler.FUNC_CHAR_DOWNCASE);
	}

	// Pushes the code point, calls the case-fold helper (identity for a non-letter code
	// point) and boxes the returned i32 back into a TYPE_CHAR struct.
	// Character.toUpperCase
	// / toLowerCase always return a SINGLE code point, so the whole char fold stays
	// inside
	// TYPE_CHAR without allocating a string.
	private static void compileCaseFold(LispCons cons, WasmLispCompiler.Ctx ctx, int funcIndex) {
		pushCheckedCode(cons.toList().get(1), ctx, false);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(funcIndex);
		makeChar(ctx);
	}

	/** {@code (alpha-char-p ch)}: full-Unicode letter test via {@code _char_alpha_p}. */
	static void compileAlphaCharP(LispCons cons, WasmLispCompiler.Ctx ctx) {
		pushCheckedCode(cons.toList().get(1), ctx, false);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_ALPHA_P);
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	/**
	 * {@code (lower-case-p ch)}: whether upcasing changes the code point, as the
	 * interpreter's built-in answers.
	 */
	static void compileLowerCaseP(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCaseTest(cons, ctx, WasmLispCompiler.FUNC_CHAR_UPCASE);
	}

	/**
	 * {@code (upper-case-p ch)}: whether downcasing changes the code point, as the
	 * interpreter's built-in answers.
	 */
	static void compileUpperCaseP(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileCaseTest(cons, ctx, WasmLispCompiler.FUNC_CHAR_DOWNCASE);
	}

	// The checked code point against its fold through funcIndex: t when they differ.
	private static void compileCaseTest(LispCons cons, WasmLispCompiler.Ctx ctx, int funcIndex) {
		List<LispVal> args = cons.toList();
		if (args.size() != 2) {
			throw new IllegalArgumentException(((LispSymbol) cons.car()).name() + " expects exactly one argument");
		}
		int t = ctx.allocTemp();
		pushCheckedCode(args.get(1), ctx, false);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(t);
		getI32(ctx, t);
		getI32(ctx, t);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(funcIndex);
		ctx.writer.write(Instruction.I32_NE);
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	private static boolean isRadix(long value) {
		return value >= OperandTypes.RADIX_MIN && value <= OperandTypes.RADIX_MAX;
	}

	/**
	 * A radix that is no fixnum in {@code [2, 36]} -- a non-integer, a bignum -- is
	 * {@code DIGIT-CHAR-P}'s type-error of {@code (INTEGER 2 36)} in EH mode
	 * ({@code _type_err_of}, the operator's register set first); outside it the cast or
	 * the range test traps, as every failed check does there.
	 */
	private static void emitRadixCheck(WasmLispCompiler.Ctx ctx, int slot) {
		if (!WasmEmitHelper.checksConsFields(ctx)) {
			for (int bound : new int[] { OperandTypes.RADIX_MIN, OperandTypes.RADIX_MAX }) {
				getI32(ctx, slot);
				ctx.writer.write(Instruction.I32_CONST);
				ctx.writer.writeSignedLeb128(bound);
				ctx.writer.write(bound == OperandTypes.RADIX_MIN ? Instruction.I32_LT_S : Instruction.I32_GT_S);
				ctx.writer.write(Instruction.IF, 0x40);
				ctx.writer.write(Instruction.UNREACHABLE);
				ctx.writer.write(Instruction.END);
			}
			return;
		}
		ctx.writer.write(Instruction.BLOCK, 0x40);
		ctx.writer.write(Instruction.BLOCK, 0x40);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		ctx.writer.writeHeapType(Type.I31);
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.BR_IF, 0);
		getI32(ctx, slot);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(OperandTypes.RADIX_MIN);
		ctx.writer.write(Instruction.I32_LT_S);
		ctx.writer.write(Instruction.BR_IF, 0);
		getI32(ctx, slot);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(OperandTypes.RADIX_MAX);
		ctx.writer.write(Instruction.I32_GT_S);
		ctx.writer.write(Instruction.BR_IF, 0);
		ctx.writer.write(Instruction.BR, 1);
		ctx.writer.write(Instruction.END);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(WasmOperandTypes.operatorId(ctx));
		ctx.writer.write(Instruction.SET_GLOBAL);
		ctx.writer.writeUnsignedLeb128(ctx.operandOpGlobalIndex);
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		// (INTEGER 2 36)
		WasmEmitHelper.compileUnspelledLiteral(OperandTypes.INTEGER_TYPE, ctx);
		for (int bound : new int[] { OperandTypes.RADIX_MIN, OperandTypes.RADIX_MAX }) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(bound);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		ctx.writer.write(Instruction.REF_NULL);
		ctx.writer.writeHeapType(Type.EQ);
		WasmEmitHelper.emitNewCons(ctx);
		WasmEmitHelper.emitNewCons(ctx);
		WasmEmitHelper.emitNewCons(ctx);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_TYPE_ERR_OF);
		ctx.writer.write(Instruction.UNREACHABLE);
		ctx.writer.write(Instruction.END);
	}

	/** {@code (digit-char-p ch [radix])}. */
	static void compileDigitCharP(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		int c = ctx.allocTemp();
		int r = ctx.allocTemp();
		int d = ctx.allocTemp();
		pushCheckedCode(args.get(1), ctx, false);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(c);
		if (args.size() > 2) {
			WasmExprCompiler.compileExpr(args.get(2), ctx);
		}
		else {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(10);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(r);
		if (args.size() > 2 && !(args.get(2) instanceof LispInteger radix && isRadix(radix.value()))) {
			emitRadixCheck(ctx, r);
		}
		// d = Character.digit(c, 36): the weight of a Unicode digit or letter, or -1
		getI32(ctx, c);
		ctx.writer.write(Instruction.CALL);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_DIGIT);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(d);
		// (d >= 0 && d < radix) ? i31(d) : nil
		getI32(ctx, d);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(0);
		ctx.writer.write(Instruction.I32_GE_S);
		getI32(ctx, d);
		getI32(ctx, r);
		ctx.writer.write(Instruction.I32_LT_S);
		ctx.writer.write(Instruction.I32_AND);
		ctx.writer.write(Instruction.IF);
		ctx.writer.writeRefType(true, Type.EQ);
		getI32(ctx, d);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		ctx.writer.write(Instruction.ELSE);
		ctx.writer.write(Instruction.REF_NULL);
		ctx.writer.writeHeapType(Type.EQ);
		ctx.writer.write(Instruction.END);
	}

	/** {@code (char= ...)}. */
	static void compileEq(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_EQ, false, false);
	}

	/** {@code (char< ...)}. */
	static void compileLt(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_LT_S, false, false);
	}

	/** {@code (char<= ...)}. */
	static void compileLe(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_LE_S, false, false);
	}

	/** {@code (char> ...)}. */
	static void compileGt(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_GT_S, false, false);
	}

	/** {@code (char>= ...)}. */
	static void compileGe(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_GE_S, false, false);
	}

	/** {@code (char/= ...)}: every PAIR of arguments distinct, not just adjacent ones. */
	static void compileNe(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_NE, false, true);
	}

	/** {@code (char-equal ...)}: {@code char=} over the downcased code points. */
	static void compileEqual(LispCons cons, WasmLispCompiler.Ctx ctx) {
		compileChain(cons, ctx, Instruction.I32_EQ, true, false);
	}

	/**
	 * A two-operand character comparison as a raw i32 (0 = false, non-0 = true): both
	 * code points pushed, one compare -- no temp, no i31 box. The value-position compile
	 * boxes this into t/nil; {@link WasmConditionCompiler} tests it directly, which is
	 * why the operands are checked under the comparison's own operator here rather than
	 * the innermost form's.
	 * @param cons the comparison form, exactly two operands
	 * @param ctx the function context
	 * @param cmpOpcode the i32 comparison
	 */
	static void emitPairCompareI32(LispCons cons, WasmLispCompiler.Ctx ctx, int cmpOpcode) {
		List<LispVal> args = cons.toList();
		WasmOperandTypes.withOperator(ctx, ((LispSymbol) cons.car()).name(), () -> {
			pushCheckedCode(args.get(1), ctx, false);
			pushCheckedCode(args.get(2), ctx, false);
		});
		ctx.writer.write(cmpOpcode);
	}

	/**
	 * The i32 comparison a two-operand case-sensitive character comparison names, or -1.
	 * @param name the operator name
	 * @return the opcode, or -1 for any other name
	 */
	static int pairCompareOpcode(String name) {
		return switch (name) {
			case am.ik.rontolisp.LispNames.CHAR_EQ -> Instruction.I32_EQ;
			case am.ik.rontolisp.LispNames.CHAR_LT -> Instruction.I32_LT_S;
			case am.ik.rontolisp.LispNames.CHAR_LE -> Instruction.I32_LE_S;
			case am.ik.rontolisp.LispNames.CHAR_GT -> Instruction.I32_GT_S;
			case am.ik.rontolisp.LispNames.CHAR_GE -> Instruction.I32_GE_S;
			case am.ik.rontolisp.LispNames.CHAR_NE -> Instruction.I32_NE;
			default -> -1;
		};
	}

	// A variadic character comparison: true only when every compared pair -- adjacent
	// ones, or all of them with allPairs -- satisfies cmpOpcode. Every argument is
	// evaluated and checked before any pair is compared, the lone argument of a
	// one-argument call included (.kb/error-handling.md, "One argument is still
	// checked").
	private static void compileChain(LispCons cons, WasmLispCompiler.Ctx ctx, int cmpOpcode, boolean fold,
			boolean allPairs) {
		List<LispVal> args = cons.toList();
		int n = args.size() - 1;
		if (n < 1) {
			throw new IllegalArgumentException(((LispSymbol) cons.car()).name() + " expects at least one argument");
		}
		if (n == 1) {
			pushCheckedCode(args.get(1), ctx, fold);
			ctx.writer.write(Instruction.DROP);
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(1);
			WasmEmitHelper.emitBoolFromI32(ctx);
			return;
		}
		if (n == 2) {
			// The pair, which is nearly every site: both code points on the stack, one
			// compare (the chain below spent eqref temps and an i31 box per operand on
			// it -- 228 sites on the hello-clack Worker).
			pushCheckedCode(args.get(1), ctx, fold);
			pushCheckedCode(args.get(2), ctx, fold);
			ctx.writer.write(cmpOpcode);
			WasmEmitHelper.emitBoolFromI32(ctx);
			return;
		}
		int[] codes = new int[n];
		for (int i = 0; i < n; i++) {
			pushCheckedCode(args.get(i + 1), ctx, fold);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			codes[i] = ctx.allocTemp();
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(codes[i]);
		}
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(1);
		for (int i = 0; i + 1 < n; i++) {
			for (int j = i + 1; j < (allPairs ? n : i + 2); j++) {
				getI32(ctx, codes[i]);
				getI32(ctx, codes[j]);
				ctx.writer.write(cmpOpcode);
				ctx.writer.write(Instruction.I32_AND);
			}
		}
		WasmEmitHelper.emitBoolFromI32(ctx);
	}

	// Pushes the i32 code point of a character built-in's argument -- downcased with
	// fold -- a literal's as the constant it is. In EH mode any other goes through
	// _chr_code under the innermost named operator's id, so a non-character is that
	// operator's CHARACTER type-error rather than the cast's trap; outside it the cast
	// still traps.
	private static void pushCheckedCode(LispVal arg, WasmLispCompiler.Ctx ctx, boolean fold) {
		if (arg instanceof am.ik.rontolisp.LispChar c) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(fold ? Character.toLowerCase(c.codePoint()) : c.codePoint());
			return;
		}
		// (char s i) read for its code: _str_char_ref's answer as it stands, where the
		// form made a character -- an object -- for this operator to take the code out
		// of again. compileChar leaves the code only for the very form asked, so a form
		// that compiles another way (a program's own CHAR) answers its character.
		boolean code = false;
		if (arg instanceof LispCons form && form.car() instanceof LispSymbol head
				&& (LispNames.CHAR.equals(head.name()) || LispNames.SCHAR.equals(head.name()))) {
			LispCons outer = ctx.charCodeLeft;
			ctx.charCodeAsked = form;
			WasmExprCompiler.compileExpr(arg, ctx);
			code = ctx.charCodeLeft == form;
			ctx.charCodeAsked = null;
			ctx.charCodeLeft = outer;
		}
		else {
			WasmExprCompiler.compileExpr(arg, ctx);
		}
		if (code) {
			// the code point is on the stack
		}
		else if (WasmEmitHelper.checksConsFields(ctx)) {
			ctx.writer.write(Instruction.I32_CONST);
			ctx.writer.writeSignedLeb128(WasmOperandTypes.operatorId(ctx));
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHR_CODE);
		}
		else {
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
			ctx.writer.writeUnsignedLeb128(0);
		}
		if (fold) {
			ctx.writer.write(Instruction.CALL);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_DOWNCASE);
		}
	}

	/**
	 * Builds {@code _chr_code(value, id) -> i32}: a character answers its code point at
	 * once; anything else sets the operator register to {@code id} and lands as that
	 * operator's {@code CHARACTER} type-error ({@code _type_err}, which never returns):
	 * {@code local.get 0; block (eqref -> eqref) br_on_cast_fail 0 eqref $char;
	 * struct.get $char 0; return end; local.get 1; global.set $op; <landing>}. A bare
	 * {@code unreachable} outside EH mode, where nothing calls it.
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @return the function body
	 */
	static byte[] buildCodeCheckBody(int operatorGlobal) {
		java.io.ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals: the value and the operator id
		if (operatorGlobal < 0) {
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.BLOCK);
		w.writeSignedLeb128(WasmLispCompiler.TYPE_CALLABLE_BASE);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01); // the operand nullable, the cast not
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ);
		w.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(operatorGlobal);
		WasmOperandTypes.emitLanding(w, OperandTypes.Kind.CHARACTER);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// Boxes the i32 on the stack into a TYPE_CHAR struct.
	static void makeChar(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
	}

	// Reads an i31-boxed i32 temp back onto the stack as a raw i32.
	private static void getI32(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		WasmEmitHelper.castI31GetS(ctx);
	}

}
