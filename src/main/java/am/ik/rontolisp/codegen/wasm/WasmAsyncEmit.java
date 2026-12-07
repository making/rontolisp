package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.compiler.SplicedComponentGroups;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * The shared emission machinery of the {@code --component} async state machines. An
 * {@code rontolisp:async-defun}/ {@code async-lambda} (and a top level that awaits)
 * compiles into an <strong>entry + resume</strong> pair:
 *
 * <ul>
 * <li>The <em>entry</em> keeps the function's public signature. It allocates the spill
 * array and a pending {@code TYPE_FUTURE}, packs both (plus the closure environment) into
 * a {@code TYPE_ASYNC_FRAME}, and eagerly calls the resume with state 0 inside a
 * {@code try_table (catch $lisp-cond)}: a normal completion settles the future, a
 * suspension (the resume returned its own frame -- the unforgeable suspend sentinel)
 * leaves it pending, and an escaping condition rejects it (the error re-signals at
 * {@code await}, matching the interpreter and the JVM).</li>
 * <li>The <em>resume</em> is an ordinary arity-1 function in the dispatch table (so a
 * settling future can wake it through a plain {@code TYPE_CLOSURE} waiter): parameter 0
 * is the frame, parameter 1 is unused (an await landing re-polls its spilled future),
 * local 2 is the {@code $rt} resume-target state (i32), and the original parameters and
 * temporaries follow from slot 3, each with its own index in the frame's spill array. The
 * prologue restores every local a suspend site needs and jumps -- structurally, through
 * per-structure range guards emitted by the form compilers -- to the target state, so
 * every {@code try_table} on the path is re-entered from the top and the EH context is
 * re-established (the v1 requirement).</li>
 * </ul>
 *
 * A local a suspend site needs is in its spill slot there: stored at each site that needs
 * it, or after each of its writes when it has fewer writes than such sites
 * ({@link am.ik.wasm.WasmMirroredLocals}, which decides once the body is complete).
 *
 * A suspension is a plain wasm {@code return} of the frame: legal at every await because
 * awaits only compile at spine positions (empty operand stack -- the
 * {@link WasmAwaitNormalizer} hoist plus the {@code asyncSpine} check), and it skips
 * {@code unwind-protect} cleanups by construction (they re-arm on re-entry). The one
 * global it must repair is the handler-depth counter, decremented once per enclosing
 * {@code handler-case} protected region at the suspend site.
 */
final class WasmAsyncEmit {

	private WasmAsyncEmit() {
	}

	/** Resume-function slot of the {@code $rt} resume-target local (i32). */
	static final int RT_SLOT = 2;

	/**
	 * Resume-function slot of the frame as the frame's own type, read once from the first
	 * parameter: no read or write of a field casts it again.
	 */
	static final int FRAME_SLOT = 3;

	/**
	 * Resume-function slot of the frame's spill array as the array's own type, read once:
	 * no store or restore of a mirrored local casts it again.
	 */
	static final int ARRAY_SLOT = 4;

	/**
	 * First resume-function slot mirrored by the frame's spill array; the frame's own
	 * {@link WasmFutureRuntimeBuilder.HandlerState} takes the slots below it, and those
	 * of the two typed locals above stay empty.
	 */
	static final int SPILL_BASE = 5;

	/**
	 * What restoring one local costs a resume's prologue, in bytes: its size counts
	 * toward the budget of a top-level resume with what the body costs.
	 */
	private static final int RESTORE_BYTES = 10;

	/**
	 * What storing one local in the spill array costs, in bytes, at most: what a suspend
	 * site's stores count toward that budget before the placement makes them.
	 */
	private static final int STORE_BYTES = 10;

	/**
	 * The compiled resume half of an async function.
	 *
	 * @param funcId its funcId
	 * @param funcIndex its function index
	 * @param localCount its final local count, the entry's spill-array size
	 * @param statementsTaken how many statements of its body a top-level piece compiled
	 */
	record Resume(int funcId, int funcIndex, int localCount, int statementsTaken) {
	}

	/**
	 * Compiles a resume body and registers it in the lambda table (so the dispatch
	 * function can wake it), returning its identity and final local count (the entry's
	 * spill-array size).
	 * @param proto a context supplying the shared compilation state
	 * @param paramNames the async function's parameter names
	 * @param bodyExprs the async body
	 * @param freeVarNames the captured variables (an async-lambda's; empty for defuns and
	 * the top level)
	 * @param topLevel whether this is the implicit top-level async function
	 * @param frame the {@code --report-locations} frame the body runs in, or {@code null}
	 * ({@link WasmUncaughtLocations})
	 * @return the resume identity
	 */
	static Resume compileResume(WasmLispCompiler.Ctx proto, List<String> paramNames, List<LispVal> bodyExprs,
			List<String> freeVarNames, boolean topLevel, WasmUncaughtLocations.@Nullable Spec frame) {
		return compileResume(proto, paramNames, bodyExprs, freeVarNames, topLevel, false, frame);
	}

