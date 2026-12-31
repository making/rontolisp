// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.util.concurrent.Callable;

import org.assertj.core.api.AssertionErrorCollector;

// What the class written under an assertion class a program's own AssertJ makes softly
// asks (JavaSoftProxies): a check that fails hands its failure to the assertion's
// collector and answers the assertion where its type takes it, else null / 0 / false; a
// check called by another check is part of that one, which fails where it does
// (measured of AssertJ 3.27 under a JDK: only the outermost check collects).
public final class SoftProxy {

    // Whether an overwritten check is running: a check starting now is part of it.
    private static boolean running;

    private SoftProxy() {
    }

    // What the class under an assertion class implements, to be given the assertion's
    // collector and the object making the assertion a proxy of what it answers.
    public interface Made {

        void $softSetup(Object collector, Object dispatcher);

    }

    // Soft assertions handing their failures to a collector: those a run of tests gives a
    // test of a program's own AssertJ, as AssertJ's extension does.
    public static <P extends AssertionErrorCollector> P delegating(P provider, AssertionErrorCollector collector) {
        provider.setDelegate(collector);
        return provider;
    }

    // A check's body: its answer, or the value its type starts as where it failed.
    public static Object checked(AssertionErrorCollector collector, Callable<?> body, Object failed) throws Exception {
        boolean outer = !running;
        if (outer) {
            running = true;
        }
        try {
            Object result = body.call();
            collector.succeeded();
            return result;
        }
        catch (AssertionError error) {
            if (!outer) {
                throw error;
            }
            collector.collectAssertionError(error);
            return failed;
        }
        finally {
            if (outer) {
                running = false;
            }
        }
    }

    // A check's body answering nothing.
    public static void checkedVoid(AssertionErrorCollector collector, Runnable body) {
        boolean outer = !running;
        if (outer) {
            running = true;
        }
        try {
            body.run();
            collector.succeeded();
        }
        catch (AssertionError error) {
            if (!outer) {
                throw error;
            }
            collector.collectAssertionError(error);
        }
        finally {
            if (outer) {
                running = false;
            }
        }
    }

    // Throws what is given as it is: a member of the subset runs none checked.
    @SuppressWarnings("unchecked")
    public static <T extends Throwable> RuntimeException unchecked(Throwable thrown) throws T {
        throw (T) thrown;
    }

}
