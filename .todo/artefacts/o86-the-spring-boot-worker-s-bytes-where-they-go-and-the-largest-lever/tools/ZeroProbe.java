package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Measurement: the Huffman-coded stream of an image, and of it with the spans a file lists
 * zeroed (a line a span: its first byte in the image and its length), a file an answer.
 */
public final class ZeroProbe {

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		int whole = WasmHuffmanDataPack.compress(image).stream().length;
		System.out.println("whole " + whole);
		List<Thread> threads = new java.util.ArrayList<>();
		String[] answers = new String[args.length];
		for (int i = 1; i < args.length; i++) {
			int at = i;
			Thread thread = new Thread(() -> {
				try {
					byte[] without = image.clone();
					long bytes = 0;
					for (String line : Files.readAllLines(Path.of(args[at]))) {
						if (line.isBlank()) {
							continue;
						}
						String[] parts = line.trim().split("\\s+");
						int from = Integer.parseInt(parts[0]);
						int length = Integer.parseInt(parts[1]);
						java.util.Arrays.fill(without, from, from + length, (byte) 0);
						bytes += length;
					}
					int rest = WasmHuffmanDataPack.compress(without).stream().length;
					answers[at] = Path.of(args[at]).getFileName() + ": " + bytes + " B in memory, " + (whole - rest)
							+ " B of the stream";
				}
				catch (Exception ex) {
					answers[at] = args[at] + ": " + ex;
				}
			});
			threads.add(thread);
			thread.start();
		}
		for (Thread thread : threads) {
			thread.join();
		}
		for (int i = 1; i < args.length; i++) {
			System.out.println(answers[i]);
		}
	}

}
