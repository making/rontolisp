// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package rontolisp.internal;

import java.util.Properties;

// System.getProperties(): the keys System.getProperty answers (Support.property) with
// their values, in a Properties made once, the same object at every call as a JDK's. A key
// a program sets in it is not one getProperty answers: getProperty answers its own keys
// alone, where a JDK's reads this object.
public final class SystemProperties {

    private static Properties made;

    private SystemProperties() {
    }

    public static Properties properties() {
        if (made == null) {
            Properties properties = new Properties();
            for (String key : new String[] { "line.separator", "file.separator", "path.separator", "file.encoding",
                    "native.encoding", "stdin.encoding", "stdout.encoding", "stderr.encoding" }) {
                properties.setProperty(key, Support.property(key));
            }
            made = properties;
        }
        return made;
    }
}
