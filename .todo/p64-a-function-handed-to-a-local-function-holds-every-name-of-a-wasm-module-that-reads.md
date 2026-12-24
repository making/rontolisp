# A function handed to a local function holds every name of a wasm module that reads

Difficulty: Medium

A program that reads data keeps every function a name can reach while a symbol may arrive at a call
(`.kb/optimize-dead-code-elimination.md`, "A name keeps a wasm function only while a symbol can arrive at a
call"). `WasmDesignatorFlow` follows a function through the parameters of a compiled function, not through those of
a local one: a `labels` or `flet` function, or a `lambda` in a variable, is called through a value, and its
parameters are anything.

P1, raw / `gzip -9`, 2026-12-25 (the right column: a scratch build whose `symbolArrives` answers false):

| program | now | with no name kept |
| --- | ---: | ---: |
| `(labels ((walk (f x) .. (funcall f x) .. (walk f (cdr x)))) (walk (lambda ..) (read-from-string ..)))` | 149,294 / 51,778 | 30,577 / 13,766 |
| `examples/llm/llm.lisp` | 834,907 / 211,849 | 597,733 / 157,616 |

In `llm.lisp` the only such places are the three checkpoint loaders, `(lambda (f) .. (funcall f ..))` in a
variable; `-Drontolisp.debug.dispatchgate=true` names them.

## Plan

1. A variable that holds one `lambda` and is read nowhere but as the operator of a `funcall`: the parameters of
   that `lambda` hold what those calls pass. Certify it by a count, as `LetBoundDesignators` does (every read of
   the variable told, `compileSymbolRef` included, against the calls told), never by listing the readers.
2. The `lambda`'s funcId is then no value the program makes elsewhere (`WasmDesignatorFlow.makes`); a second
   `lambda` assigned to the variable, or a captured copy of it, ends the certificate.
3. A symbol must still arrive where it can: `PackageWalkDesignatorFixture.ARRIVALS` has the `labels` walker handed a
   symbol; add the `lambda` in a variable handed one, and one whose variable is also passed on.

Exit: both programs keep no name, no module of the size report, the Workers or the ci-spec larger, the answers of
the four backends unchanged, the numbers in `.kb/`.
