// What a call on a proxy throws for what its handler throws.
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.concurrent.TimeoutException;

public class Thrown {

    interface Reader {
        String read() throws IOException;

        String plain();

        void both() throws IOException, TimeoutException;
    }

    interface Narrow {
        String read() throws FileNotFoundException;

        void both() throws EOFException;
    }

    interface Other {
        String read() throws TimeoutException;
    }

    static Throwable thrown;

    static String tried(String what, ThrowingRunnable call) {
        try {
            call.run();
            return what + ": nothing";
        }
        catch (UndeclaredThrowableException ex) {
            return what + ": undeclared " + (ex.getUndeclaredThrowable() == thrown) + " " + (ex.getCause() == thrown)
                    + " " + ex.getMessage() + " | " + ex;
        }
        catch (Throwable ex) {
            return what + ": " + (ex == thrown ? "as thrown" : "another " + ex);
        }
    }

    interface ThrowingRunnable {
        void run() throws Throwable;
    }

    public static void main(String[] args) throws Exception {
        InvocationHandler throwing = (proxy, method, arguments) -> {
            throw thrown;
        };
        ClassLoader loader = Thrown.class.getClassLoader();
        Reader reader = (Reader) Proxy.newProxyInstance(loader, new Class<?>[] { Reader.class }, throwing);
        Throwable[] all = { new IllegalStateException("unchecked"), new StackOverflowError("an error"),
                new IOException("declared"), new FileNotFoundException("under the declared"), new EOFException("eof"),
                new Exception("checked"), new TimeoutException("timeout"), new Throwable("a throwable"),
                new InterruptedException("interrupted"), new InvocationTargetException(new IOException("inside")) };
        for (Throwable each : all) {
            thrown = each;
            System.out.println(each.getClass().getSimpleName());
            System.out.println("  " + tried("read", reader::read));
            System.out.println("  " + tried("plain", reader::plain));
            System.out.println("  " + tried("both", reader::both));
            System.out.println("  " + tried("toString", reader::toString));
            System.out.println("  " + tried("hashCode", reader::hashCode));
            System.out.println("  " + tried("equals", () -> reader.equals(reader)));
        }
        // a method two interfaces declare throws what all of them let it throw
        Object two = Proxy.newProxyInstance(loader, new Class<?>[] { Reader.class, Narrow.class }, throwing);
        Object apart = Proxy.newProxyInstance(loader, new Class<?>[] { Reader.class, Other.class }, throwing);
        for (Throwable each : all) {
            thrown = each;
            System.out.println(each.getClass().getSimpleName());
            System.out.println("  " + tried("two read", ((Reader) two)::read));
            System.out.println("  " + tried("two read narrow", ((Narrow) two)::read));
            System.out.println("  " + tried("two both", ((Reader) two)::both));
            System.out.println("  " + tried("two both narrow", ((Narrow) two)::both));
            System.out.println("  " + tried("apart read", ((Reader) apart)::read));
            System.out.println("  " + tried("apart read other", ((Other) apart)::read));
        }
        // the exception's own surface
        IOException cause = new IOException("why");
        UndeclaredThrowableException plain = new UndeclaredThrowableException(cause);
        UndeclaredThrowableException worded = new UndeclaredThrowableException(cause, "words");
        UndeclaredThrowableException none = new UndeclaredThrowableException(null);
        System.out.println(plain.getMessage() + " | " + plain + " | " + (plain.getUndeclaredThrowable() == cause) + " "
                + (plain.getCause() == cause));
        System.out.println(worded.getMessage() + " | " + worded + " | " + (worded.getUndeclaredThrowable() == cause) + " "
                + (worded.getCause() == cause));
        System.out.println(none.getMessage() + " | " + none + " | " + none.getUndeclaredThrowable() + " " + none.getCause());
        System.out.println((plain instanceof RuntimeException) + " " + UndeclaredThrowableException.class.getSuperclass());
        try {
            none.initCause(cause);
        }
        catch (RuntimeException ex) {
            System.out.println(ex);
        }
    }
}
