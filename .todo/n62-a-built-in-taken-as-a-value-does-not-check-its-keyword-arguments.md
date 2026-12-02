# n62. A built-in taken as a value does not check its keyword arguments

Difficulty: Medium

A direct call checks its keyword list when it compiles (`(member nil nil :bad t)` warns and
compiles a call-time `program-error`). The same built-in reached as a value -- `funcall` of a
variable holding `#'member`, `apply`, the compiled `_eval` -- takes any keyword list and answers.
Measured 2026-12-02 (JVM, wasm P1; the interpreter signals; SBCL 2.2.9 `unknown-keyword-argument`
or `program-error`):

```lisp
(defvar *f* #'member)
(funcall *f* nil nil :bad t)           ; JVM/wasm NIL, interpreter program-error
(funcall *f* nil nil 1 2)              ; NIL
(funcall *f* nil nil :test)            ; NIL (odd keyword list)
(apply #'assoc nil nil '(1 1))         ; NIL
(apply #'parse-integer "123" '(:bogus 1)) ; 123 (the interpreter: simple-error, not program-error)
(eval '(make-list 5 :bad t))           ; (NIL NIL NIL NIL NIL)
```

A silent wrong answer, so it ranks above its test count. The first-class wrappers
(`BuiltinFunctionWrappers`; `.kb/sequence-bounding-keywords.md` on the forwarding ones) parse the
keyword list with `getf`; one shared check (even length, each a known keyword unless
`:allow-other-keys` is true, CLHS 3.4.1.4) at their entry is the shape, the same text as the direct
call's. Measure what the check costs a wrapper body on each backend.

ANSI (`.todo/715`, "The compile paths"): about 150 of the 230 `signals-error` tests the compile paths
lose are this shape (`:bad t`, `:allow-other-keys nil`, `1 2`, an odd list), in `sequences`,
`cons`, `strings`, `streams`. `signals-error` evaluates its form through `_eval`; once `.todo/n61`
compiles a literal `eval` ahead, these become direct calls and pass without this item, so measure
this one first if both are open, to attribute.

Done when: the rows above pinned on all four backends (ci-spec), a program not taking a keyword
built-in as a value byte-identical.
