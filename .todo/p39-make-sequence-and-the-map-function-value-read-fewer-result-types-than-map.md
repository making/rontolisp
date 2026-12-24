# `make-sequence` and `#'map` read fewer result types than `map`

Difficulty: Medium

Probed 2026-12-24, each program alone, `octets` a `(deftype octets () '(vector (unsigned-byte 8)))`;
the interpreter, the JVM and Preview 1 answer alike:

| form | answer | SBCL |
| --- | --- | --- |
| `(make-sequence 'octets 3)` | `unsupported result type OCTETS`: the compile stops, the interpreter signals an `error` | `#(0 0 0)`, element type `(unsigned-byte 8)` |
| the same type computed, `#'make-sequence` | the same as an `error` where it runs | the same |
| `(make-sequence '(vector (unsigned-byte 8)) 3)`, literal or computed | `#(NIL NIL NIL)`, element type `t` | the same |
| `(funcall #'map 'octets #'1+ '(1 2 3))` | `#(2 3 4)`, element type `t` | element type `(unsigned-byte 8)` |
| `(funcall #'map 'fixnum #'1+ '(1 2 3))` | `#(2 3 4)` | `type-error` |
| `(funcall #'map 'null #'1+ '())` | `#()` | `NIL` |

`map` and `merge` in call position read every one of these types
(`.kb/seq-conversion-runtime.md`, "A `map` or `merge` to a computed type").

Cause:
- `LispMacroExpander.expandMakeSequence` switches over the literal type's name: no `deftype`, and a
  vector type's element type is dropped. A computed type goes to the `#'make-sequence` wrapper, which
  dispatches the same way.
- `BuiltinFunctionWrappers.mapWrapper` dispatches over the type's head itself, anything unknown a
  general vector. It rides the eval runtime's gate, so a program that only evaluates carries it.

Plan:

1. Literal `make-sequence`: resolve the alias as `ConcatenateForms.resolvedMap` does, and hand
   `make-array` the element type the spec names.
2. `mapWrapper` ends in `(%list-as-sequence r type 'map)`; the alias resolver's gate
   (`LispMacroExpander.buildsSequenceOfComputedType`) then counts `(function map)`. Measure a program
   that only evaluates and the Lisp Workers: the wrapper's bytes must not grow.
3. The computed `make-sequence`: the resolver over the type, then the wrapper's dispatch, a type of no
   sequence a `type-error` over it.

Exit: the rows answer as SBCL's on the four backends, in ci-spec
`map-to-a-computed-type-in-a-program-computing-no-other` or beside it.
