# n36. Playground: the interpreter's fetch reads a reply's octets as text

Difficulty: Medium

State (2026-11-30, headless Chrome against a local origin): on the browser playground's
interpreter route -- every program but a Java one that starts threads -- a reply's body is
decoded as text before it reaches the image. `BrowserHttp.request` reads
`xhr.responseText`, the page's broker reads `resp.text()` (`brokerFetch` in
`web/playground.html`, `broker` in `lispresen/src/player.lisp`), and
`BrowserHttpResponses.toStart` encodes that text as UTF-8 again. A body of `FF FE 41 00 80`
arrived as `EF BF BD EF BF BD 41 00 EF BF BD` on both paths (a Java
`BodyHandlers.ofByteArray()`). The compiled route reads the octets as they came
(`web/BrowserModule`; `.kb/fetch-http.md`, "Browser playground").

## Leads

1. The synchronous request: `responseType = 'arraybuffer'` where the image runs in a worker,
   `x-user-defined` characters on a page's own thread (where a byte order mark at the start of
   a body is still decoded, `.kb/fetch-http.md`), and the octets crossing into the image one
   character each below 256 (`ISO_8859_1`) instead of as text.
2. The broker: `resp.arrayBuffer()` into the shared buffer after the head. Its message has two
   copies (the playground's and lispresen's player), so both change together or the worker
   tells the two formats apart.
3. What reads the body as text (`rontolisp:read-all`, a Java `ofString()`) decodes it by its
   charset on every backend: check that the text answers stay as they are.

## Done when

A reply's octets reach the playground's interpreter as they came, on both paths, and
`.kb/fetch-http.md` says so.
