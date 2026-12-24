// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang;

import java.util.stream.IntStream;
import rontolisp.internal.Flows;

public interface CharSequence {

    int length();

    char charAt(int index);

    CharSequence subSequence(int start, int end);

    default boolean isEmpty() {
        return length() == 0;
    }

    default IntStream chars() {
        return Flows.chars(toString());
    }

    default IntStream codePoints() {
        return Flows.codePoints(toString());
    }

    // Two sequences of one class that orders itself are compared by it; any other two by
    // their characters, as two texts are.
    static int compare(CharSequence cs1, CharSequence cs2) {
        if (cs1 == null || cs2 == null) {
            throw new NullPointerException();
        }
        if (cs1 == cs2) {
            return 0;
        }
        if ((cs1 instanceof String || cs1 instanceof StringBuilder)
                && (cs2 instanceof String || cs2 instanceof StringBuilder)) {
            return cs1.toString().compareTo(cs2.toString());
        }
        if (cs1 instanceof Comparable && cs1.getClass() == cs2.getClass()) {
            return ((Comparable<Object>) cs1).compareTo(cs2);
        }
        int first = cs1.length();
        int second = cs2.length();
        for (int i = 0, both = Math.min(first, second); i < both; i++) {
            char a = cs1.charAt(i);
            char b = cs2.charAt(i);
            if (a != b) {
                return a - b;
            }
        }
        return first - second;
    }
}
