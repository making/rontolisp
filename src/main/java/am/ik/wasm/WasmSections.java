package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * Byte-level toolbox for a core WebAssembly module's sections: framing
 * ({@link #parseSections}/{@link #assemble}), per-section parsers, the instruction walk
 * that records every function and type index immediate ({@link #scanBody}), the
 * function-reference rewriters shared by the whole-module passes, and the LEB128
 * primitives under all of it. {@link WasmTreeShaker} (reachability),
 * {@code WasmBodyFolder} (duplicate-body folding), {@code WasmCallForwarding} and,
 * through {@code WasmCodeModel}, {@code WasmRefTypeFolder} are all built on this class
 * and on nothing else of each other's.
 * <p>
 * The instruction encoding understood here is the finite subset the rontolisp backends
 * emit, enumerated in {@link #scanInstr}; an unrecognized opcode makes a scan throw
 * rather than silently mis-frame a module.
 */
public final class WasmSections {

	private WasmSections() {
	}

	// The section ids this class needs by name (the walkers take ids from callers).
	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_DATA = 11;

	private static final int SEC_TAG = 13;

	// Import / export descriptor kinds.
	static final int KIND_FUNC = 0x00;

	static final int KIND_TABLE = 0x01;

	static final int KIND_MEM = 0x02;

	static final int KIND_GLOBAL = 0x03;

	record Section(int id, byte[] payload) {
	}

	/** How an index immediate is encoded, hence how a rewritten one must be written. */
	enum RefKind {

		/** A function index (unsigned LEB): a {@code call} / {@code ref.func} operand. */
		FUNC,
		/** A type index encoded as an unsigned LEB (an instruction's {@code typeidx}). */
		TYPE_U,
		/** A type index encoded as a signed s33 (a {@code heaptype} or a blocktype). */
		TYPE_S,
		/**
		 * A global index (unsigned LEB): a {@code global.get} / {@code global.set}
		 * operand, in a function body or in another global's initializer.
		 */
		GLOBAL,
		/**
		 * A data segment index (unsigned LEB): the {@code array.new_data} /
		 * {@code array.init_data} / {@code memory.init} / {@code data.drop} operand of a
		 * finished module's body.
		 */
		DATA

	}

	/**
	 * An index immediate to rewrite: the byte range it occupies in the buffer it was
	 * scanned from, and the old index it holds. Refs are produced by a single forward
	 * walk, so a ref list is always ascending by {@code start} -- which is what
	 * {@code WasmTreeShaker.applyRefs} relies on.
	 */
	record Ref(int start, int end, int index, RefKind kind) {
	}

	/**
	 * A {@code call}/{@code ref.func} site within a function body: the operand byte range
	 * and its old target.
	 */
	record CallSite(int operandStart, int operandEnd, int target) {
	}

	/**
	 * Counts the module's imported functions (they precede the defined functions in the
	 * function index space, so a code-section walk needs this to place its entries).
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the number of function imports
	 */
	public static int importedFunctionCount(byte[] module) {
		@Nullable Section importSec = find(parseSections(module), SEC_IMPORT);
		if (importSec == null) {
			return 0;
		}
		int count = 0;
		for (ImportEntry e : parseImports(importSec.payload())) {
			if (e.kind == KIND_FUNC) {
				count++;
			}
		}
		return count;
	}

	/**
	 * Whether the module declares an exception tag: a shaken module that does not can
	 * neither throw one nor catch one by its tag.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return whether it has a tag section
	 */
	public static boolean hasTags(byte[] module) {
		return find(parseSections(module), SEC_TAG) != null;
	}

	/**
	 * Counts the module's functions, the imported ones and the defined ones: the size of
	 * its function index space.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the number of functions
	 */
	public static int functionCount(byte[] module) {
		List<Section> sections = parseSections(module);
		int count = 0;
		@Nullable Section importSec = find(sections, SEC_IMPORT);
		if (importSec != null) {
			for (ImportEntry e : parseImports(importSec.payload())) {
				if (e.kind == KIND_FUNC) {
					count++;
				}
			}
		}
		@Nullable Section functionSec = find(sections, 3);
		return functionSec == null ? count : count + readU(functionSec.payload(), new int[] { 0 });
	}

	// The name a custom section carries, or null when its payload is not even a valid
	// name.
	static @Nullable String customSectionName(byte[] payload) {
		if (payload.length == 0) {
			return null;
		}
		int[] p = { 0 };
		int len = readU(payload, p);
		if (len < 0 || p[0] + len > payload.length) {
			return null;
		}
		return new String(payload, p[0], len, java.nio.charset.StandardCharsets.UTF_8);
	}

	static List<Section> parseSections(byte[] module) {
		List<Section> sections = new ArrayList<>();
		int[] p = { 8 }; // skip "\0asm" + version
		while (p[0] < module.length) {
			int id = module[p[0]++] & 0xff;
			int size = readU(module, p);
			byte[] payload = slice(module, p[0], p[0] + size);
			p[0] += size;
			sections.add(new Section(id, payload));
		}
		return sections;
	}

	static byte[] assemble(List<Section> sections) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write('\0');
		writeRaw(out, "asm".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		writeRaw(out, new byte[] { 1, 0, 0, 0 });
		for (Section s : sections) {
			out.write(s.id());
			writeU(out, s.payload().length);
			writeRaw(out, s.payload());
		}
		return out.toByteArray();
	}

	static @Nullable Section find(List<Section> sections, int id) {
		for (Section s : sections) {
			if (s.id() == id) {
				return s;
			}
		}
		return null;
	}

	/** The non-custom sections by id, in the order a module has them. */
	private static final List<Integer> ORDER = List.of(1, 2, 3, 4, 5, 13, 6, 7, 8, 9, 12, 10, 11);

	/**
	 * Puts a section in the place of the one of its id, or where a module without one has
	 * it.
	 * @param sections a module's sections
	 * @param section the section
	 */
	static void put(List<Section> sections, Section section) {
		int at = 0;
		for (int i = 0; i < sections.size(); i++) {
			int id = sections.get(i).id();
			if (id == section.id()) {
				sections.set(i, section);
				return;
			}
			if (id != 0 && ORDER.indexOf(id) < ORDER.indexOf(section.id())) {
				at = i + 1;
			}
		}
		sections.add(at, section);
	}

	/**
	 * One {@code rectype} entry of the type section: its byte span within the payload,
	 * the type indices it defines ({@code typeCount} consecutive indices from
	 * {@code firstTypeIndex} -- more than one for a {@code rec} group), and every type
	 * index its own definition mentions.
	 */
	record TypeEntry(int start, int end, int firstTypeIndex, int typeCount, List<Ref> refs) {
	}

	static List<TypeEntry> parseTypeSection(byte[] payload) {
		int[] p = { 0 };
		int count = readU(payload, p);
		List<TypeEntry> entries = new ArrayList<>();
		int typeIndex = 0;
		for (int i = 0; i < count; i++) {
			int start = p[0];
			List<Ref> refs = new ArrayList<>();
			int members;
			if ((payload[p[0]] & 0xff) == 0x4E) { // rec group
				p[0]++;
				members = readU(payload, p);
				for (int k = 0; k < members; k++) {
					scanSubType(payload, p, refs);
				}
			}
			else {
				members = 1;
				scanSubType(payload, p, refs);
			}
			entries.add(new TypeEntry(start, p[0], typeIndex, members, refs));
			typeIndex += members;
		}
		return entries;
	}

	/**
	 * Where a type's composite type starts in the type section, past its {@code sub}
	 * prefix.
	 * @param payload the type section's payload
	 * @param typeIndex a type index
	 * @return the offset of its {@code comptype} tag, -1 where the section defines no
	 * such type
	 */
	static int compTypeStart(byte[] payload, int typeIndex) {
		int[] p = { 0 };
		int count = readU(payload, p);
		int index = 0;
		List<Ref> ignored = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			int members = 1;
			if ((payload[p[0]] & 0xff) == 0x4E) {
				p[0]++;
				members = readU(payload, p);
			}
			for (int k = 0; k < members; k++, index++) {
				if (index == typeIndex) {
					int b = payload[p[0]] & 0xff;
					if (b == 0x50 || b == 0x4F) {
						p[0]++;
						int supertypes = readU(payload, p);
						for (int s = 0; s < supertypes; s++) {
							readU(payload, p);
						}
					}
					return p[0];
				}
				scanSubType(payload, p, ignored);
			}
		}
		return -1;
	}

	/**
	 * Steps over one value type.
	 * @param buf the bytes
	 * @param p the position, advanced past the value type
	 */
	static void skipValType(byte[] buf, int[] p) {
		scanValType(buf, p, new ArrayList<>());
	}

	// subtype := 0x50 vec(typeidx) comptype | 0x4F vec(typeidx) comptype | comptype
	private static void scanSubType(byte[] buf, int[] p, List<Ref> refs) {
		int b = buf[p[0]] & 0xff;
		if (b == 0x50 || b == 0x4F) {
			p[0]++;
			int supertypes = readU(buf, p);
			for (int i = 0; i < supertypes; i++) {
				recordTypeIdx(buf, p, refs);
			}
		}
		scanCompType(buf, p, refs);
	}

	// comptype := 0x60 functype | 0x5E arraytype | 0x5F structtype
	private static void scanCompType(byte[] buf, int[] p, List<Ref> refs) {
		int b = buf[p[0]++] & 0xff;
		switch (b) {
			case 0x60 -> { // func
				int params = readU(buf, p);
				for (int i = 0; i < params; i++) {
					scanValType(buf, p, refs);
				}
				int results = readU(buf, p);
				for (int i = 0; i < results; i++) {
					scanValType(buf, p, refs);
				}
			}
			case 0x5E -> scanFieldType(buf, p, refs); // array
			case 0x5F -> { // struct
				int fields = readU(buf, p);
				for (int i = 0; i < fields; i++) {
					scanFieldType(buf, p, refs);
				}
			}
			default -> throw new IllegalStateException(String.format("WasmSections: unhandled comptype tag 0x%02X", b));
		}
	}

	// fieldtype := storagetype mut; storagetype := valtype | i8 (0x78) | i16 (0x77)
	private static void scanFieldType(byte[] buf, int[] p, List<Ref> refs) {
		int b = buf[p[0]] & 0xff;
		if (b == 0x78 || b == 0x77) {
			p[0]++;
		}
		else {
			scanValType(buf, p, refs);
		}
		p[0]++; // mutability
	}

	record ImportEntry(int kind, byte[] raw, List<Ref> refs) {
	}

	static List<ImportEntry> parseImports(byte[] payload) {
		List<ImportEntry> entries = new ArrayList<>();
		int[] p = { 0 };
		int count = readU(payload, p);
		for (int i = 0; i < count; i++) {
			int start = p[0];
			List<Ref> refs = new ArrayList<>();
			skipName(payload, p); // module
			skipName(payload, p); // name
			int kind = payload[p[0]++] & 0xff;
			switch (kind) {
				case KIND_FUNC -> recordTypeIdx(payload, p, refs); // typeidx
				case KIND_TABLE -> {
					scanValType(payload, p, refs); // element reftype
					skipLimits(payload, p);
				}
				case KIND_MEM -> skipLimits(payload, p);
				case KIND_GLOBAL -> {
					scanValType(payload, p, refs);
					p[0]++; // mutability
				}
				default -> throw new IllegalStateException("Unknown import kind: " + kind);
			}
			List<Ref> relative = new ArrayList<>(refs.size());
			for (Ref r : refs) {
				relative.add(new Ref(r.start() - start, r.end() - start, r.index(), r.kind()));
			}
			entries.add(new ImportEntry(kind, slice(payload, start, p[0]), relative));
		}
		return entries;
	}

	static int[] parseFunctionSection(byte[] payload) {
		int[] p = { 0 };
		int count = readU(payload, p);
		int[] types = new int[count];
		for (int i = 0; i < count; i++) {
			types[i] = readU(payload, p);
		}
		return types;
	}

	/**
	 * The type index of every function of the index space, the imported ones first.
	 * @param sections the module's sections
	 * @return the type indices, by function index
	 */
	static int[] functionTypes(List<Section> sections) {
		List<Integer> types = new ArrayList<>();
		@Nullable Section importSec = find(sections, SEC_IMPORT);
		if (importSec != null) {
			for (ImportEntry e : parseImports(importSec.payload())) {
				if (e.kind() == KIND_FUNC) {
					types.add(e.refs().get(0).index());
				}
			}
		}
		@Nullable Section functionSec = find(sections, SEC_FUNCTION);
		if (functionSec != null) {
			for (int type : parseFunctionSection(functionSec.payload())) {
				types.add(type);
			}
		}
		return types.stream().mapToInt(Integer::intValue).toArray();
	}

	/**
	 * One entry of the global section: the byte span it occupies within the section
	 * payload and every index immediate inside it (its value type's type references and
	 * the global references its initializer expression makes).
	 */
	record GlobalEntry(int start, int end, List<Ref> refs) {
	}

	// The global section split per entry, so a caller that drops globals can keep each
	// survivor's bytes and rewrite only its own immediates.
	static List<GlobalEntry> scanGlobalEntries(byte[] payload) {
		List<GlobalEntry> entries = new ArrayList<>();
		int[] p = { 0 };
		int count = readU(payload, p);
		for (int i = 0; i < count; i++) {
			int start = p[0];
			List<Ref> refs = new ArrayList<>();
			scanValType(payload, p, refs);
			p[0]++; // mutability
			scanConstExpr(payload, p, refs, null);
			entries.add(new GlobalEntry(start, p[0], refs));
		}
		return entries;
	}

	// Where a global's initializer starts: behind its value type and its mutability.
	static int initializer(byte[] payload, GlobalEntry global) {
		int[] p = { global.start() };
		scanValType(payload, p, new ArrayList<>());
		return p[0] + 1;
	}

	// globalsec := vec(globaltype expr); globaltype := valtype mut
	static List<Ref> scanGlobalSection(byte[] payload) {
		List<Ref> refs = new ArrayList<>();
		int[] p = { 0 };
		int count = readU(payload, p);
		for (int i = 0; i < count; i++) {
			scanValType(payload, p, refs);
			p[0]++; // mutability
			scanConstExpr(payload, p, refs, null);
		}
		return refs;
	}

	// tagsec := vec(0x00 typeidx). Tags are never dropped (throw/try_table reference them
	// by index), so every tag's type stays live.
	static List<Ref> scanTagSection(byte[] payload) {
		List<Ref> refs = new ArrayList<>();
		int[] p = { 0 };
		int count = readU(payload, p);
		for (int i = 0; i < count; i++) {
			int attribute = payload[p[0]++] & 0xff;
			if (attribute != 0x00) {
				throw new IllegalStateException("WasmSections: unhandled tag attribute " + attribute);
			}
			recordTypeIdx(payload, p, refs);
		}
		return refs;
	}

	// A constant initializer expression: instructions up to its terminating `end`.
	static void scanConstExpr(byte[] buf, int[] p, List<Ref> refs, @Nullable IntList i32Constants) {
		while ((buf[p[0]] & 0xff) != 0x0B) {
			scanInstr(buf, p, refs, i32Constants, false);
		}
		p[0]++; // end
	}

	/** A vector-shaped section with {@code added} more entries at its end. */
	static Section append(Section s, int added, ByteArrayOutputStream entries) {
		int[] p = { 0 };
		int count = WasmSections.readU(s.payload(), p);
		ByteArrayOutputStream payload = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(payload, count + added);
		payload.write(s.payload(), p[0], s.payload().length - p[0]);
		payload.write(entries.toByteArray(), 0, entries.size());
		return new Section(s.id(), payload.toByteArray());
	}

	/**
	 * A type section's payload with entries appended behind the ones it holds.
	 * @param payload the type section's payload
	 * @param added the entries, each whole
	 * @return the payload, the one received when nothing is added
	 */
	static byte[] appendTypes(byte[] payload, List<byte[]> added) {
		if (added.isEmpty()) {
			return payload;
		}
		int[] p = { 0 };
		int count = readU(payload, p);
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		writeU(out, count + added.size());
		out.write(payload, p[0], payload.length - p[0]);
		for (byte[] t : added) {
			writeRaw(out, t);
		}
		return out.toByteArray();
	}

	/**
	 * The functions an export section names.
	 * @param exportSec the export section, or null
	 * @return their indices, in the section's order
	 */
	static int[] exportedFunctions(@Nullable Section exportSec) {
		return exported(exportSec, KIND_FUNC);
	}

	/**
	 * The items of one kind an export section names, by index.
	 * @param exportSec the section, or null
	 * @param of the kind
	 * @return their indices, an export each
	 */
	static int[] exported(@Nullable Section exportSec, int of) {
		if (exportSec == null) {
			return new int[0];
		}
		byte[] payload = exportSec.payload();
		int[] p = { 0 };
		int count = readU(payload, p);
		int[] items = new int[count];
		int n = 0;
		for (int i = 0; i < count; i++) {
			skipName(payload, p);
			int kind = payload[p[0]++] & 0xff;
			int index = readU(payload, p);
			if (kind == of) {
				items[n++] = index;
			}
		}
		return java.util.Arrays.copyOf(items, n);
	}

	static List<byte[]> parseCodeEntries(byte[] payload) {
		List<byte[]> entries = new ArrayList<>();
		int[] p = { 0 };
		int count = readU(payload, p);
		for (int i = 0; i < count; i++) {
			int size = readU(payload, p);
			entries.add(slice(payload, p[0], p[0] + size));
			p[0] += size;
		}
		return entries;
	}

	/**
	 * Writes over bytes of an active data segment, its length as it was.
	 * @param module a core WASM module
	 * @param segment the segment's index
	 * @param bytes the bytes by their offset in the segment
	 * @return the module with them written
	 */
	public static byte[] overwriteData(byte[] module, int segment, Map<Integer, byte[]> bytes) {
		if (bytes.isEmpty()) {
			return module;
		}
		List<Section> rebuilt = new ArrayList<>();
		for (Section s : parseSections(module)) {
			if (s.id() != SEC_DATA) {
				rebuilt.add(s);
				continue;
			}
			byte[] payload = s.payload().clone();
			int[] p = { 0 };
			readU(payload, p);
			for (int i = 0;; i++) {
				int flags = readU(payload, p);
				if (flags == 2) {
					readU(payload, p);
				}
				if (flags != 1) {
					scanConstExpr(payload, p, new ArrayList<>(), null);
				}
				int length = readU(payload, p);
				if (i == segment) {
					for (Map.Entry<Integer, byte[]> written : bytes.entrySet()) {
						Objects.checkFromIndexSize(written.getKey(), written.getValue().length, length);
						System.arraycopy(written.getValue(), 0, payload, p[0] + written.getKey(),
								written.getValue().length);
					}
					break;
				}
				p[0] += length;
			}
			rebuilt.add(new Section(s.id(), payload));
		}
		return assemble(rebuilt);
	}

	static byte[] rebuildExportSection(byte[] payload, int[] remap) {
		return rebuildExportSection(payload, remap, null, Set.of());
	}

	// globalRemap null means the global index space was not renumbered; dropped names
	// are the exports to leave out entirely.
	static byte[] rebuildExportSection(byte[] payload, int[] remap, int @Nullable [] globalRemap,
			Set<String> droppedNames) {
		int[] p = { 0 };
		int count = readU(payload, p);
		ByteArrayOutputStream entries = new UnsynchronizedByteArrayOutputStream();
		int kept = 0;
		for (int i = 0; i < count; i++) {
			int nameStart = p[0];
			String name = readName(payload, p);
			byte[] rawName = slice(payload, nameStart, p[0]);
			int kind = payload[p[0]++] & 0xff;
			int index = readU(payload, p);
			if (droppedNames.contains(name)) {
				continue;
			}
			kept++;
			writeRaw(entries, rawName);
			entries.write(kind);
			int rewritten = index;
			if (kind == KIND_FUNC) {
				rewritten = remap[index];
			}
			else if (kind == KIND_GLOBAL && globalRemap != null) {
				rewritten = globalRemap[index];
			}
			writeU(entries, rewritten);
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		writeU(body, kept);
		writeRaw(body, entries.toByteArray());
		return body.toByteArray();
	}

	static byte[] rebuildStartSection(byte[] payload, int[] remap) {
		int[] p = { 0 };
		int index = readU(payload, p);
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		writeU(body, remap[index]);
		return body.toByteArray();
	}

	// The element-section form the passes that declare a function reference emit: one
	// declarative segment of function indices (flags 3, elemkind 0x00, vec(funcidx)).
	// Other element forms name things (tables, offsets, constant expressions) no pass
	// here rewrites, and throw rather than be copied past a renumbering.
	static int[] scanDeclarativeElementSection(byte[] payload) {
		int[] p = { 0 };
		int segments = readU(payload, p);
		List<Integer> funcs = new ArrayList<>();
		for (int s = 0; s < segments; s++) {
			int flags = readU(payload, p);
			if (flags != 3) {
				throw new IllegalStateException("WasmSections: unhandled element segment flags " + flags);
			}
			int elemKind = payload[p[0]++] & 0xff;
			if (elemKind != 0x00) {
				throw new IllegalStateException("WasmSections: unhandled element kind " + elemKind);
			}
			int n = readU(payload, p);
			for (int i = 0; i < n; i++) {
				funcs.add(readU(payload, p));
			}
		}
		int[] result = new int[funcs.size()];
		for (int i = 0; i < result.length; i++) {
			result[i] = funcs.get(i);
		}
		return result;
	}

	// A declarative element section naming these functions, in the one-segment form
	// above; an empty payload when there is none.
	static byte[] declarativeElementPayload(int[] funcs) {
		if (funcs.length == 0) {
			return new byte[] { 0 };
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		writeU(body, 1); // one segment
		writeU(body, 3); // declarative, elemkind + funcidx vector
		body.write(0x00); // elemkind: funcref
		writeU(body, funcs.length);
		for (int f : funcs) {
			writeU(body, f);
		}
		return body.toByteArray();
	}

	/**
	 * A segment of an element section as the passes write one: the functions table 0
	 * holds from the slot {@code offset} on, or -- the offset negative -- the ones a
	 * {@code ref.func} names, declared.
	 */
	record ElementSegment(int offset, int[] funcs) {

		boolean declares() {
			return this.offset < 0;
		}

	}

	/**
	 * Whether a table section holds one table, of functions of any type: the one the
	 * passes make.
	 * @param payload the section
	 * @return whether it does
	 */
	static boolean isFunctionTable(byte[] payload) {
		return payload.length > 1 && payload[0] == 1 && payload[1] == 0x70;
	}

	/**
	 * The segments of an element section, both forms the passes write: active over table
	 * 0 from a constant slot (flags 0) and declarative (flags 3), each a vector of
	 * function indices.
	 * @param payload the section
	 * @return the segments, or null where the section holds one of another form
	 */
	static @Nullable List<ElementSegment> parseElements(byte[] payload) {
		int[] p = { 0 };
		int count = readU(payload, p);
		List<ElementSegment> segments = new ArrayList<>(count);
		for (int s = 0; s < count; s++) {
			int flags = readU(payload, p);
			int offset = -1;
			if (flags == 0) {
				if (payload[p[0]++] != Instruction.I32_CONST) {
					return null;
				}
				offset = readS(payload, p);
				if (offset < 0 || payload[p[0]++] != Instruction.END) {
					return null;
				}
			}
			else if (flags != 3 || payload[p[0]++] != 0x00) {
				return null;
			}
			int[] funcs = new int[readU(payload, p)];
			for (int i = 0; i < funcs.length; i++) {
				funcs[i] = readU(payload, p);
			}
			segments.add(new ElementSegment(offset, funcs));
		}
		return segments;
	}

	/**
	 * An element section of these segments, those of no function left out.
	 * @param segments the segments
	 * @return the section's payload
	 */
	static byte[] elementPayload(List<ElementSegment> segments) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		writeU(body, (int) segments.stream().filter(segment -> segment.funcs().length > 0).count());
		for (ElementSegment segment : segments) {
			if (segment.funcs().length == 0) {
				continue;
			}
			if (segment.declares()) {
				writeU(body, 3); // declarative, elemkind + funcidx vector
				body.write(0x00); // elemkind: funcref
			}
			else {
				writeU(body, 0); // active, table 0, a funcidx vector
				body.write(Instruction.I32_CONST);
				writeS(body, segment.offset());
				body.write(Instruction.END);
			}
			writeU(body, segment.funcs().length);
			for (int f : segment.funcs()) {
				writeU(body, f);
			}
		}
		return body.toByteArray();
	}

	// The declarative segment with every function remapped; an entry whose remap is
	// negative is dropped, and a segment left with none is the empty payload.
	static byte[] rebuildDeclarativeElementSection(int[] funcs, int[] funcRemap) {
		// A fold maps several functions to one survivor: it is declared once.
		return declarativeElementPayload(
				Arrays.stream(funcs).map(f -> funcRemap[f]).filter(f -> f >= 0).sorted().distinct().toArray());
	}

	// Walks one code entry (locals + body) and returns every function and type reference,
	// optionally collecting the i32.const immediates on the way (a droppable data range
	// survives when one of them addresses it).
	static List<Ref> scanBody(byte[] entry) {
		return scanBody(entry, null);
	}

	static List<Ref> scanBody(byte[] entry, @Nullable IntList i32Constants) {
		return scanBody(entry, i32Constants, false);
	}

	/**
	 * Every function, type, global and data segment reference of one code entry of a
	 * finished module: as {@link #scanBody(byte[])}, and the {@code array.new_data} /
	 * {@code array.init_data} / {@code memory.init} / {@code data.drop} data index too.
	 * @param entry a code section entry (locals + body)
	 * @return the references in body order
	 */
	static List<Ref> scanFinishedBody(byte[] entry) {
		return scanBody(entry, null, true);
	}

	private static List<Ref> scanBody(byte[] entry, @Nullable IntList i32Constants, boolean dataIndices) {
		List<Ref> refs = new ArrayList<>();
		int[] p = { 0 };
		// Local declarations: count, then (count, valtype) pairs.
		int localGroups = readU(entry, p);
		for (int i = 0; i < localGroups; i++) {
			readU(entry, p); // run length
			scanValType(entry, p, refs);
		}
		// Instruction stream up to the end of the entry.
		while (p[0] < entry.length) {
			scanInstr(entry, p, refs, i32Constants, dataIndices);
		}
		return refs;
	}

	/**
	 * Where each instruction of one code entry starts, read without decoding one: the
	 * boundaries {@link WasmCodeModel#decode} gives the entry.
	 * @param entry a code section entry (locals + body)
	 * @param from the offset of its first instruction, past the local declarations
	 * @return the offset of every instruction, then the entry's length
	 */
	static int[] instructionStarts(byte[] entry, int from) {
		return instructionStarts(entry, from, false);
	}

	/**
	 * Where each instruction of one code entry starts, as
	 * {@link #instructionStarts(byte[], int)} gives them, of a body of a finished module
	 * too: one that names data segments ({@code array.new_data}, {@code array.init_data},
	 * {@code memory.init}, {@code data.drop}), which the code model does not read.
	 * @param entry a code section entry (locals + body)
	 * @param from the offset of its first instruction, past the local declarations
	 * @param finished whether the body may name data segments
	 * @return the offset of every instruction, then the entry's length
	 */
	static int[] instructionStarts(byte[] entry, int from, boolean finished) {
		int[] starts = new int[Math.max(8, (entry.length - from) / 2 + 2)];
		int count = 0;
		int[] p = { from };
		while (p[0] < entry.length) {
			if (count + 1 >= starts.length) {
				starts = java.util.Arrays.copyOf(starts, starts.length * 2);
			}
			starts[count++] = p[0];
			scanInstr(entry, p, null, null, finished);
		}
		starts[count++] = entry.length;
		return java.util.Arrays.copyOf(starts, count);
	}

	/**
	 * Every {@code call}/{@code ref.func} site in one code entry. Kept for
	 * {@link WasmImportInjector}, which renumbers functions only.
	 * @param entry a code section entry (locals + body)
	 * @return the call sites in body order
	 */
	static List<CallSite> scanCallSites(byte[] entry) {
		List<CallSite> sites = new ArrayList<>();
		for (Ref r : scanBody(entry)) {
			if (r.kind() == RefKind.FUNC) {
				sites.add(new CallSite(r.start(), r.end(), r.index()));
			}
		}
		return sites;
	}

	// Advances p past one instruction, recording every function and type immediate.
	// refs: where the references go; null for a scan that only advances p
	private static void scanInstr(byte[] buf, int[] p, @Nullable List<Ref> refs, @Nullable IntList i32Constants,
			boolean dataIndices) {
		int op = buf[p[0]++] & 0xff;
		if (isNumeric(op)) {
			return; // no immediate
		}
		switch (op) {
			// No immediate (0x0A = throw_ref, exception-handling proposal).
			case 0x00, 0x01, 0x05, 0x0A, 0x0B, 0x0F, 0x1A, 0x1B, 0xD1, 0xD3 -> {
			}
			// Block types.
			case 0x02, 0x03, 0x04 -> scanBlockType(buf, p, refs); // block / loop / if
			// throw (exception-handling proposal): one tag-index immediate. Tags have
			// their own index space, so function remapping does not touch it.
			case 0x08 -> skipLeb(buf, p);
			// try_table (exception-handling proposal): a blocktype, then a vector of
			// catch clauses -- catch/catch_ref carry a tag index and a label,
			// catch_all/catch_all_ref a label only. Labels and tag indices are both
			// remap-free here (only function and type indices are renumbered).
			case 0x1F -> {
				scanBlockType(buf, p, refs);
				int clauses = readU(buf, p);
				for (int i = 0; i < clauses; i++) {
					int kind = buf[p[0]++] & 0xff;
					switch (kind) {
						case 0x00, 0x01 -> { // catch / catch_ref: tag + label
							skipLeb(buf, p);
							skipLeb(buf, p);
						}
						case 0x02, 0x03 -> skipLeb(buf, p); // catch_all / catch_all_ref
						default -> throw new WasmBodyRefusal(
								String.format("WasmSections: unhandled catch clause kind 0x%02X", kind));
					}
				}
			}
			// One label/index immediate.
			case 0x0C, 0x0D, 0x20, 0x21, 0x22, 0x25, 0x26, 0x42, 0xD5, 0xD6 -> skipLeb(buf, p);
			// global.get / global.set: the one index immediate this pass renumbers
			// besides functions and types.
			case 0x23, 0x24 -> recordGlobalRef(buf, p, refs);
			case 0x41 -> { // i32.const: also a candidate linear-memory address
				int start = p[0];
				int value = readS(buf, p);
				// but not one boxed at once (ref.i31): a value, a fixnum or an id; no
				// emitter boxes an address it reads through, and counted, one only
				// pinned a dead range it happened to land in; nor a number in a LEB
				// longer than it needs (WasmLateConstants), nor one in front of an
				// instruction no address is computed with
				boolean number = isBoxing(buf, p[0]) || p[0] - start > sizeS(value)
						|| p[0] < buf.length && takesNumber(buf[p[0]] & 0xff);
				if (i32Constants != null && !number) {
					i32Constants.add(value);
				}
			}
			case 0xD0 -> recordHeapType(buf, p, refs); // ref.null
			case 0x0E -> { // br_table
				int n = readU(buf, p);
				for (int i = 0; i <= n; i++) {
					skipLeb(buf, p);
				}
			}
			case 0x10, 0x12 -> recordFuncRef(buf, p, refs); // call, return_call
			// call_ref / return_call_ref: a type index, as call_indirect's is.
			case 0x14, 0x15 -> recordTypeIdx(buf, p, refs);
			case 0x11, 0x13 -> { // call_indirect, return_call_indirect
				recordTypeIdx(buf, p, refs);
				skipLeb(buf, p); // tableidx
			}
			case 0xD2 -> recordFuncRef(buf, p, refs); // ref.func
			// Memory load/store: align + offset.
			case 0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38,
					0x39, 0x3A, 0x3B, 0x3C, 0x3D, 0x3E -> {
				skipLeb(buf, p);
				skipLeb(buf, p);
			}
			case 0x3F, 0x40 -> p[0]++; // memory.size / memory.grow: one memidx byte
			case 0x43 -> p[0] += 4; // f32.const
			case 0x44 -> p[0] += 8; // f64.const
			case 0xFB -> scanGc(buf, p, refs, dataIndices); // wasm-GC prefix
			// Misc prefix: the saturating truncations (0x00-0x07) carry no immediate;
			// memory.copy (0x0A) carries two memory indices, memory.fill (0x0B) one.
			case 0xFC -> {
				int sub = readU(buf, p);
				switch (sub) {
					case 0x0A -> p[0] += 2;
					case 0x0B -> p[0]++;
					// memory.init (dataidx, memidx) and data.drop (dataidx): only a
					// finished module's body has them.
					case 0x08 -> {
						if (!dataIndices) {
							throw new WasmBodyRefusal("WasmSections: unhandled misc opcode 0xFC 0x08");
						}
						recordDataRef(buf, p, refs);
						p[0]++;
					}
					case 0x09 -> {
						if (!dataIndices) {
							throw new WasmBodyRefusal("WasmSections: unhandled misc opcode 0xFC 0x09");
						}
						recordDataRef(buf, p, refs);
					}
					default -> {
						if (sub > 0x07) {
							throw new WasmBodyRefusal(
									String.format("WasmSections: unhandled misc opcode 0xFC 0x%02X", sub));
						}
					}
				}
			}
			case 0xFD -> skipSimd(buf, p); // fixed-width SIMD prefix
			default -> throw new WasmBodyRefusal(String.format("WasmSections: unhandled opcode 0x%02X", op));
		}
	}

	// Whether an opcode is numeric: arithmetic, a comparison, a conversion, a sign
	// extension.
	static boolean isNumeric(int op) {
		return op >= 0x45 && op <= 0xC4;
	}

	// Whether an opcode takes its last i32 as a number: an order, a product, a quotient,
	// a mask, a shift. An address is added to or subtracted from, or told equal.
	private static boolean takesNumber(int op) {
		return op >= 0x48 && op <= 0x4F || op >= 0x6C && op <= 0x71 || op >= 0x74 && op <= 0x78;
	}

	// Whether the instruction at an offset is ref.i31.
	static boolean isBoxing(byte[] buf, int at) {
		return at + 1 < buf.length && (buf[at] & 0xff) == 0xFB && buf[at + 1] == 0x1C;
	}

	private static void recordFuncRef(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int start = p[0];
		int target = readU(buf, p);
		if (refs != null) {
			refs.add(new Ref(start, p[0], target, RefKind.FUNC));
		}
	}

	// An unsigned-LEB globalidx immediate.
	private static void recordGlobalRef(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int start = p[0];
		int index = readU(buf, p);
		if (refs != null) {
			refs.add(new Ref(start, p[0], index, RefKind.GLOBAL));
		}
	}

	// An unsigned-LEB dataidx immediate.
	private static void recordDataRef(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int start = p[0];
		int index = readU(buf, p);
		if (refs != null) {
			refs.add(new Ref(start, p[0], index, RefKind.DATA));
		}
	}

	// An unsigned-LEB typeidx immediate.
	private static void recordTypeIdx(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int start = p[0];
		int index = readU(buf, p);
		if (refs != null) {
			refs.add(new Ref(start, p[0], index, RefKind.TYPE_U));
		}
	}

	// A heaptype (s33): negative values are the abstract shorthands (eq, i31, ...), which
	// name no type definition; a non-negative one is a concrete type index.
	private static void recordHeapType(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int start = p[0];
		int index = readS(buf, p);
		if (index >= 0 && refs != null) {
			refs.add(new Ref(start, p[0], index, RefKind.TYPE_S));
		}
	}

	// Scans a wasm-GC instruction (after the 0xFB prefix) by its sub-opcode.
	private static void scanGc(byte[] buf, int[] p, @Nullable List<Ref> refs, boolean dataIndices) {
		int sub = readU(buf, p);
		if (dataIndices && (sub == 0x09 || sub == 0x12)) {
			// array.new_data / array.init_data: typeidx + dataidx.
			recordTypeIdx(buf, p, refs);
			recordDataRef(buf, p, refs);
			return;
		}
		switch (sub) {
			// struct.new / struct.new_default / array.new / array.new_default /
			// array.get(_s|_u) / array.set / array.fill: one typeidx.
			case 0x00, 0x01, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x10 -> recordTypeIdx(buf, p, refs);
			// ref.test / ref.cast (nullable and not): one heaptype.
			case 0x14, 0x15, 0x16, 0x17 -> recordHeapType(buf, p, refs);
			// struct.get(_s|_u) / struct.set: typeidx + fieldidx.
			// array.new_fixed: typeidx + element count.
			case 0x02, 0x03, 0x04, 0x05, 0x08 -> {
				recordTypeIdx(buf, p, refs);
				skipLeb(buf, p);
			}
			case 0x11 -> { // array.copy: destination typeidx + source typeidx
				recordTypeIdx(buf, p, refs);
				recordTypeIdx(buf, p, refs);
			}
			// No immediate.
			case 0x0F, 0x1A, 0x1B, 0x1C, 0x1D, 0x1E -> {
			}
			// br_on_cast / br_on_cast_fail: a flags byte, a label, then two heaptypes.
			case 0x18, 0x19 -> {
				p[0]++;
				skipLeb(buf, p);
				recordHeapType(buf, p, refs);
				recordHeapType(buf, p, refs);
			}
			// array.new_data / array.new_elem / array.init_data / array.init_elem carry a
			// dataidx / elemidx this pass does not renumber -- and it DOES drop data
			// segments (see OwnedDataSegment), so accepting one would silently corrupt
			// the module. Only a finished module's bodies have them.
			default -> throw new WasmBodyRefusal(String.format("WasmSections: unhandled GC opcode 0xFB 0x%02X", sub));
		}
	}

	// Skips a fixed-width SIMD instruction (after the 0xFD prefix) by its u32-LEB
	// sub-opcode. SIMD instructions carry no function or type references, so this only
	// advances p.
	// Only the sub-opcodes the compilers emit (the packed-float-vector kernels:
	// NoGcWasmCompiler f64x2 / f32x4) are handled; an unknown one throws so a
	// newly-emitted SIMD op with different immediates is caught rather than silently
	// mis-skipped (mirroring scanGc).
	private static void skipSimd(byte[] buf, int[] p) {
		int sub = readU(buf, p);
		switch (sub) {
			// v128.load / v128.store: a memarg (align + offset).
			case 0x00, 0x0B -> {
				skipLeb(buf, p);
				skipLeb(buf, p);
			}
			// v128.const / i8x16.shuffle: sixteen immediate bytes (lane values /
			// indices).
			case 0x0C, 0x0D -> p[0] += 16;
			// f32x4 / f64x2 extract_lane and replace_lane: one lane-index byte.
			case 0x1F, 0x20, 0x21, 0x22 -> p[0]++;
			// splat + lane-wise arithmetic (f32x4 / f64x2 abs/neg/sqrt/add/sub/mul/div/
			// min/max), lane-wise lt/gt masks, v128.bitselect and
			// f64x2.promote_low_f32x4: no immediate.
			case 0x13, 0x14, 0x43, 0x44, 0x49, 0x4A, 0x52, 0x5F, 0xE0, 0xE1, 0xE3, 0xE4, 0xE5, 0xE6, 0xE7, 0xEC, 0xED,
					0xEF, 0xF0, 0xF1, 0xF2, 0xF3, 0xF4, 0xF5 ->
				{
				}
			default -> throw new WasmBodyRefusal(String.format("WasmSections: unhandled SIMD opcode 0xFD 0x%X", sub));
		}
	}

	// blocktype := 0x40 | valtype | s33 typeindex
	private static void scanBlockType(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int b = buf[p[0]] & 0xff;
		if (b == 0x40) {
			p[0]++;
		}
		else if (isValTypeStart(b)) {
			scanValType(buf, p, refs);
		}
		else {
			int start = p[0];
			int index = readS(buf, p); // s33 type index (never negative in this form)
			if (refs != null) {
				refs.add(new Ref(start, p[0], index, RefKind.TYPE_S));
			}
		}
	}

	// valtype := numeric | vector | (0x63|0x64) heaptype | abstract-ref shorthand
	private static void scanValType(byte[] buf, int[] p, @Nullable List<Ref> refs) {
		int b = buf[p[0]++] & 0xff;
		if (b == 0x63 || b == 0x64) {
			recordHeapType(buf, p, refs);
		}
		// otherwise a single-byte value type (0x7B-0x7F numeric/vector, 0x69-0x74
		// abstract-ref shorthand), which names no type definition
	}

	/**
	 * Whether the byte can begin a {@code valtype} -- the disambiguator for a blocktype,
	 * whose third alternative is an s33 type index.
	 * <p>
	 * The abstract-reference shorthands are the whole contiguous {@code 0x69-0x74} range,
	 * and ALL of them have to be listed: the emitter writes every nullable reference to
	 * an abstract heap type that way ({@code block (result eqref)} is the single byte
	 * {@code 6D}), and a shorthand missing here falls through to the s33 arm and is
	 * recorded as a type reference at the negative index it decodes to. That is a read
	 * that does not describe the module -- the rewriter then indexes its remap table with
	 * a negative number, so the symptom lands far from the cause, and a module with
	 * nothing to drop escapes only because the pass returned early. The range is
	 * unambiguous because a blocktype's s33 is a type index, hence non-negative, so its
	 * first byte is either {@code 0x00-0x3F} (a small index) or has the continuation bit
	 * set -- never {@code 0x40-0x7F}.
	 * @param b the first byte of the blocktype
	 * @return true when the byte begins a value type rather than a type index
	 */
	private static boolean isValTypeStart(int b) {
		return (b >= 0x7B && b <= 0x7F) || (b >= 0x69 && b <= 0x74) || b == 0x63 || b == 0x64;
	}

	// limits := 0x00 min | 0x01 min max (also tolerates the shared/64 flag bits)
	private static void skipLimits(byte[] buf, int[] p) {
		int flag = buf[p[0]++] & 0xff;
		readU(buf, p); // min
		if ((flag & 0x01) != 0) {
			readU(buf, p); // max
		}
	}

	static void skipName(byte[] buf, int[] p) {
		int len = readU(buf, p);
		p[0] += len;
	}

	static String readName(byte[] buf, int[] p) {
		int len = readU(buf, p);
		String name = new String(buf, p[0], len, java.nio.charset.StandardCharsets.UTF_8);
		p[0] += len;
		return name;
	}

	private static void skipLeb(byte[] buf, int[] p) {
		while ((buf[p[0]] & 0x80) != 0) {
			p[0]++;
		}
		p[0]++;
	}

	static int readU(byte[] buf, int[] p) {
		int result = 0;
		int shift = 0;
		while (true) {
			int b = buf[p[0]++] & 0xff;
			result |= (b & 0x7f) << shift;
			if ((b & 0x80) == 0) {
				break;
			}
			shift += 7;
		}
		return result;
	}

	static int readS(byte[] buf, int[] p) {
		int result = 0;
		int shift = 0;
		int b;
		do {
			b = buf[p[0]++] & 0xff;
			result |= (b & 0x7f) << shift;
			shift += 7;
		}
		while ((b & 0x80) != 0);
		if (shift < 32 && (b & 0x40) != 0) {
			result |= -(1 << shift);
		}
		return result;
	}

	/** The signed LEB128 of up to 64 bits at a position. */
	static long readS64(byte[] buf, int at) {
		long result = 0;
		int shift = 0;
		int b;
		do {
			b = buf[at++];
			result |= (b & 0x7fL) << shift;
			shift += 7;
		}
		while (b < 0);
		return shift < Long.SIZE && (b & 0x40) != 0 ? result | -1L << shift : result;
	}

	static void writeU(ByteArrayOutputStream out, int value) {
		int v = value;
		do {
			int b = v & 0x7f;
			v >>>= 7;
			if (v != 0) {
				b |= 0x80;
			}
			out.write(b);
		}
		while (v != 0);
	}

	static void writeS(ByteArrayOutputStream out, int value) {
		int v = value;
		while (true) {
			int b = v & 0x7f;
			v >>= 7;
			if ((v == 0 && (b & 0x40) == 0) || (v == -1 && (b & 0x40) != 0)) {
				out.write(b);
				return;
			}
			out.write(b | 0x80);
		}
	}

	/** The bytes {@link #writeU} writes. */
	static int sizeU(int value) {
		return (38 - Integer.numberOfLeadingZeros(value | 1)) / 7;
	}

	/** The bytes {@link #writeS} writes. */
	static int sizeS(int value) {
		return (39 - Integer.numberOfLeadingZeros(value ^ value >> 31)) / 7;
	}

	/** A growable {@code int} buffer: the scanned {@code i32.const} immediates. */
	static final class IntList {

		private int[] values = new int[16];

		private int size;

		boolean contains(int value) {
			for (int i = 0; i < this.size; i++) {
				if (this.values[i] == value) {
					return true;
				}
			}
			return false;
		}

		void add(int value) {
			if (this.size == this.values.length) {
				int[] grown = new int[this.values.length * 2];
				System.arraycopy(this.values, 0, grown, 0, this.size);
				this.values = grown;
			}
			this.values[this.size++] = value;
		}

		void addAll(IntList other) {
			for (int i = 0; i < other.size; i++) {
				add(other.values[i]);
			}
		}

		int[] toSortedArray() {
			int[] copy = java.util.Arrays.copyOf(this.values, this.size);
			java.util.Arrays.sort(copy);
			return copy;
		}

	}

	static byte[] slice(byte[] src, int from, int to) {
		byte[] dst = new byte[to - from];
		System.arraycopy(src, from, dst, 0, to - from);
		return dst;
	}

	static void writeRaw(ByteArrayOutputStream out, byte[] bytes) {
		out.write(bytes, 0, bytes.length);
	}

}
