# The plugin's native binary from the build's repositories, with its digest

Difficulty: Medium

## Why

The `wasm` goal compiles with the rontolisp native binary of its own build where it has one
(`.kb/jvm-export.md`, "The plugin's `wasm` goal": `engine`): 43% of the CPU of the Spring
Boot example's build. The binary comes from one place, the version's GitHub release
(`CompilerBinary.RELEASES`, `binaryReleases`):

- a build behind a repository manager that proxies Maven Central and reaches no GitHub
  never has one, and compiles in the JVM;
- nothing beside the file says what its bytes should be: it is taken by TLS and by what it
  answers `-v` (its version, commit and source digest);
- a SNAPSHOT's release is one file that moves, and later than the plugin's jar is deployed
  (`release` follows the native image's verify; `deploy` does not wait for it): a plugin
  just deployed finds the binary of the build before and compiles in the JVM until the
  release catches up.

## Plan

1. Publish the three binaries (`rontolisp-linux-amd64`, `rontolisp-linux-arm64`,
   `rontolisp-darwin-arm64`) as artifacts beside the plugin's, one classifier a platform,
   from the job that has them, and resolve them in `WasmMojo` through the build's
   `RepositorySystem`, as the sources jars are: mirrors, proxies, offline mode and
   checksums are then the build's. Weigh 250 MB a file (a third of it compressed) against
   the repository's limits first.
2. Keep the release's URL for a build that names it (`binaryReleases`), with a SHA-256
   published beside each file for the plugin to check before it runs one.
3. `MavenBuildE2eTest`: a binary resolved from the test's local repository.

## Exit

A build whose repositories hold the binary compiles with it without reaching GitHub, and a
file whose digest is not the published one is not run.
