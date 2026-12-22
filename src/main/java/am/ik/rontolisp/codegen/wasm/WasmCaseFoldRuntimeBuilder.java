/*
 * Third-party: its tables are Unicode Character Database data (Unicode-3.0), read from the
 * running JDK, Copyright (c) 1991-2026 Unicode, Inc.
 * Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
 */
package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds the character-class runtime helpers (type {@code TYPE_LOOKUP} =
 * {@code (i32) -> i32}), each binary-searching its own compressed table baked into the
 * static data segment:
 * <ul>
 * <li>{@code _char_upcase(cp) -> cp} / {@code _char_downcase(cp) -> cp} /
 * {@code _char_canon(cp) -> cp}: sorted {@code (from, len, delta)} triples, returning
 * {@code cp + delta} on a hit and {@code cp} unchanged on a miss. Generated from
 * {@link Character#toUpperCase(int)} / {@link Character#toLowerCase(int)} and
 * {@code toLowerCase(toUpperCase(cp))}, the normal form of
 * {@code String.equalsIgnoreCase}.</li>
 * <li>{@code _char_digit(cp) -> weight} (FUNC_CHAR_DIGIT): the same triple shape from
 * {@link Character#digit(int, int)}'s value at radix 36, answering {@code -1} on a miss;
 * the caller compares the weight against the radix.</li>
 * <li>{@code _char_alpha_p(cp) -> 0/1} (FUNC_CHAR_ALPHA_P): sorted {@code (from, len)}
 * PAIRS from {@link Character#isLetter(int)}, answering membership.</li>
 * <li>{@code _char_alnum_p(cp) -> 0/1} (FUNC_CHAR_ALNUM_P): {@code _char_alpha_p ||
 * _char_digit >= 0}, the letter-or-digit set {@code string-capitalize} tests its word
 * boundaries with.</li>
 * </ul>
 * A triple is 7 byte-aligned bytes (from u24, len-1 u8, delta i24) and a pair 5 (from
 * u24, len-1 u16), little-endian: smaller than 8/12-byte records and still regular enough
 * for the data pack (LZ4) to compress. Each table is emitted as its OWN active data
 * segment owned by its sole reader ({@code WasmTreeShaker.OwnedDataSegment}), so
 * {@code --optimize} drops it together with the helper when the program never calls it.
 */
final class WasmCaseFoldRuntimeBuilder {

	// Byte width of one (from, len-1, delta) triple in a case-fold data segment:
	// from u24, len-1 u8, delta i24, little-endian, byte-aligned.
	static final int TRIPLE_BYTES = 7;

	// Byte width of one (from, len-1) pair in the character-class data segment.
	static final int PAIR_BYTES = 5;

	// Cached compressed range tables. Built once per JVM run; the survey walks all
	// 0x110000 code points, so materializing them once and reusing across every WASM
	// compile in the same process matters.
	private static final byte[] UPPER_TABLE_BYTES;

	private static final byte[] LOWER_TABLE_BYTES;

	private static final byte[] CANON_TABLE_BYTES;

	private static final byte[] ALPHA_TABLE_BYTES;

	private static final byte[] DIGIT_TABLE_BYTES;

	private static final int UPPER_TABLE_COUNT;

	private static final int LOWER_TABLE_COUNT;

	private static final int CANON_TABLE_COUNT;

	private static final int ALPHA_TABLE_COUNT;

	private static final int DIGIT_TABLE_COUNT;

	// The isLetterOrDigit range count of the table the compact tables replaced; the
	// static-data end stays reserved to the footprint the old upper/lower/alnum tables
	// occupied so heap, intern and scratch addresses (hence every module's bytes) stay
	// what they were for a program calling no character helper.
	private static final int ALNUM_RANGE_COUNT;

	private static final int MAX_UTF8_GROWTH;

	static {
		List<Range> upper = buildFoldRanges(cp -> Character.toUpperCase(cp));
		List<Range> lower = buildFoldRanges(cp -> Character.toLowerCase(cp));
		List<Range> canon = buildFoldRanges(cp -> Character.toLowerCase(Character.toUpperCase(cp)));
		List<Range> alpha = buildAlphaRanges();
		List<Range> digit = buildDigitRanges();
		UPPER_TABLE_COUNT = upper.size();
		LOWER_TABLE_COUNT = lower.size();
		CANON_TABLE_COUNT = canon.size();
		ALPHA_TABLE_COUNT = alpha.size();
		DIGIT_TABLE_COUNT = digit.size();
		ALNUM_RANGE_COUNT = countAlnumRanges();
		UPPER_TABLE_BYTES = serializeTriples(upper);
		LOWER_TABLE_BYTES = serializeTriples(lower);
		CANON_TABLE_BYTES = serializeTriples(canon);
		ALPHA_TABLE_BYTES = serializePairs(alpha);
		DIGIT_TABLE_BYTES = serializeTriples(digit);
		MAX_UTF8_GROWTH = Math.max(maxUtf8Growth(upper), maxUtf8Growth(lower));
	}

	private WasmCaseFoldRuntimeBuilder() {
	}

	/** The compressed {@code Character.toUpperCase(int)} range table, ready to bake. */
	static byte[] upperTableBytes() {
		return UPPER_TABLE_BYTES;
	}

	/** The compressed {@code Character.toLowerCase(int)} range table, ready to bake. */
	static byte[] lowerTableBytes() {
		return LOWER_TABLE_BYTES;
	}

	/** The compressed {@code toLowerCase(toUpperCase(cp))} range table, ready to bake. */
	static byte[] canonTableBytes() {
		return CANON_TABLE_BYTES;
	}

	/** The compressed {@code Character.isLetter(int)} range table, ready to bake. */
	static byte[] alphaTableBytes() {
		return ALPHA_TABLE_BYTES;
	}

	/** The compressed {@code Character.digit(cp, 36)} weight table, ready to bake. */
	static byte[] digitTableBytes() {
		return DIGIT_TABLE_BYTES;
	}

	static int upperTableCount() {
		return UPPER_TABLE_COUNT;
	}

	static int lowerTableCount() {
		return LOWER_TABLE_COUNT;
	}

	static int canonTableCount() {
		return CANON_TABLE_COUNT;
	}

	static int alphaTableCount() {
		return ALPHA_TABLE_COUNT;
	}

	static int digitTableCount() {
		return DIGIT_TABLE_COUNT;
	}

	/**
	 * The static-data bytes the former upper/lower triples (12 B each) and alnum pairs (8
	 * B each) occupied, kept as the layout floor so addresses above the tables do not
	 * move for programs that call none of the character helpers.
	 * @return the reserved byte count
	 */
	static int legacyLayoutBytes() {
		return (UPPER_TABLE_COUNT + LOWER_TABLE_COUNT) * 12 + ALNUM_RANGE_COUNT * 8;
	}

	/**
	 * The largest number of EXTRA UTF-8 bytes a single case fold can produce, over every
	 * mapping in either table. Currently 1 (e.g. {@code U+0250} upcases to
	 * {@code U+2C6F}: two bytes in, three out). {@code string-upcase} /
	 * {@code string-downcase} size their output scratch as
	 * {@code inputBytes * (1 + this)}, which is a valid bound because a code point
	 * occupies at least one input byte -- derived from the tables rather than assumed, so
	 * a future JDK Unicode baseline that folds more widely widens the bound with it.
	 * @return the maximum per-code-point UTF-8 byte growth
	 */
	static int maxUtf8Growth() {
		return MAX_UTF8_GROWTH;
	}

	/**
	 * Builds {@code _char_upcase} / {@code _char_downcase} / {@code _char_canon}: a
	 * single code point in, the case-folded code point out (the input unchanged when no
	 * range covers it). All three share this body shape with different (offset, count)
	 * parameters.
	 * @param tableOffset absolute offset in linear memory where the sorted triples begin
	 * @param rangeCount number of triples in the table
	 * @return the function body (signature {@code (i32) -> i32}, {@code TYPE_LOOKUP})
	 */
	static byte[] buildBody(int tableOffset, int rangeCount) {
		return buildSearchBody(tableOffset, rangeCount, SearchKind.FOLD);
	}

	/**
	 * Builds {@code _char_digit}: the {@link Character#digit(int, int)} weight at radix
	 * 36 of the code point, or {@code -1} when it is no digit in any radix.
	 * @param tableOffset absolute offset in linear memory where the sorted triples begin
	 * @param rangeCount number of triples in the table
	 * @return the function body (signature {@code (i32) -> i32}, {@code TYPE_LOOKUP})
	 */
	static byte[] buildDigitBody(int tableOffset, int rangeCount) {
		return buildSearchBody(tableOffset, rangeCount, SearchKind.DIGIT);
	}

	/**
	 * Builds {@code _char_alpha_p}: 1 when the code point is a letter, else 0. A binary
	 * search over a table of {@code (from, len-1)} pairs, answering membership.
	 * @param tableOffset absolute offset in linear memory where the sorted pairs begin
	 * @param rangeCount number of pairs in the table
	 * @return the function body (signature {@code (i32) -> i32}, {@code TYPE_LOOKUP})
	 */
	static byte[] buildAlphaBody(int tableOffset, int rangeCount) {
		return buildSearchBody(tableOffset, rangeCount, SearchKind.MEMBER);
	}

	/**
	 * Builds {@code _char_alnum_p}: 1 when the code point is a letter or a digit --
	 * {@code _char_alpha_p(cp)} or {@code _char_digit(cp) >= 0}.
	 * {@code string-capitalize} tests its word boundaries with it, so the WASM word
	 * constituents are the full Unicode letter-or-digit set the interpreter and the JVM
	 * compile path use.
	 * @return the function body (signature {@code (i32) -> i32}, {@code TYPE_LOOKUP})
	 */
	static byte[] buildAlnumBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals: the code point is param 0
		get(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_ALPHA_P);
		w.write(Instruction.IF);
		w.write(Type.I32);
		i32(w, 1);
		w.write(Instruction.ELSE);
		get(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_DIGIT);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.END);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	private enum SearchKind {

		// Hit: cp + delta. Miss: cp.
		FOLD,
		// Hit: cp + delta. Miss: -1.
		DIGIT,
		// Hit: 1. Miss: 0.
		MEMBER

	}

	// The shared binary search over a sorted compact range table: (from, len-1) pairs
	// for MEMBER, (from, len-1, delta) triples for FOLD and DIGIT.
	private static byte[] buildSearchBody(int tableOffset, int rangeCount, SearchKind kind) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: cp = 0. locals: lo = 1, hi = 2, mid = 3, entry = 4, from = 5, to = 6,
		// w0 = 7, delta = 8.
		w.write(1);
		w.writeUnsignedLeb128(8);
		w.write(Type.I32);
		int cp = 0, lo = 1, hi = 2, mid = 3, entry = 4, from = 5, to = 6, w0 = 7, delta = 8;
		int stride = kind == SearchKind.MEMBER ? PAIR_BYTES : TRIPLE_BYTES;
		// Empty table: nothing can match. Guards against any future table becoming
		// empty for a JVM baseline that has no entries at all (never today).
		if (rangeCount == 0) {
			emitMiss(w, cp, kind);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		// lo = 0; hi = rangeCount - 1
		i32(w, 0);
		set(w, lo);
		i32(w, rangeCount - 1);
		set(w, hi);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		// exit when lo > hi -> break out; the miss result is emitted after the block.
		get(w, lo);
		get(w, hi);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.BR_IF, 1);
		// mid = (lo + hi) >>> 1
		get(w, lo);
		get(w, hi);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_SHR_U);
		set(w, mid);
		// entry = tableOffset + mid * stride
		i32(w, tableOffset);
		get(w, mid);
		i32(w, stride);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_ADD);
		set(w, entry);
		// w0 = load32(entry): bytes 0-2 are from, byte 3 starts len-1
		get(w, entry);
		w.write(Instruction.I32_LOAD, 0x00, 0x00);
		set(w, w0);
		// from = w0 & 0xFFFFFF
		get(w, w0);
		i32(w, 0xFFFFFF);
		w.write(Instruction.I32_AND);
		set(w, from);
		if (kind == SearchKind.MEMBER) {
			// len-1 = (w0 >>> 24) | (load8_u(entry + 4) << 8)
			get(w, w0);
			i32(w, 24);
			w.write(Instruction.I32_SHR_U);
			get(w, entry);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x04);
			i32(w, 8);
			w.write(Instruction.I32_SHL);
			w.write(Instruction.I32_OR);
		}
		else {
			// len-1 = w0 >>> 24 (the byte at entry + 3)
			get(w, w0);
			i32(w, 24);
			w.write(Instruction.I32_SHR_U);
		}
		// to = from + len-1
		get(w, from);
		w.write(Instruction.I32_ADD);
		set(w, to);
		if (kind != SearchKind.MEMBER) {
			// delta = sign-extend24(load16_s(entry + 5) << 8 | load8_u(entry + 4))
			get(w, entry);
			w.write(Instruction.I32_LOAD16_S, 0x00, 0x05);
			i32(w, 8);
			w.write(Instruction.I32_SHL);
			get(w, entry);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x04);
			w.write(Instruction.I32_OR);
			set(w, delta);
		}
		// if cp < from: hi = mid - 1; continue
		get(w, cp);
		get(w, from);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x40);
		get(w, mid);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, hi);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// if cp > to: lo = mid + 1; continue
		get(w, cp);
		get(w, to);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.IF, 0x40);
		get(w, mid);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, lo);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// hit: return cp + delta, or 1 for a membership test
		if (kind == SearchKind.MEMBER) {
			i32(w, 1);
		}
		else {
			get(w, cp);
			get(w, delta);
			w.write(Instruction.I32_ADD);
		}
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		emitMiss(w, cp, kind);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// The answer of a search that found no covering range.
	private static void emitMiss(WasmWriter w, int cp, SearchKind kind) {
		switch (kind) {
			case FOLD -> get(w, cp);
			case DIGIT -> i32(w, -1);
			case MEMBER -> i32(w, 0);
		}
	}

	// Builds the compressed contiguous-delta range table for a single-code-point
	// mapping. Two code points enter the same range only when they are contiguous AND
	// share the same signed delta -- an alternating "Aa Bb ..." block therefore yields a
	// stream of singleton ranges (~43% of entries).
	private static List<Range> buildFoldRanges(java.util.function.IntUnaryOperator mapping) {
		List<Range> out = new ArrayList<>();
		int rangeStart = -1;
		int rangeEnd = -1;
		int rangeDelta = 0;
		for (int cp = Character.MIN_CODE_POINT; cp <= Character.MAX_CODE_POINT; cp++) {
			int mapped = mapping.applyAsInt(cp);
			if (mapped == cp) {
				if (rangeStart >= 0) {
					out.add(new Range(rangeStart, rangeEnd, rangeDelta));
					rangeStart = -1;
				}
				continue;
			}
			int delta = mapped - cp;
			if (rangeStart >= 0 && cp == rangeEnd + 1 && delta == rangeDelta) {
				rangeEnd = cp;
			}
			else {
				if (rangeStart >= 0) {
					out.add(new Range(rangeStart, rangeEnd, rangeDelta));
				}
				rangeStart = cp;
				rangeEnd = cp;
				rangeDelta = delta;
			}
		}
		if (rangeStart >= 0) {
			out.add(new Range(rangeStart, rangeEnd, rangeDelta));
		}
		return out;
	}

	// Builds the compressed membership range table for Character.isLetter(int).
	// Contiguous members merge into one range regardless of delta (there is none).
	private static List<Range> buildAlphaRanges() {
		List<Range> out = new ArrayList<>();
		int rangeStart = -1;
		int rangeEnd = -1;
		for (int cp = Character.MIN_CODE_POINT; cp <= Character.MAX_CODE_POINT; cp++) {
			if (Character.isLetter(cp)) {
				if (rangeStart < 0) {
					rangeStart = cp;
				}
				rangeEnd = cp;
			}
			else if (rangeStart >= 0) {
				out.add(new Range(rangeStart, rangeEnd, 0));
				rangeStart = -1;
			}
		}
		if (rangeStart >= 0) {
			out.add(new Range(rangeStart, rangeEnd, 0));
		}
		return out;
	}

	// Counts the ranges Character.isLetterOrDigit(int) covers: the size of the table the
	// compact isLetter and digit tables replaced.
	private static int countAlnumRanges() {
		int count = 0;
		boolean in = false;
		for (int cp = Character.MIN_CODE_POINT; cp <= Character.MAX_CODE_POINT; cp++) {
			boolean member = Character.isLetterOrDigit(cp);
			if (member && !in) {
				count++;
			}
			in = member;
		}
		return count;
	}

	// Builds the compressed delta range table for Character.digit(cp, 36): a digit
	// block ("0".."9", "A".."Z", "a".."z", every Nd script's ten digits, the fullwidth
	// forms) maps cp to cp + (base - blockStart), a constant delta within the block.
	private static List<Range> buildDigitRanges() {
		List<Range> out = new ArrayList<>();
		int rangeStart = -1;
		int rangeEnd = -1;
		int rangeDelta = 0;
		for (int cp = Character.MIN_CODE_POINT; cp <= Character.MAX_CODE_POINT; cp++) {
			int digit = Character.digit(cp, 36);
			if (digit < 0) {
				if (rangeStart >= 0) {
					out.add(new Range(rangeStart, rangeEnd, rangeDelta));
					rangeStart = -1;
				}
				continue;
			}
			int delta = digit - cp;
			if (rangeStart >= 0 && cp == rangeEnd + 1 && delta == rangeDelta) {
				rangeEnd = cp;
			}
			else {
				if (rangeStart >= 0) {
					out.add(new Range(rangeStart, rangeEnd, rangeDelta));
				}
				rangeStart = cp;
				rangeEnd = cp;
				rangeDelta = delta;
			}
		}
		if (rangeStart >= 0) {
			out.add(new Range(rangeStart, rangeEnd, rangeDelta));
		}
		return out;
	}

	// The largest UTF-8 byte growth any single mapping in the given table produces.
	private static int maxUtf8Growth(List<Range> ranges) {
		int max = 0;
		for (Range r : ranges) {
			for (int cp = r.from; cp <= r.to; cp++) {
				max = Math.max(max, utf8Length(cp + r.delta) - utf8Length(cp));
			}
		}
		return max;
	}

	private static int utf8Length(int cp) {
		if (cp < 0x80) {
			return 1;
		}
		if (cp < 0x800) {
			return 2;
		}
		return cp < 0x10000 ? 3 : 4;
	}

	// Serializes the ranges as little-endian 7-byte records: from u24, len-1 u8, delta
	// two's-complement i24. The runtime helper's loads match this layout.
	private static byte[] serializeTriples(List<Range> ranges) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream(ranges.size() * TRIPLE_BYTES);
		for (Range r : ranges) {
			long len = r.to - r.from;
			if (r.from < 0 || r.to > Character.MAX_CODE_POINT || len > 0xFF || r.delta < -0x800000
					|| r.delta > 0x7FFFFF) {
				throw new IllegalStateException("range does not fit a 7-byte record: " + r);
			}
			writeLE(out, r.from, 3);
			out.write((int) len & 0xFF);
			writeLE(out, r.delta, 3);
		}
		return out.toByteArray();
	}

	// Serializes the ranges as little-endian 5-byte records: from u24, len-1 u16.
	private static byte[] serializePairs(List<Range> ranges) {
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream(ranges.size() * PAIR_BYTES);
		for (Range r : ranges) {
			long len = r.to - r.from;
			if (r.from < 0 || r.to > Character.MAX_CODE_POINT || len > 0xFFFF) {
				throw new IllegalStateException("range does not fit a 5-byte record: " + r);
			}
			writeLE(out, r.from, 3);
			writeLE(out, len, 2);
		}
		return out.toByteArray();
	}

	private static void writeLE(ByteArrayOutputStream out, long v, int bytes) {
		for (int i = 0; i < bytes; i++) {
			out.write((int) (v >>> (8 * i)) & 0xFF);
		}
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void get(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void set(WasmWriter w, int local) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private record Range(int from, int to, int delta) {
	}

}
