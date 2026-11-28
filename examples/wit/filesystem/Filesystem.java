// The WIT interface wasi:filesystem/types as a Java interface, checked against
// wit/filesystem.wit when rontolisp compiles the program.
//
// Descriptor is the resource `descriptor`: its methods are the resource's, close() its
// release. What the host answers in pieces is a type of rontolisp-java-api:
//
//   stream<directory-entry>         WitStream<DirectoryEntry>, the entries, read in chunks
//   stream<u8> the host answers     an InputStream
//   stream<u8> the program hands    a Consumer<OutputStream>, handed the writable end
//   future<result<_, error-code>>   a WitFuture<Void>, whose get() throws the error arm
//
// A result is a WitResult, or its ok arm with the error arm thrown as a WitException:
// createDirectoryAt says the first, the other methods the second. Those are async funcs,
// methods like any other, which wait for the host's answer. A flags type is a Set of an
// enum.

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import am.ik.rontolisp.wit.WitFuture;
import am.ik.rontolisp.wit.WitImport;
import am.ik.rontolisp.wit.WitResult;
import am.ik.rontolisp.wit.WitStream;

@WitImport(value = "wasi:filesystem/types@0.3.0", wit = "wit/filesystem.wit")
public interface Filesystem {

    interface Descriptor extends AutoCloseable {

        // read-via-stream: func(offset: filesize) -> tuple<stream<u8>, future<result<_, error-code>>>
        Contents readViaStream(long offset);

        // write-via-stream: func(data: stream<u8>, offset: filesize) -> future<result<_, error-code>>
        WitFuture<Void> writeViaStream(Consumer<OutputStream> data, long offset);

        // get-type: async func() -> result<descriptor-type, error-code>
        DescriptorType getType();

        // read-directory: func() -> tuple<stream<directory-entry>, future<result<_, error-code>>>
        Listing readDirectory();

        // create-directory-at: async func(path: string) -> result<_, error-code>
        WitResult<Void, ErrorCode> createDirectoryAt(String path);

        // open-at: async func(path-flags: path-flags, path: string, open-flags: open-flags,
        //     %flags: descriptor-flags) -> result<descriptor, error-code>
        Descriptor openAt(Set<PathFlags> pathFlags, String path, Set<OpenFlags> openFlags,
                Set<DescriptorFlags> flags);

        // remove-directory-at: async func(path: string) -> result<_, error-code>
        void removeDirectoryAt(String path);

        // unlink-file-at: async func(path: string) -> result<_, error-code>
        void unlinkFileAt(String path);

        @Override
        void close();
    }

    // the tuples: a record each, its components the tuple's
    record Contents(InputStream data, WitFuture<Void> done) {
    }

    record Listing(WitStream<DirectoryEntry> entries, WitFuture<Void> done) {
    }

    record DirectoryEntry(DescriptorType type, String name) {
    }

    sealed interface DescriptorType {

        record BlockDevice() implements DescriptorType {
        }

        record CharacterDevice() implements DescriptorType {
        }

        record Directory() implements DescriptorType {
        }

        record Fifo() implements DescriptorType {
        }

        record SymbolicLink() implements DescriptorType {
        }

        record RegularFile() implements DescriptorType {
        }

        record Socket() implements DescriptorType {
        }

        record Other(Optional<String> value) implements DescriptorType {
        }
    }

    enum DescriptorFlags {
        READ, WRITE, FILE_INTEGRITY_SYNC, DATA_INTEGRITY_SYNC, REQUESTED_WRITE_SYNC, MUTATE_DIRECTORY
    }

    enum PathFlags {
        SYMLINK_FOLLOW
    }

    enum OpenFlags {
        CREATE, DIRECTORY, EXCLUSIVE, TRUNCATE
    }

    // every case of the host's variant: the component checks the type it binds whole
    sealed interface ErrorCode {

        record Access() implements ErrorCode {
        }

        record Already() implements ErrorCode {
        }

        record BadDescriptor() implements ErrorCode {
        }

        record Busy() implements ErrorCode {
        }

        record Deadlock() implements ErrorCode {
        }

        record Quota() implements ErrorCode {
        }

        record Exist() implements ErrorCode {
        }

        record FileTooLarge() implements ErrorCode {
        }

        record IllegalByteSequence() implements ErrorCode {
        }

        record InProgress() implements ErrorCode {
        }

        record Interrupted() implements ErrorCode {
        }

        record Invalid() implements ErrorCode {
        }

        record Io() implements ErrorCode {
        }

        record IsDirectory() implements ErrorCode {
        }

        record Loop() implements ErrorCode {
        }

        record TooManyLinks() implements ErrorCode {
        }

        record MessageSize() implements ErrorCode {
        }

        record NameTooLong() implements ErrorCode {
        }

        record NoDevice() implements ErrorCode {
        }

        record NoEntry() implements ErrorCode {
        }

        record NoLock() implements ErrorCode {
        }

        record InsufficientMemory() implements ErrorCode {
        }

        record InsufficientSpace() implements ErrorCode {
        }

        record NotDirectory() implements ErrorCode {
        }

        record NotEmpty() implements ErrorCode {
        }

        record NotRecoverable() implements ErrorCode {
        }

        record Unsupported() implements ErrorCode {
        }

        record NoTty() implements ErrorCode {
        }

        record NoSuchDevice() implements ErrorCode {
        }

        record Overflow() implements ErrorCode {
        }

        record NotPermitted() implements ErrorCode {
        }

        record Pipe() implements ErrorCode {
        }

        record ReadOnly() implements ErrorCode {
        }

        record InvalidSeek() implements ErrorCode {
        }

        record TextFileBusy() implements ErrorCode {
        }

        record CrossDevice() implements ErrorCode {
        }

        record Other(Optional<String> value) implements ErrorCode {
        }
    }
}
