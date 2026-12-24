package am.ik.wasm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

/**
 * EncoderFuzz IMAGE...: images of many shapes and pieces of the given ones, each decoded back
 * in place, the same whatever the threads, its size against the one of the classes at -Dold=DIR/.
 * -Dseed, -Dseconds, -Dmost (the bytes of an image at the most).
 */
public class EncoderFuzz {

	static java.lang.reflect.Method old;

	static java.lang.reflect.Method oldStream;

	static int before(byte[] in) throws Exception {
		if (old == null) {
			var loader = new java.net.URLClassLoader(
					new java.net.URL[] { Path.of(System.getProperty("old")).toUri().toURL() },
					ClassLoader.getPlatformClassLoader());
			Class<?> c = loader.loadClass(System.getProperty("encoder", "am.ik.wasm.HuffmanPackEncoder"));
			old = c.getDeclaredMethod("compress", byte[].class);
			old.setAccessible(true);
		}
		Object p = old.invoke(null, (Object) in);
		if (p == null) {
			return -1;
		}
		if (oldStream == null) {
			oldStream = p.getClass().getDeclaredMethod("stream");
			oldStream.setAccessible(true);
		}
		return ((byte[]) oldStream.invoke(p)).length;
	}

	static byte[] image(Random r, int kind, byte[][] real) {
		int n = 1 + (int) Math.exp(r.nextDouble() * Math.log(Integer.getInteger("most", 60_000)));
		byte[] in = new byte[n];
		switch (kind) {
			case 0 -> r.nextBytes(in);
			case 1 -> {
				int symbols = 1 + r.nextInt(16);
				for (int i = 0; i < n; i++) {
					in[i] = (byte) r.nextInt(symbols);
				}
			}
			case 2 -> {
				int d = 1 + r.nextInt(40);
				r.nextBytes(in);
				for (int i = d; i < n; i++) {
					if (r.nextInt(20) != 0) {
						in[i] = in[i - d];
					}
				}
			}
			case 3 -> {
				for (int i = 0; i < n;) {
					int l = 1 + r.nextInt(600);
					int d = i == 0 ? 0 : 1 + r.nextInt(i);
					boolean copy = d > 0 && r.nextInt(4) != 0;
					int symbols = 1 + r.nextInt(256);
					for (; l > 0 && i < n; l--, i++) {
						in[i] = copy ? in[i - d] : (byte) r.nextInt(symbols);
					}
				}
			}
			case 4 -> {
				int v = 0;
				int most = 1 + r.nextInt(30);
				int width = 2 + r.nextInt(4);
				for (int i = 0; i + width <= n; i += width) {
					v += 1 + r.nextInt(most);
					for (int k = 0; k < width; k++) {
						in[i + k] = (byte) (0x30 + (v >> 6 * (width - 1 - k) & 63));
					}
				}
			}
			case 5 -> {
				byte[] of = real[r.nextInt(real.length)];
				int from = r.nextInt(Math.max(1, of.length - n));
				in = Arrays.copyOfRange(of, from, Math.min(of.length, from + n));
			}
			default -> {
				byte[] of = real[r.nextInt(real.length)];
				int from = r.nextInt(Math.max(1, of.length - n));
				in = Arrays.copyOfRange(of, from, Math.min(of.length, from + n));
				for (int k = 0; k < 1 + in.length / 100; k++) {
					in[r.nextInt(in.length)] = (byte) r.nextInt(256);
				}
				int tail = r.nextInt(Math.min(in.length, 400));
				for (int k = 0; k < tail; k++) {
					in[in.length - 1 - k] = (byte) r.nextInt(256);
				}
			}
		}
		return in;
	}

	public static void main(String[] args) throws Exception {
		byte[][] real = new byte[args.length][];
		for (int i = 0; i < args.length; i++) {
			real[i] = Files.readAllBytes(Path.of(args[i]));
		}
		long seed = Long.getLong("seed", 1);
		long until = System.nanoTime() + Long.getLong("seconds", 60) * 1_000_000_000L;
		int count = 0;
		int none = 0;
		int larger = 0;
		long[] sum = new long[2];
		int[] kinds = new int[7];
		long[][] by = new long[7][2];
		StringBuilder worst = new StringBuilder();
		while (System.nanoTime() < until) {
			Random r = new Random(seed);
			int kind = r.nextInt(7);
			byte[] in = image(r, kind, real);
			HuffmanPackEncoder.Packed p = HuffmanPackEncoder.compress(in);
			HuffmanPackEncoder.Packed q = HuffmanPackEncoder.compress(in, 1 + r.nextInt(8));
			if (p == null ? q != null
					: q == null || !Arrays.equals(p.stream(), q.stream()) || p.tail() != q.tail()) {
				System.out.println("THREADS seed " + seed + " kind " + kind + " n " + in.length);
			}
			int was = before(in);
			if (p == null) {
				none++;
				if (was >= 0) {
					System.out.println("none now, " + was + " before: seed " + seed + " kind " + kind + " n " + in.length);
				}
			}
			else {
				try {
					byte[] back = EncoderDrive.decode(p.stream(), p.tail(), in.length, new int[2]);
					if (!Arrays.equals(back, in)) {
						System.out.println("WRONG seed " + seed + " kind " + kind + " n " + in.length);
					}
				}
				catch (RuntimeException e) {
					System.out.println("FAILED seed " + seed + " kind " + kind + " n " + in.length + " " + e);
				}
				if (p.stream().length >= in.length) {
					System.out.println("NO GAIN seed " + seed + " n " + in.length);
				}
				if (was >= 0) {
					sum[0] += was;
					sum[1] += p.stream().length;
					by[kind][0] += was;
					by[kind][1] += p.stream().length;
					if (p.stream().length > was) {
						larger++;
						if (larger <= 12) {
							worst.append(String.format("larger: seed %d kind %d n %d: %d -> %d%n", seed, kind,
									in.length, was, p.stream().length));
						}
					}
				}
			}
			kinds[kind]++;
			count++;
			seed++;
		}
		System.out.printf("%d images, %d without a stream, %d larger than before; %d -> %d B%n", count, none, larger,
				sum[0], sum[1]);
		for (int k = 0; k < 7; k++) {
			System.out.printf("kind %d: %d images, %d -> %d%n", k, kinds[k], by[k][0], by[k][1]);
		}
		System.out.print(worst);
	}

}
