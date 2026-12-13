// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.security;

// What a class was loaded with. Class.getProtectionDomain() answers one domain for
// every class, with no code source, no class loader and no principal -- a JDK's answer
// for a class of its own; no target has a place a class of the program was loaded from.
// A JDK's constructors are not there: they take the permissions of a security manager,
// which the library does not have, and naming their type here would read it with every
// program that names a class. The one of no parameter is the library's own, for the one
// domain ClassLoader makes.
public class ProtectionDomain {

    public ProtectionDomain() {
    }

    public final CodeSource getCodeSource() {
        return null;
    }

    public final ClassLoader getClassLoader() {
        return null;
    }

    public final Principal[] getPrincipals() {
        return new Principal[0];
    }

}
