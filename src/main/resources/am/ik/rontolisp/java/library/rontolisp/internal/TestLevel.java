// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutableInvoker;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.LifecycleMethodExecutionExceptionHandler;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import org.junit.jupiter.api.extension.TestInstanceFactoryContext;
import org.junit.jupiter.api.extension.TestInstancePostProcessor;
import org.junit.jupiter.api.extension.TestInstancePreConstructCallback;
import org.junit.jupiter.api.extension.TestInstancePreDestroyCallback;
import org.junit.jupiter.api.extension.TestInstances;
import org.junit.jupiter.api.extension.TestWatcher;
import org.junit.platform.commons.JUnitException;
import org.opentest4j.TestAbortedException;

// A level of a run of tests whose extensions run: the run itself, a class inside it or
// inside the class around it, a test or the template of a parameterized or repeated one,
// a run of a template. It has the extensions registered on it after those of the level
// above, its context, what they keep in it (TestStore), and what was thrown in it. The
// generated code of a class calls what is here between the class's own methods; what
// runs in which order, what still runs after something threw, and the words of what is
// thrown are as JUnit Jupiter 6.1.3 answered them, run under a JDK
// (.kb/java-frontend.md, "Extensions of the program's").
public final class TestLevel {

    // What the generated code answers of the interfaces of JUnit's that differ between
    // its versions, implemented as the program's source path holds them.
    public interface Views {

        ExtensionContext context(TestLevel level);

        ParameterContext parameter(Parameter parameter, int index, Object target);

        // Whether an extension is told the context of the test, not of its class, while
        // an instance is made.
        boolean instantiates(Extension extension, ExtensionContext root);

        // Closes a value a store keeps, where the version of JUnit's closes one.
        void close(Object value) throws Throwable;
    }

    // Thrown where a test does not run: its instance is made before a condition is asked.
    private static final class Disabled extends TestAbortedException {

        Disabled(String reason) {
            super(reason);
        }
    }

    // How far a level came: what runs after the tests runs where what is before it ran.
    private static final int BEFORE = 1;

    private static final int PREPARED = 2;

    private static final int EXECUTING = 3;

    // The level of the run, made with the first class that has extensions.
    private static TestLevel engine;

    private final TestLevel above;

    // the class's this is of, or this; null for the run's
    private final TestLevel ofClass;

    private final Views views;

    private final TestContext context;

    private final ExtensionContext view;

    private final TestStore store;

    private final List<Extension> registered;

    // whether this is a test the watchers are told of: none of a @TestFactory
    private final boolean watched;

    private int stage;

    private boolean constructed;

    private Object[] instances = new Object[0];

    // what was thrown first, which what was thrown later is suppressed in
    private Throwable thrown;

    private TestLevel(TestLevel above, Views views, TestContext context, boolean isClass, boolean watched) {
        this.above = above;
        this.ofClass = isClass || above == null ? this : above.ofClass;
        this.views = views;
        this.context = context;
        this.watched = watched;
        this.registered = new ArrayList<>(above == null ? List.of() : above.registered);
        this.store = new TestStore(above == null ? new TestStore(new TestStore(null, views), views) : above.store,
                views);
        this.view = views.context(this);
    }

    public static TestLevel engine(Views views) {
        if (engine == null) {
            engine = new TestLevel(null, views, TestContext.engine(), false, false);
        }
        return engine;
    }

    // Ends the run: closes what its extensions keep for all of it.
    public static void over() {
        if (engine != null) {
            for (TestStore each = engine.store; each != null; each = each.above()) {
                Throwable closing = each.close();
                if (closing != null) {
                    throw TestLevel.<RuntimeException>rethrown(closing);
                }
            }
        }
    }

    // A class, inside the run or the class around it.
    public TestLevel klass(Class<?> type, String displayName, String[] tags, boolean perClass) {
        return new TestLevel(this, views, context.klass(type, displayName, tags, perClass, null), true, false);
    }

    // A test or a template of a class: kind "method", "test-template" or "test-factory".
    // Its instances are those the class's tests share until it has its own.
    public TestLevel method(String kind, Class<?> declaring, String name, Class<?>[] parameterTypes,
            String displayName, String[] tags) {
        TestLevel level = new TestLevel(this, views,
                context.method(kind, declaring, name, parameterTypes, displayName, tags, null), false,
                !kind.equals("test-factory"));
        level.instances = instances;
        return level;
    }

