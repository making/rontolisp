package am.ik.rontolisp.wasi.blobstore;

import java.util.List;

import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitImport;

/**
 * The containers of {@code wasi:blobstore/container@0.2.0-draft}: a container holds
 * objects by name, each the bytes of a file. {@link Blobstore} opens one.
 *
 * <p>
 * A call the host cannot answer throws a {@link WitException} carrying its error, a
 * {@code String}.
 */
@WitImport(value = "wasi:blobstore/container", wit = "wit")
public interface Containers {

	/**
	 * A container, a resource the program closes; closing it leaves its objects.
	 */
	interface Container extends AutoCloseable {

		/**
		 * The container's name.
		 * @return the name
		 */
		String name();

		/**
		 * What describes the container.
		 * @return its metadata
		 */
		Types.ContainerMetadata info();

		/**
		 * An object's bytes, or a part of them.
		 * @param name the object
		 * @param start the first byte's offset
		 * @param end the last byte's offset, inclusive; past the end of the object, the
		 * end ({@code Long.MAX_VALUE} for the whole object)
		 * @return the value, which the program consumes or closes
		 */
		Types.IncomingValue getData(String name, long start, long end);

		/**
		 * Names the object a value is written to, which
		 * {@link Types#outgoingValueFinish(Types.OutgoingValue)} writes: a new object, or
		 * the bytes of one of that name replaced.
		 * @param name the object
		 * @param data the value, still the program's
		 */
		void writeData(String name, Types.OutgoingValue data);

		/**
		 * The names of the container's objects, in an order the host chooses.
		 * @return the names, read in pieces
		 */
		StreamObjectNames listObjects();

		/**
		 * Deletes an object; an object that is not there is no error.
		 * @param name the object
		 */
		void deleteObject(String name);

		/**
		 * Deletes objects.
		 * @param names the objects
		 */
		void deleteObjects(List<String> names);

		/**
		 * Whether the container holds an object.
		 * @param name the object
		 * @return {@code true} if it does
		 */
		boolean hasObject(String name);

		/**
		 * What describes an object.
		 * @param name the object
		 * @return its metadata
		 */
		Types.ObjectMetadata objectInfo(String name);

		/**
		 * Deletes every object of the container.
		 */
		void clear();

		/**
		 * Gives the container back.
		 */
		@Override
		void close();

	}

	/**
	 * The names of a container's objects, read so many at a time.
	 */
	interface StreamObjectNames extends AutoCloseable {

		/**
		 * The next names.
		 * @param len the most to read
		 * @return the names read and whether they were the last
		 */
		NamesRead readStreamObjectNames(long len);

		/**
		 * Skips names.
		 * @param num the most to skip
		 * @return how many were skipped and whether they were the last
		 */
		NamesSkipped skipStreamObjectNames(long num);

		/**
		 * Gives the names back.
		 */
		@Override
		void close();

	}

	/**
	 * What {@link StreamObjectNames#readStreamObjectNames(long)} read.
	 *
	 * @param names the names, perhaps none
	 * @param end whether no name is left after them
	 */
	record NamesRead(List<String> names, boolean end) {
	}

	/**
	 * What {@link StreamObjectNames#skipStreamObjectNames(long)} skipped.
	 *
	 * @param count how many names
	 * @param end whether no name is left after them
	 */
	record NamesSkipped(long count, boolean end) {
	}

}
