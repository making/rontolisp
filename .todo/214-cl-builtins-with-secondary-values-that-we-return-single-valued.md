# CL built-ins with secondary values that we return single-valued

Difficulty: Low

Measured 2026-12-24 against SBCL 2.2.9 on the interpreter, the JVM and Preview 1, over the CLHS
operators that answer several values. Left:

| operator | CL's values | ours |
| --- | --- | --- |
| `rename-file` | defaulted new name, old truename, new truename | the new name |
| `ensure-directories-exist` | pathspec, created-p | the pathspec |
| `(shiftf (values a b) ...)` | the old values of the place | the first of them |

`compile-file` is refused by design (no file compiler). Everything else answers CL's values.

## Plan

- `rename-file` and `ensure-directories-exist` are prelude defuns (`LispPreludeLibrary`): end them in
  `(values ...)` and name them in `LispMacroExpander.passesMultipleValues`
  (`LispPreludeLibraryTest.everyFunctionThatAnswersSeveralValuesIsKnownToTheTailDiscipline` asks for
  it). created-p needs `%make-directories` to tell "made" from "already there" on each backend; the two
  truenames are further host calls, so weigh the size of a program that renames a file.
- `shiftf`: `expandShiftf` reads each place once into a temporary; a `values` place needs one a value,
  and the walk in `settleTail` the expansion that publishes, as `setf`'s does.
- Docs: `missing-features.md` ("Multiple values"), the operators' pages (en and ja).
