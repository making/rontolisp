import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Measurement: what a memory image costs under several codings of its LZ77 tokens. No stream is
 * written; each model sums the ideal bits of its own adaptive binary probabilities (11-bit, a
 * shift of 5: the textbook adaptive binary model of a range coder).
 */
public final class Lab4 {

	static final int MIN_MATCH = 3;

	static final int MAX_MATCH = 273;

	// ---- adaptive binary models -------------------------------------------------

	static final double[] COST = new double[2049];
	static {
		for (int i = 1; i < 2048; i++) {
			COST[i] = -Math.log(i / 2048.0) / Math.log(2);
		}
		COST[0] = 12;
		COST[2048] = 0;
	}

	static final class Bits {

		final short[] p;

		double bits;

		final int shift;

		Bits(int n, int shift) {
			this.p = new short[n];
			Arrays.fill(this.p, (short) 1024);
			this.shift = shift;
		}

		void code(int at, int bit) {
			int p0 = this.p[at];
			if (bit == 0) {
				this.bits += COST[p0];
				this.p[at] = (short) (p0 + ((2048 - p0) >> this.shift));
			}
			else {
				this.bits += COST[2048 - p0];
				this.p[at] = (short) (p0 - (p0 >> this.shift));
			}
		}

		/** A symbol of n bits, most significant first, through a tree of 2^n - 1 nodes at base. */
		void tree(int base, int n, int symbol) {
			int node = 1;
			for (int i = n - 1; i >= 0; i--) {
				int bit = (symbol >>> i) & 1;
				code(base + node, bit);
				node = node << 1 | bit;
			}
		}

	}

	// ---- LZ77 -------------------------------------------------------------------

	/** token: {0, byte} or {1, length, distance}. */
	static List<int[]> tokenize(byte[] in, int window, int maxChain, boolean lazy, boolean reps) {
		List<int[]> tokens = new ArrayList<>();
		int n = in.length;
		int[] head = new int[1 << 18];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		int i = 0;
		int rep0 = 0;
		int[] last = new int[REPS];
		int[] found = new int[2];
		while (i < n) {
			int best = 0;
			int bestDist = 0;
			if (i + MIN_MATCH <= n) {
				find(in, i, window, maxChain, head, prev, found);
				best = found[0];
				bestDist = found[1];
				if (reps) {
					int repBest = 0;
					int repDist = 0;
					for (int r = 0; r < REPS; r++) {
						int d = last[r];
						if (d <= 0 || d > i) {
							continue;
						}
						int len = 0;
						while (i + len < n && len < MAX_MATCH && in[i + len - d] == in[i + len]) {
							len++;
						}
						if (len > repBest) {
							repBest = len;
							repDist = d;
						}
					}
					if (repBest >= 2 && repBest + 2 >= best) {
						best = repBest;
						bestDist = repDist;
					}
				}
				if (best >= MIN_MATCH && !isLast(last, bestDist) && best == MIN_MATCH && bestDist > 4096) {
					best = 0; // a short match far away costs more than its literals
				}
			}
			if (best >= 2 && (best >= MIN_MATCH || isLast(last, bestDist))) {
				if (lazy && best < 64 && i + 1 + MIN_MATCH <= n && !isLast(last, bestDist)) {
					insert(in, i, head, prev);
					find(in, i + 1, window, maxChain, head, prev, found);
					if (found[0] > best + 1) {
						tokens.add(new int[] { 0, in[i] & 0xff });
						i++;
						continue;
					}
				}
				else {
					insert(in, i, head, prev);
				}
				tokens.add(new int[] { 1, best, bestDist });
				for (int k = i + 1; k < i + best; k++) {
					insert(in, k, head, prev);
				}
				i += best;
				rep0 = bestDist;
				touch(last, bestDist);
			}
			else {
				insert(in, i, head, prev);
				tokens.add(new int[] { 0, in[i] & 0xff });
				i++;
			}
		}
		return tokens;
	}

	static int REPS = 4;

