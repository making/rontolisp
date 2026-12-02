# n61. An `eval` or `compile` of a literal form is compiled ahead

Difficulty: High

The largest compile-path gap the ANSI suite measures (`.todo/715`, "The compile paths").
The compiled `_eval` has no run-time object system: `(eval '(defstruct p a))` signals
`The function DEFSTRUCT is undefined` on the JVM and wasm (the same for `defclass`,
`define-condition`, `defgeneric`, `defmethod`, `defmacro`), and `(funcall (compile nil
'(lambda (&optional (a 7)) a)))` signals `The variable A is unbound`: a run-time lambda binds its
parameters positionally (`doc/en/guides/eval-limitations.md`).

## The decision

`_eval` does not grow a second object system. A quoted LITERAL handed to `eval`, or a literal
lambda handed to `compile`, is known when the program compiles, so it is compiled there, as
`.kb/clos.md` "A class defined below the top level" hoists a literal `defclass` ("hoist, not a
run-time `ensure-class`") and `CompiledTemplates` precompiles a `compile` the program's own
definitions make. A computed form (``(eval `(defgeneric ,name ()))``, a form read at run time) stays
`_eval`'s and stays documented as such.

- The precompiled form runs where the `eval` stood, in the null lexical environment: a closed
  top-level function, so it captures nothing; a definition in it is a definition below the top level.
- A form the compiler refuses must not refuse the program: fall back to today's `_eval` route.
  Warnings it raises are the program's (the form is in its source).
- Below the top level today: a literal `defclass` hoists; `defgeneric`/`defmethod` take the
  closure-over-let path; `(when t (defstruct s a))` compiles, but a `defstruct` inside
  `eval-when` + `handler-case` (the suite's `report-and-ignore-errors`) is refused ("DEFSTRUCT is only
  supported as a top-level form", structures form 387); a nested `defmacro` is an undefined function.
- A name defined twice by two literal `eval`s with different slots (`objects/defclass-02.lsp`,
  `class-0209a`) is a redefinition of a statically known class, which `.kb/clos.md` lists as IN.

## What it is worth (upper bound, tests the interpreter passes and the backend does not)

Measured 2026-12-02 on suite `ca06bd9` (`.todo/715` "How to count"; diff of passing names):
`structures` 918 (`defstruct-with-tests` evaluates `'(defstruct ...)`), `conditions` 382
(`define-condition-with-tests`), `objects` about 125 (`(eval '(defgeneric ... (:method-combination
...)))`, `(eval '(defclass ...))`), `misc` 42 (`(funcall (compile nil '(lambda ...)))` with
`&optional`, a rank-0 `(setf (aref v))`), the same on the JVM. The 230 `signals-error` tests
(`.todo/n62`) also become compiled calls, whose keyword checks a direct call already makes. Not
covered: `environment`'s documentation tests (gensym names, computed) and the `eval`-a-`deftest` loops
(`.todo/384`).

User value beyond the suite: rove's `:compile-at :run-time` compiles a literal lambda
(`.todo/384`), and a literal `compile` with `&optional`/`&key` is silently wrong today.

## Done when

Each shape pinned on all four backends (ci-spec first); a program with no literal `eval`/`compile`
byte-identical; the size of one that has them measured; `eval-limitations.md` (en/ja) says what
is compiled ahead; both ANSI runs re-measured as a name diff.
