package am.ik.rontolisp.wasi.blobstore;

import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitImport;

/**
 * The program's files, {@code wasi:blobstore/blobstore@0.2.0-draft}: containers of
 * objects by name, which the host keeps -- an upload, a report the program made.
 *
 * <pre>
 * Blobstore blobstore = ServiceLoader.load(Blobstore.class).findFirst().orElseThrow();
 * Types types = ServiceLoader.load(Types.class).findFirst().orElseThrow();
 * try (Containers.Container files = blobstore.getContainer("files")) {
 *     byte[] octets = types.incomingValueIncomingValueConsumeSync(files.getData("a.txt", 0, Long.MAX_VALUE));
 * }
 * </pre>
 *
 * <p>
 * Under a JDK and on rontolisp's interpreter and JVM the provider is
 * {@link FileBlobstore}, a directory's. In a component rontolisp compiles it is the
 * host's (wasmCloud's); in a {@code --no-wasi} module the generated glue's, a Cloudflare
 * Worker's R2 buckets. A call the host cannot answer throws a {@link WitException}
 * carrying its error, a {@code String}.
 */
@WitImport(value = "wasi:blobstore/blobstore", wit = "wit")
public interface Blobstore {

	/**
	 * Makes a container.
	 * @param name its name
	 * @return the container
	 * @throws WitException where there is one of that name, or the host makes none
	 */
	Containers.Container createContainer(String name);

	/**
	 * Opens a container.
	 * @param name its name
	 * @return the container
	 * @throws WitException where there is none of that name
	 */
	Containers.Container getContainer(String name);

	/**
	 * Deletes a container and its objects.
	 * @param name its name
	 */
	void deleteContainer(String name);

	/**
	 * Whether there is a container.
	 * @param name its name
	 * @return {@code true} if there is
	 */
	boolean containerExists(String name);

	/**
	 * Copies an object, into the same container or another, replacing an object of the
	 * name there.
	 * @param src the object copied
	 * @param dest where the copy goes
	 */
	void copyObject(Types.ObjectId src, Types.ObjectId dest);

	/**
	 * Moves an object, as {@link #copyObject(Types.ObjectId, Types.ObjectId)} copies it,
	 * then deletes it where it was.
	 * @param src the object moved
	 * @param dest where it goes
	 */
	void moveObject(Types.ObjectId src, Types.ObjectId dest);

}
