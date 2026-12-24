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
 * A copy {@code local.get A; local.set B} -- the two instructions adjacent at any block
 * depth -- is the reads of B: where nothing writes A anywhere in the function, nothing
 * else writes B, and the copy dominates every read of B, B holds A's value from there on
 * and no other value, so each read of B takes A and the copy goes. Of a copy by
 * {@code local.tee B}, whose value something takes, the {@code local.get A} stays: an
 * argument the body of a moved callee reads first. The dominance is over the function's
 * flow graph (a copy in a block, an arm or a loop only where every path to a read passes
 * it, and a copy in a {@code try_table} body only where no exception can reach a read
 * without passing it). In place, renumbering nothing
 * ({@code .kb/optimize-dead-code-elimination.md}, "A copy the forward propagation
 * takes").
 */
public final class WasmLocalCopies {

	private static final int SEC_TYPE = 1;

	private static final int SEC_CODE = 10;

	private static final int NONE = -1;

	private WasmLocalCopies() {
	}

	/**
	 * Removes the copies that qualify and points their reads at the source.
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
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			byte[] out = entry;
			try {
				out = rewrite(entry, WasmCodeModel.decode(entry, types).code());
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
		// The qualifying copies: local.get A; local.set B or local.tee B, B's every read
		// dominated by the copy.
		int[] sourceOf = new int[n];
		Arrays.fill(sourceOf, NONE);
		boolean[] deleted = new boolean[n];
		@Nullable Dominators dominators = null;
		for (int i = 0; i + 1 < n; i++) {
			Instr get = code.get(i);
			Instr set = code.get(i + 1);
			if (get.op != Instruction.GET_LOCAL
					|| (set.op != Instruction.SET_LOCAL && set.op != Instruction.TEE_LOCAL)) {
				continue;
			}
			int a = (int) get.a;
			int b = (int) set.a;
			if (a == b || a < 0 || a >= locals || b < 0 || b >= locals || writeCount[a] != 0 || writeCount[b] != 1) {
				continue;
			}
			if (dominators == null) {
				dominators = new Dominators(successors(code));
			}
			if (!dominators.reachable(i + 1)) {
				continue;
			}
			boolean all = true;
			for (int r : reads.get(b)) {
				if (!dominators.dominates(i + 1, r)) {
					all = false;
					break;
				}
			}
			if (!all) {
				continue;
			}
			// what a tee left on the stack is still A's to give
			deleted[i] = set.op == Instruction.SET_LOCAL;
			deleted[i + 1] = true;
			for (int r : reads.get(b)) {
				sourceOf[r] = a;
			}
		}
		List<Edit> edits = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			if (deleted[i]) {
				// A run of deleted instructions is one edit: a copy's two, a tee.
				int j = i;
				while (j + 1 < n && deleted[j + 1]) {
					j++;
				}
				edits.add(new Edit(code.get(i).start, code.get(j).end, new byte[0]));
				i = j;
			}
			else if (sourceOf[i] != NONE) {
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

	// --- the flow graph ----------------------------------------------------------------

	/** A block frame of the structured code: where a branch to it goes. */
	private record Frame(int opener, int match, boolean loop) {
	}

	/**
	 * The successors of each instruction and of a synthetic exit node past the last (the
	 * function's own label branches to it). A structured block falls through; an
	 * {@code if} to its arms; a branch to its label's target; a terminator nowhere; an
	 * instruction inside a {@code try_table} body to each of the table's catch labels
	 * (conservatively, as any of them may throw).
	 */
	private static int[][] successors(List<Instr> code) {
		int n = code.size();
		int[][] succ = new int[n + 1][];
		succ[n] = new int[0];
		List<Frame> stack = new ArrayList<>();
		// the function's own body block: its label is the function's exit
		stack.add(new Frame(-1, n - 1, false));
		List<int[]> catches = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			int op = in.op;
			if (op == Instruction.BLOCK || op == Instruction.LOOP || op == Instruction.TRY_TABLE) {
				if (op == Instruction.TRY_TABLE && in.catches != null && !in.catches.isEmpty()) {
					int[] range = new int[2 + in.catches.size()];
					range[0] = i + 1;
					range[1] = in.match;
					int k = 2;
					for (WasmCodeModel.Catch c : in.catches) {
						range[k++] = target(stack, c.label());
					}
					catches.add(range);
				}
				succ[i] = new int[] { i + 1 };
				stack.add(new Frame(i, in.match, op == Instruction.LOOP));
			}
			else if (op == Instruction.IF) {
				int falseTarget = in.elseIndex >= 0 ? in.elseIndex + 1 : in.match + 1;
				succ[i] = new int[] { i + 1, falseTarget };
				stack.add(new Frame(i, in.match, false));
			}
			else if (op == Instruction.ELSE) {
				Frame frame = stack.get(stack.size() - 1);
				succ[i] = new int[] { frame.match() + 1 };
			}
			else if (op == Instruction.END) {
				succ[i] = i == n - 1 ? new int[0] : new int[] { i + 1 };
				stack.remove(stack.size() - 1);
			}
			else if (op == Instruction.BR) {
				succ[i] = new int[] { target(stack, (int) in.a) };
			}
			else if (in.isConditionalBranch()) {
				succ[i] = new int[] { target(stack, (int) in.a), i + 1 };
			}
			else if (op == Instruction.BR_TABLE) {
				int[] labels = in.labels != null ? in.labels : new int[0];
				int[] s = new int[labels.length];
				for (int k = 0; k < labels.length; k++) {
					s[k] = target(stack, labels[k]);
				}
				succ[i] = s;
			}
			else if (op == Instruction.RETURN || op == Instruction.UNREACHABLE || op == Instruction.THROW
					|| op == Instruction.THROW_REF || op == Instruction.RETURN_CALL
					|| op == Instruction.RETURN_CALL_REF) {
				succ[i] = new int[0];
			}
			else {
				succ[i] = new int[] { i + 1 };
			}
		}
		if (!stack.isEmpty()) {
			throw new IllegalStateException("unbalanced blocks");
		}
		for (int[] range : catches) {
			int start = range[0];
			int end = range[1];
			int[] targets = Arrays.copyOfRange(range, 2, range.length);
			for (int j = start; j < end; j++) {
				if (mayThrow(code.get(j))) {
					succ[j] = concat(succ[j], targets);
				}
			}
		}
		return succ;
	}

	/**
	 * Whether an instruction may raise an exception a {@code try_table} catches: a call
	 * (an import's included) or a throw. Other instructions trap, which no catch sees.
	 */
	private static boolean mayThrow(Instr in) {
		int op = in.op;
		return op == Instruction.CALL || op == Instruction.CALL_INDIRECT || op == Instruction.RETURN_CALL
				|| op == Instruction.CALL_REF || op == Instruction.RETURN_CALL_REF || op == Instruction.THROW
				|| op == Instruction.THROW_REF;
	}

	private static int[] concat(int[] a, int[] b) {
		if (a.length == 0) {
			return b;
		}
		if (b.length == 0) {
			return a;
		}
		int[] out = Arrays.copyOf(a, a.length + b.length);
		System.arraycopy(b, 0, out, a.length, b.length);
		return out;
	}

	/**
	 * Where a branch to the given label depth goes: a loop's start, else after its end.
	 */
	private static int target(List<Frame> stack, int depth) {
		int at = stack.size() - 1 - depth;
		if (at < 0 || at >= stack.size()) {
			throw new IllegalStateException("branch depth out of range");
		}
		Frame frame = stack.get(at);
		return frame.loop() ? frame.opener() : frame.match() + 1;
	}

	/**
	 * Dominators of the flow graph reached from the first instruction (Cooper, Harvey and
	 * Kennedy's iterative immediate dominators over reverse postorder), answering whether
	 * one node lies on every path from the entry to another.
	 */
	private static final class Dominators {

		private final int[] tin;

		private final int[] tout;

		Dominators(int[][] succ) {
			int nodes = succ.length;
			int[] post = new int[nodes];
			int[] rpoIndex = new int[nodes];
			Arrays.fill(rpoIndex, NONE);
			// iterative depth-first search from instruction 0, postorder
			int[] state = new int[nodes];
			int[] next = new int[nodes];
			int[] stack = new int[nodes];
			int sp = 0;
			int pc = 0;
			stack[sp++] = 0;
			state[0] = 1;
			while (sp > 0) {
				int u = stack[sp - 1];
				if (next[u] < succ[u].length) {
					int v = succ[u][next[u]++];
					if (state[v] == 0) {
						state[v] = 1;
						stack[sp++] = v;
					}
				}
				else {
					state[u] = 2;
					post[pc++] = u;
					sp--;
				}
			}
			int[] rpo = new int[pc];
			for (int k = 0; k < pc; k++) {
				rpo[k] = post[pc - 1 - k];
				rpoIndex[rpo[k]] = k;
			}
			int[] predCount = new int[nodes];
			for (int k = 0; k < pc; k++) {
				int u = rpo[k];
				for (int v : succ[u]) {
					if (rpoIndex[v] != NONE) {
						predCount[v]++;
					}
				}
			}
			int[][] preds = new int[nodes][];
			for (int k = 0; k < pc; k++) {
				preds[rpo[k]] = new int[predCount[rpo[k]]];
			}
			int[] fill = new int[nodes];
			for (int k = 0; k < pc; k++) {
				int u = rpo[k];
				for (int v : succ[u]) {
					if (rpoIndex[v] != NONE) {
						preds[v][fill[v]++] = u;
					}
				}
			}
			int[] idom = new int[nodes];
			Arrays.fill(idom, NONE);
			idom[0] = 0;
			boolean changed = true;
			while (changed) {
				changed = false;
				for (int k = 1; k < pc; k++) {
					int b = rpo[k];
					int newIdom = NONE;
					for (int p : preds[b]) {
						if (idom[p] == NONE) {
							continue;
						}
						newIdom = newIdom == NONE ? p : intersect(p, newIdom, idom, rpoIndex);
					}
					if (newIdom != NONE && idom[b] != newIdom) {
						idom[b] = newIdom;
						changed = true;
					}
				}
			}
			// the dominator tree's entry and exit times: a dominates b iff a's interval
			// encloses b's
			int[] childCount = new int[nodes];
			for (int k = 1; k < pc; k++) {
				childCount[idom[rpo[k]]]++;
			}
			int[][] children = new int[nodes][];
			for (int k = 0; k < pc; k++) {
				children[rpo[k]] = new int[childCount[rpo[k]]];
			}
			int[] placed = new int[nodes];
			for (int k = 1; k < pc; k++) {
				int b = rpo[k];
				children[idom[b]][placed[idom[b]]++] = b;
			}
			this.tin = new int[nodes];
			this.tout = new int[nodes];
			Arrays.fill(this.tin, NONE);
			int clock = 0;
			int[] at = new int[nodes];
			int[] walk = new int[nodes];
			int top = 0;
			walk[top++] = 0;
			this.tin[0] = clock++;
			while (top > 0) {
				int u = walk[top - 1];
				if (children[u] != null && at[u] < children[u].length) {
					int v = children[u][at[u]++];
					this.tin[v] = clock++;
					walk[top++] = v;
				}
				else {
					this.tout[u] = clock++;
					top--;
				}
			}
		}

		private static int intersect(int a, int b, int[] idom, int[] rpoIndex) {
			while (a != b) {
				while (rpoIndex[a] > rpoIndex[b]) {
					a = idom[a];
				}
				while (rpoIndex[b] > rpoIndex[a]) {
					b = idom[b];
				}
			}
			return a;
		}

		boolean reachable(int node) {
			return node >= 0 && node < this.tin.length && this.tin[node] != NONE;
		}

		/** Whether {@code a} lies on every path from the entry to {@code b}. */
		boolean dominates(int a, int b) {
			return reachable(a) && reachable(b) && this.tin[a] <= this.tin[b] && this.tout[b] <= this.tout[a];
		}

	}

}
