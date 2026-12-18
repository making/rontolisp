package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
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
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;

/**
 * Prototype (o23 round 7): the worker data section packed as LZ77 tokens with static
 * canonical Huffman codes, decoding in wasm. Not part of the product; the measurement
 * decides whether it is worth a real lever.
 */
public final class HuffmanTablePack {

	static final int SEC_TYPE = 1;
	static final int SEC_FUNCTION = 3;
	static final int SEC_START = 8;
	static final int SEC_CODE = 10;
	static final int SEC_DATA = 11;
	static final int SEC_DATA_COUNT = 12;
	static final int CLUSTER_GAP = 65536;
	static final int MIN_MATCH = 4;
	static final int MAX_MATCH = 258;
	static final int WINDOW = 65535;
	static final int MAX_CHAIN = 32;
	static final int MAX_BITS = 15;
	static int MIN_SAVING = 16 * 1024;
	static boolean DEBUG = false;

	static final int LIT_SYMS = 286;
	static final int DIST_SYMS = 31;
	static final int LEN_CODES = 29;
	static final int LEN_TOTAL = LIT_SYMS + DIST_SYMS; // 317
	static final int LBASE_OFF = LEN_TOTAL;
	static final int LEXTRA_OFF = LBASE_OFF + LEN_CODES;
	static final int DBASE_LO_OFF = LEXTRA_OFF + LEN_CODES;
	static final int DBASE_HI_OFF = DBASE_LO_OFF + DIST_SYMS;
	static final int DEXTRA_OFF = DBASE_HI_OFF + DIST_SYMS;
	static final int BITSTREAM_OFF = DEXTRA_OFF + DIST_SYMS; // 468

	static final int[] LEN_BASE = { 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99,
			115, 131, 163, 195, 227, 258 };
	static final int[] LEN_EXTRA = { 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5,
			5, 0 };
	static final int[] DIST_BASE = { 1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769,
			1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577, 32769 };
	static final int[] DIST_EXTRA = { 0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11,
			11, 12, 12, 13, 13, 15 };

	record Segment(boolean active, int offset, byte[] bytes) {
	}

	public static void main(String[] args) throws Exception {
		String mode = args[0];
		byte[] module = Files.readAllBytes(Path.of(args[1]));
		if (args.length > 3) {
			MIN_SAVING = Integer.parseInt(args[3]);
		}
		if (args.length > 4) {
			DEBUG = true;
		}
		byte[] out;
		if (mode.equals("lz4")) {
			out = WasmDataPack.pack(module);
		}
		else if (mode.equals("huff-lz4")) {
			out = repackFromLz4(module, false);
		}
		else if (mode.equals("huff-lz4-table")) {
			out = repackFromLz4(module, true);
		}
		else {
			out = pack(module);
		}
		Files.write(Path.of(args[2]), out);
		System.out.println(mode + " in=" + module.length + " out=" + out.length);
	}

