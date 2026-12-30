package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.KeyDispatch;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import org.jspecify.annotations.Nullable;

/**
 * A chain over integer or character keys ({@link KeyDispatch}) as a {@code br_table}: the
 * variable read once as an i31, or as a character's code (anything else goes straight to
 * the miss), the key less the smallest one indexing a table of the arms' blocks. A
 * chain's arm was a test a key -- the variable, the boxed key, {@code ref.eq} and the
 * {@code if} around the arm, some 11 B -- where a table's is a label a key between the
 * smallest and the largest, and a block around the arm, three bytes and a {@code br} out.
 *
 * <pre>
 * block $out (result eqref)          ;; void for effect
 *   block $a_{n-1} .. block $a_0
 *     block $miss
 *       v ref.test i31  i32.eqz  br_if $miss
 *       v ref.cast i31  i31.get_s  [i32.const LO i32.sub]
 *       br_table (key - LO -> $a_i, a hole -> $miss) $miss
 *     end  MISS  br $out              ;; return where the dispatch is the function's value
 *   end  ARM_0  br $out
 *   ..
 *   end  ARM_{n-1}                    ;; the last falls through
 * end
 * </pre>
 *
 * The miss is the innermost block, so that a hole of the table -- most of a sparse one's
 * labels -- is the one-byte label 0; the arms of the most keys are the next, one-byte
 * labels up to 127. Taken only where its bytes are fewer than the chain's: the chain's
 * are counted short (a key boxed as a {@code global.get} of a hoisted constant,
 * {@code WasmSharedConstants}), the table's as written. The smallest key is no address
 * ({@link WasmEmitHelper#number}): the tree shaker keeps a string-blob range any other
 * surviving {@code i32.const} lands in. Only a variable in a plain local or in an unboxed
 * one of 32 bits and no shadow, whose slot less the smallest key is the index with no
 * test in front (a chain over it compares the slot with each key,
 * {@link WasmEmitHelper#tryEmitDirectComparison}); a cell, a capture, a global or any
 * other unboxed local reads otherwise.
 * <p>
 * At the levels that give up speed for size, keys too spread for a table are searched:
 * each less the smallest in three bytes of the data, in order, halved by a loop to the
 * key's place, and the places a table of the arms' blocks -- some five bytes a key where
 * a test was eleven, taken where fewer bytes than the chain, the data counted as written.
 * The table's address is the one {@code i32.const} of the two reads, what keeps its bytes
 * through the data's shake; every other constant is an {@code i64}.
 *
 * <pre>
 * block $out
 *   lo = N  v ref.test i31
 *   if  v ref.cast i31  i31.get_s  i64.extend_i32_s  [i64.const LO  i64.sub]  local.set $k
 *       lo = 0  hi = N
 *       loop  mid = (lo + hi) >> 1  if mid != lo:  (KEY[mid] > $k ? hi : lo) = mid  br 1  end end
 *       KEY[lo] != $k:  lo = N
 *   end
 *   block $a_{n-1} .. block $a_0  block $miss
 *       lo  i32.wrap_i64  br_table (place -> $a_i) $miss
 * </pre>
 *
 * The search stands in front of the blocks, so the index is a local's read and the arms,
 * where each leaves the function, a table of functions
 * ({@code .kb/optimize-dead-code-elimination.md}, "The arms of a dispatch, a table of
 * functions").
 */
final class WasmKeyDispatchCompiler {

	/** The fewest arms a table is weighed for: below, the chain is always smaller. */
	static final int MIN_ARMS = 3;

	/** The most labels a table holds: past it, the keys are too spread for one. */
	static final int MAX_SPAN = 1 << 16;

	/** The bytes of a searched key in the data: the key less the smallest. */
	private static final int KEY_BYTES = 3;

	/** How a chain is compiled: a table over the keys, or a search of the keys. */
	private enum Form {

		TABLE, SEARCH

	}

	private WasmKeyDispatchCompiler() {
	}

