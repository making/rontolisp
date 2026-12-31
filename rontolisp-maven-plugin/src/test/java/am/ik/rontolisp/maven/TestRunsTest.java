package am.ik.rontolisp.maven;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class TestRunsTest {

	@TempDir
	Path project;

	@Test
	void whatTheSourcesAndTheEnvironmentSayOfTheJvmOfARun() throws Exception {
		Path sources = Files.createDirectories(this.project.resolve("src/main/java"));
		Files.writeString(Files.createDirectory(sources.resolve("app")).resolve("App.java"),
				"package app; class App { }");
		Path classes = Files.createDirectories(this.project.resolve("target/classes"));
		Path jar = this.project.resolve("library-1.0-sources.jar");
		Path assertj = this.project.resolve("assertj-core-3.27.7-sources.jar");
		for (Path large : List.of(jar, assertj, classes.resolve("App.class"))) {
			try (RandomAccessFile file = new RandomAccessFile(large.toFile(), "rw")) {
				file.setLength(3_000_000);
			}
		}
		List<Path> few = List.of(this.project.resolve("no/such/root"), classes, sources, jar, assertj);

		assertThat(TestRuns.few(few, false)).isTrue();
		assertThat(TestRuns.few(few, true)).isFalse();
		assertThat(TestRuns.few(List.of(sources, jar, jar), false)).isFalse();

		assertThat(TestRuns.compileOptions(true, Map.of("JAVA_TOOL_OPTIONS", "-Xmx4g")))
			.containsExactly("-XX:TieredStopAtLevel=1");
		assertThat(TestRuns.compileOptions(false, Map.of())).isEmpty();
		assertThat(TestRuns.compileOptions(true, Map.of("JAVA_TOOL_OPTIONS", "-XX:TieredStopAtLevel=4"))).isEmpty();
		assertThat(TestRuns.compileOptions(true, Map.of("JDK_JAVA_OPTIONS", "-XX:-TieredCompilation"))).isEmpty();

		for (String properties : List.of("-Xmx4g -Dhttps.proxyHost=proxy", "\"-Djavax.net.ssl.trustStore=my ca.p12\"",
				"@options")) {
			assertThat(TestRuns.settingProperties(Map.of("JDK_JAVA_OPTIONS", properties)))
				.isEqualTo("JDK_JAVA_OPTIONS");
		}
		assertThat(TestRuns.settingProperties(Map.of("JAVA_TOOL_OPTIONS", "-Xmx4g -javaagent:/opt/a-Dir/agent.jar",
				"MAVEN_OPTS", "-Dhttps.proxyHost=proxy")))
			.isNull();
	}

}
