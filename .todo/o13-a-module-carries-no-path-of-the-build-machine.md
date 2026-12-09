# A module carries no path of the build machine

Difficulty: Medium

A compiled Java program carries absolute paths of the machine that compiled it: two checkouts
compile one source to two modules, and a deployed Worker names the builder's home directory.
Measured 2026-12-09 on `examples/cloudflare-workers/hello-mvcfn-spring` (`--optimize=closed`,
5,143,782 B):

- The run-time refusals of the classes that cannot be read or linked ("the class X cannot be
  read: <jar>!/<entry>:<line>:<col>: ...", `JavaLowering`, `JavaVerifier`) cite a
  `--java-source-dep` sources jar by its path in the local Maven repository: 55 paths, 5,668 B,
  4,042 B of them the repository's directories. `doc/en/java/index.md` shows such a jar by its
  file name (`geo-sources.jar!/geo/Adapter.java:7:33`).
- The table of the resources the jars hold (`META-INF/spring.factories` and the like) names
  each jar by the same path: 12 paths, 1,275 B.
- A `--java-source-path` root appears as given, and `build.sh` gives them absolute (3 in the
  Spring Worker, 259 B): `uploads-one-source`'s module differs between two checkouts by its
  source root alone.

Plan: a refusal cites a dependency's jar by its file name and an entry of a source root by its
path under the root; decide what the resource table needs a jar's path for (what a resource's
URL answers is the class path's own on a JDK, so the machine's either way) and keep only that;
then pin two checkouts compiling byte-identical modules (`ExamplesE2eTest` or a size-report
row built twice).
