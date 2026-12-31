// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import org.mockito.exceptions.base.MockitoException;
import org.mockito.invocation.InvocationFactory;
import org.mockito.invocation.MockHandler;
import org.mockito.mock.MockCreationSettings;
import org.mockito.plugins.InstantiatorProvider2;
import org.mockito.plugins.MockMaker;

// What a mock's calls are handed to, and what the mock was made with. The class of a mock
// is written where the program is compiled, for each type the program asks a mock of, and
// an instance of it is made with no constructor run.
public final class Mocking {

    final MockHandler<?> handler;

    private final MockCreationSettings<?> settings;

    Mocking(MockHandler<?> handler, MockCreationSettings<?> settings) {
        this.handler = handler;
        this.settings = settings;
    }

    // An instance of the class written for a type's mocks, made with no constructor run,
    // null of any other type.
    private static native Mocked mock0(Class<?> type);

    // The class written for the mocks of a type one is made of by a constructor.
    private static native Class<?> type0(Class<?> type);

    // Gives a mock the fields of an object, by the object's class.
    private static native void fields0(Class<?> type, Object from, Object to);

    // Whether the static methods of a type, or its constructors, ask for a mock first:
    // those of a type the program asks a mock of theirs where it is compiled.
    private static native boolean bound0(Class<?> type, boolean construction);

    static Object made(MockHandler<?> handler, MockCreationSettings<?> settings) {
        Class<?> type = settings.getTypeToMock();
        if (!settings.getExtraInterfaces().isEmpty()) {
            throw unsupported("a mock of " + type + " with the extra interfaces " + settings.getExtraInterfaces());
        }
        Object mock = null;
        if (settings.isUsingConstructor()) {
            Class<?> written = type0(type);
            if (written != null) {
                // Mockito chooses the constructor and says why none fits
                mock = Mockito.framework()
                    .getPlugins()
                    .getDefaultPlugin(InstantiatorProvider2.class)
                    .getInstantiator(settings)
                    .newInstance(written);
            }
        }
        else {
            mock = mock0(type);
        }
        if (mock == null) {
            throw unsupported("a mock of " + type + ", which no call of the program names where it is compiled,");
        }
        if (settings.getSpiedInstance() != null) {
            fields0(type, settings.getSpiedInstance(), mock);
        }
        ((Mocked) mock).$mocking(new Mocking(handler, settings));
        return mock;
    }

    static UnsupportedOperationException unsupported(String what) {
        return new UnsupportedOperationException(what + " is not supported by the experimental Java subset");
    }

    // The mock an object is, or null of any other object.
    public static Mocked mockedOf(Object target) {
        return target instanceof Mocked ? (Mocked) target : null;
    }

    // Hands a call of a mock whose real method is the one given -- a native the front end
    // emits -- to its handler: whatever is thrown goes through as it is. Of a mock whose
    // type a constructor is still making, the real method runs as it is.
    public static Object handedReal(Object target, Method method, InvocationFactory.RealMethodBehavior real,
            Object[] arguments) {
        Mocked mock = mockedOf(target);
        try {
            Mocking mocking = mock.$mocking();
            if (mocking == null) {
                return Modifier.isAbstract(method.getModifiers()) ? null : real.call();
            }
            return mocking.handled(mock, method, real, arguments);
        }
        catch (Throwable thrown) {
            throw Mocking.<RuntimeException>unchecked(thrown);
        }
    }

    // Hands a call of a mock to its handler: whatever is thrown goes through as it is.
    static Object handed(Mocked mock, int index, Method method, Object[] arguments) {
        try {
            Mocking mocking = mock.$mocking();
            if (mocking == null) {
                // a constructor of the mocked type calls it: the method it is, none of an
                // abstract one (measured)
                return Modifier.isAbstract(method.getModifiers()) ? null : mock.$real(index, arguments);
            }
            return mocking.handled(mock, method, () -> mock.$real(index, arguments), arguments);
        }
        catch (Throwable thrown) {
            throw Mocking.<RuntimeException>unchecked(thrown);
        }
    }

    @SuppressWarnings("rawtypes")
    private Object handled(Object mock, Method method, InvocationFactory.RealMethodBehavior real, Object[] arguments)
            throws Throwable {
        return handler.handle(Mockito.framework()
            .getInvocationFactory()
            .createInvocation(mock, settings, method, real, arguments));
    }

    // What a thread mocks of a type from enable() to disable(): a call another thread makes
    // is the type's own.
    private abstract static class Scope {

        final Class<?> type;

        private final Thread thread = Thread.currentThread();

        private Scope next;

        Scope(Class<?> type) {
            this.type = type;
        }

    }

    // The scopes open, in a list of their own: a collection's class is one a program may
    // mock the static methods of.
    private static final class Scopes {

        private Scope first;

        Scope of(Class<?> type) {
            Scope each = first;
            while (each != null && (each.type != type || each.thread != Thread.currentThread())) {
                each = each.next;
            }
            return each;
        }

