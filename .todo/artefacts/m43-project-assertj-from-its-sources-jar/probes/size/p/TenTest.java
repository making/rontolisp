package p;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

// Ten checks that pass: the size and the compile of a run against each AssertJ.
class TenTest {

	@Test
	void passes() {
		assertThat(1 + 1).isEqualTo(2);
		assertThat("abc").startsWith("a").contains("b").hasSize(3);
		assertThat(List.of(1, 2, 3)).containsExactly(1, 2, 3).doesNotContain(4);
		assertThat(Map.of("k", 1)).containsEntry("k", 1);
		assertThat(Optional.of("v")).contains("v");
		assertThat(0.1 + 0.2).isCloseTo(0.3, within(1e-9));
		assertThat(new int[] { 1, 2 }).contains(2);
		assertThat((Object) "s").isInstanceOf(String.class);
		assertThatThrownBy(() -> Integer.parseInt("x")).isInstanceOf(NumberFormatException.class)
			.hasMessageContaining("x");
		assertThat(List.of("a", "bb")).extracting(String::length).containsExactly(1, 2);
	}

}
