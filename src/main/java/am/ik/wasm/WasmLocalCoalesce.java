package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Language-independent coalescing of a function's locals: two locals of one type whose
 * values are never needed at once share one slot. An emitter that hands out a fresh local
 * per temporary and never recycles one gives a {@code cond} of hundreds of arms, each
 * binding a temporary, hundreds of locals -- and an engine's baseline compiler keeps the
 * state of every local at every block it opens, so such a body compiles in a time that
 * grows with its locals times its depth (V8's Liftoff: a chain of 512 arms 33 ms with a
 * local an arm against 2 with one shared).
 * <p>
 * Two locals INTERFERE where one is written while the other is live -- some path from the
 * write reads the other's value before writing it ({@link WasmLocalFlow}) -- unless the
 * write copies the other ({@code local.get b; local.set a}: they hold one value there).
 * Every local holds its type's default where the function starts, so two locals read
 * there before any write hold one value, and interfere only by the writes above. A write
 * no path reads interferes as any other: {@link WasmLocalSink} in front of this pass
 * takes those.
 * <p>
 * The locals are coloured greedily in the order the body first names them, a local taking
 * the colour of one it copies where it can, else the lowest of its type no neighbour has;
 * a copy whose two locals take one colour goes (a {@code local.tee} of it leaves its
 * {@code local.get}). Each colour is one slot, at the place of the first local declared
 * with it, so no index grows and the declaration vector has no more runs. Parameters keep
 * their slots and take no local's: a parameter the body writes is one
 * {@link WasmI31Arguments} leaves alone. A body is left byte-for-byte as it is where no
 * two locals share, where its solution would take more than
 * {@link WasmLocalFlow#MAX_BITS}, or where it has an opcode {@link WasmCodeModel} does
 * not decode.
 * <p>
 * A pass over a shaken module, in front of {@link WasmLocalOrder}, which then sees the
 * frame it leaves. What it is worth: rontolisp's {@code .kb/startup-image.md}, "The first
 * request".
 */
public final class WasmLocalCoalesce {

	private WasmLocalCoalesce() {
	}

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/**
	 * Coalesces the locals of every code entry of a core module.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with its bodies coalesced; the input itself when none changes
	 */
	public static byte[] coalesce(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		for (Section s : sections) {
			if (s.id() == SEC_TYPE) {
				typeSec = s;
			}
			else if (s.id() == SEC_FUNCTION) {
				functionSec = s;
			}
			else if (s.id() == SEC_CODE) {
				codeSec = s;
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypeIdx.length) {
			return module;
		}
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			byte[] out;
			try {
				out = coalesceEntry(entry, types.func(defTypeIdx[d]).params().size());
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: the body stays as it is.
				out = entry;
			}
			done[d] = out;
		});
		List<byte[]> rewritten = new ArrayList<>(bodies);
		boolean changed = false;
		for (int d = 0; d < bodies; d++) {
			byte[] out = (byte[]) done[d];
			changed |= out != entries.get(d);
			rewritten.add(out);
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, rewritten.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(body, entry.length);
			WasmSections.writeRaw(body, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, body.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * Coalesces one code entry's locals.
	 * @param entry a code entry: the locals vector, then the instructions
	 * @param params the function's parameters, which come before its locals
	 * @return the entry with its locals coalesced, or {@code entry} itself when no two
	 * share
	 */
	static byte[] coalesceEntry(byte[] entry, int params) {
		List<ValType> declared = new ArrayList<>();
		WasmCodeModel.readLocals(entry, declared);
		// The candidates: the locals of a type at least two of them have, numbered
		// densely, each with the number of its type.
		Map<ValType, Integer> perType = new HashMap<>();
		for (ValType t : declared) {
			perType.merge(t, 1, Integer::sum);
		}
		int[] candidate = new int[params + declared.size()];
		Arrays.fill(candidate, -1);
		Map<ValType, Integer> typeIds = new HashMap<>();
		int[] typeOf = new int[declared.size()];
		int count = 0;
		for (int i = 0; i < declared.size(); i++) {
			ValType t = declared.get(i);
			if (perType.getOrDefault(t, 0) > 1) {
				typeOf[count] = typeIds.computeIfAbsent(t, k -> typeIds.size());
				candidate[params + i] = count++;
			}
		}
		if (count < 2 || (long) count * count > WasmLocalFlow.MAX_BITS) {
			return entry;
		}
		List<Instr> code = WasmCodeModel.decodeStructure(entry).code();
		WasmLocalFlow flow = new WasmLocalFlow(code);
		if ((long) flow.nodes() * count > WasmLocalFlow.MAX_BITS) {
			return entry;
		}
		Interference graph = new Interference(code, flow, candidate, count, typeOf);
		int[] colour = graph.colour(code, candidate, count, typeOf);
		// Each colour one slot, at the place of the first local declared with it.
		int[] slotOf = new int[count];
		Arrays.fill(slotOf, -1);
		int[] newIndex = new int[params + declared.size()];
		for (int p = 0; p < params; p++) {
			newIndex[p] = p;
		}
		List<ValType> kept = new ArrayList<>(declared.size());
		for (int i = 0; i < declared.size(); i++) {
			int c = candidate[params + i];
			if (c < 0) {
				newIndex[params + i] = params + kept.size();
				kept.add(declared.get(i));
			}
			else {
				if (slotOf[colour[c]] < 0) {
					slotOf[colour[c]] = params + kept.size();
					kept.add(declared.get(i));
				}
				newIndex[params + i] = slotOf[colour[c]];
			}
		}
		if (kept.size() == declared.size()) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		WasmCodeModel.writeLocals(out, kept);
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			if (!WasmLocalFlow.isLocalOp(in.op)) {
				out.write(entry, in.start, in.end - in.start);
				continue;
			}
			int slot = newIndex[(int) in.a];
			if (in.op == Instruction.GET_LOCAL && i + 1 < code.size()) {
				Instr next = code.get(i + 1);
				if ((next.op == Instruction.SET_LOCAL || next.op == Instruction.TEE_LOCAL)
						&& newIndex[(int) next.a] == slot) {
					// a copy into the slot it is read from: a set of it goes, a tee of it
					// leaves the read
					if (next.op == Instruction.TEE_LOCAL) {
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, slot);
					}
					i++;
					continue;
				}
			}
			out.write(in.op);
			WasmSections.writeU(out, slot);
		}
		return out.toByteArray();
	}

	/** The interference graph of a body's candidates, and the copies between them. */
	private static final class Interference {

		private final BitSet[] neighbours;

		private final WasmLocalFlow.Ints[] copies;

		/**
		 * A store interferes with every candidate of its type live behind it but the one
		 * it copies.
		 * @param candidate a local's candidate number by its index, -1 for the others
		 * @param count the candidates
		 * @param typeOf each candidate's type number: only candidates of one type are
		 * compared
		 */
		Interference(List<Instr> code, WasmLocalFlow flow, int[] candidate, int count, int[] typeOf) {
			this.neighbours = new BitSet[count];
			this.copies = new WasmLocalFlow.Ints[count];
			for (int c = 0; c < count; c++) {
				this.neighbours[c] = new BitSet();
			}
			flow.stores(candidate, new BitSet(), (at, c, live) -> {
				int copied = -1;
				if (at > 0 && code.get(at - 1).op == Instruction.GET_LOCAL) {
					copied = candidate[(int) code.get(at - 1).a];
					if (copied >= 0 && typeOf[copied] == typeOf[c] && copied != c) {
						copies(c, copied);
					}
				}
				for (int other = live.nextSetBit(0); other >= 0; other = live.nextSetBit(other + 1)) {
					if (other != c && other != copied && typeOf[other] == typeOf[c]) {
						add(c, other);
					}
				}
			});
		}

		void add(int a, int b) {
			this.neighbours[a].set(b);
			this.neighbours[b].set(a);
		}

		void copies(int a, int b) {
			for (int[] pair : new int[][] { { a, b }, { b, a } }) {
				if (this.copies[pair[0]] == null) {
					this.copies[pair[0]] = new WasmLocalFlow.Ints();
				}
				this.copies[pair[0]].add(pair[1]);
			}
		}

		/**
		 * Colours the candidates greedily, in the order the body first names them (the
		 * ones it never names last): a candidate takes the colour of one it copies where
		 * no neighbour has it, else the lowest of its type no neighbour has, else a new
		 * one.
		 * @return each candidate's colour
		 */
		int[] colour(List<Instr> code, int[] candidate, int count, int[] typeOf) {
			int[] order = new int[count];
			boolean[] placed = new boolean[count];
			int size = 0;
			for (Instr in : code) {
				if (WasmLocalFlow.isLocalOp(in.op)) {
					int c = candidate[(int) in.a];
					if (c >= 0 && !placed[c]) {
						placed[c] = true;
						order[size++] = c;
					}
				}
			}
			for (int c = 0; c < count; c++) {
				if (!placed[c]) {
					order[size++] = c;
				}
			}
			int[] colour = new int[count];
			Arrays.fill(colour, -1);
			List<WasmLocalFlow.Ints> byType = new ArrayList<>();
			int colours = 0;
			BitSet taken = new BitSet();
			for (int k = 0; k < count; k++) {
				int c = order[k];
				taken.clear();
				BitSet near = this.neighbours[c];
				for (int other = near.nextSetBit(0); other >= 0; other = near.nextSetBit(other + 1)) {
					if (colour[other] >= 0) {
						taken.set(colour[other]);
					}
				}
				int chosen = -1;
				WasmLocalFlow.Ints partners = this.copies[c];
				if (partners != null) {
					for (int j = 0; j < partners.size() && chosen < 0; j++) {
						int partner = colour[partners.get(j)];
						if (partner >= 0 && !taken.get(partner)) {
							chosen = partner;
						}
					}
				}
				while (byType.size() <= typeOf[c]) {
					byType.add(new WasmLocalFlow.Ints());
				}
				WasmLocalFlow.Ints ofType = byType.get(typeOf[c]);
				for (int j = 0; j < ofType.size() && chosen < 0; j++) {
					if (!taken.get(ofType.get(j))) {
						chosen = ofType.get(j);
					}
				}
				if (chosen < 0) {
					chosen = colours++;
					ofType.add(chosen);
				}
				colour[c] = chosen;
			}
			return colour;
		}

	}

}
