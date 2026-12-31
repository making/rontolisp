package am.ik.wasm;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

import static am.ik.wasm.HuffmanPackFormat.*;

/** PackCost IMAGE OUT: the bits each byte of the image costs in the stream (floats, little endian); headers are spread over their block's bytes. */
public final class PackCost {
	static byte[] in; static long bit;
	static int read(int n) { int v = 0; for (int i = 0; i < n; i++) { v |= ((in[(int) (bit >> 3)] >> (bit & 7)) & 1) << i; bit++; } return v; }
	static int symbol(int[] lengths, int[] codes, Map<Long, Integer> table) {
		int code = 0;
		for (int l = 1; l < 20; l++) { code = code << 1 | read(1); Integer s = table.get((long) l << 32 | code); if (s != null) return s; }
		throw new IllegalStateException("no code at " + bit);
	}
	static Map<Long, Integer> table(int[] lengths) {
		int[] codes = canonicalCodes(lengths); Map<Long, Integer> t = new HashMap<>();
		for (int s = 0; s < lengths.length; s++) if (lengths[s] > 0) t.put((long) lengths[s] << 32 | codes[s], s);
		return t;
	}
	public static void main(String[] a) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(a[0]));
		HuffmanPackEncoder.Packed p = HuffmanPackEncoder.compress(image);
		in = p.stream();
		float[] cost = new float[image.length];
		int at = 0; int end = image.length - p.tail(); int distances = distanceSlots(image.length);
		double headers = 0, literalBits = 0, matchBits = 0; int blocks = 0, literals = 0, matches = 0;
		while (at < end) {
			long start = bit; int first = at; blocks++;
			int[] pre = new int[PRE_SYMBOLS]; for (int i = 0; i < PRE_SYMBOLS; i++) pre[i] = read(3);
			Map<Long, Integer> pt = table(pre);
			int[] all = new int[MAIN_SYMBOLS + distances];
			for (int i = 0; i < all.length;) {
				int s = symbol(pre, null, pt);
				if (s == ZEROS_SHORT) i += 3 + read(3);
				else if (s == ZEROS_LONG) i += 11 + read(7);
				else if (s == AGAIN) { int n = 3 + read(2); for (int k = 0; k < n; k++, i++) all[i] = all[i - 1]; }
				else all[i++] = s;
			}
			Map<Long, Integer> main = table(Arrays.copyOf(all, MAIN_SYMBOLS)), far = table(Arrays.copyOfRange(all, MAIN_SYMBOLS, all.length));
			long header = bit - start;
			int[] kept = new int[REPEATS];
			while (true) {
				long t = bit;
				int s = symbol(null, null, main);
				if (s == END_OF_BLOCK) { header += bit - t; break; }
				if (s < 256) { literals++; if ((byte) s != image[at]) throw new IllegalStateException("literal at " + at); cost[at++] += bit - t; literalBits += bit - t; continue; }
				int kind = (s - LITERALS) / LENGTH_SLOTS, slot = (s - LITERALS) % LENGTH_SLOTS;
				int length = MIN_MATCH + slotBase(slot) + read(slotBits(slot));
				int d;
				if (kind == 0) { int fs = symbol(null, null, far); d = 1 + slotBase(fs) + read(slotBits(fs)); for (int i = REPEATS - 1; i > 0; i--) kept[i] = kept[i - 1]; kept[0] = d; }
				else { d = kept[kind - 1]; for (int i = kind - 1; i > 0; i--) kept[i] = kept[i - 1]; kept[0] = d; }
				float each = (float) (bit - t) / length; matches++; matchBits += bit - t;
				for (int i = 0; i < length; i++) { if (image[at] != image[at - d]) throw new IllegalStateException("match at " + at); cost[at++] += each; }
			}
			bit = (bit + 7) & ~7L; header += 0;
			headers += header;
			float each = (float) header / Math.max(1, at - first);
			for (int i = first; i < at; i++) cost[i] += each;
		}
		for (int i = end; i < image.length; i++) cost[i] = 8;
		System.out.printf("image %d stream %d tail %d blocks %d headers %.0f B literals %d %.0f B matches %d %.0f B%n", image.length, in.length, p.tail(), blocks, headers / 8, literals, literalBits / 8, matches, matchBits / 8);
		if (a.length > 1) {
			ByteBuffer b = ByteBuffer.allocate(4 * cost.length).order(ByteOrder.LITTLE_ENDIAN); for (float f : cost) b.putFloat(f);
			Files.write(Path.of(a[1]), b.array());
		}
	}
}