	/**
	 * The dispatch {@code cons} heads when a table is fewer bytes than its chain, else
	 * null: not in state-machine mode (an async body routes every {@code if} through its
	 * resume states), the keys fixnums an i31 holds.
	 * @param cons an {@code if} form
	 * @param ctx the function context
	 * @param tail whether the dispatch's value is the function's result
	 * @return the dispatch to compile, or null
	 */
	static @Nullable KeyDispatch match(LispCons cons, WasmLispCompiler.Ctx ctx, boolean tail) {
		if (ctx.asyncResume != null || ctx.keyChainsWeighed.contains(cons)) {
			return null;
		}
		KeyDispatch d = KeyDispatch.match(cons);
		if (d == null) {
			return null;
		}
		if (d.levels() > 1) {
			// the rest of the chain is weighed with it: a level below is never weighed
			// again, which would be a walk of the chain a level
			LispVal level = cons;
			for (int i = 0; i < d.levels() && level instanceof LispCons each; i++) {
				if (i > 0) {
					ctx.keyChainsWeighed.add(each);
				}
				List<LispVal> parts = each.toList();
				level = parts.size() > 3 ? parts.get(3) : null;
			}
		}
		int slot = plainLocal(d, ctx);
		WasmIntFusionCompiler.RawLocal raw = slot < 0 ? rawLocal(d, ctx) : null;
		if (d.arms().size() < MIN_ARMS || slot < 0 && raw == null) {
			return null;
		}
		long lo = Long.MAX_VALUE;
		long hi = Long.MIN_VALUE;
		for (long[] keys : d.keys()) {
			for (long key : keys) {
				if (key < WasmBignumRuntimeBuilder.I31_MIN || key > WasmBignumRuntimeBuilder.I31_MAX) {
					return null;
				}
				lo = Math.min(lo, key);
				hi = Math.max(hi, key);
			}
		}
		return form(d, ctx, slot, raw, lo, hi, tail) != null ? d : null;
	}

	/**
	 * How the dispatch is fewer bytes than its chain, or null where it is not: a table
	 * over the keys, else at the size levels a search of the keys written in the data.
	 */
	private static @Nullable Form form(KeyDispatch d, WasmLispCompiler.Ctx ctx, int slot,
			WasmIntFusionCompiler.@Nullable RawLocal raw, long lo, long hi, boolean tail) {
		int chain = raw != null ? rawChainBytes(d) : chainBytes(d, slot, ctx.optimize.prefersSizeOverSpeed());
		boolean returns = returns(ctx, tail);
		if (hi - lo + 1 <= MAX_SPAN && tableBytes(d, slot, raw != null, lo, hi, returns) < chain) {
			return Form.TABLE;
		}
		if (raw == null && ctx.optimize.prefersSizeOverSpeed() && hi - lo < 1L << (8 * KEY_BYTES)
				&& searchBytes(d, slot, lo, returns) < chain) {
			return Form.SEARCH;
		}
		return null;
	}

