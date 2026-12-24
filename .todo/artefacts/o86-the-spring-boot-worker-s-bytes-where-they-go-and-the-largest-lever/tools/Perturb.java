package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** Perturb IMAGE AT: the image's stream, and what it grows by with 50 octets of the 400 at AT changed at random, six times. */
public class Perturb {

	public static void main(String[] args) throws Exception {
		byte[] in = Files.readAllBytes(Path.of(args[0]));
		int at = Integer.parseInt(args[1]);
		int size = HuffmanPackEncoder.compress(in).stream().length;
		StringBuilder s = new StringBuilder(args[0] + " " + size + ":");
		for (int seed = 1; seed <= 6; seed++) {
			Random r = new Random(seed);
			byte[] c = in.clone();
			for (int k = 0; k < 50; k++) {
				c[at + r.nextInt(400)] ^= (byte) (1 + r.nextInt(7));
			}
			s.append(String.format(" %+d", HuffmanPackEncoder.compress(c).stream().length - size));
		}
		System.out.println(s);
	}

}
