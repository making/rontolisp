package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Builds the WASM bytecode for the runtime {@code eval} interpreter and its supporting
 * helpers ({@code _lookup}, {@code _env_lookup}, {@code _apply}).
 *
 * <p>
 * The interpreter is a small tree walker that runs at runtime inside the generated
 * module. It implements a lexical environment: an environment is an association list of
 * bindings, each binding a {@code cons(nameSymbol, value)} cell, with the empty
 * environment being {@code ref.null eq}. Variable references walk the environment
 * comparing the symbol's string-table offset; because the string table deduplicates, a
 * quoted symbol such as {@code 'x} shares its offset with the binding name introduced by
 * {@code let}/{@code
 * lambda}, so lookup is a plain {@code i32} offset comparison.
 *
 * <p>
 * Interpreted closures (created by {@code lambda} at runtime) reuse the compiled closure
 * struct {@code {i32 funcId, (ref null eq) env}} with the sentinel {@code funcId == -1};
 * its {@code env} field holds {@code cons(lambdaTail, capturedEnv)} where
 * {@code lambdaTail = ((params) body...)}. Compiled functions (built-in wrappers and user
 * defuns) are applied through the arity dispatch functions.
 */
final class WasmEvalRuntimeBuilder {

	private WasmEvalRuntimeBuilder() {
	}

	/**
	 * String-table offsets of the symbols treated specially by {@code _eval}, keyed by
	 * symbol name. Built with {@link #builder()} so that each entry is named at the call
	 * site rather than positional.
	 */
	static final class SpecialFormOffsets {

		private final Map<String, Integer> offsets;

		private SpecialFormOffsets(Map<String, Integer> offsets) {
			this.offsets = offsets;
		}

		/**
		 * Returns the string-table offset registered for the given symbol name.
		 * @param symbol the symbol name
		 * @return its string-table offset
		 */
		int of(String symbol) {
			Integer offset = this.offsets.get(symbol);
			if (offset == null) {
				throw new IllegalStateException("No offset registered for special-form symbol: " + symbol);
			}
			return offset;
		}

		static Builder builder() {
			return new Builder();
		}

		static final class Builder {

			private final Map<String, Integer> offsets = new HashMap<>();

			/**
			 * Interns {@code symbol} in the string table and records its offset.
			 * @param stringTable the string table to intern into
			 * @param symbol the symbol name
			 * @return this builder for chaining
			 */
			Builder add(WasmLispCompiler.StringTable stringTable, String symbol) {
				this.offsets.put(symbol, stringTable.addEvaluatorName(symbol).offset());
				return this;
			}

			SpecialFormOffsets build() {
				return new SpecialFormOffsets(Map.copyOf(this.offsets));
			}

		}

	}

	/**
	 * The definitions the arms call where the module carries them, each with the count of
	 * its parameters.
	 */
	static final Map<String, Integer> HOOK_PARAMS = Map.ofEntries(Map.entry(LispNames.EVAL_RUN_TIME_MACRO, 3),
			Map.entry(LispNames.EVAL_EXPANSION, 3), Map.entry(LispNames.EVAL_PLACE_EXPANSION, 3),
			Map.entry(LispNames.EVAL_MACRO_PLACE, 3), Map.entry(LispNames.EVAL_SPECIAL_LET, 1),
			Map.entry(LispNames.EVAL_SPECIAL_LAMBDA, 1), Map.entry(LispNames.EVAL_DEFUN_LAMBDA, 1),
			Map.entry(LispNames.EVAL_MALFORMED, 1), Map.entry(LispNames.EVAL_BINDINGS_P, 1),
			Map.entry(LispNames.EVAL_KEYED_CLAUSES_P, 1), Map.entry(LispNames.EVAL_PAIRS_P, 1),
			Map.entry(LispNames.EVAL_JUDGED_LAMBDA, 1), Map.entry(LispNames.EVAL_DEFINED_NAME, 1),
			Map.entry(LispNames.EVAL_DOTTED, 2), Map.entry(LispNames.EVAL_TAIL, 1),
			Map.entry(LispNames.EVAL_ORDERED_STORE, 2), Map.entry(LispNames.EVAL_SETF_FORM, 3),
			Map.entry(LispNames.EVAL_LOCAL_SETF_FORM, 4), Map.entry(LispNames.EVAL_FUNCTION_NAMED, 1),
			Map.entry(LispNames.EVAL_FUNCTION_NAMED_IN, 2), Map.entry(LispNames.SETF_FUNCTION_SYMBOL_RUNTIME, 1),
			Map.entry(EvalMacroRows.EVAL_STORE_ARMS_POSITION, 0),
			Map.entry(EvalMacroRows.EVAL_STORE_ARMS_COMPOSITION, 0));

	/** The rows that say a form can bind a name some arm then looks for. */
	static final List<String> BINDING_ROWS = List.of(LispNames.EVAL_ROW_FLET, LispNames.EVAL_ROW_LABELS,
			LispNames.EVAL_ROW_MACROLET, LispNames.EVAL_ROW_SYMBOL_MACROLET, LispNames.EVAL_DEFINE_SYMBOL_MACRO);

	/**
	 * What {@code _eval} and {@code _store} reach beyond their own arms.
	 *
	 * @param valueChannel the global of the {@code %mv-spill} channel, or -1 when the
	 * program runs no form through eval or nothing can read it
	 * @param carried the definitions of the run-time macro table and of the runtimes made
	 * beside it the program carries, by name with their function indexes: an arm of a
	 * form only one of them gives a meaning stands where the program has it
	 * @param setfFunctions in a module that makes no symbol at run time, the
	 * {@code (setf name)} functions a {@code defun} can define and the module's code asks
	 * for; null in one that does, whose {@code defun} makes the symbol
	 */
	record EvalHooks(int valueChannel, Map<String, Integer> carried, @Nullable List<SetfFunction> setfFunctions) {

		static final EvalHooks NONE = new EvalHooks(-1, Map.of(), null);

		EvalHooks {
			carried = Map.copyOf(carried);
			setfFunctions = setfFunctions == null ? null : List.copyOf(setfFunctions);
		}

		/** Whether the program carries the definition. */
		boolean carries(String name) {
			return this.carried.containsKey(name);
		}

		/** Whether a form or a place can be one no arm reads, which is then reported. */
		boolean malformed() {
			return carries(LispNames.EVAL_MALFORMED);
		}

		/** Whether {@code flet} or {@code labels} can bind a name. */
		boolean localFunctions() {
			return carries(LispNames.EVAL_ROW_FLET) || carries(LispNames.EVAL_ROW_LABELS);
		}

		/** Whether {@code macrolet} can bind a name. */
		boolean localMacros() {
			return carries(LispNames.EVAL_ROW_MACROLET);
		}

		/** Whether a lexical binding can hold a symbol macro. */
		boolean symbolMacros() {
			return carries(LispNames.EVAL_ROW_SYMBOL_MACROLET);
		}

		/** Whether {@code define-symbol-macro} can define a name. */
		boolean globalSymbolMacros() {
			return carries(LispNames.EVAL_DEFINE_SYMBOL_MACRO);
		}

		/** Calls a carried definition with the values of {@code args}. */
		void emitCall(WasmWriter w, String name, int... args) {
			emitCallDefined(w, java.util.Objects.requireNonNull(this.carried.get(name), name), args);
		}

	}

	/**
	 * A {@code (setf name)} function the module's code names.
	 *
	 * @param name the offset of the name
	 * @param symbol the offset of the symbol the function is stored under
	 * @param length the length of that symbol
	 */
	record SetfFunction(int name, int symbol, int length) {
	}

	/**
	 * Opens an {@code if} entered when the local at {@code valueSlot} holds what a
	 * binding of a symbol macro holds, {@code (mark . expansion)}. The caller closes it
	 * with three {@code end}s.
	 */
	private static void emitOpenSymbolMacro(WasmWriter w, int valueSlot, int markOffset) {
		getLocal(w, valueSlot);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF, 0x40);
		emitCarOf(w, valueSlot);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		emitCarOf(w, valueSlot);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		i32(w, markOffset);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
	}

	/**
	 * Empties the {@code %mv-spill} channel: an arm answers one value after a form it
	 * evaluated for something else published more.
	 */
	private static void emitClearValues(WasmWriter w, int valueChannel) {
		if (valueChannel >= 0) {
			emitNull(w);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(valueChannel);
		}
	}

	/** Calls the compiled function at {@code index}, which closes over nothing. */
	private static void emitCallDefined(WasmWriter w, int index, int... args) {
		emitNull(w);
		for (int arg : args) {
			getLocal(w, arg);
		}
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(index);
	}

	/** Leaves on the stack the atom that ends the list in a slot. */
	private static void emitListEnd(WasmWriter w, EvalHooks hooks, int listSlot, int tmpSlot) {
		if (hooks.carries(LispNames.EVAL_TAIL)) {
			hooks.emitCall(w, LispNames.EVAL_TAIL, listSlot);
			return;
		}
		getLocal(w, listSlot);
		setLocal(w, tmpSlot);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, tmpSlot);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, tmpSlot);
		setLocal(w, tmpSlot);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, tmpSlot);
	}

	/**
	 * Branches to {@code malformed}, a label counted from here, for a form too short for
	 * the arm of its operator, or a {@code function} with a second argument; falls
	 * through for any other.
	 */
	private static void emitMalformedBranches(WasmWriter w, SpecialFormOffsets off, int offSlot, int restSlot,
			int malformed) {
		w.write(Instruction.BLOCK, 0x40); // the form fits
		getLocal(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		for (String operator : EvalMacroRows.ARMS_READING_ONE) {
			emitBranchIfOperator(w, offSlot, off.of(operator), malformed + 2);
		}
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		emitCdrOf(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		for (String operator : EvalMacroRows.ARMS_READING_TWO) {
			emitBranchIfOperator(w, offSlot, off.of(operator), malformed + 2);
		}
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		emitBranchIfOperator(w, offSlot, off.of(LispNames.FUNCTION), malformed + 1);
		w.write(Instruction.END);
	}

	private static void emitBranchIfOperator(WasmWriter w, int offSlot, int offset, int label) {
		getLocal(w, offSlot);
		i32(w, offset);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, label);
	}

	/**
	 * Branches to {@code malformed} where the predicate answers nil for what a slot
	 * holds; emits nothing in a program whose forms are never malformed.
	 */
	private static void emitJudged(WasmWriter w, EvalHooks hooks, String predicate, int slot, int malformed) {
		if (hooks.malformed()) {
			hooks.emitCall(w, predicate, slot);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.BR_IF, malformed);
		}
	}

	/**
	 * Evaluates what the run-time expansion function {@code name} answers for the form in
	 * {@code formSlot}, through the label {@code eval}; falls through where it answers
	 * the form itself.
	 */
	private static void emitExpansionBranch(WasmWriter w, EvalHooks hooks, String name, int opSlot, int formSlot,
			int envSlot, int expansionSlot, int eval) {
		hooks.emitCall(w, name, opSlot, formSlot, envSlot);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(expansionSlot);
		getLocal(w, formSlot);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, expansionSlot);
		w.write(Instruction.BR, eval + 1);
		w.write(Instruction.END);
	}

	/**
	 * Opens an {@code if} entered with the binding of the name at {@code offSlot} in the
	 * alist of the local functions {@code flet} and {@code labels} bound in the
	 * environment, left in {@code tmpSlot}. The caller closes it with two {@code end}s.
	 */
	private static void emitOpenLocalFunction(WasmWriter w, int offSlot, int envSlot, int tmpSlot, int localsOffset) {
		i32(w, localsOffset);
		getLocal(w, envSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, offSlot);
		emitCdrOf(w, tmpSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
	}

	/**
	 * Opens an {@code if} entered with the binding of the name at {@code offSlot} in the
	 * alist of the global symbol macros, left in {@code tmpSlot}. The alist is read
	 * through the mirror: a global's first mirrored store comes here, before the alist's
	 * defvar has run. The caller closes it with two {@code end}s.
	 */
	private static void emitOpenGlobalSymbolMacro(WasmWriter w, int offSlot, int tmpSlot, int macrosOffset) {
		i32(w, macrosOffset);
		emitGetGlobalEnv(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, offSlot);
		emitCdrOf(w, tmpSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
	}

	// === low-level emit helpers ===

	private static void getLocal(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void setLocal(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void refTest(WasmWriter w, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(typeIndex);
	}

	private static void refCast(WasmWriter w, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(typeIndex);
	}

	private static void structGet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	private static void structSet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	/**
	 * Returns what {@code _apply} answers for the operator SYMBOL in {@code opSlot} and
	 * no argument: its namespace probe reports the name undefined (a trap outside EH
	 * mode), before any argument form is evaluated.
	 */
	private static void emitUndefinedOperatorReturn(WasmWriter w, int opSlot) {
		getLocal(w, opSlot);
		emitUndefinedOperatorReturn(w);
	}

	/** The same for the operator on the stack. */
	private static void emitUndefinedOperatorReturn(WasmWriter w) {
		emitNull(w);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
	}

	private static void emitNull(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
	}

	/** Emits {@code (car (ref.cast cons (local.get slot)))} onto the stack. */
	private static void emitCarOf(WasmWriter w, int slot) {
		getLocal(w, slot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
	}

	/**
	 * Pushes what a {@code defun} binds the function to: the name in {@code nameSlot}, or
	 * for a {@code (setf place)} list the symbol such a function is stored under, as
	 * every other lookup of the name spells it. A module that makes no symbol at run time
	 * has only those its code names, and the list itself, which
	 * {@code _set_symbol_function} binds nothing to, stands for a function no code asks
	 * for. Clobbers {@code tmpSlot} and the i32 locals {@code addrSlot} and
	 * {@code lenSlot}.
	 */
	private static void emitDefinedName(WasmWriter w, EvalHooks hooks, int nameSlot, int tmpSlot, int addrSlot,
			int lenSlot) {
		List<SetfFunction> functions = hooks.setfFunctions();
		if (functions != null && functions.isEmpty()) {
			getLocal(w, nameSlot);
			return;
		}
		getLocal(w, nameSlot);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		if (functions == null) {
			emitSetfFunctionSymbol(w, hooks, nameSlot, tmpSlot, addrSlot, lenSlot);
		}
		else {
			emitCdrOf(w, nameSlot);
			setLocal(w, tmpSlot);
			emitCarOf(w, tmpSlot);
			refCast(w, WasmLispCompiler.TYPE_STRING);
			structGet(w, WasmLispCompiler.TYPE_STRING, 0);
			setLocal(w, addrSlot);
			for (SetfFunction function : functions) {
				getLocal(w, addrSlot);
				i32(w, function.name());
				w.write(Instruction.I32_EQ);
				w.write(Instruction.IF, 0x40);
				i32(w, function.symbol());
				i32(w, function.length());
				WasmEmitHelper.emitStrBuildCall(w);
				w.write(Instruction.BR, 1);
				w.write(Instruction.END);
			}
			getLocal(w, nameSlot);
		}
		w.write(Instruction.ELSE);
		getLocal(w, nameSlot);
		w.write(Instruction.END);
	}

	/**
	 * Pushes the symbol the {@code (setf place)} function name in {@code nameSlot} is
	 * stored under: {@code "%setf-"} + the place's spelling, interned -- the
	 * {@code %setf-function-symbol} the compiled code builds
	 * ({@code WasmSymbolApiCompiler.compileSetfFunctionSymbol}). Clobbers {@code tmpSlot}
	 * and the i32 locals {@code addrSlot} and {@code lenSlot}.
	 */
	private static void emitSetfFunctionSymbol(WasmWriter w, EvalHooks hooks, int nameSlot, int tmpSlot, int addrSlot,
			int lenSlot) {
		emitCdrOf(w, nameSlot);
		setLocal(w, tmpSlot);
		if (hooks.carries(LispNames.SETF_FUNCTION_SYMBOL_RUNTIME)) {
			emitCarOf(w, tmpSlot);
			setLocal(w, tmpSlot);
			hooks.emitCall(w, LispNames.SETF_FUNCTION_SYMBOL_RUNTIME, tmpSlot);
			return;
		}
		byte[] prefix = ClosRegistry.SETF_FUNCTION_PREFIX.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, addrSlot);
		// The place's bytes after the prefix's room; len = prefix + place.
		emitCarOf(w, tmpSlot);
		getLocal(w, addrSlot);
		i32(w, prefix.length);
		w.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrToMemCall(w);
		i32(w, prefix.length);
		w.write(Instruction.I32_ADD);
		setLocal(w, lenSlot);
		for (int i = 0; i < prefix.length; i++) {
			getLocal(w, addrSlot);
			i32(w, prefix[i]);
			w.write(Instruction.I32_STORE8, 0x00);
			w.writeUnsignedLeb128(i);
		}
		getLocal(w, addrSlot);
		getLocal(w, lenSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		getLocal(w, lenSlot);
		WasmEmitHelper.emitStrBuildCall(w);
	}

	/** Emits {@code (cdr (ref.cast cons (local.get slot)))} onto the stack. */
	private static void emitCdrOf(WasmWriter w, int slot) {
		getLocal(w, slot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
	}

	/** Emits {@code (eval (car (local.get slot)) (local.get envSlot))} onto the stack. */
	private static void emitEvalCar(WasmWriter w, int slot, int envSlot) {
		emitCarOf(w, slot);
		getLocal(w, envSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
	}

	/** Emits {@code global.get $genv} (the top-level eval environment). */
	private static void emitGetGlobalEnv(WasmWriter w) {
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_ENV);
	}

	/** Emits {@code global.get $fenv} (the runtime function namespace). */
	private static void emitGetGlobalFenv(WasmWriter w) {
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
	}

	/**
	 * Emits code that resolves a function name offset against the function namespace and
	 * returns the function value: a runtime {@code defun} binding in {@code $fenv} first,
	 * then the compiled registry (wrapped as a closure {@code {funcId, null}});
	 * {@code _apply}'s symbol probe reports an undefined name, or a retired one, and
	 * {@link LispNames#EVAL_FUNCTION_NAMED} a string, which no name is. Every path ends
	 * in {@code return}.
	 */
	private static void emitFunctionLookupReturn(WasmWriter w, EvalHooks hooks, int nameSlot, int offSlot, int tmpSlot,
			int numberSlot, IdentitySlots identityHash, int funcrefFuncIndex) {
		w.write(Instruction.BLOCK, 0x40); // the name is undefined
		// runtime defun binding in $fenv?
		emitEnvLookup(w, offSlot, () -> emitGetGlobalFenv(w), tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		// compiled registry?
		getLocal(w, offSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(numberSlot);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, 1);
		getLocal(w, numberSlot);
		if (funcrefFuncIndex >= 0) {
			// The canonical box for the resolved funcId: what eval'd code resolves
			// shares with every compiled site, so an eval'd (eq (symbol-function s)
			// #'f) is t like on the interpreter.
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(funcrefFuncIndex);
		}
		else {
			emitNull(w);
			WasmEmitHelper.emitNewClosure(w, identityHash);
		}
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCdrOf(w, tmpSlot);
		// fmakunbound's tombstone (a nil cell): the name is undefined
		w.write(Instruction.BR_ON_NULL, 0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		if (hooks.carries(LispNames.EVAL_FUNCTION_NAMED)) {
			hooks.emitCall(w, LispNames.EVAL_FUNCTION_NAMED, nameSlot);
			emitUndefinedOperatorReturn(w);
		}
		else {
			emitUndefinedOperatorReturn(w, nameSlot);
		}
	}

	/**
	 * {@link #emitGlobalVariableStore} for the place and value on the operand stack,
	 * which it leaves there: they pass through {@code placeSlot} and {@code valueSlot}.
	 * Nothing when the module carries no accessor.
	 */
	private static void emitGlobalVariableStoreOfPair(WasmWriter w, int globalAccessIndex, int placeSlot, int valueSlot,
			int envSlot) {
		if (globalAccessIndex < 0) {
			return;
		}
		setLocal(w, valueSlot);
		setLocal(w, placeSlot);
		emitGlobalVariableStore(w, globalAccessIndex, placeSlot, valueSlot, envSlot);
		getLocal(w, placeSlot);
		getLocal(w, valueSlot);
	}

	/**
	 * Emits {@code if (place is a symbol && _env_lookup(place, env) == null)
	 * %global-access(place, nil, place, value);} -- the assignment of a variable no
	 * binding of the eval'd code holds reaches the compiled global the name names, as a
	 * compiled {@code setq} does (the module global: the active binding under shallow
	 * binding); the {@code _store} that follows keeps the mirror. The place itself is the
	 * non-nil store flag. Nothing when the module carries no accessor.
	 */
	private static void emitGlobalVariableStore(WasmWriter w, int globalAccessIndex, int placeSlot, int valueSlot,
			int envSlot) {
		if (globalAccessIndex < 0) {
			return;
		}
		getLocal(w, placeSlot);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, placeSlot);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		getLocal(w, envSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		getLocal(w, placeSlot);
		emitNull(w);
		getLocal(w, placeSlot);
		getLocal(w, valueSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(globalAccessIndex);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	// === stubs (emitted when the program does not call eval, to keep indices stable) ===

	/** {@code _lookup} stub: {@code (i32) -> i32}, always -1. */
	static byte[] buildLookupStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		i32(w, -1);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** {@code _env_lookup} stub: {@code (i32, ref) -> ref}, always null. */
	static byte[] buildEnvLookupStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		emitNull(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** {@code _eval} stub: {@code (ref, ref) -> ref}, returns its first argument. */
	static byte[] buildEvalStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		getLocal(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** {@code _apply} stub: {@code (ref, ref) -> ref}, always null. */
	static byte[] buildApplyStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		emitNull(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * {@code _store} stub: {@code (ref, ref, ref) -> ref}, returns its value argument.
	 */
	static byte[] buildStoreStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		getLocal(w, 1);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// === _funcref: funcId -> the canonical function-value box ===

	/**
	 * Builds {@code _funcref}: {@code (i32 funcId) -> (ref null eq)}. Answers the one
	 * closure struct {@code {funcId, null env}} every site naming the definition shares
	 * -- the static {@code (function name)} sites, every computed
	 * {@code (symbol-function x)} / {@code (fdefinition x)} resolution and every eval
	 * runtime registry hit call this.
	 * <p>
	 * The boxes live in one array indexed by funcId, allocated by the first call, so this
	 * body has the same size whatever the program's function count: a per-funcId ladder
	 * over module globals spent ~32 bytes a funcId and was the largest body of the
	 * ci-spec corpus (.kb/wasm-function-body-size.md). A funcId past the array (only a
	 * registry the gate mispredicted can produce one) boxes fresh per call.
	 * @param tableSize the number of funcIds the array covers, from 0
	 * @param tableGlobal the {@code (mut (ref null eq))} = null global holding the array
	 * @param identityHash which objects carry the identity-hash slot
	 * @return the encoded function body
	 */
	static byte[] buildFuncrefBody(int tableSize, int tableGlobal, IdentitySlots identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int FUNC_ID = 0, BOX = 1;
		w.write(1);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		// if (funcId >=u tableSize) return <a fresh box>;
		getLocal(w, FUNC_ID);
		i32(w, tableSize);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		getLocal(w, FUNC_ID);
		emitNull(w);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// if (table == null) table = new array[tableSize];
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(tableGlobal);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		i32(w, tableSize);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(tableGlobal);
		w.write(Instruction.END);
		// box = table[funcId]; if (box == null) box = table[funcId] = new box;
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(tableGlobal);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, FUNC_ID);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(BOX);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(tableGlobal);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, FUNC_ID);
		getLocal(w, FUNC_ID);
		emitNull(w);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(BOX);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.END);
		getLocal(w, BOX);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// === _env_lookup: (offset, env) -> binding cons or null ===

	/**
	 * Builds {@code _env_lookup}: {@code (i32 off, (ref null eq) env) -> (ref null eq)}.
	 * Walks the environment association list and returns the first binding cell
	 * {@code cons(name, value)} whose name symbol has string offset {@code off}, or
	 * {@code null} if the symbol is unbound.
	 * @param evaluates whether the program runs forms through eval, which can bind what
	 * is no symbol: every other environment holds symbols alone
	 * @param specialMark the interned offset of {@link LispNames#EVAL_SPECIAL_MARK},
	 * whose binding ends the walk, or -1 where no eval'd form binds a special
	 * @return the encoded function body
	 */
	static byte[] buildEnvLookupBody(boolean evaluates, int specialMark) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = off (i32), 1 = env (ref); locals: 2 = pair, 3 = name
		w.write(1);
		w.write(2);
		w.writeRefType(true, Type.EQ);

		final int OFF = 0, ENV = 1, PAIR = 2, NAME = 3;

		w.write(Instruction.BLOCK, 0x40); // no binding
		w.write(Instruction.LOOP, 0x40);

		// pair = car(env); name = car(pair)
		getLocal(w, ENV);
		w.write(Instruction.BR_ON_NULL, 1);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		setLocal(w, PAIR);
		emitCarOf(w, PAIR);
		if (evaluates) {
			setLocal(w, NAME);
			getLocal(w, NAME);
			refTest(w, WasmLispCompiler.TYPE_STRING);
			w.write(Instruction.IF, 0x40);
			getLocal(w, NAME);
		}

		// if name is the symbol with offset == off: return pair
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		getLocal(w, OFF);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		if (specialMark >= 0) {
			// The name is special here: no lexical binding of it further out is seen.
			emitCdrOf(w, PAIR);
			setLocal(w, NAME);
			getLocal(w, NAME);
			refTest(w, WasmLispCompiler.TYPE_STRING);
			w.write(Instruction.IF, 0x40);
			getLocal(w, NAME);
			refCast(w, WasmLispCompiler.TYPE_STRING);
			structGet(w, WasmLispCompiler.TYPE_STRING, 0);
			i32(w, specialMark);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.BR_IF, 4);
			w.write(Instruction.END);
		}
		getLocal(w, PAIR);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		if (evaluates) {
			w.write(Instruction.END);
		}

		// env = cdr(env); continue
		emitCdrOf(w, ENV);
		setLocal(w, ENV);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END);

		emitNull(w);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// === _eval: (form, env) -> value ===

	/**
	 * Builds {@code _eval}: {@code ((ref null eq) form, (ref null eq) env) -> (ref null
	 * eq)}, the runtime tree-walking interpreter.
	 *
	 * <p>
	 * Supported: self-evaluating atoms (integers, floats, strings, closures, nil);
	 * variable references resolved against the lexical environment then the global
	 * variable environment (Lisp-2: never the function namespace); the special forms
	 * {@code quote}, {@code if}, {@code progn}, {@code let}, {@code lambda},
	 * {@code defun}, {@code function} ({@code #'}), {@code cond}, {@code and},
	 * {@code or}, {@code when}, {@code unless}, {@code while}, {@code setq},
	 * {@code setf}, {@code eval} (nested) and {@code funcall}; {@code car}/{@code cdr}
	 * compositions such as {@code cadr}; application of any registered function (built-in
	 * wrappers and user defuns) as well as interpreted closures produced by
	 * {@code lambda}; and what the run-time macro table expands
	 * ({@code eval-macros.lisp}).
	 * @param off the string-table offsets of the special-form symbols
	 * @param counts what the arms that check their own argument count report through
	 * @param globalAccessIndex the function index of the shared accessor
	 * ({@code %global-access name default store value}) a special's read and a global's
	 * assignment go through, or -1 when the program runs no form through eval or does not
	 * carry it: a variable then lives in the {@code GLOBAL_ENV} mirror alone, as it
	 * always did
	 * @param fenvForwarders the names only a {@code (setf (symbol-function 'n) ...)}
	 * binds, each registered in {@code off}: their forwarder defun is in no registry, so
	 * a call of one with no {@code $fenv} binding is reported undefined instead of
	 * answering nil
	 * @param identityHash which objects carry the identity-hash slot
	 * @param funcrefFuncIndex the function index of {@code _funcref}, the canonical box a
	 * registry hit answers through, or -1 when this module carries none: then the hit
	 * boxes fresh per resolution, as it always did
	 * @param unbound what a read of an unbound variable throws, or null outside EH mode,
	 * where it traps: nothing could catch it
	 * @param hooks what the arms reach beyond themselves
	 * @return the encoded function body
	 */
	static byte[] buildEvalBody(SpecialFormOffsets off, CountChecks counts, int globalAccessIndex,
			java.util.List<String> fenvForwarders, IdentitySlots identityHash, int funcrefFuncIndex,
			WasmRuntimeBuilder.@Nullable UnboundVariableReport unbound, EvalHooks hooks) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = VAL (form), 1 = ENV
		// ref locals: 2..11, i32 locals: 12..16
		w.write(2);
		w.write(10);
		w.writeRefType(true, Type.EQ);
		w.write(5);
		w.write(Type.I32);

		final int VAL = 0, ENV = 1, REST = 2, TMP = 3, OP = 4, ARGHEAD = 5, ARGTAIL = 6, NEWCELL = 7, ACC = 8, FN = 9,
				BINDCUR = 10, ELEM = 11;
		final int OFF = 12, LEN = 13, ADDR = 14, IDX = 15, CH = 16;
		final int CHANNEL = hooks.valueChannel();

		// What several arms end in stands once, behind the arms: an arm leaves the
		// operands where the exit reads them and branches out of its block. The labels,
		// counted from outside every other block.
		final int NIL = 0; // nil, and no other value
		final int EVAL = 1; // the value of the form on the stack
		final int PROGN = 2; // the values of the last of the forms in REST
		final int APPLY = 3; // FN's of the values of the forms in REST
		final int SELF = 4; // the form
		final int MALFORMED = 5; // the report of a form no arm reads
		if (hooks.malformed()) {
			w.write(Instruction.BLOCK, 0x40);
		}
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.BLOCK, 0x40);

		// A form answers its own values and no older ones: every evaluation starts with
		// the channel empty, the arms that answer one value after evaluating something
		// else empty it again, and a tail form or a call publishes for itself.
		emitClearValues(w, CHANNEL);

		// --- 1. nil is self-evaluating ---
		getLocal(w, VAL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, SELF);

		// --- 2. strings: string literal (self-eval) or symbol (variable reference) ---
		getLocal(w, VAL);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, VAL);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		// A leading quote marks a string literal (self-evaluating); else it is a symbol
		// (variable reference). OFF stays the field-0 id for _env_lookup.
		strByteAt(w, VAL, () -> i32(w, 0));
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(CH);
		i32(w, 0x22);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, SELF + 1);
		// symbol: look up in the lexical environment
		emitEnvLookup(w, OFF, () -> getLocal(w, ENV), TMP);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		// not bound lexically: a special answers its variable (the active binding),
		// never the mirror, which no binding's restore touches; REST holds the miss
		// sentinel, a fresh cons nothing else can hold. Then the global environment.
		// Lisp-2: a bare symbol resolves the variable namespace only, never the
		// function registry.
		if (globalAccessIndex >= 0) {
			emitNull(w);
			emitNull(w);
			WasmEmitHelper.emitNewCons(w, identityHash);
			setLocal(w, REST);
			emitNull(w);
			getLocal(w, VAL);
			getLocal(w, REST);
			emitNull(w);
			emitNull(w);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(globalAccessIndex);
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(TMP);
			getLocal(w, REST);
			w.write(Instruction.REF_EQ);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			getLocal(w, TMP);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
		}
		emitEnvLookup(w, OFF, () -> emitGetGlobalEnv(w), TMP);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		getLocal(w, TMP);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		// A symbol macro's binding answers its expansion, evaluated here.
		if (hooks.symbolMacros()) {
			emitCdrOf(w, TMP);
			setLocal(w, ACC);
			emitOpenSymbolMacro(w, ACC, off.of(LispNames.EVAL_SYMBOL_MACRO));
			emitCdrOf(w, ACC);
			w.write(Instruction.BR, EVAL + 5);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		emitCdrOf(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// t and a keyword are their own value; any other unbound symbol signals the
		// unbound-variable.
		getLocal(w, OFF);
		i32(w, off.of("T"));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, SELF + 1);
		getLocal(w, CH);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, SELF + 1);
		// A global symbol macro: what no variable holds.
		if (hooks.globalSymbolMacros()) {
			emitOpenGlobalSymbolMacro(w, OFF, TMP, off.of(LispNames.EVAL_GLOBAL_SYMBOL_MACROS));
			emitCdrOf(w, TMP);
			w.write(Instruction.BR, EVAL + 3);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		if (unbound != null) {
			unbound.emitThrow(w, VAL, TMP);
		}
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END); // end string-if

		// --- 3. anything but a cons is its own value: a number, a character, an array,
		// a hash table, a stream, a function, an instance ---
		getLocal(w, VAL);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, SELF);

		// --- 4. cons: special form or application ---
		emitCarOf(w, VAL);
		setLocal(w, OP);
		emitCdrOf(w, VAL);
		setLocal(w, REST);
		// A form whose tail is an atom.
		if (hooks.carries(LispNames.EVAL_DOTTED)) {
			emitListEnd(w, hooks, REST, TMP);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			hooks.emitCall(w, LispNames.EVAL_DOTTED, VAL, ENV);
			w.write(Instruction.BR, EVAL + 1);
			w.write(Instruction.END);
		}

		getLocal(w, OP);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, OP);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);

		// From here on a label is one further out, and in an arm's if two.
		final int IN = 1, ARM = 2;
		if (hooks.malformed()) {
			emitMalformedBranches(w, off, OFF, REST, MALFORMED + IN);
		}

		// ---- quote ----
		openSpecial(w, OFF, off.of(LispNames.QUOTE));
		emitCarOf(w, REST);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- if ----
		openSpecial(w, OFF, off.of(LispNames.IF));
		emitEvalCar(w, REST, ENV);
		emitAdvance(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitAdvance(w, REST);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, NIL + ARM + 1);
		w.write(Instruction.END);
		emitCarOf(w, REST);
		w.write(Instruction.BR, EVAL + ARM);
		w.write(Instruction.END);

		// ---- progn ----
		emitBranchIfOperator(w, OFF, off.of(LispNames.PROGN), PROGN + IN);

		// ---- let ----
		openSpecial(w, OFF, off.of(LispNames.LET));
		emitJudged(w, hooks, LispNames.EVAL_BINDINGS_P, REST, MALFORMED + ARM);
		// A name bound or declared special here binds by name: its expansion answers the
		// form that does, nil for any other let.
		if (hooks.carries(LispNames.EVAL_SPECIAL_LET)) {
			hooks.emitCall(w, LispNames.EVAL_SPECIAL_LET, REST);
			w.write(Instruction.BR_ON_NON_NULL, EVAL + ARM);
		}
		emitCarOf(w, REST);
		setLocal(w, BINDCUR);
		emitAdvance(w, REST);
		getLocal(w, ENV);
		setLocal(w, ELEM); // ELEM = newEnv accumulator
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCarOf(w, BINDCUR);
		setLocal(w, ARGHEAD); // name, (name) or (name value)
		emitNull(w);
		setLocal(w, NEWCELL);
		getLocal(w, ARGHEAD);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, ARGHEAD);
		setLocal(w, NEWCELL);
		emitCarOf(w, ARGHEAD);
		setLocal(w, ARGHEAD);
		getLocal(w, NEWCELL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitEvalCar(w, NEWCELL, ENV);
		setLocal(w, NEWCELL);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, ARGHEAD);
		getLocal(w, NEWCELL);
		WasmEmitHelper.emitNewCons(w, identityHash);
		getLocal(w, ELEM);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, ELEM);
		emitAdvance(w, BINDCUR);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, ELEM);
		setLocal(w, ENV);
		emitClearValues(w, CHANNEL);
		w.write(Instruction.BR, PROGN + ARM);
		w.write(Instruction.END);

		// ---- lambda ----
		openSpecial(w, OFF, off.of(LispNames.LAMBDA));
		if (hooks.malformed()) {
			hooks.emitCall(w, LispNames.EVAL_JUDGED_LAMBDA, REST);
			w.write(Instruction.DROP);
		}
		i32(w, -1);
		if (hooks.carries(LispNames.EVAL_SPECIAL_LAMBDA)) {
			hooks.emitCall(w, LispNames.EVAL_SPECIAL_LAMBDA, REST);
		}
		else {
			getLocal(w, REST);
		}
		getLocal(w, ENV);
		WasmEmitHelper.emitNewCons(w, identityHash);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- defun: (defun name (params) body...) builds a closure and installs it
		// into the $fenv function namespace so loaded files can define functions ----
		openSpecial(w, OFF, off.of(LispNames.DEFUN));
		emitCarOf(w, REST); // name symbol
		setLocal(w, ACC);
		if (hooks.malformed()) {
			hooks.emitCall(w, LispNames.EVAL_DEFINED_NAME, ACC);
		}
		else {
			emitDefinedName(w, hooks, ACC, TMP, ADDR, LEN);
		}
		if (hooks.carries(LispNames.EVAL_DEFUN_LAMBDA)) {
			hooks.emitCall(w, LispNames.EVAL_DEFUN_LAMBDA, REST);
		}
		else {
			// lambdaForm = cons("lambda", cdr(REST))
			i32(w, off.of(LispNames.LAMBDA));
			i32(w, 6); // "lambda".length()
			WasmEmitHelper.emitStrBuildCall(w);
			emitCdrOf(w, REST);
			WasmEmitHelper.emitNewCons(w, identityHash);
		}
		// value = eval(lambdaForm, ENV)
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		// install into the function namespace (Lisp-2): $fenv, not $genv
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SET_SYMBOL_FUNCTION);
		w.write(Instruction.DROP);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- function: (function name) / #'name resolves the function namespace;
		// (function (lambda ...)) evaluates to a closure ----
		openSpecial(w, OFF, off.of(LispNames.FUNCTION));
		emitCarOf(w, REST);
		setLocal(w, ACC); // designator (unevaluated)
		getLocal(w, ACC);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, ACC);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		if (hooks.localFunctions()) {
			emitOpenLocalFunction(w, OFF, ENV, TMP, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
			emitCdrOf(w, TMP);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		emitFunctionLookupReturn(w, hooks, ACC, OFF, TMP, ADDR, identityHash, funcrefFuncIndex);
		w.write(Instruction.END);
		if (hooks.localFunctions()) {
			// #'nil of a local function named nil.
			getLocal(w, ACC);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, 0x40);
			i32(w, off.of(LispNames.EVAL_LOCAL_NIL));
			setLocal(w, OFF);
			emitOpenLocalFunction(w, OFF, ENV, TMP, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
			emitCdrOf(w, TMP);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// non-symbol designator (a lambda form): evaluate it, or the form of the function
		// it names
		if (hooks.carries(LispNames.EVAL_FUNCTION_NAMED_IN)) {
			hooks.emitCall(w, LispNames.EVAL_FUNCTION_NAMED_IN, ACC, ENV);
		}
		else if (hooks.carries(LispNames.EVAL_FUNCTION_NAMED)) {
			hooks.emitCall(w, LispNames.EVAL_FUNCTION_NAMED, ACC);
		}
		else {
			getLocal(w, ACC);
		}
		w.write(Instruction.BR, EVAL + ARM);
		w.write(Instruction.END);

		// ---- cond ----
		openSpecial(w, OFF, off.of(LispNames.COND));
		emitJudged(w, hooks, LispNames.EVAL_KEYED_CLAUSES_P, VAL, MALFORMED + ARM);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, NIL + ARM + 1);
		emitCarOf(w, REST);
		setLocal(w, TMP); // clause
		emitEvalCar(w, TMP, ENV);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ACC); // test value
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitAdvance(w, REST);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitCdrOf(w, TMP);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, PROGN + ARM);
		emitClearValues(w, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- and, or: ACC is the last value, t to start an and with; one that is nil in
		// an and and one that is not in an or ends the walk ----
		openEither(w, OFF, off.of(LispNames.AND), off.of(LispNames.OR));
		emitIsOperator(w, OFF, off.of(LispNames.AND));
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(IDX);
		w.write(Instruction.IF, 0x40);
		i32(w, off.of("T"));
		i32(w, 1);
		WasmEmitHelper.emitStrBuildCall(w);
		setLocal(w, ACC);
		w.write(Instruction.END);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitEvalCar(w, REST, ENV);
		setLocal(w, ACC);
		emitAdvance(w, REST);
		getLocal(w, ACC);
		w.write(Instruction.REF_IS_NULL);
		getLocal(w, IDX);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 1);
		// Only the last form passes its values on.
		if (CHANNEL >= 0) {
			getLocal(w, REST);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			emitClearValues(w, CHANNEL);
			w.write(Instruction.END);
		}
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- when, unless ----
		openEither(w, OFF, off.of(LispNames.WHEN), off.of(LispNames.UNLESS));
		emitEvalCar(w, REST, ENV);
		emitAdvance(w, REST);
		// The nil of a test and of an empty body.
		emitClearValues(w, CHANNEL);
		w.write(Instruction.REF_IS_NULL);
		emitIsOperator(w, OFF, off.of(LispNames.WHEN));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, NIL + ARM);
		w.write(Instruction.BR, PROGN + ARM);
		w.write(Instruction.END);

		// ---- while: (while test body...) -> evaluate body while test is non-nil ----
		openSpecial(w, OFF, off.of(LispNames.WHILE));
		w.write(Instruction.LOOP, 0x40);
		emitEvalCar(w, REST, ENV);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, NIL + ARM + 1); // test nil -> exit
		getLocal(w, REST);
		setLocal(w, BINDCUR);
		w.write(Instruction.LOOP, 0x40);
		emitAdvance(w, BINDCUR);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitEvalCar(w, BINDCUR, ENV);
		w.write(Instruction.DROP);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // forms
		w.write(Instruction.END); // tests
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);

		// ---- setq, setf: assign each pair in order via _store ----
		openEither(w, OFF, off.of(LispNames.SETQ), off.of(LispNames.SETF));
		emitJudged(w, hooks, LispNames.EVAL_PAIRS_P, VAL, MALFORMED + ARM);
		if (hooks.carries(LispNames.EVAL_ORDERED_STORE)) {
			hooks.emitCall(w, LispNames.EVAL_ORDERED_STORE, VAL, ENV);
			w.write(Instruction.BR_ON_NON_NULL, EVAL + ARM);
		}
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		// place = car(rest) (a symbol); value = eval(cadr(rest))
		emitCarOf(w, REST);
		emitAdvance(w, REST);
		emitEvalCar(w, REST, ENV);
		emitAdvance(w, REST);
		emitGlobalVariableStoreOfPair(w, globalAccessIndex, TMP, ELEM, ENV);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STORE);
		setLocal(w, ACC);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitClearValues(w, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- eval (nested): evaluate the argument, then evaluate its result ----
		// No wrapper backs eval, so the arm reports a wrong count itself.
		openSpecial(w, OFF, off.of(LispNames.EVAL));
		w.write(Instruction.BLOCK, 0x40); // one argument
		w.write(Instruction.BLOCK, 0x40); // none, or more
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 0);
		emitCdrOf(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		w.write(Instruction.END);
		emitCountReport(w, counts, LispNames.EVAL, REST);
		w.write(Instruction.END);
		emitEvalCar(w, REST, ENV);
		emitNull(w);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.END);

		// ---- funcall: (funcall fn arg...) ----
		// (funcall) goes on to the generic application, whose wrapper reports the count.
		emitIsOperator(w, OFF, off.of(LispNames.FUNCALL));
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		emitEvalCar(w, REST, ENV);
		setLocal(w, FN);
		emitAdvance(w, REST);
		w.write(Instruction.BR, APPLY + ARM);
		w.write(Instruction.END);

		// No other function has an arm: its registered wrapper takes every shape (mapcar
		// over several lists, reduce with :from-end, any count of + and =), reports a
		// wrong count naming the operator and signals the interpreter's type-error on an
		// argument of another type.

		// ---- generic named application ----
		// Lisp-2: the operator resolves in the function namespace only. Variable
		// bindings (lexical or global) never shadow a function. A local function of flet
		// or labels comes before every global one, and a local macro before those: flet
		// and labels take a name they bind out of the macros' alist.
		emitLocalOperatorBranches(w, hooks, off, OFF, ENV, TMP, FN, VAL, identityHash, EVAL + IN, APPLY + IN);
		// A macro written when the program ran, ahead of every global function: what the
		// form expands to, or the form itself.
		if (hooks.carries(LispNames.EVAL_RUN_TIME_MACRO)) {
			emitExpansionBranch(w, hooks, LispNames.EVAL_RUN_TIME_MACRO, OP, VAL, ENV, ACC, EVAL + IN);
		}
		w.write(Instruction.BLOCK, 0x40); // the name is undefined
		// (a) operator defined at runtime via defun (the $fenv function namespace)
		emitEnvLookup(w, OFF, () -> emitGetGlobalFenv(w), TMP);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, TMP);
		// fmakunbound's tombstone (a nil cell): the name is undefined
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(FN);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		w.write(Instruction.BR, APPLY + IN + 2);
		w.write(Instruction.END);
		// A name only (setf (symbol-function 'n) ...) binds, before the setf ran: its
		// forwarder defun is in no registry, and it is undefined until then.
		for (String forwarded : fenvForwarders) {
			emitBranchIfOperator(w, OFF, off.of(forwarded), 0);
		}
		// (b) registered function -> evaluate every argument form, then apply. The count
		// is the spread dispatcher's to judge -- its case measures the list against the
		// callee's lambda list and reports a wrong count naming the operator -- so no
		// argument is dropped or padded here (evaluating exactly the registered arity
		// answered (car 1 2) with a type-error on 1 and (cons 1) with (1)).
		getLocal(w, OFF);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ADDR);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		getLocal(w, ADDR);
		emitNull(w);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		setLocal(w, FN);
		w.write(Instruction.BR, APPLY + IN + 2);
		w.write(Instruction.END);
		// (c) car/cdr composition such as cadr (operator matches c[ad]+r)
		w.write(Instruction.BLOCK, 0x40); // it is none
		emitUnlessCarCdrBranch(w, OP, LEN, IDX, CH, 0);
		emitEvalCar(w, REST, ENV);
		setLocal(w, ACC);
		emitCarCdrs(w, OP, LEN, IDX, ACC, 1);
		emitClearValues(w, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// (d) A built-in macro the run-time table holds: what it expands to, evaluated
		// where the form stands. The table answers the form itself for any other name.
		if (hooks.carries(LispNames.EVAL_EXPANSION)) {
			emitExpansionBranch(w, hooks, LispNames.EVAL_EXPANSION, OP, VAL, ENV, ACC, EVAL + IN + 1);
		}
		w.write(Instruction.END);
		// (e) An operator no namespace answers: _apply's symbol probe reports it by name,
		// before any argument is evaluated.
		emitUndefinedOperatorReturn(w, OP);

		w.write(Instruction.ELSE);
		if (hooks.localMacros() || hooks.localFunctions()) {
			// (nil ...) calls what a form around it named nil, under the key its alist
			// holds it by.
			getLocal(w, OP);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, 0x40);
			i32(w, off.of(LispNames.EVAL_LOCAL_NIL));
			setLocal(w, OFF);
			emitLocalOperatorBranches(w, hooks, off, OFF, ENV, TMP, FN, VAL, identityHash, EVAL + ARM, APPLY + ARM);
			w.write(Instruction.END);
		}
		// operator is not a symbol (e.g. an inline lambda): evaluate it to a function
		getLocal(w, OP);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		setLocal(w, FN);
		w.write(Instruction.BR, APPLY + IN);
		w.write(Instruction.END); // symbol-vs-non-symbol if/else

		w.write(Instruction.END); // NIL
		emitClearValues(w, CHANNEL);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // EVAL
		getLocal(w, ENV);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.END); // PROGN
		emitPrognLoop(w, REST, ENV, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // APPLY
		emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, identityHash);
		// What an argument published is no value of the call.
		emitClearValues(w, CHANNEL);
		getLocal(w, FN);
		getLocal(w, ARGHEAD);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.END); // SELF
		getLocal(w, VAL);
		if (hooks.malformed()) {
			w.write(Instruction.RETURN);
			w.write(Instruction.END); // MALFORMED
			hooks.emitCall(w, LispNames.EVAL_MALFORMED, VAL);
		}
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Branches for an operator a form around the call binds: with the form its macro
	 * answers to {@code eval}, with its function in {@code fnSlot} to {@code apply}.
	 */
	private static void emitLocalOperatorBranches(WasmWriter w, EvalHooks hooks, SpecialFormOffsets off, int offSlot,
			int envSlot, int tmpSlot, int fnSlot, int formSlot, IdentitySlots identityHash, int eval, int apply) {
		if (hooks.localMacros()) {
			emitOpenLocalFunction(w, offSlot, envSlot, tmpSlot, off.of(LispNames.EVAL_LOCAL_MACROS));
			emitCdrOf(w, tmpSlot);
			getLocal(w, formSlot);
			emitNull(w);
			WasmEmitHelper.emitNewCons(w, identityHash);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
			w.write(Instruction.BR, eval + 2);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		if (hooks.localFunctions()) {
			emitOpenLocalFunction(w, offSlot, envSlot, tmpSlot, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
			emitCdrOf(w, tmpSlot);
			setLocal(w, fnSlot);
			w.write(Instruction.BR, apply + 2);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
	}

	/**
	 * The operators whose {@code _eval} arm checks its own argument count: {@code eval},
	 * which no wrapper backs.
	 */
	static final List<String> SELF_COUNTED_OPERATORS = List.of(LispNames.EVAL);

	/**
	 * What the arms that check their own argument count report a wrong one through: the
	 * {@code _arity_chk} index ({@code -1} where the module carries none, and the call
	 * traps in place) and the id each operator's report is named by, which its shape
	 * carries ({@code WasmRuntimeBuilder.emitArityShape}).
	 *
	 * @param arityChkIndex the {@code _arity_chk} function index, or -1
	 * @param named the id per {@link #SELF_COUNTED_OPERATORS} name, or -1 for a report
	 * that names none
	 * @param lateFuncIds {@code Ctx.lateFuncIds}
	 */
	record CountChecks(int arityChkIndex, Map<String, Integer> named, boolean lateFuncIds) {

		CountChecks {
			named = Map.copyOf(named);
		}

		/** Pushes the operator's shape: one argument, or more where it takes them. */
		void emitShape(WasmWriter w, String operator) {
			WasmRuntimeBuilder.emitArityShape(w, 1, !LispNames.EVAL.equals(operator),
					java.util.Objects.requireNonNull(this.named.get(operator), operator), this.lateFuncIds);
		}

	}

	/**
	 * Emits the wrong-count report of {@code operator} over the argument-form list in
	 * {@code restSlot}: {@code _arity_chk} throws the interpreter's program-error (or
	 * traps, where the module throws none), and the {@code unreachable} after it is what
	 * a module without the guard gets.
	 */
	private static void emitCountReport(WasmWriter w, CountChecks counts, String operator, int restSlot) {
		if (counts.arityChkIndex() >= 0) {
			getLocal(w, restSlot);
			counts.emitShape(w, operator);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(counts.arityChkIndex());
			w.write(Instruction.DROP);
		}
		w.write(Instruction.UNREACHABLE);
	}

	/** Pushes whether the operator at {@code offSlot} is the one at {@code target}. */
	private static void emitIsOperator(WasmWriter w, int offSlot, int target) {
		getLocal(w, offSlot);
		i32(w, target);
		w.write(Instruction.I32_EQ);
	}

	/** Opens the {@code if} of a special form's arm. */
	private static void openSpecial(WasmWriter w, int offSlot, int target) {
		emitIsOperator(w, offSlot, target);
		w.write(Instruction.IF, 0x40);
	}

	/** Opens the {@code if} of the arm two special forms share. */
	private static void openEither(WasmWriter w, int offSlot, int target, int other) {
		emitIsOperator(w, offSlot, target);
		emitIsOperator(w, offSlot, other);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
	}

	/** Moves the slot to the cdr of the list it holds. */
	private static void emitAdvance(WasmWriter w, int slot) {
		emitCdrOf(w, slot);
		setLocal(w, slot);
	}

	/**
	 * Looks the name at {@code offSlot} up in the alist {@code env} pushes: the binding,
	 * or null, on the stack and in {@code tmpSlot}.
	 */
	private static void emitEnvLookup(WasmWriter w, int offSlot, Runnable env, int tmpSlot) {
		getLocal(w, offSlot);
		env.run();
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(tmpSlot);
	}

	// Pushes the unsigned content byte arr[idx] of the string value in strValSlot, where
	// pushIdx emits the 0-based array index. Reads go through the GC $str_bytes array
	// (old
	// linear[field0 + idx] == arr[idx]); recomputes the array per call, fine for the rare
	// eval-time symbol-name parsing path.
	private static void strByteAt(WasmWriter w, int strValSlot, Runnable pushIdx) {
		getLocal(w, strValSlot);
		WasmEmitHelper.emitStrBytesArray(w);
		pushIdx.run();
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
	}

	/**
	 * Branches to {@code none} unless the operator in {@code strValSlot} is {@code car},
	 * {@code cdr} or a composition of them ({@code c[ad]+r}, e.g. {@code cadr}), whose
	 * name's length it leaves in {@code lenSlot}. Clobbers the other slots.
	 */
	private static void emitUnlessCarCdrBranch(WasmWriter w, int strValSlot, int lenSlot, int idxSlot, int chSlot,
			int none) {
		getLocal(w, strValSlot);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(lenSlot);
		i32(w, 3);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, none);
		getLocal(w, lenSlot);
		i32(w, 6);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.BR_IF, none);
		strByteAt(w, strValSlot, () -> i32(w, 0));
		i32(w, 'C');
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, none);
		getLocal(w, lenSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		i32(w, 'R');
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, none);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(idxSlot);
		w.write(Instruction.IF, 0x40);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(chSlot);
		i32(w, 'A');
		w.write(Instruction.I32_NE);
		getLocal(w, chSlot);
		i32(w, 'D');
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		w.write(Instruction.BR_IF, none + 2);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Takes the car or the cdr of the value in {@code valueSlot} for each letter of a
	 * {@code c[ad]+r} name, from the last down to the one at {@code first}.
	 */
	private static void emitCarCdrs(WasmWriter w, int strValSlot, int lenSlot, int idxSlot, int valueSlot, int first) {
		getLocal(w, lenSlot);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		i32(w, first);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		i32(w, 'A');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		getLocal(w, valueSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CAR);
		w.write(Instruction.ELSE);
		getLocal(w, valueSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CDR);
		w.write(Instruction.END);
		setLocal(w, valueSlot);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Emits a {@code progn} loop: evaluates each form in the list at {@code restSlot} in
	 * the environment at {@code envSlot}, leaving the last value in {@code accSlot} (nil
	 * for an empty list). Consumes {@code restSlot}.
	 */
	private static void emitPrognLoop(WasmWriter w, int restSlot, int envSlot, int accSlot) {
		emitNull(w);
		setLocal(w, accSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitEvalCar(w, restSlot, envSlot);
		setLocal(w, accSlot);
		emitCdrOf(w, restSlot);
		setLocal(w, restSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
	}

	/**
	 * Emits a loop that evaluates each form in the list at {@code restSlot} (in the
	 * environment at {@code envSlot}) and links the results into a fresh proper list
	 * whose head is left in {@code headSlot}. Consumes {@code restSlot} and clobbers
	 * {@code tailSlot} and {@code cellSlot}.
	 */
	private static void emitBuildArgList(WasmWriter w, int restSlot, int envSlot, int headSlot, int tailSlot,
			int cellSlot, IdentitySlots identityHash) {
		// The list grows behind a cell of its own.
		emitNull(w);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, identityHash);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(headSlot);
		setLocal(w, tailSlot);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, tailSlot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		emitEvalCar(w, restSlot, envSlot);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, identityHash);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(cellSlot);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		getLocal(w, cellSlot);
		setLocal(w, tailSlot);
		emitAdvance(w, restSlot);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitAdvance(w, headSlot);
	}

	// === _apply: (fn, argList) -> value ===

	/**
	 * Builds {@code _apply}:
	 * {@code ((ref null eq) fn, (ref null eq) argList) -> (ref null
	 * eq)}. {@code argList} is a proper list of already-evaluated argument values.
	 * Interpreted closures (sentinel {@code funcId == -1}) bind their parameters to the
	 * arguments over their captured environment and evaluate their body. Everything else
	 * is the spread dispatcher's: a compiled closure, and a value it resolves or reports
	 * -- a symbol, a funcallable instance --, which comes back here where it stands for
	 * an interpreted one.
	 * @param usesEval whether the {@code _eval} interpreter exists (and with it the
	 * interpreted-closure arm)
	 * @param arityChkIndex the {@code _arity_chk} function index an interpreted closure's
	 * wrong count is reported (or trapped) through, or -1 where the module carries none
	 * @param lambdaListKeywordOffsets the string-table offsets of the names in
	 * {@code lambda-list-keywords}, a parameter the closure's count check must recognize
	 * @param identityHash which objects carry the identity-hash slot
	 * @return the encoded function body
	 */
	static byte[] buildApplyBody(boolean usesEval, int arityChkIndex, List<Integer> lambdaListKeywordOffsets,
			IdentitySlots identityHash, int valueChannel) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = FN, 1 = ARGLIST
		final int FN = 0, ARGLIST = 1;
		if (!usesEval) {
			// Only _eval creates an interpreted closure.
			w.write(0);
			emitSpreadDispatch(w, FN, ARGLIST);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		// ref locals: 2..8 (PARAMS, NEWENV, BODY, PAIR, TMP, ARGCUR, ARG0)
		// i32 local: 9 (LEN)
		w.write(2);
		w.write(7);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.write(Type.I32);

		final int PARAMS = 2, NEWENV = 3, BODY = 4, PAIR = 5, TMP = 6, ARGCUR = 7, ARG0 = 8;
		final int LEN = 9;

		// interpreted closure?
		getLocal(w, FN);
		refTest(w, WasmLispCompiler.TYPE_CLOSURE);
		w.write(Instruction.IF, 0x40);
		getLocal(w, FN);
		refCast(w, WasmLispCompiler.TYPE_CLOSURE);
		structGet(w, WasmLispCompiler.TYPE_CLOSURE, 0);
		i32(w, -1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		// envField = fn.env = cons(lambdaTail, capturedEnv)
		getLocal(w, FN);
		refCast(w, WasmLispCompiler.TYPE_CLOSURE);
		structGet(w, WasmLispCompiler.TYPE_CLOSURE, 1);
		setLocal(w, TMP);
		emitCarOf(w, TMP);
		setLocal(w, PAIR); // lambdaTail = ((params) body...)
		emitCdrOf(w, TMP);
		setLocal(w, NEWENV); // capturedEnv
		emitCarOf(w, PAIR);
		setLocal(w, PARAMS); // (params)
		emitCdrOf(w, PAIR);
		setLocal(w, BODY); // (body...)
		if (arityChkIndex >= 0) {
			emitClosureArityCheck(w, PARAMS, ARGLIST, ARGCUR, ARG0, LEN, arityChkIndex, lambdaListKeywordOffsets);
		}
		// bind params to args
		getLocal(w, ARGLIST);
		setLocal(w, ARGCUR);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, PARAMS);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		// pval = argcur null ? null : car(argcur)
		emitArgcurHeadOrNull(w, ARGCUR, true);
		setLocal(w, TMP);
		// pair = cons(car(params), pval)
		emitCarOf(w, PARAMS);
		getLocal(w, TMP);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, PAIR);
		// newEnv = cons(pair, newEnv)
		getLocal(w, PAIR);
		getLocal(w, NEWENV);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, NEWENV);
		// params = cdr(params); argcur = argcur null ? null : cdr(argcur)
		emitCdrOf(w, PARAMS);
		setLocal(w, PARAMS);
		emitArgcurHeadOrNull(w, ARGCUR, false);
		setLocal(w, ARGCUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// evaluate body as progn in newEnv
		emitClearValues(w, valueChannel);
		emitPrognLoop(w, BODY, NEWENV, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // if interpreted
		w.write(Instruction.END); // if closure

		// Any other value, any argument count: the SPREAD dispatcher takes the list whole
		// and each case reads its target's required parameters out of it, handing a
		// variadic target the remaining tail; its _arity_chk judges the count and the
		// list's properness. (The per-arity dispatchers cannot serve apply -- they take
		// one WASM parameter per Lisp argument, so they stop at MAX_CALLABLE_ARITY.) A
		// tail call, like every dispatch: an (apply f ...) in tail position whose target
		// applies again otherwise leaves one _apply frame per round.
		emitSpreadDispatch(w, FN, ARGLIST);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Emits the wrong-count check of an interpreted closure: {@code _arity_chk(argList,
	 * 2 * params)}, reported as {@code Function expects N argument(s), got M} like any
	 * anonymous callee. A lambda list with a lambda-list keyword has no count checked:
	 * the runtime {@code lambda} binds such a list positionally (a documented
	 * limitation), so its parameter count is no count the call has to match. Its list is
	 * still walked with the shape {@code (0, variadic)}, which only an {@code apply}'s
	 * improper last argument can fail. Clobbers the cursor, element and count locals.
	 */
	private static void emitClosureArityCheck(WasmWriter w, int paramsSlot, int argListSlot, int cursorSlot,
			int elemSlot, int countSlot, int arityChkIndex, List<Integer> lambdaListKeywordOffsets) {
		i32(w, 0);
		setLocal(w, countSlot);
		getLocal(w, paramsSlot);
		setLocal(w, cursorSlot);
		w.write(Instruction.BLOCK, 0x40); // check
		w.write(Instruction.BLOCK, 0x40); // unchecked
		w.write(Instruction.BLOCK, 0x40); // counted
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, cursorSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitCarOf(w, cursorSlot);
		setLocal(w, elemSlot);
		getLocal(w, elemSlot);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		for (int keywordOffset : lambdaListKeywordOffsets) {
			getLocal(w, elemSlot);
			refCast(w, WasmLispCompiler.TYPE_STRING);
			structGet(w, WasmLispCompiler.TYPE_STRING, 0);
			i32(w, keywordOffset);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.BR_IF, 3); // if, loop, counted -> unchecked
		}
		w.write(Instruction.END);
		getLocal(w, countSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, countSlot);
		emitCdrOf(w, cursorSlot);
		setLocal(w, cursorSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // counted
		getLocal(w, countSlot);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		setLocal(w, countSlot);
		w.write(Instruction.BR, 1); // check
		w.write(Instruction.END); // unchecked
		i32(w, 1);
		setLocal(w, countSlot);
		w.write(Instruction.END); // check
		getLocal(w, argListSlot);
		getLocal(w, countSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(arityChkIndex);
		w.write(Instruction.DROP);
	}

	/**
	 * Emits {@code return _dispatch_spread(fn, argList)} as a tail call: an {@code apply}
	 * in tail position then runs in constant stack all the way to the target.
	 */
	private static void emitSpreadDispatch(WasmWriter w, int fnSlot, int argListSlot) {
		getLocal(w, fnSlot);
		getLocal(w, argListSlot);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_SPREAD);
	}

	/**
	 * Emits {@code argcur == null ? null : car(argcur)} (when {@code head} is true) or
	 * {@code argcur == null ? null : cdr(argcur)} (when false), leaving one
	 * {@code (ref null eq)} on the stack.
	 */
	private static void emitArgcurHeadOrNull(WasmWriter w, int argcurSlot, boolean head) {
		getLocal(w, argcurSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		emitNull(w);
		w.write(Instruction.ELSE);
		if (head) {
			emitCarOf(w, argcurSlot);
		}
		else {
			emitCdrOf(w, argcurSlot);
		}
		w.write(Instruction.END);
	}

	// === _store: (place, value, env) -> value ===

	/**
	 * Builds {@code _store} for a module that never runs {@code _eval}: its place is a
	 * variable's name, which no symbol macro is bound to.
	 * @param identityHash which objects carry the identity-hash slot
	 * @return the encoded function body
	 */
	static byte[] buildVariableStoreBody(IdentitySlots identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: 0 = PLACE, 1 = VALUE, 2 = ENV
		final int PLACE = 0, VALUE = 1;
		w.write(0);
		w.write(Instruction.BLOCK, 0x40); // the variable has no binding
		getLocal(w, PLACE);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		emitGetGlobalEnv(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		w.write(Instruction.BR_ON_NULL, 0);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, VALUE);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		getLocal(w, VALUE);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitBindGlobal(w, PLACE, VALUE, identityHash);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/** Prepends a binding to the global environment and returns the value. */
	private static void emitBindGlobal(WasmWriter w, int placeSlot, int valueSlot, IdentitySlots identityHash) {
		getLocal(w, placeSlot);
		getLocal(w, valueSlot);
		WasmEmitHelper.emitNewCons(w, identityHash);
		emitGetGlobalEnv(w);
		WasmEmitHelper.emitNewCons(w, identityHash);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_ENV);
		getLocal(w, valueSlot);
		w.write(Instruction.RETURN);
	}

	/**
	 * Builds {@code _store}:
	 * {@code ((ref null eq) place, (ref null eq) value, (ref null eq)
	 * env) -> (ref null eq)}, the assignment primitive of {@code setq} and {@code setf}.
	 *
	 * <p>
	 * For a symbol place it mutates the lexical or global binding (creating a global
	 * binding if none exists). For an accessor place it mutates the appropriate cons
	 * cell: {@code (car x)}/{@code (first x)} and the {@code c[ad]+r} compositions set
	 * the car/cdr of the resolved target; {@code (cdr x)} sets the cdr; {@code (nth n x)}
	 * and {@code (second/third/fourth x)} walk the list with {@code _nthcdr} and set the
	 * car. The cons reads and the store check their target, reporting the interpreter's
	 * type-errors in EH mode. Unsupported places are a no-op. Always returns
	 * {@code value}.
	 * @param off the string-table offsets of the accessor symbols
	 * @param operatorGlobal the operator register, or -1 outside EH mode
	 * @param operatorIds the operator table's rows, by name
	 * @return the encoded function body
	 */
	static byte[] buildStoreBody(SpecialFormOffsets off, IdentitySlots identityHash, EvalHooks hooks,
			int operatorGlobal, Map<String, Integer> operatorIds) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = PLACE, 1 = VALUE, 2 = ENV
		// ref locals: 3..5, i32 locals: 6..10
		w.write(2);
		w.write(3);
		w.writeRefType(true, Type.EQ);
		w.write(5);
		w.write(Type.I32);

		final int PLACE = 0, VALUE = 1, ENV = 2, OP = 3, ARGS = 4, TARGET = 5;
		final int OFF = 6, LEN = 7, IDX = 8, FIELD = 9, CH = 10;

		// Where the arms branch to, counted from outside every other block.
		final int STORE = 0; // the car or the cdr (FIELD) of the cons in TARGET
		final int EVAL = 1; // the value of the storing form on the stack
		final int NO_PLACE = 2; // the value stored nowhere, or the report of it
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.BLOCK, 0x40);

		// --- symbol place: variable assignment ---
		getLocal(w, PLACE);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, PLACE);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		if (hooks.malformed()) {
			emitBranchIfOperator(w, OFF, off.of("T"), NO_PLACE + 1);
		}
		// lexical binding?
		emitEnvLookup(w, OFF, () -> getLocal(w, ENV), TARGET);
		// A symbol macro's binding assigns its expansion, a place like any other.
		if (hooks.symbolMacros()) {
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			emitCdrOf(w, TARGET);
			setLocal(w, ARGS);
			emitOpenSymbolMacro(w, ARGS, off.of(LispNames.EVAL_SYMBOL_MACRO));
			emitStoreExpansionReturn(w, ARGS, VALUE, ENV);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
			getLocal(w, TARGET);
		}
		// global binding?
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitEnvLookup(w, OFF, () -> emitGetGlobalEnv(w), TARGET);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		getLocal(w, TARGET);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		setLocal(w, FIELD);
		w.write(Instruction.BR, STORE + 2);
		w.write(Instruction.END);
		// A global symbol macro: what no variable holds.
		if (hooks.globalSymbolMacros()) {
			emitOpenGlobalSymbolMacro(w, OFF, ARGS, off.of(LispNames.EVAL_GLOBAL_SYMBOL_MACROS));
			emitStoreExpansionReturn(w, ARGS, VALUE, ENV);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// not bound anywhere: prepend a new binding to the global environment
		emitBindGlobal(w, PLACE, VALUE, identityHash);
		w.write(Instruction.END); // end symbol-if

		// --- accessor place: (op arg...) ---
		getLocal(w, PLACE);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, NO_PLACE);
		emitCarOf(w, PLACE);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(OP);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, NO_PLACE);
		getLocal(w, OP);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		emitCdrOf(w, PLACE);
		setLocal(w, ARGS);

		boolean positionArms = hooks.carries(EvalMacroRows.EVAL_STORE_ARMS_POSITION);
		boolean compositionArms = hooks.carries(EvalMacroRows.EVAL_STORE_ARMS_COMPOSITION);
		// nth and first ... tenth: the target is _nthcdr of the count and the argument,
		// a fixed accessor's count a constant; its walk reports NTHCDR's type-error.
		if (positionArms) {
			w.write(Instruction.BLOCK, 0x40); // none of them
			for (int i = 0; i < POSITIONS.size(); i++) {
				emitIsOperator(w, OFF, off.of(POSITIONS.get(i)));
				w.write(Instruction.IF, 0x40);
				if (i > 0) {
					i32(w, i);
					w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
				}
				emitEvalCar(w, ARGS, ENV);
				if (i > 0) {
					w.write(Instruction.CALL);
					w.writeUnsignedLeb128(WasmLispCompiler.FUNC_NTHCDR);
				}
				setLocal(w, TARGET);
				i32(w, 0);
				setLocal(w, FIELD);
				w.write(Instruction.BR, STORE + 2);
				w.write(Instruction.END);
			}
			openSpecial(w, OFF, off.of(LispNames.NTH));
			emitEvalCar(w, ARGS, ENV);
			emitAdvance(w, ARGS);
			emitEvalCar(w, ARGS, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_NTHCDR);
			setLocal(w, TARGET);
			i32(w, 0);
			setLocal(w, FIELD);
			w.write(Instruction.BR, STORE + 2);
			w.write(Instruction.END);
			w.write(Instruction.END); // dispatch block
		}

		// car/cdr and c[ad]+r compositions: the inner car/cdr calls report CAR's and
		// CDR's type-errors.
		if (compositionArms) {
			w.write(Instruction.BLOCK, 0x40); // it is none
			emitUnlessCarCdrBranch(w, OP, LEN, IDX, CH, 0);
			emitEvalCar(w, ARGS, ENV);
			setLocal(w, TARGET);
			emitCarCdrs(w, OP, LEN, IDX, TARGET, 2);
			strByteAt(w, OP, () -> i32(w, 1));
			i32(w, 'D');
			w.write(Instruction.I32_EQ);
			setLocal(w, FIELD);
			w.write(Instruction.BR, STORE + 1);
			w.write(Instruction.END);
		}

		// A place with no arm above: the run-time expansion, when the program spelled one
		// a form can reach, answers the form that stores it; then the expansion of a
		// macro call, and the place's (setf name) function, when the program defines one.
		if (hooks.carries(LispNames.EVAL_PLACE_EXPANSION)) {
			hooks.emitCall(w, LispNames.EVAL_PLACE_EXPANSION, OP, ARGS, VALUE);
			w.write(Instruction.BR_ON_NON_NULL, EVAL);
		}
		if (hooks.carries(LispNames.EVAL_MACRO_PLACE)) {
			hooks.emitCall(w, LispNames.EVAL_MACRO_PLACE, PLACE, VALUE, ENV);
			w.write(Instruction.BR_ON_NON_NULL, EVAL);
		}
		if (hooks.carries(LispNames.EVAL_LOCAL_SETF_FORM)) {
			hooks.emitCall(w, LispNames.EVAL_LOCAL_SETF_FORM, OP, ARGS, VALUE, ENV);
			w.write(Instruction.BR_ON_NON_NULL, EVAL);
		}
		else if (hooks.carries(LispNames.EVAL_SETF_FORM)) {
			hooks.emitCall(w, LispNames.EVAL_SETF_FORM, OP, ARGS, VALUE);
			w.write(Instruction.BR_ON_NON_NULL, EVAL);
		}
		getLocal(w, VALUE);
		w.write(Instruction.RETURN);

		w.write(Instruction.END); // STORE
		boolean anyArms = positionArms || compositionArms;
		if (anyArms) {
			getLocal(w, TARGET);
			refTest(w, WasmLispCompiler.TYPE_CONS);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			if (operatorGlobal >= 0) {
				Integer rplaca = operatorIds.get(LispNames.RPLACA);
				Integer rplacd = operatorIds.get(LispNames.RPLACD);
				getLocal(w, FIELD);
				w.write(Instruction.IF, 0x40);
				getLocal(w, TARGET);
				WasmEmitHelper.emitListTypeError(w, operatorGlobal, rplacd != null ? rplacd : 0);
				w.write(Instruction.ELSE);
				getLocal(w, TARGET);
				WasmEmitHelper.emitListTypeError(w, operatorGlobal, rplaca != null ? rplaca : 0);
				w.write(Instruction.END);
			}
			else {
				w.write(Instruction.UNREACHABLE);
			}
			w.write(Instruction.END);
		}
		getLocal(w, FIELD);
		w.write(Instruction.IF, 0x40);
		getLocal(w, TARGET);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, VALUE);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.ELSE);
		getLocal(w, TARGET);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, VALUE);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.END);
		getLocal(w, VALUE);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // EVAL
		getLocal(w, ENV);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.END); // NO_PLACE
		if (hooks.malformed()) {
			hooks.emitCall(w, LispNames.EVAL_MALFORMED, PLACE);
		}
		else {
			getLocal(w, VALUE);
		}
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/** The accessors of an element at a fixed place, from the first. */
	private static final List<String> POSITIONS = List.of(LispNames.FIRST, LispNames.SECOND, LispNames.THIRD,
			LispNames.FOURTH, LispNames.FIFTH, LispNames.SIXTH, LispNames.SEVENTH, LispNames.EIGHTH, LispNames.NINTH,
			LispNames.TENTH);

	/** Stores in the place that is the cdr of a symbol macro's binding. */
	private static void emitStoreExpansionReturn(WasmWriter w, int bindingSlot, int valueSlot, int envSlot) {
		emitCdrOf(w, bindingSlot);
		getLocal(w, valueSlot);
		getLocal(w, envSlot);
		w.write(Instruction.RETURN_CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STORE);
	}

}
