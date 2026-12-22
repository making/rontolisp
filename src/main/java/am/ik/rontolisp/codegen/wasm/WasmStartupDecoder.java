package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispIntVector;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * The bodies the backend gives seven functions of a start-up image's decoder
 * ({@code eval/startup-image.lisp}) in the place of the ones their Lisp compiles to: the
 * number reader, the value reader, the three passes over the objects, the instances'
 * maker and the bytes themselves, which run once per byte, value and object of the image
 * as an instance starts. Compiled as Lisp at the size level each addition, comparison and
 * element read is a call of a generic helper; here a number is an {@code i32} or an
 * {@code i64} in a local, the bytes are read where they lie in the data, the vectors as
 * the arrays they are, and a cons, an instance's cells and a vector's elements are
 * written in place ({@code .kb/startup-image.md}, "The decoder's own bodies").
 *
 * <p>
 * <strong>The Lisp is the definition.</strong> Each body does what its {@code defun}
 * does, on the state the Lisp keeps in its globals, and calls the other functions of the
 * decoder as the Lisp does; a change of the format is a change of both. A body reads off
 * the {@code defun} what the image's writer left of it -- whether a value names strings
 * and hot objects past the constants, whether a kind the Lisp fills apart exists, which
 * tags the maker tells apart -- and is declined, the Lisp compiled as it is, where the
 * module is not the one the bodies are written for.
 */
final class WasmStartupDecoder {

	private WasmStartupDecoder() {
	}

	private static final String PREFIX = LispNames.STARTUP_IMAGE_PREFIX;

	private static final String NEXT = PREFIX + "NEXT";

	private static final String VALUE = PREFIX + "VALUE";

	private static final String CONSTANT = PREFIX + "CONSTANT";

	private static final String FAR = PREFIX + "FAR";

	private static final String MAKE = PREFIX + "MAKE";

	private static final String MAKE_ALL = PREFIX + "MAKE-ALL";

	private static final String FILL = PREFIX + "FILL";

	private static final String FILL_ALL = PREFIX + "FILL-ALL";

	private static final String FILL_TABLES = PREFIX + "FILL-TABLES";

	private static final String NEW = PREFIX + "NEW";

	private static final String DATA = PREFIX + "DATA";

	private static final String BYTES = PREFIX + "BYTES";

	private static final String AT = PREFIX + "AT";

	private static final String OBJECTS = PREFIX + "OBJECTS";

	private static final String ATOMS = PREFIX + "ATOMS";

	private static final String LAST = PREFIX + "LAST";

	private static final String LAST_STRING = PREFIX + "LAST-STRING";

	private static final String HOT = PREFIX + "HOT";

	// The kinds the passes handle themselves (startup-image.lisp, %startup-make and
	// %startup-fill-all).
	private static final int KIND_CONS = 0;

	private static final int KIND_VECTOR = 1;

	private static final int KIND_INSTANCE = 3;

	private static final int KIND_HASH_TABLE = 4;

	private static final int KIND_PACKED = 6;

	private static final int KIND_SHORT_VECTOR = 15;

	/** The abstract heap type of every array, whose length {@code array.len} reads. */
	private static final int ANY_ARRAY = 0x6A;

	// A value's two low bits, and the first number past the constants
	// (startup-image.lisp, %startup-value).
	private static final int FAR_FIRST = 5;

	/**
	 * The body of one of the decoder's functions, or null for any other function and
	 * where the module is not one the bodies are written for (the Lisp is compiled then).
	 * @param name the function's name
	 * @param params its parameters' count
	 * @param body its Lisp body, read for what the image's writer left of it
	 * @param bodies the body of another function of the program, or null for a name that
	 * is none
	 * @param ctx the compile context
	 * @return the code-section entry, the closure environment its parameter 0
	 */
	static byte @Nullable [] body(String name, int params, List<LispVal> body,
			Function<String, @Nullable List<LispVal>> bodies, WasmLispCompiler.Ctx ctx) {
		if (!name.startsWith(PREFIX) || ctx.reentrant || ctx.dynamic) {
			return null;
		}
		return switch (name) {
			case DATA -> bytesAddress(bodies, ctx) >= 0 ? data(body, ctx) : null;
			case NEXT -> params == 0 && globals(ctx, BYTES, AT) ? next(bytesAddress(bodies, ctx), ctx) : null;
			case VALUE -> params == 0 && globals(ctx, BYTES, AT, OBJECTS, ATOMS, LAST) && function(ctx, CONSTANT, 1)
					&& (!mentions(body, FAR) || globals(ctx, LAST_STRING, HOT))
							? value(mentions(body, FAR), bytesAddress(bodies, ctx), ctx) : null;
			case MAKE_ALL -> params == 5 && function(ctx, NEXT, 0) && function(ctx, MAKE, 2) ? makeAll(ctx) : null;
			case FILL_ALL -> params == 4 && function(ctx, NEXT, 0) && function(ctx, VALUE, 0)
					&& (!mentions(body, FILL) || function(ctx, FILL, 2)) ? fillAll(mentions(body, FILL), ctx) : null;
			case FILL_TABLES -> params == 4 && function(ctx, NEXT, 0) && function(ctx, VALUE, 0)
					? fillTables(mentions(body, VALUE), ctx) : null;
			case NEW -> params == 1 ? instance(body, bodies, ctx) : null;
			default -> null;
		};
	}

