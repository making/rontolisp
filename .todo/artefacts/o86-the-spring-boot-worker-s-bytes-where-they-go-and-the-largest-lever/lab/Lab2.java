import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Measurement: static Huffman-like (order-0 entropy) codings of the same tokens, whole and by block. */
public final class Lab2 {

	static final int[] LEN_BASE = { 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99,
			115, 131, 163, 195, 227, 258 };

	static int lengthCode(int len) {
		int k = 0;
		while (k + 1 < LEN_BASE.length && LEN_BASE[k + 1] <= len) {
			k++;
		}
		return k;
	}

	static int lengthExtra(int k) {
		return k < 8 || k == 28 ? 0 : (k - 4) / 4;
	}

	static double entropy(int[] f) {
		long total = 0;
		for (int x : f) {
			total += x;
		}
		double bits = 0;
		for (int x : f) {
			if (x > 0) {
				bits += x * -Math.log((double) x / total) / Math.log(2);
			}
		}
		return bits;
	}

	static int used(int[] f) {
		int n = 0;
		for (int x : f) {
			n += x > 0 ? 1 : 0;
		}
		return n;
	}

	/** The bits of the tokens from..to under one table of each kind, its header counted. */
	static double block(List<int[]> tokens, int from, int to, boolean reps) {
		int[] lf = new int[256 + 1 + 30 + 30];
		int[] df = new int[64];
		double extra = 0;
		int rep0 = 0;
		for (int i = from; i < to; i++) {
			int[] t = tokens.get(i);
			if (t[0] == 0) {
				lf[t[1]]++;
			}
			else {
				int len = Math.min(t[1], 258);
				boolean rep = reps && t[2] == rep0;
				int k = len < 3 ? 29 : lengthCode(len);
				lf[257 + (rep ? 30 : 0) + k]++;
				extra += len < 3 ? 0 : lengthExtra(k);
				if (!rep) {
					int d = t[2] - 1;
					int s = d < 4 ? d : Lab.slotOf(d);
					df[s]++;
					extra += s < 4 ? 0 : (s >>> 1) - 1;
					rep0 = t[2];
				}
			}
		}
		lf[256]++;
		// a table's header: some 5 bits a used symbol, a bit an unused one
		double header = 5.0 * (used(lf) + used(df)) + (lf.length + df.length);
		return entropy(lf) + entropy(df) + extra + header;
	}

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		int[][] parses = { { 65535, 256, 0 }, { 65535, 256, 1 }, { 1 << 30, 256, 1 } };
		for (int[] parse : parses) {
			List<int[]> tokens = Lab.tokenize(image, parse[0], parse[1], true, parse[2] == 1);
			boolean reps = parse[2] == 1;
			System.out.printf("window %d reps %d: tokens %d; one table %,.0f", parse[0], parse[2], tokens.size(),
					block(tokens, 0, tokens.size(), reps) / 8);
			for (int size : new int[] { 131072, 65536, 32768, 16384, 8192 }) {
				double bits = 0;
				for (int from = 0; from < tokens.size(); from += size) {
					bits += block(tokens, from, Math.min(tokens.size(), from + size), reps);
				}
				System.out.printf("; blocks of %d tokens %,.0f", size, bits / 8);
			}
			System.out.println();
		}
	}

}
