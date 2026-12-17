package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A top-level copy {@code local.get A; local.set B} -- the two instructions adjacent at
 * the function's own block depth -- is the reads of B: where nothing writes A anywhere in
 * the function, nothing else writes B, and every read of B comes after the copy, B holds
 * A's value from there on and no other value, so each read of B takes A and the copy
 * goes. A copy at the top level before every read of B is reached by every path that
 * reaches a read: no branch can enter the middle of a function. In place, renumbering
 * nothing ({@code .kb/optimize-dead-code-elimination.md}, "A copy the forward propagation
 * takes").
 */
public final class WasmLocalCopies {

	private static final int SEC_TYPE = 1;

	private static final int SEC_CODE = 10;

	private WasmLocalCopies() {
	}

	/**
	 * Removes the top-level copies that qualify and points their reads at the source.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module without them; the input itself when none qualifies
	 */
	public static byte[] eliminate(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		List<byte[]> rewritten = new ArrayList<>(entries.size());
		boolean changed = false;
		for (byte[] entry : entries) {
			byte[] out = entry;
			try {
				out = rewrite(entry, WasmCodeModel.decode(entry, types).code());
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
				out = entry;
			}
			if (out != entry) {
				changed = true;
			}
			rewritten.add(out);
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, rewritten.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(codes, entry.length);
			WasmSections.writeRaw(codes, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, codes.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/** A replaced span: from, to, and what stands there instead. */
	private record Edit(int from, int to, byte[] bytes) {
	}

	private static byte[] rewrite(byte[] entry, List<Instr> code) {
		int n = code.size();
		// The block depth each instruction sits at: the function's own expressions are
		// depth 0, a block's, loop's, if's or try_table's body one deeper.
		int[] depth = new int[n];
		int d = 0;
		for (int i = 0; i < n; i++) {
			depth[i] = d;
			Instr in = code.get(i);
			if (in.isOpener()) {
				d++;
			}
			else if (in.op == Instruction.END) {
				d--;
			}
		}
		// Writes of every local and the reads of each.
		int locals = maxLocal(code) + 1;
		int[] writeCount = new int[locals];
		List<List<Integer>> reads = new ArrayList<>(locals);
		for (int l = 0; l < locals; l++) {
			reads.add(new ArrayList<>());
		}
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			if (in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
				if (in.a >= 0 && in.a < locals) {
					writeCount[(int) in.a]++;
				}
			}
			else if (in.op == Instruction.GET_LOCAL && in.a >= 0 && in.a < locals) {
				reads.get((int) in.a).add(i);
			}
		}
		// The qualifying copies: top-level local.get A; local.set B.
		int[] sourceOf = new int[n];
		Arrays.fill(sourceOf, -1);
		boolean[] deleted = new boolean[n];
		for (int i = 0; i + 1 < n; i++) {
			Instr get = code.get(i);
			Instr set = code.get(i + 1);
			if (get.op != Instruction.GET_LOCAL || set.op != Instruction.SET_LOCAL || depth[i] != 0
					|| depth[i + 1] != 0) {
				continue;
			}
			int a = (int) get.a;
			int b = (int) set.a;
			if (a == b || writeCount[a] != 0 || writeCount[b] != 1) {
				continue;
			}
			boolean before = false;
			for (int r : reads.get(b)) {
				if (r <= i + 1) {
					before = true;
					break;
				}
			}
			if (before) {
				continue;
			}
			deleted[i] = true;
			deleted[i + 1] = true;
			for (int r : reads.get(b)) {
				sourceOf[r] = a;
			}
		}
		List<Edit> edits = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			if (deleted[i]) {
				// A run of deleted instructions is one edit: the copy's two.
				int j = i;
				while (j + 1 < n && deleted[j + 1]) {
					j++;
				}
				edits.add(new Edit(code.get(i).start, code.get(j).end, new byte[0]));
				i = j;
			}
			else if (sourceOf[i] >= 0) {
				ByteArrayOutputStream bytes = new UnsynchronizedByteArrayOutputStream();
				bytes.write(Instruction.GET_LOCAL);
				WasmSections.writeU(bytes, sourceOf[i]);
				edits.add(new Edit(code.get(i).start, code.get(i).end, bytes.toByteArray()));
			}
		}
		if (edits.isEmpty()) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (Edit e : edits) {
			out.write(entry, copied, e.from() - copied);
			WasmSections.writeRaw(out, e.bytes());
			copied = e.to();
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	private static int maxLocal(List<Instr> code) {
		int max = -1;
		for (Instr in : code) {
			if (in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
				max = Math.max(max, (int) in.a);
			}
		}
		return max;
	}

}
