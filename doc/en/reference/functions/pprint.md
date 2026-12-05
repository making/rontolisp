# pprint pprint-newline pprint-indent pprint-tab

`(pprint object &optional stream)` -- `(pprint-newline kind &optional stream)` -- `(pprint-indent relative-to n &optional stream)` -- `(pprint-tab kind colnum colinc &optional stream)`

`pprint` writes a fresh line and then `object` in its readable form, returning no values. It does not lay the object out: a long list stays on one line.

The other three steer the layout of the logical block in progress on `stream` -- one [`pprint-logical-block`](../macros/pprint-logical-block.md) or a `format` `~<...~:>` opened -- and return nil:

- `pprint-newline` marks a place the block's lines may break. A `:linear` one breaks when the section holding it does not fit on one line, so a block's linear newlines all break or none does; a `:fill` one when the next section does not fit on the rest of the line, or the previous section did not fit on one line; a `:miser` one like `:linear`, but only in miser style; a `:mandatory` one always. The blanks before a break are dropped.
- `pprint-indent` sets where the block's next lines start: `:block` counts `n` from the column of the block's first character, `:current` from the current column. It takes effect at the next break, and miser style ignores it.
- `pprint-tab` moves to a column as `format`'s `~T` does: `:line` (`~T`) and `:line-relative` (`~@T`) count from the start of the line, `:section` (`~:T`) and `:section-relative` (`~:@T`) from the start of the section.

On any other stream, and while `*print-pretty*` is nil, they do nothing. A kind they do not know signals a `type-error`.

```lisp
(let ((*print-right-margin* 10))
  (princ (with-output-to-string (s)
           (pprint-logical-block (s nil)
             (dotimes (i 8)
               (unless (zerop i) (princ " " s) (pprint-newline :fill s))
               (princ "A" s))))))
```

```
A A A A A
A A A
```
