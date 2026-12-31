package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Functions the same but for their operands as one body taking those operands as
 * parameters. An operand is what one instruction pushes or names: a number, the global a
 * {@code global.get} reads, the function a {@code ref.func} names or a call calls. Two or
 * more functions whose types and instructions are the same but for such operands share a
 * function appended for them: the body with each operand that differs read from a
 * parameter -- a callee called through it, {@code call_ref} --, the operands that differ
 * alike one parameter, and the functions' own parameters passed on where the body reads
 * them. Each of the functions is then whichever is fewer bytes: a stub pushing its
 * operands in front of a {@code return_call} (no frame more), or nothing, every call of
 * it pushing them and calling the shared body -- that only for a function nothing but a
 * call names. Functions the same in every operand are one.
 * <p>
 * Sound as folding identical bodies is: nothing observes a function's index but a call,
 * and a parameter holds what its operand would have pushed. A number and a function are
 * the same wherever they are pushed. A global read where the function is entered is the
 * one read later where nothing in between writes it: one that is immutable; one only the
 * module's start writes, read by a function that is no part of the start; and any other
 * in front of the body's first call and first write of a global. The start is the start
 * function, the function the host enters once and what only these two call: none of it
 * goes on while another function runs.
 */
public final class WasmOperandParams {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/**
	 * The rounds at most: a call that pushes can leave two callers the same but for
	 * operands in turn.
	 */
	private static final int ROUNDS = 4;

	/** The fewest bytes a group saves to be merged. */
	private static final int MIN_SAVING = 8;

	/**
	 * The most parameters a shared body takes: node 24 and wasmtime refuse a function
	 * type of more.
	 */
	private static final int MAX_PARAMS = 1000;

	/**
	 * The fewest bytes a stub is under its function's own, and the most calls that name a
	 * function made one: a stub is a hop more wherever it is called, and a function many
	 * places call is one a program runs often. Of a Spring Boot Worker's first request,
	 * 2,873,695 calls, the two keep the merge to 1% more where the stubs without them are
	 * 9%, for 0.7 KB of its 62 KB.
	 */
	private static final int MIN_STUB_SAVING = 4;

	private static final int MAX_STUB_CALLS = 32;

	/**
	 * The most bytes taken for naming a function by reference that calls alone named, a
	 * byte a call: the passes behind the merge no longer take instructions from around
	 * its calls ({@link WasmCallSites}, {@link WasmI31Arguments}), which gives it another
	 * type.
	 */
	private static final int MAX_NAMING = 6;

	/** The fewest labels of a dispatch a table takes ({@link WasmTabledArms}). */
	private static final int MIN_LABELS = 8;

	/** The most operands that differ a group is parted by. */
	private static final int MAX_PARTED = 64;

	private WasmOperandParams() {
	}

	/**
	 * The merged module.
	 *
	 * @param module the module
	 * @param funcRemap old function index to new, -1 for one no call names any more; null
	 * where nothing was merged
	 * @param whole the functions no run is taken out of, by their new indices: the ones
	 * received so and a body shared by one of them
	 */
	public record Merged(byte[] module, int @Nullable [] funcRemap, BitSet whole) {
	}

	/**
	 * Merges every group that saves bytes, over the finished module: a body is the bytes
	 * it stays, so what a group saves is counted, not estimated, and no module grows. The
	 * functions the slots of a table hold are stubs or as they were.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param once the function the host enters the module's own code by, which it enters
	 * once and while no other function of the module runs: a program's top-level forms;
	 * -1 for none
	 * @return the merged module; the input itself where no group saves any or it holds a
	 * table or an element segment of a form the passes do not write
	 */
	public static Merged merge(byte[] module, int once) {
		return merge(module, once, new int[0], null, WasmParallel.threads());
	}

	/**
	 * Merges as {@link #merge(byte[], int)} does in front of the outliner
	 * ({@link WasmOutliner}), a group charged what its members' runs would save there.
	 * @param module a core WASM module
	 * @param once the function the host enters once
	 * @param dispatchers the functions whose callees a table holds in the finished module
	 * ({@link WasmKeyedCallees}): each such callee is a stub or as it was, its call there
	 * a slot
	 * @param whole the functions the outliner takes no run out of
	 * @return the merged module
	 */
	public static Merged mergeAhead(byte[] module, int once, int[] dispatchers, IntPredicate whole) {
		return merge(module, once, dispatchers, whole, WasmParallel.threads());
	}

	/**
	 * Merges as the two above do, spreading the per-function scans over {@code threads}
	 * threads: the answer is the same whatever the count.
	 * @param module the module
	 * @param once the function the host enters once
	 * @param dispatchers the functions whose callees a table holds
	 * @param whole the functions the outliner takes no run out of; null behind it
	 * @param threads the threads the per-function work may use
	 * @return the merged module
	 */
	static Merged merge(byte[] module, int once, int[] dispatchers, @Nullable IntPredicate whole, int threads) {
		BitSet kept = new BitSet();
		if (whole != null) {
			IntStream.range(0, WasmSections.functionCount(module)).filter(whole).forEach(kept::set);
		}
		Merged merged = new Merged(module, null, kept);
		int entered = once;
		int[] dispatching = dispatchers;
		for (int r = 0; r < ROUNDS; r++) {
			@Nullable Round round = Round.of(merged.module(), entered, threads);
			if (round == null) {
				break;
			}
			if (whole != null) {
				round.runsFollow(merged, dispatching, threads);
			}
			List<Plan> plans = round.plans();
			if (plans.isEmpty() && !round.folds) {
				break;
			}
			Merged next = round.merged(plans, merged.whole());
			int[] moved = Objects.requireNonNull(next.funcRemap());
			int @Nullable [] before = merged.funcRemap();
			merged = new Merged(next.module(),
					before == null ? moved : Arrays.stream(before).map(f -> f < 0 ? -1 : moved[f]).toArray(),
					next.whole());
			entered = entered < 0 ? -1 : moved[entered];
			dispatching = Arrays.stream(dispatching).map(f -> moved[f]).filter(f -> f >= 0).toArray();
		}
		return merged;
	}

