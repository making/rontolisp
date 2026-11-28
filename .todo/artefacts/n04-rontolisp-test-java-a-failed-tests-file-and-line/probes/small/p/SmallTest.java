package p;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SmallTest {

    static int counter;

    @Test
    void aCheck() {
        counter = 7;
        int two = 1 + 1;
        assertThat(two).isEqualTo(3);
    }

}
