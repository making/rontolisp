package am.ik.rontolisp.maven;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * The rontolisp native binary a build compiles with ({@link BinaryCompile}): the one of
 * the same build as the rontolisp the plugin holds, which a release publishes for its
 * platform. The same build is the same sources ({@code Version.getSourceDigest()}), so
 * the same compiler -- the commit does not say so: a tree with changes not committed is
 * of its commit too, and a build in a linked worktree reads the main checkout's -- and
 * the same version and commit, which a module carries where its program fetches (the
 * {@code User-Agent} a request has by default).
 * <p>
 * A binary is asked what build it is of ({@code rontolisp -v}) before it is used, each
 * time. One the build names is used where it answers this build. Otherwise the binary is
 * the one kept under {@code <cache>/<version>/<commit>-<digest>/}, downloaded there from
 * the release of the version where none is kept, and kept only where its SHA-256 is the
 * one published with the plugin ({@link #PUBLISHED}): a file of other bytes is never run.
 * The plugin's jar is had from the build's repositories, checksums and all, so the
 * release's server is trusted with nothing; with no digest published -- a plugin built
 * outside the project's deploy -- nothing is downloaded. A {@code SNAPSHOT}'s release is
 * replaced as the branch moves, so what it holds may be of another build, and this build
 * has none. What the release held is noted beside ({@code <asset>.release}: its SHA-256,
 * and what the server said of the file), so that the same file is not downloaded again --
 * the server is asked for it only if it changed, and a file it sends with the headers
 * noted is not read -- and a release found to hold another file is not asked again for
 * six hours.
 * <p>
 * Nothing here fails a build: with no binary of this build -- another platform, no
 * network, another build's, one that does not run -- the answer is {@code null} and the
 * compile is the JVM's.
 */
final class CompilerBinary {

	/** Where the binaries of each version are published, one file a platform. */
	static final String RELEASES = "https://github.com/making/rontolisp/releases/download";

	/**
	 * The resource beside this class that holds the SHA-256 of each binary the release of
	 * the plugin's build holds, as {@code sha256sum} prints them; the deploy that
	 * publishes the plugin writes it from the binaries it publishes.
	 */
	static final String PUBLISHED = "compiler-binaries.sha256";

	private static final Pattern PUBLISHED_LINE = Pattern.compile("([0-9a-f]{64}) [ *](?:.*/)?([^/]+)");

	/** How long a release that held another build's binary is not asked again. */
	private static final Duration RETRY = Duration.ofHours(6);

	/** The longest a download may go without a byte. */
	private static final Duration IDLE = Duration.ofSeconds(60);

	/** How often a download says how far it is. */
	private static final Duration PROGRESS = Duration.ofSeconds(15);

	/** What ends the name of a file a download is written to before it is kept. */
	private static final String DOWNLOAD = ".download";

	/** What a server says of a file that is the same while the file is. */
	private static final List<String> VALIDATORS = List.of("etag", "last-modified", "content-length");

	private static final Pattern VERSION = Pattern.compile("\"version\"\\s*:\\s*\"([0-9A-Za-z._-]+)\"");

	private static final Pattern COMMIT = Pattern.compile("\"gitCommit\"\\s*:\\s*\"([0-9A-Za-z]+)\"");

	private static final Pattern DIGEST = Pattern.compile("\"sourceDigest\"\\s*:\\s*\"([0-9a-f]{64})\"");

	/** What a release's file is noted by: its digest. */
	private static final String SHA_256 = "sha256";

	/** One build keeps a binary at a time, whichever of its executions asks. */
	private static final Object KEEPING = new Object();

	private final Path cache;

	private final String version;

	private final String commit;

	private final String digest;

	private final String jvm;

	private final Consumer<String> info;

	private final Consumer<String> debug;

	/**
	 * @param cache the directory the binaries are kept under
	 * @param version the version of the rontolisp the plugin holds
	 * @param commit its commit
	 * @param digest the digest of its sources
	 * @param jvm the JVM that compiles where no binary does, as a line of the build names
	 * it ({@code this JVM})
	 * @param info what is told a line of the build
	 * @param debug what is told why there is no binary
	 */
	CompilerBinary(Path cache, String version, String commit, String digest, String jvm, Consumer<String> info,
			Consumer<String> debug) {
		this.cache = cache;
		this.version = version;
		this.commit = commit;
		this.digest = digest;
		this.jvm = jvm;
		this.info = info;
		this.debug = debug;
	}

	/**
	 * The name a release gives the binary of a platform.
	 * @param os the system's name ({@code os.name})
	 * @param arch its architecture ({@code os.arch})
	 * @return the file's name, or {@code null} for a platform no binary is published for
	 */
	static @Nullable String asset(String os, String arch) {
		String system = os.toLowerCase(Locale.ROOT);
		String machine = arch.toLowerCase(Locale.ROOT);
		boolean arm = machine.equals("aarch64") || machine.equals("arm64");
		boolean intel = machine.equals("amd64") || machine.equals("x86_64");
		if (system.startsWith("linux") && (arm || intel)) {
			return arm ? "rontolisp-linux-arm64" : "rontolisp-linux-amd64";
		}
		if (system.startsWith("mac") && arm) {
			return "rontolisp-darwin-arm64";
		}
		return null;
	}

	/**
	 * The SHA-256 of each binary of the plugin's build ({@link #PUBLISHED}).
	 * @param text the resource's lines, {@code null} where the plugin carries none
	 * @return the digest of each file's name, empty for none
	 */
	static Map<String, String> published(@Nullable InputStream text) throws IOException {
		Map<String, String> digests = new HashMap<>();
		if (text != null) {
			try (text) {
				for (String line : new String(text.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
					Matcher matched = PUBLISHED_LINE.matcher(line.strip());
					if (matched.matches()) {
						digests.put(matched.group(2), matched.group(1));
					}
				}
			}
		}
		return digests;
	}

	/**
	 * A binary the build names.
	 * @param binary its path
	 * @return the path where it is a binary of this build, else {@code null}
	 */
	@Nullable Path given(Path binary) {
		String build = build(binary);
		if (build().equals(build)) {
			return binary;
		}
		this.info.accept("the rontolisp binary " + binary + other(build));
		return null;
	}

	/**
	 * The binary of this build for a platform: the one kept, or the one the version's
	 * release holds, kept from now on where its bytes are the ones published.
	 * @param asset the binary's name in a release ({@link #asset})
	 * @param published the SHA-256 published of the release's file ({@link #published}),
	 * {@code null} for none, so that none is downloaded
	 * @param releases where the releases are, a directory a version
	 * @param keptOnly whether the build downloads none: it is offline, or has no reason
	 * to
	 * @return the binary, or {@code null} where there is none of this build
	 */
	@Nullable Path kept(String asset, @Nullable String published, String releases, boolean keptOnly) {
		synchronized (KEEPING) {
			return keptNow(asset, published, releases, keptOnly);
		}
	}

	private @Nullable Path keptNow(String asset, @Nullable String published, String releases, boolean keptOnly) {
		Path versions = this.cache.resolve(this.version);
		Path own = versions.resolve(directory(build()));
		Path kept = own.resolve(asset);
		if (Files.isRegularFile(kept)) {
			if (build().equals(build(kept))) {
				return kept;
			}
			this.debug.accept(kept + " is no binary of the build " + shown(build()));
		}
		if (keptOnly) {
			this.debug.accept(
					"no rontolisp binary of the build " + shown(build()) + " is kept, and the build downloads none");
			return null;
		}
		if (published == null) {
			this.info.accept("the plugin publishes no SHA-256 of " + asset
					+ " (a plugin built outside the project's deploy), so it downloads none" + instead());
			return null;
		}
		Path note = versions.resolve(asset + ".release");
		try {
			Properties noted = noted(note);
			// a file noted as the one published, which is not kept, is read again
			boolean ours = published.equals(noted.getProperty(SHA_256));
			if (!ours && Files.isRegularFile(note)
					&& Files.getLastModifiedTime(note).toInstant().plus(RETRY).isAfter(Instant.now())) {
				this.debug.accept("the release of " + this.version + " held no rontolisp binary of the build "
						+ shown(build()) + " less than " + RETRY.toHours() + " hours ago (" + note + ")");
				return null;
			}
			Properties held = ours ? new Properties() : noted;
			String url = releases.replaceAll("/+$", "") + "/" + this.version + "/" + asset;
			Files.createDirectories(versions);
			abandoned(versions, asset);
			Path downloaded = Files.createTempFile(versions, "." + asset, DOWNLOAD);
			Properties holds = new Properties();
			try {
				HttpHeaders said = download(url, downloaded, held);
				if (said == null) {
					held.stringPropertyNames().forEach(name -> holds.putIfAbsent(name, held.getProperty(name)));
					this.info.accept("the rontolisp binary of " + url + " is the file it held before, "
							+ notPublished(held.getProperty(SHA_256), published));
				}
				else {
					for (String name : VALIDATORS) {
						said.firstValue(name).ifPresent(value -> holds.setProperty(name, value));
					}
					String digest = sha256(downloaded);
					holds.setProperty(SHA_256, digest);
					if (!published.equals(digest)) {
						// another build's, or bytes no build wrote: never run
						this.info.accept("the rontolisp binary of " + url + " " + notPublished(digest, published));
					}
					else {
						if (!downloaded.toFile().setExecutable(true)) {
							throw new IOException(downloaded + " cannot be made executable");
						}
						String build = build(downloaded);
						if (build().equals(build)) {
							Files.createDirectories(own);
							Files.move(downloaded, kept, StandardCopyOption.ATOMIC_MOVE,
									StandardCopyOption.REPLACE_EXISTING);
							forget(own, asset);
							note(note, holds);
							return kept;
						}
						this.info.accept("the rontolisp binary of " + url + other(build));
					}
				}
			}
			catch (IOException ex) {
				held.stringPropertyNames().forEach(name -> holds.putIfAbsent(name, held.getProperty(name)));
				this.info.accept("no rontolisp binary from " + url + " (" + ex.getMessage() + ")" + instead());
			}
			finally {
				Files.deleteIfExists(downloaded);
			}
			note(note, holds);
		}
		catch (IOException ex) {
			this.debug.accept("no rontolisp binary is kept under " + versions + ": " + ex);
		}
		return null;
	}

	/** The build of the rontolisp the plugin holds, as {@link #build(Path)} words one. */
	private String build() {
		return this.version + "@" + this.commit + "/" + this.digest;
	}

	/** A build as a line of the log names it: its digest by its first twelve digits. */
	private static String shown(String build) {
		return build.substring(0, Math.min(build.length(), build.lastIndexOf('/') + 13));
	}

	/** The directory a build's binary is kept in: its commit and digest. */
	private static String directory(String build) {
		return build.substring(build.lastIndexOf('@') + 1).replace('/', '-');
	}

	/** Why a binary of a build other than the plugin's is not compiled with. */
	private String other(@Nullable String build) {
		return (build == null ? " does not answer what build it is of" : " is of the build " + shown(build))
				+ ", and the plugin's rontolisp of " + shown(build()) + instead();
	}

	/** Why a release's file that is not the one published is not compiled with. */
	private String notPublished(@Nullable String digest, String published) {
		return "has the SHA-256 " + (digest == null ? "of no file noted" : digest.substring(0, 12))
				+ ", and the plugin's build published " + published.substring(0, 12) + instead();
	}

	/**
	 * What the build does with no binary, which ends the line saying why there is none.
	 */
	private String instead() {
		return ": compiling in " + this.jvm;
	}

	/** The SHA-256 of a file's bytes, in hexadecimal. */
	static String sha256(Path file) throws IOException {
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IOException(ex);
		}
		byte[] buffer = new byte[1 << 16];
		try (InputStream in = Files.newInputStream(file)) {
			for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
				digest.update(buffer, 0, read);
			}
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	/**
	 * Whether a binary of this build runs under options of its own run: one built with
	 * another collector knows none of a collector's, and says so as it says an error of a
	 * compile ({@code error: Could not find option}).
	 * @param binary the binary
	 * @param options the options ({@code -XX:ParallelGCThreads=8})
	 * @return whether it answers this build under them
	 */
	boolean takes(Path binary, List<String> options) {
		return build().equals(build(binary, options));
	}

	/**
	 * What build a binary says it is of: its version, its commit and the digest of its
	 * sources, as {@code rontolisp -v} prints them.
	 * @return {@code <version>@<commit>/<digest>}, or {@code null} where the file does
	 * not run or does not say
	 */
	static @Nullable String build(Path binary) {
		return build(binary, List.of());
	}

	private static @Nullable String build(Path binary, List<String> options) {
		List<String> command = new ArrayList<>();
		command.add(binary.toString());
		command.addAll(options);
		command.add("-v");
		Process process;
		try {
			process = new ProcessBuilder(command).redirectErrorStream(true).start();
		}
		catch (IOException ex) {
			return null;
		}
		try {
			process.getOutputStream().close();
			// read on a thread of its own: a file that is no rontolisp may never end
			CompletableFuture<String> said = CompletableFuture.supplyAsync(() -> {
				try {
					return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
				}
				catch (IOException ex) {
					return "";
				}
			});
			if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
				return null;
			}
			String text = said.get(30, TimeUnit.SECONDS);
			Matcher version = VERSION.matcher(text);
			Matcher commit = COMMIT.matcher(text);
			Matcher digest = DIGEST.matcher(text);
			return version.find() && commit.find() && digest.find()
					? version.group(1) + "@" + commit.group(1) + "/" + digest.group(1) : null;
		}
		catch (IOException | ExecutionException | TimeoutException ex) {
			return null;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
		finally {
			process.destroyForcibly();
		}
	}

	/**
	 * Writes what a URL holds to a file, unless it is the file a release held before.
	 * @param held what the server said of that file, empty for none
	 * @return what the server says of the file written, or {@code null} where it is the
	 * one held before, which is not read
	 * @throws IOException where the server answers another status than 200, the transfer
	 * fails, or no byte comes for a minute
	 */
	private @Nullable HttpHeaders download(String url, Path file, Properties held) throws IOException {
		try (HttpClient client = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(30))
			.build()) {
			HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).GET();
			if (held.getProperty("etag") != null) {
				request.header("If-None-Match", held.getProperty("etag"));
			}
			else if (held.getProperty("last-modified") != null) {
				request.header("If-Modified-Since", held.getProperty("last-modified"));
			}
			CompletableFuture<HttpResponse<Boolean>> answered = client.sendAsync(request.build(), response -> {
				if (response.statusCode() != 200 || same(response.headers(), held)) {
					return new Unread();
				}
				this.info.accept("Downloading the rontolisp native binary of this platform from " + url
						+ response.headers()
							.firstValueAsLong("content-length")
							.stream()
							.mapToObj(length -> ", " + (length >> 20) + " MiB")
							.findFirst()
							.orElse("")
						+ " (rontolisp.engine=embedded compiles in " + this.jvm + ")");
				return HttpResponse.BodySubscribers.mapping(HttpResponse.BodySubscribers.ofFile(file), path -> true);
			});
			long size = -1;
			long progressed = System.nanoTime();
			long told = progressed;
			while (true) {
				try {
					HttpResponse<Boolean> response = answered.get(1, TimeUnit.SECONDS);
					if (response.statusCode() == 304
							|| response.statusCode() == 200 && !Objects.requireNonNull(response.body())) {
						return null;
					}
					if (response.statusCode() != 200) {
						throw new IOException("HTTP status " + response.statusCode());
					}
					return response.headers();
				}
				catch (TimeoutException ex) {
					long now = Files.exists(file) ? Files.size(file) : 0;
					if (now != size) {
						size = now;
						progressed = System.nanoTime();
						if (progressed - told > PROGRESS.toNanos()) {
							told = progressed;
							this.info.accept("  " + (size >> 20) + " MiB of the rontolisp native binary");
						}
					}
					else if (System.nanoTime() - progressed > IDLE.toNanos()) {
						answered.cancel(true);
						client.shutdownNow();
						throw new IOException("no byte for " + IDLE.toSeconds() + " seconds");
					}
				}
				catch (ExecutionException ex) {
					Throwable cause = ex.getCause() == null ? ex : ex.getCause();
					throw new IOException(cause.getMessage() == null ? cause.toString() : cause.getMessage(), cause);
				}
				catch (InterruptedException ex) {
					answered.cancel(true);
					client.shutdownNow();
					Thread.currentThread().interrupt();
					throw new IOException("interrupted");
				}
			}
		}
		catch (IllegalArgumentException ex) {
			throw new IOException("no URL: " + url, ex);
		}
	}

	/**
	 * Whether a server says of a file what it said of the one held before: the same
	 * entity tag, or with none the same date and length.
	 */
	private static boolean same(HttpHeaders says, Properties held) {
		String tag = held.getProperty("etag");
		if (tag != null) {
			return tag.equals(says.firstValue("etag").orElse(null));
		}
		String modified = held.getProperty("last-modified");
		return modified != null && modified.equals(says.firstValue("last-modified").orElse(null))
				&& String.valueOf(held.getProperty("content-length"))
					.equals(says.firstValue("content-length").orElse(null));
	}

	/** A body that is not read: the answer is its status and headers. */
	private static final class Unread implements HttpResponse.BodySubscriber<Boolean> {

		@Override
		public CompletionStage<Boolean> getBody() {
			return CompletableFuture.completedFuture(false);
		}

		@Override
		public void onSubscribe(Flow.Subscription subscription) {
			subscription.cancel();
		}

		@Override
		public void onNext(List<ByteBuffer> item) {
		}

		@Override
		public void onError(Throwable throwable) {
		}

		@Override
		public void onComplete() {
		}

	}

	/** What is noted of a release's file, empty where nothing is. */
	private static Properties noted(Path note) throws IOException {
		Properties held = new Properties();
		if (Files.isRegularFile(note)) {
			try (InputStream in = Files.newInputStream(note)) {
				held.load(in);
			}
		}
		return held;
	}

	private static void note(Path note, Properties holds) throws IOException {
		try (OutputStream out = Files.newOutputStream(note)) {
			holds.store(out, null);
		}
	}

	/**
	 * Removes what a download of an hour ago or more left of a file it never kept: the
	 * build it was of was ended before it could.
	 */
	private void abandoned(Path versions, String asset) {
		Instant before = Instant.now().minus(Duration.ofHours(1));
		try (Stream<Path> files = Files.list(versions)) {
			for (Path file : files.toList()) {
				String name = file.getFileName().toString();
				if (name.startsWith("." + asset) && name.endsWith(DOWNLOAD)
						&& Files.getLastModifiedTime(file).toInstant().isBefore(before)) {
					Files.deleteIfExists(file);
				}
			}
		}
		catch (IOException ex) {
			this.debug.accept("what a download left stays under " + versions + ": " + ex);
		}
	}

	/**
	 * Removes the binaries kept for the other builds of the version: a build's binary is
	 * used by the plugin of that build alone, and the one just kept replaces them.
	 */
	private void forget(Path keeping, String asset) {
		Path own = this.cache.resolve(this.version).resolve(directory(build()));
		try (Stream<Path> builds = Files.list(this.cache.resolve(this.version))) {
			for (Path other : builds.filter(Files::isDirectory).toList()) {
				if (!other.equals(keeping) && !other.equals(own)) {
					Files.deleteIfExists(other.resolve(asset));
				}
			}
		}
		catch (IOException ex) {
			this.debug.accept("the binaries of other builds stay under " + this.cache + ": " + ex);
		}
	}

}
