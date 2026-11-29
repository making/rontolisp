package q;

import java.util.concurrent.TimeUnit;

import org.assertj.core.api.AbstractAssert;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class SlowTest {

    static class SlowAssert extends AbstractAssert<SlowAssert, String> {

        SlowAssert(String actual) {
            super(actual, SlowAssert.class);
        }

        SlowAssert slowly() throws InterruptedException {
            Thread.sleep(5);
            return failing();
        }

        SlowAssert failing() {
            failWithMessage("slow %s", actual);
            return this;
        }

    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void aSlowCheck() throws InterruptedException {
        new SlowAssert("x").slowly();
    }

    @Test
    void bAnotherCheck() {
        new SlowAssert("y").failing();
    }

}
