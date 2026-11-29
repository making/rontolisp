package shop;

import org.assertj.core.api.AbstractAssert;
import org.assertj.core.api.SoftAssertions;

public class MainAssert extends AbstractAssert<MainAssert, String> {

    public MainAssert(String actual) {
        super(actual, MainAssert.class);
    }

    public static MainAssert of(SoftAssertions softly, String actual) {
        return softly.proxy(MainAssert.class, String.class, actual);
    }

    public MainAssert isY() {
        if (!actual.equals("y")) {
            failWithMessage("not y: %s", actual);
        }
        return this;
    }

}
