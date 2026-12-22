package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Measurement: the Huffman-coded stream of an image, and of it with a file's bytes inserted at
 * an address (what the bytes cost where they stand): InsertProbe IMAGE [AT FILE]...
 */
public final class InsertProbe {

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		int whole = WasmHuffmanDataPack.compress(image).stream().length;
		System.out.println("whole " + whole);
		for (int i = 1; i + 1 < args.length; i += 2) {
			int at = Integer.parseInt(args[i]);
			byte[] added = Files.readAllBytes(Path.of(args[i + 1]));
			byte[] with = new byte[image.length + added.length];
			System.arraycopy(image, 0, with, 0, at);
			System.arraycopy(added, 0, with, at, added.length);
			System.arraycopy(image, at, with, at + added.length, image.length - at);
			int grown = WasmHuffmanDataPack.compress(with).stream().length;
			System.out.println(Path.of(args[i + 1]).getFileName() + " " + added.length + " B in memory at " + at + ": "
					+ (grown - whole) + " B of the stream");
		}
	}

}
