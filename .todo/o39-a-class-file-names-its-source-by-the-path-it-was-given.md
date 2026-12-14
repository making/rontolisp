# A class file names its source by the path it was given

Difficulty: Medium

A JVM output (`-o X.class`, `.jar`, `.war`) carries the location lines of the uncaught-error
report (`JvmSourceSites`): each site's file as the compile was given it. Compiled from an
absolute path, the bytes hold the build machine's directory, so two checkouts compile two
class files. Measured 2026-12-14 (the jar of the commit that made a wasm module path-free):

- A `Fails.java` given by its absolute path, `-o Fails.class`: the class holds the path
  once, and `java Fails` reports "at" the absolute path, ":4 in Fails.main(String[])". The
  same to a `.wasm` holds no path (a wasm module has no location lines).
- A `fails.lisp` the same way (`--class-name FailsLisp`): "at" its absolute path, ":1 in F".

The interpreter prints the same lines (`.kb/source-positions.md`), and the java-spec `at:`
expectations match their end only. A JDK's stack trace names a class's file by its simple
name (`SourceFile`).

Plan: decide what a location line names where the output is not run where it was compiled
(the path relative to the working directory, to the source tree's top, or the file's name),
the same on the interpreter and the JVM; then pin two checkouts compiling one class file.
Lisp's `--load`ed files and a Java program's library files (already named below their
root) are the other sites.
