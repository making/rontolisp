package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Asm;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Kind;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Builds WASM bytecode for the string runtime helpers that produce or compare strings:
 * case conversion ({@code string-upcase} / {@code string-downcase} /
 * {@code string-capitalize}), {@code subseq}, the equality predicates ({@code string=} /
 * {@code string-equal}) and the trim family ({@code string-trim} /
 * {@code string-left-trim} / {@code string-right-trim}).
 *
 * <p>
 * Runtime strings are {@code TYPE_STRING} structs whose bytes in linear memory are
 * wrapped in surrounding quotes ({@code "abc"}). Producing functions copy the content
 * between the quotes into a fresh heap string (allocated at {@code HEAP_PTR_ADDR}) and
 * re-wrap it in quotes. Case handling is ASCII-only.
 */
final class WasmStringRuntimeBuilder {

	private static final int QUOTE = 0x22;

	private static final int BACKSLASH = 0x5C;

	private static final int PIPE = 0x7C;

	// The non-constituent bytes _sym_esc_gc escapes for, mirroring
	// LispSymbol.isBareConstituent's ASCII set on the interpreter (space, tab, newline,
	// CR, form feed, then the reader's list/string/quote/comment/backquote/comma
	// terminators, plus '|' and '\' themselves), and ':', a package marker to a bare
	// re-read: ' ', '\t', '\n', '\r', '\f', '(', ')', '\'', '"', ';', ',', '`', '|',
	// '\\',
	// ':'.
	// The bytes a bare symbol member may not hold (LispSymbol.isBareConstituent's
	// mirror): those below 64 as one bit mask, the rest compared one by one.
	private static final int[] SYM_ESC_FORBIDDEN = { 0x20, 0x09, 0x0A, 0x0D, 0x0C, 0x28, 0x29, 0x27, QUOTE, 0x3B, 0x2C,
			':', '#', 0x08, 0x60, PIPE, BACKSLASH, 0x7F };

	private static final long SYM_ESC_LOW_MASK = symEscLowMask();

	private static long symEscLowMask() {
		long mask = 0;
		for (int b : SYM_ESC_FORBIDDEN) {
			if (b < 64) {
				mask |= 1L << b;
			}
		}
		return mask;
	}

	// Fold modes for the shared code-point build core.
	private static final int UPCASE = 1;

	private static final int DOWNCASE = 2;

	private static final int CAPITALIZE = 3;

	private WasmStringRuntimeBuilder() {
	}