	static boolean isLast(int[] last, int d) {
		for (int x : last) {
			if (x == d && d > 0) {
				return true;
			}
		}
		return false;
	}

	/** Moves d to the front of the last distances; answers the place it had, -1 for none. */
	static int touch(int[] last, int d) {
		int at = -1;
		for (int r = 0; r < last.length; r++) {
			if (last[r] == d) {
				at = r;
				break;
			}
		}
		int from = at < 0 ? last.length - 1 : at;
		for (int r = from; r > 0; r--) {
			last[r] = last[r - 1];
		}
		last[0] = d;
		return at;
	}

	static void insert(byte[] in, int i, int[] head, int[] prev) {
		if (i + 3 <= in.length) {
			int h = hash(in, i);
			if (head[h] != i) {
				prev[i] = head[h];
				head[h] = i;
			}
		}
	}

	static void find(byte[] in, int i, int window, int maxChain, int[] head, int[] prev, int[] found) {
		int n = in.length;
		int best = 0;
		int bestDist = 0;
		int candidate = head[hash(in, i)];
		for (int chain = 0; candidate >= 0 && i - candidate <= window && chain < maxChain; chain++) {
			if (candidate < i) {
				int len = 0;
				while (i + len < n && len < MAX_MATCH && in[candidate + len] == in[i + len]) {
					len++;
				}
				if (len > best) {
					best = len;
					bestDist = i - candidate;
					if (len == MAX_MATCH) {
						break;
					}
				}
			}
			candidate = prev[candidate];
		}
		found[0] = best;
		found[1] = bestDist;
	}

