package am.ik.rontolisp.eval;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import am.ik.artifact.Downloader;

/**
 * Test helpers for the {@link DistClient}: builds one or more in-memory Quicklisp-format
 * distributions (distinfo + {@code systems.txt} + {@code releases.txt} + release
 * tarballs) and a {@link Downloader} serving them, so quickload can be exercised with no
 * network access. The tarball writer emits a minimal USTAR archive (name, size,
 * regular-file typeflag) which is all {@link DistClient}'s extractor reads.
 */
public final class DistTestSupport {

	/**
	 * The quicklisp distinfo URL the client bootstraps from (the production constant).
	 */
	public static final String DISTINFO_URL = "https://beta.quicklisp.org/dist/quicklisp.txt";

	/**
	 * The ultralisp distinfo URL the client bootstraps from (the production constant).
	 */
	public static final String ULTRALISP_DISTINFO_URL = "https://dist.ultralisp.org/ultralisp.txt";

	public static final String SYSTEMS_URL = "http://fake.quicklisp/systems.txt";

	public static final String RELEASES_URL = "http://fake.quicklisp/releases.txt";

	public static final String ULTRALISP_SYSTEMS_URL = "http://fake.ultralisp/systems.txt";

	public static final String ULTRALISP_RELEASES_URL = "http://fake.ultralisp/releases.txt";

	private DistTestSupport() {
	}

	/**
	 * One in-memory distribution: which distinfo it answers and the indexes that distinfo
	 * points at.
	 *
	 * @param name the dist name written into the distinfo
	 * @param distinfoUrl the distinfo URL the client fetches
	 * @param systemsUrl the {@code systems.txt} URL the distinfo points at
	 * @param releasesUrl the {@code releases.txt} URL the distinfo points at
	 * @param systemsTxt the {@code systems.txt} body
	 * @param releasesTxt the {@code releases.txt} body
	 * @param tarballs release tarball bytes keyed by their download URL
	 */
	public record DistFixture(String name, String distinfoUrl, String systemsUrl, String releasesUrl, String systemsTxt,
			String releasesTxt, Map<String, byte[]> tarballs) {
	}

	/**
	 * A quicklisp fixture over the production distinfo URL.
	 * @param systemsTxt the {@code systems.txt} body
	 * @param releasesTxt the {@code releases.txt} body
	 * @param tarballs release tarball bytes keyed by their download URL
	 * @return the fixture
	 */
	public static DistFixture quicklisp(String systemsTxt, String releasesTxt, Map<String, byte[]> tarballs) {
		return new DistFixture(DistClient.QUICKLISP, DISTINFO_URL, SYSTEMS_URL, RELEASES_URL, systemsTxt, releasesTxt,
				tarballs);
	}

	/**
	 * An ultralisp fixture over the production distinfo URL.
	 * @param systemsTxt the {@code systems.txt} body
	 * @param releasesTxt the {@code releases.txt} body
	 * @param tarballs release tarball bytes keyed by their download URL
	 * @return the fixture
	 */
	public static DistFixture ultralisp(String systemsTxt, String releasesTxt, Map<String, byte[]> tarballs) {
		return new DistFixture(DistClient.ULTRALISP, ULTRALISP_DISTINFO_URL, ULTRALISP_SYSTEMS_URL,
				ULTRALISP_RELEASES_URL, systemsTxt, releasesTxt, tarballs);
	}

	/**
	 * The placeholder a {@code releases.txt} line writes for its {@code size file-md5
	 * content-sha1} columns: {@link #dists} replaces it with the size and MD5 of the
	 * tarball the fixture serves at that line's URL, which is what the client verifies.
	 */
	public static final String SUMS = "{sums}";

