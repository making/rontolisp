package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: a module packed by the LZ4 pack and by the Huffman pack, written beside it. */
public final class PackDrive2 {

	public static void main(String[] args) throws Exception {
		byte[] module = Files.readAllBytes(Path.of(args[0]));
		String stem = args[0].replaceAll("\\.wasm$", "");
		byte[] lz4 = WasmDataPack.pack(module);
		Files.write(Path.of(stem + ".lz4.wasm"), lz4);
		long best = Long.MAX_VALUE;
		byte[] huffman = null;
		int rounds = Integer.getInteger("rounds", 1);
		java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
		for (int i = 0; i < rounds; i++) {
			long t0 = threads.getCurrentThreadCpuTime();
			huffman = WasmHuffmanDataPack.pack(module);
			best = Math.min(best, (threads.getCurrentThreadCpuTime() - t0) / 1_000_000);
		}
		Files.write(Path.of(stem + ".block.wasm"), huffman);
		System.out.println("module " + module.length + " lz4 " + lz4.length + " block " + huffman.length + " (" + best
				+ " ms of the thread's CPU)");
	}

}
