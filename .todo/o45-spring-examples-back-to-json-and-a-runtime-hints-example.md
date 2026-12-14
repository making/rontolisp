# The Spring examples back to JSON, and an example of RuntimeHints of its own

Difficulty: Medium

Decided by the user 2026-12-14. The runtime-hints change (faa5a85c2) wrote the Spring examples'
reachability metadata as `RuntimeHintsRegistrar`s. That cost more than it gave:

- the four declaration files went from 131 lines of JSON to 178 lines of Java, plus 4 lines
  of `aot.factories`;
- the examples' poms grew by 121 lines;
- the Worker scripts now run Maven's `prepare-package`;
- the plugin gained a `runtime-hints` goal (about 300 lines) and the test harness about 170
  lines.

The only gain is that the declared classes are type checked. What the files declare,
`DispatcherServlet`'s default strategies, is listed by hand either way. The way to need no
declaration at all is o27's "Left" item 2.

1. **Back to JSON.** `rest-controller`, `hello-mvcfn`, `mvcfn` and `spring-di` declare their
   reachability metadata as `reachability-metadata.json` again. The content is the
   registrars' as they stand now, so o44's shorter MVC.fn lists stay.
2. **Remove the machinery.** Remove the `runtime-hints` goal and whatever only it needed:
   the poms' source and profile additions, the Worker scripts' Maven step, the test harness's
   `ExampleProject.runtimeHints` and its docs (`doc/en/compiling/maven-plugin.md` and its ja
   mirror). Keep what `process-aot` needs; Spring's AOT engine reads a registrar by itself.
   Check o27's "Left" item 1 (a library registrar read by Spring Boot's `process-aot`) still
   has its way.
3. **A dedicated example.** Add an example whose subject is `RuntimeHintsRegistrar`:
   - a Spring Boot application, Initializr-shaped, where `process-aot` already runs;
   - something it looks up by a name it computes (a resource, or a class by reflection);
   - a registrar declared with `@ImportRuntimeHints`;
   - the same answers on the JDK and the four backends.

   Document it beside `examples/java/reflection` (the JSON way) in the docs' reflection
   page, as the Java way for a Spring application, and add the example to the examples'
   index.
4. **Measure.** Sizes raw / gzip -9 of every Worker and component built from these examples,
   before and after. Redeploy a Worker only if its raw size gets smaller.
