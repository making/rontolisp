# A module carries no path of the build machine

Difficulty: Medium

A compiled Java program carries absolute paths of the machine that compiled it: two checkouts
compile one source to two modules, and a deployed Worker names the builder's home directory
and user.

## Measured

2026-12-09, `examples/cloudflare-workers/hello-mvcfn-spring` (`--optimize=closed`,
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

2026-12-13, the Spring Boot example (`examples/java/spring-boot-webmvc`, built by the Maven
plugin, which gives the local repository's paths):

| module | absolute paths a scan of its bytes finds | bytes of their directories |
|---|---|---|
| the Spring Boot example's Worker | 64: 26 places of the resource table, 23 files a constant name finds, 15 messages | 5,413 |
| its component | 94: 26, 23, 45 | 7,655 |
| `rest-controller`'s `WebMvcApplication` Worker | 27: 18 places, 9 messages | 1,978 |
| `rest-controller`'s Worker | 21: 16, 5 | 1,563 |
| `hello-mvcfn-spring`'s Worker | 19: 15, 4 | 1,418 |

A module whose texts are one compressed segment shows a scan fewer than it holds
(`examples/java/spring-di`: 2). Of the 23 files a constant name finds, 14 are the jars'
`META-INF/MANIFEST.MF` (`JavaClasses.located`). The example built twice, the second time with
37 of the Worker's 61 repository paths (64 of the component's 91) 14 characters longer: the
Worker 6,128,790 -> 6,129,132 B, the component 19,725,878 -> 19,726,726 B (gzip -9: 13 and
20 B less). So the size report's rows of the Spring Workers, and their sizes in `.kb` and the
docs, are those of the machine that measured.

## Plan

1. Decide by measurement what a program running elsewhere than it was built is told. A
   native image is the oracle: a class's code source there is the executable (probe
   `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/probes/native-image/Domain.java`);
   probe what `getResource` answers and what its `URL` is cut into, and read what Spring
   (its resource pattern resolver, Apache-2.0) does with it.
2. A root's name in a module is not its path on the build machine; a refusal cites a
   dependency's jar by its file name and an entry of a source root by its path under the
   root. The interpreter reads the real files: what its URLs say is part of the decision.
   The cases that pin a URL's text on the four backends (`java-spec.yaml`,
   `JavaClassPathCliTest`) say what moves.
3. The start-up image holds the build's clock (`.kb/startup-image.md`): fix it by a common
   means (`SOURCE_DATE_EPOCH`) if one fits.
4. Pin two checkouts compiling byte-identical modules; record raw / gzip -9 before and
   after. No module grows.
