// The WIT interface wasi:filesystem/preopens as a Java interface, checked against
// wit/filesystem.wit when rontolisp compiles the program: the directories the host
// opened for the program, each a Filesystem.Descriptor (the `descriptor` its `use`
// clause takes from wasi:filesystem/types) and the path it was opened as.

import java.util.List;

import am.ik.rontolisp.wit.WitImport;

@WitImport(value = "wasi:filesystem/preopens@0.3.0", wit = "wit/filesystem.wit")
public interface Preopens {

    // get-directories: func() -> list<tuple<descriptor, string>>
    List<Preopen> getDirectories();

    record Preopen(Filesystem.Descriptor descriptor, String path) {
    }
}
