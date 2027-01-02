package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.ImportEntry;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A run of instructions a module repeats, written once: every place it stands becomes a
 * call of a function holding it.
 * <p>
 * A run is a window of one function's instructions that is whole by itself: its blocks
 * open and close inside it, no branch leaves it, and what it catches lands inside it.
 * What it takes off the operand stack below it are the function's first parameters, the
 * locals whose value it reads the following ones, in the order it first names them; a
 * local it writes before anything else is one the function has to itself. What it leaves,
 * one value at most, is the result: on the stack, or in a local it wrote that some path
 * behind it reads, which a place stores into behind the call. Two windows are one run
 * when their instructions are the same bytes but for the locals they name, which
 * correspond one to one with equal types, and they take and leave values of the same
 * types. A place calls the function with the locals it takes pushed behind what is
 * already on the stack; a local is its frame's own and no instruction in front of the
 * window's first is moved, so reading it there reads the value the window read. A window
 * that writes a local a catch around it reads is none, since the catch would find what
 * the local held in front of it.
 * <p>
 * A window behind which nothing of its function runs, since it ends in a tail call or
 * leaves on the stack what the function then returns, has a tail call for its place: the
 * frame of the function made of it takes the place of the one it stood in. It may leave
 * from inside its blocks too, by a return, a tail call or a branch to where the function
 * returns, all of which the function made of it does in its own name. Under a catch of
 * its function no window does: what is thrown behind a tail call passes the catch by.
 * <p>
 * The types are the validator's: a walk over each function gives the operand stack in
 * front of every instruction as the types a validator derives (a call's results, a
 * local's declared type, a cast's target, the type a label gives what a conditional
 * branch to it leaves), so a function made of a window validates as the window did, and
 * what follows the call sees the type it saw. A window that takes or leaves a value the
 * walk does not type, or that stands where no path reaches, is left alone, and so is a
 * function holding an instruction the walk does not know.
 * <p>
 * A window calls no function that can come to call the one it stands in, but where the
 * made function's frame is none more on that way: where its place is a tail call, and by
 * a last call that answers all the window leaves, which is the made function's tail call.
 * The frame a made function adds is then on no path a recursion repeats, and a program
 * recurses as deep as it did. Every call of a module the pass reads names its callee -- a
 * table makes the pass leave the module alone, and a call through a reference is no
 * instruction the module's readers know -- so the calls are all there is to follow inside
 * the module; a host function that calls back into the module is not followed. Nor is a
 * call of cold code ({@link WasmColdCode}): what reports a failure may call anything, and
 * a recursion that comes by it pays a throw a turn. A function the caller names keeps its
 * body: the ones every path of a program runs through, where a frame more is paid the
 * most times.
 * <p>
 * None of that is asked of a window of cold code itself, whose frame is paid once, or
 * with a throw. A level that prefers speed ({@link #outlineAside}) has such windows, as
 * the functions that keep their bodies do, and the longer ones of a miss, whose frame no
 * value of the type its test expects pays; of a function the caller names as one written
 * for its bytes it has every window. A miss that asks for another type in turn is a
 * dispatch, each arm of which some value is expected at, and stays.
 * <p>
 * The runs are taken greedily, the one saving the most bytes first, each place once; the
 * pass repeats over its own output while it finds more, so a run of calls of made
 * functions is a run too. The bytes are the finished module's: the pass reads a module
 * whose indices {@link WasmIndexOrder} has ordered and counts a made function's index as
 * the length that order will give it, by the calls there are of it. It appends functions
 * and types and renumbers nothing.
 */
public final class WasmOutliner {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	/** The instructions a window may hold. */
	private static final int MAX_WINDOW = 48;

	/** The parameters a made function may take: stack values and locals together. */
	private static final int MAX_PARAMS = 8;

	/** The locals a made function may have to itself. */
	private static final int MAX_OWN = 8;

	/** The times the pass runs over its own output. */
	private static final int MAX_ROUNDS = 4;

	/**
	 * The bytes a window must hold beyond the reads of its locals, which stay where it
	 * stood: one more than a call.
	 */
	private static final int MIN_BODY = 4;

	/**
	 * The same for a window of a miss, where a level that prefers speed takes it: enough
	 * that the call is little beside it.
	 */
	private static final int MIN_MISS_BODY = 24;

	/** The bytes a run must save, over what its function costs, to be made. */
	private static final int MIN_RUN_SAVING = 4;

	/** What stands for a tail call in a window's hash, its callee behind it. */
	private static final long TAIL_CALL = (long) Instruction.RETURN_CALL << 32;

	/** A type the walk does not derive: a window taking or leaving one is left alone. */
	private static final ValType UNKNOWN = new ValType(0, 0, false);

	private WasmOutliner() {
	}

	/**
	 * A module with its runs made functions, and where each of its functions went.
	 *
	 * @param module the module, its indices ordered by use again
	 * @param funcRemap the function index the input had to the one the module has,
	 * imports included; null when the functions kept their indices
	 * @param made the functions that are runs, by the index the module has
	 */
	public record Outlined(byte[] module, int @Nullable [] funcRemap, BitSet made) {
	}

	/** Which windows of a function the pass takes. */
	private enum Windows {

		ALL,

		/** The ones of its cold code and of its misses. */
		ASIDE,

		COLD, NONE

	}

	/**
	 * What of a module the pass reads.
	 *
	 * @param windows the windows it takes of each function, by index
	 * @param made the ones it takes of the functions it makes
	 * @param single the functions that run once whatever calls them
	 */
	private record Scope(Windows[] windows, Windows made, BitSet single) {

		static Scope of(byte[] module, IntFunction<Windows> windows, Windows made, IntPredicate single) {
			int functions = WasmSections.functionCount(module);
			return new Scope(IntStream.range(0, functions).mapToObj(windows).toArray(Windows[]::new), made,
					IntStream.range(0, functions).filter(single).collect(BitSet::new, BitSet::set, BitSet::or));
		}

		/** The same functions by the indices they have been moved to. */
		Scope moved(int[] to) {
			Windows[] windows = new Windows[to.length];
			Arrays.fill(windows, this.made);
			for (int f = 0; f < this.windows.length; f++) {
				windows[to[f]] = this.windows[f];
			}
			return new Scope(windows, this.made,
					this.single.stream().map(f -> to[f]).collect(BitSet::new, BitSet::set, BitSet::or));
		}

		Windows windows(int function) {
			return function < this.windows.length ? this.windows[function] : this.made;
		}

	}

	/**
	 * Makes a function of every run that pays for one.
	 * @param module a core WASM module (the 8-byte header followed by sections), its
	 * indices ordered by use
	 * @param whole whether a function, by its index, keeps its body as it is but for its
	 * cold code
	 * @param single whether a function runs once, whatever calls it
	 * @return the module with the runs' places calling the functions it made, ordered by
	 * use again; the input itself when no run pays, or the module holds a table or an
	 * element section, which the order does not read
	 */
	public static Outlined outline(byte[] module, IntPredicate whole, IntPredicate single) {
		return outline(module, whole, single, WasmParallel.threads());
	}

	/**
	 * Outlines as {@link #outline(byte[], IntPredicate, IntPredicate)} does, spreading
	 * the per-function analysis and scans over {@code threads} threads: the answer is the
	 * same whatever the count.
	 * @param module the module
	 * @param whole the functions kept whole
	 * @param single the functions that run once
	 * @param threads the threads the per-function work may use
	 * @return the outlined module
	 */
	static Outlined outline(byte[] module, IntPredicate whole, IntPredicate single, int threads) {
		return outline(module, Scope.of(module, f -> whole.test(f) ? Windows.COLD : Windows.ALL, Windows.ALL, single),
				threads);
	}

	/**
	 * Makes a function of every run of a module's cold code, of its misses and of the
	 * functions named that pays for one, and leaves the rest as it is.
	 * @param module a core WASM module (the 8-byte header followed by sections), its
	 * indices ordered by use
	 * @param sized whether a function, by its index, is written for its bytes, whatever
	 * the module is
	 * @param single whether a function runs once, whatever calls it
	 * @return the module, as {@link #outline(byte[], IntPredicate, IntPredicate)} answers
	 * it
	 */
	public static Outlined outlineAside(byte[] module, IntPredicate sized, IntPredicate single) {
		return outline(module,
				Scope.of(module, f -> sized.test(f) ? Windows.ALL : Windows.ASIDE, Windows.ASIDE, single),
				WasmParallel.threads());
	}

	private static Outlined outline(byte[] module, Scope scope, int threads) {
		if (hasTable(module)) {
			return new Outlined(module, null, new BitSet());
		}
		int functions = WasmSections.functionCount(module);
		int @Nullable [] remap = null;
		byte[] current = module;
		for (int round = 0; round < MAX_ROUNDS; round++) {
			byte[] next = round(current, scope, threads);
			if (next == current) {
				break;
			}
			// The indices by use again: the next round reads the bytes the module will
			// have.
			WasmIndexOrder.Reordered ordered = WasmIndexOrder.reorder(next);
			int @Nullable [] moved = ordered.funcRemap();
			if (moved != null) {
				scope = scope.moved(moved);
				int[] composed = new int[functions];
				for (int f = 0; f < functions; f++) {
					composed[f] = moved[remap == null ? f : remap[f]];
				}
				remap = composed;
			}
			current = ordered.module();
		}
		BitSet made = new BitSet();
		made.set(0, WasmSections.functionCount(current));
		for (int f = 0; f < functions; f++) {
			made.clear(remap == null ? f : remap[f]);
		}
		return new Outlined(current, remap, made);
	}

	private static boolean hasTable(byte[] module) {
		return WasmSections.find(WasmSections.parseSections(module), SEC_TABLE) != null;
	}

	/**
	 * What outlining would save were ONLY the functions the predicate names the ones it
	 * read, as each function's share: a run's saving divided over the functions that hold
	 * its places. Another pass that rewrites those bodies uses it to price the bytes the
	 * outliner would otherwise share.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param only whether a function, by its index, is one of the bodies read
	 * @return each function's share of the saving, by its index; zeros for none, or where
	 * the module holds a table and the pass declines it
	 */
	static int[] savingByFunction(byte[] module, IntPredicate only) {
		return savingByFunction(module, only, WasmParallel.threads());
	}

	static int[] savingByFunction(byte[] module, IntPredicate only, int threads) {
		int[] share = new int[WasmSections.functionCount(module)];
		@Nullable Reading reading = hasTable(module) ? null : Reading.of(module,
				Scope.of(module, f -> only.test(f) ? Windows.ALL : Windows.NONE, Windows.NONE, f -> false), threads);
		if (reading == null) {
			return share;
		}
		for (Made made : chosen(reading, threads)) {
			Map<Integer, Integer> perFunction = new HashMap<>();
			for (long place : made.places()) {
				perFunction.merge(placeFunction(place), 1, Integer::sum);
			}
			int each = made.saving() / made.places().size();
			int rest = made.saving() - each * made.places().size();
			for (Map.Entry<Integer, Integer> e : perFunction.entrySet()) {
				share[reading.imported + e.getKey()] += each * e.getValue() + rest;
				rest = 0;
			}
		}
		return share;
	}

	// --- The module as the pass reads it ---

	/** One value on the operand stack, and what is below it. */
	private record Node(ValType type, @Nullable Node below) {
	}

	/** A function's body with the operand stack in front of each of its instructions. */
	private static final class Fn {

		final byte[] entry;

		final List<Instr> code;

		/** The parameters, then the declared locals. */
		final ValType[] locals;

		/** The operand stack in front of each instruction; null where it is empty. */
		final @Nullable Node[] before;

		/** The stack's height in front of each instruction, over the whole function. */
		final int[] height;

		/** The height once the instruction has taken its operands. */
		final int[] low;

		/** Whether no path reaches the instruction. */
		final boolean[] dead;

		/** A hash of each instruction's bytes. */
		final long[] hash;

		/** What the function returns. */
		final List<ValType> results;

		/**
		 * What the callee of each tail call returns, and of each call that may be made
		 * one, which none of a host's function is; null for any other instruction.
		 */
		final @Nullable List<ValType>[] returned;

		/** The instructions a catch of the function covers. */
		final BitSet guarded = new BitSet();

		/**
		 * The instructions from which the function does nothing but return what is on the
		 * stack in front of them.
		 */
		final BitSet exits = new BitSet();

		/** The branches to such a place that carry what the function returns. */
		final BitSet leaving = new BitSet();

		/**
		 * How much a window that is not cold holds beside its parameters, at the least.
		 */
		final int least;

		/**
		 * The cold instructions; an {@code else} and an {@code end} count as such, what
		 * opened them being in the window with them.
		 */
		final BitSet cold = new BitSet();

		/** The ones a window may hold. */
		final BitSet taken = new BitSet();

		/**
		 * What of the locals is read later; null where no window writes one, telling so
		 * taking more than {@link WasmLocalFlow#MAX_BITS}.
		 */
		final WasmLocalFlow.@Nullable Live live;

		@SuppressWarnings("unchecked")
		Fn(byte[] entry, List<Instr> code, ValType[] locals, List<ValType> results, Context cx, Windows windows,
				BitSet cold, BitSet misses) {
			this.entry = entry;
			this.code = code;
			this.locals = locals;
			this.results = results;
			int n = code.size();
			this.returned = new List[n];
			this.before = new Node[n];
			this.height = new int[n];
			this.low = new int[n];
			this.dead = new boolean[n];
			this.hash = new long[n];
			this.least = windows == Windows.ALL ? MIN_BODY : MIN_MISS_BODY;
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				this.cold.set(i, in.op == Instruction.ELSE || in.op == Instruction.END || cold.get(in.start));
				this.taken.set(i, this.cold.get(i) || windows == Windows.ALL
						|| windows == Windows.ASIDE && misses.get(in.start) && !asksType(in));
				if (in.op == Instruction.RETURN_CALL || in.op == Instruction.CALL && in.a >= cx.imported()) {
					this.returned[i] = cx.funcTypes()[(int) in.a].results();
				}
			}
			int[] parents = WasmCodeModel.parents(code);
			for (int i = 0; i < n; i++) {
				int around = parents[i];
				this.guarded.set(i,
						around >= 0 && (code.get(around).op == Instruction.TRY_TABLE || this.guarded.get(around)));
			}
			for (int i = n - 1; i >= 0; i--) {
				Instr in = code.get(i);
				if (in.isBranch()) {
					int block = WasmCodeModel.target(parents, i, (int) in.a);
					Instr opener = block < 0 ? null : code.get(block);
					this.leaving.set(i,
							opener == null || opener.op != Instruction.LOOP
									&& Objects.requireNonNull(opener.blockType).results().equals(results)
									&& this.exits.get(opener.match));
				}
				this.exits.set(i, switch (in.op) {
					case Instruction.RETURN -> true;
					case Instruction.BR -> this.leaving.get(i);
					case Instruction.ELSE -> this.exits.get(code.get(in.match).match);
					case Instruction.END -> i == n - 1 || this.exits.get(i + 1);
					default -> false;
				});
			}
			WasmLocalFlow flow = new WasmLocalFlow(code);
			this.live = (long) locals.length * flow.nodes() > WasmLocalFlow.MAX_BITS ? null : flow.live(locals.length);
		}

		/** Whether an instruction is a tail call of a function it names. */
		boolean tailCall(int at) {
			return this.code.get(at).op == Instruction.RETURN_CALL;
		}

		/**
		 * How many values a window leaves on the stack, or its function by its tail call.
		 * @param low the lowest the stack is in the window
		 */
		int results(int end, int low) {
			return tailCall(end) ? Objects.requireNonNull(this.returned[end]).size() : this.height[end + 1] - low;
		}

		/**
		 * Whether nothing of the function runs behind a window, so that its place is a
		 * tail call.
		 * @param left the local the window hands back
		 * @param results how many values it leaves on the stack
		 */
		boolean leaves(int start, int end, int left, int results) {
			return !this.guarded.get(start) && (tailCall(end)
					|| left == Names.NONE && results == this.results.size() && this.exits.get(end + 1));
		}

		/**
		 * Whether a window's last instruction is a call that answers all it leaves: the
		 * function made of it leaves by that call.
		 */
		boolean endsInCall(int end, int left, int results) {
			List<ValType> answered = this.returned[end];
			return left == Names.NONE && answered != null && answered.size() == results;
		}

		/**
		 * The type of the one value a window leaves on the stack.
		 * @param out whether it leaves the function from inside its blocks too, with what
		 * the function is declared to return
		 */
		ValType result(int end, boolean out) {
			if (out) {
				return this.results.get(0);
			}
			return tailCall(end) ? Objects.requireNonNull(this.returned[end]).get(0)
					: Objects.requireNonNull(this.before[end + 1]).type();
		}

	}

	private record Context(TypeSection types, FuncType[] funcTypes, int imported, ValType[] globalTypes) {
	}

	/**
	 * One frame of the walk: where its block began, whether a branch to it goes back to
	 * its beginning, and what the code around it was.
	 */
	private record Frame(@Nullable Node base, int height, BlockType type, boolean loop, boolean outerDead) {
	}

	/**
	 * Whether two instructions are a boxed constant: a place reads one from a global in
	 * the bytes of a call ({@link WasmSharedConstants}), and a function that takes one as
	 * an argument may take the number ({@link WasmI31Arguments}).
	 */
	private static boolean isBox(Instr in, Instr next) {
		return in.op == Instruction.I32_CONST && next.op == Instruction.GC_PREFIX
				&& next.sub == Instruction.I31_REF_NEW;
	}

	/**
	 * Whether an instruction asks whether a value has a type and runs on either way.
	 */
	private static boolean asksType(Instr in) {
		return in.op == Instruction.GC_PREFIX && in.sub == Instruction.REF_TEST;
	}

	/**
	 * Walks one body as a validator does, recording the operand stack in front of every
	 * instruction.
	 * @param windows which of its windows are taken
	 * @param cold where its cold instructions begin
	 * @param misses where the instructions of its misses do
	 * @return the walked body, or null when it holds something the walk does not know
	 */
	private static @Nullable Fn analyze(byte[] entry, FuncType type, Context cx, Windows windows, BitSet cold,
			BitSet misses) {
		WasmCodeModel.Body body = WasmCodeModel.decode(entry, cx.types());
		List<Instr> code = body.code();
		if (code.size() >= 1 << 24) {
			return null;
		}
		ValType[] locals = new ValType[type.params().size() + body.locals().size()];
		for (int i = 0; i < type.params().size(); i++) {
			locals[i] = type.params().get(i);
		}
		for (int i = 0; i < body.locals().size(); i++) {
			locals[type.params().size() + i] = body.locals().get(i);
		}
		Fn fn = new Fn(entry, code, locals, type.results(), cx, windows, cold, misses);
		if (!new Walk(fn, type.results(), cx).run()) {
			return null;
		}
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			long h = 0xcbf29ce484222325L;
			for (int p = in.start; p < in.end; p++) {
				h = (h ^ (entry[p] & 0xff)) * 0x100000001b3L;
			}
			fn.hash[i] = h;
		}
		return fn;
	}

	private static final class Walk {

		private final Fn fn;

		/** What the function returns: the values a branch out of every block carries. */
		private final List<ValType> results;

		private final Context cx;

		private @Nullable Node top;

		private int height;

		/** The lowest the stack has been during the instruction being walked. */
		private int lowest;

		private boolean dead;

		private final List<Frame> frames = new ArrayList<>();

		Walk(Fn fn, List<ValType> results, Context cx) {
			this.fn = fn;
			this.results = results;
			this.cx = cx;
		}

		boolean run() {
			List<Instr> code = this.fn.code;
			for (int i = 0; i < code.size(); i++) {
				Instr in = code.get(i);
				this.fn.before[i] = this.top;
				this.fn.height[i] = this.height;
				this.fn.dead[i] = this.dead;
				this.fn.low[i] = this.height;
				if (in.isOpener()) {
					BlockType bt = Objects.requireNonNull(in.blockType);
					boolean loop = in.op == Instruction.LOOP;
					if (this.dead) {
						this.frames.add(new Frame(this.top, this.height, bt, loop, true));
						continue;
					}
					this.lowest = this.height;
					pop(in.op == Instruction.IF ? 1 + bt.params().size() : bt.params().size());
					this.fn.low[i] = this.height;
					this.frames.add(new Frame(this.top, this.height, bt, loop, false));
					pushAll(bt.params());
					continue;
				}
				if (in.op == Instruction.ELSE) {
					Frame f = this.frames.get(this.frames.size() - 1);
					reset(f, f.type().params());
					continue;
				}
				if (in.op == Instruction.END) {
					if (this.frames.isEmpty()) {
						return i == code.size() - 1;
					}
					Frame f = this.frames.remove(this.frames.size() - 1);
					reset(f, f.type().results());
					continue;
				}
				if (this.dead) {
					continue;
				}
				this.lowest = this.height;
				if (!step(in)) {
					return false;
				}
				this.fn.low[i] = this.lowest;
			}
			return false;
		}

		private void reset(Frame f, List<ValType> values) {
			this.dead = f.outerDead();
			this.top = f.base();
			this.height = f.height();
			if (!this.dead) {
				pushAll(values);
			}
		}

		private void pop(int count) {
			for (int k = 0; k < count; k++) {
				Node node = this.top;
				if (node == null) {
					throw new IllegalStateException("operand stack underflow");
				}
				this.top = node.below();
				this.height--;
			}
			this.lowest = Math.min(this.lowest, this.height);
		}

		// The reference type of a function: a ref to the type it is declared with.
		private ValType funcRefType(int f) {
			FuncType ft = this.cx.funcTypes()[f];
			for (int t = 0; t < this.cx.types().count(); t++) {
				if (ft.equals(this.cx.types().types().get(t))) {
					return new ValType(0x64, t, false);
				}
			}
			return UNKNOWN;
		}

		private ValType popType() {
			Node node = this.top;
			if (node == null) {
				throw new IllegalStateException("operand stack underflow");
			}
			pop(1);
			return node.type();
		}

		private void push(ValType type) {
			this.top = new Node(type, this.top);
			this.height++;
		}

		private void pushAll(List<ValType> types) {
			for (ValType t : types) {
				push(t);
			}
		}

		/** The values a branch to a label carries. */
		private List<ValType> carried(int label) {
			if (label == this.frames.size()) {
				return this.results;
			}
			Frame f = this.frames.get(this.frames.size() - 1 - label);
			return f.loop() ? f.type().params() : f.type().results();
		}

		// A branch that may not be taken leaves the values it would have carried, as the
		// types the label gives them: what a validator has there, which may know less of
		// a value than the instruction that pushed it did.
		private void carry(List<ValType> values) {
			pop(values.size());
			pushAll(values);
		}

		private boolean step(Instr in) {
			int op = in.op;
			if (op >= 0x45 && op <= 0xC4) {
				pop(WasmCodeModel.numericPops(op));
				push(WasmStackTypes.numericResult(op));
				return true;
			}
			switch (op) {
				case Instruction.UNREACHABLE, Instruction.BR, Instruction.RETURN -> this.dead = true;
				case Instruction.RETURN_CALL -> {
					pop(this.cx.funcTypes()[(int) in.a].params().size());
					this.dead = true;
				}
				case Instruction.THROW, Instruction.THROW_REF, Instruction.BR_TABLE, Instruction.RETURN_CALL_REF ->
					this.dead = true;
				case Instruction.NOP -> {
				}
				case Instruction.BR_IF -> {
					pop(1);
					carry(carried((int) in.a));
				}
				case Instruction.BR_ON_NULL -> {
					ValType tested = popType();
					carry(carried((int) in.a));
					push(tested.isRef() ? new ValType(0x64, tested.heap(), false) : UNKNOWN);
				}
				case Instruction.BR_ON_NON_NULL -> {
					pop(1);
					carryBelow((int) in.a);
				}
				case Instruction.DROP, Instruction.SET_LOCAL, Instruction.SET_GLOBAL -> pop(1);
				case Instruction.CALL -> {
					FuncType ft = this.cx.funcTypes()[(int) in.a];
					pop(ft.params().size());
					pushAll(ft.results());
				}
				case Instruction.CALL_REF -> {
					FuncType ft = this.cx.types().func((int) in.a);
					pop(1); // the function reference, on top of the arguments
					pop(ft.params().size());
					pushAll(ft.results());
				}
				case Instruction.REF_FUNC -> push(funcRefType((int) in.a));
				case Instruction.SELECT -> {
					pop(1);
					ValType second = popType();
					ValType first = popType();
					push(first.equals(second) ? first : UNKNOWN);
				}
				case Instruction.GET_LOCAL -> push(this.fn.locals[(int) in.a]);
				case Instruction.TEE_LOCAL -> {
					pop(1);
					push(this.fn.locals[(int) in.a]);
				}
				case Instruction.GET_GLOBAL -> push(this.cx.globalTypes()[(int) in.a]);
				case 0x3F -> push(ValType.I32); // memory.size
				case 0x40 -> { // memory.grow
					pop(1);
					push(ValType.I32);
				}
				case Instruction.I32_CONST -> push(ValType.I32);
				case Instruction.I64_CONST -> push(ValType.I64);
				case Instruction.F32_CONST -> push(ValType.F32);
				case Instruction.F64_CONST -> push(ValType.F64);
				case Instruction.REF_NULL -> push(new ValType(0x63, (int) in.a, true));
				case Instruction.REF_IS_NULL -> {
					pop(1);
					push(ValType.I32);
				}
				case Instruction.REF_EQ -> {
					pop(2);
					push(ValType.I32);
				}
				case Instruction.GC_PREFIX -> {
					return gc(in);
				}
				case Instruction.MISC_PREFIX -> {
					if (in.sub <= 0x07) { // the saturating truncations
						pop(1);
						push(in.sub <= 0x03 ? ValType.I32 : ValType.I64);
					}
					else if (in.sub == 0x0A || in.sub == 0x0B) { // memory.copy,
																	// memory.fill
						pop(3);
					}
					else {
						return false;
					}
				}
				case 0xFD -> {
					int[] effect = WasmCodeModel.simdArity(in.sub);
					pop(effect[0]);
					for (int k = 0; k < effect[1]; k++) {
						push(UNKNOWN);
					}
				}
				default -> {
					if (op >= 0x28 && op <= 0x35) { // the loads
						pop(1);
						push(op == 0x28 || (op >= 0x2C && op <= 0x2F) ? ValType.I32
								: op == 0x2A ? ValType.F32 : op == 0x2B ? ValType.F64 : ValType.I64);
					}
					else if (op >= 0x36 && op <= 0x3E) { // the stores
						pop(2);
					}
					else {
						return false;
					}
				}
			}
			return true;
		}

		private boolean gc(Instr in) {
			List<TypeDef> defs = this.cx.types().types();
			switch (in.sub) {
				case 0x00 -> { // struct.new
					if (!(defs.get((int) in.a) instanceof WasmCodeModel.StructType st)) {
						return false;
					}
					pop(st.fields().size());
					push(new ValType(0x64, (int) in.a, false));
				}
				case 0x01 -> push(new ValType(0x64, (int) in.a, false)); // struct.new_default
				case 0x02, 0x03, 0x04 -> { // struct.get, _s, _u
					if (!(defs.get((int) in.a) instanceof WasmCodeModel.StructType st)) {
						return false;
					}
					pop(1);
					push(WasmStackTypes.unpacked(st.fields().get((int) in.b)));
				}
				case 0x05 -> pop(2); // struct.set
				case 0x06 -> { // array.new
					pop(2);
					push(new ValType(0x64, (int) in.a, false));
				}
				case 0x07 -> { // array.new_default
					pop(1);
					push(new ValType(0x64, (int) in.a, false));
				}
				case 0x08 -> { // array.new_fixed
					pop((int) in.b);
					push(new ValType(0x64, (int) in.a, false));
				}
				case 0x0B, 0x0C, 0x0D -> { // array.get, _s, _u
					if (!(defs.get((int) in.a) instanceof WasmCodeModel.ArrayType at)) {
						return false;
					}
					pop(2);
					push(WasmStackTypes.unpacked(at.elem()));
				}
				case 0x0E -> pop(3); // array.set
				case 0x0F -> { // array.len
					pop(1);
					push(ValType.I32);
				}
				case 0x10 -> pop(4); // array.fill
				case 0x11 -> pop(5); // array.copy
				case 0x14, 0x15, 0x1D, 0x1E -> { // ref.test, i31.get_s, _u
					pop(1);
					push(ValType.I32);
				}
				case 0x16 -> { // ref.cast (ref T)
					pop(1);
					push(new ValType(0x64, (int) in.a, false));
				}
				case 0x17 -> { // ref.cast (ref null T)
					pop(1);
					push(new ValType(0x63, (int) in.a, true));
				}
				case 0x18 -> { // br_on_cast: what is not the target goes on
					WasmCodeModel.CastBranch cast = Objects.requireNonNull(in.cast);
					pop(1);
					carryBelow((int) in.a);
					boolean nullable = cast.fromNullable() && !cast.toNullable();
					push(new ValType(nullable ? 0x63 : 0x64, cast.from(), nullable));
				}
				case 0x19 -> { // br_on_cast_fail: the target goes on
					WasmCodeModel.CastBranch cast = Objects.requireNonNull(in.cast);
					pop(1);
					carryBelow((int) in.a);
					push(new ValType(cast.toNullable() ? 0x63 : 0x64, cast.to(), cast.toNullable()));
				}
				case 0x1C -> { // ref.i31
					pop(1);
					push(new ValType(0x64, WasmCodeModel.HEAP_I31, false));
				}
				default -> {
					return false;
				}
			}
			return true;
		}

		// The values a branch carries below the reference it tests and takes along.
		private void carryBelow(int label) {
			List<ValType> values = carried(label);
			if (values.isEmpty()) {
				throw new IllegalStateException("a branch taking a reference to a label that takes nothing");
			}
			carry(values.subList(0, values.size() - 1));
		}

	}

	// --- The windows ---

	private interface Visitor {

		/**
		 * One window: instructions {@code [start, end]} of a function, taking
		 * {@code inputs} values off the stack.
		 * @param body the window's bytes beyond the reads of the locals it takes
		 * @param result the type of the value it leaves on the stack, null for none
		 */
		void window(Fn fn, int start, int end, long hash, int body, int inputs, @Nullable ValType result);

	}

	/**
	 * The locals a window names, as the function made of it has them: the ones whose
	 * value it takes, each a parameter behind the stack's, and the ones it writes first,
	 * each a local the function has to itself.
	 */
	private static final class Names {

		/** The window writes no local that is read behind it. */
		static final int NONE = -1;

		/** It writes more than one. */
		static final int REFUSED = -2;

		private final int[] taken = new int[MAX_PARAMS];

		private final int[] own = new int[MAX_OWN];

		private final int[] written = new int[MAX_PARAMS + MAX_OWN];

		private int takes;

		private int owns;

		private int writes;

		void clear() {
			this.takes = 0;
			this.owns = 0;
			this.writes = 0;
		}

		int[] taken() {
			return Arrays.copyOf(this.taken, this.takes);
		}

		int[] own() {
			return Arrays.copyOf(this.own, this.owns);
		}

		/**
		 * Meets the window's next access of a local.
		 * @param always whether the window comes by it whichever way it goes
		 * @return the local's slot, or -1 where there is no room for one more
		 */
		int meet(Instr in, boolean always) {
			int x = (int) in.a;
			boolean writing = in.op != Instruction.GET_LOCAL;
			int slot = slot(x);
			if (slot < 0) {
				if (writing && always ? this.owns == MAX_OWN : this.takes == MAX_PARAMS) {
					return -1;
				}
				if (writing && always) {
					this.own[this.owns++] = x;
				}
				else {
					this.taken[this.takes++] = x;
				}
				slot = slot(x);
			}
			if (writing && indexOf(this.written, this.writes, x) < 0) {
				this.written[this.writes++] = x;
			}
			return slot;
		}

		/**
		 * A local's place among the ones taken, or behind {@link #MAX_PARAMS} among the
		 * function's own; -1 for one the window has not named.
		 */
		int slot(int x) {
			int at = indexOf(this.taken, this.takes, x);
			if (at >= 0) {
				return at;
			}
			at = indexOf(this.own, this.owns, x);
			return at < 0 ? -1 : MAX_PARAMS + at;
		}

		/**
		 * The local the window writes and hands back: the one read behind it, which ends
		 * in front of an instruction.
		 */
		int left(Fn fn, int behind) {
			int left = NONE;
			if (fn.tailCall(behind - 1)) {
				return left;
			}
			for (int w = 0; w < this.writes; w++) {
				int x = this.written[w];
				if (Objects.requireNonNull(fn.live).read()[behind].get(x)) {
					if (left != NONE) {
						return REFUSED;
					}
					left = x;
				}
			}
			return left;
		}

		private static int indexOf(int[] values, int count, int x) {
			for (int k = 0; k < count; k++) {
				if (values[k] == x) {
					return k;
				}
			}
			return -1;
		}

	}

	/**
	 * A window as the function made of it has it.
	 *
	 * @param inputs the values it takes off the stack
	 * @param names the locals it names
	 * @param left the local it hands back, or {@link Names#NONE}
	 * @param returns what the function returns
	 * @param ends whether the function leaves by the window's last call
	 * @param leaves whether the window's place does, by its call of the function
	 */
	private record Window(int inputs, Names names, int left, List<ValType> returns, boolean ends, boolean leaves) {

		static Window of(Fn fn, int start, int end) {
			Names names = new Names();
			int low = fn.height[start];
			boolean out = false;
			int depth = 0;
			for (int j = start; j <= end; j++) {
				Instr in = fn.code.get(j);
				if (in.op == Instruction.END) {
					depth--;
					continue;
				}
				if (depth == 0) {
					low = Math.min(low, fn.low[j]);
				}
				if (WasmLocalFlow.isLocalOp(in.op)) {
					names.meet(in, depth == 0);
				}
				out |= leavesFrom(in, depth);
				if (in.isOpener()) {
					depth++;
				}
			}
			int results = fn.results(end, low);
			int left = names.left(fn, end + 1);
			List<ValType> returns = left != Names.NONE ? List.of(fn.locals[left])
					: results == 0 ? List.of() : List.of(fn.result(end, out));
			return new Window(fn.height[start] - low, names, left, returns, fn.endsInCall(end, left, results),
					fn.leaves(start, end, left, results));
		}

		/** Whether a window leaves its function by an instruction inside its blocks. */
		static boolean leavesFrom(Instr in, int depth) {
			return switch (in.op) {
				case Instruction.RETURN, Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF,
						Instruction.RETURN_CALL_INDIRECT ->
					depth > 0;
				default -> in.isBranch() && in.a >= depth;
			};
		}

	}

	/**
	 * Every window of one function a made function could hold and that may stand twice in
	 * the module.
	 * @param self the function's index
	 * @param component each function's component of the module's calls
	 * @param until by instruction, the one no such window from there reaches
	 */
	private static void windows(Fn fn, int self, int[] component, int[] until, Visitor visitor) {
		List<Instr> code = fn.code;
		int n = code.size();
		Names names = new Names();
		for (int i = 0; i < n - 1; i++) {
			if (fn.dead[i] || !fn.taken.get(i)) {
				continue;
			}
			int depth = 0;
			int minLow = fn.height[i];
			names.clear();
			boolean cold = true;
			boolean recurses = false;
			boolean guarded = fn.guarded.get(i);
			boolean out = false;
			long hash = 0x9E3779B97F4A7C15L;
			int body = 0;
			int last = Math.min(Math.min(n - 1, until[i]), i + MAX_WINDOW);
			scan: for (int j = i; j < last; j++) {
				Instr in = code.get(j);
				int op = in.op;
				cold &= fn.cold.get(j);
				if (!cold && recurses && guarded || !fn.taken.get(j) || depth == 0 && j > i && fn.tailCall(j - 1)) {
					break;
				}
				boolean recursed = recurses;
				long front = hash;
				long ih = fn.hash[j];
				if (Window.leavesFrom(in, depth)) {
					if (guarded || in.isBranch() && !fn.leaving.get(j)) {
						break;
					}
					out = true;
					if (in.isBranch()) {
						ih = leavingHash(in);
					}
				}
				int size = in.end - in.start;
				if (in.isOpener()) {
					if (op == Instruction.TRY_TABLE && !landsInside(in, depth)) {
						break;
					}
					if (depth == 0) {
						minLow = Math.min(minLow, fn.low[j]);
					}
					depth++;
				}
				else if (op == Instruction.END) {
					if (depth == 0) {
						break;
					}
					depth--;
				}
				else if (op == Instruction.ELSE) {
					if (depth == 0) {
						break;
					}
				}
				else {
					switch (op) {
						case Instruction.RETURN_CALL -> {
							if (guarded) {
								break scan;
							}
						}
						case Instruction.UNREACHABLE, Instruction.THROW, Instruction.THROW_REF, Instruction.BR,
								Instruction.RETURN, Instruction.RETURN_CALL_REF, Instruction.RETURN_CALL_INDIRECT -> {
							if (depth == 0) {
								break scan;
							}
						}
						case Instruction.CALL -> recurses |= component[(int) in.a] == component[self];
						case Instruction.BR_TABLE -> {
							for (int label : Objects.requireNonNull(in.labels)) {
								if (label >= depth) {
									break scan;
								}
							}
						}
						case Instruction.GET_LOCAL, Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> {
							int x = (int) in.a;
							if (op != Instruction.GET_LOCAL && !maySet(fn, i, x)) {
								break scan;
							}
							int takes = names.takes;
							int slot = names.meet(in, depth == 0);
							if (slot < 0) {
								break scan;
							}
							// The read that hands a local over stays where the window
							// stood.
							size = names.takes > takes ? 0 : 2;
							ih = ((long) op << 32 | slot) * 0x100000001b3L + typeHash(fn.locals[x]);
						}
						default -> {
						}
					}
					if (depth == 0) {
						minLow = Math.min(minLow, fn.low[j]);
					}
				}
				hash = mixed(hash, ih);
				body += size;
				if (depth != 0 || j == i) {
					continue;
				}
				int inputs = fn.height[i] - minLow;
				if (inputs + names.takes > MAX_PARAMS) {
					break;
				}
				int results = fn.results(j, minLow);
				if (results > 1 || body < (cold ? MIN_BODY : fn.least) || j == i + 1 && isBox(code.get(i), in)) {
					continue;
				}
				int left = names.left(fn, j + 1);
				if (left == Names.REFUSED || left != Names.NONE && results > 0) {
					continue;
				}
				// A call that comes back finds the made function's frame there where it
				// is
				// not the last thing in it and the place is none itself.
				boolean ends = fn.endsInCall(j, left, results);
				if (!fn.leaves(i, j, left, results) && (out || !cold && (ends ? recursed : recurses))) {
					continue;
				}
				visitor.window(fn, i, j,
						ends ? mixed(front, TAIL_CALL + in.a)
								: left == Names.NONE ? hash : mixed(hash, names.slot(left)),
						body, inputs, results == 0 ? null : fn.result(j, out));
			}
		}
	}

	/**
	 * How far a window from an instruction may stand twice in the module: not over
	 * instructions that stand there once. Two windows are one run where they hold the
	 * same instructions, but for the locals and the labels out of the window, so whatever
	 * stretch of them is in the one is in the other: the stretches of a few lengths are
	 * counted, up to two, in the bits their hashes name.
	 */
	private static final class Stretches {

		/** The longest stretch counted; the others are its half, and so on to two. */
		private static final int LONGEST = 8;

		private final long[] once;

		private final long[] twice;

		Stretches(@Nullable Fn[] fns) {
			long instructions = Arrays.stream(fns).mapToLong(fn -> fn == null ? 0 : fn.taken.cardinality()).sum();
			this.once = new long[1 << Math.min(22, 64 - Long.numberOfLeadingZeros(instructions))];
			this.twice = new long[this.once.length];
			for (Fn fn : fns) {
				if (fn != null) {
					each(fn, (at, length, hash) -> {
						this.twice[word(hash)] |= this.once[word(hash)] & 1L << hash;
						this.once[word(hash)] |= 1L << hash;
					});
				}
			}
		}

		private int word(long hash) {
			return (int) (hash >>> 6) & this.once.length - 1;
		}

		/** By instruction, the one no window from there reaches that stands twice. */
		int[] ends(Fn fn) {
			int[] ends = new int[fn.code.size()];
			Arrays.fill(ends, ends.length);
			each(fn, (at, length, hash) -> {
				if ((this.twice[word(hash)] & 1L << hash) == 0) {
					ends[at] = Math.min(ends[at], at + length - 1);
				}
			});
			for (int i = ends.length - 2; i >= 0; i--) {
				ends[i] = Math.min(ends[i], ends[i + 1]);
			}
			return ends;
		}

		private interface Stretch {

			void meet(int at, int length, long hash);

		}

		private static void each(Fn fn, Stretch stretch) {
			long[] hash = new long[fn.code.size()];
			for (int from = fn.taken.nextSetBit(0); from >= 0;) {
				int to = fn.taken.nextClearBit(from);
				for (int i = from; i < to; i++) {
					hash[i] = alike(fn, i);
				}
				for (int length = 2; length <= Math.min(LONGEST, to - from); length *= 2) {
					for (int i = from; i <= to - length; i++) {
						hash[i] = mixed(hash[i], hash[i + length / 2]);
						stretch.meet(i, length, hash[i]);
					}
				}
				from = fn.taken.nextSetBit(to);
			}
		}

		// What an instruction has in common with one that stands for it in a run.
		private static long alike(Fn fn, int at) {
			Instr in = fn.code.get(at);
			return switch (in.op) {
				case Instruction.GET_LOCAL, Instruction.SET_LOCAL, Instruction.TEE_LOCAL ->
					mixed(in.op, typeHash(fn.locals[(int) in.a]));
				case Instruction.CALL, Instruction.RETURN_CALL -> TAIL_CALL + in.a;
				default -> in.isBranch() ? leavingHash(in) : fn.hash[at];
			};
		}

	}

	// Whether what a try_table catches lands in the window it stands in.
	private static boolean landsInside(Instr in, int depth) {
		for (WasmCodeModel.Catch c : Objects.requireNonNull(in.catches)) {
			if (c.label() >= depth) {
				return false;
			}
		}
		return true;
	}

	// Whether a window that begins at an instruction may write a local: no catch around
	// it reads what the local held, and it has a value from the start, which a function
	// made of the window would have to be given otherwise.
	private static boolean maySet(Fn fn, int at, int x) {
		if (fn.live == null || fn.locals[x].isRef() && !fn.locals[x].nullable()) {
			return false;
		}
		BitSet caught = fn.live.caught()[at];
		return caught == null || !caught.get(x);
	}

	private static long mixed(long hash, long value) {
		long mixed = (hash ^ value) * 0xff51afd7ed558ccdL;
		return mixed ^ mixed >>> 32;
	}

	// A branch but for its label: out of a window it leaves the function made of it,
	// whatever the label is where the window stands.
	private static long leavingHash(Instr branch) {
		long hash = mixed(branch.op, branch.sub);
		WasmCodeModel.CastBranch cast = branch.cast;
		return cast == null ? hash : mixed(mixed(hash, 2L * cast.from() + (cast.fromNullable() ? 1 : 0)),
				2L * cast.to() + (cast.toNullable() ? 1 : 0));
	}

	private static long typeHash(ValType t) {
		return (t.code() * 31L + t.heap()) * 0x9E3779B97F4A7C15L + (t.nullable() ? 1 : 0);
	}

	// The window's hash with the types it takes and leaves, or 0 when one is unknown.
	private static long signed(Fn fn, int start, long hash, int inputs, @Nullable ValType result) {
		long h = hash;
		Node node = fn.before[start];
		for (int k = 0; k < inputs; k++) {
			if (node == null || node.type() == UNKNOWN) {
				return 0;
			}
			h = (h ^ typeHash(node.type())) * 0xc4ceb9fe1a85ec53L;
			node = node.below();
		}
		h = (h ^ (inputs * 31L + (result == null ? 0 : 1))) * 0xc4ceb9fe1a85ec53L;
		if (result == UNKNOWN) {
			return 0;
		}
		if (result != null) {
			h = (h ^ typeHash(result)) * 0xc4ceb9fe1a85ec53L;
		}
		h ^= h >>> 29;
		return h == 0 ? 1 : h;
	}

	// --- A round ---

	/** A window's place, packed: the function, its first instruction, its length. */
	private static long place(int f, int start, int end) {
		return (long) f << 32 | (long) start << 8 | (end - start);
	}

	private static int placeFunction(long place) {
		return (int) (place >>> 32);
	}

	private static int placeStart(long place) {
		return (int) (place >>> 8) & 0xFFFFFF;
	}

	private static int placeEnd(long place) {
		return placeStart(place) + (int) (place & 0xFF);
	}

	/** A run that may pay: its windows' places, and what it saved when last counted. */
	private static final class Candidate {

		long[] places;

		/** The bytes a call saves at a place, that of a function of up to 128 locals. */
		final int body;

		/** The bytes of the function it becomes, and that one's type. */
		final int made;

		final FuncType type;

		int saving;

		Candidate(long[] places, int body, int made, FuncType type) {
			this.places = places;
			this.body = body;
			this.made = made;
			this.type = type;
		}

	}

	/** A run taken: the places that call it, the function it becomes, what it saves. */
	private record Made(List<Long> places, byte[] body, FuncType type, int saving) {
	}

	/** A module as a round reads it. */
	private static final class Reading {

		final List<Section> sections;

		final TypeSection types;

		/** The type index of each defined function. */
		final int[] defTypes;

		final List<byte[]> entries;

		/** The functions in front of the defined ones. */
		final int imported;

		/** The bodies runs are taken of. */
		final @Nullable Fn[] fns;

		/** The calls there are of each function: they say which index it has. */
		final long[] uses;

		/** Each function's component of the module's calls. */
		final int[] component;

		private Reading(List<Section> sections, TypeSection types, int[] defTypes, List<byte[]> entries, int imported,
				@Nullable Fn[] fns, long[] uses, int[] component) {
			this.sections = sections;
			this.types = types;
			this.defTypes = defTypes;
			this.entries = entries;
			this.imported = imported;
			this.fns = fns;
			this.uses = uses;
			this.component = component;
		}

		/**
		 * The function types the module has, by what they are, for the made functions.
		 */
		Map<FuncType, Integer> typeIndex() {
			Map<FuncType, Integer> index = new HashMap<>();
			for (int t = this.types.count() - 1; t >= 0; t--) {
				if (this.types.types().get(t) instanceof FuncType f
						&& this.types.groupSize()[this.types.groupOf()[t]] == 1) {
					index.put(f, t);
				}
			}
			return index;
		}

		static @Nullable Reading of(byte[] module, Scope scope, int threads) {
			List<Section> sections = WasmSections.parseSections(module);
			@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
			@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
			@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
			if (typeSec == null || functionSec == null || codeSec == null) {
				return null;
			}
			TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
			int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
			List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
			if (entries.size() != defTypes.length) {
				return null;
			}
			List<FuncType> funcTypes = new ArrayList<>();
			List<ValType> globalTypes = new ArrayList<>();
			@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
			if (importSec != null) {
				for (ImportEntry e : WasmSections.parseImports(importSec.payload())) {
					int[] p = { 0 };
					WasmSections.skipName(e.raw(), p);
					WasmSections.skipName(e.raw(), p);
					p[0]++;
					if (e.kind() == WasmSections.KIND_FUNC) {
						funcTypes.add(types.func(WasmSections.readU(e.raw(), p)));
					}
					else if (e.kind() == WasmSections.KIND_GLOBAL) {
						globalTypes.add(WasmCodeModel.readValType(e.raw(), p));
					}
				}
			}
			int imported = funcTypes.size();
			for (int t : defTypes) {
				funcTypes.add(types.func(t));
			}
			int total = funcTypes.size();
			long[] uses = new long[total];
			@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
			if (globalSec != null) {
				byte[] payload = globalSec.payload();
				for (WasmSections.GlobalEntry e : WasmSections.scanGlobalEntries(payload)) {
					globalTypes.add(WasmCodeModel.readValType(payload, new int[] { e.start() }));
					count(e.refs(), uses);
				}
			}
			Context cx = new Context(types, funcTypes.toArray(new FuncType[0]), imported,
					globalTypes.toArray(new ValType[0]));

			// The bodies runs are taken of, and what every body calls outside its cold
			// code: a function's callees say which component it is in. Every body is
			// scanned and walked on its own; each writes the slot of its own ordinal.
			int bodies = entries.size();
			boolean[] all = new boolean[bodies];
			Arrays.fill(all, true);
			WasmColdCode cold = WasmColdCode.of(sections, entries, all, scope.single()::get, threads);
			@Nullable Fn[] fns = new Fn[bodies];
			Object[] scanned = new Object[bodies];
			WasmParallel.forEach(bodies, threads, d -> {
				byte[] entry = entries.get(d);
				scanned[d] = WasmSections.scanFinishedBody(entry);
				Windows windows = scope.windows(imported + d);
				BitSet once = Objects.requireNonNullElseGet(cold.of(d), BitSet::new);
				BitSet misses = Objects.requireNonNullElseGet(cold.misses(d), BitSet::new);
				boolean any = switch (windows) {
					case ALL -> true;
					case ASIDE -> !(once.isEmpty() && misses.isEmpty());
					case COLD -> !once.isEmpty();
					case NONE -> false;
				};
				if (any) {
					@Nullable Fn fn = WasmBodyRefusal.attempt(null,
							() -> analyze(entry, cx.funcTypes()[imported + d], cx, windows, once, misses));
					fns[d] = fn;
				}
			});
			int[][] callees = new int[total][];
			Arrays.fill(callees, new int[0]);
			for (int d = 0; d < bodies; d++) {
				List<Ref> refs = refsOf(scanned[d]);
				count(refs, uses);
				@Nullable BitSet once = cold.of(d);
				// A reference is its operand's place, one byte behind its instruction's.
				callees[imported + d] = refs.stream()
					.filter(r -> r.kind() == RefKind.FUNC && (once == null || !once.get(r.start() - 1)))
					.mapToInt(Ref::index)
					.toArray();
			}
			return new Reading(sections, types, defTypes, entries, imported, fns, uses, components(callees));
		}

	}

	/** The runs of a module that pay for a function, in the order they are taken. */
	private static List<Made> chosen(Reading reading, int threads) {
		@Nullable Fn[] fns = reading.fns;
		int bodies = fns.length;
		// The windows by what they are, collected per range and merged in ordinal order,
		// so that a run's places are in the module's order whatever the ranges were.
		Stretches stretches = new Stretches(fns);
		Found[] ranges = new Found[WasmParallel.rangeCount(bodies, threads)];
		WasmParallel.forRanges(bodies, threads, (slot, from, to) -> {
			Found own = new Found();
			for (int d = from; d < to; d++) {
				Fn fn = fns[d];
				if (fn != null) {
					int f = d;
					windows(fn, reading.imported + d, reading.component, stretches.ends(fn),
							(g, start, end, hash, body, inputs, result) -> {
								long key = signed(g, start, hash, inputs, result);
								if (key != 0) {
									own.of(key, body, inputs).add(place(f, start, end));
								}
							});
				}
			}
			ranges[slot] = own;
		});
		Found found = ranges[0];
		for (int r = 1; r < ranges.length; r++) {
			found.addAll(ranges[r]);
		}
		Selection selection = new Selection(fns, reading.typeIndex(), new Indices(reading.imported, reading.uses));
		PriorityQueue<Candidate> queue = new PriorityQueue<>((a, b) -> a.saving != b.saving
				? Integer.compare(b.saving, a.saving) : Long.compare(a.places[0], b.places[0]));
		List<Places> paying = new ArrayList<>();
		for (Places places : found.places) {
			// A call's index is a byte at the least: what a place saves at the most.
			if (places != null && places.size > 1 && (long) places.size * (places.body - 2)
					- (places.body + 2 * places.inputs + 4) >= MIN_RUN_SAVING) {
				paying.add(places);
			}
		}
		Candidate[] candidates = new Candidate[paying.size()];
		WasmParallel.forEach(candidates.length, threads, k -> {
			candidates[k] = selection.candidate(paying.get(k));
			candidates[k].saving = selection.saving(candidates[k], new ArrayList<>());
		});
		Arrays.stream(candidates).filter(c -> c.saving >= MIN_RUN_SAVING).forEach(queue::add);
		List<Made> made = new ArrayList<>();
		while (!queue.isEmpty()) {
			Candidate c = queue.poll();
			List<Long> places = new ArrayList<>();
			int saving = selection.saving(c, places);
			if (saving < MIN_RUN_SAVING) {
				continue;
			}
			Candidate next = queue.peek();
			if (next != null && saving < next.saving) {
				// Other runs took places of this one since it was counted: its turn is
				// later.
				c.saving = saving;
				queue.add(c);
				continue;
			}
			long[] same = selection.same(places);
			if (same.length < places.size()) {
				// A hash alone said the others were this run.
				c.places = same;
				queue.add(c);
				continue;
			}
			made.add(selection.take(places, saving));
		}
		return made;
	}

	private static byte[] round(byte[] module, Scope scope, int threads) {
		@Nullable Reading reading = Reading.of(module, scope, threads);
		if (reading == null) {
			return module;
		}
		List<Made> made = chosen(reading, threads);
		if (made.isEmpty()) {
			return module;
		}
		List<Section> sections = reading.sections;
		TypeSection types = reading.types;
		int[] defTypes = reading.defTypes;
		List<byte[]> entries = reading.entries;
		@Nullable Fn[] fns = reading.fns;
		int total = reading.imported + defTypes.length;
		Map<FuncType, Integer> typeIndex = reading.typeIndex();

		// The made functions' types: one the module has, else one appended.
		List<byte[]> appendedTypes = new ArrayList<>();
		int[] madeType = new int[made.size()];
		for (int m = 0; m < made.size(); m++) {
			FuncType wanted = made.get(m).type();
			Integer known = typeIndex.get(wanted);
			if (known == null) {
				known = types.count() + appendedTypes.size();
				typeIndex.put(wanted, known);
				appendedTypes.add(WasmCodeModel.encodeFuncType(wanted));
			}
			madeType[m] = known;
		}

		// Each function's places, in order, calling what they were.
		List<List<long[]>> calls = new ArrayList<>();
		for (int d = 0; d < entries.size(); d++) {
			calls.add(new ArrayList<>());
		}
		for (int m = 0; m < made.size(); m++) {
			for (long place : made.get(m).places()) {
				calls.get(placeFunction(place)).add(new long[] { place, total + m });
			}
		}
		List<byte[]> rewritten = new ArrayList<>(entries);
		for (int d = 0; d < entries.size(); d++) {
			List<long[]> here = calls.get(d);
			if (here.isEmpty()) {
				continue;
			}
			here.sort((a, b) -> Long.compare(a[0], b[0]));
			Fn fn = Objects.requireNonNull(fns[d]);
			byte[] entry = fn.entry;
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int copied = 0;
			for (long[] call : here) {
				int start = placeStart(call[0]);
				int end = placeEnd(call[0]);
				out.write(entry, copied, fn.code.get(start).start - copied);
				Window window = Window.of(fn, start, end);
				for (int x : window.names().taken()) {
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, x);
				}
				out.write(window.leaves() ? Instruction.RETURN_CALL : Instruction.CALL);
				WasmSections.writeU(out, (int) call[1]);
				if (window.left() != Names.NONE) {
					out.write(Instruction.SET_LOCAL);
					WasmSections.writeU(out, window.left());
				}
				// Behind a tail call no path comes to the return or the branch any more.
				int behind = fn.code.get(end + 1).op;
				boolean gone = window.leaves() && (behind == Instruction.RETURN || behind == Instruction.BR);
				copied = fn.code.get(gone ? end + 1 : end).end;
			}
			out.write(entry, copied, entry.length - copied);
			rewritten.set(d, out.toByteArray());
		}

		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + made.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (int t : madeType) {
			WasmSections.writeU(functions, t);
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, rewritten.size() + made.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(codes, entry.length);
			WasmSections.writeRaw(codes, entry);
		}
		for (Made m : made) {
			WasmSections.writeU(codes, m.body().length);
			WasmSections.writeRaw(codes, m.body());
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE ->
					rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), appendedTypes)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	@SuppressWarnings("unchecked")
	private static List<Ref> refsOf(Object scanned) {
		return (List<Ref>) scanned;
	}

	private static void count(List<Ref> refs, long[] uses) {
		for (Ref r : refs) {
			if (r.kind() == RefKind.FUNC) {
				uses[r.index()]++;
			}
		}
	}

	/**
	 * Each function's strongly connected component of the module's calls: two functions
	 * have one number when each can come to call the other, and a function that calls
	 * itself has its own. Tarjan's algorithm, its recursion kept in arrays.
	 * @param callees the functions each function names
	 */
	static int[] components(int[][] callees) {
		int total = callees.length;
		int[] index = new int[total];
		int[] low = new int[total];
		int[] component = new int[total];
		Arrays.fill(index, -1);
		int[] stack = new int[total];
		int stackSize = 0;
		boolean[] onStack = new boolean[total];
		int[] frames = new int[total];
		int[] edge = new int[total];
		int next = 0;
		int components = 0;
		for (int root = 0; root < total; root++) {
			if (index[root] >= 0) {
				continue;
			}
			int depth = 0;
			frames[0] = root;
			edge[0] = 0;
			index[root] = low[root] = next++;
			stack[stackSize++] = root;
			onStack[root] = true;
			while (depth >= 0) {
				int v = frames[depth];
				if (edge[depth] < callees[v].length) {
					int w = callees[v][edge[depth]++];
					if (index[w] < 0) {
						index[w] = low[w] = next++;
						stack[stackSize++] = w;
						onStack[w] = true;
						depth++;
						frames[depth] = w;
						edge[depth] = 0;
					}
					else if (onStack[w]) {
						low[v] = Math.min(low[v], index[w]);
					}
					continue;
				}
				if (low[v] == index[v]) {
					int w;
					do {
						w = stack[--stackSize];
						onStack[w] = false;
						component[w] = components;
					}
					while (w != v);
					components++;
				}
				depth--;
				if (depth >= 0) {
					low[frames[depth]] = Math.min(low[frames[depth]], low[v]);
				}
			}
		}
		return component;
	}

	/**
	 * What the index order makes of one more function: the bytes its index takes where it
	 * is called, by the calls there are of it, and what the functions it moves to a
	 * longer index then cost. The functions the module has keep the calls the round began
	 * with, which the runs taken only lessen: what this answers is no less than the order
	 * will make it.
	 */
	private static final class Indices {

		private final int imported;

		/** The calls of every defined function, the most first. */
		private long[] uses;

		private int size;

		Indices(int imported, long[] uses) {
			this.imported = imported;
			this.size = uses.length - imported;
			this.uses = new long[this.size + 64];
			long[] sorted = Arrays.copyOfRange(uses, imported, uses.length);
			Arrays.sort(sorted);
			for (int i = 0; i < this.size; i++) {
				this.uses[i] = sorted[this.size - 1 - i];
			}
		}

		// How many functions the order puts in front of one with this many calls: of two
		// with as many, the one the module had first.
		private int rank(int calls) {
			int lo = 0;
			int hi = this.size;
			while (lo < hi) {
				int mid = (lo + hi) >>> 1;
				if (this.uses[mid] >= calls) {
					lo = mid + 1;
				}
				else {
					hi = mid;
				}
			}
			return lo;
		}

		/** The bytes of the index of a function called this many times. */
		int bytes(int calls) {
			return sizeU(this.imported + rank(calls));
		}

		/**
		 * The bytes the functions one more function moves to a longer index then take.
		 */
		long moved(int calls) {
			int rank = rank(calls);
			long cost = 0;
			for (int limit = 1 << 7; limit <= 1 << 21; limit <<= 7) {
				// The last function an index of the shorter length holds.
				int last = limit - 1 - this.imported;
				if (rank <= last && last < this.size) {
					cost += this.uses[last];
				}
			}
			return cost;
		}

		void add(int calls) {
			int rank = rank(calls);
			if (this.size == this.uses.length) {
				this.uses = Arrays.copyOf(this.uses, this.size * 2);
			}
			System.arraycopy(this.uses, rank, this.uses, rank + 1, this.size - rank);
			this.uses[rank] = calls;
			this.size++;
		}

	}

	/** The greedy choice: which instructions are already part of a run taken. */
	private static final class Selection {

		private final @Nullable Fn[] fns;

		private final @Nullable BitSet[] taken;

		private final Map<FuncType, Integer> typeIndex;

		private final Indices indices;

		/** The types the runs taken so far add to the module's. */
		private final Set<FuncType> added = new HashSet<>();

		Selection(@Nullable Fn[] fns, Map<FuncType, Integer> typeIndex, Indices indices) {
			this.fns = fns;
			this.taken = new BitSet[fns.length];
			this.typeIndex = typeIndex;
			this.indices = indices;
		}

		/** The run of the windows found, as its first one has it. */
		Candidate candidate(Places found) {
			long first = found.values[0];
			Shape shape = shape(first);
			Window window = Window.of(Objects.requireNonNull(this.fns[placeFunction(first)]), placeStart(first),
					placeEnd(first));
			return new Candidate(found.toArray(), found.body - (window.left() == Names.NONE ? 0 : 2),
					shape.body().length, shape.type());
		}

		/**
		 * What a run saves over the places still free that do not overlap each other.
		 * @param into where those go
		 */
		int saving(Candidate c, List<Long> into) {
			long bodies = 0;
			int lastFunction = -1;
			int lastEnd = -1;
			for (long place : c.places) {
				int f = placeFunction(place);
				int start = placeStart(place);
				int end = placeEnd(place);
				if (f == lastFunction && start <= lastEnd) {
					continue;
				}
				BitSet t = this.taken[f];
				if (t != null) {
					int set = t.nextSetBit(start);
					if (set >= 0 && set <= end) {
						continue;
					}
				}
				Fn fn = Objects.requireNonNull(this.fns[f]);
				bodies += fn.locals.length <= 128 ? c.body : body(fn, start, end);
				lastFunction = f;
				lastEnd = end;
				into.add(place);
			}
			int count = into.size();
			if (count < 2) {
				return 0;
			}
			long cost = c.made + sizeU(c.made) + this.indices.moved(count);
			Integer known = this.typeIndex.get(c.type);
			if (known == null) {
				// The function section's entry names a type past the ones there are.
				cost += this.added.contains(c.type) ? 2 : 2 + WasmCodeModel.encodeFuncType(c.type).length;
			}
			else {
				cost += sizeU(known);
			}
			long saving = bodies - (long) count * (1 + this.indices.bytes(count)) - cost;
			return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, saving));
		}

		// The bytes of a window beside the reads and the store its place has.
		private static int body(Fn fn, int start, int end) {
			int body = fn.code.get(end).end - fn.code.get(start).start;
			Window window = Window.of(fn, start, end);
			for (int x : window.names().taken()) {
				body -= 1 + sizeU(x);
			}
			return window.left() == Names.NONE ? body : body - 1 - sizeU(window.left());
		}

		Made take(List<Long> places, int saving) {
			for (long place : places) {
				int f = placeFunction(place);
				BitSet t = this.taken[f];
				if (t == null) {
					t = new BitSet();
					this.taken[f] = t;
				}
				t.set(placeStart(place), placeEnd(place) + 1);
			}
			Shape shape = shape(places.get(0));
			if (!this.typeIndex.containsKey(shape.type())) {
				this.added.add(shape.type());
			}
			this.indices.add(places.size());
			return new Made(places, shape.body(), shape.type(), saving);
		}

		private record Shape(byte[] body, FuncType type) {
		}

		// The function a window becomes: its stack values read first, then its
		// instructions over the parameters and the locals it has to itself, then the one
		// it hands back.
		private Shape shape(long place) {
			Fn fn = Objects.requireNonNull(this.fns[placeFunction(place)]);
			int start = placeStart(place);
			int end = placeEnd(place);
			Window window = Window.of(fn, start, end);
			int inputs = window.inputs();
			Names names = window.names();
			List<ValType> params = new ArrayList<>();
			Node node = fn.before[start];
			for (int k = 0; k < inputs; k++) {
				Node n = Objects.requireNonNull(node);
				params.add(0, n.type());
				node = n.below();
			}
			for (int x : names.taken()) {
				params.add(fn.locals[x]);
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int own = params.size();
			WasmCodeModel.writeLocals(out, Arrays.stream(names.own()).mapToObj(x -> fn.locals[x]).toList());
			for (int k = 0; k < inputs; k++) {
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, k);
			}
			int depth = 0;
			for (int j = start; j <= end; j++) {
				Instr in = fn.code.get(j);
				if (WasmLocalFlow.isLocalOp(in.op)) {
					out.write(in.op);
					WasmSections.writeU(out, index(names.slot((int) in.a), inputs, own));
				}
				else if (j == end && window.ends()) {
					out.write(Instruction.RETURN_CALL);
					WasmSections.writeU(out, (int) in.a);
				}
				else if (in.isBranch() && in.a >= depth) {
					WasmCodeModel.writeBranch(out, fn.entry, in, depth);
				}
				else {
					out.write(fn.entry, in.start, in.end - in.start);
				}
				if (in.isOpener()) {
					depth++;
				}
				else if (in.op == Instruction.END) {
					depth--;
				}
			}
			if (window.left() != Names.NONE) {
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, index(names.slot(window.left()), inputs, own));
			}
			out.write(Instruction.END);
			return new Shape(out.toByteArray(), new FuncType(List.copyOf(params), window.returns()));
		}

		// The index of a slot's local in the function: the ones taken stand behind the
		// stack's values, its own behind its parameters.
		private static int index(int slot, int inputs, int own) {
			return slot < MAX_PARAMS ? inputs + slot : own + slot - MAX_PARAMS;
		}

		// The places that are one run with the first of them: the functions they would
		// become are the same.
		long[] same(List<Long> places) {
			Shape first = shape(places.get(0));
			return places.stream().filter(place -> {
				Shape shape = shape(place);
				return Arrays.equals(first.body(), shape.body()) && first.type().equals(shape.type());
			}).mapToLong(Long::longValue).toArray();
		}

	}

	// --- Small containers ---

	/** The windows met, by what they are: open addressing over two arrays. */
	private static final class Found {

		private long[] keys = new long[1 << 10];

		private @Nullable Places[] places = new Places[1 << 10];

		private int size;

		Places of(long key, int body, int inputs) {
			if (this.size * 2 >= this.keys.length) {
				grow();
			}
			int slot = slot(key);
			Places known = this.places[slot];
			if (known == null) {
				known = new Places(body, inputs);
				this.keys[slot] = key;
				this.places[slot] = known;
				this.size++;
			}
			return known;
		}

		void addAll(Found others) {
			for (int i = 0; i < others.keys.length; i++) {
				Places more = others.places[i];
				if (more != null) {
					of(others.keys[i], more.body, more.inputs).addAll(more);
				}
			}
		}

		private int slot(long key) {
			int mask = this.keys.length - 1;
			int slot = (int) (key ^ key >>> 32) & mask;
			while (this.places[slot] != null && this.keys[slot] != key) {
				slot = (slot + 1) & mask;
			}
			return slot;
		}

		private void grow() {
			long[] oldKeys = this.keys;
			@Nullable Places[] oldPlaces = this.places;
			this.keys = new long[oldKeys.length * 2];
			this.places = new Places[oldKeys.length * 2];
			for (int i = 0; i < oldKeys.length; i++) {
				if (oldPlaces[i] != null) {
					int slot = slot(oldKeys[i]);
					this.keys[slot] = oldKeys[i];
					this.places[slot] = oldPlaces[i];
				}
			}
		}

	}

	/** The places of one run's windows, in the order they were met. */
	private static final class Places {

		/** The bytes a window holds beyond the reads of the locals it takes. */
		final int body;

		/** The values it takes off the stack. */
		final int inputs;

		private long[] values = new long[2];

		private int size;

		Places(int body, int inputs) {
			this.body = body;
			this.inputs = inputs;
		}

		void add(long value) {
			if (this.size == this.values.length) {
				this.values = Arrays.copyOf(this.values, this.size * 2);
			}
			this.values[this.size++] = value;
		}

		long[] toArray() {
			return Arrays.copyOf(this.values, this.size);
		}

		void addAll(Places other) {
			for (int i = 0; i < other.size; i++) {
				add(other.values[i]);
			}
		}

	}

	// --- Encoding ---

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

}
