package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds the WASM bodies of the string-stream runtime behind
 * {@code with-output-to-string} / {@code with-input-from-string} (and the print-family
 * optional stream argument).
 *
 * <p>
 * A string stream's handle is a GC record of its own type, where a WASI file descriptor
 * is an i31, so every stream-taking built-in dispatches on the type, and the engine
 * reclaims a stream nobody holds. Nothing of one lives in linear memory, which a host's
 * {@code __ronto_alloc_reset} hands out again.
 * <ul>
 * <li>{@code TYPE_STR_OSTREAM {buffer, length}}: the content written so far is the
 * buffer's first {@code length} bytes, bare UTF-8 without a string's frame quotes, so
 * every append is one {@code array.copy} into a buffer that doubles when it runs out
 * ({@code _ostream_room}) and {@code _str_stream_contents} one out. {@code _close} drops
 * the buffer: writing to a closed string stream traps on the null.</li>
 * <li>{@code TYPE_STR_ISTREAM {bytes, cursor}}: the source string's own
 * {@code $str_bytes}, which nothing writes in place, and the index of the next byte to
 * read. The content lies between the frame quotes, so a cursor starts at 1 and ends on
 * the array's last byte.</li>
 * </ul>
 */
final class WasmStringStreamRuntimeBuilder {

	/** The frame byte a string's content sits between. */
	private static final int QUOTE = 0x22;

	/** Capacity a stream's byte buffer starts at; it at least doubles from there. */
	private static final int INITIAL_CAPACITY = 16;

	/** The fields of {@code TYPE_STR_ISTREAM}. */
	private static final int BYTES = 0, CURSOR = 1;

	/** The fields of {@code TYPE_STR_OSTREAM}. */
	private static final int BUFFER = 0, LENGTH = 1;

	private WasmStringStreamRuntimeBuilder() {
	}

