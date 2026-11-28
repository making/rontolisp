// A notebook on wasi:filesystem@0.3.0, through the @WitImport interfaces Filesystem and
// Preopens: a directory made in the directory the host opened, two notes written into it,
// the directory listed, a note read back, then everything removed again.
//
//   rontolisp Notebook.java                                  the interpreter: LocalPreopens
//   rontolisp Notebook.java -o Notebook.class && java Notebook   the JVM: LocalPreopens
//   rontolisp Notebook.java -o notebook.wasm --component
//     + wasmtime run --dir . notebook.wasm                   wasmtime's own filesystem
//   java -cp rontolisp-java-api.jar Notebook.java            a JDK: LocalPreopens
//
// (rontolisp takes --java-source-path rontolisp-java-api/src/main/java, where the
// annotation is.) META-INF/services/Preopens names LocalPreopens, a filesystem of the
// program's own over java.nio.file, which answers under a JDK, on the interpreter and on
// the JVM; in a component the host answers, and the output is the same.

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;

import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitFuture;
import am.ik.rontolisp.wit.WitResult;
import am.ik.rontolisp.wit.WitStream;

public class Notebook {

    // create-directory-at answers a result, declared a WitResult: the error arm is a
    // value, an Err holding the case
    static String made(Filesystem.Descriptor dir, String path) {
        return switch (dir.createDirectoryAt(path)) {
            case WitResult.Ok<Void, Filesystem.ErrorCode> ok -> "created";
            case WitResult.Err<Void, Filesystem.ErrorCode>(Filesystem.ErrorCode error) -> error.toString();
        };
    }

    // a stream<u8> the program hands the host: the binding makes the stream, hands the
    // host its readable end, then hands the consumer an OutputStream over the writable
    // end; a write waits until the host has taken it, close() ends the stream
    static void write(Filesystem.Descriptor dir, String path, String text) {
        // open-at answers a result<descriptor, error-code>, declared as its ok arm: the
        // descriptor, or a WitException holding the error
        try (Filesystem.Descriptor note = dir.openAt(Set.of(), path,
                Set.of(Filesystem.OpenFlags.CREATE, Filesystem.OpenFlags.TRUNCATE),
                Set.of(Filesystem.DescriptorFlags.WRITE))) {
            WitFuture<Void> written = note.writeViaStream(out -> {
                try (out) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                }
                catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, 0);
            // the future's result<_, error-code>: get() answers null, or throws the error
            written.get();
        }
    }

    // read-directory answers the entries as a stream of values, read in chunks, and a
    // future that says how the stream ended
    static String list(Filesystem.Descriptor dir, String path) {
        try (Filesystem.Descriptor listed = dir.openAt(Set.of(), path, Set.of(Filesystem.OpenFlags.DIRECTORY),
                Set.of(Filesystem.DescriptorFlags.READ))) {
            Filesystem.Listing listing = listed.readDirectory();
            List<Filesystem.DirectoryEntry> entries = new ArrayList<>();
            try (WitStream<Filesystem.DirectoryEntry> stream = listing.entries();
                    WitFuture<Void> done = listing.done()) {
                for (List<Filesystem.DirectoryEntry> chunk = stream.read(16); !chunk.isEmpty(); chunk = stream
                    .read(16)) {
                    entries.addAll(chunk);
                }
                done.get();
            }
            // in the order the host lists them, which no host promises
            entries.sort(Comparator.comparing(Filesystem.DirectoryEntry::name));
            List<String> names = new ArrayList<>();
            for (Filesystem.DirectoryEntry entry : entries) {
                names.add(entry.name() + " " + entry.type());
            }
            return String.join(", ", names);
        }
    }

    // a stream<u8> the host answers is an InputStream, read to the end of the file; the
    // future beside it says how the stream ended
    static String read(Filesystem.Descriptor dir, String path) throws IOException {
        try (Filesystem.Descriptor note = dir.openAt(Set.of(), path, Set.of(),
                Set.of(Filesystem.DescriptorFlags.READ))) {
            Filesystem.Contents contents = note.readViaStream(0);
            try (InputStream in = contents.data(); WitFuture<Void> done = contents.done()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                done.get();
                return text;
            }
        }
    }

    public static void main(String[] args) throws IOException {
        Preopens preopens = ServiceLoader.load(Preopens.class).findFirst().orElseThrow();
        // the directory the host opened for the program: wasmtime's --dir ., the
        // provider's working directory
        Preopens.Preopen here = preopens.getDirectories().get(0);
        try (Filesystem.Descriptor dir = here.descriptor()) {
            // get-type answers a result, declared as its ok arm
            System.out.println("opened:      " + here.path() + " " + dir.getType());
            System.out.println("notebook/:   " + made(dir, "notebook"));
            System.out.println("again:       " + made(dir, "notebook"));
            write(dir, "notebook/monday.txt", "bought milk");
            write(dir, "notebook/tuesday.txt", "drank it");
            System.out.println("listed:      " + list(dir, "notebook"));
            System.out.println("monday.txt:  " + read(dir, "notebook/monday.txt"));
            // java.nio.file beside the interface: in a component the runtime's own file
            // I/O, over the one wasi:filesystem import the binding shares
            System.out.println("tuesday.txt: " + Files.readString(Path.of("notebook", "tuesday.txt")));
            try {
                read(dir, "notebook/sunday.txt");
            }
            catch (WitException e) {
                System.out.println("sunday.txt:  " + e.error());
            }
            try {
                dir.removeDirectoryAt("notebook");
            }
            catch (WitException e) {
                System.out.println("not empty:   " + e.error());
            }
            dir.unlinkFileAt("notebook/monday.txt");
            dir.unlinkFileAt("notebook/tuesday.txt");
            dir.removeDirectoryAt("notebook");
            System.out.println("removed:     notebook/");
        }
    }
}
