# A Spring build with a proxied `@Configuration` is never up to date

Difficulty: Medium

Filed 2026-12-15. `MavenBuildE2eTest#aSpringProgramBuildsFromWhatTheAotEngineGenerated`
(`-Drontolisp.plugin.e2e=true`) failed once on integration 886634d18: the second
`mvn -o package` did not print `target/springapp-1.0.0.wasm is up to date`. The program's
status digest (`WasmProgram`, line 7 of the status) differed between the two builds, and the
input that changed was `App$$SpringCGLIB$$FastClass$$1.class`, which `process-aot` writes again
on every build. The same test passed when the proxied configuration was added, so the bytes may
differ only on some runs.

What it costs: every `mvn package` of a program with a proxied configuration (rest-controller,
any Spring Boot application left at `proxyBeanMethods` true) compiles both outputs again, minutes
for a Spring Boot one. If the varying bytes reach the module, two builds of one commit also give
two modules (`project.build.outputTimestamp` promises one).

1. Reproduce: build the test's project (or `examples/java/rest-controller`) twice and compare the
   generated class files (`javap -v -p`) to find what varies (member order, a counter, a hash).
2. Find whether the module's bytes differ too (sha256 of two builds of one commit).
3. Fix where the variation enters: the digest should cover what the compile reads of the class,
   or the reader should make its output independent of it. Spring's generator (Apache-2.0
   source) may be read to learn why the bytes vary; it is not changed here.
4. Make the test's up-to-date assertion hold every run (run it several times).
