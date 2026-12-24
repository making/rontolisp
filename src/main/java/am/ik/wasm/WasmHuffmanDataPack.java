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

import static am.ik.wasm.HuffmanPackFormat.AGAIN;
import static am.ik.wasm.HuffmanPackFormat.DISTANCE_BITS;
import static am.ik.wasm.HuffmanPackFormat.LENGTH_SLOTS;
import static am.ik.wasm.HuffmanPackFormat.LITERALS;
import static am.ik.wasm.HuffmanPackFormat.MAIN_BITS;
import static am.ik.wasm.HuffmanPackFormat.MAIN_SYMBOLS;
import static am.ik.wasm.HuffmanPackFormat.PRE_BITS;
import static am.ik.wasm.HuffmanPackFormat.PRE_SYMBOLS;
import static am.ik.wasm.HuffmanPackFormat.REPEATS;
import static am.ik.wasm.HuffmanPackFormat.ZEROS_SHORT;

/**
 * A module's initial linear memory packed as the stream of {@link HuffmanPackFormat},
 * decoding in wasm where the image stands: the pack the size levels take where its module
 * is smaller than {@code WasmDataPack}'s.
 * <p>
 * The decoder is three functions: the start function, one building a code's table, and
 * one decoding a block, called for each. An engine that compiles a function again,
 * optimized, once it has run for a while takes the optimized one at a call, never inside
 * a loop, so {@link HuffmanPackEncoder} cuts a block after some thousands of tokens.
 * <p>
 * The segment layout, the span packed and its renumbering are {@link DataPackSegments}'s.
 */
final class WasmHuffmanDataPack {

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
		HuffmanPackEncoder.@Nullable Packed packed = HuffmanPackEncoder.compress(image.bytes());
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
		int distances = HuffmanPackFormat.distanceSlots(image.bytes().length);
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
