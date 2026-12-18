package am.ik.rontolisp.java;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The text of a zone table as a program carries it where that is smaller: its UTF-8 bytes
 * as LZ77 sequences, then their bits seven to a char, of 0 to 127 (a char of 128 or more
 * takes two bytes in a string literal), the byte count first in three chars of seven
 * bits. A sequence is a token of a literal count and a match length without the four
 * bytes every match has, each 15 meaning bytes follow until one under 255, the literals,
 * a distance back of two bytes (the lower first) and the length's extension; the last
 * sequence has no match. The library's {@code rontolisp.internal.ZoneText} reads it back.
 */
final class ZoneTables {

	private static final int MIN_MATCH = 4;

	private static final int WINDOW = 65535;

	private static final int MAX_CHAIN = 256;

	private ZoneTables() {
	}

	/** The text packed; the library's decode of it is the text again. */
	static String pack(String text) {
		byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
		byte[] data = compress(bytes);
		int count = bytes.length;
		int bits = 0;
		int value = 0;
		StringBuilder out = new StringBuilder(3 + (data.length * 8 + 6) / 7);
		out.append((char) (count & 127));
		out.append((char) (count >> 7 & 127));
		out.append((char) (count >> 14 & 127));
		for (byte octet : data) {
			value = value << 8 | (octet & 255);
			bits += 8;
			while (bits >= 7) {
				bits -= 7;
				out.append((char) (value >>> bits & 127));
			}
		}
		if (bits > 0) {
			out.append((char) (value << (7 - bits) & 127));
		}
		return out.toString();
	}

	/**
	 * The LZ77 sequences of the bytes: greedy, with one byte of a lookahead, the longest
	 * match among the last places a hash of four bytes was seen within the window.
	 */
	private static byte[] compress(byte[] in) {
		int n = in.length;
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		int[] head = new int[1 << 16];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		int anchor = 0;
		int i = 0;
		while (i + MIN_MATCH <= n) {
			int[] found = best(in, head, prev, i);
			int best = found[0];
			int at = found[1];
			int h = hash(in, i);
			prev[i] = head[h];
			head[h] = i;
			if (best >= MIN_MATCH && i + 1 + MIN_MATCH <= n && best(in, head, prev, i + 1)[0] > best + 1) {
				i++;
				continue;
			}
			if (best < MIN_MATCH) {
				i++;
				continue;
			}
			sequence(out, in, anchor, i - anchor, i - at, best);
			for (int k = i + 1; k < i + best && k + MIN_MATCH <= n; k++) {
				int hk = hash(in, k);
				prev[k] = head[hk];
				head[hk] = k;
			}
			i += best;
			anchor = i;
		}
		sequence(out, in, anchor, n - anchor, 0, 0);
		return out.toByteArray();
	}

	/** The longest match at a place within the window, and where it was. */
	private static int[] best(byte[] in, int[] head, int[] prev, int i) {
		int best = 0;
		int at = -1;
		int candidate = head[hash(in, i)];
		int most = in.length - i;
		for (int chain = 0; candidate >= 0 && i - candidate <= WINDOW && chain < MAX_CHAIN; chain++) {
			int len = 0;
			while (len < most && in[candidate + len] == in[i + len]) {
				len++;
			}
			if (len > best) {
				best = len;
				at = candidate;
			}
			candidate = prev[candidate];
		}
		return new int[] { best, at };
	}

	private static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16 | (in[i + 3] & 0xff) << 24;
		return (v * -1640531535) >>> 16;
	}

	private static void sequence(ByteArrayOutputStream out, byte[] in, int from, int literals, int distance,
			int match) {
		int m = match == 0 ? 0 : match - MIN_MATCH;
		out.write((Math.min(literals, 15) << 4) | Math.min(m, 15));
		if (literals >= 15) {
			extension(out, literals - 15);
		}
		out.write(in, from, literals);
		if (match == 0) {
			return;
		}
		out.write(distance & 0xff);
		out.write(distance >>> 8);
		if (m >= 15) {
			extension(out, m - 15);
		}
	}

	private static void extension(ByteArrayOutputStream out, int rest) {
		while (rest >= 255) {
			out.write(255);
			rest -= 255;
		}
		out.write(rest);
	}

}
