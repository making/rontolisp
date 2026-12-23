package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds the first-class future runtime of the {@code --component} async state machines
 * (emitted only when the program uses {@code rontolisp:async-defun}/{@code async-lambda}/
 * {@code await}; every other module is byte-identical to a build that never knew about
 * it). A future is a {@code TYPE_FUTURE} struct {@code {mut i32 state, mut value, mut
 * waiters, mut extras}} with state 0 = pending, 1 = fulfilled (value = the result), 2 =
 * rejected (value = the {@code $lisp-cond} payload cons). {@code waiters} is a cons list
 * of resume closures ({@code TYPE_CLOSURE} over a suspended function's
 * {@code TYPE_ASYNC_FRAME}); {@code extras} is the fulfilled value's extra values in the
 * {@code %mv-spill} channel's shape -- nil for one value, which every future but an async
 * body's is -- written by the body's resume as it completes, published by
 * {@code _future_poll}.
 *
 * <p>
 * Waiter wake-up is a direct call in this tier (no microtask queue): settling a future
 * resumes each waiter through the arity-1 dispatch function; a waiter that runs to
 * completion settles its own frame's future in turn (the cascade), one that suspends
 * again has already re-registered itself, and one whose resumed code signals an uncaught
 * condition rejects its frame's future with the caught payload.
 */
final class WasmFutureRuntimeBuilder {

	/** Number of functions this block appends (in {@code build} index order). */
	static final int FUNC_COUNT = 20;

	/**
	 * A future's state besides 0 (pending), 1 (fulfilled) and 2 (rejected): a resumed
	 * frame left by a non-local exit, whose {@code $block-exit} payload the value field
	 * holds.
	 */
	static final int STATE_EXITED = 3;

	/**
	 * The state of a DEFERRED future ({@code rontolisp::%future-deferred}) in a module
	 * that runs the state machines with no host scheduler -- a Preview 1 module whose
	 * program makes futures of its own, a {@code --native} fetch its one producer: the
	 * value field holds a thunk, which every poll calls through the arity-0 dispatch and
	 * whose answer it resolves in turn. Nothing settles such a future but the thunk,
	 * which blocks the one stack, so an await of it never suspends its frame.
	 */
	static final int STATE_DEFERRED = 4;

	/**
	 * What a signal reads, which a suspended frame keeps of its own: the globals of the
	 * handler and restart stacks and of the {@code handler-case} depth. A frame resumes
	 * under its own and hands them back on its way out, so a body leaving its
	 * {@code handler-bind} restores nothing over what another body or its caller pushed
	 * since, as on the backends that give each body a thread. They live in the three
	 * slots of the frame's spill array no local mirrors
	 * ({@link WasmAsyncEmit#SPILL_BASE}).
	 *
	 * @param handlers the handler stack's global
	 * @param restarts the restart stack's global, or -1 outside restart mode
	 * @param depth the {@code handler-case} depth's global
	 */
	record HandlerState(int handlers, int restarts, int depth) {

		private static final int SPILL_HANDLERS = 0;

		private static final int SPILL_RESTARTS = 1;

		private static final int SPILL_DEPTH = 2;

		/**
		 * The module's globals, or null when it has no handler stack: nothing reads them.
		 * @param globals the module's global indices by name
		 * @param depth the {@code handler-case} depth's global
		 * @return the state, or null
		 */
		static @org.jspecify.annotations.Nullable HandlerState of(java.util.Map<String, Integer> globals, int depth) {
			Integer handlers = globals.get(am.ik.rontolisp.LispNames.HANDLER_CLUSTERS_VAR);
			return handlers == null ? null : new HandlerState(handlers,
					globals.getOrDefault(am.ik.rontolisp.LispNames.RESTART_CLUSTERS_VAR, -1), depth);
		}

		/**
		 * Emits the store of the current values into a frame's spill array.
		 * @param w the writer
		 * @param spill emits the array as an {@code eq} reference
		 */
		void save(WasmWriter w, Runnable spill) {
			saveSlot(w, spill, SPILL_HANDLERS, () -> globalGet(w, this.handlers));
			if (this.restarts >= 0) {
				saveSlot(w, spill, SPILL_RESTARTS, () -> globalGet(w, this.restarts));
			}
			saveSlot(w, spill, SPILL_DEPTH, () -> {
				globalGet(w, this.depth);
				w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			});
		}

		/**
		 * Emits the load of the values a frame's spill array holds.
		 * @param w the writer
		 * @param spill emits the array as an {@code eq} reference
		 */
		void load(WasmWriter w, Runnable spill) {
			loadSlot(w, spill, SPILL_HANDLERS);
			globalSet(w, this.handlers);
			if (this.restarts >= 0) {
				loadSlot(w, spill, SPILL_RESTARTS);
				globalSet(w, this.restarts);
			}
			loadSlot(w, spill, SPILL_DEPTH);
			unboxI31(w);
			globalSet(w, this.depth);
		}

		private static void saveSlot(WasmWriter w, Runnable spill, int slot, Runnable value) {
			spill.run();
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
			i32(w, slot);
			value.run();
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		}

		private static void loadSlot(WasmWriter w, Runnable spill, int slot) {
			spill.run();
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
			i32(w, slot);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		}

	}

	/** {@code ref.cast} to a nullable reference (0x17). */
	private static final int REF_CAST_NULL = 0x17;

	static final int OFF_NEW = 0;

	static final int OFF_SETTLE = 1;

	static final int OFF_REJECT = 2;

	static final int OFF_ADD_WAITER = 3;

	static final int OFF_WAKE = 4;

	static final int OFF_POLL = 5;

	/**
	 * {@code _subtask_future(token, lift) -> future}: the import layer's bridge from an
	 * async-lowered call to a first-class future. The future is pending either way, so an
	 * await of it ends an async body's eager part as on the threaded backends: an
	 * eagerly-completed call (status RETURNED, no subtask) lifts at once and its
	 * {@code (future . value)} pair joins the next-turn list, which the scheduler settles
	 * before it next waits on the host; anything else has its {@code (subtask, future,
	 * lift, token)} entry pushed onto the scheduler registry and its subtask joined into
	 * the task's waitable-set, to be settled by {@code _sched_loop} (or, in serve mode,
	 * the callback) when the subtask reports RETURNED.
	 */
	static final int OFF_SUBTASK_FUTURE = 6;

	/**
	 * {@code _sched_loop(future) -> value}: the blocking event loop that drives a pending
	 * future to completion from a synchronous boundary (the implicit top-level async
	 * function's entry, and a wasm-export wrapper whose async target suspended). Blocking
	 * {@code waitable-set.wait} is base component-model-async and legal from an
	 * async-typed task; each RETURNED subtask event lifts its registry entry's result,
	 * drops the subtask and settles the entry's future (waking waiters, which may settle
	 * the driven future in cascade). A rejected future re-signals through
	 * {@code _future_poll} on exit.
	 */
	static final int OFF_SCHED_LOOP = 7;

	/**
	 * {@code _wasi_stream_read(stream) -> future}: the {@code rontolisp:stream-read} of a
	 * {@code TYPE_WASI_STREAM}. At EOF the future settles to nil; otherwise the read
	 * thunk (an arity-0 closure over the wasi byte-stream handle) issues one built-in
	 * read. A read that completes immediately comes back as a settled future of the chunk
	 * (nil = EOF, which flips {@code eof} and runs the close protocol once); a read the
	 * host reports BLOCKED comes back as the thunk's PENDING future -- the wrapper has
	 * already registered it (kind 1) and joined the stream handle into the task
	 * waitable-set, so this helper only attaches the stream struct to the registry entry
	 * (the scheduler needs it to run the close protocol when the completion event turns
	 * out to be EOF) and returns the future unwrapped: the task stays runnable while the
	 * chunk is in flight.
	 */
	static final int OFF_WSTREAM_READ = 8;

	/**
	 * {@code _wasi_stream_close(stream) -> nil}: the {@code rontolisp:stream-close} of a
	 * {@code TYPE_WASI_STREAM} -- flips {@code eof} and runs the close protocol thunk,
	 * once (a drained or already-closed stream is a no-op).
	 */
	static final int OFF_WSTREAM_CLOSE = 9;

	/**
	 * {@code _wake_list(waiters) -> nil}: resumes each waiter closure of a cons list. A
	 * waiter whose frame belongs to the CURRENT task (or to no task -- a synchronous
	 * boundary's frame, which never calls {@code task.return}) is resumed directly; one
	 * owned by ANOTHER task must not run in this task's context ({@code task.return} and
	 * the context slots are per-task), so it is appended to the owner's ready list and
	 * the owner's doorbell rung (on the empty-to-nonempty transition only -- the owner's
	 * standing read is pending exactly then, so the write completes immediately). The
	 * owner's callback (or its suspend path, for a ring that beat the doorbell's
	 * creation) drains the ready list on its own task.
	 */
	static final int OFF_WAKE_LIST = 10;

