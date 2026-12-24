# A class or struct whose name is a CL type's in another package is taken for that type

Difficulty: Medium

A package that shadows a CL type name (`(:shadow #:integer)`) and defines a type of it: the type tests of the program
confuse the two, for the CL type's own values too. Measured 2026-12-25 with the classes `other::stream`,
`other::function`, `other::integer` and the struct `other::hash-table`; the wasm backends answer as the JVM:

| Form (`ty` a variable) | SBCL 2.2.9 | Interpreter | Compiled |
| --- | --- | --- | --- |
| `(typep 1 ty)` of `integer`, `(typep #'car ty)` of `function` | T | NIL | T |
| `(typep *standard-output* ty)` of `stream` | T | T | NIL |
| an `other::integer` of `integer`, an `other::function` of `function` | NIL | T | T |
| an `other::stream` of `stream`, an `other::hash-table` of `hash-table` | NIL | NIL | T |
| a hash table of `other::hash-table` | NIL | T | NIL |
| an `other::hash-table` of `other::hash-table` | T | NIL | T |
| the same with the literal `'other::hash-table` | T | NIL | NIL |
| `(subtypep 'other::integer 'integer)` and the reverse, for each of the four | NIL T | T T | T T |

Causes (`LispMacroExpander`): `typeDesignators` puts the bare member name of every registered type on its row of the
computed tests, a CL type's included; `makeTypeTest` looks a class up exactly before the built-in test but not a
struct; `namedSubtypep` takes two names of one canonical spelling for one type unless both are registered, and
`SubtypepName.classInfo` guards the keys of `SUBTYPEP_PARENTS` alone, so the leaves (`function`, `hash-table`,
`stream`) resolve to the user's class.

Plan:

1. Failing rows in a standalone ci-spec case that shadows the four names.
2. One rule for all of them: a bare member name that names a CL type designates that type alone (`findClassNames` has
   it for the metaobject table, `ClosRegistry.namesBuiltinClass`), so the user's type keeps its qualified name only.
3. The exact lookup for a struct, and `subtypep` over the qualified names.

Exit: SBCL's answers on the four backends; a program that shadows no CL type name is byte-identical.
