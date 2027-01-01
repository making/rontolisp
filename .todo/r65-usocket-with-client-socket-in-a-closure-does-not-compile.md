# r65. usocket:with-client-socket in a closure does not compile

Difficulty: Low

Measured 2027-01-02. `usocket:with-client-socket` with a stream variable, in the body of a `lambda` or an
`flet` function:

```lisp
(defun f (port)
  (flet ((say (line)
           (usocket:with-client-socket (socket stream "127.0.0.1" port)
             (write-line line stream))))
    (say "one")))
(f 5)
```

stops every compile path (`Cannot capture variable: STREAM`, `Cannot find variable for closure: STREAM`);
the interpreter runs it. `compiler/FreeVarAnalyzer` (`collectFreeVars` and `reachCons`) has no arm for the
usocket `with-` macros, which the backends expand late, so its default walk reads the spec as a call and the
variables it binds as free. `with-connected-socket`, `with-server-socket` and `with-socket-listener` do
compile there, through the `UndefinedVariableRefusal` retry: a second compile, and a global of the
variable's name in the output.

## Plan

Arms in both walks expanding the four macros, as `with-open-stream`'s do
(`LispMacroExpander.expandUsocketWith...`), or the expansion in `UsocketLibrary.process` beside
`with-mapped-conditions`'s, which leaves the backends' late arms without a caller. A program using one
outside a closure keeps its bytes; one inside a closure loses the global.

Test first: a `with-client-socket` in an `flet` in an existing socket round trip of each backend
(`UsocketWaitFixture.THREADS_PROGRAM`'s `say` spells it out by hand for this reason).
