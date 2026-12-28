package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.compiler.DefvarGuards;
import am.ik.rontolisp.compiler.StreamDesignators;
import am.ik.wasm.Instruction;

/**
 * Compiles the {@code defvar} special form. A top-level variable is stored in a plain
 * local, mirroring a top-level {@code setq}; the assignment is idempotent (Common Lisp
 * semantics): the initial value is bound only when the variable has not already been
 * bound -- decided at compile time from the top-level order, or, for a name
 * {@code compiler.DefvarGuards} answers, tested at run time. The form returns the
 * variable name symbol. {@code defparameter}/{@code defconstant} pass {@code force=true}
 * and always (re)bind the initial value.
 */
final class WasmDefvarCompiler {

	private WasmDefvarCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx, boolean force) {
		// Take the top-level emitter's offer to drop the name this form returns, if the
		// offer is for THIS form (compiler/ToplevelStatements,
		// .kb/toplevel-statement-values.md). Cleared here, before the init expression is
		// compiled, so a nested definer cannot take it and so the emitter can see that it
		// was taken.
		boolean emitName = true;
		if (ctx.valueDropped == cons) {
			ctx.valueDropped = null;
			emitName = false;
		}
		List<LispVal> parts = cons.toList();
		LispSymbol name = (LispSymbol) parts.get(1);
		Integer globalIndex = ctx.globalIndices.get(name.name());
		if (!force && parts.size() > 2 && ctx.guardedDefvars.contains(name.name())) {
			// A defvar the top-level order cannot decide stores only while the variable
			// -- the active binding -- holds the UNBOUND marker (compiler/DefvarGuards).
			WasmAsyncEmit.spine(DefvarGuards.guardedStore(cons), ctx);
			ctx.writer.write(Instruction.DROP);
		}
		else if (globalIndex != null) {
			// A top-level global: store into its module-level wasm global. defvar binds
			// only if not already bound (idempotent); defparameter/defconstant (force)
			// always rebind. definedGlobals tracks compile-time "already bound".
			if (!force && parts.size() > 2 && parts.get(2) instanceof LispNil
					&& !ctx.definedGlobals.contains(name.name()) && holdsNilOrItsValue(name.name(), ctx)) {
				ctx.definedGlobals.add(name.name());
			}
			else if (parts.size() > 2 && (force || !ctx.definedGlobals.contains(name.name()))) {
				// state-machine mode: the init is a spine child (empty stack)
				WasmAsyncEmit.spine(parts.get(2), ctx);
				// The tee stages the value for the eval mirror to read back, so it is
				// emitted only when the mirror is: a program that never evals would
				// otherwise pay a local.tee AND a local per top-level binding for a
				// reader that is not there.
				int tmpSlot = -1;
				if (WasmSetqCompiler.mirrorsGlobal(name.name(), ctx)) {
					tmpSlot = ctx.allocTemp();
					ctx.writer.write(Instruction.TEE_LOCAL);
					ctx.writer.writeUnsignedLeb128(tmpSlot);
				}
				ctx.writer.write(Instruction.SET_GLOBAL);
				ctx.writer.writeUnsignedLeb128(globalIndex);
				// Stack stays clean (SET_GLOBAL consumed the value, the mirror drops the
				// _store return).
				if (tmpSlot >= 0) {
					WasmSetqCompiler.mirrorGlobal(name.name(), tmpSlot, ctx);
				}
				ctx.definedGlobals.add(name.name());
			}
		}
		else if (parts.size() > 2 && (force || !(ctx.locals.containsKey(name.name())
				|| ctx.rawLocals.containsKey(name.name()) || ctx.f64Locals.containsKey(name.name())))) {
			WasmAsyncEmit.spine(parts.get(2), ctx);
			int slot = ctx.allocLocal(name.name(), parts.get(2));
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(slot);
			// Mirror the binding into the eval runtime's global env (no-op unless the
			// name has a global backing store and eval is used -- a defvar
			// without one is a lexical of this function body); the stack is left clean
			// (the SET_LOCAL consumed the value and mirrorGlobal drops the
			// _store return).
			WasmSetqCompiler.mirrorGlobal(name.name(), slot, ctx);
		}
		// defvar returns the variable name symbol -- unless the caller is dropping it.
		if (emitName) {
			WasmExprCompiler.compileExpr(new LispCons(ReaderSymbols.QUOTE, new LispCons(name, LispNil.INSTANCE)), ctx);
		}
	}

	/**
	 * Whether the first top-level {@code (defvar name nil)} of a name has nothing to
	 * store: its module global holds the {@code ref.null} -- nil -- it is declared with,
	 * or a value a {@code defvar} keeps. A {@code defvar} {@code compiler.DefvarGuards}
	 * leaves to the compile-time decision runs where nothing but the straight-line
	 * top-level definers can have stored the name, and those mark it defined; so here the
	 * name holds its start: the declared nil, or what {@code _start} seeded -- kept, as a
	 * bound variable's value is. Not where the start is the UNBOUND marker
	 * ({@link WasmLispCompiler.Ctx#unboundGlobals}: the guarded names, the valueless
	 * ones, the ones a {@code progv} can unbind), nor a standard stream variable, nor a
	 * name the eval runtime's mirror holds too. A Java program defines every static
	 * field, flag, class object and constant string so, and a start-up image every global
	 * it then sets: a {@code ref.null; global.set} each.
	 */
	private static boolean holdsNilOrItsValue(String name, WasmLispCompiler.Ctx ctx) {
		return !ctx.unbindsSpecials && !ctx.unboundGlobals.contains(name)
				&& !StreamDesignators.standardStreamDefaults().containsKey(name)
				&& !WasmSetqCompiler.mirrorsGlobal(name, ctx);
	}

}
