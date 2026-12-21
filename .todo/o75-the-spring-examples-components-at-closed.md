# The Spring examples' components at `closed`

Difficulty: Medium

`examples/java/spring-boot-webmvc`'s component is built at `closed` with `startupImage` (o65,
2026-12-21: 26,844,447 -> 5,193,122 B). `examples/java/rest-controller` and
`examples/java/hello-mvcfn` (`-Pspring`) still build theirs at the default level. Measured on
develop cea1199e1 (`mvn package`, raw / gzip -9): rest-controller component 11,586,506 /
2,482,052 (its Worker, `closed` + `startupImage`, 2,137,496 / 1,058,976); hello-mvcfn
component 9,730,312 / 2,134,259 (Worker 926,000 / 503,136).

`closed` serves one request at a time per instance, refuses a wait no thread below can end
(servlet async timeouts, o68; an HTTP client, o69), and with `startupImage` fixes what the
start-up asks the host (no environment variables, no files, the build's clock;
`doc/en/compiling/wasm.md`, "The Start-Up Run Where the Program Is Compiled").

Plan:

1. Which of the two programs' requests (README, `java-http-server-spec.yaml`) answer as the
   JDK on `component-closed`; whether their start-up reads anything the host answers
   (environment, files), with and without `startupImage`.
2. Set the component execution to `closed` (and `startupImage` where 1 shows the start-up
   asks nothing that differs), in both poms; README sizes and first-request times, en/ja docs
   where they quote the default-level component.
3. Measure raw / gzip -9 and the first request (CPU time) at both levels.

Keep: every request of both programs answers as the JDK on the component (FetchSpecE2eTest
`-Drontolisp.fetch-spec.profiles=spring`), the component smaller. Examples stay as they are
apart from the pom configuration.