	/**
	 * Builds a downloader serving every given distribution.
	 * @param fixtures the distributions to serve
	 * @return a recording downloader serving all of them
	 */
	public static RecordingDownloader dists(DistFixture... fixtures) {
		Map<String, byte[]> responses = new HashMap<>();
		for (DistFixture fixture : fixtures) {
			String distinfo = "name: " + fixture.name() + "\nversion: test\nsystem-index-url: " + fixture.systemsUrl()
					+ "\nrelease-index-url: " + fixture.releasesUrl() + "\n";
			responses.put(fixture.distinfoUrl(), distinfo.getBytes(StandardCharsets.UTF_8));
			responses.put(fixture.systemsUrl(), fixture.systemsTxt().getBytes(StandardCharsets.UTF_8));
			responses.put(fixture.releasesUrl(),
					withSums(fixture.releasesTxt(), fixture.tarballs()).getBytes(StandardCharsets.UTF_8));
			responses.putAll(fixture.tarballs());
		}
		return new RecordingDownloader(responses);
	}

	/**
	 * Replaces each line's {@link #SUMS} placeholder with the columns {@link #sums} gives
	 * the tarball served at that line's URL (the second column); a line whose URL serves
	 * nothing gets zeros, which only matters if a test downloads it.
	 */
	private static String withSums(String releasesTxt, Map<String, byte[]> tarballs) {
		StringBuilder out = new StringBuilder();
		for (String line : releasesTxt.split("\n", -1)) {
			String filled = line;
			if (line.contains(SUMS)) {
				String[] parts = line.trim().split("\\s+");
				byte[] tarball = parts.length > 1 ? tarballs.get(parts[1]) : null;
				filled = line.replace(SUMS, tarball == null ? "0 0 0" : sums(tarball));
			}
			out.append(filled).append('\n');
		}
		return out.substring(0, out.length() - 1);
	}

