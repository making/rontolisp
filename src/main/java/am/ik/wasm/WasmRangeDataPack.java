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

/**
 * A module's initial linear memory packed as LZ77 sequences coded by an adaptive binary
 * range coder, decoding in wasm: the pack the size levels take where its module is the
 * smallest of the three ({@code WasmDataPack}, {@code WasmHuffmanDataPack}, this).
 * <p>
 * <b>The coder</b> is a range coder over binary decisions (range coding: G. N. N. Martin,
 * 1979), each with a probability of its own of 11 bits that starts near one half and
 * moves a sixteenth of the way to the decision coded. The range is 32 bits, a byte is
 * shifted in or out while it is below 2<sup>24</sup>, and the encoder holds back the
 * bytes a carry may still reach. The stream has no header: the decoder knows the model's
 * shape and the image's length, and the stream begins with the first four bytes of the
 * code value.
 * <p>
 * <b>The model</b> is this file's own. A sequence is a literal or a match, told by a
 * decision chosen by what the sequence before was (a literal, a match, a match at the
 * distance before). A literal is eight decisions down a tree of 255. A match says by one
 * decision whether its distance is the one of the match before; its length, 2 to 273, is
 * two decisions choosing among a tree of three bits (2 to 9), one of three bits (10 to
 * 17) and one of eight (18 to 273), with trees of their own for a match at the distance
 * before; a new distance is a slot of six bits, from a tree chosen by the length, whose
 * low bit and count give the two leading bits and how many bits follow: up to four of
 * them down a tree of the slot, more as plain bits of probability one half followed by a
 * tree of four bits shared by those slots.
 * <p>
 * <b>The decoder's scratch is the image's own end.</b> The probabilities are read and
 * written at every decision and the coder's words at every call, and linear memory is
 * where an engine reads fastest (a GC array's element is a bounds check away), but a pack
 * knows of no memory free outside the span it writes. So the last {@link #SCRATCH} bytes
 * of the span hold them while the bytes before are decoded, and are written last, from
 * the stream's tail, where they stand as they are.
 * <p>
 * The decoder is two functions: the start function, and one it calls again and again,
 * each call decoding up to {@link #STEP} sequences with every decision in line (a match
 * is copied a byte at a time: it may overlap itself). An engine that compiles a function
 * again, optimized, once it has run for a while takes the optimized one at a call, never
 * inside a loop: one function looping to the end would run as first compiled.
 * <p>
 * The segment layout, the span packed and its renumbering are {@link DataPackSegments}'s.
 */
final class WasmRangeDataPack {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_START = 8;

	private static final int SEC_DATA_COUNT = 12;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	/** The bits of a probability, and the shift it moves by. */
	private static final int PROBABILITY_BITS = 11;

	private static final int ADAPT_SHIFT = 4;

	/** The range below which a byte is shifted. */
	private static final int TOP = 1 << 24;

	/** The shortest match at a new distance, and at the distance before. */
	private static final int MIN_MATCH = 3;

	private static final int MIN_REPEAT = 2;

	/** The longest match: 2, the 16 of the two short trees, the 255 of the long one. */
	private static final int MAX_MATCH = 2 + 16 + 255;

	/** A match this long ends the search for a longer one. */
	private static final int NICE_MATCH = 128;

	/** The places a search walks per position. */
	private static final int MAX_CHAIN = 256;

	/** A distance a slot of six bits can say. */
	private static final int MAX_DISTANCE = 1 << 30;

	// The decoder's scratch, in linear memory: the range, the code and the place read,
	// what the sequence before was and the distance before (a word each), then the
	// probabilities, 16 bits each. A tree of n bits at `base` holds its nodes at base +
	// 1 .. base + 2^n - 1, so a single decision at `base` is the cell base + 1.
	private static final int RANGE = 0;

	private static final int CODE = 4;

	private static final int SOURCE = 8;

	/** What the sequence before was, and the distance of the match before. */
	private static final int STATE = 12;

	private static final int DISTANCE = 16;

	private static final int CELL_AT = 20;

	/** The sequences one call of the decoding function takes at most. */
	private static final int STEP = 512;

	/** Literal or match, by the sequence before: three decisions. */
	private static final int IS_MATCH = 0;

