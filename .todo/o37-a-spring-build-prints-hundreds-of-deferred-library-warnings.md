# A Spring build prints hundreds of lines about library statements nobody can act on

Difficulty: Medium

Filed 2026-12-13 from the Spring Boot example (`examples/java/spring-boot-webmvc`). Each of
its two `wasm` executions prints 100 of the 549 statements of the libraries that throw where
they run, each with the methods it is reached through, and `449 more statements of the
libraries the program uses throw where they run`: 745 lines an execution, 1,490 in one
`mvn package`, in which the build's own lines (what was compiled, where, how large) are
lost. The author can act on none of them: they are Spring's statements, not the
application's, and most are never run. A native image says nothing of them where it is
built; it fails where one runs.

The compiler writes them to its standard error (`JavaWarnings.text`, at most `SHOWN`
entries), the same for the command line and the Maven plugin, which does not see them.

To decide by measurement, then make:

1. What is worth saying by default: the count and where the list is, or the statements the
   program's own classes reach in one step. Compare with what the command line says of a
   small program (`examples/java/yavi`, `examples/java/spring-di`), where the list is short
   and has been useful.
2. Where the full list goes: a file beside the output (the plugin's status directory), a
   flag of the command line, the plugin's debug log.
3. The plugin receiving the compiler's warnings (a sink on `WasmSourceCompiler`) so they
   are Maven's `[WARNING]` lines, the program's own warnings first.

The tests that pin the text today: `java-spec.yaml`'s cases with `warning:` lines and the
plugin's `MavenBuildE2eTest`. Docs: `doc/en/java/index.md` (where the warning is described)
and `doc/en/compiling/maven-plugin.md`, mirrored.