	/**
	 * {@code _sched_dispatch(event, waitable, code) -> 0}: the event-dispatch core shared
	 * by the blocking driver ({@code _sched_loop}) and the callback driver
	 * ({@code _async_cb}). A subtask that reports RETURNED lifts its registry entry's
	 * result and drops the subtask (kind 0); a stream-read completion lifts the chunk out
	 * of the staged buffer, recycles the buffer, unjoins the stream handle and runs the
	 * close protocol at EOF (kind 1); a stream-write completion gives the buffer back the
	 * same way ({@link #KIND_WRITE_FROM}); the entry's future is settled (waking waiters,
	 * possibly across tasks). Every other event is ignored.
	 */
	static final int OFF_SCHED_DISPATCH = 11;

	/**
	 * {@code _task_begin() -> nil}: the prologue of a callback-lifted export wrapper
	 * (serve's {@code handle}). Allocates a fresh task record
	 * {@code (id . (root-future . (doorbell-rx . (doorbell-tx . (waitable-set .
	 * ready-list)))))}, makes it the CURRENT task (frames created while it runs are owned
	 * by it) and resets the task waitable-set global to 0 so this task lazily creates its
	 * own set.
	 */
	static final int OFF_TASK_BEGIN = 12;

	/**
	 * {@code _task_suspend(future) -> code}: the pending path of a callback-lifted export
	 * wrapper. Records the root future, ensures the task waitable-set, creates the task's
	 * doorbell stream (arming the standing read and joining its readable end into the
	 * set), registers the task record for callback lookup, stores the task id in context
	 * slot 0 and the set handle in the record, then delegates to {@code _task_finish} --
	 * which drains any ready waiters deposited before the doorbell existed and returns
	 * the packed WAIT code (or EXIT, when a drained waiter completed the root).
	 */
	static final int OFF_TASK_SUSPEND = 13;

	/**
	 * {@code _task_finish(ignored) -> code}: drains the CURRENT task's ready list, then
	 * inspects its root future, followed through the futures it settled to: pending = the
	 * packed {@code WAIT | (waitable-set << 4)} code, fulfilled = unlink the task record
	 * and EXIT (0) -- {@code task.return} already delivered the result mid-task -- and
	 * rejected = trap (the uncaught-condition shape of an exported function).
	 */
	static final int OFF_TASK_FINISH = 14;

	/**
	 * {@code _async_cb(event, waitable, code) -> code}: the REAL callback of a
	 * callback-lifted export, core-exported as {@code async_cb}. Restores the task
	 * identity from context slot 0 (the task id; the waitable-set handle comes back out
	 * of the found record), re-arms and drains on a doorbell completion, dispatches every
	 * other event through {@code _sched_dispatch}, and finishes with {@code _task_finish}
	 * (WAIT again or EXIT).
	 */
	static final int OFF_ASYNC_CB = 15;

	/**
	 * {@code _suspend (frame, future, i31 (state << SUSPEND_RESUME_BITS | resume)) ->
	 * frame}: a resume body's suspension at an await of a pending future -- the frame's
	 * state, and the closure over the resume and the frame the future wakes when it
	 * settles -- for every site whose state and resume fit in the i31.
	 */
	static final int OFF_SUSPEND = 16;

	/** The low bits of {@link #OFF_SUSPEND}'s i31, which hold the resume. */
	static final int SUSPEND_RESUME_BITS = 19;

	/**
	 * {@code _async_enter (spill, env) -> frame}: an async function's entry before it
	 * calls its resume: the frame of the spill array, a new pending future and the
	 * environment, owned by the current task, and the caller's handler and restart stacks
	 * in the spill array's slots 3 and 4, which no local mirrors
	 * ({@link WasmAsyncEmit#SPILL_BASE}).
	 */
	static final int OFF_ENTER = 17;

	/**
	 * {@code _async_leave (result, frame) -> future}: the entry after its resume
	 * returned: suspended (the result is the frame), the body's stacks go into the spill
	 * array and the caller's come back; else the future settles with the result.
	 */
	static final int OFF_LEAVE = 18;

	/**
	 * {@code _async_fail (payload, frame) -> future}: the entry after its resume
	 * signalled: the future is rejected with the payload.
	 */
	static final int OFF_FAIL = 19;

	/** The spill array's slots holding the caller's stacks while the entry runs. */
	private static final int CALLERS_HANDLERS = 3;

	private static final int CALLERS_RESTARTS = 4;

	/**
	 * The module-level scheduler wiring {@code _subtask_future}, {@code _sched_loop} and
	 * the pending-read side of {@code _wasi_stream_read} embed, or {@code null} when the
	 * program binds no async-calling interface (their bodies are then unreachable stubs
	 * -- nothing can produce a host-backed pending future).
	 *
	 * <p>
	 * A registry entry is {@code (waitable . (kind . (future . data)))}, keyed by the
	 * waitable index the event loop receives (subtasks and stream/future end handles
	 * share the instance's one waitable index space, so one key never collides): kind 0 =
	 * a subtask whose {@code data} is the {@code (lift . token)} pair, kind 1 = an
	 * in-flight stream read whose {@code data} is {@code (buf . stream)} -- the staged
	 * chunk buffer (an i31 pointer, alive until the completion event) and the owning
	 * {@code TYPE_WASI_STREAM} (or nil for a raw read), whose close protocol the
	 * settlement runs at EOF; kind 2 = a read of one resource handle and
	 * {@link #KIND_WRITE_FROM} and above = a write, whose {@code data} is
	 * {@code (buf . nil)}.
	 *
	 * @param ordinals the chosen interface's waitable builtin import-slot ordinals (any
	 * interface's trio works: they alias the same canonical built-ins)
	 * @param registryGlobal the global index of the scheduler registry (a cons list of
	 * entries as above)
	 * @param setGlobal the global index of the task waitable-set handle (0 = not yet
	 * created)
	 * @param readFreeGlobal the global index of the chunk-buffer free list (a cons list
	 * of i31 buffer pointers; every completed read and write returns its buffer here, so
	 * the linear-memory cost is bounded by the maximum number of CONCURRENT copies)
	 * @param allocFuncIndex the function index of {@code __ronto_alloc} (the event
	 * payload scratch)
	 * @param strFromMemFuncIndex the function index of {@code _str_from_mem} (lifts a
	 * completed subtask's string result onto the GC heap)
	 * @param bytesFromMemFuncIndex the function index of {@code _bytes_from_mem} (lifts a
	 * completed byte-stream read's chunk as a packed {@code (unsigned-byte 8)} vector --
	 * the raw octets, no decode), or -1 when the module reads no byte stream
	 * @param latch the module's ended-stream latch, or {@code null} when it reads and
	 * writes no stream
	 * @param nextTurnGlobal the global index of the next-turn list (a cons list of
	 * {@code (future . value)} pairs, newest first, of the host calls that returned at
	 * once; {@link #emitNextTurn} settles them)
	 * @param writesFrom whether the module binds a stream alias's {@code -write-from},
	 * the one write left in flight
	 */
	record Sched(WasmComponentImportCompiler.WaitOrdinals ordinals, int registryGlobal, int setGlobal,
			int readFreeGlobal, int allocFuncIndex, int strFromMemFuncIndex, int bytesFromMemFuncIndex,
			@org.jspecify.annotations.Nullable StreamLatch latch, int nextTurnGlobal, boolean writesFrom) {
	}

	/**
	 * The registry kind of a {@code stream.write} in flight, added to the index its piece
	 * of the payload starts at; the future settles to the index behind what was taken.
	 */
	static final int KIND_WRITE_FROM = 3;

	/**
	 * The ended-stream latch: a cons list, in a global, of the i31 handles of the stream
	 * ends whose read or write completed DROPPED. That status can come WITH the last
	 * items ({@code Dropped(n)}, n > 0), and the host traps the next copy of the end, so
	 * the wrappers answer for a latched one -- a read nil, a write 0 -- without touching
	 * it. The readable and the writable ends share the instance's one handle space, so
	 * one list holds both.
	 *
	 * @param renameFuncIndex the function index of {@code _stream_rename}
	 * ({@link #buildStreamRenameBody})
	 * @param latchFuncIndex the function index of {@code _stream_latch}
	 * ({@link #buildStreamLatchBody})
	 */
	record StreamLatch(int renameFuncIndex, int latchFuncIndex) {
	}

	/**
	 * The callback-task wiring of a module with a callback-lifted export (serve's
	 * {@code handle}), or {@code null} elsewhere (the task/callback members are then
	 * unreachable stubs, and {@code _wake_list}'s cross-task arm -- unreachable there,
	 * because no frame ever gets a non-null owner -- traps).
	 *
	 * @param ctxGet0 the {@code context.get} slot-0 import-slot ordinal (the task id --
	 * the ONE slot wasmtime 46 supports; the waitable-set handle lives in the task
	 * record)
	 * @param ctxSet0 the {@code context.set} slot-0 ordinal
	 * @param dbNew the doorbell {@code stream.new} ordinal (u64 payload; readable end =
	 * low 32 bits, writable = high)
	 * @param dbRead the doorbell async {@code stream.read} ordinal
	 * @param dbWrite the doorbell async {@code stream.write} ordinal
	 * @param wsNew the scheduler's own {@code waitable-set.new} ordinal
	 * @param wJoin the scheduler's own {@code waitable.join} ordinal
	 * @param setGlobal the global index of the CURRENT task's waitable-set handle (the
	 * same global {@link Sched#setGlobal()} names)
	 * @param tasksGlobal the global index of the task-record list (callback lookup)
	 * @param taskSeqGlobal the global index of the task-id counter (a {@code (mut
	 * i32)})
	 */
	record Cb(int ctxGet0, int ctxSet0, int dbNew, int dbRead, int dbWrite, int wsNew, int wJoin, int setGlobal,
			int tasksGlobal, int taskSeqGlobal) {
	}

