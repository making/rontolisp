package am.ik.rontolisp.codegen.wasm;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import am.ik.rontolisp.ArrayElementTypes;
import am.ik.rontolisp.ClConstants;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Asm;
import am.ik.rontolisp.codegen.wasm.WasmJsonRuntimeBuilder.Kind;
import am.ik.rontolisp.compiler.OperandTypes;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmRefTypeFolder;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Builds the wasm-GC halves of the three primitives that take a whole sequence at once:
 * {@code %string-split}, {@code %string-join} and {@code %sort-by-keys}
 * ({@code .kb/bulk-primitives.md}), and {@code _str_cat}, what a chain of
 * {@code %string-concat} is compiled to ({@link WasmStringConcatCompiler}). Each is one
 * function that walks the bytes of a {@code $str_bytes} array or the storage of a general
 * vector directly, where the Lisp loop it stands in for calls a helper per piece, per
 * element or per comparison. Each answers nil -- nothing decided -- for an operand it has
 * no arm for, and the caller's loop runs; the interpreter and the JVM answer constant
 * nil. The block also holds {@code _rev_chars_to_string}, the WASM half of
 * {@code %reversed-chars-to-string}: one shared helper that never declines, building
 * {@code (map 'string ...)}'s result once ({@code .kb/map-family.md}).
 */
final class WasmBulkRuntimeBuilder {

	/** {@code _str_split (string, separator, limit) -> vector or nil}. */
	static final int SPLIT = 0;

	/** {@code _str_join (strings, separator) -> string or nil}. */
	static final int JOIN = 1;

	/** {@code _sort_keys (keys, elements, out, descending) -> out or nil}. */
	static final int SORT = 2;

	/** {@code _str_cat (a, b, c, d) -> string}: up to four pieces as one string. */
	static final int CAT = 3;

	/**
	 * {@code _lit_init () -> ()}: the module's start function, which builds each literal
	 * a function body names into its global ({@code QuoteGlobals.literalInitBodies}). Its
	 * signature and body are the compiler's, not this class's.
	 */
	static final int LIT_INIT = 4;

	/** {@code _str_count (needle, string, start, end) -> fixnum or nil}. */
	static final int COUNT = 5;

	/**
	 * The functions {@code _lit_init} goes on in, each calling the next, where a module
	 * names more literals than one body should hold ({@link #LIT_INIT_PARTS} in all,
	 * {@code _lit_init} the first): a function body is bounded for the engine that
	 * compiles it ({@code .kb/wasm-function-body-size.md}).
	 */
	static final int LIT_INIT_MORE = 6;

	static final int LIT_INIT_PARTS = 8;

	/**
	 * {@code _str_decode (string) -> string}: a string holding raw octets as the string
	 * they decode to ({@link WasmStringRuntimeBuilder#buildStrDecodeBody}).
	 */
	static final int STR_DECODE = LIT_INIT_MORE + LIT_INIT_PARTS - 1;

	/**
	 * {@code _vec_of (data) -> vector}: the general rank-1 array over a storage array
	 * already filled, as {@code make-array} builds it -- what a {@code vector} call
	 * compiles to ({@link WasmArrayCompiler#compileVector}).
	 */
	static final int VEC_OF = STR_DECODE + 1;

	/**
	 * {@code _vec_put (data, start, run) -> data}: the elements of RUN copied into DATA
	 * from START on -- one run of a long {@code vector} call's
	 * ({@link WasmArrayCompiler#compileVector}).
	 */
	static final int VEC_PUT = VEC_OF + 1;

	/**
	 * {@code _sym_name (symbol) -> string}: what a computed {@code symbol-name} compiles
	 * to ({@link WasmSymbolApiRuntimeBuilder#buildSymbolName}).
	 */
	static final int SYM_NAME = VEC_PUT + 1;

	/**
	 * {@code _rev_chars_to_string (list) -> string}: the characters of a REVERSED proper
	 * list of characters as one fresh mutable string in forward order -- the WASM half of
	 * {@code %reversed-chars-to-string} ({@code .kb/map-family.md}).
	 */
	static final int REVERSED_CHARS_TO_STRING = SYM_NAME + 1;

	/**
	 * {@code _array_kind (value) -> i32}: what the array type specifiers that state no
	 * size ask ({@link WasmArrayKind}).
	 */
	static final int ARRAY_KIND = REVERSED_CHARS_TO_STRING + 1;

	/**
	 * {@code _simple_array_kind (value) -> i32}: what the ones ask that take only a
	 * simple array.
	 */
	static final int SIMPLE_ARRAY_KIND = ARRAY_KIND + 1;

	/** {@code _array_dims (array) -> list}: a fresh list of an array's dimensions. */
	static final int ARRAY_DIMS = SIMPLE_ARRAY_KIND + 1;

	/**
	 * {@code _disp_target (array) -> target}: the array an array is displaced to, nil for
	 * one that is not -- {@code array-displacement}'s first value
	 * ({@link WasmArrayCompiler#compileDispTarget}).
	 */
	static final int DISP_TARGET = ARRAY_DIMS + 1;

	/**
	 * {@code _view_target (target, total, offset) -> target}: what a view of TARGET holds
	 * in its data slot -- TARGET, or for an immutable string a mutable string in string
	 * form made around it --, a trap unless a view of TOTAL elements from OFFSET fits in
	 * it ({@code WasmArrayCompiler.compileMakeDisplaced}).
	 */
	static final int VIEW_TARGET = DISP_TARGET + 1;

	/**
	 * {@code _charvec_of (data) -> string}: {@link #VEC_OF} over characters, a mutable
	 * string.
	 */
	static final int CHARVEC_OF = VIEW_TARGET + 1;

	/**
	 * {@code _list_to_vec (list) -> vector}: the elements of a proper list as a fresh
	 * general vector -- the WASM half of {@code %seq-list-to-vector}
	 * ({@code .kb/seq-conversion-runtime.md}).
	 */
	static final int LIST_TO_VECTOR = CHARVEC_OF + 1;

	/**
	 * {@code _arr_of (dims, data, fill-pointer, adjustable, marker) -> array}: the
	 * general array of any rank over its dimensions and the storage they count,
	 * remembering the element type its marker stands for
	 * ({@link WasmArrayCompiler#elementTypeMarker}).
	 */
	static final int ARRAY_OF = LIST_TO_VECTOR + 1;

	/**
	 * {@code _grow (top) -> ()}: linear memory made to cover the bytes in front of an
	 * address ({@link WasmEmitHelper#emitGrowHeapTo}).
	 */
	static final int GROW = ARRAY_OF + 1;

	/**
	 * {@code _sym_is (x, id) -> i32}: whether X is a string struct of that id -- the size
	 * levels' {@link WasmSymbolApiCompiler#emitIdTest}, a constant and a call a site
	 * where the test in line is some seventeen bytes.
	 */
	static final int SYMBOL_IS = GROW + 1;

	/**
	 * {@code _obj_is (x, record) -> i32}: whether X is an instance of that layout record
	 * -- the size levels' {@code %obj-is} ({@link WasmInstanceCompiler#emitIsI32}), a
	 * constant and a call a tag.
	 */
	static final int OBJ_IS = SYMBOL_IS + 1;

	/**
	 * {@code _obj_in (x, start, span) -> i32}: whether X is an instance of a layout
	 * record at START or less than SPAN bytes behind it -- a class with the ones under
	 * it, whose records no other stands among.
	 */
	static final int OBJ_IN = OBJ_IS + 1;

	/**
	 * {@code _slot_index (x, name) -> index}: the index of the first slot of X's layout
	 * record that the symbol NAME names, nil for none -- {@code %obj-slot-index}
	 * ({@link WasmInstanceCompiler#compileSlotIndex}).
	 */
	static final int SLOT_INDEX = OBJ_IN + 1;

	/**
	 * {@code _bare_name (x, unused) -> string}: the name of the bare structure X is of,
	 * nil for any other value ({@link WasmInstanceCompiler#compileBareName}), of a module
	 * whose bare structures are numbers, which has no {@code _slot_index}: the one reader
	 * of {@link WasmInstanceLayouts.Names}.
	 */
	static final int BARE_NAME = SLOT_INDEX;

	/**
	 * {@code _vec_push (value, vector, extension) -> index}: a push of
	 * {@code vector-push} or {@code vector-push-extend}
	 * ({@link WasmArrayCompiler#compilePush}). The extension is null where none was given
	 * (omitted or nil), the raw-local sentinel, no Lisp value, for {@code vector-push},
	 * which reports under its own row and whose full vector answers nil, or an integer in
	 * {@code [0, array-dimension-limit)}: anything else is {@code vector-push-extend}'s
	 * type-error of that range in EH mode, a trap outside it, with room or full. Which
	 * values a module's calls pass is what the type-test fold drops the other arms by.
	 */
	static final int VEC_PUSH = SLOT_INDEX + 1;

	/**
	 * {@code _arr_zero (meta) -> element}: the element an unsupplied slot of a general
	 * array takes, by the element type its meta cons remembers.
	 */
	static final int ARRAY_ZERO = VEC_PUSH + 1;

	/**
	 * {@code _chr_is (x, code) -> i32}: whether X is the character of that code -- the
	 * size levels' {@code eql} with a literal one
	 * ({@link WasmEmitHelper#tryEmitDirectComparison}).
	 */
	static final int CHARACTER_IS = ARRAY_ZERO + 1;

	/**
	 * {@code _chr_in (x, start, mask) -> i32}: whether X is a character of one of the 32
	 * codes from START whose bit is in the mask ({@link WasmCharacterSet}).
	 */
	static final int CHARACTER_IN = CHARACTER_IS + 1;

	/**
	 * {@code _vec_ref (array, subscript, given) -> element}: a rank-1 {@code aref} of no
	 * known representation at the speed levels, behind its site's inline arm
	 * ({@link WasmArrayRuntimeBuilder#buildVectorRefBody}).
	 */
	static final int VECTOR_REF = CHARACTER_IN + 1;

	/**
	 * {@code _obj_among (x, table) -> i32}: whether X is an instance of one of the runs
	 * of numbers a table in the data counts -- a class whose subclasses lie among others,
	 * as an interface's do ({@link WasmInstanceCompiler#tabulatesRuns}). At the size
	 * levels alone, which have no {@code _vec_ref}.
	 */
	static final int OBJ_AMONG = VECTOR_REF;

	/**
	 * {@code _vec_to_list (vector) -> list}: the elements of a vector up to its fill
	 * pointer, or of a string, as a list.
	 */
	static final int VECTOR_TO_LIST = VECTOR_REF + 1;

	/**
	 * {@code _str_position (character, sequence, start, end, from-end) -> index}: the
	 * {@code %string-position} operator. The string is the immutable one or the one a
	 * string in string form holds: a character vector with storage of its own, whose
	 * elements are characters already, and a view are not decided.
	 */
	static final int STRING_POSITION = VECTOR_TO_LIST + 1;

	/**
	 * {@code _vec_set (array, subscript, value) -> value as stored}: a rank-1 store into
	 * an array of no known representation at the speed levels, behind the site's inline
	 * arm ({@link WasmArrayRuntimeBuilder#buildVectorSetBody}).
	 */
	static final int VECTOR_SET = STRING_POSITION + 1;

	/**
	 * {@code _int_low (value) -> i64}: the exact integer as the {@code i64} whose low
	 * bits a packed store keeps -- a fixnum and a {@code TYPE_BIGNUM} whole, a
	 * {@code TYPE_BIGINT} by its lowest limb, 32 bits, which are all any packed width
	 * takes. Another value traps on the cast.
	 */
	static final int INT_LOW = VECTOR_SET + 1;

	static final int FUNC_COUNT = INT_LOW + 1;

	/**
	 * Which of {@code _lit_init}'s parts the block's function at an offset is.
	 * @param i the offset
	 * @return the part, 0 for {@code _lit_init} itself, or -1 for another function
	 */
	static int litInitPart(int i) {
		if (i == LIT_INIT) {
			return 0;
		}
		return i >= LIT_INIT_MORE && i < STR_DECODE ? i - LIT_INIT_MORE + 1 : -1;
	}

	private static final int BYTES = WasmLispCompiler.TYPE_STR_BYTES;

	private static final int ARR = WasmLispCompiler.TYPE_HASH_BUCKETS;

	private static final int INTS = WasmLispCompiler.TYPE_I32ARR;

	private static final int STRING = WasmLispCompiler.TYPE_STRING;

	private static final int CONS = WasmLispCompiler.TYPE_CONS;

	private static final int CHAR = WasmLispCompiler.TYPE_CHAR;

	private static final int CELL = WasmLispCompiler.TYPE_CELL;

	private static final Type I31 = Type.I31;

	private static final int QUOTE = '"';

	// TYPE_STRING's character count, -1 until counted (.kb/wasm-gc-strings.md).
	private static final int CHAR_COUNT = 5;

	// A key's prefix holds this many bytes of a string; its last byte is the length,
	// which saturates one past them.
	private static final int PREFIX_BYTES = 7;

	private WasmBulkRuntimeBuilder() {
	}

	/**
	 * What the bodies read of the module they are built into.
	 *
	 * @param identityHash which objects carry the identity-hash slot
	 * @param charvecPossible whether the module can hold a mutable character vector
	 * @param speed whether the module trades bytes for speed
	 * @param pairsJoined whether the halves of a surrogate pair meeting at a seam are the
	 * character they spell ({@code WasmLispCompiler.pairsJoined})
	 * @param internLive whether the module carries the real {@code _intern}
	 * @param symbolNameCache the global holding {@code _sym_name}'s cache of names, -1
	 * where no computed {@code symbol-name} site compiled
	 * @param arrayKinds what the module's array type tests ask
	 * @param simd whether a packed float array's data is a vblock
	 * @param instanceType the type index of an instance, -1 where the module has none
	 * @param layoutFormat the shape of the module's layout records
	 * @param bareNames the names of its bare structures that are numbers
	 * @param operatorGlobal the operator register, -1 outside EH mode
	 * @param pushRow {@code vector-push}'s row in the operator table, or 0
	 * @param pushExtendRow {@code vector-push-extend}'s
	 * @param sentinelGlobal the raw-local sentinel ({@link WasmPhysicalArgs})
	 * @param typedArrayCodes the element types the module's arrays can remember beside
	 * {@code character}, a bit an {@link ArrayElementTypes} code
	 * @param extensionAsked whether a {@code vector-push-extend} passes an extension no
	 * site proves an integer in range
	 * @param boundsOperator the operator register where an element access reports its
	 * bound ({@link WasmArrayCompiler#reportsBounds}), else -1
	 * @param storeRow {@code (setf aref)}'s row in the operator table, or 0
	 * @param javaArrayClasses whether an array can hold the class of a Java array where
	 * others hold their adjustable flag
	 */
	record Flags(IdentitySlots identityHash, boolean charvecPossible, boolean speed, boolean pairsJoined,
			boolean internLive, int symbolNameCache, WasmArrayKind.Asked arrayKinds, boolean simd, int instanceType,
			WasmInstanceLayouts.Format layoutFormat, WasmInstanceLayouts.Names bareNames, int operatorGlobal,
			int pushRow, int pushExtendRow, int sentinelGlobal, int typedArrayCodes, boolean extensionAsked,
			int boundsOperator, int storeRow, boolean javaArrayClasses) {

		private boolean remembers(int... codes) {
			for (int code : codes) {
				if ((this.typedArrayCodes & (1 << code)) != 0) {
					return true;
				}
			}
			return false;
		}
	}

	/**
	 * The signature of the block's function at an offset.
	 * @param i the offset
	 * @param speed whether the module trades bytes for speed
	 * @return its type index
	 */
	static int typeIndexOf(int i, boolean speed) {
		return switch (i) {
			case VECTOR_REF -> speed ? WasmLispCompiler.TYPE_CALLABLE_BASE + 2 : WasmLispCompiler.TYPE_STR_TO_MEM;
			case SPLIT, VEC_PUT, VIEW_TARGET, VEC_PUSH, VECTOR_SET -> WasmLispCompiler.TYPE_CALLABLE_BASE + 2;
			case STR_DECODE, VEC_OF, SYM_NAME, REVERSED_CHARS_TO_STRING, ARRAY_DIMS, DISP_TARGET, CHARVEC_OF,
					LIST_TO_VECTOR, ARRAY_ZERO, VECTOR_TO_LIST ->
				WasmLispCompiler.TYPE_CALLABLE_BASE;
			case JOIN, SLOT_INDEX -> WasmLispCompiler.TYPE_CALLABLE_BASE + 1;
			case SORT, CAT, COUNT -> WasmLispCompiler.TYPE_CALLABLE_BASE + 3;
			case ARRAY_OF, STRING_POSITION -> WasmLispCompiler.TYPE_CALLABLE_BASE + 4;
			case ARRAY_KIND, SIMPLE_ARRAY_KIND -> WasmLispCompiler.TYPE_RAT_GET;
			case GROW -> WasmLispCompiler.TYPE_PRINT_I32;
			case SYMBOL_IS, OBJ_IS, CHARACTER_IS -> WasmLispCompiler.TYPE_STR_TO_MEM;
			case OBJ_IN, CHARACTER_IN -> WasmLispCompiler.TYPE_RUN_TEST;
			case INT_LOW -> WasmLispCompiler.TYPE_INT_VAL;
			default -> throw new IllegalArgumentException("no bulk runtime function " + i);
		};
	}

	private static byte[] buildIntLow() {
		Asm a = new Asm(1);
		emitIntLow(a.w, 0);
		return a.finish();
	}

	/**
	 * {@code _int_low} over a local, in line: where a value that is no integer has to end
	 * the arm for the type-test fold, which does not see that through the call.
	 * @param w the body writer
	 * @param slot the local holding the value
	 */
	static void emitIntLow(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.IF);
		w.write(Type.I64);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I64_EXTEND_S_I32);
		w.write(Instruction.ELSE);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		w.write(Instruction.IF);
		w.write(Type.I64);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_BIGNUM);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGNUM);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.ELSE);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_BIGINT);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_BIGINT);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LIMB_GET);
		w.write(Instruction.I64_EXTEND_U_I32);
		w.write(Instruction.END);
		w.write(Instruction.END);
	}

	private static byte[] buildArrayDimensions(Flags flags) {
		Asm a = new Asm(1);
		int dims = a.local(Kind.ARR);
		int list = a.local(Kind.EQ);
		int at = a.local(Kind.I32);
		a.block("held").blockI32("vector");
		// A string and a packed integer vector hold no dimensions: they have one, their
		// length.
		a.get(0).refTest(WasmLispCompiler.TYPE_STRING).ifVoid();
		a.get(0).call(WasmLispCompiler.FUNC_STR_CHAR_COUNT).br("vector").end();
		a.get(0).refTest(Type.ARRAY_HT).op(Instruction.I32_EQZ).brIf("held");
		a.get(0).refCast(Type.ARRAY_HT).arrayLen();
		a.end();
		a.i31().refNull();
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		a.ret().end();
		a.get(0).refTest(WasmLispCompiler.TYPE_FARRAY).ifEq();
		a.get(0).refCast(WasmLispCompiler.TYPE_FARRAY).structGet(WasmLispCompiler.TYPE_FARRAY, 0);
		a.elseArm();
		a.get(0).refCast(WasmLispCompiler.TYPE_CELL).structGet(WasmLispCompiler.TYPE_CELL, 0);
		a.refCast(WasmLispCompiler.TYPE_CONS).structGet(WasmLispCompiler.TYPE_CONS, 0);
		a.end();
		a.refCast(WasmLispCompiler.TYPE_HASH_BUCKETS).tee(dims).arrayLen().set(at);
		a.loop("more").get(at).ifVoid();
		a.get(dims).get(at).i32(1).op(Instruction.I32_SUB).tee(at).arrayGet(WasmLispCompiler.TYPE_HASH_BUCKETS);
		a.get(list);
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		a.set(list).br("more").end().end();
		return a.get(list).finish();
	}

	/**
	 * The body of the block's function at an offset.
	 * @param i the offset
	 * @param flags the module's flags
	 * @return the encoded body
	 */
	static byte[] build(int i, Flags flags) {
		return switch (i) {
			case SPLIT -> buildSplit(flags);
			case JOIN -> buildJoin(flags);
			case SORT -> buildSort();
			case CAT -> buildCat(flags.pairsJoined());
			case COUNT -> buildCount();
			case STR_DECODE -> WasmStringRuntimeBuilder.buildStrDecodeBody();
			case VEC_OF -> buildVecOf(0, flags);
			case VEC_PUT -> buildVecPut();
			case SYM_NAME -> WasmSymbolApiRuntimeBuilder.buildSymbolName(flags.internLive(), flags.symbolNameCache());
			case REVERSED_CHARS_TO_STRING -> buildReversedCharsToString();
			case ARRAY_KIND -> WasmArrayKind.buildBody(flags.arrayKinds(), flags.simd());
			case SIMPLE_ARRAY_KIND -> WasmArrayKind.buildSimpleBody(flags.javaArrayClasses());
			case ARRAY_DIMS -> buildArrayDimensions(flags);
			case DISP_TARGET -> buildDispTarget();
			case VIEW_TARGET -> buildViewTarget(flags);
			case CHARVEC_OF -> buildVecOf(1, flags);
			case LIST_TO_VECTOR -> buildListToVector();
			case ARRAY_OF -> buildArrayOf(flags);
			case GROW -> buildGrow();
			case SYMBOL_IS -> buildIdTest(STRING, false);
			case OBJ_IS -> buildIdTest(flags.instanceType(), false);
			case OBJ_IN -> buildIdTest(flags.instanceType(), true);
			case SLOT_INDEX -> flags.layoutFormat().numbers() ? buildBareName(flags)
					: buildSlotIndex(flags.instanceType(), flags.layoutFormat());
			case VEC_PUSH -> buildVectorPush(flags);
			case ARRAY_ZERO -> buildArrayZero(flags);
			case CHARACTER_IS -> buildIdTest(CHAR, false);
			case CHARACTER_IN -> buildCharacterIn();
			case VECTOR_REF ->
				flags.speed() ? WasmArrayRuntimeBuilder.buildVectorRefBody(flags.boundsOperator(), flags.simd())
						: buildAmong(flags.instanceType());
			case VECTOR_TO_LIST -> buildVectorToList(flags);
			case STRING_POSITION -> buildStringPosition();
			case VECTOR_SET -> WasmArrayRuntimeBuilder.buildVectorSetBody(flags.operatorGlobal(),
					flags.boundsOperator(), flags.storeRow(), flags.simd());
			case INT_LOW -> buildIntLow();
			default -> throw new IllegalArgumentException("no bulk runtime function " + i);
		};
	}

	/**
	 * The functions that test an id: {@code _sym_is}, {@code _obj_is}, {@code _obj_in},
	 * {@code _chr_is}, {@code _chr_in}.
	 * @param importShift what the functions' indices are moved by
	 * @return their indices
	 */
	static int[] idTests(int importShift) {
		int first = WasmLispCompiler.FUNC_BULK_BASE + importShift;
		return new int[] { first + SYMBOL_IS, first + OBJ_IS, first + OBJ_IN, first + CHARACTER_IS,
				first + CHARACTER_IN };
	}

	/**
	 * The ones of {@link #idTests} that ask for a layout.
	 * @param importShift what the functions' indices are moved by
	 * @return their indices
	 */
	static java.util.Set<Integer> layoutTests(int importShift) {
		int first = WasmLispCompiler.FUNC_BULK_BASE + importShift;
		return java.util.Set.of(first + OBJ_IS, first + OBJ_IN);
	}

	/**
	 * What the id tests answer by their first argument's representation, for the
	 * type-test fold: 0 of anything but their struct, as the type test in line does.
	 * @param instanceType the type index of an instance, -1 where the module has none
	 * @param importShift what the functions' indices are moved by
	 * @return the claims by function index
	 */
	static Map<Integer, WasmRefTypeFolder.Classifier> idTestAnswers(int instanceType, int importShift) {
		int[] either = { 0, 1 };
		WasmRefTypeFolder.Classifier instance = new WasmRefTypeFolder.Classifier(
				instanceType < 0 ? Map.of() : Map.of(instanceType, either), 0);
		WasmRefTypeFolder.Classifier character = new WasmRefTypeFolder.Classifier(Map.of(CHAR, either), 0);
		int[] tests = idTests(importShift);
		return Map.of(tests[0], new WasmRefTypeFolder.Classifier(Map.of(STRING, either), 0), tests[1], instance,
				tests[2], instance, tests[3], character, tests[4], character);
	}

	// _sym_is, _obj_is, _chr_is (x, id), _obj_in (x, start, span): x is a struct of the
	// type, whose first field is the id, or in the run. No site calls the one of a type
	// the module
	// does not have. One br_on_cast_fail is a byte less here, but three more where a
	// module's only site takes the body in line.
	private static byte[] buildIdTest(int type, boolean run) {
		Asm a = new Asm(run ? 3 : 2);
		if (type < 0) {
			return a.i32(0).finish();
		}
		a.get(0).refTest(type).ifI32();
		a.get(0).refCast(type).structGet(type, 0).get(1);
		if (run) {
			a.op(Instruction.I32_SUB).get(2).op(Instruction.I32_LT_U);
		}
		else {
			a.op(Instruction.I32_EQ);
		}
		return a.elseArm().i32(0).end().finish();
	}

	// _obj_among (x, table): the table says from the last number down how many are in no
	// run and how many are in one, in turn, a byte each. A record's address is above
	// every number, so what is left of it is less than nothing at the first byte.
	private static byte[] buildAmong(int type) {
		Asm a = new Asm(2);
		if (type < 0) {
			return a.i32(0).finish();
		}
		int left = a.local(Kind.I32);
		int in = a.local(Kind.I32);
		a.get(0).refTest(type).ifI32();
		a.i32(WasmInstanceLayouts.LAST_NUMBER).get(0).refCast(type).structGet(type, 0);
		a.op(Instruction.I32_SUB).set(left);
		a.loopI32("next").get(in).get(in).op(Instruction.I32_EQZ).set(in);
		a.get(left).get(1);
		a.w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		a.op(Instruction.I32_SUB).tee(left);
		a.get(1).i32(1).op(Instruction.I32_ADD).set(1);
		a.i32(0).op(Instruction.I32_GE_S).brIf("next").end();
		return a.elseArm().i32(0).end().finish();
	}

	// _chr_in (x, start, mask): the code less the start is a place in the mask, whose bit
	// is
	// set; a shift counts modulo 32, so a place outside is told apart.
	private static byte[] buildCharacterIn() {
		Asm a = new Asm(3);
		a.get(0).refTest(CHAR).ifI32();
		a.get(2).get(0).refCast(CHAR).structGet(CHAR, 0).get(1).op(Instruction.I32_SUB).tee(1);
		a.op(Instruction.I32_SHR_U).get(1).i32(Integer.SIZE).op(Instruction.I32_LT_U).op(Instruction.I32_AND);
		return a.elseArm().i32(0).end().finish();
	}

	// _bare_name (x, unused): a number's word tells where its text lies.
	private static byte[] buildBareName(Flags flags) {
		int instance = flags.instanceType();
		WasmInstanceLayouts.Names names = flags.bareNames();
		Asm a = new Asm(2);
		int layout = a.local(Kind.I32);
		int word = a.local(Kind.I32);
		a.get(0).refTest(instance).ifEq();
		a.get(0).refCast(instance).structGet(instance, 0).set(layout);
		flags.layoutFormat().isNumber(a.w, w -> a.get(layout));
		a.ifEq();
		a.get(layout).i32(2).op(Instruction.I32_SHL).i32(names.words()).op(Instruction.I32_ADD).load32().tee(word);
		a.i32(0xFFFFFF).op(Instruction.I32_AND).i32(names.address()).op(Instruction.I32_ADD);
		a.get(word).i32(24).op(Instruction.I32_SHR_U);
		WasmEmitHelper.emitStrBuildCall(a.w);
		a.elseArm().refNull().end();
		return a.elseArm().refNull().end().finish();
	}

	// _slot_index (x, name): the symbol's member against the names of x's layout record,
	// in the record's order. The member is what is behind its package's marker, the first
	// colon and one right behind it; the marker of a keyword and of an uninterned symbol
	// stays, which no slot's name has (LispSymbol.unqualifiedName).
	private static byte[] buildSlotIndex(int instanceType, WasmInstanceLayouts.Format layoutFormat) {
		Asm a = new Asm(2);
		if (instanceType < 0) {
			return a.refNull().finish();
		}
		int name = a.local(Kind.BYTES);
		int record = a.local(Kind.I32);
		int member = a.local(Kind.I32);
		int slot = a.local(Kind.I32);
		int entry = a.local(Kind.I32);
		int i = a.local(Kind.I32);
		a.block("none");
		a.get(0).refTest(instanceType).get(1).refTest(STRING).op(Instruction.I32_AND).op(Instruction.I32_EQZ);
		a.brIf("none");
		a.get(0).refCast(instanceType).structGet(instanceType, 0).set(record);
		a.get(1);
		WasmEmitHelper.emitStrBytesArray(a.w);
		a.set(name);
		a.block("bare").loop("scan");
		a.get(i).get(name).arrayLen().op(Instruction.I32_GE_U).brIf("bare");
		a.get(name).get(i).arrayGetU(BYTES);
		increment(a, i);
		a.i32(':').op(Instruction.I32_NE).brIf("scan").end();
		// i is behind the first colon: at 1 a keyword's, at 2 behind a # an uninterned
		// symbol's
		a.get(i).get(name).i32(0).arrayGetU(BYTES).i32('#').op(Instruction.I32_EQ).i32(1).op(Instruction.I32_ADD);
		a.op(Instruction.I32_LE_U).brIf("bare");
		a.get(i).tee(member).get(name).arrayLen().op(Instruction.I32_GE_U).brIf("bare");
		a.get(i).get(name).get(i).arrayGetU(BYTES).i32(':').op(Instruction.I32_EQ).op(Instruction.I32_ADD);
		a.set(member).end();
		a.loop("slots");
		a.get(slot).get(record);
		layoutFormat.slotCount(a.w);
		a.op(Instruction.I32_GE_U).brIf("none");
		a.get(record).get(slot);
		layoutFormat.slotEntry(a.w);
		a.tee(entry);
		layoutFormat.slotNameLength(a.w);
		a.tee(i).get(name).arrayLen().get(member).op(Instruction.I32_SUB).op(Instruction.I32_EQ).ifVoid();
		// from the last byte to the first
		a.loop("bytes");
		a.get(i).op(Instruction.I32_EQZ).ifVoid().get(slot).i31().ret().end();
		a.get(i).i32(1).op(Instruction.I32_SUB).tee(i).get(entry);
		layoutFormat.slotNameOffset(a.w);
		a.op(Instruction.I32_ADD).load8u();
		a.get(name).get(member).get(i).op(Instruction.I32_ADD).arrayGetU(BYTES);
		a.op(Instruction.I32_EQ).brIf("bytes");
		a.end().end();
		increment(a, slot);
		a.br("slots").end().end();
		return a.refNull().finish();
	}

	// _grow (top): memory.grow by the pages missing under top, if any is. A refusal goes
	// unsaid: the write the caller makes next traps.
	private static byte[] buildGrow() {
		Asm a = new Asm(1);
		a.get(0).i32(0xffff).op(Instruction.I32_ADD).i32(16).op(Instruction.I32_SHR_U);
		a.memorySize().op(Instruction.I32_SUB).tee(0).i32(0).op(Instruction.I32_GT_S).ifVoid();
		a.get(0);
		a.w.write(Instruction.GROW_MEMORY, 0x00);
		a.op(Instruction.DROP).end();
		return a.finish();
	}

	// _disp_target (array): the data slot of a header that is no storage of the array's
	// own -- a general array's target cell, a packed vector. An immutable string has no
	// header, and the string a string in string form holds is its own
	// (WasmArrayRuntimeBuilder.emitNewStringFormCell): nil for both. A view of an
	// immutable string holds the string in string form _view_target made around it: the
	// string is the answer while that one still holds it under its flag, and what it
	// became once a store took the string. A packed vector, which no cell holds, traps on
	// the cast, as the site's own code did.
	private static byte[] buildDispTarget() {
		Asm a = new Asm(1);
		int data = a.local(Kind.EQ);
		int rest = a.local(Kind.CONS);
		a.blockEq("target");
		a.get(0).refTest(STRING).ifVoid().refNull().ret().end();
		a.get(0).refCast(CELL).structGet(CELL, 0).refCast(CONS).structGet(CONS, 1).refCast(CONS);
		a.structGet(CONS, 1).tee(data).refTest(ARR);
		a.get(data).refTest(STRING).op(Instruction.I32_OR).ifVoid().refNull().ret().end();
		a.get(data).brOnCastFail("target", CELL).structGet(CELL, 0).refCast(CONS).structGet(CONS, 1).refCast(CONS);
		a.tee(rest).structGet(CONS, 1).refTest(STRING);
		a.get(rest).structGet(CONS, 0).refCast(CONS).structGet(CONS, 1).refCast(CONS).structGet(CONS, 0);
		a.isNull().op(Instruction.I32_EQZ).op(Instruction.I32_AND).ifEq();
		a.get(rest).structGet(CONS, 1);
		a.elseArm().get(data).end();
		a.end();
		return a.finish();
	}

	// _view_target (target, total, offset): an immutable string as a string in string
	// form made around it, its flag slot set -- which no string a producer made has, and
	// which the store that takes the string resets
	// (WasmArrayRuntimeBuilder.buildArrSetBody) --, anything else as it is. No header but
	// a string in string form's holds a string in its data slot, so a view of a string
	// is a view of one. Then the bound every view is made under, once here rather than
	// at each site: a trap unless 0 <= offset and total + offset <= the target's element
	// count -- a packed integer vector's length, else the product of its dims.
	private static byte[] buildViewTarget(Flags flags) {
		Asm a = new Asm(3);
		int count = a.local(Kind.I32);
		a.get(0).refTest(STRING).ifVoid();
		WasmArrayRuntimeBuilder.emitNewStringFormCell(a.w, 0, flags.identityHash(), true);
		a.set(0).end();
		WasmArrayCompiler.testIntVector(a.w, 0);
		a.ifI32();
		WasmArrayCompiler.emitPackedIntLen(a.w, 0);
		a.elseArm();
		a.get(0).refTest(WasmLispCompiler.TYPE_FARRAY).ifEq();
		a.get(0).refCast(WasmLispCompiler.TYPE_FARRAY).structGet(WasmLispCompiler.TYPE_FARRAY, 0);
		a.elseArm();
		a.get(0).refCast(CELL).structGet(CELL, 0).refCast(CONS).structGet(CONS, 0);
		a.end();
		a.call(WasmLispCompiler.FUNC_ARR_TOTAL).unI31();
		a.end();
		a.set(count);
		a.get(2).unI31().i32(0).op(Instruction.I32_LT_S);
		a.get(1).unI31().get(2).unI31().op(Instruction.I32_ADD).get(count).op(Instruction.I32_GT_S);
		a.op(Instruction.I32_OR).ifVoid().op(Instruction.UNREACHABLE).end();
		return a.get(0).finish();
	}

	// _vec_of (data) and _charvec_of (data): (dims . ((nil . (nil . marker)) . data)),
	// the general vector of no fill pointer that (make-array n) builds, over the storage
	// it is given. Its cell names that storage and the meta cons
	// (WasmLispCompiler.CELL_STORAGE_FIELD).
	private static byte[] buildVecOf(int marker, Flags flags) {
		Asm a = new Asm(1);
		int meta = a.local(Kind.CONS);
		a.get(0).refCast(ARR).arrayLen().i31().arrayNewFixed(ARR, 1);
		a.refNull().refNull().i32(marker).i31();
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		a.tee(meta).get(0);
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		a.get(0).refCast(ARR).get(meta);
		emitCellOverFields(a, flags);
		return a.finish();
	}

	// _arr_of (dims, data, fill-pointer, adjustable, marker): (dims . ((fill-pointer .
	// (adjustable . marker)) . data)). A vector's cell names the storage and the meta
	// cons (WasmLispCompiler.CELL_STORAGE_FIELD); one of another rank names neither.
	private static byte[] buildArrayOf(Flags flags) {
		Asm a = new Asm(5);
		int meta = a.local(Kind.CONS);
		int header = a.local(Kind.CONS);
		a.get(0).get(2).get(3).get(4);
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		a.tee(meta).get(1);
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		a.set(header);
		a.get(0).refCast(ARR).arrayLen().i32(1).op(Instruction.I32_EQ).ifEq();
		a.get(header).get(1).refCast(ARR).get(meta);
		emitCellOverFields(a, flags);
		a.elseArm().get(header);
		WasmEmitHelper.emitNewCell(a.w, flags.identityHash());
		a.end();
		return a.finish();
	}

	// struct.new TYPE_CELL over the header, the storage and the meta cons on the stack.
	private static void emitCellOverFields(Asm a, Flags flags) {
		if (flags.identityHash().objects()) {
			a.i32(0);
		}
		a.structNew(CELL);
	}

	// _vec_push (value, vector, extension): the element stored at the fill pointer, which
	// is the answer, and the fill pointer advanced. A full vector is nil for vector-push,
	// before the value is looked at, and grows otherwise, behind the check of the value:
	// an error leaves the vector as it was. A header is
	// (dims . ((fill-pointer . (adjustable . marker)) . storage)).
	private static byte[] buildVectorPush(Flags flags) {
		Asm a = new Asm(3);
		int value = 0;
		int vector = 1;
		int extension = 2;
		int header = a.local(Kind.CONS);
		int rest = a.local(Kind.CONS);
		int meta = a.local(Kind.CONS);
		int dims = a.local(Kind.ARR);
		int storage = a.local(Kind.ARR);
		int index = a.local(Kind.I32);
		int capacity = a.local(Kind.I32);
		int more = a.local(Kind.I32);
		int full = a.local(Kind.I32);
		int operator = a.local(Kind.I32);
		boolean eh = flags.operatorGlobal() >= 0;
		a.get(vector);
		if (eh) {
			a.get(extension).globalGet(flags.sentinelGlobal()).op(Instruction.REF_EQ).ifI32();
			a.i32(flags.pushRow()).elseArm().i32(flags.pushExtendRow()).end().tee(operator);
			a.i31().call(WasmLispCompiler.FUNC_FP_HDR);
		}
		else {
			a.refCast(CELL).structGet(CELL, 0);
		}
		a.refCast(CONS).tee(header).structGet(CONS, 1).refCast(CONS).tee(rest).structGet(CONS, 0);
		// without a fill pointer, outside EH mode, this cast is the trap
		a.refCast(CONS).tee(meta).structGet(CONS, 0).unI31().tee(index);
		a.get(header).structGet(CONS, 0).refCast(ARR).tee(dims).i32(0).arrayGet(ARR).unI31().tee(capacity);
		a.op(Instruction.I32_GE_S).set(full).get(capacity).set(more);
		a.get(extension).globalGet(flags.sentinelGlobal()).op(Instruction.REF_EQ).ifVoid();
		a.get(full).ifVoid().refNull().ret().end();
		a.elseArm().get(extension).isNull().op(Instruction.I32_EQZ).ifVoid();
		// How many more a full vector is to hold: as many again where no extension is
		// given. One is checked with room or full: in EH mode as a make-array dimension
		// is (the check clears the operator), else by a trap.
		if (eh && flags.extensionAsked()) {
			a.get(operator).globalSet(flags.operatorGlobal());
			a.get(extension).i32((int) ClConstants.arraySizeLimit(true)).call(WasmLispCompiler.FUNC_IDX_IN).set(more);
		}
		else {
			a.get(extension).unI31().set(more);
			if (flags.extensionAsked()) {
				a.get(more).i32(0).op(Instruction.I32_LT_S).ifVoid().op(Instruction.UNREACHABLE).end();
			}
		}
		a.end().end();
		if (eh && flags.charvecPossible()) {
			a.get(vector).call(WasmLispCompiler.FUNC_CHARVEC_P);
			a.get(value).refTest(CHAR).op(Instruction.I32_GT_U).ifVoid();
			a.get(operator).globalSet(flags.operatorGlobal()).get(value);
			WasmOperandTypes.emitLanding(a.w, OperandTypes.Kind.CHARACTER);
			a.end();
		}
		// Only where it grows is a vector full here. The extension is asked again for
		// the fold: a module that only calls vector-push keeps no growth.
		a.get(extension).globalGet(flags.sentinelGlobal()).op(Instruction.REF_EQ).op(Instruction.I32_EQZ).ifVoid();
		a.get(full).ifVoid();
		// A view stops being one: the growth is of storage of its own.
		a.get(header).call(WasmLispCompiler.FUNC_ARR_UNDISPLACE).op(Instruction.DROP);
		// ArrayGrowth.grownCapacity: that many more, and one at least
		a.get(dims).i32(0).get(capacity).get(more).op(Instruction.I32_ADD);
		a.get(more).op(Instruction.I32_EQZ).op(Instruction.I32_ADD).tee(capacity).i31().arraySet(ARR);
		a.get(meta).call(WasmLispCompiler.FUNC_BULK_BASE + ARRAY_ZERO).get(capacity).arrayNew(ARR).tee(storage);
		a.i32(0).get(rest).structGet(CONS, 1).refCast(ARR).i32(0).get(index).arrayCopy(ARR, ARR);
		// the header's storage and what the cell names of it
		// (WasmLispCompiler.CELL_STORAGE_FIELD)
		a.get(rest).get(storage).structSet(CONS, 1);
		a.get(vector).refCast(CELL).get(storage).structSet(CELL, WasmLispCompiler.CELL_STORAGE_FIELD);
		a.get(vector).refCast(CELL).get(meta).structSet(CELL, WasmLispCompiler.CELL_META_FIELD);
		a.end().end();
		if (flags.speed()) {
			// a vector-push-extend without an extension did as much at its site
			a.block("stored").get(extension).isNull().op(Instruction.I32_EQZ).ifVoid().blockEq("view");
			a.get(rest).structGet(CONS, 1).brOnCastFail("view", ARR).get(index).get(value).arraySet(ARR);
			a.br("stored").end().op(Instruction.DROP).end();
		}
		// Through _arr_set: the push into a view stores in its target.
		a.get(header).get(index).get(value).call(WasmLispCompiler.FUNC_ARR_SET).op(Instruction.DROP);
		if (flags.speed()) {
			a.end();
		}
		a.get(meta).get(index).i32(1).op(Instruction.I32_ADD).i31().structSet(CONS, 0);
		return a.get(index).i31().finish();
	}

	// _arr_zero (meta): the zero of the element type the marker stands for
	// (WasmArrayCompiler.elementTypeMarker), nil for the array that remembers none. An
	// element type the module names nowhere has no arm.
	private static byte[] buildArrayZero(Flags flags) {
		boolean integers = flags.remembers(ArrayElementTypes.UNSIGNED_BYTE_8, ArrayElementTypes.UNSIGNED_BYTE_16,
				ArrayElementTypes.UNSIGNED_BYTE_32, ArrayElementTypes.BIT);
		boolean floats = flags.remembers(ArrayElementTypes.SINGLE_FLOAT, ArrayElementTypes.DOUBLE_FLOAT);
		Asm a = new Asm(1);
		int marker = a.local(Kind.I32);
		a.get(0).refCast(CONS).structGet(CONS, 1).refCast(CONS).structGet(CONS, 1).unI31().tee(marker);
		a.i32(WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.CHARACTER)).op(Instruction.I32_EQ).ifEq();
		a.i32(ArrayElementTypes.DEFAULT_CHARACTER).structNew(CHAR);
		a.elseArm();
		if (integers || floats) {
			a.get(marker).ifEq();
			if (integers && floats) {
				// single-float and double-float, side by side
				a.get(marker).i32(WasmArrayCompiler.elementTypeMarker(ArrayElementTypes.SINGLE_FLOAT));
				a.op(Instruction.I32_SUB).i32(2).op(Instruction.I32_LT_U).ifEq();
			}
			if (floats) {
				a.f64(0).structNew(WasmLispCompiler.TYPE_FLOAT);
			}
			if (integers && floats) {
				a.elseArm();
			}
			if (integers) {
				a.i32(0).i31();
			}
			if (integers && floats) {
				a.end();
			}
			a.elseArm();
		}
		a.refNull();
		if (integers || floats) {
			a.end();
		}
		return a.end().finish();
	}

	// _list_to_vec (list): the elements stored in the list's own order, and _vec_of. A
	// list _seq_len counted is proper, so the walk's casts hold.
	private static byte[] buildListToVector() {
		Asm a = new Asm(1);
		int data = a.local(Kind.ARR);
		int i = a.local(Kind.I32);
		a.get(0).call(WasmLispCompiler.FUNC_SEQ_LEN).unI31().arrayNewDefault(ARR).set(data);
		a.block("stored").loop("store");
		a.get(0).isNull().brIf("stored");
		a.get(data).get(i).get(0).refCast(CONS).structGet(CONS, 0).arraySet(ARR);
		increment(a, i);
		a.get(0).refCast(CONS).structGet(CONS, 1).set(0);
		a.br("store");
		a.end().end();
		a.get(data).call(WasmLispCompiler.FUNC_BULK_BASE + VEC_OF);
		return a.finish();
	}

	// _vec_to_list (vector): from the last element down, so the conses come out in order.
	// A string's bytes are decoded where they stand, a character from its last byte: what
	// a continuation byte is, only its first two bits say.
	private static byte[] buildVectorToList(Flags flags) {
		Asm a = new Asm(1);
		int list = a.local(Kind.EQ);
		int scratch = a.local(Kind.EQ);
		int at = a.local(Kind.I32);
		int storage = a.local(Kind.ARR);
		a.block("text");
		vectorStorage(a, 0, storage, at, scratch, "text");
		a.loop("down").get(at).ifVoid();
		a.get(storage).get(at).i32(1).op(Instruction.I32_SUB).tee(at).arrayGet(ARR);
		pushOnto(a, list, flags).br("down").end().end();
		a.get(list).ret();
		a.end();
		// a string, or the one a string in string form holds in its data slot
		int bytes = a.local(Kind.BYTES);
		int code = a.local(Kind.I32);
		int more = a.local(Kind.I32);
		int octet = a.local(Kind.I32);
		a.blockEq("refused").blockEq("held");
		a.get(0).brOnCastFail("held", CELL).structGet(CELL, 0).brOnCastFail("refused", CONS);
		a.structGet(CONS, 1).brOnCastFail("refused", CONS).structGet(CONS, 1);
		a.end();
		a.brOnCastFail("refused", STRING);
		WasmEmitHelper.emitStrBytesArray(a.w);
		a.tee(bytes).arrayLen().i32(1).op(Instruction.I32_SUB).set(at);
		a.loop("down").get(at).i32(1).op(Instruction.I32_GT_S).ifVoid();
		a.get(bytes).get(at).i32(1).op(Instruction.I32_SUB).tee(at).arrayGetU(BYTES).tee(code);
		a.i32(0x80).op(Instruction.I32_GE_U).ifVoid();
		// code = the bits behind, more = how many
		a.i32(0).tee(more).set(code);
		a.loop("lead").get(bytes).get(at).arrayGetU(BYTES).tee(octet).i32(0xC0).op(Instruction.I32_LT_U).ifVoid();
		a.get(octet).i32(0x3F).op(Instruction.I32_AND).get(more).op(Instruction.I32_SHL).get(code);
		a.op(Instruction.I32_OR).set(code);
		a.get(more).i32(6).op(Instruction.I32_ADD).set(more);
		a.get(at).i32(1).op(Instruction.I32_SUB).set(at).br("lead").end().end();
		// the lead of n bytes: 6 - n of its bits are the character's
		a.get(octet).i32(0x7F).get(more).i32(6).op(Instruction.I32_DIV_U).i32(1).op(Instruction.I32_ADD);
		a.op(Instruction.I32_SHR_U).op(Instruction.I32_AND).get(more).op(Instruction.I32_SHL).get(code);
		a.op(Instruction.I32_OR).set(code);
		a.end();
		a.get(code).structNew(CHAR);
		pushOnto(a, list, flags).br("down").end().end();
		a.get(list).ret();
		a.end().op(Instruction.DROP);
		// a packed vector, or a view: element by element
		a.get(0).call(WasmLispCompiler.FUNC_SEQ_LEN).unI31().set(at);
		a.loop("down").get(at).ifVoid();
		a.get(at).i32(1).op(Instruction.I32_SUB).set(at);
		a.get(0).refTest(CELL).ifEq();
		a.get(0).refCast(CELL).structGet(CELL, 0).get(at).call(WasmLispCompiler.FUNC_ARR_GET);
		a.elseArm();
		WasmArrayRuntimeBuilder.emitPackedTargetRead(a.w, 0, at, flags.simd());
		a.end();
		pushOnto(a, list, flags).br("down").end().end();
		return a.get(list).finish();
	}

	// list = (cons <the value on the stack> list).
	private static Asm pushOnto(Asm a, int list, Flags flags) {
		a.get(list);
		WasmEmitHelper.emitNewCons(a.w, flags.identityHash());
		return a.set(list);
	}

	// _str_position (character, sequence, start, end, from-end): one walk of the bytes,
	// each
	// character's folded into one number as they are passed (fold) and compared to the
	// wanted one's. A string is TYPE_STRING behind its frame -- a symbol's name has none
	// --
	// or what a string in string form holds.
	private static byte[] buildStringPosition() {
		int character = 0;
		int sequence = 1;
		int start = 2;
		int end = 3;
		int fromEnd = 4;
		Asm a = new Asm(5);
		int text = a.local(Kind.STRING);
		int bytes = a.local(Kind.BYTES);
		int index = a.local(Kind.I32);
		int limit = a.local(Kind.I32);
		int at = a.local(Kind.I32);
		int octet = a.local(Kind.I32);
		int folded = a.local(Kind.I32);
		int wanted = a.local(Kind.I32);
		int hit = a.local(Kind.I32);
		a.block("undecided").blockEq("refused").blockEq("held");
		a.get(sequence).brOnCastFail("held", CELL).structGet(CELL, 0).brOnCastFail("refused", CONS);
		a.structGet(CONS, 1).brOnCastFail("refused", CONS).structGet(CONS, 1);
		a.end();
		a.brOnCastFail("refused", STRING).tee(text).structGet(STRING, 2).refCast(BYTES).tee(bytes);
		a.i32(0).arrayGetU(BYTES).i32(QUOTE).op(Instruction.I32_NE).brIf("undecided");
		// the characters from the start to the end, or to the last
		a.get(text).call(WasmLispCompiler.FUNC_STR_CHAR_COUNT).set(limit);
		a.get(end).isNull().op(Instruction.I32_EQZ).ifVoid();
		a.get(end).brOnCastFail("refused", I31).i31Get().tee(at).get(limit).op(Instruction.I32_GT_U).brIf("undecided");
		a.get(at).set(limit).end();
		a.i32(1).set(at);
		a.get(start).brOnCastFail("refused", I31).i31Get().tee(index).ifVoid();
		a.get(index).get(limit).op(Instruction.I32_GT_U).brIf("undecided");
		a.get(text).get(index).call(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET).set(at).end();
		a.get(character).refCast(CHAR).structGet(CHAR, 0).tee(folded);
		a.i32(0).i32(foldOffset(0x80)).i32(foldOffset(0x800)).i32(foldOffset(0x10000));
		a.get(folded).i32(0x10000).op(Instruction.I32_LT_U).op(Instruction.SELECT);
		a.get(folded).i32(0x800).op(Instruction.I32_LT_U).op(Instruction.SELECT);
		a.get(folded).i32(0x80).op(Instruction.I32_LT_U).op(Instruction.SELECT);
		a.op(Instruction.I32_ADD).set(wanted);
		a.get(index).i32(1).op(Instruction.I32_SUB).set(index);
		a.i32(-1).set(hit);
		a.block("done").loop("scan");
		a.get(bytes).get(at).arrayGetS(BYTES).tee(octet).i32(LEAD).op(Instruction.I32_LT_S).ifI32();
		a.get(folded).i32(6).op(Instruction.I32_SHL).get(octet).op(Instruction.I32_ADD);
		a.elseArm();
		// the closing quote leads no character of the string's, the end stands before it
		a.get(index).i32(1).op(Instruction.I32_ADD).tee(index).get(limit).op(Instruction.I32_EQ).brIf("done");
		a.get(octet);
		a.end().tee(folded).get(wanted).op(Instruction.I32_EQ).ifVoid();
		a.get(index).set(hit);
		a.get(fromEnd).isNull().brIf("done");
		a.end();
		increment(a, at);
		a.br("scan").end().end();
		a.get(hit).i31().ret();
		a.end().op(Instruction.DROP).end();
		return a.refNull().finish();
	}

	// The least a byte that leads a character is with its sign: 0x80 to 0xBF continue
	// one.
	private static final int LEAD = -64;

	// The number the bytes of a character fold to -- the first with its sign, then 64
	// times
	// that and the next -- less its code. It is one number for a width, and no
	// character's
	// is another's or what the first bytes of a longer one fold to.
	private static int foldOffset(int character) {
		int folded = 0;
		for (byte octet : Character.toString(character).getBytes(StandardCharsets.UTF_8)) {
			folded = octet < LEAD ? (folded << 6) + octet : octet;
		}
		return folded - character;
	}

	// _vec_put (data, start, run): array.copy of the whole run to data[start ..], then
	// data.
	private static byte[] buildVecPut() {
		Asm a = new Asm(3);
		int run = a.local(Kind.ARR);
		a.get(2).refCast(ARR).set(run);
		a.get(0).refCast(ARR).get(1).unI31().get(run).i32(0).get(run).arrayLen().arrayCopy(ARR, ARR);
		a.get(0);
		return a.finish();
	}

	// The framed bytes of the immutable string in a local, into bytes; a branch to fail
	// for anything else (a symbol's name is the same struct without the frame, and may
	// be empty).
	private static void stringBytes(Asm a, int value, int bytes, String fail) {
		a.get(value).refTest(STRING).op(Instruction.I32_EQZ).brIf(fail);
		a.get(value);
		WasmEmitHelper.emitStrBytesArray(a.w);
		a.tee(bytes).arrayLen().op(Instruction.I32_EQZ).brIf(fail);
		a.get(bytes).i32(0).arrayGetU(BYTES).i32(QUOTE).op(Instruction.I32_NE).brIf(fail);
	}

	// The storage and the length of the general vector in a local -- a rank-1 array with
	// storage of its own, whose cell names both
	// (WasmLispCompiler.CELL_STORAGE_FIELD)
	// -- or a branch to fail. The length is the fill pointer, else the storage's own.
	private static void vectorStorage(Asm a, int value, int storage, int n, int scratch, String fail) {
		a.get(value).refTest(CELL).op(Instruction.I32_EQZ).brIf(fail);
		a.get(value)
			.refCast(CELL)
			.structGet(CELL, WasmLispCompiler.CELL_STORAGE_FIELD)
			.tee(storage)
			.isNull()
			.brIf(fail);
		a.get(value).refCast(CELL).structGet(CELL, WasmLispCompiler.CELL_META_FIELD).structGet(CONS, 0).tee(scratch);
		a.isNull().ifI32().get(storage).arrayLen().elseArm().get(scratch).unI31().end().set(n);
	}

	// dst[dpos ..] = src[spos .. spos + count), all i32 locals but the arrays. One
	// array.copy whatever the count: a loop for a few bytes was measured no faster
	// (.kb/bulk-primitives.md).
	private static void copyBytes(Asm a, int dst, int dpos, int src, int spos, int count) {
		a.get(dst).get(dpos).get(src).get(spos).get(count).arrayCopy(BYTES, BYTES);
	}

	private static void increment(Asm a, int local) {
		a.get(local).i32(1).op(Instruction.I32_ADD).set(local);
	}

	// --- split -----------------------------------------------------------------

	/** The locals of {@code _str_split}. */
	private record Split(int sb, int pb, int piece, int out, int end, int m, int limit, int first, int last, int i,
			int j, int from, int count, int k, int len, int framed, int n, int id, int cc, int ascii, int one) {
	}

	// _str_split (string, separator, limit): the pieces of the string between the
	// leftmost LIMIT occurrences of the separator that do not overlap (all of them when
	// LIMIT is negative), in a fresh vector as (make-array n :adjustable t :fill-pointer
	// n) makes one. Nil for an operand that is no string, an empty separator or a limit
	// that is no fixnum. The occurrences are counted first, so the vector is made at its
	// size and each piece is one byte array filled from the string's.
	private static byte[] buildSplit(Flags flags) {
		Asm a = new Asm(3);
		Split s = new Split(a.local(Kind.BYTES), a.local(Kind.BYTES), a.local(Kind.BYTES), a.local(Kind.ARR),
				a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32),
				a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32),
				a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32),
				a.local(Kind.I32), a.local(Kind.I32));
		a.block("fail");
		WasmEmitHelper.emitCharvecToStrLocal(a.w, 0, flags.charvecPossible());
		WasmEmitHelper.emitCharvecToStrLocal(a.w, 1, flags.charvecPossible());
		stringBytes(a, 0, s.sb, "fail");
		stringBytes(a, 1, s.pb, "fail");
		a.get(2).refTest(I31).op(Instruction.I32_EQZ).brIf("fail");
		a.get(2).unI31().tee(s.limit).i32(0).op(Instruction.I32_LT_S);
		a.ifVoid().i32(Integer.MAX_VALUE).set(s.limit).end();
		a.get(s.sb).arrayLen().i32(1).op(Instruction.I32_SUB).set(s.end);
		a.get(s.pb).arrayLen().i32(2).op(Instruction.I32_SUB).tee(s.m).i32(0).op(Instruction.I32_LE_S).brIf("fail");
		a.get(s.pb).i32(1).arrayGetU(BYTES).set(s.first);
		a.get(s.end).get(s.m).op(Instruction.I32_SUB).set(s.last);
		a.i32(1).set(s.one);
		// a piece of a string whose every character is one byte is counted by its bytes
		a.get(0).refCast(STRING).structGet(STRING, CHAR_COUNT);
		a.get(s.end).i32(1).op(Instruction.I32_SUB).op(Instruction.I32_EQ).set(s.ascii);
		scan(a, s, () -> a.get(s.count).get(s.limit).op(Instruction.I32_GE_U), () -> increment(a, s.count));
		a.get(s.count).i32(1).op(Instruction.I32_ADD).tee(s.n).arrayNewDefault(ARR).set(s.out);
		a.i32(1).set(s.from);
		scan(a, s, () -> a.get(s.k).get(s.count).op(Instruction.I32_GE_U), () -> {
			piece(a, s, s.i, flags.speed());
			a.get(s.i).get(s.m).op(Instruction.I32_ADD).set(s.from);
		});
		piece(a, s, s.end, flags.speed());
		a.get(s.n).i31().arrayNewFixed(ARR, 1).get(s.out);
		a.get(s.n).i31().call(WasmLispCompiler.FUNC_T_SYM).i32(0).i31();
		a.call(WasmLispCompiler.FUNC_BULK_BASE + ARRAY_OF);
		a.ret();
		a.end();
		a.refNull();
		return a.finish();
	}

	// One walk of the string from its first byte: at each occurrence of the separator
	// onMatch runs with i at its first byte, and the walk goes on behind it; it ends
	// where no occurrence fits any more or when stop answers true.
	private static void scan(Asm a, Split s, Runnable stop, Runnable onMatch) {
		a.i32(1).set(s.i);
		walk(a, new Walk(s.sb, s.pb, s.i, s.j, s.m, s.first, s.last), stop, onMatch);
	}

	/**
	 * What a walk over a string's bytes for a needle reads: the two byte arrays, the
	 * position and a counter, the needle's bytes, its first byte, and the last position
	 * an occurrence can start at.
	 */
	private record Walk(int sb, int pb, int i, int j, int m, int first, int last) {
	}

	// The walk of a string's bytes from the position in i: at each occurrence of the
	// needle onMatch runs with i at its first byte, and the walk goes on behind it; it
	// ends where no occurrence fits any more, or when stop (which may be null) answers
	// true.
	private static void walk(Asm a, Walk s, @Nullable Runnable stop, Runnable onMatch) {
		a.block("scanned").loop("scan");
		a.get(s.i).get(s.last).op(Instruction.I32_GT_S).brIf("scanned");
		if (stop != null) {
			stop.run();
			a.brIf("scanned");
		}
		a.get(s.sb).get(s.i).arrayGetU(BYTES).get(s.first).op(Instruction.I32_EQ).ifVoid();
		a.i32(1).set(s.j);
		a.block("differs").loop("rest");
		a.get(s.j).get(s.m).op(Instruction.I32_GE_U).ifVoid();
		onMatch.run();
		a.get(s.i).get(s.m).op(Instruction.I32_ADD).set(s.i);
		a.br("scan");
		a.end();
		a.get(s.sb).get(s.i).get(s.j).op(Instruction.I32_ADD).arrayGetU(BYTES);
		a.get(s.pb).get(s.j).i32(1).op(Instruction.I32_ADD).arrayGetU(BYTES);
		a.op(Instruction.I32_NE).brIf("differs");
		increment(a, s.j);
		a.br("rest");
		a.end().end();
		a.end();
		increment(a, s.i);
		a.br("scan");
		a.end().end();
	}

	// --- count -----------------------------------------------------------------

	// _str_count (needle, string, start, end): the occurrences of the needle in the
	// string between two character indices the caller checked, leftmost first and none
	// overlapping another, in one walk of the bytes. Nil for an operand that is no
	// immutable string, an empty needle or a bound that is no fixnum. A bound is its
	// byte less the opening quote in a string counted at its bytes.
	private static byte[] buildCount() {
		Asm a = new Asm(4);
		Walk s = new Walk(a.local(Kind.BYTES), a.local(Kind.BYTES), a.local(Kind.I32), a.local(Kind.I32),
				a.local(Kind.I32), a.local(Kind.I32), a.local(Kind.I32));
		int count = a.local(Kind.I32);
		a.block("fail");
		stringBytes(a, 0, s.pb, "fail");
		stringBytes(a, 1, s.sb, "fail");
		a.get(2).refTest(I31).get(3).refTest(I31).op(Instruction.I32_AND).op(Instruction.I32_EQZ).brIf("fail");
		a.get(s.pb).arrayLen().i32(2).op(Instruction.I32_SUB).tee(s.m).i32(0).op(Instruction.I32_LE_S).brIf("fail");
		a.get(s.pb).i32(1).arrayGetU(BYTES).set(s.first);
		a.get(1).refCast(STRING).structGet(STRING, CHAR_COUNT);
		a.get(s.sb).arrayLen().i32(2).op(Instruction.I32_SUB).op(Instruction.I32_EQ).ifVoid();
		a.get(2).unI31().i32(1).op(Instruction.I32_ADD).set(s.i);
		a.get(3).unI31().i32(1).op(Instruction.I32_ADD).get(s.m).op(Instruction.I32_SUB).set(s.last);
		a.elseArm();
		a.get(1).get(2).unI31().call(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET).set(s.i);
		a.get(1).get(3).unI31().call(WasmLispCompiler.FUNC_STR_CHAR_BYTE_OFFSET);
		a.get(s.m).op(Instruction.I32_SUB).set(s.last);
		a.end();
		walk(a, s, null, () -> increment(a, count));
		a.get(count).i31().ret();
		a.end();
		a.refNull();
		return a.finish();
	}

	// A piece of at most this many bytes is made with its bytes in hand.
	private static final int SHORT_PIECE = 8;

	// out[k++] = the bytes of the string from `from` short of the local `to`, framed. A
	// short piece is one array.new_fixed over the bytes read, at the speed levels: an
	// array made empty and filled by array.copy is two calls into the engine (its fill
	// and its copy), which were most of what a word of a split cost.
	private static void piece(Asm a, Split s, int to, boolean speed) {
		a.get(to).get(s.from).op(Instruction.I32_SUB).tee(s.len);
		a.i32(2).op(Instruction.I32_ADD).set(s.framed);
		a.block("made");
		if (speed) {
			java.util.Map<Integer, String> cases = new java.util.HashMap<>();
			a.block("long");
			for (int n = SHORT_PIECE; n >= 0; n--) {
				a.block("short" + n);
				cases.put(n, "short" + n);
			}
			a.get(s.len).brTable("long", cases, SHORT_PIECE + 1);
			for (int n = 0; n <= SHORT_PIECE; n++) {
				a.end();
				a.i32(QUOTE);
				for (int j = 0; j < n; j++) {
					a.get(s.sb).get(s.from);
					if (j > 0) {
						a.i32(j).op(Instruction.I32_ADD);
					}
					a.arrayGetU(BYTES);
				}
				a.i32(QUOTE).arrayNewFixed(BYTES, n + 2).set(s.piece);
				a.br("made");
			}
			a.end();
		}
		a.get(s.framed).arrayNewDefault(BYTES).set(s.piece);
		a.get(s.piece).i32(0).i32(QUOTE).arraySet(BYTES);
		a.get(s.piece).get(s.len).i32(1).op(Instruction.I32_ADD).i32(QUOTE).arraySet(BYTES);
		copyBytes(a, s.piece, s.one, s.sb, s.from, s.len);
		a.end();
		a.get(s.len).i32(-1).get(s.ascii).op(Instruction.SELECT).set(s.cc);
		a.get(s.out).get(s.k);
		WasmStringRuntimeBuilder.emitCountedRuntimeString(a.w, s.framed, s.piece, s.id, s.cc);
		a.arraySet(ARR);
		increment(a, s.k);
	}

	// --- reversed character list ------------------------------------------------

	// _rev_chars_to_string (list): the characters of the REVERSED proper list as one
	// fresh mutable string in forward order (.kb/map-family.md): the elements themselves
	// are the character vector's storage, stored from its end. Each is a TYPE_CHAR by the
	// caller's check, and outside EH mode, where that check is none, by the cast. No
	// UTF-8 is written here: a caller that needs the immutable string has _charvec_to_str
	// for it.
	private static byte[] buildReversedCharsToString() {
		Asm a = new Asm(1);
		int chars = a.local(Kind.ARR);
		int i = a.local(Kind.I32);
		a.get(0).call(WasmLispCompiler.FUNC_SEQ_LEN).unI31().tee(i).arrayNewDefault(ARR).set(chars);
		a.block("stored").loop("store");
		a.get(i).op(Instruction.I32_EQZ).brIf("stored");
		a.get(chars).get(i).i32(1).op(Instruction.I32_SUB).tee(i);
		a.get(0).refCast(CONS).structGet(CONS, 0).refCast(CHAR).arraySet(ARR);
		a.get(0).refCast(CONS).structGet(CONS, 1).set(0);
		a.br("store");
		a.end().end();
		a.get(chars).call(WasmLispCompiler.FUNC_BULK_BASE + CHARVEC_OF);
		return a.finish();
	}

	// --- join ------------------------------------------------------------------

	// _str_join (strings, separator): the strings of a general vector with the separator
	// between them, as one string: its bytes counted first, then each copied once. Nil
	// when the vector is not one with storage of its own, or an element or the separator
	// is no immutable string. The characters are counted when every operand's are.
	private static byte[] buildJoin(Flags flags) {
		Asm a = new Asm(2);
		int pb = a.local(Kind.BYTES);
		int xb = a.local(Kind.BYTES);
		int out = a.local(Kind.BYTES);
		int items = a.local(Kind.ARR);
		int x = a.local(Kind.EQ);
		int n = a.local(Kind.I32);
		int i = a.local(Kind.I32);
		int m = a.local(Kind.I32);
		int total = a.local(Kind.I32);
		int pos = a.local(Kind.I32);
		int len = a.local(Kind.I32);
		int chars = a.local(Kind.I32);
		int c = a.local(Kind.I32);
		int id = a.local(Kind.I32);
		int one = a.local(Kind.I32);
		a.block("fail");
		WasmEmitHelper.emitCharvecToStrLocal(a.w, 1, flags.charvecPossible());
		stringBytes(a, 1, pb, "fail");
		vectorStorage(a, 0, items, n, x, "fail");
		a.get(pb).arrayLen().i32(2).op(Instruction.I32_SUB).set(m);
		a.i32(1).set(one);
		a.i32(2).set(total);
		a.block("measured").loop("measure");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("measured");
		a.get(items).get(i).arrayGet(ARR).set(x);
		stringBytes(a, x, xb, "fail");
		a.get(total).get(xb).arrayLen().i32(2).op(Instruction.I32_SUB).op(Instruction.I32_ADD).set(total);
		// chars stays -1 from the first operand that was never counted
		a.get(x).refCast(STRING).structGet(STRING, CHAR_COUNT).tee(c);
		a.get(chars).op(Instruction.I32_OR).i32(0).op(Instruction.I32_LT_S);
		a.ifVoid().i32(-1).set(chars).elseArm().get(chars).get(c).op(Instruction.I32_ADD).set(chars).end();
		increment(a, i);
		a.br("measure");
		a.end().end();
		a.get(n).i32(1).op(Instruction.I32_GT_U).ifVoid();
		a.get(total).get(m).get(n).i32(1).op(Instruction.I32_SUB).op(Instruction.I32_MUL).op(Instruction.I32_ADD);
		a.set(total);
		a.get(1).refCast(STRING).structGet(STRING, CHAR_COUNT).tee(c);
		a.get(chars).op(Instruction.I32_OR).i32(0).op(Instruction.I32_LT_S);
		a.ifVoid().i32(-1).set(chars).elseArm();
		a.get(chars).get(c).get(n).i32(1).op(Instruction.I32_SUB).op(Instruction.I32_MUL).op(Instruction.I32_ADD);
		a.set(chars).end();
		a.end();
		a.get(total).arrayNewDefault(BYTES).set(out);
		a.get(out).i32(0).i32(QUOTE).arraySet(BYTES);
		a.get(out).get(total).i32(1).op(Instruction.I32_SUB).i32(QUOTE).arraySet(BYTES);
		a.i32(1).set(pos);
		a.i32(0).set(i);
		a.block("joined").loop("next");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("joined");
		a.get(i).ifVoid();
		copyBytes(a, out, pos, pb, one, m);
		a.get(pos).get(m).op(Instruction.I32_ADD).set(pos);
		a.end();
		a.get(items).get(i).arrayGet(ARR);
		WasmEmitHelper.emitStrBytesArray(a.w);
		a.tee(xb).arrayLen().i32(2).op(Instruction.I32_SUB).set(len);
		copyBytes(a, out, pos, xb, one, len);
		a.get(pos).get(len).op(Instruction.I32_ADD).set(pos);
		increment(a, i);
		a.br("next");
		a.end().end();
		WasmStringRuntimeBuilder.emitCountedRuntimeString(a.w, total, out, id, chars);
		a.ret();
		a.end();
		a.refNull();
		return a.finish();
	}

	// --- concatenation ---------------------------------------------------------

	// chars += count, staying -1 from the first count that is -1 (a string never
	// counted).
	private static void addCount(Asm a, int chars, int count) {
		a.get(count).get(chars).op(Instruction.I32_OR).i32(0).op(Instruction.I32_LT_S);
		a.ifVoid().i32(-1).set(chars).elseArm().get(chars).get(count).op(Instruction.I32_ADD).set(chars).end();
	}

	// q = |v|
	private static void magnitude(Asm a, int v, int q) {
		a.i32(0).get(v).op(Instruction.I32_SUB).get(v).get(v).i32(0).op(Instruction.I32_LT_S);
		a.op(Instruction.SELECT).set(q);
	}

	// _str_cat (a, b, c, d): the pieces, in order, as one immutable string. A piece is an
	// immutable string, whose content is copied; a fixnum, whose decimal text is written
	// straight where it goes; or nil, which is no piece (a site of fewer than four pads
	// with it). What a chain of %string-concat over %princ-piece leaves answers, with one
	// byte array and one string made where each link and each fixnum's text made a pair
	// (WasmStringConcatCompiler). The lengths are summed first, the characters with them
	// while every string has its count. Where pairs are joined (Flags.pairsJoined), a
	// string after the first that starts with a low surrogate may meet a high one there,
	// which is the character the two spell: such a call joins its pieces two by two
	// through _string_concat, which knows the seam, a fixnum written by a call of its own
	// first.
	private static byte[] buildCat(boolean pairsJoined) {
		Asm a = new Asm(4);
		int out = a.local(Kind.BYTES);
		int[] bytes = new int[4];
		int[] len = new int[4];
		for (int k = 0; k < 4; k++) {
			bytes[k] = a.local(Kind.BYTES);
		}
		for (int k = 0; k < 4; k++) {
			len[k] = a.local(Kind.I32);
		}
		int total = a.local(Kind.I32);
		int chars = a.local(Kind.I32);
		int pos = a.local(Kind.I32);
		int id = a.local(Kind.I32);
		int v = a.local(Kind.I32);
		int q = a.local(Kind.I32);
		int i = a.local(Kind.I32);
		int one = a.local(Kind.I32);
		int seam = pairsJoined ? a.local(Kind.I32) : -1;
		int joined = pairsJoined ? a.local(Kind.EQ) : -1;
		a.i32(1).set(one);
		a.i32(2).set(total);
		for (int k = 0; k < 4; k++) {
			a.get(k).isNull().op(Instruction.I32_EQZ).ifVoid();
			a.get(k).refTest(I31).ifVoid();
			// a digit for each power of ten in |v|, and the sign
			a.get(k).unI31().set(v);
			magnitude(a, v, q);
			a.get(v).i32(0).op(Instruction.I32_LT_S).i32(1).op(Instruction.I32_ADD).set(len[k]);
			a.block("counted").loop("count");
			a.get(q).i32(10).op(Instruction.I32_LT_U).brIf("counted");
			a.get(q).i32(10).op(Instruction.I32_DIV_U).set(q);
			increment(a, len[k]);
			a.br("count");
			a.end().end();
			addCount(a, chars, len[k]);
			a.elseArm();
			a.get(k);
			WasmEmitHelper.emitStrBytesArray(a.w);
			a.tee(bytes[k]).arrayLen().i32(2).op(Instruction.I32_SUB).set(len[k]);
			a.get(k).refCast(STRING).structGet(STRING, CHAR_COUNT).set(v);
			addCount(a, chars, v);
			if (k > 0 && pairsJoined) {
				// a low surrogate's ED B0..BF first (an ED leads three bytes, so they are
				// there)
				a.get(bytes[k]).i32(1).arrayGetU(BYTES).i32(0xED).op(Instruction.I32_EQ).ifVoid();
				a.get(bytes[k]).i32(2).arrayGetU(BYTES).i32(0xF0).op(Instruction.I32_AND);
				a.i32(0xB0).op(Instruction.I32_EQ).get(seam).op(Instruction.I32_OR).set(seam);
				a.end();
			}
			a.end();
			a.get(total).get(len[k]).op(Instruction.I32_ADD).set(total);
			a.end();
		}
		if (pairsJoined) {
			a.get(seam).ifVoid();
			catPiece(a, 0);
			a.set(joined);
			for (int k = 1; k < 4; k++) {
				a.get(k).isNull().op(Instruction.I32_EQZ).ifVoid();
				a.get(joined);
				catPiece(a, k);
				a.call(WasmLispCompiler.FUNC_STRING_CONCAT).set(joined);
				a.end();
			}
			a.get(joined).ret();
			a.end();
		}
		a.get(total).arrayNewDefault(BYTES).set(out);
		a.get(out).i32(0).i32(QUOTE).arraySet(BYTES);
		a.get(out).get(total).i32(1).op(Instruction.I32_SUB).i32(QUOTE).arraySet(BYTES);
		a.i32(1).set(pos);
		for (int k = 0; k < 4; k++) {
			a.get(k).isNull().op(Instruction.I32_EQZ).ifVoid();
			a.get(k).refTest(I31).ifVoid();
			// the digits from the last place back, then the sign
			a.get(k).unI31().set(v);
			magnitude(a, v, q);
			a.get(pos).get(len[k]).op(Instruction.I32_ADD).set(i);
			a.loop("digit");
			a.get(i).i32(1).op(Instruction.I32_SUB).set(i);
			a.get(out).get(i).get(q).i32(10).op(Instruction.I32_REM_U).i32('0').op(Instruction.I32_ADD);
			a.arraySet(BYTES);
			a.get(q).i32(10).op(Instruction.I32_DIV_U).tee(q).brIf("digit");
			a.end();
			a.get(v).i32(0).op(Instruction.I32_LT_S).ifVoid();
			a.get(out).get(pos).i32('-').arraySet(BYTES);
			a.end();
			a.elseArm();
			copyBytes(a, out, pos, bytes[k], one, len[k]);
			a.end();
			a.get(pos).get(len[k]).op(Instruction.I32_ADD).set(pos);
			a.end();
		}
		WasmStringRuntimeBuilder.emitCountedRuntimeString(a.w, total, out, id, chars);
		return a.finish();
	}

	// Pushes a piece of _str_cat as a string: a fixnum's text through a call of its own.
	private static void catPiece(Asm a, int piece) {
		a.get(piece).refTest(I31).ifEq();
		a.get(piece).refNull().refNull().refNull().call(WasmLispCompiler.FUNC_BULK_BASE + CAT);
		a.elseArm();
		a.get(piece).refCast(STRING);
		a.end();
	}

	// --- sort ------------------------------------------------------------------

	// _sort_keys (keys, elements, out, descending): the elements -- the keys themselves
	// when ELEMENTS is nil -- into the general vector OUT in the order of their keys,
	// ascending, or descending when DESCENDING is not nil, elements of equal keys in the
	// order they stood in. Answers OUT; nil, with OUT as it was, unless the keys are all
	// integers within 64 bits or all immutable strings and the three are vectors with
	// storage of their own, ELEMENTS and OUT as long as KEYS at least.
	//
	// A key is read once, into two i32 words that order as it does: an integer's 64 bits
	// with the sign bit flipped; of a string its first seven bytes and then its length,
	// which saturates at eight -- so two strings of equal words are equal, or both longer
	// than seven bytes. What is sorted is the keys' places: by a radix sort over the
	// words from the low byte up, a byte every key agrees on skipped -- N steps a byte
	// and no branch the keys decide, where a merge mispredicts every other one -- and
	// then each run of longer strings with equal words by a merge over their bytes
	// (_str_order), bottom up, a pair of runs already in order copied.
	private static byte[] buildSort() {
		Asm a = new Asm(4);
		int ks = a.local(Kind.ARR);
		int es = a.local(Kind.ARR);
		int os = a.local(Kind.ARR);
		int hi = a.local(Kind.INTS);
		int lo = a.local(Kind.INTS);
		int src = a.local(Kind.INTS);
		int dst = a.local(Kind.INTS);
		int swap = a.local(Kind.INTS);
		int word = a.local(Kind.INTS);
		int counts = a.local(Kind.INTS);
		int from = a.local(Kind.INTS);
		int to = a.local(Kind.INTS);
		int xb = a.local(Kind.BYTES);
		int x = a.local(Kind.EQ);
		int n = a.local(Kind.I32);
		int n2 = a.local(Kind.I32);
		int i = a.local(Kind.I32);
		int j = a.local(Kind.I32);
		int k = a.local(Kind.I32);
		int h = a.local(Kind.I32);
		int l = a.local(Kind.I32);
		int cl = a.local(Kind.I32);
		int strs = a.local(Kind.I32);
		int desc = a.local(Kind.I32);
		int orHi = a.local(Kind.I32);
		int andHi = a.local(Kind.I32);
		int orLo = a.local(Kind.I32);
		int andLo = a.local(Kind.I32);
		int digit = a.local(Kind.I32);
		int shift = a.local(Kind.I32);
		int flip = a.local(Kind.I32);
		int c = a.local(Kind.I32);
		int t = a.local(Kind.I32);
		int sum = a.local(Kind.I32);
		int width = a.local(Kind.I32);
		int left = a.local(Kind.I32);
		int mid = a.local(Kind.I32);
		int right = a.local(Kind.I32);
		int mi = a.local(Kind.I32);
		int mj = a.local(Kind.I32);
		int flipped = a.local(Kind.I32);
		int pa = a.local(Kind.I32);
		int pb = a.local(Kind.I32);
		int v = a.local(Kind.I64);
		a.block("fail");
		vectorStorage(a, 0, ks, n, x, "fail");
		a.get(1).isNull().ifVoid().get(ks).set(es).elseArm();
		vectorStorage(a, 1, es, n2, x, "fail");
		a.get(n2).get(n).op(Instruction.I32_LT_U).brIf("fail");
		a.end();
		vectorStorage(a, 2, os, n2, x, "fail");
		a.get(n2).get(n).op(Instruction.I32_LT_U).brIf("fail");
		a.get(3).isNull().op(Instruction.I32_EQZ).set(desc);
		a.get(n).op(Instruction.I32_EQZ).ifVoid().get(2).ret().end();
		a.get(n).arrayNewDefault(INTS).set(hi);
		a.get(n).arrayNewDefault(INTS).set(lo);
		a.get(n).arrayNewDefault(INTS).set(src);
		a.get(n).arrayNewDefault(INTS).set(dst);
		a.get(ks).i32(0).arrayGet(ARR).refTest(STRING).set(strs);
		a.i32(-1).set(andHi);
		a.i32(-1).set(andLo);
		// the keys' words, and each key's place
		a.block("read").loop("key");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("read");
		a.get(ks).get(i).arrayGet(ARR).set(x);
		a.get(strs).ifVoid();
		stringBytes(a, x, xb, "fail");
		a.get(xb).arrayLen().i32(2).op(Instruction.I32_SUB).set(cl);
		a.i32(0).set(h);
		a.i32(0).set(l);
		a.i32(0).set(j);
		a.block("packed").loop("pack");
		a.get(j).get(cl).op(Instruction.I32_GE_U).get(j).i32(PREFIX_BYTES).op(Instruction.I32_GE_U);
		a.op(Instruction.I32_OR).brIf("packed");
		// byte j of the content at bit 24 - 8 * (j mod 4) of its word
		a.get(xb).get(j).i32(1).op(Instruction.I32_ADD).arrayGetU(BYTES);
		a.i32(24).get(j).i32(3).op(Instruction.I32_AND).i32(3).op(Instruction.I32_SHL).op(Instruction.I32_SUB);
		a.op(Instruction.I32_SHL).set(k);
		a.get(j).i32(4).op(Instruction.I32_LT_U).ifVoid();
		a.get(h).get(k).op(Instruction.I32_OR).set(h);
		a.elseArm();
		a.get(l).get(k).op(Instruction.I32_OR).set(l);
		a.end();
		increment(a, j);
		a.br("pack");
		a.end().end();
		a.get(l).get(cl).i32(PREFIX_BYTES + 1).get(cl).i32(PREFIX_BYTES + 1).op(Instruction.I32_LT_U);
		a.op(Instruction.SELECT).op(Instruction.I32_OR).set(l);
		a.elseArm();
		a.get(x).refTest(I31).ifVoid();
		a.get(x).unI31().op(Instruction.I64_EXTEND_S_I32).set(v);
		a.elseArm();
		a.get(x).refTest(WasmLispCompiler.TYPE_BIGNUM).op(Instruction.I32_EQZ).brIf("fail");
		a.get(x).refCast(WasmLispCompiler.TYPE_BIGNUM).structGet(WasmLispCompiler.TYPE_BIGNUM, 0).set(v);
		a.end();
		a.get(v).i64(Long.MIN_VALUE).op(Instruction.I64_XOR).set(v);
		a.get(v).i64(32).op(Instruction.I64_SHR_U).op(Instruction.I32_WRAP_I64).set(h);
		a.get(v).op(Instruction.I32_WRAP_I64).set(l);
		a.end();
		a.get(hi).get(i).get(h).arraySet(INTS);
		a.get(lo).get(i).get(l).arraySet(INTS);
		a.get(src).get(i).get(i).arraySet(INTS);
		a.get(orHi).get(h).op(Instruction.I32_OR).set(orHi);
		a.get(andHi).get(h).op(Instruction.I32_AND).set(andHi);
		a.get(orLo).get(l).op(Instruction.I32_OR).set(orLo);
		a.get(andLo).get(l).op(Instruction.I32_AND).set(andLo);
		increment(a, i);
		a.br("key");
		a.end().end();
		// the radix passes: the bits the keys differ in are or ^ and
		a.get(orHi).get(andHi).op(Instruction.I32_XOR).set(orHi);
		a.get(orLo).get(andLo).op(Instruction.I32_XOR).set(orLo);
		a.i32(0).i32(255).get(desc).op(Instruction.I32_EQZ).op(Instruction.SELECT).set(flip);
		a.block("ordered").loop("byte");
		a.get(digit).i32(8).op(Instruction.I32_GE_U).brIf("ordered");
		a.get(digit).i32(3).op(Instruction.I32_AND).i32(3).op(Instruction.I32_SHL).set(shift);
		a.get(digit).i32(4).op(Instruction.I32_LT_U).ifVoid();
		a.get(lo).set(word);
		a.get(orLo).set(c);
		a.elseArm();
		a.get(hi).set(word);
		a.get(orHi).set(c);
		a.end();
		increment(a, digit);
		a.get(c).get(shift).op(Instruction.I32_SHR_U).i32(255).op(Instruction.I32_AND).op(Instruction.I32_EQZ);
		a.brIf("byte");
		// how many keys have each value of the byte
		a.i32(256).arrayNewDefault(INTS).set(counts);
		a.i32(0).set(i);
		a.block("counted").loop("count");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("counted");
		a.get(counts);
		radixByte(a, word, i, shift, flip);
		a.tee(c);
		a.get(counts).get(c).arrayGet(INTS).i32(1).op(Instruction.I32_ADD).arraySet(INTS);
		increment(a, i);
		a.br("count");
		a.end().end();
		// where the first key of each value goes
		a.i32(0).set(i);
		a.i32(0).set(sum);
		a.block("placed").loop("place");
		a.get(i).i32(256).op(Instruction.I32_GE_U).brIf("placed");
		a.get(counts).get(i).arrayGet(INTS).set(t);
		a.get(counts).get(i).get(sum).arraySet(INTS);
		a.get(sum).get(t).op(Instruction.I32_ADD).set(sum);
		increment(a, i);
		a.br("place");
		a.end().end();
		a.i32(0).set(i);
		a.block("moved").loop("move");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("moved");
		a.get(src).get(i).arrayGet(INTS).set(k);
		radixByte(a, word, k, shift, flip);
		a.set(c);
		a.get(dst).get(counts).get(c).arrayGet(INTS).tee(t).get(k).arraySet(INTS);
		a.get(counts).get(c).get(t).i32(1).op(Instruction.I32_ADD).arraySet(INTS);
		increment(a, i);
		a.br("move");
		a.end().end();
		a.get(src).set(swap);
		a.get(dst).set(src);
		a.get(swap).set(dst);
		a.br("byte");
		a.end().end();
		// each run of strings past the prefix with equal words, by their bytes
		a.get(strs).ifVoid();
		a.i32(0).set(i);
		a.block("settled").loop("run");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("settled");
		a.get(i).i32(1).op(Instruction.I32_ADD).set(j);
		a.get(lo).get(src).get(i).arrayGet(INTS).tee(k).arrayGet(INTS).tee(l);
		a.i32(255).op(Instruction.I32_AND).i32(PREFIX_BYTES + 1).op(Instruction.I32_EQ).ifVoid();
		a.get(hi).get(k).arrayGet(INTS).set(h);
		a.block("ended").loop("same");
		a.get(j).get(n).op(Instruction.I32_GE_U).brIf("ended");
		a.get(hi).get(src).get(j).arrayGet(INTS).tee(k).arrayGet(INTS).get(h).op(Instruction.I32_NE).brIf("ended");
		a.get(lo).get(k).arrayGet(INTS).get(l).op(Instruction.I32_NE).brIf("ended");
		increment(a, j);
		a.br("same");
		a.end().end();
		a.get(j).get(i).op(Instruction.I32_SUB).i32(1).op(Instruction.I32_GT_U).ifVoid();
		// the places i short of j: runs of width merged from `from` into `to`, which
		// then change roles
		a.get(src).set(from);
		a.get(dst).set(to);
		a.i32(0).set(flipped);
		a.i32(1).set(width);
		a.block("sorted").loop("pass");
		a.get(width).get(j).get(i).op(Instruction.I32_SUB).op(Instruction.I32_GE_U).brIf("sorted");
		a.get(i).set(left);
		a.block("merged").loop("runs");
		a.get(left).get(j).op(Instruction.I32_GE_U).brIf("merged");
		minOfSumAnd(a, left, width, j, mid);
		minOfSumAnd(a, mid, width, j, right);
		a.get(left).set(mi);
		a.get(mid).set(mj);
		a.get(left).set(k);
		a.get(mid).get(right).op(Instruction.I32_LT_U).ifVoid();
		a.get(from).get(mid).i32(1).op(Instruction.I32_SUB).arrayGet(INTS).set(pa);
		a.get(from).get(mid).arrayGet(INTS).set(pb);
		takesRight(a, ks, pa, pb, desc);
		a.ifVoid();
		a.block("done").loop("merge");
		a.get(mi).get(mid).op(Instruction.I32_GE_U).get(mj).get(right).op(Instruction.I32_GE_U);
		a.op(Instruction.I32_OR).brIf("done");
		a.get(from).get(mi).arrayGet(INTS).set(pa);
		a.get(from).get(mj).arrayGet(INTS).set(pb);
		takesRight(a, ks, pa, pb, desc);
		a.ifVoid();
		a.get(to).get(k).get(pb).arraySet(INTS);
		increment(a, mj);
		a.elseArm();
		a.get(to).get(k).get(pa).arraySet(INTS);
		increment(a, mi);
		a.end();
		increment(a, k);
		a.br("merge");
		a.end().end();
		a.end();
		a.end();
		// what is left of either run
		a.get(to).get(k).get(from).get(mi).get(mid).get(mi).op(Instruction.I32_SUB).arrayCopy(INTS, INTS);
		a.get(to).get(k).get(mid).get(mi).op(Instruction.I32_SUB).op(Instruction.I32_ADD);
		a.get(from).get(mj).get(right).get(mj).op(Instruction.I32_SUB).arrayCopy(INTS, INTS);
		a.get(right).set(left);
		a.br("runs");
		a.end().end();
		a.get(from).set(swap);
		a.get(to).set(from);
		a.get(swap).set(to);
		a.get(flipped).i32(1).op(Instruction.I32_XOR).set(flipped);
		a.get(width).i32(1).op(Instruction.I32_SHL).set(width);
		a.br("pass");
		a.end().end();
		a.get(flipped).ifVoid();
		a.get(src).get(i).get(from).get(i).get(j).get(i).op(Instruction.I32_SUB).arrayCopy(INTS, INTS);
		a.end();
		a.end();
		a.end();
		a.get(j).set(i);
		a.br("run");
		a.end().end();
		a.end();
		a.i32(0).set(i);
		a.block("written").loop("write");
		a.get(i).get(n).op(Instruction.I32_GE_U).brIf("written");
		a.get(os).get(i).get(es).get(src).get(i).arrayGet(INTS).arrayGet(ARR).arraySet(ARR);
		increment(a, i);
		a.br("write");
		a.end().end();
		a.get(2).ret();
		a.end();
		a.refNull();
		return a.finish();
	}

	// into = min(from + width, n)
	private static void minOfSumAnd(Asm a, int from, int width, int n, int into) {
		a.get(from).get(width).op(Instruction.I32_ADD).tee(into).get(n);
		a.get(into).get(n).op(Instruction.I32_LT_U).op(Instruction.SELECT).set(into);
	}

	// Pushes the byte `shift` bits up the word at a place, complemented when flip is 255.
	private static void radixByte(Asm a, int word, int place, int shift, int flip) {
		a.get(word).get(place).arrayGet(INTS).get(shift).op(Instruction.I32_SHR_U);
		a.i32(255).op(Instruction.I32_AND).get(flip).op(Instruction.I32_XOR);
	}

	// Pushes whether the string key at the place pb, of the right run, goes ahead of the
	// one at pa, of the left run: strictly less ascending, strictly greater descending,
	// so equal keys leave the left one first.
	private static void takesRight(Asm a, int ks, int pa, int pb, int desc) {
		a.get(ks).get(pa).get(pb).get(desc).op(Instruction.SELECT).arrayGet(ARR);
		a.get(ks).get(pb).get(pa).get(desc).op(Instruction.SELECT).arrayGet(ARR);
		a.call(WasmLispCompiler.FUNC_STR_ORDER).unI31().i32(0).op(Instruction.I32_LT_S);
	}

}
