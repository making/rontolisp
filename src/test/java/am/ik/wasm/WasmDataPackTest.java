package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The initial memory packed into one passive segment the start function writes back, on a
 * hand-assembled module: the memory a function reads afterwards is the one the active
 * segments made, and a passive segment an instruction names keeps its index.
 */
class WasmDataPackTest {

	private static final int TEXT_AT = 64;

	private static final int NOISE_AT = 40_000;

	private static final int END = NOISE_AT + 2048;

	/** A page and more past the rest: a run of its own, which stays an active segment. */
	private static final int FAR_AT = 200_000;

	@Test
	void theStartFunctionWritesTheMemoryBackAndThePassiveSegmentsAreRenumbered() throws Exception {
		byte[] text = "(defun f (x) (* x 2)) ".repeat(1200).getBytes(StandardCharsets.US_ASCII);
		byte[] noise = new byte[END - NOISE_AT];
		new Random(7).nextBytes(noise);
		byte[] module = module(List.of(active(TEXT_AT, text), active(NOISE_AT, noise),
				active(TEXT_AT + 36, "PATCHED".getBytes(StandardCharsets.US_ASCII)),
				active(FAR_AT, "FAR".getBytes(StandardCharsets.US_ASCII)),
				passive("kept".getBytes(StandardCharsets.US_ASCII)),
				passive("tail".getBytes(StandardCharsets.US_ASCII))));

		byte[] packed = WasmDataPack.pack(module);

		assertThat(packed.length).isLessThan(module.length - WasmDataPack.MIN_SAVING);
		validate(packed);
		// The passive segments first and compacted, the far segment still active, the
		// packed one last, no empty placeholder left; the start function's drops of the
		// old indices 4 and 5 are renumbered to 0 and 1.
		List<String> segments = segments(packed);
		assertThat(segments).hasSize(4);
		assertThat(segments.get(0)).isEqualTo("passive kept");
		assertThat(segments.get(1)).isEqualTo("passive tail");
		assertThat(segments.get(2)).isEqualTo("active FAR");
		assertThat(segments.get(3)).startsWith("passive ");
		// What a function reads once the start function ran: the same hash of the span.
		assertThat(invoke(packed)).isEqualTo(invoke(module)).isNotEmpty();
		// Less to gain than the decoder costs: the module as it was.
		byte[] small = module(List.of(active(NOISE_AT, noise), passive(new byte[0])));
		assertThat(WasmDataPack.pack(small)).isSameAs(small);
	}

	// Type 0 () -> (), type 1 () -> i32, type 2 (array i8); function 0 the start function
	// (data.drop of the last two segments), function 1 the export "sum", a hash of the
	// bytes from the text to the end of the noise; function 2 an array.new_data of the
	// last segment, so both data-segment instructions are renumbered.
	private static byte[] module(List<byte[]> segments) {
		List<WasmSections.Section> sections = new ArrayList<>();
		sections.add(section(1, new byte[] { 3, 0x60, 0, 0, 0x60, 0, 1, 0x7F, 0x5E, 0x78, 0x00 }));
		sections.add(section(3, new byte[] { 3, 0, 1, 0 }));
		sections.add(section(5, new byte[] { 1, 0, 4 }));
		ByteArrayOutputStream export = new ByteArrayOutputStream();
		WasmSections.writeU(export, 1);
		WasmSections.writeU(export, 3);
		WasmSections.writeRaw(export, "sum".getBytes(StandardCharsets.US_ASCII));
		export.write(0);
		WasmSections.writeU(export, 1);
		sections.add(section(7, export.toByteArray()));
		sections.add(section(8, new byte[] { 0 }));
		sections.add(section(12, new byte[] { (byte) segments.size() }));
		ByteArrayOutputStream code = new ByteArrayOutputStream();
		WasmSections.writeU(code, 3);
		byte[] start = { 0, (byte) 0xFC, 0x09, (byte) (segments.size() - 2), (byte) 0xFC, 0x09,
				(byte) (segments.size() - 1), 0x0B };
		WasmSections.writeU(code, start.length);
		WasmSections.writeRaw(code, start);
		byte[] sum = sumBody();
		WasmSections.writeU(code, sum.length);
		WasmSections.writeRaw(code, sum);
		byte[] newData = { 0, (byte) 0x41, 0, (byte) 0x41, 0, (byte) 0xFB, 0x09, 2, (byte) (segments.size() - 1), 0x1A,
				0x0B };
		WasmSections.writeU(code, newData.length);
		WasmSections.writeRaw(code, newData);
		sections.add(section(10, code.toByteArray()));
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		WasmSections.writeU(data, segments.size());
		for (byte[] s : segments) {
			WasmSections.writeRaw(data, s);
		}
		sections.add(section(11, data.toByteArray()));
		return WasmSections.assemble(sections);
	}

