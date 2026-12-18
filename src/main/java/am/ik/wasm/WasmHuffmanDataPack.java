package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.PriorityQueue;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;

/**
 * A module's initial linear memory packed as LZ77 tokens with static canonical Huffman
 * codes, decoding in wasm: the {@code WasmDataPack} alternative the size level picks when
 * its module is the smaller of the two.
 * <p>
 * The packed stream is a header of the 286 literal/length and 31 distance code lengths,
 * then the length and distance base values and extra-bit counts (468 bytes), followed by
 * a bit stream of symbols. Codes are canonical and read most significant bit first, extra
 * bits least significant bit first (RFC 1951 section 3.2.2); the length and distance
 * ranges are RFC 1951 section 3.2.5's, with a 31st distance code (32,769 to 65,536)
 * covering the whole 65,535-byte window. The wasm decoder builds a direct 15-bit lookup
 * table per tree at start-up in an {@code i32} GC array and decodes a symbol with one
 * lookup.
 * <p>
 * The segment layout, the span packed and its renumbering are {@link DataPackSegments}'s.
 */
final class WasmHuffmanDataPack {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_START = 8;

	private static final int SEC_DATA_COUNT = 12;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int MIN_MATCH = 4;

	private static final int MAX_MATCH = 258;

	private static final int WINDOW = 65535;

	private static final int MAX_CHAIN = 32;

	/** The places a lazy search walks per position. */
	private static final int LAZY_CHAIN = 256;

	private static final int MAX_BITS = 15;

	private static final int LIT_SYMS = 286;

	private static final int DIST_SYMS = 31;

	private static final int LEN_CODES = 29;

	private static final int LEN_TOTAL = LIT_SYMS + DIST_SYMS; // 317

	private static final int LBASE_OFF = LEN_TOTAL;

	private static final int LEXTRA_OFF = LBASE_OFF + LEN_CODES;

	private static final int DBASE_LO_OFF = LEXTRA_OFF + LEN_CODES;

	private static final int DBASE_HI_OFF = DBASE_LO_OFF + DIST_SYMS;

	private static final int DEXTRA_OFF = DBASE_HI_OFF + DIST_SYMS;

	private static final int BITSTREAM_OFF = DEXTRA_OFF + DIST_SYMS; // 468

	// RFC 1951 section 3.2.5, and the 31st distance range.
	private static final int[] LEN_BASE = { 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67,
			83, 99, 115, 131, 163, 195, 227, 258 };

	private static final int[] LEN_EXTRA = { 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5,
			5, 5, 5, 0 };

	private static final int[] DIST_BASE = { 1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513,
			769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577, 32769 };

	private static final int[] DIST_EXTRA = { 0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10,
			11, 11, 12, 12, 13, 13, 15 };

	private WasmHuffmanDataPack() {
	}

