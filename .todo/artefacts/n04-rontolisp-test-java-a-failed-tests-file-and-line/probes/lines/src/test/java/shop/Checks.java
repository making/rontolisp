package shop;

import static org.assertj.core.api.Assertions.assertThat;

abstract class Checks {

    static void checkPositive(int value) {
        assertThat(value).isPositive();
    }

}
