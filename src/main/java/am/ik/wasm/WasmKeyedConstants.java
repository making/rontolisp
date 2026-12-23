package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The constants the arms of a dispatch push, a table by the key.
 * <p>
 * A {@code br_table}'s arms are often the same instructions but for one
 * {@code i32.const}: a table over keys whose arms each make an instance of their own
 * layout, or a closure of their own code. Here one arm reads that constant from the
 * linear memory by the table's index, which a local keeps, for all of them:
 * {@code local.get $i; call R}, {@code R} a function a dispatch reading its table. An arm
 * of ten bytes becomes an entry of two, which the pack of the initial memory behind this
 * pass ({@link WasmDataPack}) takes with the rest.
 *
 * <pre>
 * INDEX  br_table 0 1 2 ..             INDEX  local.tee $i  br_table 0 0 2 ..
 * end  i32.const 58628  return_call F      end  local.get $i  call R  return_call F
 * end  i32.const 58640  return_call F  =&gt;  end  unreachable
 * end  ..                                  end  ..
 * </pre>
 *
 * Which arms are one: {@link WasmDispatchArms}. The entry of a key of no such arm repeats
 * the one in front of it, which nothing reads. An entry is two bytes -- the constant
 * itself, or its distance from the least one over the power of two they all share -- or
 * four where two hold none of these. The tables stand in the room the caller gives: bytes
 * of the linear memory nothing of the module reads or writes.
 * <p>
 * A dispatch is rewritten where that is fewer bytes, the one saving the most first while
 * the room lasts, and where those arms are a tenth of its arms or more: a dispatch whose
 * arms call functions of their own but for a few is {@link WasmTabledArms}' whole, which
 * one with an arm reading the index is not.
 */
public final class WasmKeyedConstants {

	/** The bytes of a constant's entry, but where two do not hold it. */
	public static final int ENTRY_BYTES = 2;

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/** The part of a dispatch's arms that must read its table. */
	private static final int LEAST_PART = 10;

	/** The read of a constant: a local and a call, two bytes and three. */
	private static final int READ_BYTES = 5;

	/**
	 * What a table costs beside its entries: a segment, its reader, the index's local.
	 */
	private static final int TABLE_BYTES = 32;

	private static final FuncType READER = new FuncType(List.of(ValType.I32), List.of(ValType.I32));

	private static final WasmDispatchArms.Operands CONSTANTS = new WasmDispatchArms.Operands() {
		@Override
		public @Nullable String without(Instr in) {
			return in.op == Instruction.I32_CONST ? "" : null;
		}

		@Override
		public int readBytes(Instr in) {
			return READ_BYTES;
		}
	};

	private WasmKeyedConstants() {
	}

	/**
	 * A dispatch whose constants a table holds.
	 *
	 * @param body the function's place among the bodies
	 * @param arms its arms
	 * @param first the least key the table holds
	 * @param values the constants by the keys from it on
	 * @param entry how the table holds them
	 * @param saved the bytes that saves
	 */
	private record Site(int body, WasmDispatchArms.Site arms, int first, int[] values, Entry entry, int saved) {
	}

	/** A table as it is written: its entries' bytes and the function reading one. */
	private record Table(byte[] entries, byte[] reader) {
	}

	/**
	 * How a table's constants are written.
	 *
	 * @param bytes the bytes of an entry
	 * @param base what is taken from a constant first
	 * @param shift the zero bits left out of what remains
	 */
	private record Entry(int bytes, int base, int shift) {

		// Two bytes where they hold every constant.
		static Entry of(int[] values) {
			long least = Arrays.stream(values).min().orElseThrow();
			long most = Arrays.stream(values).max().orElseThrow();
			if (least >= 0 && most <= 0xffff) {
				return new Entry(ENTRY_BYTES, 0, 0);
			}
			int differing = 0;
			for (int value : values) {
				differing |= value - (int) least;
			}
			int shift = most - least > 0xffff ? Integer.numberOfTrailingZeros(differing) : 0;
			return most - least >> shift <= 0xffff ? new Entry(ENTRY_BYTES, (int) least, shift) : new Entry(4, 0, 0);
		}

	}

