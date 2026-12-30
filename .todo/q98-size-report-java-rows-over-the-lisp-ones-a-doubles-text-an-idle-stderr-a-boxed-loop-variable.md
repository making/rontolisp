# What size-report's Java rows are over the Lisp ones

Difficulty: Medium

Raw B, 2026-12-30 (`size-report/results/wasm-flags.md`), the rows where the Java edition is the larger:

| program | Java | Lisp | what it is |
| --- | --- | --- | --- |
| `pi_approx`, `--no-gc` | 3,847 | 2,998 | 1 |
| `pi_approx`, `--component` | 3,697 | 3,446 | 2, 3 |
| `hello_world`, `--component` | 1,299 | 1,137 | 2 |
| `pi_approx`, `--optimize=size` | 2,711 | 2,654 | 3 |
| `dom_reactor`, `--no-gc` | 866 | 847 | not looked at |

## 1. A double's text is made, searched and joined again

`Double.toString` writes an exponent as `E`, the printer of every backend as `e`. `%java-double-string` (`java.lisp`)
therefore makes the text, searches it for the letter and joins three pieces, which every Java program that prints a
double holds. Against the same program with the text as it is:

| program | now | the text alone |
| --- | --- | --- |
| `System.out.println(args.length * 1.5)`, default / `size` | 7,567 / 6,750 | 6,286 / 5,972 |
| two lines joining four doubles to strings | 7,846 / 6,922 | 6,957 / 6,147 |
| `pi_approx`, `--no-gc` | 3,847 | 2,992 |

Written in Lisp another way it is larger: `%java-find-char` and three pieces 9,627 / 8,038, `(setf (char text e) #\E)`
10,788 / 9,046 (and refused by `--no-gc`), `%string-upcase-piece` 12,212 / 10,278.

Plan: a primitive for the text with the other letter (`.kb/adding-primitives.md`; a rule of numbers, not a Java name).
`Double.toString` as it is on the interpreter and the JVM; the letter a parameter of `_dec_fmt`
(`WasmSchubfachRuntimeBuilder.buildDecFmtBody`) or a byte patched behind it on wasm; `__ftoa`'s in `--no-gc`. A program
printing both kinds must not hold two formatters. `Float.toString` the same way.

## 2. A component imports a standard error nothing writes

A Java `main` stands in the landing pad that reports an uncaught exception on fd 2, so the component keeps
`wasi:cli/stderr` and the adapter's arm for it (`WasmUncaughtReportCompiler.emittedFor`, `WasmComponentBuilder.Narrowing`),
also where the shake has dropped the pad because nothing throws (`WasmIdleHandlers`): 162 B.

Plan: ask the finished core module whether the pad is left (no tag, no pad).

## 3. A Java `int` that counts a loop is boxed at `--optimize=size`

About 60 B of `pi_approx`.

## Beside them

The Schubfach table's 2-bit corrections (155 B) and the code adding them (about 90 B), in every module that prints a
double: with 128-bit sparse entries one bit an entry may do, or none, if the proof is made for each exponent.

Each is a lever of its own. None may make a listed size (size-report, the Workers, spring-di at `size`) larger. Pins:
java-spec's cases that print doubles, `NoGcWasmCompilerTest`, `StartupImageTest`, the component leg of
`WasmTreeShakerCorpusTest`.
