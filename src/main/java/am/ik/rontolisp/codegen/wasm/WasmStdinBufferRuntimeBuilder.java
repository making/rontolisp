package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds {@code _fd_read}, the one door every runtime reader of a WASI descriptor takes
 * to the host's {@code fd_read} -- the byte fetch of {@code _read_char} /
 * {@code _peek_char} ({@link WasmUtf8StreamDecoder#emitNextByte}), the blocks of
 * {@code _read_seq_chars}, {@code read-byte} and the packed {@code read-sequence}
 * ({@code .kb/character-sequence-io.md}, "The standard input's buffer").
 *
 * <p>
 * {@code _fd_read(fd, iov, cnt, nread) -> errno} has {@code fd_read}'s signature and
 * contract, and for every descriptor but 0 it is {@code fd_read}. The standard input is
 * served out of one buffer of {@link #BUFFER_BYTES}, which a read finding it empty
 * refills with ONE host read. That read asks for a whole buffer and the host answers with
 * what it has -- one line of a terminal, what a pipe holds -- so a program reading a line
 * waits for that line and no more, as when it took one byte a host call. A read of a
 * buffer or more finding it empty goes to the host directly. Only the first iovec is
 * read: every caller passes one.
 *
 * <p>
 * The buffer is a region of linear memory the layout reserves for it alone
 * ({@link #REGION_BYTES} above the literal staging block): the position and end of what
 * it holds, then its bytes. Not the bump heap: {@code _read_line} builds its line above
 * {@code HEAP_PTR} without reserving it, so a block staged there would land on the line.
 */
final class WasmStdinBufferRuntimeBuilder {

	/** The standard input's buffer, in bytes. */
	static final int BUFFER_BYTES = 8192;

	/** The region the layout reserves: the position and end cells, then the bytes. */
	static final int REGION_BYTES = 8 + BUFFER_BYTES;

	private WasmStdinBufferRuntimeBuilder() {
	}

	/**
	 * Builds the {@code _fd_read} body.
	 * @param base the address of the reserved region, or -1 when the program has none
	 * (then the body is {@code fd_read} itself)
	 * @return the function body bytes
	 */
	static byte[] buildFdReadBody(int base) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		// params: FD=0, IOV=1, CNT=2, NREAD=3 ; i32 locals: TARGET=4, LEN=5, N=6,
		// ERRNO=7, POS=8
		final int FD = 0, IOV = 1, CNT = 2, NREAD = 3, TARGET = 4, LEN = 5, N = 6, ERRNO = 7, POS = 8;
		if (base < 0) {
			w.write(0);
			hostRead(w, FD, IOV, CNT, NREAD);
			w.write(Instruction.END);
			return body.toByteArray();
		}
		final int position = base;
		final int end = base + 4;
		final int bytes = base + 8;
		w.write(1);
		w.write(5);
		w.write(Type.I32);

		// Any descriptor but the standard input: the host's read.
		getLocal(w, FD);
		w.write(Instruction.IF, 0x40);
		hostRead(w, FD, IOV, CNT, NREAD);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		getLocal(w, IOV);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		setLocal(w, TARGET);
		getLocal(w, IOV);
		w.write(Instruction.I32_LOAD, 0x02, 0x04);
		setLocal(w, LEN);
		load(w, position);
		setLocal(w, POS);

		// --- an empty buffer: refill it ---------------------------------------------
		load(w, end);
		getLocal(w, POS);
		w.write(Instruction.I32_LE_S);
		w.write(Instruction.IF, 0x40);
		// A read of nothing, or of a buffer or more, goes to the host as it is:
		// len - 1 >=u BUFFER_BYTES - 1.
		getLocal(w, LEN);
		i32(w, 1);
		w.write(Instruction.I32_SUB);
		i32(w, BUFFER_BYTES - 1);
		w.write(Instruction.I32_GE_U);
		w.write(Instruction.IF, 0x40);
		hostRead(w, FD, IOV, CNT, NREAD);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		// errno = fd_read(0, (bytes, BUFFER_BYTES), 1, nread) through the caller's own
		// iovec, given back its two words after
		getLocal(w, IOV);
		i32(w, bytes);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, IOV);
		i32(w, BUFFER_BYTES);
		w.write(Instruction.I32_STORE, 0x02, 0x04);
		getLocal(w, FD);
		getLocal(w, IOV);
		i32(w, 1);
		getLocal(w, NREAD);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_FD_READ);
		setLocal(w, ERRNO);
		getLocal(w, IOV);
		getLocal(w, TARGET);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, IOV);
		getLocal(w, LEN);
		w.write(Instruction.I32_STORE, 0x02, 0x04);
		// The end of the input, or a failed read: nothing read, and what the host said.
		getLocal(w, ERRNO);
		getLocal(w, NREAD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.I32_EQZ);
		w.write(Instruction.I32_OR);
		w.write(Instruction.IF, 0x40);
		getLocal(w, NREAD);
		i32(w, 0);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, ERRNO);
		w.write(Instruction.RETURN);
		w.write(Instruction.END);
		i32(w, 0);
		setLocal(w, POS);
		i32(w, end);
		getLocal(w, NREAD);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		w.write(Instruction.END);

		// --- serve n = min(len, end - pos) bytes out of the buffer --------------------
		load(w, end);
		getLocal(w, POS);
		w.write(Instruction.I32_SUB);
		setLocal(w, N);
		getLocal(w, LEN);
		getLocal(w, N);
		getLocal(w, LEN);
		getLocal(w, N);
		w.write(Instruction.I32_LT_U);
		w.write(Instruction.SELECT);
		setLocal(w, N);
		// target[0, n) = bytes[pos, pos + n)
		getLocal(w, TARGET);
		i32(w, bytes);
		getLocal(w, POS);
		w.write(Instruction.I32_ADD);
		getLocal(w, N);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.MEMORY_COPY);
		w.write(0x00, 0x00);
		i32(w, position);
		getLocal(w, POS);
		getLocal(w, N);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		getLocal(w, NREAD);
		getLocal(w, N);
		w.write(Instruction.I32_STORE, 0x02, 0x00);
		i32(w, 0);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// fd_read(fd, iov, cnt, nread), its errno left on the stack
	private static void hostRead(WasmWriter w, int fd, int iov, int cnt, int nread) {
		getLocal(w, fd);
		getLocal(w, iov);
		getLocal(w, cnt);
		getLocal(w, nread);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_FD_READ);
	}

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

	private static void load(WasmWriter w, int addr) {
		i32(w, addr);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
	}

}
