import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.cli.WasmSourceCompiler;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.eval.StartupImage;

/**
 * Recompile STATUS SOURCE-DIR OUTPUT: one execution of the Maven plugin's wasm goal again, from
 * the status file it left (its configuration line and its source path), with the compiler on
 * this JVM's class path -- what WasmMojo.configure and WasmProgram.compile do.
 */
public class Recompile {
	public static void main(String[] args) throws Exception {
		List<String> status = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
		Map<String, String> conf = new HashMap<>();
		for (String pair : status.get(0).split(" ")) {
			int eq = pair.indexOf('=');
			conf.put(pair.substring(0, eq), pair.substring(eq + 1));
		}
		List<String> roots = new ArrayList<>();
		for (String line : status) {
			if (line.startsWith("sourcePath ")) {
				roots.add(line.substring("sourcePath ".length()));
			}
		}
		Path entry = Path.of(args[1]).resolve(conf.get("mainClass").replace('.', '/') + ".java");
		WasmSourceCompiler compiler = new WasmSourceCompiler();
		compiler.baseDir(entry.toAbsolutePath().getParent().toString());
		compiler.javaSourcePath(roots);
		String image = conf.get("startupImage");
		String stamp = conf.get("outputTimestamp");
		compiler.javaMetadataRepository(null, List.of())
			.component(flag(conf, "component"))
			.noWasi(flag(conf, "noWasi"))
			.optimize(OptimizeLevel.parse(conf.get("optimize")))
			.hostOutput(flag(conf, "hostOutput"))
			.hostFetch(flag(conf, "hostFetch"))
			.emitWorkerEntry(flag(conf, "emitWorkerEntry"))
			.startupImage("null".equals(image) ? null : StartupImage.Level.parse(image))
			.sourceDateEpoch("null".equals(stamp) ? null : Long.toString(OffsetDateTime.parse(stamp).toEpochSecond()))
			.notices(System.out::println)
			.warnings(w -> {
			})
			.javaParameters(flag(conf, "javaParameters"));
		for (String other : List.of("simd", "hostRandom", "hostSockets", "hostTimer", "wasiLogging",
				"reentrant", "emitWit", "emitJsGlue", "native", "dynamic", "noPrune", "reflectionReport")) {
			if (flag(conf, other)) {
				throw new IllegalStateException(other + " is not handled here");
			}
		}
		for (String other : List.of("hostBoundary", "reportLocations", "metadataRepository")) {
			if (!"null".equals(conf.get(other))) {
				throw new IllegalStateException(other + " is not handled here");
			}
		}
		Path output = Path.of(args[2]);
		Files.createDirectories(output.toAbsolutePath().getParent());
		compiler.compile(Files.readString(entry, StandardCharsets.UTF_8), entry.toString()).write(output);
	}

	private static boolean flag(Map<String, String> conf, String name) {
		return "true".equals(conf.get(name));
	}
}
