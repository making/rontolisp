package am.ik.rontolisp.wasi.io;

import java.io.IOException;
import java.util.Arrays;

import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitImport;

/**
 * The byte streams of {@code wasi:io/streams@0.2.2}: what another interface hands a
 * program to read from or write into, such as the body of a value of
 * {@code wasi:blobstore}. A stream is a resource, so it is an object the program closes;
 * {@link #inputStream(InputStream)} and {@link #outputStream(OutputStream)} make a
 * {@code java.io} stream of one.
 *
 * <p>
 * A failed call throws a {@link WitException} carrying a {@link StreamError}:
 * {@link StreamError.Closed} at the end of an input stream or where the other side has
 * gone, {@link StreamError.LastOperationFailed} where the host reports why.
 */
@WitImport(value = "wasi:io/streams", wit = "/am/ik/rontolisp/wasi/blobstore/wit")
public interface Streams {

	/**
	 * The most a {@link OutputStream#blockingWriteAndFlush(byte[])} takes in one call.
	 */
	int BLOCKING_WRITE_LIMIT = 4096;

	/**
	 * A stream the program reads.
	 */
	interface InputStream extends AutoCloseable {

		/**
		 * Reads what the stream holds now.
		 * @param len the most to read
		 * @return the bytes read, perhaps none
		 * @throws WitException carrying a {@link StreamError}
		 */
		byte[] read(long len);

		/**
		 * Reads, waiting until there is at least one byte or the stream has ended.
		 * @param len the most to read
		 * @return the bytes read
		 * @throws WitException carrying {@link StreamError.Closed} at the end
		 */
		byte[] blockingRead(long len);

		/**
		 * Skips what the stream holds now.
		 * @param len the most to skip
		 * @return how many bytes were skipped
		 * @throws WitException carrying a {@link StreamError}
		 */
		long skip(long len);

		/**
		 * Skips, waiting as {@link #blockingRead(long)} does.
		 * @param len the most to skip
		 * @return how many bytes were skipped
		 * @throws WitException carrying {@link StreamError.Closed} at the end
		 */
		long blockingSkip(long len);

		/**
		 * Gives the stream back.
		 */
		@Override
		void close();

	}

	/**
	 * A stream the program writes.
	 */
	interface OutputStream extends AutoCloseable {

		/**
		 * How many bytes {@link #write(byte[])} takes now.
		 * @return the count
		 * @throws WitException carrying a {@link StreamError}
		 */
		long checkWrite();

		/**
		 * Writes at most what {@link #checkWrite()} answered.
		 * @param contents the bytes
		 * @throws WitException carrying a {@link StreamError}
		 */
		void write(byte[] contents);

		/**
		 * Writes and flushes, waiting until the stream has taken them.
		 * @param contents at most {@link Streams#BLOCKING_WRITE_LIMIT} bytes
		 * @throws WitException carrying a {@link StreamError}
		 */
		void blockingWriteAndFlush(byte[] contents);

		/**
		 * Asks the stream to pass on what it was given.
		 * @throws WitException carrying a {@link StreamError}
		 */
		void flush();

		/**
		 * Flushes, waiting until it is done.
		 * @throws WitException carrying a {@link StreamError}
		 */
		void blockingFlush();

		/**
		 * Writes zero bytes, as {@link #write(byte[])} does.
		 * @param len how many
		 * @throws WitException carrying a {@link StreamError}
		 */
		void writeZeroes(long len);

		/**
		 * Writes zero bytes and flushes, waiting as
		 * {@link #blockingWriteAndFlush(byte[])} does.
		 * @param len how many, at most {@link Streams#BLOCKING_WRITE_LIMIT}
		 * @throws WitException carrying a {@link StreamError}
		 */
		void blockingWriteZeroesAndFlush(long len);

		/**
		 * Writes what an input stream holds now.
		 * @param src the stream read
		 * @param len the most to move
		 * @return how many bytes were moved
		 * @throws WitException carrying a {@link StreamError}
		 */
		long splice(InputStream src, long len);

		/**
		 * Moves bytes, waiting as {@link InputStream#blockingRead(long)} does.
		 * @param src the stream read
		 * @param len the most to move
		 * @return how many bytes were moved
		 * @throws WitException carrying {@link StreamError.Closed} at the end of
		 * {@code src}
		 */
		long blockingSplice(InputStream src, long len);

		/**
		 * Gives the stream back: where it is a value's body, the end of the value.
		 */
		@Override
		void close();

	}

	/**
	 * Why a call on a stream failed.
	 */
	sealed interface StreamError {

		/**
		 * The call failed; the stream is no longer usable.
		 *
		 * @param value what the host says about it, a resource to close
		 */
		record LastOperationFailed(Errors.Error value) implements StreamError {
		}

		/**
		 * The stream has ended: an input stream has nothing more, or the side reading an
		 * output stream has gone.
		 */
		record Closed() implements StreamError {
		}

	}

	/**
	 * A {@code java.io.InputStream} of a stream: a read waits as
	 * {@link InputStream#blockingRead(long)} does, its end is the stream's, and
	 * {@code close()} closes the stream.
	 * @param stream the stream
	 * @return the {@code java.io} stream
	 */
	static java.io.InputStream inputStream(InputStream stream) {
		return new java.io.InputStream() {

			private byte[] held = new byte[0];

			private int at;

			private boolean ended;

			@Override
			public int read() throws IOException {
				byte[] one = new byte[1];
				return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
			}

			@Override
			public int read(byte[] into, int offset, int length) throws IOException {
				if (length == 0) {
					return 0;
				}
				while (this.at == this.held.length) {
					if (this.ended) {
						return -1;
					}
					try {
						this.held = stream.blockingRead(Math.max(length, 8192));
						this.at = 0;
					}
					catch (WitException e) {
						if (e.error() instanceof StreamError.Closed) {
							this.ended = true;
							return -1;
						}
						throw failed(e);
					}
				}
				int count = Math.min(length, this.held.length - this.at);
				System.arraycopy(this.held, this.at, into, offset, count);
				this.at += count;
				return count;
			}

			@Override
			public void close() {
				stream.close();
			}
		};
	}

	/**
	 * A {@code java.io.OutputStream} of a stream: what is written goes in pieces of
	 * {@link #BLOCKING_WRITE_LIMIT} bytes through
	 * {@link OutputStream#blockingWriteAndFlush(byte[])}, and {@code close()} closes the
	 * stream.
	 * @param stream the stream
	 * @return the {@code java.io} stream
	 */
	static java.io.OutputStream outputStream(OutputStream stream) {
		return new java.io.OutputStream() {

			@Override
			public void write(int octet) throws IOException {
				write(new byte[] { (byte) octet }, 0, 1);
			}

			@Override
			public void write(byte[] octets, int offset, int length) throws IOException {
				for (int at = offset; at < offset + length; at += BLOCKING_WRITE_LIMIT) {
					try {
						stream.blockingWriteAndFlush(
								Arrays.copyOfRange(octets, at, Math.min(offset + length, at + BLOCKING_WRITE_LIMIT)));
					}
					catch (WitException e) {
						throw failed(e);
					}
				}
			}

			@Override
			public void close() {
				stream.close();
			}
		};
	}

	// A stream's error arm as the IOException a java.io stream throws: what the host
	// says about it, the error resource closed once read.
	private static IOException failed(WitException e) {
		if (e.error() instanceof StreamError.LastOperationFailed failed) {
			try (Errors.Error error = failed.value()) {
				return new IOException(error.toDebugString(), e);
			}
		}
		return new IOException("the stream has ended", e);
	}

}
