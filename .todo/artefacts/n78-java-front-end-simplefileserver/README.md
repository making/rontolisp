# n78 artefacts: what a JDK's SimpleFileServer answers

Programs written here, run 2026-12-05 under JDK 25.0.5.1 on Linux (ext4; `java X.java`, output
in `X.out`). Nothing of a JDK's source or documentation text is in them
(`.kb/java-frontend-provenance.md`). They extend k15's (`../k15-*/files/`); the library's
`SimpleFileServer` follows both.

| Probe | What it settled |
|---|---|
| `Probe.java` | the factories normalize the path and check, in order, that it exists, is absolute, is a directory (`Path is not absolute: ` of the normalized path, empty for `.`); the characters a listing's `href` percent-encodes (every UTF-8 octet that is no RFC 3986 `pchar`, upper-case hex) and its text escapes (`& < > " '` and `/`); a 404 page's path is the decoded path escaped; a redirect's `Location` is the raw path, `/` and the raw query (`?` kept when empty, no fragment); a directory's index is served with its own time; the time a field writes is floored to the second; where a server made with a level writes (the `System.out` of its making); the fields a JDK's exchange holds once its head went (`Date`, `Content-length` or `Transfer-encoding`); the attribute `request-path` |
| `Probe2.java` (`.zones.out`: run under `TZ=`) | the filter's line in the host's zone (`+0900`, `-0330`); a handler that throws inside the filter: `Error: server exchange handling failed: <message>` and the throwable goes on, no line; the attribute for each kind of answer; `-1` adds `Content-length: 0` but for 204, 304 and HEAD; a 404 page and a heading under a context name the whole path; a file system keeps a time before 1970 in whole seconds only |
| `Probe3.java` | a root named through a link under contexts `/`, `/v`, `/w/`; HEAD heads; a peer of sixteen octets; the filter writes each line in one write and flushes |
| `Probe4.java` | which path below a context is resolved, for a root, a hidden root and a link to it: the rest of the path after the context's split as `String.split` does, each name resolved in turn and refused when not there, hidden, a link, unreadable, `.` or `..`; a rest not starting with `/` under a context not ending in `/` is refused; an empty rest resolves the root itself, checked at the end |
| `Probe6.java` | an encoded slash ends a directory's path (`/sub%2F` is listed); the filter's month follows the default locale |
| `Types.java` | the type of each of 48,490 extensions (`candidates.txt`, not kept: the names of `/etc/mime.types`, of Python's `mimetypes` on this host, and every name of one to three lower-case letters and digits): 118 typed |
| `Methods.java` | GET and HEAD served; POST, PUT, DELETE, OPTIONS, TRACE, PATCH, CONNECT 405 with `Allow: HEAD, GET`; any other name, `get` included, 501 with no field |
| `Order.java` | a `Headers` iterates as a `HashMap` of 32 slots |
| `Bound.java` | an address in use: `UncheckedIOException` of the `BindException` |
