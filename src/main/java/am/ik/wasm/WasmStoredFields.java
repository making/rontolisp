package am.ik.wasm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import am.ik.wasm.WasmCodeModel.FieldType;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import org.jspecify.annotations.Nullable;

/**
 * The fields of a module's structs some {@code struct.set} stores: a field none does
 * holds what its object was made with, so two reads of it off one object answer one value
 * whatever runs between them.
 */
final class WasmStoredFields {

	private final TypeSection types;

	/** The type and the index of each field an instruction names. */
	private final Set<List<Integer>> stored;

	/** What has been asked, answered once. */
	private final Map<List<Integer>, Boolean> asked = new ConcurrentHashMap<>();

	private WasmStoredFields(TypeSection types, Set<List<Integer>> stored) {
		this.types = types;
		this.stored = stored;
	}

	/**
	 * Reads the {@code struct.set}s off the instructions' bounds, which every body of a
	 * shaken module has: one the code model does not read stores fields too.
	 * @param entries the module's code entries
	 * @param types the module's types
	 * @return the fields, or null where a body's instructions are not known
	 */
	static @Nullable WasmStoredFields of(List<byte[]> entries, TypeSection types) {
		int threads = WasmParallel.threads();
		List<Set<List<Integer>>> storedBy = new ArrayList<>();
		for (int r = 0; r < WasmParallel.rangeCount(entries.size(), threads); r++) {
			storedBy.add(new HashSet<>());
		}
		boolean[] unread = new boolean[storedBy.size()];
		WasmParallel.forRanges(entries.size(), threads, (slot, from, to) -> {
			for (int d = from; d < to; d++) {
				byte[] entry = entries.get(d);
				@Nullable Set<List<Integer>> stored = WasmBodyRefusal.attempt(null, () -> stored(entry));
				if (stored == null) {
					unread[slot] = true;
					return;
				}
				storedBy.get(slot).addAll(stored);
			}
		});
		Set<List<Integer>> stored = new HashSet<>();
		for (int r = 0; r < unread.length; r++) {
			if (unread[r]) {
				return null;
			}
			stored.addAll(storedBy.get(r));
		}
		return new WasmStoredFields(types, stored);
	}

	private static Set<List<Integer>> stored(byte[] entry) {
		Set<List<Integer>> stored = new HashSet<>();
		int[] p = { 0 };
		int groups = WasmSections.readU(entry, p);
		for (int i = 0; i < groups; i++) {
			WasmSections.readU(entry, p);
			WasmSections.skipValType(entry, p);
		}
		for (int at : WasmSections.instructionStarts(entry, p[0], true)) {
			p[0] = at + 1;
			if (at < entry.length && (entry[at] & 0xFF) == Instruction.GC_PREFIX
					&& WasmSections.readU(entry, p) == Instruction.STRUCT_SET) {
				int type = WasmSections.readU(entry, p);
				stored.add(List.of(type, WasmSections.readU(entry, p)));
			}
		}
		return stored;
	}

	/**
	 * Whether a {@code struct.set} of the module may store the field of an object of the
	 * type. One of another struct type does where the two types can hold the same
	 * objects: one declared under the other, or the same type declared twice. Then the
	 * fields of the shorter are the first of the longer, a field that is stored of the
	 * same type in both; anything else keeps the two apart.
	 * @param type the struct type
	 * @param field the index of the field
	 */
	boolean stores(int type, int field) {
		return this.asked.computeIfAbsent(List.of(type, field), of -> find(type, field));
	}

	private boolean find(int type, int field) {
		if (!(this.types.types().get(type) instanceof StructType read) || field >= read.fields().size()) {
			return true;
		}
		for (List<Integer> set : this.stored) {
			if (set.get(1) != field || !(this.types.types().get(set.get(0)) instanceof StructType written)) {
				continue;
			}
			int shared = Math.min(read.fields().size(), written.fields().size());
			boolean same = shared > field;
			for (int i = 0; same && i < shared; i++) {
				FieldType a = read.fields().get(i);
				FieldType b = written.fields().get(i);
				same = a.mutable() == b.mutable() && (!a.mutable() || a.storage().equals(b.storage()));
			}
			if (same) {
				return true;
			}
		}
		return false;
	}

}