	/**
	 * Emits the dispatch {@link #match} took.
	 * @param d the dispatch
	 * @param ctx the function context, its tail marker already consumed
	 * @param tail whether the dispatch's value is the function's result (its arms and
	 * miss are in tail position)
	 * @param value whether the value is wanted; for effect, every arm and the miss
	 * compile for effect and the blocks are void
	 */
	static void compile(KeyDispatch d, WasmLispCompiler.Ctx ctx, boolean tail, boolean value) {
		int slot = plainLocal(d, ctx);
		WasmIntFusionCompiler.RawLocal raw = slot < 0 ? rawLocal(d, ctx) : null;
		List<Integer> order = order(d);
		int n = order.size();
		long lo = Long.MAX_VALUE;
		long hi = Long.MIN_VALUE;
		for (long[] keys : d.keys()) {
			for (long key : keys) {
				lo = Math.min(lo, key);
				hi = Math.max(hi, key);
			}
		}
		Map<Long, Integer> labels = labels(d, order);
		boolean returns = returns(ctx, tail);
		boolean searched = form(d, ctx, slot, raw, lo, hi, tail) == Form.SEARCH;
		ctx.writer.write(Instruction.BLOCK);
		if (value) {
			ctx.writer.writeRefType(true, Type.EQ);
		}
		else {
			ctx.writer.write(0x40);
		}
		ctx.wasmCtrlDepth++;
		int saved = ctx.nextI64Local;
		long[] keys = searched ? sortedKeys(d) : new long[0];
		int place = searched ? emitSearch(d, ctx, slot, keys, lo) : -1;
		for (int i = 0; i <= n; i++) {
			// the arms' blocks, the miss's innermost
			ctx.writer.write(Instruction.BLOCK, 0x40);
			ctx.wasmCtrlDepth++;
		}
		ctx.stringTable.addKeyedDispatch(searched ? keys.length : (int) (hi - lo + 1));
		if (searched) {
			// the place found, the keys' count for a miss: the table's default
			getI64(ctx, place);
			ctx.writer.write(Instruction.I32_WRAP_I64);
			ctx.nextI64Local = saved;
			ctx.writer.write(Instruction.BR_TABLE);
			ctx.writer.writeUnsignedLeb128(keys.length);
			for (long key : keys) {
				ctx.writer.writeUnsignedLeb128(Objects.requireNonNull(labels.get(key)));
			}
		}
		else {
			if (raw != null) {
				// the slot less the smallest key, its low 32 bits: no two integers of
				// 32 bits less a fixnum share them, so what is no key is no label
				getI64(ctx, raw.i64Slot());
				if (lo != 0) {
					ctx.writer.write(Instruction.I64_CONST);
					ctx.writer.writeSignedLeb128(lo);
					ctx.writer.write(Instruction.I64_SUB);
				}
				ctx.writer.write(Instruction.I32_WRAP_I64);
			}
			else {
				emitIsKeyed(d, ctx, slot);
				ctx.writer.write(Instruction.I32_EQZ);
				ctx.writer.write(Instruction.BR_IF);
				ctx.writer.writeUnsignedLeb128(0);
				emitKeyOf(d, ctx, slot);
				if (lo != 0) {
					WasmEmitHelper.number(ctx, (int) lo);
					ctx.writer.write(Instruction.I32_SUB);
				}
			}
			ctx.writer.write(Instruction.BR_TABLE);
			ctx.writer.writeUnsignedLeb128((int) (hi - lo + 1));
			for (long key = lo; key <= hi; key++) {
				Integer label = labels.get(key);
				ctx.writer.writeUnsignedLeb128(label != null ? label : 0);
			}
		}
		ctx.writer.writeUnsignedLeb128(0);
		for (int i = -1; i < n; i++) {
			// the block of the miss (-1) or of the arm i ends: its form, then out of the
			// blocks still open and the dispatch's
			ctx.wasmCtrlDepth--;
			ctx.writer.write(Instruction.END);
			emitArm(i < 0 ? d.miss() : d.arms().get(order.get(i)), ctx, tail, value);
			if (i < n - 1) {
				if (returns) {
					ctx.writer.write(Instruction.RETURN);
				}
				else {
					ctx.writer.write(Instruction.BR);
					ctx.writer.writeUnsignedLeb128(n - 1 - i);
				}
			}
		}
		ctx.wasmCtrlDepth--;
		ctx.writer.write(Instruction.END);
	}

