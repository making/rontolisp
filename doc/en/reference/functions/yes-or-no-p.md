# yes-or-no-p

`(yes-or-no-p &optional format-control &rest format-arguments)`

Asks a yes/no question and returns `t` or `nil`. On a fresh line of `*query-io*` the
optional [`format`](../macros/format.md) control and its arguments are printed, then
`"(yes or no) "`; then one line is read there. `yes` answers `t` and `no` answers `nil`,
in either case; anything else, a single letter included, asks again. End of input
answers `nil`. [`y-or-n-p`](y-or-n-p.md) takes the letter.

```console
(yes-or-no-p "Delete ~A?" "old.sql")
```

Answering `yes` returns `t`; answering `no` returns `nil`.

## Backend support

All four backends -- one definition in rontolisp source over
[`format`](../macros/format.md) and [`read-line`](read-line.md).
