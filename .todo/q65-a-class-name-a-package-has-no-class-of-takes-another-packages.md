# A class name a package has no class of takes another package's

Difficulty: Medium

`ClosRegistry.lookupClass` answers a name no type holds with the class of the plain member, then with the one class of
that member in another package (`uniqueByMember`, `aliasTarget` and `uniqueAliasByMember` for aliases). It was written
for quoted names, which are the package's symbols now (`(list 'thing)` under `P` holds `P::THING`), so the name of a
type that does not exist takes one that does. A struct has no such fallback.

Under `P`, which uses `cl` alone, where another package defines the class `thing` and the condition `oops`
(2026-12-28):

| form | SBCL 2.2.9 | interpreter | JVM, P1, component |
|---|---|---|---|
| `(typep x 'thing)`, `(typecase x (thing :own))` | signals | `T`, `:OWN` | `T`, `:OWN` |
| `(typep x (name 'thing))`, the type computed | signals | `NIL` | `NIL` |
| `(find-class 'thing nil)` | `NIL` | the class | `NIL` |
| `(make-instance 'thing)`, `(make-condition 'oops)` | signals | the other's instance | the other's instance |
| `(make-instance (name 'thing))` | signals | the other's instance | signals |
| `(handler-case (error 'other::oops) (oops () :own))` | signals | `:OWN` | `:OWN` |
| `(subtypep 'thing 'other::thing)` | `NIL` | `T` | `T` |

## Plan

1. Note each answer the fallbacks give over the ci-spec corpus and the library tests (cl-postgres and s-sql name
   conditions of a sibling package): a program that needs one either reads a name the resolver should have taken to its
   home, or relies on what SBCL refuses.
2. Drop the fallbacks nothing needs, so that a name is a type's or nobody's, and let a name that is nobody's signal in
   `typep`, `typecase`, `handler-case`, `make-instance` and `make-condition`, literal or computed, on all four. The
   compile paths refuse a literal struct name so today ("Unsupported type specifier"), which ends the build.
3. Extend ci-spec `defclass-and-defstruct-of-one-name-in-two-packages`; correct `.kb/clos.md`, "Name resolution
   gotcha". Compare the bytes of the examples: a guard `standardNamesAlone` or a table row may go.
