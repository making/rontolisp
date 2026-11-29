package am.ik.rontolisp.wasi.blobstore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import am.ik.rontolisp.wasi.io.Streams;
import am.ik.rontolisp.wit.WitException;

/**
 * {@link Blobstore} and its {@link Types} over a directory: the provider
 * {@code ServiceLoader} finds under a JDK and on rontolisp's interpreter and JVM, listed
 * in {@code META-INF/services}. A WebAssembly module or component rontolisp compiles
 * never consults it; there the host answers.
 *
 * <p>
 * The directory is the one the environment variable {@code BLOBSTORE_DIR} names, else
 * {@code blobstore} in the working directory. A container is a directory in it, an object
 * a file in that, both named by their names with every byte but a letter, a digit,
 * {@code -}, {@code _}, {@code ~} and a {@code .} after the first percent-encoded -- so
 * {@code reports/2026.txt} is the file {@code reports%2F2026.txt}, and any name of
 * characters is one file. A value read holds the bytes it was read with; one written is
 * held in memory until it is finished.
 */
public class FileBlobstore implements Blobstore, Types {

	/** What {@link Streams.OutputStream#checkWrite()} answers. */
	private static final long WRITE_PERMIT = 65536;

	private final Path root;

	/** The provider, made by {@code ServiceLoader}. */
	public FileBlobstore() {
		String dir = System.getenv("BLOBSTORE_DIR");
		this.root = Path.of(dir == null || dir.isEmpty() ? "blobstore" : dir);
	}

	@Override
	public Containers.Container createContainer(String name) {
		Path dir = this.root.resolve(fileName("create-container", name));
		if (Files.exists(dir)) {
			throw failed("create-container", "container '" + name + "' already exists");
		}
		try {
			Files.createDirectories(dir);
		}
		catch (IOException e) {
			throw failed("create-container", String.valueOf(e.getMessage()));
		}
		return new FileContainer(name, dir);
	}

	@Override
	public Containers.Container getContainer(String name) {
		Path dir = this.root.resolve(fileName("get-container", name));
		if (!Files.isDirectory(dir)) {
			throw failed("get-container", "container '" + name + "' does not exist");
		}
		return new FileContainer(name, dir);
	}

	@Override
	public void deleteContainer(String name) {
		Path dir = this.root.resolve(fileName("delete-container", name));
		if (Files.isDirectory(dir)) {
			new FileContainer(name, dir).clear();
			try {
				Files.delete(dir);
			}
			catch (IOException e) {
				throw failed("delete-container", String.valueOf(e.getMessage()));
			}
		}
	}

	@Override
	public boolean containerExists(String name) {
		return Files.isDirectory(this.root.resolve(fileName("container-exists", name)));
	}

	@Override
	public void copyObject(ObjectId src, ObjectId dest) {
		transfer("copy-object", src, dest, false);
	}

	@Override
	public void moveObject(ObjectId src, ObjectId dest) {
		transfer("move-object", src, dest, true);
	}

	private void transfer(String function, ObjectId src, ObjectId dest, boolean move) {
		Path from = object(function, src);
		Path toDir = this.root.resolve(fileName(function, dest.container()));
		if (!Files.isDirectory(toDir)) {
			throw failed(function, "container '" + dest.container() + "' does not exist");
		}
		if (!Files.isRegularFile(from)) {
			throw failed(function, "object '" + src.object() + "' does not exist");
		}
		Path to = toDir.resolve(fileName(function, dest.object()));
		try {
			if (move) {
				Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
			}
			else {
				Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e) {
			throw failed(function, String.valueOf(e.getMessage()));
		}
	}

	private Path object(String function, ObjectId id) {
		Path dir = this.root.resolve(fileName(function, id.container()));
		if (!Files.isDirectory(dir)) {
			throw failed(function, "container '" + id.container() + "' does not exist");
		}
		return dir.resolve(fileName(function, id.object()));
	}

	@Override
	public OutgoingValue outgoingValueNewOutgoingValue() {
		return new FileOutgoingValue();
	}

	@Override
	public void outgoingValueFinish(OutgoingValue value) {
		FileOutgoingValue outgoing = (FileOutgoingValue) value;
		if (outgoing.body != null && !outgoing.body.closed) {
			throw new IllegalStateException("the body of an outgoing-value is open: close it before finish");
		}
		if (outgoing.target == null) {
			throw failed("finish", "write-data named no object for this outgoing-value");
		}
		try {
			Files.write(outgoing.target, outgoing.octets.toByteArray());
		}
		catch (IOException e) {
			throw failed("finish", String.valueOf(e.getMessage()));
		}
	}

	@Override
	public byte[] incomingValueIncomingValueConsumeSync(IncomingValue value) {
		FileIncomingValue incoming = (FileIncomingValue) value;
		incoming.close();
		return incoming.octets;
	}

	@Override
	public Streams.InputStream incomingValueIncomingValueConsumeAsync(IncomingValue value) {
		FileIncomingValue incoming = (FileIncomingValue) value;
		incoming.close();
		return new OctetsInputStream(incoming.octets);
	}

	// A name as the file it is: the bytes of its UTF-8 percent-encoded but for a letter,
	// a digit, '-', '_', '~' and a '.' after the first, so no name is a path or a hidden
	// file.
	private static String fileName(String function, String name) {
		if (name.isEmpty()) {
			throw failed(function, "a name is not empty");
		}
		StringBuilder file = new StringBuilder();
		for (byte octet : name.getBytes(StandardCharsets.UTF_8)) {
			int c = octet & 0xff;
			if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '~'
					|| c == '.' && file.length() > 0) {
				file.append((char) c);
			}
			else {
				file.append('%')
					.append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
					.append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
			}
		}
		return file.toString();
	}

