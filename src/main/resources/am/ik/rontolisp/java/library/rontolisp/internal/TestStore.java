// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.extension.ExtensionContextException;
import org.junit.platform.commons.JUnitException;
import org.junit.platform.commons.PreconditionViolationException;

// What the extensions of a level of a run (TestLevel) keep, as an ExtensionContext.Store
// of JUnit Jupiter 6.1.3 answered it (measured): a value by its namespace and key, read
// from the levels above where a level has none, written and removed in the level's own.
// The values are closed when the level is over, the one put last first. The class
// implementing Store is generated from the interface the program's source path holds.
public final class TestStore {

    private record Key(Object namespace, Object key) {
    }

    // What a function given to getOrComputeIfAbsent threw: what reads the key after it
    // throws it again.
    private record Failed(Throwable thrown) {
    }

    private static final Object ABSENT = new Object();

    private final TestStore above;

    private final TestLevel.Views views;

    private final Map<Key, Object> values = new LinkedHashMap<>();

    TestStore(TestStore above, TestLevel.Views views) {
        this.above = above;
        this.views = views;
    }

    TestStore above() {
        return above;
    }

    private static Key key(Object namespace, Object key) {
        if (key == null) {
            throw new PreconditionViolationException("key must not be null");
        }
        return new Key(namespace, key);
    }

    private Object found(Key key) {
        for (TestStore each = this; each != null; each = each.above) {
            Object value = each.values.getOrDefault(key, ABSENT);
            if (value != ABSENT) {
                return value;
            }
        }
        return ABSENT;
    }

    private static Object value(Object found) {
        if (found instanceof Failed failed) {
            throw TestLevel.<RuntimeException>rethrown(failed.thrown());
        }
        return found == ABSENT ? null : found;
    }

    public Object get(Object namespace, Object key) {
        return value(found(key(namespace, key)));
    }

    // getOrComputeIfAbsent: a null that was put, or that the function answers, is a value.
    public Object getOrComputed(Object namespace, Object key, Function<Object, Object> creator) {
        Key own = key(namespace, key);
        Object found = found(own);
        if (found != ABSENT) {
            return value(found);
        }
        try {
            Object made = creator.apply(key);
            values.put(own, made);
            return made;
        }
        catch (Throwable thrown) {
            values.put(own, new Failed(thrown));
            throw thrown;
        }
    }

    // computeIfAbsent: a null that was put is none, and the function answers none.
    public Object computed(Object namespace, Object key, Function<Object, Object> creator) {
        Key own = key(namespace, key);
        Object found = value(found(own));
        if (found != null) {
            return found;
        }
        Object made = creator.apply(key);
        if (made == null) {
            throw new PreconditionViolationException("defaultCreator must not return null");
        }
        put(namespace, key, made);
        return made;
    }

    // A value put again is closed in the place of the later put.
    public void put(Object namespace, Object key, Object value) {
        Key own = key(namespace, key);
        values.remove(own);
        values.put(own, value);
    }

    public Object remove(Object namespace, Object key) {
        Key own = key(namespace, key);
        Object found = values.getOrDefault(own, ABSENT);
        values.remove(own);
        return value(found);
    }

    // A value as the type it is asked as: a primitive type's as its wrapper's.
    @SuppressWarnings("unchecked")
    public static <T> T typed(Object key, Object value, Class<T> type) {
        if (type == null) {
            throw new PreconditionViolationException("requiredType must not be null");
        }
        if (value != null && !TestLevel.boxed(type).isInstance(value)) {
            throw new ExtensionContextException("Object stored under key [" + key + "] is not of required type ["
                    + type.getName() + "], but was [" + value.getClass().getName() + "]: " + value);
        }
        return (T) value;
    }

    // Closes what is kept, the last first: what that threw as the level's failure, or
    // null.
    Throwable close() {
        List<Object> kept = new ArrayList<>(values.values());
        values.clear();
        Throwable closing = null;
        for (int i = kept.size() - 1; i >= 0; i--) {
            try {
                views.close(kept.get(i));
            }
            catch (Throwable caught) {
                closing = TestRun.then(closing, caught);
            }
        }
        return closing == null ? null : new JUnitException("Failed to close extension context", closing);
    }
}