	/** Replaces an in-pipeline LZ4-packed module's segment and decoder with Huffman ones. */
	public static byte[] repackFromLz4(byte[] module, boolean table) {
		List<Section> sections = WasmSections.parseSections(module);
		Section typeSec = WasmSections.find(sections, SEC_TYPE);
		Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		Section codeSec = WasmSections.find(sections, SEC_CODE);
		Section dataSec = WasmSections.find(sections, SEC_DATA);
		Section startSec = WasmSections.find(sections, SEC_START);
		if (typeSec == null || functionSec == null || codeSec == null || dataSec == null || startSec == null) {
			throw new IllegalStateException("not an LZ4-packed module");
		}
		List<Segment> segments = parseData(dataSec.payload());
		if (segments == null || segments.isEmpty()) {
			throw new IllegalStateException("bad data section");
		}
		int segIndex = segments.size() - 1;
		Segment packedSeg = segments.get(segIndex);
		byte[] image = decodeLz4(packedSeg.bytes());

		int decoderFunc = WasmSections.readU(startSec.payload(), new int[] { 0 });
		int imported = WasmSections.importedFunctionCount(module);
		int entryIndex = decoderFunc - imported;
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		byte[] oldBody = entries.get(entryIndex);
		int[] baseAndStart = lz4DecoderParams(oldBody);
		if (baseAndStart == null) {
			throw new IllegalStateException("cannot read the LZ4 decoder's base");
		}
		int base = baseAndStart[0];
		int start = baseAndStart[1];
		byte[] packed = compress(image);

		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> addedTypes = new ArrayList<>();
		int bytesType = -1;
		int i32ArrType = -1;
		for (int t = 0; t < types.count(); t++) {
			TypeDef def = types.types().get(t);
			if (bytesType < 0 && def instanceof ArrayType a && a.elem().storage().code() == 0x78) {
				bytesType = t;
			}
			if (i32ArrType < 0 && def instanceof ArrayType a && a.elem().storage().code() == 0x7F
					&& a.elem().mutable()) {
				i32ArrType = t;
			}
		}
		if (bytesType < 0) {
			bytesType = types.count() + addedTypes.size();
			addedTypes.add(new byte[] { 0x5E, 0x78, 0x01 });
		}
		if (i32ArrType < 0) {
			i32ArrType = types.count() + addedTypes.size();
			addedTypes.add(new byte[] { 0x5E, 0x7F, 0x01 });
		}
		byte[] body = table ? decoderBodyTable(bytesType, i32ArrType, segIndex, packed.length, base, start)
				: decoderBody(bytesType, i32ArrType, segIndex, packed.length, base, start);

		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size());
		for (int i = 0; i < entries.size(); i++) {
			byte[] entry = i == entryIndex ? body : entries.get(i);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		ByteArrayOutputStream data = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(data, segments.size());
		for (int i = 0; i < segments.size(); i++) {
			Segment sg = segments.get(i);
			byte[] payload = i == segIndex ? passive(packed)
					: (sg.active() ? active(sg) : passive(sg.bytes()));
			WasmSections.writeRaw(data, payload);
		}
		List<Section> rebuilt = new ArrayList<>();
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE -> rebuilt.add(new Section(SEC_TYPE,
						addedTypes.isEmpty() ? s.payload() : WasmSections.appendTypes(s.payload(), addedTypes)));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				case SEC_DATA -> rebuilt.add(new Section(SEC_DATA, data.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	// [base, start]: base from the i32.const after data.drop, start from the trailing call.
	static int[] lz4DecoderParams(byte[] body) {
		int base = -1;
		for (int i = 0; i + 4 < body.length; i++) {
			if ((body[i] & 0xff) == 0xFC && (body[i + 1] & 0xff) == 0x09) {
				int[] p = { i + 2 };
				WasmSections.readU(body, p);
				if (p[0] < body.length && (body[p[0]] & 0xff) == 0x41) {
					p[0]++;
					base = WasmSections.readS(body, p);
					break;
				}
			}
		}
		if (base < 0) {
			return null;
		}
		int start = -1;
		for (int p = body.length - 3; p >= Math.max(0, body.length - 12); p--) {
			if ((body[p] & 0xff) == 0x10) {
				int[] q = { p + 1 };
				try {
					int v = WasmSections.readU(body, q);
					if (q[0] == body.length - 1) {
						start = v;
					}
				}
				catch (RuntimeException ex) {
					// not this byte
				}
				break;
			}
		}
		return new int[] { base, start };
	}

	static byte[] decodeLz4(byte[] a) {
		int cap = a.length * 4;
		byte[] out = new byte[cap];
		int o = 0;
		int i = 0;
		int n = a.length;
		while (true) {
			int tok = a[i++] & 0xff;
			int literals = tok >> 4;
			if (literals == 15) {
				int x;
				do {
					x = a[i++] & 0xff;
					literals += x;
				}
				while (x == 255);
			}
			while (o + literals > cap) {
				cap *= 2;
				out = Arrays.copyOf(out, cap);
			}
			System.arraycopy(a, i, out, o, literals);
			i += literals;
			o += literals;
			if (i >= n) {
				break;
			}
			int dist = (a[i] & 0xff) | (a[i + 1] & 0xff) << 8;
			i += 2;
			int m = tok & 15;
			if (m == 15) {
				int x;
				do {
					x = a[i++] & 0xff;
					m += x;
				}
				while (x == 255);
			}
			int len = m + MIN_MATCH;
			while (o + len > cap) {
				cap *= 2;
				out = Arrays.copyOf(out, cap);
			}
			for (int k = 0; k < len; k++) {
				out[o + k] = out[o + k - dist];
			}
			o += len;
		}
		return Arrays.copyOf(out, o);
	}

	public static byte[] pack(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		Section typeSec = WasmSections.find(sections, SEC_TYPE);
		Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		Section codeSec = WasmSections.find(sections, SEC_CODE);
		Section dataSec = WasmSections.find(sections, SEC_DATA);
		if (typeSec == null || functionSec == null || codeSec == null || dataSec == null) {
			return module;
		}
		List<Segment> segments = parseData(dataSec.payload());
		if (segments == null) {
			return module;
		}
		int[] span = cluster(segments);
		if (span == null) {
			return module;
		}
		int lo = span[0];
		int hi = span[1];
		byte[] image = new byte[hi - lo];
		for (Segment s : segments) {
			if (inside(s, lo, hi)) {
				System.arraycopy(s.bytes(), 0, image, s.offset() - lo, s.bytes().length);
			}
		}
		byte[] packed = compress(image);

		List<byte[]> kept = new ArrayList<>();
		int[] remap = new int[segments.size()];
		Arrays.fill(remap, -1);
		for (int i = 0; i < segments.size(); i++) {
			Segment s = segments.get(i);
			if (!s.active()) {
				remap[i] = kept.size();
				kept.add(passive(s.bytes()));
			}
		}
		for (Segment s : segments) {
			if (s.active() && !inside(s, lo, hi)) {
				kept.add(active(s));
			}
		}
		int blob = kept.size();
		kept.add(passive(packed));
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
			byte[] rewritten = remapData(entry, remap);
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
				}
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				case SEC_DATA -> rebuilt.add(new Section(SEC_DATA, data.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	static int[] cluster(List<Segment> segments) {
		List<int[]> ranges = new ArrayList<>();
		for (Segment s : segments) {
			if (s.active() && s.bytes().length > 0) {
				ranges.add(new int[] { s.offset(), s.offset() + s.bytes().length });
			}
		}
		if (ranges.isEmpty()) {
			return null;
		}
		ranges.sort((a, b) -> Integer.compare(a[0], b[0]));
		int[] best = null;
		long bestBytes = -1;
		int lo = ranges.get(0)[0];
		int hi = ranges.get(0)[1];
		long bytes = 0;
		for (int[] r : ranges) {
			if (r[0] - hi >= CLUSTER_GAP) {
				if (bytes > bestBytes) {
					best = new int[] { lo, hi };
					bestBytes = bytes;
				}
				lo = r[0];
				hi = r[1];
				bytes = 0;
			}
			hi = Math.max(hi, r[1]);
			bytes += r[1] - r[0];
		}
		if (bytes > bestBytes) {
			best = new int[] { lo, hi };
		}
		return best;
	}

	static boolean inside(Segment s, int lo, int hi) {
		return s.active() && s.offset() >= lo && s.offset() + s.bytes().length <= hi;
	}

	static byte[] active(Segment s) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 0);
		out.write(0x41);
		WasmSections.writeS(out, s.offset());
		out.write(0x0B);
		WasmSections.writeU(out, s.bytes().length);
		WasmSections.writeRaw(out, s.bytes());
		return out.toByteArray();
	}

	static List<Segment> parseData(byte[] payload) {
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		List<Segment> segments = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			int flags = WasmSections.readU(payload, p);
			int offset = 0;
			if (flags == 0) {
				if ((payload[p[0]++] & 0xff) != 0x41) {
					return null;
				}
				offset = WasmSections.readS(payload, p);
				if ((payload[p[0]++] & 0xff) != 0x0B) {
					return null;
				}
			}
			else if (flags != 1) {
				return null;
			}
			int len = WasmSections.readU(payload, p);
			segments.add(new Segment(flags == 0, offset, WasmSections.slice(payload, p[0], p[0] + len)));
			p[0] += len;
		}
		return segments;
	}

	static byte[] remapData(byte[] entry, int[] remap) {
		List<WasmSections.Ref> refs = WasmSections.scanFinishedBody(entry);
		boolean any = false;
		for (WasmSections.Ref r : refs) {
			if (r.kind() != RefKind.DATA) {
				continue;
			}
			if (r.index() < 0 || r.index() >= remap.length || remap[r.index()] < 0) {
				return null;
			}
			any = true;
		}
		if (!any) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (WasmSections.Ref r : refs) {
			if (r.kind() != RefKind.DATA) {
				continue;
			}
			WasmSections.writeRaw(out, WasmSections.slice(entry, copied, r.start()));
			WasmSections.writeU(out, remap[r.index()]);
			copied = r.end();
		}
		WasmSections.writeRaw(out, WasmSections.slice(entry, copied, entry.length));
		return out.toByteArray();
	}

	static byte[] passive(byte[] bytes) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 1);
		WasmSections.writeU(out, bytes.length);
		WasmSections.writeRaw(out, bytes);
		return out.toByteArray();
	}