	private WasmFutureRuntimeBuilder() {
	}

	/**
	 * Returns the function type index of block member {@code off} (reusing existing
	 * module types where one fits; the void-like helpers return nil under a callable
	 * type, and the i32-shaped members use the asyncMode callback type).
	 * @param off the {@code OFF_*} member offset
	 * @param asyncCbTypeIndex the {@code (i32,i32,i32) -> i32} callback type index
	 * (asyncTypeBase + 3)
	 * @return the type index
	 */
	static int typeIndexOf(int off, int asyncCbTypeIndex) {
		return switch (off) {
			case OFF_NEW, OFF_TASK_BEGIN -> WasmLispCompiler.TYPE_READ_LINE; // () -> eq
			case OFF_SETTLE, OFF_REJECT, OFF_ADD_WAITER, OFF_SUBTASK_FUTURE -> WasmLispCompiler.TYPE_CALLABLE_BASE + 1; // (eq,eq)->eq
			case OFF_SCHED_DISPATCH, OFF_ASYNC_CB -> asyncCbTypeIndex; // (i32,i32,i32)->i32
			case OFF_TASK_SUSPEND, OFF_TASK_FINISH -> WasmLispCompiler.TYPE_RAT_GET; // (eq)->i32
			case OFF_SUSPEND -> WasmLispCompiler.TYPE_CALLABLE_BASE + 2; // (eq,eq,eq)->eq
			case OFF_ENTER, OFF_LEAVE, OFF_FAIL -> WasmLispCompiler.TYPE_CALLABLE_BASE + 1; // (eq,eq)->eq
			default -> WasmLispCompiler.TYPE_CALLABLE_BASE; // (eq)->eq
		};
	}

	/**
	 * Builds the body of block member {@code off}.
	 * @param off the {@code OFF_*} member offset
	 * @param base the block's base function index ({@code _future_new})
	 * @param futureType the {@code TYPE_FUTURE} type index
	 * @param frameType the {@code TYPE_ASYNC_FRAME} type index
	 * @param streamType the {@code TYPE_WASI_STREAM} type index
	 * @param currentTaskGlobal the global index of the CURRENT task record
	 * @param sched the scheduler wiring, or {@code null} when the module binds no
	 * async-calling interface
	 * @param cb the callback-task wiring, or {@code null} when the module has no
	 * callback-lifted export
	 * @param identityHash whether the module's conses carry the identity-hash slot
	 * @param spillGlobal the {@code %mv-spill} channel's global index, or -1 when the
	 * program has no multiple-value consumer (the poll then publishes nothing)
	 * @param reawaitFunc {@code --report-locations}' {@code _uncaught_reawait}, which the
	 * poll hands a rejected future and its payload before re-signalling it
	 * ({@link WasmUncaughtLocations}), or -1 when the module notes no hops
	 * @param streamCheck the stream helpers' operand check
	 * ({@link WasmOperandTypes#emitStreamCheck}): a value that is no stream is the
	 * operator's type-error; null where the module builds no type-error landing
	 * @param blockExitTag whether the module has the {@code $block-exit} tag: an exit
	 * leaving a resumed frame then settles its future with {@link #STATE_EXITED}, and an
	 * await throws it again, so it reaches a block or a {@code catch} the awaiter is in
	 * @param handlerState what a resumed frame swaps in, or null when nothing reads it
	 * @param deferred whether the module can hold a {@link #STATE_DEFERRED} future
	 * @return the function body bytes (locals declaration included)
	 */
	static byte[] build(int off, int base, int futureType, int frameType, int streamType, int currentTaskGlobal,
			@org.jspecify.annotations.Nullable Sched sched, @org.jspecify.annotations.Nullable Cb cb,
			boolean identityHash, int spillGlobal, int reawaitFunc,
			WasmOperandTypes.@org.jspecify.annotations.Nullable StreamCheck streamCheck, boolean blockExitTag,
			@org.jspecify.annotations.Nullable HandlerState handlerState, boolean deferred) {
		return switch (off) {
			case OFF_NEW -> buildNew(futureType);
			case OFF_SETTLE -> buildSettleOrReject(base, futureType, 1);
			case OFF_REJECT -> buildSettleOrReject(base, futureType, 2);
			case OFF_ADD_WAITER -> buildAddWaiter(futureType, identityHash);
			case OFF_WAKE -> buildWake(base, futureType);
			case OFF_POLL -> buildPoll(futureType, spillGlobal, reawaitFunc, blockExitTag, deferred);
			case OFF_SUBTASK_FUTURE ->
				sched == null ? buildUnreachableStub() : buildSubtaskFuture(futureType, sched, identityHash);
			case OFF_SCHED_LOOP ->
				sched == null ? buildSyncForce(base) : buildSchedLoop(base, futureType, sched, identityHash);
			case OFF_WSTREAM_READ -> buildWasiStreamRead(futureType, streamType, sched, streamCheck);
			case OFF_WSTREAM_CLOSE -> buildWasiStreamClose(streamType, streamCheck);
			case OFF_WAKE_LIST -> buildWakeList(base, futureType, frameType, currentTaskGlobal, cb, identityHash,
					blockExitTag, handlerState);
			case OFF_SCHED_DISPATCH ->
				sched == null ? buildUnreachableStub() : buildSchedDispatch(base, streamType, sched, identityHash);
			case OFF_TASK_BEGIN ->
				cb == null ? buildUnreachableStub() : buildTaskBegin(currentTaskGlobal, cb, identityHash);
			case OFF_TASK_SUSPEND ->
				cb == null ? buildUnreachableStub() : buildTaskSuspend(base, currentTaskGlobal, cb, identityHash);
			case OFF_TASK_FINISH -> cb == null ? buildUnreachableStub()
					: buildTaskFinish(base, futureType, currentTaskGlobal, cb, sched, identityHash);
			case OFF_ASYNC_CB -> cb == null ? buildUnreachableStub() : buildAsyncCb(base, currentTaskGlobal, cb);
			case OFF_SUSPEND -> buildSuspend(base, frameType, identityHash);
			case OFF_ENTER -> buildEnter(base, frameType, currentTaskGlobal, handlerState);
			case OFF_LEAVE -> buildLeave(base, frameType, spillGlobal, handlerState);
			case OFF_FAIL -> buildFail(base, frameType, spillGlobal);
			default -> throw new IllegalArgumentException("unknown future runtime member: " + off);
		};
	}