	/**
	 * Builds {@code _str_build} (FUNC_STR_BUILD): given a linear byte offset and a byte
	 * length, allocates a {@code $str_bytes} GC array of that length, copies
	 * {@code linear[off..off+len)} into it, and returns a {@code TYPE_STRING} {@code {id
	 * = off, len, data = arr}}.
	 *
	 * <p>
	 * This is the sole constructor for every compiled string/symbol value. It has the
	 * same {@code (i32,i32)->ref} stack shape the old two-field
	 * {@code struct.new TYPE_STRING} had (callers push {@code off/ptr} then {@code len}),
	 * so migrating a build site is a mechanical swap of the {@code struct.new} for
	 * {@code call FUNC_STR_BUILD} -- yet a string's bytes now live on the GC heap. The
	 * linear source is the static/intern data segment for interned names, or a transient
	 * builder scratch for runtime strings; the {@code id} keeps being that source offset
	 * (so identity/{@code eq} are unchanged).
	 * @return the function body
	 */
	/**
	 * Builds {@code _lit_stage(src, len, delta) -> ptr}: copies {@code len} bytes of
	 * linear memory at {@code src} to {@code stageBase + delta} and answers that address.
	 *
	 * <p>
	 * The helper the literal {@code :string} call-site lowering stages through
	 * ({@code WasmImportCompiler.compileLiteralImportCall}). A literal's bytes START in
	 * linear memory -- the interned data segment put them there -- and the host boundary
	 * WANTS them in linear memory, so the general path's detour through a GC byte array
	 * ({@code _str_build} out, {@code _str_to_mem} back) is a pure round trip that
	 * linear-to-linear {@code memory.copy} does in one instruction.
	 *
	 * <p>
	 * It is a COPY and not the data segment's own pointer on purpose: identical literals
	 * are deduplicated into one block that also spells interned symbol names, so a host
	 * writing through such a pointer would corrupt every other use of that spelling for
	 * the life of the instance ({@code .kb/wasm-import.md}). What this saves is the two
	 * byte loops and the GC array between them, never the copy.
	 *
	 * <p>
	 * The destination is a RESERVED block above the static data, not the {@code HEAP_PTR}
	 * scratch, and that is what keeps the helper small: a fixed block inside the module's
	 * own minimum memory can never be out of bounds, so the whole {@code emitGrowHeapTo}
	 * guard every other linear-memory writer carries (about two-thirds of what this
	 * function would otherwise be) is not emitted. The block is sized by the widest
	 * single call site, so the call it stages for owns all of it, and {@code delta} --
	 * every staged length at a site being a compile-time constant -- lays the site's
	 * regions out inside it without the wrapper's mark/restore bracket, which a call site
	 * has no i32 local to hold anyway.
	 * @param stageBase the reserved block's base address, settled with the rest of the
	 * static layout (and therefore baked in here, where the body is built, rather than
	 * read out of a cell by every site)
	 * @return the function body
	 */
	static byte[] buildLitStageBody(int stageBase) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: src = 0, len = 1, delta = 2. locals: dst = 3 (i32).
		w.write(1); // 1 local group
		w.write(1); // 1 local (dst)
		w.write(Type.I32);
		int src = 0, len = 1, delta = 2, dst = 3;
		// dst = stageBase + delta
		i32(w, stageBase);
		get(w, delta);
		w.write(Instruction.I32_ADD);
		set(w, dst);
		// memory.copy(dst, src, len)
		get(w, dst);
		get(w, src);
		get(w, len);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00, 0x00);
		get(w, dst);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	static byte[] buildStrBuildBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: off = 0, len = 1. locals: arr = 2 (ref null $str_bytes), i = 3 (i32).
		w.write(2); // 2 local groups
		w.write(1); // group 1: 1 local (arr)
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(1); // group 2: 1 local (i)
		w.write(Type.I32);
		int off = 0, len = 1, arr = 2, i = 3;
		// arr = array.new_default $str_bytes (len)
		get(w, len);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, arr);
		emitCopyFromMemory(w, arr, 0, off, len, i);
		// return struct.new TYPE_STRING (off, len, arr, ci = 0, cb = 1, cc = -1)
		get(w, off);
		get(w, len);
		get(w, arr);
		emitSeedCursor(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _str_lit} (FUNC_STR_LIT): {@code _str_build}'s result with its
	 * characters counted, what {@code _lit_init} calls once for each literal a function
	 * body names where speed is asked for. A concatenation keeps the count of two counted
	 * operands ({@link #buildStringConcatBody}), and a literal is an operand of most of
	 * them ({@code .kb/wasm-gc-strings.md}, "A literal is one object").
	 * @return the function body (signature {@code (i32,i32)->(ref null eq)},
	 * TYPE_RAT_NEW)
	 */
	static byte[] buildStrLitBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: off = 0, len = 1. locals: built = 2.
		w.write(1);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		int off = 0, len = 1, built = 2;
		get(w, off);
		get(w, len);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_BUILD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(built);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_COUNT);
		w.write(Instruction.DROP);
		get(w, built);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds {@code _str_fresh} (FUNC_STR_FRESH): identical to {@code _str_build} except
	 * the returned {@code TYPE_STRING}'s {@code id} (field 0) is a fresh value from the
	 * {@code STRING_ID_CTR} counter ({@link #emitNextStringId}) instead of the source
	 * offset. Every runtime string build calls this; because the assembly scratch offset
	 * is reused across builds (the heap is a stack now), the offset can no longer serve
	 * as a unique identity, so a counter does -- keeping distinct runtime strings and
	 * uninterned symbols {@code eq}-distinct while their bytes are reclaimed from linear
	 * memory.
	 * @return the function body (signature {@code (i32,i32)->(ref null eq)},
	 * TYPE_RAT_NEW)
	 */
	static byte[] buildStrFreshBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: off = 0, len = 1. locals: arr = 2 ($str_bytes), i = 3, id = 4 (i32).
		w.write(2);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(2);
		w.write(Type.I32);
		int off = 0, len = 1, arr = 2, i = 3, id = 4;
		// arr = array.new_default $str_bytes (len)
		get(w, len);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, arr);
		emitCopyFromMemory(w, arr, 0, off, len, i);
		emitRuntimeString(w, len, arr, id);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * {@link #emitCopyFromMemory}'s copy for a string that may be long, the host
	 * boundary's: eight bytes a round, each load's offset its immediate, so a byte costs
	 * about 9 instructions where the byte loop's costs 16; the rest one at a time. A
	 * builder that copies only the short strings it builds keeps the byte loop, which is
	 * the smaller.
	 * @param w the writer
	 * @param arr the local holding the {@code $str_bytes} array
	 * @param at the index the first byte goes to
	 * @param from the local holding the source address
	 * @param count the local holding the byte count
	 * @param i a local holding 0
	 * @param src an i32 local
	 */
	static void emitCopyFromMemoryWords(WasmWriter w, int arr, int at, int from, int count, int i, int src) {
		// Eight bytes a round while eight remain, each load's offset the immediate; the
		// rest one at a time.
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		i32(w, 8);
		w.write(Instruction.I32_ADD);
		get(w, count);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, 1);
		get(w, from);
		get(w, i);
		w.write(Instruction.I32_ADD);
		set(w, src);
		for (int k = 0; k < 8; k++) {
			get(w, arr);
			get(w, i);
			if (at + k != 0) {
				i32(w, at + k);
				w.write(Instruction.I32_ADD);
			}
			get(w, src);
			w.write(Instruction.I32_LOAD8_U, 0x00, k);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		}
		get(w, i);
		i32(w, 8);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, count);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, arr);
		get(w, i);
		if (at != 0) {
			i32(w, at);
			w.write(Instruction.I32_ADD);
		}
		get(w, from);
		get(w, i);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
	}

	/**
	 * {@code arr[at + i] = load8_u[from + i]} for {@code i} below {@code count}, the test
	 * at the bottom of the loop. {@code i} must be 0, as a new local is.
	 * @param w the writer
	 * @param arr the local holding the {@code $str_bytes} array
	 * @param at the index the first byte goes to
	 * @param from the local holding the source address
	 * @param count the local holding the byte count
	 * @param i a local holding 0
	 */
	static void emitCopyFromMemory(WasmWriter w, int arr, int at, int from, int count, int i) {
		w.write(Instruction.BLOCK, 0x40);
		get(w, count);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.LOOP, 0x40);
		get(w, arr);
		get(w, i);
		if (at != 0) {
			i32(w, at);
			w.write(Instruction.I32_ADD);
		}
		get(w, from);
		get(w, i);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(i);
		get(w, count);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
	}

	/**
	 * Sets {@code id} to a fresh runtime string id: the {@code STRING_ID_CTR} cell,
	 * zero-initialized, counts DOWN, so the ids run from {@code 0xFFFFFFFF} and never
	 * meet an interned name's offset, which is an address in linear memory -- the pool
	 * {@code _intern} grows at run time included.
	 * @param w the writer
	 * @param id the i32 local to set
	 */
	static void emitNextStringId(WasmWriter w, int id) {
		i32(w, WasmLispCompiler.STRING_ID_CTR_ADDR);
		i32(w, WasmLispCompiler.STRING_ID_CTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(id);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
	}

	/**
	 * Leaves a {@code TYPE_STRING} over the framed bytes in {@code arr} with a fresh id
	 * from the {@code STRING_ID_CTR} counter: what {@code _str_fresh} answers, for a
	 * function that has the array already.
	 * @param w the writer
	 * @param len the local holding the framed length
	 * @param arr the local holding the {@code $str_bytes} array
	 * @param id an i32 local to use
	 */
	static void emitRuntimeString(WasmWriter w, int len, int arr, int id) {
		emitNextStringId(w, id);
		// struct.new TYPE_STRING (id, len, arr, ci = 0, cb = 1, cc = -1)
		get(w, id);
		get(w, len);
		get(w, arr);
		emitSeedCursor(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
	}

	/**
	 * {@link #emitRuntimeString} for a string whose character count the builder knows
	 * ({@code -1} where it does not): the count is kept, so {@code length} walks nothing,
	 * and when it is the content's byte length -- every character one byte -- the cursor
	 * starts on the closing quote, where {@code cb == ci + 1} says so for every index
	 * ({@link #buildStrCharByteOffsetBody}).
	 * @param w the writer
	 * @param len the local holding the framed length
	 * @param arr the local holding the {@code $str_bytes} array
	 * @param id an i32 local to use
	 * @param count the local holding the character count, or -1
	 */
	static void emitCountedRuntimeString(WasmWriter w, int len, int arr, int id, int count) {
		emitNextStringId(w, id);
		get(w, id);
		get(w, len);
		get(w, arr);
		// ci = count, cb = len - 1 when count == len - 2, else the seed (0, 1)
		get(w, count);
		i32(w, 0);
		emitCountIsByteLength(w, len, count);
		w.write(Instruction.SELECT);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		emitCountIsByteLength(w, len, count);
		w.write(Instruction.SELECT);
		get(w, count);
		i32(w, 0); // the hash, not folded yet
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
	}

	private static void emitCountIsByteLength(WasmWriter w, int len, int count) {
		get(w, count);
		get(w, len);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_EQ);
	}

	/**
	 * Builds {@code _str_to_mem} (FUNC_STR_TO_MEM): copies a string's {@code $str_bytes}
	 * array verbatim (surrounding quotes included) into {@code linear[ptr..)} and returns
	 * the byte count. The array->linear bridge for consumers that still require a linear
	 * pointer (WASI iovecs, the reader input scratch, the fetch wire, the host
	 * {@code :string} boundary, runtime intern); content-only callers use
	 * {@code [ptr+1, ptr+len-1)}.
	 * @param charvecPossible whether a character vector can reach it
	 * @param words whether to copy eight bytes a round, a speed-for-size trade
	 * @return the function body (signature {@code ((ref null eq),i32)->i32},
	 * TYPE_STR_TO_MEM)
	 */
	static byte[] buildStrToMemBody(boolean charvecPossible, boolean words) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0 (ref null eq), ptr = 1. locals: arr = 2 ($str_bytes), len = 3,
		// i = 4, dst = 5 (i32).
		w.write(2);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(3);
		w.write(Type.I32);
		int str = 0, ptr = 1, arr = 2, len = 3, i = 4, dst = 5;
		// A mutable character vector crossing this boundary (a subseq/copy-seq result
		// handed to the host, a path, the reader scratch) renders once here; any other
		// value passes through _charvec_to_str unchanged, so a TYPE_STRING costs one
		// call and no walk. Measured 2026-09-12 for two reader-scratch routes only (an
		// :s-expr export fed a two-element reader-built list, read back through a
		// two-argument :string import, and the :s-expr-returning import direction): gate
		// closed and gate open produced byte-identical output, so the reader did not
		// hand this boundary a charvec on THOSE routes. read-from-string, load, `#`
		// reader macros and pathname construction were not exercised -- do not read this
		// as "the reader never builds one."
		WasmEmitHelper.emitCharvecToStrLocal(w, str, charvecPossible);
		// arr = str.data; len = array.len(arr)
		get(w, str);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, arr);
		get(w, arr);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		set(w, len);
		// Ensure [ptr, ptr+len) is within linear memory before writing.
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, ptr);
			get(w, len);
			w.write(Instruction.I32_ADD);
		});
		// Eight bytes a round while eight remain, each store's offset its immediate: a
		// body crossing to the host costs about 9 instructions a byte where the byte loop
		// below costs 13, for about 120 bytes of module.
		if (words) {
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.LOOP, 0x40);
			get(w, i);
			i32(w, 8);
			w.write(Instruction.I32_ADD);
			get(w, len);
			w.write(Instruction.I32_GT_U);
			w.write(Instruction.BR_IF, 1);
			get(w, ptr);
			get(w, i);
			w.write(Instruction.I32_ADD);
			set(w, dst);
			for (int k = 0; k < 8; k++) {
				get(w, dst);
				get(w, arr);
				get(w, i);
				if (k != 0) {
					i32(w, k);
					w.write(Instruction.I32_ADD);
				}
				w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
				w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
				w.write(Instruction.I32_STORE8, 0x00, k);
			}
			get(w, i);
			i32(w, 8);
			w.write(Instruction.I32_ADD);
			set(w, i);
			w.write(Instruction.BR, 0);
			w.write(Instruction.END); // loop
			w.write(Instruction.END); // block
		}
		// mem[ptr + i] = array.get_u(arr, i) for each i left, the test at the bottom of
		// the loop
		w.write(Instruction.BLOCK, 0x40);
		get(w, i);
		get(w, len);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.LOOP, 0x40);
		get(w, ptr);
		get(w, i);
		w.write(Instruction.I32_ADD);
		arrGetLocal(w, arr, i);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(i);
		get(w, len);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// return len
		get(w, len);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _write_str_gc} (FUNC_WRITE_STR_GC): writes bytes {@code [from, to)}
	 * of a string value straight from its {@code $str_bytes} array. In capture mode it
	 * appends them directly at {@code CAPTURE_CUR} (no linear staging, so it can never
	 * alias the capture buffer -- the reason the print path reads the array rather than
	 * going through {@code _str_to_mem}); otherwise it stages the slice into heap scratch
	 * at {@code HEAP_PTR} (not advanced -- pure scratch) and hands it to
	 * {@code _write_str} for stdout.
	 *
	 * <p>
	 * {@code esc} selects the two printer modes. With {@code esc = 0} the slice goes out
	 * verbatim: {@code princ} passes {@code (1, len-1)} to strip a string's frame quotes,
	 * and a SYMBOL passes {@code (start, len)} (it has no frame). With {@code esc = 1}
	 * the range is the string's CONTENT ({@code (1, len-1)}) and this function writes the
	 * readable form around it -- an opening {@code "}, the content with every {@code "}
	 * and {@code \} preceded by a {@code \} (the {@code *print-escape*} rule of CLHS
	 * 22.1.3.4, mirroring {@code LispString.escape} on the interpreter and the reader's
	 * un-escaping in {@code WasmReadRuntimeBuilder}), then a closing {@code "}. Framing
	 * inside rather than at the call site is what keeps the two frame quotes from being
	 * escaped themselves.
	 * @return the function body (signature {@code ((ref null eq),i32,i32,i32)->()},
	 * TYPE_WRITE_STR_GC)
	 */
	static byte[] buildWriteStrGcBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0, from = 1, to = 2, esc = 3. locals: arr = 4 ($str_bytes),
		// dst = 5, i = 6, n = 7, b = 8 (i32). `n` is the worst-case byte count while
		// growing the scratch, then the running OUTPUT count.
		w.write(2);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(4);
		w.write(Type.I32);
		int str = 0, from = 1, to = 2, esc = 3, arr = 4, dst = 5, i = 6, n = 7, b = 8;
		// arr = str.data
		get(w, str);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, arr);
		// n = to - from; if (esc) n = n * 2 + 2 -- every content byte may take a
		// backslash, plus the two frame quotes.
		get(w, to);
		get(w, from);
		w.write(Instruction.I32_SUB);
		set(w, n);
		get(w, esc);
		w.write(Instruction.IF, 0x40);
		get(w, n);
		i32(w, 2);
		w.write(Instruction.I32_MUL);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, n);
		w.write(Instruction.END);
		// dst = (CAPTURE_FLAG ? CAPTURE_CUR : HEAP_PTR)
		i32(w, WasmLispCompiler.CAPTURE_FLAG_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.IF, 0x40);
		i32(w, WasmLispCompiler.CAPTURE_CUR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, dst);
		w.write(Instruction.ELSE);
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, dst);
		w.write(Instruction.END);
		// Ensure [dst, dst+n) is within linear memory before the copy.
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, dst);
			get(w, n);
			w.write(Instruction.I32_ADD);
		});
		// n = 0 (the output cursor from here on); if (esc) mem[dst + n++] = '"'
		i32(w, 0);
		set(w, n);
		get(w, esc);
		w.write(Instruction.IF, 0x40);
		emitStoreByteAt(w, dst, n, QUOTE);
		emitBump(w, n);
		w.write(Instruction.END);
		// i = from;
		// while (i < to) {
		// b = arr[i];
		// if (esc && (b == '"' || b == '\\')) mem[dst + n++] = '\\';
		// mem[dst + n++] = b; i++;
		// }
		get(w, from);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, to);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, i);
		set(w, b);
		get(w, esc);
		w.write(Instruction.IF, 0x40);
		get(w, b);
		i32(w, QUOTE);
		w.write(Instruction.I32_EQ);
		get(w, b);
		i32(w, BACKSLASH);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		emitStoreByteAt(w, dst, n, BACKSLASH);
		emitBump(w, n);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, dst);
		get(w, n);
		w.write(Instruction.I32_ADD);
		get(w, b);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		emitBump(w, n);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// if (esc) mem[dst + n++] = '"'
		get(w, esc);
		w.write(Instruction.IF, 0x40);
		emitStoreByteAt(w, dst, n, QUOTE);
		emitBump(w, n);
		w.write(Instruction.END);
		// Capture mode: CAPTURE_CUR = dst + n, then return. Stdout: _write_str(dst, n).
		i32(w, WasmLispCompiler.CAPTURE_FLAG_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.IF, 0x40);
		i32(w, WasmLispCompiler.CAPTURE_CUR_ADDR);
		get(w, dst);
		get(w, n);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		w.write(Instruction.ELSE);
		get(w, dst);
		get(w, n);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR);
		w.write(Instruction.END);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _sym_esc_gc} (FUNC_SYM_ESC_GC): writes bytes {@code [from, to)} of a
	 * BARE SYMBOL NAME (no package qualifier, no keyword/gensym marker --
	 * {@code _princ_val}'s arm strips those before this is ever reached, and
	 * {@code _print_val}'s prin1 arm hands the whole name, marker included, but a marker
	 * byte -- {@code :}, {@code #} -- is constituent and upcase-invariant so it never
	 * triggers escaping on its own), {@code |...|}-framed with every embedded {@code |} /
	 * {@code \} doubled, when CLHS 22.1.3.3 says the bare bytes would not read back as
	 * themselves: the empty range, a byte the reader would not accept inside a bare
	 * symbol token, an ASCII lowercase byte ({@code a}-{@code z}), or a name a bare token
	 * would not read as a symbol ({@code LispSymbol.readsAsNoSymbol}'s mirror). Falls
	 * through to a verbatim {@code _write_str_gc(str, from, to, esc=0)} call -- this
	 * function's OWN old body -- when none of that fires, so the common case costs one
	 * scan and no allocation. Reuses {@code TYPE_WRITE_STR_GC}'s
	 * {@code ((ref null eq),i32,i32,i32)->()} shape; the fourth parameter is unused.
	 *
	 * <p>
	 * The lowercase check is scoped to ASCII rather than the interpreter's exact
	 * {@code Character.toUpperCase(char)} fold ({@code LispSymbol.needsEscape}'s
	 * Javadoc): the general Unicode fold table ({@code WasmCaseFoldRuntimeBuilder}) would
	 * otherwise have to be reachable from every program that prints any symbol at all,
	 * not just one that calls {@code string-upcase} -- the same size-discipline reason
	 * the JVM backend's {@code _symEsc} gives (`JvmRuntimeBuilder.buildSymEscBody`'s
	 * Javadoc), and the two are kept identical on purpose.
	 * @param framedNames whether the program can hold a {@code cl-user} symbol
	 * {@link LispSymbol#clUserSpelling} qualified -- the empty name, a name holding a
	 * colon -- which prints as bare ({@link LispSymbol#framedClUserMember})
	 * @return the function body (signature reuses TYPE_WRITE_STR_GC)
	 */
	static byte[] buildSymEscGcBody(boolean framedNames) {
		return buildSymEscGcBody(framedNames, false, null);
	}

	/**
	 * What the raw {@code prin1} asks of a symbol's qualifier in a program that has the
	 * answers ({@code compiler.PackagePrinter}). They run inside a conversion that
	 * captures what is written, which they must not start again.
	 *
	 * @param bareP the program's {@code %pc-bare-p}, which says whether a qualifier is
	 * dropped, or null
	 * @param prefix the program's {@code %pc-prefix}, which says what a symbol spelled
	 * bare has in front, or null
	 * @param packageGlobal the global holding the package it is asked under
	 * ({@code %pc-package}), whose own symbols lose their qualifier, or -1 where
	 * {@code bareP} knows
	 */
	record QualifierAnswers(WasmLispCompiler.@Nullable WasmFunctionInfo bareP,
			WasmLispCompiler.@Nullable WasmFunctionInfo prefix, int packageGlobal) {

		/** Whether {@code bareP} takes the qualifier of an external symbol. */
		private boolean asksQualifier() {
			return this.bareP != null && this.bareP.paramCount() == (this.packageGlobal < 0 ? 2 : 3);
		}

	}

	/**
	 * {@code if (<it prints bare>) from = prefixEnd}: with nothing in front of the
	 * member, none of the qualifier is written.
	 * @param qualifier a {@code $str_bytes} local
	 * @param n an i32 local, as {@code id} and {@code own}
	 */
	private static void emitDropBareQualifier(WasmWriter w, QualifierAnswers answers, int str, int from, int arr,
			int prefixEnd, int idx, int qualifier, int n, int id, int own) {
		WasmLispCompiler.WasmFunctionInfo bareP = answers.bareP();
		boolean byPackage = answers.packageGlobal() >= 0;
		if (byPackage) {
			// while something is asked: own = (bytes[from, idx) is the package's name)
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(answers.packageGlobal());
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			emitIsPackageName(w, answers.packageGlobal(), from, arr, idx, qualifier, n, own);
		}
		if (bareP == null) {
			get(w, own);
		}
		else {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ); // no closure environment
			get(w, str);
			if (byPackage) {
				get(w, own);
				w.write(Instruction.IF);
				w.writeRefType(true, Type.EQ);
				get(w, str);
				w.write(Instruction.ELSE);
				w.write(Instruction.REF_NULL);
				w.writeHeapType(Type.EQ);
				w.write(Instruction.END);
			}
			if (answers.asksQualifier()) {
				emitExternalQualifier(w, from, arr, prefixEnd, idx, qualifier, n, id);
			}
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(bareP.funcIndex());
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_EQZ);
		}
		w.write(Instruction.IF, 0x40);
		get(w, prefixEnd);
		set(w, from);
		w.write(Instruction.END);
		if (byPackage) {
			w.write(Instruction.END);
		}
	}

	/**
	 * {@code own = (bytes[from, idx) is the name of the package value in the global)}: a
	 * keyword, its colon ahead of the name. What else a program gives {@code *package*}
	 * names none.
	 */
	private static void emitIsPackageName(WasmWriter w, int packageGlobal, int from, int arr, int idx, int name, int i,
			int own) {
		i32(w, 0);
		set(w, own);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(packageGlobal);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(packageGlobal);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(1);
		get(w, idx);
		get(w, from);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_EQ);
		set(w, own);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(packageGlobal);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, name);
		w.write(Instruction.END);
		get(w, from);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, idx);
		w.write(Instruction.I32_LT_U);
		get(w, own);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, i);
		get(w, name);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(i);
		get(w, from);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.I32_EQ);
		set(w, own);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Writes what the program puts in front of a symbol spelled bare.
	 * @param text a {@code (ref null eq)} local
	 */
	private static void emitPrefix(WasmWriter w, WasmLispCompiler.WasmFunctionInfo prefix, int str, int text) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ); // no closure environment
		get(w, str);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(prefix.funcIndex());
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(text);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		// the characters between the quotes
		get(w, text);
		i32(w, 1);
		get(w, text);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(1);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR_GC);
		w.write(Instruction.END);
	}

	private static void emitExternalQualifier(WasmWriter w, int from, int arr, int prefixEnd, int idx, int qualifier,
			int n, int id) {
		get(w, prefixEnd);
		get(w, idx);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		// qualifier = '"' bytes[from, idx) '"', n bytes
		get(w, idx);
		get(w, from);
		w.write(Instruction.I32_SUB);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, n);
		i32(w, '"');
		get(w, n);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(qualifier);
		i32(w, 1);
		get(w, arr);
		get(w, from);
		get(w, n);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		emitRuntimeString(w, n, qualifier, id);
		w.write(Instruction.ELSE);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.END);
	}

	/**
	 * {@link #buildSymEscGcBody(boolean)} for a program whose layouts have a slot name
	 * that needs {@code |...|} bars ({@code memberMode}): the fourth parameter then
	 * selects member-only spellings -- nonzero means bytes {@code [from, to)} are a
	 * member name, never a package-qualified or keyword spelling, so an embedded colon is
	 * escaped with the rest ({@code a:b} -> {@code |a:b|}). Every other program keeps the
	 * body it always had.
	 * @param framedNames see {@link #buildSymEscGcBody(boolean)}
	 * @param memberMode whether the fourth parameter selects member-only spelling
	 * @param answers what the program answers of a qualifier, or null
	 * @return the function body
	 */
	static byte[] buildSymEscGcBody(boolean framedNames, boolean memberMode, @Nullable QualifierAnswers answers) {
		boolean bytesLocal = answers != null && (answers.packageGlobal() >= 0 || answers.asksQualifier());
		WasmLispCompiler.WasmFunctionInfo inFront = answers != null ? answers.prefix() : null;
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0, from = 1, to = 2, unused = 3. locals: arr = 4 ($str_bytes,
		// ref), dst = 5, i = 6, n = 7, b = 8, needsPipes = 9, prefixEnd = 10, idx = 11,
		// found = 12, and the shape of the member: letterBefore = 13, digit = 14, dots =
		// 15,
		// potential = 16 (i32). Where the answers need them, qualifier = 17 ($str_bytes,
		// ref) and, after it, the prefix ((ref null eq)).
		w.write((bytesLocal ? 3 : 2) + (inFront != null ? 1 : 0));
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(12);
		w.write(Type.I32);
		if (bytesLocal) {
			w.write(1);
			w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		}
		if (inFront != null) {
			w.write(1);
			w.writeRefType(true, Type.EQ);
		}
		int str = 0, from = 1, to = 2, arr = 4, dst = 5, i = 6, n = 7, b = 8, needsPipes = 9, prefixEnd = 10, idx = 11,
				found = 12, letterBefore = 13, digit = 14, dots = 15, potential = 16, qualifier = 17;
		// arr = str.data
		get(w, str);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, arr);
		if (framedNames) {
			// bytes[from, from + 9) = "CL-USER::" and the member empty, starting with a
			// double quote or holding a colon
			// -> from = prefixEnd = from + 9, found = 1: the member alone, with no prefix
			// for the arms below to find in it.
			int prefix = LispSymbol.CL_USER_EMPTY_NAME.length();
			get(w, to);
			get(w, from);
			w.write(Instruction.I32_SUB);
			i32(w, prefix);
			w.write(Instruction.I32_GE_S);
			w.write(Instruction.IF, 0x40);
			i32(w, 1);
			for (int k = 0; k < prefix; k++) {
				get(w, arr);
				get(w, from);
				i32(w, k);
				w.write(Instruction.I32_ADD);
				w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
				w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
				i32(w, LispSymbol.CL_USER_EMPTY_NAME.charAt(k));
				w.write(Instruction.I32_EQ);
				w.write(Instruction.I32_AND);
			}
			w.write(Instruction.IF, 0x40);
			get(w, from);
			i32(w, prefix);
			w.write(Instruction.I32_ADD);
			set(w, idx);
			get(w, idx);
			get(w, to);
			w.write(Instruction.I32_EQ);
			set(w, found);
			// a member starting with a double quote
			get(w, idx);
			get(w, to);
			w.write(Instruction.I32_LT_U);
			w.write(Instruction.IF, 0x40);
			arrGetLocal(w, arr, idx);
			i32(w, '"');
			w.write(Instruction.I32_EQ);
			set(w, found);
			w.write(Instruction.END);
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.LOOP, 0x40);
			get(w, idx);
			get(w, to);
			w.write(Instruction.I32_GE_U);
			w.write(Instruction.BR_IF, 1);
			arrGetLocal(w, arr, idx);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			i32(w, 1);
			set(w, found);
			w.write(Instruction.END);
			get(w, idx);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			set(w, idx);
			w.write(Instruction.BR, 0);
			w.write(Instruction.END); // loop
			w.write(Instruction.END); // block
			get(w, found);
			w.write(Instruction.IF, 0x40);
			get(w, from);
			i32(w, prefix);
			w.write(Instruction.I32_ADD);
			set(w, from);
			get(w, from);
			set(w, prefixEnd);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// prefixEnd: a keyword's ':' (LispSymbol.isKeyword), else an uninterned
		// symbol's "#:" marker, else a package qualifier's colon(s)
		// (LispSymbol.qualifierEnd) -- all written out verbatim, never escaped,
		// exactly like the interpreter's LispSymbol.print(). Defaults to `from`
		// (no prefix) when none apply; each case sets `found` so the later ones are
		// skipped rather than branched past, which keeps every block's exit a plain
		// fall-through and needs no cross-construct BR bookkeeping. A framed cl-user
		// name has set `found` above.
		if (framedNames) {
			get(w, found);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
		}
		else {
			i32(w, 0);
			set(w, found);
		}
		if (memberMode) {
			// the fourth parameter: nonzero means [from, to) is a member name, no prefix
			get(w, 3);
			w.write(Instruction.IF, 0x40);
			get(w, from);
			set(w, prefixEnd);
			i32(w, 1);
			set(w, found);
			w.write(Instruction.END);
		}
		if (memberMode) {
			get(w, found);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
		}
		get(w, to);
		get(w, from);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.IF, 0x40);
		arrGetLocal(w, arr, from);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		get(w, from);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, prefixEnd);
		i32(w, 1);
		set(w, found);
		w.write(Instruction.END);
		w.write(Instruction.END);
		if (memberMode) {
			w.write(Instruction.END);
		}
		if (framedNames) {
			w.write(Instruction.END);
		}
		get(w, found);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, to);
		get(w, from);
		w.write(Instruction.I32_SUB);
		i32(w, 2);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		arrGetLocal(w, arr, from);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		get(w, from);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, idx);
		arrGetLocal(w, arr, idx);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		get(w, from);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, prefixEnd);
		i32(w, 1);
		set(w, found);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, found);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		// idx = from; while (idx < to && arr[idx] != ':') idx++;
		get(w, from);
		set(w, idx);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, idx);
		get(w, to);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, idx);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, 1);
		get(w, idx);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, idx);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		get(w, idx);
		get(w, to);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		// A colon was found at idx: prefixEnd = idx + (double colon ? 2 : 1).
		get(w, idx);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, to);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, Type.I32.code());
		// arr[idx + 1] -- idx is a local, idx+1 is not, so this reads the array
		// directly rather than through arrGetLocal (which only takes a local index).
		get(w, arr);
		get(w, idx);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.ELSE);
		i32(w, 0);
		w.write(Instruction.END);
		w.write(Instruction.IF, 0x40);
		get(w, idx);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, prefixEnd);
		w.write(Instruction.ELSE);
		get(w, idx);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, prefixEnd);
		w.write(Instruction.END);
		if (answers != null) {
			emitDropBareQualifier(w, answers, str, from, arr, prefixEnd, idx, qualifier, n, b, found);
		}
		w.write(Instruction.ELSE);
		get(w, from);
		set(w, prefixEnd);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// if (prefixEnd > from) write bytes[from, prefixEnd) verbatim.
		get(w, prefixEnd);
		get(w, from);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.IF, 0x40);
		get(w, str);
		get(w, from);
		get(w, prefixEnd);
		i32(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR_GC);
		if (inFront != null) {
			w.write(Instruction.ELSE);
			if (memberMode) {
				get(w, 3);
				w.write(Instruction.I32_EQZ);
				w.write(Instruction.IF, 0x40);
			}
			emitPrefix(w, inFront, str, qualifier + (bytesLocal ? 1 : 0));
			if (memberMode) {
				w.write(Instruction.END);
			}
		}
		w.write(Instruction.END);
		// needsPipes = (prefixEnd == to) ? 1 : 0 -- the empty member always needs
		// |...|; the scan below overrides this to 1 the moment it finds a trigger
		// byte in [prefixEnd, to), and otherwise leaves it 0.
		get(w, prefixEnd);
		get(w, to);
		w.write(Instruction.I32_EQ);
		set(w, needsPipes);
		i32(w, 1);
		set(w, dots);
		i32(w, 1);
		set(w, potential);
		get(w, prefixEnd);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, to);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, i);
		set(w, b);
		get(w, b);
		i32(w, 'a');
		w.write(Instruction.I32_GE_U);
		get(w, b);
		i32(w, 'z');
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		set(w, needsPipes);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		// b < 64 & (mask >> b), then each forbidden byte from 64 up
		get(w, b);
		i32(w, 64);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(SYM_ESC_LOW_MASK);
		get(w, b);
		w.write(Instruction.I64_EXTEND_U_I32);
		w.write(Instruction.I64_SHR_U);
		w.write(Instruction.I32_WRAP_I64);
		w.write(Instruction.I32_AND);
		for (int forbidden : SYM_ESC_FORBIDDEN) {
			if (forbidden >= 64) {
				get(w, b);
				i32(w, forbidden);
				w.write(Instruction.I32_EQ);
				w.write(Instruction.I32_OR);
			}
		}
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		set(w, needsPipes);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		// The member's shape (LispSymbol.readsAsNoSymbol's mirror).
		get(w, b);
		i32(w, 'A');
		w.write(Instruction.I32_SUB);
		i32(w, 26);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		set(w, dots);
		get(w, letterBefore);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		set(w, potential);
		w.write(Instruction.END);
		i32(w, 1);
		set(w, letterBefore);
		w.write(Instruction.ELSE);
		i32(w, 0);
		set(w, letterBefore);
		get(w, b);
		i32(w, '.');
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		set(w, dots);
		get(w, b);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		i32(w, 10);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		set(w, digit);
		w.write(Instruction.ELSE);
		i32(w, 0);
		for (int marker : new int[] { '+', '-', '/', '^', '_' }) {
			get(w, b);
			i32(w, marker);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_OR);
		}
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		set(w, potential);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// Dots alone, or a potential number: a digit, beginning with neither a letter nor
		// a ratio marker, not ending in a sign.
		get(w, needsPipes);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, dots);
		set(w, needsPipes);
		get(w, potential);
		get(w, digit);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		arrGetLocal(w, arr, prefixEnd);
		set(w, b);
		get(w, b);
		i32(w, 'A');
		w.write(Instruction.I32_SUB);
		i32(w, 26);
		w.write(Instruction.I32_GE_U);
		get(w, b);
		i32(w, '/');
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		get(w, to);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, i);
		arrGetLocal(w, arr, i);
		set(w, b);
		get(w, b);
		i32(w, '+');
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		get(w, b);
		i32(w, '-');
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		set(w, needsPipes);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, needsPipes);
		w.write(Instruction.IF, 0x40);
		// Escape: n = (to - prefixEnd) * 2 + 2; dst = scratch; grow; write '|', the
		// content (every '|'/'\' doubled), '|'.
		get(w, to);
		get(w, prefixEnd);
		w.write(Instruction.I32_SUB);
		i32(w, 2);
		w.write(Instruction.I32_MUL);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, n);
		i32(w, WasmLispCompiler.CAPTURE_FLAG_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.IF, 0x40);
		i32(w, WasmLispCompiler.CAPTURE_CUR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, dst);
		w.write(Instruction.ELSE);
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, dst);
		w.write(Instruction.END);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, dst);
			get(w, n);
			w.write(Instruction.I32_ADD);
		});
		i32(w, 0);
		set(w, n);
		emitStoreByteAt(w, dst, n, PIPE);
		emitBump(w, n);
		get(w, prefixEnd);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, to);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, i);
		set(w, b);
		get(w, b);
		i32(w, PIPE);
		w.write(Instruction.I32_EQ);
		get(w, b);
		i32(w, BACKSLASH);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		emitStoreByteAt(w, dst, n, BACKSLASH);
		emitBump(w, n);
		w.write(Instruction.END);
		get(w, dst);
		get(w, n);
		w.write(Instruction.I32_ADD);
		get(w, b);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		emitBump(w, n);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		emitStoreByteAt(w, dst, n, PIPE);
		emitBump(w, n);
		i32(w, WasmLispCompiler.CAPTURE_FLAG_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.IF, 0x40);
		i32(w, WasmLispCompiler.CAPTURE_CUR_ADDR);
		get(w, dst);
		get(w, n);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		w.write(Instruction.ELSE);
		get(w, dst);
		get(w, n);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR);
		w.write(Instruction.END);
		w.write(Instruction.ELSE);
		// No escaping needed: write the member verbatim.
		get(w, str);
		get(w, prefixEnd);
		get(w, to);
		i32(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR_GC);
		w.write(Instruction.END);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// mem[base + offset] = literal byte.
	private static void emitStoreByteAt(WasmWriter w, int baseLocal, int offsetLocal, int value) {
		get(w, baseLocal);
		get(w, offsetLocal);
		w.write(Instruction.I32_ADD);
		i32(w, value);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
	}

	// local++
	private static void emitBump(WasmWriter w, int local) {
		get(w, local);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, local);
	}

	/**
	 * Builds {@code _charvec_p} (FUNC_CHARVEC_P): 1 when the value is a string in an
	 * array's representation, else 0. The SHAPE half of
	 * {@link #buildCharvecToStrBody(boolean)}, and the one place that says what such a
	 * string is: an array -- a {@code TYPE_CELL} box, header {@code (dims . (meta .
	 * data))} with {@code dims} a {@code TYPE_HASH_BUCKETS} array -- of rank 1 whose
	 * elements are characters. They are its storage's: a displaced array's data slot
	 * holds its target, so the walk goes on to what the last target of the chain holds,
	 * an immutable string -- a string in STRING FORM, what a producer answers until it is
	 * written ({@link WasmArrayRuntimeBuilder#emitNewStringFormCell}) -- or a buckets
	 * array whose marker ({@code meta.cdr.cdr}, the offset of a displaced array) is the
	 * character one ({@link WasmArrayCompiler#elementTypeMarker}). The rank is the
	 * value's own, whatever the ranks between the two: a view of a string with two
	 * dimensions is no string, and one with one dimension of that view is.
	 *
	 * <p>
	 * Seven casts answer for an array with storage of its own -- every
	 * {@code (setf (aref var i) x)} asks whether {@code var} is a string and nearly none
	 * is --, two at the speed levels, where the cell names its meta
	 * ({@link WasmLispCompiler#CELL_META_FIELD}), and no element is walked, which is the
	 * point: a PREDICATE over a character vector ({@code stringp}) used to answer by
	 * calling {@code _charvec_to_str} and testing whether a string came back, so it
	 * rendered the whole vector -- allocation and all -- to keep one bit, on every call.
	 *
	 * <p>
	 * {@link am.ik.wasm.WasmRefTypeFolder} types a local by all it ever holds, so the
	 * value, the meta and the data slot each have one, and the meta is read before the
	 * data slot is asked: a program none of whose conses holds a string or a cell where
	 * the data slot is keeps no walk, and one with no cons where the meta is nothing
	 * behind the rank.
	 * @param speed whether the module is compiled at a speed level
	 * @return the function body (signature {@code ((ref null eq))->i32}, TYPE_RAT_GET)
	 */
	static byte[] buildCharvecPBody(boolean speed) {
		int cell = WasmLispCompiler.TYPE_CELL;
		int cons = WasmLispCompiler.TYPE_CONS;
		int buckets = WasmLispCompiler.TYPE_HASH_BUCKETS;
		Asm a = new Asm(1);
		// the header the walk is at, then its (meta . data)
		int at = a.local(Kind.CONS);
		int meta = a.local(Kind.CONS);
		int data = a.local(Kind.EQ);
		// A cast that fails leaves with the value it refused: a plain value box holds
		// anything, a hash table a count where an array has its dimensions.
		a.blockEq("no");
		if (speed) {
			int box = a.local(Kind.CELL);
			a.block("walk");
			a.get(0).brOnCastFail("no", cell).tee(box).structGet(cell, WasmLispCompiler.CELL_META_FIELD);
			a.brOnNull("walk");
			emitIsCharacterMarker(a).ret();
			a.end();
			a.get(box);
		}
		else {
			a.get(0).brOnCastFail("no", cell);
		}
		a.structGet(cell, 0).brOnCastFail("no", cons).tee(at);
		a.structGet(cons, 0).brOnCastFail("no", buckets).arrayLen().i32(1).op(Instruction.I32_NE);
		a.ifVoid().i32(0).ret().end();
		a.loop("hop");
		a.get(at).structGet(cons, 1).refCast(cons).tee(at).structGet(cons, 0).refCast(cons).set(meta);
		a.get(at).structGet(cons, 1).tee(data).refTest(buckets).ifVoid();
		emitIsCharacterMarker(a.get(meta)).ret();
		a.end();
		a.get(data).refTest(WasmLispCompiler.TYPE_STRING).ifVoid().i32(1).ret().end();
		a.get(data).brOnCastFail("no", cell).structGet(cell, 0).refCast(cons).set(at).br("hop").end();
		return a.op(Instruction.UNREACHABLE).end().op(Instruction.DROP).i32(0).finish();
	}

	// i32: whether the meta cons on the stack is one of an array holding characters in
	// storage of its own.
	private static Asm emitIsCharacterMarker(Asm a) {
		int cons = WasmLispCompiler.TYPE_CONS;
		a.structGet(cons, 1).refCast(cons).structGet(cons, 1);
		return a.i32(WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.CHARACTER)).i31().op(Instruction.REF_EQ);
	}

	// The (ref null eq) on the stack cast to a cons, then its field.
	private static void castConsField(WasmWriter w, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(field);
	}

	/**
	 * A low surrogate in {@code codeLocal} written right after a high one's three bytes
	 * (the bytes before {@code curLocal}, past the quote at {@code startLocal}) is the
	 * character the two spell, as a JVM string holds them: {@code codeLocal} becomes it
	 * and {@code curLocal} steps back over the three bytes it replaces.
	 */
	private static void emitPairJoin(WasmWriter w, int codeLocal, int curLocal, int startLocal) {
		get(w, codeLocal);
		i32(w, 0xDC00);
		w.write(Instruction.I32_SUB);
		i32(w, 0x400);
		w.write(Instruction.I32_LT_U);
		get(w, curLocal);
		get(w, startLocal);
		w.write(Instruction.I32_SUB);
		i32(w, 4);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		get(w, curLocal);
		i32(w, 3);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0xED);
		w.write(Instruction.I32_EQ);
		get(w, curLocal);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0xF0);
		w.write(Instruction.I32_AND);
		i32(w, 0xA0);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		// 0x10000 + (high's ten bits << 10) + (code - 0xDC00), the ten bits the low
		// four of its second byte and the six of its third
		get(w, curLocal);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0x0F);
		w.write(Instruction.I32_AND);
		i32(w, 16);
		w.write(Instruction.I32_SHL);
		get(w, curLocal);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 10);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		get(w, codeLocal);
		w.write(Instruction.I32_ADD);
		i32(w, 0x10000 - 0xDC00);
		w.write(Instruction.I32_ADD);
		set(w, codeLocal);
		get(w, curLocal);
		i32(w, 3);
		w.write(Instruction.I32_SUB);
		set(w, curLocal);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/**
	 * Builds {@code _charvec_to_str} (FUNC_CHARVEC_TO_STR): normalizes a mutable
	 * character vector into the equivalent quote-framed runtime string; any other value
	 * is returned unchanged. Whether the value IS one is {@code _charvec_p}'s answer
	 * ({@link #buildCharvecPBody()}) -- this function only renders, so the marker
	 * invariant is spelled once and a caller that needs the bit rather than the string
	 * pays no walk. A string in string form answers the string it holds, nothing rendered
	 * ({@link WasmArrayRuntimeBuilder#emitNewStringFormCell}). The rendered length of any
	 * other is the fill pointer when present, else {@code dims[0]}; each element is
	 * {@code ref.cast TYPE_CHAR} and its code point is emitted as its 1-4 byte UTF-8
	 * encoding so a non-ASCII / non-BMP character is not silently truncated to one byte.
	 * The bytes are assembled in transient scratch -- {@code CAPTURE_CUR} in capture mode
	 * (so a character vector printing inside a {@code *-to-string} capture cannot clobber
	 * the capture buffer, whose base is {@code HEAP_PTR}), else {@code HEAP_PTR} -- and
	 * finalized via {@code _str_fresh} without advancing either pointer. The scratch is
	 * grown to the worst case ({@code n * 4 + 2}, one 4-byte UTF-8 sequence per character
	 * plus the two surrounding quotes); the actual byte length is passed to
	 * {@code _str_fresh}. Where pairs are joined, a low surrogate after a high one is the
	 * character the pair spells ({@link #emitPairJoin}).
	 *
	 * <p>
	 * <b>A simple vector is rendered once.</b> One with storage of its own, no fill
	 * pointer and no adjustable flag is left a string in STRING FORM around what was
	 * rendered: its data slot the string, its offset word 0, its cell's storage and meta
	 * fields null. Every later whole-string reader then answers that string, and the
	 * first store makes the character vector again, in place and with the cell's fields
	 * ({@link WasmArrayRuntimeBuilder#buildArrSetBody}). Its elements are exactly the
	 * string's characters, so nothing reads differently: a vector with a fill pointer has
	 * slots past it that the string would not hold, the flag slot of a string in string
	 * form says something else ({@code _view_target}), and where pairs are joined the
	 * string may hold fewer characters than the vector has elements -- those three keep
	 * rendering. Nothing holds the storage across a call that can reach here: an access
	 * reads the cell's field, or the header, where it uses it.
	 * @param pairsJoined whether the halves of a pair are joined
	 * @return the function body (signature {@code ((ref null eq))->(ref null eq)},
	 * TYPE_CALLABLE_BASE + 0)
	 */
	static byte[] buildCharvecToStrBody(boolean pairsJoined) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		int cons = WasmLispCompiler.TYPE_CONS;
		// params: v = 0. locals: header = 1, rest = 2 -- its (meta . data) --, meta = 3
		// (ref null cons); data = 4, fp = 5, str = 6 (ref null eq); n = 7, start = 8,
		// i = 9, cur = 10, code = 11 (i32).
		w.write(3);
		w.write(3);
		w.writeRefType(true, cons);
		w.write(3);
		w.writeRefType(true, Type.EQ);
		w.write(5);
		w.write(Type.I32);
		int v = 0, header = 1, rest = 2, meta = 3, data = 4, fp = 5, str = 6, n = 7, start = 8, i = 9, cur = 10,
				code = 11;
		// What every string consumer's entry runs, on a string nearly always: no
		// character vector is anything but a cell.
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, v);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Result block: the normalized string, or v unchanged.
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		// if (!_charvec_p(v)) return v
		get(w, v);
		WasmEmitHelper.emitCharvecPCall(w);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, v);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// header = cell.field0, rest = header.cdr, data = rest.cdr: every cast below is
		// a fact _charvec_p just established.
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		castConsInto(w, header);
		consField(w, 1);
		castConsInto(w, rest);
		consField(w, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(data);
		// A string in string form answers the string it holds: what a producer made, or
		// what this function rendered, and nothing has written since, read by every
		// comparison, hash and print of it. No other header holds a string there
		// (emitNewStringFormCell).
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		get(w, data);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// meta = rest.car; n = its fill pointer (meta.car) when present, else dims[0]
		get(w, rest);
		consField(w, 0);
		castConsInto(w, meta);
		consField(w, 0);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(fp);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.IF);
		w.write(Type.I32);
		get(w, fp);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(Instruction.ELSE);
		get(w, header);
		consField(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(Instruction.END);
		set(w, n);
		// start = mem[CAPTURE_FLAG ? CAPTURE_CUR : HEAP_PTR] -- the transient assembly
		// scratch. In capture mode the capture buffer's base IS HEAP_PTR, so the
		// scratch sits at the capture cursor instead (still above every captured
		// byte); _str_fresh copies the assembled bytes out before anything appends
		// there, and neither pointer is advanced.
		emitScratchStart(w);
		set(w, start);
		// Ensure the whole output [start, start + n*4 + 2) fits before writing
		// (worst case: every character encodes to 4 UTF-8 bytes).
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, start);
			get(w, n);
			i32(w, 4);
			w.write(Instruction.I32_MUL);
			w.write(Instruction.I32_ADD);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
		});
		// mem[start] = '"'
		get(w, start);
		i32(w, QUOTE);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// cur = start + 1 (write cursor for content bytes)
		get(w, start);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, cur);
		// for i in 0..n: encode data[i].code as UTF-8 at mem[cur..], advance cur.
		i32(w, 0);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		// code = data[i].code (the i32 code point stored in the TYPE_CHAR at slot i).
		// A string VIEW owns no data slot, so its element comes from the shared
		// displacement walk instead -- one ref.test per character, against the whole
		// UTF-8 encode below.
		get(w, data);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		get(w, data);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, i);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.ELSE);
		get(w, header);
		get(w, i);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ARR_GET);
		w.write(Instruction.END);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
		w.writeUnsignedLeb128(0);
		set(w, code);
		if (pairsJoined) {
			emitPairJoin(w, code, cur, start);
		}
		emitUtf8Encode(w, code, cur);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// mem[cur] = '"'; total byte length = (cur + 1) - start.
		get(w, cur);
		i32(w, QUOTE);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// _str_fresh(start, cur + 1 - start): a runtime string with a fresh counter id.
		get(w, start);
		get(w, cur);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, start);
		w.write(Instruction.I32_SUB);
		WasmEmitHelper.emitStrFreshCall(w);
		if (!pairsJoined) {
			set(w, str);
			// The vector is that string now, when it is simple: storage of its own,
			// no fill pointer, no flag. The test of the storage is the outer one: a
			// module that makes no array holds no buckets in a cons, and the type
			// fold takes the whole arm.
			get(w, data);
			w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
			w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
			w.write(Instruction.IF, 0x40);
			get(w, fp);
			w.write(Instruction.REF_IS_NULL);
			get(w, meta);
			consField(w, 1);
			castConsInto(w, header);
			consField(w, 0);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.I32_AND);
			w.write(Instruction.IF, 0x40);
			// data slot = the string; the offset word 0 where the marker was
			get(w, rest);
			get(w, str);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
			w.writeUnsignedLeb128(cons);
			w.writeUnsignedLeb128(1);
			get(w, header);
			i32(w, 0);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
			w.writeUnsignedLeb128(cons);
			w.writeUnsignedLeb128(1);
			// the cell names no storage any more: null fields are always sound
			for (int field : new int[] { WasmLispCompiler.CELL_STORAGE_FIELD, WasmLispCompiler.CELL_META_FIELD }) {
				get(w, v);
				w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
				w.writeHeapType(WasmLispCompiler.TYPE_CELL);
				w.write(Instruction.REF_NULL);
				w.writeHeapType(
						field == WasmLispCompiler.CELL_STORAGE_FIELD ? WasmLispCompiler.TYPE_HASH_BUCKETS : cons);
				w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
				w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
				w.writeUnsignedLeb128(field);
			}
			w.write(Instruction.END);
			w.write(Instruction.END);
			get(w, str);
		}
		w.write(Instruction.END); // result block
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// The (ref null eq) on the stack cast to a cons, into a (ref null cons) local, and
	// left on the stack.
	private static void castConsInto(WasmWriter w, int local) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	// The field (0 = car, 1 = cdr) of the cons reference on the stack.
	private static void consField(WasmWriter w, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(field);
	}

	/**
	 * Builds {@code _string_concat} (FUNC_STRING_CONCAT): the byte-copy concatenation of
	 * two quote-framed runtime strings into a fresh one ({@code "ab"} from {@code "a"}
	 * and {@code "b"}).
	 *
	 * <p>
	 * Not the capture-mode renderer of {@code _princ_to_str} / {@code _prin1_to_str}
	 * ({@code WasmRuntimeBuilder.buildToStringBody}), whose generic value printer any
	 * module with one concatenation would then carry. The operands are strings by
	 * contract (the interpreter throws and the JVM backend CHECKCASTs otherwise; every
	 * lowering passes literals, format pieces, rendered messages or subseq results), so
	 * their CONTENTS copy verbatim: the closing quote of the first and the opening quote
	 * of the second are the only bytes dropped, and no capture-mode rendering runs at
	 * all.
	 *
	 * <p>
	 * Where pairs are joined, a first string ending with a high surrogate and a second
	 * starting with a low one are the one character the two halves spell, as a JVM string
	 * makes them: their two three-byte sequences become the pair's four bytes and the
	 * count one less.
	 * @param charvecPossible whether an operand can be a mutable character vector
	 * @param pairsJoined whether the halves of a pair meeting at the seam are joined
	 * @return the function body (signature {@code ((ref null eq),(ref null eq))->(ref
	 * null eq)}, the two-string concatenation type)
	 */
	static byte[] buildStringConcatBody(boolean charvecPossible, boolean pairsJoined) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: a = 0, b = 1. locals: lenA = 2, lenB = 3, total = 4, id = 5, count = 6
		// and, where pairs are joined, seam = 7, code = 8 (i32); then arrA, arrB, out
		// (ref
		// $str_bytes).
		int words = pairsJoined ? 7 : 5;
		declareI32AndStrArrayLocals(w, words, 3);
		int lenA = 2, lenB = 3, total = 4, id = 5, count = 6, seam = 7, code = 8, arrA = 2 + words, arrB = arrA + 1,
				out = arrA + 2;
		// Normalize both operands (the call site already does; _str_to_mem keeps the
		// same belt-and-braces). Anything still not a TYPE_STRING traps on the cast
		// below -- the contract the interpreter and the JVM backend enforce by
		// throwing.
		WasmEmitHelper.emitCharvecToStrLocal(w, 0, charvecPossible);
		WasmEmitHelper.emitCharvecToStrLocal(w, 1, charvecPossible);
		// arrA/lenA, arrB/lenB: the framed byte arrays and their lengths.
		setStrArray(w, 0, arrA);
		get(w, arrA);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		set(w, lenA);
		setStrArray(w, 1, arrB);
		get(w, arrB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		set(w, lenB);
		if (pairsJoined) {
			emitSurrogateSeam(w, arrA, lenA, arrB, seam, code);
		}
		// total = lenA + lenB - 2 (both frames minus the two dropped quotes), two less
		// at a seam.
		get(w, lenA);
		get(w, lenB);
		w.write(Instruction.I32_ADD);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		if (pairsJoined) {
			get(w, seam);
			get(w, seam);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_SUB);
		}
		set(w, total);
		get(w, total);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, out);
		// The frame, then each operand's content, one array.copy each: a concatenation
		// costs a constant number of instructions, whatever the operands' lengths.
		get(w, out);
		i32(w, 0);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, out);
		get(w, total);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		// a's content but the three bytes of a seam
		get(w, out);
		i32(w, 1);
		get(w, arrA);
		i32(w, 1);
		get(w, lenA);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		emitSeamBytes(w, pairsJoined, seam, Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		if (pairsJoined) {
			// the pair's four bytes where a's three started
			get(w, seam);
			w.write(Instruction.IF, 0x40);
			for (int k = 0; k < 4; k++) {
				get(w, out);
				get(w, lenA);
				i32(w, 4 - k);
				w.write(Instruction.I32_SUB);
				get(w, code);
				i32(w, 18 - 6 * k);
				w.write(Instruction.I32_SHR_U);
				if (k > 0) {
					i32(w, 0x3F);
					w.write(Instruction.I32_AND);
				}
				i32(w, k == 0 ? 0xF0 : 0x80);
				w.write(Instruction.I32_OR);
				w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
				w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
			}
			w.write(Instruction.END);
		}
		// b's content but the three bytes of a seam, after them
		get(w, out);
		get(w, lenA);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		if (pairsJoined) {
			get(w, seam);
			w.write(Instruction.I32_ADD);
		}
		get(w, arrB);
		i32(w, 1);
		emitSeamBytes(w, pairsJoined, seam, Instruction.I32_ADD);
		get(w, lenB);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		emitSeamBytes(w, pairsJoined, seam, Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		// The characters are the operands' when both have counted theirs, so the length
		// of what a loop builds piece by piece is never a walk of its bytes.
		for (int operand = 0; operand < 2; operand++) {
			get(w, operand);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_STRING);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
			w.writeUnsignedLeb128(CHAR_COUNT);
		}
		w.write(Instruction.I32_OR);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, Type.I32.code());
		i32(w, -1);
		w.write(Instruction.ELSE);
		for (int operand = 0; operand < 2; operand++) {
			get(w, operand);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_STRING);
			w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
			w.writeUnsignedLeb128(CHAR_COUNT);
		}
		w.write(Instruction.I32_ADD);
		if (pairsJoined) {
			get(w, seam);
			w.write(Instruction.I32_SUB);
		}
		w.write(Instruction.END);
		set(w, count);
		emitCountedRuntimeString(w, total, out, id, count);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Sets {@code seamLocal} to 1 where the framed bytes of a end with a high surrogate's
	 * three ({@code ED A0..AF xx}) and those of b start with a low one's
	 * ({@code ED B0..BF xx}), and {@code codeLocal} to the code point the two spell; it
	 * stays 0 otherwise.
	 */
	private static void emitSurrogateSeam(WasmWriter w, int arrA, int lenA, int arrB, int seamLocal, int codeLocal) {
		// b's first byte an ED, which leads three, and a's content three bytes at least
		emitSeamByte(w, arrB, lenA, -1);
		i32(w, 0xED);
		w.write(Instruction.I32_EQ);
		get(w, lenA);
		i32(w, 5);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		// the byte at an offset from a's end (lenA - back) or from b's start
		int[][] tests = { { arrA, 4, 0xFF, 0xED }, { arrA, 3, 0xF0, 0xA0 }, { arrB, -2, 0xF0, 0xB0 } };
		for (int k = 0; k < tests.length; k++) {
			emitSeamByte(w, tests[k][0], lenA, tests[k][1]);
			if (tests[k][2] != 0xFF) {
				i32(w, tests[k][2]);
				w.write(Instruction.I32_AND);
			}
			i32(w, tests[k][3]);
			w.write(Instruction.I32_EQ);
			if (k > 0) {
				w.write(Instruction.I32_AND);
			}
		}
		w.write(Instruction.IF, 0x40);
		// 0x10000 + ((high & 0x3FF) << 10) + (low & 0x3FF), each half's ten bits the low
		// four of its second byte and the six of its third
		i32(w, 0x10000);
		int[][] halves = { { arrA, 3, 2, 10 }, { arrB, -2, -3, 0 } };
		for (int[] half : halves) {
			emitSeamByte(w, half[0], lenA, half[1]);
			i32(w, 0x0F);
			w.write(Instruction.I32_AND);
			i32(w, 6 + half[3]);
			w.write(Instruction.I32_SHL);
			emitSeamByte(w, half[0], lenA, half[2]);
			i32(w, 0x3F);
			w.write(Instruction.I32_AND);
			if (half[3] != 0) {
				i32(w, half[3]);
				w.write(Instruction.I32_SHL);
			}
			w.write(Instruction.I32_OR);
			w.write(Instruction.I32_ADD);
		}
		set(w, codeLocal);
		i32(w, 1);
		set(w, seamLocal);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	// Where pairs are joined, the three bytes of a seam taken from or added to what is on
	// the stack (seam * 3, by the operator given).
	private static void emitSeamBytes(WasmWriter w, boolean pairsJoined, int seam, int operator) {
		if (pairsJoined) {
			get(w, seam);
			i32(w, 3);
			w.write(Instruction.I32_MUL);
			w.write(operator);
		}
	}

	// Pushes a byte of a seam: arr[len - back] for a positive back, arr[-back] for a
	// negative one.
	private static void emitSeamByte(WasmWriter w, int arr, int lenLocal, int back) {
		get(w, arr);
		if (back > 0) {
			get(w, lenLocal);
			i32(w, back);
			w.write(Instruction.I32_SUB);
		}
		else {
			i32(w, -back);
		}
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
	}

	// Encodes the Unicode code point in codeLocal as 1-4 UTF-8 bytes at linear memory
	// starting at curLocal, and advances curLocal by the number of bytes emitted. The
	// caller has already grown the linear heap to the worst-case capacity.
	static void emitUtf8Encode(WasmWriter w, int codeLocal, int curLocal) {
		// if (code < 0x80) { mem[cur] = code; cur += 1 }
		get(w, codeLocal);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, curLocal);
		get(w, codeLocal);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, curLocal);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, curLocal);
		w.write(Instruction.ELSE);
		// else if (code < 0x800) { 2-byte sequence }
		get(w, codeLocal);
		i32(w, 0x800);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		// mem[cur] = 0xC0 | (code >> 6)
		get(w, curLocal);
		get(w, codeLocal);
		i32(w, 6);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0xC0);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// mem[cur+1] = 0x80 | (code & 0x3F)
		get(w, curLocal);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, codeLocal);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, curLocal);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, curLocal);
		w.write(Instruction.ELSE);
		// else if (code < 0x10000) { 3-byte sequence }
		get(w, codeLocal);
		i32(w, 0x10000);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		// mem[cur] = 0xE0 | (code >> 12)
		get(w, curLocal);
		get(w, codeLocal);
		i32(w, 12);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0xE0);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// mem[cur+1] = 0x80 | ((code >> 6) & 0x3F)
		get(w, curLocal);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, codeLocal);
		i32(w, 6);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// mem[cur+2] = 0x80 | (code & 0x3F)
		get(w, curLocal);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		get(w, codeLocal);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, curLocal);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		set(w, curLocal);
		w.write(Instruction.ELSE);
		// else { 4-byte sequence }
		// mem[cur] = 0xF0 | (code >> 18)
		get(w, curLocal);
		get(w, codeLocal);
		i32(w, 18);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0xF0);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// mem[cur+1] = 0x80 | ((code >> 12) & 0x3F)
		get(w, curLocal);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, codeLocal);
		i32(w, 12);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// mem[cur+2] = 0x80 | ((code >> 6) & 0x3F)
		get(w, curLocal);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		get(w, codeLocal);
		i32(w, 6);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// mem[cur+3] = 0x80 | (code & 0x3F)
		get(w, curLocal);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		get(w, codeLocal);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, curLocal);
		i32(w, 4);
		w.write(Instruction.I32_ADD);
		set(w, curLocal);
		w.write(Instruction.END); // closes IF (code < 0x10000)
		w.write(Instruction.END); // closes IF (code < 0x800)
		w.write(Instruction.END); // closes IF (code < 0x80)
	}

	/**
	 * Builds {@code _str_char_count} (FUNC_STR_CHAR_COUNT): returns the number of Unicode
	 * characters in a UTF-8 encoded {@code TYPE_STRING}. The count is counted once and
	 * kept in field 5, so every later {@code (length s)} is one compare wherever the
	 * character-index cursor (fields 3/4, see {@link #buildStrCharByteOffsetBody()}) has
	 * moved since. The one count resumes at the cursor rather than at the first byte.
	 * Keeping the count apart from the cursor is what makes a loop alternating
	 * {@code (length s)} and {@code (char s i)} linear: when the count lived only in a
	 * cursor parked on the closing quote, each index moved the cursor off it and each
	 * length walked back to the end, and on a multi-byte string each index after a length
	 * walked from the start. A single-byte string still parks the cursor on the
	 * terminator, where it reads {@code cb == ci + 1} and makes every character index
	 * constant time; a multi-byte string leaves the cursor where the last index put it.
	 * Every {@code (length s)} for a string reads through this, so a source-literal
	 * string and a char-vec-derived string both report their true character count.
	 * @return the function body (signature {@code ((ref null eq)) -> i32}, TYPE_RAT_GET)
	 */
	static byte[] buildStrCharCountBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0. locals: s = 1 (TYPE_STRING), arr = 2 ($str_bytes); len = 3,
		// pos = 4, count = 5, b = 6, step = 7 (i32).
		w.write(3);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STRING);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(5);
		w.write(Type.I32);
		int str = 0, s = 1, arr = 2, len = 3, pos = 4, count = 5, b = 6, step = 7;
		// s = (TYPE_STRING) str; arr = s.data; len = array.len(arr)
		castStringLocal(w, str, s);
		setStrDataAndLen(w, s, arr, len);
		// If len < 2 the value is not a real string; return 0 for safety.
		get(w, len);
		i32(w, 2);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Counted before: the count is kept.
		getCursor(w, s, CHAR_COUNT);
		set(w, count);
		get(w, count);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		get(w, count);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// count = cursor character index; resume the walk at its byte offset.
		getCursor(w, s, CURSOR_BYTE);
		set(w, pos);
		getCursor(w, s, CURSOR_CHAR);
		set(w, count);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, pos);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, pos);
		set(w, b);
		emitUtf8Width(w, b, step);
		get(w, pos);
		get(w, step);
		w.write(Instruction.I32_ADD);
		set(w, pos);
		get(w, count);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, count);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		setCursorFrom(w, s, CHAR_COUNT, count);
		// A single-byte string (count == len - 2) parks the cursor on the terminator:
		// (count, len - 1) is a valid pair, and its cb == ci + 1 answers every index.
		get(w, count);
		get(w, len);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, pos);
		setCursorFrom(w, s, CURSOR_CHAR, count);
		setCursorFrom(w, s, CURSOR_BYTE, pos);
		w.write(Instruction.END);
		get(w, count);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _str_char_byte_offset} (FUNC_STR_CHAR_BYTE_OFFSET): given a UTF-8
	 * encoded string {@code str} and a character index {@code i}, returns the byte offset
	 * within {@code str}'s {@code $str_bytes} array where the {@code i}-th character's
	 * first byte lives. Character indexing starts at 0. If {@code i} is at or past the
	 * character count, returns {@code len - 1} (the position of the closing quote) so
	 * callers scanning to a computed end-of-range land on the string terminator.
	 * {@code subseq} calls this twice (start and end) to translate a character range to a
	 * byte range.
	 *
	 * <p>
	 * The walk resumes from the string's own CURSOR (fields 3/4: character {@code ci}
	 * starts at byte {@code cb}, seeded {@code (0, 1)} by the builders) instead of
	 * restarting at the first byte, which is what keeps a left-to-right scan linear
	 * instead of quadratic. Two facts do all the work:
	 *
	 * <ul>
	 * <li>{@code cb == ci + 1} says the {@code ci} characters before the cursor are one
	 * byte each, so ANY index at or below {@code ci} is {@code 1 + i} -- the whole answer
	 * for a single-byte string, at any index, in any order.
	 * <li>otherwise the walk starts at whichever of the cursor and the string start is
	 * nearer, forwards or backwards, and the cursor follows the index it answered.
	 * </ul>
	 *
	 * <p>
	 * The cursor is only ever stored when the walk landed exactly on character {@code i}
	 * ({@code remaining == 0}); an index past the end answers the terminator without
	 * claiming a character lives there. Reaching the general path at all implies
	 * {@code i > ci || cb != ci + 1}, so the store can never cost the single-byte-prefix
	 * fact the fast path above reads. A string's bytes never change after it is built (an
	 * indexed write rebuilds, {@code .kb/string-write-runtime.md}), so a cursor cannot go
	 * stale.
	 * @return the function body (signature {@code ((ref null eq), i32) -> i32},
	 * TYPE_STR_TO_MEM)
	 */
	static byte[] buildStrCharByteOffsetBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0, i = 1. locals: s = 2 (TYPE_STRING), arr = 3 ($str_bytes);
		// len = 4, pos = 5, remaining = 6, b = 7, step = 8, ci = 9, cb = 10 (i32).
		w.write(3);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STRING);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(7);
		w.write(Type.I32);
		int str = 0, iParam = 1, s = 2, arr = 3, len = 4, pos = 5, remaining = 6, b = 7, step = 8, ci = 9, cb = 10;
		// A negative index answers character 0's offset, which is what the plain walk
		// answered (its remaining <= 0 exit fired before the first step). Clamping here
		// rather than letting one flow through is not politeness: a negative index would
		// otherwise walk BACKWARDS past the opening quote and store a cursor pointing
		// outside the array, and every later index on that string would trap.
		i32(w, 0);
		get(w, iParam);
		get(w, iParam);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		set(w, iParam);
		castStringLocal(w, str, s);
		setStrDataAndLen(w, s, arr, len);
		getCursor(w, s, CURSOR_CHAR);
		set(w, ci);
		getCursor(w, s, CURSOR_BYTE);
		set(w, cb);
		// Single-byte prefix (cb == ci + 1) and i within it: the offset is 1 + i.
		get(w, cb);
		get(w, ci);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_EQ);
		get(w, iParam);
		get(w, ci);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		get(w, iParam);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// Anchor at the cursor when it is at or before i, or nearer to i than the start
		// is; otherwise start from the first character.
		get(w, iParam);
		get(w, ci);
		w.write(Instruction.I32_GE_S);
		get(w, ci);
		get(w, iParam);
		w.write(Instruction.I32_SUB);
		get(w, iParam);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		get(w, cb);
		set(w, pos);
		get(w, iParam);
		get(w, ci);
		w.write(Instruction.I32_SUB);
		set(w, remaining);
		w.write(Instruction.ELSE);
		i32(w, 1);
		set(w, pos);
		get(w, iParam);
		set(w, remaining);
		w.write(Instruction.END);
		// Forward: step over one UTF-8 sequence per remaining character, stopping at the
		// closing quote so an index past the end lands on the terminator.
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, remaining);
		i32(w, 0);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, pos);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, pos);
		set(w, b);
		emitUtf8Width(w, b, step);
		get(w, pos);
		get(w, step);
		w.write(Instruction.I32_ADD);
		set(w, pos);
		get(w, remaining);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, remaining);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// Backward: one character back is one byte back plus every continuation byte
		// (0b10xxxxxx) below it. Only reached when the anchor was the cursor and i is
		// before it, so it can never step below the opening quote.
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, remaining);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, pos);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, arr, pos);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 1);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, pos);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop (continuation bytes)
		w.write(Instruction.END); // block
		get(w, remaining);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, remaining);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop (characters)
		w.write(Instruction.END); // block
		// Record where character i lives, unless the walk ran off the end first.
		get(w, remaining);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		setCursorFrom(w, s, CURSOR_CHAR, iParam);
		setCursorFrom(w, s, CURSOR_BYTE, pos);
		w.write(Instruction.END);
		get(w, pos);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// Given a UTF-8 lead byte in bLocal, sets stepLocal to its sequence width (1-4).
	// A byte with high two bits 10 (a stray continuation) is treated as width 1 so the
	// walk still advances.
	private static void emitUtf8Width(WasmWriter w, int bLocal, int stepLocal) {
		get(w, bLocal);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF);
		w.write(Type.I32);
		i32(w, 1);
		w.write(Instruction.ELSE);
		get(w, bLocal);
		i32(w, 0xE0);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF);
		w.write(Type.I32);
		i32(w, 2);
		w.write(Instruction.ELSE);
		get(w, bLocal);
		i32(w, 0xF0);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF);
		w.write(Type.I32);
		i32(w, 3);
		w.write(Instruction.ELSE);
		i32(w, 4);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		set(w, stepLocal);
	}

	/**
	 * Builds {@code _str_char_at} (FUNC_STR_CHAR_AT): given a UTF-8 encoded string
	 * {@code str} and a character index {@code i}, returns the code point of the
	 * {@code i}-th character. Delegates the walk to {@code _str_char_byte_offset}, then
	 * decodes the 1-4 byte UTF-8 sequence starting at the returned byte position. Every
	 * {@code (char s i)} / {@code (schar s i)} lowering reads through this; the caller
	 * boxes the returned i32 as a {@code TYPE_CHAR} struct. In EH mode the caller has
	 * checked {@code i} against the string's character count ({@code _str_char_ref},
	 * {@code _idx_ref}, {@code _idx_bound}), so a request at or past the end only answers
	 * 0; outside EH mode a negative or past-the-end index traps instead (the byte walk
	 * would clamp a negative one to the first character). {@code
	 * _str_char_byte_offset} keeps its len - 1 answer for {@code subseq}'s end-of-range
	 * bound.
	 * @param ehMode whether the module is in EH mode
	 * @return the function body (signature {@code ((ref null eq), i32) -> i32},
	 * TYPE_STR_TO_MEM)
	 */
	static byte[] buildStrCharAtBody(boolean ehMode) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0, i = 1. locals: arr = 2 ($str_bytes);
		// len = 3, pos = 4, b0 = 5, b1 = 6, b2 = 7, b3 = 8 (i32).
		w.write(2);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(6);
		w.write(Type.I32);
		int str = 0, iParam = 1, arr = 2, len = 3, pos = 4, b0 = 5, b1 = 6, b2 = 7, b3 = 8;
		if (!ehMode) {
			// A negative index is out of range (the walk would clamp it to 0).
			get(w, iParam);
			i32(w, 0);
			w.write(Instruction.I32_LT_S);
			w.write(Instruction.IF, 0x40);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
		}
		// pos = _str_char_byte_offset(str, i)
		get(w, str);
		get(w, iParam);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET);
		set(w, pos);
		setStrArray(w, str, arr);
		get(w, arr);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		set(w, len);
		// If pos >= len - 1, the index is at or past the character count.
		get(w, pos);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		if (ehMode) {
			i32(w, 0);
			w.write(Instruction.RETURN);
		}
		else {
			w.write(Instruction.UNREACHABLE);
		}
		w.write(Instruction.END);
		// b0 = arr[pos]
		arrGetLocal(w, arr, pos);
		set(w, b0);
		// if (b0 < 0x80) return b0
		get(w, b0);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, b0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// else if (b0 < 0xE0) return ((b0 & 0x1F) << 6) | (b1 & 0x3F)
		get(w, b0);
		i32(w, 0xE0);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, arr);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b1);
		get(w, b0);
		i32(w, 0x1F);
		w.write(Instruction.I32_AND);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		get(w, b1);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// else if (b0 < 0xF0) 3-byte sequence
		get(w, b0);
		i32(w, 0xF0);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, arr);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b1);
		get(w, arr);
		get(w, pos);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b2);
		get(w, b0);
		i32(w, 0x0F);
		w.write(Instruction.I32_AND);
		i32(w, 12);
		w.write(Instruction.I32_SHL);
		get(w, b1);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		get(w, b2);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// else 4-byte sequence
		get(w, arr);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b1);
		get(w, arr);
		get(w, pos);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b2);
		get(w, arr);
		get(w, pos);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b3);
		get(w, b0);
		i32(w, 0x07);
		w.write(Instruction.I32_AND);
		i32(w, 18);
		w.write(Instruction.I32_SHL);
		get(w, b1);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 12);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		get(w, b2);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		get(w, b3);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _str_search} (FUNC_STR_SEARCH), the {@code %string-search} primitive:
	 * the leftmost occurrence of the characters {@code [start1, end1)} of {@code seq1} in
	 * {@code [start2, end2)} of {@code seq2} as a character index, -1 when there is none,
	 * and nil when an operand is no string. The caller checked the bounds; a nil end is
	 * the string's end. Nothing is allocated, where {@code search}'s element loop boxes
	 * two characters per position ({@code .kb/string-search-runtime.md}).
	 *
	 * <p>
	 * Two immutable strings compare as bytes. UTF-8 encodes a code point one way and no
	 * lead byte is a continuation byte, so a byte match that starts on a needle's lead
	 * byte is a character match and needs no decoding; the match's character index is
	 * counted only once there is one. A mutable character vector on either side compares
	 * code points through {@code _str_char_ref}: rendering it would make a bounded search
	 * cost the whole vector ({@code .kb/string-index-cost.md}).
	 * @return the function body (signature {@code TYPE_CALLABLE_BASE + 5})
	 */
	static byte[] buildStrSearchBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		int seq1 = 0, seq2 = 1, start1 = 2, end1 = 3, start2 = 4, end2 = 5;
		// locals: needle = 6, hay = 7 ($str_bytes); from1 = 8, from2 = 9, last = 10,
		// width = 11, pos = 12, k = 13, first = 14 (i32).
		int needle = 6, hay = 7, from1 = 8, from2 = 9, last = 10, width = 11, pos = 12, k = 13, first = 14;
		// single = 15: whether the haystack's count is its bytes, a character a byte
		int single = 15;
		w.write(2);
		w.write(2);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(8);
		w.write(Type.I32);
		WasmStringpCompiler.emitStringpI32(w, seq1);
		WasmStringpCompiler.emitStringpI32(w, seq2);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, seq1);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		get(w, seq2);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		setStrArray(w, seq1, needle);
		setStrArray(w, seq2, hay);
		// A haystack counted at its bytes holds a character a byte: an index is its
		// byte less the opening quote, at either bound and for the answer, with no
		// call and no second walk (a Starlark `find` was four calls and two walks).
		get(w, seq2);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(CHAR_COUNT);
		get(w, hay);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_EQ);
		set(w, single);
		// The needle from its first character, as nearly every search asks: byte 1.
		get(w, start1);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.IF, Type.I32.code());
		emitByteOffset(w, seq1, start1);
		w.write(Instruction.ELSE);
		i32(w, 1);
		w.write(Instruction.END);
		set(w, from1);
		emitByteOffsetOrSingle(w, seq2, start2, single);
		set(w, from2);
		// width = (end1's byte) - from1; last = (end2's byte) - width
		emitEndByteOffset(w, seq1, end1, needle, -1);
		get(w, from1);
		w.write(Instruction.I32_SUB);
		set(w, width);
		emitEndByteOffset(w, seq2, end2, hay, single);
		get(w, width);
		w.write(Instruction.I32_SUB);
		set(w, last);
		// An empty needle matches where the range starts.
		get(w, width);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, start2);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		arrGetLocal(w, needle, from1);
		set(w, first);
		get(w, from2);
		set(w, pos);
		w.write(Instruction.BLOCK, 0x40);
		get(w, pos);
		get(w, last);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.LOOP, 0x40);
		arrGetLocal(w, hay, pos);
		get(w, first);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		emitByteMatch(w, needle, hay, from1, pos, width, k, start2, from2, single);
		w.write(Instruction.END);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(pos);
		get(w, last);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		w.write(Instruction.ELSE);
		emitCharacterSearch(w, seq1, seq2, start1, end1, start2, end2, from1, from2, last, width, pos, k);
		w.write(Instruction.END);
		i32(w, -1);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _str_code} (FUNC_STR_CODE), the {@code %string-code} primitive: the
	 * code of character {@code index} of a {@code TYPE_STRING}, -1 when the index is
	 * outside it. An index below the string's cursor in a single-byte prefix
	 * ({@link #buildStrCharByteOffsetBody}: always, in a single-byte string whose
	 * characters were counted) is the byte at {@code 1 + index}, read here; any other
	 * asks {@code _str_char_count} and {@code _str_char_at}. A mutable character vector
	 * is rendered first, where the module can hold one: the primitive is for strings
	 * nothing writes, and this keeps one that reached it right. No operand type is
	 * checked: an index that is no fixnum is outside every string, a string that is no
	 * string fails its cast.
	 * @param charvecPossible whether a character vector can reach it
	 * @return the function body (signature {@code TYPE_CALLABLE_BASE + 1})
	 */
	static byte[] buildStrCodeBody(boolean charvecPossible) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: string = 0, index = 1. locals: s = 2 (TYPE_STRING); i = 3, ci = 4
		// (i32).
		int string = 0, index = 1, s = 2, i = 3, ci = 4;
		w.write(2);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STRING);
		w.write(2);
		w.write(Type.I32);
		w.write(Instruction.BLOCK, 0x40);
		get(w, index);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		get(w, index);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		set(w, i);
		WasmEmitHelper.emitCharvecToStrLocal(w, string, charvecPossible);
		castStringLocal(w, string, s);
		// index <u ci and cb == ci + 1: a character of the single-byte prefix
		get(w, i);
		getCursor(w, s, CURSOR_CHAR);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ci);
		w.write(Instruction.I32_LT_U);
		getCursor(w, s, CURSOR_BYTE);
		get(w, ci);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		getCursor(w, s, 2);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, i);
		get(w, s);
		WasmEmitHelper.emitStrCharCountCall(w);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 0);
		get(w, s);
		get(w, i);
		WasmEmitHelper.emitStrCharAtCall(w);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block
		i32(w, -1);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Emits the hash of a {@code TYPE_STRING} as {@code _hash} answers it in a module
	 * that asks {@code %string-hash}: the number {@code String.hashCode()} specifies, the
	 * sum {@code h = h * 31 + unit} over the UTF-16 units, left on the stack and, given a
	 * local for it, kept in the string ({@link WasmLispCompiler#STRING_HASH_FIELD}).
	 *
	 * <p>
	 * One pass over the quote-framed UTF-8, sized before it is fast. {@code point} is the
	 * character being read, its lead byte sign-extended, so a continuation byte is
	 * {@code point << 6 | b & 63} and what the lead byte says of the length is the ones
	 * at the top, {@code clz(~point)} of them -- none for an ASCII character. It is added
	 * when the byte after it comes: the closing quote is never added, and the walk begins
	 * behind the opening one. A character outside the BMP is its two surrogates,
	 * {@code 55232 + (point >> 10)} and {@code 56320 + (point & 1023)}, in one step:
	 * {@code h * 31 * 31 + point - 993 * (point >> 10) + 1768512}.
	 *
	 * <p>
	 * A symbol has no quotes: its hash is that of its name from the second byte on, the
	 * last one added behind the walk, where a string adds 0. Any number does for a
	 * symbol, as long as its name decides it.
	 * @param w the writer of the function's body
	 * @param value the local of the string
	 * @param string a {@code TYPE_STRING} local, or -1 where the string keeps nothing
	 * @param bytes a {@code $str_bytes} local
	 * @param first the first of four i32 locals, all 0 here
	 * @param symbols whether the value can be a symbol
	 */
	static void emitStringHash(WasmWriter w, int value, int string, int bytes, int first, boolean symbols) {
		int h = first, i = first + 1, point = first + 2, b = first + 3;
		boolean kept = string >= 0;
		if (kept) {
			castStringLocal(w, value, string);
			getCursor(w, string, WasmLispCompiler.STRING_HASH_FIELD);
			tee(w, h);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			getCursor(w, string, 2);
			w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			w.writeHeapType(WasmLispCompiler.TYPE_STR_BYTES);
		}
		else {
			get(w, value);
			WasmEmitHelper.emitStrBytesArray(w);
		}
		set(w, bytes);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		tee(w, i);
		get(w, bytes);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, bytes);
		get(w, i);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_S);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		tee(w, b);
		i32(w, -64);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x40);
		// a continuation byte: point = point << 6 | b & 63
		get(w, point);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		get(w, b);
		i32(w, 63);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		set(w, point);
		w.write(Instruction.ELSE);
		// point &= -1 >>> clz(~point)
		get(w, point);
		i32(w, -1);
		get(w, point);
		i32(w, -1);
		w.write(Instruction.I32_XOR);
		w.write(Instruction.I32_CLZ);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.I32_AND);
		tee(w, point);
		i32(w, 16);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.IF, 0x40);
		// h *= 31; point += 1768512 - 993 * (point >> 10)
		get(w, h);
		i32(w, 31);
		w.write(Instruction.I32_MUL);
		set(w, h);
		get(w, point);
		get(w, point);
		i32(w, 10);
		w.write(Instruction.I32_SHR_U);
		i32(w, 993);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_SUB);
		i32(w, 1768512);
		w.write(Instruction.I32_ADD);
		set(w, point);
		w.write(Instruction.END);
		// h = h * 31 + point; point = b
		get(w, h);
		i32(w, 31);
		w.write(Instruction.I32_MUL);
		get(w, point);
		w.write(Instruction.I32_ADD);
		set(w, h);
		get(w, b);
		set(w, point);
		w.write(Instruction.END);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END); // if
		w.write(Instruction.END); // loop
		if (symbols) {
			get(w, h);
			get(w, point);
			w.write(Instruction.I32_ADD);
			i32(w, '"');
			w.write(Instruction.I32_SUB);
			set(w, h);
		}
		if (kept) {
			setCursorFrom(w, string, WasmLispCompiler.STRING_HASH_FIELD, h);
			w.write(Instruction.END);
		}
		get(w, h);
	}

	/**
	 * Builds {@code _str_order} (FUNC_STR_ORDER), the {@code %string-order} primitive:
	 * two quote-framed {@code TYPE_STRING}s ordered by code point -- 0 when equal,
	 * {@code -(k + 1)} when the first comes first, {@code k + 1} when the second does,
	 * {@code k} the character index where they differ -- and nil for anything else (a
	 * mutable character vector), whose caller then loops. UTF-8's byte order is code
	 * point order, so the bytes are compared as they stand; {@code k} counts the lead
	 * bytes passed, less one when the bytes that differ continue a character. Nothing is
	 * allocated. The walk reads the two bytes of a place and nothing else -- it stops at
	 * the shorter string's end and ORs what it passes -- and {@code k} is taken behind
	 * it: the bytes passed when none of them had its high bit, else a count of the lead
	 * bytes among them ({@code sorted} of strings asks for the sign alone, 26 ns a pair
	 * of six characters before).
	 * @return the function body (signature {@code TYPE_CALLABLE_BASE + 1})
	 */
	static byte[] buildStrOrderBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		int a = 0, b = 1, x = 2, y = 3, endX = 4, endY = 5, i = 6, k = 7, cx = 8, cy = 9, n = 10, seen = 11, j = 12;
		w.write(2);
		w.write(2);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(9);
		w.write(Type.I32);
		get(w, a);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		get(w, b);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		setStrArray(w, a, x);
		setStrArray(w, b, y);
		w.write(Instruction.ELSE);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		for (int[] pair : new int[][] { { x, endX }, { y, endY } }) {
			get(w, pair[0]);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
			set(w, pair[1]);
		}
		// a symbol's name is an unframed TYPE_STRING, which may even be empty
		get(w, endX);
		get(w, endY);
		w.write(Instruction.I32_OR);
		i32(w, 0);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		i32(w, 0);
		set(w, i);
		arrGetLocal(w, x, i);
		i32(w, 34);
		w.write(Instruction.I32_NE);
		arrGetLocal(w, y, i);
		i32(w, 34);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		i32(w, 1);
		set(w, i);
		// n = the shorter string's end
		get(w, endX);
		get(w, endY);
		get(w, endX);
		get(w, endY);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		set(w, n);
		w.write(Instruction.BLOCK, 0x40); // $differ
		w.write(Instruction.BLOCK, 0x40); // $ended
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, x, i);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(cx);
		arrGetLocal(w, y, i);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(cy);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 2);
		get(w, seen);
		get(w, cx);
		w.write(Instruction.I32_OR);
		set(w, seen);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // $ended
		// the shorter one has ended: 0 when both have, else the shorter comes first
		get(w, endX);
		get(w, endY);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitLeadBytesPassed(w, x, i, seen, j, k);
		i32(w, -1);
		get(w, k);
		w.write(Instruction.I32_SUB);
		get(w, k);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, endX);
		get(w, endY);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // $differ
		emitLeadBytesPassed(w, x, i, seen, j, k);
		// the bytes differ at i: k -= cx continues a character
		get(w, k);
		get(w, cx);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, k);
		// (cx < cy) ? -k : k
		i32(w, 0);
		get(w, k);
		w.write(Instruction.I32_SUB);
		get(w, k);
		get(w, cx);
		get(w, cy);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// k = the characters that start among the bytes 1 .. i - 1 of the array in x: all of
	// them when no byte passed had its high bit (seen, their OR), else the lead bytes.
	private static void emitLeadBytesPassed(WasmWriter w, int x, int i, int seen, int j, int k) {
		get(w, seen);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, k);
		w.write(Instruction.ELSE);
		i32(w, 0);
		set(w, k);
		i32(w, 1);
		set(w, j);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, j);
		get(w, i);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, k);
		arrGetLocal(w, x, j);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_ADD);
		set(w, k);
		get(w, j);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, j);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	// Pushes the byte offset of the character the fixnum in indexLocal names.
	private static void emitByteOffset(WasmWriter w, int strLocal, int indexLocal) {
		get(w, strLocal);
		get(w, indexLocal);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET);
	}

	// Pushes the byte offset of the character the fixnum in indexLocal names: the index
	// and one where the i32 local `single` says the string holds a character a byte.
	private static void emitByteOffsetOrSingle(WasmWriter w, int strLocal, int indexLocal, int single) {
		get(w, single);
		w.write(Instruction.IF, Type.I32.code());
		get(w, indexLocal);
		WasmEmitHelper.castI31GetS(w);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.ELSE);
		emitByteOffset(w, strLocal, indexLocal);
		w.write(Instruction.END);
	}

	// Pushes the byte offset of an end bound: the closing quote's when it is nil. With a
	// `single` local (-1 for none) a bound of a string of one-byte characters is read
	// off it (emitByteOffsetOrSingle).
	private static void emitEndByteOffset(WasmWriter w, int strLocal, int endLocal, int arrLocal, int single) {
		get(w, endLocal);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, Type.I32.code());
		get(w, arrLocal);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.ELSE);
		if (single < 0) {
			emitByteOffset(w, strLocal, endLocal);
		}
		else {
			emitByteOffsetOrSingle(w, strLocal, endLocal, single);
		}
		w.write(Instruction.END);
	}

	// At a position whose first byte matched: compares the rest and, on a match, returns
	// the position as a character index -- start2 plus the lead bytes before it, counted
	// in k, which the comparison is done with by then.
	private static void emitByteMatch(WasmWriter w, int needle, int hay, int from1, int pos, int width, int k,
			int start2, int from2, int single) {
		i32(w, 1);
		set(w, k);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, k);
		get(w, width);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x40);
		get(w, needle);
		get(w, from1);
		get(w, k);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, hay);
		get(w, pos);
		get(w, k);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 2);
		get(w, k);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, k);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END); // loop
		// a character a byte: the position less the opening quote
		get(w, single);
		w.write(Instruction.IF, 0x40);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// k = start2; while (from2 < pos) k += hay[from2++] is a lead byte
		get(w, start2);
		WasmEmitHelper.castI31GetS(w);
		set(w, k);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, from2);
		get(w, pos);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, k);
		arrGetLocal(w, hay, from2);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_ADD);
		set(w, k);
		get(w, from2);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, from2);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		get(w, k);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block: not a match
	}

	// The character-vector arm: code points through _str_char_ref, returning the match
	// and falling out when there is none.
	private static void emitCharacterSearch(WasmWriter w, int seq1, int seq2, int start1, int end1, int start2,
			int end2, int from1, int from2, int last, int width, int pos, int k) {
		get(w, start1);
		WasmEmitHelper.castI31GetS(w);
		set(w, from1);
		get(w, start2);
		WasmEmitHelper.castI31GetS(w);
		set(w, from2);
		// width = (end1 or the length) - from1; last = (end2 or the length) - width
		emitEndIndex(w, seq1, end1);
		get(w, from1);
		w.write(Instruction.I32_SUB);
		set(w, width);
		emitEndIndex(w, seq2, end2);
		get(w, width);
		w.write(Instruction.I32_SUB);
		set(w, last);
		get(w, from2);
		set(w, pos);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, pos);
		get(w, last);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.BR_IF, 1);
		i32(w, 0);
		set(w, k);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, k);
		get(w, width);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		get(w, pos);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitCodePoint(w, seq1, from1, k);
		emitCodePoint(w, seq2, pos, k);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 1);
		get(w, k);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, k);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, pos);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
	}

	// Pushes an end bound as an index: the length when it is nil.
	private static void emitEndIndex(WasmWriter w, int seqLocal, int endLocal) {
		get(w, endLocal);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, Type.I32.code());
		get(w, seqLocal);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.ELSE);
		get(w, endLocal);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.END);
	}

	// Pushes the code point of character (base + k) of the string in strLocal.
	private static void emitCodePoint(WasmWriter w, int strLocal, int baseLocal, int k) {
		get(w, strLocal);
		get(w, baseLocal);
		get(w, k);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_REF);
	}

	/**
	 * Builds {@code _str_char_ref} (FUNC_STR_CHAR_REF): the code point of character
	 * {@code i} of a string in EITHER representation, with the subscript boxed and
	 * range-checked against the CAPACITY (a mutable character vector, string views
	 * included: the fill pointer only limits the sequence view) or the character count
	 * (an immutable string). A mutable character vector reads its ELEMENT through
	 * {@code _arr_get}'s displacement walk -- an O(1) read that never renders the vector
	 * into a fresh string ({@code .kb/string-index-cost.md}); anything else decodes
	 * through {@code _str_char_at}, the string a string in string form holds included,
	 * read as the immutable string it is. Both arms check the subscript through the
	 * shared {@code _idx_in} under the operator register the caller set (an out-of-range
	 * one is the operator's {@code type-error} naming {@code (INTEGER 0 (capacity))} in
	 * EH mode, a trap outside it), which also clears the register on success, so a caller
	 * needs no clear of its own. In EH mode anything else that is no string is the
	 * {@code STRING} type-error of the operator the call site put in the register
	 * ({@code CHAR}/{@code SCHAR}); outside it the cast traps as before.
	 *
	 * <p>
	 * At the speed levels a character that can be read where it stands is answered ahead
	 * of all that, by no call ({@link #emitCharacterInPlace}); and there it is this
	 * function that asks for the subscript to be an integer, behind that read and ahead
	 * of the string, where at the size level the site asks.
	 * @param ehMode whether the module is in EH mode
	 * @param operatorGlobal the operator register in EH mode, else -1
	 * @param speed whether the module is compiled at a speed level
	 * @return the function body (signature {@code ((ref null eq), (ref null eq)) -> i32},
	 * TYPE_RAT_CMP)
	 */
	static byte[] buildStrCharRefBody(boolean ehMode, int operatorGlobal, boolean speed) {
		// params: v = 0 (eqref), i = 1 (boxed eqref).
		Asm a = new Asm(2);
		WasmWriter w = a.w;
		if (speed) {
			emitCharacterInPlace(a, 0, 1, operatorGlobal);
			if (operatorGlobal >= 0) {
				// a subscript that is no integer, ahead of a value that is no string
				a.get(1).op(Instruction.GET_GLOBAL);
				w.writeUnsignedLeb128(operatorGlobal);
				a.i31().call(WasmLispCompiler.FUNC_IDX_CHK).op(Instruction.DROP);
			}
		}
		int header = a.local(Kind.EQ);
		// A mutable character vector (the shape _charvec_p recognizes, string views
		// included): bound = its capacity (dims buckets' one dimension), the subscript
		// checked against it by _idx_in, then its element read --
		// _arr_get(header, idx), its boxed CHARACTER unboxed. A string in string form is
		// none to read so: the string in its data slot is read by the arm below, as any
		// immutable string is, its capacity that string's character count.
		w.write(Instruction.BLOCK, 0x40);
		get(w, 0);
		WasmEmitHelper.emitCharvecPCall(w);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		set(w, header);
		emitConsField(w, header, 1);
		castConsField(w, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.BR_IF, 0);
		get(w, header);
		get(w, 1);
		emitConsField(w, header, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_IDX_IN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ARR_GET);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block
		if (ehMode) {
			// The charvec arm already answered a charvec: an immutable string is a
			// quote-framed TYPE_STRING (a symbol's name shares the struct unframed).
			WasmStringpCompiler.emitImmutableStringpI32(w, 0);
			w.write(Instruction.I32_EQZ);
			w.write(Instruction.IF, 0x40);
			get(w, 0);
			WasmOperandTypes.emitLanding(w, am.ik.rontolisp.compiler.OperandTypes.Kind.STRING);
			w.write(Instruction.END); // if
			// immutable string: _idx_in checks the subscript against its character count
			// (and clears the operator register); _str_char_at decodes it.
			get(w, 0);
			get(w, 1);
			get(w, 0);
			WasmEmitHelper.emitStrCharCountCall(w);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_IDX_IN);
			WasmEmitHelper.emitStrCharAtCall(w);
		}
		else {
			// Outside EH mode _str_char_at traps on an out-of-range index itself, so
			// the character count (and _str_char_count with it) is not needed here.
			get(w, 0);
			get(w, 1);
			WasmEmitHelper.castI31GetS(w);
			WasmEmitHelper.emitStrCharAtCall(w);
		}
		return a.finish();
	}

	/**
	 * Answers character {@code i} of {@code v} where it stands, and falls through with
	 * nothing changed where it does not: the element of a character vector with storage
	 * of its own, or the byte of a string -- an immutable one, or the one a string in
	 * string form holds -- whose characters up to the cursor are a byte each, which all
	 * of them are once such a string was counted ({@link #buildStrCodeBody}). No call is
	 * made: what a read cost was the calls -- the walk asking whether the value is a
	 * string, the bound's, the decoder's, its cursor's -- and not the read
	 * ({@code .kb/string-index-cost.md}).
	 * @param a the body
	 * @param v the local holding the value
	 * @param i the local holding the boxed subscript
	 * @param operatorGlobal the operator register, cleared on success, or -1
	 */
	private static void emitCharacterInPlace(Asm a, int v, int i, int operatorGlobal) {
		int cellType = WasmLispCompiler.TYPE_CELL;
		int cons = WasmLispCompiler.TYPE_CONS;
		int buckets = WasmLispCompiler.TYPE_HASH_BUCKETS;
		int string = WasmLispCompiler.TYPE_STRING;
		int k = a.local(Kind.I32);
		int cell = a.local(Kind.CELL);
		int storage = a.local(Kind.ARR);
		int header = a.local(Kind.CONS);
		int text = a.local(Kind.STRING);
		int bytes = a.local(Kind.BYTES);
		int counted = a.local(Kind.I32);
		a.block("general");
		a.blockEq("other");
		a.get(i).brOnCastFail("other", Type.I31).i31Get().set(k);
		a.blockEq("string");
		a.get(v).brOnCastFail("string", cellType).tee(cell);
		a.structGet(cellType, WasmLispCompiler.CELL_STORAGE_FIELD).tee(storage).isNull().ifVoid();
		// no storage of its own: an array's data slot, a string in string form
		a.get(cell).structGet(cellType, 0).brOnCastFail("other", cons).tee(header);
		a.structGet(cons, 0).brOnCastFail("other", buckets).op(Instruction.DROP);
		a.get(header).structGet(cons, 1).refCast(cons).structGet(cons, 1).br("string");
		a.end();
		a.get(cell).structGet(cellType, WasmLispCompiler.CELL_META_FIELD);
		emitIsCharacterMarker(a).op(Instruction.I32_EQZ).brIf("general");
		a.get(k).get(storage).arrayLen().op(Instruction.I32_GE_U).brIf("general");
		emitClearOperator(a, operatorGlobal);
		a.get(storage).get(k).arrayGet(buckets).refCast(WasmLispCompiler.TYPE_CHAR);
		a.structGet(WasmLispCompiler.TYPE_CHAR, 0).ret();
		a.end();
		a.brOnCastFail("other", string).tee(text).structGet(string, 2).refCast(WasmLispCompiler.TYPE_STR_BYTES);
		// framed: a symbol's name is no string
		a.tee(bytes).i32(0).arrayGetU(WasmLispCompiler.TYPE_STR_BYTES).i32('"').op(Instruction.I32_NE).brIf("general");
		a.get(k).get(text).structGet(string, CURSOR_CHAR).tee(counted).op(Instruction.I32_GE_U).brIf("general");
		a.get(text).structGet(string, CURSOR_BYTE).get(counted).i32(1).op(Instruction.I32_ADD);
		a.op(Instruction.I32_NE).brIf("general");
		emitClearOperator(a, operatorGlobal);
		a.get(bytes).get(k).i32(1).op(Instruction.I32_ADD).arrayGetU(WasmLispCompiler.TYPE_STR_BYTES).ret();
		a.end().op(Instruction.DROP).end();
	}

	/**
	 * Answers element {@code i} of {@code v} where that is a string -- an immutable one,
	 * or the one a string in string form holds -- and {@code i} in its bound, and falls
	 * through with nothing changed where not: the byte where it stands, as
	 * {@link #emitCharacterInPlace} reads it, or through the string's cursor. In a module
	 * that reports no bound the read traps past it by itself.
	 * @param a the body
	 * @param v the local holding the value
	 * @param i the local holding the boxed subscript
	 * @param operatorGlobal the operator register, cleared on success, or -1
	 */
	static void emitStringElement(Asm a, int v, int i, int operatorGlobal) {
		int cons = WasmLispCompiler.TYPE_CONS;
		int string = WasmLispCompiler.TYPE_STRING;
		int octets = WasmLispCompiler.TYPE_STR_BYTES;
		int k = a.local(Kind.I32);
		int header = a.local(Kind.CONS);
		int text = a.local(Kind.STRING);
		int bytes = a.local(Kind.BYTES);
		int counted = a.local(Kind.I32);
		a.block("general").blockEq("other");
		a.get(i).brOnCastFail("other", Type.I31).i31Get().set(k);
		a.blockEq("string");
		a.get(v).brOnCastFail("string", WasmLispCompiler.TYPE_CELL).structGet(WasmLispCompiler.TYPE_CELL, 0);
		a.brOnCastFail("other", cons).tee(header).structGet(cons, 0);
		a.brOnCastFail("other", WasmLispCompiler.TYPE_HASH_BUCKETS).op(Instruction.DROP);
		a.get(header).structGet(cons, 1).refCast(cons).structGet(cons, 1);
		a.end();
		a.brOnCastFail("other", string).tee(text).structGet(string, 2).refCast(octets);
		// framed: a symbol's name is no string
		a.tee(bytes).i32(0).arrayGetU(octets).i32('"').op(Instruction.I32_NE).brIf("general");
		a.get(k).get(text).structGet(string, CURSOR_CHAR).tee(counted).op(Instruction.I32_LT_U);
		a.get(text).structGet(string, CURSOR_BYTE).get(counted).i32(1).op(Instruction.I32_ADD);
		a.op(Instruction.I32_EQ).op(Instruction.I32_AND).ifI32();
		a.get(bytes).get(k).i32(1).op(Instruction.I32_ADD).arrayGetU(octets);
		a.elseArm();
		if (operatorGlobal >= 0) {
			a.get(k).get(text).call(WasmLispCompiler.FUNC_STR_CHAR_COUNT).op(Instruction.I32_GE_U).brIf("general");
		}
		a.get(text).get(k);
		WasmEmitHelper.emitStrCharAtCall(a.w);
		a.end();
		emitClearOperator(a, operatorGlobal);
		a.structNew(WasmLispCompiler.TYPE_CHAR).ret();
		a.end().op(Instruction.DROP).end();
	}

	private static void emitClearOperator(Asm a, int operatorGlobal) {
		if (operatorGlobal >= 0) {
			a.i32(0).op(Instruction.SET_GLOBAL);
			a.w.writeUnsignedLeb128(operatorGlobal);
		}
	}

	/**
	 * Builds {@code _str_to_cv} (FUNC_STR_TO_CV): a fresh mutable string holding the
	 * characters of a {@code TYPE_STRING}, in STRING FORM -- the cell
	 * {@link WasmArrayRuntimeBuilder#emitNewStringFormCell} makes around the string
	 * itself, no element made. What a producer's result costs is then its cell, whatever
	 * its length, and a whole-string consumer reads the string back
	 * ({@link #buildCharvecToStrBody}); the first store pays for the character vector
	 * ({@link WasmArrayRuntimeBuilder#buildArrSetBody}).
	 * @param identityHash which objects carry the identity-hash slot
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * TYPE_CALLABLE_BASE + 0)
	 */
	static byte[] buildStrToCvBody(IdentitySlots identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: str = 0. No locals.
		w.write(0);
		WasmArrayRuntimeBuilder.emitNewStringFormCell(w, 0, identityHash, false);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _subseq_str} (FUNC_SUBSEQ_STR): the string/list {@code subseq} lane
	 * answering a MUTABLE string for a string input in either representation (a
	 * {@code copy-seq}/{@code subseq} result has a writable identity, like the
	 * interpreter's and SBCL's). A character-vector input copies elements
	 * {@code [start, end)} directly through {@code _arr_get} -- never rendering the
	 * source, so chained slicing stays linear; an immutable string, or the one a source
	 * in string form holds, runs the byte-level {@code _subseq}, and a string result is
	 * wrapped by {@code _str_to_cv} (string form: no element made, whatever the slice's
	 * length) while a list result passes through unchanged. The character-vector arm
	 * checks {@code 0 <= start <= end <= (length seq)} first, with {@code _subseq}'s
	 * string report ({@link #buildSubseqBody}).
	 * @param ehMode whether the module is in EH mode
	 * @param boundsForLength {@code " for string of length "}, non-null exactly when
	 * {@code ehMode}
	 * @return the function body (signature
	 * {@code ((ref null eq), (ref null eq), (ref null eq)) -> (ref null eq)},
	 * TYPE_CALLABLE_BASE + 2)
	 */
	static byte[] buildSubseqStrBody(boolean ehMode,
			WasmLispCompiler.StringTable.@Nullable StringEntry boundsForLength) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: seq = 0, start = 1, end = 2 (eqref).
		// locals: st = 3, n = 4, i = 5, len = 6, realEnd = 7 (i32); buckets = 8,
		// scratch = 9 (eqref).
		w.write(2);
		w.write(5);
		w.write(Type.I32);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		int seq = 0, start = 1, end = 2, st = 3, n = 4, i = 5, len = 6, realEnd = 7, buckets = 8, scratch = 9;
		w.write(Instruction.BLOCK, 0x40);
		get(w, seq);
		WasmEmitHelper.emitCharvecPCall(w);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		// scratch = the source header. A source in string form is sliced as the string
		// in its data slot, by the byte-level arm below: no element of it is made to be
		// copied.
		get(w, seq);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		set(w, scratch);
		emitConsField(w, scratch, 1);
		castConsField(w, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(buckets);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		get(w, buckets);
		set(w, seq);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// st = start's index; len = (length seq); realEnd = (end == nil ? len : end's
		// index) -- an index is -1 for a bound that is no fixnum
		// (WasmEmitHelper.emitBoundIndex)
		WasmEmitHelper.emitBoundIndex(w, start);
		set(w, st);
		get(w, seq);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
		WasmEmitHelper.castI31GetS(w);
		set(w, len);
		get(w, end);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, Type.I32);
		get(w, len);
		w.write(Instruction.ELSE);
		WasmEmitHelper.emitBoundIndex(w, end);
		w.write(Instruction.END);
		set(w, realEnd);
		emitSubseqBoundsCheck(w, ehMode, boundsForLength, st, realEnd, len);
		// n = realEnd - st
		get(w, realEnd);
		get(w, st);
		w.write(Instruction.I32_SUB);
		set(w, n);
		// buckets = new TYPE_HASH_BUCKETS[n]
		get(w, n);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		set(w, buckets);
		// for i in 0..n-1: buckets[i] = _arr_get(header, st + i)
		i32(w, 0);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, buckets);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, i);
		get(w, scratch);
		get(w, st);
		get(w, i);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ARR_GET);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		WasmArrayRuntimeBuilder.emitFreshCharVecCellFromBuckets(w, buckets);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // block
		// The immutable / list arm: byte-level _subseq, then a string result becomes a
		// mutable string in string form (_str_to_cv, whatever the slice's length); a
		// cons-chain result passes through. The test stays here, not behind a call that
		// answers its argument: what this function answers is then no TYPE_STRING to the
		// type-test fold, and a stringp of it keeps one arm.
		get(w, seq);
		get(w, start);
		get(w, end);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SUBSEQ);
		set(w, scratch);
		get(w, scratch);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		get(w, scratch);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_TO_CV);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, scratch);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _to_mut_str} (FUNC_TO_MUT_STR): the mutable-result wrap the flipped
	 * string producers finish with. A QUOTE-FRAMED {@code TYPE_STRING} -- an actual
	 * runtime string, always FRESH at those sites, never the shared literal itself -- is
	 * wrapped by {@code _str_to_cv} as a fresh mutable string in string form; anything
	 * else (a character vector already, {@code format t}'s nil, an eof value) passes
	 * through untouched. The frame test matters: a SYMBOL or keyword shares
	 * {@code TYPE_STRING} with bare bytes ({@code .kb/wasm-gc-strings.md}), and
	 * {@code read-line}'s eof-value or a symbol flowing out of a producer expression must
	 * not be laundered through the string conversion.
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * TYPE_CALLABLE_BASE + 0)
	 */
	static byte[] buildToMutStrBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: v = 0. locals: bytes = 1 (ref null $str_bytes).
		w.write(1);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		int v = 0, bytes = 1;
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		// bytes = v.data; a quote-framed payload (bytes[0] == '"') is a string, a bare
		// one is a symbol/keyword and passes through.
		get(w, v);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, bytes);
		get(w, bytes);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.IF, 0x40);
		get(w, bytes);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, 0x22);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		get(w, v);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_TO_CV);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // if framed
		w.write(Instruction.END); // if non-empty
		w.write(Instruction.END); // if string
		get(w, v);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// Pushes field (0 = car, 1 = cdr) of the TYPE_CONS held in the given local.
	private static void emitConsField(WasmWriter w, int local, int field) {
		get(w, local);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(field);
	}

	/**
	 * Builds {@code _string_upcase} (when {@code upcase} is true) or
	 * {@code _string_downcase} (param 0 = string).
	 * @param upcase whether to upcase (otherwise downcase)
	 * @return the function body
	 */
	static byte[] buildCaseConvertBody(boolean upcase) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// Locals 1..7: pos, end, start, cur, cp, step, k (i32); 8: inArr ($str_bytes).
		// cp doubles as the scratch the designator scan needs before the loop starts.
		declareI32AndStrArrayLocals(w, 7, 2);
		int pos = 1, end = 2, start = 3, cur = 4, cp = 5, step = 6, k = 7, inArr = 8, out = 9;
		setStrArray(w, 0, inArr);
		emitSingleByteCaseConvert(w, upcase, inArr, out, pos, end, start, cur, cp);
		emitStringContentRange(w, 0, pos, end);
		emitCaseFoldCore(w, inArr, pos, end, start, cur, cp, step, k, -1, upcase ? UPCASE : DOWNCASE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// The string in param 0, counted at its bytes -- a character a byte, so every one is
	// ASCII and only a letter of the other case changes: the bytes go from its array to
	// a new one, a letter moved by 32, and the answer keeps the count. Returns it; falls
	// through for any other string, which the code-point core folds through the linear
	// scratch (two byte loops and a call a character: 2.5% of a Starlark program of
	// `s.upper().lower()`). len, count, id and b are i32 locals.
	private static void emitSingleByteCaseConvert(WasmWriter w, boolean upcase, int inArr, int out, int pos, int len,
			int count, int id, int b) {
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(CHAR_COUNT);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(count);
		get(w, inArr);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(len);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.ELSE);
		get(w, len);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, out);
		// the quotes are bytes like the rest: neither is a letter
		i32(w, 0);
		set(w, pos);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, pos);
		get(w, len);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, out);
		get(w, pos);
		arrGetLocal(w, inArr, pos);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(b);
		// b +- 32 when b is a letter of the other case
		get(w, b);
		i32(w, upcase ? 'a' : 'A');
		w.write(Instruction.I32_SUB);
		i32(w, 26);
		w.write(Instruction.I32_LT_U);
		i32(w, 5);
		w.write(Instruction.I32_SHL);
		w.write(upcase ? Instruction.I32_SUB : Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, pos);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, pos);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitCountedRuntimeString(w, len, out, id, count);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/**
	 * Builds {@code _string_capitalize} (param 0 = string).
	 * @return the function body
	 */
	static byte[] buildCapitalizeBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// Locals 1..8: pos, end, start, cur, cp, step, k, atWordStart (i32); 9: inArr
		// ($str_bytes).
		declareI32AndStrArrayLocals(w, 8, 1);
		int pos = 1, end = 2, start = 3, cur = 4, cp = 5, step = 6, k = 7, ws = 8, inArr = 9;
		setStrArray(w, 0, inArr);
		emitStringContentRange(w, 0, pos, end);
		emitCaseFoldCore(w, inArr, pos, end, start, cur, cp, step, k, ws, CAPITALIZE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds {@code _subseq} (param 0 = sequence, param 1 = start, param 2 = end or nil).
	 * The sequence is either a string struct or a cons chain (nil = null); the runtime
	 * type is tested with {@code ref.test} to select the branch. For a string the content
	 * range is copied into a fresh quoted heap string; for a list the elements from
	 * {@code start} up to {@code end} are copied into a fresh cons chain. A nil
	 * {@code end} defaults to the sequence length.
	 * <p>
	 * The string branch checks {@code 0 <= start <= end <= (length seq)} before
	 * translating the character indices to byte offsets: in EH mode a violation throws
	 * the interpreter's exact
	 * {@code "SUBSEQ: invalid bounds S, E for string of length N"} type-error through
	 * {@code _subseq_bad} ({@link #buildSubseqBadBody}); outside EH mode it is a bare
	 * {@code unreachable}, like every other unchecked failure that backend takes (no tag
	 * exists to throw on, and citing the string/prin1 runtime would pin it into every
	 * module). The list branch refuses the same ranges with
	 * {@code " for list of length N"}, finding a short list during the copy walk itself
	 * and counting the whole list only on the way to the report, by {@code _seq_len}: a
	 * dotted list is its type-error.
	 * @param identityHash which objects carry the identity-hash slot
	 * @param ehMode whether the module is in EH mode
	 * @param boundsForLength {@code " for string of length "}, interned before this body
	 * is built (like {@code WasmOperandTypes.Texts}), non-null exactly when
	 * {@code ehMode}
	 * @return the function body
	 */
	static byte[] buildSubseqBody(IdentitySlots identityHash, boolean ehMode,
			WasmLispCompiler.StringTable.@Nullable StringEntry boundsForLength) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// ref locals 3..6: node, head, tail, newc.
		// i32 locals 7..14: pos, end, start, cur, b, startIdx, endIdx, ii.
		// i32 locals 15..16: charLen, actualEnd (the bounds check).
		// ref locals 17..18: strArr (the input string's $str_bytes, for the string
		// branch) and the bytes of the string it answers.
		w.write(3);
		w.write(4);
		w.writeRefType(true, Type.EQ);
		w.write(10);
		w.write(Type.I32);
		w.write(2);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		int node = 3, head = 4, tail = 5, newc = 6;
		int pos = 7, end = 8, start = 9, cur = 10, b = 11, startIdx = 12, endIdx = 13, ii = 14;
		int charLen = 15, actualEnd = 16;
		int strArr = 17;
		// startIdx = startArg's index; endIdx = (endArg nil) ? 0 : endArg's index, an
		// index being -1 for a bound that is no fixnum (WasmEmitHelper.emitBoundIndex).
		// The 0 is a placeholder: an omitted end is read from endArg's nil, never from
		// endIdx, since a caller can give any i31 -- a -1 sentinel read (subseq s 0 -1)
		// as the whole sequence.
		WasmEmitHelper.emitBoundIndex(w, 1);
		set(w, startIdx);
		get(w, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.write(Type.I32);
		i32(w, 0);
		w.write(Instruction.ELSE);
		WasmEmitHelper.emitBoundIndex(w, 2);
		w.write(Instruction.END);
		set(w, endIdx);
		// Dispatch: string struct vs list.
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		// --- String branch ---
		// strArr = string.data; pos/end are 0-based byte positions in that array.
		// The character indices in startIdx/endIdx are translated to byte offsets by
		// the UTF-8 walking helper _str_char_byte_offset so a subseq over a string
		// carrying non-ASCII characters preserves them.
		setStrArray(w, 0, strArr);
		// charLen = _seq_len(seq) unboxed; actualEnd = (endArg nil) ? charLen : endIdx
		get(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
		WasmEmitHelper.castI31GetS(w);
		set(w, charLen);
		get(w, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.write(Type.I32);
		get(w, charLen);
		w.write(Instruction.ELSE);
		get(w, endIdx);
		w.write(Instruction.END);
		set(w, actualEnd);
		// 0 <= startIdx <= actualEnd <= charLen, or a bounds error.
		emitSubseqBoundsCheck(w, ehMode, boundsForLength, startIdx, actualEnd, charLen);
		// pos = _str_char_byte_offset(str, startIdx)
		get(w, 0);
		get(w, startIdx);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET);
		set(w, pos);
		// end = (endArg nil) ? length - 1 : _str_char_byte_offset(str, endIdx)
		get(w, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.write(Type.I32);
		emitStrLen(w, 0);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.ELSE);
		get(w, 0);
		get(w, endIdx);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET);
		w.write(Instruction.END);
		set(w, end);
		// the characters copied are the bounds' difference
		get(w, actualEnd);
		get(w, startIdx);
		w.write(Instruction.I32_SUB);
		set(w, b);
		emitBuildCore(w, strArr, pos, end, b, start, cur, strArr + 1);
		w.write(Instruction.ELSE);
		// --- List branch ---
		emitSubseqList(w, node, head, tail, newc, startIdx, endIdx, ii, identityHash);
		emitListBoundsError(w, ehMode, boundsForLength, charLen);
		w.write(Instruction.END); // dispatch if
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// Returns a fresh cons chain of the elements of the list in param 0 from index
	// startIdx up to endIdx (or to the end when param 2, the end, is nil). A range the
	// list cannot supply -- a negative start, a start past a given end, a list that
	// runs out before start or before a given end, a walk to the end that meets a dotted
	// list's tail -- leaves the walk it already does and falls through to the refusal
	// behind it. A valid range pays the two tests in front of the walk and nothing per
	// cell.
	private static void emitSubseqList(WasmWriter w, int node, int head, int tail, int newc, int startIdx, int endIdx,
			int ii, IdentitySlots identityHash) {
		w.write(Instruction.BLOCK, 0x40); // refused
		// startIdx < 0 || (end given && startIdx > endIdx): refused
		get(w, startIdx);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, 0);
		emitEndGiven(w);
		w.write(Instruction.IF, 0x40);
		get(w, startIdx);
		get(w, endIdx);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.BR_IF, 1);
		w.write(Instruction.END);
		// node = seq
		get(w, 0);
		set(w, node);
		// Skip the first startIdx cells: ii = 0; while (ii < startIdx) { a non-cons node
		// is a list shorter than start; node = cdr }
		i32(w, 0);
		set(w, ii);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, ii);
		get(w, startIdx);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, node);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 2);
		emitCdr(w, node);
		set(w, node);
		get(w, ii);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, ii);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// head = null; tail = null; ii = startIdx
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		set(w, head);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		set(w, tail);
		get(w, startIdx);
		set(w, ii);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		// stop at a given endIdx, or without one at nil; another node that is no cons is
		// a list shorter than end, or a dotted one
		emitEndGiven(w);
		w.write(Instruction.IF, 0x40);
		get(w, ii);
		get(w, endIdx);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 2);
		w.write(Instruction.ELSE);
		get(w, node);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 2);
		w.write(Instruction.END);
		get(w, node);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 2);
		// newc = cons(car(node), nil)
		get(w, node);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		WasmEmitHelper.emitNewCons(w, identityHash);
		set(w, newc);
		// if (head is null) head = tail = newc; else tail.cdr = newc; tail = newc
		get(w, head);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		get(w, newc);
		set(w, head);
		get(w, newc);
		set(w, tail);
		w.write(Instruction.ELSE);
		get(w, tail);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		get(w, newc);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		get(w, newc);
		set(w, tail);
		w.write(Instruction.END);
		// node = cdr(node); ii++
		emitCdr(w, node);
		set(w, node);
		get(w, ii);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, ii);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, head);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // refused
	}

	// The refusal of a range the list in param 0 cannot supply. Its length, which the
	// report names, is _seq_len's: a dotted list is refused there, whatever its range.
	private static void emitListBoundsError(WasmWriter w, boolean ehMode,
			WasmLispCompiler.StringTable.@Nullable StringEntry boundsForLength, int len) {
		if (ehMode) {
			get(w, 0);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
			WasmEmitHelper.castI31GetS(w);
			set(w, len);
		}
		emitSubseqBoundsError(w, ehMode, boundsForLength, "list", len);
	}

	/**
	 * Builds {@code _ck_bounds(seq, start, end) -> nil} ({@code FUNC_CK_BOUNDS},
	 * {@code TYPE_CALLABLE_BASE + 2}), the body behind {@code %check-bounds}: a string or
	 * vector is measured by {@code _seq_len} and its range tested as {@code _subseq}
	 * tests one; a list is walked only as far as the larger bound, after a negative start
	 * or a start past a given end is refused, and counted whole only on the way to the
	 * report. A refusal is {@code subseq}'s -- {@code _subseq_bad} with the sequence's
	 * kind in EH mode, a bare {@code unreachable} outside it. The bounds are params 1 and
	 * 2 as given (the end nil for the length), which is what the report reads;
	 * {@code seq} is a sequence the caller has checked.
	 * @param ehMode whether the module is in EH mode
	 * @param boundsForLength {@code " for string of length "}, non-null exactly when
	 * {@code ehMode}
	 * @return the function body
	 */
	static byte[] buildCheckBoundsBody(boolean ehMode,
			WasmLispCompiler.StringTable.@Nullable StringEntry boundsForLength) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// ref local 3: node; i32 locals 4..7: startIdx, endIdx, len, walked.
		w.write(2);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(4);
		w.write(Type.I32);
		int node = 3, startIdx = 4, endIdx = 5, len = 6, walked = 7;
		WasmEmitHelper.emitBoundIndex(w, 1);
		set(w, startIdx);
		w.write(Instruction.BLOCK, 0x40); // done
		w.write(Instruction.BLOCK, 0x40); // list
		get(w, 0);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.BR_IF, 0);
		get(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.BR_IF, 0);
		// A string or a vector: len = _seq_len(seq); endIdx = (end nil) ? len : end's
		// index; 0 <= startIdx <= endIdx <= len, or the report of its kind.
		get(w, 0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SEQ_LEN);
		WasmEmitHelper.castI31GetS(w);
		set(w, len);
		get(w, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.write(Type.I32);
		get(w, len);
		w.write(Instruction.ELSE);
		WasmEmitHelper.emitBoundIndex(w, 2);
		w.write(Instruction.END);
		set(w, endIdx);
		get(w, startIdx);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		get(w, endIdx);
		get(w, len);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		get(w, startIdx);
		get(w, endIdx);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		if (ehMode) {
			WasmStringpCompiler.emitStringpI32(w, 0);
			w.write(Instruction.IF, 0x40);
			emitSubseqBoundsError(w, true, boundsForLength, "string", len);
			w.write(Instruction.END);
			emitSubseqBoundsError(w, true, boundsForLength, "vector", len);
		}
		else {
			w.write(Instruction.UNREACHABLE);
		}
		w.write(Instruction.END);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END); // list
		w.write(Instruction.BLOCK, 0x40); // refused
		// startIdx < 0, or a given end before it: refused before the walk
		get(w, startIdx);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, 0);
		get(w, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.write(Type.I32);
		get(w, startIdx);
		w.write(Instruction.ELSE);
		WasmEmitHelper.emitBoundIndex(w, 2);
		w.write(Instruction.END);
		set(w, endIdx);
		get(w, endIdx);
		get(w, startIdx);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.BR_IF, 0);
		// The list must hold endIdx cells (startIdx when the end is omitted).
		get(w, 0);
		set(w, node);
		i32(w, 0);
		set(w, walked);
		w.write(Instruction.LOOP, 0x40);
		get(w, walked);
		get(w, endIdx);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 2);
		get(w, node);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		emitCdr(w, node);
		set(w, node);
		get(w, walked);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, walked);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // refused
		// len = the number of conses; the list report
		get(w, 0);
		set(w, node);
		i32(w, 0);
		set(w, len);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, node);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		emitCdr(w, node);
		set(w, node);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, len);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitSubseqBoundsError(w, ehMode, boundsForLength, "list", len);
		w.write(Instruction.END); // done
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// Pushes 1 when _subseq's end (param 2) was given, 0 when it is nil (omitted).
	private static void emitEndGiven(WasmWriter w) {
		get(w, 2);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
	}

	// Pushes cdr (field 1) of the cons held in the given local.
	private static void emitCdr(WasmWriter w, int local) {
		get(w, local);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
	}

	/**
	 * Builds {@code _string_eq} ({@code ignoreCase} false) or {@code _string_equal}
	 * ({@code ignoreCase} true). Params 0 and 1 are strings. Returns the symbol {@code t}
	 * on equality -- {@code _t_sym}'s, so a comparison builds nothing -- otherwise nil.
	 * @param ignoreCase whether the comparison is case-insensitive (by code point)
	 * @return the function body
	 */
	static byte[] buildStringEqBody(boolean ignoreCase) {
		return ignoreCase ? buildStringEqualBody() : buildExactStringEqBody();
	}

	// _string_eq: byte-for-byte equality of two strings of the same byte length.
	private static byte[] buildExactStringEqBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// Locals 2..5: i, n, ca, cb (i32); 6..7: aArr, bArr ($str_bytes).
		declareI32AndStrArrayLocals(w, 4, 2);
		int i = 2, n = 3, ca = 4, cb = 5, aArr = 6, bArr = 7;
		// Result block: a string struct (t) or null (nil).
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		// if (a.length != b.length) return nil
		emitStrLen(w, 0);
		emitStrLen(w, 1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		// aArr = a.data; bArr = b.data; n = a.length; i = 0
		setStrArray(w, 0, aArr);
		setStrArray(w, 1, bArr);
		emitStrLen(w, 0);
		set(w, n);
		i32(w, 0);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		// ca = aArr[i]; cb = bArr[i]
		arrGetLocal(w, aArr, i);
		set(w, ca);
		arrGetLocal(w, bArr, i);
		set(w, cb);
		// if (ca != cb) return nil
		emitMaybeLower(w, ca, false);
		emitMaybeLower(w, cb, false);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.BR, 3);
		w.write(Instruction.END);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// all bytes equal -> t
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_T_SYM);
		w.write(Instruction.END); // result block
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// _string_equal: walks both strings ONE CODE POINT AT A TIME between their framing
	// quotes and compares the equalsIgnoreCase normal form _char_canon(cp) -- so the
	// result equals Java's String.equalsIgnoreCase for every code point (U+0130 vs "i",
	// Kelvin sign vs "k", dotless i vs "I", astral Deseret, ...), even when the fold
	// changes a sequence's UTF-8 byte width and the strings differ in byte length. Two
	// ASCII bytes compare through an inline ASCII fold with no table call; a non-ASCII
	// byte on either side routes the pair through UTF-8 decode and _char_canon. Equal
	// only when both strings run out at the same character. Pinned by ci-spec
	// character-predicates-and-string-equal-full-unicode.
	private static byte[] buildStringEqualBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// Locals 2..13 (i32): pa, pb, ea, eb, ca, cb, sa, sb, cpA, cpB, kA, kB;
		// 14..15: aArr, bArr ($str_bytes).
		declareI32AndStrArrayLocals(w, 12, 2);
		int pa = 2, pb = 3, ea = 4, eb = 5, ca = 6, cb = 7, sa = 8, sb = 9, cpA = 10, cpB = 11, kA = 12, kB = 13,
				aArr = 14, bArr = 15;
		// Result block: a string struct (t) or null (nil).
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		// aArr = a.data; bArr = b.data; pa = pb = 1; ea = len(a) - 1; eb = len(b) - 1
		setStrArray(w, 0, aArr);
		setStrArray(w, 1, bArr);
		i32(w, 1);
		set(w, pa);
		i32(w, 1);
		set(w, pb);
		emitStrLen(w, 0);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, ea);
		emitStrLen(w, 1);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, eb);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		// while (pa < ea && pb < eb)
		get(w, pa);
		get(w, ea);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, pb);
		get(w, eb);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		// ca = aArr[pa]; cb = bArr[pb]
		arrGetLocal(w, aArr, pa);
		set(w, ca);
		arrGetLocal(w, bArr, pb);
		set(w, cb);
		// both bytes ASCII: inline fold, one byte each; else decode + _char_canon
		get(w, ca);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		get(w, cb);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		emitMaybeLower(w, ca, true);
		set(w, cpA);
		emitMaybeLower(w, cb, true);
		set(w, cpB);
		i32(w, 1);
		set(w, sa);
		i32(w, 1);
		set(w, sb);
		w.write(Instruction.ELSE);
		emitUtf8DecodeAt(w, aArr, pa, cpA, sa, kA);
		emitUtf8DecodeAt(w, bArr, pb, cpB, sb, kB);
		get(w, cpA);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_CANON);
		set(w, cpA);
		get(w, cpB);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_CANON);
		set(w, cpB);
		w.write(Instruction.END);
		// if (cpA != cpB) return nil
		get(w, cpA);
		get(w, cpB);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.BR, 3);
		w.write(Instruction.END);
		get(w, pa);
		get(w, sa);
		w.write(Instruction.I32_ADD);
		set(w, pa);
		get(w, pb);
		get(w, sb);
		w.write(Instruction.I32_ADD);
		set(w, pb);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// both exhausted -> t, else nil
		get(w, pa);
		get(w, ea);
		w.write(Instruction.I32_EQ);
		get(w, pb);
		get(w, eb);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_T_SYM);
		w.write(Instruction.ELSE);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.END);
		w.write(Instruction.END); // result block
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _string_trim} (param 0 = char bag, param 1 = string, param 2 = mode:
	 * 0 = both ends, 1 = left only, 2 = right only).
	 * @return the function body
	 */
	static byte[] buildTrimBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// Locals 3..13: bagStart, bagEnd, lo, hi, mode, c, found, scan, start, cur, b
		// (i32);
		// 14..16: bagArr, strArr and the answer's bytes ($str_bytes).
		declareI32AndStrArrayLocals(w, 11, 3);
		int bagStart = 3, bagEnd = 4, lo = 5, hi = 6, mode = 7, c = 8, found = 9, scan = 10, start = 11, cur = 12,
				b = 13, bagArr = 14, strArr = 15;
		// bagArr = bag.data; strArr = string.data.
		setStrArray(w, 0, bagArr);
		setStrArray(w, 1, strArr);
		// bagStart = 1; bagEnd = bag.length - 1 (indices into bagArr, skipping the
		// quotes)
		i32(w, 1);
		set(w, bagStart);
		emitStrLen(w, 0);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, bagEnd);
		// lo = 1; hi = string.length - 1 (indices into strArr)
		i32(w, 1);
		set(w, lo);
		emitStrLen(w, 1);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, hi);
		// mode = i31(modeArg)
		emitI31GetS(w, 2);
		set(w, mode);
		// Left trim (mode != 2): advance lo while in bag and lo < hi.
		get(w, mode);
		i32(w, 2);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, lo);
		get(w, hi);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		// c = strArr[lo]
		arrGetLocal(w, strArr, lo);
		set(w, c);
		emitInBag(w, c, bagArr, bagStart, bagEnd, found, scan);
		get(w, found);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		get(w, lo);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, lo);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END); // if
		// Right trim (mode != 1): retreat hi while in bag and hi > lo.
		get(w, mode);
		i32(w, 1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, hi);
		get(w, lo);
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.BR_IF, 1);
		// c = strArr[hi - 1]
		get(w, strArr);
		get(w, hi);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, c);
		emitInBag(w, c, bagArr, bagStart, bagEnd, found, scan);
		get(w, found);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 1);
		get(w, hi);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, hi);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END); // if
		// how many characters stay is for length to count
		i32(w, -1);
		set(w, b);
		emitBuildCore(w, strArr, lo, hi, b, start, cur, strArr + 1);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds {@code _tilde} (FUNC_TILDE): {@code (_tilde v mode)} answers a runtime
	 * string with every {@code ~} doubled when {@code mode} is 0 -- the
	 * {@code format-control} that renders the string verbatim ({@code %text-control}) --
	 * and with every {@code ~~} undoubled when it is 1, the inverse
	 * ({@code %control-text}). A nil answers itself, and no caller has a symbol, which
	 * shares the struct. The caller normalizes a mutable character vector first.
	 * {@code ~} is ASCII, so the walk is over bytes: no UTF-8 continuation byte can equal
	 * it. One body for both directions, since a module that renders a condition's control
	 * carries both; where every call has mode 0 the other half goes with its test
	 * ({@code am.ik.wasm.WasmUntargetedBlocks}).
	 *
	 * <p>
	 * With {@code rendersDatum}, mode 1 is {@code ClosRegistry.datumText}
	 * ({@code %datum-text}), which undoubles a text control as well: the string is
	 * answered as it is when it holds a {@code ~} that opens none of the directives.
	 *
	 * <p>
	 * The text is built in the scratch {@code _charvec_to_str} uses, at the capture
	 * cursor while a capture runs.
	 * @param rendersDatum whether the module has a {@code %datum-text} site
	 * @return the function body (signature {@code ((ref null eq), i32) -> (ref null eq)},
	 * TYPE_BIG_SHIFT)
	 */
	static byte[] buildTildeBody(boolean rendersDatum) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: v = 0, mode = 1. locals: i = 2, b = 3 (the byte to write), k = 4
		// (how many of it), at = 5, start = 6, indent = 7 (i32); src = 8 ($str_bytes).
		declareI32AndStrArrayLocals(w, 6, 1);
		int v = 0, mode = 1, i = 2, b = 3, k = 4, at = 5, start = 6, indent = 7, src = 8;
		int tilde = '~';
		// $itself: nil, or a datum that is no control
		w.write(Instruction.BLOCK, 0x40);
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		setStrArray(w, v, src);
		emitScratchStart(w);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(start);
		set(w, at);
		w.write(Instruction.LOOP, 0x40);
		arrGetLocal(w, src, i);
		set(w, b);
		if (rendersDatum) {
			// the blanks a ~ that ended the line before swallows
			get(w, indent);
			emitByteIs(w, b, ' ');
			emitByteIs(w, b, '\t');
			w.write(Instruction.I32_OR);
			w.write(Instruction.I32_AND);
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(indent);
			w.write(Instruction.I32_EQZ);
		}
		else {
			i32(w, 1);
		}
		set(w, k);
		emitByteIs(w, b, tilde);
		w.write(Instruction.IF, 0x40);
		get(w, mode);
		w.write(Instruction.IF, 0x40);
		if (rendersDatum) {
			emitDatumDirective(w, src, i, b, k, at, start, indent);
		}
		else {
			// the second ~ of a pair is stepped over
			get(w, i);
			get(w, src);
			get(w, i);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
			i32(w, tilde);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_ADD);
			set(w, i);
		}
		w.write(Instruction.ELSE);
		i32(w, 2);
		set(w, k);
		w.write(Instruction.END);
		w.write(Instruction.END);
		get(w, at);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, at);
			get(w, k);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(at);
		});
		get(w, b);
		get(w, k);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_FILL);
		w.write(0x00);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(i);
		emitArrayLen(w, src);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END); // loop
		get(w, start);
		get(w, at);
		get(w, start);
		w.write(Instruction.I32_SUB);
		WasmEmitHelper.emitStrFreshCall(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // $itself
		get(w, v);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * The directive of {@code _tilde}'s mode 1 whose {@code ~} is at {@code i}, as
	 * {@code ClosRegistry.datumText} reads it: {@code b} and {@code k} become what it
	 * writes and {@code i} its last byte. The closing quote ends the scan of one, so no
	 * index is checked. Two blocks inside {@code _tilde}'s loop, whose own block a string
	 * that is no control leaves for.
	 */
	private static void emitDatumDirective(WasmWriter w, int src, int i, int b, int k, int at, int start, int indent) {
		int itself = 3;
		emitNextByte(w, src, i, b);
		// the count or the modifier, as its distance from 0
		get(w, b);
		i32(w, '1');
		w.write(Instruction.I32_SUB);
		i32(w, ':' - '1' + 1);
		w.write(Instruction.I32_LT_U);
		emitByteIs(w, b, '@');
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		get(w, b);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		set(w, k);
		emitNextByte(w, src, i, b);
		w.write(Instruction.END);
		emitByteIs(w, b, '\n');
		w.write(Instruction.IF, 0x40);
		get(w, k);
		i32(w, ':' - '0');
		w.write(Instruction.I32_NE);
		set(w, indent);
		get(w, k);
		i32(w, '@' - '0');
		w.write(Instruction.I32_EQ);
		set(w, k);
		w.write(Instruction.ELSE);
		get(w, k);
		i32(w, 9);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, itself + 1);
		emitByteIs(w, b, '~');
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitByteIs(w, b, '|');
		w.write(Instruction.IF, 0x40);
		i32(w, '\f');
		set(w, b);
		w.write(Instruction.ELSE);
		emitByteIs(w, b, '&');
		w.write(Instruction.IF, 0x40);
		// one newline less at the start of a line
		get(w, k);
		get(w, at);
		get(w, start);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		get(w, at);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '\n');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_SUB);
		set(w, k);
		w.write(Instruction.ELSE);
		emitByteIs(w, b, '%');
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, itself + 4);
		w.write(Instruction.END);
		i32(w, '\n');
		set(w, b);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	/** Steps {@code i} and sets {@code b} to the byte there. */
	private static void emitNextByte(WasmWriter w, int src, int i, int b) {
		increment(w, i);
		arrGetLocal(w, src, i);
		set(w, b);
	}

	/** Pushes whether the byte in {@code b} is {@code c}. */
	private static void emitByteIs(WasmWriter w, int b, int c) {
		get(w, b);
		i32(w, c);
		w.write(Instruction.I32_EQ);
	}

	/** Pushes the length of the {@code $str_bytes} in {@code arr}. */
	private static void emitArrayLen(WasmWriter w, int arr) {
		get(w, arr);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
	}

	/**
	 * Pushes the address of the transient assembly scratch: {@code HEAP_PTR}, or the
	 * capture cursor while a capture runs, whose buffer's base {@code HEAP_PTR} is.
	 */
	private static void emitScratchStart(WasmWriter w) {
		i32(w, WasmLispCompiler.CAPTURE_CUR_ADDR);
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		i32(w, WasmLispCompiler.CAPTURE_FLAG_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.SELECT);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

	private static void increment(WasmWriter w, int local) {
		get(w, local);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, local);
	}

	/**
	 * Builds {@code _iv_utf8_str} (FUNC_IV_UTF8_STR): a packed {@code (unsigned-byte 8)}
	 * vector (a bare {@code TYPE_I8ARR}) decoded into a {@code TYPE_STRING} by the
	 * prelude's lenient {@code rontolisp::%octets-to-string} rule; any other value
	 * answers nil. The native half of that decoder: valid UTF-8 -- every real text body
	 * -- is ONE {@code array.copy} between the two storage quotes, and anything else a
	 * two-pass transcode (count the output bytes, then write them) of the prelude's arms,
	 * so a binary body never reaches the compiled per-byte loop, which cost ~550 ns a
	 * byte and a GC heap many times the body's size.
	 *
	 * <p>
	 * The validator is the strict one, deliberately NOT the walk
	 * {@link #buildStrCharAtBody()} decodes with: that one only needs a byte COUNT per
	 * lead byte and accepts ranges UTF-8 does not spell (an overlong encoding, a
	 * surrogate, a code point past U+10FFFF, a bare continuation byte). Copying under
	 * those looser ranges is what makes the raw copy wrong on malformed input -- the
	 * lenient rule turns such a byte into its own character, and only a strict validator
	 * can say whether the copy would agree. So: {@code 0xC2..0xDF} leads one
	 * continuation, {@code 0xE0..0xEF} two ({@code 0xE0} needs {@code A0..BF} first, so
	 * an overlong 3-byte form is refused; {@code 0xED} needs {@code 80..9F}, so a
	 * surrogate is), {@code 0xF0..0xF4} three ({@code 0xF0} needs {@code 90..BF};
	 * {@code 0xF4} needs {@code 80..8F}, the U+10FFFF ceiling), every continuation is
	 * {@code 10xxxxxx}, and a truncated tail is refused.
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * TYPE_CALLABLE_BASE + 0)
	 */
	static byte[] buildIvUtf8StrBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// param: v = 0. locals: arr = 1 (TYPE_I8ARR), out = 2 ($str_bytes);
		// n = 3, i = 4, b = 5, c = 6, k = 7, lo = 8, hi = 9, id = 10, m = 11, cp = 12,
		// adv = 13, j = 14 (i32).
		w.write(3);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_I8ARR);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(12);
		w.write(Type.I32);
		int v = 0, arr = 1, out = 2, n = 3, i = 4, b = 5, c = 6, k = 7, lo = 8, hi = 9, id = 10;
		int m = 11, cp = 12, adv = 13, j = 14;

		// Not a packed octet vector -> nil. The caller's loop walks the value through the
		// generic aref, so a general array is its business.
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_I8ARR);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_I8ARR);
		set(w, arr);
		get(w, arr);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		set(w, n);
		i32(w, 0);
		set(w, i);
		// The two landing pads: br 2 out of the loop is "valid", br 1 is "not UTF-8".
		w.write(Instruction.BLOCK, 0x40); // A: valid
		w.write(Instruction.BLOCK, 0x40); // B: invalid
		emitStrictUtf8Walk(w, WasmLispCompiler.TYPE_I8ARR, false, arr, i, n, b, c, k, lo, hi);
		w.write(Instruction.END); // B: invalid
		emitLenientTranscode(w, arr, out, n, i, b, c, id, m, cp, adv, j);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // A: valid
		// out = array.new_default $str_bytes (n + 2); the frame quotes, then ONE copy of
		// the content -- the whole point of the strict path.
		get(w, n);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, out);
		get(w, out);
		i32(w, 0);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, out);
		get(w, n);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, out);
		i32(w, 1);
		get(w, arr);
		i32(w, 0);
		get(w, n);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_I8ARR);
		// A decoded body is a runtime string, so it gets a fresh counter id (what
		// _str_fresh would have stamped, without its linear detour).
		emitNextStringId(w, id);
		get(w, id);
		get(w, n);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		get(w, out);
		emitSeedCursor(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	/**
	 * Builds {@code _str_decode} ({@code WasmBulkRuntimeBuilder.STR_DECODE}), what
	 * {@code rontolisp::%str-decode-raw} compiles to: a {@code TYPE_STRING} whose
	 * {@code $str_bytes} hold raw octets ({@code %str-from-octets} runs, a socket line)
	 * -&gt; the string they decode to. Well-formed UTF-8 under
	 * {@link #buildIvUtf8StrBody()}'s strict walk -- every real line -- is the string
	 * itself, one pass and no copy; anything else is transcoded with each malformed
	 * sequence one U+FFFD, as many octets per replacement as the prelude's
	 * {@code %octets-to-string-replacing} takes (the Unicode standard's maximal subpart,
	 * an encoded surrogate whole: the JDK decoder's answer, which the interpreter's
	 * socket {@code read-line} is). A {@code $str_bytes} must hold UTF-8: the character
	 * walk reads a malformed lead past the string or into the next character. Any other
	 * value answers itself.
	 * @return the function body (signature {@code ((ref null eq)) -> (ref null eq)},
	 * TYPE_CALLABLE_BASE + 0)
	 */
	static byte[] buildStrDecodeBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// param: v = 0. locals: arr = 1, out = 2, tmp = 3 ($str_bytes); n = 4, i = 5,
		// b = 6, c = 7, k = 8, lo = 9, hi = 10, from = 11, len = 12, id = 13, j = 14,
		// s = 15 (i32).
		w.write(2);
		w.write(3);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(12);
		w.write(Type.I32);
		int v = 0, arr = 1, out = 2, tmp = 3, n = 4, i = 5, b = 6, c = 7, k = 8, lo = 9, hi = 10, from = 11;
		int len = 12, id = 13, j = 14, s = 15;
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, v);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// the content is arr[1, framed length - 1)
		get(w, v);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, arr);
		get(w, v);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(1);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, n);
		i32(w, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(from);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40); // A: well-formed
		w.write(Instruction.BLOCK, 0x40); // B: malformed
		emitStrictUtf8Walk(w, WasmLispCompiler.TYPE_STR_BYTES, true, arr, i, n, b, c, k, lo, hi);
		w.write(Instruction.END); // B: malformed
		emitReplacingTranscode(w, arr, tmp, out, n, i, b, c, k, lo, hi, from, len, j, s);
		// the frame quotes
		get(w, out);
		i32(w, 0);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, out);
		get(w, len);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		// a fresh counter id, as _iv_utf8_str stamps its string
		emitNextStringId(w, id);
		get(w, id);
		get(w, len);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		get(w, out);
		emitSeedCursor(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // A: well-formed
		get(w, v);
		w.write(Instruction.END); // function
		return body.toByteArray();
	}

	// arr[from, n) ($str_bytes), which the strict walk refused, transcoded into out
	// ($str_bytes of len + 2 bytes, the content from 1): a well-formed sequence as it is,
	// each malformed
	// one as U+FFFD (EF BF BD). The malformed sequence at i is the longest run from i
	// that
	// begins a sequence of Table 3-7 (its first continuation narrowed as the walk narrows
	// it, but after ED through BF -- an encoded surrogate is one replacement), the octet
	// at i alone when none does, n cutting it like any other octet: the prelude's
	// %utf-8-malformed-length. Written into tmp, three bytes an octet at most, then
	// copied
	// to its size.
	private static void emitReplacingTranscode(WasmWriter w, int arr, int tmp, int out, int n, int i, int b, int c,
			int k, int lo, int hi, int from, int len, int j, int s) {
		get(w, n);
		get(w, from);
		w.write(Instruction.I32_SUB);
		i32(w, 3);
		w.write(Instruction.I32_MUL);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, tmp);
		i32(w, 1);
		set(w, j);
		get(w, from);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40); // E: every octet taken
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, arr);
		get(w, i);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, b);
		// ASCII: as it is
		get(w, b);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, tmp);
		get(w, j);
		get(w, b);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		addTo(w, j, 1);
		addTo(w, i, 1);
		w.write(Instruction.BR, 1); // next octet
		w.write(Instruction.END);
		// s = the octets of the sequence b leads (C2..DF 2, E0..EF 3, F0..F4 4), else 0
		i32(w, 0);
		set(w, s);
		get(w, b);
		i32(w, 0xC2);
		w.write(Instruction.I32_GE_U);
		get(w, b);
		i32(w, 0xF5);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		get(w, b);
		i32(w, 0xE0);
		w.write(Instruction.I32_GE_U);
		get(w, b);
		i32(w, 0xF0);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.I32_ADD);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		set(w, s);
		w.write(Instruction.END);
		i32(w, 0x80);
		set(w, lo);
		i32(w, 0xBF);
		set(w, hi);
		emitFirstContinuationBound(w, b, 0xE0, lo, 0xA0);
		emitFirstContinuationBound(w, b, 0xED, hi, 0x9F);
		emitFirstContinuationBound(w, b, 0xF0, lo, 0x90);
		emitFirstContinuationBound(w, b, 0xF4, hi, 0x8F);
		// A well-formed sequence is copied as it is; k = its continuation octets.
		get(w, s);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, k);
		w.write(Instruction.BLOCK, 0x40); // F: not well-formed
		get(w, s);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		get(w, i);
		get(w, s);
		w.write(Instruction.I32_ADD);
		get(w, n);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, 0);
		emitContinuationByte(w, WasmLispCompiler.TYPE_STR_BYTES, arr, i, 1, c);
		get(w, c);
		get(w, lo);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 0);
		get(w, c);
		get(w, hi);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, 0);
		emitTrailingContinuation(w, WasmLispCompiler.TYPE_STR_BYTES, arr, i, k, c, 2, 1);
		emitTrailingContinuation(w, WasmLispCompiler.TYPE_STR_BYTES, arr, i, k, c, 3, 1);
		get(w, tmp);
		get(w, j);
		get(w, arr);
		get(w, i);
		get(w, s);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, j);
		get(w, s);
		w.write(Instruction.I32_ADD);
		set(w, j);
		get(w, i);
		get(w, s);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 1); // next octet
		w.write(Instruction.END); // F
		// k = the octets one U+FFFD stands for
		i32(w, 1);
		set(w, k);
		emitFirstContinuationBound(w, b, 0xED, hi, 0xBF);
		get(w, s);
		w.write(Instruction.IF, 0x40);
		get(w, i);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, n);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		emitContinuationByte(w, WasmLispCompiler.TYPE_STR_BYTES, arr, i, 1, c);
		get(w, c);
		get(w, lo);
		w.write(Instruction.I32_GE_U);
		get(w, c);
		get(w, hi);
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		i32(w, 2);
		set(w, k);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, k);
		get(w, s);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, i);
		get(w, k);
		w.write(Instruction.I32_ADD);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, arr);
		get(w, i);
		get(w, k);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF, 1);
		addTo(w, k, 1);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		w.write(Instruction.END); // second octet admitted
		w.write(Instruction.END); // a second octet
		w.write(Instruction.END); // a lead
		for (int[] put : new int[][] { { 0, 0xEF }, { 1, 0xBF }, { 2, 0xBD } }) {
			get(w, tmp);
			get(w, j);
			i32(w, put[0]);
			w.write(Instruction.I32_ADD);
			i32(w, put[1]);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		}
		addTo(w, j, 3);
		get(w, i);
		get(w, k);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0); // next octet
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // E
		// out = the j - 1 bytes written, at their size
		get(w, j);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, len);
		get(w, len);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, out);
		get(w, out);
		i32(w, 1);
		get(w, tmp);
		i32(w, 1);
		get(w, len);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
	}

	private static void addTo(WasmWriter w, int local, int value) {
		get(w, local);
		i32(w, value);
		w.write(Instruction.I32_ADD);
		set(w, local);
	}

	// Pushes the TYPE_STRING the prelude's lenient rule decodes the TYPE_I8ARR in arr
	// (length n) to: pass 1 sums each decoded character's UTF-8 width into m, pass 2
	// writes the characters into a $str_bytes of exactly m + 2 bytes between the frame
	// quotes, so the result costs its own size and nothing transient. A code point is
	// re-encoded the way every other wasm string build encodes one (a surrogate as its
	// three bytes, U+0000 as one), which is what the loop's write-char produced.
	private static void emitLenientTranscode(WasmWriter w, int arr, int out, int n, int i, int b, int c, int id, int m,
			int cp, int adv, int j) {
		i32(w, 0);
		set(w, m);
		i32(w, 0);
		set(w, i);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		emitLenientStep(w, arr, i, n, b, c, cp, adv);
		// m += 1 + (cp >= 0x80) + (cp >= 0x800) + (cp >= 0x10000)
		get(w, m);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		for (int bound : new int[] { 0x80, 0x800, 0x10000 }) {
			get(w, cp);
			i32(w, bound);
			w.write(Instruction.I32_GE_U);
			w.write(Instruction.I32_ADD);
		}
		set(w, m);
		get(w, i);
		get(w, adv);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		get(w, m);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, out);
		get(w, out);
		i32(w, 0);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, out);
		get(w, m);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, 0);
		set(w, i);
		i32(w, 1);
		set(w, j);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		emitLenientStep(w, arr, i, n, b, c, cp, adv);
		emitArrayUtf8Encode(w, out, j, cp);
		get(w, i);
		get(w, adv);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// a fresh counter id -- a runtime string, as the valid path stamps one
		emitNextStringId(w, id);
		get(w, id);
		get(w, m);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		get(w, out);
		emitSeedCursor(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
	}

	// One step of the prelude's lenient decode at arr[i]: cp = the character, adv = the
	// bytes it takes. A byte below 0xC0 (ASCII, or a continuation that leads nothing), an
	// 0xF8.. byte, a lead the vector truncates and a four-byte form past U+10FFFF are
	// their own character, one byte long; a lead takes its continuation bytes whatever
	// their high bits. Arm for arm LispPreludeLibrary's %octets-to-string.
	private static void emitLenientStep(WasmWriter w, int arr, int i, int n, int b, int c, int cp, int adv) {
		get(w, arr);
		get(w, i);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_I8ARR);
		set(w, b);
		get(w, b);
		set(w, cp);
		i32(w, 1);
		set(w, adv);
		w.write(Instruction.BLOCK, 0x40); // done
		get(w, b);
		i32(w, 0xC0);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 0);
		int[][] arms = { { 0xE0, 2, 0x1F }, { 0xF0, 3, 0x0F } };
		for (int[] arm : arms) {
			get(w, b);
			i32(w, arm[0]);
			w.write(Instruction.I32_LT_U);
			w.write(Instruction.IF, 0x40);
			emitLeadFits(w, i, n, arm[1]);
			w.write(Instruction.IF, 0x40);
			emitLeadAssemble(w, arr, i, b, arm[1], arm[2]);
			set(w, cp);
			i32(w, arm[1]);
			set(w, adv);
			w.write(Instruction.END);
			w.write(Instruction.BR, 1);
			w.write(Instruction.END);
		}
		get(w, b);
		i32(w, 0xF8);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 0);
		emitLeadFits(w, i, n, 4);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 0);
		emitLeadAssemble(w, arr, i, b, 4, 0x07);
		set(w, c);
		get(w, c);
		i32(w, 0x10FFFF);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, 0);
		get(w, c);
		set(w, cp);
		i32(w, 4);
		set(w, adv);
		w.write(Instruction.END); // done
	}

	// Pushes "the vector holds all `length` bytes of the sequence at i" (i + length <=
	// n).
	private static void emitLeadFits(WasmWriter w, int i, int n, int length) {
		get(w, i);
		i32(w, length);
		w.write(Instruction.I32_ADD);
		get(w, n);
		w.write(Instruction.I32_LE_U);
	}

	// Pushes (b & leadMask) followed by the low six bits of each of the length - 1 bytes
	// after arr[i], six bits apiece.
	private static void emitLeadAssemble(WasmWriter w, int arr, int i, int b, int length, int leadMask) {
		get(w, b);
		i32(w, leadMask);
		w.write(Instruction.I32_AND);
		for (int k = 1; k < length; k++) {
			i32(w, 6);
			w.write(Instruction.I32_SHL);
			get(w, arr);
			get(w, i);
			i32(w, k);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
			w.writeUnsignedLeb128(WasmLispCompiler.TYPE_I8ARR);
			i32(w, 0x3F);
			w.write(Instruction.I32_AND);
			w.write(Instruction.I32_OR);
		}
	}

	// Writes the code point in cp as 1-4 UTF-8 bytes into the $str_bytes in out at j, and
	// advances j past them. The caller sized out for them.
	private static void emitArrayUtf8Encode(WasmWriter w, int out, int j, int cp) {
		// { bound below which this width applies, width, lead prefix }
		int[][] widths = { { 0x80, 1, 0x00 }, { 0x800, 2, 0xC0 }, { 0x10000, 3, 0xE0 }, { 0, 4, 0xF0 } };
		for (int[] width : widths) {
			boolean last = width[1] == 4;
			if (!last) {
				get(w, cp);
				i32(w, width[0]);
				w.write(Instruction.I32_LT_U);
				w.write(Instruction.IF, 0x40);
			}
			for (int k = 0; k < width[1]; k++) {
				int shift = 6 * (width[1] - 1 - k);
				get(w, out);
				get(w, j);
				if (k > 0) {
					i32(w, k);
					w.write(Instruction.I32_ADD);
				}
				get(w, cp);
				if (shift > 0) {
					i32(w, shift);
					w.write(Instruction.I32_SHR_U);
				}
				if (k > 0) {
					i32(w, 0x3F);
					w.write(Instruction.I32_AND);
					i32(w, 0x80);
					w.write(Instruction.I32_OR);
				}
				else if (width[2] != 0) {
					i32(w, width[2]);
					w.write(Instruction.I32_OR);
				}
				w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
				w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
			}
			get(w, j);
			i32(w, width[1]);
			w.write(Instruction.I32_ADD);
			set(w, j);
			if (!last) {
				w.write(Instruction.ELSE);
			}
		}
		for (int e = 0; e < 3; e++) {
			w.write(Instruction.END);
		}
	}

	// The strict walk of arr[i, n) (an array of arrType): a LOOP that branches 2 out
	// (past the block around the invalid pad) once i reaches n, every sequence
	// well-formed, and 1 out (to the invalid pad) at the first octet no well-formed
	// sequence holds -- the Unicode standard's Table 3-7, as buildIvUtf8StrBody
	// documents. i is advanced in place. asciiStep takes an ASCII octet in a few
	// instructions instead of the sequence arms' (_iv_utf8_str keeps its bytes).
	private static void emitStrictUtf8Walk(WasmWriter w, int arrType, boolean asciiStep, int arr, int i, int n, int b,
			int c, int k, int lo, int hi) {
		w.write(Instruction.LOOP, 0x40);
		get(w, i);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 2);
		get(w, arr);
		get(w, i);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(arrType);
		set(w, b);
		if (asciiStep) {
			// an ASCII octet is taken before the sequence arms below: most of a line
			get(w, b);
			i32(w, 0x80);
			w.write(Instruction.I32_LT_U);
			w.write(Instruction.IF, 0x40);
			get(w, i);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			set(w, i);
			w.write(Instruction.BR, 1);
			w.write(Instruction.END);
		}
		// k = continuation-byte count; lo/hi = the range the FIRST one must be in.
		i32(w, 0);
		set(w, k);
		i32(w, 0x80);
		set(w, lo);
		i32(w, 0xBF);
		set(w, hi);
		get(w, b);
		i32(w, 0x80);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		// 80..C1 leads nothing (a stray continuation byte, or an overlong 2-byte form)
		// and F5.. is past U+10FFFF.
		get(w, b);
		i32(w, 0xC2);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 2);
		get(w, b);
		i32(w, 0xF5);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 2);
		get(w, b);
		i32(w, 0xE0);
		w.write(Instruction.I32_GE_U);
		get(w, b);
		i32(w, 0xF0);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, k);
		emitFirstContinuationBound(w, b, 0xE0, lo, 0xA0);
		emitFirstContinuationBound(w, b, 0xED, hi, 0x9F);
		emitFirstContinuationBound(w, b, 0xF0, lo, 0x90);
		emitFirstContinuationBound(w, b, 0xF4, hi, 0x8F);
		w.write(Instruction.END);
		// A sequence the vector truncates is not valid UTF-8 either.
		get(w, i);
		get(w, k);
		w.write(Instruction.I32_ADD);
		get(w, n);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		// The first continuation carries the range that rules out an overlong form, a
		// surrogate and the past-U+10FFFF tail; the rest only have to be 10xxxxxx.
		get(w, k);
		w.write(Instruction.IF, 0x40);
		emitContinuationByte(w, arrType, arr, i, 1, c);
		get(w, c);
		get(w, lo);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.BR_IF, 2);
		get(w, c);
		get(w, hi);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, 2);
		w.write(Instruction.END);
		emitTrailingContinuation(w, arrType, arr, i, k, c, 2, 2);
		emitTrailingContinuation(w, arrType, arr, i, k, c, 3, 2);
		get(w, i);
		get(w, k);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, i);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END); // loop
	}

	// "if the lead byte is exactly `lead`, the first continuation's bound `boundLocal`
	// becomes `value`" -- the four narrowings that turn a byte-count walk into a
	// validator (overlong 3- and 4-byte forms, surrogates, the U+10FFFF ceiling).
	private static void emitFirstContinuationBound(WasmWriter w, int bLocal, int lead, int boundLocal, int value) {
		get(w, bLocal);
		i32(w, lead);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		i32(w, value);
		set(w, boundLocal);
		w.write(Instruction.END);
	}

	// "when the sequence is at least `offset` + 1 bytes long, byte i + offset must be a
	// 10xxxxxx continuation" -- branching `depth` out from inside the if, to the invalid
	// landing pad, when it is not (2 from the strict walk's loop body).
	private static void emitTrailingContinuation(WasmWriter w, int arrType, int arrLocal, int iLocal, int kLocal,
			int cLocal, int offset, int depth) {
		get(w, kLocal);
		i32(w, offset);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		emitContinuationByte(w, arrType, arrLocal, iLocal, offset, cLocal);
		get(w, cLocal);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(depth);
		w.write(Instruction.END);
	}

	// cLocal = arr[i + offset], arr an array of arrType.
	private static void emitContinuationByte(WasmWriter w, int arrType, int arrLocal, int iLocal, int offset,
			int cLocal) {
		get(w, arrLocal);
		get(w, iLocal);
		i32(w, offset);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(arrType);
		set(w, cLocal);
	}

	// --- Shared emit helpers ---

	private static void get(WasmWriter w, int local) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void set(WasmWriter w, int local) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void tee(WasmWriter w, int local) {
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(local);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	// 0 <= start <= end <= len (the i32 indices) falls through; anything else is the
	// string report over the bounds as given, params 1 and 2.
	private static void emitSubseqBoundsCheck(WasmWriter w, boolean ehMode,
			WasmLispCompiler.StringTable.@Nullable StringEntry forLength, int startLocal, int endLocal, int lenLocal) {
		get(w, startLocal);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		get(w, endLocal);
		get(w, lenLocal);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		get(w, startLocal);
		get(w, endLocal);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		emitSubseqBoundsError(w, ehMode, forLength, "string", lenLocal);
		w.write(Instruction.END);
	}

	// A subseq bounds violation over the bounds as given -- params 1 (start) and 2 (end,
	// nil when omitted) of every lane function -- and the i32 length: in EH mode,
	// signals the interpreter's exact "SUBSEQ: invalid bounds S, E for KIND of length N"
	// type-error (emitSubseqBoundsThrow); outside EH mode a bare unreachable, matching
	// every other unchecked failure that backend takes when no tag exists to throw on.
	// Never returns.
	private static void emitSubseqBoundsError(WasmWriter w, boolean ehMode,
			WasmLispCompiler.StringTable.@Nullable StringEntry forString, String kind, int lenLocal) {
		if (!ehMode) {
			w.write(Instruction.UNREACHABLE);
			return;
		}
		// Non-null whenever ehMode is true (the builders' callers intern them under the
		// same condition).
		WasmLispCompiler.StringTable.StringEntry forStringOfLength = java.util.Objects.requireNonNull(forString);
		emitSubseqBoundsThrow(w, () -> emitKindOfLength(w, forStringOfLength, kind), () -> get(w, 1), () -> get(w, 2),
				() -> boxLocal(w, lenLocal));
	}

	private static void boxLocal(WasmWriter w, int local) {
		get(w, local);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	/**
	 * Signals {@code "SUBSEQ: invalid bounds S, E for KIND of length N"}: hands the
	 * bounds and the {@code " for KIND of length "} piece to {@code _subseq_bad}
	 * ({@link #buildSubseqBadBody}), which never returns. EH mode only.
	 * @param w the body being written
	 * @param forKindOfLength pushes {@code " for KIND of length "}
	 * ({@link #emitKindOfLength})
	 * @param start pushes the start as given
	 * @param end pushes the end as given, nil when omitted
	 * @param length pushes the sequence's length as a fixnum
	 */
	static void emitSubseqBoundsThrow(WasmWriter w, Runnable forKindOfLength, Runnable start, Runnable end,
			Runnable length) {
		start.run();
		end.run();
		length.run();
		forKindOfLength.run();
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_SUBSEQ_BAD);
		w.write(Instruction.UNREACHABLE);
	}

	/**
	 * Builds {@code _subseq_bad(start, end, length, piece) -> value}
	 * ({@code FUNC_SUBSEQ_BAD}, {@code TYPE_CALLABLE_BASE + 3}), the one landing of every
	 * {@code subseq} bounds refusal ({@link #emitSubseqBoundsThrow}); it never returns.
	 * The bounds arrive as given -- any value, the end nil when omitted -- and the length
	 * as a fixnum. In EH mode it renders {@code "SUBSEQ: invalid bounds S, E"} +
	 * {@code piece} + {@code N} -- each through {@code _prin1_to_str} (the
	 * {@code WasmOperandTypes.pushBound} trick, so no itoa is duplicated here), an
	 * omitted end as the length -- and throws it on {@code $lisp-cond} as a
	 * {@code type-error} whose datum is the refused bound and whose expected type is its
	 * range {@code (INTEGER low length)} ({@code OperandTypes.subseqStartRefused}), or,
	 * in a module that did not bake the class ({@code typeError} null: no handler landing
	 * pad, so nothing can observe it), as the instance-less {@code (nil . message)}
	 * payload the entry landing pad reports the same way. Outside EH mode no site calls
	 * it and it is a bare {@code unreachable}.
	 * @param prefix {@code "SUBSEQ: invalid bounds "}, non-null exactly in EH mode
	 * @param comma {@code ", "}, non-null exactly in EH mode
	 * @param typeError the type-error shape, or null for the instance-less payload
	 * @param integerName the interned {@code INTEGER} symbol, non-null with
	 * {@code typeError}
	 * @param identityHash which objects carry the identity-hash slot
	 * @return the function body
	 */
	static byte[] buildSubseqBadBody(WasmLispCompiler.StringTable.@Nullable StringEntry prefix,
			WasmLispCompiler.StringTable.@Nullable StringEntry comma,
			WasmOperandTypes.@Nullable TypeErrorShape typeError,
			WasmLispCompiler.StringTable.@Nullable StringEntry integerName, IdentitySlots identityHash) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		if (prefix == null || comma == null) {
			w.write(0); // no locals
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		// params: start = 0, end = 1 (as given, the end nil when omitted), length = 2 (a
		// fixnum), piece = 3 (string); with a type-error to build, locals msg = 4,
		// slots = 5 (eqref) and startRefused = 6, startIndex = 7 (i32)
		int msg = 4, slots = 5, startRefused = 6, startIndex = 7;
		if (typeError == null) {
			w.write(0);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		}
		else {
			w.write(2);
			w.write(2);
			w.writeRefType(true, Type.EQ);
			w.write(2);
			w.write(Type.I32);
		}
		strBuild(w, prefix);
		appendPrinted(w, () -> get(w, 0));
		strBuild(w, comma);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STRING_CONCAT);
		appendPrinted(w, () -> {
			// the end, or the length when it was omitted
			get(w, 1);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF);
			w.writeRefType(true, Type.EQ);
			get(w, 2);
			w.write(Instruction.ELSE);
			get(w, 1);
			w.write(Instruction.END);
		});
		get(w, 3);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STRING_CONCAT);
		appendPrinted(w, () -> get(w, 2));
		if (typeError == null) {
			WasmEmitHelper.emitNewCons(w, identityHash);
			w.write(Instruction.THROW);
			w.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		WasmLispCompiler.StringTable.StringEntry integer = java.util.Objects.requireNonNull(integerName);
		set(w, msg);
		// startRefused = end omitted | start < 0 | start > length, over the start's index
		// (WasmEmitHelper.emitBoundIndex: -1 for a start that is no fixnum); an omitted
		// end resolves inside its range whenever the start is inside its own
		WasmEmitHelper.emitBoundIndex(w, 0);
		set(w, startIndex);
		get(w, 1);
		w.write(Instruction.REF_IS_NULL);
		get(w, startIndex);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.I32_OR);
		get(w, startIndex);
		get(w, 2);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		set(w, startRefused);
		WasmRuntimeBuilder.emitConditionThrow(w, typeError.instance(), slots, msg,
				java.util.Map.of(typeError.datumSlot(), () -> {
					// the refused bound
					get(w, startRefused);
					w.write(Instruction.IF);
					w.writeRefType(true, Type.EQ);
					get(w, 0);
					w.write(Instruction.ELSE);
					get(w, 1);
					w.write(Instruction.END);
				}, typeError.expectedTypeSlot(), () -> {
					// (INTEGER low length), low 0 for the start, the start for the end
					strBuild(w, integer);
					get(w, startRefused);
					w.write(Instruction.IF);
					w.writeRefType(true, Type.EQ);
					i32(w, 0);
					w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
					w.write(Instruction.ELSE);
					get(w, 0);
					w.write(Instruction.END);
					get(w, 2);
					w.write(Instruction.REF_NULL);
					w.writeHeapType(Type.EQ);
					WasmEmitHelper.emitNewCons(w, identityHash);
					WasmEmitHelper.emitNewCons(w, identityHash);
					WasmEmitHelper.emitNewCons(w, identityHash);
				}));
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Pushes {@code " for KIND of length "}. The string report's own piece is that text
	 * for {@code string}; any other kind is CUT out of it -- {@code " for "} and
	 * {@code " of length "} are built straight from its bytes, around the kind word built
	 * from constants -- because a data entry of its own would move every later address of
	 * every EH-mode module, which interns the string piece whether or not a subseq site
	 * survives the shake.
	 * <p>
	 * A cut works because a string's first and last bytes are its frame and
	 * {@code _string_concat} copies only what lies between them: {@code _str_build} over
	 * the piece's bytes {@code [0, 7)} is a string whose content is {@code " for "}
	 * (framed by the opening quote and the {@code s} of {@code string}), and over
	 * {@code [11, 24)} one whose content is {@code " of length "}. Each is concatenated
	 * at once and never escapes.
	 * @param w the body being written
	 * @param forStringOfLength the interned {@code " for string of length "}
	 * @param kind the sequence kind the report names
	 */
	static void emitKindOfLength(WasmWriter w, WasmLispCompiler.StringTable.StringEntry forStringOfLength,
			String kind) {
		if (kind.equals("string")) {
			strBuild(w, forStringOfLength);
			return;
		}
		String text = WasmSubseqCompiler.STRING_LENGTH;
		int kindAt = text.indexOf("string");
		int kindEnd = kindAt + "string".length();
		// " for " framed by the bytes on either side of it
		i32(w, forStringOfLength.offset());
		i32(w, kindAt + 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_BUILD);
		emitTransientString(w, "\"" + kind + "\"");
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STRING_CONCAT);
		// " of length " framed by the last byte of the kind and the closing quote
		i32(w, forStringOfLength.offset() + kindEnd - 1);
		i32(w, text.length() - kindEnd + 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_BUILD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STRING_CONCAT);
	}

	// A string built from constants, never from data: only ever concatenated at once,
	// so its id (field 0) is 0, which no interned or runtime string carries. ASCII only.
	private static void emitTransientString(WasmWriter w, String framed) {
		i32(w, 0);
		i32(w, framed.length());
		for (int k = 0; k < framed.length(); k++) {
			i32(w, framed.charAt(k));
		}
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(framed.length());
		emitSeedCursor(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
	}

	// Appends (prin1-to-string <pushed>) to the string on the stack.
	private static void appendPrinted(WasmWriter w, Runnable push) {
		push.run();
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_PRIN1_TO_STR);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STRING_CONCAT);
	}

	private static void strBuild(WasmWriter w, WasmLispCompiler.StringTable.StringEntry entry) {
		i32(w, entry.offset());
		i32(w, entry.length());
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_STR_BUILD);
	}

	// TYPE_STRING's character-index cursor: character CURSOR_CHAR of the string starts at
	// byte CURSOR_BYTE of its $str_bytes array. Both are (mut i32) and both are seeded
	// (0, 1) -- character 0 always starts right after the opening quote -- so the pair is
	// valid from the moment a string is built. See buildStrCharByteOffsetBody().
	// CHAR_COUNT is the character count, -1 until buildStrCharCountBody() counts it.
	private static final int CURSOR_CHAR = 3;

	private static final int CURSOR_BYTE = 4;

	private static final int CHAR_COUNT = 5;

	// Pushes the seed cursor, count and hash operands a struct.new TYPE_STRING needs
	// after
	// its data array: (0, 1, -1, 0).
	static void emitSeedCursor(WasmWriter w) {
		i32(w, 0);
		i32(w, 1);
		i32(w, -1);
		i32(w, 0);
	}

	// Pushes cursor field `field` of the TYPE_STRING held in sLocal.
	private static void getCursor(WasmWriter w, int sLocal, int field) {
		get(w, sLocal);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(field);
	}

	// Stores valueLocal into cursor field `field` of the TYPE_STRING held in sLocal.
	private static void setCursorFrom(WasmWriter w, int sLocal, int field, int valueLocal) {
		get(w, sLocal);
		get(w, valueLocal);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(field);
	}

	// sLocal = (TYPE_STRING) paramLocal -- the concrete type, so the cursor fields are
	// reachable and the data array read below needs no second cast of the parameter.
	private static void castStringLocal(WasmWriter w, int paramLocal, int sLocal) {
		get(w, paramLocal);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		set(w, sLocal);
	}

	// arrLocal = the $str_bytes data array (field 2) of the TYPE_STRING in sLocal;
	// lenLocal = its byte length.
	private static void setStrDataAndLen(WasmWriter w, int sLocal, int arrLocal, int lenLocal) {
		get(w, sLocal);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(2);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, arrLocal);
		get(w, arrLocal);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		set(w, lenLocal);
	}

	// Sets arrLocal to the $str_bytes data array (field 2) of the string at the given
	// param local, so byte reads become array.get_u indices (old linear[id+i] == arr[i]).
	private static void setStrArray(WasmWriter w, int paramLocal, int arrLocal) {
		get(w, paramLocal);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, arrLocal);
	}

	// Pushes the unsigned byte arr[idx] where arr is the $str_bytes in arrLocal and idx
	// is
	// the value in idxLocal.
	private static void arrGetLocal(WasmWriter w, int arrLocal, int idxLocal) {
		get(w, arrLocal);
		get(w, idxLocal);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
	}

	// Declares n i32 locals followed by refCount (ref null $str_bytes) locals.
	private static void declareI32AndStrArrayLocals(WasmWriter w, int n, int refCount) {
		w.write(2);
		w.write(n);
		w.write(Type.I32);
		w.write(refCount);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
	}

	// Pushes the length field (1) of the string at the given param local.
	private static void emitStrLen(WasmWriter w, int paramLocal) {
		get(w, paramLocal);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(1);
	}

	// Unboxes the i31 integer at the given param local to an i32 on the stack.
	private static void emitI31GetS(WasmWriter w, int paramLocal) {
		get(w, paramLocal);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	// Sets posLocal/endLocal to the CONTENT byte range of a quoted runtime string (the
	// range between its surrounding quotes, [1, len-1)), as 0-based indices into its
	// $str_bytes. The case functions used to do a string-designator scan of their own
	// here -- a leading quote meant a string, anything else was a symbol name taken from
	// after its LAST colon. That is now the shared (string ...) coercion's job
	// (LispMacroExpander.normalizeStringDesignatorArg), applied by the dispatcher to
	// every designator position instead of to this one family, so a CHARACTER designator
	// works too and a non-designator still signals. The build core re-wraps the copied
	// content in quotes, yielding a proper string.
	private static void emitStringContentRange(WasmWriter w, int paramLocal, int posLocal, int endLocal) {
		// pos = 1; end = len - 1 (strip the surrounding quotes).
		i32(w, 1);
		set(w, posLocal);
		emitStrLen(w, paramLocal);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		set(w, endLocal);
	}

	// Copies bytes [posL, endL) of the input array inArrL (a $str_bytes, indexed 0-based)
	// into a fresh string (wrapped in quotes) and leaves the new string struct on the
	// stack. A plain byte copy: subseq and the trim family slice at character boundaries
	// the caller already resolved, so no UTF-8 decoding is needed here (the case
	// operators, which DO transform per code point, use emitCaseFoldCore). The bytes go
	// from one GC array to the other: a loop for a few (a call into the engine costs
	// more than sixteen bytes' worth of it), array.copy for more. They went through the
	// linear scratch and _str_fresh before, two byte loops whatever the length -- what
	// a piece of a Starlark split was. countL holds the characters copied, or -1 for
	// the walk length does later; outL is a $str_bytes local, the other three i32.
	private static void emitBuildCore(WasmWriter w, int inArrL, int posL, int endL, int countL, int lenL, int idL,
			int outL) {
		// len = end - pos + 2; out = array.new_default len; out[0] = out[len - 1] = '"'
		get(w, endL);
		get(w, posL);
		w.write(Instruction.I32_SUB);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(lenL);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		set(w, outL);
		get(w, outL);
		i32(w, 0);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, outL);
		get(w, lenL);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, QUOTE);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, lenL);
		i32(w, 18);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.IF, 0x40);
		get(w, outL);
		i32(w, 1);
		get(w, inArrL);
		get(w, posL);
		get(w, lenL);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.ELSE);
		// id counts the bytes placed: out[1 + id] = in[pos + id]
		i32(w, 0);
		set(w, idL);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, idL);
		get(w, lenL);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, outL);
		get(w, idL);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, inArrL);
		get(w, posL);
		get(w, idL);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		get(w, idL);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, idL);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitCountedRuntimeString(w, lenL, outL, idL, countL);
	}

	// Case-folds bytes [posL, endL) of the input array inArrL into a fresh heap string
	// (wrapped in quotes) and leaves the new string struct on the stack. Unlike
	// emitBuildCore this walks CODE POINTS, not bytes: each 1-4 byte UTF-8 sequence is
	// decoded, the code point is folded through the shared _char_upcase / _char_downcase
	// range-table helpers -- the same ones (char-upcase ch) calls -- and re-encoded. That
	// is what CLHS asks for ("apply char-upcase to each character"), and it is what keeps
	// the WASM backends byte-identical to the interpreter and the JVM compile path
	// instead of folding ASCII only.
	private static void emitCaseFoldCore(WasmWriter w, int inArrL, int posL, int endL, int startL, int curL, int cpL,
			int stepL, int kL, int wsL, int mode) {
		// start = HEAP_PTR; mem[start] = '"'; cur = start + 1
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, startL);
		// A fold grows a code point's UTF-8 encoding by at most maxUtf8Growth() bytes
		// (1 today: U+0250 upcases to U+2C6F, two bytes in and three out) and a code
		// point occupies at least one input byte, so (1 + growth) * inputBytes bounds
		// the content. The bound is DERIVED from the baked tables rather than assumed,
		// so a wider future Unicode baseline widens it too.
		final int growthFactor = 1 + WasmCaseFoldRuntimeBuilder.maxUtf8Growth();
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, startL);
			get(w, endL);
			get(w, posL);
			w.write(Instruction.I32_SUB);
			i32(w, growthFactor);
			w.write(Instruction.I32_MUL);
			w.write(Instruction.I32_ADD);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
		});
		get(w, startL);
		i32(w, QUOTE);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, startL);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, curL);
		if (mode == CAPITALIZE) {
			i32(w, 1);
			set(w, wsL);
		}
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, posL);
		get(w, endL);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		emitUtf8DecodeAt(w, inArrL, posL, cpL, stepL, kL);
		get(w, posL);
		get(w, stepL);
		w.write(Instruction.I32_ADD);
		set(w, posL);
		emitFoldCodePoint(w, cpL, wsL, mode);
		emitUtf8Encode(w, cpL, curL);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// mem[cur] = '"'. HEAP_PTR is NOT advanced, exactly as in emitBuildCore: the
		// scratch is dead once _str_fresh has copied it into a fresh GC array.
		get(w, curL);
		i32(w, QUOTE);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, startL);
		get(w, curL);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, startL);
		w.write(Instruction.I32_SUB);
		WasmEmitHelper.emitStrFreshCall(w);
	}

	// Decodes the UTF-8 sequence starting at inArrL[posL] into cpL and sets stepL to its
	// byte width. kL is a scratch cursor. A stray continuation byte decodes as itself
	// with width 1, matching emitUtf8Width's forgiving walk.
	private static void emitUtf8DecodeAt(WasmWriter w, int inArrL, int posL, int cpL, int stepL, int kL) {
		arrGetLocal(w, inArrL, posL);
		set(w, cpL);
		emitUtf8Width(w, cpL, stepL);
		get(w, stepL);
		i32(w, 1);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.IF, 0x40);
		// cp = lead & (0x7F >> step): 0x1F for a 2-byte lead, 0x0F for 3, 0x07 for 4.
		get(w, cpL);
		i32(w, 0x7F);
		get(w, stepL);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.I32_AND);
		set(w, cpL);
		// for k in 1..step-1: cp = (cp << 6) | (arr[pos + k] & 0x3F)
		i32(w, 1);
		set(w, kL);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, kL);
		get(w, stepL);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		get(w, cpL);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		get(w, inArrL);
		get(w, posL);
		get(w, kL);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		set(w, cpL);
		get(w, kL);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, kL);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	// Applies the case transform to the code point held in cpL (in place).
	private static void emitFoldCodePoint(WasmWriter w, int cpL, int wsL, int mode) {
		switch (mode) {
			case UPCASE -> emitCaseFoldCall(w, cpL, WasmLispCompiler.FUNC_CHAR_UPCASE);
			case DOWNCASE -> emitCaseFoldCall(w, cpL, WasmLispCompiler.FUNC_CHAR_DOWNCASE);
			case CAPITALIZE -> {
				// A word constituent is any full-Unicode letter or digit, so a caseless
				// letter continues the word instead of starting a new one.
				get(w, cpL);
				w.write(Instruction.CALL);
				w.writeUnsignedLeb128(WasmLispCompiler.FUNC_CHAR_ALNUM_P);
				w.write(Instruction.IF, 0x40);
				get(w, wsL);
				w.write(Instruction.IF, 0x40);
				emitCaseFoldCall(w, cpL, WasmLispCompiler.FUNC_CHAR_UPCASE);
				w.write(Instruction.ELSE);
				emitCaseFoldCall(w, cpL, WasmLispCompiler.FUNC_CHAR_DOWNCASE);
				w.write(Instruction.END);
				i32(w, 0);
				set(w, wsL);
				w.write(Instruction.ELSE);
				i32(w, 1);
				set(w, wsL);
				w.write(Instruction.END);
			}
			default -> throw new IllegalArgumentException("Unknown fold mode: " + mode);
		}
	}

	private static void emitCaseFoldCall(WasmWriter w, int cpL, int funcIndex) {
		get(w, cpL);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(funcIndex);
		set(w, cpL);
	}

	// Pushes 1 if the byte in bL is in [lo, hi] (unsigned), else 0.
	private static void emitInRange(WasmWriter w, int bL, int lo, int hi) {
		get(w, bL);
		i32(w, lo);
		w.write(Instruction.I32_GE_U);
		get(w, bL);
		i32(w, hi);
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.I32_AND);
	}

	// Pushes the byte in the given local, ASCII-lowercased when ignoreCase is set.
	private static void emitMaybeLower(WasmWriter w, int local, boolean ignoreCase) {
		if (!ignoreCase) {
			get(w, local);
			return;
		}
		// b + ((b >= 'A' && b <= 'Z') ? 32 : 0)
		get(w, local);
		emitInRange(w, local, 65, 90);
		i32(w, 32);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_ADD);
	}

	// Sets foundLocal to 1 if the byte in cLocal occurs in the bag array bagArrLocal over
	// the index range [bagStartLocal, bagEndLocal), else 0. scanLocal is a scratch
	// cursor.
	private static void emitInBag(WasmWriter w, int cLocal, int bagArrLocal, int bagStartLocal, int bagEndLocal,
			int foundLocal, int scanLocal) {
		i32(w, 0);
		set(w, foundLocal);
		get(w, bagStartLocal);
		set(w, scanLocal);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, scanLocal);
		get(w, bagEndLocal);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		arrGetLocal(w, bagArrLocal, scanLocal);
		get(w, cLocal);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		i32(w, 1);
		set(w, foundLocal);
		w.write(Instruction.BR, 2);
		w.write(Instruction.END);
		get(w, scanLocal);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, scanLocal);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

}
