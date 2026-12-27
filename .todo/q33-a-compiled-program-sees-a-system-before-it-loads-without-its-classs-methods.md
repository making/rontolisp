# q33. A compiled program sees a system before it loads, without its class's methods

Difficulty: Medium

A compile path bakes every system of the program into `%asdf-registry%`, there from the program's start; the
interpreter registers a system where it is loaded. So a compiled `asdf:map-systems` or `asdf:find-system` above
the `load-system` makes, and keeps in `%asdf-instances%`, an instance of a class whose forms have not run
(`.kb/asdf.md`, "Classes loaded code defines"). Where a form between the `defclass` and a method can make an
instance, `MethodGenerations` splits the generic, and the early instance never meets the method. Silent: a slot
the method fills stays unbound.

Measured 2026-12-27 with a copy of `src/test/resources/asdf-metaobjects-demo` whose `classes-tool.lisp` has
`(defvar *prototype* (make-instance 'tool-system :name "prototype"))` in front of `tool-system`'s
`reinitialize-instance :after`:

| After `(asdf:load-system "meta-demo")` | interpreter | JVM, Preview 1, component |
|---|---|---|
| `registered-systems` | 10 names | 13: `meta-demo-classes-tool`, `meta-demo-classes`, `meta-demo-classes/own` too |
| `map-systems`, then `(load-system "meta-demo-classes")` and its `package-of` | `"META-DEMO-CLASSES"` | `unbound-slot` |
| `(find-system "meta-demo-classes")` and its `package-of`, above that load | `"META-DEMO-CLASSES"` | `unbound-slot`, and still after the load |

No library is known to hit it: it takes a system class of loaded code, a form as above and an early look. h79's
`asdf-system-connections` uses `map-systems`.

Plan:
- `LoadInliner` marks where each system is registered (the located `.asd`, an inline `defsystem`, `load-asd`) and
  where its load ends; `AsdfRuntimeLibrary` lowers the marks to the registry's visible part and the loaded flags
  only where a form above one can reach a registry reader, and drops them elsewhere, so every other program (the
  hello-ningle Worker carries a registry) keeps its bytes.
- `find-system` above the load: the interpreter's search loads the `.asd`'s `:defsystem-depends-on`. A literal one
  at top level splices those there. A computed or nested one answers the baked record, and the instance is made
  again where the system is spliced.
- The reference pages of `registered-systems`, `map-systems` and `find-system` say "baked at compile time" (en and
  ja).

Done when the three rows agree on all four, pinned in `AsdfMetaobjectsE2eTest`.