	/**
	 * Builds the _write_stream_str(str, stream) function body -- the routing sink of the
	 * print-family optional stream argument and the write-string built-in. Writes the
	 * string content (without the surrounding quotes): a string output stream's record
	 * takes it into its byte buffer, an i31 handle is a WASI fd written via fd_write, and
	 * anything else (nil, the symbol t) goes to standard output through _write_str (which
	 * keeps the fresh-line tracking). Returns the string.
	 * @param lineStarts whether a descriptor's line start is kept for
	 * {@code _fresh_line_stream}
	 * @return the function body bytes
	 */
	static byte[] buildWriteStreamStrBody(boolean charvecPossible, boolean lineStarts) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: STR=0 (ref), STREAM=1 (ref) ; i32 locals: OFF=2, LEN=3, H=4 ; ref local
		// NSTR=5 (the rendered form the write reads -- STR itself is returned, so a
		// character vector argument keeps its identity) ; OUT=6 (the record), SRC=7
		// (the string's bytes)
		w.write(4);
		w.write(3);
		w.write(Type.I32);
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_OSTREAM);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		final int STR = 0, STREAM = 1, OFF = 2, LEN = 3, H = 4, NSTR = 5, OUT = 6, SRC = 7;
		final int IOV = WasmLispCompiler.IOV_OFFSET;
		final int NWRITTEN = WasmLispCompiler.NWRITTEN_OFFSET;

		// A mutable character vector (a subseq/copy-seq result being written) renders
		// once here; any other value passes through _charvec_to_str unchanged.
		getLocal(w, STR);
		setLocal(w, NSTR);
		WasmEmitHelper.emitCharvecToStrLocal(w, NSTR, charvecPossible);
		// The DESTINATION is decided before the string is staged anywhere: a string
		// output stream copies GC array to GC array and must not touch linear memory at
		// all, while the two fd sinks below share one staging copy at HEAP_PTR (which is
		// never advanced past -- they consume it immediately).
		emitRecordArm(w, STREAM, WasmLispCompiler.TYPE_STR_OSTREAM, OUT, () -> {
			emitAppendString(w, NSTR, OUT, SRC, LEN);
			getLocal(w, STR);
		});
		// off = HEAP_PTR + 1 ; len = _str_to_mem - 2 (the content, without the quotes)
		loadMem32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, OFF);
		getLocal(w, NSTR);
		loadMem32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		WasmEmitHelper.emitStrToMemCall(w);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		setLocal(w, LEN);
		refTest(w, STREAM, Type.I31);
		w.write(Instruction.IF, 0x40);
		getLocal(w, STREAM);
		WasmEmitHelper.castI31GetS(w);
		setLocal(w, H);
		// fd_write(h, iov(off, len))
		i32(w, IOV);
		getLocal(w, OFF);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		i32(w, IOV + 4);
		getLocal(w, LEN);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, H);
		i32(w, IOV);
		i32(w, 1);
		i32(w, NWRITTEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_FD_WRITE);
		w.write(Instruction.DROP);
		if (lineStarts) {
			// if (len != 0) _line_mark(h, memory[off + len - 1] != '\n')
			getLocal(w, LEN);
			w.write(Instruction.IF, 0x40);
			getLocal(w, H);
			getLocal(w, OFF);
			getLocal(w, LEN);
			w.write(Instruction.I32_ADD);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
			w.write(Instruction.I32_LOAD8_U, 0x00, 0x00);
			i32(w, 10);
			w.write(Instruction.I32_NE);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_LINE_MARK);
			w.write(Instruction.END);
		}
		w.write(Instruction.ELSE);
		// nil or the symbol t: standard output via _write_str (fresh-line tracking)
		getLocal(w, OFF);
		getLocal(w, LEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR);
		w.write(Instruction.END);
		getLocal(w, STR);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds the _make_str_ostream() function body: a record over an empty buffer.
	 * @return the function body bytes
	 */
	static byte[] buildMakeOutputStreamBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(0);
		i32(w, INITIAL_CAPACITY);
		arrayNewDefault(w, WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, 0);
		structNew(w, WasmLispCompiler.TYPE_STR_OSTREAM);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds the _make_str_istream(str) function body: a record over the string's own
	 * bytes, its cursor behind the opening quote.
	 * @return the function body bytes
	 */
	static byte[] buildMakeInputStreamBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// param: STR=0 (ref)
		w.write(0);
		getLocal(w, 0);
		WasmEmitHelper.emitStrBytesArray(w);
		i32(w, 1);
		structNew(w, WasmLispCompiler.TYPE_STR_ISTREAM);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds the _str_stream_contents(stream) function body: copies the output record's
	 * buffer into one fresh quote-framed heap string and CLEARS the record (CL's
	 * {@code get-output-stream-string} answers what was accumulated AND empties the
	 * stream, so a second call sees only what was written after the first). The buffer
	 * stays, so the writes after this one reuse it.
	 * @return the function body bytes
	 */
	static byte[] buildContentsBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// param: STREAM=0 (ref) ; i32 locals: LEN=1, SIZE=2, ID=3 ; OUT=4 (the record),
		// RESULT=5
		w.write(3);
		w.write(3);
		w.write(Type.I32);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_OSTREAM);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		final int STREAM = 0, LEN = 1, SIZE = 2, ID = 3, OUT = 4, RESULT = 5;

		getLocal(w, STREAM);
		refCast(w, WasmLispCompiler.TYPE_STR_OSTREAM);
		teeLocal(w, OUT);
		outField(w, LENGTH);
		setLocal(w, LEN);
		emitStringOf(w, () -> {
			getLocal(w, OUT);
			outField(w, BUFFER);
		}, () -> i32(w, 0), LEN, SIZE, RESULT);
		getLocal(w, OUT);
		i32(w, 0);
		setOutField(w, LENGTH);
		WasmStringRuntimeBuilder.emitRuntimeString(w, SIZE, RESULT, ID);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits {@code result = } a fresh {@code $str_bytes} holding {@code count} bytes of
	 * another between the frame quotes, and {@code size = } its length. The contents of
	 * an output stream and the line of an input one are runtime strings over it
	 * ({@link WasmStringRuntimeBuilder#emitRuntimeString}).
	 * @param w the writer for the function body being emitted
	 * @param pushSource emits the source array
	 * @param pushFrom emits the first byte's index in it
	 * @param count the i32 local holding the byte count
	 * @param size the i32 local to set to the framed length
	 * @param result the {@code $str_bytes} local to set
	 */
	static void emitStringOf(WasmWriter w, Runnable pushSource, Runnable pushFrom, int count, int size, int result) {
		// result = array.new '"' (count + 2) ; result[1 .. 1 + count) = the bytes
		i32(w, QUOTE);
		getLocal(w, count);
		i32(w, 2);
		w.write(Instruction.I32_ADD);
		teeLocal(w, size);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
		teeLocal(w, result);
		i32(w, 1);
		pushSource.run();
		pushFrom.run();
		getLocal(w, count);
		arrayCopy(w, WasmLispCompiler.TYPE_STR_BYTES, WasmLispCompiler.TYPE_STR_BYTES);
	}

	/**
	 * Builds the {@code _ostream_room(stream, n)} function body: counts {@code n} more
	 * content bytes into the record's length and answers its buffer, which has the room
	 * for them -- the caller stores them at {@code length - n}. A buffer that runs out is
	 * replaced by one twice what is needed, so appending {@code k} bytes one at a time
	 * copies {@code O(k)} bytes in total rather than allocating per write.
	 * @return the function body bytes (signature {@code TYPE_OSTREAM_ROOM})
	 */
	static byte[] buildOstreamRoomBody() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: OUT=0 (the record), N=1 ; i32 local: NEED=2 ; NEW=3
		w.write(2);
		w.write(1);
		w.write(Type.I32);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		final int OUT = 0, N = 1, NEED = 2, NEW = 3;

		// if ((need = out.length + n) > out.buffer.length) -- a closed record has no
		// buffer, and traps here
		getLocal(w, OUT);
		outField(w, LENGTH);
		getLocal(w, N);
		w.write(Instruction.I32_ADD);
		teeLocal(w, NEED);
		getLocal(w, OUT);
		outField(w, BUFFER);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.IF, 0x40);
		getLocal(w, NEED);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		arrayNewDefault(w, WasmLispCompiler.TYPE_STR_BYTES);
		teeLocal(w, NEW);
		i32(w, 0);
		getLocal(w, OUT);
		outField(w, BUFFER);
		i32(w, 0);
		getLocal(w, OUT);
		outField(w, LENGTH);
		arrayCopy(w, WasmLispCompiler.TYPE_STR_BYTES, WasmLispCompiler.TYPE_STR_BYTES);
		getLocal(w, OUT);
		getLocal(w, NEW);
		setOutField(w, BUFFER);
		w.write(Instruction.END);
		getLocal(w, OUT);
		getLocal(w, NEED);
		setOutField(w, LENGTH);
		getLocal(w, OUT);
		outField(w, BUFFER);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Emits a string stream's arm of a function that takes a stream designator: where the
	 * ref local holds a record of the type, {@code answer} leaves the function's answer
	 * on the stack and the function returns it; anything else falls through. The test and
	 * the cast are one branch, which {@code WasmRefTypeFolder} takes away with the arm
	 * where the module makes no such record.
	 * @param w the writer for the function body being emitted
	 * @param stream the ref local holding the stream argument
	 * @param type {@code TYPE_STR_ISTREAM} or {@code TYPE_STR_OSTREAM}
	 * @param record the local of that type to set to the record
	 * @param answer emits the arm
	 */
	static void emitRecordArm(WasmWriter w, int stream, int type, int record, Runnable answer) {
		w.write(Instruction.BLOCK);
		w.writeRefType(true, Type.EQ);
		getLocal(w, stream);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01); // from nullable, to non-null
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ);
		w.writeHeapType(type);
		setLocal(w, record);
		answer.run();
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		w.write(Instruction.DROP);
	}

	/**
	 * Emits the append of a string's content to an output record. Also used by the
	 * {@code _write_line} string-stream branch.
	 * @param w the writer for the function body being emitted
	 * @param str the ref local holding the string
	 * @param out the {@code TYPE_STR_OSTREAM} local holding the record
	 * @param src a {@code $str_bytes} scratch local
	 * @param count an i32 scratch local
	 */
	static void emitAppendString(WasmWriter w, int str, int out, int src, int count) {
		// count = the content's bytes, the string's without the two quotes
		getLocal(w, str);
		WasmEmitHelper.emitStrBytesArray(w);
		teeLocal(w, src);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32(w, 2);
		w.write(Instruction.I32_SUB);
		setLocal(w, count);
		emitRoom(w, out, () -> getLocal(w, count));
		getLocal(w, src);
		i32(w, 1);
		getLocal(w, count);
		arrayCopy(w, WasmLispCompiler.TYPE_STR_BYTES, WasmLispCompiler.TYPE_STR_BYTES);
	}

	/**
	 * Emits the append of ONE literal byte to an output record's buffer -- the newline a
	 * {@code write-line} / {@code fresh-line} owes the stream.
	 * @param w the writer for the function body being emitted
	 * @param out the {@code TYPE_STR_OSTREAM} local holding the record
	 * @param value the byte to append
	 */
	static void emitAppendByte(WasmWriter w, int out, int value) {
		emitRoom(w, out, () -> i32(w, 1));
		i32(w, value);
		arraySet(w, WasmLispCompiler.TYPE_STR_BYTES);
	}

	/** Pushes the buffer with room for n more bytes, and the index they start at. */
	private static void emitRoom(WasmWriter w, int out, Runnable pushN) {
		getLocal(w, out);
		pushN.run();
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_OSTREAM_ROOM);
		getLocal(w, out);
		outField(w, LENGTH);
		pushN.run();
		w.write(Instruction.I32_SUB);
	}

	/**
	 * Emits {@code _close}'s output-record branch: the record's buffer is dropped, so a
	 * second close is a no-op and a write after one traps.
	 * @param w the writer for the function body being emitted
	 * @param stream the ref local holding the record as a value
	 */
	static void emitCloseOutputRecord(WasmWriter w, int stream) {
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_OSTREAM);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(WasmLispCompiler.TYPE_STR_BYTES);
		setOutField(w, BUFFER);
	}

	/**
	 * Pushes whether the ref local holds a string stream's record, of either direction.
	 */
	static void emitIsStringStream(WasmWriter w, int stream) {
		refTest(w, stream, WasmLispCompiler.TYPE_STR_ISTREAM);
		refTest(w, stream, WasmLispCompiler.TYPE_STR_OSTREAM);
		w.write(Instruction.I32_OR);
	}

	/**
	 * Pushes whether the ref local holds a stream's native handle
	 * ({@link am.ik.rontolisp.LispNames#STREAM_HANDLE_P_INTERNAL}).
	 */
	static void emitIsHandle(WasmWriter w, int stream) {
		refTest(w, stream, Type.I31);
		emitIsStringStream(w, stream);
		w.write(Instruction.I32_OR);
	}

	/**
	 * Pushes the WASI descriptor of the stream designator in a ref local, behind the arm
	 * of a string stream: an i31 handle's own, else the standard stream. The test is "is
	 * a handle", not "is nil": nil and the symbol t, what a standard variable holds by
	 * default, both mean the standard stream.
	 * @param w the writer for the function body being emitted
	 * @param stream the ref local holding the designator
	 * @param standard the descriptor of the standard stream
	 */
	static void emitDescriptor(WasmWriter w, int stream, int standard) {
		refTest(w, stream, Type.I31);
		w.write(Instruction.IF, Type.I32.code());
		getLocal(w, stream);
		WasmEmitHelper.castI31GetS(w);
		w.write(Instruction.ELSE);
		i32(w, standard);
		w.write(Instruction.END);
	}

	/**
	 * Pushes the WASI descriptor a byte is read from or written to: a string stream takes
	 * none, so its is a negative one, which every host call refuses.
	 * @param w the writer for the function body being emitted
	 * @param stream the ref local holding the designator
	 * @param standard the descriptor of the standard stream
	 */
	static void emitByteDescriptor(WasmWriter w, int stream, int standard) {
		emitIsStringStream(w, stream);
		w.write(Instruction.IF, Type.I32.code());
		// not -1, whose key the empty pushback has (WasmUtf8StreamDecoder.emitHeld)
		i32(w, -2);
		w.write(Instruction.ELSE);
		emitDescriptor(w, stream, standard);
		w.write(Instruction.END);
	}

	/**
	 * Emits {@code return null} -- a bulk transfer's "declined" -- where the ref local
	 * holds a string stream's record, which has no descriptor.
	 */
	static void emitDeclineStringStream(WasmWriter w, int stream) {
		emitIsStringStream(w, stream);
		w.write(Instruction.IF, 0x40);
		emitReturnNil(w);
		w.write(Instruction.END);
	}

	/**
	 * The locals {@link #emitReadCharArm} works in: the record, its bytes, and i32 ones.
	 *
	 * @param in the {@code TYPE_STR_ISTREAM} record
	 * @param bytes the {@code $str_bytes} it reads
	 * @param next the index behind the bytes taken
	 * @param code the code point
	 * @param left the bytes of the sequence still to take, its lead byte included
	 */
	record ReadCharLocals(int in, int bytes, int next, int code, int left) {
	}

	/**
	 * Emits {@code _read_char}'s string-stream arm: the character at the record's cursor,
	 * which moves behind it, or at the end of the string what {@code onEof} answers. A
	 * sequence the string ends in is its lead byte alone, and so is a byte that leads
	 * none: the cursor never leaves the content.
	 * @param w the body being emitted
	 * @param stream the ref local holding the stream argument
	 * @param l the locals
	 * @param onEof emits the end of file, which leaves the function
	 */
	static void emitReadCharArm(WasmWriter w, int stream, ReadCharLocals l, Runnable onEof) {
		emitRecordArm(w, stream, WasmLispCompiler.TYPE_STR_ISTREAM, l.in(), () -> emitNextChar(w, l, onEof));
	}

	// The body of emitReadCharArm: the character at the record's cursor.
	private static void emitNextChar(WasmWriter w, ReadCharLocals l, Runnable onEof) {
		getLocal(w, l.in());
		inField(w, BYTES);
		setLocal(w, l.bytes());
		// next = cursor + 1 ; the cursor on the closing quote is the end
		getLocal(w, l.in());
		inField(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		teeLocal(w, l.next());
		getLocal(w, l.bytes());
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		onEof.run();
		w.write(Instruction.END);
		getLocal(w, l.bytes());
		getLocal(w, l.in());
		inField(w, CURSOR);
		byteAt(w);
		teeLocal(w, l.code());
		i32(w, 0xC0);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, Type.I32.code());
		// left = the leading ones of the byte, the length of the sequence it leads
		getLocal(w, l.code());
		i32(w, 0xFF);
		w.write(Instruction.I32_XOR);
		w.write(Instruction.I32_CLZ);
		i32(w, 24);
		w.write(Instruction.I32_SUB);
		teeLocal(w, l.left());
		getLocal(w, l.next());
		w.write(Instruction.I32_ADD);
		getLocal(w, l.bytes());
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_LE_U);
		w.write(Instruction.ELSE);
		i32(w, 0);
		w.write(Instruction.END);
		w.write(Instruction.IF, 0x40);
		// code = the lead's payload, then six bits of each byte behind it
		getLocal(w, l.code());
		i32(w, 0x7F);
		getLocal(w, l.left());
		w.write(Instruction.I32_SHR_U);
		w.write(Instruction.I32_AND);
		setLocal(w, l.code());
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, l.code());
		i32(w, 6);
		w.write(Instruction.I32_SHL);
		getLocal(w, l.bytes());
		getLocal(w, l.next());
		byteAt(w);
		i32(w, 0x3F);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_OR);
		setLocal(w, l.code());
		emitIncrement(w, l.next());
		getLocal(w, l.left());
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		teeLocal(w, l.left());
		i32(w, 1);
		w.write(Instruction.I32_GT_U);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, l.in());
		getLocal(w, l.next());
		setInField(w, CURSOR);
		getLocal(w, l.code());
		structNew(w, WasmLispCompiler.TYPE_CHAR);
	}

	/**
	 * Emits {@code _peek_char}'s string-stream arm: what {@code _read_char} answers, the
	 * cursor put back behind it.
	 * @param w the body being emitted
	 * @param stream the ref local holding the stream argument, the first of three
	 * @param in a {@code TYPE_STR_ISTREAM} scratch local
	 * @param cursor an i32 scratch local
	 */
	static void emitPeekCharArm(WasmWriter w, int stream, int in, int cursor) {
		emitRecordArm(w, stream, WasmLispCompiler.TYPE_STR_ISTREAM, in, () -> {
			getLocal(w, in);
			inField(w, CURSOR);
			setLocal(w, cursor);
			getLocal(w, stream);
			getLocal(w, stream + 1);
			getLocal(w, stream + 2);
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(WasmLispCompiler.FUNC_READ_CHAR);
			getLocal(w, in);
			getLocal(w, cursor);
			setInField(w, CURSOR);
		});
	}

	/**
	 * The locals {@link #emitReadLineArm} works in: the record, its bytes and the line's,
	 * and i32 ones.
	 *
	 * @param in the {@code TYPE_STR_ISTREAM} record
	 * @param bytes the {@code $str_bytes} it reads
	 * @param line the {@code $str_bytes} of the answer
	 * @param end the index of the closing quote, then the answer's id
	 * @param pos the index of the byte that ends the line
	 * @param count the line's bytes
	 * @param size the answer's bytes
	 */
	record ReadLineLocals(int in, int bytes, int line, int end, int pos, int count, int size) {
	}

	/**
	 * Emits {@code _read_line}'s string-stream arm: the bytes from the record's cursor to
	 * the next newline or the end as a fresh string, one trailing carriage return
	 * stripped (CRLF parity with the descriptor path), the cursor moved behind the
	 * newline; nil where nothing is left.
	 * @param w the body being emitted
	 * @param stream the ref local holding the stream argument
	 * @param l the locals
	 * @param recordsLineEnd whether the line's missing-newline-p is left in
	 * {@link WasmLispCompiler#READ_LINE_END_ADDR}
	 */
	static void emitReadLineArm(WasmWriter w, int stream, ReadLineLocals l, boolean recordsLineEnd) {
		emitRecordArm(w, stream, WasmLispCompiler.TYPE_STR_ISTREAM, l.in(), () -> emitNextLine(w, l, recordsLineEnd));
	}

	// The body of emitReadLineArm: the line at the record's cursor.
	private static void emitNextLine(WasmWriter w, ReadLineLocals l, boolean recordsLineEnd) {
		getLocal(w, l.in());
		inField(w, BYTES);
		teeLocal(w, l.bytes());
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, l.end());
		getLocal(w, l.in());
		inField(w, CURSOR);
		teeLocal(w, l.pos());
		getLocal(w, l.end());
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		emitReturnNil(w);
		w.write(Instruction.END);
		// while (pos < end && bytes[pos] != '\n') pos++
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, l.pos());
		getLocal(w, l.end());
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		getLocal(w, l.bytes());
		getLocal(w, l.pos());
		byteAt(w);
		i32(w, '\n');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.BR_IF, 1);
		emitIncrement(w, l.pos());
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		if (recordsLineEnd) {
			// memory[READ_LINE_END_ADDR] = pos >= end: no newline ended the line
			i32(w, WasmLispCompiler.READ_LINE_END_ADDR);
			getLocal(w, l.pos());
			getLocal(w, l.end());
			w.write(Instruction.I32_GE_U);
			w.write(Instruction.I32_STORE, 0x02, 0x00);
		}
		// count = pos - cursor, less one where that is not 0 and a '\r' ends the line
		getLocal(w, l.pos());
		getLocal(w, l.in());
		inField(w, CURSOR);
		w.write(Instruction.I32_SUB);
		teeLocal(w, l.count());
		getLocal(w, l.count());
		i32(w, 0);
		w.write(Instruction.I32_NE);
		getLocal(w, l.bytes());
		getLocal(w, l.pos());
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		byteAt(w);
		i32(w, '\r');
		w.write(Instruction.I32_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.I32_SUB);
		setLocal(w, l.count());
		emitStringOf(w, () -> getLocal(w, l.bytes()), () -> {
			getLocal(w, l.in());
			inField(w, CURSOR);
		}, l.count(), l.size(), l.line());
		// cursor = pos + (pos < end), behind the newline
		getLocal(w, l.in());
		getLocal(w, l.pos());
		getLocal(w, l.pos());
		getLocal(w, l.end());
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.I32_ADD);
		setInField(w, CURSOR);
		WasmStringRuntimeBuilder.emitRuntimeString(w, l.size(), l.line(), l.end());
	}

	/**
	 * Pushes whether the string input stream in a ref local has a character left.
	 * @param w the writer for the function body being emitted
	 * @param stream the ref local holding the record as a value
	 */
	static void emitHasNext(WasmWriter w, int stream) {
		// cursor + 1 < bytes.length
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_ISTREAM);
		inField(w, CURSOR);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_ISTREAM);
		inField(w, BYTES);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
		w.write(Instruction.I32_LT_U);
	}

	/**
	 * The locals the two {@code file-position} arms work in. The arms answer and RETURN
	 * from the enclosing body, or fall through when the stream is not a string stream.
	 *
	 * @param p an i32 byte cursor
	 * @param n an i32 character count
	 * @param end the i32 byte bound of the content
	 * @param bytes the {@code $str_bytes} the content is in
	 */
	record PositionLocals(int p, int n, int end, int bytes) {
	}

	/**
	 * Emits {@code _file_position}'s string-stream arm ({@code .kb/read-load-streams.md},
	 * "String streams"): an input record answers the characters its cursor has passed, an
	 * output record the characters written since it was last emptied, a closed one nil. A
	 * character is every byte that is not a UTF-8 continuation byte.
	 * @param w the body being emitted
	 * @param stream the ref local holding the stream argument
	 * @param l the scratch locals
	 */
	static void emitPositionQueryArm(WasmWriter w, int stream, PositionLocals l) {
		emitIsStringStream(w, stream);
		w.write(Instruction.IF, 0x40);
		emitContent(w, stream, l, () -> {
			getLocal(w, stream);
			refCast(w, WasmLispCompiler.TYPE_STR_ISTREAM);
			inField(w, CURSOR);
		});
		i32(w, 0);
		setLocal(w, l.n());
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, l.p());
		getLocal(w, l.end());
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.BR_IF, 1);
		getLocal(w, l.n());
		emitLeadsCharacter(w, l);
		w.write(Instruction.I32_ADD);
		setLocal(w, l.n());
		emitIncrement(w, l.p());
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		getLocal(w, l.n());
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
	}

	/**
	 * Emits {@code _file_position_set}'s string-stream arm: an input record moves its
	 * cursor to the character index -- {@code -1} is the end, what {@code :end} is
	 * rewritten to -- and answers t, or nil for an index past the end; an output record
	 * answers t only where it already is (its length, or {@code -1}); a closed one, and a
	 * position that is not a fixnum, nil.
	 * @param w the body being emitted
	 * @param pos the ref local holding the position argument
	 * @param stream the ref local holding the stream argument
	 * @param l the scratch locals
	 */
	static void emitPositionSetArm(WasmWriter w, int pos, int stream, PositionLocals l) {
		emitIsStringStream(w, stream);
		w.write(Instruction.IF, 0x40);
		// the target index; a position that is not a fixnum cannot be one
		refTest(w, pos, Type.I31);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		emitReturnNil(w);
		w.write(Instruction.END);
		getLocal(w, pos);
		WasmEmitHelper.castI31GetS(w);
		setLocal(w, l.n());
		emitContent(w, stream, l, () -> {
			getLocal(w, l.bytes());
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
		});
		getLocal(w, l.n());
		i32(w, -1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, l.end());
		setLocal(w, l.p());
		w.write(Instruction.ELSE);
		// p stops at the lead byte with n characters in front of it, or at the end with
		// that many counted; short of it (a negative n is never reached): nil
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		getLocal(w, l.p());
		getLocal(w, l.end());
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		getLocal(w, l.n());
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 2);
		emitReturnNil(w);
		w.write(Instruction.END);
		emitLeadsCharacter(w, l);
		w.write(Instruction.IF, 0x40);
		getLocal(w, l.n());
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.BR_IF, 2);
		getLocal(w, l.n());
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		setLocal(w, l.n());
		w.write(Instruction.END);
		emitIncrement(w, l.p());
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		refTest(w, stream, WasmLispCompiler.TYPE_STR_ISTREAM);
		w.write(Instruction.IF, 0x40);
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_ISTREAM);
		getLocal(w, l.p());
		setInField(w, CURSOR);
		w.write(Instruction.ELSE);
		getLocal(w, l.p());
		getLocal(w, l.end());
		w.write(Instruction.I32_NE);
		w.write(Instruction.IF, 0x40);
		emitReturnNil(w);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitReturnTrue(w);
		w.write(Instruction.END);
	}

	/**
	 * Sets {@code bytes}, {@code p} and {@code end} to the array a string stream's
	 * content is in and its bounds, the end of an input one's as given; returns nil for a
	 * closed output record.
	 */
	private static void emitContent(WasmWriter w, int stream, PositionLocals l, Runnable pushInputEnd) {
		refTest(w, stream, WasmLispCompiler.TYPE_STR_ISTREAM);
		w.write(Instruction.IF, 0x40);
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_ISTREAM);
		inField(w, BYTES);
		setLocal(w, l.bytes());
		i32(w, 1);
		setLocal(w, l.p());
		pushInputEnd.run();
		setLocal(w, l.end());
		w.write(Instruction.ELSE);
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_OSTREAM);
		outField(w, BUFFER);
		teeLocal(w, l.bytes());
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF, 0x40);
		emitReturnNil(w);
		w.write(Instruction.END);
		i32(w, 0);
		setLocal(w, l.p());
		getLocal(w, stream);
		refCast(w, WasmLispCompiler.TYPE_STR_OSTREAM);
		outField(w, LENGTH);
		setLocal(w, l.end());
		w.write(Instruction.END);
	}

	/** Pushes whether the byte at {@code p} is no UTF-8 continuation byte. */
	private static void emitLeadsCharacter(WasmWriter w, PositionLocals l) {
		getLocal(w, l.bytes());
		getLocal(w, l.p());
		byteAt(w);
		i32(w, 0xC0);
		w.write(Instruction.I32_AND);
		i32(w, 0x80);
		w.write(Instruction.I32_NE);
	}

	private static void emitIncrement(WasmWriter w, int local) {
		getLocal(w, local);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		setLocal(w, local);
	}

	private static void emitReturnNil(WasmWriter w) {
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.RETURN);
	}

	/**
	 * Builds the {@code _fresh_line_stream(dest)} body: fresh-line for an explicit or
	 * redirected destination. nil / the symbol t is standard output (the
	 * {@code LINE_START_ADDR} tracking); a string output stream's record appends a
	 * newline only when the last byte written is not one (an empty record is at a line
	 * start); an i31 handle (a WASI fd) writes one only when its byte in the line table
	 * is set ({@link #buildLineMarkBody}). Answers t when it wrote the newline, nil when
	 * it did not.
	 * @param newlineOff the linear-memory offset of the static {@code "\n"} literal
	 * @param lineTable the module global holding the line table
	 * @return the function body bytes
	 */
	static byte[] buildFreshLineStreamBody(int newlineOff, int lineTable) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: DEST=0 (ref) ; i32 local: H=1 ; OUT=2 (the record)
		w.write(2);
		w.write(1);
		w.write(Type.I32);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_OSTREAM);
		final int DEST = 0, H = 1, OUT = 2;
		final int IOV = WasmLispCompiler.IOV_OFFSET;
		final int NWRITTEN = WasmLispCompiler.NWRITTEN_OFFSET;
		emitRecordArm(w, DEST, WasmLispCompiler.TYPE_STR_OSTREAM, OUT, () -> {
			// A record nothing was written to is AT a line start; otherwise the last
			// content byte decides.
			getLocal(w, OUT);
			outField(w, LENGTH);
			w.write(Instruction.IF, 0x40);
			getLocal(w, OUT);
			outField(w, BUFFER);
			getLocal(w, OUT);
			outField(w, LENGTH);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
			byteAt(w);
			i32(w, 10);
			w.write(Instruction.I32_NE);
			w.write(Instruction.IF, 0x40);
			emitAppendByte(w, OUT, 10);
			emitReturnTrue(w);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ);
		});
		refTest(w, DEST, Type.I31);
		w.write(Instruction.IF, 0x40);
		getLocal(w, DEST);
		WasmEmitHelper.castI31GetS(w);
		setLocal(w, H);
		// a WASI fd, past column 0 when the table says so
		getGlobal(w, lineTable);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, H);
		emitLineTableLength(w, lineTable);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.IF, 0x40);
		emitLineTable(w, lineTable);
		getLocal(w, H);
		byteAt(w);
		w.write(Instruction.IF, 0x40);
		emitLineTable(w, lineTable);
		getLocal(w, H);
		i32(w, 0);
		arraySet(w, WasmLispCompiler.TYPE_STR_BYTES);
		i32(w, IOV);
		i32(w, newlineOff);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		i32(w, IOV + 4);
		i32(w, 1);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, H);
		i32(w, IOV);
		i32(w, 1);
		i32(w, NWRITTEN);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_FD_WRITE);
		w.write(Instruction.DROP);
		emitReturnTrue(w);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		emitReturnNil(w);
		w.write(Instruction.END);
		// nil or the symbol t: standard output via the LINE_START tracking
		i32(w, WasmLispCompiler.LINE_START_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.IF, 0x40);
		i32(w, newlineOff);
		i32(w, 1);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_WRITE_STR);
		emitReturnTrue(w);
		w.write(Instruction.END);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * Builds the {@code _line_mark(fd, mid)} body: {@code mid} into the descriptor's byte
	 * of the line table, a {@code $str_bytes} array in a module global because a
	 * descriptor number has no bound and a reactor's arena resets between calls, created
	 * at the first descriptor past column 0 and doubled from there. A descriptor past its
	 * end was never marked, so a line start has nothing to clear.
	 * @param lineTable the module global holding the line table
	 * @return the function body bytes
	 */
	static byte[] buildLineMarkBody(int lineTable) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: FD=0, MID=1 ; local NEW=2 (the grown table)
		w.write(1);
		w.write(1);
		w.writeRefType(true, WasmLispCompiler.TYPE_STR_BYTES);
		final int FD = 0, MID = 1, NEW = 2;
		// if (table == null || fd >= table.length) {
		getGlobal(w, lineTable);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.IF);
		w.write(Type.I32);
		i32(w, 1);
		w.write(Instruction.ELSE);
		getLocal(w, FD);
		emitLineTableLength(w, lineTable);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.END);
		w.write(Instruction.IF, 0x40);
		// if (!mid) return;
		getLocal(w, MID);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// new = array.new_default((fd + 8) * 2);
		getLocal(w, FD);
		i32(w, 8);
		w.write(Instruction.I32_ADD);
		i32(w, 1);
		w.write(Instruction.I32_SHL);
		arrayNewDefault(w, WasmLispCompiler.TYPE_STR_BYTES);
		setLocal(w, NEW);
		// if (table != null) copy it over
		getGlobal(w, lineTable);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.IF, 0x40);
		getLocal(w, NEW);
		i32(w, 0);
		emitLineTable(w, lineTable);
		i32(w, 0);
		emitLineTableLength(w, lineTable);
		arrayCopy(w, WasmLispCompiler.TYPE_STR_BYTES, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.END);
		getLocal(w, NEW);
		setGlobal(w, lineTable);
		w.write(Instruction.END);
		// table[fd] = mid
		emitLineTable(w, lineTable);
		getLocal(w, FD);
		getLocal(w, MID);
		arraySet(w, WasmLispCompiler.TYPE_STR_BYTES);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/** Pushes the line table, cast to its array type. */
	private static void emitLineTable(WasmWriter w, int lineTable) {
		getGlobal(w, lineTable);
		refCast(w, WasmLispCompiler.TYPE_STR_BYTES);
	}

	/** Pushes the length of the line table. */
	private static void emitLineTableLength(WasmWriter w, int lineTable) {
		emitLineTable(w, lineTable);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN);
	}

	/** Emits {@code return t}. */
	private static void emitReturnTrue(WasmWriter w) {
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_T_SYM);
		w.write(Instruction.RETURN);
	}

	// === low-level emit helpers ===

	/** Pushes whether the ref local holds a value of the heap type. */
	private static void refTest(WasmWriter w, int local, Type heapType) {
		getLocal(w, local);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(heapType);
	}

	/** Pushes whether the ref local holds a value of the type at the index. */
	private static void refTest(WasmWriter w, int local, int typeIndex) {
		getLocal(w, local);
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(typeIndex);
	}

	/** Pushes the byte of the {@code $str_bytes} and the index on the stack. */
	private static void byteAt(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET_U);
		w.writeUnsignedLeb128(WasmLispCompiler.TYPE_STR_BYTES);
	}

	/** Pushes a field of the input record on the stack. */
	private static void inField(WasmWriter w, int field) {
		structField(w, Instruction.STRUCT_GET, WasmLispCompiler.TYPE_STR_ISTREAM, field);
	}

	private static void setInField(WasmWriter w, int field) {
		structField(w, Instruction.STRUCT_SET, WasmLispCompiler.TYPE_STR_ISTREAM, field);
	}

	/** Pushes a field of the output record on the stack. */
	private static void outField(WasmWriter w, int field) {
		structField(w, Instruction.STRUCT_GET, WasmLispCompiler.TYPE_STR_OSTREAM, field);
	}

	private static void setOutField(WasmWriter w, int field) {
		structField(w, Instruction.STRUCT_SET, WasmLispCompiler.TYPE_STR_OSTREAM, field);
	}

	private static void structField(WasmWriter w, int instruction, int type, int field) {
		w.write(Instruction.GC_PREFIX, instruction);
		w.writeUnsignedLeb128(type);
		w.writeUnsignedLeb128(field);
	}

	private static void structNew(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
		w.writeUnsignedLeb128(type);
	}

	private static void getLocal(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void setLocal(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void teeLocal(WasmWriter w, int slot) {
		w.write(Instruction.TEE_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void getGlobal(WasmWriter w, int index) {
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(index);
	}

	private static void setGlobal(WasmWriter w, int index) {
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(index);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static void arraySet(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_SET);
		w.writeUnsignedLeb128(type);
	}

	private static void arrayNewDefault(WasmWriter w, int type) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
		w.writeUnsignedLeb128(type);
	}

	private static void arrayCopy(WasmWriter w, int dstType, int srcType) {
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_COPY);
		w.writeUnsignedLeb128(dstType);
		w.writeUnsignedLeb128(srcType);
	}

	private static void refCast(WasmWriter w, int typeIndex) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(typeIndex);
	}

	private static void loadMem32(WasmWriter w, int addr) {
		i32(w, addr);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

}
