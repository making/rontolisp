package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;

/**
 * Replay STAGE.wasm OUT.wasm [values]: the last passes of the speed levels, as shakeCore
 * runs them from the misses' landings on, over the module tools/dumpstage.py wrote
 * (STAGE.wasm.once beside it: the functions that run once); with `values`,
 * WasmValuesOnce behind the landings. Without it the output is the compiler's.
 */
public final class Replay {

	public static void main(String[] args) throws Exception {
		byte[] m = Files.readAllBytes(Path.of(args[0]));
		BitSet once = new BitSet();
		for (String f : Files.readString(Path.of(args[0] + ".once")).replaceAll("[{} \n]", "").split(",")) {
			if (!f.isEmpty()) {
				once.set(Integer.parseInt(f));
			}
		}
		m = WasmMissLandings.rewrite(m);
		if (args.length > 2) {
			long start = System.nanoTime();
			byte[] out = WasmValuesOnce.rewrite(m, boxer(m));
			System.out.println("values once: " + m.length + " -> " + out.length + ", "
					+ (System.nanoTime() - start) / 1_000_000 + " ms");
			m = out;
		}
		m = WasmFrameEnds.shorten(WasmUntargetedBlocks.unwrap(WasmFieldsOnce.rewrite(m)));
		m = WasmFrameParams.enter(WasmLocalOrder.reorder(WasmLocalCoalesce.coalesce(m)));
		WasmIndexOrder.Reordered last = WasmIndexOrder.reorder(m);
		int[] remap = last.funcRemap();
		BitSet now = new BitSet();
		once.stream().map(f -> remap == null ? f : remap[f]).filter(f -> f >= 0).forEach(now::set);
		m = WasmOutliner.outlineAside(last.module(), now::get).module();
		Files.write(Path.of(args[1]), m);
		System.out.println(m.length + " B");
	}

	// The function the else arm of a box in line calls, by its sites: _int_new, which
	// shakeCore knows by its index.
	private static int boxer(byte[] module) {
		var sections = WasmSections.parseSections(module);
		TypeSection types = WasmCodeModel.parseTypeSection(WasmSections.find(sections, 1).payload());
		Map<Integer, Integer> calls = new HashMap<>();
		for (byte[] entry : WasmSections.parseCodeEntries(WasmSections.find(sections, 10).payload())) {
			List<Instr> code;
			try {
				code = WasmCodeModel.decode(entry, types).code();
			}
			catch (RuntimeException ex) {
				continue;
			}
			for (int i = 2; i + 3 < code.size(); i++) {
				if (code.get(i).op == Instruction.ELSE && code.get(i - 1).op == Instruction.GC_PREFIX
						&& code.get(i - 1).sub == Instruction.I31_REF_NEW
						&& code.get(i - 2).op == Instruction.I32_WRAP_I64
						&& code.get(i + 1).op == Instruction.GET_LOCAL && code.get(i + 2).op == Instruction.CALL
						&& code.get(i + 3).op == Instruction.END) {
					calls.merge((int) code.get(i + 2).a, 1, Integer::sum);
				}
			}
		}
		return calls.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(-1);
	}

}
