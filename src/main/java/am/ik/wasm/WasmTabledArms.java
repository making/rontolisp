package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The arms of a {@code br_table} that each leave the function, through a table of
 * functions: a dispatch whose every arm ends in a {@code return}, a tail call or a trap
 * selects nothing the function goes on with, so the arm an index names can be a function
 * and the dispatch one {@code return_call_indirect}.
 *
 * <pre>
 * block .. block                         ;; one a label
 *   INDEX  br_table L0 .. Ln-1 Ld
 * end  ARM  end  ARM  ..  end  ARM
 * </pre>
 *
 * becomes
 *
 * <pre>
 * local.get 0 .. local.get k-1           ;; the function's own parameters
 * INDEX  local.tee $i  i32.const n  local.get $i  i32.const n  i32.lt_u  select
 * [i32.const BASE  i32.add]
 * return_call_indirect (type F) 0
 * </pre>
 *
 * with slot {@code BASE + i} of the module's one table the function of label {@code i}'s
 * arm and slot {@code BASE + n} the default's. Where the blocks hand values in and on
 * (what {@link WasmLadderArms} read once in front of them), those values are the call's
 * arguments in the place of the parameters, and {@code F} the type of a function taking
 * them. An arm that is exactly those arguments handed on to a tail call of a function of
 * that type is that function; any other is a function appended to the module, its
 * instructions the arm's, the same arm of two labels or two dispatches one function.
 * <p>
 * Where the blocks are bare, the arms may make the call themselves: two or more but the
 * default's pushing the same reads of locals and constants in front of a tail call of
 * functions of one type make that type the call's and those pushes its arguments,
 * whatever the function's own type -- a table over the keys of functions of none. The
 * default's arm no function of that type can be (it reads what the pushes do not) then
 * stays in the function behind the call, an index past the labels branching to it, where
 * no other label names it. Of the function's own call and the arms', the one of fewer
 * bytes.
 * <p>
 * An arm was a block, its instructions and a label where a slot is a function index, and
 * an engine that compiles a function at its first call compiled every arm of the
 * dispatcher for the one a call takes. A dispatch is taken where it is fewer bytes
 * through the table, and one that is not where it grows by a sixth of its bytes at most
 * and the ones that shrink pay for it: the module is smaller than it was, or as it was.
 * One is declined where an arm goes on in its function (a branch out, a fall into the
 * next arm), reads a local of the function that is neither an argument of the call nor
 * written by the arm first, or stands in a {@code try_table}, whose handlers a tail call
 * leaves. A test in front of the index that goes to the default's arm (a key that is no
 * fixnum) answers the default's slot. Behind this pass only {@link WasmKeyedFunctions},
 * {@link WasmTableParts}, {@link WasmOperandOrder}, {@link WasmFrameEnds},
 * {@link WasmOperandParams} and {@link WasmIndexOrder} read a module with a table; any
 * other leaves it as it is. The table {@link WasmKeyedCallees}
 * makes in front of this pass is the one the arms go on in, behind its slots: a module
 * has one table, of at most {@link #MAX_SLOTS} slots, and a dispatch that would pass them
 * stays as it is.
 */
public final class WasmTabledArms {

	private static final int SEC_IMPORT = 2;

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/** The fewest labels of a dispatch the pass weighs: below, a table never pays. */
	static final int MIN_LABELS = 8;

	/**
	 * The part of its own bytes a dispatch may grow by where the ones that shrink pay for
	 * it: a sixth. An arm that is a callee costs a byte or two more as a slot, and one of
	 * its own instructions what a function is more than an arm: of a Spring Boot
	 * program's dispatchers {@code equals} grows by a fiftieth, {@code hashCode}, more
	 * than half of whose arms are bodies moved into it, by 1,130 bytes of 7,510 -- which
	 * are 92,936 bytes of machine code at a request's first call of it. A larger part
	 * takes nothing a first request calls.
	 */
	private static final int PAID_PART = 6;

	/**
	 * The most slots the module's one table holds: what the pooling allocator of
	 * {@code wasmtime serve} gives a table by default, beside one table an instance
	 * (wasmtime 51: a table of 20,001 elements, or a second table, and the instance is
	 * refused).
	 */
	static final int MAX_SLOTS = 20_000;

	private WasmTabledArms() {
	}

	/**
	 * Rewrites every dispatch that is fewer bytes through a table, and then the ones that
	 * grow by a sixth of their bytes at most, the least part first, while what the first
	 * saved pays for them: the module is smaller than it was either way.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those dispatches through a table; the input itself when
	 * none pays or the module holds a table that is none of this pass's shape
	 */
	public static byte[] table(byte[] module) {
		List<Grown> grown = new ArrayList<>();
		byte[] paying = table(module, Set.of(), grown);
		if (paying.length >= module.length) {
			return module;
		}
		// The least growth beside its own bytes first.
		grown.sort(Comparator.comparingDouble(Grown::part));
		int credit = module.length - paying.length;
		Set<Place> paid = new HashSet<>();
		for (Grown g : grown) {
			if (g.growth() < credit && g.growth() * PAID_PART <= g.before()) {
				paid.add(g.place());
				credit -= g.growth();
			}
		}
		if (paid.isEmpty()) {
			return paying;
		}
		byte[] out = table(module, paid, new ArrayList<>());
		return out.length < module.length ? out : paying;
	}

	/** Where a dispatch stands: its function's body and its br_table's instruction. */
	private record Place(int body, int branch) {
	}

	/** A dispatch that is no fewer bytes through the table: how many more it is. */
	private record Grown(Place place, int growth, int before) {

		double part() {
			return (double) this.growth / this.before;
		}

	}

	// The module with the dispatches that shrink through a table and the ones paid for;
	// the others that could go through it are added to `grown`.
	private static byte[] table(byte[] module, Set<Place> paid, List<Grown> grown) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		@Nullable Section importSec = null;
		@Nullable Section elementSec = null;
		@Nullable Section tableSec = null;
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TABLE -> tableSec = s;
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
					// The table made here would not be the module's first.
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

		// A table the module holds already -- the callees of its ladders over one key,
		// WasmKeyedCallees -- is the one the arms go on in, behind its slots.
		int slotsBefore = tableSec == null ? 0 : slots(tableSec.payload());
		if (slotsBefore < 0) {
			return module;
		}
		Plan plan = new Plan(types, typeKeys, funcType, numImports + entries.size(), paid, grown, slotsBefore,
				WasmInstanceRoom.referenced(sections), WasmInstanceRoom.left(WasmInstanceRoom.globals(sections), 0));
		Map<Integer, byte[]> rewritten = new HashMap<>();
		for (int d = 0; d < entries.size(); d++) {
			byte[] entry = entries.get(d);
			if (!mayDispatch(entry)) {
				continue;
			}
			try {
				byte @Nullable [] out = plan.rewrite(entry, defTypeIdx[d], d);
				if (out != null) {
					rewritten.put(d, out);
				}
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
			}
		}
		if (rewritten.isEmpty()) {
			return module;
		}

		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypeIdx.length + plan.added.size());
		for (int t : defTypeIdx) {
			WasmSections.writeU(functions, t);
		}
		for (int t : plan.addedTypes) {
			WasmSections.writeU(functions, t);
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size() + plan.added.size());
		for (int d = 0; d < entries.size(); d++) {
			byte[] entry = rewritten.getOrDefault(d, entries.get(d));
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		for (byte[] entry : plan.added) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		byte[] table = tableOf(slotsBefore + plan.slots.size());
		ByteArrayOutputStream element = new UnsynchronizedByteArrayOutputStream();
		int[] p = { 0 };
		int segments = elementSec == null ? 0 : WasmSections.readU(elementSec.payload(), p);
		WasmSections.writeU(element, segments + 1);
		if (elementSec != null) {
			element.write(elementSec.payload(), p[0], elementSec.payload().length - p[0]);
		}
		element.write(0x00); // active, table 0, a vector of function indices
		element.write(Instruction.I32_CONST);
		WasmSections.writeS(element, slotsBefore);
		element.write(Instruction.END);
		WasmSections.writeU(element, plan.slots.size());
		for (int function : plan.slots) {
			WasmSections.writeU(element, function);
		}

		List<Section> rebuilt = new ArrayList<>(sections.size() + 2);
		boolean tableWritten = tableSec != null;
		boolean elementWritten = false;
		for (Section s : sections) {
			int id = s.id();
			if (!tableWritten && id != 0 && id != SEC_TYPE && id != SEC_IMPORT && id != SEC_FUNCTION) {
				rebuilt.add(new Section(SEC_TABLE, table));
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
				case SEC_TABLE -> rebuilt.add(new Section(SEC_TABLE, table));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	// A table section of one table of functions, of that many slots.
	static byte[] tableOf(int slots) {
		ByteArrayOutputStream table = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(table, 1);
		table.write(0x70); // funcref
		table.write(0x01); // a minimum and a maximum
		WasmSections.writeU(table, slots);
		WasmSections.writeU(table, slots);
		return table.toByteArray();
	}

	// The slots of a table section this pass can go on in: one table of functions of a
	// fixed size, as this pass and WasmKeyedCallees write it. -1 for any other.
	static int slots(byte[] payload) {
		int[] p = { 0 };
		if (WasmSections.readU(payload, p) != 1 || payload[p[0]++] != 0x70 || payload[p[0]++] != 0x01) {
			return -1;
		}
		int least = WasmSections.readU(payload, p);
		int most = WasmSections.readU(payload, p);
		return least == most && p[0] == payload.length ? least : -1;
	}

	// Whether a code entry can hold a dispatch worth weighing: a br_table's opcode among
	// its bytes (an immediate's byte reads as one too, so this only passes bodies by).
	static boolean mayDispatch(byte[] entry) {
		if (entry.length < 4 * MIN_LABELS) {
			return false;
		}
		for (byte b : entry) {
			if (b == Instruction.BR_TABLE) {
				return true;
			}
		}
		return false;
	}

	/**
	 * One arm of a dispatch: its instructions, the last the transfer that ends it, or the
	 * last before the function's end where it falls off it.
	 */
	private record Arm(int from, int to, boolean fallsOff) {
	}

	/**
	 * A dispatch found in a body, by its instructions' indices -- {@code guard} a
	 * {@code br_if} to the default's arm in front of the index, or -1 -- and the values
	 * its blocks hand in to each arm (none where they are bare).
	 */
	private record Site(int first, int last, int innermost, int guard, int branch, int[] labels, @Nullable Arm[] arms,
			List<ValType> handed) {
	}

	/**
	 * How a dispatch calls its arms: the type of the call, the arguments it finds on the
	 * stack (the values the blocks handed in) or pushes itself (the function's
	 * parameters, or the instructions {@code [pushFrom, pushTo)} the arms push in front
	 * of their tail calls), and which of the function's locals an arm may read as which
	 * argument.
	 */
	private record Call(int type, int arguments, boolean pushed, Map<Integer, Integer> argumentOf, int pushFrom,
			int pushTo) {

		Call(int type, int arguments, boolean pushed, Map<Integer, Integer> argumentOf) {
			this(type, arguments, pushed, argumentOf, -1, -1);
		}

		/** Whether the arguments are what the arms push themselves. */
		boolean armsPush() {
			return this.pushFrom >= 0;
		}

	}

	/**
	 * A dispatch through the table as it would be written: its bytes, what the module
	 * gains by them, and the functions and slots it adds.
	 */
	private record Candidate(byte[] out, int bytes, int before, int type, List<byte[]> fresh,
			Map<ArmKey, Integer> freshByBody, List<Integer> slots) {
	}

	/**
	 * What an arm pushes in front of its tail call -- the bytes of locals' reads and of
	 * constants -- and the identity of the callee's type.
	 */
	private record Pushes(byte[] bytes, String typeKey) {

		@Override
		public boolean equals(Object other) {
			return other instanceof Pushes p && p.typeKey.equals(this.typeKey) && Arrays.equals(p.bytes, this.bytes);
		}

		@Override
		public int hashCode() {
			return 31 * this.typeKey.hashCode() + Arrays.hashCode(this.bytes);
		}

	}

	/** What the module gains as dispatches are taken. */
	private static final class Plan {

		private final TypeSection types;

		private final String[] typeKeys;

		private final int[] funcType;

		private final int functionsBefore;

		/** The appended functions' code entries and types, in index order. */
		final List<byte[]> added = new ArrayList<>();

		final List<Integer> addedTypes = new ArrayList<>();

		/** The table's slots: a function index each. */
		final List<Integer> slots = new ArrayList<>();

		private final Map<ArmKey, Integer> addedByBody = new HashMap<>();

		/** The dispatches that grow and are taken. */
		private final Set<Place> paid;

		/** The ones that would grow and are not. */
		private final List<Grown> grown;

		/** The slots the module's table holds in front of this pass's. */
		private final int slotsBefore;

		/** The functions the module imports or names by anything but a call. */
		private final BitSet referenced;

		/** The most of them its instance has room for ({@link WasmInstanceRoom}). */
		private final int mostReferenced;

		Plan(TypeSection types, String[] typeKeys, int[] funcType, int functionsBefore, Set<Place> paid,
				List<Grown> grown, int slotsBefore, BitSet referenced, int mostReferenced) {
			this.slotsBefore = slotsBefore;
			this.referenced = referenced;
			this.mostReferenced = mostReferenced;
			this.types = types;
			this.typeKeys = typeKeys;
			this.funcType = funcType;
			this.functionsBefore = functionsBefore;
			this.paid = paid;
			this.grown = grown;
		}

		// The entry with each dispatch that pays through the table, or null.
		byte @Nullable [] rewrite(byte[] entry, int type, int function) {
			Body body = WasmCodeModel.decode(entry, this.types);
			List<Instr> code = body.code();
			FuncType signature = this.types.func(type);
			int params = signature.params().size();
			int scratch = params + body.locals().size();
			List<ValType> locals = new ArrayList<>(body.locals());
			locals.add(new ValType(0x7F, 0, false));
			ByteArrayOutputStream localsOut = new UnsynchronizedByteArrayOutputStream();
			WasmCodeModel.writeLocals(localsOut, locals);
			int localsGrowth = localsOut.size() - code.get(0).start;

			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int copied = code.get(0).start;
			boolean any = false;
			int[] frames = new int[16];
			int depth = 0;
			for (int i = 0; i < code.size(); i++) {
				Instr in = code.get(i);
				if (in.isOpener()) {
					if (depth == frames.length) {
						frames = Arrays.copyOf(frames, depth * 2);
					}
					frames[depth++] = i;
					continue;
				}
				if (in.op == Instruction.END) {
					if (in.match >= 0) {
						depth--;
					}
					continue;
				}
				if (in.op != Instruction.BR_TABLE) {
					continue;
				}
				@Nullable Site site = site(code, frames, depth, i);
				if (site == null) {
					continue;
				}
				byte @Nullable [] dispatch = dispatch(entry, body, site, type, scratch, any ? 0 : localsGrowth,
						new Place(function, i));
				if (dispatch == null) {
					continue;
				}
				out.write(entry, copied, code.get(site.first()).start - copied);
				out.write(dispatch, 0, dispatch.length);
				copied = code.get(site.last()).end;
				any = true;
				// The frames of the dispatch are gone with it; the scan goes on behind
				// its last arm, in the frame around it.
				depth -= site.arms().length;
				i = site.last();
			}
			if (!any) {
				return null;
			}
			out.write(entry, copied, entry.length - copied);
			ByteArrayOutputStream whole = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeRaw(whole, localsOut.toByteArray());
			WasmSections.writeRaw(whole, out.toByteArray());
			return whole.toByteArray();
		}

		// The dispatch a br_table heads, where its labels are the blocks opened one
		// after another in front of its index, each of one block type that hands on what
		// it takes, and each arm a label names leaves the function.
		private @Nullable Site site(List<Instr> code, int[] frames, int depth, int branch) {
			int[] labels = Objects.requireNonNull(code.get(branch).labels);
			if (labels.length - 1 < MIN_LABELS) {
				return null;
			}
			int arms = 0;
			for (int label : labels) {
				arms = Math.max(arms, label + 1);
			}
			if (depth < arms) {
				return null;
			}
			for (int f = 0; f < depth; f++) {
				if (code.get(frames[f]).op == Instruction.TRY_TABLE) {
					return null;
				}
			}
			int innermost = frames[depth - 1];
			BlockType handing = Objects.requireNonNull(code.get(innermost).blockType);
			if (!handing.params().equals(handing.results())) {
				return null;
			}
			for (int j = 0; j < arms; j++) {
				int opener = frames[depth - 1 - j];
				Instr block = code.get(opener);
				BlockType blockType = Objects.requireNonNull(block.blockType);
				if (opener != innermost - j || block.op != Instruction.BLOCK
						|| !blockType.params().equals(handing.params())
						|| !blockType.results().equals(handing.results())) {
					return null;
				}
			}
			if (code.get(innermost).match != branch + 1 || branch == innermost + 1) {
				return null;
			}
			// In front of the index, at most one test that goes to the default's arm (a
			// key that is no fixnum): the default's slot is its index.
			int guard = -1;
			for (int i = innermost + 1; i < branch; i++) {
				Instr in = code.get(i);
				if (in.op == Instruction.BR_IF && guard < 0 && in.a == labels[labels.length - 1]) {
					guard = i;
				}
				else if (!straight(in)) {
					return null;
				}
			}
			if (guard == innermost + 1 || guard == branch - 1) {
				return null;
			}
			List<ValType> handed = handing.params();
			if (!handed.isEmpty() || guard >= 0) {
				// The test and the index are computed over the values the blocks hand on,
				// none of which they may take, and leave one value each.
				int from = innermost + 1;
				if (guard >= 0) {
					int @Nullable [] test = stack(code, from, guard, 0);
					if (test == null || test[0] < 0 || test[1] != 1) {
						return null;
					}
					from = guard + 1;
				}
				int @Nullable [] index = stack(code, from, branch, 0);
				if (index == null || index[0] < 0 || index[1] != 1) {
					return null;
				}
			}
			// Where the last arm ends at the latest: the end, or the else, of the frame
			// around the dispatch.
			int bound = code.size() - 1;
			if (depth > arms) {
				Instr around = code.get(frames[depth - 1 - arms]);
				bound = around.elseIndex > branch ? around.elseIndex : around.match;
			}
			boolean[] named = new boolean[arms];
			for (int label : labels) {
				named[label] = true;
			}
			@Nullable Arm[] found = new Arm[arms];
			int last = -1;
			for (int j = 0; j < arms; j++) {
				if (!named[j]) {
					// No label comes to it and the arm in front of it leaves: never run.
					continue;
				}
				int from = code.get(innermost - j).match + 1;
				int end = j < arms - 1 ? code.get(innermost - j - 1).match : bound;
				int transfer = -1;
				int nested = 0;
				for (int i = from; i < end; i++) {
					Instr in = code.get(i);
					if (in.isOpener()) {
						nested++;
					}
					else if (in.op == Instruction.END) {
						nested--;
					}
					else if (nested == 0 && transfers(in)) {
						transfer = i;
						break;
					}
				}
				if (transfer < 0) {
					// Only the last arm may fall off, off the function's end, and with
					// nothing handed in left under what it answers.
					if (j < arms - 1 || from == end || !handed.isEmpty() || !endsTheFunction(code, end)) {
						return null;
					}
					found[j] = new Arm(from, end - 1, true);
					last = end - 1;
					continue;
				}
				if (!leaves(code.get(transfer))) {
					return null;
				}
				found[j] = new Arm(from, transfer, false);
				if (j == arms - 1) {
					last = transfer;
				}
			}
			if (last < 0) {
				return null;
			}
			return new Site(innermost - (arms - 1), last, innermost, guard, branch, labels, found, handed);
		}

		// How the dispatch calls its arms, or null where no type of the module is a
		// function of the values handed in.
		private @Nullable Call call(Body body, Site site, int type) {
			List<Instr> code = body.code();
			FuncType signature = this.types.func(type);
			Map<Integer, Integer> argumentOf = new HashMap<>();
			if (site.handed().isEmpty()) {
				for (int i = 0; i < signature.params().size(); i++) {
					argumentOf.put(i, i);
				}
				return new Call(type, signature.params().size(), true, argumentOf);
			}
			int callType = -1;
			FuncType wanted = new FuncType(site.handed(), signature.results());
			for (int t = 0; t < this.types.count() && callType < 0; t++) {
				if (wanted.equals(this.types.types().get(t)) && this.types.groupSize()[this.types.groupOf()[t]] == 1) {
					callType = t;
				}
			}
			if (callType < 0) {
				return null;
			}
			// The values in front of the blocks, the last first: one a bare read of a
			// local stands for that local in an arm, while the index does not write it.
			int at = site.first() - 1;
			for (int i = site.handed().size() - 1; i >= 0 && at >= 0; i--) {
				Instr in = code.get(at);
				if (in.op == Instruction.GET_LOCAL) {
					argumentOf.put((int) in.a, i);
					at--;
				}
				else if (at >= 2 && in.op == Instruction.GC_PREFIX && in.sub == Instruction.STRUCT_GET
						&& code.get(at - 1).op == Instruction.GC_PREFIX && code.get(at - 1).sub == Instruction.REF_CAST
						&& code.get(at - 2).op == Instruction.GET_LOCAL) {
					// a field read: one value, which no local stands for
					at -= 3;
				}
				else {
					break;
				}
			}
			for (int i = site.innermost() + 1; i < site.branch(); i++) {
				Instr in = code.get(i);
				if (in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
					argumentOf.remove((int) in.a);
				}
			}
			return new Call(callType, site.handed().size(), false, argumentOf);
		}

		// The dispatch's bytes through the table, its slots and functions added to the
		// plan; or null, the plan as it was, where an arm cannot be a function or the
		// table is more bytes and nothing pays for it. Of the two calls a dispatch of
		// bare blocks can make -- the function's own type over its parameters, and the
		// call its arms make themselves (ownCall) -- the one of fewer bytes.
		private byte @Nullable [] dispatch(byte[] entry, Body body, Site site, int type, int scratch, int localsGrowth,
				Place place) {
			@Nullable Candidate best = null;
			@Nullable Call call = call(body, site, type);
			if (call != null) {
				best = candidate(entry, body, site, type, scratch, localsGrowth, call);
			}
			@Nullable Call own = site.handed().isEmpty() ? ownCall(entry, body.code(), site) : null;
			if (own != null) {
				@Nullable Candidate other = candidate(entry, body, site, type, scratch, localsGrowth, own);
				if (other != null && (best == null || other.bytes() < best.bytes())) {
					best = other;
				}
			}
			if (best == null) {
				return null;
			}
			int growth = best.bytes() - best.before();
			if (growth >= 0 && !this.paid.contains(place)) {
				// No fewer bytes: taken where the dispatches that shrink pay for it and
				// it is small beside what an engine no longer compiles for one arm.
				this.grown.add(new Grown(place, growth, best.before()));
				return null;
			}
			this.addedByBody.putAll(best.freshByBody());
			for (byte[] function : best.fresh()) {
				this.added.add(function);
				this.addedTypes.add(best.type());
			}
			this.slots.addAll(best.slots());
			best.slots().forEach(this.referenced::set);
			return best.out();
		}

		// The dispatch through the table by one call, or null where an arm cannot be a
		// function of the call's type or the table has no room for its slots. Where the
		// arms push their own arguments and the default's arm cannot be such a function,
		// it stays in the function behind a test of the index, if no other label names
		// it.
		private @Nullable Candidate candidate(byte[] entry, Body body, Site site, int type, int scratch,
				int localsGrowth, Call call) {
			List<Instr> code = body.code();
			int params = this.types.func(type).params().size();
			int[] labels = site.labels();
			int count = labels.length - 1;
			int defaultArm = labels[count];
			@Nullable Arm[] arms = site.arms();
			int[] armFunction = new int[arms.length];
			List<byte[]> fresh = new ArrayList<>();
			Map<ArmKey, Integer> freshByBody = new HashMap<>();
			int bytes = 0;
			boolean inline = false;
			for (int j = 0; j < arms.length; j++) {
				@Nullable Arm arm = arms[j];
				if (arm == null) {
					continue;
				}
				int direct = handedOn(entry, code, arm, call);
				if (direct >= 0) {
					armFunction[j] = direct;
					continue;
				}
				byte @Nullable [] function = function(entry, body, arm, call, this.types.func(type).params());
				if (function == null) {
					if (call.armsPush() && j == defaultArm && !namedBefore(labels, defaultArm)) {
						inline = true;
						continue;
					}
					return null;
				}
				ArmKey key = new ArmKey(this.typeKeys[call.type()], function);
				@Nullable Integer known = this.addedByBody.get(key);
				if (known == null) {
					known = freshByBody.get(key);
				}
				if (known == null) {
					known = this.functionsBefore + this.added.size() + fresh.size();
					freshByBody.put(key, known);
					fresh.add(function);
					bytes += size(function.length) + function.length + size(call.type());
				}
				armFunction[j] = known;
			}
			int slotCount = inline ? count : count + 1;
			int base = this.slotsBefore + this.slots.size();
			if (base + slotCount > MAX_SLOTS) {
				return null;
			}
			BitSet named = (BitSet) this.referenced.clone();
			Arrays.stream(labels, 0, slotCount).forEach(label -> named.set(armFunction[label]));
			if (named.cardinality() > this.mostReferenced) {
				return null;
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			if (inline) {
				// block TEST br_if 0 INDEX local.tee $i i32.const n i32.ge_u br_if 0
				// PUSHES local.get $i return_call_indirect end DEFAULT
				out.write(Instruction.BLOCK);
				out.write(0x40);
				guardedIndex(out, entry, code, site);
				out.write(Instruction.TEE_LOCAL);
				WasmSections.writeU(out, scratch);
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, count);
				out.write(Instruction.I32_GE_U);
				out.write(Instruction.BR_IF);
				out.write(0x00);
				pushes(out, entry, code, call);
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, scratch);
				slot(out, base, call);
				out.write(Instruction.END);
				Arm arm = Objects.requireNonNull(arms[defaultArm]);
				out.write(entry, code.get(arm.from()).start, code.get(arm.to()).end - code.get(arm.from()).start);
			}
			else {
				if (call.armsPush()) {
					if (pushesFirst(code, site, call)) {
						pushes(out, entry, code, call);
						index(out, entry, code, site, count);
						out.write(Instruction.TEE_LOCAL);
						WasmSections.writeU(out, scratch);
					}
					else {
						index(out, entry, code, site, count);
						out.write(Instruction.SET_LOCAL);
						WasmSections.writeU(out, scratch);
						pushes(out, entry, code, call);
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, scratch);
					}
				}
				else if (!call.pushed() || argumentsFirst(code, site, params)) {
					if (call.pushed()) {
						for (int i = 0; i < params; i++) {
							out.write(Instruction.GET_LOCAL);
							WasmSections.writeU(out, i);
						}
					}
					index(out, entry, code, site, count);
					out.write(Instruction.TEE_LOCAL);
					WasmSections.writeU(out, scratch);
				}
				else {
					index(out, entry, code, site, count);
					out.write(Instruction.SET_LOCAL);
					WasmSections.writeU(out, scratch);
					for (int i = 0; i < params; i++) {
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, i);
					}
					out.write(Instruction.GET_LOCAL);
					WasmSections.writeU(out, scratch);
				}
				// An index past the labels is the default's slot, as br_table has it.
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, count);
				out.write(Instruction.GET_LOCAL);
				WasmSections.writeU(out, scratch);
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, count);
				out.write(Instruction.I32_LT_U);
				out.write(Instruction.SELECT);
				slot(out, base, call);
			}
			bytes += out.size() + localsGrowth;
			List<Integer> slots = new ArrayList<>(slotCount);
			for (int i = 0; i < slotCount; i++) {
				slots.add(armFunction[labels[i]]);
				bytes += size(armFunction[labels[i]]);
			}
			int before = code.get(site.last()).end - code.get(site.first()).start;
			return new Candidate(out.toByteArray(), bytes, before, call.type(), fresh, freshByBody, slots);
		}

		// The slot's index past the table's slots in front of the dispatch's, and the
		// call through it.
		private static void slot(ByteArrayOutputStream out, int base, Call call) {
			if (base != 0) {
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, base);
				out.write(Instruction.I32_ADD);
			}
			out.write(Instruction.RETURN_CALL_INDIRECT);
			WasmSections.writeU(out, call.type());
			out.write(0x00); // the table
		}

		// Whether a label but the last names the arm.
		private static boolean namedBefore(int[] labels, int arm) {
			for (int i = 0; i < labels.length - 1; i++) {
				if (labels[i] == arm) {
					return true;
				}
			}
			return false;
		}

		// Whether the function's parameters can be pushed in front of the index: the
		// index writes none of them.
		private static boolean argumentsFirst(List<Instr> code, Site site, int params) {
			for (int i = site.innermost() + 1; i < site.branch(); i++) {
				Instr in = code.get(i);
				if ((in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) && in.a < params) {
					return false;
				}
			}
			return true;
		}

		// Whether what the arms push can be pushed in front of the index: the index
		// writes
		// no local they read, and where they read a global, calls nothing and writes no
		// global.
		private static boolean pushesFirst(List<Instr> code, Site site, Call call) {
			boolean globals = false;
			java.util.Set<Long> read = new java.util.HashSet<>();
			for (int i = call.pushFrom(); i < call.pushTo(); i++) {
				Instr in = code.get(i);
				if (in.op == Instruction.GET_LOCAL) {
					read.add(in.a);
				}
				else if (in.op == Instruction.GET_GLOBAL) {
					globals = true;
				}
			}
			for (int i = site.innermost() + 1; i < site.branch(); i++) {
				Instr in = code.get(i);
				if ((in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) && read.contains(in.a)) {
					return false;
				}
				if (globals && (in.op == Instruction.CALL || in.op == Instruction.CALL_INDIRECT
						|| in.op == Instruction.CALL_REF || in.op == Instruction.SET_GLOBAL)) {
					return false;
				}
			}
			return true;
		}

		// What the arms push in front of their tail calls, as they push it.
		private static void pushes(ByteArrayOutputStream out, byte[] entry, List<Instr> code, Call call) {
			if (call.pushFrom() < call.pushTo()) {
				int from = code.get(call.pushFrom()).start;
				out.write(entry, from, code.get(call.pushTo()).start - from);
			}
		}

		// The index as the dispatch computed it, a test in front of it going to the block
		// around it (the default's arm behind it).
		private static void guardedIndex(ByteArrayOutputStream out, byte[] entry, List<Instr> code, Site site) {
			int from = code.get(site.innermost() + 1).start;
			int to = code.get(site.branch()).start;
			if (site.guard() < 0) {
				out.write(entry, from, to - from);
				return;
			}
			Instr guard = code.get(site.guard());
			out.write(entry, from, guard.start - from);
			out.write(Instruction.BR_IF);
			out.write(0x00);
			out.write(entry, guard.end, to - guard.end);
		}

		// The call the arms make themselves, where the dispatch's blocks are bare: the
		// commonest of the arms but the default's that push the function's locals or
		// constants in front of a tail call -- those pushes and the callee's type --,
		// where two arms or more are it. Each such arm is its callee's slot, whatever the
		// function's own type; any other arm a function of the callee's type, the values
		// pushed its parameters. Null where no two arms push alike.
		private @Nullable Call ownCall(byte[] entry, List<Instr> code, Site site) {
			int[] labels = site.labels();
			int defaultArm = labels[labels.length - 1];
			@Nullable Arm[] arms = site.arms();
			Map<Pushes, Integer> counts = new HashMap<>();
			@Nullable Pushes best = null;
			int bestCount = 0;
			int bestArm = -1;
			for (int j = 0; j < arms.length; j++) {
				@Nullable Arm arm = arms[j];
				if (arm == null || j == defaultArm) {
					continue;
				}
				@Nullable Pushes pushes = pushes(entry, code, arm);
				if (pushes == null) {
					continue;
				}
				int n = counts.merge(pushes, 1, Integer::sum);
				if (n > bestCount) {
					best = pushes;
					bestCount = n;
					bestArm = j;
				}
			}
			if (best == null || bestCount < 2) {
				return null;
			}
			Arm arm = Objects.requireNonNull(arms[bestArm]);
			Map<Integer, Integer> argumentOf = new HashMap<>();
			for (int i = arm.from(); i < arm.to(); i++) {
				Instr in = code.get(i);
				if (in.op == Instruction.GET_LOCAL) {
					argumentOf.putIfAbsent((int) in.a, i - arm.from());
				}
			}
			int callee = (int) code.get(arm.to()).a;
			return new Call(this.funcType[callee], arm.to() - arm.from(), true, argumentOf, arm.from(), arm.to());
		}

		// What an arm pushes in front of a tail call -- nothing but locals' reads and
		// constants, as many values as its callee takes -- or null.
		private @Nullable Pushes pushes(byte[] entry, List<Instr> code, Arm arm) {
			if (arm.fallsOff() || code.get(arm.to()).op != Instruction.RETURN_CALL) {
				return null;
			}
			for (int i = arm.from(); i < arm.to(); i++) {
				if (!pushesOne(code.get(i))) {
					return null;
				}
			}
			int calleeType = this.funcType[(int) code.get(arm.to()).a];
			if (this.types.func(calleeType).params().size() != arm.to() - arm.from()) {
				return null;
			}
			int from = code.get(arm.from()).start;
			return new Pushes(Arrays.copyOfRange(entry, from, code.get(arm.to()).start), this.typeKeys[calleeType]);
		}

		// An instruction that pushes one value and does nothing else.
		private static boolean pushesOne(Instr in) {
			return switch (in.op) {
				case Instruction.GET_LOCAL, Instruction.GET_GLOBAL, Instruction.I32_CONST, Instruction.I64_CONST,
						Instruction.F32_CONST, Instruction.F64_CONST, Instruction.REF_NULL, Instruction.REF_FUNC ->
					true;
				default -> false;
			};
		}

		// The index as the dispatch computed it; where a test in front of it went to the
		// default's arm, the default's slot for a value the test takes.
		private static void index(ByteArrayOutputStream out, byte[] entry, List<Instr> code, Site site, int count) {
			int from = code.get(site.innermost() + 1).start;
			int to = code.get(site.branch()).start;
			if (site.guard() < 0) {
				out.write(entry, from, to - from);
				return;
			}
			Instr guard = code.get(site.guard());
			out.write(entry, from, guard.start - from);
			out.write(Instruction.IF);
			out.write(0x7F); // i32
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, count);
			out.write(Instruction.ELSE);
			out.write(entry, guard.end, to - guard.end);
			out.write(Instruction.END);
		}

		// The function an arm hands the call's arguments on to, in a tail call of the
		// call's type: the parameters it pushes itself, what the arms push where the
		// call is theirs, or nothing where the blocks handed them in. Else -1.
		private int handedOn(byte[] entry, List<Instr> code, Arm arm, Call call) {
			if (call.armsPush()) {
				if (arm.fallsOff() || code.get(arm.to()).op != Instruction.RETURN_CALL) {
					return -1;
				}
				int from = code.get(arm.from()).start;
				int to = code.get(arm.to()).start;
				int pushedFrom = code.get(call.pushFrom()).start;
				int pushedTo = code.get(call.pushTo()).start;
				if (!Arrays.equals(entry, from, to, entry, pushedFrom, pushedTo)) {
					return -1;
				}
				int callee = (int) code.get(arm.to()).a;
				return this.typeKeys[this.funcType[callee]].equals(this.typeKeys[call.type()]) ? callee : -1;
			}
			int pushes = call.pushed() ? call.arguments() : 0;
			if (arm.fallsOff() || arm.to() - arm.from() != pushes || code.get(arm.to()).op != Instruction.RETURN_CALL) {
				return -1;
			}
			for (int i = 0; i < pushes; i++) {
				Instr get = code.get(arm.from() + i);
				if (get.op != Instruction.GET_LOCAL || get.a != i) {
					return -1;
				}
			}
			int callee = (int) code.get(arm.to()).a;
			return this.typeKeys[this.funcType[callee]].equals(this.typeKeys[call.type()]) ? callee : -1;
		}

		// An arm as the code entry of a function of the call's type: its instructions,
		// behind the arguments pushed again where the blocks handed them in and the arm
		// takes one; a local of the dispatcher an argument stands for that argument, any
		// other the arm's own, which it must write before it reads. Null where it
		// branches out of itself or reads another local of the dispatcher.
		private byte @Nullable [] function(byte[] entry, Body body, Arm arm, Call call, List<ValType> params) {
			List<Instr> code = body.code();
			List<ValType> locals = new ArrayList<>();
			Map<Integer, Integer> local = new HashMap<>();
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int from = arm.from();
			int to = arm.to();
			int results = this.types.func(call.type()).results().size();
			int start = 0;
			if (!call.pushed()) {
				// The values handed in stood under the arm's own: again, unless the arm
				// never reaches under what it pushes itself, and but the last ones it
				// begins by dropping.
				int @Nullable [] own = stack(code, from, to, 0);
				if (own == null || own[0] < 0 || !reaches(code.get(to), own[1], results)) {
					start = call.arguments();
					while (start > 0 && from < to && code.get(from).op == Instruction.DROP) {
						start--;
						from++;
					}
					for (int i = 0; i < start; i++) {
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, i);
					}
				}
			}
			if (!arm.fallsOff() && code.get(to).op == Instruction.RETURN) {
				int @Nullable [] left = stack(code, from, to, start);
				if (left != null && left[0] >= 0 && left[1] == results) {
					// What is left where it returns is the results: the function's end
					// answers them.
					to--;
				}
			}
			int nested = 0;
			for (int i = from; i <= to; i++) {
				Instr in = code.get(i);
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
				else if (in.isBranch()) {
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
					@Nullable Integer own = local.get((int) in.a);
					if (own == null) {
						own = call.argumentOf().get((int) in.a);
					}
					if (own == null) {
						// Its first use a write every later one follows: the value the
						// dispatcher left in it is never read.
						if (in.op == Instruction.GET_LOCAL || nested != 0) {
							return null;
						}
						own = call.arguments() + locals.size();
						local.put((int) in.a, own);
						locals.add(in.a < params.size() ? params.get((int) in.a)
								: body.locals().get((int) in.a - params.size()));
					}
					out.write(in.op);
					WasmSections.writeU(out, own);
					continue;
				}
				out.write(entry, in.start, in.end - in.start);
			}
			out.write(Instruction.END);
			ByteArrayOutputStream function = new UnsynchronizedByteArrayOutputStream();
			WasmCodeModel.writeLocals(function, locals);
			WasmSections.writeRaw(function, out.toByteArray());
			return function.toByteArray();
		}

		// Whether the transfer ending an arm finds what it takes among the arm's own
		// values, `height` of them: a return its results, a tail call its arguments.
		private boolean reaches(Instr transfer, int height, int results) {
			return switch (transfer.op) {
				case Instruction.RETURN -> height >= results;
				case Instruction.RETURN_CALL ->
					height >= this.types.func(this.funcType[(int) transfer.a]).params().size();
				case Instruction.UNREACHABLE -> true;
				default -> false;
			};
		}

		private int @Nullable [] stack(List<Instr> code, int from, int to, int start) {
			return WasmTabledArms.stack(code, from, to, start, this.types, this.funcType);
		}

		private static boolean straight(Instr in) {
			return !in.isOpener() && !transfers(in) && !in.isConditionalBranch() && in.op != Instruction.ELSE
					&& in.op != Instruction.END;
		}

		// An instruction nothing in its frame runs behind.
		private static boolean transfers(Instr in) {
			return leaves(in) || in.op == Instruction.BR || in.op == Instruction.BR_TABLE;
		}

		// A transfer out of the function.
		private static boolean leaves(Instr in) {
			return in.op == Instruction.RETURN || in.op == Instruction.RETURN_CALL
					|| in.op == Instruction.RETURN_CALL_REF || in.op == Instruction.UNREACHABLE
					|| in.op == Instruction.THROW || in.op == Instruction.THROW_REF;
		}

		// Whether nothing but the ends of the frames around it stands from an
		// instruction to the function's end: a value left there is the function's.
		private static boolean endsTheFunction(List<Instr> code, int from) {
			for (int i = from; i < code.size(); i++) {
				if (code.get(i).op != Instruction.END) {
					return false;
				}
			}
			return true;
		}

		private static int size(int value) {
			int bytes = 1;
			int v = value;
			while ((v >>>= 7) != 0) {
				bytes++;
			}
			return bytes;
		}

	}

	// The least and the last count of values on the stack over the instructions
	// [from, to), counted from `start`; null where an instruction is none this count
	// knows.
	static int @Nullable [] stack(List<Instr> code, int from, int to, int start, TypeSection types, int[] funcType) {
		int height = start;
		int least = start;
		for (int i = from; i < to; i++) {
			Instr in = code.get(i);
			int pops;
			int pushes;
			if (in.op >= 0x45 && in.op <= 0xC4) {
				pops = WasmCodeModel.numericPops(in.op);
				pushes = 1;
			}
			else if (in.op >= 0x28 && in.op <= 0x35) {
				pops = 1; // a load
				pushes = 1;
			}
			else {
				switch (in.op) {
					case Instruction.GET_LOCAL, Instruction.GET_GLOBAL, Instruction.I32_CONST, Instruction.I64_CONST,
							Instruction.F32_CONST, Instruction.F64_CONST, Instruction.REF_NULL,
							Instruction.REF_FUNC -> {
						pops = 0;
						pushes = 1;
					}
					case Instruction.SET_LOCAL, Instruction.SET_GLOBAL, Instruction.DROP -> {
						pops = 1;
						pushes = 0;
					}
					case Instruction.TEE_LOCAL, Instruction.REF_IS_NULL -> {
						pops = 1;
						pushes = 1;
					}
					case Instruction.REF_EQ -> {
						pops = 2;
						pushes = 1;
					}
					case Instruction.SELECT -> {
						pops = 3;
						pushes = 1;
					}
					case Instruction.CALL -> {
						FuncType callee = types.func(funcType[(int) in.a]);
						pops = callee.params().size();
						pushes = callee.results().size();
					}
					case Instruction.GC_PREFIX -> {
						if (in.sub == 0x00 && types.types().get((int) in.a) instanceof StructType made) {
							pops = made.fields().size(); // struct.new
						}
						else if (in.sub == 0x02 || in.sub == 0x03 || in.sub == 0x04 || in.sub == 0x0F
								|| (in.sub >= 0x14 && in.sub <= 0x17) || in.sub == 0x1C || in.sub == 0x1D
								|| in.sub == 0x1E) {
							// a field read, a length, a test, a cast, a fixnum boxed
							// or
							// read: one value for one
							pops = 1;
						}
						else {
							return null;
						}
						pushes = 1;
					}
					default -> {
						return null;
					}
				}
			}
			height -= pops;
			least = Math.min(least, height);
			height += pushes;
		}
		return new int[] { least, height };
	}

	/** An appended function by what it is: its type's identity and its code entry. */
	private record ArmKey(String typeKey, byte[] body) {

		@Override
		public boolean equals(Object other) {
			return other instanceof ArmKey k && k.typeKey.equals(this.typeKey) && Arrays.equals(k.body, this.body);
		}

		@Override
		public int hashCode() {
			return 31 * this.typeKey.hashCode() + Arrays.hashCode(this.body);
		}

	}

}
