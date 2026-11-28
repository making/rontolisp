# n26. Java library: the covariant overrides the JDK declares

Difficulty: Low

Found 2026-11-28 writing `examples/wit/filesystem/LocalPreopens.java`: the subset's
`java.io.UncheckedIOException` declares no `getCause()`, so it answers `Throwable`'s, where the
JDK's Javadoc declares `public IOException getCause()`. A program a JDK compiles,
`catch (UncheckedIOException e) { throw refused(e.getCause()); }` with `refused(IOException)`,
is refused (`method refused in class LocalPreopens cannot be applied to given types; required:
IOException; found: Throwable`). `java.nio.file.DirectoryIteratorException` has the override.

- Add it from the API documentation (`return (IOException) super.getCause();`), first making
  java-spec `a-print-stream-a-reader-and-a-writer-over-streams-and-system-out-as-a-value` fail
  (its `e.getCause()` assigned to an `IOException`).
- Then find the others of the kind by measurement, not memory: for each class of the library, a
  public or protected method the JDK class declares (reflection, `getDeclaredMethods`, no bridge)
  whose name and parameters the library's class inherits with another return type. Decide from
  the count whether that check becomes a test beside `JavaJdkMembersTest`.
