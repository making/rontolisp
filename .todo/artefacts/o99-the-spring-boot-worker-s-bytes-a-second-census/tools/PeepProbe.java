package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: WasmPeephole over a finished module, its size before and after. */
public final class PeepProbe {

	public static void main(String[] args) throws Exception {
		byte[] module = Files.readAllBytes(Path.of(args[0]));
		byte[] out = WasmPeephole.rewrite(module);
		System.out.println(module.length + " -> " + out.length);
		if (args.length > 1) {
			Files.write(Path.of(args[1]), out);
		}
	}

}
