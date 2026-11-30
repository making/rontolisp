// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.module;

import java.util.Optional;
import java.util.Set;

// What finds modules. The subset's system has one module, java.base, which every class of
// the JDK is in (java.lang.Module); ofSystem() answers it, one finder and one set at every
// call, as a JDK's answers its own.
public interface ModuleFinder {

    Optional<ModuleReference> find(String name);

    Set<ModuleReference> findAll();

    static ModuleFinder ofSystem() {
        return Modules.system();
    }
}
