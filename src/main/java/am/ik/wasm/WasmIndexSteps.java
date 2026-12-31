package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * An index one function steps down by a call of the difference of any two numbers is
 * stepped where it stands: {@code X; i32.const n; ref.i31; call F} is
 * {@code X; ref.cast i31; i31.get_s; i32.const n; i32.sub; ref.i31}. Only in a module
 * nothing else of which calls {@code F}, which leaves it then with what it alone calls:
 * anywhere else the call is the fewer bytes.
 */
public final class WasmIndexSteps {

	private static final int SEC_TYPE = 1;

	private static final int SEC_CODE = 10;

	private WasmIndexSteps() {
	}

	/**
	 * Rewrites the steps of one function.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param difference the function {@code F}, which takes two numbers
	 * @param stepping the function that steps the index: each of its calls of {@code F}
	 * by a constant takes an {@code i31} that is no less than the constant; negative for
	 * none
	 * @return the rewritten module, or the input itself when it calls {@code F} anyway
	 */
	public static byte[] inPlace(byte[] module, int difference, int stepping) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (stepping < 0 || typeSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		List<byte[]> entries = new ArrayList<>(WasmSections.parseCodeEntries(codeSec.payload()));
		int imported = functionTypes.length - entries.size();
		byte[] called = entries.get(stepping - imported);
		byte[] stepped = WasmBodyRefusal.attempt(called, () -> {
			@Nullable WasmBodyTree tree = WasmBodyTree.of(called, types.func(functionTypes[stepping]), types, functionTypes);
			List<Node> steps = new ArrayList<>();
			if (tree != null) {
				find(tree.root.body, difference, steps);
			}
			return rewrite(called, steps);
		});
		entries.set(stepping - imported, stepped);
		if (stepped == called || WasmTreeShaker.reachableBodies(sections, entries)[difference - imported]) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size());
		for (byte[] entry : entries) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/** Collects the three instructions of each step, in the order of the body. */
	private static void find(List<Node> nodes, int difference, List<Node> out) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			if (i >= 2 && node.is(Instruction.CALL) && node.in.a == difference
					&& nodes.get(i - 1).is(Instruction.GC_PREFIX) && nodes.get(i - 1).in.sub == Instruction.I31_REF_NEW
					&& nodes.get(i - 2).is(Instruction.I32_CONST)) {
				out.addAll(nodes.subList(i - 2, i + 1));
			}
			if (node.frame != null) {
				node.frame.arms().forEach(arm -> find(arm, difference, out));
			}
		}
	}

	private static byte[] rewrite(byte[] entry, List<Node> steps) {
		if (steps.isEmpty()) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int copied = 0;
		for (int i = 0; i < steps.size(); i += 3) {
			Node constant = steps.get(i);
			out.write(entry, copied, constant.in.start - copied);
			out.write(Instruction.GC_PREFIX);
			out.write(Instruction.REF_CAST);
			WasmSections.writeS(out, WasmCodeModel.HEAP_I31);
			out.write(Instruction.GC_PREFIX);
			out.write(Instruction.I31_GET_S);
			out.write(entry, constant.in.start, constant.in.end - constant.in.start);
			out.write(Instruction.I32_SUB);
			out.write(Instruction.GC_PREFIX);
			out.write(Instruction.I31_REF_NEW);
			copied = steps.get(i + 2).in.end;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

}
