package am.ik.rontolisp.wasi.blobstore;

import am.ik.rontolisp.wasi.io.Streams;
import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitImport;

/**
 * The values of {@code wasi:blobstore/types@0.2.0-draft}: an object's bytes on their way
 * into a container ({@link OutgoingValue}) and out of one ({@link IncomingValue}), and
 * what a container and an object are described by.
 *
 * <pre>
 * Types.OutgoingValue value = types.outgoingValueNewOutgoingValue();
 * try (OutputStream body = Streams.outputStream(value.outgoingValueWriteBody())) {
 *     body.write(octets);
 * }
 * container.writeData("report.txt", value);
 * types.outgoingValueFinish(value);
 * </pre>
 *
 * <p>
 * A call the host cannot answer throws a {@link WitException} carrying its error, a
 * {@code String}.
 */
@WitImport(value = "wasi:blobstore/types", wit = "wit")
public interface Types {

	/**
	 * A value to write, empty.
	 * @return the value
	 */
	OutgoingValue outgoingValueNewOutgoingValue();

	/**
	 * Ends a value: where {@link Containers.Container#writeData(String, OutgoingValue)}
	 * named an object for it, the object is what its body holds from now on. Its body
	 * must be closed first.
	 * @param value the value, closed by the call
	 */
	void outgoingValueFinish(OutgoingValue value);

	/**
	 * A value's bytes, all of them at once.
	 * @param value the value, closed by the call
	 * @return the bytes
	 */
	byte[] incomingValueIncomingValueConsumeSync(IncomingValue value);

	/**
	 * A value's bytes as a stream, read as they come.
	 * @param value the value, closed by the call
	 * @return the stream, which the program closes
	 */
	Streams.InputStream incomingValueIncomingValueConsumeAsync(IncomingValue value);

	/**
	 * The bytes of an object being written.
	 */
	interface OutgoingValue extends AutoCloseable {

		/**
		 * The stream the value's bytes are written into; there is one, and it is closed
		 * before {@link Types#outgoingValueFinish(OutgoingValue)}.
		 * @return the stream
		 * @throws WitException carrying {@code null} when it was asked for before
		 */
		Streams.OutputStream outgoingValueWriteBody();

		/**
		 * Gives the value back unfinished: no object is written.
		 */
		@Override
		void close();

	}

	/**
	 * The bytes of an object read, held as they were when it was read.
	 */
	interface IncomingValue extends AutoCloseable {

		/**
		 * How many bytes the value holds.
		 * @return the count
		 */
		long size();

		/**
		 * Gives the value back unread.
		 */
		@Override
		void close();

	}

	/**
	 * A container, as {@link Containers.Container#info()} describes it.
	 *
	 * @param name its name
	 * @param createdAt when it was made, in seconds since the Unix epoch, where the host
	 * knows it: 0 where it does not
	 */
	record ContainerMetadata(String name, long createdAt) {
	}

	/**
	 * An object, as {@link Containers.Container#objectInfo(String)} describes it.
	 *
	 * @param name its name
	 * @param container its container's name
	 * @param createdAt when it was written, in seconds since the Unix epoch
	 * @param size how many bytes it holds
	 */
	record ObjectMetadata(String name, String container, long createdAt, long size) {
	}

	/**
	 * An object named by its container and its name, for
	 * {@link Blobstore#copyObject(ObjectId, ObjectId)} and
	 * {@link Blobstore#moveObject(ObjectId, ObjectId)}.
	 *
	 * @param container the container's name
	 * @param object the object's name
	 */
	record ObjectId(String container, String object) {
	}

}
