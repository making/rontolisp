package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Measurement: the LZ4 pack of each module beside the file a baseline wrote (STEM.lz4.wasm): equal or not. */
public final class Lz4Check {

	public static void main(String[] args) throws Exception {
		for (String arg : args) {
			byte[] module = Files.readAllBytes(Path.of(arg));
			byte[] lz4 = WasmDataPack.pack(module);
			byte[] before = Files.readAllBytes(Path.of(arg.replaceAll("\\.wasm$", "") + ".lz4.wasm"));
			System.out.println(arg + ": " + lz4.length + (Arrays.equals(lz4, before) ? " equal" : " DIFFERS"));
		}
	}

}