	private static Resume compileResume(WasmLispCompiler.Ctx proto, List<String> paramNames, List<LispVal> bodyExprs,
			List<String> freeVarNames, boolean topLevel, boolean topLevelPiece,
			WasmUncaughtLocations.@Nullable Spec frame) {
		int funcId = proto.nextFuncId[0]++;
		int funcIndex = proto.userFuncBase + proto.numDefuns + proto.lambdaDecls.size();
		int lambdaIdx = proto.lambdaDecls.size();
		// Reserve the slot first: lambdas discovered while compiling the body append
		// after it, keeping every funcIndex consistent.
		proto.lambdaDecls.add(new WasmLispCompiler.LambdaInfo(funcId, "_async_resume_" + funcId,
				List.of("%resume-value"), false, List.of(), List.of(), funcIndex, new byte[] { 0x00, 0x00, 0x0b }));
		proto.indirectCallArities.add(1);

		ByteArrayOutputStream bodyBuf = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter bodyWriter = new WasmWriter(bodyBuf);
		WasmLispCompiler.Ctx ctx = freshCtx(proto, bodyWriter, bodyBuf);
		WasmLispCompiler.AsyncResume asyncResume = new WasmLispCompiler.AsyncResume(funcId);
		asyncResume.topLevelPiece = topLevelPiece;
		ctx.asyncResume = asyncResume;
		ctx.topLevel = topLevel;
		for (int i = 0; i < paramNames.size(); i++) {
			ctx.locals.put(paramNames.get(i), SPILL_BASE + i);
		}
		ctx.nextLocal = SPILL_BASE + paramNames.size();
		int envSlot = -1;
		if (!freeVarNames.isEmpty()) {
			envSlot = ctx.allocTemp();
			// The prologue re-loads it from the frame.
			asyncResume.deadSlots.set(envSlot);
			ctx.closureEnvSlot = envSlot;
			Map<String, Integer> captures = new HashMap<>();
			for (int i = 0; i < freeVarNames.size(); i++) {
				captures.put(freeVarNames.get(i), i);
			}
			ctx.captures = captures;
		}
		else {
			ctx.closureEnvSlot = -1;
		}
		// The spill array is the typed slot the prologue loads. The future every await
		// polls is declared before the body, so before every region: a landing pad keeps
		// it as it keeps any local declared ahead of it, and an await writes it before it
		// reads it.
		asyncResume.spillArraySlot = ARRAY_SLOT;
		asyncResume.futureSlot = ctx.allocTemp();
		asyncResume.deadSlots.set(asyncResume.futureSlot);
		Set<String> capturedVars = WasmLandingPad.regionAssignedVars(bodyExprs, new HashSet<>(paramNames),
				ctx.regionMemo);
		capturedVars.addAll(FreeVarAnalyzer.findCapturedVars(bodyExprs, new HashSet<>(paramNames),
				proto.functions.keySet(), ctx.captureMemo));
		ctx.boxedVars = capturedVars;
		// Opened after every parameter and capture slot exists: its locals are mirrored
		// by the spill array like any other, so a resumed segment still knows its line.
		WasmUncaughtLocations.open(ctx, frame);
		compileGuardedProgn(bodyExprs, ctx);
		Integer spillGlobal = ctx.globalIndices.get(LispNames.MV_SPILL);
		if (spillGlobal != null && !topLevel) {
			// The body completed (a suspension leaves through its await's own return):
			// the channel holds the body's extra values -- its tail settled them -- and
			// they go into the frame's future, which the entry or the waking scheduler
			// settles with the primary left on the stack; _future_poll publishes them at
			// the await.
			frameField(bodyWriter, ctx, 2);
			bodyWriter.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			bodyWriter.writeHeapType(ctx.futureTypeIndex);
			bodyWriter.write(Instruction.GET_GLOBAL);
			bodyWriter.writeUnsignedLeb128(spillGlobal);
			bodyWriter.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
			bodyWriter.writeUnsignedLeb128(ctx.futureTypeIndex);
			bodyWriter.writeUnsignedLeb128(3);
		}
		WasmUncaughtLocations.close(ctx);
		bodyWriter.write(Instruction.END);

		// Where each local a site needs is stored: at its sites, or after each of its
		// writes when it has fewer of those -- a captured parameter's boxing on the first
		// segment is one -- so a local bound once costs no site that needs it.
		int arr = asyncResume.spillArraySlot;
		boolean[] boxedParam = new boolean[paramNames.size()];
		int[] boxings = new int[SPILL_BASE + paramNames.size()];
		for (int i = 0; i < paramNames.size(); i++) {
			boxedParam[i] = capturedVars.contains(paramNames.get(i));
			boxings[SPILL_BASE + i] = boxedParam[i] ? 1 : 0;
		}
		byte[] body = bodyBuf.toByteArray();
		java.util.BitSet writeThrough = new java.util.BitSet();
		if (!asyncResume.sites.isEmpty()) {
			am.ik.wasm.WasmMirroredLocals.Placement placement = am.ik.wasm.WasmMirroredLocals.place(body,
					asyncResume.sites, carries(ctx), boxings, slot -> spillStore(arr, slot));
			moveOffsets(ctx, placement);
			body = placement.code();
			writeThrough = placement.writeThrough();
		}

		// Prologue, built now that the suspend sites are known: $rt = frame.state,
		// restore the parameters and -- on a resumed segment, the first finding null in
		// both -- every local a site needs, re-load the closure environment, and box the
		// captured parameters on the very first segment only.
		ByteArrayOutputStream prologueBuf = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter p = new WasmWriter(prologueBuf);
		WasmLispCompiler.Ctx prologueCtx = freshCtx(proto, p, prologueBuf);
		p.write(Instruction.GET_LOCAL);
		p.writeUnsignedLeb128(0);
		p.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		p.writeHeapType(ctx.frameTypeIndex);
		p.write(Instruction.SET_LOCAL);
		p.writeUnsignedLeb128(FRAME_SLOT);
		frameField(p, ctx, 0);
		p.write(Instruction.SET_LOCAL);
		p.writeUnsignedLeb128(RT_SLOT);
		// Without a site the spill array is read only for the parameters, from the frame.
		int restoreFrom = asyncResume.sites.isEmpty() ? -1 : arr;
		if (restoreFrom >= 0) {
			frameField(p, ctx, 1);
			p.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			p.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
			p.write(Instruction.SET_LOCAL);
			p.writeUnsignedLeb128(arr);
		}
		for (int slot = SPILL_BASE; slot < SPILL_BASE + paramNames.size(); slot++) {
			restore(p, ctx, restoreFrom, slot);
		}
		int firstLocal = asyncResume.spilledSlots.nextSetBit(SPILL_BASE + paramNames.size());
		if (firstLocal >= 0) {
			p.write(Instruction.GET_LOCAL);
			p.writeUnsignedLeb128(RT_SLOT);
			p.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			for (int slot = firstLocal; slot >= 0; slot = asyncResume.spilledSlots.nextSetBit(slot + 1)) {
				restore(p, ctx, restoreFrom, slot);
			}
			p.write(Instruction.END);
		}
		if (envSlot >= 0) {
			frameField(p, ctx, 3);
			p.write(Instruction.SET_LOCAL);
			p.writeUnsignedLeb128(envSlot);
		}
		boolean anyBoxed = false;
		for (boolean boxed : boxedParam) {
			anyBoxed |= boxed;
		}
		if (anyBoxed) {
			p.write(Instruction.GET_LOCAL);
			p.writeUnsignedLeb128(RT_SLOT);
			p.write(Instruction.I32_EQZ);
			p.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			for (int i = 0; i < paramNames.size(); i++) {
				if (boxedParam[i]) {
					WasmEmitHelper.emitBoxLocal(prologueCtx, SPILL_BASE + i);
					if (writeThrough.get(SPILL_BASE + i)) {
						p.write(spillStore(arr, SPILL_BASE + i));
					}
				}
			}
			p.write(Instruction.END);
		}

		// Assemble: local declaration ([1 x i32][N x (ref null eq)], then the i64 and
		// typed scratch locals the body named) + prologue + body, its i64 placeholders
		// resolved and its landing-pad pushes narrowed to the locals live after each pad
		// (WasmLandingPad.narrowCarries).
		byte[] bytes = WasmLispCompiler.assembleEntry(ctx, List.of(Type.I32),
				List.of(ctx.frameTypeIndex, WasmLispCompiler.TYPE_HASH_BUCKETS), ctx.nextLocal - SPILL_BASE,
				prologueBuf.toByteArray(), body);
		proto.lambdaDecls.set(lambdaIdx, new WasmLispCompiler.LambdaInfo(funcId, "_async_resume_" + funcId,
				List.of("%resume-value"), false, List.of(), List.of(), funcIndex, bytes));
		return new Resume(funcId, funcIndex, ctx.nextLocal, asyncResume.statementsTaken);
	}

