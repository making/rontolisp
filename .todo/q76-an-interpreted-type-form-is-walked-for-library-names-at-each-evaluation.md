# An interpreted type form is walked for library names at each evaluation

Difficulty: Medium

A type lookup that misses loads the library that defines the type (`ClosRegistry.classMissLoader`, `.kb/clos.md`).
`LispEvaluator` still walks the whole form ahead of the lookup, bodies included, for the names of a library not loaded
yet: `ensureGeomClassesFor`, `ensureObjcTypesFor`, `ensureUiopTypesFor` and `ensureAsdfClassesFor` at `typep`, the
`typecase` family, `check-type`, `make-instance`, `defclass` and `defmethod`, `ensureAsdfConditionsFor` and
`ensureWitLoadedForConditionClass` at a condition form.

2026-12-29, JIT warm: the asdf, geom and objc walks take 0.2 us of the 1.4 us of an iteration around `(typep p 'pt)`,
0.35 of the 3.2 around a `typecase` of three clauses.

## Plan

1. Extend `LibraryTypeNamedFirstFixture` with a name of each of the libraries in the positions the walks cover.
2. Remove the walks one at a time, with what only they ask (`GeomLibrary.mentionsGeomClass`, `ObjcLibrary.mentionsType`,
   `AsdfRuntimeLibrary.handlesAsdfCondition`). At `defmethod` the asdf walk also loads the generic a method is defined
   on, which no class lookup does.
3. Measure the two loops again.