	/** A new distance or the one before, by the sequence before: three decisions. */
	private static final int IS_REPEAT = IS_MATCH + 6;

	private static final int LITERAL = IS_REPEAT + 6;

	/** The two length coders: of a match at a new distance, then at the one before. */
	private static final int LENGTH = LITERAL + 256;

	private static final int LENGTH_SECOND = 2;

	private static final int LENGTH_LOW = 4;

	private static final int LENGTH_MID = 12;

	private static final int LENGTH_HIGH = 20;

	private static final int LENGTH_SIZE = LENGTH_HIGH + 256;

	/** The slots, a tree of six bits for each of four lengths (2, 3, 4, more). */
	private static final int SLOT = LENGTH + 2 * LENGTH_SIZE;

	/** The bits behind the slots 4 to 11, a tree of up to four bits each. */
	private static final int SLOT_BITS = SLOT + 4 * 64;

	/** The low four bits behind every later slot. */
	private static final int LOW_BITS = SLOT_BITS + 8 * 16;

	private static final int CELLS = LOW_BITS + 16;

	/**
	 * The byte every byte of the scratch starts as: a probability of 0x0404, a half and
	 * four 2048ths, so that one {@code memory.fill} makes them all.
	 */
	private static final int START_BYTE = 0x04;

	private static final int START = START_BYTE << 8 | START_BYTE;

	/**
	 * The bytes of the scratch: the end of the image's own span, which the decoder writes
	 * last, from the stream's tail, where those bytes are as they are.
	 */
	static final int SCRATCH = CELL_AT + 2 * CELLS;

	private WasmRangeDataPack() {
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
		if (image.length <= SCRATCH) {
			return module;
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
		// (func (param (ref null $bytes) i32) (result i32)): the decoding function's type
		int stepType = types.count() + addedTypes.size();
		ByteArrayOutputStream step = new UnsynchronizedByteArrayOutputStream();
		step.write(0x60);
		WasmSections.writeU(step, 2);
		step.write(0x63);
		WasmSections.writeS(step, bytesType);
		step.write(0x7F);
		WasmSections.writeU(step, 1);
		step.write(0x7F);
		addedTypes.add(step.toByteArray());

		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		int imported = WasmSections.importedFunctionCount(module);
		int decoder = imported + defTypes.length;
		Section startSec = WasmSections.find(sections, SEC_START);
		int start = startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });
		int scratch = hi - SCRATCH;
		List<byte[]> bodies = List.of(decoderBody(bytesType, blob, packed.length, lo, scratch, start, decoder + 1),
				stepBody(bytesType, scratch));

		int before = dataSec.payload().length;
		int after = data.size() + 12 + bodies.stream().mapToInt(b -> b.length).sum()
				+ addedTypes.stream().mapToInt(b -> b.length).sum();
		if (before - after < DataPackSegments.MIN_SAVING) {
			return module;
		}

		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + bodies.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		WasmSections.writeU(functions, voidType);
		WasmSections.writeU(functions, stepType);
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		WasmSections.writeU(code, entries.size() + bodies.size());
		for (byte[] entry : entries) {
			byte[] rewritten = DataPackSegments.remapData(entry, remap);
			if (rewritten == null) {
				return module;
			}
			WasmSections.writeU(code, rewritten.length);
			WasmSections.writeRaw(code, rewritten);
		}
		for (byte[] body : bodies) {
			WasmSections.writeU(code, body.length);
			WasmSections.writeRaw(code, body);
		}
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

	// --- the encoder ---