    // A run of a template, the index-th.
    public TestLevel invocation(int index, String displayName) {
        TestLevel level = new TestLevel(this, views, context.invocation(index, displayName, null), false, true);
        level.instances = instances;
        return level;
    }

    // The level of the class this is of, and of a class around it: around how many.
    public TestLevel of(int around) {
        TestLevel level = ofClass;
        for (int i = 0; i < around; i++) {
            level = level.above;
        }
        return level;
    }

    public ExtensionContext view() {
        return view;
    }

    public Optional<ExtensionContext> parent() {
        return above == null ? Optional.empty() : Optional.of(above.view);
    }

    public ExtensionContext root() {
        TestLevel root = this;
        while (root.above != null) {
            root = root.above;
        }
        return root.view;
    }

    public TestContext context() {
        return context;
    }

    public TestStore store() {
        return store;
    }

    // The store of an ExtensionContext.StoreScope: of the context, of the run, or of what
    // launches it.
    public TestStore store(String scope) {
        TestStore outermost = store;
        TestStore run = store;
        while (outermost.above() != null) {
            run = outermost;
            outermost = outermost.above();
        }
        return scope.equals("EXTENSION_CONTEXT") ? store : scope.equals("EXECUTION_REQUEST") ? run : outermost;
    }

    // What was thrown in the level: nothing where a condition kept it from running, or
    // could not say.
    public Optional<Throwable> exception() {
        return Optional.ofNullable(thrown instanceof Disabled || thrown instanceof Undecided ? null : thrown);
    }

    public Optional<Object> instance() {
        return instances.length == 0 ? Optional.empty() : Optional.of(instances[instances.length - 1]);
    }

    public Optional<TestInstances> instances() {
        return instances.length == 0 ? Optional.empty() : Optional.of(new Nest(instances));
    }

    // The instances of a test, those of the classes around its class first.
    private static final class Nest implements TestInstances {

        private final List<Object> all;

        Nest(Object[] instances) {
            this.all = List.of(instances);
        }

        @Override
        public Object getInnermostInstance() {
            return all.get(all.size() - 1);
        }

        @Override
        public List<Object> getEnclosingInstances() {
            return all.subList(0, all.size() - 1);
        }

        @Override
        public List<Object> getAllInstances() {
            return all;
        }

        // the innermost first
        @Override
        public <T> Optional<T> findInstance(Class<T> requiredType) {
            for (int i = all.size() - 1; i >= 0; i--) {
                if (requiredType.isInstance(all.get(i))) {
                    return Optional.of(requiredType.cast(all.get(i)));
                }
            }
            return Optional.empty();
        }
    }

    // ---- what is registered, and whether it runs

    // Registers an extension a declaration names, unless one of its type is.
    public void extend(Class<?> type, Supplier<Extension> made) {
        for (Extension each : registered) {
            if (each.getClass() == type) {
                return;
            }
        }
        registered.add(made.get());
    }

    // The reason for which the level does not run, or null: its @Disabled goes before the
    // conditions registered.
    private String reason(String disabled) {
        if (disabled != null) {
            return disabled;
        }
        for (Extension each : registered) {
            if (each instanceof ExecutionCondition condition) {
                ConditionEvaluationResult result;
                try {
                    result = condition.evaluateExecutionCondition(view);
                }
                catch (Exception ex) {
                    throw new Undecided("Failed to evaluate condition [" + each.getClass().getName() + "]"
                            + message(ex), ex);
                }
                if (result.isDisabled()) {
                    return result.getReason().orElse("<unknown>");
                }
            }
        }
        return null;
    }

    private static String message(Throwable thrown) {
        return thrown.getMessage() == null || thrown.getMessage().isBlank() ? "" : ": " + thrown.getMessage();
    }

    // The exception of a condition that cannot say, named as the one of JUnit's engine,
    // which a program's source path need not hold.
    private static final class Undecided extends JUnitException {

        Undecided(String message, Throwable cause) {
            super(message, cause);
        }

        @Override
        public String toString() {
            return "org.junit.jupiter.engine.execution.ConditionEvaluationException: " + getMessage();
        }
    }

