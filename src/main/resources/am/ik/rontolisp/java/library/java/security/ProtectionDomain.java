// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.security;

// The class alone, a type to test against (Spring's bean introspection leaves out a
// property of it): its constructors take a CodeSource, which the library does not have,
// so no value is of it.
public class ProtectionDomain {

    private ProtectionDomain() {
    }
}
