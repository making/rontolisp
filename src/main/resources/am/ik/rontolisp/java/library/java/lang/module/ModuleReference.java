// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.module;

// A module a finder found, by its descriptor. Nothing here opens one (no open()) or tells
// where it is (no location()).
public abstract class ModuleReference {

    private final ModuleDescriptor descriptor;

    protected ModuleReference(ModuleDescriptor descriptor, java.net.URI location) {
        if (descriptor == null) {
            throw new NullPointerException();
        }
        this.descriptor = descriptor;
    }

    public final ModuleDescriptor descriptor() {
        return descriptor;
    }
}