	/**
	 * The {@code size file-md5 content-sha1} columns of a release served as
	 * {@code tarball}. The client does not verify the content SHA-1, so it is a dummy.
	 * @param tarball the archive bytes
	 * @return the three columns, space-separated
	 */
	public static String sums(byte[] tarball) {
		try {
			return tarball.length + " " + HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(tarball))
					+ " 0000000000000000000000000000000000000000";
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * A recording downloader that serves a fixed URL-to-bytes map and counts how many
	 * times each URL was fetched (so a test can assert the cache prevents re-downloads).
	 */
	public static final class RecordingDownloader implements Downloader {

		private final Map<String, byte[]> responses;

		public final Map<String, Integer> hits = new HashMap<>();

		public RecordingDownloader(Map<String, byte[]> responses) {
			this.responses = responses;
		}

		@Override
		public byte[] get(String url) throws IOException {
			this.hits.merge(url, 1, Integer::sum);
			byte[] body = this.responses.get(url);
			if (body == null) {
				throw new IOException("no fake response for " + url);
			}
			return body;
		}

	}

	/**
	 * Builds a downloader for a quicklisp-only distribution with the given
	 * {@code systems.txt} and {@code releases.txt} bodies and the given release tarballs
	 * (keyed by URL).
	 * @param systemsTxt the {@code systems.txt} body
	 * @param releasesTxt the {@code releases.txt} body
	 * @param tarballs release tarball bytes keyed by their download URL
	 * @return a recording downloader serving the whole distribution
	 */
	public static RecordingDownloader dist(String systemsTxt, String releasesTxt, Map<String, byte[]> tarballs) {
		return dists(quicklisp(systemsTxt, releasesTxt, tarballs));
	}

	/**
	 * A quicklisp dist whose {@code mylib} {@code :depends-on} the SECONDARY system
	 * {@code helper/extra}, while its {@code systems.txt} line names only the primary
	 * {@code helper} -- Quicklisp's own indexing of cl-smtp's
	 * {@code frugal-uuid/non-frugal}. {@code helper/extra} needs the {@code deep}
	 * project, which nothing the index says about {@code mylib} reaches, so
	 * {@code mylib-answer} (42, through {@code deep-seven}) works only when the download
	 * follows the load.
	 * @return a recording downloader serving the three releases
	 */
	public static RecordingDownloader secondaryDependencyDist() {
		String mylib = "http://fake.quicklisp/archive/mylib-1.0.tar.gz";
		String helper = "http://fake.quicklisp/archive/helper-1.0.tar.gz";
		String deep = "http://fake.quicklisp/archive/deep-1.0.tar.gz";
		return dist("""
				mylib mylib mylib helper
				helper helper helper
				helper helper helper/extra deep
				deep deep deep
				""", """
				mylib %s {sums} mylib-1.0 mylib
				helper %s {sums} helper-1.0 helper
				deep %s {sums} deep-1.0 deep
				""".formatted(mylib, helper, deep), Map.of(mylib, tarGz(Map.of(//
				"mylib-1.0/mylib.asd",
				"(defsystem \"mylib\" :depends-on (\"helper/extra\") :components ((:file \"mylib\")))", //
				"mylib-1.0/mylib.lisp", "(defun mylib-answer () (* 6 (deep-seven)))")), helper,
				tarGz(Map.of("helper-1.0/helper.asd", """
						(defsystem "helper")
						(defsystem "helper/extra" :depends-on ("deep"))
						""")), deep, tarGz(Map.of(//
						"deep-1.0/deep.asd", "(defsystem \"deep\" :components ((:file \"deep\")))", //
						"deep-1.0/deep.lisp", "(defun deep-seven () 7)"))));
	}

	/**
	 * Writes a project no dist lists: {@code app}, which {@code :depends-on} the
	 * {@code mylib} of {@link #secondaryDependencyDist} ({@code app-answer}, 42), and
	 * {@code app/model}, which depends on nothing outside it ({@code app-seven}, 7).
	 * @param dir the project directory
	 * @return the directory
	 * @throws IOException if it cannot be written
	 */
	public static Path localProject(Path dir) throws IOException {
		Files.createDirectories(dir);
		Files.writeString(dir.resolve("app.asd"), """
				(defsystem "app" :depends-on ("mylib") :components ((:file "app")))
				(defsystem "app/model" :components ((:file "model")))
				""");
		Files.writeString(dir.resolve("app.lisp"), "(defun app-answer () (mylib-answer))");
		Files.writeString(dir.resolve("model.lisp"), "(defun app-seven () 7)");
		return dir;
	}

	/**
	 * Builds a gzip-compressed USTAR tar archive from {@code files} (archive path to
	 * content), the shape {@link DistClient} extracts.
	 * @param files the archive entries: path to UTF-8 content
	 * @return the {@code .tar.gz} bytes
	 */
	public static byte[] tarGz(Map<String, String> files) {
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
			for (Map.Entry<String, String> entry : files.entrySet()) {
				byte[] content = entry.getValue().getBytes(StandardCharsets.UTF_8);
				gz.write(ustarHeader(entry.getKey(), content.length));
				gz.write(content);
				int pad = (512 - (content.length % 512)) % 512;
				if (pad > 0) {
					gz.write(new byte[pad]);
				}
			}
			// Two trailing zero blocks mark the end of the archive.
			gz.write(new byte[1024]);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		return bos.toByteArray();
	}

	private static byte[] ustarHeader(String name, int size) {
		byte[] header = new byte[512];
		byte[] nameBytes = name.getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(nameBytes, 0, header, 0, Math.min(100, nameBytes.length));
		writeOctal(header, 124, 12, size);
		header[156] = '0'; // regular file
		byte[] magic = "ustar\0".getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(magic, 0, header, 257, magic.length);
		return header;
	}

	private static void writeOctal(byte[] header, int offset, int length, long value) {
		String digits = Long.toOctalString(value);
		StringBuilder field = new StringBuilder();
		for (int i = 0; i < length - 1 - digits.length(); i++) {
			field.append('0');
		}
		field.append(digits);
		byte[] bytes = field.toString().getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(bytes, 0, header, offset, Math.min(length - 1, bytes.length));
		// The trailing byte stays NUL (a valid octal-field terminator).
	}

}
