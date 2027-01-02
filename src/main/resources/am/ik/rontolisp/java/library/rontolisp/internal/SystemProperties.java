// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package rontolisp.internal;

import java.util.Properties;

// System.getProperties(): the keys System.getProperty answers (Support.property) with
// their values, in a Properties made once, the same object at every call as a JDK's. In a
// program that sets or clears no system property, a key it sets in that object is not one
// getProperty answers: getProperty answers its own keys alone, where a JDK's reads this
// object. A program that calls System.setProperty or clearProperty reads every property
// from this object, as a JDK does.
@Cold
public final class SystemProperties {

    private static Properties made;

    private SystemProperties() {
    }

    public static synchronized Properties properties() {
        if (made == null) {
            Properties properties = new Properties();
            for (String key : new String[] { "line.separator", "file.separator", "path.separator", "file.encoding",
                    "native.encoding", "stdin.encoding", "stdout.encoding", "stderr.encoding", "java.version",
                    "java.specification.version" }) {
                properties.setProperty(key, Support.property(key));
            }
            made = properties;
        }
        return made;
    }

    private static void named(String key) {
        if (key == null) {
            throw new NullPointerException("key can't be null");
        }
        if (key.isEmpty()) {
            throw new IllegalArgumentException("key can't be empty");
        }
    }

    // System.setProperty: what the key held
    public static String set(String key, String value) {
        named(key);
        if (value == null) {
            throw new NullPointerException();
        }
        return (String) properties().setProperty(key, value);
    }

    // System.clearProperty: what the key held
    public static String clear(String key) {
        named(key);
        return (String) properties().remove(key);
    }

    // System.getProperty, in a program that sets a property
    public static String get(String key) {
        named(key);
        return properties().getProperty(key);
    }

    public static String getOr(String key, String otherwise) {
        String value = get(key);
        return value == null ? otherwise : value;
    }

    // Boolean.getBoolean, Integer.getInteger and Long.getLong, in a program that sets a
    // property: as Support's, over what was set
    public static boolean flag(String key) {
        return key != null && !key.isEmpty() && "true".equalsIgnoreCase(get(key));
    }

    public static Integer intProperty(String key, Integer otherwise) {
        String value = key == null || key.isEmpty() ? null : get(key);
        if (value != null) {
            try {
                return Integer.valueOf((int) Support.decode(value, Integer.MIN_VALUE, Integer.MAX_VALUE));
            }
            catch (NumberFormatException e) {
                // the default stands
            }
        }
        return otherwise;
    }

    public static Long longProperty(String key, Long otherwise) {
        String value = key == null || key.isEmpty() ? null : get(key);
        if (value != null) {
            try {
                return Long.valueOf(Support.decode(value, Long.MIN_VALUE, Long.MAX_VALUE));
            }
            catch (NumberFormatException e) {
                // the default stands
            }
        }
        return otherwise;
    }
}