	/**
	 * In front of the arms' blocks: the place of the subject among the sorted keys
	 * written in the data, in an i64 local whose index this answers; the keys' count --
	 * the table's default, the miss -- for a subject that is no fixnum or character or
	 * none of the keys.
	 */
	private static int emitSearch(KeyDispatch d, WasmLispCompiler.Ctx ctx, int slot, long[] keys, long lo) {
		byte[] table = new byte[keys.length * KEY_BYTES + 1];
		for (int i = 0; i < keys.length; i++) {
			long key = keys[i] - lo;
			for (int b = 0; b < KEY_BYTES; b++) {
				table[i * KEY_BYTES + b] = (byte) (key >>> 8 * b);
			}
		}
		// the last key's four-byte read reads one byte past it
		int address = ctx.stringTable.appendShakeableBlob(table);
		int key = ctx.allocI64Temp();
		int first = ctx.allocI64Temp();
		int past = ctx.allocI64Temp();
		int mid = ctx.allocI64Temp();
		am.ik.wasm.WasmWriter w = ctx.writer;
		i64Const(ctx, keys.length);
		setI64(ctx, first);
		emitIsKeyed(d, ctx, slot);
		w.write(Instruction.IF, 0x40);
		emitKeyOf(d, ctx, slot);
		w.write(Instruction.I64_EXTEND_S_I32);
		if (lo != 0) {
			i64Const(ctx, lo);
			w.write(Instruction.I64_SUB);
		}
		setI64(ctx, key);
		i64Const(ctx, 0);
		setI64(ctx, first);
		i64Const(ctx, keys.length);
		setI64(ctx, past);
		w.write(Instruction.LOOP, 0x40);
		getI64(ctx, first);
		getI64(ctx, past);
		w.write(Instruction.I64_ADD);
		i64Const(ctx, 1);
		w.write(Instruction.I64_SHR_U);
		w.write(Instruction.TEE_LOCAL);
		ctx.writeI64LocalIndex(mid);
		getI64(ctx, first);
		w.write(Instruction.I64_NE);
		w.write(Instruction.IF, 0x40);
		pushKey(ctx, address, mid);
		getI64(ctx, key);
		w.write(Instruction.I64_GT_S);
		w.write(Instruction.IF, 0x40);
		getI64(ctx, mid);
		setI64(ctx, past);
		w.write(Instruction.ELSE);
		getI64(ctx, mid);
		setI64(ctx, first);
		w.write(Instruction.END);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		pushKey(ctx, address, first);
		getI64(ctx, key);
		w.write(Instruction.I64_NE);
		w.write(Instruction.IF, 0x40);
		i64Const(ctx, keys.length);
		setI64(ctx, first);
		w.write(Instruction.END);
		w.write(Instruction.END);
		return first;
	}

	// Whether the subject a local holds can be a key: a fixnum, or a character.
	private static void emitIsKeyed(KeyDispatch d, WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		if (d.characters()) {
			ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
		}
		else {
			ctx.writer.writeHeapType(Type.I31);
		}
	}

	// The key such a subject is, as an i32: the fixnum, or the character's code.
	private static void emitKeyOf(KeyDispatch d, WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writer.writeUnsignedLeb128(slot);
		if (d.characters()) {
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			ctx.writer.writeHeapType(WasmLispCompiler.TYPE_CHAR);
			ctx.writer.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
			ctx.writer.writeUnsignedLeb128(WasmLispCompiler.TYPE_CHAR);
			ctx.writer.writeUnsignedLeb128(0);
		}
		else {
			WasmEmitHelper.castI31GetS(ctx);
		}
	}

	// The key of a place a local holds: four bytes at TABLE + place * 3, the last masked
	// off.
	private static void pushKey(WasmLispCompiler.Ctx ctx, int table, int place) {
		ctx.writer.write(Instruction.I32_CONST);
		ctx.writer.writeSignedLeb128(table);
		getI64(ctx, place);
		i64Const(ctx, KEY_BYTES);
		ctx.writer.write(Instruction.I64_MUL);
		ctx.writer.write(Instruction.I32_WRAP_I64);
		ctx.writer.write(Instruction.I32_ADD);
		ctx.writer.write(Instruction.I64_LOAD32_U, 0x00, 0x00);
		i64Const(ctx, (1L << 8 * KEY_BYTES) - 1);
		ctx.writer.write(Instruction.I64_AND);
	}

