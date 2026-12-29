package am.ik.wasm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;

import static am.ik.wasm.HuffmanPackFormat.AGAIN;
import static am.ik.wasm.HuffmanPackFormat.DISTANCE_BITS;
import static am.ik.wasm.HuffmanPackFormat.END_OF_BLOCK;
import static am.ik.wasm.HuffmanPackFormat.LENGTH_SLOTS;
import static am.ik.wasm.HuffmanPackFormat.LITERALS;
import static am.ik.wasm.HuffmanPackFormat.MAIN_BITS;
import static am.ik.wasm.HuffmanPackFormat.MAIN_SYMBOLS;
import static am.ik.wasm.HuffmanPackFormat.MAX_DISTANCE;
import static am.ik.wasm.HuffmanPackFormat.MAX_MATCH;
import static am.ik.wasm.HuffmanPackFormat.MIN_MATCH;
import static am.ik.wasm.HuffmanPackFormat.PRE_BITS;
import static am.ik.wasm.HuffmanPackFormat.PRE_SYMBOLS;
import static am.ik.wasm.HuffmanPackFormat.REPEATS;
import static am.ik.wasm.HuffmanPackFormat.TAIL;
import static am.ik.wasm.HuffmanPackFormat.ZEROS_LONG;
import static am.ik.wasm.HuffmanPackFormat.ZEROS_SHORT;
import static am.ik.wasm.HuffmanPackFormat.slot;
import static am.ik.wasm.HuffmanPackFormat.slotBase;
import static am.ik.wasm.HuffmanPackFormat.slotBits;

/**
 * An image as a stream of {@link HuffmanPackFormat}, in as few bytes as it finds.
 * <p>
 * The matches of every place are found once ({@link Matches}) and a greedy parse makes
 * the first tokens of them. Then, a few rounds long, the tokens are cut into blocks
 * ({@link Cuts}) and each block's bytes are parsed again by what its own symbols cost
 * ({@link Parser}), a later round keeping more ways to a place and cutting between any
 * two tokens. The smallest blocks of all rounds that make up the image are written, so
 * one more makes no stream longer.
 * <p>
 * A block is parsed for itself: its costs are its own and it starts with no distance
 * kept, as it is decoded, so the bits a parse counts are the bits written, and the blocks
 * are parsed side by side. The stream is a function of the image alone, whatever the
 * threads: each of them only fills its own places', cuts' or blocks' slots.
 */
final class HuffmanPackEncoder {

	/** An image below this many bytes is encoded on one thread. */
	private static final int SMALL_IMAGE = 1 << 14;

	/** An image of this many bytes or more is given the shorter search. */
	private static final int LARGE_IMAGE = 1 << 21;

	/** The first round that chooses the lengths of its codes with their header. */
	private static final int HEADER_ROUND = 2;

	/** The first round whose cuts are moved to any token. */
	private static final int MOVED_ROUND = 3;

	/** A match this long is taken whole: the places inside it are not weighed. */
	private static final int NICE_MATCH = 128;

	private HuffmanPackEncoder() {
	}

	/**
	 * How far the search in an image goes.
	 *
	 * @param ways the ways each round's parses keep to a place at the most
	 * @param blockBits what each round's cuts weigh a block at beside its symbols: the
	 * header fit's 66 bits, then less, as a block too many is not among the smallest
	 * @param again the parses more a block may be given from {@link #MOVED_ROUND} on
	 * @param near the nearest matches weighed at a place, whatever their lengths
	 * @param unit the tokens between two cuts
	 */
	private record Search(int[] ways, int[] blockBits, int again, int near, int unit) {

		static Search of(int length) {
			int unit = Math.clamp(Integer.highestOneBit(length >> 12), 16, 64);
			if (length < LARGE_IMAGE) {
				return new Search(new int[] { 1, 4, 8, 16, 32 }, new int[] { 66, 66, 66, 40, 20 }, 3, 16, unit);
			}
			// 100 bits more a block, for the tables its decoding builds
			return new Search(new int[] { 1, 4, 8, 16 }, new int[] { 166, 166, 166, 166 }, 1, 8, unit);
		}

	}

	/**
	 * A stream and the count of the image's last bytes it holds as they are.
	 */
	record Packed(byte[] stream, int tail) {
	}

	/**
	 * The stream of an image.
	 * @param image the bytes
	 * @return the stream, or null where no token can be decoded in place: an image of
	 * {@link HuffmanPackFormat#TAIL} bytes or fewer, or one whose blocks would be as long
	 * as their bytes
	 */
	static @Nullable Packed compress(byte[] image) {
		return compress(image, image.length < SMALL_IMAGE ? 1 : WasmParallel.threads());
	}

	/**
	 * The stream of an image, as {@link #compress(byte[])}.
	 * @param image the bytes
	 * @param threads the threads to share the work among: the stream is the same whatever
	 * their number
	 * @return the stream, or null
	 */
	static @Nullable Packed compress(byte[] image, int threads) {
		int coded = image.length - TAIL;
		if (coded <= 0) {
			return null;
		}
		Search search = Search.of(image.length);
		int distances = HuffmanPackFormat.distanceSlots(image.length);
		Matches matches = Matches.of(image, coded, search.near, threads);
		Tokens tokens = firstParse(image, coded, matches);
		List<Block> found = new ArrayList<>();
		for (int round = 0; round < search.ways.length; round++) {
			List<Block> blocks = round(image, matches, tokens, distances, search, round, threads);
			tokens = new Tokens();
			for (Block block : blocks) {
				tokens.add(block.tokens);
			}
			found.addAll(blocks);
		}
		return written(image, smallest(found, coded));
	}

	/**
	 * The blocks that make up the first {@code coded} bytes in the fewest, each of any
	 * round: the cheapest path over the places where blocks begin.
	 */
	private static List<Block> smallest(List<Block> found, int coded) {
		// a block's bytes count once every way to its first is known
		found.sort(Comparator.comparingInt(block -> block.from));
		long[] least = new long[coded + 1];
		Block[] last = new Block[coded + 1];
		Arrays.fill(least, 1, coded + 1, Long.MAX_VALUE);
		for (Block block : found) {
			long bytes = least[block.from] + (block.bits + 7) / 8;
			if (bytes < least[block.to]) {
				least[block.to] = bytes;
				last[block.to] = block;
			}
		}
		List<Block> blocks = new ArrayList<>();
		for (int at = coded; at > 0; at = last[at].from) {
			blocks.add(last[at]);
		}
		return blocks.reversed();
	}

