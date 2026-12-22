package am.ik.rontolisp.maven;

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
import java.util.List;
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
	 * The binary of a build is the one its version's release holds for the platform,
	 * asked what build it is of -- its version, its commit and the digest of its sources:
	 * downloaded once and kept under them, used from there by an offline build too, and
	 * one the build names is used where it answers the build. The plugin of other sources
	 * has none while the release holds the same file -- the release is not asked again
	 * within hours, then asked for the file only if it changed, and a file the server
	 * sends all the same is not read -- and has its own once the release holds it. A
	 * platform the release holds no file for has none, and what a download that was ended
	 * left behind is removed.
	 */
	@Test
	void theBinaryOfThePluginsBuildIsDownloadedOnceAndAnotherBuildsIsNotUsed() throws Exception {
		assumeTrue(File.separatorChar == '/', "the stand-in for the binary is a shell script");
		String first = "a".repeat(64);
		String second = "b".repeat(64);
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
				byte[] bytes = """
						#!/bin/sh
						echo '{"version": "1.2.3", "gitCommit": "abc1234", "sourceDigest": "%s"}'
						""".formatted(digest).getBytes(StandardCharsets.UTF_8);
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
			Path cache = this.directory.resolve("cache");
			List<String> said = new ArrayList<>();
			CompilerBinary build = new CompilerBinary(cache, "1.2.3", "abc1234", first, said::add, said::add);
			assertThat(build.kept(asset, releases, true)).isNull();
			// what a build ended in its download left is removed by the next
			Path abandoned = Files.createDirectories(cache.resolve("1.2.3")).resolve("." + asset + "1.download");
			Files.write(abandoned, new byte[1]);
			Files.setLastModifiedTime(abandoned, FileTime.from(Instant.now().minus(Duration.ofHours(7))));
			Path kept = Objects.requireNonNull(build.kept(asset, releases, false));
			assertThat(kept).isEqualTo(cache.resolve("1.2.3/abc1234-" + first + "/" + asset)).isExecutable();
			assertThat(build.kept(asset, releases, true)).isEqualTo(kept);
			assertThat(build.kept(asset, releases, false)).isEqualTo(kept);
			assertThat(requests).hasValue(1);
			assertThat(build.given(kept)).isEqualTo(kept);
			// the same sources at another commit are another build: a module that fetches
			// carries its compiler's commit
			assertThat(new CompilerBinary(cache, "1.2.3", "fff0000", first, said::add, said::add).given(kept)).isNull();

			// the plugin of other sources: within hours of the release's answer it asks
			// nothing, later the file is not sent again
			FileTime written = FileTime.fromMillis(1_000_000);
			Files.setLastModifiedTime(kept, written);
			Path note = cache.resolve("1.2.3/" + asset + ".release");
			FileTime hoursAgo = FileTime.from(Instant.now().minus(Duration.ofHours(7)));
			CompilerBinary later = new CompilerBinary(cache, "1.2.3", "abc1234", second, said::add, said::add);
			assertThat(later.given(kept)).isNull();
			assertThat(later.kept(asset, releases, false)).isNull();
			assertThat(requests).hasValue(1);
			Files.setLastModifiedTime(note, hoursAgo);
			assertThat(later.kept(asset, releases, false)).isNull();
			assertThat(requests).hasValue(2);
			assertThat(said).anyMatch(line -> line.contains("is of the build 1.2.3@abc1234/aaaaaaaaaaaa,")
					&& line.contains("of 1.2.3@abc1234/bbbbbbbbbbbb: compiling in this JVM"));
			// nor read where the server sends it whatever it is asked
			conditional.set(false);
			Files.setLastModifiedTime(note, hoursAgo);
			assertThat(later.kept(asset, releases, false)).isNull();
			assertThat(requests).hasValue(3);
			assertThat(Files.getLastModifiedTime(kept)).isEqualTo(written);

			// the release moves on to those sources: their plugin has its binary, alone
			released.set(second);
			Files.setLastModifiedTime(note, hoursAgo);
			assertThat(later.kept(asset, releases, false))
				.isEqualTo(cache.resolve("1.2.3/abc1234-" + second + "/" + asset));
			assertThat(requests).hasValue(4);

			assertThat(later.kept("rontolisp-linux-arm64", releases, false)).isNull();
			assertThat(said).anyMatch(line -> line.contains("rontolisp-linux-arm64 (HTTP status 404)"));
			try (var files = Files.walk(cache)) {
				assertThat(files.filter(Files::isRegularFile).map(file -> cache.relativize(file).toString()))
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
