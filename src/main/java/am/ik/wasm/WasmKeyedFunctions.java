package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.stream.IntStream;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The functions the arms of a dispatch name, a table by the key: what
 * {@link WasmKeyedConstants} does with a constant, over the module's table of functions.
 * <p>
 * The arms of a {@code br_table} that push the same and call functions of one type, or
 * hand functions of one type to one callee, are one arm that calls, or reads, the slot of
 * the table's index, which a local keeps:
 *
 * <pre>
 * INDEX  br_table 0 1 2 3 ..          INDEX  local.tee $i  br_table 0 0 2 2 ..
 * end  local.get 1  return_call F     end  local.get 1
 *                                          local.get $i  i32.const B  i32.add  return_call_indirect T
 * end  local.get 1  return_call G  =&gt; end  unreachable
 * end  ref.func X  return_call H      end  local.get $i  i32.const B  i32.add  table.get 0
 *                                          ref.cast (ref TX)  return_call H
 * end  ref.func Y  return_call H      end  unreachable
 * </pre>
 *
 * Which arms are one: {@link WasmDispatchArms}. An arm becomes the two or three bytes of
 * a function's index in the element section. The slot of a key of no such arm is read by
 * nothing here, so another dispatch's stands in it where one fits: each takes the least
 * {@code B} its keys' slots are free at. This is what {@link WasmTabledArms}, which it
 * runs behind, leaves: a dispatch with an arm that is no function of the call's
 * arguments, such as the default's where it reads the key. The table is the one those
 * passes made, or the module's first; its slots and the functions it names stay in the
 * room an instance has ({@link WasmTabledArms#MAX_SLOTS}, {@link WasmInstanceRoom}).
 */
public final class WasmKeyedFunctions {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int TABLE_GET = 0x25;

	/** The most free slots written as a function: a segment more is as many bytes. */
	private static final int MAX_GAP = 7;

	/** A slot's index: a local, the first slot's number, their sum. */
	private static final int INDEX_BYTES = 6;

	/** An indirect call's type and table, or a read of the table and the cast of it. */
	private static final int USE_BYTES = 5;

	/**
	 * What a dispatch costs beside its functions' indices: its key's local, a slot or two
	 * left free.
	 */
	private static final int MORE_BYTES = 8;

	/** A slot that holds nothing. */
	private static final int NONE = -1;

	private static final int NO_ROOM = Integer.MIN_VALUE;

	private WasmKeyedFunctions() {
	}

	/**
	 * A dispatch whose functions the table holds.
	 *
	 * @param body the function's place among the bodies
	 * @param arms its arms
	 * @param saved the bytes fewer
	 */
	private record Site(int body, WasmDispatchArms.Site arms, int saved) {
	}

	/** A module's functions, by the types they are of. */
	private record Functions(int[] types, String[] typeKeys) implements WasmDispatchArms.Operands {

		@Override
		public @Nullable String without(Instr in) {
			return in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL || in.op == Instruction.REF_FUNC
					? (char) in.op + this.typeKeys[this.types[(int) in.a]] : null;
		}

		@Override
		public int readBytes(Instr in) {
			return INDEX_BYTES + USE_BYTES;
		}

		// local.get $i i32.const BASE i32.add, and the use of that slot
		WasmDispatchArms.Read from(int base) {
			return (in, index) -> {
				ByteArrayOutputStream read = new UnsynchronizedByteArrayOutputStream();
				WasmWriter w = new WasmWriter(read);
				w.write(Instruction.GET_LOCAL);
				w.writeUnsignedLeb128(index);
				if (base != 0) {
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(base);
					w.write(Instruction.I32_ADD);
				}
				int type = this.types[(int) in.a];
				if (in.op == Instruction.REF_FUNC) {
					w.write(TABLE_GET, 0);
					w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
					w.writeSignedLeb128(type);
				}
				else {
					w.write(in.op == Instruction.CALL ? Instruction.CALL_INDIRECT : Instruction.RETURN_CALL_INDIRECT);
					w.writeUnsignedLeb128(type);
					w.writeUnsignedLeb128(0); // the table
				}
				return read.toByteArray();
			};
		}

	}

	/**
	 * Rewrites every dispatch that is fewer bytes with its arms' functions in the table.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those dispatches rewritten; the input itself when none is
	 * or the module holds a table that is none of these passes'
	 */
	public static byte[] table(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable Section tableSec = WasmSections.find(sections, SEC_TABLE);
		@Nullable Section elementSec = WasmSections.find(sections, SEC_ELEMENT);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		int before = tableSec == null ? 0 : WasmTabledArms.slots(tableSec.payload());
		@Nullable List<ElementSegment> segments = elementSec == null ? new ArrayList<>()
				: WasmSections.parseElements(elementSec.payload());
		int[] funcType = functionTypes(WasmSections.find(sections, SEC_IMPORT), functionSec);
		if (before < 0 || segments == null || funcType == null) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int bodies = entries.size();
		int imports = funcType.length - bodies;
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		Functions functions = new Functions(funcType, WasmBodyFolder.typeEquivalenceKeys(typeSec.payload()));
		BitSet referenced = WasmInstanceRoom.referenced(sections);
		referenced.set(imports);
		int most = WasmInstanceRoom.left(WasmInstanceRoom.globals(sections), 0);
		Map<Integer, Map<WasmDispatchArms.Site, WasmDispatchArms.Read>> taken = new HashMap<>();
		int[] slots = new int[WasmTabledArms.MAX_SLOTS];
		Arrays.fill(slots, NONE);
		int count = before;
		// The one saving the most first, while the room lasts.
		List<Site> sites = sites(entries, types, functions);
		sites.sort(Comparator.comparingInt((Site s) -> -s.saved()));
		for (Site site : sites) {
			NavigableMap<Integer, Integer> held = site.arms().operands();
			int base = base(held.navigableKeySet(), slots, before, count);
			BitSet named = (BitSet) referenced.clone();
			held.values().forEach(named::set);
			if (base == NO_ROOM || named.cardinality() > most) {
				continue;
			}
			referenced = named;
			held.forEach((key, function) -> slots[base + key] = function);
			count = Math.max(count, base + held.lastKey() + 1);
			taken.computeIfAbsent(site.body(), k -> new LinkedHashMap<>()).put(site.arms(), functions.from(base));
		}
		if (taken.isEmpty()) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies);
		for (int d = 0; d < bodies; d++) {
			@Nullable Map<WasmDispatchArms.Site, WasmDispatchArms.Read> of = taken.get(d);
			byte[] entry = of == null ? entries.get(d) : WasmDispatchArms.rewritten(entries.get(d), types,
					types.func(funcType[imports + d]).params().size(), of);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections);
		// The function the module names most fills the slots left between.
		hold(segments, slots, before, count, imports);
		WasmSections.put(rebuilt, new Section(SEC_TABLE, WasmTabledArms.tableOf(count)));
		WasmSections.put(rebuilt, new Section(SEC_ELEMENT, WasmSections.elementPayload(segments)));
		WasmSections.put(rebuilt, new Section(SEC_CODE, code.toByteArray()));
		// The blocks of the arms gone.
		byte[] out = WasmUntargetedBlocks.unwrap(WasmSections.assemble(rebuilt));
		return out.length < module.length ? out : module;
	}

	// The type of every function, or null where the module imports a table.
	private static int @Nullable [] functionTypes(@Nullable Section importSec, Section functionSec) {
		List<Integer> of = new ArrayList<>();
		if (importSec != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_TABLE) {
					return null;
				}
				if (e.kind() == WasmSections.KIND_FUNC) {
					of.add(e.refs().get(0).index());
				}
			}
		}
		for (int type : WasmSections.parseFunctionSection(functionSec.payload())) {
			of.add(type);
		}
		return of.stream().mapToInt(Integer::intValue).toArray();
	}

	private static List<Site> sites(List<byte[]> entries, TypeSection types, Functions functions) {
		List<List<WasmDispatchArms.Site>> found = WasmDispatchArms.sites(entries, types, functions);
		List<Site> sites = new ArrayList<>();
		for (int d = 0; d < found.size(); d++) {
			for (WasmDispatchArms.Site arms : found.get(d)) {
				int saved = arms.saved() - MORE_BYTES
						- arms.operands().values().stream().mapToInt(WasmSections::sizeU).sum();
				if (saved > 0) {
					sites.add(new Site(d, arms, saved));
				}
			}
		}
		return sites;
	}

	// What stands between a dispatch's keys and their slots: free ones, from `before` on,
	// those that leave the fewest bytes of free slots between.
	private static int base(NavigableSet<Integer> keys, int[] slots, int before, int count) {
		int best = NO_ROOM;
		int least = Integer.MAX_VALUE;
		int last = Math.min(count + MAX_GAP, slots.length - 1 - keys.last() + keys.first());
		for (int first = before; first <= last; first++) {
			int base = first - keys.first();
			if (keys.stream().allMatch(key -> slots[base + key] == NONE)) {
				int bytes = gapBytes(keys, slots, base, before, Math.max(count, base + keys.last() + 1));
				if (bytes < least) {
					least = bytes;
					best = base;
				}
			}
		}
		return best;
	}

	// The bytes of the slots left free up to one, those of the keys taken.
	private static int gapBytes(NavigableSet<Integer> keys, int[] slots, int base, int before, int to) {
		BitSet taken = new BitSet();
		keys.forEach(key -> taken.set(base + key));
		int bytes = 0;
		int gap = 0;
		for (int k = before; k < to; k++) {
			if (slots[k] == NONE && !taken.get(k)) {
				gap++;
			}
			else {
				bytes += Math.min(gap, MAX_GAP);
				gap = 0;
			}
		}
		return bytes;
	}

	// The slots from `before` on as segments, the first behind the one that ends there: a
	// few free slots hold a function of a short index, many nothing.
	private static void hold(List<ElementSegment> segments, int[] slots, int before, int count, int filler) {
		int from = before;
		while (from < count) {
			int to = from;
			for (int k = from; k < count && k - to <= MAX_GAP; k++) {
				if (slots[k] != NONE) {
					Arrays.fill(slots, to, k, filler);
					to = k + 1;
				}
			}
			int first = from;
			int[] functions = Arrays.copyOfRange(slots, from, to);
			int joined = IntStream.range(0, segments.size())
				.filter(s -> !segments.get(s).declares()
						&& segments.get(s).offset() + segments.get(s).funcs().length == first)
				.findFirst()
				.orElse(NONE);
			if (joined == NONE) {
				segments.add(new ElementSegment(from, functions));
			}
			else {
				segments.set(joined,
						new ElementSegment(segments.get(joined).offset(),
								IntStream.concat(Arrays.stream(segments.get(joined).funcs()), Arrays.stream(functions))
									.toArray()));
			}
			from = to;
			while (from < count && slots[from] == NONE) {
				from++;
			}
		}
	}

}
