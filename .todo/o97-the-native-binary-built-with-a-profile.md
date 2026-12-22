# The native binary built with a profile

Difficulty: Medium

## Why

A native binary built with `--pgo` compiles the Spring Boot example's Worker 32 to 37 s
sooner than the binary CI builds (15% at an idle machine), in every phase, and is 46 MB
smaller (`.kb/spring-native-lessons.md`, "A binary built with a profile"). No phase's own
work gives as much: the lowering's levers of the same day gave 3 s.

## Where it stands (2026-12-23)

Measured, nothing built by CI. The profile was one training run's: the instrumented binary
compiling `rest-controller`'s closed Worker (1:56, 41.8 MB of profile), another program
than the one measured.

`--pgo-instrument` does not build as the pom stands (GraalVM 25.0.5.1): `GraalError:
mismatched definition` in each FFM upcall stub. The instrumented image builds with the
`upcalls` of `META-INF/native-image/am.ik.rontolisp/rontolisp/reachability-metadata.json`
and of `rontolisp-objc`'s withheld, by options alone (built and run so, its output the
bytes of the binary without):

```
NATIVE_IMAGE_OPTIONS="--pgo-instrument \
  --exclude-config .*rontolisp-0\.1\.0-SNAPSHOT\.jar META-INF/native-image/am\.ik\.rontolisp/rontolisp(-objc)?/reachability-metadata\.json \
  -H:ConfigurationFileDirectories=<copies>/rontolisp,<copies>/rontolisp-objc"
```

each directory of `<copies>` holding that file with `foreign.upcalls` emptied. The image
built with the profile (`--pgo=<profile>`) keeps the files as they are. The instrumented
binary writes its profile where `-XX:ProfilesDumpFile=` says.

Nothing measured loses by that one profile: the Java examples' corpus 14% less CPU, the
interpreter 9% to 33% sooner on the bench report's fourteen programs, a Common Lisp and a
Clojure compile 19% and 7% sooner, every output the same bytes.

A profile of an older tree still serves: `3706912e1` built with the profile of
`70390f766` (three items older) is 28 and 34 s sooner than built without (9% to 11%,
where the tree's own profile gave 15%).

## Plan

1. What trains it: one Spring compile served everything measured. Decide whether an
   interpreter run and a Common Lisp compile in the training add to it (measure each
   against the Spring profile alone).
2. Where the profile comes from: made in the `native-image` job (an instrumented build, the
   training, the build with the profile: about twice the job, on each platform of the
   matrix), or kept and made again from time to time (41.8 MB as written; a profile three
   items old keeps two thirds of the gain).
3. The other platforms of the matrix: whether `--pgo-instrument` builds there and what a
   profile of Linux does for them.

## Exit

The released binaries are built with a profile and the Boot example's Worker compiles 25 s
sooner by one than by a binary of the same tree without, in three pairs, the modules the
same bytes; or the cost (the job's time, the profile's upkeep) is recorded as not worth
it.
