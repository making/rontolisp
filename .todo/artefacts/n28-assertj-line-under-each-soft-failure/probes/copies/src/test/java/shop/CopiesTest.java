package shop;

import java.util.ArrayList;
import java.util.List;

import org.assertj.core.api.AbstractAssert;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CopiesTest {

    static String shown(Throwable error) {
        return error.getClass().getName() + " [" + error.getMessage() + "]";
    }

    static class Seeing extends SoftAssertions {

        final List<AssertionError> handed = new ArrayList<>();

        @Override
        public void collectAssertionError(AssertionError error) {
            handed.add(error);
            System.out.println("handed " + shown(error));
            super.collectAssertionError(error);
        }

    }

    static class Undecorated extends SoftAssertions {

        @Override
        protected <T extends Throwable> List<T> decorateErrorsCollected(List<? extends T> errors) {
            return new ArrayList<>(errors);
        }

    }

    static class MyError extends AssertionError {

        MyError(String message) {
            super(message);
        }

    }

    static AssertionError made() {
        return new AssertionError("made here");
    }

    @Test
    void aCopies() {
        Seeing softly = new Seeing();
        softly.setAfterAssertionErrorCollected(error -> System.out.println("told " + shown(error)));
        softly.assertThat(1).isEqualTo(2);
        softly.collectAssertionError(new MyError("mine"));
        List<Throwable> first = softly.errorsCollected();
        List<Throwable> second = softly.errorsCollected();
        List<AssertionError> third = softly.assertionErrorsCollected();
        for (int i = 0; i < first.size(); i++) {
            Throwable copy = first.get(i);
            AssertionError original = softly.handed.get(i);
            System.out.println("collected " + shown(copy));
            System.out.println("same as handed " + (copy == original) + ", same twice " + (copy == second.get(i))
                    + ", same as assertionErrorsCollected " + (copy == third.get(i)));
            System.out.println("cause " + copy.getCause() + ", cause is handed " + (copy.getCause() == original));
            System.out.println("handed now " + shown(original));
            System.out.println("trace " + copy.getStackTrace().length + " " + original.getStackTrace().length + " "
                    + (copy.getStackTrace().length > 0 ? copy.getStackTrace()[0] : null));
            System.out.println("suppressed " + copy.getSuppressed().length);
        }
    }

    @Test
    void bUndecorated() {
        Undecorated softly = new Undecorated();
        softly.assertThat(1).isEqualTo(2);
        System.out.println("undecorated " + shown(softly.errorsCollected().get(0)));
        try {
            softly.assertAll();
        }
        catch (AssertionError all) {
            System.out.println("undecorated all " + shown(all));
        }
    }

    @Test
    void cMadeElsewhere() {
        SoftAssertions softly = new SoftAssertions();
        AssertionError early = made();
        softly.collectAssertionError(
                early);
        softly.collectAssertionError(new AssertionError(""));
        softly.collectAssertionError(new AssertionError("two line breaks\n\n"));
        softly.collectAssertionError(new AssertionError("ends with a line\nat X.y(X.java:1)"));
        softly.collectAssertionError(new AssertionError("crlf\r\n"));
        softly.fail("failed");
        softly.fail("");
        softly.check(
                () ->
                    assertThat(1).isEqualTo(2));
        SoftAssertions other = new SoftAssertions();
        other.assertThat(3).isEqualTo(4);
        softly.assertAlso(
                other);
        Thread thread = new Thread(() -> softly.assertThat(5).isEqualTo(6));
        thread.start();
        try {
            thread.join();
        }
        catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
        List.of(7).forEach(softly.assertThat(8)::isEqualTo);
        for (Throwable each : softly.errorsCollected()) {
            System.out.println("elsewhere " + shown(each));
        }
    }

    @Test
    void gNoMessage() {
        SoftAssertions softly = new SoftAssertions();
        softly.collectAssertionError(new AssertionError());
        try {
            System.out.println("no message " + softly.errorsCollected().size());
        }
        catch (RuntimeException thrown) {
            System.out.println("no message threw " + thrown.getClass().getName());
        }
        try {
            softly.assertAll();
        }
        catch (Throwable thrown) {
            System.out.println("no message assertAll " + shown(thrown));
        }
    }

    @Test
    void hClasses() {
        SoftAssertions softly = new SoftAssertions();
        softly.collectAssertionError(new AssertionError("plain"));
        softly.collectAssertionError(new org.opentest4j.AssertionFailedError("failed", "e", "a"));
        softly.collectAssertionError(new org.opentest4j.AssertionFailedError("failed with a cause", new IllegalStateException("c")));
        softly.collectAssertionError(new org.opentest4j.AssertionFailedError("failed no values"));
        softly.collectAssertionError(new org.opentest4j.MultipleFailuresError("heading", List.of(new AssertionError("x"))));
        softly.collectAssertionError(new org.assertj.core.error.AssertJMultipleFailuresError("heading", List.of(new AssertionError("y"))));
        softly.collectAssertionError(new AssertionError("with a cause", new IllegalStateException("d")));
        softly.collectAssertionError(new MyError("subclass"));
        softly.collectAssertionError(new org.opentest4j.AssertionFailedError("failed\n", "e", "a") {
        });
        AssertionError suppressing = new AssertionError("suppressing");
        suppressing.addSuppressed(new IllegalStateException("s"));
        softly.collectAssertionError(suppressing);
        List<Throwable> collected = softly.errorsCollected();
        for (Throwable each : collected) {
            System.out.println("class " + shown(each) + " cause " + each.getCause() + " suppressed " + each.getSuppressed().length);
            if (each instanceof org.opentest4j.AssertionFailedError failed) {
                System.out.println("  values " + failed.isExpectedDefined() + " " + failed.getExpected() + " " + failed.getActual());
            }
        }
        try {
            softly.assertAll();
        }
        catch (org.opentest4j.MultipleFailuresError all) {
            System.out.println("all " + shown(all));
            for (int i = 0; i < all.getFailures().size(); i++) {
                Throwable each = all.getFailures().get(i);
                System.out.println("all's " + shown(each) + " same as errorsCollected " + (each == collected.get(i)));
            }
        }
    }

    @Test
    void dRequirements() {
        try {
            assertThat("a").satisfies(
                    value ->
                        assertThat(value).isEqualTo("b"));
        }
        catch (AssertionError all) {
            System.out.println("requirements " + shown(all));
            for (Throwable each : ((org.opentest4j.MultipleFailuresError) all).getFailures()) {
                System.out.println("requirement " + shown(each));
            }
        }
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat("c").satisfies(
                value ->
                    assertThat(value).isEqualTo("d"));
        softly.assertThat("e").satisfies(value -> softly.assertThat(value).isEqualTo("f"));
        for (Throwable each : softly.errorsCollected()) {
            System.out.println("soft requirements " + shown(each));
        }
    }

    record Person(String name) {
    }

    static class PersonAssert extends AbstractAssert<PersonAssert, Person> {

        PersonAssert(Person actual) {
            super(actual, PersonAssert.class);
        }

        PersonAssert hasName(String name) {
            if (!actual.name().equals(name)) {
                failWithMessage("name %s but %s", name, actual.name());
            }
            return this;
        }

        PersonAssert isOld() {
            assertThat(actual.name()).isEqualTo("old");
            return this;
        }

    }

    @Test
    void eProxied() {
        SoftAssertions softly = new SoftAssertions();
        softly.proxy(PersonAssert.class, Person.class, new Person("ann")).hasName("bob").isOld();
        MainAssert.of(softly, "x").isY();
        for (Throwable each : softly.errorsCollected()) {
            System.out.println("proxied " + shown(each));
        }
    }

    SoftAssertions inField = new SoftAssertions();

    {
        inField.assertThat(9).isEqualTo(10);
    }

    static final SoftAssertions IN_STATIC = new SoftAssertions();

    static {
        IN_STATIC.assertThat(11).isEqualTo(12);
    }

    @Test
    void fInitializers() {
        System.out.println("initializer " + shown(inField.errorsCollected().get(0)));
        System.out.println("static initializer " + shown(IN_STATIC.errorsCollected().get(0)));
        Runnable nested = () -> {
            Runnable inner = () -> inField.assertThat(13).isEqualTo(14);
            inner.run();
        };
        nested.run();
        System.out.println("nested lambda " + shown(inField.errorsCollected().get(1)));
    }

}
