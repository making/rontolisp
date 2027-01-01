package am.ik.rontolisp.codegen.wasm;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import org.jspecify.annotations.Nullable;

/**
 * Compiles {@code (unwind-protect protected cleanup...)} on the wasm-GC backend (EH mode
 * only): the cleanup forms run on every exit from the protected form -- normal
 * completion, a {@code $lisp-cond} unwind (or any other exception passing through, e.g. a
 * {@code %signal-cond} rethrow) and a {@code return} non-local exit.
 *
 * <p>
 * Layout, outermost first: {@code block $done (result (ref null eq))} holds the whole
 * form's value; an optional {@code block $tramp (result (ref null eq))} is the
 * return-exit trampoline (emitted only when an enclosing {@code %block} exists, i.e. a
 * {@code return} could escape); {@code block $u (result (ref null eq) (ref null exn))} is
 * the landing pad of a {@code try_table (catch_ref $lisp-cond $u)} over the protected
 * form, joined -- in a program that lowers cross-lambda exits -- by a {@code catch_ref}
 * of the block-exit tag on the same label. Normal completion reaches the same label with
 * the value and a null exception, so the cleanups are written once: they run over the two
 * on the operand stack, {@code br_on_null $done} leaves with the value where there was no
 * exception, and {@code throw_ref} sends the one there was on (a cleanup that itself
 * throws replaces the pending unwind -- the CL "newer exit wins"). The cleanups read the
 * function's locals as the throw left them, an assignment the protected form made
 * included. A {@code --report-locations} frame notes the payload in front of the cleanups
 * and keeps the two ways out apart ({@link #openNotedLanding}). Any other exception, a
 * JavaScript host's, passes the region by, as an exit a host makes of one has to. On an
 * escaped {@code return} the trampoline landing receives the return value, runs the
 * cleanups and branches onward to the next escaped scope's trampoline (or the target
 * {@code %block}), innermost first -- the CL unwinding order. Because the trampoline is
 * lexically outside the try_table, a throw from an inlined cleanup cannot re-enter this
 * scope's own handler: the structural equivalent of the JVM {@code holes} mechanism. A
 * protected form holding a named {@code return-from} gets a second one,
 * {@code block $ntramp}, inside {@code $tramp}: the exit stores its target block in a
 * selector local and branches there, and the landing runs the cleanups and goes on toward
 * each target the exits named ({@link WasmReturnFromCompiler#exit}).
 *
 * <p>
 * The region is also how a special {@code let} restores its dynamic bindings on every
 * exit ({@link #compileRegion}, called by {@link WasmLetCompiler} with
 * {@code %dyn-restore} cleanups): the restore rides the same landing pads and the same
 * trampoline cascade, so a binding and a cleanup nested either way around unwind in CL's
 * innermost-first order ({@code .kb/dynamic-special-variables.md}).
 */
final class WasmUnwindProtectCompiler {

	private WasmUnwindProtectCompiler() {
	}

