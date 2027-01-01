# r44. What an .asd pushes and defines reaches the sources of its system

Difficulty: Medium

Measured 2027-01-01 (interpreter and JVM, SBCL 2.2.9 loads all of them over the same tree):

1. **A feature the `.asd` pushes is not in `*features*` once the `.asd` is closed.** closure-html
   stops with `The symbol %WANT-STRINGS-P is not external in the HAX package`, and buildnode, which
   depends on it, with the same: the export stands behind a feature an `.asd` of that tree pushes, and
   the code that asks runs later. Here a push is the FILE's declaration (`.kb/asdf.md`):
   `AsdLoad.pushedFeatures` is merged into the system's own reads and undone when the `.asd` closes.
   (The tree is LLGPL: its sources are not read, only loaded.)
2. **A package the `.asd` defines does not exist for the compile paths.** stefil's `.asd` defines
   `stefil-system` and its `package.lisp` uses that package: the interpreter runs the library as SBCL
   does, every compile path says `package.lisp:9:1: No such package: STEFIL-SYSTEM`.

## Plan

- `AsdfSystems.LispSystem` gets the pushed features as a component of its own beside the declared
  ones (`parseDefsystem` merges them now), so a plan still does not depend on which systems loaded
  first (the determinism rule of `.kb/asdf.md` stays: the `.asd`'s own `#+` reads see the static set).
- Interpreter: `LispEvaluator.loadComponent` pushes them onto the live `*features*` when the
  system's first component loads.
- Compile paths: `LoadInliner.spliceSystem` writes `(pushnew :FEATURE *features*)` ahead of the
  system's forms, dropped where nothing else in the program reads `*features*` -- no program that
  does not ask may grow.
- The package: `LoadInliner` splices the `defpackage` / `make-package` forms of an `.asd` whose
  package a source of the system names, ahead of the system's forms.

Test first: `AsdfSystemsTest` / `LoadInlinerTest` for the record and the splice, one tree of
`AsdfLibraryE2eSupport` for the four backends. `.kb/asdf.md`, `.kb/reader-features.md` ("A source's
own feature push") and `doc/{en,ja}/guides/asdf-systems.md` say what holds now.
