package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.CastBranch;
import am.ik.wasm.WasmCodeModel.FieldType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A value computed again, computed once. What a body reads off an object -- a field, an
 * element, a length, the reference a cast answers, what a test of it answers --, what it
 * makes of numbers, boxes and unboxes is told by the instruction, the values it takes and
 * what the module's objects hold. Where the same has been computed on every path to it,
 * and nothing has stored what it reads since, the instructions that compute it again go:
 * a {@code local.get} answers it, of a local that holds it already, or of one of its own
 * the earlier ones keep it in ({@code local.tee}), 2 B where 3 to 28 stood.
 *
 * <p>
 * Values have numbers: one for what an instruction with its immediates makes of its
 * operands' numbers, one of its own for a value nothing tells (a call's, a new object's),
 * and what a local holds is the number last assigned to it. So a value is the same
 * through every local it was in, a local assigned in one arm of two holds a value of its
 * own behind them, and one assigned in a loop at the start of each turn. What an object
 * or a global holds has a number for what last stored it: a store of a field's place, of
 * a constant index of an array and of a global change what a read of the same place and
 * type answers, and a read behind a store answers what was stored; a call of a function
 * that stores, or may, changes all of it, where it comes back: what one does in front of
 * a throw is seen by a catch alone. A frame that only computes is told as an instruction
 * is, by what stands in it and the values that takes.
 *
 * <p>
 * A body is walked frame by frame ({@link WasmBodyTree}): an {@code if} is left with what
 * both arms computed, a branch leaves for its frame with what has been computed where it
 * stands, a loop's turn starts with what was computed in front of the loop, an exception
 * leaves for its catch with what was computed in front of the {@code try_table}. What
 * computed a value did not trap, nor leave by a cast's branch, nor would the instructions
 * that compute it again; those that may, of which nothing has shown that they do not,
 * stay, whatever is made of what they answer.
 *
 * <p>
 * <strong>Numbers in boxes.</strong> An {@code i64} is an {@code i31} or an object in an
 * {@code eqref}, the one the {@code boxer} answers: what boxes a local, {@code if (result
 * eqref) local.get L; i32.wrap_i64; ref.i31 else local.get L; call boxer end} behind the
 * test of its range, and what a call of it answers are one value, {@code box(L)}; and a
 * read of a box's number ({@link WasmBoxedReads}), {@code unbox(X)}, undoes it. So a
 * parameter unboxed where a body starts is its own box while neither is assigned. A read
 * that traps on a number past a signed field stands behind one that let it pass.
 *
 * <p>
 * In place: a body gains locals, and nothing is renumbered. A block whose branches all
 * went this way is left for {@link WasmUntargetedBlocks}
 * ({@code .kb/optimize-dead-code-elimination.md}, "A value computed again, computed
 * once").
 */
public final class WasmValuesOnce {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private static final int GC = Instruction.GC_PREFIX;

	/** What an instruction does besides computing its value, the least first: nothing. */
	private static final int COMPUTES = 0;

	/** It reads what a global, an object or the memory holds. */
	private static final int READS = 1;

	/** It makes an object of its own. */
	private static final int MAKES = 2;

	/** It stores, or may. */
	private static final int STORES = 3;

	/** A {@link Computed#op} of no instruction: a value nothing tells. */
	private static final int OWN = -1;

	/** The box of a number. */
	private static final int BOX = -2;

	/** The number in a box. */
	private static final int UNBOX = -3;

	/**
	 * No value: that the number in a box has been read, within the signed field of the
	 * width in {@link Computed#a}.
	 */
	private static final int CHECKED = -4;

	/** What a frame computes that does nothing else. */
	private static final int FRAME = -5;

	private static final ValType EQREF = new ValType(0x63, WasmCodeModel.HEAP_EQ, true);

	/** The type of a value no local keeps: what makes it does not tell one here. */
	private static final ValType UNKNOWN = new ValType(0, 0, false);

	private WasmValuesOnce() {
	}

	/**
	 * The type of the object the body of a function makes that boxes a number, in an
	 * {@code i31} where it fits one:
	 * {@code if (result eqref) (n + 2^30 <u 2^31) i32.wrap_i64; ref.i31 else struct.new end}.
	 * @param entry a code section entry
	 * @param types the module's types
	 * @return the type, -1 for another body
	 */
	static int box(byte[] entry, TypeSection types) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		new WasmWriter(out).write(0)
			.write(Instruction.GET_LOCAL, 0, Instruction.I64_CONST)
			.writeSignedLeb128(1L << 30)
			.write(Instruction.I64_ADD, Instruction.I64_CONST)
			.writeSignedLeb128(1L << 31)
			.write(Instruction.I64_LT_U, Instruction.IF, Type.EQ, Instruction.GET_LOCAL, 0)
			.write(Instruction.I32_WRAP_I64, GC, Instruction.I31_REF_NEW, Instruction.ELSE)
			.write(Instruction.GET_LOCAL, 0, GC, Instruction.STRUCT_NEW);
		int[] at = { out.size() };
		if (entry.length <= at[0] || Arrays.mismatch(entry, out.toByteArray()) != at[0]) {
			return -1;
		}
		int box = WasmSections.readU(entry, at);
		return entry.length == at[0] + 2 && types.types().get(box) instanceof StructType object
				&& object.fields().equals(List.of(new FieldType(ValType.I64, false))) ? box : -1;
	}

	/**
	 * Computes once what every body the code model reads computes again.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param boxer the function {@code (i64) -> eqref} that boxes a number, an
	 * {@code i31} where it fits one and an object of one field, the number, where not;
	 * the caller vouches that the program tells no two such objects of one number apart.
	 * One with another body boxes nothing here, nor does -1
	 * @return the module; the input itself when no body gains
	 */
	public static byte[] rewrite(byte[] module, int boxer) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		@Nullable WasmStoredFields stored = WasmStoredFields.of(entries, types);
		if (stored == null) {
			return module;
		}
		int bodies = entries.size();
		int imported = functionTypes.length - bodies;
		WasmFrameEnds.Context context = new WasmFrameEnds.Context(types, functionTypes, imported,
				WasmCodeModel.globalTypes(sections));
		@Nullable WasmBodyTree[] trees = new WasmBodyTree[bodies];
		@Nullable WasmBodyTree[] measured = new WasmBodyTree[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			@Nullable WasmBodyTree tree = WasmBodyRefusal.attempt(null, () -> {
				WasmBodyTree read = WasmBodyTree.of(entries.get(d), context.function(imported + d), types,
						functionTypes);
				measured[d] = read != null && read.measure() ? read : null;
				return read;
			});
			trees[d] = tree;
		});
		Module of = Module.of(context, stored, entries, boxer,
				WasmDeadEnds.never(measured, context, WasmParallel.threads()));
		byte[][] done = new byte[bodies][];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			done[d] = entry;
			@Nullable WasmBodyTree tree = trees[d];
			if (tree == null) {
				return;
			}
			@Nullable List<ValType> locals = new Body(of, tree, context.function(imported + d).params().size()).rewrite();
			if (locals != null) {
				byte[] out = tree.write(locals);
				if (out.length < entry.length) {
					done[d] = out;
				}
			}
		});
		boolean changed = false;
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, bodies);
		for (int d = 0; d < bodies; d++) {
			changed |= done[d] != entries.get(d);
			WasmSections.writeU(code, done[d].length);
			WasmSections.writeRaw(code, done[d]);
		}
		if (!changed) {
			return module;
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	// A packed field or element is an i32 on the stack.
	private static ValType unpacked(ValType storage) {
		return storage.isRef() || storage.code() >= ValType.V128.code() ? storage : ValType.I32;
	}

	private static ValType nullable(ValType type) {
		return type.isRef() ? new ValType(0x63, type.heap(), true) : type;
	}

	private static ValType nonNull(ValType type) {
		return type.isRef() ? new ValType(0x64, type.heap(), false) : type;
	}

	private static ValType reference(int heap, boolean nullable) {
		return new ValType(nullable ? 0x63 : 0x64, heap, nullable);
	}

	/**
	 * What the bodies are read with.
	 *
	 * @param effects what a call of each function that came back did besides computing
	 * its value
	 * @param thrown what one may have done that did not
	 * @param boxer the function that boxes a number, or -1
	 * @param box the type of the object it makes, or -1
	 * @param readers the width of the signed field each function reads a number of out of
	 * such an object, 0 for one that does not
	 */
	private record Module(TypeSection types, int[] functionTypes, List<GlobalType> globals, WasmStoredFields stored,
			int[] effects, int[] thrown, int boxer, int box, int[] readers) {

		static Module of(WasmFrameEnds.Context context, WasmStoredFields stored, List<byte[]> entries, int boxer,
				BitSet never) {
			TypeSection types = context.types();
			int[] functionTypes = context.functionTypes();
			int bodies = entries.size();
			int imported = context.imported();
			int[] effects = new int[functionTypes.length];
			Arrays.fill(effects, STORES);
			int[] thrown = effects.clone();
			int box = boxer < imported ? -1 : WasmValuesOnce.box(entries.get(boxer - imported), types);
			int[] readers = new int[functionTypes.length];
			for (int d = 0; box >= 0 && d < bodies; d++) {
				readers[imported + d] = WasmBoxedReads.width(entries.get(d), box);
			}
			Module of = new Module(types, functionTypes, context.globals(), stored, effects, thrown,
					box < 0 ? -1 : boxer, box, readers);
			Doing[] doings = new Doing[bodies];
			// Nothing is known of a body that is not read.
			WasmParallel.forEach(bodies, WasmParallel.threads(),
					d -> doings[d] = WasmBodyRefusal.attempt(new Doing(of, never), () -> {
						Doing doing = new Doing(of, never);
						doing.read(WasmCodeModel.decode(entries.get(d), types).code());
						effects[imported + d] = doing.back;
						thrown[imported + d] = doing.ever;
						return doing;
					}));
			for (boolean more = true; more;) {
				more = false;
				for (int d = 0; d < bodies; d++) {
					int back = effects[imported + d];
					int ever = thrown[imported + d];
					effects[imported + d] = most(most(back, doings[d].calls, effects), doings[d].tried, thrown);
					thrown[imported + d] = most(ever, doings[d].called, thrown);
					more |= back != effects[imported + d] || ever != thrown[imported + d];
				}
			}
			return of;
		}

		private static int most(int effect, Set<Integer> callees, int[] effects) {
			for (int callee : callees) {
				effect = Math.max(effect, effects[callee]);
			}
			return effect;
		}

		/** What an instruction does besides computing its value, a direct call aside. */
		int effect(Instr in) {
			return switch (in.op) {
				case Instruction.GET_GLOBAL -> this.globals.get((int) in.a).mutable() ? READS : COMPUTES;
				case Instruction.TABLE_GET, Instruction.CURRENT_MEMORY -> READS;
				case Instruction.SET_GLOBAL, Instruction.GROW_MEMORY, Instruction.CALL_REF, Instruction.CALL_INDIRECT,
						Instruction.RETURN_CALL_REF, Instruction.RETURN_CALL_INDIRECT ->
					STORES;
				// the saturating truncations, then what copies and fills the memory
				case Instruction.MISC_PREFIX -> in.sub <= 0x07 ? COMPUTES : STORES;
				case Instruction.SIMD_PREFIX -> in.sub == 0x00 ? READS : in.sub == 0x0B ? STORES : COMPUTES;
				case GC -> switch (in.sub) {
					case Instruction.STRUCT_NEW -> in.a == this.box ? COMPUTES : MAKES;
					// struct.new_default, array.new, .new_default and .new_fixed
					case Instruction.STRUCT_NEW_DEFAULT, 0x06, 0x07, 0x08 -> MAKES;
					case Instruction.STRUCT_GET, 0x03, 0x04 ->
						this.stored.stores((int) in.a, (int) in.b) ? READS : COMPUTES;
					case Instruction.ARRAY_GET, Instruction.ARRAY_GET_S, Instruction.ARRAY_GET_U ->
						this.types.types().get((int) in.a) instanceof ArrayType array && !array.elem().mutable()
								? COMPUTES : READS;
					case Instruction.STRUCT_SET, Instruction.ARRAY_SET, Instruction.ARRAY_FILL,
							Instruction.ARRAY_COPY ->
						STORES;
					default -> COMPUTES;
				};
				default -> in.op >= 0x28 && in.op <= 0x35 ? READS : in.op >= 0x36 && in.op <= 0x3E ? STORES : COMPUTES;
			};
		}

		FuncType function(int index) {
			return this.types.func(this.functionTypes[index]);
		}

		ValType field(int struct, int field) {
			return ((StructType) this.types.types().get(struct)).fields().get(field).storage();
		}

		ValType element(int array) {
			return ((ArrayType) this.types.types().get(array)).elem().storage();
		}

		/** Whether a value of the one type is one of the other. */
		boolean fits(ValType have, ValType want) {
			if (have.equals(want)) {
				return true;
			}
			if (!have.isRef() || !want.isRef() || have.nullable() && !want.nullable()) {
				return false;
			}
			if (have.heap() == want.heap()) {
				return true;
			}
			boolean struct = have.heap() == WasmCodeModel.HEAP_STRUCT
					|| have.heap() >= 0 && this.types.types().get(have.heap()) instanceof StructType;
			boolean array = have.heap() == WasmCodeModel.HEAP_ARRAY
					|| have.heap() >= 0 && this.types.types().get(have.heap()) instanceof ArrayType;
			return switch (want.heap()) {
				case WasmCodeModel.HEAP_EQ -> struct || array || have.heap() == WasmCodeModel.HEAP_I31;
				case WasmCodeModel.HEAP_STRUCT -> struct;
				case WasmCodeModel.HEAP_ARRAY -> array;
				default -> false;
			};
		}

	}

	/**
	 * What a body does besides computing its value, its direct calls aside: ever, and
	 * where it comes back. What stands in front of a throw, a trap or a call that does
	 * not come back ({@link WasmDeadEnds}) in one frame, with no branch between the two,
	 * it did not do where it came back, but for what may leave for the catch of a
	 * {@code try_table}.
	 */
	private static final class Doing {

		private final Module of;

		private final BitSet never;

		int ever = COMPUTES;

		int back = COMPUTES;

		/** The functions it calls. */
		final Set<Integer> called = new HashSet<>();

		/** Those it called where it came back. */
		final Set<Integer> calls = new HashSet<>();

		/** Those that may throw what it catches. */
		final Set<Integer> tried = new HashSet<>();

		Doing(Module of, BitSet never) {
			this.of = of;
			this.never = never;
		}

		void read(List<Instr> code) {
			// What has run of the frames that are open, the innermost first, since a
			// branch: a throw behind it is not where the body comes back.
			Deque<List<Instr>> open = new ArrayDeque<>();
			open.push(new ArrayList<>());
			// How many frames the outermost try_table around is in, 0 for none.
			int within = 0;
			for (Instr in : code) {
				this.ever = Math.max(this.ever, this.of.effect(in));
				if (calls(in)) {
					this.called.add((int) in.a);
				}
				List<Instr> run = open.element();
				if (in.isOpener()) {
					if (in.op == Instruction.TRY_TABLE && within == 0) {
						comesBack(open, false);
						within = open.size();
					}
					open.push(new ArrayList<>());
				}
				else if (in.op == Instruction.ELSE) {
					open.pop();
					open.element().addAll(run);
					open.push(new ArrayList<>());
				}
				else if (in.op == Instruction.END && open.size() > 1) {
					open.pop();
					open.element().addAll(run);
					within = within == open.size() ? 0 : within;
				}
				else if (in.op == Instruction.UNREACHABLE || in.op == Instruction.THROW
						|| in.op == Instruction.THROW_REF || within == 0 && calls(in) && this.never.get((int) in.a)) {
					run.clear();
				}
				else {
					run.add(in);
					if (within > 0 || in.op == Instruction.END || in.transfers() || in.isConditionalBranch()) {
						comesBack(open, within > 0);
					}
				}
			}
		}

		// Takes down what has run as what the body did where it comes back.
		private void comesBack(Deque<List<Instr>> open, boolean caught) {
			for (List<Instr> run : open) {
				for (Instr in : run) {
					this.back = Math.max(this.back, this.of.effect(in));
					if (calls(in)) {
						(caught ? this.tried : this.calls).add((int) in.a);
					}
				}
				run.clear();
			}
		}

		private static boolean calls(Instr in) {
			return in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL;
		}

	}

	/**
	 * What computes a value: an instruction (its opcode, the sub-opcode of a prefixed one
	 * in the low byte) and its immediates, the numbers of the values it takes, and of
	 * what last stored what it reads. Two alike compute one value.
	 */
	private record Computed(int op, long a, long b, List<Integer> of, List<Integer> state) {

		boolean is(int instruction) {
			return this.op == instruction << 8;
		}

		boolean isGc(int sub) {
			return this.op == (GC << 8 | sub);
		}

	}

	/**
	 * A place whose stores change what a read of it answers: a global by its index, a
	 * field or an element by what is stored there and its index, {@link #ANY} for an
	 * element at an index not known here, which every store of one changes, and
	 * {@link #SOME} for what a store at such an index does to all of them.
	 */
	private record Place(int instruction, int stores, int at) {

		static final int ANY = -1;

		static final int SOME = -2;

	}

	/** What the locals, the globals and the objects hold at a point of a path. */
	private static final class State {

		/** The number of the value each local holds. */
		final int[] locals;

		/** What last stored to each place since what may have stored to all of them. */
		final Map<Place, Integer> stored;

		int storedAll;

		/** What stored last, whatever it stored to. */
		int storedLast;

		State(int[] locals, Map<Place, Integer> stored, int storedAll, int storedLast) {
			this.locals = locals;
			this.stored = stored;
			this.storedAll = storedAll;
			this.storedLast = storedLast;
		}

		State copy() {
			return new State(this.locals.clone(), new HashMap<>(this.stored), this.storedAll, this.storedLast);
		}

		int stored(Place place) {
			return this.stored.getOrDefault(place, 0);
		}

		/** Something may have stored to every place. */
		void storesAll(int number) {
			this.stored.clear();
			this.storedAll = number;
			this.storedLast = number;
		}

	}

	/** Where a value is computed: what may keep it in a local for the ones behind it. */
	private static final class Site {

		/** The last of the instructions that compute it. */
		final Node last;

		final ValType type;

		/** The types the instructions that take the value want it of. */
		final List<ValType> wanted;

		/** How many of the instructions computing it again name this one. */
		int uses;

		Site(Node last, ValType type, List<ValType> wanted) {
			this.last = last;
			this.type = type;
			this.wanted = wanted;
		}

	}

	/** The instructions of a list that compute a value that is there already. */
	private static final class Again {

		final List<Node> nodes;

		final int value;

		/** Their bytes. */
		final int size;

		/** The locals that hold the value there. */
		final int[] held;

		/** One of which ran last on every path to them; null for none. */
		final @Nullable Set<Site> sites;

		final List<ValType> wanted;

		/** Whether they stay though others computed the value. */
		boolean stays;

		Again(List<Node> nodes, int value, int[] held, @Nullable Set<Site> sites, List<ValType> wanted) {
			this.nodes = nodes;
			this.value = value;
			this.size = WasmBodyTree.size(nodes);
			this.held = held;
			this.sites = sites;
			this.wanted = wanted;
		}

	}

	/** A value on the operand stack. */
	private static final class Operand {

		final int value;

		/**
		 * The instructions of the list that compute it and nothing else, the first and
		 * the last; the first is -1 where they do not stand together.
		 */
		final int from;

		final int to;

		final ValType type;

		/** Whether none of them traps or leaves here. */
		final boolean sure;

		/** The types the instructions that take it want it of. */
		final List<ValType> wanted = new ArrayList<>(1);

		Operand(int value, int from, int to, ValType type, boolean sure) {
			this.value = value;
			this.from = from;
			this.to = to;
			this.type = type;
			this.sure = sure;
		}

		/** One whose instructions do not stand together, or do more than compute it. */
		static Operand of(int value, ValType type) {
			return new Operand(value, -1, -1, type, false);
		}

		void goesTo(ValType type) {
			this.wanted.add(type);
		}

	}

	/** What the paths that left a frame so far agree on. */
	private static final class Left {

		final State state;

		/** The numbers of the frame's results. */
		final int[] results;

		/** The sites of what they computed inside it. */
		final Map<Integer, Set<Site>> computed = new LinkedHashMap<>();

		Left(State state, int[] results) {
			this.state = state;
			this.results = results;
		}

	}

	/** One body. */
	private static final class Body {

		/**
		 * In what a frame is told by, no byte: in front of a value, and behind an arm.
		 */
		private static final int VALUE = 0x100;

		private static final int END_OF_ARM = 0x101;

		/** How long what a frame is told by is at most. */
		private static final int LONGEST = 0x100;

		private final Module module;

		private final WasmBodyTree tree;

		private final int params;

		private final Map<Computed, Integer> numbers = new HashMap<>();

		/** What computes each value, by its number. */
		private final List<Computed> values = new ArrayList<>();

		/**
		 * The locals the instructions of a frame assign, those of the frames in it too.
		 */
		private final Map<Frame, BitSet> assigned = new IdentityHashMap<>();

		/** The frames one of whose instructions stores. */
		private final Set<Frame> storing = Collections.newSetFromMap(new IdentityHashMap<>());

		/** What holds where the walk stands. */
		private State now;

		/**
		 * The sites of what has been computed, by its number: one of each ran last on
		 * every path to where the walk stands.
		 */
		private final Map<Integer, Set<Site>> computed = new HashMap<>();

		/** Its numbers in the order they came. */
		private final List<Integer> order = new ArrayList<>();

		/** How many of them there were where a frame the walk is in begins. */
		private final Map<Frame, Integer> before = new IdentityHashMap<>();

		private final Map<Frame, Left> left = new IdentityHashMap<>();

		/** What is computed again, in the order found. */
		private final List<Again> again = new ArrayList<>();

		Body(Module module, WasmBodyTree tree, int params) {
			this.module = module;
			this.tree = tree;
			this.params = params;
			int[] locals = new int[tree.locals.size()];
			Map<ValType, Integer> zeros = new HashMap<>();
			// What each number of a State starts from: number 0, which nothing computes.
			own();
			for (int l = 0; l < locals.length; l++) {
				locals[l] = l < params ? own() : zeros.computeIfAbsent(tree.locals.get(l), type -> own());
			}
			this.now = new State(locals, new HashMap<>(), 0, 0);
		}

		// The locals the body declares with the new ones behind them, or null where
		// nothing is computed once.
		@Nullable List<ValType> rewrite() {
			survey(this.tree.root, this.module.effects);
			List<Operand> stack = new ArrayList<>();
			if (walk(this.tree.root.body, stack)) {
				ends(this.tree.root, stack);
			}
			return this.again.isEmpty() ? null : choose();
		}

		// What a call that throws did is seen where a try_table around it catches.
		private BitSet survey(Frame frame, int[] around) {
			int[] effects = frame.landings.length > 0 ? this.module.thrown : around;
			BitSet set = new BitSet();
			for (List<Node> arm : frame.arms()) {
				for (Node node : arm) {
					if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
						set.set((int) node.in.a);
					}
					boolean stores = node.is(Instruction.CALL) ? effects[(int) node.in.a] == STORES
							: node.frame == null && this.module.effect(node.in) == STORES;
					if (node.frame != null) {
						set.or(survey(node.frame, effects));
						stores = this.storing.contains(node.frame);
					}
					if (stores) {
						this.storing.add(frame);
					}
				}
			}
			this.assigned.put(frame, set);
			return set;
		}

		private int number(Computed value) {
			return this.numbers.computeIfAbsent(value, v -> {
				this.values.add(v);
				return this.values.size() - 1;
			});
		}

		// The number of a value nothing tells.
		private int own() {
			return number(new Computed(OWN, this.values.size(), 0, List.of(), List.of()));
		}

		// Walks an arm, the operand stack beginning with what the frame takes: whether a
		// path reaches its end, the stack then holding what it leaves.
		private boolean walk(List<Node> nodes, List<Operand> stack) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (!(node.frame != null ? enter(nodes, i, node.frame, stack) : step(nodes, i, node, stack))) {
					return false;
				}
			}
			return true;
		}

		// The last `count` operands, off the stack.
		private static List<Operand> take(List<Operand> stack, int count) {
			List<Operand> last = stack.subList(stack.size() - count, stack.size());
			List<Operand> taken = List.copyOf(last);
			last.clear();
			return taken;
		}

		// Where the instructions begin that compute the operands and the one at `at`
		// taking them, or -1 where they do not stand together.
		private static int start(List<Operand> taken, int at) {
			int from = at;
			for (int k = taken.size() - 1; k >= 0; k--) {
				Operand operand = taken.get(k);
				if (operand.from < 0 || operand.to != from - 1) {
					return -1;
				}
				from = operand.from;
			}
			return from;
		}

		private static List<Integer> numbers(List<Operand> operands) {
			return operands.stream().map(operand -> operand.value).toList();
		}

		// Whether the value has been computed on every path to here: what computed it did
		// not trap, and would not again.
		private boolean there(int value) {
			if (this.computed.containsKey(value)) {
				return true;
			}
			for (int held : this.now.locals) {
				if (held == value) {
					return true;
				}
			}
			return false;
		}

		// The locals that hold the value here. A declared one that is never null is not
		// told: behind the end of the block that assigns it, it cannot be read.
		private int[] held(int value) {
			int[] held = new int[0];
			for (int l = 0; l < this.now.locals.length; l++) {
				if (this.now.locals[l] == value && (l < this.params || !this.tree.locals.get(l).isRef()
						|| this.tree.locals.get(l).nullable())) {
					held = Arrays.copyOf(held, held.length + 1);
					held[held.length - 1] = l;
				}
			}
			return held;
		}

		private static boolean sure(List<Operand> operands) {
			return operands.stream().allMatch(operand -> operand.sure);
		}

		// Pushes what the instructions of a list up to `at` compute of what is taken.
		// `goes`: whether they may go where the value is there. `safe`: whether the last
		// does not trap nor leave for all that is told of what it takes.
		private void push(List<Node> nodes, int at, List<Operand> taken, int value, ValType type, boolean goes,
				boolean safe, List<Operand> stack) {
			Operand operand = new Operand(value, start(taken, at), at, type, sure(taken) && (safe || there(value)));
			if (goes) {
				again(nodes, operand);
			}
			computes(nodes.get(at), operand);
			stack.add(operand);
		}

		// Takes down the instructions that compute what is there.
		private void again(List<Node> nodes, Operand operand) {
			if (operand.from < 0 || !operand.sure) {
				return;
			}
			int[] held = held(operand.value);
			@Nullable Set<Site> sites = this.computed.get(operand.value);
			if (sites != null || held.length > 0) {
				this.again.add(new Again(List.copyOf(nodes.subList(operand.from, operand.to + 1)), operand.value, held,
						sites, operand.wanted));
			}
		}

		// From here on the value is there.
		private void computes(Node last, Operand operand) {
			tell(operand.value, Set.of(new Site(last, operand.type, operand.wanted)));
		}

		private void tell(int value, Set<Site> sites) {
			if (this.computed.putIfAbsent(value, sites) == null) {
				this.order.add(value);
			}
		}

		// Walks one instruction that opens no frame: whether a path goes on behind it.
		private boolean step(List<Node> nodes, int i, Node node, List<Operand> stack) {
			Instr in = node.in;
			int local = (int) in.a;
			switch (in.op) {
				case Instruction.NOP -> {
				}
				case Instruction.GET_LOCAL ->
					stack.add(new Operand(this.now.locals[local], i, i, this.tree.locals.get(local), true));
				case Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> {
					Operand value = take(stack, 1).get(0);
					value.goesTo(this.tree.locals.get(local));
					this.now.locals[local] = value.value;
					if (in.op == Instruction.TEE_LOCAL) {
						stack.add(Operand.of(value.value, this.tree.locals.get(local)));
					}
				}
				case Instruction.DROP -> take(stack, 1);
				case Instruction.CALL -> call(nodes, i, (int) in.a, stack);
				default -> {
					if (node.targets.length > 0) {
						return branch(nodes, i, node, stack);
					}
					if (node.transfers()) {
						stack.forEach(operand -> operand.goesTo(operand.type));
						return false;
					}
					compute(nodes, i, node, stack);
				}
			}
			return true;
		}

		private void call(List<Node> nodes, int i, int callee, List<Operand> stack) {
			FuncType type = this.module.function(callee);
			List<Operand> taken = take(stack, type.params().size());
			for (int k = 0; k < taken.size(); k++) {
				taken.get(k).goesTo(type.params().get(k));
			}
			int effect = this.module.effects[callee];
			if (effect == STORES) {
				this.now.storesAll(own());
			}
			if (type.results().size() != 1) {
				type.results().forEach(result -> stack.add(Operand.of(own(), result)));
				return;
			}
			int value = callee == this.module.boxer ? box(taken.get(0).value)
					: effect > READS ? own() : number(new Computed(Instruction.CALL << 8, callee, 0, numbers(taken),
							effect == READS ? List.of(this.now.storedLast) : List.of()));
			push(nodes, i, taken, value, type.results().get(0), effect <= READS, callee == this.module.boxer, stack);
		}

		private void compute(List<Node> nodes, int i, Node node, List<Operand> stack) {
			Instr in = node.in;
			int[] effect = Objects
				.requireNonNull(WasmStackHeights.effect(in, this.module.types, this.module.functionTypes));
			List<Operand> taken = take(stack, effect[0]);
			for (int k = 0; k < taken.size(); k++) {
				@Nullable ValType wanted = wanted(in, k, taken.get(k));
				if (wanted != null) {
					taken.get(k).goesTo(wanted);
				}
			}
			int does = this.module.effect(in);
			if (does == STORES) {
				store(in, taken);
			}
			if (effect[1] == 1) {
				int value = does > READS ? own() : value(node, taken);
				push(nodes, i, taken, value, type(in, taken), pays(in) && does <= READS, safe(node, taken), stack);
				return;
			}
			for (int k = 0; k < effect[1]; k++) {
				// What a call_ref or a call_indirect answers.
				stack.add(Operand.of(own(), this.module.types.func((int) in.a).results().get(k)));
			}
		}

		// Whether an instruction's value is worth a local where it is computed again: a
		// number, or what an object holds. A global read again and what a test for one
		// object or for null answers are not: what the passes behind this one and the
		// outlined runs find in them is more.
		private static boolean pays(Instr in) {
			return in.op == GC || in.op >= Instruction.I32_CONST && in.op <= Instruction.F64_CONST
					|| in.op >= 0x45 && in.op <= 0xC4;
		}

		// Whether an instruction does not trap whatever it takes, of the types it takes.
		private static boolean safe(Node node, List<Operand> taken) {
			return node.computes() || node.is(GC) && switch (node.in.sub) {
				case Instruction.REF_CAST -> taken.get(0).type.equals(reference((int) node.in.a, false));
				case Instruction.STRUCT_GET, 0x03, 0x04, Instruction.ARRAY_LEN, Instruction.I31_GET_S,
						Instruction.I31_GET_U ->
					taken.get(0).type.isRef() && !taken.get(0).type.nullable();
				default -> false;
			};
		}

		// The type an instruction wants its operand `k` of, null for any reference.
		private @Nullable ValType wanted(Instr in, int k, Operand operand) {
			if (in.op == Instruction.REF_EQ) {
				return EQREF;
			}
			if (in.op == Instruction.REF_IS_NULL) {
				return null;
			}
			if (in.op == Instruction.SET_GLOBAL) {
				return this.module.globals.get((int) in.a).type();
			}
			if (in.op != GC) {
				return operand.type;
			}
			return switch (in.sub) {
				case Instruction.STRUCT_NEW -> unpacked(this.module.field((int) in.a, k));
				case Instruction.STRUCT_GET, 0x03, 0x04 -> reference((int) in.a, true);
				case Instruction.STRUCT_SET ->
					k == 0 ? reference((int) in.a, true) : unpacked(this.module.field((int) in.a, (int) in.b));
				case Instruction.ARRAY_GET, Instruction.ARRAY_GET_S, Instruction.ARRAY_GET_U ->
					k == 0 ? reference((int) in.a, true) : ValType.I32;
				case Instruction.ARRAY_SET, Instruction.ARRAY_FILL -> k == 0 ? reference((int) in.a, true)
						: k == 2 ? unpacked(this.module.element((int) in.a)) : ValType.I32;
				case Instruction.ARRAY_COPY ->
					k == 0 ? reference((int) in.a, true) : k == 2 ? reference((int) in.b, true) : ValType.I32;
				case Instruction.ARRAY_LEN -> reference(WasmCodeModel.HEAP_ARRAY, true);
				case Instruction.REF_TEST, 0x15, Instruction.REF_CAST, Instruction.REF_CAST_NULL -> null;
				case Instruction.I31_GET_S, Instruction.I31_GET_U -> reference(WasmCodeModel.HEAP_I31, true);
				default -> operand.type;
			};
		}

		// The type of what an instruction leaves.
		private ValType type(Instr in, List<Operand> taken) {
			if (in.op >= 0x45 && in.op <= 0xC4) {
				return numeric(in.op);
			}
			return switch (in.op) {
				case Instruction.GET_GLOBAL -> this.module.globals.get((int) in.a).type();
				case Instruction.I64_CONST -> ValType.I64;
				case Instruction.F32_CONST -> ValType.F32;
				case Instruction.F64_CONST -> ValType.F64;
				case Instruction.REF_NULL -> reference((int) in.a, true);
				case Instruction.SELECT -> taken.get(0).type;
				case Instruction.CALL_REF, Instruction.CALL_INDIRECT ->
					this.module.types.func((int) in.a).results().get(0);
				case GC -> switch (in.sub) {
					case Instruction.STRUCT_NEW, Instruction.STRUCT_NEW_DEFAULT, 0x06, 0x07, 0x08,
							Instruction.REF_CAST ->
						reference((int) in.a, false);
					case Instruction.STRUCT_GET, 0x03, 0x04 -> unpacked(this.module.field((int) in.a, (int) in.b));
					case Instruction.ARRAY_GET, Instruction.ARRAY_GET_S, Instruction.ARRAY_GET_U ->
						unpacked(this.module.element((int) in.a));
					case Instruction.REF_CAST_NULL -> reference((int) in.a, true);
					case Instruction.I31_REF_NEW -> reference(WasmCodeModel.HEAP_I31, false);
					default -> ValType.I32;
				};
				// i64.load, f32.load, f64.load and i64.load8_s to i64.load32_u
				case 0x29, 0x30, 0x31, 0x32, 0x33, 0x34, 0x35 -> ValType.I64;
				case 0x2A -> ValType.F32;
				case 0x2B -> ValType.F64;
				case Instruction.REF_FUNC -> reference(this.module.functionTypes[(int) in.a], false);
				case Instruction.SIMD_PREFIX, Instruction.MISC_PREFIX, Instruction.TABLE_GET -> UNKNOWN;
				default -> ValType.I32;
			};
		}

		private static ValType numeric(int op) {
			if (op <= 0x78 || op >= 0xA7 && op <= 0xAB || op == 0xBC || op == 0xC0 || op == 0xC1) {
				return ValType.I32;
			}
			if (op <= 0x8A || op >= 0xAC && op <= 0xB1 || op == 0xBD || op >= 0xC2) {
				return ValType.I64;
			}
			return op <= 0x98 || op >= 0xB2 && op <= 0xB6 || op == 0xBE ? ValType.F32 : ValType.F64;
		}

		// The number of what an instruction makes of its operands.
		private int value(Node node, List<Operand> taken) {
			Instr in = node.in;
			List<Integer> of = numbers(taken);
			int op = in.op << 8 | Math.max(in.sub, 0);
			switch (in.op) {
				case Instruction.I32_CONST, Instruction.REF_NULL, Instruction.REF_FUNC -> {
					return number(new Computed(op, in.a, 0, of, List.of()));
				}
				case Instruction.I64_CONST, Instruction.F32_CONST, Instruction.F64_CONST -> {
					byte[] bytes = node.bytes();
					return number(new Computed(op, bits(bytes, 1), bits(bytes, 1 + Long.BYTES), of, List.of()));
				}
				case Instruction.GET_GLOBAL -> {
					return number(new Computed(op, in.a, 0, of, state(in, of)));
				}
				case Instruction.I32_WRAP_I64 -> {
					Computed extended = this.values.get(of.get(0));
					if (extended.is(Instruction.I64_EXTEND_S_I32) || extended.is(Instruction.I64_EXTEND_U_I32)) {
						return extended.of.get(0);
					}
				}
				case GC -> {
					if (in.sub == Instruction.REF_CAST && taken.get(0).type.equals(reference((int) in.a, false))) {
						return of.get(0);
					}
					if (in.sub == Instruction.I31_REF_NEW && this.values.get(of.get(0)) instanceof Computed read
							&& read.isGc(Instruction.I31_GET_S)) {
						return read.of.get(0);
					}
					return number(new Computed(op, in.a, in.b, of, state(in, of)));
				}
				default -> {
				}
			}
			boolean computes = in.op >= 0x45 && in.op <= 0xC4 || in.op == Instruction.REF_EQ
					|| in.op == Instruction.REF_IS_NULL;
			return computes ? number(new Computed(op, 0, 0, of, List.of())) : own();
		}

		// Up to eight bytes, as one number.
		private static long bits(byte[] bytes, int from) {
			long bits = 0;
			for (int k = from; k < Math.min(from + Long.BYTES, bytes.length); k++) {
				bits = bits << 8 | bytes[k] & 0xFF;
			}
			return bits;
		}

		// What last stored what an instruction reads.
		private List<Integer> state(Instr in, List<Integer> of) {
			if (this.module.effect(in) != READS) {
				return List.of();
			}
			if (in.op == Instruction.GET_GLOBAL) {
				return List.of(this.now.storedAll, this.now.stored(global(in)));
			}
			if (in.sub < Instruction.ARRAY_GET) {
				return List.of(this.now.storedAll, this.now.stored(field(in)));
			}
			int index = index(of.get(1));
			return index < 0 ? List.of(this.now.storedAll, this.now.stored(element(in, Place.ANY))) : List
				.of(this.now.storedAll, this.now.stored(element(in, Place.SOME)), this.now.stored(element(in, index)));
		}

		private static Place global(Instr in) {
			return new Place(Instruction.GET_GLOBAL, 0, (int) in.a);
		}

		private Place field(Instr in) {
			return new Place(Instruction.STRUCT_GET, kind(this.module.field((int) in.a, (int) in.b)), (int) in.b);
		}

		private Place element(Instr in, int index) {
			return new Place(Instruction.ARRAY_GET, kind(this.module.element((int) in.a)), index);
		}

		// Objects of two types may be the same where what is stored in them is of one
		// type: told by that, any reference as one.
		private static int kind(ValType storage) {
			return storage.isRef() ? EQREF.code() : storage.code();
		}

		// The constant a value is, or -1.
		private int index(int value) {
			Computed of = this.values.get(value);
			return of.is(Instruction.I32_CONST) && of.a >= 0 ? (int) of.a : -1;
		}

		// Stores what an instruction does: a read of the same place behind it answers
		// what was stored.
		private void store(Instr in, List<Operand> taken) {
			int stores = own();
			this.now.storedLast = stores;
			List<Integer> of = numbers(taken);
			if (in.op == Instruction.SET_GLOBAL) {
				this.now.stored.put(global(in), stores);
				this.numbers.put(new Computed(Instruction.GET_GLOBAL << 8, in.a, 0, List.of(),
						List.of(this.now.storedAll, stores)), of.get(0));
			}
			else if (in.op == GC && in.sub == Instruction.STRUCT_SET) {
				this.now.stored.put(field(in), stores);
				if (whole(this.module.field((int) in.a, (int) in.b))) {
					this.numbers.put(new Computed(GC << 8 | Instruction.STRUCT_GET, in.a, in.b, List.of(of.get(0)),
							List.of(this.now.storedAll, stores)), of.get(1));
				}
			}
			else if (in.op == GC) {
				int index = in.sub == Instruction.ARRAY_SET ? index(of.get(1)) : -1;
				this.now.stored.put(element(in, Place.ANY), stores);
				this.now.stored.put(element(in, index < 0 ? Place.SOME : index), stores);
				if (in.sub == Instruction.ARRAY_SET && whole(this.module.element((int) in.a))) {
					Instr get = new Instr(GC, Instruction.ARRAY_GET, 0);
					get.a = in.a;
					this.numbers.put(
							new Computed(GC << 8 | Instruction.ARRAY_GET, in.a, 0, of.subList(0, 2), state(get, of)),
							of.get(2));
				}
			}
			else {
				this.now.storesAll(stores);
			}
		}

		// Whether what is stored is what a read answers, not cut to a byte or two.
		private static boolean whole(ValType storage) {
			return unpacked(storage).equals(storage);
		}

		// The box of a number: what it was read of, where it was.
		private int box(int number) {
			Computed of = this.values.get(number);
			if (of.op == UNBOX) {
				return of.of.get(0);
			}
			if (of.is(Instruction.I64_EXTEND_S_I32) && this.values.get(of.of.get(0)) instanceof Computed i31
					&& i31.isGc(Instruction.I31_GET_S) && this.values.get(i31.of.get(0)) instanceof Computed cast
					&& cast.isGc(Instruction.REF_CAST)) {
				return cast.of.get(0);
			}
			return number(new Computed(BOX, 0, 0, List.of(number), List.of()));
		}

		// The number in a box: what was boxed, where it was. One read as an i31 answers
		// for one read as either, not the other way about: that one would trap.
		private int unbox(int box) {
			Computed of = this.values.get(box);
			if (of.op == BOX) {
				return of.of.get(0);
			}
			@Nullable Integer number = box;
			for (Computed read : List.of(
					new Computed(GC << 8 | Instruction.REF_CAST, WasmCodeModel.HEAP_I31, 0, List.of(), List.of()),
					new Computed(GC << 8 | Instruction.I31_GET_S, 0, 0, List.of(), List.of()),
					new Computed(Instruction.I64_EXTEND_S_I32 << 8, 0, 0, List.of(), List.of()))) {
				number = number == null ? null
						: this.numbers.get(new Computed(read.op, read.a, 0, List.of(number), List.of()));
			}
			return number != null && there(number) ? number
					: number(new Computed(UNBOX, 0, 0, List.of(box), List.of()));
		}

		// Whether a read of the number in a box neither traps nor leaves: the box is an
		// i31, or the number is within the signed field of the width.
		private boolean reads(int box, int width) {
			Computed of = this.values.get(box);
			if (of.isGc(Instruction.I31_REF_NEW) || of.op == BOX && within(this.values.get(of.of.get(0)), width)) {
				return true;
			}
			@Nullable Integer i31 = this.numbers
				.get(new Computed(GC << 8 | Instruction.REF_CAST, WasmCodeModel.HEAP_I31, 0, List.of(box), List.of()));
			if (i31 != null && there(i31)) {
				return true;
			}
			for (int within = Byte.SIZE; within <= width; within <<= 1) {
				@Nullable Integer read = this.numbers.get(checked(box, within));
				if (read != null && there(read)) {
					return true;
				}
			}
			return false;
		}

		private static Computed checked(int box, int width) {
			return new Computed(CHECKED, width, 0, List.of(box), List.of());
		}

		private static boolean within(Computed number, int width) {
			return width == Long.SIZE
					|| width == Integer.SIZE
							&& (number.is(Instruction.I64_EXTEND_S_I32) || number.is(Instruction.I64_EXTEND32_S))
					|| width >= Short.SIZE && number.is(Instruction.I64_EXTEND16_S)
					|| number.is(Instruction.I64_EXTEND8_S);
		}

		// Walks a branch: whether a path goes on behind it.
		private boolean branch(List<Node> nodes, int i, Node node, List<Operand> stack) {
			Instr in = node.in;
			@Nullable CastBranch cast = in.cast;
			if (cast != null) {
				Operand value = take(stack, 1).get(0);
				value.goesTo(reference(cast.from(), cast.fromNullable()));
				boolean fails = in.sub == Instruction.BR_ON_CAST_FAIL;
				ValType from = reference(cast.from(), cast.fromNullable());
				ValType to = reference(cast.to(), cast.toNullable());
				stack.add(Operand.of(value.value, fails ? from : to));
				leave(node.targets[0], stack);
				take(stack, 1);
				if (fails) {
					boolean is = value.type.equals(to);
					int number = is ? value.value
							: number(new Computed(
									GC << 8 | (cast.toNullable() ? Instruction.REF_CAST_NULL : Instruction.REF_CAST),
									cast.to(), 0, List.of(value.value), List.of()));
					push(nodes, i, List.of(value), number, to, true, is, stack);
				}
				else {
					stack.add(Operand.of(value.value, from));
				}
				return true;
			}
			if (in.op == Instruction.BR_ON_NULL) {
				Operand value = take(stack, 1).get(0);
				value.goesTo(nullable(value.type));
				leave(node.targets[0], stack);
				stack.add(Operand.of(value.value, nonNull(value.type)));
				return true;
			}
			if (in.op == Instruction.BR_ON_NON_NULL) {
				Operand value = take(stack, 1).get(0);
				value.goesTo(nullable(value.type));
				stack.add(Operand.of(value.value, nonNull(value.type)));
				leave(node.targets[0], stack);
				take(stack, 1);
				return true;
			}
			if (in.op == Instruction.BR_IF || in.op == Instruction.BR_TABLE) {
				take(stack, 1);
			}
			for (Frame target : node.targets) {
				leave(target, stack);
			}
			return in.op == Instruction.BR_IF;
		}

		// Leaves for a frame with the operands it takes: what has been computed in it on
		// the way here, what holds here, and what holds and was computed on every way
		// before.
		private void leave(Frame target, List<Operand> stack) {
			List<ValType> carries = target.carries();
			int[] results = new int[carries.size()];
			for (int k = 0; k < results.length; k++) {
				Operand operand = stack.get(stack.size() - results.length + k);
				operand.goesTo(carries.get(k));
				results[k] = operand.value;
			}
			leave(target, results);
		}

		private void leave(Frame target, int[] results) {
			if (target.op == Instruction.LOOP || target == this.tree.root) {
				// A loop takes the branch at its start, where it asks again.
				return;
			}
			@Nullable Left ways = this.left.get(target);
			if (ways == null) {
				Left way = new Left(this.now.copy(), results);
				this.left.put(target, way);
				for (int value : this.order.subList(Objects.requireNonNull(this.before.get(target)),
						this.order.size())) {
					way.computed.put(value, Objects.requireNonNull(this.computed.get(value)));
				}
				return;
			}
			ways.computed.keySet().retainAll(this.computed.keySet());
			ways.computed.replaceAll((value, sites) -> {
				Set<Site> here = Objects.requireNonNull(this.computed.get(value));
				if (here.equals(sites)) {
					return sites;
				}
				Set<Site> either = new LinkedHashSet<>(sites);
				either.addAll(here);
				return either;
			});
			// Two values that differ on two ways are one behind them, of its own: the
			// same for every local that holds the two.
			Map<List<Integer>, Integer> either = new HashMap<>();
			merge(ways.results, results, either);
			merge(ways.state.locals, this.now.locals, either);
			if (ways.state.storedLast != this.now.storedLast) {
				ways.state.storedLast = own();
			}
			if (ways.state.storedAll != this.now.storedAll) {
				ways.state.stored.clear();
				ways.state.storedAll = own();
				return;
			}
			this.now.stored.keySet().forEach(place -> ways.state.stored.putIfAbsent(place, 0));
			ways.state.stored
				.replaceAll((place, stored) -> stored == this.now.stored(place) ? stored : Integer.valueOf(own()));
		}

		private void merge(int[] values, int[] others, Map<List<Integer>, Integer> either) {
			for (int k = 0; k < values.length; k++) {
				if (values[k] != others[k]) {
					values[k] = either.computeIfAbsent(List.of(values[k], others[k]), of -> own());
				}
			}
		}

		// Walks a frame: whether a path goes on behind it.
		private boolean enter(List<Node> nodes, int i, Frame frame, List<Operand> stack) {
			int params = frame.params.size();
			List<Operand> taken = take(stack, params + (frame.op == Instruction.IF ? 1 : 0));
			List<Operand> inside = new ArrayList<>();
			for (int k = 0; k < params; k++) {
				taken.get(k).goesTo(frame.params.get(k));
				inside.add(Operand.of(taken.get(k).value, frame.params.get(k)));
			}
			// Whether what it boxes or unboxes is there is asked in front of it: what is
			// in it computes the same.
			int width = unboxes(frame);
			@Nullable Operand converts = width > 0 ? unbox(i, taken, width) : boxes(i, frame, taken);
			if (converts != null) {
				again(nodes, converts);
			}
			@Nullable Computed whole = converts == null && frame.results.size() == 1 ? whole(nodes.get(i), taken) : null;
			int @Nullable [] results = inside(frame, inside);
			if (results == null) {
				return false;
			}
			if (whole != null && this.values.get(results[0]).op == OWN) {
				int value = number(whole);
				converts = new Operand(value, start(taken, i), i, frame.results.get(0), sure(taken) && there(value));
				again(nodes, converts);
			}
			if (width > 0) {
				tell(number(checked(taken.get(0).value, width)), Set.of());
			}
			for (int k = 0; k < results.length; k++) {
				Operand result = converts != null ? converts : Operand.of(results[k], frame.results.get(k));
				if (results.length == 1) {
					computes(nodes.get(i), result);
				}
				stack.add(result);
			}
			return true;
		}

		// What a frame that only computes a value computes it of: its instructions and
		// the values they take. Null for one that assigns a local, makes an object or
		// stores, branches out of it or turns, and for a long one.
		private @Nullable Computed whole(Node node, List<Operand> taken) {
			List<Integer> of = new ArrayList<>(numbers(taken));
			int does = whole(node, of, Collections.newSetFromMap(new IdentityHashMap<>()));
			return does > READS ? null
					: new Computed(FRAME, does == READS ? this.now.storedLast : 0, taken.size(), of, List.of());
		}

		private int whole(Node node, List<Integer> of, Set<Frame> within) {
			Frame frame = Objects.requireNonNull(node.frame);
			if (frame.op == Instruction.LOOP || frame.landings.length > 0) {
				return STORES;
			}
			within.add(frame);
			told(node, of);
			int does = COMPUTES;
			for (List<Node> arm : frame.arms()) {
				for (Node in : arm) {
					does = Math.max(does, in.frame != null ? whole(in, of, within) : does(in, of, within));
					if (does > READS || of.size() > LONGEST) {
						return STORES;
					}
				}
				of.add(END_OF_ARM);
			}
			return does;
		}

		private int does(Node node, List<Integer> of, Set<Frame> within) {
			if (node.is(Instruction.GET_LOCAL)) {
				of.add(VALUE);
				of.add(this.now.locals[(int) node.in.a]);
				return COMPUTES;
			}
			if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL) || node.is(Instruction.RETURN_CALL)
					|| !within.containsAll(Arrays.asList(node.targets))) {
				return STORES;
			}
			told(node, of);
			return node.is(Instruction.CALL) ? this.module.effects[(int) node.in.a] : this.module.effect(node.in);
		}

		private static void told(Node node, List<Integer> of) {
			for (byte b : node.bytes()) {
				of.add((int) b);
			}
		}

		// The number a frame reads out of a box, within the signed field of the width.
		private Operand unbox(int i, List<Operand> taken, int width) {
			int box = taken.get(0).value;
			return new Operand(unbox(box), start(taken, i), i, ValType.I64, sure(taken) && reads(box, width));
		}

		// The box a frame makes of a number a local holds, or null for any other frame.
		private @Nullable Operand boxes(int i, Frame frame, List<Operand> taken) {
			int number = boxed(frame);
			return number >= 0 && inRange(this.values.get(taken.get(0).value), number)
					? new Operand(box(number), start(taken, i), i, EQREF, sure(taken)) : null;
		}

		// Walks what is in a frame that begins with `inside` on the stack: the numbers of
		// its results, null where no path goes on behind it.
		private int @Nullable [] inside(Frame frame, List<Operand> inside) {
			BitSet assigns = Objects.requireNonNull(this.assigned.get(frame));
			this.before.put(frame, this.order.size());
			if (frame.landings.length > 0) {
				// An exception leaves from anywhere in the body: with what was computed
				// in front of it, and what the body assigns and stores not known.
				State here = this.now;
				this.now = here.copy();
				unsettle(frame, assigns);
				for (Frame landing : frame.landings) {
					leave(landing, landing.carries().stream().mapToInt(type -> own()).toArray());
				}
				this.now = here;
			}
			if (frame.op == Instruction.LOOP) {
				unsettle(frame, assigns);
				List<Operand> turn = new ArrayList<>();
				inside.forEach(operand -> turn.add(Operand.of(own(), operand.type)));
				if (!walk(frame.body, turn)) {
					return null;
				}
				return ends(frame, turn);
			}
			State here = frame.op == Instruction.IF ? this.now.copy() : this.now;
			arm(frame, frame.body, inside);
			if (frame.op == Instruction.IF) {
				this.now = here;
				arm(frame, frame.other == null ? List.of() : frame.other, inside);
			}
			@Nullable Left behind = this.left.remove(frame);
			if (behind == null) {
				return null;
			}
			this.now = behind.state;
			behind.computed.forEach((value, sites) -> {
				this.computed.put(value, sites);
				this.order.add(value);
			});
			return behind.results;
		}

		// What the instructions of a frame assign and store may be anything.
		private void unsettle(Frame frame, BitSet assigns) {
			assigns.stream().forEach(l -> this.now.locals[l] = own());
			if (this.storing.contains(frame)) {
				this.now.storesAll(own());
			}
		}

		private static int[] ends(Frame frame, List<Operand> stack) {
			int[] results = new int[frame.results.size()];
			for (int k = 0; k < results.length; k++) {
				Operand operand = stack.get(stack.size() - results.length + k);
				operand.goesTo(frame.results.get(k));
				results[k] = operand.value;
			}
			return results;
		}

		// Walks one arm of a frame, and takes back what only it computed.
		private void arm(Frame frame, List<Node> nodes, List<Operand> inside) {
			List<Operand> stack = new ArrayList<>(inside);
			if (walk(nodes, stack)) {
				leave(frame, ends(frame, stack));
			}
			int before = Objects.requireNonNull(this.before.get(frame));
			while (this.order.size() > before) {
				this.computed.remove(this.order.remove(this.order.size() - 1));
			}
		}

		// if (result eqref) local.get L; i32.wrap_i64; ref.i31 else local.get L; call
		// boxer end: the number L holds, or -1.
		private int boxed(Frame frame) {
			List<Node> then = frame.body;
			@Nullable List<Node> other = frame.other;
			if (this.module.box < 0 || frame.op != Instruction.IF || !frame.params.isEmpty() || other == null
					|| then.size() != 3 || other.size() != 2 || !then.get(0).is(Instruction.GET_LOCAL)
					|| !then.get(1).is(Instruction.I32_WRAP_I64) || !gc(then.get(2), Instruction.I31_REF_NEW)
					|| !other.get(0).is(Instruction.GET_LOCAL) || !other.get(1).is(Instruction.CALL)
					|| other.get(1).in.a != this.module.boxer) {
				return -1;
			}
			int number = this.now.locals[(int) then.get(0).in.a];
			return this.now.locals[(int) other.get(0).in.a] == number ? number : -1;
		}

		private static boolean gc(Node node, int sub) {
			return node.is(GC) && node.in.sub == sub;
		}

		// (n << 33 >> 33) == n: whether an i31 holds the number.
		private boolean inRange(Computed test, int number) {
			if (!test.is(Instruction.I64_EQ)) {
				return false;
			}
			for (int side = 0; side < 2; side++) {
				Computed shr = this.values.get(test.of.get(side));
				if (test.of.get(1 - side) == number && shr.is(Instruction.I64_SHR_S)
						&& this.values.get(shr.of.get(0)) instanceof Computed shl && shl.is(Instruction.I64_SHL)
						&& shl.of.get(0) == number && shl.of.get(1).equals(shr.of.get(1))
						&& this.values.get(shl.of.get(1)) instanceof Computed by && by.is(Instruction.I64_CONST)
						&& by.a == 33) {
					return true;
				}
			}
			return false;
		}

		// block (eqref -> i64) block (eqref -> eqref) br_on_cast_fail 0 eqref (ref i31);
		// i31.get_s; i64.extend_i32_s; br 1 end call W end, or with a br_if behind the
		// call that leaves where the value is no number: the width W reads, or 0.
		private int unboxes(Frame frame) {
			List<Node> body = frame.body;
			if (this.module.box < 0 || frame.op != Instruction.BLOCK || frame.params.size() != 1 || body.size() < 2
					|| body.size() > 3 || !frame.results.equals(List.of(ValType.I64))
					|| !(body.get(0).frame instanceof Frame inner) || inner.op != Instruction.BLOCK
					|| inner.params.size() != 1 || inner.body.size() != 4 || !body.get(1).is(Instruction.CALL)
					|| body.size() == 3 && !body.get(2).is(Instruction.BR_IF)) {
				return 0;
			}
			Node test = inner.body.get(0);
			CastBranch cast = test.in.cast;
			return cast != null && gc(test, Instruction.BR_ON_CAST_FAIL) && !cast.toNullable()
					&& cast.to() == WasmCodeModel.HEAP_I31 && test.targets[0] == inner
					&& gc(inner.body.get(1), Instruction.I31_GET_S)
					&& inner.body.get(2).is(Instruction.I64_EXTEND_S_I32) && inner.body.get(3).is(Instruction.BR)
					&& inner.body.get(3).targets[0] == frame ? this.module.readers[(int) body.get(1).in.a] : 0;
		}

		// Has what pays for it computed once: the locals the body declares with the new
		// ones behind them, or null where nothing does.
		private @Nullable List<ValType> choose() {
			List<ValType> locals = new ArrayList<>(this.tree.locals.subList(this.params, this.tree.locals.size()));
			Map<Integer, List<Again>> byValue = new LinkedHashMap<>();
			for (Again of : this.again) {
				byValue.computeIfAbsent(of.value, value -> new ArrayList<>()).add(of);
			}
			// The longest first: with it goes what computes a part of it.
			List<List<Again>> longest = new ArrayList<>(byValue.values());
			longest.forEach(same -> same.sort((a, b) -> Integer.compare(b.size, a.size)));
			longest.sort((a, b) -> Integer.compare(b.get(0).size, a.get(0).size));
			Set<Node> gone = Collections.newSetFromMap(new IdentityHashMap<>());
			Set<Node> keeping = Collections.newSetFromMap(new IdentityHashMap<>());
			Map<Node, Again> taken = new IdentityHashMap<>();
			Map<Again, Integer> reads = new IdentityHashMap<>();
			Map<ValType, List<Kept>> byType = new LinkedHashMap<>();
			int last = this.tree.locals.size() - 1;
			for (List<Again> same : longest) {
				List<Again> open = new ArrayList<>();
				for (Again of : same) {
					if (holds(of.nodes, gone) || holds(of.nodes, keeping)) {
						continue;
					}
					int held = Arrays.stream(of.held)
						.filter(l -> fits(this.tree.locals.get(l), of.wanted))
						.findFirst()
						.orElse(-1);
					if (held >= 0) {
						if (of.size > 1 + WasmSections.sizeU(held)) {
							go(of, gone, taken);
							reads.put(of, held);
						}
					}
					else if (of.sites != null) {
						open.add(of);
					}
				}
				@Nullable Kept kept = keep(open, gone);
				if (kept == null) {
					continue;
				}
				boolean declared = byType.containsKey(kept.type)
						|| last >= this.params && this.tree.locals.get(last).equals(kept.type);
				if (kept.gain <= (declared ? 0 : 1 + WasmBodyTree.typeSize(List.of(kept.type)))) {
					continue;
				}
				byType.computeIfAbsent(kept.type, type -> new ArrayList<>()).add(kept);
				kept.again.forEach(of -> go(of, gone, taken));
				kept.sites.forEach(site -> keeping.add(site.last));
			}
			if (taken.isEmpty()) {
				return null;
			}
			// The type of the body's last local first, to share its declaration.
			List<ValType> order = new ArrayList<>(byType.keySet());
			if (last >= this.params && order.remove(this.tree.locals.get(last))) {
				order.add(0, this.tree.locals.get(last));
			}
			Map<Node, Integer> keeps = new IdentityHashMap<>();
			for (ValType type : order) {
				for (Kept kept : Objects.requireNonNull(byType.get(type))) {
					int local = this.params + locals.size();
					locals.add(type);
					kept.again.forEach(of -> reads.put(of, local));
					kept.sites.forEach(site -> keeps.put(site.last, local));
				}
			}
			edit(this.tree.root, taken, reads, keeps);
			return locals;
		}

		private boolean fits(ValType type, List<ValType> wanted) {
			return wanted.stream().allMatch(want -> this.module.fits(type, want));
		}

		// Whether one of the nodes, or one in them, is in the set.
		private static boolean holds(List<Node> nodes, Set<Node> set) {
			for (Node node : nodes) {
				if (set.contains(node) || node.frame != null
						&& (holds(node.frame.body, set) || node.frame.other != null && holds(node.frame.other, set))) {
					return true;
				}
			}
			return false;
		}

		private static void go(Again of, Set<Node> gone, Map<Node, Again> taken) {
			taken.put(of.nodes.get(0), of);
			go(of.nodes, gone);
		}

		private static void go(List<Node> nodes, Set<Node> gone) {
			for (Node node : nodes) {
				gone.add(node);
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						go(arm, gone);
					}
				}
			}
		}

		/** A value kept in a local of its own. */
		private record Kept(ValType type, List<Again> again, Set<Site> sites, int gain) {
		}

		// What the instructions computing one value again save by reading a local the
		// ones
		// in front keep it in: those that save no more than the sites only they need cost
		// stay as they are.
		private @Nullable Kept keep(List<Again> same, Set<Node> gone) {
			same.removeIf(of -> !kept(of, gone));
			if (same.isEmpty()) {
				return null;
			}
			ValType type = nullable(Objects.requireNonNull(same.get(0).sites).iterator().next().type);
			same.removeIf(of -> !fits(type, of.wanted) || Objects.requireNonNull(of.sites)
				.stream()
				.anyMatch(site -> !nullable(site.type).equals(type) || !fits(type, site.wanted)));
			int index = this.tree.locals.size() < 0x80 ? 2 : 3;
			for (Again of : same) {
				Objects.requireNonNull(of.sites).forEach(site -> site.uses++);
			}
			for (boolean dropped = true; dropped;) {
				dropped = false;
				for (Again of : same) {
					Set<Site> sites = Objects.requireNonNull(of.sites);
					if (!of.stays && of.size - index <= index * sites.stream().filter(site -> site.uses == 1).count()) {
						of.stays = true;
						dropped = true;
						sites.forEach(site -> site.uses--);
					}
				}
			}
			same.removeIf(of -> of.stays);
			Set<Site> sites = new LinkedHashSet<>();
			int gain = 0;
			for (Again of : same) {
				gain += of.size - index;
				sites.addAll(Objects.requireNonNull(of.sites));
			}
			return same.isEmpty() ? null : new Kept(type, same, sites, gain - index * sites.size());
		}

		// Whether what computed the value in front of the instructions still stands: a
		// value that is what a part of them makes of itself was computed in them.
		private static boolean kept(Again of, Set<Node> gone) {
			for (Site site : Objects.requireNonNull(of.sites)) {
				if (gone.contains(site.last) || site.type.equals(UNKNOWN) || holds(of.nodes, Set.of(site.last))) {
					return false;
				}
			}
			return true;
		}

		private static void edit(Frame frame, Map<Node, Again> taken, Map<Again, Integer> reads,
				Map<Node, Integer> keeps) {
			for (List<Node> arm : frame.arms()) {
				List<Node> nodes = new ArrayList<>();
				for (int i = 0; i < arm.size(); i++) {
					Node node = arm.get(i);
					@Nullable Again again = taken.get(node);
					if (again != null) {
						nodes.add(Node.of(Instruction.GET_LOCAL, Objects.requireNonNull(reads.get(again))));
						i += again.nodes.size() - 1;
						continue;
					}
					if (node.frame != null) {
						edit(node.frame, taken, reads, keeps);
					}
					nodes.add(node);
					@Nullable Integer local = keeps.get(node);
					if (local != null) {
						nodes.add(Node.of(Instruction.TEE_LOCAL, local));
					}
				}
				arm.clear();
				arm.addAll(nodes);
			}
		}

	}

}
