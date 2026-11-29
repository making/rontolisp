// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

// System.getenv(): the host's variables as a map, read once -- a program changes nothing
// of its host's environment -- and the same map at every call. Unmodifiable, every change
// refused whether or not it would change anything, and a query of null is a
// NullPointerException, of another type than String a ClassCastException, as the API
// documentation of System.getenv() states. A host with no environment (a --no-wasi
// module) answers an empty one.
public final class Environment extends AbstractMap<String, String> {

    private static Environment variables;

    private final Map<String, String> pairs;

    private Environment(Map<String, String> pairs) {
        this.pairs = Collections.unmodifiableMap(pairs);
    }

    public static Map<String, String> variables() {
        if (variables == null) {
            Map<String, String> pairs = new HashMap<>();
            for (String pair : environ0()) {
                int equals = pair.indexOf('=');
                pairs.put(pair.substring(0, equals), pair.substring(equals + 1));
            }
            variables = new Environment(pairs);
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

    @Override
    public String put(String key, String value) {
        throw refused();
    }

    @Override
    public String remove(Object key) {
        throw refused();
    }

    @Override
    public void putAll(Map<? extends String, ? extends String> m) {
        throw refused();
    }

    @Override
    public void clear() {
        throw refused();
    }

    @Override
    public String putIfAbsent(String key, String value) {
        throw refused();
    }

    @Override
    public boolean remove(Object key, Object value) {
        throw refused();
    }

    @Override
    public boolean replace(String key, String oldValue, String newValue) {
        throw refused();
    }

    @Override
    public String replace(String key, String value) {
        throw refused();
    }

    @Override
    public void replaceAll(BiFunction<? super String, ? super String, ? extends String> function) {
        throw refused();
    }

    @Override
    public String computeIfAbsent(String key, Function<? super String, ? extends String> function) {
        throw refused();
    }

    @Override
    public String computeIfPresent(String key,
            BiFunction<? super String, ? super String, ? extends String> function) {
        throw refused();
    }

    @Override
    public String compute(String key, BiFunction<? super String, ? super String, ? extends String> function) {
        throw refused();
    }

    @Override
    public String merge(String key, String value,
            BiFunction<? super String, ? super String, ? extends String> function) {
        throw refused();
    }

    private static UnsupportedOperationException refused() {
        return new UnsupportedOperationException("the environment is not changed");
    }

    private static String text(Object o) {
        if (o == null) {
            throw new NullPointerException("the environment has no null name or value");
        }
        return (String) o;
    }

}
