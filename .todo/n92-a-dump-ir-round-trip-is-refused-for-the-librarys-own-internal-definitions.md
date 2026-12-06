# A --dump-ir round trip is refused for the library's own internal definitions

Difficulty: Medium

The refusal of a `cl-user` definition of a `cl` implementation-internal name
(`PackageResolver.clUserInternalDefinitionRefusal`, `.kb/packages.md`) also refuses a
`--dump-ir` dump run or compiled again: the dump carries the spliced libraries' own `cl-user`
definitions of those names, and read back they are program source. Measured 2026-12-06 on
origin/integration (`be77246c2`):

- `(print (string< "a" "b"))` dumped, then run: `(defun %STRING-COMPARE ...) in
  COMMON-LISP-USER names an implementation-internal name ...`; compiled with `-o x.jar`, the
  same refusal at `1:1`.
- `(format t "~:<~a~:>~%" (list 1))`: refused on `%PP-START`.
- `RontoLispCliTest#dumpIrDumpsTheLoweredSchemeForms` fails (`display` splices the pretty
  printer); `(print (gentemp "X"))` still round-trips.

## Plan

- Decide how a dump tells the implementation's definitions from the program's (`.kb/ir-dump.md`
  promises the dump re-runs): e.g. the dump brackets the spliced library forms in a marker the
  refusal skips, or the refusal compares against the library's own definition of the name.
  Keep the refusal for a program's own definition on every path.
- Pin it with the existing `dumpIr*` round-trip tests (`dumpIrDumpsTheLoweredSchemeForms`
  passes again; extend one by `string<`).
