# k15 artefacts

Programs written here; run 2026-11-30 (`cut/`, `serve/`, `fields/Twice.java`) and 2026-12-04
(the rest) under JDK 25.0.5.1 (`java X.java`, output in `X.out`) and wasmtime 51.0.0. Nothing
of a JDK's source or documentation text is in them (`.kb/java-frontend-provenance.md`).

## cut/: how a body in chunks ends on a JDK

`Cut.java` reads the raw bytes of each way a program can end a body in chunks
(`sendResponseHeaders(200, 0)`, a chunk `sent`, a flush), a raw client reading until the
connection closes or 2 s pass:

| Path | JDK |
|---|---|
| `/handler-closes` | the last chunk; keep-alive serves the next request |
| `/handler-throws-runtime`, `/handler-throws-io` | the head and `4\r\nsent\r\n`, then the connection closed, no last chunk |
| `/handler-returns-open` | the head and the chunk, then nothing (open) |
| `/handler-waits-then-throws` (another thread wrote, the handler threw) | closed, no last chunk |
| `/handler-throws-after-a-close` (another thread closed, then the handler threw) | the last chunk; keep-alive serves the next request |
| `/other-closes`, `/other-closes-the-body` (after the handler returned) | the last chunk |
| `/other-closes-the-request-body`, `/other-throws`, `/wrapped-close-kept` | open |

Nothing on standard error in any case (`Cut.err` empty).

`Stop.java`: `stop(3)` takes 0 ms with a handler still running whose exchange is closed, and
3,000 ms with an exchange open (its handler running or returned) and once a handler threw,
after a head in chunks or before any head.

`Closed.java`: once a handler threw after a head in chunks, closing its exchange from another
thread -- `close()`, or the body's `close()`, 300 ms later, or the server's executor as soon as
the task it was handed returned -- sends nothing more (the client read 93 bytes ending
`4\r\nsent\r\n`, then the close) and `stop(3)` takes 0 ms; left alone, 3,000 ms. The
executor's close repeated 50 times: 50 the same.

## serve/: when a thread main put to sleep goes on

`Sleeper.java` starts a daemon thread sleeping 300 ms and serves `/when`.
`Sleeper.jdk.out`: the sleeper woke at 304 ms with no request. `Sleeper.serve.out`
(`wasmtime serve`, `--component`): nothing printed in the 3 s before the first request; the
first request answered at once, and the sleeper woke 301 ms after `main` began, which the
request started. `LongSleeper.serve.out`: the same program sleeping 2.5 s (`Thread.sleep(2500)`,
the class renamed by `sed`): the first request answered at once, the sleeper woke at 2,501 ms,
and a request 4 s later reached a new instance (`asked at 0 ms`).

## fields/: a field sent twice

`Twice.java` (`Twice.out`): `X-A: 1` and `x-a: 2` are two values `[1, 2]`; `X-B: a, b` one
value; two `Cookie` lines two values; the names as a JDK keeps them (`X-a`, `X-b`).

