import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

// Which class a failing check throws under a JDK, with and without opentest4j on the
// class path: run twice, the class path the only difference.
public class Choice {

	static void probe(String what, Runnable check) {
		try {
			check.run();
			System.out.println(what + ": passed");
		}
		catch (Throwable t) {
			System.out.println(what + ": " + t.getClass().getName() + " | "
					+ t.getMessage().replace("\n", "\\n"));
		}
	}

	public static void main(String[] args) {
		probe("isEqualTo", () -> assertThat(1).isEqualTo(2));
		probe("isEqualTo string", () -> assertThat("a").isEqualTo("b"));
		probe("contains", () -> assertThat("abc").contains("x"));
		probe("containsExactly", () -> assertThat(List.of(1)).containsExactly(2));
		probe("isNull", () -> assertThat("a").isNull());
		probe("hasSize", () -> assertThat(List.of(1)).hasSize(2));
		probe("satisfies", () -> assertThat("abc").satisfies(s -> assertThat(s).hasSize(1),
				s -> assertThat(s).startsWith("x")));
	}

}
