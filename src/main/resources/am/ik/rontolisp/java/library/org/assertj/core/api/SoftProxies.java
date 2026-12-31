// Third-party: the names and signatures of this class are those of the class of the same
// name in AssertJ 3.27 (Apache-2.0), Copyright 2012-2026 the original author or authors.
// Changed: a part of the members, their bodies written for rontolisp's experimental Java
// subset. Notice: THIRD-PARTY-NOTICES.txt, "AssertJ".
package org.assertj.core.api;

import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import rontolisp.internal.SoftProxy;

// What makes an assertion of a program's own AssertJ soft: the class under each assertion
// class the program makes softly is written where the program is compiled
// (JavaSoftProxies), and an instance of it is made here, as AssertJ's own SoftProxies
// makes one by Byte Buddy. What the classes do is measured of AssertJ 3.27 under a JDK
// (.kb/java-frontend.md, "Soft assertions").
public class SoftProxies {

    private final AssertionErrorCollector assertionErrorCollector;

    public SoftProxies(AssertionErrorCollector assertionErrorCollector) {
        this.assertionErrorCollector = assertionErrorCollector;
    }

    // The class written for the soft assertions of an assertion class, or null for one
    // the program makes none of.
    private static native Class<?> class0(Class<?> assertClass);

    private Object made(Class<?> assertClass, Class<?>[] parameterTypes, Object[] arguments) {
        try {
            Class<?> proxyClass = class0(assertClass);
            if (proxyClass == null) {
                throw new IllegalStateException("no soft assertion class is written for " + assertClass);
            }
            Object proxied = proxyClass.getConstructor(parameterTypes).newInstance(arguments);
            ((SoftProxy.Made) proxied).$softSetup(this.assertionErrorCollector,
                    new ProxifyMethodChangingTheObjectUnderTest(this));
            return proxied;
        }
        catch (ReflectiveOperationException refused) {
            throw new RuntimeException(refused);
        }
    }

    @SuppressWarnings("unchecked")
    <SELF extends Assert<? extends SELF, ? extends ACTUAL>, ACTUAL> SELF createSoftAssertionProxy(Class<SELF> assertClass,
            Class<ACTUAL> actualClass, ACTUAL actual) {
        return (SELF) made(assertClass, new Class<?>[] { actualClass }, new Object[] { actual });
    }

    @SuppressWarnings("unchecked")
    FileSizeAssert<?> createFileSizeAssertProxy(FileSizeAssert<?> fileSizeAssert) {
        return (FileSizeAssert<?>) made(FileSizeAssert.class, new Class<?>[] { AbstractFileAssert.class },
                new Object[] { fileSizeAssert.returnToFile() });
    }

    @SuppressWarnings("unchecked")
    BigDecimalScaleAssert<?> createBigDecimalScaleAssertProxy(BigDecimalScaleAssert<?> bigDecimalScaleAssert) {
        return (BigDecimalScaleAssert<?>) made(BigDecimalScaleAssert.class,
                new Class<?>[] { AbstractBigDecimalAssert.class },
                new Object[] { bigDecimalScaleAssert.returnToBigDecimal() });
    }

    @SuppressWarnings("unchecked")
    IterableSizeAssert<?> createIterableSizeAssertProxy(IterableSizeAssert<?> iterableSizeAssert) {
        return (IterableSizeAssert<?>) made(IterableSizeAssert.class,
                new Class<?>[] { AbstractIterableAssert.class, Integer.class },
                new Object[] { iterableSizeAssert.returnToIterable(), iterableSizeAssert.actual });
    }

    @SuppressWarnings("unchecked")
    MapSizeAssert<?, ?> createMapSizeAssertProxy(MapSizeAssert<?, ?> mapSizeAssert) {
        return (MapSizeAssert<?, ?>) made(MapSizeAssert.class,
                new Class<?>[] { AbstractMapAssert.class, Integer.class },
                new Object[] { mapSizeAssert.returnToMap(), mapSizeAssert.actual });
    }

    @SuppressWarnings("unchecked")
    RecursiveComparisonAssert<?> createRecursiveComparisonAssertProxy(
            RecursiveComparisonAssert<?> recursiveComparisonAssert) {
        return (RecursiveComparisonAssert<?>) made(RecursiveComparisonAssert.class,
                new Class<?>[] { Object.class, RecursiveComparisonConfiguration.class },
                new Object[] { recursiveComparisonAssert.actual,
                        recursiveComparisonAssert.getRecursiveComparisonConfiguration() });
    }

}
