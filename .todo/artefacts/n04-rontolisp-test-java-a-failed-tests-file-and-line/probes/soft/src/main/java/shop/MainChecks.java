package shop;

import org.assertj.core.api.SoftAssertions;

public class MainChecks {

    public static void check(SoftAssertions softly) {
        softly.assertThat("main").isEqualTo("code");
    }

}
