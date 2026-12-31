# A compile holds the program's forms while the module is optimized

Difficulty: Medium

Four test classes with `@MockitoBean` as a component at `default` (2026-12-31, a class histogram of what is live in each
stage; `.kb/jvm-export.md`, "The plugin's `test` goal"): 0.9 GB with the source read, 1.3 generating, 2.1 at most while the
module is optimized. 0.8 GB of the 2.1 are the program's lowered forms and their positions (`LispCons` 448 MB, `LispSymbol`
179, `SourceProvenance`'s positions 43), which nothing reads once the module is generated. The frames above the optimizer
hold them: `WasmLispCompiler.compileProgram`, its callers `compile` and `compileLoop`, and `WasmSourceCompiler`.

What a JVM is resident with beyond that is garbage it lets stand (10.9 GB in a heap of 30, 5.3 in one of 4), so the lever
is worth what the collector spends in a small heap: 2,171 CPU s with `-Xmx4g` against 1,732, the wall the same (341 and
358 s).

## Plan

1. Let the forms go where the module is generated: the program handed over in a holder the generator empties, the
   positions with it. A compile that starts again (`compileLoop`) needs the program: only its last round may empty it.
2. Measure the same compile and `rest-controller`'s closed Worker in 4 GB, in a JVM and by the native binary (whose heap the
   plugin bounds, `.kb/native-binary-heap.md`): kept where the CPU or the peak falls. The bytes stay the same.
