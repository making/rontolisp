// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

// System.getenv(): the host's variables as a map, read once -- a program changes nothing
// of its host's environment -- and the same map at every call. Unmodifiable, and a query
// of null is a NullPointerException, of another type than String a ClassCastException,
// as the API documentation of System.getenv() states. A host with no environment (a
// --no-wasi module) answers an empty one.
public final class Environment {

    private static Map<String, String> variables;

    private Environment() {
    }

    public static Map<String, String> variables() {
        if (variables == null) {
            Checked pairs = new Checked();
            for (String pair : environ0()) {
                int equals = pair.indexOf('=');
                pairs.put(pair.substring(0, equals), pair.substring(equals + 1));
            }
            variables = Collections.unmodifiableMap(pairs);
        }
        return variables;
    }

    // The host's variables, each NAME=value.
    private static native String[] environ0();

    // The pairs, whose queries take a name or a value alone.
    private static final class Checked extends HashMap<String, String> {

        @Override
        public String get(Object key) {
            return super.get(text(key));
        }

        @Override
        public boolean containsKey(Object key) {
            return super.containsKey(text(key));
        }

        @Override
        public boolean containsValue(Object value) {
            return super.containsValue(text(value));
        }

        private static String text(Object o) {
            if (o == null) {
                throw new NullPointerException("the environment has no null name or value");
            }
            return (String) o;
        }

    }

}
