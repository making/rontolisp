package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A table of labels as the parts of it that say something.
 * <p>
 * A {@code br_table} holds a label for every index up to its last one, the default's
 * where no arm takes it: over keys that stand far apart it is mostly that label. Here
 * such a table is several, each over a stretch of the indices and tried one behind the
 * other, a stretch of one label a comparison; what none of them takes is the default's.
 *
 * <pre>
 * INDEX                                INDEX  local.tee $i  i32.const 900  i32.eq  br_if 3
 * br_table 1 2 3 0 .. 0 3 0 .. 0 4 5 0 block  local.get $i  i32.const 1400  i32.sub
 *                                        br_table 5 6 0  end
 *                                      local.get $i  br_table 1 2 3 0
 * </pre>
 *
 * Where most indices come to one arm that is not the default's, the parts are those of
 * the other labels, and behind them {@code local.get $i  i32.const N  i32.lt_u  br_if ARM
 * br DEFAULT}. A part costs a run some instructions, so it is one where that is eight
 * bytes less; a table is rewritten where that is fewer bytes.
 */
public final class WasmTableParts {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/** What a part must save beyond its own bytes: a test more for the indices behind. */
	private static final int LEAST_SAVED = 8;

	/** How many runs of labels one part is weighed over. */
	private static final int MAX_RUNS = 128;

	private static final int EMPTY = 0x40;

	private WasmTableParts() {
	}

