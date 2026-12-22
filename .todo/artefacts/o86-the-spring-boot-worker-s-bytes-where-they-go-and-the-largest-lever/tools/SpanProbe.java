package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: the Huffman-coded stream of an image, and of it with a span zeroed (what the span costs). */
public final class SpanProbe {

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		int whole = WasmHuffmanDataPack.compress(image).stream().length;
		System.out.println("whole " + whole);
		for (int i = 1; i + 2 < args.length; i += 3) {
			int from = Integer.parseInt(args[i + 1]);
			int length = Integer.parseInt(args[i + 2]);
			byte[] without = image.clone();
			java.util.Arrays.fill(without, from, from + length, (byte) 0);
			int rest = WasmHuffmanDataPack.compress(without).stream().length;
			System.out.println(args[i] + " " + length + " B in memory: " + (whole - rest) + " B of the stream");
		}
	}

}
