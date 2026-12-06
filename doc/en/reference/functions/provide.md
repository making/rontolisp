# provide

`(provide module-name)`

Marks a module as loaded, so a later [`require`](require.md) of the same name returns without loading any file. Returns `t`; `module-name` is a string designator (keyword, symbol, string, or character), and providing an already-provided name is a no-op. A file loaded by `require` is expected to call `provide` itself, conventionally as its first form (which also lets mutually requiring files terminate).

`provide` adds the name, as a string, to the current binding of `*modules*`. The backend split mirrors `require`: an ordinary runtime function on the interpreter, and on the JVM/WASM compile path a literal, top-level `provide` is a compile-time directive, consumed there, so it leaves `*modules*` `nil`. A `provide` nested inside another form, whose name may then be computed, adds the name to `*modules*` when it runs, where a nested `require` finds it. A top-level `provide` with a computed argument, one a macro expands to, and `#'provide` taken as a function value are compile errors.

```lisp
(provide :my-module) ; => T
```

```lisp
(provide :my-module)
(require :my-module) ; => NIL
```

The `require` returns immediately because the module was already provided in the same program — no `my-module.lisp` file is looked up.
