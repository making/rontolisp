# A wasm module whose instance type index reaches 96 is invalid

Difficulty: Medium

The ci-spec corpus does not load with `--component --simd` (2026-12-25, integration `c1be86243`;
`CiSpecE2eTest`'s last leg with the native binary, the other seven run):

```
Error: failed to compile: wasm[2]::function[43]
    1: Invalid input WebAssembly code at offset 162238: custom descriptors required for exact reference types
```

The refused bytes are `fb 14 62`, a `ref.test` in `_equal` (`WasmRuntimeBuilder.emitInstanceEqual`). `62` is
the program's instance type, index 98, whose signed LEB128 is `e2 00`. `WasmWriter.writeHeapType` takes
every value from 0x60 on for an abstract heap type and writes `value - 0x80`: an index from 96 to 127
comes out as one of those codes, and one from 128 on as another type's index. Its Javadoc says the
emitter keeps its types below 96, which holds for the fixed ones and not for `instanceTypeBase`, which
follows the function types a program uses. So any program with instances and enough distinct function
types is refused, on every wasm output. No case of the corpus does it alone: with the seven cases
changed last put back the module is refused at the same place.

## Plan

1. Failing test first: `WasmWriterEncodingTest` for the bytes of the indices 96 and 128, and a program
   with a `defstruct`, `equal` and more than 96 types.
2. At once: `writeHeapType` asking `isAbstractHeapType` (0x69 to 0x74) instead of `>= 0x60`. That makes
   the corpus load and leaves the indices 105 to 116 wrong.
3. Then tell the two apart by who asks and not by value: an abstract heap type as a `Type`, a concrete
   index as an `int` always written signed. `writeRefType` shares the ambiguity. Look through the
   passes of `am.ik.wasm` that write a heap type.
4. Byte identity for the modules below 96 types, then all eight legs of `CiSpecE2eTest`.
