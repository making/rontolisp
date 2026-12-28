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
	 * What {@code _eval} and {@code _store} reach beyond their own arms.
	 *
	 * @param valueChannel the global of the {@code %mv-spill} channel, or -1 when the
	 * program runs no form through eval or nothing can read it
	 * @param runTimeMacros whether the program can write a macro function when it runs
	 * @param expansion whether the module carries the run-time macro table's dispatch
	 * @param placeExpansion whether it carries the dispatch over the places
	 * {@code _store} has no arm for
	 * @param macroPlaces whether an eval'd assignment can name a macro call as its place
	 * @param specialLet whether an eval'd {@code let} asks if it binds a special
	 * @param specialLambda whether an eval'd {@code lambda} asks if a parameter is one
	 * @param defunLambda whether an eval'd {@code defun} asks for its function's lambda
	 * expression
	 * @param malformed whether a form or a place can be one no arm reads, which is then
	 * reported ({@link LispNames#EVAL_MALFORMED})
	 * @param dotted the function index of {@link LispNames#EVAL_DOTTED}, -1 where no form
	 * can be a dotted list
	 * @param listEnd the function index of {@link LispNames#EVAL_TAIL}, -1 where the
	 * program carries none
	 * @param orderedStores whether a {@code setf} asks for the form that evaluates its
	 * place's arguments first ({@link LispNames#EVAL_ORDERED_STORE})
	 * @param localFunctions whether {@code flet} or {@code labels} can bind a name
	 * @param localMacros whether {@code macrolet} can bind a name
	 * @param symbolMacros whether a lexical binding can hold a symbol macro
	 * @param globalSymbolMacros whether {@code define-symbol-macro} can define a name
	 * @param setfForms whether the module carries the dispatch over the program's
	 * {@code (setf name)} functions
	 * @param namesFunctions whether a {@code function} asks for the form of what it names
	 * ({@link LispNames#EVAL_FUNCTION_NAMED})
	 * @param localSetf whether a form can bind a local {@code (setf name)} function
	 * @param dispatched the built-ins the program defines a method on
	 * ({@code ShadowedBuiltins.runTimeNames}): a call of one reaches the registry, past
	 * any arm of its name
	 */
	record EvalHooks(int valueChannel, boolean runTimeMacros, boolean expansion, boolean placeExpansion,
			boolean macroPlaces, boolean specialLet, boolean specialLambda, boolean defunLambda, boolean malformed,
			int dotted, int listEnd, boolean orderedStores, boolean localFunctions, boolean localMacros,
			boolean symbolMacros, boolean globalSymbolMacros, boolean setfForms, boolean namesFunctions,
			boolean localSetf, java.util.Set<String> dispatched) {

		static final EvalHooks NONE = new EvalHooks(-1, false, false, false, false, false, false, false, false, -1, -1,
				false, false, false, false, false, false, false, false, java.util.Set.of());

		/**
		 * What the arm answering {@code op} without asking the registry compares the
		 * operator with: its offset, or -1, no offset at all, where the program defines a
		 * method on it.
		 */
		int armOffset(SpecialFormOffsets off, String op) {
			return this.dispatched.contains(op) ? -1 : off.of(op);
		}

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

	/**
	 * Calls the compiled function named by the string-table offset through the registry,
	 * as a form of the program would, with the values of {@code args}; its answer is left
	 * on the stack.
	 */
	private static void emitCallRegistered(WasmWriter w, int nameOffset, boolean identityHash, int... args) {
		i32(w, nameOffset);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		emitNull(w);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		for (int arg : args) {
			getLocal(w, arg);
		}
		emitNull(w);
		for (int i = 0; i < args.length; i++) {
			WasmEmitHelper.emitNewCons(w, identityHash);
		}
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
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
		if (hooks.listEnd() >= 0) {
			emitCallDefined(w, hooks.listEnd(), listSlot);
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
	 * Returns the value of what {@link LispNames#EVAL_DOTTED} answers for a form whose
	 * tail is an atom; falls through for any other and in a program whose forms are never
	 * one.
	 */
	private static void emitDottedReturn(WasmWriter w, EvalHooks hooks, int formSlot, int envSlot, int restSlot,
			int tmpSlot) {
		if (hooks.dotted() < 0) {
			return;
		}
		emitListEnd(w, hooks, restSlot, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCallDefined(w, hooks.dotted(), formSlot, envSlot);
		getLocal(w, envSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/**
	 * Returns what {@link LispNames#EVAL_MALFORMED} answers for a form too short for the
	 * arm of its operator, or a {@code function} with a second argument; falls through
	 * for any other.
	 */
	private static void emitMalformedReturn(WasmWriter w, SpecialFormOffsets off, boolean identityHash, int formSlot,
			int offSlot, int restSlot) {
		w.write(Instruction.BLOCK, 0x40); // the form fits
		w.write(Instruction.BLOCK, 0x40); // it does not
		getLocal(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		for (String operator : EvalMacroRows.ARMS_READING_ONE) {
			emitBranchIfOperator(w, offSlot, off.of(operator), 1);
		}
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		emitCdrOf(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		for (String operator : EvalMacroRows.ARMS_READING_TWO) {
			emitBranchIfOperator(w, offSlot, off.of(operator), 1);
		}
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		emitBranchIfOperator(w, offSlot, off.of(LispNames.FUNCTION), 0);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		emitCallRegistered(w, off.of(LispNames.EVAL_MALFORMED), identityHash, formSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	private static void emitBranchIfOperator(WasmWriter w, int offSlot, int offset, int depth) {
		getLocal(w, offSlot);
		i32(w, offset);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, depth);
	}

	/**
	 * Returns what {@link LispNames#EVAL_MALFORMED} answers for a form that binds or
	 * assigns what a slot holds, where that is no variable.
	 */
	private static void emitNoVariableReturn(WasmWriter w, SpecialFormOffsets off, boolean identityHash, int formSlot,
			int nameSlot) {
		w.write(Instruction.BLOCK, 0x40); // it is one
		w.write(Instruction.BLOCK, 0x40); // it is none
		getLocal(w, nameSlot);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		getLocal(w, nameSlot);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		i32(w, off.of("T"));
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 1);
		w.write(Instruction.END);
		emitCallRegistered(w, off.of(LispNames.EVAL_MALFORMED), identityHash, formSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/**
	 * Returns what {@link LispNames#EVAL_MALFORMED} answers for a form where a slot that
	 * has to hold a cons does not; falls through in a program whose forms never are one.
	 */
	private static void emitNoConsReturn(WasmWriter w, SpecialFormOffsets off, EvalHooks hooks, boolean identityHash,
			int formSlot, int slot) {
		if (!hooks.malformed()) {
			return;
		}
		getLocal(w, slot);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCallRegistered(w, off.of(LispNames.EVAL_MALFORMED), identityHash, formSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/**
	 * {@link #emitNoConsReturn} for a slot that has to hold a proper list that is not
	 * empty: a clause, or what follows a name in its binding.
	 */
	private static void emitNoClauseReturn(WasmWriter w, SpecialFormOffsets off, EvalHooks hooks, boolean identityHash,
			int formSlot, int slot, int tmpSlot) {
		if (!hooks.malformed()) {
			return;
		}
		// Nil is no clause, and what ends in anything else none either.
		getLocal(w, slot);
		w.write(Instruction.REF_IS_NULL);
		emitListEnd(w, hooks, slot, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		emitCallRegistered(w, off.of(LispNames.EVAL_MALFORMED), identityHash, formSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/** Returns the value stored nowhere, or signals where the program reports it. */
	private static void emitNoPlaceReturn(WasmWriter w, SpecialFormOffsets off, EvalHooks hooks, boolean identityHash,
			int placeSlot, int valueSlot) {
		if (hooks.malformed()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_MALFORMED), identityHash, placeSlot);
		}
		else {
			getLocal(w, valueSlot);
		}
		w.write(Instruction.RETURN);
	}

	/**
	 * Returns the value of the storing form the run-time function named by the
	 * string-table offset answers for a place {@code _store} resolved no target of; falls
	 * through where it answers nil.
	 */
	private static void emitStoreFormReturn(WasmWriter w, int nameOffset, boolean identityHash, int fieldSlot,
			int envSlot, int formSlot, int... argSlots) {
		getLocal(w, fieldSlot);
		i32(w, -1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		emitCallRegistered(w, nameOffset, identityHash, argSlots);
		setLocal(w, formSlot);
		getLocal(w, formSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, formSlot);
		getLocal(w, envSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Returns the value of what the run-time expansion function named by the string-table
	 * offset answers for the form in {@code formSlot}, evaluated in its environment;
	 * falls through where it answers the form itself.
	 */
	private static void emitExpansionReturn(WasmWriter w, int nameOffset, boolean identityHash, int opSlot,
			int formSlot, int envSlot, int expansionSlot) {
		emitCallRegistered(w, nameOffset, identityHash, opSlot, formSlot, envSlot);
		setLocal(w, expansionSlot);
		getLocal(w, expansionSlot);
		getLocal(w, formSlot);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, expansionSlot);
		getLocal(w, envSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.RETURN);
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

	private static void structNew(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(type);
	}

	/**
	 * Returns what {@code _apply} answers for the operator SYMBOL in {@code opSlot} and
	 * no argument: its namespace probe reports the name undefined (a trap outside EH
	 * mode), before any argument form is evaluated.
	 */
	private static void emitUndefinedOperatorReturn(WasmWriter w, int opSlot) {
		getLocal(w, opSlot);
		emitNull(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.RETURN);
	}

	private static void emitNull(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
	}

	/** Boxes the i32 on the stack into an i31ref (the integer value representation). */
	private static void i31New(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	/** Unboxes the i31ref on the stack into a signed i32. */
	private static void i31GetS(WasmWriter w) {
		WasmEmitHelper.castI31GetS(w);
	}

	/** Emits {@code (car (ref.cast cons (local.get slot)))} onto the stack. */
	private static void emitCarOf(WasmWriter w, int slot) {
		getLocal(w, slot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
	}

	/**
	 * Pushes the symbol the {@code (setf place)} function name in {@code nameSlot} is
	 * stored under: {@code "%setf-"} + the place's spelling, interned -- the
	 * {@code %setf-function-symbol} the compiled code builds
	 * ({@code WasmSymbolApiCompiler.compileSetfFunctionSymbol}). Clobbers {@code tmpSlot}
	 * and the i32 locals {@code addrSlot} and {@code lenSlot}.
	 */
	private static void emitSetfFunctionSymbol(WasmWriter w, int nameSlot, int tmpSlot, int addrSlot, int lenSlot) {
		byte[] prefix = ClosRegistry.SETF_FUNCTION_PREFIX.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		emitCdrOf(w, nameSlot);
		setLocal(w, tmpSlot);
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
	 * {@code _apply}'s symbol probe reports an undefined name, or a retired one. Every
	 * path ends in {@code return}.
	 */
	private static void emitFunctionLookupReturn(WasmWriter w, int nameSlot, int offSlot, int tmpSlot, int numberSlot,
			boolean identityHash, int funcrefFuncIndex) {
		// runtime defun binding in $fenv?
		getLocal(w, offSlot);
		emitGetGlobalFenv(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, tmpSlot);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitUndefinedOperatorReturn(w, nameSlot);
		w.write(Instruction.END);
		getLocal(w, tmpSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// compiled registry?
		getLocal(w, offSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		setLocal(w, numberSlot);
		getLocal(w, numberSlot);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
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
		emitUndefinedOperatorReturn(w, nameSlot);
	}

	/**
	 * Emits {@code binding = _env_lookup(off, $genv); if (binding != null) return
	 * cdr(binding);} using {@code tmpSlot} for the binding. Used to consult the global
	 * environment after a lexical lookup misses.
	 */
	private static void emitGlobalLookupReturn(WasmWriter w, int offSlot, int tmpSlot) {
		getLocal(w, offSlot);
		emitGetGlobalEnv(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, tmpSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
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
	 * @param identityHash whether the module's closures carry the identity-hash slot
	 * @return the encoded function body
	 */
	static byte[] buildFuncrefBody(int tableSize, int tableGlobal, boolean identityHash) {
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
	 * @param specialMark the interned offset of {@link LispNames#EVAL_SPECIAL_MARK},
	 * whose binding ends the walk, or -1 where no eval'd form binds a special
	 * @return the encoded function body
	 */
	static byte[] buildEnvLookupBody(int specialMark) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = off (i32), 1 = env (ref); locals: 2 = pair, 3 = name
		w.write(1);
		w.write(2);
		w.writeRefType(true, Type.EQ);

		final int OFF = 0, ENV = 1, PAIR = 2, NAME = 3;

		w.write(Instruction.LOOP, 0x40);

		// if env is null: return null
		getLocal(w, ENV);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// pair = car(env); name = car(pair)
		emitCarOf(w, ENV);
		setLocal(w, PAIR);
		emitCarOf(w, PAIR);
		setLocal(w, NAME);

		// if name is a string symbol with offset == off: return pair
		getLocal(w, NAME);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, NAME);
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
			w.write(Instruction.IF, 0x40);
			emitNull(w);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		getLocal(w, PAIR);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.END);

		// env = cdr(env); continue
		emitCdrOf(w, ENV);
		setLocal(w, ENV);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop

		emitNull(w); // unreachable, satisfies the result type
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
	 * variable environment (Lisp-2: never the function namespace; an unbound symbol
	 * evaluates to itself); the special forms {@code quote}, {@code if}, {@code progn},
	 * {@code let}, {@code lambda}, {@code defun}, {@code function} ({@code #'}),
	 * {@code symbol-function}, {@code cond}, {@code and}, {@code or}, {@code when},
	 * {@code unless}, {@code while}, {@code setq}, {@code setf}, {@code eval} (nested),
	 * {@code funcall} and {@code list}; variadic {@code + - * /}; chained
	 * {@code = < > <= >= /=}; {@code car}/{@code cdr} compositions such as {@code cadr};
	 * application of any registered function (built-in wrappers and user defuns) as well
	 * as interpreted closures produced by {@code lambda}; and what the run-time macro
	 * table expands ({@code eval-macros.lisp}).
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
	 * @param identityHash whether hash tables hash by identity
	 * @param funcrefFuncIndex the function index of {@code _funcref}, the canonical box a
	 * registry hit answers through, or -1 when this module carries none: then the hit
	 * boxes fresh per resolution, as it always did
	 * @param unbound what a read of an unbound variable throws, or null outside EH mode,
	 * where it traps: nothing could catch it
	 * @param hooks what the arms reach beyond themselves
	 * @return the encoded function body
	 */
	static byte[] buildEvalBody(SpecialFormOffsets off, CountChecks counts, int globalAccessIndex,
			java.util.List<String> fenvForwarders, boolean identityHash, int funcrefFuncIndex,
			WasmRuntimeBuilder.@Nullable UnboundVariableReport unbound, EvalHooks hooks) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = VAL (form), 1 = ENV
		// ref locals: 2..13, i32 locals: 14..19
		w.write(2);
		w.write(12);
		w.writeRefType(true, Type.EQ);
		w.write(6);
		w.write(Type.I32);

		final int VAL = 0, ENV = 1, REST = 2, TMP = 3, OP = 4, ARGHEAD = 5, ARGTAIL = 6, NEWCELL = 7, ACC = 8, FN = 9,
				BODY = 10, BINDCUR = 11, ELEM = 12;
		final int OFF = 14, LEN = 15, ADDR = 16, ARITY = 17, IDX = 18, CH = 19;
		final int CHANNEL = hooks.valueChannel();

		// A form answers its own values and no older ones: every evaluation starts with
		// the channel empty, the arms that answer one value after evaluating something
		// else empty it again, and a tail form or a call publishes for itself.
		emitClearValues(w, CHANNEL);

		// --- 1. nil is self-evaluating ---
		getLocal(w, VAL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		getLocal(w, VAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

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
		i32(w, 0x22);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, VAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// symbol: look up in the lexical environment
		getLocal(w, OFF);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, TMP);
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
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		emitCdrOf(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// not bound lexically: a special answers its variable (the active binding),
		// never the mirror, which no binding's restore touches; REST holds the miss
		// sentinel, a fresh cons nothing else can hold. Then the global environment.
		// Lisp-2: a bare symbol resolves the variable namespace only, never the
		// function registry. t and a keyword are their own value; any other unbound
		// symbol signals the unbound-variable.
		if (globalAccessIndex >= 0) {
			emitNull(w);
			emitNull(w);
			WasmEmitHelper.emitNewCons(w, identityHash);
			setLocal(w, REST);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
			getLocal(w, VAL);
			getLocal(w, REST);
			emitNull(w);
			emitNull(w);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(globalAccessIndex);
			setLocal(w, TMP);
			getLocal(w, TMP);
			getLocal(w, REST);
			w.write(Instruction.REF_EQ);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			getLocal(w, TMP);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
		}
		emitGlobalLookupReturn(w, OFF, TMP);
		getLocal(w, OFF);
		i32(w, off.of("T"));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, VAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		strByteAt(w, VAL, () -> i32(w, 0));
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, VAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// A global symbol macro: what no variable holds.
		if (hooks.globalSymbolMacros()) {
			emitOpenGlobalSymbolMacro(w, OFF, TMP, off.of(LispNames.EVAL_GLOBAL_SYMBOL_MACROS));
			emitCdrOf(w, TMP);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
			w.write(Instruction.RETURN);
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
		w.write(Instruction.IF, 0x40);
		getLocal(w, VAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// --- 4. cons: special form or application ---
		emitCarOf(w, VAL);
		setLocal(w, OP);
		emitCdrOf(w, VAL);
		setLocal(w, REST);
		emitDottedReturn(w, hooks, VAL, ENV, REST, TMP);

		getLocal(w, OP);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, OP);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		getLocal(w, OP);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 1);
		setLocal(w, LEN);

		if (hooks.malformed()) {
			emitMalformedReturn(w, off, identityHash, VAL, OFF, REST);
		}

		// ---- quote ----
		openSpecial(w, OFF, off.of(LispNames.QUOTE));
		emitCarOf(w, REST);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- if ----
		openSpecial(w, OFF, off.of(LispNames.IF));
		emitEvalCar(w, REST, ENV);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitClearValues(w, CHANNEL);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitEvalCar(w, REST, ENV);
		w.write(Instruction.RETURN);
		w.write(Instruction.ELSE);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		emitEvalCar(w, REST, ENV);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.END);

		// ---- progn ----
		openSpecial(w, OFF, off.of(LispNames.PROGN));
		emitPrognLoop(w, REST, ENV, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- let ----
		openSpecial(w, OFF, off.of(LispNames.LET));
		// A name bound or declared special here binds by name: its expansion answers the
		// form that does, nil for any other let.
		if (hooks.specialLet()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_SPECIAL_LET), identityHash, REST);
			setLocal(w, ACC);
			getLocal(w, ACC);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			getLocal(w, ACC);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
		}
		emitCdrOf(w, REST);
		setLocal(w, BODY);
		emitCarOf(w, REST);
		setLocal(w, BINDCUR);
		getLocal(w, ENV);
		setLocal(w, ELEM); // ELEM = newEnv accumulator
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitNoConsReturn(w, off, hooks, identityHash, VAL, BINDCUR);
		emitCarOf(w, BINDCUR);
		setLocal(w, TMP); // name, (name) or (name value)
		getLocal(w, TMP);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF, 0x40);
		emitCarOf(w, TMP);
		setLocal(w, ARGHEAD);
		emitCdrOf(w, TMP);
		setLocal(w, NEWCELL);
		getLocal(w, NEWCELL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitNoClauseReturn(w, off, hooks, identityHash, VAL, NEWCELL, TMP);
		emitEvalCar(w, NEWCELL, ENV);
		setLocal(w, NEWCELL);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		getLocal(w, TMP);
		setLocal(w, ARGHEAD);
		emitNull(w);
		setLocal(w, NEWCELL);
		w.write(Instruction.END);
		if (hooks.malformed()) {
			emitNoVariableReturn(w, off, identityHash, VAL, ARGHEAD);
		}
		getLocal(w, ARGHEAD);
		getLocal(w, NEWCELL);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, TMP);
		getLocal(w, TMP);
		getLocal(w, ELEM);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, ELEM);
		emitCdrOf(w, BINDCUR);
		setLocal(w, BINDCUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, BODY);
		setLocal(w, REST);
		emitClearValues(w, CHANNEL);
		emitPrognLoop(w, REST, ELEM, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- lambda ----
		openSpecial(w, OFF, off.of(LispNames.LAMBDA));
		if (hooks.specialLambda()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_SPECIAL_LAMBDA), identityHash, REST);
			setLocal(w, REST);
		}
		getLocal(w, REST);
		getLocal(w, ENV);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, TMP);
		i32(w, -1);
		getLocal(w, TMP);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- defun: (defun name (params) body...) builds a closure and installs it
		// into the $fenv function namespace so loaded files can define functions ----
		openSpecial(w, OFF, off.of(LispNames.DEFUN));
		emitCarOf(w, REST); // name symbol
		setLocal(w, ACC);
		// The binding's name: a (setf place) function is stored under its writer's
		// symbol, "%setf-" + place, as every other lookup of such a name spells it.
		getLocal(w, ACC);
		setLocal(w, OP);
		getLocal(w, ACC);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF, 0x40);
		emitSetfFunctionSymbol(w, ACC, TMP, ADDR, LEN);
		setLocal(w, OP);
		w.write(Instruction.END);
		if (hooks.defunLambda()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_DEFUN_LAMBDA), identityHash, REST);
		}
		else {
			// lambdaForm = cons("lambda", cdr(REST))
			i32(w, off.of(LispNames.LAMBDA));
			i32(w, 6); // "lambda".length()
			WasmEmitHelper.emitStrBuildCall(w);
			emitCdrOf(w, REST);
			WasmEmitHelper.emitNewCons(w, identityHash);
		}
		setLocal(w, TMP);
		// value = eval(lambdaForm, ENV)
		getLocal(w, TMP);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		setLocal(w, NEWCELL);
		// install into the function namespace (Lisp-2): $fenv, not $genv
		getLocal(w, OP);
		getLocal(w, NEWCELL);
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
		setLocal(w, IDX);
		if (hooks.localFunctions()) {
			emitOpenLocalFunction(w, IDX, ENV, TMP, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
			emitCdrOf(w, TMP);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		emitFunctionLookupReturn(w, ACC, IDX, TMP, ADDR, identityHash, funcrefFuncIndex);
		w.write(Instruction.END);
		if (hooks.localFunctions()) {
			// #'nil of a local function named nil.
			getLocal(w, ACC);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, 0x40);
			i32(w, off.of(LispNames.EVAL_LOCAL_NIL));
			setLocal(w, IDX);
			emitOpenLocalFunction(w, IDX, ENV, TMP, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
			emitCdrOf(w, TMP);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// non-symbol designator (a lambda form): evaluate it, or the form of the function
		// it names
		if (hooks.localSetf()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_FUNCTION_NAMED_IN), identityHash, ACC, ENV);
		}
		else if (hooks.namesFunctions()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_FUNCTION_NAMED), identityHash, ACC);
		}
		else {
			getLocal(w, ACC);
		}
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- cond ----
		openSpecial(w, OFF, off.of(LispNames.COND));
		getLocal(w, REST);
		setLocal(w, BINDCUR);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitClearValues(w, CHANNEL);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCarOf(w, BINDCUR);
		setLocal(w, TMP); // clause
		emitNoClauseReturn(w, off, hooks, identityHash, VAL, TMP, BODY);
		emitEvalCar(w, TMP, ENV);
		setLocal(w, ACC); // test value
		getLocal(w, ACC);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, TMP);
		setLocal(w, BODY);
		getLocal(w, BODY);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitClearValues(w, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		getLocal(w, BODY);
		setLocal(w, REST);
		emitPrognLoop(w, REST, ENV, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCdrOf(w, BINDCUR);
		setLocal(w, BINDCUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- and ----
		openSpecial(w, OFF, off.of(LispNames.AND));
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		i32(w, off.of("T"));
		i32(w, 1);
		WasmEmitHelper.emitStrBuildCall(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		getLocal(w, REST);
		setLocal(w, BINDCUR);
		emitNull(w);
		setLocal(w, ACC);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitEvalCar(w, BINDCUR, ENV);
		setLocal(w, ACC);
		getLocal(w, ACC);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitClearUnlessLast(w, BINDCUR, CHANNEL);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCdrOf(w, BINDCUR);
		setLocal(w, BINDCUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- or ----
		openSpecial(w, OFF, off.of(LispNames.OR));
		getLocal(w, REST);
		setLocal(w, BINDCUR);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitEvalCar(w, BINDCUR, ENV);
		setLocal(w, ACC);
		getLocal(w, ACC);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitClearUnlessLast(w, BINDCUR, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCdrOf(w, BINDCUR);
		setLocal(w, BINDCUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- when ----
		openSpecial(w, OFF, off.of(LispNames.WHEN));
		emitEvalCar(w, REST, ENV);
		// The nil of a false test and of an empty body.
		emitClearValues(w, CHANNEL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		emitPrognLoop(w, REST, ENV, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- unless ----
		openSpecial(w, OFF, off.of(LispNames.UNLESS));
		emitEvalCar(w, REST, ENV);
		emitClearValues(w, CHANNEL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		emitPrognLoop(w, REST, ENV, TMP);
		getLocal(w, TMP);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- while: (while test body...) -> evaluate body while test is non-nil ----
		openSpecial(w, OFF, off.of(LispNames.WHILE));
		emitCarOf(w, REST);
		setLocal(w, FN); // FN = test form
		emitCdrOf(w, REST);
		setLocal(w, BODY); // BODY = body list
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, FN);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1); // test nil -> exit
		getLocal(w, BODY);
		setLocal(w, REST);
		emitPrognLoop(w, REST, ENV, TMP);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		emitClearValues(w, CHANNEL);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- setq, setf: assign each pair in order via _store ----
		getLocal(w, OFF);
		i32(w, off.of(LispNames.SETQ));
		w.write(Instruction.I32_EQ);
		getLocal(w, OFF);
		i32(w, off.of(LispNames.SETF));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		getLocal(w, REST);
		setLocal(w, BINDCUR);
		if (hooks.malformed()) {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.LOOP, 0x40);
			getLocal(w, BINDCUR);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.BR_IF, 1);
			emitCarOf(w, BINDCUR);
			setLocal(w, TMP);
			emitCdrOf(w, BINDCUR);
			setLocal(w, BINDCUR);
			getLocal(w, BINDCUR);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, 0x40);
			emitCallRegistered(w, off.of(LispNames.EVAL_MALFORMED), identityHash, VAL);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			getLocal(w, OFF);
			i32(w, off.of(LispNames.SETQ));
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			emitNoVariableReturn(w, off, identityHash, VAL, TMP);
			w.write(Instruction.END);
			emitCdrOf(w, BINDCUR);
			setLocal(w, BINDCUR);
			w.write(Instruction.BR, 0);
			w.write(Instruction.END);
			w.write(Instruction.END);
			getLocal(w, REST);
			setLocal(w, BINDCUR);
		}
		if (hooks.orderedStores()) {
			emitCallRegistered(w, off.of(LispNames.EVAL_ORDERED_STORE), identityHash, VAL, ENV);
			setLocal(w, TMP);
			getLocal(w, TMP);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			getLocal(w, TMP);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
		}
		emitNull(w);
		setLocal(w, ACC);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, BINDCUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		// place = car(bindcur) (a symbol); value = eval(cadr(bindcur))
		emitCarOf(w, BINDCUR);
		emitCdrOf(w, BINDCUR);
		setLocal(w, NEWCELL);
		emitEvalCar(w, NEWCELL, ENV);
		emitGlobalVariableStoreOfPair(w, globalAccessIndex, BODY, ELEM, ENV);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STORE);
		setLocal(w, ACC);
		emitCdrOf(w, BINDCUR);
		setLocal(w, BINDCUR);
		emitCdrOf(w, BINDCUR);
		setLocal(w, BINDCUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitClearValues(w, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- eval (nested): evaluate the argument, then evaluate its result ----
		// No wrapper backs eval, so the arm reports a wrong count itself.
		openSpecial(w, OFF, off.of(LispNames.EVAL));
		emitArgCountIs(w, REST, TMP, 1);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCountReport(w, counts, LispNames.EVAL, REST);
		w.write(Instruction.END);
		emitEvalCar(w, REST, ENV);
		emitNull(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- funcall: (funcall fn arg...) ----
		// (funcall) goes on to the generic application, whose wrapper reports the count.
		getLocal(w, OFF);
		i32(w, off.of(LispNames.FUNCALL));
		w.write(Instruction.I32_EQ);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		emitEvalCar(w, REST, ENV);
		setLocal(w, FN);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
		// What an argument published is no value of the call.
		emitClearValues(w, CHANNEL);
		getLocal(w, FN);
		getLocal(w, ARGHEAD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// mapcar, mapc, reduce, first ... tenth, rest and nth have no arm: their
		// registered wrappers take every shape (mapcar over several lists, reduce with
		// :from-end), report a wrong count naming the operator and signal the
		// interpreter's type-error on a non-list, where the arms this replaced answered
		// one list only, took a :from-end for the initial value, dropped a surplus
		// argument and trapped on (first nil).

		// ---- list (variadic) ----
		openSpecial(w, OFF, hooks.armOffset(off, LispNames.LIST));
		emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
		emitClearValues(w, CHANNEL);
		getLocal(w, ARGHEAD);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// ---- variadic + - * / : left-fold through the wrapper's two-argument call ----
		getLocal(w, OFF);
		i32(w, hooks.armOffset(off, LispNames.ADD));
		w.write(Instruction.I32_EQ);
		getLocal(w, OFF);
		i32(w, hooks.armOffset(off, LispNames.SUB));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, OFF);
		i32(w, hooks.armOffset(off, LispNames.MUL));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, OFF);
		i32(w, hooks.armOffset(off, LispNames.DIV));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		// no argument: the wrapper answers the identity ((+) is 0) or reports the count
		// ((-) expects at least 1 argument)
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		getLocal(w, OFF);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		emitNull(w);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		setLocal(w, FN);
		emitEvalCar(w, REST, ENV);
		setLocal(w, ACC);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		// single argument: (- x) negates and (/ x) takes the reciprocal, by seeding
		// the fold with the identity element (0 - x, 1 / x)
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		getLocal(w, OFF);
		i32(w, off.of(LispNames.SUB));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, FN);
		i32(w, 0);
		i31New(w);
		getLocal(w, ACC);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE + 2);
		setLocal(w, ACC);
		w.write(Instruction.END);
		getLocal(w, OFF);
		i32(w, off.of(LispNames.DIV));
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, FN);
		i32(w, 1);
		i31New(w);
		getLocal(w, ACC);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE + 2);
		setLocal(w, ACC);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, REST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		getLocal(w, FN);
		getLocal(w, ACC);
		emitEvalCar(w, REST, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE + 2);
		setLocal(w, ACC);
		emitCdrOf(w, REST);
		setLocal(w, REST);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitClearValues(w, CHANNEL);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);

		// `= < > <= >= /=` have no arm of their own: the wrappers take any count
		// ((a &optional b &rest r)), so the registry path below reports their count
		// naming the operator, the same as any other registered function.

		// ---- generic named application ----
		// Lisp-2: the operator resolves in the function namespace only. Variable
		// bindings (lexical or global) never shadow a function. A local function of flet
		// or labels comes before every global one, and a local macro before those: flet
		// and labels take a name they bind out of the macros' alist.
		if (hooks.localMacros()) {
			emitOpenLocalFunction(w, OFF, ENV, TMP, off.of(LispNames.EVAL_LOCAL_MACROS));
			emitCdrOf(w, TMP);
			setLocal(w, FN);
			getLocal(w, FN);
			getLocal(w, VAL);
			emitNull(w);
			WasmEmitHelper.emitNewCons(w, identityHash);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		if (hooks.localFunctions()) {
			emitOpenLocalFunction(w, OFF, ENV, TMP, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
			emitCdrOf(w, TMP);
			setLocal(w, FN);
			emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
			emitClearValues(w, CHANNEL);
			getLocal(w, FN);
			getLocal(w, ARGHEAD);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// A macro written when the program ran, ahead of every global function: what the
		// form expands to, or the form itself.
		if (hooks.runTimeMacros()) {
			emitExpansionReturn(w, off.of(LispNames.EVAL_RUN_TIME_MACRO), identityHash, OP, VAL, ENV, ACC);
		}
		// (a) operator defined at runtime via defun (the $fenv function namespace)
		getLocal(w, OFF);
		emitGetGlobalFenv(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, TMP);
		getLocal(w, TMP);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitCdrOf(w, TMP);
		setLocal(w, FN);
		// fmakunbound's tombstone (a nil cell): the name is undefined
		getLocal(w, FN);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitUndefinedOperatorReturn(w, OP);
		w.write(Instruction.END);
		emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
		// What an argument published is no value of the call.
		emitClearValues(w, CHANNEL);
		getLocal(w, FN);
		getLocal(w, ARGHEAD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// A name only (setf (symbol-function 'n) ...) binds, before the setf ran: its
		// forwarder defun is in no registry, and it is undefined until then.
		for (String forwarded : fenvForwarders) {
			getLocal(w, OFF);
			i32(w, off.of(forwarded));
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			emitUndefinedOperatorReturn(w, OP);
			w.write(Instruction.END);
		}
		// (b) registered function -> evaluate every argument form, then apply. The count
		// is the spread dispatcher's to judge -- its case measures the list against the
		// callee's lambda list and reports a wrong count naming the operator -- so no
		// argument is dropped or padded here (evaluating exactly the registered arity
		// answered (car 1 2) with a type-error on 1 and (cons 1) with (1)).
		getLocal(w, OFF);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		setLocal(w, ADDR);
		getLocal(w, ADDR);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		getLocal(w, ADDR);
		emitNull(w);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		setLocal(w, FN);
		emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
		// What an argument published is no value of the call.
		emitClearValues(w, CHANNEL);
		getLocal(w, FN);
		getLocal(w, ARGHEAD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// (c) car/cdr composition such as cadr (operator matches c[ad]+r)
		emitCarCdrComposition(w, OP, LEN, REST, ENV, ACC, IDX, CH, ARITY, CHANNEL);
		// (d) A built-in macro the run-time table holds: what it expands to, evaluated
		// where the form stands. The table answers the form itself for any other name.
		if (hooks.expansion()) {
			emitExpansionReturn(w, off.of(LispNames.EVAL_EXPANSION), identityHash, OP, VAL, ENV, ACC);
		}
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
			if (hooks.localMacros()) {
				emitOpenLocalFunction(w, OFF, ENV, TMP, off.of(LispNames.EVAL_LOCAL_MACROS));
				emitCdrOf(w, TMP);
				setLocal(w, FN);
				getLocal(w, FN);
				getLocal(w, VAL);
				emitNull(w);
				WasmEmitHelper.emitNewCons(w, identityHash);
				w.write(Instruction.CALL);
				w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
				getLocal(w, ENV);
				w.write(Instruction.CALL);
				w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
				w.write(Instruction.RETURN);
				w.write(Instruction.END);
				w.write(Instruction.END);
			}
			if (hooks.localFunctions()) {
				emitOpenLocalFunction(w, OFF, ENV, TMP, off.of(LispNames.EVAL_LOCAL_FUNCTIONS));
				emitCdrOf(w, TMP);
				setLocal(w, FN);
				emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
				emitClearValues(w, CHANNEL);
				getLocal(w, FN);
				getLocal(w, ARGHEAD);
				w.write(Instruction.CALL);
				w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
				w.write(Instruction.RETURN);
				w.write(Instruction.END);
				w.write(Instruction.END);
			}
			w.write(Instruction.END);
		}
		// operator is not a symbol (e.g. an inline lambda): evaluate it to a function
		getLocal(w, OP);
		getLocal(w, ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		setLocal(w, FN);
		emitBuildArgList(w, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP, identityHash);
		// What an argument published is no value of the call.
		emitClearValues(w, CHANNEL);
		getLocal(w, FN);
		getLocal(w, ARGHEAD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_APPLY);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // symbol-vs-non-symbol if/else

		emitNull(w); // unreachable, satisfies result type
		w.write(Instruction.END); // function
		return body.toByteArray();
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

	/**
	 * Pushes 1 when the argument-form list in {@code restSlot} holds exactly
	 * {@code count} forms, else 0. Clobbers {@code cursorSlot}.
	 */
	private static void emitArgCountIs(WasmWriter w, int restSlot, int cursorSlot, int count) {
		w.write(Instruction.BLOCK, Type.I32);
		getLocal(w, restSlot);
		setLocal(w, cursorSlot);
		for (int i = 0; i < count; i++) {
			getLocal(w, cursorSlot);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF, 0x40);
			i32(w, 0);
			w.write(Instruction.BR, 1);
			w.write(Instruction.END);
			emitCdrOf(w, cursorSlot);
			setLocal(w, cursorSlot);
		}
		getLocal(w, cursorSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.END);
	}

	/**
	 * Emits {@code getLocal(off); i32(target); i32.eq; if (void)} opening a special-form
	 * branch.
	 */
	private static void openSpecial(WasmWriter w, int offSlot, int target) {
		getLocal(w, offSlot);
		i32(w, target);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
	}

	/**
	 * Appends the cons cell in {@code cellSlot} to the list whose head/tail are tracked
	 * in {@code headSlot}/{@code tailSlot}.
	 */
	private static void emitAppendCell(WasmWriter w, int cellSlot, int headSlot, int tailSlot) {
		getLocal(w, headSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		getLocal(w, cellSlot);
		setLocal(w, headSlot);
		getLocal(w, cellSlot);
		setLocal(w, tailSlot);
		w.write(Instruction.ELSE);
		getLocal(w, tailSlot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, cellSlot);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		getLocal(w, cellSlot);
		setLocal(w, tailSlot);
		w.write(Instruction.END);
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
	 * Emits handling for {@code car}/{@code cdr} composition operators ({@code c[ad]+r},
	 * e.g. {@code cadr}). When the operator name in {@code strValSlot} (length
	 * {@code lenSlot}) matches the pattern, evaluates the single argument and applies the
	 * car/cdr operations from right to left, then returns. Otherwise falls through.
	 * Clobbers the supplied scratch locals.
	 */
	private static void emitCarCdrComposition(WasmWriter w, int strValSlot, int lenSlot, int restSlot, int envSlot,
			int accSlot, int idxSlot, int chSlot, int validSlot, int valueChannel) {
		// first/last byte check: len>=3 && arr[0]=='C' && arr[len-1]=='R'
		getLocal(w, lenSlot);
		i32(w, 3);
		w.write(Instruction.I32_GE_S);
		strByteAt(w, strValSlot, () -> i32(w, 0));
		i32(w, 0x43);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		strByteAt(w, strValSlot, () -> {
			getLocal(w, lenSlot);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
		});
		i32(w, 0x52);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		// scan middle bytes: valid = all in {'A','D'}
		i32(w, 1);
		setLocal(w, validSlot);
		i32(w, 1);
		setLocal(w, idxSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		getLocal(w, lenSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		setLocal(w, chSlot);
		getLocal(w, chSlot);
		i32(w, 0x41);
		w.write(Instruction.I32_NE);
		getLocal(w, chSlot);
		i32(w, 0x44);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		setLocal(w, validSlot);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, idxSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// if valid: eval arg and apply car/cdr from right to left
		getLocal(w, validSlot);
		w.write(Instruction.IF, 0x40);
		emitEvalCar(w, restSlot, envSlot);
		setLocal(w, accSlot);
		getLocal(w, lenSlot);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, 1);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		i32(w, 0x41);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		emitCarOf(w, accSlot);
		setLocal(w, accSlot);
		w.write(Instruction.ELSE);
		emitCdrOf(w, accSlot);
		setLocal(w, accSlot);
		w.write(Instruction.END);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitClearValues(w, valueChannel);
		getLocal(w, accSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Empties the channel when the form {@code cursorSlot} stands at is not the last:
	 * only the last form of an {@code and} or an {@code or} passes its values on.
	 */
	private static void emitClearUnlessLast(WasmWriter w, int cursorSlot, int valueChannel) {
		if (valueChannel >= 0) {
			emitCdrOf(w, cursorSlot);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			emitClearValues(w, valueChannel);
			w.write(Instruction.END);
		}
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
	 * {@code tailSlot}, {@code cellSlot} and {@code tmpSlot}.
	 */
	private static void emitBuildArgList(WasmWriter w, int restSlot, int envSlot, int headSlot, int tailSlot,
			int cellSlot, int tmpSlot, boolean identityHash) {
		emitNull(w);
		setLocal(w, headSlot);
		emitNull(w);
		setLocal(w, tailSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, restSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		// v = eval(car rest); cell = cons(v, null)
		emitEvalCar(w, restSlot, envSlot);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, cellSlot);
		// append cell
		getLocal(w, headSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		getLocal(w, cellSlot);
		setLocal(w, headSlot);
		getLocal(w, cellSlot);
		setLocal(w, tailSlot);
		w.write(Instruction.ELSE);
		getLocal(w, tailSlot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, cellSlot);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		getLocal(w, cellSlot);
		setLocal(w, tailSlot);
		w.write(Instruction.END); // if
		emitCdrOf(w, restSlot);
		setLocal(w, restSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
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
	 * @param identityHash whether conses and closures carry an identity hash
	 * @return the encoded function body
	 */
	static byte[] buildApplyBody(boolean usesEval, int arityChkIndex, List<Integer> lambdaListKeywordOffsets,
			boolean identityHash, int valueChannel) {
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
	 * @param identityHash whether conses carry an identity hash
	 * @return the encoded function body
	 */
	static byte[] buildVariableStoreBody(boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: 0 = PLACE, 1 = VALUE, 2 = ENV
		final int PLACE = 0, VALUE = 1, TMP = 3, OFF = 4;
		w.write(2);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.write(Type.I32);
		getLocal(w, PLACE);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		emitStoreToBindingIfFound(w, OFF, -1, VALUE, TMP, true);
		emitBindGlobal(w, PLACE, VALUE, identityHash);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/** Prepends a binding to the global environment and returns the value. */
	private static void emitBindGlobal(WasmWriter w, int placeSlot, int valueSlot, boolean identityHash) {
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
	 * and {@code (second/third/fourth x)} walk the list and set the car. Unsupported
	 * places are a no-op. Always returns {@code value}.
	 * @param off the string-table offsets of the accessor symbols
	 * @return the encoded function body
	 */
	static byte[] buildStoreBody(SpecialFormOffsets off, boolean identityHash, EvalHooks hooks) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);

		// params: 0 = PLACE, 1 = VALUE, 2 = ENV
		// ref locals: 3..5, i32 locals: 6..10
		w.write(2);
		w.write(3);
		w.writeRefType(true, Type.EQ);
		w.write(5);
		w.write(Type.I32);

		final int PLACE = 0, VALUE = 1, ENV = 2, OP = 3, TMP = 4, TARGET = 5;
		final int OFF = 6, LEN = 7, IDX = 8, FIELD = 9, CH = 10;

		// --- symbol place: variable assignment ---
		getLocal(w, PLACE);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		getLocal(w, PLACE);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		if (hooks.malformed()) {
			getLocal(w, OFF);
			i32(w, off.of("T"));
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			emitNoPlaceReturn(w, off, hooks, identityHash, PLACE, VALUE);
			w.write(Instruction.END);
		}
		// A symbol macro's binding assigns its expansion, a place like any other.
		if (hooks.symbolMacros()) {
			getLocal(w, OFF);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
			setLocal(w, TMP);
			getLocal(w, TMP);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			emitCdrOf(w, TMP);
			setLocal(w, TARGET);
			emitOpenSymbolMacro(w, TARGET, off.of(LispNames.EVAL_SYMBOL_MACRO));
			emitCdrOf(w, TARGET);
			getLocal(w, VALUE);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STORE);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// lexical binding?
		emitStoreToBindingIfFound(w, OFF, ENV, VALUE, TMP, false);
		// global binding?
		emitStoreToBindingIfFound(w, OFF, ENV, VALUE, TMP, true);
		// A global symbol macro: what no variable holds.
		if (hooks.globalSymbolMacros()) {
			emitOpenGlobalSymbolMacro(w, OFF, TMP, off.of(LispNames.EVAL_GLOBAL_SYMBOL_MACROS));
			emitCdrOf(w, TMP);
			getLocal(w, VALUE);
			getLocal(w, ENV);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STORE);
			w.write(Instruction.RETURN);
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
		w.write(Instruction.IF, 0x40);
		emitNoPlaceReturn(w, off, hooks, identityHash, PLACE, VALUE);
		w.write(Instruction.END);
		emitCarOf(w, PLACE);
		setLocal(w, OP);
		getLocal(w, OP);
		refTest(w, WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitNoPlaceReturn(w, off, hooks, identityHash, PLACE, VALUE);
		w.write(Instruction.END);
		getLocal(w, OP);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 0);
		setLocal(w, OFF);
		getLocal(w, OP);
		refCast(w, WasmLispCompiler.TYPE_STRING);
		structGet(w, WasmLispCompiler.TYPE_STRING, 1);
		setLocal(w, LEN);
		emitCdrOf(w, PLACE);
		setLocal(w, TMP); // args
		// FIELD = -1 means "no target resolved"
		i32(w, -1);
		setLocal(w, FIELD);

		// nth: walk n cdrs, set car
		openSpecial(w, OFF, off.of(LispNames.NTH));
		emitEvalCar(w, TMP, ENV);
		WasmEmitHelper.castI31GetS(w);
		setLocal(w, IDX);
		emitCdrOf(w, TMP);
		setLocal(w, TMP);
		emitEvalCar(w, TMP, ENV);
		setLocal(w, TARGET);
		emitWalkCdrs(w, TARGET, IDX);
		i32(w, 0);
		setLocal(w, FIELD);
		w.write(Instruction.END);

		// first/second/third/fourth/fifth/sixth/seventh/eighth/ninth/tenth: k cdrs, set
		// car
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.FIRST), TMP, ENV, TARGET, FIELD, 0);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.SECOND), TMP, ENV, TARGET, FIELD, 1);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.THIRD), TMP, ENV, TARGET, FIELD, 2);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.FOURTH), TMP, ENV, TARGET, FIELD, 3);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.FIFTH), TMP, ENV, TARGET, FIELD, 4);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.SIXTH), TMP, ENV, TARGET, FIELD, 5);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.SEVENTH), TMP, ENV, TARGET, FIELD, 6);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.EIGHTH), TMP, ENV, TARGET, FIELD, 7);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.NINTH), TMP, ENV, TARGET, FIELD, 8);
		emitFixedAccessorTarget(w, OFF, off.of(LispNames.TENTH), TMP, ENV, TARGET, FIELD, 9);

		// car/cdr and c[ad]+r compositions (only if no named accessor matched)
		getLocal(w, FIELD);
		i32(w, -1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		emitCarCdrStoreTarget(w, OP, LEN, TMP, ENV, TARGET, FIELD, IDX, CH);
		w.write(Instruction.END);

		// A place with no arm above: the run-time expansion, when the program spelled one
		// a form can reach, answers the form that stores it; then the expansion of a
		// macro call, and the place's (setf name) function, when the program defines one.
		if (hooks.placeExpansion()) {
			emitStoreFormReturn(w, off.of(LispNames.EVAL_PLACE_EXPANSION), identityHash, FIELD, ENV, TARGET, OP, TMP,
					VALUE);
		}
		if (hooks.macroPlaces()) {
			emitStoreFormReturn(w, off.of(LispNames.EVAL_MACRO_PLACE), identityHash, FIELD, ENV, TARGET, PLACE, VALUE,
					ENV);
		}
		if (hooks.localSetf()) {
			emitStoreFormReturn(w, off.of(LispNames.EVAL_LOCAL_SETF_FORM), identityHash, FIELD, ENV, TARGET, OP, TMP,
					VALUE, ENV);
		}
		else if (hooks.setfForms()) {
			emitStoreFormReturn(w, off.of(LispNames.EVAL_SETF_FORM), identityHash, FIELD, ENV, TARGET, OP, TMP, VALUE);
		}

		// store: if a target was resolved and is a cons, set car (FIELD 0) or cdr (FIELD
		// 1)
		getLocal(w, FIELD);
		i32(w, -1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		getLocal(w, TARGET);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.IF, 0x40);
		getLocal(w, FIELD);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, TARGET);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, VALUE);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.ELSE);
		getLocal(w, TARGET);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, VALUE);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);

		getLocal(w, VALUE);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Emits {@code binding = _env_lookup(off, env-or-global); if (binding != null) {
	 * binding.cdr = value; return value; }}. Used by {@code _store} for the lexical
	 * ({@code global == false}) and global ({@code global == true}) environments.
	 */
	private static void emitStoreToBindingIfFound(WasmWriter w, int offSlot, int envSlot, int valueSlot, int tmpSlot,
			boolean global) {
		getLocal(w, offSlot);
		if (global) {
			emitGetGlobalEnv(w);
		}
		else {
			getLocal(w, envSlot);
		}
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		setLocal(w, tmpSlot);
		getLocal(w, tmpSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, tmpSlot);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, valueSlot);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		getLocal(w, valueSlot);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/**
	 * Emits the {@code _store} handling of a fixed numbered accessor (e.g.
	 * {@code second}): if the operator at {@code offSlot} equals {@code target},
	 * evaluates the single argument, walks {@code cdrCount} cdrs into {@code targetSlot}
	 * and sets {@code fieldSlot} to 0 (car).
	 */
	private static void emitFixedAccessorTarget(WasmWriter w, int offSlot, int target, int argsSlot, int envSlot,
			int targetSlot, int fieldSlot, int cdrCount) {
		openSpecial(w, offSlot, target);
		emitEvalCar(w, argsSlot, envSlot);
		setLocal(w, targetSlot);
		for (int i = 0; i < cdrCount; i++) {
			emitCdrOf(w, targetSlot);
			setLocal(w, targetSlot);
		}
		i32(w, 0);
		setLocal(w, fieldSlot);
		w.write(Instruction.END);
	}

	/**
	 * Emits a loop that replaces {@code targetSlot} with its cdr {@code idxSlot} times
	 * (stopping at nil).
	 */
	private static void emitWalkCdrs(WasmWriter w, int targetSlot, int idxSlot) {
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		i32(w, 0);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.BR_IF, 1);
		getLocal(w, targetSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		emitCdrOf(w, targetSlot);
		setLocal(w, targetSlot);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Emits the {@code _store} handling of {@code car}/{@code cdr} and the
	 * {@code c[ad]+r} compositions (e.g. {@code cadr}). When the operator name in
	 * {@code strValSlot} (length {@code
	 * lenSlot}) matches the pattern, evaluates the single argument, applies the inner
	 * operations into {@code targetSlot}, and sets {@code fieldSlot} to 0 (the outer op
	 * is {@code a}) or 1 (it is {@code d}). Otherwise leaves {@code fieldSlot} unchanged.
	 */
	private static void emitCarCdrStoreTarget(WasmWriter w, int strValSlot, int lenSlot, int argsSlot, int envSlot,
			int targetSlot, int fieldSlot, int idxSlot, int validSlot) {
		// first/last byte check: len>=3 && arr[0]=='C' && arr[len-1]=='R'
		getLocal(w, lenSlot);
		i32(w, 3);
		w.write(Instruction.I32_GE_S);
		strByteAt(w, strValSlot, () -> i32(w, 0));
		i32(w, 0x43);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		strByteAt(w, strValSlot, () -> {
			getLocal(w, lenSlot);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
		});
		i32(w, 0x52);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		// scan middle bytes: valid = all in {'A','D'}
		i32(w, 1);
		setLocal(w, validSlot);
		i32(w, 1);
		setLocal(w, idxSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		getLocal(w, lenSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		i32(w, 0x41);
		w.write(Instruction.I32_NE);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		i32(w, 0x44);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		setLocal(w, validSlot);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, idxSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// if valid: build target and field
		getLocal(w, validSlot);
		w.write(Instruction.IF, 0x40);
		emitEvalCar(w, argsSlot, envSlot);
		setLocal(w, targetSlot);
		// apply inner ops (indices len-2 down to 2)
		getLocal(w, lenSlot);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, idxSlot);
		i32(w, 2);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, 1);
		strByteAt(w, strValSlot, () -> getLocal(w, idxSlot));
		i32(w, 0x41);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		emitCarOf(w, targetSlot);
		setLocal(w, targetSlot);
		w.write(Instruction.ELSE);
		emitCdrOf(w, targetSlot);
		setLocal(w, targetSlot);
		w.write(Instruction.END);
		getLocal(w, idxSlot);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, idxSlot);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// field = (arr[1] == 'D') ? 1 : 0
		i32(w, 0);
		setLocal(w, fieldSlot);
		strByteAt(w, strValSlot, () -> i32(w, 1));
		i32(w, 0x44);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		setLocal(w, fieldSlot);
		w.write(Instruction.END);
		w.write(Instruction.END); // end valid-if
		w.write(Instruction.END); // end first/last-if
	}

}
