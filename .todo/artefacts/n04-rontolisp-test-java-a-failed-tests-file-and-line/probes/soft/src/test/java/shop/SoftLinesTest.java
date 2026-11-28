package shop;

import java.util.List;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SoftLinesTest {

    @Test
    void where() {
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(1).isEqualTo(2);
        List.of(3).forEach(each -> softly.assertThat(each).isEqualTo(4));
        new Runnable() {
            @Override
            public void run() {
                softly.assertThat(5).isEqualTo(6);
            }
        }.run();
        Inner.check(softly);
        Helpers.check(softly);
        MainChecks.check(softly);
        softly.assertThat("chain")
            .startsWith("c")
            .endsWith("x");
        softly.assertThat("described").as("named").isEqualTo("other");
        softly.assertThat("ends with a line break").isEqualTo("a\n");
        System.out.println("collected " + softly.errorsCollected().size());
        softly.errorsCollected().forEach(error -> System.out.println("[" + error.getMessage() + "]"));
        softly.assertAll();
    }

    @Test
    void assertedSoftly() {
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(7).isEqualTo(8);
        });
    }

    @Test
    void satisfied() {
        assertThat("text").satisfies(text -> assertThat(text).isEqualTo("a"), text -> assertThat(text).isEmpty());
    }

    static class Inner {

        static void check(SoftAssertions softly) {
            softly.assertThat("inner").isEqualTo("class");
        }

    }

    @Nested
    class Deeper {

        @Test
        void inside() {
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(9).isEqualTo(10);
            softly.assertAll();
        }

    }

}