	// The name a file stands for.
	private static String decoded(String file) {
		ByteArrayOutputStream octets = new ByteArrayOutputStream();
		for (int i = 0; i < file.length(); i++) {
			char c = file.charAt(i);
			if (c == '%' && i + 2 < file.length()) {
				octets.write(Integer.parseInt(file.substring(i + 1, i + 3), 16));
				i += 2;
			}
			else {
				octets.write(c);
			}
		}
		return octets.toString(StandardCharsets.UTF_8);
	}

	private static long seconds(java.nio.file.attribute.FileTime time) {
		return time.to(TimeUnit.SECONDS);
	}

	private static WitException failed(String function, String error) {
		return new WitException(function + " of wasi:blobstore answered its error arm: " + error, error);
	}

	// A container, its directory.
	private static final class FileContainer implements Containers.Container {

		private final String name;

		private final Path dir;

		FileContainer(String name, Path dir) {
			this.name = name;
			this.dir = dir;
		}

		@Override
		public String name() {
			return this.name;
		}

		@Override
		public ContainerMetadata info() {
			try {
				return new ContainerMetadata(this.name,
						seconds(Files.readAttributes(this.dir, BasicFileAttributes.class).creationTime()));
			}
			catch (IOException e) {
				throw failed("info", String.valueOf(e.getMessage()));
			}
		}

		@Override
		public IncomingValue getData(String name, long start, long end) {
			byte[] octets;
			try {
				octets = Files.readAllBytes(file("get-data", name));
			}
			catch (NoSuchFileException e) {
				throw failed("get-data", "object '" + name + "' does not exist");
			}
			catch (IOException e) {
				throw failed("get-data", String.valueOf(e.getMessage()));
			}
			// Offsets are unsigned and the end inclusive; past the object, its end.
			int length = octets.length;
			int from = Long.compareUnsigned(start, length) >= 0 ? length : (int) start;
			int to = Long.compareUnsigned(end, length) >= 0 ? length : (int) end + 1;
			return new FileIncomingValue(Arrays.copyOfRange(octets, from, Math.max(from, to)));
		}

		@Override
		public void writeData(String name, OutgoingValue data) {
			if (!Files.isDirectory(this.dir)) {
				throw failed("write-data", "container '" + this.name + "' does not exist");
			}
			((FileOutgoingValue) data).target = file("write-data", name);
		}

		@Override
		public Containers.StreamObjectNames listObjects() {
			List<String> names = new ArrayList<>();
			try (Stream<Path> files = Files.list(this.dir)) {
				for (Path file : files.toList()) {
					names.add(decoded(file.getFileName().toString()));
				}
			}
			catch (IOException e) {
				throw failed("list-objects", String.valueOf(e.getMessage()));
			}
			names.sort(null);
			return new Names(names);
		}

		@Override
		public void deleteObject(String name) {
			try {
				Files.deleteIfExists(file("delete-object", name));
			}
			catch (IOException e) {
				throw failed("delete-object", String.valueOf(e.getMessage()));
			}
		}

		@Override
		public void deleteObjects(List<String> names) {
			for (String name : names) {
				deleteObject(name);
			}
		}

		@Override
		public boolean hasObject(String name) {
			return Files.isRegularFile(file("has-object", name));
		}

		@Override
		public ObjectMetadata objectInfo(String name) {
			Path file = file("object-info", name);
			if (!Files.isRegularFile(file)) {
				throw failed("object-info", "object '" + name + "' does not exist");
			}
			try {
				return new ObjectMetadata(name, this.name, seconds(Files.getLastModifiedTime(file)), Files.size(file));
			}
			catch (IOException e) {
				throw failed("object-info", String.valueOf(e.getMessage()));
			}
		}

		@Override
		public void clear() {
			try (Stream<Path> files = Files.list(this.dir)) {
				for (Path file : files.toList()) {
					Files.delete(file);
				}
			}
			catch (IOException e) {
				throw failed("clear", String.valueOf(e.getMessage()));
			}
		}

		@Override
		public void close() {
		}

		private Path file(String function, String name) {
			return this.dir.resolve(fileName(function, name));
		}

	}

	// The names of a container's objects, as they were when they were listed.
	private static final class Names implements Containers.StreamObjectNames {

		private final List<String> names;

		private int at;

		Names(List<String> names) {
			this.names = names;
		}

		@Override
		public Containers.NamesRead readStreamObjectNames(long len) {
			int to = (int) Math.min(this.names.size(), this.at + Math.max(0, Math.min(len, Integer.MAX_VALUE)));
			List<String> read = List.copyOf(this.names.subList(this.at, to));
			this.at = to;
			return new Containers.NamesRead(read, this.at == this.names.size());
		}

