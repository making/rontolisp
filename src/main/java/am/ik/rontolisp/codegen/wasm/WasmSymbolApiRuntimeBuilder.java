package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.rontolisp.LispSymbol;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

import org.jspecify.annotations.Nullable;

/**
 * Builds the five symbol-runtime-API helper functions, all typed
 * {@code ((ref null eq)) -> (ref null eq)} (TYPE_CALLABLE_BASE):
 *
 * <ul>
 * <li>{@code _make_symbol(str)}: copies {@code #:} + the string content (the byte range
 * between the surrounding quotes) into a fresh heap string -- an uninterned symbol by
 * construction, since its offset matches no string-table entry.</li>
 * <li>{@code _intern_sym(str)}: canonicalizes the content range through {@code _intern}
 * so the resulting symbol's offset compares equal to literals in the eval runtime's
 * offset-based environment lookups. Needs the real {@code _intern} body (the compiler
 * forces it when the program calls {@code intern}).</li>
 * <li>{@code _boundp(sym)} / {@code _symbol_value(sym)}: nil/t/keywords are self-bound;
 * anything else probes the eval global environment mirror ({@code GLOBAL_ENV}) via
 * {@code _env_lookup}. An unbound {@code symbol-value} traps ({@code unreachable}, the
 * same lite error signaling as {@code %error}).</li>
 * <li>{@code _fboundp(sym)}: probes the runtime function namespace ({@code GLOBAL_FENV})
 * then the compiled-function registry ({@code _lookup}); built-in macros and special
 * forms exist only at compile time, so a computed argument sees functions only (literal
 * calls fold in {@link WasmSymbolApiCompiler}).</li>
 * </ul>
 *
 * The callers force {@code usesEval} so {@code _env_lookup}/{@code _lookup} have real
 * bodies; when none of these built-ins appear the helpers are still emitted (fixed
 * function indices) but only reference stubs.
 */
final class WasmSymbolApiRuntimeBuilder {

	private WasmSymbolApiRuntimeBuilder() {
	}

