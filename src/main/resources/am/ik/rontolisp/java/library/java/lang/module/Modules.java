// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.module;

import java.util.Optional;
import java.util.Set;

// ModuleFinder.ofSystem(): the subset's system modules, java.base alone, made once. The
// name is the library's own.
final class Modules implements ModuleFinder {

    private static Modules system;

    private final Set<ModuleReference> all;

    private Modules(Set<ModuleReference> all) {
        this.all = all;
    }

    static ModuleFinder system() {
        if (system == null) {
            ModuleReference base = new ModuleReference(new ModuleDescriptor("java.base"), null) {
            };
            system = new Modules(Set.of(base));
        }
        return system;
    }

    @Override
    public Optional<ModuleReference> find(String name) {
        if (name == null) {
            throw new NullPointerException();
        }
        for (ModuleReference reference : all) {
            if (reference.descriptor().name().equals(name)) {
                return Optional.of(reference);
            }
        }
        return Optional.empty();
    }

    @Override
    public Set<ModuleReference> findAll() {
        return all;
    }
}
