# yes-or-no-p

`(yes-or-no-p &optional format-control &rest format-arguments)`

Asks a yes/no question and returns `t` or `nil`. The optional
[`format`](../macros/format.md) control and its arguments are printed first,
followed by `" (yes or no) "`; then one line is read from standard input. A line
starting with `y`/`Y` answers `t`, one starting with `n`/`N` answers `nil`, and
anything else re-asks. End of input answers `nil`.

```console
(yes-or-no-p "Delete ~A?" "old.sql")
```

Answering `yes` returns `t`; answering `no` returns `nil`.

## Backend support

All four backends -- one definition in rontolisp source over
[`format`](../macros/format.md) and [`read-line`](read-line.md).
