import java.util.List;

import org.opentest4j.MultipleFailuresError;

// What opentest4j's MultipleFailuresError says of a null heading, and of a blank one.
public class Heading {

	public static void main(String[] args) {
		for (String heading : new String[] { null, "", "  ", "h" }) {
			MultipleFailuresError error = new MultipleFailuresError(heading, List.of(new AssertionError("x")));
			System.out.println("[" + heading + "] " + error.getMessage().replace("\n", "\\n") + " | "
					+ error.getFailures().size() + " " + error.hasFailures());
		}
		System.out.println(new MultipleFailuresError("h", List.of()).getMessage());
	}

}
