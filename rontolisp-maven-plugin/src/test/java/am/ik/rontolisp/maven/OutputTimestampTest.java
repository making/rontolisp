package am.ik.rontolisp.maven;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutputTimestampTest {

	@Test
	void theBuildClockIsTheTimestampMavenReadsAsSeconds() {
		assertThat(OutputTimestamp.epochSeconds("2026-12-15T00:00:00Z")).isEqualTo("1797292800");
		assertThat(OutputTimestamp.epochSeconds("2026-12-15T09:00:00+09:00")).isEqualTo("1797292800");
		assertThat(OutputTimestamp.epochSeconds("1797292800")).isEqualTo("1797292800");
		// unset, or one character: Maven's builds that are not reproducible
		assertThat(OutputTimestamp.epochSeconds(null)).isNull();
		assertThat(OutputTimestamp.epochSeconds("")).isNull();
		assertThat(OutputTimestamp.epochSeconds("1")).isNull();
		assertThatThrownBy(() -> OutputTimestamp.epochSeconds("yesterday")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("project.build.outputTimestamp");
	}

}