    // Starts a class: registers what it names and asks whether it runs, which a class
    // that is disabled does not say it does not until it is said to run.
    public boolean begins(TestRun run, String name, boolean own, int tests, String disabled, TestRun.Body registering) {
        String reason = null;
        Throwable wrong = null;
        try {
            if (registering != null) {
                registering.run();
            }
            reason = reason(disabled);
        }
        catch (Throwable caught) {
            wrong = caught;
        }
        run.started(name, own || reason != null);
        if (wrong != null) {
            run.broken(null, null, wrong);
            return false;
        }
        if (reason != null) {
            run.skipped(tests);
            return false;
        }
        return true;
    }

    // Starts a template: the same, a disabled one being one test that is skipped.
    public boolean begins(TestRun run, String name, String displayName, String disabled, TestRun.Body registering) {
        try {
            if (registering != null) {
                registering.run();
            }
            String reason = reason(disabled);
            if (reason == null) {
                return true;
            }
            thrown = new Disabled(reason);
            watch();
            run.skipped(1);
        }
        catch (Throwable caught) {
            run.broken(name, displayName, caught);
        }
        return false;
    }

    // Ends a template: what its extensions keep for all its runs is closed.
    public void ended(TestRun run, String name, String displayName) {
        Throwable closing = store.close();
        if (closing != null) {
            run.broken(name, displayName, closing);
        }
    }

    // Asks whether a test runs, once its instance is made: throws where it does not.
    // disabled: the reason a part of the run has for it, or null.
    public void enabled(String disabled) {
        String reason = reason(disabled);
        if (reason != null) {
            throw new Disabled(reason);
        }
    }

    // ---- the instance

    private static final class Making implements TestInstanceFactoryContext {

        private final Class<?> testClass;

        private final Object outer;

        Making(Class<?> testClass, Object outer) {
            this.testClass = testClass;
            this.outer = outer;
        }

        @Override
        public Class<?> getTestClass() {
            return testClass;
        }

        @Override
        public Optional<Object> getOuterInstance() {
            return Optional.ofNullable(outer);
        }
    }

    // The context an extension of a class's level is told while an instance of the class
    // is made for this level.
    private ExtensionContext making(TestLevel of, Extension extension) {
        return views.instantiates(extension, root()) ? view : of.view;
    }

    // Before an instance of a class is made: of its level, outer the instance it is made
    // in or null.
    public void constructing(TestLevel of, Class<?> type, Object outer) throws Exception {
        for (Extension each : of.registered(this)) {
            if (each instanceof TestInstancePreConstructCallback callback) {
                callback.preConstructTestInstance(new Making(type, outer), making(of, each));
            }
        }
    }

    // Once it is made.
    public void constructed(TestLevel of, Object instance) throws Exception {
        constructed = true;
        for (Extension each : of.registered(this)) {
            if (each instanceof TestInstancePostProcessor processor) {
                processor.postProcessTestInstance(instance, making(of, each));
            }
        }
    }

    // The extensions of a class as an instance is made for a level: with the test's own
    // for an instance of the test's class.
    private List<Extension> registered(TestLevel making) {
        return making.ofClass == this ? making.registered : registered;
    }

    // The instances of a test are made, or shared by the tests of their classes.
    public void made(Object... instances) {
        this.instances = instances;
    }

    // The instance of a class around the one whose tests share theirs, or that one: the
    // outermost is 0.
    public Object shared(int index) {
        return instances[index];
    }

    // Before an instance goes: also where a test is disabled, not where it is shared.
    public void destroy() {
        if (constructed) {
            for (int i = registered.size() - 1; i >= 0; i--) {
                if (registered.get(i) instanceof TestInstancePreDestroyCallback callback) {
                    attempt(() -> callback.preDestroyTestInstance(view));
                }
            }
        }
    }

    // ---- what runs around

    // Runs a class: what is before all its tests, the tests, and what is after them
    // whatever was thrown.
    public void run(TestRun run, int tests, TestRun.Body before, Runnable each, TestRun.Body after) {
        attempt(before);
        boolean ran = thrown == null;
        if (ran) {
            each.run();
        }
        attempt(after);
        if (thrown != null) {
            Throwable first = thrown;
            run.around(() -> {
                throw first;
            }, ran ? 0 : tests);
        }
    }