	/**
	 * Packs the module's active data segments where that saves at least
	 * {@link DataPackSegments#MIN_SAVING}.
	 * @param module a finished core module
	 * @return the packed module, or the input itself
	 */
	static byte[] pack(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		Section typeSec = WasmSections.find(sections, SEC_TYPE);
		Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		Section codeSec = WasmSections.find(sections, SEC_CODE);
		Section dataSec = WasmSections.find(sections, SEC_DATA);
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
		int i32ArrType = -1;
		for (int t = 0; t < types.count(); t++) {
			TypeDef def = types.types().get(t);
			if (voidType < 0 && def instanceof FuncType f && f.params().isEmpty() && f.results().isEmpty()) {
				voidType = t;
			}
			if (bytesType < 0 && def instanceof ArrayType a && a.elem().storage().code() == 0x78) {
				bytesType = t;
			}
			if (i32ArrType < 0 && def instanceof ArrayType a && a.elem().storage().code() == 0x7F
					&& a.elem().mutable()) {
				i32ArrType = t;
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
		if (i32ArrType < 0) {
			i32ArrType = types.count() + addedTypes.size();
			addedTypes.add(new byte[] { 0x5E, 0x7F, 0x01 });
		}
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		int imported = WasmSections.importedFunctionCount(module);
		int decoder = imported + defTypes.length;
		Section startSec = WasmSections.find(sections, SEC_START);
		int start = startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });
		byte[] body = decoderBody(bytesType, i32ArrType, blob, packed.length, lo, start);

		int before = dataSec.payload().length;
		int after = data.size() + body.length + 8 + addedTypes.stream().mapToInt(b -> b.length).sum();
		if (before - after < DataPackSegments.MIN_SAVING) {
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
			byte[] rewritten = DataPackSegments.remapData(entry, remap);
			if (rewritten == null) {
				return module;
			}
			WasmSections.writeU(code, rewritten.length);
			WasmSections.writeRaw(code, rewritten);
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

	// --- encoder ---

	/**
	 * The tokens of {@code in} coded with canonical Huffman codes, the code lengths and
	 * base tables ahead of the bit stream: the smaller of greedy and lazy tokenizations.
	 * @param in the bytes
	 * @return the packed stream
	 */
	static byte[] compress(byte[] in) {
		byte[] greedy = encode(tokenize(in, MAX_CHAIN, false));
		byte[] lazy = encode(tokenize(in, LAZY_CHAIN, true));
		return lazy.length < greedy.length ? lazy : greedy;
	}

	private static byte[] encode(List<int[]> tokens) {
		int[] lf = new int[LIT_SYMS];
		int[] df = new int[DIST_SYMS];
		for (int[] t : tokens) {
			if (t[0] == 0) {
				lf[t[1] & 0xff]++;
			}
			else {
				int lenCode = lengthCode(t[1]);
				lf[257 + lenCode]++;
				int distCode = distCode(t[2]);
				df[distCode]++;
			}
		}
		lf[256]++;
		byte[] ll = huffmanLengths(lf, MAX_BITS);
		byte[] dl = huffmanLengths(df, MAX_BITS);
		int[] lcodes = canonicalCodes(ll);
		int[] dcodes = canonicalCodes(dl);

		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(ll, 0, LIT_SYMS);
		out.write(dl, 0, DIST_SYMS);
		for (int k = 0; k < LEN_CODES; k++) {
			out.write(LEN_BASE[k] - 3);
		}
		for (int k = 0; k < LEN_CODES; k++) {
			out.write(LEN_EXTRA[k]);
		}
		for (int k = 0; k < DIST_SYMS; k++) {
			out.write(DIST_BASE[k] & 0xff);
		}
		for (int k = 0; k < DIST_SYMS; k++) {
			out.write((DIST_BASE[k] >>> 8) & 0xff);
		}
		for (int k = 0; k < DIST_SYMS; k++) {
			out.write(DIST_EXTRA[k]);
		}
		BitWriter bw = new BitWriter(out);
		for (int[] t : tokens) {
			if (t[0] == 0) {
				int s = t[1] & 0xff;
				bw.writeBits(lcodes[s], ll[s]);
			}
			else {
				int len = t[1];
				int lc = lengthCode(len);
				int s = 257 + lc;
				bw.writeBits(lcodes[s], ll[s]);
				bw.writeExtra(len - LEN_BASE[lc], LEN_EXTRA[lc]);
				int dc = distCode(t[2]);
				bw.writeBits(dcodes[dc], dl[dc]);
				bw.writeExtra(t[2] - DIST_BASE[dc], DIST_EXTRA[dc]);
			}
		}
		bw.writeBits(lcodes[256], ll[256]);
		bw.flush();
		return out.toByteArray();
	}

	static int lengthCode(int len) {
		for (int k = 0; k < LEN_CODES; k++) {
			if (len >= LEN_BASE[k] && len - LEN_BASE[k] < (1 << LEN_EXTRA[k])) {
				return k;
			}
		}
		throw new IllegalArgumentException("length " + len);
	}

	static int distCode(int dist) {
		for (int k = 0; k < DIST_SYMS; k++) {
			if (dist >= DIST_BASE[k] && dist - DIST_BASE[k] < (1 << DIST_EXTRA[k])) {
				return k;
			}
		}
		throw new IllegalArgumentException("distance " + dist);
	}

	// LZ77: the longest match among the last maxChain places a hash of four bytes was
	// seen within WINDOW, capped at MAX_MATCH; lazy takes a literal where the next byte
	// starts a match more than one byte longer.
	private static List<int[]> tokenize(byte[] in, int maxChain, boolean lazy) {
		List<int[]> tokens = new ArrayList<>();
		int n = in.length;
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
				while (i + len < n && len < MAX_MATCH && in[candidate + len] == in[i + len]) {
					len++;
				}
				if (len > best) {
					best = len;
					bestAt = candidate;
					if (len == MAX_MATCH) {
						break;
					}
				}
				candidate = prev[candidate];
			}
			if (lazy && best >= MIN_MATCH && best < MAX_MATCH && i + 1 + MIN_MATCH <= n) {
				int bestNext = 0;
				int candidateNext = head[hash(in, i + 1)];
				for (int chain = 0; candidateNext >= 0 && i + 1 - candidateNext <= WINDOW
						&& chain < maxChain; chain++) {
					int len = 0;
					while (i + 1 + len < n && len < MAX_MATCH && in[candidateNext + len] == in[i + 1 + len]) {
						len++;
					}
					if (len > bestNext) {
						bestNext = len;
						if (len == MAX_MATCH) {
							break;
						}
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
			for (int k = anchor; k < i; k++) {
				tokens.add(new int[] { 0, in[k] & 0xff });
			}
			tokens.add(new int[] { 1, best, i - bestAt });
			for (int k = i + 1; k < i + best && k + MIN_MATCH <= n; k++) {
				int hk = hash(in, k);
				prev[k] = head[hk];
				head[hk] = k;
			}
			i += best;
			anchor = i;
		}
		for (int k = anchor; k < n; k++) {
			tokens.add(new int[] { 0, in[k] & 0xff });
		}
		return tokens;
	}

	private static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16 | (in[i + 3] & 0xff) << 24;
		return (v * -1640531535) >>> 16;
	}

	/**
	 * Code lengths for the frequencies: a binary tree over the symbols by frequency, its
	 * frequencies halved together until no code is longer than {@code maxBits}. An empty
	 * tree has no code; a tree of one symbol gives it a one-bit code.
	 * @param freq the symbol frequencies
	 * @param maxBits the longest code allowed
	 * @return one length per symbol (0 for a symbol with no frequency)
	 */
	static byte[] huffmanLengths(int[] freq, int maxBits) {
		int[] f = freq.clone();
		int[] lengths = new int[freq.length];
		while (true) {
			Arrays.fill(lengths, 0);
			List<Integer> used = new ArrayList<>();
			for (int s = 0; s < f.length; s++) {
				if (f[s] > 0) {
					used.add(s);
				}
			}
			if (used.isEmpty()) {
				break;
			}
			if (used.size() == 1) {
				lengths[used.get(0)] = 1;
				break;
			}
			int cap = used.size() * 2;
			int[] left = new int[cap];
			int[] right = new int[cap];
			long[] nf = new long[cap];
			int[] ns = new int[cap];
			Arrays.fill(left, -1);
			Arrays.fill(right, -1);
			PriorityQueue<Integer> pq = new PriorityQueue<>((a, b) -> {
				int c = Long.compare(nf[a], nf[b]);
				return c != 0 ? c : Integer.compare(a, b);
			});
			int next = 0;
			for (int s : used) {
				nf[next] = f[s];
				ns[next] = s;
				pq.add(next++);
			}
			while (pq.size() > 1) {
				int a = pq.poll();
				int b = pq.poll();
				int id = next++;
				nf[id] = nf[a] + nf[b];
				ns[id] = -1;
				left[id] = a;
				right[id] = b;
				pq.add(id);
			}
			int root = pq.poll();
			int[] depth = new int[cap];
			Deque<Integer> stack = new ArrayDeque<>();
			stack.push(root);
			depth[root] = 0;
			int maxD = 0;
			while (!stack.isEmpty()) {
				int id = stack.pop();
				if (ns[id] >= 0) {
					lengths[ns[id]] = depth[id];
					maxD = Math.max(maxD, depth[id]);
				}
				else {
					depth[left[id]] = depth[id] + 1;
					depth[right[id]] = depth[id] + 1;
					stack.push(left[id]);
					stack.push(right[id]);
				}
			}
			if (maxD <= maxBits) {
				break;
			}
			for (int s : used) {
				f[s] = Math.max(1, (f[s] + 1) / 2);
			}
		}
		byte[] out = new byte[freq.length];
		for (int s = 0; s < lengths.length; s++) {
			out[s] = (byte) lengths[s];
		}
		return out;
	}

	/**
	 * The canonical code of each symbol with a nonzero length (RFC 1951 section 3.2.2):
	 * shorter lengths first, symbols of one length in index order, each code the next
	 * integer above the previous one of the same length.
	 * @param lengths one code length per symbol
	 * @return one code per symbol (0 where the length is 0)
	 */
	static int[] canonicalCodes(byte[] lengths) {
		int[] count = new int[MAX_BITS + 1];
		for (byte l : lengths) {
			if (l > 0) {
				count[l & 0xff]++;
			}
		}
		int[] next = new int[MAX_BITS + 1];
		int code = 0;
		for (int len = 1; len <= MAX_BITS; len++) {
			code = (code + count[len - 1]) << 1;
			next[len] = code;
		}
		int[] codes = new int[lengths.length];
		for (int s = 0; s < lengths.length; s++) {
			int len = lengths[s] & 0xff;
			if (len > 0) {
				codes[s] = next[len]++;
			}
		}
		return codes;
	}

	private static final class BitWriter {

		private final ByteArrayOutputStream out;

		private int cur;

		private int bits;

		BitWriter(ByteArrayOutputStream out) {
			this.out = out;
		}

		void writeBit(int b) {
			this.cur = (this.cur << 1) | (b & 1);
			this.bits++;
			if (this.bits == 8) {
				this.out.write(this.cur);
				this.cur = 0;
				this.bits = 0;
			}
		}

		void writeBits(int code, int len) {
			for (int i = len - 1; i >= 0; i--) {
				writeBit((code >>> i) & 1);
			}
		}

		void writeExtra(int value, int nbits) {
			for (int i = 0; i < nbits; i++) {
				writeBit((value >>> i) & 1);
			}
		}

		void flush() {
			if (this.bits > 0) {
				this.out.write(this.cur << (8 - this.bits));
				this.cur = 0;
				this.bits = 0;
			}
		}

	}

	// --- decoder wasm ---

	private static final int TABLE_BITS = 15;

	private static final int TABLE_SIZE = 1 << TABLE_BITS;

	private static final int T_SCRATCH = TABLE_SIZE * 2;

	private static final int TABLE_ENTRIES = T_SCRATCH + 32;

	private static final int TL_SRC = 0, TL_DST = 1, TL_BITS = 2, TL_BUF = 3, TL_SYM = 4, TL_LEN = 5, TL_DIST = 6,
			TL_EXTRA = 7, TL_V = 8, TL_X = 9, TL_N = 10, TL_CUR = 11, TL_B = 12, TL_IDX = 13, TL_ENTRY = 14,
			TL_PHASE = 15, TL_S = 16, TL_CODE = 17;

	private static final int TL_I32_LOCALS = 18;

	private static final int TL_ARR = 18, TL_TBL = 19;

	/**
	 * The decoder: the packed segment as a byte array, a 15-bit direct table per tree
	 * built at start-up into an {@code i32} GC array, then each symbol, literal or match
	 * copied with {@code memory.copy} (the span doubling while a match overlaps itself),
	 * and last the start function the module had.
	 */
	private static byte[] decoderBody(int bytesType, int i32ArrType, int segment, int length, int base, int start) {
		ByteArrayOutputStream b = new UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(b);
		Deque<String> labels = new ArrayDeque<>();
		w.writeUnsignedLeb128(3);
		w.writeUnsignedLeb128(TL_I32_LOCALS);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.write(0x63);
		w.writeSignedLeb128(bytesType);
		w.writeUnsignedLeb128(1);
		w.write(0x63);
		w.writeSignedLeb128(i32ArrType);
		i32(w, 0);
		i32(w, length);
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_NEW_DATA);
		w.writeUnsignedLeb128(bytesType);
		w.writeUnsignedLeb128(segment);
		set(w, TL_ARR);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.DATA_DROP);
		w.writeUnsignedLeb128(segment);
		i32(w, TABLE_ENTRIES);
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(i32ArrType);
		set(w, TL_TBL);
		emitBuildTable(w, labels, bytesType, i32ArrType, 0, LIT_SYMS, 0);
		emitBuildTable(w, labels, bytesType, i32ArrType, LIT_SYMS, DIST_SYMS, TABLE_SIZE);
		i32(w, BITSTREAM_OFF);
		set(w, TL_SRC);
		i32(w, base);
		set(w, TL_DST);
		i32(w, 0);
		set(w, TL_BITS);
		i32(w, 0);
		set(w, TL_BUF);
		i32(w, 0);
		set(w, TL_PHASE);
		block(w, labels, "done");
		loop(w, labels, "seq");
		emitDecodeSymbol(w, labels, bytesType, i32ArrType, length);
		get(w, TL_PHASE);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		emitLiteralOrLengthTable(w, labels, i32ArrType, bytesType, length);
		w.write(Instruction.ELSE);
		i32(w, 0);
		set(w, TL_PHASE);
		emitDistanceAndCopyTable(w, labels, i32ArrType, bytesType, length);
		end(w, labels);
		br(w, labels, "seq");
		end(w, labels);
		end(w, labels);
		if (start >= 0) {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(start);
		}
		w.write(Instruction.END);
		return b.toByteArray();
	}