`Client.java` (`Client.out`): a JDK's `HttpClient` whose builder was given `header("X-Probe",
"p1")` and `header("x-probe", "p2")` sends two lines, `X-Probe: p1` and `X-Probe: p2`, as
it does for one spelling given twice; a value with a comma stays one line. So the corpus
sends a field twice by naming it under two spellings.

## files/: what a JDK's SimpleFileServer answers

`Served.java` (`Served.out`, raw sockets against a directory the program makes),
`More.java` (`More.out`) and `Rest.java` (`Rest.out`), JDK 25.0.5.1 on Linux:

| Asked | JDK |
|---|---|
| `createFileHandler` / `createFileServer` of a relative path | `IllegalArgumentException`: `Path is not absolute: k15-relative-directory` where it exists (nothing after the colon for `.`), `Path does not exist: relative` where it does not |
| .. of a file, of nothing there, of `null` | `Path is not a directory: ..`, `Path does not exist: ..`, `NullPointerException` |
| `createOutputFilter` of `NONE`, of a `null` | `IllegalArgumentException: Not a valid outputLevel: NONE`, `NullPointerException`; its `description()` is `HttpExchange OutputFilter (outputLevel: INFO)` |
| `GET` of a file | 200, `Last-modified` (`Sun, 9 Sep 2001 01:46:40 GMT`: the day with no leading zero), `Content-type`, `Content-length`, the octets; an empty file goes in chunks (`Transfer-encoding: chunked`, the last chunk alone) |
| `HEAD` | the same head, no body, of a file, a listing, a refusal and a redirect alike |
| a directory with no slash at its end | 301, `Location: /sub/` (the query kept: `/sub/?q=1`), `Content-length: 0` |
| a directory | its `index.html`, else its `index.htm`, else a listing (`text/html; charset=UTF-8`, `Last-modified` the directory's): the entries in the order `Files.list` gives them, a directory's name with a slash, the `href` percent-encoded (`a%20b&%3Cc%3E.txt`, `q%22u'o%23t%3Fe%2525.txt`) and the text escaped (`&amp; &lt; &gt; &quot; &#x27;`, the heading's slashes `&#x2F;`) |
| a hidden entry, a symbolic link, anything under either, an entry that cannot be read | 404, and none of them in a listing; a directory whose `index.html` is hidden is listed, one whose `index.html` is a link has the link's file served |
| nothing there, `/file/`, a path with `.` or `..` in it (written or `%2e`) | 404 `File not found` and the path asked, escaped, in a page of 10 lines; `/sub//inner.txt` and `/order%2Fa` are found |
| any other method | 405, `Allow: HEAD, GET`, `Content-length: 0` |
| `If-Modified-Since`, `If-None-Match`, `Range` | not read: 200 and the whole file |
| a context that is not the root (`/files`) | the path below the context: `/files/f.txt` is `f.txt`, `/files` a 301 to `/files/`, `/filesf.txt` a 404; a listing's heading is the whole path asked |
| the type of a name | by its last extension, whatever its case (`More.out`: `md` `text/markdown`, `js` `text/javascript`, `sh` `application/x-shar`, `avi` `application/x-troff-msvideo`, `wasm` `application/wasm`; `mjs`, `ico`, `woff`, `yaml` and no extension `application/octet-stream`). `Rest.out`: every extension this host's `/etc/mime.types` names (Debian's `media-types`; 1,536, read as the probe runs), 114 of them typed, the others `application/octet-stream` |
| the output filter, `INFO` | `127.0.0.1 - - [03/Dec/2026:22:17:52 +0000] "GET /plain.txt?q=1 HTTP/1.1" 200 -` once the exchange ended; a server made with a level writes them on the standard output (`Rest.out`) |
| .. `VERBOSE` | that line, `Resource requested: <the file's path>` (`could not resolve request URI path` for a refusal), the request's fields each after `> ` with its values joined by `, `, a line `>`, the response's each after `< `, a line `<` |

Nothing on standard error from either program. What each target's files allow: the
interpreter, the JVM and a `--native` executable have the host's; a component under
`wasmtime serve` has none (the serve bridge answers file functions with errno 76,
`.kb/java-frontend.md`, "jmustache and reflection by name"), nor has a reactor.

## addresses/: sixteen octets and the local host

`Sixteen.java` (`Sixteen.out`): `getByName("::1")` and `"[::1]"` are an `Inet6Address`
`/0:0:0:0:0:0:0:1`, never shortened (`2001:db8::8:800:200c:417a` is
`2001:db8:0:0:8:800:200c:417a`, upper case lowered); `::ffff:1.2.3.4` and `::ffff:102:304`
are the `Inet4Address` `/1.2.3.4` (equal to it), as sixteen such octets given
`getByAddress` are, `::1.2.3.4` stays an `Inet6Address`; a scope by number stays in the
text (`fe80:0:0:0:0:0:0:1%1`, equal to the address without it), one by a name that is no
interface is an `UnknownHostException` (`no such interface nosuchif`; `%lo`: `no scope_id
found`); seven or nine groups, `:::1`, `12345::1`, `::g`, `[::1`, `::1]` and `[1.2.3.4]` are
`<text>: invalid IPv6 address literal`; five octets `addr is of illegal length`. The hash
codes it printed: `::1` 1, `::` 0, `1::` 65536, `1:2:3:4:5:6:7:8` 1048596,
`2001:db8::8:800:200c:417a` 1075140146; `Hashes.java` (`Hashes.out`) sets one octet at a
time: each octet, read as a `byte`, counts shifted left by 24, 16, 8 or 0 bits by its place
in its group of four, the sixteen summed in an `int` (0x80 in a lowest place is
`ffffff80`, `0xff` and `0x01` in two lowest places 0), and a scope does not count. An
`InetSocketAddress` of `::1` prints
`/[0:0:0:0:0:0:0:1]:80`, unresolved `::1/<unresolved>:80`. The local host here is an
`Inet4Address` under the machine's name, no loopback address; a name of no address is
`UnknownHostException: no-such-host.invalid: Name or service not known`, the host's words.

## What a served program costs on wasm (2026-12-04)

No file kept: `-Drontolisp.java.resumable=FILE` and `-Drontolisp.wasm.debug-func-sizes=true`
over a one-context server and `examples/java/http/Server.java`, `--component`. The numbers
are in `.kb/java-frontend.md`, "com.sun.net.httpserver".
