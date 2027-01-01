package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.EmittedReaderInitforms;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReadFailure;
import am.ik.rontolisp.macro.BakedSymbolAccess;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Builds the WASM bytecode for the runtime Lisp reader used by the {@code read} and
 * {@code load} built-ins. The generated module is standalone, so a combined lexer/parser
 * is emitted directly into it (mirroring {@link WasmEvalRuntimeBuilder}).
 *
 * <p>
 * The reader walks UTF-8 bytes in linear memory between a cursor
 * ({@code READ_CURSOR_ADDR}) and an end offset ({@code READ_END_ADDR}), producing values
 * in the shared runtime representation: {@code ref.null eq} for nil, an i31ref for
 * integers, a {@code TYPE_STRING} struct {@code {offset,length}} for symbols (including
 * {@code t}, an ordinary interned symbol {@code T}) and string literals, and a
 * {@code TYPE_CONS} struct for cons cells. The token bytes are upcased in place before
 * interning (uppercase-canonical: the reader upcases every unescaped symbol character
 * like CL's {@code :upcase} readtable case, with no fold back to a lowercase form).
 * Symbols are interned via {@code _intern} so their string-table offset matches what the
 * eval runtime compares against.
 *
 * <p>
 * Integers are signed 31-bit (no big integers). Decimal floats (optional leading
 * {@code -}, digits and one {@code .}) parse to a {@code TYPE_FLOAT} struct; there is no
 * exponent support, matching the documented compiled-eval limitations.
 */
final class WasmReadRuntimeBuilder {

	private static final int CURSOR = WasmLispCompiler.READ_CURSOR_ADDR;

	private static final int END_ADDR = WasmLispCompiler.READ_END_ADDR;

	private static final int HEAP = WasmLispCompiler.HEAP_PTR_ADDR;

	private static final int QUOTE_LEN = 5; // "quote"

	private static final int FUNCTION_LEN = 8; // "function"

	/** What {@code _load} asks its file for at a time. */
	private static final int LOAD_BLOCK_BYTES = 4096;

	private WasmReadRuntimeBuilder() {
	}

	/** A static message's (offset, length) in the interned string data. */
	record Msg(int off, int len) {
	}

	/**
	 * Everything the reader bodies need beyond the function indices: the canonical symbol
	 * offsets, the error mode (EH mode throws a catchable {@code $lisp-cond} with a
	 * static message; otherwise every reader error is an {@code unreachable} trap, the
	 * runtime-helper convention), the {@code --simd} packed-array layout switch, the
	 * instance type (or -1 when instances cannot exist) and the shape of its layout
	 * records, whether the objects it builds carry the identity-hash slot, and the baked
	 * blobs: the character-name table and the {@code #S} struct directory.
	 */
	record ReadCtx(int nilOffset, int emptyNameOffset, int quoteOffset, int functionOffset, boolean ehMode,
			boolean simd, int instanceTypeIndex, WasmInstanceLayouts.Format layoutFormat, IdentitySlots identityHash,
			int structDirBase, int structDirCount, int charNamesBase, int charNamesCount, int aokBase,
			int pathnameLayoutAddr, Msg msgCharName, Msg msgRadix, Msg msgArgument, Msg msgRagged, Msg msgNested,
			Msg msgProper, Msg msgPackedNum, Msg msgReadEval, Msg msgFeature, Msg msgLabels, Msg msgStructType,
			Msg msgStructClassHint, Msg msgStructName, Msg msgStructEmpty, Msg msgStructOdd, Msg msgStructNoSlot,
			Msg msgStructInit, Msg msgDivZero, Msg msgPathname, Msg msgBits, Msg msgDots, Msg msgComma,
			Msg msgBackquote, Msg msgUninternedMarker, ReadBaseVar readBase, int readHome, ReExportTable reExports,
			boolean clUserPristine, boolean ownSpelling, boolean featureGuards, boolean readEval, boolean templates,
			boolean builds, boolean readtables, boolean complexReads, Msg msgComplex, Msg msgSharp, Msg msgInvalidChar,
			boolean barredSlots) {
	}

	/**
	 * Where the module holds {@code *read-base*}.
	 *
	 * @param global its module global, or -1 when the program does not name the variable
	 * (the reader then reads base 10 and has no code for any other)
	 * @param taskGlobal the {@code --reentrant} task record's global when the variable
	 * has a per-task slot ({@code WasmDynVars}), else -1
	 * @param taskSlot that slot
	 */
	record ReadBaseVar(int global, int taskGlobal, int taskSlot) {
	}

	/**
	 * The frontend lexer's named characters, reader spelling to code point. Matching is
	 * case-insensitive at run time; the printer emits the capitalized spellings
	 * (Space...), which are all here, so print -> read round-trips.
	 */
	private static final Object[][] CHAR_NAMES = { { "space", 32 }, { "newline", 10 }, { "linefeed", 10 }, { "lf", 10 },
			{ "tab", 9 }, { "return", 13 }, { "cr", 13 }, { "page", 12 }, { "backspace", 8 }, { "vt", 11 },
			{ "vertical-tab", 11 }, { "bell", 7 }, { "bel", 7 }, { "nul", 0 }, { "null", 0 }, { "rubout", 127 },
			{ "delete", 127 }, { "del", 127 }, { "escape", 27 }, { "altmode", 27 }, { "esc", 27 } };

	/**
	 * Interns every blob and message the reader bodies reference and returns the bundle.
	 * Must run BEFORE the string table is snapshotted (like the intern blob and the
	 * case-fold tables).
	 * @param st the open string table
	 * @param nilOffset canonical NIL offset
	 * @param quoteOffset canonical QUOTE offset
	 * @param functionOffset canonical FUNCTION offset
	 * @param ehMode whether reader errors throw on the {@code $lisp-cond} tag
	 * @param simd whether packed float arrays use the {@code TYPE_VBLOCK} layout
	 * @param instanceTypeIndex {@code TYPE_INSTANCE}'s index, or -1 when instances off
	 * @param registry the layout registry (for the {@code #S} directory)
	 * @param layoutAddresses baked layout record addresses by tag
	 * @param layoutFormat the shape of those records
	 * @param readHome the module function index of {@code %read-home}, which a symbol
	 * token asks where the program can read under a package other than the pristine
	 * {@code cl-user} ({@code LispMacroExpander.injectReadHome}), or -1
	 * @param reExports the symbols a package passes on from another that a token names by
	 * that package ({@code BakedSymbolAccess.reExports})
	 * @param clUserPristine whether {@code cl-user} is the pristine one, so that its
	 * qualifier names a symbol spelled bare and nothing of another package
	 * @param ownSpelling whether a symbol token is interned by {@code _intern_sym}, which
	 * answers a name for its other number of colons too, as {@code %read-home} does
	 * itself
	 * @param featureGuards whether a {@code #+}/{@code #-} guard is recorded
	 * ({@link ReadFailure#FEATURE_GUARD}) for the call site to hand to the prelude
	 * scanner rather than refused: the program defines {@code %read-guarded}
	 * @param readEval whether a {@code #.} is recorded the same way: the program defines
	 * the evaluator {@code %rd-evaluate} too
	 * @param templates whether a backquote is: the program may read a template
	 * ({@code LispNames.RD_TEMPLATE})
	 * @param builds whether a {@code #nA} and a {@code #P} are: the program may read one
	 * in front of any object ({@code LispNames.RD_BUILD})
	 * @param readtables whether the program reads with a readtable it can change: it
	 * defines the reader {@code %rtr-read}
	 * @param complexReads whether {@code #C(re im)} reads as a complex: the program is
	 * complex-capable ({@code ComplexCapability}); elsewhere it signals
	 * @return the reader context
	 */
	static ReadCtx buildReadCtx(WasmLispCompiler.StringTable st, int nilOffset, int emptyNameOffset, int quoteOffset,
			int functionOffset, boolean ehMode, boolean simd, int instanceTypeIndex, IdentitySlots identityHash,
			ClosRegistry registry, Map<String, Integer> layoutAddresses, WasmInstanceLayouts.Format layoutFormat,
			ReadBaseVar readBase, int readHome, List<BakedSymbolAccess.ReExport> reExports, boolean clUserPristine,
			boolean ownSpelling, boolean featureGuards, boolean readEval, boolean templates, boolean builds,
			boolean readtables, boolean complexReads) {
		// character-name table: {nameOff, nameLen, code} triples
		int[][] nameRefs = new int[CHAR_NAMES.length][3];
		for (int i = 0; i < CHAR_NAMES.length; i++) {
			String name = (String) CHAR_NAMES[i][0];
			nameRefs[i][0] = st.addString(name).offset();
			nameRefs[i][1] = name.length();
			nameRefs[i][2] = (Integer) CHAR_NAMES[i][1];
		}
		ByteArrayOutputStream names = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		for (int[] ref : nameRefs) {
			writeI32(names, ref[0]);
			writeI32(names, ref[1]);
			writeI32(names, ref[2]);
		}
		int charNamesBase = st.appendBlob(names.toByteArray());
		// #S struct directory (instances on only): count, then 28-byte entries
		// {layoutAddr, pkgOff, pkgLen, memberOff, memberLen, kind, initsRel}, then the
		// per-struct initform tables {initOff, initLen} (initLen: -1 = signal, 0 = nil,
		// >0 = re-readable constant text at initOff). initsRel is relative to the
		// directory base.
		int structDirBase = 0;
		int structDirCount = 0;
		if (instanceTypeIndex >= 0) {
			// The PATHNAME layout is not a #S-readable type (its literal syntax is #P,
			// which resolves through the fixed layout address, never through this
			// directory), and its %PATHNAME tag carries neither name prefix. A layout the
			// bake left out has no instance in the module, so no entry either: the
			// registry can hold one the program never constructs (class-name's
			// (typep x 'class) seeds the metaobject classes). Nor is a bare one
			// #S-readable
			// (LispLayout.bare).
			List<LispLayout> layouts = new ArrayList<>();
			for (LispLayout layout : registry.layouts().values()) {
				if (layout.kind() != LispLayout.Kind.PATHNAME && !layout.bare()
						&& layoutAddresses.containsKey(layout.tag())) {
					layouts.add(layout);
				}
			}
			structDirCount = layouts.size();
			int headerSize = 4 + 28 * layouts.size();
			List<int[]> entries = new ArrayList<>();
			ByteArrayOutputStream inits = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			for (LispLayout layout : layouts) {
				boolean isStruct = layout.kind() == LispLayout.Kind.STRUCT;
				String prefix = isStruct ? LispLayout.STRUCT_TAG_PREFIX : LispLayout.CLASS_TAG_PREFIX;
				String registered = layout.tag().substring(prefix.length());
				PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(registered);
				String pkg = qn == null ? "" : qn.pkg();
				String member = qn == null ? registered : qn.member();
				int pkgOff = pkg.isEmpty() ? 0 : st.addString(pkg).offset();
				int memberOff = st.addString(member).offset();
				Integer layoutAddr = layoutAddresses.get(layout.tag());
				if (layoutAddr == null) {
					throw new IllegalStateException("Layout not baked for the reader directory: " + layout.tag());
				}
				st.pinLayoutRecord(layoutAddr);
				int initsRel = 0;
				if (isStruct) {
					initsRel = headerSize + inits.size();
					@Nullable String[] texts = EmittedReaderInitforms.initTexts(layout, true, readHome >= 0);
					for (@Nullable
					String text : texts) {
						if (text == null) {
							writeI32(inits, 0);
							writeI32(inits, 0);
						}
						else if (text.charAt(0) == EmittedReaderInitforms.SIGNAL_MARKER) {
							writeI32(inits, 0);
							writeI32(inits, -1);
						}
						else {
							byte[] textBytes = text.getBytes(StandardCharsets.UTF_8);
							writeI32(inits, st.addString(text).offset());
							writeI32(inits, textBytes.length);
						}
					}
				}
				entries.add(new int[] { layoutAddr, pkgOff, utf8Len(pkg), memberOff, utf8Len(member), isStruct ? 0 : 1,
						initsRel });
			}
			ByteArrayOutputStream dir = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			writeI32(dir, structDirCount);
			for (int[] entry : entries) {
				for (int v : entry) {
					writeI32(dir, v);
				}
			}
			dir.writeBytes(inits.toByteArray());
			structDirBase = st.appendBlob(dir.toByteArray());
		}
		Integer pathnameAddr = layoutAddresses.get(LispLayout.PATHNAME_TAG);
		// The :allow-other-keys marker the #S pair loop compares base names against
		// (exact bytes: symbols arrive upcased through _rd_token).
		int aokBase = st.addString("ALLOW-OTHER-KEYS").offset();
		return new ReadCtx(nilOffset, emptyNameOffset, quoteOffset, functionOffset, ehMode, simd, instanceTypeIndex,
				layoutFormat, identityHash, structDirBase, structDirCount, charNamesBase, CHAR_NAMES.length, aokBase,
				instanceTypeIndex >= 0 && pathnameAddr != null ? pathnameAddr : -1,
				msg(st, "Unknown character name after #\\"), msg(st, "Invalid digits after #x/#o/#b/#R"),
				msg(st, "Invalid # argument"), msg(st, "ragged array contents"),
				msg(st, "expected a nested list in array contents"), msg(st, "array contents must be proper lists"),
				msg(st, "packed float array: expected a number"), msg(st, "#. read-time evaluation is not supported"),
				msg(st, ReadFailure.FEATURE_GUARD_MESSAGE),
				msg(st, "reader labels (#N=/#N#) are not supported by the compiled runtime reader"),
				msg(st, "#S: not a defined structure type"),
				msg(st, "#S: the name names a class; #S reads defstruct types only"),
				msg(st, "#S: expected a structure type name"), msg(st, "#S(): a structure literal needs a type name"),
				msg(st, "#S: odd number of slot name/value items in a structure literal"),
				msg(st, "#S: no slot with that name"),
				msg(st, "#S: an omitted slot's initform is not readable at run time"),
				msg(st, "Division by zero in ratio literal"),
				msg(st, "#P pathname literals need the instance runtime, which this artifact was compiled without"),
				msg(st, "Invalid bit-vector literal"), msg(st, "Dot context error"),
				msg(st, "Comma not inside a backquote"), msg(st, ReadFailure.BACKQUOTE_MESSAGE),
				msg(st, "Package marker in uninterned symbol"), readBase, readHome, reExportTable(st, reExports),
				clUserPristine, ownSpelling, featureGuards, readEval, templates, builds, readtables, complexReads,
				msg(st, complexReads ? ReadFailure.COMPLEX_PARTS_MESSAGE : ReadFailure.COMPLEX_RUNTIME_MESSAGE),
				msg(st, "Invalid # syntax"), msg(st, "Invalid constituent character"), registry.hasBarredSlot());
	}

	private static Msg msg(WasmLispCompiler.StringTable st, String text) {
		// The runtime string representation is quote-framed, so an EH-mode throw builds
		// the message through _str_build over framed bytes (like a compiled %error's
		// string literal argument).
		String framed = "\"" + text + "\"";
		return new Msg(st.addString(framed).offset(), framed.getBytes(StandardCharsets.UTF_8).length);
	}

	private static int utf8Len(String s) {
		return s.getBytes(StandardCharsets.UTF_8).length;
	}

	private static void writeI32(ByteArrayOutputStream out, int v) {
		out.write(v & 0xFF);
		out.write((v >>> 8) & 0xFF);
		out.write((v >>> 16) & 0xFF);
		out.write((v >>> 24) & 0xFF);
	}

	// === low-level emit helpers ===

	private static void getLocal(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void setLocal(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void structNew(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(type);
	}

	private static void structGet(WasmWriter w, int type, int field) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	private static void refCast(WasmWriter w, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(typeIndex);
	}

	private static void emitNull(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
	}

	private static void i31New(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	private static void loadMem32(WasmWriter w, int addr) {
		i32(w, addr);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

	/** Loads the byte at the current cursor onto the stack. */
	private static void curByte(WasmWriter w) {
		loadMem32(w, CURSOR);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
	}

	/** Emits {@code cursor += 1}. */
	private static void advanceCursor(WasmWriter w) {
		i32(w, CURSOR);
		loadMem32(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
	}

	private static void block(WasmWriter w) {
		w.write(Instruction.BLOCK, 0x40);
	}

	private static void loop(WasmWriter w) {
		w.write(Instruction.LOOP, 0x40);
	}

	private static void ifVoid(WasmWriter w) {
		w.write(Instruction.IF, 0x40);
	}

	private static void end(WasmWriter w) {
		w.write(Instruction.END);
	}

	private static void br(WasmWriter w, int depth) {
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(depth);
	}

	private static void brIf(WasmWriter w, int depth) {
		w.write(Instruction.BR_IF);
		w.writeUnsignedLeb128(depth);
	}

	private static void call(WasmWriter w, int func) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(func);
	}

	private static void refTest(WasmWriter w, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(typeIndex);
	}

	private static void arrayGet(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(type);
	}

	private static void arraySet(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(type);
	}

	private static void arrayNew(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(type);
	}

	private static void arrayLen(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
	}

	/** Stores the i32 pushed by {@code pushValue} into linear memory at {@code addr}. */
	private static void storeMem32(WasmWriter w, int addr, Runnable pushValue) {
		i32(w, addr);
		pushValue.run();
		w.write(Instruction.I32_STORE, 0x02, 0x00);
	}

	/**
	 * Emits a reader error: in EH mode a catchable {@code throw $lisp-cond (nil .
	 * message)} with the baked static message (WASM cannot interpolate, so unlike the
	 * JVM's messages these carry no names); otherwise the runtime-helper convention, a
	 * bare {@code unreachable} trap. Both are stack-polymorphic terminators, so this can
	 * be emitted in any stack context.
	 */
	private static void emitErr(WasmWriter w, ReadCtx ctx, Msg msg) {
		if (!ctx.ehMode()) {
			w.write(Instruction.UNREACHABLE);
			return;
		}
		emitNull(w);
		i32(w, msg.off());
		i32(w, msg.len());
		WasmEmitHelper.emitStrBuildCall(w);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		w.write(Instruction.THROW);
		w.writeUnsignedLeb128(WasmLispCompiler.TAG_LISP_COND);
	}

	/**
	 * Emits {@code fail |= 1} on the {@code READ_FAIL_ADDR} cell: the text ran out where
	 * a datum (or the rest of one) was due. An OR, so a stray {@code )} recorded first
	 * stays visible. The readers never trap for it: a {@code read-from-string} call reads
	 * the cell after the parse ({@code %read-failure}) and signals the typed condition.
	 */
	private static void emitMarkEof(WasmWriter w) {
		storeMem32(w, WasmLispCompiler.READ_FAIL_ADDR, () -> {
			loadMem32(w, WasmLispCompiler.READ_FAIL_ADDR);
			i32(w, 1);
			w.write(Instruction.I32_OR);
		});
	}

	/**
	 * Emits the record of an error ({@link ReadFailure}): the {@code READ_FAIL_ADDR} cell
	 * takes {@code failure} and the cursor moves to the end of the text, so every
	 * enclosing reader unwinds through its end-of-input path.
	 */
	private static void emitRecordError(WasmWriter w, int failure) {
		storeMem32(w, WasmLispCompiler.READ_FAIL_ADDR, () -> i32(w, failure));
		storeMem32(w, CURSOR, () -> loadMem32(w, END_ADDR));
	}

	/**
	 * {@link #emitMarkEof}, then {@code return nil} from a reader function answering a
	 * value: stack-polymorphic, like {@link #emitErr}.
	 */
	private static void emitEofReturn(WasmWriter w) {
		emitMarkEof(w);
		emitNull(w);
		w.write(Instruction.RETURN);
	}

	/** Pushes the byte at {@code cursor + offset} (caller guarantees bounds). */
	private static void byteAtCursorPlus(WasmWriter w, int offset) {
		loadMem32(w, CURSOR);
		i32(w, offset);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
	}

	/** Pushes {@code cursor + offset < end} as i32. */
	private static void cursorPlusLtEnd(WasmWriter w, int offset) {
		loadMem32(w, CURSOR);
		i32(w, offset);
		w.write(Instruction.I32_ADD);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_LT_S);
	}

	/**
	 * Emits an inline whitespace/comment skipper advancing the cursor: whitespace,
	 * {@code ;} line comments and (nesting) {@code #| ... |#} block comments, mirroring
	 * the frontend lexer. Uses no locals (the nesting depth counts through the
	 * {@code RD_DEPTH_ADDR} cell) so it can be inlined into multiple functions.
	 */
	private static void emitSkipWs(WasmWriter w, ReadCtx ctx) {
		block(w);
		loop(w);
		// if cursor >= end: break
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		// if 9 <= byte <= 32 (whitespace): advance, continue. Below Tab is no whitespace:
		// Backspace is an invalid constituent the token path refuses.
		curByte(w);
		i32(w, 9);
		w.write(Instruction.I32_SUB);
		i32(w, 23);
		w.write(Instruction.I32_LE_U);
		ifVoid(w);
		advanceCursor(w);
		br(w, 1); // continue loop
		end(w);
		// if byte == ';' : skip to end of line
		curByte(w);
		i32(w, ';');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		block(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		curByte(w);
		i32(w, '\n');
		w.write(Instruction.I32_EQ);
		brIf(w, 1);
		advanceCursor(w);
		br(w, 0);
		end(w); // inner loop
		end(w); // inner block
		br(w, 1); // continue outer loop
		end(w);
		// if "#|": nesting block comment
		curByte(w);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		cursorPlusLtEnd(w, 1);
		w.write(Instruction.I32_AND);
		byteAtCursorPlus(w, 1);
		i32(w, '|');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		advanceCursor(w); // consume '#'
		advanceCursor(w); // consume '|'
		storeMem32(w, WasmLispCompiler.RD_DEPTH_ADDR, () -> i32(w, 1));
		loop(w); // comment loop: depths here 0=this loop, 1=the if, 2=outer loop
		// input exhausted inside the comment: unterminated -- the end-of-file record
		// replaces the depth in the shared cell, and the skip ends at the end of input
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		storeMem32(w, WasmLispCompiler.READ_FAIL_ADDR, () -> i32(w, 1));
		br(w, 4); // break the outer block
		end(w);
		// "|#" -> depth--, back to whitespace skipping at 0
		curByte(w);
		i32(w, '|');
		w.write(Instruction.I32_EQ);
		cursorPlusLtEnd(w, 1);
		w.write(Instruction.I32_AND);
		byteAtCursorPlus(w, 1);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		storeMem32(w, WasmLispCompiler.RD_DEPTH_ADDR, () -> {
			loadMem32(w, WasmLispCompiler.RD_DEPTH_ADDR);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
		});
		loadMem32(w, WasmLispCompiler.RD_DEPTH_ADDR);
		w.write(Instruction.I32_EQZ);
		brIf(w, 3); // depth 0: continue the outer whitespace loop
		br(w, 1); // continue the comment loop
		end(w);
		// "#|" -> depth++
		curByte(w);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		cursorPlusLtEnd(w, 1);
		w.write(Instruction.I32_AND);
		byteAtCursorPlus(w, 1);
		i32(w, '|');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		storeMem32(w, WasmLispCompiler.RD_DEPTH_ADDR, () -> {
			loadMem32(w, WasmLispCompiler.RD_DEPTH_ADDR);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
		});
		br(w, 1); // continue the comment loop
		end(w);
		advanceCursor(w);
		br(w, 0); // continue the comment loop
		end(w); // comment loop
		end(w); // if "#|"
		// neither whitespace nor comment: stop
		br(w, 1); // break outer block
		end(w); // loop
		end(w); // block
	}

	// === stubs (emitted when the program uses neither read nor load) ===

	/** {@code _intern} stub: {@code (i32, i32) -> i32}, returns its offset argument. */
	static byte[] buildInternStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		getLocal(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	static byte[] buildReadExprStub() {
		return refNullStub();
	}

	static byte[] buildReadListStub() {
		return refNullStub();
	}

	static byte[] buildReadStrStub() {
		return refNullStub();
	}

	static byte[] buildLoadStub() {
		return refNullStub();
	}

	private static byte[] refNullStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		emitNull(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// === _intern(off, len) -> canonical offset ===

	/**
	 * The least slot count of the runtime intern hash table: what half the historical
	 * {@code RT_INTERN_REGION_SIZE} reservation holds.
	 */
	private static final int INTERN_TABLE_MIN_SLOTS = 512;

	/**
	 * The byte of the compile-time intern table ahead of a string that is the last bytes
	 * of the one before it, whose count follows in a byte
	 * ({@code StringTable.internTable}). A byte under it is a string of that many bytes
	 * from where the one before it ended.
	 */
	static final int INTERN_TAIL = 254;

	/**
	 * The byte of the compile-time intern table ahead of a string named by its address
	 * and its length, a word each.
	 */
	static final int INTERN_PLACED = 255;

	/**
	 * The bytes at the end of a string its hash reads. Of a Spring Boot program's 19,056
	 * names the first empty slot is 1.22 slots away, as by a hash of every byte (1.21);
	 * by the first 32 bytes, which the names of one package share, 3.10.
	 */
	private static final int INTERN_HASHED_BYTES = 32;

	/**
	 * The initial slot count of the runtime intern hash table for a compile-time table of
	 * {@code internCount} rows: the least power of two, at least
	 * {@link #INTERN_TABLE_MIN_SLOTS}, above twice the rows -- a load under one half.
	 * {@code _intern} recomputes the same rule from the row count at run time, so the two
	 * must agree.
	 * @param internCount the compile-time intern table's row count
	 * @return the slot count
	 */
	static int internTableSlots(int internCount) {
		return Math.max(INTERN_TABLE_MIN_SLOTS, Integer.highestOneBit(2 * internCount) << 1);
	}

	/**
	 * Returns the canonical offset for the token at {@code (off, len)} through an
	 * open-addressing hash table keyed by the token bytes (linear probing, load under one
	 * half). The table's address is the {@code RT_INTERN_BASE_ADDR} cell and its slots
	 * are {@code (offset, length)} pairs, a zero offset marking an empty slot. The
	 * {@code RT_INTERN_COUNT_ADDR} cell is 0 until the first call and one more than the
	 * symbols added at run time after it; the slot count follows from it and the
	 * compile-time row count ({@link #internTableSlots} over all the rows), so the table
	 * needs no header. The initial table sits in the region reserved at the cell's seeded
	 * address and is EMPTY until the first call, which fills it from the compile-time
	 * table -- a program that never interns at run time pays nothing but the reservation.
	 * A miss copies the token into stable heap storage, records it in the slot the probe
	 * stopped at and counts it; when the rows reach half the slots, a table twice as
	 * large is carved permanently off the heap and every slot rehashed into it. Every
	 * permanent heap advance therefore happens with a count change, which is what the
	 * intern-count guards of the per-call heap resets read.
	 * <p>
	 * <b>One loop puts the pending entries and then looks the token up</b>: the entries
	 * of the compile-time table on the first call, the slots of the table before after a
	 * grow, each hashed and put in the first empty slot of its probe (their contents are
	 * distinct but for the strings the tree shaker cut, which are zero bytes no name
	 * spells), and with none pending the token, which is compared with the slots its
	 * probe passes. So the hash and the probe are written once.
	 * <p>
	 * <b>The compile-time table is a string's length a byte</b>
	 * ({@code StringTable.internTable}): the strings lie one after another, so an entry
	 * is where the one before it ended, and a zero byte a string the tree shaker cut,
	 * passed by to the first byte that is not zero.
	 * @param internBase the compile-time intern table's base address
	 * @param internCount the compile-time intern table's entry count
	 * @param recordHighWater when true, also record the pool's new top in
	 * {@code RT_INTERN_HEAP_ADDR}, which is what {@code __ronto_alloc_reset} refuses to
	 * pop below. Only the host-arena modules need it, so every other module's body stays
	 * byte-identical.
	 */
	static byte[] buildInternBody(int internBase, int internCount, boolean recordHighWater) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// P: 1 while the pending entries are the compile-time table's ; END: where the
		// last of them ended ; PEND: how many are pending
		final int OFF = 0, LEN = 1, H = 2, T = 3, MASK = 4, SLOT = 5, EOFF = 6, ELEN = 7, K = 8, POOL = 9, SRC = 10,
				N = 11, P = 12, END = 13, PEND = 14;
		w.write(1);
		w.write(13);
		w.write(Type.I32);
		loop(w); // retry: a table that grew is filled from the one before, then searched
		loadMem32(w, WasmLispCompiler.RT_INTERN_BASE_ADDR);
		setLocal(w, T);
		loadMem32(w, WasmLispCompiler.RT_INTERN_COUNT_ADDR);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(N);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// first call: count = N = 1 ; the compile-time entries are pending
		i32(w, WasmLispCompiler.RT_INTERN_COUNT_ADDR);
		i32(w, 1);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(N);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		i32(w, internBase);
		setLocal(w, SRC);
		count(w, internCount);
		setLocal(w, PEND);
		i32(w, 1);
		setLocal(w, P);
		end(w);
		// MASK = 0xFFFFFFFF >>> clz((count - 1 + rows) * 2 | the least slots - 1): the
		// least power of two above twice the rows, minus one (internTableSlots)
		i32(w, -1);
		getLocal(w, N);
		count(w, internCount - 1);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		i32(w, INTERN_TABLE_MIN_SLOTS - 1);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_CLZ);
		w.write(Instruction.I32_SHR_U);
		setLocal(w, MASK);
		loop(w); // each string: the pending entries, then the token
		getLocal(w, PEND);
		ifVoid(w);
		getLocal(w, P);
		ifVoid(w);
		// an entry of the compile-time table: ELEN = mem8[SRC++]
		getLocal(w, SRC);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, ELEN);
		add(w, SRC, 1);
		getLocal(w, ELEN);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// a string the tree shaker cut, its bytes zeros: the next one starts at the
		// first byte that is not zero, below the table
		block(w);
		loop(w);
		getLocal(w, END);
		i32(w, internBase);
		w.write(Instruction.I32_GE_U);
		brIf(w, 1);
		getLocal(w, END);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		brIf(w, 1);
		add(w, END, 1);
		br(w, 0);
		end(w);
		end(w);
		add(w, PEND, -1);
		br(w, 3);
		end(w);
		getLocal(w, ELEN);
		i32(w, INTERN_TAIL);
		w.write(Instruction.I32_LT_U);
		ifVoid(w);
		// from where the last ended: EOFF = END ; END += ELEN
		getLocal(w, END);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(EOFF);
		getLocal(w, ELEN);
		w.write(Instruction.I32_ADD);
		setLocal(w, END);
		w.write(Instruction.ELSE);
		getLocal(w, ELEN);
		i32(w, INTERN_TAIL);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		// the last bytes of the one before: ELEN = mem8[SRC++] ; EOFF = END - ELEN
		getLocal(w, END);
		getLocal(w, SRC);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ELEN);
		w.write(Instruction.I32_SUB);
		setLocal(w, EOFF);
		add(w, SRC, 1);
		w.write(Instruction.ELSE);
		// placed: its address and its length ; END = EOFF + ELEN
		getLocal(w, SRC);
		w.write(Instruction.I32_LOAD, 0x00, 0x00);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(EOFF);
		getLocal(w, SRC);
		w.write(Instruction.I32_LOAD, 0x00, 0x04);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ELEN);
		w.write(Instruction.I32_ADD);
		setLocal(w, END);
		add(w, SRC, 8);
		end(w);
		end(w);
		w.write(Instruction.ELSE);
		// a slot of the table before: an empty one is nothing to put
		getLocal(w, SRC);
		w.write(Instruction.I32_LOAD, 0x02, 0x04);
		setLocal(w, ELEN);
		getLocal(w, SRC);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, EOFF);
		add(w, SRC, 8);
		getLocal(w, EOFF);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		add(w, PEND, -1);
		br(w, 3);
		end(w);
		end(w);
		w.write(Instruction.ELSE);
		getLocal(w, OFF);
		setLocal(w, EOFF);
		getLocal(w, LEN);
		setLocal(w, ELEN);
		end(w);
		emitInternHash(w, EOFF, ELEN, K, H);
		block(w); // an empty slot
		loop(w);
		emitInternSlot(w, T, MASK, H, SLOT);
		getLocal(w, SLOT);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		// the token: a slot of its length and its bytes is its answer
		getLocal(w, PEND);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		getLocal(w, SLOT);
		w.write(Instruction.I32_LOAD, 0x02, 0x04);
		getLocal(w, LEN);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, SLOT);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, EOFF);
		i32(w, 0);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, LEN);
		w.write(Instruction.I32_GE_U);
		ifVoid(w);
		getLocal(w, EOFF);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, OFF);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		getLocal(w, EOFF);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.I32_NE);
		brIf(w, 1);
		add(w, K, 1);
		br(w, 0);
		end(w); // compare loop
		end(w); // compare block
		end(w); // if lengths equal
		end(w); // if the token
		// H++ (the next slot)
		add(w, H, 1);
		br(w, 0);
		end(w); // probe loop
		end(w); // an empty slot
		// a pending entry takes the slot: mem[SLOT] = EOFF ; mem[SLOT+4] = ELEN
		getLocal(w, PEND);
		ifVoid(w);
		getLocal(w, SLOT);
		getLocal(w, EOFF);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, SLOT);
		getLocal(w, ELEN);
		w.write(Instruction.I32_STORE, 0x02, 0x04);
		add(w, PEND, -1);
		br(w, 1);
		end(w);
		end(w); // each string
		// miss: copy the token into stable heap storage at HEAP_PTR (advanced
		// PERMANENTLY -- an interned symbol's bytes legitimately persist across calls,
		// unlike a transient string build which stack-pops HEAP_PTR). This makes the
		// slot and the returned canonical offset independent of the caller's source
		// bytes (which for a runtime string / a reused reader input buffer no longer
		// persist once the string heap is a stack).
		loadMem32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		setLocal(w, POOL);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			getLocal(w, POOL);
			getLocal(w, LEN);
			w.write(Instruction.I32_ADD);
		});
		// memory.copy(pool, off, len): the source may BE the pool (a token staged at
		// HEAP_PTR), which an overlapping copy handles
		getLocal(w, POOL);
		getLocal(w, OFF);
		getLocal(w, LEN);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00);
		w.write(0x00);
		// HEAP_PTR = pool + len
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		getLocal(w, POOL);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		// The token is its pooled copy from here on: a table carved off the heap below
		// may lie over the caller's bytes, which a retry would read again.
		getLocal(w, POOL);
		setLocal(w, OFF);
		// mem[SLOT] = pool ; mem[SLOT+4] = len
		getLocal(w, SLOT);
		getLocal(w, POOL);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, SLOT);
		getLocal(w, LEN);
		w.write(Instruction.I32_STORE, 0x02, 0x04);
		// mem[RT_COUNT] = N = mem[RT_COUNT] + 1
		i32(w, WasmLispCompiler.RT_INTERN_COUNT_ADDR);
		loadMem32(w, WasmLispCompiler.RT_INTERN_COUNT_ADDR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(N);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		// (N - 1 + rows) * 2 > MASK -> the rows reached half the slots: a table twice
		// as large, the slots of this one pending
		getLocal(w, N);
		count(w, internCount - 1);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		getLocal(w, MASK);
		w.write(Instruction.I32_GT_U);
		ifVoid(w);
		// SRC = T ; PEND = MASK + 1 (the old slots) ; P = 0 ; MASK = MASK * 2 + 1
		getLocal(w, T);
		setLocal(w, SRC);
		getLocal(w, MASK);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, PEND);
		i32(w, 0);
		setLocal(w, P);
		getLocal(w, MASK);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		i32(w, 1);
		w.write(Instruction.I32_OR);
		setLocal(w, MASK);
		// T = align8(HEAP_PTR) ; HEAP_PTR = K = T + (MASK + 1) * 8, grown into memory
		loadMem32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		i32(w, 7);
		w.write(Instruction.I32_ADD);
		i32(w, -8);
		w.write(Instruction.I32_AND);
		setLocal(w, T);
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		getLocal(w, T);
		getLocal(w, MASK);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		i32(w, 3);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(K);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		WasmEmitHelper.emitGrowHeapTo(w, () -> getLocal(w, K));
		// memory.fill(T, 0, K - T): the heap above HEAP_PTR holds stale staging bytes
		getLocal(w, T);
		i32(w, 0);
		getLocal(w, K);
		getLocal(w, T);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_FILL);
		w.write(0x00);
		// the cell points at the new table
		i32(w, WasmLispCompiler.RT_INTERN_BASE_ADDR);
		getLocal(w, T);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		end(w); // if grow
		if (recordHighWater) {
			// RT_INTERN_HEAP = HEAP_PTR: the floor a host arena reset may not pop below.
			i32(w, WasmLispCompiler.RT_INTERN_HEAP_ADDR);
			loadMem32(w, WasmLispCompiler.HEAP_PTR_ADDR);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
		}
		// a table that grew: its slots from the one before, where the token is found
		getLocal(w, PEND);
		brIf(w, 0);
		getLocal(w, POOL);
		w.write(Instruction.RETURN);
		end(w); // retry loop
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// local += delta
	private static void add(WasmWriter w, int local, int delta) {
		getLocal(w, local);
		i32(w, delta);
		w.write(Instruction.I32_ADD);
		setLocal(w, local);
	}

	// A count of rows as an i32, written as an i64: an i32 constant is an address to the
	// tree shaker, which keeps the string it lands in
	// (WasmTreeShaker.DroppableDataRange).
	private static void count(WasmWriter w, int rows) {
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128((long) rows);
		w.write(Instruction.I32_WRAP_I64);
	}

	/**
	 * Emits {@code h} as the hash of {@code mem[addr .. addr+len)}: the length, then for
	 * each of the last {@link #INTERN_HASHED_BYTES} bytes {@code (h ^ byte) * 33}. A
	 * compile-time table of long names is hashed whole on the first call, in the engine's
	 * baseline tier.
	 */
	private static void emitInternHash(WasmWriter w, int addr, int len, int k, int h) {
		// h = len ; k = min(len, INTERN_HASHED_BYTES), the bytes left
		getLocal(w, len);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(h);
		i32(w, INTERN_HASHED_BYTES);
		getLocal(w, len);
		i32(w, INTERN_HASHED_BYTES);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		setLocal(w, k);
		loop(w);
		getLocal(w, k);
		ifVoid(w);
		getLocal(w, h);
		getLocal(w, addr);
		getLocal(w, len);
		w.write(Instruction.I32_ADD);
		getLocal(w, k);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.I32_XOR);
		i32(w, 33);
		w.write(Instruction.I32_MUL);
		setLocal(w, h);
		add(w, k, -1);
		br(w, 1);
		end(w);
		end(w);
	}

	/** Emits {@code slot = t + (h & mask) * 8}. */
	private static void emitInternSlot(WasmWriter w, int t, int mask, int h, int slot) {
		getLocal(w, t);
		getLocal(w, h);
		getLocal(w, mask);
		w.write(Instruction.I32_AND);
		i32(w, 3);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_ADD);
		setLocal(w, slot);
	}

	// === _read_expr() -> value ===

	static byte[] buildReadExprBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// ref locals: CAR=0, CDR=1 ; i32 locals: BYTE=2, START=3, LEN=4, OFF=5, POS=6,
		// ESC=7, HP=8, NEG=9, ACC=10, VALID=11, SAWDOT=12, C2=13, SAWE=14, EXPVAL=15,
		// EXPSGN=16, EXPDIGIT=17 ; f64 locals: FVAL=18, FPOW=19 ; ref local: ACC64=20
		// (the decimal accumulator, a tier-aware exact integer stepped through
		// _big_grow so a token past the i31 range reads as a boxed or limb integer like
		// the frontend, and a float token's digits stay exact) ; i64 local: MV=21 ; i32
		// locals:
		// STRIP=22 (a leading '+' was dropped from the token), ESCAPED=23 (the token
		// holds an escape, so it names a symbol), COLONS=24 (_rd_token's second result)
		// and TOKEN=25 (where the token started, ahead of a standard qualifier). The
		// classifiers reuse the i32 slots freely between attempts.
		boolean home = ctx.readHome() >= 0;
		w.write(6);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(16);
		w.write(Type.I32);
		w.write(2);
		w.write(Type.F64);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.write(Type.I64);
		w.write(4);
		w.write(Type.I32);
		final int CAR = 0, CDR = 1, BYTE = 2, START = 3, LEN = 4, OFF = 5, POS = 6, ESC = 7, HP = 8, NEG = 9, ACC = 10,
				VALID = 11, SAWDOT = 12, C2 = 13, SAWE = 14, EXPVAL = 15, EXPSGN = 16, EXPDIGIT = 17, FVAL = 18,
				FPOW = 19, ACC64 = 20, MV = 21, STRIP = 22, ESCAPED = 23, COLONS = 24, TOKEN = 25;

		emitSkipWs(w, ctx);
		// if cursor >= end: the text ran out where a datum is due
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitEofReturn(w);
		end(w);

		curByte(w);
		setLocal(w, BYTE);

		// '(' -> read list
		getLocal(w, BYTE);
		i32(w, '(');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_LIST);
		w.write(Instruction.RETURN);
		end(w);

		// '\'' -> (quote inner)
		getLocal(w, BYTE);
		i32(w, '\'');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_EXPR);
		setLocal(w, CAR); // inner
		// cdr = cons(inner, null)
		getLocal(w, CAR);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		setLocal(w, CDR);
		// return cons(quoteSym, cdr)
		i32(w, ctx.quoteOffset());
		i32(w, QUOTE_LEN);
		WasmEmitHelper.emitStrBuildCall(w);
		getLocal(w, CDR);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		w.write(Instruction.RETURN);
		end(w);

		// '#' -> the frontend lexer's dispatch set: #:g falls through to the atom path
		// below, a '#' the text ends at is the end of input, anything else no dispatch
		// claims is refused inside.
		getLocal(w, BYTE);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		cursorPlusLtEnd(w, 1);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		advanceCursor(w);
		emitEofReturn(w);
		end(w);
		emitHashDispatch(w, ctx, CAR, CDR, POS, ACC, C2);
		end(w);

		// '"' -> string literal
		getLocal(w, BYTE);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitReadString(w, BYTE, POS, HP, ESC);
		w.write(Instruction.RETURN);
		end(w);

		// ')' where a datum is due closes nothing: record it, end the parse (cursor =
		// end) and return null
		getLocal(w, BYTE);
		i32(w, ')');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitRecordError(w, ReadFailure.UNMATCHED_CLOSE);
		emitNull(w);
		w.write(Instruction.RETURN);
		end(w);

		// A comma outside a backquote, and a template, which only the frontend expands,
		// are
		// reader errors where a datum starts (CLHS 2.4.6, 2.4.7).
		getLocal(w, BYTE);
		i32(w, ',');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgComma());
		end(w);
		getLocal(w, BYTE);
		i32(w, '`');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		if (ctx.templates()) {
			emitRecordError(w, ReadFailure.FEATURE_GUARD);
			emitNull(w);
			w.write(Instruction.RETURN);
		}
		else {
			emitErr(w, ctx, ctx.msgBackquote());
		}
		end(w);

		// atom: scan + upcase the maximal symbol-char run through _rd_token (the token
		// bytes become their canonical uppercase spelling in place; non-ASCII bytes are
		// left as-is, a documented WASM runtime-read limitation)
		loadMem32(w, CURSOR);
		call(w, WasmLispCompiler.FUNC_RD_TOKEN);
		setLocal(w, COLONS);
		setLocal(w, START);
		getLocal(w, START);
		w.write(Instruction.I32_NE);
		setLocal(w, ESCAPED);
		// the scan stopped at Backspace or Rubout: an invalid constituent (CLHS 2.1.4.2)
		cursorPlusLtEnd(w, 0);
		ifVoid(w);
		curByte(w);
		setLocal(w, C2);
		getLocal(w, C2);
		i32(w, 8);
		w.write(Instruction.I32_EQ);
		getLocal(w, C2);
		i32(w, 0x7F);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgInvalidChar());
		end(w);
		end(w);
		// len = cursor - start
		loadMem32(w, CURSOR);
		getLocal(w, START);
		w.write(Instruction.I32_SUB);
		setLocal(w, LEN);
		// A token of dots alone is a reader error (CLHS 2.3.3).
		getLocal(w, ESCAPED);
		w.write(Instruction.I32_EQZ);
		getLocal(w, LEN);
		i32(w, 0);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		// An uninterned symbol has no package: a package marker in its name is an error
		// (CLHS 2.4.8.5). The token starts "#:" and holds another colon.
		getLocal(w, LEN);
		i32(w, 2);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD16_U, 0x00, 0x00);
		i32(w, '#' | ':' << 8);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		i32(w, 2);
		setLocal(w, POS);
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, LEN);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, START);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgUninternedMarker());
		end(w);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // loop
		end(w); // block
		end(w);
		end(w);
		i32(w, 0);
		setLocal(w, POS);
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, LEN);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgDots());
		end(w);
		getLocal(w, START);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '.');
		w.write(Instruction.I32_NE);
		brIf(w, 1);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // loop
		end(w); // block
		end(w);
		// Colons all escaped (|a:b|), or none and a name starting with a double quote
		// (\"): that member of the current package, cl-user's spelling of which keeps its
		// qualifier (LispSymbol.clUserSpelling)
		getLocal(w, COLONS);
		i32(w, 1);
		w.write(Instruction.I32_EQ);
		getLocal(w, COLONS);
		w.write(Instruction.I32_EQZ);
		emitLeadsWithQuote(w, START, LEN);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		emitFramedClUserSymbol(w, ctx, START, LEN, OFF);
		if (home) {
			setLocal(w, CAR);
			emitNull(w);
			getLocal(w, CAR);
			emitNull(w);
			call(w, ctx.readHome());
		}
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, START);
		setLocal(w, TOKEN);
		emitDropStandardQualifier(w, START, LEN, OFF, POS);
		// cl-user::|b:c| and cl-user::\"c keep the qualifier too
		getLocal(w, COLONS);
		i32(w, 1);
		w.write(Instruction.I32_AND);
		emitLeadsWithQuote(w, START, LEN);
		w.write(Instruction.I32_OR);
		getLocal(w, START);
		getLocal(w, TOKEN);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_NE);
		ifVoid(w);
		emitFramedClUserSymbol(w, ctx, START, LEN, OFF);
		w.write(Instruction.RETURN);
		end(w);
		end(w);
		// A token holding an escape names a symbol, as one with a qualifier does (told
		// apart where a #S type name is read here); every other one may read as a number.
		getLocal(w, ESCAPED);
		if (home) {
			getLocal(w, COLONS);
			w.write(Instruction.I32_OR);
		}
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// A program naming *read-base* (byte-identical otherwise): the block the arm
		// leaves for a symbol ends ahead of the symbol path below.
		boolean readBase = ctx.readBase().global() >= 0;
		if (readBase) {
			block(w);
			emitReadBaseArm(w, ctx,
					new ReadBaseSlots(BYTE, START, LEN, POS, NEG, ACC64, VALID, ESC, HP, C2, EXPVAL, CAR, CDR));
		}

		// Leading '+': an explicitly positive number literal (+347, +2.5, +.5, +1/3)
		// drops
		// the sign when a digit, or a '.' and a digit, follows, like the frontend
		// tokenizer; any other '+' token stays a symbol. STRIP remembers the drop so a
		// token that then turns out not to be a number (+5x) is interned WITH its sign.
		getLocal(w, LEN);
		i32(w, 1);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '+');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, START);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		emitByteIsDigit(w, BYTE);
		setLocal(w, STRIP);
		// "+." then a digit
		getLocal(w, BYTE);
		i32(w, '.');
		w.write(Instruction.I32_EQ);
		getLocal(w, LEN);
		i32(w, 2);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, START);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		emitByteIsDigit(w, BYTE);
		setLocal(w, STRIP);
		end(w);
		getLocal(w, STRIP);
		ifVoid(w);
		getLocal(w, START);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, START);
		getLocal(w, LEN);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, LEN);
		end(w);
		end(w);
		end(w);

		// classify: integer?
		emitTryInteger(w, BYTE, START, LEN, POS, NEG, ACC64, VALID, ESC);

		// classify: ratio? (N/D with grouping commas; a token the pattern rejects stays
		// on the symbol path, and a literal /0 denominator signals like the frontend)
		emitTryRatio(w, ctx, BYTE, START, LEN, POS, NEG, ACC64, VALID, SAWDOT, HP, CAR);

		// classify: float? (a token with a '.' or an exponent marker falls through the
		// integer parser)
		emitTryFloat(w, new FloatSlots(BYTE, START, LEN, POS, NEG, VALID, ESC, SAWDOT, SAWE, EXPVAL, EXPSGN, EXPDIGIT,
				C2, HP, ACC, OFF, ACC64, CAR, CDR, MV, FVAL, FPOW));
		if (readBase) {
			end(w);
		}
		end(w);

		if (ctx.reExports().to() != 0) {
			emitReExported(w, ctx, START, LEN, TOKEN, COLONS,
					new ReExportSlots(POS, HP, NEG, ACC, VALID, SAWDOT, C2, SAWE));
		}
		if (home) {
			// the symbol as spelled, for the one place that asks %read-home
			w.write(Instruction.BLOCK);
			w.writeRefType(true, Type.EQ);
		}
		// cl-user's empty name has a spelling of its own
		getLocal(w, LEN);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		i32(w, ctx.emptyNameOffset());
		i32(w, LispSymbol.CL_USER_EMPTY_NAME.length());
		WasmEmitHelper.emitStrBuildCall(w);
		if (home) {
			br(w, 1);
		}
		else {
			w.write(Instruction.RETURN);
		}
		end(w);

		// symbol: put back a '+' the number attempts skipped, then off = _intern(start,
		// len)
		getLocal(w, STRIP);
		ifVoid(w);
		getLocal(w, START);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, START);
		getLocal(w, LEN);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, LEN);
		end(w);
		if (ctx.ownSpelling()) {
			// _intern_sym reads a name between two bytes, a string's quotes: the token's
			// neighbours stand for them
			WasmEmitHelper.emitGrowHeapTo(w, () -> {
				getLocal(w, START);
				getLocal(w, LEN);
				w.write(Instruction.I32_ADD);
				i32(w, 1);
				w.write(Instruction.I32_ADD);
			});
			getLocal(w, START);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
			getLocal(w, LEN);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
			WasmEmitHelper.emitStrBuildCall(w);
			call(w, WasmLispCompiler.FUNC_INTERN_SYM);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		setLocal(w, OFF);
		// nil? -> the null ref (nil is the unique null value, not a symbol struct). A
		// module asking %read-home asks what the package reads it as: cl's nil goes in
		// and comes out as the null ref, a package's own NIL as its symbol.
		getLocal(w, OFF);
		i32(w, ctx.nilOffset());
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitNull(w);
		if (home) {
			br(w, 1);
		}
		else {
			w.write(Instruction.RETURN);
		}
		end(w);
		// symbol struct (t is an ordinary interned symbol "T": the token upcased to "T",
		// interned to the same offset a compiled t literal uses, so they compare eq)
		getLocal(w, OFF);
		getLocal(w, LEN);
		WasmEmitHelper.emitStrBuildCall(w);
		if (home) {
			end(w);
			emitAskHome(w, ctx, START, LEN, TOKEN, CAR, CDR, OFF, POS, ACC);
		}
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Where {@link #emitReExported} looks a token up.
	 *
	 * @param from the address of the first record
	 * @param to the address behind the last
	 */
	private record ReExportTable(int from, int to) {
	}

	/** The bytes of a record of a {@link ReExportTable}. */
	private static final int RE_EXPORT_BYTES = 6;

	/**
	 * The symbols of {@code reExports} whose spelling the module holds: nothing in it
	 * could be told from another, and no name finds its function. A record is the address
	 * of a spelling, the length of its qualifier with the colons and that of its name;
	 * ahead of the symbols a package passes on is a record of the package's name, its
	 * length negative.
	 */
	private static ReExportTable reExportTable(WasmLispCompiler.StringTable st,
			List<BakedSymbolAccess.ReExport> reExports) {
		ByteArrayOutputStream records = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		String qualifier = null;
		for (BakedSymbolAccess.ReExport reExport : reExports) {
			if (st.offsetOrNone(reExport.symbol()) < 0) {
				continue;
			}
			if (!reExport.qualifier().equals(qualifier)) {
				qualifier = reExport.qualifier();
				writeI32(records, st.addString(qualifier).offset());
				records.write(0);
				records.write(-qualifier.length());
			}
			writeI32(records, st.addString(reExport.symbol()).offset());
			records.write(reExport.symbol().length() - reExport.member().length());
			records.write(reExport.member().length());
		}
		if (records.size() == 0) {
			return new ReExportTable(0, 0);
		}
		int from = st.readBlob(st.appendReaderOwnedBlob(records.toByteArray()), WasmLispCompiler.FUNC_READ_EXPR);
		return new ReExportTable(from, from + records.size());
	}

	/**
	 * Returns from {@code _read_expr} with the symbol a package passes on from another,
	 * where the token at (START, LEN) names it by that package. A token whose standard
	 * qualifier was dropped starts behind TOKEN, and has no colon left to look for.
	 */
	private static void emitReExported(WasmWriter w, ReadCtx ctx, int START, int LEN, int TOKEN, int COLONS,
			ReExportSlots s) {
		getLocal(w, COLONS);
		i32(w, 2);
		w.write(Instruction.I32_GE_U);
		getLocal(w, START);
		getLocal(w, TOKEN);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		// the qualifier's end, and the name behind the marker
		getLocal(w, START);
		setLocal(w, s.colon());
		loop(w);
		getLocal(w, s.colon());
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_NE);
		ifVoid(w);
		getLocal(w, s.colon());
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, s.colon());
		br(w, 1);
		end(w);
		end(w); // loop
		getLocal(w, s.colon());
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, s.colon());
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x01);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_ADD);
		setLocal(w, s.name());
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		getLocal(w, s.name());
		w.write(Instruction.I32_SUB);
		setLocal(w, s.nameLen());
		i32(w, ctx.reExports().from());
		setLocal(w, s.record());
		loop(w);
		getLocal(w, s.record());
		w.write(Instruction.I32_LOAD, 0x00, 0x00);
		setLocal(w, s.address());
		getLocal(w, s.record());
		w.write(Instruction.I32_LOAD8_S, 0x00, 0x05);
		setLocal(w, s.length());
		getLocal(w, s.length());
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		// a package's name: whether the token has it
		getLocal(w, s.length());
		getLocal(w, s.colon());
		getLocal(w, START);
		w.write(Instruction.I32_SUB);
		setLocal(w, s.prefix());
		getLocal(w, s.prefix());
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_EQZ);
		getLocal(w, s.address());
		getLocal(w, START);
		getLocal(w, s.prefix());
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		w.write(Instruction.I32_AND);
		setLocal(w, s.named());
		w.write(Instruction.ELSE);
		getLocal(w, s.record());
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x04);
		setLocal(w, s.prefix());
		getLocal(w, s.named());
		getLocal(w, s.length());
		getLocal(w, s.nameLen());
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		getLocal(w, s.address());
		getLocal(w, s.prefix());
		w.write(Instruction.I32_ADD);
		getLocal(w, s.name());
		getLocal(w, s.nameLen());
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, s.address());
		getLocal(w, s.prefix());
		getLocal(w, s.length());
		w.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrBuildCall(w);
		w.write(Instruction.RETURN);
		end(w);
		end(w);
		getLocal(w, s.record());
		i32(w, RE_EXPORT_BYTES);
		w.write(Instruction.I32_ADD);
		setLocal(w, s.record());
		getLocal(w, s.record());
		i32(w, ctx.reExports().to());
		w.write(Instruction.I32_NE);
		brIf(w, 0);
		end(w); // loop
		end(w);
	}

	/** The i32 slots {@link #emitReExported} works in. */
	private record ReExportSlots(int colon, int name, int nameLen, int record, int address, int prefix, int length,
			int named) {
	}

	/**
	 * Pushes whether the name at (START, LEN) starts with a double quote, which a bare
	 * spelling would make a string ({@link LispSymbol#clUserSpelling}).
	 */
	private static void emitLeadsWithQuote(WasmWriter w, int START, int LEN) {
		getLocal(w, LEN);
		i32(w, 0);
		w.write(Instruction.I32_GT_S);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
	}

	/**
	 * Pushes the {@code cl-user} symbol named by the bytes at (START, LEN), a name
	 * holding a colon or starting with a double quote, spelled
	 * {@link LispSymbol#CL_USER_EMPTY_NAME} followed by the name: the spelling is
	 * assembled in the scratch at {@code HEAP_PTR}, which {@code _intern} copies on a
	 * miss, as {@code _intern_sym} does. Clobbers OFF.
	 */
	private static void emitFramedClUserSymbol(WasmWriter w, ReadCtx ctx, int START, int LEN, int OFF) {
		int prefix = LispSymbol.CL_USER_EMPTY_NAME.length();
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, OFF);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			getLocal(w, OFF);
			getLocal(w, LEN);
			w.write(Instruction.I32_ADD);
			i32(w, prefix);
			w.write(Instruction.I32_ADD);
		});
		getLocal(w, OFF);
		i32(w, ctx.emptyNameOffset());
		i32(w, prefix);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00, 0x00);
		getLocal(w, OFF);
		i32(w, prefix);
		w.write(Instruction.I32_ADD);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00, 0x00);
		getLocal(w, OFF);
		getLocal(w, LEN);
		i32(w, prefix);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		getLocal(w, LEN);
		i32(w, prefix);
		w.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrBuildCall(w);
	}

	/**
	 * Replaces the symbol on the stack, the token at (START, LEN), by what
	 * {@code %read-home} answers. A token a standard qualifier named (START moved past
	 * TOKEN) is spelled already, but for {@code cl-user}'s where {@code cl-user} reads
	 * more than {@code cl}'s and its own: each is then asked for with its qualifier. See
	 * {@link #emitHomeOf}.
	 */
	private static void emitAskHome(WasmWriter w, ReadCtx ctx, int START, int LEN, int TOKEN, int SYM, int QUALIFIER,
			int AT, int K, int LAST) {
		setLocal(w, SYM);
		if (ctx.clUserPristine()) {
			getLocal(w, START);
			getLocal(w, TOKEN);
			w.write(Instruction.I32_EQ);
			ifVoid(w);
			emitHomeOf(w, ctx, START, START, LEN, SYM, QUALIFIER, AT, K, LAST);
			end(w);
		}
		else {
			emitHomeOf(w, ctx, TOKEN, START, LEN, SYM, QUALIFIER, AT, K, LAST);
		}
		getLocal(w, SYM);
	}

	/**
	 * Sets SYM, the symbol the token at (START, LEN) spells, to what {@code %read-home}
	 * answers for it. The token starts at TOKEN, with the qualifier it was written with.
	 * A keyword is its own, and a token with a colon past its qualifier's is no name of
	 * any package; any other passes its qualifier, as a symbol, or nil. Clobbers
	 * QUALIFIER, AT, K and LAST.
	 */
	private static void emitHomeOf(WasmWriter w, ReadCtx ctx, int TOKEN, int START, int LEN, int SYM, int QUALIFIER,
			int AT, int K, int LAST) {
		// AT = the token's first colon, LAST = its last, or -1
		i32(w, -1);
		setLocal(w, AT);
		i32(w, -1);
		setLocal(w, LAST);
		getLocal(w, TOKEN);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, K);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, AT);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, K);
		setLocal(w, AT);
		end(w);
		getLocal(w, K);
		setLocal(w, LAST);
		end(w);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, AT);
		getLocal(w, TOKEN);
		w.write(Instruction.I32_NE);
		getLocal(w, LAST);
		getLocal(w, AT);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		emitNull(w);
		setLocal(w, QUALIFIER);
		getLocal(w, AT);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		getLocal(w, TOKEN);
		getLocal(w, AT);
		getLocal(w, TOKEN);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_INTERN);
		getLocal(w, AT);
		getLocal(w, TOKEN);
		w.write(Instruction.I32_SUB);
		WasmEmitHelper.emitStrBuildCall(w);
		setLocal(w, QUALIFIER);
		end(w);
		// a defun's closure environment, then its parameters
		emitNull(w);
		getLocal(w, SYM);
		getLocal(w, QUALIFIER);
		call(w, ctx.readHome());
		setLocal(w, SYM);
		end(w);
	}

	/**
	 * A canonical {@code cl} or {@code cl-user} symbol is spelled bare, whatever
	 * qualifier reads it: the printer spells {@code COMMON-LISP:CAR} where the package
	 * reads {@code CAR} as another. Narrows the token (START, LEN) past one of the four
	 * qualifiers and its colons. Every byte compared before a length check is a
	 * constituent of the matched run, so a match stays inside the token. A
	 * {@code keyword:} qualifier narrows to the token's last colon, the keyword it names.
	 */
	private static void emitDropStandardQualifier(WasmWriter w, int START, int LEN, int MATCHED, int AT) {
		getLocal(w, LEN);
		i32(w, "KEYWORD:".length());
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		emitTokenMatches(w, START, "KEYWORD:");
		ifVoid(w);
		// MATCHED = 7, or 8 past a second colon
		getLocal(w, START);
		i32(w, "KEYWORD:".length());
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		i32(w, "KEYWORD".length());
		w.write(Instruction.I32_ADD);
		setLocal(w, MATCHED);
		getLocal(w, LEN);
		getLocal(w, MATCHED);
		w.write(Instruction.I32_SUB);
		setLocal(w, LEN);
		getLocal(w, START);
		getLocal(w, MATCHED);
		w.write(Instruction.I32_ADD);
		setLocal(w, START);
		end(w);
		end(w);
		i32(w, 0);
		setLocal(w, MATCHED);
		getLocal(w, LEN);
		i32(w, 3);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		emitTokenMatches(w, START, "CL");
		ifVoid(w);
		i32(w, 2);
		setLocal(w, MATCHED);
		end(w);
		getLocal(w, LEN);
		i32(w, 12);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		emitTokenMatches(w, START, "COMMON-LISP");
		ifVoid(w);
		i32(w, 11);
		setLocal(w, MATCHED);
		end(w);
		end(w);
		end(w);
		getLocal(w, MATCHED);
		ifVoid(w);
		// AT = START + MATCHED, past "-USER" when it follows
		getLocal(w, START);
		getLocal(w, MATCHED);
		w.write(Instruction.I32_ADD);
		setLocal(w, AT);
		getLocal(w, LEN);
		getLocal(w, MATCHED);
		i32(w, 6);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		emitTokenMatches(w, AT, "-USER");
		ifVoid(w);
		getLocal(w, AT);
		i32(w, 5);
		w.write(Instruction.I32_ADD);
		setLocal(w, AT);
		end(w);
		end(w);
		// One or two colons, then the rest is the token
		getLocal(w, AT);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, AT);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		getLocal(w, AT);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_ADD);
		setLocal(w, AT);
		// LEN -= AT - START ; START = AT
		getLocal(w, LEN);
		getLocal(w, AT);
		getLocal(w, START);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_SUB);
		setLocal(w, LEN);
		getLocal(w, AT);
		setLocal(w, START);
		end(w);
		end(w);
	}

	/**
	 * Pushes 1 when the bytes at the address in {@code base} are {@code text}, else 0.
	 */
	private static void emitTokenMatches(WasmWriter w, int base, String text) {
		i32(w, 1);
		for (int i = 0; i < text.length(); i++) {
			getLocal(w, base);
			i32(w, i);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, text.charAt(i));
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_AND);
		}
	}

	/** Pushes 1 when the byte in local {@code byteLocal} is an ASCII digit, else 0. */
	private static void emitByteIsDigit(WasmWriter w, int byteLocal) {
		getLocal(w, byteLocal);
		i32(w, '0');
		w.write(Instruction.I32_GE_S);
		getLocal(w, byteLocal);
		i32(w, '9');
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
	}

	/**
	 * Emits the '#' dispatcher inside {@code _read_expr} (the cursor is AT the '#',
	 * {@code cursor+1 < end} already checked). Every recognized form consumes its prefix
	 * and RETURNS; {@code #:} falls out of the surrounding {@code if} to the atom path,
	 * and any other sub-character is a reader-error, as in the frontend.
	 */
	private static void emitHashDispatch(WasmWriter w, ReadCtx ctx, int CAR, int CDR, int PROBE, int RANK, int C2) {
		byteAtCursorPlus(w, 1);
		setLocal(w, C2);

		// "#'" -> (function inner)
		getLocal(w, C2);
		i32(w, '\'');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_EXPR);
		setLocal(w, CAR);
		getLocal(w, CAR);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		setLocal(w, CDR);
		i32(w, ctx.functionOffset());
		i32(w, FUNCTION_LEN);
		WasmEmitHelper.emitStrBuildCall(w);
		getLocal(w, CDR);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		w.write(Instruction.RETURN);
		end(w);

		// "#\" -> character literal
		getLocal(w, C2);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		call(w, WasmLispCompiler.FUNC_RD_CHARLIT);
		w.write(Instruction.RETURN);
		end(w);

		// "#(" -> rank-1 vector
		getLocal(w, C2);
		i32(w, '(');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		i32(w, 1);
		call(w, WasmLispCompiler.FUNC_RD_ARRAYN);
		w.write(Instruction.RETURN);
		end(w);

		emitComplexArm(w, ctx, CAR, CDR, C2);

		// "#S(" / "#s(" -> structure literal, the list at once behind the S; anything
		// else falls to the refusal below
		emitIsLetter(w, C2, 's');
		cursorPlusLtEnd(w, 2);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		byteAtCursorPlus(w, 2);
		i32(w, '(');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		advanceCursor(w);
		call(w, WasmLispCompiler.FUNC_RD_STRUCT);
		w.write(Instruction.RETURN);
		end(w);
		end(w);

		// "#P\"" / "#p\"" -> pathname literal, whitespace allowed before the string:
		// the string that follows is the namestring, and the value is an instance over
		// the fixed PATHNAME layout. Cursor left AT the quote, so the recursive read
		// takes the ordinary string path.
		emitIsLetter(w, C2, 'p');
		ifVoid(w);
		if (ctx.builds()) {
			emitRecordError(w, ReadFailure.FEATURE_GUARD);
			emitNull(w);
			w.write(Instruction.RETURN);
		}
		else {
			advanceCursor(w);
			advanceCursor(w);
			emitSkipBlanksTo(w, '"');
			ifVoid(w);
			if (ctx.pathnameLayoutAddr() >= 0) {
				call(w, WasmLispCompiler.FUNC_READ_EXPR);
				setLocal(w, CAR);
				i32(w, ctx.pathnameLayoutAddr());
				getLocal(w, CAR);
				i32(w, 1);
				w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
				w.writeUnsignedLeb128(WasmLispCompiler.TYPE_HASH_BUCKETS);
				WasmEmitHelper.emitNewInstance(w, ctx.instanceTypeIndex(), ctx.identityHash());
				w.write(Instruction.RETURN);
			}
			else {
				// With the instance gate off no pathname value can exist; signal rather
				// than answer a mistyped value.
				emitErr(w, ctx, ctx.msgPathname());
			}
			end(w);
			emitErr(w, ctx, ctx.msgSharp());
		}
		end(w);

		// "#*" -> bit vector (a general vector of 0/1, like the frontend); _rd_bits
		// starts at the '#'
		getLocal(w, C2);
		i32(w, '*');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		call(w, WasmLispCompiler.FUNC_RD_BITS);
		w.write(Instruction.RETURN);
		end(w);

		// "#f(" / "#F(" / "#d(" / "#D(" -> packed float arrays
		emitPackedDispatch(w, 'f', 1, C2);
		emitPackedDispatch(w, 'd', 0, C2);

		// "#<digits>" -> #n=/#n# labels (signaled), #nA array, #nR radix, #n* bit vector,
		// #n( vector of a length
		getLocal(w, C2);
		i32(w, '0');
		w.write(Instruction.I32_GE_S);
		getLocal(w, C2);
		i32(w, '9');
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		loadMem32(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, PROBE);
		i32(w, 0);
		setLocal(w, RANK);
		block(w);
		loop(w);
		getLocal(w, PROBE);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, PROBE);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, C2);
		getLocal(w, C2);
		i32(w, '0');
		w.write(Instruction.I32_LT_S);
		brIf(w, 1);
		getLocal(w, C2);
		i32(w, '9');
		w.write(Instruction.I32_GT_S);
		brIf(w, 1);
		// the accumulator stops at an argument no syntax takes (it cannot wrap into a
		// small, wrong one) while the digits run on: the byte behind them decides, and a
		// label's number may be any size
		getLocal(w, RANK);
		i32(w, ReadFailure.ARGUMENT_BITS);
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		getLocal(w, RANK);
		i32(w, 10);
		w.write(Instruction.I32_MUL);
		getLocal(w, C2);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		setLocal(w, RANK);
		end(w);
		getLocal(w, PROBE);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, PROBE);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// probe at end -> the datum ran out
		getLocal(w, PROBE);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		storeMem32(w, CURSOR, () -> loadMem32(w, END_ADDR));
		emitEofReturn(w);
		end(w);
		getLocal(w, PROBE);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, C2);
		// '=' / '#' -> reader labels, decided out: signal instead of misreading
		getLocal(w, C2);
		i32(w, '=');
		w.write(Instruction.I32_EQ);
		getLocal(w, C2);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		if (ctx.featureGuards()) {
			emitRecordError(w, ReadFailure.FEATURE_GUARD);
			emitNull(w);
			w.write(Instruction.RETURN);
		}
		else {
			emitErr(w, ctx, ctx.msgLabels());
		}
		end(w);
		getLocal(w, RANK);
		i32(w, ReadFailure.ARGUMENT_BITS);
		w.write(Instruction.I32_SHR_U);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgArgument());
		end(w);
		// '(' -> a vector of length n (CLHS 2.4.8.3), _rd_arrayn's complement
		getLocal(w, C2);
		i32(w, '(');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		storeMem32(w, CURSOR, () -> {
			getLocal(w, PROBE);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
		});
		getLocal(w, RANK);
		i32(w, -1);
		w.write(Instruction.I32_XOR);
		call(w, WasmLispCompiler.FUNC_RD_ARRAYN);
		w.write(Instruction.RETURN);
		end(w);
		// 'A'/'a' + '(', or #0A<datum>: a rank-0 array takes the one datum behind the
		// A, parens or not
		emitIsLetter(w, C2, 'a');
		ifVoid(w);
		getLocal(w, RANK);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		storeMem32(w, CURSOR, () -> {
			getLocal(w, PROBE);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
		});
		i32(w, 0);
		call(w, WasmLispCompiler.FUNC_RD_ARRAYN);
		w.write(Instruction.RETURN);
		end(w);
		if (ctx.builds()) {
			emitRecordError(w, ReadFailure.FEATURE_GUARD);
			emitNull(w);
			w.write(Instruction.RETURN);
		}
		else {
			getLocal(w, PROBE);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			loadMem32(w, END_ADDR);
			w.write(Instruction.I32_LT_S);
			ifVoid(w);
			getLocal(w, PROBE);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, '(');
			w.write(Instruction.I32_EQ);
			ifVoid(w);
			// cursor = probe + 2 (past "A(")
			storeMem32(w, CURSOR, () -> {
				getLocal(w, PROBE);
				i32(w, 2);
				w.write(Instruction.I32_ADD);
			});
			getLocal(w, RANK);
			call(w, WasmLispCompiler.FUNC_RD_ARRAYN);
			w.write(Instruction.RETURN);
			end(w);
			end(w);
		}
		end(w);
		// 'R' / 'r' -> a rational in radix n (CLHS 2.4.8.10)
		emitIsLetter(w, C2, 'r');
		ifVoid(w);
		getLocal(w, RANK);
		i32(w, Character.MIN_RADIX);
		w.write(Instruction.I32_LT_S);
		getLocal(w, RANK);
		i32(w, Character.MAX_RADIX);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgRadix());
		end(w);
		storeMem32(w, CURSOR, () -> {
			getLocal(w, PROBE);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
		});
		getLocal(w, RANK);
		call(w, WasmLispCompiler.FUNC_RD_RADIX);
		w.write(Instruction.RETURN);
		end(w);
		// '*' -> a bit vector of length n (CLHS 2.4.8.4); _rd_bits starts at the '#'
		getLocal(w, C2);
		i32(w, '*');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		call(w, WasmLispCompiler.FUNC_RD_BITS);
		w.write(Instruction.RETURN);
		end(w);
		// the scan clobbered C2; neutralize it so no later dispatch case can fire on a
		// byte that was never the character after '#'
		i32(w, 0);
		setLocal(w, C2);
		end(w);

		// "#x" / "#o" / "#b" -> radix integer
		emitRadixDispatch(w, 'x', 16, C2);
		emitRadixDispatch(w, 'o', 8, C2);
		emitRadixDispatch(w, 'b', 2, C2);

		// "#." needs an evaluator at read time; a compiled artifact has none, so it is a
		// permanent limit that SIGNALS instead of misreading (the frontend evaluates it)
		getLocal(w, C2);
		i32(w, '.');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		if (ctx.readEval()) {
			emitRecordError(w, ReadFailure.FEATURE_GUARD);
			emitNull(w);
			w.write(Instruction.RETURN);
		}
		else {
			emitErr(w, ctx, ctx.msgReadEval());
		}
		end(w);

		// "#+" / "#-" need the feature set at read time: recorded for the call site to
		// hand to the prelude scanner where the program has it, else refused
		getLocal(w, C2);
		i32(w, '+');
		w.write(Instruction.I32_EQ);
		getLocal(w, C2);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		if (ctx.featureGuards()) {
			emitRecordError(w, ReadFailure.FEATURE_GUARD);
			emitNull(w);
			w.write(Instruction.RETURN);
		}
		else {
			emitErr(w, ctx, ctx.msgFeature());
		}
		end(w);

		// "#:" goes on to the atom path; any other sub-character none of the arms above
		// claimed (or a digit run nothing follows as it should) is refused (CLHS 2.4.8)
		getLocal(w, C2);
		i32(w, ':');
		w.write(Instruction.I32_NE);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgSharp());
		end(w);
	}

	/**
	 * Leaves {@code 1} when the cursor, moved past any whitespace (no comment), is at
	 * {@code expected}, else {@code 0}.
	 */
	private static void emitSkipBlanksTo(WasmWriter w, char expected) {
		block(w);
		loop(w);
		cursorPlusLtEnd(w, 0);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		curByte(w);
		i32(w, 9);
		w.write(Instruction.I32_SUB);
		i32(w, 23);
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		advanceCursor(w);
		br(w, 0);
		end(w);
		end(w);
		cursorPlusLtEnd(w, 0);
		w.write(Instruction.IF, 0x7F);
		curByte(w);
		i32(w, expected);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.ELSE);
		i32(w, 0);
		end(w);
	}

	/**
	 * "#C(" / "#c(": a complex over the list behind the C (CLHS 2.4.11) -- two reals,
	 * canonicalized by {@code _ccomplex} -- where the program is complex-capable;
	 * elsewhere the arm signals. Whatever follows the C is read as its list.
	 */
	private static void emitComplexArm(WasmWriter w, ReadCtx ctx, int CAR, int CDR, int C2) {
		emitIsLetter(w, C2, 'c');
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		if (!ctx.complexReads()) {
			emitErr(w, ctx, ctx.msgComplex());
		}
		else {
			call(w, WasmLispCompiler.FUNC_READ_EXPR);
			setLocal(w, CAR);
			// a recorded failure unwinds as it is
			loadMem32(w, WasmLispCompiler.READ_FAIL_ADDR);
			ifVoid(w);
			emitNull(w);
			w.write(Instruction.RETURN);
			end(w);
			// (re im): a cons whose tail is a cons ending the list
			getLocal(w, CAR);
			refTest(w, WasmLispCompiler.TYPE_CONS);
			ifVoid(w);
			getLocal(w, CAR);
			refCast(w, WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			setLocal(w, CDR);
			getLocal(w, CDR);
			refTest(w, WasmLispCompiler.TYPE_CONS);
			ifVoid(w);
			getLocal(w, CDR);
			refCast(w, WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 1);
			w.write(Instruction.REF_IS_NULL);
			ifVoid(w);
			getLocal(w, CAR);
			refCast(w, WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 0);
			setLocal(w, CAR);
			getLocal(w, CDR);
			refCast(w, WasmLispCompiler.TYPE_CONS);
			structGet(w, WasmLispCompiler.TYPE_CONS, 0);
			setLocal(w, CDR);
			emitTestReal(w, CAR);
			emitTestReal(w, CDR);
			w.write(Instruction.I32_AND);
			ifVoid(w);
			getLocal(w, CAR);
			getLocal(w, CDR);
			call(w, WasmLispCompiler.FUNC_C_COMPLEX);
			w.write(Instruction.RETURN);
			end(w);
			end(w);
			end(w);
			end(w);
			emitErr(w, ctx, ctx.msgComplex());
		}
		end(w);
	}

	/** Pushes 1 when local {@code slot} holds a real number, else 0. */
	private static void emitTestReal(WasmWriter w, int slot) {
		WasmEmitHelper.emitIsExactInteger(w, slot);
		for (int type : new int[] { WasmLispCompiler.TYPE_RATIO, WasmLispCompiler.TYPE_FLOAT }) {
			getLocal(w, slot);
			refTest(w, type);
			w.write(Instruction.I32_OR);
		}
	}

	private static void emitPackedDispatch(WasmWriter w, char letter, int single, int C2) {
		emitIsLetter(w, C2, letter);
		cursorPlusLtEnd(w, 2);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		byteAtCursorPlus(w, 2);
		i32(w, '(');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		advanceCursor(w);
		i32(w, single);
		call(w, WasmLispCompiler.FUNC_RD_PACKED);
		w.write(Instruction.RETURN);
		end(w);
		end(w);
	}

	private static void emitRadixDispatch(WasmWriter w, char letter, int radix, int C2) {
		emitIsLetter(w, C2, letter);
		ifVoid(w);
		advanceCursor(w);
		advanceCursor(w);
		i32(w, radix);
		call(w, WasmLispCompiler.FUNC_RD_RADIX);
		w.write(Instruction.RETURN);
		end(w);
	}

	/** Pushes 1 where the byte is the letter, in either case. */
	private static void emitIsLetter(WasmWriter w, int byteSlot, char lower) {
		getLocal(w, byteSlot);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		i32(w, lower);
		w.write(Instruction.I32_EQ);
	}

	/** Leaves the enclosing block where the byte is a character ending a token. */
	private static void emitStopAtTerminator(WasmWriter w, int byteSlot) {
		emitStopAtMacroCharacter(w, byteSlot);
		emitStopIf(w, byteSlot, ',');
	}

	/** The same but for the comma, which a number's digits may hold. */
	private static void emitStopAtMacroCharacter(WasmWriter w, int byteSlot) {
		getLocal(w, byteSlot);
		i32(w, '\''); // and the parentheses, the two behind it
		w.write(Instruction.I32_SUB);
		i32(w, 3);
		w.write(Instruction.I32_LT_U);
		brIf(w, 1);
		emitStopIf(w, byteSlot, '"');
		emitStopIf(w, byteSlot, ';');
		emitStopIf(w, byteSlot, '`');
	}

	private static void emitStopIf(WasmWriter w, int byteSlot, char ch) {
		getLocal(w, byteSlot);
		i32(w, ch);
		w.write(Instruction.I32_EQ);
		brIf(w, 1);
	}

	/**
	 * The {@code _read_expr} locals the {@code *read-base*} arm works in: the token, the
	 * scan, the accumulator, whether every digit is in the base, whether the digit run
	 * holds one, the slash's offset, one digit's value, the base and two references (the
	 * numerator, and the variable's value while it is read). The classifiers reuse their
	 * slots freely between attempts, and each starts by assigning them.
	 */
	private record ReadBaseSlots(int b, int start, int len, int pos, int neg, int acc, int inBase, int digits,
			int slash, int digit, int base, int numerator, int value) {
	}

	/**
	 * A {@code *read-base*} other than 10 (CLHS 2.3.1), over the upcased token: a
	 * rational in the base is that number, whatever else it spells ({@code 1E5} in base
	 * 16, {@code NIL} in base 36), and one that would be a decimal rational but holds a
	 * digit past the base leaves the enclosing block for the symbol path ({@code 102} in
	 * base 2). Every other token falls through to the decimal classifiers, which read its
	 * floats and trailing dots.
	 */
	private static void emitReadBaseArm(WasmWriter w, ReadCtx ctx, ReadBaseSlots s) {
		emitReadBaseNow(w, ctx.readBase(), s.value(), s.digit(), s.base());
		getLocal(w, s.base());
		i32(w, 10);
		w.write(Instruction.I32_NE);
		ifVoid(w);
		block(w); // not a rational: on to the decimal classifiers
		getLocal(w, s.start());
		setLocal(w, s.pos());
		i32(w, 0);
		setLocal(w, s.neg());
		i32(w, 1);
		setLocal(w, s.inBase());
		i32(w, 0);
		setLocal(w, s.digits());
		i32(w, -1);
		setLocal(w, s.slash());
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		setLocal(w, s.acc());
		emitNull(w);
		setLocal(w, s.numerator());
		// [sign]; an empty token cannot arrive, and a sign alone holds no digit
		getLocal(w, s.start());
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, s.b());
		getLocal(w, s.b());
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		setLocal(w, s.neg());
		getLocal(w, s.neg());
		getLocal(w, s.b());
		i32(w, '+');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		getLocal(w, s.pos());
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, s.pos());
		end(w);
		block(w);
		loop(w);
		getLocal(w, s.pos());
		getLocal(w, s.start());
		getLocal(w, s.len());
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, s.pos());
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, s.b());
		getLocal(w, s.b());
		i32(w, '/');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		// a second '/', or none of the numerator's digits ahead of it
		getLocal(w, s.slash());
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		getLocal(w, s.digits());
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_OR);
		brIf(w, 3);
		getLocal(w, s.pos());
		setLocal(w, s.slash());
		i32(w, 0);
		setLocal(w, s.digits());
		getLocal(w, s.acc());
		setLocal(w, s.numerator());
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		setLocal(w, s.acc());
		w.write(Instruction.ELSE);
		// the digit's value: 0-9, or A-Z (the token is upcased); nothing else is a digit
		// in any base
		getLocal(w, s.b());
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		setLocal(w, s.digit());
		getLocal(w, s.digit());
		i32(w, 9);
		w.write(Instruction.I32_GT_U);
		ifVoid(w);
		getLocal(w, s.b());
		i32(w, 'A');
		w.write(Instruction.I32_SUB);
		setLocal(w, s.digit());
		getLocal(w, s.digit());
		i32(w, 25);
		w.write(Instruction.I32_GT_U);
		brIf(w, 4);
		getLocal(w, s.digit());
		i32(w, 10);
		w.write(Instruction.I32_ADD);
		setLocal(w, s.digit());
		end(w);
		getLocal(w, s.digit());
		getLocal(w, s.base());
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x40);
		// past the base: only a decimal digit can still make the token a decimal shape
		getLocal(w, s.digit());
		i32(w, 10);
		w.write(Instruction.I32_GE_S);
		brIf(w, 4);
		i32(w, 0);
		setLocal(w, s.inBase());
		w.write(Instruction.ELSE);
		getLocal(w, s.acc());
		getLocal(w, s.base());
		getLocal(w, s.digit());
		call(w, WasmLispCompiler.FUNC_BIG_GROW);
		setLocal(w, s.acc());
		end(w);
		i32(w, 1);
		setLocal(w, s.digits());
		end(w);
		getLocal(w, s.pos());
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, s.pos());
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, s.digits());
		w.write(Instruction.I32_EQZ);
		brIf(w, 0);
		// the decimal shape, with a digit past the base: a symbol
		getLocal(w, s.inBase());
		w.write(Instruction.I32_EQZ);
		brIf(w, 2);
		getLocal(w, s.slash());
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, s.neg());
		ifVoid(w);
		getLocal(w, s.acc());
		call(w, WasmLispCompiler.FUNC_BIG_NEG);
		setLocal(w, s.acc());
		end(w);
		getLocal(w, s.acc());
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, s.acc());
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.REF_EQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgDivZero());
		end(w);
		getLocal(w, s.neg());
		ifVoid(w);
		getLocal(w, s.numerator());
		call(w, WasmLispCompiler.FUNC_BIG_NEG);
		setLocal(w, s.numerator());
		end(w);
		getLocal(w, s.numerator());
		getLocal(w, s.acc());
		call(w, WasmLispCompiler.FUNC_RAT_NEW);
		w.write(Instruction.RETURN);
		end(w); // not a rational
		end(w); // base != 10
	}

	// base = the radix a token reads in. A value no radix is reads as 10.
	private static void emitReadBaseNow(WasmWriter w, ReadBaseVar variable, int value, int scratch, int base) {
		emitReadBaseValue(w, variable, value);
		setLocal(w, value);
		i32(w, 10);
		setLocal(w, base);
		getLocal(w, value);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		ifVoid(w);
		getLocal(w, value);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		setLocal(w, scratch);
		getLocal(w, scratch);
		i32(w, Character.MIN_RADIX);
		w.write(Instruction.I32_GE_S);
		getLocal(w, scratch);
		i32(w, Character.MAX_RADIX);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, scratch);
		setLocal(w, base);
		end(w);
		end(w);
	}

	// Pushes the variable's current value: the task's binding when it has one, the module
	// global otherwise (WasmDynVars.emitRead, over a local of this function).
	private static void emitReadBaseValue(WasmWriter w, ReadBaseVar variable, int cell) {
		if (variable.taskGlobal() < 0) {
			w.write(Instruction.GET_GLOBAL);
			w.writeUnsignedLeb128(variable.global());
			return;
		}
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(variable.taskGlobal());
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, variable.taskSlot());
		arrayGet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, cell);
		getLocal(w, cell);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.writeRefType(true, Type.EQ);
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(variable.global());
		w.write(Instruction.ELSE);
		getLocal(w, cell);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(WasmLispCompiler.TYPE_CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CELL);
		w.writeUnsignedLeb128(0);
		end(w);
	}

	/**
	 * Emits the integer classifier/parser for the token at {@code [START, START+LEN)}. If
	 * the token is a valid signed integer (optional leading {@code -}, digits, grouping
	 * commas, optionally one trailing {@code .} as in {@code 5.}), pushes the value (an
	 * i31, boxed or limb integer -- {@code ACC} is the caller's tier-aware accumulator
	 * local, stepped through {@code _big_grow}) and returns from the function; otherwise
	 * falls through.
	 */
	private static void emitTryInteger(WasmWriter w, int BYTE, int START, int LEN, int POS, int NEG, int ACC, int VALID,
			int SAWDIGIT) {
		// POS = START ; VALID = 1 ; SAWDIGIT = 0 ; NEG = 0 ; ACC = 0
		getLocal(w, START);
		setLocal(w, POS);
		i32(w, 1);
		setLocal(w, VALID);
		i32(w, 0);
		setLocal(w, SAWDIGIT);
		i32(w, 0);
		setLocal(w, NEG);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		setLocal(w, ACC);
		// if len > 1 and byte[START]=='-': NEG=1; POS++
		getLocal(w, LEN);
		i32(w, 1);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		i32(w, 1);
		setLocal(w, NEG);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		end(w);
		end(w);
		// loop over [POS, START+LEN)
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		// b = mem[POS]
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		// if b < '0'
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		// not a digit; only ',' is allowed, and a '.' after the digits and last in the
		// token ("5.", "-5.": a decimal integer, CLHS 2.3.1)
		getLocal(w, BYTE);
		i32(w, ',');
		w.write(Instruction.I32_NE);
		ifVoid(w);
		getLocal(w, BYTE);
		i32(w, '.');
		w.write(Instruction.I32_EQ);
		getLocal(w, SAWDIGIT);
		w.write(Instruction.I32_AND);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		i32(w, 0);
		setLocal(w, VALID);
		end(w);
		end(w);
		w.write(Instruction.ELSE);
		// b >= '0'
		getLocal(w, BYTE);
		i32(w, '9');
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		i32(w, 0);
		setLocal(w, VALID);
		w.write(Instruction.ELSE);
		// digit
		i32(w, 1);
		setLocal(w, SAWDIGIT);
		getLocal(w, ACC);
		i32(w, 10);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_BIG_GROW);
		setLocal(w, ACC);
		end(w);
		end(w);
		// POS++
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// if VALID and SAWDIGIT: return (neg ? _big_neg(acc) : acc)
		getLocal(w, VALID);
		getLocal(w, SAWDIGIT);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, NEG);
		ifVoid(w);
		getLocal(w, ACC);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_BIG_NEG);
		setLocal(w, ACC);
		end(w);
		getLocal(w, ACC);
		w.write(Instruction.RETURN);
		end(w);
	}

	/**
	 * The {@code _read_expr} locals the float classifier works in: i32 {@code b} through
	 * {@code bits}, the exact integers {@code mant} (the token's digits past the i64
	 * range), {@code scaled} and {@code fact}, the i64 {@code mv} (the digits within it)
	 * and the f64 {@code fval}/{@code fpow}.
	 */
	private record FloatSlots(int b, int start, int len, int pos, int neg, int valid, int sawDigit, int sawDot,
			int sawE, int expVal, int expSgn, int expDigit, int mark, int scale, int k, int bits, int mant, int scaled,
			int fact, int mv, int fval, int fpow) {
	}

	// The exponent digits saturate here: far past any exponent a double can use, and
	// EXPVAL * 10 + 9 stays inside an i32.
	private static final int EXPONENT_CLAMP = 100_000_000;

	// A float token's digits accumulate in an i64 below this bound (MV * 10 + 9 stays
	// under 2^63), and as an exact integer past it.
	private static final long MANTISSA_I64_LIMIT = 100_000_000_000_000_000L;

	/**
	 * Emits the float classifier/parser for the token at {@code [START, START+LEN)}. A
	 * decimal float is an optional leading {@code -}, digits, at most one {@code .}, and
	 * at least one digit (e.g. {@code 1.0}, {@code -2.5}, {@code .5}; {@code 5.} is the
	 * integer {@code emitTryInteger} has already returned), plus an optional Common Lisp
	 * exponent suffix: one marker {@code e}/{@code s}/{@code f}/ {@code d}/{@code l}
	 * (either case), an optional sign, and at least one digit (e.g. {@code 1E5},
	 * {@code 1.5F3}, {@code .5E2}, {@code 1.E5}) -- the same grammar the frontend lexer's
	 * {@code exponentEndsAt} accepts, so {@code 1e}, {@code e5} and {@code 1.2.3} stay
	 * symbols here too. On a match, builds a {@link WasmLispCompiler#TYPE_FLOAT} struct
	 * and returns from the function; otherwise falls through. Integer tokens never reach
	 * here because the integer parser already returned for them, and a token with a
	 * {@code .} fails the integer parser (so it falls through to this classifier).
	 * <p>
	 * The value is the double nearest {@code mantissa * 10^k}, as the frontend's
	 * {@code Double.parseDouble} answers: the digits accumulate in an i64 while they fit
	 * and as an exact integer through {@code _big_grow} past that, {@code k} is the
	 * signed exponent less the fractional digit count, and the conversion rounds once. A
	 * mantissa within 2^53 and {@code |k| <= 22} is one f64 multiply or divide of two
	 * exact doubles; otherwise the exact {@code mantissa * 10^k}, or the unreduced ratio
	 * {@code mantissa / 10^-k}, goes through the correctly rounded {@code _rat_to_f64}
	 * (the reader already carries it for packed float arrays). The range guard of the
	 * prelude's {@code %decimal-double} answers infinity or zero from the mantissa's bit
	 * length before a huge exponent builds its power of ten.
	 */
	private static void emitTryFloat(WasmWriter w, FloatSlots slots) {
		final int BYTE = slots.b(), START = slots.start(), LEN = slots.len(), POS = slots.pos(), NEG = slots.neg(),
				VALID = slots.valid(), SAWDIGIT = slots.sawDigit(), SAWDOT = slots.sawDot(), SAWE = slots.sawE(),
				EXPVAL = slots.expVal(), EXPSGN = slots.expSgn(), EXPDIGIT = slots.expDigit(), MARK = slots.mark(),
				SCALE = slots.scale(), K = slots.k(), BITS = slots.bits(), MANT = slots.mant(), SCALED = slots.scaled(),
				FACT = slots.fact(), MV = slots.mv(), FVAL = slots.fval(), FPOW = slots.fpow();
		// POS = START ; VALID = 1 ; SAWDIGIT = 0 ; SAWDOT = 0 ; NEG = 0 ; SCALE = 0 (the
		// fractional digits seen) ; MV = 0, MANT = null (every digit: in the i64 MV
		// while it stays under 10^17, then as the exact integer MANT)
		// SAWE = 0 (the exponent marker has been consumed) ; EXPVAL = 0 (its digits,
		// clamped at EXPONENT_CLAMP) ; EXPSGN = 0 (0 none, 1 '+', 2 '-') ; EXPDIGIT = 0
		getLocal(w, START);
		setLocal(w, POS);
		i32(w, 1);
		setLocal(w, VALID);
		i32(w, 0);
		setLocal(w, SAWDIGIT);
		i32(w, 0);
		setLocal(w, SAWDOT);
		i32(w, 0);
		setLocal(w, NEG);
		i32(w, 0);
		setLocal(w, SAWE);
		i32(w, 0);
		setLocal(w, EXPVAL);
		i32(w, 0);
		setLocal(w, EXPSGN);
		i32(w, 0);
		setLocal(w, EXPDIGIT);
		i32(w, 0);
		setLocal(w, SCALE);
		i64(w, 0L);
		setLocal(w, MV);
		emitNull(w);
		setLocal(w, MANT);
		// if len > 1 and byte[START]=='-': NEG=1; POS++
		getLocal(w, LEN);
		i32(w, 1);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		i32(w, 1);
		setLocal(w, NEG);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		end(w);
		end(w);
		// loop over [POS, START+LEN)
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		// b = mem[POS]
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		getLocal(w, SAWE);
		ifVoid(w);
		// ---- past the exponent marker: digits, and a sign only directly after it ----
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_GE_S);
		getLocal(w, BYTE);
		i32(w, '9');
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		// EXPDIGIT = 1 ; EXPVAL = min(EXPVAL * 10 + digit, EXPONENT_CLAMP)
		i32(w, 1);
		setLocal(w, EXPDIGIT);
		getLocal(w, EXPVAL);
		i32(w, 10);
		w.write(Instruction.I32_MUL);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		setLocal(w, EXPVAL);
		getLocal(w, EXPVAL);
		i32(w, EXPONENT_CLAMP);
		w.write(Instruction.I32_GT_S);
		ifVoid(w);
		i32(w, EXPONENT_CLAMP);
		setLocal(w, EXPVAL);
		end(w);
		w.write(Instruction.ELSE);
		// a sign is part of the exponent only as its first character
		getLocal(w, EXPSGN);
		i32(w, 0);
		w.write(Instruction.I32_EQ);
		getLocal(w, EXPDIGIT);
		i32(w, 0);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		getLocal(w, BYTE);
		i32(w, '+');
		w.write(Instruction.I32_EQ);
		getLocal(w, BYTE);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		// EXPSGN = (b == '-') ? 2 : 1
		getLocal(w, BYTE);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, EXPSGN);
		w.write(Instruction.ELSE);
		// a second marker, a dot, a letter ("1E5X"): the whole token is a symbol
		i32(w, 0);
		setLocal(w, VALID);
		end(w);
		end(w);
		w.write(Instruction.ELSE);
		// ---- mantissa ----
		// if b == '.'
		getLocal(w, BYTE);
		i32(w, '.');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		// a second '.' invalidates the token
		getLocal(w, SAWDOT);
		ifVoid(w);
		i32(w, 0);
		setLocal(w, VALID);
		end(w);
		i32(w, 1);
		setLocal(w, SAWDOT);
		w.write(Instruction.ELSE);
		// if '0' <= b <= '9'
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_GE_S);
		getLocal(w, BYTE);
		i32(w, '9');
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		// digit
		i32(w, 1);
		setLocal(w, SAWDIGIT);
		getLocal(w, SAWDOT);
		ifVoid(w);
		// fractional digit: SCALE++
		getLocal(w, SCALE);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, SCALE);
		end(w);
		// MV = MV * 10 + digit while MANT is null and MV < 10^17 (no i64 overflow);
		// past that MANT = _int_new(MV) once, then MANT = MANT * 10 + digit
		getLocal(w, MANT);
		w.write(Instruction.REF_IS_NULL);
		getLocal(w, MV);
		i64(w, MANTISSA_I64_LIMIT);
		w.write(Instruction.I64_LT_U);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, MV);
		i64(w, 10L);
		w.write(Instruction.I64_MUL);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I64_EXTEND_U_I32);
		w.write(Instruction.I64_ADD);
		setLocal(w, MV);
		w.write(Instruction.ELSE);
		emitMantissaToRef(w, MV, MANT);
		getLocal(w, MANT);
		i32(w, 10);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		call(w, WasmLispCompiler.FUNC_BIG_GROW);
		setLocal(w, MANT);
		end(w);
		w.write(Instruction.ELSE);
		// a CL exponent marker? (b | 0x20) is compared against lowercase e/s/f/d/l, so
		// both spellings match without a separate upcase test
		getLocal(w, BYTE);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		setLocal(w, MARK);
		getLocal(w, MARK);
		i32(w, 'e');
		w.write(Instruction.I32_EQ);
		getLocal(w, MARK);
		i32(w, 's');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, MARK);
		i32(w, 'f');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, MARK);
		i32(w, 'd');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, MARK);
		i32(w, 'l');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		i32(w, 1);
		setLocal(w, SAWE);
		w.write(Instruction.ELSE);
		// a comma groups the integer part's digits
		getLocal(w, BYTE);
		i32(w, ',');
		w.write(Instruction.I32_EQ);
		setLocal(w, VALID);
		end(w);
		end(w);
		end(w);
		end(w);
		// an invalid byte decides the token is a symbol: stop before more digits grow
		// MANT (most symbols stop at their first byte)
		getLocal(w, VALID);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		// POS++
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// if VALID and SAWDIGIT and (SAWDOT or SAWE) and not(SAWS without EXPDIGIT):
		// scale and return TYPE_FLOAT(neg ? -FVAL : FVAL). An exponent alone qualifies
		// ("2E3" is a float with no '.'); a bare digit token never reaches here; a
		// marker that no exponent digit followed ("1E", "1.5E") is the symbol the
		// frontend reads it as.
		// VALID & SAWDIGIT & (SAWDOT | SAWE) & (!SAWE | EXPDIGIT) -- the ORs are built
		// BEFORE they are AND-ed, or the OR would swallow the earlier AND-term
		getLocal(w, SAWDOT);
		getLocal(w, SAWE);
		w.write(Instruction.I32_OR);
		getLocal(w, SAWE);
		i32(w, 0);
		w.write(Instruction.I32_EQ);
		getLocal(w, EXPDIGIT);
		w.write(Instruction.I32_OR);
		getLocal(w, VALID);
		getLocal(w, SAWDIGIT);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		emitDecimalToF64(w, EXPVAL, EXPSGN, SCALE, K, BITS, MANT, SCALED, FACT, MV, FPOW);
		setLocal(w, FVAL);
		// An s or f marker (MARK holds it lowercased once SAWE is set) is a
		// single-float: the binary32 nearest the double, as the frontend lexer reads it
		// (am.ik.rontolisp.Binary32).
		getLocal(w, SAWE);
		getLocal(w, MARK);
		i32(w, 's');
		w.write(Instruction.I32_EQ);
		getLocal(w, MARK);
		i32(w, 'f');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, FVAL);
		w.write(Instruction.F32_DEMOTE_F64);
		w.write(Instruction.F64_PROMOTE_F32);
		setLocal(w, FVAL);
		end(w);
		getLocal(w, NEG);
		ifVoid(w);
		getLocal(w, FVAL);
		w.write(Instruction.F64_NEG);
		setLocal(w, FVAL);
		end(w);
		getLocal(w, FVAL);
		structNew(w, WasmLispCompiler.TYPE_FLOAT);
		w.write(Instruction.RETURN);
		end(w);
	}

	/** Emits {@code if MANT is null: MANT = _int_new(MV)}. */
	private static void emitMantissaToRef(WasmWriter w, int MV, int MANT) {
		getLocal(w, MANT);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		getLocal(w, MV);
		call(w, WasmLispCompiler.FUNC_INT_NEW);
		setLocal(w, MANT);
		end(w);
	}

	/**
	 * Pushes the f64 nearest {@code mantissa * 10^k}: the non-negative mantissa is
	 * {@code MV} while {@code MANT} is null and the exact integer {@code MANT} once it is
	 * not; k is the signed exponent in {@code EXPVAL}/{@code EXPSGN} (zero without one)
	 * less {@code SCALE}. Clobbers {@code K}, {@code BITS}, {@code MANT}, {@code SCALED},
	 * {@code FACT} and {@code FPOW}.
	 */
	private static void emitDecimalToF64(WasmWriter w, int EXPVAL, int EXPSGN, int SCALE, int K, int BITS, int MANT,
			int SCALED, int FACT, int MV, int FPOW) {
		// K = (EXPSGN == 2 ? -EXPVAL : EXPVAL) - SCALE
		i32(w, 0);
		getLocal(w, EXPVAL);
		w.write(Instruction.I32_SUB);
		getLocal(w, EXPVAL);
		getLocal(w, EXPSGN);
		i32(w, 2);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.SELECT);
		getLocal(w, SCALE);
		w.write(Instruction.I32_SUB);
		setLocal(w, K);
		w.write(Instruction.BLOCK, 0x7C); // (result f64)
		// Exact operands: a mantissa within 2^53 and 10^|K| for |K| <= 22 are both
		// doubles, so one multiply or divide rounds once.
		getLocal(w, MANT);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		getLocal(w, MV);
		i64(w, 1L << 53);
		w.write(Instruction.I64_LE_U);
		getLocal(w, K);
		i32(w, 22);
		w.write(Instruction.I32_ADD);
		i32(w, 44);
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		// FPOW = 10^|K|, exact by repeated * 10.0
		w.write(Instruction.F64_CONST);
		w.writeF64(1.0);
		setLocal(w, FPOW);
		emitAbsInto(w, K, BITS);
		block(w);
		loop(w);
		getLocal(w, BITS);
		i32(w, 0);
		w.write(Instruction.I32_LE_S);
		brIf(w, 1);
		getLocal(w, FPOW);
		w.write(Instruction.F64_CONST);
		w.writeF64(10.0);
		w.write(Instruction.F64_MUL);
		setLocal(w, FPOW);
		getLocal(w, BITS);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, BITS);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, K);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x7C);
		getLocal(w, MV);
		w.write(Instruction.F64_CONVERT_S_I64);
		getLocal(w, FPOW);
		w.write(Instruction.F64_DIV);
		w.write(Instruction.ELSE);
		getLocal(w, MV);
		w.write(Instruction.F64_CONVERT_S_I64);
		getLocal(w, FPOW);
		w.write(Instruction.F64_MUL);
		end(w);
		br(w, 2);
		end(w);
		end(w);
		// BITS = integer-length(MANT); a zero mantissa is 0.0 at any exponent
		emitMantissaToRef(w, MV, MANT);
		getLocal(w, MANT);
		call(w, WasmLispCompiler.FUNC_BIG_INTLEN);
		call(w, WasmLispCompiler.FUNC_INT_VAL);
		w.write(Instruction.I32_WRAP_I64);
		setLocal(w, BITS);
		getLocal(w, BITS);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		w.write(Instruction.F64_CONST);
		w.writeF64(0.0);
		br(w, 1);
		end(w);
		// log10(MANT) lies in [(BITS - 1) * 0.30103, BITS * 0.30103): K plus the upper
		// bound at or under -325 is under half the smallest subnormal ...
		getLocal(w, K);
		w.write(Instruction.I64_EXTEND_S_I32);
		getLocal(w, BITS);
		w.write(Instruction.I64_EXTEND_U_I32);
		i64(w, 302L);
		w.write(Instruction.I64_MUL);
		i64(w, 999L);
		w.write(Instruction.I64_ADD);
		i64(w, 1000L);
		w.write(Instruction.I64_DIV_S);
		w.write(Instruction.I64_ADD);
		i64(w, -325L);
		w.write(Instruction.I64_LE_S);
		ifVoid(w);
		w.write(Instruction.F64_CONST);
		w.writeF64(0.0);
		br(w, 1);
		end(w);
		// ... and K plus the lower bound at or past 309 is past the largest double
		getLocal(w, K);
		w.write(Instruction.I64_EXTEND_S_I32);
		getLocal(w, BITS);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I64_EXTEND_U_I32);
		i64(w, 301L);
		w.write(Instruction.I64_MUL);
		i64(w, 1000L);
		w.write(Instruction.I64_DIV_S);
		w.write(Instruction.I64_ADD);
		i64(w, 309L);
		w.write(Instruction.I64_GE_S);
		ifVoid(w);
		w.write(Instruction.F64_CONST);
		w.writeF64(Double.POSITIVE_INFINITY);
		br(w, 1);
		end(w);
		// SCALED = K >= 0 ? MANT * 10^K : 10^-K
		getLocal(w, K);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		getLocal(w, MANT);
		setLocal(w, SCALED);
		w.write(Instruction.ELSE);
		i32(w, 1);
		i31New(w);
		setLocal(w, SCALED);
		end(w);
		emitAbsInto(w, K, BITS);
		emitTimesPow10(w, SCALED, BITS, FACT);
		getLocal(w, K);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.IF, 0x7C);
		getLocal(w, SCALED);
		call(w, WasmLispCompiler.FUNC_RAT_TO_F64);
		w.write(Instruction.ELSE);
		// the unreduced ratio MANT / 10^-K: _rat_to_f64 needs no gcd
		getLocal(w, MANT);
		getLocal(w, SCALED);
		WasmRatioRuntimeBuilder.emitNewRatio(w);
		call(w, WasmLispCompiler.FUNC_RAT_TO_F64);
		end(w);
		end(w); // result block
	}

	/** Emits {@code DST = |SRC|} for two i32 locals. */
	private static void emitAbsInto(WasmWriter w, int SRC, int DST) {
		i32(w, 0);
		getLocal(w, SRC);
		w.write(Instruction.I32_SUB);
		getLocal(w, SRC);
		getLocal(w, SRC);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		setLocal(w, DST);
	}

	/**
	 * Emits {@code X = X * 10^N} for the exact-integer local {@code X} by binary
	 * exponentiation ({@code FACT} runs through 10^(2^i)); counts the i32 local {@code N}
	 * down to zero. A power of ten past the i64 range is a limb product either way, and
	 * squaring takes about log2(N) of them where one {@code * 10} per digit took N.
	 */
	private static void emitTimesPow10(WasmWriter w, int X, int N, int FACT) {
		i32(w, 10);
		i31New(w);
		setLocal(w, FACT);
		block(w);
		loop(w);
		getLocal(w, N);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		getLocal(w, N);
		i32(w, 1);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, X);
		getLocal(w, FACT);
		call(w, WasmLispCompiler.FUNC_BIG_MUL);
		setLocal(w, X);
		end(w);
		getLocal(w, N);
		i32(w, 1);
		w.write(Instruction.I32_SHR_U);
		setLocal(w, N);
		getLocal(w, N);
		ifVoid(w);
		getLocal(w, FACT);
		getLocal(w, FACT);
		call(w, WasmLispCompiler.FUNC_BIG_MUL);
		setLocal(w, FACT);
		end(w);
		br(w, 0);
		end(w); // loop
		end(w); // block
	}

	private static void i64(WasmWriter w, long value) {
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(value);
	}

	/**
	 * Emits an inline reader for a {@code "..."} string literal (cursor at the opening
	 * quote). Assembles the string with surrounding {@code "} markers and processed
	 * {@code \n \t \\ \"} escapes in the reused heap scratch (HEAP is NOT advanced -- a
	 * stack pop), finalizes it into a fresh {@code $str_bytes} GC array via
	 * {@code _str_fresh}, and leaves the resulting {@code TYPE_STRING} struct on the
	 * stack.
	 */
	private static void emitReadString(WasmWriter w, int BYTE, int POS, int HPL, int ESC) {
		advanceCursor(w); // skip opening quote
		loadMem32(w, HEAP);
		setLocal(w, HPL);
		// the markers and, at most, the text left
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			getLocal(w, HPL);
			loadMem32(w, END_ADDR);
			w.write(Instruction.I32_ADD);
			loadMem32(w, CURSOR);
			w.write(Instruction.I32_SUB);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
		});
		// mem[hp] = '"'
		getLocal(w, HPL);
		i32(w, 0x22);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		i32(w, 1);
		setLocal(w, POS);
		block(w);
		loop(w);
		// if cursor >= end: stop (unterminated: the text ends before the closing quote)
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitMarkEof(w);
		br(w, 2); // break out of block
		end(w);
		curByte(w);
		setLocal(w, BYTE);
		// closing quote
		getLocal(w, BYTE);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		br(w, 2); // break out of block
		end(w);
		// escape
		getLocal(w, BYTE);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		// if cursor+1 < end: process escape
		loadMem32(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		advanceCursor(w); // consume backslash
		curByte(w);
		setLocal(w, ESC);
		advanceCursor(w); // consume escaped char
		emitEscapeWrite(w, ESC, POS, HPL);
		br(w, 2); // continue outer loop
		end(w);
		end(w);
		// plain byte
		getLocal(w, HPL);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		getLocal(w, BYTE);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		advanceCursor(w);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// closing quote marker
		getLocal(w, HPL);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		i32(w, 0x22);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		// HEAP is NOT advanced (a stack pop): _str_fresh copies the literal into a fresh
		// GC
		// array with a counter id, so the scratch (which sits above the reserved reader
		// input) is reused for the next datum. A read string literal is a runtime string.
		// push _str_fresh(hp, pos)
		getLocal(w, HPL);
		getLocal(w, POS);
		WasmEmitHelper.emitStrFreshCall(w);
	}

	/**
	 * Writes the translated escape byte(s) at {@code hp+pos} and advances {@code pos}.
	 */
	private static void emitEscapeWrite(WasmWriter w, int ESC, int POS, int HPL) {
		// 'n' -> 0x0A
		emitEscapeCase(w, ESC, POS, HPL, 'n', 0x0A);
		emitEscapeCase(w, ESC, POS, HPL, 't', 0x09);
		emitEscapeCase(w, ESC, POS, HPL, '\\', 0x5C);
		emitEscapeCase(w, ESC, POS, HPL, '"', 0x22);
		// default: write backslash then the escaped char
		getLocal(w, ESC);
		i32(w, 'n');
		w.write(Instruction.I32_EQ);
		getLocal(w, ESC);
		i32(w, 't');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, ESC);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, ESC);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_EQZ); // none of the known escapes
		ifVoid(w);
		emitStoreByteConst(w, HPL, POS, 0x5C);
		emitStoreByteLocal(w, HPL, POS, ESC);
		end(w);
	}

	private static void emitEscapeCase(WasmWriter w, int ESC, int POS, int HPL, char esc, int translated) {
		getLocal(w, ESC);
		i32(w, esc);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitStoreByteConst(w, HPL, POS, translated);
		end(w);
	}

	private static void emitStoreByteConst(WasmWriter w, int HPL, int POS, int value) {
		getLocal(w, HPL);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		i32(w, value);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
	}

	private static void emitStoreByteLocal(WasmWriter w, int HPL, int POS, int byteSlot) {
		getLocal(w, HPL);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		getLocal(w, byteSlot);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
	}

	/**
	 * Sets {@code isDot} to whether the cursor, which the caller has moved past
	 * whitespace, is at a {@code .} token: followed by a delimiter or the end of input,
	 * so a symbol or float containing {@code .} is not one. Leaves {@code isDot} alone (0
	 * from the function's entry) when it is not.
	 */
	private static void emitDotTokenTest(WasmWriter w, ReadCtx ctx, int ch2, int isDot) {
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		curByte(w);
		i32(w, '.');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		// ch2 = the byte after '.', with end-of-input treated as a delimiter
		i32(w, 32);
		setLocal(w, ch2);
		loadMem32(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		loadMem32(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, ch2);
		end(w);
		// isdot = ch2 <= 32 || ch2 in { ')' '(' '\'' '"' ';' }
		getLocal(w, ch2);
		i32(w, 32);
		w.write(Instruction.I32_LE_S);
		for (char delimiter : new char[] { ')', '(', '\'', '"', ';' }) {
			getLocal(w, ch2);
			i32(w, delimiter);
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_OR);
		}
		setLocal(w, isDot);
		end(w);
		end(w);
	}

	// === _read_list() -> value ===

	static byte[] buildReadListBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// ref locals: HEAD=0, LAST=1 (the last cell), CELL=2 ; i32 locals: ISDOT=3,
		// CH2=4.
		// A loop over the elements, so a list's length costs no stack: only its nesting
		// does.
		w.write(2);
		w.write(3);
		w.writeRefType(true, Type.EQ);
		w.write(2);
		w.write(Type.I32);
		final int HEAD = 0, LAST = 1, CELL = 2, ISDOT = 3, CH2 = 4;

		loop(w);
		emitSkipWs(w, ctx);
		// if cursor >= end: the text ends before the list's ')'
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitMarkEof(w);
		getLocal(w, HEAD);
		w.write(Instruction.RETURN);
		end(w);
		// if byte == ')': consume, return the list
		curByte(w);
		i32(w, ')');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		getLocal(w, HEAD);
		w.write(Instruction.RETURN);
		end(w);
		// Dotted pair: a standalone '.' token (followed by a delimiter or the end of
		// input) puts the next datum directly in the final cdr, mirroring the
		// compile-time reader: (a . b). Symbols and floats containing '.' are
		// untouched.
		emitDotTokenTest(w, ctx, CH2, ISDOT);
		getLocal(w, ISDOT);
		ifVoid(w);
		// A '.' token ahead of every element has no car to be the cdr of.
		getLocal(w, LAST);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		emitRecordError(w, ReadFailure.NOTHING_BEFORE_DOT);
		emitNull(w);
		w.write(Instruction.RETURN);
		end(w);
		advanceCursor(w);
		getLocal(w, LAST);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_EXPR);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		emitSkipWs(w, ctx);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		curByte(w);
		i32(w, ')');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		w.write(Instruction.ELSE);
		// a second object where the dotted list's ')' was due
		emitRecordError(w, ReadFailure.MORE_THAN_ONE_AFTER_DOT);
		end(w);
		w.write(Instruction.ELSE);
		// the text ends before the dotted list's ')'
		emitMarkEof(w);
		end(w);
		getLocal(w, HEAD);
		w.write(Instruction.RETURN);
		end(w);
		// cell = cons(_read_expr, nil), linked behind the last one
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_EXPR);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		setLocal(w, CELL);
		getLocal(w, LAST);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		getLocal(w, CELL);
		setLocal(w, HEAD);
		w.write(Instruction.ELSE);
		getLocal(w, LAST);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, CELL);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		end(w);
		getLocal(w, CELL);
		setLocal(w, LAST);
		br(w, 0);
		end(w); // loop
		// the loop only leaves through a return
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits the ratio classifier for the token at {@code [START, START+LEN)}: an optional
	 * leading {@code -}, digits (with grouping commas), exactly one {@code /}, then
	 * digits. Each side accumulates in a tier-aware exact integer ({@code NUM} and
	 * {@code DEN} are ref locals stepped through {@code _big_grow}, like the integer
	 * classifier's), so a side past the fixnum range reads exactly. On a match builds the
	 * ratio through {@code FUNC_RAT_NEW} (normalization and the den==1 integer demotion
	 * come free) and returns from the function; any token the pattern rejects falls
	 * through to the next classifier. A literal zero denominator signals like the
	 * frontend.
	 */
	private static void emitTryRatio(WasmWriter w, ReadCtx ctx, int BYTE, int START, int LEN, int POS, int NEG, int NUM,
			int NUMD, int DEND, int SI, int DEN) {
		block(w); // the "not a ratio" bail-out target
		// find the single '/'
		i32(w, -1);
		setLocal(w, SI);
		getLocal(w, START);
		setLocal(w, POS);
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, '/');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		// a second '/' invalidates the token
		getLocal(w, SI);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		brIf(w, 3);
		getLocal(w, POS);
		setLocal(w, SI);
		end(w);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // scan loop
		end(w); // scan block
		getLocal(w, SI);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		brIf(w, 0); // no '/': not a ratio
		// numerator [START(+1 for '-'), SI)
		i32(w, 0);
		setLocal(w, NEG);
		i32(w, 0);
		setLocal(w, NUMD);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		setLocal(w, NUM);
		getLocal(w, START);
		setLocal(w, POS);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		i32(w, 1);
		setLocal(w, NEG);
		getLocal(w, START);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		end(w);
		getLocal(w, POS);
		getLocal(w, SI);
		w.write(Instruction.I32_GE_S);
		brIf(w, 0); // empty numerator
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, SI);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, ',');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 1); // continue the numerator loop
		end(w);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_LT_S);
		brIf(w, 2); // not a digit: not a ratio
		getLocal(w, BYTE);
		i32(w, '9');
		w.write(Instruction.I32_GT_S);
		brIf(w, 2);
		i32(w, 1);
		setLocal(w, NUMD);
		getLocal(w, NUM);
		i32(w, 10);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		call(w, WasmLispCompiler.FUNC_BIG_GROW);
		setLocal(w, NUM);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // numerator loop
		end(w); // numerator block
		getLocal(w, NUMD);
		w.write(Instruction.I32_EQZ);
		brIf(w, 0);
		// denominator (SI, START+LEN)
		getLocal(w, SI);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		i32(w, 0);
		setLocal(w, DEND);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		setLocal(w, DEN);
		getLocal(w, POS);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 0); // empty denominator
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, START);
		getLocal(w, LEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_LT_S);
		brIf(w, 2);
		getLocal(w, BYTE);
		i32(w, '9');
		w.write(Instruction.I32_GT_S);
		brIf(w, 2);
		i32(w, 1);
		setLocal(w, DEND);
		getLocal(w, DEN);
		i32(w, 10);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		call(w, WasmLispCompiler.FUNC_BIG_GROW);
		setLocal(w, DEN);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		br(w, 0);
		end(w); // denominator loop
		end(w); // denominator block
		getLocal(w, DEND);
		w.write(Instruction.I32_EQZ);
		brIf(w, 0);
		// a valid ratio token: a zero denominator signals, like the frontend (a
		// canonical zero is the i31 0)
		getLocal(w, DEN);
		i32(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.REF_EQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgDivZero());
		end(w);
		getLocal(w, NEG);
		ifVoid(w);
		getLocal(w, NUM);
		call(w, WasmLispCompiler.FUNC_BIG_NEG);
		setLocal(w, NUM);
		end(w);
		getLocal(w, NUM);
		getLocal(w, DEN);
		call(w, WasmLispCompiler.FUNC_RAT_NEW);
		w.write(Instruction.RETURN);
		end(w); // bail-out block
	}

	// === _read_str(str) -> the first datum of the text ===

	/**
	 * Builds the {@code _read_str(str)} function body, {@code read-from-string}'s parse:
	 * points the reader's cursor and end at the string's text and parses one datum. The
	 * bytes are staged at {@code HEAP_PTR} and the staging is RESERVED for the parse, so
	 * the symbols it interns and the strings it builds stack above the text still unread.
	 * The parse over, the staging is popped, unless a name the intern pool had not seen
	 * lies above it. The bytes stay as they are until the next allocation, which
	 * {@code %read-from-string-end} counts on.
	 * @return the function body bytes (signature
	 * {@code ((ref null eq)) -> (ref null eq)})
	 */
	static byte[] buildReadStrBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// param: STR=0 (ref) ; i32 locals: START=1, TOP=2
		w.write(1);
		w.write(2);
		w.write(Type.I32);
		final int STR = 0, START = 1, TOP = 2;
		// start = HEAP_PTR ; top = start + _str_to_mem(str, start), the quotes included
		loadMem32(w, HEAP);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(START);
		getLocal(w, STR);
		getLocal(w, START);
		WasmEmitHelper.emitStrToMemCall(w);
		w.write(Instruction.I32_ADD);
		setLocal(w, TOP);
		storeMem32(w, CURSOR, () -> {
			getLocal(w, START);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
		});
		storeMem32(w, END_ADDR, () -> {
			getLocal(w, TOP);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
		});
		storeMem32(w, WasmLispCompiler.READ_FAIL_ADDR, () -> i32(w, 0));
		storeMem32(w, HEAP, () -> getLocal(w, TOP));
		call(w, WasmLispCompiler.FUNC_READ_EXPR);
		emitPopText(w, START, TOP);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// Gives a text's staging back, unless a name was interned above it.
	private static void emitPopText(WasmWriter w, int start, int top) {
		loadMem32(w, HEAP);
		getLocal(w, top);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		storeMem32(w, HEAP, () -> getLocal(w, start));
		end(w);
	}

	// === _load(path) -> t, nil, or the text left ===

	/**
	 * Opens the file named by the {@code path} string value via WASI {@code path_open}
	 * (resolved against the preopen table -- a relative path against the first preopened
	 * directory, fd 3, an absolute one against the preopen whose name is its longest
	 * prefix; {@code WasmIoRuntimeBuilder.emitDirFdAndPath}), reads it into the heap and
	 * closes it, then parses and evaluates each top-level datum in the global
	 * environment. A form may read or load itself, so where the text goes on is a local's
	 * while one runs. The text is popped behind the last form, unless a name the intern
	 * pool had not seen lies above it. Returns {@code t}, or nil when the file could not
	 * be opened or read (a directory opens), or, as a string, the text from the first
	 * datum on that this parse records a {@link ReadFailure} for: {@code %load-source}
	 * reads on there. In a program that can change a readtable that is the whole text.
	 */
	static byte[] buildLoadBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// param: PATH=0 (ref) ; i32 locals: OFF=1, PLEN=2, TOP=3, ERRNO=4, NEXT=5
		w.write(1);
		w.write(5);
		w.write(Type.I32);
		final int PATH = 0, OFF = 1, PLEN = 2, TOP = 3, ERRNO = 4, NEXT = 5;
		final int IOV = WasmLispCompiler.IOV_OFFSET;
		final int NWRITTEN = WasmLispCompiler.NWRITTEN_OFFSET;
		final int FD_ADDR = WasmLispCompiler.READ_FD_ADDR;

		// The path bytes live on the GC heap: copy them into linear scratch at HEAP_PTR
		// and ADVANCE HEAP_PTR over them for the duration of path_open (popped back
		// right after, so the file read below reuses the same scratch base): under
		// --component the adapter's first open lifts the preopen directory list through
		// cabi_realloc, which allocates at HEAP_PTR -- an un-advanced staging would be
		// overwritten before path_open reads it. off = HEAP_PTR ; plen =
		// _str_to_mem(path, off) - 2.
		loadMem32(w, HEAP);
		setLocal(w, OFF);
		getLocal(w, PATH);
		getLocal(w, OFF);
		WasmEmitHelper.emitStrToMemCall(w);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		setLocal(w, PLEN);
		// HEAP_PTR = align8(off + plen + 2)
		i32(w, HEAP);
		getLocal(w, OFF);
		getLocal(w, PLEN);
		w.write(Instruction.I32_ADD);
		i32(w, 2 + 7);
		w.write(Instruction.I32_ADD);
		i32(w, -8);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		// path_open(dirfd/dirflags/path_ptr/path_len from
		// WasmIoRuntimeBuilder.emitDirFdAndPath -- which resolves the staged path against
		// the preopen table, so an ABSOLUTE path (a merge against *load-truename*,
		// asdf:system-relative-pathname) loads here too, oflags=0,
		// fs_rights_base=FD_READ(2), fs_rights_inheriting=0, fdflags=0, fd_out=FD_ADDR)
		WasmIoRuntimeBuilder.emitDirFdAndPath(w, OFF, PLEN);
		i32(w, 0);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(2);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(0);
		i32(w, 0);
		i32(w, FD_ADDR);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_PATH_OPEN);
		setLocal(w, ERRNO);
		// pop the staged path ; next = top = off + 1, a byte left in front of the text
		i32(w, HEAP);
		getLocal(w, OFF);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, OFF);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(NEXT);
		setLocal(w, TOP);
		getLocal(w, ERRNO);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// read the whole file at off, a block at a time, the memory grown for each; an
		// errno ends it, NWRITTEN then saying nothing
		loop(w);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			getLocal(w, TOP);
			i32(w, LOAD_BLOCK_BYTES);
			w.write(Instruction.I32_ADD);
		});
		// iov = (top, LOAD_BLOCK_BYTES)
		i32(w, IOV);
		getLocal(w, TOP);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		i32(w, IOV + 4);
		i32(w, LOAD_BLOCK_BYTES);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		// errno = fd_read(fd, IOV, 1, NWRITTEN)
		loadMem32(w, FD_ADDR);
		i32(w, IOV);
		i32(w, 1);
		i32(w, NWRITTEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_FD_READ);
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(ERRNO);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// top += nread ; nread == 0 is the end of the file
		getLocal(w, TOP);
		loadMem32(w, NWRITTEN);
		w.write(Instruction.I32_ADD);
		setLocal(w, TOP);
		loadMem32(w, NWRITTEN);
		brIf(w, 1);
		end(w); // if
		end(w); // loop
		loadMem32(w, FD_ADDR);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_FD_CLOSE);
		w.write(Instruction.DROP);
		end(w); // if
		// the errno of the open or of the read: return nil
		getLocal(w, ERRNO);
		ifVoid(w);
		emitNull(w);
		w.write(Instruction.RETURN);
		end(w);
		// advance heap pointer past the file content, and a byte more, so parsed strings
		// allocate after it ; top = that address
		add(w, TOP, 1);
		i32(w, HEAP);
		getLocal(w, TOP);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		if (ctx.readtables()) {
			emitTextLeft(w, OFF, NEXT, TOP);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		// parse + eval each top-level datum
		block(w);
		loop(w);
		// cursor = next ; end = top - 1 ; what a form read left there is its own
		storeMem32(w, CURSOR, () -> getLocal(w, NEXT));
		storeMem32(w, END_ADDR, () -> {
			getLocal(w, TOP);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
		});
		storeMem32(w, WasmLispCompiler.READ_FAIL_ADDR, () -> i32(w, 0));
		emitSkipWs(w, ctx);
		loadMem32(w, WasmLispCompiler.READ_FAIL_ADDR);
		brIf(w, 1);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_EXPR);
		loadMem32(w, WasmLispCompiler.READ_FAIL_ADDR);
		brIf(w, 1);
		loadMem32(w, CURSOR);
		setLocal(w, NEXT);
		emitNull(w); // env = null (global)
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_EVAL);
		w.write(Instruction.DROP);
		br(w, 0);
		end(w); // loop
		end(w); // block
		loadMem32(w, WasmLispCompiler.READ_FAIL_ADDR);
		ifVoid(w);
		emitTextLeft(w, OFF, NEXT, TOP);
		w.write(Instruction.RETURN);
		end(w);
		emitPopText(w, OFF, TOP);
		// return t -- the cached symbol t from _t_sym, the same instance every
		// other true result uses, NOT the i31 1 (the interpreter's load answers t)
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_T_SYM);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// Pushes the text from next to the byte before top as a string, whose markers go over
	// the byte on either side of it, and gives the text's own bytes back.
	private static void emitTextLeft(WasmWriter w, int start, int next, int top) {
		getLocal(w, next);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, '"');
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, top);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, '"');
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, next);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		getLocal(w, top);
		getLocal(w, next);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrFreshCall(w);
		emitPopText(w, start, top);
	}

	// === the # dispatch helper bodies ===

	/** {@code () -> eqref} stub for an unused reader helper. */
	static byte[] buildRdEqrefStub() {
		return refNullStub();
	}

	/** {@code ... -> i32} stub for an unused reader helper. */
	static byte[] buildRdI32Stub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		i32(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_token () -> (i32, i32): scans the maximal symbol-char run from the cursor,
	// upcasing a-z bytes in place (uppercase-canonical), and returns the start offset;
	// the end is the cursor. The second result says what colons the name holds: bit 0 an
	// escaped one, bit 1 a package marker (CLHS 2.3.5: only an unescaped colon is one).
	//
	// A token holding an escape (CLHS 2.1.4.6, 2.1.4.7) leaves only its name, its escaped
	// characters as they are: each escape shrinks the token, so its name ends at the
	// cursor and starts past where the scan did, which is how a caller tells it from a
	// token with none.
	static byte[] buildRdTokenBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		boolean readBase = ctx.readBase().global() >= 0;
		w.write(readBase ? 2 : 1);
		w.write(readBase ? 7 : 5);
		w.write(Type.I32);
		if (readBase) {
			w.write(1);
			w.writeRefType(true, Type.EQ);
		}
		// SEEN: 1 behind nothing but a sign and digits, 2 and up behind anything else
		final int START = 0, BYTE = 1, WR = 2, COLONS = 3, SEEN = 4, SCRATCH = 5, BASE = 6, VALUE = 7;
		loadMem32(w, CURSOR);
		setLocal(w, START);
		getLocal(w, START);
		setLocal(w, WR);
		block(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		// whitespace is 9..32 (the skipper's); the bytes below are constituents but
		// Backspace, which stops the scan like Rubout for _read_expr to refuse
		curByte(w);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, 8);
		w.write(Instruction.I32_SUB);
		i32(w, 24);
		w.write(Instruction.I32_LE_U);
		brIf(w, 1);
		emitStopAtMacroCharacter(w, BYTE);
		emitStopIf(w, BYTE, (char) 0x7F);
		// a comma ends the token too, unless it groups the digits of a decimal integer
		// part: as the frontend's readNumber, between two digits behind nothing but a
		// sign
		// and digits
		getLocal(w, BYTE);
		i32(w, ',');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, SEEN);
		i32(w, 1);
		w.write(Instruction.I32_NE);
		brIf(w, 2);
		cursorPlusLtEnd(w, 1);
		w.write(Instruction.I32_EQZ);
		brIf(w, 2);
		byteAtCursorPlus(w, 1);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		i32(w, 10);
		w.write(Instruction.I32_GE_U);
		brIf(w, 2);
		if (readBase) {
			emitReadBaseNow(w, ctx.readBase(), VALUE, SCRATCH, BASE);
			getLocal(w, BASE);
			i32(w, 10);
			w.write(Instruction.I32_NE);
			brIf(w, 2);
		}
		w.write(Instruction.ELSE);
		// a digit sets 1, a sign where the token starts nothing, any other byte 2
		getLocal(w, SEEN);
		i32(w, 1);
		i32(w, 2);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		i32(w, 10);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		i32(w, 0);
		getLocal(w, BYTE);
		i32(w, '+');
		w.write(Instruction.I32_NE);
		getLocal(w, BYTE);
		i32(w, '-');
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_AND);
		loadMem32(w, CURSOR);
		getLocal(w, START);
		w.write(Instruction.I32_NE);
		w.write(Instruction.I32_OR);
		w.write(Instruction.SELECT);
		w.write(Instruction.I32_OR);
		setLocal(w, SEEN);
		end(w);
		advanceCursor(w);
		// \c: c as it is
		getLocal(w, BYTE);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitTokenEscapedByte(w, BYTE, WR, COLONS, 2);
		br(w, 1);
		end(w);
		// |...|: every byte up to the next bar as it is, \c inside it too
		getLocal(w, BYTE);
		i32(w, '|');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitMarkEof(w);
		br(w, 4);
		end(w);
		curByte(w);
		setLocal(w, BYTE);
		advanceCursor(w);
		getLocal(w, BYTE);
		i32(w, '|');
		w.write(Instruction.I32_EQ);
		brIf(w, 2);
		getLocal(w, BYTE);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitTokenEscapedByte(w, BYTE, WR, COLONS, 4);
		br(w, 1);
		end(w);
		emitTokenStore(w, BYTE, WR, COLONS, 1);
		br(w, 0);
		end(w); // bars loop
		end(w);
		// upcase a-z
		getLocal(w, BYTE);
		i32(w, 'a');
		w.write(Instruction.I32_GE_S);
		getLocal(w, BYTE);
		i32(w, 'z');
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, BYTE);
		i32(w, 32);
		w.write(Instruction.I32_SUB);
		setLocal(w, BYTE);
		end(w);
		emitTokenStore(w, BYTE, WR, COLONS, 2);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// an escape shrank the token: the name moves up to end at the cursor
		getLocal(w, WR);
		loadMem32(w, CURSOR);
		w.write(Instruction.I32_NE);
		ifVoid(w);
		loadMem32(w, CURSOR);
		getLocal(w, WR);
		getLocal(w, START);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_SUB);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		getLocal(w, START);
		getLocal(w, WR);
		getLocal(w, START);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00, 0x00);
		getLocal(w, BYTE);
		setLocal(w, START);
		end(w);
		getLocal(w, START);
		getLocal(w, COLONS);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** The body of an unused {@code _rd_token}: {@code () -> (i32, i32)}. */
	static byte[] buildRdTokenStub() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		i32(w, 0);
		i32(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits {@code *wr++ = byte} of a token's name, setting {@code colon} in COLONS for a
	 * colon.
	 */
	private static void emitTokenStore(WasmWriter w, int BYTE, int WR, int COLONS, int colon) {
		getLocal(w, WR);
		getLocal(w, BYTE);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, WR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, WR);
		getLocal(w, COLONS);
		getLocal(w, BYTE);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		i32(w, colon);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_OR);
		setLocal(w, COLONS);
	}

	/**
	 * Emits the byte a single escape takes into a token's name; the text running out
	 * there ends the scan with the end-of-file record.
	 * @param leave the {@code br} depth out of the scan from inside the emitted
	 * {@code if}
	 */
	private static void emitTokenEscapedByte(WasmWriter w, int BYTE, int WR, int COLONS, int leave) {
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitMarkEof(w);
		br(w, leave + 1);
		end(w);
		curByte(w);
		setLocal(w, BYTE);
		advanceCursor(w);
		emitTokenStore(w, BYTE, WR, COLONS, 1);
	}

	// _rd_memeq (a, b, len) -> i32: byte-range equality.
	static byte[] buildRdMemeqBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(1);
		w.write(1);
		w.write(Type.I32);
		final int A = 0, B = 1, LEN = 2, K = 3;
		i32(w, 0);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, LEN);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, A);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		getLocal(w, B);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		w.write(Instruction.I32_NE);
		ifVoid(w);
		i32(w, 0);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		i32(w, 1);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_charlit () -> value: cursor just past "#\". The first character (a full UTF-8
	// code point) is taken literally; a letter (or any non-ASCII lead) starts a name
	// scan; a token of exactly one character is that character verbatim; a longer token
	// resolves through the case-insensitive name table.
	static byte[] buildRdCharlitBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(1);
		w.write(8);
		w.write(Type.I32);
		final int FIRST = 0, K = 1, START = 2, BYTE = 3, B0 = 4, IDX = 5, NOFF = 6, NLEN = 7;
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitEofReturn(w);
		end(w);
		loadMem32(w, CURSOR);
		setLocal(w, START);
		curByte(w);
		setLocal(w, B0);
		// decode the first UTF-8 code point into FIRST, its byte length into K
		getLocal(w, B0);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, B0);
		setLocal(w, FIRST);
		i32(w, 1);
		setLocal(w, K);
		w.write(Instruction.ELSE);
		getLocal(w, B0);
		i32(w, 0xE0);
		w.write(Instruction.I32_AND);
		i32(w, 0xC0);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, B0);
		i32(w, 0x1F);
		w.write(Instruction.I32_AND);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		byteAtCursorPlus(w, 1);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		setLocal(w, FIRST);
		i32(w, 2);
		setLocal(w, K);
		w.write(Instruction.ELSE);
		getLocal(w, B0);
		i32(w, 0xF0);
		w.write(Instruction.I32_AND);
		i32(w, 0xE0);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, B0);
		i32(w, 0x0F);
		w.write(Instruction.I32_AND);
		i32(w, 12);
		w.write(Instruction.I32_SHL);
		byteAtCursorPlus(w, 1);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		byteAtCursorPlus(w, 2);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		setLocal(w, FIRST);
		i32(w, 3);
		setLocal(w, K);
		w.write(Instruction.ELSE);
		getLocal(w, B0);
		i32(w, 0x07);
		w.write(Instruction.I32_AND);
		i32(w, 18);
		w.write(Instruction.I32_SHL);
		byteAtCursorPlus(w, 1);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 12);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		byteAtCursorPlus(w, 2);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		w.write(Instruction.I32_OR);
		byteAtCursorPlus(w, 3);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		setLocal(w, FIRST);
		i32(w, 4);
		setLocal(w, K);
		end(w);
		end(w);
		end(w);
		// cursor += K (the first character is consumed literally)
		storeMem32(w, CURSOR, () -> {
			loadMem32(w, CURSOR);
			getLocal(w, K);
			w.write(Instruction.I32_ADD);
		});
		// only a letter (or non-ASCII lead) starts a name scan
		getLocal(w, B0);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		i32(w, 'a');
		w.write(Instruction.I32_SUB);
		i32(w, 26);
		w.write(Instruction.I32_LT_U);
		getLocal(w, B0);
		i32(w, 0x80);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		getLocal(w, FIRST);
		structNew(w, WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.RETURN);
		end(w);
		// scan the rest of the name (the frontend's isSymbolChar set)
		block(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		curByte(w);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, 32);
		w.write(Instruction.I32_LE_S);
		brIf(w, 1);
		emitStopAtTerminator(w, BYTE);
		advanceCursor(w);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// a single-character token is that character verbatim (B0 becomes the length)
		loadMem32(w, CURSOR);
		getLocal(w, START);
		w.write(Instruction.I32_SUB);
		setLocal(w, B0); // token length
		getLocal(w, B0);
		getLocal(w, K);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, FIRST);
		structNew(w, WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.RETURN);
		end(w);
		// name table scan, case-insensitive (b | 0x20 folds ASCII letters)
		i32(w, 0);
		setLocal(w, IDX);
		block(w);
		loop(w);
		getLocal(w, IDX);
		i32(w, ctx.charNamesCount());
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		// NOFF/NLEN from the table
		getLocal(w, IDX);
		i32(w, 12);
		w.write(Instruction.I32_MUL);
		i32(w, ctx.charNamesBase());
		w.write(Instruction.I32_ADD);
		setLocal(w, NOFF); // the entry address, fields read off it below
		getLocal(w, NOFF);
		i32(w, 4);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, NLEN);
		getLocal(w, NLEN);
		getLocal(w, B0);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		// compare bytes case-insensitively
		i32(w, 0);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, NLEN);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		// matched: box the code point
		getLocal(w, NOFF);
		i32(w, 8);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		structNew(w, WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, START);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		getLocal(w, NOFF);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_NE);
		brIf(w, 1); // not this name
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // compare loop
		end(w); // compare block
		end(w); // if NLEN == token length
		getLocal(w, IDX);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, IDX);
		br(w, 0);
		end(w); // name loop
		end(w); // name block
		// U and hex digits, with a + between (the name char-name answers for a character
		// with no other) or without; K = the first digit
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x01);
		i32(w, '+');
		w.write(Instruction.I32_EQ);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		getLocal(w, K);
		getLocal(w, B0);
		w.write(Instruction.I32_LT_S);
		getLocal(w, START);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		i32(w, 'u');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		i32(w, 0);
		setLocal(w, FIRST);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, B0);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		getLocal(w, FIRST);
		structNew(w, WasmLispCompiler.TYPE_CHAR);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, START);
		getLocal(w, K);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		// IDX = the digit's value: 0-9, then a-f / A-F folded by | 0x20
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		setLocal(w, IDX);
		getLocal(w, IDX);
		i32(w, 9);
		w.write(Instruction.I32_GT_U);
		ifVoid(w);
		getLocal(w, BYTE);
		i32(w, 0x20);
		w.write(Instruction.I32_OR);
		i32(w, 'a' - 10);
		w.write(Instruction.I32_SUB);
		setLocal(w, IDX);
		getLocal(w, IDX);
		i32(w, 10);
		w.write(Instruction.I32_SUB);
		i32(w, 5);
		w.write(Instruction.I32_GT_U);
		brIf(w, 3); // no hex digit
		end(w);
		getLocal(w, FIRST);
		i32(w, 4);
		w.write(Instruction.I32_SHL);
		getLocal(w, IDX);
		w.write(Instruction.I32_OR);
		setLocal(w, FIRST);
		getLocal(w, FIRST);
		i32(w, Character.MAX_CODE_POINT);
		w.write(Instruction.I32_GT_U);
		brIf(w, 2);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		end(w);
		emitErr(w, ctx, ctx.msgCharName());
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * {@code _rd_radix(radix) -> value}: the cursor just past {@code #x}, {@code #o},
	 * {@code #b} or {@code #nR}. The token up to the next delimiter is a rational in the
	 * radix -- {@code [sign] digits [/ digits]}, CLHS 2.4.8.7-10 -- or an error.
	 */
	static byte[] buildRdRadixBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(8);
		w.write(Type.I32);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		final int RADIX = 0, NEG = 1, END = 2, BYTE = 3, DV = 4, POS = 5, DIGITS = 6, SLASH = 7, START = 8, ACC = 9,
				NUM = 10;
		loadMem32(w, CURSOR);
		setLocal(w, START);
		// the token: up to whitespace or a terminating macro character
		block(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		curByte(w);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, 32);
		w.write(Instruction.I32_LE_S);
		brIf(w, 1);
		emitStopAtTerminator(w, BYTE);
		advanceCursor(w);
		br(w, 0);
		end(w); // loop
		end(w); // block
		loadMem32(w, CURSOR);
		setLocal(w, END);
		i32(w, 0);
		setLocal(w, NEG);
		i32(w, 0);
		setLocal(w, DIGITS);
		i32(w, 0);
		setLocal(w, SLASH);
		i32(w, 0);
		i31New(w);
		setLocal(w, ACC);
		i32(w, 0);
		i31New(w);
		setLocal(w, NUM);
		getLocal(w, START);
		setLocal(w, POS);
		// an optional sign
		getLocal(w, POS);
		getLocal(w, END);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		getLocal(w, BYTE);
		i32(w, '+');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		getLocal(w, BYTE);
		i32(w, '-');
		w.write(Instruction.I32_EQ);
		setLocal(w, NEG);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		end(w);
		end(w);
		block(w);
		loop(w);
		getLocal(w, POS);
		getLocal(w, END);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, POS);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		setLocal(w, BYTE);
		getLocal(w, POS);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, POS);
		// one '/', after a digit
		getLocal(w, BYTE);
		i32(w, '/');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, SLASH);
		getLocal(w, DIGITS);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgRadix());
		end(w);
		i32(w, 1);
		setLocal(w, SLASH);
		i32(w, 0);
		setLocal(w, DIGITS);
		getLocal(w, ACC);
		setLocal(w, NUM);
		i32(w, 0);
		i31New(w);
		setLocal(w, ACC);
		br(w, 1);
		end(w);
		// DV = the digit's value, or the radix when the byte is none
		getLocal(w, RADIX);
		setLocal(w, DV);
		emitDigitRange(w, BYTE, DV, '0', '9', 0);
		emitDigitRange(w, BYTE, DV, 'a', 'z', 10);
		emitDigitRange(w, BYTE, DV, 'A', 'Z', 10);
		getLocal(w, DV);
		getLocal(w, RADIX);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgRadix());
		end(w);
		i32(w, 1);
		setLocal(w, DIGITS);
		getLocal(w, ACC);
		getLocal(w, RADIX);
		getLocal(w, DV);
		call(w, WasmLispCompiler.FUNC_BIG_GROW);
		setLocal(w, ACC);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, DIGITS);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgRadix());
		end(w);
		getLocal(w, SLASH);
		ifVoid(w);
		// a canonical zero is the i31 0
		getLocal(w, ACC);
		i32(w, 0);
		i31New(w);
		w.write(Instruction.REF_EQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgDivZero());
		end(w);
		getLocal(w, NEG);
		ifVoid(w);
		getLocal(w, NUM);
		call(w, WasmLispCompiler.FUNC_BIG_NEG);
		setLocal(w, NUM);
		end(w);
		getLocal(w, NUM);
		getLocal(w, ACC);
		call(w, WasmLispCompiler.FUNC_RAT_NEW);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, NEG);
		ifVoid(w);
		getLocal(w, ACC);
		call(w, WasmLispCompiler.FUNC_BIG_NEG);
		setLocal(w, ACC);
		end(w);
		getLocal(w, ACC);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// DV = byte - low + base where low <= byte <= high.
	private static void emitDigitRange(WasmWriter w, int BYTE, int DV, char low, char high, int base) {
		getLocal(w, BYTE);
		i32(w, low);
		w.write(Instruction.I32_GE_S);
		getLocal(w, BYTE);
		i32(w, high);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.I32_AND);
		ifVoid(w);
		getLocal(w, BYTE);
		i32(w, low - base);
		w.write(Instruction.I32_SUB);
		setLocal(w, DV);
		end(w);
	}

	// _rd_bits () -> value: cursor AT the '#' of "#*" or "#n*"; consumes 0/1 bytes into
	// the general runtime array shape (the frontend's bit-vector lowering -- no packed
	// bits), stamped with the remembered element type bit. With a length, fewer bits
	// repeat the last one (CLHS 2.4.8.4); more, or none with a positive length, is an
	// error, as is a constituent behind the bits.
	static byte[] buildRdBitsBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(6);
		w.write(Type.I32);
		final int DATA = 0, DIMS = 1, START = 2, COUNT = 3, I = 4, LEN = 5, BYTE = 6, TOTAL = 7;
		advanceCursor(w);
		// the length: the digits before the '*', -1 without any
		i32(w, -1);
		setLocal(w, LEN);
		block(w);
		loop(w);
		curByte(w);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_LT_S);
		getLocal(w, BYTE);
		i32(w, '9');
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_OR);
		brIf(w, 1);
		getLocal(w, LEN);
		i32(w, 0);
		getLocal(w, LEN);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.SELECT);
		i32(w, 10);
		w.write(Instruction.I32_MUL);
		getLocal(w, BYTE);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_ADD);
		setLocal(w, LEN);
		advanceCursor(w);
		br(w, 0);
		end(w); // loop
		end(w); // block
		advanceCursor(w); // the '*'
		loadMem32(w, CURSOR);
		setLocal(w, START);
		i32(w, 0);
		setLocal(w, COUNT);
		block(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		curByte(w);
		i32(w, '0');
		w.write(Instruction.I32_EQ);
		curByte(w);
		i32(w, '1');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		getLocal(w, COUNT);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, COUNT);
		advanceCursor(w);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// a constituent behind the bits makes the token no bit vector
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		curByte(w);
		setLocal(w, BYTE);
		getLocal(w, BYTE);
		i32(w, 32);
		w.write(Instruction.I32_GT_S);
		for (char stop : new char[] { '(', ')', '\'', '"', ';', ',', '`' }) {
			getLocal(w, BYTE);
			i32(w, stop);
			w.write(Instruction.I32_NE);
			w.write(Instruction.I32_AND);
		}
		ifVoid(w);
		emitErr(w, ctx, ctx.msgBits());
		end(w);
		end(w);
		getLocal(w, COUNT);
		setLocal(w, TOTAL);
		getLocal(w, LEN);
		i32(w, 0);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		// more bits than the length, or none to repeat
		getLocal(w, COUNT);
		getLocal(w, LEN);
		w.write(Instruction.I32_GT_S);
		getLocal(w, COUNT);
		w.write(Instruction.I32_EQZ);
		getLocal(w, LEN);
		i32(w, 0);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgBits());
		end(w);
		getLocal(w, LEN);
		setLocal(w, TOTAL);
		end(w);
		// data: bit i is the i-th byte, the last one past the given bits
		emitNull(w);
		getLocal(w, TOTAL);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, DATA);
		i32(w, 0);
		setLocal(w, I);
		block(w);
		loop(w);
		getLocal(w, I);
		getLocal(w, TOTAL);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, DATA);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, I);
		getLocal(w, START);
		getLocal(w, I);
		getLocal(w, COUNT);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		getLocal(w, I);
		getLocal(w, COUNT);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, '0');
		w.write(Instruction.I32_SUB);
		i31New(w);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, I);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, I);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// dims = [total]
		emitNull(w);
		i32(w, 1);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, DIMS);
		getLocal(w, DIMS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, 0);
		getLocal(w, TOTAL);
		i31New(w);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		// A bit vector read at run time is stamped with the remembered element type
		// bit, like the frontend's #* lowering.
		emitGeneralArrayCell(w, DIMS, DATA, WasmArrayCompiler.elementTypeMarker(am.ik.rontolisp.ArrayElementTypes.BIT));
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits the general array over the dims/data buckets locals, as the quote path and
	 * make-array make it (no fill pointer, not adjustable), remembering the element type
	 * of the marker ({@link WasmBulkRuntimeBuilder#ARRAY_OF}).
	 */
	private static void emitGeneralArrayCell(WasmWriter w, int DIMS, int DATA, int marker) {
		getLocal(w, DIMS);
		getLocal(w, DATA);
		emitNull(w);
		emitNull(w);
		i32(w, marker);
		i31New(w);
		call(w, WasmLispCompiler.FUNC_BULK_BASE + WasmBulkRuntimeBuilder.ARRAY_OF);
	}

	// _rd_len (v) -> i32: proper-list length; an improper tail signals.
	static byte[] buildRdLenBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(1);
		w.write(Type.I32);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		final int V = 0, N = 1, TAIL = 2;
		i32(w, 0);
		setLocal(w, N);
		getLocal(w, V);
		setLocal(w, TAIL);
		block(w);
		loop(w);
		getLocal(w, TAIL);
		w.write(Instruction.REF_IS_NULL);
		brIf(w, 1);
		getLocal(w, TAIL);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgProper());
		end(w);
		getLocal(w, N);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, N);
		getLocal(w, TAIL);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, TAIL);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, N);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_level (v) -> value: one nested level of array contents -- nil or a cons;
	// anything else is the "expected a nested list" error.
	static byte[] buildRdLevelBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		final int V = 0;
		getLocal(w, V);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		emitNull(w);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, V);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		ifVoid(w);
		getLocal(w, V);
		w.write(Instruction.RETURN);
		end(w);
		emitErr(w, ctx, ctx.msgNested());
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_dims (rows, rank) -> dims buckets: the dimension sizes from the first-element
	// chain, as the i31 buckets array every array header stores.
	static byte[] buildRdDimsBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.write(Type.I32);
		final int ROWS = 0, RANK = 1, DIMS = 2, LEVEL = 3, D = 4;
		emitNull(w);
		getLocal(w, RANK);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, DIMS);
		getLocal(w, DIMS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		i32(w, 0);
		getLocal(w, ROWS);
		call(w, WasmLispCompiler.FUNC_RD_LEN);
		i31New(w);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, ROWS);
		setLocal(w, LEVEL);
		i32(w, 1);
		setLocal(w, D);
		block(w);
		loop(w);
		getLocal(w, D);
		getLocal(w, RANK);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, LEVEL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		getLocal(w, LEVEL);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		call(w, WasmLispCompiler.FUNC_RD_LEVEL);
		setLocal(w, LEVEL);
		end(w);
		getLocal(w, DIMS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, D);
		getLocal(w, LEVEL);
		call(w, WasmLispCompiler.FUNC_RD_LEN);
		i31New(w);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, D);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, D);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, DIMS);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_flat (items, depth, dims, out, idx) -> idx: validates one level against dims
	// and stores the leaves into `out` in row-major order, recursing into nested levels.
	static byte[] buildRdFlatBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.write(Type.I32);
		final int ITEMS = 0, DEPTH = 1, DIMS = 2, OUT = 3, IDX = 4, TAIL = 5, N = 6;
		getLocal(w, ITEMS);
		call(w, WasmLispCompiler.FUNC_RD_LEN);
		setLocal(w, N);
		getLocal(w, N);
		getLocal(w, DIMS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, DEPTH);
		arrayGet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_NE);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgRagged());
		end(w);
		// last depth: append the leaves
		getLocal(w, DEPTH);
		getLocal(w, DIMS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		arrayLen(w);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, ITEMS);
		setLocal(w, TAIL);
		block(w);
		loop(w);
		getLocal(w, TAIL);
		w.write(Instruction.REF_IS_NULL);
		brIf(w, 1);
		getLocal(w, OUT);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, IDX);
		getLocal(w, TAIL);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, IDX);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, IDX);
		getLocal(w, TAIL);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, TAIL);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, IDX);
		w.write(Instruction.RETURN);
		end(w);
		// deeper: recurse per element
		getLocal(w, ITEMS);
		setLocal(w, TAIL);
		block(w);
		loop(w);
		getLocal(w, TAIL);
		w.write(Instruction.REF_IS_NULL);
		brIf(w, 1);
		getLocal(w, TAIL);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		call(w, WasmLispCompiler.FUNC_RD_LEVEL);
		getLocal(w, DEPTH);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, DIMS);
		getLocal(w, OUT);
		getLocal(w, IDX);
		call(w, WasmLispCompiler.FUNC_RD_FLAT);
		setLocal(w, IDX);
		getLocal(w, TAIL);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, TAIL);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, IDX);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_infer_rank (rows) -> i32: 1 + the depth of the first-element chain (numpy
	// style), mirroring the frontend's inferFloatArrayRank.
	static byte[] buildRdInferBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.write(Type.I32);
		final int ROWS = 0, PROBE = 1, RANK = 2;
		getLocal(w, ROWS);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		i32(w, 1);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, ROWS);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		setLocal(w, PROBE);
		i32(w, 1);
		setLocal(w, RANK);
		block(w);
		loop(w);
		getLocal(w, PROBE);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		getLocal(w, RANK);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, RANK);
		br(w, 2); // empty nested level: cannot descend further
		end(w);
		getLocal(w, PROBE);
		refTest(w, WasmLispCompiler.TYPE_CONS);
		w.write(Instruction.I32_EQZ);
		brIf(w, 1);
		getLocal(w, RANK);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, RANK);
		getLocal(w, PROBE);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		setLocal(w, PROBE);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, RANK);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// _rd_arrayn (rank) -> value: cursor just past the opening '('; reads the grouped
	// contents as a list, computes/validates dims like the frontend, and builds the
	// general runtime array. #( is rank 1. Rank 0: the cursor is past the A, and the
	// one datum there is the element (no dimensions). ~n: a vector of length n (#n(),
	// its last element repeated to fill (CLHS 2.4.8.3); more elements, or none to
	// repeat, is an error. A recorded failure unwinds first.
	static byte[] buildRdArrayNBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(3);
		w.writeRefType(true, Type.EQ);
		w.write(2);
		w.write(Type.I32);
		final int RANK = 0, ROWS = 1, DIMS = 2, DATA = 3, TOTAL = 4, D = 5;
		getLocal(w, RANK);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		emitNull(w);
		i32(w, 0);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, DIMS);
		call(w, WasmLispCompiler.FUNC_READ_EXPR);
		i32(w, 1);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, DATA);
		emitGeneralArrayCell(w, DIMS, DATA, 0);
		w.write(Instruction.RETURN);
		end(w);
		call(w, WasmLispCompiler.FUNC_READ_LIST);
		setLocal(w, ROWS);
		loadMem32(w, WasmLispCompiler.READ_FAIL_ADDR);
		ifVoid(w);
		emitNull(w);
		w.write(Instruction.RETURN);
		end(w);
		getLocal(w, RANK);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		// D = n less the elements given
		getLocal(w, RANK);
		i32(w, -1);
		w.write(Instruction.I32_XOR);
		getLocal(w, ROWS);
		call(w, WasmLispCompiler.FUNC_RD_LEN);
		w.write(Instruction.I32_SUB);
		setLocal(w, D);
		i32(w, 1);
		setLocal(w, RANK);
		// DATA walks the cells; behind the last one a copy is linked while one is due
		getLocal(w, ROWS);
		setLocal(w, DATA);
		block(w);
		loop(w);
		getLocal(w, DATA);
		w.write(Instruction.REF_IS_NULL);
		brIf(w, 1);
		getLocal(w, DATA);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 1);
		setLocal(w, DIMS);
		getLocal(w, DIMS);
		w.write(Instruction.REF_IS_NULL);
		ifVoid(w);
		getLocal(w, D);
		i32(w, 0);
		w.write(Instruction.I32_LE_S);
		brIf(w, 2);
		getLocal(w, D);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, D);
		getLocal(w, DATA);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		structGet(w, WasmLispCompiler.TYPE_CONS, 0);
		emitNull(w);
		WasmEmitHelper.emitNewCons(w, ctx.identityHash());
		setLocal(w, DIMS);
		getLocal(w, DATA);
		refCast(w, WasmLispCompiler.TYPE_CONS);
		getLocal(w, DIMS);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_CONS);
		w.writeUnsignedLeb128(1);
		end(w);
		getLocal(w, DIMS);
		setLocal(w, DATA);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// more elements than n, or none to repeat
		getLocal(w, D);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgArgument());
		end(w);
		end(w);
		getLocal(w, ROWS);
		getLocal(w, RANK);
		call(w, WasmLispCompiler.FUNC_RD_DIMS);
		setLocal(w, DIMS);
		emitDimsProduct(w, DIMS, RANK, TOTAL, D);
		emitNull(w);
		getLocal(w, TOTAL);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, DATA);
		getLocal(w, ROWS);
		i32(w, 0);
		getLocal(w, DIMS);
		getLocal(w, DATA);
		i32(w, 0);
		call(w, WasmLispCompiler.FUNC_RD_FLAT);
		w.write(Instruction.DROP);
		emitGeneralArrayCell(w, DIMS, DATA, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** Emits {@code TOTAL = product of the i31 dims}; clobbers {@code D}. */
	private static void emitDimsProduct(WasmWriter w, int DIMS, int RANK, int TOTAL, int D) {
		i32(w, 1);
		setLocal(w, TOTAL);
		i32(w, 0);
		setLocal(w, D);
		block(w);
		loop(w);
		getLocal(w, D);
		getLocal(w, RANK);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, TOTAL);
		getLocal(w, DIMS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, D);
		arrayGet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.I32_MUL);
		setLocal(w, TOTAL);
		getLocal(w, D);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, D);
		br(w, 0);
		end(w); // loop
		end(w); // block
	}

	// _rd_packed (single) -> value: cursor just past "#f(" / "#d("; rank inferred from
	// the nesting depth, leaves coerced to double (narrowed for #f), building the
	// packed TYPE_FARRAY -- an F64ARR/F32ARR data array, or a _v_new'd TYPE_VBLOCK
	// under --simd.
	static byte[] buildRdPackedBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(2);
		w.write(5);
		w.writeRefType(true, Type.EQ);
		w.write(4);
		w.write(Type.I32);
		final int SINGLE = 0, ROWS = 1, DIMS = 2, TMP = 3, DATA = 4, VAL = 5, RANK = 6, TOTAL = 7, D = 8, I = 9;
		call(w, WasmLispCompiler.FUNC_READ_LIST);
		setLocal(w, ROWS);
		getLocal(w, ROWS);
		call(w, WasmLispCompiler.FUNC_RD_INFER);
		setLocal(w, RANK);
		getLocal(w, ROWS);
		getLocal(w, RANK);
		call(w, WasmLispCompiler.FUNC_RD_DIMS);
		setLocal(w, DIMS);
		emitDimsProduct(w, DIMS, RANK, TOTAL, D);
		emitNull(w);
		getLocal(w, TOTAL);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, TMP);
		getLocal(w, ROWS);
		i32(w, 0);
		getLocal(w, DIMS);
		getLocal(w, TMP);
		i32(w, 0);
		call(w, WasmLispCompiler.FUNC_RD_FLAT);
		w.write(Instruction.DROP);
		if (ctx.simd()) {
			// vb = _v_new(total, kind); then _v_set per element (an f32 round-trip at
			// single width happens inside _v_set)
			getLocal(w, TOTAL);
			getLocal(w, SINGLE);
			call(w, WasmLispCompiler.FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.V_NEW);
			setLocal(w, DATA);
			i32(w, 0);
			setLocal(w, I);
			block(w);
			loop(w);
			getLocal(w, I);
			getLocal(w, TOTAL);
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			getLocal(w, DATA);
			getLocal(w, I);
			emitCoerceF64(w, ctx, TMP, I, VAL);
			call(w, WasmLispCompiler.FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.V_SET);
			w.write(Instruction.DROP);
			getLocal(w, I);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, I);
			br(w, 0);
			end(w); // loop
			end(w); // block
		}
		else {
			getLocal(w, SINGLE);
			ifVoid(w);
			// f32 data
			w.write(Instruction.F32_CONST);
			w.write(0x00, 0x00, 0x00, 0x00);
			getLocal(w, TOTAL);
			arrayNew(w, WasmLispCompiler.TYPE_F32ARR);
			setLocal(w, DATA);
			i32(w, 0);
			setLocal(w, I);
			block(w);
			loop(w);
			getLocal(w, I);
			getLocal(w, TOTAL);
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			getLocal(w, DATA);
			refCast(w, WasmLispCompiler.TYPE_F32ARR);
			getLocal(w, I);
			emitCoerceF64(w, ctx, TMP, I, VAL);
			w.write(Instruction.F32_DEMOTE_F64);
			arraySet(w, WasmLispCompiler.TYPE_F32ARR);
			getLocal(w, I);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, I);
			br(w, 0);
			end(w); // loop
			end(w); // block
			w.write(Instruction.ELSE);
			// f64 data
			w.write(Instruction.F64_CONST);
			w.writeF64(0.0);
			getLocal(w, TOTAL);
			arrayNew(w, WasmLispCompiler.TYPE_F64ARR);
			setLocal(w, DATA);
			i32(w, 0);
			setLocal(w, I);
			block(w);
			loop(w);
			getLocal(w, I);
			getLocal(w, TOTAL);
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			getLocal(w, DATA);
			refCast(w, WasmLispCompiler.TYPE_F64ARR);
			getLocal(w, I);
			emitCoerceF64(w, ctx, TMP, I, VAL);
			arraySet(w, WasmLispCompiler.TYPE_F64ARR);
			getLocal(w, I);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, I);
			br(w, 0);
			end(w); // loop
			end(w); // block
			end(w); // if single
		}
		getLocal(w, DIMS);
		getLocal(w, DATA);
		structNew(w, WasmLispCompiler.TYPE_FARRAY);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits an f64 push coercing {@code TMP[I]}: an i31 integer, a float struct or a
	 * ratio; anything else signals the frontend's "expected a number" error.
	 */
	private static void emitCoerceF64(WasmWriter w, ReadCtx ctx, int TMP, int I, int VAL) {
		getLocal(w, TMP);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, I);
		arrayGet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, VAL);
		getLocal(w, VAL);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(Type.I31);
		w.write(Instruction.IF, 0x7C); // (result f64)
		getLocal(w, VAL);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.F64_CONVERT_S_I32);
		w.write(Instruction.ELSE);
		getLocal(w, VAL);
		refTest(w, WasmLispCompiler.TYPE_FLOAT);
		w.write(Instruction.IF, 0x7C);
		getLocal(w, VAL);
		refCast(w, WasmLispCompiler.TYPE_FLOAT);
		structGet(w, WasmLispCompiler.TYPE_FLOAT, 0);
		w.write(Instruction.ELSE);
		getLocal(w, VAL);
		refTest(w, WasmLispCompiler.TYPE_RATIO);
		w.write(Instruction.IF, 0x7C);
		getLocal(w, VAL);
		call(w, WasmLispCompiler.FUNC_RAT_TO_F64);
		w.write(Instruction.ELSE);
		emitErr(w, ctx, ctx.msgPackedNum());
		end(w);
		end(w);
		end(w);
	}

	/**
	 * Stores one byte at the absolute linear-memory address in {@code ptrSlot} and
	 * advances it by one.
	 */
	private static void storeNextByte(WasmWriter w, int ptrSlot, Runnable pushByte) {
		getLocal(w, ptrSlot);
		pushByte.run();
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, ptrSlot);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, ptrSlot);
	}

	/**
	 * Reads a string slot designator (cursor at the opening quote) into
	 * {@code SSTART}/{@code SLEN}/{@code SBASE}: the escapes the reader maps
	 * ({@code \n \t \\ \"}, default keeping backslash plus char) decoded in place, so a
	 * later value read -- which only touches later input -- cannot clobber the name. An
	 * empty designator is the no-slot error, like the symbol path's empty token.
	 */
	private static void emitStructSlotString(WasmWriter w, ReadCtx ctx, int sstart, int wp, int bp, int escp, int slen,
			int sbase) {
		loadMem32(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, sstart);
		getLocal(w, sstart);
		setLocal(w, wp);
		advanceCursor(w);
		block(w);
		loop(w);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitEofReturn(w);
		end(w);
		curByte(w);
		setLocal(w, bp);
		getLocal(w, bp);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		br(w, 2);
		end(w);
		getLocal(w, bp);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		cursorPlusLtEnd(w, 1);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		emitEofReturn(w);
		end(w);
		advanceCursor(w);
		curByte(w);
		setLocal(w, escp);
		advanceCursor(w);
		getLocal(w, escp);
		i32(w, 'n');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		storeNextByte(w, wp, () -> i32(w, 0x0A));
		end(w);
		getLocal(w, escp);
		i32(w, 't');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		storeNextByte(w, wp, () -> i32(w, 0x09));
		end(w);
		getLocal(w, escp);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		storeNextByte(w, wp, () -> i32(w, 0x5C));
		end(w);
		getLocal(w, escp);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		storeNextByte(w, wp, () -> i32(w, 0x22));
		end(w);
		getLocal(w, escp);
		i32(w, 'n');
		w.write(Instruction.I32_EQ);
		getLocal(w, escp);
		i32(w, 't');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, escp);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		getLocal(w, escp);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		storeNextByte(w, wp, () -> i32(w, 0x5C));
		storeNextByte(w, wp, () -> getLocal(w, escp));
		end(w);
		br(w, 1);
		end(w);
		getLocal(w, wp);
		getLocal(w, bp);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, wp);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, wp);
		advanceCursor(w);
		br(w, 0);
		end(w);
		end(w);
		getLocal(w, wp);
		getLocal(w, sstart);
		w.write(Instruction.I32_SUB);
		setLocal(w, slen);
		getLocal(w, sstart);
		setLocal(w, sbase);
		getLocal(w, slen);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgStructNoSlot());
		end(w);
	}

	/**
	 * Reads a character slot designator (cursor at the {@code '#'}, the next byte a
	 * backslash) into {@code SSTART}/{@code SLEN}/{@code SBASE}: resolved through
	 * {@code _rd_charlit} like any character literal, then UTF-8-encoded over the token
	 * (the encoding always fits -- the token holds {@code "#\"} plus the name). The
	 * character value rests in its own {@code valTmp} eqref local (never the shared
	 * {@code VAL}: the ref-type fold types a stale loop-carried local against the cast),
	 * the code point lands in {@code CODE} and its encoded length in {@code LEN}.
	 */
	private static void emitStructSlotChar(WasmWriter w, int sstart, int slen, int sbase, int tok, int code, int len,
			int valTmp) {
		loadMem32(w, CURSOR);
		setLocal(w, tok);
		advanceCursor(w);
		advanceCursor(w);
		call(w, WasmLispCompiler.FUNC_RD_CHARLIT);
		setLocal(w, valTmp);
		getLocal(w, valTmp);
		refCast(w, WasmLispCompiler.TYPE_CHAR);
		structGet(w, WasmLispCompiler.TYPE_CHAR, 0);
		setLocal(w, code);
		getLocal(w, code);
		i32(w, 0x80);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, tok);
		getLocal(w, code);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		i32(w, 1);
		setLocal(w, len);
		w.write(Instruction.ELSE);
		getLocal(w, code);
		i32(w, 0x800);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, tok);
		getLocal(w, code);
		i32(w, 6);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0xC0);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, tok);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, code);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		i32(w, 2);
		setLocal(w, len);
		w.write(Instruction.ELSE);
		getLocal(w, code);
		i32(w, 0x10000);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, tok);
		getLocal(w, code);
		i32(w, 12);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0xE0);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, tok);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, code);
		i32(w, 6);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, tok);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		getLocal(w, code);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		i32(w, 3);
		setLocal(w, len);
		w.write(Instruction.ELSE);
		getLocal(w, tok);
		getLocal(w, code);
		i32(w, 18);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0xF0);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, tok);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, code);
		i32(w, 12);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, tok);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		getLocal(w, code);
		i32(w, 6);
		w.write(Instruction.I32_SHR_U);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		getLocal(w, tok);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		getLocal(w, code);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_OR);
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		i32(w, 4);
		setLocal(w, len);
		end(w);
		end(w);
		end(w);
		getLocal(w, tok);
		setLocal(w, sstart);
		getLocal(w, len);
		setLocal(w, slen);
		getLocal(w, tok);
		setLocal(w, sbase);
	}

	// _rd_struct () -> value: cursor just past "#S(". Resolves the type in the baked
	// directory (findStructTag's rule), applies the fold's
	// slot rules (designators coerced like CLHS 2.4.8.13's (string slot), leftmost
	// repeated slot wins, :allow-other-keys licensing unknown slots, an omitted slot
	// takes its nil/baked constant-text initform or signals), and builds the
	// TYPE_INSTANCE %obj-new builds. Kept beside the printer's emitPrintInstance shape:
	// the layout record supplies the slot names, the slots array holds the values only.
	// A first unknown slot is recorded, not signalled: a later :allow-other-keys may
	// license it, keeping the single pass order-independent.
	static byte[] buildRdStructBody(ReadCtx ctx) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		if (ctx.instanceTypeIndex() < 0) {
			// no instance can exist, so no defstruct exists: any #S(...) is the
			// "not a defined structure type" error
			w.write(0);
			emitSkipWs(w, ctx);
			emitErr(w, ctx, ctx.msgStructType());
			w.write(Instruction.END);
			return body.toByteArray();
		}
		w.write(3);
		w.write(2);
		w.writeRefType(true, Type.EQ);
		w.write(23);
		w.write(Type.I32);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		final int SLOTS = 0, VAL = 1;
		final int NSTART = 2, NLEN = 3, QUAL = 4, PSTART = 5, PLEN = 6, MSTART = 7, MLEN = 8, IDX = 9, ENT = 10,
				LAYADDR = 11, SLOTC = 12, K = 13, SSTART = 14, SLEN = 15, SBASE = 16, SAVC = 17, SAVE = 18, CI = 19,
				INITS = 20, TMPI = 21, AOKSEEN = 22, AOKALLOW = 23, FIRSTUNK = 24, CVAL = 25;
		emitSkipWs(w, ctx);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitEofReturn(w);
		end(w);
		curByte(w);
		i32(w, ')');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		emitErr(w, ctx, ctx.msgStructEmpty());
		end(w);
		if (ctx.readHome() >= 0) {
			// The type is named by the symbol the reader makes of the token: the
			// directory search is over the canonical spelling, whose bytes stay in linear
			// memory at the symbol's id (an interned name's offset). What the reader
			// builds besides, a string or an uninterned symbol, has a negative one.
			call(w, WasmLispCompiler.FUNC_READ_EXPR);
			setLocal(w, VAL);
			block(w);
			getLocal(w, VAL);
			refTest(w, WasmLispCompiler.TYPE_STRING);
			ifVoid(w);
			getLocal(w, VAL);
			refCast(w, WasmLispCompiler.TYPE_STRING);
			structGet(w, WasmLispCompiler.TYPE_STRING, 0);
			setLocal(w, NSTART);
			getLocal(w, NSTART);
			i32(w, 0);
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			end(w);
			emitErr(w, ctx, ctx.msgStructName());
			end(w);
			getLocal(w, VAL);
			refCast(w, WasmLispCompiler.TYPE_STRING);
			structGet(w, WasmLispCompiler.TYPE_STRING, 1);
			setLocal(w, NLEN);
		}
		else {
			call(w, WasmLispCompiler.FUNC_RD_TOKEN);
			w.write(Instruction.DROP);
			setLocal(w, NSTART);
			loadMem32(w, CURSOR);
			getLocal(w, NSTART);
			w.write(Instruction.I32_SUB);
			setLocal(w, NLEN);
			getLocal(w, NLEN);
			w.write(Instruction.I32_EQZ);
			ifVoid(w);
			emitErr(w, ctx, ctx.msgStructName());
			end(w);
		}
		// split PKG:MEMBER: CI = first ':', TMPI = last ':'
		i32(w, -1);
		setLocal(w, CI);
		i32(w, -1);
		setLocal(w, TMPI);
		getLocal(w, NSTART);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, NSTART);
		getLocal(w, NLEN);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, K);
		w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
		i32(w, ':');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, CI);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		getLocal(w, K);
		setLocal(w, CI);
		end(w);
		getLocal(w, K);
		setLocal(w, TMPI);
		end(w);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, CI);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		i32(w, 0);
		setLocal(w, QUAL);
		getLocal(w, NSTART);
		setLocal(w, MSTART);
		getLocal(w, NLEN);
		setLocal(w, MLEN);
		w.write(Instruction.ELSE);
		i32(w, 1);
		setLocal(w, QUAL);
		getLocal(w, NSTART);
		setLocal(w, PSTART);
		getLocal(w, CI);
		getLocal(w, NSTART);
		w.write(Instruction.I32_SUB);
		setLocal(w, PLEN);
		getLocal(w, TMPI);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, MSTART);
		getLocal(w, NSTART);
		getLocal(w, NLEN);
		w.write(Instruction.I32_ADD);
		getLocal(w, MSTART);
		w.write(Instruction.I32_SUB);
		setLocal(w, MLEN);
		end(w);
		// directory search: pass 1 the struct, pass 2 a plain struct behind a qualifier,
		// pass 3 class hint
		block(w); // SEARCH: broken with ENT set on a match
		// pass 1
		i32(w, 0);
		setLocal(w, IDX);
		block(w);
		loop(w);
		getLocal(w, IDX);
		i32(w, ctx.structDirCount());
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		emitStructEntryAddr(w, ctx, IDX, ENT);
		// struct kind + member match
		emitStructMemberMatch(w, ENT, MSTART, MLEN, TMPI);
		ifVoid(w);
		// exact package rule
		getLocal(w, ENT);
		i32(w, 8);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// unqualified entry: an unqualified spelling matches exactly
		getLocal(w, QUAL);
		w.write(Instruction.I32_EQZ);
		brIf(w, 4); // labels: this if=0, member if=1, loop=2, block=3, SEARCH=4
		w.write(Instruction.ELSE);
		// qualified entry: same package required
		getLocal(w, QUAL);
		ifVoid(w);
		getLocal(w, ENT);
		i32(w, 8);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, PLEN);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, ENT);
		i32(w, 4);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, PSTART);
		getLocal(w, PLEN);
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		// labels outward: pkg-len if=0, qual if=1, the unqual/qual if=2 (this is its
		// else arm), member if=3, loop=4, block=5, SEARCH=6
		brIf(w, 6);
		end(w);
		end(w);
		end(w);
		end(w);
		getLocal(w, IDX);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, IDX);
		br(w, 0);
		end(w); // pass 1 loop
		end(w); // pass 1 block
		if (ctx.readHome() < 0) {
			// The program has no package but the standard ones, so the token was not
			// read as a symbol: behind any qualifier it names cl-user's struct.
			getLocal(w, QUAL);
			ifVoid(w);
			i32(w, 0);
			setLocal(w, IDX);
			block(w);
			loop(w);
			getLocal(w, IDX);
			i32(w, ctx.structDirCount());
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			emitStructEntryAddr(w, ctx, IDX, ENT);
			emitStructMemberMatch(w, ENT, MSTART, MLEN, TMPI);
			ifVoid(w);
			getLocal(w, ENT);
			i32(w, 8);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_LOAD, 0x02, 0x00);
			w.write(Instruction.I32_EQZ);
			brIf(w, 4); // labels: member if=0, loop=1, block=2, qual if=3, SEARCH=4
			end(w);
			getLocal(w, IDX);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, IDX);
			br(w, 0);
			end(w); // pass 2 loop
			end(w); // pass 2 block
			end(w); // if QUAL
		}
		// pass 3: a class of that member name -> the defstruct-only hint
		i32(w, 0);
		setLocal(w, IDX);
		block(w);
		loop(w);
		getLocal(w, IDX);
		i32(w, ctx.structDirCount());
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		emitStructEntryAddr(w, ctx, IDX, ENT);
		// class kind + member match
		getLocal(w, ENT);
		i32(w, 20);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		ifVoid(w);
		getLocal(w, ENT);
		i32(w, 16);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, MLEN);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, ENT);
		i32(w, 12);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, MSTART);
		getLocal(w, MLEN);
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgStructClassHint());
		end(w);
		end(w);
		end(w);
		getLocal(w, IDX);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, IDX);
		br(w, 0);
		end(w); // pass 3 loop
		end(w); // pass 3 block
		emitErr(w, ctx, ctx.msgStructType());
		end(w); // SEARCH
		// found: layout + slots
		getLocal(w, ENT);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, LAYADDR);
		i32(w, ctx.structDirBase());
		getLocal(w, ENT);
		i32(w, 24);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.I32_ADD);
		setLocal(w, INITS);
		getLocal(w, LAYADDR);
		ctx.layoutFormat().slotCount(w);
		setLocal(w, SLOTC);
		emitNull(w);
		getLocal(w, SLOTC);
		arrayNew(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		setLocal(w, SLOTS);
		// fill every slot with the SLOTS array itself as an "unset" sentinel (nil
		// values are null refs, so unset needs a marker no read datum can be)
		i32(w, 0);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, SLOTC);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, SLOTS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, K);
		getLocal(w, SLOTS);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// :allow-other-keys state: seen, licensing, and the first unknown slot's flag.
		i32(w, 0);
		setLocal(w, AOKSEEN);
		i32(w, 0);
		setLocal(w, AOKALLOW);
		i32(w, 0);
		setLocal(w, FIRSTUNK);
		// slot name/value pairs
		block(w); // pair-done
		loop(w); // pair loop
		emitSkipWs(w, ctx);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitEofReturn(w);
		end(w);
		curByte(w);
		i32(w, ')');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		advanceCursor(w);
		br(w, 2); // break the pair loop
		end(w);
		// The slot designator: a string "..." or character #\X names the slot like
		// CLHS 2.4.8.13's (string slot), decoded in place (the write pointer never
		// passes the read pointer, and later reads only touch later input); anything
		// else is the plain symbol token. NSTART/NLEN/QUAL and ENT/CI are dead up
		// here and serve as scratch.
		block(w); // NAME
		curByte(w);
		setLocal(w, K);
		getLocal(w, K);
		i32(w, '"');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitStructSlotString(w, ctx, SSTART, NSTART, NLEN, QUAL, SLEN, SBASE);
		br(w, 1);
		end(w);
		getLocal(w, K);
		i32(w, '#');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		cursorPlusLtEnd(w, 1);
		ifVoid(w);
		byteAtCursorPlus(w, 1);
		i32(w, '\\');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitStructSlotChar(w, SSTART, SLEN, SBASE, ENT, CI, K, CVAL);
		br(w, 3);
		end(w);
		end(w);
		end(w);
		call(w, WasmLispCompiler.FUNC_RD_TOKEN);
		w.write(Instruction.DROP);
		setLocal(w, SSTART);
		loadMem32(w, CURSOR);
		getLocal(w, SSTART);
		w.write(Instruction.I32_SUB);
		setLocal(w, SLEN);
		getLocal(w, SLEN);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgStructNoSlot());
		end(w);
		if (ctx.barredSlots()) {
			// strip a leading "#:" or ":" from the slot name; TMPI = 1 records that one
			// was, so the name is no package-qualified spelling (:|a:b| names the slot
			// a:b)
			getLocal(w, SSTART);
			setLocal(w, SBASE);
			i32(w, 0);
			setLocal(w, TMPI);
			getLocal(w, SSTART);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, '#');
			w.write(Instruction.I32_EQ);
			getLocal(w, SLEN);
			i32(w, 1);
			w.write(Instruction.I32_GT_S);
			w.write(Instruction.I32_AND);
			getLocal(w, SSTART);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_AND);
			ifVoid(w);
			getLocal(w, SSTART);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
			setLocal(w, SBASE);
			i32(w, 1);
			setLocal(w, TMPI);
			w.write(Instruction.ELSE);
			getLocal(w, SSTART);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			ifVoid(w);
			getLocal(w, SSTART);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, SBASE);
			i32(w, 1);
			setLocal(w, TMPI);
			end(w);
			end(w);
			// strip a package prefix (the last ':' before the end), with no marker
			// stripped
			getLocal(w, TMPI);
			w.write(Instruction.I32_EQZ);
			ifVoid(w);
			getLocal(w, SBASE);
			setLocal(w, K);
			i32(w, -1);
			setLocal(w, TMPI);
			block(w);
			loop(w);
			getLocal(w, K);
			getLocal(w, SSTART);
			getLocal(w, SLEN);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			getLocal(w, K);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			ifVoid(w);
			getLocal(w, K);
			setLocal(w, TMPI);
			end(w);
			getLocal(w, K);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, K);
			br(w, 0);
			end(w); // loop
			end(w); // block
			getLocal(w, TMPI);
			i32(w, 0);
			w.write(Instruction.I32_GE_S);
			ifVoid(w);
			getLocal(w, TMPI);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, SBASE);
			end(w);
			end(w); // package prefix
		}
		else {
			// strip a leading "#:" or ":" from the slot name
			getLocal(w, SSTART);
			setLocal(w, SBASE);
			getLocal(w, SSTART);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, '#');
			w.write(Instruction.I32_EQ);
			getLocal(w, SLEN);
			i32(w, 1);
			w.write(Instruction.I32_GT_S);
			w.write(Instruction.I32_AND);
			getLocal(w, SSTART);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			w.write(Instruction.I32_AND);
			ifVoid(w);
			getLocal(w, SSTART);
			i32(w, 2);
			w.write(Instruction.I32_ADD);
			setLocal(w, SBASE);
			w.write(Instruction.ELSE);
			getLocal(w, SSTART);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			ifVoid(w);
			getLocal(w, SSTART);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, SBASE);
			end(w);
			end(w);
			// strip a package prefix (the last ':' before the end)
			getLocal(w, SBASE);
			setLocal(w, K);
			i32(w, -1);
			setLocal(w, TMPI);
			block(w);
			loop(w);
			getLocal(w, K);
			getLocal(w, SSTART);
			getLocal(w, SLEN);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.I32_GE_S);
			brIf(w, 1);
			getLocal(w, K);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, ':');
			w.write(Instruction.I32_EQ);
			ifVoid(w);
			getLocal(w, K);
			setLocal(w, TMPI);
			end(w);
			getLocal(w, K);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, K);
			br(w, 0);
			end(w); // loop
			end(w); // block
			getLocal(w, TMPI);
			i32(w, 0);
			w.write(Instruction.I32_GE_S);
			ifVoid(w);
			getLocal(w, TMPI);
			i32(w, 1);
			w.write(Instruction.I32_ADD);
			setLocal(w, SBASE);
			end(w);
		}
		end(w); // NAME
		// base-name length into TMPI
		getLocal(w, SSTART);
		getLocal(w, SLEN);
		w.write(Instruction.I32_ADD);
		getLocal(w, SBASE);
		w.write(Instruction.I32_SUB);
		setLocal(w, TMPI);
		// the value
		emitSkipWs(w, ctx);
		loadMem32(w, CURSOR);
		loadMem32(w, END_ADDR);
		w.write(Instruction.I32_GE_S);
		ifVoid(w);
		emitEofReturn(w);
		end(w);
		curByte(w);
		i32(w, ')');
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgStructOdd());
		end(w);
		call(w, WasmLispCompiler.FUNC_READ_EXPR);
		setLocal(w, VAL);
		// :allow-other-keys is never a slot: the leftmost pair naming it decides, and
		// a non-nil value licenses every other unknown slot.
		block(w); // AOK
		getLocal(w, TMPI);
		i32(w, 16);
		w.write(Instruction.I32_NE);
		brIf(w, 0);
		getLocal(w, SBASE);
		i32(w, ctx.aokBase());
		i32(w, 16);
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		w.write(Instruction.I32_EQZ);
		brIf(w, 0);
		// The leftmost pair decides: record only while unseen.
		getLocal(w, AOKSEEN);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		i32(w, 1);
		setLocal(w, AOKSEEN);
		getLocal(w, VAL);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		setLocal(w, AOKALLOW);
		end(w);
		br(w, 1);
		end(w); // AOK
		// slot index by base name against the layout record's slot entries
		i32(w, -1);
		setLocal(w, IDX);
		i32(w, 0);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, SLOTC);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		// the entry of slot K of the record at LAYADDR
		getLocal(w, LAYADDR);
		getLocal(w, K);
		ctx.layoutFormat().slotEntry(w);
		setLocal(w, SAVC); // SAVC doubles as the slot-entry scratch before any save
		getLocal(w, SAVC);
		ctx.layoutFormat().slotNameLength(w);
		getLocal(w, TMPI);
		w.write(Instruction.I32_EQ);
		ifVoid(w);
		getLocal(w, SAVC);
		ctx.layoutFormat().slotNameOffset(w);
		getLocal(w, SBASE);
		getLocal(w, TMPI);
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		ifVoid(w);
		getLocal(w, K);
		setLocal(w, IDX);
		br(w, 3); // break the slot-scan block
		end(w);
		end(w);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		getLocal(w, IDX);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		// An unknown slot is recorded, not signalled: a later :allow-other-keys may
		// license it, and only the first one is ever reported.
		getLocal(w, FIRSTUNK);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		i32(w, 1);
		setLocal(w, FIRSTUNK);
		end(w);
		br(w, 1);
		end(w);
		// leftmost wins: store only while the slot still holds the sentinel
		getLocal(w, SLOTS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, IDX);
		arrayGet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, SLOTS);
		w.write(Instruction.REF_EQ);
		ifVoid(w);
		getLocal(w, SLOTS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, IDX);
		getLocal(w, VAL);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		end(w);
		br(w, 0); // continue the pair loop
		end(w); // pair loop
		end(w); // pair-done block
		// An unlicensed unknown slot reports here, after a later :allow-other-keys
		// had its chance.
		block(w);
		getLocal(w, AOKALLOW);
		brIf(w, 0);
		getLocal(w, FIRSTUNK);
		w.write(Instruction.I32_EQZ);
		brIf(w, 0);
		emitErr(w, ctx, ctx.msgStructNoSlot());
		end(w);
		// omitted slots: nil, the baked constant text re-read in place, or a signal
		i32(w, 0);
		setLocal(w, K);
		block(w);
		loop(w);
		getLocal(w, K);
		getLocal(w, SLOTC);
		w.write(Instruction.I32_GE_S);
		brIf(w, 1);
		getLocal(w, SLOTS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, K);
		arrayGet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, SLOTS);
		w.write(Instruction.REF_EQ);
		ifVoid(w);
		// initLen into TMPI
		getLocal(w, INITS);
		getLocal(w, K);
		i32(w, 8);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_ADD);
		i32(w, 4);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, TMPI);
		getLocal(w, TMPI);
		w.write(Instruction.I32_EQZ);
		ifVoid(w);
		// nil initform
		getLocal(w, SLOTS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, K);
		emitNull(w);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		w.write(Instruction.ELSE);
		getLocal(w, TMPI);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		ifVoid(w);
		emitErr(w, ctx, ctx.msgStructInit());
		end(w);
		// re-read the baked constant text in place (save/restore the reader state)
		loadMem32(w, CURSOR);
		setLocal(w, SAVC);
		loadMem32(w, END_ADDR);
		setLocal(w, SAVE);
		getLocal(w, INITS);
		getLocal(w, K);
		i32(w, 8);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, CI); // the text offset
		storeMem32(w, CURSOR, () -> getLocal(w, CI));
		storeMem32(w, END_ADDR, () -> {
			getLocal(w, CI);
			getLocal(w, TMPI);
			w.write(Instruction.I32_ADD);
		});
		call(w, WasmLispCompiler.FUNC_READ_EXPR);
		setLocal(w, VAL);
		storeMem32(w, CURSOR, () -> getLocal(w, SAVC));
		storeMem32(w, END_ADDR, () -> getLocal(w, SAVE));
		getLocal(w, SLOTS);
		refCast(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		getLocal(w, K);
		getLocal(w, VAL);
		arraySet(w, WasmLispCompiler.TYPE_HASH_BUCKETS);
		end(w);
		end(w);
		getLocal(w, K);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, K);
		br(w, 0);
		end(w); // loop
		end(w); // block
		// the instance: %obj-new's exact shape
		getLocal(w, LAYADDR);
		getLocal(w, SLOTS);
		WasmEmitHelper.emitNewInstance(w, ctx.instanceTypeIndex(), ctx.identityHash());
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** Pushes nothing; sets {@code ENT} = the address of directory entry {@code IDX}. */
	private static void emitStructEntryAddr(WasmWriter w, ReadCtx ctx, int IDX, int ENT) {
		i32(w, ctx.structDirBase() + 4);
		getLocal(w, IDX);
		i32(w, 28);
		w.write(Instruction.I32_MUL);
		w.write(Instruction.I32_ADD);
		setLocal(w, ENT);
	}

	/**
	 * Pushes an i32: whether the entry at {@code ENT} is a struct whose member name
	 * equals the token at {@code [MSTART, MSTART+MLEN)}. Clobbers {@code TMPI}.
	 */
	private static void emitStructMemberMatch(WasmWriter w, int ENT, int MSTART, int MLEN, int TMPI) {
		// kind == 0 (struct)
		getLocal(w, ENT);
		i32(w, 20);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.I32_EQZ);
		// memberLen == MLEN
		getLocal(w, ENT);
		i32(w, 16);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, MLEN);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		setLocal(w, TMPI);
		getLocal(w, TMPI);
		ifVoid(w);
		getLocal(w, ENT);
		i32(w, 12);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		getLocal(w, MSTART);
		getLocal(w, MLEN);
		call(w, WasmLispCompiler.FUNC_RD_MEMEQ);
		setLocal(w, TMPI);
		end(w);
		getLocal(w, TMPI);
	}

}
