package p;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

// What the project's own AssertJ's soft assertions do in a run.
class SoftTest {

	@Test
	void soft() {
		SoftAssertions softly = new SoftAssertions();
		softly.assertThat(1).isEqualTo(2);
		softly.assertThat("a").isEqualTo("b");
		softly.assertAll();
	}

}
