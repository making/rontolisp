package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A block a failed cast is the only way out of -- it opens with {@code local.get L;
 * br_on_cast_fail 0}, nothing else branches to it, and nothing falls off its end -- ends
 * holding the value of {@code L} it was cast from, so a {@code drop; local.get L} behind
 * its {@code end} re-reads what is already on the stack, and goes. rontolisp's speed
 * levels read a structure's slot inline this way and call the reader on the miss
 * ({@code .kb/defstruct.md}, "A call of a predicate or a reader is the primitive"). In
 * place, renumbering nothing; behind {@link WasmUnusedParams}, which deletes the
 * environment the miss's call pushed between the two, and {@link WasmLocalCopies}: a
 * re-read another local keeps is a copy, gone with that local.
 */
public final class WasmCastMisses {

	private static final int SEC_TYPE = 1;

	private static final int SEC_CODE = 10;

	private WasmCastMisses() {
	}

	/**
	 * Deletes every such re-read.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module without them; the input itself when it has none
	 */
	public static byte[] rewrite(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			byte[] out = entry;
			try {
				out = rewriteEntry(entry, WasmCodeModel.decode(entry, types).code());
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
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
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, rewritten.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	private static byte[] rewriteEntry(byte[] entry, List<Instr> code) {
		int n = code.size();
		List<int[]> gone = new ArrayList<>();
		for (int b = 0; b + 4 < n; b++) {
			Instr block = code.get(b);
			if (block.op != Instruction.BLOCK || block.blockType == null || !block.blockType.params().isEmpty()
					|| block.blockType.results().size() != 1) {
				continue;
			}
			int end = block.match;
			Instr read = code.get(b + 1);
			Instr cast = code.get(b + 2);
			if (read.op != Instruction.GET_LOCAL || !cast.isCastBranch() || cast.sub != 0x19 || cast.a != 0
					|| end + 2 >= n || code.get(end + 1).op != Instruction.DROP
					|| code.get(end + 2).op != Instruction.GET_LOCAL || code.get(end + 2).a != read.a
					|| !onlyWayOut(code, b, end)) {
				continue;
			}
			gone.add(new int[] { code.get(end + 1).start, code.get(end + 2).end });
		}
		if (gone.isEmpty()) {
			return entry;
		}
		// A block inside another opens behind it and ends in front of it.
		gone.sort(Comparator.comparingInt(span -> span[0]));
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int copied = 0;
		for (int[] span : gone) {
			out.write(entry, copied, span[0] - copied);
			copied = span[1];
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	// Whether the cast at b + 2 is the only way to the block's end: no other branch
	// inside
	// names the block, and the instruction before its end never falls through.
	private static boolean onlyWayOut(List<Instr> code, int b, int end) {
		Instr last = code.get(end - 1);
		boolean leaves = last.op == Instruction.BR || last.op == Instruction.RETURN
				|| last.op == Instruction.UNREACHABLE || last.op == Instruction.THROW
				|| last.op == Instruction.THROW_REF || last.op == Instruction.RETURN_CALL
				|| last.op == Instruction.BR_TABLE;
		if (!leaves || last.op == Instruction.BR && last.a == 0) {
			return false;
		}
		int depth = 0;
		for (int i = b + 1; i < end; i++) {
			Instr in = code.get(i);
			int op = in.op;
			if (in.isOpener()) {
				if (op == Instruction.TRY_TABLE) {
					for (Catch c : Objects.requireNonNull(in.catches)) {
						if (c.label() == depth) {
							return false;
						}
					}
				}
				depth++;
				continue;
			}
			if (op == Instruction.END) {
				depth--;
				continue;
			}
			if (i == b + 2) {
				continue;
			}
			if (in.isBranch() && in.a == depth) {
				return false;
			}
			if (op == Instruction.BR_TABLE) {
				for (int label : Objects.requireNonNull(in.labels)) {
					if (label == depth) {
						return false;
					}
				}
			}
		}
		return true;
	}

}
