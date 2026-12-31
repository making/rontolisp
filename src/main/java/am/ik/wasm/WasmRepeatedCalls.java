package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A run of calls of one function, each of what the one before answered, becomes a call of
 * the function that applies it as often as a count says: {@code X; call F; call F; ...}
 * is {@code i32.const n; ref.i31; X; call G}. Only in a module that calls {@code G}
 * anyway, and from more than one place: a function called once goes into its caller.
 */
public final class WasmRepeatedCalls {

	private static final int SEC_TYPE = 1;

	private static final int SEC_CODE = 10;

	/** What a call takes at the least. */
	private static final int CALL = 2;

	/** What a call of {@code G} takes with its count. */
	private static final int COUNTED = 2 + 2 + CALL;

	/** The calls of the shortest run that is no fewer bytes than one of {@code G}. */
	private static final int MIN_RUN = COUNTED / CALL;

	private WasmRepeatedCalls() {
	}

	/**
	 * A run: where the value it begins with is computed from, where its calls begin and
	 * end, and how many they are.
	 */
	private record Run(int operand, int start, int end, int times) {
	}

	/** Bytes that take the place of others. */
	private record Edit(int from, int to, byte[] bytes) {
	}

	/**
	 * Replaces the runs of a function.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param applied the function {@code F}, which takes one value and answers one of its
	 * type
	 * @param counted the function {@code G}, which takes the count, an {@code i31}, and
	 * then the value
	 * @return the rewritten module, or the input itself when nothing is replaced
	 */
	public static byte[] count(byte[] module, int applied, int counted) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int imported = functionTypes.length - entries.size();
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections, entries);
		List<List<Run>> runs = new ArrayList<>(entries.size());
		int callers = 0;
		boolean found = false;
		for (int d = 0; d < reachable.length; d++) {
			runs.add(List.of());
			if (!reachable[d]) {
				continue;
			}
			int calls = 0;
			for (Ref r : WasmSections.scanBody(entries.get(d))) {
				if (r.kind() == RefKind.FUNC) {
					calls += r.index() == applied ? 1 : 0;
					callers += r.index() == counted ? 1 : 0;
				}
			}
			if (calls < MIN_RUN) {
				continue;
			}
			int defined = d;
			List<Run> own = WasmBodyRefusal.attempt(List.of(), () -> {
				@Nullable WasmBodyTree tree = WasmBodyTree.of(entries.get(defined), types.func(functionTypes[imported + defined]),
						types, functionTypes);
				List<Run> of = new ArrayList<>();
				if (tree != null && tree.measure()) {
					find(tree.root.body, applied, of);
				}
				return of;
			});
			runs.set(d, own);
			found |= !own.isEmpty();
		}
		if (callers < 2 || !found) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size());
		for (int d = 0; d < reachable.length; d++) {
			byte[] entry = rewrite(entries.get(d), runs.get(d), counted);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	private static void find(List<Node> nodes, int applied, List<Run> out) {
		int times = 0;
		for (int i = 0; i <= nodes.size(); i++) {
			@Nullable Node node = i < nodes.size() ? nodes.get(i) : null;
			if (node != null && node.is(Instruction.CALL) && node.in.a == applied) {
				times++;
				continue;
			}
			if (times >= MIN_RUN && nodes.get(i - times).before != WasmBodyTree.UNREACHABLE) {
				int operand = WasmBodyTree.start(nodes, i - times);
				if (operand >= 0) {
					out.add(new Run(nodes.get(operand).in.start, nodes.get(i - times).in.start, nodes.get(i - 1).in.end,
							times));
				}
			}
			times = 0;
			if (node != null && node.frame != null) {
				node.frame.arms().forEach(arm -> find(arm, applied, out));
			}
		}
	}

	private static byte[] rewrite(byte[] entry, List<Run> runs, int counted) {
		if (runs.isEmpty()) {
			return entry;
		}
		List<Edit> edits = new ArrayList<>();
		// Of the runs whose values begin at one place the last is the outermost, whose
		// count goes under the others'.
		for (Run run : runs.reversed()) {
			ByteArrayOutputStream count = new UnsynchronizedByteArrayOutputStream();
			count.write(Instruction.I32_CONST);
			WasmSections.writeS(count, run.times());
			count.write(Instruction.GC_PREFIX);
			count.write(Instruction.I31_REF_NEW);
			ByteArrayOutputStream call = new UnsynchronizedByteArrayOutputStream();
			call.write(Instruction.CALL);
			WasmSections.writeU(call, counted);
			edits.add(new Edit(run.operand(), run.operand(), count.toByteArray()));
			edits.add(new Edit(run.start(), run.end(), call.toByteArray()));
		}
		edits.sort(Comparator.comparingInt(Edit::from));
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int copied = 0;
		for (Edit edit : edits) {
			out.write(entry, copied, edit.from() - copied);
			WasmSections.writeRaw(out, edit.bytes());
			copied = edit.to();
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

}
