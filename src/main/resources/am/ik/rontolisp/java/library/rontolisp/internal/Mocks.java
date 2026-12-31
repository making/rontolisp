// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.function.Function;

import org.mockito.MockedConstruction;
import org.mockito.invocation.MockHandler;
import org.mockito.mock.MockCreationSettings;
import org.mockito.plugins.MemberAccessor;
import org.mockito.plugins.MockMaker;

// What makes Mockito's mocks in a compiled program, by Mockito's public interface of what
// makes them. Mockito finds it as it finds any plugin, by a resource, which the compiler
// answers (JavaMocks), so this class is of the program's dependencies: Mockito makes it
// by its name. The interface's versions differ in the type arguments of what they take
// (a MockHandler of 5.23 is a MockHandler<T> of 5.24), so the methods have the erased
// signatures, which implement each.
@SuppressWarnings("rawtypes")
public final class Mocks implements MockMaker {

    public Mocks() {
    }

    @Override
    public Object createMock(MockCreationSettings settings, MockHandler handler) {
        return Mocking.made(handler, settings);
    }

    @Override
    public Optional createSpy(MockCreationSettings settings, MockHandler handler, Object instance) {
        return Optional.of(Mocking.made(handler, settings));
    }

    @Override
    public MockHandler getHandler(Object mock) {
        if (mock instanceof Class<?> type) {
            Mocking.Statics statics = Mocking.statics(type);
            return statics == null ? null : statics.mocking.handler;
        }
        Mocking mocking = mock instanceof Mocked mocked ? mocked.$mocking() : null;
        return mocking == null ? null : mocking.handler;
    }

    @Override
    public void resetMock(Object mock, MockHandler newHandler, MockCreationSettings settings) {
        Mocking mocking = new Mocking(newHandler, settings);
        if (mock instanceof Class<?> type) {
            Mocking.statics(type).mocking = mocking;
        }
        else {
            ((Mocked) mock).$mocking(mocking);
        }
    }

    // Which types no mock is of, in the words Mockito's own maker has (measured).
    private static String unmockable(Class<?> type) {
        if (type.isPrimitive()) {
            return "primitive type";
        }
        if (type.isArray()) {
            return "VM does not support modification of given type";
        }
        return type == String.class || type == Class.class || type == Integer.class || type == Long.class
                || type == Boolean.class || type == Double.class || type == Byte.class || type == Short.class
                || type == Character.class || type == Float.class
                        ? "Cannot mock primitive wrapper types, String, Class, or WeakReference" : null;
    }

    @Override
    public StaticMockControl createStaticMock(Class type, MockCreationSettings settings, MockHandler handler) {
        return new Mocking.Statics(type, new Mocking(handler, settings));
    }

    @Override
    public ConstructionMockControl createConstructionMock(Class type, Function settings, Function handler,
            MockedConstruction.MockInitializer initializer) {
        return new Mocking.Constructions(type, settings, handler, initializer);
    }

    @Override
    public TypeMockability isTypeMockable(Class<?> type) {
        String reason = unmockable(type);
        return new TypeMockability() {
            @Override
            public boolean mockable() {
                return reason == null;
            }

            @Override
            public String nonMockableReason() {
                return reason == null ? "" : reason;
            }
        };
    }

    // What reaches the members of a test, and of what is injected into.
    public static final class Members implements MemberAccessor {

        public Members() {
        }

        @Override
        public Object newInstance(Constructor<?> constructor, Object... arguments)
                throws InstantiationException, InvocationTargetException, IllegalAccessException {
            constructor.setAccessible(true);
            return constructor.newInstance(arguments);
        }

        @Override
        public Object newInstance(Constructor<?> constructor, OnConstruction onConstruction, Object... arguments)
                throws InstantiationException, InvocationTargetException, IllegalAccessException {
            return onConstruction.invoke(() -> newInstance(constructor, arguments));
        }

        @Override
        public Object invoke(Method method, Object target, Object... arguments)
                throws InvocationTargetException, IllegalAccessException {
            method.setAccessible(true);
            return method.invoke(target, arguments);
        }

        @Override
        public Object get(Field field, Object target) throws IllegalAccessException {
            field.setAccessible(true);
            return field.get(target);
        }

        @Override
        public void set(Field field, Object target, Object value) throws IllegalAccessException {
            field.setAccessible(true);
            field.set(target, value);
        }

    }

}