    // Keeps what a part of the level threw: the first, the later ones suppressed.
    public void thrown(Throwable caught) {
        thrown = thrown instanceof Disabled ? caught : TestRun.then(thrown, caught);
    }

    public void attempt(TestRun.Body body) {
        try {
            body.run();
        }
        catch (Throwable caught) {
            thrown(caught);
        }
    }

    // What runs before all the tests of a class starts.
    public void begin() {
        stage = BEFORE;
    }

    public void beforeAll() throws Exception {
        for (Extension each : registered) {
            if (each instanceof BeforeAllCallback callback) {
                callback.beforeAll(view);
            }
        }
        stage = PREPARED;
    }

    public void beforeEach() throws Exception {
        for (Extension each : registered) {
            if (each instanceof BeforeEachCallback callback) {
                callback.beforeEach(view);
            }
        }
        stage = PREPARED;
    }

    // Whether the callbacks before all or before each ran: then the methods of the class
    // that run after them run.
    public boolean prepared() {
        return stage >= PREPARED;
    }

    public void beforeExecution() throws Exception {
        stage = EXECUTING;
        for (Extension each : registered) {
            if (each instanceof BeforeTestExecutionCallback callback) {
                callback.beforeTestExecution(view);
            }
        }
    }

    // Hands what a test threw to the extensions, the last first: what one throws goes to
    // the one before it, and nothing where one returns.
    public void handled(Throwable caught) throws Throwable {
        Throwable left = caught;
        for (int i = registered.size() - 1; i >= 0; i--) {
            if (registered.get(i) instanceof TestExecutionExceptionHandler handler) {
                try {
                    handler.handleTestExecutionException(view, left);
                    return;
                }
                catch (Throwable next) {
                    left = next;
                }
            }
        }
        throw left;
    }

    // The same for what a method of the class around its tests threw: of, the simple name
    // of its annotation.
    public void handled(String of, Throwable caught) throws Throwable {
        Throwable left = caught;
        for (int i = registered.size() - 1; i >= 0; i--) {
            if (registered.get(i) instanceof LifecycleMethodExecutionExceptionHandler handler) {
                try {
                    switch (of) {
                        case "BeforeAll" -> handler.handleBeforeAllMethodExecutionException(view, left);
                        case "BeforeEach" -> handler.handleBeforeEachMethodExecutionException(view, left);
                        case "AfterEach" -> handler.handleAfterEachMethodExecutionException(view, left);
                        default -> handler.handleAfterAllMethodExecutionException(view, left);
                    }
                    return;
                }
                catch (Throwable next) {
                    left = next;
                }
            }
        }
        throw left;
    }

    // Whether the test ran and nothing was thrown in it.
    public boolean passed() {
        return stage == EXECUTING && thrown == null;
    }

    public void afterExecution() {
        if (stage == EXECUTING) {
            for (int i = registered.size() - 1; i >= 0; i--) {
                if (registered.get(i) instanceof AfterTestExecutionCallback callback) {
                    attempt(() -> callback.afterTestExecution(view));
                }
            }
        }
    }

    public void afterEach() {
        if (stage >= BEFORE) {
            for (int i = registered.size() - 1; i >= 0; i--) {
                if (registered.get(i) instanceof AfterEachCallback callback) {
                    attempt(() -> callback.afterEach(view));
                }
            }
        }
    }

    public void afterAll() {
        if (stage >= BEFORE) {
            for (int i = registered.size() - 1; i >= 0; i--) {
                if (registered.get(i) instanceof AfterAllCallback callback) {
                    attempt(() -> callback.afterAll(view));
                }
            }
        }
    }

    // Closes what the extensions keep in the level.
    public void close() {
        Throwable closing = store.close();
        if (closing != null) {
            thrown(closing);
        }
    }

    // Ends a test: tells the watchers, and throws what was thrown.
    public void finish(TestRun run) throws Throwable {
        watch();
        if (thrown instanceof Disabled) {
            // a disabled factory made no test to count
            if (watched) {
                run.disabling();
            }
            else {
                run.skipped(1);
            }
        }
        if (thrown != null) {
            throw thrown;
        }
    }

