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
	public static final int MIN_SAVING = 16 * 1024;

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_START = 8;

	private static final int SEC_DATA_COUNT = 12;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	/** A gap of this many bytes between active segments splits them into runs. */
	static final int CLUSTER_GAP = 65536;

	private static final int MIN_MATCH = 4;

	private static final int WINDOW = 65535;

	private static final int MAX_CHAIN = 32;

	private WasmDataPack() {
	}

	/** One data segment: its mode, where an active one is written, and its bytes. */
	private record Segment(boolean active, int offset, byte[] bytes) {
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

		// The passive segments keep their order, compacted to the front: the packed one
		// follows the kept active segments at the end. Every data index a body names is
		// renumbered with them.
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
			byte @Nullable [] rewritten = remapData(entry, remap);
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
	 * The span packed: the run of active segments no gap of {@link #CLUSTER_GAP} or more
	 * interrupts holding the most bytes. A gap inside it is written as the zeros it held;
	 * one outside it is never written, so the decoder touches no byte another module
	 * sharing an imported memory may have written meanwhile (a component's adapter keeps
	 * its own in the pages below the program's data).
	 * @return {lo, hi}, or null when no segment is active
	 */
	private static int @Nullable [] cluster(List<Segment> segments) {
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

	private static boolean inside(Segment s, int lo, int hi) {
		return s.active() && s.offset() >= lo && s.offset() + s.bytes().length <= hi;
	}

	private static byte[] active(Segment s) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 0);
		out.write(0x41);
		WasmSections.writeS(out, s.offset());
		out.write(0x0B);
		WasmSections.writeU(out, s.bytes().length);
		WasmSections.writeRaw(out, s.bytes());
		return out.toByteArray();
	}

	// Active mode-0 segments with an i32.const offset and passive ones; anything else is
	// left alone (null).
	private static @Nullable List<Segment> parseData(byte[] payload) {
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

	// One code entry with every data index it names rewritten; the entry itself when it
	// names none, null when one names something outside the remapped passive segments.
	private static byte @Nullable [] remapData(byte[] entry, int[] remap) {
		List<WasmSections.Ref> refs = WasmSections.scanFinishedBody(entry);
		boolean any = false;
		for (WasmSections.Ref r : refs) {
			if (r.kind() != WasmSections.RefKind.DATA) {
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
			if (r.kind() != WasmSections.RefKind.DATA) {
				continue;
			}
			WasmSections.writeRaw(out, WasmSections.slice(entry, copied, r.start()));
			WasmSections.writeU(out, remap[r.index()]);
			copied = r.end();
		}
		WasmSections.writeRaw(out, WasmSections.slice(entry, copied, entry.length));
		return out.toByteArray();
	}

	private static byte[] passive(byte[] bytes) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 1);
		WasmSections.writeU(out, bytes.length);
		WasmSections.writeRaw(out, bytes);
		return out.toByteArray();
	}

	/**
	 * The LZ77 sequences of {@code in}: greedy, the longest match among the last
	 * {@link #MAX_CHAIN} places a hash of four bytes was seen within {@link #WINDOW}.
	 * @param in the bytes
	 * @return their sequences
	 */
	static byte[] compress(byte[] in) {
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
			for (int chain = 0; candidate >= 0 && i - candidate <= WINDOW && chain < MAX_CHAIN; chain++) {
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