	/** What an operand is a parameter of: its type, and how its instruction pushes it. */
	private enum Kind {

		/** {@code i32.const} and the others: the instruction. */
		NUMBER,
		/** {@code global.get}. */
		GLOBAL,
		/** {@code ref.func}, or the callee of a call. */
		FUNCTION

	}

	/**
	 * An instruction whose operand may differ.
	 *
	 * @param start where the instruction starts in its entry
	 * @param end where it ends
	 * @param kind what it pushes or names
	 * @param value the number's bits, the global or the function
	 * @param type the parameter's type
	 * @param call whether it calls the function
	 */
	private record Operand(int start, int end, Kind kind, long value, ValType type, boolean call) {

		boolean sameAs(Operand other) {
			return this.value == other.value;
		}

	}

	/** A function that may join a group. */
	private record Candidate(int function, int defType, byte[] entry, Operand[] operands) {
	}

	/** What a function is the same as another in: its type and all but its operands. */
	private static final class Shape {

		private final FuncType type;

		private final byte[] key;

		private final int hash;

		Shape(FuncType type, byte[] key) {
			this.type = type;
			this.key = key;
			this.hash = 31 * type.hashCode() + Arrays.hashCode(key);
		}

		@Override
		public boolean equals(@Nullable Object o) {
			return o instanceof Shape s && s.hash == this.hash && s.type.equals(this.type)
					&& Arrays.equals(s.key, this.key);
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

	}

	private record Keyed(Shape shape, Candidate candidate) {
	}

	/**
	 * A group merged: its members, each a stub or gone, the shared body and its type.
	 *
	 * @param members the members
	 * @param stubbed which of them are stubs
	 * @param first the operands a member pushes, by the place of each among its operands
	 * @param passed the functions' own parameters the shared body takes
	 * @param entry the shared body
	 * @param type its type
	 * @param saved the bytes the group saves
	 */
	private record Plan(List<Candidate> members, boolean[] stubbed, int[] first, int[] passed, byte[] entry,
			FuncType type, int saved) {
	}

	/** The functions a plan's members push that nothing names by reference yet. */
	private record Pushing(BitSet functions, int saved) {
	}

	/**
	 * One round over a module: what was read off it, and the module with its groups
	 * merged.
	 */
	private static final class Round {

		private final List<Section> sections;

		private final TypeSection types;

		private final int[] funcType;

		private final int imported;

		private final List<byte[]> entries;

		/** Each entry's instructions, none where the model does not read it. */
		private final Object[] decoded;

		private final List<ElementSegment> elements;

		/** Whether something but a call names a function, so that it stays. */
		private final boolean[] named;

		/** How many calls name each function. */
		private final int[] calls;

		/** The function each is the same as, itself where none in front of it is. */
		private final int[] survivor;

		/** The functions nothing names. */
		private final BitSet unused = new BitSet();

		private boolean folds;

		private final Map<Shape, List<Candidate>> shapes = new LinkedHashMap<>();

		/** The types whose rec group holds one, by what they are. */
		private final Map<FuncType, Integer> typeIndex = new HashMap<>();

		/** The functions an export, a slot or a global's initializer declares. */
		private final BitSet declared = new BitSet();

		/**
		 * The functions no member pushes: a table takes each only while calls name it.
		 */
		private final BitSet unpushed = new BitSet();

		/** What the outliner's runs would save of each function; null where none run. */
		private int @Nullable [] outlined;

		/**
		 * What the last move of the functions called once would save by each; null where
		 * it is behind.
		 */
		private int @Nullable [] moved;

		/** The functions the module imports or names by anything but a call. */
		private final BitSet referenced;

		/** How many more its instance has room for ({@link WasmInstanceRoom}). */
		private int room;

		static @Nullable Round of(byte[] module, int once, int threads) {
			List<Section> sections = WasmSections.parseSections(module);
			@Nullable Section table = WasmSections.find(sections, SEC_TABLE);
			@Nullable Section element = WasmSections.find(sections, SEC_ELEMENT);
			@Nullable List<ElementSegment> elements = element == null ? List.of() : WasmSections.parseElements(element.payload());
			@Nullable Section type = WasmSections.find(sections, SEC_TYPE);
			@Nullable Section function = WasmSections.find(sections, SEC_FUNCTION);
			@Nullable Section code = WasmSections.find(sections, SEC_CODE);
			if (elements == null || table != null && !WasmSections.isFunctionTable(table.payload()) || type == null
					|| function == null || code == null) {
				return null;
			}
			return new Round(sections, elements, type.payload(), function.payload(), code.payload(), once, threads);
		}

		private Round(List<Section> sections, List<ElementSegment> elements, byte[] typeSec, byte[] functionSec,
				byte[] codeSec, int once, int threads) {
			this.sections = sections;
			this.elements = elements;
			this.types = WasmCodeModel.parseTypeSection(typeSec);
			this.entries = WasmSections.parseCodeEntries(codeSec);
			List<Integer> importTypes = new ArrayList<>();
			int importedGlobals = 0;
			@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
			if (importSec != null) {
				for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
					if (e.kind() == WasmSections.KIND_FUNC) {
						importTypes.add(e.refs().get(0).index());
					}
					else if (e.kind() == WasmSections.KIND_GLOBAL) {
						importedGlobals++;
					}
				}
			}
			this.imported = importTypes.size();
			int[] defTypes = WasmSections.parseFunctionSection(functionSec);
			int total = this.imported + defTypes.length;
			this.funcType = new int[total];
			for (int i = 0; i < this.imported; i++) {
				this.funcType[i] = importTypes.get(i);
			}
			System.arraycopy(defTypes, 0, this.funcType, this.imported, defTypes.length);
			for (int t = this.types.count() - 1; t >= 0; t--) {
				if (this.types.types().get(t) instanceof FuncType ft
						&& this.types.groupSize()[this.types.groupOf()[t]] == 1) {
					this.typeIndex.put(ft, t);
				}
			}
			this.named = new boolean[total];
			this.calls = new int[total];
			this.survivor = IntStream.range(0, total).toArray();

