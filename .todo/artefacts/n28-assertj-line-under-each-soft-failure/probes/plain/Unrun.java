import org.assertj.core.api.AbstractAssert;
import org.assertj.core.api.SoftAssertions;
import org.opentest4j.MultipleFailuresError;

import static org.assertj.core.api.Assertions.assertThat;

public class Unrun {

    static class NameAssert extends AbstractAssert<NameAssert, String> {

        NameAssert(String actual) {
            super(actual, NameAssert.class);
        }

        NameAssert isBob() {
            failWithMessage("not bob: %s", actual);
            return this;
        }

    }

    public static void main(String[] args) {
        try {
            assertThat("a").satisfies(value -> assertThat(value).isEqualTo("b"));
        }
        catch (MultipleFailuresError all) {
            System.out.println(all.getFailures().size() + " [" + all.getFailures().get(0).getMessage() + "]");
        }
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(1).isEqualTo(2);
        softly.fail("own");
        System.out.println(softly.errorsCollected().size() + " " + softly.wasSuccess());
        try {
            new NameAssert("ann").isBob();
        }
        catch (AssertionError failed) {
            System.out.println(failed.getMessage());
        }
    }

}
