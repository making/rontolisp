# An evaluated expansion of a multiple-value macro sees one value

Difficulty: Medium

`(eval (macroexpand-1 '(multiple-value-list (f))))`, where `f` returns `(values 1 2)`, answers `(1 2)` on the
interpreter and SBCL and `(1)` on the JVM and both wasm backends, without a signal; so do `multiple-value-bind` and
`nth-value`. As written, `(eval '(multiple-value-list (f)))` is right everywhere. The expansion clears and reads the
variable `%mv-spill` (`.kb/multiple-values.md`), which to the compiled `_eval` is a global of its own that no return
writes.

Measured 2026-12-30, JVM against the interpreter, the three macros over 76 producers, each form in a program of its
own (`multiple-value-setq` is right with every one):

| producer | compiled answer |
| --- | --- |
| a call, `if`, `let`, `progn`, `block`, `catch`, `handler-case`, `unwind-protect`, `the`, `values-list`, `parse-integer`, `get-properties`, `decode-float`, `decode-universal-time`, `get-setf-expansion` .. | one value |
| `intern`, `find-symbol` | signals, `%FIND-SYMBOL-STATUS` is undefined |
| `array-displacement` | `%SIMPLE-ARRAY-P` (then `%ARRAY-DISP-TARGET`, `%ARRAY-DISP-OFFSET`) |
| `read-line` | `%READ-LINE-PAIR` |
| `read-from-string` | `%READ-FROM-STRING-END` |
| `subtypep` | `%SUBTYPEP-VALID` |
| `values`, the `floor` family, `gethash` | right |

## Plan

1. The table's rows in the ci-spec standalone case `eval-runs-what-macroexpand-1-answers` first.
2. `LispMacroExpander.expandForWalker` answers CL's own expansions: `(multiple-value-call #'list form)`,
   `(multiple-value-call #'(lambda (&optional a b &rest ignored) (declare (ignore ignored)) body...) form)` and
   `(nth n (multiple-value-list form))`. The compiled `eval` has a `multiple-value-call` row.
3. `foldNativeExpansion` turns the first two back into the native form: a compiled `multiple-value-call` spreads
   through `apply` and arms the eval runtime. A program of a walker (`rontolisp::%macroexpand-all`, iterate, the
   walker cases of ci-spec) keeps its size.
4. `doc/{en,ja}/guides/eval-limitations.md` and `.kb/symbol-runtime-api.md` name the gap: remove it there.
