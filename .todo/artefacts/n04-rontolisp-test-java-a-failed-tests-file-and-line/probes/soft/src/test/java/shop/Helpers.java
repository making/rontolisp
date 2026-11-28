package shop;

import org.assertj.core.api.SoftAssertions;

class Helpers {

    static void check(SoftAssertions softly) {
        softly.assertThat("helper").isEqualTo("file");
    }

}
