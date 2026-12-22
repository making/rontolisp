package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

	@ParameterizedTest(name = "mode={0}")
	@ValueSource(strings = { "lz4", "huffman", "range", "size" })
	void theStartFunctionWritesTheMemoryBackAndThePassiveSegmentsAreRenumbered(String mode) throws Exception {
		byte[] text = "(defun f (x) (* x 2)) ".repeat(1200).getBytes(StandardCharsets.US_ASCII);
		byte[] noise = new byte[END - NOISE_AT];
		new Random(7).nextBytes(noise);
		byte[] module = module(List.of(active(TEXT_AT, text), active(NOISE_AT, noise),
				active(TEXT_AT + 36, "PATCHED".getBytes(StandardCharsets.US_ASCII)),
				active(FAR_AT, "FAR".getBytes(StandardCharsets.US_ASCII)),
				passive("kept".getBytes(StandardCharsets.US_ASCII)),
				passive("tail".getBytes(StandardCharsets.US_ASCII))));

		byte[] packed = pack(module, mode);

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
		if (mode.equals("lz4")) {
			// The text a test looks for in a packed module (UnpackedData): a run no
			// literal of the stream holds.
			assertThat(new String(UnpackedData.of(packed), StandardCharsets.ISO_8859_1))
				.contains("(defun f (x) (* x 2)) ".repeat(1000));
		}
		// What a function reads once the start function ran: the same hash of the span.
		assertThat(invoke(packed)).isEqualTo(invoke(module)).isNotEmpty();
		// Less to gain than the decoder costs: the module as it was.
		byte[] small = module(List.of(active(NOISE_AT, noise), passive(new byte[0])));
		assertThat(pack(small, mode)).isSameAs(small);
	}

	@Test
	void theSizeLevelsPickTheSmallestOfTheThreeRaw() throws Exception {
		// Repeated text: LZ4's decoder is the smallest and every stream is tiny, so LZ4
		// wins.
		byte[] text = "(defun f (x) (* x 2)) ".repeat(1200).getBytes(StandardCharsets.US_ASCII);
		byte[] noise = new byte[END - NOISE_AT];
		new Random(7).nextBytes(noise);
		byte[] repeated = module(List.of(active(TEXT_AT, text), active(NOISE_AT, noise),
				passive("a".getBytes(StandardCharsets.US_ASCII)), passive("b".getBytes(StandardCharsets.US_ASCII))));
		byte[] lz4 = WasmDataPack.pack(repeated);
		assertThat(lz4.length).isLessThan(WasmHuffmanDataPack.pack(repeated).length)
			.isLessThan(WasmRangeDataPack.pack(repeated).length);
		assertThat(WasmDataPack.pack(repeated, true)).isEqualTo(lz4);
		// Random bytes over eight symbols: no match for LZ4, about three bits a byte for
		// the other two, which win by more than their decoders cost.
		byte[] skew = new byte[END - TEXT_AT];
		Random random = new Random(11);
		for (int i = 0; i < skew.length; i++) {
			skew[i] = (byte) random.nextInt(8);
		}
		byte[] skewed = module(List.of(active(TEXT_AT, skew), passive("a".getBytes(StandardCharsets.US_ASCII)),
				passive("b".getBytes(StandardCharsets.US_ASCII))));
		byte[] skewedLz4 = WasmDataPack.pack(skewed);
		assertThat(smallest(skewed).length).isLessThan(skewedLz4.length);
		// Eight symbols in no order, then eight others, four times: one table of codes
		// pays two bits more a byte for the thirty-two, the probabilities that follow
		// the bytes do not.
		byte[] shift = new byte[END - TEXT_AT];
		for (int i = 0; i < shift.length; i++) {
			shift[i] = (byte) (random.nextInt(8) + 60 * (4 * i / shift.length));
		}
		byte[] shifted = module(List.of(active(TEXT_AT, shift), passive("a".getBytes(StandardCharsets.US_ASCII)),
				passive("b".getBytes(StandardCharsets.US_ASCII))));
		byte[] shiftedRange = WasmRangeDataPack.pack(shifted);
		assertThat(shiftedRange.length).isLessThan(WasmDataPack.pack(shifted).length)
			.isLessThan(WasmHuffmanDataPack.pack(shifted).length);
		for (byte[] module : List.of(skewed, shifted)) {
			byte[] chosen = WasmDataPack.pack(module, true);
			assertThat(chosen).isEqualTo(smallest(module));
			validate(chosen);
			assertThat(invoke(chosen)).isEqualTo(invoke(module)).isNotEmpty();
			// The default level, and a component that serves, keep LZ4.
			assertThat(WasmDataPack.pack(module, false)).isEqualTo(WasmDataPack.pack(module));
		}
	}

	@Test
	void theRangeCoderRoundTripsEveryBoundary() {
		int scratch = WasmRangeDataPack.SCRATCH;
		// No byte before the scratch holds no scratch; one byte before it is one literal.
		assertThatThrownBy(() -> WasmRangeDataPack.compress(new byte[scratch]))
			.isInstanceOf(IllegalArgumentException.class);
		Random random = new Random(19);
		byte[] one = new byte[scratch + 1];
		random.nextBytes(one);
		assertRangeRoundTrip(one);
		// One distinct byte: matches at the distance one overlapping themselves, the
		// longest length and the distance before again.
		byte[] run = new byte[scratch + 5000];
		Arrays.fill(run, (byte) 0x41);
		assertRangeRoundTrip(run);
		// Every literal value, then a short repeating pattern: the three length trees.
		byte[] mixed = new byte[scratch + 512 + 4500];
		for (int i = 0; i < 512; i++) {
			mixed[i] = (byte) i;
		}
		byte[] pattern = "abcabcabd".repeat(500).getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(pattern, 0, mixed, 512, pattern.length);
		assertRangeRoundTrip(mixed);
		// Incompressible bytes: literals only.
		byte[] noise = new byte[scratch + 4096];
		random.nextBytes(noise);
		assertRangeRoundTrip(noise);
		// Matches at every distance up to past 2^17: each slot, the trees of the short
		// ones, the plain bits of the long ones.
		byte[] far = new byte[scratch + 400_000];
		random.nextBytes(far);
		int to = 200_000;
		for (int distance = 1; distance < 140_000; distance += 1 + distance / 3) {
			int length = 3 + random.nextInt(40);
			for (int i = 0; i < length; i++) {
				far[to + i] = far[to + i - distance];
			}
			to += length + 2;
		}
		assertRangeRoundTrip(far);
	}

	@Test
	void huffmanRoundTripsEveryBoundary() {
		// Empty: only the end-of-block symbol has a code.
		assertHuffmanRoundTrip(new byte[0]);
		// One literal.
		assertHuffmanRoundTrip(new byte[] { 42 });
		// One distinct byte: an overlap-copying match of the maximum length, and a
		// single-symbol distance tree.
		byte[] run = new byte[1000];
		Arrays.fill(run, (byte) 0x41);
		assertHuffmanRoundTrip(run);
		// Every literal value, and a short repeating pattern.
		byte[] all = new byte[512];
		for (int i = 0; i < all.length; i++) {
			all[i] = (byte) i;
		}
		assertHuffmanRoundTrip(all);
		assertHuffmanRoundTrip("abcabcabd".repeat(500).getBytes(StandardCharsets.US_ASCII));
		// Incompressible bytes: literals only.
		byte[] noise = new byte[4096];
		new Random(13).nextBytes(noise);
		assertHuffmanRoundTrip(noise);
		// A match past 32,768 bytes: the 31st distance code.
		assertThat(WasmHuffmanDataPack.distCode(40000)).isEqualTo(30);
		byte[] far = new byte[70000];
		new Random(17).nextBytes(far);
		System.arraycopy(far, 0, far, far.length - 300, 300);
		assertHuffmanRoundTrip(far);
	}

	@Test
	void huffmanLengthsStayWithinFifteenBitsAndFormACompleteCode() {
		byte[] empty = WasmHuffmanDataPack.huffmanLengths(new int[8], 15);
		assertThat(empty).hasSize(8);
		for (byte b : empty) {
			assertThat(b).isEqualTo((byte) 0);
		}
		byte[] single = WasmHuffmanDataPack.huffmanLengths(new int[] { 0, 7, 0 }, 15);
		assertThat(single).containsExactly((byte) 0, (byte) 1, (byte) 0);
		// A skew deep enough to exceed 15 bits before the frequencies are capped.
		int[] skewed = new int[18];
		skewed[0] = 1;
		skewed[1] = 1;
		for (int i = 2; i < skewed.length; i++) {
			skewed[i] = skewed[i - 1] * 2;
		}
		byte[] lengths = WasmHuffmanDataPack.huffmanLengths(skewed, 15);
		int kraft = 0;
		for (byte b : lengths) {
			int len = b & 0xff;
			assertThat(len).isBetween(1, 15);
			kraft += 1 << (15 - len);
		}
		assertThat(kraft).as("Kraft equality at 15 bits").isEqualTo(1 << 15);
		// RFC 1951 section 3.2.2's canonical assignment, by hand: lengths 0, 1, 2, 3, 3.
		int[] codes = WasmHuffmanDataPack.canonicalCodes(new byte[] { 0, 1, 2, 3, 3 });
		assertThat(codes).containsExactly(0, 0, 2, 6, 7);
	}

	@Test
	void theSearchTakesTheLongerMatchOneByteLater() {
		// Greedy takes a short match where starting one byte later matches longer.
		byte[] bytes = "bdecbcecdbbbdedabdacfbbdecbcab".repeat(20).getBytes(StandardCharsets.US_ASCII);
		assertThat(WasmDataPack.compress(bytes)).hasSize(35);
		byte[] huffman = WasmHuffmanDataPack.compress(bytes);
		assertThat(huffman).hasSize(483);
		assertThat(decodeHuffman(huffman)).isEqualTo(bytes);
	}

	private static byte[] pack(byte[] module, String mode) {
		return switch (mode) {
			case "lz4" -> WasmDataPack.pack(module);
			case "huffman" -> WasmHuffmanDataPack.pack(module);
			case "range" -> WasmRangeDataPack.pack(module);
			default -> WasmDataPack.pack(module, true);
		};
	}

	private static byte[] smallest(byte[] module) {
		byte[] best = WasmDataPack.pack(module);
		for (byte[] other : List.of(WasmHuffmanDataPack.pack(module), WasmRangeDataPack.pack(module))) {
			if (other.length < best.length) {
				best = other;
			}
		}
		return best;
	}

	private static void assertRangeRoundTrip(byte[] bytes) {
		assertThat(decodeRange(WasmRangeDataPack.compress(bytes), bytes.length)).isEqualTo(bytes);
	}

	// The stream decoded by the format's definition: a range of 32 bits over decisions of
	// 11-bit probabilities that start at 0x0404 and move a sixteenth; the cells in the
	// order the class lays them out (a tree's node n at base + n); the image's last
	// SCRATCH bytes (five words and the cells) as they are behind the coded ones.
	private static byte[] decodeRange(byte[] stream, int length) {
		final int isMatch = 0;
		final int isRepeat = 6;
		final int literal = 12;
		final int lengths = 268;
		final int lengthSize = 276;
		final int slots = 820;
		final int slotBits = 1076;
		final int lowBits = 1204;
		final int cellCount = 1220;
		assertThat(WasmRangeDataPack.SCRATCH).isEqualTo(20 + 2 * cellCount);
		int coded = length - WasmRangeDataPack.SCRATCH;
		byte[] out = new byte[length];
		int[] cells = new int[cellCount];
		Arrays.fill(cells, 0x0404);
		// {range, code, the place read}
		long[] coder = { 0xFFFFFFFFL, 0, 4 };
		for (int i = 0; i < 4; i++) {
			coder[1] = coder[1] << 8 | (stream[i] & 0xff);
		}
		int n = 0;
		int state = 0;
		int distance = 0;
		while (n < coded) {
			if (tree(stream, coder, cells, isMatch + 2 * state, 1) == 0) {
				out[n++] = (byte) tree(stream, coder, cells, literal, 8);
				state = 0;
				continue;
			}
			int repeated = tree(stream, coder, cells, isRepeat + 2 * state, 1);
			int coderAt = lengths + repeated * lengthSize;
			int len;
			if (tree(stream, coder, cells, coderAt, 1) == 0) {
				len = 2 + tree(stream, coder, cells, coderAt + 4, 3);
			}
			else if (tree(stream, coder, cells, coderAt + 2, 1) == 0) {
				len = 10 + tree(stream, coder, cells, coderAt + 12, 3);
			}
			else {
				len = 18 + tree(stream, coder, cells, coderAt + 20, 8);
			}
			if (repeated == 0) {
				int slot = tree(stream, coder, cells, slots + Math.min(len - 2, 3) * 64, 6);
				if (slot < 4) {
					distance = slot + 1;
				}
				else {
					int follow = (slot >>> 1) - 1;
					int rest;
					if (follow <= 4) {
						rest = tree(stream, coder, cells, slotBits + (slot - 4) * 16, follow);
					}
					else {
						rest = 0;
						for (int i = 0; i < follow - 4; i++) {
							coder[0] >>>= 1;
							rest <<= 1;
							if (coder[1] >= coder[0]) {
								coder[1] -= coder[0];
								rest |= 1;
							}
							shiftIn(stream, coder);
						}
						rest = rest << 4 | tree(stream, coder, cells, lowBits, 4);
					}
					distance = ((2 | (slot & 1)) << follow) + rest + 1;
				}
			}
			state = repeated == 1 ? 2 : 1;
			for (int i = 0; i < len; i++) {
				out[n] = out[n - distance];
				n++;
			}
		}
		assertThat(n).isEqualTo(coded);
		System.arraycopy(stream, stream.length - WasmRangeDataPack.SCRATCH, out, coded, WasmRangeDataPack.SCRATCH);
		return out;
	}

	private static int tree(byte[] stream, long[] coder, int[] cells, int base, int bits) {
		int node = 1;
		for (int i = 0; i < bits; i++) {
			int p = cells[base + node];
			long bound = (coder[0] >>> 11) * p;
			if (coder[1] < bound) {
				coder[0] = bound;
				cells[base + node] = p + ((2048 - p) >>> 4);
				node <<= 1;
			}
			else {
				coder[0] -= bound;
				coder[1] -= bound;
				cells[base + node] = p - (p >>> 4);
				node = node << 1 | 1;
			}
			shiftIn(stream, coder);
		}
		return node - (1 << bits);
	}

	private static void shiftIn(byte[] stream, long[] coder) {
		if (coder[0] < 1 << 24) {
			coder[0] <<= 8;
			coder[1] = (coder[1] << 8 | (stream[(int) coder[2]++] & 0xff)) & 0xFFFFFFFFL;
		}
	}

	private static void assertHuffmanRoundTrip(byte[] bytes) {
		byte[] packed = WasmHuffmanDataPack.compress(bytes);
		assertThat(decodeHuffman(packed)).isEqualTo(bytes);
	}

	// The packed stream decoded by the format's definition (RFC 1951 sections 3.2.2 and
	// 3.2.5): header lengths and tables, then canonical codes MSB-first, extra bits
	// LSB-first.
	private static byte[] decodeHuffman(byte[] packed) {
		final int litSyms = 286;
		final int distSyms = 31;
		final int lenCodes = 29;
		final int lbOff = litSyms + distSyms;
		final int leOff = lbOff + lenCodes;
		final int dbLo = leOff + lenCodes;
		final int dbHi = dbLo + distSyms;
		final int deOff = dbHi + distSyms;
		final int bitOff = deOff + distSyms;
		Map<Integer, Integer> lit = decodeMap(packed, 0, litSyms);
		Map<Integer, Integer> dist = decodeMap(packed, litSyms, distSyms);
		int pos = bitOff;
		int bit = 0;
		byte[] out = new byte[Math.max(16, packed.length * 4)];
		int n = 0;
		while (true) {
			int[] s = readSymbol(packed, pos, bit, lit);
			int sym = s[0];
			bit += s[1];
			while (bit >= 8) {
				bit -= 8;
				pos++;
			}
			if (sym < 256) {
				if (n == out.length) {
					out = Arrays.copyOf(out, out.length * 2);
				}
				out[n++] = (byte) sym;
				continue;
			}
			if (sym == 256) {
				return Arrays.copyOf(out, n);
			}
			int lc = sym - 257;
			int len = (packed[lbOff + lc] & 0xff) + 3;
			len += readExtra(packed, pos, bit, packed[leOff + lc] & 0xff);
			bit += packed[leOff + lc] & 0xff;
			while (bit >= 8) {
				bit -= 8;
				pos++;
			}
			int[] d = readSymbol(packed, pos, bit, dist);
			int dsym = d[0];
			bit += d[1];
			while (bit >= 8) {
				bit -= 8;
				pos++;
			}
			int dbase = (packed[dbLo + dsym] & 0xff) | (packed[dbHi + dsym] & 0xff) << 8;
			int distance = dbase + readExtra(packed, pos, bit, packed[deOff + dsym] & 0xff);
			bit += packed[deOff + dsym] & 0xff;
			while (bit >= 8) {
				bit -= 8;
				pos++;
			}
			for (int k = 0; k < len; k++) {
				if (n == out.length) {
					out = Arrays.copyOf(out, out.length * 2);
				}
				out[n] = out[n - distance];
				n++;
			}
		}
	}

	private static Map<Integer, Integer> decodeMap(byte[] packed, int from, int count) {
		byte[] lengths = Arrays.copyOfRange(packed, from, from + count);
		int[] codes = WasmHuffmanDataPack.canonicalCodes(lengths);
		Map<Integer, Integer> map = new HashMap<>();
		for (int s = 0; s < count; s++) {
			int len = lengths[s] & 0xff;
			if (len > 0) {
				map.put(len << 16 | codes[s], s);
			}
		}
		return map;
	}

	// {symbol, code length}
	private static int[] readSymbol(byte[] packed, int pos, int bit, Map<Integer, Integer> map) {
		int code = 0;
		for (int len = 1; len <= 15; len++) {
			code = code << 1 | readBit(packed, pos, bit + len - 1);
			Integer sym = map.get(len << 16 | code);
			if (sym != null) {
				return new int[] { sym, len };
			}
		}
		throw new IllegalStateException("no symbol");
	}

	private static int readBit(byte[] packed, int pos, int bit) {
		return (packed[pos + bit / 8] >>> (7 - bit % 8)) & 1;
	}

	private static int readExtra(byte[] packed, int pos, int bit, int nbits) {
		int value = 0;
		for (int i = 0; i < nbits; i++) {
			value |= readBit(packed, pos, bit + i) << i;
		}
		return value;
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
