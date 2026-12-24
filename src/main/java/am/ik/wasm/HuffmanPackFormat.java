package am.ik.wasm;

/**
 * The stream {@link WasmHuffmanDataPack} holds a module's initial memory in, which
 * {@link HuffmanPackEncoder} writes: LZ77 tokens over the whole image, coded with
 * canonical Huffman codes that change by block.
 * <p>
 * <b>The tokens.</b> A token is a literal or a match of {@link #MIN_MATCH} to
 * {@link #MAX_MATCH} bytes at a distance of up to {@link #MAX_DISTANCE}: the whole image
 * is the window. A match names its distance in full or as one of the {@link #REPEATS}
 * distances used last, the most recent first, no distance twice; a block starts with
 * none.
 * <p>
 * <b>A block</b> starts at a byte and holds its own codes. Bits are read from each byte's
 * low end. A code is canonical (RFC 1951 section 3.2.2: shorter lengths first, symbols of
 * one length in order) and read from its first bit; a number of plain bits is read as an
 * integer, low bit first. The block is:
 * <ol>
 * <li>{@link #PRE_SYMBOLS} lengths of three bits: the code of the lengths that
 * follow;</li>
 * <li>the lengths of the main code's {@link #MAIN_SYMBOLS} symbols, then of the distance
 * code's, as symbols of that first code: 0 to 12 a length, {@link #ZEROS_SHORT} a run of
 * 3 to 10 zeros (three bits), {@link #ZEROS_LONG} one of 11 to 138 (seven bits),
 * {@link #AGAIN} the length before again 3 to 6 times (two bits);</li>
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
 */
final class HuffmanPackFormat {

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

	/** Of that code: a run of zeros, a longer one, the length before again. */
	static final int ZEROS_SHORT = 13;

	static final int ZEROS_LONG = 14;

	static final int AGAIN = 15;

	static final int MIN_MATCH = 2;

	/** The longest match: two more than the last length slot's last value. */
	static final int MAX_MATCH = MIN_MATCH + 511;

	/**
	 * The farthest a match reaches: a distance's plain bits and codes stay in one read.
	 */
	static final int MAX_DISTANCE = 1 << 25;

	/** The image's last bytes the stream holds as they are, at the least. */
	static final int TAIL = 16;

	private HuffmanPackFormat() {
	}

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

}