	/** The tokens cut into blocks, and each block's bytes parsed again. */
	private static List<Block> round(byte[] image, Matches matches, Tokens tokens, int distances, Search search,
			int round, int threads) {
		int[] cuts = new Cuts(tokens, distances, search.unit, search.blockBits[round]).cut(threads,
				round >= MOVED_ROUND);
		int again = round >= MOVED_ROUND ? search.again : 0;
		int count = cuts.length - 1;
		// each block's symbols, and where its bytes begin
		Counts[] counts = new Counts[count];
		int[] places = new int[count + 1];
		for (int b = 0; b < count; b++) {
			counts[b] = new Counts(tokens, cuts[b], cuts[b + 1], distances);
			places[b + 1] = places[b] + tokens.bytes(cuts[b], cuts[b + 1]);
		}
		Block[] blocks = new Block[count];
		AtomicInteger next = new AtomicInteger();
		WasmParallel.forEach(threads, threads, thread -> {
			Parser parser = new Parser(image, matches, search.ways[round]);
			for (int b = next.getAndIncrement(); b < count; b = next.getAndIncrement()) {
				blocks[b] = parsed(parser, places[b], places[b + 1], counts, b, round, again);
			}
		});
		return Arrays.asList(blocks);
	}

	/**
	 * The block of the bytes from {@code from} to {@code to}: the smallest of the parses
	 * by the shares its symbols had among the tokens before, of one more by the lengths
	 * that one's codes have, and of up to {@code again} by the smallest one's shares and
	 * header, until one is no smaller. A parse goes on using what the tokens before used:
	 * in the first round, whose tokens are the greedy ones, it is also done by the shares
	 * of the blocks beside and with every symbol alike.
	 */
	private static Block parsed(Parser parser, int from, int to, Counts[] counts, int b, int round, int again) {
		boolean header = round >= HEADER_ROUND;
		int distances = counts[b].distance.length;
		Block best = new Block(parser, from, to, Prices.ofShares(counts[b]), distances, header);
		if (round == 0) {
			best = best.orSmaller(new Block(parser, from, to, Prices.alike(distances), distances, header));
			for (int beside : new int[] { b - 1, b + 1 }) {
				if (beside >= 0 && beside < counts.length) {
					best = best
						.orSmaller(new Block(parser, from, to, Prices.ofShares(counts[beside]), distances, header));
				}
			}
		}
		best = best.orSmaller(new Block(parser, from, to, Prices.ofLengths(best.lengths), distances, header));
		Block before = null;
		for (int turn = 0; turn < again && best != before; turn++) {
			before = best;
			best = best.orSmaller(new Block(parser, from, to, Prices.ofUses(best), distances, header));
		}
		return best;
	}

	/** The bytes of a block as tokens, the lengths of its codes and the bits it takes. */
	private static final class Block {

		final int from;

		final int to;

		final Tokens tokens;

		final Counts counts;

		final Lengths lengths;

		final long bits;

		Block(Parser parser, int from, int to, Prices prices, int distances, boolean withHeader) {
			this.from = from;
			this.to = to;
			this.tokens = parser.parse(from, to, prices);
			this.counts = new Counts(this.tokens, 0, this.tokens.count, distances);
			this.lengths = withHeader ? Lengths.withHeader(this.counts) : Lengths.ofTokens(this.counts);
			this.bits = this.counts.plain + this.lengths.bits;
		}

		Block orSmaller(Block other) {
			return other.bits < this.bits ? other : this;
		}

	}

	// --- the stream ---

	/** The blocks as a stream that is decoded where the image stands, or null. */
	private static @Nullable Packed written(byte[] image, List<Block> blocks) {
		BitWriter out = new BitWriter();
		// What the tokens written so far need of the room in front of the stream: the
		// most a token's last byte lies past the byte its first bit is read from, less
		// the seven bytes read ahead; and the most a block's last byte lies past the
		// block's own end.
		long need = Long.MIN_VALUE;
		// The last token behind which the stream may end: {bits, bytes written, the code
		// of its block's end, that one's length}; and the tokens behind it.
		long[] last = null;
		int tokensLeft = 0;
		int[] kept = new int[REPEATS];
		int at = 0;
		for (int b = 0; b < blocks.size(); b++) {
			Tokens tokens = blocks.get(b).tokens;
			Lengths lengths = blocks.get(b).lengths;
			int[] main = written(lengths.main);
			int[] far = written(lengths.distance);
			int endLength = lengths.main[END_OF_BLOCK];
			long start = out.bits();
			new Header(lengths.main, lengths.distance).write(out);
			Arrays.fill(kept, 0);
			for (int i = 0; i < tokens.count; i++) {
				long first = out.bits();
				int length = tokens.length[i];
				int distance = tokens.distance[i];
				if (length == 0) {
					out.code(main, lengths.main, distance);
					at++;
				}
				else {
					int kind = kind(kept, distance);
					int slot = slot(length - MIN_MATCH);
					out.code(main, lengths.main, LITERALS + kind * LENGTH_SLOTS + slot);
					out.plain(length - MIN_MATCH - slotBase(slot), slotBits(slot));
					if (kind == 0) {
						int farSlot = slot(distance - 1);
						out.code(far, lengths.distance, farSlot);
						out.plain(distance - 1 - slotBase(farSlot), slotBits(farSlot));
					}
					at += length;
				}
				need = Math.max(need, at - (start / 8 + (first - start + 7) / 8) - 7);
				tokensLeft++;
				if (need <= at - (out.bits() + endLength + 7) / 8) {
					last = new long[] { out.bits(), at, main[END_OF_BLOCK], endLength };
					tokensLeft = 0;
				}
			}
			out.code(main, lengths.main, END_OF_BLOCK);
			out.align();
			need = Math.max(need, at - out.bits() / 8);
		}
		if (last == null) {
			return null;
		}
		byte[] coded;
		if (tokensLeft == 0) {
			coded = out.bytes();
		}
		else {
			BitWriter cut = out.cut(last[0]);
			cut.plain((int) last[2], (int) last[3]);
			cut.align();
			coded = cut.bytes();
		}
		int written = (int) last[1];
		if (coded.length >= written) {
			return null;
		}
		int tail = image.length - written;
		byte[] stream = Arrays.copyOf(coded, coded.length + tail);
		System.arraycopy(image, written, stream, coded.length, tail);
		return new Packed(stream, tail);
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
			room(1);
			this.length[this.count] = length;
			this.distance[this.count] = distance;
			this.count++;
		}

		void add(Tokens tokens) {
			room(tokens.count);
			System.arraycopy(tokens.length, 0, this.length, this.count, tokens.count);
			System.arraycopy(tokens.distance, 0, this.distance, this.count, tokens.count);
			this.count += tokens.count;
		}

		private void room(int more) {
			if (this.count + more > this.length.length) {
				int size = Math.max(this.count + more, this.length.length * 2);
				this.length = Arrays.copyOf(this.length, size);
				this.distance = Arrays.copyOf(this.distance, size);
			}
		}

