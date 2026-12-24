# A bare `(call-next-method)` passes a parameter's assigned or rebound value

Difficulty: Medium

CLHS `call-next-method`: with no arguments the next method gets the method's ORIGINAL arguments,
whatever the variables hold by then. Here it gets the variables, so an assignment or a binding of the
same name around the call reaches the next method. Silent, and the same on the interpreter, the JVM and
wasm (2026-12-25):

```lisp
(defgeneric f (x s))
(defmethod f ((x number) s) (list x s))
(defmethod f ((x integer) s) (let ((s (list :rebound s))) (call-next-method)))
(f 1 :orig)   ; => (1 (:REBOUND :ORIG)), SBCL 2.2.9 (1 :ORIG)
```

| the method's body does | here | SBCL |
|---|---|---|
| `(incf x) (setq y :new) (call-next-method)`, called with `1 2` | `(2 :NEW)` | `(1 2)` |
| `(setq x 7)` in an `:around`, `(setq x 8)` in the primary, called with `1` | `(:BASE 8)` | `(:BASE 1)` |
| `&optional o`, `(setq o :mod)`, called with `1 2` | `(1 :MOD)` | `(1 2)` |
| `&rest r`, `(let ((r (cdr r))) (call-next-method))`, called with `1 2 3` | `(1 (3))` | `(1 (2 3))` |

A `&key` parameter is right already: the forwarded tail is an injected rest variable. ANSI:
`call-next-method.8`.

## Where

`LispMacroExpander.expandDefmethod` builds the method function and `rewriteNextMethod` spells the bare
call as `(funcall %next-method x ...)` over `paramNames`, the optionals (`OptionalForward`) and the
rest variable, inside whatever bindings the body has. The fix is a copy of a changed parameter under a
name no program has, bound around the method's block, and the bare call (and `#'call-next-method` as a
value) reading the copy.

- The copy costs a local in every method that chains, so a compiled program gets it only for a
  parameter its body assigns or binds: a program without such a method stays byte-identical, the two
  Workers' modules first.
- That test has to see the assignment. On the compile paths the user's macros are expanded by then, the
  standard ones (`incf`, `push`, `dolist`, `destructuring-bind`, `loop`, `with-slots`, a
  `handler-case` clause's variable, an `flet` function's parameter) are not. The interpreter expands
  neither: copy there always, it costs no output.
- `next-method-p` and a call with arguments are not concerned.

## Tests

The rows above in the ci-spec case that has the `call-next-method` forms, so that all four backends and
SBCL run it; `ClosRegistryTest` or the byte comparison for a program without a changed parameter.
