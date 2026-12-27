package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * What the passes before it leave behind them, taken in place, renumbering nothing:
 * <ul>
 * <li>the instructions behind an unconditional transfer up to its frame's {@code else} or
 * {@code end}, which no path reaches;</li>
 * <li>an {@code if} of a constant, a {@code block} of the arm taken, and a {@code br_if}
 * on one, a {@code br} or nothing;</li>
 * <li>a {@code block} or {@code loop} no branch names, whose instructions stay where they
 * are without it;</li>
 * <li>a {@code catch} whose landing only throws its payload on: an exception nobody
 * catches goes on by itself;</li>
 * <li>an {@code if}'s {@code else}, where the arm in front of it leaves and nothing names
 * the {@code if}: the other arm stands behind the {@code end};</li>
 * <li>a negation in front of an {@code if} with two arms, which change places;</li>
 * <li>a {@code br} to the function's end, a {@code return};</li>
 * <li>a {@code local.set} and the {@code local.get} of it, one {@code local.tee}, and a
 * value stored twice in the same local, stored once. {@link WasmPeephole} takes such a
 * pair where it finds one; these are the ones the merge of the locals and the blocks gone
 * from between them made.</li>
 * </ul>
 */
public final class WasmUntargetedBlocks {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	// The block type of a frame that takes and leaves nothing.
	private static final int EMPTY = 0x40;

	// A round's removals can leave more: a block whose only branch was behind a
	// transfer, a transfer that ended a block now unwrapped.
	private static final int ROUNDS = 4;

	private WasmUntargetedBlocks() {
	}

	/**
	 * Removes them from every body the code model reads.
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
		TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, SEC_TYPE)).payload());
		int[] functionTypes = WasmSections
			.parseFunctionSection(Objects.requireNonNull(WasmSections.find(sections, SEC_FUNCTION)).payload());
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			byte[] out = entry;
			try {
				out = unwrap(entry, types.func(functionTypes[d]), types);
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

	/**
	 * Removes them from one body.
	 * @param entry the code entry
	 * @param type the function's type
	 * @param types the module's types
	 * @return the entry without them; the input itself when it has none
	 */
	static byte[] unwrap(byte[] entry, FuncType type, TypeSection types) {
		byte[] out = entry;
		for (int round = 0; round < ROUNDS; round++) {
			byte[] next = rewriteEntry(out, WasmCodeModel.decode(out, types).code(), type.results().size());
			if (next == out) {
				break;
			}
			out = next;
		}
		return out;
	}

