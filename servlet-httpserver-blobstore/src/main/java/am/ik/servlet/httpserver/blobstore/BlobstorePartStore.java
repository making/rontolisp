package am.ik.servlet.httpserver.blobstore;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ServiceLoader;

import am.ik.rontolisp.wasi.blobstore.Blobstore;
import am.ik.rontolisp.wasi.blobstore.Containers;
import am.ik.rontolisp.wasi.blobstore.Types;
import am.ik.rontolisp.wasi.io.Streams;
import am.ik.rontolisp.wit.WitException;
import am.ik.servlet.httpserver.PartStore;
import jakarta.servlet.http.Part;

/**
 * The parts a servlet writes, kept as objects of a blob store ({@code wasi:blobstore}):
 * {@code part.write(name)} writes the object {@code name} of the container the
 * {@code location} of the servlet's multipart configuration names, made where the host
 * has none of that name and makes containers. The server finds this store as a service
 * provider of {@link PartStore}, so an application whose class path, or source path,
 * holds this library keeps its uploads here with no code of its own.
 *
 * <p>
 * A configuration with no location names no container, and an absolute name no object:
 * each is an {@code IOException} of {@code write}, as is every failure of the host.
 */
public final class BlobstorePartStore implements PartStore {

	private final Blobstore blobstore;

	private final Types types;

	/**
	 * The parts in the first blob store {@code ServiceLoader} finds: the host's in a
	 * WebAssembly component, else the first a {@code META-INF/services} file lists.
	 */
	public BlobstorePartStore() {
		this(provided(Blobstore.class), provided(Types.class));
	}

	/**
	 * The parts in a blob store.
	 * @param blobstore its containers
	 * @param types its values
	 */
	public BlobstorePartStore(Blobstore blobstore, Types types) {
		this.blobstore = blobstore;
		this.types = types;
	}

	private static <T> T provided(Class<T> service) {
		return ServiceLoader.load(service)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("no " + service.getName() + " is provided"));
	}

	@Override
	public void write(Part part, String location, String fileName) throws IOException {
		if (location.isEmpty()) {
			throw new IOException("the multipart configuration names no location, the container of the blob store "
					+ fileName + " would be written to");
		}
		if (fileName.isEmpty() || fileName.startsWith("/")) {
			throw new IOException("'" + fileName + "' names no object of the container " + location
					+ ": a part is written to the name it is given, relative to its container");
		}
		try (Containers.Container container = open(location)) {
			// an object is written as a value: its body, then where it goes, then its end
			Types.OutgoingValue value = this.types.outgoingValueNewOutgoingValue();
			try {
				try (OutputStream body = Streams.outputStream(value.outgoingValueWriteBody());
						InputStream in = part.getInputStream()) {
					in.transferTo(body);
				}
				container.writeData(fileName, value);
			}
			catch (IOException | RuntimeException ex) {
				value.close();
				throw ex;
			}
			this.types.outgoingValueFinish(value);
		}
		catch (WitException ex) {
			throw new IOException("the part " + part.getName() + " could not be written to the object " + fileName
					+ " of the container " + location + ": " + ex.error(), ex);
		}
	}

	/** The container of a name, made where there is none and the host makes one. */
	private Containers.Container open(String name) {
		if (!this.blobstore.containerExists(name)) {
			try {
				this.blobstore.createContainer(name).close();
			}
			catch (WitException ex) {
				// made at once by another request, or the host makes none: the opening
				// says which
			}
		}
		return this.blobstore.getContainer(name);
	}

}
