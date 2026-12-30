# A number in the code keeps a data range whose address it equals

Difficulty: Low

A range of the string blob stays where a live body or initializer holds an `i32.const` in it
(`.kb/optimize-dead-code-elimination.md`, "String blob: droppable ranges"), whatever the constant is. With the float
printer's 523-byte table gone (2026-12-30) the blob starts at 496 in place of 1,032, where more of the code's numbers
are. ci-spec's `time-functions` at the default level keeps the 68 B of the `READTABLE` layout for one `i32.const 676`,
a number: 46,782 -> 46,842 B, its code the same.

278 of the ci-spec cases compiled before and after that change, raw:

| level | all | larger |
| --- | --- | --- |
| default | -297,526 | 13, by 5 to 65 B (`prin1-escapes-a-name-that-reads-as-no-symbol` the most) |
| `--optimize=size` | -294,621 | 11, by 2 to 47 B |

The cases that shrank may keep such a range too. No size-report row, Worker or spring-di grew by it.

## Plan

1. Start the blob above the numbers a program's code holds: the 272-byte window the digits are made in
   (`floatWindowBase`, now above stdin's buffer) stands free to go below it. An address up to 8,191 is as long as 496.
2. Measure a few bases over the same cases, the listed sizes and the Workers; the packed data's bytes move with every
   address, so judge by the sum and by the listed rows.
3. If no base is better everywhere: a number is no citation where the instruction behind it takes none for an address,
   as a constant boxed at once is none already (`WasmSections.scanInstr`).

Pins: `WasmTreeShakerTest`, `WasmTreeShakerCorpusTest`.
