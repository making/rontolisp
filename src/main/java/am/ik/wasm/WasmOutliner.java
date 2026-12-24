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
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.FieldType;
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
 * open and close inside it, no branch leaves it, it returns nowhere, catches nothing and
 * writes no local. What it takes off the operand stack below it are the function's first
 * parameters, the locals it reads the following ones, in the order it first reads them;
 * what it leaves, at most one value, is the result. Two windows are one run when their
 * instructions are the same bytes but for the locals they read, which correspond one to
 * one with equal types, and they take and leave values of the same types. A place calls
 * the function with the locals it reads pushed behind what is already on the stack; a
 * local is its frame's own and the window writes none, so reading it in front of the
 * window's first instruction reads the value the window read.
 * <p>
 * The types are the validator's: a walk over each function gives the operand stack in
 * front of every instruction as the types a validator derives (a call's results, a
 * local's declared type, a cast's target, the type a label gives what a conditional
 * branch to it leaves), so a function made of a window validates as the window did, and
 * what follows the call sees the type it saw. A window that takes or leaves a value the
 * walk does not type, or that stands where no path reaches, is left alone, and so is a
 * function holding an instruction the walk does not know.
 * <p>
 * A window calls no function that can come to call the one it stands in: the frame a made
 * function adds is then on no path a recursion repeats, and a program recurses as deep as
 * it did. Every call of a module the pass reads names its callee -- a table makes the
 * pass leave the module alone, and a call through a reference is no instruction the
 * module's readers know -- so the calls are all there is to follow inside the module; a
 * host function that calls back into the module is not followed. A function the caller
 * names keeps its body: the ones every path of a program runs through, where a frame more
 * is paid the most times.
 * <p>
 * The runs are taken greedily, the one saving the most bytes first, each place once; the
 * pass repeats over its own output while it finds more, so a run of calls of made
 * functions is a run too. The bytes are the finished module's: the pass reads a module
 * whose indices {@link WasmIndexOrder} has ordered and counts a made function's index as
 * the length that order will give it, by the calls there are of it. It appends functions
 * and types and renumbers nothing. A frame more wherever a run stood, so a pass for the
 * levels that prefer size.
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

	/** The times the pass runs over its own output. */
	private static final int MAX_ROUNDS = 4;

	/**
	 * The bytes a window must hold beyond the reads of its locals, which stay where it
	 * stood: twice a call, so that a frame is not paid for a byte or two.
	 */
	private static final int MIN_BODY = 6;

	/** The bytes a run must save, over what its function costs, to be made. */
	private static final int MIN_RUN_SAVING = 4;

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
	 */
	public record Outlined(byte[] module, int @Nullable [] funcRemap) {
	}

	/**
	 * Makes a function of every run that pays for one.
	 * @param module a core WASM module (the 8-byte header followed by sections), its
	 * indices ordered by use
	 * @param whole whether a function, by its index, keeps its body as it is
	 * @return the module with the runs' places calling the functions it made, ordered by
	 * use again; the input itself when no run pays, or the module holds a table or an
	 * element section, which the order does not read
	 */
	public static Outlined outline(byte[] module, IntPredicate whole) {
		return outline(module, whole, WasmParallel.threads());
	}

	/**
	 * Outlines as {@link #outline(byte[], IntPredicate)} does, spreading the per-function
	 * analysis and scans over {@code threads} threads: the answer is the same whatever
	 * the count.
	 * @param module the module
	 * @param whole the functions kept whole
	 * @param threads the threads the per-function work may use
	 * @return the outlined module
	 */
	static Outlined outline(byte[] module, IntPredicate whole, int threads) {
		for (Section s : WasmSections.parseSections(module)) {
			if (s.id() == SEC_TABLE) {
				return new Outlined(module, null);
			}
		}
		int functions = WasmSections.functionCount(module);
		boolean[] kept = new boolean[functions];
		for (int f = 0; f < functions; f++) {
			kept[f] = whole.test(f);
		}
		int @Nullable [] remap = null;
		byte[] current = module;
		for (int round = 0; round < MAX_ROUNDS; round++) {
			boolean[] keptNow = kept;
			byte[] next = round(current, f -> f < keptNow.length && keptNow[f], threads);
			if (next == current) {
				break;
			}
			// The indices by use again: the next round reads the bytes the module will
			// have, and a made function is no function to keep whole.
			WasmIndexOrder.Reordered ordered = WasmIndexOrder.reorder(next);
			int @Nullable [] moved = ordered.funcRemap();
			if (moved != null) {
				boolean[] keptNext = new boolean[moved.length];
				for (int f = 0; f < kept.length; f++) {
					keptNext[moved[f]] = kept[f];
				}
				kept = keptNext;
				int[] composed = new int[functions];
				for (int f = 0; f < functions; f++) {
					composed[f] = moved[remap == null ? f : remap[f]];
				}
				remap = composed;
			}
			current = ordered.module();
		}
		return new Outlined(current, remap);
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
		List<Section> sections = WasmSections.parseSections(module);
		for (Section s : sections) {
			if (s.id() == SEC_TABLE) {
				return new int[WasmSections.functionCount(module)];
			}
		}
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		int total0 = WasmSections.functionCount(module);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return new int[total0];
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypes.length) {
			return new int[total0];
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
		Context cx = new Context(types, funcTypes.toArray(new FuncType[0]), globalTypes.toArray(new ValType[0]));
		int bodies = entries.size();
		@Nullable Fn[] fns = new Fn[bodies];
		Object[] scanned = new Object[bodies];
		boolean[] read = new boolean[bodies];
		for (int d = 0; d < bodies; d++) {
			read[d] = only.test(imported + d);
		}
		WasmParallel.forEach(bodies, threads, d -> {
			byte[] entry = entries.get(d);
			scanned[d] = WasmSections.scanFinishedBody(entry);
			if (read[d]) {
				fns[d] = analyze(entry, cx.funcTypes()[imported + d], cx);
			}
		});
		int[][] callees = new int[total][];
		Arrays.fill(callees, new int[0]);
		for (int d = 0; d < bodies; d++) {
			List<Ref> refs = refsOf(scanned[d]);
			count(refs, uses);
			int n = 0;
			int[] named = new int[refs.size()];
			for (Ref r : refs) {
				if (r.kind() == RefKind.FUNC) {
					named[n++] = r.index();
				}
			}
			callees[imported + d] = Arrays.copyOf(named, n);
		}
		int[] component = components(callees);
		// The counts are one table: a program's windows can be tens of millions of keys,
		// and a table per range would hold them twice at the merge. The places are
		// collected per range and merged in ordinal order, so their order and the map's
		// are the same whatever the ranges were.
		Counts counts = new Counts();
		for (int d = 0; d < bodies; d++) {
			Fn fn = fns[d];
			if (fn != null) {
				windows(fn, imported + d, component, (g, start, end, hash, body, inputs, locals, results) -> {
					long key = signed(g, start, end, hash, inputs, results);
					if (key != 0) {
						counts.add(key);
					}
				});
			}
		}
		int rangeCount = WasmParallel.rangeCount(bodies, threads);
		Object[] rangeFound = new Object[rangeCount];
		WasmParallel.forRanges(bodies, threads, (slot, from, to) -> {
			Map<Long, Places> own = new HashMap<>();
			for (int d = from; d < to; d++) {
				Fn fn = fns[d];
				if (fn != null) {
					int f = d;
					windows(fn, imported + d, component, (g, start, end, hash, body, inputs, locals, results) -> {
						long key = signed(g, start, end, hash, inputs, results);
						if (key != 0 && counts.get(key) >= 2
								&& (long) counts.get(key) * (body - 2) - (body + 2 * inputs + 4) >= MIN_RUN_SAVING) {
							own.computeIfAbsent(key, k -> new Places()).add(place(f, start, end));
						}
					});
				}
			}
			rangeFound[slot] = own;
		});
		// The first range's places take the others in, in range order.
		Map<Long, Places> found = placesOf(rangeFound[0]);
		for (int r = 1; r < rangeCount; r++) {
			for (Map.Entry<Long, Places> e : placesOf(rangeFound[r]).entrySet()) {
				found.computeIfAbsent(e.getKey(), k -> new Places()).addAll(e.getValue());
			}
		}
		int[] share = new int[total];
		if (found.isEmpty()) {
			return share;
		}
		Map<FuncType, Integer> typeIndex = new HashMap<>();
		for (int t = types.count() - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType f && types.groupSize()[types.groupOf()[t]] == 1) {
				typeIndex.put(f, t);
			}
		}
		Selection selection = new Selection(fns, typeIndex, new Indices(imported, uses));
		PriorityQueue<Candidate> queue = new PriorityQueue<>((a, b) -> a.saving != b.saving
				? Integer.compare(b.saving, a.saving) : Long.compare(a.places[0], b.places[0]));
		for (Places places : found.values()) {
			Candidate c = new Candidate(places.toArray());
			c.saving = selection.saving(c, null);
			if (c.saving >= MIN_RUN_SAVING) {
				queue.add(c);
			}
		}
		while (!queue.isEmpty()) {
			Candidate c = queue.poll();
			List<Long> places = new ArrayList<>();
			int saving = selection.saving(c, places);
			if (saving < MIN_RUN_SAVING) {
				continue;
			}
			Candidate next = queue.peek();
			if (next != null && saving < next.saving) {
				c.saving = saving;
				queue.add(c);
				continue;
			}
			selection.take(places);
			if (saving > 0 && !places.isEmpty()) {
				Map<Integer, Integer> perFunction = new HashMap<>();
				for (long place : places) {
					perFunction.merge(placeFunction(place), 1, Integer::sum);
				}
				int each = saving / places.size();
				int rest = saving - each * places.size();
				boolean first = true;
				for (Map.Entry<Integer, Integer> e : perFunction.entrySet()) {
					int value = each * e.getValue() + (first ? rest : 0);
					first = false;
					int f = imported + e.getKey();
					if (f >= 0 && f < share.length) {
						share[f] += value;
					}
				}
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

		Fn(byte[] entry, List<Instr> code, ValType[] locals) {
			this.entry = entry;
			this.code = code;
			this.locals = locals;
			int n = code.size();
			this.before = new Node[n];
			this.height = new int[n];
			this.low = new int[n];
			this.dead = new boolean[n];
			this.hash = new long[n];
		}

	}

	private record Context(TypeSection types, FuncType[] funcTypes, ValType[] globalTypes) {
	}

	/**
	 * One frame of the walk: where its block began, whether a branch to it goes back to
	 * its beginning, and what the code around it was.
	 */
	private record Frame(@Nullable Node base, int height, BlockType type, boolean loop, boolean outerDead) {
	}

	/**
	 * Walks one body as a validator does, recording the operand stack in front of every
	 * instruction.
	 * @return the walked body, or null when it holds something the walk does not know
	 */
	private static @Nullable Fn analyze(byte[] entry, FuncType type, Context cx) {
		try {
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
			Fn fn = new Fn(entry, code, locals);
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
		catch (RuntimeException ex) {
			// An instruction the model does not decode, or a stack the walk lost.
			return null;
		}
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
				push(numericResult(op));
				return true;
			}
			switch (op) {
				case Instruction.UNREACHABLE, Instruction.BR, Instruction.RETURN -> this.dead = true;
				case Instruction.THROW, Instruction.THROW_REF, Instruction.BR_TABLE, Instruction.RETURN_CALL,
						Instruction.RETURN_CALL_REF ->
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
					push(unpacked(st.fields().get((int) in.b)));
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
					push(unpacked(at.elem()));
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

		private static ValType unpacked(FieldType field) {
			int code = field.storage().code();
			return code == 0x77 || code == 0x78 ? ValType.I32 : field.storage();
		}

		private static ValType numericResult(int op) {
			if (op <= 0x78) {
				return ValType.I32; // the tests and comparisons of every type, i32's
									// arithmetic
			}
			if (op <= 0x8A) {
				return ValType.I64;
			}
			if (op <= 0x98) {
				return ValType.F32;
			}
			if (op <= 0xA6) {
				return ValType.F64;
			}
			return switch (op) {
				case 0xA7, 0xA8, 0xA9, 0xAA, 0xAB, 0xBC, 0xC0, 0xC1 -> ValType.I32;
				case 0xAC, 0xAD, 0xAE, 0xAF, 0xB0, 0xB1, 0xBD, 0xC2, 0xC3, 0xC4 -> ValType.I64;
				case 0xB2, 0xB3, 0xB4, 0xB5, 0xB6, 0xBE -> ValType.F32;
				default -> ValType.F64; // 0xB7-0xBB, 0xBF
			};
		}

	}

	// --- The windows ---

	private interface Visitor {

		/**
		 * One window: instructions {@code [start, end]} of a function, taking
		 * {@code inputs} values off the stack, reading {@code locals} locals and leaving
		 * {@code results} values.
		 * @param body the window's bytes beyond the reads of its locals
		 */
		void window(Fn fn, int start, int end, long hash, int body, int inputs, int locals, int results);

	}

	/**
	 * Every window of one function a made function could hold.
	 * @param self the function's index
	 * @param component each function's component of the module's calls
	 */
	private static void windows(Fn fn, int self, int[] component, Visitor visitor) {
		List<Instr> code = fn.code;
		int n = code.size();
		int[] read = new int[MAX_PARAMS];
		for (int i = 0; i < n - 1; i++) {
			if (fn.dead[i]) {
				continue;
			}
			int depth = 0;
			int minLow = fn.height[i];
			int locals = 0;
			long hash = 0x9E3779B97F4A7C15L;
			int body = 0;
			int last = Math.min(n - 1, i + MAX_WINDOW);
			scan: for (int j = i; j < last; j++) {
				Instr in = code.get(j);
				int op = in.op;
				long ih = fn.hash[j];
				int size = in.end - in.start;
				if (in.isOpener()) {
					if (op == Instruction.TRY_TABLE) {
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
						case Instruction.RETURN, Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF,
								Instruction.RETURN_CALL_INDIRECT, Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> {
							break scan;
						}
						case Instruction.UNREACHABLE, Instruction.THROW, Instruction.THROW_REF -> {
							if (depth == 0) {
								break scan;
							}
						}
						case Instruction.CALL -> {
							if (component[(int) in.a] == component[self]) {
								break scan;
							}
						}
						case Instruction.BR, Instruction.BR_IF, Instruction.BR_ON_NULL, Instruction.BR_ON_NON_NULL -> {
							if (in.a >= depth) {
								break scan;
							}
						}
						case Instruction.BR_TABLE -> {
							for (int label : Objects.requireNonNull(in.labels)) {
								if (label >= depth) {
									break scan;
								}
							}
						}
						case Instruction.GC_PREFIX -> {
							if (in.isCastBranch() && in.a >= depth) {
								break scan;
							}
						}
						case Instruction.GET_LOCAL -> {
							int x = (int) in.a;
							int ordinal = 0;
							while (ordinal < locals && read[ordinal] != x) {
								ordinal++;
							}
							if (ordinal == locals) {
								if (locals == MAX_PARAMS) {
									break scan;
								}
								read[locals++] = x;
								size = 0;
							}
							else {
								size = 2;
							}
							ih = (0x20L << 32 | ordinal) * 0x100000001b3L + typeHash(fn.locals[x]);
						}
						default -> {
						}
					}
					if (depth == 0) {
						minLow = Math.min(minLow, fn.low[j]);
					}
				}
				hash = (hash ^ ih) * 0xff51afd7ed558ccdL;
				hash ^= hash >>> 32;
				body += size;
				if (depth != 0 || j == i) {
					continue;
				}
				int inputs = fn.height[i] - minLow;
				if (inputs + locals > MAX_PARAMS) {
					break;
				}
				int results = fn.height[j + 1] - minLow;
				if (results > 1 || body < MIN_BODY) {
					continue;
				}
				visitor.window(fn, i, j, hash, body, inputs, locals, results);
			}
		}
	}

	private static long typeHash(ValType t) {
		return (t.code() * 31L + t.heap()) * 0x9E3779B97F4A7C15L + (t.nullable() ? 1 : 0);
	}

	// The window's hash with the types it takes and leaves, or 0 when one is unknown.
	private static long signed(Fn fn, int start, int end, long hash, int inputs, int results) {
		long h = hash;
		Node node = fn.before[start];
		for (int k = 0; k < inputs; k++) {
			if (node == null || node.type() == UNKNOWN) {
				return 0;
			}
			h = (h ^ typeHash(node.type())) * 0xc4ceb9fe1a85ec53L;
			node = node.below();
		}
		h = (h ^ (inputs * 31L + results)) * 0xc4ceb9fe1a85ec53L;
		if (results == 1) {
			Node result = fn.before[end + 1];
			if (result == null || result.type() == UNKNOWN) {
				return 0;
			}
			h = (h ^ typeHash(result.type())) * 0xc4ceb9fe1a85ec53L;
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

		final long[] places;

		int saving;

		Candidate(long[] places) {
			this.places = places;
		}

	}

	/** A run taken: the places that call it, the function it becomes. */
	private record Made(List<Long> places, byte[] body, FuncType type) {
	}

	private static byte[] round(byte[] module, IntPredicate whole, int threads) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypes.length) {
			return module;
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
		Context cx = new Context(types, funcTypes.toArray(new FuncType[0]), globalTypes.toArray(new ValType[0]));

		// The bodies the pass reads, and what every body calls: the calls there are of a
		// function say which index it has, a function's callees which component it is in.
		// Every body is scanned and walked on its own; each writes the slot of its own
		// ordinal.
		int bodies = entries.size();
		@Nullable Fn[] fns = new Fn[bodies];
		Object[] scanned = new Object[bodies];
		boolean[] keepWhole = new boolean[bodies];
		for (int d = 0; d < bodies; d++) {
			keepWhole[d] = whole.test(imported + d);
		}
		WasmParallel.forEach(bodies, threads, d -> {
			byte[] entry = entries.get(d);
			scanned[d] = WasmSections.scanFinishedBody(entry);
			if (!keepWhole[d]) {
				fns[d] = analyze(entry, cx.funcTypes()[imported + d], cx);
			}
		});
		int[][] callees = new int[total][];
		Arrays.fill(callees, new int[0]);
		for (int d = 0; d < bodies; d++) {
			List<Ref> refs = refsOf(scanned[d]);
			count(refs, uses);
			int n = 0;
			int[] named = new int[refs.size()];
			for (Ref r : refs) {
				if (r.kind() == RefKind.FUNC) {
					named[n++] = r.index();
				}
			}
			callees[imported + d] = Arrays.copyOf(named, n);
		}
		int[] component = components(callees);

		// The windows by what they are: first how many of each, then the places of those
		// there are two of. Each range of bodies counts and collects into its own, merged
		// in ordinal order, so the counts, the places' order and the map's are the same
		// whatever the ranges were.
		// The counts are one table: a program's windows can be tens of millions of keys,
		// and a table per range would hold them twice at the merge. The places are
		// collected per range and merged in ordinal order, so their order and the map's
		// are the same whatever the ranges were.
		Counts counts = new Counts();
		for (int d = 0; d < bodies; d++) {
			Fn fn = fns[d];
			if (fn != null) {
				windows(fn, imported + d, component, (g, start, end, hash, body, inputs, locals, results) -> {
					long key = signed(g, start, end, hash, inputs, results);
					if (key != 0) {
						counts.add(key);
					}
				});
			}
		}
		int rangeCount = WasmParallel.rangeCount(bodies, threads);
		Object[] rangeFound = new Object[rangeCount];
		WasmParallel.forRanges(bodies, threads, (slot, from, to) -> {
			Map<Long, Places> own = new HashMap<>();
			for (int d = from; d < to; d++) {
				Fn fn = fns[d];
				if (fn != null) {
					int f = d;
					windows(fn, imported + d, component, (g, start, end, hash, body, inputs, locals, results) -> {
						long key = signed(g, start, end, hash, inputs, results);
						// A call's index is a byte at the least: what a place saves at
						// the most.
						if (key != 0 && counts.get(key) >= 2
								&& (long) counts.get(key) * (body - 2) - (body + 2 * inputs + 4) >= MIN_RUN_SAVING) {
							own.computeIfAbsent(key, k -> new Places()).add(place(f, start, end));
						}
					});
				}
			}
			rangeFound[slot] = own;
		});
		// The first range's places take the others in, in range order.
		Map<Long, Places> found = placesOf(rangeFound[0]);
		for (int r = 1; r < rangeCount; r++) {
			for (Map.Entry<Long, Places> e : placesOf(rangeFound[r]).entrySet()) {
				found.computeIfAbsent(e.getKey(), k -> new Places()).addAll(e.getValue());
			}
		}
		if (found.isEmpty()) {
			return module;
		}

		// The function types the module has, by what they are, for the made functions.
		Map<FuncType, Integer> typeIndex = new HashMap<>();
		for (int t = types.count() - 1; t >= 0; t--) {
			if (types.types().get(t) instanceof FuncType f && types.groupSize()[types.groupOf()[t]] == 1) {
				typeIndex.put(f, t);
			}
		}

		Selection selection = new Selection(fns, typeIndex, new Indices(imported, uses));
		PriorityQueue<Candidate> queue = new PriorityQueue<>((a, b) -> a.saving != b.saving
				? Integer.compare(b.saving, a.saving) : Long.compare(a.places[0], b.places[0]));
		for (Places places : found.values()) {
			Candidate c = new Candidate(places.toArray());
			c.saving = selection.saving(c, null);
			if (c.saving >= MIN_RUN_SAVING) {
				queue.add(c);
			}
		}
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
			made.add(selection.take(places));
		}
		if (made.isEmpty()) {
			return module;
		}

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
				for (int x : readLocals(fn, start, end)) {
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, x);
				}
				out.write(Instruction.CALL);
				WasmSections.writeU(out, (int) call[1]);
				copied = fn.code.get(end).end;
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

	@SuppressWarnings("unchecked")
	private static Map<Long, Places> placesOf(Object found) {
		return (Map<Long, Places>) found;
	}

	private static void count(List<Ref> refs, long[] uses) {
		for (Ref r : refs) {
			if (r.kind() == RefKind.FUNC) {
				uses[r.index()]++;
			}
		}
	}

	// The locals a window reads, in the order it first reads them.
	private static int[] readLocals(Fn fn, int start, int end) {
		int[] read = new int[MAX_PARAMS];
		int count = 0;
		for (int j = start; j <= end; j++) {
			Instr in = fn.code.get(j);
			if (in.op != Instruction.GET_LOCAL) {
				continue;
			}
			int x = (int) in.a;
			int ordinal = 0;
			while (ordinal < count && read[ordinal] != x) {
				ordinal++;
			}
			if (ordinal == count) {
				read[count++] = x;
			}
		}
		return Arrays.copyOf(read, count);
	}

	/**
	 * Each function's strongly connected component of the module's calls: two functions
	 * have one number when each can come to call the other, and a function that calls
	 * itself has its own. Tarjan's algorithm, its recursion kept in arrays.
	 * @param callees the functions each function names
	 */
	private static int[] components(int[][] callees) {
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

		/**
		 * What a candidate saves over the places still free, the first of them saying
		 * what the run is: the others must be that run, and overlap neither it nor each
		 * other.
		 * @param into where the places counted go, when wanted; the places are then
		 * compared with the first, which a hash alone said they equal
		 */
		int saving(Candidate c, @Nullable List<Long> into) {
			long first = -1;
			long bodies = 0;
			int count = 0;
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
				if (first < 0) {
					first = place;
				}
				else if (into != null && !same(first, place)) {
					continue;
				}
				Fn fn = Objects.requireNonNull(this.fns[f]);
				int body = fn.code.get(end).end - fn.code.get(start).start;
				for (int x : readLocals(fn, start, end)) {
					body -= 1 + sizeU(x);
				}
				bodies += body;
				count++;
				lastFunction = f;
				lastEnd = end;
				if (into != null) {
					into.add(place);
				}
			}
			if (count < 2) {
				return 0;
			}
			Shape shape = shape(first);
			long cost = shape.body().length + sizeU(shape.body().length) + this.indices.moved(count);
			Integer known = this.typeIndex.get(shape.type());
			if (known == null) {
				// The function section's entry names a type past the ones there are.
				cost += this.added.contains(shape.type()) ? 2 : 2 + WasmCodeModel.encodeFuncType(shape.type()).length;
			}
			else {
				cost += sizeU(known);
			}
			long saving = bodies - (long) count * (1 + this.indices.bytes(count)) - cost;
			return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, saving));
		}

		Made take(List<Long> places) {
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
			return new Made(places, shape.body(), shape.type());
		}

		private record Shape(byte[] body, FuncType type) {
		}

		// The function a window becomes: its stack values read first, then its
		// instructions over the parameters.
		private Shape shape(long place) {
			Fn fn = Objects.requireNonNull(this.fns[placeFunction(place)]);
			int start = placeStart(place);
			int end = placeEnd(place);
			int minLow = fn.height[start];
			int depth = 0;
			for (int j = start; j <= end; j++) {
				Instr in = fn.code.get(j);
				if (in.op == Instruction.END) {
					depth--;
					continue;
				}
				if (depth == 0) {
					minLow = Math.min(minLow, fn.low[j]);
				}
				if (in.isOpener()) {
					depth++;
				}
			}
			int inputs = fn.height[start] - minLow;
			int results = fn.height[end + 1] - minLow;
			int[] read = readLocals(fn, start, end);
			List<ValType> params = new ArrayList<>();
			Node node = fn.before[start];
			for (int k = 0; k < inputs; k++) {
				Node n = Objects.requireNonNull(node);
				params.add(0, n.type());
				node = n.below();
			}
			for (int x : read) {
				params.add(fn.locals[x]);
			}
			List<ValType> result = results == 0 ? List.of()
					: List.of(Objects.requireNonNull(fn.before[end + 1]).type());
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			out.write(0);
			for (int k = 0; k < inputs; k++) {
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, k);
			}
			for (int j = start; j <= end; j++) {
				Instr in = fn.code.get(j);
				if (in.op == Instruction.GET_LOCAL) {
					int ordinal = 0;
					while (read[ordinal] != (int) in.a) {
						ordinal++;
					}
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, inputs + ordinal);
				}
				else {
					out.write(fn.entry, in.start, in.end - in.start);
				}
			}
			out.write(Instruction.END);
			return new Shape(out.toByteArray(), new FuncType(List.copyOf(params), result));
		}

		// Whether two windows are one run: the functions they would become are the same.
		private boolean same(long a, long b) {
			if (placeEnd(a) - placeStart(a) != placeEnd(b) - placeStart(b)) {
				return false;
			}
			Shape x = shape(a);
			Shape y = shape(b);
			return Arrays.equals(x.body(), y.body()) && x.type().equals(y.type());
		}

	}

	// --- Small containers ---

	/** How many times each key was added: open addressing over two arrays. */
	private static final class Counts {

		private long[] keys = new long[1 << 16];

		private int[] values = new int[1 << 16];

		private int size;

		void add(long key) {
			if (this.size * 2 >= this.keys.length) {
				grow();
			}
			int slot = slot(this.keys, key);
			if (this.keys[slot] == 0) {
				this.keys[slot] = key;
				this.size++;
			}
			this.values[slot]++;
		}

		int get(long key) {
			return this.values[slot(this.keys, key)];
		}

		private static int slot(long[] keys, long key) {
			int mask = keys.length - 1;
			int slot = (int) (key ^ key >>> 32) & mask;
			while (keys[slot] != 0 && keys[slot] != key) {
				slot = (slot + 1) & mask;
			}
			return slot;
		}

		private void grow() {
			long[] oldKeys = this.keys;
			int[] oldValues = this.values;
			this.keys = new long[oldKeys.length * 2];
			this.values = new int[oldKeys.length * 2];
			for (int i = 0; i < oldKeys.length; i++) {
				if (oldKeys[i] != 0) {
					int slot = slot(this.keys, oldKeys[i]);
					this.keys[slot] = oldKeys[i];
					this.values[slot] = oldValues[i];
				}
			}
		}

	}

	/** The places of one run's windows, in the order they were met. */
	private static final class Places {

		private long[] values = new long[4];

		private int size;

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
