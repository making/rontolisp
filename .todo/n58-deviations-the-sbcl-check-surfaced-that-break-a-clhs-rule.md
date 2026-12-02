# n58. Deviations the SBCL check surfaced that break a rule CLHS defines

Difficulty: Medium

`CiSpecE2eTest#sbcl` (`.kb/test-execution.md`, "The corpus against SBCL") marks these ci-spec
cases `deviation:` because a case comment, `.kb` or `doc/` records the behavior, but the standard
does define the answer. Decide per row: fix on all four backends (test first, drop the case's
`sbcl:` marker when it then matches SBCL), or keep it and say so in the case's `doc/{en,ja}` page.
Measured with SBCL 2.2.9 on 2026-12-02.

- `format-fixed-decimal-negative-cross-backend`: `(format nil "~,2f" 1e30)` is
  `92233720368547758.07` (a saturating double-to-long conversion in `%fixed-decimal`); CLHS
  22.3.3.1 prints the value, `1000000000000000000000000000000.00`.
- `format-exponential`, `format-directive-exponential`: a bare `~e` prints 6 digits
  (`3.141593e+0`); CLHS 22.3.3.2 with w, d, e omitted is free-format output (`3.141592653589793e+0`).
- `format-general-float`, `format-directives-conditional-iteration-jump`: `~g` omits the
  `~ee@T` padding CLHS 22.3.3.3 requires (`0.5` is `0.5` plus four spaces).
- `hash-table-as-hash-key`: `(equalp (make-hash-table) (make-hash-table))` is NIL; CLHS `equalp`
  compares hash tables by count, test and entries (T).
- `generics-defined-in-a-top-level-let-close-over-it`: `defgeneric` answers the name; CLHS
  answers the generic function object.
- `string-stream-direction-and-file-position`: `(file-position s 9)` past the end answers NIL;
  CLHS `file-position` signals an error.
- `adjust-array-undisplaces-cross-backend`: adjusting a non-adjustable displaced array also
  un-displaces the original; CLHS `adjust-array` leaves an argument that gets a fresh result
  unchanged.

Documented only in `.kb`, not in `doc/` (a user cannot find them):

- `runtime-class-designator-spellings`: `slot-value` finds a slot by its base name across
  packages (`.kb/clos.md`); CLHS calls `slot-missing`.
- `first-class-print-family-stream-argument`: the reader turns `"\n"` into a newline
  (`.kb/core-representation.md`), and an escaped character other than `"`/`\` keeps its backslash
  (`"\q"` is two characters); CLHS 2.4.5 reads `"n"` and `"q"`.
- `local-time-enablement-language-group`: `*load-pathname*` / `*load-truename*` hold strings
  (`.kb/load-inliner.md`); CLHS `load` binds pathnames.
