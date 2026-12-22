package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Measurement: images of many shapes, each a module packed by the Huffman pack and written with its image, for
 * check.mjs to instantiate and compare. usage: Fuzz OUTDIR COUNT SEED
 */
public final class Fuzz {

	public static void main(String[] args) throws Exception {
		Path out = Path.of(args[0]);
		int count = Integer.parseInt(args[1]);
		Random random = new Random(Long.parseLong(args[2]));
		int packed = 0;
		StringBuilder index = new StringBuilder();
		for (int c = 0; c < count; c++) {
			byte[] image = image(random);
			int base = random.nextInt(4) == 0 ? 65536 * (1 + random.nextInt(3)) - random.nextInt(64)
					: 16 + random.nextInt(5000);
			// the span may end at the memory's last byte
			boolean flush = random.nextInt(4) == 0;
			int pages = (base + image.length + 65535) / 65536 + (flush ? 0 : 1 + random.nextInt(2));
			if (flush) {
				base = pages * 65536 - image.length;
			}
			byte[] module = module(image, base, pages);
			byte[] huffman = WasmHuffmanDataPack.pack(module);
			if (huffman != module) {
				packed++;
			}
			Files.write(out.resolve(c + ".wasm"), huffman);
			Files.write(out.resolve(c + ".bin"), image);
			index.append(c).append(' ').append(base).append(' ').append(huffman != module ? 1 : 0).append('\n');
		}
		Files.writeString(out.resolve("index.txt"), index.toString());
		System.out.println(count + " modules, " + packed + " packed");
	}

	private static byte[] image(Random random) {
		int size = switch (random.nextInt(4)) {
			case 0 -> 1100 + random.nextInt(3000);
			case 1 -> 4000 + random.nextInt(40000);
			case 2 -> 40000 + random.nextInt(200000);
			default -> 2000 + random.nextInt(20000);
		};
		ByteArrayOutputStream image = new ByteArrayOutputStream();
		while (image.size() < size) {
			int piece = 50 + random.nextInt(Math.max(51, size / 3));
			switch (random.nextInt(7)) {
				case 0 -> { // text of a few words
					String[] words = { "alpha", "beta", "gamma", "(defun ", "java.lang.", "String", " x) ", "\n" };
					StringBuilder text = new StringBuilder();
					while (text.length() < piece) {
						text.append(words[random.nextInt(words.length)]);
					}
					image.writeBytes(text.toString().getBytes(StandardCharsets.US_ASCII));
				}
				case 1 -> { // noise
					byte[] noise = new byte[piece];
					random.nextBytes(noise);
					image.writeBytes(noise);
				}
				case 2 -> image.writeBytes(new byte[piece]); // zeros
				case 3 -> { // records of four bytes, rising
					int value = random.nextInt(1000);
					for (int i = 0; i < piece / 4; i++) {
						value += random.nextInt(40);
						image.write(random.nextInt(30));
						image.write(value);
						image.write(value >> 8);
						image.write(value >> 16);
					}
				}
				case 4 -> { // a few symbols
					int symbols = 2 + random.nextInt(14);
					for (int i = 0; i < piece; i++) {
						image.write(100 + random.nextInt(symbols));
					}
				}
				case 5 -> { // what stands some way back, again
					byte[] so = image.toByteArray();
					if (so.length > 10) {
						int from = random.nextInt(so.length - 5);
						int length = Math.min(piece, so.length - from);
						image.write(so, from, length);
					}
				}
				default -> { // rare bytes, each once
					for (int i = 0; i < Math.min(piece, 200); i++) {
						image.write(50 + i);
					}
				}
			}
		}
		return image.toByteArray();
	}

	private static byte[] module(byte[] image, int base, int pages) {
		List<WasmSections.Section> sections = new ArrayList<>();
		sections.add(new WasmSections.Section(1, new byte[] { 1, 0x60, 0, 0 }));
		sections.add(new WasmSections.Section(3, new byte[] { 1, 0 }));
		ByteArrayOutputStream memory = new ByteArrayOutputStream();
		memory.write(1);
		memory.write(0);
		WasmSections.writeU(memory, pages);
		sections.add(new WasmSections.Section(5, memory.toByteArray()));
		ByteArrayOutputStream export = new ByteArrayOutputStream();
		WasmSections.writeU(export, 2);
		WasmSections.writeU(export, 6);
		WasmSections.writeRaw(export, "memory".getBytes(StandardCharsets.US_ASCII));
		export.write(2);
		export.write(0);
		WasmSections.writeU(export, 4);
		WasmSections.writeRaw(export, "noop".getBytes(StandardCharsets.US_ASCII));
		export.write(0);
		export.write(0);
		sections.add(new WasmSections.Section(7, export.toByteArray()));
		sections.add(new WasmSections.Section(10, new byte[] { 1, 2, 0, 0x0B }));
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		WasmSections.writeU(data, 1);
		data.write(0);
		data.write(0x41);
		WasmSections.writeS(data, base);
		data.write(0x0B);
		WasmSections.writeU(data, image.length);
		WasmSections.writeRaw(data, image);
		sections.add(new WasmSections.Section(11, data.toByteArray()));
		return WasmSections.assemble(sections);
	}

}
