package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: a module packed by each data pack, written beside it. */
public final class PackDrive {

	public static void main(String[] args) throws Exception {
		byte[] module = Files.readAllBytes(Path.of(args[0]));
		String stem = args[0].replaceAll("\\.wasm$", "");
		byte[] lz4 = WasmDataPack.pack(module);
		Files.write(Path.of(stem + ".lz4.wasm"), lz4);
		byte[] huffman = WasmHuffmanDataPack.pack(module);
		Files.write(Path.of(stem + ".huffman.wasm"), huffman);
		long t0 = System.nanoTime();
		byte[] range = WasmRangeDataPack.pack(module);
		long ms = (System.nanoTime() - t0) / 1_000_000;
		Files.write(Path.of(stem + ".range.wasm"), range);
		System.out.println("module " + module.length + " lz4 " + lz4.length + " huffman " + huffman.length + " range "
				+ range.length + " (" + ms + " ms)");
	}

}
