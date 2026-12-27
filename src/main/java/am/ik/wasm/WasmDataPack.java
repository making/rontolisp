package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FuncType;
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
 * sequence's literals out of the segment where they lie ({@code memory.init}) and a match
 * with {@code memory.copy}, doubling the copied span while a match overlaps itself.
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

	private static final int MIN_MATCH = 4;

	private static final int WINDOW = 65535;

	/** The places a match is looked for at, per position. */
	private static final int MAX_CHAIN = 256;

	/** The lengths priced at each end of a match longer than twice as many. */
	private static final int PRICED = 64;

	private WasmDataPack() {
	}

	/**
	 * Packs the module's active data segments where that pays.
	 * @param module a finished core module
	 * @return the packed module, or the input itself
	 */
	public static byte[] pack(byte[] module) {
		DataPackSegments.@Nullable Image image = DataPackSegments.image(module);
		if (image == null) {
			return module;
		}
		byte[] packed = compress(image.bytes());
		DataPackSegments.Rebuild rebuild = image.rebuild(packed);
		int voidType = rebuild.type(new byte[] { 0x60, 0x00, 0x00 },
				def -> def instanceof FuncType f && f.params().isEmpty() && f.results().isEmpty());
		int bytesType = rebuild.type(new byte[] { 0x5E, 0x78, 0x01 },
				def -> def instanceof ArrayType a && a.elem().storage().code() == 0x78);
		int decoder = rebuild.firstFunction();
		rebuild.function(voidType,
				decoderBody(bytesType, rebuild.segment(), packed.length, image.lo(), rebuild.start()));
		return rebuild.module(decoder);
	}

	/**
	 * Packs the module's active data segments at the size levels: the Huffman-coded
	 * alternative of {@code WasmHuffmanDataPack} is built too and the smaller raw module
	 * of the two is returned, this one on a tie. Its decoder is a kilobyte larger, so a
	 * small module whose LZ4 stream is already small keeps LZ4.
	 * @param module a finished core module
	 * @param smallest {@code true} where the module's bytes are what is asked for; every
	 * other compile packs as {@link #pack(byte[])} does
	 * @return the packed module, or the input itself
	 */
	public static byte[] pack(byte[] module, boolean smallest) {
		if (!smallest) {
			return pack(module);
		}
		// the two packs read the module and write nothing: each on a thread of its own
		byte[][] packs = new byte[2][];
		WasmParallel.forEach(2, WasmParallel.threads(),
				which -> packs[which] = which == 0 ? pack(module) : WasmHuffmanDataPack.pack(module));
		byte[] lz4 = packs[0];
		byte[] huffman = packs[1];
		return huffman.length < lz4.length ? huffman : lz4;
	}

	/**
	 * The LZ77 sequences of {@code in} that cost the least, from the last byte back: at
	 * each place the cheaper of a literal and of a length of its longest match, by the
	 * bytes {@link #sequence} writes for the rest.
	 * @param in the bytes
	 * @return their sequences
	 */
	static byte[] compress(byte[] in) {
		int n = in.length;
		int[] length = new int[n];
		int[] distance = new int[n];
		longestMatches(in, length, distance);
		// the bytes of the sequences from a place on, the last one's token among them,
		// and the literals they start with
		int[] cost = new int[n + 1];
		int[] literals = new int[n + 1];
		cost[n] = 1;
		for (int i = n - 1; i >= 0; i--) {
			int run = literals[i + 1] + 1;
			int best = cost[i + 1] + 1 + (run >= 15 && (run - 15) % 255 == 0 ? 1 : 0);
			int taken = 0;
			int longest = length[i];
			for (int match = longest; match >= MIN_MATCH; match--) {
				int extended = match - MIN_MATCH - 15;
				int priced = cost[i + match] + 3 + (extended < 0 ? 0 : 1 + extended / 255);
				// a tie goes to the match: the literals before it count anew
				if (priced <= best) {
					best = priced;
					taken = match;
				}
				if (match == longest - PRICED && match > MIN_MATCH + PRICED) {
					match = MIN_MATCH + PRICED;
				}
			}
			cost[i] = best;
			literals[i] = taken == 0 ? run : 0;
			length[i] = taken;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int anchor = 0;
		for (int i = 0; i < n;) {
			if (length[i] == 0) {
				i++;
				continue;
			}
			sequence(out, in, anchor, i - anchor, distance[i], length[i]);
			i += length[i];
			anchor = i;
		}
		sequence(out, in, anchor, n - anchor, 0, 0);
		return out.toByteArray();
	}

	/** The longest match of each place among {@link #MAX_CHAIN} before it, 0 for none. */
	private static void longestMatches(byte[] in, int[] length, int[] distance) {
		int n = in.length;
		int[] head = new int[1 << 16];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		for (int i = 0; i + MIN_MATCH <= n; i++) {
			// the match before goes on here, a byte shorter
			int best = i > 0 && length[i - 1] > MIN_MATCH ? length[i - 1] - 1 : MIN_MATCH - 1;
			int away = i > 0 ? distance[i - 1] : 0;
			int h = hash(in, i);
			int candidate = head[h];
			for (int chain = 0; candidate >= 0 && i - candidate <= WINDOW && chain < MAX_CHAIN
					&& i + best < n; chain++) {
				if (in[candidate + best] == in[i + best]) {
					int len = 0;
					while (i + len < n && in[candidate + len] == in[i + len]) {
						len++;
					}
					if (len > best) {
						best = len;
						away = i - candidate;
					}
				}
				candidate = prev[candidate];
			}
			prev[i] = head[h];
			head[h] = i;
			if (best >= MIN_MATCH) {
				length[i] = best;
				distance[i] = away;
			}
		}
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
	 * The decoder: the packed segment as a byte array, then each sequence's literals by
	 * {@code memory.init} -- a sequence of none writes nothing -- and its match by
	 * {@code memory.copy}, and last the start function the module had.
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
		// the literals, out of the segment where they lie
		get(w, len);
		w.write(Instruction.IF, 0x40);
		get(w, dst);
		get(w, src);
		get(w, len);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_INIT);
		w.writeUnsignedLeb128(segment);
		w.write(0x00);
		get(w, dst);
		get(w, len);
		w.write(Instruction.I32_ADD);
		set(w, dst);
		get(w, src);
		get(w, len);
		w.write(Instruction.I32_ADD);
		set(w, src);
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
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.DATA_DROP);
		w.writeUnsignedLeb128(segment);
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
