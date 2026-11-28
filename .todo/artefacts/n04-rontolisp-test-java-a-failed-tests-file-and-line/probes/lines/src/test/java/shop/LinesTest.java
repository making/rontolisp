package shop;

import java.util.List;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

class LinesTest extends Checks {

    @Test
    void aCheckOfAssertJ() {
        int two = 1 + 1;
        assertThat(two).isEqualTo(3);
    }

    @Test
    void bAnAssertionOfJUnit() {
        assertEquals(3, 1 + 1);
    }

    @Test
    void cFailOfJUnit() {
        fail("failed here");
    }

    @Test
    void dAnExceptionOfTheCodeUnderTest() {
        new Cart().add("spoon", 1);
    }

    @Test
    void eAnExceptionOfTheTest() {
        throw new IllegalStateException("thrown here");
    }

    @Test
    void fACheckInAHelper() {
        int total = new Cart().add("tea", 2).total();
        checkTotal(total);
    }

    private static void checkTotal(int total) {
        assertThat(total).isEqualTo(1000);
    }

    @Test
    void gACheckInALambda() {
        List.of(1, 2).forEach(each -> assertThat(each).isLessThan(2));
    }

    @Test
    void hAChainOverLines() {
        assertThat("cup")
            .startsWith("c")
            .endsWith("t");
    }

    @Test
    void iAWrappedException() {
        try {
            new Cart().add("spoon", 1);
        }
        catch (IllegalArgumentException ex) {
            throw new IllegalStateException("wrapped", ex);
        }
    }

    @Test
    void jACheckOfAClassAbove() {
        checkPositive(-1);
    }

    @Test
    void kAThrownByThatDidNotThrow() {
        assertThatThrownBy(() -> new Cart().add("tea", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lACheckOfANestedHelperClass() {
        Helper.check("tea");
    }

    static class Helper {

        static void check(String item) {
            assertThat(item).isEqualTo("cup");
        }

    }

    @Test
    void mAnExceptionOfTheJdk() {
        List.of().get(0);
    }

    @Test
    void nANullPointer() {
        String text = null;
        text.length();
    }

    @Test
    void oSoftAssertions() {
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(1).isEqualTo(2);
        softly.assertThat("a").isEqualTo("b");
        softly.assertAll();
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2 })
    void pARunOfAParameterizedTest(int value) {
        assertThat(value).isEqualTo(1);
    }

    @Test
    void qAFailureCaughtAndThrownAgain() {
        AssertionError kept = null;
        try {
            assertThat(1).isEqualTo(2);
        }
        catch (AssertionError ex) {
            kept = ex;
        }
        System.out.println("kept " + (kept != null));
        throw kept;
    }

    @Test
    void rACheckInAFinallyAfterAnother() {
        try {
            assertThat(1).isEqualTo(2);
        }
        finally {
            System.out.println("finally");
        }
    }

    @Nested
    class Inner {

        @BeforeEach
        void before() {
            assertThat("before").isEmpty();
        }

        @Test
        void sAFailureOfBeforeEach() {
        }

    }

}