			int bodies = this.entries.size();
			this.decoded = new Object[bodies];
			Object[] decoded = this.decoded;
			WasmParallel.forEach(bodies, threads, d -> {
				try {
					decoded[d] = WasmCodeModel.decode(this.entries.get(d), this.types).code();
				}
				catch (RuntimeException ex) {
					// An opcode outside the model's subset: the function stays as it is.
					decoded[d] = List.of();
				}
			});
			Globals globals = globals(importedGlobals);
			// Named by anything but a call or an export: a function value calls it.
			BitSet valued = (BitSet) this.declared.clone();
			int[] exported = WasmSections.exportedFunctions(WasmSections.find(sections, SEC_EXPORT));
			Arrays.stream(exported).forEach(this.declared::set);
			List<List<Integer>> callers = new ArrayList<>(total);
			for (int f = 0; f < total; f++) {
				callers.add(new ArrayList<>(0));
			}
			for (int d = 0; d < bodies; d++) {
				if (instructions(decoded[d]).isEmpty()) {
					for (Ref r : WasmSections.scanFinishedBody(this.entries.get(d))) {
						if (r.kind() == RefKind.FUNC) {
							valued.set(r.index());
						}
						else if (r.kind() == RefKind.GLOBAL) {
							globals.wild.set(r.index());
						}
					}
				}
				for (Instr in : instructions(decoded[d])) {
					if (in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL) {
						this.calls[(int) in.a]++;
						callers.get((int) in.a).add(this.imported + d);
					}
					else if (in.op == Instruction.REF_FUNC) {
						valued.set((int) in.a);
					}
				}
			}
			valued.stream().forEach(f -> this.named[f] = true);
			this.declared.stream().forEach(f -> this.named[f] = true);
			this.referenced = (BitSet) valued.clone();
			this.referenced.or(this.declared);
			this.referenced.set(0, this.imported);
			this.room = WasmInstanceRoom.left(globals.type.length - importedGlobals, this.referenced.cardinality());
			@Nullable Section startSec = WasmSections.find(sections, SEC_START);
			int start = startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });
			IntStream.range(this.imported, total)
				.filter(f -> this.calls[f] == 0 && !this.named[f] && f != start)
				.forEach(this.unused::set);
			this.folds = !this.unused.isEmpty();
			BitSet entering = entering(once, callers, valued);
			BitSet starting = starting(start, entering.isEmpty() ? -1 : once, callers, valued, exported);
			for (int d = 0; d < bodies; d++) {
				BitSet writes = starting.get(this.imported + d) ? globals.started : globals.wild;
				for (Instr in : instructions(decoded[d])) {
					if (in.op == Instruction.SET_GLOBAL) {
						writes.set((int) in.a);
					}
				}
			}

