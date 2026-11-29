import org.assertj.core.api.AbstractAssert;
import org.assertj.core.api.SoftAssertions;

import static org.assertj.core.api.Assertions.assertThat;

public class Main {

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
            assertThat("a").satisfies(v -> assertThat(v).isEqualTo("b"));
        }
        catch (AssertionError all) {
            System.out.println("[" + all.getMessage() + "]");
        }
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(1).isEqualTo(2);
        System.out.println("[" + softly.errorsCollected().get(0).getMessage() + "]");
        try {
            new NameAssert("ann").isBob();
        }
        catch (AssertionError failed) {
            System.out.println("[" + failed.getMessage() + "]");
        }
    }

}