	private static boolean globals(WasmLispCompiler.Ctx ctx, String... names) {
		for (String name : names) {
			if (!ctx.globalIndices.containsKey(name) || ctx.dynSlots.containsKey(name)) {
				return false;
			}
		}
		return true;
	}

	private static boolean function(WasmLispCompiler.Ctx ctx, String name, int params) {
		WasmLispCompiler.WasmFunctionInfo function = ctx.functions.get(name);
		return function != null && function.paramCount() == params && !function.variadic();
	}

	/**
	 * Where the image's bytes lie in the data, or -1 where they are the vector the Lisp
	 * makes of them. They are read in place where {@code %startup-data} is the one
	 * literal of octets and the number reader is the body here, so that nothing reads
	 * {@code %startup-bytes}: the literal's octets are placed once, the constant in each
	 * reader's body their citation (an address boxed at once is none: a fixnum, which
	 * keeps no data). The number reader, the value reader and {@code %startup-data} ask
	 * alike.
	 */
	private static int bytesAddress(Function<String, @Nullable List<LispVal>> bodies, WasmLispCompiler.Ctx ctx) {
		List<LispVal> data = bodies.apply(DATA);
		if (data == null || !function(ctx, DATA, 0) || !function(ctx, NEXT, 0) || !globals(ctx, BYTES, AT)) {
			return -1;
		}
		LispIntVector literal = octets(data);
		if (literal == null || data.get(0) instanceof LispCons && !globals(ctx, LispNames.MV_SPILL)) {
			return -1;
		}
		return ctx.stringTable.appendShakeableBlobOnce(literal, () -> {
			long[] elements = literal.toLongArray();
			byte[] octets = new byte[elements.length];
			for (int i = 0; i < octets.length; i++) {
				octets[i] = (byte) elements[i];
			}
			return octets;
		});
	}

	/**
	 * The literal of octets a body is, or null: the literal itself, or as the front end
	 * hands a function answering a literal on, {@code (progn (setq %mv-spill nil)
	 * literal)}.
	 */
	private static @Nullable LispIntVector octets(List<LispVal> body) {
		if (body.size() != 1) {
			return null;
		}
		LispVal form = body.get(0);
		if (form instanceof LispCons progn && progn.isProperList()) {
			List<LispVal> items = progn.toList();
			if (items.size() != 3 || !(items.get(0) instanceof LispSymbol head) || !LispNames.PROGN.equals(head.name())
					|| !spillReset(items.get(1))) {
				return null;
			}
			form = items.get(2);
		}
		return form instanceof LispIntVector literal && literal.width() == 8 ? literal : null;
	}

	/**
	 * Whether a form is the one in front of a literal a function answers,
	 * {@code (setq %mv-spill nil)}: no value of an earlier call is left.
	 */
	private static boolean spillReset(LispVal form) {
		if (!(form instanceof LispCons setq && setq.isProperList())) {
			return false;
		}
		List<LispVal> items = setq.toList();
		return items.size() == 3 && items.get(0) instanceof LispSymbol head && LispNames.SETQ.equals(head.name())
				&& items.get(1) instanceof LispSymbol spill && LispNames.MV_SPILL.equals(spill.name())
				&& items.get(2) instanceof LispNil;
	}

	/**
	 * {@code %startup-data} where the bytes are read in the data: nil. The Lisp answers a
	 * vector of them, which a module makes by copying each out of its data.
	 */
	private static byte[] data(List<LispVal> body, WasmLispCompiler.Ctx ctx) {
		Body b = new Body(ctx);
		if (body.get(0) instanceof LispCons) {
			b.nil();
			b.setGlobal(LispNames.MV_SPILL);
		}
		b.nil();
		return b.end();
	}

	/** Whether a form names the symbol anywhere. */
	private static boolean mentions(List<LispVal> forms, String symbol) {
		for (LispVal form : forms) {
			if (mentions(form, symbol)) {
				return true;
			}
		}
		return false;
	}

	private static boolean mentions(LispVal form, String symbol) {
		LispVal at = form;
		while (at instanceof LispCons cons) {
			if (mentions(cons.car(), symbol)) {
				return true;
			}
			at = cons.cdr();
		}
		return at instanceof LispSymbol named && symbol.equals(named.name());
	}

