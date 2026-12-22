# The native binary built with a profile

Difficulty: Medium

## Why

A native binary built with `--pgo` compiles the Spring Boot example's Worker 32 to 37 s
sooner than the binary CI builds (15% at an idle machine), in every phase, and is 46 MB
smaller (`.kb/spring-native-lessons.md`, "A binary built with a profile"). No phase's own
work gives as much: the lowering's levers of the same day gave 3 s.

## Where it stands (2026-12-23)

Built by CI: the `native-image` job (`.github/workflows/ci.yaml`) builds the published
binaries with a profile on non-PR runs -- an instrumented build with the FFM upcalls
withheld (`--exclude-config` of the two resources, `-H:ConfigurationFileDirectories` of
copies with `foreign.upcalls` emptied made with `jq`), the training compile of
`rest-controller`'s closed Worker, then the build with `--pgo=`; pull requests build
without a profile. The steps were run locally on the tree `e4ac09c14` (Oracle GraalVM
25.0.5.1).

- What trains it: the Spring compile alone. Against that profile alone, the interpreter
  benchmark (14 programs) gave 3.7% less user time, mixed per program, for +1.5 MB of
  binary; a Common Lisp and a Clojure compile gave 0-10% on their compiles for +22.7 MB.
  Neither is in the job's training.
- Where the profile comes from: the job, not the tree (41.8 to 53.3 MB of JSON, 4.8 MB
  gzip -9). Cost: instrumented build + training + build with the profile against one
  build without, 21:12 + 1:56..3:00 + 11:49 against 7:10 locally at load 35 to 70 (the
  instrumented build with a cold Rust build of 13 min).
- The Boot Worker by the two binaries of the tree, started together in three pairs:
  384.6 -> 333.4 s (load 175 to 100), 249.8 -> 218.3 (78 to 25), 233.6 -> 206.0 (35 to
  21): 51.1, 31.4 and 27.7 s sooner (11.8% to 13.3%), the module the same bytes
  (4,035,870 / 2,048,890 `035faf3d9658ac0a`). The binaries: 252,905,880 B against
  208,013,720 B.

## Plan

1. Done: the Spring compile alone trains it.
2. Done: the profile is made in the `native-image` job on non-PR runs.
3. The other platforms of the matrix (linux-aarch64, macos-aarch64): the same steps run
   there; not measured locally. The first develop CI run confirms: jq on each runner,
   the `native-image` job passes on all three legs (the training compile's dependency
   resolution through Kagami), its time is about the instrumented build plus the
   training plus the profiled build, and `native-image-verify` passes on the profiled
   binaries.

## Exit

The released binaries are built with a profile and the Boot example's Worker compiles 25 s
sooner by one than by a binary of the same tree without, in three pairs, the modules the
same bytes; or the cost (the job's time, the profile's upkeep) is recorded as not worth
it.
