# The Spring Worker from `mvn package` alone

Difficulty: Medium

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12. The Spring Workers (`examples/cloudflare-workers/{hello-mvcfn-spring,rest-controller}`)
are built by a `build.sh` that calls the executable jar with flags restating the Maven
project: each `--java-source-dep` by hand, the source path, `--java-parameters`,
`--optimize=closed`, `--emit-worker-entry`, `-Drontolisp.startup-image=true`. The project's
`pom.xml` builds only the component. A user's change of dependency has to be made twice.

The Maven plugin's `wasm` goal already has `emitWorkerEntry`, `optimize` and
`javaParameters` (`doc/en/compiling/maven-plugin.md`, "Parameters").

Goal: each Spring Worker is built by the Java project's `mvn package` (a profile or a second
`wasm` execution writing the Worker's module, glue and entry), its dependencies read from the
pom; `build.sh` gone or a one-line call of Maven; the module byte-identical to `build.sh`'s;
the README a two-command flow (`mvn package`, `npx wrangler dev`). What the plugin lacks for it
(the start-up image flag, a source path of a sibling module) becomes a plugin parameter,
documented in `doc/{en,ja}/compiling/maven-plugin.md`.

2026-12-13, done in the general form with the Spring Boot example
(`examples/java/spring-boot-webmvc`, `examples/cloudflare-workers/spring-boot-webmvc`): the
`wasm` goal's `startupImage` parameter (one execution's), a Worker from a second `wasm`
execution writing `target/worker/`, which the Worker directory's `wrangler.jsonc` names as
`main` (no `build.sh`, no `src/`), and a staleness by content, so a generator run on every
build compiles nothing again. Left here: the two older Workers -- their `build.sh`, the
sibling module's source path, the module byte-identical to `build.sh`'s.