	// h = h * 31 + mem[i] over [TEXT_AT, END)
	private static byte[] sumBody() {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(b);
		w.write(1).write(2).write(Type.I32);
		w.write(Instruction.I32_CONST).writeSignedLeb128(TEXT_AT);
		w.write(Instruction.SET_LOCAL).writeUnsignedLeb128(0);
		w.write(Instruction.LOOP, 0x40);
		w.write(Instruction.GET_LOCAL).writeUnsignedLeb128(1);
		w.write(Instruction.I32_CONST).writeSignedLeb128(31);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.GET_LOCAL).writeUnsignedLeb128(0);
		w.write(Instruction.I32_LOAD8_U).writeUnsignedLeb128(0).writeUnsignedLeb128(0);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.SET_LOCAL).writeUnsignedLeb128(1);
		w.write(Instruction.GET_LOCAL).writeUnsignedLeb128(0);
		w.write(Instruction.I32_CONST).writeSignedLeb128(1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL).writeUnsignedLeb128(0);
		w.write(Instruction.I32_CONST).writeSignedLeb128(END);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF).writeUnsignedLeb128(0);
		w.write(Instruction.END);
		w.write(Instruction.GET_LOCAL).writeUnsignedLeb128(1);
		w.write(Instruction.END);
		return b.toByteArray();
	}

	private static WasmSections.Section section(int id, byte[] payload) {
		return new WasmSections.Section(id, payload);
	}

	private static byte[] active(int offset, byte[] bytes) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(0);
		out.write(Instruction.I32_CONST);
		WasmSections.writeS(out, offset);
		out.write(Instruction.END);
		WasmSections.writeU(out, bytes.length);
		WasmSections.writeRaw(out, bytes);
		return out.toByteArray();
	}

	private static byte[] passive(byte[] bytes) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(1);
		WasmSections.writeU(out, bytes.length);
		WasmSections.writeRaw(out, bytes);
		return out.toByteArray();
	}

	// Each segment as its mode and its bytes as text.
	private static List<String> segments(byte[] module) {
		byte[] payload = java.util.Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 11))
			.payload();
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		List<String> out = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			int flags = WasmSections.readU(payload, p);
			if (flags == 0) {
				p[0]++;
				WasmSections.readS(payload, p);
				p[0]++;
			}
			int len = WasmSections.readU(payload, p);
			String text = new String(WasmSections.slice(payload, p[0], p[0] + len), StandardCharsets.ISO_8859_1);
			out.add((flags == 0 ? "active " : "passive ") + text);
			p[0] += len;
		}
		return out;
	}

	private static boolean onPath(String tool) {
		try {
			return new ProcessBuilder("which", tool).start().waitFor() == 0;
		}
		catch (IOException | InterruptedException ex) {
			return false;
		}
	}

	private static void validate(byte[] module) throws Exception {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = Files.createTempFile("data-pack", ".wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		int exit = process.waitFor();
		Files.deleteIfExists(file);
		assertThat(exit).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	// What `wasmtime run --invoke sum` prints, or "-" without wasmtime.
	private static String invoke(byte[] module) throws Exception {
		if (!onPath("wasmtime")) {
			return "-";
		}
		Path file = Files.createTempFile("data-pack", ".wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasmtime", "run", "--invoke", "sum", file.toString())
			.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
			.redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
		int exit = process.waitFor();
		Files.deleteIfExists(file);
		assertThat(exit).as("wasmtime run failed:%n%s", output).isZero();
		return output;
	}

}