		@Override
		public Containers.NamesSkipped skipStreamObjectNames(long num) {
			int to = (int) Math.min(this.names.size(), this.at + Math.max(0, Math.min(num, Integer.MAX_VALUE)));
			long count = to - this.at;
			this.at = to;
			return new Containers.NamesSkipped(count, this.at == this.names.size());
		}

		@Override
		public void close() {
		}

	}

	// A value being written: its body's bytes, and the file write-data named.
	private static final class FileOutgoingValue implements OutgoingValue {

		private final ByteArrayOutputStream octets = new ByteArrayOutputStream();

		private OctetsOutputStream body;

		private Path target;

		@Override
		public Streams.OutputStream outgoingValueWriteBody() {
			if (this.body != null) {
				throw new WitException("outgoing-value-write-body of wasi:blobstore answered its error arm", null);
			}
			this.body = new OctetsOutputStream(this.octets);
			return this.body;
		}

		@Override
		public void close() {
		}

	}

	// A value read: its bytes.
	private static final class FileIncomingValue implements IncomingValue {

		private final byte[] octets;

		FileIncomingValue(byte[] octets) {
			this.octets = octets;
		}

		@Override
		public long size() {
			return this.octets.length;
		}

		@Override
		public void close() {
		}

	}

	// The body of a value being written, into its bytes.
	private static final class OctetsOutputStream implements Streams.OutputStream {

		private final ByteArrayOutputStream octets;

		private boolean closed;

		OctetsOutputStream(ByteArrayOutputStream octets) {
			this.octets = octets;
		}

		@Override
		public long checkWrite() {
			open();
			return WRITE_PERMIT;
		}

		@Override
		public void write(byte[] contents) {
			open();
			if (contents.length > WRITE_PERMIT) {
				throw new IllegalArgumentException(
						"write takes at most the " + WRITE_PERMIT + " bytes check-write permits");
			}
			this.octets.write(contents, 0, contents.length);
		}

		@Override
		public void blockingWriteAndFlush(byte[] contents) {
			open();
			if (contents.length > Streams.BLOCKING_WRITE_LIMIT) {
				throw new IllegalArgumentException(
						"blocking-write-and-flush takes at most " + Streams.BLOCKING_WRITE_LIMIT + " bytes");
			}
			this.octets.write(contents, 0, contents.length);
		}

		@Override
		public void flush() {
			open();
		}

		@Override
		public void blockingFlush() {
			open();
		}

		@Override
		public void writeZeroes(long len) {
			open();
			if (len < 0 || len > WRITE_PERMIT) {
				throw new IllegalArgumentException(
						"write takes at most the " + WRITE_PERMIT + " bytes check-write permits");
			}
			this.octets.write(new byte[(int) len], 0, (int) len);
		}

		@Override
		public void blockingWriteZeroesAndFlush(long len) {
			open();
			if (len < 0 || len > Streams.BLOCKING_WRITE_LIMIT) {
				throw new IllegalArgumentException(
						"blocking-write-and-flush takes at most " + Streams.BLOCKING_WRITE_LIMIT + " bytes");
			}
			this.octets.write(new byte[(int) len], 0, (int) len);
		}

		@Override
		public long splice(Streams.InputStream src, long len) {
			open();
			byte[] moved = src.read(len);
			this.octets.write(moved, 0, moved.length);
			return moved.length;
		}

		@Override
		public long blockingSplice(Streams.InputStream src, long len) {
			open();
			byte[] moved = src.blockingRead(len);
			this.octets.write(moved, 0, moved.length);
			return moved.length;
		}

		@Override
		public void close() {
			this.closed = true;
		}

		private void open() {
			if (this.closed) {
				throw new WitException("the stream of wasi:io answered its error arm: closed",
						new Streams.StreamError.Closed());
			}
		}

	}

	// A value's bytes as a stream: what is left of them is what a read answers now.
	private static final class OctetsInputStream implements Streams.InputStream {

		private final byte[] octets;

		private int at;

		OctetsInputStream(byte[] octets) {
			this.octets = octets;
		}

		@Override
		public byte[] read(long len) {
			int to = advance(len);
			byte[] read = Arrays.copyOfRange(this.octets, this.at, to);
			this.at = to;
			return read;
		}

		@Override
		public byte[] blockingRead(long len) {
			return read(len);
		}

		@Override
		public long skip(long len) {
			int to = advance(len);
			long count = to - this.at;
			this.at = to;
			return count;
		}

		@Override
		public long blockingSkip(long len) {
			return skip(len);
		}

		@Override
		public void close() {
		}

		// Where a read of len bytes ends: the stream has ended once its bytes are read.
		private int advance(long len) {
			if (this.at == this.octets.length) {
				throw new WitException("the stream of wasi:io answered its error arm: closed",
						new Streams.StreamError.Closed());
			}
			return (int) Math.min(this.octets.length, this.at + Math.max(0, Math.min(len, Integer.MAX_VALUE)));
		}

	}

}
