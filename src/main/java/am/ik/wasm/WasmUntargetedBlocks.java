package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The structure the folds leave behind them: the instructions behind an unconditional
 * transfer up to its frame's {@code else} or {@code end}, which no path reaches, and a
 * {@code block} or {@code loop} no branch names, whose instructions stay where they are
 * without it. Neither changes what a program does: a label no branch takes is nothing at
 * run time, and the code behind a transfer never runs. In place, renumbering nothing.
 */
public final class WasmUntargetedBlocks {

	private static final int SEC_CODE = 10;

	// A round's removals can leave more: a block whose only branch was behind a
	// transfer, a transfer that ended a block now unwrapped.
	private static final int ROUNDS = 4;

	private WasmUntargetedBlocks() {
	}

	/**
	 * Removes both from every body the code model reads.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module without them; the input itself when it has none
	 */
	public static byte[] unwrap(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (codeSec == null) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			byte[] out = entry;
			try {
				for (int round = 0; round < ROUNDS; round++) {
					byte[] next = rewriteEntry(out, WasmCodeModel.decodeStructure(out).code());
					if (next == out) {
						break;
					}
					out = next;
				}
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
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
		boolean[] dead = new boolean[n];
		boolean any = false;
		int[] frames = new int[16];
		int depth = 0;
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			if (in.isOpener()) {
				frames = push(frames, depth++, i);
			}
			else if (in.op == Instruction.END) {
				if (in.match >= 0) {
					depth--;
				}
			}
			else if (transfers(in)) {
				// To the frame's else or end: nested frames inside open and close there.
				int stop = n - 1;
				if (depth > 0) {
					Instr opener = code.get(frames[depth - 1]);
					stop = opener.elseIndex > i ? opener.elseIndex : opener.match;
				}
				for (int k = i + 1; k < stop; k++) {
					dead[k] = true;
					any = true;
				}
				i = stop - 1;
			}
		}
		boolean[] named = new boolean[n];
		depth = 0;
		for (int i = 0; i < n; i++) {
			if (dead[i]) {
				continue;
			}
			Instr in = code.get(i);
			if (in.op == Instruction.TRY_TABLE) {
				// Its catches resolve outside it, against the labels around it.
				for (Catch c : Objects.requireNonNull(in.catches)) {
					name(named, frames, depth, c.label());
				}
			}
			if (in.isOpener()) {
				frames = push(frames, depth++, i);
			}
			else if (in.op == Instruction.END) {
				if (in.match >= 0) {
					depth--;
				}
			}
			else if (in.op == Instruction.BR || in.op == Instruction.BR_IF || in.isCastBranch()) {
				name(named, frames, depth, (int) in.a);
			}
			else if (in.op == Instruction.BR_TABLE) {
				for (int label : Objects.requireNonNull(in.labels)) {
					name(named, frames, depth, label);
				}
			}
		}
		boolean[] bare = new boolean[n];
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			if (!dead[i] && !named[i] && (in.op == Instruction.BLOCK || in.op == Instruction.LOOP)) {
				bare[i] = true;
				bare[in.match] = true;
				any = true;
			}
		}
		if (!any) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(entry, 0, code.get(0).start);
		depth = 0;
		for (int i = 0; i < n; i++) {
			if (dead[i]) {
				continue;
			}
			Instr in = code.get(i);
			if (in.op == Instruction.TRY_TABLE) {
				emitTryTable(out, entry, in, frames, depth, bare);
			}
			else if (in.op == Instruction.BR || in.op == Instruction.BR_IF) {
				int label = adjusted((int) in.a, frames, depth, bare);
				if (label == in.a) {
					out.write(entry, in.start, in.end - in.start);
				}
				else {
					out.write(in.op);
					WasmSections.writeU(out, label);
				}
			}
			else if (in.isCastBranch()) {
				int label = adjusted((int) in.a, frames, depth, bare);
				if (label == in.a) {
					out.write(entry, in.start, in.end - in.start);
				}
				else {
					// 0xFB, the sub-opcode, the flags, the label, the two heap types.
					int[] p = { in.start + 1 };
					WasmSections.readU(entry, p);
					p[0]++;
					int labelStart = p[0];
					WasmSections.readU(entry, p);
					out.write(entry, in.start, labelStart - in.start);
					WasmSections.writeU(out, label);
					out.write(entry, p[0], in.end - p[0]);
				}
			}
			else if (in.op == Instruction.BR_TABLE) {
				int[] labels = Objects.requireNonNull(in.labels);
				out.write(in.op);
				WasmSections.writeU(out, labels.length - 1);
				for (int label : labels) {
					WasmSections.writeU(out, adjusted(label, frames, depth, bare));
				}
			}
			else if (!bare[i]) {
				out.write(entry, in.start, in.end - in.start);
			}
			if (in.isOpener()) {
				frames = push(frames, depth++, i);
			}
			else if (in.op == Instruction.END && in.match >= 0) {
				depth--;
			}
		}
		return out.toByteArray();
	}

	private static boolean transfers(Instr in) {
		int op = in.op;
		return op == Instruction.UNREACHABLE || op == Instruction.BR || op == Instruction.BR_TABLE
				|| op == Instruction.RETURN || op == Instruction.THROW || op == Instruction.THROW_REF
				|| op == Instruction.RETURN_CALL;
	}

	private static int[] push(int[] frames, int depth, int opener) {
		int[] grown = depth == frames.length ? Arrays.copyOf(frames, depth * 2) : frames;
		grown[depth] = opener;
		return grown;
	}

	private static void name(boolean[] named, int[] frames, int depth, int label) {
		if (label < depth) {
			named[frames[depth - 1 - label]] = true;
		}
	}

	// A label less the frames between the branch and its target that go.
	private static int adjusted(int label, int[] frames, int depth, boolean[] bare) {
		int adjusted = label;
		for (int k = Math.max(0, depth - label); k < depth; k++) {
			if (bare[frames[k]]) {
				adjusted--;
			}
		}
		return adjusted;
	}

	private static void emitTryTable(ByteArrayOutputStream out, byte[] entry, Instr in, int[] frames, int depth,
			boolean[] bare) {
		List<Catch> catches = Objects.requireNonNull(in.catches);
		BlockType bt = Objects.requireNonNull(in.blockType);
		out.write(Instruction.TRY_TABLE);
		out.write(entry, bt.rawStart(), bt.rawEnd() - bt.rawStart());
		WasmSections.writeU(out, catches.size());
		for (Catch c : catches) {
			out.write(c.kind());
			if (c.kind() == 0x00 || c.kind() == 0x01) {
				WasmSections.writeU(out, c.tag());
			}
			WasmSections.writeU(out, adjusted(c.label(), frames, depth, bare));
		}
	}

}