	// _suspend (frame, future, i31) -> frame: the frame's state from the i31's high bits,
	// and _add_waiter(future, closure(the resume of its low bits, frame)).
	private static byte[] buildSuspend(int base, int frameType, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int PACKED = 3;
		// locals: 1x i32
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		getLocal(w, 2);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_U);
		setLocal(w, PACKED);
		getLocal(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		getLocal(w, PACKED);
		i32(w, SUSPEND_RESUME_BITS);
		w.write(Instruction.I32_SHR_U);
		structSet(w, frameType, 0);
		getLocal(w, 1);
		getLocal(w, PACKED);
		i32(w, (1 << SUSPEND_RESUME_BITS) - 1);
		w.write(Instruction.I32_AND);
		getLocal(w, 0);
		WasmEmitHelper.emitNewClosure(w, identityHash);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_ADD_WAITER);
		w.write(Instruction.DROP);
		getLocal(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _async_enter (spill, env) -> frame: the caller's stacks into the spill array, then
	// the frame {state 0, spill, a new future, env, the current task}.
	private static byte[] buildEnter(int base, int frameType, int currentTaskGlobal,
			@org.jspecify.annotations.Nullable HandlerState handlerState) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		if (handlerState != null) {
			callersSlot(w, CALLERS_HANDLERS, handlerState.handlers());
			if (handlerState.restarts() >= 0) {
				callersSlot(w, CALLERS_RESTARTS, handlerState.restarts());
			}
		}
		i32(w, 0);
		getLocal(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_NEW);
		getLocal(w, 1);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(currentTaskGlobal);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(frameType);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// spill[slot] = global, the spill array the first parameter
	private static void callersSlot(WasmWriter w, int slot, int global) {
		getLocal(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, slot);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(global);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	// global = spill[slot], the spill array the frame's
	private static void callersBack(WasmWriter w, int frameType, int slot, int global) {
		getLocal(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		structGet(w, frameType, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, slot);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(global);
	}

	// _async_leave (result, frame) -> future
	private static byte[] buildLeave(int base, int frameType, int spillGlobal,
			@org.jspecify.annotations.Nullable HandlerState handlerState) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int FUTURE = 2;
		// locals: 1x (ref null eq)
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		getLocal(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		structGet(w, frameType, 2);
		setLocal(w, FUTURE);
		getLocal(w, 0);
		getLocal(w, 1);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (handlerState != null) {
			// the stacks the body left are its own from here, its caller's come back
			handlerState.save(w, () -> {
				getLocal(w, 1);
				w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
				w.writeHeapType(frameType);
				structGet(w, frameType, 1);
			});
			callersBack(w, frameType, CALLERS_HANDLERS, handlerState.handlers());
			if (handlerState.restarts() >= 0) {
				callersBack(w, frameType, CALLERS_RESTARTS, handlerState.restarts());
			}
		}
		clearChannel(w, spillGlobal);
		getLocal(w, FUTURE);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		getLocal(w, FUTURE);
		getLocal(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_SETTLE);
		w.write(Instruction.DROP);
		clearChannel(w, spillGlobal);
		getLocal(w, FUTURE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _async_fail (payload, frame) -> future
	private static byte[] buildFail(int base, int frameType, int spillGlobal) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int FUTURE = 2;
		// locals: 1x (ref null eq)
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		getLocal(w, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		structGet(w, frameType, 2);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(FUTURE);
		getLocal(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_REJECT);
		w.write(Instruction.DROP);
		clearChannel(w, spillGlobal);
		getLocal(w, FUTURE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// The entry answers ONE value, its future, whatever the body left in the channel
	// (its values travel in the future) -- in a program whose spill global exists.
	private static void clearChannel(WasmWriter w, int spillGlobal) {
		if (spillGlobal < 0) {
			return;
		}
		refNullEq(w);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(spillGlobal);
	}

	// _future_new () -> (ref null eq): a fresh pending future.
	private static byte[] buildNew(int futureType) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		i32(w, 0);
		refNullEq(w);
		refNullEq(w);
		refNullEq(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(futureType);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _future_settle / _future_reject (future, value-or-payload) -> nil: first settle
	// wins (idempotent), then wakes the waiters.
	private static byte[] buildSettleOrReject(int base, int futureType, int state) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		// Already settled: return nil.
		castFuture(w, 0, futureType);
		structGet(w, futureType, 0);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		refNullEq(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// state = 1|2, value = arg.
		castFuture(w, 0, futureType);
		i32(w, state);
		structSet(w, futureType, 0);
		castFuture(w, 0, futureType);
		getLocal(w, 1);
		structSet(w, futureType, 1);
		// Tail: wake the waiters (returns nil).
		getLocal(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_WAKE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _future_add_waiter (future, resumeClosure) -> nil: FIFO-appends a waiter node.
	private static byte[] buildAddWaiter(int futureType, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int NODE = 2, CUR = 3;
		// locals: 2x (ref null eq)
		w.write(1);
		w.writeUnsignedLeb128(2);
		w.writeRefType(true, Type.EQ.code());
		// node = (closure . nil)
		getLocal(w, 1);
		refNullEq(w);
		WasmEmitHelper.emitNewCons(w, identityHash);
		setLocal(w, NODE);
		// Empty list: waiters = node.
		castFuture(w, 0, futureType);
		structGet(w, futureType, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		castFuture(w, 0, futureType);
		getLocal(w, NODE);
		structSet(w, futureType, 2);
		refNullEq(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Walk to the last node.
		castFuture(w, 0, futureType);
		structGet(w, futureType, 2);
		setLocal(w, CUR);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CUR);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// last.cdr = node
		castCons(w, CUR);
		getLocal(w, NODE);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		refNullEq(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _future_wake (future) -> nil: takes the waiter list (clearing it) and hands it to
	// _wake_list.
	private static byte[] buildWake(int base, int futureType) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int LIST = 1;
		// locals: 1x (ref null eq)
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		// list = fut.waiters; fut.waiters = nil
		castFuture(w, 0, futureType);
		structGet(w, futureType, 2);
		setLocal(w, LIST);
		castFuture(w, 0, futureType);
		refNullEq(w);
		structSet(w, futureType, 2);
		getLocal(w, LIST);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_WAKE_LIST);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _wake_list (waiters) -> nil: resumes each closure through the arity-1 dispatch; a
	// completed frame settles its own future (the cascade), an uncaught condition from
	// the resumed code rejects it. A waiter owned by ANOTHER task is deferred to that
	// task's ready list instead (its doorbell rung on the empty-to-nonempty transition;
	// a doorbell not yet created -- the owner is still in its eager phase -- skips the
	// ring, and the owner's suspend path drains the list).
	private static byte[] buildWakeList(int base, int futureType, int frameType, int currentTaskGlobal,
			WasmFutureRuntimeBuilder.@org.jspecify.annotations.Nullable Cb cb, boolean identityHash,
			boolean blockExitTag, @org.jspecify.annotations.Nullable HandlerState handlerState) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int LIST = 0;
		final int WASEMPTY = 1, TX = 2, RING = 3;
		final int CLOSURE = 4, FRAME = 5, RESULT = 6, PAYLOAD = 7, OWNER = 8, CELL = 9;
		// The resumer's handler state, while the frame runs under its own.
		final int SAVED_DEPTH = 10, SAVED_HANDLERS = 11, SAVED_RESTARTS = 12;
		// locals: 3x i32, 6x (ref null eq), and 1x i32, 2x (ref null eq) for the state
		w.write(handlerState != null ? 4 : 2);
		w.writeUnsignedLeb128(3);
		w.write(Type.I32);
		w.writeUnsignedLeb128(6);
		w.writeRefType(true, Type.EQ.code());
		if (handlerState != null) {
			w.writeUnsignedLeb128(1);
			w.write(Type.I32);
			w.writeUnsignedLeb128(2);
			w.writeRefType(true, Type.EQ.code());
		}
		Runnable frameSpill = () -> {
			getLocal(w, FRAME);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(frameType);
			structGet(w, frameType, 1);
		};
		Runnable restoreResumers = () -> {
			if (handlerState != null) {
				getLocal(w, SAVED_HANDLERS);
				globalSet(w, handlerState.handlers());
				if (handlerState.restarts() >= 0) {
					getLocal(w, SAVED_RESTARTS);
					globalSet(w, handlerState.restarts());
				}
				getLocal(w, SAVED_DEPTH);
				globalSet(w, handlerState.depth());
			}
		};
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $done
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $next
		getLocal(w, LIST);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1); // -> $done
		castCons(w, LIST);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		setLocal(w, CLOSURE);
		castCons(w, LIST);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, LIST);
		getLocal(w, CLOSURE);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CLOSURE);
		structGet(w, WasmLispCompiler.TYPE_CLOSURE, 1);
		setLocal(w, FRAME);
		getLocal(w, FRAME);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		structGet(w, frameType, 4);
		setLocal(w, OWNER);
		// Defer to the owner when the frame belongs to a DIFFERENT task (a null owner
		// is a synchronous boundary's frame -- no task.return inside -- and is resumed
		// directly by whichever task settled the future).
		getLocal(w, OWNER);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		getLocal(w, OWNER);
		globalGet(w, currentTaskGlobal);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (cb == null) {
			// No callback-lifted export: no frame can carry a non-null owner.
			w.write(Instruction.UNREACHABLE);
		}
		else {
			// CELL = the owner record's (doorbell-tx . (set . ready)) cons.
			castCons(w, OWNER);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			setLocal(w, CELL);
			// TX = the owner's doorbell writable end, then CELL = the (set . ready)
			// cons the ready list hangs off.
			castCons(w, CELL);
			structGet(w, WasmLispCompiler.TYPE_CONS, 0);
			unboxI31(w);
			setLocal(w, TX);
			castCons(w, CELL);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			setLocal(w, CELL);
			castCons(w, CELL);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			w.write(Instruction.REF_IS_NULL);
			setLocal(w, WASEMPTY);
			// ready = (closure . ready)
			castCons(w, CELL);
			getLocal(w, CLOSURE);
			castCons(w, CELL);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			newCons(w, identityHash);
			structSet(w, WasmLispCompiler.TYPE_CONS, 1);
			getLocal(w, WASEMPTY);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			getLocal(w, TX);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			// Ring: one u64 element out of the shared write scratch; the owner's
			// standing read is pending exactly on the empty-to-nonempty transition,
			// so the write completes immediately (a BLOCKED result is a scheduler
			// bug worth trapping on).
			getLocal(w, TX);
			i32(w, WasmLispCompiler.DB_WRITE_SCRATCH_ADDR);
			i32(w, 1);
			callOrdinal(w, cb.dbWrite());
			setLocal(w, RING);
			getLocal(w, RING);
			i32(w, -1);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
			w.write(Instruction.END); // if TX
			w.write(Instruction.END); // if WASEMPTY
			w.write(Instruction.BR, 1); // -> $next
		}
		w.write(Instruction.END); // if defer
		if (handlerState != null) {
			globalGet(w, handlerState.handlers());
			setLocal(w, SAVED_HANDLERS);
			if (handlerState.restarts() >= 0) {
				globalGet(w, handlerState.restarts());
				setLocal(w, SAVED_RESTARTS);
			}
			globalGet(w, handlerState.depth());
			setLocal(w, SAVED_DEPTH);
			handlerState.load(w, frameSpill);
		}
		// Direct resume. block $caught (result eq): the rejection payload lands here; in
		// block $exit around it, an exit's.
		if (blockExitTag) {
			w.write(Instruction.BLOCK);
			w.writeRefType(true, Type.EQ.code());
		}
		int next = blockExitTag ? 2 : 1;
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ.code());
		// try_table (result eq) (catch $lisp-cond -> $caught) [(catch $block-exit ->
		// $exit)]
		w.write(Instruction.TRY_TABLE);
		w.writeRefType(true, Type.EQ.code());
		w.writeUnsignedLeb128(blockExitTag ? 2 : 1);
		w.write(Instruction.CATCH);
		w.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
		w.writeUnsignedLeb128(0); // -> $caught
		if (blockExitTag) {
			w.write(Instruction.CATCH);
			w.writeUnsignedLeb128(WasmLispCompiler.TAG_BLOCK_EXIT);
			w.writeUnsignedLeb128(1); // -> $exit
		}
		getLocal(w, CLOSURE);
		refNullEq(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE + 1);
		w.write(Instruction.END); // try_table
		setLocal(w, RESULT);
		if (handlerState != null) {
			getLocal(w, RESULT);
			getLocal(w, FRAME);
			w.write(Instruction.REF_EQ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			handlerState.save(w, frameSpill);
			w.write(Instruction.END);
			restoreResumers.run();
		}
		// Still suspended (the resume returned its own frame): nothing to do.
		getLocal(w, RESULT);
		getLocal(w, FRAME);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(next); // -> $next (continue)
		// Completed: settle the frame's future with the result (cascades).
		getLocal(w, FRAME);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		structGet(w, frameType, 2);
		getLocal(w, RESULT);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_SETTLE);
		w.write(Instruction.DROP);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(next); // -> $next
		w.write(Instruction.END); // block $caught; payload on stack
		setLocal(w, PAYLOAD);
		restoreResumers.run();
		getLocal(w, FRAME);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(frameType);
		structGet(w, frameType, 2);
		getLocal(w, PAYLOAD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_REJECT);
		w.write(Instruction.DROP);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(next - 1); // -> $next
		if (blockExitTag) {
			w.write(Instruction.END); // block $exit; the exit's payload on stack
			setLocal(w, PAYLOAD);
			restoreResumers.run();
			getLocal(w, FRAME);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(frameType);
			structGet(w, frameType, 2);
			setLocal(w, CELL);
			// First settle wins, as _future_reject's; the waiters' polls throw it.
			castFuture(w, CELL, futureType);
			structGet(w, futureType, 0);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			castFuture(w, CELL, futureType);
			i32(w, STATE_EXITED);
			structSet(w, futureType, 0);
			castFuture(w, CELL, futureType);
			getLocal(w, PAYLOAD);
			structSet(w, futureType, 1);
			getLocal(w, CELL);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(base + OFF_WAKE);
			w.write(Instruction.DROP);
			w.write(Instruction.END);
			w.write(Instruction.BR, 0); // -> $next
		}
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block $done
		refNullEq(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _future_poll (v) -> (ref null eq): resolves settled futures (flattening chains);
	// returns a PENDING future unchanged (the await site suspends on it); throws the
	// payload of a rejected future on $lisp-cond (the memoized re-signal at await). A
	// TYPE_P1_FUTURE cannot reach an asyncMode module (its only producer, %async-run, is
	// the non-asyncMode lowering), so there is no degenerate-future branch. With a spill
	// global the poll is await's multiple-value producer: it answers one value unless
	// the last fulfilled future of the chain carries extras, which it publishes.
	private static byte[] buildPoll(int futureType, int spillGlobal, int reawaitFunc, boolean blockExitTag,
			boolean deferred) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int STATE = 1;
		// locals: 1x i32
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		if (spillGlobal >= 0) {
			refNullEq(w);
			globalSet(w, spillGlobal);
		}
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		// TYPE_FUTURE: dispatch on state.
		getLocal(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(futureType);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		castFuture(w, 0, futureType);
		structGet(w, futureType, 0);
		setLocal(w, STATE);
		// pending -> the future itself
		getLocal(w, STATE);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		getLocal(w, 0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// fulfilled -> flatten (publishing its extras: the innermost hop decides)
		getLocal(w, STATE);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (spillGlobal >= 0) {
			castFuture(w, 0, futureType);
			structGet(w, futureType, 3);
			globalSet(w, spillGlobal);
		}
		castFuture(w, 0, futureType);
		structGet(w, futureType, 1);
		setLocal(w, 0);
		w.write(Instruction.BR, 2); // -> loop (past this if and the TYPE_FUTURE if)
		w.write(Instruction.END);
		if (deferred) {
			// deferred -> run the thunk (it keeps its own answer) and resolve that
			getLocal(w, STATE);
			i32(w, STATE_DEFERRED);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			castFuture(w, 0, futureType);
			structGet(w, futureType, 1);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE);
			setLocal(w, 0);
			w.write(Instruction.BR, 2); // -> loop
			w.write(Instruction.END);
		}
		if (blockExitTag) {
			// exited -> the exit goes on from here
			getLocal(w, STATE);
			i32(w, STATE_EXITED);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			castFuture(w, 0, futureType);
			structGet(w, futureType, 1);
			w.write(Instruction.THROW);
			w.writeUnsignedLeb128(WasmLispCompiler.TAG_BLOCK_EXIT);
			w.write(Instruction.END);
		}
		// rejected -> re-signal the memoized payload, the uncaught report's note first
		// rewound to where this future's boundary left it
		if (reawaitFunc >= 0) {
			getLocal(w, 0);
			castFuture(w, 0, futureType);
			structGet(w, futureType, 1);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(reawaitFunc);
			w.write(Instruction.DROP);
		}
		castFuture(w, 0, futureType);
		structGet(w, futureType, 1);
		w.write(Instruction.THROW);
		w.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
		w.write(Instruction.END); // if TYPE_FUTURE
		// A plain value passes through.
		getLocal(w, 0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _wasi_stream_read (stream) -> future of the next chunk (nil = EOF; the first EOF
	// runs the close protocol once). A read thunk that completed immediately yields a
	// settled future; one the host reported BLOCKED yields the thunk's pending future,
	// whose registry entry (pushed by the read wrapper) gets the stream struct attached
	// so the scheduler can run the close protocol if the completion turns out to be EOF.
	private static byte[] buildWasiStreamRead(int futureType, int streamType,
			@org.jspecify.annotations.Nullable Sched sched,
			WasmOperandTypes.@org.jspecify.annotations.Nullable StreamCheck check) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int S = 0, CHUNK = 1, CUR = 2, REST = 3;
		// locals: 3x (ref null eq)
		w.write(1);
		w.writeUnsignedLeb128(3);
		w.writeRefType(true, Type.EQ.code());
		if (check != null) {
			WasmOperandTypes.emitStreamCheck(w, S, streamType, check.readId(), check);
		}
		// Drained already: a settled-nil future.
		castStream(w, S, streamType);
		structGet(w, streamType, 0);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		settledFuture(w, futureType, () -> refNullEq(w));
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// CHUNK = dispatch_0(readFn)
		castStream(w, S, streamType);
		structGet(w, streamType, 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE);
		setLocal(w, CHUNK);
		if (sched != null) {
			// A pending read: find the registry entry whose future is CHUNK (the read
			// wrapper pushed it just before returning) and attach the stream struct as
			// the entry data's cdr, then hand the pending future straight to the caller.
			getLocal(w, CHUNK);
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(futureType);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			globalGet(w, sched.registryGlobal());
			setLocal(w, CUR);
			w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $out
			w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $walk
			getLocal(w, CUR);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.BR_IF, 1); // -> $out (not registered: a settled future)
			// REST = cdr(cdr(car(CUR))) = (future . data)
			castCons(w, CUR);
			structGet(w, WasmLispCompiler.TYPE_CONS, 0);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			setLocal(w, REST);
			castCons(w, REST);
			structGet(w, WasmLispCompiler.TYPE_CONS, 0);
			getLocal(w, CHUNK);
			w.write(Instruction.REF_EQ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			// data.cdr = the stream struct ((buf . nil) -> (buf . stream))
			castCons(w, REST);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_CONS);
			getLocal(w, S);
			structSet(w, WasmLispCompiler.TYPE_CONS, 1);
			getLocal(w, CHUNK);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			castCons(w, CUR);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			setLocal(w, CUR);
			w.write(Instruction.BR, 0); // -> $walk
			w.write(Instruction.END); // loop $walk
			w.write(Instruction.END); // block $out
			w.write(Instruction.END); // if TYPE_FUTURE
		}
		// EOF: flip eof, run the close protocol once, settle to nil.
		getLocal(w, CHUNK);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitCloseOnce(w, S, streamType);
		w.write(Instruction.END);
		settledFuture(w, futureType, () -> getLocal(w, CHUNK));
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _wasi_stream_close (stream) -> nil: run the close protocol once.
	private static byte[] buildWasiStreamClose(int streamType,
			WasmOperandTypes.@org.jspecify.annotations.Nullable StreamCheck check) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int S = 0;
		w.write(0); // no locals
		if (check != null) {
			WasmOperandTypes.emitStreamCheck(w, S, streamType, check.closeId(), check);
		}
		castStream(w, S, streamType);
		structGet(w, streamType, 0);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitCloseOnce(w, S, streamType);
		w.write(Instruction.END);
		refNullEq(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// eof = 1; dispatch_0(closeFn); drop.
	private static void emitCloseOnce(WasmWriter w, int slot, int streamType) {
		castStream(w, slot, streamType);
		i32(w, 1);
		structSet(w, streamType, 0);
		castStream(w, slot, streamType);
		structGet(w, streamType, 2);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE);
		w.write(Instruction.DROP);
	}

	// struct.new futureType {1, <value>, null, null} -- a settled future.
	private static void settledFuture(WasmWriter w, int futureType, Runnable value) {
		i32(w, 1);
		value.run();
		refNullEq(w);
		refNullEq(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(futureType);
	}

	private static void castStream(WasmWriter w, int slot, int streamType) {
		getLocal(w, slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(streamType);
	}

	// A stub body for the scheduler members of a module that binds no async-calling
	// interface: nothing can produce a host-backed pending future there, so reaching
	// one is a compiler bug worth trapping on.
	private static byte[] buildUnreachableStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _subtask_future (token, lift) -> future. token = the async-lowered call's
	// (packed . retptr) cons; lift = the member's lift wrapper as a function value.
	private static byte[] buildSubtaskFuture(int futureType, Sched sched, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int TOKEN = 0, FN = 1, PACKED = 2, SUB = 3, FUT = 4;
		// locals: 2x i32, 1x (ref null eq)
		w.write(2);
		w.writeUnsignedLeb128(2);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		// PACKED = i31get(car(token))
		castCons(w, TOKEN);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		setLocal(w, PACKED);
		// Eagerly completed (status RETURNED, no subtask): lift now, and leave the future
		// pending until the scheduler's next turn: nextTurn = ((fut . value) . nextTurn).
		// A future settled at its making would not end the eager part of a body awaiting
		// it, so a body polling with (await (wait-for 0)) never let another run.
		getLocal(w, PACKED);
		i32(w, 0xF);
		w.write(Instruction.I32_AND);
		i32(w, WasmComponentImportCompiler.SUBTASK_STATUS_RETURNED);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		i32(w, 0);
		refNullEq(w);
		refNullEq(w);
		refNullEq(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(futureType);
		setLocal(w, FUT);
		getLocal(w, FUT);
		getLocal(w, FN);
		getLocal(w, TOKEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE + 1);
		newCons(w, identityHash);
		globalGet(w, sched.nextTurnGlobal());
		newCons(w, identityHash);
		globalSet(w, sched.nextTurnGlobal());
		getLocal(w, FUT);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Pending: register (subtask . (0 . (future . (lift . token)))) -- kind 0, a
		// subtask entry -- and join the subtask into the task waitable-set (created
		// lazily).
		getLocal(w, PACKED);
		i32(w, 4);
		w.write(Instruction.I32_SHR_U);
		setLocal(w, SUB);
		i32(w, 0);
		refNullEq(w);
		refNullEq(w);
		refNullEq(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(futureType);
		setLocal(w, FUT);
		// registry = ((sub . (0 . (fut . (fn . token)))) . registry)
		getLocal(w, SUB);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		getLocal(w, FUT);
		getLocal(w, FN);
		getLocal(w, TOKEN);
		newCons(w, identityHash); // (fn . token)
		newCons(w, identityHash); // (fut . ...)
		newCons(w, identityHash); // (kind . ...)
		newCons(w, identityHash); // (sub . ...)
		globalGet(w, sched.registryGlobal());
		newCons(w, identityHash);
		globalSet(w, sched.registryGlobal());
		// Lazily create the task waitable-set.
		globalGet(w, sched.setGlobal());
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		callOrdinal(w, sched.ordinals().setNew());
		globalSet(w, sched.setGlobal());
		w.write(Instruction.END);
		// waitable.join(sub, set)
		getLocal(w, SUB);
		globalGet(w, sched.setGlobal());
		callOrdinal(w, sched.ordinals().join());
		getLocal(w, FUT);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _sched_loop in a module that binds NO async-calling interface: there is no
	// waitable-set to block on, and nothing in such a module can suspend -- every future
	// it can build is settled by the time anything forces it. So forcing IS polling here,
	// exactly as it is on the Preview 1 tier, where %future-force compiles to
	// _p1_future_await and that function is the same poll. It used to be an unreachable
	// stub, which trapped its one legal caller: %future-force, the synchronous resolve
	// the
	// reactor transport (a stream response body) and sockets.lisp both spell.
	private static byte[] buildSyncForce(int base) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		getLocal(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_POLL);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _sched_loop (future) -> value: the BLOCKING driver of a synchronous boundary (the
	// top-level _start entry, and a wasm-export wrapper whose async target suspended).
	// Blocks on the task waitable-set until the driven future settles, feeding each
	// event through _sched_dispatch (whose settle cascade may settle the driven one).
	// The exit polls: a settled chain flattens to the value, a rejection re-signals on
	// $lisp-cond. The serve `handle` boundary does NOT use this: it returns the packed
	// WAIT code to the host instead and the events arrive through _async_cb.
	private static byte[] buildSchedLoop(int base, int futureType, Sched sched, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int FUT = 0, EVTP = 1, EV = 2, LIST = 3, REV = 4;
		// locals: 2x i32, 2x (ref null eq)
		w.write(2);
		w.writeUnsignedLeb128(2);
		w.write(Type.I32);
		w.writeUnsignedLeb128(2);
		w.writeRefType(true, Type.EQ.code());
		// EVTP = __ronto_alloc(8): the (waitable, payload) event scratch.
		i32(w, 8);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(sched.allocFuncIndex());
		setLocal(w, EVTP);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $done
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $next
		// Settled: exit the loop.
		castFuture(w, FUT, futureType);
		structGet(w, futureType, 0);
		w.write(Instruction.BR_IF, 1); // -> $done
		// The host calls that returned at once settle before the host is waited on.
		globalGet(w, sched.nextTurnGlobal());
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitNextTurn(w, base, sched, identityHash, LIST, REV);
		w.write(Instruction.BR, 1); // -> $next
		w.write(Instruction.END);
		// A pending future with no waitable-set is a deadlock: nothing can settle it.
		globalGet(w, sched.setGlobal());
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		// EV = waitable-set.wait(set, evtp) -- blocking, base component-model-async.
		globalGet(w, sched.setGlobal());
		getLocal(w, EVTP);
		callOrdinal(w, sched.ordinals().setWait());
		setLocal(w, EV);
		getLocal(w, EV);
		load32(w, EVTP, 0);
		load32(w, EVTP, 4);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_SCHED_DISPATCH);
		w.write(Instruction.DROP);
		w.write(Instruction.BR, 0); // -> $next
		w.write(Instruction.END); // loop $next
		w.write(Instruction.END); // block $done
		// The exit: flatten the settled chain / re-signal a rejection.
		getLocal(w, FUT);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_POLL);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _sched_dispatch (event, waitable, code) -> 0: the event-dispatch core. A subtask
	// that reports RETURNED and a stream-read or -write completion settle their registry
	// entries; every other event (a STARTED transition, an unknown waitable) is ignored.
	// A subtask's result is lifted and the subtask dropped (kind 0); a stream-read
	// completion lifts the chunk out of the staged buffer (0 bytes = EOF), recycles the
	// buffer, unjoins the stream handle (it survives for the next read) and runs the
	// stream's close protocol when the completion is EOF (kind 1); a stream-write
	// completion answers the index behind the bytes taken (KIND_WRITE_FROM and above).
	// Settling wakes the entry's waiters -- possibly deferring cross-task ones through
	// their doorbells.
	private static byte[] buildSchedDispatch(int base, int streamType, Sched sched, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int EV = 0, WAITABLE = 1, CODE = 2;
		final int KIND = 3, N = 4;
		final int PREV = 5, CUR = 6, ENTRY = 7, REST = 8, DATA = 9, VAL = 10;
		// locals: 2x i32, 6x (ref null eq)
		w.write(2);
		w.writeUnsignedLeb128(2);
		w.write(Type.I32);
		w.writeUnsignedLeb128(6);
		w.writeRefType(true, Type.EQ.code());
		getLocal(w, EV);
		i32(w, WasmComponentImportCompiler.EVENT_SUBTASK);
		w.write(Instruction.I32_EQ);
		getLocal(w, CODE);
		i32(w, WasmComponentImportCompiler.SUBTASK_STATE_RETURNED);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		getLocal(w, EV);
		i32(w, WasmComponentImportCompiler.EVENT_STREAM_READ);
		if (sched.writesFrom()) {
			// ... or EVENT_STREAM_WRITE, the event behind it
			w.write(Instruction.I32_SUB);
			i32(w, 2);
			w.write(Instruction.I32_LT_U);
		}
		else {
			w.write(Instruction.I32_EQ);
		}
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		// Find (and unlink) the registry entry whose waitable == WAITABLE.
		refNullEq(w);
		setLocal(w, PREV);
		globalGet(w, sched.registryGlobal());
		setLocal(w, CUR);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $miss
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $found
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $walk
		getLocal(w, CUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 2); // -> $miss
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		setLocal(w, ENTRY);
		castCons(w, ENTRY);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		getLocal(w, WAITABLE);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, 1); // -> $found
		getLocal(w, CUR);
		setLocal(w, PREV);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CUR);
		w.write(Instruction.BR, 0); // -> $walk
		w.write(Instruction.END); // loop $walk
		w.write(Instruction.END); // block $found
		// Unlink CUR from the registry.
		getLocal(w, PREV);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		globalSet(w, sched.registryGlobal());
		w.write(Instruction.ELSE);
		castCons(w, PREV);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.END);
		// cdr(ENTRY) = (kind . (future . data))
		castCons(w, ENTRY);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, REST);
		castCons(w, REST);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		setLocal(w, KIND);
		castCons(w, REST);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, REST); // (future . data)
		castCons(w, REST);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, DATA);
		getLocal(w, KIND);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		// kind 0 (subtask): VAL = dispatch_1(lift, token), then release the subtask.
		castCons(w, DATA);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		castCons(w, DATA);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_DISPATCH_BASE + 1);
		setLocal(w, VAL);
		getLocal(w, WAITABLE);
		callOrdinal(w, sched.ordinals().subtaskDrop());
		w.write(Instruction.ELSE);
		// kind 1 (byte-stream read) / kind 2 (handle-stream read): unjoin the handle,
		// lift the completion (0 elements = EOF; kind 1 lifts the chunk as a packed
		// (unsigned-byte 8) vector -- the octets as read, so an HTTP body stream is a
		// byte stream and a relayed body crosses exactly -- kind 2 loads the one 4-byte
		// resource handle), recycle the buffer, and run the close protocol on an EOF
		// of an attached, not-yet-closed stream (kind 2 attaches none).
		getLocal(w, WAITABLE);
		i32(w, 0);
		callOrdinal(w, sched.ordinals().join());
		getLocal(w, CODE);
		i32(w, 4);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(N); // the element count
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		getLocal(w, KIND);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ.code());
		if (sched.bytesFromMemFuncIndex() < 0) {
			// No byte-stream read exists in this module, so no kind-1 entry can ever
			// be registered: the arm is dead, and the helper it would call is absent.
			w.write(Instruction.UNREACHABLE);
		}
		else {
			castCons(w, DATA);
			structGet(w, WasmLispCompiler.TYPE_CONS, 0);
			unboxI31(w);
			getLocal(w, N);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(sched.bytesFromMemFuncIndex());
		}
		w.write(Instruction.ELSE);
		if (sched.writesFrom()) {
			// a write: KIND_WRITE_FROM + the index its piece started at
			getLocal(w, KIND);
			getLocal(w, N);
			w.write(Instruction.I32_ADD);
			i32(w, KIND_WRITE_FROM);
			w.write(Instruction.I32_SUB);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			getLocal(w, KIND);
			i32(w, 2);
			w.write(Instruction.I32_NE);
			w.write(Instruction.BR_IF, 0);
			w.write(Instruction.DROP);
		}
		castCons(w, DATA);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		w.write(Instruction.I32_LOAD, 0x02);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		refNullEq(w);
		w.write(Instruction.END);
		setLocal(w, VAL);
		// A DROPPED completion ends the stream even when it carries items, and another
		// stream.read of the handle traps -- so latch it, and the read wrappers answer
		// the next read nil without touching it. (No latch exists when the module reads
		// no stream, and then no kind 1/2 entry can be registered either.)
		StreamLatch latch = sched.latch();
		if (latch != null) {
			getLocal(w, CODE);
			getLocal(w, WAITABLE);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(latch.latchFuncIndex());
		}
		// readFree = (buf . readFree)
		castCons(w, DATA);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		globalGet(w, sched.readFreeGlobal());
		newCons(w, identityHash);
		globalSet(w, sched.readFreeGlobal());
		// EOF close protocol: DATA = the attached stream (reuse the local).
		castCons(w, DATA);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, DATA);
		getLocal(w, VAL);
		w.write(Instruction.REF_IS_NULL);
		getLocal(w, DATA);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		castStream(w, DATA, streamType);
		structGet(w, streamType, 0);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitCloseOnce(w, DATA, streamType);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END); // if kind
		// Settle the entry's future (wakes its waiters).
		castCons(w, REST);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		getLocal(w, VAL);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_SETTLE);
		w.write(Instruction.DROP);
		w.write(Instruction.END); // block $miss
		w.write(Instruction.END); // if interesting
		i32(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds {@code _stream_rename(from i32, to i32) -> i32} over the ended-stream latch
	 * ({@link StreamLatch}): the latched handle {@code from} becomes {@code to} and the
	 * answer is 1, or 0 when it is not latched. One walk for every question asked of the
	 * list: {@code (h, h)} whether an end is latched, {@code (h, -1)} gives its entry up
	 * as the end is dropped -- the host reuses handle numbers -- and {@code (-1, h)}
	 * takes an entry given up, so the list is as long as the ends latched at one time.
	 * @param listGlobal the global index of the list
	 * @return the function body bytes (reuses TYPE_INTERN)
	 */
	static byte[] buildStreamRenameBody(int listGlobal) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int FROM = 0, TO = 1, CUR = 2;
		// locals: 1x (ref null TYPE_CONS)
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_CONS);
		globalGet(w, listGlobal);
		w.write(Instruction.GC_PREFIX, REF_CAST_NULL);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		setLocal(w, CUR);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $walk
		getLocal(w, CUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		i32(w, 0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		getLocal(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		getLocal(w, FROM);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		getLocal(w, CUR);
		getLocal(w, TO);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		i32(w, 1);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		getLocal(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, REF_CAST_NULL);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		setLocal(w, CUR);
		w.write(Instruction.BR, 0); // -> $walk
		w.write(Instruction.END); // loop $walk
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds {@code _stream_latch(result i32, handle i32)}: latches the stream end when
	 * its copy's packed result reports DROPPED ({@link StreamLatch}).
	 * @param listGlobal the global index of the list
	 * @param renameFuncIndex the function index of {@code _stream_rename}
	 * @param identityHash whether the module's conses carry the identity-hash slot
	 * @return the function body bytes (reuses TYPE_WRITE_STR)
	 */
	static byte[] buildStreamLatchBody(int listGlobal, int renameFuncIndex, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int RESULT = 0, HANDLE = 1;
		w.write(0); // no locals
		getLocal(w, RESULT);
		i32(w, WasmComponentImportCompiler.COPY_RESULT_DROPPED);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		i32(w, -1);
		getLocal(w, HANDLE);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(renameFuncIndex);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		getLocal(w, HANDLE);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		globalGet(w, listGlobal);
		newCons(w, identityHash);
		globalSet(w, listGlobal);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _task_begin () -> nil: fresh task record
	// (id . (root . (rx . (tx . (set . ready))))), CURRENT = the record, task
	// waitable-set = 0 (created lazily by this task).
	private static byte[] buildTaskBegin(int currentTaskGlobal, Cb cb, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		globalGet(w, cb.taskSeqGlobal());
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		globalSet(w, cb.taskSeqGlobal());
		globalGet(w, cb.taskSeqGlobal());
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		refNullEq(w); // root
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW); // rx
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW); // tx
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW); // set
		refNullEq(w); // ready
		newCons(w, identityHash); // (set . ready)
		newCons(w, identityHash); // (tx . ...)
		newCons(w, identityHash); // (rx . ...)
		newCons(w, identityHash); // (root . ...)
		newCons(w, identityHash); // (id . ...)
		globalSet(w, currentTaskGlobal);
		i32(w, 0);
		globalSet(w, cb.setGlobal());
		refNullEq(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _task_suspend (future) -> code: record the root, ensure the task waitable-set,
	// create+arm+join the doorbell, register the task and its context slots, then
	// _task_finish (which drains ready waiters deposited before the doorbell existed).
	private static byte[] buildTaskSuspend(int base, int currentTaskGlobal, Cb cb, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int FUT = 0, RX = 1, TX = 2, R = 3, D = 4, REC = 5, CELL = 6;
		// locals: 3x i32, 1x i64, 2x (ref null eq)
		w.write(3);
		w.writeUnsignedLeb128(3);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.write(Type.I64);
		w.writeUnsignedLeb128(2);
		w.writeRefType(true, Type.EQ.code());
		globalGet(w, currentTaskGlobal);
		setLocal(w, REC);
		// CELL = cdr(REC); CELL.car = the root future.
		castCons(w, REC);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CELL);
		castCons(w, CELL);
		getLocal(w, FUT);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		// Ensure the task waitable-set (the task may have joined nothing yet).
		globalGet(w, cb.setGlobal());
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		callOrdinal(w, cb.wsNew());
		globalSet(w, cb.setGlobal());
		w.write(Instruction.END);
		// Doorbell: readable = low 32 bits, writable = high.
		callOrdinal(w, cb.dbNew());
		setLocal(w, D);
		getLocal(w, D);
		w.write(Instruction.I32_WRAP_I64);
		setLocal(w, RX);
		getLocal(w, D);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(32);
		w.write(Instruction.I64_SHR_U);
		w.write(Instruction.I32_WRAP_I64);
		setLocal(w, TX);
		// CELL = cddr(REC); CELL.car = rx; CELL = cdddr(REC); CELL.car = tx.
		castCons(w, CELL);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CELL);
		castCons(w, CELL);
		getLocal(w, RX);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		castCons(w, CELL);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CELL);
		castCons(w, CELL);
		getLocal(w, TX);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		// Standing read: nothing can have written yet, so it must report BLOCKED.
		getLocal(w, RX);
		i32(w, WasmLispCompiler.DB_READ_SCRATCH_ADDR);
		i32(w, 1);
		callOrdinal(w, cb.dbRead());
		setLocal(w, R);
		getLocal(w, R);
		i32(w, -1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		getLocal(w, RX);
		globalGet(w, cb.setGlobal());
		callOrdinal(w, cb.wJoin());
		// CELL = the (set . ready) cons; CELL.car = the task waitable-set handle
		// (wasmtime 46 has ONE context slot, so the set rides the record).
		castCons(w, CELL);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CELL);
		castCons(w, CELL);
		globalGet(w, cb.setGlobal());
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		structSet(w, WasmLispCompiler.TYPE_CONS, 0);
		// Register the task and its context identity.
		getLocal(w, REC);
		globalGet(w, cb.tasksGlobal());
		newCons(w, identityHash);
		globalSet(w, cb.tasksGlobal());
		castCons(w, REC);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		callOrdinal(w, cb.ctxSet0());
		refNullEq(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_TASK_FINISH);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _task_finish (ignored) -> code: drain the ready list and the next-turn list until
	// both are empty, then WAIT (root pending, or settled to a future that is) / EXIT
	// after unlinking the record (root fulfilled) / trap (root rejected). The next-turn
	// list is the module's, not the task's: settling an entry hands another task's waiter
	// to that task's ready list.
	private static byte[] buildTaskFinish(int base, int futureType, int currentTaskGlobal, Cb cb,
			@org.jspecify.annotations.Nullable Sched sched, boolean identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int REC = 1, CELL = 2, PREV = 3, CUR = 4;
		// locals: 4x (ref null eq)
		w.write(1);
		w.writeUnsignedLeb128(4);
		w.writeRefType(true, Type.EQ.code());
		globalGet(w, currentTaskGlobal);
		setLocal(w, REC);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $turn
		// CELL = the (set . ready) cons; drain: list = CELL.cdr, CELL.cdr = nil.
		castCons(w, REC);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CELL);
		castCons(w, CELL);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CUR); // reuse: the drained list
		castCons(w, CELL);
		refNullEq(w);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		getLocal(w, CUR);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_WAKE_LIST);
		w.write(Instruction.DROP);
		if (sched != null) {
			globalGet(w, sched.nextTurnGlobal());
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
			emitNextTurn(w, base, sched, identityHash, PREV, CUR);
			w.write(Instruction.BR, 1); // -> $turn
			w.write(Instruction.END);
		}
		w.write(Instruction.END); // loop $turn
		// The root followed through: a rejection signals here, which traps the export
		// as an error in one does (task.return never happened).
		castCons(w, REC);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_POLL);
		// Pending, or settled to a future that is: keep the task alive, wait on its set.
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(futureType);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		i32(w, WasmComponentImportCompiler.CALLBACK_CODE_WAIT);
		globalGet(w, cb.setGlobal());
		i32(w, 4);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Fulfilled: unlink the record (a task that never suspended is not registered),
		// clear CURRENT, EXIT.
		refNullEq(w);
		setLocal(w, PREV);
		globalGet(w, cb.tasksGlobal());
		setLocal(w, CUR);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $out
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $walk
		getLocal(w, CUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1); // -> $out
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		getLocal(w, REC);
		w.write(Instruction.REF_EQ);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		getLocal(w, PREV);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		globalSet(w, cb.tasksGlobal());
		w.write(Instruction.ELSE);
		castCons(w, PREV);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		structSet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.END);
		w.write(Instruction.BR, 2); // -> $out
		w.write(Instruction.END);
		getLocal(w, CUR);
		setLocal(w, PREV);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CUR);
		w.write(Instruction.BR, 0); // -> $walk
		w.write(Instruction.END); // loop $walk
		w.write(Instruction.END); // block $out
		refNullEq(w);
		globalSet(w, currentTaskGlobal);
		i32(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// The scheduler's turn over the next-turn list: takes the list, empties the global
	// and settles each entry's future in the order the calls were made (waking its
	// waiters, whose own host calls that return at once go on the emptied list, for the
	// turn after). Uses two (ref null eq) scratch locals.
	private static void emitNextTurn(WasmWriter w, int base, Sched sched, boolean identityHash, int list, int rev) {
		globalGet(w, sched.nextTurnGlobal());
		setLocal(w, list);
		refNullEq(w);
		globalSet(w, sched.nextTurnGlobal());
		refNullEq(w);
		setLocal(w, rev);
		// rev = the list reversed: oldest first.
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		getLocal(w, list);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		castCons(w, list);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		getLocal(w, rev);
		newCons(w, identityHash);
		setLocal(w, rev);
		castCons(w, list);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, list);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// _future_settle(car(entry), cdr(entry)) for each entry.
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		getLocal(w, rev);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 1);
		castCons(w, rev);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		castCons(w, rev);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_SETTLE);
		w.write(Instruction.DROP);
		castCons(w, rev);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, rev);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	// _async_cb (event, waitable, code) -> code: the real callback. Restores the task
	// identity from the context slots, re-arms+drains on a doorbell completion,
	// dispatches everything else, then finishes (WAIT again or EXIT). An escaping
	// condition keeps the trap shape (catch_all -> unreachable), like every other
	// host-callable entry.
	private static byte[] buildAsyncCb(int base, int currentTaskGlobal, Cb cb) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int EV = 0, WAITABLE = 1, CODE = 2;
		final int TID = 3, RX = 4, R = 5;
		final int CUR = 6, ENTRY = 7;
		// locals: 3x i32, 2x (ref null eq)
		w.write(2);
		w.writeUnsignedLeb128(3);
		w.write(Type.I32);
		w.writeUnsignedLeb128(2);
		w.writeRefType(true, Type.EQ.code());
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.TRY_TABLE, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.CATCH_ALL);
		w.writeUnsignedLeb128(0);
		// Restore the task identity: the record, found by the context-slot task id in
		// the task list (a missing record is a scheduler bug worth trapping on), then
		// the set handle out of the record.
		callOrdinal(w, cb.ctxGet0());
		setLocal(w, TID);
		globalGet(w, cb.tasksGlobal());
		setLocal(w, CUR);
		w.write(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY); // $found
		w.write(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY); // $walk
		getLocal(w, CUR);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		setLocal(w, ENTRY);
		castCons(w, ENTRY);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		getLocal(w, TID);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, 1); // -> $found
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CUR);
		w.write(Instruction.BR, 0); // -> $walk
		w.write(Instruction.END); // loop $walk
		w.write(Instruction.END); // block $found
		getLocal(w, ENTRY);
		globalSet(w, currentTaskGlobal);
		// RX = the task's doorbell readable end; the set handle global is restored
		// from the record's (set . ready) cons.
		castCons(w, ENTRY);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, CUR); // reuse: the (rx . (tx . (set . ready))) tail
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		setLocal(w, RX);
		castCons(w, CUR);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		unboxI31(w);
		globalSet(w, cb.setGlobal());
		getLocal(w, EV);
		i32(w, WasmComponentImportCompiler.EVENT_STREAM_READ);
		w.write(Instruction.I32_EQ);
		getLocal(w, WAITABLE);
		getLocal(w, RX);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		// A doorbell ring: re-arm the standing read BEFORE draining, so a ring
		// during the drain queues the next event. No write can be pending here
		// (rings only happen against a pending read), so the re-arm must BLOCK.
		getLocal(w, RX);
		i32(w, WasmLispCompiler.DB_READ_SCRATCH_ADDR);
		i32(w, 1);
		callOrdinal(w, cb.dbRead());
		setLocal(w, R);
		getLocal(w, R);
		i32(w, -1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		getLocal(w, EV);
		getLocal(w, WAITABLE);
		getLocal(w, CODE);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_SCHED_DISPATCH);
		w.write(Instruction.DROP);
		w.write(Instruction.END);
		refNullEq(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(base + OFF_TASK_FINISH);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // try_table
		w.write(Instruction.END); // block
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	private static void unboxI31(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	private static void newCons(WasmWriter w, boolean identityHash) {
		WasmEmitHelper.emitNewCons(w, identityHash);
	}

	private static void globalGet(WasmWriter w, int index) {
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(index);
	}

	private static void globalSet(WasmWriter w, int index) {
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(index);
	}

	private static void callOrdinal(WasmWriter w, int ordinal) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + ordinal);
	}

	private static void load32(WasmWriter w, int addrLocal, int offset) {
		getLocal(w, addrLocal);
		w.write(Instruction.I32_LOAD, 0x02);
		w.writeUnsignedLeb128(offset);
	}

	private static void castFuture(WasmWriter w, int slot, int futureType) {
		getLocal(w, slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(futureType);
	}

	private static void castCons(WasmWriter w, int slot) {
		getLocal(w, slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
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

	private static void refNullEq(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
	}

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

}
