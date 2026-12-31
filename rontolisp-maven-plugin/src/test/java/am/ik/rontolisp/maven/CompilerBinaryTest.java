package am.ik.rontolisp.maven;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CompilerBinaryTest {

	@TempDir
	Path directory;

	/**
	 * The binary of a build is the one its version's release holds for the platform, kept
	 * where its SHA-256 is the one published with the plugin and it says it is of the
	 * build -- its version, its commit and the digest of its sources: downloaded once and
	 * kept under them, used from there by an offline build too, and one the build names
	 * is used where it answers the build. A file of other bytes is never run: the plugin
	 * of other sources has none while the release holds the same file -- the release is
	 * not asked again within hours, then asked for the file only if it changed, and a
	 * file the server sends all the same is not read -- and has its own once the release
	 * holds it. A plugin that publishes no digest downloads nothing, a platform the
	 * release holds no file for has none, and what a download that was ended left behind
	 * is removed.
	 */
	@Test
	void theBinaryOfThePluginsBuildIsDownloadedOnceAndAnotherBuildsIsNotRun() throws Exception {
		assumeTrue(File.separatorChar == '/', "the stand-in for the binary is a shell script");
		String first = "a".repeat(64);
		String second = "b".repeat(64);
		Path ran = this.directory.resolve("ran");
		Map<String, byte[]> files = new HashMap<>();
		for (String digest : List.of(first, second)) {
			files.put(digest, """
					#!/bin/sh
					echo %s >> '%s'
					echo '{"version": "1.2.3", "gitCommit": "abc1234", "sourceDigest": "%s"}'
					""".formatted(digest, ran, digest).getBytes(StandardCharsets.UTF_8));
		}
		AtomicReference<String> released = new AtomicReference<>(first);
		AtomicBoolean conditional = new AtomicBoolean(true);
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/releases/1.2.3/rontolisp-linux-amd64", exchange -> {
			requests.incrementAndGet();
			String digest = released.get();
			String tag = "\"" + digest + "\"";
			exchange.getResponseHeaders().add("ETag", tag);
			if (conditional.get() && tag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
				exchange.sendResponseHeaders(304, -1);
			}
			else {
				byte[] bytes = Objects.requireNonNull(files.get(digest));
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
			}
			exchange.close();
		});
		server.start();
		try {
			String releases = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort()
					+ "/releases/";
			String asset = "rontolisp-linux-amd64";
			Path firstFile = Files.write(this.directory.resolve("first"), Objects.requireNonNull(files.get(first)));
			Path secondFile = Files.write(this.directory.resolve("second"), Objects.requireNonNull(files.get(second)));
			Map<String, String> published = CompilerBinary.published(new ByteArrayInputStream("""
					%s  rontolisp-linux-amd64
					%s *artifacts/rontolisp-linux-arm64/rontolisp-linux-arm64
					""".formatted(CompilerBinary.sha256(firstFile), CompilerBinary.sha256(secondFile))
				.getBytes(StandardCharsets.UTF_8)));
			assertThat(published).containsOnlyKeys(asset, "rontolisp-linux-arm64");
			assertThat(published.get(asset)).hasSize(64).isNotEqualTo(published.get("rontolisp-linux-arm64"));
			assertThat(CompilerBinary.published(null)).isEmpty();
			String firstPublished = CompilerBinary.sha256(firstFile);
			String secondPublished = CompilerBinary.sha256(secondFile);

			Path cache = this.directory.resolve("cache");
			List<String> said = new ArrayList<>();
			CompilerBinary build = new CompilerBinary(cache, "1.2.3", "abc1234", first, "this JVM", said::add,
					said::add);
			assertThat(build.kept(asset, firstPublished, releases, true)).isNull();
			assertThat(build.kept(asset, null, releases, false)).isNull();
			assertThat(requests).hasValue(0);
			// what a build ended in its download left is removed by the next
			Path abandoned = Files.createDirectories(cache.resolve("1.2.3")).resolve("." + asset + "1.download");
			Files.write(abandoned, new byte[1]);
			Files.setLastModifiedTime(abandoned, FileTime.from(Instant.now().minus(Duration.ofHours(7))));
			// bytes other than the ones published are not run, whatever they would say
			assertThat(build.kept(asset, secondPublished, releases, false)).isNull();
			assertThat(ran).doesNotExist();
			assertThat(said).anyMatch(line -> line.contains("has the SHA-256 " + firstPublished.substring(0, 12)
					+ ", and the plugin's build published " + secondPublished.substring(0, 12)));
			Path note = cache.resolve("1.2.3/" + asset + ".release");
			Files.delete(note);
			Path kept = Objects.requireNonNull(build.kept(asset, firstPublished, releases, false));
			assertThat(kept).isEqualTo(cache.resolve("1.2.3/abc1234-" + first + "/" + asset)).isExecutable();
			assertThat(build.kept(asset, firstPublished, releases, true)).isEqualTo(kept);
			assertThat(build.kept(asset, firstPublished, releases, false)).isEqualTo(kept);
			assertThat(requests).hasValue(2);
			assertThat(build.given(kept)).isEqualTo(kept);
			// the same sources at another commit are another build: a module that fetches
			// carries its compiler's commit
			assertThat(
					new CompilerBinary(cache, "1.2.3", "fff0000", first, "this JVM", said::add, said::add).given(kept))
				.isNull();

			// the plugin of other sources: within hours of the release's answer it asks
			// nothing, later the file is not sent again
			FileTime written = FileTime.fromMillis(1_000_000);
			Files.setLastModifiedTime(kept, written);
			FileTime hoursAgo = FileTime.from(Instant.now().minus(Duration.ofHours(7)));
			CompilerBinary later = new CompilerBinary(cache, "1.2.3", "abc1234", second, "this JVM", said::add,
					said::add);
			assertThat(later.given(kept)).isNull();
			assertThat(later.kept(asset, secondPublished, releases, false)).isNull();
			assertThat(requests).hasValue(2);
			Files.setLastModifiedTime(note, hoursAgo);
			assertThat(later.kept(asset, secondPublished, releases, false)).isNull();
			assertThat(requests).hasValue(3);
			assertThat(said).anyMatch(line -> line.contains("is the file it held before, has the SHA-256 "
					+ firstPublished.substring(0, 12) + ", and the plugin's build published "
					+ secondPublished.substring(0, 12) + ": compiling in this JVM"));
			// nor read where the server sends it whatever it is asked
			conditional.set(false);
			Files.setLastModifiedTime(note, hoursAgo);
			assertThat(later.kept(asset, secondPublished, releases, false)).isNull();
			assertThat(requests).hasValue(4);
			assertThat(Files.getLastModifiedTime(kept)).isEqualTo(written);

			// the release moves on to those sources: their plugin has its binary, alone
			released.set(second);
			Files.setLastModifiedTime(note, hoursAgo);
			assertThat(later.kept(asset, secondPublished, releases, false))
				.isEqualTo(cache.resolve("1.2.3/abc1234-" + second + "/" + asset));
			assertThat(requests).hasValue(5);

			assertThat(later.kept("rontolisp-linux-arm64", secondPublished, releases, false)).isNull();
			assertThat(said).anyMatch(line -> line.contains("rontolisp-linux-arm64 (HTTP status 404)"));
			try (var walked = Files.walk(cache)) {
				assertThat(walked.filter(Files::isRegularFile).map(file -> cache.relativize(file).toString()))
					.containsExactlyInAnyOrder("1.2.3/abc1234-" + second + "/rontolisp-linux-amd64",
							"1.2.3/rontolisp-linux-amd64.release", "1.2.3/rontolisp-linux-arm64.release");
			}
		}
		finally {
			server.stop(0);
		}
		assertThat(CompilerBinary.asset("Linux", "amd64")).isEqualTo("rontolisp-linux-amd64");
		assertThat(CompilerBinary.asset("Linux", "aarch64")).isEqualTo("rontolisp-linux-arm64");
		assertThat(CompilerBinary.asset("Mac OS X", "aarch64")).isEqualTo("rontolisp-darwin-arm64");
		assertThat(CompilerBinary.asset("Mac OS X", "x86_64")).isNull();
		assertThat(CompilerBinary.asset("Windows 11", "amd64")).isNull();
	}

}