			// The types equal under canonicalization, a number each.
			String[] typeKeys = WasmBodyFolder.typeEquivalenceKeys(typeSec);
			Map<String, Integer> numbers = new HashMap<>();
			int[] typeNumber = new int[typeKeys.length];
			for (int t = 0; t < typeKeys.length; t++) {
				typeNumber[t] = numbers.computeIfAbsent(typeKeys[t], k -> numbers.size());
			}
			Object[] keyed = new Object[bodies];
			WasmParallel.forEach(bodies, threads, d -> {
				int f = this.imported + d;
				List<Instr> code = instructions(decoded[d]);
				if (f != start && f != once && !code.isEmpty()) {
					keyed[d] = keyed(f, code, globals, starting.get(f) || entering.get(f), typeNumber);
				}
			});
			Map<Object, Integer> bodiesSeen = new HashMap<>();
			for (int d = 0; d < bodies; d++) {
				int f = this.imported + d;
				if (!(keyed[d] instanceof Keyed k) || this.unused.get(f)) {
					continue;
				}
				@Nullable Integer first = bodiesSeen
					.putIfAbsent(List.of(typeNumber[this.funcType[f]], ByteBuffer.wrap(this.entries.get(d))), f);
				if (first == null) {
					this.shapes.computeIfAbsent(k.shape(), s -> new ArrayList<>()).add(k.candidate());
				}
				else {
					this.survivor[f] = first;
					this.folds = true;
					this.named[first] |= this.named[f];
				}
			}
		}

		// The module's globals, and the functions the slots and the initializers declare.
		private Globals globals(int imported) {
			for (ElementSegment segment : this.elements) {
				if (!segment.declares()) {
					Arrays.stream(segment.funcs()).forEach(this.declared::set);
				}
			}
			@Nullable Section globalSec = WasmSections.find(this.sections, SEC_GLOBAL);
			byte[] payload = globalSec == null ? new byte[] { 0 } : globalSec.payload();
			List<WasmSections.GlobalEntry> entries = WasmSections.scanGlobalEntries(payload);
			Globals globals = new Globals(imported, entries.size());
			for (int g = 0; g < entries.size(); g++) {
				int[] p = { entries.get(g).start() };
				globals.type[imported + g] = WasmCodeModel.readValType(payload, p);
				globals.mutable[imported + g] = payload[p[0]] == 1;
				for (Ref r : entries.get(g).refs()) {
					if (r.kind() == RefKind.FUNC) {
						this.declared.set(r.index());
					}
				}
			}
			// The host writes an exported one.
			Arrays.stream(WasmSections.exported(WasmSections.find(this.sections, SEC_EXPORT), WasmSections.KIND_GLOBAL))
				.forEach(globals.wild::set);
			return globals;
		}

		// The function the host enters once with the ones that call it, themselves or
		// through others: any other function calls none of these. Empty where a function
		// value may be one of them, for any function calls that.
		private static BitSet entering(int once, List<List<Integer>> callers, BitSet valued) {
			BitSet entering = new BitSet();
			if (once < 0) {
				return entering;
			}
			List<Integer> next = List.of(once);
			while (!next.isEmpty()) {
				List<Integer> found = new ArrayList<>();
				for (int f : next) {
					if (valued.get(f)) {
						return new BitSet();
					}
					if (!entering.get(f)) {
						entering.set(f);
						found.addAll(callers.get(f));
					}
				}
				next = found;
			}
			return entering;
		}

		// The start function, the one the host enters once and what only these run: each
		// function every name of which is a call by one of them. While another function
		// runs, its callees included, none of these goes on.
		private static BitSet starting(int start, int once, List<List<Integer>> callers, BitSet valued,
				int[] exported) {
			BitSet named = (BitSet) valued.clone();
			Arrays.stream(exported).forEach(named::set);
			BitSet starting = new BitSet();
			if (start >= 0 && !named.get(start) && callers.get(start).isEmpty()) {
				starting.set(start);
			}
			if (once >= 0) {
				starting.set(once);
			}
			boolean more = !starting.isEmpty();
			while (more) {
				more = false;
				for (int f = 0; f < callers.size(); f++) {
					if (!starting.get(f) && !named.get(f) && !callers.get(f).isEmpty()
							&& callers.get(f).stream().allMatch(starting::get)) {
						starting.set(f);
						more = true;
					}
				}
			}
			return starting;
		}

		@SuppressWarnings("unchecked")
		private static List<Instr> instructions(Object decoded) {
			return (List<Instr>) decoded;
		}

		// A body as its shape and its operands.
		private Keyed keyed(int f, List<Instr> code, Globals globals, boolean starts, int[] typeNumber) {
			byte[] entry = this.entries.get(f - this.imported);
			ByteArrayOutputStream key = new UnsynchronizedByteArrayOutputStream(entry.length + 16);
			key.write(entry, 0, code.get(0).start);
			List<Operand> operands = new ArrayList<>();
			boolean written = false;
			for (int i = 0; i < code.size(); i++) {
				Instr in = code.get(i);
				@Nullable Operand operand = null;
				switch (in.op) {
					case Instruction.I32_CONST -> operand = number(in, entry, ValType.I32);
					case Instruction.I64_CONST -> operand = number(in, entry, ValType.I64);
					case Instruction.F64_CONST -> operand = number(in, entry, ValType.F64);
					case Instruction.GET_GLOBAL -> {
						int g = (int) in.a;
						ValType type = globals.type[g];
						if (type != null && (!written || !globals.changes(g, starts))) {
							operand = new Operand(in.start, in.end, Kind.GLOBAL, g, type, false);
						}
					}
					case Instruction.CALL, Instruction.RETURN_CALL, Instruction.REF_FUNC -> {
						int t = this.funcType[(int) in.a];
						operand = new Operand(in.start, in.end, Kind.FUNCTION, in.a, new ValType(0x64, t, false),
								in.op != Instruction.REF_FUNC);
					}
					default -> {
					}
				}
				key.write(in.op);
				if (operand == null) {
					// an operand's instruction that stays is told from one that may
					// differ
					if (in.op == Instruction.GET_GLOBAL) {
						key.write(0);
					}
					key.write(entry, in.start, in.end - in.start);
				}
				else {
					if (in.op == Instruction.GET_GLOBAL) {
						key.write(1);
						WasmCodeModel.writeValType(key, operand.type());
					}
					else if (operand.kind() == Kind.FUNCTION) {
						WasmSections.writeU(key, typeNumber[operand.type().heap()]);
					}
					operands.add(operand);
				}
				written |= writes(in) || in.op == Instruction.LOOP && writesIn(code, i, in.match);
			}
			return new Keyed(new Shape(this.types.func(this.funcType[f]), key.toByteArray()),
					new Candidate(f, this.funcType[f], entry, operands.toArray(new Operand[0])));
		}

		// The number's bits, read off its bytes: an f64's eight, or a LEB128's groups.
		private static Operand number(Instr in, byte[] entry, ValType type) {
			long value = 0;
			if (type == ValType.F64) {
				for (int k = in.start + 1; k < in.end; k++) {
					value = value << 8 | entry[k] & 0xff;
				}
			}
			else {
				for (int k = in.end - 1; k > in.start; k--) {
					value = value << 7 | entry[k] & 0x7f;
				}
				int bits = 7 * (in.end - in.start - 1);
				value = bits < 64 ? value << 64 - bits >> 64 - bits : value;
			}
			return new Operand(in.start, in.end, Kind.NUMBER, value, type, false);
		}

		// Whether an instruction may write a global: a write, or a call.
		private static boolean writes(Instr in) {
			return in.op == Instruction.SET_GLOBAL || in.op >= Instruction.CALL && in.op <= Instruction.RETURN_CALL_REF;
		}

		private static boolean writesIn(List<Instr> code, int from, int to) {
			for (int i = from; i < to; i++) {
				if (writes(code.get(i))) {
					return true;
				}
			}
			return false;
		}

		// In front of the runs and the tables: charges each group what the runs would
		// save of its members, and keeps the functions that will be a table's slots, a
		// stub or as they are.
		void runsFollow(Merged module, int[] dispatchers, int threads) {
			BitSet candidates = new BitSet();
			for (List<Candidate> group : this.shapes.values()) {
				if (group.size() > 1) {
					group.forEach(c -> candidates.set(c.function(), !module.whole().get(c.function())));
				}
			}
			this.outlined = WasmOutliner.savingByFunction(module.module(), candidates::get, threads);
			this.moved = WasmInliner.savingByFunction(module.module(), dispatchers, module.whole()::get, threads);
			for (Object code : this.decoded) {
				armsKeep(instructions(code));
			}
			// A dispatcher's callee of its own type is its slot as it is, one of another
			// type gets a type of its own there, which only a function nothing but calls
			// name can (WasmKeyedCallees).
			for (int f : dispatchers) {
				FuncType type = this.types.func(this.funcType[f]);
				for (Instr in : instructions(this.decoded[f - this.imported])) {
					if (in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL) {
						// a slot, or a function made of the arm
						this.room--;
						int callee = (int) in.a;
						if (!this.named[callee] && !this.types.func(this.funcType[callee]).equals(type)) {
							this.unpushed.set(callee);
						}
						this.named[callee] = true;
					}
				}
			}
		}

		// The callees of a dispatch's arms: of the type most of its arms call, each is a
		// slot of a table (WasmTabledArms), where an arm pushing would be a function of
		// its own.
		private void armsKeep(List<Instr> code) {
			if (code.stream()
				.noneMatch(
						in -> in.op == Instruction.BR_TABLE && Objects.requireNonNull(in.labels).length > MIN_LABELS)) {
				return;
			}
			Map<FuncType, List<Integer>> callees = new LinkedHashMap<>();
			for (Instr in : code) {
				if (in.op == Instruction.RETURN_CALL) {
					callees.computeIfAbsent(this.types.func(this.funcType[(int) in.a]), t -> new ArrayList<>())
						.add((int) in.a);
				}
			}
			callees.values()
				.stream()
				.max(Comparator.comparingInt(List::size))
				.ifPresent(slots -> slots.forEach(f -> this.named[f] = true));
		}

		// The groups that save bytes, none of them dropping a function another's member
		// pushes.
		List<Plan> plans() {
			while (true) {
				List<Plan> plans = new ArrayList<>();
				for (Map.Entry<Shape, List<Candidate>> group : this.shapes.entrySet()) {
					if (group.getValue().size() > 1) {
						plans.addAll(best(group.getValue(), group.getKey().type));
					}
				}
				BitSet pushed = new BitSet();
				for (Plan plan : plans) {
					for (Candidate c : plan.members()) {
						for (int i : plan.first()) {
							if (c.operands()[i].kind() == Kind.FUNCTION) {
								pushed.set(this.survivor[(int) c.operands()[i].value()]);
							}
						}
					}
				}
				boolean again = false;
				for (Plan plan : plans) {
					for (int m = 0; m < plan.stubbed().length; m++) {
						int f = plan.members().get(m).function();
						if (!plan.stubbed()[m] && pushed.get(f)) {
							this.named[f] = true;
							again = true;
						}
					}
				}
				if (!again && haveRoom(plans)) {
					return plans;
				}
			}
		}

		// Whether an instance has room for the functions the plans' members push; where
		// not, the plans that save the least a function push none any more.
		private boolean haveRoom(List<Plan> plans) {
			List<Pushing> pushing = new ArrayList<>();
			for (Plan plan : plans) {
				BitSet functions = new BitSet();
				for (Candidate c : plan.members()) {
					for (int i : plan.first()) {
						if (c.operands()[i].kind() == Kind.FUNCTION) {
							functions.set((int) c.operands()[i].value());
						}
					}
				}
				functions.andNot(this.referenced);
				if (!functions.isEmpty()) {
					pushing.add(new Pushing(functions, plan.saved()));
				}
			}
			pushing.sort(Comparator.comparingDouble(p -> -p.saved() / (double) p.functions().cardinality()));
			BitSet taken = new BitSet();
			List<Pushing> refused = new ArrayList<>();
			for (Pushing p : pushing) {
				BitSet with = (BitSet) taken.clone();
				with.or(p.functions());
				if (with.cardinality() <= this.room) {
					taken = with;
				}
				else {
					refused.add(p);
				}
			}
			for (Pushing p : refused) {
				p.functions().andNot(taken);
				this.unpushed.or(p.functions());
			}
			return refused.isEmpty();
		}

		// The group as one, or parted by the values of an operand where the parts save
		// more.
		private List<Plan> best(List<Candidate> group, FuncType type) {
			@Nullable Plan whole = plan(group, type);
			int most = whole == null ? 0 : whole.saved();
			List<List<Candidate>> parts = List.of();
			if (group.size() > 3) {
				Operand[] first = group.get(0).operands();
				List<int[]> tried = new ArrayList<>();
				for (int i = 0; i < first.length && tried.size() < MAX_PARTED; i++) {
					int at = i;
					Map<Long, List<Candidate>> byValue = new LinkedHashMap<>();
					for (Candidate c : group) {
						byValue.computeIfAbsent(c.operands()[at].value(), v -> new ArrayList<>()).add(c);
					}
					if (byValue.size() < 2 || byValue.size() == group.size()) {
						continue;
					}
					int[] sizes = byValue.values().stream().mapToInt(List::size).toArray();
					boolean known = false;
					for (int[] other : tried) {
						known |= Arrays.equals(other, sizes);
					}
					if (known) {
						continue;
					}
					tried.add(sizes);
					int saved = 0;
					List<List<Candidate>> found = new ArrayList<>();
					for (List<Candidate> part : byValue.values()) {
						if (part.size() > 1) {
							@Nullable Plan plan = plan(part, type);
							if (plan != null) {
								saved += plan.saved();
							}
							found.add(part);
						}
					}
					if (saved > most) {
						most = saved;
						parts = found;
					}
				}
			}
			if (parts.isEmpty()) {
				return whole == null ? List.of() : List.of(whole);
			}
			List<Plan> plans = new ArrayList<>();
			for (List<Candidate> part : parts) {
				plans.addAll(best(part, type));
			}
			return plans;
		}

		// The group's shared body and what it saves, or null where that is too little:
		// taking the functions' own parameters it reads, which a stub passes on, or every
		// one, as a call pushes them.
		private @Nullable Plan plan(List<Candidate> group, FuncType type) {
			int own = type.params().size();
			int[] read = readParams(group.get(0), own);
			@Nullable Plan fewer = plan(group, type, read);
			if (read.length == own) {
				return fewer;
			}
			@Nullable Plan every = plan(group, type, IntStream.range(0, own).toArray());
			return fewer == null || every != null && every.saved() > fewer.saved() ? every : fewer;
		}

		// The members whose stub or whose calls' pushes are fewer bytes than their body.
		private @Nullable Plan plan(List<Candidate> group, FuncType type, int[] passed) {
			List<Candidate> members = group;
			while (members.size() > 1) {
				Columns columns = new Columns(members, this.survivor);
				int own = type.params().size();
				if (columns.params.size() > MAX_PARAMS - own) {
					return null;
				}
				Candidate model = members.get(0);
				List<ValType> params = new ArrayList<>(passed.length + columns.params.size());
				for (int p : passed) {
					params.add(type.params().get(p));
				}
				for (int i : columns.params) {
					params.add(model.operands()[i].type());
				}
				FuncType shared = new FuncType(List.copyOf(params), type.results());
				byte[] entry = sharedEntry(model, columns, passed, own);
				@Nullable Integer known = this.typeIndex.get(shared);
				int cost = entry.length + sizeU(entry.length)
						+ (known != null ? sizeU(known) : 1 + WasmCodeModel.encodeFuncType(shared).length);
				int passing = 0;
				for (int p : passed) {
					passing += 1 + sizeU(p);
				}
				int callee = Math.min(2, sizeU(this.funcType.length));
				List<Candidate> paying = new ArrayList<>(members.size());
				List<Boolean> stubbed = new ArrayList<>(members.size());
				int saved = -cost;
				BitSet pushed = new BitSet();
				for (Candidate c : members) {
					int f = c.function();
					int push = 0;
					int declares = 0;
					boolean pushable = true;
					for (int i : columns.params) {
						Operand o = c.operands()[i];
						if (o.kind() != Kind.FUNCTION) {
							push += o.end() - o.start();
							continue;
						}
						int value = (int) o.value();
						push += 1 + sizeU(value);
						pushable &= !this.unpushed.get(value);
						if (!this.declared.get(value) && !pushed.get(value)) {
							pushed.set(value);
							declares += sizeU(value);
						}
					}
					if (!pushable) {
						continue;
					}
					int whole = c.entry().length + sizeU(c.entry().length) + sizeU(c.defType());
					// no locals, what it passes and pushes, the tail call and the end
					int length = 1 + passing + push + 1 + callee + 1;
					int stub = length + sizeU(length) + sizeU(c.defType());
					boolean stubs = whole - stub >= MIN_STUB_SAVING && this.calls[f] <= MAX_STUB_CALLS;
					// a call pushes every parameter of the function's
					boolean gone = !this.named[f] && passed.length == own;
					long pushes = (long) this.calls[f] * (push + Math.max(0, callee - sizeU(f)));
					if (!stubs && !gone) {
						continue;
					}
					boolean stays = stubs && (!gone || stub <= pushes);
					long least = (stays ? stub : pushes) + declares;
					if (least < whole) {
						paying.add(c);
						stubbed.add(stays);
						saved += whole - (int) least;
					}
				}
				if (paying.size() < members.size()) {
					members = paying;
					continue;
				}
				if (this.outlined != null && this.moved != null) {
					// what is called once moves into its caller behind this: a member no
					// more, nor a function a member pushes
					for (Candidate c : members) {
						saved -= this.outlined[c.function()] + this.moved[c.function()];
					}
					for (int f : pushed(members, columns).stream().toArray()) {
						saved -= this.moved[f] + (this.referenced.get(f) ? 0 : Math.min(MAX_NAMING, this.calls[f]));
					}
				}
				if (saved < MIN_SAVING) {
					return null;
				}
				boolean[] stubs = new boolean[members.size()];
				for (int m = 0; m < stubs.length; m++) {
					stubs[m] = stubbed.get(m);
				}
				return new Plan(members, stubs, columns.params.stream().mapToInt(Integer::intValue).toArray(), passed,
						entry, shared, saved);
			}
			return null;
		}

		// The functions the members push.
		private static BitSet pushed(List<Candidate> members, Columns columns) {
			BitSet pushed = new BitSet();
			for (Candidate c : members) {
				for (int i : columns.params) {
					if (c.operands()[i].kind() == Kind.FUNCTION) {
						pushed.set((int) c.operands()[i].value());
					}
				}
			}
			return pushed;
		}

		// The function's own parameters its body names, in order.
		private int[] readParams(Candidate c, int own) {
			BitSet read = new BitSet();
			for (Instr in : WasmCodeModel.decode(c.entry(), this.types).code()) {
				if (isLocal(in) && in.a < own) {
					read.set((int) in.a);
				}
			}
			return read.stream().toArray();
		}

		// The body with each operand that differs its parameter's.
		private byte[] sharedEntry(Candidate c, Columns columns, int[] passed, int own) {
			byte[] entry = c.entry();
			List<Instr> code = WasmCodeModel.decode(entry, this.types).code();
			int params = passed.length + columns.params.size();
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 8);
			out.write(entry, 0, code.get(0).start);
			int next = 0;
			for (Instr in : code) {
				if (next < c.operands().length && c.operands()[next].start() == in.start) {
					Operand operand = c.operands()[next];
					int column = columns.paramOf[next];
					next++;
					if (column >= 0) {
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, passed.length + column);
						if (operand.call()) {
							out.write(in.op == Instruction.CALL ? Instruction.CALL_REF : Instruction.RETURN_CALL_REF);
							// the type of the parameter, the column's first operand's
							WasmSections.writeU(out, c.operands()[columns.params.get(column)].type().heap());
						}
						continue;
					}
				}
				if (isLocal(in)) {
					out.write(in.op);
					WasmSections.writeU(out,
							in.a >= own ? (int) in.a - own + params : Arrays.binarySearch(passed, (int) in.a));
				}
				else {
					out.write(entry, in.start, in.end - in.start);
				}
			}
			return out.toByteArray();
		}

		private static boolean isLocal(Instr in) {
			return in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL;
		}

		// The module with these groups merged, and which of its functions are whole.
		Merged merged(List<Plan> plans, BitSet whole) {
			int total = this.funcType.length;
			// The bodies by the indices there are, a shared one's behind them; then the
			// ones gone renumber the rest.
			List<byte[]> bodies = new ArrayList<>(this.entries);
			int[] shared = new int[total];
			Arrays.fill(shared, -1);
			byte[][] pushes = new byte[total][];
			List<byte[]> addedTypes = new ArrayList<>();
			int[] typeOf = Arrays.copyOf(this.funcType, total + plans.size());
			BitSet stays = (BitSet) whole.clone();
			for (int p = 0; p < plans.size(); p++) {
				Plan plan = plans.get(p);
				@Nullable Integer type = this.typeIndex.get(plan.type());
				if (type == null) {
					type = this.types.count() + addedTypes.size();
					addedTypes.add(WasmCodeModel.encodeFuncType(plan.type()));
					this.typeIndex.put(plan.type(), type);
				}
				typeOf[total + p] = type;
				bodies.add(plan.entry());
				for (int m = 0; m < plan.stubbed().length; m++) {
					Candidate c = plan.members().get(m);
					byte[] push = push(c, plan);
					if (plan.stubbed()[m]) {
						bodies.set(c.function() - this.imported, stub(push, plan, total + p));
					}
					else {
						shared[c.function()] = total + p;
						pushes[c.function()] = push;
					}
					if (whole.get(c.function())) {
						stays.set(total + p);
					}
				}
			}
			int[] remap = new int[total + plans.size()];
			int next = 0;
			for (int f = 0; f < remap.length; f++) {
				remap[f] = f < total && (shared[f] >= 0 || this.survivor[f] != f || this.unused.get(f)) ? -1 : next++;
			}
			int[] defined = IntStream.range(this.imported, remap.length).filter(f -> remap[f] >= 0).toArray();
			for (int f = 0; f < total; f++) {
				remap[f] = remap[this.survivor[f]];
			}
			BitSet declares = new BitSet();
			ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
			ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(functions, defined.length);
			WasmSections.writeU(code, defined.length);
			for (int f : defined) {
				WasmSections.writeU(functions, typeOf[f]);
				byte[] entry = renumbered(bodies.get(f - this.imported), remap, shared, pushes, declares);
				WasmSections.writeU(code, entry.length);
				WasmSections.writeRaw(code, entry);
			}
			List<ElementSegment> segments = new ArrayList<>();
			for (ElementSegment segment : this.elements) {
				if (!segment.declares()) {
					segments.add(new ElementSegment(segment.offset(),
							Arrays.stream(segment.funcs()).map(f -> remap[f]).toArray()));
				}
			}
			this.declared.stream().forEach(f -> declares.clear(remap[f]));
			if (!declares.isEmpty()) {
				segments.add(new ElementSegment(-1, declares.stream().toArray()));
			}
			BitSet wholeNow = new BitSet();
			stays.stream().filter(f -> remap[f] >= 0).forEach(f -> wholeNow.set(remap[f]));
			return new Merged(assembled(remap, functions.toByteArray(), code.toByteArray(), segments, addedTypes),
					Arrays.copyOf(remap, total), wholeNow);
		}

		// The operands a member pushes for the shared body, by the indices there are.
		private static byte[] push(Candidate c, Plan plan) {
			ByteArrayOutputStream push = new UnsynchronizedByteArrayOutputStream();
			for (int i : plan.first()) {
				Operand o = c.operands()[i];
				if (o.kind() == Kind.FUNCTION) {
					push.write(Instruction.REF_FUNC);
					WasmSections.writeU(push, (int) o.value());
				}
				else {
					push.write(c.entry(), o.start(), o.end() - o.start());
				}
			}
			return push.toByteArray();
		}

		// The entry of a member that is a stub: its parameters and its operands passed
		// on.
		private static byte[] stub(byte[] push, Plan plan, int shared) {
			ByteArrayOutputStream stub = new UnsynchronizedByteArrayOutputStream();
			stub.write(0); // no locals
			for (int own : plan.passed()) {
				stub.write(Instruction.GET_LOCAL);
				WasmSections.writeU(stub, own);
			}
			WasmSections.writeRaw(stub, push);
			stub.write(Instruction.RETURN_CALL);
			WasmSections.writeU(stub, shared);
			stub.write(Instruction.END);
			return stub.toByteArray();
		}

		// An entry with its functions' new indices, every call of one that is gone
		// pushing its operands and calling the shared body.
		private byte[] renumbered(byte[] entry, int[] remap, int[] shared, byte[][] pushes, BitSet declares) {
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 16);
			int copied = 0;
			for (Ref r : WasmSections.scanFinishedBody(entry)) {
				if (r.kind() != RefKind.FUNC) {
					continue;
				}
				int opcode = r.start() - 1;
				int f = r.index() < this.survivor.length ? this.survivor[r.index()] : r.index();
				if (f < shared.length && shared[f] >= 0) {
					out.write(entry, copied, opcode - copied);
					WasmSections.writeRaw(out, renumbered(pushes[f], remap, declares));
					out.write(entry[opcode]);
					WasmSections.writeU(out, remap[shared[f]]);
				}
				else {
					out.write(entry, copied, r.start() - copied);
					WasmSections.writeU(out, remap[f]);
					if ((entry[opcode] & 0xff) == Instruction.REF_FUNC) {
						declares.set(remap[f]);
					}
				}
				copied = r.end();
			}
			out.write(entry, copied, entry.length - copied);
			return out.toByteArray();
		}

		// The operands a call pushes: instructions alone, no locals in front.
		private byte[] renumbered(byte[] push, int[] remap, BitSet declares) {
			ByteArrayOutputStream entry = new UnsynchronizedByteArrayOutputStream(push.length + 1);
			entry.write(0);
			WasmSections.writeRaw(entry, push);
			byte[] out = renumbered(entry.toByteArray(), remap, new int[0], new byte[0][], declares);
			return Arrays.copyOfRange(out, 1, out.length);
		}

		private byte[] assembled(int[] remap, byte[] functions, byte[] code, List<ElementSegment> segments,
				List<byte[]> addedTypes) {
			List<Section> rebuilt = new ArrayList<>(this.sections.size() + 1);
			boolean elementWritten = segments.isEmpty();
			for (Section s : this.sections) {
				int id = s.id();
				if (!elementWritten
						&& (id == SEC_ELEMENT || id == SEC_DATA_COUNT || id == SEC_CODE || id == SEC_DATA)) {
					rebuilt.add(new Section(SEC_ELEMENT, WasmSections.elementPayload(segments)));
					elementWritten = true;
				}
				switch (id) {
					case SEC_TYPE ->
						rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), addedTypes)));
					case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions));
					case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code));
					case SEC_GLOBAL -> rebuilt.add(new Section(SEC_GLOBAL, globals(s.payload(), remap)));
					case SEC_EXPORT ->
						rebuilt.add(new Section(SEC_EXPORT, WasmSections.rebuildExportSection(s.payload(), remap)));
					case SEC_START ->
						rebuilt.add(new Section(SEC_START, WasmSections.rebuildStartSection(s.payload(), remap)));
					case SEC_ELEMENT -> {
					}
					default -> rebuilt.add(s);
				}
			}
			return WasmSections.assemble(rebuilt);
		}

		private static byte[] globals(byte[] payload, int[] remap) {
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(payload.length);
			int copied = 0;
			for (Ref r : WasmSections.scanGlobalSection(payload)) {
				if (r.kind() == RefKind.FUNC) {
					out.write(payload, copied, r.start() - copied);
					WasmSections.writeU(out, remap[r.index()]);
					copied = r.end();
				}
			}
			out.write(payload, copied, payload.length - copied);
			return out.toByteArray();
		}

	}

	/** The module's globals: the type of each defined one, and where it is written. */
	private static final class Globals {

		final @Nullable ValType[] type;

		final boolean[] mutable;

		/** Written by code only the start function runs. */
		final BitSet started = new BitSet();

		/** Written by any other code, or read by a body no one decodes. */
		final BitSet wild = new BitSet();

		Globals(int imported, int defined) {
			this.type = new ValType[imported + defined];
			this.mutable = new boolean[imported + defined];
		}

		// Whether a global may change while a function runs, one of the start's or not.
		boolean changes(int g, boolean starts) {
			return this.mutable[g] && (this.wild.get(g) || starts && this.started.get(g));
		}

	}

	/** The operands of a group that differ, those that differ alike one parameter. */
	private static final class Columns {

		/** The parameter each operand is, or -1 where it is the same in every member. */
		final int[] paramOf;

		/** The first operand of each parameter, the parameters by their types. */
		final List<Integer> params = new ArrayList<>();

		Columns(List<Candidate> members, int[] survivor) {
			Operand[] model = members.get(0).operands();
			this.paramOf = new int[model.length];
			Map<Object, Integer> known = new HashMap<>();
			List<Integer> firsts = new ArrayList<>();
			for (int i = 0; i < model.length; i++) {
				long[] values = new long[members.size()];
				boolean differs = false;
				for (int m = 0; m < values.length; m++) {
					Operand o = members.get(m).operands()[i];
					values[m] = o.kind() == Kind.FUNCTION ? survivor[(int) o.value()] : o.value();
					differs |= values[m] != values[0];
				}
				if (!differs) {
					this.paramOf[i] = -1;
					continue;
				}
				@Nullable Integer first = known.putIfAbsent(List.of(model[i].kind(), model[i].type(), LongBuffer.wrap(values)),
						firsts.size());
				if (first == null) {
					firsts.add(i);
				}
				this.paramOf[i] = first == null ? firsts.size() - 1 : first;
			}
			// By type, so that groups whose parameters are of the same types share one.
			Integer[] order = new Integer[firsts.size()];
			for (int k = 0; k < order.length; k++) {
				order[k] = k;
			}
			Arrays.sort(order,
					Comparator.comparingInt((Integer k) -> model[firsts.get(k)].type().code())
						.thenComparingInt(k -> model[firsts.get(k)].type().heap())
						.thenComparingInt(k -> k));
			int[] rank = new int[order.length];
			for (int k = 0; k < order.length; k++) {
				rank[order[k]] = k;
				this.params.add(firsts.get(order[k]));
			}
			for (int i = 0; i < model.length; i++) {
				if (this.paramOf[i] >= 0) {
					this.paramOf[i] = rank[this.paramOf[i]];
				}
			}
		}

	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

}
