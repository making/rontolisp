package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: MODULE through the ladders' pass, then the index order and the blocks no branch names; OUT. */
public final class LadderDrive {

	public static void main(String[] args) throws Exception {
		byte[] module = Files.readAllBytes(Path.of(args[0]));
		long t0 = System.nanoTime();
		byte[] laddered = WasmLadderArms.rewrite(module);
		long t1 = System.nanoTime();
		System.out.println("module " + module.length + " -> " + laddered.length + " (" + (laddered.length - module.length)
				+ ") in " + (t1 - t0) / 1_000_000 + " ms");
		Files.write(Path.of(args[1] + ".laddered.wasm"), laddered);
		byte[] before = WasmUntargetedBlocks.unwrap(WasmIndexOrder.reorder(module).module());
		byte[] after = WasmUntargetedBlocks.unwrap(WasmIndexOrder.reorder(laddered).module());
		System.out.println("ordered and unwrapped " + before.length + " -> " + after.length + " ("
				+ (after.length - before.length) + ")");
		Files.write(Path.of(args[1] + ".before.wasm"), before);
		Files.write(Path.of(args[1] + ".after.wasm"), after);
	}

}
