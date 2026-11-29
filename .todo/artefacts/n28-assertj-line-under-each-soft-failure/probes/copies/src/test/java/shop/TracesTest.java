package shop;

import java.util.List;

import org.assertj.core.api.AbstractAssert;
import org.assertj.core.api.SoftAssertions;
import org.assertj.core.error.AssertJMultipleFailuresError;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TracesTest {

    static void trace(String title, Throwable error) {
        System.out.println(title + " " + error.getClass().getName() + " [" + error.getMessage() + "]");
        for (StackTraceElement each : error.getStackTrace()) {
            String name = each.getClassName();
            if (!name.startsWith("org.junit") && !name.startsWith("org.apache") && !name.startsWith("jdk.internal")
                    && !name.startsWith("java.lang.reflect")) {
                System.out.println("  " + each);
            }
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

        PersonAssert viaHelper(String name) {
            return helper(name);
        }

        private PersonAssert helper(String name) {
            failWithMessage("helper %s", name);
            return this;
        }

        PersonAssert nullChecked() {
            isNotNull();
            return this;
        }

        PersonAssert other(String name) {
            new OtherAssert(actual).hasName(name);
            return this;
        }

        PersonAssert thrown() {
            throw new AssertionError("thrown by hand");
        }

    }

    static class OtherAssert extends AbstractAssert<OtherAssert, Person> {

        OtherAssert(Person actual) {
            super(actual, OtherAssert.class);
        }

        OtherAssert hasName(String name) {
            failWithMessage("other %s", name);
            return this;
        }

    }

    static class BaseAssert<S extends BaseAssert<S>> extends AbstractAssert<S, Person> {

        BaseAssert(Person actual, Class<?> self) {
            super(actual, self);
        }

        S hasBase() {
            failWithMessage("base");
            return myself;
        }

        S inLambda() {
            Runnable failing = () -> failWithMessage("lambda");
            failing.run();
            return myself;
        }

    }

    static class DerivedAssert extends BaseAssert<DerivedAssert> {

        DerivedAssert(Person actual) {
            super(actual, DerivedAssert.class);
        }

        DerivedAssert callsBase() {
            hasBase();
            return this;
        }

        DerivedAssert callsHelper() {
            Helper.check(actual);
            return this;
        }

    }

    static class Helper {

        static void check(Person person) {
            new PersonAssert(person).hasName("z");
        }

    }

    public static class PublicString extends AssertionError {

        public PublicString(String message) {
            super("prefixed " + message);
        }

    }

    public static class PublicStringCause extends AssertionError {

        public PublicStringCause(String message, Throwable cause) {
            super(message, cause);
        }

    }

    public static class PackageString extends AssertionError {

        PackageString(String message) {
            super(message);
        }

    }

    static class Seeing extends SoftAssertions {

        @Override
        public void collectAssertionError(AssertionError error) {
            trace("handed", error);
            super.collectAssertionError(error);
        }

    }

    @Test
    void aHard() {
        try {
            assertThat(1).isEqualTo(2);
        }
        catch (AssertionError error) {
            trace("hard isEqualTo", error);
        }
        try {
            new PersonAssert(new Person("ann")).hasName("bob");
        }
        catch (AssertionError error) {
            trace("hard failWithMessage", error);
        }
        try {
            new PersonAssert(new Person("ann")).viaHelper("bob");
        }
        catch (AssertionError error) {
            trace("hard failWithMessage in a helper", error);
        }
        try {
            new MainAssert("x").isY();
        }
        catch (AssertionError error) {
            trace("hard failWithMessage of main code", error);
        }
        try {
            new PersonAssert(null).nullChecked();
        }
        catch (AssertionError error) {
            trace("hard isNotNull in a check", error);
        }
        try {
            new PersonAssert(new Person("ann")).other("w");
        }
        catch (AssertionError error) {
            trace("hard failWithMessage of another assertion in a check", error);
        }
        try {
            Helper.check(new Person("ann"));
        }
        catch (AssertionError error) {
            trace("hard failWithMessage called by a helper", error);
        }
        try {
            new DerivedAssert(new Person("ann")).hasBase();
        }
        catch (AssertionError error) {
            trace("hard failWithMessage of a class above", error);
        }
        try {
            new DerivedAssert(new Person("ann")).callsBase();
        }
        catch (AssertionError error) {
            trace("hard failWithMessage of a class above called by the class", error);
        }
        try {
            new DerivedAssert(new Person("ann")).inLambda();
        }
        catch (AssertionError error) {
            trace("hard failWithMessage in a lambda", error);
        }
        try {
            new DerivedAssert(new Person("ann")).callsHelper();
        }
        catch (AssertionError error) {
            trace("hard failWithMessage of a check a helper of a check called", error);
        }
        try {
            org.junit.jupiter.api.Assertions.assertEquals(1, 2);
        }
        catch (AssertionError error) {
            trace("junit", error);
        }
    }

    @Test
    void bSoft() {
        Seeing softly = new Seeing();
        softly.proxy(PersonAssert.class, Person.class, new Person("ann")).hasName("bob");
        softly.proxy(PersonAssert.class, Person.class, new Person("ann")).viaHelper("bob");
        softly.proxy(PersonAssert.class, Person.class, new Person("ann")).thrown();
        softly.check(() -> org.junit.jupiter.api.Assertions.assertEquals(1, 2));
        for (Throwable each : softly.errorsCollected()) {
            System.out.println("collected [" + each.getMessage() + "]");
        }
    }

    @Test
    void cMultipleFailures() {
        AssertionError inner = new AssertionError("m");
        AssertJMultipleFailuresError made = new AssertJMultipleFailuresError(null,
                List.of(inner));
        System.out.println("made [" + made.getMessage() + "]");
        AssertionError lined = new AssertionError("n\nat TracesTest.cMultipleFailures(TracesTest.java:191)");
        System.out.println("lined [" + new AssertJMultipleFailuresError(null, List.of(lined)).getMessage() + "]");
        AssertionError other = new AssertionError("o\nat Other.y(Other.java:1)");
        System.out.println("other [" + new AssertJMultipleFailuresError(null, List.of(other)).getMessage() + "]");
        System.out.println("subclass [" + new AssertJMultipleFailuresError(null, List.of(new AssertionError("p") {
        })).getMessage() + "]");
        System.out.println("error [" + new AssertJMultipleFailuresError(null, List.of(new IllegalStateException("q")))
            .getMessage() + "]");
        SoftAssertions softly = new SoftAssertions();
        softly.collectAssertionError(new AssertionError("r\nat TracesTest.cMultipleFailures(TracesTest.java:200)"));
        softly.collectAssertionError(new AssertionError("s\n"));
        System.out.println("collected lined [" + softly.errorsCollected().get(0).getMessage() + "]");
        System.out.println("collected again [" + softly.errorsCollected().get(1).getMessage() + "]");
        try {
            softly.assertAll();
        }
        catch (AssertionError all) {
            System.out.println("all [" + all.getMessage() + "]");
        }
        softly = new SoftAssertions();
        softly.collectAssertionError(new PublicString("public"));
        softly.collectAssertionError(new PublicStringCause("public with a cause", null));
        softly.collectAssertionError(new PackageString("package"));
        for (Throwable each : softly.errorsCollected()) {
            System.out.println("class " + each.getClass().getName() + " [" + each.getMessage() + "]");
        }
        System.out.println("text [" + new AssertJMultipleFailuresError(null, List.of(new PublicString("a"),
                new PublicStringCause("b", null), new PackageString("c"), new RuntimeException("d"), new Error("e"), new Exception("f"))).getMessage() + "]");
        SoftAssertions also = new SoftAssertions();
        also.assertAlso(softly);
        System.out.println("also [" + also.errorsCollected().get(1).getMessage() + "]");
    }

}
