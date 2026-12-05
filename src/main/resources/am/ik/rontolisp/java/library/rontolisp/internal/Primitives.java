// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package rontolisp.internal;

// The class objects of the primitive types that the boxes' TYPE fields answer
// (JavaIntrinsics.meets): a field is read through its method, so a program holds the
// class object of a primitive type only where it reads one.
public final class Primitives {

    private Primitives() {
    }

    static Class<Boolean> ofBoolean() {
        return boolean.class;
    }

    static Class<Character> ofChar() {
        return char.class;
    }

    static Class<Byte> ofByte() {
        return byte.class;
    }

    static Class<Short> ofShort() {
        return short.class;
    }

    static Class<Integer> ofInt() {
        return int.class;
    }

    static Class<Long> ofLong() {
        return long.class;
    }

    static Class<Float> ofFloat() {
        return float.class;
    }

    static Class<Double> ofDouble() {
        return double.class;
    }
}
