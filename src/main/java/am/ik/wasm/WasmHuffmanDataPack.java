package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A module's initial linear memory packed as LZ77 tokens over the whole image, coded with
 * canonical Huffman codes that change by block, decoding in wasm where the image stands:
 * the pack the size levels take where its module is smaller than {@code WasmDataPack}'s.
 * <p>
 * <b>The tokens.</b> A token is a literal or a match of 2 to {@link #MAX_MATCH} bytes at
 * a distance of up to {@link #MAX_DISTANCE}: the whole image is the window. A match names
 * its distance in full or as one of the {@link #REPEATS} distances used last, the most
 * recent first, no distance twice; a block starts with none.
 * <p>
 * <b>A block</b> starts at a byte and holds its own codes. Bits are read from each byte's
 * low end. A code is canonical (RFC 1951 section 3.2.2: shorter lengths first, symbols of
 * one length in order) and read from its first bit; a number of plain bits is read as an
 * integer, low bit first. The block is:
 * <ol>
 * <li>{@link #PRE_SYMBOLS} lengths of three bits: the code of the lengths that
 * follow;</li>
 * <li>the lengths of the main code's {@link #MAIN_SYMBOLS} symbols, then of the distance
 * code's, as symbols of that first code: 0 to 12 a length, 13 a run of 3 to 10 zeros
 * (three bits), 14 one of 11 to 138 (seven bits), 15 the length before again 3 to 6 times
 * (two bits);</li>
 * <li>the tokens, each a symbol of the main code: 0 to 255 a literal, 256 the block's
 * end, then {@link #LENGTH_SLOTS} length slots of a match at a distance told in full and
 * as many for each distance kept. A slot under 8 is its value; a later slot {@code s} has
 * {@code (s >> 2) - 1} plain bits behind {@code (4 | s & 3)} shifted by as many. A length
 * is two more than its value. A distance told in full is a symbol of the distance code, a
 * slot of the same kind, and one more than its value.</li>
 * </ol>
 * No code is longer than {@link #MAIN_BITS}, {@link #DISTANCE_BITS} and {@link #PRE_BITS}
 * bits, so a decoder reads a symbol by one look into a table of that many bits.
 * <p>
 * <b>The stream</b> is the blocks, then the image's last bytes as they are, at least
 * {@link #TAIL} of them. It is decoded in place: copied to the end of the image's span,
 * where those last bytes then stand, and read from there while the image is written from
 * the span's start. The decoder holds 56 to 63 bits it read eight bytes at a time, so a
 * token's bytes are written under the place the next bits are read from; the encoder ends
 * the blocks where the tokens after would be written over bits not yet read (an image
 * whose end does not compress), and the rest is the bytes as they are.
 * <p>
 * The decoder is three functions: the start function, one building a code's table, and
 * one decoding a block, called for each. An engine that compiles a function again,
 * optimized, once it has run for a while takes the optimized one at a call, never inside
 * a loop, so no block is longer than {@link #MAX_BLOCK} tokens.
 * <p>
 * The segment layout, the span packed and its renumbering are {@link DataPackSegments}'s.
 */
final class WasmHuffmanDataPack {

	/** The longest code of the main alphabet, and the bits of its table's index. */
	static final int MAIN_BITS = 11;

	static final int DISTANCE_BITS = 9;

	static final int PRE_BITS = 7;

	/** The distances a match may name without telling them. */
	static final int REPEATS = 4;

	/** The length slots of each kind of match. */
	static final int LENGTH_SLOTS = 32;

	/** The literals and the end of a block: what the main alphabet starts with. */
	static final int LITERALS = 257;

	static final int END_OF_BLOCK = 256;

	static final int MAIN_SYMBOLS = LITERALS + (1 + REPEATS) * LENGTH_SLOTS;

	/** The symbols of the code the lengths are written in. */
	static final int PRE_SYMBOLS = 16;

	private static final int ZEROS_SHORT = 13;

	private static final int ZEROS_LONG = 14;

	private static final int AGAIN = 15;

	/** The shortest match told with its distance, and at a distance kept. */
	private static final int MIN_MATCH = 3;

	private static final int MIN_REPEAT = 2;

	/** The longest match: two more than the last length slot's last value. */
	static final int MAX_MATCH = 2 + 511;

	/**
	 * The farthest a match reaches: a distance's plain bits and codes stay in one read.
	 */
	static final int MAX_DISTANCE = 1 << 25;

	/** The image's last bytes the stream holds as they are, at the least. */
	static final int TAIL = 16;

	/** A match this long ends the search for a longer one, and is taken whole. */
	private static final int NICE_MATCH = 128;

	/**
	 * The places a search walks per position: of the first parse, and of a priced one.
	 */
	private static final int FIRST_CHAIN = 32;

	private static final int MAX_CHAIN = 256;

	/** The parses by prices behind the first. */
	private static final int PASSES = 2;

	/**
	 * The matches kept for the priced parses at the most, to a place of the image: 64
	 * bytes a place. An image of more is one whose parses each find their own.
	 */
	static final int MATCHES_KEPT = 8;

	/** An image below this many bytes has its matches found on one thread. */
	private static final int SMALL_IMAGE = 1 << 16;

	/** The bytes a priced parse looks over before it settles their tokens. */
	private static final int REACH = 1 << 15;

	/** What a symbol the parse before never used costs past the longest code. */
	private static final int UNSEEN = 2;

	/** The tokens a block is made of at the least, unless the image has fewer. */
	private static final int UNIT = 512;

	/** The tokens of a block at the most. */
	static final int MAX_BLOCK = 16384;

	private WasmHuffmanDataPack() {
	}

	/**
	 * Packs the module's active data segments where that saves at least
	 * {@link DataPackSegments#MIN_SAVING}.
	 * @param module a finished core module
	 * @return the packed module, or the input itself
	 */
	static byte[] pack(byte[] module) {
		DataPackSegments.@Nullable Image image = DataPackSegments.image(module);
		if (image == null) {
			return module;
		}
		@Nullable Packed packed = compress(image.bytes());
		if (packed == null) {
			return module;
		}
		DataPackSegments.Rebuild rebuild = image.rebuild(packed.stream());
		int voidType = rebuild.type(new byte[] { 0x60, 0x00, 0x00 },
				def -> def instanceof FuncType f && f.params().isEmpty() && f.results().isEmpty());
		int tableType = rebuild.type(new byte[] { 0x5E, 0x7F, 0x01 },
				def -> def instanceof ArrayType a && a.elem().storage().code() == 0x7F && a.elem().mutable());
		// (func (param (ref null $table) i32 i32) (result i64)): a block decoded
		int blockType = rebuild.type(function(tableType, 2, 0x7E));
		// (func (param (ref null $table) i32 i32 i32 i32 i32 i32)): a code's table built
		int buildType = rebuild.type(function(tableType, 6, -1));
		int decoder = rebuild.firstFunction();
		int length = packed.stream().length;
		int from = image.hi() - length;
		int end = image.hi() - packed.tail();
		int distances = distanceSlots(image.bytes().length);
		rebuild.function(voidType, decoderBody(tableType, rebuild.segment(), length, from, image.lo(), end,
				rebuild.start(), decoder + 1, distances));
		rebuild.function(blockType, blockBody(tableType, decoder + 2, distances));
		rebuild.function(buildType, buildBody(tableType));
		return rebuild.module(decoder);
	}

	private static byte[] function(int tableType, int ints, int result) {
		ByteArrayOutputStream type = new UnsynchronizedByteArrayOutputStream();
		type.write(0x60);
		WasmSections.writeU(type, 1 + ints);
		type.write(0x63);
		WasmSections.writeS(type, tableType);
		for (int i = 0; i < ints; i++) {
			type.write(0x7F);
		}
		if (result < 0) {
			WasmSections.writeU(type, 0);
		}
		else {
			WasmSections.writeU(type, 1);
			type.write(result);
		}
		return type.toByteArray();
	}

	// --- the format's numbers ---

	/** The slot of a value: its own under 8, then four an octave. */
	static int slot(int value) {
		if (value < 8) {
			return value;
		}
		int bits = 29 - Integer.numberOfLeadingZeros(value);
		return ((bits + 1) << 2) | ((value >>> bits) & 3);
	}

	/** The plain bits behind a slot. */
	static int slotBits(int slot) {
		return slot < 8 ? 0 : (slot >>> 2) - 1;
	}

	/** The least value of a slot. */
	static int slotBase(int slot) {
		return slot < 8 ? slot : (4 | (slot & 3)) << ((slot >>> 2) - 1);
	}

	/** The symbols of the distance code of an image of {@code length} bytes. */
	static int distanceSlots(int length) {
		return slot(Math.max(1, Math.min(length, MAX_DISTANCE)) - 1) + 1;
	}

	// --- the encoder ---

	/**
	 * A stream and the count of the image's last bytes it holds as they are.
	 */
	record Packed(byte[] stream, int tail) {
	}

	/**
	 * The stream of an image.
	 * @param image the bytes
	 * @return the stream, or null where no token can be decoded in place: an image of
	 * {@link #TAIL} bytes or fewer, or one whose blocks would be as long as their bytes
	 */
	static @Nullable Packed compress(byte[] image) {
		return compress(image, image.length < SMALL_IMAGE ? 1 : WasmParallel.threads(), MATCHES_KEPT);
	}

	/**
	 * The stream of an image, as {@link #compress(byte[])}: the same stream whatever the
	 * threads and whether the matches are kept.
	 * @param image the bytes
	 * @param threads the threads the matches of the priced parses are found on
	 * @param matchesKept the matches kept for those parses at the most, to a place of the
	 * image ({@link #MATCHES_KEPT} in a compile): past it each parse finds its own
	 * @return the stream, or null
	 */
	static @Nullable Packed compress(byte[] image, int threads, int matchesKept) {
		int coded = image.length - TAIL;
		if (coded <= 0) {
			return null;
		}
		int distances = distanceSlots(image.length);
		Finder finder = new Finder(image, coded);
		// the first parse and the matches of the priced ones read the finder and write
		// nothing of each other's: side by side
		Tokens[] firstParse = new Tokens[1];
		List<List<int[]>> firstBlocks = new ArrayList<>(1);
		firstBlocks.add(List.of());
		@Nullable Matches[] found = new Matches[1];
		WasmParallel.forEach(2, threads, which -> {
			if (which == 0) {
				firstParse[0] = tokens(image, coded, finder);
				firstBlocks.set(0, blocks(firstParse[0], distances));
			}
			else {
				found[0] = Matches.of(finder, coded, threads, matchesKept);
			}
		});
		Tokens tokens = firstParse[0];
		List<int[]> blocks = firstBlocks.get(0);
		@Nullable Matches matches = found[0];
		for (int pass = 0; pass < PASSES; pass++) {
			tokens = priced(image, coded, new Prices(tokens, blocks, distances), finder, matches);
			blocks = blocks(tokens, distances);
		}
		BitWriter out = new BitWriter();
		// What the tokens written so far need of the room in front of the stream: the
		// most a token's last byte lies past the byte its first bit is read from, less
		// the seven bytes read ahead; and the most a block's last byte lies past the
		// block's own end.
		long need = Long.MIN_VALUE;
		// The last token behind which the stream may end: {tokens, bits, bytes written,
		// the end's code, its length}.
		long[] last = null;
		int[] kept = new int[REPEATS];
		int at = 0;
		for (int[] block : blocks) {
			Codes codes = codes(tokens, block[0], block[1], distances);
			long start = out.bits();
			codes.header(out);
			Arrays.fill(kept, 0);
			for (int i = block[0]; i < block[1]; i++) {
				long first = out.bits();
				int length = tokens.length[i];
				if (length == 0) {
					out.code(codes.main, codes.mainLengths, tokens.distance[i]);
					at++;
				}
				else {
					int distance = tokens.distance[i];
					int kind = kind(kept, distance);
					int slot = slot(length - 2);
					out.code(codes.main, codes.mainLengths, LITERALS + kind * LENGTH_SLOTS + slot);
					out.plain(length - 2 - slotBase(slot), slotBits(slot));
					if (kind == 0) {
						int distanceSlot = slot(distance - 1);
						out.code(codes.distance, codes.distanceLengths, distanceSlot);
						out.plain(distance - 1 - slotBase(distanceSlot), slotBits(distanceSlot));
					}
					at += length;
				}
				need = Math.max(need, at - (start / 8 + (first - start + 7) / 8) - 7);
				int endLength = codes.mainLengths[END_OF_BLOCK];
				if (need <= at - (out.bits() + endLength + 7) / 8) {
					last = new long[] { i + 1, out.bits(), at, codes.main[END_OF_BLOCK], endLength };
				}
			}
			out.code(codes.main, codes.mainLengths, END_OF_BLOCK);
			out.align();
			need = Math.max(need, at - out.bits() / 8);
		}
		if (last == null) {
			return null;
		}
		byte[] blocksBytes;
		if (last[0] == tokens.count) {
			blocksBytes = out.bytes();
		}
		else {
			BitWriter cut = out.cut(last[1]);
			cut.plain((int) last[3], (int) last[4]);
			cut.align();
			blocksBytes = cut.bytes();
		}
		int written = (int) last[2];
		if (blocksBytes.length >= written) {
			return null;
		}
		byte[] stream = Arrays.copyOf(blocksBytes, blocksBytes.length + image.length - written);
		System.arraycopy(image, written, stream, blocksBytes.length, image.length - written);
		return new Packed(stream, image.length - written);
	}

	/**
	 * What a match at {@code distance} is told as, the distances kept moved as the
	 * decoder moves them: 0 its distance in full, else one more than its place among the
	 * kept ones.
	 */
	private static int kind(int[] kept, int distance) {
		int place = 0;
		while (place < REPEATS && kept[place] != distance) {
			place++;
		}
		boolean found = place < REPEATS;
		for (int i = found ? place : REPEATS - 1; i > 0; i--) {
			kept[i] = kept[i - 1];
		}
		kept[0] = distance;
		return found ? place + 1 : 0;
	}

	/** The tokens of a parse: a length of 0 a literal, its byte where the distance is. */
	private static final class Tokens {

		int count;

		int[] length = new int[1 << 12];

		int[] distance = new int[1 << 12];

		void add(int length, int distance) {
			if (this.count == this.length.length) {
				this.length = Arrays.copyOf(this.length, this.count * 2);
				this.distance = Arrays.copyOf(this.distance, this.count * 2);
			}
			this.length[this.count] = length;
			this.distance[this.count] = distance;
			this.count++;
		}

	}

	/**
	 * The first parse of the first {@code n} bytes, which the priced ones start from: at
	 * each place the longest match the finder gives; a match at a distance kept is taken
	 * where it is no more than two bytes shorter, being told in a few bits; a literal is
	 * taken where the next byte starts a match more than one byte longer.
	 */
	private static Tokens tokens(byte[] in, int n, Finder finder) {
		Tokens tokens = new Tokens();
		int[] found = new int[2 * (FIRST_CHAIN + 1)];
		int[] kept = new int[REPEATS];
		int i = 0;
		while (i < n) {
			int limit = Math.min(MAX_MATCH, n - i);
			int count = finder.find(i, limit, FIRST_CHAIN, found);
			int best = count == 0 ? 0 : found[2 * count - 2];
			int distance = count == 0 ? 0 : found[2 * count - 1];
			int repeated = 0;
			int repeatedAt = 0;
			for (int k = 0; k < REPEATS && kept[k] != 0; k++) {
				int length = 0;
				while (length < limit && in[i + length - kept[k]] == in[i + length]) {
					length++;
				}
				if (length > repeated) {
					repeated = length;
					repeatedAt = kept[k];
				}
			}
			boolean again = repeated >= MIN_REPEAT && repeated + 2 >= best;
			if (again) {
				best = repeated;
				distance = repeatedAt;
			}
			else if (best == MIN_MATCH && distance > 4096) {
				// a short match far away costs more than its literals
				best = 0;
			}
			if (best >= MIN_REPEAT && !again && best < NICE_MATCH && i + 1 < n) {
				int next = finder.find(i + 1, Math.min(MAX_MATCH, n - i - 1), FIRST_CHAIN, found);
				if (next > 0 && found[2 * next - 2] > best + 1) {
					best = 0;
				}
			}
			if (best < MIN_REPEAT) {
				tokens.add(0, in[i] & 0xff);
				i++;
				continue;
			}
			tokens.add(best, distance);
			i += best;
			kind(kept, distance);
		}
		return tokens;
	}

	/**
	 * The places a match may start at, for every place of the image: the nearest place
	 * before it whose three bytes hash alike, and the places before it whose four do in a
	 * chain, the nearest first. A parse asks at a place with every place before it
	 * weighed or passed over, so what {@link #find} answers is of the image alone,
	 * whichever parse asks, on whatever thread.
	 */
	private static final class Finder {

		private final byte[] in;

		/** The nearest place before each whose three bytes hash alike, or -1. */
		private final int[] three;

		/** The nearest place before each whose four bytes hash alike, or -1. */
		private final int[] four;

		Finder(byte[] in, int n) {
			this.in = in;
			this.three = new int[n];
			this.four = new int[n];
			int[] lastThree = new int[1 << 16];
			int[] lastFour = new int[1 << 18];
			Arrays.fill(lastThree, -1);
			Arrays.fill(lastFour, -1);
			for (int i = 0; i < n; i++) {
				this.three[i] = -1;
				this.four[i] = -1;
				if (i + 3 <= n) {
					int h = hash(i, 3) >>> 2;
					this.three[i] = lastThree[h];
					lastThree[h] = i;
				}
				if (i + 4 <= n) {
					int h = hash(i, 4);
					this.four[i] = lastFour[h];
					lastFour[h] = i;
				}
			}
		}

		/**
		 * The matches at {@code i} of {@link #MIN_MATCH} to {@code limit} bytes worth
		 * weighing: from the nearest place on, each one longer than all nearer ones.
		 * @param i the place
		 * @param limit the longest match there
		 * @param chain the places of the chain walked at the most
		 * @param found receives a length and a distance for each match:
		 * {@code 2 * (chain + 1)} at the least
		 * @return how many
		 */
		int find(int i, int limit, int chain, int[] found) {
			int best = MIN_MATCH - 1;
			int count = 0;
			if (limit < MIN_MATCH) {
				return 0;
			}
			int candidate = this.three[i];
			if (candidate >= 0 && i - candidate <= MAX_DISTANCE) {
				int length = length(candidate, i, limit);
				if (length > best) {
					found[0] = length;
					found[1] = i - candidate;
					count = 1;
					best = length;
				}
			}
			if (limit < 4 || best >= NICE_MATCH) {
				return count;
			}
			candidate = this.four[i];
			for (int walked = 0; candidate >= 0 && i - candidate <= MAX_DISTANCE && walked < chain; walked++) {
				if (best < limit && this.in[candidate + best] == this.in[i + best]) {
					int length = length(candidate, i, limit);
					if (length > best) {
						found[2 * count] = length;
						found[2 * count + 1] = i - candidate;
						count++;
						best = length;
						if (length >= NICE_MATCH) {
							break;
						}
					}
				}
				candidate = this.four[candidate];
			}
			return count;
		}

		private int length(int candidate, int i, int limit) {
			int length = 0;
			while (length < limit && this.in[candidate + length] == this.in[i + length]) {
				length++;
			}
			return length;
		}

		// 18 bits of the bytes' product
		private int hash(int i, int bytes) {
			int v = (this.in[i] & 0xff) | (this.in[i + 1] & 0xff) << 8 | (this.in[i + 2] & 0xff) << 16;
			if (bytes == 4) {
				v |= (this.in[i + 3] & 0xff) << 24;
			}
			return (v * -1640531535) >>> 14;
		}

	}

	/**
	 * The matches of every place over {@link #MAX_CHAIN} places of its chain, found once
	 * for the priced parses, which weigh the same ones: each thread finds those of a run
	 * of places, and they are the same whatever the threads.
	 */
	private static final class Matches {

		/** Where each place's matches begin in {@link #found}, and where the last end. */
		private final int[] at;

		/** A length and a distance for each match. */
		private final int[] found;

		private Matches(int[] at, int[] found) {
			this.at = at;
			this.found = found;
		}

		/**
		 * The matches of the first {@code n} places.
		 * @param kept the matches kept at the most, to a place
		 * @return the matches, or null where they are more than are kept
		 */
		static @Nullable Matches of(Finder finder, int n, int threads, int kept) {
			long most = Math.min((long) kept * n, (Integer.MAX_VALUE - 8) / 2);
			if (most <= 0) {
				return null;
			}
			int ranges = WasmParallel.rangeCount(n, threads);
			int[] at = new int[n + 1];
			int[][] pieces = new int[ranges][];
			int[] sizes = new int[ranges];
			int[] starts = new int[ranges + 1];
			boolean[] over = new boolean[ranges];
			WasmParallel.forRanges(n, ranges, (slot, from, to) -> {
				starts[slot] = from;
				long share = 2 * (most * (to - from) / n);
				int[] piece = new int[(int) Math.min(share, Math.max(64, 2L * (to - from)))];
				int[] found = new int[2 * (MAX_CHAIN + 1)];
				int size = 0;
				for (int i = from; i < to; i++) {
					int count = 2 * finder.find(i, Math.min(MAX_MATCH, n - i), MAX_CHAIN, found);
					at[i] = size;
					if (size + count > piece.length) {
						if (size + count > share) {
							over[slot] = true;
							return;
						}
						piece = Arrays.copyOf(piece, (int) Math.min(share, Math.max(2L * piece.length, size + count)));
					}
					System.arraycopy(found, 0, piece, size, count);
					size += count;
				}
				pieces[slot] = piece;
				sizes[slot] = size;
			});
			starts[ranges] = n;
			int total = 0;
			for (int r = 0; r < ranges; r++) {
				if (over[r]) {
					return null;
				}
				total += sizes[r];
			}
			int[] found = new int[total];
			int base = 0;
			for (int r = 0; r < ranges; r++) {
				System.arraycopy(pieces[r], 0, found, base, sizes[r]);
				if (base != 0) {
					for (int i = starts[r]; i < starts[r + 1]; i++) {
						at[i] += base;
					}
				}
				base += sizes[r];
			}
			at[n] = total;
			return new Matches(at, found);
		}

		/**
		 * The matches at a place, as {@link Finder#find} gives them.
		 * @return how many; {@code found} holds them
		 */
		int find(int i, int[] found) {
			int from = this.at[i];
			int length = this.at[i + 1] - from;
			System.arraycopy(this.found, from, found, 0, length);
			return length >> 1;
		}

	}

	/**
	 * What each token costs in the blocks of the parse before: the bits of each literal,
	 * of each length of each kind of match with its plain bits, and of each distance slot
	 * with its plain bits, by the byte a block ends at.
	 */
	private static final class Prices {

		final int[] ends;

		final int[][] literal;

		/** At {@code kind * (MAX_MATCH + 1) + length}. */
		final int[][] length;

		final int[][] distance;

		Prices(Tokens tokens, List<int[]> blocks, int distances) {
			this.ends = new int[blocks.size()];
			this.literal = new int[blocks.size()][256];
			this.length = new int[blocks.size()][(1 + REPEATS) * (MAX_MATCH + 1)];
			this.distance = new int[blocks.size()][distances];
			int at = 0;
			for (int b = 0; b < blocks.size(); b++) {
				int[] block = blocks.get(b);
				for (int i = block[0]; i < block[1]; i++) {
					at += Math.max(1, tokens.length[i]);
				}
				this.ends[b] = at;
				Codes codes = codes(tokens, block[0], block[1], distances);
				for (int s = 0; s < 256; s++) {
					this.literal[b][s] = price(codes.mainLengths[s], MAIN_BITS);
				}
				for (int kind = 0; kind <= REPEATS; kind++) {
					for (int length = MIN_REPEAT; length <= MAX_MATCH; length++) {
						int slot = slot(length - 2);
						this.length[b][kind * (MAX_MATCH + 1) + length] = slotBits(slot)
								+ price(codes.mainLengths[LITERALS + kind * LENGTH_SLOTS + slot], MAIN_BITS);
					}
				}
				for (int s = 0; s < distances; s++) {
					this.distance[b][s] = price(codes.distanceLengths[s], DISTANCE_BITS) + slotBits(s);
				}
			}
		}

		private static int price(int length, int longest) {
			return length > 0 ? length : longest + UNSEEN;
		}

	}

	/**
	 * LZ77 over the first {@code n} bytes by the prices of the parse before: the tokens
	 * of the fewest bits, {@link #REACH} bytes at a time. At each place a literal, a
	 * match at each distance kept and the matches the finder gives are weighed, every
	 * length of them; the distances kept at a place are those of the cheapest way there.
	 * A match of {@link #NICE_MATCH} bytes or more is taken whole and the places inside
	 * it are not weighed.
	 */
	private static Tokens priced(byte[] in, int n, Prices prices, Finder finder, @Nullable Matches matches) {
		Tokens tokens = new Tokens();
		int[] found = new int[2 * (MAX_CHAIN + 1)];
		int size = REACH + MAX_MATCH + 1;
		int[] cost = new int[size];
		// the token a place is reached by: its length (0 a literal) and its distance
		int[] length = new int[size];
		int[] distance = new int[size];
		int[] kept = new int[size * REPEATS];
		int[] moved = new int[REPEATS];
		int[] settled = new int[2 * size];
		int base = 0;
		int block = 0;
		while (base < n) {
			int reach = Math.min(REACH, n - base);
			Arrays.fill(cost, 1, Math.min(reach + MAX_MATCH, n - base) + 1, Integer.MAX_VALUE);
			cost[0] = 0;
			int inside = 0;
			for (int p = 0; p < reach; p++) {
				int i = base + p;
				if (cost[p] == Integer.MAX_VALUE || p < inside) {
					continue;
				}
				if (p > 0) {
					arrive(kept, p, length[p], distance[p], moved);
				}
				while (prices.ends[block] <= i && block + 1 < prices.ends.length) {
					block++;
				}
				int[] lengthPrice = prices.length[block];
				int here = cost[p];
				int literal = here + prices.literal[block][in[i] & 0xff];
				if (literal < cost[p + 1]) {
					cost[p + 1] = literal;
					length[p + 1] = 0;
				}
				int limit = Math.min(MAX_MATCH, n - i);
				int longest = 0;
				for (int k = 0; k < REPEATS && kept[p * REPEATS + k] != 0; k++) {
					int d = kept[p * REPEATS + k];
					int l = 0;
					while (l < limit && in[i + l - d] == in[i + l]) {
						l++;
					}
					if (l < MIN_REPEAT) {
						continue;
					}
					longest = Math.max(longest, l);
					int priceAt = (k + 1) * (MAX_MATCH + 1);
					for (int m = l >= NICE_MATCH ? l : MIN_REPEAT; m <= l; m++) {
						int c = here + lengthPrice[priceAt + m];
						if (c < cost[p + m]) {
							cost[p + m] = c;
							length[p + m] = m;
							distance[p + m] = d;
						}
					}
				}
				int count = matches != null ? matches.find(i, found) : finder.find(i, limit, MAX_CHAIN, found);
				int from = MIN_MATCH;
				for (int f = 0; f < count; f++) {
					int l = found[2 * f];
					int d = found[2 * f + 1];
					boolean isKept = false;
					for (int k = 0; k < REPEATS; k++) {
						isKept |= kept[p * REPEATS + k] == d;
					}
					// a distance kept is weighed above, at its fewer bits
					if (!isKept) {
						longest = Math.max(longest, l);
						int far = here + prices.distance[block][slot(d - 1)];
						for (int m = l >= NICE_MATCH ? l : from; m <= l; m++) {
							int c = far + lengthPrice[m];
							if (c < cost[p + m]) {
								cost[p + m] = c;
								length[p + m] = m;
								distance[p + m] = d;
							}
						}
					}
					from = l + 1;
				}
				if (longest >= NICE_MATCH) {
					inside = p + longest;
				}
			}
			// the tokens of the cheapest way to the first place at or past the reach
			int end = reach;
			while (cost[end] == Integer.MAX_VALUE) {
				end++;
			}
			int count = 0;
			for (int p = end; p > 0; p -= Math.max(1, length[p])) {
				settled[2 * count] = length[p];
				settled[2 * count + 1] = length[p] == 0 ? in[base + p - 1] & 0xff : distance[p];
				count++;
			}
			for (int t = count - 1; t >= 0; t--) {
				tokens.add(settled[2 * t], settled[2 * t + 1]);
			}
			// the distances kept there are the next reach's first
			arrive(kept, end, length[end], distance[end], moved);
			System.arraycopy(kept, end * REPEATS, kept, 0, REPEATS);
			base += end;
		}
		return tokens;
	}

	/**
	 * The distances kept at the place {@code p}: those of the place its token starts at,
	 * moved as the token moves them.
	 */
	private static void arrive(int[] kept, int p, int length, int distance, int[] moved) {
		System.arraycopy(kept, (p - Math.max(1, length)) * REPEATS, moved, 0, REPEATS);
		if (length != 0) {
			kind(moved, distance);
		}
		System.arraycopy(moved, 0, kept, p * REPEATS, REPEATS);
	}

	// --- the blocks ---

	/**
	 * Where the blocks begin and end: runs of {@link #UNIT} tokens, each joined with a
	 * neighbour while one block of the two is smaller than both, the pair gaining most
	 * first, up to {@link #MAX_BLOCK} tokens. The symbols are counted as if no block
	 * began anew with no distance kept.
	 * @return {from, to} each, in tokens
	 */
	private static List<int[]> blocks(Tokens tokens, int distances) {
		int units = Math.max(1, (tokens.count + UNIT - 1) / UNIT);
		List<Counts> counts = new ArrayList<>(units);
		List<int[]> blocks = new ArrayList<>(units);
		int[] kept = new int[REPEATS];
		for (int u = 0; u < units; u++) {
			int from = u * UNIT;
			int to = Math.min(tokens.count, from + UNIT);
			Counts c = new Counts(distances);
			for (int i = from; i < to; i++) {
				c.count(tokens, i, kept);
			}
			counts.add(c);
			blocks.add(new int[] { from, to });
		}
		List<Long> bits = new ArrayList<>(units);
		for (Counts c : counts) {
			bits.add(c.bits());
		}
		// what each block and the one behind it would be as one
		List<@Nullable Counts> joined = new ArrayList<>(units);
		List<Long> joinedBits = new ArrayList<>(units);
		for (int k = 0; k + 1 < blocks.size(); k++) {
			joined.add(null);
			joinedBits.add(0L);
			join(blocks, counts, joined, joinedBits, k);
		}
		while (true) {
			long gain = 0;
			int at = -1;
			for (int k = 0; k + 1 < blocks.size(); k++) {
				if (joined.get(k) == null) {
					continue;
				}
				long g = bits.get(k) + bits.get(k + 1) - joinedBits.get(k);
				if (g > gain) {
					gain = g;
					at = k;
				}
			}
			if (at < 0) {
				break;
			}
			blocks.get(at)[1] = blocks.get(at + 1)[1];
			counts.set(at, java.util.Objects.requireNonNull(joined.get(at)));
			bits.set(at, joinedBits.get(at));
			blocks.remove(at + 1);
			counts.remove(at + 1);
			bits.remove(at + 1);
			joined.remove(at);
			joinedBits.remove(at);
			if (at < blocks.size() - 1) {
				join(blocks, counts, joined, joinedBits, at);
			}
			if (at > 0) {
				join(blocks, counts, joined, joinedBits, at - 1);
			}
		}
		return blocks;
	}

	private static void join(List<int[]> blocks, List<Counts> counts, List<@Nullable Counts> joined,
			List<Long> joinedBits, int k) {
		if (blocks.get(k + 1)[1] - blocks.get(k)[0] > MAX_BLOCK) {
			joined.set(k, null);
			return;
		}
		Counts both = counts.get(k).plus(counts.get(k + 1));
		joined.set(k, both);
		joinedBits.set(k, both.bits());
	}

	/**
	 * How often each symbol stands in a run of tokens, and the plain bits beside them.
	 */
	private static final class Counts {

		final int[] main = new int[MAIN_SYMBOLS];

		final int[] distance;

		long plain;

		Counts(int distances) {
			this.distance = new int[distances];
		}

		void count(Tokens tokens, int i, int[] kept) {
			int length = tokens.length[i];
			if (length == 0) {
				this.main[tokens.distance[i]]++;
				return;
			}
			int distance = tokens.distance[i];
			int kind = kind(kept, distance);
			int slot = slot(length - 2);
			this.main[LITERALS + kind * LENGTH_SLOTS + slot]++;
			this.plain += slotBits(slot);
			if (kind == 0) {
				int distanceSlot = slot(distance - 1);
				this.distance[distanceSlot]++;
				this.plain += slotBits(distanceSlot);
			}
		}

		Counts plus(Counts other) {
			Counts sum = new Counts(this.distance.length);
			for (int s = 0; s < MAIN_SYMBOLS; s++) {
				sum.main[s] = this.main[s] + other.main[s];
			}
			for (int s = 0; s < this.distance.length; s++) {
				sum.distance[s] = this.distance[s] + other.distance[s];
			}
			sum.plain = this.plain + other.plain;
			return sum;
		}

		/** The bits of a block of these tokens, its header and its end with them. */
		long bits() {
			int[] main = this.main.clone();
			main[END_OF_BLOCK]++;
			int[] mainLengths = codeLengths(main, MAIN_BITS);
			int[] distanceLengths = codeLengths(this.distance, DISTANCE_BITS);
			long bits = this.plain;
			for (int s = 0; s < MAIN_SYMBOLS; s++) {
				bits += (long) main[s] * mainLengths[s];
			}
			for (int s = 0; s < this.distance.length; s++) {
				bits += (long) this.distance[s] * distanceLengths[s];
			}
			return bits + new Header(mainLengths, distanceLengths).bits() + 4;
		}

	}

	/** A block's codes: each symbol's bits as they are written, and how many. */
	private static final class Codes {

		final int[] mainLengths;

		final int[] distanceLengths;

		final int[] main;

		final int[] distance;

		Codes(int[] mainLengths, int[] distanceLengths) {
			this.mainLengths = mainLengths;
			this.distanceLengths = distanceLengths;
			this.main = written(mainLengths);
			this.distance = written(distanceLengths);
		}

		void header(BitWriter out) {
			new Header(this.mainLengths, this.distanceLengths).write(out);
		}

	}

	/** The codes of the tokens from..to as a block of their own. */
	private static Codes codes(Tokens tokens, int from, int to, int distances) {
		Counts counts = new Counts(distances);
		int[] kept = new int[REPEATS];
		for (int i = from; i < to; i++) {
			counts.count(tokens, i, kept);
		}
		counts.main[END_OF_BLOCK]++;
		return new Codes(codeLengths(counts.main, MAIN_BITS), codeLengths(counts.distance, DISTANCE_BITS));
	}

	/**
	 * A block's lengths as the symbols of the first code: {symbol, plain bits' value}
	 * each, and that code.
	 */
	private static final class Header {

		private final List<int[]> symbols = new ArrayList<>();

		private final int[] lengths;

		private final int[] codes;

		Header(int[] mainLengths, int[] distanceLengths) {
			int[] all = Arrays.copyOf(mainLengths, mainLengths.length + distanceLengths.length);
			System.arraycopy(distanceLengths, 0, all, mainLengths.length, distanceLengths.length);
			int[] counts = new int[PRE_SYMBOLS];
			int i = 0;
			while (i < all.length) {
				int value = all[i];
				int run = 1;
				while (i + run < all.length && all[i + run] == value) {
					run++;
				}
				i += run;
				if (value != 0) {
					// the length itself, then again in threes to sixes
					add(counts, value, 0);
					run--;
					while (run >= 3) {
						int take = Math.min(run, 6);
						add(counts, AGAIN, take - 3);
						run -= take;
					}
				}
				else {
					while (run >= 11) {
						int take = Math.min(run, 138);
						add(counts, ZEROS_LONG, take - 11);
						run -= take;
					}
					if (run >= 3) {
						add(counts, ZEROS_SHORT, run - 3);
						run = 0;
					}
				}
				for (; run > 0; run--) {
					add(counts, value, 0);
				}
			}
			this.lengths = codeLengths(counts, PRE_BITS);
			this.codes = written(this.lengths);
		}

		private void add(int[] counts, int symbol, int plain) {
			counts[symbol]++;
			this.symbols.add(new int[] { symbol, plain });
		}

		private static int plainBits(int symbol) {
			return switch (symbol) {
				case ZEROS_SHORT -> 3;
				case ZEROS_LONG -> 7;
				case AGAIN -> 2;
				default -> 0;
			};
		}

		long bits() {
			long bits = 3L * PRE_SYMBOLS;
			for (int[] symbol : this.symbols) {
				bits += this.lengths[symbol[0]] + plainBits(symbol[0]);
			}
			return bits;
		}

		void write(BitWriter out) {
			for (int length : this.lengths) {
				out.plain(length, 3);
			}
			for (int[] symbol : this.symbols) {
				out.code(this.codes, this.lengths, symbol[0]);
				out.plain(symbol[1], plainBits(symbol[0]));
			}
		}

	}

	// --- the codes ---

	/**
	 * Code lengths for the frequencies, none longer than {@code limit}, of the least
	 * total: the package-merge construction (Larmore and Hirschberg, 1990). Each of
	 * {@code limit} rows holds the symbols by frequency merged with the pairs of the row
	 * before; a symbol's length is the count of its places among the first {@code 2n - 2}
	 * of the last row and the pairs they are made of. A code of one symbol gives it one
	 * bit.
	 * @param frequencies how often each symbol stands
	 * @param limit the longest code allowed
	 * @return a length each, 0 for a symbol that never stands
	 */
	static int[] codeLengths(int[] frequencies, int limit) {
		int[] lengths = new int[frequencies.length];
		int n = 0;
		for (int frequency : frequencies) {
			n += frequency > 0 ? 1 : 0;
		}
		if (n == 0) {
			return lengths;
		}
		int[] symbols = new int[n];
		int k = 0;
		for (int s = 0; s < frequencies.length; s++) {
			if (frequencies[s] > 0) {
				symbols[k++] = s;
			}
		}
		if (n == 1) {
			lengths[symbols[0]] = 1;
			return lengths;
		}
		if (n > 1 << limit) {
			throw new IllegalArgumentException(n + " symbols in codes of " + limit + " bits");
		}
		// by frequency, the lower symbol first among equals: a row's order is then one
		long[] keyed = new long[n];
		for (int i = 0; i < n; i++) {
			keyed[i] = (long) frequencies[symbols[i]] << 32 | symbols[i];
		}
		Arrays.sort(keyed);
		long[] weights = new long[n];
		for (int i = 0; i < n; i++) {
			symbols[i] = (int) keyed[i];
			weights[i] = keyed[i] >>> 32;
		}
		// each row: an item's weight, and whether it is a symbol (its place) or a pair
		// (-1)
		long[][] rowWeights = new long[limit][];
		int[][] rowSymbols = new int[limit][];
		long[] before = new long[0];
		for (int row = 0; row < limit; row++) {
			int pairs = before.length / 2;
			long[] w = new long[n + pairs];
			int[] symbol = new int[n + pairs];
			int si = 0;
			int pi = 0;
			for (int i = 0; i < w.length; i++) {
				long pair = pi < pairs ? before[2 * pi] + before[2 * pi + 1] : Long.MAX_VALUE;
				if (si < n && weights[si] <= pair) {
					w[i] = weights[si];
					symbol[i] = si++;
				}
				else {
					w[i] = pair;
					symbol[i] = -1;
					pi++;
				}
			}
			rowWeights[row] = w;
			rowSymbols[row] = symbol;
			before = w;
		}
		int[] places = new int[n];
		int take = 2 * n - 2;
		for (int row = limit - 1; row >= 0; row--) {
			int pairs = 0;
			for (int i = 0; i < take; i++) {
				if (rowSymbols[row][i] >= 0) {
					places[rowSymbols[row][i]]++;
				}
				else {
					pairs++;
				}
			}
			take = 2 * pairs;
		}
		for (int i = 0; i < n; i++) {
			lengths[symbols[i]] = places[i];
		}
		return lengths;
	}

	/**
	 * The canonical code of each symbol with a length (RFC 1951 section 3.2.2): shorter
	 * lengths first, symbols of one length in order, each code the integer after the one
	 * before of its length.
	 * @param lengths a length each
	 * @return a code each, 0 where the length is 0
	 */
	static int[] canonicalCodes(int[] lengths) {
		int longest = 0;
		for (int length : lengths) {
			longest = Math.max(longest, length);
		}
		int[] count = new int[longest + 2];
		for (int length : lengths) {
			if (length > 0) {
				count[length]++;
			}
		}
		int[] next = new int[longest + 2];
		int code = 0;
		for (int length = 1; length <= longest; length++) {
			code = (code + count[length - 1]) << 1;
			next[length] = code;
		}
		int[] codes = new int[lengths.length];
		for (int s = 0; s < lengths.length; s++) {
			if (lengths[s] > 0) {
				codes[s] = next[lengths[s]]++;
			}
		}
		return codes;
	}

	/** Each canonical code as the stream holds it: its first bit the lowest. */
	private static int[] written(int[] lengths) {
		int[] codes = canonicalCodes(lengths);
		for (int s = 0; s < codes.length; s++) {
			if (lengths[s] > 0) {
				codes[s] = Integer.reverse(codes[s]) >>> (32 - lengths[s]);
			}
		}
		return codes;
	}

	/** Bits gathered into bytes from each byte's low end. */
	private static final class BitWriter {

		private byte[] bytes = new byte[1 << 12];

		private int count;

		private long held;

		private int heldBits;

		long bits() {
			return 8L * this.count + this.heldBits;
		}

		void code(int[] codes, int[] lengths, int symbol) {
			if (lengths[symbol] == 0) {
				throw new IllegalStateException("no code for the symbol " + symbol);
			}
			plain(codes[symbol], lengths[symbol]);
		}

		void plain(int value, int bits) {
			this.held |= (value & ((1L << bits) - 1)) << this.heldBits;
			this.heldBits += bits;
			while (this.heldBits >= 8) {
				write((int) this.held & 0xff);
				this.held >>>= 8;
				this.heldBits -= 8;
			}
		}

		void align() {
			if (this.heldBits > 0) {
				write((int) this.held & 0xff);
				this.held = 0;
				this.heldBits = 0;
			}
		}

		private void write(int b) {
			if (this.count == this.bytes.length) {
				this.bytes = Arrays.copyOf(this.bytes, this.count * 2);
			}
			this.bytes[this.count++] = (byte) b;
		}

		/** A writer holding this one's first {@code bits} bits. */
		BitWriter cut(long bits) {
			BitWriter cut = new BitWriter();
			int whole = (int) (bits / 8);
			int rest = (int) (bits % 8);
			align();
			cut.bytes = Arrays.copyOf(this.bytes, Math.max(whole + 1, 16));
			cut.count = whole;
			if (rest > 0) {
				cut.held = this.bytes[whole] & ((1 << rest) - 1);
				cut.heldBits = rest;
			}
			return cut;
		}

		byte[] bytes() {
			if (this.heldBits > 0) {
				throw new IllegalStateException("bits not yet in a byte");
			}
			return Arrays.copyOf(this.bytes, this.count);
		}

	}

	// --- the wasm decoder ---

	// The decoder's table, an array of i32: the three codes' tables, each entry what a
	// code's bits lead to, then how many symbols have each length, the next code of each
	// length, and the lengths themselves.
	private static final int MAIN_AT = 0;

	private static final int DISTANCE_AT = MAIN_AT + (1 << MAIN_BITS);

	private static final int PRE_AT = DISTANCE_AT + (1 << DISTANCE_BITS);

	private static final int COUNT_AT = PRE_AT + (1 << PRE_BITS);

	private static final int NEXT_AT = COUNT_AT + 16;

	private static final int LENGTHS_AT = NEXT_AT + 16;

	// An entry: the code's length (4 bits), then for a literal, the end of a block or a
	// symbol of the first code its number (so a literal is under 4096 and the end is
	// 4096 and the length); for a slot the count of its plain bits (5 bits), the bits in
	// front of them (3 bits) and, of the main code, two more than the kind of match.
	private static final int ENTRY_LITERALS = 256 << 4;

	// the start function's locals
	private static final int D_SOURCE = 0;

	private static final int D_DST = 1;

	private static final int D_BOTH = 2;

	private static final int D_TABLE = 3;

	/**
	 * The start function: the stream copied to the end of the image's span, the table
	 * made, a block decoded while the bytes in front of the stream's last are not all
	 * written, and last the start function the module had.
	 */
	private static byte[] decoderBody(int tableType, int segment, int length, int from, int base, int end, int start,
			int block, int distances) {
		Body b = new Body(tableType);
		b.locals(new int[] { 2, Type.I32.code(), 1, Type.I64.code() }, tableType);
		b.i32(from).i32(0).i32(length).op(Instruction.MISC_PREFIX).u(Instruction.MEMORY_INIT).u(segment).u(0);
		b.op(Instruction.MISC_PREFIX).u(Instruction.DATA_DROP).u(segment);
		b.i32(LENGTHS_AT + MAIN_SYMBOLS + distances).gc(Instruction.ARRAY_NEW_DEFAULT).u(tableType).set(D_TABLE);
		b.i32(from).set(D_SOURCE);
		b.i32(base).set(D_DST);
		b.loop("blocks");
		b.get(D_TABLE).get(D_SOURCE).get(D_DST).call(block).tee(D_BOTH);
		b.op(Instruction.I32_WRAP_I64).set(D_DST);
		b.get(D_BOTH).i64(32).op(Instruction.I64_SHR_U).op(Instruction.I32_WRAP_I64).set(D_SOURCE);
		b.get(D_DST).i32(end).op(Instruction.I32_LT_U).brIf("blocks");
		b.end();
		if (start >= 0) {
			b.call(start);
		}
		return b.finish();
	}

	// the block function's parameters and locals
	private static final int S_TABLE = 0;

	private static final int S_SOURCE = 1;

	private static final int S_DST = 2;

	private static final int S_HELD = 3;

	private static final int S_ENTRY = 4;

	private static final int S_BITS = 5;

	private static final int S_LENGTH = 6;

	private static final int S_DISTANCE = 7;

	private static final int S_END = 8;

	private static final int S_AT = 9;

	private static final int S_BEFORE = 10;

	/** The distances kept, the most recent first. */
	private static final int S_KEPT = 11;

	private static final int S_BUFFER = S_KEPT + REPEATS;

	/**
	 * {@code (table, source, dst) -> source << 32 | dst}: one block read from
	 * {@code source} and its bytes written from {@code dst} on; the place behind each.
	 */
	private static byte[] blockBody(int tableType, int build, int distances) {
		Body b = new Body(tableType);
		b.locals(new int[] { S_BUFFER - S_HELD, Type.I32.code(), 1, Type.I64.code() });
		// the first code's lengths, three bits each
		b.refill();
		b.loop("pre");
		b.get(S_TABLE).get(S_AT).i32(LENGTHS_AT).op(Instruction.I32_ADD).peek(7).tableSet();
		b.take(3);
		b.get(S_AT).i32(1).op(Instruction.I32_ADD).tee(S_AT).i32(PRE_SYMBOLS).op(Instruction.I32_LT_U).brIf("pre");
		b.end();
		b.get(S_TABLE).i32(LENGTHS_AT).i32(PRE_SYMBOLS).i32(PRE_SYMBOLS).i32(0).i32(PRE_AT).i32(PRE_BITS).call(build);
		// the two codes' lengths
		b.i32(0).set(S_AT);
		b.loop("lengths");
		b.refill();
		b.get(S_TABLE).peek((1 << PRE_BITS) - 1).i32(PRE_AT).op(Instruction.I32_ADD).tableGet().tee(S_ENTRY);
		b.i32(15).op(Instruction.I32_AND).set(S_BITS).takeBits();
		b.get(S_ENTRY).i32(4).op(Instruction.I32_SHR_U).tee(S_ENTRY).i32(ZEROS_SHORT).op(Instruction.I32_LT_U);
		b.ifVoid();
		{
			b.get(S_TABLE).get(S_AT).i32(LENGTHS_AT).op(Instruction.I32_ADD).get(S_ENTRY).tableSet();
			b.get(S_ENTRY).set(S_BEFORE);
			b.get(S_AT).i32(1).op(Instruction.I32_ADD).set(S_AT);
		}
		b.orElse();
		{
			// a run: the plain bits and the least count of 13, 14 and 15 are the nibbles
			// of 0x273 and 0x3B3
			b.get(S_ENTRY).i32(ZEROS_SHORT).op(Instruction.I32_SUB).i32(2).op(Instruction.I32_SHL).set(S_LENGTH);
			b.i32(0x273).get(S_LENGTH).op(Instruction.I32_SHR_U).i32(15).op(Instruction.I32_AND).set(S_BITS);
			b.i32(0x3B3).get(S_LENGTH).op(Instruction.I32_SHR_U).i32(15).op(Instruction.I32_AND);
			b.peekBits().op(Instruction.I32_ADD).set(S_LENGTH);
			b.takeBits();
			b.get(S_BEFORE).i32(0).get(S_ENTRY).i32(AGAIN).op(Instruction.I32_EQ).op(Instruction.SELECT).set(S_BEFORE);
			b.loop("run");
			b.get(S_TABLE).get(S_AT).i32(LENGTHS_AT).op(Instruction.I32_ADD).get(S_BEFORE).tableSet();
			b.get(S_AT).i32(1).op(Instruction.I32_ADD).set(S_AT);
			b.get(S_LENGTH).i32(1).op(Instruction.I32_SUB).tee(S_LENGTH).brIf("run");
			b.end();
		}
		b.end();
		b.get(S_AT).i32(MAIN_SYMBOLS + distances).op(Instruction.I32_LT_U).brIf("lengths");
		b.end();
		b.get(S_TABLE)
			.i32(LENGTHS_AT)
			.i32(MAIN_SYMBOLS)
			.i32(LITERALS)
			.i32(LENGTH_SLOTS - 1)
			.i32(MAIN_AT)
			.i32(MAIN_BITS)
			.call(build);
		b.get(S_TABLE)
			.i32(LENGTHS_AT + MAIN_SYMBOLS)
			.i32(distances)
			.i32(0)
			.i32(-1)
			.i32(DISTANCE_AT)
			.i32(DISTANCE_BITS)
			.call(build);
		// the tokens
		b.block("done").loop("token");
		b.refill();
		b.get(S_TABLE).peek((1 << MAIN_BITS) - 1).tableGet().tee(S_ENTRY);
		b.i32(15).op(Instruction.I32_AND).set(S_BITS).takeBits();
		b.get(S_ENTRY).i32(ENTRY_LITERALS).op(Instruction.I32_LT_U);
		b.ifVoid();
		b.get(S_DST).get(S_ENTRY).i32(4).op(Instruction.I32_SHR_U).op(Instruction.I32_STORE8).u(0).u(0);
		b.get(S_DST).i32(1).op(Instruction.I32_ADD).set(S_DST);
		b.br("token");
		b.end();
		// a match, or the end: the length two more than the slot's value
		b.slotValue().i32(2).op(Instruction.I32_ADD).set(S_LENGTH);
		b.block("copy");
		for (int k = 1; k < REPEATS; k++) {
			b.block("move" + k);
		}
		for (int k = REPEATS - 1; k >= 0; k--) {
			b.block("kept" + k);
		}
		b.block("full");
		b.get(S_ENTRY).i32(12).op(Instruction.I32_SHR_U).i32(1).op(Instruction.I32_SUB);
		b.op(Instruction.BR_TABLE).u(2 + REPEATS - 1).u(b.depth("done")).u(b.depth("full"));
		for (int k = 0; k < REPEATS; k++) {
			b.u(b.depth("kept" + k));
		}
		b.end();
		// its distance in full: a symbol of the distance code, one more than its value
		b.get(S_TABLE).peek((1 << DISTANCE_BITS) - 1).i32(DISTANCE_AT).op(Instruction.I32_ADD).tableGet().tee(S_ENTRY);
		b.i32(15).op(Instruction.I32_AND).set(S_BITS).takeBits();
		b.slotValue().i32(1).op(Instruction.I32_ADD).set(S_DISTANCE);
		b.br("move" + (REPEATS - 1));
		b.end();
		// a distance kept: the first stays where it is, a later one moves to the front
		b.get(S_KEPT).set(S_DISTANCE);
		b.br("copy");
		for (int k = 1; k < REPEATS; k++) {
			b.end();
			b.get(S_KEPT + k).set(S_DISTANCE);
			if (k < REPEATS - 1) {
				b.br("move" + k);
			}
		}
		for (int k = REPEATS - 1; k >= 1; k--) {
			b.end();
			b.get(S_KEPT + k - 1).set(S_KEPT + k);
		}
		b.get(S_DISTANCE).set(S_KEPT);
		b.end();
		// the match: eight bytes at a time where it is that long and that far, the last
		// eight once more to its end; else a byte at a time, as it may overlap itself
		b.get(S_DST).get(S_LENGTH).op(Instruction.I32_ADD).set(S_END);
		b.get(S_LENGTH)
			.i32(8)
			.op(Instruction.I32_GE_U)
			.get(S_DISTANCE)
			.i32(8)
			.op(Instruction.I32_GE_U)
			.op(Instruction.I32_AND);
		b.ifVoid();
		{
			b.get(S_END).i32(8).op(Instruction.I32_SUB).set(S_LENGTH);
			b.block("copied").loop("eight");
			b.get(S_DST).get(S_LENGTH).op(Instruction.I32_GE_U).brIf("copied");
			b.get(S_DST).get(S_DST).get(S_DISTANCE).op(Instruction.I32_SUB).op(Instruction.I64_LOAD).u(0).u(0);
			b.op(Instruction.I64_STORE).u(0).u(0);
			b.get(S_DST).i32(8).op(Instruction.I32_ADD).set(S_DST);
			b.br("eight");
			b.end().end();
			b.get(S_LENGTH).get(S_LENGTH).get(S_DISTANCE).op(Instruction.I32_SUB).op(Instruction.I64_LOAD).u(0).u(0);
			b.op(Instruction.I64_STORE).u(0).u(0);
			b.get(S_END).set(S_DST);
		}
		b.orElse();
		{
			b.loop("byte");
			b.get(S_DST).get(S_DST).get(S_DISTANCE).op(Instruction.I32_SUB).op(Instruction.I32_LOAD8_U).u(0).u(0);
			b.op(Instruction.I32_STORE8).u(0).u(0);
			b.get(S_DST).i32(1).op(Instruction.I32_ADD).tee(S_DST).get(S_END).op(Instruction.I32_LT_U).brIf("byte");
			b.end();
		}
		b.end();
		b.br("token");
		b.end().end();
		// the next block starts at the byte behind the bits read
		b.get(S_SOURCE).get(S_HELD).i32(3).op(Instruction.I32_SHR_U).op(Instruction.I32_SUB);
		b.op(Instruction.I64_EXTEND_U_I32).i64(32).op(Instruction.I64_SHL);
		b.get(S_DST).op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_OR);
		return b.finish();
	}

	// the building function's parameters and locals
	private static final int B_TABLE = 0;

	private static final int B_LENGTHS = 1;

	private static final int B_COUNT = 2;

	private static final int B_LITERALS = 3;

	private static final int B_MASK = 4;

	private static final int B_AT = 5;

	private static final int B_BITS = 6;

	private static final int B_SYMBOL = 7;

	private static final int B_LENGTH = 8;

	private static final int B_CODE = 9;

	private static final int B_NEXT = 10;

	private static final int B_I = 11;

	private static final int B_ENTRY = 12;

	private static final int B_SLOT = 13;

	/**
	 * {@code (table, lengths, count, literals, mask, at, bits)}: the table of
	 * {@code bits} bits at {@code at} of the canonical code whose {@code count} lengths
	 * stand at {@code lengths}. A symbol under {@code literals} is its own entry; a later
	 * one is a slot, the symbols behind the literals masked by {@code mask}, of the kind
	 * their count of {@link #LENGTH_SLOTS} tells.
	 */
	private static byte[] buildBody(int tableType) {
		Body b = new Body(tableType);
		b.locals(new int[] { B_SLOT - B_BITS, Type.I32.code() });
		// how many symbols have each length; none counts for the length 0
		b.get(B_TABLE).i32(COUNT_AT).i32(0).i32(16).gc(Instruction.ARRAY_FILL).u(tableType);
		b.loop("count");
		b.get(B_TABLE).get(B_TABLE).get(B_LENGTHS).get(B_SYMBOL).op(Instruction.I32_ADD).tableGet();
		b.i32(COUNT_AT).op(Instruction.I32_ADD).tee(B_I);
		b.get(B_TABLE).get(B_I).tableGet().i32(1).op(Instruction.I32_ADD).tableSet();
		b.get(B_SYMBOL)
			.i32(1)
			.op(Instruction.I32_ADD)
			.tee(B_SYMBOL)
			.get(B_COUNT)
			.op(Instruction.I32_LT_U)
			.brIf("count");
		b.end();
		b.get(B_TABLE).i32(COUNT_AT).i32(0).tableSet();
		// the first code of each length, its first bit the lowest
		b.i32(1).set(B_LENGTH);
		b.loop("first");
		b.get(B_CODE).get(B_TABLE).get(B_LENGTH).i32(COUNT_AT - 1).op(Instruction.I32_ADD).tableGet();
		b.op(Instruction.I32_ADD).i32(1).op(Instruction.I32_SHL).set(B_CODE);
		b.i32(0).set(B_NEXT).i32(0).set(B_I);
		b.loop("turn");
		b.get(B_NEXT).i32(1).op(Instruction.I32_SHL);
		b.get(B_CODE)
			.get(B_I)
			.op(Instruction.I32_SHR_U)
			.i32(1)
			.op(Instruction.I32_AND)
			.op(Instruction.I32_OR)
			.set(B_NEXT);
		b.get(B_I).i32(1).op(Instruction.I32_ADD).tee(B_I).get(B_LENGTH).op(Instruction.I32_LT_U).brIf("turn");
		b.end();
		b.get(B_TABLE).get(B_LENGTH).i32(NEXT_AT).op(Instruction.I32_ADD).get(B_NEXT).tableSet();
		b.get(B_LENGTH).i32(1).op(Instruction.I32_ADD).tee(B_LENGTH).get(B_BITS).op(Instruction.I32_LE_U).brIf("first");
		b.end();
		// each symbol's entry at every index its code ends
		b.i32(0).set(B_SYMBOL);
		b.loop("symbol");
		b.get(B_TABLE).get(B_LENGTHS).get(B_SYMBOL).op(Instruction.I32_ADD).tableGet().tee(B_LENGTH);
		b.ifVoid();
		{
			b.get(B_TABLE).get(B_LENGTH).i32(NEXT_AT).op(Instruction.I32_ADD).tableGet().set(B_NEXT);
			b.get(B_SYMBOL).get(B_LITERALS).op(Instruction.I32_LT_U);
			b.ifI32();
			b.get(B_SYMBOL).i32(4).op(Instruction.I32_SHL);
			b.orElse();
			{
				b.get(B_SYMBOL).get(B_LITERALS).op(Instruction.I32_SUB).tee(B_ENTRY);
				b.get(B_MASK).op(Instruction.I32_AND).tee(B_SLOT).i32(8).op(Instruction.I32_LT_U);
				b.ifI32();
				b.get(B_SLOT).i32(9).op(Instruction.I32_SHL);
				b.orElse();
				b.get(B_SLOT)
					.i32(2)
					.op(Instruction.I32_SHR_U)
					.i32(1)
					.op(Instruction.I32_SUB)
					.i32(4)
					.op(Instruction.I32_SHL);
				b.get(B_SLOT)
					.i32(3)
					.op(Instruction.I32_AND)
					.i32(4)
					.op(Instruction.I32_OR)
					.i32(9)
					.op(Instruction.I32_SHL)
					.op(Instruction.I32_OR);
				b.end();
				b.get(B_ENTRY)
					.i32(5)
					.op(Instruction.I32_SHR_U)
					.i32(2)
					.op(Instruction.I32_ADD)
					.i32(12)
					.op(Instruction.I32_SHL)
					.op(Instruction.I32_OR);
			}
			b.end();
			b.get(B_LENGTH).op(Instruction.I32_OR).set(B_ENTRY);
			b.get(B_NEXT).set(B_I);
			b.loop("fill");
			b.get(B_TABLE).get(B_I).get(B_AT).op(Instruction.I32_ADD).get(B_ENTRY).tableSet();
			b.get(B_I).i32(1).get(B_LENGTH).op(Instruction.I32_SHL).op(Instruction.I32_ADD).tee(B_I);
			b.i32(1).get(B_BITS).op(Instruction.I32_SHL).op(Instruction.I32_LT_U).brIf("fill");
			b.end();
			// the code after: a one added at the first bit, the carry running down
			b.i32(1).get(B_LENGTH).i32(1).op(Instruction.I32_SUB).op(Instruction.I32_SHL).set(B_I);
			b.block("added").loop("carry");
			b.get(B_NEXT).get(B_I).op(Instruction.I32_AND).op(Instruction.I32_EQZ).brIf("added");
			b.get(B_NEXT).get(B_I).op(Instruction.I32_XOR).set(B_NEXT);
			b.get(B_I).i32(1).op(Instruction.I32_SHR_U).set(B_I);
			b.br("carry");
			b.end().end();
			b.get(B_TABLE)
				.get(B_LENGTH)
				.i32(NEXT_AT)
				.op(Instruction.I32_ADD)
				.get(B_NEXT)
				.get(B_I)
				.op(Instruction.I32_OR)
				.tableSet();
		}
		b.end();
		b.get(B_SYMBOL)
			.i32(1)
			.op(Instruction.I32_ADD)
			.tee(B_SYMBOL)
			.get(B_COUNT)
			.op(Instruction.I32_LT_U)
			.brIf("symbol");
		b.end();
		return b.finish();
	}

	/** A function body being written: its instructions, and the labels open. */
	private static final class Body {

		private final ByteArrayOutputStream bytes = new UnsynchronizedByteArrayOutputStream();

		private final WasmWriter w = new WasmWriter(this.bytes);

		private final Deque<String> labels = new ArrayDeque<>();

		private final int tableType;

		Body(int tableType) {
			this.tableType = tableType;
		}

		/**
		 * The locals: {count, value type} pairs, then a nullable reference local for each
		 * type.
		 */
		void locals(int[] runs, int... references) {
			this.w.writeUnsignedLeb128(runs.length / 2 + references.length);
			for (int i = 0; i < runs.length; i += 2) {
				this.w.writeUnsignedLeb128(runs[i]);
				this.w.write(runs[i + 1]);
			}
			for (int reference : references) {
				this.w.writeUnsignedLeb128(1);
				this.w.write(0x63);
				this.w.writeSignedLeb128(reference);
			}
		}

		Body op(int instruction) {
			this.w.write(instruction);
			return this;
		}

		Body u(int immediate) {
			this.w.writeUnsignedLeb128(immediate);
			return this;
		}

		Body gc(int instruction) {
			this.w.write(Instruction.GC_PREFIX);
			this.w.writeUnsignedLeb128(instruction);
			return this;
		}

		Body i32(int value) {
			this.w.write(Instruction.I32_CONST);
			this.w.writeSignedLeb128(value);
			return this;
		}

		Body i64(long value) {
			this.w.write(Instruction.I64_CONST);
			this.w.writeSignedLeb128(value);
			return this;
		}

		Body get(int local) {
			return op(Instruction.GET_LOCAL).u(local);
		}

		Body set(int local) {
			return op(Instruction.SET_LOCAL).u(local);
		}

		Body tee(int local) {
			return op(Instruction.TEE_LOCAL).u(local);
		}

		Body call(int function) {
			return op(Instruction.CALL).u(function);
		}

		/** The table's element at the index below, the table under it. */
		Body tableGet() {
			return gc(Instruction.ARRAY_GET).u(this.tableType);
		}

		Body tableSet() {
			return gc(Instruction.ARRAY_SET).u(this.tableType);
		}

		Body block(String label) {
			this.labels.push(label);
			return op(Instruction.BLOCK).op(0x40);
		}

		Body loop(String label) {
			this.labels.push(label);
			return op(Instruction.LOOP).op(0x40);
		}

		Body ifVoid() {
			this.labels.push("if");
			return op(Instruction.IF).op(0x40);
		}

		Body ifI32() {
			this.labels.push("if");
			return op(Instruction.IF).op(0x7F);
		}

		Body orElse() {
			return op(Instruction.ELSE);
		}

		Body end() {
			this.labels.pop();
			return op(Instruction.END);
		}

		Body br(String label) {
			return op(Instruction.BR).u(depth(label));
		}

		Body brIf(String label) {
			return op(Instruction.BR_IF).u(depth(label));
		}

		int depth(String label) {
			int depth = 0;
			for (String open : this.labels) {
				if (open.equals(label)) {
					return depth;
				}
				depth++;
			}
			throw new IllegalStateException("no label " + label + " in " + this.labels);
		}

		/**
		 * Eight bytes read behind the bits held, as many of them kept as make 56 to 63
		 * bits: the source moves behind those, and the rest is read again.
		 */
		Body refill() {
			get(S_BUFFER).get(S_SOURCE).op(Instruction.I64_LOAD).u(0).u(0);
			get(S_HELD).op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_SHL).op(Instruction.I64_OR).set(S_BUFFER);
			get(S_SOURCE).i32(63).get(S_HELD).op(Instruction.I32_SUB).i32(3).op(Instruction.I32_SHR_U);
			op(Instruction.I32_ADD).set(S_SOURCE);
			return get(S_HELD).i32(56).op(Instruction.I32_OR).set(S_HELD);
		}

		/** The next bits under {@code mask}, left on the stack. */
		Body peek(int mask) {
			return get(S_BUFFER).op(Instruction.I32_WRAP_I64).i32(mask).op(Instruction.I32_AND);
		}

		/** The next {@code S_BITS} bits, left on the stack. */
		Body peekBits() {
			get(S_BUFFER).op(Instruction.I32_WRAP_I64);
			return i32(1).get(S_BITS).op(Instruction.I32_SHL).i32(1).op(Instruction.I32_SUB).op(Instruction.I32_AND);
		}

		/** {@code bits} bits taken off the bits held. */
		Body take(int bits) {
			get(S_BUFFER).i64(bits).op(Instruction.I64_SHR_U).set(S_BUFFER);
			return get(S_HELD).i32(bits).op(Instruction.I32_SUB).set(S_HELD);
		}

		/** {@code S_BITS} bits taken off the bits held. */
		Body takeBits() {
			get(S_BUFFER).get(S_BITS).op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_SHR_U).set(S_BUFFER);
			return get(S_HELD).get(S_BITS).op(Instruction.I32_SUB).set(S_HELD);
		}

		/**
		 * The value of the slot whose entry {@code S_ENTRY} holds, its plain bits read:
		 * left on the stack.
		 */
		Body slotValue() {
			get(S_ENTRY).i32(4).op(Instruction.I32_SHR_U).i32(31).op(Instruction.I32_AND).set(S_BITS);
			get(S_ENTRY).i32(9).op(Instruction.I32_SHR_U).i32(7).op(Instruction.I32_AND);
			get(S_BITS).op(Instruction.I32_SHL);
			peekBits().op(Instruction.I32_ADD);
			return takeBits();
		}

		byte[] finish() {
			if (!this.labels.isEmpty()) {
				throw new IllegalStateException("open labels " + this.labels);
			}
			this.w.write(Instruction.END);
			return this.bytes.toByteArray();
		}

	}

}
