package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** PackSize IMAGE...: the bytes HuffmanPackEncoder's stream of each image has. */
public final class PackSize {
	public static void main(String[] args) throws Exception {
		int first = -1;
		for (String a : args) {
			byte[] image = Files.readAllBytes(Path.of(a));
			long t = System.nanoTime();
			HuffmanPackEncoder.Packed p = HuffmanPackEncoder.compress(image);
			int n = p == null ? image.length : p.stream().length;
			if (first < 0) first = n;
			System.out.printf("%-40s %8d -> %7d  %+7d  %.1f s%n", a, image.length, n, n - first, (System.nanoTime() - t) / 1e9);
		}
	}
}