	// One tree's canonical codes filled into tbl[tableBase .. tableBase + 2^TABLE_BITS):
	// entry = symbol | (length << 16).
	private static void emitBuildTable(WasmWriter w, Deque<String> labels, int bytesType, int i32ArrType, int arrBase,
			int symCount, int tableBase) {
		i32(w, 0);
		set(w, TL_X);
		block(w, labels, "zEnd");
		loop(w, labels, "zLoop");
		get(w, TL_X);
		i32(w, 32);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "zEnd");
		get(w, TL_TBL);
		i32(w, T_SCRATCH);
		get(w, TL_X);
		w.write(Instruction.I32_ADD);
		i32(w, 0);
		tblSet(w, i32ArrType);
		add(w, TL_X, 1);
		br(w, labels, "zLoop");
		end(w, labels);
		end(w, labels);
		i32(w, 0);
		set(w, TL_S);
		block(w, labels, "cEnd");
		loop(w, labels, "cLoop");
		get(w, TL_S);
		i32(w, symCount);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "cEnd");
		get(w, TL_ARR);
		i32(w, arrBase);
		get(w, TL_S);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, TL_LEN);
		get(w, TL_LEN);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("if1");
		w.write(Instruction.ELSE);
		get(w, TL_TBL);
		i32(w, T_SCRATCH);
		get(w, TL_LEN);
		w.write(Instruction.I32_ADD);
		get(w, TL_TBL);
		i32(w, T_SCRATCH);
		get(w, TL_LEN);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		tblSet(w, i32ArrType);
		end(w, labels);
		add(w, TL_S, 1);
		br(w, labels, "cLoop");
		end(w, labels);
		end(w, labels);
		i32(w, 0);
		set(w, TL_CODE);
		i32(w, 1);
		set(w, TL_LEN);
		block(w, labels, "nEnd");
		loop(w, labels, "nLoop");
		get(w, TL_LEN);
		i32(w, TABLE_BITS);
		w.write(Instruction.I32_GT_U);
		brIf(w, labels, "nEnd");
		get(w, TL_CODE);
		get(w, TL_TBL);
		i32(w, T_SCRATCH);
		get(w, TL_LEN);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		set(w, TL_CODE);
		get(w, TL_TBL);
		i32(w, T_SCRATCH + 16);
		get(w, TL_LEN);
		w.write(Instruction.I32_ADD);
		get(w, TL_CODE);
		tblSet(w, i32ArrType);
		add(w, TL_LEN, 1);
		br(w, labels, "nLoop");
		end(w, labels);
		end(w, labels);
		i32(w, 0);
		set(w, TL_S);
		block(w, labels, "fEnd");
		loop(w, labels, "fLoop");
		get(w, TL_S);
		i32(w, symCount);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "fEnd");
		get(w, TL_ARR);
		i32(w, arrBase);
		get(w, TL_S);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, TL_LEN);
		get(w, TL_LEN);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("if2");
		w.write(Instruction.ELSE);
		get(w, TL_TBL);
		i32(w, T_SCRATCH + 16);
		get(w, TL_LEN);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		set(w, TL_CODE);
		get(w, TL_TBL);
		i32(w, T_SCRATCH + 16);
		get(w, TL_LEN);
		w.write(Instruction.I32_ADD);
		get(w, TL_TBL);
		i32(w, T_SCRATCH + 16);
		get(w, TL_LEN);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		tblSet(w, i32ArrType);
		i32(w, 1);
		i32(w, TABLE_BITS);
		get(w, TL_LEN);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_SHL);
		set(w, TL_N);
		i32(w, tableBase);
		get(w, TL_CODE);
		i32(w, TABLE_BITS);
		get(w, TL_LEN);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_ADD);
		set(w, TL_IDX);
		i32(w, 0);
		set(w, TL_X);
		block(w, labels, "jEnd");
		loop(w, labels, "jLoop");
		get(w, TL_X);
		get(w, TL_N);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "jEnd");
		get(w, TL_TBL);
		get(w, TL_IDX);
		get(w, TL_X);
		w.write(Instruction.I32_ADD);
		get(w, TL_LEN);
		i32(w, 16);
		w.write(Instruction.I32_SHL);
		get(w, TL_S);
		w.write(Instruction.I32_OR);
		tblSet(w, i32ArrType);
		add(w, TL_X, 1);
		br(w, labels, "jLoop");
		end(w, labels);
		end(w, labels);
		end(w, labels);
		add(w, TL_S, 1);
		br(w, labels, "fLoop");
		end(w, labels);
		end(w, labels);
	}

	private static void emitDecodeSymbol(WasmWriter w, Deque<String> labels, int bytesType, int i32ArrType,
			int length) {
		block(w, labels, "rEnd");
		loop(w, labels, "rLoop");
		get(w, TL_BITS);
		i32(w, TABLE_BITS);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "rEnd");
		i32(w, 0);
		set(w, TL_CUR);
		get(w, TL_SRC);
		i32(w, length);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		labels.push("load");
		get(w, TL_ARR);
		get(w, TL_SRC);
		arrayGetU(w, bytesType);
		set(w, TL_CUR);
		add(w, TL_SRC, 1);
		end(w, labels);
		get(w, TL_BUF);
		i32(w, 8);
		w.write(Instruction.I32_SHL);
		get(w, TL_CUR);
		w.write(Instruction.I32_OR);
		set(w, TL_BUF);
		add(w, TL_BITS, 8);
		br(w, labels, "rLoop");
		end(w, labels);
		end(w, labels);
		get(w, TL_BUF);
		get(w, TL_BITS);
		i32(w, TABLE_BITS);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_SHR_U);
		i32(w, TABLE_SIZE - 1);
		w.write(Instruction.I32_AND);
		set(w, TL_IDX);
		get(w, TL_TBL);
		get(w, TL_PHASE);
		get(w, TL_IDX);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		set(w, TL_ENTRY);
		get(w, TL_ENTRY);
		i32(w, 0xFFFF);
		w.write(Instruction.I32_AND);
		set(w, TL_SYM);
		get(w, TL_ENTRY);
		i32(w, 16);
		w.write(Instruction.I32_SHR_U);
		set(w, TL_CUR);
		get(w, TL_BITS);
		get(w, TL_CUR);
		w.write(Instruction.I32_SUB);
		set(w, TL_BITS);
		get(w, TL_BUF);
		i32(w, 1);
		get(w, TL_BITS);
		w.write(Instruction.I32_SHL);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_AND);
		set(w, TL_BUF);
	}

	private static void emitReadExtraTable(WasmWriter w, Deque<String> labels, int bytesType, int length) {
		i32(w, 0);
		set(w, TL_V);
		i32(w, 0);
		set(w, TL_X);
		block(w, labels, "xEnd");
		loop(w, labels, "xLoop");
		get(w, TL_X);
		get(w, TL_EXTRA);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "xEnd");
		get(w, TL_BITS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("refill");
		i32(w, 0);
		set(w, TL_CUR);
		get(w, TL_SRC);
		i32(w, length);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		labels.push("load");
		get(w, TL_ARR);
		get(w, TL_SRC);
		arrayGetU(w, bytesType);
		set(w, TL_CUR);
		add(w, TL_SRC, 1);
		end(w, labels);
		get(w, TL_CUR);
		set(w, TL_BUF);
		i32(w, 8);
		set(w, TL_BITS);
		end(w, labels);
		add(w, TL_BITS, -1);
		get(w, TL_BUF);
		get(w, TL_BITS);
		w.write(Instruction.I32_SHR_U);
		i32(w, 1);
		w.write(Instruction.I32_AND);
		set(w, TL_B);
		get(w, TL_V);
		get(w, TL_B);
		get(w, TL_X);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		set(w, TL_V);
		add(w, TL_X, 1);
		br(w, labels, "xLoop");
		end(w, labels);
		end(w, labels);
		get(w, TL_BUF);
		i32(w, 1);
		get(w, TL_BITS);
		w.write(Instruction.I32_SHL);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_AND);
		set(w, TL_BUF);
	}

	private static void emitLiteralOrLengthTable(WasmWriter w, Deque<String> labels, int i32ArrType, int bytesType,
			int length) {
		get(w, TL_SYM);
		i32(w, 256);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		labels.push("lit");
		get(w, TL_DST);
		get(w, TL_SYM);
		w.write(Instruction.I32_STORE8);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(0);
		add(w, TL_DST, 1);
		br(w, labels, "seq");
		end(w, labels);
		get(w, TL_SYM);
		i32(w, 256);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		labels.push("end");
		br(w, labels, "done");
		end(w, labels);
		get(w, TL_ARR);
		i32(w, LBASE_OFF);
		get(w, TL_SYM);
		i32(w, 257);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		set(w, TL_LEN);
		get(w, TL_ARR);
		i32(w, LEXTRA_OFF);
		get(w, TL_SYM);
		i32(w, 257);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, TL_EXTRA);
		emitReadExtraTable(w, labels, bytesType, length);
		get(w, TL_LEN);
		get(w, TL_V);
		w.write(Instruction.I32_ADD);
		set(w, TL_LEN);
		i32(w, TABLE_SIZE);
		set(w, TL_PHASE);
	}

	private static void emitDistanceAndCopyTable(WasmWriter w, Deque<String> labels, int i32ArrType, int bytesType,
			int length) {
		get(w, TL_ARR);
		i32(w, DBASE_LO_OFF);
		get(w, TL_SYM);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		get(w, TL_ARR);
		i32(w, DBASE_HI_OFF);
		get(w, TL_SYM);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		i32(w, 8);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		set(w, TL_DIST);
		get(w, TL_ARR);
		i32(w, DEXTRA_OFF);
		get(w, TL_SYM);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, TL_EXTRA);
		emitReadExtraTable(w, labels, bytesType, length);
		get(w, TL_DIST);
		get(w, TL_V);
		w.write(Instruction.I32_ADD);
		set(w, TL_DIST);
		loop(w, labels, "match");
		get(w, TL_DIST);
		get(w, TL_LEN);
		get(w, TL_DIST);
		get(w, TL_LEN);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		set(w, TL_N);
		get(w, TL_DST);
		get(w, TL_DST);
		get(w, TL_DIST);
		w.write(Instruction.I32_SUB);
		get(w, TL_N);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00);
		w.write(0x00);
		get(w, TL_DST);
		get(w, TL_N);
		w.write(Instruction.I32_ADD);
		set(w, TL_DST);
		get(w, TL_LEN);
		get(w, TL_N);
		w.write(Instruction.I32_SUB);
		set(w, TL_LEN);
		get(w, TL_DIST);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		set(w, TL_DIST);
		get(w, TL_LEN);
		brIf(w, labels, "match");
		end(w, labels);
	}

	private static void arrayGetU(WasmWriter w, int bytesType) {
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(bytesType);
	}

	private static void tblGet(WasmWriter w, int i32ArrType) {
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(i32ArrType);
	}

	private static void tblSet(WasmWriter w, int i32ArrType) {
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(i32ArrType);
	}

	private static void block(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.BLOCK, 0x40);
		labels.push(name);
	}

	private static void loop(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.LOOP, 0x40);
		labels.push(name);
	}

	private static void end(WasmWriter w, Deque<String> labels) {
		w.write(Instruction.END);
		labels.pop();
	}

	private static void br(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(depth(labels, name));
	}

	private static void brIf(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(depth(labels, name));
	}

	private static int depth(Deque<String> labels, String name) {
		int d = 0;
		for (String s : labels) {
			if (name.equals(s)) {
				return d;
			}
			d++;
		}
		throw new IllegalStateException("no label " + name + " in " + labels);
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
