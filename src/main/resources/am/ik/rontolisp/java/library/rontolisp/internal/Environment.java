// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

// System.getenv(): the host's variables as a map, read once -- a program changes nothing
// of its host's environment -- and the same map at every call: the view
// Collections.unmodifiableMap answers, as a JDK's is, of a class of java.util as a JDK's
// (a library looking for its own classes' annotations passes over java.*), over the
// variables, of which a query of null is a NullPointerException, of another type than
// String a ClassCastException, as the API documentation of System.getenv() states. A host
// with no environment (a --no-wasi module) answers an empty one.
@Cold
public final class Environment extends AbstractMap<String, String> {

    private static Map<String, String> variables;

    private final Map<String, String> pairs;

    private Environment(Map<String, String> pairs) {
        this.pairs = pairs;
    }

    public static synchronized Map<String, String> variables() {
        if (variables == null) {
            Map<String, String> pairs = new HashMap<>();
            for (String pair : environ0()) {
                int equals = pair.indexOf('=');
                pairs.put(pair.substring(0, equals), pair.substring(equals + 1));
            }
            variables = Collections.unmodifiableMap(new Environment(pairs));
        }
        return variables;
    }

    // The host's variables, each NAME=value.
    private static native String[] environ0();

    @Override
    public String get(Object key) {
        return this.pairs.get(text(key));
    }

    @Override
    public boolean containsKey(Object key) {
        return this.pairs.containsKey(text(key));
    }

    @Override
    public boolean containsValue(Object value) {
        return this.pairs.containsValue(text(value));
    }

    @Override
    public Set<Map.Entry<String, String>> entrySet() {
        return this.pairs.entrySet();
    }

    private static String text(Object o) {
        if (o == null) {
            throw new NullPointerException("the environment has no null name or value");
        }
        return (String) o;
    }

}