	/**
	 * {@code %startup-next}: the number at the cursor, seven bits a byte and the low ones
	 * first, the cursor left behind it.
	 */
	private static byte[] next(int address, WasmLispCompiler.Ctx ctx) {
		// 0 env; 1 at, 2 byte (i32); 3 n, 4 shift (i64); 5 the bytes, where a vector
		Body b = new Body(ctx);
		int at = 1, octet = 2, n = 3, shift = 4, bytes = 5;
		b.locals(2, Type.I32).locals(2, Type.I64);
		if (address < 0) {
			b.local(WasmLispCompiler.TYPE_I8ARR);
		}
		number(b, address, at, octet, n, shift, bytes);
		b.get(n);
		b.call(WasmLispCompiler.FUNC_INT_NEW);
		return b.end();
	}

	// Reads the number at the cursor into the i64 local n, through the locals given: the
	// bytes at their address in the data, or the vector cast once; the cursor an i32 from
	// the global and back.
	private static void number(Body b, int address, int at, int octet, int n, int shift, int bytes) {
		if (address < 0) {
			b.global(BYTES);
			b.cast(WasmLispCompiler.TYPE_I8ARR);
			b.set(bytes);
		}
		b.global(AT);
		b.fixnum();
		b.set(at);
		b.op(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		if (address < 0) {
			b.get(bytes);
			b.get(at);
			b.gc(Instruction.ARRAY_GET_U, WasmLispCompiler.TYPE_I8ARR);
		}
		else {
			b.i32(address);
			b.get(at);
			b.op(Instruction.I32_ADD);
			b.op(Instruction.I32_LOAD8_U, 0x00, 0x00);
		}
		b.tee(octet);
		b.i32(127);
		b.op(Instruction.I32_AND);
		b.op(Instruction.I64_EXTEND_U_I32);
		b.get(shift);
		b.op(Instruction.I64_SHL);
		b.get(n);
		b.op(Instruction.I64_OR);
		b.set(n);
		b.get(at);
		b.i32(1);
		b.op(Instruction.I32_ADD);
		b.set(at);
		b.get(shift);
		b.i64(7);
		b.op(Instruction.I64_ADD);
		b.set(shift);
		b.get(octet);
		b.i32(128);
		b.op(Instruction.I32_AND);
		b.op(Instruction.BR_IF, 0);
		b.op(Instruction.END);
		b.get(at);
		b.box();
		b.setGlobal(AT);
	}

	/**
	 * {@code %startup-value}: an object by its distance from the one named before, an
	 * integer, an atom, nil, t or a standard stream, and where the image's values name
	 * them so ({@code far}) one of the hot objects by its place or a string by its
	 * distance from the string named before.
	 */
	private static byte[] value(boolean far, int address, WasmLispCompiler.Ctx ctx) {
		// 0 env; 1 at, 2 byte, 3 index (i32); 4 n, 5 shift, 6 k (i64); then the bytes,
		// where a vector, and the hot indices
		Body b = new Body(ctx);
		int at = 1, octet = 2, index = 3, n = 4, shift = 5, k = 6, bytes = 7;
		int hot = address < 0 ? 8 : 7;
		b.locals(3, Type.I32).locals(3, Type.I64);
		if (address < 0) {
			b.local(WasmLispCompiler.TYPE_I8ARR);
		}
		if (far) {
			b.local(WasmLispCompiler.TYPE_HASH_BUCKETS);
		}
		number(b, address, at, octet, n, shift, bytes);
		b.get(n);
		b.i64(2);
		b.op(Instruction.I64_SHR_U);
		b.set(k);
		// block $value (result eqref) { block $constant { block $atom { block $integer {
		// block $object { br_table } object; br $value } integer; br $value } atom; br
		// $value } constant or far }
		b.op(Instruction.BLOCK);
		b.w.writeRefType(true, Type.EQ.code());
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.get(n);
		b.op(Instruction.I32_WRAP_I64);
		b.i32(3);
		b.op(Instruction.I32_AND);
		b.table(new int[] { 0, 1, 2 }, 3);
		b.op(Instruction.END);
		// an object, by how far it is from the one named before
		b.global(LAST);
		b.fixnum();
		zigzag(b, k);
		b.op(Instruction.I32_WRAP_I64);
		b.op(Instruction.I32_ADD);
		b.tee(index);
		b.box();
		b.setGlobal(LAST);
		b.global(OBJECTS);
		b.storage();
		b.get(index);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.op(Instruction.BR, 3);
		b.op(Instruction.END);
		// an integer
		zigzag(b, k);
		b.call(WasmLispCompiler.FUNC_INT_NEW);
		b.op(Instruction.BR, 2);
		b.op(Instruction.END);
		// an atom: a quoted vector, read as any array is
		b.global(ATOMS);
		b.cast(WasmLispCompiler.TYPE_CELL);
		b.gc(Instruction.STRUCT_GET, WasmLispCompiler.TYPE_CELL, 0);
		b.get(k);
		b.op(Instruction.I32_WRAP_I64);
		b.call(WasmLispCompiler.FUNC_ARR_GET);
		b.op(Instruction.BR, 1);
		b.op(Instruction.END);
		// nil, the commonest; t; a standard stream by the Lisp; past them, far
		b.get(k);
		b.op(Instruction.I64_EQZ);
		b.op(Instruction.IF);
		b.w.writeRefType(true, Type.EQ.code());
		b.nil();
		b.op(Instruction.ELSE);
		b.get(k);
		b.i64(1);
		b.op(Instruction.I64_EQ);
		b.op(Instruction.IF);
		b.w.writeRefType(true, Type.EQ.code());
		b.call(WasmLispCompiler.FUNC_T_SYM);
		b.op(Instruction.ELSE);
		if (far) {
			b.get(k);
			b.i64(FAR_FIRST);
			b.op(Instruction.I64_LT_U);
			b.op(Instruction.IF);
			b.w.writeRefType(true, Type.EQ.code());
			constant(b, k);
			b.op(Instruction.ELSE);
			far(b, k, index, hot);
			b.op(Instruction.END);
		}
		else {
			constant(b, k);
		}
		b.op(Instruction.END);
		b.op(Instruction.END);
		b.op(Instruction.END);
		return b.end();
	}

	// (%startup-constant k), k the i64 local.
	private static void constant(Body b, int k) {
		b.nil();
		b.get(k);
		b.op(Instruction.I32_WRAP_I64);
		b.box();
		b.callDefun(CONSTANT);
	}

	// %startup-far of k - 5: one of the hot objects by its place among them, or past
	// them a string by how far it is from the string named before.
	private static void far(Body b, int k, int index, int hot) {
		b.global(HOT);
		b.storage();
		b.set(hot);
		b.get(k);
		b.op(Instruction.I32_WRAP_I64);
		b.i32(FAR_FIRST);
		b.op(Instruction.I32_SUB);
		b.tee(index);
		b.get(hot);
		b.gc(Instruction.ARRAY_LEN);
		b.op(Instruction.I32_LT_U);
		b.op(Instruction.IF);
		b.w.writeRefType(true, Type.EQ.code());
		b.global(OBJECTS);
		b.storage();
		b.get(hot);
		b.get(index);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.fixnum();
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.op(Instruction.ELSE);
		// d = index - the hot objects' count; the string's cursor moved by zigzag(d)
		b.get(index);
		b.get(hot);
		b.gc(Instruction.ARRAY_LEN);
		b.op(Instruction.I32_SUB);
		b.tee(index);
		b.i32(1);
		b.op(Instruction.I32_SHR_U);
		b.i32(0);
		b.get(index);
		b.i32(1);
		b.op(Instruction.I32_AND);
		b.op(Instruction.I32_SUB);
		b.op(Instruction.I32_XOR);
		b.global(LAST_STRING);
		b.fixnum();
		b.op(Instruction.I32_ADD);
		b.tee(index);
		b.box();
		b.setGlobal(LAST_STRING);
		b.global(OBJECTS);
		b.storage();
		b.get(index);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.op(Instruction.END);
	}

	// The integer a number spells with its sign in its low bit: k / 2 where that is 0,
	// else -1 - k / 2. Leaves an i64.
	private static void zigzag(Body b, int k) {
		b.get(k);
		b.i64(1);
		b.op(Instruction.I64_SHR_U);
		b.i64(0);
		b.get(k);
		b.i64(1);
		b.op(Instruction.I64_AND);
		b.op(Instruction.I64_SUB);
		b.op(Instruction.I64_XOR);
	}

	/**
	 * {@code %startup-make-all}: each object past the literals made empty, its kind kept;
	 * a cons here, any other kind by {@code %startup-make}.
	 */
	private static byte[] makeAll(WasmLispCompiler.Ctx ctx) {
		// 0 env, 1 objects, 2 kinds, 3 first, 4 count, 5 makers; 6 j, 7 end (i32); 8
		// the objects' elements, 9 the kinds'; 10 kind
		Body b = new Body(ctx);
		int objects = 1, kinds = 2, first = 3, count = 4, makers = 5, j = 6, end = 7, made = 8, kept = 9, kind = 10;
		b.locals(2, Type.I32).locals(2, WasmLispCompiler.TYPE_HASH_BUCKETS).locals(1, Type.EQ.code());
		pass(b, objects, kinds, first, count, j, end, made, kept);
		b.get(kept);
		b.get(j);
		b.nil();
		b.callDefun(NEXT);
		b.tee(kind);
		b.gc(Instruction.ARRAY_SET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.get(made);
		b.get(j);
		b.get(kind);
		b.fixnum();
		b.op(Instruction.IF);
		b.w.writeRefType(true, Type.EQ.code());
		b.nil();
		b.get(kind);
		b.get(makers);
		b.callDefun(MAKE);
		b.op(Instruction.ELSE);
		// kind 0, a cons
		b.nil();
		b.nil();
		WasmEmitHelper.emitNewCons(b.w, ctx.usesIdentityHashTables);
		b.op(Instruction.END);
		b.gc(Instruction.ARRAY_SET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		passEnd(b, j);
		return b.end();
	}

	/**
	 * {@code %startup-fill-all}: each object past the literals given its contents; a
	 * cons, an instance's cells, a simple vector's elements and a packed vector's here,
	 * the vectors a heap holds few of by {@code %startup-fill} where the image has one
	 * ({@code apart}).
	 */
	private static byte[] fillAll(boolean apart, WasmLispCompiler.Ctx ctx) {
		// 0 env, 1 objects, 2 kinds, 3 first, 4 count; 5 j, 6 end, 7 kind, 8 n, 9 i, 10
		// a packed element (i32); 11 the objects' elements, 12 the kinds', 13 the cells
		// being filled; 14 the object
		Body b = new Body(ctx);
		int objects = 1, kinds = 2, first = 3, count = 4, j = 5, end = 6, kind = 7, n = 8, i = 9, element = 10,
				made = 11, kept = 12, cells = 13, object = 14;
		b.locals(6, Type.I32).locals(3, WasmLispCompiler.TYPE_HASH_BUCKETS).locals(1, Type.EQ.code());
		boolean instances = ctx.instanceTypeIndex >= 0;
		pass(b, objects, kinds, first, count, j, end, made, kept);
		b.get(kept);
		b.get(j);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.fixnum();
		b.set(kind);
		b.get(made);
		b.get(j);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.set(object);
		// block $next { block $cells { block $apart { block $packed { block $short {
		// block $instance { block $vector { block $cons { br_table } cons; br $next }
		// vector; br $cells } instance; br $cells } short vector; br $cells } packed
		// vector; br $next } apart; br $next } the cells filled }
		for (int depth = 0; depth < 8; depth++) {
			b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		}
		int toCons = 0, toVector = 1, toInstance = 2, toShort = 3, toPacked = 4, toApart = 5;
		int[] targets = new int[KIND_SHORT_VECTOR + 1];
		java.util.Arrays.fill(targets, toApart);
		targets[KIND_CONS] = toCons;
		targets[KIND_VECTOR] = toVector;
		targets[KIND_INSTANCE] = instances ? toInstance : toApart;
		targets[KIND_PACKED] = toPacked;
		targets[KIND_SHORT_VECTOR] = toShort;
		b.get(kind);
		b.table(targets, toApart);
		b.op(Instruction.END);
		// a cons: its car, then its cdr
		for (int field = 0; field < 2; field++) {
			b.get(object);
			b.cast(WasmLispCompiler.TYPE_CONS);
			b.nil();
			b.callDefun(VALUE);
			b.gc(Instruction.STRUCT_SET, WasmLispCompiler.TYPE_CONS, field);
		}
		b.op(Instruction.BR, 6);
		b.op(Instruction.END);
		// a simple vector: every element
		b.get(object);
		b.storage();
		b.tee(cells);
		b.gc(Instruction.ARRAY_LEN);
		b.set(n);
		b.op(Instruction.BR, 4);
		b.op(Instruction.END);
		// an instance: its cells up to the last that is not nil, by their count
		if (instances) {
			b.get(object);
			b.cast(ctx.instanceTypeIndex);
			b.gc(Instruction.STRUCT_GET, ctx.instanceTypeIndex, 1);
			b.set(cells);
			count(b, n);
		}
		b.op(Instruction.BR, 3);
		b.op(Instruction.END);
		// a vector ending in nils: its elements up to the last that is not nil
		b.get(object);
		b.storage();
		b.set(cells);
		count(b, n);
		b.op(Instruction.BR, 2);
		b.op(Instruction.END);
		// a packed vector, the array itself: every element a number of the bytes
		b.get(object);
		b.cast(ANY_ARRAY);
		b.gc(Instruction.ARRAY_LEN);
		b.set(n);
		b.i32(0);
		b.set(i);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.get(i);
		b.get(n);
		b.op(Instruction.I32_GE_S);
		b.op(Instruction.BR_IF, 1);
		b.nil();
		b.callDefun(NEXT);
		b.call(WasmLispCompiler.FUNC_INT_VAL);
		b.op(Instruction.I32_WRAP_I64);
		b.set(element);
		packed(b, object, i, element, WasmLispCompiler.TYPE_I8ARR, () -> packed(b, object, i, element,
				WasmLispCompiler.TYPE_I16ARR, () -> store(b, object, i, element, WasmLispCompiler.TYPE_I32ARR)));
		b.get(i);
		b.i32(1);
		b.op(Instruction.I32_ADD);
		b.set(i);
		b.op(Instruction.BR, 0);
		b.op(Instruction.END);
		b.op(Instruction.END);
		b.op(Instruction.BR, 2);
		b.op(Instruction.END);
		// any other kind: the Lisp fills the vectors it fills apart and nothing else
		if (apart) {
			b.nil();
			b.get(kind);
			b.box();
			b.get(object);
			b.callDefun(FILL);
			b.op(Instruction.DROP);
		}
		b.op(Instruction.BR, 1);
		b.op(Instruction.END);
		// the n first cells, each the next value
		b.i32(0);
		b.set(i);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.get(i);
		b.get(n);
		b.op(Instruction.I32_GE_S);
		b.op(Instruction.BR_IF, 1);
		b.get(cells);
		b.get(i);
		b.nil();
		b.callDefun(VALUE);
		b.gc(Instruction.ARRAY_SET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.get(i);
		b.i32(1);
		b.op(Instruction.I32_ADD);
		b.set(i);
		b.op(Instruction.BR, 0);
		b.op(Instruction.END);
		b.op(Instruction.END);
		b.op(Instruction.END);
		passEnd(b, j);
		return b.end();
	}

	// The element stored where the vector is of the width, else what `wider` emits.
	private static void packed(Body b, int object, int i, int element, int type, Runnable wider) {
		b.get(object);
		b.w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		b.w.writeHeapType(type);
		b.op(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		store(b, object, i, element, type);
		b.op(Instruction.ELSE);
		wider.run();
		b.op(Instruction.END);
	}

	private static void store(Body b, int object, int i, int element, int type) {
		b.get(object);
		b.cast(type);
		b.get(i);
		b.get(element);
		b.gc(Instruction.ARRAY_SET, type);
	}

	/**
	 * {@code %startup-fill-tables}: the entries of each hash table, a key and its value
	 * by turns, written as {@code (setf gethash)} writes them. Nothing where the image
	 * holds no table ({@code tables}): the Lisp's pass then reads no value, its one
	 * clause left out.
	 */
	private static byte[] fillTables(boolean tables, WasmLispCompiler.Ctx ctx) {
		// 0 env, 1 objects, 2 kinds, 3 first, 4 count; 5 j, 6 end, 7 n (i32); 8 the
		// objects' elements, 9 the kinds'; 10 the table's header, 11 a key
		Body b = new Body(ctx);
		if (!tables) {
			b.nil();
			return b.end();
		}
		int objects = 1, kinds = 2, first = 3, count = 4, j = 5, end = 6, n = 7, made = 8, kept = 9, header = 10,
				key = 11;
		b.locals(3, Type.I32).locals(2, WasmLispCompiler.TYPE_HASH_BUCKETS).locals(2, Type.EQ.code());
		pass(b, objects, kinds, first, count, j, end, made, kept);
		b.get(kept);
		b.get(j);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.fixnum();
		b.i32(KIND_HASH_TABLE);
		b.op(Instruction.I32_EQ);
		b.op(Instruction.IF, WasmLispCompiler.BLOCKTYPE_EMPTY);
		// the table's (count . record) header, which every write of it goes through
		b.get(made);
		b.get(j);
		b.gc(Instruction.ARRAY_GET, WasmLispCompiler.TYPE_HASH_BUCKETS);
		b.cast(WasmLispCompiler.TYPE_CELL);
		b.gc(Instruction.STRUCT_GET, WasmLispCompiler.TYPE_CELL, 0);
		b.set(header);
		count(b, n);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.get(n);
		b.op(Instruction.I32_EQZ);
		b.op(Instruction.BR_IF, 1);
		b.nil();
		b.callDefun(VALUE);
		b.set(key);
		b.get(header);
		b.get(key);
		b.nil();
		b.callDefun(VALUE);
		b.call(WasmLispCompiler.FUNC_HT_BASE + WasmHashTableRuntimeBuilder.PUT);
		b.op(Instruction.DROP);
		b.get(n);
		b.i32(1);
		b.op(Instruction.I32_SUB);
		b.set(n);
		b.op(Instruction.BR, 0);
		b.op(Instruction.END);
		b.op(Instruction.END);
		b.op(Instruction.END);
		passEnd(b, j);
		return b.end();
	}

	/** The first count of cells a word of the instance maker's table does not hold. */
	private static final int CELLS_LIMIT = 1 << 8;

	/** The first layout address a word of the instance maker's table does not hold. */
	private static final int ADDRESS_LIMIT = 1 << 24;

	/**
	 * {@code %startup-new}: a new instance of the K-th tag, every cell nil. The Lisp
	 * tells the tags apart by halves of the numbers, each half a test and past thirty-two
	 * tags a function of its own; here the K-th word of a table in the data is the tag's
	 * layout address and, above it, its cells' count -- what {@code (%obj-new 'tag)}
	 * bakes into its place. Declined where a body is another shape, a tag has no layout
	 * or a word does not hold one.
	 */
	private static byte @Nullable [] instance(List<LispVal> body, Function<String, @Nullable List<LispVal>> bodies,
			WasmLispCompiler.Ctx ctx) {
		List<String> tags = new ArrayList<>();
		if (ctx.instanceTypeIndex < 0 || body.size() != 1 || !tags(body.get(0), bodies, tags, 0) || tags.isEmpty()) {
			return null;
		}
		ByteArrayOutputStream table = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter words = new WasmWriter(table);
		for (String tag : tags) {
			LispLayout layout = ctx.closRegistry.findLayoutByTag(tag);
			Integer address = ctx.layoutAddresses.get(tag);
			if (layout == null || address == null || address >= ADDRESS_LIMIT || layout.capacity() >= CELLS_LIMIT) {
				return null;
			}
			words.writeLittleEndian4(address | layout.capacity() << 24);
		}
		// 0 env, 1 k; 2 the word
		Body b = new Body(ctx);
		int k = 1, word = 2;
		b.locals(1, Type.I32);
		// the constant is the table's one reader, which keeps the bytes (a blob a body
		// alone reads)
		b.i32(ctx.stringTable.appendShakeableBlob(table.toByteArray()));
		b.get(k);
		b.fixnum();
		b.i32(2);
		b.op(Instruction.I32_SHL);
		b.op(Instruction.I32_ADD);
		b.op(Instruction.I32_LOAD, 0x02, 0x00);
		b.tee(word);
		b.i32(ADDRESS_LIMIT - 1);
		b.op(Instruction.I32_AND);
		b.nil();
		b.get(word);
		b.i32(24);
		b.op(Instruction.I32_SHR_U);
		b.gc(Instruction.ARRAY_NEW, WasmLispCompiler.TYPE_HASH_BUCKETS);
		if (ctx.usesIdentityHashTables) {
			b.i32(0);
		}
		b.gc(Instruction.STRUCT_NEW, ctx.instanceTypeIndex);
		return b.end();
	}

	// The tags a maker's body tells apart, in the order of their numbers: (if (< k n) a
	// b), (%obj-new 'tag), or the call of the function making a run of them.
	private static boolean tags(LispVal form, Function<String, @Nullable List<LispVal>> bodies, List<String> tags,
			int depth) {
		if (!(form instanceof LispCons cons && cons.car() instanceof LispSymbol head) || !cons.isProperList()
				|| depth > 64) {
			return false;
		}
		List<LispVal> items = cons.toList();
		if (LispNames.IF.equals(head.name()) && items.size() == 4) {
			return tags(items.get(2), bodies, tags, depth + 1) && tags(items.get(3), bodies, tags, depth + 1);
		}
		if (LispNames.OBJ_NEW.equals(head.name()) && items.size() == 2 && items.get(1) instanceof LispCons quoted
				&& quoted.car() instanceof LispSymbol quote && LispNames.QUOTE.equals(quote.name())
				&& quoted.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol tag
				&& rest.cdr() instanceof LispNil) {
			tags.add(tag.name());
			return true;
		}
		if (head.name().startsWith(NEW + "-") && items.size() == 2) {
			List<LispVal> run = bodies.apply(head.name());
			return run != null && run.size() == 1 && tags(run.get(0), bodies, tags, depth + 1);
		}
		return false;
	}

	// n = (%startup-next)
	private static void count(Body b, int n) {
		b.nil();
		b.callDefun(NEXT);
		b.fixnum();
		b.set(n);
	}

	// A pass's head: j from first below count over the objects' and the kinds'
	// elements, open at the loop's body.
	private static void pass(Body b, int objects, int kinds, int first, int count, int j, int end, int made, int kept) {
		b.get(first);
		b.fixnum();
		b.set(j);
		b.get(count);
		b.fixnum();
		b.set(end);
		b.get(objects);
		b.storage();
		b.set(made);
		b.get(kinds);
		b.storage();
		b.set(kept);
		b.op(Instruction.BLOCK, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.op(Instruction.LOOP, WasmLispCompiler.BLOCKTYPE_EMPTY);
		b.get(j);
		b.get(end);
		b.op(Instruction.I32_GE_S);
		b.op(Instruction.BR_IF, 1);
	}

	// A pass's tail: the next object, and nil the pass's value.
	private static void passEnd(Body b, int j) {
		b.get(j);
		b.i32(1);
		b.op(Instruction.I32_ADD);
		b.set(j);
		b.op(Instruction.BR, 0);
		b.op(Instruction.END);
		b.op(Instruction.END);
		b.nil();
	}

	/** One body being written: its locals' declaration, then its instructions. */
	private static final class Body {

		private final WasmLispCompiler.Ctx ctx;

		private final ByteArrayOutputStream declared = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();

		private final WasmWriter d = new WasmWriter(this.declared);

		private int runs;

		private final ByteArrayOutputStream code = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();

		final WasmWriter w = new WasmWriter(this.code);

		Body(WasmLispCompiler.Ctx ctx) {
			this.ctx = ctx;
		}

		Body locals(int count, Type type) {
			this.d.writeUnsignedLeb128(count);
			this.d.write(type);
			this.runs++;
			return this;
		}

		/** {@code count} locals of {@code (ref null heap)}. */
		Body locals(int count, int heap) {
			this.d.writeUnsignedLeb128(count);
			this.d.writeRefType(true, heap);
			this.runs++;
			return this;
		}

		Body local(int heap) {
			return locals(1, heap);
		}

		void op(int... bytes) {
			for (int each : bytes) {
				this.w.write(each);
			}
		}

		void gc(int op) {
			this.w.write(Instruction.GC_PREFIX, op);
		}

		void gc(int op, int type) {
			gc(op);
			this.w.writeUnsignedLeb128(type);
		}

		void gc(int op, int type, int field) {
			gc(op, type);
			this.w.writeUnsignedLeb128(field);
		}

		void get(int local) {
			this.w.write(Instruction.GET_LOCAL);
			this.w.writeUnsignedLeb128(local);
		}

		void set(int local) {
			this.w.write(Instruction.SET_LOCAL);
			this.w.writeUnsignedLeb128(local);
		}

		void tee(int local) {
			this.w.write(Instruction.TEE_LOCAL);
			this.w.writeUnsignedLeb128(local);
		}

		void i32(int value) {
			this.w.write(Instruction.I32_CONST);
			this.w.writeSignedLeb128(value);
		}

		void i64(long value) {
			this.w.write(Instruction.I64_CONST);
			this.w.writeSignedLeb128(value);
		}

		void nil() {
			this.w.write(Instruction.REF_NULL);
			this.w.writeHeapType(Type.EQ.code());
		}

		/** The global of one of the decoder's variables. */
		void global(String name) {
			this.w.write(Instruction.GET_GLOBAL);
			this.w.writeUnsignedLeb128(Objects.requireNonNull(this.ctx.globalIndices.get(name)));
		}

		void setGlobal(String name) {
			this.w.write(Instruction.SET_GLOBAL);
			this.w.writeUnsignedLeb128(Objects.requireNonNull(this.ctx.globalIndices.get(name)));
		}

		/** A cast to {@code (ref heap)}. */
		void cast(int heap) {
			this.w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
			this.w.writeHeapType(heap);
		}

		/** A fixnum's {@code i32}. */
		void fixnum() {
			WasmEmitHelper.castI31GetS(this.w);
		}

		/** An {@code i32} as a fixnum. */
		void box() {
			this.w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		}

		/**
		 * The elements of a simple vector the decoder made with {@code make-array}: its
		 * cell's storage field, which {@code _vec_sync} set where it was made.
		 */
		void storage() {
			cast(WasmLispCompiler.TYPE_CELL);
			gc(Instruction.STRUCT_GET, WasmLispCompiler.TYPE_CELL, WasmLispCompiler.CELL_STORAGE_FIELD);
		}

		void call(int function) {
			this.w.write(Instruction.CALL);
			this.w.writeUnsignedLeb128(function);
		}

		/**
		 * A call of one of the decoder's functions, its environment and arguments pushed.
		 */
		void callDefun(String name) {
			call(Objects.requireNonNull(this.ctx.functions.get(name)).callIndex());
		}

		void table(int[] targets, int otherwise) {
			this.w.write(Instruction.BR_TABLE);
			this.w.writeUnsignedLeb128(targets.length);
			for (int target : targets) {
				this.w.writeUnsignedLeb128(target);
			}
			this.w.writeUnsignedLeb128(otherwise);
		}

		byte[] end() {
			this.w.write(Instruction.END);
			ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			WasmWriter entry = new WasmWriter(out);
			entry.writeUnsignedLeb128(this.runs);
			entry.write(this.declared.toByteArray());
			entry.write(this.code.toByteArray());
			return out.toByteArray();
		}

	}

}