	static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16;
		return (v * -1640531535) >>> 14;
	}

	// ---- the coding of the tokens ----------------------------------------------

	/**
	 * @param lc the bits of the byte before that choose a literal's tree
	 * @param matched whether a literal behind a match is coded against the byte at the
	 * last distance
	 * @param repCodes whether a match at the last distance is a symbol of its own
	 */
	static double cost(byte[] in, List<int[]> tokens, int lc, boolean matched, boolean repCodes, int shift,
			int posBits) {
		Bits isMatch = new Bits(3 << posBits, shift);
		Bits isRep = new Bits(3, shift);
		Bits which = new Bits(16, shift);
		int[] lastC = new int[REPS];
		Bits literal = new Bits(0x300 << lc, shift);
		Bits length = new Bits(2 * (2 + (16 << posBits) + 256), shift);
		Bits slot = new Bits(4 * 64, shift);
		Bits aligned = new Bits(16, shift);
		Bits special = new Bits(128 * 2, shift);
		double direct = 0;
		int at = 0;
		int state = 0; // 0 behind a literal, 1 behind a match, 2 behind a repeated match
		int rep0 = 0;
		int posMask = (1 << posBits) - 1;
		for (int[] t : tokens) {
			int ctx = state << posBits | (at & posMask);
			if (t[0] == 0) {
				isMatch.code(ctx, 0);
				int before = at > 0 ? in[at - 1] & 0xff : 0;
				int base = (before >>> (8 - lc)) * 0x300;
				int symbol = t[1];
				if (matched && state != 0 && lastC[0] > 0) {
					int matchByte = in[at - lastC[0]] & 0xff;
					int node = 1;
					int offset = 0x100;
					for (int i = 7; i >= 0; i--) {
						int matchBit = (matchByte >>> i) & 1;
						int bit = (symbol >>> i) & 1;
						literal.code(base + offset + (matchBit << 8) + node, bit);
						node = node << 1 | bit;
						if (matchBit != bit) {
							// the rest as a plain literal
							for (i--; i >= 0; i--) {
								bit = (symbol >>> i) & 1;
								literal.code(base + node, bit);
								node = node << 1 | bit;
							}
							break;
						}
					}
				}
				else {
					literal.tree(base, 8, symbol);
				}
				at++;
				state = 0;
			}
			else {
				isMatch.code(ctx, 1);
				int len = t[1];
				int dist = t[2];
				int place = repCodes ? touch(lastC, dist) : -1;
				boolean rep = place >= 0;
				if (repCodes) {
					isRep.code(state, rep ? 1 : 0);
					if (rep && REPS > 1) {
						// which of the last distances: a flag each
						for (int r = 0; r < REPS - 1; r++) {
							which.code(state * 4 + r, place == r ? 0 : 1);
							if (place == r) {
								break;
							}
						}
					}
				}
				// the length: a choice, then 3 bits; a second choice, then 3 bits; else 8
				int lbase = rep ? 2 + (16 << posBits) + 256 : 0;
				int l = len - 2;
				int posState = at & posMask;
				if (l < 8) {
					length.code(lbase, 0);
					length.tree(lbase + 2 + (posState << 4), 3, l);
				}
				else if (l < 16) {
					length.code(lbase, 1);
					length.code(lbase + 1, 0);
					length.tree(lbase + 2 + (posState << 4) + 8, 3, l - 8);
				}
				else {
					length.code(lbase, 1);
					length.code(lbase + 1, 1);
					length.tree(lbase + 2 + (16 << posBits), 8, l - 16);
				}
				if (!rep) {
					// the distance: a slot of 6 bits by the length, then the footer
					int d = dist - 1;
					int s = d < 4 ? d : slotOf(d);
					slot.tree(Math.min(len - 2, 3) * 64, 6, s);
					if (s >= 4) {
						int footer = (s >>> 1) - 1;
						int baseValue = (2 | (s & 1)) << footer;
						int rest = d - baseValue;
						if (s < 14) {
							// a reverse tree of footer bits
							int node = 1;
							for (int i = 0; i < footer; i++) {
								int bit = (rest >>> i) & 1;
								special.code(Math.min(127, baseValue - s + node), bit);
								node = node << 1 | bit;
							}
						}
						else {
							direct += footer - 4;
							int node = 1;
							for (int i = 0; i < 4; i++) {
								int bit = (rest >>> i) & 1;
								aligned.code(node, bit);
								node = node << 1 | bit;
							}
						}
					}
					rep0 = dist;
				}
				at += len;
				state = rep ? 2 : 1;
			}
		}
		return (isMatch.bits + isRep.bits + which.bits + literal.bits + length.bits + slot.bits + aligned.bits + special.bits
				+ direct) / 8;
	}

	static int slotOf(int d) {
		int bits = 32 - Integer.numberOfLeadingZeros(d);
		return ((bits - 1) << 1) | ((d >>> (bits - 2)) & 1);
	}

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		System.out.println("image " + image.length);
		REPS = Integer.parseInt(args[1]);
		int[][] parses = { { 1 << 30, 256, 1, 1 } };
		for (int[] parse : parses) {
			long t0 = System.nanoTime();
			List<int[]> tokens = tokenize(image, parse[0], parse[1], parse[2] == 1, parse[3] == 1);
			long ms = (System.nanoTime() - t0) / 1_000_000;
			int literals = 0;
			for (int[] t : tokens) {
				literals += t[0] == 0 ? 1 : 0;
			}
			System.out.println("window " + parse[0] + " chain " + parse[1] + " lazy " + parse[2] + " reps " + parse[3]
					+ ": tokens " + tokens.size() + " literals " + literals + " (" + ms + " ms)");
			for (int lc : new int[] { 0, 3 }) {
				for (int matched = 0; matched < 2; matched++) {
					System.out.printf("  lc %d matched %d reps %d shift 5 pb 0: %,.0f%n", lc, matched, parse[3],
							cost(image, tokens, lc, matched == 1, parse[3] == 1, 5, 0));
				}
			}
			System.out.printf("  lc 0 matched 1 shift 4: %,.0f   pb 2: %,.0f   lc 3 pb 2: %,.0f%n",
					cost(image, tokens, 0, true, parse[3] == 1, 4, 0), cost(image, tokens, 0, true, parse[3] == 1, 5, 2),
					cost(image, tokens, 3, true, parse[3] == 1, 5, 2));
		}
	}

}