	/** {@code _make_symbol(str) -> (ref null eq)}: heap copy of {@code #:} + content. */
	static byte[] buildMakeSymbol() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int STR = 0, LEN = 1, START = 2, K = 3, ARR = 4;
		// three i32 locals + one $str_bytes ref (the content read source)
		w.write(2);
		w.writeUnsignedLeb128(3);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		// arr = STR.data; len = content length (the name minus its surrounding quotes)
		get(w, STR);
		WasmEmitHelper.emitStrBytesArray(w);
		set(w, ARR);
		get(w, STR);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(1);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		set(w, LEN);
		// start = mem[HEAP_PTR_ADDR]; ensure start + len + 2 fits
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, START);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, START);
			get(w, LEN);
			w.write(Instruction.I32_ADD);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
		});
		// mem[start] = '#'; mem[start+1] = ':'
		get(w, START);
		i32(w, '#');
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, START);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		i32(w, ':');
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		// for k in 0..len: mem[start+2+k] = mem[off+k]
		i32(w, 0);
		set(w, K);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, K);
		get(w, LEN);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(1);
		get(w, START);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		get(w, K);
		w.write(Instruction.I32_ADD);
		get(w, ARR);
		i32(w, 1);
		get(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, K);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.END); // loop
		w.write(Instruction.END); // block
		// HEAP_PTR is NOT advanced (a stack pop): _str_fresh copies the #:name bytes into
		// a
		// fresh GC array and stamps a unique counter id, so each make-symbol is a
		// distinct
		// uninterned symbol (eq only to itself) even as the scratch offset is reused.
		// return _str_fresh(start, len + 2)
		get(w, START);
		get(w, LEN);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrFreshCall(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * {@code _intern_sym(str) -> (ref null eq)}: canonical symbol via {@code _intern}.
	 * The spelling {@code NIL} names the {@code nil} singleton -- the null ref, not a
	 * symbol struct -- so the interned offset is compared against NIL's, the way the
	 * reader's symbol path does; {@code T} needs no arm, since {@code t} IS the interned
	 * symbol {@code "T"}. The empty name is {@link LispSymbol#CL_USER_EMPTY_NAME}, so
	 * that no symbol has no byte for the unguarded first-byte tests that tell it from a
	 * string, and that spelling frames a name starting with a double quote.
	 * @param nilOffset the string-table offset of {@code NIL} in the runtime intern
	 * table, or -1 when the program never interns (the body is then unreachable and stays
	 * the plain canonicalization)
	 * @param emptyNameOffset the string-table offset of the empty name's spelling, under
	 * the same condition
	 * @param internBase the address of the compile-time intern table, where a qualified
	 * name answers the program's symbol of either colon spelling
	 * ({@code compiler.DesignatorSpellings.symbolTakesOther}), or -1 where no name needs
	 * it
	 */
	static byte[] buildInternSym(int nilOffset, int emptyNameOffset, int internBase) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int STR = 0, OFF = 1, LEN = 2, K = 3, STEP = 4;
		boolean otherSpelling = internBase >= 0;
		w.write(1);
		w.writeUnsignedLeb128(otherSpelling ? 4 : 2);
		w.write(Type.I32);
		if (otherSpelling) {
			w.write(Instruction.LOOP, 0x40); // the other spelling, then the given one
		}
		// Copy the string's bytes into linear scratch at HEAP_PTR (not advanced here).
		// The
		// bytes live on the GC heap, so _str_to_mem bridges them into the linear range
		// _intern reads. off = HEAP_PTR ; len = _str_to_mem(str, off) - 2 (bare content).
		get(w, STR);
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(OFF);
		WasmEmitHelper.emitStrToMemCall(w);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		set(w, LEN);
		// off = off + 1 (skip the opening quote -> the bare content start)
		get(w, OFF);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		set(w, OFF);
		if (emptyNameOffset >= 0) {
			// A name starting with a double quote is framed by the empty name's spelling,
			// as a bare one would be a string (LispSymbol.clUserSpelling), and the empty
			// name, whose content starts with the closing quote, is that spelling: the
			// content once more, a qualifier up, and the qualifier in front of it.
			int prefix = LispSymbol.CL_USER_EMPTY_NAME.length();
			get(w, OFF);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, '"');
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			get(w, STR);
			get(w, OFF);
			i32(w, prefix - 1);
			w.write(Instruction.I32_ADD);
			WasmEmitHelper.emitStrToMemCall(w);
			i32(w, prefix - 2);
			w.write(Instruction.I32_ADD);
			set(w, LEN);
			get(w, OFF);
			i32(w, emptyNameOffset);
			i32(w, prefix);
			w.write(Instruction.MISC_PREFIX);
			w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
			w.write(0x00, 0x00);
			w.write(Instruction.END);
		}
		if (otherSpelling) {
			emitOtherSpelling(w, OFF, LEN, K, STEP, internBase);
			w.write(Instruction.END); // loop
		}
		// struct.new string(_intern(off, len), len): _intern compacts the token down to
		// the stable pool at HEAP_PTR on a miss (advancing HEAP_PTR permanently) or
		// returns
		// an existing offset on a hit, so the interned symbol keeps a stable id (eq
		// across
		// occurrences) even though the scratch it was copied into is reused.
		get(w, OFF);
		get(w, LEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(OFF);
		if (nilOffset >= 0) {
			// off == NIL's offset -> the null ref
			i32(w, nilOffset);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.IF, 0x40);
			emitNull(w);
			w.write(Instruction.RETURN);
			w.write(Instruction.END);
			get(w, OFF);
		}
		get(w, LEN);
		WasmEmitHelper.emitStrBuildCall(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Makes the name at (OFF, LEN) {@code PKG::NAME} where it is {@code PKG:NAME}, and
	 * the other way round, where that other name is one of the program's: {@code _intern}
	 * answers its address among the compile-time strings, which lie below their table at
	 * {@code internBase}, the run-time ones above it. Else branches back for the name as
	 * given, which building the other one overwrote. K is past any name's end by then, so
	 * the pass after tries none, and a keyword's colon is no qualifier's.
	 */
	private static void emitOtherSpelling(WasmWriter w, int OFF, int LEN, int K, int STEP, int internBase) {
		// k = the first colon; none within the name is the way out
		w.write(Instruction.LOOP, 0x40);
		get(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(K);
		get(w, LEN);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		get(w, OFF);
		get(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(1);
		// PKG and its colon move up over a second colon, or down over the opening quote:
		// the other name starts at off + step
		i32(w, 1);
		i32(w, -1);
		get(w, OFF);
		get(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x01);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.SELECT);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(STEP);
		get(w, OFF);
		w.write(Instruction.I32_ADD);
		get(w, OFF);
		get(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00, 0x00);
		get(w, OFF);
		get(w, STEP);
		w.write(Instruction.I32_ADD);
		get(w, LEN);
		get(w, STEP);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(LEN);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(K);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(OFF);
		i32(w, internBase);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(2);
		w.write(Instruction.END); // if
		w.write(Instruction.END); // loop
	}

	/**
	 * {@code _sym_name(sym) -> (ref null eq)}: a symbol's name as ONE object per name,
	 * the one an equal literal is -- its framed spelling ({@code _princ_to_str})
	 * canonicalized through {@code _intern}, which answers a literal's string-table
	 * offset on a hit and a stable pool offset on a miss, and that offset is the string's
	 * id. A framed spelling starts with a double quote, which no symbol's does, so it
	 * never meets a symbol in the table.
	 * <p>
	 * With a cache, the name is remembered by its symbol: a {@code TYPE_HASH_BUCKETS} of
	 * {@link #SYMBOL_NAME_CACHE_SLOTS} (symbol, name) pairs, direct-mapped by the
	 * symbol's id and created on the first call, so a symbol asked again answers the
	 * object it answered before with no rendering and no lookup. A pair matches a symbol
	 * with the same id, which is what {@code eq} compares. GC memory, so the linear heap
	 * and its per-call resets never see it.
	 * @param internLive whether the module carries the real {@code _intern}; without it
	 * the name is the fresh spelling (no site sets the flag then, so nothing calls this)
	 * @param cache the global holding the cache, -1 for none
	 */
	static byte[] buildSymbolName(boolean internLive, int cache) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int SYM = 0, OFF = 1, LEN = 2, SLOT = 3, TABLE = 4, STR = 5, KEY = 6, NAME = 7;
		if (!internLive) {
			w.write(0);
			get(w, SYM);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_PRINC_TO_STR);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		if (cache < 0) {
			w.write(1);
			w.writeUnsignedLeb128(2);
			w.write(Type.I32);
			emitCanonicalName(w, SYM, OFF, LEN);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		w.write(4);
		w.writeUnsignedLeb128(3);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(2);
		w.writeRefType(true, Type.EQ.code());
		// if (sym is a string: every symbol but nil) {
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.IF, 0x40);
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		set(w, STR);
		// table = cache, made on the first call
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(cache);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		i32(w, SYMBOL_NAME_CACHE_SLOTS * 2);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(cache);
		w.write(Instruction.END);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(cache);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		set(w, TABLE);
		// slot = (id * golden >>> (32 - bits)) * 2: the pair's first element
		get(w, STR);
		structGetString(w, 0);
		i32(w, 0x9E3779B1);
		w.write(Instruction.I32_MUL);
		i32(w, 32 - Integer.numberOfTrailingZeros(SYMBOL_NAME_CACHE_SLOTS));
		w.write(Instruction.I32_SHR_U);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		set(w, SLOT);
		w.write(Instruction.BLOCK, 0x40); // miss
		// a string with the symbol's id: the symbol under eq
		get(w, TABLE);
		get(w, SLOT);
		arrayGetBuckets(w);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(KEY);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(0);
		get(w, KEY);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		structGetString(w, 0);
		get(w, STR);
		structGetString(w, 0);
		w.write(Instruction.I32_NE);
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(0);
		get(w, TABLE);
		get(w, SLOT);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		arrayGetBuckets(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // miss
		// table[slot] = sym ; table[slot + 1] = name ; return name
		emitCanonicalName(w, SYM, OFF, LEN);
		set(w, NAME);
		get(w, TABLE);
		get(w, SLOT);
		get(w, STR);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, TABLE);
		get(w, SLOT);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		get(w, NAME);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
		get(w, NAME);
		w.write(Instruction.RETURN);
		w.write(Instruction.END); // a string
		// nil
		emitCanonicalName(w, SYM, OFF, LEN);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** The (symbol, name) pairs {@code _sym_name}'s cache holds: a power of two. */
	static final int SYMBOL_NAME_CACHE_SLOTS = 1024;

	// Pushes sym's name canonicalized: struct.new string(_intern(off, len), len) over
	// its framed spelling copied to HEAP_PTR (the scratch _intern reads, not advanced
	// here).
	private static void emitCanonicalName(WasmWriter w, int sym, int off, int len) {
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, off);
		get(w, sym);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_PRINC_TO_STR);
		get(w, off);
		WasmEmitHelper.emitStrToMemCall(w);
		set(w, len);
		get(w, off);
		get(w, len);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		get(w, len);
		WasmEmitHelper.emitStrBuildCall(w);
	}

	private static void structGetString(WasmWriter w, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(field);
	}

	private static void arrayGetBuckets(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
	}

	/**
	 * {@code _boundp(sym) -> (ref null eq)}.
	 * @param tOffset the string-table offset of the symbol {@code t}
	 */
	static byte[] buildBoundp(int tOffset) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int SYM = 0, OFF = 1;
		w.write(1);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		emitSelfBoundChecks(w, SYM, OFF, tOffset, () -> {
			emitTrue(w, tOffset);
			w.write(Instruction.RETURN);
		}, () -> {
			emitTrue(w, tOffset);
			w.write(Instruction.RETURN);
		}, () -> {
			emitNull(w);
			w.write(Instruction.RETURN);
		});
		// _env_lookup(off, GLOBAL_ENV) != null -> t
		get(w, OFF);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitTrue(w, tOffset);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * {@code _symbol_value(sym) -> (ref null eq)}: an unbound variable signals the
	 * report's {@code unbound-variable}, and traps outside EH mode, where nothing could
	 * catch it.
	 * @param tOffset the string-table offset of the symbol {@code t}
	 * @param unbound what an unbound variable throws, or null outside EH mode
	 */
	static byte[] buildSymbolValue(int tOffset, WasmRuntimeBuilder.@Nullable UnboundVariableReport unbound) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int SYM = 0, OFF = 1, PAIR = 2, MSG = 3;
		if (unbound != null) {
			w.write(2);
			w.writeUnsignedLeb128(1);
			w.write(Type.I32);
			w.writeUnsignedLeb128(2);
			w.writeRefType(true, Type.EQ.code());
		}
		else {
			w.write(1);
			w.writeUnsignedLeb128(1);
			w.write(Type.I32);
		}
		emitSelfBoundChecks(w, SYM, OFF, tOffset, () -> {
			emitNull(w);
			w.write(Instruction.RETURN);
		}, () -> {
			get(w, SYM);
			w.write(Instruction.RETURN);
		}, () -> w.write(Instruction.UNREACHABLE));
		// pair = _env_lookup(off, GLOBAL_ENV); null -> unbound; else (cdr pair)
		int pair = unbound != null ? PAIR : SYM;
		get(w, OFF);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_ENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		set(w, pair);
		get(w, pair);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		if (unbound != null) {
			unbound.emitThrow(w, SYM, MSG);
		}
		else {
			w.write(Instruction.UNREACHABLE);
		}
		w.write(Instruction.END);
		get(w, pair);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * With a new binding on the stack: it joins {@code $fenv} and, in a module with
	 * cells, its name's cell.
	 */
	private static void emitPrependBinding(WasmWriter w, boolean identityHash, int bindLocal, int offLocal,
			int publishFuncIndex) {
		if (publishFuncIndex >= 0) {
			w.write(Instruction.TEE_LOCAL);
			w.writeUnsignedLeb128(bindLocal);
		}
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		WasmEmitHelper.emitNewCons(w, identityHash);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		if (publishFuncIndex >= 0) {
			get(w, offLocal);
			get(w, bindLocal);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(publishFuncIndex);
			w.write(Instruction.DROP);
		}
	}

	/** {@code _fboundp(sym) -> (ref null eq)}: GLOBAL_FENV, then the defun registry. */
	static byte[] buildFboundp(int tOffset) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int SYM = 0, OFF = 1, BIND = 2;
		w.write(2);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		// nil or a non-string value is not a function name
		get(w, SYM);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// off = struct.get string 0
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(0);
		set(w, OFF);
		// bind = _env_lookup(off, GLOBAL_FENV). A binding decides the answer on its own:
		// fmakunbound leaves a TOMBSTONE here (cdr nil) that must SHADOW the compiled
		// registry probed below, or a retired name would answer t again.
		get(w, OFF);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		set(w, BIND);
		get(w, BIND);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, BIND);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitTrue(w, tOffset);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// _lookup(off) != -1 -> t
		get(w, OFF);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LOOKUP);
		i32(w, -1);
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		emitTrue(w, tOffset);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		emitNull(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * {@code _fmakunbound(sym) -> (ref null eq)}: installs a TOMBSTONE binding (cdr nil)
	 * for the name in the runtime function namespace {@code GLOBAL_FENV}, which is probed
	 * before the compiled-function registry -- so every LATE-bound reference sees the
	 * name undefined again, while a call site the compiler already bound directly keeps
	 * working (eager compilation cannot be undone). Returns the symbol, like CL. A new
	 * binding goes to the name's cell ({@link WasmFunctionCells}).
	 */
	static byte[] buildFmakunbound(boolean identityHash, int publishFuncIndex) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int SYM = 0, OFF = 1, BIND = 2;
		w.write(2);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		// nil or a non-string value names no function: hand it back untouched
		get(w, SYM);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitNull(w);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, SYM);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// off = struct.get string 0
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(0);
		set(w, OFF);
		// bind = _env_lookup(off, GLOBAL_FENV)
		get(w, OFF);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		set(w, BIND);
		get(w, BIND);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		// $fenv = cons(cons(sym, nil), $fenv)
		get(w, SYM);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, identityHash);
		emitPrependBinding(w, identityHash, BIND, OFF, publishFuncIndex);
		w.write(Instruction.ELSE);
		// bind.cdr = nil
		get(w, BIND);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		emitNull(w);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		get(w, SYM);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * {@code _set_symbol_function(sym, value) -> (ref null eq)}: the write-side twin of
	 * {@code _fmakunbound} -- stores {@code value} into the name's {@code GLOBAL_FENV}
	 * binding (mutating an existing cell, else prepending a fresh one), so every
	 * LATE-bound reference (and the setf-only-alias forwarder's {@code %fenv-function}
	 * read) resolves to it. Returns the value, the {@code setf} result. A nil or
	 * non-string name is lenient (the value is handed back untouched), like
	 * {@code _fmakunbound}'s non-name tolerance. A new binding goes to the name's cell
	 * ({@link WasmFunctionCells}).
	 */
	static byte[] buildSetSymbolFunction(boolean identityHash, int publishFuncIndex) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		final int SYM = 0, VALUE = 1, OFF = 2, BIND = 3;
		w.write(2);
		w.writeUnsignedLeb128(1);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());
		get(w, SYM);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		get(w, VALUE);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		get(w, VALUE);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// off = struct.get string 0 (the canonical string-table offset _env_lookup keys
		// on; a quoted literal name is interned by construction)
		get(w, SYM);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(0);
		set(w, OFF);
		// bind = _env_lookup(off, GLOBAL_FENV)
		get(w, OFF);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(WasmLispCompiler.GLOBAL_FENV);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_ENV_LOOKUP);
		set(w, BIND);
		get(w, BIND);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		// $fenv = cons(cons(sym, value), $fenv)
		get(w, SYM);
		get(w, VALUE);
		WasmEmitHelper.emitNewCons(w, identityHash);
		emitPrependBinding(w, identityHash, BIND, OFF, publishFuncIndex);
		w.write(Instruction.ELSE);
		// bind.cdr = value
		get(w, BIND);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CONS);
		get(w, VALUE);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		get(w, VALUE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits the shared boundp/symbol-value prologue: {@code onNil} runs for nil,
	 * {@code onSelf} for {@code t} and keywords, {@code onOther} for a non-string value;
	 * each must leave the function (return or trap). Falls through with the symbol's
	 * string-table offset stored in {@code offSlot}.
	 */
	private static void emitSelfBoundChecks(WasmWriter w, int symSlot, int offSlot, int tOffset, Runnable onNil,
			Runnable onSelf, Runnable onOther) {
		get(w, symSlot);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		onNil.run();
		w.write(Instruction.END);
		get(w, symSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		onOther.run();
		w.write(Instruction.END);
		// off = struct.get string 0
		get(w, symSlot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_STRING);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STRING);
		w.writeUnsignedLeb128(0);
		set(w, offSlot);
		// the symbol t (shared literal offset) is self-bound
		get(w, offSlot);
		i32(w, tOffset);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		onSelf.run();
		w.write(Instruction.END);
		// a keyword (first content byte ':') is self-bound
		get(w, symSlot);
		WasmEmitHelper.emitStrBytesArray(w);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		onSelf.run();
		w.write(Instruction.END);
	}

	private static void emitTrue(WasmWriter w, int tOffset) {
		i32(w, tOffset);
		i32(w, 1);
		WasmEmitHelper.emitStrBuildCall(w);
	}

	private static void emitNull(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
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

}
