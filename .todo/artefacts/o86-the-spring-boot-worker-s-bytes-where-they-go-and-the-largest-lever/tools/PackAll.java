import java.io.ByteArrayOutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;

/**
 * PackAll OLD_CLASSES/[:...] NEW_CLASSES/[:...] OUT|- MODULE...: each module as the pack receives it (prepack.diff)
 * packed by both trees' WasmDataPack, for the size levels, or for the default one where its name ends in .default.
 */
public class PackAll {

	static java.lang.reflect.Method method(String path) throws Exception {
		String[] parts = path.split(":");
		URL[] urls = new URL[parts.length];
		for (int i = 0; i < parts.length; i++) {
			urls[i] = Path.of(parts[i]).toUri().toURL();
		}
		var m = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).loadClass("am.ik.wasm.WasmDataPack")
			.getDeclaredMethod("pack", byte[].class, boolean.class);
		m.setAccessible(true);
		return m;
	}

	static int gzip(byte[] in) {
		// deflate at 9 and gzip's 18 bytes: a figure for comparing; gzip -9 -n itself gives the pages'
		Deflater d = new Deflater(9, true);
		d.setInput(in);
		d.finish();
		byte[] buf = new byte[1 << 16];
		int n = 18;
		while (!d.finished()) {
			n += d.deflate(buf);
		}
		d.end();
		return n;
	}

	public static void main(String[] a) throws Exception {
		var old = method(a[0]);
		var now = method(a[1]);
		Path out = a[2].equals("-") ? null : Path.of(a[2]);
		if (out != null) {
			Files.createDirectories(out);
		}
		long[] sum = new long[4];
		int smaller = 0, same = 0, larger = 0;
		for (int i = 3; i < a.length; i++) {
			Path p = Path.of(a[i]);
			byte[] in = Files.readAllBytes(p);
			boolean smallest = !p.getFileName().toString().endsWith(".default");
			byte[] was = (byte[]) old.invoke(null, in, smallest);
			byte[] is = (byte[]) now.invoke(null, in, smallest);
			int g0 = gzip(was), g1 = gzip(is);
			boolean eq = java.util.Arrays.equals(was, is);
			sum[0] += was.length;
			sum[1] += is.length;
			sum[2] += g0;
			sum[3] += g1;
			if (eq) same++;
			else if (is.length < was.length) smaller++;
			else larger++;
			System.out.printf("%-55s raw %d -> %d (%+d) gzip %d -> %d (%+d)%s%n", p.getFileName(), was.length,
					is.length, is.length - was.length, g0, g1, g1 - g0, eq ? " same bytes"
							: is.length > was.length ? " LARGER" : is.length == was.length ? " OTHER BYTES" : "");
			if (out != null) {
				Files.write(out.resolve(p.getFileName() + ".old.wasm"), was);
				Files.write(out.resolve(p.getFileName() + ".new.wasm"), is);
			}
		}
		System.out.printf("%d smaller, %d the same, %d larger; raw %d -> %d (%+d), gzip %d -> %d (%+d)%n", smaller, same,
				larger, sum[0], sum[1], sum[1] - sum[0], sum[2], sum[3], sum[3] - sum[2]);
	}

}
