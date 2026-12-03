# n78. Java front end: `com.sun.net.httpserver.SimpleFileServer`

Difficulty: Medium

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** No JDK jar, source, Javadoc text or test is copied or translated; a behaviour is
matched by running a program under a JDK.

The class is refused by name (`doc/*/java/deviations.md`, "The HTTP server"). What a JDK
25.0.5.1 answers is measured (2026-12-04; probes and their output in
`.todo/artefacts/k15-java-front-end-what-the-http-server-threads-and-filters-slice-left/files/`,
the table of its `README.md`; summary in `.kb/java-frontend.md`, "com.sun.net.httpserver"):
the three factories' refusals, a file's head, `HEAD`, the redirect of a directory, the index
files, the listing (entries in `Files.list`'s order, hidden entries and links left out, the
`href` percent-encoded and the text escaped), the 404 page, 405 with `Allow: HEAD, GET`, a
context below the root, 59 extensions' types, the output filter's `INFO` line and `VERBOSE`
block. `If-Modified-Since` and `Range` are not read.

## What to make

Java source in the library over `java.nio.file` (`Files.isDirectory`, `isHidden`,
`isSymbolicLink`, `isReadable`, `list`, `size`, `getLastModifiedTime`) and the server the
subset has (`HttpHandler`, `Filter`): `createFileHandler`, `createFileServer`,
`createOutputFilter`, `OutputLevel`. The date of `Last-modified` and of the filter's line
written by hand: a `DateTimeFormatter` costs a served program what "java.time: what a
formatter costs" states.

## What each target's files allow

- The interpreter, the JVM, a `--native` executable: the host's files.
- A component under `wasmtime serve`: the service world has no file system -- the serve
  bridge answers file functions with errno 76 (`.kb/java-frontend.md`, "jmustache and
  reflection by name": templates from a directory are not found) --, so `createFileHandler`
  of any directory would refuse it as not there. Decide what such a program is told (the
  factory's `IllegalArgumentException`, or a refusal naming the target), and whether
  `wasmtime serve -S cli=y --dir ..` can give the world one (`.kb/wasi-component.md`, the serve
  bridge).
- A `--no-wasi` reactor: no files at all.

## Open

- The type of a name is a JDK's table (`More.out` holds 59 answers); what a JDK answers for
  an extension the probe did not ask is not known, and the table is not to be read off a
  JDK's files (`.kb/java-frontend-provenance.md`, rule 1): ask more extensions, or state the
  ones the library knows.
- The listing's order is the directory's on each host (`Files.list`): a corpus case can pin
  a listing of one entry, or a sorted reading of it.
- `Path is not absolute: ` of an existing relative directory printed nothing after the
  colon for `Path.of(".")` (`More.out`): ask a relative path of a name.

## Done when

A served program of `java-http-server-spec.yaml` answers as a JDK does on every leg that has
files, the others are decided and stated in `deviations.md`, and the class is out of the
refused list.