	static void compile(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2) {
			throw new IllegalArgumentException(LispNames.UNWIND_PROTECT + " expects a protected form");
		}
		LispVal protectedForm = parts.get(1);
		List<LispVal> cleanups = parts.subList(2, parts.size());
		if (cleanups.isEmpty()) {
			WasmAsyncEmit.spine(protectedForm, ctx);
			return;
		}
		if (ctx.asyncResume != null) {
			for (LispVal cleanup : cleanups) {
				if (WasmAwaitAnalysis.countAwaits(cleanup) > 0) {
					// the user-approved v1 restriction: a suspension skips cleanups (and
					// re-arms them on re-entry), so a cleanup itself cannot suspend
					throw new UnsupportedOperationException(
							"rontolisp:await inside an " + LispNames.UNWIND_PROTECT + " cleanup form is not supported");
				}
			}
		}
		// State-machine mode: the protected form is a spine child; a suspension inside
		// it returns straight out (skipping the cleanups) and the resume re-enters this
		// try_table from the top, re-arming them.
		compileRegion(() -> WasmAsyncEmit.spine(protectedForm, ctx), cleanups, ctx, true,
				WasmReturnFromCompiler.holdsNamedExit(protectedForm));
	}

	/**
	 * Compiles a protected region: {@code body} emits the protected code (leaving one
	 * {@code (ref null eq)} on the stack), and the cleanup forms run on every exit from
	 * it -- the layout described on the class. The same region serves a special
	 * {@code let} ({@link WasmLetCompiler}), whose cleanups are the {@code %dyn-restore}
	 * forms restoring its dynamic bindings, so one mechanism covers every exit channel
	 * for both.
	 * @param body emits the protected code
	 * @param cleanups the cleanup forms, compiled for effect on each exit path
	 * @param ctx the compilation context
	 * @param catching whether the region catches (EH mode: the {@code try_table} and its
	 * landing pads are emitted). Without it only the {@code return} trampoline remains --
	 * outside EH mode an error is a trap and no throw can cross the region, and with no
	 * enclosing plain-{@code return} boundary either, the body and its cleanups are
	 * emitted bare
	 * @param namedExits whether a named {@code return-from} can leave the body: it gets
	 * the named trampoline, which only a catching region needs
	 */
	static void compileRegion(Runnable body, List<LispVal> cleanups, WasmLispCompiler.Ctx ctx, boolean catching,
			boolean namedExits) {
		// block $tramp (result (ref null eq)) -- the return-exit trampoline, only when
		// an enclosing plain-return boundary exists (otherwise no return can escape
		// this scope; a named return-from inlines its escaped cleanups instead).
		boolean needTrampoline = WasmReturnCompiler.findPlainTarget(ctx) != null;
		if (!catching && !needTrampoline) {
			// Nothing can leave the body but a lexical return-from/go, and those inline
			// the escaped scopes' cleanups at the exit site.
			ctx.unwindScopes.push(new WasmLispCompiler.UnwindScope(cleanups, ctx.blockMarkers.size(), -1));
			body.run();
			ctx.unwindScopes.pop();
			compileCleanups(cleanups, ctx);
			return;
		}
		// block $done (result (ref null eq)) -- the region's value.
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeRefType(true, Type.EQ);
		ctx.wasmCtrlDepth++;
		int doneDepth = ctx.wasmCtrlDepth;
		int trampolineDepth = -1;
		int continueDepth = -1;
		if (needTrampoline) {
			continueDepth = continueTargetDepth(ctx);
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.writeRefType(true, Type.EQ);
			ctx.wasmCtrlDepth++;
			trampolineDepth = ctx.wasmCtrlDepth;
		}
		// block $ntramp (result (ref null eq)) -- the named exits' trampoline
		boolean named = catching && namedExits;
		int namedDepth = -1;
		int selectorSlot = -1;
		if (named) {
			selectorSlot = ctx.allocTemp();
			neverSuspendedOver(selectorSlot, ctx);
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.writeRefType(true, Type.EQ);
			ctx.wasmCtrlDepth++;
			namedDepth = ctx.wasmCtrlDepth;
		}
		@Nullable NotedLanding noted = null;
		if (catching && ctx.ucFrame != null) {
			noted = openNotedLanding(ctx);
		}
		else if (catching) {
			// block $u (result (ref null eq) (ref null exn)) -- the landing pad; then
			// try_table (result (ref null eq)) (catch_ref $lisp-cond $u) [(catch_ref
			// $block-exit $u)]. Catch labels are resolved without the try_table's own
			// label, so label 0 is block $u.
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.writeSignedLeb128(ctx.caughtTypeIndex);
			ctx.wasmCtrlDepth++;
			ctx.writer.write(Instruction.TRY_TABLE);
			ctx.writer.writeRefType(true, Type.EQ);
			ctx.writer.writeUnsignedLeb128(ctx.blockExitTag ? 2 : 1);
			ctx.writer.write(Instruction.CATCH_REF);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
			ctx.writer.writeUnsignedLeb128(0);
			if (ctx.blockExitTag) {
				ctx.writer.write(Instruction.CATCH_REF);
				ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TAG_BLOCK_EXIT);
				ctx.writer.writeUnsignedLeb128(0);
			}
			ctx.wasmCtrlDepth++;
		}
		WasmLispCompiler.UnwindScope scope = new WasmLispCompiler.UnwindScope(cleanups, ctx.blockMarkers.size(),
				trampolineDepth, namedDepth, selectorSlot, new java.util.ArrayList<>());
		ctx.unwindScopes.push(scope);
		body.run();
		ctx.unwindScopes.pop();
		if (catching) {
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END); // try_table
		}
		if (catching && noted == null) {
			// One copy of the cleanups for both ways out: the normal exit reaches the
			// landing pad with the value and no exception, a throw with the payload and
			// the exception, and both stay under the cleanups. A throw from a cleanup
			// propagates outward instead (it cannot re-enter this scope's try_table,
			// which is already exited).
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EXNREF);
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END); // block $u
			compileCleanups(cleanups, ctx);
			ctx.writer.write(Instruction.BR_ON_NULL);
			ctx.writer.writeUnsignedLeb128(ctx.wasmCtrlDepth - doneDepth);
			ctx.writer.write(Instruction.THROW_REF);
		}
		else {
			// Normal exit: the cleanups over the value, then past the landing pad.
			compileCleanups(cleanups, ctx);
			ctx.writer.write(Instruction.BR);
			ctx.writer.writeUnsignedLeb128(ctx.wasmCtrlDepth - doneDepth);
			if (noted != null) {
				closeNotedLanding(noted, cleanups, ctx);
			}
		}
		if (named) {
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END); // block $ntramp -- the exit's value is on
												// the stack
			namedLanding(scope, cleanups, ctx);
		}
		if (needTrampoline) {
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END); // block $tramp
			// Return landing: the escaped return's value is on the stack; run the
			// cleanups and continue the exit toward the target %block, through the
			// next escaped scope's trampoline when one encloses this one.
			compileCleanups(cleanups, ctx);
			ctx.writer.write(Instruction.BR);
			ctx.writer.writeUnsignedLeb128(ctx.wasmCtrlDepth - continueDepth);
		}
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END); // block $done
	}

	/**
	 * What {@link #openNotedLanding} opened: the depth markers of the blocks around its
	 * landing pad ({@code -1} in a program without the block-exit tag), and the local
	 * that takes the payload.
	 */
	private record NotedLanding(int rethrowDepth, int blockExitDepth, int payloadSlot) {
	}

	/**
	 * Opens the {@code try_table} of a region in a {@code --report-locations} frame. Its
	 * pad notes the payload of a condition before the cleanups move the position locals
	 * ({@link WasmUncaughtLocations#notePad}), so it takes the payload in a local: one
	 * landing block per tag the program can throw, both going on in {@code block $rethrow
	 * (result i32)}, whose value names the tag the payload is thrown on again.
	 */
	private static NotedLanding openNotedLanding(WasmLispCompiler.Ctx ctx) {
		boolean twoTags = ctx.blockExitTag;
		int rethrowDepth = -1;
		int blockExitDepth = -1;
		if (twoTags) {
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.write(Type.I32);
			ctx.wasmCtrlDepth++;
			rethrowDepth = ctx.wasmCtrlDepth;
			ctx.writer.write(Instruction.BLOCK);
			ctx.writer.writeRefType(true, Type.EQ);
			ctx.wasmCtrlDepth++;
			blockExitDepth = ctx.wasmCtrlDepth;
		}
		int payloadSlot = ctx.allocTemp();
		// block $u (result (ref null eq)) -- the $lisp-cond landing pad.
		ctx.writer.write(Instruction.BLOCK);
		ctx.writer.writeRefType(true, Type.EQ);
		ctx.wasmCtrlDepth++;
		// try_table (result (ref null eq)) (catch $lisp-cond $u) [(catch $block-exit
		// $bx)]: label 0 is block $u here and $bx (one level out) is label 1.
		ctx.writer.write(Instruction.TRY_TABLE);
		ctx.writer.writeRefType(true, Type.EQ);
		ctx.writer.writeUnsignedLeb128(twoTags ? 2 : 1);
		ctx.writer.write(Instruction.CATCH);
		ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
		ctx.writer.writeUnsignedLeb128(0);
		if (twoTags) {
			ctx.writer.write(Instruction.CATCH);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TAG_BLOCK_EXIT);
			ctx.writer.writeUnsignedLeb128(ctx.wasmCtrlDepth - blockExitDepth);
		}
		ctx.wasmCtrlDepth++;
		return new NotedLanding(rethrowDepth, blockExitDepth, payloadSlot);
	}

	/**
	 * The landing of {@link #openNotedLanding}'s region, behind its normal exit: the
	 * payload in its local and noted, one copy of the cleanups, and the payload thrown
	 * again on its tag. Never falls through.
	 */
	private static void closeNotedLanding(NotedLanding landing, List<LispVal> cleanups, WasmLispCompiler.Ctx ctx) {
		int payloadSlot = landing.payloadSlot();
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END); // block $u -- the payload is on the stack
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(payloadSlot);
		WasmUncaughtLocations.notePad(ctx, payloadSlot);
		if (landing.rethrowDepth() < 0) {
			compileCleanups(cleanups, ctx);
			rethrow(payloadSlot, WasmLispCompiler.TAG_LISP_COND, ctx);
			return;
		}
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(0);
		ctx.writer.write(Instruction.BR);
		ctx.writer.writeUnsignedLeb128(ctx.wasmCtrlDepth - landing.rethrowDepth());
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END); // block $bx -- the payload is on the stack
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(payloadSlot);
		WasmUncaughtLocations.resyncPad(ctx);
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(1);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END); // block $rethrow -- the tag kind is on the
											// stack
		compileCleanups(cleanups, ctx);
		ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.wasmCtrlDepth++;
		rethrow(payloadSlot, WasmLispCompiler.TAG_BLOCK_EXIT, ctx);
		ctx.writer.write(Instruction.ELSE);
		rethrow(payloadSlot, WasmLispCompiler.TAG_LISP_COND, ctx);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END); // if
		ctx.writer.write(Instruction.UNREACHABLE);
	}

	private static void rethrow(int payloadSlot, int tag, WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(payloadSlot);
		ctx.writer.write(Instruction.THROW);
		ctx.writer.writeUnsignedLeb128(tag);
	}

	/**
	 * The named trampoline's landing: the value of the exit in a local, the cleanups,
	 * then on toward the block the selector names -- through the next scope's named
	 * trampoline when it too lies inside that block. Never falls through.
	 */
	private static void namedLanding(WasmLispCompiler.UnwindScope scope, List<LispVal> cleanups,
			WasmLispCompiler.Ctx ctx) {
		List<WasmLispCompiler.BlockMarker> targets = scope.namedTargets();
		if (targets.isEmpty()) {
			// no exit came this way: the landing is never reached
			ctx.writer.write(Instruction.UNREACHABLE);
			return;
		}
		int valueSlot = ctx.allocTemp();
		neverSuspendedOver(valueSlot, ctx);
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writer.writeUnsignedLeb128(valueSlot);
		compileCleanups(cleanups, ctx);
		for (int i = 0; i < targets.size(); i++) {
			WasmLispCompiler.BlockMarker target = targets.get(i);
			boolean last = i == targets.size() - 1;
			if (!last) {
				ctx.writer.write(Instruction.GET_LOCAL);
				ctx.writer.writeUnsignedLeb128(scope.selectorSlot());
				WasmReturnFromCompiler.selector(WasmReturnCompiler.blockStackDepthOf(ctx, target), ctx);
				ctx.writer.write(Instruction.REF_EQ);
				ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
				ctx.wasmCtrlDepth++;
			}
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(valueSlot);
			WasmReturnFromCompiler.exit(target, ctx.unwindScopes, ctx);
			if (!last) {
				ctx.wasmCtrlDepth--;
				ctx.writer.write(Instruction.END); // if
			}
		}
	}

	/**
	 * Tells a resumable body that no suspend site has to keep a local: an exit writes it
	 * and its landing reads it, with nothing between them but cleanups, which cannot
	 * suspend.
	 */
	private static void neverSuspendedOver(int slot, WasmLispCompiler.Ctx ctx) {
		if (ctx.asyncResume != null) {
			ctx.asyncResume.deadSlots.set(slot);
		}
	}

	/**
	 * Computes the {@code wasmCtrlDepth} marker the exit trampoline continues to once its
	 * own cleanups have run: the enclosing unwind scope's trampoline when that scope is
	 * also escaped by the same {@code return} (it was entered inside the return's target
	 * block), otherwise the return's target block itself -- the nearest enclosing
	 * plain-{@code return} boundary, skipping named blocks the plain signal passes
	 * through. Must be called BEFORE this scope pushes itself, and only when a
	 * plain-return boundary encloses (the {@code needTrampoline} guard).
	 * @param ctx the compilation context
	 * @return the continuation label's depth marker
	 */
	static int continueTargetDepth(WasmLispCompiler.Ctx ctx) {
		WasmLispCompiler.BlockMarker plain = java.util.Objects.requireNonNull(WasmReturnCompiler.findPlainTarget(ctx));
		WasmLispCompiler.UnwindScope enclosing = ctx.unwindScopes.peek();
		if (enclosing != null && enclosing.blockDepth() >= WasmReturnCompiler.blockStackDepthOf(ctx, plain)) {
			return enclosing.trampolineDepth();
		}
		return plain.depth();
	}

	/**
	 * Compiles the cleanup forms as statements, dropping each value (a cleanup's value is
	 * discarded; the whole form yields the protected form's value). Safe to run with
	 * extra values (the exnref / the return value) beneath on the operand stack.
	 *
	 * <p>
	 * A cleanup's value count is discarded with it: the {@code %mv-spill} channel the
	 * protected form published its SECONDARY values on is saved into a local across the
	 * whole cleanup sequence and written back after it, so
	 * {@code (unwind-protect (values 1 2 3) (release))} answers all three values however
	 * many {@code release} returns ({@code .kb/multiple-values.md}). Emitted only when
	 * the program has the spill global at all -- a program using no multiple-value
	 * operator never writes the channel, and stays byte-identical to one compiled before
	 * this. Every exit path routes through here (normal completion, the exception landing
	 * and the return trampoline, plus the copies {@link WasmTagbodyCompiler} /
	 * {@link WasmReturnFromCompiler} inline at an escape), so the save covers the
	 * in-flight values of a {@code return-from} inside the protected form too. A local,
	 * not the operand stack: the landing pads run with an exnref / the return value
	 * beneath them.
	 */
	static void compileCleanups(List<LispVal> cleanups, WasmLispCompiler.Ctx ctx) {
		if (cleanups.isEmpty()) {
			return;
		}
		Integer spillGlobal = internalOnly(cleanups) ? null : ctx.globalIndices.get(LispNames.MV_SPILL);
		int spillSlot = -1;
		if (spillGlobal != null) {
			spillSlot = ctx.allocTemp();
			ctx.writer.write(Instruction.GET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(spillGlobal);
			ctx.writer.write(Instruction.SET_LOCAL);
			ctx.writer.writeUnsignedLeb128(spillSlot);
		}
		for (LispVal form : cleanups) {
			// A special let's binding restore is always a statement: the restore alone,
			// no nil to drop.
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DYN_RESTORE_INTERNAL.equals(head.name())) {
				WasmLetCompiler.emitRestoreForEffect(cons, ctx);
				continue;
			}
			WasmExprCompiler.compileExpr(form, ctx);
			ctx.writer.write(Instruction.DROP);
		}
		if (spillGlobal != null) {
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(spillSlot);
			ctx.writer.write(Instruction.SET_GLOBAL);
			ctx.writer.writeUnsignedLeb128(spillGlobal);
		}
	}

	/**
	 * Whether the cleanup sequence is the compiler's OWN bookkeeping rather than a user's
	 * cleanup forms -- the {@code (%hc-depth-dec)} a {@code handler-case} scope carries
	 * (an i32 counter adjustment) or the {@code (%dyn-restore ...)}s of a special
	 * {@code let}'s scope (a global or task-slot write), neither of which can reach the
	 * {@code %mv-spill} channel. Such a scope skips the save/restore above, so a
	 * program's handler-case escape paths stay byte-identical to a build compiled before
	 * it existed, and a special {@code let} pays nothing for the channel.
	 * @param cleanups the cleanup forms
	 * @return whether every form is compiler-internal
	 */
	private static boolean internalOnly(List<LispVal> cleanups) {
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
