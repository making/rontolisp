# `java.util.zip` in the Java library, and the size report's `zlib` in Java

Difficulty: Medium

size-report measures `hello_world`, `pi_approx` and `dom_reactor` in Common Lisp and in Java. `zlib` (gunzip stdin to
stdout) has the Lisp row alone: the Java library has no `java.util.zip` (2026-12-30), and a row standing in for it would
measure another program.

## What is there

- The decoder, on the four backends: `rontolisp::%inflate-new` / `%inflate-update` / `%inflate-finish` (raw, zlib, gzip;
  streaming; `java.util.zip`'s messages): `runtime/RontoInflate` for the interpreter and the JVM, `eval/inflate.lisp`
  spliced by `InflateLibrary` for wasm. `.kb/fetch-http.md`, "Decompression".
- No encoder: `Deflater`, `GZIPOutputStream` and `ZipOutputStream` need one.
- The Lisp row's module at `--optimize=size`: 48,117 B raw / 25,170 gzip (2026-12-30), of chipz.

## Plan

1. `Inflater`, `InflaterInputStream`, `GZIPInputStream`, `CRC32`, `Adler32`, `Checksum`, `DataFormatException`,
   `ZipException` as library classes over the primitives, from the Javadoc and RFC 1950-1952 and a JDK's answers to
   probes (`.kb/java-frontend-provenance.md`). `Inflater` is fed by hand (`needsInput`, `getRemaining`, `getTotalOut`):
   see what the primitives do not tell.
2. java-spec cases on the four backends from `testsupport/InflateCases`; `jdk-members.txt` again (`JavaJdkMembersTest`);
   `doc/en/java` and `doc/ja/java`, the library's list of packages.
3. The program, beside `size-report/programs/zlib/zlib.lisp`: `new GZIPInputStream(System.in, 8192)
   .transferTo(System.out)`, run by a JDK to the same bytes, its four rows in `size-report/measure.sh` (check `filter`)
   and `size-report/notes/wasm-flags.md`, which says today that it is missing.
4. Bring the row to the Lisp one's size or below: the module should hold the decoder, two streams and no report.

The two streams are designed from their public pages, the RFCs and probes alone: a rule a probe shows is stated as the
answers it gives, and every behaviour names its page, RFC section or probe.