	/**
	 * The stream of an image: the sequences of all but its last {@link #SCRATCH} bytes,
	 * coded, then those bytes as they are.
	 * @param image the bytes, more than {@link #SCRATCH} of them
	 * @return the stream
	 */
	static byte[] compress(byte[] image) {
		if (image.length <= SCRATCH) {
			throw new IllegalArgumentException("an image of " + image.length + " bytes holds no scratch");
		}
		byte[] in = Arrays.copyOf(image, image.length - SCRATCH);
		Coder coder = new Coder();
		int state = 0;
		int at = 0;
		for (int[] sequence : sequences(in)) {
			if (sequence[0] == 0) {
				coder.decision(IS_MATCH + state * 2, 0);
				coder.tree(LITERAL, 8, in[at] & 0xff);
				at++;
				state = 0;
				continue;
			}
			int length = sequence[0];
			int distance = sequence[1];
			boolean repeated = distance == 0;
			coder.decision(IS_MATCH + state * 2, 1);
			coder.decision(IS_REPEAT + state * 2, repeated ? 1 : 0);
			int lengths = LENGTH + (repeated ? LENGTH_SIZE : 0);
			if (length < 10) {
				coder.decision(lengths, 0);
				coder.tree(lengths + LENGTH_LOW, 3, length - 2);
			}
			else if (length < 18) {
				coder.decision(lengths, 1);
				coder.decision(lengths + LENGTH_SECOND, 0);
				coder.tree(lengths + LENGTH_MID, 3, length - 10);
			}
			else {
				coder.decision(lengths, 1);
				coder.decision(lengths + LENGTH_SECOND, 1);
				coder.tree(lengths + LENGTH_HIGH, 8, length - 18);
			}
			if (!repeated) {
				int d = distance - 1;
				int slot = d < 4 ? d : slotOf(d);
				coder.tree(SLOT + Math.min(length - 2, 3) * 64, 6, slot);
				if (slot >= 4) {
					int follow = (slot >>> 1) - 1;
					int rest = d - ((2 | (slot & 1)) << follow);
					if (follow <= 4) {
						coder.tree(SLOT_BITS + (slot - 4) * 16, follow, rest);
					}
					else {
						coder.plain(rest >>> 4, follow - 4);
						coder.tree(LOW_BITS, 4, rest & 15);
					}
				}
			}
			at += length;
			state = repeated ? 2 : 1;
		}
		byte[] coded = coder.finish();
		byte[] stream = Arrays.copyOf(coded, coded.length + SCRATCH);
		System.arraycopy(image, in.length, stream, coded.length, SCRATCH);
		return stream;
	}

	/** The slot of a distance less one, 4 or more: its bit count and its second bit. */
	private static int slotOf(int d) {
		int bits = 32 - Integer.numberOfLeadingZeros(d);
		return ((bits - 1) << 1) | ((d >>> (bits - 2)) & 1);
	}

	/**
	 * LZ77 over the whole input: at each place the longest match among the last
	 * {@link #MAX_CHAIN} places a hash of three bytes was seen, the nearest of the
	 * longest; a match at the distance of the match before is taken where it is no more
	 * than two bytes shorter, being nearly free; a literal is taken where the next byte
	 * starts a match more than one byte longer.
	 * @return a sequence each: {0} a literal, {length, distance} a match, {length, 0} a
	 * match at the distance of the match before
	 */
	private static List<int[]> sequences(byte[] in) {
		List<int[]> sequences = new ArrayList<>();
		int n = in.length;
		int[] head = new int[1 << 18];
		Arrays.fill(head, -1);
		int[] prev = new int[n];
		int[] found = new int[2];
		int last = 0;
		int i = 0;
		while (i < n) {
			int best = 0;
			int distance = 0;
			if (i + MIN_MATCH <= n) {
				find(in, i, head, prev, found);
				best = found[0];
				distance = found[1];
			}
			if (last > 0) {
				int length = 0;
				while (i + length < n && length < MAX_MATCH && in[i + length - last] == in[i + length]) {
					length++;
				}
				if (length >= MIN_REPEAT && length + 2 >= best) {
					best = length;
					distance = last;
				}
			}
			if (distance != last && best == MIN_MATCH && distance > 4096) {
				// a short match far away costs more than its literals
				best = 0;
			}
			if (best < MIN_REPEAT || (best < MIN_MATCH && distance != last)) {
				insert(in, i, head, prev);
				sequences.add(new int[] { 0 });
				i++;
				continue;
			}
			insert(in, i, head, prev);
			if (distance != last && best < NICE_MATCH && i + 1 + MIN_MATCH <= n) {
				find(in, i + 1, head, prev, found);
				if (found[0] > best + 1) {
					sequences.add(new int[] { 0 });
					i++;
					continue;
				}
			}
			sequences.add(new int[] { best, distance == last ? 0 : distance });
			for (int k = i + 1; k < i + best; k++) {
				insert(in, k, head, prev);
			}
			i += best;
			last = distance;
		}
		return sequences;
	}

