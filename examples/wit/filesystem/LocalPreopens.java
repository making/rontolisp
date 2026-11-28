// A filesystem of the program's own: the part of wasi:filesystem Notebook.java calls,
// over java.nio.file, which answers under a JDK, on the interpreter and on the JVM --
// META-INF/services/Preopens names it, and ServiceLoader finds it there. A WebAssembly
// component's host is its filesystem, and the one ServiceLoader finds there; this class
// goes unused.
//
// The directory it opens is the working directory, as wasmtime's --dir . is. What the
// host answers in pieces, a provider answers with what rontolisp-java-api gives:
// WitStream.of(iterator), WitFuture.of(value), and an OutputStream of its own for the
// consumer the program hands write-via-stream.

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitFuture;
import am.ik.rontolisp.wit.WitResult;
import am.ik.rontolisp.wit.WitStream;

public class LocalPreopens implements Preopens {

    public List<Preopens.Preopen> getDirectories() {
        return List.of(new Preopens.Preopen(new Local(Path.of(".")), "."));
    }

    // the case of wasi:filesystem's error-code that names what java.nio.file threw
    static Filesystem.ErrorCode code(IOException e) {
        return switch (e) {
            case FileAlreadyExistsException exists -> new Filesystem.ErrorCode.Exist();
            case NoSuchFileException missing -> new Filesystem.ErrorCode.NoEntry();
            case DirectoryNotEmptyException full -> new Filesystem.ErrorCode.NotEmpty();
            default -> new Filesystem.ErrorCode.Io();
        };
    }

    // the error arm of a call, thrown
    static WitException refused(IOException e) {
        return new WitException("local filesystem: " + e.getMessage(), code(e));
    }

    // a stream from the start of a file alone, which is what the program asks
    static void fromTheStart(long offset) {
        if (offset != 0) {
            throw new WitException("local filesystem: from the start alone", new Filesystem.ErrorCode.Unsupported());
        }
    }

    // a descriptor: the path it was opened at
    record Local(Path path) implements Filesystem.Descriptor {

        public Filesystem.Contents readViaStream(long offset) {
            fromTheStart(offset);
            try {
                InputStream in = Files.newInputStream(this.path);
                return new Filesystem.Contents(in, WitFuture.of(null));
            }
            catch (IOException e) {
                throw refused(e);
            }
        }

        // the consumer is handed an OutputStream over the file, whose close() ends what
        // is written, as the end of wasi:filesystem's stream does
        public WitFuture<Void> writeViaStream(Consumer<OutputStream> data, long offset) {
            fromTheStart(offset);
            try {
                data.accept(Files.newOutputStream(this.path, StandardOpenOption.WRITE));
            }
            catch (IOException e) {
                throw refused(e);
            }
            return WitFuture.of(null);
        }

        public Filesystem.DescriptorType getType() {
            return type(this.path);
        }

        // what a descriptor or a directory entry names: a directory or a file, all this
        // program meets
        static Filesystem.DescriptorType type(Path path) {
            return Files.isDirectory(path) ? new Filesystem.DescriptorType.Directory()
                    : new Filesystem.DescriptorType.RegularFile();
        }

        // the entries as they come, a chunk a read
        public Filesystem.Listing readDirectory() {
            List<Filesystem.DirectoryEntry> entries = new ArrayList<>();
            try (Stream<Path> listed = Files.list(this.path)) {
                listed.forEach(
                        child -> entries.add(new Filesystem.DirectoryEntry(type(child), child.getFileName().toString())));
            }
            catch (IOException e) {
                throw refused(e);
            }
            return new Filesystem.Listing(WitStream.of(entries.iterator()), WitFuture.of(null));
        }

        public WitResult<Void, Filesystem.ErrorCode> createDirectoryAt(String path) {
            try {
                Files.createDirectory(this.path.resolve(path));
                return new WitResult.Ok<>(null);
            }
            catch (IOException e) {
                return new WitResult.Err<>(code(e));
            }
        }

        public Filesystem.Descriptor openAt(Set<Filesystem.PathFlags> pathFlags, String path,
                Set<Filesystem.OpenFlags> openFlags, Set<Filesystem.DescriptorFlags> flags) {
            Path opened = this.path.resolve(path);
            try {
                if (openFlags.contains(Filesystem.OpenFlags.CREATE)) {
                    if (openFlags.contains(Filesystem.OpenFlags.EXCLUSIVE) || Files.notExists(opened)) {
                        Files.createFile(opened);
                    }
                }
                else if (Files.notExists(opened)) {
                    throw new NoSuchFileException(path);
                }
                if (openFlags.contains(Filesystem.OpenFlags.TRUNCATE)) {
                    Files.write(opened, new byte[0]);
                }
            }
            catch (IOException e) {
                throw refused(e);
            }
            return new Local(opened);
        }

        public void removeDirectoryAt(String path) {
            try {
                Path removed = this.path.resolve(path);
                if (!Files.isDirectory(removed)) {
                    throw new NoSuchFileException(path);
                }
                Files.delete(removed);
            }
            catch (IOException e) {
                throw refused(e);
            }
        }

        public void unlinkFileAt(String path) {
            try {
                Files.delete(this.path.resolve(path));
            }
            catch (IOException e) {
                throw refused(e);
            }
        }

        // a descriptor holds no file open: nothing to release
        public void close() {
        }
    }
}
