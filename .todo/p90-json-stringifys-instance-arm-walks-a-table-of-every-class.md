# json-stringify's instance arm walks a table of every class

Difficulty: Medium

A program that calls `json-stringify` links `%json-out-instance` (`eval/json.lisp`), which finds an instance's slots
through `(%class-slot-defs (%class-designator v))`: a scan of `%class-slot-defs-table%`, an entry a layout of the
program with its slots' names and types. The table also quotes each class's name, and `conditionNarrowing` takes the
quoted `ERROR` for the function handed about as a value (`ConditionTagScan`): it narrows nothing, so every condition's
report and `format`'s renderer are linked with the arm (`.kb/json.md`, "A transport's head is written without the
instance arm").

Measured 2026-12-25 at `--optimize=size`, raw / `gzip -9`, with a probe whose arm asks no table (and writes no slot; the
accessors by name still linked):

| module | now | no table |
| --- | ---: | ---: |
| httpbin's Worker | 103,802 / 50,792 | 80,294 / 37,877 |
| ci-spec `json-object-building-and-clos` | 44,093 / 21,019 | 41,531 / 19,319 |
| ci-spec `json-parse-and-stringify` | 41,029 / 17,366 | 38,874 / 15,778 |

Plan:

1. Walk the instance itself: `%obj-print-frame` answers its slots' names and `%obj-slots` their values, in the order of
   the definition, with no table and no access by name. What the walk has to keep: a `:allocation :class` slot's value
   is its shared cell's (the instance holds a dead mirror, `.kb/clos.md`), an unbound slot is skipped, and the key is
   the name as `%json-key-name` writes a symbol's.
2. `closer-mop.lisp` and `objc-class.lisp` call `%class-slot-defs` too: `conditionNarrowing` can pass over the table's
   own `defvar`, whose class names nothing calls. Measure a program that uses `closer-mop:class-slots`.

Exit: the same JSON on the four backends (ci-spec `json-object-building-and-clos` and `json-codec-edges`, `JzonE2eTest`,
an instance with a shared slot, an unbound one and one whose name needs bars, a `defstruct`), no program larger, the
numbers in `.kb/json.md`.