		/** The image's bytes the tokens from..to are. */
		int bytes(int from, int to) {
			int bytes = 0;
			for (int i = from; i < to; i++) {
				bytes += Math.max(1, this.length[i]);
			}
			return bytes;
		}

	}

	// --- the matches ---

	/** The bytes the same from two places on, the first {@code from} known to be. */
	private static int same(byte[] in, int a, int b, int from, int limit) {
		int length = from;
		while (length < limit && in[a + length] == in[b + length]) {
			length++;
		}
		return length;
	}

	/**
	 * The matches worth weighing at every place: the nearest ones, as the distance of one
	 * that is no longer than a nearer one may pay where it is used again, and from there
	 * on each one longer than every nearer one.
	 * <p>
	 * The earlier places of the same first two bytes stand in a binary tree ordered by
	 * the bytes that follow them, a nearer place always above a farther one: a treap
	 * (Seidel and Aragon, "Randomized search trees", 1996) whose priorities are the
	 * places. The next place becomes the root: the walk down to where it belongs splits
	 * the tree into what is less and what is greater, and meets the nearest place of each
	 * longer match on its way. A pair's tree is one thread's.
	 */
	private static final class Matches {

		/** The matches of a place at the most, the longest one always among them. */
		private static final int MOST = 32;

		/** The nodes a place's walk meets at the most. */
		private static final int MAX_WALK = 1024;

		private static final int CHUNK_BITS = 16;

		private final byte[] in;

		private final int n;

		/** Where each place's matches stand: a chunk and an index there, or -1. */
		private final int[] at;

		/** For each place with matches how many, then a length and a distance each. */
		private final int[][] chunks;

		private final AtomicInteger chunksUsed = new AtomicInteger();

		/** Of each place the tree of what is less, then that of what is greater. */
		private int[] trees;

		/** Of each place the nearest earlier one of the same first three bytes, or -1. */
		private int[] alike;

		private Matches(byte[] in, int n) {
			this.in = in;
			this.n = n;
			this.at = new int[n];
			this.trees = new int[2 * n];
			this.alike = new int[n];
			this.chunks = new int[(int) ((1L + 2 * MOST) * n >> CHUNK_BITS - 1) + WasmParallel.MAX_THREADS][];
			Arrays.fill(this.at, -1);
		}

		/**
		 * The matches of the first {@code n} places of {@code in}, up to {@code near} of
		 * them whatever their lengths.
		 */
		static Matches of(byte[] in, int n, int near, int threads) {
			Matches matches = new Matches(in, n);
			// the places by their first two bytes, in order
			int[] ends = new int[1 << 16];
			for (int i = 0; i + 1 < n; i++) {
				ends[matches.pair(i)]++;
			}
			long[] pairs = new long[ends.length];
			for (int pair = 0, sum = 0; pair < ends.length; pair++) {
				pairs[pair] = (long) -ends[pair] << 16 | pair;
				sum += ends[pair];
				ends[pair] = sum;
			}
			int[] places = new int[n];
			for (int i = n - 2; i >= 0; i--) {
				places[--ends[matches.pair(i)]] = i;
			}
			// the pair of the most places first, so that none is left for the end
			Arrays.sort(pairs);
			AtomicInteger next = new AtomicInteger();
			WasmParallel.forEach(threads, threads, thread -> {
				Store store = matches.new Store();
				// the last place of a pair by the byte that follows
				int[] last = new int[1 << 8];
				for (int p = next.getAndIncrement(); p < pairs.length; p = next.getAndIncrement()) {
					int from = ends[(int) pairs[p] & 0xffff];
					int to = from - (int) (pairs[p] >> 16);
					Arrays.fill(last, -1);
					for (int k = from; k < to; k++) {
						int before = k == from ? -1 : places[k - 1];
						int known = matches.nearest(places[k], before, last, near, store);
						matches.insert(places[k], before, known, store);
					}
				}
			});
			matches.trees = new int[0];
			matches.alike = new int[0];
			return matches;
		}

		private int pair(int i) {
			return (this.in[i] & 0xff) << 8 | (this.in[i + 1] & 0xff);
		}

		/**
		 * Stores the match at {@code before}, the nearest place of the same two bytes,
		 * and the nearest ones of three bytes or more, up to {@code near} in all; the
		 * distance of the last of them.
		 */
		private int nearest(int i, int before, int[] last, int near, Store store) {
			int limit = Math.min(MAX_MATCH, this.n - i);
			int third = this.in[i + 2] & 0xff;
			int distance = 0;
			if (before >= 0 && before != last[third] && i - before <= MAX_DISTANCE) {
				distance = i - before;
				store.add(MIN_MATCH, distance);
			}
			this.alike[i] = last[third];
			last[third] = i;
			int length = MIN_MATCH + 1;
			for (int at = this.alike[i]; at >= 0 && i - at <= MAX_DISTANCE && length <= limit && length < NICE_MATCH
					&& store.count < near; at = this.alike[at]) {
				distance = i - at;
				length = same(this.in, at, i, MIN_MATCH + 1, limit);
				store.add(length, distance);
			}
			return distance;
		}

		/**
		 * Makes the place the root of its tree, whose root {@code node} is so far, and
		 * stores the matches farther than {@code known} that are longer than every nearer
		 * one.
		 */
		private void insert(int i, int node, int known, Store store) {
			int limit = Math.min(MAX_MATCH, this.n - i);
			// where the next node that is less hangs, and the next that is greater
			int less = 2 * i;
			int greater = less + 1;
			int lessLength = 2;
			int greaterLength = 2;
			int best = 0;
			for (int walked = 0; node >= 0 && i - node <= MAX_DISTANCE && walked < MAX_WALK; walked++) {
				// the place and all nodes below lie between the last two met on either
				// side, and share what those two share with it
				int length = same(this.in, node, i, Math.min(lessLength, greaterLength), limit);
				if (length > best) {
					best = length;
					if (i - node > known) {
						store.add(length, i - node);
					}
				}
				if (length == limit) {
					// the same as far as a match reaches: the nearer place stands for
					// both
					this.trees[less] = this.trees[2 * node];
					this.trees[greater] = this.trees[2 * node + 1];
					store.end(i);
					return;
				}
				if ((this.in[node + length] & 0xff) < (this.in[i + length] & 0xff)) {
					this.trees[less] = node;
					less = 2 * node + 1;
					lessLength = length;
					node = this.trees[less];
				}
				else {
					this.trees[greater] = node;
					greater = 2 * node;
					greaterLength = length;
					node = this.trees[greater];
				}
			}
			this.trees[less] = -1;
			this.trees[greater] = -1;
			store.end(i);
		}

		/** The chunk that holds the matches of a place that has any. */
		int[] chunk(int i) {
			return this.chunks[this.at[i] >>> CHUNK_BITS];
		}

		/** Where in its chunk a place's matches begin with their count, or -1. */
		int index(int i) {
			return this.at[i] < 0 ? -1 : this.at[i] & (1 << CHUNK_BITS) - 1;
		}

		/** The chunks one thread fills. */
		private final class Store {

			private int[] chunk = new int[0];

			private int base;

			private int size;

			private int count;

			void add(int length, int distance) {
				if (this.count == 0 && this.size + 1 + 2 * MOST > this.chunk.length) {
					int number = Matches.this.chunksUsed.getAndIncrement();
					this.chunk = new int[1 << CHUNK_BITS];
					// a place past 2^31 integers of them has none
					this.base = number < 1 << 31 - CHUNK_BITS ? number << CHUNK_BITS : Integer.MIN_VALUE;
					this.size = 0;
					Matches.this.chunks[number] = this.chunk;
				}
				this.count = Math.min(this.count + 1, MOST);
				this.chunk[this.size + 2 * this.count - 1] = length;
				this.chunk[this.size + 2 * this.count] = distance;
			}

			void end(int i) {
				if (this.count > 0) {
					this.chunk[this.size] = this.count;
					Matches.this.at[i] = this.base | this.size;
					this.size += 1 + 2 * this.count;
					this.count = 0;
				}
			}

		}

	}

	/**
	 * The parse the first blocks are cut from: at each place the longest match; a match
	 * at a distance kept is taken where it is no more than two bytes shorter, being told
	 * in a few bits; a literal is taken where the next byte starts a match more than one
	 * byte longer.
	 */
	private static Tokens firstParse(byte[] in, int n, Matches matches) {
		Tokens tokens = new Tokens();
		int[] kept = new int[REPEATS];
		int i = 0;
		while (i < n) {
			long match = firstMatch(in, n, i, kept, matches);
			int length = (int) (match >>> 32);
			if (length == 0) {
				tokens.add(0, in[i] & 0xff);
				i++;
			}
			else {
				tokens.add(length, (int) match);
				kind(kept, (int) match);
				i += length;
			}
		}
		return tokens;
	}

	/** The first parse's match at a place, {@code length << 32 | distance}, or 0. */
	private static long firstMatch(byte[] in, int n, int i, int[] kept, Matches matches) {
		long longest = longest(matches, i);
		int best = (int) (longest >>> 32);
		int limit = Math.min(MAX_MATCH, n - i);
		long repeated = 0;
		for (int k = 0; k < REPEATS && kept[k] != 0; k++) {
			int length = same(in, i - kept[k], i, 0, limit);
			if (length > repeated >>> 32) {
				repeated = (long) length << 32 | kept[k];
			}
		}
		if (repeated >>> 32 >= MIN_MATCH && (repeated >>> 32) + 2 >= best) {
			return repeated;
		}
		// a short match far away costs more than its literals
		if (best == 3 && (int) longest > 4096 || best == 2 && (int) longest > 64) {
			return 0;
		}
		return best < NICE_MATCH && i + 1 < n && longest(matches, i + 1) >>> 32 > best + 1 ? 0 : longest;
	}

	/** The nearest of the longest matches at a place, as {@link #firstMatch} gives it. */
	private static long longest(Matches matches, int i) {
		int at = matches.index(i);
		if (at < 0) {
			return 0;
		}
		int[] chunk = matches.chunk(i);
		int longest = at + 1;
		for (int k = at + 3; k < at + 2 * chunk[at]; k += 2) {
			longest = chunk[k] > chunk[longest] ? k : longest;
		}
		return (long) chunk[longest] << 32 | chunk[longest + 1];
	}

	// --- the parse of a block ---

	/** What each symbol costs a block with its plain bits, in sixteenths of a bit. */
	private static final class Prices {

		private static final int FRACTION = 4;

		/** What a symbol never used costs past the longest code. */
		private static final int UNSEEN = 2;

		final int[] literal;

		/** At {@code kind * (MAX_MATCH + 1) + length}. */
		final int[] length = new int[(1 + REPEATS) * (MAX_MATCH + 1)];

		/** By the distance's slot. */
		final int[] distance;

		private Prices(int[] main, int[] distance) {
			this.literal = Arrays.copyOf(main, END_OF_BLOCK);
			for (int kind = 0; kind <= REPEATS; kind++) {
				for (int length = MIN_MATCH; length <= MAX_MATCH; length++) {
					int slot = slot(length - MIN_MATCH);
					this.length[kind * (MAX_MATCH + 1) + length] = main[LITERALS + kind * LENGTH_SLOTS + slot]
							+ (slotBits(slot) << FRACTION);
				}
			}
			this.distance = distance;
			for (int s = 0; s < distance.length; s++) {
				this.distance[s] += slotBits(s) << FRACTION;
			}
		}

		/**
		 * By the symbols' shares of their block, which a code's whole bits only come near
		 * to: the parse then changes the shares, and the codes with them.
		 */
		static Prices ofShares(Counts counts) {
			return new Prices(shares(counts.main, MAIN_BITS), shares(counts.distance, DISTANCE_BITS));
		}

		/** Every symbol of a code as dear as the others. */
		static Prices alike(int distances) {
			int[] main = new int[MAIN_SYMBOLS];
			int[] distance = new int[distances];
			Arrays.fill(main, (int) Math.round(log2(main.length) * (1 << FRACTION)));
			Arrays.fill(distance, (int) Math.round(log2(distance.length) * (1 << FRACTION)));
			return new Prices(main, distance);
		}

		static Prices ofLengths(Lengths lengths) {
			return new Prices(whole(lengths.main, MAIN_BITS), whole(lengths.distance, DISTANCE_BITS));
		}

		/**
		 * By the shares of a block's symbols, each use of one bearing its part of what
		 * the header tells the symbol's length in: a symbol of few uses is not worth its
		 * length.
		 */
		static Prices ofUses(Block block) {
			int[] main = shares(block.counts.main, MAIN_BITS);
			int[] distance = shares(block.counts.distance, DISTANCE_BITS);
			header(main, block.counts.main, block.lengths.main, block.lengths.pre);
			header(distance, block.counts.distance, block.lengths.distance, block.lengths.pre);
			return new Prices(main, distance);
		}

		private static void header(int[] price, int[] counts, int[] lengths, int[] pre) {
			for (int s = 0; s < price.length; s++) {
				if (counts[s] > 0) {
					price[s] += (pre[lengths[s]] << FRACTION) / counts[s];
				}
			}
		}

		/** The bits of each count's share; one never counted is three tenths of one. */
		private static int[] shares(int[] counts, int longest) {
			long all = 1;
			for (int count : counts) {
				all += count;
			}
			int[] price = new int[counts.length];
			for (int s = 0; s < price.length; s++) {
				boolean seen = counts[s] > 0;
				double bits = log2(seen ? all / (double) counts[s] : all / 0.3);
				price[s] = (int) Math.round(Math.min(bits, seen ? longest : longest + UNSEEN) * (1 << FRACTION));
			}
			return price;
		}

		private static int[] whole(int[] lengths, int longest) {
			int[] price = new int[lengths.length];
			for (int s = 0; s < price.length; s++) {
				price[s] = (lengths[s] > 0 ? lengths[s] : longest + UNSEEN) << FRACTION;
			}
			return price;
		}

	}

	/** The same on every machine. */
	private static double log2(double x) {
		return StrictMath.log(x) / StrictMath.log(2);
	}

	/**
	 * The cheapest tokens of a block's bytes by given prices: the cheapest path over the
	 * places, where a token's price depends on the distances kept and so on the way to
	 * its place. Up to {@code ways} ways are kept to each place, the cheapest first, no
	 * two with the same last three distances: a way that costs a few bits more may hold
	 * the distance the next matches are at.
	 */
	private static final class Parser {

		/** The bytes looked over before their tokens are settled. */
		private static final int REACH = 1 << 14;

		/** A way that costs this much more than the cheapest to its place is left. */
		private static final int MARGIN = 16 << Prices.FRACTION;

		private final byte[] in;

		private final Matches matches;

		private final int ways;

		// A way is a number: its place in this reach times the ways, and its rank there.

		/** Of each way what it costs. */
		private final int[] cost;

		/** The way it comes from, by a token that ends at its place. */
		private final int[] from;

		/** That token's distance, 0 a literal's. */
		private final int[] distance;

		/** A number for the last three distances behind it: others, another number. */
		private final int[] state;

		/** The distances kept behind it, once the ways of its place are weighed. */
		private final int[] kept;

		/** Of each place how many ways are kept to it. */
		private final byte[] standing;

		/** What a way to each place has to cost less than to be kept. */
		private final int[] bound;

		private final int[] settled;

		// the parse at hand

		private Prices prices = new Prices(new int[MAIN_SYMBOLS], new int[0]);

		private int base;

		private int end;

		Parser(byte[] in, Matches matches, int ways) {
			this.in = in;
			this.matches = matches;
			this.ways = ways;
			int places = Math.min(REACH, in.length) + MAX_MATCH + 1;
			this.cost = new int[places * ways];
			this.from = new int[places * ways];
			this.distance = new int[places * ways];
			this.state = new int[places * ways];
			this.kept = new int[places * ways * REPEATS];
			this.standing = new byte[places];
			this.bound = new int[places];
			this.settled = new int[2 * places];
		}

		/** The tokens of the bytes from {@code start} to {@code end}. */
		Tokens parse(int start, int end, Prices prices) {
			Tokens tokens = new Tokens();
			this.prices = prices;
			this.end = end;
			Arrays.fill(this.kept, 0, REPEATS, 0);
			for (this.base = start; this.base < end;) {
				int reach = Math.min(REACH, end - this.base);
				int places = Math.min(reach + MAX_MATCH, end - this.base) + 1;
				Arrays.fill(this.standing, 0, places, (byte) 0);
				Arrays.fill(this.bound, 0, places, Integer.MAX_VALUE);
				this.cost[0] = 0;
				this.standing[0] = 1;
				this.state[0] = state(this.kept[0], this.kept[1], this.kept[2]);
				int p = 0;
				while (p < reach) {
					p += this.standing[p] == 0 ? 1 : place(p);
				}
				while (this.standing[p] == 0) {
					p++;
				}
				settle(p, tokens);
				// the distances kept there are the next reach's first
				arrive(p * this.ways);
				System.arraycopy(this.kept, p * this.ways * REPEATS, this.kept, 0, REPEATS);
				this.base += p;
			}
			return tokens;
		}

		/** The tokens of the cheapest way to {@code p}. */
		private void settle(int p, Tokens tokens) {
			int count = 0;
			for (int way = p * this.ways; way >= this.ways; way = this.from[way]) {
				int before = this.from[way] / this.ways;
				boolean literal = this.distance[way] == 0;
				this.settled[2 * count] = literal ? 0 : way / this.ways - before;
				this.settled[2 * count + 1] = literal ? this.in[this.base + before] & 0xff : this.distance[way];
				count++;
			}
			for (int t = count - 1; t >= 0; t--) {
				tokens.add(this.settled[2 * t], this.settled[2 * t + 1]);
			}
		}

		/** Weighs every token at {@code p}; how far the next place to weigh is. */
		private int place(int p) {
			int longest = 0;
			int first = p * this.ways;
			for (int way = first; way < first + this.standing[p]; way++) {
				if (this.cost[way] > this.cost[first] + MARGIN) {
					break;
				}
				if (p > 0) {
					arrive(way);
				}
				int i = this.base + p;
				reach(p + 1, this.cost[way] + this.prices.literal[this.in[i] & 0xff], way, 0, this.state[way]);
				int limit = Math.min(MAX_MATCH, this.end - i);
				if (limit >= MIN_MATCH) {
					longest = Math.max(longest, again(p, way, limit));
					// from a dearer way it leads to the same distance for more
					if (way == first && this.matches.index(i) >= 0) {
						longest = Math.max(longest, far(p, way, limit));
					}
				}
			}
			return longest >= NICE_MATCH ? longest : 1;
		}

		/**
		 * The distances kept behind a way: those of the way it comes from, moved as its
		 * token moves them.
		 */
		private void arrive(int way) {
			int[] kept = this.kept;
			int o = this.from[way] * REPEATS;
			int t = way * REPEATS;
			int d = this.distance[way];
			int k0 = kept[o];
			int k1 = kept[o + 1];
			int k2 = kept[o + 2];
			int k3 = kept[o + 3];
			if (d == 0 || d == k0) {
				kept[t] = k0;
				kept[t + 1] = k1;
				kept[t + 2] = k2;
				kept[t + 3] = k3;
				return;
			}
			kept[t] = d;
			kept[t + 1] = k0;
			kept[t + 2] = d == k1 ? k2 : k1;
			kept[t + 3] = d == k1 || d == k2 ? k3 : k2;
		}

		private static int state(int k0, int k1, int k2) {
			return (k0 * 0x2F0B4C47 + k1) * 0x2F0B4C47 + k2;
		}

		/** Weighs the matches at the distances kept; the longest one's length. */
		private int again(int p, int way, int limit) {
			int i = this.base + p;
			int o = way * REPEATS;
			int k0 = this.kept[o];
			int k1 = this.kept[o + 1];
			int k2 = this.kept[o + 2];
			int longest = 0;
			for (int kind = 1; kind <= REPEATS; kind++) {
				int d = this.kept[o + kind - 1];
				if (d != 0 && this.in[i] == this.in[i - d] && this.in[i + 1] == this.in[i + 1 - d]) {
					int length = same(this.in, i - d, i, MIN_MATCH, limit);
					lengths(p, way, MIN_MATCH, length, kind, this.cost[way], d,
							kind == 1 ? this.state[way] : state(d, k0, kind == 2 ? k2 : k1));
					longest = Math.max(longest, length);
				}
			}
			return longest;
		}

		/**
		 * Weighs the matches found, their distances told in full: each at the lengths no
		 * nearer one has, or at its own where there are none.
		 */
		private int far(int p, int way, int limit) {
			int i = this.base + p;
			int[] found = this.matches.chunk(i);
			int at = this.matches.index(i);
			int last = at + 2 * found[at];
			int o = way * REPEATS;
			int k0 = this.kept[o];
			int k1 = this.kept[o + 1];
			int k2 = this.kept[o + 2];
			int k3 = this.kept[o + 3];
			int longest = MIN_MATCH - 1;
			for (at++; at < last; at += 2) {
				int length = Math.min(limit, found[at]);
				int d = found[at + 1];
				// a distance kept is weighed at its fewer bits
				if (d != k0 && d != k1 && d != k2 && d != k3) {
					lengths(p, way, Math.min(length, longest + 1), length, 0,
							this.cost[way] + this.prices.distance[slot(d - 1)], d, state(d, k0, k1));
					longest = Math.max(longest, length);
				}
			}
			return longest;
		}

		/** Weighs a match at every length from {@code least} on. */
		private void lengths(int p, int way, int least, int most, int kind, int cost, int d, int state) {
			int[] price = this.prices.length;
			int priceAt = kind * (MAX_MATCH + 1);
			for (int length = most >= NICE_MATCH ? most : least; length <= most; length++) {
				reach(p + length, cost + price[priceAt + length], way, d, state);
			}
		}

		private void reach(int p, int cost, int from, int d, int state) {
			if (cost < this.bound[p]) {
				keep(p, cost, from, d, state);
			}
		}

		/** Keeps a way to {@code p}, in the place of a dearer one of its state. */
		private void keep(int p, int cost, int from, int d, int state) {
			int first = p * this.ways;
			int count = this.standing[p];
			int way = first;
			while (way < first + count && this.state[way] != state) {
				way++;
			}
			if (way < first + count) {
				if (this.cost[way] <= cost) {
					return;
				}
			}
			else if (count == this.ways) {
				way--;
			}
			else {
				count++;
				this.standing[p] = (byte) count;
			}
			for (; way > first && this.cost[way - 1] > cost; way--) {
				this.cost[way] = this.cost[way - 1];
				this.from[way] = this.from[way - 1];
				this.distance[way] = this.distance[way - 1];
				this.state[way] = this.state[way - 1];
			}
			this.cost[way] = cost;
			this.from[way] = from;
			this.distance[way] = d;
			this.state[way] = state;
			int most = this.cost[first] + MARGIN;
			this.bound[p] = count == this.ways ? Math.min(most, this.cost[first + count - 1]) : most;
		}

	}

	// --- the blocks ---

	/**
	 * Where the blocks begin: the cheapest path over the cuts every {@link #unit} tokens,
	 * a block's bits estimated as its tokens' shares take and, by a linear fit to the
	 * headers of a Spring Boot image's blocks, what its codes' lengths do. A cut may then
	 * be moved to the token where the two blocks beside it take the fewest.
	 */
	private static final class Cuts {

		/** The tokens of a block at the most, as it is cut. */
		private static final int MAX_BLOCK = 16384;

		// In 1/256 of a bit.

		private static final int FRACTION = 8;

		/** A symbol the block has, and one that starts a run of such. */
		private static final int PER_SYMBOL = 617;

		private static final int PER_RUN = 1356;

		private static final int PER_DISTANCE = 1207;

		private static final int PER_DISTANCE_RUN = 1164;

		/** What whole bits lose on a symbol written. */
		private static final int PER_CODE = 10;

		/** Each count times its binary logarithm. */
		private static final int[] X_LOG = new int[MAX_BLOCK + 1];

		static {
			for (int x = 2; x < X_LOG.length; x++) {
				X_LOG[x] = (int) Math.round(x * log2(x) * (1 << FRACTION));
			}
		}

		private final int count;

		private final int distances;

		/** The tokens between two cuts. */
		private final int unit;

		private final int blockBits;

		/** Each token's symbol of the main code. */
		private final short[] main;

		/** Its symbol of the distance code, or -1. */
		private final byte[] far;

		/** Each unit's plain bits. */
		private final int[] plain;

		Cuts(Tokens tokens, int distances, int unit, int blockBits) {
			this.count = tokens.count;
			this.distances = distances;
			this.unit = unit;
			this.blockBits = blockBits << FRACTION;
			this.main = new short[this.count];
			this.far = new byte[this.count];
			this.plain = new int[(this.count + this.unit - 1) / this.unit];
			int[] kept = new int[REPEATS];
			for (int i = 0; i < this.count; i++) {
				token(tokens, i, kept);
			}
		}

		// as if no block began anew with no distance kept
		private void token(Tokens tokens, int i, int[] kept) {
			int distance = tokens.distance[i];
			this.main[i] = (short) distance;
			this.far[i] = -1;
			if (tokens.length[i] > 0) {
				int kind = kind(kept, distance);
				int slot = slot(tokens.length[i] - MIN_MATCH);
				this.main[i] = (short) (LITERALS + kind * LENGTH_SLOTS + slot);
				this.plain[i / this.unit] += slotBits(slot);
				if (kind == 0) {
					this.far[i] = (byte) slot(distance - 1);
					this.plain[i / this.unit] += slotBits(this.far[i]);
				}
			}
		}

		/**
		 * The blocks' bounds in tokens, from 0 to the count of them.
		 * @param threads the threads to share the work among
		 * @param moved whether a cut may stand between any two tokens
		 */
		int[] cut(int threads, boolean moved) {
			int units = this.plain.length;
			int[][] bits = new int[units][];
			AtomicInteger next = new AtomicInteger();
			WasmParallel.forEach(threads, threads, thread -> {
				Run run = new Run();
				for (int u = next.getAndIncrement(); u < units; u = next.getAndIncrement()) {
					bits[u] = run.bits(u);
				}
			});
			long[] least = new long[units + 1];
			int[] from = new int[units + 1];
			Arrays.fill(least, 1, units + 1, Long.MAX_VALUE);
			for (int u = 0; u < units; u++) {
				for (int k = 0; k < bits[u].length; k++) {
					if (least[u] + bits[u][k] < least[u + k + 1]) {
						least[u + k + 1] = least[u] + bits[u][k];
						from[u + k + 1] = u;
					}
				}
			}
			int blocks = 0;
			for (int u = units; u > 0; u = from[u]) {
				blocks++;
			}
			int[] cuts = new int[blocks + 1];
			for (int u = units; u > 0; u = from[u]) {
				cuts[blocks--] = Math.min(this.count, u * this.unit);
			}
			if (moved) {
				move(cuts);
			}
			return cuts;
		}

		/** Each cut in turn, by a unit at the most and no block longer than it may be. */
		private void move(int[] cuts) {
			Run left = new Run();
			Run right = new Run();
			for (int b = 1; b < cuts.length - 1; b++) {
				int first = Math.max(Math.max(cuts[b - 1] + 1, cuts[b] - this.unit), cuts[b + 1] - MAX_BLOCK);
				int last = Math.min(Math.min(cuts[b + 1] - 1, cuts[b] + this.unit), cuts[b - 1] + MAX_BLOCK);
				left.start();
				left.grow(cuts[b - 1], first);
				right.start();
				right.grow(first, cuts[b + 1]);
				int least = left.bits() + right.bits();
				cuts[b] = first;
				for (int i = first; i < last; i++) {
					left.count(i, 1);
					right.count(i, -1);
					int bits = left.bits() + right.bits();
					if (bits < least) {
						least = bits;
						cuts[b] = i + 1;
					}
				}
			}
		}

		/** A run of tokens that grows, or shrinks, by one at a time. */
		private final class Run {

			// a symbol's count behind that of the one before it, none before the first
			private final int[] mains = new int[MAIN_SYMBOLS + 2];

			private final int[] fars = new int[Cuts.this.distances + 2];

			private int tokens;

			private int farCount;

			private int logs;

			private int header;

			/** The bits of the blocks that begin at a unit: of one unit, of two, on. */
			int[] bits(int unit) {
				start();
				int size = Cuts.this.unit;
				int start = unit * size;
				int[] bits = new int[Math.min(MAX_BLOCK / size, Cuts.this.plain.length - unit)];
				int plain = 0;
				for (int k = 0; k < bits.length; k++) {
					grow(start + k * size, Math.min(Cuts.this.count, start + (k + 1) * size));
					plain += Cuts.this.plain[unit + k];
					bits[k] = bits() + (plain << FRACTION);
				}
				return bits;
			}

			void start() {
				Arrays.fill(this.mains, 0);
				Arrays.fill(this.fars, 0);
				this.tokens = 0;
				this.farCount = 0;
				this.logs = 0;
				this.header = Cuts.this.blockBits;
			}

			/** The bits of a block of these tokens but for the plain ones. */
			int bits() {
				return X_LOG[this.tokens] + X_LOG[this.farCount] - this.logs + this.header
						+ PER_CODE * (this.tokens + this.farCount);
			}

			void grow(int from, int to) {
				for (int i = from; i < to; i++) {
					count(i, 1);
				}
			}

			/** The token {@code i} one time more, or by -1 one time less. */
			void count(int i, int by) {
				this.tokens += by;
				count(this.mains, Cuts.this.main[i] + 1, by, PER_SYMBOL, PER_RUN);
				if (Cuts.this.far[i] >= 0) {
					this.farCount += by;
					count(this.fars, Cuts.this.far[i] + 1, by, PER_DISTANCE, PER_DISTANCE_RUN);
				}
			}

			private void count(int[] counts, int s, int by, int perSymbol, int perRun) {
				int before = counts[s];
				int after = before + by;
				counts[s] = after;
				this.logs += X_LOG[after] - X_LOG[before];
				if (before == 0 || after == 0) {
					// a run of its own, one longer, or two made one
					int runs = 1 - (counts[s - 1] > 0 ? 1 : 0) - (counts[s + 1] > 0 ? 1 : 0);
					this.header += by * (perSymbol + perRun * runs);
				}
			}

		}

	}

	/**
	 * How often each symbol stands in a block of tokens, its end with them, and the plain
	 * bits beside them.
	 */
	private static final class Counts {

		final int[] main = new int[MAIN_SYMBOLS];

		final int[] distance;

		long plain;

		Counts(Tokens tokens, int from, int to, int distances) {
			this.distance = new int[distances];
			int[] kept = new int[REPEATS];
			for (int i = from; i < to; i++) {
				count(tokens.length[i], tokens.distance[i], kept);
			}
			this.main[END_OF_BLOCK]++;
		}

		private void count(int length, int distance, int[] kept) {
			if (length == 0) {
				this.main[distance]++;
				return;
			}
			int kind = kind(kept, distance);
			int slot = slot(length - MIN_MATCH);
			this.main[LITERALS + kind * LENGTH_SLOTS + slot]++;
			this.plain += slotBits(slot);
			if (kind == 0) {
				int farSlot = slot(distance - 1);
				this.distance[farSlot]++;
				this.plain += slotBits(farSlot);
			}
		}

	}

	// --- the codes ---

	/** The lengths of a block's two codes. */
	private static final class Lengths {

		final int[] main;

		final int[] distance;

		/** The bits of the block's codes and of its header. */
		final long bits;

		/** The lengths of the code the header is written in. */
		private final int[] pre;

		private Lengths(Counts counts, int[] main, int[] distance) {
			this.main = main;
			this.distance = distance;
			Header header = new Header(main, distance);
			this.pre = header.lengths;
			this.bits = header.bits() + bits(counts.main, main) + bits(counts.distance, distance);
		}

		private static long bits(int[] counts, int[] lengths) {
			long bits = 0;
			for (int s = 0; s < counts.length; s++) {
				bits += (long) counts[s] * lengths[s];
			}
			return bits;
		}

		/** The lengths under which the tokens take the fewest bits. */
		static Lengths ofTokens(Counts counts) {
			return new Lengths(counts, codeLengths(counts.main, MAIN_BITS),
					codeLengths(counts.distance, DISTANCE_BITS));
		}

		/**
		 * The lengths under which the tokens and the header take the fewest bits found: a
		 * length that goes on with the one before costs its header less than the one that
		 * suits its symbol best. A header's own code is that of the lengths before, so
		 * the lengths are chosen again by those chosen.
		 */
		static Lengths withHeader(Counts counts) {
			Lengths best = ofTokens(counts);
			int[] before = new int[0];
			Lengths lengths = best;
			for (int turn = 0; turn < 8 && lengths != null && !Arrays.equals(lengths.pre, before); turn++) {
				before = lengths.pre;
				lengths = nearest(counts, before);
				best = lengths != null && lengths.bits < best.bits ? lengths : best;
			}
			return best;
		}

		/**
		 * The lengths of the fewest bits among those the prices for a code's space give
		 * that leave both codes within their space (Kraft's inequality), or null: the
		 * price of each code's is halved down to between one that does and one that does
		 * not.
		 */
		private static @Nullable Lengths nearest(Counts counts, int[] pre) {
			int symbols = MAIN_SYMBOLS + counts.distance.length;
			int[] all = Arrays.copyOf(counts.main, symbols);
			System.arraycopy(counts.distance, 0, all, MAIN_SYMBOLS, counts.distance.length);
			double[] low = { share(counts.main) / 2, share(counts.distance) / 2 };
			double[] high = { low[0] * 8, low[1] * 8 };
			Lengths best = null;
			for (int step = 0; step < 12; step++) {
				double[] price = { (low[0] + high[0]) / 2, (low[1] + high[1]) / 2 };
				int[] path = path(all, pre, price);
				int[][] codes = { Arrays.copyOf(path, MAIN_SYMBOLS), Arrays.copyOfRange(path, MAIN_SYMBOLS, symbols) };
				boolean fit = true;
				for (int code = 0; code < codes.length; code++) {
					if (space(codes[code]) <= 1 << MAIN_BITS) {
						high[code] = price[code];
					}
					else {
						low[code] = price[code];
						fit = false;
					}
				}
				if (fit) {
					Lengths lengths = new Lengths(counts, codes[0], codes[1]);
					best = best == null || lengths.bits < best.bits ? lengths : best;
				}
			}
			return best;
		}

		/**
		 * The price of a code's whole space at which each symbol's best length, were it
		 * no whole number, is its share's: the count of them all over the natural
		 * logarithm of 2.
		 */
		private static double share(int[] counts) {
			long all = 0;
			for (int count : counts) {
				all += count;
			}
			return Math.max(1, all) / StrictMath.log(2);
		}

		/** What the codes take of the space of {@link #MAIN_BITS} bits. */
		private static int space(int[] lengths) {
			int space = 0;
			for (int length : lengths) {
				space += length == 0 ? 0 : 1 << MAIN_BITS - length;
			}
			return space;
		}

		/**
		 * The cheapest lengths of all symbols, the main code's and then the distance
		 * code's, where a length costs its symbol's bits and, by the price of its code's
		 * space, what it takes of that.
		 */
		private static int[] path(int[] counts, int[] pre, double[] space) {
			int[] header = new int[PRE_SYMBOLS];
			for (int s = 0; s < header.length; s++) {
				header[s] = (pre[s] == 0 ? PRE_BITS : pre[s]) + Header.plainBits(s);
			}
			Steps steps = new Steps(counts, header);
			for (int i = 0; i < counts.length; i++) {
				boolean main = i < MAIN_SYMBOLS;
				steps.price(i, main ? MAIN_BITS : DISTANCE_BITS, space[main ? 0 : 1]);
			}
			for (int i = 0; i < counts.length; i++) {
				int last = steps.cheapest(i);
				steps.one(i, last);
				steps.again(i, last);
				steps.zeros(i, last);
			}
			return steps.lengths();
		}

	}

	/**
	 * The cheapest path over the symbols of a block's codes whose steps are what the
	 * header writes: one length, the length before again, or a run of zeros. By the count
	 * of the symbols behind it and the last one's length, the cheapest way there.
	 */
	private static final class Steps {

		private static final int LENGTHS = MAIN_BITS + 1;

		private final int[] counts;

		/** The bits of each symbol the header writes, its plain ones with them. */
		private final int[] header;

		/** What each length of each symbol costs. */
		private final double[] price;

		private final double[] cost;

		/** The symbols of the last step, and the length before it. */
		private final short[] run;

		private final byte[] before;

		Steps(int[] counts, int[] header) {
			this.counts = counts;
			this.header = header;
			this.price = new double[counts.length * LENGTHS];
			this.cost = new double[(counts.length + 1) * LENGTHS];
			this.run = new short[this.cost.length];
			this.before = new byte[this.cost.length];
			Arrays.fill(this.cost, 1, this.cost.length, Double.POSITIVE_INFINITY);
		}

		void price(int i, int longest, double space) {
			Arrays.fill(this.price, i * LENGTHS, (i + 1) * LENGTHS, Double.POSITIVE_INFINITY);
			if (this.counts[i] == 0) {
				this.price[i * LENGTHS] = 0;
			}
			for (int length = 1; length <= longest; length++) {
				this.price[i * LENGTHS + length] = (double) this.counts[i] * length + space / (1 << length);
			}
		}

		/** The last length of the cheapest way to {@code i}. */
		int cheapest(int i) {
			int cheapest = 0;
			for (int length = 1; length < LENGTHS; length++) {
				if (this.cost[i * LENGTHS + length] < this.cost[i * LENGTHS + cheapest]) {
					cheapest = length;
				}
			}
			return cheapest;
		}

		void one(int i, int last) {
			double cost = this.cost[i * LENGTHS + last];
			for (int length = 0; length < LENGTHS; length++) {
				step(i, 1, last, length, cost + this.header[length] + this.price[i * LENGTHS + length]);
			}
		}

		void again(int i, int last) {
			int most = i == 0 ? 0 : Math.min(6, this.counts.length - i);
			double cheapest = this.cost[i * LENGTHS + last];
			for (int length = 0; length < LENGTHS; length++) {
				double cost = this.cost[i * LENGTHS + length] + this.header[AGAIN];
				// no less than from the cheapest way with the length told once and then
				// again, or, where they are three, three times
				if (cost >= cheapest + this.header[length] + Math.max(this.header[AGAIN], 2 * this.header[length])) {
					continue;
				}
				for (int r = 1; r <= most && cost < Double.POSITIVE_INFINITY; r++) {
					cost += this.price[(i + r - 1) * LENGTHS + length];
					if (r >= 3) {
						step(i, r, length, length, cost);
					}
				}
			}
		}

		void zeros(int i, int last) {
			double cost = this.cost[i * LENGTHS + last];
			int most = Math.min(138, this.counts.length - i);
			for (int r = 1; r <= most && this.counts[i + r - 1] == 0; r++) {
				if (r >= 3) {
					step(i, r, last, 0, cost + this.header[r <= 10 ? ZEROS_SHORT : ZEROS_LONG]);
				}
			}
		}

		private void step(int i, int r, int last, int length, double cost) {
			int at = (i + r) * LENGTHS + length;
			if (cost < this.cost[at]) {
				this.cost[at] = cost;
				this.run[at] = (short) r;
				this.before[at] = (byte) last;
			}
		}

		/** The lengths of the cheapest way to the end. */
		int[] lengths() {
			int[] lengths = new int[this.counts.length];
			int last = cheapest(lengths.length);
			for (int i = lengths.length; i > 0;) {
				int at = i * LENGTHS + last;
				Arrays.fill(lengths, i - this.run[at], i, last);
				last = this.before[at];
				i -= this.run[at];
			}
			return lengths;
		}

	}

	/**
	 * A block's lengths as the symbols of the first code: {symbol, plain bits' value}
	 * each, and that code.
	 */
	private static final class Header {

		private final List<int[]> symbols = new ArrayList<>();

		final int[] lengths;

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
		}

		private void add(int[] counts, int symbol, int plain) {
			counts[symbol]++;
			this.symbols.add(new int[] { symbol, plain });
		}

		static int plainBits(int symbol) {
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
			int[] codes = written(this.lengths);
			for (int length : this.lengths) {
				out.plain(length, 3);
			}
			for (int[] symbol : this.symbols) {
				out.code(codes, this.lengths, symbol[0]);
				out.plain(symbol[1], plainBits(symbol[0]));
			}
		}

	}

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

	/** Each canonical code as the stream holds it: its first bit the lowest. */
	private static int[] written(int[] lengths) {
		int[] codes = HuffmanPackFormat.canonicalCodes(lengths);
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

}