	/**
	 * Rewrites the tables that are fewer bytes in parts.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with them rewritten; the input itself when it has none
	 */
	public static byte[] cut(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (codeSec == null) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, SEC_TYPE)).payload());
		int[] functionTypes = WasmSections
			.parseFunctionSection(Objects.requireNonNull(WasmSections.find(sections, SEC_FUNCTION)).payload());
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			done[d] = entry;
			if (WasmTabledArms.mayDispatch(entry)) {
				try {
					byte[] out = rewritten(entry, types, types.func(functionTypes[d]).params().size());
					done[d] = out.length < entry.length ? out : entry;
				}
				catch (RuntimeException ex) {
					// A body outside the code model's subset stays as it is.
				}
			}
		});
		boolean changed = false;
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies);
		for (int d = 0; d < bodies; d++) {
			byte[] entry = (byte[]) done[d];
			changed |= entry != entries.get(d);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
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

	private static byte[] rewritten(byte[] entry, TypeSection types, int params) {
		Body body = WasmCodeModel.decode(entry, types);
		List<Instr> code = body.code();
		int index = params + body.locals().size();
		int @Nullable [] parents = null;
		Map<Integer, byte[]> instead = new HashMap<>();
		boolean kept = false;
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			if (in.op != Instruction.BR_TABLE) {
				continue;
			}
			if (parents == null) {
				parents = WasmCodeModel.parents(code);
			}
			int[] labels = Objects.requireNonNull(in.labels);
			int target = WasmCodeModel.target(parents, i, labels[labels.length - 1]);
			byte @Nullable [] type = target < 0 ? null : type(entry, code.get(target));
			if (type == null) {
				continue;
			}
			Cut cut = Cut.of(labels, index, type);
			byte[] out = cut.written();
			if (out.length < in.end - in.start) {
				instead.put(i, out);
				kept |= cut.keepsIndex();
			}
		}
		if (instead.isEmpty()) {
			return entry;
		}
		List<ValType> locals = new ArrayList<>(body.locals());
		if (kept) {
			locals.add(ValType.I32);
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmCodeModel.writeLocals(out, locals);
		for (int i = 0; i < code.size(); i++) {
			byte @Nullable [] other = instead.get(i);
			if (other != null) {
				WasmSections.writeRaw(out, other);
			}
			else {
				out.write(entry, code.get(i).start, code.get(i).end - code.get(i).start);
			}
		}
		return out.toByteArray();
	}

	// The type of a block a branch out of which takes what a branch to the default's
	// does, or null where that is no block handing on what it takes.
	private static byte @Nullable [] type(byte[] entry, Instr target) {
		BlockType type = Objects.requireNonNull(target.blockType);
		if (target.op == Instruction.LOOP ? type.params().isEmpty() : type.results().isEmpty()) {
			return new byte[] { EMPTY };
		}
		return type.params().equals(type.results())
				? java.util.Arrays.copyOfRange(entry, type.rawStart(), type.rawEnd()) : null;
	}

	/**
	 * A stretch of a table's labels.
	 *
	 * @param from its first index
	 * @param to the index behind its last
	 */
	private record Part(int from, int to) {
	}

	/** A table in parts: those of the labels that are not {@code back}. */
	private static final class Cut {

		private final int[] labels;

		// The indices in front of the ones that are the default's to the end.
		private final int n;

		private final int otherwise;

		// The label of the indices no part takes: the default's, or one of an arm's.
		private final int back;

		private final int local;

		private final byte[] type;

		// Up to an index: the bytes of the labels one block further in, a zero for one
		// that goes on; of the labels as they are; and how often the label changes.
		private final int[] inner;

		private final int[] outer;

		private final int[] changes;

		// The parts a comparison takes, those a table in a block does, and the one whose
		// table stands last, the default's label its own.
		private final List<Part> tested = new ArrayList<>();

		private final List<Part> tabled = new ArrayList<>();

		private @Nullable Part last;

		private Cut(int[] labels, int n, int back, int local, byte[] type) {
			this.labels = labels;
			this.n = n;
			this.otherwise = labels[labels.length - 1];
			this.back = back;
			this.local = local;
			this.type = type;
			this.inner = new int[n + 1];
			this.outer = new int[n + 1];
			this.changes = new int[n + 1];
			for (int i = 0; i < n; i++) {
				this.inner[i + 1] = this.inner[i] + (labels[i] == back ? 1 : WasmSections.sizeU(labels[i] + 1));
				this.outer[i + 1] = this.outer[i] + WasmSections.sizeU(labels[i]);
				this.changes[i + 1] = this.changes[i] + (i > 0 && labels[i] != labels[i - 1] ? 1 : 0);
			}
			part();
		}

		// The parts beside the default's label, or beside the one most indices have.
		static Cut of(int[] labels, int local, byte[] type) {
			int n = labels.length - 1;
			int otherwise = labels[n];
			while (n > 0 && labels[n - 1] == otherwise) {
				n--;
			}
			Cut cut = new Cut(labels, n, otherwise, local, type);
			Map<Integer, Integer> counts = new HashMap<>();
			int most = otherwise;
			for (int i = 0; i < n; i++) {
				int count = counts.merge(labels[i], 1, Integer::sum);
				if (count > counts.getOrDefault(most, 0)) {
					most = labels[i];
				}
			}
			if (most != otherwise) {
				Cut other = new Cut(labels, n, most, local, type);
				if (other.written().length < cut.written().length) {
					return other;
				}
			}
			return cut;
		}

		// The runs of other labels in the parts of the fewest bytes, each charged what it
		// must save.
		private void part() {
			List<Part> runs = new ArrayList<>();
			for (int i = 0; i < this.n; i++) {
				if (this.labels[i] != this.back) {
					int from = i;
					while (i < this.n && this.labels[i] != this.back) {
						i++;
					}
					runs.add(new Part(from, i));
				}
			}
			int count = runs.size();
			int[] bytes = new int[count + 1];
			int[] cut = new int[count + 1];
			for (int e = 1; e <= count; e++) {
				bytes[e] = Integer.MAX_VALUE;
				for (int b = e - 1; b >= 0 && b >= e - MAX_RUNS; b--) {
					Part part = new Part(runs.get(b).from(), runs.get(e - 1).to());
					int all = bytes[b] + Math.min(tableBytes(part), testBytes(part)) + LEAST_SAVED;
					if (all < bytes[e]) {
						bytes[e] = all;
						cut[e] = b;
					}
				}
			}
			for (int e = count; e > 0; e = cut[e]) {
				Part part = new Part(runs.get(cut[e]).from(), runs.get(e - 1).to());
				(testBytes(part) <= tableBytes(part) ? this.tested : this.tabled).add(part);
			}
			if (this.back == this.otherwise) {
				// The one that saves the most behind the others, where it needs no block.
				int least = 1 + WasmSections.sizeU(this.otherwise);
				for (List<Part> parts : List.of(this.tested, this.tabled)) {
					for (Part part : parts) {
						int more = lastBytes(part) - Math.min(tableBytes(part), testBytes(part));
						if (more < least) {
							least = more;
							this.last = part;
						}
					}
				}
				this.tested.remove(this.last);
				this.tabled.remove(this.last);
			}
		}

		// local.get $i, less the part's first index
		private int readBytes(Part part) {
			return 1 + WasmSections.sizeU(this.local) + (part.from() == 0 ? 0 : 2 + WasmSections.sizeS(part.from()));
		}

		private int tableBytes(Part part) {
			return 1 + this.type.length + readBytes(part) + 1 + WasmSections.sizeU(part.to() - part.from())
					+ this.inner[part.to()] - this.inner[part.from()] + 1 + 1;
		}

		private int lastBytes(Part part) {
			return readBytes(part) + 1 + WasmSections.sizeU(part.to() - part.from()) + this.outer[part.to()]
					- this.outer[part.from()] + WasmSections.sizeU(this.otherwise);
		}

		// A comparison, where the part is of one label.
		private int testBytes(Part part) {
			if (this.changes[part.to()] != this.changes[part.from() + 1]) {
				return Integer.MAX_VALUE / 2;
			}
			int width = part.to() - part.from();
			return readBytes(part) + (width > 1 ? 2 + WasmSections.sizeS(width) : part.from() == 0 ? 1 : 0) + 1
					+ WasmSections.sizeU(this.labels[part.from()]);
		}

		// Whether the index is read more than once, off a local.
		boolean keepsIndex() {
			return this.tested.size() + this.tabled.size() > 0 && (this.last != null || this.back != this.otherwise
					|| this.tested.size() + this.tabled.size() > 1 || !this.tabled.isEmpty());
		}

		byte[] written() {
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			boolean first = true;
			for (Part part : this.tested) {
				int width = part.to() - part.from();
				if (width > 1) {
					index(out, first, part.from());
					constant(out, width, Instruction.I32_LT_U);
				}
				else {
					index(out, first, 0);
					if (part.from() == 0) {
						out.write(Instruction.I32_EQZ);
					}
					else {
						constant(out, part.from(), Instruction.I32_EQ);
					}
				}
				first = false;
				branch(out, Instruction.BR_IF, this.labels[part.from()]);
			}
			for (Part part : this.tabled) {
				if (first) {
					local(out, Instruction.SET_LOCAL);
				}
				out.write(Instruction.BLOCK);
				WasmSections.writeRaw(out, this.type);
				index(out, false, part.from());
				first = false;
				table(out, part, 1);
				out.write(Instruction.END);
			}
			Part last = this.last;
			if (last != null) {
				index(out, first, last.from());
				table(out, last, 0);
				return out.toByteArray();
			}
			if (this.back != this.otherwise) {
				index(out, first, 0);
				constant(out, this.n, Instruction.I32_LT_U);
				branch(out, Instruction.BR_IF, this.back);
			}
			else if (first) {
				out.write(Instruction.DROP);
			}
			branch(out, Instruction.BR, this.otherwise);
			return out.toByteArray();
		}

		// The index less a part's first: off the stack where nothing read it yet.
		private void index(ByteArrayOutputStream out, boolean first, int from) {
			if (!first) {
				local(out, Instruction.GET_LOCAL);
			}
			else if (keepsIndex()) {
				local(out, Instruction.TEE_LOCAL);
			}
			if (from != 0) {
				constant(out, from, Instruction.I32_SUB);
			}
		}

		private static void constant(ByteArrayOutputStream out, int value, int op) {
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, value);
			out.write(op);
		}

		private void local(ByteArrayOutputStream out, int op) {
			out.write(op);
			WasmSections.writeU(out, this.local);
		}

		// A part's labels, `in` blocks further in than they were.
		private void table(ByteArrayOutputStream out, Part part, int in) {
			out.write(Instruction.BR_TABLE);
			WasmSections.writeU(out, part.to() - part.from());
			for (int i = part.from(); i < part.to(); i++) {
				WasmSections.writeU(out, in > 0 && this.labels[i] == this.back ? 0 : this.labels[i] + in);
			}
			WasmSections.writeU(out, in > 0 ? 0 : this.otherwise);
		}

		private static void branch(ByteArrayOutputStream out, int op, int label) {
			out.write(op);
			WasmSections.writeU(out, label);
		}

	}

}
