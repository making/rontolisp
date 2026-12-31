// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import org.mockito.Mockito;
import org.mockito.exceptions.base.MockitoException;
import org.mockito.invocation.Invocation;
import org.mockito.invocation.MockHandler;
import org.mockito.mock.MockCreationSettings;
import org.mockito.plugins.InstantiatorProvider2;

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

    // Hands a call of a mock to its handler: whatever is thrown goes through as it is.
    static Object handed(Mocked mock, int index, Method method, Object[] arguments) {
        try {
            Mocking mocking = mock.$mocking();
            if (mocking == null) {
                // a constructor of the mocked type calls it: the method it is, none of an
                // abstract one (measured)
                return Modifier.isAbstract(method.getModifiers()) ? null : mock.$real(index, arguments);
            }
            Invocation invocation = Mockito.framework()
                .getInvocationFactory()
                .createInvocation(mock, mocking.settings, method, () -> mock.$real(index, arguments), arguments);
            return mocking.handler.handle(invocation);
        }
        catch (Throwable thrown) {
            throw Mocking.<RuntimeException>unchecked(thrown);
        }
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
