package am.ik.wasm;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** EncoderDrive IMAGE...: each image's stream, its wall and CPU seconds, its blocks and tokens, decoded in place. */
public class EncoderDrive {

	public static void main(String[] args) throws Exception {
		StringBuilder out = new StringBuilder();
		var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
		int threads = Integer.getInteger("threads", WasmParallel.threads());
		for (String a : args) {
			byte[] in = Files.readAllBytes(Path.of(a));
			long t0 = System.nanoTime();
			long c0 = os.getProcessCpuTime();
			HuffmanPackEncoder.Packed p = HuffmanPackEncoder.compress(in, threads);
			long t1 = System.nanoTime();
			long c1 = os.getProcessCpuTime();
			int[] seen = new int[2];
			byte[] back = decode(p.stream(), p.tail(), in.length, seen);
			boolean ok = Arrays.equals(back, in);
			out.append(String.format("%s %d (%.1f/%.1f) blocks %d tokens %d tail %d %s%n", Path.of(a).getFileName(),
					p.stream().length, (t1 - t0) / 1e9, (c1 - c0) / 1e9, seen[0], seen[1], p.tail(),
					ok ? "ok" : "WRONG"));
		}
		System.out.print(out);
	}

	/** In place, by the format's documentation. */
	static byte[] decode(byte[] stream, int tail, int length, int[] seen) {
		byte[] m = new byte[length];
		int src = length - stream.length;
		System.arraycopy(stream, 0, m, src, stream.length);
		int end = length - tail;
		int distances = HuffmanPackFormat.distanceSlots(length);
		int at = 0;
		long[] r = new long[3];
		while (at < end) {
			seen[0]++;
			r[0] = r[1] = 0;
			r[2] = src;
			fill(m, r);
			int[] pre = new int[16];
			for (int i = 0; i < 16; i++) {
				pre[i] = take(r, 3);
			}
			int[] preTable = table(pre, 7);
			int[] lengths = new int[417 + distances];
			for (int i = 0; i < lengths.length;) {
				fill(m, r);
				int e = preTable[(int) r[0] & 127];
				take(r, e & 15);
				int s = e >> 4;
				if (s < 13) {
					lengths[i++] = s;
				}
				else {
					int run = s == 13 ? 3 + take(r, 3) : s == 14 ? 11 + take(r, 7) : 3 + take(r, 2);
					int v = s == 15 ? lengths[i - 1] : 0;
					for (; run > 0; run--) {
						lengths[i++] = v;
					}
				}
			}
			int[] main = table(Arrays.copyOf(lengths, 417), 11);
			int[] far = table(Arrays.copyOfRange(lengths, 417, lengths.length), 9);
			int[] kept = new int[4];
			while (true) {
				fill(m, r);
				int e = main[(int) r[0] & 2047];
				if (e == 0) {
					throw new IllegalStateException("no code");
				}
				take(r, e & 15);
				int s = e >> 4;
				if (s == 256) {
					break;
				}
				seen[1]++;
				if (s < 256) {
					m[at++] = (byte) s;
					continue;
				}
				int kind = (s - 257) / 32;
				int count = 2 + value(r, (s - 257) % 32);
				int d;
				if (kind == 0) {
					int f = far[(int) r[0] & 511];
					if (f == 0) {
						throw new IllegalStateException("no distance code");
					}
					take(r, f & 15);
					d = 1 + value(r, f >> 4);
				}
				else {
					d = kept[kind - 1];
				}
				for (int k = kind == 0 ? 3 : kind - 1; k > 0; k--) {
					kept[k] = kept[k - 1];
				}
				kept[0] = d;
				for (; count > 0; count--, at++) {
					m[at] = m[at - d];
				}
			}
			src = (int) (r[2] - r[1] / 8);
		}
		if (at != end) {
			throw new IllegalStateException("end " + at + " of " + end);
		}
		return m;
	}

	static void fill(byte[] m, long[] r) {
		int from = (int) r[2];
		long eight = 0;
		for (int i = 7; i >= 0; i--) {
			eight = eight << 8 | (m[from + i] & 0xff);
		}
		r[0] |= eight << r[1];
		r[2] += (63 - r[1]) >> 3;
		r[1] |= 56;
	}

	static int take(long[] r, int bits) {
		int v = (int) (r[0] & ((1L << bits) - 1));
		r[0] >>>= bits;
		r[1] -= bits;
		if (r[1] < 0) {
			throw new IllegalStateException("bits");
		}
		return v;
	}

	static int value(long[] r, int slot) {
		return slot < 8 ? slot : ((4 | slot & 3) << (slot >> 2) - 1) + take(r, (slot >> 2) - 1);
	}

	static int[] table(int[] lengths, int bits) {
		int[] t = new int[1 << bits];
		int[] codes = HuffmanPackFormat.canonicalCodes(lengths);
		int space = 0;
		for (int s = 0; s < lengths.length; s++) {
			if (lengths[s] > 0) {
				space += 1 << bits - lengths[s];
				int c = Integer.reverse(codes[s]) >>> 32 - lengths[s];
				for (int i = c; i < t.length; i += 1 << lengths[s]) {
					t[i] = s << 4 | lengths[s];
				}
			}
		}
		if (space > t.length) {
			throw new IllegalStateException("over the space");
		}
		return t;
	}

}