	private static void insert(byte[] in, int i, int[] head, int[] prev) {
		if (i + MIN_MATCH <= in.length) {
			int h = hash(in, i);
			if (head[h] != i) {
				prev[i] = head[h];
				head[h] = i;
			}
		}
	}

	private static void find(byte[] in, int i, int[] head, int[] prev, int[] found) {
		int n = in.length;
		int best = 0;
		int distance = 0;
		int candidate = head[hash(in, i)];
		for (int chain = 0; candidate >= 0 && i - candidate <= MAX_DISTANCE && chain < MAX_CHAIN; chain++) {
			if (candidate < i) {
				int length = 0;
				while (i + length < n && length < MAX_MATCH && in[candidate + length] == in[i + length]) {
					length++;
				}
				if (length > best) {
					best = length;
					distance = i - candidate;
					if (length >= NICE_MATCH) {
						break;
					}
				}
			}
			candidate = prev[candidate];
		}
		found[0] = best;
		found[1] = distance;
	}

	private static int hash(byte[] in, int i) {
		int v = (in[i] & 0xff) | (in[i + 1] & 0xff) << 8 | (in[i + 2] & 0xff) << 16;
		return (v * -1640531535) >>> 14;
	}

	/**
	 * The range encoder and its probabilities, indexed as the decoder's cells are. The
	 * low end of the range is 32 bits and a carry; the byte leaving it is held back, with
	 * the count of 0xFF bytes behind it, until no carry can reach it.
	 */
	private static final class Coder {

		private final ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();

		private final int[] cells = new int[CELLS];

		private long low;

		private int range = -1;

		private int held = -1;

		private int pending;

		Coder() {
			Arrays.fill(this.cells, START);
		}

		/** One decision at {@code base}: the cell base + 1, as a tree of one bit. */
		void decision(int base, int bit) {
			code(base + 1, bit);
		}

		/**
		 * A symbol of {@code bits} bits down the tree at {@code base}, the high one
		 * first.
		 */
		void tree(int base, int bits, int symbol) {
			int node = 1;
			for (int i = bits - 1; i >= 0; i--) {
				int bit = (symbol >>> i) & 1;
				code(base + node, bit);
				node = node << 1 | bit;
			}
		}

		/** {@code bits} bits of probability one half each, the high one first. */
		void plain(int value, int bits) {
			for (int i = bits - 1; i >= 0; i--) {
				this.range >>>= 1;
				if (((value >>> i) & 1) != 0) {
					this.low += this.range & 0xFFFFFFFFL;
				}
				normalize();
			}
		}

		private void code(int cell, int bit) {
			int p = this.cells[cell];
			int bound = (this.range >>> PROBABILITY_BITS) * p;
			if (bit == 0) {
				this.range = bound;
				this.cells[cell] = p + (((1 << PROBABILITY_BITS) - p) >>> ADAPT_SHIFT);
			}
			else {
				this.low += bound & 0xFFFFFFFFL;
				this.range -= bound;
				this.cells[cell] = p - (p >>> ADAPT_SHIFT);
			}
			normalize();
		}

		private void normalize() {
			while (Integer.compareUnsigned(this.range, TOP) < 0) {
				this.range <<= 8;
				shift();
			}
		}

		// The top byte of the low end leaves it. A byte of 0xFF with no carry is counted:
		// a later carry turns it and the byte held back; anything else settles them.
		private void shift() {
			if (this.low < 0xFF000000L || this.low > 0xFFFFFFFFL) {
				int carry = (int) (this.low >>> 32);
				if (this.held >= 0) {
					this.out.write(this.held + carry);
				}
				for (; this.pending > 0; this.pending--) {
					this.out.write(0xFF + carry);
				}
				this.held = (int) (this.low >>> 24) & 0xFF;
			}
			else {
				this.pending++;
			}
			this.low = (this.low & 0x00FFFFFFL) << 8;
		}

