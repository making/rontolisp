package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A module's initial linear memory, compressed: its active data segments become one
 * passive segment of LZ77 sequences that a function the start function runs first writes
 * back where the segments stood.
 * <p>
 * The image is every active segment applied in order over the span they cover; a gap
 * between them is zeros, which the memory held before anyway. The sequences are LZ4's: a
 * token of a literal count and a match length (each 15 meaning more bytes follow, 255 a
 * byte while they last), the literals, a two-byte little-endian distance, the match four
 * bytes or longer; the last sequence has no match. The decoder reads the segment as a GC
 * byte array ({@code array.new_data}), so it needs no room in linear memory, writes a
 * literal a byte at a time and a match with {@code memory.copy}, doubling the copied span
 * while a match overlaps itself.
 * <p>
 * The active segments inside the span are dropped and the passive ones keep their order,
 * compacted to the front with every data index a body names renumbered, the packed
 * segment last; no empty placeholder segment is left. A module whose memory the decoder
 * would make smaller by less than {@link #MIN_SAVING} bytes comes back as it was. It runs
 * last, over a finished module.
 */
public final class WasmDataPack {

	/** The least a pack must save to be worth its decoder and the start-up it costs. */
	public static final int MIN_SAVING = DataPackSegments.MIN_SAVING;

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_START = 8;

	private static final int SEC_DATA_COUNT = 12;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int MIN_MATCH = 4;

	private static final int WINDOW = 65535;

	private static final int MAX_CHAIN = 32;

	/** The places a lazy search walks per position. */
	private static final int LAZY_CHAIN = 256;

	private WasmDataPack() {
	}

	/**
	 * Packs the module's active data segments where that pays.
	 * @param module a finished core module
	 * @return the packed module, or the input itself
	 */
	public static byte[] pack(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable Section dataSec = WasmSections.find(sections, SEC_DATA);
		if (typeSec == null || functionSec == null || codeSec == null || dataSec == null) {
			return module;
		}
		List<DataPackSegments.Segment> segments = DataPackSegments.parseData(dataSec.payload());
		if (segments == null) {
			return module;
		}
		int[] span = DataPackSegments.cluster(segments);
		if (span == null) {
			return module;
		}
		int lo = span[0];
		int hi = span[1];
		byte[] image = new byte[hi - lo];
		for (DataPackSegments.Segment s : segments) {
			if (DataPackSegments.inside(s, lo, hi)) {
				System.arraycopy(s.bytes(), 0, image, s.offset() - lo, s.bytes().length);
			}
		}
		byte[] packed = compress(image);

		// The passive segments keep their order, compacted to the front: the packed one
		// follows the kept active segments at the end. Every data index a body names is
		// renumbered with them.
		List<byte[]> kept = new ArrayList<>();
		int[] remap = new int[segments.size()];
		Arrays.fill(remap, -1);
		for (int i = 0; i < segments.size(); i++) {
			DataPackSegments.Segment s = segments.get(i);
			if (!s.active()) {
				remap[i] = kept.size();
				kept.add(DataPackSegments.passive(s.bytes()));
			}
		}
		for (DataPackSegments.Segment s : segments) {
			if (s.active() && !DataPackSegments.inside(s, lo, hi)) {
				kept.add(DataPackSegments.active(s));
			}
		}
		int blob = kept.size();
		kept.add(DataPackSegments.passive(packed));
		ByteArrayOutputStream data = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(data, kept.size());
		for (byte[] k : kept) {
			WasmSections.writeRaw(data, k);
		}

		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> addedTypes = new ArrayList<>();
		int voidType = -1;
		int bytesType = -1;
		for (int t = 0; t < types.count(); t++) {
			TypeDef def = types.types().get(t);
			if (voidType < 0 && def instanceof FuncType f && f.params().isEmpty() && f.results().isEmpty()) {
				voidType = t;
			}
			if (bytesType < 0 && def instanceof ArrayType a && a.elem().storage().code() == 0x78) {
				bytesType = t;
			}
		}
		if (voidType < 0) {
			voidType = types.count() + addedTypes.size();
			addedTypes.add(new byte[] { 0x60, 0x00, 0x00 });
		}
		if (bytesType < 0) {
			bytesType = types.count() + addedTypes.size();
			addedTypes.add(new byte[] { 0x5E, 0x78, 0x01 });
		}
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		int imported = WasmSections.importedFunctionCount(module);
		int decoder = imported + defTypes.length;
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		int start = startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });
		byte[] body = decoderBody(bytesType, blob, packed.length, lo, start);

		int before = dataSec.payload().length;
		int after = data.size() + body.length + 8 + addedTypes.stream().mapToInt(b -> b.length).sum();
		if (before - after < MIN_SAVING) {
			return module;
		}

		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + 1);
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		WasmSections.writeU(functions, voidType);
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		WasmSections.writeU(code, entries.size() + 1);
		for (byte[] entry : entries) {
			byte @Nullable [] rewritten = DataPackSegments.remapData(entry, remap);
			if (rewritten == null) {
				return module;
			}
			byte[] out = rewritten;
			WasmSections.writeU(code, out.length);
			WasmSections.writeRaw(code, out);
		}
		WasmSections.writeU(code, body.length);
		WasmSections.writeRaw(code, body);
		ByteArrayOutputStream startPayload = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(startPayload, decoder);
		ByteArrayOutputStream dataCount = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(dataCount, kept.size());

		List<Section> rebuilt = new ArrayList<>();
		boolean startWritten = false;
		boolean countWritten = false;
		for (Section s : sections) {
			int id = s.id();
			// The sections that follow the start section's slot, in the order the
			// binary format fixes: element (9), data count (12), code (10), data (11).
			if (!startWritten && (id == 9 || id == SEC_DATA_COUNT || id == SEC_CODE || id == SEC_DATA)) {
				rebuilt.add(new Section(SEC_START, startPayload.toByteArray()));
				startWritten = true;
			}
			if (!countWritten && (id == SEC_CODE || id == SEC_DATA)) {
				rebuilt.add(new Section(SEC_DATA_COUNT, dataCount.toByteArray()));
				countWritten = true;
			}
			switch (id) {
				case SEC_TYPE -> rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), addedTypes)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_START, SEC_DATA_COUNT -> {
					// Rewritten in their place above.
				}
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				case SEC_DATA -> rebuilt.add(new Section(SEC_DATA, data.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * Packs the module's active data segments at the size levels: the Huffman-coded
	 * alternative of {@code WasmHuffmanDataPack} and the range-coded one of
	 * {@code WasmRangeDataPack} are built too and the smallest raw module of the three is
	 * returned, the earlier of these on a tie. Their decoders are larger and take longer,
	 * so a small module whose LZ4 stream is already small keeps LZ4.
	 * @param module a finished core module
	 * @param smallest {@code true} where the module's bytes are what is asked for,
	 * whatever its decoder's time; every other compile packs as {@link #pack(byte[])}
	 * does
	 * @return the packed module, or the input itself
	 */
	public static byte[] pack(byte[] module, boolean smallest) {
		if (!smallest) {
			return pack(module);
		}
		byte[] best = pack(module);
		for (byte[] other : List.of(WasmHuffmanDataPack.pack(module), WasmRangeDataPack.pack(module))) {
			if (other.length < best.length) {
				best = other;
			}
		}
		return best;
	}

	/**
	 * The LZ77 sequences of {@code in}: the smaller of the greedy search over
	 * {@link #MAX_CHAIN} places and a lazy search over {@link #LAZY_CHAIN} that takes a
	 * literal where the next byte starts a match more than one byte longer. The decoder
	 * is the same either way.
	 * @param in the bytes
	 * @return their sequences
	 */
	static byte[] compress(byte[] in) {
		byte[] greedy = compress(in, MAX_CHAIN, false);
		byte[] lazy = compress(in, LAZY_CHAIN, true);
		return lazy.length < greedy.length ? lazy : greedy;
	}

	private static byte[] compress(byte[] in, int maxChain, boolean lazy) {
		int n = in.length;
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int[] head = new int[1 << 16];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		int anchor = 0;
		int i = 0;
		while (i + MIN_MATCH <= n) {
			int h = hash(in, i);
			int best = 0;
			int bestAt = -1;
			int candidate = head[h];
			for (int chain = 0; candidate >= 0 && i - candidate <= WINDOW && chain < maxChain; chain++) {
				int len = 0;
				while (i + len < n && in[candidate + len] == in[i + len]) {
					len++;
				}
				if (len > best) {
					best = len;
					bestAt = candidate;
				}
				candidate = prev[candidate];
			}
			if (lazy && best >= MIN_MATCH && i + 1 + MIN_MATCH <= n) {
				int bestNext = 0;
				int candidateNext = head[hash(in, i + 1)];
				for (int chain = 0; candidateNext >= 0 && i + 1 - candidateNext <= WINDOW
						&& chain < maxChain; chain++) {
					int len = 0;
					while (i + 1 + len < n && in[candidateNext + len] == in[i + 1 + len]) {
						len++;
					}
					if (len > bestNext) {
						bestNext = len;
					}
					candidateNext = prev[candidateNext];
				}
				if (bestNext > best + 1) {
					prev[i] = head[h];
					head[h] = i;
					i++;
					continue;
				}
			}
			prev[i] = head[h];
			head[h] = i;
			if (best < MIN_MATCH) {
				i++;
				continue;
			}
			sequence(out, in, anchor, i - anchor, i - bestAt, best);
			for (int k = i + 1; k < i + best && k + MIN_MATCH <= n; k++) {
				int hk = hash(in, k);
				prev[k] = head[hk];
				head[hk] = k;
			}
			i += best;
			anchor = i;
		}
		sequence(out, in, anchor, n - anchor, 0, 0);
		return out.toByteArray();
	}

	private static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16 | (in[i + 3] & 0xff) << 24;
		return (v * -1640531535) >>> 16;
	}

	// token, literal count's extension, literals, then (for a match) distance and the
	// match length's extension.
	private static void sequence(ByteArrayOutputStream out, byte[] in, int from, int literals, int distance,
			int match) {
		int m = match == 0 ? 0 : match - MIN_MATCH;
		out.write((Math.min(literals, 15) << 4) | Math.min(m, 15));
		if (literals >= 15) {
			extension(out, literals - 15);
		}
		out.write(in, from, literals);
		if (match == 0) {
			return;
		}
		out.write(distance & 0xff);
		out.write(distance >>> 8);
		if (m >= 15) {
			extension(out, m - 15);
		}
	}

	private static void extension(ByteArrayOutputStream out, int rest) {
		while (rest >= 255) {
			out.write(255);
			rest -= 255;
		}
		out.write(rest);
	}

	/**
	 * The decoder: the packed segment as a byte array, then each sequence's literals a
	 * byte at a time and its match by {@code memory.copy}, and last the start function
	 * the module had.
	 */
	private static byte[] decoderBody(int bytesType, int segment, int length, int base, int start) {
		final int src = 0;
		final int dst = 1;
		final int tok = 2;
		final int len = 3;
		final int dist = 4;
		final int x = 5;
		final int n = 6;
		final int arr = 7;
		ByteArrayOutputStream b = new UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(b);
		w.writeUnsignedLeb128(2); // two runs of locals
		w.writeUnsignedLeb128(7);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.write(0x63); // (ref null $bytes): a concrete index, never an abstract shorthand
		w.writeSignedLeb128(bytesType);
		i32(w, 0);
		i32(w, length);
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_NEW_DATA);
		w.writeUnsignedLeb128(bytesType);
		w.writeUnsignedLeb128(segment);
		set(w, arr);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.DATA_DROP);
		w.writeUnsignedLeb128(segment);
		i32(w, base);
		set(w, dst);
		w.write(Instruction.BLOCK, 0x40); // $done
		w.write(Instruction.LOOP, 0x40); // $sequence
		// tok = a[src++]; len = tok >> 4 (+ its extension)
		readByte(w, arr, src, bytesType);
		set(w, tok);
		get(w, tok);
		i32(w, 4);
		w.write(Instruction.I32_SHR_U);
		set(w, len);
		extension(w, arr, src, len, x, bytesType);
		// the literals, a byte at a time
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, len);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(1);
		get(w, dst);
		readByte(w, arr, src, bytesType);
		w.write(Instruction.I32_STORE8);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(0);
		add(w, dst, 1);
		add(w, len, -1);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// the last sequence has no match
		get(w, src);
		i32(w, length);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(1);
		// dist = a[src] | a[src + 1] << 8
		readByte(w, arr, src, bytesType);
		readByte(w, arr, src, bytesType);
		i32(w, 8);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		set(w, dist);
		// len = (tok & 15) (+ its extension) + 4
		get(w, tok);
		i32(w, 15);
		w.write(Instruction.I32_AND);
		set(w, len);
		extension(w, arr, src, len, x, bytesType);
		add(w, len, MIN_MATCH);
		// the match: min(dist, len) bytes from dist back, the span doubling while the
		// match overlaps itself
		w.write(Instruction.LOOP, 0x40);
		get(w, dist);
		get(w, len);
		get(w, dist);
		get(w, len);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		set(w, n);
		get(w, dst);
		get(w, dst);
		get(w, dist);
		w.write(Instruction.I32_SUB);
		get(w, n);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00);
		w.write(0x00);
		get(w, dst);
		get(w, n);
		w.write(Instruction.I32_ADD);
		set(w, dst);
		get(w, len);
		get(w, n);
		w.write(Instruction.I32_SUB);
		set(w, len);
		get(w, dist);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		set(w, dist);
		get(w, len);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.END);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(0); // $sequence
		w.write(Instruction.END);
		w.write(Instruction.END);
		if (start >= 0) {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(start);
		}
		w.write(Instruction.END);
		return b.toByteArray();
	}

	// a[src++]
	private static void readByte(WasmWriter w, int arr, int src, int bytesType) {
		get(w, arr);
		get(w, src);
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(bytesType);
		add(w, src, 1);
	}

	// A count of 15 goes on: each following byte adds itself, while it is 255.
	private static void extension(WasmWriter w, int arr, int src, int len, int x, int bytesType) {
		get(w, len);
		i32(w, 15);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.LOOP, 0x40);
		readByte(w, arr, src, bytesType);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(x);
		get(w, len);
		w.write(Instruction.I32_ADD);
		set(w, len);
		get(w, x);
		i32(w, 255);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	private static void add(WasmWriter w, int local, int delta) {
		get(w, local);
		i32(w, delta);
		w.write(Instruction.I32_ADD);
		set(w, local);
	}

	private static void get(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void set(WasmWriter w, int local) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

}
