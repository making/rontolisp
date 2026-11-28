// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import java.lang.reflect.AnnotatedElement;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.io.TempDirFactory;
import org.junit.platform.commons.PreconditionViolationException;

// A temporary directory a TempDirFactory of the program's made, as JUnit Jupiter 6.0.3
// makes and closes one (measured): a factory of its own for each directory, asked for it
// with the element the directory is given to and the context of where it is made; what
// it makes is deleted by the directory's cleanup mode, then the factory is closed, the
// last made first. A factory that throws or makes no directory is never closed.
public final class TestDirectory {

    private final Path path;

    private final TempDirFactory factory;

    // ALWAYS, ON_SUCCESS or NEVER
    private final String cleanup;

    private TestDirectory(Path path, TempDirFactory factory, String cleanup) {
        this.path = path;
        this.factory = factory;
        this.cleanup = cleanup;
    }

    // Makes a directory with a factory and keeps it in its slot. parameter: the parameter
    // it is given to as JUnit names one ("java.nio.file.Path arg0"), or null for a field;
    // executable: the method or constructor of that parameter as JUnit names it
    // ("method [void p.T.m(java.nio.file.Path)]", "constructor [p.T(java.nio.file.Path)]").
    public static Path made(TestDirectory[] slots, int slot, String cleanup, TempDirFactory factory,
            AnnotatedElementContext element, ExtensionContext context, String parameter, String executable) {
        Path made;
        try {
            made = factory.createTempDirectory(element, context);
            if (made == null || !Files.isDirectory(made)) {
                throw new PreconditionViolationException("temp directory must be a directory");
            }
        }
        catch (Throwable thrown) {
            ExtensionConfigurationException failed = new ExtensionConfigurationException(
                    "Failed to create default temp directory", thrown);
            if (parameter == null) {
                throw failed;
            }
            throw new ParameterResolutionException("Failed to resolve parameter [" + parameter + "] in " + executable
                    + ": Failed to create default temp directory", failed);
        }
        slots[slot] = new TestDirectory(made, factory, cleanup);
        return made;
    }

    // Deletes the directories by their cleanup modes, then closes their factories, the
    // last first: failed whether the run they were made for did not succeed.
    public static Throwable closed(Throwable thrown, TestDirectory[] slots, boolean failed) {
        Throwable closing = null;
        for (int i = slots.length - 1; i >= 0; i--) {
            TestDirectory each = slots[i];
            if (each == null) {
                continue;
            }
            if (each.cleanup.equals("ALWAYS") || each.cleanup.equals("ON_SUCCESS") && !failed) {
                closing = TestSources.deleted(closing, new Path[] { each.path });
            }
            try {
                each.factory.close();
            }
            catch (Throwable caught) {
                closing = TestRun.then(closing, caught);
            }
        }
        return TestSources.failed(thrown, closing);
    }

    // The field of a class a directory is given to.
    public static AnnotatedElement field(Class<?> declaring, String name) {
        try {
            return declaring.getDeclaredField(name);
        }
        catch (NoSuchFieldException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // The parameter of a method a directory is given to.
    public static AnnotatedElement parameter(Class<?> declaring, String name, Class<?>[] parameterTypes, int index) {
        return TestContext.method(declaring, name, parameterTypes).getParameters()[index];
    }

    // The parameter of a constructor a directory is given to.
    public static AnnotatedElement constructorParameter(Class<?> declaring, Class<?>[] parameterTypes, int index) {
        try {
            return declaring.getDeclaredConstructor(parameterTypes).getParameters()[index];
        }
        catch (NoSuchMethodException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