	private static void getI64(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.GET_LOCAL);
		ctx.writeI64LocalIndex(slot);
	}

	private static void setI64(WasmLispCompiler.Ctx ctx, int slot) {
		ctx.writer.write(Instruction.SET_LOCAL);
		ctx.writeI64LocalIndex(slot);
	}

	private static void i64Const(WasmLispCompiler.Ctx ctx, long value) {
		ctx.writer.write(Instruction.I64_CONST);
		ctx.writer.writeSignedLeb128(value);
	}

	/** Every key of the dispatch, ascending. */
	private static long[] sortedKeys(KeyDispatch d) {
		int count = 0;
		for (long[] keys : d.keys()) {
			count += keys.length;
		}
		long[] all = new long[count];
		int at = 0;
		for (long[] keys : d.keys()) {
			for (long key : keys) {
				all[at++] = key;
			}
		}
		java.util.Arrays.sort(all);
		return all;
	}

	private static void emitArm(LispVal form, WasmLispCompiler.Ctx ctx, boolean tail, boolean value) {
		if (value) {
			ctx.tailPosition = tail;
			WasmExprCompiler.compileExpr(form, ctx);
		}
		else {
			WasmExprCompiler.compileForEffect(form, ctx);
		}
	}

	/**
	 * Whether an arm leaves by {@code return}, one byte, where a {@code br} out of the
	 * dispatch would take the value to the function's end: in tail position, outside any
	 * catch region (whose {@code try_table} a tail call keeps).
	 */
	private static boolean returns(WasmLispCompiler.Ctx ctx, boolean tail) {
		return tail && ctx.catchRegions == 0;
	}

	/**
	 * The local the subject is read from, where it is a plain one -- no cell, capture,
	 * global, special or unboxed local -- else -1.
	 */
	private static int plainLocal(KeyDispatch d, WasmLispCompiler.Ctx ctx) {
		String name = d.subject().name();
		Integer slot = ctx.locals.get(name);
		if (slot == null || ctx.boxedVars.contains(name) || ctx.rawLocals.containsKey(name)
				|| ctx.f64Locals.containsKey(name) || ctx.boundSpecials.contains(name)) {
			return -1;
		}
		return slot;
	}

	/**
	 * The unboxed local the subject is read from, where it has no shadow -- its slot an
	 * integer at every read -- and holds no more than 32 bits: less a fixnum, the
	 * smallest key, such a value is its low 32 bits and no other's, so the table's index
	 * is the slot's and what is no key lands on no key's label. Else null.
	 */
	private static WasmIntFusionCompiler.@Nullable RawLocal rawLocal(KeyDispatch d, WasmLispCompiler.Ctx ctx) {
		WasmIntFusionCompiler.RawLocal raw = ctx.rawLocals.get(d.subject().name());
		return raw != null && !d.characters() && !raw.shadowed() && raw.lo() >= Integer.MIN_VALUE
				&& raw.hi() <= Integer.MAX_VALUE ? raw : null;
	}

	/**
	 * The arms in the order their blocks are written, innermost first: the arms of most
	 * keys first, so that the most labels are the one-byte ones.
	 */
	private static List<Integer> order(KeyDispatch d) {
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < d.arms().size(); i++) {
			order.add(i);
		}
		order.sort((a, b) -> Integer.compare(d.keys().get(b).length, d.keys().get(a).length));
		return Collections.unmodifiableList(order);
	}

	/**
	 * Each key's label: the depth of its arm's block where the table branches, past the
	 * miss's.
	 */
	private static Map<Long, Integer> labels(KeyDispatch d, List<Integer> order) {
		Map<Long, Integer> labels = new HashMap<>();
		for (int i = 0; i < order.size(); i++) {
			for (long key : d.keys().get(order.get(i))) {
				labels.put(key, i + 1);
			}
		}
		return labels;
	}

	/** The bytes of {@link #compile}'s own instructions, the arms' and the miss's not. */
	private static int tableBytes(KeyDispatch d, int slot, boolean raw, long lo, long hi, boolean returns) {
		List<Integer> order = order(d);
		int n = order.size();
		int read = 1 + unsignedLebBytes(slot);
		int bytes = 2 + 2 * (n + 1);
		if (raw) {
			// an i64 local's index counted as two bytes
			bytes += 1 + 2 + 1 + (lo != 0 ? 1 + signedLebBytes(lo) + 1 : 0);
		}
		else {
			bytes += read + 3 + 1 + 2;
			bytes += read + keyBytes(d);
			if (lo != 0) {
				bytes += 1 + signedLebBytes(lo) + 1;
			}
		}
		Map<Long, Integer> labels = labels(d, order);
		bytes += 1 + unsignedLebBytes(hi - lo + 1);
		for (long key = lo; key <= hi; key++) {
			Integer label = labels.get(key);
			bytes += label != null ? unsignedLebBytes(label) : 1;
		}
		bytes += 1;
		for (int i = -1; i < n; i++) {
			bytes += 1;
			if (i < n - 1) {
				bytes += returns ? 1 : 1 + unsignedLebBytes(n - 1 - i);
			}
		}
		return bytes + 1;
	}

	/**
	 * The bytes of {@link #compile}'s own instructions searching the keys, the arms' and
	 * the miss's not, and the keys' bytes in the data: an i64 local's index counted as
	 * two bytes, the table's address as four.
	 */
	private static int searchBytes(KeyDispatch d, int slot, long lo, boolean returns) {
		List<Integer> order = order(d);
		int n = order.size();
		Map<Long, Integer> labels = labels(d, order);
		long[] keys = sortedKeys(d);
		int read = 1 + unsignedLebBytes(slot);
		int local = 2;
		int count = 1 + signedLebBytes(keys.length);
		int key = 1 + 4 + local + 1 + 1 + 1 + 1 + 1 + 3 + 1 + 4 + 1;
		int bytes = 2 + 2 * (n + 1);
		bytes += count + 1 + local;
		bytes += read + 3 + 2;
		bytes += read + keyBytes(d) + 1;
		if (lo != 0) {
			bytes += 1 + signedLebBytes(lo) + 1;
		}
		bytes += 1 + local;
		bytes += 2 + 1 + local + count + 1 + local;
		bytes += 2 + 1 + local + 1 + local + 1 + 2 + 1 + 1 + local + 1 + local + 1 + 2;
		bytes += key + 1 + local + 1 + 2 + 1 + local + 1 + local + 1 + 1 + local + 1 + local + 1 + 2 + 1 + 1;
		bytes += key + 1 + local + 1 + 2 + count + 1 + local + 1 + 1;
		bytes += 1 + local + 1;
		bytes += 1 + unsignedLebBytes(keys.length);
		for (long each : keys) {
			bytes += unsignedLebBytes(Objects.requireNonNull(labels.get(each)));
		}
		bytes += 1;
		for (int i = -1; i < n; i++) {
			bytes += 1;
			if (i < n - 1) {
				bytes += returns ? 1 : 1 + unsignedLebBytes(n - 1 - i);
			}
		}
		return bytes + 1 + keys.length * KEY_BYTES + 1;
	}

	/** The bytes of {@link #emitKeyOf} behind the subject's read. */
	private static int keyBytes(KeyDispatch d) {
		return d.characters() ? 3 + 4 : 3 + 2;
	}

	/**
	 * The bytes of the chain's tests, counted short: each key the variable read, a boxed
	 * key of three bytes (a hoisted constant's {@code global.get}; {@code i32.const} and
	 * {@code ref.i31} are four or more) and {@code ref.eq}, or for a character the code
	 * and the call of {@code _chr_is}, in line the type test and the {@code if} around
	 * the code's read and compare; a further key of an arm's {@code or} the
	 * {@code if (result i32)}, {@code i32.const 1}, {@code else} and {@code end} around
	 * it; each arm the test's {@code i32.eqz} and the {@code if}, {@code else} and
	 * {@code end} around the arm.
	 */
	private static int chainBytes(KeyDispatch d, int slot, boolean size) {
		int read = 1 + unsignedLebBytes(slot);
		int test = read + 3 + 1;
		if (d.characters()) {
			test = read + 2 + 2 + (size ? 0 : 3 + 2 + read + 3 + 4 + 1 + 4);
		}
		return d.tests() * test + (d.tests() - d.levels()) * 6 + d.levels() * 5;
	}

	/**
	 * The bytes of the chain's tests over an unboxed local: each key the slot's read (an
	 * i64 local's index counted as two bytes), the key's {@code i64.const} and
	 * {@code i64.eq}; around them what {@link #chainBytes} counts.
	 */
	private static int rawChainBytes(KeyDispatch d) {
		int bytes = (d.tests() - d.levels()) * 6 + d.levels() * 5;
		for (long[] keys : d.keys()) {
			for (long key : keys) {
				bytes += 1 + 2 + 1 + signedLebBytes(key) + 1;
			}
		}
		return bytes;
	}

	private static int unsignedLebBytes(long value) {
		int bytes = 1;
		while ((value >>>= 7) != 0) {
			bytes++;
		}
		return bytes;
	}

	static int signedLebBytes(long value) {
		int bytes = 1;
		while (value < -64 || value > 63) {
			value >>= 7;
			bytes++;
		}
		return bytes;
	}

}
