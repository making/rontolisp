package am.ik.rontolisp.cli;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Rows OUTDIR ROWFILE [NAMEPREFIX...]: compiles each row (name|args) in one JVM, one after another. */
public class Rows {

	public static void main(String[] a) throws Exception {
		Path out = Path.of(a[0]);
		Files.createDirectories(out);
		PrintStream real = System.out;
		for (String line : Files.readAllLines(Path.of(a[1]))) {
			if (line.isBlank() || line.startsWith("#")) continue;
			String[] p = line.split("\\|", 2);
			String name = p[0];
			if (a.length > 2 && Arrays.stream(a).skip(2).noneMatch(name::startsWith)) continue;
			List<String> args = new ArrayList<>(List.of(p[1].trim().split("\\s+")));
			Path wasm = out.resolve(name + ".wasm");
			args.add("-o");
			args.add(wasm.toString());
			long t = System.nanoTime();
			int code;
			try (PrintStream err = new PrintStream(new FileOutputStream(out.resolve(name + ".err").toFile()), true)) {
				System.setErr(err);
				String[] argv = args.toArray(String[]::new);
				PrintStream stdout = new PrintStream(new FileOutputStream(out.resolve(name + ".out").toFile()), true);
				Object r = SizedThread.call("main", 1L << 30, () -> RontoLispCli.runReporting(new RontoLispCli(new ByteArrayInputStream(new byte[0]), stdout), argv));
				code = (Integer) r;
			}
			byte[] b = Files.exists(wasm) ? Files.readAllBytes(wasm) : new byte[0];
			ByteArrayOutputStream z = new ByteArrayOutputStream();
			try (GZIPOutputStream g = new GZIPOutputStream(z) { { def.setLevel(9); } }) { g.write(b); }
			String s = String.format("%-26s exit %d raw %d gz %d sha %s %.1f s", name, code, b.length, z.size(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)).substring(0, 12), (System.nanoTime() - t) / 1e9);
			real.println(s);
			real.flush();
			Files.writeString(out.resolve("sizes.txt"), s + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		real.flush();
		Runtime.getRuntime().halt(0);
	}

}