        synchronized void open(Scope scope) {
            if (of(scope.type) != null) {
                throw new MockitoException("\nFor " + scope.type.getName()
                        + ", static mocking is already registered in the current thread"
                        + "\n\nTo create a new mock, the existing static mock registration must be deregistered");
            }
            scope.next = first;
            first = scope;
        }

        synchronized void close(Scope scope) {
            if (first == scope) {
                first = scope.next;
                return;
            }
            Scope each = first;
            while (each != null && each.next != scope) {
                each = each.next;
            }
            if (each != null) {
                each.next = scope.next;
            }
        }

    }

    private static final Scopes STATICS = new Scopes();

    private static final Scopes CONSTRUCTIONS = new Scopes();

    static Statics statics(Class<?> type) {
        return (Statics) STATICS.of(type);
    }

    // Whether a call of a static method of a type is told to a mock, which the class
    // written for the type asks first in each, or is the one running it for real.
    static boolean told(Class<?> type) {
        Statics mock = statics(type);
        if (mock == null) {
            return false;
        }
        boolean passing = mock.passing;
        mock.passing = false;
        return !passing;
    }

    // Makes the next call of a static method of a type the method's own.
    static void pass(Class<?> type) {
        Statics mock = statics(type);
        if (mock != null) {
            mock.passing = true;
        }
    }

    // Hands a call of a static method to the mock's handler.
    @SuppressWarnings("rawtypes")
    static Object handed(Class<?> type, Method method, InvocationFactory.RealMethodBehavior real, Object[] arguments) {
        try {
            return statics(type).mocking.handled(type, method, real, arguments);
        }
        catch (Throwable thrown) {
            throw Mocking.<RuntimeException>unchecked(thrown);
        }
    }

    // Whether an object of a type is made a mock where a constructor of it is called.
    static boolean making(Class<?> type) {
        return CONSTRUCTIONS.of(type) != null;
    }

    static Object constructed(Class<?> type, Constructor<?> constructor, Object[] arguments) {
        return ((Constructions) CONSTRUCTIONS.of(type)).make(constructor, arguments);
    }

    // A mock of the static methods of a type.
    @SuppressWarnings("rawtypes")
    static final class Statics extends Scope implements MockMaker.StaticMockControl {

        Mocking mocking;

        private boolean passing;

        Statics(Class<?> type, Mocking mocking) {
            super(type);
            if (type == Thread.class || type == System.class) {
                // in Mockito's words (measured): what tells a mock asks for the thread
                throw new MockitoException("It is not possible to mock static methods of " + type.getName()
                        + " to avoid interfering with class loading what leads to infinite loops");
            }
            if (!bound0(type, false)) {
                throw unsupported("a mock of the static methods of " + type);
            }
            this.mocking = mocking;
        }

        @Override
        public Class getType() {
            return type;
        }

        @Override
        public void enable() {
            STATICS.open(this);
        }

        @Override
        public void disable() {
            STATICS.close(this);
        }

    }

    // A mock of the construction of the objects of a type.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static final class Constructions extends Scope implements MockMaker.ConstructionMockControl {

        private final Function settings;

        private final Function handler;

        private final MockedConstruction.MockInitializer initializer;

        private final List<Object> mocks = new ArrayList<>();

        Constructions(Class<?> type, Function settings, Function handler,
                MockedConstruction.MockInitializer initializer) {
            super(type);
            if (type.isPrimitive() || Modifier.isAbstract(type.getModifiers())) {
                throw new MockitoException(
                        "It is not possible to construct primitive types or abstract types: " + type.getName());
            }
            if (!bound0(type, true)) {
                throw unsupported("a mock of the construction of " + type);
            }
            this.settings = settings;
            this.handler = handler;
            this.initializer = initializer;
        }

        Object make(Constructor<?> constructor, Object[] arguments) {
            Mocked mock = mock0(type);
            mocks.add(mock);
            Making context = new Making(mocks.size(), constructor, Arrays.asList(arguments));
            mock.$mocking(new Mocking((MockHandler<?>) handler.apply(context),
                    (MockCreationSettings<?>) settings.apply(context)));
            try {
                initializer.prepare(mock, context);
            }
            catch (Throwable thrown) {
                throw new MockitoException("Could not initialize mocked construction", thrown);
            }
            return mock;
        }

        @Override
        public Class getType() {
            return type;
        }

        @Override
        public List getMocks() {
            return mocks;
        }

        @Override
        public void enable() {
            CONSTRUCTIONS.open(this);
        }

        @Override
        public void disable() {
            CONSTRUCTIONS.close(this);
        }

    }

    // Which object of a type is made, and by what.
    private record Making(int getCount, Constructor<?> constructor, List<?> arguments)
            implements MockedConstruction.Context {
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T unchecked(Throwable thrown) throws T {
        throw (T) thrown;
    }

    // What running the method an abstract one is throws, in Mockito's words (measured).
    static Throwable unreal() {
        return new MockitoException("\nCannot call abstract real method on java object!"
                + "\nCalling real methods is only possible when mocking non abstract method."
                + "\n  //correct example:\n  when(mockOfConcreteClass.nonAbstractMethod()).thenCallRealMethod();");
    }

}