	/**
	 * Rewrites every dispatch that is fewer bytes with its arms' constants in a table.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param from the first address of the linear memory the tables may take: bytes
	 * nothing of the module reads or writes
	 * @param to the address behind the last
	 * @param packed whether the initial memory is packed behind this pass
	 * ({@link WasmDataPack}): an entry that repeats costs next to nothing then
	 * @return the module with those dispatches rewritten; the input itself when none is
	 */
	public static byte[] table(byte[] module, int from, int to, boolean packed) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable Section dataSec = WasmSections.find(sections, SEC_DATA);
		if (typeSec == null || functionSec == null || codeSec == null || dataSec == null) {
			return module;
		}
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int bodies = entries.size();
		if (bodies != defTypeIdx.length) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<Site> sites = sites(entries, types, packed);
		// The one saving the most first, while the room lasts.
		sites.sort(Comparator.comparingInt((Site s) -> -s.saved()));
		int readerBase = WasmSections.importedFunctionCount(module) + bodies;
		ByteArrayOutputStream data = new UnsynchronizedByteArrayOutputStream();
		List<byte[]> readers = new ArrayList<>();
		Map<Integer, Map<WasmDispatchArms.Site, WasmDispatchArms.Read>> taken = new HashMap<>();
		int start = from + 1 & ~1;
		for (Site site : sites) {
			@Nullable Table table = table(site, start + data.size(), to);
			if (table != null) {
				taken.computeIfAbsent(site.body(), k -> new LinkedHashMap<>())
					.put(site.arms(), by(readerBase + readers.size()));
				readers.add(table.reader());
				WasmSections.writeRaw(data, table.entries());
			}
		}
		if (readers.isEmpty()) {
			return module;
		}
		int readerType = readerType(types);
		byte[] typePayload = readerType < types.count() ? typeSec.payload()
				: WasmSections.appendTypes(typeSec.payload(), List.of(WasmCodeModel.encodeFuncType(READER)));
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, bodies + readers.size());
		for (int type : defTypeIdx) {
			WasmSections.writeU(functions, type);
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies + readers.size());
		for (int d = 0; d < bodies; d++) {
			@Nullable Map<WasmDispatchArms.Site, WasmDispatchArms.Read> of = taken.get(d);
			byte[] entry = of == null ? entries.get(d)
					: WasmDispatchArms.rewritten(entries.get(d), types, types.func(defTypeIdx[d]).params().size(), of);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		for (byte[] reader : readers) {
			WasmSections.writeU(functions, readerType);
			WasmSections.writeU(code, reader.length);
			WasmSections.writeRaw(code, reader);
		}
		int[] p = { 0 };
		int segments = WasmSections.readU(dataSec.payload(), p);
		ByteArrayOutputStream datas = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(datas, segments + 1);
		datas.write(dataSec.payload(), p[0], dataSec.payload().length - p[0]);
		datas.write(0x00); // active, memory 0
		datas.write(Instruction.I32_CONST);
		WasmSections.writeS(datas, start);
		datas.write(Instruction.END);
		WasmSections.writeU(datas, data.size());
		WasmSections.writeRaw(datas, data.toByteArray());
		ByteArrayOutputStream count = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(count, segments + 1);
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> new Section(SEC_TYPE, typePayload);
				case SEC_FUNCTION -> new Section(SEC_FUNCTION, functions.toByteArray());
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				case SEC_DATA -> new Section(SEC_DATA, datas.toByteArray());
				case SEC_DATA_COUNT -> new Section(SEC_DATA_COUNT, count.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

	private static List<Site> sites(List<byte[]> entries, TypeSection types, boolean packed) {
		List<List<WasmDispatchArms.Site>> found = WasmDispatchArms.sites(entries, types, CONSTANTS);
		List<Site> sites = new ArrayList<>();
		for (int d = 0; d < found.size(); d++) {
			for (WasmDispatchArms.Site arms : found.get(d)) {
				Site site = site(d, arms, packed);
				if (site.saved() > 0 && arms.arms() * LEAST_PART >= arms.of()) {
					sites.add(site);
				}
			}
		}
		return sites;
	}

	private static Site site(int body, WasmDispatchArms.Site arms, boolean packed) {
		NavigableMap<Integer, Integer> held = arms.operands();
		int first = held.firstKey();
		int[] values = new int[held.lastKey() - first + 1];
		int gaps = 0;
		for (int k = 0; k < values.length; k++) {
			@Nullable Integer value = held.get(first + k);
			if (value == null && held.containsKey(first + k - 1)) {
				gaps++;
			}
			values[k] = value != null ? value : values[k - 1];
		}
		Entry as = Entry.of(values);
		// Packed, the keys between are a match of what stands in front of them.
		int table = TABLE_BYTES + as.bytes() * (packed ? held.size() + gaps : values.length);
		return new Site(body, arms, first, values, as, arms.saved() - table);
	}

	// The type of the readers: one of the module's, or the one behind its last.
	private static int readerType(TypeSection types) {
		for (int t = 0; t < types.count(); t++) {
			if (READER.equals(types.types().get(t)) && types.groupSize()[types.groupOf()[t]] == 1) {
				return t;
			}
		}
		return types.count();
	}

	// The table of a dispatch at an address, or null where the room does not hold it.
	private static @Nullable Table table(Site site, int address, int to) {
		Entry as = site.entry();
		// The address the entry of the key 0 would have.
		int origin = address - site.first() * as.bytes();
		if (origin < 0 || address + site.values().length * as.bytes() > to) {
			return null;
		}
		ByteArrayOutputStream entries = new UnsynchronizedByteArrayOutputStream();
		for (int value : site.values()) {
			int entry = value - as.base() >>> as.shift();
			for (int b = 0; b < as.bytes(); b++) {
				entries.write(entry >>> 8 * b);
			}
		}
		ByteArrayOutputStream reader = new UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(reader);
		w.writeUnsignedLeb128(0); // no locals
		w.write(Instruction.GET_LOCAL, 0);
		w.write(Instruction.I32_CONST, as.bytes() >> 1);
		w.write(Instruction.I32_SHL);
		w.write(as.bytes() == ENTRY_BYTES ? Instruction.I32_LOAD16_U : Instruction.I32_LOAD, 1);
		w.writeUnsignedLeb128(origin);
		if (as.shift() != 0) {
			w.write(Instruction.I32_CONST, as.shift());
			w.write(Instruction.I32_SHL);
		}
		if (as.base() != 0) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(as.base());
			w.write(Instruction.I32_ADD);
		}
		w.write(Instruction.END);
		return new Table(entries.toByteArray(), reader.toByteArray());
	}

	// local.get $i call READER
	private static WasmDispatchArms.Read by(int reader) {
		return (in, index) -> {
			ByteArrayOutputStream read = new UnsynchronizedByteArrayOutputStream();
			read.write(Instruction.GET_LOCAL);
			WasmSections.writeU(read, index);
			read.write(Instruction.CALL);
			WasmSections.writeU(read, reader);
			return read.toByteArray();
		};
	}

}
