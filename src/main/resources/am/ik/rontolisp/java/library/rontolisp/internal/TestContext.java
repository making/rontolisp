// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.TestInstance;

// What an ExtensionContext answers of a run of tests, as JUnit Jupiter 6.0.3 answers it
// to an ArgumentsProvider and a TempDirFactory (measured): the engine, a class inside
// the classes around it, a test or a test template, and a run of a template, each
// inside the one above it. The class implementing ExtensionContext is generated from
// the interface the program's source path holds, its methods answered by these.
public final class TestContext {

    private final TestContext parent;

    private final String uniqueId;

    private final String displayName;

    private final String[] tags;

    // the class of a class's context and of those below it; null for the engine's
    private final Class<?> testClass;

    // whether the class is of @TestInstance(PER_CLASS)
    private final boolean perClass;

    // the method of a test's or a template's context and of those below it, else null
    private final Class<?> declaring;

    private final String methodName;

    private final Class<?>[] parameterTypes;

    private final Object instance;

    // whether this is a class's context
    private final boolean isClass;

    private TestContext(TestContext parent, String segment, String displayName, String[] tags, Class<?> testClass,
            boolean perClass, Class<?> declaring, String methodName, Class<?>[] parameterTypes, Object instance,
            boolean isClass) {
        this.parent = parent;
        this.uniqueId = (parent == null ? "" : parent.uniqueId + "/") + "[" + segment + "]";
        this.displayName = displayName;
        this.tags = tags;
        this.testClass = testClass;
        this.perClass = perClass;
        this.declaring = declaring;
        this.methodName = methodName;
        this.parameterTypes = parameterTypes;
        this.instance = instance;
        this.isClass = isClass;
    }

    // The engine's, above every class.
    public static TestContext engine() {
        return new TestContext(null, "engine:junit-jupiter", "JUnit Jupiter", new String[0], null, false, null, null,
                null, null, false);
    }

    // A class's, inside the engine's or its enclosing class's: its tags those of the
    // class, the classes above it and around it; instance the one its tests share, or
    // null.
    public TestContext klass(Class<?> type, String displayName, String[] tags, boolean perClass, Object instance) {
        String segment = this.testClass == null ? "class:" + type.getName() : "nested-class:" + type.getSimpleName();
        return new TestContext(this, segment, displayName, tags, type, perClass, null, null, null, instance, true);
    }

    // A test's or a template's, inside its class's: kind "method", "test-template" or
    // "test-factory"; tags the method's, then its class's; instance the test's, or null
    // where it is not made yet.
    public TestContext method(String kind, Class<?> declaring, String name, Class<?>[] parameterTypes,
            String displayName, String[] tags, Object instance) {
        StringBuilder segment = new StringBuilder(kind).append(':').append(name).append('(');
        for (int i = 0; i < parameterTypes.length; i++) {
            // the name of an array's class written as a unique ID writes it (measured)
            segment.append(i == 0 ? "" : ", ").append(parameterTypes[i].getName().replace("[", "%5B"));
        }
        return new TestContext(this, segment.append(')').toString(), displayName, tags, this.testClass, this.perClass,
                declaring, name, parameterTypes, instance, false);
    }

    // A run of a template, the index-th, inside the template's.
    public TestContext invocation(int index, String displayName, Object instance) {
        return new TestContext(this, "test-template-invocation:#" + index, displayName, this.tags, this.testClass,
                this.perClass, this.declaring, this.methodName, this.parameterTypes, instance, false);
    }

    public TestContext parent() {
        return this.parent;
    }

    public TestContext root() {
        TestContext root = this;
        while (root.parent != null) {
            root = root.parent;
        }
        return root;
    }

    public String uniqueId() {
        return this.uniqueId;
    }

    public String displayName() {
        return this.displayName;
    }

    public Set<String> tags() {
        return TestInformation.valid(this.tags);
    }

    public Optional<AnnotatedElement> element() {
        if (this.declaring != null) {
            return Optional.of(method());
        }
        return Optional.ofNullable(this.testClass);
    }

    public Optional<Class<?>> testClass() {
        return Optional.ofNullable(this.testClass);
    }

    // The classes around the context's class, the outermost first.
    public List<Class<?>> enclosing() {
        List<Class<?>> around = new ArrayList<>();
        TestContext own = this;
        while (own != null && !own.isClass) {
            own = own.parent;
        }
        for (TestContext each = own == null ? null : own.parent; each != null && each.isClass; each = each.parent) {
            around.add(0, each.testClass);
        }
        return Collections.unmodifiableList(around);
    }

    public Optional<TestInstance.Lifecycle> lifecycle() {
        if (this.testClass == null) {
            return Optional.empty();
        }
        return Optional.of(this.perClass ? TestInstance.Lifecycle.PER_CLASS : TestInstance.Lifecycle.PER_METHOD);
    }

    public Optional<Object> instance() {
        return Optional.ofNullable(this.instance);
    }

    public Optional<Method> testMethod() {
        return this.declaring == null ? Optional.empty() : Optional.of(method());
    }

    private Method method() {
        return method(this.declaring, this.methodName, this.parameterTypes);
    }

    // The TestInfo of the context's test, or of its class.
    TestInfo information() {
        return new TestInformation(this.displayName, this.tags, this.testClass, this.declaring, this.methodName,
                this.parameterTypes);
    }

    // A method of a class, which the run knows it declares.
    public static Method method(Class<?> declaring, String name, Class<?>[] parameterTypes) {
        try {
            return declaring.getDeclaredMethod(name, parameterTypes);
        }
        catch (NoSuchMethodException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // What a method of the context answers that the run has no answer for.
    public static UnsupportedOperationException unsupported(String method) {
        return new UnsupportedOperationException(
                method + " is not supported by a run of tests of the experimental Java subset yet");
    }
}
