import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

// What a failing check of a group says under a JDK, and which frames of the current
// thread's stack AssertJ asks for while it says it (a loader that prints the frames of
// Thread.getStackTrace's callers is no help: printed instead is the message, whose
// words are the only output).
public class Group {

	static void probe(String what, Runnable check) {
		try {
			check.run();
			System.out.println(what + ": passed");
		}
		catch (Throwable t) {
			System.out.println(what + ": " + t.getClass().getName() + " | " + t.getMessage().replace("\n", "\\n"));
		}
	}

	public static void main(String[] args) {
		probe("int[] contains", () -> assertThat(new int[] { 1 }).contains(2));
		probe("int[] containsOnly", () -> assertThat(new int[] { 1 }).containsOnly(2));
		probe("String[] contains", () -> assertThat(new String[] { "a" }).contains("b"));
		probe("List contains", () -> assertThat(List.of(1)).contains(2));
		probe("Map containsKey", () -> assertThat(Map.of(1, 2)).containsKey(3));
		probe("String contains", () -> assertThat("abc").contains("x"));
		probe("char[] contains", () -> assertThat(new char[] { 'a' }).contains('b'));
		probe("int[] doesNotContain", () -> assertThat(new int[] { 1 }).doesNotContain(1));
	}

}
