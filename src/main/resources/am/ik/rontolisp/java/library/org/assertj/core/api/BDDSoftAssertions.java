// Third-party: the names and signatures of this class are those of the class of the same
// name in AssertJ 3.27 (Apache-2.0), Copyright 2012-2025 the original author or authors.
// Changed: a part of the members, their bodies written for rontolisp's experimental Java
// subset. Notice: THIRD-PARTY-NOTICES.txt, "AssertJ".
package org.assertj.core.api;

import java.util.function.Consumer;

public class BDDSoftAssertions extends AbstractSoftAssertions implements BDDSoftAssertionsProvider {

    public BDDSoftAssertions() {
    }

    // Soft assertions made for a piece of code, their failures thrown together after it.
    public static void thenSoftly(Consumer<BDDSoftAssertions> softly) {
        BDDSoftAssertions assertions = new BDDSoftAssertions();
        softly.accept(assertions);
        assertions.assertAll();
    }
}
