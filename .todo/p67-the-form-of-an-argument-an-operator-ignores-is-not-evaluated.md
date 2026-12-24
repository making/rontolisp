# The form of an argument an operator ignores is not evaluated, or refuses the call

Difficulty: Medium

SBCL evaluates every one of these `(f)`; here the call answers right and `(f)` never runs, so a `(return)` or an
error in it is lost. Measured 2026-12-25, wasm-GC as the JVM:

| Form | Interpreter | JVM, wasm-GC |
| --- | --- | --- |
| `(make-hash-table :size (f))`, `:rehash-size`, `:rehash-threshold` | runs | does not |
| `(make-string-output-stream :element-type (f))` | runs | does not |
| `(adjust-array a d :element-type (f))` | runs | does not |
| `(make-string n :element-type (f))` | does not | does not |
| `(print-unreadable-object (x s :identity (f)) ...)` (`:type` is `.todo/p44`'s) | does not | does not |
| `(documentation (f) (g))`, `(setf (documentation (f) (g)) v)` | does not | does not |
| `(setf (get s i (f)) v)` | refused | refused |
| `(make-array 2 :element-type (nth 1 types))` | runs | does not: read as a type |

The last is a wrong answer: `LispMacroExpander.isRuntimeElementType` takes a call whose first argument is a literal
integer for the unquoted `(unsigned-byte 8)`, and the array holds `t`.

Right already: every other keyword of every keyword operator (362 rows, a call per operator and keyword), and a
keyword the call repeats, whose reduction binds the values (`.kb/sequence-designator-evaluation.md`, "A keyword
spelled twice").

Plan:

1. Rows in ci-spec `argument-evaluation-order-left-to-right`, failing first.
2. `isRuntimeElementType`: the unquoted compound shape for the type names it exists for alone.
3. `macro/IgnoredArgument` already evaluates an ignored last argument in its place and compiles the call without it,
   on both compile paths: the ignored keywords as rows there, the form dropped where it is inert. The interpreter's
   `make-string` is an expansion and asks the same.
4. `documentation` and the `get` place: the operands bound in order, as the other places have them.

Exit: the table runs on the four backends; no module of the size report changes a byte.
