# `case` takes a symbol of another package for its own key

Difficulty: Medium

In a package `P` that uses `cl`, 2026-12-28, the interpreter, JVM, P1 and the component alike:

| form | SBCL 2.2.9 | here |
|---|---|---|
| `(case 'cl-user::foo (foo :own) (t :other))` | `:OTHER` | `:OWN` |
| `(ecase 'cl-user::bar (bar :own))` | signals | `:OWN` |
| `(cl:case 'cl:car (car :own) (cl:car :cls))`, `P` without `cl` | `:CLS` | `:OWN` |

`LispMacroExpander.makeCaseEq` tests a key `P::FOO` against the bare `FOO` too, since "quoted data (the usual source
of the runtime value) is not" qualified. It is now (`.kb/packages.md`, "Quoted data resolves against the current
package"), and the bare name is `cl-user`'s or `cl`'s symbol.

Without the second test the three rows answer as SBCL does on all four, and hello-clack and hello-ningle keep their
bytes (161,812 and 614,502).

## Plan

1. Drop the second test. Extend an existing `case` case of ci-spec with the first two rows, on all four.
2. What may still rely on it is Lisp of the implementation whose keys are a package's and whose values a lowering or
   Java spells bare, or the reverse: run the whole ci-spec corpus and the specs of the other languages, not the
   `case` cases alone. A key found so takes the spelling of its values. The keys it was written for are in
   `LispEvaluatorTest#evalCaseKeyListSymbolsResolveLikeQuotedData` and
   `LispEvaluatorTest#ecaseMatchesAPackageQualifiedClauseKeyAgainstQuotedData`.
3. Compare the bytes of the Java examples: a program with such a `case` gets smaller.
