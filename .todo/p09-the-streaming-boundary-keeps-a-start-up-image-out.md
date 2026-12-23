# The streaming boundary keeps a start-up image out of a Worker that fetches

Difficulty: Medium

Measured 2026-12-24, `examples/java/spring-boot-rest-client`'s Worker (`startupImage` `all`,
`hostFetch`) in node:

| boundary | raw / gzip -9 | the first request |
| --- | --- | --- |
| envelope, as its pom has it | 3,913,836 / 2,043,284 | 0.48 s |
| `streaming` | 4,352,973 / 2,075,934 | 2.7 s |

`-Drontolisp.startup-image.debug=true` says why: `declined: a form after the entry is no definition:
DEFVAR`. It is `(defvar rontolisp::%host-fetch-open 0)`, the counter `HostFetchLibrary` appends with
the reply body's import. The build itself says nothing, although the pom asked for `all`.

The boundary is not a matter of taste there: on the envelope a request's body is text, so the
example's `PUT /relay`, "the octets sent on to `U` as they came", sends `ff 00 01 22 5c 80 c3 a9` on
as other octets from its Worker, and as they came on the JDK, in the component and on the streaming
boundary.

Plan:

1. An image with that form after the entry: `StartupImage.attempt` takes a `defvar` of a literal
   nothing before it reads (the served corpus's `async-handlers` is declined for one too,
   `.kb/startup-image.md`, "The image"), or the counter is no global.
2. A start-up declined under `config` or `all` is said by the build, whatever the reason.
3. The example's Worker on the streaming boundary if its size then allows, else its README without
   that promise for the Worker.

Exit: the streaming Worker's size and first request beside the envelope's in
`.kb/startup-image.md`.
