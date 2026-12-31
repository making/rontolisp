// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

// A mock: an instance of a class written where the program is compiled for a type the
// program asks a mock of (JavaMocks), whose every method hands its call to
// Mocking.handed.
public interface Mocked {

    // What the mock's calls are handed to, null until the mock is given it.
    Mocking $mocking();

    void $mocking(Mocking mocking);

    // Runs the mocked type's own method: its place among those the class hands over, and
    // what it is given, each as its parameter takes it.
    Object $real(int method, Object[] arguments) throws Throwable;

}