	private static byte[] rewriteEntry(byte[] entry, List<Instr> code, int results) {
		int n = code.size();
		// What is not written, a local.set written as the tee, a br_if as the br and a br
		// as the return it is, the ifs written as a block, and the ones whose arms change
		// places.
		boolean[] gone = new boolean[n];
		boolean[] retyped = new boolean[n];
		boolean[] decided = new boolean[n];
		boolean[] swapped = new boolean[n];
		boolean any = unreachable(code, gone);
		any |= decisions(code, gone, retyped, decided);
		any |= pairs(code, gone, retyped, swapped);
		boolean[] named = new boolean[n];
		@Nullable List<Catch>[] kept = keptCatches(code, gone);
		int[] frames = new int[16];
		int depth = 0;
		for (int i = 0; i < n; i++) {
			if (gone[i]) {
				continue;
			}
			Instr in = code.get(i);
			if (in.op == Instruction.TRY_TABLE) {
				// Its catches resolve outside it, against the labels around it.
				List<Catch> catches = Objects.requireNonNull(kept[i]);
				any |= catches.size() < Objects.requireNonNull(in.catches).size();
				for (Catch c : catches) {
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
			else if (in.op == Instruction.BR && returns(code, frames, depth, (int) in.a, results)) {
				retyped[i] = true;
				any = true;
			}
			else if (in.isBranch()) {
				name(named, frames, depth, (int) in.a);
			}
			else if (in.op == Instruction.BR_TABLE) {
				for (int label : Objects.requireNonNull(in.labels)) {
					name(named, frames, depth, label);
				}
			}
		}
		// The frames not written, and the ifs that end where their first arm does: at
		// their ends, inner before outer, since an arm leaves too where what stands last
		// in it is a frame that goes and whose own last instruction leaves.
		boolean[] bare = new boolean[n];
		boolean[] cut = new boolean[n];
		boolean[] leaves = new boolean[n];
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			if (gone[i]) {
				continue;
			}
			leaves[i] = in.transfers();
			if (in.op != Instruction.END || in.match < 0 || named[in.match]) {
				continue;
			}
			Instr opener = code.get(in.match);
			if (opener.op == Instruction.BLOCK || opener.op == Instruction.LOOP || decided[in.match]) {
				bare[in.match] = true;
				bare[i] = true;
				leaves[i] = leaves[last(gone, i)];
				any = true;
			}
			else if (opener.op == Instruction.IF && opener.elseIndex >= 0 && !gone[opener.elseIndex]
					&& Objects.requireNonNull(opener.blockType).params().isEmpty()) {
				// An if that takes parameters stays: its frame types them.
				boolean thenLeaves = leaves[last(gone, opener.elseIndex)];
				boolean elseLeaves = leaves[last(gone, i)];
				if (swapped[in.match] ? elseLeaves : thenLeaves) {
					cut[in.match] = true;
					bare[i] = true;
					leaves[i] = swapped[in.match] ? thenLeaves : elseLeaves;
					any = true;
				}
			}
		}
		if (!any) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(entry, 0, code.get(0).start);
		depth = 0;
		for (int i : order(code, swapped)) {
			if (gone[i]) {
				continue;
			}
			Instr in = code.get(i);
			if (in.op == Instruction.TRY_TABLE) {
				emitTryTable(out, entry, in, Objects.requireNonNull(kept[i]), frames, depth, bare);
			}
			else if (cut[i]) {
				out.write(Instruction.IF);
				out.write(EMPTY);
			}
			else if (in.op == Instruction.ELSE && cut[in.match]) {
				// The other arm is out of the frame from here on.
				out.write(Instruction.END);
				bare[in.match] = true;
			}
			else if (decided[i] && !bare[i]) {
				out.write(Instruction.BLOCK);
				out.write(entry, in.start + 1, in.end - in.start - 1);
			}
			else if (retyped[i]) {
				if (in.op == Instruction.BR) {
					out.write(Instruction.RETURN);
				}
				else if (in.op == Instruction.BR_IF) {
					out.write(Instruction.BR);
					WasmSections.writeU(out, adjusted((int) in.a, frames, depth, bare));
				}
				else {
					out.write(Instruction.TEE_LOCAL);
					out.write(entry, in.start + 1, in.end - in.start - 1);
				}
			}
			else if (in.isBranch()) {
				WasmCodeModel.writeBranch(out, entry, in, adjusted((int) in.a, frames, depth, bare));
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

	// Marks what stands behind an unconditional transfer in its frame.
	private static boolean unreachable(List<Instr> code, boolean[] gone) {
		int n = code.size();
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
			else if (in.transfers()) {
				// To the frame's else or end: nested frames inside open and close there.
				int stop = n - 1;
				if (depth > 0) {
					Instr opener = code.get(frames[depth - 1]);
					stop = opener.elseIndex > i ? opener.elseIndex : opener.match;
				}
				for (int k = i + 1; k < stop; k++) {
					gone[k] = true;
					any = true;
				}
				i = stop - 1;
			}
		}
		return any;
	}

	// Marks the ifs and the branches whose condition is a constant, negated or not: the
	// arm taken stays in the if's frame, and a branch always taken is a br.
	private static boolean decisions(List<Instr> code, boolean[] gone, boolean[] retyped, boolean[] decided) {
		boolean any = false;
		for (int i = 0; i < code.size(); i++) {
			if (gone[i] || code.get(i).op != Instruction.I32_CONST) {
				continue;
			}
			boolean holds = code.get(i).a != 0;
			int user = i + 1;
			while (code.get(user).op == Instruction.I32_EQZ) {
				holds = !holds;
				user++;
			}
			Instr in = code.get(user);
			if (in.op == Instruction.BR_IF) {
				Arrays.fill(gone, i, holds ? user : user + 1, true);
				retyped[user] = holds;
				any = true;
			}
			else if (in.op == Instruction.IF) {
				int otherwise = in.elseIndex < 0 ? in.match : in.elseIndex;
				Arrays.fill(gone, i, user, true);
				Arrays.fill(gone, holds ? otherwise : user + 1, holds ? in.match : Math.min(otherwise + 1, in.match),
						true);
				decided[user] = true;
				any = true;
			}
		}
		return any;
	}

	// The rules over two instructions next to each other.
	private static boolean pairs(List<Instr> code, boolean[] gone, boolean[] retyped, boolean[] swapped) {
		boolean any = false;
		for (int i = 0; i + 1 < code.size(); i++) {
			if (gone[i] || gone[i + 1]) {
				continue;
			}
			Instr in = code.get(i);
			Instr next = code.get(i + 1);
			if (in.op == Instruction.SET_LOCAL && next.op == Instruction.GET_LOCAL && in.a == next.a) {
				retyped[i] = true;
				gone[i + 1] = true;
			}
			else if (in.op == Instruction.TEE_LOCAL
					&& (next.op == Instruction.TEE_LOCAL || next.op == Instruction.SET_LOCAL) && in.a == next.a) {
				gone[i] = true;
			}
			else if (in.op == Instruction.I32_EQZ && next.op == Instruction.IF && next.elseIndex >= 0
					&& next.elseIndex + 1 < next.match) {
				gone[i] = true;
				swapped[i + 1] = true;
			}
			else if (in.op == Instruction.ELSE && next.op == Instruction.END) {
				gone[i] = true;
			}
			else {
				continue;
			}
			any = true;
		}
		return any;
	}

	// Whether a branch to the label is a return: to the function's own frame, or to the
	// end of one that hands the function's results on to the function's end.
	private static boolean returns(List<Instr> code, int[] frames, int depth, int label, int results) {
		if (label >= depth) {
			return true;
		}
		Instr frame = code.get(frames[depth - 1 - label]);
		if (frame.op == Instruction.LOOP) {
			return false;
		}
		while (Objects.requireNonNull(frame.blockType).results().size() == results) {
			Instr next = code.get(frame.match + 1);
			if (next.op == Instruction.RETURN || next.op == Instruction.END && next.match < 0) {
				return true;
			}
			if (next.op != Instruction.END && next.op != Instruction.ELSE) {
				return false;
			}
			frame = code.get(next.match);
		}
		return false;
	}

	// The last instruction written in front of i.
	private static int last(boolean[] gone, int i) {
		int last = i - 1;
		while (gone[last]) {
			last--;
		}
		return last;
	}

	// The instructions in the order they are written in: a swapped if's else arm first.
	private static int[] order(List<Instr> code, boolean[] swapped) {
		int n = code.size();
		int[] order = new int[n];
		int at = 0;
		ArrayDeque<int[]> spans = new ArrayDeque<>();
		spans.push(new int[] { 0, n });
		while (!spans.isEmpty()) {
			int[] span = spans.pop();
			for (int i = span[0]; i < span[1]; i++) {
				order[at++] = i;
				if (swapped[i]) {
					Instr in = code.get(i);
					spans.push(new int[] { in.match, span[1] });
					spans.push(new int[] { i + 1, in.elseIndex });
					spans.push(new int[] { in.elseIndex, in.elseIndex + 1 });
					spans.push(new int[] { in.elseIndex + 1, in.match });
					break;
				}
			}
		}
		return order;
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

	/**
	 * The catches each live {@code try_table} keeps, by the index of the instruction. One
	 * goes when all its landing does is throw the payload on under the tag it came with:
	 * without the clause the exception reaches what is around the landing by itself,
	 * unless a clause behind it or a {@code try_table} on the way there takes it.
	 */
	@SuppressWarnings("unchecked")
	private static @Nullable List<Catch>[] keptCatches(List<Instr> code, boolean[] gone) {
		int n = code.size();
		@Nullable List<Catch>[] kept = new List[n];
		int[] frames = new int[16];
		int depth = 0;
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			if (gone[i]) {
				continue;
			}
			if (in.op == Instruction.TRY_TABLE) {
				List<Catch> catches = Objects.requireNonNull(in.catches);
				List<Catch> keeps = new ArrayList<>(catches.size());
				for (int c = catches.size() - 1; c >= 0; c--) {
					Catch clause = catches.get(c);
					if (takes(keeps, clause.tag()) || !throwsOn(code, frames, depth, clause, kept)) {
						keeps.add(0, clause);
					}
				}
				kept[i] = keeps;
			}
			if (in.isOpener()) {
				frames = push(frames, depth++, i);
			}
			else if (in.op == Instruction.END && in.match >= 0) {
				depth--;
			}
		}
		return kept;
	}

	private static boolean throwsOn(List<Instr> code, int[] frames, int depth, Catch clause,
			@Nullable List<Catch>[] kept) {
		if (clause.kind() != Instruction.CATCH || clause.label() >= depth) {
			return false;
		}
		int target = depth - 1 - clause.label();
		Instr block = code.get(frames[target]);
		Instr landing = code.get(block.match + 1);
		if (block.op != Instruction.BLOCK || landing.op != Instruction.THROW || landing.a != clause.tag()) {
			return false;
		}
		for (int k = target + 1; k < depth; k++) {
			@Nullable List<Catch> between = kept[frames[k]];
			if (between != null && takes(between, clause.tag())) {
				return false;
			}
		}
		return true;
	}

	private static boolean takes(List<Catch> catches, int tag) {
		for (Catch c : catches) {
			if (c.kind() >= Instruction.CATCH_ALL || c.tag() == tag) {
				return true;
			}
		}
		return false;
	}

	private static void emitTryTable(ByteArrayOutputStream out, byte[] entry, Instr in, List<Catch> catches,
			int[] frames, int depth, boolean[] bare) {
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