	// local[slot] = spill[slot], the spill array read from its local (arr >= 0) or from
	// the frame.
	private static void restore(WasmWriter p, WasmLispCompiler.Ctx ctx, int arr, int slot) {
		if (arr >= 0) {
			p.write(Instruction.GET_LOCAL);
			p.writeUnsignedLeb128(arr);
		}
		else {
			frameField(p, ctx, 1);
			p.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			p.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		}
		p.write(Instruction.I32_CONST);
		p.writeSignedLeb128(slot);
		p.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		p.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		p.write(Instruction.SET_LOCAL);
		p.writeUnsignedLeb128(slot);
	}

	// spill[slot] = local[slot], which leaves the stack as it found it.
	private static byte[] spillStore(int arr, int slot) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream(16);
		WasmWriter w = new WasmWriter(out);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(arr);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(slot);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		return out.toByteArray();
	}

	// The body's landing-pad carries, as the placement reads them.
	private static List<am.ik.wasm.WasmCarriedLocals.Carry> carries(WasmLispCompiler.Ctx ctx) {
		List<am.ik.wasm.WasmCarriedLocals.Carry> carries = new ArrayList<>(ctx.carries.size());
		for (int[] carry : ctx.carries) {
			carries.add(new am.ik.wasm.WasmCarriedLocals.Carry(carry[0], carry[1], carry[2], carry[3]));
		}
		return carries;
	}

	// Moves what the context holds of body offsets -- its i64 placeholders and its
	// carries -- to where the placement's stores put them: a carry's push and write-back
	// keep their places against the instructions around them.
	private static void moveOffsets(WasmLispCompiler.Ctx ctx, am.ik.wasm.WasmMirroredLocals.Placement placement) {
		for (int[] ref : ctx.i64LocalRefs) {
			ref[0] = placement.start().applyAsInt(ref[0]);
		}
		for (int[] carry : ctx.carries) {
			carry[0] = placement.start().applyAsInt(carry[0]);
			carry[1] = placement.end().applyAsInt(carry[1]);
			carry[2] = placement.start().applyAsInt(carry[2]);
			carry[3] = placement.end().applyAsInt(carry[3]);
		}
	}

	/**
	 * Builds an entry body (for an async defun: the defun's own function; slot 0 is the
	 * unused env). Locals declaration included.
	 * @param proto a context supplying the module's async indices
	 * @param paramCount the public parameter count
	 * @param envFromLocal0 whether slot 0 carries a closure environment to store in the
	 * frame (an async-lambda entry)
	 * @param resume the paired resume
	 * @return the function body bytes
	 */
	static byte[] buildEntryBody(WasmLispCompiler.Ctx proto, int paramCount, boolean envFromLocal0, Resume resume) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		int spillArr = paramCount + 1;
		int fut = paramCount + 2;
		int frame = paramCount + 3;
		int r = paramCount + 4;
		int callersHandlers = paramCount + 5;
		int callersRestarts = paramCount + 6;
		Integer spillGlobal = proto.globalIndices.get(LispNames.MV_SPILL);
		WasmFutureRuntimeBuilder.@Nullable HandlerState handlerState = WasmFutureRuntimeBuilder.HandlerState
			.of(proto.globalIndices, proto.ehDepthGlobalIndex);
		// locals: 4x (ref null eq), and the caller's stacks where a frame keeps its own
		w.write(1);
		w.writeUnsignedLeb128(handlerState != null ? 6 : 4);
		w.writeRefType(true, Type.EQ.code());
		// spill = array.new_default(resume local count); spill[3+i] = param i
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(resume.localCount());
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(spillArr);
		for (int i = 0; i < paramCount; i++) {
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(spillArr);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(SPILL_BASE + i);
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(1 + i);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		}
		// future + frame
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(proto.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_NEW);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(fut);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(spillArr);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fut);
		if (envFromLocal0) {
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(0);
		}
		else {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ.code());
		}
		// owner = the CURRENT task record (null at a synchronous boundary): the
		// routing key of _wake_list's cross-task doorbell deferral.
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(proto.currentTaskGlobalIndex);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(proto.frameTypeIndex);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(frame);
		if (handlerState != null) {
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(handlerState.handlers());
			w.write(Instruction.SET_LOCAL);
			w.writeUnsignedLeb128(callersHandlers);
			if (handlerState.restarts() >= 0) {
				w.write(Instruction.GET_GLOBAL);
				w.writeUnsignedLeb128(handlerState.restarts());
				w.write(Instruction.SET_LOCAL);
				w.writeUnsignedLeb128(callersRestarts);
			}
		}
		// block $h (result eq) { try_table (catch $lisp-cond -> $h) { r = resume(frame,
		// nil) } ... } -- the landing rejects the future with the payload.
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ.code());
		w.write(Instruction.TRY_TABLE);
		w.writeRefType(true, Type.EQ.code());
		w.writeUnsignedLeb128(1);
		w.write(Instruction.CATCH);
		w.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(frame);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(resume.funcIndex());
		w.write(Instruction.END); // try_table
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(r);
		// Suspended: the future stays pending.
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(r);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(frame);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (handlerState != null) {
			// The stacks the body left are its own from here, its caller's come back.
			handlerState.save(w, () -> {
				w.write(Instruction.GET_LOCAL);
				w.writeUnsignedLeb128(spillArr);
			});
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(callersHandlers);
			w.write(Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(handlerState.handlers());
			if (handlerState.restarts() >= 0) {
				w.write(Instruction.GET_LOCAL);
				w.writeUnsignedLeb128(callersRestarts);
				w.write(Instruction.SET_GLOBAL);
				w.writeUnsignedLeb128(handlerState.restarts());
			}
		}
		clearSpill(w, spillGlobal);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fut);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Completed: settle and return the future.
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fut);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(r);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(proto.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_SETTLE);
		w.write(Instruction.DROP);
		clearSpill(w, spillGlobal);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fut);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block $h; the payload is on the stack
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(r);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fut);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(r);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(proto.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_REJECT);
		w.write(Instruction.DROP);
		clearSpill(w, spillGlobal);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(fut);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// The entry answers ONE value, its future, whatever the body left in the channel
	// (its values travel in the future) -- in a program whose spill global exists.
	private static void clearSpill(WasmWriter w, @org.jspecify.annotations.Nullable Integer spillGlobal) {
		if (spillGlobal == null) {
			return;
		}
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(spillGlobal);
	}

	/**
	 * Emits the entry protocol of the implicit top-level async function into the
	 * {@code _start} body (called when the top level contains awaits). A suspension hands
	 * the root future to {@code _sched_loop}, the blocking event loop that settles
	 * registered subtask futures (and, through the waiter cascade, the root) until it
	 * completes -- legal from the async-typed {@code run} task under base
	 * component-model-async. A rejected root re-signals out of the loop and reaches the
	 * surrounding catch-all prologue -- the uncaught-condition trap, as today.
	 * @param ctx the {@code _start} compilation context
	 * @param resume the top-level resume
	 */
	static void emitStartEntry(WasmLispCompiler.Ctx ctx, Resume resume) {
		WasmWriter w = ctx.writer;
		int spillArr = ctx.allocTemp();
		int frame = ctx.allocTemp();
		int r = ctx.allocTemp();
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(resume.localCount());
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(spillArr);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(spillArr);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(ctx.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_NEW);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		// owner: _start is a synchronous boundary, and CURRENT is null there.
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(ctx.currentTaskGlobalIndex);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(ctx.frameTypeIndex);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(frame);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(frame);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(resume.funcIndex());
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(r);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(r);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(frame);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		WasmFutureRuntimeBuilder.@Nullable HandlerState handlerState = WasmFutureRuntimeBuilder.HandlerState
			.of(ctx.globalIndices, ctx.ehDepthGlobalIndex);
		if (handlerState != null) {
			handlerState.save(w, () -> {
				w.write(Instruction.GET_LOCAL);
				w.writeUnsignedLeb128(spillArr);
			});
		}
		// Suspended: block on the event loop until the root future settles (a
		// rejection re-signals out of it into the catch-all prologue).
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(frame);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(ctx.frameTypeIndex);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(ctx.frameTypeIndex);
		w.writeUnsignedLeb128(2);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(ctx.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_SCHED_LOOP);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
	}

	/**
	 * Compiles a body sequence with resume-routing guards, leaving the last statement's
	 * value (nil when empty). A sequence without awaits compiles exactly as the plain
	 * emission would. The implicit TOP-LEVEL resume instead outlines its await-free runs
	 * into plain functions ({@link WasmToplevelEmit}): a program's top level is unbounded
	 * (the ci-spec corpus concatenates hundreds of cases), and a single resume carrying
	 * all of it -- with the spill-mirrored locals and per-statement guards -- grows past
	 * what Cranelift compiles in sane time (superlinear; the full corpus never finished).
	 * The chunks are the traditional plain shape the non-async {@code _start} always had,
	 * and the resume keeps only the await statements plus one guarded direct call per
	 * chunk. Cutting only at the awaits does not bound anything by itself -- an
	 * await-free run is as long as the program -- so the runs go through the same
	 * size-bounded chunker the synchronous top level uses. The await statements are
	 * bounded the same way: past its budget the top level continues in resumes of its own
	 * ({@link #compileTopLevelPieces}).
	 * @param stmts the statements
	 * @param ctx the resume compilation context
	 */
	static void compileGuardedProgn(List<LispVal> stmts, WasmLispCompiler.Ctx ctx) {
		if (stmts.isEmpty()) {
			ctx.writer.write(Instruction.REF_NULL);
			ctx.writer.writeHeapType(Type.EQ.code());
			return;
		}
		int total = 0;
		for (LispVal stmt : stmts) {
			total += WasmAwaitAnalysis.countAwaits(stmt);
		}
		if (total == 0) {
			for (int i = 0; i < stmts.size(); i++) {
				if (i > 0) {
					ctx.writer.write(Instruction.DROP);
				}
				WasmExprCompiler.compileExpr(stmts.get(i), ctx);
			}
			return;
		}
		if (ctx.topLevel && ctx.asyncResume != null && !ctx.asyncResume.topLevelChunked) {
			// Outermost top-level body only: a NESTED guarded body (a top-level let's)
			// may reference enclosing locals, which an outlined chunk cannot see.
			ctx.asyncResume.topLevelChunked = true;
			compileTopLevelChunkedProgn(stmts, ctx);
			return;
		}
		for (int i = 0; i < stmts.size() - 1; i++) {
			compileGuardedStatement(stmts.get(i), ctx);
		}
		spine(stmts.get(stmts.size() - 1), ctx);
	}

	// The top-level resume body: await-free runs are outlined into chunk functions
	// (one guarded direct call each); statements with awaits stay inline. Every
	// statement's value is dropped and the progn result is nil (the top-level
	// future's value is unused).
	private static void compileTopLevelChunkedProgn(List<LispVal> stmts, WasmLispCompiler.Ctx ctx) {
		WasmLispCompiler.AsyncResume ar = java.util.Objects.requireNonNull(ctx.asyncResume);
		List<LispVal> run = new ArrayList<>();
		// A top-level group (compiler/SplicedComponentGroups) runs inside the thunk its
		// asdf:perform call is handed, and a thunk cannot suspend the top level: an
		// await inside one has nowhere to resume.
		int groupDepth = 0;
		int taken = 0;
		for (; taken < stmts.size(); taken++) {
			LispVal stmt = stmts.get(taken);
			if (SplicedComponentGroups.groupOpened(stmt) != null) {
				groupDepth++;
			}
			else if (SplicedComponentGroups.groupClosed(stmt) != null) {
				groupDepth--;
			}
			if (WasmAwaitAnalysis.countAwaits(stmt) == 0) {
				run.add(stmt);
				continue;
			}
			if (groupDepth > 0) {
				throw new UnsupportedOperationException("a top-level await inside a component of an ASDF system that"
						+ " an asdf:perform method wraps cannot be compiled: the component runs inside the method");
			}
			flushTopLevelChunk(run, ctx);
			if (taken > 0 && overBudget(ctx, ar) && !WasmToplevelEmit.readsChunkLocal(stmts, taken - 1, ctx)) {
				break;
			}
			compileGuardedStatement(stmt, ctx);
		}
		flushTopLevelChunk(run, ctx);
		ar.statementsTaken = taken;
		if (taken < stmts.size() && !ar.topLevelPiece) {
			compileTopLevelPieces(stmts.subList(taken, stmts.size()), ctx);
		}
		ctx.writer.write(Instruction.REF_NULL);
		ctx.writer.writeHeapType(Type.EQ.code());
	}

	// What the resume costs so far against the chunk budget: its body, its sites' stores
	// as if each were made at its site, and its prologue's restores.
	private static boolean overBudget(WasmLispCompiler.Ctx ctx, WasmLispCompiler.AsyncResume ar) {
		return ctx.bodyStream.size() + ar.siteStoreBytes
				+ RESTORE_BYTES * ar.spilledSlots.cardinality() >= WasmToplevelEmit.CHUNK_TARGET_BYTES;
	}

	/**
	 * Continues a top level past its resume's budget: each piece is a resume of its own,
	 * with its own locals and spill array, and this one only awaits them in order. So the
	 * top level's size lands in bodies its budget bounds, and a piece adds one await
	 * here. An await runs a piece to its first suspension and no further, so the wasm
	 * stack stays two resumes deep however many there are, and a condition leaving a
	 * piece rejects its future and signals at that await. A piece only ever opens at a
	 * statement holding an await, so {@code statements} is never an await-free tail,
	 * which a resume would compile inline rather than chunked.
	 * @param statements the statements left, the first of which holds an await
	 * @param ctx the resume compilation context
	 */
	private static void compileTopLevelPieces(List<LispVal> statements, WasmLispCompiler.Ctx ctx) {
		int from = 0;
		while (from < statements.size()) {
			Resume piece = compileResume(ctx, List.of(), statements.subList(from, statements.size()), List.of(), true,
					true, WasmUncaughtLocations.topLevelSpec(ctx.uncaughtLocations));
			from += piece.statementsTaken();
			int entryId = ctx.nextFuncId[0]++;
			int entryIndex = ctx.userFuncBase + ctx.numDefuns + ctx.lambdaDecls.size();
			ctx.lambdaDecls.add(new WasmLispCompiler.LambdaInfo(entryId, "_async_entry_" + entryId, List.of(), false,
					List.of(), List.of(), entryIndex, buildEntryBody(ctx, 0, false, piece)));
			guardedStatement(ctx, 1, () -> emitAwait(ctx, () -> {
				ctx.writer.write(Instruction.REF_NULL);
				ctx.writer.writeHeapType(Type.EQ.code());
				ctx.writer.write(Instruction.CALL);
				ctx.writer.writeUnsignedLeb128(entryIndex);
			}));
		}
	}

	// Outlines the gathered await-free run into size-bounded chunk functions, each
	// called under the $rt == 0 guard (a resume targeting a later state skips it).
	// The run's boxed-variable set is computed ONCE, over the whole run, so where
	// WasmToplevelEmit chooses to cut cannot change how a variable is stored.
	private static void flushTopLevelChunk(List<LispVal> run, WasmLispCompiler.Ctx ctx) {
		if (run.isEmpty()) {
			return;
		}
		List<LispVal> stmts = new ArrayList<>(run);
		run.clear();
		Set<String> boxedVars = FreeVarAnalyzer.findCapturedVars(stmts, new HashSet<>(), ctx.functions.keySet(),
				ctx.captureMemo);
		WasmToplevelEmit.emit(stmts, ctx, boxedVars, true);
	}

	/**
	 * Compiles one non-tail statement of a guarded sequence; its value is dropped. The
	 * statement is skipped when the resume target lies elsewhere, and entered when
	 * executing normally or when the target is one of its own suspend states.
	 * @param stmt the statement
	 * @param ctx the resume compilation context
	 */
	static void compileGuardedStatement(LispVal stmt, WasmLispCompiler.Ctx ctx) {
		int n = WasmAwaitAnalysis.countAwaits(stmt);
		WasmLispCompiler.AsyncResume ar = java.util.Objects.requireNonNull(ctx.asyncResume);
		if (n == 0) {
			int firstSlot = ctx.nextLocal;
			ctx.writer.write(Instruction.GET_LOCAL);
			ctx.writer.writeUnsignedLeb128(RT_SLOT);
			ctx.writer.write(Instruction.I32_EQZ);
			ctx.writer.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			ctx.wasmCtrlDepth++;
			spine(stmt, ctx);
			ctx.writer.write(Instruction.DROP);
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END);
			retireSlots(ctx, ar, firstSlot);
			return;
		}
		int lo = ar.nextState;
		guardedStatement(ctx, n, () -> spine(stmt, ctx));
		assertStates(ctx, lo, n, stmt);
	}

	// A statement holding n suspend states, entered when executing normally or when the
	// target is one of them, its value dropped and its locals retired.
	private static void guardedStatement(WasmLispCompiler.Ctx ctx, int n, Runnable statement) {
		WasmLispCompiler.AsyncResume ar = java.util.Objects.requireNonNull(ctx.asyncResume);
		int firstSlot = ctx.nextLocal;
		int lo = ar.nextState;
		ctx.writer.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.wasmCtrlDepth++;
		emitRangeGuard(ctx, lo, lo + n - 1);
		ctx.writer.write(Instruction.I32_EQZ);
		ctx.writer.write(Instruction.BR_IF, 0);
		statement.run();
		ctx.writer.write(Instruction.DROP);
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
		retireSlots(ctx, ar, firstSlot);
	}

	/**
	 * A statement is finished: the locals allocated since {@code firstSlot} are spilled
	 * by no later suspend site. A {@code --report-locations} position local stays, since
	 * it is allocated by the first form that needs it and read by every one after; so
	 * does anything the statement left bound by name, which the cut rule of
	 * {@link WasmToplevelEmit#readsChunkLocal} defends against the same way.
	 */
	private static void retireSlots(WasmLispCompiler.Ctx ctx, WasmLispCompiler.AsyncResume ar, int firstSlot) {
		for (int slot = firstSlot; slot < ctx.nextLocal; slot++) {
			if (!WasmUncaughtLocations.positionSlot(ctx, slot)) {
				ar.deadSlots.set(slot);
			}
		}
		for (int slot : ctx.locals.values()) {
			if (slot >= firstSlot) {
				ar.deadSlots.clear(slot);
			}
		}
	}

	/**
	 * Compiles a spine child: a position where the operand stack is empty, so an await
	 * there may suspend.
	 * @param form the child form
	 * @param ctx the compilation context
	 */
	static void spine(LispVal form, WasmLispCompiler.Ctx ctx) {
		if (ctx.asyncResume != null) {
			ctx.asyncSpine = true;
		}
		WasmExprCompiler.compileExpr(form, ctx);
	}

	/**
	 * Pushes the i32 guard {@code $rt == 0 || (lo <= $rt <= hi)}, as {@code $rt <= hi}:
	 * where a region's guard is read, {@code $rt} is 0 or at least its first state. The
	 * states are numbered in the order the regions are emitted, so a target before
	 * {@code lo} lies in a region read earlier, which its guard entered, and whose await
	 * of the target zeroed {@code $rt} before this guard.
	 * @param ctx the compilation context
	 * @param lo the first state of the guarded region
	 * @param hi the last state of the guarded region
	 */
	static void emitRangeGuard(WasmLispCompiler.Ctx ctx, int lo, int hi) {
		emitInRange(ctx, lo, hi);
	}

	/**
	 * Pushes the i32 test {@code lo <= $rt <= hi} where {@code $rt} is at least
	 * {@code lo} (or 0, which passes): {@code $rt <= hi}.
	 * @param ctx the compilation context
	 * @param lo the range start
	 * @param hi the range end
	 */
	static void emitInRange(WasmLispCompiler.Ctx ctx, int lo, int hi) {
		WasmWriter w = ctx.writer;
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(RT_SLOT);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(hi);
		w.write(Instruction.I32_LE_S);
	}

	/**
	 * Asserts that emitting a region assigned exactly the states its pre-computed count
	 * promised -- the guard ranges are wrong otherwise (e.g. an expansion duplicated an
	 * await).
	 * @param ctx the compilation context
	 * @param lo the region's first state
	 * @param n the pre-computed count
	 * @param form the region's source form
	 */
	static void assertStates(WasmLispCompiler.Ctx ctx, int lo, int n, LispVal form) {
		int assigned = java.util.Objects.requireNonNull(ctx.asyncResume).nextState - lo;
		if (assigned != n) {
			throw new IllegalStateException("async state-count mismatch compiling " + form.print() + ": analysis saw "
					+ n + " awaits, emission assigned " + assigned);
		}
	}

	/**
	 * Compiles an await at a spine position of a resume body (the state-machine suspend
	 * point).
	 * @param cons the {@code (rontolisp:await expr)} form
	 * @param ctx the resume compilation context
	 */
	static void compileAwait(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> args = cons.toList();
		if (args.size() != 2) {
			throw new UnsupportedOperationException("await expects 1 argument, got " + (args.size() - 1));
		}
		if (!ctx.asyncSpineCurrent) {
			throw new UnsupportedOperationException(
					"rontolisp:await in this position is not supported on the --component backend;"
							+ " bind the value first: (let ((v (rontolisp:await ...))) ...)");
		}
		emitAwait(ctx, () -> spine(args.get(1), ctx));
	}

	// The suspend point itself, over whatever pushes the awaited value (which may hold
	// suspend states of its own).
	private static void emitAwait(WasmLispCompiler.Ctx ctx, Runnable awaited) {
		WasmLispCompiler.AsyncResume ar = java.util.Objects.requireNonNull(ctx.asyncResume);
		WasmWriter w = ctx.writer;
		int k = ar.nextState++;
		int futSlot = ar.futureSlot;
		// Candidate: the resume landing re-loads the spilled future; the normal path
		// evaluates the awaited expression (a resume targeting a state INSIDE that
		// expression routes through the normal arm and dispatches there).
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(RT_SLOT);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(k);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		ctx.wasmCtrlDepth++;
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(RT_SLOT);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
		w.write(Instruction.ELSE);
		awaited.run();
		ctx.wasmCtrlDepth--;
		w.write(Instruction.END);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
		// Poll: settled chains flatten to the value, a rejection re-signals, a pending
		// future comes back unchanged and suspends this frame.
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(ctx.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_POLL);
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(ctx.futureTypeIndex);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		ctx.wasmCtrlDepth++;
		// Suspend: record the state, claim the locals still read after this site -- the
		// future first, which the landing reads -- for the stores the placement makes
		// here or after their writes, register this frame as a waiter, repair the
		// handler-depth counter, and return the frame sentinel.
		frameCast(ctx);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(k);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(ctx.frameTypeIndex);
		w.writeUnsignedLeb128(0);
		int spillBound = ctx.nextLocal;
		List<Integer> live = new ArrayList<>();
		live.add(futSlot);
		for (int slot = ar.deadSlots.nextClearBit(SPILL_BASE); slot < spillBound; slot = ar.deadSlots
			.nextClearBit(slot + 1)) {
			live.add(slot);
		}
		int[] locals = live.stream().mapToInt(Integer::intValue).toArray();
		for (int slot : locals) {
			ar.spilledSlots.set(slot);
		}
		ar.sites.add(new am.ik.wasm.WasmMirroredLocals.Site(ctx.bodyStream.size(), locals));
		ar.siteStoreBytes += STORE_BYTES * locals.length;
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
		// The waiter closure over the resume function: a third place a funcId becomes a
		// callable value (Ctx.valueFuncIds), and the only one outside
		// WasmFunctionFormCompiler/WasmLambdaCompiler -- the future runtime calls the
		// waiter back through the arity-1 dispatcher, so its case must survive.
		ctx.noteFunctionValue(ar.resumeFuncId);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(ar.resumeFuncId);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		WasmEmitHelper.emitNewClosure(ctx);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(ctx.asyncFuncBase + WasmFutureRuntimeBuilder.OFF_ADD_WAITER);
		w.write(Instruction.DROP);
		for (WasmLispCompiler.UnwindScope scope : ctx.unwindScopes) {
			if (isHandlerDepthScope(scope)) {
				WasmHandlerCaseCompiler.emitDepthAdjust(ctx, false);
			}
		}
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.RETURN);
		ctx.wasmCtrlDepth--;
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(futSlot);
	}

	/**
	 * Compiles an {@code rontolisp:async-lambda} value in state-machine mode: an entry +
	 * resume lambda pair sharing the async-lambda's captured environment (the entry
	 * stores it in the frame; the resume reads captures back out of it).
	 * @param cons the async-lambda form
	 * @param ctx the enclosing compilation context
	 */
	static void compileAsyncLambdaValue(LispCons cons, WasmLispCompiler.Ctx ctx) {
		List<LispVal> parts = cons.toList();
		LambdaLists.NativeForm nf = LambdaLists.toNative(parts.get(1), parts.subList(2, parts.size()),
				LambdaLists.MAX_PHYSICAL_PARAMS, ctx.specialVars);
		List<String> paramNames = nf.paramNames();
		// The body's tail settles the channel as a lambda's does
		// (WasmLambdaCompiler): its values are what the resume captures into the
		// future at completion. A top-level async-defun's body was settled with the
		// defuns (settleDefunTails).
		List<LispVal> bodyExprs = ctx.globalIndices.containsKey(LispNames.MV_SPILL)
				? LispMacroExpander.settleFunctionBody(nf.body()) : nf.body();
		Set<String> enclosingLexicals = new HashSet<>(ctx.locals.keySet());
		enclosingLexicals.addAll(ctx.captures.keySet());
		List<String> freeVars = new ArrayList<>(FreeVarAnalyzer.findFreeVars(bodyExprs, new HashSet<>(paramNames),
				ctx.functions.keySet(), ctx.globals, enclosingLexicals));
		Resume resume = compileResume(ctx, paramNames, bodyExprs, freeVars, false, ctx.injectedRuntimeBody ? null
				: WasmUncaughtLocations.asyncBodySpec(ctx.uncaughtLocations, null, cons, bodyExprs));
		int entryFuncId = ctx.nextFuncId[0]++;
		int entryFuncIndex = ctx.userFuncBase + ctx.numDefuns + ctx.lambdaDecls.size();
		byte[] entryBody = buildEntryBody(ctx, paramNames.size(), true, resume);
		ctx.lambdaDecls.add(new WasmLispCompiler.LambdaInfo(entryFuncId, "_async_entry_" + entryFuncId, paramNames,
				nf.variadic(), nf.optionals(), List.of(), freeVars, entryFuncIndex, entryBody));
		WasmLambdaCompiler.emitClosureValue(entryFuncId, freeVars, ctx);
	}

	/**
	 * Returns whether an unwind scope is a {@code handler-case} protected region (its one
	 * cleanup is the internal handler-depth decrement) -- the scopes whose depth
	 * increments a suspension must undo.
	 */
	private static boolean isHandlerDepthScope(WasmLispCompiler.UnwindScope scope) {
		return scope.cleanupForms().size() == 1 && scope.cleanupForms().get(0) instanceof LispCons form
				&& form.car() instanceof LispSymbol head && LispNames.HC_DEPTH_DEC_INTERNAL.equals(head.name());
	}

	// the frame, as TYPE_ASYNC_FRAME
	private static void frameCast(WasmLispCompiler.Ctx ctx) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(FRAME_SLOT);
	}

	// frame field via a fresh writer (the prologue), reading through the frame's slot
	private static void frameField(WasmWriter w, WasmLispCompiler.Ctx ctx, int field) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(FRAME_SLOT);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(ctx.frameTypeIndex);
		w.writeUnsignedLeb128(field);
	}

	/**
	 * Builds a fresh compilation context over a new writer: {@code proto}'s module-wide
	 * state, inherited whole ({@code Ctx.builder(proto)}), with fresh per-body state. The
	 * async pairs compile their halves out of line through it, and so does EVERY
	 * synchronous top-level chunk ({@link WasmToplevelEmit}) -- so a form has to compile
	 * here exactly as it does in a defun body, which is why nothing module-wide is listed
	 * (and so forgettable) here.
	 * @param proto the prototype context
	 * @param writer the new writer
	 * @param bodyStream the new body stream
	 * @return the fresh context
	 */
	static WasmLispCompiler.Ctx freshCtx(WasmLispCompiler.Ctx proto, WasmWriter writer,
			ByteArrayOutputStream bodyStream) {
		WasmLispCompiler.Ctx ctx = WasmLispCompiler.Ctx.builder(proto).writer(writer).bodyStream(bodyStream).build();
		// A top level split across several contexts is still ONE top level: defvar's
		// compile-time "already initialized" set has to be the same object, or a name
		// defvar'd in two chunks is initialized twice. It is per-body state in a defun
		// (only the top level reads it), so no builder carries it.
		ctx.definedGlobals = proto.definedGlobals;
		return ctx;
	}

}
