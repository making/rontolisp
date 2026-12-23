package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.CastBranch;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The callees of several ladders over one key, through one table of functions the key
 * indexes. A dispatcher over function values is such a ladder: it reads the function's id
 * off its first parameter, selects an arm by it, and the arm of an id whose function
 * takes the dispatcher's own count of arguments calls that function with them, while
 * every other dispatcher holds a label for the same id that only reports the count.
 *
 * <pre>
 * local.get 0  ref.cast C  struct.get C 0  local.set $k      ;; the key
 * block .. block  SELECTOR over $k  end ARM end ARM .. end
 * </pre>
 *
 * becomes
 *
 * <pre>
 * block (result funcref)
 *   local.get 0  ref.cast C  struct.get C 1                  ;; what the arms hand on first
 *   local.get 1 .. local.get n  local.get $k  table.get 0
 *   br_on_cast_fail 0 func (ref T)  return_call_ref T        ;; T the dispatcher's own type
 * end  drop
 * block .. block  SELECTOR over the keys left  end
 *   local.get $k  table.get 0  ref.test (ref U)  br_if ARM   ;; a type an arm of the others
 * end ARM ..
 * </pre>
 *
 * with the key's slot of the module's table the function of that key's arm: its callee
 * where the arm hands the environment and the parameters on to a tail call of a function
 * of the dispatcher's type -- or a null in the environment's place, to a callee that
 * never reads that parameter --, else a function appended to the module, the arm's
 * instructions over the environment and the parameters. A key is tabled by the one ladder
 * whose arm for it leaves the function; a key two ladders would table stays an arm of
 * both. What a ladder keeps is selected again over the keys left: the arms that go on in
 * their function (a wrong count's report), the ones reading a local the ladder wrote, and
 * the keys the table answers for no ladder. An arm most keys of one other ladder's type
 * come to is chosen by that type, a test of the function the table holds, in the place of
 * a label a key.
 * <p>
 * <b>The slots.</b> A key is its own slot while every key fits the keys' part of a table
 * ({@link #KEYED_SLOTS}); past it the keys that hold a function stand in a few runs, one
 * behind the other, the slot read once into a local -- the key's place in its run, or the
 * slot behind them all, which holds nothing. A module has one table of at most
 * {@link WasmTabledArms#MAX_SLOTS} slots, the rest of which is the arms' of
 * {@link WasmTabledArms}: more, or a second table, and the pooling allocator
 * {@code wasmtime serve} runs on refuses the instance. Keys that fit no such table leave
 * the module as it is.
 * <p>
 * A ladder held a label for every key in every dispatcher and an arm a callee, and an
 * engine that compiles a function at its first call compiled every arm for the one a call
 * takes. Nothing changes what a call does: a key the table has no function of this
 * ladder's type for goes on to the selector as it did, and one past every key traps in
 * the table's bounds where it reached the ladder's {@code unreachable}. A ladder is read
 * only where it can be followed -- the key read off the first parameter with nothing
 * computed on it, a selector of reads, constants, arithmetic and branches -- and any
 * other stays as it is; the module is the input itself where it would not be smaller.
 * This pass and {@link WasmTabledArms} behind it are the last over a module: every other
 * pass leaves a module with a table as it is.
 */
public final class WasmKeyedCallees {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	private static final int TABLE_GET = 0x25;

	/** What following the selectors of one module may cost, in instructions. */
	private static final long STEPS = 400_000_000L;

	/** The fewest keys of one type an arm is chosen by that type for. */
	private static final int TYPED_KEYS = 6;

	/**
	 * The widest run of empty slots a segment bridges with a function no ladder calls.
	 */
	private static final int BRIDGED = 5;

	/**
	 * The most slots the keys take of the table's {@link WasmTabledArms#MAX_SLOTS}: the
	 * rest is the arms' of {@link WasmTabledArms}.
	 */
	private static final int KEYED_SLOTS = 12_000;

	/** The most runs of keys a table past {@link #KEYED_SLOTS} keys is cut into. */
	private static final int MAX_RUNS = 6;

	/** A value a selector cannot compute on: one the blocks handed in. */
	private static final long OPAQUE = Long.MIN_VALUE;

	private WasmKeyedCallees() {
	}

	/**
	 * Whether keys that hold a function fit the table this pass makes: what a ladder is
	 * built for it on, since the keys left once a module is finished are some of these
	 * and stand in no more slots.
	 * @param held the keys, ascending
	 * @param keys one past the largest key any function has
	 * @return whether a table holds them
	 */
	public static boolean fits(int[] held, int keys) {
		if (held.length == 0) {
			return false;
		}
		List<Integer> list = new ArrayList<>(held.length);
		for (int key : held) {
			list.add(key);
		}
		return Slots.of(list, keys) != null;
	}

	/**
	 * Tables the callees of the given ladders by their key.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param callers the functions holding a ladder whose arms call: each calls its
	 * callees through the table
	 * @param readers the functions holding a ladder over the same key that calls none of
	 * its callees through the table, but chooses an arm by the type of the function the
	 * table holds
	 * @param keys one past the largest key
	 * @return the module with the callees tabled; the input itself where no ladder is
	 * found, the module already holds a table, or it would not be smaller
	 */
	public static byte[] table(byte[] module, int[] callers, int[] readers, int keys) {
		if (callers.length == 0 || keys <= 0) {
			return module;
		}
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		@Nullable Section importSec = null;
		@Nullable Section elementSec = null;
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TABLE -> {
					return module;
				}
				case SEC_TYPE -> typeSec = s;
				case SEC_FUNCTION -> functionSec = s;
				case SEC_CODE -> codeSec = s;
				case SEC_IMPORT -> importSec = s;
				case SEC_ELEMENT -> elementSec = s;
				default -> {
				}
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		String[] typeKeys = WasmBodyFolder.typeEquivalenceKeys(typeSec.payload());
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (defTypeIdx.length != entries.size()) {
			return module;
		}
		List<Integer> importTypes = new ArrayList<>();
		if (importSec != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_TABLE) {
					return module;
				}
				if (e.kind() == WasmSections.KIND_FUNC) {
					importTypes.add(e.refs().get(0).index());
				}
			}
		}
		int numImports = importTypes.size();
		int[] funcType = new int[numImports + defTypeIdx.length];
		for (int i = 0; i < numImports; i++) {
			funcType[i] = importTypes.get(i);
		}
		System.arraycopy(defTypeIdx, 0, funcType, numImports, defTypeIdx.length);

		// Whether a function never names its first parameter: any value is that
		// parameter's then.
		Map<Integer, Boolean> ignoring = new HashMap<>();
		java.util.function.IntPredicate ignoresFirst = f -> ignoring.computeIfAbsent(f, function -> {
			int def = function - numImports;
			if (def < 0 || def >= entries.size()) {
				return false;
			}
			try {
				for (Instr in : WasmCodeModel.decode(entries.get(def), types).code()) {
					if ((in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL
							|| in.op == Instruction.TEE_LOCAL) && in.a == 0) {
						return false;
					}
				}
				return true;
			}
			catch (RuntimeException ex) {
				return false;
			}
		});
		// The ladders that can be followed.
		long[] steps = { STEPS };
		List<Ladder> ladders = new ArrayList<>();
		BitSet seen = new BitSet();
		for (int pass = 0; pass < 2; pass++) {
			for (int function : pass == 0 ? callers : readers) {
				int def = function - numImports;
				if (def < 0 || def >= entries.size() || seen.get(function)) {
					continue;
				}
				seen.set(function);
				try {
					@Nullable Ladder ladder = Ladder.find(function, entries.get(def), funcType[function], types, typeKeys,
							funcType, pass == 0, keys, steps, ignoresFirst);
					if (ladder != null) {
						ladders.add(ladder);
					}
				}
				catch (RuntimeException ex) {
					// A body outside the code model's subset stays as it is.
				}
			}
		}
		// A key is tabled by the one ladder that would: its slot is that ladder's.
		int[] owner = new int[keys];
		Arrays.fill(owner, -1);
		for (int l = 0; l < ladders.size(); l++) {
			Ladder ladder = ladders.get(l);
			if (!ladder.calls) {
				continue;
			}
			// two ladders of one type would call each other's callees
			for (int other = 0; other < l; other++) {
				if (ladders.get(other).calls && typeKeys[ladders.get(other).type].equals(typeKeys[ladder.type])) {
					return module;
				}
			}
			for (int key = 0; key < keys; key++) {
				int landing = ladder.landing[key];
				if (landing < ladder.arms && ladder.callee[landing] != null) {
					owner[key] = owner[key] == -1 ? l : -2;
				}
			}
		}
		int functionsBefore = numImports + entries.size();
		List<byte[]> added = new ArrayList<>();
		List<Integer> addedTypes = new ArrayList<>();
		Map<AddedKey, Integer> addedByBody = new HashMap<>();
		int[] slot = new int[keys];
		Arrays.fill(slot, -1);
		int tabled = 0;
		for (int key = 0; key < keys; key++) {
			if (owner[key] < 0) {
				continue;
			}
			Ladder ladder = ladders.get(owner[key]);
			Callee callee = Objects.requireNonNull(ladder.callee[ladder.landing[key]]);
			if (callee.function() >= 0) {
				slot[key] = callee.function();
			}
			else {
				AddedKey added1 = new AddedKey(typeKeys[ladder.type], Objects.requireNonNull(callee.body()));
				@Nullable Integer index = addedByBody.get(added1);
				if (index == null) {
					index = functionsBefore + added.size();
					addedByBody.put(added1, index);
					added.add(callee.body());
					addedTypes.add(ladder.type);
				}
				slot[key] = index;
			}
			tabled++;
		}
		if (tabled == 0) {
			return module;
		}
		@Nullable Slots slots = Slots.of(slot);
		if (slots == null) {
			return module;
		}
		Map<Integer, byte[]> rewritten = new HashMap<>();
		for (int l = 0; l < ladders.size(); l++) {
			Ladder ladder = ladders.get(l);
			byte @Nullable [] out = ladder.rewrite(l, owner, ladders, typeKeys, slots);
			if (out != null) {
				rewritten.put(ladder.function - numImports, out);
			}
		}
		if (rewritten.isEmpty()) {
			return module;
		}

		// A function no ladder calls stands in the slots between two near runs of keys:
		// its type is none a ladder casts to or tests.
		int filler = -1;
		for (int f = 0; f < funcType.length && filler < 0; f++) {
			boolean called = false;
			for (Ladder ladder : ladders) {
				called |= ladder.calls && typeKeys[ladder.type].equals(typeKeys[funcType[f]]);
			}
			if (!called) {
				filler = f;
			}
		}
		int[] held = new int[slots.size()];
		Arrays.fill(held, -1);
		for (int key = 0; key < keys; key++) {
			if (slot[key] >= 0) {
				held[slots.of(key)] = slot[key];
			}
		}
		ByteArrayOutputStream segments = new UnsynchronizedByteArrayOutputStream();
		int segmentCount = 0;
		for (int at = 0; at < held.length;) {
			if (held[at] < 0) {
				at++;
				continue;
			}
			// the run from this slot: its functions, and the gaps a filler bridges
			int end = at + 1;
			for (int probe = end; probe < held.length && probe - end <= gapBound(filler); probe++) {
				if (held[probe] >= 0) {
					end = probe + 1;
				}
			}
			segments.write(0x00); // active, table 0, a vector of function indices
			segments.write(Instruction.I32_CONST);
			WasmSections.writeS(segments, at);
			segments.write(Instruction.END);
			WasmSections.writeU(segments, end - at);
			for (int k = at; k < end; k++) {
				WasmSections.writeU(segments, held[k] >= 0 ? held[k] : filler);
			}
			segmentCount++;
			at = end;
		}

		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypeIdx.length + added.size());
		for (int t : defTypeIdx) {
			WasmSections.writeU(functions, t);
		}
		for (int t : addedTypes) {
			WasmSections.writeU(functions, t);
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size() + added.size());
		for (int d = 0; d < entries.size(); d++) {
			byte[] entry = rewritten.getOrDefault(d, entries.get(d));
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		for (byte[] entry : added) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		ByteArrayOutputStream table = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(table, 1);
		table.write(0x70); // funcref
		table.write(0x01); // a minimum and a maximum
		WasmSections.writeU(table, slots.size());
		WasmSections.writeU(table, slots.size());
		ByteArrayOutputStream element = new UnsynchronizedByteArrayOutputStream();
		int[] p = { 0 };
		int before = elementSec == null ? 0 : WasmSections.readU(elementSec.payload(), p);
		WasmSections.writeU(element, before + segmentCount);
		if (elementSec != null) {
			element.write(elementSec.payload(), p[0], elementSec.payload().length - p[0]);
		}
		WasmSections.writeRaw(element, segments.toByteArray());

		List<Section> rebuilt = new ArrayList<>(sections.size() + 2);
		boolean tableWritten = false;
		boolean elementWritten = false;
		for (Section s : sections) {
			int id = s.id();
			if (!tableWritten && id != 0 && id != SEC_TYPE && id != SEC_IMPORT && id != SEC_FUNCTION) {
				rebuilt.add(new Section(SEC_TABLE, table.toByteArray()));
				tableWritten = true;
			}
			if (!elementWritten && (id == SEC_ELEMENT || id == SEC_DATA_COUNT || id == SEC_CODE || id == SEC_DATA)) {
				rebuilt.add(new Section(SEC_ELEMENT, element.toByteArray()));
				elementWritten = true;
				if (id == SEC_ELEMENT) {
					continue;
				}
			}
			switch (id) {
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		byte[] out = WasmSections.assemble(rebuilt);
		return out.length < module.length ? out : module;
	}

	// The widest gap a segment bridges: a filler's index a slot against a segment's own
	// five or six bytes.
	private static int gapBound(int filler) {
		return filler < 0 ? 0 : filler < 0x80 ? BRIDGED : filler < 0x4000 ? BRIDGED / 2 : 1;
	}

	/**
	 * Where a key's slot stands in the table. The key itself where every key is a slot
	 * (no run); else its place in one of a few runs of keys, the runs one behind the
	 * other, and a key of no run the slot behind them all, which holds no function: the
	 * functions taken as values are a few thousand of the ids of every function of a
	 * program, in a few stretches of them.
	 *
	 * @param starts each run's first key, ascending
	 * @param lengths each run's keys
	 * @param offsets each run's first slot
	 * @param size the table's slots
	 */
	private record Slots(int[] starts, int[] lengths, int[] offsets, int size) {

		// The slots of the keys that hold a function, or null where they fit no table.
		static @Nullable Slots of(int[] slot) {
			List<Integer> held = new ArrayList<>();
			for (int key = 0; key < slot.length; key++) {
				if (slot[key] >= 0) {
					held.add(key);
				}
			}
			return of(held, slot.length);
		}

		// The slots of the keys `held`, ascending, of `keys` keys in all, or null where
		// they fit no table.
		static @Nullable Slots of(List<Integer> held, int keys) {
			if (keys <= KEYED_SLOTS) {
				return new Slots(new int[0], new int[0], new int[0], keys);
			}
			// One run from the first key to the last, cut at its widest gaps while it
			// is more slots than the keys' part of a table.
			List<int[]> runs = new ArrayList<>();
			runs.add(new int[] { held.get(0) < 0x80 ? 0 : held.get(0), held.get(held.size() - 1) + 1 });
			int span = runs.get(0)[1] - runs.get(0)[0];
			while (span > KEYED_SLOTS && runs.size() < MAX_RUNS) {
				int widest = 0;
				int at = -1;
				for (int i = 1; i < held.size(); i++) {
					int gap = held.get(i) - held.get(i - 1) - 1;
					boolean cut = false;
					for (int[] run : runs) {
						cut |= run[0] == held.get(i);
					}
					if (!cut && gap > widest) {
						widest = gap;
						at = i;
					}
				}
				if (at < 0) {
					break;
				}
				for (int r = 0; r < runs.size(); r++) {
					int[] run = runs.get(r);
					if (run[0] <= held.get(at - 1) && held.get(at) < run[1]) {
						runs.set(r, new int[] { run[0], held.get(at - 1) + 1 });
						runs.add(r + 1, new int[] { held.get(at), run[1] });
						break;
					}
				}
				span -= widest;
			}
			if (span + 1 > WasmTabledArms.MAX_SLOTS) {
				return null;
			}
			int[] starts = new int[runs.size()];
			int[] lengths = new int[runs.size()];
			int[] offsets = new int[runs.size()];
			int offset = 0;
			for (int r = 0; r < starts.length; r++) {
				starts[r] = runs.get(r)[0];
				lengths[r] = runs.get(r)[1] - runs.get(r)[0];
				offsets[r] = offset;
				offset += lengths[r];
			}
			return new Slots(starts, lengths, offsets, offset + 1);
		}

		boolean direct() {
			return this.starts.length == 0;
		}

		// The slot of a key that holds a function.
		int of(int key) {
			if (direct()) {
				return key;
			}
			for (int r = this.starts.length - 1; r >= 0; r--) {
				if (key >= this.starts[r]) {
					return this.offsets[r] + key - this.starts[r];
				}
			}
			throw new IllegalStateException("a key in front of every run: " + key);
		}

		// The slot of the key in `keyLocal` into `slotLocal`: its place in the run it
		// stands in, else the slot behind every run.
		void read(ByteArrayOutputStream out, int keyLocal, int slotLocal) {
			for (int r = this.starts.length - 1; r >= 0; r--) {
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, keyLocal);
				if (this.starts[r] != 0) {
					out.write(Instruction.I32_CONST);
					WasmSections.writeS(out, this.starts[r]);
					out.write(Instruction.I32_SUB);
				}
				out.write(Instruction.TEE_LOCAL);
				WasmSections.writeU(out, slotLocal);
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, this.lengths[r]);
				out.write(Instruction.I32_LT_U);
				out.write(Instruction.IF);
				out.write(0x7F);
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, slotLocal);
				if (this.offsets[r] != 0) {
					out.write(Instruction.I32_CONST);
					WasmSections.writeS(out, this.offsets[r]);
					out.write(Instruction.I32_ADD);
				}
				out.write(Instruction.ELSE);
			}
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, this.size - 1);
			for (int r = 0; r < this.starts.length; r++) {
				out.write(Instruction.END);
			}
			out.write(Instruction.SET_LOCAL);
			WasmSections.writeU(out, slotLocal);
		}

	}

	/**
	 * What a key's slot holds for an arm: a function of the module, or the code entry of
	 * one to append.
	 */
	private record Callee(int function, byte @Nullable [] body) {
	}

	/** An appended function by what it is: its type's identity and its code entry. */
	private record AddedKey(String typeKey, byte[] body) {

		@Override
		public boolean equals(Object other) {
			return other instanceof AddedKey k && k.typeKey.equals(this.typeKey) && Arrays.equals(k.body, this.body);
		}

		@Override
		public int hashCode() {
			return 31 * this.typeKey.hashCode() + Arrays.hashCode(this.body);
		}

	}

	/**
	 * One function's ladder: the run of blocks, the segment behind each block's end -- an
	 * arm, or a piece of the selector that selects again --, and where each key lands.
	 */
	private static final class Ladder {

		final int function;

		final int type;

		final boolean calls;

		private final byte[] entry;

		private final Body body;

		private final List<Instr> code;

		private final TypeSection types;

		private final int[] funcType;

		private final int params;

		/** The run's outermost block and its innermost, by instruction. */
		private final int first;

		private final int innermost;

		/**
		 * The run's blocks; a landing below is a segment, one from it on leaves the run.
		 */
		private final int blocks;

		/** The segments: the run's blocks but the outermost. */
		final int arms;

		/**
		 * The first instruction of the values the blocks hand in ({@code first} for
		 * none).
		 */
		private final int handedFrom;

		private final int keyLocal;

		/** The struct the key is read off, and the sub-opcode of the cast to it. */
		private final int keyStruct;

		private final boolean[] piece;

		/** Where each key lands, and a key the selector names nowhere. */
		final int[] landing;

		private final int defaultLanding;

		/** What a segment's keys are tabled as, where its arm leaves the function. */
		final @Nullable Callee[] callee;

		/** The field the arms read off the first parameter to hand on, or -1. */
		private int handedField = -1;

		private Ladder(int function, int type, boolean calls, byte[] entry, Body body, TypeSection types,
				int[] funcType, int first, int innermost, int handedFrom, int keyLocal, int keyStruct, boolean[] piece,
				int[] landing, int defaultLanding) {
			this.function = function;
			this.type = type;
			this.calls = calls;
			this.entry = entry;
			this.body = body;
			this.code = body.code();
			this.types = types;
			this.funcType = funcType;
			this.params = types.func(type).params().size();
			this.first = first;
			this.innermost = innermost;
			this.blocks = innermost - first + 1;
			this.arms = this.blocks - 1;
			this.handedFrom = handedFrom;
			this.keyLocal = keyLocal;
			this.keyStruct = keyStruct;
			this.piece = piece;
			this.landing = landing;
			this.defaultLanding = defaultLanding;
			this.callee = new Callee[this.arms];
		}

		// The first instruction of the segment behind block `i` of the run (0 the
		// innermost), and one past its last.
		private int from(int i) {
			return this.code.get(this.innermost - i).match + 1;
		}

		private int to(int i) {
			return this.code.get(this.innermost - i - 1).match;
		}

		static @Nullable Ladder find(int function, byte[] entry, int type, TypeSection types, String[] typeKeys,
				int[] funcType, boolean calls, int keys, long[] steps, java.util.function.IntPredicate ignoresFirst) {
			if (!(types.types().get(type) instanceof FuncType signature) || signature.params().isEmpty()) {
				return null;
			}
			Body body = WasmCodeModel.decode(entry, types);
			List<Instr> code = body.code();
			for (int i = 0; i + 1 < code.size(); i++) {
				Instr in = code.get(i);
				if (in.op != Instruction.BLOCK || code.get(i + 1).op == Instruction.BLOCK
						|| code.get(i + 1).op != Instruction.GET_LOCAL) {
					continue;
				}
				int first = i;
				while (first > 0 && code.get(first - 1).op == Instruction.BLOCK
						&& sameBlockType(entry, code, first - 1, i)) {
					first--;
				}
				if (i - first < 1) {
					continue;
				}
				WasmCodeModel.BlockType handing = Objects.requireNonNull(in.blockType);
				if (!handing.params().equals(handing.results())) {
					continue;
				}
				int keyLocal = (int) code.get(i + 1).a;
				if (keyLocal < signature.params().size()) {
					continue;
				}
				// The values handed in, the last first: a read of a local, or of a
				// field behind a cast of one.
				int handedFrom = first;
				boolean readable = true;
				for (int v = handing.params().size() - 1; v >= 0 && readable; v--) {
					int at = handedFrom - 1;
					if (at >= 0 && code.get(at).op == Instruction.GET_LOCAL) {
						handedFrom = at;
					}
					else if (at >= 2 && isGc(code.get(at), Instruction.STRUCT_GET)
							&& isGc(code.get(at - 1), Instruction.REF_CAST)
							&& code.get(at - 2).op == Instruction.GET_LOCAL) {
						handedFrom = at - 2;
					}
					else {
						readable = false;
					}
				}
				if (!readable) {
					continue;
				}
				// The key: field 0 of a struct the first parameter is cast to, nothing
				// computed on it, in the last write of its local in front of the ladder.
				int write = handedFrom - 1;
				while (write >= 0 && !(writes(code.get(write)) && code.get(write).a == keyLocal)) {
					write--;
				}
				if (write < 3 || !isGc(code.get(write - 1), Instruction.STRUCT_GET) || code.get(write - 1).b != 0
						|| !isGc(code.get(write - 2), Instruction.REF_CAST)
						|| code.get(write - 2).a != code.get(write - 1).a
						|| code.get(write - 3).op != Instruction.GET_LOCAL || code.get(write - 3).a != 0) {
					continue;
				}
				int keyStruct = (int) code.get(write - 1).a;
				int blocks = i - first + 1;
				boolean[] piece = new boolean[blocks - 1];
				for (int s = 0; s < blocks - 1; s++) {
					piece[s] = selects(code, code.get(i - s).match + 1, code.get(i - s - 1).match, keyLocal);
				}
				if (!selects(code, i + 1, in.match, keyLocal)) {
					continue;
				}
				int[] landing = new int[keys];
				Follower follower = new Follower(entry, code, i, blocks, piece, keyLocal, handing.params().size(),
						steps);
				int defaultLanding = follower.land(-1);
				boolean followed = defaultLanding >= 0;
				for (int key = 0; key < keys && followed; key++) {
					landing[key] = follower.land(key);
					followed = landing[key] >= 0;
				}
				if (!followed) {
					continue;
				}
				Ladder ladder = new Ladder(function, type, calls, entry, body, types, funcType, first, i, handedFrom,
						keyLocal, keyStruct, piece, landing, defaultLanding);
				if (calls) {
					ladder.callees(typeKeys, ignoresFirst);
				}
				return ladder;
			}
			return null;
		}

		private static boolean sameBlockType(byte[] entry, List<Instr> code, int a, int b) {
			Instr x = code.get(a);
			Instr y = code.get(b);
			return x.end - x.start == y.end - y.start && Arrays.equals(entry, x.start, x.end, entry, y.start, y.end);
		}

		// Whether the instructions [from, to) only select: reads, constants, arithmetic,
		// blocks, branches, the last a branch with nothing behind it, and no local
		// written.
		private static boolean selects(List<Instr> code, int from, int to, int keyLocal) {
			if (to <= from) {
				return false;
			}
			boolean branches = false;
			for (int i = from; i < to; i++) {
				Instr in = code.get(i);
				switch (in.op) {
					case Instruction.GET_LOCAL, Instruction.I32_CONST, Instruction.I64_CONST, Instruction.DROP,
							Instruction.END, Instruction.BR, Instruction.I32_SHR_U, Instruction.I32_AND,
							Instruction.I32_SUB, Instruction.I32_ADD, Instruction.I32_EQ, Instruction.I64_EQ,
							Instruction.I64_SUB, Instruction.I64_EXTEND_U_I32, Instruction.I32_WRAP_I64 ->
						{
						}
					case Instruction.BR_IF, Instruction.BR_TABLE -> branches = true;
					case Instruction.BLOCK -> {
						WasmCodeModel.BlockType type = Objects.requireNonNull(in.blockType);
						if (!type.params().equals(type.results())) {
							return false;
						}
					}
					default -> {
						return false;
					}
				}
			}
			int last = code.get(to - 1).op;
			return branches && (last == Instruction.BR || last == Instruction.BR_TABLE);
		}

		// What each segment's keys are tabled as.
		private void callees(String[] typeKeys, java.util.function.IntPredicate ignoresFirst) {
			BitSet dirty = new BitSet();
			for (int i = 0; i < this.handedFrom; i++) {
				if (writes(this.code.get(i))) {
					dirty.set((int) this.code.get(i).a);
				}
			}
			BitSet landed = new BitSet();
			for (int at : this.landing) {
				if (at < this.arms) {
					landed.set(at);
				}
			}
			for (int s = 0; s < this.arms; s++) {
				if (this.piece[s] || !landed.get(s) || s == this.defaultLanding) {
					continue;
				}
				this.callee[s] = callee(s, dirty, typeKeys, ignoresFirst);
			}
		}

		// The function of a segment's arm, or null where the arm goes on in its function
		// or reads what only the dispatcher holds: the values handed in and the arm's
		// instructions, over the environment in the place of the first parameter.
		private @Nullable Callee callee(int segment, BitSet dirty, String[] typeKeys,
				java.util.function.IntPredicate ignoresFirst) {
			int from = from(segment);
			int to = to(segment);
			if (to <= from || !leaves(this.code.get(to - 1))) {
				return null;
			}
			List<Instr> full = new ArrayList<>(to - from + this.first - this.handedFrom);
			for (int i = this.handedFrom; i < this.first; i++) {
				full.add(this.code.get(i));
			}
			int own = full.size();
			for (int i = from; i < to; i++) {
				full.add(this.code.get(i));
			}
			// The values handed in are the arm's to take, as the instructions in front of
			// it; an arm that drops them first, or leaves them under what it pushes
			// itself, goes on without them. The first parameter handed in whole, which
			// only the dispatcher holds, is no value a callee can take.
			int at = 0;
			if (own > 0 && !handsOn(full, 0)) {
				int values = Objects.requireNonNull(this.code.get(this.innermost).blockType).params().size();
				int drops = 0;
				while (drops < values && own + drops < full.size() && full.get(own + drops).op == Instruction.DROP) {
					drops++;
				}
				if (drops == values) {
					at = own + drops;
				}
				else if (drops == 0 && ignores(full, own)) {
					at = own;
				}
				else {
					for (int i = 0; i < own; i++) {
						if (full.get(i).op == Instruction.GET_LOCAL && full.get(i).a == 0) {
							return null;
						}
					}
				}
			}
			else if (own > 0 && ignores(full, own)) {
				// The environment handed in with the others, which an arm pushing its own
				// arguments leaves under them: the arm alone, as where the blocks are
				// bare.
				at = own;
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			List<ValType> locals = new ArrayList<>();
			Map<Integer, Integer> local = new HashMap<>();
			int nested = 0;
			// How many of the call's own arguments the arm has pushed in their order
			// and nothing else, or -1; `unread`: a null or a constant stands for the
			// first.
			int direct = 0;
			boolean unread = false;
			for (int i = at; i < full.size(); i++) {
				Instr in = full.get(i);
				if (i == at && (in.op == Instruction.REF_NULL || in.op == Instruction.I32_CONST)) {
					unread = true;
					direct = 1;
					out.write(this.entry, in.start, in.end - in.start);
					continue;
				}
				if (in.op == Instruction.GET_LOCAL && in.a == 0) {
					if (!handsOn(full, i)) {
						return null;
					}
					if (i + 3 < full.size() && full.get(i + 3).op == Instruction.DROP) {
						i += 3;
						continue;
					}
					out.write(Instruction.GET_LOCAL);
					out.write(0);
					i += 2;
					direct = direct == 0 && nested == 0 ? 1 : -1;
					continue;
				}
				if (in.isOpener()) {
					if (in.op == Instruction.TRY_TABLE) {
						for (Catch c : Objects.requireNonNull(in.catches)) {
							if (c.label() >= nested) {
								return null;
							}
						}
					}
					nested++;
				}
				else if (in.op == Instruction.END) {
					nested--;
				}
				else if (in.op == Instruction.BR || in.op == Instruction.BR_IF || in.isCastBranch()) {
					if (in.a >= nested) {
						return null;
					}
				}
				else if (in.op == Instruction.BR_TABLE) {
					for (int label : Objects.requireNonNull(in.labels)) {
						if (label >= nested) {
							return null;
						}
					}
				}
				else if (in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL
						|| in.op == Instruction.TEE_LOCAL) {
					int index = (int) in.a;
					if (index == 0 || index == this.keyLocal) {
						return null;
					}
					@Nullable Integer mapped = index < this.params ? Integer.valueOf(index) : local.get(index);
					if (mapped == null) {
						// A local the function wrote in front of the ladder is the arm's
						// own only where the arm writes it before it reads it.
						if (dirty.get(index) && (in.op == Instruction.GET_LOCAL || nested != 0)) {
							return null;
						}
						mapped = this.params + locals.size();
						local.put(index, mapped);
						locals.add(this.body.locals().get(index - this.params));
					}
					if (in.op == Instruction.GET_LOCAL && index < this.params && direct == index && nested == 0) {
						direct++;
					}
					else {
						direct = -1;
					}
					out.write(in.op);
					WasmSections.writeU(out, mapped);
					continue;
				}
				if (!(i == full.size() - 1 && in.op == Instruction.RETURN_CALL)) {
					direct = -1;
				}
				out.write(this.entry, in.start, in.end - in.start);
			}
			Instr last = full.get(full.size() - 1);
			if (direct == this.params && last.op == Instruction.RETURN_CALL
					&& typeKeys[this.funcType[(int) last.a]].equals(typeKeys[this.type])
					&& (!unread || ignoresFirst.test((int) last.a))) {
				// A null where the others hand the environment on: the callee's slot all
				// the same where it never reads that parameter.
				return new Callee((int) last.a, null);
			}
			out.write(Instruction.END);
			ByteArrayOutputStream function = new UnsynchronizedByteArrayOutputStream();
			WasmCodeModel.writeLocals(function, locals);
			WasmSections.writeRaw(function, out.toByteArray());
			return new Callee(-1, function.toByteArray());
		}

		// Whether the instructions at `i` read, off the first parameter cast to the
		// key's struct, the field the arms hand on: the first such read names the field.
		private boolean handsOn(List<Instr> full, int i) {
			if (i + 2 >= full.size() || full.get(i).op != Instruction.GET_LOCAL || full.get(i).a != 0
					|| !isGc(full.get(i + 1), Instruction.REF_CAST) || full.get(i + 1).a != this.keyStruct
					|| !isGc(full.get(i + 2), Instruction.STRUCT_GET) || full.get(i + 2).a != this.keyStruct
					|| full.get(i + 2).b == 0) {
				return false;
			}
			if (this.handedField < 0) {
				this.handedField = (int) full.get(i + 2).b;
			}
			return full.get(i + 2).b == this.handedField;
		}

		// Whether an arm never takes a value from under the ones it pushes itself, up
		// to a transfer that takes only its own: the values handed in stay where they
		// are.
		private boolean ignores(List<Instr> full, int from) {
			int last = full.size() - 1;
			int @Nullable [] own = WasmTabledArms.stack(full, from, last, 0, this.types, this.funcType);
			if (own == null || own[0] < 0) {
				return false;
			}
			Instr transfer = full.get(last);
			return switch (transfer.op) {
				case Instruction.RETURN -> own[1] >= this.types.func(this.type).results().size();
				case Instruction.RETURN_CALL ->
					own[1] >= this.types.func(this.funcType[(int) transfer.a]).params().size();
				case Instruction.UNREACHABLE -> true;
				default -> false;
			};
		}

		// The entry with the callees of this ladder's own keys called through the table
		// and the selector over the keys left, or null where nothing of it changes.
		byte @Nullable [] rewrite(int self, int[] owner, List<Ladder> ladders, String[] typeKeys, Slots slots) {
			int keys = this.landing.length;
			boolean calling = false;
			// The arms the others' types choose: of the keys another ladder tabled, the
			// landing most keys of one type share.
			Map<String, Map<Integer, Integer>> byType = new TreeMap<>();
			Map<String, Integer> typeIndex = new HashMap<>();
			for (int key = 0; key < keys; key++) {
				if (owner[key] == self) {
					calling = true;
				}
				else if (owner[key] >= 0) {
					Ladder other = ladders.get(owner[key]);
					String typeKey = typeKeys[other.type];
					typeIndex.putIfAbsent(typeKey, other.type);
					byType.computeIfAbsent(typeKey, k -> new TreeMap<>()).merge(this.landing[key], 1, Integer::sum);
				}
			}
			Map<String, Integer> typed = new TreeMap<>();
			for (Map.Entry<String, Map<Integer, Integer>> e : byType.entrySet()) {
				int best = -1;
				int most = 0;
				for (Map.Entry<Integer, Integer> at : e.getValue().entrySet()) {
					if (at.getValue() > most) {
						most = at.getValue();
						best = at.getKey();
					}
				}
				if (most >= TYPED_KEYS && best != this.defaultLanding) {
					typed.put(e.getKey(), best);
				}
			}
			if (!calling && typed.isEmpty()) {
				return null;
			}
			// The keys left to the selector: the ones that land where neither the table's
			// type nor the default says.
			List<int[]> selected = new ArrayList<>();
			BitSet wanted = new BitSet();
			for (int key = 0; key < keys; key++) {
				if (owner[key] == self) {
					continue;
				}
				int predicted = this.defaultLanding;
				if (owner[key] >= 0) {
					predicted = typed.getOrDefault(typeKeys[ladders.get(owner[key]).type], this.defaultLanding);
				}
				if (this.landing[key] != predicted) {
					selected.add(new int[] { key, this.landing[key] });
					if (this.landing[key] < this.arms) {
						wanted.set(this.landing[key]);
					}
				}
			}
			for (int at : typed.values()) {
				if (at < this.arms) {
					wanted.set(at);
				}
			}
			if (this.defaultLanding < this.arms) {
				wanted.set(this.defaultLanding);
			}
			// A segment stays where a key still comes to it, where no key lands on it at
			// all (what branches alone reach), and where a kept one names its block or
			// runs into it.
			BitSet landed = new BitSet();
			for (int at : this.landing) {
				if (at < this.arms) {
					landed.set(at);
				}
			}
			BitSet kept = new BitSet();
			for (int s = 0; s < this.arms; s++) {
				if (!this.piece[s] && (wanted.get(s) || !landed.get(s))) {
					kept.set(s);
				}
			}
			for (boolean again = true; again;) {
				again = false;
				for (int s = kept.nextSetBit(0); s >= 0; s = kept.nextSetBit(s + 1)) {
					int from = from(s);
					int to = to(s);
					if ((to == from || !transfers(this.code.get(to - 1))) && s + 1 < this.arms && !kept.get(s + 1)) {
						if (this.piece[s + 1]) {
							return null;
						}
						kept.set(s + 1);
						again = true;
					}
					int nested = 0;
					for (int i = from; i < to; i++) {
						Instr in = this.code.get(i);
						for (int label : labels(in)) {
							int target = s + 1 + label - nested;
							if (label >= nested && target < this.arms && !kept.get(target)) {
								if (this.piece[target]) {
									return null;
								}
								kept.set(target);
								again = true;
							}
						}
						if (in.isOpener()) {
							nested++;
						}
						else if (in.op == Instruction.END) {
							nested--;
						}
					}
				}
			}
			int[] position = new int[this.arms];
			int count = 0;
			for (int s = 0; s < this.arms; s++) {
				position[s] = kept.get(s) ? count++ : -1;
			}
			boolean chained = !typed.isEmpty();
			int shift = chained ? 1 : 0;

			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			Instr producer = this.code.get(this.handedFrom);
			// The slot the table is read at: the key, or its place among the runs of
			// keys, read once into a local of its own.
			int slotLocal = this.keyLocal;
			if (slots.direct()) {
				out.write(this.entry, 0, producer.start);
			}
			else {
				slotLocal = this.params + this.body.locals().size();
				List<ValType> locals = new ArrayList<>(this.body.locals());
				locals.add(new ValType(0x7F, 0, false));
				WasmCodeModel.writeLocals(out, locals);
				int start = this.code.get(0).start;
				out.write(this.entry, start, producer.start - start);
				slots.read(out, this.keyLocal, slotLocal);
			}
			if (calling) {
				// The call through the table: what the arms handed on first, the
				// parameters, and the key's function where it is one of this type.
				out.write(Instruction.BLOCK);
				out.write(0x70);
				out.write(Instruction.GET_LOCAL);
				out.write(0);
				if (this.handedField >= 0) {
					out.write(Instruction.GC_PREFIX);
					out.write(Instruction.REF_CAST);
					WasmSections.writeS(out, this.keyStruct);
					out.write(Instruction.GC_PREFIX);
					out.write(Instruction.STRUCT_GET);
					WasmSections.writeU(out, this.keyStruct);
					WasmSections.writeU(out, this.handedField);
				}
				for (int i = 1; i < this.params; i++) {
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, i);
				}
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, slotLocal);
				out.write(TABLE_GET);
				out.write(0x00);
				out.write(Instruction.GC_PREFIX);
				out.write(Instruction.BR_ON_CAST_FAIL);
				out.write(0x01); // from a nullable reference to one that is not
				out.write(0x00);
				out.write(0x70);
				WasmSections.writeS(out, this.type);
				out.write(Instruction.RETURN_CALL_REF);
				WasmSections.writeU(out, this.type);
				out.write(Instruction.END);
				out.write(Instruction.DROP);
			}
			Instr outermost = this.code.get(this.first);
			out.write(this.entry, producer.start, outermost.start - producer.start);
			Instr block = this.code.get(this.innermost);
			boolean framed = count > 0 || chained || !selected.isEmpty() || this.defaultLanding != this.arms;
			if (framed) {
				for (int b = 0; b < count + 1 + shift; b++) {
					out.write(this.entry, block.start, block.end - block.start);
				}
				// A landing's label from inside the innermost block.
				int outside = count + shift;
				int[][] entries = new int[selected.size()][];
				for (int e = 0; e < entries.length; e++) {
					int at = selected.get(e)[1];
					entries[e] = new int[] { selected.get(e)[0],
							at < this.arms ? position[at] + shift : outside + at - this.arms };
				}
				int fallback = chained ? 0 : this.defaultLanding < this.arms ? position[this.defaultLanding] + shift
						: outside + this.defaultLanding - this.arms;
				selector(out, entries, fallback, this.keyLocal, Arrays.copyOfRange(this.entry, block.start, block.end));
				if (chained) {
					out.write(Instruction.END);
					for (Map.Entry<String, Integer> e : typed.entrySet()) {
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, slotLocal);
						out.write(TABLE_GET);
						out.write(0x00);
						out.write(Instruction.GC_PREFIX);
						out.write(Instruction.REF_TEST);
						WasmSections.writeS(out, Objects.requireNonNull(typeIndex.get(e.getKey())));
						out.write(Instruction.BR_IF);
						int at = e.getValue();
						WasmSections.writeU(out, at < this.arms ? position[at] : count + at - this.arms);
					}
					int label = this.defaultLanding < this.arms ? position[this.defaultLanding]
							: count + this.defaultLanding - this.arms;
					if (label != 0) {
						out.write(Instruction.BR);
						WasmSections.writeU(out, label);
					}
				}
				int index = 0;
				for (int s = kept.nextSetBit(0); s >= 0; s = kept.nextSetBit(s + 1)) {
					out.write(Instruction.END);
					segment(out, s, index++, count, position);
				}
				out.write(Instruction.END);
			}
			Instr end = this.code.get(outermost.match);
			out.write(this.entry, end.end, this.entry.length - end.end);
			return out.toByteArray();
		}

		// A kept segment's instructions, the labels that leave it renumbered: the block
		// of a kept segment behind it by that segment's new place, a block outside the
		// run by the blocks the run has now.
		private void segment(ByteArrayOutputStream out, int s, int index, int count, int[] position) {
			int from = from(s);
			int to = to(s);
			int nested = 0;
			for (int i = from; i < to; i++) {
				Instr in = this.code.get(i);
				int[] labels = labels(in);
				boolean leaving = false;
				for (int label : labels) {
					leaving |= label >= nested;
				}
				if (leaving) {
					int[] renamed = new int[labels.length];
					for (int l = 0; l < labels.length; l++) {
						int label = labels[l];
						if (label < nested) {
							renamed[l] = label;
							continue;
						}
						int target = s + 1 + label - nested;
						renamed[l] = nested + (target < this.arms ? position[target] - index - 1
								: count - index - 1 + target - this.arms);
					}
					relabeled(out, in, renamed);
				}
				else {
					out.write(this.entry, in.start, in.end - in.start);
				}
				if (in.isOpener()) {
					nested++;
				}
				else if (in.op == Instruction.END) {
					nested--;
				}
			}
		}

		// A branch with other labels.
		private void relabeled(ByteArrayOutputStream out, Instr in, int[] labels) {
			if (in.op == Instruction.TRY_TABLE) {
				WasmCodeModel.BlockType type = Objects.requireNonNull(in.blockType);
				out.write(Instruction.TRY_TABLE);
				out.write(this.entry, type.rawStart(), type.rawEnd() - type.rawStart());
				List<Catch> catches = Objects.requireNonNull(in.catches);
				WasmSections.writeU(out, catches.size());
				for (int c = 0; c < catches.size(); c++) {
					out.write(catches.get(c).kind());
					if (catches.get(c).kind() <= 0x01) {
						WasmSections.writeU(out, catches.get(c).tag());
					}
					WasmSections.writeU(out, labels[c]);
				}
				return;
			}
			@Nullable CastBranch cast = in.cast;
			if (cast != null) {
				out.write(Instruction.GC_PREFIX);
				WasmSections.writeU(out, in.sub);
				out.write((cast.fromNullable() ? 0x01 : 0) | (cast.toNullable() ? 0x02 : 0));
				WasmSections.writeU(out, labels[0]);
				WasmSections.writeS(out, cast.from());
				WasmSections.writeS(out, cast.to());
				return;
			}
			out.write(in.op);
			if (in.op == Instruction.BR_TABLE) {
				WasmSections.writeU(out, labels.length - 1);
			}
			for (int label : labels) {
				WasmSections.writeU(out, label);
			}
		}

		// The labels an instruction names, in the order it holds them.
		private static int[] labels(Instr in) {
			if (in.op == Instruction.BR || in.op == Instruction.BR_IF || in.isCastBranch()) {
				return new int[] { (int) in.a };
			}
			if (in.op == Instruction.BR_TABLE) {
				return Objects.requireNonNull(in.labels);
			}
			if (in.op == Instruction.TRY_TABLE) {
				List<Catch> catches = Objects.requireNonNull(in.catches);
				int[] labels = new int[catches.size()];
				for (int c = 0; c < labels.length; c++) {
					labels[c] = catches.get(c).label();
				}
				return labels;
			}
			return NONE;
		}

		private static final int[] NONE = new int[0];

	}

	// The selector over the keys left, each to its label, any other key to `fallback`:
	// the fewest bytes of a test a key (a run of keys to one label one test of its
	// bounds), of one table from the least key to the largest, and of the two in two
	// digits -- a table over the keys' upper bits to a block a page of 256 keys, each
	// page a table over its lower bits or its tests.
	private static void selector(ByteArrayOutputStream out, int[][] entries, int fallback, int keyLocal, byte[] block) {
		byte[] best = flat(entries, 0, entries.length, fallback, keyLocal, false, 0);
		if (entries.length > 1) {
			TreeMap<Integer, int[]> pages = new TreeMap<>();
			for (int e = 0; e < entries.length; e++) {
				int digit = entries[e][0] >>> 8;
				int[] bounds = pages.computeIfAbsent(digit, d -> new int[] { -1, 0 });
				if (bounds[0] < 0) {
					bounds[0] = e;
				}
				bounds[1] = e + 1;
			}
			int count = pages.size();
			if (count > 1 && pages.lastKey() - pages.firstKey() < 4 * best.length) {
				ByteArrayOutputStream paged = new UnsynchronizedByteArrayOutputStream();
				for (int b = 0; b < count; b++) {
					WasmSections.writeRaw(paged, block);
				}
				paged.write(Instruction.GET_LOCAL);
				WasmSections.writeU(paged, keyLocal);
				paged.write(Instruction.I32_CONST);
				paged.write(8);
				paged.write(Instruction.I32_SHR_U);
				int least = pages.firstKey();
				if (least != 0) {
					paged.write(Instruction.I32_CONST);
					WasmSections.writeS(paged, least);
					paged.write(Instruction.I32_SUB);
				}
				paged.write(Instruction.BR_TABLE);
				WasmSections.writeU(paged, pages.lastKey() - least + 1);
				int page = 0;
				for (int digit = least; digit <= pages.lastKey(); digit++) {
					WasmSections.writeU(paged, pages.containsKey(digit) ? page++ : count + fallback);
				}
				WasmSections.writeU(paged, count + fallback);
				page = 0;
				for (int[] bounds : pages.values()) {
					paged.write(Instruction.END);
					WasmSections.writeRaw(paged,
							flat(entries, bounds[0], bounds[1], fallback, keyLocal, true, count - 1 - page++));
				}
				if (paged.size() < best.length) {
					best = paged.toByteArray();
				}
			}
		}
		WasmSections.writeRaw(out, best);
	}

	// The selector over entries [from, to) in one digit: the fewer bytes of the tests
	// and of the table, every label past `open` blocks more. `page`: the keys are one
	// page of 256, so the table is over their lower bits, and the selector ends in a
	// branch whatever its fallback, another page's standing behind it.
	private static byte[] flat(int[][] entries, int from, int to, int fallback, int keyLocal, boolean page, int open) {
		ByteArrayOutputStream chain = new UnsynchronizedByteArrayOutputStream();
		for (int e = from; e < to;) {
			int run = e + 1;
			while (run < to && entries[run][1] == entries[e][1] && entries[run][0] == entries[run - 1][0] + 1) {
				run++;
			}
			chain.write(Instruction.GET_LOCAL);
			WasmSections.writeU(chain, keyLocal);
			chain.write(Instruction.I32_CONST);
			WasmSections.writeS(chain, entries[e][0]);
			if (run - e == 1) {
				chain.write(Instruction.I32_EQ);
			}
			else {
				chain.write(Instruction.I32_SUB);
				chain.write(Instruction.I32_CONST);
				WasmSections.writeS(chain, run - e);
				chain.write(Instruction.I32_LT_U);
			}
			chain.write(Instruction.BR_IF);
			WasmSections.writeU(chain, entries[e][1] + open);
			e = run;
		}
		if (page || fallback != 0) {
			chain.write(Instruction.BR);
			WasmSections.writeU(chain, fallback + open);
		}
		byte[] best = chain.toByteArray();
		if (to - from > 1) {
			int least = entries[from][0];
			int span = entries[to - 1][0] - least + 1;
			if (span <= 2L * best.length) {
				ByteArrayOutputStream table = new UnsynchronizedByteArrayOutputStream();
				table.write(Instruction.GET_LOCAL);
				WasmSections.writeU(table, keyLocal);
				int bias = least;
				if (page) {
					// the lower bits: no key of another page reaches this table
					table.write(Instruction.I32_CONST);
					WasmSections.writeS(table, 0xFF);
					table.write(Instruction.I32_AND);
					bias = least & 0xFF;
				}
				if (bias != 0) {
					table.write(Instruction.I32_CONST);
					WasmSections.writeS(table, bias);
					table.write(Instruction.I32_SUB);
				}
				table.write(Instruction.BR_TABLE);
				WasmSections.writeU(table, span);
				int e = from;
				for (int key = least; key < least + span; key++) {
					if (entries[e][0] == key) {
						WasmSections.writeU(table, entries[e++][1] + open);
					}
					else {
						WasmSections.writeU(table, fallback + open);
					}
				}
				WasmSections.writeU(table, fallback + open);
				if (table.size() < best.length) {
					best = table.toByteArray();
				}
			}
		}
		return best;
	}

	/**
	 * Follows a ladder's selector for one key: from the innermost block through the
	 * pieces that select again, to the segment it lands on.
	 */
	private static final class Follower {

		private final byte[] entry;

		private final List<Instr> code;

		private final int innermost;

		private final int blocks;

		private final boolean[] piece;

		private final int keyLocal;

		private final int handed;

		private final long[] steps;

		private final long[] stack = new long[64];

		private final int[] opened = new int[64];

		Follower(byte[] entry, List<Instr> code, int innermost, int blocks, boolean[] piece, int keyLocal, int handed,
				long[] steps) {
			this.entry = entry;
			this.code = code;
			this.innermost = innermost;
			this.blocks = blocks;
			this.piece = piece;
			this.keyLocal = keyLocal;
			this.handed = handed;
			this.steps = steps;
		}

		// The landing of a key: the block of the run it leaves by, counted from the
		// innermost; one from the run's own count on is a block outside. -1 where the
		// selector cannot be followed.
		int land(int key) {
			int current = 0;
			int ip = this.innermost + 1;
			int height = 0;
			int nested = 0;
			while (true) {
				if (--this.steps[0] < 0) {
					return -1;
				}
				Instr in = this.code.get(ip);
				int label = -1;
				switch (in.op) {
					case Instruction.GET_LOCAL -> {
						if (height == this.stack.length) {
							return -1;
						}
						this.stack[height++] = in.a == this.keyLocal ? key & 0xFFFFFFFFL : OPAQUE;
					}
					case Instruction.I32_CONST -> {
						if (height == this.stack.length) {
							return -1;
						}
						this.stack[height++] = in.a & 0xFFFFFFFFL;
					}
					case Instruction.I64_CONST -> {
						if (height == this.stack.length) {
							return -1;
						}
						this.stack[height++] = constant(in);
					}
					case Instruction.DROP -> {
						if (height == 0) {
							return -1;
						}
						height--;
					}
					case Instruction.I64_EXTEND_U_I32, Instruction.I32_WRAP_I64 -> {
						if (height < 1 || this.stack[height - 1] == OPAQUE) {
							return -1;
						}
						this.stack[height - 1] &= 0xFFFFFFFFL;
					}
					case Instruction.I32_SHR_U, Instruction.I32_AND, Instruction.I32_SUB, Instruction.I32_ADD,
							Instruction.I32_EQ, Instruction.I64_EQ, Instruction.I64_SUB -> {
						if (height < 2 || this.stack[height - 1] == OPAQUE || this.stack[height - 2] == OPAQUE) {
							return -1;
						}
						long b = this.stack[--height];
						long a = this.stack[height - 1];
						this.stack[height - 1] = switch (in.op) {
							case Instruction.I32_SHR_U -> a >>> (b & 31);
							case Instruction.I32_AND -> a & b;
							case Instruction.I32_SUB -> (a - b) & 0xFFFFFFFFL;
							case Instruction.I32_ADD -> (a + b) & 0xFFFFFFFFL;
							case Instruction.I64_SUB -> a - b;
							default -> a == b ? 1 : 0;
						};
					}
					case Instruction.BLOCK -> {
						if (nested == this.opened.length) {
							return -1;
						}
						this.opened[nested++] = ip;
					}
					case Instruction.END -> {
						if (nested > 0) {
							nested--;
						}
						else {
							label = 0;
						}
					}
					case Instruction.BR -> label = (int) in.a;
					case Instruction.BR_IF -> {
						if (height < 1 || this.stack[height - 1] == OPAQUE) {
							return -1;
						}
						if (this.stack[--height] != 0) {
							label = (int) in.a;
						}
					}
					case Instruction.BR_TABLE -> {
						if (height < 1 || this.stack[height - 1] == OPAQUE) {
							return -1;
						}
						long index = this.stack[--height] & 0xFFFFFFFFL;
						int[] labels = Objects.requireNonNull(in.labels);
						label = labels[index < labels.length - 1 ? (int) index : labels.length - 1];
					}
					default -> {
						return -1;
					}
				}
				if (label < 0) {
					ip++;
					continue;
				}
				// A transfer: nothing of the selector's own is left under what the
				// blocks hand on.
				if (in.op == Instruction.END && nested == 0 && height != 0) {
					return -1;
				}
				height = 0;
				if (label < nested) {
					ip = this.code.get(this.opened[nested - 1 - label]).match + 1;
					nested -= label + 1;
					continue;
				}
				int landing = current + label - nested;
				if (landing >= this.blocks - 1 || !this.piece[landing]) {
					return landing;
				}
				current = landing + 1;
				ip = this.code.get(this.innermost - landing).match + 1;
				nested = 0;
			}
		}

		// An i64.const's value.
		private long constant(Instr in) {
			long value = 0;
			int shift = 0;
			int at = in.start + 1;
			byte b;
			do {
				b = this.entry[at++];
				value |= (long) (b & 0x7F) << shift;
				shift += 7;
			}
			while ((b & 0x80) != 0);
			if (shift < 64 && (b & 0x40) != 0) {
				value |= -1L << shift;
			}
			return value;
		}

	}

	private static boolean isGc(Instr in, int sub) {
		return in.op == Instruction.GC_PREFIX && in.sub == sub;
	}

	private static boolean writes(Instr in) {
		return in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL;
	}

	// An instruction nothing in its frame runs behind.
	private static boolean transfers(Instr in) {
		return leaves(in) || in.op == Instruction.BR || in.op == Instruction.BR_TABLE;
	}

	// A transfer out of the function.
	private static boolean leaves(Instr in) {
		return in.op == Instruction.RETURN || in.op == Instruction.RETURN_CALL || in.op == Instruction.RETURN_CALL_REF
				|| in.op == Instruction.UNREACHABLE || in.op == Instruction.THROW || in.op == Instruction.THROW_REF;
	}

}
