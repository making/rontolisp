import java.util.List;

import org.assertj.core.description.TextDescription;
import org.assertj.core.error.AssertionErrorCreator;

// What AssertJ's public AssertionErrorCreator (javap) makes of a group's failures under a
// JDK: the class, by the description it is given.
public class Creator {

	public static void main(String[] args) {
		AssertionErrorCreator creator = new AssertionErrorCreator();
		List<AssertionError> failures = List.of(new AssertionError("x"));
		System.out.println("null " + creator.multipleAssertionsError(null, failures).getClass().getName());
		System.out.println("empty " + creator.multipleAssertionsError(new TextDescription(""), failures).getClass().getName());
		System.out.println("text " + creator.multipleAssertionsError(new TextDescription("d"), failures).getClass().getName());
	}

}
