import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Measurement: a parse by prices. A first greedy parse gives the prices (a literal's by an adaptive
 * model over every byte, a length's and a slot's by how often the first parse used them); then
 * the cheapest path over the positions, a block at a time.
 */
public final class Lab5 {

	static final int MIN_MATCH = 3;

	static final int MAX_MATCH = 273;

	static double log2(double x) {
		return Math.log(x) / Math.log(2);
	}

	/** The price of each byte as a literal: an adaptive tree over every byte before it. */
	static float[] literalPrices(byte[] in) {
		short[] p = new short[256];
		Arrays.fill(p, (short) 1028);
		float[] price = new float[in.length];
		for (int at = 0; at < in.length; at++) {
			int symbol = in[at] & 0xff;
			int node = 1;
			double bits = 0;
			for (int i = 7; i >= 0; i--) {
				int bit = (symbol >>> i) & 1;
				int p0 = p[node];
				if (bit == 0) {
					bits += Lab.COST[p0];
					p[node] = (short) (p0 + ((2048 - p0) >> 4));
				}
				else {
					bits += Lab.COST[2048 - p0];
					p[node] = (short) (p0 - (p0 >> 4));
				}
				node = node << 1 | bit;
			}
			price[at] = (float) bits;
		}
		return price;
	}

	static List<int[]> parse(byte[] in, int maxChain, List<int[]> first) {
		int n = in.length;
		float[] literal = literalPrices(in);
		// prices of the first parse's choices
		double[] lengthCount = new double[MAX_MATCH + 1];
		double[] repLengthCount = new double[MAX_MATCH + 1];
		double[] slotCount = new double[64];
		double literals = 1;
		double matches = 1;
		double reps = 1;
		int rep0 = 0;
		for (int[] t : first) {
			if (t[0] == 0) {
				literals++;
			}
			else if (t[2] == rep0) {
				reps++;
				repLengthCount[t[1]]++;
			}
			else {
				matches++;
				lengthCount[t[1]]++;
				int d = t[2] - 1;
				slotCount[d < 4 ? d : Lab.slotOf(d)]++;
				rep0 = t[2];
			}
		}
		double total = literals + matches + reps;
		float literalFlag = (float) -log2(literals / total);
		float matchFlag = (float) (-log2((matches + reps) / total) - log2(matches / (matches + reps)));
		float repFlag = (float) (-log2((matches + reps) / total) - log2(reps / (matches + reps)));
		float[] lengthPrice = new float[MAX_MATCH + 1];
		float[] repLengthPrice = new float[MAX_MATCH + 1];
		for (int len = 2; len <= MAX_MATCH; len++) {
			lengthPrice[len] = (float) -log2((lengthCount[len] + 0.5) / (matches + 136));
			repLengthPrice[len] = (float) -log2((repLengthCount[len] + 0.5) / (reps + 136));
		}
		float[] slotPrice = new float[64];
		for (int s = 0; s < 64; s++) {
			slotPrice[s] = (float) -log2((slotCount[s] + 0.5) / (matches + 32)) + (s < 4 ? 0 : (s >>> 1) - 1);
		}

		int[] head = new int[1 << 18];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		float[] cost = new float[n + 1];
		Arrays.fill(cost, Float.MAX_VALUE);
		cost[0] = 0;
		int[] fromLength = new int[n + 1]; // 1 a literal, else the match's length
		int[] fromDistance = new int[n + 1];
		int[] lastDistance = new int[n + 1]; // the last distance on the cheapest path to here
		int[] lens = new int[64];
		int[] dists = new int[64];
		for (int i = 0; i < n; i++) {
			float here = cost[i];
			// a literal
			float c = here + literalFlag + literal[i];
			if (c < cost[i + 1]) {
				cost[i + 1] = c;
				fromLength[i + 1] = 1;
				fromDistance[i + 1] = 0;
				lastDistance[i + 1] = lastDistance[i];
			}
			// the distance before
			int last = lastDistance[i];
			if (last > 0) {
				int len = 0;
				while (i + len < n && len < MAX_MATCH && in[i + len - last] == in[i + len]) {
					len++;
				}
				for (int l = 2; l <= len; l++) {
					c = here + repFlag + repLengthPrice[l];
					if (c < cost[i + l]) {
						cost[i + l] = c;
						fromLength[i + l] = l;
						fromDistance[i + l] = last;
						lastDistance[i + l] = last;
					}
				}
			}
			// the matches: each longer one the chain finds, the nearest of its length
			if (i + MIN_MATCH <= n) {
				int h = Lab.hash(in, i);
				int found = 0;
				int best = MIN_MATCH - 1;
				int candidate = head[h];
				for (int chain = 0; candidate >= 0 && chain < maxChain; chain++) {
					int len = 0;
					while (i + len < n && len < MAX_MATCH && in[candidate + len] == in[i + len]) {
						len++;
					}
					if (len > best) {
						best = len;
						lens[found] = len;
						dists[found] = i - candidate;
						found++;
						if (len >= 128 || found == 64) {
							break;
						}
					}
					candidate = prev[candidate];
				}
				prev[i] = head[h];
				head[h] = i;
				int from = MIN_MATCH;
				for (int k = 0; k < found; k++) {
					int d = dists[k] - 1;
					float dp = slotPrice[d < 4 ? d : Lab.slotOf(d)];
					for (int l = from; l <= lens[k]; l++) {
						c = here + matchFlag + lengthPrice[l] + dp;
						if (c < cost[i + l]) {
							cost[i + l] = c;
							fromLength[i + l] = l;
							fromDistance[i + l] = dists[k];
							lastDistance[i + l] = dists[k];
						}
					}
					from = lens[k] + 1;
				}
			}
		}
		// back along the cheapest path
		List<int[]> reversed = new ArrayList<>();
		for (int at = n; at > 0;) {
			if (fromLength[at] == 1) {
				reversed.add(new int[] { 0, in[at - 1] & 0xff });
				at--;
			}
			else {
				reversed.add(new int[] { 1, fromLength[at], fromDistance[at] });
				at -= fromLength[at];
			}
		}
		java.util.Collections.reverse(reversed);
		return reversed;
	}

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		long t0 = System.nanoTime();
		List<int[]> first = Lab.tokenize(image, 1 << 30, 256, true, true);
		long t1 = System.nanoTime();
		System.out.printf("first parse: %d tokens, %,.0f B (%d ms)%n", first.size(),
				Lab.cost(image, first, 0, false, true, 4, 0), (t1 - t0) / 1_000_000);
		List<int[]> current = first;
		for (int round = 0; round < 3; round++) {
			long t2 = System.nanoTime();
			current = parse(image, Integer.parseInt(args[1]), current);
			long t3 = System.nanoTime();
			int literals = 0;
			for (int[] t : current) {
				literals += t[0] == 0 ? 1 : 0;
			}
			System.out.printf("priced parse %d: %d tokens, %d literals, %,.0f B (%d ms)%n", round + 1, current.size(),
					literals, Lab.cost(image, current, 0, false, true, 4, 0), (t3 - t2) / 1_000_000);
		}
	}

}
