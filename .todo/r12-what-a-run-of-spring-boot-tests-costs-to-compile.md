# What a run of Spring Boot tests costs to compile

Difficulty: Medium

`examples/java/spring-boot-test` (two classes, four tests), 2026-12-31, 64 cores at load 20-60, wall / CPU in seconds:

- **component at `off`** (the plugin's `test` goal): 255 / 844, 7.3 GB. Reading the Java source 125 (46 at load 20),
  macros 11, libraries 7, pruning 5, generating 107. No method is more than a few percent: of the reading 57% is the
  lowering and 31% the analysis of what can suspend (`JavaResumable`; the probe of `jdkSuspending`, which runs it once
  more, 18%); of the generating 22% is `expandTopLevelDefinitions`, the rest scans of the whole program.
- **JVM**: 484 / 1,126, 4.9 GB, 422 of it generating, at every level: `JvmLispCompiler.compileAttempts` compiles the
  whole program again for each set of functions it finds over a limit.
- **interpreter**: 105 / 371; the native binary 79 / 125.

## Plan

1. The JVM's attempts: count them (`-Drontolisp.debug.outline=true`), then keep between attempts what did not change, or
   measure the functions before the whole program is emitted.
2. The analysis of what can suspend, run twice: the second only over what the first left open.
3. The scans of the generating stage that each walk the program for one name: one walk for all.

The output stays byte-identical.