    // In the order registered where the test is disabled, else the last first.
    private void watch() {
        if (!watched) {
            return;
        }
        boolean disabled = thrown instanceof Disabled;
        for (int i = 0; i < registered.size(); i++) {
            Extension each = registered.get(disabled ? i : registered.size() - 1 - i);
            if (each instanceof TestWatcher watcher) {
                try {
                    if (disabled) {
                        watcher.testDisabled(view, Optional.of(thrown.getMessage()));
                    }
                    else if (thrown == null) {
                        watcher.testSuccessful(view);
                    }
                    else if (thrown instanceof TestAbortedException) {
                        watcher.testAborted(view, thrown);
                    }
                    else {
                        watcher.testFailed(view, thrown);
                    }
                }
                catch (Throwable caught) {
                    warn("Failed to invoke TestWatcher [" + each.getClass().getName() + "] for "
                            + context.displayName() + ": " + caught);
                }
            }
        }
    }

    // ---- what a parameter is given

    public static Parameter parameter(Class<?> declaring, String name, Class<?>[] parameterTypes, int index) {
        return TestContext.method(declaring, name, parameterTypes).getParameters()[index];
    }

    // A parameter of a constructor: of an inner class's, whose first is the instance it is
    // made in, by its place after that one.
    public static Parameter parameter(Class<?> declaring, Class<?>[] parameterTypes, int index) {
        try {
            return declaring.getDeclaredConstructor(parameterTypes).getParameters()[index];
        }
        catch (NoSuchMethodException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // What JUnit gives a parameter of a method that no part of the run gives.
    public Object argument(Parameter parameter, int index, Object target) {
        return resolved(this, parameter, index, target, false, null, null, false);
    }

    // The same of a constructor of a class, of whose level the extensions are asked.
    public Object argument(TestLevel of, Parameter parameter, int index) {
        return resolved(of, parameter, index, null, true, null, null, false);
    }

    // What a part of the run gives a parameter, which an extension may claim too. of: the
    // level of the constructor's class, or null for a method; resolver: the name of what
    // gives it in JUnit; last: whether the extensions are asked before it.
    public <T> T given(TestLevel of, Parameter parameter, int index, Object target, String resolver, boolean last,
            T given) {
        resolved(of == null ? this : of, parameter, index, target, of != null, resolver, given, last);
        return given;
    }

    private Object resolved(TestLevel of, Parameter parameter, int index, Object target, boolean making,
            String resolver, Object given, boolean last) {
        Executable executable = parameter.getDeclaringExecutable();
        String where = "parameter [" + parameter + "] in "
                + (executable instanceof Constructor<?> ? "constructor [" : "method [") + executable.toGenericString()
                + "]";
        try {
            ParameterContext asked = views.parameter(parameter, index, target);
            List<ParameterResolver> resolvers = new ArrayList<>();
            for (Extension each : making ? of.registered(this) : registered) {
                if (each instanceof ParameterResolver candidate
                        && candidate.supportsParameter(asked, making ? making(of, each) : view)) {
                    resolvers.add(candidate);
                }
            }
            if (resolvers.size() + (resolver == null ? 0 : 1) > 1) {
                StringBuilder competing = new StringBuilder();
                for (ParameterResolver each : resolvers) {
                    competing.append(competing.isEmpty() ? "" : ", ").append(named(each.getClass().getName(), each));
                }
                if (resolver != null) {
                    String own = named(resolver, new Object());
                    competing.insert(last ? competing.length() : 0, last ? ", " + own : own + ", ");
                }
                throw new ParameterResolutionException(
                        "Discovered multiple competing ParameterResolvers for " + where + ": " + competing);
            }
            if (resolver != null) {
                return given;
            }
            if (resolvers.isEmpty()) {
                throw new ParameterResolutionException("No ParameterResolver registered for " + where + ".");
            }
            ParameterResolver only = resolvers.get(0);
            Object value = only.resolveParameter(asked, making ? making(of, (Extension) only) : view);
            Class<?> type = parameter.getType();
            if (value == null && type.isPrimitive()) {
                throw new ParameterResolutionException("ParameterResolver [" + only.getClass().getName()
                        + "] resolved a null value for " + where + ", but a primitive of type [" + type.getTypeName()
                        + "] is required.");
            }
            Object converted = value == null ? null : widened(value, type);
            if (value != null && converted == null) {
                throw new ParameterResolutionException("ParameterResolver [" + only.getClass().getName()
                        + "] resolved a value of type [" + value.getClass().getTypeName() + "] for " + where
                        + ", but a value assignment compatible with [" + type.getTypeName() + "] is required.");
            }
            return converted;
        }
        catch (ParameterResolutionException ex) {
            throw ex;
        }
        catch (Throwable ex) {
            throw new ParameterResolutionException("Failed to resolve " + where + message(ex), ex);
        }
    }

    private static String named(String className, Object identity) {
        return className + "@" + Integer.toHexString(System.identityHashCode(identity));
    }

    static Class<?> boxed(Class<?> type) {
        return type == int.class ? Integer.class : type == long.class ? Long.class
                : type == boolean.class ? Boolean.class : type == double.class ? Double.class
                        : type == char.class ? Character.class : type == float.class ? Float.class
                                : type == short.class ? Short.class : type == byte.class ? Byte.class : type;
    }

    // A value as a parameter of a type takes it, a primitive one also by a widening
    // conversion; null where it takes none.
    private static Object widened(Object value, Class<?> type) {
        if (boxed(type).isInstance(value)) {
            return value;
        }
        if (!type.isPrimitive() || value instanceof Boolean) {
            return null;
        }
        // each type a number widens to is one of these from its own on
        List<Class<?>> widening = List.of(byte.class, short.class, int.class, long.class, float.class, double.class);
        int from = value instanceof Character ? 1
                : value instanceof Byte ? 0 : value instanceof Short ? 1 : value instanceof Integer ? 2
                        : value instanceof Long ? 3 : value instanceof Float ? 4 : value instanceof Double ? 5 : 6;
        int to = widening.indexOf(type);
        if (to <= from) {
            return null;
        }
        Number number = value instanceof Character c ? Integer.valueOf(c) : value instanceof Number n ? n : null;
        if (number == null) {
            return null;
        }
        return switch (to) {
            case 1 -> number.shortValue();
            case 2 -> number.intValue();
            case 3 -> number.longValue();
            case 4 -> number.floatValue();
            default -> number.doubleValue();
        };
    }

    // Calls a method or a constructor for an extension, its parameters given as a test's.
    public ExecutableInvoker invoker() {
        return new Invoker();
    }

    private final class Invoker implements ExecutableInvoker {

        @Override
        public Object invoke(Method method, Object target) {
            Object[] arguments = arguments(method, target, 0);
            try {
                method.setAccessible(true);
                return method.invoke(target, arguments);
            }
            catch (InvocationTargetException ex) {
                throw TestLevel.<RuntimeException>rethrown(ex.getCause());
            }
            catch (IllegalAccessException ex) {
                throw new IllegalStateException(ex);
            }
        }

        @Override
        public <T> T invoke(Constructor<T> constructor, Object outerInstance) {
            Object[] arguments = arguments(constructor, null, outerInstance == null ? 0 : 1);
            if (outerInstance != null) {
                arguments[0] = outerInstance;
            }
            try {
                constructor.setAccessible(true);
                return constructor.newInstance(arguments);
            }
            catch (InvocationTargetException ex) {
                throw TestLevel.<RuntimeException>rethrown(ex.getCause());
            }
            catch (IllegalAccessException | InstantiationException ex) {
                throw new IllegalStateException(ex);
            }
        }

        private Object[] arguments(Executable executable, Object target, int from) {
            Parameter[] parameters = executable.getParameters();
            Object[] arguments = new Object[parameters.length];
            for (int i = from; i < parameters.length; i++) {
                arguments[i] = parameters[i].getType() == TestInfo.class
                        ? given(null, parameters[i], i, target,
                                "org.junit.jupiter.engine.extension.TestInfoParameterResolver", false,
                                context.information())
                        : argument(parameters[i], i, target);
            }
            return arguments;
        }
    }

    // What JUnit logs of a run, in one line.
    public static void warn(String message) {
        System.err.println("WARNING: " + message);
    }

    // A throwable thrown as it is, checked or not.
    @SuppressWarnings("unchecked")
    static <E extends Throwable> E rethrown(Throwable thrown) throws E {
        throw (E) thrown;
    }
}
