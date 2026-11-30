// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.module;

// A module's description: here its name alone, of the modules the subset's system has
// (ModuleFinder.ofSystem()).
public final class ModuleDescriptor {

    private final String name;

    ModuleDescriptor(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }
}
