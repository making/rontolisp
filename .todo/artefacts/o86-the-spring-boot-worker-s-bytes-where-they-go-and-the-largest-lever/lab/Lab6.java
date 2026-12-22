import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Measurement: an image's size under LZ77 over the whole image with canonical Huffman codes by
 * block, the exact bits of each variant (tables' headers included). No stream is written.
 *
 * usage: Lab6 IMAGE
 */
public final class Lab6 {

	static final int MIN_MATCH = 3;

	static final int MIN_REPEAT = 2;

	static final int NICE = 128;

	static final int CHAIN = 256;

	// ---- the parse ----------------------------------------------------------------

	/** tokens: kind[i] = -1 literal (len = byte), 0 a new distance, 1.. the rep index + 1. */
	static final class Tokens {

		int n;

		int[] kind = new int[1 << 16];

		int[] len = new int[1 << 16];

		int[] dist = new int[1 << 16];

		int[] at = new int[1 << 16];

		void add(int k, int l, int d, int position) {
			if (this.n == this.kind.length) {
				this.kind = Arrays.copyOf(this.kind, this.n * 2);
				this.len = Arrays.copyOf(this.len, this.n * 2);
				this.dist = Arrays.copyOf(this.dist, this.n * 2);
				this.at = Arrays.copyOf(this.at, this.n * 2);
			}
			this.kind[this.n] = k;
			this.len[this.n] = l;
			this.dist[this.n] = d;
			this.at[this.n] = position;
			this.n++;
		}

	}

	static Tokens tokenize(byte[] in, int maxMatch, int reps, int maxDistance) {
		Tokens tokens = new Tokens();
		int n = in.length;
		int[] head = new int[1 << 18];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		int[] found = new int[2];
		int[] rep = new int[Math.max(1, reps)];
		int i = 0;
		while (i < n) {
			int best = 0;
			int distance = 0;
			int kind = 0;
			if (i + MIN_MATCH <= n) {
				find(in, i, head, prev, found, maxMatch, maxDistance);
				best = found[0];
				distance = found[1];
			}
			// the longest among the distances kept
			int repBest = 0;
			int repAt = -1;
			for (int r = 0; r < reps; r++) {
				if (rep[r] <= 0) {
					continue;
				}
				int length = 0;
				while (i + length < n && length < maxMatch && in[i + length - rep[r]] == in[i + length]) {
					length++;
				}
				if (length > repBest) {
					repBest = length;
					repAt = r;
				}
			}
			boolean isRep = false;
			if (repBest >= MIN_REPEAT && repBest + 2 >= best) {
				best = repBest;
				distance = rep[repAt];
				kind = repAt + 1;
				isRep = true;
			}
			if (!isRep && best == MIN_MATCH && distance > 4096) {
				best = 0;
			}
			if (best < MIN_REPEAT || (best < MIN_MATCH && !isRep)) {
				insert(in, i, head, prev);
				tokens.add(-1, in[i] & 0xff, 0, i);
				i++;
				continue;
			}
			insert(in, i, head, prev);
			if (!isRep && best < NICE && i + 1 + MIN_MATCH <= n) {
				find(in, i + 1, head, prev, found, maxMatch, maxDistance);
				if (found[0] > best + 1) {
					tokens.add(-1, in[i] & 0xff, 0, i);
					i++;
					continue;
				}
			}
			tokens.add(kind, best, distance, i);
			for (int k = i + 1; k < i + best; k++) {
				insert(in, k, head, prev);
			}
			i += best;
			if (isRep) {
				int d = rep[repAt];
				for (int r = repAt; r > 0; r--) {
					rep[r] = rep[r - 1];
				}
				rep[0] = d;
			}
			else {
				for (int r = rep.length - 1; r > 0; r--) {
					rep[r] = rep[r - 1];
				}
				rep[0] = distance;
			}
		}
		return tokens;
	}

	static void insert(byte[] in, int i, int[] head, int[] prev) {
		if (i + MIN_MATCH <= in.length) {
			int h = hash(in, i);
			if (head[h] != i) {
				prev[i] = head[h];
				head[h] = i;
			}
		}
	}

	static void find(byte[] in, int i, int[] head, int[] prev, int[] found, int maxMatch, int maxDistance) {
		int n = in.length;
		int best = 0;
		int distance = 0;
		int candidate = head[hash(in, i)];
		for (int chain = 0; candidate >= 0 && i - candidate <= maxDistance && chain < CHAIN; chain++) {
			if (candidate < i) {
				int length = 0;
				while (i + length < n && length < maxMatch && in[candidate + length] == in[i + length]) {
					length++;
				}
				if (length > best) {
					best = length;
					distance = i - candidate;
					if (length >= NICE) {
						break;
					}
				}
			}
			candidate = prev[candidate];
		}
		found[0] = best;
		found[1] = distance;
	}

	static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16;
		return (v * -1640531535) >>> 14;
	}

	// ---- slots --------------------------------------------------------------------

	/** value >= 0 to {slot, extra bits}: `direct` values of their own, then 2^per slots an octave. */
	static int slot(int v, int per) {
		int direct = 2 << per; // 4 for per 1, 8 for per 2
		if (v < direct) {
			return v;
		}
		int bits = 32 - Integer.numberOfLeadingZeros(v); // v >= direct, bits >= per + 2
		int nb = bits - 1 - per;
		return ((nb + 1) << per) | ((v >>> nb) & ((1 << per) - 1));
	}

	static int slotExtra(int slot, int per) {
		int direct = 2 << per;
		return slot < direct ? 0 : (slot >>> per) - 1;
	}

	// ---- Huffman --------------------------------------------------------------------

	/** Code lengths no longer than `limit` for the frequencies, by package-merge. */
	static int[] lengths(int[] freq, int limit) {
		int n = freq.length;
		int[] out = new int[n];
		List<Integer> used = new ArrayList<>();
		for (int s = 0; s < n; s++) {
			if (freq[s] > 0) {
				used.add(s);
			}
		}
		if (used.isEmpty()) {
			return out;
		}
		if (used.size() == 1) {
			out[used.get(0)] = 1;
			return out;
		}
		used.sort((a, b) -> freq[a] != freq[b] ? Integer.compare(freq[a], freq[b]) : Integer.compare(a, b));
		int m = used.size();
		if ((1 << limit) < m) {
			throw new IllegalArgumentException("limit");
		}
		// package-merge: each item a weight and the count of each leaf under it (as a list of leaf
		// indices would be large, a level-by-level merge keeping per-package leaf counts lazily)
		long[] leafW = new long[m];
		for (int k = 0; k < m; k++) {
			leafW[k] = freq[used.get(k)];
		}
		// lists per level: weight and, for a package, its two children (indices into the level before)
		int[][] childA = new int[limit][];
		int[][] childB = new int[limit][];
		long[][] weights = new long[limit][];
		int[][] leafOf = new int[limit][];
		long[] prevW = null;
		for (int level = 0; level < limit; level++) {
			int packages = prevW == null ? 0 : prevW.length / 2;
			int total = m + packages;
			long[] w = new long[total];
			int[] a = new int[total];
			int[] b = new int[total];
			int[] leaf = new int[total];
			int li = 0;
			int pi = 0;
			for (int k = 0; k < total; k++) {
				boolean takeLeaf;
				if (li >= m) {
					takeLeaf = false;
				}
				else if (pi >= packages) {
					takeLeaf = true;
				}
				else {
					takeLeaf = leafW[li] <= prevW[2 * pi] + prevW[2 * pi + 1];
				}
				if (takeLeaf) {
					w[k] = leafW[li];
					leaf[k] = li;
					a[k] = -1;
					li++;
				}
				else {
					w[k] = prevW[2 * pi] + prevW[2 * pi + 1];
					leaf[k] = -1;
					a[k] = 2 * pi;
					b[k] = 2 * pi + 1;
					pi++;
				}
			}
			weights[level] = w;
			childA[level] = a;
			childB[level] = b;
			leafOf[level] = leaf;
			prevW = w;
		}
		// the first 2m - 2 items of the last level; count each leaf's appearances
		int[] count = new int[m];
		int[] take = new int[limit];
		take[limit - 1] = 2 * m - 2;
		for (int level = limit - 1; level >= 0; level--) {
			int t = take[level];
			int packagesTaken = 0;
			for (int k = 0; k < t; k++) {
				if (leafOf[level][k] >= 0) {
					count[leafOf[level][k]]++;
				}
				else {
					packagesTaken++;
				}
			}
			if (level > 0) {
				take[level - 1] = 2 * packagesTaken;
			}
		}
		for (int k = 0; k < m; k++) {
			out[used.get(k)] = count[k];
		}
		return out;
	}

	static long cost(int[] freq, int[] lengths) {
		long bits = 0;
		for (int s = 0; s < freq.length; s++) {
			bits += (long) freq[s] * lengths[s];
		}
		return bits;
	}

	static final int PRE_ZERO_SHORT = 13; // 3..10 zeros, 3 bits

	static final int PRE_ZERO_LONG = 14; // 11..138 zeros, 7 bits

	static final int PRE_REPEAT = 15; // the length before 3..6 times, 2 bits

	static boolean repeatSymbol = true;

	/** The bits of the lengths' header: a pre-code of 16 symbols of 3 bits, then the run-coded lengths. */
	static long header(int[] all, int limitPre) {
		int[] pf = new int[16];
		long extra = 0;
		int i = 0;
		int n = all.length;
		while (i < n) {
			int v = all[i];
			int run = 1;
			while (i + run < n && all[i + run] == v) {
				run++;
			}
			if (v == 0 && run >= 3) {
				int r = run;
				while (r >= 11) {
					int take = Math.min(r, 138);
					pf[PRE_ZERO_LONG]++;
					extra += 7;
					r -= take;
				}
				if (r >= 3) {
					pf[PRE_ZERO_SHORT]++;
					extra += 3;
					r = 0;
				}
				pf[0] += r;
				i += run;
				continue;
			}
			pf[v]++;
			int r = run - 1;
			while (repeatSymbol && r >= 3) {
				int take = Math.min(r, 6);
				pf[PRE_REPEAT]++;
				extra += 2;
				r -= take;
			}
			pf[v] += r;
			i += run;
		}
		int[] pl = lengths(pf, limitPre);
		return 16 * 3 + cost(pf, pl) + extra;
	}

	// ---- one variant ----------------------------------------------------------------

	record Variant(String name, int limit, int lenPer, int distPer, int maxLenSlots, int aligned, boolean posContext,
			int distLimit, int headerMode) {
		Variant(String name, int limit, int lenPer, int distPer, int maxLenSlots, int aligned, boolean posContext) {
			this(name, limit, lenPer, distPer, maxLenSlots, aligned, posContext, 10, 0);
		}
	}

	/** The lengths of a block, kept for the header of the next (the delta mode). */
	static long headerBits;

	static long blockBits(Tokens t, int from, int to, Variant v, int reps, int distSlots, int[] before, int[][] out) {
		return blockCore(t, from, to, v, reps, distSlots, before, out);
	}

	/** The exact bits of tokens from..to as one block. */
	static long block(Tokens t, int from, int to, Variant v, int reps, int distSlots) {
		return blockCore(t, from, to, v, reps, distSlots, null, null);
	}

	static long blockCore(Tokens t, int from, int to, Variant v, int reps, int distSlots, int[] before, int[][] out) {
		int lenSlots = v.maxLenSlots;
		int families = 1 + reps;
		int mainSize = 257 + families * lenSlots;
		int contexts = v.posContext ? 4 : 1;
		int[][] mf = new int[contexts][mainSize];
		int[] df = new int[distSlots];
		int[] af = new int[1 << Math.max(v.aligned, 0)];
		long extra = 0;
		for (int i = from; i < to; i++) {
			int ctx = v.posContext ? t.at[i] & 3 : 0;
			if (t.kind[i] < 0) {
				mf[ctx][t.len[i]]++;
				continue;
			}
			int value = t.len[i] - 2;
			int s = slot(value, v.lenPer);
			mf[ctx][257 + t.kind[i] * lenSlots + s]++;
			extra += slotExtra(s, v.lenPer);
			if (t.kind[i] == 0) {
				int d = t.dist[i] - 1;
				int ds = slot(d, v.distPer);
				df[ds]++;
				int nb = slotExtra(ds, v.distPer);
				if (v.aligned > 0 && nb >= v.aligned) {
					extra += nb - v.aligned;
					af[d & ((1 << v.aligned) - 1)]++;
				}
				else {
					extra += nb;
				}
			}
		}
		mf[0][256]++;
		long bits = extra;
		int total = contexts * mainSize + distSlots + (v.aligned > 0 ? af.length : 0);
		int[] all = new int[total];
		int at = 0;
		for (int c = 0; c < contexts; c++) {
			int[] ml = lengths(mf[c], v.limit);
			bits += cost(mf[c], ml);
			System.arraycopy(ml, 0, all, at, mainSize);
			at += mainSize;
		}
		int[] dl = lengths(df, Math.min(v.limit, v.distLimit));
		bits += cost(df, dl);
		System.arraycopy(dl, 0, all, at, distSlots);
		at += distSlots;
		if (v.aligned > 0) {
			int[] al = lengths(af, 7);
			bits += cost(af, al);
			System.arraycopy(al, 0, all, at, af.length);
		}
		long fresh = header(all, 7);
		long h = fresh;
		if (v.headerMode != 0 && before != null) {
			int[] delta = new int[all.length];
			int mod = v.limit + 1;
			for (int i = 0; i < all.length; i++) {
				delta[i] = ((all[i] - before[i]) % mod + mod) % mod;
			}
			long d = header(delta, 7);
			h = v.headerMode == 1 ? d : Math.min(fresh, d);
		}
		if (v.headerMode != 0) {
			h += 1;
		}
		headerBits = h;
		if (out != null) {
			out[0] = all;
		}
		bits += h;
		// a block starts at a byte
		return (bits + 7) / 8 * 8;
	}

	/** The blocks given, each header free to be the delta from the block before. Returns {bytes, header bytes}. */
	static long[] sequential(Tokens t, Variant v, int reps, int distSlots, List<int[]> blocks) {
		long bits = 0;
		long hb = 0;
		int[] before = null;
		int[][] out = new int[1][];
		for (int[] b : blocks) {
			bits += blockCore(t, b[0], b[1], v, reps, distSlots, before, out);
			hb += headerBits;
			before = out[0];
		}
		return new long[] { bits / 8, hb / 8 };
	}

	static List<int[]> lastBlocks;

	/** Blocks of `size` tokens. */
	static long fixed(Tokens t, Variant v, int reps, int distSlots, int size) {
		long bits = 0;
		for (int from = 0; from < t.n; from += size) {
			bits += block(t, from, Math.min(t.n, from + size), v, reps, distSlots);
		}
		return bits / 8;
	}

	/** Blocks of `unit` tokens merged with a neighbour while that makes the two smaller. */
	static long[] merged(Tokens t, Variant v, int reps, int distSlots, int unit, int maxTokens) {
		List<int[]> blocks = new ArrayList<>();
		List<Long> costs = new ArrayList<>();
		for (int from = 0; from < t.n; from += unit) {
			int to = Math.min(t.n, from + unit);
			blocks.add(new int[] { from, to });
			costs.add(block(t, from, to, v, reps, distSlots));
		}
		List<Long> pair = new ArrayList<>();
		for (int k = 0; k + 1 < blocks.size(); k++) {
			pair.add(block(t, blocks.get(k)[0], blocks.get(k + 1)[1], v, reps, distSlots));
		}
		while (true) {
			long bestGain = 0;
			int bestAt = -1;
			for (int k = 0; k + 1 < blocks.size(); k++) {
				if (blocks.get(k + 1)[1] - blocks.get(k)[0] > maxTokens) {
					continue;
				}
				long gain = costs.get(k) + costs.get(k + 1) - pair.get(k);
				if (gain > bestGain) {
					bestGain = gain;
					bestAt = k;
				}
			}
			if (bestAt < 0) {
				break;
			}
			blocks.get(bestAt)[1] = blocks.get(bestAt + 1)[1];
			costs.set(bestAt, pair.get(bestAt));
			blocks.remove(bestAt + 1);
			costs.remove(bestAt + 1);
			pair.remove(bestAt);
			if (bestAt < blocks.size() - 1) {
				pair.set(bestAt, block(t, blocks.get(bestAt)[0], blocks.get(bestAt + 1)[1], v, reps, distSlots));
			}
			if (bestAt > 0) {
				pair.set(bestAt - 1, block(t, blocks.get(bestAt - 1)[0], blocks.get(bestAt)[1], v, reps, distSlots));
			}
		}
		long bits = 0;
		for (long c : costs) {
			bits += c;
		}
		lastBlocks = blocks;
		return new long[] { bits / 8, blocks.size() };
	}

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		System.out.println("image " + image.length);
		int window = (1 << 25) - 1;
		int maxMatch = 513;
		int lenSlots2 = 32;
		for (int reps : new int[] { 3, 4 }) {
			Tokens t = tokenize(image, maxMatch, reps, window);
			System.out.printf("reps %d: tokens %d%n", reps, t.n);
			for (int distPer : new int[] { 1, 2 }) {
				int distSlots = slot(image.length - 1, distPer) + 1;
				for (int distLimit : new int[] { 8, 9, 10 }) {
					for (int unit : new int[] { 512, 1024 }) {
						for (boolean rs : new boolean[] { true, false }) {
							if (!rs && (distLimit != 9 || unit != 512)) {
								continue;
							}
							repeatSymbol = rs;
							Variant v = new Variant("m", 11, 2, distPer, lenSlots2, 0, false, distLimit, 0);
							long[] m = merged(t, v, reps, distSlots, unit, 16384);
							long[] fresh = sequential(t, v, reps, distSlots, lastBlocks);
							System.out.printf(
									"  distPer %d (%d slots) limit %d unit %d repeatSymbol %s: %,d in %d blocks, headers %,d%n",
									distPer, distSlots, distLimit, unit, rs, m[0], m[1], fresh[1]);
							repeatSymbol = true;
						}
					}
				}
			}
		}
	}

}
