package am.ik.rontolisp.eval;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

/**
 * The files uploaded to the browser playground, which has no file system, as the
 * directory a program runs in: a file is read by the name it was uploaded under
 * ({@code geo/Place.java}), and the names' slashes make the directories it lists, so
 * {@code directory}, {@code probe-file}, a Clojure root and a Java program's resources
 * see the same files {@code load} reads. The top is the empty name, {@code .} or
 * {@code ./}; a directory holding no upload is none.
 *
 * <p>
 * The page can write files too: {@code open} stores an output stream's octets under the
 * path, the uploads map shadowed by them, and {@code delete-file} removes either. A
 * deleted upload is hidden from every read until {@link #put} uploads the name again.
 */
public final class UploadedFiles implements SourceLoader {

	private final Map<String, String> files;

	private final Map<String, byte[]> written = new ConcurrentHashMap<>();

	private final Set<String> deleted = ConcurrentHashMap.newKeySet();

	/**
	 * The uploads of a map, read where they are asked for, so a file put into it later is
	 * found.
	 * @param files the texts by the names they were uploaded under
	 */
	public UploadedFiles(Map<String, String> files) {
		this.files = files;
	}

	/**
	 * Uploads (or replaces) a file, ending a deletion of the name.
	 * @param name the file's name
	 * @param content its text
	 */
	public void put(String name, String content) {
		this.files.put(name, content);
		this.deleted.remove(name);
		this.written.remove(name);
	}

	@Override
	public String load(String path) throws FileNotFoundException {
		byte[] bytes = this.written.get(path);
		if (bytes != null) {
			return new String(bytes, StandardCharsets.UTF_8);
		}
		String text = uploaded(path);
		if (text == null) {
			throw new FileNotFoundException(path + " (upload it first; available: " + String.join(", ", names()) + ")");
		}
		return text;
	}

	@Override
	public byte[] loadBytes(String path) throws IOException {
		byte[] bytes = this.written.get(path);
		if (bytes != null) {
			return bytes;
		}
		String text = uploaded(path);
		if (text == null) {
			throw new FileNotFoundException(path + " (upload it first; available: " + String.join(", ", names()) + ")");
		}
		return text.getBytes(StandardCharsets.UTF_8);
	}

	@Override
	public boolean exists(String path) {
		return this.written.containsKey(path) || uploaded(path) != null || listDirectory(path) != null;
	}

	@Override
	public @Nullable List<String> listDirectory(String path) {
		String directory = path.startsWith("./") ? path.substring(2) : path.equals(".") ? "" : path;
		if (!directory.isEmpty() && !directory.endsWith("/")) {
			directory += "/";
		}
		Set<String> entries = new LinkedHashSet<>();
		for (String name : names()) {
			if (name.startsWith(directory) && name.length() > directory.length()) {
				int slash = name.indexOf('/', directory.length());
				entries.add(
						slash < 0 ? name.substring(directory.length()) : name.substring(directory.length(), slash + 1));
			}
		}
		return entries.isEmpty() && !directory.isEmpty() ? null : new ArrayList<>(entries);
	}

	@Override
	public boolean hasFileSystem() {
		return false;
	}

	@Override
	public InputStream openInput(String path) throws IOException {
		return new ByteArrayInputStream(loadBytes(path));
	}

	@Override
	public OutputStream openOutput(String path, boolean append) throws IOException {
		byte[] initial = append && exists(path) && !isDirectory(path) ? loadBytes(path) : new byte[0];
		return new MemoryOutput(path, initial);
	}

	@Override
	public long fileSize(String path) throws IOException {
		byte[] bytes = this.written.get(path);
		if (bytes != null) {
			return bytes.length;
		}
		return loadBytes(path).length;
	}

	@Override
	public boolean deleteFile(String path) {
		boolean removed = this.written.remove(path) != null;
		if (uploaded(path) != null) {
			this.deleted.add(path);
			removed = true;
		}
		return removed;
	}

	@Override
	public boolean renameFile(String from, String to) {
		if (this.written.containsKey(from) || uploaded(from) != null) {
			try {
				byte[] content = loadBytes(from);
				this.written.put(to, content);
				this.deleted.remove(to);
			}
			catch (IOException ex) {
				return false;
			}
			deleteFile(from);
			return true;
		}
		return false;
	}

	private @Nullable String uploaded(String path) {
		return this.deleted.contains(path) ? null : this.files.get(path);
	}

	private Set<String> names() {
		Set<String> names = new LinkedHashSet<>();
		for (String name : this.files.keySet()) {
			if (!this.deleted.contains(name)) {
				names.add(name);
			}
		}
		names.addAll(this.written.keySet());
		return names;
	}

	// One output stream over the map: what was written lands in `written` when flushed
	// or closed, so a reader opened afterwards (or file-length) sees it.
	private final class MemoryOutput extends OutputStream {

		private final String path;

		private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

		private boolean closed;

		MemoryOutput(String path, byte[] initial) {
			this.path = path;
			this.buffer.write(initial, 0, initial.length);
		}

		@Override
		public void write(int b) throws IOException {
			ensureOpen();
			this.buffer.write(b);
		}

		@Override
		public void write(byte[] b, int off, int len) throws IOException {
			ensureOpen();
			this.buffer.write(b, off, len);
		}

		@Override
		public void flush() {
			if (!this.closed) {
				commit();
			}
		}

		@Override
		public void close() {
			if (!this.closed) {
				commit();
				this.closed = true;
			}
		}

		private void commit() {
			UploadedFiles.this.written.put(this.path, this.buffer.toByteArray());
			UploadedFiles.this.deleted.remove(this.path);
		}

		private void ensureOpen() throws IOException {
			if (this.closed) {
				throw new IOException("stream closed");
			}
		}

	}

}