		byte[] finish() {
			for (int i = 0; i < 5; i++) {
				shift();
			}
			// what is still held back: bytes the decoder may shift in behind the last
			// decision
			if (this.held >= 0) {
				this.out.write(this.held);
			}
			for (; this.pending > 0; this.pending--) {
				this.out.write(0xFF);
			}
			return this.out.toByteArray();
		}

	}

	// --- the wasm decoder ---

	/** The address of a cell of the scratch at {@code scratch}. */
	private static int cell(int scratch, int index) {
		return scratch + CELL_AT + 2 * index;
	}

	// the start function's locals
	private static final int D_DST = 0;

	private static final int D_COUNT = 1;

	private static final int D_BYTES = 2;

	/**
	 * The start function: the packed segment as a byte array, the scratch made, the
	 * decoding function called until the bytes before the scratch are written, the
	 * scratch's own bytes from the stream's tail, and last the start function the module
	 * had.
	 */
	private static byte[] decoderBody(int bytesType, int segment, int length, int base, int scratch, int start,
			int step) {
		Body b = new Body(bytesType);
		b.locals(D_BYTES, bytesType);
		// bytes = the segment
		b.i32(0).i32(length).gc(Instruction.ARRAY_NEW_DATA).u(bytesType).u(segment).set(D_BYTES);
		b.op(Instruction.MISC_PREFIX).u(Instruction.DATA_DROP).u(segment);
		// every probability near one half; the range whole, the code the stream's first
		// four bytes, the place read behind them, no sequence and no distance before
		b.i32(scratch).i32(START_BYTE).i32(SCRATCH).op(Instruction.MISC_PREFIX).u(Instruction.MEMORY_FILL).u(0);
		b.i32(scratch).i32(-1).store(RANGE);
		b.i32(scratch);
		b.get(D_BYTES).i32(0).byteGet().i32(24).op(Instruction.I32_SHL);
		b.get(D_BYTES).i32(1).byteGet().i32(16).op(Instruction.I32_SHL).op(Instruction.I32_OR);
		b.get(D_BYTES).i32(2).byteGet().i32(8).op(Instruction.I32_SHL).op(Instruction.I32_OR);
		b.get(D_BYTES).i32(3).byteGet().op(Instruction.I32_OR);
		b.store(CODE);
		b.i32(scratch).i32(4).store(SOURCE);
		b.i32(scratch).i32(0).store(STATE);
		b.i32(scratch).i32(0).store(DISTANCE);
		b.i32(base).set(D_DST);
		b.loop("steps");
		b.get(D_BYTES).get(D_DST).call(step).tee(D_DST);
		b.i32(scratch).op(Instruction.I32_LT_U).brIf("steps");
		b.end();
		// the scratch's own bytes, the stream's last
		b.loop("tail");
		b.get(D_DST);
		b.get(D_BYTES).get(D_COUNT).i32(length - SCRATCH).op(Instruction.I32_ADD).byteGet();
		b.op(Instruction.I32_STORE8).u(0).u(0);
		b.get(D_DST).i32(1).op(Instruction.I32_ADD).set(D_DST);
		b.get(D_COUNT).i32(1).op(Instruction.I32_ADD).tee(D_COUNT).i32(SCRATCH).op(Instruction.I32_LT_U).brIf("tail");
		b.end();
		if (start >= 0) {
			b.call(start);
		}
		return b.finish();
	}

	// the decoding function's parameters and locals
	private static final int S_BYTES = 0;

	private static final int S_DST = 1;

	private static final int S_RANGE = 2;

	private static final int S_CODE = 3;

	private static final int S_SOURCE = 4;

	private static final int S_STATE = 5;

	private static final int S_DISTANCE = 6;

	private static final int S_LENGTH = 7;

	private static final int S_NODE = 8;

	private static final int S_P = 9;

	private static final int S_BOUND = 10;

	private static final int S_CELL = 11;

	private static final int S_BASE = 12;

	private static final int S_BITS = 13;

	private static final int S_ONE = 14;

	private static final int S_BIT = 15;

	private static final int S_COUNT = 16;

	private static final int S_REPEATED = 17;

	private static final int S_SLOT = 18;

	private static final int S_FOLLOW = 19;

