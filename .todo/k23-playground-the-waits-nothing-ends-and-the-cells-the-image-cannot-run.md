# k23. Playground: the file cells the page cannot write

Difficulty: Medium

What is left of this item after the waits, the Clojure futures and the image's `Error`s were
done (`.kb/documentation-site.md`, the 2026-11-30 measurement; `.kb/java-interop.md`,
"Browser playground"; `.kb/threads.md`).

## What was measured (2026-11-30, every Run cell of `doc/en` in node)

- 9 Scheme reference cells end with `with-output-to-file: cannot open file: "hello.txt"` (or
  `open-output-file`, `call-with-output-file`): `call-with-input-file`, `call-with-output-file`,
  `delete-file`, `load`, `open-binary-input-file`, `open-input-file`, `open-output-file`,
  `with-input-from-file`, `with-output-to-file`. Each writes a file first and the page has no
  file system: the image's `FileChannelImpl.open` throws `UnsupportedOperationException`.
  Lisp's `open` now says so (`OPEN: cannot open file x.txt: this host has no file system to
  write to`, a `file-error`), but the Scheme opener answers a failed open with its own words
  (`%scheme-file-port`, `scheme.lisp`), which say nothing of why.

## Plan

1. The essential answer: the uploads map (`RontoPlayground.uploadedFiles`, the `SourceLoader`
   the page's `load`, `include`, `probe-file` and `directory` already read) as a file system
   the page can write: an output open stores into it, an input open, `delete-file` and
   `probe-file` read and change it. Then those cells run, and so do the Lisp cells that write
   a file. Where the open's streams are made (`Environment`'s `open`: `RontoCharFileWriter`,
   `RontoCharFileReader`, `RontoIoFileStream`, `Files.newOutputStream`) is the seam to look for;
   the compile paths share those runtime classes, so the seam must stay the interpreter's.
2. If that is not worth its blast radius, the Scheme opener carries the host's reason, on
   every backend alike (`scheme-spec.yaml`).
3. Run the pages again: `pages.sh web/dist 90 doc/en/scheme/reference/*file*.md` (the k10
   driver in the k10 artefacts).

## Done when

- No Run cell of `doc/` that touches a file ends without saying what the browser has not, or
  it runs.
