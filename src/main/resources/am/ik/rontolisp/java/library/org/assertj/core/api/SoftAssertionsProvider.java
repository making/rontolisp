// Third-party: the names and signatures of this class are those of the class of the same
// name in AssertJ 3.27 (Apache-2.0), Copyright 2012-2025 the original author or authors.
// Changed: a part of the members, their bodies written for rontolisp's experimental Java
// subset. Notice: THIRD-PARTY-NOTICES.txt, "AssertJ".
package org.assertj.core.api;

import java.util.function.Consumer;

// What makes soft assertions: assertions whose failures it collects, thrown together
// when asked.
public interface SoftAssertionsProvider extends AssertionErrorCollector {

    // A piece of code that may throw an exception.
    interface ThrowingRunnable {

        void run() throws Exception;
    }

    <SELF extends AbstractAssert<? extends SELF, ? extends ACTUAL>, ACTUAL> SELF proxy(Class<SELF> assertClass,
            Class<ACTUAL> actualClass, ACTUAL actual);

    void assertAll();

    default void assertAlso(AssertionErrorCollector collector) {
        for (AssertionError error : collector.assertionErrorsCollected()) {
            collectAssertionError(error);
        }
    }

    default void check(ThrowingRunnable assertion) {
        try {
            assertion.run();
            succeeded();
        }
        catch (AssertionError error) {
            collectAssertionError(error);
        }
        catch (RuntimeException thrown) {
            throw thrown;
        }
        catch (Exception thrown) {
            throw new RuntimeException(thrown);
        }
    }

    // Soft assertions of a class made by its constructor of no parameter, their failures
    // thrown together after the code. The library's own classes are made by name: the
    // program holds no constructors of a library's class to reflect on.
    @SuppressWarnings("unchecked")
    static <S extends SoftAssertionsProvider> void assertSoftly(Class<S> providerClass, Consumer<S> softly) {
        S assertions;
        if (providerClass == SoftAssertions.class) {
            assertions = (S) new SoftAssertions();
        }
        else if (providerClass == AutoCloseableSoftAssertions.class) {
            assertions = (S) new AutoCloseableSoftAssertions();
        }
        else if (providerClass == BDDSoftAssertions.class) {
            assertions = (S) new BDDSoftAssertions();
        }
        else if (providerClass == AutoCloseableBDDSoftAssertions.class) {
            assertions = (S) new AutoCloseableBDDSoftAssertions();
        }
        else {
            try {
                assertions = providerClass.getDeclaredConstructor().newInstance();
            }
            catch (ReflectiveOperationException refused) {
                throw new RuntimeException(refused);
            }
        }
        softly.accept(assertions);
        assertions.assertAll();
    }
}