	// --- compressor ---

	static byte[] compress(byte[] in) {
		List<int[]> tokens = tokenize(in);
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

	static List<int[]> tokenize(byte[] in) {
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
			for (int chain = 0; candidate >= 0 && i - candidate <= WINDOW && chain < MAX_CHAIN; chain++) {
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

	static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16 | (in[i + 3] & 0xff) << 24;
		return (v * -1640531535) >>> 16;
	}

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
			// nodes: id -> left, right, freq, symbol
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

	static final class BitWriter {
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

	static final int LIT_CNT_OFF = 0;
	static final int LIT_SYM_OFF = 32;
	static final int DIST_CNT_OFF = 318;
	static final int DIST_CUR_OFF = 334;
	static final int DIST_SYM_OFF = 350;
	static final int TBL_SIZE = 381;

	static final int L_SRC = 0, L_DST = 1, L_LEN = 2, L_DIST = 3, L_X = 4, L_N = 5, L_BITS = 6, L_CUR = 7,
			L_CODE = 8, L_FIRST = 9, L_INDEX = 10, L_L = 11, L_SYM = 12, L_PHASE = 13, L_V = 14, L_EXTRA = 15,
			L_CN = 16, L_PC = 17, L_B = 18, L_ARR = 19, L_TBL = 20;
	static final int I32_LOCALS = 19;

	static byte[] decoderBody(int bytesType, int i32ArrType, int segment, int length, int base, int start) {
		ByteArrayOutputStream b = new UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(b);
		Deque<String> labels = new ArrayDeque<>();
		w.writeUnsignedLeb128(3);
		w.writeUnsignedLeb128(I32_LOCALS);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.write(0x63);
		w.writeSignedLeb128(bytesType);
		w.writeUnsignedLeb128(1);
		w.write(0x63);
		w.writeSignedLeb128(i32ArrType);

		// arr = array.new_data $bytes seg
		i32(w, 0);
		i32(w, length);
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_NEW_DATA);
		w.writeUnsignedLeb128(bytesType);
		w.writeUnsignedLeb128(segment);
		set(w, L_ARR);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.DATA_DROP);
		w.writeUnsignedLeb128(segment);
		// tbl = array.new_default $i32arr (two trees: litlen and dist)
		i32(w, TBL_SIZE);
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(i32ArrType);
		set(w, L_TBL);

		emitBuildTree(w, labels, bytesType, i32ArrType, 0, LIT_SYMS, 0, 16, 32);
		emitBuildTree(w, labels, bytesType, i32ArrType, LIT_SYMS, DIST_SYMS, DIST_CNT_OFF, DIST_CUR_OFF,
				DIST_SYM_OFF);

		if (DEBUG) {
			for (int i = 0; i < 16; i++) {
				i32(w, 60100 + 4 * i);
				get(w, L_TBL);
				i32(w, i);
				tblGet(w, i32ArrType);
				w.write(Instruction.I32_STORE, 0x02, 0x00);
				i32(w, 60200 + 4 * i);
				get(w, L_TBL);
				i32(w, DIST_CNT_OFF + i);
				tblGet(w, i32ArrType);
				w.write(Instruction.I32_STORE, 0x02, 0x00);
			}
			for (int i = 0; i < 8; i++) {
				i32(w, 60300 + 4 * i);
				get(w, L_TBL);
				i32(w, 32 + i);
				tblGet(w, i32ArrType);
				w.write(Instruction.I32_STORE, 0x02, 0x00);
			}
		}
		i32(w, BITSTREAM_OFF);
		set(w, L_SRC);
		i32(w, base);
		set(w, L_DST);
		i32(w, 0);
		set(w, L_BITS);
		i32(w, 0);
		set(w, L_CUR);
		i32(w, 0);
		set(w, L_PHASE);

		block(w, labels, "done");
		loop(w, labels, "seq");
		// decode one symbol into L_SYM
		i32(w, 1);
		set(w, L_L);
		i32(w, 0);
		set(w, L_CODE);
		i32(w, 0);
		set(w, L_FIRST);
		i32(w, 0);
		set(w, L_INDEX);
		block(w, labels, "found");
		loop(w, labels, "dbits");
		// nextBit into L_B
		get(w, L_BITS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		get(w, L_ARR);
		get(w, L_SRC);
		arrayGetU(w, bytesType);
		set(w, L_CUR);
		add(w, L_SRC, 1);
		i32(w, 8);
		set(w, L_BITS);
		end(w, labels);
		add(w, L_BITS, -1);
		get(w, L_CUR);
		get(w, L_BITS);
		w.write(Instruction.I32_SHR_U);
		i32(w, 1);
		w.write(Instruction.I32_AND);
		set(w, L_B);
		// code = (code << 1) | b
		get(w, L_CODE);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		get(w, L_B);
		w.write(Instruction.I32_OR);
		set(w, L_CODE);
		// cn = tbl[phase * 318 + l]
		get(w, L_TBL);
		get(w, L_PHASE);
		i32(w, DIST_CNT_OFF);
		w.write(Instruction.I32_MUL);
		get(w, L_L);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		set(w, L_CN);
		// if (unsigned)(code - first) < cn: sym = tbl[32+index+(code-first)]; br found
		get(w, L_CODE);
		get(w, L_FIRST);
		w.write(Instruction.I32_SUB);
		get(w, L_CN);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		get(w, L_TBL);
		get(w, L_PHASE);
		i32(w, DIST_CNT_OFF);
		w.write(Instruction.I32_MUL);
		i32(w, 32);
		w.write(Instruction.I32_ADD);
		get(w, L_INDEX);
		w.write(Instruction.I32_ADD);
		get(w, L_CODE);
		get(w, L_FIRST);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		set(w, L_SYM);
		br(w, labels, "found");
		end(w, labels);
		// first = (first + cn) << 1
		get(w, L_FIRST);
		get(w, L_CN);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		set(w, L_FIRST);
		// index += cn
		get(w, L_INDEX);
		get(w, L_CN);
		w.write(Instruction.I32_ADD);
		set(w, L_INDEX);
		add(w, L_L, 1);
		if (DEBUG) {
			get(w, L_L);
			i32(w, MAX_BITS + 1);
			w.write(Instruction.I32_GE_U);
			w.write(Instruction.IF, 0x40);
			labels.push("if");
			i32(w, 256);
			set(w, L_SYM);
			br(w, labels, "found");
			end(w, labels);
		}
		br(w, labels, "dbits");
		end(w, labels); // dbits
		end(w, labels); // found
		if (DEBUG) {
			// counter at 60012++
			i32(w, 60012);
			i32(w, 60012);
			w.write(Instruction.I32_LOAD, 0x02, 0x00);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
			// mem[60000] = sym
			i32(w, 60000);
			get(w, L_SYM);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
			// mem[60004] = l
			i32(w, 60004);
			get(w, L_L);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
			// mem[60008] = dst
			i32(w, 60008);
			get(w, L_DST);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
			// mem[60016] = src
			i32(w, 60016);
			get(w, L_SRC);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
		}

		// phase != 0: distance symbol
		get(w, L_PHASE);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		emitLiteralOrLength(w, labels, i32ArrType, bytesType);
		// note: emitLiteralOrLength may br seq/done, handled by caller labels
		w.write(Instruction.ELSE);
		i32(w, 0);
		set(w, L_PHASE);
		emitDistanceAndCopy(w, labels, i32ArrType, bytesType);
		end(w, labels);
		br(w, labels, "seq");
		end(w, labels); // seq
		end(w, labels); // done

		if (start >= 0) {
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(start);
		}
		w.write(Instruction.END);
		return b.toByteArray();
	}

	// Builds one canonical tree's counts, cursors and sorted symbols in tbl.
	static void emitBuildTree(WasmWriter w, Deque<String> labels, int bytesType, int i32ArrType, int arrBase,
			int symCount, int cntOff, int curOff, int symOff) {
		// count lengths
		i32(w, 0);
		set(w, L_L);
		block(w, labels, "cEnd");
		loop(w, labels, "cLoop");
		get(w, L_L);
		i32(w, symCount);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "cEnd");
		get(w, L_ARR);
		i32(w, arrBase);
		get(w, L_L);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, L_LEN);
		get(w, L_LEN);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		get(w, L_TBL);
		i32(w, cntOff);
		get(w, L_LEN);
		w.write(Instruction.I32_ADD);
		get(w, L_TBL);
		i32(w, cntOff);
		get(w, L_LEN);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		tblSet(w, i32ArrType);
		end(w, labels);
		add(w, L_L, 1);
		br(w, labels, "cLoop");
		end(w, labels);
		end(w, labels);
		// starts
		i32(w, 0);
		set(w, L_PC);
		i32(w, 1);
		set(w, L_L);
		block(w, labels, "sEnd");
		loop(w, labels, "sLoop");
		get(w, L_L);
		i32(w, MAX_BITS);
		w.write(Instruction.I32_GT_U);
		brIf(w, labels, "sEnd");
		get(w, L_TBL);
		i32(w, curOff);
		get(w, L_L);
		w.write(Instruction.I32_ADD);
		get(w, L_PC);
		tblSet(w, i32ArrType);
		get(w, L_PC);
		get(w, L_TBL);
		i32(w, cntOff);
		get(w, L_L);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		w.write(Instruction.I32_ADD);
		set(w, L_PC);
		add(w, L_L, 1);
		br(w, labels, "sLoop");
		end(w, labels);
		end(w, labels);
		// fill symbols
		i32(w, 0);
		set(w, L_L);
		block(w, labels, "fEnd");
		loop(w, labels, "fLoop");
		get(w, L_L);
		i32(w, symCount);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "fEnd");
		get(w, L_ARR);
		i32(w, arrBase);
		get(w, L_L);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, L_LEN);
		get(w, L_LEN);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		// pc = tbl[curOff + len]
		get(w, L_TBL);
		i32(w, curOff);
		get(w, L_LEN);
		w.write(Instruction.I32_ADD);
		tblGet(w, i32ArrType);
		set(w, L_PC);
		// tbl[symOff + pc] = l
		get(w, L_TBL);
		i32(w, symOff);
		get(w, L_PC);
		w.write(Instruction.I32_ADD);
		get(w, L_L);
		tblSet(w, i32ArrType);
		// tbl[curOff + len] = pc + 1
		get(w, L_TBL);
		i32(w, curOff);
		get(w, L_LEN);
		w.write(Instruction.I32_ADD);
		get(w, L_PC);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		tblSet(w, i32ArrType);
		end(w, labels);
		add(w, L_L, 1);
		br(w, labels, "fLoop");
		end(w, labels);
		end(w, labels);
	}

	static void emitLiteralOrLength(WasmWriter w, Deque<String> labels, int i32ArrType, int bytesType) {
		// if sym < 256: store8 dst sym; dst++; br seq
		get(w, L_SYM);
		i32(w, 256);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		get(w, L_DST);
		get(w, L_SYM);
		w.write(Instruction.I32_STORE8);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(0);
		add(w, L_DST, 1);
		br(w, labels, "seq");
		end(w, labels);
		// if sym == 256: br done
		get(w, L_SYM);
		i32(w, 256);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		br(w, labels, "done");
		end(w, labels);
		// len = arr[LBASE + sym - 257] + 3
		get(w, L_ARR);
		i32(w, LBASE_OFF);
		get(w, L_SYM);
		i32(w, 257);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		set(w, L_LEN);
		// extra = arr[LEXTRA + sym - 257]
		get(w, L_ARR);
		i32(w, LEXTRA_OFF);
		get(w, L_SYM);
		i32(w, 257);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, L_EXTRA);
		emitReadExtra(w, labels, bytesType);
		get(w, L_LEN);
		get(w, L_V);
		w.write(Instruction.I32_ADD);
		set(w, L_LEN);
		i32(w, 1);
		set(w, L_PHASE);
	}

	static void emitDistanceAndCopy(WasmWriter w, Deque<String> labels, int i32ArrType, int bytesType) {
		// dist base low | high << 8 from arr[DBASE_LO/HI + sym]
		get(w, L_ARR);
		i32(w, DBASE_LO_OFF);
		get(w, L_SYM);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		get(w, L_ARR);
		i32(w, DBASE_HI_OFF);
		get(w, L_SYM);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		i32(w, 8);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		set(w, L_DIST);
		// extra = arr[DEXTRA + sym]
		get(w, L_ARR);
		i32(w, DEXTRA_OFF);
		get(w, L_SYM);
		w.write(Instruction.I32_ADD);
		arrayGetU(w, bytesType);
		set(w, L_EXTRA);
		emitReadExtra(w, labels, bytesType);
		get(w, L_DIST);
		get(w, L_V);
		w.write(Instruction.I32_ADD);
		set(w, L_DIST);
		// overlap-doubling memory.copy
		loop(w, labels, "match");
		get(w, L_DIST);
		get(w, L_LEN);
		get(w, L_DIST);
		get(w, L_LEN);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		set(w, L_N);
		get(w, L_DST);
		get(w, L_DST);
		get(w, L_DIST);
		w.write(Instruction.I32_SUB);
		get(w, L_N);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00);
		w.write(0x00);
		get(w, L_DST);
		get(w, L_N);
		w.write(Instruction.I32_ADD);
		set(w, L_DST);
		get(w, L_LEN);
		get(w, L_N);
		w.write(Instruction.I32_SUB);
		set(w, L_LEN);
		get(w, L_DIST);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		set(w, L_DIST);
		get(w, L_LEN);
		brIf(w, labels, "match");
		end(w, labels);
	}

	// reads L_EXTRA bits LSB-first into L_V
	static void emitReadExtra(WasmWriter w, Deque<String> labels, int bytesType) {
		i32(w, 0);
		set(w, L_V);
		i32(w, 0);
		set(w, L_X);
		block(w, labels, "xEnd");
		loop(w, labels, "xLoop");
		get(w, L_X);
		get(w, L_EXTRA);
		w.write(Instruction.I32_GE_U);
		brIf(w, labels, "xEnd");
		// nextBit into b
		get(w, L_BITS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		labels.push("if");
		get(w, L_ARR);
		get(w, L_SRC);
		arrayGetU(w, bytesType);
		set(w, L_CUR);
		add(w, L_SRC, 1);
		i32(w, 8);
		set(w, L_BITS);
		end(w, labels);
		add(w, L_BITS, -1);
		get(w, L_CUR);
		get(w, L_BITS);
		w.write(Instruction.I32_SHR_U);
		i32(w, 1);
		w.write(Instruction.I32_AND);
		set(w, L_B);
		get(w, L_V);
		get(w, L_B);
		get(w, L_X);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		set(w, L_V);
		add(w, L_X, 1);
		br(w, labels, "xLoop");
		end(w, labels);
		end(w, labels);
	}

	static void arrayGetU(WasmWriter w, int bytesType) {
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(bytesType);
	}

	static void tblGet(WasmWriter w, int i32ArrType) {
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(i32ArrType);
	}

	static void tblSet(WasmWriter w, int i32ArrType) {
		w.write(Instruction.GC_PREFIX);
		w.writeUnsignedLeb128(Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(i32ArrType);
	}

	static void block(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.BLOCK, 0x40);
		labels.push(name);
	}

	static void loop(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.LOOP, 0x40);
		labels.push(name);
	}

	static void end(WasmWriter w, Deque<String> labels) {
		w.write(Instruction.END);
		labels.pop();
	}

	static void br(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(depth(labels, name));
	}

	static void brIf(WasmWriter w, Deque<String> labels, String name) {
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(depth(labels, name));
	}

	static int depth(Deque<String> labels, String name) {
		int d = 0;
		for (String s : labels) {
			if (name.equals(s)) {
				return d;
			}
			d++;
		}
		throw new IllegalStateException("no label " + name + " in " + labels);
	}

	static void add(WasmWriter w, int local, int delta) {
		get(w, local);
		i32(w, delta);
		w.write(Instruction.I32_ADD);
		set(w, local);
	}

	static void get(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	static void set(WasmWriter w, int local) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}


	// --- table-driven decoder: one 15-bit lookup table per tree ---

	static final int TABLE_BITS = 15;
	static final int TABLE_SIZE = 1 << TABLE_BITS;
	static final int T_SCRATCH = TABLE_SIZE * 2;
	static final int TABLE_ENTRIES = T_SCRATCH + 32;

	static final int TL_SRC = 0, TL_DST = 1, TL_BITS = 2, TL_BUF = 3, TL_SYM = 4, TL_LEN = 5, TL_DIST = 6,
			TL_EXTRA = 7, TL_V = 8, TL_X = 9, TL_N = 10, TL_CUR = 11, TL_B = 12, TL_IDX = 13, TL_ENTRY = 14,
			TL_PHASE = 15, TL_S = 16, TL_CODE = 17;
	static final int TL_I32_LOCALS = 18;
	static final int TL_ARR = 18, TL_TBL = 19;

	static byte[] decoderBodyTable(int bytesType, int i32ArrType, int segment, int length, int base, int start) {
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
	static void emitBuildTable(WasmWriter w, Deque<String> labels, int bytesType, int i32ArrType, int arrBase,
			int symCount, int tableBase) {
		// clear the scratch counts and next codes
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

	static void emitDecodeSymbol(WasmWriter w, Deque<String> labels, int bytesType, int i32ArrType, int length) {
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

	static void emitReadExtraTable(WasmWriter w, Deque<String> labels, int bytesType, int length) {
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

	static void emitLiteralOrLengthTable(WasmWriter w, Deque<String> labels, int i32ArrType, int bytesType,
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

	static void emitDistanceAndCopyTable(WasmWriter w, Deque<String> labels, int i32ArrType, int bytesType,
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

}
