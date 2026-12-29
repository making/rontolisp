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
	@ValueSource(strings = { "lz4", "huffman", "size" })
	void theStartFunctionWritesTheMemoryBackAndThePassiveSegmentsAreRenumbered(String mode) throws Exception {
		String line = "(defun f (x) (* x 2)) ";
		byte[] text = line.repeat(1200).getBytes(StandardCharsets.US_ASCII);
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
			assertThat(new String(UnpackedData.of(packed), StandardCharsets.ISO_8859_1)).contains(line.repeat(1000));
		}
		// What a function reads once the start function ran: the same hash of the span.
		assertThat(invoke(packed)).isEqualTo(invoke(module)).isNotEmpty();
		// Less to gain than the decoder costs: the module as it was.
		byte[] small = module(List.of(active(NOISE_AT, noise), passive(new byte[0])));
		assertThat(pack(small, mode)).isSameAs(small);
		// A line more at a time, the first pack saves the least one is made for: what a
		// module is larger by once its data shrinks to under it.
		int lines = 0;
		do {
			byte[] grown = line.repeat(++lines).getBytes(StandardCharsets.US_ASCII);
			small = module(List.of(active(TEXT_AT, grown), passive(new byte[0]), passive(new byte[0])));
			packed = pack(small, mode);
		}
		while (packed == small && lines < 100);
		assertThat(small.length - packed.length).isBetween(256, 256 + line.length());
	}

	@Test
	void theSizeLevelsPickTheSmallerOfTheTwoRaw() throws Exception {
		// Repeated text: LZ4's decoder is the smaller and both streams are tiny, so LZ4
		// wins.
		byte[] text = "(defun f (x) (* x 2)) ".repeat(1200).getBytes(StandardCharsets.US_ASCII);
		byte[] noise = new byte[END - NOISE_AT];
		new Random(7).nextBytes(noise);
		byte[] repeated = module(List.of(active(TEXT_AT, text), active(NOISE_AT, noise),
				passive("a".getBytes(StandardCharsets.US_ASCII)), passive("b".getBytes(StandardCharsets.US_ASCII))));
		byte[] lz4 = WasmDataPack.pack(repeated);
		assertThat(lz4.length).isLessThan(WasmHuffmanDataPack.pack(repeated).length);
		assertThat(WasmDataPack.pack(repeated, true)).isEqualTo(lz4);
		// Random bytes over eight symbols: no match for LZ4, about three bits a byte in
		// codes, which win by more than their decoder costs. Then eight symbols in no
		// order and eight others, four times: a block of codes for each, so no larger.
		byte[] skew = new byte[END - TEXT_AT];
		byte[] shift = new byte[END - TEXT_AT];
		Random random = new Random(11);
		for (int i = 0; i < skew.length; i++) {
			skew[i] = (byte) random.nextInt(8);
			shift[i] = (byte) (random.nextInt(8) + 60 * (4 * i / shift.length));
		}
		int[] sizes = new int[2];
		for (byte[] bytes : List.of(skew, shift)) {
			byte[] module = module(List.of(active(TEXT_AT, bytes), passive("a".getBytes(StandardCharsets.US_ASCII)),
					passive("b".getBytes(StandardCharsets.US_ASCII))));
			byte[] huffman = WasmHuffmanDataPack.pack(module);
			assertThat(huffman.length).isLessThan(WasmDataPack.pack(module).length);
			byte[] chosen = WasmDataPack.pack(module, true);
			assertThat(chosen).isEqualTo(huffman);
			validate(chosen);
			assertThat(invoke(chosen)).isEqualTo(invoke(module)).isNotEmpty();
			// The default level keeps LZ4.
			assertThat(WasmDataPack.pack(module, false)).isEqualTo(WasmDataPack.pack(module));
			sizes[bytes == skew ? 0 : 1] = huffman.length;
		}
		assertThat(sizes[1]).isLessThan(sizes[0] + 1024);
	}

	@Test
	void huffmanRoundTripsEveryBoundary() {
		// A value's slot holds it, in every octave up to the farthest distance.
		for (int value = 0; value < HuffmanPackFormat.MAX_DISTANCE; value += 1 + value / 7) {
			int slot = HuffmanPackFormat.slot(value);
			assertThat(value - HuffmanPackFormat.slotBase(slot)).isBetween(0,
					(1 << HuffmanPackFormat.slotBits(slot)) - 1);
		}
		assertThat(HuffmanPackFormat.slot(HuffmanPackFormat.MAX_MATCH - 2))
			.isEqualTo(HuffmanPackFormat.LENGTH_SLOTS - 1);
		assertThat(HuffmanPackFormat.distanceSlots(1 << 30)).isEqualTo(96);
		// Nothing in front of the bytes kept as they are, and bytes no code makes fewer:
		// no stream.
		assertThat(HuffmanPackEncoder.compress(new byte[HuffmanPackFormat.TAIL])).isNull();
		Random random = new Random(13);
		byte[] noise = new byte[4096];
		random.nextBytes(noise);
		assertThat(HuffmanPackEncoder.compress(noise)).isNull();
		// One distinct byte: matches at the distance one overlapping themselves, the
		// longest length, the distance before again.
		byte[] run = new byte[5000];
		Arrays.fill(run, (byte) 0x41);
		int[] seen = huffmanRoundTrip(run);
		assertThat(seen[SEEN_LONGEST]).isEqualTo(HuffmanPackFormat.MAX_MATCH);
		assertThat(seen[SEEN_KIND + 1]).isPositive();
		// Every literal value, then a short repeating pattern.
		byte[] mixed = new byte[512 + 4500];
		for (int i = 0; i < 512; i++) {
			mixed[i] = (byte) i;
		}
		byte[] pattern = "abcabcabd".repeat(500).getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(pattern, 0, mixed, 512, pattern.length);
		huffmanRoundTrip(mixed);
		// Pieces of what stands a few fixed distances back, a new byte between them:
		// every kind of match, a distance kept at each place.
		byte[] kept = new byte[60_000];
		random.nextBytes(kept);
		int[] back = { 1000, 2000, 3000, 5000, 7000 };
		for (int i = 8000; i < kept.length;) {
			int distance = back[random.nextInt(back.length)];
			int length = 3 + random.nextInt(8);
			for (int k = 0; k < length && i < kept.length; k++, i++) {
				kept[i] = kept[i - distance];
			}
			i++;
		}
		seen = huffmanRoundTrip(kept);
		for (int kind = 0; kind <= HuffmanPackFormat.REPEATS; kind++) {
			assertThat(seen[SEEN_KIND + kind]).as("matches of kind %d", kind).isPositive();
		}
		// Matches at every distance up to past 2^18, of every length: each slot, in
		// blocks of codes of their own.
		byte[] far = new byte[400_000];
		byte[] seed = new byte[2000];
		random.nextBytes(seed);
		System.arraycopy(seed, 0, far, 0, seed.length);
		for (int i = seed.length; i < far.length;) {
			int distance = 1 + (int) (i * Math.pow(random.nextDouble(), 3));
			int length = 3 + random.nextInt(random.nextInt(8) == 0 ? 700 : 40);
			for (int k = 0; k < length && i < far.length; k++, i++) {
				far[i] = far[i - distance];
			}
		}
		seen = huffmanRoundTrip(far);
		assertThat(seen[SEEN_FARTHEST]).isGreaterThan(1 << 18);
		assertThat(seen[SEEN_BLOCKS]).isGreaterThan(1);
		// Bytes that compress, then some whose codes are longer than they are: the
		// blocks end in front of those, which stand as they are.
		byte[] tail = new byte[30_000];
		for (int i = 0; i < tail.length; i++) {
			tail[i] = (byte) random.nextInt(4);
		}
		for (int i = 0; i < 200; i++) {
			tail[tail.length - 200 + i] = (byte) (50 + i);
		}
		HuffmanPackEncoder.Packed cut = HuffmanPackEncoder.compress(tail);
		assertThat(cut).isNotNull();
		assertThat(cut.tail()).isGreaterThan(HuffmanPackFormat.TAIL).isLessThan(400);
		huffmanRoundTrip(tail);
	}

	@Test
	void huffmanLengthsStayWithinTheLimitAndFormACompleteCode() {
		assertThat(HuffmanPackEncoder.codeLengths(new int[8], 15)).containsOnly(0).hasSize(8);
		assertThat(HuffmanPackEncoder.codeLengths(new int[] { 0, 7, 0 }, 15)).containsExactly(0, 1, 0);
		// Where no limit binds, the lengths of the tree over the frequencies; where one
		// does, the least total under it.
		assertThat(HuffmanPackEncoder.codeLengths(new int[] { 1, 1, 2, 4 }, 15)).containsExactly(3, 3, 2, 1);
		assertThat(HuffmanPackEncoder.codeLengths(new int[] { 1, 1, 2, 4 }, 2)).containsExactly(2, 2, 2, 2);
		assertThat(HuffmanPackEncoder.codeLengths(new int[] { 1, 1, 2, 4, 8 }, 3)).containsExactly(3, 3, 3, 3, 1);
		// A skew deep enough to pass the limit: a complete code within it.
		int[] skewed = new int[18];
		skewed[0] = 1;
		skewed[1] = 1;
		for (int i = 2; i < skewed.length; i++) {
			skewed[i] = skewed[i - 1] * 2;
		}
		for (int limit : new int[] { 5, 11, 15 }) {
			int[] lengths = HuffmanPackEncoder.codeLengths(skewed, limit);
			int kraft = 0;
			for (int length : lengths) {
				assertThat(length).isBetween(1, limit);
				kraft += 1 << (limit - length);
			}
			assertThat(kraft).as("Kraft equality at %d bits", limit).isEqualTo(1 << limit);
		}
		// RFC 1951 section 3.2.2's canonical assignment, by hand: lengths 0, 1, 2, 3, 3.
		assertThat(HuffmanPackFormat.canonicalCodes(new int[] { 0, 1, 2, 3, 3 })).containsExactly(0, 0, 2, 6, 7);
	}

	@Test
	void theSearchFindsTheMatchesThatPay() {
		// Greedy takes a short match where starting one byte later matches longer.
		byte[] bytes = "bdecbcecdbbbdedabdacfbbdecbcab".repeat(20).getBytes(StandardCharsets.US_ASCII);
		assertThat(WasmDataPack.compress(bytes)).hasSize(35);
		// Looking one byte ahead finds 29 bytes: the literals two matches save in front
		// of a third are seen from the end.
		assertThat(WasmDataPack.compress("bcbcccacbccacbcbbcbcbbbcabbbcbbc".getBytes(StandardCharsets.US_ASCII)))
			.hasSize(26);
		assertThat(java.util.Objects.requireNonNull(HuffmanPackEncoder.compress(bytes)).stream()).hasSize(47);
		huffmanRoundTrip(bytes);
		// Rising numbers of three characters, two of them mostly the number before's: two
		// bytes at a distance told in full pay, as the distance is then kept. A few bytes
		// in front of it changed leave the stream its size.
		Random random = new Random(1);
		byte[] table = new byte[3 * 3000 + HuffmanPackFormat.TAIL];
		for (int i = 0, number = 0; i < 3000; i++) {
			number += 1 + random.nextInt(4);
			for (int k = 0; k < 3; k++) {
				table[3 * i + k] = (byte) (0x30 + (number >> 12 - 6 * k & 63));
			}
		}
		int size = java.util.Objects.requireNonNull(HuffmanPackEncoder.compress(table)).stream().length;
		assertThat(size).isLessThan(3300);
		for (int turn = 0; turn < 3; turn++) {
			byte[] changed = table.clone();
			for (int k = 0; k < 4; k++) {
				changed[random.nextInt(400)] = (byte) random.nextInt(256);
			}
			assertThat(java.util.Objects.requireNonNull(HuffmanPackEncoder.compress(changed)).stream().length)
				.isBetween(size - 32, size + 32);
		}
		huffmanRoundTrip(table);
		// Eight parts of random bytes, each over 32 values of its own: five bits a byte
		// and a header each, whatever byte a part begins at.
		for (int first = 1280; first <= 1280 + 64; first += 16) {
			byte[] parts = new byte[8 * 1280 + 64 + HuffmanPackFormat.TAIL];
			for (int i = 0; i < parts.length; i++) {
				int part = Math.min(7, Math.max(0, i - first + 1280) / 1280);
				parts[i] = (byte) (random.nextInt(32) + 32 * part);
			}
			assertThat(java.util.Objects.requireNonNull(HuffmanPackEncoder.compress(parts)).stream().length)
				.as("the first part of %d bytes", first)
				.isLessThan(6680);
		}
		// Records that begin with one of 16 heads and end with one of 64 ends: the last
		// record of a head matches it no shorter than the one of the end does, but only
		// that one's distance is used again.
		byte[] ends = new byte[64 * 12];
		random.nextBytes(ends);
		byte[] records = new byte[1000 * 12 + HuffmanPackFormat.TAIL];
		for (int i = 0; i < records.length - HuffmanPackFormat.TAIL; i += 12) {
			int end = random.nextInt(64);
			System.arraycopy(ends, 12 * (end % 16), records, i, 3);
			records[i + 3] = (byte) random.nextInt(256);
			System.arraycopy(ends, 12 * end + 4, records, i + 4, 8);
		}
		assertThat(java.util.Objects.requireNonNull(HuffmanPackEncoder.compress(records)).stream().length)
			.isLessThan(3700);
		huffmanRoundTrip(records);
	}

	private static byte[] pack(byte[] module, String mode) {
		return switch (mode) {
			case "lz4" -> WasmDataPack.pack(module);
			case "huffman" -> WasmHuffmanDataPack.pack(module);
			default -> WasmDataPack.pack(module, true);
		};
	}

	private static final int SEEN_KIND = 0;

	private static final int SEEN_LONGEST = SEEN_KIND + 1 + HuffmanPackFormat.REPEATS;

	private static final int SEEN_FARTHEST = SEEN_LONGEST + 1;

	private static final int SEEN_BLOCKS = SEEN_FARTHEST + 1;

	// What the decoding saw: the matches of each kind, the longest, the farthest, the
	// blocks.
	private static int[] huffmanRoundTrip(byte[] bytes) {
		HuffmanPackEncoder.Packed packed = HuffmanPackEncoder.compress(bytes);
		assertThat(packed).isNotNull();
		// The same stream whatever the threads that share the work.
		for (int threads : new int[] { 1, 3, 7 }) {
			HuffmanPackEncoder.Packed same = HuffmanPackEncoder.compress(bytes, threads);
			assertThat(same).isNotNull();
			assertThat(same.stream()).as("%d threads", threads).isEqualTo(packed.stream());
			assertThat(same.tail()).isEqualTo(packed.tail());
		}
		assertThat(packed.stream().length).isLessThan(bytes.length);
		assertThat(packed.tail()).isGreaterThanOrEqualTo(HuffmanPackFormat.TAIL);
		int[] seen = new int[SEEN_BLOCKS + 1];
		assertThat(decodeHuffman(packed, bytes.length, seen)).isEqualTo(bytes);
		return seen;
	}

	// The image decoded where it stands, by the format's definition. The stream lies at
	// the end of the image's bytes, whose last `tail` it holds as they are; the blocks
	// in front are read from each byte's low end, eight bytes at a time behind the 56
	// to 63 bits held, while the image is written from its start. A block: sixteen
	// lengths of three bits, the first code's; the lengths of the main code and of the
	// distance code as its symbols (0 to 12 a length, 13 and 14 runs of zeros of 3 and
	// 11 and up by three and seven plain bits, 15 the length before 3 to 6 times by two
	// bits); then the tokens: a literal, 256 the end, or a length slot of a match whose
	// distance is told in full or is one of the four used last. Codes are RFC 1951's
	// canonical ones, read from their first bit; plain bits are an integer, low first.
	private static byte[] decodeHuffman(HuffmanPackEncoder.Packed packed, int length, int[] seen) {
		final int mainSymbols = 257 + 5 * 32;
		assertThat(HuffmanPackFormat.MAIN_SYMBOLS).isEqualTo(mainSymbols);
		int distances = HuffmanPackFormat.distanceSlots(length);
		byte[] memory = new byte[length];
		int source = length - packed.stream().length;
		System.arraycopy(packed.stream(), 0, memory, source, packed.stream().length);
		int end = length - packed.tail();
		int at = 0;
		while (at < end) {
			seen[SEEN_BLOCKS]++;
			// {the bits held, how many, the place read}
			long[] bits = { 0, 0, source };
			refill(memory, bits);
			int[] first = new int[16];
			for (int i = 0; i < first.length; i++) {
				first[i] = plain(bits, 3);
			}
			Map<Integer, Integer> pre = code(first);
			int[] lengths = new int[mainSymbols + distances];
			for (int i = 0; i < lengths.length;) {
				refill(memory, bits);
				int symbol = symbol(bits, pre);
				int count = 1;
				int value = symbol;
				if (symbol == 13) {
					count = 3 + plain(bits, 3);
					value = 0;
				}
				else if (symbol == 14) {
					count = 11 + plain(bits, 7);
					value = 0;
				}
				else if (symbol == 15) {
					count = 3 + plain(bits, 2);
					value = lengths[i - 1];
				}
				for (; count > 0; count--) {
					lengths[i++] = value;
				}
			}
			Map<Integer, Integer> main = code(Arrays.copyOf(lengths, mainSymbols));
			Map<Integer, Integer> distance = code(Arrays.copyOfRange(lengths, mainSymbols, lengths.length));
			int[] kept = new int[4];
			while (true) {
				refill(memory, bits);
				int symbol = symbol(bits, main);
				if (symbol < 256) {
					memory[at++] = (byte) symbol;
					continue;
				}
				if (symbol == 256) {
					break;
				}
				int kind = (symbol - 257) / 32;
				int count = 2 + slotValue(bits, (symbol - 257) % 32);
				int place = kind == 0 ? kept.length - 1 : kind - 1;
				int from = kind == 0 ? 1 + slotValue(bits, symbol(bits, distance)) : kept[place];
				for (int i = place; i > 0; i--) {
					kept[i] = kept[i - 1];
				}
				kept[0] = from;
				seen[SEEN_KIND + kind]++;
				seen[SEEN_LONGEST] = Math.max(seen[SEEN_LONGEST], count);
				seen[SEEN_FARTHEST] = Math.max(seen[SEEN_FARTHEST], from);
				assertThat(from).isBetween(1, at);
				for (; count > 0; count--, at++) {
					memory[at] = memory[at - from];
				}
			}
			// the next block starts at the byte behind the bits read
			source = (int) (bits[2] - bits[1] / 8);
		}
		assertThat(at).isEqualTo(end);
		return memory;
	}

	// Eight bytes read behind the bits held, as many kept as make 56 to 63 bits.
	private static void refill(byte[] memory, long[] bits) {
		int from = (int) bits[2];
		assertThat(from + 8).as("a read past the image").isLessThanOrEqualTo(memory.length);
		long eight = 0;
		for (int i = 7; i >= 0; i--) {
			eight = eight << 8 | (memory[from + i] & 0xff);
		}
		bits[0] |= eight << bits[1];
		bits[2] += (63 - bits[1]) >> 3;
		bits[1] |= 56;
	}

	private static int plain(long[] bits, int count) {
		int value = (int) (bits[0] & ((1L << count) - 1));
		bits[0] >>>= count;
		bits[1] -= count;
		assertThat(bits[1]).as("bits held").isNotNegative();
		return value;
	}

	// The symbol whose code the next bits are, the code's first bit first.
	private static int symbol(long[] bits, Map<Integer, Integer> code) {
		int read = 0;
		for (int length = 1; length <= 11; length++) {
			read = read << 1 | plain(bits, 1);
			Integer symbol = code.get(length << 16 | read);
			if (symbol != null) {
				return symbol;
			}
		}
		throw new IllegalStateException("no symbol");
	}

	// A slot under 8 is its value; a later one has (slot >> 2) - 1 plain bits behind
	// (4 | slot & 3) shifted by as many.
	private static int slotValue(long[] bits, int slot) {
		if (slot < 8) {
			return slot;
		}
		int count = (slot >> 2) - 1;
		return ((4 | (slot & 3)) << count) + plain(bits, count);
	}

	private static Map<Integer, Integer> code(int[] lengths) {
		int[] codes = HuffmanPackFormat.canonicalCodes(lengths);
		Map<Integer, Integer> map = new HashMap<>();
		for (int s = 0; s < lengths.length; s++) {
			if (lengths[s] > 0) {
				map.put(lengths[s] << 16 | codes[s], s);
			}
		}
		return map;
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