	/**
	 * {@code (bytes, dst) -> dst}: up to {@link #STEP} sequences decoded from the coder's
	 * state in the scratch, written from {@code dst} on and never into the scratch; the
	 * place behind the last one.
	 */
	private static byte[] stepBody(int bytesType, int scratch) {
		Body b = new Body(bytesType);
		b.locals(S_FOLLOW - S_DST);
		b.i32(scratch).load(RANGE).set(S_RANGE);
		b.i32(scratch).load(CODE).set(S_CODE);
		b.i32(scratch).load(SOURCE).set(S_SOURCE);
		b.i32(scratch).load(STATE).set(S_STATE);
		b.i32(scratch).load(DISTANCE).set(S_DISTANCE);
		b.i32(STEP).set(S_COUNT);
		b.block("out").loop("sequence");
		b.get(S_DST).i32(scratch).op(Instruction.I32_GE_U).brIf("out");
		// a literal or a match, by the sequence before
		b.get(S_STATE).i32(2).op(Instruction.I32_SHL).i32(cell(scratch, IS_MATCH + 1)).op(Instruction.I32_ADD);
		b.set(S_CELL).decide();
		b.get(S_BIT);
		b.ifVoid();
		{
			// its distance the one before, or a new one
			b.get(S_STATE).i32(2).op(Instruction.I32_SHL).i32(cell(scratch, IS_REPEAT + 1)).op(Instruction.I32_ADD);
			b.set(S_CELL).decide();
			b.get(S_BIT).set(S_REPEATED);
			// the length: its coder's address in S_FOLLOW, then which tree, and the
			// tree's symbol on what it starts at
			b.get(S_REPEATED).i32(2 * LENGTH_SIZE).op(Instruction.I32_MUL);
			b.i32(cell(scratch, LENGTH)).op(Instruction.I32_ADD).tee(S_FOLLOW);
			b.i32(2).op(Instruction.I32_ADD).set(S_CELL).decide();
			b.get(S_BIT);
			b.ifVoid();
			{
				b.get(S_FOLLOW).i32(2 * (LENGTH_SECOND + 1)).op(Instruction.I32_ADD).set(S_CELL).decide();
				b.get(S_BIT);
				b.ifVoid();
				b.get(S_FOLLOW).i32(2 * LENGTH_HIGH).op(Instruction.I32_ADD).set(S_BASE);
				b.i32(8).set(S_BITS).i32(18).set(S_LENGTH);
				b.orElse();
				b.get(S_FOLLOW).i32(2 * LENGTH_MID).op(Instruction.I32_ADD).set(S_BASE);
				b.i32(3).set(S_BITS).i32(10).set(S_LENGTH);
				b.end();
			}
			b.orElse();
			b.get(S_FOLLOW).i32(2 * LENGTH_LOW).op(Instruction.I32_ADD).set(S_BASE);
			b.i32(3).set(S_BITS).i32(2).set(S_LENGTH);
			b.end();
			b.tree();
			b.get(S_LENGTH).op(Instruction.I32_ADD).set(S_LENGTH);
			b.get(S_REPEATED);
			b.ifVoid();
			b.i32(2).set(S_STATE);
			b.orElse();
			{
				b.i32(1).set(S_STATE);
				// the slot, from the tree of min(length - 2, 3)
				b.get(S_LENGTH).i32(2).op(Instruction.I32_SUB).tee(S_FOLLOW);
				b.i32(3);
				b.get(S_FOLLOW).i32(3).op(Instruction.I32_LT_U);
				b.op(Instruction.SELECT);
				b.i32(7).op(Instruction.I32_SHL).i32(cell(scratch, SLOT)).op(Instruction.I32_ADD).set(S_BASE);
				b.i32(6).set(S_BITS);
				b.tree();
				b.tee(S_SLOT).i32(4).op(Instruction.I32_LT_U);
				b.ifVoid();
				b.get(S_SLOT).i32(1).op(Instruction.I32_ADD).set(S_DISTANCE);
				b.orElse();
				{
					// distance = ((2 | slot & 1) << follow) + the bits that follow + 1
					b.get(S_SLOT).i32(1).op(Instruction.I32_SHR_U).i32(1).op(Instruction.I32_SUB).set(S_FOLLOW);
					b.get(S_SLOT).i32(1).op(Instruction.I32_AND).i32(2).op(Instruction.I32_OR);
					b.get(S_FOLLOW).op(Instruction.I32_SHL).i32(1).op(Instruction.I32_ADD).set(S_DISTANCE);
					b.get(S_FOLLOW).i32(4).op(Instruction.I32_LE_U);
					b.ifVoid();
					b.get(S_SLOT).i32(5).op(Instruction.I32_SHL);
					b.i32(cell(scratch, SLOT_BITS) - 4 * 32).op(Instruction.I32_ADD).set(S_BASE);
					b.get(S_FOLLOW).set(S_BITS);
					b.orElse();
					{
						// the plain bits, the high one first: half the range each
						b.get(S_FOLLOW).i32(4).op(Instruction.I32_SUB).set(S_BITS);
						b.i32(0).set(S_NODE);
						b.loop("plain");
						b.get(S_RANGE).i32(1).op(Instruction.I32_SHR_U).set(S_RANGE);
						b.get(S_NODE).i32(1).op(Instruction.I32_SHL).set(S_NODE);
						b.get(S_CODE).get(S_RANGE).op(Instruction.I32_GE_U);
						b.ifVoid();
						b.get(S_CODE).get(S_RANGE).op(Instruction.I32_SUB).set(S_CODE);
						b.get(S_NODE).i32(1).op(Instruction.I32_OR).set(S_NODE);
						b.end();
						b.shiftIn();
						b.get(S_BITS).i32(1).op(Instruction.I32_SUB).tee(S_BITS).brIf("plain");
						b.end();
						b.get(S_NODE).i32(4).op(Instruction.I32_SHL);
						b.get(S_DISTANCE).op(Instruction.I32_ADD).set(S_DISTANCE);
						b.i32(cell(scratch, LOW_BITS)).set(S_BASE);
						b.i32(4).set(S_BITS);
					}
					b.end();
					b.tree();
					b.get(S_DISTANCE).op(Instruction.I32_ADD).set(S_DISTANCE);
				}
				b.end();
			}
			b.end();
			// the match, a byte at a time: it may overlap itself
			b.loop("copy");
			b.get(S_DST);
			b.get(S_DST).get(S_DISTANCE).op(Instruction.I32_SUB).op(Instruction.I32_LOAD8_U).u(0).u(0);
			b.op(Instruction.I32_STORE8).u(0).u(0);
			b.get(S_DST).i32(1).op(Instruction.I32_ADD).set(S_DST);
			b.get(S_LENGTH).i32(1).op(Instruction.I32_SUB).tee(S_LENGTH).brIf("copy");
			b.end();
		}
		b.orElse();
		{
			// a literal: eight decisions down its tree, the byte the node's low eight
			// bits
			b.i32(1).set(S_NODE);
			b.loop("literal");
			b.get(S_NODE).i32(1).op(Instruction.I32_SHL).i32(cell(scratch, LITERAL)).op(Instruction.I32_ADD);
			b.set(S_CELL).decide();
			b.get(S_NODE).i32(1).op(Instruction.I32_SHL).get(S_BIT).op(Instruction.I32_OR).tee(S_NODE);
			b.i32(256).op(Instruction.I32_LT_U).brIf("literal");
			b.end();
			b.get(S_DST).get(S_NODE).op(Instruction.I32_STORE8).u(0).u(0);
			b.get(S_DST).i32(1).op(Instruction.I32_ADD).set(S_DST);
			b.i32(0).set(S_STATE);
		}
		b.end();
		b.get(S_COUNT).i32(1).op(Instruction.I32_SUB).tee(S_COUNT).brIf("sequence");
		b.end().end();
		b.i32(scratch).get(S_RANGE).store(RANGE);
		b.i32(scratch).get(S_CODE).store(CODE);
		b.i32(scratch).get(S_SOURCE).store(SOURCE);
		b.i32(scratch).get(S_STATE).store(STATE);
		b.i32(scratch).get(S_DISTANCE).store(DISTANCE);
		b.get(S_DST);
		return b.finish();
	}

