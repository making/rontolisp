package am.ik.rontolisp.codegen.jvm;

import java.util.List;

import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * Compiles {@code (unwind-protect protected cleanup...)}: the cleanup forms run on every
 * exit from the protected form -- normal return, an error unwind and a {@code return}/
 * {@code return-from} non-local exit.
 *
 * <p>
 * Layout: the protected form's value is stored into a result local, the cleanup forms run
 * and a {@code goto} skips the handler; a catch-any exception-table entry covering the
 * protected region routes an error unwind to a handler that stores the throwable, runs
 * the cleanup forms and rethrows. Class version 50 verifies exception handlers without a
 * StackMapTable (the type-inference verifier computes handler frames itself), so no
 * stack-map bookkeeping is needed.
 *
 * <p>
 * The {@code return} exit path is a plain {@code goto} to the enclosing {@code %block}'s
 * exit (see {@link JvmReturnCompiler}), which would skip both copies above --
 * {@code JvmReturnCompiler} therefore compiles the cleanup forms of every escaped scope
 * inline before its jump, and records those ranges as holes that this scope's
 * exception-table entries exclude (a throw from an inlined cleanup must not re-enter the
 * scope's own handler and run the cleanup twice; it still lands in the handlers of outer
 * scopes, which is the CL unwinding order).
 *
 * <p>
 * The region is also how a special {@code let} restores its dynamic bindings on every
 * exit ({@link #compileRegion}, called by {@link JvmLetCompiler} with
 * {@code %dyn-restore} cleanups): the restore rides the same handler, the same
 * {@code return}/{@code go} inlining and the same holes, so a binding and a cleanup
 * nested either way around unwind in CL's innermost-first order.
 */
final class JvmUnwindProtectCompiler {

	private JvmUnwindProtectCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2) {
			throw new IllegalArgumentException(LispNames.UNWIND_PROTECT + " expects a protected form");
		}
		LispVal protectedForm = parts.get(1);
		List<LispVal> cleanups = parts.subList(2, parts.size());
		int savedNextLocal = ctx.nextLocal;
		// A return out of a cleanup leaves by the handler too, whose operand stack holds
		// the throwable alone: what the enclosing form had evaluated waits in locals, as
		// around a handler-case, and JvmReturnCompiler reloads it.
		JvmLispCompiler.Ctx.Spill spill = cleanups.stream().anyMatch(JvmUnwindProtectCompiler::spellsReturn)
				? ctx.spillOperandStack() : JvmLispCompiler.Ctx.Spill.EMPTY;
		if (!spill.isEmpty()) {
			ctx.spillScopes.push(new JvmLispCompiler.SpillScope(spill, ctx.blockTargets.size()));
		}
		compileRegion(() -> JvmExprCompiler.compileExpr(protectedForm, ctx, className), cleanups, ctx, className, true);
		if (!spill.isEmpty()) {
			ctx.spillScopes.pop();
			int resultSlot = ctx.allocTemp();
			ctx.body.astore(resultSlot);
			spill.restore(ctx);
			ctx.body.aload(resultSlot);
		}
		ctx.nextLocal = savedNextLocal;
	}

	/** Whether a form spells a {@code return} or {@code return-from}. */
	private static boolean spellsReturn(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.RETURN.equals(head.name()) || LispNames.RETURN_FROM.equals(head.name())) {
				return true;
			}
			if (LispNames.isQuote(head.name())) {
				return false;
			}
		}
		for (LispVal cur = form; cur instanceof LispCons cell; cur = cell.cdr()) {
			if (spellsReturn(cell.car())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Compiles a protected region: {@code body} emits the protected code, and the cleanup
	 * forms run on every exit from it -- the layout described on the class. The same
	 * region serves a special {@code let} ({@link JvmLetCompiler}), whose cleanups are
	 * the {@code %dyn-restore} forms restoring its dynamic bindings, so one mechanism
	 * covers every exit channel for both.
	 * @param body emits the protected code, leaving one value on the operand stack when
	 * {@code hasValue}, nothing otherwise
	 * @param cleanups the cleanup forms, compiled for effect on each exit path
	 * @param ctx the compilation context
	 * @param className the class being generated
	 * @param hasValue whether the protected code produces the region's value
	 */
	static void compileRegion(Runnable body, List<LispVal> cleanups, JvmLispCompiler.Ctx ctx, String className,
			boolean hasValue) {
		Region region = Region.open(cleanups, ctx, className, hasValue);
		body.run();
		region.close();
	}

	/**
	 * A protected region under construction: {@link #open} allocates the slots, pushes
	 * the scope and marks the start; the caller emits the protected code (possibly as
	 * items on the tail spine, {@link JvmBodyOutliner}); {@link #close} emits the normal
	 * exit, the handler and the exception-table entries. The two halves exist so a
	 * special {@code let}'s body can keep joining the spine: the closing half runs in the
	 * method that opened the region, after the last body item.
	 */
	static final class Region {

		private final List<LispVal> cleanups;

		private final JvmLispCompiler.Ctx ctx;

		private final String className;

		private final boolean hasValue;

		private final int savedNextLocal;

		private final int resultSlot;

		private final int excSlot;

		private final JvmLispCompiler.UnwindScope scope;

		private final MethodCode.Label start;

		private Region(List<LispVal> cleanups, JvmLispCompiler.Ctx ctx, String className, boolean hasValue) {
			this.cleanups = cleanups;
			this.ctx = ctx;
			this.className = className;
			this.hasValue = hasValue;
			this.savedNextLocal = ctx.nextLocal;
			// A special let's restores are stack-neutral (one getstatic / aload /
			// ThreadLocal.set triple per binding), so the body's value stays on the
			// operand stack under them and the result slot is spent only on user
			// cleanups, whose forms may push anything.
			this.resultSlot = hasValue && !dynRestoresOnly(cleanups) ? ctx.allocTemp() : -1;
			this.excSlot = ctx.allocTemp();
			this.scope = new JvmLispCompiler.UnwindScope(cleanups, ctx.blockTargets.size());
			ctx.unwindScopes.push(this.scope);
			this.start = ctx.body.newBoundLabel();
		}

		static Region open(List<LispVal> cleanups, JvmLispCompiler.Ctx ctx, String className, boolean hasValue) {
			return new Region(cleanups, ctx, className, hasValue);
		}

		void close() {
			JvmLispCompiler.Ctx ctx = this.ctx;
			MethodCode.Label end = ctx.body.newBoundLabel();
			ctx.unwindScopes.pop();
			if (this.resultSlot >= 0) {
				ctx.body.astore(this.resultSlot);
			}
			// Normal exit: run the cleanups, jump over the handler.
			compileCleanups(this.cleanups, ctx, this.className);
			MethodCode.Label gotoPos = ctx.body.newLabel();
			ctx.body.goto_(gotoPos);
			// Error unwind: store the throwable (the handler's operand stack holds only
			// it), run the cleanups, rethrow. A cleanup that itself throws replaces the
			// pending unwind (CL semantics: the newer exit wins). This path merges back
			// into the normal one only by a return the cleanup takes (compile spills for
			// that) -- it ends in a throw -- so operands live across the protected region
			// survive on the normal path and need no spill.
			MethodCode.Label handler = ctx.body.newBoundLabel();
			ctx.stack.enterHandler();
			ctx.body.astore(this.excSlot);
			compileCleanups(this.cleanups, ctx, this.className);
			ctx.body.aload(this.excSlot).athrow();
			ctx.body.labelBinding(gotoPos);
			if (this.resultSlot >= 0) {
				ctx.body.aload(this.resultSlot);
			}
			this.scope.catchAny(ctx.body, this.start, end, handler);
			ctx.nextLocal = this.savedNextLocal;
		}

	}

	/**
	 * Whether every cleanup is a special {@code let}'s {@code %dyn-restore} -- the one
	 * cleanup kind emitted stack-neutrally, so the region's value can stay on the operand
	 * stack while they run.
	 * @param cleanups the cleanup forms
	 * @return whether all are binding restores
	 */
	static boolean dynRestoresOnly(List<LispVal> cleanups) {
		if (cleanups.isEmpty()) {
			return false;
		}
		for (LispVal form : cleanups) {
			if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)
					|| !LispNames.DYN_RESTORE_INTERNAL.equals(head.name())) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Compiles the cleanup forms as statements, popping each value (a cleanup's value is
	 * discarded; the whole form yields the protected form's value).
	 *
	 * <p>
	 * A cleanup's value count is discarded with it: the {@code %mv-spill} channel the
	 * protected form published its SECONDARY values on is saved into a local across the
	 * whole cleanup sequence and written back after it, so
	 * {@code (unwind-protect (values 1 2 3) (release))} answers all three values however
	 * many {@code release} returns ({@code .kb/multiple-values.md}). Emitted only when
	 * the program has the spill global at all -- a program using no multiple-value
	 * operator never writes the channel, and stays byte-identical to one compiled before
	 * this. Every exit path routes through here (normal completion, the error-unwind
	 * handler and the copies {@link JvmReturnCompiler}/{@link JvmGoCompiler} inline at an
	 * escape), so the save covers the in-flight values of a {@code return-from} inside
	 * the protected form too.
	 */
	static void compileCleanups(List<LispVal> cleanups, JvmLispCompiler.Ctx ctx, String className) {
		if (cleanups.isEmpty()) {
			return;
		}
		JvmMvChannel spill = internalOnly(cleanups) ? null : ctx.mvChannel;
		int savedNextLocal = ctx.nextLocal;
		int spillSlot = -1;
		if (spill != null) {
			spillSlot = ctx.allocTemp();
			spill.emitLoad(ctx);
			ctx.body.astore(spillSlot);
		}
		for (LispVal form : cleanups) {
			JvmExprCompiler.compileForEffect(form, ctx, className);
		}
		if (spill != null) {
			ctx.body.aload(spillSlot);
			spill.emitStore(ctx);
			ctx.nextLocal = savedNextLocal;
		}
	}

	/**
	 * Compiles, where an exit leaves them, the cleanups of the scopes it escapes: the
	 * innermost scopes of the context, innermost first. Each cleanup is compiled with its
	 * own scope and the ones inside it off the context's stack -- they are left already
	 * -- so an exit the cleanup itself takes ({@code return-from}, {@code go}) runs the
	 * cleanups of the scopes still around it and not this one again: with the scope still
	 * open, the cleanup's exit compiled the cleanup inline again, without end
	 * ({@code (block b (unwind-protect (return-from b 1) (return-from b 2)))}).
	 * @param escaped the scopes the exit leaves, as the context's stack holds them
	 * @param holeStarts filled with where each scope's cleanup starts
	 */
	static void compileEscapedCleanups(List<JvmLispCompiler.UnwindScope> escaped, MethodCode.Label[] holeStarts,
			JvmLispCompiler.Ctx ctx, String className) {
		int left = 0;
		try {
			for (int i = 0; i < escaped.size(); i++) {
				holeStarts[i] = ctx.body.newBoundLabel();
				ctx.unwindScopes.pop();
				left++;
				compileCleanups(escaped.get(i).cleanupForms, ctx, className);
			}
		}
		finally {
			while (left > 0) {
				ctx.unwindScopes.push(escaped.get(--left));
			}
		}
	}

	/**
	 * Whether the cleanup sequence is the compiler's OWN bookkeeping rather than a user's
	 * cleanup forms -- the {@code (%hc-depth-dec)} a {@code handler-case} scope carries
	 * (an i32 counter adjustment) or the {@code (%dyn-restore ...)}s of a special
	 * {@code let}'s scope (a ThreadLocal write), neither of which can reach the
	 * {@code %mv-spill} channel. Such a scope skips the save/restore above, so a
	 * program's handler-case escape paths stay byte-identical to a build compiled before
	 * it existed, and a special {@code let} pays nothing for the channel.
	 * @param cleanups the cleanup forms
	 * @return whether every form is compiler-internal
	 */
	static boolean internalOnly(List<LispVal> cleanups) {
		for (LispVal form : cleanups) {
			if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)
					|| !(LispNames.HC_DEPTH_DEC_INTERNAL.equals(head.name())
							|| LispNames.DYN_RESTORE_INTERNAL.equals(head.name()))) {
				return false;
			}
		}
		return true;
	}

}
