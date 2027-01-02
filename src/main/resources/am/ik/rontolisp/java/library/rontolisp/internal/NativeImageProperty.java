// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with a program that sets or
// clears the native image's property.
package rontolisp.internal;

// org.graalvm.nativeimage.imagecode in a program that sets or clears a system property:
// an image holds it from its start, as GraalVM's native-image does (probe ImageCode), and
// a program that sets or clears it reads what it gave from then on. The store is
// SystemProperties' object, so a key the program sets by a name it computes is there too.
@Cold
public final class NativeImageProperty {

    private static final String KEY = "org.graalvm.nativeimage.imagecode";

    private static boolean cleared;

    private NativeImageProperty() {
    }

    public static String get() {
        String value = (String) SystemProperties.properties().get(KEY);
        return value == null && !cleared ? "runtime" : value;
    }

    public static String getOr(String key, String otherwise) {
        String value = get();
        return value == null ? otherwise : value;
    }

    public static String set(String value) {
        if (value == null) {
            throw new NullPointerException();
        }
        String old = get();
        SystemProperties.set(KEY, value);
        cleared = false;
        return old;
    }

    public static String clear(String key) {
        String old = get();
        SystemProperties.clear(KEY);
        cleared = true;
        return old;
    }

}