	/** A function body being written: its instructions, and the labels open. */
	private static final class Body {

		private final ByteArrayOutputStream bytes = new UnsynchronizedByteArrayOutputStream();

		private final WasmWriter w = new WasmWriter(this.bytes);

		private final Deque<String> labels = new ArrayDeque<>();

		private final int bytesType;

		Body(int bytesType) {
			this.bytesType = bytesType;
		}

		/** {@code ints} i32 locals, then a nullable reference local for each type. */
		void locals(int ints, int... references) {
			this.w.writeUnsignedLeb128(1 + references.length);
			this.w.writeUnsignedLeb128(ints);
			this.w.write(Type.I32);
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

		Body byteGet() {
			return gc(Instruction.ARRAY_GET_U).u(this.bytesType);
		}

		/** A word stored at the address below the value, {@code offset} bytes on. */
		Body store(int offset) {
			return op(Instruction.I32_STORE).u(2).u(offset);
		}

		Body load(int offset) {
			return op(Instruction.I32_LOAD).u(2).u(offset);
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

		private int depth(String label) {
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
		 * One decision at the cell whose address {@code S_CELL} holds: {@code S_BIT} is
		 * what it decides, the cell's probability moved, a byte shifted in. Each arm
		 * stores its own cell and says its own bit: with one store behind the two arms
		 * and the bit off the comparison (58 B less), and with no branch at all (three
		 * {@code select}s), a 3.2 MB image took a sixth and a tenth longer under node 24.
		 */
		Body decide() {
			get(S_RANGE).i32(PROBABILITY_BITS).op(Instruction.I32_SHR_U);
			get(S_CELL).op(Instruction.I32_LOAD16_U).u(1).u(0).tee(S_P);
			op(Instruction.I32_MUL).set(S_BOUND);
			get(S_CODE).get(S_BOUND).op(Instruction.I32_LT_U);
			ifVoid();
			get(S_BOUND).set(S_RANGE);
			get(S_CELL);
			get(S_P).i32(1 << PROBABILITY_BITS).get(S_P).op(Instruction.I32_SUB);
			i32(ADAPT_SHIFT).op(Instruction.I32_SHR_U).op(Instruction.I32_ADD);
			op(Instruction.I32_STORE16).u(1).u(0);
			i32(0).set(S_BIT);
			orElse();
			get(S_RANGE).get(S_BOUND).op(Instruction.I32_SUB).set(S_RANGE);
			get(S_CODE).get(S_BOUND).op(Instruction.I32_SUB).set(S_CODE);
			get(S_CELL);
			get(S_P).get(S_P).i32(ADAPT_SHIFT).op(Instruction.I32_SHR_U).op(Instruction.I32_SUB);
			op(Instruction.I32_STORE16).u(1).u(0);
			i32(1).set(S_BIT);
			end();
			return shiftIn();
		}

		/**
		 * The symbol of {@code S_BITS} bits down the tree whose cells begin at the
		 * address {@code S_BASE} holds, the high bit first: left on the stack.
		 */
		Body tree() {
			i32(1).get(S_BITS).op(Instruction.I32_SHL).set(S_ONE);
			i32(1).set(S_NODE);
			loop("bit");
			get(S_NODE).i32(1).op(Instruction.I32_SHL).get(S_BASE).op(Instruction.I32_ADD).set(S_CELL);
			decide();
			get(S_NODE).i32(1).op(Instruction.I32_SHL).get(S_BIT).op(Instruction.I32_OR).set(S_NODE);
			get(S_BITS).i32(1).op(Instruction.I32_SUB).tee(S_BITS).brIf("bit");
			end();
			return get(S_NODE).get(S_ONE).op(Instruction.I32_SUB);
		}

		/** A byte shifted into the code while the range is below 2^24. */
		Body shiftIn() {
			get(S_RANGE).i32(TOP).op(Instruction.I32_LT_U);
			ifVoid();
			get(S_RANGE).i32(8).op(Instruction.I32_SHL).set(S_RANGE);
			get(S_CODE).i32(8).op(Instruction.I32_SHL);
			get(S_BYTES).get(S_SOURCE).byteGet().op(Instruction.I32_OR).set(S_CODE);
			get(S_SOURCE).i32(1).op(Instruction.I32_ADD).set(S_SOURCE);
			return end();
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
